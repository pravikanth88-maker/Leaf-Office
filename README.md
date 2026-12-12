# Leaf Office

**A calm, honest office suite for Android: PDF, documents and spreadsheets.**
No ads. No tracking. No account. No subscription nags. No internet permission.

Leaf Office aims to be a complete, free replacement for the ad-supported "free" office and PDF apps,
and a reference for how a beautiful, fast, adaptive Android app (phone, tablet, foldable) is built.

> Status: early development (v0.1 in progress). See [docs/ROADMAP.md](docs/ROADMAP.md).

## Principles

1. **Respect the user.** No ads, analytics, trackers or accounts. The app does not request the
   `INTERNET` permission, so your files cannot leave your device.
2. **Smooth by default.** Every screen targets 120 Hz with no dropped frames on mid-range devices.
3. **Light but capable.** Small install, fast cold start, document engines written in Rust.
4. **Adaptive.** Designed for phones, tablets and foldables from day one.
5. **Free forever.** Licensed under GPL-3.0-or-later, so it and its derivatives stay open.

## Architecture at a glance

```
 Compose UI (Kotlin)          screens, gestures, motion, adaptive layouts
        │  UniFFI bindings
 Rust core (rust/crates)      format detection, PDF, OOXML, spreadsheet + formula engines
```

Details: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)

## Building

Requirements: JDK 17+, Android SDK (API 36) + NDK 28, Rust (stable) with Android targets, `cargo-ndk`.

```powershell
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk
./gradlew :app:assembleDebug
```

The Gradle build compiles the Rust core with `cargo-ndk` and generates the Kotlin bindings automatically.

## License

Leaf Office is free software: you can redistribute it and/or modify it under the terms of the
GNU General Public License as published by the Free Software Foundation, either version 3 of the
License, or (at your option) any later version. See [LICENSE](LICENSE).
