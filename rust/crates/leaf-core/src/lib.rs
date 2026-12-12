//! Leaf Office core.
//!
//! This crate is the only Rust surface the Android app sees. It stays thin: engines live in their
//! own crates and are re-exposed here as plain records, enums and functions via UniFFI.

mod detect;

pub use detect::{DetectedFormat, DocumentKind, detect_format};

uniffi::setup_scaffolding!();

/// Version of the Rust core, shown in the app's About screen.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}
