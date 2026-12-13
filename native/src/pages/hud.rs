// HUD: the HUD editor (port of ui/hud-editor.js). A pixel-exact preview of the game screen, drawn with
// Minecraft's own font and textures from the client jar, where modules are dragged, scaled and styled.
// Every change lands in instance\config\orbit\hud.properties, which a running game re-reads twice a second.
// Better than the web: changes made in game (Right Shift editor) show up live, unknown modules survive a save.
mod layout;

use crate::kit::*;
use crate::{App, mods};
use eframe::egui::{self, Align2, Color32, CornerRadius, FontId, Margin, Pos2, Rect, RichText, Sense, Stroke, TextureHandle, pos2, vec2};
use layout::{Layout, ORDER, flag, flag_or, hex6, hex8, num, on, s};
use serde_json::json;
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Instant, SystemTime};

const EFFECTS: [(&str, &str, &str, bool); 3] = [("Strength II", "0:08", "ffc700", true), ("Speed II", "1:30", "33ebff", false), ("Fire Resistance", "4:52", "ff9900", false)];
const TEX: [(&str, &str); 16] = [
    ("font", "textures/font/ascii.png"), ("hotbar", "textures/gui/sprites/hud/hotbar.png"), ("selection", "textures/gui/sprites/hud/hotbar_selection.png"),
    ("crosshair", "textures/gui/sprites/hud/crosshair.png"), ("heart", "textures/gui/sprites/hud/heart/full.png"), ("heartBg", "textures/gui/sprites/hud/heart/container.png"),
    ("food", "textures/gui/sprites/hud/food_full.png"), ("xp", "textures/gui/sprites/hud/experience_bar_background.png"),
    ("helmet", "textures/item/diamond_helmet.png"), ("chestplate", "textures/item/diamond_chestplate.png"), ("leggings", "textures/item/diamond_leggings.png"),
    ("boots", "textures/item/diamond_boots.png"), ("sword", "textures/item/diamond_sword.png"), ("totem", "textures/item/totem_of_undying.png"),
    ("pearl", "textures/item/ender_pearl.png"), ("gapple", "textures/item/golden_apple.png"),
];

#[derive(Clone, Copy)]
struct GBox { x: f32, y: f32, w: f32, h: f32, sc: f32 }
struct Drag { id: String, corner: bool, start: (f32, f32), b: GBox }

#[derive(Default)]
struct Font { widths: Vec<f32>, cell: f32 }

#[derive(Default)]
pub(crate) struct HudState {
    loaded: bool,
    path: PathBuf,
    layout: Option<Layout>,
    pending: Arc<Mutex<Option<Vec<(String, egui::ColorImage)>>>>,
    tex: HashMap<String, TextureHandle>,
    font: Font,
    screen: Option<(u32, u32, u32, u32, u32)>,
    sel: String,
    drag: Option<Drag>,
    guides: Vec<(Option<f32>, Option<f32>)>,
    dirty_at: Option<Instant>,
    mtime: Option<SystemTime>,
    checked: Option<Instant>,
    lunar: Vec<String>,
    lunar_sel: String,
    reset_armed: Option<Instant>,
    to_top: bool,
    scroll_init: bool,
}

fn mtime(p: &std::path::Path) -> Option<SystemTime> { std::fs::metadata(p).and_then(|m| m.modified()).ok() }

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32) {
    let mut st = std::mem::take(app.state::<HudState>());
    page(app, &mut st, ui, content, t);
    *app.state::<HudState>() = st;
}

fn page(app: &mut App, st: &mut HudState, ui: &mut egui::Ui, content: Rect, _t: f32) {
    let ctx = ui.ctx().clone();
    if !st.loaded {
        st.loaded = true;
        st.path = layout::file(&app.paths.instance);
        st.layout = Some(layout::read(&st.path));
        st.mtime = mtime(&st.path);
        st.sel = std::env::var("ORBIT_HUD_SEL").ok().filter(|s| ORDER.contains(&s.as_str())).unwrap_or("keystrokes".into());
        st.lunar = layout::lunar_profiles();
        st.lunar_sel = if st.lunar.iter().any(|p| p == "Default") { "Default".into() } else { st.lunar.first().cloned().unwrap_or("Default".into()) };
        let ver = app.settings["gameVersion"].as_str().unwrap_or("1.21.11").to_string();
        let jar = app.paths.mc.join("versions").join(&ver).join(format!("{ver}.jar"));
        let (out, ctx2) = (st.pending.clone(), ctx.clone());
        std::thread::spawn(move || {
            let imgs = TEX.iter().filter_map(|(k, p)| {
                let b = mods::read_entry(&jar, &format!("assets/minecraft/{p}"))?;
                let i = image::load_from_memory(&b).ok()?.to_rgba8();
                Some((k.to_string(), egui::ColorImage::from_rgba_unmultiplied([i.width() as usize, i.height() as usize], i.as_raw())))
            }).collect();
            *out.lock().unwrap() = Some(imgs);
            ctx2.request_repaint();
        });
    }
    if let Some(imgs) = st.pending.lock().unwrap().take() {
        for (k, img) in imgs {
            if k == "font" { st.font = font_widths(&img); }
            st.tex.insert(k.clone(), ctx.load_texture(format!("hud-{k}"), img, egui::TextureOptions::NEAREST));
        }
    }
    if st.screen.is_none() {
        let (w, h) = ctx.input(|i| i.viewport().monitor_size).map(|s| ((s.x * ctx.pixels_per_point()).round() as u32, (s.y * ctx.pixels_per_point()).round() as u32)).filter(|(w, h)| *w >= 640 && *h >= 480).unwrap_or((1920, 1080));
        st.screen = Some(layout::screen_info(w, h, &app.paths.instance));
    }
    // debounced save (the web waits 180 ms too)
    if let Some(at) = st.dirty_at {
        if at.elapsed().as_millis() >= 180 && st.drag.is_none() {
            st.dirty_at = None;
            match layout::write(&st.path, st.layout.as_ref().unwrap()) { Ok(()) => st.mtime = mtime(&st.path), Err(e) => app.toast(format!("Couldn't save the HUD: {e}")) }
        } else { ctx.request_repaint_after(std::time::Duration::from_millis(60)); }
    }
    // the in-game editor writes the same file: pick its changes up live
    if st.drag.is_none() && st.dirty_at.is_none() && st.checked.is_none_or(|c| c.elapsed().as_millis() > 800) {
        st.checked = Some(Instant::now());
        let m = mtime(&st.path);
        if m != st.mtime { st.mtime = m; let l = layout::read(&st.path); if Some(&l) != st.layout.as_ref() { st.layout = Some(l); } }
        ctx.request_repaint_after(std::time::Duration::from_millis(900));
    }

    let mut sa = egui::ScrollArea::vertical().id_salt("hud-scroll").auto_shrink([false, false]);
    if st.to_top { sa = sa.vertical_scroll_offset(0.0); st.to_top = false; }
    if !st.scroll_init { st.scroll_init = true; if let Some(y) = std::env::var("ORBIT_SCROLL").ok().and_then(|v| v.parse::<f32>().ok()).filter(|y| *y > 0.0) { sa = sa.vertical_scroll_offset(y); } }
    ui.scope_builder(egui::UiBuilder::new().max_rect(content), |ui| {
        let o = sa.show(ui, |ui| {
            ui.set_width(ui.available_width() - 12.0);
            ui.add_space(20.0);
            reveal(ui, "hud-hero", |ui| hero(app, st, ui));
            ui.add_space(28.0);
            reveal(ui, "hud-editor", |ui| editor(app, st, ui));
            ui.add_space(90.0);
            gallery(app, st, ui);
            ui.add_space(40.0);
        });
        track_scroll(ui.ctx(), &o);
    });
}

// ------------------------------------------------------------------ hero + actions
fn hero(app: &mut App, st: &mut HudState, ui: &mut egui::Ui) {
    eyebrow(ui, "Orbit HUD · built into the client");
    ui.add_space(6.0);
    hero_title(ui, "Your screen. Your rules.", Some("Your rules."), 70.0);
    ui.add_space(4.0);
    let mut job = egui::text::LayoutJob::default();
    job.wrap.max_width = 630.0;
    let f = |c| egui::TextFormat { font_id: FontId::proportional(15.5), color: c, line_height: Some(25.0), ..Default::default() };
    job.append("Drag a module to move it. Pull its corner to resize. Everything lands in a running game within half a second, no mod and no restart. In game, press ", 0.0, f(MUTED));
    job.append("Right Shift", 0.0, egui::TextFormat { font_id: display(15.0), color: TEXT, line_height: Some(25.0), ..Default::default() });
    job.append(" to edit it right on your screen.", 0.0, f(MUTED));
    ui.scope(|ui| { ui.set_max_width(630.0); ui.label(job); });
    ui.add_space(22.0);
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 8.0;
        let l = st.layout.as_mut().unwrap();
        // HUD on
        egui::Frame::new().fill(GLASS).stroke(Stroke::new(1.0, Color32::from_white_alpha(22))).corner_radius(CornerRadius::same(12)).inner_margin(Margin::symmetric(14, 9)).show(ui, |ui| {
            ui.horizontal(|ui| {
                let mut en = l.enabled;
                if switch(ui, &mut en) { l.enabled = en; st.dirty_at = Some(Instant::now()); }
                ui.label(RichText::new("HUD on").font(display(14.0)).color(TEXT));
            });
        });
        // Lunar profile + import
        ui.spacing_mut().interact_size.y = 38.0;
        let profiles = if st.lunar.is_empty() { vec!["Default".to_string()] } else { st.lunar.clone() };
        egui::ComboBox::from_id_salt("hud-lunar").width(92.0).selected_text(RichText::new(&st.lunar_sel).color(TEXT)).show_ui(ui, |ui| {
            for p in &profiles { ui.selectable_value(&mut st.lunar_sel, p.clone(), p); }
        });
        let imp = ui.add_enabled_ui(!st.lunar.is_empty(), |ui| icon_button(ui, "Import from Lunar", true)).inner;
        if imp.clicked() {
            match layout::import_lunar(&st.lunar_sel) {
                Ok((nl, found)) => {
                    let mut nl = nl;
                    nl.extra = st.layout.as_ref().unwrap().extra.clone();
                    st.layout = Some(nl);
                    st.dirty_at = Some(Instant::now());
                    app.toast(if found.is_empty() { "That Lunar profile has none of these modules switched on.".to_string() }
                        else { format!("Imported from Lunar: {}.", found.iter().map(|id| layout::name(id).0).collect::<Vec<_>>().join(", ")) });
                }
                Err(e) => app.toast(e),
            }
        }
        if !st.lunar.is_empty() { imp.on_hover_text(format!("Copies which modules are on, where and how big from Lunar's {} profile", st.lunar_sel)); }
        else { imp.on_disabled_hover_text("No Lunar Client profiles on this PC"); }
        let armed = st.reset_armed.is_some_and(|a| a.elapsed().as_secs_f32() < 4.0);
        if icon_button(ui, if armed { "Click again to reset" } else { "Reset" }, false).on_hover_text("Every module goes back to Orbit's default place, size and colours").clicked() {
            if armed {
                let mut d = layout::defaults();
                d.extra = st.layout.as_ref().unwrap().extra.clone();
                st.layout = Some(d);
                st.reset_armed = None;
                st.dirty_at = Some(Instant::now());
                app.toast("HUD reset.");
            } else { st.reset_armed = Some(Instant::now()); }
        }
        if armed { ui.ctx().request_repaint_after(std::time::Duration::from_millis(250)); }
    });
}

/// Big two-tone heading: the accent part gets the icy sheen.
fn hero_title(ui: &mut egui::Ui, title: &str, accent: Option<&str>, size: f32) {
    let mut job = egui::text::LayoutJob::default();
    let (a, b) = accent.and_then(|a| title.find(a).map(|i| title.split_at(i))).unwrap_or((title, ""));
    job.append(a, 0.0, egui::TextFormat { font_id: display(size), color: TEXT, extra_letter_spacing: -size * 0.03, ..Default::default() });
    job.append(b, 0.0, egui::TextFormat { font_id: display(size), color: Color32::from_rgb(205, 212, 222), extra_letter_spacing: -size * 0.03, ..Default::default() });
    let g = ui.painter().layout_job(job);
    let (r, _) = ui.allocate_exact_size(vec2(g.size().x, g.size().y * 0.98), Sense::hover());
    // soft glow behind the accent words, like the web's text-shadow
    ui.painter().galley(r.min, g, TEXT);
}

/// A bordered button with an optional download glyph (drawn, no symbol fonts).
fn icon_button(ui: &mut egui::Ui, label: &str, download: bool) -> egui::Response {
    let g = ui.painter().layout_no_wrap(label.into(), FontId::proportional(14.0), TEXT);
    let pad = if download { 40.0 } else { 34.0 };
    let (r, resp) = ui.allocate_exact_size(vec2(g.size().x + pad, 38.0), Sense::click());
    let en = ui.is_enabled();
    let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered() && en, 0.12);
    let p = ui.painter();
    p.rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha((10.0 + 10.0 * h) as u8));
    p.rect_stroke(r, CornerRadius::same(10), Stroke::new(1.0, Color32::from_white_alpha((30.0 + 30.0 * h) as u8)), egui::StrokeKind::Inside);
    let col = if en { TEXT } else { DIM };
    let mut x = r.left() + 17.0;
    if download {
        let c = pos2(x + 4.0, r.center().y);
        let st = Stroke::new(1.5, col);
        p.line_segment([c + vec2(0.0, -6.0), c + vec2(0.0, 2.5)], st);
        p.add(egui::Shape::line(vec![c + vec2(-3.5, -1.0), c + vec2(0.0, 2.5), c + vec2(3.5, -1.0)], st));
        p.line_segment([c + vec2(-5.0, 6.0), c + vec2(5.0, 6.0)], st);
        x += 18.0;
    }
    p.galley(pos2(x, r.center().y - g.size().y / 2.0), g, col);
    resp
}

// ------------------------------------------------------------------ Minecraft bitmap font
fn font_widths(img: &egui::ColorImage) -> Font {
    let w = img.width();
    let cell = w / 16;
    let mut widths = vec![6.0; 256];
    for ch in 0..256usize {
        let (cx, cy) = ((ch % 16) * cell, (ch / 16) * cell);
        let mut found = 0;
        'x: for x in (0..cell).rev() { for y in 0..cell { if img.pixels()[(cy + y) * w + cx + x].a() > 0 { found = x + 1; break 'x; } } }
        widths[ch] = if ch == 32 { 4.0 } else if found > 0 { (found as f32 * 8.0 / cell as f32).round() + 1.0 } else { 6.0 };
    }
    Font { widths, cell: cell as f32 }
}

fn rgb(h: &str) -> Color32 {
    let v = u32::from_str_radix(h, 16).unwrap_or(0xffffff);
    Color32::from_rgb((v >> 16) as u8, (v >> 8) as u8, v as u8)
}
fn argb(h: &str) -> Color32 {
    let v = u32::from_str_radix(h, 16).unwrap_or(0);
    Color32::from_rgba_unmultiplied((v >> 16) as u8, (v >> 8) as u8, v as u8, (v >> 24) as u8)
}
fn shade(h: &str) -> Color32 { let c = rgb(h); Color32::from_rgb(c.r() / 4, c.g() / 4, c.b() / 4) }

/// Draws in GUI pixels: maps (x, y) through a translate/scale stack onto the screen.
#[derive(Clone, Copy)]
struct G<'a> { p: &'a egui::Painter, o: Pos2, k: f32, tx: f32, ty: f32, s: f32, a: f32, tex: &'a HashMap<String, TextureHandle>, font: &'a Font }

impl<'a> G<'a> {
    fn pt(&self, x: f32, y: f32) -> Pos2 { self.o + vec2((self.tx + self.s * x) * self.k, (self.ty + self.s * y) * self.k) }
    fn rect(&self, x: f32, y: f32, w: f32, h: f32) -> Rect { Rect::from_min_max(self.pt(x, y), self.pt(x + w, y + h)) }
    fn sub(&self, dx: f32, dy: f32, s: f32) -> G<'a> { G { tx: self.tx + self.s * dx, ty: self.ty + self.s * dy, s: self.s * s, ..*self } }
    fn col(&self, c: Color32) -> Color32 { c.gamma_multiply(self.a) }
    fn fill(&self, x: f32, y: f32, w: f32, h: f32, c: Color32) { if c.a() > 0 { self.p.rect_filled(self.rect(x, y, w, h), CornerRadius::ZERO, self.col(c)); } }
    fn img(&self, key: &str, x: f32, y: f32, w: f32, h: f32) {
        if let Some(t) = self.tex.get(key) { self.p.image(t.id(), self.rect(x, y, w, h), Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)), self.col(Color32::WHITE)); }
    }
    fn img_native(&self, key: &str, x: f32, y: f32) { if let Some(t) = self.tex.get(key) { let s = t.resolution(); self.img(key, x, y, s[0] as f32, s[1] as f32); } }
    fn tw(&self, s: &str) -> f32 { if s.is_empty() { return 0.0; } s.chars().map(|c| self.cw(c)).sum::<f32>() - 1.0 }
    fn cw(&self, c: char) -> f32 { self.font.widths.get((c as u32 & 255) as usize).copied().unwrap_or(6.0) }
    fn text(&self, s: &str, x: f32, y: f32, hexrgb: &str, shadow: bool) {
        if shadow { self.glyphs(s, x + 1.0, y + 1.0, shade(hexrgb)); }
        self.glyphs(s, x, y, rgb(hexrgb));
    }
    fn glyphs(&self, s: &str, x: f32, y: f32, c: Color32) {
        let Some(t) = self.tex.get("font") else {
            self.p.text(self.pt(x, y), Align2::LEFT_TOP, s, FontId::monospace(8.0 * self.s * self.k), self.col(c));
            return;
        };
        let (tw, th) = (t.resolution()[0] as f32, t.resolution()[1] as f32);
        let cell = self.font.cell.max(1.0);
        let mut m = egui::Mesh::with_texture(t.id());
        let mut cx = x;
        for ch in s.chars() {
            let code = (ch as u32 & 255) as usize;
            if code != 32 {
                let (u, v) = ((code % 16) as f32 * cell, (code / 16) as f32 * cell);
                m.add_rect_with_uv(self.rect(cx, y, 8.0, 8.0), Rect::from_min_max(pos2(u / tw, v / th), pos2((u + cell) / tw, (v + cell) / th)), self.col(c));
            }
            cx += self.cw(ch);
        }
        self.p.add(m);
    }
    /// Hud.panel() in the agent: rounded corners, a 1px outline on the box edge, a faint glass line along the top.
    fn panel(&self, x: f32, y: f32, w: f32, h: f32, bg: &str, ol: &str) {
        let (bgc, olc) = (argb(bg), argb(ol));
        if bgc.a() > 0 {
            if olc.a() > 0 { self.fill(x + 1.0, y + 1.0, w - 2.0, h - 2.0, bgc); }
            else { self.fill(x + 1.0, y, w - 2.0, h, bgc); self.fill(x, y + 1.0, 1.0, h - 2.0, bgc); self.fill(x + w - 1.0, y + 1.0, 1.0, h - 2.0, bgc); }
            self.fill(x + 1.0, y + 1.0, w - 2.0, 1.0, Color32::from_rgba_unmultiplied(255, 255, 255, 24));
        }
        if olc.a() > 0 {
            self.fill(x + 1.0, y, w - 2.0, 1.0, olc); self.fill(x + 1.0, y + h - 1.0, w - 2.0, 1.0, olc);
            self.fill(x, y + 1.0, 1.0, h - 2.0, olc); self.fill(x + w - 1.0, y + 1.0, 1.0, h - 2.0, olc);
        }
    }
}

// ------------------------------------------------------------------ geometry (mirrors Hud.java)
type M = serde_json::Map<String, serde_json::Value>;

fn lines(id: &str, m: &M) -> Vec<String> {
    let l: Vec<String> = match id {
        "fps" => vec!["240 FPS".into()],
        "cps" => vec![if flag(m, "right") { "12 | 4 CPS" } else { "12 CPS" }.into()],
        "ping" => vec!["23 ms".into()],
        "day" => vec!["Day 12".into()],
        "speed" => vec!["5.61 m/s".into()],
        "coords" => { let mut v = vec!["X: 128".to_string(), "Y: 64".into(), "Z: -302".into()]; if flag(m, "facing") { v.push("North (-Z)".into()); } v }
        "clock" => vec![if flag(m, "h24") { "21:37" } else { "9:37" }.into()],
        _ => vec![],
    };
    if flag_or(m, "brackets", false) { l.into_iter().map(|s| format!("[{s}]")).collect() } else { l }
}

fn size(g: &G, id: &str, m: &M) -> (f32, f32) {
    match id {
        "keystrokes" => (70.0, 46.0 + if flag(m, "mouse") { 24.0 } else { 0.0 } + if flag(m, "space") { 14.0 } else { 0.0 }),
        "armor" => (44.0, (if flag(m, "hand") { 5.0 } else { 4.0 }) * 17.0 - 1.0),
        "totems" => (18.0 + g.tw("x3") + 2.0, 16.0),
        "effects" => {
            let nw = EFFECTS.iter().map(|e| g.tw(e.0)).fold(0.0, f32::max);
            let t = EFFECTS.iter().map(|e| g.tw(e.1)).fold(0.0, f32::max);
            ((num(m, "minWidth", 0.0) as f32).max(nw + 6.0 + t + 10.0), EFFECTS.len() as f32 * 10.0 + 5.0)
        }
        _ => {
            let ls = lines(id, m);
            ((num(m, "minWidth", 0.0) as f32).max(ls.iter().map(|l| g.tw(l)).fold(0.0, f32::max) + 10.0), ls.len() as f32 * 10.0 + 5.0)
        }
    }
}

fn pivot(anchor: &str, w: f32, h: f32) -> (f32, f32, f32, f32) {
    if anchor == "bottomCenterLeft" { return (w / 2.0 - 91.0, h, 1.0, 1.0); }
    if anchor == "bottomCenterRight" { return (w / 2.0 + 91.0, h, 0.0, 1.0); }
    let px = if anchor.ends_with("Left") { 0.0 } else if anchor.ends_with("Right") { 1.0 } else { 0.5 };
    let py = if anchor.starts_with("top") { 0.0 } else if anchor.starts_with("bottom") { 1.0 } else { 0.5 };
    (w * px, h * py, px, py)
}

fn gbox(g: &G, l: &Layout, id: &str, sw: f32, sh: f32) -> GBox {
    let m = l.get(id);
    let (w, h) = size(g, id, m);
    let sc = (num(m, "scale", 1.0) as f32).max(0.25);
    let sc = if num(m, "scale", 1.0) == 0.0 { 1.0 } else { sc };
    let (ax, ay, px, py) = pivot(s(m, "anchor", "topLeft"), sw, sh);
    GBox { x: ax + num(m, "x", 0.0) as f32 - px * w * sc, y: ay + num(m, "y", 0.0) as f32 - py * h * sc, w, h, sc }
}

/// Re-anchors a module to the third of the screen its centre sits in, keeping it where it is.
fn set_box(g: &G, l: &mut Layout, id: &str, x: f32, y: f32, sc: f32, sw: f32, sh: f32) {
    let (w, h) = size(g, id, l.get(id));
    let (cx, cy) = (x + w * sc / 2.0, y + h * sc / 2.0);
    let px = if cx < sw / 3.0 { 0.0 } else if cx > sw * 2.0 / 3.0 { 1.0 } else { 0.5 };
    let py = if cy < sh / 3.0 { 0.0 } else if cy > sh * 2.0 / 3.0 { 1.0 } else { 0.5 };
    let anchor = format!("{}{}", if py == 0.0 { "top" } else if py == 1.0 { "bottom" } else { "middle" }, if px == 0.0 { "Left" } else if px == 1.0 { "Right" } else { "Center" });
    let m = l.get_mut(id);
    m.insert("anchor".into(), json!(anchor));
    m.insert("x".into(), layout::round2((x + px * w * sc - sw * px) as f64));
    m.insert("y".into(), layout::round2((y + py * h * sc - sh * py) as f64));
    m.insert("scale".into(), layout::round2(sc as f64));
}

fn outline_of(id: &str, m: &M) -> String { hex8(m, "outline", if id == "armor" || id == "totems" { "00000000" } else { "ffffffff" }) }

fn draw_module(g: &G, id: &str, m: &M) {
    let (w, h) = size(g, id, m);
    let color = hex6(m, "color", "ffffff");
    let shadow = flag(m, "shadow");
    if id == "keystrokes" {
        let (up, down, dc, ol) = (hex8(m, "bg", "66000000"), hex8(m, "pressedBg", "ccffffff"), hex6(m, "pressedColor", "000000"), outline_of(id, m));
        let key_at = |x: f32, y: f32, kw: f32, kh: f32, label: Option<&str>, pressed: bool| {
            g.panel(x, y, kw, kh, if pressed { &down } else { &up }, &ol);
            if let Some(lb) = label { g.text(lb, x + ((kw - g.tw(lb)) / 2.0).floor(), y + ((kh - 8.0) / 2.0).floor(), if pressed { &dc } else { &color }, shadow && !pressed); }
        };
        key_at(24.0, 0.0, 22.0, 22.0, Some("W"), true); key_at(0.0, 24.0, 22.0, 22.0, Some("A"), false);
        key_at(24.0, 24.0, 22.0, 22.0, Some("S"), false); key_at(48.0, 24.0, 22.0, 22.0, Some("D"), false);
        let mut y = 48.0;
        if flag(m, "mouse") {
            let cps = flag(m, "cps");
            key_at(0.0, y, 34.0, 22.0, if cps { None } else { Some("LMB") }, true);
            key_at(36.0, y, 34.0, 22.0, if cps { None } else { Some("RMB") }, false);
            if cps {
                g.text("LMB", ((34.0 - g.tw("LMB")) / 2.0).floor(), y + 3.0, &dc, false);
                g.text("RMB", 36.0 + ((34.0 - g.tw("RMB")) / 2.0).floor(), y + 3.0, &color, shadow);
                let a = g.sub(17.0, y + 13.0, 0.75); a.text("12 CPS", -(g.tw("12 CPS") / 2.0).floor(), 0.0, &dc, false);
                let b = g.sub(53.0, y + 13.0, 0.75); b.text("4 CPS", -(g.tw("4 CPS") / 2.0).floor(), 0.0, &color, shadow);
            }
            y += 24.0;
        }
        if flag(m, "space") { key_at(0.0, y, 70.0, 12.0, None, false); g.fill(24.0, y + 5.0, 22.0, 1.0, rgb(&color)); }
        return;
    }
    g.panel(0.0, 0.0, w, h, &hex8(m, "bg", if id == "armor" || id == "totems" { "00000000" } else { "6f000000" }), &outline_of(id, m));
    match id {
        "armor" => {
            let mut items = vec!["helmet", "chestplate", "leggings", "boots"];
            if flag(m, "hand") { items.push("sword"); }
            let dur = [363, 528, 495, 429, 1561];
            let left = s(m, "durability", "right") == "left";
            for (i, it) in items.iter().enumerate() {
                let y = i as f32 * 17.0;
                g.img(it, if left { w - 16.0 } else { 0.0 }, y, 16.0, 16.0);
                let t = dur[i].to_string();
                g.text(&t, if left { w - 18.0 - g.tw(&t) } else { 18.0 }, y + 4.0, "55ff55", shadow);
            }
        }
        "totems" => { g.img("totem", 0.0, 0.0, 16.0, 16.0); g.text("x3", 18.0, 4.0, &color, shadow); }
        "effects" => {
            for (i, (name, time, col, low)) in EFFECTS.iter().enumerate() {
                g.text(name, 5.0, 4.0 + i as f32 * 10.0, col, shadow);
                g.text(time, w - 5.0 - g.tw(time), 4.0 + i as f32 * 10.0, if *low { "ff5555" } else { &color }, shadow);
            }
        }
        _ => {
            let ls = lines(id, m);
            let center = ls.len() == 1;
            for (i, l) in ls.iter().enumerate() { g.text(l, if center { ((w - g.tw(l)) / 2.0).floor() } else { 5.0 }, 4.0 + i as f32 * 10.0, &color, shadow); }
        }
    }
}

fn draw_scene(g: &G, app: &App, stage: Rect, sw: f32, sh: f32) {
    if let Some(tex) = app.panos.first() {
        let ts = tex.resolution_vec2();
        let k = (stage.width() / ts.x).max(stage.height() / ts.y);
        let r = Rect::from_center_size(stage.center(), ts * k);
        let uv = Rect::from_min_max(pos2((r.left() - stage.left()).abs() / r.width(), (r.top() - stage.top()).abs() / r.height()),
            pos2(1.0 - (r.right() - stage.right()).abs() / r.width(), 1.0 - (r.bottom() - stage.bottom()).abs() / r.height()));
        g.p.add(egui::epaint::RectShape::filled(stage, CornerRadius::same(17), Color32::WHITE).with_texture(tex.id(), uv));
    } else {
        let mut mesh = egui::Mesh::default();
        let (a, b) = (Color32::from_rgb(106, 160, 216), Color32::from_rgb(47, 74, 42));
        mesh.colored_vertex(stage.left_top(), a); mesh.colored_vertex(stage.right_top(), a); mesh.colored_vertex(stage.left_bottom(), b); mesh.colored_vertex(stage.right_bottom(), b);
        mesh.add_triangle(0, 1, 2); mesh.add_triangle(1, 3, 2);
        g.p.add(mesh);
    }
    g.p.rect_filled(stage, CornerRadius::same(17), Color32::from_black_alpha(46));
    let hx = (sw / 2.0).floor() - 91.0;
    g.img_native("crosshair", (sw / 2.0).floor() - 7.0, (sh / 2.0).floor() - 7.0);
    g.img_native("hotbar", hx, sh - 22.0);
    g.img_native("selection", hx - 1.0, sh - 23.0);
    for (i, it) in ["sword", "pearl", "gapple", "totem"].iter().enumerate() { g.img(it, hx + 3.0 + i as f32 * 20.0, sh - 19.0, 16.0, 16.0); }
    g.img_native("xp", hx, sh - 29.0);
    for i in 0..10 {
        let i = i as f32;
        g.img_native("heartBg", hx + i * 8.0, sh - 39.0);
        g.img_native("heart", hx + i * 8.0, sh - 39.0);
        g.img_native("food", hx + 182.0 - 9.0 - i * 8.0, sh - 39.0);
    }
}

// ------------------------------------------------------------------ editor
fn editor(app: &mut App, st: &mut HudState, ui: &mut egui::Ui) {
    let (sw_px, sh_px, gs, sw, sh) = st.screen.unwrap();
    let (sw, sh) = (sw as f32, sh as f32);
    let avail = ui.available_width();
    let side_w = 330.0;
    let stage_w = avail - side_w - 16.0;
    let top = ui.cursor().min;
    let stage = Rect::from_min_size(top, vec2(stage_w, (stage_w * sh / sw).round()));
    let k = stage.width() / sw;
    let id = ui.scope_id().with("hud-stage");
    let resp = ui.interact(stage, id, Sense::click_and_drag());
    let painter = ui.painter_at(stage.expand(2.0));
    let tex = std::mem::take(&mut st.tex);
    let font = std::mem::take(&mut st.font);
    {
        let g = G { p: &painter, o: stage.min, k, tx: 0.0, ty: 0.0, s: 1.0, a: 1.0, tex: &tex, font: &font };
        draw_scene(&g, app, stage, sw, sh);

        // ---- interaction
        let to_gui = |p: Pos2| ((p.x - stage.left()) / k, (p.y - stage.top()) / k);
        let hit = |l: &Layout, sel: &str, p: (f32, f32)| -> Option<(String, bool)> {
            let s0 = gbox(&g, l, sel, sw, sh);
            let hs = 6.0 / k;
            if (p.0 - (s0.x + s0.w * s0.sc)).abs() < hs && (p.1 - (s0.y + s0.h * s0.sc)).abs() < hs { return Some((sel.to_string(), true)); }
            ORDER.iter().rev().filter(|id| on(l.get(id)) || **id == sel).find(|id| { let b = gbox(&g, l, id, sw, sh); p.0 >= b.x && p.0 <= b.x + b.w * b.sc && p.1 >= b.y && p.1 <= b.y + b.h * b.sc }).map(|id| (id.to_string(), false))
        };
        let (pressed, down, ptr, shift) = ui.input(|i| (i.pointer.primary_pressed(), i.pointer.primary_down(), i.pointer.interact_pos(), i.modifiers.shift));
        let l = st.layout.as_mut().unwrap();
        if pressed && let Some(p) = ptr.filter(|p| stage.contains(*p)) {
            let gp = to_gui(p);
            if let Some((hid, corner)) = hit(l, &st.sel, gp) {
                st.sel = hid.clone();
                let b = gbox(&g, l, &hid, sw, sh);
                st.drag = Some(Drag { id: hid, corner, start: gp, b });
            }
            resp.request_focus();
        }
        if let Some(d) = &st.drag {
            if down && let Some(p) = ptr {
                let gp = to_gui(p);
                let b = d.b;
                if d.corner {
                    let sc = ((gp.0 - b.x) / b.w).max((gp.1 - b.y) / b.h).clamp(0.5, 4.0);
                    set_box(&g, l, &d.id, b.x, b.y, (sc * 20.0).round() / 20.0, sw, sh);
                    ui.ctx().set_cursor_icon(egui::CursorIcon::ResizeNwSe);
                } else {
                    let (x, y) = snap(&g, l, &d.id, b.x + gp.0 - d.start.0, b.y + gp.1 - d.start.1, b.w * b.sc, b.h * b.sc, sw, sh, &mut st.guides);
                    set_box(&g, l, &d.id, (x * 2.0).round() / 2.0, (y * 2.0).round() / 2.0, b.sc, sw, sh);
                    ui.ctx().set_cursor_icon(egui::CursorIcon::Grabbing);
                }
            } else {
                st.drag = None;
                st.guides.clear();
                st.dirty_at = Some(Instant::now());
            }
        } else if let Some(p) = resp.hover_pos() {
            if let Some((_, corner)) = hit(l, &st.sel, to_gui(p)) { ui.ctx().set_cursor_icon(if corner { egui::CursorIcon::ResizeNwSe } else { egui::CursorIcon::Grab }); }
        }
        if resp.has_focus() {
            ui.memory_mut(|m| m.set_focus_lock_filter(id, egui::EventFilter { horizontal_arrows: true, vertical_arrows: true, ..Default::default() }));
            let step = if shift { 5.0 } else { 1.0 };
            let mv = ui.input(|i| [(egui::Key::ArrowLeft, -step, 0.0), (egui::Key::ArrowRight, step, 0.0), (egui::Key::ArrowUp, 0.0, -step), (egui::Key::ArrowDown, 0.0, step)]
                .iter().find(|(k, _, _)| i.key_pressed(*k)).map(|(_, x, y)| (*x, *y)));
            if let Some((dx, dy)) = mv { let b = gbox(&g, l, &st.sel, sw, sh); set_box(&g, l, &st.sel.clone(), b.x + dx, b.y + dy, b.sc, sw, sh); st.dirty_at = Some(Instant::now()); }
            if ui.input(|i| i.key_pressed(egui::Key::Delete) || i.key_pressed(egui::Key::Backspace)) { l.get_mut(&st.sel).insert("on".into(), json!(false)); st.dirty_at = Some(Instant::now()); }
        }

        // ---- modules
        for mid in ORDER {
            let m = l.get(mid);
            if !on(m) && mid != st.sel { continue; }
            let b = gbox(&g, l, mid, sw, sh);
            let gm = G { tx: b.x, ty: b.y, s: b.sc, a: if !l.enabled || !on(m) { 0.35 } else { 1.0 }, ..g };
            draw_module(&gm, mid, m);
        }
        // selection frame, corner handle and snap guides at screen resolution
        let b = gbox(&g, l, &st.sel, sw, sh);
        let r = Rect::from_min_size(stage.min + vec2(b.x * k, b.y * k), vec2(b.w * b.sc * k, b.h * b.sc * k));
        let line = Color32::from_rgb(232, 234, 237);
        painter.rect_stroke(r.expand(1.0), CornerRadius::ZERO, Stroke::new(2.0, line), egui::StrokeKind::Middle);
        painter.rect_filled(Rect::from_center_size(r.right_bottom(), vec2(10.0, 10.0)), CornerRadius::ZERO, line);
        painter.rect_filled(Rect::from_center_size(r.right_bottom(), vec2(4.0, 4.0)), CornerRadius::ZERO, Color32::from_rgb(5, 7, 10));
        for (gx, gy) in &st.guides {
            let pts = match (gx, gy) { (Some(x), _) => [pos2(stage.left() + x * k, stage.top()), pos2(stage.left() + x * k, stage.bottom())], (_, Some(y)) => [pos2(stage.left(), stage.top() + y * k), pos2(stage.right(), stage.top() + y * k)], _ => continue };
            painter.extend(egui::Shape::dashed_line(&pts, Stroke::new(1.0, Color32::from_rgba_unmultiplied(232, 234, 237, 204)), 6.0, 5.0));
        }
    }
    ui.painter().rect_stroke(stage, CornerRadius::same(18), Stroke::new(1.0, if resp.has_focus() { Color32::from_white_alpha(70) } else { Color32::from_white_alpha(34) }), egui::StrokeKind::Outside);
    // caption
    let cap_y = stage.bottom() + 16.0;
    let p = ui.painter();
    p.text(pos2(stage.left() + 4.0, cap_y), Align2::LEFT_CENTER, format!("{sw_px}×{sh_px} · GUI scale {gs} · {}×{}", sw as u32, sh as u32), FontId::proportional(11.5), DIM);
    p.text(pos2(stage.right() - 4.0, cap_y), Align2::RIGHT_CENTER, "Drag to move · corner to scale · arrows nudge · Del hides", FontId::proportional(11.5), DIM);

    // ---- side panel
    let side = Rect::from_min_size(pos2(stage.right() + 16.0, top.y), vec2(side_w, 2000.0));
    let side_r = ui.scope_builder(egui::UiBuilder::new().max_rect(side), |ui| {
        let pr = ui.painter().clone();
        let g = G { p: &pr, o: stage.min, k, tx: 0.0, ty: 0.0, s: 1.0, a: 1.0, tex: &tex, font: &font };
        props(app, st, ui, &g, sw, sh);
        ui.add_space(14.0);
        ui.label(RichText::new("M\u{200A}O\u{200A}D\u{200A}U\u{200A}L\u{200A}E\u{200A}S").size(11.5).color(MUTED).strong());
        ui.add_space(2.0);
        module_list(st, ui);
    }).response.rect;
    st.tex = tex;
    st.font = font;
    ui.allocate_rect(Rect::from_min_max(top, pos2(top.x + avail, (cap_y + 12.0).max(side_r.bottom()))), Sense::hover());
}

#[allow(clippy::too_many_arguments)]
fn snap(g: &G, l: &Layout, id: &str, mut x: f32, mut y: f32, w: f32, h: f32, sw: f32, sh: f32, guides: &mut Vec<(Option<f32>, Option<f32>)>) -> (f32, f32) {
    let (t, mg) = (3.0, 2.0);
    guides.clear();
    for (edge, target) in [(x, mg), (x + w, sw - mg), (x + w / 2.0, sw / 2.0)] { if (edge - target).abs() < t { x += target - edge; guides.push((Some(target), None)); break; } }
    for (edge, target) in [(y, mg), (y + h, sh - mg), (y + h / 2.0, sh / 2.0)] { if (edge - target).abs() < t { y += target - edge; guides.push((None, Some(target))); break; } }
    for other in ORDER {
        if other == id || !on(l.get(other)) { continue; }
        let o = gbox(g, l, other, sw, sh);
        let (ow, oh) = (o.w * o.sc, o.h * o.sc);
        if !guides.iter().any(|g| g.0.is_some()) { for tt in [o.x, o.x + ow] { for e in [0.0, w] { if (x + e - tt).abs() < t { x = tt - e; guides.push((Some(tt), None)); } } } }
        if !guides.iter().any(|g| g.1.is_some()) { for tt in [o.y, o.y + oh] { for e in [0.0, h] { if (y + e - tt).abs() < t { y = tt - e; guides.push((None, Some(tt))); } } } }
    }
    (x.clamp(0.0, (sw - w).max(0.0)), y.clamp(0.0, (sh - h).max(0.0)))
}

// ------------------------------------------------------------------ side panel
fn hp_label(ui: &mut egui::Ui, t: &str) {
    let (r, _) = ui.allocate_exact_size(vec2(84.0, 26.0), Sense::hover());
    let spaced: String = t.to_uppercase().chars().flat_map(|c| [c, '\u{200A}']).collect();
    ui.painter().text(r.left_center(), Align2::LEFT_CENTER, spaced, FontId::proportional(11.0), MUTED);
}

/// A thin slider with a round white knob (the web's range input); true when changed.
fn slider(ui: &mut egui::Ui, v: &mut f32, lo: f32, hi: f32, step: f32, w: f32) -> bool {
    let (r, resp) = ui.allocate_exact_size(vec2(w, 26.0), Sense::click_and_drag());
    let mut changed = false;
    if (resp.dragged() || resp.clicked()) && let Some(p) = resp.interact_pointer_pos() {
        let u = ((p.x - r.left() - 9.0) / (r.width() - 18.0)).clamp(0.0, 1.0);
        let nv = ((lo + u * (hi - lo)) / step).round() * step;
        if (nv - *v).abs() > 1e-4 { *v = nv; changed = true; }
    }
    let u = ((*v - lo) / (hi - lo)).clamp(0.0, 1.0);
    let p = ui.painter();
    let track = Rect::from_min_max(pos2(r.left() + 2.0, r.center().y - 2.0), pos2(r.right() - 2.0, r.center().y + 2.0));
    p.rect_filled(track, CornerRadius::same(2), Color32::from_white_alpha(28));
    let x = r.left() + 9.0 + u * (r.width() - 18.0);
    p.rect_filled(Rect::from_min_max(track.min, pos2(x, track.bottom())), CornerRadius::same(2), Color32::from_rgb(200, 204, 212));
    let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered() || resp.dragged(), 0.1);
    p.circle_filled(pos2(x, r.center().y + 1.0), 9.5, Color32::from_black_alpha(80));
    p.circle_filled(pos2(x, r.center().y), 9.0 + h, Color32::WHITE);
    changed
}

fn swatch(ui: &mut egui::Ui, hex: &str) -> Option<String> {
    let c = rgb(hex);
    let mut a = [c.r(), c.g(), c.b()];
    ui.spacing_mut().interact_size = vec2(34.0, 26.0);
    let r = ui.color_edit_button_srgb(&mut a);
    ui.painter().rect_stroke(r.rect, CornerRadius::same(7), Stroke::new(1.0, Color32::from_white_alpha(50)), egui::StrokeKind::Outside);
    r.changed().then(|| format!("{:02x}{:02x}{:02x}", a[0], a[1], a[2]))
}

fn check_row(ui: &mut egui::Ui, m: &mut M, k: &str, label: &str, def: bool, dirty: &mut bool) {
    ui.horizontal(|ui| {
        let mut v = flag_or(m, k, def);
        let r = switch(ui, &mut v);
        ui.add_space(6.0);
        if ui.add(egui::Label::new(RichText::new(label).font(display(13.0)).color(TEXT)).sense(Sense::click())).clicked() { v = !flag_or(m, k, def); m.insert(k.into(), json!(v)); *dirty = true; }
        if r { m.insert(k.into(), json!(v)); *dirty = true; }
    });
}

fn background_row(ui: &mut egui::Ui, m: &mut M, label: &str, k: &str, def: &str, dirty: &mut bool) {
    ui.horizontal(|ui| {
        hp_label(ui, label);
        let v = hex8(m, k, def);
        let alpha = (u8::from_str_radix(&v[..2], 16).unwrap_or(0) as f32 / 2.55).round();
        let mut a = alpha;
        if let Some(c) = swatch(ui, &v[2..]) { m.insert(k.into(), json!(format!("{}{c}", &v[..2]))); *dirty = true; }
        let w = ui.available_width() - 48.0;
        if slider(ui, &mut a, 0.0, 100.0, 1.0, w) { m.insert(k.into(), json!(format!("{:02x}{}", (a * 2.55).round() as u8, &hex8(m, k, def)[2..]))); *dirty = true; }
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| ui.label(RichText::new(format!("{}%", a as i32)).size(12.0).color(GOOD)));
    });
}

fn props(_app: &mut App, st: &mut HudState, ui: &mut egui::Ui, g: &G, sw: f32, sh: f32) {
    let winter = _app.winter;
    let sel = st.sel.clone();
    let mut dirty = false;
    glass(ui, winter, |ui| {
        ui.spacing_mut().item_spacing.y = 9.0;
        let l = st.layout.as_mut().unwrap();
        let (title, desc) = layout::name(&sel);
        ui.horizontal_top(|ui| {
            ui.vertical(|ui| {
                ui.set_width(ui.available_width() - 50.0);
                ui.spacing_mut().item_spacing.y = 3.0;
                ui.label(RichText::new(title).font(display(19.0)).color(TEXT));
                ui.label(RichText::new(desc).size(12.5).color(DIM));
            });
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Min), |ui| {
                let mut v = on(l.get(&sel));
                if switch(ui, &mut v) { l.get_mut(&sel).insert("on".into(), json!(v)); dirty = true; }
            });
        });
        // size
        ui.horizontal(|ui| {
            hp_label(ui, "Size");
            let b = gbox(g, l, &sel, sw, sh);
            let mut sc = b.sc;
            let w = ui.available_width() - 56.0;
            if slider(ui, &mut sc, 0.5, 4.0, 0.05, w) { set_box(g, l, &sel, b.x, b.y, sc, sw, sh); dirty = true; }
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| ui.label(RichText::new(format!("{:.2}×", num(l.get(&sel), "scale", 1.0))).size(12.0).color(GOOD)));
        });
        let m = l.get_mut(&sel);
        if sel != "armor" {
            ui.horizontal(|ui| { hp_label(ui, "Text"); if let Some(c) = swatch(ui, &hex6(m, "color", "ffffff")) { m.insert("color".into(), json!(c)); dirty = true; } });
        }
        let bg_def = if sel == "keystrokes" { "66000000" } else if sel == "armor" || sel == "totems" { "00000000" } else { "6f000000" };
        background_row(ui, m, "Background", "bg", bg_def, &mut dirty);
        background_row(ui, m, "Outline", "outline", if sel == "armor" || sel == "totems" { "00000000" } else { "ffffffff" }, &mut dirty);
        check_row(ui, m, "shadow", "Text shadow", true, &mut dirty);
        match sel.as_str() {
            "keystrokes" => {
                check_row(ui, m, "mouse", "Mouse buttons", true, &mut dirty);
                check_row(ui, m, "cps", "CPS under mouse buttons", true, &mut dirty);
                check_row(ui, m, "space", "Space bar", true, &mut dirty);
                ui.horizontal(|ui| {
                    hp_label(ui, "Pressed");
                    if let Some(c) = swatch(ui, &hex6(m, "pressedColor", "000000")) { m.insert("pressedColor".into(), json!(c)); dirty = true; }
                    ui.add_space(-2.0);
                    let v = hex8(m, "pressedBg", "ccffffff");
                    let mut a = (u8::from_str_radix(&v[..2], 16).unwrap_or(0) as f32 / 2.55).round();
                    if let Some(c) = swatch(ui, &v[2..]) { m.insert("pressedBg".into(), json!(format!("{}{c}", &v[..2]))); dirty = true; }
                    let w = ui.available_width() - 48.0;
                    if slider(ui, &mut a, 0.0, 100.0, 1.0, w) { m.insert("pressedBg".into(), json!(format!("{:02x}{}", (a * 2.55).round() as u8, &hex8(m, "pressedBg", "ccffffff")[2..]))); dirty = true; }
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| ui.label(RichText::new(format!("{}%", a as i32)).size(12.0).color(GOOD)));
                });
            }
            "cps" => check_row(ui, m, "right", "Right-click CPS", true, &mut dirty),
            "coords" => check_row(ui, m, "facing", "Facing direction", true, &mut dirty),
            "armor" => {
                check_row(ui, m, "hand", "Held item", true, &mut dirty);
                ui.horizontal(|ui| {
                    hp_label(ui, "Layout");
                    let mut d = s(m, "durability", "right").to_string();
                    egui::ComboBox::from_id_salt("hud-dur").width(ui.available_width() - 8.0).selected_text(if d == "left" { "Durability left" } else { "Durability right" }).show_ui(ui, |ui| {
                        ui.selectable_value(&mut d, "right".into(), "Durability right");
                        ui.selectable_value(&mut d, "left".into(), "Durability left");
                    });
                    if d != s(m, "durability", "right") { m.insert("durability".into(), json!(d)); dirty = true; }
                });
            }
            "totems" => check_row(ui, m, "showZero", "Show when you have none", true, &mut dirty),
            "clock" => check_row(ui, m, "h24", "24-hour", true, &mut dirty),
            _ => {}
        }
        if layout::TEXT_IDS.contains(&sel.as_str()) { check_row(ui, m, "brackets", "[Brackets]", false, &mut dirty); }
        let (sep, _) = ui.allocate_exact_size(vec2(ui.available_width(), 1.0), Sense::hover());
        ui.painter().rect_filled(sep, CornerRadius::ZERO, Color32::from_white_alpha(18));
        ui.label(RichText::new(format!("{} · {:.1}, {:.1}", s(m, "anchor", "topLeft"), num(m, "x", 0.0), num(m, "y", 0.0))).size(11.5).color(DIM));
    });
    if dirty { st.dirty_at = Some(Instant::now()); }
}

fn module_list(st: &mut HudState, ui: &mut egui::Ui) {
    let w = (ui.available_width() - 6.0) / 2.0;
    let top = ui.cursor().min;
    let l = st.layout.as_mut().unwrap();
    for (i, id) in ORDER.iter().enumerate() {
        let r = Rect::from_min_size(top + vec2((i % 2) as f32 * (w + 6.0), (i / 2) as f32 * 46.0), vec2(w, 40.0));
        let resp = ui.interact(r, ui.scope_id().with(("hud-item", id)), Sense::click());
        let sel = st.sel == *id;
        let mut is_on = on(l.get(id));
        let p = ui.painter();
        p.rect_filled(r, CornerRadius::same(11), if resp.hovered() { GLASS_HI } else { GLASS });
        p.rect_stroke(r, CornerRadius::same(11), if sel { Stroke::new(1.5, Color32::from_rgb(232, 234, 237)) } else { Stroke::new(1.0, Color32::from_white_alpha(16)) }, egui::StrokeKind::Inside);
        p.text(r.left_center() + vec2(11.0, 0.0), Align2::LEFT_CENTER, layout::name(id).0, display(12.5), if is_on { TEXT } else { DIM });
        let sw_r = Rect::from_min_size(pos2(r.right() - 44.0, r.center().y - 10.0), vec2(36.0, 20.0));
        let flipped = ui.scope_builder(egui::UiBuilder::new().max_rect(sw_r), |ui| switch(ui, &mut is_on)).inner;
        if flipped { l.get_mut(id).insert("on".into(), json!(is_on)); if is_on { st.sel = id.to_string(); } st.dirty_at = Some(Instant::now()); }
        else if resp.clicked() { st.sel = id.to_string(); }
    }
    let rows = ORDER.len().div_ceil(2) as f32;
    ui.allocate_rect(Rect::from_min_size(top, vec2(ui.available_width(), rows * 46.0 - 6.0)), Sense::hover());
}

// ------------------------------------------------------------------ gallery
fn gallery(app: &mut App, st: &mut HudState, ui: &mut egui::Ui) {
    reveal(ui, "hud-gal-head", |ui| {
        eyebrow(ui, "Every module");
        ui.label(RichText::new("Pick what matters in a fight.").font(display(42.0)).color(TEXT));
        ui.add(egui::Label::new(RichText::new("Each card is drawn with Minecraft's own font and textures, exactly as it shows in game. Click one to switch it on and jump to it in the editor.").size(15.0).color(MUTED)).wrap());
    });
    ui.add_space(24.0);
    let avail = ui.available_width();
    let cols = ((avail + 12.0) / (236.0 + 12.0)).floor().max(1.0) as usize;
    let cw = (avail - 12.0 * (cols as f32 - 1.0)) / cols as f32;
    let ch = 236.0;
    let top = ui.cursor().min;
    let tex = std::mem::take(&mut st.tex);
    let font = std::mem::take(&mut st.font);
    let mut clicked = None;
    for (i, id) in ORDER.iter().enumerate() {
        let r = Rect::from_min_size(top + vec2((i % cols) as f32 * (cw + 12.0), (i / cols) as f32 * (ch + 12.0)), vec2(cw, ch));
        if !ui.is_rect_visible(r) { continue; }
        reveal_at(ui, ("hud-card", *id), r, |ui| lean(ui, ("hud-card", *id), true, |ui| { let out = (|ui: &mut egui::Ui| {
        let resp = ui.interact(r, ui.scope_id().with(("hud-card", id)), Sense::click());
        let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered(), 0.25);
        let l = st.layout.as_ref().unwrap();
        let m = l.get(id);
        let is_on = on(m);
        let p = ui.painter();
        p.rect_filled(r, CornerRadius::same(18), GLASS);
        p.rect_stroke(r, CornerRadius::same(18), Stroke::new(1.0, Color32::from_white_alpha(if is_on { 60 } else { 18 } + (h * 30.0) as u8)), egui::StrokeKind::Inside);
        // checkered stage
        let stage = Rect::from_min_size(r.min + vec2(14.0, 14.0), vec2(cw - 28.0, 150.0));
        p.rect_filled(stage, CornerRadius::same(12), Color32::from_rgb(14, 15, 19));
        let sq = 12.0;
        let clip = p.with_clip_rect(stage.shrink(1.0));
        let (nx, ny) = ((stage.width() / sq).ceil() as i32, (stage.height() / sq).ceil() as i32);
        for yy in 0..ny { for xx in 0..nx { if (xx + yy) % 2 == 0 { clip.rect_filled(Rect::from_min_size(stage.min + vec2(xx as f32 * sq, yy as f32 * sq), vec2(sq, sq)), CornerRadius::ZERO, Color32::from_rgb(20, 21, 26)); } } }
        // the module art at up to 3 px per GUI pixel, lifted a little on hover
        let g0 = G { p: &clip, o: Pos2::ZERO, k: 1.0, tx: 0.0, ty: 0.0, s: 1.0, a: 1.0, tex: &tex, font: &font };
        let (w, hh) = size(&g0, id, m);
        let k = (3.0f32).min(stage.width() * 0.88 / (w + 8.0)).min(128.0 / (hh + 8.0)) * (1.0 + 0.08 * h);
        let o = stage.center() - vec2(w * k / 2.0, hh * k / 2.0 + 3.0 * h);
        clip.rect_filled(Rect::from_min_size(o + vec2(0.0, 10.0), vec2(w * k, hh * k)).expand(4.0), CornerRadius::same(6), Color32::from_black_alpha(40));
        draw_module(&G { o, k, ..g0 }, id, m);
        if app.winter { snow_cap(p, stage); }
        // meta
        let (name, desc) = layout::name(id);
        let y = stage.bottom() + 20.0;
        p.text(pos2(r.left() + 14.0, y), Align2::LEFT_CENTER, name, display(15.0), TEXT);
        p.text(pos2(r.right() - 14.0, y), Align2::RIGHT_CENTER, if is_on { "O N" } else { "O F F" }, FontId::proportional(10.5), if is_on { GOOD } else { DIM });
        let mut job = egui::text::LayoutJob::simple(desc.into(), FontId::proportional(12.5), MUTED, cw - 28.0);
        job.format_default_line_height(18.0);
        let gal = p.layout_job(job);
        p.galley(pos2(r.left() + 14.0, y + 16.0), gal, MUTED);
        if resp.clicked() { clicked = Some(id.to_string()); }
        if resp.hovered() { ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand); }
        })(ui); (r, out) }));
    }
    st.tex = tex;
    st.font = font;
    let rows = ORDER.len().div_ceil(cols) as f32;
    ui.allocate_rect(Rect::from_min_size(top, vec2(avail, rows * (ch + 12.0) - 12.0)), Sense::hover());
    if let Some(id) = clicked {
        st.layout.as_mut().unwrap().get_mut(&id).insert("on".into(), json!(true));
        st.sel = id;
        st.dirty_at = Some(Instant::now());
        st.to_top = true;
    }
}

trait LineHeight { fn format_default_line_height(&mut self, h: f32); }
impl LineHeight for egui::text::LayoutJob { fn format_default_line_height(&mut self, h: f32) { for s in &mut self.sections { s.format.line_height = Some(h); } } }
