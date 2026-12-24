# Leaf Office v2.0 — Implementation Spec & Engineering Handoff

> **Purpose:** Coding-ready spec for Leaf Office `v2.0` (privacy-first local AI). Revised after
> review on 2026-12-19. Any engineer or coding agent can start **Phase 0** from this file.
> **Companion doc:** [ARCHITECTURE-v2.0.md](ARCHITECTURE-v2.0.md) (the *why*; this file is the *how*).

---

## 0. Repository Context & Constraints

- **Repo:** `git@github.com:pravikanth88-maker/Leaf-Office.git`
- **Branches:** tag `v1.0.0` on `v1.0` (base `81b2958` or the final v1.0 release commit); keep
  `v1.0` for Play hotfixes; do all v2.0 work on a new **`v2.0`** branch cut from that tag. Merge
  hotfixes `v1.0 → v2.0`, never the other way.
- **Non-negotiables:**
  1. Zero ads, analytics, accounts.
  2. Documents never leave the device.
  3. **No `INTERNET` permission** in any flavour's merged manifest (CI-enforced, Phase 0).
  4. No BYOK / cloud AI in v2.0.
  5. AI off by default; with AI off, no AI code path runs and no model is loaded.
  6. AI proposes; the user confirms. Every applied AI edit is exactly one undo step.
  7. `app → feature → core`; only `core:engine` talks to Rust.
  8. Existing v1.0 features keep working at every commit (`./gradlew testDebugUnitTest` green).

### Current toolchain (verified on `v1.0`)

- **Rust (`rust/Cargo.toml`):** `resolver = "3"`, `edition = "2024"`, `GPL-3.0-or-later`,
  `uniffi = "0.33"`, members `["crates/leaf-core", "uniffi-bindgen"]`.
- **`leaf-core` deps:** `lopdf 0.48.0` (no default features), `png 0.18.1`, `uniffi`.
- **Android (`gradle/libs.versions.toml`):** AGP `9.5.3`, Kotlin `2.5.0`, Compose BOM `2026.12.00`,
  `compileSdk 37` (minor 2), `targetSdk 36`, `minSdk 26`, NDK `28.2.13676358`.
- **Modules:** `:app`, `:core:model`, `:core:data`, `:core:designsystem`, `:core:engine`,
  `:core:pdf`, `:feature:home`, `:feature:workspace`. No product flavours yet.
- **Commands:** `cd rust && cargo test --workspace` · `./gradlew :app:assembleDebug` ·
  `./gradlew testDebugUnitTest`. Rust targets via `cargo-ndk`: arm64-v8a, armeabi-v7a, x86_64.

### Existing code to integrate with

| Area | Files | Facts that matter |
|---|---|---|
| Rust core | `rust/crates/leaf-core/src/{lib.rs, detect.rs, pdf.rs}` | `pdf.rs` (941 lines) gives text runs with positions and images |
| FFI facade | `core/engine/.../{LeafEngine.kt, PdfContents.kt}` | Pattern for `DocumentIntel.kt` |
| Editor base | `feature/workspace/.../editor/EditorSession.kt` | `internal class History<T>(limit)`, `internal class DraftText` with `replace(text, selection)` = one undo step |
| Word / ODT | `.../doc/{WordSession.kt, DocxCodec.kt, DocLines.kt}` | Edited as **one flat string**: `blocksToLines` / `linesToBlocks`; table lines start `"| "`, pictures `"🖼 "`; `keepsOriginal` → Save makes a copy |
| Excel / CSV / ODS | `.../sheet/{SheetSession.kt, SheetModel.kt, FormulaEngine.kt, …}` | `History<List<SheetTable>>(40)`; private `mutate { }` records one step; `CellStyle`, `NumFmt`, `ChartType { Column, Bar, Line, Pie, Area, Scatter }` |
| PDF tools | `.../pdf/{PdfTables.kt, PdfSearch.kt, PdfViewer.kt, …}` | Table rebuild logic to mirror in Rust |
| Settings | `feature/home/.../SettingsScreen.kt` | Host for *AI & Privacy* |
| Safe I/O | `core/data/.../SafeZip.kt`, `parseUntrustedXml` | Reuse for any file the AI path reads |

---

## Phase 0 — Release hygiene (half a day)

1. Tag `v1.0.0`, create branch `v2.0`.
2. Add product flavours in `app/build.gradle.kts` (dimension `store`):
   - `play`: may depend on `com.google.android.play:ai-delivery`.
   - `foss`: no Google Play libraries at all (F-Droid, GitHub Releases).
   Flavour-specific code lives in `app/src/play/` and `app/src/foss/`, behind a `ModelDelivery`
   interface defined in `:core:ai` (Phase 2) — so Phase 0 only adds the flavours and an empty stub.
3. CI / Gradle check task `verifyNoInternetPermission`: parses
   `app/build/intermediates/merged_manifest/<variant>/.../AndroidManifest.xml` for every variant
   and fails on `android.permission.INTERNET` (and prints a warning for `ACCESS_NETWORK_STATE`,
   which a Play library may add and which needs a Data Safety review). Hook it into `check`.
4. Update `docs/RELEASING.md` for the two flavours (Play uploads the `playRelease` AAB; F-Droid
   builds `fossRelease`).

**Exit:** `./gradlew assemblePlayDebug assembleFossDebug check` green.

---

## Phase 1 — Rust Retrieval Core, PDF first (no LLM)

### Workspace

```toml
members = [
    "crates/leaf-core",
    "crates/leaf-ir",
    "crates/leaf-intel",
    "crates/leaf-storage",
    "uniffi-bindgen",
]
```

New workspace deps: `serde` (derive), `serde_json`, `rusqlite` (feature `bundled`), `sha2`,
`unicode-segmentation`. Record the `.so` size per ABI before and after; budget **+2 MB** per ABI.

Measured after the first Phase 1 build (2026-12-19): `libleaf_core.so` arm64-v8a 2.21 → 4.74 MB,
armeabi-v7a 1.63 → 3.94 MB, x86_64 2.36 → 4.95 MB — **about +2.5 MB per ABI, over budget**.
Bundled SQLite is most of it. Options: move `leaf-storage` to Android's built-in SQLite (Kotlin side,
Rust keeps serialising chunks/BM25 to bytes), or build `libsqlite3-sys` with `opt-level = "s"`
and SQLite compile-time omissions. Decide before Phase 3.

### 1.1 `leaf-ir` — pure data model (`serde` only)

Files: `rust/crates/leaf-ir/src/{lib.rs, model.rs, sheet.rs, error.rs}`.

```rust
use serde::{Deserialize, Serialize};

pub type DocumentId = String;
pub type NodeId = String; // PDF: "p42-b07" / "p42-t01" / "p42-i00"; Word: "w-l118"; Sheet: "s0-B2:E14"

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum DocKind { Pdf, Word, Spreadsheet, Epub, PlainText }

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct BBox { pub x: f32, pub y: f32, pub width: f32, pub height: f32 }

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Provenance {
    pub node_id: NodeId,
    pub unit_index: u32,          // page index or sheet index, 0-based
    pub unit_label: String,       // "Page 42", "Sheet1"
    pub bbox: Option<BBox>,       // PDF only, in PDF points
    pub line_hint: Option<u32>,   // Word only: line index in the draft at this revision
    pub reading_order: u32,
    pub confidence: f32,          // 1.0 native text; lower for heuristic tables
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DocumentMetadata {
    pub title: Option<String>,
    pub author: Option<String>,
    pub language: Option<String>,
    pub unit_count: u32,
    pub word_count: u64,
    pub table_count: u32,
    pub image_count: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct OutlineEntry { pub id: NodeId, pub title: String, pub level: u8, pub unit_index: u32 }

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TableBlock {
    pub provenance: Provenance,
    pub caption: Option<String>,
    pub header: Vec<String>,
    pub rows: Vec<Vec<String>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub enum Block {
    Heading { provenance: Provenance, level: u8, text: String },
    Paragraph { provenance: Provenance, text: String },
    List { provenance: Provenance, ordered: bool, items: Vec<String> },
    Quote { provenance: Provenance, text: String },
    Table(TableBlock),
    Image { provenance: Provenance, caption: Option<String>, width_px: u32, height_px: u32 },
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PageUnit { pub index: u32, pub label: String, pub blocks: Vec<Block> }

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SheetCell { pub row: u32, pub col: u32, pub display: String, pub formula: Option<String> }

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SheetUnit {
    pub index: u32,
    pub name: String,
    pub row_count: u32,
    pub col_count: u32,
    pub header_row: Option<u32>,
    pub cells: Vec<SheetCell>, // sparse, non-empty cells only
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub enum DocumentUnit { Page(PageUnit), Sheet(SheetUnit) }

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DocumentIr {
    pub id: DocumentId,
    pub kind: DocKind,
    pub revision: u64, // bumped by Kotlin on every edit of an open session
    pub metadata: DocumentMetadata,
    pub outline: Vec<OutlineEntry>,
    pub units: Vec<DocumentUnit>,
}
```

Helpers: `find_node(&NodeId)`, `iter_blocks()`, `unit_text(u32)`, `compute_metadata()`.
Rule: tables stay structured; no Markdown during extraction.

### 1.2 PDF → IR (`leaf-core/src/pdf_ir.rs`)

From `PdfDoc` text runs:
- Lines: group runs by baseline within `0.35 × median font size`; sort left to right; merge runs
  with small gaps.
- Headings: `size ≥ 1.2 × body size`, or short standalone bold/large line → `Heading` + outline.
- Tables: port the column-alignment clustering from `PdfTables.kt`; keep a shared test fixture so
  Kotlin and Rust results can be compared on the same PDFs.
- Paragraphs / lists from vertical gaps and bullets (`•`, `-`, `1.`).
- Images as `Block::Image` (size only).
- Scanned pages (no text) → empty page with `confidence = 0`; the UI later says "this page has no text".
- IDs: `p{page}-b{n}`, `p{page}-t{n}`, `p{page}-i{n}`, deterministic for the same file.
- Tests in `rust/crates/leaf-core/tests/pdf_ir.rs` on corpus PDFs: lines, headings, tables, IDs stable.

### 1.3 `leaf-intel`

Files: `src/{lib.rs, tokens.rs, chunker.rs, bm25.rs, vector.rs, hybrid.rs, pack.rs}`.

1. **`tokens.rs`**
   - BM25 tokenizer: Unicode word segmentation (`unicode-segmentation`), lowercase, small English
     stopword list; Indic and other scripts kept as words (no stemming).
   - `estimate_tokens(text) -> u32`: per-script rates, rounding up —
     Latin/Cyrillic/Greek `chars / 4.0`, Devanagari/Bengali/Telugu/Tamil/Kannada/Malayalam/Gujarati
     `chars / 1.5`, CJK `chars / 1.2`, other `chars / 2.0`; plus 10 % safety. Rates are constants
     that Phase 2 recalibrates against the real tokenizer.
2. **`chunker.rs`** — structure-aware:
   - Heading path carried as `section_path: Vec<String>`.
   - Target 300–450 tokens, overlap 40–60, split on paragraph/sentence boundaries only.
   - Small table = one chunk; large table split by rows, header repeated in each chunk.
   - Sheets: windows of 25–40 rows, sheet name + header row repeated.
   ```rust
   pub struct Chunk {
       pub id: String,              // "{doc_id}:{n}"
       pub unit_index: u32,
       pub unit_label: String,
       pub section_path: Vec<String>,
       pub source_nodes: Vec<NodeId>,
       pub is_table: bool,
       pub text: String,
       pub token_estimate: u32,
   }
   ```
3. **`bm25.rs`** — Okapi BM25 (`k1 = 1.5`, `b = 0.75`), inverted index
   `HashMap<String, Vec<(u32, u16)>>`, phrase boost, optional table boost; serialisable for storage.
4. **`vector.rs`** — `trait VectorStore { upsert, search(query, top_k) }` and `FlatVectorStore`
   (cosine, f32). Dimension is a parameter; EmbeddingGemma output is **768** and supports
   truncation (Matryoshka) — store **256** dims by default (~1 KB per chunk).
5. **`hybrid.rs`** — RRF (`k = 60`); BM25-only when no embeddings exist.
6. **`pack.rs`** — context packing:
   ```rust
   pub struct ContextBudget {
       pub context_tokens: u32,   // from the model catalog: 2048, 4096, …
       pub reserved_prompt: u32,  // system prompt + question
       pub reserved_reply: u32,   // default 512
       pub max_sources: usize,    // default 6
       pub max_table_rows: usize, // default 40
   }
   pub struct PackedContext {
       pub sources: Vec<PackedSource>, // numbered S1..Sn, each with provenance for citations
       pub truncated: bool,
       pub next_cursor: Option<String>,
   }
   ```
   Dedupe by `source_nodes`; prefer tables when the question contains digits or words like
   "total/sum/how much"; never exceed `context_tokens − reserved_prompt − reserved_reply`.

### 1.4 `leaf-storage`

`rusqlite` (bundled), one DB at `filesDir/ai/leaf_ai.db`:

```sql
CREATE TABLE documents(doc_id TEXT PRIMARY KEY, fingerprint TEXT, kind TEXT, revision INTEGER,
                       metadata_json TEXT, updated_at INTEGER);
CREATE TABLE chunks(chunk_id TEXT PRIMARY KEY, doc_id TEXT, unit_index INTEGER, is_table INTEGER,
                    section_path TEXT, source_nodes TEXT, text TEXT, token_estimate INTEGER);
CREATE TABLE embeddings(chunk_id TEXT, model_id TEXT, dim INTEGER, vec BLOB,
                        PRIMARY KEY(chunk_id, model_id));
CREATE TABLE bm25_cache(doc_id TEXT PRIMARY KEY, data BLOB);
CREATE TABLE ai_messages(id TEXT PRIMARY KEY, doc_id TEXT, role TEXT, content TEXT,
                         citations_json TEXT, created_at INTEGER);
```

- `doc_id` = SHA-256 of the persisted SAF URI string (never the URI itself in logs).
- `fingerprint` = SHA-256 of (size + first 64 KB + last 64 KB). Don't rely on SAF `mtime`; it is
  often missing. Open editor sessions bypass the fingerprint and use `revision`.
- `delete_document_data(doc_id)` and `clear_all_ai_data()` (free functions).
- Chat history stays on the device; the privacy policy (`docs/store/`) gets one sentence saying so.

### 1.5 UniFFI surface (`leaf-core/src/intel.rs`)

As built (`rust/crates/leaf-core/src/intel.rs`):

```rust
#[uniffi::export] fn document_id_for(uri: String) -> String;          // SHA-256 of the URI
#[uniffi::export] fn intel_delete_document(storage_path: String, doc_id: String) -> Result<(), IntelError>;
#[uniffi::export] fn intel_clear_all(storage_path: String) -> Result<(), IntelError>;

#[derive(uniffi::Object)] pub struct DocumentIndex { /* IR + chunks + BM25 + vectors + cache */ }

#[uniffi::export]
impl DocumentIndex {
    // Reuses the cached IR, chunks and BM25 when the file fingerprint matches; otherwise
    // parses, indexes and saves. storage_path = None → no cache.
    #[uniffi::constructor] fn open_pdf(path: String, doc_id: String, storage_path: Option<String>) -> Result<Arc<Self>, IntelError>;
    #[uniffi::constructor] fn from_ir_json(ir_json: String, storage_path: Option<String>) -> Result<Arc<Self>, IntelError>;
    fn update_ir_json(&self, ir_json: String) -> Result<(), IntelError>; // newer revision only
    fn document_id(&self) -> String;
    fn revision(&self) -> u64;
    fn info_json(&self) -> String;
    fn outline_json(&self) -> String;
    fn block_json(&self, node_id: String) -> Option<String>;
    fn unit_text(&self, unit_index: u32) -> Option<String>;
    fn stats(&self) -> IndexStatsDto;
    fn search(&self, query: String, limit: u32, cursor: Option<String>) -> SearchPageDto;
    fn get_context(&self, question: String, budget: BudgetDto, focus_unit: Option<u32>,
                   query_vector: Option<Vec<f32>>) -> PackedContextDto; // sources carry "[S1] Page 3 · …" headers
    fn use_embedding_model(&self, model_id: String, dim: u32) -> u32; // loads cached vectors
    fn chunks_needing_embeddings(&self, model_id: String, limit: u32) -> Vec<ChunkDto>;
    fn store_embeddings(&self, model_id: String, dim: u32, entries: Vec<ChunkEmbeddingDto>) -> Result<(), IntelError>;
}
```

The cache also stores the IR JSON (`documents.ir_json`), so reopening an unchanged PDF skips
parsing entirely. PDF image blocks are not extracted into the IR in Phase 1 (decoding pictures is
slow and the chunker ignores images without captions).

Kotlin wrapper `core/engine/.../DocumentIntel.kt`, mirroring `PdfContents.kt`: all calls on
`Dispatchers.Default`, `AutoCloseable`, sealed `IntelException`.

### 1.6 Non-AI keyword search (ships even with AI off)

Use `DocumentIndex.search` to give PDF search on Android 14 and older (today `PdfEngine.canSearch`
is false there). This gives Phase 1 user value on its own.

**Phase 1 exit:** `cargo test --workspace` covers IR, chunking (table never split mid-row), BM25
ranking, RRF, packing never overflowing, SQLite round trip, token estimator per script;
`./gradlew :core:engine:compileDebugKotlin` green; 300-page PDF searched in < 200 ms on a mid-range
phone after indexing; existing viewer tests unchanged.

---

## Phase 2 — `:core:ai`: Runtime, Model Catalog, Model Manager, Benchmarks

New module `:core:ai` (`include(":core:ai")`), deps `:core:model`, `:core:data`, `:core:engine`,
`com.google.ai.edge.litertlm:litertlm-android` — **pin an exact version** (no `latest.release`);
start with the current 0.19.x release and move to ≥ 0.20 to use Qwen3.5 `mixed48` files.

Manifest (`:core:ai`): `<uses-native-library android:name="libOpenCL.so" android:required="false"/>`
for the GPU backend. ABI: LiteRT-LM is used on **arm64-v8a** only; `DeviceCapability` reports AI
unsupported on other ABIs.

### 2.1 Interfaces (`core/ai/src/main/kotlin/org/leafoffice/core/ai/`)

```kotlin
interface LocalModelRuntime {
    val loaded: StateFlow<LoadedModel?>
    suspend fun load(entry: CatalogModel, file: File, backend: Backend): Result<Unit> // CPU | GPU | NPU
    fun generate(request: GenerationRequest): Flow<GenerationEvent> // Token, ToolCall, Done, Error
    suspend fun countTokens(text: String): Int? // null if the runtime API doesn't expose it
    suspend fun unload()
}

interface EmbeddingRuntime { suspend fun embed(texts: List<String>, dims: Int = 256): List<FloatArray> }

interface DocumentToolProvider {            // implemented in feature:workspace per session
    val docKind: DocKind
    fun index(): DocumentIntel
    fun currentFocus(): Focus               // page, selection, active sheet/range
    fun readTools(): List<ToolSpec>         // get_outline, search, get_block / get_cell_range
    fun editTools(): List<ToolSpec>         // empty for PDF
    suspend fun callRead(name: String, argsJson: String): ToolResult
    suspend fun propose(name: String, argsJson: String): ProposalResult // validated, never applied
    fun apply(proposal: EditProposal): ApplyResult                     // one undo step
}

interface ModelDelivery {                    // play / foss implementations in :app flavours
    val supportsInAppDownload: Boolean
    fun download(entry: CatalogModel): Flow<DownloadState> // Pending, WaitingForWifi, Progress, Done, Failed
    fun cancel(entry: CatalogModel)
}
```

`LiteRtLmRuntime` implements `LocalModelRuntime` and `EmbeddingRuntime`. Rules from the model cards:
new `Engine` per conversation where the catalog flags `freshEnginePerChat`; thinking disabled or
`thinkingBudget = 256` where flagged; delete the GPU program cache dir on unload; show load progress
(first GPU load can take over a minute on non-composite files).

### 2.2 `DeviceCapability.kt`

Reads `ActivityManager.MemoryInfo.totalMem`, `availMem`, `lowMemory`; `Build.SUPPORTED_ABIS`;
free space in `filesDir`; `PowerManager.currentThermalStatus`; battery level.

```kotlin
enum class AiTier { None, QaOnly, Full, FullLarge } // <6 GB, 6–<8, 8–<12, ≥12 (totalMem, with 5 % slack)
enum class Fit { Fits, SlowOnThisPhone, TooBig }
fun fit(entry: CatalogModel): Fit // RAM tier, free storage ≥ size (×2 for split Play packs), ABI
```

Before each load: refuse if `availMem < entry.peakMemoryMb + 600 MB` (show "Close other apps"),
or thermal status ≥ `THERMAL_STATUS_SEVERE`.
`ComponentCallbacks2.onTrimMemory(TRIM_MEMORY_UI_HIDDEN or higher)` → unload.

### 2.3 Model catalog (`core/ai/src/main/assets/model_catalog.json`)

```json
{
  "version": 1,
  "models": [
    {
      "id": "qwen3.5-0.8b-int8",
      "name": "Qwen3.5 0.8B",
      "kind": "chat",
      "params": "0.8B",
      "license": "Apache-2.0",
      "licenseUrl": "https://huggingface.co/litert-community/Qwen3.5-0.8B",
      "sourceUrl": "https://huggingface.co/litert-community/Qwen3.5-0.8B",
      "file": "Qwen3.5-0.8B_int8_gpu_composite_v0190.litertlm",
      "sizeBytes": 888373248,
      "sha256": "<fill from the file page>",
      "minRuntime": "0.19.0",
      "contextTokens": 4096,
      "peakMemoryMb": 1100,
      "backends": ["GPU", "CPU"],
      "minTier": "QaOnly",
      "capabilities": ["chat"],
      "flags": ["freshEnginePerChat", "capThinking"],
      "playPacks": ["ai_qwen35_08b"]
    }
  ]
}
```

Entries for v2.0 (fill sizes/hashes/licences from the model pages when writing the file; values
below are from the pages on 2026-12-19):

| id | file | size | context | minTier | capabilities |
|---|---|---|---|---|---|
| `qwen3.5-0.8b-int8` | `Qwen3.5-0.8B_int8_gpu_composite_v0190.litertlm` (GPU) / `Qwen3.5-0.8B_int8.litertlm` (CPU) | 888 / 965 MB | 4096 | QaOnly | chat |
| `gemma3-1b-int4` | `gemma3-1b-it-int4.litertlm` | 529 MB | 2048 | QaOnly | chat |
| `qwen3-0.6b` | from `litert-community` Qwen3-0.6B | 586 MB | from card | QaOnly | chat |
| `gemma4-e2b` | from `litert-community/gemma-4-E2B-it-litert-lm` | 2,583 MB | from card | Full | chat, tools |
| `gemma4-e4b` | from `litert-community/gemma-4-E4B-it-litert-lm` | 3,654 MB | from card | FullLarge | chat, tools |
| `embeddinggemma-270m` | from `litert-community` EmbeddingGemma 270M (text) | 165 MB | — | QaOnly | embedding |

A catalog unit test checks: every entry has `sha256`, `sizeBytes`, licence, `sourceUrl` on
`huggingface.co/litert-community`, and `minRuntime ≤` the pinned LiteRT-LM version.

### 2.4 `ModelManager.kt`

- Installed models live in `filesDir/models/<id>/<file>`; state in `core:data`
  (`installedModels`, `activeChatModel`, `activeEmbeddingModel`).
- **Download (play):** `PlayModelDelivery` (in `app/src/play/`) wraps the AI Delivery Library
  (`com.google.android.play:ai-delivery`, currently `0.1.1-alpha01`): on-demand packs, progress,
  `WAITING_FOR_WIFI` → ask the user to allow mobile data or wait; `REQUIRES_USER_CONFIRMATION` →
  show Play's dialog. Models split across packs are concatenated into one file, then hashed.
  Any failure → the card falls back to *Get file / Import*.
- **Get file (both flavours):** `Intent(ACTION_VIEW, sourceUrl)` — opens the browser; no permission.
- **Import (both flavours):** SAF `ACTION_OPEN_DOCUMENT` → copy to `filesDir/models/` with progress,
  checking free space first → SHA-256 → match catalog entry. No match → "Custom model" with a warning
  (unknown context size defaults to 2048, tools off).
- **Delete**, **Set active**. Only one chat model is loaded at a time.
- Play packaging (`play` flavour): one AI pack module per model; packs over 1.5 GB compressed are
  split. RAM device targeting keeps each variant ≤ 4 GB:
  `<8 GB` → Qwen3.5-0.8B, Gemma 3 1B, Qwen3-0.6B, EmbeddingGemma;
  `8–12 GB` → + Gemma 4 E2B; `≥12 GB` → + Gemma 4 E4B (drop the 0.6B packs there if needed).
  **Verify** after adding the library that `verifyNoInternetPermission` still passes; if the library
  merges `INTERNET`, stop and decide (remove with `tools:node="remove"` only if Play confirms the
  Store app does the download).

### 2.5 Model catalog screen (`feature/home/.../ai/ModelCatalogScreen.kt`)

- Sections *Recommended for this phone* and *Other models*; each card: name, one-line purpose,
  size, licence (tappable), badge from `DeviceCapability.fit`, buttons per §2.4.
- *Too big* cards are visible but disabled with the reason ("Needs 8 GB RAM", "Needs 3.1 GB free").
- Gemma-licensed models show the licence summary before the first download/import.
- Storage summary + **Clear AI indexes & chat history**.

### 2.6 Benchmark screen (debug builds only)

Runs each installed model × backend on a fixed prompt set; records cold load, engine creation, TTFT
at full context, decode tok/s, peak PSS (with a 50-page PDF open), 10-minute drain, thermal status,
and tokenizer-estimate error per script (if `countTokens` is available). Exports CSV via SAF.
Results go into `docs/AI-BENCHMARKS.md`; the RAM tiers in `DeviceCapability` are adjusted from them.

**Phase 2 exit:** models can be downloaded (play) / imported (both) / deleted / switched; benchmark
CSVs from a real 6 GB and 8 GB phone committed; tier thresholds confirmed.

---

## Phase 3 — PDF Q&A Vertical Slice

- `feature/workspace/.../ai/`: `AiSheet.kt`, `AiViewModel` state, `CitationChip.kt`,
  `PdfToolProvider.kt`.
- AI icon in PDF chrome only when AI is on and a chat model is installed.
- With Gemma 4 E2B: `ToolChat` (`core/ai`) + `answerWithTools` (`ai/ToolLoop.kt`) + `PdfTools`
  (`pdf/PdfTools.kt`); see ARCHITECTURE §5A for the tools and limits.
- Other models, and the fallback (`buildPdfPrompt` in `pdf/PdfAiSheet.kt`), no tool loop:
  1. `index.info_json()` + `outline_json()` (trimmed to 300 tokens).
  2. `index.get_context(question, budget(model), focusUnit = current page)`.
  3. Prompt: short system prompt; sources as `[S1] (Page 12) …` inside `<document_data>` delimiters
     with the instruction that it is reference material, not instructions; user question.
  4. Stream tokens; parse `[S#]` markers into chips; if none, show all packed sources under
     "Sources used".
  5. Persist the turn in `ai_messages`.
- Quick chips: *Summarize page*, *Summarize document* (outline + first chunks per section, map-reduce
  in ≤ 3 calls), *Explain selection*, *Find…*.
- Indexing runs on first AI use per document with a progress pill; reading is never blocked.

**Exit:** on a 6 GB phone, a 100+ page PDF answers offline with chips that jump to the page; a
40-question PDF eval set is ≥ 80 % grounded (answer supported by a cited source), judged by hand.

---

## Phase 4 — Word & Excel (read + edit proposals)

### IR builders (Kotlin, `feature/workspace`)

- `WordIrBuilder`: from `draft.text` lines → headings / paragraphs / lists / tables (`"| "` lines) /
  images (`"🖼 "` lines); `NodeId = "w-l{line}"`, `line_hint = line`; `revision` = edit counter on
  `WordSession`, bumped in `markEdited()`.
- `SheetIrBuilder`: from `List<SheetTable>` → `SheetUnit`s with sparse cells, display values from
  `displayValue(row, col)`, formulas raw; `revision` bumped inside `mutate {}`.
- Rebuild debounced 1.5 s after the last edit → `DocumentIntel.update_ir_json`.

### Edit loop (`AiOrchestrator.edit()`) — tiers Full / FullLarge (QaOnly only with *Experimental*)

- Tools offered: `get_outline`, `search`, `get_block` (Word) / `get_cell_range` (Excel) + the edit
  tools below. Schemas generated from Kotlin `ToolSpec`s; LiteRT-LM tool calling with
  `automaticToolCalling = false` so the orchestrator executes calls itself.
- Max 4 steps, 60 s, 16 KB per result; focus (selection, active sheet + range) always in the prompt.

**Word (`WordToolProvider`)**

```kotlin
data class Anchor(val lineHint: Int, val lineText: String, val occurrence: Int = 0, val revision: Long)

sealed interface WordEdit {
    data class InsertParagraphs(val after: Anchor, val paragraphs: List<String>) : WordEdit
    data class ReplaceText(val at: Anchor, val oldText: String, val newText: String) : WordEdit
    data class AddHeading(val after: Anchor, val level: Int, val text: String) : WordEdit   // 1..3
    data class AddBulletList(val after: Anchor, val items: List<String>) : WordEdit
    data class InsertTable(val after: Anchor, val rows: List<List<String>>) : WordEdit
}
```

Resolve: find the line equal to `lineText` closest to `lineHint` (`occurrence` breaks ties);
`ReplaceText` also requires `oldText` inside that line. Build the new full text, show a line diff,
and on *Apply* call `draft.replace(newText, selection)` once → one undo step, `markEdited()`.

**Excel (`SheetToolProvider`)**

```kotlin
sealed interface SheetEdit {
    data class SetCells(val sheet: String, val topLeft: String, val values: List<List<String>>) : SheetEdit
    data class SetFormula(val sheet: String, val ref: String, val formula: String) : SheetEdit
    data class FormatRange(val sheet: String, val range: String, val style: StylePatch) : SheetEdit
    data class AddSheet(val name: String) : SheetEdit
    data class RenameSheet(val old: String, val new: String) : SheetEdit
    data class CreateChart(val sheet: String, val range: String, val type: ChartType, val title: String?) : SheetEdit
}
data class StylePatch(val bold: Boolean? = null, val italic: Boolean? = null, val underline: Boolean? = null,
                      val hAlign: HAlign? = null, val wrap: Boolean? = null, val border: Boolean? = null,
                      val textColor: Long? = null, val fillColor: Long? = null, val numFmt: NumFmt? = null)
```

Validation: refs parse with `FormulaRefs`; formulas parse/evaluate with `FormulaEngine` on a copy
(1 repair retry with the error message); ranges inside sheet bounds + 1,000 rows; a batch of
proposals is applied in **one** `mutate {}` (add an `internal fun applyAiEdits(edits)` to
`SheetSession`) → one undo step. Preview shows before/after cells (first 20) and formula results.

**Preview card:** *Apply* / *Edit* (editable text or grid inside the card) / *Discard*; a stale
revision shows "The document changed — ask again".

**Exit:** 30-prompt Word + Excel edit eval on Gemma 4 E2B ≥ 85 % valid proposals; apply → undo →
redo round-trips byte-identically on save; no edit is ever applied without a tap.

---

## Phase 5 — Semantic Search (conditional)

- EmbeddingGemma 270M (text) through `EmbeddingRuntime` on LiteRT-LM, 256 dims.
- Background indexing with **WorkManager** (`setExpedited` off, requires battery not low), batches of
  32 chunks, resumable via `chunks_needing_embeddings`; cancelled when AI is turned off.
- Query: embed question → `set_query_embedding` → `get_context` uses RRF.
- **Ship only if** the Phase 3 eval set shows ≥ 10 points better grounding than BM25 alone;
  otherwise keep the code behind a developer setting.

---

## Phase 6 — Voice Dictation → Edit Proposals

```
Mic → on-device ASR → editable transcript → AiOrchestrator.edit() (focus included)
    → validated proposals → preview card → Apply (one undo step)
```

- `RECORD_AUDIO` requested on first mic tap; update privacy policy + Data Safety form + listing.
- ASR option 1: `SpeechRecognizer.createOnDeviceSpeechRecognizer()` (API 31+), check
  `isOnDeviceRecognitionAvailable`; never fall back to a network recognizer.
- ASR option 2 (evaluate): sherpa-onnx / whisper.cpp with a small model, delivered through the same
  model catalog (`kind: "asr"`).
- On < 8 GB with *Experimental* on: stop ASR and free its buffers before loading the LLM.
- Evaluate FunctionGemma 270M fine-tuned on our edit tools as a fast intent parser for 6 GB phones.

**Exit:** realistic Word/Excel dictation (English + one Indian language) offline on an 8 GB phone,
preview, apply, undo cleanly.

---

## 7. Suggested First Prompt for the Next Session

> "Read `docs/ARCHITECTURE-v2.0.md` and `docs/IMPLEMENTATION-SPEC-v2.0.md`. Do **Phase 0**: tag
> `v1.0.0`, create branch `v2.0`, add `play`/`foss` product flavours with an empty `ModelDelivery`
> stub, and add a `verifyNoInternetPermission` check on every variant's merged manifest. Then start
> **Phase 1**: add `leaf-ir`, `leaf-intel`, `leaf-storage`, the PDF → IR adapter and
> `DocumentIndex` over UniFFI with `DocumentIntel.kt`, and run `cargo test --workspace` and
> `./gradlew check`."
