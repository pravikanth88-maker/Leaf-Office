# Leaf Office architecture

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
