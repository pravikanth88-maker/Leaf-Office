//! Document intelligence exposed to Kotlin: an indexed document that can be searched and asked
//! for model-sized context with numbered sources. Backed by `leaf-ir` and `leaf-intel`; caching
//! lives on the Android side (built-in SQLite) so the native library stays small.

use std::io::{Read, Seek, SeekFrom};
use std::sync::{Arc, Mutex};

use leaf_intel::{Bm25Index, Chunk, ContextBudget, DocIndex, PackedContext};
use leaf_ir::DocumentIr;
use sha2::{Digest, Sha256};

use crate::pdf::{PdfDoc, PdfError};
use crate::pdf_ir::pdf_to_ir;

#[derive(Debug, uniffi::Error)]
pub enum IntelError {
    /// The PDF needs a password.
    Password,
    /// The file couldn't be read.
    Unreadable { detail: String },
    /// The document JSON sent from Kotlin was not valid IR.
    InvalidDocument { detail: String },
    /// The local AI cache failed (the index still works, just without caching).
    Storage { detail: String },
}

impl std::fmt::Display for IntelError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            IntelError::Password => write!(f, "the PDF is password protected"),
            IntelError::Unreadable { detail } => write!(f, "unreadable document: {detail}"),
            IntelError::InvalidDocument { detail } => write!(f, "invalid document model: {detail}"),
            IntelError::Storage { detail } => write!(f, "AI cache error: {detail}"),
        }
    }
}

impl std::error::Error for IntelError {}

/// Serialised cache snapshot stored by Android's built-in SQLite (`AiCache.kt`).
#[derive(uniffi::Record, Debug, Clone)]
pub struct CacheSnapshotDto {
    pub doc_id: String,
    pub kind: String,
    pub revision: u64,
    pub metadata_json: String,
    pub ir_json: String,
    pub chunks_json: String,
    pub bm25_bytes: Vec<u8>,
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct SearchResultDto {
    pub chunk_id: String,
    pub unit_index: u32,
    pub unit_label: String,
    pub section_path: Vec<String>,
    pub source_nodes: Vec<String>,
    pub score: f32,
    pub snippet: String,
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct SearchPageDto {
    pub results: Vec<SearchResultDto>,
    pub total: u32,
    pub next_cursor: Option<String>,
}

#[derive(uniffi::Record, Debug, Clone, Copy)]
pub struct BudgetDto {
    pub context_tokens: u32,
    pub reserved_prompt: u32,
    pub reserved_reply: u32,
    pub max_sources: u32,
    pub max_table_rows: u32,
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct PackedSourceDto {
    /// Shown to the model as `[S{number}]`.
    pub number: u32,
    /// "[S3] Page 12 · Lease > Payment"
    pub header: String,
    pub chunk_id: String,
    pub unit_index: u32,
    pub unit_label: String,
    pub source_nodes: Vec<String>,
    pub is_table: bool,
    pub text: String,
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct PackedContextDto {
    pub sources: Vec<PackedSourceDto>,
    pub used_tokens: u32,
    pub truncated: bool,
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct ChunkDto {
    pub chunk_id: String,
    /// Section path + text, ready to embed.
    pub text: String,
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct ChunkEmbeddingDto {
    pub chunk_id: String,
    pub vector: Vec<f32>,
}

#[derive(uniffi::Record, Debug, Clone)]
pub struct IndexStatsDto {
    pub units: u32,
    pub chunks: u32,
    pub tables: u32,
    pub words: u64,
    pub embeddings: u32,
    /// True when the index came from the local cache instead of being rebuilt.
    pub from_cache: bool,
}

impl From<BudgetDto> for ContextBudget {
    fn from(b: BudgetDto) -> Self {
        ContextBudget {
            context_tokens: b.context_tokens,
            reserved_prompt: b.reserved_prompt,
            reserved_reply: b.reserved_reply,
            max_sources: b.max_sources,
            max_table_rows: b.max_table_rows,
        }
    }
}

fn packed_dto(p: PackedContext, index: &DocIndex) -> PackedContextDto {
    PackedContextDto {
        sources: p
            .sources
            .into_iter()
            .map(|s| {
                let header = index
                    .chunk_index(&s.chunk_id)
                    .map(|i| leaf_intel::source_header(s.number, &index.chunks[i]))
                    .unwrap_or_else(|| format!("[S{}] {}", s.number, s.unit_label));
                PackedSourceDto {
                    number: s.number,
                    header,
                    chunk_id: s.chunk_id,
                    unit_index: s.unit_index,
                    unit_label: s.unit_label,
                    source_nodes: s.source_nodes,
                    is_table: s.is_table,
                    text: s.text,
                }
            })
            .collect(),
        used_tokens: p.used_tokens,
        truncated: p.truncated,
    }
}

fn kind_name(ir: &DocumentIr) -> String {
    format!("{:?}", ir.kind)
}

/// An indexed document. Thread-safe; every call is quick except construction, which parses and
/// indexes — call it off the main thread.
#[derive(uniffi::Object)]
pub struct DocumentIndex {
    index: Mutex<DocIndex>,
    from_cache: bool,
}

#[uniffi::export]
impl DocumentIndex {
    /// Indexes the PDF at [path] as document [doc_id].
    #[uniffi::constructor]
    pub fn open_pdf(path: String, doc_id: String) -> Result<Arc<Self>, IntelError> {
        let pdf = PdfDoc::open(path).map_err(pdf_error)?;
        let index = DocIndex::build(pdf_to_ir(&pdf, &doc_id));
        Ok(Arc::new(DocumentIndex { index: Mutex::new(index), from_cache: false }))
    }

    /// Indexes a password-protected PDF in memory only (never written to the disk cache).
    #[uniffi::constructor]
    pub fn open_pdf_with_password(path: String, doc_id: String, password: String) -> Result<Arc<Self>, IntelError> {
        let pdf = PdfDoc::open_with_password(path, password).map_err(pdf_error)?;
        let index = DocIndex::build(pdf_to_ir(&pdf, &doc_id));
        Ok(Arc::new(DocumentIndex { index: Mutex::new(index), from_cache: false }))
    }

    /// Re-creates an index from a snapshot saved in Android's SQLite cache.
    #[uniffi::constructor]
    pub fn from_cache(snapshot: CacheSnapshotDto) -> Result<Arc<Self>, IntelError> {
        let ir = DocumentIr::from_json(&snapshot.ir_json)
            .map_err(|e| IntelError::InvalidDocument { detail: e.to_string() })?;
        let chunks: Vec<Chunk> = serde_json::from_str(&snapshot.chunks_json)
            .map_err(|e| IntelError::Storage { detail: e.to_string() })?;
        let bm25 = Bm25Index::from_bytes(&snapshot.bm25_bytes)
            .ok_or_else(|| IntelError::Storage { detail: "corrupt BM25 cache".into() })?;
        if bm25.len() != chunks.len() {
            return Err(IntelError::Storage { detail: "cached BM25 does not match chunks".into() });
        }
        let index = DocIndex::from_parts(ir, chunks, bm25);
        Ok(Arc::new(DocumentIndex { index: Mutex::new(index), from_cache: true }))
    }

    /// Indexes a document whose IR was built in Kotlin (Word, spreadsheet, EPUB, text).
    #[uniffi::constructor]
    pub fn from_ir_json(ir_json: String) -> Result<Arc<Self>, IntelError> {
        let ir = DocumentIr::from_json(&ir_json).map_err(|e| IntelError::InvalidDocument { detail: e.to_string() })?;
        Ok(Arc::new(DocumentIndex { index: Mutex::new(DocIndex::build(ir)), from_cache: false }))
    }

    /// Replaces the document after an edit (a newer revision) and re-indexes it.
    pub fn update_ir_json(&self, ir_json: String) -> Result<(), IntelError> {
        let ir = DocumentIr::from_json(&ir_json).map_err(|e| IntelError::InvalidDocument { detail: e.to_string() })?;
        let mut index = self.index.lock().unwrap();
        if ir.revision < index.ir.revision {
            return Ok(());
        }
        *index = DocIndex::build(ir);
        Ok(())
    }

    /// Exports the current index for storage in Android's SQLite cache.
    pub fn export_cache(&self) -> CacheSnapshotDto {
        let index = self.index.lock().unwrap();
        CacheSnapshotDto {
            doc_id: index.ir.id.clone(),
            kind: kind_name(&index.ir),
            revision: index.ir.revision,
            metadata_json: serde_json::to_string(&index.ir.metadata).unwrap_or_else(|_| "{}".into()),
            ir_json: index.ir.to_json(),
            chunks_json: serde_json::to_string(&index.chunks).unwrap_or_else(|_| "[]".into()),
            bm25_bytes: index.bm25.to_bytes(),
        }
    }

    pub fn document_id(&self) -> String {
        self.index.lock().unwrap().ir.id.clone()
    }

    pub fn revision(&self) -> u64 {
        self.index.lock().unwrap().ir.revision
    }

    /// Kind, metadata and counts as JSON.
    pub fn info_json(&self) -> String {
        let index = self.index.lock().unwrap();
        serde_json::json!({
            "id": index.ir.id,
            "kind": index.ir.kind,
            "revision": index.ir.revision,
            "metadata": index.ir.metadata,
        })
        .to_string()
    }

    /// Heading outline as JSON: `[{"id","title","level","unit_index"}]`.
    pub fn outline_json(&self) -> String {
        serde_json::to_string(&self.index.lock().unwrap().ir.outline).unwrap_or_else(|_| "[]".into())
    }

    /// One block (paragraph, table, …) as JSON, for citations and the model's "read more" tool.
    pub fn block_json(&self, node_id: String) -> Option<String> {
        let index = self.index.lock().unwrap();
        index.ir.find_block(&node_id).and_then(|b| serde_json::to_string(b).ok())
    }

    /// Ids of the tables on one page, in reading order; read one with [Self::block_json].
    pub fn table_ids(&self, unit_index: u32) -> Vec<String> {
        let index = self.index.lock().unwrap();
        index
            .ir
            .iter_blocks()
            .filter(|b| b.is_table() && b.provenance().unit_index == unit_index)
            .map(|b| b.provenance().node_id.clone())
            .collect()
    }

    /// Plain text of one page or sheet.
    pub fn unit_text(&self, unit_index: u32) -> Option<String> {
        self.index.lock().unwrap().ir.unit_text(unit_index)
    }

    pub fn stats(&self) -> IndexStatsDto {
        let index = self.index.lock().unwrap();
        IndexStatsDto {
            units: index.ir.metadata.unit_count,
            chunks: index.chunks.len() as u32,
            tables: index.ir.metadata.table_count,
            words: index.ir.metadata.word_count,
            embeddings: index.embedding_count() as u32,
            from_cache: self.from_cache,
        }
    }

    /// Keyword search, [limit] results per page; pass the previous page's `next_cursor`.
    pub fn search(&self, query: String, limit: u32, cursor: Option<String>) -> SearchPageDto {
        let page = self.index.lock().unwrap().search(&query, limit, cursor.as_deref());
        SearchPageDto {
            results: page
                .results
                .into_iter()
                .map(|r| SearchResultDto {
                    chunk_id: r.chunk_id,
                    unit_index: r.unit_index,
                    unit_label: r.unit_label,
                    section_path: r.section_path,
                    source_nodes: r.source_nodes,
                    score: r.score,
                    snippet: r.snippet,
                })
                .collect(),
            total: page.total,
            next_cursor: page.next_cursor,
        }
    }

    /// Sources for answering [question] within [budget]: the page/sheet on screen
    /// ([focus_unit]) first, then the best keyword (and, with [query_vector], semantic) matches.
    pub fn get_context(
        &self,
        question: String,
        budget: BudgetDto,
        focus_unit: Option<u32>,
        query_vector: Option<Vec<f32>>,
    ) -> PackedContextDto {
        let index = self.index.lock().unwrap();
        let packed = index.context(&question, &budget.into(), focus_unit, query_vector.as_deref());
        packed_dto(packed, &index)
    }

    /// The whole document for a summary: every page, or an even spread of page openings when it
    /// is too long for [budget] (`truncated` is then true).
    pub fn get_overview(&self, budget: BudgetDto) -> PackedContextDto {
        let index = self.index.lock().unwrap();
        let packed = index.overview(&budget.into());
        packed_dto(packed, &index)
    }

    /// Loads cached embeddings (supplied by Kotlin from Android's SQLite cache) for hybrid search.
    pub fn load_embeddings(&self, model_id: String, dim: u32, entries: Vec<ChunkEmbeddingDto>) -> u32 {
        let pairs: Vec<(String, Vec<f32>)> = entries.into_iter().map(|e| (e.chunk_id, e.vector)).collect();
        let mut index = self.index.lock().unwrap();
        index.store_embeddings(&model_id, dim as usize, pairs);
        index.embedding_count() as u32
    }

    /// Up to [limit] chunks still without an embedding from [model_id].
    pub fn chunks_needing_embeddings(&self, model_id: String, limit: u32) -> Vec<ChunkDto> {
        let index = self.index.lock().unwrap();
        index
            .chunks_needing_embeddings(&model_id, limit as usize)
            .into_iter()
            .map(|c| ChunkDto {
                chunk_id: c.id.clone(),
                text: if c.section_path.is_empty() {
                    c.text.clone()
                } else {
                    format!("{}\n{}", c.section_path.join(" > "), c.text)
                },
            })
            .collect()
    }

    /// Stores embeddings computed in Kotlin in memory (caller persists them to SQLite).
    pub fn store_embeddings(&self, model_id: String, dim: u32, entries: Vec<ChunkEmbeddingDto>) {
        let pairs: Vec<(String, Vec<f32>)> = entries.into_iter().map(|e| (e.chunk_id, e.vector)).collect();
        self.index.lock().unwrap().store_embeddings(&model_id, dim as usize, pairs);
    }
}

fn pdf_error(e: PdfError) -> IntelError {
    match e {
        PdfError::Password => IntelError::Password,
        other => IntelError::Unreadable { detail: other.to_string() },
    }
}

/// How many model tokens [text] takes; errs on the high side.
#[uniffi::export]
pub fn estimate_tokens(text: String) -> u32 {
    leaf_intel::estimate_tokens(&text)
}

/// Stable id for a document from its content URI (the URI itself is never stored).
#[uniffi::export]
pub fn document_id_for(uri: String) -> String {
    sha256_hex(&uri)
}

/// Content fingerprint of the file at [path]: SHA-256 of its size and first/last 64 KB.
#[uniffi::export]
pub fn fingerprint_file(path: String) -> Result<String, IntelError> {
    let mut f = std::fs::File::open(&path).map_err(|e| IntelError::Unreadable { detail: e.to_string() })?;
    let size = f.metadata().map_err(|e| IntelError::Unreadable { detail: e.to_string() })?.len();
    let mut h = Sha256::new();
    h.update(size.to_le_bytes());
    let mut buf = vec![0u8; 64 * 1024];
    let n = read_up_to(&mut f, &mut buf).map_err(|e| IntelError::Unreadable { detail: e.to_string() })?;
    h.update(&buf[..n]);
    if size > 128 * 1024 {
        f.seek(SeekFrom::End(-(64 * 1024))).map_err(|e| IntelError::Unreadable { detail: e.to_string() })?;
        let n = read_up_to(&mut f, &mut buf).map_err(|e| IntelError::Unreadable { detail: e.to_string() })?;
        h.update(&buf[..n]);
    }
    Ok(hex(&h.finalize()))
}

fn sha256_hex(text: &str) -> String {
    hex(&Sha256::digest(text.as_bytes()))
}

fn read_up_to(f: &mut std::fs::File, buf: &mut [u8]) -> std::io::Result<usize> {
    let mut n = 0;
    while n < buf.len() {
        let r = f.read(&mut buf[n..])?;
        if r == 0 {
            break;
        }
        n += r;
    }
    Ok(n)
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_dir(name: &str) -> std::path::PathBuf {
        let d = std::env::temp_dir().join(format!("leaf-intel-{name}-{}", std::process::id()));
        std::fs::create_dir_all(&d).unwrap();
        d
    }

    fn budget() -> BudgetDto {
        BudgetDto { context_tokens: 2048, reserved_prompt: 400, reserved_reply: 400, max_sources: 4, max_table_rows: 40 }
    }

    #[test]
    fn pdf_index_searches_and_caches() {
        let dir = temp_dir("pdf");
        let pdf_path = dir.join("a.pdf");
        std::fs::write(&pdf_path, crate::pdf::tests::sample_pdf()).unwrap();
        let path = pdf_path.to_string_lossy().to_string();

        let first = DocumentIndex::open_pdf(path.clone(), "doc1".into()).unwrap();
        assert!(!first.stats().from_cache);
        let hits = first.search("folders".into(), 5, None);
        assert_eq!(hits.total, 1);
        assert_eq!(hits.results[0].unit_label, "Page 1");
        let ctx = first.get_context("price of pens".into(), budget(), None, None);
        assert_eq!(ctx.sources.len(), 1);
        assert!(ctx.sources[0].is_table);
        assert!(ctx.sources[0].header.starts_with("[S1] Page 1"));
        assert!(first.block_json("p0-t00".into()).unwrap().contains("Folders"));
        assert_eq!(first.table_ids(0), vec!["p0-t00"]);
        assert!(first.table_ids(7).is_empty());

        let snap = first.export_cache();
        let second = DocumentIndex::from_cache(snap).unwrap();
        assert!(second.stats().from_cache);
        assert_eq!(second.search("folders".into(), 5, None).total, 1);
        assert_eq!(fingerprint_file(path).unwrap().len(), 64);

        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn ir_json_index_updates_and_embeds() {
        let ir = r#"{"id":"w1","kind":"Word","revision":1,"units":[{"type":"page","index":0,"label":"Page 1",
            "blocks":[{"type":"paragraph","provenance":{"node_id":"w-l0","unit_index":0,"unit_label":"Page 1",
            "line_hint":0,"reading_order":0,"confidence":1.0},"text":"The deposit is refundable."}]}]}"#;
        let idx = DocumentIndex::from_ir_json(ir.into()).unwrap();
        assert_eq!(idx.search("deposit".into(), 5, None).total, 1);
        let newer = ir.replace("\"revision\":1", "\"revision\":2").replace("deposit", "advance");
        idx.update_ir_json(newer).unwrap();
        assert_eq!(idx.revision(), 2);
        assert_eq!(idx.search("advance".into(), 5, None).total, 1);
        // Older revisions are ignored.
        idx.update_ir_json(ir.into()).unwrap();
        assert_eq!(idx.revision(), 2);

        let need = idx.chunks_needing_embeddings("m".into(), 10);
        assert_eq!(need.len(), 1);
        idx.store_embeddings("m".into(), 2, vec![ChunkEmbeddingDto { chunk_id: need[0].chunk_id.clone(), vector: vec![1.0, 0.0] }]);
        assert_eq!(idx.stats().embeddings, 1);
        assert!(idx.chunks_needing_embeddings("m".into(), 10).is_empty());
        assert!(matches!(DocumentIndex::from_ir_json("{}".into()), Err(IntelError::InvalidDocument { .. })));
        assert_eq!(document_id_for("content://x".into()).len(), 64);
    }
}
