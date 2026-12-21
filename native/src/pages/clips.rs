// Clips: Orbit's own instant replay. While Minecraft runs, the last couple of minutes of the game window (and its
// audio, on its own track) are kept on disk; the clip key in game (default =) saves them, and a won fight can clip
// itself. Clicking a clip opens the studio (play, trim, rename, share link). The engine runs from app start, on its
// own threads, whichever page is open.
use crate::App;
use crate::kit::*;
use eframe::egui::{self, Align, Color32, CornerRadius, FontId, Layout, Rect, RichText, Sense, Stroke, StrokeKind, pos2, vec2};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::time::Instant;

pub(crate) mod audio;
pub(crate) mod engine;
pub(crate) mod library;
pub(crate) mod viewer;

/// Called every frame from the app: starts the engine once and keeps the share name current.
pub fn tick(app: &mut App) {
    let _ = engine::engine();
    if let Some(a) = app.account() {
        let n = a["name"].as_str().or(a["profile"]["name"].as_str()).unwrap_or("").to_string();
        let mut p = viewer::PLAYER.lock().unwrap();
        if *p != n { *p = n; }
    }
}

#[derive(Default)]
struct St { list: Vec<Value>, version: u64, loaded: Option<Instant>, thumbs: HashMap<String, Option<egui::TextureHandle>>, cfg: Option<Value> }

const KEYS: [(&str, i64); 6] = [("=", 61), ("F6", 295), ("F10", 299), ("Insert", 260), ("Home", 268), ("`", 96)];
const LENGTHS: [i64; 2] = [30, 60];
const HEIGHTS: [(&str, i64); 4] = [("720p", 720), ("1080p", 1080), ("1440p", 1440), ("Native", 0)];
const RATES: [(&str, i64); 3] = [("Light", 15), ("Sharp", 30), ("Crisp", 50)];

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, _t: f32) {
    ui.ctx().request_repaint_after(std::time::Duration::from_millis(500));
    let status = engine::status();
    let winter = app.winter;
    let st = app.state::<St>();
    if st.cfg.is_none() { st.cfg = Some(engine::load_cfg()); }
    if st.loaded.is_none_or(|t| t.elapsed().as_secs() >= 4) || st.version != status.version {
        let cfg = st.cfg.clone().unwrap();
        st.list = library::load(&engine::root(), &engine::clips_dir(&cfg));
        st.version = status.version;
        st.loaded = Some(Instant::now());
    }
    ui.scope_builder(egui::UiBuilder::new().max_rect(center_col(content, 1180.0).shrink2(vec2(12.0, 0.0))), |ui| {
        smooth_scroll(ui, "clips", None, |ui| {
            ui.spacing_mut().item_spacing.y = 0.0;
            reveal(ui, "cl-head", |ui| ui.horizontal(|ui| {
                ui.vertical(|ui| {
                    rise_title(ui, "Clips", display(H2), TEXT);
                    let key = KEYS.iter().find(|k| Some(k.1) == app.state::<St>().cfg.as_ref().and_then(|c| c["key"].as_i64())).map(|k| k.0).unwrap_or("=");
                    ui.label(RichText::new(format!("Press {key} in game to save the last moments. Only Minecraft's window is recorded, never your desktop.")).color(MUTED));
                });
                ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                    if ghost_button(ui, "  Clip now  ").clicked() { engine::clip_now(); }
                    ui.add_space(6.0);
                    pill(ui, &status);
                });
            }));
            ui.add_space(10.0);
            if let Some((msg, at, ok)) = &status.last {
                if at.elapsed().as_secs() < 12 {
                    ui.horizontal(|ui| {
                        let (r, _) = ui.allocate_exact_size(vec2(8.0, 8.0), Sense::hover());
                        ui.painter().circle_filled(r.center(), 4.0, if *ok { GOOD } else { WARN });
                        ui.label(RichText::new(msg).color(TEXT));
                    });
                    ui.add_space(10.0);
                }
            }
            if status.saving > 0 { ui.label(RichText::new(format!("Saving {} clip{}…", status.saving, if status.saving > 1 { "s" } else { "" })).color(MUTED)); ui.add_space(8.0); }
            grid(app, ui);
            ui.add_space(26.0);
            settings(app, ui, winter);
            ui.add_space(PAD_BOTTOM);
        });
    });
}

fn pill(ui: &mut egui::Ui, s: &engine::Status) {
    let (dot, text) = match s.state.as_str() {
        "recording" => (GOOD, format!("Recording  ·  {} buffered  ·  {}", mmss(s.buffered), s.detail)),
        "starting" => (WARN, format!("Starting  ·  {}", s.detail)),
        "error" => (WARN, s.detail.clone()),
        "off" => (DIM, "Off".to_string()),
        _ => (DIM, "Waiting for Minecraft".to_string()),
    };
    egui::Frame::new().fill(Color32::from_white_alpha(8)).stroke(Stroke::new(1.0, Color32::from_white_alpha(22))).corner_radius(CornerRadius::same(99)).inner_margin(egui::Margin::symmetric(12, 7)).show(ui, |ui| {
        let g = ui.painter().layout_no_wrap(text, FontId::proportional(12.5), TEXT);
        let (r, _) = ui.allocate_exact_size(g.size() + vec2(16.0, 0.0), Sense::hover());
        let t = ui.ctx().input(|i| i.time) as f32;
        let a = if s.state == "recording" { 0.55 + 0.45 * (t * 3.0).sin().abs() } else { 1.0 };
        ui.painter().circle_filled(pos2(r.left() + 4.0, r.center().y), 4.0, dot.gamma_multiply(a));
        ui.painter().galley(pos2(r.left() + 16.0, r.top()), g, TEXT);
    });
}

fn mmss(s: f64) -> String { let s = s.max(0.0) as i64; format!("{}:{:02}", s / 60, s % 60) }
fn size(n: u64) -> String { if n >= 1_000_000_000 { format!("{:.2} GB", n as f64 / 1e9) } else { format!("{} MB", n / 1_000_000) } }

fn grid(app: &mut App, ui: &mut egui::Ui) {
    let st = app.state::<St>();
    if st.list.is_empty() {
        glass(ui, false, |ui| empty_state(ui, "No clips yet", "Play Minecraft from Orbit and press the clip key. Won fights clip themselves."));
        return;
    }
    let w = ui.available_width();
    let cols = ((w + 14.0) / 290.0).floor().max(1.0) as usize;
    let cw = (w - 14.0 * (cols as f32 - 1.0)) / cols as f32;
    let th = cw * 9.0 / 16.0;
    let list = st.list.clone();
    let mut loads = 0;
    for chunk in list.chunks(cols) {
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing.x = 14.0;
            for c in chunk {
                let id = c["id"].as_str().unwrap_or("").to_string();
                let (r, resp) = ui.allocate_exact_size(vec2(cw, th + 64.0), Sense::click());
                if !ui.is_rect_visible(r) { continue; }
                let st = app.state::<St>();
                if !st.thumbs.contains_key(&id) && loads < 3 {
                    loads += 1;
                    let tex = c["thumb"].as_str().and_then(|p| std::fs::read(p).ok()).and_then(|b| image::load_from_memory(&b).ok()).map(|img| {
                        let rgba = img.to_rgba8();
                        ui.ctx().load_texture(format!("clip-{id}"), egui::ColorImage::from_rgba_unmultiplied([rgba.width() as usize, rgba.height() as usize], &rgba), Default::default())
                    });
                    st.thumbs.insert(id.clone(), tex);
                }
                let hov = ui.ctx().animate_bool_with_time(resp.id, resp.hovered(), 0.14);
                let p = ui.painter();
                let tr = Rect::from_min_size(r.min, vec2(cw, th)).translate(vec2(0.0, -3.0 * hov));
                p.rect_filled(tr.expand(1.0), CornerRadius::same(14), Color32::from_white_alpha((10.0 + 30.0 * hov) as u8));
                match st.thumbs.get(&id).and_then(|t| t.as_ref()) {
                    Some(t) => { p.add(egui::Shape::image(t.id(), tr, Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)), Color32::WHITE)); }
                    None => { p.rect_filled(tr, CornerRadius::same(13), Color32::from_rgb(20, 22, 27)); }
                }
                // rounded corners over the image
                p.rect_stroke(tr, CornerRadius::same(13), Stroke::new(3.0, Color32::from_rgb(11, 12, 15)), StrokeKind::Outside);
                p.rect_stroke(tr, CornerRadius::same(13), Stroke::new(1.0, Color32::from_white_alpha((20.0 + 60.0 * hov) as u8)), StrokeKind::Inside);
                // duration badge, tag, star, link
                let dur = mmss(c["dur"].as_f64().unwrap_or(0.0));
                let g = p.layout_no_wrap(dur, FontId::proportional(12.0), TEXT);
                let br = Rect::from_min_size(pos2(tr.right() - g.size().x - 18.0, tr.bottom() - g.size().y - 14.0), g.size() + vec2(10.0, 4.0));
                p.rect_filled(br, CornerRadius::same(6), Color32::from_black_alpha(170));
                p.galley(br.min + vec2(5.0, 2.0), g, TEXT);
                let mut x = tr.left() + 10.0;
                let tagtxt = c["tag"].as_str().unwrap_or("").to_uppercase();
                for (txt, col) in [(tagtxt.as_str(), GOOD), (if c["fav"].as_bool() == Some(true) { "★" } else { "" }, GOLD), (if c["share"].is_object() { "SHARED" } else { "" }, SKY)] {
                    if txt.is_empty() { continue; }
                    let g = p.layout_no_wrap(txt.to_string(), FontId::proportional(10.5), col);
                    let rr = Rect::from_min_size(pos2(x, tr.top() + 10.0), g.size() + vec2(12.0, 5.0));
                    p.rect_filled(rr, CornerRadius::same(6), Color32::from_black_alpha(160));
                    p.galley(rr.min + vec2(6.0, 2.5), g, col);
                    x = rr.right() + 6.0;
                }
                if hov > 0.01 {
                    p.circle_filled(tr.center(), 24.0, Color32::from_black_alpha((150.0 * hov) as u8));
                    let c0 = tr.center();
                    p.add(egui::Shape::convex_polygon(vec![c0 + vec2(-6.0, -10.0), c0 + vec2(-6.0, 10.0), c0 + vec2(11.0, 0.0)], Color32::from_white_alpha((240.0 * hov) as u8), Stroke::NONE));
                }
                let title = c["title"].as_str().unwrap_or("");
                let tg = p.layout(title.to_string(), FontId::proportional(14.0), TEXT, cw - 8.0);
                let tg = if tg.rows.len() > 1 { p.layout_no_wrap(format!("{}…", title.chars().take(((cw / 8.0) as usize).max(10)).collect::<String>()), FontId::proportional(14.0), TEXT) } else { tg };
                p.galley(pos2(r.left() + 2.0, tr.bottom() + 12.0), tg, TEXT);
                let sub = format!("{}  ·  {}", crate::pages::stats_day(c["created"].as_i64().unwrap_or(0)), size(c["size"].as_u64().unwrap_or(0)));
                p.text(pos2(r.left() + 2.0, tr.bottom() + 36.0), egui::Align2::LEFT_TOP, sub, FontId::proportional(12.0), MUTED);
                if resp.clicked() { viewer::open(&id); }
                resp.on_hover_text("Open in the clip studio: play, trim, share");
            }
        });
        ui.add_space(14.0);
    }
}

fn settings(app: &mut App, ui: &mut egui::Ui, winter: bool) {
    let st = app.state::<St>();
    let mut cfg = st.cfg.clone().unwrap_or_else(engine::load_cfg);
    let before = cfg.clone();
    tools_section(ui, "Recording");
    ui.add_space(8.0);
    glass(ui, winter, |ui| {
        ui.spacing_mut().item_spacing.y = 12.0;
        let mut on = cfg["enabled"].as_bool().unwrap_or(true);
        if tools_switch_row(ui, &mut on, "Record while Minecraft is open", "Keeps the newest 2 minutes on disk and deletes the rest. GPU encoding: no FPS cost you'd notice.") { cfg["enabled"] = json!(on); }
        let mut auto = cfg["autoWin"].as_bool().unwrap_or(true);
        if tools_switch_row(ui, &mut auto, "Clip won fights by themselves", "When Orbit sees you win a fight, it saves the last 20 seconds plus 3 after, tagged WIN.") { cfg["autoWin"] = json!(auto); }
        seg_row(ui, "Clip key", "Pressed in game (not while typing in chat).", &KEYS.iter().map(|k| k.0).collect::<Vec<_>>(), &mut cfg, "key", &KEYS.iter().map(|k| k.1).collect::<Vec<_>>());
        seg_row(ui, "Clip length", "How far back one press goes.", &["30 s", "1 min"], &mut cfg, "seconds", &LENGTHS);
        seg_row(ui, "Resolution", "Bigger windows are scaled down to this.", &HEIGHTS.iter().map(|h| h.0).collect::<Vec<_>>(), &mut cfg, "height", &HEIGHTS.iter().map(|h| h.1).collect::<Vec<_>>());
        seg_row(ui, "Frame rate", "", &["30", "60", "120"], &mut cfg, "fps", &[30, 60, 120]);
        seg_row(ui, "Quality", "Light 15 Mbps, Sharp 30, Crisp 50 (HEVC).", &RATES.iter().map(|r| r.0).collect::<Vec<_>>(), &mut cfg, "mbps", &RATES.iter().map(|r| r.1).collect::<Vec<_>>());
    });
    ui.add_space(14.0);
    tools_section(ui, "Audio tracks");
    ui.add_space(8.0);
    glass(ui, winter, |ui| {
        ui.spacing_mut().item_spacing.y = 12.0;
        for (k, title, hint) in [("gameAudio", "Minecraft", "Only the game's own sound."), ("otherAudio", "Other apps", "Discord calls, music: on a separate track, so the studio and edits can drop it."), ("mic", "Microphone", "Your default mic, its own track.")] {
            let mut on = cfg[k].as_bool().unwrap_or(false);
            if tools_switch_row(ui, &mut on, title, hint) { cfg[k] = json!(on); }
        }
        ui.label(RichText::new("Every clip also gets a Mix track (all of them together), the one players hear.").size(12.5).color(MUTED));
    });
    ui.add_space(14.0);
    tools_section(ui, "Where clips go");
    ui.add_space(8.0);
    glass(ui, winter, |ui| {
        ui.horizontal(|ui| {
            ui.label(RichText::new(cfg["dir"].as_str().unwrap_or("")).monospace().size(12.5).color(TEXT));
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                if ghost_button(ui, "Open folder").clicked() { let d = engine::clips_dir(&cfg); let _ = std::fs::create_dir_all(&d); let _ = std::process::Command::new("explorer").arg(d).spawn(); }
            });
        });
        let total: u64 = app.state::<St>().list.iter().map(|c| c["size"].as_u64().unwrap_or(0)).sum();
        ui.label(RichText::new(format!("{} clips, {}", app.state::<St>().list.len(), size(total))).size(12.5).color(MUTED));
    });
    if cfg != before {
        engine::save_cfg(&cfg);
        // these change what ffmpeg captures: restart the buffer (segments already on disk stay clip-able)
        let restart = ["enabled", "height", "fps", "mbps", "gameAudio", "otherAudio", "mic"].iter().any(|k| cfg[*k] != before[*k]);
        if restart { engine::reload(); }
        app.state::<St>().cfg = Some(cfg);
    }
}

fn seg_row(ui: &mut egui::Ui, title: &str, hint: &str, items: &[&str], cfg: &mut Value, key: &str, vals: &[i64]) {
    row(ui, title, hint, |ui| {
        let cur = cfg[key].as_i64().unwrap_or(vals[0]);
        // right-to-left layout: hand it reversed so it reads left to right
        let (items, vals): (Vec<&str>, Vec<i64>) = (items.iter().rev().copied().collect(), vals.iter().rev().copied().collect());
        let mut sel = vals.iter().position(|v| *v == cur).unwrap_or(0);
        if tools_seg_right(ui, &items, &mut sel) { cfg[key] = json!(vals[sel]); }
    });
}
