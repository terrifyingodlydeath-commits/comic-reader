pub mod archive;
pub mod audio;
pub mod crop;
pub mod curl;
pub mod sample;
pub mod slots;
pub mod state;
pub mod types;

pub use archive::{ArchiveError, LoadedComic};
pub use audio::synthesize_paper_rustle;
pub use crop::{compute_normalized_crop_box, extract_accent_color, generate_paper_texture};
pub use curl::{
    clip_poly_half_plane, constrain_curl_point, dual_flap_uv, reflect_point, reflect_poly,
    CurlFrameGeometry, CurlState, SpringOutcome, TurnSide,
};
pub use slots::{
    build_virtual_slots, find_slot_for_page, resolve_effective_dual, PageHalf, PageRef, SpreadSlot,
};
pub use state::{
    Bookmark, HistoryEntry, PersistedState, ReaderSettings, ReadingStats,
};
pub use types::{
    format_duration, natural_cmp, relative_time, ComicFormat, ComicStatus, LibraryFilter, NormRect,
    PageMeta, Point2D, ReadingDirection, Rgb, RgbaPage, SortMode, ViewMode, PREFETCH_RADIUS,
    SAMPLE_ID, SAMPLE_PAGE_H, SAMPLE_PAGE_W, SAMPLE_TITLE, WIDE_RATIO_THRESHOLD, ZOOM_LEVEL,
};

#[cfg(test)]
mod tests {
    use super::*;
    use std::cmp::Ordering;

    #[test]
    fn natural_sort_orders_numeric_pages_correctly() {
        assert_eq!(natural_cmp("page_2.png", "page_10.png"), Ordering::Less);
        assert_eq!(natural_cmp("ch01_p001.jpg", "ch01_p2.jpg"), Ordering::Less);
        assert_eq!(natural_cmp("Cover.JPG", "cover.jpg"), Ordering::Equal);
    }

    #[test]
    fn virtual_slots_handle_ltr_rtl_cover_offset_and_wide_spreads() {
        let pages = vec![
            PageMeta { index: 0, width: 800, height: 1200 },
            PageMeta { index: 1, width: 800, height: 1200 },
            PageMeta { index: 2, width: 1600, height: 1000 }, // wide spread
            PageMeta { index: 3, width: 800, height: 1200 },
        ];

        // Dual LTR with cover offset
        let slots = build_virtual_slots(&pages, true, false, ReadingDirection::Ltr, true);
        assert_eq!(slots.len(), 4);
        assert_eq!(slots[0].format_label(4), "1 / 4");
        assert_eq!(slots[1].format_label(4), "2 / 4");
        assert_eq!(slots[2].format_label(4), "3 · Spread");
        assert_eq!(slots[3].format_label(4), "4 / 4");

        // Single RTL splits wide spread right-then-left
        let single_rtl = build_virtual_slots(&pages, false, false, ReadingDirection::Rtl, false);
        assert_eq!(single_rtl.len(), 5);
        assert_eq!(single_rtl[2].format_label(4), "3R / 4");
        assert_eq!(single_rtl[3].format_label(4), "3L / 4");
    }

    #[test]
    fn curl_polygon_clip_and_reflection_conserve_area() {
        let rect = [
            Point2D::new(0.0, 0.0),
            Point2D::new(400.0, 0.0),
            Point2D::new(400.0, 600.0),
            Point2D::new(0.0, 600.0),
        ];
        let poly_area = |poly: &[Point2D]| -> f32 {
            let mut sum = 0.0;
            for i in 0..poly.len() {
                let a = poly[i];
                let b = poly[(i + 1) % poly.len()];
                sum += a.x * b.y - b.x * a.y;
            }
            (sum * 0.5).abs()
        };

        let n = Point2D::new(0.8, -0.6);
        let flat = clip_poly_half_plane(&rect, 280.0, 420.0, n.x, n.y, false);
        let rev = clip_poly_half_plane(&rect, 280.0, 420.0, n.x, n.y, true);
        let flap = reflect_poly(&rev, 280.0, 420.0, n.x, n.y);

        assert!((poly_area(&flat) + poly_area(&rev) - 240_000.0).abs() < 2.0);
        assert!((poly_area(&flap) - poly_area(&rev)).abs() < 2.0);
    }

    #[test]
    fn curl_spring_commits_animated_turn() {
        let mut curl = CurlState::default();
        assert!(curl.trigger_animated_turn(0, 2, 1, Some(400.0), 400.0, 600.0, true, ReadingDirection::Ltr));
        let mut outcome = SpringOutcome::Running;
        for _ in 0..240 {
            outcome = curl.step_spring(0.016, 400.0, 600.0, true, ReadingDirection::Ltr);
            if outcome != SpringOutcome::Running {
                break;
            }
        }
        assert_eq!(outcome, SpringOutcome::Commit(1));
    }

    #[test]
    fn auto_crop_trims_white_margins() {
        let w = 200u32;
        let h = 300u32;
        let mut pixels = vec![255u8; (w * h * 4) as usize];
        for y in 45..255 {
            for x in 30..170 {
                let idx = ((y * w + x) * 4) as usize;
                pixels[idx] = 20;
                pixels[idx + 1] = 40;
                pixels[idx + 2] = 90;
                pixels[idx + 3] = 255;
            }
        }
        let page = RgbaPage::new(w, h, pixels);
        let crop = compute_normalized_crop_box(&page);
        assert!(crop.x > 0.1 && crop.y > 0.1);
        assert!(crop.w < 0.8 && crop.h < 0.8);
    }

    #[test]
    fn persisted_state_tracks_progress_bookmarks_and_streak() {
        let mut st = PersistedState::default();
        assert_eq!(st.history[0].id, SAMPLE_ID);
        st.record_page_progress(SAMPLE_ID, 1, ReadingDirection::Ltr);
        assert_eq!(st.history[0].status(), ComicStatus::Reading);
        assert_eq!(st.stats.pages_read, 1);
        assert_eq!(st.stats.streak_days, 1);

        assert!(st.toggle_bookmark(SAMPLE_ID, SAMPLE_TITLE, 1));
        assert!(st.has_bookmark(SAMPLE_ID, 1));
        assert!(!st.toggle_bookmark(SAMPLE_ID, SAMPLE_TITLE, 1));

        st.record_page_progress(SAMPLE_ID, 3, ReadingDirection::Ltr);
        assert_eq!(st.completed_count(), 1);
    }

    #[test]
    fn paper_rustle_synth_produces_bounded_pcm() {
        let pcm = synthesize_paper_rustle(44_100, 1.0);
        assert_eq!(pcm.len(), 12_348);
        let max_amp = pcm.iter().map(|v| v.abs()).fold(0.0_f32, f32::max);
        assert!(max_amp > 0.01 && max_amp <= 1.0);
    }

    #[test]
    fn sample_comic_renders_svg_page() {
        let mut comic = LoadedComic::open_sample(400);
        let p0 = comic.get_page(0, 400).expect("sample page 0 should render");
        assert_eq!(p0.width, 400);
        assert!(p0.height > 500);
        assert_eq!(comic.cached_count(), 1);
    }
}
