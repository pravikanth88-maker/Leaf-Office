//! Vector search over chunk embeddings, and Reciprocal Rank Fusion with keyword hits.

use std::collections::HashMap;

/// Where chunk embeddings live. The flat store is enough for one open document on a phone
/// (10k chunks × 256 dims ≈ 10 MB); a different store can replace it without other changes.
pub trait VectorStore {
    fn upsert(&mut self, chunk: usize, vector: Vec<f32>);
    /// Closest chunks to [query] by cosine similarity, best first.
    fn search(&self, query: &[f32], top_k: usize) -> Vec<(usize, f32)>;
    fn len(&self) -> usize;
    fn is_empty(&self) -> bool {
        self.len() == 0
    }
}

/// Brute-force cosine search over normalised vectors.
#[derive(Debug, Clone, Default)]
pub struct FlatVectorStore {
    dim: usize,
    vectors: HashMap<usize, Vec<f32>>,
}

impl FlatVectorStore {
    pub fn new(dim: usize) -> Self {
        FlatVectorStore { dim, vectors: HashMap::new() }
    }

    pub fn dim(&self) -> usize {
        self.dim
    }

    pub fn contains(&self, chunk: usize) -> bool {
        self.vectors.contains_key(&chunk)
    }
}

/// [v] scaled to length 1 (unchanged if it is all zeros).
pub fn normalise(mut v: Vec<f32>) -> Vec<f32> {
    let len = v.iter().map(|x| x * x).sum::<f32>().sqrt();
    if len > 0.0 {
        v.iter_mut().for_each(|x| *x /= len);
    }
    v
}

impl VectorStore for FlatVectorStore {
    fn upsert(&mut self, chunk: usize, vector: Vec<f32>) {
        // Embeddings may come longer (Matryoshka models): keep the first `dim` values.
        let mut v = vector;
        v.truncate(self.dim);
        if v.len() == self.dim {
            self.vectors.insert(chunk, normalise(v));
        }
    }

    fn search(&self, query: &[f32], top_k: usize) -> Vec<(usize, f32)> {
        if query.len() < self.dim {
            return Vec::new();
        }
        let q = normalise(query[..self.dim].to_vec());
        let mut scored: Vec<(usize, f32)> =
            self.vectors.iter().map(|(&c, v)| (c, v.iter().zip(&q).map(|(a, b)| a * b).sum())).collect();
        scored.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));
        scored.truncate(top_k);
        scored
    }

    fn len(&self) -> usize {
        self.vectors.len()
    }
}

/// Reciprocal Rank Fusion of several ranked lists of chunk indexes (best first).
pub fn rrf(lists: &[Vec<usize>], k: f32) -> Vec<(usize, f32)> {
    let mut scores: HashMap<usize, f32> = HashMap::new();
    for list in lists {
        for (rank, &chunk) in list.iter().enumerate() {
            *scores.entry(chunk).or_default() += 1.0 / (k + rank as f32 + 1.0);
        }
    }
    let mut out: Vec<(usize, f32)> = scores.into_iter().collect();
    out.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn finds_nearest_and_truncates_long_embeddings() {
        let mut store = FlatVectorStore::new(2);
        store.upsert(0, vec![1.0, 0.0, 9.0]);
        store.upsert(1, vec![0.0, 1.0]);
        store.upsert(2, vec![0.7, 0.7]);
        store.upsert(3, vec![1.0]); // too short: ignored
        assert_eq!(store.len(), 3);
        let hits = store.search(&[1.0, 0.1], 2);
        assert_eq!(hits[0].0, 0);
        assert_eq!(hits[1].0, 2);
    }

    #[test]
    fn rrf_rewards_agreement() {
        let fused = rrf(&[vec![1, 2, 3], vec![3, 1, 4]], 60.0);
        assert_eq!(fused[0].0, 1);
        assert_eq!(fused[1].0, 3);
        assert_eq!(fused.len(), 4);
    }
}
