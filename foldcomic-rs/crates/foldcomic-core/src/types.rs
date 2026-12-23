use serde::{Deserialize, Serialize};
use std::cmp::Ordering;

pub const SAMPLE_ID: &str = "foldline-01";
pub const SAMPLE_TITLE: &str = "FOLDLINE #01 — Signal at Meridian";
pub const SAMPLE_PAGE_W: u32 = 800;
pub const SAMPLE_PAGE_H: u32 = 1200;
pub const WIDE_RATIO_THRESHOLD: f32 = 1.12;
pub const PREFETCH_RADIUS: usize = 1;
pub const ZOOM_LEVEL: f32 = 2.2;

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Point2D {
    pub x: f32,
    pub y: f32,
}

impl Point2D {
    pub const fn new(x: f32, y: f32) -> Self {
        Self { x, y }
    }

    pub fn hypot(self) -> f32 {
        self.x.hypot(self.y)
    }

    pub fn dist(self, other: Self) -> f32 {
        (self.x - other.x).hypot(self.y - other.y)
    }
}

/// Normalized rectangle in [0, 1] x [0, 1] image space.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct NormRect {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}

impl NormRect {
    pub const FULL: Self = Self {
        x: 0.0,
        y: 0.0,
        w: 1.0,
        h: 1.0,
    };
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct Rgb {
    pub r: u8,
    pub g: u8,
    pub b: u8,
}

impl Rgb {
    pub const DEFAULT_ACCENT: Self = Self {
        r: 232,
        g: 106,
        b: 72,
    };

    pub const fn new(r: u8, g: u8, b: u8) -> Self {
        Self { r, g, b }
    }
}

/// Raw RGBA8 decoded bitmap kept independent from any GUI toolkit.
#[derive(Debug, Clone)]
pub struct RgbaPage {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
}

impl RgbaPage {
    pub fn new(width: u32, height: u32, pixels: Vec<u8>) -> Self {
        debug_assert_eq!(pixels.len(), (width as usize) * (height as usize) * 4);
        Self {
            width,
            height,
            pixels,
        }
    }

    pub fn byte_len(&self) -> usize {
        self.pixels.len()
    }

    /// Applies an OLED manga contrast boost curve (slight S-curve crushing near-black
    /// grays to true #000000 OLED black and brightening highlights).
    pub fn apply_oled_contrast_boost(&self) -> Self {
        let mut out = self.pixels.clone();
        for chunk in out.as_chunks_mut::<4>().0 {
            for c in &mut chunk[..3] {
                let x = *c as f32 / 255.0;
                let boosted = ((x - 0.5) * 1.18 + 0.5).clamp(0.0, 1.0);
                // Push very dark tones to pure OLED black
                let final_v = if boosted < 0.06 {
                    0.0
                } else {
                    boosted
                };
                *c = (final_v * 255.0).round() as u8;
            }
        }
        Self {
            width: self.width,
            height: self.height,
            pixels: out,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct PageMeta {
    pub index: usize,
    pub width: u32,
    pub height: u32,
}

impl PageMeta {
    pub fn is_wide(&self) -> bool {
        self.width as f32 > self.height as f32 * WIDE_RATIO_THRESHOLD
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ComicFormat {
    Vector,
    Cbz,
    Images,
}

impl ComicFormat {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Vector => "Vector",
            Self::Cbz => "CBZ",
            Self::Images => "Images",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum ViewMode {
    #[default]
    Auto,
    Single,
    Dual,
    Webtoon,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum ReadingDirection {
    #[default]
    Ltr,
    Rtl,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum LibraryFilter {
    #[default]
    All,
    Reading,
    Unread,
    Done,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum SortMode {
    #[default]
    Recent,
    Title,
    Progress,
}

impl SortMode {
    pub fn next(self) -> Self {
        match self {
            Self::Recent => Self::Title,
            Self::Title => Self::Progress,
            Self::Progress => Self::Recent,
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Recent => "Recent",
            Self::Title => "Title",
            Self::Progress => "Progress",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ComicStatus {
    Unread,
    Reading,
    Done,
}

/// Locale-independent natural alphanumeric comparison (e.g., page_2.png < page_10.png).
pub fn natural_cmp(a: &str, b: &str) -> Ordering {
    let mut ia = a.chars().peekable();
    let mut ib = b.chars().peekable();

    loop {
        match (ia.peek().copied(), ib.peek().copied()) {
            (None, None) => return Ordering::Equal,
            (None, Some(_)) => return Ordering::Less,
            (Some(_), None) => return Ordering::Greater,
            (Some(ca), Some(cb)) if ca.is_ascii_digit() && cb.is_ascii_digit() => {
                let mut na = String::new();
                while let Some(c) = ia.peek().copied() {
                    if c.is_ascii_digit() {
                        na.push(c);
                        ia.next();
                    } else {
                        break;
                    }
                }
                let mut nb = String::new();
                while let Some(c) = ib.peek().copied() {
                    if c.is_ascii_digit() {
                        nb.push(c);
                        ib.next();
                    } else {
                        break;
                    }
                }
                let va = na.trim_start_matches('0');
                let vb = nb.trim_start_matches('0');
                let ord = va.len().cmp(&vb.len()).then_with(|| va.cmp(vb));
                if ord != Ordering::Equal {
                    return ord;
                }
                let tie = na.len().cmp(&nb.len());
                if tie != Ordering::Equal {
                    return tie;
                }
            }
            (Some(ca), Some(cb)) => {
                ia.next();
                ib.next();
                let la = ca.to_ascii_lowercase();
                let lb = cb.to_ascii_lowercase();
                if la != lb {
                    return la.cmp(&lb);
                }
            }
        }
    }
}

pub fn format_duration(ms: u64) -> String {
    let total_sec = ms / 1000;
    let total_min = total_sec / 60;
    if total_min < 1 {
        return format!("{total_sec}s");
    }
    let hours = total_min / 60;
    let mins = total_min % 60;
    if hours == 0 {
        format!("{mins}m")
    } else {
        format!("{hours}h {mins}m")
    }
}

pub fn relative_time(now_ms: i64, ts_ms: i64) -> String {
    let diff = (now_ms - ts_ms).max(0) / 1000;
    if diff < 45 {
        "Just now".to_string()
    } else if diff < 3600 {
        format!("{}m ago", diff / 60)
    } else if diff < 86_400 {
        format!("{}h ago", diff / 3600)
    } else {
        format!("{}d ago", diff / 86_400)
    }
}
