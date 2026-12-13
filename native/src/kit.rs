// Shared look: colours, glass cards, switches, snow, headings. Every page draws with these so they match web Orbit.
#![allow(dead_code)]
use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontFamily, FontId, Layout, Margin, Pos2, Rect, RichText, Sense, Stroke, pos2, vec2};

pub const TEXT: Color32 = Color32::from_rgb(236, 239, 244);
pub const MUTED: Color32 = Color32::from_rgb(150, 156, 170);
pub const DIM: Color32 = Color32::from_rgb(105, 111, 124);
pub const ACCENT: Color32 = Color32::from_rgb(242, 244, 248);
pub const GOOD: Color32 = Color32::from_rgb(140, 220, 180);
pub const WARN: Color32 = Color32::from_rgb(240, 205, 140);
pub const GLASS: Color32 = Color32::from_rgba_premultiplied(9, 11, 15, 214);
pub const GLASS_HI: Color32 = Color32::from_rgba_premultiplied(30, 33, 40, 230);
pub const EDGE: Color32 = Color32::from_rgba_premultiplied(26, 26, 26, 26);
pub fn display(size: f32) -> FontId { FontId::new(size, FontFamily::Name("display".into())) }

pub fn hash(i: u32) -> f32 { let mut x = i.wrapping_mul(0x9E3779B1) ^ 0x85EBCA6B; x ^= x >> 15; x = x.wrapping_mul(0x2C1B3C6D); x ^= x >> 12; (x & 0xFFFF) as f32 / 65535.0 }

pub fn grad(p: &egui::Painter, r: Rect, a: Color32, b: Color32, vertical: bool) {
    let mut m = egui::Mesh::default();
    let (c1, c2) = if vertical { (a, b) } else { (a, a) };
    m.colored_vertex(r.left_top(), c1);
    m.colored_vertex(r.right_top(), if vertical { a } else { b });
    m.colored_vertex(r.left_bottom(), c2);
    m.colored_vertex(r.right_bottom(), b);
    m.add_triangle(0, 1, 2);
    m.add_triangle(1, 3, 2);
    p.add(m);
}

/// Pill switch; true when flipped.
pub fn switch(ui: &mut egui::Ui, on: &mut bool) -> bool {
    let (rect, resp) = ui.allocate_exact_size(vec2(36.0, 20.0), Sense::click());
    if resp.clicked() { *on = !*on; }
    let t = ui.ctx().animate_bool_with_time(resp.id, *on, 0.12);
    let p = ui.painter();
    p.rect_filled(rect, CornerRadius::same(10), Color32::from_rgb(44, 48, 57).lerp_to_gamma(ACCENT, t));
    let x = egui::lerp(rect.left() + 10.0..=rect.right() - 10.0, t);
    p.circle_filled(pos2(x, rect.center().y), 7.0, Color32::from_rgb(140, 146, 160).lerp_to_gamma(Color32::from_rgb(12, 13, 16), t));
    resp.clicked()
}

/// Snow sitting on a card's top edge (winter only): a soft drift with a wavy top.
pub fn snow_cap(p: &egui::Painter, r: Rect) {
    let (l, rr, y) = (r.left() + 7.0, r.right() - 7.0, r.top());
    let seed = r.left() * 0.37 + r.top() * 0.11;
    let n = ((rr - l) / 4.0) as i32;
    let mut top: Vec<Pos2> = (0..=n).map(|k| {
        let x = l + (rr - l) * k as f32 / n as f32;
        let u = k as f32 / n as f32;
        let edge = (u * std::f32::consts::PI).sin().powf(0.35); // thins out at the corners
        let h = (1.6 + 1.3 * (x * 0.045 + seed).sin() + 0.8 * (x * 0.13 + seed * 2.0).sin()) * edge;
        pos2(x, y - h)
    }).collect();
    let col = Color32::from_rgba_unmultiplied(238, 243, 250, 240);
    let mut poly = top.clone();
    poly.push(pos2(rr, y + 2.0));
    poly.push(pos2(l, y + 2.0));
    // fan-triangulate from the bottom centre (the drift is a gentle, nearly convex shape)
    let mut m = egui::Mesh::default();
    m.colored_vertex(pos2((l + rr) / 2.0, y + 2.0), col);
    for q in &poly { m.colored_vertex(*q, col); }
    let k = poly.len() as u32;
    for i in 1..k { m.add_triangle(0, i, i + 1); }
    m.add_triangle(0, k, 1);
    p.add(m);
    top.iter_mut().for_each(|q| q.y += 0.5);
    p.add(egui::Shape::line(top, Stroke::new(1.0, Color32::from_white_alpha(255))));
}

/// A frosted card; returns the inner response.
pub fn glass<R>(ui: &mut egui::Ui, winter: bool, add: impl FnOnce(&mut egui::Ui) -> R) -> R {
    let r = egui::Frame::new().fill(GLASS).stroke(Stroke::new(1.0, Color32::from_white_alpha(16))).corner_radius(CornerRadius::same(R)).inner_margin(Margin::same(16))
        .show(ui, |ui| { ui.set_width(ui.available_width()); add(ui) });
    if winter { snow_cap(ui.painter(), r.response.rect); }
    r.inner
}

pub fn label_small(ui: &mut egui::Ui, t: &str) { ui.label(RichText::new(t).size(11.0).color(MUTED).strong()); }

pub fn center_col(r: Rect, max_w: f32) -> Rect {
    let w = r.width().min(max_w);
    Rect::from_min_size(pos2(r.center().x - w / 2.0, r.top()), vec2(w, r.height()))
}

pub fn format_count(n: i64) -> String { if n >= 1000 { format!("{},{:03}", n / 1000, n % 1000) } else { n.to_string() } }

pub fn row(ui: &mut egui::Ui, title: &str, hint: &str, add: impl FnOnce(&mut egui::Ui)) {
    ui.horizontal(|ui| {
        ui.vertical(|ui| {
            ui.spacing_mut().item_spacing.y = 1.0;
            ui.label(RichText::new(title).color(TEXT));
            if !hint.is_empty() { ui.label(RichText::new(hint).small().color(MUTED)); }
        });
        ui.with_layout(Layout::right_to_left(Align::Center), add);
    });
}


// ---------------------------------------------------------------- nav

/// A top-bar tab; true when clicked.
pub fn nav_tab(ui: &mut egui::Ui, label: &str, sel: bool) -> bool {
    let galley = ui.painter().layout_no_wrap(label.into(), FontId::proportional(14.0), TEXT);
    let (rect, resp) = ui.allocate_exact_size(galley.size() + vec2(24.0, 16.0), Sense::click());
    let h = ui.ctx().animate_bool_with_time(resp.id, sel || resp.hovered(), 0.12);
    ui.painter().rect_filled(rect, CornerRadius::same(10), Color32::from_white_alpha((h * if sel { 20.0 } else { 10.0 }) as u8));
    ui.painter().galley(rect.center() - galley.size() / 2.0, galley, if sel { TEXT } else { MUTED });
    if sel { candy_underline(ui.painter(), Rect::from_center_size(pos2(rect.center().x, rect.bottom() + 3.0), vec2(rect.width() - 22.0, 2.0))); }
    resp.clicked()
}

/// "More" with a drawn chevron (the glow build has no symbol fonts).
pub fn nav_more(ui: &mut egui::Ui, sel: bool) -> bool {
    let galley = ui.painter().layout_no_wrap("More".into(), FontId::proportional(14.0), TEXT);
    let (rect, resp) = ui.allocate_exact_size(galley.size() + vec2(38.0, 16.0), Sense::click());
    let h = ui.ctx().animate_bool_with_time(resp.id, sel || resp.hovered(), 0.12);
    ui.painter().rect_filled(rect, CornerRadius::same(10), Color32::from_white_alpha((h * if sel { 20.0 } else { 10.0 }) as u8));
    let at = pos2(rect.left() + 12.0, rect.center().y - galley.size().y / 2.0);
    let w = galley.size().x;
    ui.painter().galley(at, galley, if sel { TEXT } else { MUTED });
    chevron(ui.painter(), pos2(at.x + w + 9.0, rect.center().y), 3.5, if sel { TEXT } else { MUTED });
    resp.clicked()
}

pub fn chevron(p: &egui::Painter, c: Pos2, s: f32, col: Color32) {
    p.add(egui::Shape::line(vec![c + vec2(-s, -s * 0.5), c + vec2(0.0, s * 0.5), c + vec2(s, -s * 0.5)], Stroke::new(1.4, col)));
}

/// The striped (candy-cane in winter, soft white otherwise) underline web Orbit puts under the active tab.
pub fn candy_underline(p: &egui::Painter, r: Rect) {
    p.rect_filled(r, CornerRadius::same(1), ACCENT);
    let clip = p.with_clip_rect(r);
    let mut x = r.left() - 4.0;
    while x < r.right() {
        clip.add(egui::Shape::convex_polygon(vec![pos2(x, r.bottom()), pos2(x + 3.0, r.bottom()), pos2(x + 5.0, r.top()), pos2(x + 2.0, r.top())], Color32::from_rgb(232, 170, 190), Stroke::NONE));
        x += 7.0;
    }
}

// ---------------------------------------------------------------- headings

/// Small spaced capitals above a heading ("SKINS · STRAIGHT ONTO YOUR ACCOUNT").
pub fn eyebrow(ui: &mut egui::Ui, t: &str) {
    let spaced: String = t.to_uppercase().chars().flat_map(|c| [c, '\u{200A}']).collect();
    ui.label(RichText::new(spaced).size(11.5).color(MUTED).strong());
}

/// Big display heading; `accent` (a word inside `title`) gets the icy gradient look.
pub fn hero(ui: &mut egui::Ui, title: &str, accent: Option<&str>, size: f32) {
    let mut job = egui::text::LayoutJob::default();
    let font = display(size);
    match accent.and_then(|a| title.find(a).map(|i| (i, a.len()))) {
        Some((i, n)) => {
            job.append(&title[..i], 0.0, egui::TextFormat::simple(font.clone(), TEXT));
            job.append(&title[i..i + n], 0.0, egui::TextFormat::simple(font.clone(), Color32::from_rgb(150, 205, 210)));
            job.append(&title[i + n..], 0.0, egui::TextFormat::simple(font, TEXT));
        }
        None => job.append(title, 0.0, egui::TextFormat::simple(font, TEXT)),
    }
    ui.label(job);
}

/// Page title row: heading + muted subtitle on the left; `right` fills the right side.
pub fn page_head(ui: &mut egui::Ui, title: &str, sub: &str, right: impl FnOnce(&mut egui::Ui)) {
    ui.horizontal(|ui| {
        ui.vertical(|ui| {
            ui.spacing_mut().item_spacing.y = 2.0;
            rise_title(ui, title, display(H2), TEXT);
            if !sub.is_empty() { ui.label(RichText::new(sub).color(MUTED)); }
        });
        ui.with_layout(Layout::right_to_left(Align::Center), right);
    });
    ui.add_space(8.0);
}

// ---------------------------------------------------------------- buttons

/// The primary action: soft white with diagonal stripes (web Orbit's "Start boosting" / "Copy skin").
pub fn candy_button(ui: &mut egui::Ui, label: &str, size: egui::Vec2) -> egui::Response {
    let (rect, resp) = ui.allocate_exact_size(size, Sense::click());
    let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered(), 0.12);
    let p = ui.painter();
    if h > 0.0 { p.rect_filled(rect.expand(3.0 * h), CornerRadius::same(12), Color32::from_white_alpha((20.0 * h) as u8)); }
    p.rect_filled(rect, CornerRadius::same(10), Color32::from_rgb(238, 240, 244));
    let clip = p.with_clip_rect(rect.shrink(1.0));
    let mut x = rect.left() - rect.height();
    while x < rect.right() {
        clip.add(egui::Shape::convex_polygon(vec![pos2(x, rect.bottom()), pos2(x + 7.0, rect.bottom()), pos2(x + 7.0 + rect.height() * 0.6, rect.top()), pos2(x + rect.height() * 0.6, rect.top())], Color32::from_rgba_unmultiplied(228, 168, 186, 70), Stroke::NONE));
        x += 16.0;
    }
    p.rect_stroke(rect, CornerRadius::same(10), Stroke::new(1.0, Color32::from_rgba_unmultiplied(230, 160, 180, 120)), egui::StrokeKind::Inside);
    p.text(rect.center(), Align2::CENTER_CENTER, label, FontId::proportional(14.5), Color32::from_rgb(16, 17, 21));
    resp
}

/// A quiet bordered button (secondary actions: "Open folder", "Upload PNG").
pub fn ghost_button(ui: &mut egui::Ui, label: &str) -> egui::Response {
    ui.add(egui::Button::new(RichText::new(label).color(TEXT)).fill(Color32::from_white_alpha(8)).stroke(Stroke::new(1.0, Color32::from_white_alpha(28))).corner_radius(CornerRadius::same(10)).min_size(vec2(0.0, 34.0)))
}

/// Segmented control (Dashboard | Boost | ...); returns the new index when changed.
pub fn segmented(ui: &mut egui::Ui, items: &[&str], sel: &mut usize) -> bool {
    let mut changed = false;
    egui::Frame::new().fill(Color32::from_white_alpha(6)).stroke(Stroke::new(1.0, Color32::from_white_alpha(18))).corner_radius(CornerRadius::same(12)).inner_margin(Margin::same(4)).show(ui, |ui| {
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing.x = 4.0;
            for (i, it) in items.iter().enumerate() {
                let on = *sel == i;
                let g = ui.painter().layout_no_wrap(it.to_string(), FontId::proportional(13.5), TEXT);
                let (r, resp) = ui.allocate_exact_size(g.size() + vec2(28.0, 14.0), Sense::click());
                if on { ui.painter().rect_filled(r, CornerRadius::same(9), Color32::from_white_alpha(26)); candy_underline(ui.painter(), Rect::from_center_size(pos2(r.center().x, r.bottom() - 1.0), vec2(r.width() - 18.0, 2.0))); }
                else if resp.hovered() { ui.painter().rect_filled(r, CornerRadius::same(9), Color32::from_white_alpha(10)); }
                ui.painter().galley(r.center() - g.size() / 2.0, g, if on { TEXT } else { MUTED });
                if resp.clicked() && !on { *sel = i; changed = true; }
            }
        });
    });
    changed
}

/// A stat tile: small caps label, big number (+ unit), muted note.
pub fn stat_tile(ui: &mut egui::Ui, winter: bool, label: &str, value: &str, unit: &str, note: &str, value_color: Color32) {
    glass(ui, winter, |ui| {
        ui.spacing_mut().item_spacing.y = 2.0;
        label_small(ui, label);
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing.x = 4.0;
            ui.label(RichText::new(value).font(display(26.0)).color(value_color));
            if !unit.is_empty() { ui.label(RichText::new(unit).small().color(MUTED)); }
        });
        if !note.is_empty() { ui.label(RichText::new(note).small().color(MUTED)); }
    });
}

/// A status pill with a coloured dot ("● Internet connected").
pub fn status_pill(ui: &mut egui::Ui, text: &str, ok: bool) {
    glass(ui, false, |ui| {
        ui.horizontal(|ui| {
            let (r, _) = ui.allocate_exact_size(vec2(8.0, 8.0), Sense::hover());
            ui.painter().circle_filled(r.center(), 4.0, if ok { GOOD } else { WARN });
            ui.label(RichText::new(text).color(TEXT));
        });
    });
}

/// A small rounded tag ("WEARING", "ORBIT ORIGINAL").
pub fn tag(ui: &mut egui::Ui, text: &str, strong: bool) {
    egui::Frame::new().fill(if strong { Color32::from_rgb(232, 236, 242) } else { Color32::from_white_alpha(16) }).corner_radius(CornerRadius::same(6)).inner_margin(Margin::symmetric(8, 3))
        .show(ui, |ui| ui.label(RichText::new(text).size(10.5).strong().color(if strong { Color32::from_rgb(16, 17, 21) } else { MUTED })));
}

/// Centered muted message for empty lists.
pub fn empty_state(ui: &mut egui::Ui, title: &str, sub: &str) {
    ui.add_space(40.0);
    ui.vertical_centered(|ui| {
        ui.label(RichText::new(title).font(display(20.0)).color(TEXT));
        ui.label(RichText::new(sub).color(MUTED));
    });
}

/// Paint an image (PNG/JPEG bytes, cached by `uri`) into a rect.
pub fn image_at(ui: &egui::Ui, uri: &str, bytes: &'static [u8], rect: Rect, radius: u8) {
    egui::Image::from_bytes(uri.to_string(), bytes).corner_radius(CornerRadius::same(radius)).paint_at(ui, rect);
}

// ---- calendar (local days as "YYYY-MM-DD", like main.js dayKey)
pub fn days_from_civil(y: i32, m: u32, d: u32) -> i64 {
    let y = if m <= 2 { y - 1 } else { y } as i64;
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let mp = (m as i64 + 9) % 12;
    let doy = (153 * mp + 2) / 5 + d as i64 - 1;
    era * 146097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719468
}
pub fn civil_from_days(z: i64) -> (i32, u32, u32) {
    let z = z + 719468;
    let era = z.div_euclid(146097);
    let doe = z - era * 146097;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    ((yoe + era * 400 + if m <= 2 { 1 } else { 0 }) as i32, m, d)
}
pub fn day_key(z: i64) -> String { let (y, m, d) = civil_from_days(z); format!("{y}-{m:02}-{d:02}") }

// ---- games helpers (Games, Play explore, Stats)

/// Where a smooth_scroll area is and what the wheel did this frame (for page-level wheel moves).
pub struct Scrolled { pub offset: f32, pub max: f32, pub wheel: f32, pub viewport: Rect }

/// Eased wheel scrolling like web Orbit's momentum scroll: the wheel moves a target, the view glides to it.
/// `jump` = Some(y) glides to that content offset.
pub fn smooth_scroll(ui: &mut egui::Ui, id: &str, jump: Option<f32>, add: impl FnOnce(&mut egui::Ui)) -> Scrolled {
    let key = egui::Id::unique(("smooth", id));
    let (mut target, mut cur, max): (f32, f32, f32) = ui.ctx().data(|d| d.get_temp(key)).unwrap_or((0.0, 0.0, 0.0));
    let hovered = ui.rect_contains_pointer(ui.max_rect());
    let wheel = if hovered { wheel_delta(ui.ctx()) } else { 0.0 };
    target = (target - wheel).clamp(0.0, max);
    if let Some(y) = jump { target = y.clamp(0.0, max); }
    let dt = ui.ctx().input(|i| i.stable_dt).min(0.05);
    cur += (target - cur) * (1.0 - 0.86_f32.powf(dt * 60.0));
    if (target - cur).abs() < 0.4 { cur = target; } else { ui.ctx().request_repaint(); }
    let out = egui::ScrollArea::vertical().id_salt(key).scroll_source(egui::scroll_area::ScrollSource { scroll_bar: true, drag: egui::scroll_area::DragScroll::Never, mouse_wheel: false })
        .scroll_bar_visibility(egui::scroll_area::ScrollBarVisibility::AlwaysHidden).vertical_scroll_offset(cur).auto_shrink(false).show(ui, add);
    let max = (out.content_size.y - out.inner_rect.height()).max(0.0);
    ui.ctx().data_mut(|d| d.insert_temp(key, (target.min(max), cur.min(max), max)));
    scroll_progress(ui.ctx(), cur, max);
    Scrolled { offset: cur, max, wheel, viewport: out.inner_rect }
}

/// Raw (unsmoothed) mouse-wheel movement this frame in points; positive = wheel up.
pub fn wheel_delta(ctx: &egui::Context) -> f32 {
    ctx.input(|i| i.raw.events.iter().map(|e| match e {
        egui::Event::MouseWheel { unit, delta, .. } => delta.y * match unit { egui::MouseWheelUnit::Point => 1.0, egui::MouseWheelUnit::Line => 50.0, egui::MouseWheelUnit::Page => 600.0 },
        _ => 0.0,
    }).sum())
}

/// A drawn arrow (the glow build has no symbol fonts): `right` points right, else left.
pub fn arrow(p: &egui::Painter, c: Pos2, len: f32, right: bool, col: Color32) {
    let d = if right { 1.0 } else { -1.0 };
    let tip = c + vec2(d * len / 2.0, 0.0);
    let st = Stroke::new(1.4, col);
    p.line_segment([c - vec2(d * len / 2.0, 0.0), tip], st);
    p.line_segment([tip, tip + vec2(-d * 3.5, -3.5)], st);
    p.line_segment([tip, tip + vec2(-d * 3.5, 3.5)], st);
}

/// Text with a drawn arrow after (or before) it, like web Orbit's "Details →" links.
pub fn arrow_link(ui: &mut egui::Ui, text: &str, right: bool, size: f32) -> egui::Response {
    let g = ui.painter().layout_no_wrap(text.into(), FontId::proportional(size), TEXT);
    let (r, resp) = ui.allocate_exact_size(g.size() + vec2(18.0, 4.0), Sense::click());
    let col = if resp.hovered() { TEXT } else { MUTED };
    let gx = if right { r.left() } else { r.left() + 18.0 };
    let w = g.size().x;
    ui.painter().galley(pos2(gx, r.center().y - g.size().y / 2.0), g, col);
    arrow(ui.painter(), pos2(if right { gx + w + 10.0 } else { r.left() + 6.0 }, r.center().y), 9.0, right, col);
    resp
}

/// Web Orbit's section head: green-grey kicker, big heading, muted paragraph.
pub fn band_head(ui: &mut egui::Ui, kicker: &str, title: &str, para: &str) {
    ui.spacing_mut().item_spacing.y = 8.0;
    let spaced: String = kicker.to_uppercase().chars().flat_map(|c| [c, '\u{200A}']).collect();
    ui.label(RichText::new(spaced).size(12.0).strong().color(GOOD));
    rise_title(ui, title, display(40.0), TEXT);
    if !para.is_empty() { ui.add(egui::Label::new(RichText::new(para).size(15.0).color(MUTED)).wrap()); }
    ui.add_space(16.0);
}

/// Small bordered pill-button (web .btn.small); `primary` = soft white fill.
pub fn small_button(ui: &mut egui::Ui, label: &str, primary: bool, enabled: bool) -> egui::Response {
    let g = ui.painter().layout_no_wrap(label.into(), FontId::proportional(12.5), TEXT);
    let (r, resp) = ui.allocate_exact_size(g.size() + vec2(24.0, 14.0), if enabled { Sense::click() } else { Sense::hover() });
    let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered() && enabled, 0.12);
    let p = ui.painter();
    let (fill, fg) = if primary { (Color32::from_rgb(236, 239, 244).gamma_multiply(if enabled { 0.92 + 0.08 * h } else { 0.5 }), Color32::from_rgb(14, 15, 18)) }
        else { (Color32::from_white_alpha((10.0 + 14.0 * h) as u8), if enabled { TEXT } else { DIM }) };
    p.rect_filled(r, CornerRadius::same(9), fill);
    if !primary { p.rect_stroke(r, CornerRadius::same(9), Stroke::new(1.0, Color32::from_white_alpha((26.0 + 30.0 * h) as u8)), egui::StrokeKind::Inside); }
    p.galley_with_override_text_color(r.center() - g.size() / 2.0, g, fg);
    resp
}

/// Test runs (ORBIT_PARK=1): park the window off-screen so a mouse resting there can't click it.
pub fn test_park(ctx: &egui::Context) {
    if std::env::var("ORBIT_PARK").is_ok() && ctx.cumulative_frame_nr() < 3 { ctx.send_viewport_cmd(egui::ViewportCommand::OuterPosition(pos2(-4000.0, 40.0))); }
}

// ---- tools helpers (Tune, LiquidRebounce, AI, Support, Admin, Log)

/// Page title like web Orbit's `.page-head h2`: big Poppins word, a pink snowflake beside it in winter.
pub fn tools_title(ui: &mut egui::Ui, title: &str, winter: bool) {
    let r = rise_title(ui, title, display(H2), TEXT).rect;
    if winter { tools_flake(ui.painter(), pos2(r.right() + 13.0, r.top() + 11.0), 6.0, Color32::from_rgb(236, 150, 172)); }
}

/// A six-armed snowflake drawn with lines (the glow build has no symbol fonts).
pub fn tools_flake(p: &egui::Painter, c: Pos2, s: f32, col: Color32) {
    for k in 0..6 {
        let a = k as f32 * std::f32::consts::PI / 3.0;
        let d = vec2(a.cos(), a.sin());
        p.line_segment([c, c + d * s], Stroke::new(1.4, col));
        let m = c + d * s * 0.6;
        for side in [-1.0f32, 1.0] { let b = a + side * 0.7; p.line_segment([m, m + vec2(b.cos(), b.sin()) * s * 0.35], Stroke::new(1.1, col)); }
    }
}

/// Spaced small capitals in a colour ("RECOMMENDED · 5 QUESTIONS", "OWNER INBOX").
pub fn tools_kicker(ui: &mut egui::Ui, t: &str, col: Color32) {
    let spaced: String = t.to_uppercase().chars().flat_map(|c| [c, '\u{200A}']).collect();
    ui.label(RichText::new(spaced).size(11.0).color(col).strong());
}

/// Section label above a group (PRESETS, SYSTEM, THIS PC).
pub fn tools_section(ui: &mut egui::Ui, t: &str) {
    ui.add_space(14.0);
    reveal(ui, ("section", t), |ui| tools_kicker(ui, t, MUTED));
    ui.add_space(2.0);
}

pub const GOLD: Color32 = Color32::from_rgb(240, 200, 120);
pub const SKY: Color32 = Color32::from_rgb(130, 190, 240);

/// A dark, rounded text field like web Orbit's inputs.
pub fn tools_field(ui: &mut egui::Ui, text: &mut String, hint: &str, width: f32) -> egui::Response {
    egui::Frame::new().fill(Color32::from_rgba_premultiplied(4, 5, 7, 200)).stroke(Stroke::new(1.0, Color32::from_white_alpha(22))).corner_radius(CornerRadius::same(10)).inner_margin(Margin::symmetric(12, 8))
        .show(ui, |ui| ui.add(egui::TextEdit::singleline(text).hint_text(RichText::new(hint).color(DIM)).frame(egui::Frame::NONE).desired_width(width - 24.0))).inner
}

/// A switch on the left, title + muted hint beside it (web's `.switch-row`); true when flipped.
pub fn tools_switch_row(ui: &mut egui::Ui, on: &mut bool, title: &str, hint: &str) -> bool {
    let mut flipped = false;
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 14.0;
        ui.vertical(|ui| { ui.add_space(2.0); flipped = switch(ui, on); });
        ui.vertical(|ui| {
            ui.spacing_mut().item_spacing.y = 2.0;
            ui.label(RichText::new(title).color(TEXT).strong());
            if !hint.is_empty() { ui.add(egui::Label::new(RichText::new(hint).size(12.5).color(MUTED)).wrap()); }
        });
    });
    flipped
}

/// A plain track with a filled part (0..1).
pub fn tools_bar(p: &egui::Painter, r: Rect, frac: f32, fill: Color32) {
    p.rect_filled(r, CornerRadius::same((r.height() / 2.0) as u8), Color32::from_white_alpha(14));
    let w = r.width() * frac.clamp(0.0, 1.0);
    if w > 0.5 { p.rect_filled(Rect::from_min_size(r.min, vec2(w.max(r.height()), r.height())), CornerRadius::same((r.height() / 2.0) as u8), fill); }
}

/// Coloured dot.
pub fn tools_dot(ui: &mut egui::Ui, col: Color32) {
    let (r, _) = ui.allocate_exact_size(vec2(8.0, 14.0), Sense::hover());
    ui.painter().circle_filled(r.center(), 3.5, col);
}

/// Right arrow (Start ->).
pub fn tools_arrow(p: &egui::Painter, c: Pos2, s: f32, col: Color32) {
    let st = Stroke::new(1.6, col);
    p.line_segment([c - vec2(s, 0.0), c + vec2(s, 0.0)], st);
    p.line_segment([c + vec2(s * 0.3, -s * 0.7), c + vec2(s, 0.0)], st);
    p.line_segment([c + vec2(s * 0.3, s * 0.7), c + vec2(s, 0.0)], st);
}

/// Small X (remove buttons).
pub fn tools_x(ui: &mut egui::Ui) -> bool {
    let (r, resp) = ui.allocate_exact_size(vec2(22.0, 22.0), Sense::click());
    let c = r.center();
    let col = if resp.hovered() { TEXT } else { DIM };
    ui.painter().line_segment([c + vec2(-4.0, -4.0), c + vec2(4.0, 4.0)], Stroke::new(1.3, col));
    ui.painter().line_segment([c + vec2(4.0, -4.0), c + vec2(-4.0, 4.0)], Stroke::new(1.3, col));
    resp.on_hover_text("Remove").clicked()
}

/// A checkbox drawn in Orbit's style; true when flipped.
pub fn tools_check(ui: &mut egui::Ui, on: &mut bool, enabled: bool) -> bool {
    let (r, resp) = ui.allocate_exact_size(vec2(18.0, 18.0), if enabled { Sense::click() } else { Sense::hover() });
    if resp.clicked() { *on = !*on; }
    let p = ui.painter();
    if *on { p.rect_filled(r, CornerRadius::same(5), ACCENT); p.add(egui::Shape::line(vec![r.left_center() + vec2(4.0, 0.0), r.center_bottom() + vec2(-1.5, -4.5), r.right_top() + vec2(-4.0, 4.5)], Stroke::new(1.8, Color32::from_rgb(12, 13, 16)))); }
    else { p.rect_stroke(r, CornerRadius::same(5), Stroke::new(1.2, Color32::from_white_alpha(if enabled { 70 } else { 25 })), egui::StrokeKind::Inside); }
    resp.clicked()
}

/// A centred dialog over a dimmed window: (the closure's result, backdrop clicked).
pub fn tools_modal<R>(ctx: &egui::Context, id: &str, width: f32, add: impl FnOnce(&mut egui::Ui) -> R) -> (R, bool) {
    let screen = ctx.content_rect();
    let mut close = false;
    egui::Area::new(egui::Id::unique(("tools-modal-bg", id))).order(egui::Order::Foreground).fixed_pos(screen.min).show(ctx, |ui| {
        let resp = ui.allocate_rect(screen, Sense::click());
        ui.painter().rect_filled(screen, CornerRadius::ZERO, Color32::from_black_alpha(160));
        if resp.clicked() { close = true; }
    });
    let r = egui::Area::new(egui::Id::unique(("tools-modal", id))).order(egui::Order::Tooltip).anchor(Align2::CENTER_CENTER, vec2(0.0, 0.0)).show(ctx, |ui| {
        egui::Frame::new().fill(Color32::from_rgb(16, 18, 23)).stroke(Stroke::new(1.0, Color32::from_white_alpha(26))).corner_radius(CornerRadius::same(18)).inner_margin(Margin::same(24))
            .show(ui, |ui| { ui.set_width(width); add(ui) }).inner
    }).inner;
    (r, close)
}

/// `segmented` pushed to the right edge, items still left-to-right (inside a left-to-right row).
pub fn tools_seg_right(ui: &mut egui::Ui, items: &[&str], sel: &mut usize) -> bool {
    let w: f32 = items.iter().map(|it| ui.painter().layout_no_wrap(it.to_string(), FontId::proportional(13.5), TEXT).size().x + 28.0).sum::<f32>() + 4.0 * (items.len() as f32 - 1.0) + 10.0;
    ui.add_space((ui.available_width() - w).max(0.0));
    segmented(ui, items, sel)
}

// ---- fx helpers (web page-fx.js scroll reveals + style.css tokens)

/// style.css tokens. `.page` padding is 18 40 34; cards (`--r`) are 14 px round.
pub const PAD_TOP: f32 = 18.0;
pub const PAD_X: f32 = 40.0;
pub const PAD_BOTTOM: f32 = 34.0;
pub const R: u8 = 14;
/// Grid gaps: .mod-grid/.video-grid 8, .presets/.mr-grid/.server-track 10, .stats-row/.setup-grid 12.
pub const GAP_S: f32 = 8.0;
pub const GAP: f32 = 10.0;
pub const GAP_L: f32 = 12.0;
/// Type: .page-head h2 34, .band-head h2 46, body 14, .note 13, .section-label 11.5.
pub const H2: f32 = 34.0;
pub const BAND_H2: f32 = 46.0;
pub const BODY: f32 = 14.0;
pub const NOTE: f32 = 13.0;
pub const LABEL: f32 = 11.5;

/// CSS `--ease: cubic-bezier(.2, .7, .2, 1)` (x = time 0..1 -> progress 0..1).
pub fn ease_css(x: f32) -> f32 {
    let x = x.clamp(0.0, 1.0);
    let bez = |t: f32, a: f32, b: f32| { let u = 1.0 - t; 3.0 * u * u * t * a + 3.0 * u * t * t * b + t * t * t };
    let (mut lo, mut hi) = (0.0f32, 1.0f32);
    for _ in 0..18 { let m = (lo + hi) / 2.0; if bez(m, 0.2, 0.2) < x { lo = m } else { hi = m } }
    bez((lo + hi) / 2.0, 0.7, 1.0)
}

const FX_MOTION: &str = "fx-motion";
/// Called once per frame (pages::show) so `reveal` knows the Reduce motion setting without an `app`.
pub fn set_motion(ctx: &egui::Context, on: bool) { ctx.data_mut(|d| d.insert_temp(egui::Id::unique(FX_MOTION), on)); }

/// Web `.fx-in`: the block fades in (.8 s) and rises 46 px (1 s) the first time it scrolls into view,
/// staggered 55 ms per block that comes in on the same frame (8 per wave). Revealed ids are
/// remembered for the session, so it plays once per block; repaints only while something animates.
/// Also scales up from .97 (the web's tilt); skips the blur. With Reduce motion it just draws `add`.
pub fn reveal<R>(ui: &mut egui::Ui, id: impl std::hash::Hash + std::fmt::Debug, add: impl FnOnce(&mut egui::Ui) -> R) -> R {
    let mut rect = Rect::NOTHING;
    fx_run(ui, id, &mut rect, |ui, rect| { let r = ui.scope(add); *rect = r.response.rect; r.inner })
}

/// `reveal` for a block painted straight into `rect` (virtualised grids): no layout of its own.
pub fn reveal_at<R>(ui: &mut egui::Ui, id: impl std::hash::Hash + std::fmt::Debug, rect: Rect, add: impl FnOnce(&mut egui::Ui) -> R) -> R {
    let mut r = rect;
    fx_run(ui, id, &mut r, |ui, _| add(ui))
}

fn fx_run<R>(ui: &mut egui::Ui, id: impl std::hash::Hash + std::fmt::Debug, rect: &mut Rect, add: impl FnOnce(&mut egui::Ui, &mut Rect) -> R) -> R {
    let ctx = ui.ctx().clone();
    let key = egui::Id::unique(("fx-reveal", id));
    let start: Option<f64> = ctx.data(|d| d.get_temp(key));
    let now = ctx.input(|i| i.time);
    // ORBIT_FX_SLOW=<n> (test runs) plays reveals n times slower so a screenshot catches them mid-way.
    static SLOW: std::sync::OnceLock<f32> = std::sync::OnceLock::new();
    let slow = *SLOW.get_or_init(|| std::env::var("ORBIT_FX_SLOW").ok().and_then(|v| v.parse().ok()).unwrap_or(1.0f32).max(0.01));
    let el = start.map_or(-1.0, |s| (now - s) as f32 / slow);
    if el >= 1.0 || !ctx.data(|d| d.get_temp::<bool>(egui::Id::unique(FX_MOTION))).unwrap_or(true) { return add(ui, rect); } // done or Reduce motion: no extra cost
    let alpha = if el <= 0.0 { 0.0 } else { ease_css(el / 0.8) };
    let lift = if el <= 0.0 { 46.0 } else { 46.0 * (1.0 - ease_css(el)) };
    let clip = ui.clip_rect();
    let first = ui.painter().add(egui::Shape::Noop);
    let op = ui.opacity();
    ui.multiply_opacity(alpha);
    let out = add(ui, rect);
    ui.set_opacity(op);
    let last = ui.painter().add(egui::Shape::Noop);
    if start.is_none() {
        let vis = rect.intersect(clip);
        if !(vis.width() > 0.0 && vis.height() >= (rect.height() * 0.08).min(30.0)) { return out; } // below the fold: stays hidden, the scroll repaints
        let sk = egui::Id::unique("fx-stagger");
        let frame = ctx.cumulative_frame_nr();
        let (f, n): (u64, u32) = ctx.data(|d| d.get_temp(sk)).unwrap_or((u64::MAX, 0));
        let n = if f == frame { n } else { 0 };
        ctx.data_mut(|d| { d.insert_temp(sk, (frame, n + 1)); d.insert_temp(key, now + (n % 8) as f64 * 0.055 * slow as f64); });
    }
    if lift > 0.05 {
        // translateY(46px) scale(.97) rotateX(8deg) from the bottom centre: rotateX with no perspective is a 1% vertical
        // squash, so a uniform scale carries it (egui transforms are uniform).
        let s = 0.97 + 0.03 * (1.0 - lift / 46.0);
        let o = pos2(rect.center().x, rect.bottom());
        let t = egui::emath::TSTransform::new(o.to_vec2() * (1.0 - s) + vec2(0.0, lift), s);
        ctx.graphics_mut(|g| { let l = g.entry(ui.layer_id()); for i in first.0 + 1..last.0 { l.mutate_shape(egui::layers::ShapeIdx(i), |cs| { cs.shape.transform(t); cs.clip_rect = (t * cs.clip_rect).intersect(clip); }); } });
    }
    ctx.request_repaint();
    out
}

/// Web `.scroll-progress`: a 2 px bar under the nav whose width follows the page scroll, fading in over the first 1/6.
pub fn scroll_progress(ctx: &egui::Context, offset: f32, max: f32) {
    if max <= 1.0 { return; }
    let pp = (offset / max).clamp(0.0, 1.0);
    set_scroll_frac(ctx, pp);
    if pp <= 0.0 { return; }
    let full = ctx.content_rect();
    let r = Rect::from_min_size(pos2(full.left(), full.top() + 58.0), vec2(full.width() * pp, 2.0));
    let a = (pp * 6.0).min(1.0);
    let p = ctx.layer_painter(egui::LayerId::new(egui::Order::Foreground, egui::Id::unique("fx-progress")));
    let c = |r: u8, g: u8, b: u8| Color32::from_rgb(r, g, b).gamma_multiply(a);
    // linear-gradient(90deg, --green-2, --green, #eceef1), drawn as two halves
    let mid = pos2(r.center().x, r.bottom());
    grad(&p, Rect::from_min_max(r.min, mid), c(40, 168, 79), c(63, 207, 109), false);
    grad(&p, Rect::from_min_max(pos2(mid.x, r.top()), r.max), c(63, 207, 109), c(236, 238, 241), false);
}

/// `scroll_progress` for a page's own ScrollArea.
pub fn track_scroll<R>(ctx: &egui::Context, o: &egui::scroll_area::ScrollAreaOutput<R>) {
    scroll_progress(ctx, o.state.clamped_offset().y, (o.content_size.y - o.inner_rect.height()).max(0.0));
}

#[cfg(test)]
mod fx_tests {
    #[test]
    fn ease_css_matches_the_curve() {
        let e = super::ease_css;
        assert!(e(0.0).abs() < 1e-3 && (e(1.0) - 1.0).abs() < 1e-3);
        assert!((0..100).all(|i| e(i as f32 / 100.0) <= e((i + 1) as f32 / 100.0) + 1e-4));
        assert!((e(0.5) - 0.9296).abs() < 0.005, "{}", e(0.5)); // cubic-bezier(.2,.7,.2,1) at half time
    }
}

// ---- gaps helpers (page-fx.js extras: word-by-word headings, cards that lean toward the cursor, the scroll glow)

/// Web `.page-head h2` / `.band-head h2`: each word rises out of its own clipped line (110% down, tilted 6 deg),
/// 70 ms apart, over .9 s. Plays when the heading comes into view after not being drawn (a tab visit). Repaints
/// only while it moves; done or Reduce motion = one plain galley.
pub fn rise_title(ui: &mut egui::Ui, text: &str, font: FontId, col: Color32) -> egui::Response {
    let g = ui.painter().layout_no_wrap(text.to_string(), font.clone(), col);
    let (rect, resp) = ui.allocate_exact_size(g.size(), Sense::hover());
    let ctx = ui.ctx().clone();
    let key = egui::Id::unique(("fx-rise", text));
    let (now, frame) = (ctx.input(|i| i.time), ctx.cumulative_frame_nr());
    let motion = ctx.data(|d| d.get_temp::<bool>(egui::Id::unique(FX_MOTION))).unwrap_or(true);
    let (seen, mut start): (u64, Option<f64>) = ctx.data(|d| d.get_temp(key)).unwrap_or((0, None));
    if seen + 1 < frame { start = None; } // not drawn last frame: play again
    let vis = rect.intersects(ui.clip_rect());
    if start.is_none() && vis { start = Some(now); }
    ctx.data_mut(|d| d.insert_temp(key, (frame, start)));
    let words: Vec<(usize, &str)> = text.split(' ').scan(0usize, |at, w| { let s = *at; *at += w.len() + 1; Some((s, w)) }).filter(|(_, w)| !w.is_empty()).collect();
    let el = start.map_or(0.0, |s| (now - s) as f32);
    let dur = 0.9 + 0.07 * words.len().saturating_sub(1) as f32;
    if !motion || el >= dur || !ui.is_rect_visible(rect) {
        if vis || !motion { ui.painter().galley(rect.min, g, col); }
        return resp;
    }
    for (k, (at, w)) in words.iter().enumerate() {
        let x = if *at == 0 { 0.0 } else { ui.painter().layout_no_wrap(text[..*at].to_string(), font.clone(), col).size().x };
        let wg = ui.painter().layout_no_wrap(w.to_string(), font.clone(), col);
        let e = if start.is_none() { 0.0 } else { ease_css((el - k as f32 * 0.07) / 0.9) };
        let cell = Rect::from_min_size(rect.min + vec2(x, 0.0), wg.size() + vec2(4.0, 0.0)).expand2(vec2(0.0, wg.size().y * 0.1));
        let pos = rect.min + vec2(x, (1.0 - e) * wg.size().y * 1.1);
        ui.painter().with_clip_rect(cell.intersect(ui.clip_rect())).add(egui::epaint::TextShape::new(pos, wg, col).with_angle((1.0 - e) * 6f32.to_radians()));
    }
    ctx.request_repaint();
    resp
}

/// Web page-fx tilt: the card under the cursor leans toward it (perspective(900px) rotateX((.5-y)*7deg)
/// rotateY((x-.5)*9deg) translateY(-3px), easing .35 s), optionally with a soft spotlight where it points.
/// The card's shapes are tessellated and their vertices projected, so text leans with it. Costs nothing unless a
/// card is hovered or still settling; off with Reduce motion. `add` draws the card and returns its rect.
pub fn lean<R>(ui: &mut egui::Ui, id: impl std::hash::Hash + std::fmt::Debug, spot: bool, add: impl FnOnce(&mut egui::Ui) -> (Rect, R)) -> R {
    let ctx = ui.ctx().clone();
    let key = egui::Id::unique(("fx-lean", id));
    let first = ui.painter().add(egui::Shape::Noop);
    let (rect, out) = add(ui);
    let motion = ctx.data(|d| d.get_temp::<bool>(egui::Id::unique(FX_MOTION))).unwrap_or(true);
    let ptr = ctx.pointer_hover_pos().filter(|p| motion && rect.contains(*p) && ui.clip_rect().contains(*p) && ui.ui_contains_pointer());
    let target = ptr.map(|p| { let (x, y) = ((p.x - rect.left()) / rect.width(), (p.y - rect.top()) / rect.height()); [(0.5 - y) * 7.0, (x - 0.5) * 9.0, 1.0, x, y] }).unwrap_or([0.0, 0.0, 0.0, 0.5, 0.5]);
    let mut cur: [f32; 5] = ctx.data(|d| d.get_temp(key)).unwrap_or([0.0, 0.0, 0.0, 0.5, 0.5]);
    if cur[2] < 0.001 && target[2] == 0.0 { return out; } // resting: untouched shapes
    let k = 1.0 - (-ctx.input(|i| i.stable_dt).min(0.05) / 0.09).exp();
    for i in 0..5 { cur[i] += (target[i] - cur[i]) * k; }
    if (0..3).all(|i| (target[i] - cur[i]).abs() < 0.002) { cur = target; } else { ctx.request_repaint(); }
    ctx.data_mut(|d| d.insert_temp(key, cur));
    if cur[2] < 0.001 { return out; }
    let last = ui.painter().add(egui::Shape::Noop);
    if spot {
        // radial-gradient(320px circle at the cursor, white .088, transparent 50%), clipped to the card
        let c = pos2(rect.left() + cur[3] * rect.width(), rect.top() + cur[4] * rect.height());
        let mut m = egui::Mesh::default();
        m.colored_vertex(c, Color32::from_white_alpha((22.0 * cur[2]) as u8));
        for i in 0..=40 { let a = i as f32 / 40.0 * std::f32::consts::TAU; m.colored_vertex(c + vec2(a.cos(), a.sin()) * 160.0, Color32::TRANSPARENT); }
        for i in 1..=40u32 { m.add_triangle(0, i, i + 1); }
        ui.painter().with_clip_rect(rect.shrink(1.0).intersect(ui.clip_rect())).add(m);
    }
    let last = if spot { ui.painter().add(egui::Shape::Noop) } else { last };
    let layer = ui.layer_id();
    let shapes: Vec<egui::epaint::ClippedShape> = ctx.graphics_mut(|g| { let l = g.entry(layer); (first.0 + 1..last.0).filter_map(|i| { let mut s = None; l.mutate_shape(egui::layers::ShapeIdx(i), |cs| { let shape = std::mem::replace(&mut cs.shape, egui::Shape::Noop); s = Some(egui::epaint::ClippedShape { shape, ..cs.clone() }); }); s }).collect() });
    if shapes.iter().any(|s| matches!(s.shape, egui::Shape::Callback(_))) { // can't project a callback: put them back
        ctx.graphics_mut(|g| { let l = g.entry(layer); for (n, s) in shapes.into_iter().enumerate() { l.mutate_shape(egui::layers::ShapeIdx(first.0 + 1 + n), |cs| *cs = s); } });
        return out;
    }
    let prims = ctx.tessellate(shapes, ctx.pixels_per_point());
    let (ax, ay, lift) = (cur[0].to_radians(), cur[1].to_radians(), -3.0 * cur[2]);
    let c = rect.center();
    let project = |p: Pos2| {
        let (x, y) = (p.x - c.x, p.y - c.y + lift);
        let (x1, z1) = (x * ay.cos(), -x * ay.sin()); // rotateY
        let (y2, z2) = (y * ax.cos() - z1 * ax.sin(), y * ax.sin() + z1 * ax.cos()); // rotateX
        let s = 900.0 / (900.0 - z2);
        pos2(c.x + x1 * s, c.y + y2 * s)
    };
    let room = rect.expand(12.0);
    ctx.graphics_mut(|g| {
        let l = g.entry(layer);
        for (n, p) in prims.into_iter().enumerate() {
            let egui::epaint::Primitive::Mesh(mut m) = p.primitive else { continue };
            for v in &mut m.vertices { v.pos = project(v.pos); }
            let clip = if p.clip_rect.contains_rect(room) { p.clip_rect } else { // an inner clip (image, spotlight): it leans with the card
                let q = [p.clip_rect.left_top(), p.clip_rect.right_top(), p.clip_rect.left_bottom(), p.clip_rect.right_bottom()].map(project);
                Rect::from_points(&q).intersect(ui.clip_rect())
            };
            let at = egui::layers::ShapeIdx(first.0 + 1 + n);
            if at.0 < last.0 { l.mutate_shape(at, |cs| { cs.clip_rect = clip; cs.shape = egui::Shape::mesh(m); }); }
            else { l.add(clip, egui::Shape::mesh(m)); }
        }
    });
    out
}

const FX_PP: &str = "fx-pp";
/// The page's scroll fraction last frame (pages call `scroll_progress`), for the glow behind the page.
pub fn scroll_frac(ctx: &egui::Context) -> f32 { ctx.data(|d| d.get_temp::<f32>(egui::Id::unique(FX_PP))).unwrap_or(0.0) }
pub fn set_scroll_frac(ctx: &egui::Context, pp: f32) { ctx.data_mut(|d| d.insert_temp(egui::Id::unique(FX_PP), pp)); }

/// Web `.page-glow`: a faint white ellipse (900x480, centred on the nav's bottom edge) that sinks 180 px, grows 40%
/// and brightens as the page scrolls. Static paint: no repaints of its own.
pub fn page_glow(p: &egui::Painter, full: Rect, pp: f32) {
    let c = pos2(full.center().x, full.top() + 58.0 + pp * 180.0);
    let s = 1.0 + pp * 0.4;
    let a = (0.4 + pp * 0.6) * 0.088;
    let mut m = egui::Mesh::default();
    m.colored_vertex(c, Color32::from_white_alpha((255.0 * a) as u8));
    for i in 0..=48 { let t = i as f32 / 48.0 * std::f32::consts::TAU; m.colored_vertex(c + vec2(t.cos() * 450.0 * s, t.sin() * 240.0 * s), Color32::TRANSPARENT); }
    for i in 1..=48u32 { m.add_triangle(0, i, i + 1); }
    p.with_clip_rect(Rect::from_min_max(pos2(full.left(), full.top() + 58.0), full.max)).add(m);
}
