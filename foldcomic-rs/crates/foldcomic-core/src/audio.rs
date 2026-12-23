use std::f32::consts::PI;

/// Generates a procedural paper-rustle PCM sample buffer (mono f32 in -1..1)
/// matching FOLDCOMIC's Web Audio API `playPaperRustle` bandpass sweep
/// (1150 Hz -> 2400 Hz -> 620 Hz, Q = 1.4, pink-ish noise).
pub fn synthesize_paper_rustle(sample_rate: u32, intensity: f32) -> Vec<f32> {
    let duration_sec = 0.28_f32;
    let len = (sample_rate as f32 * duration_sec) as usize;
    if len == 0 {
        return Vec::new();
    }

    let mut out = Vec::with_capacity(len);
    let mut seed: u32 = 0xC01F_01D5;
    let mut b0 = 0.0_f32;
    let mut b1 = 0.0_f32;
    let mut b2 = 0.0_f32;

    // Biquad bandpass state (Direct Form I)
    let mut x1 = 0.0_f32;
    let mut x2 = 0.0_f32;
    let mut y1 = 0.0_f32;
    let mut y2 = 0.0_f32;

    let peak = (0.11 * intensity).clamp(0.04, 0.16);
    let q = 1.4_f32;

    for i in 0..len {
        let t = i as f32 / sample_rate as f32;
        seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
        let white = (seed as f32 / u32::MAX as f32) * 2.0 - 1.0;

        b0 = 0.997 * b0 + white * 0.029;
        b1 = 0.985 * b1 + white * 0.032;
        b2 = 0.950 * b2 + white * 0.048;
        let pink = (b0 + b1 + b2 + white * 0.14) * 0.45;

        // Frequency sweep: 1150 -> 2400 (at 0.09s) -> 620 (at 0.24s)
        let freq = if t < 0.09 {
            let p = t / 0.09;
            1150.0 * (2400.0_f32 / 1150.0).powf(p)
        } else {
            let p = ((t - 0.09) / 0.15).clamp(0.0, 1.0);
            2400.0 * (620.0_f32 / 2400.0).powf(p)
        };

        let omega = 2.0 * PI * freq / sample_rate as f32;
        let sin_w = omega.sin();
        let cos_w = omega.cos();
        let alpha = sin_w / (2.0 * q);
        let a0 = 1.0 + alpha;
        let b0_f = alpha / a0;
        let b2_f = -alpha / a0;
        let a1_f = (-2.0 * cos_w) / a0;
        let a2_f = (1.0 - alpha) / a0;

        let filtered = b0_f * pink + b2_f * x2 - a1_f * y1 - a2_f * y2;
        x2 = x1;
        x1 = pink;
        y2 = y1;
        y1 = filtered;

        let env = if t < 0.04 {
            0.001 + (peak - 0.001) * (t / 0.04)
        } else {
            let p = ((t - 0.04) / 0.22).clamp(0.0, 1.0);
            peak * (0.0008_f32 / peak).powf(p)
        };

        out.push((filtered * env * 4.0).clamp(-1.0, 1.0));
    }
    out
}
