// What happens between pressing Play and Minecraft starting (app.js startGame + boostBeforePlay): the party
// leader tells the party, the one-time "NTx's pack or clean?" question, then the game booster: background apps
// using RAM/CPU/GPU are listed and only the ticked ones are closed. Test hook ORBIT_MODAL=boost shows the list.
use crate::kit::*;
use crate::{App, State};
use super::super::tune::{booster, pack};
use eframe::egui::{self, Align, Color32, CornerRadius, FontId, Layout, Rect, RichText, Sense, pos2, vec2};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

#[derive(Default, PartialEq, Clone, Copy)]
enum Step { #[default] Idle, Setup, Pack, Scan, Boost }

#[derive(Default)]
pub(crate) struct Pre {
    step: Step,
    scan: Arc<Mutex<Option<Vec<booster::App>>>>,
    list: Vec<booster::App>,
    ticks: Vec<bool>,
    ask_again: bool,
    go: Arc<AtomicBool>, // the close thread is done: launch
    started: bool,
    setups: Vec<String>,
    pick: String,
    ask_setup: bool,
}

fn set_state(app: &App, s: State) {
    let mut sh = app.shared.lock().unwrap();
    sh.state = if s == State::Idle && sh.games.count() > 0 { State::Running } else { s }; // other games still run
}

/// The Play button (and Enter, the explore Join buttons, following the party leader).
pub(crate) fn press(app: &mut App, ctx: &egui::Context) {
    if !app.can_play() || app.state::<Pre>().step != Step::Idle { return; }
    super::super::party::on_play(app);
    // Setups: with two or more, ask which one (unless turned off); applied here, before anything launches
    let list = app.setups();
    if list.len() >= 2 && app.settings["setupAsk"] != false {
        let cur = app.settings["setup"].as_str().unwrap_or("").to_string();
        let st = app.state::<Pre>();
        st.pick = cur; st.setups = list; st.ask_setup = true; st.step = Step::Setup;
        return;
    }
    after_setup(app, ctx);
}

fn after_setup(app: &mut App, ctx: &egui::Context) {
    if !pack::owner_pc() && !app.settings["packChoice"].is_object() { app.state::<Pre>().step = Step::Pack; return; }
    boost(app, ctx);
}

fn boost(app: &mut App, ctx: &egui::Context) {
    if app.settings["boostAsk"] == false { app.state::<Pre>().step = Step::Idle; app.start_game(ctx); return; }
    set_state(app, State::Busy("Checking apps".into()));
    let st = app.state::<Pre>();
    st.step = Step::Scan;
    let (out, c) = (st.scan.clone(), ctx.clone());
    *out.lock().unwrap() = None;
    std::thread::spawn(move || { let l = booster::scan(); *out.lock().unwrap() = Some(l); c.request_repaint(); });
}

/// Every frame (pages::show): the questions, and the launch once the close thread is done.
pub(crate) fn frame(app: &mut App, ctx: &egui::Context) {
    if !app.state::<Pre>().started {
        app.state::<Pre>().started = true;
        if std::env::var("ORBIT_MODAL").as_deref() == Ok("boost") { boost(app, ctx); }
    }
    if app.state::<Pre>().go.swap(false, Ordering::SeqCst) { set_state(app, State::Idle); app.start_game(ctx); }
    match app.state::<Pre>().step {
        Step::Idle => {}
        Step::Setup => setup_modal(app, ctx),
        Step::Pack => if let Some(Some((clean, keep))) = super::super::tune::pack_modal(ctx, "firstpack", false) {
            if super::super::tune::apply_pack(app, ctx, clean, keep) { boost(app, ctx); } else { app.state::<Pre>().step = Step::Idle; }
        },
        Step::Scan => {
            let got = app.state::<Pre>().scan.lock().unwrap().take();
            if let Some(list) = got {
                if list.is_empty() { app.state::<Pre>().step = Step::Idle; set_state(app, State::Idle); app.start_game(ctx); }
                else { let st = app.state::<Pre>(); st.ticks = list.iter().map(|x| x.recommended).collect(); st.list = list; st.ask_again = true; st.step = Step::Boost; }
            }
        }
        Step::Boost => modal(app, ctx),
    }
}

fn setup_modal(app: &mut App, ctx: &egui::Context) {
    let mut st = std::mem::take(app.state::<Pre>());
    let active = app.settings["setup"].as_str().unwrap_or("").to_string();
    let mut choice = None;
    let (_, backdrop) = tools_modal(ctx, "setup", 460.0, |ui| {
        ui.label(RichText::new("Which setup?").font(display(22.0)).color(TEXT));
        ui.add_space(4.0);
        ui.add(egui::Label::new(RichText::new("HUD, keybinds, video, packs and mods for this launch. Changes you make in game stay in the setup you play.").color(MUTED)).wrap());
        ui.add_space(10.0);
        ui.spacing_mut().item_spacing.y = 6.0;
        for n in &st.setups {
            let on = *n == st.pick;
            let r = egui::Frame::new().fill(Color32::from_white_alpha(if on { 22 } else { 6 })).stroke(egui::Stroke::new(1.0, Color32::from_white_alpha(if on { 120 } else { 20 }))).corner_radius(CornerRadius::same(12)).inner_margin(egui::Margin::symmetric(16, 10))
                .show(ui, |ui| { ui.set_width(ui.available_width()); ui.horizontal(|ui| {
                    ui.label(RichText::new(n).color(TEXT).strong());
                    if *n == active { ui.label(RichText::new("last used").size(11.5).color(DIM)); }
                }); }).response.rect;
            if ui.interact(r, ui.scope_id().with(("setup", n)), Sense::click()).clicked() { st.pick = n.clone(); }
        }
        ui.add_space(8.0);
        ui.horizontal(|ui| {
            ui.label(RichText::new("Ask before every launch").size(12.5).color(MUTED));
            switch(ui, &mut st.ask_setup);
        });
        ui.add_space(12.0);
        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
            if candy_button(ui, "Play", vec2(110.0, 36.0)).clicked() { choice = Some(true); }
            if ghost_button(ui, "Cancel").clicked() { choice = Some(false); }
        });
    });
    if backdrop && choice.is_none() { choice = Some(false); }
    let Some(play) = choice else { *app.state::<Pre>() = st; return };
    st.step = Step::Idle;
    let (pick, ask) = (st.pick.clone(), st.ask_setup);
    *app.state::<Pre>() = st;
    if !ask { app.settings["setupAsk"] = false.into(); app.persist(); app.toast("Orbit will use the last setup. Pick another in Tune > Launcher > Setups."); }
    if play && app.use_setup(&pick, ctx) { after_setup(app, ctx); }
}

fn gb(mb: f64) -> String { format!("{:.1}", mb / 1024.0) }

fn modal(app: &mut App, ctx: &egui::Context) {
    let mut st = std::mem::take(app.state::<Pre>());
    let mut choice = None;
    let h = (ctx.content_rect().height() * 0.46).max(160.0);
    tools_modal(ctx, "boost", 620.0, |ui| {
        ui.label(RichText::new("Close background apps before playing?").font(display(22.0)).color(TEXT));
        ui.add_space(4.0);
        ui.add(egui::Label::new(RichText::new("These are using RAM, CPU or GPU that Minecraft could have. Ticked ones are safe to close; unticked ones you probably use. Unsaved work in closed apps is lost.").color(MUTED)).wrap());
        ui.add_space(10.0);
        egui::ScrollArea::vertical().max_height(h).auto_shrink([false, true]).show(ui, |ui| {
            ui.spacing_mut().item_spacing.y = 6.0;
            for (i, x) in st.list.iter().enumerate() {
                // measure first: the row grows with its text (Segoe UI's line height made fixed 46 px rows overlap)
                let w = ui.available_width() - 6.0;
                let use_ = format!("{} MB{}{}", x.ram_mb.round(), if x.cpu >= 0.5 { format!(" · {:.1}% CPU", x.cpu) } else { String::new() }, if x.gpu >= 0.5 { format!(" · {:.1}% GPU", x.gpu) } else { String::new() });
                let ug = ui.painter().layout_no_wrap(use_, FontId::proportional(12.0), MUTED);
                let maxw = (w - 40.0 - 14.0 - ug.size().x - 12.0).max(80.0);
                let name = if x.title.is_empty() { x.name.clone() } else { x.title.clone() };
                let ng = ui.painter().layout(name, FontId::proportional(13.0), TEXT, maxw);
                let wg = ui.painter().layout(x.why.clone(), FontId::proportional(11.5), DIM, maxw);
                let rh = (12.0 + ng.size().y + 2.0 + wg.size().y + 12.0).max(54.0); // 12 px padding top and bottom
                let (r, resp) = ui.allocate_exact_size(vec2(w, rh), Sense::click());
                let p = ui.painter().clone();
                p.rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha(if resp.hovered() { 20 } else { 10 }));
                if x.recommended { p.rect_filled(Rect::from_min_size(r.min + vec2(0.0, 6.0), vec2(2.0, r.height() - 12.0)), CornerRadius::same(1), ACCENT); }
                let mut on = st.ticks[i];
                // a child ui that doesn't move the list's cursor (scope_builder did: rows overlapped)
                let b = tools_check(&mut ui.new_child(egui::UiBuilder::new().max_rect(Rect::from_min_size(pos2(r.left() + 10.0, r.center().y - 9.0), vec2(18.0, 18.0)))), &mut on, true);
                if resp.clicked() && !b { on = !on; }
                st.ticks[i] = on;
                let tx = r.left() + 40.0;
                let top = r.center().y - (ng.size().y + 2.0 + wg.size().y) / 2.0;
                let nh = ng.size().y;
                p.galley(pos2(tx, top), ng, TEXT);
                p.galley(pos2(tx, top + nh + 2.0), wg, DIM);
                p.galley(pos2(r.right() - 14.0 - ug.size().x, r.center().y - ug.size().y / 2.0), ug, MUTED);
            }
        });
        ui.add_space(8.0);
        let n = st.ticks.iter().filter(|t| **t).count();
        let mb: f64 = st.list.iter().zip(&st.ticks).filter(|(_, t)| **t).map(|(x, _)| x.ram_mb).sum();
        ui.horizontal(|ui| {
            ui.label(RichText::new(format!("{n} selected · about {} GB RAM back", gb(mb))).size(12.5).color(GOOD));
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                ui.label(RichText::new("Ask before every launch").size(12.5).color(MUTED));
                switch(ui, &mut st.ask_again);
            });
        });
        ui.add_space(12.0);
        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
            if candy_button(ui, "Close & play", vec2(130.0, 36.0)).clicked() { choice = Some("close"); }
            if ghost_button(ui, "Just play").clicked() { choice = Some("skip"); }
            if ghost_button(ui, "Cancel").clicked() { choice = Some("cancel"); }
        });
    });
    let Some(choice) = choice else { *app.state::<Pre>() = st; return };
    if !st.ask_again { app.settings["boostAsk"] = false.into(); app.persist(); app.toast("Orbit will not ask again. Turn it back on in Tune > Launcher."); }
    let names: Vec<String> = st.list.iter().zip(&st.ticks).filter(|(_, t)| **t).map(|(x, _)| x.name.clone()).collect();
    let list = std::mem::take(&mut st.list);
    st.step = Step::Idle;
    let go = st.go.clone();
    *app.state::<Pre>() = st;
    match choice {
        "cancel" => set_state(app, State::Idle),
        "close" if !names.is_empty() => {
            set_state(app, State::Busy("Closing apps".into()));
            let (sh, c) = (app.shared.clone(), ctx.clone());
            // KILLS the ticked processes (politely first): only reached from the Close & play button.
            std::thread::spawn(move || {
                let (closed, freed) = booster::close(&names, &list);
                sh.lock().unwrap().toast = Some((format!("Closed {} app{}: about {} GB RAM freed for Minecraft.", closed.len(), if closed.len() == 1 { "" } else { "s" }, gb(freed)), std::time::Instant::now()));
                go.store(true, Ordering::SeqCst);
                c.request_repaint();
            });
        }
        _ => { set_state(app, State::Idle); app.start_game(ctx); }
    }
}

