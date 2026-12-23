use crate::crop::{compute_normalized_crop_box, extract_accent_color};
use crate::sample::{render_sample_page, sample_page_metas};
use crate::types::{
    natural_cmp, ComicFormat, NormRect, PageMeta, Rgb, RgbaPage, SAMPLE_ID, SAMPLE_TITLE,
};
use image::ImageReader;
use std::collections::{HashMap, VecDeque};
use std::fs::{self, File};
use std::io::{Cursor, Read};
use std::path::{Path, PathBuf};
use thiserror::Error;
use zip::ZipArchive;

#[derive(Debug, Error)]
pub enum ArchiveError {
    #[error("I/O error: {0}")]
    Io(#[from] std::io::Error),
    #[error("ZIP/CBZ archive error: {0}")]
    Zip(#[from] zip::result::ZipError),
    #[error("Image decode error: {0}")]
    Image(#[from] image::ImageError),
    #[error("No supported comic page images found in source")]
    NoPages,
    #[error("Unsupported file format: {0}")]
    UnsupportedFormat(String),
}

fn is_image_ext(path: &str) -> bool {
    let lower = path.to_ascii_lowercase();
    lower.ends_with(".jpg")
        || lower.ends_with(".jpeg")
        || lower.ends_with(".png")
        || lower.ends_with(".webp")
        || lower.ends_with(".bmp")
        || lower.ends_with(".gif")
}

#[derive(Debug)]
enum ComicSource {
    Sample,
    Cbz {
        path: PathBuf,
        entries: Vec<String>,
    },
    ImageFiles {
        paths: Vec<PathBuf>,
    },
}

/// Active loaded comic book with page metadata, bounded LRU bitmap cache, and auto-crop cache.
pub struct LoadedComic {
    pub id: String,
    pub title: String,
    pub format: ComicFormat,
    pub source_path: Option<PathBuf>,
    pub pages: Vec<PageMeta>,
    pub accent: Rgb,
    source: ComicSource,
    cache: HashMap<usize, RgbaPage>,
    lru_order: VecDeque<usize>,
    crop_cache: HashMap<usize, NormRect>,
    max_cached_pages: usize,
}

impl LoadedComic {
    pub fn open_sample(target_w: u32) -> Self {
        let pages = sample_page_metas();
        let mut comic = Self {
            id: SAMPLE_ID.to_string(),
            title: SAMPLE_TITLE.to_string(),
            format: ComicFormat::Vector,
            source_path: None,
            pages,
            accent: Rgb::DEFAULT_ACCENT,
            source: ComicSource::Sample,
            cache: HashMap::new(),
            lru_order: VecDeque::new(),
            crop_cache: HashMap::new(),
            max_cached_pages: 8,
        };
        if let Some(cover) = comic.get_page(0, target_w) {
            comic.accent = extract_accent_color(&cover);
        }
        comic
    }

    pub fn open_path(path: &Path) -> Result<Self, ArchiveError> {
        if path.is_dir() {
            let mut paths: Vec<PathBuf> = fs::read_dir(path)?
                .filter_map(|e| e.ok())
                .map(|e| e.path())
                .filter(|p| {
                    p.is_file()
                        && p.file_name()
                            .and_then(|n| n.to_str())
                            .map(is_image_ext)
                            .unwrap_or(false)
                })
                .collect();
            paths.sort_by(|a, b| {
                natural_cmp(
                    &a.file_name().unwrap_or_default().to_string_lossy(),
                    &b.file_name().unwrap_or_default().to_string_lossy(),
                )
            });
            return Self::open_image_files(
                paths,
                path.file_name()
                    .unwrap_or_default()
                    .to_string_lossy()
                    .to_string(),
            );
        }

        let ext = path
            .extension()
            .and_then(|e| e.to_str())
            .unwrap_or("")
            .to_ascii_lowercase();

        match ext.as_str() {
            "cbz" | "zip" => Self::open_cbz(path),
            "png" | "jpg" | "jpeg" | "webp" | "bmp" | "gif" => {
                let title = path
                    .file_stem()
                    .unwrap_or_default()
                    .to_string_lossy()
                    .to_string();
                Self::open_image_files(vec![path.to_path_buf()], title)
            }
            other => Err(ArchiveError::UnsupportedFormat(other.to_string())),
        }
    }

    pub fn open_cbz(path: &Path) -> Result<Self, ArchiveError> {
        let file = File::open(path)?;
        let mut archive = ZipArchive::new(file)?;

        let mut entries = Vec::new();
        for i in 0..archive.len() {
            let entry = archive.by_index(i)?;
            let name = entry.name().to_string();
            if entry.is_file()
                && is_image_ext(&name)
                && !name.starts_with("__MACOSX")
                && !name.contains("/.")
            {
                entries.push(name);
            }
        }
        entries.sort_by(|a, b| natural_cmp(a, b));
        if entries.is_empty() {
            return Err(ArchiveError::NoPages);
        }

        let mut pages = Vec::with_capacity(entries.len());
        for (index, name) in entries.iter().enumerate() {
            let mut entry = archive.by_name(name)?;
            let mut buf = Vec::with_capacity(entry.size() as usize);
            entry.read_to_end(&mut buf)?;
            let (w, h) = ImageReader::new(Cursor::new(&buf))
                .with_guessed_format()?
                .into_dimensions()
                .unwrap_or((800, 1200));
            pages.push(PageMeta {
                index,
                width: w,
                height: h,
            });
        }

        let title = path
            .file_stem()
            .unwrap_or_default()
            .to_string_lossy()
            .to_string();
        let canonical = fs::canonicalize(path).unwrap_or_else(|_| path.to_path_buf());
        let id = format!("cbz:{}", canonical.display());

        let mut comic = Self {
            id,
            title,
            format: ComicFormat::Cbz,
            source_path: Some(canonical),
            pages,
            accent: Rgb::DEFAULT_ACCENT,
            source: ComicSource::Cbz {
                path: path.to_path_buf(),
                entries,
            },
            cache: HashMap::new(),
            lru_order: VecDeque::new(),
            crop_cache: HashMap::new(),
            max_cached_pages: 10,
        };
        if let Some(cover) = comic.get_page(0, 600) {
            comic.accent = extract_accent_color(&cover);
        }
        Ok(comic)
    }

    pub fn open_image_files(paths: Vec<PathBuf>, title: String) -> Result<Self, ArchiveError> {
        if paths.is_empty() {
            return Err(ArchiveError::NoPages);
        }
        let mut pages = Vec::with_capacity(paths.len());
        for (index, p) in paths.iter().enumerate() {
            let (w, h) = ImageReader::open(p)?
                .with_guessed_format()?
                .into_dimensions()
                .unwrap_or((800, 1200));
            pages.push(PageMeta {
                index,
                width: w,
                height: h,
            });
        }

        let id = format!("img:{}", paths[0].display());
        let source_path = paths[0].parent().map(Path::to_path_buf);

        let mut comic = Self {
            id,
            title,
            format: ComicFormat::Images,
            source_path,
            pages,
            accent: Rgb::DEFAULT_ACCENT,
            source: ComicSource::ImageFiles { paths },
            cache: HashMap::new(),
            lru_order: VecDeque::new(),
            crop_cache: HashMap::new(),
            max_cached_pages: 10,
        };
        if let Some(cover) = comic.get_page(0, 600) {
            comic.accent = extract_accent_color(&cover);
        }
        Ok(comic)
    }

    /// Loads (or serves from bounded LRU cache) a decoded RGBA8 page.
    pub fn get_page(&mut self, page_index: usize, target_w: u32) -> Option<RgbaPage> {
        if page_index >= self.pages.len() {
            return None;
        }
        if let Some(cached) = self.cache.get(&page_index).cloned() {
            self.touch_lru(page_index);
            return Some(cached);
        }

        let decoded = self.decode_raw(page_index, target_w)?;
        self.insert_cache(page_index, decoded.clone());
        Some(decoded)
    }

    pub fn get_crop_box(&mut self, page_index: usize, target_w: u32) -> NormRect {
        if let Some(existing) = self.crop_cache.get(&page_index).copied() {
            return existing;
        }
        let rect = self
            .get_page(page_index, target_w)
            .map(|p| compute_normalized_crop_box(&p))
            .unwrap_or(NormRect::FULL);
        self.crop_cache.insert(page_index, rect);
        rect
    }

    pub fn cached_count(&self) -> usize {
        self.cache.len()
    }

    fn touch_lru(&mut self, page_index: usize) {
        self.lru_order.retain(|&idx| idx != page_index);
        self.lru_order.push_back(page_index);
    }

    fn insert_cache(&mut self, page_index: usize, page: RgbaPage) {
        self.cache.insert(page_index, page);
        self.touch_lru(page_index);
        while self.lru_order.len() > self.max_cached_pages {
            if let Some(oldest) = self.lru_order.pop_front() {
                self.cache.remove(&oldest);
            }
        }
    }

    fn decode_raw(&self, page_index: usize, target_w: u32) -> Option<RgbaPage> {
        match &self.source {
            ComicSource::Sample => render_sample_page(page_index, target_w),
            ComicSource::Cbz { path, entries } => {
                let name = entries.get(page_index)?;
                let file = File::open(path).ok()?;
                let mut archive = ZipArchive::new(file).ok()?;
                let mut entry = archive.by_name(name).ok()?;
                let mut buf = Vec::with_capacity(entry.size() as usize);
                entry.read_to_end(&mut buf).ok()?;
                let img = image::load_from_memory(&buf).ok()?;
                let resized = downscale_if_needed(img, target_w.max(1200));
                let rgba = resized.to_rgba8();
                Some(RgbaPage::new(rgba.width(), rgba.height(), rgba.into_raw()))
            }
            ComicSource::ImageFiles { paths } => {
                let p = paths.get(page_index)?;
                let img = image::open(p).ok()?;
                let resized = downscale_if_needed(img, target_w.max(1200));
                let rgba = resized.to_rgba8();
                Some(RgbaPage::new(rgba.width(), rgba.height(), rgba.into_raw()))
            }
        }
    }
}

fn downscale_if_needed(img: image::DynamicImage, max_w: u32) -> image::DynamicImage {
    if img.width() > max_w {
        let ratio = max_w as f32 / img.width() as f32;
        let new_h = ((img.height() as f32) * ratio).round().max(1.0) as u32;
        img.resize(max_w, new_h, image::imageops::FilterType::Triangle)
    } else {
        img
    }
}
