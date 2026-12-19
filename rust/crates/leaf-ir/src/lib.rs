//! Leaf Office common document model (IR).
//!
//! Every format (PDF, Word, spreadsheet, EPUB, text) maps into one structured representation.
//! Blocks keep their structure (tables stay rows and cells, never Markdown) and every block carries
//! [Provenance], so search hits and AI answers can point back to the exact page, line or cell.

use serde::{Deserialize, Serialize};

pub type DocumentId = String;
/// Stable id of a block. PDF: `p42-b07`, `p42-t01`, `p42-i00`; Word: `w-l118`; sheet: `s0-r40`.
pub type NodeId = String;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum DocKind {
    Pdf,
    Word,
    Spreadsheet,
    Epub,
    PlainText,
}

/// A rectangle in PDF points, top-left origin.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct BBox {
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub height: f32,
}

impl BBox {
    /// The smallest box holding both.
    pub fn union(self, other: BBox) -> BBox {
        let x = self.x.min(other.x);
        let y = self.y.min(other.y);
        let right = (self.x + self.width).max(other.x + other.width);
        let bottom = (self.y + self.height).max(other.y + other.height);
        BBox { x, y, width: right - x, height: bottom - y }
    }
}

/// Where a block came from.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Provenance {
    pub node_id: NodeId,
    /// Page index (PDF, Word, EPUB) or sheet index, 0-based.
    pub unit_index: u32,
    /// "Page 42", "Sheet1".
    pub unit_label: String,
    /// PDF only, in points.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub bbox: Option<BBox>,
    /// Word only: line index in the editor draft at the document's revision.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub line_hint: Option<u32>,
    pub reading_order: u32,
    /// 1.0 for native text; lower for heuristics (PDF tables, headings).
    pub confidence: f32,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct DocumentMetadata {
    #[serde(default)]
    pub title: Option<String>,
    #[serde(default)]
    pub author: Option<String>,
    #[serde(default)]
    pub language: Option<String>,
    #[serde(default)]
    pub unit_count: u32,
    #[serde(default)]
    pub word_count: u64,
    #[serde(default)]
    pub table_count: u32,
    #[serde(default)]
    pub image_count: u32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct OutlineEntry {
    pub id: NodeId,
    pub title: String,
    pub level: u8,
    pub unit_index: u32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct TableBlock {
    pub provenance: Provenance,
    #[serde(default)]
    pub caption: Option<String>,
    /// Header cells; empty when the table has no recognisable header row.
    pub header: Vec<String>,
    pub rows: Vec<Vec<String>>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum Block {
    Heading { provenance: Provenance, level: u8, text: String },
    Paragraph { provenance: Provenance, text: String },
    List { provenance: Provenance, ordered: bool, items: Vec<String> },
    Quote { provenance: Provenance, text: String },
    Table(TableBlock),
    Image { provenance: Provenance, caption: Option<String>, width_px: u32, height_px: u32 },
}

impl Block {
    pub fn provenance(&self) -> &Provenance {
        match self {
            Block::Heading { provenance, .. }
            | Block::Paragraph { provenance, .. }
            | Block::List { provenance, .. }
            | Block::Quote { provenance, .. }
            | Block::Image { provenance, .. } => provenance,
            Block::Table(t) => &t.provenance,
        }
    }

    /// The block as plain text: table rows on their own lines with cells joined by " | ".
    pub fn text(&self) -> String {
        match self {
            Block::Heading { text, .. } | Block::Paragraph { text, .. } | Block::Quote { text, .. } => text.clone(),
            Block::List { items, ordered, .. } => items
                .iter()
                .enumerate()
                .map(|(i, it)| if *ordered { format!("{}. {it}", i + 1) } else { format!("• {it}") })
                .collect::<Vec<_>>()
                .join("\n"),
            Block::Table(t) => table_text(&t.header, &t.rows),
            Block::Image { caption, .. } => caption.clone().unwrap_or_default(),
        }
    }

    pub fn is_table(&self) -> bool {
        matches!(self, Block::Table(_))
    }
}

/// Table rows as text lines, header first.
pub fn table_text(header: &[String], rows: &[Vec<String>]) -> String {
    let mut lines = Vec::with_capacity(rows.len() + 1);
    if !header.is_empty() {
        lines.push(header.join(" | "));
    }
    lines.extend(rows.iter().map(|r| r.join(" | ")));
    lines.join("\n")
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PageUnit {
    pub index: u32,
    pub label: String,
    pub blocks: Vec<Block>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SheetCell {
    pub row: u32,
    pub col: u32,
    pub display: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub formula: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SheetUnit {
    pub index: u32,
    pub name: String,
    pub row_count: u32,
    pub col_count: u32,
    #[serde(default)]
    pub header_row: Option<u32>,
    /// Non-empty cells only.
    pub cells: Vec<SheetCell>,
}

impl SheetUnit {
    /// Cells grouped by row, in row order, each row's cells in column order.
    pub fn rows(&self) -> Vec<(u32, Vec<&SheetCell>)> {
        let mut cells: Vec<&SheetCell> = self.cells.iter().collect();
        cells.sort_by_key(|c| (c.row, c.col));
        let mut rows: Vec<(u32, Vec<&SheetCell>)> = Vec::new();
        for c in cells {
            match rows.last_mut() {
                Some((r, v)) if *r == c.row => v.push(c),
                _ => rows.push((c.row, vec![c])),
            }
        }
        rows
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum DocumentUnit {
    Page(PageUnit),
    Sheet(SheetUnit),
}

impl DocumentUnit {
    pub fn index(&self) -> u32 {
        match self {
            DocumentUnit::Page(p) => p.index,
            DocumentUnit::Sheet(s) => s.index,
        }
    }

    pub fn label(&self) -> &str {
        match self {
            DocumentUnit::Page(p) => &p.label,
            DocumentUnit::Sheet(s) => &s.name,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct DocumentIr {
    pub id: DocumentId,
    pub kind: DocKind,
    /// Increases on every edit of an open document, so stale citations can be detected.
    #[serde(default)]
    pub revision: u64,
    #[serde(default)]
    pub metadata: DocumentMetadata,
    #[serde(default)]
    pub outline: Vec<OutlineEntry>,
    pub units: Vec<DocumentUnit>,
}

#[derive(Debug)]
pub enum IrError {
    Json(String),
}

impl std::fmt::Display for IrError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            IrError::Json(m) => write!(f, "invalid document IR: {m}"),
        }
    }
}

impl std::error::Error for IrError {}

impl DocumentIr {
    pub fn from_json(json: &str) -> Result<DocumentIr, IrError> {
        serde_json::from_str(json).map_err(|e| IrError::Json(e.to_string()))
    }

    pub fn to_json(&self) -> String {
        serde_json::to_string(self).expect("IR always serialises")
    }

    /// Every block of every page, in document order.
    pub fn iter_blocks(&self) -> impl Iterator<Item = &Block> {
        self.units.iter().flat_map(|u| match u {
            DocumentUnit::Page(p) => p.blocks.iter(),
            DocumentUnit::Sheet(_) => [].iter(),
        })
    }

    pub fn find_block(&self, id: &str) -> Option<&Block> {
        self.iter_blocks().find(|b| b.provenance().node_id == id)
    }

    /// Plain text of one page or sheet.
    pub fn unit_text(&self, unit_index: u32) -> Option<String> {
        let unit = self.units.iter().find(|u| u.index() == unit_index)?;
        Some(match unit {
            DocumentUnit::Page(p) => p.blocks.iter().map(Block::text).collect::<Vec<_>>().join("\n\n"),
            DocumentUnit::Sheet(s) => s
                .rows()
                .iter()
                .map(|(_, cells)| cells.iter().map(|c| c.display.as_str()).collect::<Vec<_>>().join(" | "))
                .collect::<Vec<_>>()
                .join("\n"),
        })
    }

    /// Fills in the counts in [metadata] from the content. Title and author are left alone.
    pub fn compute_metadata(&mut self) {
        let mut words = 0u64;
        let mut tables = 0u32;
        let mut images = 0u32;
        for unit in &self.units {
            match unit {
                DocumentUnit::Page(p) => {
                    for b in &p.blocks {
                        words += match b {
                            Block::Table(t) => {
                                tables += 1;
                                t.header.iter().chain(t.rows.iter().flatten()).map(|c| word_count(c)).sum()
                            }
                            Block::Image { .. } => {
                                images += 1;
                                word_count(&b.text())
                            }
                            _ => word_count(&b.text()),
                        };
                    }
                }
                DocumentUnit::Sheet(s) => {
                    words += s.cells.iter().map(|c| word_count(&c.display)).sum::<u64>();
                }
            }
        }
        self.metadata.unit_count = self.units.len() as u32;
        self.metadata.word_count = words;
        self.metadata.table_count = tables;
        self.metadata.image_count = images;
    }
}

fn word_count(text: &str) -> u64 {
    text.split_whitespace().filter(|w| w.chars().any(char::is_alphanumeric)).count() as u64
}

#[cfg(test)]
mod tests {
    use super::*;

    fn prov(id: &str, unit: u32) -> Provenance {
        Provenance {
            node_id: id.into(),
            unit_index: unit,
            unit_label: format!("Page {}", unit + 1),
            bbox: None,
            line_hint: None,
            reading_order: 0,
            confidence: 1.0,
        }
    }

    fn sample() -> DocumentIr {
        let mut ir = DocumentIr {
            id: "doc".into(),
            kind: DocKind::Pdf,
            revision: 0,
            metadata: DocumentMetadata::default(),
            outline: vec![],
            units: vec![DocumentUnit::Page(PageUnit {
                index: 0,
                label: "Page 1".into(),
                blocks: vec![
                    Block::Heading { provenance: prov("p0-b00", 0), level: 1, text: "Prices".into() },
                    Block::Table(TableBlock {
                        provenance: prov("p0-t00", 0),
                        caption: None,
                        header: vec!["Item".into(), "Qty".into()],
                        rows: vec![vec!["Pens".into(), "40".into()]],
                    }),
                ],
            })],
        };
        ir.compute_metadata();
        ir
    }

    #[test]
    fn json_round_trip_keeps_tables_structured() {
        let ir = sample();
        let back = DocumentIr::from_json(&ir.to_json()).unwrap();
        assert_eq!(back, ir);
        assert!(ir.to_json().contains("\"type\":\"table\""));
    }

    #[test]
    fn finds_blocks_and_text() {
        let ir = sample();
        assert!(ir.find_block("p0-t00").unwrap().is_table());
        assert_eq!(ir.unit_text(0).unwrap(), "Prices\n\nItem | Qty\nPens | 40");
        assert_eq!(ir.metadata.table_count, 1);
        assert_eq!(ir.metadata.word_count, 1 + 4);
    }

    #[test]
    fn sheet_rows_are_ordered() {
        let s = SheetUnit {
            index: 0,
            name: "Sheet1".into(),
            row_count: 2,
            col_count: 2,
            header_row: Some(0),
            cells: vec![
                SheetCell { row: 1, col: 0, display: "b".into(), formula: None },
                SheetCell { row: 0, col: 1, display: "y".into(), formula: None },
                SheetCell { row: 0, col: 0, display: "x".into(), formula: None },
            ],
        };
        let rows = s.rows();
        assert_eq!(rows.len(), 2);
        assert_eq!(rows[0].1.iter().map(|c| c.display.as_str()).collect::<Vec<_>>(), ["x", "y"]);
    }
}
