mod app;

use app::FoldComicApp;
use eframe::egui;

fn main() -> eframe::Result<()> {
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_title("FOLDCOMIC")
            .with_inner_size([1180.0, 820.0])
            .with_min_inner_size([360.0, 560.0]),
        ..Default::default()
    };

    eframe::run_native(
        "FOLDCOMIC",
        options,
        Box::new(|cc| Ok(Box::new(FoldComicApp::new(cc)))),
    )
}
