# Leaf Office v1.0: build guide for the coding agent

This is the step-by-step instruction file. `docs/PLAN-v1.0.md` is the short overview; **this file
is what you follow.** Work top to bottom. Each task lists the files to touch, what to code, the
tests to add and a "Done when" check. Don't start a task until the previous one's check passes.

All paths are relative to the repo root `leaf-office/`. Short forms used below:

| Short | Full path |
|---|---|
| `WS/` | `feature/workspace/src/main/kotlin/org/leafoffice/feature/workspace/` |
| `WS_TEST/` | `feature/workspace/src/test/kotlin/org/leafoffice/feature/workspace/` |
| `HOME/` | `feature/home/src/main/kotlin/org/leafoffice/feature/home/` |
| `DATA/` | `core/data/src/main/kotlin/org/leafoffice/core/data/` |
| `DS/` | `core/designsystem/src/main/kotlin/org/leafoffice/core/designsystem/` |
| `PDF/` | `core/pdf/src/main/kotlin/org/leafoffice/core/pdf/` |
| `APP/` | `app/src/main/kotlin/org/leafoffice/app/` |

---

## 0. Rules (read first, apply to every task)

1. **Branch.** Work on `v1.0` (`git checkout v1.0`). One task = one commit, message `P2.3: formula
   autocomplete`. Never commit to `main`, push, rebase, amend or force anything.
2. **Build gate.** Before each commit, set this environment variable, then run the build:

   ```powershell
   $env:JAVA_TOOL_OPTIONS='-Djdk.net.unixdomain.tmpdir=D:\Dev\.uds'
   ```

   ```powershell
   .\gradlew.bat :feature:workspace:testDebugUnitTest :feature:home:testDebugUnitTest :app:assembleDebug --console=plain
   ```

   It must say BUILD SUCCESSFUL with no new `w:` warnings. A "NativeCommandError" line printed
   by PowerShell is harmless; the exit code is what counts.
3. **No placeholders.** Never add a button, menu item or command that does nothing or shows "coming
   soon". If a feature can't be finished, don't add its entry point. Existing ones found later
   are removed in P6.1.
4. **No permissions creep.** The app has no INTERNET permission, ever. The only permission v1.0
   adds is the owner-approved, opt-in `MANAGE_EXTERNAL_STORAGE` from P1.4. Add nothing else. No analytics, ads, crash reporters or network libraries.
5. **Dependencies.** Prefer the Android SDK, Compose and our own code. Anything new goes in
   `gradle/libs.versions.toml`, must be GPL-3.0-compatible (Apache-2.0, MIT, BSD) and needs a line
   in the commit message saying why.
6. **Architecture.**
   - Per-document state lives in a session class in `WS/<kind>/` (`SheetSession`,
     `WordSession`…) that extends `WS/editor/EditorSession.kt`.
   - Commands live in `enum class Cmd` in `WS/Ribbon.kt` and are run in `WS/WorkspaceCommands.kt`
     (`WorkspaceCommander.run/enabled/active`).
   - Persisted settings go only in `DATA/LeafData.kt` (StateFlow plus a setter, same pattern as
     `setTheme`).
   - Motion values come from `DS/theme/Tokens.kt` (`LeafMotion`), never inline `tween(…)`.
   - Pure logic (parsers, writers, formulas, stats, exporters, layout maths) has no Android
     imports, so it can be unit tested on the JVM.
7. **Safety.** Untrusted files are parsed with the existing guards: `DATA/SafeZip.kt` for zips
   (size and entry limits) and `parseUntrustedXml` in `WS/sheet/SheetParser.kt` for XML (no
   external entities). Every new parser uses them. Never load a whole huge file into memory
   without `SafeZip.readAllBounded`.
8. **UI quality.** Every icon-only button has a `contentDescription`. Touch targets are at least
   48 dp. Every screen is tested on a phone portrait size *and* a tablet size (2560x1600 at density
   320), in light and dark themes.
9. **Stop and ask.** If a task needs a decision not written here, or would break a file format,
   stop and write the question in `docs/QUESTIONS.md` instead of guessing.

---

## Phase 1: quick fixes

### P1.1 Sharp covers on the home screen (feedback 1)
**Files:** `HOME/CoverExtractor.kt`, `HOME/HomeDashboard.kt`, `HOME/HomeScreen.kt`,
`HOME/LibrarySection.kt` (wherever a cover `Image` is drawn).

1. `CoverExtractor.kt`, `extractPdfCover`: replace the hard-coded `targetW = 320` with a
   `widthPx: Int` parameter. Callers pass `(tileWidthDp * density).roundToInt().coerceIn(240, 1080)`.
   Measure the tile with `BoxWithConstraints` or `onSizeChanged`. Keep the aspect ratio and
   remove the `coerceIn(200, 560)` height clamp. Crop at display time, not at render time.
2. Change the cache file name to include the width bucket: round up to a multiple of 240, so a
   bigger tile re-renders once and smaller tiles reuse it. Save as WEBP_LOSSY quality 90 instead
   of PNG (smaller, fast to decode).
3. Show covers with `ContentScale.Crop`, `alignment = Alignment.TopCenter`,
   `filterQuality = FilterQuality.High`, and a 180 ms `LeafMotion.standard()` fade-in once loaded.
4. Non-PDF previews. Add `HOME/DocPreview.kt` with `@Composable fun SheetMiniPreview(...)` and
   `DocMiniPreview(...)`.
   - Sheets: parse the first 8 rows × 5 columns with `SheetParser` (bounded) and draw them as a
     tiny grid on Canvas. The header row is bold, the gridlines thin.
   - DOCX: the first heading plus 6 lines of body text (via `WS/doc/DocxCodec.kt`), drawn as
     text.
   - Cache the extracted text, not a bitmap. Run it on `Dispatchers.IO` and fall back to the
     current icon card on any error.
   - `HOME` can't import `WS` internals. Move only what's needed (a pure "first N rows" function)
     into a small public helper, or put it in `core:data`. Don't make `feature:home` depend on
     `feature:workspace`.

**Done when:** on the tablet size, a PDF cover's text is readable in the recent card and a sheet
card shows real cells. No visible blur at 100% when zoomed into a screenshot.

### P1.2 Clear recents (feedback 5)
**Files:** `DATA/LeafData.kt`, `HOME/HomeViewModel.kt`, `HOME/HomeDashboard.kt` and/or `HOME/HomeScreen.kt`.

1. In `LeafData`, add `fun clearRecents(): List<DocumentRef>`. It returns the old list (for undo)
   and saves an empty one. Add `fun restoreRecents(list: List<DocumentRef>)`.
2. `HomeViewModel`: `clearRecents()` keeps the returned list in a private `lastCleared` and
   emits a one-shot UI event. `undoClear()` restores it.
3. UI:
   - The "Recent" section header gets a text button "Clear". It shows only when the list isn't
     empty.
   - Each recent card gets a long-press menu with "Remove from recents", "Open" and "Share".
     Share uses `ACTION_SEND` with the content URI plus `FLAG_GRANT_READ_URI_PERMISSION`.
   - After either action, a snackbar says "Recent list cleared. Your files are not deleted." with
     an **Undo** action, held for 6 s.
4. Unit test: add and clear the list, restore it, and check the order matches.

**Done when:** clear, then undo, gives the identical list back. Kill the app after clearing and
relaunch: the list is still empty.

### P1.3 Linked folders scan subfolders (feedback 9)
**Files:** `HOME/DownloadsScanner.kt`, `DATA/LeafData.kt`, `HOME/HomeViewModel.kt`, `HOME/HomeDashboard.kt`.

Background: Android 11+ refuses to let any app pick the root of `Download/` (or the storage root)
in the system folder picker. That's the "not accepting" the user saw. Any subfolder, or another
folder, works. Our scanner also lists only direct children.

1. `queryTree` becomes recursive:
   - Breadth-first over `DocumentsContract.Document.MIME_TYPE_DIR` children.
   - Max depth 6, max 2,000 files, skipping names starting with `.`.
   - Run it on `Dispatchers.IO`; it must be cancellable (`ensureActive()` per folder).
   - Add a `folder: String` (relative path) field to `RawDownloadItem`, shown in the card's detail
     line (`"Reports/2024 · 56 kB"`).
2. Several folders. In `LeafData`, replace `downloadsTreeUri: String?` with
   `linkedFolders: StateFlow<List<String>>`, plus `addLinkedFolder(uri)` and
   `removeLinkedFolder(uri)`. Migrate any old `KEY_DOWNLOADS_TREE` value into the list once.
   Call `takePersistableUriPermission` on add and `releasePersistableUriPermission` on remove.
3. The picker flow: on `OpenDocumentTree`, start the picker in Downloads with
   `EXTRA_INITIAL_URI = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download")`.
   Then show a one-time hint card: *"Android doesn't let apps link the whole Download folder. Pick
   a folder inside it, or Documents. Files you open with 'Open a file' work from anywhere."*
4. Rename the section from "Downloads" to "Your folders". Each linked folder appears as a chip
   with an ✕ to unlink.
5. Merge files from MediaStore plus all linked trees. De-duplicate by display name, size and
   modified time. Sort by modified date, newest first.
6. All-files access is P1.4. This task must work fully **without** it.

**Done when:**
1. In the emulator, create `Documents/Work/2024/a.pdf` and `Documents/Work/b.xlsx`.
2. Link `Documents/Work`.
3. Both files show with their subfolder names.
4. Unlinking removes them.

### P1.4 Opt-in "All files access" (owner-approved, feedback 9)
**Files:** `app/src/main/AndroidManifest.xml`, new `HOME/AllFilesAccess.kt`, plus
`HOME/DownloadsScanner.kt`, `HOME/HomeDashboard.kt`, `DATA/LeafData.kt` and the Settings screen
(P5.1; until it exists, the card on home is the only entry point).

Purpose: let the whole `Download/` and `Documents/` folders (with all subfolders) show up without
linking folders one by one. Google Play allows this for **document management** apps. It is
**off by default** and the app is fully usable without it.

1. Manifest. Replace the header comment so it stays true: "Leaf Office has no INTERNET
   permission. Optional all-files access (off by default) only lets it list your documents."
   Then add:
   ```xml
   <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE"
       tools:ignore="ScopedStorage" />
   ```
   Add `xmlns:tools` to the root. **Do not** add `READ_EXTERNAL_STORAGE` or
   `WRITE_EXTERNAL_STORAGE` (minSdk 26 would also need `READ_EXTERNAL_STORAGE` for API 26–29;
   instead show the feature only on **API 30+** and keep the folder-linking path from P1.3 for
   older devices).
2. `AllFilesAccess.kt`:
   - `fun hasAllFilesAccess() = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()`.
   - `fun allFilesAccessIntent(context)` returns
     `Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))`,
     falling back to `Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION` if the first can't be
     resolved (some OEMs).
   - Re-check on every `ON_RESUME` (the user toggles it in system Settings and comes back) via
     `LifecycleEventEffect(Lifecycle.Event.ON_RESUME)`.
3. Explain before asking. The "Your folders" section shows a card: **"See all your documents"**
   with the subtitle *"Let Leaf Office list PDFs, documents and spreadsheets in Download and
   Documents, including subfolders. Leaf Office has no internet access, so nothing leaves your
   phone."* The buttons are **Allow** (opens the system screen) and **Not now**. "Not now" hides
   it for 30 days; store the time in `LeafData`. The same toggle lives in Settings → Folders,
   with a **Turn off** link to the same system screen.
4. Scanner (`DownloadsScanner.kt`), when `hasAllFilesAccess()`:
   - Walk `Environment.getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS)` and
     `DIRECTORY_DOCUMENTS` with `java.io.File`: depth ≤ 8, ≤ 5,000 files, skipping hidden folders
     and `Android/`, following no symlinks, on `Dispatchers.IO`, cancellable.
   - Only supported extensions.
   - Never hand `file://` URIs to the rest of the app; it expects `content://`, and `file://`
     breaks sharing. Prefer the file's MediaStore URI: look up `MediaStore.Files.getContentUri("external")`
     by `RELATIVE_PATH` and `DISPLAY_NAME`. Otherwise, serve it through our own `FileProvider`,
     adding `<external-path name="docs" path="."/>` to `file_paths.xml`. If P3.2 hasn't created
     the FileProvider yet, create it here (authority `${applicationId}.files`).
   - Merge with linked folders and MediaStore; de-duplicate as in P1.3.
   - Add a "Folder" filter chip row (Download, Documents, and each subfolder with files) so
     thousands of files stay browsable.
5. Opening, saving and recents must work for these files exactly as for picker files: save in
   place, and they survive a restart. Unit test the de-duplication and the depth and count limits
   with a temporary folder tree (pure JVM `File` walking, so put the walker in a pure function).
6. If access is later revoked, fall back silently to P1.3 behaviour; no crash and no error spam.

**Done when:**
1. On the Phone_API36 emulator, put files in `Download/a.pdf`, `Download/Bank/2024/s.pdf` and
   `Documents/x.xlsx`.
2. With access off, only linked folders show.
3. Allow access, return to the app: all three appear with their folders, open and save.
4. Revoke access in Settings: the list falls back without a crash.

### P1.5 "Open with Leaf Office" everywhere and set-as-default help
**Files:** `app/src/main/AndroidManifest.xml`, `APP/MainActivity.kt` (intent handling), new
`HOME/DefaultAppHelp.kt`, and the Settings screen (P5.1).

Android doesn't let an app make itself the default. The **user** chooses it: the first time they
open a PDF and pick Leaf Office with **"Always"**. Our job is to:
- appear in every "Open with" and "Share" list,
- make that choice easy,
- explain how to switch the default from another app.

1. Make the VIEW intent filter complete. Keep the current one and add the missing types:
   - `application/epub+zip`
   - `text/tab-separated-values`
   - `application/vnd.ms-excel` (often mislabelled CSV/xlsx; open it if the content sniffs as
     CSV or xlsx, otherwise show the honest "old .xls" message)
   - `application/msword` likewise, with the honest message for real .doc files
   - `application/x-pdf`
2. Add a second VIEW filter for apps that send `application/octet-stream` or `*/*` with a real
   file name. Match by extension with `android:pathSuffix` (API 31+) **and**
   `android:pathPattern` for older versions: `.*\\.pdf`, `.*\\..*\\.pdf`, `.*\\..*\\..*\\.pdf`
   (pathPattern has no greedy match), and the same for docx, xlsx, ods, odt, csv and epub. Use
   `scheme content` and `file`, `host *` and `mimeType */*`. In `MainActivity`, sniff the real
   type with the Rust `detect_format` (already in `core/engine`) and ignore files we can't open,
   with a friendly message instead of a crash.
3. **Share to Leaf Office:** add an `ACTION_SEND` filter for the same MIME types (single file via
   `EXTRA_STREAM`) and `ACTION_SEND_MULTIPLE` for several files, each opening as a tab. Many apps
   (WhatsApp, Gmail, Drive) offer Share more prominently than Open with.
4. `MainActivity` intent handling:
   - Handle `onCreate` **and** `onNewIntent` (launchMode is `singleTop`).
   - Take a persistable permission when the flags allow it (`keepAccess` in
     `WS/editor/EditorSession.kt`). Otherwise copy the file into `cache/incoming/` so it still
     opens after the source app revokes the grant; mark such files "Read-only copy, Save a copy
     to keep changes".
   - Add the file to recents.
   - Show a friendly error for an unreadable URI.
   - Unit test the URI and type resolution logic (pure).
5. Set-as-default help (`DefaultAppHelp.kt`), in Settings → "Open files with Leaf Office", and as
   a one-time tip after the user opens their 3rd PDF through the in-app picker:
   - Detect the current default PDF handler: `packageManager.resolveActivity(Intent(ACTION_VIEW).setDataAndType(samplePdfUri, "application/pdf"), MATCH_DEFAULT_ONLY)`.
     If it resolves to the system chooser (`ResolverActivity`), there is no default. If it
     resolves to us, we're the default. Otherwise it's another app, and we show its name.
     Add a `<queries>` element in the manifest for `ACTION_VIEW` with `application/pdf`
     (needed on API 30+ to see other apps).
   - Copy for each state:
     - **We're default:** "Leaf Office opens your PDFs." ✓
     - **No default:** "Next time you open a PDF from Files, Gmail or WhatsApp, choose Leaf
       Office and tap **Always**." A **Try it now** button opens a bundled sample PDF via
       `ACTION_VIEW` with a chooser **without** `createChooser`, so the system shows "Just once /
       Always". Ship the sample in assets and expose it through our FileProvider.
     - **Another app is default (name shown):** "To switch: open **Settings → Apps → <that app>
       → Set as default → Clear defaults**, then open a PDF and choose Leaf Office → Always."
       The **Open <app> settings** button uses `ACTION_APPLICATION_DETAILS_SETTINGS` with its
       package. Samsung also shows this under "Set as default"; the wording works for One UI
       and Pixel.
   - Do the same for DOCX and XLSX, in a compact list: "PDF · Word · Excel" with a status for
     each.
6. Don't add a "make default" button that pretends to do it, and don't nag. The tip shows once and
   lives in Settings after that.

**Done when:**
1. On the emulator, `adb shell am start -a android.intent.action.VIEW -d content://… -t application/pdf`
   shows Leaf in the chooser.
2. Sharing a PDF from the Files app lists Leaf Office.
3. A WhatsApp-style `application/octet-stream` file named `x.pdf` opens.
4. The Settings page shows the right state for "no default", "Leaf" and "other app".

---

## Phase 2: spreadsheets

The current model (`WS/sheet/SheetParser.kt`) is `SheetTable(name, rows: List<List<String>>)`.
It has no styles, column widths or charts. `SheetViewer.kt` draws a `LazyColumn` of rows with a
shared `horizontalScroll` and fixed `cellW`. `SheetSession` has single-cell selection
(`selectedRow`, `selectedCol`), a formula bar, undo and redo (`History`), and add row, column and
sheet, sort and CSV export. `FormulaEngine.kt` has about 35 functions.

### P2.0 Model upgrade (do this first, alone)
**Files:** new `WS/sheet/SheetModel.kt`, plus updates to `SheetParser.kt`, `SheetWriter.kt`,
`SheetSession.kt`, `SheetViewer.kt` and the tests.

1. Move `SheetTable` into `SheetModel.kt` and extend it, keeping `rows` as is so existing code
   still compiles:
   ```kotlin
   data class CellRef(val row: Int, val col: Int)
   data class CellRange(val top: Int, val left: Int, val bottom: Int, val right: Int) {
       // normalised (top<=bottom, left<=right); helpers: contains(r,c), rowCount, colCount, cells(), toA1() e.g. "B2:D9"
   }
   enum class HAlign { Auto, Left, Center, Right }
   enum class NumFmt { General, Number2, Currency, Percent, Date, Text }   // map to xlsx numFmtId 0,4,164(custom),10,14,49
   data class CellStyle(
       val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false,
       val textColor: Long? = null, val fillColor: Long? = null,           // ARGB
       val hAlign: HAlign = HAlign.Auto, val wrap: Boolean = false,
       val border: Boolean = false, val numFmt: NumFmt = NumFmt.General,
   )
   data class TableStyleRange(val range: CellRange, val styleIndex: Int, val headerRow: Boolean = true, val totalRow: Boolean = false)
   enum class ChartType { Column, Bar, Line, Pie, Area, Scatter }
   data class ChartSpec(val id: String, val type: ChartType, val data: CellRange, val title: String,
       val seriesInColumns: Boolean = true, val anchor: CellRange)          // anchor = where it floats
   data class SheetTable(
       val name: String,
       val rows: List<List<String>>,
       val styles: Map<CellRef, CellStyle> = emptyMap(),
       val colWidths: Map<Int, Float> = emptyMap(),   // in dp; default 96
       val frozenRows: Int = 0, val frozenCols: Int = 0,
       val tables: List<TableStyleRange> = emptyList(),
       val charts: List<ChartSpec> = emptyList(),
   ) { val columnCount: Int = rows.maxOfOrNull { it.size } ?: 0 }
   ```
2. Pure helpers in the same file:
   - `fun a1(ref: CellRef): String` and `fun parseA1(s: String): CellRef?`, supporting `$`.
   - `fun parseRange(s: String): CellRange?`.
   - Re-use `SheetWriter.columnLabel` for column letters.
3. Unit tests in `WS_TEST/sheet/SheetModelTest.kt`: A1 round-trip, `$B$2`, `AA10`, and range
   normalisation.

**Done when:** everything still builds, every old test passes, and the new tests pass. No
behaviour change yet.

### P2.1 Grid rewrite: selection, editing, clipboard (feedback 2, 10)
**Files:** new `WS/sheet/SheetGrid.kt` (the grid composable) and `WS/sheet/SheetSelection.kt`,
plus updates to `SheetViewer.kt` and `SheetSession.kt`.

1. Selection state in `SheetSession`:
   - Replace `selectedRow` and `selectedCol` with `var selection: CellRange` (anchor = top-left
     when created) and `var active: CellRef`, the cell the formula bar edits.
   - Keep `selectedRow` and `selectedCol` as read-only getters that delegate to `active`, so
     other code keeps working.
2. `SheetGrid.kt`. Draw the visible cells yourself; don't use one composable per cell (too slow
   for big sheets):
   - One `Canvas` for gridlines, cell fills, text (`TextMeasurer` with a small LRU of
     `TextLayoutResult`) and the selection overlay, inside a `Box` with your own 2D scroll state
     (`scrollX`, `scrollY` as `Animatable<Float>`). Fling uses
     `splineBasedDecay`/`animateDecay`.
   - Only visible rows and columns are measured and drawn. Column x-offsets come from a prefix
     sum of `colWidths`, with binary search to map a pixel to a column.
   - Frozen header row (A, B, C…) and row numbers, both always drawn.
   - Freeze panes from `frozenRows`/`frozenCols` (sticky regions).
   - Pinch zoom 0.5×–2.0×, anchored at the focal point (same idea as `WS/pdf/PdfViewerState.kt`).
3. Gestures (`pointerInput` with `awaitEachGesture`):
   - Tap a cell: select it. Double-tap a cell, or start typing on a hardware keyboard: edit in
     place.
   - Long-press, then drag: extend the selection. On the phone, show two round **selection
     handles** at the corners; dragging a handle resizes the range.
   - Tap a column or row header to select it whole; drag across headers to select several. The
     top-left corner selects all.
   - Drag a column header's right edge to resize the column. Double-tap that edge to auto-fit it
     (measure the widest of the first 200 rows).
   - Mouse or trackpad (DeX, keyboard cover): click-drag selects, Shift+click extends, and the
     wheel scrolls.
   - Keyboard: arrows move, Shift+arrows extend, Enter goes down, Tab goes right, Ctrl+C/X/V/Z/Y,
     Delete clears, F2 edits.
4. In-place editor: a `BasicTextField` positioned over the active cell, the same size, and growing
   rightwards for long text. Enter commits and moves down, Escape cancels. It stays in sync with
   the formula bar (the same `formulaText`).
5. Context menu (long-press without drag, or right-click): Cut, Copy, Paste, Insert row above or
   below, Insert column left or right, Delete row or column, Clear contents, Format cells…
   (P2.5), Sort A→Z or Z→A.
6. Clipboard (`ClipboardManager`):
   - Copy: the range as TSV text, plus an HTML `<table>` (so it pastes as a table into other
     apps), as a `ClipData` with both mime types.
   - Paste: TSV, CSV or single values into the range starting at `active`, growing the sheet as
     needed.
   - Cut is copy plus clear on paste.
   - All of these go through `mutate {}`, so one undo step each.
7. Insert and delete rows and columns must shift `styles`, `colWidths`, `tables`, `charts` and
   **formula references** (P2.3's `shiftRefs`), like Excel. A reference to a deleted cell becomes
   `#REF!`.
8. Performance targets: open a 20,000 × 20 CSV in under 2 s, and fling at 120 fps on the tablet.
   Add a generated-CSV benchmark to the manual test list.

**Tests** in `WS_TEST/sheet/SheetSessionTest.kt` (pure logic only):
- Range normalisation and paste-grows-sheet.
- Insert and delete a row shifts the styles and the formula `=SUM(B2:B5)`.
- Undo restores everything.

**Done when:** on the phone, you can enter a 10-row budget with one thumb (tap, type, Enter),
select B2:B10 by dragging a handle, copy it and paste it into another app as tab-separated text.

### P2.2 Phone layout (feedback 10)
**Files:** `WS/sheet/SheetViewer.kt`, new `WS/sheet/SheetPhoneBar.kt`, and `WS/Ribbon.kt`
(group spec reuse).

When width < 600 dp:
1. Top: a compact bar with the sheet name dropdown (switch, rename, add or delete sheets), Undo,
   Redo, and a `⋮` menu.
2. The grid fills the screen.
3. Bottom: a **formula input bar** with the cell name (`B7`, tap to type a jump-to address), the
   formula field, and ✓ / ✗. With `imePadding()`, it sits directly on the keyboard.
4. An **accessory row** above the keyboard while editing. Each tap inserts at the cursor:
   `=  (  )  :  ,  $  +  −  ×(*)  ÷(/)  Σ  "  ←  →  ↵`.
   Σ inserts `SUM()` with the cursor inside. ← and → move the cursor.
5. The `⋮`/"Tools" button opens a `ModalBottomSheet` with tabs **Home** (clipboard, format, sort),
   **Insert** (row, column, sheet, chart, function), **Data** (sort, filter, format as table,
   remove duplicates), **View** (freeze, zoom, gridlines) and **File** (save, save copy, export
   PDF, CSV). These are the same `Cmd` entries as the tablet ribbon, so there is one source of
   truth.
6. In landscape on a phone, use the tablet ribbon only if the width is ≥ 600 dp.

**Done when:** every command reachable on the tablet is reachable on the phone, and none is
hidden behind the keyboard.

### P2.3 Formulas: autocomplete, hints, references, ~100 functions (feedback 3)
**Files:** `WS/sheet/FormulaEngine.kt` (split it up), new `WS/sheet/FormulaFunctions.kt`,
`WS/sheet/FormulaCatalog.kt`, `WS/sheet/FormulaRefs.kt` and `WS/sheet/FormulaAssist.kt` (UI),
plus `WS_TEST/sheet/FormulaEngineTest.kt`.

1. **Catalog** (`FormulaCatalog.kt`):
   `data class FnInfo(val name: String, val args: List<String>, val summary: String, val category: String)`.
   One entry per function, for example
   `FnInfo("VLOOKUP", listOf("lookup_value","table","col_index","[exact]"), "Finds a value in the first column and returns one from the same row", "Lookup")`.
   The engine's `when(name)` and the catalog must agree. Add a unit test that every catalog name
   evaluates without `#NAME?`.
2. **Functions** (`FormulaFunctions.kt`; keep the existing ones). Add:
   - Maths: SUMPRODUCT, ROUND/ROUNDUP/ROUNDDOWN (exist), CEILING, FLOOR, TRUNC, SIGN, EXP, LN,
     LOG, LOG10, RAND, RANDBETWEEN.
   - Statistics: AVERAGEA, MINA, MAXA, COUNTBLANK, MODE, STDEV(.S), STDEV.P, VAR(.S), VAR.P,
     LARGE, SMALL, RANK(.EQ), PERCENTILE(.INC), QUARTILE(.INC).
   - Conditional: SUMIFS, COUNTIFS, AVERAGEIF, AVERAGEIFS, MAXIFS, MINIFS, IFS, IFERROR, IFNA,
     SWITCH, XOR.
   - Lookup: VLOOKUP, HLOOKUP, XLOOKUP (with if_not_found and match_mode 0/-1/1), INDEX, MATCH
     (0/1/-1), CHOOSE, ROWS, COLUMNS, ROW, COLUMN.
   - Text: MID, FIND, SEARCH, SUBSTITUTE, REPLACE, REPT, TEXT (formats `0`, `0.00`, `#,##0`,
     `0%`, `yyyy-mm-dd`, `dd/mm/yyyy`), TEXTJOIN, VALUE, PROPER, EXACT, CHAR, CODE.
   - Date: DATE, TIME, NOW, TODAY (exists), YEAR, MONTH, DAY, HOUR, MINUTE, WEEKDAY, WEEKNUM,
     EDATE, EOMONTH, DATEDIF, NETWORKDAYS, DAYS.
     Dates are **serial numbers like Excel** (1900 system, with the 1900-leap-year quirk).
     `NumFmt.Date` displays them.
   - Finance: PMT, IPMT, PPMT, FV, PV, NPER, RATE (Newton), NPV, IRR (Newton with a bisection
     fallback).
   - Information: ISBLANK, ISNUMBER, ISTEXT, ISERROR, ISNA.
   - Criteria strings for the `*IF(S)` functions: `">=10"`, `"<>x"`, wildcards `*` and `?`.
3. **References** (`FormulaRefs.kt`):
   - The tokenizer understands `A1`, `$A$1`, `A$1`, `A:A`, `1:1`, `Sheet2!B3` and
     `'My sheet'!B3:C9`. Cross-sheet references need the session to pass all sheets to the
     evaluator.
   - `fun shiftRefs(formula: String, dRow: Int, dCol: Int): String` (used by fill and copy-paste)
     keeps `$` parts fixed.
   - `fun adjustForInsert(formula, sheetName, atRow/atCol, count)` and `adjustForDelete` (used by
     P2.1 step 7).
   - Circular references give `#CIRC!` instead of recursing forever (keep a visiting set).
4. **Recalculation:** cache evaluated values per sheet in the session (`Map<CellRef, Value>`) and
   invalidate it on `mutate`. Evaluation must not run in composition for every visible cell on
   every frame.
5. **Assist UI** (`FormulaAssist.kt`), shown under the in-place editor or the phone formula bar:
   - While the token at the cursor is `=` or `=VL…` and so on: a popup listing up to 6 catalog
     matches (name in bold, signature, summary). Tap or Enter inserts `NAME(`.
   - Inside a function's parentheses: a signature hint chip like `VLOOKUP(lookup_value, **table**,
     col_index, [exact])` with the current argument in bold (count commas at the current depth).
   - **Point mode:** while editing a formula, tapping a cell inserts its reference at the cursor,
     and dragging inserts a range. Each reference in the text gets a colour, and the same colour
     outlines that range in the grid (cycle 6 palette colours).
   - "Insert function" (`fx` button) opens a searchable list by category.
6. **Fill handle:** a small square at the bottom-right of the selection. Drag it down or right to
   fill. Formulas are shifted with `shiftRefs`. Numbers in a series (1, 2 → 3, 4…) and dates
   continue the step. Plain text repeats.

**Tests:** at least one assertion per new function, including the edge cases:
- Empty ranges, text in numeric ranges, `#DIV/0!`, `#N/A` from lookups.
- `shiftRefs` with mixed `$`, and cross-sheet references.
- Circular references.
- Excel-checked values for PMT(0.05/12, 360, 200000) = -1073.64 and IRR({-100, 30, 40, 50}) ≈ 0.0889.

**Done when:**
1. Type `=vl`; the popup shows VLOOKUP, and tapping it gives `=VLOOKUP(`.
2. Tap B2, then type `,`.
3. Drag D2:E9, then type `,2,0)` and press Enter.
4. The right value appears.
5. Fill it down 5 rows and the references shift.

### P2.4 Quick stats on a selection (feedback 4)
**Files:** new `WS/sheet/SelectionStats.kt` (pure), plus `SheetViewer.kt` (an existing footer
around line 352 already shows "Sum · Avg · Count"; replace it).

1. `fun stats(values: List<Value>): Stats(sum, average, count, numericCount, min, max)`. Pure, with
   unit tests.
2. With 2+ cells selected, a status chip on the bottom bar (tablet) or above the formula bar
   (phone) shows `Sum 1,234 · Avg 123.4 · Count 10`. Tap it to open a sheet listing all six
   values. Each row has:
   - **Copy value**.
   - **Insert formula**, which writes `=SUM(B2:B9)` (and so on) into the first empty cell below a
     vertical selection, or right of a horizontal one, then selects that cell.
3. A **Quick analysis** button (a lightning icon) appears next to the selection on the tablet, or
   in the chip sheet on the phone. Its actions:
   - **Totals:** a SUM row below each selected column.
   - **Sort:** by the active column.
   - **Filter:** P2.5.
   - **Format as table:** P2.5.
   - **Chart:** P2.6.
   - **Remove duplicates:** keep the first occurrence by entire row.

**Done when:** selecting a column of 10 numbers shows the right sum, and "Insert SUM" writes the
formula with the correct range.

### P2.5 Formatting and Format as table, saved in xlsx (feedback 4)
**Files:** `SheetModel.kt`, `SheetSession.kt`, `SheetGrid.kt`, new `WS/sheet/FormatPanel.kt`,
new `WS/sheet/XlsxStyles.kt`, `SheetParser.kt`, `SheetWriter.kt` and the tests.

1. Format panel (bottom sheet on the phone, side panel on the tablet), applied to the selection:
   - Bold, italic and underline; text colour and fill colour (12 swatches plus "none").
   - Alignment left, centre or right; wrap.
   - Borders: all or none.
   - Number format: General, Number, Currency (from the device locale, written as a custom
     numFmt), Percent, Date or Text.
   - Increase or decrease decimals.
   - Ribbon quick buttons: B, I, fill, number format.
2. **Format as table:**
   - Pick one of 6 styles (header colour plus banding, derived from `MaterialTheme.colorScheme`
     palettes and stored as fixed ARGB values in the file).
   - It creates a `TableStyleRange`. The header row is bold with a coloured fill, rows are banded,
     and the header gets ▼ filter buttons.
   - The filter dropdown offers: sort A→Z or Z→A, a checklist of distinct values (max 500, with a
     search box), and number filters (>, <, between, top 10).
     Filtered-out rows are **hidden, not deleted**: add `hiddenRows: Set<Int>` to `SheetTable`.
     It is written as `hidden="1"` on `<row>`.
   - Toggles a total row with a SUM per numeric column.
3. **Saving to xlsx** (`XlsxStyles.kt` plus `SheetWriter.toXlsxBytes`):
   - Build `xl/styles.xml` with the fonts, fills, borders, numFmts and cellXfs needed. Dedupe
     identical `CellStyle`s into one xf index, and write `s="n"` on each `<c>`.
   - Column widths go in `<cols><col min max width customWidth="1"/>` (convert dp to Excel
     character units, about dp / 7).
   - Freeze panes go in `<sheetViews><sheetView><pane xSplit ySplit topLeftCell state="frozen"/>`.
   - Tables: write the cell styles explicitly, so it looks right everywhere, **and**
     `<autoFilter ref="A1:D20"/>` on the sheet. Don't write `xl/tables/*.xml` in v1.0 (too
     fiddly); it can come later.
4. **Reading from xlsx** (`SheetParser.parseXlsx`):
   - Parse `styles.xml`: numFmts, fonts (b, i, u, color rgb), fills (patternFill fgColor rgb),
     borders (any side present means `border = true`), cellXfs (alignment horizontal, wrapText).
   - Map each `<c s="n">` to a `CellStyle`. Also read `<cols>` widths, the frozen pane,
     `<autoFilter>` and hidden rows.
   - **Round-trip rule:** if the file has things we don't model (conditional formats, data
     validation, merged cells, comments, images, defined names, pivots, macros), set
     `lossless = false`. The session then keeps "Save a copy" as the only save, as it does today
     (`keepsOriginal`). Merged cells are very common, so model them now: add
     `merged: List<CellRange>` to the table, read and write `<mergeCells>`, draw them merged in
     the grid, and treat them as lossless.
5. Tests in `WS_TEST/sheet/XlsxRoundTripTest.kt`: build a table with styles, a merge, widths, a
   freeze and hidden rows, then write it, parse it back and check it's equal. Also parse a real
   Excel-made fixture: put a small `.xlsx` saved by Excel or LibreOffice in
   `feature/workspace/src/test/resources/`. Make it with a script if needed and note how in the
   commit.

**Done when:**
1. Format a range as a table and save it.
2. Open it in LibreOffice on the PC (`soffice --headless --convert-to pdf` is fine for a check).
3. The colours, bold header, widths and filter arrows are all there.
4. Reopen it in Leaf: identical.

### P2.6 Charts (feedback 4)
**Files:** new `WS/sheet/chart/ChartModel.kt` (series extraction, pure),
`WS/sheet/chart/ChartRenderer.kt` (Compose Canvas), `WS/sheet/chart/ChartXml.kt` (DrawingML
read/write), plus `SheetGrid.kt` and `SheetWriter.kt`/`SheetParser.kt`.

1. `ChartModel`: from a `CellRange` plus `seriesInColumns`, it produces categories (the first
   column or row when it's text) and series (name from the header, values evaluated through the
   formula engine). Pure, with unit tests.
2. `ChartRenderer`: column, bar, line, pie, area and scatter on Canvas.
   - Nice axis ticks (1/2/5 × 10ⁿ), axis labels and a legend.
   - Up to 8 series colours from the palette (light and dark aware).
   - Value labels on pie charts.
   - Animate in with `LeafMotion.emphasized()` (bars grow, line draws on).
   - Tapping a point shows a tooltip.
3. Insert flow:
   - Select data, choose Chart, then a picker shows live thumbnails of all 6 types.
   - The chosen chart appears as a floating card over the grid, anchored to cells (it moves with
     scrolling).
   - Drag to move it, use the corner handle to resize, and tap to edit (type, title, series
     orientation, delete).
   - The chart updates live when its data changes.
4. **Save:** for each chart, write:
   - `xl/charts/chartN.xml`: a `c:chartSpace` with `c:barChart` (`barDir col`/`bar`),
     `c:lineChart`, `c:pieChart`, `c:areaChart` or `c:scatterChart`. Series use `c:tx`/`c:cat`/
     `c:val` with `c:numRef`/`c:strRef` formulas (`Sheet1!$B$2:$B$9`) **and** cached values.
   - `xl/drawings/drawing1.xml` with a `xdr:twoCellAnchor` from the anchor range.
   - The rels: sheet → drawing → chart.
   - The content types.

   Check it opens in LibreOffice. If possible, also check Excel online, which the user can do.
5. **Read:** parse the same subset back into a `ChartSpec`. Unknown chart XML sets
   `lossless = false` (see P2.5).
6. Export a chart as PNG (render to an `ImageBitmap` at 3×, save through `ACTION_CREATE_DOCUMENT`)
   and as part of the sheet PDF (P2.7).

**Done when:** insert a column chart from a 4×5 range, save, and reopen in Leaf and in
LibreOffice: the chart is there with the right series.

### P2.7 Save sheets (and Word and text) as PDF (feedback 7)
**Files:** new `WS/sheet/SheetPdfExporter.kt`, `WS/editor/EditorSession.kt` (the
`FilePurpose.ExportPdf` path already exists), `WS/WorkspaceCommands.kt` and `WS/Ribbon.kt`
(add `Cmd.ExportPdf` to the sheet's File tab).

1. A page-setup dialog:
   - Paper A4 or Letter (default from the locale), portrait or landscape.
   - Scale: fit all columns on one page wide, or 100%.
   - Print gridlines (on), repeat the first row on every page (on if the sheet has a header or
     table), and selection only versus the whole sheet.
2. The exporter is pure layout plus Android `PdfDocument`:
   - Paginate columns into page widths, then rows into page heights; order is down, then over.
   - Draw cell text with styles (bold, colours, alignment, number formats, wrap), fills,
     gridlines, merged cells and charts (via the same `ChartRenderer` logic drawing to an
     Android `Canvas`).
   - Header: the sheet name. Footer: "Page n of m".
3. It runs on `Dispatchers.Default` with a progress indicator and is cancellable. Output goes to
   the existing `ACTION_CREATE_DOCUMENT` flow (`FileRequest` with `FilePurpose.ExportPdf`). On
   success, a snackbar offers **Open** (in a new Leaf tab) and **Share**.
4. Word and Text: check that their existing `ExportPdf` works. If it doesn't, fix it with the same
   pipeline.
5. Unit test the pagination maths (`SheetPdfLayout`): column and row breaks for given widths,
   and the header repeats.

**Done when:** a 300-row × 12-column sheet with a table and a chart exports to a correct
multi-page landscape PDF that opens in Leaf's own PDF viewer.

---

## Phase 3: S Pen, stylus and touch

### P3.1 Stylus input everywhere (feedback 3)
**Files:** new `WS/input/StylusInput.kt` (shared helpers), plus `WS/sheet/SheetGrid.kt`,
`WS/pdf/PdfViewer.kt`, the PDF markup files (`WS/pdf/PdfMarkupExport.kt` and wherever
Pen/Highlight are handled) and `WS/doc/WordViewer.kt`.

1. Helpers:
   - `PointerInputChange.isStylus` (`type == PointerType.Stylus || type == PointerType.Eraser`).
   - `isSideButtonPressed` (from `PointerEvent.buttons.isSecondaryPressed`, or the
     `MotionEvent.BUTTON_STYLUS_PRIMARY` bit via `pointerInteropFilter` where Compose doesn't
     expose it).
   - A `Modifier.stylusHover(onHover)` built on `PointerEventType.Enter/Move/Exit` while
     `!pressed`.
2. Palm rejection: while a stylus is hovering or touching (and for 300 ms after), ignore
   `PointerType.Touch` in drawing surfaces. Fingers still scroll and zoom when no pen is near.
3. PDF:
   - The pen draws ink **without choosing the Pen tool first**: a stylus drag on a page is ink.
     The finger still scrolls.
   - The eraser end, or the side button held during a drag, erases strokes it touches.
   - Pressure maps to width (`PointerInputChange.pressure`, 0.6×–1.4×).
   - Hover shows a small dot with the pen colour and size.
   - Ink is saved through the existing markup export path.
4. Sheets:
   - A stylus tap selects, a stylus drag selects a range, and the finger scrolls.
   - The side button plus a tap opens the context menu.
   - **Handwriting into cells:** the in-place editor `BasicTextField` gets
     `Modifier.stylusHandwriting()` (Compose foundation, Android 14+ / API 34). Writing on a
     selected cell with the S Pen enters edit mode and converts handwriting to text. On API < 34
     it's simply absent; don't show a broken affordance.
5. Word: the same handwriting support on the text editor field.
6. Hover scrolling: hovering the pen near the top or bottom 48 dp edge of the grid or PDF
   auto-scrolls, like Samsung apps do.

**Done when:** on the emulator, use `adb shell input stylus tap/swipe` (or the emulator's extended
controls). A stylus swipe on a PDF draws ink and a finger swipe scrolls. On the Tab S9 (the user
tests), writing in a cell converts to text.

### P3.2 Capture: select, draw, copy, save, share (feedback 8)
**Files:** new `WS/capture/CaptureOverlay.kt`, `WS/capture/CaptureSession.kt` and
`WS/capture/ShareUtil.kt`, plus `WS/Ribbon.kt` (`Cmd.Capture`, on the View tab for every
kind), `WS/WorkspaceCommands.kt`, `app/src/main/AndroidManifest.xml` (a `FileProvider`) and
`app/src/main/res/xml/file_paths.xml`.

1. Source image:
   - For a PDF, render the visible page area at 2× display density directly from `PdfEngine`
     (sharp, no app chrome).
   - For a sheet or doc, capture the document canvas composable with `rememberGraphicsLayer()`
     plus `toImageBitmap()`.
   - "Screenshot current page" means the full current PDF page at 2×.
2. Overlay flow:
   - The frozen image fills the window.
   - Choose **Rectangle** or **Freeform** (lasso path); this works with pen or finger.
   - Then the drawing tools: pen, highlighter (multiply blend), eraser, 4 colours and 3 widths,
     plus undo.
   - Then actions: **Copy**, **Save PNG**, **Share** and **Cancel**.
     - Copy puts a `ClipData` image URI on the clipboard via the FileProvider.
     - Save PNG goes through `ACTION_CREATE_DOCUMENT`.
     - Share uses `ACTION_SEND` with `image/png` plus `FLAG_GRANT_READ_URI_PERMISSION`.
3. FileProvider: authority `${applicationId}.files`, sharing only `cache/shared/`. Clear files
   older than 1 day on app start. This is not a permission, so the "no permissions" rule holds.
4. S Pen shortcut: a long-press of the side button over a document (no drag) opens Capture.
5. The output is a PNG with transparency outside a freeform lasso.

**Done when:** capture a freeform area of a PDF page, draw on it, then Copy and paste it into
another app, Save it (opens in Gallery) and Share it to any app.

---

## Phase 4: PDF extraction and the first slice of our own engine (feedback 8)

### P4.1 Export pages as high-DPI PNG
**Files:** new `WS/pdf/PdfImageExport.kt`, plus `PDF/PdfEngine.kt`/`PlatformPdfEngine.kt` (add
`renderRegion`) and `WS/Ribbon.kt` (`Cmd.ExportImages`, on the PDF Pages tab).

1. Dialog: pages (current, all, or a range like `1-3,7`) and DPI (150, 300 or 600).
2. `PdfEngine.renderRegion(page, scale, srcRect, into: Bitmap)` renders tiles, using the PdfRenderer
   transform matrix with a clip. A 600 DPI A4 page is 4960×7016 ≈ 139 MB as ARGB, so **never
   allocate it whole**:
   - Render strips 512 px tall.
   - Encode them into one PNG with a streaming encoder: write our own minimal PNG writer
     (IHDR, IDAT via `java.util.zip.Deflater` over filtered scanlines, IEND) in
     `WS/pdf/PngStreamWriter.kt`. Pure, with a unit test that decodes the result with
     `BitmapFactory` in an instrumented test, or `ImageIO` on the JVM.
3. Multiple pages: one PNG per page into a folder the user picks (`OpenDocumentTree`,
   `DocumentsContract.createDocument`), named `<file>-p001.png`.
4. Progress, cancel, and a snackbar at the end.

**Done when:** a 600 DPI export of a 12-page PDF finishes without an out-of-memory error on the
phone emulator, and the PNGs open at the right pixel size.

### P4.2 Our own engine: text and image layer (Rust)
**Files:** new crate `rust/crates/leaf-pdf/` (add it to `rust/Cargo.toml` workspace members),
re-exported via `rust/crates/leaf-core/src/lib.rs` (UniFFI, like `detect_format`), plus
`core/engine/` (Kotlin wrapper) and `PDF/` (a `PdfTextLayer` interface).

Scope (only this, for v1.0):
1. `lexer.rs`/`parser.rs`: PDF objects (null, bool, number, string literal and hex, name, array,
   dict, stream, indirect ref).
2. `xref.rs`:
   - Classic xref tables and **xref streams** (PDF 1.5+), and `/Prev` chains for incremental
     updates.
   - Object streams (`/Type /ObjStm`).
   - On a broken xref, fall back to scanning for `n 0 obj`.
3. `filters.rs`: FlateDecode (the `miniz_oxide` crate, MIT) with PNG predictors (Predictor ≥
   10), ASCIIHex, ASCII85 and RunLength. DCTDecode is pass-through for images only.
4. `pages.rs`: the page tree with inherited `/Resources`, `/MediaBox`, `/CropBox` and `/Rotate`.
5. `content.rs`: content-stream tokenizer and a graphics-state stack (`q`, `Q`, `cm`), text state
   (`BT`, `ET`, `Tf`, `Tc`, `Tw`, `Tz`, `TL`, `Ts`, `Td`, `TD`, `Tm`, `T*`, `Tj`, `TJ`, `'`,
   `"`), plus `re`/`m`/`l`/`S`/`f` path ops **only to collect ruling lines** (horizontal and
   vertical segments) for table detection.
6. `fonts.rs`:
   - Simple fonts with `/Encoding` (WinAnsi, MacRoman, Standard plus `/Differences`), `/Widths`
     and `/ToUnicode` CMaps (bfchar, bfrange).
   - Type0/CID fonts with Identity-H plus ToUnicode, and `/W` widths.
   - Without ToUnicode, fall back to the encoding plus the Adobe Glyph List subset.
7. API exported through UniFFI:
   ```rust
   pub struct Glyph { pub text: String, pub x: f32, pub y: f32, pub w: f32, pub h: f32, pub size: f32 }  // page space, origin top-left
   pub struct Line  { pub x1: f32, pub y1: f32, pub x2: f32, pub y2: f32 }
   pub struct PdfImage { pub width: u32, pub height: u32, pub format: String /* "jpeg"|"png" */, pub bytes: Vec<u8>, pub x: f32, pub y: f32, pub w: f32, pub h: f32 }
   #[uniffi::export] pub fn pdf_open(bytes: Vec<u8>, password: Option<String>) -> Result<Arc<PdfDoc>, PdfError>;
   // PdfDoc methods: page_count(), page_size(i), glyphs(i) -> Vec<Glyph>, rules(i) -> Vec<Line>, images(i) -> Vec<PdfImage>
   ```
   Image XObjects:
   - DCT: return the raw JPEG bytes.
   - Flate with DeviceRGB, DeviceGray or Indexed and 8 bpc: convert to PNG (the `png` crate,
     MIT/Apache).
   - Anything else (JBIG2, JPX, CMYK): skip it and count it, so the UI can say "3 images couldn't
     be extracted".
8. Encryption: RC4 and AES-128 with an empty user password are common, so support those
   (standard security handler R2–R4). AES-256 (R6) is in scope only if it's straightforward;
   otherwise return `PdfError::Encrypted` and the UI asks for a password or explains.
9. Security:
   - Every length and count is bounds-checked, with no `unwrap()` on input-derived data.
   - Recursion depth is capped at 64, there's a 256 MB decompression bomb limit, and xref loops
     are detected.
   - Add a `cargo fuzz` target `fuzz_open`. Run it for 10 minutes before the phase is done and
     commit any crash cases as regression tests.
10. Tests:
    - Generate fixture PDFs in `rust/crates/leaf-pdf/tests/fixtures/` with a small Python
      script (reportlab or raw writing), committed alongside, covering a simple text page, xref
      stream plus object streams, a Type0 font, a table with ruling lines, and an embedded
      JPEG/PNG.
    - Assert the extracted text and positions within ±1 pt.
11. Gradle: make sure the Android build compiles the new crate for arm64-v8a, armeabi-v7a and
    x86_64, the same way `leaf-core` is built now. Check that the release AAB contains the `.so`
    files.

Bonus, which falls out of this: implement `PdfEngine.search` for API < 35 using `glyphs()`, so
`canSearch` becomes true everywhere. Update the search bar text in `WS/pdf/PdfSearch.kt`.

### P4.3 Extract tables to Excel
**Files:** new `WS/pdf/extract/TableDetector.kt` (pure Kotlin, testable),
`WS/pdf/extract/ExtractTableScreen.kt` and `WS/Ribbon.kt` (`Cmd.ExtractTable`, on the PDF Pages
tab, shown only when the engine loads).

1. Detection (`TableDetector`, input = glyphs plus ruling lines for one page):
   1. Merge glyphs into words (a gap < 0.3 × font size), then into lines (same baseline ± 2 pt).
   2. If ruling lines form a grid (≥ 2 horizontal and ≥ 2 vertical lines intersecting), the cells
      are the grid rectangles. Assign words to cells by their centre.
   3. Otherwise (no lines), cluster word x-starts across consecutive lines into column bands.
      A column band is an x-interval that holds words on ≥ 60% of lines, with gaps ≥ 1.5 × the
      average character width. Rows are lines; a line with a single word in the first column
      followed by continuation lines is merged into the row above (wrapped cells).
   4. The output is `DetectedTable(bounds, rows: List<List<String>>, confidence)`. A page may
      contain several tables.
   5. Numbers: strip thousands separators and keep negatives in `(1,234)` form as `-1234`, so
      they import as numbers.
2. Screen:
   - The page image with the detected table outlined, and a list when there are several tables.
   - Below it, a preview grid.
   - The user can drag column dividers on the page image to fix the splits; the preview updates.
   - Range of pages: "Same layout on pages 3–9" appends rows (bank statements!).
3. Actions:
   - **Open as sheet**: a new Leaf tab with a `SheetSession` from the rows.
   - **Save as .xlsx** or **.csv**: via `SheetWriter` and `ACTION_CREATE_DOCUMENT`.
   - **Copy**: as TSV.
4. Tests with the fixtures from P4.2, and with a real bank-statement-like PDF generated by a
   script: a ruled table, an unruled table, and wrapped cells.

### P4.4 Extract images
**Files:** `WS/pdf/extract/ExtractImagesScreen.kt`, plus `WS/Ribbon.kt` (`Cmd.ExtractImages`).

A grid of every image found (thumbnail, size and page). Select some or all, then **Save** to a
picked folder (original JPEG bytes, or PNG) or **Share**. It tells the user how many images it
skipped and why.

> **Cut line:** if P4.2 isn't solid (fixtures failing, fuzz crashes), ship v1.0 with P4.1 only
> and leave `Cmd.ExtractTable` and `Cmd.ExtractImages` **out of the ribbon**. Move them to
> v1.1. Write this down in `docs/ROADMAP.md`.

---

## Phase 5: animation settings and Compiz-style effects (feedback 6)

Existing pieces to reuse: `DS/effect/BurnEffect.kt` (AGSL burn plus `rememberReducedMotion`),
`genie` in `WS/WorkspaceLayer.kt` (around line 322), and `CubeDocumentPreview` and the dock in
`WS/Dock.kt`.

### P5.1 Settings screen
**Files:** new module-local screen `feature/home/.../SettingsScreen.kt` (or a new
`feature/settings` module if you prefer; register it in `settings.gradle.kts`), plus
`DATA/LeafData.kt`, `APP/MainActivity.kt` (navigation) and `DS/theme/Tokens.kt`.

1. `LeafData` additions:
   - `enum class AnimSpeed(val factor: Float) { Off(0f), Slow(0.5f), Normal(1f), Fast(1.5f), Faster(2f) }`
   - `enum class CloseEffect { Burn, Explode, Fold, Fade }`
   - `enum class MinimizeEffect { MagicLamp, Genie, Scale, Fade }`
   - `enum class RestoreEffect { ZoomWobble, Zoom, Fade }`
   - `enum class TabEffect { Cube, Glide, Slide, None }`
   - `wobblyWindows: Boolean`.
   - Each one gets a StateFlow and a setter, stored by name (same pattern as `theme`).
   - The defaults are Normal, Burn, MagicLamp, ZoomWobble, Slide, and wobbly on.
2. Motion plumbing in `Tokens.kt`:
   - `data class MotionPrefs(...)` and `val LocalMotionPrefs = staticCompositionLocalOf { MotionPrefs() }`.
   - `LeafMotion.standard()` and the others take the speed into account. For springs, use
     `stiffness × factor²` (time scales as 1/√stiffness). Tweens use `duration / factor`.
   - `Off` returns `snap()`.
   - If `rememberReducedMotion()` is true (system animator scale 0), treat it as Off unless the
     user explicitly chose a speed in Settings. Store an `explicit` flag.
   - Provide it at the root in `MainActivity`.
3. Settings screen sections:
   - **Appearance:** theme, palette and text size (already in LeafData).
   - **Reading:** night pages, sepia and reader font.
   - **Animations:**
     - Speed as a segmented control.
     - For each effect, a picker where every option has a **live preview tile** that loops the
       effect on a mini window.
     - The wobbly toggle.
     - A "Preview" button that plays minimize then restore on a sample window.
   - **Folders:** linked folders from P1.3, with add and remove.
   - **About:** the version (and `core_version()` from Rust), the GPL-3.0 licence text, the
     open-source licences of dependencies, the privacy statement ("Leaf Office has no internet
     permission. Nothing leaves your device.") and the source code link.
4. Entry point: a gear icon in the home header next to the theme button. The theme button stays
   as a shortcut.

### P5.2 Effects
**Files:** new `DS/effect/MagicLamp.kt`, `DS/effect/Wobbly.kt`, `DS/effect/Explode.kt`,
`DS/effect/Fold.kt` and `DS/effect/WindowSnapshot.kt`, plus `WS/WorkspaceLayer.kt` (pick an
effect by preference) and `WS/Dock.kt` (pill bounds for the target, cube and glide tab switch).

Shared rule: **never animate the live document tree.**
1. `WindowSnapshot.kt`: capture the window once with `rememberGraphicsLayer()` plus
   `record { drawContent() }`, then `toImageBitmap()`.
2. Animate that bitmap in an overlay `Canvas` while the real window is already in its final state
   (hidden).
3. This is what keeps it at 120 fps.

| Effect | How |
|---|---|
| **Magic lamp** (minimize) | Mesh of 16×24 vertices over the snapshot. As progress goes 0 → 1, each row's y moves toward the pill. Row width narrows along a sine-shaped funnel whose x-centre bends toward the pill's centre; bottom rows arrive first (Compiz-style). Draw with `android.graphics.Canvas.drawBitmapMesh` via `drawIntoCanvas`. Restore = reverse. |
| **Genie** (minimize) | Already exists in `WorkspaceLayer.genie`; move it to `DS/effect/` and keep it as an option. |
| **Wobbly windows** | 8×8 spring-mass grid (Verlet, stiffness/damping from prefs). While a window is dragged (split view, floating) or on restore, the grabbed point follows the finger and the others follow by springs. Draw the snapshot with `drawBitmapMesh`. Settle when the max velocity is < 0.5 px per frame, then swap back to the live window. |
| **Zoom + wobble** (restore from pill) | Scale from the pill rect to full with `LeafMotion.emphasized()`, with the wobbly mesh excited by the scale velocity for a jelly settle. |
| **Burn** (close) | Existing `burnAway` shader. Keep it. |
| **Explode** (close) | Split the snapshot into ~120 triangles (a jittered grid). Each flies outward from the touch origin with random spin and gravity, fading out over 450 ms. One `drawVertices` call per frame. |
| **Fold** (close) | AGSL shader, or 2 `graphicsLayer` halves: fold in half vertically (`rotationX` with `cameraDistance`), then fold again and fly away. |
| **Cube** (tab switch) | Two snapshots on adjacent faces: `rotationY` 0→-90 and 90→0 with `transformOrigin` at the shared edge and `cameraDistance = 12 * density`. Reuse the ideas from `Dock.CubeDocumentPreview`. |
| **Glide** (tab switch) | Old tab scales to 0.9 and fades while the new one slides from 8% with a fade. |

Fallbacks:
- Below API 33 (no AGSL), Burn falls back to Fade.
- Mesh effects work on all supported APIs (`drawBitmapMesh` is old API).
- With Speed = Off, every effect is skipped: an instant state change.

Measure:
- Enable "Profile GPU rendering" (or use `adb shell dumpsys gfxinfo org.leafoffice.app framestats`)
  on the tablet emulator. Each effect should average ≤ 8 ms per frame.
- Effect length at Normal is 300–450 ms.
- Ending any effect early (a tap during the animation) must not leave a ghost snapshot.

**Done when:** every combination can be picked in Settings, previews loop in the picker, choices
persist across restarts, and Speed Off makes minimize, restore, close and tab switch instant.

---

## Phase 6: release on Google Play

### P6.1 Remove every placeholder
1. Run this and fix each hit, by building the feature or removing its entry point:

   ```powershell
   git grep -n -i -E "coming in|later version|coming soon|not yet|TODO\(|placeholder" -- app core feature
   ```

2. Check that every `Cmd` in `WS/Ribbon.kt` reachable from any ribbon tab has a real handler in
   `WorkspaceCommander.run` and a sensible `enabled` state. Add a unit test that walks every tab
   for every file kind and asserts that each command is in an "implemented" set.
3. The "Two pages" PDF view: implement it as side-by-side spreads on wide screens in
   `WS/pdf/PdfLayout.kt` and `PdfViewer.kt`, or remove the button.
4. Formats we can't open (`.xls`, `.doc`, `.ppt`) show one honest error screen offering to open the
   file in another app (`ACTION_VIEW` chooser).

### P6.2 Release build
**Files:** `app/build.gradle.kts`, `app/proguard-rules.pro`, `gradle/libs.versions.toml`, and a
new `docs/RELEASING.md`.

1. **The owner creates the upload key; the agent never does.** Document the command in
   `docs/RELEASING.md`:

   ```powershell
   & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -v -keystore D:\Keys\leaf-upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Gradle reads `D:\Keys\leaf-signing.properties` (outside the repo) through the env var
   `LEAF_SIGNING_PROPERTIES`, with storeFile, storePassword, keyAlias and keyPassword. When it's
   absent, the release build is unsigned, so CI and other contributors still build. Add
   `*.jks` and `*signing*.properties` to `.gitignore`.
3. `versionCode = 10` and `versionName = "1.0.0"`. Set `ndk { debugSymbolLevel = "SYMBOL_TABLE" }`
   so Play gets native symbols.
4. R8: add keep rules for JNA (`-keep class com.sun.jna.** { *; }` and `-keep class * implements com.sun.jna.** { *; }`)
   and for the UniFFI-generated package. Then **install and run the release build** on both
   emulators and open every file type. Minification bugs only show up there.
5. Build the bundle:

   ```powershell
   .\gradlew.bat :app:bundleRelease
   ```

   The output is `app/build/outputs/bundle/release/app-release.aab`. Check the size, and that
   the `.so` files for arm64-v8a, armeabi-v7a and x86_64 are present.
6. Baseline profile: add the `androidx.baselineprofile` plugin plus a `:baselineprofile` module
   that opens the home screen, a PDF and a sheet. Then generate the profile.
7. Bump `targetSdk` if Play requires a newer one at submission time (currently 36). Check the
   Play Console warning.

### P6.3 Store listing material (the agent writes it; the owner uploads it)
**Files:** new `docs/store/`: `listing.md`, `privacy.md`, `data-safety.md` and `screenshots/`.

1. `privacy.md`: no data collected, no internet permission, files stay on the device, no
   accounts, and a contact email field left as `<owner fills in>`. Publish it via GitHub Pages
   (the owner enables it) and use that URL in the Console.
2. `data-safety.md`: the answers for the form. No data collected, no data shared, no encryption
   in transit needed (no transmission). Files the app reads stay on the device, which does not
   count as "collection".
2b. `all-files-declaration.md`: the text for Play Console → App content → **All files access
   permission**.
   - Core use case: **"Document management"** (also the listed "File manager / document viewer"
     category).
   - Justification: "Leaf Office is an offline PDF, document and spreadsheet editor. With the
     user's opt-in it lists the documents in Download and Documents, including subfolders,
     because Android's folder picker cannot select the Download folder. The app has no internet
     permission; files never leave the device."
   - Include a short screen-recording script (≤ 30 s): home → "See all your documents" card →
     Allow → system toggle → back → all documents listed → open one. The owner records it on the
     Tab S9.
   - Note for the owner: Google may reject this the first time. If so, release with the
     permission removed (P1.3 alone still works) and appeal. Keep P1.4 behind a single
     `BuildConfig.ALL_FILES_ACCESS` flag, set from a Gradle property, so the permission and UI
     can be dropped from a build without code changes.
3. `listing.md`:
   - Title "Leaf Office: PDF, Docs & Sheets" (≤ 30 characters).
   - Short description (≤ 80 characters).
   - Full description (≤ 4,000 characters): features, "no ads, no subscriptions, no tracking,
     open source (GPL-3.0)" and the source link.
   - Category: Productivity. Tags.
4. Screenshots in `docs/store/screenshots/`: 8 phone (1080×2400) and 8 tablet (2560×1600), in
   light and dark. Cover home, PDF search, PDF ink, a sheet with a chart, formula autocomplete,
   format as table, capture, and Settings with animations. Take them from the emulator with
   `adb exec-out screencap -p`. Use demo files from `docs/store/demo/`, generated by script; no
   personal data.
5. Feature graphic 1024×500 and icon 512×512 PNG, exported from the existing launcher icon.
6. Content rating: answers for the IARC questionnaire (no violence etc.). Target audience 13+.
7. **Closed testing (owner):** new personal developer accounts need **at least 12 testers opted
   in for 14 consecutive days** before applying for production. Start a closed track with the
   build from the end of Phase 1 and keep updating it. Write the tester invite text in
   `docs/store/testers.md`.

### P6.4 Release checklist (every item must be checked by Claude or the owner before production)
- [ ] The placeholder grep is clean, and the ribbon command test passes.
- [ ] The release build was tested on phone and tablet emulators, plus the Tab S9 (owner).
- [ ] Damaged file of each type: a friendly error, no crash.
- [ ] Big files: a 50 MB PDF, a 20k-row CSV, a 5 MB xlsx. All usable.
- [ ] Rotation, split screen, DeX and the keyboard cover on the Tab S9.
- [ ] Low memory: `adb shell am send-trim-memory org.leafoffice.app RUNNING_CRITICAL` while
      viewing. The app recovers without losing unsaved edits (restored or prompted).
- [ ] TalkBack: every button is labelled and the home screen and a PDF are navigable. Font scale
      1.3 has no clipped text.
- [ ] Dark and light themes, all 4 palettes.
- [ ] Open with / Share to Leaf works from Files, Gmail, WhatsApp and Drive on the Tab S9 (owner).
- [ ] All-files access: off by default; allow and revoke both behave correctly.
- [ ] The merged manifest's only permission is `MANAGE_EXTERNAL_STORAGE`, with no INTERNET:

  ```powershell
  & "$env:ANDROID_HOME\build-tools\<ver>\aapt2.exe" dump permissions app\build\outputs\apk\release\app-release.apk
  ```

- [ ] `cargo fuzz` ran ≥ 10 minutes on leaf-pdf with no crashes (if Phase 4 ships).
- [ ] `docs/ROADMAP.md` and `README.md` are updated with what v1.0 contains.

---

## Order of work

```
P0 baseline (done) → P1.1 → P1.2 → P1.3 → P1.4 → P1.5 → [owner: start closed test with this build]
→ P2.0 → P2.1 → P2.2 → P2.3 → P2.4 → P2.5 → P2.6 → P2.7
→ P3.1 → P3.2 → P5.1 → P5.2
→ P4.1 → P4.2 → P4.3 → P4.4   (cut line: may move to v1.1)
→ P6.1 → P6.2 → P6.3 → P6.4 → [owner: production release]
```

## Hand-off notes for each commit

At the end of each task, append a short entry to `docs/PROGRESS.md`:

```
## P2.3 — formula autocomplete  (commit abc1234)
Done: …   Not done / known issues: …   How to test: …
```

Claude reads this file and the commits to review and fix bugs, so be honest about what's
missing.
