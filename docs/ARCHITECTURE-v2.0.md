# Leaf Office v2.0 Architecture — Privacy-First Local AI Document Suite

> **Status:** Design blueprint, revised after review (2026-12-19). Target release `v2.0`.
> Builds on [ARCHITECTURE.md](ARCHITECTURE.md) and the closed-testing `v1.0` codebase.
> Coding handoff: [IMPLEMENTATION-SPEC-v2.0.md](IMPLEMENTATION-SPEC-v2.0.md).

## 1. Vision & Non-Negotiable Principles

Leaf Office `v2.0` adds an optional, fully local AI assistant to the PDF, Word (`.docx`/`.odt`) and
Excel (`.xlsx`/`.csv`/`.ods`) workspaces.

1. **Zero ads, zero tracking, zero accounts.**
2. **Documents never leave the device.** Parsing, indexing, embeddings, speech recognition,
   generation and editing all run locally.
3. **No BYOK / cloud AI in v2.0.** Runtime interfaces stay pluggable so an optional cloud backend can
   be added later as a separate build flavour.
4. **AI is opt-in and off by default.** With AI off, the app is as small and fast as `v1.0`.
5. **AI proposes; the user confirms.** Every AI edit to a Word document or spreadsheet is shown as a
   preview card and applied as **one** undo step (`DraftText.replace` / `History<List<SheetTable>>`).
6. **The user chooses the model.** Leaf Office shows a catalog of tested models with size, licence
   and a fit badge for *this* phone; the user picks what to download, can keep several, and can
   delete any of them.

### What changed in this revision

| Before | Now | Why |
|---|---|---|
| Rust rewrite of Word/Excel/formula engines (old Phase 4) in v2.0 | **Moved to a later release** | No AI feature needs it; it rewrites ~8k lines of tested Kotlin |
| Rust `leaf-tools` crate owns all tools, Word/Excel fed in as a JSON IR snapshot | Tools live in **Kotlin**, next to the live editor sessions; Rust keeps IR, chunking, search and storage | A JSON snapshot is stale after the first keystroke; formula validation is Kotlin anyway |
| Generic 5-step tool loop for everything | **Gemma 4 E2B works through a small set of document tools; the 0.6–1B models get deterministic retrieval + one generation** | Tools run by our own engines are what sets Leaf apart from ordinary RAG, but a 4K context can't hold them and small models pick tools badly |
| Model-written citations | Citations come from the **retrieved chunks** (`[S1]`… mapped by the app) | Small models garble IDs |
| `chars / 3.8` token estimate | Per-script estimator, calibrated against the real tokenizer | Indic and CJK text produce far more tokens per character |
| Word proposals anchored by `node_id` | Anchored by **exact text + line hint + document revision** | Word is edited as one `DraftText`; line positions shift on every edit |
| `propose_format_block` for Word | Removed | The Word editor keeps text and headings only (`keepsOriginal`) |
| 4 GB+ AI tier | **6 GB minimum for Q&A, 8 GB for edits and voice** (see §6) | Measured memory figures, see §6 |
| Speculative model list | **Verified `.litertlm` catalog** (see §7) | Real files, sizes and licences |
| One build | **`play` and `foss` flavours** | Play AI-pack libraries are proprietary; F-Droid can't ship them |
| Work directly on `v1.0` | Tag `v1.0.0`, keep `v1.0` for hotfixes, build on **`v2.0`** branch | v1.0 is in closed testing |
| Big-bang phases | **Vertical slice first**: PDF Q&A end to end, measure, then widen | Earliest real feedback on speed and quality |

### The `INTERNET` permission & model delivery

`app/src/main/AndroidManifest.xml` has **no `INTERNET` permission**, and v2.0 keeps it that way.

| Route | Flavour | `INTERNET` in app? | How the user gets a model |
|---|---|---|---|
| **A. Play AI packs (on-demand)** | `play` | Must stay **No** — verified by a CI check on the merged manifest | Tap *Download* in the model catalog; Play downloads the pack |
| **B. Browser + import** | `foss` and `play` | **No** | Tap *Get file*: the model's page opens in the user's browser (`ACTION_VIEW`, needs no permission). The user downloads it, then taps *Import* (SAF). The app checks the SHA-256 against the catalog and recognises the model |
| **C. In-app direct download** | not in v2.0 | Yes | Only as a future, separate `net` flavour if ever needed |

Notes on route A (from the Play for On-device AI docs, Dec 2026):
- One AI pack ≤ **1.5 GB compressed**; any device-targeted app variant ≤ **4 GB** in total.
- On-demand delivery needs `com.google.android.play:ai-delivery` — currently **`0.1.1-alpha01`**.
  Treat it as a risk; route B is always available in the `play` build as a fallback.
- Downloads over 200 MB on mobile data need user consent (`WAITING_FOR_WIFI` state).
- Requires AGP ≥ 8.8 (AI packs) / 8.10 (device targeting) — we are on AGP 9.5.3.

---

## 2. Quick Definitions

- **AI Assistant UI Shell:** the Compose UI — AI button in the workspace chrome, bottom sheet with
  quick prompts, streamed answers with citation chips, edit preview cards, *Settings → AI & Privacy*,
  and the **Model catalog** screen.
- **Local runtime:** Google **LiteRT-LM** (Kotlin API `com.google.ai.edge.litertlm:litertlm-android`,
  marked *Stable*) loading `.litertlm` files on CPU, GPU or NPU. The same runtime also runs
  **EmbeddingGemma**, so v2.0 needs no second ML runtime for embeddings.

---

## 3. High-Level System Architecture

```mermaid
flowchart TD
    subgraph UI["feature/workspace + feature/home (Compose)"]
        Viewer["PDF / Word / Excel viewers & sessions"]
        Tools["Document tools per session\n(PdfTools, WordTools, SheetTools)"]
        AIShell["AI sheet: prompts, answers,\ncitation chips, edit preview cards"]
        Catalog["Settings → AI & Privacy\n+ Model catalog"]
    end

    subgraph CoreAI["core:ai (Kotlin)"]
        Orch["AiOrchestrator\n(Q&A pipeline, edit tool loop, safety)"]
        Runtime["LocalModelRuntime\n(LiteRT-LM)"]
        Embed["EmbeddingRuntime\n(EmbeddingGemma on LiteRT-LM)"]
        Models["ModelCatalog + ModelManager\n(Play packs / browser + SAF import)"]
        Device["DeviceCapability\n(RAM, ABI, storage, thermal)"]
    end

    subgraph Engine["core:engine (UniFFI facade)"]
        Intel["DocumentIntel.kt"]
    end

    subgraph Rust["rust/crates/*"]
        Core["leaf-core (UniFFI surface)"]
        IR["leaf-ir (Document IR + provenance)"]
        LI["leaf-intel (chunking, BM25,\nflat vectors, RRF, context packing)"]
        St["leaf-storage (SQLite: chunks,\nindexes, embeddings, chat)"]
    end

    Viewer --> Tools
    Tools --> AIShell
    AIShell --> Orch
    Catalog --> Models
    Models --> Device
    Orch --> Runtime
    Orch --> Embed
    Orch --> Tools
    Tools --> Intel
    Intel --> Core
    Core --> IR
    Core --> LI
    LI --> IR
    LI --> St
```

**Dependency rule (unchanged):** `app → feature → core`. Only `core:engine` talks to Rust.
`core:ai` defines the `DocumentToolProvider` interface; `feature:workspace` implements it for each
session type, because `WordSession`, `SheetSession`, `History<T>` and `DraftText` are `internal`
to that module and must stay there.

**Why this split:** Rust owns what is pure, heavy and reusable on desktop (IR, chunking, search,
storage). Kotlin owns what touches live editor state (tools, edit proposals, formula validation,
undo). The Rust Office-core migration can later move Word/Excel parsing into Rust without changing
the tool interface.

---

## 4. Rust Core (`rust/crates/*`) in v2.0

| Crate | Responsibility | v2.0 status |
|---|---|---|
| `leaf-core` | UniFFI facade; format detection; `pdf.rs` text runs and images | Existing; gains `intel.rs` |
| `leaf-ir` | Common Document IR with provenance | **New** |
| `leaf-intel` | Chunking, BM25, flat vector store, RRF fusion, context packing, token estimation | **New** |
| `leaf-storage` | SQLite (`rusqlite`, bundled) cache of chunks, indexes, embeddings, chat history | **New** — measure the size added per ABI |
| `leaf-pdf`, `leaf-ooxml`, `leaf-docx`, `leaf-xlsx`, `leaf-formula` | Own renderer + Office cores | **Later release** (see [ROADMAP.md](ROADMAP.md)) |

### Common Document IR (`leaf-ir`)

- **Envelope:** `Document { id, kind, revision, metadata, outline, units }`. `revision` increases on
  every edit of an open Word/Excel session so stale citations and proposals can be detected.
- **Provenance on every block:** `NodeId`, `unit_index`, `unit_label`, optional `bbox` (PDF points),
  `reading_order`, `confidence`.
- **Blocks:** `Heading`, `Paragraph`, `List`, `Quote`, `Table` (structured cells), `Image` (size,
  caption; never pixels).
- **Sheets:** `SheetUnit { name, header row, cells with display value + raw formula }`.
- **Sources of IR:** PDF is built in Rust from `pdf.rs` text runs. Word, Excel, EPUB and text are
  built in Kotlin from the live session and passed over FFI as compact JSON, **rebuilt (debounced)
  after edits** with a new `revision`.
- Tables are never flattened to Markdown during extraction.

---

## 5. Document Intelligence & AI Pipelines

### A. Q&A through document tools (Gemma 4 E2B; PDF now, Word and Excel next)

The model is not given the document. It gets a few tools, asks for one, the app's own engine runs it
exactly, and this repeats until it answers.

| PDF tool (`PdfTools`) | Gives the model |
|---|---|
| `search(query)` | The best passages, with synonyms, as numbered sources |
| `read_pages(first_page, last_page?)` | Full text of a page or a few pages |
| `read_table(page, table?)` | Rows plus exact count, sum, average, min and max per number column |
| `get_outline()` | Headings with page numbers |
| `read_overview()` | The start of every page |

- Used only when `ModelSpec.supportsTools` is true (Gemma 4 E2B) and the model loaded with at least
  4,096 tokens of context.
- The app runs every call (`automaticToolCalling = false`): at most 4 rounds and 3 calls per round.
  After a minute no new lookups start. A result may take half of the context that is left.
- Every passage gets a source number, so `[S#]` in the answer becomes a chip that jumps to it.
- Whole-document and whole-page summaries skip the loop: the engine already knows what to read.
- If the model looks nothing up, never answers, or fails, the app answers with §B instead.

### B. Q&A / summarise by retrieval (smaller models, and the fallback) — no tool loop

1. **Understand:** document info + outline (cheap, always included).
2. **Retrieve:** BM25 top 20 (hybrid with vectors when an embedding model is installed, RRF `k = 60`).
   Selection or current page/sheet is always included as context.
3. **Pack:** dedupe by source node, prefer tables for numeric questions, fit the model's context
   budget (prompt + sources + reply headroom).
4. **Generate once:** sources are numbered `[S1]…[Sn]`, wrapped as untrusted data.
5. **Cite:** the app maps `[S#]` back to page / section / `Sheet1!B2:D10` and shows chips that jump
   there. If the model cites nothing, the chips show every source that was packed ("Sources used").

### C. Edits (Word & Excel; 8 GB tier by default)

A bounded tool loop (max 4 steps) with a **small** tool set: 3 read tools + the edit tools for the
current file type. The model never mutates anything; it returns proposals, which are validated and
shown as preview cards.

| Word proposals (`WordTools`) | Excel proposals (`SheetTools`) |
|---|---|
| `insert_paragraphs(after_anchor, paragraphs)` | `set_cells(sheet, ref, values_2d)` |
| `replace_text(anchor, old_text, new_text)` | `set_formula(sheet, ref, formula)` — validated by `FormulaEngine`, 1 repair retry |
| `add_heading(after_anchor, level, text)` | `format_range(sheet, range, style)` — only `CellStyle` fields: bold, italic, underline, align, wrap, border, text/fill colour, number format |
| `add_bullet_list(after_anchor, items)` | `add_sheet(name)` / `rename_sheet(old, new)` |
| `insert_table(after_anchor, rows)` | `create_chart(sheet, range, type, title)` — `ChartType`: Column, Bar, Line, Pie, Area, Scatter |

**Word anchors:** `Anchor { line_hint, line_text, occurrence, revision }`. On apply the app finds the
line whose text equals `line_text` nearest to `line_hint`. Not found → the card says the document
changed and offers to ask again. AI edits to a document with `keepsOriginal = true` behave like any
other edit there: Save makes a copy.

**Excel anchors:** A1 references + `revision`. If the sheet changed since the proposal, the proposal
is re-validated before apply.

**Preview card actions:** *Apply* (one undo step), *Edit* (opens the proposed text/values in an
editable field inside the card, then *Apply*), *Discard*.

### D. Context budget

- Per model, from the catalog: `context_tokens` (e.g. **2048** for the Gemma 3 1B int4 build,
  **4096** for Qwen3.5-0.8B), reserved reply tokens, max sources (default 6), max table rows (40).
- Token counts: use the runtime's tokenizer count where the LiteRT-LM API exposes it; otherwise a
  per-script estimator (Latin ≈ chars/4, Indic ≈ chars/1.5, CJK ≈ chars/1.2) calibrated in Phase 2
  against the real tokenizer, always rounding up.
- Tool loop: max 4 rounds, no new lookups after 60 s, each result at most half of the context left.

### E. Security & prompt injection

- Tools resolve only against the currently open, user-opened document.
- No filesystem, shell or SQL access from the model; no write to disk except through *Apply* + Save.
- Document text is delimited as untrusted data. Delimiters are not a defence on their own; the real
  control is that the model has no side effects except proposals the user must confirm.

---

## 6. RAM Tiers — 6 GB or 8 GB?

**Answer: 6 GB is the floor for AI Q&A; 8 GB is the floor for edits and voice.** Below 6 GB, the
AI section explains why it isn't offered; the non-AI keyword search built in Phase 1 still works.

Why (figures from the LiteRT-LM overview and model cards, flagship phones, Dec 2026):

| Model (file) | File | Peak memory | Decode speed |
|---|---|---|---|
| Gemma 3 1B int4 (2K ctx) | 529 MB | ~1.0 GB CPU / ~1.2 GB GPU (S24 Ultra) | 55 tok/s CPU |
| Qwen3.5-0.8B int8 GPU composite | 888 MB | ~1.0 GB (S26) | 55 tok/s GPU |
| Qwen3-0.6B | 586 MB | not stated | 9 tok/s CPU, 21 GPU (Vivo X300 Pro) |
| Gemma 4 E2B | 2,583 MB | **1.7 GB CPU / 0.7 GB GPU** (S26 Ultra) | 47 CPU / 52 GPU |
| Gemma 4 E4B | 3,654 MB | **3.3 GB CPU / 0.7 GB GPU** (S26 Ultra) | 18 CPU / 22 GPU |

- A 6 GB phone typically leaves ~2–3 GB for the foreground app before the low-memory killer acts.
  A ~1 GB model + an open PDF's bitmap cache + UI fits; Gemma 4 E2B on CPU (1.7 GB) + ASR does not
  fit safely.
- Reliable structured tool calling (edits) needs Gemma 4 E2B-class models; 0.6–1B models are fine
  for grounded Q&A and summaries but unreliable at picking tools and writing cell references.
- These are **flagship** numbers. Mid-range SoCs are often 2–4× slower; Phase 2 measures real 6 GB
  and 8 GB phones before the tiers are locked.

| Total RAM | Offered | Recommended default | Also selectable | Edits / voice |
|---|---|---|---|---|
| < 6 GB | AI hidden; keyword search only | — | — | — |
| 6 – < 8 GB | Q&A, summaries, explain | Qwen3.5-0.8B or Gemma 3 1B | Qwen3-0.6B, EmbeddingGemma 270M | Off; "Experimental" toggle |
| 8 – < 12 GB | Everything | **Gemma 4 E2B** | all smaller models | On |
| ≥ 12 GB | Everything | Gemma 4 E2B | **Gemma 4 E4B** | On |

The catalog never blocks the user from choosing a model it marks *Fits*; models marked *Too big*
are shown but disabled, with the reason (RAM or free storage).

---

## 7. Model Catalog (verified `.litertlm` files, Dec 2026)

Shipped as a JSON asset in the app (`core/ai/src/main/assets/model_catalog.json`), versioned with
each release. Every entry carries: id, name, params, licence, file name, size, SHA-256, min
LiteRT-LM version, context tokens, min RAM tier, capabilities (`chat`, `tools`, `embedding`), Play
pack name (if any), and the source page URL (Hugging Face `litert-community`).

| Model | Use | `.litertlm` file to ship | Size | Context | Licence | Tier |
|---|---|---|---|---|---|---|
| **Qwen3.5-0.8B** | Chat | `Qwen3.5-0.8B_int8_gpu_composite_v0190.litertlm` (GPU) or `_int8.litertlm` (CPU) on LiteRT-LM 0.19.x; `_mixed48_h1024` (487 MB) once on ≥ 0.20 | 888 / 965 MB | 4096 | Apache-2.0 | 6 GB |
| **Gemma 3 1B IT** | Chat | `gemma3-1b-it-int4.litertlm` | 529 MB | 2048 | Gemma terms (gated on HF) | 6 GB |
| **Qwen3-0.6B** | Chat (smallest) | per model card | 586 MB | check card | Apache-2.0 | 6 GB |
| **Gemma 4 E2B IT** | Chat + tools (edits) | `gemma-4-E2B-it-litert-lm` repo | 2,583 MB | check card | check card | 8 GB |
| **Gemma 4 E4B IT** | Chat + tools, stronger | `gemma-4-E4B-it-litert-lm` repo | 3,654 MB | check card | check card | 12 GB |
| **EmbeddingGemma 270M (text)** | Embeddings | per model card | 165 MB | — | Gemma terms | 6 GB |

Evaluated but **not** in the v2.0 catalog:
- **Qwen2.5-1.5B** (1,598 MB): superseded by Qwen3.5-0.8B / Gemma 4 E2B.
- **Gemma 3n E2B/E4B** (2,965 / 4,235 MB): superseded by Gemma 4 E2B/E4B, which are smaller and faster.
- **phi-4-mini** (3,906 MB): 7–10 tok/s on an S24 Ultra; too slow.
- **FunctionGemma 270M** (289 MB, 154 tok/s): a tool-calling specialist that must be fine-tuned on
  our tool set. Candidate for a cheap edit-intent parser on 6 GB phones — evaluate in Phase 6.

Model-specific notes the runtime must honour (from the model cards):
- Qwen3.5: disable or cap "thinking" (budget ≤ 256) or short prompts can loop to max tokens; create a
  fresh `Engine` per conversation; the GPU program cache grows per engine creation — clear it.
- Non-composite GPU builds can take 70–120 s to initialise on first load; ship composite/CPU files
  and show load progress.
- GPU on Android needs `<uses-native-library android:name="libOpenCL.so" android:required="false"/>`.
- Gemma-licensed files: show the licence in the catalog and in *About*; redistribution through Play
  packs must pass on the Gemma terms. The F-Droid listing may flag non-free assets; `foss` never
  bundles them — the user fetches them.

All sizes, licences and hashes are re-checked against the model pages when the catalog JSON is
written (Phase 2). "check card" entries must be filled in then.

---

## 8. Model Catalog UX (*Settings → AI & Privacy → Models*)

- **List of catalog models**, grouped *Recommended for this phone* / *Other models*. Each card shows
  name, what it is good at, download size, licence, and a badge: **Fits**, **Slow on this phone**,
  or **Too big** (with the reason).
- **Actions per card:**
  - `play` build: **Download** (Play AI pack, progress + Wi-Fi wait state). If Play is unavailable
    (sideloaded, alpha library failure), the card falls back to **Get file**.
  - `foss` build (and fallback): **Get file** opens the model page in the browser; **Import file**
    opens the SAF picker. The imported file is copied to `filesDir/models/`, hashed, and matched to
    the catalog entry. Unknown files can be added as **Custom model** behind a warning.
  - **Use** (set as active chat model or embedding model), **Delete**.
- The user may install several models and switch between them; only one chat model is loaded at a
  time.
- Storage line: total space used by models + indexes, with **Clear AI indexes & chat history**.
- Play packs per device variant stay under the 4 GB variant limit by RAM targeting: the 6 GB variant
  offers the ~0.5–1 GB models + EmbeddingGemma; the ≥ 8 GB variant adds Gemma 4 E2B; ≥ 12 GB adds
  E4B. Models over 1.5 GB compressed are split across packs and joined into one file in
  `filesDir/models/` after download (needs temporary free space of ~2× the file — checked first).

---

## 9. Local Voice Dictation → Document Editing

| Step | Feasibility | Approach | Risks & mitigations |
|---|---|---|---|
| Speech → text | High | Android `SpeechRecognizer.createOnDeviceSpeechRecognizer()` (API 31+) first; bundled offline ASR (sherpa-onnx / whisper.cpp) evaluated in Phase 6 | Accents and domain words → always show an editable transcript |
| Intent → proposals | Medium on 1B, high on E2B | Edit tool loop (§5C), current selection and sheet name always included | Wrong refs → validation + 1 repair retry; checklist of small proposals for multi-step requests |
| Apply | High | Preview card → one undo step | Never auto-apply |
| Memory | Tight below 8 GB | Release ASR before loading the LLM | Voice is 8 GB tier by default |

Voice needs the **`RECORD_AUDIO`** permission (requested only when the mic is first tapped), which
also means a privacy-policy update and a store-listing change.

---

## 10. Android UI Integration

- One subtle AI icon in the PDF / Word / Excel workspace chrome (hidden when AI is off).
- AI bottom sheet: quick prompt chips per file type, mic button (8 GB tier), streamed answer with
  citation chips, preview cards, a "Loading model…" state with progress.
- *Settings → AI & Privacy*: master toggle (off), model catalog (§8), voice engine, clear data,
  privacy notice: *"All processing stays on this device."*

---

## 11. Phased v2.0 Roadmap (branch `v2.0`)

| Phase | Scope | Exit criteria |
|---|---|---|
| **0 — Release hygiene** | Tag `v1.0.0`; branch `v2.0`; add `play` / `foss` flavours; CI check that the merged manifest of every flavour has no `INTERNET` | Both flavours build; manifest check green |
| **1 — Rust retrieval core (PDF)** | `leaf-ir`, `leaf-intel` (chunker, BM25, budget), `leaf-storage`; PDF → IR; `DocumentIntel` over UniFFI; non-AI keyword search over the index | `cargo test` on a real PDF corpus; search answers in < 200 ms for a 300-page PDF |
| **2 — Runtime, catalog & benchmarks** | `:core:ai`: `LocalModelRuntime` (LiteRT-LM), `DeviceCapability`, `ModelCatalog`, `ModelManager` (Play packs + browser/SAF import), catalog screen; debug benchmark screen | Benchmark table filled on real 6 GB and 8 GB phones; RAM tiers confirmed or adjusted |
| **3 — PDF Q&A slice** | AI sheet, pipelines §5A and §5B, citation chips, chat history | 100+ page PDF: cited answers offline on a 6 GB phone; eval set ≥ 80 % grounded |
| **4 — Word & Excel** | Kotlin IR builders, `WordTools` / `SheetTools`, edit loop §5C, preview cards, undo | 30-prompt edit eval ≥ 85 % valid proposals on Gemma 4 E2B; apply/undo never loses data |
| **5 — Semantic search** | EmbeddingGemma 270M via LiteRT-LM, background indexing (WorkManager), hybrid RRF | Ships only if the eval shows a clear gain over BM25 |
| **6 — Voice** | On-device ASR, transcript bar, voice → edit proposals; FunctionGemma evaluation | Realistic Word/Excel dictation offline on an 8 GB phone |

Later (not v2.0): Rust Office core (`leaf-ooxml`, `leaf-docx`, `leaf-xlsx`, `leaf-formula`), own PDF
renderer (`leaf-pdf`), external MCP adapter, optional BYOK cloud flavour.

---

## 12. Hardware Benchmark Matrix (Phase 2)

Devices: one 6 GB mid-range (Snapdragon 6/7-series or Dimensity 7000-class), one 8 GB, one 12 GB+
flagship (Galaxy Tab S9 counts).

For each catalog model and backend (CPU, GPU):
1. Cold load time and engine creation time
2. Time to first token with a full context (2K / 4K)
3. Sustained decode tokens/sec
4. Peak PSS with a 50-page PDF open
5. 10-minute battery drain and thermal status
6. Tool-call / grounded-answer accuracy on the fixed 30-prompt PDF + Word + Excel eval set
7. Tokenizer-estimate error per script (Latin, Devanagari, Telugu, Tamil)

---

## Sources (checked 2026-12-19)

- [LiteRT-LM overview — supported models and benchmarks](https://developers.google.com/edge/litert-lm/overview)
- [LiteRT-LM on GitHub](https://github.com/google-ai-edge/LiteRT-LM)
- [litert-community models on Hugging Face](https://huggingface.co/litert-community)
- [Qwen3.5-0.8B `.litertlm` model card](https://huggingface.co/litert-community/Qwen3.5-0.8B)
- [Gemma3-1B-IT `.litertlm` model card](https://huggingface.co/litert-community/Gemma3-1B-IT)
- [Gemma 4 E4B `.litertlm` model card](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm)
- [Play for On-device AI](https://developer.android.com/google/play/on-device-ai)
