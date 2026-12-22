// Tune: FPS Boost (Auto-Optimize wizard, presets, system switches, this PC's Windows tweaks, your PC), Video
// (options.txt, Lunar-style) and Launcher (version picker, names, java, switches). Port of web Orbit's page-settings.
pub(crate) mod booster;
mod hw;
mod optimizer;
mod options;
pub(crate) mod pack;
mod pctweaks;
pub(crate) mod sh;
mod versions;
mod weak;

use crate::kit::*;
use crate::{App, launch};
use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontId, Layout, Margin, Rect, RichText, Sense, Stroke, pos2, vec2};
use serde_json::{Map, Value, json};
use std::sync::{Arc, Mutex};

#[derive(Default)]
struct PcState { items: Option<Vec<pctweaks::Item>>, busy: bool }

#[derive(Default)]
struct Vers { games: Vec<String>, loaders: Vec<(String, bool)>, loaded: bool, busy: Option<String> }

struct Wizard { step: usize, a: optimizer::Answers, result: Option<Vec<String>> }

#[derive(Default)]
struct Tune {
    sub: usize,
    started: bool,
    scroll: Option<f32>,
    opts: Option<Map<String, Value>>,
    pc: Arc<Mutex<PcState>>,
    hw: Arc<Mutex<Option<hw::Report>>>,
    vers: Arc<Mutex<Vers>>,
    wiz: Option<Wizard>,
    pc_confirm: bool,
    java_auto: String,
    upd_msg: Arc<Mutex<(bool, String)>>, // (checking, message)
    upd_key: String,
    has_key: Option<bool>,
    fresh: Option<Option<(bool, bool)>>, // Start fresh: Some(None) = choosing, Some(Some((clean, keep settings))) = confirming
    setup_name: String,
    setup_list: Option<Vec<String>>,
}

const STEPS: usize = 5;

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, _t: f32) {
    let mut st = std::mem::take(app.state::<Tune>());
    if !st.started { start(app, &mut st, ui.ctx()); }
    let r = center_col(content, 1120.0);
    ui.scope_builder(egui::UiBuilder::new().max_rect(r), |ui| page(app, &mut st, ui));
    wizard(app, &mut st, ui.ctx());
    pc_confirm(app, &mut st, ui.ctx());
    start_fresh(app, &mut st, ui.ctx());
    *app.state::<Tune>() = st;
}

fn start(app: &mut App, st: &mut Tune, ctx: &egui::Context) {
    st.started = true;
    st.sub = match std::env::var("ORBIT_SUBTAB").as_deref() { Ok("video") => 1, Ok("launcher") => 2, _ => 0 };
    st.scroll = std::env::var("ORBIT_SCROLL").ok().and_then(|s| s.parse().ok());
    st.java_auto = launch::find_java(&app.paths, 21).map(|p| format!("Detected: {}", p.display())).unwrap_or_else(|_| "No Java 21 found: set a path here.".into());
    refresh_pc(app, st, ctx);
    let (h, c) = (st.hw.clone(), ctx.clone());
    std::thread::spawn(move || { let r = hw::report(); *h.lock().unwrap() = Some(r); c.request_repaint(); });
    if std::env::var("ORBIT_MODAL").as_deref() == Ok("fresh") { st.fresh = Some(None); }
    if std::env::var("ORBIT_MODAL").as_deref() == Ok("fresh2") { st.fresh = Some(Some((true, false))); }
    if std::env::var("ORBIT_MODAL").as_deref() == Ok("wizard") { open_wizard(app, st); st.wiz.as_mut().unwrap().step = std::env::var("ORBIT_STEP").ok().and_then(|s| s.parse().ok()).unwrap_or(0); }
}

fn javaw(app: &App) -> String {
    let s = app.settings["javaPath"].as_str().unwrap_or("").to_string();
    if !s.is_empty() { return s; }
    launch::find_java(&app.paths, 21).map(|p| p.display().to_string()).unwrap_or_default()
}

fn refresh_pc(app: &App, st: &Tune, ctx: &egui::Context) {
    let (pc, c, j) = (st.pc.clone(), ctx.clone(), javaw(app));
    pc.lock().unwrap().busy = true;
    std::thread::spawn(move || { let items = pctweaks::status(&j); let mut p = pc.lock().unwrap(); p.items = Some(items); p.busy = false; c.request_repaint(); });
}

fn page(app: &mut App, st: &mut Tune, ui: &mut egui::Ui) {
    reveal(ui, "tune-head", |ui| head_tabs(ui, "Tune", app.winter, &["FPS Boost", "Video", "Launcher"], &mut st.sub));
    ui.add_space(10.0);
    let mut sa = egui::ScrollArea::vertical().auto_shrink(false).id_salt(("tune", st.sub));
    if let Some(y) = st.scroll.take() { sa = sa.vertical_scroll_offset(y); }
    let o = sa.show(ui, |ui| {
        ui.set_width(ui.available_width() - 6.0);
        // Drift keeps its settings in a narrow column in the middle
        let side = 0.0;
        egui::Frame::new().inner_margin(Margin::symmetric(side as i8, 0)).show(ui, |ui| match st.sub { 0 => perf(app, st, ui), 1 => video(app, st, ui), _ => launcher(app, st, ui) });
        ui.add_space(30.0);
    });
    track_scroll(ui.ctx(), &o);
}

/// A glass card of a fixed width that reports its rect (for click handling / selection outline).
fn card(ui: &mut egui::Ui, winter: bool, w: f32, margin: i8, add: impl FnOnce(&mut egui::Ui)) -> Rect {
    let id = ui.next_auto_id();
    reveal(ui, id, |ui| card_plain(ui, winter, w, margin, add))
}

/// `card` without its own reveal (for blocks that paint over the card afterwards and reveal as a whole).
fn card_plain(ui: &mut egui::Ui, winter: bool, w: f32, margin: i8, add: impl FnOnce(&mut egui::Ui)) -> Rect {
    ui.allocate_ui_with_layout(vec2(w, 0.0), Layout::top_down(Align::Min), |ui| {
        let r = card_frame(Margin::same(margin)).show(ui, |ui| { ui.set_width(w - 2.0 * margin as f32 + 2.0); add(ui) }).response.rect;
        if winter { snow_cap(ui.painter(), r); }
        r
    }).inner
}

// ------------------------------------------------------------------ FPS Boost
fn perf(app: &mut App, st: &mut Tune, ui: &mut egui::Ui) {
    let winter = app.winter;
    let full = ui.available_width();
    let locked = app.busy();
    // Auto-Optimize
    let auto = app.settings["autoAnswers"].clone();
    let status = if app.settings["fpsPreset"] == "auto" && auto.is_object() {
        format!("Active: {} chunks render, {} simulation, tuned for {}", auto["renderDistance"], auto["simulationDistance"],
            match auto["priority"].as_str() { Some("fps") => "ULTRA FPS".into(), Some(p) => p.to_string(), None => "?".into() })
    } else { String::new() };
    reveal(ui, "tune-auto", |ui| lean(ui, "tune-auto", false, |ui| {
    let rect = card_plain(ui, winter, full, 24, |ui| {
        ui.horizontal(|ui| {
            ui.vertical(|ui| {
                ui.set_max_width(full - 220.0);
                ui.spacing_mut().item_spacing.y = 6.0;
                tools_kicker(ui, "Recommended · 5 questions", GOOD);
                ui.label(RichText::new("Auto-Optimize").font(display(26.0)).color(TEXT));
                ui.add(egui::Label::new(RichText::new("You pick render and simulation distance. Orbit tunes the rest for the highest, smoothest frame rate: video settings, Sodium and VulkanMod internals, RAM, garbage collector and CPU priority.").color(MUTED)).wrap());
                if !status.is_empty() { ui.label(RichText::new(&status).size(13.0).color(GOOD)); }
            });
        });
    });
    let btn = Rect::from_center_size(pos2(rect.right() - 75.0, rect.center().y), vec2(100.0, 44.0));
    let resp = ui.interact(rect, ui.scope_id().with("autocard"), Sense::click());
    let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered(), 0.12);
    gold(ui.painter(), btn, 12.0, h, resp.is_pointer_button_down_on());
    ui.painter().text(btn.center() - vec2(10.0, 0.0), Align2::CENTER_CENTER, "Start", FontId::proportional(15.0), ON_ACCENT);
    tools_arrow(ui.painter(), btn.center() + vec2(24.0, 0.0), 5.5, ON_ACCENT);
    if resp.clicked() {
        if locked { app.toast("Close Minecraft first: it overwrites its settings when it exits."); } else { open_wizard(app, st); }
    }
    (rect, ())
    }));

    // Weak PC
    ui.add_space(8.0);
    let mut weak_on = weak::is_on(&app.settings);
    let mut flipped = false;
    card(ui, false, full, 16, |ui| {
        flipped = tools_switch_row(ui, &mut weak_on, if app.settings["hw"]["tier"] == "low" { "Weak PC  ·  recommended for this one" } else { "Weak PC" },
            "One switch for a slow PC: at most 6 chunks, and no clouds, shadows, custom skies or heavy looks mods. Simple capes, a lighter HUD. Turn it off and everything is back as it was.");
    });
    if flipped {
        if locked { app.toast("Close Minecraft first: it overwrites its settings when it exits."); }
        else {
            let (inst, ram) = (app.paths.instance.clone(), app.mem.1 as i64);
            match if weak_on { weak::on(&inst, &mut app.settings, ram) } else { weak::off(&inst, &mut app.settings) } {
                Ok(()) => { st.opts = None; app.persist(); app.reload_mods(ui.ctx()); app.toast(if weak_on { "Weak PC is on. Press Play." } else { "Weak PC is off. Everything is back as it was." }); }
                Err(e) => app.toast(e),
            }
        }
    }

    // Presets
    tools_section(ui, "Presets");
    let w = (full - 28.0) / 3.0;
    let mut chosen = None;
    ui.horizontal_top(|ui| {
           ui.spacing_mut().item_spacing.x = 10.0;
           for (id, name, tag, desc) in options::PRESETS {
               let on = app.settings["fpsPreset"] == id;
               reveal(ui, ("preset", id), |ui| lean(ui, ("preset", id), false, |ui| {
               let r = card_plain(ui, winter, w, 18, |ui| {
                   ui.set_min_height(100.0);
                   ui.spacing_mut().item_spacing.y = 4.0;
                   ui.label(RichText::new(name).font(display(17.0)).color(TEXT));
                   ui.label(RichText::new(tag).size(12.0).color(GOOD).strong());
                   ui.add(egui::Label::new(RichText::new(desc).size(12.5).color(MUTED)).wrap());
               });
               let resp = ui.interact(r, ui.scope_id().with(id), Sense::click());
               if on || resp.hovered() { ui.painter().rect_stroke(r, CornerRadius::same(R), Stroke::new(if on { 1.5 } else { 1.0 }, Color32::from_white_alpha(if on { 150 } else { 50 })), egui::StrokeKind::Inside); }
               if resp.clicked() { chosen = Some((id, name)); }
               (r, ())
               }));
           }
       });
    if let Some((id, name)) = chosen {
        if locked { app.toast("Close Minecraft first: it overwrites these settings when it exits."); }
        else {
            match options::write(&options::file(&app.paths.instance), &options::preset(id).unwrap()) {
                Ok(o) => { st.opts = Some(o); app.settings["fpsPreset"] = id.into(); app.persist(); app.toast(format!("{name} preset applied.")); }
                Err(e) => app.toast(e),
            }
        }
    }

    // System
    tools_section(ui, "System");
    let sw = full;
    let mut changed = false;
    let mut on = app.settings["highPriority"] == true;
    card(ui, false, sw, 16, |ui| { if tools_switch_row(ui, &mut on, "High CPU priority", "Windows runs Minecraft ahead of Discord, browsers and background apps.") { app.settings["highPriority"] = on.into(); changed = true; } });
    ui.add_space(4.0);
    let mut fsr = app.settings["fsrMod"] == true;
    card(ui, false, sw, 16, |ui| {
        if tools_switch_row(ui, &mut fsr, "FSR upscaling + frame generation", "AMD FidelityFX (FSR 1-4, FSR 3 frame generation) through the FSR Reloaded mod, installed when you switch it on and set up in game. Renders the world at a lower resolution and sharpens it back; frame generation adds frames for a little input delay. Biggest gain when the GPU is the limit (1440p/4K, shaders, far render distance). Off is best for PvP.") {
            app.settings["fsrMod"] = fsr.into(); changed = true;
            app.toast(if fsr { "FSR installs when you press Play. Its settings are in game." } else { "FSR turns off at the next Play." });
        }
    });
    ui.add_space(4.0);
    // Renderer + memory + GC (the web keeps these on Play; here they sit with the other FPS switches)
    let mut renderer_changed = false;
    card(ui, false, sw, 16, |ui| {
        ui.spacing_mut().item_spacing.y = 10.0;
        row(ui, "Renderer", "VulkanMod or Sodium's OpenGL. Clashing mods switch off by themselves.", |ui| {
            // right-to-left row: items listed reversed so they read OpenGL | Vulkan
            let mut sel = if app.settings["renderer"] == "vulkan" { 0 } else { 1 };
            ui.add_enabled_ui(!locked, |ui| if segmented(ui, &["Vulkan", "OpenGL"], &mut sel) { app.settings["renderer"] = if sel == 0 { "vulkan" } else { "opengl" }.into(); changed = true; renderer_changed = true; });
        });
        let total = app.mem.1;
        let max = total.saturating_sub(2048).clamp(2048, 32768);
        let mut ram = app.settings["ramMb"].as_u64().unwrap_or(4096).min(max);
        row(ui, "Memory", &format!("{:.1} GB of {:.0} GB. Past ~6 GB it is not faster.", ram as f32 / 1024.0, total as f32 / 1024.0), |ui| {
            ui.spacing_mut().slider_width = 220.0;
            if ui.add(egui::Slider::new(&mut ram, 1024..=max).step_by(512.0).show_value(false)).changed() { app.settings["ramMb"] = ram.into(); changed = true; }
        });
        row(ui, "Garbage collector", "G1 measured fastest here (ZGC halved average FPS in the 2026-12 benches).", |ui| {
            let ids = ["shenandoah", "g1x", "g1"];
            let mut sel = ids.iter().position(|g| app.settings["gc"] == *g).unwrap_or(2);
            if segmented(ui, &["Shenandoah", "G1 tuned", "G1"], &mut sel) { app.settings["gc"] = ids[sel].into(); changed = true; }
        });
    });
    if changed { app.persist(); }
    if renderer_changed { app.reload_mods(ui.ctx()); }

    // This PC
    tools_section(ui, "This PC");
    let (items, busy) = { let p = st.pc.lock().unwrap(); (p.items.clone(), p.busy) };
    let changed_ids: Vec<String> = app.settings["pcTweaks"].as_object().map(|m| m.keys().cloned().collect()).unwrap_or_default();
    card(ui, false, full, 20, |ui| {
        ui.label(RichText::new("Windows settings that cost Minecraft frames. Orbit only changes them when you say so, needs no admin rights, and remembers the old values.").size(13.0).color(MUTED));
        ui.add_space(4.0);
        match &items {
            None => { ui.horizontal(|ui| { ui.spinner(); ui.label(RichText::new("Reading Windows settings...").color(MUTED)); }); }
            Some(list) if list.is_empty() => { ui.label(RichText::new("Nothing to change on this PC.").color(MUTED)); }
            Some(list) => for i in list {
                egui::Frame::new().fill(Color32::from_white_alpha(6)).corner_radius(CornerRadius::same(10)).inner_margin(Margin::symmetric(14, 9)).show(ui, |ui| {
                    ui.set_width(ui.available_width());
                    ui.horizontal(|ui| {
                        tools_dot(ui, if i.done { GOOD } else { WARN });
                        ui.vertical(|ui| {
                            ui.spacing_mut().item_spacing.y = 1.0;
                            ui.label(RichText::new(i.title).color(TEXT).strong());
                            ui.label(RichText::new(i.why).size(12.0).color(MUTED));
                        });
                        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                            let (t, c) = if i.done { (if changed_ids.iter().any(|x| x == i.id) { "Set by Orbit" } else { "Already set" }, GOOD) } else { ("Not set", WARN) };
                            tools_kicker(ui, t, c);
                        });
                    });
                });
            },
        }
        ui.add_space(6.0);
        ui.horizontal(|ui| {
            let todo = items.as_ref().is_some_and(|l| l.iter().any(|i| !i.done));
            if ui.add_enabled_ui(todo && !busy, |ui| candy_button(ui, "Optimize this PC", vec2(132.0, 36.0))).inner.clicked() { st.pc_confirm = true; }
            if !changed_ids.is_empty() && ghost_button(ui, "Undo Orbit's changes").clicked() && !busy {
                let (pc, c, j, saved, sh) = (st.pc.clone(), ui.ctx().clone(), javaw(app), app.settings["pcTweaks"].clone(), app.shared.clone());
                pc.lock().unwrap().busy = true;
                std::thread::spawn(move || {
                    pctweaks::undo(&saved, &j);
                    let items = pctweaks::status(&j);
                    { let mut p = pc.lock().unwrap(); p.items = Some(items); p.busy = false; }
                    let mut s = sh.lock().unwrap();
                    s.settings_patch.push(("pcTweaks".into(), json!({})));
                    s.toast = Some(("Orbit's Windows changes are undone.".into(), std::time::Instant::now()));
                    c.request_repaint();
                });
            }
            if busy && items.is_some() { ui.spinner(); }
        });
    });

    // Your PC (web: pc-report.js)
    tools_section(ui, "Your PC");
    let rep = st.hw.lock().unwrap().clone();
    card(ui, false, full, 20, |ui| match rep {
        None => { ui.horizontal(|ui| { ui.spinner(); ui.label(RichText::new("Reading your hardware...").color(MUTED)); }); }
        Some(r) => {
            ui.horizontal(|ui| {
                tools_kicker(ui, "Your PC", MUTED);
                tag(ui, &format!("{}-END", r.tier.to_uppercase()), r.tier == "high");
                ui.label(RichText::new(format!("{} Hz monitor", r.refresh_hz)).size(12.0).color(DIM));
            });
            ui.add_space(4.0);
            let cpu = r.cpu.replace(" 8-Core Processor", "").replace(" 6-Core Processor", "").replace(" 12-Core Processor", "").replace(" 16-Core Processor", "").trim_start_matches("AMD ").trim_start_matches("Intel(R) ").trim().to_string();
            let ram = format!("{} GB{}", (r.ram_mb as f64 / 1024.0).round(), if r.sticks.is_empty() { String::new() } else { format!(" · {} stick{}{}", r.sticks.len(), if r.sticks.len() > 1 { "s" } else { "" }, if r.sticks[0].1 > 0 { format!(" @ {} MT/s", r.sticks[0].1) } else { String::new() }) });
            ui.columns(3, |c| {
                for (i, (k, v)) in [("GPU", if r.gpu.is_empty() { "Unknown".to_string() } else { r.gpu.clone() }), ("CPU", format!("{cpu} · {} threads", r.threads)), ("RAM", ram)].into_iter().enumerate() {
                    c[i].label(RichText::new(k).size(11.0).color(DIM).strong());
                    c[i].label(RichText::new(v).color(TEXT).strong());
                }
            });
            ui.add_space(6.0);
            for (k, t) in &r.tips {
                ui.horizontal_wrapped(|ui| { tag(ui, k, false); ui.label(RichText::new(t).size(13.0).color(MUTED)); });
            }
        }
    });
}

fn pc_confirm(app: &mut App, st: &mut Tune, ctx: &egui::Context) {
    if !st.pc_confirm { return; }
    let todo: Vec<pctweaks::Item> = st.pc.lock().unwrap().items.clone().unwrap_or_default().into_iter().filter(|i| !i.done).collect();
    let mut close = false;
    let mut go = false;
    let (_, bg) = tools_modal(ctx, "pc", 440.0, |ui| {
        ui.label(RichText::new("Optimize this PC?").font(display(22.0)).color(TEXT));
        ui.add_space(4.0);
        ui.add(egui::Label::new(RichText::new(format!("Orbit will change: {}. You can undo it here any time.", todo.iter().map(|i| i.title).collect::<Vec<_>>().join(", "))).color(MUTED)).wrap());
        ui.add_space(12.0);
        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
            if candy_button(ui, "Optimize", vec2(110.0, 36.0)).clicked() { go = true; }
            if ghost_button(ui, "Cancel").clicked() { close = true; }
        });
    });
    if close || bg { st.pc_confirm = false; }
    if go {
        st.pc_confirm = false;
        let ids: Vec<&'static str> = todo.iter().map(|i| i.id).collect();
        let (pc, c, j, prev, sh) = (st.pc.clone(), ctx.clone(), javaw(app), app.settings["pcTweaks"].clone(), app.shared.clone());
        pc.lock().unwrap().busy = true;
        std::thread::spawn(move || {
            let (saved, errors) = pctweaks::apply(&ids, &j);
            let mut merged = saved;
            if let Some(m) = prev.as_object() { for (k, v) in m { merged.insert(k.clone(), v.clone()); } } // keep the oldest "before" values
            let items = pctweaks::status(&j);
            { let mut p = pc.lock().unwrap(); p.items = Some(items); p.busy = false; }
            let mut s = sh.lock().unwrap();
            s.settings_patch.push(("pcTweaks".into(), Value::Object(merged)));
            s.settings_patch.push(("pcTweaksAsked".into(), true.into()));
            s.toast = Some((if errors.is_empty() { "This PC is tuned for Minecraft. Undo it any time in Tune > FPS Boost.".into() } else { errors.join(" · ") }, std::time::Instant::now()));
            c.request_repaint();
        });
    }
}

// ------------------------------------------------------------------ Auto-Optimize wizard
fn open_wizard(app: &mut App, st: &mut Tune) {
    let cur = options::read(&options::file(&app.paths.instance));
    let a = optimizer::Answers::from_json(&app.settings["autoAnswers"], cur.get("renderDistance").and_then(Value::as_f64).unwrap_or(0.0) as i64, cur.get("simulationDistance").and_then(Value::as_f64).unwrap_or(0.0) as i64);
    st.wiz = Some(Wizard { step: 0, a, result: None });
}

fn choice(ui: &mut egui::Ui, on: bool, title: &str, desc: &str) -> bool {
    let r = egui::Frame::new().fill(Color32::from_white_alpha(if on { 22 } else { 6 })).stroke(Stroke::new(1.0, Color32::from_white_alpha(if on { 120 } else { 20 }))).corner_radius(CornerRadius::same(12)).inner_margin(Margin::symmetric(16, 11))
        .show(ui, |ui| {
            ui.set_width(ui.available_width());
            ui.spacing_mut().item_spacing.y = 2.0;
            ui.label(RichText::new(title).color(TEXT).strong());
            ui.add(egui::Label::new(RichText::new(desc).size(12.5).color(MUTED)).wrap());
        }).response.rect;
    ui.interact(r, ui.scope_id().with(title), Sense::click()).clicked()
}

fn big_slider(ui: &mut egui::Ui, v: &mut i64, min: i64, max: i64, note: &str) {
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 6.0;
        ui.label(RichText::new(v.to_string()).font(display(46.0)).color(TEXT));
        ui.label(RichText::new("chunks").color(MUTED));
    });
    ui.spacing_mut().slider_width = ui.available_width();
    ui.add(egui::Slider::new(v, min..=max).show_value(false));
    ui.horizontal(|ui| { ui.label(RichText::new(min.to_string()).size(11.0).color(DIM)); ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.label(RichText::new(max.to_string()).size(11.0).color(DIM))); });
    ui.label(RichText::new(note).size(13.0).color(GOOD));
}

fn wizard(app: &mut App, st: &mut Tune, ctx: &egui::Context) {
    let Some(mut w) = st.wiz.take() else { return };
    let mut close = false;
    let mut apply = false;
    let hwr = st.hw.lock().unwrap().clone();
    let (_, bg) = tools_modal(ctx, "wizard", 480.0, |ui| {
        // step bar
        let (bar, _) = ui.allocate_exact_size(vec2(ui.available_width(), 4.0), Sense::hover());
        let n = STEPS + 1;
        let seg = (bar.width() - (n as f32 - 1.0) * 6.0) / n as f32;
        for i in 0..n {
            let r = Rect::from_min_size(pos2(bar.left() + i as f32 * (seg + 6.0), bar.top()), vec2(seg, 4.0));
            ui.painter().rect_filled(r, CornerRadius::same(2), if i <= w.step || w.result.is_some() { ACCENT } else { Color32::from_white_alpha(20) });
        }
        ui.add_space(10.0);
        let (kick, title, text): (String, &str, String) = if w.result.is_some() { ("Done".into(), "Optimized", "Applied to the Orbit game folder. Hit PLAY and the stutter meter will show the difference.".into()) }
            else if w.step >= STEPS {
                let det = hwr.as_ref().map(|r| format!("Detected: {:.0} GB RAM, {} Hz monitor, {}.", r.ram_mb as f64 / 1024.0, r.refresh_hz, r.cpu)).unwrap_or_else(|| "Reading your PC...".into());
                ("Ready".into(), "Apply ultra optimization?", det)
            } else {
                let (t, x) = match w.step {
                    0 => ("Render distance", "How far do you want to see? Everything else gets tuned around this."),
                    1 => ("Simulation distance", "How far mobs, crops and redstone keep ticking (singleplayer and your own server). Servers decide this for themselves."),
                    2 => ("What do you play most?", "PvP gets the lowest input lag; survival gets the steadiest frame pacing."),
                    3 => ("What matters more?", ""),
                    _ => ("Heavy extras", "Sound Physics Remastered raycasts every sound on the main game thread, which is a classic source of hitches in fights."),
                };
                (format!("Question {} of {STEPS}", w.step + 1), t, x.into())
            };
        tools_kicker(ui, &kick, MUTED);
        ui.label(RichText::new(title).font(display(26.0)).color(TEXT));
        if !text.is_empty() { ui.add(egui::Label::new(RichText::new(text).color(MUTED)).wrap()); }
        ui.add_space(10.0);
        let a = &mut w.a;
        if let Some(res) = &w.result {
            for c in res { ui.horizontal_wrapped(|ui| { tools_dot(ui, GOOD); ui.label(RichText::new(c).size(13.5).color(TEXT)); }); }
        } else {
            match w.step {
                0 => { let n = if a.render <= 8 { "PvP sweet spot: huge FPS headroom." } else if a.render <= 12 { "Balanced: still very high FPS on a strong GPU." } else { "Far: costs FPS and RAM, and Orbit sizes RAM up to match." }; big_slider(ui, &mut a.render, 2, 32, n); }
                1 => { let n = if a.sim <= 6 { "Lightest on the CPU." } else { "More ticking = more CPU work per frame." }; big_slider(ui, &mut a.sim, 5, 32, n); }
                2 => for (v, t, d) in [("pvp", "PvP", "Duels, practice servers. Uncapped FPS, 1 frame render-ahead, no FOV zoom."), ("both", "Both", "PvP plus survival and building."), ("survival", "Survival / building", "Smoothest pacing: FPS capped at 2x your monitor.")] {
                    if choice(ui, a.play == v, t, d) { a.play = v.into(); }
                },
                3 => for (v, t, d) in [("fps", "ULTRA FPS", "Everything that costs frames goes: clouds, shadows, smooth lighting, mipmaps, particles, animations."), ("balanced", "Balanced", "High FPS but keeps smooth lighting and fast clouds."), ("looks", "Looks", "Keeps the eye candy; still tunes memory, GC and chunk building.")] {
                    if choice(ui, a.priority == v, t, d) { a.priority = v.into(); }
                },
                4 => for (v, t, d) in [(true, "Turn it off", "Recommended for PvP. You can switch it back on under Mods."), (false, "Keep it", "Keep the realistic reverb.")] {
                    if choice(ui, a.trim_mods == v, t, d) { a.trim_mods = v; }
                },
                _ => {
                    for l in [format!("Render {} / simulation {} chunks", a.render, a.sim),
                        format!("Tuned for {}, {}", match a.play.as_str() { "pvp" => "PvP", "both" => "PvP + survival", _ => "survival" }, if a.priority == "fps" { "ULTRA FPS" } else { &a.priority }),
                        "Video settings, Sodium + VulkanMod internals, RAM, garbage collector and CPU priority".into()] {
                        ui.horizontal_wrapped(|ui| { tools_dot(ui, ACCENT); ui.label(RichText::new(l).size(13.5).color(TEXT)); });
                    }
                }
            }
        }
        ui.add_space(14.0);
        ui.horizontal(|ui| {
            if w.step > 0 && w.result.is_none() && ghost_button(ui, "Back").clicked() { w.step -= 1; }
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                let label = if w.result.is_some() { "Done" } else if w.step >= STEPS { "Optimize" } else { "Next" };
                if candy_button(ui, label, vec2(118.0, 38.0)).clicked() {
                    if w.result.is_some() { close = true; } else if w.step < STEPS { w.step += 1; } else { apply = true; }
                }
            });
        });
    });
    if bg && !apply { close = true; }
    if apply {
        if app.busy() { app.toast("Close Minecraft first: it overwrites these settings when it exits."); }
        else {
            let hz = hwr.as_ref().map(|r| r.refresh_hz).unwrap_or(60);
            let p = optimizer::plan(&w.a, app.mem.1 as i64, hz);
            match optimizer::apply(&p, &app.paths.instance) {
                Ok(()) => {
                    let s = &mut app.settings;
                    s["ramMb"] = p.ram_mb.into(); s["gc"] = "g1".into(); s["fixedHeap"] = true.into(); s["highPriority"] = true.into();
                    s["fpsPreset"] = "auto".into(); s["autoAnswers"] = w.a.to_json();
                    if !s["overrides"].is_object() { s["overrides"] = json!({}); }
                    for id in &p.disable_mods { for r in ["opengl", "vulkan"] { s["overrides"][format!("{r}:{id}")] = false.into(); } }
                    app.persist();
                    app.reload_mods(ctx);
                    st.opts = None;
                    w.result = Some(p.changes);
                }
                Err(e) => app.toast(e),
            }
        }
    }
    if !close { st.wiz = Some(w); }
}

// ------------------------------------------------------------------ Video
enum Kind { Range(f64, f64, f64, fn(f64) -> String), Select(&'static [(&'static str, &'static str)], bool), Bool }
fn chunks(v: f64) -> String { format!("{v} chunks") }
fn pct(v: f64) -> String { format!("{}%", (v * 100.0).round()) }
const VIDEO: &[(&str, &str, &str)] = &[
    ("guiScale", "GUI scale", "Size of menus, buttons, text and the hotbar. Your resource packs scale with it."),
    ("renderDistance", "Render distance", "The biggest FPS cost there is."),
    ("simulationDistance", "Simulation distance", "How far mobs and redstone tick (singleplayer)."),
    ("maxFps", "Max FPS", "Unlimited = lowest input lag."),
    ("entityDistanceScaling", "Entity distance", ""),
    ("biomeBlendRadius", "Biome blend", "Off is noticeably faster when chunks load."),
    ("mipmapLevels", "Mipmap levels", ""),
    ("particles", "Particles", ""),
    ("renderClouds", "Clouds", ""),
    ("chunkSectionFadeInTime", "Chunk fade-in", ""),
    ("enableVsync", "VSync", "Off = lower input lag (tearing possible)."),
    ("fullscreen", "Fullscreen", "Exclusive fullscreen paces frames best."),
    ("ao", "Smooth lighting", ""),
    ("entityShadows", "Entity shadows", ""),
    ("cutoutLeaves", "Fancy leaves", ""),
    ("vignette", "Vignette", ""),
    ("fovEffectScale", "FOV effects", "0% = sprinting and speed never zoom your view."),
    ("screenEffectScale", "Distortion effects", ""),
];
fn kind(key: &str) -> Kind {
    match key {
        "guiScale" => Kind::Select(&[("0", "Auto (largest)"), ("1", "1 (tiny)"), ("2", "2 (small)"), ("3", "3 (medium)"), ("4", "4 (large)")], true),
        "renderDistance" => Kind::Range(2.0, 32.0, 1.0, chunks),
        "simulationDistance" => Kind::Range(5.0, 32.0, 1.0, chunks),
        "maxFps" => Kind::Range(30.0, 260.0, 10.0, |v| if v >= 260.0 { "Unlimited".into() } else { format!("{v}") }),
        "entityDistanceScaling" => Kind::Range(0.5, 5.0, 0.25, pct),
        "biomeBlendRadius" => Kind::Range(0.0, 7.0, 1.0, |v| if v > 0.0 { format!("{0}x{0}", v * 2.0 + 1.0) } else { "Off".into() }),
        "mipmapLevels" => Kind::Range(0.0, 4.0, 1.0, |v| if v > 0.0 { format!("{v}") } else { "Off".into() }),
        "particles" => Kind::Select(&[("0", "All"), ("1", "Decreased"), ("2", "Minimal")], true),
        "renderClouds" => Kind::Select(&[("false", "Off"), ("fast", "Fast"), ("true", "Fancy")], false),
        "chunkSectionFadeInTime" => Kind::Select(&[("0", "Off (instant)"), ("0.75", "On")], true),
        "fovEffectScale" | "screenEffectScale" => Kind::Range(0.0, 1.0, 0.05, pct),
        _ => Kind::Bool,
    }
}

fn video(app: &mut App, st: &mut Tune, ui: &mut egui::Ui) {
    if st.opts.is_none() { st.opts = Some(options::read(&options::file(&app.paths.instance))); }
    let locked = app.busy();
    ui.label(RichText::new(if locked { "Minecraft is running: close it first. It rewrites these settings when it exits." } else { "Saved straight into the game's options. Close Minecraft first: it rewrites them when it exits." }).color(if locked { WARN } else { MUTED }));
    ui.add_space(8.0);
    let opts = st.opts.as_mut().unwrap();
    if opts.is_empty() { empty_state(ui, "No game options yet", "Play once and Minecraft writes its options.txt; they show up here."); return; }
    let mut save: Option<(String, Value)> = None;
    let items: Vec<_> = VIDEO.iter().filter(|(k, ..)| opts.contains_key(*k)).collect();
    let full = ui.available_width();
    let cols = 3;
    let gap = 10.0;
    let w = (full - gap * (cols as f32 - 1.0)) / cols as f32;
    for chunk in items.chunks(cols) {
        ui.horizontal_top(|ui| {
            ui.spacing_mut().item_spacing.x = gap;
            for (key, label, hint) in chunk {
                let val = opts[*key].clone();
                lean(ui, ("video", *key), false, |ui| (card(ui, false, w, 16, |ui| {
                    ui.set_min_height(74.0);
                    ui.add_enabled_ui(!locked, |ui| match kind(key) {
                        Kind::Range(min, max, step, fmt) => {
                            let mut v = val.as_f64().unwrap_or(min);
                            ui.horizontal(|ui| { ui.label(RichText::new(*label).color(TEXT).strong()); ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.label(RichText::new(fmt(v)).color(MUTED))); });
                            ui.spacing_mut().slider_width = ui.available_width();
                            let r = ui.add(egui::Slider::new(&mut v, min..=max).step_by(step).show_value(false));
                            if r.changed() { opts.insert(key.to_string(), v.into()); }
                            if r.drag_stopped() || (r.changed() && !r.dragged()) { save = Some((key.to_string(), v.into())); }
                        }
                        Kind::Select(list, num) => {
                            ui.label(RichText::new(*label).color(TEXT).strong());
                            let cur = match &val { Value::Number(n) => { let f = n.as_f64().unwrap_or(0.0); if f.fract() == 0.0 { format!("{}", f as i64) } else { f.to_string() } } Value::String(s) => s.clone(), v => v.to_string() };
                            let shown = list.iter().find(|(v, _)| *v == cur).map(|x| x.1).unwrap_or(cur.as_str()).to_string();
                            egui::ComboBox::from_id_salt(*key).width(ui.available_width()).selected_text(shown).show_ui(ui, |ui| {
                                for (v, l) in list.iter() { if ui.selectable_label(*v == cur, *l).clicked() { let nv: Value = if num { v.parse::<f64>().unwrap_or(0.0).into() } else { (*v).into() }; opts.insert(key.to_string(), nv.clone()); save = Some((key.to_string(), nv)); } }
                            });
                        }
                        Kind::Bool => {
                            let mut on = val == true;
                            ui.horizontal(|ui| { ui.label(RichText::new(*label).color(TEXT).strong()); ui.with_layout(Layout::right_to_left(Align::Center), |ui| if switch(ui, &mut on) { opts.insert(key.to_string(), on.into()); save = Some((key.to_string(), on.into())); }); });
                        }
                    });
                    if !hint.is_empty() { ui.add(egui::Label::new(RichText::new(*hint).size(12.0).color(DIM)).wrap()); }
                }), ()));
            }
        });
        ui.add_space(10.0);
    }
    if let Some((k, v)) = save {
        if app.busy() { app.toast("Close Minecraft first: it overwrites these settings when it exits."); return; }
        let mut m = Map::new();
        m.insert(k, v);
        match options::write(&options::file(&app.paths.instance), &m) {
            Ok(o) => { st.opts = Some(o); app.settings["fpsPreset"] = "".into(); app.persist(); }
            Err(e) => app.toast(e),
        }
    }
}

// ------------------------------------------------------------------ Launcher
fn field_block(ui: &mut egui::Ui, label: &str, hint: &str, add: impl FnOnce(&mut egui::Ui)) {
    ui.label(RichText::new(label).color(TEXT).strong());
    add(ui);
    if !hint.is_empty() { ui.add(egui::Label::new(RichText::new(hint).size(12.0).color(MUTED)).wrap()); }
    ui.add_space(12.0);
}

fn launcher(app: &mut App, st: &mut Tune, ui: &mut egui::Ui) {
    let w = ui.available_width();
    let locked = app.busy();
    let mut changed = false;
    // version list (network) on first visit
    { let mut v = st.vers.lock().unwrap();
      if !v.loaded { v.loaded = true; let (vv, c, mc) = (st.vers.clone(), ui.ctx().clone(), app.settings["gameVersion"].as_str().unwrap_or("1.21.11").to_string());
        std::thread::spawn(move || { let g = versions::game_versions(); let l = versions::loaders(&mc); let mut v = vv.lock().unwrap(); v.games = g; v.loaders = l; c.request_repaint(); }); } }
    updates_and_setup(app, st, ui, w);
    ui.add_space(10.0);
    setups_card(app, st, ui, w);
    ui.add_space(10.0);
    card(ui, false, w, 20, |ui| {
        ui.spacing_mut().item_spacing.y = 6.0;
        let game = app.settings["gameVersion"].as_str().unwrap_or("1.21.11").to_string();
        let loader = app.settings["loaderVersion"].as_str().unwrap_or("auto").to_string();
        let installed = launch::find_fabric_version(&app.paths, &game, "").ok().and_then(|id| id.split('-').nth(2).map(str::to_string)).unwrap_or_default();
        let (games, loaders, busy) = { let v = st.vers.lock().unwrap(); (v.games.clone(), v.loaders.clone(), v.busy.clone()) };
        let mut pick_game = None;
        let mut pick_loader = None;
        field_block(ui, "Modpack version", "Same modpack, same mods. Loader on Auto uses the newest installed Fabric. Changing Minecraft fetches your mods for that version from Modrinth; switching back brings your old set back untouched.", |ui| {
            ui.horizontal(|ui| {
                ui.add_enabled_ui(!locked && busy.is_none(), |ui| {
                    let mut list = games.clone();
                    if !list.contains(&game) { list.insert(0, game.clone()); }
                    egui::ComboBox::from_id_salt("mcver").width(220.0).selected_text(format!("Minecraft {game}{}", if game == versions::AGENT_MC { " (Orbit HUD)" } else { "" })).show_ui(ui, |ui| {
                        for g in &list { if ui.selectable_label(*g == game, format!("Minecraft {g}{}", if g == versions::AGENT_MC { " (Orbit HUD)" } else { "" })).clicked() && *g != game { pick_game = Some(g.clone()); } }
                    });
                    let auto = format!("Loader: Auto (newest){}", if !installed.is_empty() && loader == "auto" { format!(" · {installed}") } else { String::new() });
                    egui::ComboBox::from_id_salt("ldver").width(240.0).selected_text(if loader == "auto" { auto.clone() } else { format!("Loader {loader}") }).show_ui(ui, |ui| {
                        if ui.selectable_label(loader == "auto", &auto).clicked() { pick_loader = Some("auto".to_string()); }
                        for (l, stable) in &loaders { if ui.selectable_label(*l == loader, format!("Loader {l}{}", if *stable { "" } else { " (beta)" })).clicked() { pick_loader = Some(l.clone()); } }
                    });
                });
                if let Some(b) = &busy { ui.spinner(); ui.label(RichText::new(b).size(12.0).color(MUTED)); }
                else if games.is_empty() { ui.label(RichText::new("Offline: version list unavailable.").size(12.0).color(DIM)); }
            });
        });
        if let Some(l) = pick_loader {
            app.settings["loaderVersion"] = l.clone().into(); changed = true;
            app.toast(if l == "auto" { "Fabric loader: always the newest.".to_string() } else { format!("Fabric loader pinned to {l}. Used once it is installed.") });
        }
        if let Some(to) = pick_game {
            let (vv, c, mods, sets, sh) = (st.vers.clone(), ui.ctx().clone(), app.paths.mods(), app.paths.data.join("modsets"), app.shared.clone());
            vv.lock().unwrap().busy = Some("Working...".into());
            app.shared.lock().unwrap().state = crate::State::Busy("Switching Minecraft".into()); // no Play on half a mods folder
            std::thread::spawn(move || {
                let say = |t: String| { vv.lock().unwrap().busy = Some(t); c.request_repaint(); };
                let r = versions::switch_game(&mods, &sets, &game, &to, &say);
                let l = versions::loaders(&to);
                { let mut v = vv.lock().unwrap(); v.busy = None; v.loaders = l; }
                let mut s = sh.lock().unwrap();
                s.state = crate::State::Idle;
                match r {
                    Ok(msg) => { s.settings_patch.push(("gameVersion".into(), to.into())); s.settings_patch.push(("loaderVersion".into(), "auto".into())); s.toast = Some((msg, std::time::Instant::now())); }
                    Err(e) => s.toast = Some((e, std::time::Instant::now())),
                }
                c.request_repaint();
            });
        }
        let mut name = app.settings["offlineName"].as_str().unwrap_or("").to_string();
        field_block(ui, "Cracked name", "For Cracked mode: singleplayer and cracked (offline-mode) servers such as your own. Premium servers need the Microsoft login.", |ui| {
            if tools_field(ui, &mut name, "Player", 260.0).changed() {
                let clean: String = name.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '_').take(16).collect();
                app.settings["offlineName"] = clean.into(); changed = true;
            }
        });
        let mut java = app.settings["javaPath"].as_str().unwrap_or("").to_string();
        field_block(ui, "Java", &st.java_auto, |ui| { if tools_field(ui, &mut java, "Leave empty to auto-detect Java 21", w - 40.0).changed() { app.settings["javaPath"] = java.into(); changed = true; } });
        let mut extra = app.settings["extraJvmArgs"].as_str().unwrap_or("").to_string();
        field_block(ui, "Extra JVM arguments", "", |ui| { if tools_field(ui, &mut extra, "-Dsome.flag=true", w - 40.0).changed() { app.settings["extraJvmArgs"] = extra.into(); changed = true; } });
    });
    ui.add_space(10.0);
    card(ui, false, w, 20, |ui| {
        ui.spacing_mut().item_spacing.y = 14.0;
        for (key, title, hint, default) in [
            ("stutterMeter", "Stutter meter", "Times every input poll inside the game. Costs nothing measurable.", true),
            ("closeOnLaunch", "Close Orbit when the game starts", "Closes the window once Minecraft is up; playtime and history are still recorded. Open Orbit again any time.", true),
            ("hideWhilePlaying", "Minimise launcher while playing", "When Orbit stays open: tucks it away while you play; it comes back with your stats when you quit.", true),
            ("allowMulti", "Allow more than one game", "Play stays open while Minecraft runs, so you can start a second game, for example on another account.", true),
            ("boostAsk", "Close background apps before playing", "Each time you press Play, Orbit lists apps using RAM, CPU or GPU and closes the ones you tick.", true),
            ("fixedHeap", "Fixed heap", "Claims all its memory at start, so the heap never resizes mid-game (needs about 3 GB spare).", false),
            ("menuFont", "Smooth menu font", "Button text in Poppins, tinted to your menu background. Chat and HUD keep Minecraft's font.", false),
            ("reduceMotion", "Reduce motion", "Stops the panorama pan, snow and twinkling in this launcher.", false),
        ] {
            let mut on = app.settings[key].as_bool().unwrap_or(default);
            if tools_switch_row(ui, &mut on, title, hint) { app.settings[key] = on.into(); changed = true; }
        }
    });
    ui.add_space(10.0);
    ui.horizontal(|ui| {
        let inst = app.paths.instance.clone();
        for (label, p) in [("Game folder", inst.clone()), ("Logs", inst.join("logs")), ("Crash reports", inst.join("crash-reports")), ("Orbit data", app.paths.data.clone())] {
            if ghost_button(ui, label).clicked() { let _ = std::fs::create_dir_all(&p); sh::open(&p.display().to_string()); }
        }
    });
    ui.add_space(6.0);
    ui.label(RichText::new(match &app.paths.agent { Some(a) => format!("In-game agent: {}", a.display()), None => "In-game agent: not found (HUD, menu theme and capes are off)".into() }).size(12.0).color(DIM));
    ui.label(RichText::new(format!("Orbit native {}", env!("CARGO_PKG_VERSION"))).size(12.0).color(DIM));
    if changed { app.persist(); }
}

// ------------------------------------------------------------------ Launcher: Updates + Your setup (web sub-launcher)
fn updates_and_setup(app: &mut App, st: &mut Tune, ui: &mut egui::Ui, w: f32) {
    let has = *st.has_key.get_or_insert_with(|| crate::update::has_key(&app.paths.data));
    let (checking, msg) = st.upd_msg.lock().unwrap().clone();
    card(ui, false, w, 20, |ui| {
        ui.spacing_mut().item_spacing.y = 6.0;
        field_block(ui, "Updates", if has { "Update key saved on this PC. Clear the box and Save to remove it." } else { "Orbit updates itself on start. If the owner made updates private, paste the key they sent you once." }, |ui| {
            ui.horizontal(|ui| {
                if ui.add_enabled_ui(!checking, |ui| candy_button(ui, if checking { "Checking..." } else { "Check for update" }, vec2(150.0, 36.0))).inner.clicked() {
                    let (m, data, c) = (st.upd_msg.clone(), app.paths.data.clone(), ui.ctx().clone());
                    *m.lock().unwrap() = (true, "Checking...".into());
                    std::thread::spawn(move || {
                        let r = crate::update::check(&data, true);
                        *m.lock().unwrap() = (false, match r { Ok(Some(t)) => t, Ok(None) => "Done.".into(), Err(e) => e });
                        c.request_repaint();
                    });
                }
                if !msg.is_empty() { ui.label(RichText::new(&msg).size(12.5).color(MUTED)); }
            });
            ui.horizontal(|ui| {
                let r = egui::Frame::new().fill(Color32::from_rgba_premultiplied(4, 5, 7, 200)).stroke(Stroke::new(1.0, Color32::from_white_alpha(22))).corner_radius(CornerRadius::same(RB)).inner_margin(Margin::symmetric(12, 8))
                    .show(ui, |ui| ui.add(egui::TextEdit::singleline(&mut st.upd_key).password(true).hint_text(RichText::new("Update key (github_pat_...) - only if Orbit's owner gave you one").color(DIM)).frame(egui::Frame::NONE).vertical_align(Align::Center).desired_width(w - 190.0))).inner;
                let enter = r.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
                if ghost_button(ui, "Save key").clicked() || enter {
                    match crate::update::set_key(&app.paths.data, &st.upd_key) {
                        Ok(h) => { st.has_key = Some(h); st.upd_key.clear(); *st.upd_msg.lock().unwrap() = (false, "Saved.".into()); }
                        Err(e) => *st.upd_msg.lock().unwrap() = (false, e),
                    }
                }
            });
        });
        field_block(ui, "Your setup", "Keep NTx's mods and settings, keep only his mods, or start clean with Orbit's performance mods. Nothing is deleted: removed files go to .orbit/fresh-backups.", |ui| {
            ui.horizontal(|ui| {
                if ghost_button(ui, "Start fresh...").clicked() {
                    if app.busy() { app.toast("Close Minecraft first."); } else { st.fresh = Some(None); }
                }
                ui.label(RichText::new(pack::label(&app.settings)).size(12.5).color(MUTED));
            });
        });
    });
}

/// Setups: named bundles of HUD layout, keybinds/video, packs, perf profile + experiments and mods (crate::setups).
fn setups_card(app: &mut App, st: &mut Tune, ui: &mut egui::Ui, w: f32) {
    if st.setup_list.is_none() { st.setup_list = Some(app.setups()); }
    let list = st.setup_list.clone().unwrap_or_default();
    let active = app.settings["setup"].as_str().unwrap_or("").to_string();
    let data = app.paths.data.clone();
    let mut act: Option<(&str, String)> = None;
    card(ui, false, w, 20, |ui| {
        ui.spacing_mut().item_spacing.y = 6.0;
        field_block(ui, "Setups", "Like Lunar profiles: HUD layout, keybinds and video, resource packs, performance profile and experiments, and which mods are on. Switching saves the current one first and backs everything up (.orbit/setups/.backups). Only while no game runs.", |ui| {
            for n in &list {
                ui.horizontal(|ui| {
                    ui.label(RichText::new(n).color(TEXT).strong());
                    if *n == active { ui.label(RichText::new("active").size(11.5).color(GOOD)); }
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        if *n != active && ghost_button(ui, "Delete").clicked() { act = Some(("delete", n.clone())); }
                        if ghost_button(ui, "Duplicate").clicked() { act = Some(("dup", n.clone())); }
                        if *n != active && ghost_button(ui, "Use").clicked() { act = Some(("use", n.clone())); }
                    });
                });
            }
            ui.horizontal(|ui| {
                let r = egui::Frame::new().fill(Color32::from_rgba_premultiplied(4, 5, 7, 200)).stroke(Stroke::new(1.0, Color32::from_white_alpha(22))).corner_radius(CornerRadius::same(RB)).inner_margin(Margin::symmetric(12, 8))
                    .show(ui, |ui| ui.add(egui::TextEdit::singleline(&mut st.setup_name).hint_text(RichText::new("New setup name (e.g. Bedwars)").color(DIM)).frame(egui::Frame::NONE).vertical_align(Align::Center).desired_width(w - 260.0))).inner;
                let enter = r.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
                if ghost_button(ui, "Save current as new").clicked() || enter { act = Some(("new", st.setup_name.clone())); }
            });
            ui.horizontal(|ui| {
                let mut ask = app.settings["setupAsk"] != false;
                if switch(ui, &mut ask) { app.settings["setupAsk"] = ask.into(); app.persist(); }
                ui.label(RichText::new("Ask which setup when you press Play").size(12.5).color(MUTED));
            });
        });
    });
    let Some((what, name)) = act else { return };
    let r = match what {
        "use" => { app.use_setup(&name, ui.ctx()); Ok(()) }
        "delete" => crate::setups::delete(&data, &app.settings, &name).map(|_| app.toast(format!("{name} moved to .orbit/setups/.trash"))),
        "dup" => {
            let mut k = 2;
            while list.contains(&format!("{name} {k}")) { k += 1; }
            crate::setups::duplicate(&data, &name, &format!("{name} {k}"))
        }
        _ => {
            let inst = app.paths.instance.clone();
            crate::setups::save_new(&data, &inst, &mut app.settings, &name).map(|n| { app.persist(); app.toast(format!("Saved your current setup as {n} (now active)")); st.setup_name.clear(); })
        }
    };
    if let Err(e) = r { app.toast(e); }
    st.setup_list = None;   // re-read
}

/// The pack question (app.js askPack): Some(None) = cancelled, Some(Some((clean, keep settings))) = picked.
pub(crate) fn pack_modal(ctx: &egui::Context, id: &str, force: bool) -> Option<Option<(bool, bool)>> {
    let mut out = None;
    let (_, bg) = tools_modal(ctx, id, 480.0, |ui| {
        ui.label(RichText::new("How do you want to start?").font(display(22.0)).color(TEXT));
        ui.add_space(4.0);
        for p in ["Orbit came with NTx's setup: his mods, resource packs and settings.", "Keep all of it, keep just his mods, or start clean with Orbit's performance mods (Sodium, Lithium, FerriteCore, ImmediatelyFast, Entity Culling).", "Nothing is deleted: anything removed goes to a backup folder in .orbit."] {
            ui.add(egui::Label::new(RichText::new(p).color(MUTED)).wrap());
        }
        ui.add_space(12.0);
        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
            if candy_button(ui, "His mods + settings", vec2(160.0, 36.0)).clicked() { out = Some(Some((false, true))); }
            if ghost_button(ui, "His mods only").clicked() { out = Some(Some((false, false))); }
            if ghost_button(ui, "Start clean").clicked() { out = Some(Some((true, false))); }
            if force && ghost_button(ui, "Cancel").clicked() { out = Some(None); }
        });
    });
    if bg && force && out.is_none() { out = Some(None); }
    out
}

/// Records a pack choice and moves files (MOVES FILES: only after the confirm step).
pub(crate) fn apply_pack(app: &mut App, ctx: &egui::Context, clean: bool, keep: bool) -> bool {
    if app.busy() { app.toast("Close Minecraft first."); return false; }
    match pack::choose(clean, keep, &mut app.settings, &app.paths.instance, &app.paths.data) {
        Ok(msg) => {
            app.persist();
            crate::push_log(&app.shared, format!("[Orbit] start choice: {}{}. {msg}", if clean { "clean" } else { "owner" }, if keep { " + settings" } else { "" }));
            app.toast(if clean { "Clean start: Orbit installs its performance mods when you press Play." } else if keep { "Kept NTx's mods and settings." } else { "Kept NTx's mods, your own settings from now on." });
            app.reload_mods(ctx);
            true
        }
        Err(e) => { app.toast(format!("Start fresh failed: {e}")); false }
    }
}

/// Start fresh: step 1 picks, step 2 says exactly what moves and asks again.
fn start_fresh(app: &mut App, st: &mut Tune, ctx: &egui::Context) {
    match st.fresh {
        None => {}
        Some(None) => if let Some(r) = pack_modal(ctx, "fresh", true) { st.fresh = r.map(Some); },
        Some(Some((clean, keep))) => {
            let (mods, opts, cfg) = pack::preview(&app.paths.instance, clean, keep);
            let mut parts = vec![];
            if mods > 0 { parts.push(format!("{mods} mod{}", if mods == 1 { "" } else { "s" })); }
            if opts { parts.push("options.txt".into()); }
            if cfg > 0 { parts.push(format!("{cfg} config item{}", if cfg == 1 { "" } else { "s" })); }
            let what = if parts.is_empty() { "Nothing needs moving: Orbit just remembers your choice.".to_string() } else { format!("Orbit moves {} to .orbit/fresh-backups. Nothing is deleted; you can put them back by hand.", parts.join(", ")) };
            let (mut back, mut go) = (false, false);
            let (_, bg) = tools_modal(ctx, "fresh2", 460.0, |ui| {
                ui.label(RichText::new(if clean { "Start clean?" } else if keep { "Keep his mods and settings?" } else { "Keep his mods only?" }).font(display(22.0)).color(TEXT));
                ui.add_space(4.0);
                ui.add(egui::Label::new(RichText::new(what).color(MUTED)).wrap());
                if clean { ui.add(egui::Label::new(RichText::new("When you next press Play, Orbit installs Sodium, Lithium, FerriteCore, ImmediatelyFast, Entity Culling and VulkanMod from Modrinth.").size(12.5).color(DIM)).wrap()); }
                if !keep { ui.add(egui::Label::new(RichText::new("Renderer, memory, garbage collector and the other pack settings go back to Orbit's defaults.").size(12.5).color(DIM)).wrap()); }
                ui.add_space(12.0);
                ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                    if candy_button(ui, "Yes, do it", vec2(118.0, 36.0)).clicked() { go = true; }
                    if ghost_button(ui, "Back").clicked() { back = true; }
                });
            });
            if back { st.fresh = Some(None); }
            else if bg { st.fresh = None; }
            if go { st.fresh = None; apply_pack(app, ctx, clean, keep); }
        }
    }
}

// ------------------------------------------------------------------ first run: "Make this PC faster for Minecraft?"
#[derive(Default)]
struct FirstRun { started: bool, items: Arc<Mutex<Option<Vec<pctweaks::Item>>>>, picks: Option<Vec<bool>>, closed: bool }

/// Web initPc: once per PC (settings.pcTweaksAsked unset), Orbit lists the Windows settings that cost FPS, each one
/// switchable. Optimize changes the ticked ones (CHANGES WINDOWS SETTINGS: only from that button); Not now never asks
/// again. Test hook ORBIT_MODAL=pcfirst shows it even when asked. Called every frame (pages::show).
pub(crate) fn first_run(app: &mut App, ctx: &egui::Context) {
    let mut st = std::mem::take(app.state::<FirstRun>());
    if !st.started {
        st.started = true;
        let forced = std::env::var("ORBIT_MODAL").as_deref() == Ok("pcfirst");
        if forced || app.settings["pcTweaksAsked"] != true {
            let (it, c, j) = (st.items.clone(), ctx.clone(), javaw(app));
            std::thread::spawn(move || { *it.lock().unwrap() = Some(pctweaks::status(&j)); c.request_repaint(); });
        } else { st.closed = true; }
    }
    let todo: Option<Vec<pctweaks::Item>> = if st.closed { None } else { st.items.lock().unwrap().as_ref().map(|l| l.iter().filter(|i| !i.done).cloned().collect()) };
    if let Some(todo) = todo {
        if todo.is_empty() { st.closed = true; } else { first_run_modal(app, &mut st, ctx, todo); }
    }
    *app.state::<FirstRun>() = st;
}

fn first_run_modal(app: &mut App, st: &mut FirstRun, ctx: &egui::Context, todo: Vec<pctweaks::Item>) {
    let picks = st.picks.get_or_insert_with(|| vec![true; todo.len()]);
    let (mut later, mut go) = (false, false);
    tools_modal(ctx, "pcfirst", 500.0, |ui| {
        ui.label(RichText::new("Make this PC faster for Minecraft?").font(display(22.0)).color(TEXT));
        ui.add_space(4.0);
        ui.add(egui::Label::new(RichText::new(format!("Orbit found {} Windows setting{} that cost FPS. Pick what to change; you can undo it any time in Tune > FPS Boost.", todo.len(), if todo.len() > 1 { "s" } else { "" })).color(MUTED)).wrap());
        ui.add_space(10.0);
        for (i, it) in todo.iter().enumerate() {
            egui::Frame::new().fill(Color32::from_white_alpha(6)).stroke(Stroke::new(1.0, Color32::from_white_alpha(14))).corner_radius(CornerRadius::same(10)).inner_margin(Margin::symmetric(14, 10)).show(ui, |ui| {
                ui.set_width(ui.available_width());
                tools_switch_row(ui, &mut picks[i], it.title, it.why);
            });
        }
        ui.add_space(12.0);
        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
            if candy_button(ui, "Optimize", vec2(110.0, 36.0)).clicked() { go = true; }
            if ghost_button(ui, "Not now").clicked() { later = true; }
        });
    });
    let ids: Vec<&'static str> = todo.iter().zip(picks.iter()).filter(|(_, p)| **p).map(|(i, _)| i.id).collect();
    if later || (go && ids.is_empty()) { st.closed = true; app.settings["pcTweaksAsked"] = true.into(); app.persist(); }
    else if go {
        st.closed = true;
        let pc = app.state::<Tune>().pc.clone();
        let (c, j, prev, sh) = (ctx.clone(), javaw(app), app.settings["pcTweaks"].clone(), app.shared.clone());
        pc.lock().unwrap().busy = true;
        std::thread::spawn(move || {
            let (saved, errors) = pctweaks::apply(&ids, &j);
            let mut merged = saved;
            if let Some(m) = prev.as_object() { for (k, v) in m { merged.insert(k.clone(), v.clone()); } }
            let items = pctweaks::status(&j);
            { let mut p = pc.lock().unwrap(); p.items = Some(items); p.busy = false; }
            let mut s = sh.lock().unwrap();
            s.settings_patch.push(("pcTweaks".into(), Value::Object(merged)));
            s.settings_patch.push(("pcTweaksAsked".into(), true.into()));
            s.toast = Some((if errors.is_empty() { "This PC is tuned for Minecraft. Undo it any time in Tune > FPS Boost.".into() } else { errors.join(" · ") }, std::time::Instant::now()));
            c.request_repaint();
        });
    }
}
