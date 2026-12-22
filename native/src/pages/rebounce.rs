// LiquidRebounce: Dashboard / Boost / Latency / Network / Games & Apps / Privacy. Port of web Orbit's page-nitro
// (ui/rebounce.js + ui/nitro.js). Stats are live; every button that changes the PC asks Windows (UAC) where needed.
pub(crate) mod engine;
pub use engine::start_priority_loop;

use super::tune::booster;
use crate::App;
use crate::kit::*;
use eframe::egui::{self, Align, Color32, CornerRadius, FontId, Layout, Margin, Rect, RichText, Sense, Stroke, pos2, vec2};
use engine::*;
use std::collections::HashMap;
use std::sync::{Arc, Mutex};

#[derive(Default)]
struct Data {
    hist: Vec<[Option<f32>; 3]>, // cpu %, ram %, ping: one per 2 s, the last 2 minutes
    trail: HashMap<String, Vec<Option<f64>>>, // each server's last 64 tries
    status: Option<Status>, status_busy: bool, status_at: f64,
    tweaks: Option<Result<Vec<Tweak>, String>>, tweaks_busy: bool,
    nx_msg: String, nx_log: Vec<String>, nx_busy: bool,
    ping: Option<Vec<PingRow>>, ping_busy: bool,
    dns: Option<DnsBench>, dns_busy: bool, dns_msg: String,
    games: Option<Games>, apps: Option<Vec<booster::App>>, apps_busy: bool, apps_msg: String, app_ticks: Vec<bool>,
    ip: Option<IpInfo>, ip_busy: bool, ip_msg: String,
}
type Sh = Arc<Mutex<Data>>;

#[derive(Default)]
struct Lr { sub: usize, started: bool, loaded: [bool; 6], d: Sh, want: HashMap<String, bool>, group: usize, confirm_boost: bool, confirm_undo: bool, targets: Vec<Target>, live: bool, ping_at: f64, host: String, port: String, prio: Option<bool>, confirm_renew: bool }

const TABS: [&str; 6] = ["Dashboard", "Boost", "Latency", "Network", "Games & Apps", "Privacy"];

fn job(d: &Sh, ctx: &egui::Context, f: impl FnOnce(&Sh) + Send + 'static) {
    let (d, c) = (d.clone(), ctx.clone());
    std::thread::spawn(move || { f(&d); c.request_repaint(); });
}

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32) {
    let mut st = std::mem::take(app.state::<Lr>());
    if !st.started {
        st.started = true;
        st.sub = TABS.iter().position(|x| std::env::var("ORBIT_SUBTAB").is_ok_and(|s| x.to_lowercase().starts_with(&s.to_lowercase()))).unwrap_or(0);
        st.targets = app.settings["lrTargets"].as_array().map(|a| a.iter().filter_map(|t| Some(Target { name: t["name"].as_str()?.into(), host: t["host"].as_str()?.into(), port: t["port"].as_u64()? as u16 })).collect()).unwrap_or_else(default_targets);
    }
    let ctx = ui.ctx().clone();
    let r = center_col(content, 990.0);
    ui.scope_builder(egui::UiBuilder::new().max_rect(r), |ui| page(app, &mut st, ui, t as f64));
    if st.confirm_renew {
        let mut go = false;
        let mut no = false;
        let (_, bg) = tools_modal(&ctx, "renew", 420.0, |ui| {
            ui.label(RichText::new("Renew your connection?").font(display(22.0)));
            ui.add(egui::Label::new(RichText::new("The internet drops for a few seconds (games and calls disconnect). Windows asks for admin.").color(MUTED)).wrap());
            ui.add_space(10.0);
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| { if candy_button(ui, "Renew", vec2(100.0, 36.0)).clicked() { go = true; } if ghost_button(ui, "Cancel").clicked() { no = true; } });
        });
        if go || no || bg { st.confirm_renew = false; }
        if go {
            let before = st.d.lock().unwrap().ip.as_ref().and_then(|i| i.ip.clone());
            st.d.lock().unwrap().ip_msg = "Renewing... (accept the admin prompt)".into();
            job(&st.d, &ctx, move |d| {
                let r = renew();
                let mut g = d.lock().unwrap();
                g.ip_msg = match &r { Ok(i) if i.ip.is_some() && i.ip != before => format!("New public IP: {}", i.ip.clone().unwrap()), Ok(_) => "Connection renewed. Your ISP kept the same public IP (normal for most connections; WARP changes it every time).".into(), Err(e) => e.clone() };
                if let Ok(i) = r { g.ip = Some(i); }
            });
        }
    }
    *app.state::<Lr>() = st;
}

fn logo(ui: &mut egui::Ui) {
    let (r, _) = ui.allocate_exact_size(vec2(44.0, 44.0), Sense::hover());
    let p = ui.painter();
    p.rect_filled(r, CornerRadius::same(10), Color32::from_rgb(14, 16, 19));
    p.rect_stroke(r, CornerRadius::same(10), Stroke::new(1.0, Color32::from_white_alpha(30)), egui::StrokeKind::Inside);
    let pts: Vec<_> = (0..=24).map(|i| { let u = i as f32 / 24.0; let x = r.left() + 9.0 + u * 26.0; let g = (-((u - 0.5) * 4.2).powi(2)).exp(); pos2(x, r.bottom() - 9.0 - g * 22.0) }).collect();
    p.add(egui::Shape::line(pts, Stroke::new(2.4, Color32::from_rgb(70, 200, 120))));
    p.circle_filled(pos2(r.center().x, r.top() + 10.0), 3.6, Color32::WHITE);
}

fn page(app: &mut App, st: &mut Lr, ui: &mut egui::Ui, t: f64) {
    let seg_w: f32 = TABS.iter().map(|x| ui.painter().layout_no_wrap(x.to_string(), FontId::proportional(13.5), TEXT).size().x + 32.0).sum::<f32>() + 6.0;
    let wide = ui.available_width() > seg_w + 440.0;
    let mut s = st.sub;
    reveal(ui, "lr-head", |ui| {
           ui.horizontal(|ui| {
               logo(ui);
               ui.vertical(|ui| {
                   ui.spacing_mut().item_spacing.y = 0.0;
                   ui.label(RichText::new("LiquidRebounce").font(display(24.0)).color(TEXT));
                   ui.label(RichText::new("FPS, ping and smooth gaming. Every change can be undone.").size(13.0).color(MUTED));
               });
               if wide { tools_seg_right(ui, &TABS, &mut s); }
           });
           if !wide { ui.add_space(6.0); segmented(ui, &TABS, &mut s); }
       });
    st.sub = s;
    ui.add_space(14.0);
    let first = !st.loaded[st.sub];
    st.loaded[st.sub] = true;
    let ctx = ui.ctx().clone();
    // measuring stops while another window (a game) is in front
    let awake = ctx.input(|i| i.viewport().focused.unwrap_or(true)) || std::env::var("ORBIT_NO_FOCUS").is_ok();
    // what each tab needs, the first time it opens (and the dashboard every 2 s)
    if st.sub == 0 && awake {
        let mut d = st.d.lock().unwrap();
        if !d.status_busy && (d.status.is_none() || t - d.status_at > 2.0) {
            d.status_busy = true; d.status_at = t; drop(d);
            job(&st.d, &ctx, |d| {
                let s = status();
                let mut g = d.lock().unwrap();
                g.hist.push([Some(s.cpu as f32), Some(s.ram_used as f32 / s.ram_total.max(1) as f32 * 100.0), s.ping.map(|p| p as f32)]);
                let extra = g.hist.len().saturating_sub(60);
                g.hist.drain(..extra);
                g.status = Some(s); g.status_busy = false;
            });
        }
    }
    if (st.sub == 0 || st.sub == 1) && { let d = st.d.lock().unwrap(); d.tweaks.is_none() && !d.tweaks_busy } { load_tweaks(&st.d, &ctx); }
    if st.sub == 2 && (first || (st.live && awake && t - st.ping_at > 3.0)) { st.ping_at = t; ping(st, &ctx); }
    if st.sub == 3 && first { dns_run(&st.d, &ctx); }
    if st.sub == 4 && first { games_load(&st.d, &ctx); apps_scan(&st.d, &ctx); }
    if st.sub == 5 && first { ip_load(&st.d, &ctx); }
    let bar = st.sub == 1 && !st.want.is_empty(); // the unsaved-changes bar keeps its place under the list
    let area = ui.available_rect_before_wrap();
    let list = Rect::from_min_max(area.min, pos2(area.right(), area.bottom() - if bar { 70.0 } else { 0.0 }));
    ui.scope_builder(egui::UiBuilder::new().max_rect(list), |ui| smooth_scroll(ui, &format!("lr{}", st.sub), None, |ui| {
        match st.sub { 0 => dash(app, st, ui), 1 => boost(st, ui), 2 => latency_tab(app, st, ui), 3 => network_tab(st, ui), 4 => games_tab(st, ui), _ => privacy_tab(st, ui) }
        ui.add_space(24.0);
    }));
    if bar { ui.scope_builder(egui::UiBuilder::new().max_rect(Rect::from_min_max(pos2(area.left(), area.bottom() - 60.0), area.max)), |ui| change_bar(st, ui)); }
    confirms(st, &ctx);
    if awake && (st.live || st.sub == 0) { ctx.request_repaint_after(std::time::Duration::from_millis(1000)); }
}

/// Turns tweaks on and off in the background (Windows asks for admin where a tweak needs it), then reads them back.
fn run(st: &mut Lr, ctx: &egui::Context, on: Vec<String>, off: Vec<String>) {
    st.want.clear();
    let mut d = st.d.lock().unwrap();
    if d.nx_busy || on.is_empty() && off.is_empty() { return; }
    let all = d.tweaks.as_ref().and_then(|r| r.as_ref().ok()).cloned().unwrap_or_default();
    d.nx_busy = true; d.nx_log.clear();
    d.nx_msg = format!("Changing {} tweak{}... (accept the admin prompt if Windows asks)", on.len() + off.len(), if on.len() + off.len() == 1 { "" } else { "s" });
    drop(d);
    job(&st.d, ctx, move |d| {
        let (mut ok, mut log) = (true, vec![]);
        for (action, ids) in [("apply", &on), ("undo", &off)] { if !ids.is_empty() { let r = nitro_run(action, ids, &all); ok &= r.0; log.extend(r.1); } }
        let restart = all.iter().any(|t| (on.contains(&t.id) || off.contains(&t.id)) && t.after.to_lowercase().contains("restart"));
        let fresh = nitro_list();
        let mut g = d.lock().unwrap();
        // what Windows shows now decides, not what the script said
        let missed = fresh.as_ref().map(|l| l.iter().filter(|t| on.contains(&t.id) && !t.done).count()).unwrap_or(0);
        g.nx_msg = format!("{}{}", if ok && missed == 0 { "Done.".to_string() } else if missed > 0 { format!("{missed} did not take effect.") } else { "Finished with problems.".into() }, if restart { " Restart the PC to finish." } else { "" });
        g.nx_log = if ok { vec![] } else { log };
        if fresh.is_ok() || g.tweaks.is_none() { g.tweaks = Some(fresh); }
        g.nx_busy = false;
    });
}

fn tweaks(st: &Lr) -> Vec<Tweak> { st.d.lock().unwrap().tweaks.as_ref().and_then(|r| r.as_ref().ok()).cloned().unwrap_or_default() }

fn confirms(st: &mut Lr, ctx: &egui::Context) {
    if !st.confirm_boost && !st.confirm_undo { return; }
    let boost = st.confirm_boost;
    let list: Vec<Tweak> = tweaks(st).into_iter().filter(|t| if boost { t.wanted() } else { t.applied }).collect();
    let (mut go, mut no) = (false, false);
    let (_, bg) = tools_modal(ctx, "boost", 460.0, |ui| {
        ui.label(RichText::new(if boost { format!("Turn on {} tweak{}?", list.len(), if list.len() == 1 { "" } else { "s" }) } else { "Undo everything?".into() }).font(display(22.0)));
        ui.add(egui::Label::new(RichText::new(if boost { "Each one can be undone later." } else { "Every setting Orbit changed goes back to what it was before." }).color(MUTED)).wrap());
        ui.add_space(6.0);
        egui::ScrollArea::vertical().max_height(230.0).show(ui, |ui| for t in &list {
            ui.horizontal(|ui| { tools_dot(ui, if t.admin { WARN } else { GOOD }); ui.add(egui::Label::new(RichText::new(&t.title).color(TEXT)).truncate()); });
        });
        if list.iter().any(|t| t.admin) { ui.add_space(4.0); ui.horizontal(|ui| { tools_dot(ui, WARN); ui.label(RichText::new("needs admin: Windows asks once").size(12.5).color(MUTED)); }); }
        ui.add_space(10.0);
        ui.with_layout(Layout::right_to_left(Align::Center), |ui| { if candy_button(ui, if boost { "Boost" } else { "Undo all" }, vec2(110.0, 36.0)).clicked() { go = true; } if ghost_button(ui, "Cancel").clicked() { no = true; } });
    });
    if go { let ids: Vec<String> = list.into_iter().map(|t| t.id).collect(); if boost { run(st, ctx, ids, vec![]); } else { run(st, ctx, vec![], ids); } }
    if go || no || bg { st.confirm_boost = false; st.confirm_undo = false; }
}

/// "3 changes" with Discard and Apply, under the tweak list while a switch differs from the PC.
fn change_bar(st: &mut Lr, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let busy = st.d.lock().unwrap().nx_busy;
    let (on, off): (Vec<_>, Vec<_>) = st.want.iter().partition(|(_, v)| **v);
    let ids = |v: Vec<(&String, &bool)>| v.into_iter().map(|x| x.0.clone()).collect::<Vec<String>>();
    let (on, off) = (ids(on), ids(off));
    let (mut go, mut drop_all) = (false, false);
    egui::Frame::new().fill(GLASS_HI).stroke(Stroke::new(1.0, Color32::from_white_alpha(30))).corner_radius(CornerRadius::same(R)).inner_margin(Margin::symmetric(18, 10)).show(ui, |ui| {
        ui.set_width(ui.available_width());
        ui.horizontal(|ui| {
            let n = on.len() + off.len();
            ui.label(RichText::new(format!("{n} change{}", if n == 1 { "" } else { "s" })).color(TEXT).strong());
            ui.label(RichText::new([(on.len(), "on"), (off.len(), "off")].iter().filter(|x| x.0 > 0).map(|x| format!("{} {}", x.0, x.1)).collect::<Vec<_>>().join(", ")).color(MUTED));
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                ui.add_enabled_ui(!busy, |ui| { go = candy_button(ui, "Apply", vec2(110.0, 36.0)).clicked(); });
                drop_all = ghost_button(ui, "Discard").clicked();
            });
        });
    });
    if go { run(st, &ctx, on, off); } else if drop_all { st.want.clear(); }
}

fn load_tweaks(d: &Sh, ctx: &egui::Context) {
    { let mut g = d.lock().unwrap(); g.tweaks_busy = true; g.nx_msg = "Reading your PC...".into(); }
    job(d, ctx, |d| { let r = nitro_list(); let mut g = d.lock().unwrap(); g.nx_msg = match &r { Ok(l) => { let back = l.iter().filter(|t| t.reverted()).count(); if back > 0 { format!("Windows put {back} tweak{} back", if back == 1 { "" } else { "s" }) } else { String::new() } }, Err(e) => format!("Could not read the tweaks: {e}") }; g.tweaks = Some(r); g.tweaks_busy = false; });
}

fn glass_w(ui: &mut egui::Ui, w: f32, h: f32, add: impl FnOnce(&mut egui::Ui)) -> Rect {
    let id = ui.next_auto_id();
    reveal(ui, id, |ui| glass_w_plain(ui, w, h, add))
}

/// `glass_w` without its own reveal (cards with a button painted over them reveal as a whole).
fn glass_w_plain(ui: &mut egui::Ui, w: f32, h: f32, add: impl FnOnce(&mut egui::Ui)) -> Rect {
    ui.allocate_ui_with_layout(vec2(w, h), Layout::top_down(Align::Min), |ui| {
        let r = card_frame(Margin::symmetric(18, 14)).show(ui, |ui| { ui.set_width(w - 38.0); ui.set_min_height(h - 30.0); add(ui) }).response.rect;
        r
    }).inner
}

// ------------------------------------------------------------------ Dashboard
fn dash(app: &mut App, st: &mut Lr, ui: &mut egui::Ui) {
    let full = ui.available_width();
    let (s, err, hist, msg, busy) = { let d = st.d.lock().unwrap(); (d.status.clone(), d.tweaks.as_ref().and_then(|r| r.as_ref().err()).cloned(), d.hist.clone(), d.nx_msg.clone(), d.nx_busy) };
    let list = tweaks(st);
    let rec: Vec<&Tweak> = list.iter().filter(|t| t.rec == "do" && t.unavailable.is_empty()).collect();
    let (left, back): (Vec<&Tweak>, usize) = (rec.iter().filter(|t| t.wanted()).copied().collect(), list.iter().filter(|t| t.reverted()).count());
    let ready = !rec.is_empty();
    let frac = if ready { (rec.len() - left.len()) as f32 / rec.len() as f32 } else { 0.0 };
    let any_on = list.iter().any(|t| t.applied);
    let (title, sub) = if let Some(e) = err { ("Tweaks are unavailable".to_string(), e) }
        else if !ready { ("Reading your PC...".into(), "Checking what Windows already does right.".into()) }
        else if left.is_empty() { ("Your PC is boosted".into(), "Every recommended tweak is in effect. Next: check Latency and Network.".into()) }
        else if back > 0 { (format!("{} to go", left.len()), format!("Windows put {back} of them back since you turned them on. Boost sets them again.")) }
        else { (format!("{} to go", left.len()), "Boost turns on every recommended tweak that is still off.".into()) };
    let sub = if busy || !msg.is_empty() && !msg.starts_with("Windows put") { msg.clone() } else { sub };
    let all_done = left.is_empty();
    let buttons = |st: &mut Lr, ui: &mut egui::Ui, w: f32| {
        ui.add_enabled_ui(ready && !busy, |ui| if candy_button(ui, if all_done { "See tweaks" } else { "Boost now" }, vec2(w, 46.0)).clicked() { if all_done { st.sub = 1; } else { st.confirm_boost = true; } });
        if any_on { ui.add_enabled_ui(!busy, |ui| {
            let (r, resp) = ui.allocate_exact_size(vec2(w, 24.0), Sense::click());
            resp.widget_info(|| egui::WidgetInfo::labeled(egui::WidgetType::Button, !busy, "Undo everything"));
            ui.painter().text(r.center(), egui::Align2::CENTER_CENTER, "Undo everything", FontId::proportional(12.5), if resp.hovered() { TEXT } else { MUTED });
            if resp.clicked() { st.confirm_undo = true; }
        }); }
    };
    let score = |ui: &egui::Ui, c: egui::Pos2, rad: f32| {
        let f = ui.ctx().animate_value_with_time(egui::Id::unique("lr-score"), frac, 0.6);
        ring(ui.painter(), c, rad, rad * 0.14, f, if frac > 0.99 { GOOD } else { ACCENT });
        ui.painter().text(c - vec2(0.0, rad * 0.1), egui::Align2::CENTER_CENTER, if ready { format!("{:.0}", f * 100.0) } else { "--".into() }, display(rad * 0.62), TEXT);
        ui.painter().text(c + vec2(0.0, rad * 0.37), egui::Align2::CENTER_CENTER, "BOOSTED %", FontId::proportional((rad * 0.18).clamp(9.5, 13.0)), MUTED);
    };
    reveal(ui, "lr-ready", |ui| glass_w_plain(ui, full, 150.0, |ui| { ui.horizontal(|ui| {
           let (r, _) = ui.allocate_exact_size(vec2(116.0, 116.0), Sense::hover());
           score(ui, r.center(), 52.0);
           ui.add_space(16.0);
           ui.allocate_ui_with_layout(vec2((ui.available_width() - 190.0).max(120.0), 116.0), Layout::top_down(Align::Min), |ui| {
               ui.add_space(18.0);
               ui.spacing_mut().item_spacing.y = 4.0;
               ui.label(RichText::new(&title).font(display(24.0)).color(TEXT));
               ui.add(egui::Label::new(RichText::new(&sub).size(13.5).color(MUTED)).wrap());
           });
           ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.vertical(|ui| {
               ui.add_space(if any_on { 18.0 } else { 34.0 });
               buttons(st, ui, 150.0);
           }));
       }); }));
    ui.add_space(10.0);
    // live graphs, the last two minutes
    let gap = 10.0;
    let w3 = (full - 2.0 * gap) / 3.0;
    let gb = |mb: u64| format!("{:.1}", mb as f64 / 1024.0);
    let ping_col = match s.as_ref().and_then(|s| s.ping) { Some(p) => ms_col(Some(p)), None => MUTED };
    ui.horizontal_top(|ui| {
        ui.spacing_mut().item_spacing.x = gap;
        for (k, name, value, unit, col, min_top) in [
            (0, "CPU", s.as_ref().map(|s| s.cpu.to_string()), "%".to_string(), ACCENT, 100.0),
            (1, "Memory", s.as_ref().map(|s| gb(s.ram_used)), s.as_ref().map(|s| format!("of {} GB", gb(s.ram_total))).unwrap_or_default(), ACCENT, 100.0),
            (2, "Ping", s.as_ref().map(|s| s.ping.map(|p| p.to_string()).unwrap_or("--".into())), "ms to Cloudflare".into(), ping_col, 40.0f32)] {
            glass_w(ui, w3, 132.0, |ui| {
                ui.spacing_mut().item_spacing.y = 2.0;
                tools_kicker(ui, name, MUTED);
                ui.horizontal(|ui| { ui.spacing_mut().item_spacing.x = 5.0; ui.label(RichText::new(value.unwrap_or("--".into())).font(display(26.0)).color(if k == 2 { col } else { TEXT })); ui.label(RichText::new(unit).size(12.0).color(MUTED)); });
                let (r, _) = ui.allocate_exact_size(vec2(ui.available_width(), 42.0), Sense::hover());
                let v: Vec<Option<f32>> = hist.iter().map(|h| h[k]).collect();
                spark(ui.painter(), r, &v, 60, v.iter().flatten().fold(min_top, |a, b| a.max(*b)), col);
            });
        }
    });
    ui.add_space(10.0);
    let w2 = (full - gap) / 2.0;
    ui.horizontal_top(|ui| {
        ui.spacing_mut().item_spacing.x = gap;
        glass_w(ui, w2, 190.0, |ui| {
            tools_kicker(ui, "Still off", MUTED);
            ui.add_space(4.0);
            if ready && left.is_empty() { ui.label(RichText::new("Nothing. All recommended tweaks are in effect.").color(MUTED)); }
            for t in left.iter().take(4) {
                ui.horizontal(|ui| {
                    tools_dot(ui, WARN);
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| { if t.reverted() { tag(ui, "PUT BACK", false); } ui.with_layout(Layout::left_to_right(Align::Center), |ui| ui.add(egui::Label::new(RichText::new(&t.title).color(TEXT)).truncate())); });
                });
            }
            if left.len() > 4 && arrow_link(ui, &format!("{} more", left.len() - 4), true, 13.0).clicked() { st.sub = 1; }
        });
        glass_w(ui, w2, 190.0, |ui| {
            tools_kicker(ui, "Checks", MUTED);
            ui.add_space(4.0);
            if let Some(s) = &s {
                for (ok, text) in [(s.online, if s.online { "Internet connected".to_string() } else { "No internet".into() }), (s.os_ok, if s.os_ok { format!("{} supported", s.os_name) } else { format!("{} is too old for some tweaks", s.os_name) }),
                    (s.warp_on, if s.warp_on { "IP hidden by WARP".into() } else { "Your real IP is visible to servers".into() })] {
                    ui.horizontal(|ui| { tools_dot(ui, if ok { GOOD } else { WARN }); ui.label(RichText::new(text).color(TEXT)); });
                }
                ui.add_space(4.0);
                let mut on = st.prio.unwrap_or(s.auto_priority);
                if tools_switch_row(ui, &mut on, "High priority for games", "Windows gives a running game the CPU first.") { st.prio = Some(set_auto_priority(on)); if !on { app.toast("Running games go back to normal priority within 10 seconds."); } }
            } else { ui.label(RichText::new("Checking...").color(MUTED)); }
        });
    });
}

// ------------------------------------------------------------------ Boost (Nitro tweaks)
fn boost(st: &mut Lr, ui: &mut egui::Ui) {
    const GROUPS: [(&str, &str); 7] = [("", "All"), ("gaming", "Gaming"), ("minecraft", "Minecraft"), ("network", "Network"), ("startup", "Startup"), ("bloat", "Bloat"), ("privacy", "Privacy")];
    let (msg, log, busy, err) = { let d = st.d.lock().unwrap(); (d.nx_msg.clone(), d.nx_log.clone(), d.nx_busy || d.tweaks_busy, d.tweaks.as_ref().and_then(|r| r.as_ref().err()).cloned()) };
    let list = tweaks(st);
    if list.is_empty() {
        if let Some(e) = err { empty_state(ui, "Tweaks unavailable", &e); } else { ui.horizontal(|ui| { ui.spinner(); ui.label(RichText::new(&msg).color(MUTED)); }); }
        return;
    }
    ui.horizontal(|ui| {
        segmented(ui, &GROUPS.map(|g| g.1), &mut st.group);
        if busy { ui.spinner(); }
        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
            let off: Vec<&Tweak> = list.iter().filter(|t| t.wanted()).collect();
            if !off.is_empty() && small_button(ui, &format!("Switch on {} recommended", off.len()), true, !busy).clicked() { for t in off { st.want.insert(t.id.clone(), true); } }
        });
    });
    if !msg.is_empty() { ui.add_space(4.0); ui.label(RichText::new(&msg).size(13.0).color(MUTED)); }
    if !log.is_empty() {
        ui.add_space(6.0);
        egui::Frame::new().fill(Color32::from_rgba_premultiplied(3, 4, 6, 220)).corner_radius(CornerRadius::same(10)).inner_margin(Margin::same(12)).show(ui, |ui| {
            ui.set_width(ui.available_width());
            for l in log.iter().rev().take(30).rev() { ui.add(egui::Label::new(RichText::new(l).monospace().size(11.5).color(if l.starts_with("ERROR") { WARN } else { MUTED })).wrap()); }
        });
    }
    let group = st.group;
    for (g, name) in GROUPS.iter().skip(1).filter(|g| group == 0 || GROUPS[group].0 == g.0) {
        let items: Vec<&Tweak> = list.iter().filter(|t| t.group == *g).collect();
        if items.is_empty() { continue; }
        ui.add_space(14.0);
        ui.horizontal(|ui| { ui.label(RichText::new(*name).font(display(18.0)).color(TEXT)); ui.label(RichText::new(format!("{} of {} on", items.iter().filter(|t| t.done).count(), items.len())).size(12.0).color(MUTED)); });
        let cols = 2;
        let w = (ui.available_width() - 10.0 * (cols - 1) as f32) / cols as f32;
        for pair in items.chunks(cols) {
            ui.horizontal_top(|ui| { ui.spacing_mut().item_spacing.x = 10.0; for t in pair { tweak_card(st, ui, t, w, busy); } });
            ui.add_space(4.0);
        }
    }
}

fn tweak_card(st: &mut Lr, ui: &mut egui::Ui, t: &Tweak, w: f32, busy: bool) {
    let h = 92.0;
    let r = glass_w(ui, w, h, |ui| { ui.horizontal_top(|ui| {
        ui.allocate_ui_with_layout(vec2(ui.available_width() - 54.0, h - 30.0), Layout::top_down(Align::Min), |ui| {
            ui.spacing_mut().item_spacing.y = 3.0;
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = 6.0;
                let mark = if t.reverted() { "PUT BACK" } else { match t.gain.as_str() { "real" => "REAL GAIN", "placebo" => "PLACEBO", "tradeoff" => "TRADE-OFF", _ => "" } };
                let room = ui.available_width() - if mark.is_empty() { 0.0 } else { 84.0 };
                ui.scope(|ui| { ui.set_max_width(room); ui.add(egui::Label::new(RichText::new(&t.title).color(TEXT).strong()).truncate()); });
                if !mark.is_empty() { tag(ui, mark, t.gain == "real" && !t.reverted()); }
            });
            let why = if t.unavailable.is_empty() { t.why.clone() } else { format!("{} ({})", t.why, t.unavailable) };
            let mut job = egui::text::LayoutJob::simple(why.clone(), FontId::proportional(12.5), MUTED, ui.available_width());
            job.wrap.max_rows = 2;
            ui.add(egui::Label::new(job)).on_hover_text(why);
        });
        ui.with_layout(Layout::right_to_left(Align::Min), |ui| {
            // on but not by Orbit: there is nothing saved to go back to, so the switch only shows it
            let theirs = t.done && !t.applied;
            let mut on = st.want.get(&t.id).copied().unwrap_or(t.done);
            let resp = ui.add_enabled_ui(!busy && t.unavailable.is_empty() && !theirs, |ui| switch(ui, &mut on)).inner;
            if resp { if on == t.done { st.want.remove(&t.id); } else { st.want.insert(t.id.clone(), on); } }
        });
    }); });
    if t.done && !t.applied { ui.interact(r, ui.scope_id().with(("theirs", &t.id)), Sense::hover()).on_hover_text("Already set on this PC before Orbit, so there is nothing to undo."); }
}

// ------------------------------------------------------------------ Latency
fn ping(st: &Lr, ctx: &egui::Context) {
    if st.d.lock().unwrap().ping_busy { return; }
    st.d.lock().unwrap().ping_busy = true;
    let targets = st.targets.clone();
    job(&st.d, ctx, move |d| {
        let r = latency(&targets);
        let mut g = d.lock().unwrap();
        for x in &r { let t = g.trail.entry(format!("{}:{}", x.host, x.port)).or_default(); t.extend(&x.samples); let extra = t.len().saturating_sub(64); t.drain(..extra); }
        g.ping = Some(r); g.ping_busy = false;
    });
}

fn save_targets(app: &mut App, st: &Lr) {
    app.settings["lrTargets"] = st.targets.iter().map(|t| serde_json::json!({ "name": t.name, "host": t.host, "port": t.port })).collect();
    app.persist();
}

fn ms_col(v: Option<u32>) -> Color32 { match v { Some(p) if p < 40 => GOOD, Some(p) if p < 90 => WARN, _ => Color32::from_rgb(240, 170, 120) } }

fn latency_tab(app: &mut App, st: &mut Lr, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let (rows, busy, trail) = { let d = st.d.lock().unwrap(); (d.ping.clone(), d.ping_busy, d.trail.clone()) };
    ui.horizontal(|ui| {
        if ui.add_enabled_ui(!busy, |ui| candy_button(ui, "Test now", vec2(110.0, 36.0))).inner.clicked() { ping(st, &ctx); }
        switch(ui, &mut st.live);
        ui.label(RichText::new("Live").color(TEXT));
        ui.add_space(16.0);
        tools_field(ui, &mut st.host, "server or IP (play.example.net)", 260.0);
        tools_field(ui, &mut st.port, "25565", 90.0);
        if ghost_button(ui, "Add").clicked() {
            let h = st.host.trim().to_string();
            if valid_host(&h) { st.targets.push(Target { name: h.clone(), host: h, port: st.port.trim().parse().unwrap_or(25565) }); st.host.clear(); st.port.clear(); save_targets(app, st); ping(st, &ctx); }
            else { app.toast("That is not a server address."); }
        }
        if busy { ui.spinner(); }
    });
    ui.add_space(10.0);
    let mut remove = None;
    match rows {
        None => { ui.label(RichText::new("Testing...").color(MUTED)); }
        Some(rows) => for (i, r) in rows.iter().enumerate() {
            glass_w(ui, ui.available_width(), 0.0, |ui| {
                ui.horizontal(|ui| {
                    ui.allocate_ui_with_layout(vec2(220.0, 40.0), Layout::top_down(Align::Min), |ui| {
                        ui.set_min_width(220.0);
                        ui.spacing_mut().item_spacing.y = 1.0;
                        ui.label(RichText::new(&r.name).color(TEXT).strong());
                        ui.label(RichText::new(format!("{}:{}", r.host, r.port)).size(12.0).color(DIM));
                    });
                    if let Some(e) = &r.error { ui.label(RichText::new(e).color(WARN)); } else {
                        ui.allocate_ui_with_layout(vec2(110.0, 40.0), Layout::left_to_right(Align::Center), |ui| {
                            ui.set_min_width(110.0);
                            ui.label(RichText::new(r.avg.map(|v| v.to_string()).unwrap_or("--".into())).font(display(26.0)).color(ms_col(r.avg)));
                            ui.label(RichText::new("ms").size(12.0).color(MUTED));
                        });
                        ui.allocate_ui_with_layout(vec2(240.0, 40.0), Layout::left_to_right(Align::Center), |ui| {
                            ui.set_min_width(240.0);
                            for (k, v) in [("min", r.min.map(|v| v.to_string()).unwrap_or("--".into())), ("jitter", format!("{}", r.jitter)), ("loss", format!("{}%", r.loss))] {
                                ui.label(RichText::new(k).size(12.0).color(MUTED)); ui.label(RichText::new(v).size(13.0).color(TEXT).strong());
                            }
                        });
                        let (b, _) = ui.allocate_exact_size(vec2((ui.available_width() - 34.0).max(60.0), 34.0), Sense::hover());
                        let v: Vec<Option<f32>> = trail.get(&format!("{}:{}", r.host, r.port)).unwrap_or(&r.samples).iter().map(|s| s.map(|v| v as f32)).collect();
                        spark(ui.painter(), b, &v, v.len(), v.iter().flatten().fold(60.0, |a, b| a.max(*b)), ms_col(r.avg));
                    }
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| if tools_x(ui) { remove = Some(i); });
                });
            });
            ui.add_space(6.0);
        },
    }
    if let Some(i) = remove { if i < st.targets.len() { st.targets.remove(i); save_targets(app, st); ping(st, &ctx); } }
    ui.add_space(6.0);
    ui.add(egui::Label::new(RichText::new("Measured as connection time to each server, the same route your game takes. Jitter is how much it jumps between tries; loss is tries that never answered.").size(12.5).color(DIM)).wrap());
}

// ------------------------------------------------------------------ Network
fn dns_run(d: &Sh, ctx: &egui::Context) {
    d.lock().unwrap().dns_busy = true;
    job(d, ctx, |d| { let r = dns_bench(); let mut g = d.lock().unwrap(); g.dns = Some(r); g.dns_busy = false; });
}

fn use_dns(st: &Lr, ctx: &egui::Context, servers: Vec<String>) {
    st.d.lock().unwrap().dns_msg = "Switching DNS... (accept the admin prompt)".into();
    job(&st.d, ctx, move |d| { let res = dns_set(Some(&servers)); d.lock().unwrap().dns_msg = res.err().unwrap_or_else(|| "Switched. Put it back any time with the button below.".into()); let b = dns_bench(); d.lock().unwrap().dns = Some(b); });
}

fn network_tab(st: &mut Lr, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let (bench, busy, msg, restore, nx_busy, log) = { let d = st.d.lock().unwrap(); (d.dns.clone(), d.dns_busy, d.dns_msg.clone(), d.status.as_ref().is_some_and(|s| s.dns_restore) || state_dir().join("orbit-dns-prev.json").exists(), d.nx_busy, d.nx_log.clone()) };
    let full = ui.available_width();
    glass_w(ui, full, 0.0, |ui| {
        ui.horizontal(|ui| {
            ui.label(RichText::new("DNS speed").font(display(18.0)).color(TEXT));
            if let Some(b) = &bench { ui.label(RichText::new(format!("Now: {} · {}", b.adapter, if b.current.is_empty() { "automatic".into() } else { b.current.join(", ") })).size(12.5).color(MUTED)); }
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| { 
                if small_button(ui, "Test again", false, !busy).clicked() { dns_run(&st.d, &ctx); }
                if let Some(b) = &bench {
                    let now = b.rows.iter().find(|r| r.current).and_then(|r| r.ms);
                    if let Some(f) = b.rows.first().filter(|f| !f.current && f.ms.is_some_and(|m| now.is_none_or(|n| m + 5 <= n))) { if small_button(ui, &format!("Use {}", f.name), true, !busy).clicked() { use_dns(st, &ctx, f.servers.clone()); } }
                    else if b.rows.iter().any(|r| r.current) { ui.label(RichText::new("You already use a fast one").size(12.5).color(GOOD)); }
                }
                if busy { ui.spinner(); }
             });
        });
        ui.add_space(6.0);
        match &bench {
            None => { ui.label(RichText::new("Timing each DNS server from your connection...").color(MUTED)); }
            Some(b) => {
                let max = b.rows.iter().filter_map(|r| r.ms).max().unwrap_or(1).max(1) as f32;
                for (i, r) in b.rows.iter().enumerate() {
                    egui::Frame::new().fill(Color32::from_white_alpha(if r.current { 12 } else { 5 })).corner_radius(CornerRadius::same(10)).inner_margin(Margin::symmetric(14, 8)).show(ui, |ui| {
                        ui.set_width(ui.available_width());
                        ui.horizontal(|ui| {
                            ui.allocate_ui_with_layout(vec2(250.0, 36.0), Layout::top_down(Align::Min), |ui| {
                        ui.set_min_width(250.0);
                                ui.spacing_mut().item_spacing.y = 1.0;
                                ui.horizontal(|ui| { ui.label(RichText::new(&r.name).color(TEXT).strong()); if i == 0 && r.ms.is_some() { tag(ui, "FASTEST", true); } if r.current { tag(ui, "IN USE", false); } });
                                ui.label(RichText::new(r.servers.join(", ")).size(12.0).color(DIM));
                            });
                            let (m, _) = ui.allocate_exact_size(vec2((ui.available_width() - 190.0).max(80.0), 6.0), Sense::hover());
                            let frac = r.ms.map(|v| (v as f32 / max).max(0.04)).unwrap_or(0.0);
                            tools_bar(ui.painter(), m, frac, match r.ms { Some(v) if v <= 35 => GOOD, Some(v) if v <= 70 => WARN, _ => Color32::from_rgb(240, 170, 120) });
                            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                                if !r.current && ui.small_button("Use").clicked() {
                                    use_dns(st, &ctx, r.servers.clone());
                                }
                                ui.label(RichText::new(r.ms.map(|v| format!("{v} ms")).unwrap_or("no answer".into())).color(TEXT).strong());
                            });
                        });
                    });
                    ui.add_space(4.0);
                }
            }
        }
        ui.horizontal(|ui| {
            if ui.small_button("Flush DNS cache").clicked() { let ok = dns_flush(); st.d.lock().unwrap().dns_msg = if ok { "DNS cache flushed.".into() } else { "Could not flush the DNS cache.".into() }; }
            if restore && ui.small_button("Put my old DNS back").clicked() {
                st.d.lock().unwrap().dns_msg = "Putting your old DNS back... (accept the admin prompt)".into();
                job(&st.d, &ctx, |d| { let res = dns_set(None); d.lock().unwrap().dns_msg = res.err().unwrap_or_else(|| "Your old DNS is back.".into()); let b = dns_bench(); d.lock().unwrap().dns = Some(b); });
            }
            ui.label(RichText::new(&msg).size(12.5).color(MUTED));
        });
    });
    ui.add_space(10.0);
    glass_w(ui, full, 0.0, |ui| {
        ui.horizontal(|ui| {
            ui.vertical(|ui| {
                ui.set_max_width(full - 300.0);
                ui.label(RichText::new("Network fix").font(display(18.0)).color(TEXT));
                ui.add(egui::Label::new(RichText::new("Faster DNS (1.1.1.1 + 9.9.9.9), no Wi-Fi roaming scans, no packet coalescing, Wi-Fi at full power, no update sharing. Prints your ping before and after.").size(12.5).color(MUTED)).wrap());
            });
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                ui.add_enabled_ui(!nx_busy, |ui| {
                    for undo in [true, false] {
                        let clicked = if undo { ghost_button(ui, "Undo").clicked() } else { candy_button(ui, "Run network fix", vec2(150.0, 36.0)).clicked() };
                        if clicked {
                            { let mut d = st.d.lock().unwrap(); d.nx_busy = true; d.dns_msg = format!("{} the network fix... (accept the admin prompt; Wi-Fi drops for a few seconds)", if undo { "Undoing" } else { "Running" }); }
                            job(&st.d, &ctx, move |d| { let r = network(undo); let mut g = d.lock().unwrap(); g.nx_busy = false; match r { Ok(l) => { g.nx_log = l; g.dns_msg = if undo { "Network settings put back.".into() } else { "Network fix done. Your before/after ping is below.".into() }; } Err(e) => g.dns_msg = e } });
                        }
                    }
                });
            });
        });
        if !log.is_empty() { for l in log.iter().rev().take(14).rev() { ui.label(RichText::new(l).monospace().size(11.5).color(MUTED)); } }
    });
}

// ------------------------------------------------------------------ Games & Apps
fn games_load(d: &Sh, ctx: &egui::Context) { job(d, ctx, |d| { let g = games(); d.lock().unwrap().games = Some(g); }); }
fn apps_scan(d: &Sh, ctx: &egui::Context) {
    { let mut g = d.lock().unwrap(); g.apps_busy = true; g.apps_msg = "Looking at what is running...".into(); }
    job(d, ctx, |d| {
        let a = booster::scan();
        let mut g = d.lock().unwrap();
        g.apps_msg = if a.is_empty() { String::new() } else { format!("{} apps using RAM or CPU. Ticked ones are safe to close.", a.len()) };
        g.app_ticks = a.iter().map(|x| x.recommended).collect();
        g.apps = Some(a); g.apps_busy = false;
    });
}

fn games_tab(st: &mut Lr, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let full = ui.available_width();
    let gm = st.d.lock().unwrap().games.clone();
    if st.prio.is_none() { st.prio = Some(auto_priority()); }
    glass_w(ui, full, 0.0, |ui| {
        ui.horizontal(|ui| {
            ui.label(RichText::new("Running now").font(display(18.0)).color(TEXT));
            match &gm { Some(g) if !g.running.is_empty() => for n in &g.running { tag(ui, n.trim_end_matches(".exe"), true); }, Some(_) => { ui.label(RichText::new("No game running").color(DIM)); } None => { ui.spinner(); } }
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                ui.label(RichText::new("High priority for games").color(TEXT));
                let mut on = st.prio.unwrap_or(false);
                if switch(ui, &mut on) { st.prio = Some(set_auto_priority(on)); }
            });
        });
        ui.label(RichText::new("While a game runs, Windows gives it the CPU first. Applies to Minecraft, Roblox, Valorant, CS2, Fortnite and your Steam / Epic games.").size(12.5).color(DIM));
    });
    ui.add_space(10.0);
    let (apps, busy, msg, ticks) = { let d = st.d.lock().unwrap(); (d.apps.clone(), d.apps_busy, d.apps_msg.clone(), d.app_ticks.clone()) };
    glass_w(ui, full, 0.0, |ui| {
        ui.horizontal(|ui| {
            ui.label(RichText::new("Background apps").font(display(18.0)).color(TEXT));
            if ui.add_enabled(!busy, egui::Button::new("Scan").small()).clicked() { apps_scan(&st.d, &ctx); }
            if ui.add_enabled(!busy && apps.as_ref().is_some_and(|a| !a.is_empty()), egui::Button::new("Close ticked").small()).clicked() {
                let list = apps.clone().unwrap_or_default();
                let names: Vec<String> = list.iter().zip(&ticks).filter(|(_, t)| **t).map(|(a, _)| a.name.clone()).collect();
                if names.is_empty() { st.d.lock().unwrap().apps_msg = "Tick the apps to close first.".into(); }
                else {
                    st.d.lock().unwrap().apps_busy = true;
                    job(&st.d, &ctx, move |d| {
                        let (closed, freed) = booster::close(&names, &list);
                        d.lock().unwrap().apps_msg = format!("Closed {} app{}, about {:.1} GB RAM freed.", closed.len(), if closed.len() == 1 { "" } else { "s" }, freed / 1024.0);
                        std::thread::sleep(std::time::Duration::from_millis(1500));
                        let a = booster::scan();
                        let mut g = d.lock().unwrap(); g.app_ticks = a.iter().map(|x| x.recommended).collect(); g.apps = Some(a); g.apps_busy = false;
                    });
                }
            }
            if busy { ui.spinner(); }
            ui.label(RichText::new(&msg).size(12.5).color(MUTED));
        });
        ui.add_space(4.0);
        if let Some(list) = &apps {
            if list.is_empty() { ui.label(RichText::new("Nothing worth closing.").color(DIM)); }
            let mut d = st.d.lock().unwrap();
            for (i, a) in list.iter().enumerate() {
                ui.horizontal(|ui| {
                    if let Some(t) = d.app_ticks.get_mut(i) { tools_check(ui, t, true); }
                    ui.allocate_ui_with_layout(vec2(180.0, 20.0), Layout::left_to_right(Align::Center), |ui| {
                            ui.set_min_width(180.0); ui.label(RichText::new(&a.name).color(TEXT).strong()); });
                    ui.allocate_ui_with_layout(vec2((ui.available_width() - 190.0).max(100.0), 20.0), Layout::left_to_right(Align::Center), |ui| { ui.add(egui::Label::new(RichText::new(if a.why.is_empty() { &a.title } else { &a.why }).size(12.5).color(MUTED)).truncate()); });
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        ui.label(RichText::new(format!("{}% CPU", a.cpu.round())).size(12.5).color(MUTED));
                        ui.label(RichText::new(if a.ram_mb >= 1024.0 { format!("{:.1} GB", a.ram_mb / 1024.0) } else { format!("{} MB", a.ram_mb.round()) }).size(12.5).color(TEXT));
                    });
                });
            }
        }
    });
    ui.add_space(10.0);
    glass_w(ui, full, 0.0, |ui| {
        ui.horizontal(|ui| { ui.label(RichText::new("Your games").font(display(18.0)).color(TEXT)); if let Some(g) = &gm { ui.label(RichText::new(format!("{} found", g.installed.len())).size(12.5).color(MUTED)); } });
        match &gm {
            None => { ui.spinner(); }
            Some(g) if g.installed.is_empty() => { ui.label(RichText::new("No Steam or Epic games found. Minecraft launches from Play.").color(DIM)); }
            Some(g) => {
                let w = (ui.available_width() - 20.0) / 3.0;
                for row in g.installed.chunks(3) {
                    ui.horizontal(|ui| {
                        for x in row {
                            ui.allocate_ui_with_layout(vec2(w, 30.0), Layout::left_to_right(Align::Center), |ui| {
                                tag(ui, x.store, false);
                                ui.add(egui::Label::new(RichText::new(&x.name).color(TEXT)).truncate());
                                if !x.launch.is_empty() { ui.with_layout(Layout::right_to_left(Align::Center), |ui| if ui.small_button("Launch").clicked() { launch(&x.launch); }); }
                            });
                        }
                    });
                }
            }
        }
    });
}

// ------------------------------------------------------------------ Privacy
fn ip_load(d: &Sh, ctx: &egui::Context) {
    d.lock().unwrap().ip_busy = true;
    job(d, ctx, |d| { let i = ip_info(); let s = status(); let mut g = d.lock().unwrap(); g.ip = Some(i); g.status = Some(s); g.ip_busy = false; });
}

fn region(c: &str) -> &str {
    match c { "IN" => "India", "US" => "United States", "GB" => "United Kingdom", "DE" => "Germany", "FR" => "France", "NL" => "Netherlands", "CA" => "Canada", "AE" => "United Arab Emirates", "SG" => "Singapore", "JP" => "Japan", "AU" => "Australia", "PK" => "Pakistan", _ => c }
}

fn privacy_tab(st: &mut Lr, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let full = ui.available_width();
    let (ip, busy, msg, s) = { let d = st.d.lock().unwrap(); (d.ip.clone(), d.ip_busy, d.ip_msg.clone(), d.status.clone()) };
    reveal(ui, "lr-ip", |ui| {
    let r = glass_w_plain(ui, full, 96.0, |ui| {
        tools_kicker(ui, "What the internet sees", MUTED);
        ui.label(RichText::new(match &ip { Some(i) => i.ip.clone().unwrap_or("offline".into()), None => "...".into() }).font(display(28.0)).color(TEXT));
        if let Some(i) = &ip { if i.ip.is_some() { ui.label(RichText::new(format!("{} · {}", region(&i.country), if i.warp { "through Cloudflare WARP (hidden)" } else { "your real connection" })).size(12.5).color(MUTED)); } }
    });
    let mut child = ui.new_child(egui::UiBuilder::new().max_rect(Rect::from_center_size(pos2(r.right() - 80.0, r.center().y), vec2(120.0, 34.0))).layout(Layout::right_to_left(Align::Center)));
    if child.add_enabled(!busy, egui::Button::new("Check again")).clicked() { ip_load(&st.d, &ctx); }
    });
    ui.add_space(10.0);
    let (installed, on) = s.as_ref().map(|s| (s.warp_installed, s.warp_on)).unwrap_or((false, false));
    glass_w(ui, full, 0.0, |ui| {
        ui.label(RichText::new("Change my IP").font(display(18.0)).color(TEXT));
        ui.add_space(4.0);
        let opt = |ui: &mut egui::Ui, title: &str, sub: &str, button: Option<(&str, bool)>| -> bool {
            let mut clicked = false;
            egui::Frame::new().fill(Color32::from_white_alpha(5)).corner_radius(CornerRadius::same(10)).inner_margin(Margin::symmetric(14, 10)).show(ui, |ui| {
                ui.set_width(ui.available_width());
                ui.horizontal(|ui| {
                    ui.vertical(|ui| { ui.set_max_width(full - 220.0); ui.label(RichText::new(title).color(TEXT).strong()); ui.add(egui::Label::new(RichText::new(sub).size(12.5).color(MUTED)).wrap()); });
                    if let Some((label, primary)) = button {
                        ui.with_layout(Layout::right_to_left(Align::Center), |ui| { clicked = if primary { candy_button(ui, label, vec2(110.0, 34.0)).clicked() } else { ghost_button(ui, label).clicked() }; });
                    }
                });
            });
            ui.add_space(4.0);
            clicked
        };
        let warp_sub = if installed { "Routes everything through Cloudflare. Sites and games see a Cloudflare IP, your ISP sees only encrypted traffic. Free. Can add a few ms of ping." } else { "Routes everything through Cloudflare so sites and games see a Cloudflare IP, not yours. Free; install it once, then switch it here." };
        if opt(ui, "Cloudflare WARP", warp_sub, Some((if !installed { "Get WARP" } else if on { "Turn off" } else { "Turn on" }, true))) && !busy {
            if !installed { super::tune::sh::open("https://one.one.one.one/"); st.d.lock().unwrap().ip_msg = "Install WARP from the page that opened, then come back and press Check again.".into(); }
            else {
                { let mut d = st.d.lock().unwrap(); d.ip_busy = true; d.ip_msg = if on { "Turning WARP off...".into() } else { "Connecting through Cloudflare...".into() }; }
                job(&st.d, &ctx, move |d| {
                    let r = warp(!on);
                    let s = status();
                    let mut g = d.lock().unwrap();
                    g.ip_msg = match &r { Ok(i) if s.warp_on => format!("Done. Your IP is now {} (Cloudflare).", i.ip.clone().unwrap_or_default()), Ok(i) => format!("WARP off. Your IP is {}.", i.ip.clone().unwrap_or("back to normal".into())), Err(e) => e.clone() };
                    if let Ok(i) = r { g.ip = Some(i); }
                    g.status = Some(s); g.ip_busy = false;
                });
            }
        }
        if opt(ui, "Renew connection", "Asks your router for a fresh address. You always get a new local IP; a new public IP only if your ISP gives one out. Internet drops for a few seconds.", Some(("Renew", false))) && !busy { st.confirm_renew = true; }
        opt(ui, "Tor or your own VPN", "Lowkey (the browser) can route through Tor or any SOCKS / HTTP proxy. Games need a system VPN like WARP.", None);
        if !msg.is_empty() { ui.label(RichText::new(&msg).size(12.5).color(MUTED)); }
    });

}
