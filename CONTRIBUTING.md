# Contributing to Leaf Office

Thanks for helping. A few ground rules keep the app calm, fast and trustworthy:

1. **No ads, analytics, trackers or network calls.** PRs that add the `INTERNET` permission or
   proprietary SDKs (including Google Play Services) will not be merged.
2. **Use the design system.** Colors, spacing, shapes, type and motion come from
   `core/designsystem`. Add a token or component there rather than hard-coding values.
3. **Keep the main thread free.** Parsing, rendering and file I/O run off the main thread.
4. **Follow the layering** in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): features never depend on
   each other, and only `core/engine` calls Rust.
5. **Test what you change.** `cargo test` for Rust, `./gradlew test` for Kotlin.

By contributing you agree that your contributions are licensed under GPL-3.0-or-later.
