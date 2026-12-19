//! Builds the common document model ([leaf_ir::DocumentIr]) from a PDF's positioned text.
//!
//! Text runs become lines (same baseline) and cells (wide gaps), as in the app's table finder
//! (`PdfTables.kt`, ported here so both find the same tables). Blocks of aligned multi-cell lines
//! become tables; larger-than-body lines become headings; the rest becomes paragraphs and lists,
//! split at vertical gaps and bullet markers.

use leaf_ir::{BBox, Block, DocKind, DocumentIr, DocumentMetadata, DocumentUnit, OutlineEntry, PageUnit, Provenance, TableBlock};

use crate::pdf::{PdfDoc, TextRun};

/// Gap, in font sizes, above which two pieces on a line are separate cells.
const CELL_GAP: f32 = 0.9;
/// Gap, in font sizes, above which pieces of one cell are joined with a space.
const WORD_GAP: f32 = 0.12;
/// Largest vertical step, in font sizes, between rows of the same table.
const ROW_STEP: f32 = 3.2;
/// A wrapped cell continues the row above when it sits closer than this many font sizes.
const WRAP_STEP: f32 = 1.6;
/// Lines further apart than this many font sizes start a new paragraph.
const PARAGRAPH_STEP: f32 = 1.75;
/// A line this much larger than body text is a heading.
const HEADING_RATIO: f32 = 1.2;
/// Headings are short.
const HEADING_MAX_CHARS: usize = 120;

#[derive(Debug, Clone)]
struct Cell {
    x: f32,
    width: f32,
    size: f32,
    text: String,
}

impl Cell {
    fn right(&self) -> f32 {
        self.x + self.width
    }
}

#[derive(Debug, Clone)]
struct Line {
    y: f32,
    size: f32,
    cells: Vec<Cell>,
}

impl Line {
    fn text(&self) -> String {
        self.cells.iter().map(|c| c.text.as_str()).collect::<Vec<_>>().join(" ")
    }

    fn bbox(&self) -> BBox {
        let x = self.cells.first().map_or(0.0, |c| c.x);
        let right = self.cells.iter().map(Cell::right).fold(x, f32::max);
        BBox { x, y: self.y - self.size, width: right - x, height: self.size * 1.25 }
    }

    fn chars(&self) -> usize {
        self.cells.iter().map(|c| c.text.chars().count()).sum()
    }
}

/// Groups runs into lines (by baseline) and each line's runs into cells (by gaps).
fn lines(runs: &[TextRun]) -> Vec<Line> {
    let mut sorted: Vec<&TextRun> = runs.iter().filter(|r| !r.text.trim().is_empty() && r.size > 0.0).collect();
    sorted.sort_by(|a, b| a.y.total_cmp(&b.y).then(a.x.total_cmp(&b.x)));
    let mut rows: Vec<Vec<&TextRun>> = Vec::new();
    for r in sorted {
        match rows.last_mut() {
            Some(row) if (row[0].y - r.y).abs() <= 0.35 * row[0].size.max(r.size) => row.push(r),
            _ => rows.push(vec![r]),
        }
    }
    rows.into_iter()
        .map(|mut row| {
            row.sort_by(|a, b| a.x.total_cmp(&b.x));
            let mut cells: Vec<Cell> = Vec::new();
            for r in &row {
                if let Some(last) = cells.last_mut() {
                    let size = last.size.max(r.size);
                    let gap = r.x - last.right();
                    if gap < CELL_GAP * size {
                        let sep = if gap > WORD_GAP * size && !last.text.ends_with(' ') && !r.text.starts_with(' ') { " " } else { "" };
                        let right = last.right().max(r.x + r.width);
                        last.text = format!("{}{sep}{}", last.text, r.text);
                        last.width = right - last.x;
                        last.size = size;
                        continue;
                    }
                }
                cells.push(Cell { x: r.x, width: r.width, size: r.size, text: r.text.clone() });
            }
            for c in &mut cells {
                c.text = c.text.trim().to_string();
            }
            let y = row.iter().map(|r| r.y).sum::<f32>() / row.len() as f32;
            let size = row.iter().map(|r| r.size).fold(0.0, f32::max);
            Line { y, size, cells }
        })
        .collect()
}

/// Rows of a table built from [block] lines, or `None` when the columns don't line up.
fn build_table(block: &[Line]) -> Option<Vec<Vec<String>>> {
    let multi: Vec<&Line> = block.iter().filter(|l| l.cells.len() >= 2).collect();
    // Columns: the most common cell count (ties: more columns).
    let mut counts: Vec<(usize, usize)> = Vec::new();
    for l in &multi {
        match counts.iter_mut().find(|(n, _)| *n == l.cells.len()) {
            Some((_, c)) => *c += 1,
            None => counts.push((l.cells.len(), 1)),
        }
    }
    let n = counts.iter().max_by(|a, b| a.1.cmp(&b.1).then(a.0.cmp(&b.0)))?.0;
    let model: Vec<&&Line> = multi.iter().filter(|l| l.cells.len() == n).collect();
    let mut bounds = Vec::with_capacity(n - 1);
    for k in 0..n - 1 {
        let end_k = model.iter().map(|l| l.cells[k].right()).fold(f32::MIN, f32::max);
        let start_next = model.iter().map(|l| l.cells[k + 1].x).fold(f32::MAX, f32::min);
        bounds.push(if end_k < start_next {
            (end_k + start_next) / 2.0
        } else {
            let avg_end = model.iter().map(|l| l.cells[k].right()).sum::<f32>() / model.len() as f32;
            let avg_start = model.iter().map(|l| l.cells[k + 1].x).sum::<f32>() / model.len() as f32;
            (avg_end + avg_start) / 2.0
        });
    }
    if bounds.windows(2).any(|w| w[1] <= w[0]) {
        return None;
    }
    let column = |cell: &Cell| {
        // A cell belongs to the column its left part falls in.
        let probe = cell.x + cell.width.min(6.0) / 2.0;
        bounds.iter().position(|b| probe < *b).unwrap_or(n - 1)
    };
    let mut rows: Vec<Vec<String>> = Vec::new();
    let mut prev: Option<&Line> = None;
    for line in block {
        let wrapped = line.cells.len() == 1
            && prev.is_some_and(|p| line.y - p.y < WRAP_STEP * line.size.max(p.size))
            && rows.last().is_some_and(|r| !r[column(&line.cells[0])].is_empty());
        if wrapped {
            let c = column(&line.cells[0]);
            let last = rows.last_mut().unwrap();
            last[c] = format!("{} {}", last[c], line.cells[0].text);
        } else {
            let mut row = vec![String::new(); n];
            for cell in &line.cells {
                let c = column(cell);
                row[c] = if row[c].is_empty() { cell.text.clone() } else { format!("{} {}", row[c], cell.text) };
            }
            rows.push(row);
        }
        prev = Some(line);
    }
    // Drop columns that ended up empty.
    let used: Vec<usize> = (0..n).filter(|&c| rows.iter().any(|r| !r[c].is_empty())).collect();
    if used.len() < 2 {
        return None;
    }
    Some(rows.into_iter().map(|r| used.iter().map(|&c| r[c].clone()).collect()).collect())
}

/// Line index ranges that form tables, with their rows.
fn find_tables(lines: &[Line]) -> Vec<(usize, usize, Vec<Vec<String>>)> {
    let mut out = Vec::new();
    let mut i = 0;
    while i < lines.len() {
        if lines[i].cells.len() < 2 {
            i += 1;
            continue;
        }
        let mut end = i + 1;
        let mut last_multi = i;
        while end < lines.len() {
            let step = lines[end].y - lines[end - 1].y;
            if step > ROW_STEP * lines[end].size.max(lines[end - 1].size) {
                break;
            }
            if lines[end].cells.len() >= 2 {
                last_multi = end;
            } else if end - last_multi > 2 {
                break;
            }
            end += 1;
        }
        let block = &lines[i..=last_multi];
        if block.iter().filter(|l| l.cells.len() >= 2).count() >= 2
            && let Some(rows) = build_table(block)
        {
            out.push((i, last_multi, rows));
        }
        i = last_multi + 1;
    }
    out
}

/// The font size most text is set in (by characters).
fn body_size(pages: &[Vec<Line>]) -> f32 {
    let mut by_size: Vec<(i32, usize)> = Vec::new();
    for line in pages.iter().flatten() {
        let key = (line.size * 2.0).round() as i32;
        match by_size.iter_mut().find(|(k, _)| *k == key) {
            Some((_, n)) => *n += line.chars(),
            None => by_size.push((key, line.chars())),
        }
    }
    by_size.iter().max_by_key(|(_, n)| *n).map_or(10.0, |(k, _)| *k as f32 / 2.0)
}

/// "• item", "- item", "1. item", "a) item" → the item text.
fn list_item(text: &str) -> Option<(bool, &str)> {
    let t = text.trim_start();
    for marker in ['•', '◦', '▪', '‣', '●', '○', '■', '-', '–', '*'] {
        if let Some(rest) = t.strip_prefix(marker)
            && rest.starts_with(' ')
        {
            return Some((false, rest.trim_start()));
        }
    }
    let digits = t.chars().take_while(|c| c.is_ascii_digit() || c.is_ascii_lowercase()).count();
    if (1..=3).contains(&digits) && digits < t.len() {
        let rest = &t[digits..];
        let numeric = t[..digits].chars().all(|c| c.is_ascii_digit()) || digits == 1;
        if numeric && (rest.starts_with(". ") || rest.starts_with(") ")) {
            return Some((true, rest[2..].trim_start()));
        }
    }
    None
}

/// Joins wrapped lines, mending words hyphenated across a line break.
fn join_lines(acc: &mut String, next: &str) {
    if acc.is_empty() {
        acc.push_str(next);
    } else if acc.ends_with('-') && next.chars().next().is_some_and(char::is_lowercase) {
        acc.pop();
        acc.push_str(next);
    } else {
        acc.push(' ');
        acc.push_str(next);
    }
}

fn provenance(page: u32, id: String, bbox: BBox, order: u32, confidence: f32) -> Provenance {
    Provenance {
        node_id: id,
        unit_index: page,
        unit_label: format!("Page {}", page + 1),
        bbox: Some(bbox),
        line_hint: None,
        reading_order: order,
        confidence,
    }
}

enum Open {
    None,
    Paragraph { text: String, bbox: BBox, last: Line },
    List { ordered: bool, items: Vec<String>, bbox: BBox, last: Line },
}

/// Turns one page's lines into blocks. Heading levels come from [heading_sizes] (largest first).
fn page_blocks(page: u32, lines: &[Line], body: f32, heading_sizes: &[f32], outline: &mut Vec<OutlineEntry>) -> Vec<Block> {
    let tables = find_tables(lines);
    let mut blocks: Vec<Block> = Vec::new();
    let (mut b_n, mut t_n) = (0u32, 0u32);
    let mut open = Open::None;

    let close = |open: &mut Open, blocks: &mut Vec<Block>, b_n: &mut u32| {
        match std::mem::replace(open, Open::None) {
            Open::None => {}
            Open::Paragraph { text, bbox, .. } => {
                let id = format!("p{page}-b{:02}", *b_n);
                *b_n += 1;
                let order = blocks.len() as u32;
                blocks.push(Block::Paragraph { provenance: provenance(page, id, bbox, order, 1.0), text });
            }
            Open::List { ordered, items, bbox, .. } => {
                let id = format!("p{page}-b{:02}", *b_n);
                *b_n += 1;
                let order = blocks.len() as u32;
                blocks.push(Block::List { provenance: provenance(page, id, bbox, order, 0.9), ordered, items });
            }
        }
    };

    let mut i = 0;
    while i < lines.len() {
        if let Some((start, end, rows)) = tables.iter().find(|(s, _, _)| *s == i) {
            close(&mut open, &mut blocks, &mut b_n);
            let bbox = lines[*start..=*end].iter().map(Line::bbox).reduce(BBox::union).unwrap();
            let mut rows = rows.clone();
            // The first row is a header when its cells are all non-numeric text.
            let header = if rows.len() > 1 && rows[0].iter().all(|c| !c.is_empty() && !c.chars().any(|ch| ch.is_ascii_digit())) {
                rows.remove(0)
            } else {
                Vec::new()
            };
            let order = blocks.len() as u32;
            blocks.push(Block::Table(TableBlock {
                provenance: provenance(page, format!("p{page}-t{t_n:02}"), bbox, order, 0.7),
                caption: None,
                header,
                rows,
            }));
            t_n += 1;
            i = end + 1;
            continue;
        }
        let line = &lines[i];
        let text = line.text();
        let is_heading = line.size >= HEADING_RATIO * body && text.chars().count() <= HEADING_MAX_CHARS;
        if is_heading {
            close(&mut open, &mut blocks, &mut b_n);
            // Consecutive heading lines of the same size are one wrapped heading.
            let mut heading = text;
            let mut bbox = line.bbox();
            while i + 1 < lines.len()
                && (lines[i + 1].size - line.size).abs() < 0.25
                && lines[i + 1].y - lines[i].y < PARAGRAPH_STEP * line.size
                && !tables.iter().any(|(s, _, _)| *s == i + 1)
            {
                i += 1;
                join_lines(&mut heading, &lines[i].text());
                bbox = bbox.union(lines[i].bbox());
            }
            let level = heading_sizes.iter().position(|s| (s - line.size).abs() < 0.25).map_or(3, |p| (p + 1).min(3)) as u8;
            let id = format!("p{page}-b{b_n:02}");
            b_n += 1;
            outline.push(OutlineEntry { id: id.clone(), title: heading.clone(), level, unit_index: page });
            let order = blocks.len() as u32;
            blocks.push(Block::Heading { provenance: provenance(page, id, bbox, order, 0.8), level, text: heading });
            i += 1;
            continue;
        }
        let item = list_item(&text);
        let gap_break = |last: &Line| line.y - last.y > PARAGRAPH_STEP * line.size.max(last.size);
        match (&mut open, item) {
            (Open::List { ordered, items, bbox, last }, Some((o, rest))) if *ordered == o && !gap_break(last) => {
                items.push(rest.to_string());
                *bbox = bbox.union(line.bbox());
                *last = line.clone();
            }
            (Open::List { items, bbox, last, .. }, None) if !gap_break(last) && line.cells[0].x > last.cells[0].x - 1.0 => {
                // Continuation of the current item (wrapped, indented under its text).
                join_lines(items.last_mut().unwrap(), &text);
                *bbox = bbox.union(line.bbox());
                *last = line.clone();
            }
            (Open::Paragraph { text: acc, bbox, last }, None) if !gap_break(last) => {
                join_lines(acc, &text);
                *bbox = bbox.union(line.bbox());
                *last = line.clone();
            }
            (_, Some((ordered, rest))) => {
                close(&mut open, &mut blocks, &mut b_n);
                open = Open::List { ordered, items: vec![rest.to_string()], bbox: line.bbox(), last: line.clone() };
            }
            (_, None) => {
                close(&mut open, &mut blocks, &mut b_n);
                open = Open::Paragraph { text, bbox: line.bbox(), last: line.clone() };
            }
        }
        i += 1;
    }
    close(&mut open, &mut blocks, &mut b_n);
    blocks
}

/// The PDF as a [DocumentIr] with id [doc_id]. Pages that fail to read (or scanned pages, which
/// have no text) become empty pages, so page numbers stay right.
pub fn pdf_to_ir(pdf: &PdfDoc, doc_id: &str) -> DocumentIr {
    let pages: Vec<Vec<Line>> =
        (0..pdf.page_count()).map(|p| pdf.page_text(p).map(|t| lines(&t.runs)).unwrap_or_default()).collect();
    let body = body_size(&pages);
    let mut heading_sizes: Vec<f32> = Vec::new();
    for line in pages.iter().flatten() {
        if line.size >= HEADING_RATIO * body && !heading_sizes.iter().any(|s| (s - line.size).abs() < 0.25) {
            heading_sizes.push(line.size);
        }
    }
    heading_sizes.sort_by(|a, b| b.total_cmp(a));
    let mut outline = Vec::new();
    let units = pages
        .iter()
        .enumerate()
        .map(|(p, lines)| {
            let p = p as u32;
            DocumentUnit::Page(PageUnit {
                index: p,
                label: format!("Page {}", p + 1),
                blocks: page_blocks(p, lines, body, &heading_sizes, &mut outline),
            })
        })
        .collect();
    let mut ir = DocumentIr {
        id: doc_id.to_string(),
        kind: DocKind::Pdf,
        revision: 0,
        metadata: DocumentMetadata::default(),
        outline,
        units,
    };
    ir.compute_metadata();
    ir
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(x: f32, y: f32, size: f32, text: &str) -> TextRun {
        // Width as Helvetica-ish: half the size per character.
        TextRun { x, y, width: text.chars().count() as f32 * size * 0.5, size, text: text.into() }
    }

    fn page(runs: Vec<TextRun>) -> (Vec<Block>, Vec<OutlineEntry>) {
        let lines = lines(&runs);
        let body = body_size(std::slice::from_ref(&lines));
        let mut sizes: Vec<f32> = lines.iter().map(|l| l.size).filter(|s| *s >= HEADING_RATIO * body).collect();
        sizes.sort_by(|a, b| b.total_cmp(a));
        sizes.dedup();
        let mut outline = Vec::new();
        (page_blocks(0, &lines, body, &sizes, &mut outline), outline)
    }

    #[test]
    fn headings_paragraphs_lists_and_tables() {
        let mut runs = vec![
            run(72.0, 60.0, 18.0, "Rental Agreement"),
            run(72.0, 90.0, 10.0, "This agreement is made between the land-"),
            run(72.0, 102.0, 10.0, "lord and the tenant named below."),
            run(72.0, 130.0, 10.0, "Second paragraph starts after a gap."),
            run(72.0, 160.0, 14.0, "Payments"),
            run(72.0, 185.0, 10.0, "• Rent is due monthly"),
            run(72.0, 197.0, 10.0, "• Deposit is two months"),
        ];
        for (r, row) in [["Month", "Rent", "Paid"], ["January", "20000", "Yes"], ["February", "20000", "No"]].iter().enumerate() {
            for (c, cell) in row.iter().enumerate() {
                runs.push(run(72.0 + c as f32 * 120.0, 230.0 + r as f32 * 14.0, 10.0, cell));
            }
        }
        let (blocks, outline) = page(runs);
        let kinds: Vec<&str> = blocks
            .iter()
            .map(|b| match b {
                Block::Heading { .. } => "h",
                Block::Paragraph { .. } => "p",
                Block::List { .. } => "l",
                Block::Table(_) => "t",
                _ => "?",
            })
            .collect();
        assert_eq!(kinds, ["h", "p", "p", "h", "l", "t"]);
        assert!(matches!(&blocks[0], Block::Heading { level: 1, text, .. } if text == "Rental Agreement"));
        assert!(matches!(&blocks[3], Block::Heading { level: 2, .. }));
        assert!(matches!(&blocks[1], Block::Paragraph { text, .. }
            if text == "This agreement is made between the landlord and the tenant named below."));
        assert!(matches!(&blocks[4], Block::List { items, ordered: false, .. } if items.len() == 2 && items[1] == "Deposit is two months"));
        let Block::Table(t) = &blocks[5] else { panic!() };
        assert_eq!(t.header, ["Month", "Rent", "Paid"]);
        assert_eq!(t.rows, [["January", "20000", "Yes"], ["February", "20000", "No"]]);
        assert_eq!(t.provenance.node_id, "p0-t00");
        assert_eq!(outline.iter().map(|o| o.title.as_str()).collect::<Vec<_>>(), ["Rental Agreement", "Payments"]);
        // Ids are stable and unique.
        let ids: Vec<&str> = blocks.iter().map(|b| b.provenance().node_id.as_str()).collect();
        assert_eq!(ids, ["p0-b00", "p0-b01", "p0-b02", "p0-b03", "p0-b04", "p0-t00"]);
    }

    #[test]
    fn numbered_lists() {
        assert_eq!(list_item("1. First"), Some((true, "First")));
        assert_eq!(list_item("a) Second"), Some((true, "Second")));
        assert_eq!(list_item("- dash"), Some((false, "dash")));
        assert_eq!(list_item("2025 was a year"), None);
        assert_eq!(list_item("-5 degrees"), None);
    }

    #[test]
    fn whole_pdf_to_ir() {
        let pdf = PdfDoc::from_bytes(&crate::pdf::tests::sample_pdf()).unwrap();
        let ir = pdf_to_ir(&pdf, "doc");
        assert_eq!(ir.units.len(), 1);
        assert_eq!(ir.metadata.table_count, 1);
        let Some(Block::Table(t)) = ir.iter_blocks().next() else { panic!("{:?}", ir.units) };
        assert_eq!(t.header, ["Item", "Qty", "Price"]);
        assert_eq!(t.rows.len(), 2);
    }
}
