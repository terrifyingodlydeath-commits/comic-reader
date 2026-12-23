# FOLDCOMIC (Rust)

A native Rust port of `FOLDCOMIC_(7)-l9rf5h.html`, split into a pure platform-independent engine (`foldcomic-core`) and an OLED AMOLED native desktop UI (`foldcomic-app` built with `eframe` / `egui` + `glow`).

## Workspace Structure

- `crates/foldcomic-core` — Zero-GUI Rust library:
  - `curl.rs`: 2D arbitrary-point spine-constrained page-curl physics (Sutherland-Hodgman half-plane clipping, reflection matrix, rigid dual-page back-of-page UV mapping, damped spring loop)
  - `slots.rs`: Virtual spread planner (Auto / Single / Dual / Webtoon, LTR / RTL, `+1` cover-first offset, wide spread auto-split)
  - `archive.rs`: `.cbz` / `.zip` / image folder loader with natural alphanumeric sorting, bounded LRU bitmap cache, and auto-crop caching
  - `crop.rs`: White-margin auto-crop scanner, dynamic accent color extraction, procedural paper grain generator
  - `sample.rs`: Built-in 4-page **FOLDLINE #01 — Signal at Meridian** vector comic (rasterized in pure Rust via `resvg`)
  - `audio.rs`: Procedural pink-noise bandpass sweep paper-rustle synthesizer
  - `state.rs`: Library history, search/filter/sort, bookmarks, Read Later queue, reading stats & day streaks, JSON persistence
- `crates/foldcomic-app` — Native OLED AMOLED app featuring Library, Saved, Stats, interactive drag-to-curl Reader, Webtoon vertical mode, zoom/pan, jump-to-page, drag-and-drop import, and full Reader Settings sheet.

## Build, Test & Run

```bash
cd foldcomic-rs
cargo test --workspace
cargo clippy --workspace --all-targets
cargo run --release -p foldcomic-app
```

### Keyboard Shortcuts (Reader)

- `Left` / `Right` (`A` / `D` / `Space` / `PageUp` / `PageDown`): Turn pages (respects LTR/RTL)
- `B`: Toggle bookmark
- `F`: Toggle Dual / Single mode
- `G`: Jump to page
- `S`: Toggle Reader Settings sheet
- `Ctrl + Scroll` / Double-click: Zoom (2.2x), drag to pan
- `Esc`: Close drawer or return to Library
