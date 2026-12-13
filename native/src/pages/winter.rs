// Winter: the calendar (days played unlock capes), your points, and buying a missed cape (click twice).
// Port of ui/winter.js + src/winter.js. Better than the web: the file is watched, so minutes counted by a
// running game tick up live, and animated capes play on hover from frames decoded off the UI thread.
mod cal;

use crate::kit::*;
use crate::{App, sys};
use eframe::egui::{self, Align2, Color32, CornerRadius, FontId, Rect, RichText, Sense, Stroke, TextureHandle, pos2, vec2};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Instant, SystemTime};

const GOLD: Color32 = Color32::from_rgb(232, 195, 138);
const SOFT: Color32 = Color32::from_rgb(168, 173, 187);

type Frames = Arc<Mutex<HashMap<String, Vec<egui::ColorImage>>>>;

#[derive(Default)]
struct WinterState {
    loaded: bool,
    state: Option<cal::Winter>,
    mtime: Option<SystemTime>,
    checked: Option<Instant>,
    armed: Option<(String, Instant)>,
    // cape fronts: (normal, dimmed) per id; animation frames per id (decoded on demand)
    decoded: Frames,
    fronts: HashMap<String, (TextureHandle, TextureHandle)>,
    frames_in: Frames,
    frames: HashMap<String, Vec<TextureHandle>>,
    frames_asked: Vec<String>,
    scroll_init: bool,
}

/// Orbit's assets folder (capes, packs): next to the exe, the installed Electron Orbit, or the source tree.
pub(crate) fn assets_dir() -> Option<PathBuf> {
    let exe = std::env::current_exe().ok()?.parent()?.to_path_buf();
    let home = PathBuf::from(std::env::var("USERPROFILE").unwrap_or_default());
    let local = PathBuf::from(std::env::var("LOCALAPPDATA").unwrap_or_default());
    [exe.join("assets"), local.join("Programs\\Orbit\\resources\\app\\assets"), home.join("Downloads\\orbit\\assets")].into_iter().find(|p| p.join("capes").is_dir())
}

/// The front of a cape texture (x 1..11, y 1..17 of a 64x32 layout), at whatever resolution the file has.
fn cape_front(path: &std::path::Path) -> Option<egui::ColorImage> {
    let img = image::open(path).ok()?.to_rgba8();
    let (u, v) = (img.width() as f32 / 64.0, img.height() as f32 / 32.0);
    let crop = image::imageops::crop_imm(&img, u.round() as u32, v.round() as u32, (10.0 * u).round() as u32, (16.0 * v).round() as u32).to_image();
    let crop = if crop.width() > 200 { image::imageops::resize(&crop, 160, 256, image::imageops::FilterType::Triangle) } else { crop };
    Some(egui::ColorImage::from_rgba_unmultiplied([crop.width() as usize, crop.height() as usize], crop.as_raw()))
}

/// The web's `saturate(.55) brightness(.6)` for capes you don't own yet.
fn dim(img: &egui::ColorImage) -> egui::ColorImage {
    let mut out = img.clone();
    for p in out.pixels_mut() {
        let (r, g, b) = (p.r() as f32, p.g() as f32, p.b() as f32);
        let l = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        let f = |c: f32| ((l + (c - l) * 0.55) * 0.6).clamp(0.0, 255.0) as u8;
        *p = Color32::from_rgba_premultiplied(f(r), f(g), f(b), p.a());
    }
    out
}

fn today() -> (String, u32, u32) { let (y, m, d) = sys::today(); (format!("{y}-{m:02}-{d:02}"), m, d) }
fn mtime(p: &std::path::Path) -> Option<SystemTime> { std::fs::metadata(p).and_then(|m| m.modified()).ok() }

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32) {
    let mut st = std::mem::take(app.state::<WinterState>());
    page(app, &mut st, ui, content, t);
    *app.state::<WinterState>() = st;
}

fn page(app: &mut App, st: &mut WinterState, ui: &mut egui::Ui, content: Rect, t: f32) {
    let ctx = ui.ctx().clone();
    let path = cal::file();
    let (day_key, month, day) = today();
    if !st.loaded {
        st.loaded = true;
        let (out, ctx2) = (st.decoded.clone(), ctx.clone());
        std::thread::spawn(move || {
            let Some(dir) = assets_dir() else { return };
            for (id, ..) in cal::CAL {
                if let Some(img) = cape_front(&dir.join("capes").join(format!("{id}.png"))) { out.lock().unwrap().insert(id.to_string(), vec![img]); ctx2.request_repaint(); }
            }
        });
    }
    if st.checked.is_none_or(|c| c.elapsed().as_millis() > 1000) {
        st.checked = Some(Instant::now());
        let m = mtime(&path);
        if st.state.is_none() || m != st.mtime { st.mtime = m; st.state = Some(cal::compute(&cal::read(&path), &day_key, month, day)); }
        ctx.request_repaint_after(std::time::Duration::from_millis(1100));
    }
    for (id, mut imgs) in st.decoded.lock().unwrap().drain() {
        let img = imgs.remove(0);
        let d = dim(&img);
        st.fronts.insert(id.clone(), (ctx.load_texture(format!("wt-{id}"), img, egui::TextureOptions::LINEAR), ctx.load_texture(format!("wt-{id}-dim"), d, egui::TextureOptions::LINEAR)));
    }
    for (id, imgs) in st.frames_in.lock().unwrap().drain() {
        st.frames.insert(id.clone(), imgs.into_iter().enumerate().map(|(i, im)| ctx.load_texture(format!("wt-{id}-{i}"), im, egui::TextureOptions::LINEAR)).collect());
    }
    let s = st.state.clone().unwrap();

    let mut sa = egui::ScrollArea::vertical().id_salt("winter-scroll").auto_shrink([false, false]);
    if !st.scroll_init { st.scroll_init = true; if let Some(y) = std::env::var("ORBIT_SCROLL").ok().and_then(|v| v.parse::<f32>().ok()).filter(|y| *y > 0.0) { sa = sa.vertical_scroll_offset(y); } }
    ui.scope_builder(egui::UiBuilder::new().max_rect(content), |ui| {
        let o = sa.show(ui, |ui| {
            ui.set_width(ui.available_width() - 12.0);
            ui.spacing_mut().item_spacing.y = 16.0;
            ui.add_space(4.0);
            reveal(ui, "wt-hero", |ui| hero(app, ui, &s));
            reveal(ui, "wt-head", |ui| section_head(ui, "Calendar capes", "Missed a day? Buy it with points · 1 point a minute played, +50 every winter day"));
            grid(app, st, ui, &s, t, &path, (&day_key, month, day));
            reveal(ui, "wt-rank", |ui| rank_card(ui, &s));
            ui.add(egui::Label::new(RichText::new("Owned capes go on from the Skins page or in game: Esc, Wardrobe, Winter. The Christmas Star needs a game on 25 December, and New Year needs every day to 1 January. Neither can be bought.").size(12.0).color(DIM)).wrap());
            ui.add_space(20.0);
        });
        track_scroll(ui.ctx(), &o);
    });
}

pub(crate) fn section_head(ui: &mut egui::Ui, title: &str, note: &str) {
    ui.horizontal(|ui| {
        ui.label(RichText::new(title).font(display(16.0)).color(TEXT));
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| ui.label(RichText::new(note).size(12.0).color(Color32::from_rgb(122, 128, 144))));
    });
}

fn hero(app: &App, ui: &mut egui::Ui, s: &cal::Winter) {
    let w = ui.available_width();
    let top = ui.cursor().min;
    let r = Rect::from_min_size(top, vec2(w, 186.0));
    ui.allocate_rect(r, Sense::hover());
    let p = ui.painter();
    p.rect_filled(r, CornerRadius::same(18), GLASS);
    grad(p, r.shrink(1.0), Color32::from_rgba_unmultiplied(255, 255, 255, 14), Color32::from_rgba_unmultiplied(169, 212, 240, 6), true);
    p.rect_stroke(r, CornerRadius::same(18), Stroke::new(1.0, Color32::from_white_alpha(22)), egui::StrokeKind::Inside);
    if app.winter { snow_cap(p, r); }
    let x = r.left() + 25.0;
    p.text(pos2(x, r.top() + 32.0), Align2::LEFT_CENTER, "O R B I T   W I N T E R", FontId::proportional(11.0), GOLD);
    p.text(pos2(x, r.top() + 62.0), Align2::LEFT_CENTER, "Play every day to New Year", display(25.0), TEXT);
    p.text(pos2(x, r.top() + 92.0), Align2::LEFT_CENTER, format!("A day counts after {} minutes in any world. Every 3 days played unlock a cape, and day 27 gives the Job cape and the Tryhard rank.", cal::DAY_MIN), FontId::proportional(13.0), SOFT);
    // points
    let pts = p.layout_no_wrap(format_count(s.points), display(54.0), TEXT);
    let unit = p.layout_no_wrap("points".into(), display(14.0), SOFT);
    let ux = r.right() - 25.0 - unit.size().x;
    let px = ux - 6.0 - pts.size().x;
    let ny = r.top() + 30.0;
    let baseline = ny + pts.size().y * 0.80;
    p.galley(pos2(px, ny), pts, TEXT);
    p.galley(pos2(ux, baseline - unit.size().y * 0.80), unit, SOFT);
    // the track: one tick per day to New Year, rewards marked on their day
    let marks: HashMap<usize, &cal::Reward> = s.rewards.iter().filter(|r| r.need > 0).map(|r| (r.need, r)).collect();
    let n = cal::SEASON_DAYS as f32;
    let tw = r.width() - 50.0;
    let cw = (tw - 4.0 * (n - 1.0)) / n;
    let ty = r.top() + 124.0;
    for d in 1..=cal::SEASON_DAYS {
        let cx = x + (d - 1) as f32 * (cw + 4.0);
        let on = d <= s.days;
        let cell_r = |h: f32| Rect::from_min_size(pos2(cx, ty + 5.0 - h / 2.0), vec2(cw, h));
        if let Some(rw) = marks.get(&d) {
            let c = cell_r(22.0);
            let resp = ui.interact(c, ui.scope_id().with(("wt-day", d)), Sense::hover());
            if on { p.rect_filled(c, CornerRadius::same(4), Color32::from_rgb(236, 238, 242)); }
            else { p.rect_filled(c, CornerRadius::same(4), Color32::from_white_alpha(22)); p.rect_stroke(c, CornerRadius::same(4), Stroke::new(1.0, GOLD.gamma_multiply(0.45)), egui::StrokeKind::Inside); }
            p.text(c.center(), Align2::CENTER_CENTER, d.to_string(), FontId::proportional(10.0), if on { Color32::from_rgb(18, 19, 23) } else { SOFT });
            resp.on_hover_text(format!("Day {d}: {}", rw.name));
        } else {
            p.rect_filled(cell_r(10.0), CornerRadius::same(4), if on { Color32::from_rgb(232, 234, 237) } else { Color32::from_white_alpha(20) });
        }
    }
    // meta
    let next = s.next.map(|i| &s.rewards[i]);
    let items = [
        (format!("{} of {} days played", s.days, cal::SEASON_DAYS), TEXT),
        (if !s.in_season { "The calendar runs 1 December to 1 January".to_string() } else if s.today_counted { "Today counted".into() } else { format!("Today: {} of {} minutes", s.today_minutes, cal::DAY_MIN) }, SOFT),
        (next.map(|n| format!("Next: {} on day {}", n.name, n.need)).unwrap_or("Every calendar cape unlocked".into()), SOFT),
    ];
    let mut mx = x;
    for (t, c) in items {
        let g = p.layout_no_wrap(t, FontId::proportional(12.0), c);
        let wdt = g.size().x;
        p.galley(pos2(mx, r.top() + 158.0 - g.size().y / 2.0), g, c);
        mx += wdt + 18.0;
    }
}

fn lock_icon(p: &egui::Painter, c: egui::Pos2) {
    let r = Rect::from_center_size(c, vec2(26.0, 26.0));
    p.rect_filled(r, CornerRadius::same(8), Color32::from_rgba_unmultiplied(13, 14, 17, 205));
    let st = Stroke::new(1.6, Color32::from_rgb(201, 205, 216));
    let body = Rect::from_center_size(c + vec2(0.0, 2.5), vec2(11.0, 8.0));
    p.rect_stroke(body, CornerRadius::same(2), st, egui::StrokeKind::Middle);
    let arc: Vec<egui::Pos2> = (0..=12).map(|i| { let a = std::f32::consts::PI * (1.0 + i as f32 / 12.0); c + vec2(0.0, -1.5) + vec2(a.cos() * 3.5, a.sin() * 3.5) }).collect();
    let mut pts = vec![c + vec2(-3.5, 1.5)];
    pts.extend(arc);
    pts.push(c + vec2(3.5, 1.5));
    p.add(egui::Shape::line(pts, st));
}

fn grid(app: &mut App, st: &mut WinterState, ui: &mut egui::Ui, s: &cal::Winter, t: f32, path: &std::path::Path, today: (&str, u32, u32)) {
    let avail = ui.available_width();
    let cols = ((avail + 12.0) / 180.0).floor().max(1.0) as usize;
    let cw = (avail - 12.0 * (cols as f32 - 1.0)) / cols as f32;
    let ch = 246.0;
    let top = ui.cursor().min;
    let mut buy_click = None;
    for (i, r) in s.rewards.iter().enumerate() {
        let rect = Rect::from_min_size(top + vec2((i % cols) as f32 * (cw + 12.0), (i / cols) as f32 * (ch + 12.0)), vec2(cw, ch));
        if !ui.is_rect_visible(rect) { continue; }
        reveal_at(ui, ("wt-card", r.id), rect, |ui| {
        let resp = ui.interact(rect, ui.scope_id().with(("wt-card", r.id)), Sense::hover());
        let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered(), 0.2);
        let rect = rect.translate(vec2(0.0, -2.0 * h));
        let p = ui.painter();
        p.rect_filled(rect, CornerRadius::same(R), GLASS);
        // the picture
        let pic = Rect::from_min_size(rect.min, vec2(cw, 170.0));
        p.rect_filled(pic.shrink(1.0), CornerRadius { nw: 13, ne: 13, sw: 0, se: 0 }, Color32::from_rgb(16, 17, 22));
        p.circle_filled(pos2(pic.center().x, pic.top() + 68.0), 70.0, Color32::from_white_alpha(6));
        let cape = Rect::from_center_size(pic.center(), vec2(80.0, 128.0));
        p.rect_filled(cape.expand(4.0), CornerRadius::same(5), Color32::from_black_alpha(90));
        // animated capes play on hover
        let mut tex = st.fronts.get(r.id).map(|f| if r.owned { f.0.id() } else { f.1.id() });
        if resp.hovered() {
            if let Some(fr) = st.frames.get(r.id).filter(|f| !f.is_empty()) { tex = Some(fr[((t / 0.12) as usize) % fr.len()].id()); ui.ctx().request_repaint(); }
            else if !st.frames_asked.iter().any(|x| x == r.id) {
                st.frames_asked.push(r.id.to_string());
                let (out, id, ctx) = (st.frames_in.clone(), r.id.to_string(), ui.ctx().clone());
                std::thread::spawn(move || {
                    let Some(dir) = assets_dir() else { return };
                    let fr: Vec<_> = (0..12).map_while(|k| cape_front(&dir.join("capes").join(format!("{id}_{k}.png")))).collect();
                    out.lock().unwrap().insert(id, fr);
                    ctx.request_repaint();
                });
            }
        }
        match tex {
            Some(id) => { p.add(egui::epaint::RectShape::filled(cape, CornerRadius::same(3), if r.owned || resp.hovered() { Color32::WHITE } else { Color32::from_gray(235) }).with_texture(id, Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)))); }
            None => { p.rect_filled(cape, CornerRadius::same(3), Color32::from_white_alpha(10)); }
        }
        if !r.owned { lock_icon(p, pos2(rect.right() - 23.0, rect.top() + 23.0)); }
        p.rect_stroke(rect, CornerRadius::same(R), Stroke::new(1.0, Color32::from_white_alpha(16 + (h * 30.0) as u8)), egui::StrokeKind::Inside);
        // info
        let ix = rect.left() + 12.0;
        p.text(pos2(ix, pic.bottom() + 20.0), Align2::LEFT_CENTER, r.name, display(14.0), TEXT);
        let how = if r.special { "Play on 25 Dec".to_string() } else { format!("Day {}", r.need) };
        let state = if r.owned { if r.bought && !r.earned { "Bought".into() } else { "Unlocked".to_string() } } else { how };
        let sy = pic.bottom() + 49.0;
        p.text(pos2(ix, sy), Align2::LEFT_CENTER, state, FontId::proportional(12.0), if r.owned { TEXT } else { SOFT });
        if !r.owned && r.price > 0 {
            let can = s.points >= r.price;
            let armed = st.armed.as_ref().is_some_and(|(id, at)| id == r.id && at.elapsed().as_secs_f32() < 4.0);
            let label = format!("{} · {}", if armed { "Confirm" } else { "Buy" }, r.price);
            let g = p.layout_no_wrap(label.clone(), FontId::proportional(12.5), TEXT);
            let br = Rect::from_min_size(pos2(rect.right() - 12.0 - g.size().x - 26.0, sy - 15.0), vec2(g.size().x + 26.0, 30.0));
            let bresp = ui.interact(br, ui.scope_id().with(("wt-buy", r.id)), if can { Sense::click() } else { Sense::hover() });
            let p = ui.painter();
            if armed {
                let _ = &p;
                ui.scope_builder(egui::UiBuilder::new().max_rect(br), |ui| { if candy_button(ui, &label, br.size()).clicked() { buy_click = Some(r.id); } });
                ui.ctx().request_repaint_after(std::time::Duration::from_millis(300));
            } else {
                let a = if can { 1.0 } else { 0.45 };
                p.rect_filled(br, CornerRadius::same(9), Color32::from_white_alpha(if bresp.hovered() && can { 22 } else { 12 }).gamma_multiply(a));
                p.rect_stroke(br, CornerRadius::same(9), Stroke::new(1.0, Color32::from_white_alpha(40).gamma_multiply(a)), egui::StrokeKind::Inside);
                p.galley(br.center() - g.size() / 2.0, g, TEXT.gamma_multiply(a));
                if bresp.clicked() { st.armed = Some((r.id.to_string(), Instant::now())); }
                if !can { bresp.on_hover_text(format!("Costs {} points, you have {}", r.price, s.points)); }
            }
        } else if !r.owned {
            ui.painter().text(pos2(rect.right() - 12.0, sy), Align2::RIGHT_CENTER, "Earn only", FontId::proportional(11.0), GOLD);
        }
        });
    }
    let rows = s.rewards.len().div_ceil(cols) as f32;
    ui.allocate_rect(Rect::from_min_size(top, vec2(avail, rows * (ch + 12.0) - 12.0)), Sense::hover());
    if let Some(id) = buy_click {
        st.armed = None;
        match cal::buy(path, id, today.0, today.1, today.2) {
            Ok(n) => { st.state = Some(n); st.mtime = mtime(path); app.toast("Cape bought. Wear it from Skins or the in-game Wardrobe."); }
            Err(e) => app.toast(e),
        }
    }
}

fn rank_card(ui: &mut egui::Ui, s: &cal::Winter) {
    let r = Rect::from_min_size(ui.cursor().min, vec2(ui.available_width(), 72.0));
    ui.allocate_rect(r, Sense::hover());
    let p = ui.painter();
    p.rect_filled(r, CornerRadius::same(R), GLASS);
    grad(p, r.shrink(1.0), Color32::from_rgba_unmultiplied(169, 212, 240, 18), Color32::from_rgba_unmultiplied(255, 255, 255, 4), true);
    p.rect_stroke(r, CornerRadius::same(R), Stroke::new(1.0, Color32::from_white_alpha(18)), egui::StrokeKind::Inside);
    let tag = Rect::from_min_size(pos2(r.left() + 20.0, r.center().y - 18.0), vec2(104.0, 36.0));
    let a = if s.tryhard { 1.0 } else { 0.5 };
    p.rect_filled(tag, CornerRadius::same(10), Color32::from_rgba_unmultiplied(13, 14, 17, 180));
    if s.tryhard { p.rect_stroke(tag, CornerRadius::same(10), Stroke::new(1.0, Color32::from_rgba_unmultiplied(169, 212, 240, 90)), egui::StrokeKind::Inside); }
    p.text(tag.center(), Align2::CENTER_CENTER, "[Tryhard]", FontId::monospace(15.0), Color32::from_rgb(169, 212, 240).gamma_multiply(a));
    p.text(pos2(tag.right() + 22.0, r.center().y - 9.0), Align2::LEFT_CENTER, "Tryhard rank", display(15.0), TEXT);
    p.text(pos2(tag.right() + 22.0, r.center().y + 11.0), Align2::LEFT_CENTER,
        if s.tryhard { "Yours: everyone on Orbit sees [Tryhard] by your name".to_string() } else { format!("Play all {} days to New Year", cal::SEASON_DAYS) }, FontId::proportional(12.0), SOFT);
    p.text(pos2(r.right() - 22.0, r.center().y), Align2::RIGHT_CENTER, "Day 27", display(12.0), GOLD);
}
