# v1.0 progress

Status against `PLAN-v1.0.md` at the end of the v1.0 work (branch `v1.0`).

| Phase | Status | Notes |
|---|---|---|
| P1.1–P1.x Fixes (blurry recents, clear recents, folder picker with subfolders) | Done | Built by Antigravity, reviewed |
| P2.x Excel editing (formula engine, suggestions, S Pen, stats, format as table, safe save) | Done | Formula rewrite and safe save fixed after review (F1–F6) |
| P3.x Exports (Excel → PDF, screen capture: draw, crop, copy, share) | Done | |
| P4.1 PDF pages → PNG (150/300/600 DPI) | Done | Streams rows to a PNG writer, so 600 DPI doesn't need the whole page in memory |
| P4.2 Own PDF engine | **Slice done; renderer in v1.1** | `leaf-core/src/pdf.rs` (lopdf) reads text runs with positions and embedded images; PDFium still renders pages |
| P4.3 PDF tables → Excel | Done | `pdf/PdfTables.kt` rebuilds tables from text positions; Export ▸ Tables previews, then opens a new workbook (one sheet per table). Scanned pages have no text, so no tables |
| P4.4 PDF embedded images | Done | Export ▸ Pictures: JPEG and JPEG 2000 saved unchanged, others as PNG with transparency; skips small icons by default |
| Word → PDF with tables and pictures | Done | `DocxCodec` reads tables and pictures from .docx and .odt; the reader shows them, Save keeps them, `WordPdf.kt` lays them out (header row repeats on new pages) |
| Fix: .xlsx files failed to open on Android | Done | `XlsxStyles`/`ChartXml` set a SAX feature Android's parser rejects; all XML now goes through `parseUntrustedXml` (DOCTYPE refused by a byte check) |
| P5 Settings and animations | Done | Speed (Off … Slow), close/minimize/tab effects, wobbly windows, live preview |
| P6.1 Placeholder sweep, tests | Done | No placeholders; `RibbonTest` checks every command is reachable |
| P6.2 Release build | Done | R8 build tested on emulator; signing via `LEAF_SIGNING_PROPERTIES` (`RELEASING.md`) |
| P6.3 Store material | Done | `docs/store/`: listing, privacy, data safety, all-files declaration, testers, screenshots |

## Known gaps

- Editors use the older `BasicTextField(value = …)` API (deprecation warnings only); moving to
  `TextFieldState` is planned for v1.1 because it touches every editor's cursor handling.
- CSV formulas must use `,` between arguments (as Excel does); a `;` gives `#ERR!`.
- Tests are mostly unit tests (formulas, PNG writer, ribbon, data). UI flows were checked by hand on
  emulators, not on a physical Galaxy Tab S9 yet.
- Feature graphic (1024×500) for Play still has to be made.
