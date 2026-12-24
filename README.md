# FOLDCOMIC (ComicFold Reader)

A lightweight, offline-first digital comic and manga reader with **2D spine-constrained page-curl physics**, **foldable dual-page spread support**, and an **OLED AMOLED interface**.

All mobile and desktop editions share a single pure-Rust engine ([`foldcomic-core`](foldcomic-rs/crates/foldcomic-core)) exposed via **UniFFI** to native **Kotlin / Jetpack Compose** on Android and **Swift / SwiftUI** on iOS.

![Status](https://img.shields.io/badge/status-active%20development-brightgreen.svg)
![Platforms](https://img.shields.io/badge/platforms-Android%20%7C%20iOS%20%7C%20Linux-blue.svg)

---

## Architecture

| Platform | UI Stack | Core Engine | PDF Rendering |
| --- | --- | --- | --- |
| **Android** (`app/`) | Native Kotlin + Jetpack Compose (Android 8.0+ / API 26) | Shared Rust `foldcomic-core` via UniFFI (`foldcomic-ffi`) | Native `PdfRenderer` |
| **iOS** (`ios/`) | Native Swift + SwiftUI (iOS 16.0+, iPhone & iPad) | Shared Rust `foldcomic-core` via UniFFI (`FoldComicFFI.xcframework`) | Native `PDFKit` |
| **Desktop** (`foldcomic-rs/`) | Native Rust `eframe` / `egui` + `glow` | `foldcomic-core` | — |

### What Lives in `foldcomic-core`
- **2D Spine-Constrained Page-Curl Physics** — Sutherland-Hodgman half-plane clipping (`flat_poly`, `rev_poly`, `flap_poly`), rigid dual-page reflection matrix, damped spring loop, and velocity-scaled crease shadows.
- **Virtual Spread Planner** — `Auto` / `Single` / `Dual` / `Webtoon` modes, `LTR` / `RTL` manga direction, `+1` cover-first offset, and automatic wide-spread splitting.
- **Archive & Image Engine** — Offline `.cbz`, `.zip`, and image-set loading with natural alphanumeric sorting, bounded LRU cache, auto-crop white-margin trimming, OLED contrast boost, and cover accent extraction.
- **Built-in Sample Comic** — 4-page **FOLDLINE #01 — Signal at Meridian** vector comic rasterized in pure Rust via `resvg`.
- **Procedural Audio & Texture** — Tileable paper grain generator and pink-noise bandpass-swept paper-rustle synthesizer.
- **Library State & Stats** — Persistent JSON store for reading history, search/filter/sort, bookmarks, Read Later queue, reading time, and day streaks.

---

## Downloads

Prebuilt artifacts are published on the [GitHub Releases](https://github.com/terrifyingodlydeath-commits/comic-reader/releases) page:
- **Android APK**: Latest `v*` release
- **iOS Unsigned IPA**: Generated on `ios-v*` / `v*` tags via GitHub Actions (`macos-15`) for sideloading via AltStore / SideStore / Xcode
- **Desktop (Linux x86_64)**: Latest `rust-v*` release

---

## Build Locally

### Android (Linux / macOS)
Requires JDK 17, Android SDK 35, Android NDK (`27.2.12479018`), Gradle 8.8, and Rust with Android targets (`aarch64-linux-android`, `x86_64-linux-android`).

```bash
# 1. Build libfoldcomic_ffi.so and generate UniFFI Kotlin bindings
./scripts/build-android-rust.sh

# 2. Build the native Jetpack Compose APK
gradle assembleDebug --no-daemon
```

### iOS (macOS with Xcode 15+)
Requires Xcode, [XcodeGen](https://github.com/yonaskolb/XcodeGen), and Rust.

```bash
# 1. Build FoldComicFFI.xcframework and generate UniFFI Swift bindings
./scripts/build-ios-rust.sh

# 2. Generate Xcode project and open it
cd ios && xcodegen generate && open FoldComic.xcodeproj
```

### Desktop (Rust) & Core Unit Tests
```bash
cd foldcomic-rs
cargo test -p foldcomic-core -p foldcomic-ffi
cargo run --release -p foldcomic-app
```
