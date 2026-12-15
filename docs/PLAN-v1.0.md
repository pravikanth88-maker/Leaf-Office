# Leaf Office v1.0: implementation plan (feedback round, then Play Store)

This is the overview. **The build agent follows `docs/BUILD-GUIDE-v1.0.md`**, which has the exact
files, code steps and checks for every task. Where the two differ, the build guide wins.
All-files access was approved by the owner and is task P1.4 there (opt-in, off by default).
"Open with / Share to Leaf" and the set-as-default help are task P1.5.

Written for the build agent (Antigravity). Claude reviews each phase's diff and fixes bugs.

## Ground rules for the build agent

- **No placeholders ship.** A button that does nothing is removed, not labelled "coming soon".
  Before release, `grep -ri "coming in\|later version\|coming soon"` over `app/ core/ feature/` must return nothing.
- One task = one commit on branch `v1.0`, with the message prefixed with its ID (`P1.3: …`). Don't
  bundle tasks. Don't push, rebase or force anything.
- Every task ends with `./gradlew :feature:workspace:testDebugUnitTest :app:assembleDebug` passing
  with no new `w:` warnings. Pure logic (formulas, stats, parsers, exporters) gets unit tests.
- Keep the architecture: sessions in `feature/workspace/.../<kind>/`, persisted settings in
  `core/data/LeafData.kt`, motion tokens in `core/designsystem/theme/Tokens.kt`. No new network
  permission, no analytics, no ads SDK. New dependencies must be GPL-3.0-compatible.
- Test on both a phone (Phone_API36) and the tablet size (2560x1600 at density 320).

**Phase 0 (before anything else):** commit the current uncommitted work as `v0.2.1 baseline`
so every later diff is reviewable.

---

## Phase 1: quick fixes (items 1, 5, 9)

**P1.1 Sharp recent-file covers (item 1)**
- `CoverExtractor.kt` renders at a fixed 320 px. Instead, render at
  `tileWidthDp × density` (cap at 1080 px wide). Cache the file under a key that includes the width.
- Show the cover with `ContentScale.Crop`, `FilterQuality.High`, and a fade-in.
- Spreadsheets get a real mini-preview: the first ~8×5 cells drawn as a tiny grid. Docs get the
  first heading and lines of text. No more generic icon-only cards.
- Done when: the recents on the Tab S9 are crisp at 100% zoom and the cards look intentional.

**P1.2 Clear recents (item 5)**
- `LeafData.clearRecents()`. Add a "Clear" action on the Recent header and a long-press
  "Remove from recents" on each card. Then show a snackbar with **Undo**, which restores the list.
- This doesn't delete files, only list entries. Say so in the snackbar.

**P1.3 Downloads folder with subfolders (item 9)**
- Root cause: `queryTree` lists only direct children and skips folders. Separately, Android 11+
  blocks picking the `Download` root with the system folder picker.
- Fix A: scan recursively. Walk `MIME_TYPE_DIR` children breadth-first, max depth 6, max 2,000
  entries, on `Dispatchers.IO`, skipping hidden folders. Show which subfolder each file came from.
- Fix B: offer an opt-in **"Show all my documents"** that requests `MANAGE_EXTERNAL_STORAGE`
  (Play allows this for document-management apps; the Play declaration goes in P6). With it, scan
  `Download/` and `Documents/` directly via `File`. Without it, fall back to Fix A and explain
  that the user can pick any subfolder or another folder.
- Allow linking several folders, not just one. Store them as a list in `LeafData`.

---

## Phase 2: Excel that's pleasant to use (items 2, 3, 4, 7, 10)

`SheetSession`/`SheetViewer` today: single-cell selection, a formula bar, add row/column, sort,
add sheet, about 35 functions. That's the base to upgrade.

**P2.1 Grid interaction**
- Range selection:
  - Drag from a cell, Shift-tap, or drag the selection handles (phone).
  - Tap a column or row header to select the whole column or row; tap the corner to select all.
- Frozen header row and column labels. Pinch-zoom the grid between 50% and 200%.
  Column widths: auto-fit on double-tap of the header edge, drag to resize.
- Editing:
  - Typing on a selected cell starts editing in place. A formula bar edit works too.
  - Enter moves down and Tab moves right.
  - Long-press opens a context menu: Cut, Copy, Paste, Insert/Delete row or column, Clear, Format.
- Clipboard: copy a range as TSV (pastes correctly into other apps). Paste TSV/CSV into a range.
- Done when: entering a 10-row budget on a phone with one thumb feels normal.

**P2.2 Mobile layout (item 10)**
- Phone portrait: a compact top bar (sheet name, undo, redo, more), the grid, and a bottom input
  bar that sits on the IME with the formula field, ✓ and ✗.
- An accessory row above the keyboard with `= ( ) : , $ + − × ÷ Σ` and arrow keys.
- Commands move into a bottom sheet grouped like the tablet ribbon (Home, Insert, Data, Format,
  View). Nothing hidden behind dead buttons.

**P2.3 Formula suggestions (item 3)**
- Typing `=` plus letters shows an autocomplete popup: function name, signature and a one-line
  description. Tapping inserts `NAME(`.
- While inside a function, show a signature hint with the current argument in bold.
- Tapping or dragging cells while editing a formula inserts their reference (`B2`, `B2:B9`),
  colour-coded in both the formula and the grid.
- Grow `FormulaEngine` to ~100 functions:
  - Lookups: XLOOKUP, VLOOKUP, HLOOKUP, INDEX, MATCH.
  - Conditionals: IFS, IFERROR, SUMIFS, COUNTIFS, AVERAGEIF(S).
  - Dates: DATE, YEAR, MONTH, DAY, EOMONTH, DATEDIF, NOW.
  - Text: TEXT, TEXTJOIN, SUBSTITUTE, FIND, MID.
  - Maths: ROUND variants, RANK, LARGE, SMALL, STDEV, VAR.
  - Finance: PMT, FV, NPV, IRR.
  - Also proper `$` absolute references.
- Unit tests for every function, plus error values (#REF!, #DIV/0!, #NAME?).
- Copying or filling a formula shifts relative references (fill handle: drag down or right).

**P2.4 Quick stats on selection (item 4)**
- With a multi-cell selection, a status chip shows Sum · Average · Count · Min · Max of the numeric
  cells. Tapping it opens a sheet with "Insert as formula below/right", e.g. `=SUM(B2:B9)` into
  the next empty cell.
- Quick-analysis actions for a selection: Total row, Sort, Filter, Format as table, Chart.

**P2.5 Format as table and cell formatting (item 4)**
- Format as table: banded rows, bold header, filter/sort dropdowns on the header, auto total
  row. Offer 6 styles that follow the app palette.
- Cell formatting:
  - Bold, italic, text and fill colour, alignment, wrap, borders.
  - Number formats: general, number, currency, percent, date.
- Formatting **must round-trip in xlsx**. `SheetWriter` writes `styles.xlsx`; `SheetParser` reads
  number formats, fonts, fills and borders it knows, and keeps unknown styles intact.
- `keepsOriginal` should become false for most normal files after this.

**P2.6 Charts (item 4)**
- Insert chart from a selection: column, bar, line, pie, area and scatter. Draw them with Compose
  Canvas (no chart library needed), with a title, legend and axis labels.
- A chart is a floating object on the sheet: move it, resize it, edit its series.
- Save: write a DrawingML chart into the xlsx (`xl/charts/chart1.xml`, drawing rels) so Excel and
  LibreOffice show it. Reading existing charts: show the ones we can parse, keep the others intact.
- Export a chart as PNG.

**P2.7 Save / export as PDF (item 7)**
- A "Save as PDF" command for sheets (and Word and text, since it's the same plumbing):
  - Uses `android.graphics.pdf.PdfDocument`.
  - Page setup: A4/Letter, portrait/landscape, fit to width, print gridlines, repeat header row.
  - Paginates rows and columns and includes charts.
- Output goes through `ACTION_CREATE_DOCUMENT`, then offers Open / Share.

---

## Phase 3: S Pen and touch (item 3, item 8 part 1)

**P3.1 Stylus basics** (`PointerType.Stylus`, `MotionEvent.TOOL_TYPE_STYLUS`)
- In sheets: pen tap selects, pen drag selects a range, and fingers scroll.
- In PDFs: the pen draws ink annotations immediately (no mode switch), and fingers scroll and zoom.
- **S Pen side button** (`BUTTON_STYLUS_PRIMARY`): held while dragging, it lasso-selects (see P3.2).
- Palm rejection: ignore finger touches while the pen is in hover range (`ACTION_HOVER_*`).
- Hover: a cursor highlight in the grid; a preview of the ink-tool size in PDFs.
- Handwriting into cells: use Android 14+ stylus handwriting (`handwritingDetector` /
  `stylusHandwriting` on the edit field), so S Pen writing in a cell becomes text.

**P3.2 Capture, draw, cut, copy, share (item 8)**
- Command **"Capture"** (ribbon, and an S Pen side-button long-press):
  - Freezes the current page view.
  - Choose a rectangle or freeform lasso, then **draw** on top (pen, highlighter, eraser,
    3 colours).
  - Then Copy (clipboard image), Save PNG, Share (`ACTION_SEND` via `FileProvider`), or
    "Insert into…" an open document.
- "Screenshot current page" renders the page bitmap at 2× directly, not a screen grab, so it is
  sharp and has no UI chrome.

---

## Phase 4: PDF extraction (item 8 part 2)

**P4.1 Export pages and images**
- Page to PNG at a chosen DPI: 150, 300 or 600. Render by tiles so 600 DPI A4
  (≈ 4960×7016 px) doesn't run out of memory. Stitch the tiles into a PNG streamed to the file.
- Extract embedded images: needs the PDF object parser (see P4.3). Until then, show this command
  only when the parser is available. **Don't ship a dead button.**

**P4.2 Extract tables to Excel**
- Choose page(s), then detect tables. Group text runs into rows by baseline and into columns by
  x-gap clustering, using ruling lines when present. Preview the grid and let the user adjust
  column splits. Save as xlsx or CSV, or open it straight into a sheet tab.
- Needs per-glyph text positions. Android 15's `PdfRenderer.Page.getTextContents()` gives text
  but not reliable positions, so this needs our own engine's text layer (P4.3).

**P4.3 Own engine: minimum slice** (`rust/crates/leaf-pdf`, roadmap P1–P2)
- Scope for v1.0, only what extraction needs:
  - xref/trailer parsing, including xref streams; object streams.
  - Flate decoding. Page tree.
  - Content-stream tokenizer with text operators (Tf, Td/TD/Tm/T*, Tj/TJ, ', ").
  - Fonts: ToUnicode CMaps, WinAnsi/Standard encodings.
  - Image XObjects (DCT passthrough to .jpg, Flate to PNG).
- Expose it through UniFFI as `extractText(page) -> List<Glyph{text, x, y, w, h, font}>` and
  `extractImages(page) -> List<Image>`.
- Rendering stays on PDFium for v1.0. Fuzz the parser (`cargo fuzz`) before shipping; a crash on
  a hostile PDF is a security bug.
- A side effect: search on Android 14 and older can use this text layer.

> If P4.3 slips, v1.0 ships with P4.1 page-to-PNG only, and table/image extraction moves to v1.1.
> That's acceptable; a dead button is not.

---

## Phase 5: animation settings and Compiz-style effects (item 6)

**P5.1 Settings screen**
- A real Settings screen, reached from the home header:
  - Theme, palette and text size (already in `LeafData`), and night pages.
  - **Animations**: Speed (0.5×, 1×, 1.5×, 2×, Off), plus an effect for each of Close, Minimize,
    Maximize/restore and Tab switch.
  - Storage: the linked folders (P1.3). About, licences, privacy, source link.
- All motion reads a `LocalMotion` composition local. `LeafMotion` springs scale stiffness by
  speed², and "Off" snaps instantly.
- Respect the system "Remove animations" setting (`Settings.Global.ANIMATOR_DURATION_SCALE == 0`)
  by default.

**P5.2 Effects** (AGSL `RuntimeShader` on Android 13+, simpler fallback below)
- **Magic lamp** for minimize: the window funnels into its dock pill along a curve. The shader
  warps the window texture over a bezier mesh.
- **Wobbly windows** while dragging or restoring: a spring-mesh grid of 8×8 points. A
  `graphicsLayer` snapshot is drawn with `drawBitmapMesh`.
- **Burn** (existing) and **Explode** for close: the window splits into triangles with physics.
- **Fold / paper airplane** for close as an option.
- **Cube rotate** for tab switching (a 3D `rotationY` with `cameraDistance`) and **Glide**
  (zoom plus fade).
- Maximize from the pill: zoom out from the pill's bounds with a slight wobble settle.
- Every effect must hold 120 fps on the Tab S9 and run under 400 ms at 1×. Snapshot the window
  once with `rememberGraphicsLayer` and animate the snapshot, never the live tree.

---

## Phase 6: release on Google Play

**P6.1 Remove every remaining placeholder**
- Run the grep above. For each hit: build it, or remove the button.
- The Word ribbon keeps only commands that work.

**P6.2 Release build**
- Create an upload keystore. **The user does this** and keeps it outside the repo, with the
  password in their own manager. Gradle reads `signing.properties` from outside the repo.
- Use Play App Signing.
- Check `isMinifyEnabled = true` with R8 rules for JNA/UniFFI, and test the *release* APK
  (minification breaks JNA reflection if rules are missing).
- Build the `.aab` with `./gradlew :app:bundleRelease`, `versionCode` 10, `versionName` 1.0.0.
- Strip the debug Rust symbols; check the AAB size.

**P6.3 Play Console** (the user does the console steps; the agent prepares the content)
- Prepare:
  - **Privacy policy page**: "no data collected, no network". Host it on GitHub Pages and keep
    it in `docs/privacy.md`.
  - **Data safety form**: no data collected or shared.
  - **All-files-access declaration**: document management (P1.3).
  - Content rating questionnaire; target audience 13+.
  - **Store listing**: short and full description, 8 phone and 8 tablet screenshots, a feature
    graphic (1024×500) and a 512 px icon.
- **Personal developer accounts must run a closed test with at least 12 testers opted in for 14
  days in a row before they can apply for production.** Start this as early as possible.
  Phases 2–5 can keep shipping to that track while the clock runs.
- Then apply for production access, followed by a staged rollout at 20% → 100%.

**P6.4 Quality gate before production**
- No crashes in a manual pass over: a damaged file in each format, a 50 MB PDF, a 20k-row CSV,
  rotation and fold, low memory (`am send-trim-memory`), and dark mode.
- Accessibility: TalkBack labels on every icon button, 48 dp touch targets, and font scale 1.3.
- Baseline profile (`androidx.baselineprofile`) for a smooth startup and smooth first animations.

---

## Order and rough size

| Phase | What | Size |
|---|---|---|
| 0 | Commit baseline | minutes |
| 1 | Covers, clear recents, folders | 1–2 days |
| 2 | Excel upgrade, PDF export | 2–3 weeks (the biggest) |
| 3 | S Pen, capture, share | 1 week |
| 5 | Animation settings and effects | 1 week |
| 4 | PDF extraction and engine slice | 2–3 weeks (can slip to v1.1) |
| 6 | Release | 2–3 days of work plus the 14-day closed test |

Start the **P6.2/P6.3 closed test early**, right after Phase 1, so the 14 days run in parallel
with Phases 2–5.

## How Claude monitors

After each phase, Claude:
1. Reads the phase diff on `v1.0`.
2. Runs the build and unit tests.
3. Drives the phone and tablet emulators through the "done when" checks above.
4. Fixes bugs in separate `fix:` commits.

Problems that need a design decision come back to the user instead of being patched quietly.
