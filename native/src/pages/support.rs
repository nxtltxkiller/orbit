// Support: players send questions, ideas and bug reports to the Orbit owner (sealed for the owner only); on the
// owner's PC the same page is the inbox with a reply box under each message. Port of ui/support.js + src/chat.js.
pub(crate) mod chat;

use crate::App;
use crate::kit::*;
use eframe::egui::{self, Align, Color32, CornerRadius, Layout, Margin, Rect, RichText, Stroke, pos2, vec2};
use serde_json::Value;
use std::collections::HashMap;
use std::sync::{Arc, Mutex};

#[derive(Default)]
struct Sup { started: bool, kind: usize, text: String, replies: HashMap<String, String>, busy: Arc<Mutex<bool>>, polled_at: f64, s: Value, loaded_at: f64 }

pub(crate) fn hero_card(ui: &mut egui::Ui, kicker: &str, title: &str, sub: &str) {
    reveal(ui, ("hero-card", title), |ui| hero_card_body(ui, kicker, title, sub));
}

fn hero_card_body(ui: &mut egui::Ui, kicker: &str, title: &str, sub: &str) {
    let r = egui::Frame::new().fill(Color32::from_rgba_premultiplied(18, 20, 22, 220)).stroke(Stroke::new(1.0, Color32::from_white_alpha(24))).corner_radius(CornerRadius::same(18)).inner_margin(Margin::symmetric(24, 26))
        .show(ui, |ui| {
            ui.set_width(ui.available_width());
            ui.spacing_mut().item_spacing.y = 6.0;
            tools_kicker(ui, kicker, GOLD);
            ui.label(RichText::new(title).font(display(24.0)).color(TEXT));
            ui.add(egui::Label::new(RichText::new(sub).size(13.5).color(MUTED)).wrap());
        }).response.rect;
    // the soft top light of the web's glass hero
    grad(ui.painter(), Rect::from_min_max(r.min + vec2(1.0, 1.0), pos2(r.right() - 1.0, r.top() + 40.0)), Color32::from_white_alpha(10), Color32::TRANSPARENT, true);
}

pub(crate) fn column(content: Rect) -> Rect {
    Rect::from_min_size(pos2(content.left() + 38.0, content.top()), vec2(848f32.min(content.width() - 38.0), content.height())) }

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32) {
    let mut st = std::mem::take(app.state::<Sup>());
    let t = t as f64;
    if st.s.is_null() || t - st.loaded_at > 3.0 { st.s = chat::load(&app.paths.data); st.loaded_at = t; }
    if !st.started || t - st.polled_at > 60.0 {
        st.started = true; st.polled_at = t;
        let (d, c, write) = (app.paths.data.clone(), ui.ctx().clone(), std::env::var("ORBIT_NO_FOCUS").is_err());
        std::thread::spawn(move || { if chat::poll(&d, write).unwrap_or(0) > 0 { c.request_repaint(); } });
    }
    ui.scope_builder(egui::UiBuilder::new().max_rect(column(content)), |ui| {
        let o = egui::ScrollArea::vertical().auto_shrink(false).show(ui, |ui| { ui.set_width(ui.available_width() - 4.0); page(app, &mut st, ui); ui.add_space(30.0); });
        track_scroll(ui.ctx(), &o);
    });
    *app.state::<Sup>() = st;
}

fn kind_tag(ui: &mut egui::Ui, kind: &str) {
    let (label, col) = match kind { "idea" => ("Suggestion", Color32::from_rgb(110, 210, 140)), "bug" => ("Bug", WARN), _ => ("Question", SKY) };
    egui::Frame::new().fill(col.gamma_multiply(0.16)).corner_radius(CornerRadius::same(8)).inner_margin(Margin::symmetric(9, 3)).show(ui, |ui| ui.label(RichText::new(label).size(12.0).color(col).strong()));
}

fn page(app: &mut App, st: &mut Sup, ui: &mut egui::Ui) {
    let owner = chat::is_owner(&st.s) || std::env::var("ORBIT_SUPPORT_OWNER").is_ok();
    let list = if owner { chat::inbox(&st.s) } else { chat::mine(&st.s) };
    let busy = *st.busy.lock().unwrap();
    if owner { hero_card(ui, "Owner inbox", &format!("{} message{} from players", list.len(), if list.len() == 1 { "" } else { "s" }), "Questions, ideas and bug reports sent to you from Orbit. Reply under any of them: it goes back to that player only."); }
    else { hero_card(ui, "Support", "Ask anything, suggest anything", "Questions, ideas for Orbit, or something broken: it goes straight to the Orbit owner, encrypted so only they can read it. Replies show up here."); }
    ui.add_space(14.0);
    if !owner { form(app, st, ui, busy); ui.add_space(14.0); }
    messages(app, st, ui, &list, owner, busy);
}

fn form(app: &mut App, st: &mut Sup, ui: &mut egui::Ui, busy: bool) {
    reveal(ui, "sup-form", |ui| glass(ui, false, |ui| {
        ui.horizontal(|ui| { let mut k = st.kind; if segmented(ui, &["Question", "Suggestion", "Bug"], &mut k) { st.kind = k; } });
        ui.add_space(4.0);
        egui::Frame::new().fill(FIELD).stroke(Stroke::new(1.0, Color32::from_white_alpha(22))).corner_radius(CornerRadius::same(10)).inner_margin(Margin::same(12)).show(ui, |ui| {
            ui.add(egui::TextEdit::multiline(&mut st.text).hint_text(RichText::new("Write it here...").color(DIM)).frame(egui::Frame::NONE).desired_rows(5).desired_width(f32::INFINITY).char_limit(1500));
        });
        ui.horizontal(|ui| {
            ui.label(RichText::new(format!("{} / 1500", st.text.chars().count())).size(12.0).color(DIM));
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                if ui.add_enabled_ui(!busy, |ui| candy_button(ui, "Send", vec2(90.0, 36.0))).inner.clicked() {
                    let acc = app.account();
                    let name = acc.as_ref().and_then(|a| a["profile"]["name"].as_str().map(str::to_string)).unwrap_or_else(|| app.settings["offlineName"].as_str().filter(|s| !s.is_empty()).unwrap_or("Player").to_string());
                    let uuid = acc.as_ref().and_then(|a| a["profile"]["id"].as_str().map(str::to_string)).unwrap_or_default();
                    let (d, kind, text, sh, b, c) = (app.paths.data.clone(), ["question", "idea", "bug"][st.kind].to_string(), st.text.clone(), app.shared.clone(), st.busy.clone(), ui.ctx().clone());
                    *b.lock().unwrap() = true;
                    st.text.clear();
                    std::thread::spawn(move || {
                        let r = chat::send(&d, &kind, &text, &name, &uuid);
                        *b.lock().unwrap() = false;
                        sh.lock().unwrap().toast = Some((r.err().unwrap_or_else(|| "Sent to the Orbit owner".into()), std::time::Instant::now()));
                        c.request_repaint();
                    });
                    st.loaded_at = -10.0;
                }
                if busy { ui.spinner(); }
            });
        });
    }));
}

fn messages(app: &mut App, st: &mut Sup, ui: &mut egui::Ui, list: &[Value], owner: bool, busy: bool) {
    ui.label(RichText::new(if owner { "Inbox" } else { "Your messages" }).font(display(16.0)).color(TEXT));
    ui.add_space(4.0);
    if list.is_empty() { ui.label(RichText::new(if owner { "Nothing yet. Messages from players land here." } else { "Nothing sent yet." }).color(MUTED)); }
    for t in list {
        let id = t["id"].as_str().unwrap_or("").to_string();
        reveal(ui, ("sup-msg", id.clone()), |ui| glass(ui, false, |ui| {
            ui.horizontal(|ui| {
                kind_tag(ui, t["kind"].as_str().unwrap_or("question"));
                if owner { ui.label(RichText::new(t["name"].as_str().unwrap_or("Player")).font(display(14.0)).color(TEXT)); }
                ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.label(RichText::new(super::tune::sh::when(t["at"].as_i64().unwrap_or(0))).size(11.5).color(DIM)));
            });
            ui.add(egui::Label::new(RichText::new(t["text"].as_str().unwrap_or("")).color(TEXT)).wrap());
            for r in t["replies"].as_array().into_iter().flatten() {
                let me = r["me"] == true;
                egui::Frame::new().fill(Color32::from_white_alpha(8)).corner_radius(CornerRadius::same(10)).inner_margin(Margin::symmetric(12, 8)).show(ui, |ui| {
                    ui.set_width(ui.available_width());
                    ui.spacing_mut().item_spacing.y = 2.0;
                    ui.label(RichText::new(if me { "You".to_string() } else if owner { t["name"].as_str().unwrap_or("Player").to_string() } else { "Orbit owner".into() }).size(11.5).color(GOLD).strong());
                    ui.add(egui::Label::new(RichText::new(r["text"].as_str().unwrap_or("")).color(TEXT)).wrap());
                });
            }
            if owner {
                ui.horizontal(|ui| {
                    let text = st.replies.entry(id.clone()).or_default();
                    tools_field(ui, text, "Reply...", ui.available_width() - 70.0);
                    if candy_button(ui, "Reply", vec2(56.0, 38.0)).clicked() && !busy {
                        let (d, id2, txt, sh, b, c) = (app.paths.data.clone(), id.clone(), text.clone(), app.shared.clone(), st.busy.clone(), ui.ctx().clone());
                        text.clear();
                        *b.lock().unwrap() = true;
                        std::thread::spawn(move || {
                            let r = chat::reply(&d, &id2, &txt);
                            *b.lock().unwrap() = false;
                            sh.lock().unwrap().toast = Some((r.err().unwrap_or_else(|| "Reply sent".into()), std::time::Instant::now()));
                            c.request_repaint();
                        });
                        st.loaded_at = -10.0;
                    }
                });
            } else if t["replies"].as_array().is_none_or(|r| r.is_empty()) { ui.label(RichText::new("Waiting for a reply").size(12.0).color(DIM)); }
        }));
        ui.add_space(8.0);
    }
}
