// LiquidRebounce: Dashboard / Boost / Latency / Network / Games & Apps / Privacy. Port of web Orbit's page-nitro
// (ui/rebounce.js + ui/nitro.js). Stats are live; every button that changes the PC asks Windows (UAC) where needed.
mod engine;

use super::tune::booster;
use crate::App;
use crate::kit::*;
use eframe::egui::{self, Align, Color32, CornerRadius, Layout, Margin, Rect, RichText, Sense, Stroke, pos2, vec2};
use engine::*;
use std::collections::HashSet;
use std::sync::{Arc, Mutex};

#[derive(Default)]
struct Data {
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
struct Lr { sub: usize, started: bool, loaded: [bool; 6], d: Sh, ticked: HashSet<String>, targets: Vec<Target>, live: bool, ping_at: f64, host: String, port: String, prio: Option<bool>, confirm_renew: bool }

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
        start_priority_loop();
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
    reveal(ui, "lr-head", |ui| ui.horizontal(|ui| {
        logo(ui);
        ui.vertical(|ui| {
            ui.spacing_mut().item_spacing.y = 0.0;
            ui.label(RichText::new("LiquidRebounce").font(display(24.0)).color(TEXT));
            ui.label(RichText::new("FPS, ping and smooth gaming. Every change can be undone.").size(13.0).color(MUTED));
        });
        let mut s = st.sub;
        if tools_seg_right(ui, &TABS, &mut s) { st.sub = s; }
    }));
    ui.add_space(14.0);
    let first = !st.loaded[st.sub];
    st.loaded[st.sub] = true;
    let ctx = ui.ctx().clone();
    // what each tab needs, the first time it opens (and the dashboard every 4 s)
    {
        let mut d = st.d.lock().unwrap();
        if st.sub == 0 && !d.status_busy && (d.status.is_none() || t - d.status_at > 4.0) { d.status_busy = true; d.status_at = t; drop(d); job(&st.d, &ctx, |d| { let s = status(); let mut g = d.lock().unwrap(); g.status = Some(s); g.status_busy = false; }); }
    }
    if (st.sub == 0 || st.sub == 1) && { let d = st.d.lock().unwrap(); d.tweaks.is_none() && !d.tweaks_busy } { load_tweaks(&st.d, &ctx); }
    if st.sub == 2 && (first || (st.live && t - st.ping_at > 6.0)) { st.ping_at = t; ping(st, &ctx); }
    if st.sub == 3 && first { dns_run(&st.d, &ctx); }
    if st.sub == 4 && first { games_load(&st.d, &ctx); apps_scan(&st.d, &ctx); }
    if st.sub == 5 && first { ip_load(&st.d, &ctx); }
    let o = egui::ScrollArea::vertical().auto_shrink(false).show(ui, |ui| {
        ui.set_width(ui.available_width() - 4.0);
        match st.sub { 0 => dash(app, st, ui), 1 => boost(st, ui), 2 => latency_tab(app, st, ui), 3 => network_tab(st, ui), 4 => games_tab(st, ui), _ => privacy_tab(st, ui) }
        ui.add_space(24.0);
    });
    track_scroll(&ctx, &o);
    if st.live || st.sub == 0 { ctx.request_repaint_after(std::time::Duration::from_millis(1000)); }
}

fn load_tweaks(d: &Sh, ctx: &egui::Context) {
    { let mut g = d.lock().unwrap(); g.tweaks_busy = true; g.nx_msg = "Reading your PC...".into(); }
    job(d, ctx, |d| { let r = nitro_list(); let mut g = d.lock().unwrap(); g.nx_msg = match &r { Ok(l) => format!("{} of {} tweaks on", l.iter().filter(|t| t.applied).count(), l.len()), Err(e) => format!("Could not read the tweaks: {e}") }; g.tweaks = Some(r); g.tweaks_busy = false; });
}

fn glass_w(ui: &mut egui::Ui, w: f32, h: f32, add: impl FnOnce(&mut egui::Ui)) -> Rect {
    let id = ui.next_auto_id();
    reveal(ui, id, |ui| glass_w_plain(ui, w, h, add))
}

/// `glass_w` without its own reveal (cards with a button painted over them reveal as a whole).
fn glass_w_plain(ui: &mut egui::Ui, w: f32, h: f32, add: impl FnOnce(&mut egui::Ui)) -> Rect {
    ui.allocate_ui_with_layout(vec2(w, h), Layout::top_down(Align::Min), |ui| {
        egui::Frame::new().fill(GLASS).stroke(Stroke::new(1.0, Color32::from_white_alpha(18))).corner_radius(CornerRadius::same(R)).inner_margin(Margin::symmetric(18, 14))
            .show(ui, |ui| { ui.set_width(w - 38.0); ui.set_min_height(h - 30.0); add(ui) }).response.rect
    }).inner
}

// ------------------------------------------------------------------ Dashboard
fn dash(app: &mut App, st: &mut Lr, ui: &mut egui::Ui) {
    let full = ui.available_width();
    let (s, tw) = { let d = st.d.lock().unwrap(); (d.status.clone(), d.tweaks.clone()) };
    let list = tw.as_ref().and_then(|r| r.as_ref().ok()).cloned();
    let rec: Vec<&Tweak> = list.iter().flatten().filter(|t| t.rec == "do" && t.unavailable.is_empty()).collect();
    let rec_on = rec.iter().filter(|t| t.applied).count();
    let all_on = list.is_some() && !rec.is_empty() && rec_on == rec.len();
    reveal(ui, "lr-ready", |ui| {
    let r = glass_w_plain(ui, full, 108.0, |ui| {
        ui.add_space(6.0);
        ui.label(RichText::new("Ready to boost your PC?").font(display(22.0)).color(TEXT));
        ui.label(RichText::new(if all_on { "Every recommended tweak is on. Check Latency and Network next." } else { "Applies every recommended tweak in one go. Windows asks for admin once." }).size(13.5).color(MUTED));
    });
    let mut child = ui.new_child(egui::UiBuilder::new().max_rect(Rect::from_center_size(pos2(r.right() - 106.0, r.center().y), vec2(156.0, 50.0))));
    if candy_button(&mut child, if all_on { "Review tweaks" } else { "Start boosting" }, vec2(156.0, 50.0)).clicked() {
        st.sub = 1;
        if !all_on { app.toast("Review the recommended tweaks, then press Apply all recommended. Windows asks for admin once."); }
    }
    });
    ui.add_space(10.0);
    let w4 = (full - 30.0) / 4.0;
    ui.horizontal_top(|ui| {
        ui.spacing_mut().item_spacing.x = 10.0;
        let checks = match &s {
            Some(s) => [(s.online, if s.online { "Internet connected".to_string() } else { "No internet".into() }), (s.os_ok, format!("{} supported", s.os_name)),
                (list.is_some(), if list.is_some() { "Tweak engine ready".into() } else if matches!(tw, Some(Err(_))) { "Tweak engine missing".into() } else { "Reading tweaks...".into() }), (s.warp_on, if s.warp_on { "IP hidden (WARP)".into() } else { "Real IP visible".into() })],
            None => [(false, "Checking...".to_string()), (false, "Checking...".into()), (false, "Checking...".into()), (false, "Checking...".into())],
        };
        for (ok, text) in checks {
            glass_w(ui, w4, 42.0, |ui| { ui.horizontal(|ui| { tools_dot(ui, if ok { GOOD } else { WARN }); ui.label(RichText::new(text).size(13.5).color(TEXT)); }); });
        }
    });
    ui.add_space(10.0);
    let w5 = (full - 40.0) / 5.0;
    ui.horizontal_top(|ui| {
        ui.spacing_mut().item_spacing.x = 10.0;
        let on = list.as_ref().map(|l| l.iter().filter(|t| t.applied).count());
        let gb = |mb: u64| format!("{:.1}", mb as f64 / 1024.0);
        let tiles: [(&str, String, String, String, Color32); 5] = [
            ("Boost", if list.is_some() { format!("{rec_on}/{}", rec.len()) } else { "...".into() }, String::new(), if let Some(o) = on { format!("recommended on · {o} tweaks total") } else { "reading your PC".into() }, TEXT),
            ("Ping", s.as_ref().and_then(|s| s.ping).map(|p| p.to_string()).unwrap_or("--".into()), "ms".into(), "to Cloudflare".into(),
                match s.as_ref().and_then(|s| s.ping) { Some(p) if p < 40 => GOOD, Some(p) if p < 90 => WARN, Some(_) => Color32::from_rgb(240, 170, 120), None => TEXT }),
            ("CPU", s.as_ref().map(|s| s.cpu.to_string()).unwrap_or("--".into()), "%".into(), "in use right now".into(), TEXT),
            ("RAM", s.as_ref().map(|s| gb(s.ram_used)).unwrap_or("--".into()), s.as_ref().map(|s| format!("/{} GB", gb(s.ram_total))).unwrap_or_default(), "in use".into(), TEXT),
            ("Game priority", s.as_ref().map(|s| if s.auto_priority { "On" } else { "Off" }).unwrap_or("--").into(), String::new(), "High priority while games run".into(), TEXT),
        ];
        for (k, v, unit, note, col) in tiles {
            glass_w(ui, w5, 120.0, |ui| {
                ui.spacing_mut().item_spacing.y = 2.0;
                tools_kicker(ui, k, MUTED);
                ui.horizontal(|ui| { ui.spacing_mut().item_spacing.x = 3.0; ui.label(RichText::new(v).font(display(27.0)).color(col)); if !unit.is_empty() { ui.label(RichText::new(unit).size(12.0).color(MUTED)); } });
                ui.add(egui::Label::new(RichText::new(note).size(12.0).color(MUTED)).wrap());
            });
        }
    });
}

// ------------------------------------------------------------------ Boost (Nitro tweaks)
fn boost(st: &mut Lr, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let (tw, msg, log, busy) = { let d = st.d.lock().unwrap(); (d.tweaks.clone(), d.nx_msg.clone(), d.nx_log.clone(), d.nx_busy || d.tweaks_busy) };
    let list = tw.and_then(|r| r.ok()).unwrap_or_default();
    let mut run: Option<(&str, Vec<String>)> = None;
    ui.horizontal(|ui| {
        ui.add_enabled_ui(!busy, |ui| {
            if candy_button(ui, "Apply all recommended", vec2(190.0, 38.0)).clicked() { run = Some(("apply", list.iter().filter(|t| t.rec == "do" && !t.applied && t.unavailable.is_empty()).map(|t| t.id.clone()).collect())); if run.as_ref().unwrap().1.is_empty() { st.d.lock().unwrap().nx_msg = "All recommended tweaks are already on.".into(); run = None; } }
            if ghost_button(ui, "Apply ticked").clicked() { run = Some(("apply", st.ticked.iter().cloned().collect())); }
            if ghost_button(ui, "Undo ticked").clicked() { run = Some(("undo", st.ticked.iter().cloned().collect())); }
        });
        if busy { ui.spinner(); }
        ui.label(RichText::new(&msg).size(13.0).color(MUTED));
    });
    if let Some((action, ids)) = run {
        if ids.is_empty() { st.d.lock().unwrap().nx_msg = "Tick some tweaks first.".into(); }
        else {
            { let mut d = st.d.lock().unwrap(); d.nx_busy = true; d.nx_msg = format!("{} {} tweak{}... (accept the admin prompt if Windows asks)", if action == "apply" { "Applying" } else { "Undoing" }, ids.len(), if ids.len() > 1 { "s" } else { "" }); }
            let all = list.clone();
            let action = action.to_string();
            job(&st.d, &ctx, move |d| {
                let (ok, log) = nitro_run(&action, &ids, &all);
                let fresh = nitro_list();
                let mut g = d.lock().unwrap();
                let on = fresh.as_ref().map(|l| format!("{} of {} tweaks on", l.iter().filter(|t| t.applied).count(), l.len())).unwrap_or_default();
                g.nx_msg = format!("{}{on}{}", if ok { "Done. " } else { "Finished with problems. " }, if action == "apply" { " · restart the PC for everything to kick in" } else { "" });
                g.nx_log = log; g.tweaks = Some(fresh); g.nx_busy = false;
            });
            st.ticked.clear();
        }
    }
    if !log.is_empty() {
        ui.add_space(6.0);
        egui::Frame::new().fill(Color32::from_rgba_premultiplied(3, 4, 6, 220)).corner_radius(CornerRadius::same(10)).inner_margin(Margin::same(12)).show(ui, |ui| {
            ui.set_width(ui.available_width());
            for l in log.iter().rev().take(30).rev() { ui.label(RichText::new(l).monospace().size(11.5).color(if l.starts_with("ERROR") { WARN } else { MUTED })); }
        });
    }
    if list.is_empty() {
        if let Some(Err(e)) = &st.d.lock().unwrap().tweaks { empty_state(ui, "Tweaks unavailable", e); }
        return;
    }
    for (g, name) in [("gaming", "Gaming"), ("minecraft", "Minecraft"), ("network", "Network"), ("startup", "Startup apps"), ("bloat", "Bloat apps"), ("privacy", "Privacy")] {
        let items: Vec<&Tweak> = list.iter().filter(|t| t.group == g).collect();
        if items.is_empty() { continue; }
        ui.add_space(14.0);
        ui.horizontal(|ui| { ui.label(RichText::new(name).font(display(18.0)).color(TEXT)); ui.label(RichText::new(format!("{}/{} on", items.iter().filter(|t| t.applied).count(), items.len())).size(12.0).color(MUTED)); });
        let w = (ui.available_width() - 10.0) / 2.0;
        for pair in items.chunks(2) {
            ui.horizontal_top(|ui| {
                ui.spacing_mut().item_spacing.x = 10.0;
                for t in pair {
                    glass_w(ui, w, 0.0, |ui| {
                        ui.horizontal_top(|ui| {
                            let mut on = st.ticked.contains(&t.id);
                            if tools_check(ui, &mut on, t.unavailable.is_empty()) { if on { st.ticked.insert(t.id.clone()); } else { st.ticked.remove(&t.id); } }
                            ui.vertical(|ui| {
                                ui.spacing_mut().item_spacing.y = 3.0;
                                ui.horizontal_wrapped(|ui| {
                                    ui.spacing_mut().item_spacing.x = 6.0;
                                    ui.label(RichText::new(&t.title).color(TEXT).strong());
                                    if t.applied { tag(ui, "ON", true); }
                                    if t.admin { tag(ui, "ADMIN", false); }
                                    let gain = match t.gain.as_str() { "real" => "REAL GAIN", "small" => "SMALL", "placebo" => "PLACEBO", "tradeoff" => "TRADE-OFF", "privacy" => "PRIVACY", "clean" => "CLEANUP", _ => "" };
                                    if !gain.is_empty() { tag(ui, gain, false); }
                                });
                                let why = if t.unavailable.is_empty() { t.why.clone() } else { format!("{} ({})", t.why, t.unavailable) };
                                ui.add(egui::Label::new(RichText::new(why).size(12.5).color(MUTED)).wrap());
                            });
                        });
                    });
                }
            });
            ui.add_space(8.0);
        }
    }
}

// ------------------------------------------------------------------ Latency
fn ping(st: &Lr, ctx: &egui::Context) {
    if st.d.lock().unwrap().ping_busy { return; }
    st.d.lock().unwrap().ping_busy = true;
    let targets = st.targets.clone();
    job(&st.d, ctx, move |d| { let r = latency(&targets); let mut g = d.lock().unwrap(); g.ping = Some(r); g.ping_busy = false; });
}

fn save_targets(app: &mut App, st: &Lr) {
    app.settings["lrTargets"] = st.targets.iter().map(|t| serde_json::json!({ "name": t.name, "host": t.host, "port": t.port })).collect();
    app.persist();
}

fn ms_col(v: Option<u32>) -> Color32 { match v { Some(p) if p < 40 => GOOD, Some(p) if p < 90 => WARN, _ => Color32::from_rgb(240, 170, 120) } }

fn latency_tab(app: &mut App, st: &mut Lr, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let (rows, busy) = { let d = st.d.lock().unwrap(); (d.ping.clone(), d.ping_busy) };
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
                                ui.label(RichText::new(k).size(12.0).color(DIM)); ui.label(RichText::new(v).size(13.0).color(TEXT).strong());
                            }
                        });
                        let (b, _) = ui.allocate_exact_size(vec2((ui.available_width() - 34.0).max(60.0), 30.0), Sense::hover());
                        let max = r.samples.iter().flatten().cloned().fold(60.0, f64::max);
                        let n = r.samples.len().max(1) as f32;
                        let bw = b.width() / n;
                        for (k, s) in r.samples.iter().enumerate() {
                            let x = b.left() + k as f32 * bw;
                            match s {
                                Some(v) => { let h = ((v / max) as f32 * 30.0).max(2.0); ui.painter().rect_filled(Rect::from_min_max(pos2(x, b.bottom() - h), pos2(x + bw * 0.75, b.bottom())), CornerRadius::same(1), ms_col(Some(*v as u32)).gamma_multiply(0.85)); }
                                None => { ui.painter().rect_filled(Rect::from_min_max(pos2(x, b.top()), pos2(x + bw * 0.75, b.bottom())), CornerRadius::same(1), Color32::from_rgba_unmultiplied(240, 170, 120, 60)); }
                            }
                        }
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

fn network_tab(st: &mut Lr, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let (bench, busy, msg, restore, nx_busy, log) = { let d = st.d.lock().unwrap(); (d.dns.clone(), d.dns_busy, d.dns_msg.clone(), d.status.as_ref().is_some_and(|s| s.dns_restore) || state_dir().join("orbit-dns-prev.json").exists(), d.nx_busy, d.nx_log.clone()) };
    let full = ui.available_width();
    glass_w(ui, full, 0.0, |ui| {
        ui.horizontal(|ui| {
            ui.label(RichText::new("DNS speed").font(display(18.0)).color(TEXT));
            if let Some(b) = &bench { ui.label(RichText::new(format!("Now: {} · {}", b.adapter, if b.current.is_empty() { "automatic".into() } else { b.current.join(", ") })).size(12.5).color(MUTED)); }
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| { if ui.add_enabled(!busy, egui::Button::new("Test again")).clicked() { dns_run(&st.d, &ctx); } if busy { ui.spinner(); } });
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
                                    st.d.lock().unwrap().dns_msg = "Switching DNS... (accept the admin prompt)".into();
                                    let servers = r.servers.clone();
                                    job(&st.d, &ctx, move |d| { let res = dns_set(Some(&servers)); d.lock().unwrap().dns_msg = res.err().unwrap_or_else(|| "Switched. Put it back any time with the button below.".into()); let b = dns_bench(); d.lock().unwrap().dns = Some(b); });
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
