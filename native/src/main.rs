// Orbit, native: one Rust exe, GPU-drawn UI (egui), no browser. Reads and writes the same ~/.orbit
// data as the node/Edge Orbit (settings.json, account.bin, instance\), so either can launch the game.
#![windows_subsystem = "windows"]
mod accounts;
mod auth;
mod kit;
mod install;
mod launch;
mod media;
mod multi;
mod modcheck;
mod mods;
mod net;
mod pages;
mod servers;
mod session;
mod standby;
mod setups;
mod skin;
mod sys;
mod update;

use kit::*;
pub use pages::Page;

use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontFamily, FontId, Layout, Margin, Pos2, Rect, RichText, Sense, Stroke, pos2, vec2};
use serde_json::{Value, json};
use std::collections::{HashMap, VecDeque};
use std::io::{BufRead, BufReader, Write};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

// Soft white on near-black, like the web Orbit (no red, no purple gradients).

#[derive(Clone, PartialEq)]
enum State { Idle, Busy(String), Running, Failed(String) }

struct Shared {
    state: State,
    log: VecDeque<String>,
    account: Option<Value>, // the account.bin JSON (tokens stay in this process)
    signing_in: bool,
    toast: Option<(String, Instant)>,
    mods: Option<Vec<mods::ModEntry>>,
    mods_busy: bool,
    settings_patch: Vec<(String, Value)>, // workers ask the UI thread to change + save settings
    skin: Option<(image::RgbaImage, bool)>, // decoded skin waiting for upload, slim?
    panos: Vec<egui::ColorImage>,
    pings: HashMap<String, Option<i64>>,
    games: multi::Games,      // the games this process runs (several at once: multi.rs)
    finished: Vec<(Value, i32, String, i64)>, // ended games for settings: report, exit code, day, start ms
}


struct App {
    foreign: Arc<std::sync::atomic::AtomicBool>, // a game from any Orbit process is running (its marker)
    paths: Arc<launch::Paths>,
    settings: Value,
    shared: Arc<Mutex<Shared>>,
    page: Page,
    server: String,   // chosen quick-join address ('' = main menu)
    offline: bool,
    bot: bool,
    search: String,
    icons: HashMap<String, Option<Arc<[u8]>>>,
    panos: Vec<egui::TextureHandle>,
    pano_px: Vec<egui::ColorImage>, // small CPU copies of the panorama faces (what is under a thrown player)
    skin_tex: Option<(egui::TextureHandle, egui::TextureHandle, bool, bool)>, // skin, face, slim, legacy
    servers: Vec<servers::Server>,
    ranked: Value,
    ranked_at: Instant,
    mem: (u64, u64),
    mem_at: Instant,
    winter: bool,
    account_menu: bool,
    more_menu: bool,
    page_at: Instant, // when the current page opened (fade-in like the web page change)
    wheel_pending: egui::Vec2, // smooth scrolling: wheel distance still to glide
    more_anchor: f32,
    played: f64, // minutes, from the game (game_minutes); refreshed with ranked
    nav_n: usize, // tabs of Page::MAIN that fit in the nav; the rest are in More
    states: HashMap<std::any::TypeId, Box<dyn std::any::Any>>, // per-page state, see App::state
    owner_pc: bool,
    acct_seen: Option<String>, // the account id the UI last set up for (skin, pages); None = not yet
}

const PANOS: [&[u8]; 4] = [
    include_bytes!("../../ui/pano/panorama_0.png"), include_bytes!("../../ui/pano/panorama_1.png"),
    include_bytes!("../../ui/pano/panorama_2.png"), include_bytes!("../../ui/pano/panorama_3.png"),
];
const STEVE: &[u8] = include_bytes!("../../ui/steve.png");
const LOGO: &[u8] = include_bytes!("../../ui/orbit.png");

fn settings_file(p: &launch::Paths) -> PathBuf { p.data.join("settings.json") }
fn load_settings(p: &launch::Paths) -> Value {
    let mut s = multi::read_json(&settings_file(p)).unwrap_or(json!({}));
    let defaults = json!({ "renderer": "opengl", "ramMb": 4096, "javaPath": "", "extraJvmArgs": "", "stutterMeter": true, "hideWhilePlaying": true,
        "highPriority": true, "gc": "g1", "fixedHeap": false, "offlineName": "", "overrides": {}, "clientId": "", "gameVersion": "1.21.11", "loaderVersion": "auto", "reduceMotion": false });
    for (k, v) in defaults.as_object().unwrap() { if s.get(k).is_none() { s[k] = v.clone(); } }
    if s["gc"] == "zgc" { s["gc"] = "g1".into(); } // ZGC halved average FPS in the 2026-12 benches
    s
}
/// Atomic, under the cross-process settings lock; history and playtime stay as recorded on disk (multi.rs).
fn save_settings(p: &launch::Paths, s: &Value) {
    if let Err(e) = multi::save_merged(&settings_file(p), s) { eprintln!("[Orbit] settings: {e}"); }
}

fn rand_uuid() -> String {
    use std::hash::{BuildHasher, Hasher};
    let mut b = [0u8; 16];
    for (i, chunk) in b.chunks_mut(8).enumerate() {
        let mut h = std::collections::hash_map::RandomState::new().build_hasher();
        h.write_u128(auth::now_ms() as u128 ^ ((i as u128) << 64));
        chunk.copy_from_slice(&h.finish().to_le_bytes());
    }
    b[6] = (b[6] & 0x0f) | 0x40;
    b[8] = (b[8] & 0x3f) | 0x80;
    let h: String = b.iter().map(|x| format!("{x:02x}")).collect();
    format!("{}-{}-{}-{}-{}", &h[0..8], &h[8..12], &h[12..16], &h[16..20], &h[20..32])
}

/// tasklist with filters; true if its CSV output contains `needle`.
fn tasklist_has(args: &[&str], needle: &str) -> bool {
    use std::os::windows::process::CommandExt;
    std::process::Command::new("tasklist").args(args).args(["/FO", "CSV", "/NH"]).creation_flags(0x0800_0000).output()
        .map(|o| String::from_utf8_lossy(&o.stdout).to_lowercase().contains(&needle.to_lowercase())).unwrap_or(false)
}

/// A game marker's process still runs (and is still java, not a recycled pid).
fn pid_alive(pid: u32) -> bool { pages::processes().iter().any(|(n, p)| *p == pid && n.starts_with("java")) }

fn push_log_locked(s: &mut Shared, line: String) {
    if s.log.len() >= 4000 { s.log.pop_front(); }
    s.log.push_back(line);
}
fn push_log(sh: &Mutex<Shared>, line: String) {
    let mut s = sh.lock().unwrap();
    if s.log.len() >= 4000 { s.log.pop_front(); }
    s.log.push_back(line);
}

/// Rebuilds the mod list off the UI thread. write=false never renames (safe while the game runs).
fn refresh_mods(paths: Arc<launch::Paths>, sh: Arc<Mutex<Shared>>, renderer: String, overrides: serde_json::Map<String, Value>, ctx: egui::Context, write: bool) {
    { let mut s = sh.lock().unwrap(); if s.mods_busy { return; } s.mods_busy = true; }
    std::thread::spawn(move || {
        let list = mods::apply_renderer(&paths.mods(), &paths.instance, &renderer, &overrides, write);
        let mut s = sh.lock().unwrap();
        s.mods = Some(list);
        s.mods_busy = false;
        ctx.request_repaint();
    });
}

/// The account's skin (or Steve) into Shared.skin, off the UI thread. Runs at start and whenever the account changes.
fn load_skin(sh: Arc<Mutex<Shared>>, data: PathBuf, account: Option<Value>, ctx: egui::Context) {
    std::thread::spawn(move || {
        let slim = account.as_ref().is_some_and(|a| a["profile"]["slim"] == true);
        let cache = data.join("native-skin.png"); // ponytail: one cache file; offline, a switched account shows the last fetched skin
        let url = account.as_ref().and_then(|a| a["profile"]["skinUrl"].as_str().map(str::to_string));
        let fetched = url.and_then(|u| ureq::AgentBuilder::new().tls_connector(Arc::new(native_tls::TlsConnector::new().ok()?)).timeout(Duration::from_secs(8)).build()
            .get(&u).call().ok().and_then(|r| { let mut b = Vec::new(); std::io::Read::read_to_end(&mut r.into_reader(), &mut b).ok()?; Some(b) }));
        if let Some(b) = &fetched { let _ = std::fs::write(&cache, b); }
        let bytes = fetched.or_else(|| std::fs::read(&cache).ok().filter(|_| account.is_some())).unwrap_or_else(|| STEVE.to_vec());
        if let Some(img) = decode_skin(&bytes).or_else(|| decode_skin(STEVE)) { sh.lock().unwrap().skin = Some((img, slim)); ctx.request_repaint(); }
    });
}

fn decode_skin(bytes: &[u8]) -> Option<image::RgbaImage> {
    let mut img = image::load_from_memory(bytes).ok()?.to_rgba8();
    if img.width() != 64 || (img.height() != 64 && img.height() != 32) { return None; }
    // the base layer is opaque in game; some skins leave stray transparent pixels there
    let base = |x: u32, y: u32| (y < 16 && x < 32) || (16..32).contains(&y) && x < 56 || (48..64).contains(&y) && (16..48).contains(&x);
    for (x, y, p) in img.enumerate_pixels_mut() { if base(x, y) { p[3] = 255; } }
    if img.height() == 32 { let mut full = image::RgbaImage::new(64, 64); image::imageops::overlay(&mut full, &img, 0, 0); img = full; }
    Some(img)
}

/// Prepare, sign in, build the command line, run Minecraft, stream its log. Runs on its own thread.
/// Orbit's own instance before Play: packs, Minecraft + Fabric + Java 25, held-aside mods, the renderer pass.
/// Returns (renderer, enabled mod ids).
fn prepare_main(paths: &launch::Paths, settings: &Value, sh: &Mutex<Shared>, set: &(dyn Fn(State) + Sync)) -> Result<(String, Vec<String>), String> {
        set(State::Busy("Preparing mods".into()));
        // Orbit's own resource packs (assets/packs) land in the game's resourcepacks folder, re-copied when a newer build ships.
        if let Some(src) = paths.assets.as_ref().map(|a| a.join("packs")).filter(|p| p.is_dir()) {
            let dst = paths.instance.join("resourcepacks");
            for e in std::fs::read_dir(&src).into_iter().flatten().flatten() {
                let (f, to) = (e.path(), dst.join(e.file_name()));
                if f.extension().is_some_and(|x| x == "zip") && std::fs::metadata(&to).map(|m| m.len()).ok() != e.metadata().map(|m| m.len()).ok() {
                    let _ = std::fs::create_dir_all(&dst);
                    if let Err(err) = std::fs::copy(&f, &to) { push_log(sh, format!("[Orbit] packs: {err}")); }
                }
            }
        }
        // Minecraft + Fabric (only downloads what is missing: a fresh PC, or a newer stable loader), then Java 25 once.
        {
            let mc = settings["gameVersion"].as_str().unwrap_or("1.21.11").to_string();
            let pinned = match settings["loaderVersion"].as_str() { Some("auto") | None => String::new(), Some(l) => l.to_string() };
            let say = |t: String| set(State::Busy(t));
            if let Err(e) = install::ensure(&paths, &mc, &pinned, &say) {
                if !launch::complete(&paths, &mc, &pinned) { return Err(e); } // offline but already installed: carry on
                push_log(sh, format!("[Orbit] install check: {e}"));
            }
            if let Err(e) = install::ensure_java25(&paths.data, &say) { push_log(sh, format!("[Orbit] Java 25 download failed: {e}")); }
            // the player chose Start clean (Tune > Start fresh): Orbit's performance mods, once
            if settings["needStarter"] == true {
                for e in pages::install_starter(&paths.instance, &paths.data, &say) { push_log(sh, format!("[Orbit] {e}")); }
                sh.lock().unwrap().settings_patch.push(("needStarter".into(), false.into()));
            }
            say("Preparing mods".into());
        }
        // FSR upscaling + frame generation: the switch installs FSR Reloaded from Modrinth once, then turns it on or off (main.js)
        let mut settings = settings.clone();
        {
            let req = paths.data.join("fsr-request"); // the in-game FSR button asked for it (Right Shift panel)
            if req.exists() { let _ = std::fs::remove_file(&req); settings["fsrMod"] = true.into(); sh.lock().unwrap().settings_patch.push(("fsrMod".into(), true.into())); }
            let on = settings["fsrMod"] == true;
            let jar = || std::fs::read_dir(paths.mods()).into_iter().flatten().flatten().map(|e| e.path()).find(|f| {
                let n = f.file_name().unwrap_or_default().to_string_lossy().to_lowercase();
                n.starts_with("fsr-reloaded") && (n.ends_with(".jar") || n.ends_with(".jar.disabled")) });
            if on && jar().is_none() {
                set(State::Busy("Installing FSR".into()));
                if let Err(e) = pages::install_mod(&paths.instance, &paths.data, "fsr-reloaded") {
                    push_log(sh, format!("[Orbit] FSR: {e}"));
                    sh.lock().unwrap().toast = Some((format!("FSR could not be set up: {e}"), Instant::now()));
                }
            }
            if let Some(id) = jar().and_then(|f| modcheck::info(&f)).and_then(|j| j["id"].as_str().map(str::to_string)) {
                if !settings["overrides"].is_object() { settings["overrides"] = json!({}); }
                let keys = [format!("opengl:{id}"), format!("vulkan:{id}")];
                if keys.iter().any(|k| settings["overrides"][k] != on) {
                    for k in keys { settings["overrides"][k] = on.into(); }
                    sh.lock().unwrap().settings_patch.push(("overrides".into(), settings["overrides"].clone()));
                }
            }
        }
        // Mods the chosen loader / Minecraft can't run are held aside (Fabric would refuse to start), and come back once they fit.
        {
            let mc = settings["gameVersion"].as_str().unwrap_or("1.21.11").to_string();
            let pinned = match settings["loaderVersion"].as_str() { Some("auto") | None => "", Some(l) => l };
            if let Ok(id) = launch::find_fabric_version(&paths, &mc, pinned) {
                let loader = id.split('-').nth(2).unwrap_or("").to_string();
                let (held, back) = modcheck::sync(&paths.mods(), &paths.data.join("mods-held").join(&mc), &loader, &mc)?;
                for (f, why) in &held { push_log(sh, format!("[Orbit] held aside {f}: {why}")); }
                if !held.is_empty() { sh.lock().unwrap().toast = Some((format!("{} mod{} set aside for loader {loader} ({}). They come back when you pick a loader they support.", held.len(), if held.len() > 1 { "s" } else { "" }, held.iter().take(3).map(|h| h.0.trim_end_matches(".jar")).collect::<Vec<_>>().join(", ")), Instant::now())); }
                if !back.is_empty() { push_log(sh, format!("[Orbit] {} mods back in the pack: {}", back.len(), back.join(", "))); }
            }
        }
        let renderer = settings["renderer"].as_str().unwrap_or("opengl").to_string();
        let list = mods::apply_renderer(&paths.mods(), &paths.instance, &renderer, settings["overrides"].as_object().unwrap_or(&Default::default()), true);
        for m in list.iter().filter(|m| m.clash.is_some() && !m.enabled) { push_log(sh, format!("[Orbit] turned off {}: {}", m.info.name, m.clash.as_ref().unwrap())); }
        let expected: Vec<String> = list.iter().filter(|m| m.enabled).map(|m| m.info.id.to_lowercase()).collect();
        sh.lock().unwrap().mods = Some(list);
    Ok((renderer, expected))
}

/// Close-after-launch timing for one game: waits (up to ~90 s) for its window, then for any other launch that is
/// mid-prepare to finish. True = hide Orbit now; false = the game already exited.
fn wait_to_hide(alive: impl Fn() -> bool, window_up: impl Fn() -> bool, launching: impl Fn() -> bool, sleep: impl Fn()) -> bool {
    for _ in 0..172 { if !alive() || window_up() { break; } sleep(); }
    while alive() && launching() { sleep(); }
    alive()
}

/// Gets another instance's game files in place before it starts; gets a progress callback (pages/packs).
type Prepare = Box<dyn FnOnce(&(dyn Fn(&str) + Sync)) -> Result<(), String> + Send>;

/// `gate`: this game starts hidden and waits for Play (standby.rs); until then the launcher shows nothing of it.
fn play(paths: Arc<launch::Paths>, mut settings: Value, sh: Arc<Mutex<Shared>>, ctx: egui::Context, offline: bool, server: String, bot: bool, mut alt: Option<(launch::Alt, Option<Prepare>)>, gate: Option<Arc<standby::Gate>>) {
    let hidden = || gate.as_ref().is_some_and(|g| !g.going());
    let set = |st: State| { if !hidden() { sh.lock().unwrap().state = st; } ctx.request_repaint(); };
    let launched = std::cell::Cell::new(false);
    let result = (|| -> Result<(), String> {
        let pressed = Arc::new(Mutex::new(Instant::now()));
        if pages::processes().iter().any(|(n, _)| n == "lunar client.exe") {
            return Err("Lunar Client is open. Its Overwolf overlay injects into every Minecraft on this PC, Orbit's too (that caused your freezes). Close Lunar, then press Play.".into());
        }
        if let Some(prep) = alt.as_mut().and_then(|a| a.1.take()) { prep(&|t: &str| set(State::Busy(t.to_string())))?; }
        // Another game already plays Orbit's instance (this Orbit or one opened after the window closed): it shares
        // the mods and packs as they are, nothing in the instance is rewritten under it.
        let shared_inst = alt.is_none() && (sh.lock().unwrap().games.main_running() || multi::markers(&paths.data, pid_alive).iter().any(|m| m.main));
        let (renderer, expected) = match alt {
            None if shared_inst => {
                if settings["allowMulti"] == false { return Err("Minecraft is already running. Turn on Tune > Launcher > Allow more than one game to start another.".into()); }
                push_log(&sh, "[Orbit] another game is using Orbit's instance: starting with its mods as they are".into());
                let list = mods::apply_renderer(&paths.mods(), &paths.instance, settings["renderer"].as_str().unwrap_or("opengl"), settings["overrides"].as_object().unwrap_or(&Default::default()), false);
                (settings["renderer"].as_str().unwrap_or("opengl").to_string(), list.iter().filter(|m| m.enabled).map(|m| m.info.id.to_lowercase()).collect())
            }
            None => prepare_main(&paths, &settings, &sh, &set)?,
            Some(_) => (settings["renderer"].as_str().unwrap_or("opengl").to_string(), vec![]),
        };

        let account = if offline {
            let mut name: String = settings["offlineName"].as_str().unwrap_or("").chars().filter(|c| c.is_ascii_alphanumeric() || *c == '_').take(16).collect();
            if name.is_empty() { name = "Player".into(); }
            launch::Account { uuid: launch::offline_uuid(&name), name, token: "0".into(), kind: "legacy", xuid: "0".into() }
        } else {
            let saved = accounts::active(&paths.data).ok_or("Sign in with Microsoft first (or switch on Offline).")?;
            set(State::Busy("Signing in".into()));
            let fresh = auth::ensure_fresh(saved)?;
            if let Err(e) = auth::save(&paths.data.join("account.bin"), Some(&fresh)) { push_log(&sh, format!("[Orbit] {e}")); }
            sh.lock().unwrap().account = Some(fresh.clone());
            launch::Account { name: fresh["profile"]["name"].as_str().unwrap_or("").into(), uuid: fresh["profile"]["id"].as_str().unwrap_or("").into(),
                token: fresh["mc"]["token"].as_str().unwrap_or("").into(), kind: "msa", xuid: fresh["xuid"].as_str().unwrap_or("0").into() }
        };
        if settings["clientId"].as_str().unwrap_or("").is_empty() {
            settings["clientId"] = rand_uuid().into();
            sh.lock().unwrap().settings_patch.push(("clientId".into(), settings["clientId"].clone()));
        }
        // The Wardrobe's Capes tab in game reads which rare capes this account unlocked.
        if alt.is_none() && !shared_inst {
        let cfg = paths.instance.join("config\\orbit");
        let _ = std::fs::create_dir_all(&cfg);
        let codes: String = settings["capeCodes"].as_object().map(|m| m.iter().map(|(k, v)| format!("{k}={}\n", v.as_str().unwrap_or(""))).collect()).unwrap_or_default();
        let _ = std::fs::write(cfg.join("capes.properties"), format!("# Written by Orbit: capes this account unlocked (cape=signature)\n{codes}"));
        }

        // menu background pack + effects pack for this launch (pages/play/panoramas.rs), main game only
        if alt.is_none() && !shared_inst {
            if let Some(bg) = pages::prepare_menu_background(&settings, &paths) {
                settings["bgCurrent"] = bg.clone().into();
                sh.lock().unwrap().settings_patch.push(("bgCurrent".into(), bg.into()));
            }
        }
        let l = launch::build_launch_for(&paths, &account, &settings, &server, bot, alt.as_ref().map(|a| &a.0))?;
        let token = account.token.clone();
        let redact = move |s: &str| if token.len() > 8 { s.replace(&token, "<token>") } else { s.to_string() };
        let ready = pressed.lock().unwrap().elapsed().as_millis();
        push_log(&sh, format!("[Orbit] ready to start Java {ready} ms after Play"));
        push_log(&sh, format!("[Orbit] {}", l.java.display()));
        push_log(&sh, format!("[Orbit] {}", redact(&l.args.join(" "))));
        set(State::Busy("Starting Minecraft".into()));

        use std::os::windows::process::CommandExt;
        let mut child = std::process::Command::new(&l.java).args(&l.args).current_dir(&l.cwd)
            .stdin(if gate.is_some() { std::process::Stdio::piped() } else { std::process::Stdio::null() })
            .stdout(std::process::Stdio::piped()).stderr(std::process::Stdio::piped())
            .creation_flags(0x0800_0000) // CREATE_NO_WINDOW
            .spawn().map_err(|e| format!("Failed to start Java: {e}"))?;
        let pid = child.id();
        let errors = Arc::new(Mutex::new(VecDeque::<String>::new()));
        let sess = Arc::new(Mutex::new(session::Session::new(auth::now_ms(), renderer.clone(), expected)));
        let file = Arc::new(Mutex::new(None::<std::fs::File>));
        let early = Arc::new(Mutex::new(Some(Vec::<String>::new())));   // what the game says before its log file is there
        let mut readers = Vec::new();
        for stream in [child.stdout.take().map(|s| Box::new(s) as Box<dyn std::io::Read + Send>), child.stderr.take().map(|s| Box::new(s) as Box<dyn std::io::Read + Send>)].into_iter().flatten() {
            let (sh, file, early, errors, sess, redact, ctx, pressed) = (sh.clone(), file.clone(), early.clone(), errors.clone(), sess.clone(), redact.clone(), ctx.clone(), pressed.clone());
            let waits = gate.clone();
            readers.push(std::thread::spawn(move || {
                let write = |l: &str| { let mut e = early.lock().unwrap(); if let Some(v) = e.as_mut() { v.push(l.to_string()); } else if let Some(f) = file.lock().unwrap().as_mut() { let _ = writeln!(f, "{l}"); } };
                for line in BufReader::new(stream).lines().map_while(Result::ok) {
                    let line = redact(line.trim_end());
                    write(&line);
                    if line.contains("ERROR") || line.contains("FATAL") || line.contains("Exception") { let mut e = errors.lock().unwrap(); if e.len() > 40 { e.pop_front(); } e.push_back(line.chars().take(400).collect()); }
                    if let Some(note) = sess.lock().unwrap().line(&line) { push_log(&sh, format!("[Orbit] {note}")); sh.lock().unwrap().toast = Some((note, Instant::now())); }
                    if line.contains("[Orbit] standby: ready") { standby::ready(); }
                    let there = if waits.is_some() { line.contains("[Orbit] standby: shown, title screen ready") || line.contains("[Orbit] title screen ") && waits.as_ref().unwrap().going() } else { line.contains("[Orbit] title screen ") };
                    if there {
                        let l = format!("[Orbit] Play to title screen: {} ms", pressed.lock().unwrap().elapsed().as_millis());
                        write(&l);
                        push_log(&sh, l);
                    }
                    push_log(&sh, line);
                    ctx.request_repaint_after(Duration::from_millis(250));
                }
            }));
        }
        if let Some(g) = &gate {
            sys::priority(&child, sys::BELOW_NORMAL);   // while it loads, you are using Orbit
            standby::started(pid);
            let alive = std::cell::RefCell::new(&mut child);
            match g.wait(|| !matches!(alive.borrow_mut().try_wait(), Ok(None))) {
                Ok(p) => {
                    *pressed.lock().unwrap() = p.at;
                    settings["closeOnLaunch"] = p.close.into();
                    { let mut s = sess.lock().unwrap(); s.started_ms = auth::now_ms(); s.joined = None; }
                    let c = alive.into_inner();
                    c.stdin.take().map(|mut i| i.write_all(format!("go {}\n", p.server).as_bytes())).transpose().map_err(|e| format!("Minecraft did not answer: {e}"))?;
                }
                Err(()) => {
                    let c = alive.into_inner();
                    let gone = c.try_wait().ok().flatten();
                    drop(c.stdin.take());   // it ends by itself and leaves its files as they were (Standby.java)
                    for _ in 0..40 { if !matches!(c.try_wait(), Ok(None)) { break; } std::thread::sleep(Duration::from_millis(50)); }
                    let _ = c.kill(); let _ = c.wait();
                    for r in readers { let _ = r.join(); }
                    if let Some(code) = gone { push_log(&sh, format!("[Orbit] the waiting Minecraft ended by itself (code {})", code.code().unwrap_or(-1))); }
                    return Ok(());
                }
            }
        }
        if settings["highPriority"] != false { sys::priority(&child, sys::HIGH); } else if gate.is_some() { sys::priority(&child, sys::NORMAL); }
        let local = sh.lock().unwrap().games.slots();
        let slot = multi::claim(&paths.data, pid, alt.is_none(), &local, pid_alive);
        let game = sh.lock().unwrap().games.begin(&account.name, alt.is_none(), slot);
        // Now Playing / music keys in game: one loop for all games (another Orbit process with a game keeps its own)
        let first = sh.lock().unwrap().games.count() == 1 && !multi::markers(&paths.data, pid_alive).iter().any(|m| m.pid != pid);
        if first { media::start(&paths.data); }
        let logs = paths.data.join("logs");
        let _ = std::fs::create_dir_all(&logs);
        let cur = logs.join(multi::log_name(game.slot));
        if game.slot == 0 { let _ = std::fs::rename(&cur, logs.join("game-previous.log")); }
        {
            let mut e = early.lock().unwrap();
            let mut f = std::fs::File::create(&cur).ok();
            if let Some(f) = f.as_mut() { for l in e.take().into_iter().flatten() { let _ = writeln!(f, "{l}"); } }
            *file.lock().unwrap() = f; *e = None;
        }
        // how long the player waited, from the button: the game's window, then its title screen (the reader below)
        { let (sh, file, pressed) = (sh.clone(), file.clone(), pressed.clone());
          std::thread::spawn(move || for _ in 0..600 {
            if sys::has_window(pid) {
                let l = format!("[Orbit] Java started {ready} ms after Play, Minecraft's window opened {} ms after Play", pressed.lock().unwrap().elapsed().as_millis());
                if let Some(f) = file.lock().unwrap().as_mut() { let _ = writeln!(f, "{l}"); }
                push_log(&sh, l); return;
            }
            std::thread::sleep(Duration::from_millis(100));
          }); }
        // the session so far, once a minute: a PC switched off mid-game keeps it (multi::recover)
        { let (sess, data, at) = (sess.clone(), paths.data.clone(), sess.lock().unwrap().started_ms);
          std::thread::spawn(move || loop {
            std::thread::sleep(Duration::from_secs(60));
            let s = sess.lock().unwrap(); // held while writing: the end of the game (below) deletes it after this
            if s.ended.is_some() { return; }
            if s.joined.is_some() { let (y, m, d) = sys::today(); multi::save_part(&data, &s.summary(&[]), &format!("{y}-{m:02}-{d:02}"), at, pid); }
          }); }
        set(State::Running);
        launched.set(true);
        if alt.is_none() && settings["loaderVersion"].as_str().is_none_or(|l| l == "auto") {
            let (paths, mc) = (paths.clone(), settings["gameVersion"].as_str().unwrap_or("1.21.11").to_string());
            std::thread::spawn(move || { std::thread::sleep(Duration::from_secs(60)); install::update_loader(&paths, &mc); });
        }
        // Lunar's Overwolf host injects into ANY Minecraft it sees: check ours stayed clean.
        { let (pid, sess, sh) = (child.id(), sess.clone(), sh.clone());
          std::thread::spawn(move || {
            std::thread::sleep(Duration::from_secs(20));
            if tasklist_has(&["/M", "owe-client-x64.dll", "/FI", &format!("PID eq {pid}")], &format!("\"{pid}\"")) {
                sess.lock().unwrap().overwolf = true;
                sh.lock().unwrap().toast = Some(("Overwolf got injected into the game. Close Lunar Client completely and relaunch.".into(), Instant::now()));
            }
          }); }
        // Close Orbit (default) or minimise it once the game window is up (at least 4 s in, at most ~90 s of waiting).
        // Closed, this thread keeps running in a windowless process until the game exits (main joins it).
        let close = settings["closeOnLaunch"] != false;
        if close || settings["hideWhilePlaying"] != false {
            std::thread::sleep(Duration::from_millis(if gate.is_some() { 400 } else { 4000 }));
            // decided per game: once its window is up, and only when no other launch is mid-prepare (that one would
            // vanish with the window): then it waits for that launch to finish or fail
            let alive = std::cell::RefCell::new(&mut child);
            let ready = wait_to_hide(|| matches!(alive.borrow_mut().try_wait(), Ok(None)), || sys::has_window(pid),
                || matches!(sh.lock().unwrap().state, State::Busy(_)), || std::thread::sleep(Duration::from_millis(500)));
            if ready {
                if close { push_log(&sh, "[Orbit] game is up: closing the window, still tracking the session".into()); }
                ctx.send_viewport_cmd(if close { egui::ViewportCommand::Close } else { egui::ViewportCommand::Minimized(true) });
            }
        }
        let code = child.wait().map(|s| s.code().unwrap_or(-1)).unwrap_or(-1);
        let left = { let mut s = sh.lock().unwrap(); s.games.end(game.id); s.games.count() };
        multi::unmark(&paths.data, pid);
        if left == 0 { media::stop(); }
        for r in readers { let _ = r.join(); }
        // history (last 20) + playtime, same shapes main.js keeps
        {
            let mut s = sess.lock().unwrap();
            s.finish();
            s.ended = Some(Instant::now());
            s.exit_code = Some(code);
            let errs: Vec<String> = errors.lock().unwrap().iter().cloned().collect();
            let report = s.summary(&errs);
            let (y, m, d) = sys::today();
            // merged into the latest settings by the UI (or main, window closed): two games never overwrite each other
            sh.lock().unwrap().finished.push((report, code, format!("{y}-{m:02}-{d:02}"), s.started_ms));
            ctx.request_repaint();
        }
        if left == 0 { // back when the last game closes
            ctx.send_viewport_cmd(egui::ViewportCommand::Minimized(false));
            ctx.send_viewport_cmd(egui::ViewportCommand::Focus);
        }
        if code != 0 {
            let tail: Vec<String> = errors.lock().unwrap().iter().cloned().collect();
            return Err(format!("Minecraft closed with code {code}.{}", tail.last().map(|t| format!("\n{t}")).unwrap_or_default()));
        }
        Ok(())
    })();
    if hidden() { if let Err(e) = result { push_log(&sh, format!("[Orbit] instant start: {e}")); } ctx.request_repaint(); return; }
    // other games still running: the state stays Running (a launch in progress keeps its own Busy text)
    let mut s = sh.lock().unwrap();
    let others = s.games.count() > 0;
    let other_launch = launched.get() && matches!(s.state, State::Busy(_)); // this game ended while another one is being prepared
    match result {
        Ok(()) => if !others && !other_launch { s.state = State::Idle; },
        Err(e) => {
            if s.log.len() >= 4000 { s.log.pop_front(); }
            s.log.push_back(format!("[Orbit] {e}"));
            if others || other_launch { s.toast = Some((e, Instant::now())); if !other_launch { s.state = State::Running; } } else { s.state = State::Failed(e); }
        }
    }
    drop(s);
    ctx.request_repaint();
}

impl App {
    fn new(cc: &eframe::CreationContext) -> Self {
        egui_extras::install_image_loaders(&cc.egui_ctx);
        let mut fonts = egui::FontDefinitions::default();
        fonts.font_data.insert("poppins".into(), Arc::new(egui::FontData::from_static(include_bytes!("../../ui/fonts/Poppins-SemiBold.ttf"))));
        fonts.families.insert(FontFamily::Name("display".into()), vec!["poppins".into(), "Ubuntu-Light".into()]);
        fonts.families.insert(FontFamily::Name("icons".into()), vec!["Ubuntu-Light".into()]);
        // Body text = Segoe UI Variable like the web Orbit; Segoe UI Symbol fills in arrows/symbols. Read from Windows'
        // own fonts at start (not bundled); egui's built-in fonts stay as the fallback if they are missing.
        let win = std::path::PathBuf::from(std::env::var("WINDIR").unwrap_or("C:\\Windows".into())).join("Fonts");
        for (name, file, front) in [("segoe", "SegUIVar.ttf", true), ("segoe-sym", "seguisym.ttf", false)] {
            if let Ok(b) = std::fs::read(win.join(file)) {
                if front { fonts.font_data.insert("segoe-bold".into(), Arc::new(egui::FontData::from_owned(b.clone()).tweak(egui::FontTweak { coords: egui::epaint::text::VariationCoords::new([(b"wght", 640.0), (b"opsz", 14.0)]), ..Default::default() }))); }
                fonts.font_data.insert(name.into(), Arc::new(egui::FontData::from_owned(b)));
                let fam = fonts.families.entry(FontFamily::Proportional).or_default();
                if front { fam.insert(0, name.into()); } else { fam.push(name.into()); }
                if !front { fonts.families.entry(FontFamily::Name("display".into())).or_default().push(name.into()); }
            }
        }
        // Windows 11's icon font, or Windows 10's with the same symbols
        if let Some(b) = ["SegoeIcons.ttf", "segmdl2.ttf"].iter().find_map(|f| std::fs::read(win.join(f)).ok()) {
            fonts.font_data.insert("icons".into(), Arc::new(egui::FontData::from_owned(b)));
            fonts.families.get_mut(&FontFamily::Name("icons".into())).unwrap().insert(0, "icons".into());
        }
        fonts.families.insert(FontFamily::Name("bold".into()), [fonts.font_data.contains_key("segoe-bold").then(|| "segoe-bold".into()), Some("poppins".into()), Some("Ubuntu-Light".into())].into_iter().flatten().collect());
        fonts.families.insert(FontFamily::Name("hand".into()), vec!["poppins".into(), "Ubuntu-Light".into()]);
        if let Some(b) = ["Inkfree.ttf", "segoepr.ttf"].iter().find_map(|f| std::fs::read(win.join(f)).ok()) {
            fonts.font_data.insert("hand".into(), Arc::new(egui::FontData::from_owned(b)));
            fonts.families.get_mut(&FontFamily::Name("hand".into())).unwrap().insert(0, "hand".into());
        }
        cc.egui_ctx.set_fonts(fonts);
        style(&cc.egui_ctx);
        let paths = Arc::new(launch::Paths::new());
        let recovered = multi::recover(&paths.data, &settings_file(&paths), pages::clips::engine::alive);
        let settings = load_settings(&paths);
        pages::set_mc(settings["gameVersion"].as_str().unwrap_or(""));
        let account = accounts::active(&paths.data);
        let shared = Arc::new(Mutex::new(Shared { state: State::Idle, log: VecDeque::new(), account: account.clone(), signing_in: false, toast: None, mods: None, mods_busy: false,
            settings_patch: vec![], skin: None, panos: vec![], pings: HashMap::new(), games: Default::default(), finished: vec![] }));
        match recovered { Ok(0) => {} Ok(n) => push_log(&shared, format!("[Orbit] recovered {n} session{} that ended with the PC or Orbit", if n == 1 { "" } else { "s" })), Err(e) => push_log(&shared, format!("[Orbit] could not recover a session: {e}")) }
        if paths.agent.is_none() { push_log(&shared, "[Orbit] stutter-agent.jar not found: the in-game HUD and menu theme are off".into()); }
        // background work: panoramas, skin, server pings, mod list (read-only)
        let ctx = cc.egui_ctx.clone();
        { let (sh, ctx) = (shared.clone(), ctx.clone());
          std::thread::spawn(move || {
            let imgs: Vec<egui::ColorImage> = PANOS.iter().filter_map(|b| image::load_from_memory(b).ok()).map(|i| { let i = i.to_rgba8(); egui::ColorImage::from_rgba_unmultiplied([i.width() as usize, i.height() as usize], i.as_raw()) }).collect();
            sh.lock().unwrap().panos = imgs;
            ctx.request_repaint();
        }); }
        // the skin loads on the first frame (App::ui sees the account for the first time: see load_skin)
        let servers = servers::list(&paths.instance.join("servers.dat"));
        for s in servers.iter().take(8) {
            let (sh, ctx, ip) = (shared.clone(), ctx.clone(), s.ip.clone());
            std::thread::spawn(move || { let n = servers::ping(&ip); sh.lock().unwrap().pings.insert(ip, n); ctx.request_repaint(); });
        }
        refresh_mods(paths.clone(), shared.clone(), settings["renderer"].as_str().unwrap_or("opengl").into(), settings["overrides"].as_object().cloned().unwrap_or_default(), ctx, false);
        // the game's files in memory and a fresh sign-in before Play is pressed: both used to make Play wait
        if std::env::var_os("ORBIT_SHOT").is_none() {
            let (paths, settings, sh) = (paths.clone(), settings.clone(), shared.clone());
            std::thread::spawn(move || { let _ = pages::fresh_account(&sh, &paths.data.join("account.bin")); launch::prefetch(&paths, &settings); });
        }
        { let (sh, data, ctx) = (shared.clone(), paths.data.clone(), cc.egui_ctx.clone());
          std::thread::spawn(move || match update::check(&data, false) {
            Ok(Some(m)) => { sh.lock().unwrap().toast = Some((m, Instant::now())); ctx.request_repaint(); }
            Ok(None) => {}
            Err(e) => push_log(&sh, format!("[Orbit] update: {e}")),
          }); }
        pages::start_priority_loop();
        let (_, month, _) = sys::today();
        let winter = month == 12 || month == 1;
        let (ranked, played) = (read_ranked(&paths), game_minutes(&paths));
        let foreign = Arc::new(std::sync::atomic::AtomicBool::new(!multi::markers(&paths.data, pid_alive).is_empty()));
        { let (f, data) = (Arc::downgrade(&foreign), paths.data.clone());
          std::thread::spawn(move || while let Some(f) = f.upgrade() { f.store(!multi::markers(&data, pid_alive).is_empty(), std::sync::atomic::Ordering::Relaxed); drop(f); std::thread::sleep(Duration::from_secs(3)); }); }
        App {
            foreign,
            page: std::env::var("ORBIT_PAGE").ok().and_then(|p| Page::from_id(&p)).unwrap_or(Page::Games),
            paths, settings, shared, server: String::new(), offline: false, bot: true, search: String::new(),
            icons: HashMap::new(), panos: vec![], pano_px: vec![], skin_tex: None, servers, ranked, ranked_at: Instant::now(), mem: sys::mem_mb(), mem_at: Instant::now(), winter, account_menu: std::env::var("ORBIT_ACCOUNT_MENU").is_ok(), // test hook: open the avatar popup
            more_menu: false, page_at: Instant::now(), wheel_pending: egui::Vec2::ZERO, more_anchor: 0.0, played, nav_n: Page::MAIN.len(), states: HashMap::new(),
            acct_seen: None,
            owner_pc: std::env::var("USERPROFILE").map(|h| std::path::Path::new(&h).join(".orbit-owner\\cape-signing-key.pem").exists()).unwrap_or(false),
        }
    }

    fn persist(&self) { pages::set_mc(self.settings["gameVersion"].as_str().unwrap_or("")); save_settings(&self.paths, &self.settings); }
    /// Page-owned state that lives as long as the app: `let st = app.state::<MyState>();`
    fn state<T: Default + 'static>(&mut self) -> &mut T {
        self.states.entry(std::any::TypeId::of::<T>()).or_insert_with(|| Box::new(T::default())).downcast_mut::<T>().unwrap()
    }
    fn toast(&self, msg: impl Into<String>) { self.shared.lock().unwrap().toast = Some((msg.into(), Instant::now())); }
    fn account(&self) -> Option<Value> { self.shared.lock().unwrap().account.clone() }
    fn go(&mut self, page: Page, ctx: &egui::Context) {
        if self.page != page { self.page_at = Instant::now(); }
        self.page = page; self.account_menu = false; self.more_menu = false;
        if page == Page::Mods { self.reload_mods(ctx); }
    }
    fn more_popup(&mut self, ctx: &egui::Context, full: Rect) {
        let mut go = None;
        egui::Area::new(egui::Id::unique("more")).fixed_pos(pos2(self.more_anchor - 190.0, full.top() + 54.0)).show(ctx, |ui| {
            egui::Frame::new().fill(GLASS_HI).stroke(Stroke::new(1.0, Color32::from_white_alpha(22))).corner_radius(CornerRadius::same(12)).inner_margin(Margin::same(6)).show(ui, |ui| {
                ui.set_width(190.0);
                for p in Page::MAIN[self.nav_n..].iter().copied().chain(Page::MORE).filter(|p| !matches!(p, Page::Tune | Page::Rebounce) && (*p != Page::Admin || self.owner_pc)) {
                    let (r, resp) = ui.allocate_exact_size(vec2(190.0, 34.0), Sense::click());
                    if resp.hovered() || self.page == p { ui.painter().rect_filled(r, CornerRadius::same(8), Color32::from_white_alpha(if self.page == p { 20 } else { 10 })); }
                    ui.painter().text(r.left_center() + vec2(12.0, 0.0), Align2::LEFT_CENTER, p.label(), FontId::proportional(14.0), if self.page == p { TEXT } else { MUTED });
                    if resp.clicked() { go = Some(p); }
                }
            });
        });
        if let Some(p) = go { self.go(p, ctx); }
    }
    fn renderer(&self) -> String { self.settings["renderer"].as_str().unwrap_or("opengl").to_string() }
    /// Running, launching, or a game an earlier Orbit window started is still up (it closes itself on Play).
    fn busy(&self) -> bool { self.foreign.load(std::sync::atomic::Ordering::Relaxed) || matches!(self.shared.lock().unwrap().state, State::Running | State::Busy(_)) }
    /// Play may start a game: nothing is launching, and no game runs unless "Allow more than one game" is on.
    fn can_play(&self) -> bool {
        let s = self.shared.lock().unwrap();
        !matches!(s.state, State::Busy(_)) && (s.games.count() == 0 || self.settings["allowMulti"] != false)
    }
    fn games_running(&self) -> usize { self.shared.lock().unwrap().games.count() }
    fn motion(&self) -> bool { self.settings["reduceMotion"] != true }

    /// Setups: the saved setups, creating "Default" from today's state the first time.
    fn setups(&mut self) -> Vec<String> {
        match setups::ensure_default(&self.paths.data, &self.paths.instance, &mut self.settings) {
            Ok(true) => self.persist(),
            Ok(false) => {}
            Err(e) => eprintln!("[Orbit] setups: {e}"),
        }
        setups::list(&self.paths.data)
    }
    /// Makes `name` the live setup. Only when no game runs (Orbit's or any other javaw): its files would be rewritten
    /// under it. true = switched or already active.
    fn use_setup(&mut self, name: &str, ctx: &egui::Context) -> bool {
        if self.settings["setup"].as_str() == Some(name) { return true; }
        let _pause = standby::pause();
        if self.games_running() > 0 || tasklist_has(&["/FI", "IMAGENAME eq javaw.exe"], "javaw.exe") { self.toast("Close Minecraft first: setups switch only while no game runs."); return false; }
        match setups::switch(&self.paths.data, &self.paths.instance, &mut self.settings, name) {
            Ok(_) => { self.persist(); self.reload_mods(ctx); self.toast(format!("Setup: {name}")); true }
            Err(e) => { self.toast(format!("Setup not switched: {e}")); false }
        }
    }

    fn reload_mods(&self, ctx: &egui::Context) {
        refresh_mods(self.paths.clone(), self.shared.clone(), self.renderer(), self.settings["overrides"].as_object().cloned().unwrap_or_default(), ctx.clone(), !self.busy());
    }

    /// Plays another instance (Modpacks/Speedrun): `prepare` installs its Minecraft + Fabric if missing.
    fn start_instance(&mut self, ctx: &egui::Context, alt: launch::Alt, prepare: Prepare) {
        if !self.can_play() { return; }
        let (p, s, sh, c, off) = (self.paths.clone(), self.settings.clone(), self.shared.clone(), ctx.clone(), self.offline);
        self.shared.lock().unwrap().state = State::Busy("Preparing".into());
        keep_game(std::thread::spawn(move || { standby::stop(); play(p, s, sh, c, off, String::new(), false, Some((alt, Some(prepare))), None) }), self);
    }

    fn start_game(&mut self, ctx: &egui::Context) {
        if !self.can_play() { return; }
        let (p, mut s, sh, c, off, srv, bot) = (self.paths.clone(), self.settings.clone(), self.shared.clone(), ctx.clone(), self.offline, self.server.trim().to_string(), self.bot);
        if pages::in_party(self) { s["closeOnLaunch"] = false.into(); } // the party lives in this window: minimise instead
        if standby::take(self, s["closeOnLaunch"] != false) { return; }
        self.shared.lock().unwrap().state = State::Busy("Preparing".into());
        keep_game(std::thread::spawn(move || { standby::stop(); play(p, s, sh, c, off, srv, bot, None, None) }), self);
    }

    fn sign_in(&self, ctx: &egui::Context) {
        { let mut s = self.shared.lock().unwrap(); if s.signing_in { return; } s.signing_in = true; }
        let (sh, dir, ctx) = (self.shared.clone(), self.paths.data.clone(), ctx.clone());
        std::thread::spawn(move || {
            let r = auth::login();
            let mut s = sh.lock().unwrap();
            s.signing_in = false;
            match r {
                Ok(a) => match accounts::add(&dir, &a) { // kept beside the other accounts, and made active
                    Ok(()) => { s.toast = Some((format!("Signed in as {}", a["profile"]["name"].as_str().unwrap_or("?")), Instant::now())); s.account = Some(a); }
                    Err(e) => s.toast = Some((format!("Signed in, but {e}"), Instant::now())),
                },
                Err(e) => s.toast = Some((e, Instant::now())),
            }
            ctx.request_repaint();
        });
    }
}

/// The avatar popup's account list (cached while it is open) and the Remove confirm.
#[derive(Default)]
struct AcctUi { list: Option<Vec<Value>>, for_id: String, arm: Option<(String, f64)> }

fn read_ranked(p: &launch::Paths) -> Value {
    std::fs::read_to_string(p.data.join("ranked.json")).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()).filter(|j| j["season"] == 2).unwrap_or(Value::Null)
}
/// Minutes in worlds and servers as the game itself counts them (Playtime.java): it also has sessions the launcher missed.
fn game_minutes(p: &launch::Paths) -> f64 {
    std::fs::read_to_string(p.data.join("playtime.json")).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()).and_then(|v| v["minutes"].as_f64()).unwrap_or(0.0)
}

fn style(ctx: &egui::Context) {
    ctx.set_visuals(egui::Visuals::dark());
    ctx.all_styles_mut(|s| {
        let v = &mut s.visuals;
        v.panel_fill = BG;
        v.window_fill = Color32::from_rgb(16, 18, 22);
        v.extreme_bg_color = Color32::from_rgba_premultiplied(6, 7, 9, 220);
        v.override_text_color = Some(TEXT);
        v.selection.bg_fill = Color32::from_rgba_unmultiplied(240, 243, 248, 40);
        v.selection.stroke = Stroke::new(1.0, ACCENT);
        v.hyperlink_color = ACCENT;
        for (w, fill) in [(&mut v.widgets.noninteractive, GLASS), (&mut v.widgets.inactive, Color32::from_rgba_premultiplied(34, 37, 44, 235)),
            (&mut v.widgets.hovered, Color32::from_rgba_premultiplied(46, 50, 59, 240)), (&mut v.widgets.active, Color32::from_rgba_premultiplied(58, 63, 74, 245)), (&mut v.widgets.open, GLASS_HI)] {
            w.bg_fill = fill;
            w.weak_bg_fill = fill;
            w.corner_radius = CornerRadius::same(RB.min(14));
            w.bg_stroke = Stroke::new(1.0, EDGE);
            w.fg_stroke.color = TEXT;
        }
        v.widgets.noninteractive.fg_stroke.color = MUTED;
        v.widgets.noninteractive.bg_stroke = Stroke::new(1.0, Color32::from_white_alpha(14));
        s.spacing.item_spacing = vec2(10.0, 8.0);
        s.spacing.button_padding = vec2(14.0, 7.0);
        s.spacing.interact_size.y = 30.0;
        s.text_styles.insert(egui::TextStyle::Body, FontId::proportional(14.5));
        s.text_styles.insert(egui::TextStyle::Button, FontId::proportional(14.0));
        s.text_styles.insert(egui::TextStyle::Small, FontId::proportional(12.0));
        s.text_styles.insert(egui::TextStyle::Heading, FontId::new(30.0, FontFamily::Name("display".into())));
    });
}







/// Test hook: ORBIT_SHOT=<png> saves the window's own picture after ORBIT_SHOT_AT seconds (4) and quits, so test
/// windows can stay off-screen (Windows never paints those for an outside screenshot tool).
fn self_shot(ctx: &egui::Context) {
    let Ok(out) = std::env::var("ORBIT_SHOT") else { return };
    let at = std::env::var("ORBIT_SHOT_AT").ok().and_then(|v| v.parse().ok()).unwrap_or(4.0);
    if ctx.input(|i| i.time) > at && ctx.data_mut(|d| !std::mem::replace(d.get_temp_mut_or_default::<bool>(egui::Id::unique("self-shot")), true)) {
        ctx.send_viewport_cmd(egui::ViewportCommand::Screenshot(egui::ScreenshotCallback::new(move |c| {
            let rgba: Vec<u8> = c.pixels().iter().flat_map(|p| p.to_array()).collect();
            if let Err(e) = image::save_buffer(&out, &rgba, c.size()[0] as u32, c.size()[1] as u32, image::ColorType::Rgba8) { eprintln!("shot: {e}"); }
            std::process::exit(0);
        })));
    }
    ctx.request_repaint();
}

/// Test hook: ORBIT_DO="5 click 170 360|6 drag 1060 190 930 200|7 type hello" does that, seconds after the start
/// (Windows delivers no made-up clicks to the off-screen window tests use).
fn do_steps(raw: &mut egui::RawInput) {
    if std::env::var_os("ORBIT_DO").is_none() { return; }
    static PLAN: std::sync::OnceLock<Mutex<(Instant, VecDeque<(f32, egui::Event)>)>> = std::sync::OnceLock::new();
    let mut plan = PLAN.get_or_init(|| {
        let mut q = VecDeque::new();
        for step in std::env::var("ORBIT_DO").unwrap_or_default().split('|') {
            let mut w = step.trim().splitn(3, ' ');
            let (Some(at), Some(what), Some(rest)) = (w.next().and_then(|t| t.parse::<f32>().ok()), w.next(), w.next()) else { continue };
            if what == "type" { for (i, c) in rest.chars().enumerate() { q.push_back((at + i as f32 * 0.02, egui::Event::Text(c.to_string()))); } continue; }
            let n: Vec<f32> = rest.split(' ').filter_map(|v| v.parse().ok()).collect();
            let (a, b) = (pos2(n[0], n[1]), if n.len() > 3 { pos2(n[2], n[3]) } else { pos2(n[0], n[1]) });
            let press = |pos, pressed| egui::Event::PointerButton { pos, button: egui::PointerButton::Primary, pressed, modifiers: Default::default() };
            q.push_back((at, egui::Event::PointerMoved(a)));
            q.push_back((at + 0.05, press(a, true)));
            if a != b { for i in 1..=10 { q.push_back((at + 0.08 + i as f32 * 0.03, egui::Event::PointerMoved(a.lerp(b, i as f32 / 10.0)))); } }
            q.push_back((at + if a != b { 0.45 } else { 0.12 }, press(b, false)));
        }
        Mutex::new((Instant::now(), q))
    }).lock().unwrap();
    let now = plan.0.elapsed().as_secs_f32();
    while plan.1.front().is_some_and(|e| e.0 <= now) { raw.events.push(plan.1.pop_front().unwrap().1); }
    if !plan.1.is_empty() { raw.focused = true; }
}

impl eframe::App for App {
    /// Smooth scrolling like the web Orbit: each mouse-wheel notch glides instead of jumping. Wheel deltas are
    /// held back and released with an exponential ease (~90% in 0.3 s). Trackpads and Ctrl+wheel (zoom) pass through.
    fn raw_input_hook(&mut self, ctx: &egui::Context, raw: &mut egui::RawInput) {
        do_steps(raw);
        if !self.motion() { return; }
        let mut mods = egui::Modifiers::NONE;
        raw.events.retain(|e| match e {
            egui::Event::MouseWheel { unit, delta, source, modifiers, .. } if !modifiers.ctrl && !modifiers.command && matches!(source, egui::MouseWheelSource::Unknown | egui::MouseWheelSource::Wheel) => {
                let k = match unit { egui::MouseWheelUnit::Point => 1.0, egui::MouseWheelUnit::Line => 48.0, egui::MouseWheelUnit::Page => 600.0 };
                self.wheel_pending += *delta * k;
                mods = *modifiers;
                false
            }
            _ => true,
        });
        if self.wheel_pending.length() < 0.3 { self.wheel_pending = egui::Vec2::ZERO; return; }
        let dt = raw.predicted_dt.clamp(1.0 / 240.0, 0.05);
        let f = 1.0 - (-dt * 7.5).exp();
        let mut step = self.wheel_pending * f;
        if self.wheel_pending.length() < 2.0 { step = self.wheel_pending; }
        self.wheel_pending -= step;
        raw.events.push(egui::Event::MouseWheel { unit: egui::MouseWheelUnit::Point, delta: step, phase: egui::TouchPhase::Move, source: egui::MouseWheelSource::Unknown, modifiers: mods });
        ctx.request_repaint();
    }

    fn ui(&mut self, ui: &mut egui::Ui, _frame: &mut eframe::Frame) {
        let ctx = ui.ctx().clone();
        self_shot(&ctx);
        if std::env::var_os("ORBIT_DO").is_some() { ctx.request_repaint_after(Duration::from_millis(100)); }
        // merge worker results
        {
            let mut sh = self.shared.lock().unwrap();
            let patches: Vec<_> = sh.settings_patch.drain(..).collect();
            let done: Vec<_> = sh.finished.drain(..).collect();
            if !done.is_empty() {
                match multi::record_file(&settings_file(&self.paths), &done) {
                    Ok(disk) => { for k in multi::RECORDED { self.settings[k] = disk[k].clone(); } for g in &done { multi::drop_part(&self.paths.data, g.3); } }
                    Err(e) => push_log_locked(&mut sh, format!("[Orbit] could not save the session: {e}")),
                }
            }
            if !patches.is_empty() { for (k, v) in patches { self.settings[k] = v; } save_settings(&self.paths, &self.settings); }
            if self.panos.is_empty() && !sh.panos.is_empty() {
                let imgs: Vec<_> = sh.panos.drain(..).collect();
                drop(sh);
                self.set_panos(&ctx, imgs, "pano");
                sh = self.shared.lock().unwrap();
            }
            if let Some((img, slim)) = sh.skin.take() {
                let face = skin::face(&img);
                let to = |i: &image::RgbaImage| egui::ColorImage::from_rgba_unmultiplied([i.width() as usize, i.height() as usize], i.as_raw());
                let legacy = false;
                self.skin_tex = Some((ctx.load_texture("skin", to(&img), egui::TextureOptions::NEAREST), ctx.load_texture("face", to(&face), egui::TextureOptions::NEAREST), slim, legacy));
            }
        }
        // a different account (start, sign-in, switch, removal): its skin, and pages that cached the old one start over
        let id = self.account().map(|a| a["profile"]["id"].as_str().unwrap_or("").to_string()).unwrap_or_default();
        if self.acct_seen.as_ref() != Some(&id) {
            if self.acct_seen.is_some() { pages::account_changed(self); }
            self.acct_seen = Some(id);
            load_skin(self.shared.clone(), self.paths.data.clone(), self.account(), ctx.clone());
        }
        standby::tick(self, &ctx);
        if self.mem_at.elapsed() > Duration::from_secs(2) { self.mem = sys::mem_mb(); self.mem_at = Instant::now(); }
        if self.ranked_at.elapsed() > Duration::from_secs(10) { self.ranked = read_ranked(&self.paths); self.played = game_minutes(&self.paths); self.ranked_at = Instant::now(); }
        let t = ctx.input(|i| i.time) as f32;
        let full = ui.max_rect();
        let anim = self.motion();

        self.paint_background(ui, full, t);

        let content = self.shell(ui, full);
        if self.winter { self.paint_lights(ui, full, full.top() + 60.0, t); }

        // ---- page
        // page change: fade + rise in over ~0.3 s (web page-fx), skipped with Reduce motion
        let k = (self.page_at.elapsed().as_secs_f32() / 0.3).min(1.0);
        let e = if self.motion() { 1.0 - (1.0 - k).powi(3) } else { 1.0 };
        let content = content.translate(egui::vec2(0.0, (1.0 - e) * 14.0));
        set_scroll_frac(&ctx, 0.0); // pages that scroll set it again (kit::scroll_progress)
        ui.scope_builder(egui::UiBuilder::new().max_rect(ui.max_rect()), |ui| {
            ui.multiply_opacity(e);
            pages::show(self, ui, content, t);
        });
        if e < 1.0 { ctx.request_repaint(); }

        if self.more_menu { self.more_popup(&ctx, full); }
        if self.account_menu { self.account_popup(&ctx, full); } else { self.state::<AcctUi>().list = None; }
        pages::party_tick(self, &ctx);
        pages::clips_tick(self);
        pages::party_popup(self, &ctx);
        // test hook: ORBIT_AUTOPLAY=1 presses Play once, 2 s after start (ORBIT_AUTOPLAY_OFFLINE=1 forces Offline).
        // It starts the game straight away: the booster and pack questions need someone to answer them.
        {
            static AUTOPLAYED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
            if std::env::var("ORBIT_AUTOPLAY").as_deref() == Ok("1") && !AUTOPLAYED.load(std::sync::atomic::Ordering::SeqCst) {
                if t < 2.0 { ctx.request_repaint_after(Duration::from_millis(250)); }
                else {
                    AUTOPLAYED.store(true, std::sync::atomic::Ordering::SeqCst);
                    if std::env::var("ORBIT_AUTOPLAY_OFFLINE").as_deref() == Ok("1") { self.offline = true; }
                    push_log(&self.shared, format!("[Orbit] test: ORBIT_AUTOPLAY pressed Play ({})", if self.offline { "offline" } else { "Microsoft" }));
                    self.start_game(&ctx);
                }
            }
        }

        // ---- toast
        let toast = self.shared.lock().unwrap().toast.clone();
        if let Some((msg, at)) = toast {
            if at.elapsed() < Duration::from_secs(5) {
                egui::Area::new(egui::Id::unique("toast")).anchor(Align2::CENTER_BOTTOM, vec2(0.0, -26.0)).show(&ctx, |ui| {
                    egui::Frame::new().fill(GLASS_HI).stroke(Stroke::new(1.0, Color32::from_white_alpha(20))).corner_radius(CornerRadius::same(12)).inner_margin(Margin::symmetric(18, 12))
                        .show(ui, |ui| { ui.set_max_width(420.0); ui.label(msg); });
                });
                ctx.request_repaint_after(Duration::from_millis(500));
            } else { self.shared.lock().unwrap().toast = None; }
        }
        // Animate (panorama pan, snow, lights) only while Orbit is the window in use and no game is running, like the web
        // pausing behind the game; otherwise the last frame stays up and nothing redraws until input arrives.
        let focused = ctx.input(|i| i.viewport().focused.unwrap_or(true));
        if anim && focused && !self.busy() { ctx.request_repaint_after(Duration::from_millis(16)); }
    }
}


impl App {
    /// Today's frame: the top nav and the slim side rail. Returns where the page goes.
    fn shell(&mut self, ui: &mut egui::Ui, full: Rect) -> Rect {
        let ctx = ui.ctx().clone();
        // ---- nav bar
        let nav = Rect::from_min_size(full.min, vec2(full.width(), 58.0));
        let drag = ui.interact(nav, ui.scope_id().with("drag"), Sense::click_and_drag());
        if drag.drag_started() { ctx.send_viewport_cmd(egui::ViewportCommand::StartDrag); }
        if drag.double_clicked() { let m = ctx.input(|i| i.viewport().maximized.unwrap_or(false)); ctx.send_viewport_cmd(egui::ViewportCommand::Maximized(!m)); }
        ui.scope_builder(egui::UiBuilder::new().max_rect(nav.shrink2(vec2(18.0, 0.0))).layout(Layout::left_to_right(Align::Center)), |ui| {
            ui.add(egui::Image::from_bytes("bytes://logo.png", LOGO).fit_to_exact_size(vec2(26.0, 26.0)));
            ui.label(RichText::new("O R B I T").font(display(14.0)).color(TEXT));
            ui.add_space(26.0);
            // a narrow window: less padding first, then the last tabs move into More (148 = party button, minimise, close)
            let w = |s: &str| ui.painter().layout_no_wrap(s.into(), FontId::proportional(14.0), TEXT).size().x;
            let (tabs, more, gap) = (Page::MAIN.map(|p| w(p.label())), w("More") + 38.0, ui.spacing().item_spacing.x);
            let fits = |n: usize, pad: f32| tabs[..n].iter().map(|t| t + pad + gap).sum::<f32>() + more <= ui.available_width() - 148.0;
            let pad = [24.0, 20.0, 16.0].into_iter().find(|p| fits(tabs.len(), *p)).unwrap_or(20.0);
            self.nav_n = (1..=tabs.len()).rev().find(|n| fits(*n, pad)).unwrap_or(1);
            for page in Page::MAIN.into_iter().take(self.nav_n) {
                if nav_tab(ui, page.label(), self.page == page, pad) { self.go(page, &ctx); }
            }
            let in_more = !Page::MAIN[..self.nav_n].contains(&self.page) && !matches!(self.page, Page::Tune | Page::Rebounce);
            let more = nav_more(ui, in_more || self.more_menu);
            if more { self.more_menu = !self.more_menu; self.account_menu = false; }
            self.more_anchor = ui.min_rect().right();
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                ui.spacing_mut().item_spacing.x = 4.0;
                for close in [true, false] {
                    let (b, resp) = ui.allocate_exact_size(vec2(34.0, 30.0), Sense::click());
                    if resp.hovered() { ui.painter().rect_filled(b, CornerRadius::same(8), Color32::from_white_alpha(14)); }
                    let (c, st) = (b.center(), Stroke::new(1.3, if resp.hovered() { TEXT } else { MUTED }));
                    if close { ui.painter().line_segment([c + vec2(-5.0, -5.0), c + vec2(5.0, 5.0)], st); ui.painter().line_segment([c + vec2(5.0, -5.0), c + vec2(-5.0, 5.0)], st); }
                    else { ui.painter().line_segment([c + vec2(-5.0, 0.0), c + vec2(5.0, 0.0)], st); }
                    if resp.clicked() { ctx.send_viewport_cmd(if close { egui::ViewportCommand::Close } else { egui::ViewportCommand::Minimized(true) }); }
                }
                ui.add_space(8.0);
                ui.add_space(4.0);
                pages::party_dock(self, ui);
            });
        });
        // ---- slim side rail: Tune, LiquidRebounce, and your profile (skin face) at the bottom
        const RAIL: f32 = 58.0;
        let side = Rect::from_min_max(pos2(full.left(), full.top() + 58.0), pos2(full.left() + RAIL, full.bottom()));
        let mut go = None;
        for (i, page) in [Page::Tune, Page::Rebounce].into_iter().enumerate() {
            let r = Rect::from_center_size(pos2(side.center().x, side.top() + 34.0 + i as f32 * 52.0), vec2(42.0, 42.0));
            let resp = ui.interact(r, ui.scope_id().with(("rail", i)), Sense::click()).on_hover_text(page.label());
            let sel = self.page == page;
            let h = ctx.animate_bool_with_time(resp.id, sel || resp.hovered(), 0.12);
            ui.painter().rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha((6.0 + h * if sel { 16.0 } else { 9.0 }) as u8));
            let col = if sel { TEXT } else { MUTED };
            let (c, st) = (r.center(), Stroke::new(1.6, col));
            if page == Page::Tune {   // three sliders
                for (k, x) in [(-6.0f32, 3.0f32), (0.0, -4.0), (6.0, 1.0)] {
                    ui.painter().line_segment([c + vec2(-9.0, k), c + vec2(9.0, k)], st);
                    ui.painter().circle_filled(c + vec2(x * 1.6, k), 2.6, col);
                }
            } else {   // a bolt: LiquidRebounce boosts the PC
                let pts = [c + vec2(2.0, -10.0), c + vec2(-5.0, 1.0), c + vec2(0.5, 1.0), c + vec2(-2.0, 10.0), c + vec2(5.0, -1.5), c + vec2(-0.5, -1.5), c + vec2(2.0, -10.0)];
                ui.painter().add(egui::Shape::line(pts.to_vec(), st));
            }
            if sel { ui.painter().rect_filled(Rect::from_min_size(pos2(side.left() + 2.0, r.center().y - 8.0), vec2(2.5, 16.0)), CornerRadius::same(2), ACCENT); }
            if resp.clicked() { go = Some(page); }
        }
        if let Some(p) = go { self.go(p, &ctx); }
        {
            let r = Rect::from_center_size(pos2(side.center().x, side.bottom() - 30.0), vec2(40.0, 40.0));
            let name = self.account().and_then(|a| a["profile"]["name"].as_str().map(str::to_string)).unwrap_or_else(|| "Sign in".into());
            let resp = ui.interact(r, ui.scope_id().with("rail-acct"), Sense::click()).on_hover_text(format!("{name}  ·  switch account"));
            let h = ctx.animate_bool_with_time(resp.id, resp.hovered() || self.account_menu, 0.12);
            ui.painter().rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha((14.0 + h * 12.0) as u8));
            if let Some((_, f, _, _)) = &self.skin_tex {
                ui.painter().image(f.id(), r.shrink(7.0), Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)), Color32::WHITE);
            }
            if resp.clicked() { self.account_menu = !self.account_menu; self.more_menu = false; }
        }
        Rect::from_min_max(pos2(full.left() + 58.0 + 14.0, full.top() + 84.0), pos2(full.right() - 28.0, full.bottom() - 20.0))
    }
    /// The backdrop's panorama faces: textures, plus 96 px copies for pano_at.
    fn set_panos(&mut self, ctx: &egui::Context, imgs: Vec<egui::ColorImage>, name: &str) {
        self.pano_px = imgs.iter().map(|im| {
            let n = 96usize;
            let [w, h] = im.resolution();
            egui::ColorImage::new([n, n], (0..n * n).map(|k| im.pixels()[(k / n * h / n) * w + (k % n) * w / n]).collect())
        }).collect();
        self.panos = imgs.into_iter().enumerate().map(|(i, im)| ctx.load_texture(format!("{name}{i}"), im, egui::TextureOptions::LINEAR)).collect();
    }
    /// The panorama colour painted at screen point `at` right now (same layout and pan as paint_background).
    fn pano_at(&self, ctx: &egui::Context, at: Pos2) -> Option<Color32> {
        if self.pano_px.is_empty() { return None; }
        let full = ctx.content_rect();
        let t = ctx.input(|i| i.time) as f32;
        let side = full.height().max(full.width() / 2.0);
        let speed = if self.motion() && matches!(self.page, Page::Play | Page::Games) { 6.0 } else { 0.0 };
        let span = side * self.pano_px.len() as f32;
        let u = at.x - (full.left() - (t * speed) % span);
        let face = &self.pano_px[(u / side).floor().max(0.0) as usize % self.pano_px.len()];
        let [fw, fh] = face.resolution();
        let fx = (u.rem_euclid(side) / side * fw as f32) as i32;
        let fy = ((at.y - (full.center().y - side / 2.0)) / side * fh as f32) as i32;
        // a 3x3 average, so one odd pixel doesn't decide
        let (mut r, mut g, mut b, mut n) = (0u32, 0u32, 0u32, 0u32);
        for dy in -1..=1 { for dx in -1..=1 {
            let (x, y) = (fx + dx, fy + dy);
            if x < 0 || y < 0 || x >= fw as i32 || y >= fh as i32 { continue; }
            let c = face.pixels()[y as usize * fw + x as usize];
            r += c.r() as u32; g += c.g() as u32; b += c.b() as u32; n += 1;
        } }
        (n > 0).then(|| Color32::from_rgb((r / n) as u8, (g / n) as u8, (b / n) as u8))
    }

    fn paint_background(&self, ui: &egui::Ui, full: Rect, t: f32) {
        let p = ui.painter();
        p.rect_filled(full, CornerRadius::ZERO, BG);
        self.paint_world(p, full, t, match self.page { Page::Play => 180, Page::Games => 95, _ => 70 });
        if self.page == Page::Play { // blue night, deep behind the words
            const NIGHT: Color32 = Color32::from_rgb(8, 12, 28);
            grad(p, Rect::from_min_size(full.min, vec2(full.width() * 0.62, full.height())), NIGHT.gamma_multiply(0.86), Color32::TRANSPARENT, false);
            grad(p, Rect::from_min_max(pos2(full.left(), full.bottom() - 260.0), full.max), Color32::TRANSPARENT, NIGHT.gamma_multiply(0.80), true);
        }
        grad(p, Rect::from_min_size(full.min, vec2(full.width(), 140.0)), Color32::from_black_alpha(200), Color32::TRANSPARENT, true);
        grad(p, Rect::from_min_max(pos2(full.left(), full.bottom() - 200.0), full.max), Color32::TRANSPARENT, Color32::from_black_alpha(190), true);
        if self.page != Page::Play { page_glow(p, full, scroll_frac(ui.ctx())); } // web page-fx .page-glow
        self.paint_snow(p, full, t);
    }
    /// The four side faces of the panorama, stitched and slowly panned over `full`, like the title screen.
    fn paint_world(&self, p: &egui::Painter, full: Rect, t: f32, tint: u8) {
        if self.panos.is_empty() { return; }
        let side = full.height().max(full.width() / 2.0);
        let speed = if self.motion() && matches!(self.page, Page::Play | Page::Games) { 6.0 } else { 0.0 };
        let span = side * self.panos.len() as f32;
        let mut x = full.left() - (t * speed) % span;
        let mut i = 0usize;
        while x < full.right() {
            if x + side > full.left() {
                let tex = &self.panos[i % self.panos.len()];
                p.image(tex.id(), Rect::from_min_size(pos2(x, full.center().y - side / 2.0), vec2(side, side)), Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)), Color32::from_gray(tint));
            }
            x += side;
            i += 1;
        }
    }
    fn paint_snow(&self, p: &egui::Painter, full: Rect, t: f32) {
        if !self.winter || !self.motion() { return; }
        let words = !matches!(self.page, Page::Play | Page::Winter);   // bright flakes between letters made the other pages hard to read
        for i in 0..80u32 {
            let speed = 18.0 + hash(i) * 26.0;
            let h = full.height() + 20.0;
            let y = full.top() - 10.0 + (hash(i + 500) * h + t * speed) % h;
            let x = full.left() + hash(i + 900) * full.width() + (t * 0.6 + i as f32).sin() * 14.0;
            let r = 1.0 + hash(i + 1300) * 1.8;
            p.circle_filled(pos2(x, y), r, Color32::from_white_alpha(((120.0 + hash(i + 77) * 110.0) * if words { 0.28 } else { 1.0 }) as u8));
        }
    }

    /// The string of Christmas lights under the nav (gold, green, blue, white, pink; no red).
    fn paint_lights(&self, ui: &egui::Ui, full: Rect, y0: f32, t: f32) {
        let p = ui.painter();
        let hooks = ((full.width() / 120.0) as i32).max(4);
        let seg = full.width() / hooks as f32;
        let wire = |x: f32| { let u = ((x - full.left()) % seg) / seg; y0 + 8.0 * 4.0 * u * (1.0 - u) };
        let pts: Vec<Pos2> = (0..=(full.width() as i32 / 6)).map(|k| { let x = full.left() + k as f32 * 6.0; pos2(x, wire(x)) }).collect();
        p.add(egui::Shape::line(pts, Stroke::new(1.0, Color32::from_rgba_unmultiplied(70, 76, 66, 200))));
        let colors = [Color32::from_rgb(255, 205, 110), Color32::from_rgb(120, 230, 150), Color32::from_rgb(120, 175, 255), Color32::from_rgb(245, 245, 255), Color32::from_rgb(255, 160, 210)];
        let n = (full.width() / 31.0) as i32;
        for k in 0..n {
            let x = full.left() + 14.0 + k as f32 * 31.0;
            let c = colors[k as usize % colors.len()];
            let tw = if self.motion() { 0.55 + 0.45 * (t * 1.7 + k as f32 * 1.9).sin().max(-0.4) } else { 0.9 };
            let at = pos2(x, wire(x) + 4.0);
            p.circle_filled(at, 7.0, c.gamma_multiply(0.18 * tw));
            p.circle_filled(at, 2.6, c.gamma_multiply(0.45 + 0.55 * tw));
        }
    }

    fn account_popup(&mut self, ctx: &egui::Context, full: Rect) {
        let signing = self.shared.lock().unwrap().signing_in;
        let now = ctx.input(|i| i.time);
        // the list (DPAPI-opened once per popup open, not every frame); ORBIT_ACCOUNTS_DEMO=1 shows fake extra accounts
        // and never touches the store
        let demo = std::env::var("ORBIT_ACCOUNTS_DEMO").as_deref() == Ok("1");
        let cur = self.account();
        let cur_id = cur.as_ref().map(|a| a["profile"]["id"].as_str().unwrap_or("").to_string()).unwrap_or_default();
        let data = self.paths.data.clone();
        let st = self.state::<AcctUi>();
        if st.list.is_none() || st.for_id != cur_id {
            st.for_id = cur_id.clone();
            st.list = Some(if demo {
                let me = cur.clone().unwrap_or(json!({ "profile": { "id": "", "name": "Player" } }));
                vec![me, json!({ "profile": { "id": "069a79f4-44e9-4726-a5be-fca90e38aaf5", "name": "Notch" } }), json!({ "profile": { "id": "853c80ef-3c37-49fd-aa49-938b674adae6", "name": "jeb_" } })]
            } else { accounts::list(&data) });
        }
        let list = st.list.clone().unwrap_or_default();
        let armed = st.arm.clone().filter(|(_, at)| now - at < 3.0).map(|(id, _)| id);
        enum Act { Switch(String), Remove(String), Arm(String), Add }
        let mut act = None;
        let mut faces = Vec::new();
        for a in &list {
            let id = a["profile"]["id"].as_str().unwrap_or("").to_string();
            let tex = if id == cur_id && !demo || demo && std::ptr::eq(a, &list[0]) { self.skin_tex.as_ref().map(|t| t.1.id()) }
                else { pages::head(self, ctx, if id.is_empty() { a["profile"]["name"].as_str().unwrap_or("") } else { &id }) };
            faces.push(tex);
        }
        let shown_cur = if demo { list.first().map(|a| a["profile"]["id"].as_str().unwrap_or("").to_string()).unwrap_or_default() } else { cur_id.clone() };
        egui::Area::new(egui::Id::unique("acct")).pivot(Align2::LEFT_BOTTOM).fixed_pos(pos2(full.left() + 64.0, full.bottom() - 10.0)).order(egui::Order::Foreground).show(ctx, |ui| {
            egui::Frame::new().fill(Color32::from_rgba_unmultiplied(17, 19, 24, 250)).shadow(egui::Shadow { offset: [0, 10], blur: 30, spread: 0, color: Color32::from_black_alpha(110) }).stroke(Stroke::new(1.0, Color32::from_white_alpha(22))).corner_radius(CornerRadius::same(14)).inner_margin(Margin::same(8)).show(ui, |ui| {
                ui.set_width(270.0);
                ui.spacing_mut().item_spacing.y = 2.0;
                ui.add_space(4.0);
                ui.horizontal(|ui| { ui.add_space(8.0); ui.label(RichText::new("ACCOUNTS").size(11.0).color(MUTED).strong()); });
                ui.add_space(4.0);
                if list.is_empty() {
                    ui.horizontal(|ui| { ui.add_space(8.0); ui.label(RichText::new("Not signed in. Cracked mode still works.").size(12.5).color(DIM)); });
                    ui.add_space(6.0);
                }
                for (a, face) in list.iter().zip(&faces) {
                    let id = a["profile"]["id"].as_str().unwrap_or("").to_string();
                    let name = a["profile"]["name"].as_str().unwrap_or("?");
                    let on = id == shown_cur;
                    let (r, resp) = ui.allocate_exact_size(vec2(270.0, 50.0), Sense::click());
                    let p = ui.painter();
                    let hov = resp.hovered();
                    if on || hov { p.rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha(if on { 16 } else { 9 })); }
                    if on { p.rect_filled(Rect::from_min_size(r.min + vec2(0.0, 13.0), vec2(2.5, 24.0)), CornerRadius::same(1), ACCENT); }
                    let fr = Rect::from_min_size(pos2(r.left() + 12.0, r.center().y - 15.0), vec2(30.0, 30.0));
                    p.rect_filled(fr.expand(1.0), CornerRadius::same(7), Color32::from_white_alpha(18));
                    match face {
                        Some(t) => { p.image(*t, fr, Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)), Color32::WHITE); }
                        None => { p.text(fr.center(), Align2::CENTER_CENTER, name.chars().next().unwrap_or('?').to_uppercase().to_string(), FontId::proportional(14.0), MUTED); }
                    }
                    p.text(pos2(fr.right() + 12.0, r.center().y - 8.0), Align2::LEFT_CENTER, name, FontId::proportional(14.0), if on { TEXT } else { Color32::from_gray(210) });
                    p.text(pos2(fr.right() + 12.0, r.center().y + 9.0), Align2::LEFT_CENTER, if on { "Active · Microsoft" } else { "Microsoft" }, FontId::proportional(11.5), if on { GOOD } else { DIM });
                    // right side: a check on the active one; Remove (click twice) on hover
                    let rm = Rect::from_center_size(pos2(r.right() - 34.0, r.center().y), vec2(58.0, 24.0));
                    let rm_resp = ui.interact(rm, ui.scope_id().with(("rm", &id)), Sense::click());
                    let is_armed = armed.as_deref() == Some(id.as_str());
                    if hov || rm_resp.hovered() || is_armed {
                        let p = ui.painter();
                        let txt = if is_armed { "Sure?" } else { "Remove" };
                        p.rect_filled(rm, CornerRadius::same(7), Color32::from_white_alpha(if rm_resp.hovered() || is_armed { 22 } else { 10 }));
                        p.text(rm.center(), Align2::CENTER_CENTER, txt, FontId::proportional(11.5), if rm_resp.hovered() || is_armed { TEXT } else { MUTED });
                    } else if on {
                        let c = pos2(r.right() - 20.0, r.center().y);
                        ui.painter().add(egui::Shape::line(vec![c + vec2(-5.0, 0.0), c + vec2(-1.5, 3.5), c + vec2(5.0, -4.0)], Stroke::new(1.6, ACCENT)));
                    }
                    if rm_resp.clicked() { act = Some(if is_armed { Act::Remove(id.clone()) } else { Act::Arm(id.clone()) }); }
                    else if resp.clicked() && !on { act = Some(Act::Switch(id.clone())); }
                }
                ui.add_space(4.0);
                let (sep, _) = ui.allocate_exact_size(vec2(270.0, 1.0), Sense::hover());
                ui.painter().rect_filled(sep.shrink2(vec2(8.0, 0.0)), CornerRadius::ZERO, Color32::from_white_alpha(16));
                ui.add_space(4.0);
                let (r, resp) = ui.allocate_exact_size(vec2(270.0, 42.0), Sense::click());
                let p = ui.painter();
                if resp.hovered() && !signing { p.rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha(9)); }
                let c = pos2(r.left() + 27.0, r.center().y);
                p.circle_stroke(c, 11.0, Stroke::new(1.0, Color32::from_white_alpha(60)));
                let col = if signing { DIM } else { TEXT };
                p.line_segment([c + vec2(-4.5, 0.0), c + vec2(4.5, 0.0)], Stroke::new(1.4, col));
                p.line_segment([c + vec2(0.0, -4.5), c + vec2(0.0, 4.5)], Stroke::new(1.4, col));
                let label = if signing { "Waiting for Microsoft…" } else if list.is_empty() { "Sign in with Microsoft" } else { "Add account" };
                p.text(pos2(r.left() + 54.0, r.center().y), Align2::LEFT_CENTER, label, FontId::proportional(14.0), col);
                if resp.clicked() && !signing { act = Some(Act::Add); }
            });
        });
        if armed.is_some() { ctx.request_repaint_after(Duration::from_millis(500)); }
        let Some(act) = act else { return };
        let busy = matches!(self.shared.lock().unwrap().state, State::Busy(_)); // running games keep their own account
        let st = self.state::<AcctUi>();
        match act {
            Act::Arm(id) => st.arm = Some((id, now)),
            Act::Add => if demo { self.toast("Demo: sign-in is off in ORBIT_ACCOUNTS_DEMO.") } else { self.sign_in(ctx) },
            _ if busy => self.toast("Wait for the game to finish starting."),
            Act::Switch(id) if demo => { let l = st.list.as_mut().unwrap(); if let Some(i) = l.iter().position(|a| a["profile"]["id"] == id.as_str()) { let a = l.remove(i); l.insert(0, a); } }
            Act::Remove(id) if demo => { st.arm = None; st.list.as_mut().unwrap().retain(|a| a["profile"]["id"] != id.as_str()); }
            Act::Switch(id) => {
                st.list = None;
                match accounts::switch(&data, &id) {
                    Ok(Some(a)) => { self.toast(format!("Playing as {}", a["profile"]["name"].as_str().unwrap_or("?"))); self.shared.lock().unwrap().account = Some(a); }
                    Ok(None) => self.toast("That account is no longer signed in here."),
                    Err(e) => self.toast(format!("Could not switch accounts: {e}")),
                }
            }
            Act::Remove(id) => {
                st.list = None; st.arm = None;
                match accounts::remove(&data, &id) {
                    Ok(next) => {
                        self.toast(match &next { Some(a) => format!("Removed. Playing as {}", a["profile"]["name"].as_str().unwrap_or("?")), None => "Signed out.".into() });
                        self.shared.lock().unwrap().account = next;
                    }
                    Err(e) => self.toast(format!("Could not remove the account: {e}")),
                }
            }
        }
    }

}




fn main() -> eframe::Result {
    // `orbit.exe --print-launch [name]`: the offline java command line, without starting anything (for checks).
    let argv: Vec<String> = std::env::args().collect();
    if argv.get(1).is_some_and(|a| a == "--print-launch") {
        let p = launch::Paths::new();
        let name = argv.get(2).cloned().unwrap_or("Player".into());
        let acc = launch::Account { uuid: launch::offline_uuid(&name), name, token: "0".into(), kind: "legacy", xuid: "0".into() };
        match launch::build_launch(&p, &acc, &load_settings(&p), "", true) {
            Ok(l) => { println!("{}", l.java.display()); for a in l.args { println!("{a}"); } }
            Err(e) => println!("ERROR {e}"),
        }
        return Ok(());
    }
    // `orbit.exe --clip-test [secs]`: the clip engine alone, no window: waits for Minecraft, buffers, clips once, prints.
    // `orbit.exe --update-check`: one update check, printed (tests the feed, the exe and the agent update).
    if argv.get(1).is_some_and(|a| a == "--version") { println!("{}", update::VERSION); return Ok(()); }
    if argv.get(1).is_some_and(|a| a == "--update-check") {
        println!("{:?}", update::check(&launch::Paths::new().data, true));
        return Ok(());
    }
    // `orbit.exe --clips [--parent PID]`: web Orbit's clip helper: the recorder + studio, no window; ends with its parent.
    // `orbit.exe --open-clips`: opens the studio (a running helper's, else becomes the helper itself).
    if argv.get(1).is_some_and(|a| a == "--clips" || a == "--open-clips") {
        use pages::clips::{engine, viewer};
        let parent: Option<u32> = argv.iter().position(|a| a == "--parent").and_then(|i| argv.get(i + 1)).and_then(|p| p.parse().ok());
        if argv[1] == "--open-clips" {
            if let Some(u) = viewer::running_url() { viewer::open_url(&u); return Ok(()); }
        }
        if let Some(n) = argv.iter().position(|a| a == "--name").and_then(|i| argv.get(i + 1)) { *viewer::PLAYER.lock().unwrap() = n.clone(); }
        let _ = engine::engine();
        let u = viewer::url("");
        if argv[1] == "--open-clips" { viewer::open_url(&u); }
        loop {
            std::thread::sleep(std::time::Duration::from_secs(2));
            if parent.is_some_and(|p| !engine::alive(p)) { return Ok(()); }
        }
    }
    // `orbit.exe --studio`: only the clip studio's local server; prints its address (tests).
    if argv.get(1).is_some_and(|a| a == "--studio") {
        println!("{}", pages::clips::viewer::url(argv.get(2).map(|s| s.as_str()).unwrap_or("")));
        loop { std::thread::sleep(std::time::Duration::from_secs(3600)); }
    }
    if argv.get(1).is_some_and(|a| a == "--clip-test") {
        pages::clips::engine::clip_test(argv.get(2).and_then(|s| s.parse().ok()).unwrap_or(10.0), argv.get(3).is_some_and(|a| a == "restart"));
        return Ok(());
    }
    if std::env::var("ORBIT_NO_FOCUS").is_err() && !sys::single_instance() { return Ok(()); } // test runs may overlap
    let icon = eframe::icon_data::from_png_bytes(LOGO).ok();
    let mut vp = egui::ViewportBuilder::default().with_title("Orbit").with_inner_size([1200.0, 740.0]).with_min_inner_size([1000.0, 640.0]).with_decorations(false);
    if let Some(i) = icon { vp = vp.with_icon(Arc::new(i)); }
    if let Some((w, h)) = std::env::var("ORBIT_SIZE").ok().and_then(|s| { let (w, h) = s.split_once('x')?; Some((w.parse::<f32>().ok()?, h.parse::<f32>().ok()?)) }) { vp = vp.with_inner_size([w, h]); } // test hook: 1000x640
    if std::env::var("ORBIT_NO_FOCUS").is_ok() { vp = vp.with_active(false).with_position([-4000.0, -4000.0]).with_taskbar(false); } // test runs: off-screen, no focus, no taskbar (he may be gaming)
    let r = eframe::run_native("Orbit", eframe::NativeOptions { viewport: vp, centered: std::env::var("ORBIT_NO_FOCUS").is_err() /* centring would pull a test window back onto the screen */, ..Default::default() }, Box::new(|cc| Ok(Box::new(App::new(cc)))));
    standby::stop();   // never shown: gone with the window
    // The window is closed. A game still running keeps this process alive, windowless, until it exits, so its
    // playtime, history and media loop are still recorded; settings the closed UI could not apply are saved here.
    let games: Vec<_> = GAME.lock().unwrap().drain(..).collect();
    if games.iter().any(|g| !g.0.is_finished()) { sys::release_instance(); }
    let mut keep = None;
    for (h, sh, paths) in games { let _ = h.join(); keep = Some((sh, paths)); }
    if let Some((sh, paths)) = keep {
        let (patches, done): (Vec<_>, Vec<_>) = { let mut s = sh.lock().unwrap(); (s.settings_patch.drain(..).collect(), s.finished.drain(..).collect()) };
        if !done.is_empty() && multi::record_file(&settings_file(&paths), &done).is_ok() { for g in &done { multi::drop_part(&paths.data, g.3); } }
        if !patches.is_empty() { let _ = multi::patch_file(&settings_file(&paths), &patches); }
    }
    update::apply();
    r
}

/// Every game thread this process started, for main to wait on after the window closes.
static GAME: Mutex<Vec<(std::thread::JoinHandle<()>, Arc<Mutex<Shared>>, Arc<launch::Paths>)>> = Mutex::new(Vec::new());
fn keep_game(h: std::thread::JoinHandle<()>, app: &App) {
    let mut g = GAME.lock().unwrap();
    g.retain(|x| !x.0.is_finished());
    g.push((h, app.shared.clone(), app.paths.clone()));
}

#[cfg(test)]
mod tests {
    #[test]
    fn close_waits_for_a_launch_in_progress() {
        use std::cell::Cell;
        let (t, launching_until) = (Cell::new(0), 10);
        // window up at tick 3, another launch busy until tick 10: hides at 10, not before
        assert!(super::wait_to_hide(|| true, || t.get() >= 3, || t.get() < launching_until, || t.set(t.get() + 1)));
        assert_eq!(t.get(), 10);
        // the game exits while waiting: never hides
        let t = Cell::new(0);
        assert!(!super::wait_to_hide(|| t.get() < 5, || false, || true, || t.set(t.get() + 1)));
        // window never shows: gives up waiting for it after ~90 s, then hides
        let t = Cell::new(0);
        assert!(super::wait_to_hide(|| true, || false, || false, || t.set(t.get() + 1)));
        assert_eq!(t.get(), 172);
    }

    #[test]
    fn calendar() {
        let z = crate::kit::days_from_civil(2026, 12, 11);
        assert_eq!(crate::kit::day_key(z), "2026-12-11");
        assert_eq!(crate::kit::day_key(z - 11), "2026-11-30");
        assert_eq!((z + 3).rem_euclid(7), 4); // Friday (0 = Monday)
    }
}

#[cfg(test)]
mod launch_time {
    use super::*;
    /// How long the steps between Play and Java take on this PC. Reads only: nothing is renamed or written.
    /// cargo test --release launch_time -- --ignored --nocapture
    #[test]
    #[ignore]
    fn steps_before_java() {
        let (p, s) = (launch::Paths::new(), load_settings(&launch::Paths::new()));
        let mc = s["gameVersion"].as_str().unwrap_or("1.21.11").to_string();
        let none = Default::default();
        let time = |name: &str, f: &mut dyn FnMut()| { let t = Instant::now(); f(); println!("{name:<44} {:>6} ms", t.elapsed().as_millis()); };
        time("before: tasklist.exe", &mut || { tasklist_has(&["/FI", "IMAGENAME eq Lunar Client.exe"], "Lunar Client.exe"); });
        time("now:    process list from Windows", &mut || { pages::processes(); });
        time("before: ask Fabric for its newest loader", &mut || { install::latest_loader(&mc); });
        time("now:    is everything installed", &mut || assert_eq!(install::ensure(&p, &mc, "", &|_| {}), Ok(false)));
        for n in ["mods, first look", "mods, again"] { time(n, &mut || { mods::apply_renderer(&p.mods(), &p.instance, "opengl", s["overrides"].as_object().unwrap_or(&none), false); }); }
        time("before: read every mod's info 4 times", &mut || for _ in 0..4 { for e in std::fs::read_dir(p.mods()).unwrap().flatten() { mods::read_entry(&e.path(), "fabric.mod.json"); } });
        time("now:    the same from memory", &mut || for _ in 0..4 { for e in std::fs::read_dir(p.mods()).unwrap().flatten() { modcheck::info(&e.path()); } });
        time("the game's files in memory, 1st", &mut || launch::prefetch(&p, &s));
        time("the game's files in memory, 2nd", &mut || launch::prefetch(&p, &s));
    }
}
