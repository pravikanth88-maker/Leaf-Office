//! Leaf Office document intelligence.
//!
//! Turns a [leaf_ir::DocumentIr] into chunks, indexes them for keyword (BM25) and, when an
//! embedding model is installed, vector search, and packs the best ones into a model's context
//! budget with numbered sources for citations. Pure Rust, no I/O: storage lives in `leaf-storage`.

pub mod bm25;
pub mod chunker;
pub mod pack;
pub mod tokens;
pub mod vector;

use leaf_ir::DocumentIr;
use serde::{Deserialize, Serialize};

pub use bm25::{Bm25Index, Hit};
pub use chunker::{Chunk, ChunkOptions, chunk_document, column_name};
pub use pack::{ContextBudget, PackedContext, PackedSource, pack, pack_overview, source_header, wants_numbers};
pub use tokens::{estimate_tokens, terms};
pub use vector::{FlatVectorStore, VectorStore, rrf};

/// RRF constant from the original paper; works well without tuning.
const RRF_K: f32 = 60.0;
/// Keyword and vector candidates considered before packing.
const CANDIDATES: usize = 20;

/// One keyword search result.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SearchResult {
    pub chunk_id: String,
    pub unit_index: u32,
    pub unit_label: String,
    pub section_path: Vec<String>,
    pub source_nodes: Vec<String>,
    pub score: f32,
    pub snippet: String,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct SearchPage {
    pub results: Vec<SearchResult>,
    pub total: u32,
    /// Pass back to get the next page; `None` on the last page.
    pub next_cursor: Option<String>,
}

/// An indexed document: its IR, chunks, keyword index and (optionally) chunk embeddings.
pub struct DocIndex {
    pub ir: DocumentIr,
    pub chunks: Vec<Chunk>,
    pub bm25: Bm25Index,
    vectors: Option<(String, FlatVectorStore)>,
}

impl DocIndex {
    pub fn build(ir: DocumentIr) -> DocIndex {
        let chunks = chunk_document(&ir, ChunkOptions::default());
        let bm25 = Bm25Index::build(&chunks);
        DocIndex { ir, chunks, bm25, vectors: None }
    }

    /// Re-creates an index from cached chunks and keyword index (skips chunking).
    pub fn from_parts(ir: DocumentIr, chunks: Vec<Chunk>, bm25: Bm25Index) -> DocIndex {
        DocIndex { ir, chunks, bm25, vectors: None }
    }

    pub fn chunk_index(&self, chunk_id: &str) -> Option<usize> {
        self.chunks.iter().position(|c| c.id == chunk_id)
    }

    /// Keyword search, paged. [cursor] is the `next_cursor` of the previous page.
    pub fn search(&self, query: &str, limit: u32, cursor: Option<&str>) -> SearchPage {
        let hits = self.bm25.search(query, &self.chunks, false);
        let offset = cursor.and_then(|c| c.parse::<usize>().ok()).unwrap_or(0);
        let limit = limit.max(1) as usize;
        let q = terms(query);
        let results = hits
            .iter()
            .skip(offset)
            .take(limit)
            .map(|h| {
                let c = &self.chunks[h.chunk];
                SearchResult {
                    chunk_id: c.id.clone(),
                    unit_index: c.unit_index,
                    unit_label: c.unit_label.clone(),
                    section_path: c.section_path.clone(),
                    source_nodes: c.source_nodes.clone(),
                    score: h.score,
                    snippet: snippet(&c.text, &q, 160),
                }
            })
            .collect();
        let next = offset + limit;
        SearchPage {
            results,
            total: hits.len() as u32,
            next_cursor: (next < hits.len()).then(|| next.to_string()),
        }
    }

    /// Chunks that have no embedding from [model_id] yet, at most [limit].
    pub fn chunks_needing_embeddings(&self, model_id: &str, limit: usize) -> Vec<&Chunk> {
        self.chunks
            .iter()
            .enumerate()
            .filter(|(i, _)| match &self.vectors {
                Some((m, store)) if m == model_id => !store.contains(*i),
                _ => true,
            })
            .map(|(_, c)| c)
            .take(limit)
            .collect()
    }

    /// Stores embeddings for chunks. A different [model_id] than before replaces all vectors.
    pub fn store_embeddings(&mut self, model_id: &str, dim: usize, entries: Vec<(String, Vec<f32>)>) {
        let same = matches!(&self.vectors, Some((m, s)) if m == model_id && s.dim() == dim);
        if !same {
            self.vectors = Some((model_id.to_string(), FlatVectorStore::new(dim)));
        }
        let ids: Vec<(usize, Vec<f32>)> =
            entries.into_iter().filter_map(|(id, v)| self.chunk_index(&id).map(|i| (i, v))).collect();
        let (_, store) = self.vectors.as_mut().unwrap();
        for (i, v) in ids {
            store.upsert(i, v);
        }
    }

    pub fn embedding_count(&self) -> usize {
        self.vectors.as_ref().map_or(0, |(_, s)| s.len())
    }

    /// The retrieval pipeline: keyword (and vector, when [query_vector] is given and embeddings
    /// exist) candidates fused with RRF, chunks of [focus_unit] (the page or sheet on screen)
    /// first, then packed into [budget].
    pub fn context(
        &self,
        question: &str,
        budget: &ContextBudget,
        focus_unit: Option<u32>,
        query_vector: Option<&[f32]>,
    ) -> PackedContext {
        let keyword: Vec<usize> =
            self.bm25.search_related(question, &self.chunks, wants_numbers(question)).iter().take(CANDIDATES).map(|h| h.chunk).collect();
        let mut ranked: Vec<usize> = match (query_vector, &self.vectors) {
            (Some(q), Some((_, store))) if !store.is_empty() => {
                let semantic: Vec<usize> = store.search(q, CANDIDATES).into_iter().map(|(c, _)| c).collect();
                rrf(&[keyword, semantic], RRF_K).into_iter().map(|(c, _)| c).collect()
            }
            _ => keyword,
        };
        if let Some(unit) = focus_unit {
            // The page on screen is what "this page" refers to: its best chunk goes first, or its
            // first chunk when nothing on it matched the words.
            let on_page = ranked.iter().position(|&c| self.chunks[c].unit_index == unit);
            let first = match on_page {
                Some(pos) => ranked.remove(pos),
                None => match self.chunks.iter().position(|c| c.unit_index == unit) {
                    Some(c) => c,
                    None => return pack(&ranked, &self.chunks, budget),
                },
            };
            ranked.insert(0, first);
        }
        pack(&ranked, &self.chunks, budget)
    }

    /// The whole document for a summary: every page in full when [budget] allows, otherwise the
    /// start of as many pages as fit, spread evenly from the first to the last.
    pub fn overview(&self, budget: &ContextBudget) -> PackedContext {
        let mut units: Vec<(&Chunk, String)> = Vec::new();
        for chunk in &self.chunks {
            if units.last().is_none_or(|(c, _)| c.unit_index != chunk.unit_index) {
                let text = self.ir.unit_text(chunk.unit_index).unwrap_or_else(|| chunk.text.clone());
                units.push((chunk, text));
            }
        }
        pack_overview(&units, budget)
    }
}

/// A short excerpt of [text] around the first query term found.
pub fn snippet(text: &str, query_terms: &[String], max_chars: usize) -> String {
    let flat: String = text.split_whitespace().collect::<Vec<_>>().join(" ");
    let lower = flat.to_lowercase();
    let at = query_terms.iter().filter_map(|t| lower.find(t.as_str())).min().unwrap_or(0);
    // Work in chars, not bytes, so non-Latin text never splits inside a character.
    let at_char = lower[..at].chars().count();
    let chars: Vec<char> = flat.chars().collect();
    let start = at_char.saturating_sub(max_chars / 3);
    let end = (start + max_chars).min(chars.len());
    let mut s: String = chars[start..end].iter().collect();
    if start > 0 {
        s.insert(0, '…');
    }
    if end < chars.len() {
        s.push('…');
    }
    s
}

#[cfg(test)]
mod tests {
    use super::*;
    use leaf_ir::{Block, DocKind, DocumentMetadata, DocumentUnit, PageUnit, Provenance};

    fn page(index: u32, text: &str) -> DocumentUnit {
        DocumentUnit::Page(PageUnit {
            index,
            label: format!("Page {}", index + 1),
            blocks: vec![Block::Paragraph {
                provenance: Provenance {
                    node_id: format!("p{index}-b00"),
                    unit_index: index,
                    unit_label: format!("Page {}", index + 1),
                    bbox: None,
                    line_hint: None,
                    reading_order: 0,
                    confidence: 1.0,
                },
                text: text.into(),
            }],
        })
    }

    fn index() -> DocIndex {
        DocIndex::build(DocumentIr {
            id: "lease".into(),
            kind: DocKind::Pdf,
            revision: 0,
            metadata: DocumentMetadata::default(),
            outline: vec![],
            units: vec![
                page(0, "This lease is between the landlord and the tenant."),
                page(1, "Rent is due on the first day of every month."),
                page(2, "A late payment penalty of two percent applies to unpaid rent."),
            ],
        })
    }

    #[test]
    fn search_pages_results() {
        let idx = index();
        let first = idx.search("rent", 1, None);
        assert_eq!(first.total, 2);
        assert_eq!(first.results.len(), 1);
        let second = idx.search("rent", 1, first.next_cursor.as_deref());
        assert_eq!(second.results.len(), 1);
        assert!(second.next_cursor.is_none());
        assert_ne!(first.results[0].unit_index, second.results[0].unit_index);
    }

    #[test]
    fn context_puts_the_focused_page_first() {
        let idx = index();
        let ctx = idx.context("penalty", &ContextBudget::default(), Some(0), None);
        assert_eq!(ctx.sources[0].unit_index, 0);
        assert_eq!(ctx.sources[1].unit_index, 2);
        let plain = idx.context("penalty", &ContextBudget::default(), None, None);
        assert_eq!(plain.sources[0].unit_label, "Page 3");
    }

    #[test]
    fn overview_reads_every_page_or_an_even_spread() {
        let small = index().overview(&ContextBudget::default());
        assert_eq!(small.sources.iter().map(|s| s.unit_index).collect::<Vec<_>>(), [0, 1, 2]);
        assert!(!small.truncated);

        let long = "This sentence describes one part of the agreement in detail. ".repeat(30);
        let doc = |pages: u32| {
            let mut ir = index().ir;
            ir.units = (0..pages).map(|i| page(i, &long)).collect();
            DocIndex::build(ir)
        };
        let budget = ContextBudget { context_tokens: 3000, reserved_prompt: 0, reserved_reply: 0, ..ContextBudget::default() };
        let forty = doc(40).overview(&budget);
        assert_eq!(forty.sources.len(), 40);
        assert!(forty.truncated && forty.used_tokens <= 3000);
        assert!(forty.sources.iter().all(|s| s.text.ends_with("detail.")));

        let many = doc(400).overview(&budget);
        assert!(many.used_tokens <= 3000);
        assert_eq!(many.sources.first().unwrap().unit_index, 0);
        assert_eq!(many.sources.last().unwrap().unit_index, 399);
        let gaps: Vec<u32> = many.sources.windows(2).map(|w| w[1].unit_index - w[0].unit_index).collect();
        assert!(gaps.iter().max().unwrap() - gaps.iter().min().unwrap() <= 1);
    }

    #[test]
    fn embeddings_enable_hybrid_ranking() {
        let mut idx = index();
        assert_eq!(idx.chunks_needing_embeddings("m", 10).len(), 3);
        let ids: Vec<String> = idx.chunks.iter().map(|c| c.id.clone()).collect();
        idx.store_embeddings("m", 2, vec![(ids[0].clone(), vec![1.0, 0.0]), (ids[1].clone(), vec![0.0, 1.0])]);
        assert_eq!(idx.embedding_count(), 2);
        assert_eq!(idx.chunks_needing_embeddings("m", 10).len(), 1);
        // No keyword match, but the vector points at page 1.
        let ctx = idx.context("who signs", &ContextBudget::default(), None, Some(&[1.0, 0.0]));
        assert_eq!(ctx.sources[0].unit_index, 0);
    }

    #[test]
    fn snippet_is_char_safe() {
        let s = snippet("भुगतान ".repeat(100).as_str(), &["भुगतान".into()], 20);
        assert!(s.chars().count() <= 22);
    }
}
