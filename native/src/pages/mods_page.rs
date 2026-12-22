// Mods: the installed mods (switched per renderer, with server-safety labels) and the Modrinth browser
// (mods, resource packs, shaders for Fabric 1.21.11; install with dependencies, SHA-512 checked).
// Port of the web page-mods (ui/app.js renderMods/mr*, ui/mod-warnings.js, src/modrinth.js).
// Test hooks: ORBIT_SUBTAB=modrinth opens the browser; ORBIT_MR_QUERY / ORBIT_MR_TYPE (mod|resourcepack|shader) prefill it.
#![allow(unused_imports)]
pub(crate) mod look;
pub(crate) mod modrinth;
pub(crate) mod warnings;

use crate::kit::*;
use crate::{App, mods};
use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontId, Layout, Rect, RichText, Sense, Stroke, pos2, vec2};
use look::{Confirm, FAINT, Icons};
use modrinth::{Hit, HaveMap};
use serde_json::{Value, json};
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Instant;

const TYPES: [(&str, &str); 3] = [("mod", "Mods"), ("resourcepack", "Packs"), ("shader", "Shaders")];
const SORTS: [(&str, &str); 5] = [("relevance", "Relevance"), ("downloads", "Most downloaded"), ("follows", "Most followed"), ("updated", "Recently updated"), ("newest", "Newest")];

type Page = (u64, Vec<Hit>);
#[derive(Default)]
struct Inbox {
    search: Vec<(u64, bool, String, Result<Page, String>)>,
    have: Option<Result<HaveMap, String>>,
    done: Vec<(String, Result<String, String>, bool)>, // project id, toast text, was a mod
}

struct St {
    tab: usize,
    filter: String,
    icons: Icons,
    confirm: Option<Confirm>,
    pending: Option<Hit>,
    // Modrinth
    query: String,
    kind: usize,
    sort: String,
    hits: Vec<Hit>,
    total: u64,
    loading: bool,
    started: bool,
    seq: u64,
    err: Option<String>,
    edited: Option<Instant>,
    cache: HashMap<String, (Instant, Page)>,
    have: Arc<Mutex<Option<HaveMap>>>,
    have_loading: bool,
    busy: HashSet<String>,
    inbox: Arc<Mutex<Inbox>>,
}

impl Default for St {
    fn default() -> Self {
        let kind = match std::env::var("ORBIT_MR_TYPE").as_deref() { Ok("resourcepack") => 1, Ok("shader") => 2, _ => 0 };
        St {
            tab: if std::env::var("ORBIT_SUBTAB").is_ok_and(|s| s == "modrinth" || s == "browse") { 1 } else { 0 },
            filter: String::new(), icons: Icons::default(), confirm: None, pending: None,
            query: std::env::var("ORBIT_MR_QUERY").unwrap_or_default(), kind, sort: "relevance".into(), hits: vec![], total: 0, loading: false, started: false, seq: 0,
            err: None, edited: None, cache: HashMap::new(), have: Arc::new(Mutex::new(None)), have_loading: false, busy: HashSet::new(),
            inbox: Arc::new(Mutex::new(Inbox::default())),
        }
    }
}

/// One install/remove at a time: they share the "what's on disk" map.
static DISK: Mutex<()> = Mutex::new(());

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, _t: f32) {
    let mut st = std::mem::take(app.state::<St>());
    let r = center_col(content, 1120.0);
    ui.scope_builder(egui::UiBuilder::new().max_rect(r), |ui| page(app, &mut st, ui));
    *app.state::<St>() = st;
    super::import::modal(app, &ui.ctx().clone());
}

fn page(app: &mut App, st: &mut St, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    merge(app, st, &ctx);
    let (list, busy) = { let s = app.shared.lock().unwrap(); (s.mods.clone(), s.mods_busy) };
    let vk = app.renderer() == "vulkan";
    let summary = list.as_ref().map(|l| {
        let on = l.iter().filter(|m| m.enabled).count();
        let lvl = |x: &str| l.iter().filter(|m| m.enabled && warnings::mod_safety(&[&m.info.id, &m.info.name]).is_some_and(|s| s.0 == x)).count();
        let (risk, check) = (lvl("risk"), lvl("check"));
        format!("{on} on · {} off · {} profile{}{}", l.len() - on, if vk { "Vulkan" } else { "OpenGL" },
            if risk > 0 { format!(" · {risk} ban risk") } else { String::new() }, if check > 0 { format!(" · {check} to check per server") } else { String::new() })
    }).unwrap_or_default();
    let mut tab = st.tab;
    look::title(ui, app.winter, "Mods", &summary, |ui| { look::subtabs(ui, &["Installed", "Modrinth"], &mut tab, false); });
    if tab != st.tab { st.tab = tab; }
    ui.add_space(10.0);
    if st.tab == 0 { installed(app, st, ui, list, busy, vk); } else { browse(app, st, ui); }

    if let Some(c) = st.confirm.clone() {
        if let Some(yes) = look::confirm(&ctx, &c) {
            st.confirm = None;
            if yes { answer(app, st, &c.tag, &ctx); } else { st.pending = None; }
        }
    }
}

/// Worker results -> state.
fn merge(app: &mut App, st: &mut St, ctx: &egui::Context) {
    let mut ib = st.inbox.lock().unwrap();
    for (seq, reset, key, res) in ib.search.drain(..) {
        match res {
            Ok(page) => {
                if reset { st.cache.insert(key, (Instant::now(), page.clone())); }
                if seq != st.seq { continue; }
                st.total = page.0;
                if reset { st.hits = page.1; } else { st.hits.extend(page.1); }
                st.err = None;
            }
            Err(e) => if seq == st.seq { st.err = Some(e); },
        }
        if seq == st.seq { st.loading = false; }
    }
    if let Some(h) = ib.have.take() {
        st.have_loading = false;
        match h { Ok(m) => *st.have.lock().unwrap() = Some(m), Err(e) => { *st.have.lock().unwrap() = Some(HashMap::new()); app.toast(format!("Couldn't check installed projects: {e}")); } }
    }
    for (id, res, was_mod) in ib.done.drain(..) {
        st.busy.remove(&id);
        match res { Ok(t) => app.toast(t), Err(e) => app.toast(e) }
        if was_mod { st.icons.clear(); app.reload_mods(ctx); }
    }
}

// ---------------------------------------------------------------- installed

fn installed(app: &mut App, st: &mut St, ui: &mut egui::Ui, list: Option<Vec<mods::ModEntry>>, reading: bool, vk: bool) {
    let ctx = ui.ctx().clone();
    let locked = app.busy();
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 8.0;
        let right = 106.0 + 172.0 + 16.0;
        look::search_box(ui, &mut st.filter, "Filter installed mods", ui.available_width() - right);
        if look::btn(ui, "Open folder", false, true).clicked() { let _ = std::process::Command::new("explorer").arg(app.paths.mods()).spawn(); }
        if look::btn(ui, "Re-import from Lunar", false, !locked).clicked() { super::import::open(app, Some("Lunar"), &ctx); }
    });
    ui.add_space(6.0);
    look::note(ui, if locked { "Minecraft is running: switches unlock when it closes." } else { "Toggles are remembered per renderer. Mods that clash with the current renderer are switched off for you and marked; you can still force them on." });
    ui.add_space(8.0);
    let Some(list) = list else { look::empty(ui, if reading { "Reading your mods..." } else { "No mods folder yet: press Play once, or re-import from Lunar." }); return };
    let q = st.filter.trim().to_lowercase();
    let shown: Vec<&mods::ModEntry> = list.iter().filter(|m| q.is_empty() || format!("{} {}", m.info.name, m.info.id).to_lowercase().contains(&q)).collect();
    if shown.is_empty() { look::empty(ui, if list.is_empty() { "No mods installed. Find some on Modrinth." } else { "No installed mod matches that." }); return; }
    let mods_dir = app.paths.mods();
    let winter = app.winter;
    let mut flip: Option<(String, String, bool)> = None;
    look::grid(ui, "mods-installed", shown.len(), 290.0, 8.0, 58.0, |ui, rect, i| {
        let m = shown[i];
        let resp = look::card(ui, rect, ("mod", &m.file), winter, false);
        let safety = warnings::mod_safety(&[&m.info.id, &m.info.name]);
        let tip = [m.info.description.as_str(), safety.map(|s| s.1).unwrap_or(""), m.clash.as_deref().unwrap_or("")].iter().filter(|s| !s.is_empty()).cloned().collect::<Vec<_>>().join("\n\n");
        if !tip.is_empty() { resp.on_hover_text(tip); }
        let fade = if m.enabled { 1.0 } else { 0.42 };
        let ir = Rect::from_min_size(pos2(rect.left() + 12.0, rect.center().y - 19.0), vec2(38.0, 38.0));
        let key = format!("jar:{}", m.file.trim_end_matches(".disabled"));
        let tex = m.info.icon_path.clone().and_then(|ip| { let f = mods_dir.join(&m.file); st.icons.get(&ctx, &key, 76, move || mods::read_icon(&f, &ip)) });
        { let mut c = ui.new_child(egui::UiBuilder::new().max_rect(ir)); c.set_opacity(fade); look::paint_icon(&c, tex.as_ref(), ir, 9, &m.info.name, 15.0); }
        let p = ui.painter().clone().with_clip_rect(rect.shrink(1.0));
        let x = ir.right() + 12.0;
        let text_w = rect.right() - 64.0 - x;
        let col = |c: Color32| c.gamma_multiply(fade);
        let flag = m.clash.as_ref().map(|_| "AUTO-OFF: CLASH").or(if m.blocked { Some(if vk { "CLASHES WITH VULKAN" } else { "VULKAN ONLY" }) } else { None });
        {
                let nw = look::text_fit(&p, pos2(x, rect.top() + 21.0), &m.info.name, display(14.0), col(TEXT), text_w);
                if let Some(f) = flag { if nw + 120.0 < text_w { look::badge(&p, pos2(x + nw + 8.0, rect.top() + 21.0), f, "warn"); } }
                let mut mx = x;
                if let Some((lvl, _)) = safety { mx += look::badge(&p, pos2(mx, rect.top() + 39.0), warnings::safety_label(lvl), lvl) + 6.0; }
                look::text_fit(&p, pos2(mx, rect.top() + 39.0), &format!("{} · {}", m.info.id, m.info.version), FontId::proportional(11.5), col(FAINT), rect.right() - 64.0 - mx);
            }
        let sw = Rect::from_min_size(pos2(rect.right() - 52.0, rect.center().y - 10.0), vec2(36.0, 20.0));
        let mut on = m.enabled;
        let mut child = ui.new_child(egui::UiBuilder::new().max_rect(sw));
        child.add_enabled_ui(!locked, |ui| if switch(ui, &mut on) { flip = Some((m.info.id.clone(), m.info.name.clone(), on)); });
    });
    if let Some((id, name, on)) = flip {
        if on && let Some(why) = warnings::mod_warning(&[&id, &name]) {
            st.confirm = Some(Confirm { title: format!("{name} can make your game worse"), text: why.into(), yes: "Use it anyway".into(), danger: true, tag: format!("enable:{id}") });
        } else { set_override(app, &id, on, &ctx); }
    }
}

fn set_override(app: &mut App, id: &str, on: bool, ctx: &egui::Context) {
    if app.busy() { app.toast("Close Minecraft before changing mods."); return; }
    let key = format!("{}:{}", app.renderer(), id);
    if !app.settings["overrides"].is_object() { app.settings["overrides"] = json!({}); }
    app.settings["overrides"][key] = Value::Bool(on);
    app.persist();
    app.reload_mods(ctx);
}

fn answer(app: &mut App, st: &mut St, tag: &str, ctx: &egui::Context) {
    if let Some(id) = tag.strip_prefix("enable:") { set_override(app, id, true, ctx); }
    else if tag == "install" { if let Some(p) = st.pending.take() { start_install(app, st, p, ctx); } }
    else if tag == "remove" { if let Some(p) = st.pending.take() { start_remove(app, st, p, ctx); } }
}

// ---------------------------------------------------------------- Modrinth browser

fn browse(app: &mut App, st: &mut St, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    if !st.started { search(st, true, &ctx); }
    if st.have.lock().unwrap().is_none() && !st.have_loading { load_have(app, st, &ctx); }
    let before = (st.query.clone(), st.kind, st.sort.clone());
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 8.0;
        let right = 238.0 + 172.0 + 16.0;
        let r = look::search_box(ui, &mut st.query, "Search Modrinth: sodium, zoom, pvp, fresh animations...", ui.available_width() - right);
        if r.changed() { st.edited = Some(Instant::now()); }
        let mut k = st.kind;
        look::subtabs(ui, &TYPES.map(|t| t.1), &mut k, true);
        st.kind = k;
        look::select(ui, "mr-sort", &SORTS, &mut st.sort, 150.0);
    });
    if st.kind != before.1 || st.sort != before.2 { st.edited = None; search(st, true, &ctx); }
    if let Some(at) = st.edited {   // debounce typing: search 250 ms after the last key
        let left = 0.25 - at.elapsed().as_secs_f32();
        if left <= 0.0 { st.edited = None; search(st, true, &ctx); } else { ctx.request_repaint_after(std::time::Duration::from_secs_f32(left)); }
    }
    ui.add_space(6.0);
    look::note(ui, "Only things built for Fabric 1.21.11. Required dependencies install automatically; every download is checked against Modrinth's SHA-512.");
    ui.add_space(8.0);
    if st.hits.is_empty() {
        let msg = if let Some(e) = &st.err { format!("Couldn't reach Modrinth: {e}") } else if st.loading { "Searching Modrinth...".into() } else { "Nothing built for Fabric 1.21.11 matches that.".into() };
        look::empty(ui, &msg);
        return;
    }
    let have = st.have.lock().unwrap().clone();
    let (winter, locked) = (app.winter, app.busy());
    let mut act: Option<(bool, usize)> = None;
    let hits = std::mem::take(&mut st.hits);
    let at_end = look::grid(ui, "mr-grid", hits.len(), MR.0, MR.1, MR.2, |ui, rect, i| {
        if let Some(a) = mr_card(ui, &mut st.icons, rect, &hits[i], have.as_ref(), st.busy.contains(&hits[i].id), winter, locked) { act = Some((a, i)); }
    });
    st.hits = hits;
    if at_end && !st.loading && (st.hits.len() as u64) < st.total { search(st, false, &ctx); }
    if st.loading && !st.hits.is_empty() { ui.label(RichText::new("Loading more...").small().color(MUTED)); }
    if let Some((install, i)) = act {
        let p = st.hits[i].clone();
        if install {
            if let Some(why) = warnings::mod_warning(&[&p.slug, &p.id, &p.title]) {
                st.confirm = Some(Confirm { title: format!("{} can make your game worse", p.title), text: why.into(), yes: "Use it anyway".into(), danger: true, tag: "install".into() });
                st.pending = Some(p);
            } else { start_install(app, st, p, &ctx); }
        } else {
            let shared = if p.kind != "mod" { " Packs and shaders live in .minecraft, so Lunar loses it too." } else { "" };
            st.confirm = Some(Confirm { title: format!("Remove {}?", p.title), text: format!("Deletes the file from Orbit's game folder.{shared}"), yes: "Remove".into(), danger: true, tag: "remove".into() });
            st.pending = Some(p);
        }
    }
}

/// Modrinth result cards: least width, gap, height.
pub(crate) const MR: (f32, f32, f32) = (330.0, 10.0, 172.0);

/// One Modrinth result card (the web's .mr-card). Some(true) = Install pressed, Some(false) = Remove.
pub(crate) fn mr_card(ui: &mut egui::Ui, icons: &mut Icons, rect: Rect, p: &Hit, have: Option<&HaveMap>, busy: bool, winter: bool, locked: bool) -> Option<bool> {
    let ctx = ui.ctx().clone();
    let resp = look::card(ui, rect, ("mr", &p.id), winter, false);
    let link = format!("https://modrinth.com/{}/{}", if p.kind.is_empty() { "mod" } else { &p.kind }, p.slug);
    let ir = Rect::from_min_size(rect.min + vec2(14.0, 14.0), vec2(56.0, 56.0));
    let tex = p.icon.as_ref().and_then(|u| icons.url(&ctx, u, 112));
    look::paint_icon(ui, tex.as_ref(), ir, 12, &p.title, 24.0);
    let pa = ui.painter().clone().with_clip_rect(rect.shrink(1.0));
    let have_it = have.and_then(|h| h.get(&p.id)).is_some_and(|h| h.file.is_some());
    let x = ir.right() + 14.0;
    let tw = rect.right() - 14.0 - x;
    let title_w = look::text_fit(&pa, pos2(x, ir.top() + 18.0), &p.title, display(16.0), TEXT, tw);
    let by = match &p.version { Some(v) if p.kind == "modpack" => format!("by {} · {v}", p.author), _ => format!("by {}", p.author) };
    look::text_fit(&pa, pos2(x, ir.top() + 40.0), &by, FontId::proportional(12.0), FAINT, tw);
    // the title opens the project page
    let tr = Rect::from_min_size(pos2(x, ir.top() + 7.0), vec2(title_w, 22.0));
    if ui.interact(tr, ui.scope_id().with(("mrt", &p.id)), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand).on_hover_text("Open on Modrinth").clicked() { look::open_url(&link); }
    look::text_clamp(&pa, pos2(rect.left() + 14.0, ir.bottom() + 10.0), &p.description, FontId::proportional(12.5), MUTED, rect.width() - 28.0, 2);
    let fy = rect.bottom() - 14.0 - 15.0;
    // buttons, right to left
    let mut bx = rect.right() - 14.0;
    let mut out = None;
    let mut child = ui.new_child(egui::UiBuilder::new().max_rect(Rect::from_min_max(pos2(rect.left() + 14.0, fy - 15.0), pos2(bx, fy + 15.0))).layout(Layout::right_to_left(Align::Center)));
    child.spacing_mut().item_spacing.x = 10.0;
    if have_it {
        if look::btn(&mut child, "Remove", true, !locked).clicked() { out = Some(false); }
        child.label(RichText::new("Installed").size(12.0).strong().color(GOOD));
    } else {
        let label = if busy { "Installing" } else { "Install" };
        if look::primary(&mut child, label, true, !busy && have.is_some() && !locked).clicked() { out = Some(true); }
    }
    bx = child.min_rect().left() - 10.0;
    let mut job = egui::text::LayoutJob::default();
    job.append(&modrinth::fmt_num(p.downloads), 0.0, egui::TextFormat::simple(FontId::proportional(12.0), TEXT));
    job.append(&format!(" downloads{}", if p.categories.is_empty() { String::new() } else { format!(" · {}", p.categories.join(", ")) }), 0.0, egui::TextFormat::simple(FontId::proportional(12.0), FAINT));
    job.wrap = egui::text::TextWrapping::truncate_at_width((bx - rect.left() - 14.0).max(10.0));
    let g = pa.layout_job(job);
    pa.galley(pos2(rect.left() + 14.0, fy - g.size().y / 2.0), g, TEXT);
    let _ = resp;
    out
}

fn search(st: &mut St, reset: bool, ctx: &egui::Context) {
    st.started = true;
    st.seq += 1;
    let (seq, query, kind, sort) = (st.seq, st.query.trim().to_string(), TYPES[st.kind].0, st.sort.clone());
    let key = format!("{}|{kind}|{sort}|{query}", modrinth::mc());
    if reset {
        if let Some((at, page)) = st.cache.get(&key).filter(|c| c.0.elapsed().as_secs() < 300) {   // instant when going back to a recent search
            let _ = at;
            st.total = page.0; st.hits = page.1.clone(); st.loading = false; st.err = None;
            return;
        }
        st.hits.clear();
    }
    st.loading = true;
    let offset = if reset { 0 } else { st.hits.len() };
    let (inbox, ctx) = (st.inbox.clone(), ctx.clone());
    std::thread::spawn(move || {
        let r = modrinth::search(&query, kind, &sort, offset, 30);
        inbox.lock().unwrap().search.push((seq, reset, key, r));
        ctx.request_repaint();
    });
}

fn load_have(app: &App, st: &mut St, ctx: &egui::Context) {
    st.have_loading = true;
    let (inbox, ctx, inst) = (st.inbox.clone(), ctx.clone(), app.paths.instance.clone());
    std::thread::spawn(move || {
        let r = modrinth::installed(&inst);
        inbox.lock().unwrap().have = Some(r);
        ctx.request_repaint();
    });
}

fn start_install(app: &mut App, st: &mut St, p: Hit, ctx: &egui::Context) {
    if app.busy() { app.toast("Close Minecraft before installing."); return; }
    st.busy.insert(p.id.clone());
    let (inbox, ctx, have, inst, data) = (st.inbox.clone(), ctx.clone(), st.have.clone(), app.paths.instance.clone(), app.paths.data.clone());
    std::thread::spawn(move || {
        let _g = DISK.lock().unwrap();
        let mut map = have.lock().unwrap().clone().unwrap_or_default();
        let kind = if p.kind.is_empty() { "mod".to_string() } else { p.kind.clone() };
        let r = modrinth::install(&inst, &data, &p.id, &kind, &mut map, 0);
        *have.lock().unwrap() = Some(map);
        let msg = r.map(|done| if done.is_empty() { format!("{} was already installed", p.title) } else { format!("Installed {}", done.iter().map(|d| d.file.as_str()).collect::<Vec<_>>().join(", ")) });
        inbox.lock().unwrap().done.push((p.id.clone(), msg, kind == "mod"));
        ctx.request_repaint();
    });
}

fn start_remove(app: &mut App, st: &mut St, p: Hit, ctx: &egui::Context) {
    if app.busy() { app.toast("Close Minecraft before removing."); return; }
    st.busy.insert(p.id.clone());
    let (inbox, ctx, have) = (st.inbox.clone(), ctx.clone(), st.have.clone());
    std::thread::spawn(move || {
        let _g = DISK.lock().unwrap();
        let mut map = have.lock().unwrap().clone().unwrap_or_default();
        let r = modrinth::remove(&p.id, &mut map).map(|_| format!("Removed {}", p.title));
        *have.lock().unwrap() = Some(map);
        inbox.lock().unwrap().done.push((p.id.clone(), r, p.kind == "mod" || p.kind.is_empty()));
        ctx.request_repaint();
    });
}
