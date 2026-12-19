# Leaf Office architecture

> **Next version:** For the `v2.0` privacy-first local AI (Rust Document IR and search, on-device model catalog, cited Q&A, Word/Excel edit proposals, voice editing) blueprint, see [ARCHITECTURE-v2.0.md](ARCHITECTURE-v2.0.md).

## Goals

- Read and edit PDF, Word (.docx) and Excel (.xlsx/.csv) files on Android phones and tablets.
- Zero ads, tracking or accounts. No `INTERNET` permission.
- 120 Hz, jank-free interaction; small APK; fast cold start.
- Engines reusable for a future desktop app.

## Layers

```
┌───────────────────────────────────────────────────────────────┐
│ app/                 shell: navigation, adaptive scaffold      │
├───────────────────────────────────────────────────────────────┤
│ feature/*            home, pdf, docs, sheets, tools, settings │
├───────────────────────────────────────────────────────────────┤
│ core/designsystem    tokens, theme, motion, components         │
│ core/engine          Kotlin facade over the Rust core          │
│ core/data, storage   recents (Room), settings, SAF file access │
├───────────────────────────────────────────────────────────────┤
│ rust/crates/*        leaf-core (UniFFI surface), engines       │
└───────────────────────────────────────────────────────────────┘
```

Dependency rule: `app → feature → core`. Features never depend on each other. Only
`core/engine` talks to Rust; everything above it sees plain Kotlin types.

## UI conventions

- Jetpack Compose + Material 3, dynamic color with a Leaf brand fallback.
- One `UiState` per screen, exposed as `StateFlow` from a `ViewModel`; UI sends events, never mutates.
- Adaptive layouts use window size classes: compact = single pane, medium/expanded = list-detail.
- Only components from `core/designsystem` are used in features; no ad-hoc colors, sizes or motion.

## Motion and performance rules

- All animation specs come from `LeafMotion` (springs, consistent durations).
- No work on the main thread beyond composition, layout and draw; engines run on `Dispatchers.Default`.
- Document pages render as tiles on background threads with an LRU cache; pinch-zoom scales the
  current bitmap on the GPU and re-renders sharp tiles when the gesture settles.
- Lazy layouts always use stable keys; read fast-changing state in draw/layout lambdas.
- Release builds: R8 full mode, baseline profiles, per-ABI splits.
- Measured with Macrobenchmark (startup, frame timing) in CI.

## Workspace and window motion

The app is two layers: the home screen, and the document workspace drawn over it
(`feature/workspace`). Open documents are tabs; the workspace itself behaves like a desktop window.

| Action | What happens | How |
|---|---|---|
| Open | The window grows out of the tapped file (or scales up from the centre) | Spring-driven `graphicsLayer` transform from the origin rect |
| Minimize | The window shrinks into a dock on the home screen; documents stay open | Same transform, reversed, into the dock's bounds |
| Restore | Tap a document in the dock; the window grows back out of it | |
| Maximize | Focus mode: tabs, ribbon, status bar and system bars slide away | `AnimatedVisibility` + `WindowInsetsControllerCompat` |
| Close (last tab) | The whole window burns away from the close button, revealing home | AGSL shader (`burnAway`), GPU only |
| Close (one of many) | Only that tab burns, revealing the next tab underneath | Same shader on the document area |
| Switch tab | The new tab slides over the old one like a dealt card | `AnimatedContent` with direction from tab order |

Back gesture: leaves focus mode first, then minimizes. A back swipe never loses a document.
All motion is skipped when the system "remove animations" setting is on.

Phones show a title bar with window controls, chip tabs, and a bottom toolbar (ribbon tabs +
icon commands). Tablets (≥ 840 dp) show the full suite: title bar with Office-style tabs, a ribbon
with labelled command groups per file type, the document, and a status bar with zoom.

## PDF viewer

- `core:pdf` defines `PdfEngine` / `PdfDocument`. Today's implementation, `PlatformPdfEngine`,
  wraps Android's `PdfRenderer` (PDFium inside): nothing bundled, no download. Our own Rust engine
  will implement the same interface (see the roadmap).
- `OpenDocuments` (a ViewModel) owns each tab's open file, so switching tabs, minimizing or
  rotating never reopens it; closing a tab closes the file. Rendered pages share one LRU memory
  budget (a fifth of the heap).
- `PdfLayout` is pure arithmetic for where every page sits at a zoom level (unit-tested). Zoom is
  applied to layout, and the scroll is corrected in the same frame so the point under the
  fingers stays put.
- Pages render off the main thread at their on-screen width, in 128 px steps. While pinching, the
  old bitmap is stretched on the GPU; a sharp one replaces it 140 ms after the fingers settle.
  One page is capped at 6 MP; beyond that we upscale until tiled rendering lands.

- Search uses the platform text API (Android 15+, SDK extension S-13). `PdfEngine.canSearch`
  says whether it is available; the search bar explains when it isn't. Hits are drawn over the
  page with a multiply blend, so the ink stays readable through the marker.

## Saved settings (`core:data`)

`LeafData` keeps the recent-files list (30 entries), the theme choice and night mode in one
private SharedPreferences file, exposed as StateFlows. Nothing leaves the device. File access
across restarts comes from the persistable URI grant taken when a file is opened from the picker.

## Engines (Rust)

| Crate | Purpose | Status |
|---|---|---|
| `leaf-core` | UniFFI surface exposed to Kotlin; format detection | v0.1 |
| `leaf-pdf` | PDF parse/render/edit. Starts behind a `PdfEngine` interface backed by PDFium; our own renderer is built alongside and swapped in when it matches PDFium on the test corpus | planned |
| `leaf-ooxml` | Shared zip + XML package handling | planned |
| `leaf-xlsx`, `leaf-formula` | Spreadsheet model, reader/writer, formula engine | planned |
| `leaf-docx` | Document model, layout, reader/writer | planned |

Bindings: [UniFFI](https://mozilla.github.io/uniffi-rs/) generates Kotlin from the Rust API.
The Gradle build runs `cargo ndk` for `arm64-v8a`, `armeabi-v7a`, `x86_64` and copies the
libraries into `jniLibs`. NDK r28+ is used so native libraries are 16 KB page aligned.

## Files and permissions

- Files are opened and saved through the Storage Access Framework. No broad storage permission.
- No `INTERNET` permission. Any future optional feature that needs the network must be a separate
  build flavor.

## Testing

- Rust engines: `cargo test` against a corpus of real-world sample files.
- Kotlin: unit tests for ViewModels; screenshot tests for phone/tablet, light/dark, large font.
- Performance: Macrobenchmark startup and scroll tests.
