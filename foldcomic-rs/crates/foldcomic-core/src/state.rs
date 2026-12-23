use crate::types::{
    natural_cmp, ComicFormat, ComicStatus, LibraryFilter, ReadingDirection, Rgb, SortMode, ViewMode,
    SAMPLE_ID, SAMPLE_TITLE,
};
use chrono::Local;
use serde::{Deserialize, Serialize};
use std::cmp::Ordering;
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct ReaderSettings {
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

impl Default for ReaderSettings {
    fn default() -> Self {
        Self {
            paper_texture: false,
            warmth: 0.0,
            brightness: 100.0,
            contrast_boost: false,
            gutter_shadow: 65.0,
            sound_enabled: false,
            auto_crop: false,
            edge_tap_turn: true,
            volume_turn: true,
            haptics: true,
            keep_awake: true,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HistoryEntry {
    pub id: String,
    pub title: String,
    pub format: ComicFormat,
    pub page_count: usize,
    pub last_page: usize,
    pub opened_once: bool,
    pub last_read_at_ms: i64,
    pub direction: ReadingDirection,
    pub cover_offset: bool,
    #[serde(default)]
    pub source_path: Option<PathBuf>,
    #[serde(default)]
    pub accent: Option<Rgb>,
}

impl HistoryEntry {
    pub fn status(&self) -> ComicStatus {
        if self.page_count > 0 && self.last_page + 1 >= self.page_count && self.opened_once {
            ComicStatus::Done
        } else if self.opened_once && self.last_page > 0 {
            ComicStatus::Reading
        } else {
            ComicStatus::Unread
        }
    }

    pub fn progress_fraction(&self) -> f32 {
        if self.page_count == 0 || !self.opened_once {
            return 0.0;
        }
        if self.page_count == 1 {
            return 1.0;
        }
        ((self.last_page + 1) as f32 / self.page_count as f32).clamp(0.0, 1.0)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Bookmark {
    pub comic_id: String,
    pub comic_title: String,
    pub page_index: usize,
    pub created_at_ms: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ReadingStats {
    pub total_reading_ms: u64,
    pub pages_read: u64,
    pub last_active_date: Option<String>,
    pub streak_days: u32,
}

impl ReadingStats {
    pub fn touch_streak(&mut self, today: &str, yesterday: &str) {
        if self.last_active_date.as_deref() == Some(today) {
            return;
        }
        if self.last_active_date.as_deref() == Some(yesterday) {
            self.streak_days = self.streak_days.saturating_add(1);
        } else {
            self.streak_days = 1;
        }
        self.last_active_date = Some(today.to_string());
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct PersistedState {
    pub settings: ReaderSettings,
    pub history: Vec<HistoryEntry>,
    pub bookmarks: Vec<Bookmark>,
    pub read_later: Vec<String>,
    pub stats: ReadingStats,
    pub view_mode: ViewMode,
    pub direction: ReadingDirection,
}

impl Default for PersistedState {
    fn default() -> Self {
        let mut s = Self {
            settings: ReaderSettings::default(),
            history: Vec::new(),
            bookmarks: Vec::new(),
            read_later: Vec::new(),
            stats: ReadingStats::default(),
            view_mode: ViewMode::Auto,
            direction: ReadingDirection::Ltr,
        };
        s.ensure_sample_in_history(4);
        s
    }
}

impl PersistedState {
    pub fn ensure_sample_in_history(&mut self, sample_page_count: usize) {
        if !self.history.iter().any(|h| h.id == SAMPLE_ID) {
            self.history.insert(
                0,
                HistoryEntry {
                    id: SAMPLE_ID.to_string(),
                    title: SAMPLE_TITLE.to_string(),
                    format: ComicFormat::Vector,
                    page_count: sample_page_count,
                    last_page: 0,
                    opened_once: false,
                    last_read_at_ms: Local::now().timestamp_millis(),
                    direction: ReadingDirection::Ltr,
                    cover_offset: false,
                    source_path: None,
                    accent: Some(Rgb::DEFAULT_ACCENT),
                },
            );
        }
    }

    pub fn load_or_default(path: &Path) -> Self {
        let mut state: Self = fs::read_to_string(path)
            .ok()
            .and_then(|raw| serde_json::from_str(&raw).ok())
            .unwrap_or_default();
        state.ensure_sample_in_history(4);
        state
    }

    pub fn save_to(&self, path: &Path) -> std::io::Result<()> {
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        let json = serde_json::to_string_pretty(self)
            .map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidData, e))?;
        fs::write(path, json)
    }

    pub fn filtered_history(
        &self,
        filter: LibraryFilter,
        query: &str,
        sort: SortMode,
    ) -> Vec<&HistoryEntry> {
        let q = query.trim().to_ascii_lowercase();
        let mut items: Vec<&HistoryEntry> = self
            .history
            .iter()
            .filter(|h| match filter {
                LibraryFilter::All => true,
                LibraryFilter::Reading => h.status() == ComicStatus::Reading,
                LibraryFilter::Unread => h.status() == ComicStatus::Unread,
                LibraryFilter::Done => h.status() == ComicStatus::Done,
            })
            .filter(|h| q.is_empty() || h.title.to_ascii_lowercase().contains(&q))
            .collect();

        items.sort_by(|a, b| match sort {
            SortMode::Recent => b.last_read_at_ms.cmp(&a.last_read_at_ms),
            SortMode::Title => natural_cmp(&a.title, &b.title),
            SortMode::Progress => b
                .progress_fraction()
                .partial_cmp(&a.progress_fraction())
                .unwrap_or(Ordering::Equal),
        });
        items
    }

    pub fn toggle_read_later(&mut self, comic_id: &str) -> bool {
        if let Some(pos) = self.read_later.iter().position(|id| id == comic_id) {
            self.read_later.remove(pos);
            false
        } else {
            self.read_later.insert(0, comic_id.to_string());
            true
        }
    }

    pub fn is_in_read_later(&self, comic_id: &str) -> bool {
        self.read_later.iter().any(|id| id == comic_id)
    }

    pub fn has_bookmark(&self, comic_id: &str, page_index: usize) -> bool {
        self.bookmarks
            .iter()
            .any(|b| b.comic_id == comic_id && b.page_index == page_index)
    }

    pub fn toggle_bookmark(&mut self, comic_id: &str, comic_title: &str, page_index: usize) -> bool {
        if let Some(pos) = self
            .bookmarks
            .iter()
            .position(|b| b.comic_id == comic_id && b.page_index == page_index)
        {
            self.bookmarks.remove(pos);
            false
        } else {
            self.bookmarks.insert(
                0,
                Bookmark {
                    comic_id: comic_id.to_string(),
                    comic_title: comic_title.to_string(),
                    page_index,
                    created_at_ms: Local::now().timestamp_millis(),
                },
            );
            true
        }
    }

    pub fn record_page_progress(
        &mut self,
        comic_id: &str,
        page_index: usize,
        direction: ReadingDirection,
    ) {
        let now = Local::now();
        let today = now.format("%Y-%m-%d").to_string();
        let yesterday = (now - chrono::Duration::days(1))
            .format("%Y-%m-%d")
            .to_string();
        let now_ms = now.timestamp_millis();

        if let Some(entry) = self.history.iter_mut().find(|h| h.id == comic_id) {
            if entry.last_page != page_index || !entry.opened_once {
                self.stats.pages_read = self.stats.pages_read.saturating_add(1);
                self.stats.touch_streak(&today, &yesterday);
            }
            entry.opened_once = true;
            entry.last_page = page_index.min(entry.page_count.saturating_sub(1));
            entry.last_read_at_ms = now_ms;
            entry.direction = direction;
        }
    }

    pub fn completed_count(&self) -> usize {
        self.history
            .iter()
            .filter(|h| h.status() == ComicStatus::Done)
            .count()
    }
}
