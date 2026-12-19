//! Leaf Office core.
//!
//! This crate is the only Rust surface the Android app sees. It stays thin: engines live in their
//! own crates and are re-exposed here as plain records, enums and functions via UniFFI.

mod detect;
mod intel;
mod pdf;
mod pdf_ir;

pub use detect::{DetectedFormat, DocumentKind, detect_format};
pub use intel::{
    BudgetDto, ChunkDto, ChunkEmbeddingDto, DocumentIndex, IndexStatsDto, IntelError, PackedContextDto, PackedSourceDto,
    SearchPageDto, SearchResultDto, document_id_for, intel_clear_all, intel_delete_document,
};
pub use pdf::{ImageFormat, PageImages, PageText, PdfDoc, PdfError, PdfImage, TextRun};
pub use pdf_ir::pdf_to_ir;

uniffi::setup_scaffolding!();

/// Version of the Rust core, shown in the app's About screen.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}
