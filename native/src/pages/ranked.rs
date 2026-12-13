// Ranked: your SR card, the Orbit tier list (Tier 1..5, high and low), the coach, and your recent rounds.
// Port of ui/ranked.js + src/ranked.js/relay.js/coach.js. Read-only: the relay is only fetched, never posted to.
// Better than the web: your face comes from your own skin, tier columns scroll on their own, heads load once.
mod data;

use crate::kit::*;
use crate::App;
use data::{Player, Ranked, TIERS};
use eframe::egui::{self, Align2, Color32, CornerRadius, FontId, Rect, RichText, Sense, Stroke, TextureHandle, pos2, vec2};
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex, mpsc};

const GOLD: Color32 = Color32::from_rgb(232, 195, 138);
const SOFT: Color32 = Color32::from_rgb(168, 173, 187);
const FAINT: Color32 = Color32::from_rgb(110, 116, 132);
const INK: Color32 = Color32::from_rgb(13, 14, 18);

/// Soft tier colours (no red): 1 gold, 2 peach, 3 lilac, 4 sky, 5 mint; Unranked grey.
fn tier_color(n: usize) -> Color32 {
    match n { 1 => Color32::from_rgb(240, 204, 112), 2 => Color32::from_rgb(236, 176, 140), 3 => Color32::from_rgb(198, 170, 240), 4 => Color32::from_rgb(160, 198, 240), 5 => Color32::from_rgb(160, 226, 180), _ => Color32::from_rgb(190, 194, 204) }
}
fn tier_num(t: &str) -> usize { t.chars().last().and_then(|c| c.to_digit(10)).map(|d| d as usize).filter(|_| t != "Unranked").unwrap_or(0) }

type Heads = Arc<Mutex<Vec<(String, egui::ColorImage)>>>;

#[derive(Default)]
struct RankedState {
    started: bool,
    loading: bool,
    inbox: Arc<Mutex<Option<Ranked>>>,
    data: Option<Ranked>,
    coach_in: Arc<Mutex<Option<data::Coach>>>,
    coach: Option<data::Coach>,
    view: usize,
    demo: Vec<Player>,
    faces: HashMap<String, TextureHandle>,
    used_faces: HashSet<[[u8; 3]; 64]>,
    heads_in: Heads,
    heads: HashMap<String, TextureHandle>,
    asked: HashSet<String>,
    queue: Option<mpsc::Sender<String>>,
    scroll_init: bool,
}

fn me(app: &App) -> (String, String) {
    match app.account() {
        Some(a) => (a["profile"]["name"].as_str().unwrap_or("").into(), a["profile"]["id"].as_str().unwrap_or("").into()),
        None => (app.settings["offlineName"].as_str().unwrap_or("").into(), String::new()),
    }
}

fn load(app: &App, st: &mut RankedState, ctx: &egui::Context) {
    if st.loading { return; }
    st.loading = true;
    let (out, c2, m) = (st.inbox.clone(), ctx.clone(), me(app));
    std::thread::spawn(move || { let s = data::state(Some(m)); *out.lock().unwrap() = Some(s); c2.request_repaint(); });
    let (out, c2, inst) = (st.coach_in.clone(), ctx.clone(), app.paths.instance.clone());
    std::thread::spawn(move || { let r = data::report(&data::load_fights(&inst)); *out.lock().unwrap() = Some(r); c2.request_repaint(); });
}

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32) {
    let mut st = std::mem::take(app.state::<RankedState>());
    page(app, &mut st, ui, content, t);
    *app.state::<RankedState>() = st;
}

fn page(app: &mut App, st: &mut RankedState, ui: &mut egui::Ui, content: Rect, t: f32) {
    let ctx = ui.ctx().clone();
    if !st.started {
        st.started = true;
        if app.owner_pc { st.demo = data::demo_users(1000); }
        st.data = Some(data::mine(&data::ranked_file())); // instant: your own card first, the board follows
        // one worker fetches player heads (mc-heads.net, public) one at a time
        let (tx, rx) = mpsc::channel::<String>();
        let (out, c2) = (st.heads_in.clone(), ctx.clone());
        std::thread::spawn(move || {
            for who in rx {
                let Ok(b) = crate::net::get_bytes(&format!("https://mc-heads.net/avatar/{}/32", crate::net::enc(&who))) else { continue };
                let Ok(i) = image::load_from_memory(&b) else { continue };
                let i = i.to_rgba8();
                out.lock().unwrap().push((who, egui::ColorImage::from_rgba_unmultiplied([i.width() as usize, i.height() as usize], i.as_raw())));
                c2.request_repaint();
            }
        });
        st.queue = Some(tx);
        load(app, st, &ctx);
    }
    if let Some(d) = st.inbox.lock().unwrap().take() { st.data = Some(d); st.loading = false; }
    if let Some(c) = st.coach_in.lock().unwrap().take() { st.coach = Some(c); }
    for (who, img) in st.heads_in.lock().unwrap().drain(..) { st.heads.insert(who.clone(), ctx.load_texture(format!("rk-head-{who}"), img, egui::TextureOptions::NEAREST)); }

    let col = content.shrink2(vec2(38.0, 0.0));
    let mut sa = egui::ScrollArea::vertical().id_salt("ranked-scroll").auto_shrink([false, false]);
    if !st.scroll_init { st.scroll_init = true; if let Some(y) = std::env::var("ORBIT_SCROLL").ok().and_then(|v| v.parse::<f32>().ok()).filter(|y| *y > 0.0) { sa = sa.vertical_scroll_offset(y); } }
    if let Ok(v) = std::env::var("ORBIT_SUBTAB") { if v == "verified" { st.view = 1; } }
    ui.scope_builder(egui::UiBuilder::new().max_rect(col), |ui| {
        let o = sa.show(ui, |ui| {
            ui.set_width(ui.available_width() - 12.0);
            ui.spacing_mut().item_spacing.y = 14.0;
            ui.add_space(10.0);
            let d = st.data.clone().unwrap_or_default();
            let page_w = ui.available_width();
            reveal(ui, "rk-hero", |ui| hero(app, st, ui, &d, t));
            let board = board(st, &d);
            reveal(ui, ("rk-tiers", st.view), |ui| tier_list(app, st, ui, &d, &board));
            if st.view == 0 { reveal(ui, "rk-all", |ui| every_player(ui, &board, st.demo.len())); }
            reveal(ui, "rk-coach", |ui| coach(st, ui));
            reveal(ui, "rk-recent", |ui| crate::pages::winter::section_head(ui, "Recent rounds", "Max 6 counted rounds against the same player per day · needs 4 s and 2 hits · singleplayer never counts"));
            reveal(ui, "rk-matches", |ui| matches(st, ui, &d, page_w));
            ui.add(egui::Label::new(RichText::new("SR works like Elo: 1000 SR is LT5 and every 100 SR is one tier up, to HT1 at 1900. Beating someone stronger gains more, and a clean win gains more than a close one. How strong a non-Orbit opponent is comes from their best tier on PvPTiers, SubTiers, PvPHQ and MCPVP. Orbit players see your SR and tier next to your name in game.").size(12.0).color(FAINT)).wrap());
            ui.add_space(20.0);
        });
        track_scroll(ui.ctx(), &o);
    });
}

fn board(st: &RankedState, d: &Ranked) -> Vec<Player> {
    if st.view == 1 || st.demo.is_empty() { return d.board.clone(); }
    let mut b: Vec<Player> = d.board.iter().chain(st.demo.iter()).cloned().collect();
    b.sort_by(|a, b| b.sr.cmp(&a.sr));
    b
}

fn head_tex(app: &App, st: &mut RankedState, ctx: &egui::Context, p: &Player, mine: bool) -> Option<egui::TextureId> {
    if mine { if let Some((_, face, _, _)) = &app.skin_tex { return Some(face.id()); } }
    if p.demo {
        if !st.faces.contains_key(&p.name) {
            let mut salt = 0;
            let mut px = data::demo_face(&p.name, 0);
            while st.used_faces.contains(&px) && salt < 50 { salt += 1; px = data::demo_face(&p.name, salt); } // no two demo players share a face
            st.used_faces.insert(px);
            let rgba: Vec<u8> = px.iter().flat_map(|c| [c[0], c[1], c[2], 255]).collect();
            st.faces.insert(p.name.clone(), ctx.load_texture(format!("rk-demo-{}", p.name), egui::ColorImage::from_rgba_unmultiplied([8, 8], &rgba), egui::TextureOptions::NEAREST));
        }
        return st.faces.get(&p.name).map(|t| t.id());
    }
    let who = if p.uuid.is_empty() { p.name.clone() } else { p.uuid.clone() };
    head_by(st, &who)
}
fn head_by(st: &mut RankedState, who: &str) -> Option<egui::TextureId> {
    if let Some(t) = st.heads.get(who) { return Some(t.id()); }
    if st.asked.insert(who.to_string()) { if let Some(q) = &st.queue { let _ = q.send(who.to_string()); } }
    None
}

fn paint_head(p: &egui::Painter, r: Rect, tex: Option<egui::TextureId>, radius: u8) {
    p.rect_filled(r, CornerRadius::same(radius), Color32::from_rgb(42, 45, 54));
    if let Some(id) = tex { p.add(egui::epaint::RectShape::filled(r, CornerRadius::same(radius), Color32::WHITE).with_texture(id, Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)))); }
}

fn hero(app: &App, st: &mut RankedState, ui: &mut egui::Ui, d: &Ranked, _t: f32) {
    let ctx = ui.ctx().clone();
    let r = Rect::from_min_size(ui.cursor().min, vec2(ui.available_width(), 178.0));
    ui.allocate_rect(r, Sense::hover());
    let p = ui.painter().clone();
    p.rect_filled(r, CornerRadius::same(18), GLASS);
    grad(&p, r.shrink(1.0), Color32::from_rgba_unmultiplied(255, 255, 255, 10), Color32::from_rgba_unmultiplied(120, 140, 190, 22), false);
    p.rect_stroke(r, CornerRadius::same(18), Stroke::new(1.0, Color32::from_white_alpha(24)), egui::StrokeKind::Inside);
    if app.winter { snow_cap(&p, r); }
    let (name, uuid) = me(app);
    let face = Rect::from_min_size(pos2(r.left() + 24.0, r.top() + 27.0), vec2(84.0, 84.0));
    p.rect_filled(face.expand(2.0).translate(vec2(0.0, 6.0)), CornerRadius::same(20), Color32::from_black_alpha(70));
    let mp = Player { uuid: uuid.replace('-', ""), name: name.clone(), sr: d.sr, tier: data::tier_of(d.sr), best: None, at: 0, demo: false };
    let tex = head_tex(app, st, &ctx, &mp, true);
    paint_head(&p, face, tex, 18);
    p.rect_stroke(face, CornerRadius::same(18), Stroke::new(2.0, Color32::from_white_alpha(36)), egui::StrokeKind::Outside);
    let x = face.right() + 22.0;
    p.text(pos2(x, r.top() + 31.0), Align2::LEFT_CENTER, "O R B I T   R A N K E D", FontId::proportional(11.0), GOLD);
    p.text(pos2(x, r.top() + 55.0), Align2::LEFT_CENTER, if name.is_empty() { "You" } else { &name }, display(23.0), TEXT);
    let played = d.wins + d.losses;
    p.text(pos2(x, r.top() + 79.0), Align2::LEFT_CENTER, format!("{}W · {}L · {}% win rate · {:.1} h played on Orbit", d.wins, d.losses, if played > 0 { (d.wins as f64 * 100.0 / played as f64).round() as i64 } else { 0 }, d.play_min / 60.0), FontId::proportional(13.0), SOFT);
    // kit chips
    let mut cx = x;
    let cy = r.top() + 106.0;
    if d.kits.is_empty() {
        p.text(pos2(cx, cy), Align2::LEFT_CENTER, "Kit tiers (Sword, UHC, Pot, Crystal...) appear after your first rounds in each kit", FontId::proportional(12.0), FAINT);
    }
    let right_limit = r.right() - 290.0;
    for k in &d.kits {
        let tier = data::tier_of(k.sr);
        let g1 = p.layout_no_wrap(k.kit.clone(), display(12.5), INK);
        let g2 = p.layout_no_wrap(tier.into(), display(12.5), INK);
        let g3 = p.layout_no_wrap(format!("{}W {}L", k.w, k.l), FontId::proportional(10.5), INK);
        let w = g1.size().x + g2.size().x + g3.size().x + 12.0 + 24.0;
        if cx + w > right_limit { break; }
        let chip = Rect::from_min_size(pos2(cx, cy - 13.0), vec2(w, 26.0));
        let c = tier_color(tier_num(tier));
        p.rect_filled(chip, CornerRadius::same(13), c);
        grad(&p, chip.shrink(2.0), Color32::from_white_alpha(30), Color32::TRANSPARENT, true);
        let mut tx = chip.left() + 12.0;
        for (g, gap) in [(g1, 6.0), (g2, 6.0), (g3, 0.0)] { let gw = g.size().x; p.galley(pos2(tx, cy - g.size().y / 2.0), g, INK); tx += gw + gap; }
        cx += w + 8.0;
    }
    // SR + badge
    let tier = data::tier_of(d.sr);
    let badge_g = p.layout_no_wrap(if tier == "Unranked" { "Unranked".into() } else { format!("{} {}", &tier[..2], &tier[2..]) }, display(19.0), INK);
    let badge = Rect::from_min_size(pos2(r.right() - 25.0 - badge_g.size().x - 34.0, r.top() + 32.0), vec2(badge_g.size().x + 34.0, 44.0));
    p.rect_filled(badge.translate(vec2(0.0, 5.0)), CornerRadius::same(12), Color32::from_black_alpha(70));
    let tc = tier_color(tier_num(tier));
    p.rect_filled(badge, CornerRadius::same(12), tc);
    grad(&p, Rect::from_min_max(badge.min + vec2(2.0, 1.0), pos2(badge.right() - 2.0, badge.center().y)), Color32::from_white_alpha(70), Color32::from_white_alpha(10), true);
    p.galley(badge.center() - badge_g.size() / 2.0, badge_g, INK);
    let srg = p.layout_no_wrap(d.sr.to_string(), display(52.0), TEXT);
    let unit = p.layout_no_wrap("SR".into(), display(13.0), SOFT);
    let ux = badge.left() - 22.0 - unit.size().x;
    let sx = ux - 6.0 - srg.size().x;
    let sy = r.top() + 18.0;
    let base = sy + srg.size().y * 0.80;
    p.galley(pos2(sx, sy), srg, TEXT);
    p.galley(pos2(ux, base - unit.size().y * 0.8), unit, SOFT);
    // progress
    let into = if d.sr < 1000 { d.sr as f32 / 1000.0 } else if d.sr >= 1900 { 1.0 } else { ((d.sr - 1000) % 100) as f32 / 100.0 };
    let next = if d.sr >= 1900 { "Top tier".to_string() } else if d.sr < 1000 { format!("{} SR to LT5", 1000 - d.sr) } else { format!("{} SR to {}", 100 - (d.sr - 1000) % 100, TIERS[(((d.sr - 1000) / 100) + 1).min(9) as usize]) };
    let py = r.top() + 141.0;
    let btn = Rect::from_min_size(pos2(r.right() - 25.0 - 66.0, py - 15.0), vec2(66.0, 30.0));
    let ng = p.layout_no_wrap(next, FontId::proportional(12.0), SOFT);
    let bar = Rect::from_min_max(pos2(x, py - 4.0), pos2(btn.left() - 24.0 - ng.size().x, py + 4.0));
    p.rect_filled(bar, CornerRadius::same(4), Color32::from_white_alpha(20));
    let fill = Rect::from_min_size(bar.min, vec2(bar.width() * into, bar.height()));
    p.rect_filled(fill.expand(2.0), CornerRadius::same(6), Color32::from_white_alpha(18));
    p.rect_filled(fill, CornerRadius::same(4), Color32::from_rgb(236, 238, 242));
    p.galley(pos2(bar.right() + 12.0, py - ng.size().y / 2.0), ng, SOFT);
    let resp = ui.interact(btn, ui.scope_id().with("rk-refresh"), Sense::click());
    p.rect_filled(btn, CornerRadius::same(9), Color32::from_white_alpha(if resp.hovered() { 22 } else { 12 }));
    p.rect_stroke(btn, CornerRadius::same(9), Stroke::new(1.0, Color32::from_white_alpha(40)), egui::StrokeKind::Inside);
    p.text(btn.center(), Align2::CENTER_CENTER, if st.loading { "..." } else { "Refresh" }, FontId::proportional(12.5), TEXT);
    if resp.clicked() { load(app, st, &ctx); }
}

fn tier_list(app: &App, st: &mut RankedState, ui: &mut egui::Ui, d: &Ranked, board: &[Player]) {
    let ctx = ui.ctx().clone();
    let (myname, _) = me(app);
    ui.horizontal(|ui| {
        let w = ui.available_width();
        let left = ui.cursor().min.x;
        ui.label(RichText::new("Tier list").font(display(16.0)).color(TEXT));
        ui.add_space((w / 2.0 - 110.0 - (ui.cursor().min.x - left)).max(10.0));
        let items = [if st.demo.is_empty() { "All" } else { "All (incl. demo)" }, "Verified"];
        let mut v = st.view;
        if segmented(ui, &items, &mut v) { st.view = v; }
        let note = if st.loading && d.board.is_empty() { "Reading the relay...".to_string() }
            else if d.offline { "Relay unreachable: showing only you.".into() }
            else { format!("{} Orbit player{} seen in the last 12 hours", board.len(), if board.len() == 1 { "" } else { "s" }) }
            + &if d.sr < 1000 { format!(" · You're Unranked ({} SR): {} SR to LT5", d.sr, 1000 - d.sr) } else { String::new() };
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| ui.label(RichText::new(note).size(12.0).color(Color32::from_rgb(122, 128, 144))));
    });
    let avail = ui.available_width();
    let cw = (avail - 40.0) / 5.0;
    let top = ui.cursor().min;
    let list_h = 432.0;
    for n in 1..=5usize {
        let people: Vec<&Player> = board.iter().filter(|p| tier_num(p.tier) == n).collect();
        let r = Rect::from_min_size(top + vec2((n - 1) as f32 * (cw + 10.0), 0.0), vec2(cw, 40.0 + list_h));
        let p = ui.painter().clone();
        p.rect_filled(r, CornerRadius::same(R), GLASS);
        grad(&p, r.shrink(1.0), Color32::from_white_alpha(8), Color32::from_white_alpha(2), true);
        let c = tier_color(n);
        let head = Rect::from_min_size(r.min + vec2(1.0, 1.0), vec2(cw - 2.0, 40.0));
        let mut mesh = egui::Mesh::default();
        let a = c.gamma_multiply(0.32);
        mesh.colored_vertex(head.left_top(), a); mesh.colored_vertex(head.right_top(), Color32::TRANSPARENT); mesh.colored_vertex(head.left_bottom(), a); mesh.colored_vertex(head.right_bottom(), Color32::TRANSPARENT);
        mesh.add_triangle(0, 1, 2); mesh.add_triangle(1, 3, 2);
        p.with_clip_rect(head).add(mesh);
        p.rect_stroke(r, CornerRadius::same(R), Stroke::new(1.0, Color32::from_white_alpha(18)), egui::StrokeKind::Inside);
        p.text(pos2(r.left() + 12.0, head.center().y), Align2::LEFT_CENTER, format!("Tier {n}"), display(14.0), TEXT);
        let cg = p.layout_no_wrap(format_count(people.len() as i64), display(11.5), INK);
        let pill = Rect::from_min_size(pos2(r.right() - 12.0 - cg.size().x - 16.0, head.center().y - 10.0), vec2(cg.size().x + 16.0, 20.0));
        p.rect_filled(pill, CornerRadius::same(10), c);
        p.galley(pill.center() - cg.size() / 2.0, cg, INK);
        // the list scrolls inside its column
        let list = Rect::from_min_max(pos2(r.left() + 6.0, head.bottom() + 6.0), pos2(r.right() - 6.0, r.bottom() - 6.0));
        ui.scope_builder(egui::UiBuilder::new().max_rect(list), |ui| {
            egui::ScrollArea::vertical().id_salt(("rk-col", n, st.view)).max_height(list.height()).auto_shrink([false, false]).show_rows(ui, 36.0, people.len().max(1), |ui, range| {
                ui.spacing_mut().item_spacing.y = 0.0;
                if people.is_empty() { ui.label(RichText::new("Nobody yet").size(12.0).color(FAINT)); return; }
                for i in range {
                    let pl = people[i];
                    let (rr, resp) = ui.allocate_exact_size(vec2(ui.available_width(), 36.0), Sense::hover());
                    let row = rr.shrink2(vec2(0.0, 2.0));
                    let is_me = !myname.is_empty() && pl.name.eq_ignore_ascii_case(&myname);
                    let p = ui.painter();
                    if is_me { p.rect_filled(row, CornerRadius::same(9), Color32::from_white_alpha(22)); p.rect_stroke(row, CornerRadius::same(9), Stroke::new(1.0, Color32::from_white_alpha(60)), egui::StrokeKind::Inside); }
                    else if resp.hovered() { p.rect_filled(row, CornerRadius::same(9), Color32::from_white_alpha(14)); }
                    let tex = head_tex(app, st, &ctx, pl, is_me);
                    let p = ui.painter();
                    paint_head(p, Rect::from_min_size(pos2(row.left() + 8.0, row.center().y - 11.0), vec2(22.0, 22.0)), tex, 6);
                    let right = pl.best.as_ref().map(|b| b.0.clone()).unwrap_or(pl.sr.to_string());
                    let srg = p.layout_no_wrap(right, FontId::proportional(11.0), Color32::from_rgb(138, 144, 160));
                    let sx = row.right() - 8.0 - srg.size().x;
                                        let high = pl.tier.starts_with("HT");
                    let chip_g = p.layout_no_wrap(pl.tier[..2].to_string(), display(10.0), if high { INK } else { Color32::from_rgb(200, 204, 214) });
                    let chip = Rect::from_min_size(pos2(sx - 8.0 - chip_g.size().x - 10.0, row.center().y - 9.0), vec2(chip_g.size().x + 10.0, 18.0));
                    p.rect_filled(chip, CornerRadius::same(5), if high { Color32::from_white_alpha(230) } else { Color32::from_white_alpha(26) });
                    p.galley(chip.center() - chip_g.size() / 2.0, chip_g, if high { INK } else { Color32::from_rgb(200, 204, 214) });
                    p.galley(pos2(sx, row.center().y - srg.size().y / 2.0), srg, Color32::from_rgb(138, 144, 160));
                    let max_w = chip.left() - 8.0 - (row.left() + 38.0);
                    let mut job = egui::text::LayoutJob::simple_singleline(pl.name.clone(), display(13.0), TEXT);
                    job.wrap = egui::text::TextWrapping::truncate_at_width(max_w.max(10.0));
                    let ng = p.layout_job(job);
                    p.galley(pos2(row.left() + 38.0, row.center().y - ng.size().y / 2.0), ng, TEXT);
                    if pl.demo { resp.on_hover_text(format!("{} · {} SR · demo player (only on this PC)", pl.name, pl.sr)); }
                    else if let Some(b) = &pl.best { resp.on_hover_text(format!("{} · {} SR · best kit {} ({})", pl.name, pl.sr, b.0, data::tier_of(b.1))); }
                }
            });
        });
    }
    ui.allocate_rect(Rect::from_min_size(top, vec2(avail, 40.0 + list_h)), Sense::hover());
}

fn every_player(ui: &mut egui::Ui, board: &[Player], demo: usize) {
    crate::pages::winter::section_head(ui, "Every player", &format!("{} players{}", format_count(board.len() as i64), if demo > 0 { " (incl. demo)" } else { "" }));
    let avail = ui.available_width();
    let cols = ((avail + 8.0) / 198.0).floor().max(1.0) as usize;
    let cw = (avail - 8.0 * (cols as f32 - 1.0)) / cols as f32;
    let rows = board.len().div_ceil(cols);
    let outer = Rect::from_min_size(ui.cursor().min, vec2(avail, 420.0f32.min(rows as f32 * 44.0)));
    ui.scope_builder(egui::UiBuilder::new().max_rect(outer), |ui| {
        egui::ScrollArea::vertical().id_salt("rk-all").max_height(outer.height()).auto_shrink([false, false]).show_rows(ui, 44.0, rows, |ui, range| {
            ui.spacing_mut().item_spacing.y = 0.0;
            for row in range {
                let (rr, _) = ui.allocate_exact_size(vec2(avail - 12.0, 44.0), Sense::hover());
                for c in 0..cols {
                    let Some(pl) = board.get(row * cols + c) else { break };
                    let w = (rr.width() - 8.0 * (cols as f32 - 1.0)) / cols as f32;
                    let r = Rect::from_min_size(pos2(rr.left() + c as f32 * (w + 8.0), rr.top()), vec2(w, 36.0));
                    let p = ui.painter();
                    p.rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha(10));
                    p.rect_stroke(r, CornerRadius::same(10), Stroke::new(1.0, Color32::from_white_alpha(if pl.demo { 12 } else { 20 })), egui::StrokeKind::Inside);
                    let sm = p.layout_no_wrap(format!("{} · {}", pl.sr, pl.tier), FontId::proportional(11.5), SOFT);
                    let sx = r.right() - 12.0 - sm.size().x;
                    p.galley(pos2(sx, r.center().y - sm.size().y / 2.0), sm, SOFT);
                    let mut job = egui::text::LayoutJob::simple_singleline(pl.name.clone(), display(12.5), TEXT);
                    job.wrap = egui::text::TextWrapping::truncate_at_width((sx - r.left() - 20.0).max(10.0));
                    let ng = p.layout_job(job);
                    p.galley(pos2(r.left() + 12.0, r.center().y - ng.size().y / 2.0), ng, TEXT);
                }
            }
        });
    });
    let _ = cw;
    ui.allocate_rect(outer, Sense::hover());
}

fn fmt_skill(v: Option<f64>, s: &data::Skill) -> String {
    match v { None => "–".into(), Some(v) => format!("{}{}", if s.decimals > 0 { format!("{v:.*}", s.decimals) } else { format!("{}", v.round() as i64) }, s.unit) }
}

fn open_video(q: &str) {
    let url = format!("https://www.youtube.com/results?search_query={}", crate::net::enc(q));
    let _ = std::process::Command::new("explorer").arg(url).spawn(); // only YouTube searches, opened in the user's browser
}

fn coach(st: &mut RankedState, ui: &mut egui::Ui) {
    let note = st.coach.as_ref().filter(|c| c.fights > 0).map(|c| format!("From your last {} fights · {} min · {} hits landed, {} taken", c.fights, (c.seconds as f64 / 60.0).round(), c.hits, c.taken)).unwrap_or_default();
    crate::pages::winter::section_head(ui, "Coach", &note);
    let Some(c) = st.coach.as_ref().filter(|c| c.fights > 0) else {
        ui.label(RichText::new(if st.coach.is_none() { "Reading your fights..." } else { "No fights recorded yet. Fight a few players (or Orbit's bot in your practice world) and the coach reads them here." }).size(12.0).color(FAINT));
        return;
    };
    let avail = ui.available_width();
    if c.focus.is_empty() { ui.label(RichText::new("Every skill is at or above its goal. Keep it up.").size(12.0).color(FAINT)); }
    else {
        let cw = (avail - 20.0) / 3.0;
        ui.horizontal_top(|ui| {
            ui.spacing_mut().item_spacing.x = 10.0;
            for (rank, &i) in c.focus.iter().enumerate() {
                let s = &data::SKILLS[i];
                ui.allocate_ui(vec2(cw, 0.0), |ui| {
                    egui::Frame::new().fill(GLASS).stroke(Stroke::new(1.0, Color32::from_white_alpha(18))).corner_radius(CornerRadius::same(R)).inner_margin(egui::Margin::same(14)).show(ui, |ui| {
                        ui.set_width(cw - 30.0);
                        ui.spacing_mut().item_spacing.y = 8.0;
                        ui.horizontal(|ui| {
                            let (b, _) = ui.allocate_exact_size(vec2(28.0, 28.0), Sense::hover());
                            ui.painter().rect_filled(b, CornerRadius::same(9), GOLD);
                            grad(ui.painter(), b.shrink(1.0), Color32::from_white_alpha(40), Color32::from_black_alpha(40), true);
                            ui.painter().text(b.center(), Align2::CENTER_CENTER, (rank + 1).to_string(), display(14.0), INK);
                            ui.vertical(|ui| {
                                ui.spacing_mut().item_spacing.y = 0.0;
                                ui.label(RichText::new("W O R K   O N").size(10.0).color(GOLD));
                                ui.label(RichText::new(s.name).font(display(14.5)).color(TEXT));
                            });
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Min), |ui| {
                                ui.vertical(|ui| {
                                    ui.spacing_mut().item_spacing.y = 0.0;
                                    ui.label(RichText::new(fmt_skill(c.values[i], s)).font(display(17.0)).color(GOLD));
                                    ui.label(RichText::new(format!("goal {}{}", if s.decimals > 0 { format!("{:.*}", s.decimals, s.target) } else { format!("{}", s.target) }, s.unit)).size(10.5).color(Color32::from_rgb(138, 144, 160)));
                                });
                            });
                        });
                        ui.label(RichText::new(s.what).size(12.0).color(Color32::from_rgb(138, 144, 160)));
                        ui.label(RichText::new(s.tip).size(13.0).color(Color32::from_rgb(223, 226, 234)));
                        for (title, q) in s.videos {
                            let (r, resp) = ui.allocate_exact_size(vec2(ui.available_width(), 30.0), Sense::click());
                            let p = ui.painter();
                            p.rect_filled(r, CornerRadius::same(9), if resp.hovered() { Color32::from_white_alpha(22) } else { Color32::from_black_alpha(60) });
                            p.rect_stroke(r, CornerRadius::same(9), Stroke::new(1.0, Color32::from_white_alpha(if resp.hovered() { 60 } else { 18 })), egui::StrokeKind::Inside);
                            let ic = Rect::from_min_size(pos2(r.left() + 10.0, r.center().y - 6.5), vec2(18.0, 13.0));
                            p.rect_filled(ic, CornerRadius::same(4), Color32::from_rgb(232, 234, 237));
                            let c0 = ic.center() + vec2(1.0, 0.0);
                            p.add(egui::Shape::convex_polygon(vec![c0 + vec2(-2.5, -3.0), c0 + vec2(3.0, 0.0), c0 + vec2(-2.5, 3.0)], INK, Stroke::NONE));
                            p.text(pos2(ic.right() + 8.0, r.center().y), Align2::LEFT_CENTER, *title, FontId::proportional(12.5), TEXT);
                            if resp.clicked() { open_video(q); }
                            if resp.hovered() { ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand); }
                        }
                    });
                });
            }
        });
    }
    // every skill as a bar
    egui::Frame::new().fill(GLASS).stroke(Stroke::new(1.0, Color32::from_white_alpha(18))).corner_radius(CornerRadius::same(R)).inner_margin(egui::Margin::same(14)).show(ui, |ui| {
        ui.set_width(avail - 30.0);
        let cw = (avail - 30.0 - 36.0) / 3.0;
        let top = ui.cursor().min;
        for (i, s) in data::SKILLS.iter().enumerate() {
            let r = Rect::from_min_size(top + vec2((i % 3) as f32 * (cw + 18.0), (i / 3) as f32 * 26.0), vec2(cw, 20.0));
            let p = ui.painter();
            p.text(r.left_center(), Align2::LEFT_CENTER, s.name, FontId::proportional(12.5), TEXT);
            let track = Rect::from_min_max(pos2(r.left() + 120.0, r.center().y - 3.5), pos2(r.right() - 88.0, r.center().y + 3.5));
            p.rect_filled(track, CornerRadius::same(4), Color32::from_white_alpha(20));
            let sc = c.scores[i];
            let pct = sc.map(|v| (v * 0.8).min(1.0) as f32).unwrap_or(0.0);
            let col = match sc { None => Color32::TRANSPARENT, Some(v) if v >= 1.0 => Color32::from_rgb(140, 220, 170), Some(v) if v >= 0.75 => Color32::from_rgb(240, 205, 120), _ => GOLD.gamma_multiply(0.8) };
            p.rect_filled(Rect::from_min_size(track.min, vec2(track.width() * pct, track.height())), CornerRadius::same(4), col);
            let gx = track.left() + track.width() * 0.8;
            p.line_segment([pos2(gx, track.top() - 3.0), pos2(gx, track.bottom() + 3.0)], Stroke::new(1.5, Color32::from_white_alpha(140)));
            p.text(r.right_center(), Align2::RIGHT_CENTER, fmt_skill(c.values[i], s), display(12.5), if sc.is_none() { FAINT } else { TEXT });
            let resp = ui.interact(r, ui.scope_id().with(("rk-skill", i)), Sense::hover());
            resp.on_hover_text(s.what);
        }
        ui.allocate_rect(Rect::from_min_size(top, vec2(avail - 30.0, data::SKILLS.len().div_ceil(3) as f32 * 26.0 - 6.0)), Sense::hover());
        if !c.strengths.is_empty() {
            ui.label(RichText::new(format!("Strengths: {}", c.strengths.iter().map(|i| data::SKILLS[*i].name).collect::<Vec<_>>().join(", "))).size(12.5).color(GOOD));
        }
    });
}

fn ago(t: i64) -> String {
    let s = (crate::auth::now_ms() as i64 - t) as f64 / 1000.0;
    if s < 60.0 { "just now".into() } else if s < 3600.0 { format!("{}m ago", (s / 60.0) as i64) } else if s < 86400.0 { format!("{}h ago", (s / 3600.0) as i64) } else { format!("{}d ago", (s / 86400.0) as i64) }
}

fn matches(st: &mut RankedState, ui: &mut egui::Ui, d: &Ranked, w: f32) {
    if d.matches.is_empty() {
        ui.label(RichText::new("No rounds yet. Fight someone 1v1 on any server: the round counts when one of you dies.").size(12.0).color(FAINT));
        return;
    }
    for m in &d.matches {
        let (r, _) = ui.allocate_exact_size(vec2(w, 52.0), Sense::hover());
        if !ui.is_rect_visible(r) { continue; }
        let a = if m.counted { 1.0 } else { 0.6 };
        let tex = head_by(st, &m.opp);
        let p = ui.painter();
        p.rect_filled(r, CornerRadius::same(12), GLASS);
        grad(p, r.shrink(1.0), Color32::from_white_alpha(10), Color32::from_white_alpha(2), false);
        p.rect_stroke(r, CornerRadius::same(12), Stroke::new(1.0, Color32::from_white_alpha(18)), egui::StrokeKind::Inside);
        let res = Rect::from_min_size(pos2(r.left() + 14.0, r.center().y - 12.0), vec2(54.0, 24.0));
        let (bg, fg) = if m.win { (Color32::from_rgba_unmultiplied(140, 220, 170, 40), Color32::from_rgb(140, 226, 170)) } else { (Color32::from_white_alpha(22), GOLD) };
        p.rect_filled(res, CornerRadius::same(8), bg.gamma_multiply(a));
        p.text(res.center(), Align2::CENTER_CENTER, if m.win { "WIN" } else { "LOSS" }, display(11.5), fg.gamma_multiply(a));
        let hr = Rect::from_min_size(pos2(res.right() + 12.0, r.center().y - 15.0), vec2(30.0, 30.0));
        paint_head(p, hr, tex, 8);
        if a < 1.0 { p.rect_filled(hr, CornerRadius::same(8), Color32::from_black_alpha(90)); }
        p.text(pos2(hr.right() + 12.0, r.center().y - 9.0), Align2::LEFT_CENTER, &m.opp, display(14.0), TEXT.gamma_multiply(a));
        p.text(pos2(hr.right() + 12.0, r.center().y + 10.0), Align2::LEFT_CENTER, format!("{} SR ({}) · {} · {}", m.opp_sr, m.src, if m.server.is_empty() { "server" } else { &m.server }, ago(m.t)), FontId::proportional(12.0), Color32::from_rgb(138, 144, 160).gamma_multiply(a));
        let perf = m.perf.label();   // ping, jitter and frame times during the round, beside the result
        if !perf.is_empty() {
            let x = r.right() - if m.counted { 70.0 } else { 16.0 };
            let y = if m.counted { r.center().y } else { r.center().y + 11.0 };
            p.text(pos2(x, y), Align2::RIGHT_CENTER, &perf, FontId::proportional(11.5), Color32::from_rgb(138, 144, 160).gamma_multiply(a));
        }
        let wy = if m.counted || perf.is_empty() { r.center().y } else { r.center().y - 9.0 };
        if m.counted { p.text(pos2(r.right() - 16.0, r.center().y), Align2::RIGHT_CENTER, format!("{}{}", if m.delta >= 0 { "+" } else { "" }, m.delta), display(16.0), fg); }
        else { p.text(pos2(r.right() - 16.0, wy), Align2::RIGHT_CENTER, format!("Not counted · {}", m.why), FontId::proportional(12.0), WARN.gamma_multiply(a)); }
    }
}


/// Another account became active: start over next time this page shows.
pub(crate) fn forget(app: &mut App) { app.states.remove(&std::any::TypeId::of::<RankedState>()); }
