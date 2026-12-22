// "Import from another launcher": a glass dialog (opened from Modpacks and from the Mods page) that finds Lunar,
// Feather, .minecraft, Modrinth App, CurseForge and Prism setups and brings mods, worlds, packs, shaders and
// settings into Orbit. The file work is in import/engine.rs, on a thread, cancellable.
// Test hooks: ORBIT_IMPORT_OPEN=1 opens it; ORBIT_IMPORT_HOME=<dir> scans a fake %USERPROFILE%;
// ORBIT_IMPORT_TARGET=<dir> imports into <dir>/instance (backups in <dir>/import-backups) instead of ~/.orbit;
// ORBIT_IMPORT_SEL=<launcher> preselects one; ORBIT_IMPORT_AUTO=1 starts the import (only with ORBIT_IMPORT_TARGET).
pub(crate) mod engine;

use super::mods_page::look;
use crate::App;
use crate::kit::*;
use eframe::egui::{self, Align2, Color32, CornerRadius, FontId, Rect, RichText, Sense, Stroke, pos2, vec2};
use engine::{CATS, Have, Item, Plan, Source, Target};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

#[derive(Default)]
struct Job { prog: Mutex<(f32, String)>, cancel: AtomicBool, done: Mutex<Option<Result<String, String>>> }

#[derive(Default)]
pub(crate) struct Imp {
    open: bool,
    prefer: Option<String>,
    scanning: bool,
    found: Option<Vec<(Source, Plan)>>,
    inbox: Arc<Mutex<Option<Vec<(Source, Plan)>>>>,
    sel: usize,
    on: [bool; 5],
    job: Option<Arc<Job>>,
    result: Option<Result<String, String>>,
    auto: bool,
}

static TEST_OPENED: AtomicBool = AtomicBool::new(false);

/// Opens the dialog; `prefer` = a launcher to preselect ("Lunar").
pub(crate) fn open(app: &mut App, prefer: Option<&str>, ctx: &egui::Context) {
    let st = app.state::<Imp>();
    if st.open { return; }
    st.open = true;
    st.prefer = prefer.map(str::to_string);
    st.result = None;
    st.on = [true; 5];
    rescan(app, ctx);
}

fn home() -> PathBuf { PathBuf::from(std::env::var("ORBIT_IMPORT_HOME").or_else(|_| std::env::var("USERPROFILE")).unwrap_or_default()) }

fn target(app: &App) -> Target {
    let mc = app.settings["gameVersion"].as_str().unwrap_or("1.21.11").to_string();
    match std::env::var("ORBIT_IMPORT_TARGET") {
        Ok(d) => Target { instance: PathBuf::from(&d).join("instance"), backups: PathBuf::from(&d).join("import-backups"), mc, mc_dir: None, link: false },
        Err(_) => Target { instance: app.paths.instance.clone(), backups: app.paths.data.join("import-backups"), mc, mc_dir: Some(app.paths.mc.clone()), link: true },
    }
}

const ORDER: [&str; 8] = ["Lunar", "Feather", "Modrinth", "Prism", "PolyMC", "MultiMC", "CurseForge", "Minecraft"];

fn rescan(app: &mut App, ctx: &egui::Context) {
    let t = target(app);
    let st = app.state::<Imp>();
    st.scanning = true;
    let (inbox, ctx) = (st.inbox.clone(), ctx.clone());
    std::thread::spawn(move || {
        let mut v: Vec<(Source, Plan)> = engine::detect(&home()).into_iter().map(|s| { let p = engine::plan(&s, &t); (s, p) }).collect();
        // the setups that fit Orbit's Minecraft first, then by launcher, then the ones with the most to bring
        v.sort_by_key(|(s, p)| (s.mc != t.mc, ORDER.iter().position(|l| *l == s.launcher).unwrap_or(9), std::cmp::Reverse(p.iter().map(|c| engine::todo(c).0).sum::<usize>())));
        *inbox.lock().unwrap() = Some(v);
        ctx.request_repaint();
    });
}

pub(crate) fn human(b: u64) -> String {
    let f = b as f64;
    if f >= 1e9 { format!("{:.1} GB", f / 1e9) } else if f >= 1e6 { format!("{:.0} MB", f / 1e6) } else if f >= 1e3 { format!("{:.0} KB", f / 1e3) } else if b > 0 { format!("{b} B") } else { "0 KB".into() }
}

fn launcher_name(l: &str) -> &str {
    match l { "Lunar" => "Lunar Client", "Feather" => "Feather Client", "Minecraft" => "Minecraft Launcher", "Modrinth" => "Modrinth App", "Prism" => "Prism Launcher", x => x }
}

/// "8 new, 2 updates · 5 already in Orbit · 3 don't fit 1.21.11"
fn detail(c: usize, items: &[Item], mc: &str) -> String {
    let n = |h: Have| items.iter().filter(|i| i.have == h).count();
    let (new, rep, already, unfit) = (n(Have::New), n(Have::Replace), n(Have::Already), n(Have::Unfit));
    if items.is_empty() { return "None found".into(); }
    if c == engine::SETTINGS {
        let mut parts: Vec<String> = items.iter().filter(|i| !i.dest.starts_with("config/") && i.have != Have::Already).map(|i| i.why.clone()).collect();
        let cfg = items.iter().filter(|i| i.dest.starts_with("config/") && i.have == Have::New).count();
        if cfg > 0 { parts.push(format!("{cfg} mod config{}", if cfg == 1 { "" } else { "s" })); }
        return if parts.is_empty() { "Already in Orbit".into() } else { parts.join(" · ") };
    }
    let mut parts = vec![];
    let renamed = items.iter().filter(|i| i.have == Have::New && !i.why.is_empty()).count();
    if new > 0 { parts.push(format!("{new} new{}", if c == engine::WORLDS && renamed > 0 { format!(" ({renamed} renamed)") } else { String::new() })); }
    if rep > 0 { parts.push(format!("{rep} {}", if c == engine::MODS { if rep == 1 { "update" } else { "updates" } } else { "replace" })); }
    let mut s = parts.join(", ");
    if already > 0 { if !s.is_empty() { s += " · "; } s += &format!("{already} already in Orbit"); }
    if unfit > 0 { if !s.is_empty() { s += " · "; } s += &format!("{unfit} don't fit {mc}"); }
    s
}

/// Draws the dialog when open; call from every page that can open it.
pub(crate) fn modal(app: &mut App, ctx: &egui::Context) {
    if std::env::var("ORBIT_IMPORT_OPEN").is_ok() && !TEST_OPENED.swap(true, Ordering::SeqCst) {
        let sel = std::env::var("ORBIT_IMPORT_SEL").ok();
        open(app, sel.as_deref(), ctx);
        app.state::<Imp>().auto = std::env::var("ORBIT_IMPORT_AUTO").is_ok() && (std::env::var("ORBIT_IMPORT_TARGET").is_ok() || std::env::var("ORBIT_IMPORT_REAL").is_ok());   // REAL: owner-run import into the real instance
    }
    if !app.state::<Imp>().open { return; }
    let t = target(app);

    let locked = app.busy();
    let mut st = std::mem::take(app.state::<Imp>());
    // worker results
    if let Some(v) = st.inbox.lock().unwrap().take() {
        st.scanning = false;
        st.sel = st.prefer.as_ref().and_then(|p| v.iter().position(|(s, _)| s.launcher.eq_ignore_ascii_case(p))).unwrap_or(0);
        st.found = Some(v);
    }
    let mut finished = false;
    if let Some(j) = st.job.clone() {
        if let Some(r) = j.done.lock().unwrap().take() {
            match &r { Ok(m) | Err(m) => app.toast(m.clone()) }
            st.result = Some(r);
            st.job = None;
            finished = true;
        } else { ctx.request_repaint_after(std::time::Duration::from_millis(80)); }
    }
    if st.auto && st.found.is_some() && st.job.is_none() && st.result.is_none() { st.auto = false; start(&mut st, &t); }

    let mut close = false;
    let (_, backdrop) = tools_modal(ctx, "import", 860.0, |ui| {
        // header
        ui.horizontal(|ui| {
            ui.vertical(|ui| {
                ui.spacing_mut().item_spacing.y = 2.0;
                eyebrow(ui, "Import");
                hero(ui, "Bring your setup", Some("setup"), 30.0);
            });
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Min), |ui| { if st.job.is_none() && tools_x(ui) { close = true; } });
        });
        ui.label(RichText::new(format!("Mods, worlds, packs, shaders and settings from the launchers on this PC. Orbit only copies: nothing in the other launcher changes, and anything Orbit replaces is backed up first. Mods must fit Minecraft {}.", t.mc)).size(NOTE).color(MUTED));
        ui.add_space(14.0);
        let body_h = 380.0;
        ui.horizontal_top(|ui| {
            ui.spacing_mut().item_spacing.x = 14.0;
            // sources
            ui.allocate_ui_with_layout(vec2(286.0, body_h), egui::Layout::top_down(egui::Align::Min), |ui| {
                ui.set_min_size(vec2(286.0, body_h));
                match &st.found {
                    None => { ui.add_space(8.0); ui.horizontal(|ui| { ui.spinner(); ui.label(RichText::new("Looking for Lunar, Feather, Prism...").color(MUTED)); }); }
                    Some(v) if v.is_empty() => { ui.add_space(8.0); ui.label(RichText::new("No other launcher found on this PC.").color(MUTED)); }
                    Some(v) => {
                        egui::ScrollArea::vertical().id_salt("import-sources").auto_shrink([false, false]).max_height(body_h).show(ui, |ui| {
                            ui.spacing_mut().item_spacing.y = 6.0;
                            for (i, (s, p)) in v.iter().enumerate() {
                                let (r, resp) = ui.allocate_exact_size(vec2(ui.available_width() - 6.0, 58.0), if st.job.is_none() { Sense::click() } else { Sense::hover() });
                                let on = st.sel == i;
                                let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered() || on, 0.12);
                                let pa = ui.painter();
                                pa.rect_filled(r, CornerRadius::same(12), GLASS.lerp_to_gamma(GLASS_HI, h * 0.8));
                                pa.rect_stroke(r, CornerRadius::same(12), Stroke::new(1.0, Color32::from_white_alpha(if on { 70 } else { (16.0 + 20.0 * h) as u8 })), egui::StrokeKind::Inside);
                                if on { candy_underline(pa, Rect::from_min_size(pos2(r.left() + 14.0, r.bottom() - 2.0), vec2(36.0, 2.0))); }
                                look::letter_tile(pa, Rect::from_min_size(pos2(r.left() + 12.0, r.center().y - 17.0), vec2(34.0, 34.0)), 9, s.launcher, 16.0);
                                let x = r.left() + 58.0;
                                let (n, b) = p.iter().map(|c| engine::todo(c)).fold((0, 0), |a, x| (a.0 + x.0, a.1 + x.1));
                                let right = if n == 0 { "up to date".to_string() } else { human(b) };
                                let rw = pa.layout_no_wrap(right.clone(), FontId::proportional(12.0), MUTED).size().x;
                                pa.text(pos2(r.right() - 12.0, r.top() + 20.0), Align2::RIGHT_CENTER, &right, FontId::proportional(12.0), if n == 0 { DIM } else { MUTED });
                                look::text_fit(pa, pos2(x, r.top() + 20.0), launcher_name(s.launcher), FontId::proportional(14.5), TEXT, r.right() - x - rw - 22.0);
                                let mc = if s.mc.is_empty() { "version unknown".to_string() } else { format!("Minecraft {}", s.mc) };
                                let sub = if s.launcher == "Minecraft" { mc } else { format!("{} · {mc}", s.profile) };
                                let col = if s.mc == t.mc { MUTED } else { DIM };
                                look::text_fit(pa, pos2(x, r.top() + 40.0), &sub, FontId::proportional(12.0), col, r.right() - x - 12.0);
                                if resp.clicked() { st.sel = i; st.result = None; }
                            }
                        });
                    }
                }
            });
            // categories of the chosen one
            ui.allocate_ui_with_layout(vec2(ui.available_width(), body_h), egui::Layout::top_down(egui::Align::Min), |ui| {
                ui.set_min_size(vec2(ui.available_width(), body_h));
                let Some((s, p)) = st.found.as_ref().and_then(|v| v.get(st.sel)).cloned() else { return };
                ui.spacing_mut().item_spacing.y = 6.0;
                let running = st.job.is_some();
                for c in 0..5 {
                    let items = &p[c];
                    let (n, b) = engine::todo(items);
                    let (r, _) = ui.allocate_exact_size(vec2(ui.available_width(), 60.0), Sense::hover());
                    let pa = ui.painter().clone();
                    pa.rect_filled(r, CornerRadius::same(12), Color32::from_white_alpha(if st.on[c] && n > 0 { 9 } else { 4 }));
                    pa.rect_stroke(r, CornerRadius::same(12), Stroke::new(1.0, Color32::from_white_alpha(16)), egui::StrokeKind::Inside);
                    let mut cb = ui.new_child(egui::UiBuilder::new().max_rect(Rect::from_min_size(pos2(r.left() + 14.0, r.center().y - 9.0), vec2(18.0, 18.0))));
                    let mut on = st.on[c] && n > 0;
                    if tools_check(&mut cb, &mut on, n > 0 && !running) { st.on[c] = on; }
                    let x = r.left() + 44.0;
                    pa.text(pos2(x, r.top() + 20.0), Align2::LEFT_CENTER, CATS[c], FontId::proportional(14.5), if n > 0 { TEXT } else { MUTED });
                    let size = if n > 0 { human(b) } else if items.is_empty() { String::new() } else { "nothing new".into() };
                    pa.text(pos2(r.right() - 14.0, r.top() + 20.0), Align2::RIGHT_CENTER, &size, FontId::proportional(12.5), if n > 0 { TEXT } else { DIM });
                    look::text_fit(&pa, pos2(x, r.top() + 40.0), &detail(c, items, &t.mc), FontId::proportional(12.0), MUTED, r.right() - x - 14.0);
                    if c != engine::SETTINGS && n > 0 {
                        let names: Vec<String> = items.iter().filter(|i| matches!(i.have, Have::New | Have::Replace)).take(4)
                            .map(|i| if c == engine::MODS { i.why.clone() } else if c == engine::WORLDS && !i.why.is_empty() { format!("{} {}", engine_name(i), i.why) } else { i.dest.clone() }).collect();
                        let more = n.saturating_sub(4);
                        let line = format!("{}{}", names.join(", "), if more > 0 { format!(" +{more}") } else { String::new() });
                        let resp = ui.interact(r, ui.scope_id().with(("cat", c)), Sense::hover());
                        resp.on_hover_text(line);
                    }
                }
                ui.add_space(4.0);
                // footer: progress / result / import
                if let Some(j) = &st.job {
                    let (f, text) = j.prog.lock().unwrap().clone();
                    let (r, _) = ui.allocate_exact_size(vec2(ui.available_width(), 46.0), Sense::hover());
                    let pa = ui.painter();
                    pa.text(pos2(r.left(), r.top() + 8.0), Align2::LEFT_CENTER, format!("Copying {}", text), FontId::proportional(12.5), MUTED);
                    pa.text(pos2(r.right() - 90.0, r.top() + 8.0), Align2::RIGHT_CENTER, format!("{:.0}%", f * 100.0), FontId::proportional(12.5), TEXT);
                    tools_bar(pa, Rect::from_min_size(pos2(r.left(), r.top() + 24.0), vec2(r.width() - 90.0, 8.0)), f, ACCENT);
                    let mut c = ui.new_child(egui::UiBuilder::new().max_rect(Rect::from_min_max(pos2(r.right() - 80.0, r.top()), r.max)).layout(egui::Layout::right_to_left(egui::Align::Center)));
                    let cancelling = j.cancel.load(Ordering::Relaxed);
                    if look::btn(&mut c, if cancelling { "Stopping" } else { "Cancel" }, true, !cancelling).clicked() { j.cancel.store(true, Ordering::Relaxed); }
                } else {
                    let total: (usize, u64) = (0..5).filter(|&c| st.on[c]).map(|c| engine::todo(&p[c])).fold((0, 0), |a, x| (a.0 + x.0, a.1 + x.1));
                    ui.horizontal(|ui| {
                        ui.set_min_height(46.0);
                        let w = ui.available_width() - 190.0;
                        ui.allocate_ui_with_layout(vec2(w, 46.0), egui::Layout::top_down(egui::Align::Min), |ui| {
                            ui.set_width(w);
                            match &st.result {
                                Some(Ok(m)) => { ui.label(RichText::new(m).size(12.5).color(GOOD)); }
                                Some(Err(m)) => { ui.label(RichText::new(m).size(12.5).color(WARN)); }
                                None if locked => { ui.label(RichText::new("Close Minecraft first: its files are in use.").size(12.5).color(WARN)); }
                                None if total.0 == 0 => { ui.label(RichText::new(format!("Orbit already has everything from {} that fits.", launcher_name(s.launcher))).size(12.5).color(MUTED)); }
                                None => { ui.label(RichText::new(format!("{} item{} · {} from {}", total.0, if total.0 == 1 { "" } else { "s" }, human(total.1), launcher_name(s.launcher))).size(12.5).color(MUTED)); }
                            }
                        });
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            let ok = total.0 > 0 && !locked;
                            if look_primary_big(ui, "Import", ok).clicked() && ok { st.result = None; start(&mut st, &t); }
                        });
                    });
                }
            });
        });
    });
    if (backdrop || close) && st.job.is_none() { st.open = false; }
    *app.state::<Imp>() = st;
    if finished { app.reload_mods(ctx); rescan(app, ctx); }
}

fn engine_name(i: &Item) -> String { i.src.file_name().unwrap_or_default().to_string_lossy().into_owned() }

/// The big striped Import button (dimmed when there's nothing to do).
fn look_primary_big(ui: &mut egui::Ui, label: &str, enabled: bool) -> egui::Response {
    let size = vec2(170.0, 44.0);
    if enabled { return candy_button(ui, label, size); }
    let (r, resp) = ui.allocate_exact_size(size, Sense::hover());
    ui.painter().rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha(16));
    ui.painter().text(r.center(), Align2::CENTER_CENTER, label, FontId::proportional(14.5), DIM);
    resp
}

fn start(st: &mut Imp, t: &Target) {
    let Some((src, _)) = st.found.as_ref().and_then(|v| v.get(st.sel)).cloned() else { return };
    let job = Arc::new(Job::default());
    *job.prog.lock().unwrap() = (0.0, "...".into());
    st.job = Some(job.clone());
    let (on, t) = (st.on, t.clone());
    std::thread::spawn(move || {
        let say = |f: f32, s: &str| { *job.prog.lock().unwrap() = (f, s.to_string()); };
        let _pause = crate::standby::pause();
        let r = engine::run(&src, on, &t, &say, &job.cancel);
        *job.done.lock().unwrap() = Some(r);
    });
}
