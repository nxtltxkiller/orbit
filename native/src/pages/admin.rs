// Admin (owner only, the PC with the Orbit signing key): staff roles signed and published, real downloads, Orbit
// players and playtime heard on the relay, demo users. Port of ui/admin.js + src/admin.js.
mod owner;

use super::support::{column, hero_card};
use crate::App;
use crate::kit::*;
use eframe::egui::{self, Align, Layout, Rect, RichText, vec2};
use std::sync::{Arc, Mutex};

#[derive(Default)]
struct Data { downloads: Option<Result<(i64, i64), String>>, players: Option<Vec<owner::Player>>, playtime: Vec<(String, i64)>, busy: bool }

#[derive(Default)]
struct Adm { started: bool, d: Arc<Mutex<Data>>, staff: Vec<(String, String)>, name: String, role: String, demo: Vec<owner::Player> }

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, _t: f32) {
    if !app.owner_pc && std::env::var("ORBIT_ADMIN").is_err() {
        ui.scope_builder(egui::UiBuilder::new().max_rect(center_col(content, 900.0)), |ui| empty_state(ui, "Owner only", "Admin opens on the PC with the Orbit signing key."));
        return;
    }
    let mut st = std::mem::take(app.state::<Adm>());
    if !st.started {
        st.started = true;
        st.staff = owner::staff();
        st.demo = owner::demo_users(1000);
        let (d, c) = (st.d.clone(), ui.ctx().clone());
        std::thread::spawn(move || {
            let dl = owner::downloads();
            let (p, t) = owner::relay_players();
            let mut g = d.lock().unwrap(); g.downloads = Some(dl); g.players = Some(p); g.playtime = t;
            c.request_repaint();
        });
    }
    ui.scope_builder(egui::UiBuilder::new().max_rect(column(content)), |ui| {
        let o = egui::ScrollArea::vertical().auto_shrink(false).show(ui, |ui| { ui.set_width(ui.available_width() - 4.0); page(app, &mut st, ui); ui.add_space(30.0); });
        track_scroll(ui.ctx(), &o);
    });
    *app.state::<Adm>() = st;
}

fn publish(app: &App, st: &Adm, ctx: &egui::Context, next: Vec<(String, String)>, msg: String) {
    let (d, sh, c) = (st.d.clone(), app.shared.clone(), ctx.clone());
    d.lock().unwrap().busy = true;
    std::thread::spawn(move || {
        let r = owner::set_staff(next);
        d.lock().unwrap().busy = false;
        sh.lock().unwrap().toast = Some((match r { Ok(_) => msg, Err(e) => format!("Could not publish: {e}") }, std::time::Instant::now()));
        c.request_repaint();
    });
}

fn page(app: &mut App, st: &mut Adm, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    hero_card(ui, "Owner only", "Admin", "Staff roles show in game next to the name, signed with your key so nobody can fake one. Downloads are GitHub's real counts.");
    let (dl, players, playtime, busy) = { let d = st.d.lock().unwrap(); (d.downloads.clone(), d.players.clone(), d.playtime.clone(), d.busy) };
    ui.add_space(12.0);
    let w = (ui.available_width() - 20.0) / 3.0;
    reveal(ui, "adm-stats", |ui| ui.horizontal_top(|ui| {
        ui.spacing_mut().item_spacing.x = 10.0;
        let seen = players.as_ref().map(|p| (p.len() + st.demo.len()).to_string()).unwrap_or("...".into());
        let (i, u) = match &dl { Some(Ok((i, u))) => (format_count(*i), format_count(*u)), Some(Err(_)) => ("-".into(), "-".into()), None => ("...".into(), "...".into()) };
        for (v, l) in [(i, "installer downloads"), (u, "auto-updates"), (seen, "players seen (12 h)")] {
            ui.allocate_ui_with_layout(vec2(w, 0.0), Layout::top_down(Align::Min), |ui| stat_tile(ui, false, &l.to_uppercase(), &v, "", "", TEXT));
        }
    }));
    if let Some(Err(e)) = &dl { ui.label(RichText::new(format!("Downloads unavailable: {e}")).size(12.0).color(DIM)); }
    ui.add_space(14.0);
    ui.label(RichText::new("Staff roles").font(display(16.0)).color(TEXT));
    let mut appoint = false;
    glass(ui, false, |ui| {
        ui.horizontal(|ui| {
            let fw = (ui.available_width() - 100.0) / 2.0;
            tools_field(ui, &mut st.name, "Minecraft name (e.g. inwardo)", fw);
            let r = tools_field(ui, &mut st.role, "Role (e.g. CEO)", fw);
            egui::Popup::from_response(&r).open(r.has_focus() && st.role.is_empty()).show(|ui| {
                for role in ["CEO", "Co-Owner", "Admin", "Mod", "Dev", "Helper", "Partner", "Media"] { if ui.selectable_label(false, role).clicked() { st.role = role.into(); } }
            });
            if ui.add_enabled_ui(!busy, |ui| candy_button(ui, "Appoint", vec2(82.0, 38.0))).inner.clicked() { appoint = true; }
        });
    });
    if appoint {
        let (name, role) = (st.name.trim().to_string(), st.role.trim().to_string());
        if !owner::valid_name(&name) { app.toast("That is not a Minecraft name."); }
        else if !owner::valid_role(&role) { app.toast("Role: up to 16 letters, numbers, spaces or + & . -"); }
        else {
            st.staff.retain(|s| !s.0.eq_ignore_ascii_case(&name));
            st.staff.push((name.clone(), role.clone()));
            publish(app, st, &ctx, st.staff.clone(), format!("{name} is now {role}. Shows in game within 15 minutes."));
            st.name.clear(); st.role.clear();
        }
    }
    let mut remove = None;
    for (i, (n, r)) in st.staff.iter().enumerate() {
        reveal(ui, ("adm-staff", n.as_str()), |ui| glass(ui, false, |ui| ui.horizontal(|ui| {
            ui.label(RichText::new(n).color(TEXT).strong());
            ui.label(RichText::new(format!("[{r}]")).color(GOLD));
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| if ui.add_enabled(!busy, egui::Button::new("Remove").small()).clicked() { remove = Some(i); });
        })));
    }
    if let Some(i) = remove { let gone = st.staff.remove(i); publish(app, st, &ctx, st.staff.clone(), format!("{} is no longer {}.", gone.0, gone.1)); }
    ui.add_space(14.0);
    ui.label(RichText::new("Playtime (only you see this)").font(display(16.0)).color(TEXT));
    if playtime.is_empty() { ui.label(RichText::new("No playtime reported in the last 12 hours yet (Orbit sends it every 30 minutes of play).").size(13.0).color(MUTED)); }
    grid(ui, playtime.iter().map(|(n, m)| (n.clone(), format!("{:.1} h", *m as f64 / 60.0))).collect());
    ui.add_space(14.0);
    ui.label(RichText::new("Orbit players seen (last 12 h, incl. demo players)").font(display(16.0)).color(TEXT));
    let mut rows: Vec<&owner::Player> = players.iter().flatten().chain(st.demo.iter()).collect();
    rows.sort_by_key(|p| -p.sr);
    grid(ui, rows.iter().take(240).map(|p| (format!("{}{}", p.name, if p.demo { " · demo" } else { "" }), format!("{} SR · {}", p.sr, p.tier))).collect());
    if rows.len() > 240 { ui.label(RichText::new(format!("and {} more", rows.len() - 240)).size(12.0).color(DIM)); }
}

fn grid(ui: &mut egui::Ui, items: Vec<(String, String)>) {
    let cols = 4;
    let w = (ui.available_width() - 10.0 * (cols - 1) as f32) / cols as f32;
    for row in items.chunks(cols) {
        reveal(ui, ("adm-row", &row[0].0), |ui| ui.horizontal_top(|ui| {
            ui.spacing_mut().item_spacing.x = 10.0;
            for (a, b) in row {
                ui.allocate_ui_with_layout(vec2(w, 0.0), Layout::top_down(Align::Min), |ui| glass(ui, false, |ui| { ui.spacing_mut().item_spacing.y = 1.0; ui.add(egui::Label::new(RichText::new(a).color(TEXT).strong()).truncate()); ui.label(RichText::new(b).size(12.0).color(MUTED)); }));
            }
        }));
        ui.add_space(6.0);
    }
}
