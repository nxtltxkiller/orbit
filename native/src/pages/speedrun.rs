// Speedrun: a one-click legal speedrun instance (the community's verified mods list, MCSR meta) + a starter guide.
// Port of the web page-speedrun (ui/instances.js Speedrun half, src/instances.js speedrun*).
// Test hooks: ORBIT_SR_MC=1.16.5 / ORBIT_SR_CAT=ssg preselect.
#![allow(unused_imports)]
use super::mods_page::look::{self, Confirm, FAINT, Icons};
use super::packs::{self, instances::{self, Inst, SrMod}};
use crate::App;
use crate::kit::*;
use eframe::egui::{self, Align2, Align, Color32, CornerRadius, FontId, Layout, Margin, Rect, RichText, Sense, Stroke, pos2, vec2};
use std::collections::HashMap;
use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex};

const VERSIONS: [(&str, &str); 4] = [("1.16.1", "1.16.1 (most popular)"), ("1.16.5", "1.16.5"), ("1.15.2", "1.15.2"), ("1.20.1", "1.20.1")];
const CATS: [(&str, &str); 2] = [("rsg", "Random seed (RSG)"), ("ssg", "Set seed (SSG)")];
/// Links from the guide: only these sites (main.js LINK_HOSTS).
const LINKS: [(&str, &str); 4] = [("speedrun.com/mc", "https://www.speedrun.com/mc"), ("Guides", "https://www.speedrun.com/mc/guides"), ("MCSR Ranked", "https://mcsrranked.com"), ("Jingle (reset tool)", "https://github.com/DuncanRuns/Jingle")];
const STEPS: [(&str, &str); 5] = [
    ("Play", " the speedrun instance. SpeedRunIGT shows the timer; it starts when you first move."),
    ("Reset", " with Atum's key (F6 by default) whenever a seed looks bad: resetting a lot is normal."),
    ("", "Learn the route: wood, iron and a bucket, find lava for a portal, Nether bastion or fortress for blaze rods, pearls by trading, then the stronghold and the dragon."),
    ("", "Record your run (OBS) and submit it on speedrun.com with the timer visible."),
    ("", "Ready for 1v1 races? MCSR Ranked pairs you with players at your level (1.16.1)."),
];

#[derive(Default)]
struct Inbox { preview: Option<(String, Result<Vec<SrMod>, String>)>, list: Option<Vec<Inst>> }

struct St { mc: usize, cat: usize, preview: HashMap<String, Vec<SrMod>>, err: Option<String>, loading: Option<String>, list: Vec<Inst>, seen_gen: u64, icons: Icons, confirm: Option<Confirm>, inbox: Arc<Mutex<Inbox>> }
impl Default for St {
    fn default() -> Self {
        let mc = std::env::var("ORBIT_SR_MC").ok().and_then(|v| VERSIONS.iter().position(|x| x.0 == v)).unwrap_or(0);
        let cat = if std::env::var("ORBIT_SR_CAT").is_ok_and(|c| c == "ssg") { 1 } else { 0 };
        St { mc, cat, preview: HashMap::new(), err: None, loading: None, list: vec![], seen_gen: 0, icons: Icons::default(), confirm: None, inbox: Default::default() }
    }
}

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, _t: f32) {
    let mut st = std::mem::take(app.state::<St>());
    ui.scope_builder(egui::UiBuilder::new().max_rect(center_col(content, 1120.0)), |ui| page(app, &mut st, ui));
    *app.state::<St>() = st;
}

/// The "Create instance" button and what it is doing (`w` > 0: a big one that wide).
fn create(app: &mut App, ui: &mut egui::Ui, st: &St, job: &str, ready: bool, w: f32) {
    let ctx = ui.ctx().clone();
    let (mc, cat) = (VERSIONS[st.mc].0, CATS[st.cat].0);
    let label = if !job.is_empty() { "Setting up...".to_string() } else { format!("Create {mc} {} instance", cat.to_uppercase()) };
    let on = job.is_empty() && ready;
    let pressed = if w > 0.0 { ui.add_enabled_ui(on, |ui| candy_button(ui, &label, vec2(w, 48.0))).inner.clicked() && on } else { look::primary(ui, &label, false, on).clicked() };
    if pressed {
        let data = app.paths.data.clone();
        if !packs::run_job(&ctx, "Reading the legal mods list", move |say| {
            instances::create_speedrun(&data, mc, cat, say).map(|i| format!("{} is ready with {} legal mods. Press Play, then F6 resets a run.", i.name, i.mods))
        }) { app.toast("Another install is still running."); }
    }
    if !job.is_empty() { ui.spinner(); ui.label(RichText::new(job).size(13.0).color(MUTED)); }
}

fn page(app: &mut App, st: &mut St, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    packs::poll_jobs(app);
    {
        let mut ib = st.inbox.lock().unwrap();
        if let Some((key, r)) = ib.preview.take() {
            if st.loading.as_deref() == Some(key.as_str()) { st.loading = None; }
            match r { Ok(m) => { st.preview.insert(key, m); st.err = None; } Err(e) => st.err = Some(e) }
        }
        if let Some(l) = ib.list.take() { st.list = l.into_iter().filter(|i| i.kind == "speedrun").collect(); }
    }
    let g = instances::GEN.load(Ordering::SeqCst);
    if st.seen_gen != g {
        st.seen_gen = g;
        let (data, ib, c) = (app.paths.data.clone(), st.inbox.clone(), ctx.clone());
        std::thread::spawn(move || { let l = instances::list(&data); ib.lock().unwrap().list = Some(l); c.request_repaint(); });
    }
    let (mc, cat) = (VERSIONS[st.mc].0, CATS[st.cat].0);
    let key = format!("{mc}|{cat}");
    if !st.preview.contains_key(&key) && st.loading.is_none() && st.err.is_none() {
        st.loading = Some(key.clone());
        let (ib, c, k) = (st.inbox.clone(), ctx.clone(), key.clone());
        std::thread::spawn(move || { let r = instances::speedrun_preview(mc, cat); ib.lock().unwrap().preview = Some((k, r)); c.request_repaint(); });
    }
    let job = packs::job_text();
    if !job.is_empty() { ctx.request_repaint_after(std::time::Duration::from_millis(200)); }
    let preview = st.preview.get(&key).cloned();

    look::title(ui, app.winter, "Speedrun", "", |_| {});
    ui.add_space(12.0);
    let o = egui::ScrollArea::vertical().id_salt("sr-scroll").auto_shrink(false).show(ui, |ui| {
        {
        // ---- hero: what speedrunning is + version / category / create
        reveal(ui, "sr-hero", |ui| {
        let r = egui::Frame::new().fill(GLASS).stroke(Stroke::new(1.0, Color32::from_white_alpha(16))).corner_radius(CornerRadius::same(R)).inner_margin(Margin::symmetric(24, 22)).show(ui, |ui| {
            ui.set_width(ui.available_width());
            let w = ui.available_width();
            let lw = (w - 28.0) * 1.2 / 2.2;
            ui.horizontal_top(|ui| {
                ui.spacing_mut().item_spacing.x = 28.0;
                ui.vertical(|ui| {
                    ui.set_width(lw);
                    ui.label(RichText::new("Get into Minecraft speedrunning").font(display(21.0)).color(TEXT));
                    ui.add_space(4.0);
                    let mut job = egui::text::LayoutJob::default();
                    let f = |c: Color32, b: bool| { let mut t = if b { bold(14.5) } else { egui::TextFormat::simple(FontId::proportional(14.5), c) }; t.line_height = Some(23.0); t };
                    job.append("Beat the game as fast as you can. The classic category is ", 0.0, f(MUTED, false));
                    job.append("Any% RSG", 0.0, f(TEXT, true));
                    job.append(": a random seed, kill the Ender Dragon, timer stops. Only mods the speedrun community has verified are allowed, so Orbit builds the setup straight from their official legal-mods list and keeps Orbit's own HUD out of it.", 0.0, f(MUTED, false));
                    job.wrap.max_width = lw;
                    ui.label(job);
                });
                ui.vertical(|ui| {
                    ui.spacing_mut().item_spacing.y = 8.0;
                    label_small(ui, "V\u{200A}E\u{200A}R\u{200A}S\u{200A}I\u{200A}O\u{200A}N");
                    look::subtabs(ui, &VERSIONS.map(|v| v.1), &mut st.mc, true);
                    label_small(ui, "C\u{200A}A\u{200A}T\u{200A}E\u{200A}G\u{200A}O\u{200A}R\u{200A}Y");
                    look::subtabs(ui, &CATS.map(|c| c.1), &mut st.cat, true);
                    ui.add_space(4.0);
                    ui.horizontal(|ui| {
                        create(app, ui, st, &job, preview.as_ref().is_some_and(|p| !p.is_empty()), 0.0);
                    });
                });
            });
        });
        if app.winter { snow_cap(ui.painter(), r.response.rect); }
        });
        ui.add_space(18.0);

        // ---- legal mods | first runs
        let w = ui.available_width();
        let cw = (w - 18.0) / 2.0;
        reveal(ui, "sr-cols", |ui| ui.horizontal_top(|ui| {
            ui.spacing_mut().item_spacing.x = 18.0;
            ui.vertical(|ui| {
                ui.set_width(cw);
                let head = match &preview { Some(p) if !p.is_empty() => format!("{} legal mods for {mc} {}", p.len(), cat.to_uppercase()), _ => "Legal mods".into() };
                ui.label(RichText::new(head).font(display(14.0)).color(MUTED));
                ui.add_space(4.0);
                match &preview {
                    None => { ui.label(RichText::new(match &st.err { Some(e) => format!("Couldn't read the legal mods list: {e}"), None => "Reading the legal mods list...".into() }).size(13.0).color(MUTED)); if st.err.is_some() && look::btn(ui, "Try again", true, true).clicked() { st.err = None; } }
                    Some(list) if list.is_empty() => { ui.label(RichText::new(format!("No legal mods listed for {mc}.")).size(13.0).color(MUTED)); }
                    Some(list) => {
                        egui::ScrollArea::vertical().id_salt(("sr-mods", &key)).max_height(340.0).auto_shrink([false, true]).show_rows(ui, 54.0, list.len(), |ui, range| {
                            ui.spacing_mut().item_spacing.y = 6.0;
                            for m in &list[range] {
                                let (r, resp) = ui.allocate_exact_size(vec2(cw - 10.0, 54.0), Sense::hover());
                                let p = ui.painter();
                                p.rect_filled(r, CornerRadius::same(10), GLASS);
                                p.rect_stroke(r, CornerRadius::same(10), Stroke::new(1.0, Color32::from_white_alpha(16)), egui::StrokeKind::Inside);
                                let nw = look::text_fit(p, pos2(r.left() + 12.0, r.top() + 17.0), &m.name, display(13.5), TEXT, r.width() - 24.0);
                                look::text_fit(p, pos2(r.left() + 20.0 + nw, r.top() + 17.0), &m.version, FontId::proportional(11.0), DIM, r.width() - 36.0 - nw);
                                look::text_fit(p, pos2(r.left() + 12.0, r.top() + 37.0), &m.description, FontId::proportional(12.0), FAINT, r.width() - 24.0);
                                if !m.description.is_empty() { resp.on_hover_text(&m.description); }
                            }
                        });
                    }
                }
            });
            ui.vertical(|ui| {
                ui.set_width(cw);
                ui.label(RichText::new("Your first runs").font(display(14.0)).color(MUTED));
                ui.add_space(4.0);
                for (n, (b, rest)) in STEPS.iter().enumerate() {
                    ui.horizontal_top(|ui| {
                        ui.spacing_mut().item_spacing.x = 6.0;
                        ui.add_sized([14.0, 20.0], egui::Label::new(RichText::new(format!("{}.", n + 1)).size(13.5).color(MUTED)));
                        let mut job = egui::text::LayoutJob::default();
                        let fmt = |f: egui::TextFormat| egui::TextFormat { line_height: Some(21.0), ..f };
                        if !b.is_empty() { job.append(b, 0.0, fmt(bold(13.5))); }
                        job.append(rest, 0.0, fmt(egui::TextFormat::simple(FontId::proportional(13.5), MUTED)));
                        job.wrap.max_width = cw - 24.0;
                        ui.add(egui::Label::new(job).wrap());
                    });
                }
                ui.add_space(8.0);
                ui.horizontal_wrapped(|ui| {
                    ui.spacing_mut().item_spacing = vec2(8.0, 8.0);
                    for (label, url) in LINKS { if look::btn(ui, label, true, true).on_hover_text(url).clicked() { look::open_url(url); } }
                });
            });
        }));

        }

        // ---- your speedrun instances
        if !st.list.is_empty() {
            ui.add_space(18.0);
            ui.label(RichText::new("Your speedrun instances").font(display(14.0)).color(MUTED));
            ui.add_space(4.0);
            let (winter, locked) = (app.winter, app.busy() || !packs::job_text().is_empty());
            let w = ui.available_width();
            let cols = if w > 860.0 { 2 } else { 1 };
            let cw = (w - 10.0 * (cols - 1) as f32) / cols as f32;
            let mut hit = None;
            for (row, chunk) in st.list.chunks(cols).enumerate() {
                let (r, _) = ui.allocate_exact_size(vec2(w, 86.0), Sense::hover());
                for (c, inst) in chunk.iter().enumerate() {
                    let rect = Rect::from_min_size(pos2(r.left() + c as f32 * (cw + 10.0), r.top()), vec2(cw, 86.0));
                    if let Some(a) = reveal_at(ui, ("sr-inst", &inst.id), rect, |ui| packs::inst_card(ui, &mut st.icons, rect, Some(inst), winter, locked)) { hit = Some((row * cols + c, a)); }
                }
            }
            if let Some((i, a)) = hit { let inst = st.list[i].clone(); if let Some(c) = packs::act(app, &ctx, Some(&inst), a) { st.confirm = Some(c); } }
        }
        ui.add_space(12.0);
    });
    track_scroll(&ctx, &o);
    if let Some(c) = st.confirm.clone() {
        if let Some(yes) = look::confirm(&ctx, &c) { st.confirm = None; if yes { packs::confirmed(app, &c.tag); } }
    }
}
