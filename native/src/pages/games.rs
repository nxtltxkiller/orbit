// Games: Orbit's start screen. Every game Orbit can start, as cover art: installed ones launch through their
// own launcher, the rest open their official store page; Minecraft goes to Play. Click a cover for details.
#![allow(unused_imports)]
use crate::kit::*;
use crate::{App, Page};
use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontId, Layout, Margin, Pos2, Rect, RichText, Sense, Stroke, TextureHandle, pos2, vec2};
use serde_json::Value;
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

pub(crate) mod catalog;
pub(crate) mod img;
use catalog::Game;

#[derive(Default)]
struct GamesState {
    list: Arc<Mutex<Option<Vec<Game>>>>,
    loading: Arc<Mutex<bool>>,
    shown_at: Option<f64>,          // when the first list arrived (cards fly in)
    filter: usize,                  // 0 all, 1 installed, 2 get
    q: String,
    status: Arc<Mutex<Option<(String, bool, Instant)>>>, // text, error?, when
    busy: Arc<Mutex<HashSet<String>>>,
    detail: Option<String>,
    meta: Arc<Mutex<HashMap<String, Option<Value>>>>,
    grads: HashMap<String, TextureHandle>,
    last_frame: u64,
    focused: bool,
}

fn reload(app: &mut App, ctx: &egui::Context) {
    let data = app.paths.data.clone();
    let st = app.state::<GamesState>();
    { let mut l = st.loading.lock().unwrap(); if *l { return; } *l = true; }
    let (list, loading, ctx) = (st.list.clone(), st.loading.clone(), ctx.clone());
    std::thread::spawn(move || {
        let g = catalog::list(&data);
        *list.lock().unwrap() = Some(g);
        *loading.lock().unwrap() = false;
        ctx.request_repaint();
    });
}

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, _t: f32) {
    let ctx = ui.ctx().clone();
    test_park(&ctx);
    // re-check what's installed when the page is opened again or the window gets focus back (after installing)
    let frame = ctx.cumulative_frame_nr();
    let focused = ctx.input(|i| i.viewport().focused.unwrap_or(true));
    let st = app.state::<GamesState>();
    let reenter = st.last_frame + 1 != frame || (focused && !st.focused);
    st.last_frame = frame;
    st.focused = focused;
    if reenter { reload(app, &ctx); }
    super::play::apply_world(app, &ctx);

    let area = content.shrink2(vec2(12.0, 0.0));
    ui.scope_builder(egui::UiBuilder::new().max_rect(area), |ui| {
        if app.state::<GamesState>().detail.is_some() { detail(app, ui); } else { grid(app, ui); }
    });
}

// ---------------------------------------------------------------- the grid

fn grid(app: &mut App, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let now = ctx.input(|i| i.time);
    let list = app.state::<GamesState>().list.lock().unwrap().clone();
    if list.is_some() && app.state::<GamesState>().shown_at.is_none() {
        app.state::<GamesState>().shown_at = Some(now);
        if let Ok(id) = std::env::var("ORBIT_GAME") { open_detail(app, &id, &ctx); } // test hook
    }
    let mut clicked: Option<(Game, bool)> = None; // (game, straight launch?)
    smooth_scroll(ui, "games", None, |ui| {
        ui.spacing_mut().item_spacing = vec2(0.0, 0.0);
        let w = ui.available_width();
        // ---- head
        let st = app.state::<GamesState>();
        let sub = match &list {
            Some(l) => { let n = l.iter().filter(|g| g.installed).count(); format!("{n} installed, {} more you can get. Click to launch, or to install from the official store.", l.len() - n) }
            None => "Looking for your games...".into(),
        };
        reveal(ui, "games-head", |ui| ui.horizontal(|ui| {
                   ui.vertical(|ui| {
                       ui.spacing_mut().item_spacing.y = 4.0;
                       ui.label(RichText::new("Your games").font(display(H2)).color(TEXT));
                       ui.label(RichText::new(sub).size(13.5).color(TEXT.gamma_multiply(0.8)));
                   });
                   ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                       ui.spacing_mut().item_spacing.x = 10.0;
                       ui.add(egui::TextEdit::singleline(&mut st.q).hint_text("Search games").vertical_align(Align::Center).desired_width(210.0).margin(Margin::symmetric(12, 9)));
                       ui.allocate_ui_with_layout(vec2(260.0, 40.0), Layout::left_to_right(Align::Center), |ui| { segmented(ui, &["All", "Installed", "Get"], &mut st.filter); });
                   });
               }));
        ui.add_space(18.0);
        // ---- status line (launching / store opened / errors)
        let status = st.status.lock().unwrap().clone();
        if let Some((text, bad, at)) = status {
            let life = if bad { 12.0 } else { 9.0 };
            let a = (1.0 - (at.elapsed().as_secs_f32() - life + 0.4).max(0.0) / 0.4).clamp(0.0, 1.0);
            if a > 0.0 {
                let (r, _) = ui.allocate_exact_size(vec2(w, 44.0), Sense::hover());
                ui.painter().rect_filled(r, CornerRadius::same(12), GLASS_HI.gamma_multiply(a));
                ui.painter().rect_stroke(r, CornerRadius::same(12), Stroke::new(1.0, Color32::from_white_alpha(if bad { 46 } else { 23 }).gamma_multiply(a)), egui::StrokeKind::Inside);
                ui.painter().circle_filled(pos2(r.left() + 18.0, r.center().y), 4.0, if bad { WARN } else { GOOD }.gamma_multiply(a));
                ui.painter().text(pos2(r.left() + 32.0, r.center().y), Align2::LEFT_CENTER, text, FontId::proportional(13.0), TEXT.gamma_multiply(a));
                ui.add_space(16.0);
                ctx.request_repaint_after(Duration::from_millis(100));
            } else { *st.status.lock().unwrap() = None; }
        }
        let Some(list) = list else {
            ui.add_space(30.0);
            ui.horizontal(|ui| { ui.spinner(); ui.label(RichText::new("Reading Steam, Epic, Riot and the Start menu...").color(MUTED)); });
            return;
        };
        let q = st.q.trim().to_lowercase();
        let mut shown: Vec<&Game> = list.iter().filter(|g| (st.filter == 0 || (st.filter == 1) == g.installed) && (q.is_empty() || g.name.to_lowercase().contains(&q))).collect();
        shown.sort_by_key(|g| (g.id != "minecraft", !g.installed));
        if shown.is_empty() { ui.add_space(30.0); ui.label(RichText::new("No games match.").color(MUTED)); return; }
        let shown_at = st.shown_at.unwrap_or(now);
        let fade = |i: usize| ((now - shown_at - 0.03 * i.min(20) as f64) / 0.5).clamp(0.0, 1.0) as f32;
        if now - shown_at < 1.2 { ctx.request_repaint(); }
        let (gap_x, gap_y) = (18.0, 22.0);
        let cols = (((w + gap_x) / (168.0 + gap_x)).floor() as usize).max(2);
        let cw = (w - gap_x * (cols - 1) as f32) / cols as f32;
        let ch = cw * 1.5;
        for (row, chunk) in shown.chunks(cols).enumerate() {
            let (band, _) = ui.allocate_exact_size(vec2(w, ch + 52.0), Sense::hover());
            for (c, g) in chunk.iter().enumerate() {
                let i = row * cols + c;
                let r = Rect::from_min_size(pos2(band.left() + c as f32 * (cw + gap_x), band.top()), vec2(cw, ch + 52.0));
                if let Some(straight) = card(app, ui, g, r, ch, fade(i)) { clicked = Some(((*g).clone(), straight)); }
            }
            ui.add_space(gap_y);
        }
        ui.add_space(20.0);
    });
    if let Some((g, straight)) = clicked {
        if g.id == "minecraft" { app.go(Page::Play, &ctx); }
        else if straight { go(app, &g, &ctx); }
        else { open_detail(app, &g.id, &ctx); }
    }
}

/// One cover card; Some(true) = its Launch/Get button was clicked, Some(false) = the card itself.
fn card(app: &mut App, ui: &mut egui::Ui, g: &Game, r: Rect, ch: f32, appear: f32) -> Option<bool> {
    let ctx = ui.ctx().clone();
    let resp = ui.interact(r, ui.scope_id().with(("gh", &g.id)), Sense::click());
    let h = ctx.animate_bool_with_time(resp.id, resp.hovered(), 0.18);
    let ease = 1.0 - (1.0 - appear).powi(3);
    let lift = 16.0 * (1.0 - ease) - 4.0 * h;
    let cover = Rect::from_min_size(r.min + vec2(0.0, lift), vec2(r.width(), ch));
    let alpha = ease;
    let busy = app.state::<GamesState>().busy.lock().unwrap().contains(&g.id);
    let p = ui.painter().clone();
    if h > 0.0 { p.rect_filled(cover.translate(vec2(0.0, 14.0)).shrink2(vec2(10.0, 6.0)), CornerRadius::same(18), Color32::from_black_alpha((90.0 * h) as u8)); }
    let data = app.paths.data.clone();
    let tex = app.state::<super::games::img::Images>().get(&ctx, &data, &g.cover, 480);
    let dim = if g.installed { 1.0 } else { 0.72 + 0.28 * h };
    let tint = Color32::from_gray((255.0 * dim) as u8).gamma_multiply(alpha);
    match tex {
        Some(t) => {
            let zoom = 1.0 + 0.06 * h;
            let uv = cover_uv(t.resolution_vec2(), cover.size(), zoom);
            egui::Image::new((t.id(), cover.size())).uv(uv).tint(tint).corner_radius(CornerRadius::same(16)).paint_at(ui, cover);
        }
        None => {
            let gt = grad_tex(app, &ctx, &g.id);
            egui::Image::new((gt.id(), cover.size())).tint(tint).corner_radius(CornerRadius::same(16)).paint_at(ui, cover);
            let dark_text = g.id == "genshin";
            let galley = p.layout(g.name.to_uppercase(), display(23.0), if dark_text { Color32::from_rgb(16, 19, 42) } else { TEXT }, cover.width() - 28.0);
            let at = pos2(cover.left() + 14.0, cover.bottom() - 54.0 - galley.size().y);
            if !dark_text { p.galley(at + vec2(0.0, 2.0), galley.clone(), Color32::from_black_alpha(90)); }
            p.galley(at, galley, TEXT.gamma_multiply(alpha));
        }
    }
    p.rect_stroke(cover, CornerRadius::same(16), Stroke::new(1.0, Color32::from_white_alpha((23.0 + 30.0 * h) as u8).gamma_multiply(alpha)), egui::StrokeKind::Inside);
    // the hover button: Launch / Play / Get
    let cta = Rect::from_min_max(pos2(cover.left() + 12.0, cover.bottom() - 48.0 + 6.0 * (1.0 - h)), pos2(cover.right() - 12.0, cover.bottom() - 12.0 + 6.0 * (1.0 - h)));
    let over_cta = resp.hovered() && ctx.input(|i| i.pointer.hover_pos()).is_some_and(|q| cta.contains(q));
    if h > 0.01 || busy {
        let a = if busy { 1.0 } else { h };
        let label = if busy { "Opening..." } else if g.id == "minecraft" { "Play" } else if g.installed { "Launch" } else { "Get" };
        let (fill, fg) = if g.installed { (FILL, ON_ACCENT) } else { (Color32::from_rgba_unmultiplied(12, 14, 18, 200), TEXT) };
        p.rect_filled(cta, CornerRadius::same(10), fill.gamma_multiply(a * if over_cta { 1.0 } else { 0.92 }));
        if !g.installed { p.rect_stroke(cta, CornerRadius::same(10), Stroke::new(1.0, Color32::from_white_alpha(40).gamma_multiply(a)), egui::StrokeKind::Inside); }
        p.text(cta.center(), Align2::CENTER_CENTER, label, FontId::proportional(13.0), fg.gamma_multiply(a));
    }
    // name + pill
    let ny = r.top() + ch + 10.0 + 16.0 * (1.0 - ease);
    let name = p.layout_no_wrap(g.name.clone(), FontId::proportional(14.0), TEXT);
    let clipped = p.with_clip_rect(Rect::from_min_size(pos2(r.left(), ny), vec2(r.width(), 40.0)));
    let nx = r.left();
    clipped.galley(pos2(nx, ny), name, TEXT.gamma_multiply(alpha));
    let pill = if g.id == "minecraft" { "Play with Orbit".to_string() } else if g.installed { format!("Installed · {}", g.via) } else { format!("{} · {}", g.tag, g.via) };
    clipped.text(pos2(r.left(), ny + 21.0), Align2::LEFT_TOP, pill, FontId::proportional(12.0), if g.installed { GOOD } else { MUTED }.gamma_multiply(alpha));
    if resp.hovered() { ctx.set_cursor_icon(egui::CursorIcon::PointingHand); }
    if resp.clicked() && !busy { return Some(over_cta); }
    None
}

/// UV rect that crops a texture to fill `size` (CSS object-fit: cover), zoomed around the centre.
pub(crate) fn cover_uv(tex: egui::Vec2, size: egui::Vec2, zoom: f32) -> Rect {
    let (ta, ra) = (tex.x / tex.y.max(1.0), size.x / size.y.max(1.0));
    let (w, h) = if ta > ra { (ra / ta, 1.0) } else { (1.0, ta / ra) };
    Rect::from_center_size(pos2(0.5, 0.5), vec2(w / zoom, h / zoom))
}

/// The drawn cover for games without art (web .gh-art-* gradients), as a tiny texture so it rounds like an image.
fn grad_tex(app: &mut App, ctx: &egui::Context, id: &str) -> TextureHandle {
    let key = id.split(':').next().unwrap_or("").to_string();
    if let Some(t) = app.state::<GamesState>().grads.get(&key) { return t.clone(); }
    let c = |h: u32| Color32::from_rgb((h >> 16) as u8, (h >> 8) as u8, h as u8);
    let stops: Vec<(f32, Color32)> = match key.as_str() {
        "minecraft" => vec![(0.0, c(0x8fd16a)), (0.2, c(0x8fd16a)), (0.2001, c(0x6a9c47)), (0.24, c(0x6a9c47)), (0.2401, c(0x7a5232)), (0.6, c(0x7a5232)), (0.6001, c(0x5b3c25)), (1.0, c(0x5b3c25))],
        "roblox" => vec![(0.0, c(0x4a515c)), (0.7, c(0x15171b)), (1.0, c(0x15171b))],
        "valorant" => vec![(0.0, c(0xa85a5f)), (0.45, c(0x8a8f9c)), (0.85, c(0x0f1923)), (1.0, c(0x0f1923))],
        "fortnite" => vec![(0.0, c(0xd8c070)), (0.48, c(0x9a5cc0)), (1.0, c(0x2c5cf5))],
        "lol" => vec![(0.0, c(0x0a1428)), (0.55, c(0x0e2341)), (1.0, c(0x6d6a5a))],
        "rocketleague" => vec![(0.0, c(0x2b8cff)), (0.55, c(0x0b1d3a)), (1.0, c(0xc0682a))],
        "genshin" => vec![(0.0, c(0xf4e1b0)), (0.55, c(0x7b97d8)), (1.0, c(0x1d2340))],
        _ => vec![(0.0, c(0x2a2f3a)), (1.0, c(0x0d0f13))],
    };
    let n = 128;
    let px: Vec<Color32> = (0..n).map(|y| {
        let u = y as f32 / (n - 1) as f32;
        let k = stops.iter().rposition(|s| s.0 <= u).unwrap_or(0).min(stops.len() - 2);
        let (a, b) = (stops[k], stops[k + 1]);
        a.1.lerp_to_gamma(b.1, ((u - a.0) / (b.0 - a.0).max(1e-4)).clamp(0.0, 1.0))
    }).collect();
    let t = ctx.load_texture(format!("gh-art-{key}"), egui::ColorImage::new([1, n], px), egui::TextureOptions::LINEAR);
    app.state::<GamesState>().grads.insert(key, t.clone());
    t
}

/// Launch an installed game through its launcher, or open the store for one that isn't installed.
fn go(app: &mut App, g: &Game, ctx: &egui::Context) {
    if g.id == "minecraft" { app.go(Page::Play, ctx); return; }
    let data = app.paths.data.clone();
    let st = app.state::<GamesState>();
    if !st.busy.lock().unwrap().insert(g.id.clone()) { return; }
    let (busy, status, ctx, g) = (st.busy.clone(), st.status.clone(), ctx.clone(), g.clone());
    *status.lock().unwrap() = Some((if g.installed { format!("Starting {}...", g.name) } else { format!("Opening {} for {}...", g.via, g.name) }, false, Instant::now()));
    std::thread::spawn(move || {
        let r = catalog::launch(&data, &g.id);
        let msg = match r {
            Ok("launching") => (format!("{} is starting through {}.", g.name, g.via), false),
            Ok(_) => (format!("{} opened for {}: press Install there. It shows up here as installed when it's done.", g.via, g.name), false),
            Err(e) => (e, true),
        };
        *status.lock().unwrap() = Some((msg.0, msg.1, Instant::now()));
        busy.lock().unwrap().remove(&g.id);
        ctx.request_repaint();
    });
}

// ---------------------------------------------------------------- details

fn open_detail(app: &mut App, id: &str, ctx: &egui::Context) {
    let data = app.paths.data.clone();
    let st = app.state::<GamesState>();
    st.detail = Some(id.to_string());
    ctx.data_mut(|d| d.remove::<(f32, f32, f32)>(egui::Id::unique(("smooth", "ghd"))));
    if st.meta.lock().unwrap().contains_key(id) { return; }
    let (meta, ctx, id) = (st.meta.clone(), ctx.clone(), id.to_string());
    std::thread::spawn(move || {
        let m = catalog::meta(&data, &id);
        meta.lock().unwrap().insert(id, m);
        ctx.request_repaint();
    });
}

fn detail(app: &mut App, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let id = app.state::<GamesState>().detail.clone().unwrap();
    let Some(g) = app.state::<GamesState>().list.lock().unwrap().as_ref().and_then(|l| l.iter().find(|g| g.id == id).cloned()) else { app.state::<GamesState>().detail = None; return };
    let meta = app.state::<GamesState>().meta.lock().unwrap().get(&id).cloned();
    let data = app.paths.data.clone();
    let mut close = ctx.input(|i| i.key_pressed(egui::Key::Escape));
    let mut launch = false;
    let full = ui.max_rect();
    ui.painter().rect_filled(Rect::from_min_max(full.min - vec2(40.0, 14.0), full.max + vec2(40.0, 30.0)), CornerRadius::ZERO, Color32::from_black_alpha(165)); // the world softens behind the details
    smooth_scroll(ui, "ghd", None, |ui| {
        ui.spacing_mut().item_spacing = vec2(0.0, 0.0);
        let w = ui.available_width();
        // hero: the store's big art, fading into the page
        let (hero, _) = ui.allocate_exact_size(vec2(w, 300.0), Sense::hover());
        let hero_url = meta.as_ref().and_then(|m| m.as_ref()).and_then(|m| m["hero"].as_str()).unwrap_or("").to_string();
        ui.painter().rect_filled(hero, CornerRadius::same(18), POP);
        if let Some(t) = app.state::<img::Images>().get(&ctx, &data, &hero_url, 1600) {
            egui::Image::new((t.id(), hero.size())).uv(cover_uv(t.resolution_vec2(), hero.size(), 1.0)).corner_radius(CornerRadius::same(18)).paint_at(ui, hero);
        }
        grad(ui.painter(), Rect::from_min_max(pos2(hero.left(), hero.top() + hero.height() * 0.35), hero.max), Color32::TRANSPARENT, BG.gamma_multiply(0.96), true);
        let back = Rect::from_min_size(hero.min + vec2(16.0, 16.0), vec2(118.0, 34.0));
        let br = ui.interact(back, ui.scope_id().with("ghback"), Sense::click());
        ui.painter().rect_filled(back, CornerRadius::same(10), Color32::from_black_alpha(if br.hovered() { 190 } else { 140 }));
        ui.painter().rect_stroke(back, CornerRadius::same(10), Stroke::new(1.0, Color32::from_white_alpha(if br.hovered() { 50 } else { 23 })), egui::StrokeKind::Inside);
        arrow(ui.painter(), pos2(back.left() + 18.0, back.center().y), 10.0, false, TEXT);
        ui.painter().text(pos2(back.left() + 30.0, back.center().y), Align2::LEFT_CENTER, "All games", FontId::proportional(13.0), TEXT);
        if br.clicked() { close = true; }
        // body: cover on the left (over the hero), text on the right
        let top = hero.bottom() - 130.0;
        let cover = Rect::from_min_size(pos2(hero.left() + 28.0, top), vec2(200.0, 300.0));
        ui.painter().rect_filled(cover.translate(vec2(0.0, 18.0)).shrink(8.0), CornerRadius::same(16), Color32::from_black_alpha(140));
        match app.state::<img::Images>().get(&ctx, &data, &g.cover, 480) {
            Some(t) => egui::Image::new((t.id(), cover.size())).uv(cover_uv(t.resolution_vec2(), cover.size(), 1.0)).corner_radius(CornerRadius::same(16)).paint_at(ui, cover),
            None => { let gt = grad_tex(app, &ctx, &g.id); egui::Image::new((gt.id(), cover.size())).corner_radius(CornerRadius::same(16)).paint_at(ui, cover); }
        }
        ui.painter().rect_stroke(cover, CornerRadius::same(16), Stroke::new(1.0, Color32::from_white_alpha(50)), egui::StrokeKind::Inside);
        let main = Rect::from_min_max(pos2(cover.right() + 32.0, hero.bottom() - 60.0), pos2(hero.right() - 28.0, full.bottom() + 4000.0));
        let used = ui.scope_builder(egui::UiBuilder::new().max_rect(main), |ui| {
            ui.spacing_mut().item_spacing.y = 10.0;
            ui.label(RichText::new(&g.name).font(display(38.0)).color(TEXT));
            let m = meta.as_ref().and_then(|m| m.clone());
            if let Some(m) = &m {
                let facts: Vec<String> = [m["dev"].as_str().unwrap_or("").to_string(), m["genres"].as_array().map(|a| a.iter().filter_map(Value::as_str).collect::<Vec<_>>().join(" · ")).unwrap_or_default(),
                    m["released"].as_str().unwrap_or("").to_string(), m["price"].as_str().unwrap_or("").to_string()].into_iter().filter(|s| !s.is_empty()).collect();
                if !facts.is_empty() { ui.horizontal_wrapped(|ui| { ui.spacing_mut().item_spacing = vec2(8.0, 8.0); for f in &facts { tag(ui, f, false); } }); }
            }
            ui.add_space(6.0);
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = 14.0;
                let label = if g.id == "minecraft" { "Play" } else if g.installed { "Launch" } else { "Get" };
                if candy_button(ui, label, vec2(140.0, 44.0)).clicked() { launch = true; }
                let via = if g.id == "minecraft" { "Plays through Orbit".to_string() } else if g.installed { format!("Installed · {}", g.via) } else { format!("{} · installs through {}", g.tag, g.via) };
                ui.label(RichText::new(via).size(13.0).color(DIM));
            });
            ui.add_space(8.0);
            match (&meta, &m) {
                (None, _) => { ui.horizontal(|ui| { ui.spinner(); ui.label(RichText::new("Loading details...").color(MUTED)); }); }
                (Some(_), None) => { ui.label(RichText::new("No description available.").color(MUTED)); }
                (_, Some(m)) => {
                    ui.set_max_width(760.0);
                    if let Some(s) = m["short"].as_str().filter(|s| !s.is_empty()) { ui.add(egui::Label::new(RichText::new(s).size(15.0).color(TEXT)).wrap()); }
                    if let Some(s) = m["desc"].as_str() { ui.add(egui::Label::new(RichText::new(s).size(13.5).line_height(Some(21.0)).color(MUTED)).wrap()); }
                    let shots: Vec<String> = m["shots"].as_array().map(|a| a.iter().filter_map(|s| s.as_str().map(str::to_string)).collect()).unwrap_or_default();
                    if !shots.is_empty() {
                        ui.add_space(12.0);
                        let sw = (ui.available_width() - 10.0) / 2.0;
                        for pair in shots.chunks(2) {
                            ui.horizontal(|ui| {
                                ui.spacing_mut().item_spacing.x = 10.0;
                                for u in pair {
                                    let (r, _) = ui.allocate_exact_size(vec2(sw, sw * 9.0 / 16.0), Sense::hover());
                                    ui.painter().rect_filled(r, CornerRadius::same(12), Color32::from_white_alpha(8));
                                    if let Some(t) = app.state::<img::Images>().get(&ctx, &data, u, 900) {
                                        egui::Image::new((t.id(), r.size())).uv(cover_uv(t.resolution_vec2(), r.size(), 1.0)).corner_radius(CornerRadius::same(12)).paint_at(ui, r);
                                    }
                                }
                            });
                        }
                    }
                }
            }
        }).response.rect;
        let bottom = used.bottom().max(cover.bottom()) + 40.0;
        ui.allocate_exact_size(vec2(w, (bottom - hero.bottom()).max(0.0)), Sense::hover());
    });
    if launch { go(app, &g, &ctx); }
    if close { app.state::<GamesState>().detail = None; }
}
