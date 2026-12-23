use chrono::Local;
use eframe::egui::{
    self, Align, Align2, Color32, ColorImage, Rounding, FontId, Key, Layout, Margin, Mesh,
    Pos2, Rect, RichText, Sense, Shape, Stroke, TextureHandle, TextureOptions, Vec2,
};
use foldcomic_core::{
    build_virtual_slots, dual_flap_uv, find_slot_for_page, format_duration,
    generate_paper_texture, relative_time, resolve_effective_dual, ComicStatus,
    CurlFrameGeometry, CurlState, HistoryEntry, LibraryFilter, LoadedComic, NormRect, PageHalf,
    PageRef, PersistedState, Point2D, ReadingDirection, Rgb, RgbaPage, SortMode, SpreadSlot,
    SpringOutcome, TurnSide, ViewMode, SAMPLE_ID, ZOOM_LEVEL,
};
use std::collections::HashMap;
use std::f32::consts::PI;
use std::path::PathBuf;
use std::time::Instant;

// OLED AMOLED palette matching FOLDCOMIC_(7)-l9rf5h.html
const BG_OLED: Color32 = Color32::from_rgb(0, 0, 0);
const SURFACE: Color32 = Color32::from_rgb(17, 18, 22);
const SURFACE_ELEV: Color32 = Color32::from_rgb(24, 26, 32);
const SURFACE_BORDER: Color32 = Color32::from_rgba_premultiplied(255, 255, 255, 22);
const TEXT_PRIMARY: Color32 = Color32::from_rgb(245, 245, 247);
const TEXT_MUTED: Color32 = Color32::from_rgb(147, 149, 161);
const TEXT_DIM: Color32 = Color32::from_rgb(92, 94, 106);
const STATUS_DONE: Color32 = Color32::from_rgb(46, 178, 108);
const DANGER: Color32 = Color32::from_rgb(235, 94, 85);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum MainTab {
    Library,
    Saved,
    Stats,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum SavedTab {
    Bookmarks,
    ReadLater,
}

struct Toast {
    message: String,
    is_error: bool,
    expires_at: Instant,
}

pub struct FoldComicApp {
    state_path: PathBuf,
    persisted: PersistedState,
    main_tab: MainTab,
    saved_tab: SavedTab,
    search_open: bool,
    search_query: String,
    filter_mode: LibraryFilter,
    sort_mode: SortMode,

    // Active reader state
    active_comic: Option<LoadedComic>,
    slots: Vec<SpreadSlot>,
    slot_index: usize,
    last_dual_effective: bool,
    bars_visible: bool,
    settings_open: bool,
    import_modal_open: bool,
    import_path_input: String,
    jump_modal_open: bool,
    jump_page_input: String,
    cover_menu_id: Option<String>,
    reading_session_start: Option<Instant>,

    // Curl physics & gestures
    curl: CurlState,
    drag_grabbed: bool,
    last_frame_time: Instant,
    zoom_scale: f32,
    pan_offset: Vec2,
    last_click_time: Option<Instant>,
    webtoon_zoom: f32,

    // GPU textures
    sample_cover_tex: Option<TextureHandle>,
    page_textures: HashMap<(String, usize, bool), TextureHandle>,
    paper_texture: Option<TextureHandle>,
    accent: Rgb,
    toasts: Vec<Toast>,
}

impl FoldComicApp {
    pub fn new(cc: &eframe::CreationContext<'_>) -> Self {
        let mut visuals = egui::Visuals::dark();
        visuals.panel_fill = BG_OLED;
        visuals.window_fill = SURFACE_ELEV;
        visuals.extreme_bg_color = BG_OLED;
        visuals.override_text_color = Some(TEXT_PRIMARY);
        cc.egui_ctx.set_visuals(visuals);

        let state_path = dirs::config_dir()
            .unwrap_or_else(|| PathBuf::from("."))
            .join("foldcomic")
            .join("state.json");
        let persisted = PersistedState::load_or_default(&state_path);

        let mut app = Self {
            state_path,
            persisted,
            main_tab: MainTab::Library,
            saved_tab: SavedTab::Bookmarks,
            search_open: false,
            search_query: String::new(),
            filter_mode: LibraryFilter::All,
            sort_mode: SortMode::Recent,
            active_comic: None,
            slots: Vec::new(),
            slot_index: 0,
            last_dual_effective: true,
            bars_visible: true,
            settings_open: false,
            import_modal_open: false,
            import_path_input: String::new(),
            jump_modal_open: false,
            jump_page_input: String::new(),
            cover_menu_id: None,
            reading_session_start: None,
            curl: CurlState::default(),
            drag_grabbed: false,
            last_frame_time: Instant::now(),
            zoom_scale: 1.0,
            pan_offset: Vec2::ZERO,
            last_click_time: None,
            webtoon_zoom: 1.0,
            sample_cover_tex: None,
            page_textures: HashMap::new(),
            paper_texture: None,
            accent: Rgb::DEFAULT_ACCENT,
            toasts: Vec::new(),
        };

        // Pre-warm the built-in FOLDLINE #01 cover thumbnail and paper grain overlay
        let mut sample = LoadedComic::open_sample(420);
        if let Some(cover) = sample.get_page(0, 420) {
            app.accent = sample.accent;
            app.sample_cover_tex = Some(upload_rgba_texture(
                &cc.egui_ctx,
                "foldline_cover",
                &cover,
                TextureOptions::LINEAR,
            ));
        }
        let grain = generate_paper_texture(128);
        app.paper_texture = Some(upload_rgba_texture(
            &cc.egui_ctx,
            "paper_grain",
            &grain,
            TextureOptions::LINEAR_REPEAT,
        ));

        app
    }

    fn accent_color(&self) -> Color32 {
        Color32::from_rgb(self.accent.r, self.accent.g, self.accent.b)
    }

    fn push_toast(&mut self, message: impl Into<String>, is_error: bool) {
        self.toasts.push(Toast {
            message: message.into(),
            is_error,
            expires_at: Instant::now() + std::time::Duration::from_secs(3),
        });
    }

    fn save_state(&self) {
        let _ = self.persisted.save_to(&self.state_path);
    }

    fn flush_reading_time(&mut self) {
        if let Some(start) = self.reading_session_start.take() {
            let elapsed_ms = start.elapsed().as_millis() as u64;
            if elapsed_ms > 250 {
                self.persisted.stats.total_reading_ms = self
                    .persisted
                    .stats
                    .total_reading_ms
                    .saturating_add(elapsed_ms);
                self.save_state();
            }
            if self.active_comic.is_some() {
                self.reading_session_start = Some(Instant::now());
            }
        }
    }

    fn open_sample(&mut self, start_page: usize) {
        let comic = LoadedComic::open_sample(960);
        self.activate_comic(comic, start_page);
    }

    fn open_path(&mut self, path: PathBuf, start_page: Option<usize>) {
        match LoadedComic::open_path(&path) {
            Ok(comic) => {
                let id = comic.id.clone();
                let title = comic.title.clone();
                let count = comic.pages.len();
                let fmt = comic.format;
                let accent = comic.accent;
                let canon = comic.source_path.clone();

                let resume = if let Some(entry) = self.persisted.history.iter_mut().find(|h| h.id == id) {
                    entry.page_count = count;
                    entry.source_path = canon;
                    entry.accent = Some(accent);
                    entry.last_page
                } else {
                    self.persisted.history.insert(
                        0,
                        HistoryEntry {
                            id: id.clone(),
                            title: title.clone(),
                            format: fmt,
                            page_count: count,
                            last_page: 0,
                            opened_once: true,
                            last_read_at_ms: Local::now().timestamp_millis(),
                            direction: self.persisted.direction,
                            cover_offset: false,
                            source_path: canon,
                            accent: Some(accent),
                        },
                    );
                    0
                };
                self.save_state();
                self.push_toast(format!("Opened {title} ({count} pages)"), false);
                self.activate_comic(comic, start_page.unwrap_or(resume));
            }
            Err(err) => {
                self.push_toast(format!("Import failed: {err}"), true);
            }
        }
    }

    fn activate_comic(&mut self, comic: LoadedComic, start_page: usize) {
        self.accent = comic.accent;
        if let Some(entry) = self.persisted.history.iter().find(|h| h.id == comic.id) {
            self.persisted.direction = entry.direction;
        }
        self.page_textures.clear();
        self.curl.cancel();
        self.zoom_scale = 1.0;
        self.pan_offset = Vec2::ZERO;
        self.webtoon_zoom = 1.0;
        self.settings_open = false;
        self.bars_visible = true;
        self.active_comic = Some(comic);
        self.rebuild_slots(Some(start_page));
        self.persist_current_progress();
        self.reading_session_start = Some(Instant::now());
    }

    fn return_home(&mut self) {
        self.flush_reading_time();
        self.reading_session_start = None;
        self.curl.cancel();
        self.settings_open = false;
        self.active_comic = None;
        self.page_textures.clear();
        self.save_state();
    }

    fn active_cover_offset(&self) -> bool {
        let Some(comic) = &self.active_comic else {
            return false;
        };
        self.persisted
            .history
            .iter()
            .find(|h| h.id == comic.id)
            .map(|h| h.cover_offset)
            .unwrap_or(false)
    }

    fn rebuild_slots(&mut self, target_page: Option<usize>) {
        let Some(comic) = &self.active_comic else {
            self.slots.clear();
            return;
        };
        let prev_page = target_page.unwrap_or_else(|| {
            self.slots
                .get(self.slot_index)
                .map(|s| s.primary_page_index(self.persisted.direction))
                .unwrap_or(0)
        });
        let is_webtoon = self.persisted.view_mode == ViewMode::Webtoon;
        let is_dual = self.last_dual_effective && !is_webtoon;
        let cover_offset = self.active_cover_offset();
        self.slots = build_virtual_slots(
            &comic.pages,
            is_dual,
            is_webtoon,
            self.persisted.direction,
            cover_offset,
        );
        self.slot_index = find_slot_for_page(&self.slots, prev_page)
            .min(self.slots.len().saturating_sub(1));
    }

    fn persist_current_progress(&mut self) {
        let Some(comic) = &self.active_comic else {
            return;
        };
        let page_idx = self
            .slots
            .get(self.slot_index)
            .map(|s| s.primary_page_index(self.persisted.direction))
            .unwrap_or(0);
        self.persisted
            .record_page_progress(&comic.id, page_idx, self.persisted.direction);
        self.save_state();
    }

    fn ensure_page_texture(
        &mut self,
        ctx: &egui::Context,
        page_index: usize,
    ) -> Option<TextureHandle> {
        let boost = self.persisted.settings.contrast_boost;
        let comic = self.active_comic.as_mut()?;
        let key = (comic.id.clone(), page_index, boost);
        if let Some(tex) = self.page_textures.get(&key) {
            return Some(tex.clone());
        }
        let page = comic.get_page(page_index, 960)?;
        let processed = if boost {
            page.apply_oled_contrast_boost()
        } else {
            page
        };
        let handle = upload_rgba_texture(
            ctx,
            &format!("page_{}_{}_{}", key.0, page_index, boost),
            &processed,
            TextureOptions::LINEAR,
        );
        self.page_textures.insert(key, handle.clone());
        Some(handle)
    }

    fn get_crop_rect(&mut self, page_index: usize) -> NormRect {
        if !self.persisted.settings.auto_crop {
            return NormRect::FULL;
        }
        self.active_comic
            .as_mut()
            .map(|c| c.get_crop_box(page_index, 960))
            .unwrap_or(NormRect::FULL)
    }

    fn trigger_turn(&mut self, delta: isize, grab_local_y: Option<f32>, page_w: f32, page_h: f32) {
        if self.zoom_scale > 1.02 {
            return;
        }
        if self.curl.is_busy() {
            if self.curl.commit_target {
                let dest = self.curl.dest_slot_index;
                self.curl.cancel();
                self.slot_index = dest.min(self.slots.len().saturating_sub(1));
                self.persist_current_progress();
            } else {
                self.curl.cancel();
            }
        }
        let is_dual = self.last_dual_effective && self.persisted.view_mode != ViewMode::Webtoon;
        self.curl.trigger_animated_turn(
            self.slot_index,
            self.slots.len(),
            delta,
            grab_local_y,
            page_w,
            page_h,
            is_dual,
            self.persisted.direction,
        );
    }

    fn handle_dropped_files(&mut self, ctx: &egui::Context) {
        let dropped: Vec<PathBuf> = ctx.input(|i| {
            i.raw
                .dropped_files
                .iter()
                .filter_map(|f| f.path.clone())
                .collect()
        });
        if let Some(first) = dropped.first() {
            self.open_path(first.clone(), None);
        }
    }

    fn handle_reader_keys(&mut self, ctx: &egui::Context, page_w: f32, page_h: f32) {
        if self.jump_modal_open || self.import_modal_open {
            if ctx.input(|i| i.key_pressed(Key::Escape)) {
                self.jump_modal_open = false;
                self.import_modal_open = false;
            }
            return;
        }
        let dir_mul = if self.persisted.direction == ReadingDirection::Rtl {
            -1
        } else {
            1
        };
        if ctx.input(|i| i.key_pressed(Key::Escape)) {
            if self.settings_open {
                self.settings_open = false;
            } else {
                self.return_home();
            }
            return;
        }
        if ctx.input(|i| i.key_pressed(Key::ArrowRight) || i.key_pressed(Key::D) || i.key_pressed(Key::Space) || i.key_pressed(Key::PageDown)) {
            self.trigger_turn(dir_mul, None, page_w, page_h);
        }
        if ctx.input(|i| i.key_pressed(Key::ArrowLeft) || i.key_pressed(Key::A) || i.key_pressed(Key::PageUp)) {
            self.trigger_turn(-dir_mul, None, page_w, page_h);
        }
        if ctx.input(|i| i.key_pressed(Key::B)) {
            self.toggle_current_bookmark();
        }
        if ctx.input(|i| i.key_pressed(Key::S)) {
            self.settings_open = !self.settings_open;
        }
        if ctx.input(|i| i.key_pressed(Key::G)) {
            self.jump_modal_open = true;
            let cur = self
                .slots
                .get(self.slot_index)
                .map(|s| s.primary_page_index(self.persisted.direction) + 1)
                .unwrap_or(1);
            self.jump_page_input = cur.to_string();
        }
        if ctx.input(|i| i.key_pressed(Key::F)) {
            self.persisted.view_mode = match self.persisted.view_mode {
                ViewMode::Dual => ViewMode::Single,
                _ => ViewMode::Dual,
            };
            self.rebuild_slots(None);
            self.save_state();
        }
    }

    fn toggle_current_bookmark(&mut self) {
        let Some(comic) = &self.active_comic else {
            return;
        };
        let pi = self
            .slots
            .get(self.slot_index)
            .map(|s| s.primary_page_index(self.persisted.direction))
            .unwrap_or(0);
        let added = self.persisted.toggle_bookmark(&comic.id, &comic.title, pi);
        self.save_state();
        self.push_toast(
            if added {
                format!("Bookmarked page {}", pi + 1)
            } else {
                format!("Removed bookmark on page {}", pi + 1)
            },
            false,
        );
    }

    fn render_main_shell(&mut self, ctx: &egui::Context) {
        egui::CentralPanel::default()
            .frame(egui::Frame::none().fill(BG_OLED))
            .show(ctx, |ui| {
                let avail = ui.available_rect_before_wrap();
                let scroll_rect = Rect::from_min_max(avail.min, Pos2::new(avail.max.x, avail.max.y - 78.0));
                ui.allocate_new_ui(egui::UiBuilder::new().max_rect(scroll_rect), |ui| {
                    egui::ScrollArea::vertical()
                        .auto_shrink([false, false])
                        .show(ui, |ui| {
                            let max_w = 1040.0_f32.min(ui.available_width() - 32.0).max(280.0);
                            let side_pad = ((ui.available_width() - max_w) * 0.5).max(16.0);
                            egui::Frame::none()
                                .inner_margin(Margin {
                                    left: side_pad,
                                    right: side_pad,
                                    top: 18.0,
                                    bottom: 96.0,
                                })
                                .show(ui, |ui| match self.main_tab {
                                    MainTab::Library => self.render_library_view(ui),
                                    MainTab::Saved => self.render_saved_view(ui),
                                    MainTab::Stats => self.render_stats_view(ui),
                                });
                        });
                });

                self.render_bottom_dock_and_fab(ui, avail);
            });
    }

    fn render_library_view(&mut self, ui: &mut egui::Ui) {
        let accent = self.accent_color();

        // Top bar
        ui.horizontal(|ui| {
            draw_brand_mark(ui.painter(), ui.cursor().min + Vec2::new(0.0, 2.0), accent);
            ui.add_space(32.0);
            ui.label(
                RichText::new("FOLDCOMIC")
                    .font(FontId::proportional(17.0))
                    .strong()
                    .color(TEXT_PRIMARY),
            );
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                let search_bg = if self.search_open {
                    Color32::from_rgba_unmultiplied(self.accent.r, self.accent.g, self.accent.b, 48)
                } else {
                    SURFACE
                };
                let btn = egui::Button::new(RichText::new("Search").size(12.5).color(TEXT_PRIMARY))
                    .fill(search_bg)
                    .stroke(Stroke::new(1.0_f32, SURFACE_BORDER))
                    .rounding(Rounding::same(99.0));
                if ui.add(btn).clicked() {
                    self.search_open = !self.search_open;
                    if !self.search_open {
                        self.search_query.clear();
                    }
                }
            });
        });

        ui.add_space(12.0);

        if self.search_open {
            egui::Frame::none()
                .fill(SURFACE)
                .stroke(Stroke::new(1.0_f32, Color32::from_white_alpha(38)))
                .rounding(Rounding::same(99.0))
                .inner_margin(Margin::symmetric(14.0, 8.0))
                .show(ui, |ui| {
                    ui.horizontal(|ui| {
                        let edit = egui::TextEdit::singleline(&mut self.search_query)
                            .hint_text("Search comics & manga...")
                            .frame(false)
                            .desired_width(ui.available_width() - 32.0);
                        ui.add(edit);
                        if ui.small_button("×").clicked() {
                            self.search_query.clear();
                        }
                    });
                });
            ui.add_space(12.0);
        }

        // Filter chips & sort pill
        ui.horizontal(|ui| {
            for (mode, label) in [
                (LibraryFilter::All, "All"),
                (LibraryFilter::Reading, "Reading"),
                (LibraryFilter::Unread, "Unread"),
                (LibraryFilter::Done, "Done"),
            ] {
                let active = self.filter_mode == mode;
                let btn = egui::Button::new(
                    RichText::new(label)
                        .size(12.5)
                        .strong()
                        .color(if active { Color32::WHITE } else { TEXT_MUTED }),
                )
                .fill(if active { accent } else { SURFACE })
                .stroke(Stroke::new(1.0_f32, if active { accent } else { SURFACE_BORDER }))
                .rounding(Rounding::same(99.0));
                if ui.add_sized([0.0, 32.0], btn).clicked() {
                    self.filter_mode = mode;
                }
            }

            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                let sort_btn = egui::Button::new(
                    RichText::new(format!("Sort: {}", self.sort_mode.label()))
                        .size(11.5)
                        .strong()
                        .color(TEXT_MUTED),
                )
                .fill(SURFACE)
                .stroke(Stroke::new(1.0_f32, SURFACE_BORDER))
                .rounding(Rounding::same(99.0));
                if ui.add_sized([0.0, 32.0], sort_btn).clicked() {
                    self.sort_mode = self.sort_mode.next();
                }
            });
        });

        ui.add_space(20.0);

        // Continue Reading Hero Card
        let hero_entry = self
            .persisted
            .history
            .iter()
            .max_by_key(|h| h.last_read_at_ms)
            .cloned();

        if let Some(hero) = hero_entry {
            ui.label(
                RichText::new("CONTINUE READING")
                    .size(11.0)
                    .strong()
                    .color(TEXT_MUTED),
            );
            ui.add_space(8.0);
            self.render_hero_card(ui, &hero);
            ui.add_space(24.0);
        }

        // My Library Shelf Grid
        let items: Vec<HistoryEntry> = self
            .persisted
            .filtered_history(self.filter_mode, &self.search_query, self.sort_mode)
            .into_iter()
            .cloned()
            .collect();

        ui.horizontal(|ui| {
            ui.label(
                RichText::new("MY LIBRARY")
                    .size(11.0)
                    .strong()
                    .color(TEXT_MUTED),
            );
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                ui.label(
                    RichText::new(format!("{} items", items.len()))
                        .size(11.5)
                        .color(TEXT_DIM),
                );
            });
        });
        ui.add_space(12.0);

        if items.is_empty() {
            render_empty_card(
                ui,
                "No matching comics",
                "Try clearing your filter or drop a .cbz / .zip / image folder onto the window.",
            );
            return;
        }

        let col_min_w = 158.0;
        let gap = 16.0;
        let cols = ((ui.available_width() + gap) / (col_min_w + gap))
            .floor()
            .max(1.0) as usize;
        let card_w = (ui.available_width() - gap * (cols.saturating_sub(1) as f32)) / cols as f32;

        for row in items.chunks(cols) {
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = gap;
                for item in row {
                    self.render_shelf_card(ui, item, card_w);
                }
            });
            ui.add_space(18.0);
        }
    }

    fn render_hero_card(&mut self, ui: &mut egui::Ui, hero: &HistoryEntry) {
        let accent = self.accent_color();
        let pct = (hero.progress_fraction() * 100.0).round() as u32;
        let frame_bg = Color32::from_rgb(
            17 + (self.accent.r as f32 * 0.08) as u8,
            18 + (self.accent.g as f32 * 0.08) as u8,
            22 + (self.accent.b as f32 * 0.08) as u8,
        );
        let stroke = Color32::from_rgba_unmultiplied(self.accent.r, self.accent.g, self.accent.b, 92);

        let resp = egui::Frame::none()
            .fill(frame_bg)
            .stroke(Stroke::new(1.0_f32, stroke))
            .rounding(Rounding::same(22.0))
            .inner_margin(Margin::same(16.0))
            .show(ui, |ui| {
                ui.horizontal(|ui| {
                    // Cover thumbnail
                    let (cover_rect, _) = ui.allocate_exact_size(Vec2::new(88.0, 132.0), Sense::hover());
                    self.paint_cover_thumb(ui.painter(), cover_rect, hero, 10.0);

                    ui.add_space(16.0);
                    ui.vertical(|ui| {
                        let eyebrow = if hero.opened_once { "PICK UP WHERE YOU LEFT OFF" } else { "BUILT-IN SHOWCASE" };
                        ui.label(RichText::new(eyebrow).size(10.5).strong().color(accent));
                        ui.add_space(4.0);
                        ui.label(
                            RichText::new(&hero.title)
                                .size(20.0)
                                .strong()
                                .color(TEXT_PRIMARY),
                        );
                        ui.add_space(4.0);
                        let sub = format!(
                            "{} · Page {} of {} · {}",
                            hero.format.as_str(),
                            (hero.last_page + 1).min(hero.page_count.max(1)),
                            hero.page_count,
                            relative_time(Local::now().timestamp_millis(), hero.last_read_at_ms)
                        );
                        ui.label(RichText::new(sub).size(12.5).color(TEXT_MUTED));
                        ui.add_space(12.0);
                        let btn = egui::Button::new(
                            RichText::new(if hero.opened_once { "Resume" } else { "Read Now" })
                                .size(13.0)
                                .strong()
                                .color(Color32::WHITE),
                        )
                        .fill(accent)
                        .rounding(Rounding::same(99.0));
                        if ui.add_sized([112.0, 36.0], btn).clicked() {
                            self.open_history_entry(hero, None);
                        }
                    });

                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        let (ring_rect, _) = ui.allocate_exact_size(Vec2::new(56.0, 56.0), Sense::hover());
                        paint_progress_ring(ui.painter(), ring_rect, hero.progress_fraction(), accent, pct);
                    });
                });
            });

        if resp.response.interact(Sense::click()).clicked() {
            self.open_history_entry(hero, None);
        }
    }

    fn render_shelf_card(&mut self, ui: &mut egui::Ui, item: &HistoryEntry, card_w: f32) {
        let accent = self.accent_color();
        let cover_h = card_w * 1.48;
        ui.allocate_ui(Vec2::new(card_w, cover_h + 48.0), |ui| {
            ui.vertical(|ui| {
                let (cover_rect, resp) =
                    ui.allocate_exact_size(Vec2::new(card_w, cover_h), Sense::click());
                self.paint_cover_thumb(ui.painter(), cover_rect, item, 12.0);

                // Status badge
                let (badge_txt, badge_bg) = match item.status() {
                    ComicStatus::Done => ("DONE", STATUS_DONE),
                    ComicStatus::Reading => ("READING", accent),
                    ComicStatus::Unread => ("NEW", Color32::from_rgba_unmultiplied(0, 0, 0, 190)),
                };
                let badge_rect = Rect::from_min_size(
                    Pos2::new(cover_rect.max.x - 62.0, cover_rect.min.y + 8.0),
                    Vec2::new(54.0, 19.0),
                );
                ui.painter().rect_filled(badge_rect, Rounding::same(99.0), badge_bg);
                ui.painter().text(
                    badge_rect.center(),
                    Align2::CENTER_CENTER,
                    badge_txt,
                    FontId::proportional(9.5),
                    Color32::WHITE,
                );

                // Progress bar along bottom edge
                let bar_bg = Rect::from_min_max(
                    Pos2::new(cover_rect.min.x, cover_rect.max.y - 3.5),
                    cover_rect.max,
                );
                ui.painter().rect_filled(bar_bg, Rounding::ZERO, Color32::from_black_alpha(150));
                let frac = item.progress_fraction();
                if frac > 0.0 {
                    let fill_rect = Rect::from_min_max(
                        bar_bg.min,
                        Pos2::new(bar_bg.min.x + bar_bg.width() * frac, bar_bg.max.y),
                    );
                    ui.painter().rect_filled(fill_rect, Rounding::ZERO, accent);
                }

                if resp.clicked() {
                    self.open_history_entry(item, None);
                }
                if resp.secondary_clicked() {
                    self.cover_menu_id = Some(item.id.clone());
                }

                ui.add_space(6.0);
                ui.label(
                    RichText::new(&item.title)
                        .size(12.5)
                        .strong()
                        .color(TEXT_PRIMARY),
                );
                ui.horizontal(|ui| {
                    ui.label(
                        RichText::new(format!(
                            "{}/{}",
                            (item.last_page + 1).min(item.page_count.max(1)),
                            item.page_count
                        ))
                        .size(11.0)
                        .color(TEXT_MUTED),
                    );
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        egui::Frame::none()
                            .stroke(Stroke::new(1.0_f32, SURFACE_BORDER))
                            .rounding(Rounding::same(4.0))
                            .inner_margin(Margin::symmetric(5.0, 1.0))
                            .show(ui, |ui| {
                                ui.label(
                                    RichText::new(item.format.as_str().to_uppercase())
                                        .size(9.0)
                                        .color(TEXT_MUTED),
                                );
                            });
                    });
                });
            });
        });
    }

    fn paint_cover_thumb(&self, painter: &egui::Painter, rect: Rect, item: &HistoryEntry, radius: f32) {
        if item.id == SAMPLE_ID {
            if let Some(tex) = &self.sample_cover_tex {
                painter.image(
                    tex.id(),
                    rect,
                    Rect::from_min_max(Pos2::ZERO, Pos2::new(1.0, 1.0)),
                    Color32::WHITE,
                );
                painter.rect_stroke(rect, Rounding::same(radius), Stroke::new(1.0_f32, SURFACE_BORDER));
                return;
            }
        }
        let col = item.accent.unwrap_or(Rgb::DEFAULT_ACCENT);
        painter.rect_filled(rect, Rounding::same(radius), Color32::from_rgb(col.r / 3 + 12, col.g / 3 + 12, col.b / 3 + 18));
        painter.rect_stroke(rect, Rounding::same(radius), Stroke::new(1.0_f32, SURFACE_BORDER));
        painter.text(
            rect.center(),
            Align2::CENTER_CENTER,
            item.format.as_str().to_uppercase(),
            FontId::proportional(13.0),
            TEXT_PRIMARY,
        );
    }

    fn render_saved_view(&mut self, ui: &mut egui::Ui) {
        let accent = self.accent_color();
        ui.label(RichText::new("SAVED").size(17.0).strong().color(TEXT_PRIMARY));
        ui.add_space(16.0);

        ui.horizontal(|ui| {
            let bm_count = self.persisted.bookmarks.len();
            let rl_count = self.persisted.read_later.len();
            for (tab, label) in [
                (SavedTab::Bookmarks, format!("Bookmarks ({bm_count})")),
                (SavedTab::ReadLater, format!("Read Later ({rl_count})")),
            ] {
                let active = self.saved_tab == tab;
                let btn = egui::Button::new(
                    RichText::new(label)
                        .size(12.5)
                        .strong()
                        .color(if active { Color32::WHITE } else { TEXT_MUTED }),
                )
                .fill(if active { accent } else { SURFACE })
                .stroke(Stroke::new(1.0_f32, if active { accent } else { SURFACE_BORDER }))
                .rounding(Rounding::same(99.0));
                if ui.add_sized([0.0, 34.0], btn).clicked() {
                    self.saved_tab = tab;
                }
            }
        });
        ui.add_space(18.0);

        match self.saved_tab {
            SavedTab::Bookmarks => {
                if self.persisted.bookmarks.is_empty() {
                    render_empty_card(
                        ui,
                        "No bookmarks yet",
                        "Tap the bookmark icon in the reader top bar (or press B) to save favorite panels.",
                    );
                    return;
                }
                let bms = self.persisted.bookmarks.clone();
                let mut remove_idx = None;
                let mut open_req = None;
                for (i, bm) in bms.iter().enumerate() {
                    egui::Frame::none()
                        .fill(SURFACE)
                        .stroke(Stroke::new(1.0_f32, SURFACE_BORDER))
                        .rounding(Rounding::same(14.0))
                        .inner_margin(Margin::same(12.0))
                        .show(ui, |ui| {
                            ui.horizontal(|ui| {
                                ui.vertical(|ui| {
                                    ui.label(RichText::new(&bm.comic_title).strong().color(TEXT_PRIMARY));
                                    ui.label(
                                        RichText::new(format!(
                                            "Page {} · {}",
                                            bm.page_index + 1,
                                            relative_time(Local::now().timestamp_millis(), bm.created_at_ms)
                                        ))
                                        .size(11.5)
                                        .color(TEXT_MUTED),
                                    );
                                });
                                ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                                    if ui.button("Remove").clicked() {
                                        remove_idx = Some(i);
                                    }
                                    if ui.button("Open").clicked() {
                                        open_req = Some((bm.comic_id.clone(), bm.page_index));
                                    }
                                });
                            });
                        });
                    ui.add_space(10.0);
                }
                if let Some(i) = remove_idx {
                    self.persisted.bookmarks.remove(i);
                    self.save_state();
                }
                if let Some((cid, pi)) = open_req {
                    if let Some(entry) = self.persisted.history.iter().find(|h| h.id == cid).cloned() {
                        self.open_history_entry(&entry, Some(pi));
                    }
                }
            }
            SavedTab::ReadLater => {
                let ids = self.persisted.read_later.clone();
                if ids.is_empty() {
                    render_empty_card(
                        ui,
                        "Read Later queue is empty",
                        "Right-click any comic cover in Library (or toggle in Reader Settings) to queue it.",
                    );
                    return;
                }
                for id in ids {
                    if let Some(entry) = self.persisted.history.iter().find(|h| h.id == id).cloned() {
                        egui::Frame::none()
                            .fill(SURFACE)
                            .stroke(Stroke::new(1.0_f32, SURFACE_BORDER))
                            .rounding(Rounding::same(14.0))
                            .inner_margin(Margin::same(12.0))
                            .show(ui, |ui| {
                                ui.horizontal(|ui| {
                                    ui.vertical(|ui| {
                                        ui.label(RichText::new(&entry.title).strong().color(TEXT_PRIMARY));
                                        ui.label(
                                            RichText::new(format!(
                                                "{} · {} pages · {}%",
                                                entry.format.as_str(),
                                                entry.page_count,
                                                (entry.progress_fraction() * 100.0).round() as u32
                                            ))
                                            .size(11.5)
                                            .color(TEXT_MUTED),
                                        );
                                    });
                                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                                        if ui.button("Remove").clicked() {
                                            self.persisted.toggle_read_later(&entry.id);
                                            self.save_state();
                                        }
                                        if ui.button("Read").clicked() {
                                            self.open_history_entry(&entry, None);
                                        }
                                    });
                                });
                            });
                        ui.add_space(10.0);
                    }
                }
            }
        }
    }

    fn render_stats_view(&mut self, ui: &mut egui::Ui) {
        let stats = &self.persisted.stats;
        ui.label(RichText::new("STATS").size(17.0).strong().color(TEXT_PRIMARY));
        ui.add_space(16.0);

        let cards = [
            (format_duration(stats.total_reading_ms), "TIME READ", true),
            (stats.pages_read.to_string(), "PAGES TURNED", false),
            (self.persisted.completed_count().to_string(), "COMPLETED", false),
            (format!("{}d", stats.streak_days), "DAY STREAK", false),
        ];

        let gap = 12.0;
        let card_w = (ui.available_width() - gap) * 0.5;
        for pair in cards.chunks(2) {
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = gap;
                for (val, lbl, is_accent) in pair {
                    let bg = if *is_accent {
                        Color32::from_rgb(
                            17 + (self.accent.r as f32 * 0.14) as u8,
                            18 + (self.accent.g as f32 * 0.14) as u8,
                            22 + (self.accent.b as f32 * 0.14) as u8,
                        )
                    } else {
                        SURFACE
                    };
                    ui.allocate_ui(Vec2::new(card_w, 86.0), |ui| {
                        egui::Frame::none()
                            .fill(bg)
                            .stroke(Stroke::new(1.0_f32, SURFACE_BORDER))
                            .rounding(Rounding::same(16.0))
                            .inner_margin(Margin::same(16.0))
                            .show(ui, |ui| {
                                ui.set_min_width(card_w - 32.0);
                                ui.vertical(|ui| {
                                    ui.label(RichText::new(val).size(26.0).strong().color(TEXT_PRIMARY));
                                    ui.label(RichText::new(*lbl).size(10.5).strong().color(TEXT_MUTED));
                                });
                            });
                    });
                }
            });
            ui.add_space(12.0);
        }

        ui.add_space(12.0);
        ui.label(RichText::new("SHELF PROGRESS").size(11.0).strong().color(TEXT_MUTED));
        ui.add_space(10.0);

        for item in &self.persisted.history {
            egui::Frame::none()
                .fill(SURFACE)
                .stroke(Stroke::new(1.0_f32, SURFACE_BORDER))
                .rounding(Rounding::same(12.0))
                .inner_margin(Margin::symmetric(14.0, 12.0))
                .show(ui, |ui| {
                    ui.horizontal(|ui| {
                        ui.vertical(|ui| {
                            ui.label(RichText::new(&item.title).strong().color(TEXT_PRIMARY));
                            ui.label(
                                RichText::new(format!(
                                    "Page {} of {} · {}",
                                    (item.last_page + 1).min(item.page_count.max(1)),
                                    item.page_count,
                                    relative_time(Local::now().timestamp_millis(), item.last_read_at_ms)
                                ))
                                .size(11.5)
                                .color(TEXT_MUTED),
                            );
                        });
                        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                            ui.label(
                                RichText::new(format!("{}%", (item.progress_fraction() * 100.0).round() as u32))
                                    .strong()
                                    .color(self.accent_color()),
                            );
                        });
                    });
                });
            ui.add_space(8.0);
        }
    }

    fn render_bottom_dock_and_fab(&mut self, ui: &mut egui::Ui, avail: Rect) {
        let accent = self.accent_color();
        let dock_w = 310.0;
        let dock_h = 52.0;
        let dock_rect = Rect::from_center_size(
            Pos2::new(avail.center().x, avail.max.y - 36.0),
            Vec2::new(dock_w, dock_h),
        );
        ui.painter().rect_filled(dock_rect, Rounding::same(99.0), Color32::from_rgba_unmultiplied(16, 17, 22, 238));
        ui.painter().rect_stroke(dock_rect, Rounding::same(99.0), Stroke::new(1.0_f32, Color32::from_white_alpha(40)));

        ui.allocate_new_ui(egui::UiBuilder::new().max_rect(dock_rect.shrink(5.0)), |ui| {
            ui.horizontal_centered(|ui| {
                let saved_total = self.persisted.bookmarks.len() + self.persisted.read_later.len();
                let tabs = [
                    (MainTab::Library, "Library".to_string()),
                    (
                        MainTab::Saved,
                        if saved_total > 0 {
                            format!("Saved ({saved_total})")
                        } else {
                            "Saved".to_string()
                        },
                    ),
                    (MainTab::Stats, "Stats".to_string()),
                ];
                let w = (dock_rect.width() - 22.0) / 3.0;
                for (tab, label) in tabs {
                    let active = self.main_tab == tab;
                    let fill = if active {
                        Color32::from_rgba_unmultiplied(self.accent.r, self.accent.g, self.accent.b, 56)
                    } else {
                        Color32::TRANSPARENT
                    };
                    let btn = egui::Button::new(
                        RichText::new(label)
                            .size(12.5)
                            .strong()
                            .color(if active { accent } else { TEXT_MUTED }),
                    )
                    .fill(fill)
                    .stroke(Stroke::new(
                        if active { 1.0_f32 } else { 0.0_f32 },
                        Color32::from_rgba_unmultiplied(self.accent.r, self.accent.g, self.accent.b, 92),
                    ))
                    .rounding(Rounding::same(99.0));
                    if ui.add_sized([w, 40.0], btn).clicked() {
                        self.main_tab = tab;
                    }
                }
            });
        });

        // Floating + Import button
        let fab_rect = Rect::from_min_size(
            Pos2::new(avail.max.x - 134.0, avail.max.y - 62.0),
            Vec2::new(112.0, 44.0),
        );
        ui.allocate_new_ui(egui::UiBuilder::new().max_rect(fab_rect), |ui| {
            let fab = egui::Button::new(
                RichText::new("+ Import")
                    .size(13.0)
                    .strong()
                    .color(Color32::WHITE),
            )
            .fill(accent)
            .rounding(Rounding::same(16.0));
            if ui.add_sized(fab_rect.size(), fab).clicked() {
                self.import_modal_open = true;
            }
        });
    }

    fn open_history_entry(&mut self, entry: &HistoryEntry, start_page: Option<usize>) {
        if entry.id == SAMPLE_ID {
            self.open_sample(start_page.unwrap_or(entry.last_page));
        } else if let Some(path) = &entry.source_path {
            self.open_path(path.clone(), start_page.or(Some(entry.last_page)));
        } else {
            self.import_modal_open = true;
            self.push_toast("Re-select the local .cbz or image folder path to resume.", false);
        }
    }

    fn render_reader_view(&mut self, ctx: &egui::Context) {
        let now = Instant::now();
        let dt = now.duration_since(self.last_frame_time).as_secs_f32().min(0.032);
        self.last_frame_time = now;

        egui::CentralPanel::default()
            .frame(egui::Frame::none().fill(BG_OLED))
            .show(ctx, |ui| {
                let stage_rect = ui.max_rect();
                let is_webtoon = self.persisted.view_mode == ViewMode::Webtoon;
                let effective_dual = resolve_effective_dual(
                    self.persisted.view_mode,
                    stage_rect.width(),
                    stage_rect.height(),
                );
                if effective_dual != self.last_dual_effective {
                    self.last_dual_effective = effective_dual;
                    self.rebuild_slots(None);
                }

                // Compute book frame rect
                let frame_rect = self.compute_book_frame_rect(stage_rect, effective_dual);
                let page_w = if effective_dual {
                    frame_rect.width() * 0.5
                } else {
                    frame_rect.width()
                };
                let page_h = frame_rect.height();

                self.handle_reader_keys(ctx, page_w, page_h);
                if self.active_comic.is_none() {
                    return;
                }

                // Step damped spring loop when active or animating
                if self.curl.is_busy() {
                    let outcome = self.curl.step_spring(
                        dt,
                        page_w,
                        page_h,
                        effective_dual,
                        self.persisted.direction,
                    );
                    match outcome {
                        SpringOutcome::Running => ctx.request_repaint(),
                        SpringOutcome::Commit(dest) => {
                            self.slot_index = dest.min(self.slots.len().saturating_sub(1));
                            self.persist_current_progress();
                        }
                        SpringOutcome::Cancelled => {}
                    }
                }

                if is_webtoon {
                    self.render_webtoon_stage(ctx, ui, stage_rect);
                } else {
                    self.render_paged_curl_stage(ctx, ui, stage_rect, frame_rect, effective_dual, page_w, page_h);
                }

                // Paper texture overlay
                if self.persisted.settings.paper_texture {
                    if let Some(grain) = &self.paper_texture {
                        let uv_max = Pos2::new(stage_rect.width() / 128.0, stage_rect.height() / 128.0);
                        ui.painter().image(
                            grain.id(),
                            stage_rect,
                            Rect::from_min_max(Pos2::ZERO, uv_max),
                            Color32::WHITE,
                        );
                    }
                }

                // Floating HUD bars
                if self.bars_visible {
                    self.render_reader_top_bar(ui, stage_rect);
                    self.render_reader_controls_bar(ui, stage_rect, page_w, page_h);
                }

                // Slide-over Reader Settings sheet
                if self.settings_open {
                    self.render_settings_sheet(ui, stage_rect);
                }
            });
    }

    fn compute_book_frame_rect(&self, stage: Rect, is_dual: bool) -> Rect {
        let aspect = self
            .active_comic
            .as_ref()
            .and_then(|c| c.pages.first())
            .map(|p| p.width as f32 / p.height.max(1) as f32)
            .unwrap_or(2.0 / 3.0);
        let spread_ratio = if is_dual { aspect * 2.0 } else { aspect };
        let avail_w = (stage.width() - 32.0).max(200.0);
        let avail_h = (stage.height() - 32.0).max(200.0);
        let (w, h) = if avail_w / avail_h > spread_ratio {
            (avail_h * spread_ratio, avail_h)
        } else {
            (avail_w, avail_w / spread_ratio)
        };
        Rect::from_center_size(stage.center(), Vec2::new(w, h))
    }

    fn render_webtoon_stage(&mut self, ctx: &egui::Context, ui: &mut egui::Ui, stage_rect: Rect) {
        let page_count = self.active_comic.as_ref().map(|c| c.pages.len()).unwrap_or(0);
        let width = (stage_rect.width().min(780.0) * self.webtoon_zoom).max(280.0);

        ui.allocate_new_ui(egui::UiBuilder::new().max_rect(stage_rect), |ui| {
            let resp = egui::ScrollArea::vertical()
                .auto_shrink([false, false])
                .show(ui, |ui| {
                    ui.vertical_centered(|ui| {
                        ui.add_space(64.0);
                        for idx in 0..page_count {
                            if let Some(tex) = self.ensure_page_texture(ctx, idx) {
                                let sz = tex.size_vec2();
                                let h = width * (sz.y / sz.x.max(1.0));
                                let crop = self.get_crop_rect(idx);
                                let uv = Rect::from_min_max(
                                    Pos2::new(crop.x, crop.y),
                                    Pos2::new(crop.x + crop.w, crop.y + crop.h),
                                );
                                let (rect, img_resp) =
                                    ui.allocate_exact_size(Vec2::new(width, h), Sense::click());
                                ui.painter().image(tex.id(), rect, uv, Color32::WHITE);
                                if img_resp.clicked() {
                                    self.bars_visible = !self.bars_visible;
                                }
                            }
                        }
                        ui.add_space(96.0);
                    });
                });
            if resp.inner_rect.contains(ui.input(|i| i.pointer.hover_pos().unwrap_or(Pos2::new(-1.0, -1.0))))
                && ui.input(|i| i.modifiers.ctrl)
            {
                let scroll = ui.input(|i| i.smooth_scroll_delta.y);
                if scroll.abs() > 0.1 {
                    self.webtoon_zoom = (self.webtoon_zoom + scroll * 0.002).clamp(0.6, 2.5);
                }
            }
        });
    }

    #[allow(clippy::too_many_arguments)]
    fn render_paged_curl_stage(
        &mut self,
        ctx: &egui::Context,
        ui: &mut egui::Ui,
        stage_rect: Rect,
        base_frame: Rect,
        is_dual: bool,
        page_w: f32,
        page_h: f32,
    ) {
        // Apply ambient blurred-color scrim based on active accent
        ui.painter().rect_filled(
            stage_rect,
            Rounding::ZERO,
            Color32::from_rgb(
                self.accent.r / 16,
                self.accent.g / 16,
                self.accent.b / 16,
            ),
        );

        let zoomed_w = base_frame.width() * self.zoom_scale;
        let zoomed_h = base_frame.height() * self.zoom_scale;
        let frame_rect = Rect::from_center_size(base_frame.center() + self.pan_offset, Vec2::new(zoomed_w, zoomed_h));

        // Interactive pointer handling for drag-to-curl, edge tap-to-turn, zoom/pan
        let stage_resp = ui.allocate_rect(stage_rect, Sense::click_and_drag());
        if stage_resp.hovered() {
            let wheel = ctx.input(|i| i.smooth_scroll_delta.y);
            if ctx.input(|i| i.modifiers.ctrl) && wheel.abs() > 0.1 {
                self.zoom_scale = (self.zoom_scale + wheel * 0.004).clamp(1.0, 3.0);
                if self.zoom_scale <= 1.02 {
                    self.pan_offset = Vec2::ZERO;
                }
            }
        }

        // Double click toggles zoom
        if stage_resp.clicked() && !self.settings_open {
            let now = Instant::now();
            let is_double = self
                .last_click_time
                .map(|t| now.duration_since(t).as_millis() < 260)
                .unwrap_or(false);
            if is_double {
                self.last_click_time = None;
                if self.zoom_scale > 1.05 {
                    self.zoom_scale = 1.0;
                    self.pan_offset = Vec2::ZERO;
                } else {
                    self.zoom_scale = ZOOM_LEVEL;
                }
                self.bars_visible = false;
            } else {
                self.last_click_time = Some(now);
                if let Some(pos) = stage_resp.interact_pointer_pos() {
                    if self.persisted.settings.edge_tap_turn && self.zoom_scale <= 1.02 {
                        let frac = (pos.x - stage_rect.min.x) / stage_rect.width().max(1.0);
                        let dir_mul = if self.persisted.direction == ReadingDirection::Rtl {
                            -1
                        } else {
                            1
                        };
                        if frac < 0.24 {
                            self.trigger_turn(-dir_mul, Some(pos.y - base_frame.min.y), page_w, page_h);
                        } else if frac > 0.76 {
                            self.trigger_turn(dir_mul, Some(pos.y - base_frame.min.y), page_w, page_h);
                        } else {
                            self.bars_visible = !self.bars_visible;
                        }
                    } else {
                        self.bars_visible = !self.bars_visible;
                    }
                }
            }
        }

        // Drag-to-curl or pan when zoomed
        if stage_resp.drag_started() && !self.settings_open {
            if self.zoom_scale > 1.02 {
                self.drag_grabbed = false;
            } else if let Some(pos) = stage_resp.interact_pointer_pos() {
                let local_x = pos.x - base_frame.min.x;
                let local_y = (pos.y - base_frame.min.y).clamp(0.0, page_h);
                let delta = if local_x >= base_frame.width() * 0.5 {
                    if self.persisted.direction == ReadingDirection::Rtl { -1 } else { 1 }
                } else if self.persisted.direction == ReadingDirection::Rtl {
                    1
                } else {
                    -1
                };
                if self.curl.begin_turn(
                    self.slot_index,
                    self.slots.len(),
                    delta,
                    Some(local_y),
                    page_w,
                    page_h,
                    is_dual,
                    self.persisted.direction,
                ) {
                    self.curl.active = true;
                    self.curl.animating = false;
                    self.drag_grabbed = true;
                }
            }
        }

        if stage_resp.dragged() {
            if self.zoom_scale > 1.02 {
                self.pan_offset += stage_resp.drag_delta();
                let max_x = (frame_rect.width() - stage_rect.width()).max(0.0) * 0.5;
                let max_y = (frame_rect.height() - stage_rect.height()).max(0.0) * 0.5;
                self.pan_offset.x = self.pan_offset.x.clamp(-max_x, max_x);
                self.pan_offset.y = self.pan_offset.y.clamp(-max_y, max_y);
            } else if self.drag_grabbed && self.curl.active {
                if let Some(pos) = stage_resp.interact_pointer_pos() {
                    self.curl.target_tip_x = pos.x - base_frame.min.x;
                    self.curl.target_tip_y = (pos.y - base_frame.min.y).clamp(0.0, page_h);
                    ctx.request_repaint();
                }
            }
        }

        if stage_resp.drag_stopped() && self.drag_grabbed {
            self.drag_grabbed = false;
            self.curl.release_drag(page_w, is_dual, self.persisted.direction);
            ctx.request_repaint();
        }

        // Load textures for current slot and destination slot (if curling)
        let cur_slot = self.slots.get(self.slot_index).copied();
        let dst_slot = if self.curl.is_busy() {
            self.slots.get(self.curl.dest_slot_index).copied()
        } else {
            None
        };

        // Pre-resolve page textures
        let mut textures = HashMap::<usize, TextureHandle>::new();
        let mut crops = HashMap::<usize, NormRect>::new();
        for slot in [cur_slot, dst_slot].into_iter().flatten() {
            for pi in slot.page_indices() {
                if let Some(t) = self.ensure_page_texture(ctx, pi) {
                    textures.insert(pi, t);
                    crops.insert(pi, self.get_crop_rect(pi));
                }
            }
        }

        // Subtle book drop shadow
        let shadow_rect = frame_rect.expand2(Vec2::new(10.0, 12.0));
        ui.painter().rect_filled(shadow_rect, Rounding::same(6.0), Color32::from_black_alpha(135));

        let painter = ui.painter();

        // Draw base spread
        if let Some(slot) = cur_slot {
            match slot {
                SpreadSlot::Single(r) => {
                    draw_slot_part(painter, frame_rect, r, &textures, &crops);
                }
                SpreadSlot::Dual { left, right } => {
                    let left_rect = Rect::from_min_size(frame_rect.min, Vec2::new(frame_rect.width() * 0.5, frame_rect.height()));
                    let right_rect = Rect::from_min_size(Pos2::new(frame_rect.center().x, frame_rect.min.y), Vec2::new(frame_rect.width() * 0.5, frame_rect.height()));
                    painter.rect_filled(left_rect, Rounding::ZERO, Color32::from_rgb(10, 11, 14));
                    painter.rect_filled(right_rect, Rounding::ZERO, Color32::from_rgb(10, 11, 14));
                    if let Some(l) = left {
                        draw_slot_part(painter, left_rect, l, &textures, &crops);
                    }
                    if let Some(r) = right {
                        draw_slot_part(painter, right_rect, r, &textures, &crops);
                    }
                    draw_gutter_shadow(painter, frame_rect, self.persisted.settings.gutter_shadow / 100.0);
                }
            }
        }

        // Draw real-time geometric page-curl overlay
        if self.curl.is_busy() {
            if let (Some(c_slot), Some(d_slot)) = (cur_slot, dst_slot) {
                if let Some(geom) = self.curl.compute_frame(page_w, page_h, is_dual, self.persisted.direction) {
                    self.paint_curl_overlay(
                        painter,
                        frame_rect,
                        page_w,
                        page_h,
                        is_dual,
                        &geom,
                        c_slot,
                        d_slot,
                        &textures,
                        &crops,
                    );
                }
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn paint_curl_overlay(
        &self,
        painter: &egui::Painter,
        frame_rect: Rect,
        page_w: f32,
        page_h: f32,
        is_dual: bool,
        geom: &CurlFrameGeometry,
        cur_slot: SpreadSlot,
        dst_slot: SpreadSlot,
        textures: &HashMap<usize, TextureHandle>,
        crops: &HashMap<usize, NormRect>,
    ) {
        let origin = frame_rect.min;
        let to_screen = |p: Point2D| Pos2::new(origin.x + p.x, origin.y + p.y);

        let rev_screen: Vec<Pos2> = geom.rev_poly.iter().copied().map(to_screen).collect();
        let flat_screen: Vec<Pos2> = geom.flat_poly.iter().copied().map(to_screen).collect();
        let flap_screen: Vec<Pos2> = geom.flap_poly.iter().copied().map(to_screen).collect();

        if is_dual {
            let is_right = self.curl.turn_side == TurnSide::Right;
            let page_origin_x = if is_right { page_w } else { 0.0 };
            let (cur_ref, under_ref, back_ref) = match (cur_slot, dst_slot) {
                (
                    SpreadSlot::Dual { left: cl, right: cr },
                    SpreadSlot::Dual { left: dl, right: dr },
                ) => {
                    if is_right { (cr, dr, dl) } else { (cl, dl, dr) }
                }
                _ => (None, None, None),
            };

            // 1. Revealed underlying page in rev_poly + crease cast shadow
            if rev_screen.len() >= 3 {
                if let Some(u_ref) = under_ref {
                    paint_textured_poly(
                        painter,
                        &geom.rev_poly,
                        origin,
                        |p| ((p.x - page_origin_x) / page_w.max(1.0), p.y / page_h.max(1.0)),
                        u_ref,
                        textures,
                        crops,
                        Color32::WHITE,
                    );
                } else {
                    painter.add(Shape::convex_polygon(rev_screen.clone(), Color32::from_rgb(8, 9, 12), Stroke::NONE));
                }
                let sh_alpha = (0.48 * (geom.progress * PI * 0.92).sin() * 255.0).round() as u8;
                painter.add(Shape::convex_polygon(rev_screen, Color32::from_black_alpha(sh_alpha / 3), Stroke::NONE));
            }

            // 2. Remaining flat portion of turning page
            if flat_screen.len() >= 3 {
                if let Some(c_ref) = cur_ref {
                    paint_textured_poly(
                        painter,
                        &geom.flat_poly,
                        origin,
                        |p| ((p.x - page_origin_x) / page_w.max(1.0), p.y / page_h.max(1.0)),
                        c_ref,
                        textures,
                        crops,
                        Color32::WHITE,
                    );
                }
            }

            // Spine gutter shadow beneath the flying flap
            draw_gutter_shadow(painter, frame_rect, (self.persisted.settings.gutter_shadow / 100.0) * 0.9);

            // 3. Folded back-of-page flap (rigid 2D rotation + translation, zero mirroring!)
            if flap_screen.len() >= 3 && geom.max_flap_depth > 0.5 {
                let cast_dist = (page_w * 0.16 * geom.env).max(14.0);
                for (mult, alpha) in [(0.72, 0.14), (0.28, 0.22)] {
                    let offset = Vec2::new(
                        -geom.crease_normal.x * cast_dist * mult,
                        -geom.crease_normal.y * cast_dist * mult,
                    );
                    let sh_poly: Vec<Pos2> = flap_screen.iter().map(|p| *p + offset).collect();
                    painter.add(Shape::convex_polygon(
                        sh_poly,
                        Color32::from_black_alpha((alpha * geom.env * 255.0) as u8),
                        Stroke::NONE,
                    ));
                }

                // Speed-based motion blur ghost passes
                if geom.has_motion_blur {
                    for (scale, alpha) in [(-0.9, 0.08), (-0.45, 0.15)] {
                        let ox = geom.blur_ox * scale;
                        let oy = geom.blur_oy * scale;
                        let ghost: Vec<Pos2> = flap_screen.iter().map(|p| Pos2::new(p.x + ox, p.y + oy)).collect();
                        painter.add(Shape::convex_polygon(
                            ghost,
                            Color32::from_white_alpha((alpha * 255.0) as u8),
                            Stroke::NONE,
                        ));
                    }
                }

                if let Some(b_ref) = back_ref {
                    paint_textured_poly(
                        painter,
                        &geom.flap_poly,
                        origin,
                        |p| dual_flap_uv(p, geom, is_right, page_w, page_h),
                        b_ref,
                        textures,
                        crops,
                        Color32::from_rgb(245, 240, 232),
                    );
                } else {
                    painter.add(Shape::convex_polygon(
                        flap_screen.clone(),
                        Color32::from_rgb(232, 224, 210),
                        Stroke::NONE,
                    ));
                }

                // Crisp paper-edge highlight along flap perimeter
                painter.add(Shape::closed_line(
                    flap_screen,
                    Stroke::new(1.25_f32, Color32::from_white_alpha((0.36 * geom.env * 255.0) as u8)),
                ));
            }
        } else {
            // Single-page mode: arbitrary-angle peel + translucent cream reverse + mirrored bleed-through
            let forward = self.curl.step_delta > 0;
            let (cur_ref, dst_ref) = match (cur_slot, dst_slot) {
                (SpreadSlot::Single(c), SpreadSlot::Single(d)) => (Some(c), Some(d)),
                _ => (None, None),
            };
            let turning_ref = if forward { cur_ref } else { dst_ref };
            let under_ref = if forward { dst_ref } else { cur_ref };

            if rev_screen.len() >= 3 {
                if let Some(u_ref) = under_ref {
                    paint_textured_poly(
                        painter,
                        &geom.rev_poly,
                        origin,
                        |p| (p.x / page_w.max(1.0), p.y / page_h.max(1.0)),
                        u_ref,
                        textures,
                        crops,
                        Color32::WHITE,
                    );
                }
            }
            if flat_screen.len() >= 3 {
                if let Some(t_ref) = turning_ref {
                    paint_textured_poly(
                        painter,
                        &geom.flat_poly,
                        origin,
                        |p| (p.x / page_w.max(1.0), p.y / page_h.max(1.0)),
                        t_ref,
                        textures,
                        crops,
                        Color32::WHITE,
                    );
                }
            }
            if flap_screen.len() >= 3 && geom.max_flap_depth > 0.5 {
                let cast_dist = (page_w * 0.16 * geom.env).max(14.0);
                let offset = Vec2::new(-geom.crease_normal.x * cast_dist * 0.45, -geom.crease_normal.y * cast_dist * 0.45);
                let sh_poly: Vec<Pos2> = flap_screen.iter().map(|p| *p + offset).collect();
                painter.add(Shape::convex_polygon(
                    sh_poly,
                    Color32::from_black_alpha((0.26 * geom.env * 255.0) as u8),
                    Stroke::NONE,
                ));
                painter.add(Shape::convex_polygon(
                    flap_screen.clone(),
                    Color32::from_rgb(236, 229, 214),
                    Stroke::NONE,
                ));
                // Subtle mirrored ink bleed-through
                if let Some(t_ref) = turning_ref {
                    paint_textured_poly(
                        painter,
                        &geom.flap_poly,
                        origin,
                        |p| {
                            let orig = foldcomic_core::reflect_point(
                                p,
                                geom.crease_mid.x,
                                geom.crease_mid.y,
                                geom.crease_normal.x,
                                geom.crease_normal.y,
                            );
                            (orig.x / page_w.max(1.0), orig.y / page_h.max(1.0))
                        },
                        t_ref,
                        textures,
                        crops,
                        Color32::from_rgba_unmultiplied(255, 255, 255, 42),
                    );
                }
                painter.add(Shape::closed_line(
                    flap_screen,
                    Stroke::new(1.25_f32, Color32::from_white_alpha((0.36 * geom.env * 255.0) as u8)),
                ));
            }
        }
    }

    fn render_reader_top_bar(&mut self, ui: &mut egui::Ui, stage: Rect) {
        let bar_rect = Rect::from_min_size(stage.min, Vec2::new(stage.width(), 54.0));
        ui.painter().rect_filled(bar_rect, Rounding::ZERO, Color32::from_rgba_unmultiplied(12, 13, 18, 220));
        ui.painter().line_segment(
            [Pos2::new(bar_rect.min.x, bar_rect.max.y), bar_rect.max],
            Stroke::new(1.0_f32, SURFACE_BORDER),
        );

        let title = self
            .active_comic
            .as_ref()
            .map(|c| c.title.clone())
            .unwrap_or_default();
        let comic_id = self
            .active_comic
            .as_ref()
            .map(|c| c.id.clone())
            .unwrap_or_default();
        let cur_page = self
            .slots
            .get(self.slot_index)
            .map(|s| s.primary_page_index(self.persisted.direction))
            .unwrap_or(0);
        let is_bm = self.persisted.has_bookmark(&comic_id, cur_page);
        let accent = self.accent_color();

        ui.allocate_new_ui(egui::UiBuilder::new().max_rect(bar_rect.shrink2(Vec2::new(12.0, 6.0))), |ui| {
            ui.horizontal_centered(|ui| {
                if ui.button(RichText::new("< Library").strong().color(TEXT_PRIMARY)).clicked() {
                    self.return_home();
                    return;
                }
                ui.add_space(12.0);
                ui.label(RichText::new(title).size(14.0).strong().color(TEXT_PRIMARY));

                ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                    let gear_btn = egui::Button::new(RichText::new("Settings").size(12.5).color(TEXT_PRIMARY))
                        .fill(if self.settings_open { accent } else { SURFACE_ELEV })
                        .rounding(Rounding::same(99.0));
                    if ui.add_sized([0.0, 32.0], gear_btn).clicked() {
                        self.settings_open = !self.settings_open;
                    }
                    let bm_btn = egui::Button::new(
                        RichText::new(if is_bm { "Saved" } else { "Bookmark" })
                            .size(12.5)
                            .color(if is_bm { Color32::WHITE } else { TEXT_PRIMARY }),
                    )
                    .fill(if is_bm { accent } else { SURFACE_ELEV })
                    .rounding(Rounding::same(99.0));
                    if ui.add_sized([0.0, 32.0], bm_btn).clicked() {
                        self.toggle_current_bookmark();
                    }
                });
            });
        });
    }

    fn render_reader_controls_bar(&mut self, ui: &mut egui::Ui, stage: Rect, _page_w: f32, _page_h: f32) {
        let bar_w = stage.width().min(660.0) - 24.0;
        let bar_rect = Rect::from_center_size(
            Pos2::new(stage.center().x, stage.max.y - 42.0),
            Vec2::new(bar_w.max(300.0), 54.0),
        );
        ui.painter().rect_filled(bar_rect, Rounding::same(99.0), Color32::from_rgba_unmultiplied(14, 15, 20, 232));
        ui.painter().rect_stroke(bar_rect, Rounding::same(99.0), Stroke::new(1.0_f32, Color32::from_white_alpha(40)));

        let total_pages = self.active_comic.as_ref().map(|c| c.pages.len()).unwrap_or(0);
        let label = self
            .slots
            .get(self.slot_index)
            .map(|s| s.format_label(total_pages))
            .unwrap_or_else(|| "0 / 0".to_string());
        let max_slot = self.slots.len().saturating_sub(1);
        let accent = self.accent_color();

        ui.allocate_new_ui(egui::UiBuilder::new().max_rect(bar_rect.shrink2(Vec2::new(16.0, 8.0))), |ui| {
            ui.horizontal_centered(|ui| {
                let mut slot_val = self.slot_index as f32;
                let slider_w = (bar_rect.width() - 295.0).max(80.0);
                ui.style_mut().spacing.slider_width = slider_w;
                if ui
                    .add(egui::Slider::new(&mut slot_val, 0.0..=max_slot as f32).show_value(false))
                    .changed()
                {
                    let next = slot_val.round() as usize;
                    if next != self.slot_index {
                        self.curl.cancel();
                        self.slot_index = next.min(max_slot);
                        self.persist_current_progress();
                    }
                }
                if ui.button(RichText::new(label).size(12.0).strong().color(TEXT_PRIMARY)).clicked() {
                    self.jump_modal_open = true;
                    let cur = self
                        .slots
                        .get(self.slot_index)
                        .map(|s| s.primary_page_index(self.persisted.direction) + 1)
                        .unwrap_or(1);
                    self.jump_page_input = cur.to_string();
                }
                let mode_label = match self.persisted.view_mode {
                    ViewMode::Auto => if self.last_dual_effective { "Dual" } else { "Single" },
                    ViewMode::Single => "Single",
                    ViewMode::Dual => "Dual",
                    ViewMode::Webtoon => "Webtoon",
                };
                if ui.add(egui::Button::new(RichText::new(mode_label).size(11.5).strong().color(accent)).fill(SURFACE_ELEV).rounding(Rounding::same(99.0))).clicked() {
                    self.persisted.view_mode = match self.persisted.view_mode {
                        ViewMode::Auto | ViewMode::Dual => ViewMode::Single,
                        ViewMode::Single => ViewMode::Webtoon,
                        ViewMode::Webtoon => ViewMode::Dual,
                    };
                    self.rebuild_slots(None);
                    self.save_state();
                }
                if self.last_dual_effective && self.persisted.view_mode != ViewMode::Webtoon {
                    let has_off = self.active_cover_offset();
                    if ui.add(egui::Button::new(RichText::new("+1").size(11.5).strong().color(if has_off { Color32::WHITE } else { TEXT_MUTED })).fill(if has_off { accent } else { SURFACE_ELEV }).rounding(Rounding::same(99.0))).clicked() {
                        if let Some(comic) = &self.active_comic {
                            if let Some(entry) = self.persisted.history.iter_mut().find(|h| h.id == comic.id) {
                                entry.cover_offset = !entry.cover_offset;
                            }
                        }
                        self.rebuild_slots(None);
                        self.save_state();
                    }
                }
                let dir_label = if self.persisted.direction == ReadingDirection::Rtl { "RTL" } else { "LTR" };
                if ui.add(egui::Button::new(RichText::new(dir_label).size(11.5).strong().color(TEXT_PRIMARY)).fill(SURFACE_ELEV).rounding(Rounding::same(99.0))).clicked() {
                    self.persisted.direction = match self.persisted.direction {
                        ReadingDirection::Ltr => ReadingDirection::Rtl,
                        ReadingDirection::Rtl => ReadingDirection::Ltr,
                    };
                    self.rebuild_slots(None);
                    self.persist_current_progress();
                }
            });
        });
    }

    fn render_settings_sheet(&mut self, ui: &mut egui::Ui, stage: Rect) {
        let sheet_w = 340.0_f32.min(stage.width() - 24.0);
        let sheet_rect = Rect::from_min_max(
            Pos2::new(stage.max.x - sheet_w - 14.0, stage.min.y + 62.0),
            Pos2::new(stage.max.x - 14.0, stage.max.y - 80.0),
        );
        ui.painter().rect_filled(sheet_rect, Rounding::same(20.0), Color32::from_rgba_unmultiplied(18, 19, 25, 246));
        ui.painter().rect_stroke(sheet_rect, Rounding::same(20.0), Stroke::new(1.0_f32, Color32::from_white_alpha(44)));

        let accent = self.accent_color();
        ui.allocate_new_ui(egui::UiBuilder::new().max_rect(sheet_rect.shrink(16.0)), |ui| {
            egui::ScrollArea::vertical().show(ui, |ui| {
                ui.horizontal(|ui| {
                    ui.label(RichText::new("Reader Settings").size(15.5).strong().color(TEXT_PRIMARY));
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        if ui.small_button("×").clicked() {
                            self.settings_open = false;
                        }
                    });
                });
                ui.add_space(12.0);

                let mut changed = false;
                ui.label(RichText::new("READING MODE").size(10.5).strong().color(TEXT_MUTED));
                ui.horizontal(|ui| {
                    for (m, lbl) in [
                        (ViewMode::Auto, "Auto"),
                        (ViewMode::Single, "Single"),
                        (ViewMode::Dual, "Dual"),
                        (ViewMode::Webtoon, "Webtoon"),
                    ] {
                        let active = self.persisted.view_mode == m;
                        if ui.add(egui::Button::new(RichText::new(lbl).size(12.0).color(if active { Color32::WHITE } else { TEXT_MUTED })).fill(if active { accent } else { SURFACE_ELEV }).rounding(Rounding::same(8.0))).clicked() {
                            self.persisted.view_mode = m;
                            self.rebuild_slots(None);
                            changed = true;
                        }
                    }
                });

                ui.add_space(12.0);
                ui.label(RichText::new("DIRECTION & PAIRING").size(10.5).strong().color(TEXT_MUTED));
                ui.horizontal(|ui| {
                    for (d, lbl) in [
                        (ReadingDirection::Ltr, "LTR (Comics)"),
                        (ReadingDirection::Rtl, "RTL (Manga)"),
                    ] {
                        let active = self.persisted.direction == d;
                        if ui.add(egui::Button::new(RichText::new(lbl).size(12.0).color(if active { Color32::WHITE } else { TEXT_MUTED })).fill(if active { accent } else { SURFACE_ELEV }).rounding(Rounding::same(8.0))).clicked() {
                            self.persisted.direction = d;
                            self.rebuild_slots(None);
                            changed = true;
                        }
                    }
                });

                ui.add_space(14.0);
                ui.label(RichText::new("DISPLAY & OLED").size(10.5).strong().color(TEXT_MUTED));
                changed |= ui.add(egui::Slider::new(&mut self.persisted.settings.brightness, 30.0..=100.0).text("Brightness %")).changed();
                changed |= ui.add(egui::Slider::new(&mut self.persisted.settings.warmth, 0.0..=100.0).text("Warmth %")).changed();
                changed |= ui.add(egui::Slider::new(&mut self.persisted.settings.gutter_shadow, 0.0..=100.0).text("Gutter Shadow %")).changed();
                let contrast_changed = ui.checkbox(&mut self.persisted.settings.contrast_boost, "OLED Manga Contrast Boost").changed();
                if contrast_changed {
                    self.page_textures.clear();
                    changed = true;
                }
                changed |= ui.checkbox(&mut self.persisted.settings.auto_crop, "Auto-Crop White Margins").changed();
                changed |= ui.checkbox(&mut self.persisted.settings.paper_texture, "Paper Texture").changed();

                ui.add_space(14.0);
                ui.label(RichText::new("CONTROLS & HARDWARE").size(10.5).strong().color(TEXT_MUTED));
                changed |= ui.checkbox(&mut self.persisted.settings.edge_tap_turn, "Edge Tap-to-Turn").changed();
                changed |= ui.checkbox(&mut self.persisted.settings.volume_turn, "Volume Button Turn").changed();
                changed |= ui.checkbox(&mut self.persisted.settings.haptics, "Haptic Feedback").changed();
                changed |= ui.checkbox(&mut self.persisted.settings.sound_enabled, "Page Flip Sound").changed();
                changed |= ui.checkbox(&mut self.persisted.settings.keep_awake, "Keep Screen Awake").changed();

                if let Some(comic) = &self.active_comic {
                    let cid = comic.id.clone();
                    let mut saved = self.persisted.is_in_read_later(&cid);
                    if ui.checkbox(&mut saved, "Save to Read Later").changed() {
                        self.persisted.toggle_read_later(&cid);
                        changed = true;
                    }
                }

                if changed {
                    self.save_state();
                }
            });
        });
    }

    fn render_modals_and_overlays(&mut self, ctx: &egui::Context) {
        // Import local .cbz / .zip / image folder dialog
        if self.import_modal_open {
            egui::Window::new("Import Comic")
                .collapsible(false)
                .resizable(false)
                .anchor(Align2::CENTER_CENTER, Vec2::ZERO)
                .show(ctx, |ui| {
                    ui.label("Enter path to a .cbz / .zip file, image, or folder of images (or drag & drop a file directly onto the window):");
                    ui.add_space(8.0);
                    ui.text_edit_singleline(&mut self.import_path_input);
                    ui.add_space(10.0);
                    ui.horizontal(|ui| {
                        if ui.button("Cancel").clicked() {
                            self.import_modal_open = false;
                        }
                        if ui.button("Open").clicked() {
                            let p = PathBuf::from(self.import_path_input.trim());
                            self.import_modal_open = false;
                            if !p.as_os_str().is_empty() {
                                self.open_path(p, None);
                            }
                        }
                    });
                });
        }

        // Jump to Page modal
        if self.jump_modal_open {
            let total = self.active_comic.as_ref().map(|c| c.pages.len()).unwrap_or(1);
            egui::Window::new("Jump to Page")
                .collapsible(false)
                .resizable(false)
                .anchor(Align2::CENTER_CENTER, Vec2::ZERO)
                .show(ctx, |ui| {
                    ui.label(format!("Enter page number (1–{total}):"));
                    ui.text_edit_singleline(&mut self.jump_page_input);
                    ui.horizontal(|ui| {
                        if ui.button("Cancel").clicked() {
                            self.jump_modal_open = false;
                        }
                        if ui.button("Go").clicked() {
                            if let Ok(num) = self.jump_page_input.trim().parse::<usize>() {
                                let idx = num.saturating_sub(1).min(total.saturating_sub(1));
                                self.slot_index = find_slot_for_page(&self.slots, idx);
                                self.persist_current_progress();
                            }
                            self.jump_modal_open = false;
                        }
                    });
                });
        }

        // Cover context action sheet
        if let Some(cid) = self.cover_menu_id.clone() {
            if let Some(entry) = self.persisted.history.iter().find(|h| h.id == cid).cloned() {
                let queued = self.persisted.is_in_read_later(&cid);
                egui::Window::new(entry.title.clone())
                    .collapsible(false)
                    .resizable(false)
                    .anchor(Align2::CENTER_CENTER, Vec2::ZERO)
                    .show(ctx, |ui| {
                        if ui.button("Open Comic").clicked() {
                            self.cover_menu_id = None;
                            self.open_history_entry(&entry, None);
                        }
                        if ui.button(if queued { "Remove from Read Later" } else { "Add to Read Later" }).clicked() {
                            self.persisted.toggle_read_later(&cid);
                            self.save_state();
                            self.cover_menu_id = None;
                        }
                        if ui.button("Reset Progress").clicked() {
                            if let Some(h) = self.persisted.history.iter_mut().find(|h| h.id == cid) {
                                h.last_page = 0;
                                h.opened_once = false;
                            }
                            self.save_state();
                            self.cover_menu_id = None;
                        }
                        if cid != SAMPLE_ID && ui.button(RichText::new("Remove from Library").color(DANGER)).clicked() {
                            self.persisted.history.retain(|h| h.id != cid);
                            self.persisted.read_later.retain(|id| id != &cid);
                            self.persisted.bookmarks.retain(|b| b.comic_id != cid);
                            self.save_state();
                            self.cover_menu_id = None;
                        }
                        if ui.button("Close").clicked() {
                            self.cover_menu_id = None;
                        }
                    });
            } else {
                self.cover_menu_id = None;
            }
        }

        // Global OLED Dimmer & Warmth Filter overlays
        let screen = ctx.screen_rect();
        let fg = ctx.layer_painter(egui::LayerId::new(egui::Order::Foreground, egui::Id::new("foldcomic_overlays")));
        if self.persisted.settings.warmth > 0.5 {
            let alpha = ((self.persisted.settings.warmth / 100.0) * 68.0).round() as u8;
            fg.rect_filled(screen, Rounding::ZERO, Color32::from_rgba_unmultiplied(255, 168, 76, alpha));
        }
        if self.persisted.settings.brightness < 99.5 {
            let dim = (1.0 - (self.persisted.settings.brightness / 100.0)).clamp(0.0, 0.72);
            fg.rect_filled(screen, Rounding::ZERO, Color32::from_black_alpha((dim * 255.0).round() as u8));
        }

        // Toast notifications
        let now = Instant::now();
        self.toasts.retain(|t| t.expires_at > now);
        let mut y = screen.max.y - 104.0;
        for toast in self.toasts.iter().rev() {
            let bg = if toast.is_error {
                Color32::from_rgba_unmultiplied(92, 26, 26, 236)
            } else {
                Color32::from_rgba_unmultiplied(26, 28, 36, 236)
            };
            let galley = fg.layout_no_wrap(toast.message.clone(), FontId::proportional(12.5), TEXT_PRIMARY);
            let rect = Rect::from_center_size(
                Pos2::new(screen.center().x, y),
                galley.size() + Vec2::new(28.0, 14.0),
            );
            fg.rect_filled(rect, Rounding::same(99.0), bg);
            fg.rect_stroke(rect, Rounding::same(99.0), Stroke::new(1.0_f32, SURFACE_BORDER));
            fg.galley(rect.min + Vec2::new(14.0, 7.0), galley, TEXT_PRIMARY);
            y -= 38.0;
        }
    }
}

impl eframe::App for FoldComicApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.handle_dropped_files(ctx);
        if self.active_comic.is_some() {
            self.render_reader_view(ctx);
        } else {
            self.render_main_shell(ctx);
        }
        self.render_modals_and_overlays(ctx);
    }

    fn on_exit(&mut self, _gl: Option<&eframe::glow::Context>) {
        self.flush_reading_time();
        self.save_state();
    }
}

fn upload_rgba_texture(
    ctx: &egui::Context,
    name: &str,
    page: &RgbaPage,
    opts: TextureOptions,
) -> TextureHandle {
    let img = ColorImage::from_rgba_unmultiplied(
        [page.width as usize, page.height as usize],
        &page.pixels,
    );
    ctx.load_texture(name, img, opts)
}

fn draw_brand_mark(painter: &egui::Painter, top_left: Pos2, accent: Color32) {
    let left = Rect::from_min_size(top_left, Vec2::new(10.0, 18.0));
    let right = Rect::from_min_size(top_left + Vec2::new(13.0, 0.0), Vec2::new(10.0, 18.0));
    painter.rect_filled(left, Rounding::same(2.0), TEXT_PRIMARY);
    painter.rect_filled(right, Rounding::same(2.0), accent);
}

fn paint_progress_ring(painter: &egui::Painter, rect: Rect, frac: f32, accent: Color32, pct: u32) {
    let center = rect.center();
    let radius = 24.0;
    painter.circle_stroke(center, radius, Stroke::new(4.0_f32, Color32::from_white_alpha(30)));
    if frac > 0.005 {
        let steps = (frac * 40.0).ceil().max(2.0) as usize;
        let pts: Vec<Pos2> = (0..=steps)
            .map(|i| {
                let a = -PI * 0.5 + (i as f32 / steps as f32) * frac.clamp(0.0, 1.0) * PI * 2.0;
                Pos2::new(center.x + a.cos() * radius, center.y + a.sin() * radius)
            })
            .collect();
        painter.add(Shape::line(pts, Stroke::new(4.0_f32, accent)));
    }
    painter.text(
        center,
        Align2::CENTER_CENTER,
        format!("{pct}%"),
        FontId::proportional(11.0),
        TEXT_PRIMARY,
    );
}

fn render_empty_card(ui: &mut egui::Ui, title: &str, sub: &str) {
    egui::Frame::none()
        .fill(SURFACE)
        .stroke(Stroke::new(1.0_f32, SURFACE_BORDER))
        .rounding(Rounding::same(20.0))
        .inner_margin(Margin::symmetric(24.0, 36.0))
        .show(ui, |ui| {
            ui.set_min_width(ui.available_width());
            ui.vertical_centered(|ui| {
                ui.label(RichText::new(title).size(15.0).strong().color(TEXT_PRIMARY));
                ui.add_space(6.0);
                ui.label(RichText::new(sub).size(12.5).color(TEXT_MUTED));
            });
        });
}

fn compute_ref_uv(r: PageRef, crop: NormRect) -> Rect {
    let (hx, hw) = match r.half {
        PageHalf::Full => (0.0, 1.0),
        PageHalf::Left => (0.0, 0.5),
        PageHalf::Right => (0.5, 0.5),
    };
    let u0 = crop.x + crop.w * hx;
    let u1 = crop.x + crop.w * (hx + hw);
    Rect::from_min_max(Pos2::new(u0, crop.y), Pos2::new(u1, crop.y + crop.h))
}

fn draw_slot_part(
    painter: &egui::Painter,
    dest: Rect,
    r: PageRef,
    textures: &HashMap<usize, TextureHandle>,
    crops: &HashMap<usize, NormRect>,
) {
    if let Some(tex) = textures.get(&r.page_index) {
        let crop = crops.get(&r.page_index).copied().unwrap_or(NormRect::FULL);
        let uv = compute_ref_uv(r, crop);
        painter.image(tex.id(), dest, uv, Color32::WHITE);
    }
}

fn draw_gutter_shadow(painter: &egui::Painter, frame: Rect, strength: f32) {
    if strength <= 0.01 {
        return;
    }
    let cx = frame.center().x;
    let half_w = (frame.width() * 0.045).max(16.0);
    let steps = 6;
    for i in 0..steps {
        let t = i as f32 / steps as f32;
        let alpha = ((1.0 - t) * (1.0 - t) * 0.42 * strength * 255.0).round() as u8;
        let x0 = cx - half_w * (t + 1.0 / steps as f32);
        let x1 = cx - half_w * t;
        painter.rect_filled(Rect::from_min_max(Pos2::new(x0, frame.min.y), Pos2::new(x1, frame.max.y)), Rounding::ZERO, Color32::from_black_alpha(alpha));
        let xr0 = cx + half_w * t;
        let xr1 = cx + half_w * (t + 1.0 / steps as f32);
        painter.rect_filled(Rect::from_min_max(Pos2::new(xr0, frame.min.y), Pos2::new(xr1, frame.max.y)), Rounding::ZERO, Color32::from_black_alpha(alpha));
    }
}

#[allow(clippy::too_many_arguments)]
fn paint_textured_poly(
    painter: &egui::Painter,
    poly: &[Point2D],
    origin: Pos2,
    uv_fn: impl Fn(Point2D) -> (f32, f32),
    r: PageRef,
    textures: &HashMap<usize, TextureHandle>,
    crops: &HashMap<usize, NormRect>,
    tint: Color32,
) {
    if poly.len() < 3 {
        return;
    }
    let Some(tex) = textures.get(&r.page_index) else {
        return;
    };
    let crop = crops.get(&r.page_index).copied().unwrap_or(NormRect::FULL);
    let uv_rect = compute_ref_uv(r, crop);

    let mut mesh = Mesh::with_texture(tex.id());
    for pt in poly {
        let (u, v) = uv_fn(*pt);
        let su = uv_rect.min.x + u.clamp(0.0, 1.0) * uv_rect.width();
        let sv = uv_rect.min.y + v.clamp(0.0, 1.0) * uv_rect.height();
        mesh.vertices.push(egui::epaint::Vertex { pos: Pos2::new(origin.x + pt.x, origin.y + pt.y), uv: Pos2::new(su, sv), color: tint });
    }
    for i in 1..(poly.len() - 1) {
        mesh.add_triangle(0, i as u32, (i + 1) as u32);
    }
    painter.add(Shape::mesh(mesh));
}
