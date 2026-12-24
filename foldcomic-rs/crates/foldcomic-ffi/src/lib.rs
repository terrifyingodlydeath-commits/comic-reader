use chrono::Local;
use foldcomic_core::{
    build_virtual_slots, constrain_curl_point, find_slot_for_page, format_duration,
    generate_paper_texture, relative_time, resolve_effective_dual, synthesize_paper_rustle,
    ArchiveError, Bookmark, ComicFormat, ComicStatus, CurlFrameGeometry, CurlState, HistoryEntry,
    LibraryFilter, LoadedComic, NormRect, PageHalf, PageMeta, PageRef, PersistedState, Point2D,
    ReaderSettings, ReadingDirection, ReadingStats, Rgb, RgbaPage, SortMode, SpreadSlot,
    SpringOutcome, TurnSide, ViewMode, SAMPLE_ID, SAMPLE_TITLE, ZOOM_LEVEL,
};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

uniffi::setup_scaffolding!();

// ---------------------------------------------------------------------------
// Error type
// ---------------------------------------------------------------------------

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum FfiError {
    #[error("I/O error: {reason}")]
    Io { reason: String },
    #[error("ZIP/CBZ archive error: {reason}")]
    Zip { reason: String },
    #[error("Image decode error: {reason}")]
    Image { reason: String },
    #[error("No supported comic page images found in source")]
    NoPages,
    #[error("Unsupported file format: {format}")]
    UnsupportedFormat { format: String },
    #[error("Invalid state: {reason}")]
    InvalidState { reason: String },
}

impl From<ArchiveError> for FfiError {
    fn from(err: ArchiveError) -> Self {
        match err {
            ArchiveError::Io(e) => Self::Io {
                reason: e.to_string(),
            },
            ArchiveError::Zip(e) => Self::Zip {
                reason: e.to_string(),
            },
            ArchiveError::Image(e) => Self::Image {
                reason: e.to_string(),
            },
            ArchiveError::NoPages => Self::NoPages,
            ArchiveError::UnsupportedFormat(format) => Self::UnsupportedFormat { format },
        }
    }
}

// ---------------------------------------------------------------------------
// Enums
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiComicFormat {
    Vector,
    Cbz,
    Images,
}

impl From<ComicFormat> for FfiComicFormat {
    fn from(v: ComicFormat) -> Self {
        match v {
            ComicFormat::Vector => Self::Vector,
            ComicFormat::Cbz => Self::Cbz,
            ComicFormat::Images => Self::Images,
        }
    }
}

impl From<FfiComicFormat> for ComicFormat {
    fn from(v: FfiComicFormat) -> Self {
        match v {
            FfiComicFormat::Vector => Self::Vector,
            FfiComicFormat::Cbz => Self::Cbz,
            FfiComicFormat::Images => Self::Images,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiViewMode {
    Auto,
    Single,
    Dual,
    Webtoon,
}

impl From<ViewMode> for FfiViewMode {
    fn from(v: ViewMode) -> Self {
        match v {
            ViewMode::Auto => Self::Auto,
            ViewMode::Single => Self::Single,
            ViewMode::Dual => Self::Dual,
            ViewMode::Webtoon => Self::Webtoon,
        }
    }
}

impl From<FfiViewMode> for ViewMode {
    fn from(v: FfiViewMode) -> Self {
        match v {
            FfiViewMode::Auto => Self::Auto,
            FfiViewMode::Single => Self::Single,
            FfiViewMode::Dual => Self::Dual,
            FfiViewMode::Webtoon => Self::Webtoon,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiReadingDirection {
    Ltr,
    Rtl,
}

impl From<ReadingDirection> for FfiReadingDirection {
    fn from(v: ReadingDirection) -> Self {
        match v {
            ReadingDirection::Ltr => Self::Ltr,
            ReadingDirection::Rtl => Self::Rtl,
        }
    }
}

impl From<FfiReadingDirection> for ReadingDirection {
    fn from(v: FfiReadingDirection) -> Self {
        match v {
            FfiReadingDirection::Ltr => Self::Ltr,
            FfiReadingDirection::Rtl => Self::Rtl,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiLibraryFilter {
    All,
    Reading,
    Unread,
    Done,
}

impl From<FfiLibraryFilter> for LibraryFilter {
    fn from(v: FfiLibraryFilter) -> Self {
        match v {
            FfiLibraryFilter::All => Self::All,
            FfiLibraryFilter::Reading => Self::Reading,
            FfiLibraryFilter::Unread => Self::Unread,
            FfiLibraryFilter::Done => Self::Done,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiSortMode {
    Recent,
    Title,
    Progress,
}

impl From<FfiSortMode> for SortMode {
    fn from(v: FfiSortMode) -> Self {
        match v {
            FfiSortMode::Recent => Self::Recent,
            FfiSortMode::Title => Self::Title,
            FfiSortMode::Progress => Self::Progress,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiComicStatus {
    Unread,
    Reading,
    Done,
}

impl From<ComicStatus> for FfiComicStatus {
    fn from(v: ComicStatus) -> Self {
        match v {
            ComicStatus::Unread => Self::Unread,
            ComicStatus::Reading => Self::Reading,
            ComicStatus::Done => Self::Done,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiPageHalf {
    Full,
    Left,
    Right,
}

impl From<PageHalf> for FfiPageHalf {
    fn from(v: PageHalf) -> Self {
        match v {
            PageHalf::Full => Self::Full,
            PageHalf::Left => Self::Left,
            PageHalf::Right => Self::Right,
        }
    }
}

impl From<FfiPageHalf> for PageHalf {
    fn from(v: FfiPageHalf) -> Self {
        match v {
            FfiPageHalf::Full => Self::Full,
            FfiPageHalf::Left => Self::Left,
            FfiPageHalf::Right => Self::Right,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiSpringOutcomeKind {
    Running,
    Commit,
    Cancelled,
}

// ---------------------------------------------------------------------------
// Records
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct FfiPoint2D {
    pub x: f32,
    pub y: f32,
}

impl From<Point2D> for FfiPoint2D {
    fn from(p: Point2D) -> Self {
        Self { x: p.x, y: p.y }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct FfiNormRect {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}

impl From<NormRect> for FfiNormRect {
    fn from(r: NormRect) -> Self {
        Self {
            x: r.x,
            y: r.y,
            w: r.w,
            h: r.h,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct FfiRgb {
    pub r: u8,
    pub g: u8,
    pub b: u8,
}

impl From<Rgb> for FfiRgb {
    fn from(c: Rgb) -> Self {
        Self {
            r: c.r,
            g: c.g,
            b: c.b,
        }
    }
}

impl From<FfiRgb> for Rgb {
    fn from(c: FfiRgb) -> Self {
        Self::new(c.r, c.g, c.b)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct FfiPageMeta {
    pub index: u32,
    pub width: u32,
    pub height: u32,
    pub is_wide: bool,
}

impl From<PageMeta> for FfiPageMeta {
    fn from(m: PageMeta) -> Self {
        Self {
            index: m.index as u32,
            width: m.width,
            height: m.height,
            is_wide: m.is_wide(),
        }
    }
}

impl From<FfiPageMeta> for PageMeta {
    fn from(m: FfiPageMeta) -> Self {
        Self {
            index: m.index as usize,
            width: m.width,
            height: m.height,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiRgbaPage {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
}

impl From<RgbaPage> for FfiRgbaPage {
    fn from(p: RgbaPage) -> Self {
        Self {
            width: p.width,
            height: p.height,
            pixels: p.pixels,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct FfiPageRef {
    pub page_index: u32,
    pub half: FfiPageHalf,
}

impl From<PageRef> for FfiPageRef {
    fn from(r: PageRef) -> Self {
        Self {
            page_index: r.page_index as u32,
            half: r.half.into(),
        }
    }
}

impl From<FfiPageRef> for PageRef {
    fn from(r: FfiPageRef) -> Self {
        Self {
            page_index: r.page_index as usize,
            half: r.half.into(),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiSpreadSlot {
    pub is_dual: bool,
    pub left: Option<FfiPageRef>,
    pub right: Option<FfiPageRef>,
    pub primary_page_index: u32,
    pub label: String,
}

impl FfiSpreadSlot {
    fn from_core(slot: SpreadSlot, total_pages: usize, direction: ReadingDirection) -> Self {
        match slot {
            SpreadSlot::Single(r) => Self {
                is_dual: false,
                left: Some(r.into()),
                right: None,
                primary_page_index: slot.primary_page_index(direction) as u32,
                label: slot.format_label(total_pages),
            },
            SpreadSlot::Dual { left, right } => Self {
                is_dual: true,
                left: left.map(Into::into),
                right: right.map(Into::into),
                primary_page_index: slot.primary_page_index(direction) as u32,
                label: slot.format_label(total_pages),
            },
        }
    }

    fn to_core(&self) -> SpreadSlot {
        if self.is_dual {
            SpreadSlot::Dual {
                left: self.left.map(Into::into),
                right: self.right.map(Into::into),
            }
        } else {
            let r = self
                .left
                .or(self.right)
                .map(Into::into)
                .unwrap_or(PageRef {
                    page_index: 0,
                    half: PageHalf::Full,
                });
            SpreadSlot::Single(r)
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiCurlFrame {
    pub crease_mid: FfiPoint2D,
    pub crease_normal: FfiPoint2D,
    pub progress: f32,
    pub env: f32,
    pub max_flap_depth: f32,
    pub flat_poly: Vec<FfiPoint2D>,
    pub rev_poly: Vec<FfiPoint2D>,
    pub flap_poly: Vec<FfiPoint2D>,
    pub r00: f32,
    pub r01: f32,
    pub r10: f32,
    pub r11: f32,
    pub blur_ox: f32,
    pub blur_oy: f32,
    pub has_motion_blur: bool,
    pub is_right_turn: bool,
}

impl FfiCurlFrame {
    fn from_core(g: CurlFrameGeometry, is_right_turn: bool) -> Self {
        Self {
            crease_mid: g.crease_mid.into(),
            crease_normal: g.crease_normal.into(),
            progress: g.progress,
            env: g.env,
            max_flap_depth: g.max_flap_depth,
            flat_poly: g.flat_poly.into_iter().map(Into::into).collect(),
            rev_poly: g.rev_poly.into_iter().map(Into::into).collect(),
            flap_poly: g.flap_poly.into_iter().map(Into::into).collect(),
            r00: g.r00,
            r01: g.r01,
            r10: g.r10,
            r11: g.r11,
            blur_ox: g.blur_ox,
            blur_oy: g.blur_oy,
            has_motion_blur: g.has_motion_blur,
            is_right_turn,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct FfiSpringResult {
    pub kind: FfiSpringOutcomeKind,
    pub dest_slot_index: u32,
    pub crossed_threshold: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiReaderSettings {
    pub paper_texture: bool,
    pub warmth: f32,
    pub brightness: f32,
    pub contrast_boost: bool,
    pub gutter_shadow: f32,
    pub sound_enabled: bool,
    pub auto_crop: bool,
    pub edge_tap_turn: bool,
    pub volume_turn: bool,
    pub haptics: bool,
    pub keep_awake: bool,
}

impl From<ReaderSettings> for FfiReaderSettings {
    fn from(s: ReaderSettings) -> Self {
        Self {
            paper_texture: s.paper_texture,
            warmth: s.warmth,
            brightness: s.brightness,
            contrast_boost: s.contrast_boost,
            gutter_shadow: s.gutter_shadow,
            sound_enabled: s.sound_enabled,
            auto_crop: s.auto_crop,
            edge_tap_turn: s.edge_tap_turn,
            volume_turn: s.volume_turn,
            haptics: s.haptics,
            keep_awake: s.keep_awake,
        }
    }
}

impl From<FfiReaderSettings> for ReaderSettings {
    fn from(s: FfiReaderSettings) -> Self {
        Self {
            paper_texture: s.paper_texture,
            warmth: s.warmth,
            brightness: s.brightness,
            contrast_boost: s.contrast_boost,
            gutter_shadow: s.gutter_shadow,
            sound_enabled: s.sound_enabled,
            auto_crop: s.auto_crop,
            edge_tap_turn: s.edge_tap_turn,
            volume_turn: s.volume_turn,
            haptics: s.haptics,
            keep_awake: s.keep_awake,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiHistoryEntry {
    pub id: String,
    pub title: String,
    pub format: FfiComicFormat,
    pub page_count: u32,
    pub last_page: u32,
    pub opened_once: bool,
    pub last_read_at_ms: i64,
    pub direction: FfiReadingDirection,
    pub cover_offset: bool,
    pub source_path: Option<String>,
    pub accent: FfiRgb,
    pub status: FfiComicStatus,
    pub progress: f32,
}

impl From<&HistoryEntry> for FfiHistoryEntry {
    fn from(h: &HistoryEntry) -> Self {
        Self {
            id: h.id.clone(),
            title: h.title.clone(),
            format: h.format.into(),
            page_count: h.page_count as u32,
            last_page: h.last_page as u32,
            opened_once: h.opened_once,
            last_read_at_ms: h.last_read_at_ms,
            direction: h.direction.into(),
            cover_offset: h.cover_offset,
            source_path: h.source_path.as_ref().map(|p| p.display().to_string()),
            accent: h.accent.unwrap_or(Rgb::DEFAULT_ACCENT).into(),
            status: h.status().into(),
            progress: h.progress_fraction(),
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiBookmark {
    pub comic_id: String,
    pub comic_title: String,
    pub page_index: u32,
    pub created_at_ms: i64,
}

impl From<&Bookmark> for FfiBookmark {
    fn from(b: &Bookmark) -> Self {
        Self {
            comic_id: b.comic_id.clone(),
            comic_title: b.comic_title.clone(),
            page_index: b.page_index as u32,
            created_at_ms: b.created_at_ms,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiReadingStats {
    pub total_reading_ms: u64,
    pub pages_read: u64,
    pub last_active_date: Option<String>,
    pub streak_days: u32,
    pub completed_count: u32,
}

impl FfiReadingStats {
    fn from_core(stats: &ReadingStats, completed: usize) -> Self {
        Self {
            total_reading_ms: stats.total_reading_ms,
            pages_read: stats.pages_read,
            last_active_date: stats.last_active_date.clone(),
            streak_days: stats.streak_days,
            completed_count: completed as u32,
        }
    }
}

// ---------------------------------------------------------------------------
// Objects
// ---------------------------------------------------------------------------

#[derive(uniffi::Object)]
pub struct FoldComicArchive {
    inner: Mutex<LoadedComic>,
    id: String,
    title: String,
    format: FfiComicFormat,
    source_path: Option<String>,
    accent: FfiRgb,
    pages: Vec<FfiPageMeta>,
}

impl FoldComicArchive {
    fn wrap(comic: LoadedComic) -> Arc<Self> {
        let id = comic.id.clone();
        let title = comic.title.clone();
        let format = comic.format.into();
        let source_path = comic.source_path.as_ref().map(|p| p.display().to_string());
        let accent = comic.accent.into();
        let pages = comic.pages.iter().copied().map(Into::into).collect();
        Arc::new(Self {
            inner: Mutex::new(comic),
            id,
            title,
            format,
            source_path,
            accent,
            pages,
        })
    }
}

#[uniffi::export]
impl FoldComicArchive {
    #[uniffi::constructor]
    pub fn open_sample(target_w: u32) -> Arc<Self> {
        Self::wrap(LoadedComic::open_sample(target_w))
    }

    #[uniffi::constructor]
    pub fn open_path(path: String) -> Result<Arc<Self>, FfiError> {
        let comic = LoadedComic::open_path(Path::new(&path))?;
        Ok(Self::wrap(comic))
    }

    #[uniffi::constructor]
    pub fn open_image_files(paths: Vec<String>, title: String) -> Result<Arc<Self>, FfiError> {
        let bufs: Vec<PathBuf> = paths.into_iter().map(PathBuf::from).collect();
        let comic = LoadedComic::open_image_files(bufs, title)?;
        Ok(Self::wrap(comic))
    }

    pub fn id(&self) -> String {
        self.id.clone()
    }

    pub fn title(&self) -> String {
        self.title.clone()
    }

    pub fn format(&self) -> FfiComicFormat {
        self.format
    }

    pub fn source_path(&self) -> Option<String> {
        self.source_path.clone()
    }

    pub fn accent(&self) -> FfiRgb {
        self.accent
    }

    pub fn pages(&self) -> Vec<FfiPageMeta> {
        self.pages.clone()
    }

    pub fn page_count(&self) -> u32 {
        self.pages.len() as u32
    }

    pub fn get_page(
        &self,
        page_index: u32,
        target_w: u32,
        contrast_boost: bool,
    ) -> Option<FfiRgbaPage> {
        let mut guard = self.inner.lock().ok()?;
        let page = guard.get_page(page_index as usize, target_w)?;
        let out = if contrast_boost {
            page.apply_oled_contrast_boost()
        } else {
            page
        };
        Some(out.into())
    }

    pub fn get_crop_box(&self, page_index: u32, target_w: u32) -> FfiNormRect {
        let mut guard = match self.inner.lock() {
            Ok(g) => g,
            Err(_) => return NormRect::FULL.into(),
        };
        guard.get_crop_box(page_index as usize, target_w).into()
    }

    pub fn cached_count(&self) -> u32 {
        self.inner
            .lock()
            .map(|g| g.cached_count() as u32)
            .unwrap_or(0)
    }
}

#[derive(uniffi::Object)]
pub struct FoldCurlEngine {
    inner: Mutex<CurlState>,
}

#[uniffi::export]
impl FoldCurlEngine {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            inner: Mutex::new(CurlState::default()),
        })
    }

    pub fn is_busy(&self) -> bool {
        self.inner.lock().map(|s| s.is_busy()).unwrap_or(false)
    }

    pub fn is_active(&self) -> bool {
        self.inner.lock().map(|s| s.active).unwrap_or(false)
    }

    pub fn is_animating(&self) -> bool {
        self.inner.lock().map(|s| s.animating).unwrap_or(false)
    }

    pub fn is_right_turn(&self) -> bool {
        self.inner
            .lock()
            .map(|s| s.turn_side == TurnSide::Right)
            .unwrap_or(true)
    }

    pub fn dest_slot_index(&self) -> u32 {
        self.inner
            .lock()
            .map(|s| s.dest_slot_index as u32)
            .unwrap_or(0)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn begin_drag(
        &self,
        slot_index: u32,
        slot_count: u32,
        delta: i32,
        grab_y: f32,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        direction: FfiReadingDirection,
    ) -> bool {
        let mut s = match self.inner.lock() {
            Ok(g) => g,
            Err(_) => return false,
        };
        let ok = s.begin_turn(
            slot_index as usize,
            slot_count as usize,
            delta as isize,
            Some(grab_y),
            page_w,
            page_h,
            is_dual,
            direction.into(),
        );
        if ok {
            s.active = true;
            s.animating = false;
        }
        ok
    }

    #[allow(clippy::too_many_arguments)]
    pub fn update_drag(
        &self,
        tip_x: f32,
        tip_y: f32,
        vel_x: f32,
        vel_y: f32,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        direction: FfiReadingDirection,
    ) -> bool {
        let mut s = match self.inner.lock() {
            Ok(g) => g,
            Err(_) => return false,
        };
        if !s.active {
            return false;
        }
        let cfg = s.geometry_config(page_w, page_h, is_dual, direction.into());
        let constrained = constrain_curl_point(
            tip_x,
            tip_y,
            s.anchor_x,
            s.anchor_y,
            cfg.spine_x,
            page_h,
            cfg.is_right_outer,
        );
        s.target_tip_x = constrained.x;
        s.target_tip_y = constrained.y;
        s.tip_x = constrained.x;
        s.tip_y = constrained.y;
        s.vel_x = vel_x;
        s.vel_y = vel_y;

        let progress =
            ((s.tip_x - s.anchor_x).abs() / (2.0 * page_w).max(1.0)).clamp(0.0, 1.0);
        if progress > 0.30 && !s.threshold_haptic_fired {
            s.threshold_haptic_fired = true;
            return true;
        }
        false
    }

    pub fn release_drag(&self, page_w: f32, is_dual: bool, direction: FfiReadingDirection) {
        if let Ok(mut s) = self.inner.lock() {
            s.release_drag(page_w, is_dual, direction.into());
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn trigger_animated_turn(
        &self,
        slot_index: u32,
        slot_count: u32,
        delta: i32,
        grab_y: Option<f32>,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        direction: FfiReadingDirection,
    ) -> bool {
        self.inner
            .lock()
            .map(|mut s| {
                s.trigger_animated_turn(
                    slot_index as usize,
                    slot_count as usize,
                    delta as isize,
                    grab_y,
                    page_w,
                    page_h,
                    is_dual,
                    direction.into(),
                )
            })
            .unwrap_or(false)
    }

    pub fn step_spring(
        &self,
        dt: f32,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        direction: FfiReadingDirection,
    ) -> FfiSpringResult {
        let mut s = match self.inner.lock() {
            Ok(g) => g,
            Err(_) => {
                return FfiSpringResult {
                    kind: FfiSpringOutcomeKind::Cancelled,
                    dest_slot_index: 0,
                    crossed_threshold: false,
                }
            }
        };
        let outcome = s.step_spring(dt, page_w, page_h, is_dual, direction.into());
        let mut crossed = false;
        let progress = ((s.tip_x - s.anchor_x).abs() / (2.0 * page_w).max(1.0)).clamp(0.0, 1.0);
        if s.active && progress > 0.30 && !s.threshold_haptic_fired {
            s.threshold_haptic_fired = true;
            crossed = true;
        }
        match outcome {
            SpringOutcome::Running => FfiSpringResult {
                kind: FfiSpringOutcomeKind::Running,
                dest_slot_index: s.dest_slot_index as u32,
                crossed_threshold: crossed,
            },
            SpringOutcome::Commit(dest) => FfiSpringResult {
                kind: FfiSpringOutcomeKind::Commit,
                dest_slot_index: dest as u32,
                crossed_threshold: crossed,
            },
            SpringOutcome::Cancelled => FfiSpringResult {
                kind: FfiSpringOutcomeKind::Cancelled,
                dest_slot_index: 0,
                crossed_threshold: false,
            },
        }
    }

    pub fn compute_frame(
        &self,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        direction: FfiReadingDirection,
    ) -> Option<FfiCurlFrame> {
        let s = self.inner.lock().ok()?;
        let is_right = s.turn_side == TurnSide::Right;
        s.compute_frame(page_w, page_h, is_dual, direction.into())
            .map(|g| FfiCurlFrame::from_core(g, is_right))
    }

    pub fn cancel(&self) {
        if let Ok(mut s) = self.inner.lock() {
            s.cancel();
        }
    }
}

#[derive(uniffi::Object)]
pub struct FoldStateStore {
    state_path: PathBuf,
    inner: Mutex<PersistedState>,
}

#[uniffi::export]
impl FoldStateStore {
    #[uniffi::constructor]
    pub fn load(path: String) -> Arc<Self> {
        let p = PathBuf::from(path);
        let state = PersistedState::load_or_default(&p);
        Arc::new(Self {
            state_path: p,
            inner: Mutex::new(state),
        })
    }

    pub fn save(&self) -> Result<(), FfiError> {
        let guard = self.inner.lock().map_err(|_| FfiError::InvalidState {
            reason: "State lock poisoned".to_string(),
        })?;
        guard.save_to(&self.state_path).map_err(|e| FfiError::Io {
            reason: e.to_string(),
        })
    }

    pub fn get_settings(&self) -> FfiReaderSettings {
        self.inner
            .lock()
            .map(|g| g.settings.clone().into())
            .unwrap_or_else(|_| ReaderSettings::default().into())
    }

    pub fn update_settings(&self, settings: FfiReaderSettings) {
        if let Ok(mut g) = self.inner.lock() {
            g.settings = settings.into();
        }
    }

    pub fn get_view_mode(&self) -> FfiViewMode {
        self.inner
            .lock()
            .map(|g| g.view_mode.into())
            .unwrap_or(FfiViewMode::Auto)
    }

    pub fn set_view_mode(&self, mode: FfiViewMode) {
        if let Ok(mut g) = self.inner.lock() {
            g.view_mode = mode.into();
        }
    }

    pub fn get_direction(&self) -> FfiReadingDirection {
        self.inner
            .lock()
            .map(|g| g.direction.into())
            .unwrap_or(FfiReadingDirection::Ltr)
    }

    pub fn set_direction(&self, dir: FfiReadingDirection) {
        if let Ok(mut g) = self.inner.lock() {
            g.direction = dir.into();
        }
    }

    pub fn filtered_history(
        &self,
        filter: FfiLibraryFilter,
        query: String,
        sort: FfiSortMode,
    ) -> Vec<FfiHistoryEntry> {
        let guard = match self.inner.lock() {
            Ok(g) => g,
            Err(_) => return Vec::new(),
        };
        guard
            .filtered_history(filter.into(), &query, sort.into())
            .into_iter()
            .map(Into::into)
            .collect()
    }

    #[allow(clippy::too_many_arguments)]
    pub fn upsert_comic_entry(
        &self,
        id: String,
        title: String,
        format: FfiComicFormat,
        page_count: u32,
        source_path: Option<String>,
        accent: FfiRgb,
        direction: FfiReadingDirection,
        cover_offset: bool,
    ) {
        let Ok(mut g) = self.inner.lock() else {
            return;
        };
        let now_ms = Local::now().timestamp_millis();
        if let Some(existing) = g.history.iter_mut().find(|h| h.id == id) {
            existing.title = title;
            existing.format = format.into();
            existing.page_count = page_count as usize;
            existing.source_path = source_path.map(PathBuf::from);
            existing.accent = Some(accent.into());
            existing.last_read_at_ms = now_ms;
        } else {
            g.history.insert(
                0,
                HistoryEntry {
                    id,
                    title,
                    format: format.into(),
                    page_count: page_count as usize,
                    last_page: 0,
                    opened_once: false,
                    last_read_at_ms: now_ms,
                    direction: direction.into(),
                    cover_offset,
                    source_path: source_path.map(PathBuf::from),
                    accent: Some(accent.into()),
                },
            );
        }
    }

    pub fn remove_history_entry(&self, comic_id: String) {
        if let Ok(mut g) = self.inner.lock() {
            g.history.retain(|h| h.id != comic_id);
            g.bookmarks.retain(|b| b.comic_id != comic_id);
            g.read_later.retain(|id| id != &comic_id);
        }
    }

    pub fn toggle_cover_offset(&self, comic_id: String) -> bool {
        let Ok(mut g) = self.inner.lock() else {
            return false;
        };
        if let Some(entry) = g.history.iter_mut().find(|h| h.id == comic_id) {
            entry.cover_offset = !entry.cover_offset;
            return entry.cover_offset;
        }
        false
    }

    pub fn record_page_progress(
        &self,
        comic_id: String,
        page_index: u32,
        direction: FfiReadingDirection,
    ) {
        if let Ok(mut g) = self.inner.lock() {
            g.record_page_progress(&comic_id, page_index as usize, direction.into());
        }
    }

    pub fn add_reading_duration(&self, duration_ms: u64) {
        if let Ok(mut g) = self.inner.lock() {
            g.stats.total_reading_ms = g.stats.total_reading_ms.saturating_add(duration_ms);
        }
    }

    pub fn get_bookmarks(&self) -> Vec<FfiBookmark> {
        self.inner
            .lock()
            .map(|g| g.bookmarks.iter().map(Into::into).collect())
            .unwrap_or_default()
    }

    pub fn has_bookmark(&self, comic_id: String, page_index: u32) -> bool {
        self.inner
            .lock()
            .map(|g| g.has_bookmark(&comic_id, page_index as usize))
            .unwrap_or(false)
    }

    pub fn toggle_bookmark(&self, comic_id: String, comic_title: String, page_index: u32) -> bool {
        self.inner
            .lock()
            .map(|mut g| g.toggle_bookmark(&comic_id, &comic_title, page_index as usize))
            .unwrap_or(false)
    }

    pub fn get_read_later_ids(&self) -> Vec<String> {
        self.inner
            .lock()
            .map(|g| g.read_later.clone())
            .unwrap_or_default()
    }

    pub fn is_in_read_later(&self, comic_id: String) -> bool {
        self.inner
            .lock()
            .map(|g| g.is_in_read_later(&comic_id))
            .unwrap_or(false)
    }

    pub fn toggle_read_later(&self, comic_id: String) -> bool {
        self.inner
            .lock()
            .map(|mut g| g.toggle_read_later(&comic_id))
            .unwrap_or(false)
    }

    pub fn get_stats(&self) -> FfiReadingStats {
        self.inner
            .lock()
            .map(|g| FfiReadingStats::from_core(&g.stats, g.completed_count()))
            .unwrap_or(FfiReadingStats {
                total_reading_ms: 0,
                pages_read: 0,
                last_active_date: None,
                streak_days: 0,
                completed_count: 0,
            })
    }

    pub fn reset_stats(&self) {
        if let Ok(mut g) = self.inner.lock() {
            g.stats = ReadingStats::default();
        }
    }
}

// ---------------------------------------------------------------------------
// Top-level helper functions
// ---------------------------------------------------------------------------

#[uniffi::export]
pub fn ffi_resolve_effective_dual(view_mode: FfiViewMode, viewport_w: f32, viewport_h: f32) -> bool {
    resolve_effective_dual(view_mode.into(), viewport_w, viewport_h)
}

#[uniffi::export]
pub fn ffi_build_virtual_slots(
    pages: Vec<FfiPageMeta>,
    is_dual: bool,
    is_webtoon: bool,
    direction: FfiReadingDirection,
    cover_offset: bool,
) -> Vec<FfiSpreadSlot> {
    let core_pages: Vec<PageMeta> = pages.into_iter().map(Into::into).collect();
    let dir: ReadingDirection = direction.into();
    let total = core_pages.len();
    build_virtual_slots(&core_pages, is_dual, is_webtoon, dir, cover_offset)
        .into_iter()
        .map(|slot| FfiSpreadSlot::from_core(slot, total, dir))
        .collect()
}

#[uniffi::export]
pub fn ffi_find_slot_for_page(slots: Vec<FfiSpreadSlot>, page_index: u32) -> u32 {
    let core_slots: Vec<SpreadSlot> = slots.iter().map(FfiSpreadSlot::to_core).collect();
    find_slot_for_page(&core_slots, page_index as usize) as u32
}

#[uniffi::export]
pub fn ffi_generate_paper_texture(size: u32) -> FfiRgbaPage {
    generate_paper_texture(size).into()
}

#[uniffi::export]
pub fn ffi_synthesize_paper_rustle(sample_rate: u32, intensity: f32) -> Vec<f32> {
    synthesize_paper_rustle(sample_rate, intensity)
}

#[uniffi::export]
pub fn ffi_format_duration(ms: u64) -> String {
    format_duration(ms)
}

#[uniffi::export]
pub fn ffi_relative_time(now_ms: i64, ts_ms: i64) -> String {
    relative_time(now_ms, ts_ms)
}

#[uniffi::export]
pub fn ffi_sample_id() -> String {
    SAMPLE_ID.to_string()
}

#[uniffi::export]
pub fn ffi_sample_title() -> String {
    SAMPLE_TITLE.to_string()
}

#[uniffi::export]
pub fn ffi_zoom_level() -> f32 {
    ZOOM_LEVEL
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ffi_sample_archive_and_slots_work() {
        let archive = FoldComicArchive::open_sample(320);
        assert_eq!(archive.page_count(), 4);
        let page = archive.get_page(0, 320, false).expect("sample page 0");
        assert_eq!(page.width, 320);
        let boosted = archive.get_page(0, 320, true).expect("boosted page 0");
        assert_eq!(boosted.pixels.len(), page.pixels.len());

        let slots = ffi_build_virtual_slots(
            archive.pages(),
            true,
            false,
            FfiReadingDirection::Ltr,
            true,
        );
        assert!(!slots.is_empty());
        assert_eq!(ffi_find_slot_for_page(slots, 0), 0);
    }

    #[test]
    fn ffi_curl_engine_commits_turn() {
        let engine = FoldCurlEngine::new();
        assert!(engine.trigger_animated_turn(
            0,
            3,
            1,
            Some(300.0),
            400.0,
            600.0,
            true,
            FfiReadingDirection::Ltr
        ));
        let mut final_kind = FfiSpringOutcomeKind::Running;
        for _ in 0..240 {
            let res = engine.step_spring(0.016, 400.0, 600.0, true, FfiReadingDirection::Ltr);
            final_kind = res.kind;
            if final_kind != FfiSpringOutcomeKind::Running {
                assert_eq!(res.dest_slot_index, 1);
                break;
            }
        }
        assert_eq!(final_kind, FfiSpringOutcomeKind::Commit);
    }
}
