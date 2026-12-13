// The bits Mods, Modpacks and Speedrun share: the big page title (with the winter flake), the web's
// filter bar input, small buttons, badges, a virtualised card grid, a confirm dialog, and an icon cache
// that fetches/decodes off the UI thread and downsamples so 56 px icons stay crisp.
#![allow(dead_code)]
use crate::kit::*;
use eframe::egui::{self, Align2, Color32, CornerRadius, FontId, Margin, Pos2, Rect, RichText, Sense, Stroke, Ui, pos2, vec2};
use std::collections::{HashMap, VecDeque};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

pub(crate) const FAINT: Color32 = Color32::from_rgb(120, 126, 138);
pub(crate) const PINK: Color32 = Color32::from_rgb(232, 170, 190);

// ---------------------------------------------------------------- title

/// The six-armed snowflake web Orbit puts after page titles in winter (drawn: no symbol fonts).
pub(crate) fn flake(p: &egui::Painter, c: Pos2, r: f32, col: Color32) {
    let st = Stroke::new(1.3, col);
    for k in 0..6 {
        let a = k as f32 * std::f32::consts::PI / 3.0 + std::f32::consts::FRAC_PI_2;
        let d = vec2(a.cos(), a.sin());
        p.line_segment([c, c + d * r], st);
        let m = c + d * r * 0.55;
        for s in [-1.0f32, 1.0] {
            let b = a + s * 0.75;
            p.line_segment([m, m + vec2(b.cos(), b.sin()) * r * 0.38], st);
        }
    }
}

/// "Mods  13 on · 1 off ..." heading row: big Poppins title, muted summary, flake in winter; `right` fills the right side.
pub(crate) fn title(ui: &mut Ui, winter: bool, text: &str, summary: &str, right: impl FnOnce(&mut Ui)) {
    reveal(ui, ("title", text), |ui| ui.horizontal(|ui| {
        ui.set_min_height(44.0);
        let r = rise_title(ui, text, display(H2), TEXT).rect;
        let mut end = r.right();
        if !summary.is_empty() {
            ui.add_space(4.0);
            let s = ui.add(egui::Label::new(RichText::new(summary).size(14.5).color(MUTED)).truncate()).rect;
            end = s.right();
        }
        if winter {
            let (fr, _) = ui.allocate_exact_size(vec2(14.0, 14.0), Sense::hover());
            flake(ui.painter(), pos2(end + 9.0, r.top() + 12.0), 5.5, PINK);
            let _ = fr;
        }
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), right);
    }));
}

/// The web's `.note`: muted 13 px paragraph, max 820 px wide.
pub(crate) fn note(ui: &mut Ui, text: &str) {
    let w = ui.available_width().min(820.0);
    reveal(ui, ("note", text), |ui| {
        ui.set_max_width(w);
        ui.label(RichText::new(text).size(NOTE).color(MUTED));
    });
}

// ---------------------------------------------------------------- inputs and buttons

/// The filter bar's search field: a glass pill, 38 px tall.
pub(crate) fn search_box(ui: &mut Ui, text: &mut String, hint: &str, width: f32) -> egui::Response {
    egui::Frame::new().fill(Color32::from_rgba_premultiplied(9, 11, 15, 200)).stroke(Stroke::new(1.0, Color32::from_white_alpha(20)))
        .corner_radius(CornerRadius::same(10)).inner_margin(Margin::symmetric(14, 4))
        .show(ui, |ui| {
            ui.add(egui::TextEdit::singleline(text).hint_text(RichText::new(hint).color(FAINT)).frame(egui::Frame::NONE).desired_width(width - 28.0).font(FontId::proportional(14.0)))
        }).inner
}

/// A quiet bordered button sized like the web's `.btn` (38 px in the filter bar, 30 px when small).
pub(crate) fn btn(ui: &mut Ui, label: &str, small: bool, enabled: bool) -> egui::Response {
    let font = FontId::proportional(if small { 13.0 } else { 14.0 });
    let g = ui.painter().layout_no_wrap(label.into(), font, TEXT);
    let size = vec2(g.size().x + if small { 24.0 } else { 32.0 }, if small { 30.0 } else { 38.0 });
    let (rect, resp) = ui.allocate_exact_size(size, if enabled { Sense::click() } else { Sense::hover() });
    let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered() && enabled, 0.12);
    let p = ui.painter();
    p.rect_filled(rect, CornerRadius::same(10), Color32::from_white_alpha((10.0 + 10.0 * h) as u8));
    p.rect_stroke(rect, CornerRadius::same(10), Stroke::new(1.0, Color32::from_white_alpha((30.0 + 30.0 * h) as u8)), egui::StrokeKind::Inside);
    p.galley(rect.center() - g.size() / 2.0, g, if enabled { TEXT } else { DIM });
    resp
}

/// The striped primary button at the web's sizes (Install / Play / Create).
pub(crate) fn primary(ui: &mut Ui, label: &str, small: bool, enabled: bool) -> egui::Response {
    let font = FontId::proportional(if small { 13.0 } else { 14.0 });
    let w = ui.painter().layout_no_wrap(label.into(), font, TEXT).size().x + if small { 26.0 } else { 36.0 };
    let size = vec2(w, if small { 30.0 } else { 38.0 });
    if enabled { return candy_button_sized(ui, label, size, small); }
    let (rect, resp) = ui.allocate_exact_size(size, Sense::hover());
    ui.painter().rect_filled(rect, CornerRadius::same(10), Color32::from_white_alpha(18));
    ui.painter().text(rect.center(), Align2::CENTER_CENTER, label, FontId::proportional(if small { 13.0 } else { 14.0 }), DIM);
    resp
}

fn candy_button_sized(ui: &mut Ui, label: &str, size: egui::Vec2, small: bool) -> egui::Response {
    if !small { return candy_button(ui, label, size); }
    // the kit's candy button with a 13 px label
    let (rect, resp) = ui.allocate_exact_size(size, Sense::click());
    let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered(), 0.12);
    let p = ui.painter();
    if h > 0.0 { p.rect_filled(rect.expand(2.0 * h), CornerRadius::same(11), Color32::from_white_alpha((20.0 * h) as u8)); }
    p.rect_filled(rect, CornerRadius::same(9), Color32::from_rgb(238, 240, 244));
    let clip = p.with_clip_rect(rect.shrink(1.0));
    let mut x = rect.left() - rect.height();
    while x < rect.right() {
        clip.add(egui::Shape::convex_polygon(vec![pos2(x, rect.bottom()), pos2(x + 6.0, rect.bottom()), pos2(x + 6.0 + rect.height() * 0.6, rect.top()), pos2(x + rect.height() * 0.6, rect.top())], Color32::from_rgba_unmultiplied(228, 168, 186, 70), Stroke::NONE));
        x += 14.0;
    }
    p.rect_stroke(rect, CornerRadius::same(9), Stroke::new(1.0, Color32::from_rgba_unmultiplied(230, 160, 180, 120)), egui::StrokeKind::Inside);
    p.text(rect.center(), Align2::CENTER_CENTER, label, FontId::proportional(13.0), Color32::from_rgb(16, 17, 21));
    resp
}

/// A small caps badge painted at `at` (left-centre); returns its width. kind: ok | check | risk | warn | dim.
pub(crate) fn badge(p: &egui::Painter, at: Pos2, text: &str, kind: &str) -> f32 {
    let (bg, fg) = match kind {
        "ok" => (Color32::from_rgba_unmultiplied(143, 214, 170, 30), GOOD),
        "check" | "warn" => (Color32::from_rgba_unmultiplied(255, 200, 87, 40), Color32::from_rgb(255, 200, 87)),
        "risk" => (Color32::from_rgba_unmultiplied(232, 195, 138, 40), Color32::from_rgb(232, 195, 138)),
        _ => (Color32::from_white_alpha(16), MUTED),
    };
    let spaced: String = text.chars().flat_map(|c| [c, '\u{200A}']).collect::<String>().trim_end().to_string();
    let g = p.layout_no_wrap(spaced, FontId::proportional(9.0), fg);
    let r = Rect::from_min_size(pos2(at.x, at.y - 7.0), vec2(g.size().x + 11.0, 14.0));
    p.rect_filled(r, CornerRadius::same(4), bg);
    p.galley(pos2(r.left() + 5.5, r.center().y - g.size().y / 2.0), g, fg);
    r.width()
}

/// Text that is cut with an ellipsis to fit `max_w`; returns the painted width.
pub(crate) fn text_fit(p: &egui::Painter, at: Pos2, text: &str, font: FontId, col: Color32, max_w: f32) -> f32 {
    let mut job = egui::text::LayoutJob::simple_singleline(text.to_string(), font, col);
    job.wrap = egui::text::TextWrapping::truncate_at_width(max_w.max(1.0));
    let g = p.layout_job(job);
    let w = g.size().x;
    p.galley(pos2(at.x, at.y - g.size().y / 2.0), g, col);
    w
}

/// Wrapped text clamped to `lines`, painted from `at` (top-left).
pub(crate) fn text_clamp(p: &egui::Painter, at: Pos2, text: &str, font: FontId, col: Color32, max_w: f32, lines: usize) {
    let mut job = egui::text::LayoutJob::single_section(text.to_string(), egui::TextFormat::simple(font, col));
    job.wrap = egui::text::TextWrapping { max_width: max_w, max_rows: lines, break_anywhere: false, overflow_character: Some('…') };
    p.galley(at, p.layout_job(job), col);
}

/// A drawn magnifier, for empty search results.
pub(crate) fn letter_tile(p: &egui::Painter, r: Rect, radius: u8, letter: &str, size: f32) {
    p.rect_filled(r, CornerRadius::same(radius), Color32::from_white_alpha(18));
    p.text(r.center(), Align2::CENTER_CENTER, letter.chars().next().unwrap_or('?').to_uppercase().to_string(), FontId::proportional(size), FAINT);
}

/// A web-style `<select>`: glass button with a chevron, popup list; true when changed.
pub(crate) fn select(ui: &mut Ui, id: &str, items: &[(&str, &str)], sel: &mut String, width: f32) -> bool {
    // The web's <select>: a 38 px glass field with the value and a chevron; its list opens as Orbit's own popup
    // (dark glass, rounded rows, a tick on the current one) instead of egui's ComboBox. Esc or a click outside closes it.
    let cur = items.iter().find(|i| i.0 == sel.as_str()).map(|i| i.1).unwrap_or(items[0].1);
    let ctx = ui.ctx().clone();
    let open_id = egui::Id::unique(("orbit-select", id));
    let mut open = ctx.data(|d| d.get_temp::<bool>(open_id)).unwrap_or(false);
    let (rect, resp) = ui.allocate_exact_size(vec2(width, 38.0), Sense::click());
    if resp.clicked() { open = !open; }
    let h = ctx.animate_bool_with_time(resp.id, resp.hovered() || open, 0.15);
    let p = ui.painter();
    p.rect_filled(rect, CornerRadius::same(10), Color32::from_rgba_premultiplied(9, 11, 15, 200));
    p.rect_stroke(rect, CornerRadius::same(10), Stroke::new(1.0, if open { Color32::from_rgba_unmultiplied(232, 234, 237, 98) } else { Color32::from_white_alpha((20.0 + 18.0 * h) as u8) }), egui::StrokeKind::Inside);
    p.text(pos2(rect.left() + 13.0, rect.center().y), Align2::LEFT_CENTER, cur, FontId::proportional(14.0), TEXT);
    let c = pos2(rect.right() - 16.0, rect.center().y);
    let k = ctx.animate_bool_with_time(open_id.with("chev"), open, 0.15);
    let d = 3.5 * (1.0 - 2.0 * k);
    p.add(egui::Shape::line(vec![c + vec2(-4.0, -d * 0.5), c + vec2(0.0, d * 0.5), c + vec2(4.0, -d * 0.5)], Stroke::new(1.4, if h > 0.5 { TEXT } else { MUTED })));
    let mut changed = false;
    if open {
        let a = ctx.animate_bool_with_time(open_id.with("pop"), true, if ctx.data(|d| d.get_temp::<bool>(egui::Id::unique("fx-motion"))).unwrap_or(true) { 0.16 } else { 0.0 });
        let area = egui::Area::new(open_id.with("area")).order(egui::Order::Foreground).fixed_pos(rect.left_bottom() + vec2(0.0, 6.0 - (1.0 - a) * 4.0)).show(&ctx, |ui| {
            ui.multiply_opacity(a);
            egui::Frame::new().fill(Color32::from_rgb(16, 18, 23)).stroke(Stroke::new(1.0, Color32::from_white_alpha(24))).corner_radius(CornerRadius::same(12)).inner_margin(Margin::same(5))
                .shadow(egui::Shadow { offset: [0, 14], blur: 34, spread: 0, color: Color32::from_black_alpha(150) })
                .show(ui, |ui| {
                    ui.spacing_mut().item_spacing.y = 2.0;
                    let w = width.max(170.0) - 10.0;
                    for (v, label) in items {
                        let on = sel == v;
                        let (r, rr) = ui.allocate_exact_size(vec2(w, 32.0), Sense::click());
                        let hv = ui.ctx().animate_bool_with_time(rr.id, rr.hovered(), 0.1);
                        if on || hv > 0.0 { ui.painter().rect_filled(r, CornerRadius::same(8), Color32::from_white_alpha(if on { 16 } else { (10.0 * hv) as u8 })); }
                        ui.painter().text(pos2(r.left() + 10.0, r.center().y), Align2::LEFT_CENTER, *label, FontId::proportional(13.5), if on || hv > 0.5 { TEXT } else { MUTED });
                        if on {
                            let t = pos2(r.right() - 16.0, r.center().y);
                            ui.painter().add(egui::Shape::line(vec![t + vec2(-4.0, 0.0), t + vec2(-1.2, 3.0), t + vec2(4.0, -3.2)], Stroke::new(1.6, ACCENT)));
                        }
                        if rr.clicked() { if !on { *sel = v.to_string(); changed = true; } open = false; }
                    }
                });
        });
        let out = ctx.input(|i| i.pointer.any_pressed()) && ctx.pointer_interact_pos().is_some_and(|q| !area.response.rect.contains(q) && !rect.contains(q));
        if out || ctx.input(|i| i.key_pressed(egui::Key::Escape)) { open = false; }
        if std::env::var("ORBIT_SELECT_OPEN").is_ok_and(|v| v == id) { open = true; } // test hook: keep it open for a screenshot
    } else if std::env::var("ORBIT_SELECT_OPEN").is_ok_and(|v| v == id) && !ctx.data(|d| d.get_temp::<bool>(open_id.with("t"))).unwrap_or(false) {
        ctx.data_mut(|d| d.insert_temp(open_id.with("t"), true)); open = true; ctx.request_repaint();
    }
    if !open { ctx.animate_bool_with_time(open_id.with("pop"), false, 0.0); }
    ctx.data_mut(|d| d.insert_temp(open_id, open));
    changed
}

// ---------------------------------------------------------------- grid

/// A virtualised card grid filling the remaining height: columns from `min_w`, only visible rows are built.
/// `cell(ui, rect, index)`; returns true when the last row is on screen (for infinite scroll).
pub(crate) fn grid(ui: &mut Ui, id: &str, n: usize, min_w: f32, gap: f32, row_h: f32, mut cell: impl FnMut(&mut Ui, Rect, usize)) -> bool {
    let w = ui.available_width();
    let cols = (((w + gap) / (min_w + gap)).floor() as usize).max(1);
    let cw = (w - gap * (cols - 1) as f32) / cols as f32;
    let rows = n.div_ceil(cols);
    let mut at_end = false;
    ui.spacing_mut().item_spacing.y = gap;
    egui::ScrollArea::vertical().id_salt(id).auto_shrink(false).show_rows(ui, row_h, rows, |ui, range| {
        ui.spacing_mut().item_spacing.y = gap;
        for r in range.clone() {
            let (row, _) = ui.allocate_exact_size(vec2(w - 2.0, row_h), Sense::hover());
            for c in 0..cols {
                let i = r * cols + c;
                if i >= n { break; }
                let rect = Rect::from_min_size(pos2(row.left() + c as f32 * (cw + gap), row.top()), vec2(cw - if c == cols - 1 { 2.0 } else { 0.0 }, row_h));
                reveal_at(ui, (id, i), rect, |ui| cell(ui, rect, i));
            }
        }
        if range.end >= rows { at_end = true; }
    });
    at_end
}

/// The glass card background with the web's hover lift; returns the click response.
pub(crate) fn card(ui: &mut Ui, rect: Rect, id: impl std::hash::Hash + std::fmt::Debug, winter: bool, highlight: bool) -> egui::Response {
    let resp = ui.interact(rect, ui.scope_id().with(id), Sense::hover());
    let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered(), 0.15);
    let p = ui.painter();
    let fill = GLASS.lerp_to_gamma(GLASS_HI, h * 0.6);
    p.rect_filled(rect, CornerRadius::same(12), fill);
    p.rect_stroke(rect, CornerRadius::same(12), Stroke::new(1.0, Color32::from_white_alpha(if highlight { 56 } else { (16.0 + 18.0 * h) as u8 })), egui::StrokeKind::Inside);
    if winter { p.line_segment([pos2(rect.left() + 12.0, rect.top() + 0.5), pos2(rect.right() - 12.0, rect.top() + 0.5)], Stroke::new(1.0, Color32::from_rgba_unmultiplied(230, 238, 245, 60))); }
    resp
}

/// A centered muted message inside the grid area (Searching..., no results).
pub(crate) fn empty(ui: &mut Ui, text: &str) {
    ui.add_space(28.0);
    ui.label(RichText::new(text).color(MUTED));
}

// ---------------------------------------------------------------- confirm

/// A question waiting for Yes/No (web `modal`). `tag` says what to do on yes.
#[derive(Clone)]
pub(crate) struct Confirm { pub title: String, pub text: String, pub yes: String, pub danger: bool, pub tag: String }

/// Draws the dialog; Some(true/false) when answered.
pub(crate) fn confirm(ctx: &egui::Context, c: &Confirm) -> Option<bool> {
    let mut out = None;
    let m = egui::Modal::new(egui::Id::unique("orbit-confirm")).backdrop_color(Color32::from_black_alpha(150))
        .frame(egui::Frame::new().fill(Color32::from_rgb(16, 18, 23)).stroke(Stroke::new(1.0, Color32::from_white_alpha(26))).corner_radius(CornerRadius::same(16)).inner_margin(Margin::same(22)))
        .show(ctx, |ui| {
            ui.set_width(400.0);
            ui.label(RichText::new(&c.title).font(display(19.0)).color(TEXT));
            ui.add_space(4.0);
            ui.label(RichText::new(&c.text).size(13.5).color(MUTED));
            ui.add_space(14.0);
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                ui.spacing_mut().item_spacing.x = 8.0;
                if primary(ui, &c.yes, true, true).clicked() { out = Some(true); }
                if btn(ui, "Cancel", true, true).clicked() { out = Some(false); }
            });
        });
    if m.should_close() && out.is_none() { out = Some(false); }
    out
}

// ---------------------------------------------------------------- icons

type Loader = Box<dyn FnOnce() -> Option<Vec<u8>> + Send>;
enum Slot { Loading, Ready(egui::TextureHandle), Failed }
struct Pipe { queue: Mutex<VecDeque<(String, Loader, u32)>>, done: Mutex<Vec<(String, Option<(egui::ColorImage, bool)>)>>, workers: AtomicUsize }

/// Icons by key, loaded on worker threads (newest request first, so the rows on screen win when scrolling fast).
pub(crate) struct Icons { slots: HashMap<String, Slot>, pipe: Arc<Pipe> }
impl Default for Icons {
    fn default() -> Self { Icons { slots: HashMap::new(), pipe: Arc::new(Pipe { queue: Mutex::new(VecDeque::new()), done: Mutex::new(vec![]), workers: AtomicUsize::new(0) }) } }
}

/// Decode, crop to a square (CSS cover) and downsample to `px` with Lanczos; tiny pixel-art icons stay sharp.
fn prepare(bytes: &[u8], px: u32) -> Option<(egui::ColorImage, bool)> {
    let img = image::load_from_memory(bytes).ok()?.to_rgba8();
    let (w, h) = img.dimensions();
    let s = w.min(h).max(1);
    let img = image::imageops::crop_imm(&img, (w - s) / 2, (h - s) / 2, s, s).to_image();
    let pixel = s <= 64;
    let img = if !pixel && s > px { image::imageops::resize(&img, px, px, image::imageops::FilterType::Lanczos3) } else { img };
    Some((egui::ColorImage::from_rgba_unmultiplied([img.width() as usize, img.height() as usize], img.as_raw()), pixel))
}

impl Icons {
    /// An icon from a URL (Modrinth CDN).
    pub(crate) fn url(&mut self, ctx: &egui::Context, url: &str, px: u32) -> Option<egui::TextureHandle> {
        let u = url.to_string();
        self.get(ctx, url, px, move || crate::net::get_bytes(&u).ok())
    }
    /// An icon from any loader (e.g. a jar entry), cached by `key`.
    pub(crate) fn get(&mut self, ctx: &egui::Context, key: &str, px: u32, load: impl FnOnce() -> Option<Vec<u8>> + Send + 'static) -> Option<egui::TextureHandle> {
        for (k, img) in self.pipe.done.lock().unwrap().drain(..) {
            self.slots.insert(k.clone(), match img {
                Some((img, pixel)) => Slot::Ready(ctx.load_texture(k, img, if pixel { egui::TextureOptions::NEAREST } else { egui::TextureOptions { mipmap_mode: Some(egui::TextureFilter::Linear), ..egui::TextureOptions::LINEAR } })),
                None => Slot::Failed,
            });
        }
        match self.slots.get(key) {
            Some(Slot::Ready(t)) => return Some(t.clone()),
            Some(_) => return None,
            None => {}
        }
        self.slots.insert(key.to_string(), Slot::Loading);
        self.pipe.queue.lock().unwrap().push_back((key.to_string(), Box::new(load), px));
        if self.pipe.workers.load(Ordering::SeqCst) < 6 {
            self.pipe.workers.fetch_add(1, Ordering::SeqCst);
            let (pipe, ctx) = (self.pipe.clone(), ctx.clone());
            std::thread::spawn(move || {
                loop {
                    let job = pipe.queue.lock().unwrap().pop_back();
                    let Some((k, load, px)) = job else { break };
                    let img = load().and_then(|b| prepare(&b, px));
                    pipe.done.lock().unwrap().push((k, img));
                    ctx.request_repaint();
                }
                pipe.workers.fetch_sub(1, Ordering::SeqCst);
            });
        }
        None
    }
    /// Forget everything (after mods change on disk).
    pub(crate) fn clear(&mut self) { self.slots.clear(); }
}

/// Paints a texture (or a letter tile while it loads) into `r` with rounded corners.
pub(crate) fn paint_icon(ui: &Ui, tex: Option<&egui::TextureHandle>, r: Rect, radius: u8, letter: &str, letter_size: f32) {
    match tex {
        Some(t) => {
            ui.painter().rect_filled(r, CornerRadius::same(radius), Color32::from_white_alpha(18));
            egui::Image::from_texture(egui::load::SizedTexture::new(t.id(), r.size())).corner_radius(CornerRadius::same(radius)).paint_at(ui, r);
        }
        None => letter_tile(ui.painter(), r, radius, letter, letter_size),
    }
}

/// Opens a link in the default browser (only https; the Speedrun guide's allow-list lives with the caller).
pub(crate) fn open_url(url: &str) {
    if url.starts_with("https://") { let _ = std::process::Command::new("explorer").arg(url).spawn(); }
}

#[cfg(test)]
mod tests {
    #[test]
    fn icons_are_downsampled_and_cropped() {
        let img = image::RgbaImage::from_pixel(400, 300, image::Rgba([10, 20, 30, 255]));
        let mut png = Vec::new();
        image::DynamicImage::ImageRgba8(img).write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).unwrap();
        let (c, pixel) = super::prepare(&png, 112).unwrap();
        assert_eq!(c.size(), [112, 112]);
        assert!(!pixel);
        let small = image::RgbaImage::from_pixel(16, 16, image::Rgba([1, 2, 3, 255]));
        let mut png = Vec::new();
        image::DynamicImage::ImageRgba8(small).write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).unwrap();
        let (c, pixel) = super::prepare(&png, 112).unwrap();
        assert_eq!(c.size(), [16, 16]);
        assert!(pixel);
    }
}

/// Sub-tab segmented control that keeps its order inside right-to-left rows (the kit one flips there).
/// `small` = the web's `.subtabs.small`. True when changed.
pub(crate) fn subtabs(ui: &mut Ui, items: &[&str], sel: &mut usize, small: bool) -> bool {
    let font = FontId::proportional(if small { 13.0 } else { 13.5 });
    let gs: Vec<_> = items.iter().map(|t| ui.painter().layout_no_wrap(t.to_string(), font.clone(), TEXT)).collect();
    let (padx, h) = (if small { 26.0 } else { 30.0 }, if small { 28.0 } else { 30.0 });
    let w: f32 = gs.iter().map(|g| g.size().x + padx).sum::<f32>() + 4.0 * (items.len() as f32 - 1.0) + 8.0;
    let (rect, _) = ui.allocate_exact_size(vec2(w, h + 8.0), Sense::hover());
    let p = ui.painter().clone();
    p.rect_filled(rect, CornerRadius::same(12), Color32::from_white_alpha(6));
    p.rect_stroke(rect, CornerRadius::same(12), Stroke::new(1.0, Color32::from_white_alpha(18)), egui::StrokeKind::Inside);
    let mut x = rect.left() + 4.0;
    let mut changed = false;
    for (i, g) in gs.into_iter().enumerate() {
        let r = Rect::from_min_size(pos2(x, rect.top() + 4.0), vec2(g.size().x + padx, h));
        x = r.right() + 4.0;
        let resp = ui.interact(r, ui.scope_id().with(("subtab", i, items[0])), Sense::click());
        let on = *sel == i;
        if on { p.rect_filled(r, CornerRadius::same(9), Color32::from_white_alpha(26)); candy_underline(&p, Rect::from_center_size(pos2(r.center().x, r.bottom() - 1.0), vec2(r.width() - 18.0, 2.0))); }
        else if resp.hovered() { p.rect_filled(r, CornerRadius::same(9), Color32::from_white_alpha(10)); }
        p.galley(r.center() - g.size() / 2.0, g, if on { TEXT } else { MUTED });
        if resp.clicked() && !on { *sel = i; changed = true; }
    }
    changed
}
