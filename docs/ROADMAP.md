# Roadmap

| Version | Scope |
|---|---|
| **v0.1** | App shell, design system, home with recent files, Rust core bridge, PDF reader (zoom, search, thumbnails, night mode, tablet two-pane) |
| v0.1.x / Next Sprint | CSV & plain-text viewer, Excel (`.xlsx`/`.ods`) grid via `calamine`, PDF highlighting/notes/signing (Android 15+), Dock multi-format & split-screen, Compiz-style burn-to-close shader |
| v0.2 | PDF tools: highlight, notes, ink, signatures, forms, merge/split/rotate/reorder pages |
| v0.3 | Spreadsheets: open/edit xlsx and csv, ~100 common formulas, save as xlsx |
| v0.4 | Documents: open docx with good fidelity; e-reader mode (EPUB & reflowable formats) |
| v0.5 | Documents: edit text, styles, lists, tables, images; cross-format "Save As" / transform |
| **v1.0** | First Play release: Settings screen, animation speed and window effects, Excel editing with formula suggestions and safe save in place, selection stats, format as table, PDF page export to PNG, PDF table extraction to Excel, PDF picture extraction, Word to PDF with tables and pictures, linked folders with subfolders, clear recents. See `PROGRESS.md` |
| v1.1 | Own PDF engine rendering milestones (P4.2), editors moved to the new `TextFieldState` text input, crop-and-share screen capture polish |
| **v2.0** | Privacy-first local AI (opt-in, no `INTERNET` permission): `play`/`foss` flavours, Rust Document IR + BM25 search (`leaf-ir`, `leaf-intel`, `leaf-storage`; also gives PDF search on Android 14 and older), on-device LiteRT-LM with a user-chosen model catalog (Play AI packs or browser + import), cited PDF Q&A, Word/Excel edit proposals with preview and undo, optional EmbeddingGemma semantic search, offline voice editing. AI needs 6 GB RAM for Q&A, 8 GB for edits and voice. Branch `v2.0`. See [ARCHITECTURE-v2.0.md](ARCHITECTURE-v2.0.md) |
| Later | Rust Office core (`leaf-ooxml`, `leaf-docx`, `leaf-xlsx`, `leaf-formula`) replacing the Kotlin codecs and formula engine, external MCP adapter, own PDF renderer replaces PDFium (plus PDF table/image extraction to Excel/Word & image-to-PDF creation), **Library Bank/Broker Statement auto-picker** (folder watch via SAF on Android / filesystem on Desktop, password-protected PDF handling, transaction table extraction → Excel/CSV, local financial analytics engine), optional BYOK cloud AI (separate opt-in), OCR (Tesseract), camera scan, presentations (view), desktop app |

v0.1 status: the PDF reader opens, scrolls, pinch/double-tap zooms, counts pages, searches
(highlighting every hit), shows thumbnails (tablet rail, phone grid) and has a hue-preserving
night mode. Recent files, theme (system/light/dark) and night mode are remembered on the device.
Still to do for v0.1: two-page view; search on Android 14 and older (needs our own engine).

## Our own PDF engine (`rust/crates/leaf-pdf`)

Built from scratch alongside the app, behind the same `PdfEngine` interface the viewer already
uses, so no screen changes when it takes over. Until then the platform renderer (PDFium) ships.

| Milestone | What it can do |
|---|---|
| P1 Parser | Read file structure: objects, xref tables and streams, incremental updates, repair of broken xref; Flate/LZW/ASCII85 decoding |
| P2 Vector graphics | Interpret content streams: paths, fills, strokes, transforms, clipping, DeviceRGB/Gray/CMYK colour |
| P3 Text | Standard 14 fonts, embedded TrueType/Type1/CFF fonts, encodings and ToUnicode maps; glyph rendering |
| P4 Images | DCT (JPEG), JPX, CCITT/JBIG2, ICC colour, soft masks, transparency groups |
| P5 Reader features | Text extraction, search, selection, links, outlines; rendered tiles for deep zoom |
| P6 Editing | Annotations, forms, page operations, incremental save |

Switch-over rule: our engine becomes the default once it renders the test corpus within a small
pixel difference of PDFium; before that it is behind a developer setting for side-by-side checks.

Releases: GitHub Releases, F-Droid, Google Play.
