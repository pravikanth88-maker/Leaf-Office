//! Okapi BM25 keyword index over chunks.

use std::collections::HashMap;

use serde::{Deserialize, Serialize};

use crate::chunker::Chunk;
use crate::tokens::terms;

const K1: f32 = 1.5;
const B: f32 = 0.75;
/// Score multiplier when the whole query appears as a phrase in the chunk.
const PHRASE_BOOST: f32 = 1.5;
/// Score multiplier for table chunks when the question asks for numbers.
const TABLE_BOOST: f32 = 1.3;
/// Weight given to domain synonym terms (lower than exact query terms so exact hits always win).
const SYNONYM_WEIGHT: f32 = 0.45;

/// Lightweight finance/office synonym groups for zero-model recall boost.
const SYNONYM_GROUPS: &[&[&str]] = &[
    &["final", "total", "grand", "net", "payable", "invoice", "sum"],
    &["cost", "price", "value", "amount", "charge", "fee", "rate"],
    &["tax", "gst", "vat", "cgst", "sgst", "igst"],
    &["due", "deadline", "expiry", "maturity", "payable"],
    &["salary", "pay", "wage", "compensation", "ctc"],
    &["buyer", "customer", "client", "recipient", "bill"],
    &["seller", "supplier", "vendor", "merchant"],
    &["penalty", "fine", "forfeit", "liquidated"],
    &["terminate", "termination", "cancel", "cancellation"],
    &["refund", "refundable", "return", "reimburse"],
];

fn expand_synonyms(base: &[String]) -> Vec<String> {
    let mut extra = Vec::new();
    for term in base {
        for group in SYNONYM_GROUPS {
            if group.contains(&term.as_str()) {
                for &syn in *group {
                    if syn != term.as_str() && !base.iter().any(|t| t == syn) && !extra.iter().any(|t: &String| t == syn) {
                        extra.push(syn.to_string());
                    }
                }
            }
        }
    }
    extra
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct Bm25Index {
    /// term → (chunk index, term frequency in that chunk).
    postings: HashMap<String, Vec<(u32, u16)>>,
    lengths: Vec<u32>,
    avg_len: f32,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Hit {
    pub chunk: usize,
    pub score: f32,
}

impl Bm25Index {
    pub fn build(chunks: &[Chunk]) -> Bm25Index {
        let mut postings: HashMap<String, Vec<(u32, u16)>> = HashMap::new();
        let mut lengths = Vec::with_capacity(chunks.len());
        for (i, chunk) in chunks.iter().enumerate() {
            let words = terms(&chunk.text);
            lengths.push(words.len() as u32);
            let mut tf: HashMap<String, u16> = HashMap::new();
            for w in words {
                let f = tf.entry(w).or_default();
                *f = f.saturating_add(1);
            }
            for (term, f) in tf {
                postings.entry(term).or_default().push((i as u32, f));
            }
        }
        let avg_len = if lengths.is_empty() { 0.0 } else { lengths.iter().sum::<u32>() as f32 / lengths.len() as f32 };
        Bm25Index { postings, lengths, avg_len }
    }

    pub fn len(&self) -> usize {
        self.lengths.len()
    }

    pub fn is_empty(&self) -> bool {
        self.lengths.is_empty()
    }

    /// Chunks containing words of [query], highest score first. [chunks] must be the ones the
    /// index was built from (used for the phrase check).
    pub fn search(&self, query: &str, chunks: &[Chunk], boost_tables: bool) -> Vec<Hit> {
        self.ranked(query, chunks, boost_tables, false)
    }

    /// Like [Self::search], but also finds related words (price for cost). For choosing what a
    /// model reads; someone searching for a word expects to see that word.
    pub fn search_related(&self, query: &str, chunks: &[Chunk], boost_tables: bool) -> Vec<Hit> {
        self.ranked(query, chunks, boost_tables, true)
    }

    fn ranked(&self, query: &str, chunks: &[Chunk], boost_tables: bool, related: bool) -> Vec<Hit> {
        let mut q = terms(query);
        q.sort();
        q.dedup();
        let n = self.lengths.len() as f32;
        let mut scores: HashMap<usize, f32> = HashMap::new();
        let add_term = |scores: &mut HashMap<usize, f32>, term: &str, weight: f32| {
            let Some(list) = self.postings.get(term) else { return };
            let idf = ((n - list.len() as f32 + 0.5) / (list.len() as f32 + 0.5) + 1.0).ln();
            for &(chunk, f) in list {
                let f = f as f32;
                let len = self.lengths[chunk as usize] as f32;
                let norm = 1.0 - B + B * len / self.avg_len.max(1.0);
                *scores.entry(chunk as usize).or_default() += weight * idf * f * (K1 + 1.0) / (f + K1 * norm);
            }
        };
        for term in &q {
            add_term(&mut scores, term, 1.0);
        }
        if related {
            for syn in expand_synonyms(&q) {
                add_term(&mut scores, &syn, SYNONYM_WEIGHT);
            }
        }
        let phrase = query.trim().to_lowercase();
        let check_phrase = q.len() >= 2;
        let mut hits: Vec<Hit> = scores
            .into_iter()
            .map(|(chunk, mut score)| {
                if let Some(c) = chunks.get(chunk) {
                    if check_phrase && c.text.to_lowercase().contains(&phrase) {
                        score *= PHRASE_BOOST;
                    }
                    if boost_tables && c.is_table {
                        score *= TABLE_BOOST;
                    }
                }
                Hit { chunk, score }
            })
            .collect();
        hits.sort_by(|a, b| b.score.total_cmp(&a.score).then(a.chunk.cmp(&b.chunk)));
        hits
    }

    pub fn to_bytes(&self) -> Vec<u8> {
        serde_json::to_vec(self).expect("index always serialises")
    }

    pub fn from_bytes(bytes: &[u8]) -> Option<Bm25Index> {
        serde_json::from_slice(bytes).ok()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn chunk(i: usize, text: &str, is_table: bool) -> Chunk {
        Chunk {
            id: format!("d:{i}"),
            unit_index: i as u32,
            unit_label: format!("Page {}", i + 1),
            section_path: vec![],
            source_nodes: vec![],
            is_table,
            text: text.into(),
            token_estimate: 10,
        }
    }

    #[test]
    fn ranks_by_relevance_and_boosts_phrases_and_tables() {
        let chunks = vec![
            chunk(0, "The tenant pays rent monthly. Late rent has a penalty.", false),
            chunk(1, "Penalty clause: a late fee of 2% per month applies.", false),
            chunk(2, "Garden maintenance is the landlord's job.", false),
            chunk(3, "Month | Rent\nJan | 20000\nFeb | 20000", true),
        ];
        let idx = Bm25Index::build(&chunks);
        let hits = idx.search("penalty clause", &chunks, false);
        assert_eq!(hits[0].chunk, 1);
        assert_eq!(hits.len(), 2);
        assert!(idx.search("garden", &chunks, false)[0].chunk == 2);
        assert!(idx.search("unknownword", &chunks, false).is_empty());
        let score = |hits: &[Hit], c: usize| hits.iter().find(|h| h.chunk == c).unwrap().score;
        let plain = idx.search("rent", &chunks, false);
        let boosted = idx.search("rent", &chunks, true);
        assert!((score(&boosted, 3) / score(&plain, 3) - TABLE_BOOST).abs() < 1e-4);
        assert_eq!(score(&boosted, 0), score(&plain, 0));
    }

    #[test]
    fn only_related_search_finds_synonyms() {
        let chunks = vec![chunk(0, "The rate is fixed.", false), chunk(1, "The price includes a fee.", false)];
        let idx = Bm25Index::build(&chunks);
        let exact: Vec<usize> = idx.search("rate", &chunks, false).iter().map(|h| h.chunk).collect();
        assert_eq!(exact, [0]);
        let related: Vec<usize> = idx.search_related("rate", &chunks, false).iter().map(|h| h.chunk).collect();
        assert_eq!(related, [0, 1]);
    }

    #[test]
    fn survives_serialisation() {
        let chunks = vec![chunk(0, "alpha beta", false), chunk(1, "beta gamma", false)];
        let idx = Bm25Index::build(&chunks);
        let back = Bm25Index::from_bytes(&idx.to_bytes()).unwrap();
        assert_eq!(back, idx);
        assert_eq!(back.search("gamma", &chunks, false)[0].chunk, 1);
    }
}
