// Play > Explore: the section rail on the left (scroll-spy), a giant backdrop word for the section you're
// reading, and five sections over eased scrolling. Numbers count up and the chart grows as sections arrive.
use super::{PlayState, SECTIONS, go_to, modrinth, panoramas, signal};
use crate::kit::*;
use crate::{App, Page};
use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontId, Layout, Rect, RichText, Sense, Stroke, pos2, vec2};
use serde_json::{Value, json};

const BAD: Color32 = Color32::from_rgb(232, 179, 122); // web --bad
fn gb(mb: f64) -> String { format!("{:.1} GB", mb / 1024.0) }
fn ease(x: f32) -> f32 { 1.0 - (1.0 - x.clamp(0.0, 1.0)).powi(3) }
fn fmt_num(n: i64) -> String { if n >= 1_000_000 { format!("{:.1}M", n as f64 / 1e6) } else if n >= 1000 { format!("{:.1}k", n as f64 / 1e3) } else { n.to_string() } }

pub(super) fn ui(app: &mut App, ui: &mut egui::Ui, rect: Rect, active: bool) {
    let ctx = ui.ctx().clone();
    let now = ctx.input(|i| i.time);
    apply_bg_results(app, &ctx);
    // ---- rail
    let rail = Rect::from_min_size(pos2(rect.left() + 8.0, rect.center().y - 150.0), vec2(220.0, 300.0));
    let (spy, mut jump) = { let st = app.state::<PlayState>(); (st.spy, if st.tops.is_empty() { None } else { st.jump.take() }) };
    let mut home = false;
    ui.scope_builder(egui::UiBuilder::new().max_rect(rail), |ui| {
           ui.spacing_mut().item_spacing.y = 2.0;
           let (r, resp) = ui.allocate_exact_size(vec2(220.0, 40.0), Sense::click());
           if resp.hovered() { ui.painter().rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha(10)); }
           let col = if resp.hovered() { TEXT } else { MUTED };
           arrow(ui.painter(), pos2(r.left() + 20.0, r.center().y), 10.0, false, col);
           ui.painter().text(pos2(r.left() + 34.0, r.center().y), Align2::LEFT_CENTER, "Home", FontId::proportional(13.5), col);
           if resp.clicked() { home = true; }
           for (i, s) in SECTIONS.iter().enumerate() {
               let (r, resp) = ui.allocate_exact_size(vec2(220.0, 40.0), Sense::click());
               let on = i == spy;
               let h = ctx.animate_bool_with_time(resp.id, on || resp.hovered(), 0.15);
               ui.painter().rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha((h * if on { 15.0 } else { 10.0 }) as u8));
               if on { ui.painter().rect_filled(Rect::from_min_size(r.min, vec2(2.0, r.height())), CornerRadius::same(1), ACCENT); }
               ui.painter().text(pos2(r.left() + 14.0, r.center().y), Align2::LEFT_CENTER, format!("{:02}", i + 1), FontId::monospace(11.0), if on { Color32::from_rgb(232, 195, 138) } else { DIM });
               ui.painter().text(pos2(r.left() + 42.0, r.center().y), Align2::LEFT_CENTER, *s, FontId::proportional(13.5), if on || resp.hovered() { TEXT } else { MUTED });
               if resp.clicked() { jump = Some(i); }
           }
       });
    // ---- giant backdrop word for the section you're reading
    let word = SECTIONS[spy].split(' ').next_back().unwrap_or("").to_uppercase();
    ui.painter().text(pos2(rect.right() - 10.0, rect.top() - 6.0), Align2::RIGHT_TOP, word, display(120.0), Color32::from_white_alpha(6));

    // ---- sections
    let body = Rect::from_min_max(pos2(rect.left() + 270.0, rect.top()), rect.max);
    let tops = app.state::<PlayState>().tops.clone();
    let jump_y = jump.and_then(|i| tops.get(i).copied()).map(|y| (y - 10.0).max(0.0));
    let mut new_tops = vec![0.0; SECTIONS.len()];
    let mut out = None;
    ui.scope_builder(egui::UiBuilder::new().max_rect(body), |ui| {
        let s = smooth_scroll(ui, "explore", jump_y, |ui| {
            ui.set_max_width(ui.available_width().min(1000.0));
            ui.spacing_mut().item_spacing.y = 0.0;
            let origin = ui.min_rect().top();
            ui.add_space(10.0);
            for i in 0..SECTIONS.len() {
                new_tops[i] = ui.cursor().top() - origin;
                let shown = { let st = app.state::<PlayState>(); st.revealed.get(i).copied().flatten() };
                let a = shown.map(|at| ((now - at) as f32 / 0.9).clamp(0.0, 1.0)).unwrap_or(0.0);
                match i {
                    0 => performance(app, ui, a),
                    1 => setup(app, ui),
                    2 => worlds(app, ui),
                    3 => servers(app, ui),
                    _ => trending(app, ui),
                }
                ui.add_space(90.0);
            }
            footer(ui);
        });
        out = Some(s);
    });
    let s = out.unwrap();
    // scroll-spy + reveals + wheel up at the top -> home
    let st = app.state::<PlayState>();
    let probe = s.offset + s.viewport.height() * 0.35;
    st.spy = new_tops.iter().rposition(|t| *t <= probe).unwrap_or(0);
    if st.revealed.len() != SECTIONS.len() { st.revealed = vec![None; SECTIONS.len()]; }
    for (i, t) in new_tops.iter().enumerate() { if st.revealed[i].is_none() && *t < s.offset + s.viewport.height() * 0.9 && active { st.revealed[i] = Some(now); } }
    if st.revealed.iter().flatten().any(|at| now - at < 1.2) { ctx.request_repaint(); }
    st.tops = new_tops;
    if active && s.wheel > 4.0 && s.offset <= 0.5 { home = true; }
    if home { go_to(app, &ctx, 0, None); }
}

// ---------------------------------------------------------------- 01 performance

fn tile(ui: &mut egui::Ui, r: Rect) {
    ui.painter().rect_filled(r, CornerRadius::same(16), GLASS);
    ui.painter().rect_stroke(r, CornerRadius::same(16), Stroke::new(1.0, Color32::from_white_alpha(23)), egui::StrokeKind::Inside);
}
/// Counts a number up from 0 as the section arrives (keeps decimals as written).
fn count(v: f64, a: f32, decimals: bool) -> String { let x = v * ease(a) as f64; if decimals && v.fract() != 0.0 { format!("{x:.1}") } else { format!("{}", x.round() as i64) } }

fn performance(app: &mut App, ui: &mut egui::Ui, a: f32) {
    band_head(ui, "Performance", "Built to kill the stutter.", "Lunar's Overwolf overlay froze your game about 72 times a minute. Orbit measures every input poll the same way, so these numbers compare one to one.");
    let hist = app.settings["history"].as_array().cloned().unwrap_or_default();
    let last = hist.first().cloned();
    let played = last.as_ref().is_some_and(|l| l["playMin"].as_f64().unwrap_or(0.0) > 0.0);
    let f = |k: &str| last.as_ref().and_then(|l| l[k].as_f64()).unwrap_or(0.0);
    let w = ui.available_width();
    let (row, _) = ui.allocate_exact_size(vec2(w, 124.0), Sense::hover());
    let unit = (w - 36.0) / 4.3;
    let widths = [unit * 1.3, unit, unit, unit];
    let mut x = row.left();
    let p = ui.painter().clone();
    for (k, cw) in widths.iter().enumerate() {
        let r = Rect::from_min_size(pos2(x, row.top()), vec2(*cw, row.height()));
        x += cw + 12.0;
        tile(ui, r);
        let (num, label, col, tag): (String, &str, Color32, &str) = match k {
            0 => (if last.is_none() { "--".into() } else if played { count(f("perMin"), a, true) } else { "0".into() }, "input freezes / min on Orbit", if !played { TEXT } else if f("perMin") <= 3.0 { GOOD } else { BAD }, if last.is_some() { "LAST SESSION" } else { "" }),
            1 => (count(72.0, a, false), "on Lunar with Overwolf", BAD, ""),
            2 => (if played { format!("{} ms", count(f("worstMs"), a, false)) } else { "--".into() }, "worst freeze", TEXT, ""),
            _ => (if played { count(f("hitchesPerMin"), a, true) } else { "--".into() }, "frame hitches / min", TEXT, ""),
        };
        let g = p.layout_no_wrap(num, display(44.0), col);
        let np = pos2(r.left() + 22.0, r.top() + 18.0);
        let gw = g.size();
        p.galley(np, g, col);
        if k == 1 { // struck through, like the web's versus card
            let s = ease((a - 0.3) / 0.7);
            let (c, half) = (np + gw / 2.0 + vec2(0.0, 2.0), (gw.x / 2.0 + 8.0) * s);
            let d = vec2(half * 0.988, -half * 0.156);
            p.line_segment([c - d, c + d], Stroke::new(4.0, BAD));
        }
        p.text(pos2(r.left() + 22.0, r.bottom() - 26.0), Align2::LEFT_CENTER, label, FontId::proportional(12.5), DIM);
        if !tag.is_empty() { p.text(pos2(r.right() - 16.0, r.top() + 18.0), Align2::RIGHT_TOP, tag, FontId::proportional(10.5), MUTED); }
    }
    ui.add_space(12.0);
    // the chart: Lunar's bar, then your last sessions (sqrt scale so small ones still read; values printed)
    let runs: Vec<&Value> = hist.iter().filter(|r| r["playMin"].as_f64().unwrap_or(0.0) > 0.0).take(11).collect::<Vec<_>>().into_iter().rev().collect();
    let (r, _) = ui.allocate_exact_size(vec2(w, 250.0), Sense::hover());
    tile(ui, r);
    p.text(pos2(r.left() + 22.0, r.top() + 24.0), Align2::LEFT_CENTER, "FREEZES PER MINUTE, LAST SESSIONS", FontId::proportional(11.5), MUTED);
    let lg = pos2(r.right() - 22.0, r.top() + 24.0);
    p.text(lg, Align2::RIGHT_CENTER, "Orbit", FontId::proportional(12.0), MUTED);
    p.rect_filled(Rect::from_center_size(lg - vec2(44.0, 0.0), vec2(10.0, 10.0)), CornerRadius::same(3), GOOD);
    p.text(lg - vec2(60.0, 0.0), Align2::RIGHT_CENTER, "Lunar", FontId::proportional(12.0), MUTED);
    p.rect_filled(Rect::from_center_size(lg - vec2(102.0, 0.0), vec2(10.0, 10.0)), CornerRadius::same(3), BAD);
    let area = Rect::from_min_max(pos2(r.left() + 22.0, r.top() + 50.0), pos2(r.right() - 22.0, r.bottom() - 46.0));
    let top = runs.iter().map(|r| r["perMin"].as_f64().unwrap_or(0.0)).fold(72.0, f64::max).max(1.0);
    let n = runs.len() + 1;
    let bw = ((area.width() - 10.0 * (n - 1) as f32) / n as f32).min(70.0);
    for k in 0..n {
        let (v, lbl, color, lunar) = if k == 0 { (72.0, "Lunar".to_string(), BAD, true) } else {
            let r = runs[k - 1]; let v = r["perMin"].as_f64().unwrap_or(0.0);
            (v, super::super::stats::day_month(r["at"].as_i64().unwrap_or(0)), if v <= 3.0 { GOOD } else { BAD }, false)
        };
        let grow = ease((a * 1.6) - k as f32 * 0.08);
        let full_h = (area.height() - 22.0) * (((v / top).sqrt() as f32) * 0.92).max(0.06);
        let h = full_h * grow;
        let x0 = area.left() + k as f32 * (bw + 10.0);
        let bar = Rect::from_min_max(pos2(x0, area.bottom() - h), pos2(x0 + bw, area.bottom()));
        if lunar {
            p.rect_filled(bar, CornerRadius { nw: 8, ne: 8, sw: 3, se: 3 }, Color32::from_rgba_unmultiplied(232, 179, 122, 60));
            let clip = p.with_clip_rect(bar);
            let mut sx = bar.left() - bar.height();
            while sx < bar.right() { clip.line_segment([pos2(sx, bar.bottom()), pos2(sx + bar.height(), bar.top())], Stroke::new(4.0, Color32::from_rgba_unmultiplied(232, 179, 122, 70))); sx += 12.0; }
        } else { p.rect_filled(bar, CornerRadius { nw: 8, ne: 8, sw: 3, se: 3 }, color); }
        p.text(pos2(bar.center().x, bar.top() - 9.0), Align2::CENTER_CENTER, if v.fract() == 0.0 { format!("{}", v as i64) } else { format!("{v}") }, display(13.0), TEXT.gamma_multiply(grow));
        p.text(pos2(bar.center().x, area.bottom() + 12.0), Align2::CENTER_CENTER, lbl, FontId::proportional(10.5), DIM);
    }
    let avg = if runs.is_empty() { None } else { Some(runs.iter().map(|r| r["perMin"].as_f64().unwrap_or(0.0)).sum::<f64>() / runs.len() as f64) };
    let note = match avg {
        None => "Lunar with Overwolf measured 72/min on this PC. Play a session to compare.".to_string(),
        Some(a) if a < 0.05 => "No freezes at all on Orbit.".into(),
        Some(a) => format!("{}x fewer freezes than Lunar (avg {a:.1}/min){}", (72.0 / a).round(), if last.as_ref().is_some_and(|l| l["overwolf"] == true) { ". Overwolf was injected into your last session." } else { "" }),
    };
    p.text(pos2(r.left() + 22.0, r.bottom() - 16.0), Align2::LEFT_CENTER, note, FontId::proportional(12.5), MUTED);
}

// ---------------------------------------------------------------- 02 setup

fn setup(app: &mut App, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let pc = super::super::stats::pc::report(&ctx);
    let para = match &pc {
        Some(r) => format!("{}, {}, and the RAM that's actually free. Change it here or let Auto-Optimize decide.", super::super::stats::pc::short_cpu(&r.cpu), if r.gpu.is_empty() { "your GPU" } else { &r.gpu }),
        None => "Your CPU, GPU and the RAM that's actually free. Change it here or let Auto-Optimize decide.".into(),
    };
    band_head(ui, "Your setup", "Tuned for this PC.", &para);
    let (free, total) = (app.mem.0 as f64, app.mem.1 as f64);
    let max = (total - 4096.0).clamp(4096.0, 10240.0);
    let saved = app.settings["ramMb"].as_f64().unwrap_or(4096.0);
    let winter = app.winter;
    let mut commit: Option<i64> = None;
    let mut tune = false;
    ui.columns(2, |c| {
        let drag = app.state::<PlayState>().ram_drag;
        let val = drag.map(|d| d as f64).unwrap_or(saved);
        glass(&mut c[0], winter, |ui| {
            ui.spacing_mut().item_spacing.y = 10.0;
            ui.horizontal(|ui| { label_small(ui, "MEMORY"); ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.label(RichText::new(gb(val)).size(13.0).color(TEXT))); });
            // slider
            let (r, resp) = ui.allocate_exact_size(vec2(ui.available_width(), 22.0), Sense::click_and_drag());
            let u = ((val - 2048.0) / (max - 2048.0)).clamp(0.0, 1.0) as f32;
            let track = Rect::from_center_size(r.center(), vec2(r.width() - 16.0, 4.0));
            ui.painter().rect_filled(track, CornerRadius::same(2), Color32::from_white_alpha(24));
            ui.painter().rect_filled(Rect::from_min_size(track.min, vec2(track.width() * u, 4.0)), CornerRadius::same(2), ACCENT);
            ui.painter().circle_filled(pos2(track.left() + track.width() * u, r.center().y), if resp.hovered() || resp.dragged() { 9.0 } else { 8.0 }, ACCENT);
            if let Some(pp) = resp.interact_pointer_pos() {
                let nu = ((pp.x - track.left()) / track.width()).clamp(0.0, 1.0) as f64;
                let v = ((2048.0 + nu * (max - 2048.0)) / 256.0).round() as i64 * 256;
                app.state::<PlayState>().ram_drag = Some(v);
            }
            if resp.drag_stopped() || resp.clicked() { commit = app.state::<PlayState>().ram_drag.take(); }
            let left = total - val;
            ui.label(RichText::new(if left < 7000.0 { format!("Only {} left for Windows, Discord and the rest: expect paging hitches.", gb(left)) } else { format!("{} stays free for Windows and your other apps.", gb(left)) }).size(12.0).color(DIM));
            let over = val > free;
            ui.label(RichText::new(format!("Free right now: {} of {}{}", gb(free), gb(total), if over { " - close some apps, or lower Memory" } else { "" })).size(12.0).color(if over { BAD } else { DIM }));
        });
        glass(&mut c[1], winter, |ui| {
            ui.spacing_mut().item_spacing.y = 10.0;
            label_small(ui, "TUNING");
            let s = &app.settings;
            let a = &s["autoAnswers"];
            let preset = s["fpsPreset"].as_str().unwrap_or("");
            let headline = if preset == "auto" && a.is_object() { format!("Auto-Optimized for {}", if a["priority"] == "fps" { "ultra FPS" } else { a["priority"].as_str().unwrap_or("") }) }
                else if preset == "lowend" { "Weak PC".into() }
                else if !preset.is_empty() { let mut c = preset.chars(); format!("{}{} preset", c.next().unwrap().to_uppercase(), c.as_str()) } else { "Not optimized yet".into() };
            ui.label(RichText::new(headline).size(14.0).strong().color(TEXT));
            let line = format!("{} · {} RAM · {} · {} CPU priority{}", if s["renderer"] == "vulkan" { "Vulkan" } else { "OpenGL" }, gb(s["ramMb"].as_f64().unwrap_or(4096.0)), if s["gc"] == "zgc" { "ZGC" } else { "G1" },
                if s["highPriority"] != false { "High" } else { "Normal" }, if a.is_object() { format!(" · {}/{} chunks", a["renderDistance"], a["simulationDistance"]) } else { String::new() });
            ui.add(egui::Label::new(RichText::new(line).size(12.5).color(MUTED)).wrap());
            if small_button(ui, "Auto-Optimize", true, true).clicked() { tune = true; }
        });
    });
    if let Some(v) = commit { app.settings["ramMb"] = json!(v); app.persist(); }
    if tune { app.go(Page::Tune, &ctx); }
}

// ---------------------------------------------------------------- 03 menu backgrounds

fn apply_bg_results(app: &mut App, _ctx: &egui::Context) {
    let done: Vec<_> = app.state::<PlayState>().bg_done.lock().unwrap().drain(..).collect();
    for (id, show, r) in done {
        match r {
            Ok(()) => {
                let mut sel: Vec<String> = app.settings["menuBackgrounds"].as_array().map(|a| a.iter().filter_map(|v| v.as_str().map(str::to_string)).collect()).unwrap_or_default();
                if !sel.contains(&id) { sel.push(id.clone()); }
                app.settings["menuBackgrounds"] = json!(sel);
                let cur = app.settings["bgCurrent"].as_str().unwrap_or("").to_string();
                if show || cur.is_empty() || !panoramas::installed(&app.paths, &cur) { app.settings["bgCurrent"] = json!(id); }
                app.persist();
                if show { app.toast(format!("{} is now your menu background.", panoramas::world(&id).map(|w| w.name).unwrap_or(""))); }
            }
            Err(e) => app.toast(e),
        }
    }
}

fn bg_get(app: &mut App, ctx: &egui::Context, id: &str, show: bool) {
    let paths = app.paths.clone();
    let st = app.state::<PlayState>();
    if !st.bg_busy.lock().unwrap().insert(id.to_string()) { return; }
    let (busy, done, ctx, id) = (st.bg_busy.clone(), st.bg_done.clone(), ctx.clone(), id.to_string());
    std::thread::spawn(move || {
        let r = panoramas::download(&paths, &id);
        busy.lock().unwrap().remove(&id);
        done.lock().unwrap().push((id, show, r));
        ctx.request_repaint();
    });
}

fn worlds(app: &mut App, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    band_head(ui, "Menu backgrounds", "Pick your worlds.", "Shader-rendered panoramas for the title screen and multiplayer menus, like Lunar's. Add a few and Minecraft shows a different one every launch. This launcher's world switches to match.");
    let mut shuffle = app.settings["bgShuffle"] != false;
    ui.horizontal(|ui| {
        if switch(ui, &mut shuffle) { app.settings["bgShuffle"] = json!(shuffle); app.persist(); }
        ui.vertical(|ui| {
            ui.spacing_mut().item_spacing.y = 1.0;
            ui.label(RichText::new("Shuffle every launch").color(TEXT));
            ui.label(RichText::new("Off: always show the one marked \"Now showing\".").size(12.0).color(DIM));
        });
    });
    ui.add_space(16.0);
    let sel: Vec<String> = app.settings["menuBackgrounds"].as_array().map(|a| a.iter().filter_map(|v| v.as_str().map(str::to_string)).collect()).unwrap_or_default();
    let cur = app.settings["bgCurrent"].as_str().unwrap_or("").to_string();
    let busy = app.state::<PlayState>().bg_busy.lock().unwrap().clone();
    let data = app.paths.data.clone();
    let w = ui.available_width();
    let cols = (((w + 12.0) / 262.0).floor() as usize).max(1);
    let cw = (w - 12.0 * (cols - 1) as f32) / cols as f32;
    let ch = cw * 9.0 / 16.0 + 104.0;
    let mut act: Option<(&'static str, &'static str)> = None; // (id, action)
    for chunk in panoramas::CATALOG.chunks(cols) {
        let (row, _) = ui.allocate_exact_size(vec2(w, ch), Sense::hover());
        for (k, wd) in chunk.iter().enumerate() {
            let r = Rect::from_min_size(pos2(row.left() + k as f32 * (cw + 12.0), row.top()), vec2(cw, ch));
            let (selected, current, have, b) = (sel.iter().any(|s| s == wd.id), cur == wd.id, panoramas::installed(&app.paths, wd.id), busy.contains(wd.id));
            let hov = ui.rect_contains_pointer(r);
            let h = ctx.animate_bool_with_time(ui.scope_id().with(("world", wd.id)), hov, 0.2);
            let p = ui.painter().clone();
            p.rect_filled(r, CornerRadius::same(16), GLASS);
            let img = Rect::from_min_size(r.min, vec2(cw, cw * 9.0 / 16.0));
            p.rect_filled(img, CornerRadius { nw: 16, ne: 16, sw: 0, se: 0 }, Color32::from_rgb(11, 13, 16));
            if let Some(t) = app.state::<super::super::games::img::Images>().get(&ctx, &data, &wd.preview_url(), 640) {
                egui::Image::new((t.id(), img.size())).uv(super::super::games::cover_uv(t.resolution_vec2(), img.size(), 1.0 + 0.06 * h)).corner_radius(CornerRadius { nw: 16, ne: 16, sw: 0, se: 0 }).paint_at(ui, img);
            }
            let edge = if current { 130 } else if selected { 64 } else { 23 };
            p.rect_stroke(r, CornerRadius::same(16), Stroke::new(1.0, Color32::from_white_alpha(edge)), egui::StrokeKind::Inside);
            if current {
                let b = Rect::from_min_size(img.min + vec2(10.0, 10.0), vec2(104.0, 22.0));
                p.rect_filled(b, CornerRadius::same(7), FILL);
                p.text(b.center(), Align2::CENTER_CENTER, "NOW SHOWING", FontId::proportional(10.5), ON_ACCENT);
            } else if selected {
                let c = pos2(img.right() - 21.0, img.top() + 21.0);
                p.circle_filled(c, 11.0, FILL);
                p.add(egui::Shape::line(vec![c + vec2(-5.0, 0.0), c + vec2(-1.5, 3.5), c + vec2(5.0, -3.5)], Stroke::new(1.8, ON_ACCENT)));
            }
            p.text(pos2(r.left() + 13.0, img.bottom() + 18.0), Align2::LEFT_CENTER, wd.name, FontId::proportional(15.0), TEXT);
            p.text(pos2(r.left() + 13.0, img.bottom() + 37.0), Align2::LEFT_CENTER, format!("{} · {}", wd.source, if have { "downloaded".into() } else { format!("{} MB", wd.mb) }), FontId::proportional(11.5), DIM);
            let br = Rect::from_min_max(pos2(r.left() + 13.0, img.bottom() + 54.0), pos2(r.right() - 13.0, r.bottom() - 12.0));
            ui.scope_builder(egui::UiBuilder::new().max_rect(br).layout(Layout::left_to_right(Align::Center)), |ui| {
                ui.spacing_mut().item_spacing.x = 6.0;
                let label = if b { "Downloading..." } else if selected { "Remove" } else { "Add" };
                if small_button(ui, label, !selected, !b).clicked() { act = Some((wd.id, if selected { "remove" } else { "add" })); }
                if !current && small_button(ui, "Show now", false, !b).clicked() { act = Some((wd.id, "show")); }
            });
        }
        ui.add_space(12.0);
    }
    match act {
        Some((id, "add")) => { if panoramas::installed(&app.paths, id) { app.state::<PlayState>().bg_done.lock().unwrap().push((id.into(), false, Ok(()))); } else { bg_get(app, &ctx, id, false); } }
        Some((id, "show")) => { if panoramas::installed(&app.paths, id) { app.state::<PlayState>().bg_done.lock().unwrap().push((id.into(), true, Ok(()))); } else { bg_get(app, &ctx, id, true); } }
        Some((id, _)) => {
            let rest: Vec<String> = sel.into_iter().filter(|s| s != id).collect();
            if cur == id { app.settings["bgCurrent"] = json!(rest.first().cloned().unwrap_or_default()); }
            app.settings["menuBackgrounds"] = json!(rest);
            app.persist();
        }
        None => {}
    }
}

// ---------------------------------------------------------------- 04 servers

fn servers(app: &mut App, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    band_head(ui, "Your servers", "Jump straight in.", "Straight from your multiplayer list. Join drops you right into the server.");
    if app.servers.is_empty() { ui.label(RichText::new("Your multiplayer list is empty.").color(MUTED)); return; }
    let pings = app.state::<PlayState>().pings.lock().unwrap().clone();
    let w = ui.available_width();
    let cols = (((w + 10.0) / 280.0).floor() as usize).max(1);
    let cw = (w - 10.0 * (cols - 1) as f32) / cols as f32;
    let busy = app.busy();
    let mut join: Option<String> = None;
    let list = app.servers.clone();
    for chunk in list.chunks(cols) {
        let (row, _) = ui.allocate_exact_size(vec2(w, 72.0), Sense::hover());
        for (k, s) in chunk.iter().enumerate() {
            let r = Rect::from_min_size(pos2(row.left() + k as f32 * (cw + 10.0), row.top()), vec2(cw, 72.0));
            let h = ctx.animate_bool_with_time(ui.scope_id().with(("srv", &s.ip)), ui.rect_contains_pointer(r), 0.15);
            let p = ui.painter().clone();
            p.rect_filled(r, CornerRadius::same(16), GLASS.lerp_to_gamma(GLASS_HI, h));
            p.rect_stroke(r, CornerRadius::same(16), Stroke::new(1.0, Color32::from_white_alpha((23.0 + 28.0 * h) as u8)), egui::StrokeKind::Inside);
            let ic = Rect::from_min_size(pos2(r.left() + 14.0, r.center().y - 22.0), vec2(44.0, 44.0));
            match &s.icon {
                Some(b) => { egui::Image::from_bytes(format!("bytes://srv/{}.png", s.ip), b.clone()).corner_radius(CornerRadius::same(8)).texture_options(egui::TextureOptions::NEAREST).paint_at(ui, ic); }
                None => { p.rect_filled(ic, CornerRadius::same(8), Color32::from_white_alpha(18)); p.text(ic.center(), Align2::CENTER_CENTER, s.name.chars().next().unwrap_or('?').to_uppercase().to_string(), display(16.0), DIM); }
            }
            let tx = ic.right() + 12.0;
            let tw = r.right() - 84.0 - tx;
            let clip = p.with_clip_rect(Rect::from_min_size(pos2(tx, r.top()), vec2(tw, r.height())));
            clip.text(pos2(tx, r.center().y - 9.0), Align2::LEFT_CENTER, &s.name, FontId::proportional(14.0), TEXT);
            let (status, ms) = match pings.get(&s.ip) { Some((Some(n), ms)) => (format!("{} playing", format_count(*n)), *ms), Some((None, Some(ms))) => (format!("{ms} ms"), Some(*ms)), Some(_) => ("Offline".into(), None), None => ("checking...".into(), None) };
            clip.text(pos2(tx, r.center().y + 10.0), Align2::LEFT_CENTER, status, FontId::proportional(12.0), DIM);
            signal(&p, pos2(tx + tw - 16.0, r.center().y + 15.0), ms);
            let br = Rect::from_min_size(pos2(r.right() - 72.0, r.center().y - 15.0), vec2(58.0, 30.0));
            ui.scope_builder(egui::UiBuilder::new().max_rect(br), |ui| if small_button(ui, "Join", true, !busy).clicked() { join = Some(s.ip.clone()); });
        }
        ui.add_space(10.0);
    }
    if let Some(ip) = join { app.server = ip; super::prelaunch::press(app, &ctx); }
}

// ---------------------------------------------------------------- 05 modrinth

fn trending(app: &mut App, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let game = app.settings["gameVersion"].as_str().unwrap_or("1.21.11").to_string();
    band_head(ui, "Popular on Modrinth", "Level up your client.", &format!("The most downloaded Fabric {game} mods you don't have yet. One click installs them with their dependencies."));
    let trend = app.state::<PlayState>().trend.lock().unwrap().clone();
    let list = match trend {
        None => { ui.horizontal(|ui| { ui.spinner(); ui.label(RichText::new("Asking Modrinth...").color(MUTED)); }); return; }
        Some(Err(e)) => { ui.label(RichText::new(format!("Modrinth is unreachable right now ({e}).")).color(MUTED)); return; }
        Some(Ok(l)) => l,
    };
    if list.is_empty() { ui.label(RichText::new("You already have every popular mod.").color(MUTED)); return; }
    let (busy, done) = { let st = app.state::<PlayState>(); (st.mr_busy.lock().unwrap().clone(), st.mr_done.lock().unwrap().clone()) };
    let data = app.paths.data.clone();
    let locked = app.busy();
    let w = ui.available_width();
    let cols = (((w + 10.0) / 340.0).floor() as usize).max(1);
    let cw = (w - 10.0 * (cols - 1) as f32) / cols as f32;
    let mut install: Option<String> = None;
    for chunk in list.chunks(cols) {
        let (row, _) = ui.allocate_exact_size(vec2(w, 150.0), Sense::hover());
        for (k, m) in chunk.iter().enumerate() {
            let r = Rect::from_min_size(pos2(row.left() + k as f32 * (cw + 10.0), row.top()), vec2(cw, 150.0));
            let h = ctx.animate_bool_with_time(ui.scope_id().with(("mr", &m.id)), ui.rect_contains_pointer(r), 0.15);
            let p = ui.painter().clone();
            p.rect_filled(r, CornerRadius::same(16), GLASS.lerp_to_gamma(GLASS_HI, h));
            p.rect_stroke(r, CornerRadius::same(16), Stroke::new(1.0, Color32::from_white_alpha((23.0 + 28.0 * h) as u8)), egui::StrokeKind::Inside);
            let ic = Rect::from_min_size(r.min + vec2(14.0, 14.0), vec2(56.0, 56.0));
            p.rect_filled(ic, CornerRadius::same(12), Color32::from_white_alpha(18));
            match app.state::<super::super::games::img::Images>().get(&ctx, &data, &m.icon, 128) {
                Some(t) => egui::Image::new((t.id(), ic.size())).corner_radius(CornerRadius::same(12)).paint_at(ui, ic),
                None => { p.text(ic.center(), Align2::CENTER_CENTER, m.title.chars().next().unwrap_or('?').to_string(), display(22.0), DIM); }
            }
            p.text(pos2(ic.right() + 14.0, ic.top() + 16.0), Align2::LEFT_CENTER, &m.title, FontId::proportional(16.0), TEXT);
            p.text(pos2(ic.right() + 14.0, ic.top() + 38.0), Align2::LEFT_CENTER, format!("by {}", m.author), FontId::proportional(12.0), DIM);
            let mut job = egui::text::LayoutJob::simple(m.desc.clone(), FontId::proportional(12.5), MUTED, cw - 28.0);
            job.wrap.max_rows = 2;
            let desc = ui.fonts_mut(|f| f.layout_job(job));
            let dc = p.with_clip_rect(Rect::from_min_size(pos2(r.left() + 14.0, ic.bottom() + 8.0), vec2(cw - 28.0, 36.0)));
            dc.galley(pos2(r.left() + 14.0, ic.bottom() + 8.0), desc, MUTED);
            let fy = r.bottom() - 24.0;
            let stats = format!("{} downloads · {}", fmt_num(m.downloads), m.categories.join(", "));
            p.with_clip_rect(Rect::from_min_max(pos2(r.left() + 14.0, fy - 10.0), pos2(r.right() - 110.0, fy + 10.0))).text(pos2(r.left() + 14.0, fy), Align2::LEFT_CENTER, stats, FontId::proportional(12.0), DIM);
            let br = Rect::from_min_max(pos2(r.right() - 104.0, fy - 15.0), pos2(r.right() - 14.0, fy + 15.0));
            ui.scope_builder(egui::UiBuilder::new().max_rect(br).layout(Layout::right_to_left(Align::Center)), |ui| {
                if done.contains(&m.id) { ui.label(RichText::new("Installed").size(12.0).strong().color(GOOD)); }
                else if small_button(ui, if busy.contains(&m.id) { "Installing" } else { "Install" }, true, !busy.contains(&m.id) && !locked).clicked() { install = Some(m.id.clone()); }
            });
        }
        ui.add_space(10.0);
    }
    if let Some(id) = install {
        let paths = app.paths.clone();
        let st = app.state::<PlayState>();
        st.mr_busy.lock().unwrap().insert(id.clone());
        let (busy, done, ctx2, sh) = (st.mr_busy.clone(), st.mr_done.clone(), ctx.clone(), app.shared.clone());
        std::thread::spawn(move || {
            let r = modrinth::install(&paths, &id, &game);
            busy.lock().unwrap().remove(&id);
            match r { Ok(()) => { done.lock().unwrap().insert(id); } Err(e) => { sh.lock().unwrap().toast = Some((e, std::time::Instant::now())); } }
            ctx2.request_repaint();
        });
    }
}

fn footer(ui: &mut egui::Ui) {
    let w = ui.available_width();
    let (r, _) = ui.allocate_exact_size(vec2(w, 200.0), Sense::hover());
    ui.painter().text(pos2(r.center().x, r.center().y - 10.0), Align2::CENTER_CENTER, "ORBIT", display(170.0), Color32::from_white_alpha(14));
    ui.painter().text(pos2(r.center().x, r.bottom() - 14.0), Align2::CENTER_CENTER, "ORBIT 2.0  ·  Fabric 1.21.11  ·  No Overwolf. Ever.", FontId::proportional(12.0), DIM);
    ui.add_space(30.0);
}
