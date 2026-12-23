use crate::types::{NormRect, Rgb, RgbaPage};

/// Direct Rust port of FOLDCOMIC's `computeNormalizedCropBox`.
/// Scans a downsampled 120px grid to trim white/near-white comic margins while
/// rejecting tiny (<5% reduction) or degenerate (<35% width/height) crops.
pub fn compute_normalized_crop_box(page: &RgbaPage) -> NormRect {
    if page.width == 0 || page.height == 0 {
        return NormRect::FULL;
    }

    let sw = 120u32;
    let sh = ((page.height as f32 / page.width.max(1) as f32) * sw as f32)
        .round()
        .max(40.0) as u32;

    let mut min_x = sw as i32;
    let mut min_y = sh as i32;
    let mut max_x = -1i32;
    let mut max_y = -1i32;

    for y in 0..sh {
        let sy = ((y as f32 / sh as f32) * page.height as f32)
            .min((page.height - 1) as f32) as usize;
        for x in 0..sw {
            let sx = ((x as f32 / sw as f32) * page.width as f32)
                .min((page.width - 1) as f32) as usize;
            let idx = (sy * page.width as usize + sx) * 4;
            let r = page.pixels[idx];
            let g = page.pixels[idx + 1];
            let b = page.pixels[idx + 2];
            let a = page.pixels[idx + 3];
            if a < 20 {
                continue;
            }
            let lum = 0.299 * r as f32 + 0.587 * g as f32 + 0.114 * b as f32;
            let sat = r.max(g).max(b) - r.min(g).min(b);
            if lum < 240.0 || sat > 22 {
                min_x = min_x.min(x as i32);
                max_x = max_x.max(x as i32);
                min_y = min_y.min(y as i32);
                max_y = max_y.max(y as i32);
            }
        }
    }

    if max_x <= min_x || max_y <= min_y {
        return NormRect::FULL;
    }

    let pad_x = ((sw as f32) * 0.015).round().max(1.0) as i32;
    let pad_y = ((sh as f32) * 0.015).round().max(1.0) as i32;
    min_x = (min_x - pad_x).max(0);
    min_y = (min_y - pad_y).max(0);
    max_x = (max_x + pad_x).min(sw as i32 - 1);
    max_y = (max_y + pad_y).min(sh as i32 - 1);

    let cw = (max_x - min_x + 1) as f32 / sw as f32;
    let ch = (max_y - min_y + 1) as f32 / sh as f32;

    if cw * ch > 0.95 || cw < 0.35 || ch < 0.35 {
        return NormRect::FULL;
    }

    NormRect {
        x: min_x as f32 / sw as f32,
        y: min_y as f32 / sh as f32,
        w: cw,
        h: ch,
    }
}

/// Extracts a vibrant dynamic accent RGB color from cover art, mirroring
/// FOLDCOMIC's `extractAccentFromDataUrl`.
pub fn extract_accent_color(page: &RgbaPage) -> Rgb {
    if page.width == 0 || page.height == 0 {
        return Rgb::DEFAULT_ACCENT;
    }

    let step_x = (page.width / 32).max(1) as usize;
    let step_y = (page.height / 48).max(1) as usize;
    let mut best_score = 0.0_f32;
    let mut best = Rgb::DEFAULT_ACCENT;

    for y in (0..page.height as usize).step_by(step_y) {
        for x in (0..page.width as usize).step_by(step_x) {
            let idx = (y * page.width as usize + x) * 4;
            let r = page.pixels[idx] as f32;
            let g = page.pixels[idx + 1] as f32;
            let b = page.pixels[idx + 2] as f32;
            let a = page.pixels[idx + 3];
            if a < 128 {
                continue;
            }
            let max_c = r.max(g).max(b);
            let min_c = r.min(g).min(b);
            let sat = if max_c > 0.0 {
                (max_c - min_c) / max_c
            } else {
                0.0
            };
            let lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
            if lum > 0.22 && lum < 0.85 && sat > 0.28 {
                let score = sat * (1.0 - (lum - 0.55).abs());
                if score > best_score {
                    best_score = score;
                    best = Rgb::new(r as u8, g as u8, b as u8);
                }
            }
        }
    }

    best
}

/// Generates a subtle tileable paper grain texture (RGBA8) matching FOLDCOMIC's
/// `buildPaperNoiseDataUri` overlay.
pub fn generate_paper_texture(size: u32) -> RgbaPage {
    let mut pixels = Vec::with_capacity((size * size * 4) as usize);
    let mut seed: u32 = 0x5EED_F01D;
    for _ in 0..(size * size) {
        seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
        let n = ((seed >> 24) as u8) as f32 / 255.0;
        let shade = (224.0 + n * 28.0).clamp(0.0, 255.0) as u8;
        let alpha = (10.0 + n * 16.0).clamp(0.0, 255.0) as u8;
        pixels.extend_from_slice(&[shade, shade.saturating_sub(6), shade.saturating_sub(14), alpha]);
    }
    RgbaPage::new(size, size, pixels)
}
