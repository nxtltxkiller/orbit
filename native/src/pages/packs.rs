// Modpacks: your instances (Orbit's own + modpack/speedrun/custom ones) and the Modrinth modpack browser.
// Port of the web page-packs (ui/instances.js, src/instances.js, src/versions.js, src/install.js).
// Playing an instance uses App::start_instance (its folder, Minecraft + Fabric versions, no Orbit agent).
// Test hooks: ORBIT_SUBTAB=browse opens the modpack browser; ORBIT_PACKS_NEW=1 opens the New instance form.
#![allow(unused_imports)]
pub(crate) mod install;
pub(crate) mod instances;

use super::mods_page::look::{self, Confirm, FAINT, Icons};
use super::mods_page::{MR, mr_card, modrinth::{self, Hit}};
use crate::kit::*;
use crate::{App, Page, launch};
use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontId, Layout, Rect, RichText, Sense, Stroke, pos2, vec2};
use instances::Inst;
use serde_json::json;
use std::collections::HashMap;
use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex};
use std::time::Instant;

const LOGO: &[u8] = include_bytes!("../../../ui/orbit.png");
const SORTS: [(&str, &str); 4] = [("relevance", "Relevance"), ("downloads", "Most downloaded"), ("follows", "Most followed"), ("updated", "Recently updated")];

// ---------------------------------------------------------------- one install job at a time (shared with Speedrun)

/// Progress text of the running install ("" = none) and finished-job messages for the next page draw.
static JOB: Mutex<String> = Mutex::new(String::new());
static JOB_DONE: Mutex<Vec<Result<String, String>>> = Mutex::new(Vec::new());

pub(crate) fn job_text() -> String { JOB.lock().unwrap().clone() }

/// Runs an install on a thread with progress; `f` returns the toast text.
pub(crate) fn run_job(ctx: &egui::Context, first: &str, f: impl FnOnce(&(dyn Fn(&str) + Sync)) -> Result<String, String> + Send + 'static) -> bool {
    { let mut j = JOB.lock().unwrap(); if !j.is_empty() { return false; } *j = first.to_string(); }
    let ctx = ctx.clone();
    std::thread::spawn(move || {
        let c2 = ctx.clone();
        let say = move |t: &str| { *JOB.lock().unwrap() = t.to_string(); c2.request_repaint(); };
        let r = f(&say);
        JOB.lock().unwrap().clear();
        JOB_DONE.lock().unwrap().push(r);
        ctx.request_repaint();
    });
    true
}

/// Toasts finished jobs; call at the top of a page.
pub(crate) fn poll_jobs(app: &App) { for r in JOB_DONE.lock().unwrap().drain(..) { match r { Ok(t) | Err(t) => app.toast(t) } } }

// ---------------------------------------------------------------- instance cards (shared with Speedrun)

#[derive(Clone, Copy, PartialEq)]
pub(crate) enum Act { Play, Folder, Remove, OpenPlay }

fn ago(t: i64) -> String {
    if t <= 0 { return "never".into(); }
    let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0);
    let m = (now - t) as f64 / 60000.0;
    if m < 60.0 { format!("{} min ago", m.round().max(1.0)) } else if m < 1440.0 { format!("{} h ago", (m / 60.0).round()) } else { format!("{} d ago", (m / 1440.0).round()) }
}

/// Instance cards: least width, gap, height.
pub(crate) const INST: (f32, f32, f32) = (420.0, 10.0, 86.0);

/// The web's .inst-card. None = Orbit's own instance card.
pub(crate) fn inst_card(ui: &mut egui::Ui, icons: &mut Icons, rect: Rect, inst: Option<&Inst>, winter: bool, locked: bool) -> Option<Act> {
    let ctx = ui.ctx().clone();
    look::card(ui, rect, ("inst", inst.map(|i| i.id.as_str()).unwrap_or("orbit")), winter, inst.is_none());
    let ir = Rect::from_min_size(pos2(rect.left() + 14.0, rect.center().y - 28.0), vec2(56.0, 56.0));
    match inst {
        None => {
            ui.painter().rect_filled(ir, CornerRadius::same(12), Color32::from_white_alpha(18));
            egui::Image::from_bytes("bytes://logo.png", LOGO).paint_at(ui, ir.shrink(9.0));
        }
        Some(i) => { let t = i.icon.as_ref().and_then(|u| icons.url(&ctx, u, 112)); look::paint_icon(ui, t.as_ref(), ir, 12, &i.name, 24.0); }
    }
    // actions, right to left
    let mut out = None;
    let mut child = ui.new_child(egui::UiBuilder::new().max_rect(Rect::from_min_max(pos2(ir.right() + 14.0, rect.center().y - 15.0), pos2(rect.right() - 14.0, rect.center().y + 15.0))).layout(Layout::right_to_left(Align::Center)));
    child.spacing_mut().item_spacing.x = 6.0;
    match inst {
        None => if look::primary(&mut child, "Open Play", true, true).clicked() { out = Some(Act::OpenPlay); },
        Some(_) => {
            if look::btn(&mut child, "Remove", true, !locked).clicked() { out = Some(Act::Remove); }
            if look::btn(&mut child, "Folder", true, true).clicked() { out = Some(Act::Folder); }
            if look::primary(&mut child, "Play", true, !locked).clicked() { out = Some(Act::Play); }
        }
    }
    let x = ir.right() + 14.0;
    let tw = child.min_rect().left() - 12.0 - x;
    let p = ui.painter().clone().with_clip_rect(rect.shrink(1.0));
    let (name, l1, l2) = match inst {
        None => ("Orbit".to_string(), "Your main game: Orbit HUD, cosmetics, PvP mods and tuning".to_string(), String::new()),
        Some(i) => {
            let kind = match i.kind.as_str() { "speedrun" => "Speedrun", "modpack" => "Modpack", _ => "Custom" };
            (i.name.clone(), format!("{kind} · Minecraft {} · Fabric{} · {} mods", i.mc, if i.loader_version.is_empty() { String::new() } else { format!(" {}", i.loader_version) }, i.mods),
             format!("Played {}", ago(i.last_played)))
        }
    };
    let cy = rect.center().y;
    let (y0, y1, y2) = if l2.is_empty() { (cy - 10.0, cy + 11.0, 0.0) } else { (cy - 17.0, cy + 4.0, cy + 20.0) };
    look::text_fit(&p, pos2(x, y0), &name, display(16.0), TEXT, tw);
    look::text_fit(&p, pos2(x, y1), &l1, FontId::proportional(12.0), FAINT, tw);
    if !l2.is_empty() { look::text_fit(&p, pos2(x, y2), &l2, FontId::proportional(12.0), FAINT, tw); }
    out
}

/// What a card's button does; Some(confirm) when it needs a Yes first (Remove).
pub(crate) fn act(app: &mut App, ctx: &egui::Context, inst: Option<&Inst>, a: Act) -> Option<Confirm> {
    match (a, inst) {
        (Act::OpenPlay, _) => app.go(Page::Play, ctx),
        (Act::Folder, Some(i)) => { let _ = std::process::Command::new("explorer").arg(&i.dir).spawn(); }
        (Act::Remove, Some(i)) => return Some(Confirm { title: format!("Remove {}?", i.name), text: "Moves the whole folder (mods, configs, worlds) to ~/.orbit/instances-trash, so it can still be recovered by hand.".into(), yes: "Remove".into(), danger: true, tag: format!("remove:{}", i.id) }),
        (Act::Play, Some(i)) => play(app, ctx, i),
        _ => {}
    }
    None
}

/// Plays another instance: installs its Minecraft + Fabric if missing, then launches it from its own folder.
pub(crate) fn play(app: &mut App, ctx: &egui::Context, i: &Inst) {
    if !app.can_play() { app.toast("Minecraft is already running (Tune > Launcher > Allow more than one game)."); return; }
    app.toast(format!("Starting {} (Minecraft {})", i.name, i.mc));
    let alt = launch::Alt { mc: i.mc.clone(), loader: i.loader_version.clone(), game_dir: i.dir.clone() };
    let (paths, id, name, mc, loader) = (app.paths.clone(), i.id.clone(), i.name.clone(), i.mc.clone(), i.loader_version.clone());
    app.start_instance(ctx, alt, Box::new(move |say: &(dyn Fn(&str) + Sync)| {
        say(&format!("Preparing {name}"));
        install::ensure(&paths, &mc, &loader, say)?;
        let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0);
        instances::update(&paths.data, &id, json!({ "lastPlayed": now }));
        Ok(())
    }));
}

/// The Yes of a Remove confirm.
pub(crate) fn confirmed(app: &mut App, tag: &str) {
    if let Some(id) = tag.strip_prefix("remove:") {
        if app.busy() { app.toast("Close Minecraft first."); return; }
        match instances::remove(&app.paths.data, id) { Ok(()) => app.toast("Removed. The folder is in ~/.orbit/instances-trash."), Err(e) => app.toast(e) }
    }
}

// ---------------------------------------------------------------- page

#[derive(Default)]
struct Inbox { search: Vec<(u64, bool, Result<(u64, Vec<Hit>), String>)>, list: Option<Vec<Inst>>, versions: Option<Vec<String>> }

struct St {
    tab: usize,
    icons: Icons,
    confirm: Option<Confirm>,
    list: Option<Vec<Inst>>,
    seen_gen: u64,
    new_form: bool,
    new_name: String,
    new_mc: String,
    versions: Option<Vec<String>>,
    versions_loading: bool,
    query: String,
    sort: String,
    hits: Vec<Hit>,
    total: u64,
    loading: bool,
    started: bool,
    seq: u64,
    err: Option<String>,
    edited: Option<Instant>,
    inbox: Arc<Mutex<Inbox>>,
}
impl Default for St {
    fn default() -> Self {
        St { tab: if std::env::var("ORBIT_SUBTAB").is_ok_and(|s| s == "browse") { 1 } else { 0 }, icons: Icons::default(), confirm: None, list: None, seen_gen: 0,
            new_form: std::env::var("ORBIT_PACKS_NEW").is_ok(), new_name: String::new(), new_mc: String::new(), versions: None, versions_loading: false,
            query: String::new(), sort: "relevance".into(), hits: vec![], total: 0, loading: false, started: false, seq: 0, err: None, edited: None, inbox: Default::default() }
    }
}

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, _t: f32) {
    let mut st = std::mem::take(app.state::<St>());
    ui.scope_builder(egui::UiBuilder::new().max_rect(center_col(content, 1120.0)), |ui| page(app, &mut st, ui));
    *app.state::<St>() = st;
    super::import::modal(app, &ui.ctx().clone());
}

fn page(app: &mut App, st: &mut St, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    poll_jobs(app);
    {
        let mut ib = st.inbox.lock().unwrap();
        if let Some(l) = ib.list.take() { st.list = Some(l); }
        if let Some(v) = ib.versions.take() { st.versions_loading = false; if st.new_mc.is_empty() { st.new_mc = v.first().cloned().unwrap_or_else(|| "1.21.11".into()); } st.versions = Some(v); }
        for (seq, reset, r) in ib.search.drain(..) {
            if seq != st.seq { continue; }
            st.loading = false;
            match r { Ok((t, h)) => { st.total = t; if reset { st.hits = h; } else { st.hits.extend(h); } st.err = None; } Err(e) => st.err = Some(e) }
        }
    }
    // instance list (re-read when anything changed)
    let g = instances::GEN.load(Ordering::SeqCst);
    if st.seen_gen != g {
        st.seen_gen = g;
        let (data, ib, c) = (app.paths.data.clone(), st.inbox.clone(), ctx.clone());
        std::thread::spawn(move || { let l = instances::list(&data); ib.lock().unwrap().list = Some(l); c.request_repaint(); });
    }
    let mut tab = st.tab;
    look::title(ui, app.winter, "Modpacks", "", |ui| { look::subtabs(ui, &["My instances", "Browse modpacks"], &mut tab, false); });
    if tab != st.tab { st.tab = tab; }
    ui.add_space(10.0);
    let job = job_text();
    if st.tab == 0 { library(app, st, ui, &job); } else { browse(app, st, ui, &job); }
    if let Some(c) = st.confirm.clone() {
        if let Some(yes) = look::confirm(&ctx, &c) { st.confirm = None; if yes { confirmed(app, &c.tag); } }
    }
    if !job.is_empty() { ctx.request_repaint_after(std::time::Duration::from_millis(200)); }
}

fn library(app: &mut App, st: &mut St, ui: &mut egui::Ui, job: &str) {
    let ctx = ui.ctx().clone();
    let bar = |ui: &mut egui::Ui| {
        if look::primary(ui, "New instance", false, true).clicked() { st.new_form = !st.new_form; }
        if look::btn(ui, "Import from Lunar, Feather...", false, true).clicked() { super::import::open(app, None, &ctx); }
        if !job.is_empty() { ui.spinner(); ui.label(RichText::new(job).size(13.0).color(MUTED)); }
    };
    ui.horizontal(bar);
    if st.new_form {
        if st.versions.is_none() && !st.versions_loading {
            st.versions_loading = true;
            let (ib, c) = (st.inbox.clone(), ctx.clone());
            std::thread::spawn(move || {
                let v = install::game_versions().map(|v| v.into_iter().take(40).collect()).unwrap_or_else(|_| vec!["1.21.11".to_string()]);
                ib.lock().unwrap().versions = Some(v);
                c.request_repaint();
            });
        }
        ui.add_space(4.0);
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing.x = 8.0;
            look::search_box(ui, &mut st.new_name, "Name, e.g. Survival with friends", ui.available_width() - 260.0);
            let items: Vec<(String, String)> = st.versions.clone().unwrap_or_default().into_iter().map(|v| (v.clone(), v)).collect();
            if items.is_empty() { ui.spinner(); } else {
                let refs: Vec<(&str, &str)> = items.iter().map(|(a, b)| (a.as_str(), b.as_str())).collect();
                look::select(ui, "new-mc", &refs, &mut st.new_mc, 110.0);
            }
            if look::primary(ui, "Create", false, !st.new_mc.is_empty()).clicked() {
                let name = st.new_name.trim().chars().take(60).collect::<String>();
                let name = if name.is_empty() { "My instance".to_string() } else { name };
                match instances::create(&app.paths.data, &name, &st.new_mc, "", "custom", serde_json::Value::Null, None, "") {
                    Ok(i) => { st.new_form = false; st.new_name.clear(); app.toast(format!("Created {}. Drop mods into its folder, then press Play.", i.name)); let _ = std::process::Command::new("explorer").arg(&i.dir).spawn(); }
                    Err(e) => app.toast(e),
                }
            }
        });
    }
    ui.add_space(8.0);
    look::note(ui, "Every instance has its own Minecraft version, mods, settings and worlds. Orbit stays your main game; modpacks and speedrun setups run clean, without Orbit's HUD.");
    ui.add_space(8.0);
    let own: Vec<Inst> = st.list.clone().unwrap_or_default().into_iter().filter(|i| i.kind != "speedrun").collect();
    if st.list.is_some() && own.is_empty() { look::note(ui, "No other instances yet: install a modpack from Browse, make a speedrun setup, or create an empty one."); ui.add_space(6.0); }
    let (winter, locked) = (app.winter, app.busy() || !job_text().is_empty()); // not while its mods still download
    let mut hit: Option<(Option<usize>, Act)> = None;
    look::grid(ui, "inst-grid", own.len() + 1, INST.0, INST.1, INST.2, |ui, rect, i| {
        let inst = if i == 0 { None } else { Some(&own[i - 1]) };
        if let Some(a) = inst_card(ui, &mut st.icons, rect, inst, winter, locked) { hit = Some((if i == 0 { None } else { Some(i - 1) }, a)); }
    });
    if let Some((i, a)) = hit { if let Some(c) = act(app, &ctx, i.map(|i| &own[i]), a) { st.confirm = Some(c); } }
}

fn browse(app: &mut App, st: &mut St, ui: &mut egui::Ui, job: &str) {
    let ctx = ui.ctx().clone();
    if !st.started { search(st, true, &ctx); }
    let sort0 = st.sort.clone();
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 8.0;
        if look::search_box(ui, &mut st.query, "Search Modrinth modpacks: Fabulously Optimized, Cobblemon, Create, skyblock...", ui.available_width() - 182.0).changed() { st.edited = Some(Instant::now()); }
        look::select(ui, "pack-sort", &SORTS, &mut st.sort, 150.0);
    });
    if st.sort != sort0 { st.edited = None; search(st, true, &ctx); }
    if let Some(at) = st.edited {
        let left = 0.25 - at.elapsed().as_secs_f32();
        if left <= 0.0 { st.edited = None; search(st, true, &ctx); } else { ctx.request_repaint_after(std::time::Duration::from_secs_f32(left)); }
    }
    ui.add_space(6.0);
    look::note(ui, "Fabric modpacks from Modrinth. Each installs as its own instance with the exact Minecraft and Fabric versions it needs; every file is checked against Modrinth's checksum.");
    if !job.is_empty() { ui.horizontal(|ui| { ui.spinner(); ui.label(RichText::new(job).size(13.0).color(MUTED)); }); }
    ui.add_space(8.0);
    if st.hits.is_empty() {
        let msg = if let Some(e) = &st.err { format!("Couldn't reach Modrinth: {e}") } else if st.loading { "Searching Modrinth modpacks...".into() } else { "No Fabric modpack matches that.".into() };
        look::empty(ui, &msg);
        return;
    }
    let none = modrinth::HaveMap::new();
    let (winter, busy) = (app.winter, !job.is_empty());
    let hits = std::mem::take(&mut st.hits);
    let mut install: Option<usize> = None;
    let at_end = look::grid(ui, "pack-grid", hits.len(), MR.0, MR.1, MR.2, |ui, rect, i| {
        if mr_card(ui, &mut st.icons, rect, &hits[i], Some(&none), busy, winter, false) == Some(true) { install = Some(i); }
    });
    st.hits = hits;
    if at_end && !st.loading && (st.hits.len() as u64) < st.total { search(st, false, &ctx); }
    if let Some(i) = install {
        let (p, data) = (st.hits[i].clone(), app.paths.data.clone());
        let started = run_job(&ctx, "Reading the modpack", move |say| {
            instances::install_pack(&data, &p.id, say).map(|i| format!("{} is ready: Minecraft {}, {} mods", i.name, i.mc, i.mods))
        });
        if started { st.tab = 0; } else { app.toast("Another install is still running."); }
    }
}

fn search(st: &mut St, reset: bool, ctx: &egui::Context) {
    st.started = true;
    st.seq += 1;
    st.loading = true;
    if reset { st.hits.clear(); }
    let (seq, q, sort, offset, ib, c) = (st.seq, st.query.trim().to_string(), st.sort.clone(), if reset { 0 } else { st.hits.len() }, st.inbox.clone(), ctx.clone());
    std::thread::spawn(move || {
        let r = modrinth::search(&q, "modpack", &sort, offset, 24);
        ib.lock().unwrap().search.push((seq, reset, r));
        c.request_repaint();
    });
}

#[cfg(test)]
mod tests {
    /// The instance launch variant: own game dir, no agent, no Orbit flags, no shared pack folder (reads .minecraft only).
    #[test]
    fn alt_launch_is_clean() {
        let p = crate::launch::Paths::new();
        let dir = std::env::temp_dir().join("orbit-alt-launch");
        let acc = crate::launch::Account { name: "Player".into(), uuid: crate::launch::offline_uuid("Player"), token: "0".into(), kind: "legacy", xuid: "0".into() };
        let alt = crate::launch::Alt { mc: "1.21.11".into(), loader: String::new(), game_dir: dir.clone() };
        let l = match crate::launch::build_launch_for(&p, &acc, &serde_json::json!({ "ramMb": 4096 }), "mc.example.net", true, Some(&alt)) {
            Ok(l) => l,
            Err(e) => { eprintln!("skipped (no 1.21.11 Fabric/Java here): {e}"); return; }
        };
        assert_eq!(l.cwd, dir);
        let a = l.args.join(" ");
        assert!(!a.contains("-javaagent") && !a.contains("orbit.ai") && !a.contains("--resourcePackDir") && !a.contains("mc.example.net"), "{a}");
        assert!(l.args.windows(2).any(|w| w[0] == "--gameDir" && w[1] == dir.display().to_string()), "{a}");
    }
}
