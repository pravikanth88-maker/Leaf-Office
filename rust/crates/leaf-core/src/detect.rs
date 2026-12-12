//! File-format detection from the first bytes of a file.
//!
//! The app reads up to [`HEAD_LEN`] bytes and asks the core what it is. Content wins over the file
//! name; the name is only a tie-breaker (for example legacy OLE files, or text vs. CSV).

/// How many leading bytes callers should pass for reliable detection.
pub const HEAD_LEN: usize = 16 * 1024;

#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum DocumentKind {
    Pdf,
    Docx,
    Xlsx,
    Pptx,
    Odt,
    Ods,
    Odp,
    LegacyDoc,
    LegacyXls,
    LegacyPpt,
    Csv,
    PlainText,
    Unknown,
}

#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct DetectedFormat {
    pub kind: DocumentKind,
    /// Short human-readable detail, e.g. "PDF 1.7" or "Word document".
    pub detail: String,
}

impl DetectedFormat {
    fn new(kind: DocumentKind, detail: impl Into<String>) -> Self {
        Self { kind, detail: detail.into() }
    }
}

const ZIP_MAGIC: &[u8] = b"PK\x03\x04";
const OLE_MAGIC: &[u8] = &[0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1];

/// Detects the document format from the head of a file and, optionally, its name.
#[uniffi::export]
pub fn detect_format(head: Vec<u8>, file_name: Option<String>) -> DetectedFormat {
    let head = &head[..head.len().min(HEAD_LEN)];
    let ext = file_name
        .as_deref()
        .and_then(|n| n.rsplit_once('.'))
        .map(|(_, e)| e.to_ascii_lowercase())
        .unwrap_or_default();

    if let Some(version) = pdf_version(head) {
        return DetectedFormat::new(DocumentKind::Pdf, format!("PDF {version}"));
    }
    if head.starts_with(ZIP_MAGIC) {
        return detect_zip(head, &ext);
    }
    if head.starts_with(OLE_MAGIC) {
        return match ext.as_str() {
            "xls" => DetectedFormat::new(DocumentKind::LegacyXls, "Excel 97–2003 workbook"),
            "ppt" => DetectedFormat::new(DocumentKind::LegacyPpt, "PowerPoint 97–2003 presentation"),
            _ => DetectedFormat::new(DocumentKind::LegacyDoc, "Word 97–2003 document"),
        };
    }
    if looks_like_text(head) {
        return if ext == "csv" || ext == "tsv" || looks_like_csv(head) {
            DetectedFormat::new(DocumentKind::Csv, "Comma-separated values")
        } else {
            DetectedFormat::new(DocumentKind::PlainText, "Plain text")
        };
    }
    DetectedFormat::new(DocumentKind::Unknown, "Unknown format")
}

/// Finds `%PDF-x.y` in the first KiB (the spec allows leading junk) and returns `x.y`.
fn pdf_version(head: &[u8]) -> Option<String> {
    let window = &head[..head.len().min(1024)];
    let pos = find(window, b"%PDF-")?;
    let rest = &window[pos + 5..];
    let len = rest.iter().take_while(|b| b.is_ascii_digit() || **b == b'.').count();
    let version = std::str::from_utf8(&rest[..len]).ok()?;
    Some(if version.is_empty() { "document".to_string() } else { version.to_string() })
}

/// OOXML and ODF are zip packages; their entry names (stored uncompressed in local file headers)
/// reveal the type. ODF also stores its MIME type as the first, uncompressed entry.
fn detect_zip(head: &[u8], ext: &str) -> DetectedFormat {
    use DocumentKind::*;
    if let Some(pos) = find(head, b"application/vnd.oasis.opendocument.") {
        let rest = &head[pos + 35..];
        if rest.starts_with(b"text") {
            return DetectedFormat::new(Odt, "OpenDocument text");
        }
        if rest.starts_with(b"spreadsheet") {
            return DetectedFormat::new(Ods, "OpenDocument spreadsheet");
        }
        if rest.starts_with(b"presentation") {
            return DetectedFormat::new(Odp, "OpenDocument presentation");
        }
    }
    if find(head, b"word/").is_some() {
        return DetectedFormat::new(Docx, "Word document");
    }
    if find(head, b"xl/").is_some() {
        return DetectedFormat::new(Xlsx, "Excel workbook");
    }
    if find(head, b"ppt/").is_some() {
        return DetectedFormat::new(Pptx, "PowerPoint presentation");
    }
    // Entries can sit beyond the head; fall back to the extension for known package types.
    match ext {
        "docx" => DetectedFormat::new(Docx, "Word document"),
        "xlsx" => DetectedFormat::new(Xlsx, "Excel workbook"),
        "pptx" => DetectedFormat::new(Pptx, "PowerPoint presentation"),
        "odt" => DetectedFormat::new(Odt, "OpenDocument text"),
        "ods" => DetectedFormat::new(Ods, "OpenDocument spreadsheet"),
        "odp" => DetectedFormat::new(Odp, "OpenDocument presentation"),
        _ => DetectedFormat::new(Unknown, "Zip archive"),
    }
}

fn looks_like_text(head: &[u8]) -> bool {
    if head.is_empty() {
        return false;
    }
    // Allow a UTF-8 sequence cut off at the end of the head.
    let valid = match std::str::from_utf8(head) {
        Ok(_) => true,
        Err(e) => e.error_len().is_none(),
    };
    valid && !head.iter().any(|&b| b == 0 || (b < 0x09) || (0x0E..0x20).contains(&b) && b != 0x1B)
}

/// At least two lines with the same, non-zero number of separators.
fn looks_like_csv(head: &[u8]) -> bool {
    let text = String::from_utf8_lossy(head);
    let mut lines = text.lines().filter(|l| !l.trim().is_empty()).take(5);
    let count = |l: &str| l.matches(',').count().max(l.matches(';').count()).max(l.matches('\t').count());
    match (lines.next(), lines.next()) {
        (Some(a), Some(b)) => {
            let n = count(a);
            n > 0 && n == count(b)
        }
        _ => false,
    }
}

fn find(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    haystack.windows(needle.len()).position(|w| w == needle)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn detect(bytes: &[u8], name: &str) -> DetectedFormat {
        detect_format(bytes.to_vec(), Some(name.to_string()))
    }

    #[test]
    fn pdf_with_version() {
        let f = detect(b"%PDF-1.7\n%\xE2\xE3\xCF\xD3\n1 0 obj", "a.pdf");
        assert_eq!(f.kind, DocumentKind::Pdf);
        assert_eq!(f.detail, "PDF 1.7");
    }

    #[test]
    fn pdf_with_leading_junk_and_wrong_name() {
        let f = detect(b"\x00\x00garbage%PDF-2.0\n", "scan.bin");
        assert_eq!(f.kind, DocumentKind::Pdf);
        assert_eq!(f.detail, "PDF 2.0");
    }

    #[test]
    fn docx_by_entry_name() {
        let f = detect(b"PK\x03\x04....[Content_Types].xml....PK\x03\x04....word/document.xml", "x");
        assert_eq!(f.kind, DocumentKind::Docx);
    }

    #[test]
    fn xlsx_by_extension_when_entries_not_in_head() {
        assert_eq!(detect(b"PK\x03\x04....[Content_Types].xml", "Budget.XLSX").kind, DocumentKind::Xlsx);
    }

    #[test]
    fn odt_by_mimetype_entry() {
        let f = detect(b"PK\x03\x04....mimetypeapplication/vnd.oasis.opendocument.text", "x.zip");
        assert_eq!(f.kind, DocumentKind::Odt);
    }

    #[test]
    fn legacy_ole_uses_extension() {
        assert_eq!(detect(OLE_MAGIC, "old.xls").kind, DocumentKind::LegacyXls);
        assert_eq!(detect(OLE_MAGIC, "old.doc").kind, DocumentKind::LegacyDoc);
    }

    #[test]
    fn csv_by_content_and_text_fallback() {
        assert_eq!(detect(b"name,qty\napple,3\npear,4\n", "data").kind, DocumentKind::Csv);
        assert_eq!(detect(b"Hello there.\nJust notes.\n", "notes").kind, DocumentKind::PlainText);
    }

    #[test]
    fn binary_is_unknown() {
        assert_eq!(detect(&[0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0], "a.png").kind, DocumentKind::Unknown);
    }
}
