//! Fitting retrieved chunks into a small model's context window.

use serde::{Deserialize, Serialize};

use crate::chunker::Chunk;
use crate::tokens::{estimate_tokens, sentences};

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct ContextBudget {
    /// The model's whole context window: 2048, 4096, …
    pub context_tokens: u32,
    /// System prompt + question + document outline.
    pub reserved_prompt: u32,
    /// Room left for the answer.
    pub reserved_reply: u32,
    pub max_sources: u32,
    pub max_table_rows: u32,
}

impl Default for ContextBudget {
    fn default() -> Self {
        ContextBudget { context_tokens: 4096, reserved_prompt: 600, reserved_reply: 512, max_sources: 6, max_table_rows: 40 }
    }
}

impl ContextBudget {
    pub fn available(&self) -> u32 {
        self.context_tokens.saturating_sub(self.reserved_prompt + self.reserved_reply)
    }
}

/// One numbered source handed to the model as `[S{number}]`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PackedSource {
    pub number: u32,
    pub chunk_id: String,
    pub unit_index: u32,
    pub unit_label: String,
    pub section_path: Vec<String>,
    pub source_nodes: Vec<String>,
    pub is_table: bool,
    pub text: String,
    pub tokens: u32,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct PackedContext {
    pub sources: Vec<PackedSource>,
    pub used_tokens: u32,
    /// True when relevant material was left out or cut short to fit.
    pub truncated: bool,
}

/// True when the question is likely answered by numbers (so tables come first).
pub fn wants_numbers(question: &str) -> bool {
    let q = question.to_lowercase();
    q.chars().any(|c| c.is_ascii_digit())
        || ["total", "sum", "how much", "how many", "amount", "price", "cost", "average", "percent", "balance", "rate"]
            .iter()
            .any(|w| q.contains(w))
}

/// Keeps the first [max_rows] rows of a table chunk (after its header lines). Returns the text
/// and whether anything was cut.
fn trim_table(chunk: &Chunk, max_rows: u32) -> (String, bool) {
    let lines: Vec<&str> = chunk.text.lines().collect();
    // Sheet chunks start "Sheet name" + header; PDF/Word tables start with the header.
    let head = if chunk.text.starts_with("Sheet ") { 2 } else { 1 };
    let keep = head + max_rows as usize;
    if lines.len() <= keep {
        (chunk.text.clone(), false)
    } else {
        (lines[..keep].join("\n"), true)
    }
}

/// Packs [ranked] chunks (indexes into [chunks], best first) into [budget]. Chunks whose source
/// blocks were already included are skipped; chunks too large for what is left are skipped in
/// favour of smaller ones further down. Never exceeds `budget.available()`.
pub fn pack(ranked: &[usize], chunks: &[Chunk], budget: &ContextBudget) -> PackedContext {
    let available = budget.available();
    let mut out = PackedContext::default();
    let mut seen_chunks: Vec<usize> = Vec::new();
    for &i in ranked {
        if out.sources.len() as u32 >= budget.max_sources {
            out.truncated = true;
            break;
        }
        let Some(chunk) = chunks.get(i) else { continue };
        if seen_chunks.contains(&i) {
            continue;
        }
        // Overlapping prose chunks share a node; tables split by rows share one too but each
        // part holds different rows, so only prose is de-duplicated.
        let duplicate = !chunk.is_table
            && out.sources.iter().any(|s| !s.is_table && s.unit_index == chunk.unit_index && s.source_nodes == chunk.source_nodes);
        if duplicate {
            continue;
        }
        let (text, cut) = if chunk.is_table { trim_table(chunk, budget.max_table_rows) } else { (chunk.text.clone(), false) };
        // Source header line: "[S3] Page 12 · Lease > Payment".
        let header = source_header(out.sources.len() as u32 + 1, chunk);
        let tokens = estimate_tokens(&text) + estimate_tokens(&header) + 1;
        if out.used_tokens + tokens > available {
            out.truncated = true;
            continue;
        }
        out.truncated |= cut;
        out.used_tokens += tokens;
        seen_chunks.push(i);
        out.sources.push(PackedSource {
            number: out.sources.len() as u32 + 1,
            chunk_id: chunk.id.clone(),
            unit_index: chunk.unit_index,
            unit_label: chunk.unit_label.clone(),
            section_path: chunk.section_path.clone(),
            source_nodes: chunk.source_nodes.clone(),
            is_table: chunk.is_table,
            text,
            tokens,
        });
    }
    out
}

/// The shortest page excerpt worth giving a model.
const MIN_EXCERPT_TOKENS: u32 = 48;

/// Packs [units] (each page's first chunk and full text, in document order) for a summary. Short
/// pages are kept whole and long ones cut to an equal share; when there are too many pages for a
/// useful excerpt each, an even spread of them is used. `max_sources` does not apply.
pub fn pack_overview(units: &[(&Chunk, String)], budget: &ContextBudget) -> PackedContext {
    let available = budget.available();
    let mut out = PackedContext::default();
    // The number is replaced below; a long one keeps the estimate on the safe side.
    let header_cost = |chunk: &Chunk| estimate_tokens(&source_header(9999, chunk)) + 1;
    let smallest = units.iter().map(|(c, _)| header_cost(c)).max().unwrap_or(0) + MIN_EXCERPT_TOKENS;
    let whole: u32 = units.iter().map(|(c, t)| header_cost(c) + estimate_tokens(t)).sum();
    let fits = (available / smallest.max(1)) as usize;
    let picked: Vec<usize> = if whole <= available || units.len() <= fits {
        (0..units.len()).collect()
    } else {
        match fits {
            0 => vec![],
            1 => vec![0],
            n => (0..n).map(|i| i * (units.len() - 1) / (n - 1)).collect(),
        }
    };
    out.truncated = picked.len() < units.len();

    // The largest share that, with shorter pages kept whole, still fits.
    let mut left = available.saturating_sub(picked.iter().map(|&i| header_cost(units[i].0)).sum());
    let mut sizes: Vec<u32> = picked.iter().map(|&i| estimate_tokens(&units[i].1)).collect();
    sizes.sort_unstable();
    let mut share = u32::MAX;
    for (i, size) in sizes.iter().enumerate() {
        let equal = left / (sizes.len() - i) as u32;
        if *size > equal {
            share = equal;
            break;
        }
        left -= size;
    }

    for i in picked {
        let (chunk, full) = &units[i];
        let cut = estimate_tokens(full) > share;
        let text = if cut { excerpt(full, share) } else { full.clone() };
        out.truncated |= cut;
        if text.is_empty() {
            continue;
        }
        let number = out.sources.len() as u32 + 1;
        let tokens = estimate_tokens(&text) + header_cost(chunk);
        out.used_tokens += tokens;
        out.sources.push(PackedSource {
            number,
            chunk_id: chunk.id.clone(),
            unit_index: chunk.unit_index,
            unit_label: chunk.unit_label.clone(),
            section_path: chunk.section_path.clone(),
            source_nodes: chunk.source_nodes.clone(),
            is_table: chunk.is_table,
            text,
            tokens,
        });
    }
    out
}

/// The start of [text] in whole sentences, at most [max_tokens].
fn excerpt(text: &str, max_tokens: u32) -> String {
    let mut out = String::new();
    for sentence in sentences(text) {
        let next = format!("{out}{sentence}");
        if estimate_tokens(&next) > max_tokens {
            break;
        }
        out = next;
    }
    if out.is_empty() {
        // One sentence longer than the whole share.
        let mut n = text.chars().count();
        while n > 0 {
            out = text.chars().take(n).collect();
            if estimate_tokens(&out) <= max_tokens {
                break;
            }
            n = n * 3 / 4;
        }
        if n == 0 {
            out.clear();
        }
    }
    out.trim_end().to_string()
}

/// The line that introduces a source in the prompt.
pub fn source_header(number: u32, chunk: &Chunk) -> String {
    if chunk.section_path.is_empty() {
        format!("[S{number}] {}", chunk.unit_label)
    } else {
        format!("[S{number}] {} · {}", chunk.unit_label, chunk.section_path.join(" > "))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn chunk(i: u32, text: &str, nodes: &[&str], is_table: bool) -> Chunk {
        Chunk {
            id: format!("d:{i}"),
            unit_index: i,
            unit_label: format!("Page {}", i + 1),
            section_path: vec![],
            source_nodes: nodes.iter().map(|s| s.to_string()).collect(),
            is_table,
            text: text.into(),
            token_estimate: estimate_tokens(text),
        }
    }

    #[test]
    fn never_overflows_and_prefers_what_fits() {
        let big = "word ".repeat(2000);
        let chunks = vec![chunk(0, &big, &["a"], false), chunk(1, "small answer here", &["b"], false)];
        let budget = ContextBudget { context_tokens: 1200, ..ContextBudget::default() };
        let packed = pack(&[0, 1], &chunks, &budget);
        assert_eq!(packed.sources.len(), 1);
        assert_eq!(packed.sources[0].chunk_id, "d:1");
        assert_eq!(packed.sources[0].number, 1);
        assert!(packed.truncated);
        assert!(packed.used_tokens <= budget.available());
    }

    #[test]
    fn dedupes_and_caps_sources_and_table_rows() {
        let rows = (0..100).map(|i| format!("r{i} | {i}")).collect::<Vec<_>>().join("\n");
        let table = format!("Item | Qty\n{rows}");
        let chunks = vec![
            chunk(0, "alpha", &["p0-b00"], false),
            chunk(0, "alpha again", &["p0-b00"], false),
            chunk(1, &table, &["p1-t00"], true),
        ];
        let packed = pack(&[0, 1, 2], &chunks, &ContextBudget::default());
        assert_eq!(packed.sources.len(), 2);
        assert_eq!(packed.sources[1].text.lines().count(), 41);
        assert!(packed.truncated);

        let many: Vec<Chunk> = (0..10).map(|i| chunk(i, "x", &[&format!("n{i}")], false)).collect();
        let idx: Vec<usize> = (0..10).collect();
        assert_eq!(pack(&idx, &many, &ContextBudget::default()).sources.len(), 6);
    }

    #[test]
    fn number_questions() {
        assert!(wants_numbers("What is the total rent for 2025?"));
        assert!(wants_numbers("how much is the deposit"));
        assert!(!wants_numbers("Who is the landlord?"));
    }
}
