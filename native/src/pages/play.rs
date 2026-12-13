// Play: the home (Orbit players, ranked/session/playtime cards, the 3D player, Join list and PLAY), then one
// move right to Explore: a section rail (Performance, Your setup, Menu backgrounds, Your servers, Popular on
// Modrinth) over eased scrolling. Wheel down / Right arrow goes to Explore, wheel up at its top / Left comes back.
#![allow(unused_imports)]
use crate::kit::*;
use crate::{App, State, launch, mods, servers, skin, sys, auth, Page};
use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontId, Layout, Margin, Pos2, Rect, RichText, Sense, Stroke, pos2, vec2};
use serde_json::{Value, json};
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex};

mod explore;
pub(crate) mod prelaunch;
pub(crate) mod modrinth;
pub(crate) mod panoramas;
pub(crate) mod players;
mod fling;

/// main's launch calls this before starting Minecraft (see PATCHES.md).
pub(crate) use panoramas::prepare_menu_background;

type Shared<T> = Arc<Mutex<T>>;

#[derive(Default)]
pub(super) struct PlayState {
    started: bool,
    idx: usize,          // 0 home, 1 explore
    slide: f32,          // eased 0..1
    lock_until: f64,     // ignore wheel moves right after a move
    jump: Option<usize>, // scroll Explore to this section
    spy: usize,
    tops: Vec<f32>,      // section tops in Explore's content space (last frame)
    revealed: Vec<Option<f64>>,
    players: Shared<Option<Vec<players::Player>>>,
    trend: Shared<Option<Result<Vec<modrinth::Proj>, String>>>,
    mr_busy: Shared<HashSet<String>>,
    mr_done: Shared<HashSet<String>>,
    bg_busy: Shared<HashSet<String>>,
    bg_done: Shared<Vec<(String, bool, Result<(), String>)>>, // id, "show now"?, result
    pings: Shared<HashMap<String, (Option<i64>, Option<u32>)>>, // ip -> (players, ms)
    ram_drag: Option<i64>,
    world: String,
    world_rx: Shared<Option<(String, Vec<egui::ColorImage>)>>,
    pet: Option<(String, Option<egui::TextureHandle>)>, // (variant|seat|skin key, texture) of the worn shoulder pet
    lunar: Shared<bool>,                                 // Lunar Client.exe is running (polled every 5 s)
    cape: Option<(String, Vec<egui::TextureHandle>, Vec<egui::TextureHandle>)>, // (key, frames, glow) of the worn Orbit cape
    cape_rx: Shared<Option<(String, Vec<image::RgbaImage>, Vec<image::RgbaImage>)>>,
}

pub(super) const SECTIONS: [&str; 5] = ["Performance", "Your setup", "Menu backgrounds", "Your servers", "Popular on Modrinth"];

/// The launcher's own backdrop shows the chosen menu background (web OrbitScene.panorama), once it's downloaded.
pub(crate) fn apply_world(app: &mut App, ctx: &egui::Context) {
    let cur = app.settings["bgCurrent"].as_str().unwrap_or("").to_string();
    let paths = app.paths.clone();
    let got = app.state::<PlayState>().world_rx.lock().unwrap().take();
    if let Some((id, imgs)) = got {
        if id == cur && imgs.len() == 4 { app.set_panos(ctx, imgs, "world"); }
        return;
    }
    let st = app.state::<PlayState>();
    if cur.is_empty() || st.world == cur || !panoramas::installed(&paths, &cur) { return; }
    st.world = cur.clone();
    let (rx, ctx) = (st.world_rx.clone(), ctx.clone());
    std::thread::spawn(move || {
        let Some(faces) = panoramas::side_faces(&paths, &cur) else { return };
        let imgs = faces.into_iter().map(|f| { let f = image::imageops::resize(&f, 1024, 1024, image::imageops::FilterType::Triangle); egui::ColorImage::from_rgba_unmultiplied([1024, 1024], f.as_raw()) }).collect();
        *rx.lock().unwrap() = Some((cur, imgs));
        ctx.request_repaint();
    });
}

fn start(app: &mut App, ctx: &egui::Context) {
    let paths = app.paths.clone();
    let game = app.settings["gameVersion"].as_str().unwrap_or("1.21.11").to_string();
    let ips: Vec<String> = app.servers.iter().map(|s| s.ip.clone()).take(30).collect();
    let st = app.state::<PlayState>();
    st.started = true;
    let (pl, c) = (st.players.clone(), ctx.clone());
    std::thread::spawn(move || { *pl.lock().unwrap() = Some(players::board().unwrap_or_default()); c.request_repaint(); });
    let (tr, c) = (st.trend.clone(), ctx.clone());
    std::thread::spawn(move || { *tr.lock().unwrap() = Some(modrinth::trending(&paths, &game)); c.request_repaint(); });
    for ip in ips { ping_one(st.pings.clone(), ip, ctx.clone()); }
    watch_lunar(st.lunar.clone(), ctx.clone());
    // test hook: ORBIT_PLAYVIEW=explore[:<section 0-4>]
    if let Ok(v) = std::env::var("ORBIT_PLAYVIEW") { if let Some(rest) = v.strip_prefix("explore") { go_to(app, ctx, 1, rest.trim_start_matches(':').parse().ok()); } }
}

/// Players online (Server List Ping) + latency (one TCP connect).
fn ping_one(pings: Shared<HashMap<String, (Option<i64>, Option<u32>)>>, ip: String, ctx: egui::Context) {
    std::thread::spawn(move || {
        use std::net::ToSocketAddrs;
        let (host, port) = match ip.rsplit_once(':') { Some((h, p)) if p.parse::<u16>().is_ok() => (h.to_string(), p.parse().unwrap()), _ => (ip.clone(), 25565u16) };
        let ms = (host.as_str(), port).to_socket_addrs().ok().and_then(|mut a| a.next()).and_then(|a| {
            let t = std::time::Instant::now();
            std::net::TcpStream::connect_timeout(&a, std::time::Duration::from_secs(3)).ok().map(|_| t.elapsed().as_millis() as u32)
        });
        let n = if ms.is_some() { servers::ping(&ip) } else { None };
        pings.lock().unwrap().insert(ip, (n, ms));
        ctx.request_repaint();
    });
}

fn go_to(app: &mut App, ctx: &egui::Context, idx: usize, section: Option<usize>) {
    let now = ctx.input(|i| i.time);
    let lock = if app.motion() { 0.8 } else { 0.15 };
    let st = app.state::<PlayState>();
    st.idx = idx;
    st.lock_until = now + lock;
    let st = app.state::<PlayState>();
    if section.is_some() { st.jump = section; }
    if idx == 1 && st.revealed.is_empty() { st.revealed = vec![None; SECTIONS.len()]; }
}

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32) {
    let ctx = ui.ctx().clone();
    test_park(&ctx);
    if !app.state::<PlayState>().started { start(app, &ctx); }
    apply_world(app, &ctx);
    let now = ctx.input(|i| i.time);
    let typing = ctx.memory(|m| m.focused().is_some());
    // keys + wheel on the home
    let (idx, lock) = { let st = app.state::<PlayState>(); (st.idx, st.lock_until) };
    if !typing {
        if idx == 0 && ctx.input(|i| i.key_pressed(egui::Key::ArrowRight)) { go_to(app, &ctx, 1, None); }
        if idx == 1 && ctx.input(|i| i.key_pressed(egui::Key::ArrowLeft) || i.key_pressed(egui::Key::Escape)) { go_to(app, &ctx, 0, None); }
    }
    let wheel = if ui.rect_contains_pointer(content) { wheel_delta(&ctx) } else { 0.0 };
    if idx == 0 && wheel < -4.0 && now > lock { go_to(app, &ctx, 1, None); }
    // the move: the home slides off left, Explore comes in from the right
    let motion = app.motion();
    let st = app.state::<PlayState>();
    let target = st.idx as f32;
    let dt = ctx.input(|i| i.stable_dt).min(0.05);
    st.slide = if motion { st.slide + (target - st.slide) * (1.0 - 0.9_f32.powf(dt * 60.0)) } else { target };
    if (st.slide - target).abs() < 0.001 { st.slide = target; } else { ctx.request_repaint(); }
    let slide = st.slide;
    let shift = content.width() + 80.0;
    if slide < 0.999 {
        let r = content.translate(vec2(-slide * shift, 0.0));
        hero(app, ui, r, t, slide < 0.5);
    }
    if slide > 0.001 {
        // the world softens behind Explore so its text reads
        let veil = Rect::from_min_max(pos2(content.left() - 40.0, content.top() - 14.0), pos2(content.right() + 40.0, content.bottom() + 40.0));
        ui.painter().rect_filled(veil, CornerRadius::ZERO, Color32::from_black_alpha((150.0 * slide) as u8));
        let r = content.translate(vec2((1.0 - slide) * shift, 0.0));
        explore::ui(app, ui, r, slide > 0.5 && now > lock);
    }
}

/// Bottom pill: Home / Explore.
fn rail_pill(app: &mut App, ui: &mut egui::Ui, center: Pos2) {
    let ctx = ui.ctx().clone();
    let r = Rect::from_center_size(center, vec2(170.0, 44.0));
    ui.painter().rect_filled(r, CornerRadius::same(22), Color32::from_rgba_unmultiplied(10, 10, 14, 185));
    ui.painter().rect_stroke(r, CornerRadius::same(22), Stroke::new(1.0, Color32::from_white_alpha(18)), egui::StrokeKind::Inside);
    let home = Rect::from_min_size(r.min + vec2(4.0, 4.0), vec2(70.0, 36.0));
    let exp = Rect::from_min_max(pos2(home.right() + 4.0, home.top()), r.max - vec2(4.0, 4.0));
    ui.painter().rect_filled(home, CornerRadius::same(18), Color32::from_white_alpha(60));
    ui.painter().text(home.center(), Align2::CENTER_CENTER, "Home", FontId::proportional(13.0), TEXT);
    let resp = ui.interact(exp, ui.scope_id().with("explore-pill"), Sense::click());
    let col = if resp.hovered() { TEXT } else { MUTED };
    ui.painter().text(exp.center() - vec2(8.0, 0.0), Align2::CENTER_CENTER, "Explore", FontId::proportional(13.0), col);
    arrow(ui.painter(), pos2(exp.center().x + 30.0, exp.center().y), 9.0, true, col);
    if resp.clicked() { go_to(app, &ctx, 1, None); }
}

fn ago(at: i64) -> String {
    let s = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0) - at;
    if at == 0 { String::new() } else if s < 60 { "now".into() } else if s < 3600 { format!("{}m", s / 60) } else { format!("{}h", s / 3600) }
}

fn hero(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32, active: bool) {
    let ctx = ui.ctx().clone();
    let col_w = 300.0_f32.min(content.width() * 0.28);
    let left = Rect::from_min_size(content.min, vec2(col_w, content.height()));
    let right = Rect::from_min_max(pos2(content.right() - col_w, content.top()), content.max);
    let mid = Rect::from_min_max(pos2(left.right() + 20.0, content.top()), pos2(right.left() - 20.0, content.bottom()));
    let winter = app.winter;
    let mut goto: Option<Page> = None;
    let mut all_servers = false;
    let me = app.shared.lock().unwrap().account.as_ref().and_then(|a| a["profile"]["name"].as_str().map(str::to_lowercase)).unwrap_or_default();
    let board = app.state::<PlayState>().players.lock().unwrap().clone().unwrap_or_default();
    let others: Vec<players::Player> = board.iter().filter(|p| p.name.to_lowercase() != me).take(3).cloned().collect();
    let model = Rect::from_center_size(pos2(mid.center().x, mid.top() + mid.height() * 0.5), vec2(mid.width(), (mid.height() * 0.74).min(500.0)));
    // party members stand beside you, behind the side cards (web party.js lineup)
    super::party::lineup(app, ui, model, mid, t);

    // ---- left: Orbit players, ranked, last session, playtime
    ui.scope_builder(egui::UiBuilder::new().max_rect(left), |ui| {
        ui.spacing_mut().item_spacing.y = 14.0;
        if !others.is_empty() {
            glass(ui, winter, |ui| {
                ui.spacing_mut().item_spacing.y = 8.0;
                ui.horizontal(|ui| { label_small(ui, "ORBIT PLAYERS"); ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.label(RichText::new(format!("{} SEEN TODAY", board.len())).size(11.0).color(MUTED))); });
                for p in &others {
                    let (r, _) = ui.allocate_exact_size(vec2(ui.available_width(), 28.0), Sense::hover());
                    let face = Rect::from_min_size(pos2(r.left(), r.center().y - 11.0), vec2(22.0, 22.0));
                    let data = app.paths.data.clone();
                    let url = format!("https://mc-heads.net/avatar/{}/32", if p.uuid.is_empty() { &p.name } else { &p.uuid });
                    ui.painter().rect_filled(face, CornerRadius::same(4), Color32::from_white_alpha(16));
                    if let Some(tex) = app.state::<super::games::img::Images>().get(&ctx, &data, &url, 64) {
                        ui.painter().image(tex.id(), face, Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)), Color32::WHITE);
                    }
                    ui.painter().text(pos2(face.right() + 12.0, r.center().y), Align2::LEFT_CENTER, &p.name, FontId::proportional(13.5), TEXT);
                    let a = ago(p.at);
                    ui.painter().text(pos2(r.right(), r.center().y), Align2::RIGHT_CENTER, &a, FontId::proportional(11.0), DIM);
                    let tr = players::tier(p.sr);
                    if !tr.is_empty() {
                        let tag = Rect::from_center_size(pos2(r.right() - 48.0, r.center().y), vec2(32.0, 17.0));
                        ui.painter().rect_stroke(tag, CornerRadius::same(4), Stroke::new(1.0, Color32::from_white_alpha(110)), egui::StrokeKind::Inside);
                        ui.painter().text(tag.center(), Align2::CENTER_CENTER, tr, FontId::proportional(10.0), TEXT);
                    }
                }
            });
        }
        if let Some(sr) = app.ranked["sr"].as_i64() {
            glass(ui, winter, |ui| {
                let tiers = ["LT5", "HT5", "LT4", "HT4", "LT3", "HT3", "LT2", "HT2", "LT1", "HT1"];
                let idx = if sr < 1000 { -1 } else { ((sr - 1000) / 100).min(9) };
                let tier = if idx < 0 { "-".to_string() } else { tiers[idx as usize].to_string() };
                ui.horizontal(|ui| {
                    let (r, _) = ui.allocate_exact_size(vec2(44.0, 44.0), Sense::hover());
                    ui.painter().rect_stroke(r, CornerRadius::same(10), Stroke::new(1.0, Color32::from_white_alpha(60)), egui::StrokeKind::Inside);
                    ui.painter().text(r.center(), Align2::CENTER_CENTER, &tier, display(14.0), TEXT);
                    ui.vertical(|ui| {
                        ui.spacing_mut().item_spacing.y = 0.0;
                        ui.horizontal(|ui| { ui.label(RichText::new(sr.to_string()).font(display(28.0))); ui.label(RichText::new("SR").small().color(MUTED)); });
                        let (w, l) = (app.ranked["wins"].as_i64().unwrap_or(0), app.ranked["losses"].as_i64().unwrap_or(0));
                        ui.label(RichText::new(format!("{w}W · {l}L · {}%", if w + l > 0 { w * 100 / (w + l) } else { 0 })).small().color(MUTED));
                    });
                    ui.with_layout(Layout::right_to_left(Align::Min), |ui| if arrow_link(ui, "Details", true, 12.0).clicked() { goto = Some(Page::Ranked); });
                });
                let into = if sr < 1000 { sr as f32 / 1000.0 } else { ((sr - 1000) % 100) as f32 / 100.0 };
                let (bar, _) = ui.allocate_exact_size(vec2(ui.available_width(), 4.0), Sense::hover());
                ui.painter().rect_filled(bar, CornerRadius::same(2), Color32::from_white_alpha(20));
                ui.painter().rect_filled(Rect::from_min_size(bar.min, vec2(bar.width() * if idx >= 9 { 1.0 } else { into }, 4.0)), CornerRadius::same(2), ACCENT);
                if idx < 9 {
                    let next = if idx < 0 { "LT5" } else { tiers[(idx + 1) as usize] };
                    let need = if sr < 1000 { 1000 - sr } else { 100 - (sr - 1000) % 100 };
                    ui.with_layout(Layout::right_to_left(Align::Min), |ui| ui.label(RichText::new(format!("{need} SR to {next}")).small().color(MUTED)));
                }
            });
        }
        let last = app.settings["history"][0].clone();
        if last.is_object() {
            glass(ui, winter, |ui| {
                let date = last["at"].as_i64().map(|a| super::stats::day_month(a).to_uppercase()).unwrap_or_default();
                ui.horizontal(|ui| { label_small(ui, "LAST SESSION"); ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.label(RichText::new(date).size(11.0).color(MUTED))); });
                ui.columns(3, |c| {
                    for (ui, (v, l)) in c.iter_mut().zip([
                        (format!("{}", last["perMin"].as_f64().unwrap_or(0.0)), "FREEZES / MIN"),
                        (format!("{} ms", last["worstMs"].as_f64().unwrap_or(0.0).round()), "WORST FREEZE"),
                        (format!("{}", last["hitchesPerMin"].as_f64().unwrap_or(0.0)), "HITCHES / MIN"),
                    ]) {
                        ui.label(RichText::new(v).font(display(19.0)));
                        ui.label(RichText::new(l).size(10.0).color(MUTED));
                    }
                });
            });
        }
        let pt = &app.settings["playtime"];
        if pt.is_object() {
            let (y, m, d) = sys::today();
            let today = days_from_civil(y, m, d);
            let day = |z: i64| pt["days"][day_key(z)].as_f64().unwrap_or(0.0);
            let week: Vec<f64> = (0..7).map(|k| day(today - 6 + k)).collect();
            let streak = (0..120).take_while(|k| day(today - k) > 0.0 || *k == 0).filter(|k| day(today - k) > 0.0).count();
            glass(ui, winter, |ui| {
                ui.horizontal(|ui| { label_small(ui, "PLAYTIME"); ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.label(RichText::new(format!("{} SESSIONS", pt["sessions"].as_i64().unwrap_or(0))).size(11.0).color(MUTED))); });
                ui.columns(3, |c| {
                    for (ui, (v, l)) in c.iter_mut().zip([
                        (format!("{}h", (pt["totalMin"].as_f64().unwrap_or(0.0) / 60.0).round()), "ALL TIME"),
                        (format!("{}h", (week.iter().sum::<f64>() / 60.0).round()), "THIS WEEK"),
                        (format!("{streak} day{}", if streak == 1 { "" } else { "s" }), "STREAK"),
                    ]) {
                        ui.label(RichText::new(v).font(display(19.0)));
                        ui.label(RichText::new(l).size(10.0).color(MUTED));
                    }
                });
                let (r, _) = ui.allocate_exact_size(vec2(ui.available_width(), 58.0), Sense::hover());
                let max = week.iter().cloned().fold(30.0, f64::max);
                let bw = r.width() / 7.0;
                let names = ["M", "T", "W", "T", "F", "S", "S"];
                for (k, v) in week.iter().enumerate() {
                    let z = today - 6 + k as i64;
                    let wd = ((z + 3).rem_euclid(7)) as usize; // 1970-01-01 was a Thursday
                    let h = (*v / max) as f32 * 40.0;
                    let x = r.left() + bw * k as f32 + bw * 0.22;
                    let bar = Rect::from_min_max(pos2(x, r.top() + 42.0 - h.max(2.0)), pos2(x + bw * 0.56, r.top() + 42.0));
                    ui.painter().rect_filled(bar, CornerRadius::same(2), if k == 6 { ACCENT } else { Color32::from_white_alpha(60) });
                    ui.painter().text(pos2(bar.center().x, r.bottom() - 6.0), Align2::CENTER_CENTER, names[wd], FontId::proportional(10.0), DIM);
                }
            });
        }
    });

    // ---- middle: the player, turned toward the mouse, with the worn shoulder pet (web home.js dressModel)
    let pet = worn_pet(app, &ctx);
    let cape = worn_cape(app, &ctx);
    if let Some((skin_id, slim, legacy)) = app.skin_tex.as_ref().map(|t| (t.0.id(), t.2, t.3)) {
        let ptr = ctx.input(|i| i.pointer.hover_pos()).unwrap_or(model.center());
        let dx = ((ptr.x - model.center().x) / 420.0).clamp(-1.0, 1.0);
        let dy = ((ptr.y - (model.top() + model.height() * 0.2)) / 420.0).clamp(-1.0, 1.0);
        let a = if app.motion() { t } else { 0.0 };
        let test_yaw = std::env::var("ORBIT_PLAY_YAW").ok().and_then(|v| v.parse::<f32>().ok()).map_or(0.0, f32::to_radians); // test hook: turn the model (see the cape)
        let fl = fling::update(app, ui, model); // grab and throw (fling.rs)
        let pose = skin::Pose { yaw: -0.55 + test_yaw + fl.yaw + dx * 0.35 + (a * 0.5).sin() * 0.04, pitch: 0.1, head_yaw: dx * 0.45, head_pitch: dy * 0.35, swing: (a * 1.3).sin() * 0.07, breathe: (a * 1.8).sin() * 0.12 };
        let s = pose.swing;
        let mut rig = skin::Rig::still(slim);
        (rig.legacy, rig.yaw, rig.pitch, rig.head_yaw, rig.head_pitch, rig.breathe) = (legacy, pose.yaw, pose.pitch, pose.head_yaw, pose.head_pitch, pose.breathe);
        rig.limbs = fl.limbs.unwrap_or([(-s * 0.8, 0.0), (s * 0.8, 0.0), (s, 0.0), (-s, 0.0)]);
        if let Some((tex, duck, head)) = pet {
            rig.pet = Some(skin::PetDraw { tex, duck, head, lift: 0.3 + 0.3 * (a * std::f32::consts::TAU / 2.6).sin(), rot: [0.0; 3], paw: 0.0 });
        }
        if let Some((frames, glow)) = &cape {
            // the Skins page's idle wave: a 2.4 s ripple down 16 strips, frames every 85 ms, the glow breathing
            let tau = std::f32::consts::TAU;
            let mut w = [0f32; 16];
            for (i, x) in w.iter_mut().enumerate() {
                let s = (tau * (a + i as f32 * 0.13) / 2.4).sin();
                *x = if i == 0 { 2.0 + 2.0 * s } else { 1.0 + 2.5 * s }.to_radians() * 0.55;
            }
            let f = if app.motion() { ((t / 0.085) as usize) % frames.len() } else { 0 };
            rig.cape = Some(skin::CapeDraw { tex: frames[f], glow: (!glow.is_empty()).then(|| (glow[f % glow.len()], 0.75 + 0.25 * (a * tau / 3.0).sin().abs())), angle: 6f32.to_radians(), wave: w });
            if app.motion() && frames.len() > 1 { ctx.request_repaint_after(std::time::Duration::from_millis(85)); }
        }
        let meshes = skin::draw(skin_id, model, &rig);
        fling::paint(app, ui, model, meshes);
        if winter { xmas_tree(ui.painter(), Rect::from_min_size(pos2(model.center().x + 72.0, model.bottom() + 18.0 - 225.0), vec2(150.0, 225.0)), t, app.motion()); }
        let name = app.shared.lock().unwrap().account.as_ref().and_then(|a| a["profile"]["name"].as_str().map(str::to_string))
            .unwrap_or_else(|| if app.settings["offlineName"].as_str().unwrap_or("").is_empty() { "Player".into() } else { app.settings["offlineName"].as_str().unwrap().into() });
        let g = ui.painter().layout_no_wrap(name, FontId::proportional(14.0), TEXT);
        let tag = Rect::from_center_size(pos2(model.center().x, model.top() - 14.0 * fl.tag_scale) + fl.tag, g.size() + vec2(16.0, 8.0));
        ui.painter().rect_filled(tag, CornerRadius::same(4), Color32::from_black_alpha(120));
        ui.painter().galley(tag.center() - g.size() / 2.0, g, TEXT);
    }
    rail_pill(app, ui, pos2(mid.center().x, content.bottom() - 24.0));
    lunar_banner(app, ui, content);

    // ---- right: join + play
    ui.scope_builder(egui::UiBuilder::new().max_rect(right), |ui| {
        ui.with_layout(Layout::bottom_up(Align::Min), |ui| {
            glass(ui, winter, |ui| {
                ui.with_layout(Layout::top_down(Align::Min), |ui| {
                    ui.horizontal(|ui| {
                        label_small(ui, "JOIN");
                        ui.with_layout(Layout::right_to_left(Align::Center), |ui| if small_button(ui, "All servers", false, true).clicked() { all_servers = true; });
                    });
                    let pings = app.shared.lock().unwrap().pings.clone();
                    let sel_main = app.server.is_empty();
                    if join_row(ui, None, "Main menu", "Pick a world or server in game", None, sel_main, true) { app.server.clear(); }
                    let rows = ((ui.available_height() - 150.0) / 40.0).max(0.0) as usize;
                    for s in app.servers.iter().take(rows.min(7)) {
                        let n = match pings.get(&s.ip) { Some(Some(n)) => Some(format_count(*n)), Some(None) => Some("Offline".into()), None => Some("...".into()) };
                        if join_row(ui, s.icon.as_ref().map(|i| (s.ip.as_str(), i.as_slice())), &s.name, &s.ip, n, app.server == s.ip, false) { app.server = s.ip.clone(); }
                    }
                    ui.add_space(6.0);
                    play_button(app, ui, t);
                    ui.horizontal(|ui| {
                        switch(ui, &mut app.offline); ui.label(RichText::new("Offline").small().color(MUTED));
                        ui.add_space(10.0);
                        switch(ui, &mut app.bot); ui.label(RichText::new("AI bot (F8)").small().color(MUTED));
                    });
                    if let State::Failed(e) = app.shared.lock().unwrap().state.clone() { ui.label(RichText::new(e).small().color(WARN)); }
                });
            });
        });
    });
    if active && ctx.input(|i| i.key_pressed(egui::Key::Enter)) && ctx.memory(|m| m.focused().is_none()) { prelaunch::press(app, &ctx); }
    if let Some(p) = goto { app.go(p, &ctx); }
    if all_servers { go_to(app, &ctx, 1, Some(3)); }
}

fn play_button(app: &mut App, ui: &mut egui::Ui, t: f32) {
    let ctx = ui.ctx().clone();
    let state = app.shared.lock().unwrap().state.clone();
    let n = app.games_running();
    let another = state == State::Running && app.can_play(); // more than one game allowed: Play starts the next one
    let busy = matches!(state, State::Busy(_) | State::Running) && !another;
    let (rect, resp) = ui.allocate_exact_size(vec2(ui.available_width(), 58.0), if busy { Sense::hover() } else { Sense::click() });
    let h = ctx.animate_bool_with_time(resp.id, resp.hovered() && !busy, 0.12);
    let p = ui.painter();
    if h > 0.0 { p.rect_filled(rect.expand(4.0 * h), CornerRadius::same(16), Color32::from_white_alpha((22.0 * h) as u8)); }
    p.rect_filled(rect, CornerRadius::same(13), if busy { GLASS_HI } else { ACCENT });
    let dark = Color32::from_rgb(12, 13, 16);
    if !busy && app.winter {
        let clip = p.with_clip_rect(Rect::from_min_max(pos2(rect.right() - rect.width() * 0.45, rect.top()), rect.max).shrink(1.0));
        for k in 0..14 {
            let x = rect.right() - rect.width() * 0.45 + k as f32 * 12.0 - 30.0;
            clip.add(egui::Shape::convex_polygon(vec![pos2(x, rect.bottom()), pos2(x + 6.0, rect.bottom()), pos2(x + 34.0, rect.top()), pos2(x + 28.0, rect.top())], Color32::from_rgba_unmultiplied(170, 180, 196, 70), Stroke::NONE));
        }
    }
    let fg = if busy { TEXT } else { dark };
    let (title, sub) = match &state {
        State::Busy(s) => (s.clone(), "Please wait".to_string()),
        State::Running if another => ("PLAY ANOTHER".into(), format!("{n} game{} running · {}", if n == 1 { "" } else { "s" }, if app.offline { "Offline".to_string() } else { app.account().and_then(|a| a["profile"]["name"].as_str().map(str::to_string)).unwrap_or("Microsoft".into()) })),
        State::Running => ("PLAYING".into(), if n > 1 { format!("{n} games running") } else { "Minecraft is open".into() }),
        _ => ("PLAY".into(), format!("{} · {}{}", if app.offline { "Offline" } else { "Microsoft" }, if app.renderer() == "vulkan" { "Vulkan" } else { "OpenGL" },
            if app.server.is_empty() { String::new() } else { format!(" · {}", app.server) })),
    };
    let tri = pos2(rect.left() + 26.0, rect.center().y);
    p.add(egui::Shape::convex_polygon(vec![tri + vec2(-5.0, -7.0), tri + vec2(8.0, 0.0), tri + vec2(-5.0, 7.0)], fg, Stroke::NONE));
    p.text(pos2(rect.left() + 46.0, rect.center().y - 8.0), Align2::LEFT_CENTER, &title, display(if busy { 15.0 } else { 19.0 }), fg);
    p.text(pos2(rect.left() + 46.0, rect.center().y + 12.0), Align2::LEFT_CENTER, &sub, FontId::proportional(11.5), if busy { MUTED } else { Color32::from_rgb(80, 86, 98) });
    if !busy {
        let chip = Rect::from_min_size(pos2(rect.right() - 62.0, rect.center().y - 10.0), vec2(48.0, 20.0));
        p.rect_filled(chip, CornerRadius::same(5), Color32::from_rgba_unmultiplied(12, 13, 16, 30));
        p.text(chip.center(), Align2::CENTER_CENTER, "ENTER", FontId::proportional(10.0), Color32::from_rgb(70, 76, 88));
    } else {
        let w = rect.width() * 0.3;
        let x = rect.left() + (rect.width() - w) * (0.5 + 0.5 * (t * 2.4).sin());
        p.rect_filled(Rect::from_min_size(pos2(x, rect.bottom() - 3.0), vec2(w, 3.0)), CornerRadius::same(2), ACCENT);
    }
    if resp.clicked() { prelaunch::press(app, &ctx); }
}

/// One row of the Join list; true when clicked.
fn join_row(ui: &mut egui::Ui, icon: Option<(&str, &[u8])>, name: &str, sub: &str, right: Option<String>, sel: bool, big: bool) -> bool {
    let (rect, resp) = ui.allocate_exact_size(vec2(ui.available_width(), if big { 52.0 } else { 36.0 }), Sense::click());
    let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered() || sel, 0.1);
    let p = ui.painter();
    p.rect_filled(rect, CornerRadius::same(10), Color32::from_white_alpha((h * if sel { 18.0 } else { 9.0 }) as u8));
    if sel { p.rect_stroke(rect, CornerRadius::same(10), Stroke::new(1.0, Color32::from_white_alpha(46)), egui::StrokeKind::Inside); }
    let ic = Rect::from_min_size(pos2(rect.left() + 8.0, rect.center().y - if big { 15.0 } else { 11.0 }), vec2(if big { 30.0 } else { 22.0 }, if big { 30.0 } else { 22.0 }));
    match icon {
        Some((ip, bytes)) => { egui::Image::from_bytes(format!("bytes://srv/{ip}.png"), bytes.to_vec()).corner_radius(CornerRadius::same(5)).paint_at(ui, ic); }
        None => {
            p.rect_filled(ic, CornerRadius::same(6), Color32::from_white_alpha(16));
            if big {
                let c = ic.center();
                p.add(egui::Shape::convex_polygon(vec![c + vec2(-8.0, -1.0), c + vec2(0.0, -8.0), c + vec2(8.0, -1.0)], TEXT, Stroke::NONE));
                p.rect_filled(Rect::from_min_max(c + vec2(-5.5, -1.0), c + vec2(5.5, 7.0)), CornerRadius::ZERO, TEXT);
                p.rect_filled(Rect::from_min_max(c + vec2(-1.5, 2.0), c + vec2(1.5, 7.0)), CornerRadius::ZERO, Color32::from_rgb(30, 33, 40));
            } else {
                p.text(ic.center(), Align2::CENTER_CENTER, name.chars().next().unwrap_or('?').to_uppercase().to_string(), FontId::proportional(11.0), MUTED);
            }
        }
    }
    let tx = ic.right() + 10.0;
    if big {
        p.text(pos2(tx, rect.center().y - 8.0), Align2::LEFT_CENTER, name, display(16.0), TEXT);
        p.text(pos2(tx, rect.center().y + 11.0), Align2::LEFT_CENTER, sub, FontId::proportional(11.5), MUTED);
    } else {
        p.text(pos2(tx, rect.center().y), Align2::LEFT_CENTER, name, FontId::proportional(13.5), TEXT);
    }
    if let Some(r) = right { p.text(pos2(rect.right() - 10.0, rect.center().y), Align2::RIGHT_CENTER, r, FontId::proportional(12.0), if sel { TEXT } else { MUTED }); }
    resp.clicked()
}

/// Minecraft-style signal bars (4, lit by latency).
pub(super) fn signal(p: &egui::Painter, at: Pos2, ms: Option<u32>) {
    let lit = match ms { None => 0, Some(m) if m < 60 => 4, Some(m) if m < 120 => 3, Some(m) if m < 220 => 2, _ => 1 };
    for k in 0..4 {
        let h = 4.0 + k as f32 * 3.0;
        let r = Rect::from_min_max(pos2(at.x + k as f32 * 4.0, at.y - h), pos2(at.x + k as f32 * 4.0 + 2.5, at.y));
        p.rect_filled(r, CornerRadius::same(1), if k < lit { GOOD } else { Color32::from_white_alpha(40) });
    }
}

/// The worn bunny/chick: settings.pet {on, variant, seat}, only if this account's bunny code verifies (like web Orbit).
fn worn_pet(app: &mut App, ctx: &egui::Context) -> Option<(egui::TextureId, bool, bool)> {
    let p = app.settings["pet"].clone();
    let variant = p["variant"].as_str().unwrap_or("skin").to_string();
    let head = p["seat"] == "head";
    let uuid = app.shared.lock().unwrap().account.as_ref().and_then(|a| a["profile"]["id"].as_str().map(str::to_string));
    let skin_key = if variant == "skin" { app.skin_tex.as_ref().map(|t| t.0.id()).map(|i| format!("{i:?}")).unwrap_or_default() } else { String::new() };
    let key = format!("{}|{variant}|{}|{skin_key}|{}", p["on"], uuid.clone().unwrap_or_default(), app.settings["capeCodes"]["bunny"]);
    let data = app.paths.data.clone();
    let st = app.state::<PlayState>();
    if st.pet.as_ref().map(|x| &x.0) != Some(&key) {
        let on = p["on"] == true && super::skins::capes::pet_unlocked(uuid.as_deref(), &app.settings["capeCodes"]);
        let img = if !on { None } else if variant == "skin" {
            // "My skin" has no file: dressed from your own skin, like the Skins page
            std::fs::read(data.join("native-skin.png")).ok().and_then(|b| super::skins::art::decode(&b).ok()).map(|d| super::skins::art::dress_bunny(&d.img))
        } else {
            image::open(super::skins::capes::assets().join("pets").join(format!("bunny_{variant}.png"))).ok().map(|i| i.to_rgba8())
        };
        let tex = img.map(|i| ctx.load_texture("play-pet", egui::ColorImage::from_rgba_unmultiplied([i.width() as usize, i.height() as usize], i.as_raw()), egui::TextureOptions::NEAREST));
        app.state::<PlayState>().pet = Some((key, tex));
    }
    app.state::<PlayState>().pet.as_ref().and_then(|x| x.1.as_ref()).map(|t| (t.id(), variant == "chick", head))
}

/// The worn Orbit cape (settings.orbitCape), only if this account may wear it (web home.js dressModel): its frames
/// and glow, loaded off the UI thread the first time (and when the cape or account changes).
fn worn_cape(app: &mut App, ctx: &egui::Context) -> Option<(Vec<egui::TextureId>, Vec<egui::TextureId>)> {
    let id = std::env::var("ORBIT_PLAY_CAPE").unwrap_or_else(|_| app.settings["orbitCape"].as_str().unwrap_or("").to_string()); // test hook: try a cape
    let uuid = app.shared.lock().unwrap().account.as_ref().and_then(|a| a["profile"]["id"].as_str().map(str::to_string));
    let key = format!("{id}|{}|{}", uuid.clone().unwrap_or_default(), app.settings["capeCodes"][&id]);
    let codes = app.settings["capeCodes"].clone();
    let st = app.state::<PlayState>();
    if let Some((k, frames, glow)) = st.cape_rx.lock().unwrap().take() {
        let n = |v: Vec<image::RgbaImage>, g: &str| v.into_iter().enumerate().map(|(i, f)| ctx.load_texture(format!("play-cape-{g}{i}"), egui::ColorImage::from_rgba_unmultiplied([f.width() as usize, f.height() as usize], f.as_raw()), if f.width() <= 64 { egui::TextureOptions::NEAREST } else { egui::TextureOptions::LINEAR })).collect::<Vec<_>>();
        if st.cape.as_ref().is_some_and(|c| c.0 == k) { st.cape = Some((k, n(frames, "f"), n(glow, "g"))); }
    }
    if st.cape.as_ref().map(|c| &c.0) != Some(&key) {
        st.cape = Some((key.clone(), vec![], vec![]));
        let cape = if id.is_empty() { None } else { super::skins::capes::list(uuid.as_deref(), &codes).into_iter().find(|c| c.id == id && c.unlocked) };
        if let Some(c) = cape {
            let (rx, ctx) = (st.cape_rx.clone(), ctx.clone());
            std::thread::spawn(move || {
                let dir = super::skins::capes::cape_dir();
                let read = |n: String| image::open(dir.join(n)).ok().map(|i| super::skins::art::fit(i.to_rgba8(), 768));
                let mut frames: Vec<_> = (0..c.frames).filter_map(|i| read(format!("{}_{i}.png", c.id))).collect();
                if frames.is_empty() { frames.extend(read(format!("{}.png", c.id))); }
                let mut glow: Vec<_> = if c.frames > 0 && !c.pack { (0..c.frames).filter_map(|i| read(format!("{}_{i}_glow.png", c.id))).collect() } else { vec![] };
                if glow.is_empty() { glow.extend(read(format!("{}_glow.png", c.id))); }
                *rx.lock().unwrap() = Some((key, frames, glow));
                ctx.request_repaint();
            });
        }
    }
    st.cape.as_ref().filter(|c| !c.1.is_empty()).map(|c| (c.1.iter().map(|t| t.id()).collect(), c.2.iter().map(|t| t.id()).collect()))
}

/// Windows commands with no console flash (he may be gaming).
fn quiet(cmd: &str, args: &[&str]) -> String {
    use std::os::windows::process::CommandExt;
    std::process::Command::new(cmd).args(args).creation_flags(0x0800_0000).output().map(|o| String::from_utf8_lossy(&o.stdout).into_owned()).unwrap_or_default()
}
fn lunar_running() -> bool { quiet("tasklist", &["/FI", "IMAGENAME eq Lunar Client.exe", "/FO", "CSV", "/NH"]).to_lowercase().contains("lunar client.exe") }
fn watch_lunar(flag: Shared<bool>, ctx: egui::Context) {
    std::thread::spawn(move || loop {
        let on = std::env::var("ORBIT_TEST_LUNAR").is_ok() || lunar_running(); // test hook only shows the banner
        let changed = { let mut f = flag.lock().unwrap(); let c = *f != on; *f = on; c };
        if changed { ctx.request_repaint(); }
        std::thread::sleep(std::time::Duration::from_secs(5));
    });
}

/// "Lunar Client is open." banner, top-left, only while Lunar runs. Close Lunar = taskkill /IM "Lunar Client.exe", nothing else.
fn lunar_banner(app: &mut App, ui: &mut egui::Ui, content: Rect) {
    let flag = app.state::<PlayState>().lunar.clone();
    if !*flag.lock().unwrap() { return; }
    let r = Rect::from_min_size(pos2(content.left() + 12.0, content.top() - 14.0), vec2(760.0f32.min(content.width() - 24.0), 62.0));
    let p = ui.painter();
    p.rect_filled(r, CornerRadius::same(14), Color32::from_rgba_unmultiplied(52, 12, 12, 238));
    p.rect_stroke(r, CornerRadius::same(14), Stroke::new(1.0, Color32::from_rgba_unmultiplied(232, 234, 237, 36)), egui::StrokeKind::Inside);
    // warning triangle
    let c = pos2(r.left() + 25.0, r.center().y);
    let warn = Color32::from_rgb(240, 205, 140);
    p.add(egui::Shape::closed_line(vec![c + vec2(0.0, -9.0), c + vec2(10.0, 8.0), c + vec2(-10.0, 8.0)], Stroke::new(1.8, warn)));
    p.line_segment([c + vec2(0.0, -2.5), c + vec2(0.0, 2.5)], Stroke::new(1.8, warn));
    p.circle_filled(c + vec2(0.0, 5.3), 1.1, warn);
    // text: bold lead-in, then the reason, wrapped beside the button
    let mut job = egui::text::LayoutJob::default();
    job.wrap.max_width = r.width() - 50.0 - 130.0;
    let f = |col| { let mut tf = egui::text::TextFormat::simple(FontId::proportional(13.5), col); tf.line_height = Some(20.0); tf };
    job.append("Lunar Client is open.", 0.0, f(Color32::WHITE));
    job.append(" Its Overwolf overlay injects into every Minecraft on this PC, Orbit's too. That overlay caused your freezes.", 0.0, f(Color32::from_rgb(255, 225, 225)));
    let g = ui.fonts_mut(|fo| fo.layout_job(job));
    p.galley(pos2(r.left() + 50.0, r.center().y - g.size().y / 2.0), g, Color32::WHITE);
    let b = Rect::from_min_size(pos2(r.right() - 106.0, r.center().y - 15.0), vec2(92.0, 30.0));
    let resp = ui.interact(b, ui.scope_id().with("close-lunar"), Sense::click());
    let p = ui.painter();
    p.rect_filled(b, CornerRadius::same(8), Color32::from_white_alpha(if resp.hovered() { 26 } else { 14 }));
    p.rect_stroke(b, CornerRadius::same(8), Stroke::new(1.0, Color32::from_white_alpha(50)), egui::StrokeKind::Inside);
    // second click within 4 s confirms: Lunar may be running a game with an unsaved world
    let now = ui.ctx().input(|i| i.time);
    let armed_at = ui.ctx().data(|d| d.get_temp::<f64>(egui::Id::new("close-lunar-armed")));
    let armed = armed_at.is_some_and(|a| now - a < 4.0);
    p.text(b.center(), Align2::CENTER_CENTER, if armed { "Sure? Click" } else { "Close Lunar" }, FontId::proportional(12.5), TEXT);
    if armed { ui.ctx().request_repaint_after(std::time::Duration::from_millis(500)); }
    if resp.clicked() && !armed { ui.ctx().data_mut(|d| d.insert_temp(egui::Id::new("close-lunar-armed"), now)); app.toast("Lunar may be running a game: click again to close it."); }
    else if resp.clicked() {
        ui.ctx().data_mut(|d| d.remove::<f64>(egui::Id::new("close-lunar-armed")));
        let ctx = ui.ctx().clone();
        std::thread::spawn(move || { quiet("taskkill", &["/IM", "Lunar Client.exe"]); *flag.lock().unwrap() = lunar_running(); ctx.request_repaint(); });
        app.toast("Closing Lunar Client.");
    }
}

/// The little Christmas tree with presents beside the player (port of ui/xmas.js TREE, viewBox 140x210).
fn xmas_tree(p: &egui::Painter, r: Rect, t: f32, motion: bool) {
    let k = r.width() / 140.0;
    let at = |x: f32, y: f32| pos2(r.left() + x * k, r.top() + y * k);
    let hex = |h: u32| Color32::from_rgb((h >> 16) as u8, (h >> 8) as u8, h as u8);
    let quad = |pts: &mut Vec<Pos2>, a: (f32, f32), c: (f32, f32), b: (f32, f32)| for i in 1..=8 {
        let u = i as f32 / 8.0;
        let (x, y) = ((1.0 - u).powi(2) * a.0 + 2.0 * u * (1.0 - u) * c.0 + u * u * b.0, (1.0 - u).powi(2) * a.1 + 2.0 * u * (1.0 - u) * c.1 + u * u * b.1);
        pts.push(at(x, y));
    };
    // a closed shape filled as a fan from `centre` (every shape here is star-shaped around it); colour by height
    let fan = |centre: (f32, f32), pts: &[Pos2], col: &dyn Fn(f32) -> Color32| {
        let mut m = egui::Mesh::default();
        let c = at(centre.0, centre.1);
        m.colored_vertex(c, col(c.y));
        for q in pts { m.colored_vertex(*q, col(q.y)); }
        let n = pts.len() as u32;
        for i in 1..=n { m.add_triangle(0, i, if i == n { 1 } else { i + 1 }); }
        p.add(m);
    };
    // tier: apex, right corner, curved bottom back to the left corner
    let tier = |apex: (f32, f32), l: (f32, f32), rr: (f32, f32), ctrl: (f32, f32), top: u32, bot: u32| {
        let mut pts = vec![at(apex.0, apex.1), at(rr.0, rr.1)];
        quad(&mut pts, rr, ctrl, l);
        let (y0, y1) = (at(0.0, apex.1).y, at(0.0, l.1 + 6.0).y);
        let (a, b) = (hex(top), hex(bot));
        fan(((apex.0 + l.0 + rr.0) / 3.0, (apex.1 + 2.0 * l.1) / 3.0), &pts, &|y| a.lerp_to_gamma(b, ((y - y0) / (y1 - y0)).clamp(0.0, 1.0)));
    };
    // snow scallops along a tier's bottom: waves (Q then T reflections), then the curve back
    let snow = |start: (f32, f32), ctrls: &[(f32, f32)], step: f32, back: (f32, f32), col: u32| {
        let mut pts = vec![at(start.0, start.1)];
        let mut x = start.0;
        for c in ctrls { quad(&mut pts, (x, start.1), *c, (x + step, start.1)); x += step; }
        quad(&mut pts, (x, start.1), back, start);
        fan(((start.0 + x) / 2.0, start.1 + 2.5), &pts, &|_| hex(col));
    };
    p.add(egui::Shape::ellipse_filled(at(70.0, 202.0), vec2(70.0 * k, 10.0 * k), Color32::from_black_alpha(70)));
    p.rect_filled(Rect::from_min_size(at(62.0, 150.0), vec2(16.0 * k, 22.0 * k)), CornerRadius::same(2), hex(0x6B4F3A));
    tier((70.0, 92.0), (22.0, 156.0), (118.0, 156.0), (70.0, 166.0), 0x56886E, 0x355E4A);
    snow((22.0, 156.0), &[(34.0, 149.0), (58.0, 163.0), (82.0, 149.0), (106.0, 163.0)], 24.0, (70.0, 166.0), 0xEEF3F7);
    tier((70.0, 58.0), (32.0, 118.0), (108.0, 118.0), (70.0, 128.0), 0x5E9277, 0x3C6853);
    snow((32.0, 118.0), &[(42.0, 112.0), (60.0, 124.0), (80.0, 112.0), (98.0, 124.0)], 19.0, (70.0, 128.0), 0xF2F6F9);
    tier((70.0, 26.0), (43.0, 80.0), (97.0, 80.0), (70.0, 89.0), 0x5E9277, 0x3C6853);
    snow((43.0, 80.0), &[(52.0, 74.0), (70.0, 86.0), (88.0, 74.0)], 18.0, (70.0, 89.0), 0xF4F7FA);
    // garlands
    for (a, c, b) in [((48.0, 104.0), (70.0, 112.0), (96.0, 98.0)), ((40.0, 140.0), (70.0, 150.0), (104.0, 134.0))] {
        let mut pts = vec![at(a.0, a.1)];
        quad(&mut pts, a, c, b);
        p.add(egui::Shape::line(pts, Stroke::new(1.4 * k, Color32::from_rgba_unmultiplied(243, 223, 162, 190))));
    }
    // twinkling ornaments
    let orn = [(58.0, 70.0, 3.4, 0xE58E8A), (82.0, 66.0, 3.0, 0xF3DFA2), (50.0, 100.0, 3.6, 0xDDEBF2), (74.0, 104.0, 3.6, 0xE58E8A), (92.0, 96.0, 3.2, 0xF3DFA2),
        (40.0, 138.0, 3.8, 0xF3DFA2), (62.0, 144.0, 3.8, 0xDDEBF2), (86.0, 140.0, 4.0, 0xE58E8A), (104.0, 134.0, 3.4, 0xDDEBF2)];
    for (i, (x, y, rad, c)) in orn.into_iter().enumerate() {
        let n = i + 1;
        let delay = if n % 2 == 0 { 1.1 } else if n % 3 == 0 { 0.5 } else { 0.0 };
        let tw = if motion { 0.7 + 0.3 * ((t - delay) * std::f32::consts::TAU / 2.6).cos() } else { 1.0 };
        p.circle_filled(at(x, y), rad * k, hex(c).gamma_multiply(tw));
    }
    // the star and its glow
    let glow = if motion { 0.4 + 0.15 * (t * std::f32::consts::TAU / 3.2).cos() } else { 0.55 };
    let mut m = egui::Mesh::default();
    m.colored_vertex(at(70.0, 24.0), Color32::from_rgba_unmultiplied(255, 244, 208, (255.0 * glow) as u8));
    for i in 0..=32 { let a = i as f32 / 32.0 * std::f32::consts::TAU; m.colored_vertex(at(70.0 + a.cos() * 13.0, 24.0 + a.sin() * 13.0), Color32::TRANSPARENT); }
    for i in 1..=32u32 { m.add_triangle(0, i, i + 1); }
    p.add(m);
    let star: Vec<Pos2> = [(70.0, 13.0), (73.2, 20.6), (81.4, 21.2), (75.1, 26.4), (77.1, 34.4), (70.0, 30.0), (62.9, 34.4), (64.9, 26.4), (58.6, 21.2), (66.8, 20.6)].iter().map(|q| at(q.0, q.1)).collect();
    fan((70.0, 24.5), &star, &|_| hex(0xF6E4AE));
    p.add(egui::Shape::closed_line(star, Stroke::new(0.8 * k, hex(0xFFF6DA))));
    // presents
    let rect = |x: f32, y: f32, w: f32, h: f32, c: u32, rad: f32| p.rect_filled(Rect::from_min_size(at(x, y), vec2(w * k, h * k)), CornerRadius::same((rad * k) as u8), hex(c));
    rect(16.0, 168.0, 34.0, 28.0, 0xD97F7B, 3.0); rect(30.0, 168.0, 6.0, 28.0, 0xF4F7FA, 0.0); rect(16.0, 177.0, 34.0, 5.0, 0xF4F7FA, 0.0);
    for dx in [-1.0f32, 1.0] { p.add(egui::Shape::convex_polygon(vec![at(33.0, 168.0), at(33.0 + dx * 11.0, 162.0), at(33.0 + dx * 9.0, 168.5)], hex(0xF4F7FA), Stroke::NONE)); }
    rect(86.0, 174.0, 40.0, 22.0, 0x4E7F66, 3.0); rect(102.0, 174.0, 6.0, 22.0, 0xF3DFA2, 0.0); rect(86.0, 182.0, 40.0, 5.0, 0xF3DFA2, 0.0);
    rect(54.0, 180.0, 26.0, 16.0, 0xDDEBF2, 2.5); rect(64.0, 180.0, 5.0, 16.0, 0xE58E8A, 0.0);
    p.add(egui::Shape::ellipse_filled(at(70.0, 200.0), vec2(64.0 * k, 7.0 * k), Color32::from_rgba_unmultiplied(242, 246, 249, 230)));
}
