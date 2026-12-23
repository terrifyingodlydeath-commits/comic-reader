use crate::types::{PageMeta, ReadingDirection, ViewMode};
use serde::{Deserialize, Serialize};

/// Which half of a source page image is mapped into a display slot.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum PageHalf {
    Full,
    Left,
    Right,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct PageRef {
    pub page_index: usize,
    pub half: PageHalf,
}

/// One virtual spread slot in single-page, dual-page, or webtoon mode.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum SpreadSlot {
    Single(PageRef),
    Dual {
        left: Option<PageRef>,
        right: Option<PageRef>,
    },
}

impl SpreadSlot {
    pub fn primary_page_index(&self, direction: ReadingDirection) -> usize {
        match *self {
            Self::Single(r) => r.page_index,
            Self::Dual { left, right } => match direction {
                ReadingDirection::Rtl => right
                    .or(left)
                    .map(|r| r.page_index)
                    .unwrap_or(0),
                ReadingDirection::Ltr => left
                    .or(right)
                    .map(|r| r.page_index)
                    .unwrap_or(0),
            },
        }
    }

    pub fn page_indices(&self) -> Vec<usize> {
        let mut out = Vec::with_capacity(2);
        match *self {
            Self::Single(r) => out.push(r.page_index),
            Self::Dual { left, right } => {
                if let Some(l) = left {
                    out.push(l.page_index);
                }
                if let Some(r) = right {
                    if !out.contains(&r.page_index) {
                        out.push(r.page_index);
                    }
                }
            }
        }
        out
    }

    pub fn format_label(&self, total_pages: usize) -> String {
        match *self {
            Self::Single(r) => {
                let p = r.page_index + 1;
                let suffix = match r.half {
                    PageHalf::Left => "L",
                    PageHalf::Right => "R",
                    PageHalf::Full => "",
                };
                format!("{p}{suffix} / {total_pages}")
            }
            Self::Dual { left, right } => match (left, right) {
                (Some(l), Some(r)) if l.page_index == r.page_index => {
                    format!("{} · Spread", l.page_index + 1)
                }
                (Some(l), Some(r)) => {
                    let a = l.page_index.min(r.page_index) + 1;
                    let b = l.page_index.max(r.page_index) + 1;
                    format!("{a}–{b} / {total_pages}")
                }
                (Some(only), None) | (None, Some(only)) => {
                    format!("{} / {total_pages}", only.page_index + 1)
                }
                (None, None) => format!("0 / {total_pages}"),
            },
        }
    }
}

/// Resolves whether the current view mode + viewport aspect should display dual-page spreads.
pub fn resolve_effective_dual(view_mode: ViewMode, viewport_w: f32, viewport_h: f32) -> bool {
    match view_mode {
        ViewMode::Webtoon | ViewMode::Single => false,
        ViewMode::Dual => true,
        ViewMode::Auto => {
            let h = viewport_h.max(1.0);
            viewport_w / h >= 1.05 || viewport_w >= 860.0
        }
    }
}

/// Direct Rust port of FOLDCOMIC's `buildVirtualSlots`:
/// - Auto-splits wide double-page spreads (`width > height * 1.12`) in Single mode (LTR or RTL order)
/// - Keeps wide spreads unified across left/right halves in Dual mode
/// - Supports `+1` cover-first offset so page 0 renders alone on the cover side
pub fn build_virtual_slots(
    pages: &[PageMeta],
    is_dual: bool,
    is_webtoon: bool,
    direction: ReadingDirection,
    cover_offset: bool,
) -> Vec<SpreadSlot> {
    let mut slots = Vec::new();
    if is_webtoon {
        for i in 0..pages.len() {
            slots.push(SpreadSlot::Single(PageRef {
                page_index: i,
                half: PageHalf::Full,
            }));
        }
        return slots;
    }

    if !is_dual {
        for (i, p) in pages.iter().enumerate() {
            if p.is_wide() {
                if direction == ReadingDirection::Rtl {
                    slots.push(SpreadSlot::Single(PageRef {
                        page_index: i,
                        half: PageHalf::Right,
                    }));
                    slots.push(SpreadSlot::Single(PageRef {
                        page_index: i,
                        half: PageHalf::Left,
                    }));
                } else {
                    slots.push(SpreadSlot::Single(PageRef {
                        page_index: i,
                        half: PageHalf::Left,
                    }));
                    slots.push(SpreadSlot::Single(PageRef {
                        page_index: i,
                        half: PageHalf::Right,
                    }));
                }
            } else {
                slots.push(SpreadSlot::Single(PageRef {
                    page_index: i,
                    half: PageHalf::Full,
                }));
            }
        }
        return slots;
    }

    let mut i = 0;
    if cover_offset && !pages.is_empty() && !pages[0].is_wide() {
        let p0 = Some(PageRef {
            page_index: 0,
            half: PageHalf::Full,
        });
        if direction == ReadingDirection::Rtl {
            slots.push(SpreadSlot::Dual {
                left: p0,
                right: None,
            });
        } else {
            slots.push(SpreadSlot::Dual {
                left: None,
                right: p0,
            });
        }
        i = 1;
    }

    while i < pages.len() {
        let p = &pages[i];
        if p.is_wide() {
            slots.push(SpreadSlot::Dual {
                left: Some(PageRef {
                    page_index: i,
                    half: PageHalf::Left,
                }),
                right: Some(PageRef {
                    page_index: i,
                    half: PageHalf::Right,
                }),
            });
            i += 1;
            continue;
        }

        if let Some(next) = pages.get(i + 1) {
            if !next.is_wide() {
                let first = Some(PageRef {
                    page_index: i,
                    half: PageHalf::Full,
                });
                let second = Some(PageRef {
                    page_index: i + 1,
                    half: PageHalf::Full,
                });
                if direction == ReadingDirection::Rtl {
                    slots.push(SpreadSlot::Dual {
                        left: second,
                        right: first,
                    });
                } else {
                    slots.push(SpreadSlot::Dual {
                        left: first,
                        right: second,
                    });
                }
                i += 2;
                continue;
            }
        }

        let single = Some(PageRef {
            page_index: i,
            half: PageHalf::Full,
        });
        if direction == ReadingDirection::Rtl {
            slots.push(SpreadSlot::Dual {
                left: None,
                right: single,
            });
        } else {
            slots.push(SpreadSlot::Dual {
                left: single,
                right: None,
            });
        }
        i += 1;
    }

    slots
}

pub fn find_slot_for_page(slots: &[SpreadSlot], page_index: usize) -> usize {
    for (idx, slot) in slots.iter().enumerate() {
        match *slot {
            SpreadSlot::Single(r) if r.page_index == page_index => return idx,
            SpreadSlot::Dual { left, right }
                if left.map(|r| r.page_index) == Some(page_index)
                    || right.map(|r| r.page_index) == Some(page_index) =>
            {
                return idx;
            }
            _ => {}
        }
    }
    0
}
