// Log: the game's output, coloured like web Orbit's console (Orbit lines, freezes, warnings, errors).
use crate::App;
use crate::kit::*;
use eframe::egui::{self, Align, Color32, CornerRadius, Layout, Margin, Rect, RichText, Stroke};

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, _t: f32) {
    ui.scope_builder(egui::UiBuilder::new().max_rect(center_col(content, 1120.0)), |ui| page(app, ui));
}

fn colour(l: &str) -> Color32 {
    if l.contains("Pause - pollEvents") || l.contains("[Orbit] Hitch") { Color32::from_rgb(236, 170, 190) }
    else if l.starts_with("[Orbit]") || l.contains("[STDOUT]: [Orbit]") { GOOD }
    else if l.contains("ERROR") || l.contains("FATAL") || l.contains("Exception") { Color32::from_rgb(240, 160, 130) }
    else if l.contains("WARN") { WARN }
    else { Color32::from_rgb(178, 184, 196) }
}

fn buttons(app: &mut App, ui: &mut egui::Ui) {
    if ghost_button(ui, "Clear").clicked() { app.shared.lock().unwrap().log.clear(); }
    if ghost_button(ui, "Copy").clicked() { let t = app.shared.lock().unwrap().log.iter().cloned().collect::<Vec<_>>().join("\n"); ui.ctx().copy_text(t); app.toast("Log copied."); }
    if ghost_button(ui, "Logs folder").clicked() { let p = app.paths.data.join("logs"); let _ = std::fs::create_dir_all(&p); super::tune::sh::open(&p.display().to_string()); }
}

fn page(app: &mut App, ui: &mut egui::Ui) {
    reveal(ui, "log-head", |ui| ui.horizontal(|ui| {
           tools_title(ui, "Log", app.winter);
           ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
               buttons(app, ui);
           });
       }));
    ui.add_space(8.0);
    let log = app.shared.lock().unwrap().log.clone();
    egui::Frame::new().fill(Color32::from_rgba_premultiplied(3, 4, 6, 225)).stroke(Stroke::new(1.0, Color32::from_white_alpha(16))).corner_radius(CornerRadius::same(R)).inner_margin(Margin::same(16)).show(ui, |ui| {
        ui.set_width(ui.available_width());
        ui.set_min_height(ui.available_height());
        if log.is_empty() { ui.label(RichText::new("The game's output shows here once you press Play.").monospace().size(12.0).color(DIM)); }
        egui::ScrollArea::both().auto_shrink(false).stick_to_bottom(true).show_rows(ui, 16.0, log.len(), |ui, range| {
            for l in log.range(range) { ui.label(RichText::new(l).monospace().size(12.0).color(colour(l))); }
        });
    });
}
