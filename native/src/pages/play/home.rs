// The main menu: the whole window is the world with you in it. Your numbers as one quiet line, the server names as a wheel
// (the one in the middle is where Play goes), one button. Your last clip and a note to yourself are stuck on by hand: drag
// them where you like.
use super::*;

/// Midnight glass, for the small line of numbers.
const NIGHT: Color32 = Color32::from_rgb(12, 17, 38);
const NIGHT_HI: Color32 = Color32::from_rgb(28, 36, 66);
const PAPER: Color32 = Color32::from_rgb(247, 243, 232);
const PENCIL: Color32 = Color32::from_rgb(58, 50, 42);
const NOTE: Color32 = Color32::from_rgb(255, 222, 122);

fn at(ui: &mut egui::Ui, r: Rect, layout: Layout, add: impl FnOnce(&mut egui::Ui)) { ui.scope_builder(egui::UiBuilder::new().max_rect(r).layout(layout), add); }

/// A piece of paper turned by `turn` radians around `c`; `uv` true = the texture fills it.
fn sheet(p: &egui::Painter, c: Pos2, size: egui::Vec2, turn: f32, col: Color32, tex: Option<egui::TextureId>) {
    let rot = egui::emath::Rot2::from_angle(turn);
    let mut m = tex.map_or_else(egui::Mesh::default, egui::Mesh::with_texture);
    for (x, y) in [(0.0, 0.0), (1.0, 0.0), (1.0, 1.0), (0.0, 1.0)] {
        let uv = if tex.is_some() { pos2(x, y) } else { egui::epaint::WHITE_UV };
        m.vertices.push(egui::epaint::Vertex { pos: c + rot * vec2((x - 0.5) * size.x, (y - 0.5) * size.y), uv, color: col });
    }
    m.indices.extend([0, 1, 2, 0, 2, 3]);
    p.add(m);
}
fn shadow(p: &egui::Painter, c: Pos2, size: egui::Vec2, turn: f32, lift: f32) { for k in 0..4 { sheet(p, c + vec2(3.0, 5.0) * lift, size + egui::Vec2::splat(k as f32 * 4.0 * lift), turn, Color32::from_black_alpha(26), None); } }
fn write(p: &egui::Painter, c: Pos2, off: egui::Vec2, turn: f32, g: Arc<egui::Galley>, col: Color32) {
    let mut s = egui::epaint::TextShape::new(c + egui::emath::Rot2::from_angle(turn) * off, g, col);
    s.angle = turn;
    p.add(s);
}

/// Something stuck on the menu: where it sits (dragged there, kept in settings.menuPins), and its response.
fn pinned(app: &mut App, ui: &mut egui::Ui, id: &str, home: Pos2, size: egui::Vec2, within: Rect) -> (Pos2, egui::Response) {
    let v = &app.settings["menuPins"][id];
    let off = vec2(v[0].as_f64().unwrap_or(0.0) as f32, v[1].as_f64().unwrap_or(0.0) as f32);
    let keep = |c: Pos2| pos2(c.x.clamp(within.left() + size.x / 2.0, (within.right() - size.x / 2.0).max(within.left() + size.x / 2.0)), c.y.clamp(within.top() + size.y / 2.0, (within.bottom() - size.y / 2.0).max(within.top() + size.y / 2.0)));
    let c = keep(home + off);
    let resp = ui.interact(Rect::from_center_size(c, size), ui.scope_id().with(("pin", id)), Sense::click_and_drag());
    let c = if resp.dragged() {
        let n = keep(c + resp.drag_delta());
        let (dx, dy) = (n.x - home.x, n.y - home.y);
        if !app.settings["menuPins"].is_object() { app.settings["menuPins"] = json!({}); }
        app.settings["menuPins"][id] = json!([dx.round(), dy.round()]);
        n
    } else { c };
    if resp.drag_stopped() { app.persist(); }
    if resp.hovered() { ui.ctx().set_cursor_icon(if resp.dragged() { egui::CursorIcon::Grabbing } else { egui::CursorIcon::PointingHand }); }
    (c, resp)
}

/// "last night", "today", "on Sunday", "21 Dec"
fn when(ms: i64) -> String {
    let (y, m, d, h, _) = crate::pages::stats::local(ms);
    let (ty, tm, td) = sys::today();
    match days_from_civil(ty, tm, td) - days_from_civil(y, m, d) {
        0 => if h < 5 { "last night".into() } else { "today".into() },
        1 => if h >= 18 { "last night".into() } else { "yesterday".into() },
        n @ 2..=6 => format!("on {}", ["Thursday", "Friday", "Saturday", "Sunday", "Monday", "Tuesday", "Wednesday"][(days_from_civil(ty, tm, td) - n).rem_euclid(7) as usize]), // 1970-01-01 was a Thursday
        _ => crate::pages::stats::day_month(ms),
    }
}

pub(super) fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32, active: bool) {
    let ctx = ui.ctx().clone();
    let wide = content.width() > 940.0;
    // ---- you, on your block
    let h = (content.height() * 0.80).min(560.0);
    let feet = pos2(content.left() + content.width() * if wide { 0.63 } else { 0.68 }, content.bottom() - 46.0);
    let model = Rect::from_min_max(pos2(feet.x - h * 0.42, feet.y - h), pos2(feet.x + h * 0.42, feet.y));
    let tex = { let c = ctx.clone(); app.state::<PlayState>().scene.get_or_insert_with(|| scene::texture(&c)).clone() };
    scene::paint(&ui.painter().clone(), &tex, model, app.winter, t, app.motion());
    super::super::party::lineup(app, ui, model, model, t);
    figure(app, ui, model, t);
    lunar_banner(app, ui, content);

    let mut goto = None;
    // ---- your numbers, as one quiet line
    let mut x = content.left();
    let pt = app.settings["playtime"].clone();
    let (ty, tm, td) = sys::today();
    let today = days_from_civil(ty, tm, td);
    let day = |z: i64| pt["days"][day_key(z)].as_f64().unwrap_or(0.0);
    let streak = (0..366).take_while(|k| day(today - k) > 0.0 || *k == 0).filter(|k| day(today - k) > 0.0).count();
    let week: f64 = (0..7).map(|k| day(today - k)).sum();
    let total = pt["totalMin"].as_f64().unwrap_or(0.0).max(app.played);
    let mut chips = vec![(format!("{:.0} h", total / 60.0), "played", Page::Stats), (format!("{:.0} h", week / 60.0), "this week", Page::Stats), (streak.to_string(), if streak == 1 { "day in a row" } else { "days in a row" }, Page::Stats)];
    if let Some(sr) = app.ranked["sr"].as_i64() { let t = tier(sr); chips.insert(0, (format!("{t}{}{sr}", if t.is_empty() { "" } else { " " }), "SR", Page::Ranked)); }
    for (k, (a, b, page)) in chips.into_iter().enumerate() {
        let (ga, gb) = (ui.painter().layout_no_wrap(a, display(14.0), TEXT), ui.painter().layout_no_wrap(b.into(), FontId::proportional(12.5), MUTED));
        let r = Rect::from_min_size(pos2(x, content.top()), vec2(ga.size().x + gb.size().x + 30.0, 31.0));
        let resp = ui.interact(r, ui.scope_id().with(("chip", k)), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
        let h = ctx.animate_bool_with_time(resp.id, resp.hovered(), 0.12);
        let p = ui.painter();
        gradient_rect(p, r, 15.5, &[(0.0, NIGHT_HI.gamma_multiply(0.85 + 0.15 * h)), (1.0, NIGHT.gamma_multiply(0.85))]);
        gloss(p, r.shrink(1.0), 14.5, 0.07 + 0.06 * h);
        p.rect_stroke(r, CornerRadius::same(15), Stroke::new(1.0, Color32::from_white_alpha((26.0 + 26.0 * h) as u8)), egui::StrokeKind::Inside);
        let gx = r.left() + 13.0 + ga.size().x + 5.0;
        p.galley(pos2(r.left() + 13.0, r.center().y - ga.size().y / 2.0), ga, TEXT);
        p.galley(pos2(gx, r.center().y - gb.size().y / 2.0), gb, MUTED);
        if resp.clicked() { goto = Some(page); }
        x = r.right() + 8.0;
    }
    // ---- the server names: wheel, arrow keys or a click turn the list, the big one is where Play goes
    let foot = 116.0;
    let area = Rect::from_min_max(pos2(content.left(), content.top() + 48.0), pos2(content.left() + content.width() * 0.44, content.bottom() - foot));
    let list = app.servers.clone();
    let mut idx = list.iter().position(|s| s.ip == app.server).map_or(0, |i| i + 1);
    let free = active && ctx.memory(|m| m.focused().is_none());
    let mut step = 0i32;
    if free { step += ctx.input(|i| i.num_presses(egui::Key::ArrowDown) as i32 - i.num_presses(egui::Key::ArrowUp) as i32); }
    if active && ui.rect_contains_pointer(area) { let w = wheel_delta(&ctx); if w.abs() > 4.0 { step += if w < 0.0 { 1 } else { -1 }; } }
    idx = (idx as i32 + step).clamp(0, list.len() as i32) as usize;
    let at_ = ctx.animate_value_with_time(egui::Id::unique("menu-at"), idx as f32, if app.motion() { 0.18 } else { 0.0 });
    let clip = ui.painter().with_clip_rect(area);
    let pings = app.shared.lock().unwrap().pings.clone();
    let far = app.state::<PlayState>().pings.lock().unwrap().clone();
    // a row's distance from the middle: the chosen one stands tall, its neighbours pack closer and fade
    let mid = area.top() + area.height() * 0.52;
    let y_of = |d: f32| mid + d.signum() * (d.abs().min(1.0) * 62.0 + (d.abs() - 1.0).max(0.0) * 38.0);
    for k in 0..=list.len() {
        let d = k as f32 - at_;
        let (y, near) = (y_of(d), (1.0 - d.abs()).max(0.0));
        let fade = (1.0 - ((d.abs() - 1.0).max(0.0) * 0.28)).clamp(0.0, 1.0);
        if fade <= 0.02 || y < area.top() - 20.0 || y > area.bottom() + 20.0 { continue; }
        let s = if k == 0 { None } else { list.get(k - 1) };
        let r = Rect::from_center_size(pos2(area.center().x, y), vec2(area.width(), 36.0 + 38.0 * near));
        let resp = ui.interact(r.intersect(area), ui.scope_id().with(("srv", k)), Sense::click()).on_hover_cursor(egui::CursorIcon::PointingHand);
        let col = MUTED.lerp_to_gamma(Color32::WHITE, near.max(if resp.hovered() { 0.6 } else { 0.0 })).gamma_multiply(fade);
        let ic = Rect::from_center_size(pos2(area.left() + 26.0, y), egui::Vec2::splat(24.0 + 26.0 * near));
        let mut child = ui.new_child(egui::UiBuilder::new().max_rect(area));
        child.set_clip_rect(area);
        child.multiply_opacity(fade * (0.55 + 0.45 * near));
        let cp = child.painter().clone();
        match s {
            Some(servers::Server { icon: Some(b), ip, .. }) => egui::Image::from_bytes(format!("bytes://srv/{ip}.png"), b.clone()).corner_radius(CornerRadius::same(6)).paint_at(&child, ic),
            s => {
                gradient_rect(&cp, ic, 8.0, &[(0.0, Color32::from_white_alpha(44)), (1.0, Color32::from_white_alpha(16))]);
                gloss(&cp, ic.shrink(1.0), 7.0, 0.10);
                match s { None => icon(&cp, ic.center(), '\u{E80F}', ic.height() * 0.5, TEXT), Some(s) => { cp.text(ic.center(), Align2::CENTER_CENTER, s.name.chars().next().unwrap_or('?').to_uppercase().to_string(), display(ic.height() * 0.45), MUTED); } }
            }
        }
        let name = s.map_or("Main menu", |s| s.name.as_str());
        let big = clip.layout_no_wrap(name.to_string(), display(38.0), col);
        let fit = ((area.width() - 72.0) / big.size().x).min(1.0);
        let k2 = (0.46 + 0.54 * near) * if near > 0.0 { fit.max(0.46) } else { 1.0 };
        let g = clip.layout_no_wrap(name.to_string(), display((38.0 * k2).round()), col);
        let ty = y - g.size().y / 2.0 - 9.0 * near;
        clip.galley(pos2(area.left() + 64.0, ty), g, col);
        if near > 0.5 {
            let sub = match s.map(|s| (&s.ip, pings.get(&s.ip), far.get(&s.ip).and_then(|f| f.1))) {
                None => "Pick a world or server in game".into(),
                Some((ip, Some(Some(n)), Some(ms))) => format!("{ip}  ·  {} on  ·  {ms} ms", format_count(*n)),
                Some((ip, Some(Some(n)), None)) => format!("{ip}  ·  {} on", format_count(*n)),
                Some((ip, Some(None), _)) => format!("{ip}  ·  offline"),
                Some((ip, None, _)) => ip.clone(),
            };
            clip.text(pos2(area.left() + 66.0, y + 23.0), Align2::LEFT_CENTER, sub, FontId::proportional(13.5), Color32::from_rgb(196, 208, 226).gamma_multiply((near - 0.5) * 2.0));
        }
        if resp.clicked() { idx = k; }
        if resp.double_clicked() { prelaunch::press(app, &ctx); }
    }
    app.server = if idx == 0 { String::new() } else { list[idx - 1].ip.clone() };
    // ---- Play, and the two switches under it
    let play = Rect::from_min_size(pos2(content.left(), content.bottom() - foot + 12.0), vec2(316.0, 54.0));
    at(ui, play, Layout::top_down(Align::Min), |ui| play_button(app, ui, t));
    at(ui, Rect::from_min_size(pos2(content.left(), play.bottom() + 14.0), vec2(560.0, 24.0)), Layout::left_to_right(Align::Center), |ui| {
        switch(ui, &mut app.offline); ui.label(RichText::new("Offline").size(12.5).color(MUTED));
        ui.add_space(8.0);
        switch(ui, &mut app.bot); ui.label(RichText::new("AI bot (F8)").size(12.5).color(MUTED));
        ui.add_space(8.0);
        {
            use crate::standby::{self, Status};
            let mut on = standby::is_enabled(app);
            let hint = match standby::status(app) {
                Status::Ready => "Minecraft is loaded and asleep: Play opens it at once.",
                Status::Loading => "Minecraft is loading in the background.",
                Status::NoRoom => "Not enough free memory right now, so Play loads Minecraft the normal way.",
                Status::Off => "Loads Minecraft in the background when Orbit opens, so Play opens it at once. Uses about 2 GB of memory while it waits.",
            };
            let dot = match standby::status(app) { Status::Ready => Some(GOOD), Status::Loading => Some(ACCENT), _ => None };
            if switch(ui, &mut on) { standby::toggle(app); }
            ui.label(RichText::new("Instant start").size(12.5).color(MUTED)).on_hover_text(hint);
            if let Some(c) = dot { let (r, _) = ui.allocate_exact_size(vec2(7.0, 7.0), Sense::hover()); ui.painter().circle_filled(r.center(), 3.0, c); }
        }
        ui.add_space(8.0);
        if arrow_link(ui, "Explore", true, 12.5).clicked() { go_to(app, &ctx, 1, None); }
    });
    if let State::Failed(e) = app.shared.lock().unwrap().state.clone() { at(ui, Rect::from_min_size(pos2(play.right() + 18.0, play.top()), vec2(300.0, 54.0)), Layout::left_to_right(Align::Center), |ui| { ui.add(egui::Label::new(RichText::new(e).size(12.5).color(WARN)).wrap()); }); }

    if wide { pins(app, ui, content, &mut goto); }
    if free && ctx.input(|i| i.key_pressed(egui::Key::Enter)) { prelaunch::press(app, &ctx); }
    if let Some(p) = goto { app.go(p, &ctx); }
}

/// Your newest clip as a photo, and the note.
fn pins(app: &mut App, ui: &mut egui::Ui, content: Rect, goto: &mut Option<Page>) {
    let ctx = ui.ctx().clone();
    // ---- the clip (the library is read again every 10 s: a new one shows up when you come back from the game)
    let dir = app.paths.data.join("clips");
    let st = app.state::<PlayState>();
    if st.clip_at.is_none_or(|a| a.elapsed().as_secs() >= 10) {
        st.clip_at = Some(std::time::Instant::now());
        let lib: Value = std::fs::read(dir.join("library.json")).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null);
        let newest = lib.as_array().and_then(|l| l.iter().max_by_key(|c| c["created"].as_i64().unwrap_or(0))).cloned();
        if newest.as_ref().map(|c| &c["id"]) != st.clip.as_ref().map(|c| &c.0["id"]) {
            st.clip = newest.map(|c| {
                let tex = c["thumb"].as_str().and_then(|p| std::fs::read(p).ok()).and_then(|b| image::load_from_memory(&b).ok()).map(|i| { let i = i.to_rgba8(); ctx.load_texture("play-clip", egui::ColorImage::from_rgba_unmultiplied([i.width() as usize, i.height() as usize], i.as_raw()), egui::TextureOptions::LINEAR) });
                (c, tex)
            });
        }
    }
    let clip = st.clip.as_ref().and_then(|(c, t)| t.as_ref().map(|t| (c.clone(), t.clone())));
    if let Some((c, tex)) = clip {
        let (size, turn) = (vec2(176.0, 128.0), 0.052);
        let (at, resp) = pinned(app, ui, "clip", pos2(content.right() - 86.0, content.top() + 66.0), size, content.expand2(vec2(14.0, 6.0)));
        let up = ctx.animate_bool_with_time(resp.id, resp.hovered() || resp.dragged(), 0.12);
        let p = ui.painter();
        shadow(p, at, size, turn, 1.0 + up * 0.8);
        let at = at - vec2(0.0, 2.0 * up);
        sheet(p, at, size, turn, PAPER, None);
        let rot = egui::emath::Rot2::from_angle(turn);
        sheet(p, at + rot * vec2(0.0, -9.5), vec2(162.0, 91.0), turn, Color32::WHITE, Some(tex.id()));
        sheet(p, at + rot * vec2(-6.0, -size.y / 2.0), vec2(60.0, 17.0), turn - 0.09, Color32::from_rgba_unmultiplied(255, 232, 170, 175), None);
        let (title, dur) = (c["title"].as_str().unwrap_or(""), c["dur"].as_f64().unwrap_or(0.0) as i64);
        // Orbit's own names ("Minecraft 2026-12-21 21-49-00", "win vs X") say less than the day; a name you gave it stays
        let what = if title.to_lowercase().starts_with("win vs ") { format!("beat {}", title[7..].split(' ').next().unwrap_or("").trim_matches('_')) } else if title.starts_with("Minecraft 20") || title.is_empty() { "clip".into() } else { title.chars().take(18).collect() };
        let full = format!("{what}, {}  {}:{:02}", when(c["created"].as_i64().unwrap_or(0)), dur / 60, dur % 60);
        let mut g = p.layout_no_wrap(full, hand(14.0), PENCIL);
        if g.size().x > 160.0 { g = p.layout_no_wrap(format!("{what}, {}", when(c["created"].as_i64().unwrap_or(0))), hand(14.0), PENCIL); }
        write(p, at, vec2(-80.0, 41.5), turn, g, PENCIL);
        if resp.clicked() { *goto = Some(Page::Clips); }
    }
    // ---- the note
    let (size, turn) = (vec2(132.0, 108.0), -0.045);
    let (at, resp) = pinned(app, ui, "note", pos2(content.right() - 64.0, content.top() + 188.0), size, content.expand2(vec2(14.0, 6.0)));
    let id = ui.scope_id().with("note-text");
    let edit = app.state::<PlayState>().note_edit;
    let text = app.settings["menuNote"].as_str().unwrap_or("").to_string();
    let turn = if edit { 0.0 } else { turn };
    let p = ui.painter();
    shadow(p, at, size, turn, 1.0);
    sheet(p, at, size, turn, NOTE, None);
    sheet(p, at + egui::emath::Rot2::from_angle(turn) * vec2(0.0, -size.y / 2.0 + 10.0), vec2(size.x, 20.0), turn, Color32::from_rgba_unmultiplied(214, 168, 60, 60), None); // the sticky strip
    let inner = Rect::from_center_size(at + vec2(0.0, 8.0), size - vec2(22.0, 34.0));
    if edit {
        let mut now = text.clone();
        let r = ui.put(inner, egui::TextEdit::multiline(&mut now).id(id).font(hand(16.0)).text_color(PENCIL).frame(egui::Frame::NONE).char_limit(110).desired_rows(4));
        if now != text { app.settings["menuNote"] = now.into(); }
        if r.lost_focus() || ctx.input(|i| i.key_pressed(egui::Key::Escape)) || ctx.input(|i| i.pointer.any_pressed()) && !resp.contains_pointer() && !r.contains_pointer() { app.state::<PlayState>().note_edit = false; app.persist(); }
    } else {
        let empty = text.trim().is_empty();
        let g = p.layout(if empty { "write yourself\na note".into() } else { text }, hand(16.0), PENCIL, inner.width());
        write(&p.with_clip_rect(Rect::from_center_size(at, size)), at, vec2(-inner.width() / 2.0, -size.y / 2.0 + 25.0), turn, g, if empty { PENCIL.gamma_multiply(0.45) } else { PENCIL });
        if resp.clicked() { app.state::<PlayState>().note_edit = true; ctx.memory_mut(|m| m.request_focus(id)); }
    }
}
