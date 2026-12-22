// Play: the home (home.rs), then one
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
mod fling;
mod home;
mod scene;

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
    trend: Shared<Option<Result<Vec<modrinth::Proj>, String>>>,
    mr_busy: Shared<HashSet<String>>,
    mr_done: Shared<HashSet<String>>,
    bg_busy: Shared<HashSet<String>>,
    bg_done: Shared<Vec<(String, bool, Result<(), String>)>>, // id, "show now"?, result
    pings: Shared<HashMap<String, (Option<i64>, Option<u32>)>>, // ip -> (players, ms)
    ram_drag: Option<i64>,
    scene: Option<egui::TextureHandle>,
    clip: Option<(Value, Option<egui::TextureHandle>)>, // the newest clip and its picture
    clip_at: Option<std::time::Instant>,
    note_edit: bool,
    world: String,
    world_rx: Shared<Option<(String, Vec<egui::ColorImage>)>>,
    pet: Option<(String, Option<egui::TextureHandle>)>, // (variant|seat|skin key, texture) of the worn shoulder pet
    lunar: Shared<bool>,                                 // Lunar Client.exe is running (polled every 5 s)
    cape: Option<(String, Option<super::skins::capes::Worn>)>, // (key, the worn Orbit cape)
    cape_rx: Shared<Option<(String, super::skins::capes::Art)>>,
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
    if idx == 0 && wheel < -4.0 && now > lock && ctx.input(|i| i.pointer.hover_pos()).is_none_or(|q| q.x > content.left() + content.width() * 0.44) { /* over the server names the wheel turns those */ go_to(app, &ctx, 1, None); }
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
        home::ui(app, ui, r, t, slide < 0.5);
    }
    if slide > 0.001 {
        // the world softens behind Explore so its text reads
        let veil = Rect::from_min_max(pos2(content.left() + 40.0, content.top() - 14.0), pos2(content.right() + 40.0, content.bottom() + 40.0));
        let dark = Color32::from_black_alpha((150.0 * slide) as u8);
        ui.painter().rect_filled(veil, CornerRadius::ZERO, dark);
        grad(ui.painter(), Rect::from_min_max(pos2(content.left() - 72.0, veil.top()), veil.left_bottom()), Color32::TRANSPARENT, dark, false); // fades out under the side rail
        let r = content.translate(vec2((1.0 - slide) * shift, 0.0));
        explore::ui(app, ui, r, slide > 0.5 && now > lock);
    }
}




/// The player (skin, cape, shoulder pet) in `model`, with the name tag above and the tree beside.
fn figure(app: &mut App, ui: &mut egui::Ui, model: Rect, t: f32) {
    let ctx = ui.ctx().clone();
    // ---- middle: the player, turned toward the mouse, with the worn shoulder pet (web home.js dressModel)
    let pet = worn_pet(app, &ctx);
    let cape = worn_cape(app, &ctx, t as f64);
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
        if let Some((tex, glow)) = cape {
            // the Skins page's idle wave: a 2.4 s ripple down 16 strips, the glow breathing
            let tau = std::f32::consts::TAU;
            let mut w = [0f32; 16];
            for (i, x) in w.iter_mut().enumerate() {
                let s = (tau * (a + i as f32 * 0.13) / 2.4).sin();
                *x = if i == 0 { 2.0 + 2.0 * s } else { 1.0 + 2.5 * s }.to_radians() * 0.55;
            }
            rig.cape = Some(skin::CapeDraw { tex, glow: glow.map(|g| (g, 0.75 + 0.25 * (a * tau / 3.0).sin().abs())), angle: 6f32.to_radians(), wave: w });
        }
        let meshes = skin::draw(skin_id, model, &rig);
        fling::paint(app, ui, model, meshes);
        let name = app.shared.lock().unwrap().account.as_ref().and_then(|a| a["profile"]["name"].as_str().map(str::to_string))
            .unwrap_or_else(|| if app.settings["offlineName"].as_str().unwrap_or("").is_empty() { "Player".into() } else { app.settings["offlineName"].as_str().unwrap().into() });
        let g = ui.painter().layout_no_wrap(name, FontId::proportional(14.0), TEXT);
        let tag = Rect::from_center_size(pos2(model.center().x, model.top() - 14.0 * fl.tag_scale) + fl.tag, g.size() + vec2(16.0, 8.0));
        ui.painter().rect_filled(tag, CornerRadius::same(4), Color32::from_black_alpha(120));
        ui.painter().galley(tag.center() - g.size() / 2.0, g, TEXT);
    }
}

/// Play: one yellow pill with a little shine on it.
fn play_button(app: &mut App, ui: &mut egui::Ui, t: f32) {
    let ctx = ui.ctx().clone();
    let state = app.shared.lock().unwrap().state.clone();
    let n = app.games_running();
    let another = state == State::Running && app.can_play(); // more than one game allowed: Play starts the next one
    let busy = matches!(state, State::Busy(_) | State::Running) && !another;
    let (r, resp) = ui.allocate_exact_size(vec2(ui.available_width(), 54.0), if busy { Sense::hover() } else { Sense::click() });
    resp.widget_info(|| egui::WidgetInfo::labeled(egui::WidgetType::Button, !busy, "Play"));
    let h = ctx.animate_bool_with_time(resp.id, resp.hovered() && !busy, 0.12);
    let p = &ui.painter().clone();
    let rad = r.height() / 2.0;
    if busy { gradient_rect(p, r, rad, &[(0.0, Color32::from_rgb(44, 50, 74)), (1.0, Color32::from_rgb(26, 31, 50))]); gloss(p, r.shrink(1.0), rad - 1.0, 0.08); }
    else { gold(p, r, rad, h, resp.is_pointer_button_down_on()); if app.motion() { shine(p, r.shrink(1.0), t + 3.0, 7.0, 0.35); } }
    let fg = if busy { TEXT } else { ON_ACCENT };
    let me = || app.account().and_then(|a| a["profile"]["name"].as_str().map(str::to_string)).unwrap_or("Microsoft".into());
    let (title, sub) = match &state {
        State::Busy(s) => (s.clone(), "One moment".to_string()),
        State::Running if another => ("PLAY".into(), format!("Another one ({n} open)")),
        State::Running => ("PLAYING".into(), if n > 1 { format!("{n} games open") } else { "Minecraft is open".into() }),
        _ => ("PLAY".into(), format!("{} · {}", if app.offline { "Offline".into() } else { me() }, if app.renderer() == "vulkan" { "Vulkan" } else { "OpenGL" }) + if crate::standby::status(app) == crate::standby::Status::Ready { " · ready" } else { "" }),
    };
    let c = pos2(r.left() + 27.0, r.center().y);
    p.add(egui::Shape::convex_polygon([vec2(-4.5, -6.5), vec2(7.5, 0.0), vec2(-4.5, 6.5)].map(|v| c + v).to_vec(), fg, Stroke::new(1.0, fg)));
    let q = p.with_clip_rect(Rect::from_min_max(r.min, pos2(r.right() - if busy { 14.0 } else { 70.0 }, r.bottom())));
    q.text(pos2(r.left() + 46.0, r.center().y - 7.5), Align2::LEFT_CENTER, &title, display(if busy { 14.5 } else { 17.5 }), fg);
    q.text(pos2(r.left() + 46.0, r.center().y + 11.0), Align2::LEFT_CENTER, &sub, FontId::proportional(11.5), if busy { MUTED } else { Color32::from_rgb(98, 70, 26) });
    if !busy {
        let chip = Rect::from_min_size(pos2(r.right() - 64.0, r.center().y - 9.5), vec2(46.0, 19.0));
        p.rect_filled(chip, CornerRadius::same(5), Color32::from_rgba_unmultiplied(60, 38, 8, 34));
        p.text(chip.center(), Align2::CENTER_CENTER, "ENTER", FontId::proportional(9.5), Color32::from_rgb(98, 70, 26));
    } else if matches!(state, State::Busy(_)) {
        let w = r.width() * 0.26;
        let x = r.left() + rad + (r.width() - w - rad * 2.0) * (0.5 + 0.5 * (t * 2.4).sin());
        p.rect_filled(Rect::from_min_size(pos2(x, r.bottom() - 4.0), vec2(w, 2.5)), CornerRadius::same(2), ACCENT);
    }
    if resp.clicked() { prelaunch::press(app, &ctx); }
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

/// The worn Orbit cape (settings.orbitCape), only if this account may wear it (web home.js dressModel): its texture and
/// glow, loaded off the UI thread the first time (and when the cape or account changes).
fn worn_cape(app: &mut App, ctx: &egui::Context, t: f64) -> Option<(egui::TextureId, Option<egui::TextureId>)> {
    use super::skins::capes;
    let id = std::env::var("ORBIT_PLAY_CAPE").unwrap_or_else(|_| app.settings["orbitCape"].as_str().unwrap_or("").to_string()); // test hook: try a cape
    let uuid = app.shared.lock().unwrap().account.as_ref().and_then(|a| a["profile"]["id"].as_str().map(str::to_string));
    let key = format!("{id}|{}|{}", uuid.clone().unwrap_or_default(), app.settings["capeCodes"][&id]);
    let (codes, motion) = (app.settings["capeCodes"].clone(), app.motion());
    let st = app.state::<PlayState>();
    if let Some((k, art)) = st.cape_rx.lock().unwrap().take() {
        if let Some(c) = st.cape.as_mut().filter(|c| c.0 == k) { c.1 = Some(capes::Worn::new(ctx, "play-cape", art)); }
    }
    if st.cape.as_ref().map(|c| &c.0) != Some(&key) {
        st.cape = Some((key.clone(), None));
        if !id.is_empty() && capes::list(uuid.as_deref(), &codes).iter().any(|c| c.id == id && c.unlocked) {
            let (rx, ctx) = (st.cape_rx.clone(), ctx.clone());
            std::thread::spawn(move || {
                if let Some(art) = capes::Art::read(&id) { *rx.lock().unwrap() = Some((key, art)); ctx.request_repaint(); }
            });
        }
    }
    st.cape.as_mut()?.1.as_mut().map(|c| c.now(ctx, t, motion))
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

