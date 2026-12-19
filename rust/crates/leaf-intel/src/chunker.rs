//! Structure-aware chunking of a [DocumentIr].
//!
//! Chunks never cross a page or sheet (so a citation names one place), start a new chunk at each
//! heading, keep small tables whole, split large tables by rows with the header repeated, and cut
//! prose only between sentences, carrying a little overlap into the next chunk.

use leaf_ir::{Block, DocumentIr, DocumentUnit, NodeId, SheetUnit, table_text};
use serde::{Deserialize, Serialize};

use crate::tokens::{estimate_tokens, sentences};

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Chunk {
    /// `{doc_id}:{n}`.
    pub id: String,
    pub unit_index: u32,
    /// "Page 12", or "Sheet1!A2:F31" for spreadsheet rows.
    pub unit_label: String,
    /// Headings above this chunk, outermost first.
    pub section_path: Vec<String>,
    pub source_nodes: Vec<NodeId>,
    pub is_table: bool,
    pub text: String,
    pub token_estimate: u32,
}

#[derive(Debug, Clone, Copy)]
pub struct ChunkOptions {
    /// Aim for chunks about this size.
    pub target_tokens: u32,
    /// Never exceed this (except one unsplittable sentence or table row).
    pub max_tokens: u32,
    /// Prose carried from the end of a full chunk into the next one.
    pub overlap_tokens: u32,
    /// Spreadsheet rows per chunk.
    pub sheet_rows: u32,
}

impl Default for ChunkOptions {
    fn default() -> Self {
        ChunkOptions { target_tokens: 380, max_tokens: 450, overlap_tokens: 50, sheet_rows: 30 }
    }
}

struct Piece {
    text: String,
    node: NodeId,
}

struct Builder<'a> {
    doc_id: &'a str,
    opts: ChunkOptions,
    out: Vec<Chunk>,
    // Current page chunk being filled.
    unit_index: u32,
    unit_label: String,
    path: Vec<(u8, String)>,
    pieces: Vec<Piece>,
    tokens: u32,
}

impl<'a> Builder<'a> {
    fn section_path(&self) -> Vec<String> {
        self.path.iter().map(|(_, t)| t.clone()).collect()
    }

    fn push_chunk(&mut self, text: String, nodes: Vec<NodeId>, is_table: bool, label: String) {
        if text.trim().is_empty() {
            return;
        }
        let id = format!("{}:{}", self.doc_id, self.out.len());
        let token_estimate = estimate_tokens(&text);
        self.out.push(Chunk {
            id,
            unit_index: self.unit_index,
            unit_label: label,
            section_path: self.section_path(),
            source_nodes: nodes,
            is_table,
            text,
            token_estimate,
        });
    }

    /// Emits the prose collected so far. With [overlap], the last sentences (up to the overlap
    /// budget) start the next chunk.
    fn flush(&mut self, overlap: bool) {
        if self.pieces.is_empty() {
            return;
        }
        let pieces = std::mem::take(&mut self.pieces);
        self.tokens = 0;
        let text = pieces.iter().map(|p| p.text.trim_end()).collect::<Vec<_>>().join("\n");
        let mut nodes: Vec<NodeId> = Vec::new();
        for p in &pieces {
            if !nodes.contains(&p.node) {
                nodes.push(p.node.clone());
            }
        }
        let label = self.unit_label.clone();
        self.push_chunk(text, nodes, false, label);
        if overlap && self.opts.overlap_tokens > 0 {
            let last = pieces.last().unwrap();
            let mut carried: Vec<&str> = Vec::new();
            let mut t = 0;
            for s in sentences(&last.text).into_iter().rev() {
                let st = estimate_tokens(s);
                if t + st > self.opts.overlap_tokens {
                    break;
                }
                t += st;
                carried.insert(0, s);
            }
            // Carrying everything that was just emitted would only repeat it.
            let whole = pieces.len() == 1 && carried.len() == sentences(&last.text).len();
            if !carried.is_empty() && !whole {
                let text = carried.concat();
                self.tokens = estimate_tokens(&text);
                self.pieces.push(Piece { text, node: last.node.clone() });
            }
        }
    }

    fn add_prose(&mut self, text: &str, node: &NodeId) {
        let tokens = estimate_tokens(text);
        if tokens > self.opts.max_tokens {
            // Too long for one chunk: feed it sentence by sentence, grouped.
            let mut group = String::new();
            let mut gt = 0;
            for s in sentences(text) {
                let st = estimate_tokens(s);
                if gt > 0 && gt + st > self.opts.target_tokens {
                    self.add_piece(std::mem::take(&mut group), node, gt);
                    gt = 0;
                }
                group.push_str(s);
                gt += st;
            }
            if !group.is_empty() {
                self.add_piece(group, node, gt);
            }
        } else {
            self.add_piece(text.to_string(), node, tokens);
        }
    }

    fn add_piece(&mut self, text: String, node: &NodeId, tokens: u32) {
        if !self.pieces.is_empty() && self.tokens + tokens > self.opts.max_tokens {
            self.flush(true);
        }
        self.tokens += tokens;
        self.pieces.push(Piece { text, node: node.clone() });
        if self.tokens >= self.opts.target_tokens {
            self.flush(true);
        }
    }

    fn add_table(&mut self, header: &[String], rows: &[Vec<String>], caption: Option<&str>, node: &NodeId) {
        self.flush(false);
        let prefix = caption.map(|c| format!("{c}\n")).unwrap_or_default();
        let whole = format!("{prefix}{}", table_text(header, rows));
        let label = self.unit_label.clone();
        if estimate_tokens(&whole) <= self.opts.max_tokens {
            self.push_chunk(whole, vec![node.clone()], true, label);
            return;
        }
        let head = format!("{prefix}{}", if header.is_empty() { String::new() } else { header.join(" | ") + "\n" });
        let head_tokens = estimate_tokens(&head);
        let mut body: Vec<String> = Vec::new();
        let mut bt = head_tokens;
        for row in rows {
            let line = row.join(" | ");
            let lt = estimate_tokens(&line) + 1;
            if !body.is_empty() && bt + lt > self.opts.max_tokens {
                self.push_chunk(format!("{head}{}", body.join("\n")), vec![node.clone()], true, label.clone());
                body.clear();
                bt = head_tokens;
            }
            body.push(line);
            bt += lt;
        }
        if !body.is_empty() {
            self.push_chunk(format!("{head}{}", body.join("\n")), vec![node.clone()], true, label);
        }
    }
}

/// Column letters for a 0-based column: 0 → A, 25 → Z, 26 → AA.
pub fn column_name(mut col: u32) -> String {
    let mut s = Vec::new();
    loop {
        s.push(b'A' + (col % 26) as u8);
        if col < 26 {
            break;
        }
        col = col / 26 - 1;
    }
    s.reverse();
    String::from_utf8(s).unwrap()
}

/// Splits [ir] into chunks.
pub fn chunk_document(ir: &DocumentIr, opts: ChunkOptions) -> Vec<Chunk> {
    let mut b = Builder {
        doc_id: &ir.id,
        opts,
        out: Vec::new(),
        unit_index: 0,
        unit_label: String::new(),
        path: Vec::new(),
        pieces: Vec::new(),
        tokens: 0,
    };
    for unit in &ir.units {
        match unit {
            DocumentUnit::Page(page) => {
                b.flush(false);
                b.unit_index = page.index;
                b.unit_label = page.label.clone();
                for block in &page.blocks {
                    let node = &block.provenance().node_id;
                    match block {
                        Block::Heading { level, text, .. } => {
                            b.flush(false);
                            b.path.retain(|(l, _)| l < level);
                            b.path.push((*level, text.clone()));
                            b.add_piece(text.clone(), node, estimate_tokens(text));
                        }
                        Block::Table(t) => b.add_table(&t.header, &t.rows, t.caption.as_deref(), node),
                        Block::Image { caption: None, .. } => {}
                        other => b.add_prose(&other.text(), node),
                    }
                }
                b.flush(false);
            }
            DocumentUnit::Sheet(sheet) => {
                b.flush(false);
                b.path.clear();
                b.unit_index = sheet.index;
                chunk_sheet(&mut b, sheet);
            }
        }
    }
    b.flush(false);
    b.out
}

fn chunk_sheet(b: &mut Builder, sheet: &SheetUnit) {
    let rows = sheet.rows();
    let header = sheet.header_row.and_then(|h| rows.iter().find(|(r, _)| *r == h));
    let header_text = header
        .map(|(_, cells)| cells.iter().map(|c| c.display.as_str()).collect::<Vec<_>>().join(" | "))
        .unwrap_or_default();
    let last_col = column_name(sheet.col_count.saturating_sub(1));
    let body: Vec<_> = rows.iter().filter(|(r, _)| Some(*r) != sheet.header_row).collect();
    for window in body.chunks(b.opts.sheet_rows.max(1) as usize) {
        let first = window.first().unwrap().0;
        let last = window.last().unwrap().0;
        let mut text = format!("Sheet {}", sheet.name);
        if !header_text.is_empty() {
            text.push('\n');
            text.push_str(&header_text);
        }
        for (r, cells) in window {
            text.push_str(&format!("\nRow {}: ", r + 1));
            text.push_str(&cells.iter().map(|c| c.display.as_str()).collect::<Vec<_>>().join(" | "));
        }
        let label = format!("{}!A{}:{}{}", sheet.name, first + 1, last_col, last + 1);
        let node = format!("s{}-r{}:{}", sheet.index, first, last);
        b.push_chunk(text, vec![node], true, label);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use leaf_ir::{DocKind, DocumentMetadata, PageUnit, Provenance, SheetCell, TableBlock};

    fn prov(id: &str) -> Provenance {
        Provenance {
            node_id: id.into(),
            unit_index: 0,
            unit_label: "Page 1".into(),
            bbox: None,
            line_hint: None,
            reading_order: 0,
            confidence: 1.0,
        }
    }

    fn doc(blocks: Vec<Block>) -> DocumentIr {
        DocumentIr {
            id: "d".into(),
            kind: DocKind::Pdf,
            revision: 0,
            metadata: DocumentMetadata::default(),
            outline: vec![],
            units: vec![DocumentUnit::Page(PageUnit { index: 0, label: "Page 1".into(), blocks })],
        }
    }

    fn sentence_para(id: &str, n: usize) -> Block {
        let text = (0..n).map(|i| format!("Sentence number {i} talks about rent and deposits. ")).collect::<String>();
        Block::Paragraph { provenance: prov(id), text }
    }

    #[test]
    fn heading_starts_a_chunk_and_sets_the_path() {
        let ir = doc(vec![
            Block::Heading { provenance: prov("h1"), level: 1, text: "Lease".into() },
            sentence_para("p1", 2),
            Block::Heading { provenance: prov("h2"), level: 2, text: "Payment".into() },
            sentence_para("p2", 2),
        ]);
        let chunks = chunk_document(&ir, ChunkOptions::default());
        assert_eq!(chunks.len(), 2);
        assert!(chunks[0].text.starts_with("Lease"));
        assert_eq!(chunks[1].section_path, ["Lease", "Payment"]);
        assert_eq!(chunks[1].source_nodes, ["h2", "p2"]);
        assert_eq!(chunks[1].id, "d:1");
    }

    #[test]
    fn long_prose_is_split_within_budget_with_overlap() {
        let ir = doc(vec![sentence_para("p", 120)]);
        let opts = ChunkOptions::default();
        let chunks = chunk_document(&ir, opts);
        assert!(chunks.len() >= 4, "{}", chunks.len());
        for c in &chunks {
            assert!(c.token_estimate <= opts.max_tokens + 20, "{}", c.token_estimate);
        }
        // The second chunk repeats the end of the first (up to the overlap budget).
        let first = sentences(&chunks[0].text);
        let last_sentence = first.last().unwrap().trim().to_string();
        let second_start = sentences(&chunks[1].text)[0].trim().to_string();
        assert!(chunks[1].text.contains(&last_sentence), "{}", chunks[1].text);
        assert!(first.iter().any(|s| s.trim() == second_start), "{second_start}");
        assert!(chunks[1].text.find(&last_sentence).unwrap() < 200);
    }

    #[test]
    fn small_table_stays_whole_and_large_table_repeats_header() {
        let header = vec!["Item".to_string(), "Price".to_string()];
        let small = Block::Table(TableBlock {
            provenance: prov("t1"),
            caption: None,
            header: header.clone(),
            rows: vec![vec!["Pens".into(), "40".into()]],
        });
        let big_rows: Vec<Vec<String>> =
            (0..400).map(|i| vec![format!("Item number {i} long name"), format!("{i}.00")]).collect();
        let big = Block::Table(TableBlock { provenance: prov("t2"), caption: None, header, rows: big_rows });
        let chunks = chunk_document(&doc(vec![small, big]), ChunkOptions::default());
        assert_eq!(chunks[0].text, "Item | Price\nPens | 40");
        assert!(chunks.len() > 3);
        for c in &chunks[1..] {
            assert!(c.is_table);
            assert!(c.text.starts_with("Item | Price\n"));
            // Never split mid-row: every line after the header has both cells.
            for line in c.text.lines().skip(1) {
                assert_eq!(line.split(" | ").count(), 2, "{line}");
            }
        }
    }

    #[test]
    fn sheets_chunk_by_rows_with_header_and_range_label() {
        let mut cells = vec![
            SheetCell { row: 0, col: 0, display: "Name".into(), formula: None },
            SheetCell { row: 0, col: 1, display: "Amount".into(), formula: None },
        ];
        for r in 1..=70 {
            cells.push(SheetCell { row: r, col: 0, display: format!("n{r}"), formula: None });
            cells.push(SheetCell { row: r, col: 1, display: format!("{r}"), formula: None });
        }
        let ir = DocumentIr {
            id: "s".into(),
            kind: DocKind::Spreadsheet,
            revision: 0,
            metadata: DocumentMetadata::default(),
            outline: vec![],
            units: vec![DocumentUnit::Sheet(SheetUnit {
                index: 0,
                name: "Sales".into(),
                row_count: 71,
                col_count: 2,
                header_row: Some(0),
                cells,
            })],
        };
        let chunks = chunk_document(&ir, ChunkOptions::default());
        assert_eq!(chunks.len(), 3);
        assert_eq!(chunks[0].unit_label, "Sales!A2:B31");
        assert!(chunks[1].text.starts_with("Sheet Sales\nName | Amount\nRow 32: n31 | 31"));
    }

    #[test]
    fn column_names() {
        assert_eq!(column_name(0), "A");
        assert_eq!(column_name(25), "Z");
        assert_eq!(column_name(26), "AA");
        assert_eq!(column_name(701), "ZZ");
        assert_eq!(column_name(702), "AAA");
    }
}
