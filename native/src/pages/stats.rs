// Stats: your PC (tier + what holds it back) and every Orbit session from settings.history: freezes, worst
// freeze, frame hitches, Overwolf, and (new) what caused the hitches, next to the Lunar baseline.
#![allow(unused_imports)]
use crate::kit::*;
use crate::App;
use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontId, Layout, Margin, Pos2, Rect, RichText, Sense, Stroke, pos2, vec2};
use serde_json::Value;

pub(crate) mod pc;

const BAD: Color32 = Color32::from_rgb(232, 179, 122); // web --bad (warm, not red)
const MONTHS: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

#[link(name = "kernel32", kind = "raw-dylib")]
unsafe extern "system" { fn GetLocalTime(t: *mut [u16; 8]); }

/// Local (year, month, day, hour, minute) of a unix-ms timestamp (offset taken from the clock right now).
pub(crate) fn local(ms: i64) -> (i32, u32, u32, u32, u32) {
    let mut t = [0u16; 8];
    unsafe { GetLocalTime(&mut t) };
    let local_now = days_from_civil(t[0] as i32, t[1] as u32, t[3] as u32) * 86400 + t[4] as i64 * 3600 + t[5] as i64 * 60 + t[6] as i64;
    let utc_now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0);
    let off = ((local_now - utc_now) as f64 / 900.0).round() as i64 * 900;
    let s = ms / 1000 + off;
    let (y, m, d) = civil_from_days(s.div_euclid(86400));
    let sec = s.rem_euclid(86400);
    (y, m, d, (sec / 3600) as u32, ((sec % 3600) / 60) as u32)
}
pub(crate) fn day_month(ms: i64) -> String { let (_, m, d, _, _) = local(ms); format!("{d} {}", MONTHS[(m as usize + 11) % 12]) }
fn when(ms: i64) -> String {
    let (_, m, d, h, mi) = local(ms);
    format!("{d} {}, {:02}:{mi:02} {}", MONTHS[(m as usize + 11) % 12], if h % 12 == 0 { 12 } else { h % 12 }, if h < 12 { "am" } else { "pm" })
}
fn num(v: &Value) -> String { let f = v.as_f64().unwrap_or(0.0); if f.fract() == 0.0 { format!("{}", f as i64) } else { format!("{f}") } }

/// "lwjgl.GLFW.glfwSwapBuffers < RenderSystem.flipFrame < ..." -> the two most telling frames, shortened.
/// What the game was doing when it stalled, in words. First match wins; the raw place stays for what is not known here.
fn plain(w: &str) -> Option<&'static str> {
    const WORDS: [(&[&str], &str); 13] = [
        (&["SwapChain", "SwapchainKHR"], "window resized or alt-tabbed"),
        (&["ScreenshotUtil", "class_318."], "saving a screenshot"),
        (&["KnotClassLoader", "KnotClassDelegate"], "loading game code for the first time"),
        (&["voicechat"], "voice chat"),
        (&["CommandDispatcher", "class_4717"], "chat command suggestions"),
        (&["class_10093", "class_330."], "drawing a map"),
        (&["texSubImage", "TexSubImage"], "loading pictures"),
        (&["RenderSection", "OcclusionCuller", "BiomeData", "class_2841", "class_2826", "chunk."], "loading chunks"),
        (&["ClientWaitSync", "SwapBuffers", "flipFrame", "waitFence", "Hand.await"], "waiting for the graphics card"),
        (&["orbit.agent.Pets", "orbit.agent.Cloth", "orbit.agent.Capes"], "Orbit cosmetics"),
        (&["orbit.agent"], "Orbit's HUD and menus"),
        (&["class_3879", "class_591", "class_572", "class_1297", "class_922", "class_898"], "players and mobs"),
        (&["clearLevelData", "class_310.method_18096"], "leaving a world"),
    ];
    WORDS.iter().find(|(k, _)| k.iter().any(|k| w.contains(k))).map(|x| x.1)
}
fn cause(c: &Value) -> Option<String> {
    let w = c["where"].as_str()?;
    if let Some(p) = plain(w) { return Some(match c["count"].as_i64().unwrap_or(0) { 0 | 1 => p.into(), n => format!("{p} ({n}×)") }); }
    let frames: Vec<&str> = w.split(" < ").map(|f| f.trim()).collect();
    let short = |f: &str| { let p: Vec<&str> = f.split('.').collect(); if p.len() >= 2 { format!("{}.{}", p[p.len() - 2], p[p.len() - 1]) } else { f.to_string() } };
    let pick: Vec<String> = frames.iter().skip(1).take(2).map(|f| short(f)).collect();
    let n = c["count"].as_i64().unwrap_or(0);
    Some(format!("{}{}", pick.join(" < "), if n > 1 { format!("  ({n}x)") } else { String::new() }))
}

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, _t: f32) {
    let ctx = ui.ctx().clone();
    test_park(&ctx);
    let pc = pc::report(&ctx);
    let hist = app.settings["history"].as_array().cloned().unwrap_or_default();
    let winter = app.winter;
    ui.scope_builder(egui::UiBuilder::new().max_rect(content.shrink2(vec2(12.0, 0.0))), |ui| {
        smooth_scroll(ui, "stats", None, |ui| {
            ui.set_max_width(980f32.min(ui.available_width()));
            ui.spacing_mut().item_spacing.y = 0.0;
            reveal(ui, "st-head", |ui| ui.horizontal(|ui| {
                rise_title(ui, "Stats", display(H2), TEXT);
                if winter { let (r, _) = ui.allocate_exact_size(vec2(18.0, 18.0), Sense::hover()); snowflake(ui.painter(), r.center(), 6.0, Color32::from_rgb(232, 170, 190)); }
            }));
            ui.add_space(PAD_TOP);
            reveal(ui, "st-pc", |ui| pc_card(ui, winter, pc.as_ref()));
            ui.add_space(22.0);
            reveal(ui, "st-note", |ui| ui.add(egui::Label::new(RichText::new("A freeze is a moment of 20 ms or more in which the game did not react to mouse and keyboard, counted once you are in a world or on a server.").size(NOTE).color(MUTED)).wrap()));
            ui.add_space(16.0);
            if hist.is_empty() { reveal(ui, "st-empty", |ui| glass(ui, winter, |ui| { ui.label(RichText::new("No Orbit sessions yet. Play one and it shows up here.").color(MUTED)); })); ui.add_space(10.0); }
            for (i, r) in hist.iter().enumerate() { reveal(ui, ("st-row", i), |ui| lean(ui, ("st-row", i), false, |ui| (ui.scope(|ui| session_row(ui, winter, r)).response.rect, ()))); ui.add_space(10.0); }
            reveal(ui, "st-base", |ui| baseline_row(ui, winter));
            ui.add_space(30.0);
        });
    });
}

pub(crate) fn snowflake(p: &egui::Painter, c: Pos2, s: f32, col: Color32) {
    for k in 0..3 {
        let a = k as f32 * std::f32::consts::PI / 3.0;
        let d = vec2(a.cos(), a.sin()) * s;
        p.line_segment([c - d, c + d], Stroke::new(1.4, col));
    }
}

fn pc_card(ui: &mut egui::Ui, winter: bool, pc: Option<&pc::Report>) {
    glass(ui, winter, |ui| {
        ui.spacing_mut().item_spacing.y = 12.0;
        ui.horizontal(|ui| {
            eyebrow(ui, "Your PC");
            if let Some(r) = pc { ui.with_layout(Layout::right_to_left(Align::Center), |ui| outline_tag(ui, &format!("{}-END", r.tier.to_uppercase()))); }
        });
        let Some(r) = pc else { ui.horizontal(|ui| { ui.spinner(); ui.label(RichText::new("Reading your hardware...").color(MUTED)); }); return };
        let ram = format!("{} GB{}", (r.ram_mb as f64 / 1024.0).round(), if r.sticks.is_empty() { String::new() } else { format!(" · {} stick{}{}", r.sticks.len(), if r.sticks.len() > 1 { "s" } else { "" }, if r.sticks[0].1 > 0 { format!(" @ {} MT/s", r.sticks[0].1) } else { String::new() }) });
        let cells = [("GPU", if r.gpu.is_empty() { "Unknown".to_string() } else { r.gpu.clone() }), ("CPU", format!("{} · {} threads", pc::short_cpu(&r.cpu), r.threads)), ("RAM", ram)];
        ui.columns(3, |c| for (ui, (k, v)) in c.iter_mut().zip(cells) {
            egui::Frame::new().fill(Color32::from_white_alpha(7)).corner_radius(CornerRadius::same(11)).inner_margin(Margin::symmetric(14, 12)).show(ui, |ui| {
                ui.set_width(ui.available_width());
                ui.spacing_mut().item_spacing.y = 6.0;
                ui.label(RichText::new(k).size(11.0).color(MUTED));
                ui.label(RichText::new(v).size(14.0).color(TEXT));
            });
        });
        for (k, t) in &r.tips {
            ui.horizontal(|ui| { tag(ui, k, false); ui.add(egui::Label::new(RichText::new(t).size(13.0).color(TEXT)).wrap()); });
        }
    });
}

fn outline_tag(ui: &mut egui::Ui, t: &str) {
    egui::Frame::new().stroke(Stroke::new(1.0, Color32::from_white_alpha(120))).corner_radius(CornerRadius::same(6)).inner_margin(Margin::symmetric(9, 3))
        .show(ui, |ui| ui.label(RichText::new(t).size(11.0).strong().color(TEXT)));
}

/// One history row (web .hist grid: when | renderer | 4 stats), painted at fixed columns so nothing overlaps.
fn row(ui: &mut egui::Ui, winter: bool, fill: Option<Color32>, when: (&str, &str), badge: (&str, Color32, Color32), stats: [(String, &str, Color32); 4], extra: Option<String>) {
    let w = ui.available_width();
    let h = if extra.is_some() { 96.0 } else { 74.0 };
    let (r, _) = ui.allocate_exact_size(vec2(w, h), Sense::hover());
    let p = ui.painter();
    p.rect_filled(r, CornerRadius::same(R), fill.unwrap_or(GLASS));
    p.rect_stroke(r, CornerRadius::same(R), Stroke::new(1.0, Color32::from_white_alpha(if fill.is_some() { 30 } else { 16 })), egui::StrokeKind::Inside);
    let y = r.top() + 37.0;
    p.text(pos2(r.left() + 18.0, y - 9.0), Align2::LEFT_CENTER, when.0, FontId::proportional(13.5), TEXT);
    p.text(pos2(r.left() + 18.0, y + 10.0), Align2::LEFT_CENTER, when.1, FontId::proportional(11.5), DIM);
    let g = p.layout_no_wrap(badge.0.into(), FontId::proportional(11.0), badge.2);
    let br = Rect::from_min_size(pos2(r.left() + 180.0, y - 12.0), vec2(g.size().x + 20.0, 24.0));
    p.rect_filled(br, CornerRadius::same(7), badge.1);
    p.galley(br.center() - g.size() / 2.0, g, badge.2);
    let x0 = r.left() + 292.0;
    let cw = (r.right() - 18.0 - x0) / 4.0;
    for (k, (v, l, c)) in stats.iter().enumerate() {
        let x = x0 + k as f32 * cw;
        p.text(pos2(x, y - 8.0), Align2::LEFT_CENTER, v, display(21.0), *c);
        p.text(pos2(x, y + 15.0), Align2::LEFT_CENTER, *l, FontId::proportional(11.5), DIM);
    }
    if let Some(e) = extra {
        let clip = p.with_clip_rect(r.shrink(2.0));
        clip.line_segment([pos2(r.left() + 18.0, r.bottom() - 34.0), pos2(r.right() - 18.0, r.bottom() - 34.0)], Stroke::new(1.0, Color32::from_white_alpha(10)));
        clip.text(pos2(r.left() + 18.0, r.bottom() - 17.0), Align2::LEFT_CENTER, e, FontId::proportional(11.5), DIM);
    }
    if winter { snow_cap(ui.painter(), r); }
}

fn session_row(ui: &mut egui::Ui, winter: bool, r: &Value) {
    let play = r["playMin"].as_f64().unwrap_or(0.0);
    let crashed = play < 0.2 && r["exitCode"].as_i64().unwrap_or(0) != 0;
    let vk = r["renderer"] == "vulkan";
    let causes: Vec<String> = [("Freeze", &r["freezeCause"]), ("Biggest hitch", &r["hitchCause"]), ("Small dips", &r["dipCause"])].iter()
        .filter_map(|(k, c)| cause(c).map(|s| format!("{k}: {s}"))).collect();
    let good = r["perMin"].as_f64().unwrap_or(0.0) <= 3.0;
    let w = when(r["at"].as_i64().unwrap_or(0));
    let sub = if crashed { "crashed before a world".to_string() } else if play <= 0.0 { "never joined a world".into() } else { format!("{play} min in-game") };
    row(ui, winter, None, (&w, &sub),
        if vk { ("VULKAN", Color32::from_rgba_unmultiplied(255, 200, 87, 40), WARN) } else { ("OPENGL", Color32::from_white_alpha(30), TEXT) },
        [(num(&r["perMin"]), "freezes / min", if play > 0.0 && !good { BAD } else { TEXT }),
         (format!("{} ms", num(&r["worstMs"])), "worst freeze", TEXT),
         (num(&r["hitchesPerMin"]), "frame hitches / min", TEXT),
         (if r["overwolf"] == true { "YES".into() } else { "no".into() }, "Overwolf inside", if r["overwolf"] == true { BAD } else { TEXT })],
        (!causes.is_empty()).then(|| causes.join("     ")));
}

fn baseline_row(ui: &mut egui::Ui, winter: bool) {
    row(ui, winter, Some(Color32::from_rgba_unmultiplied(60, 30, 18, 150)), ("Before Orbit", "Lunar + Overwolf, 25-26 Sep"), ("LUNAR", Color32::from_white_alpha(18), TEXT),
        [("72".into(), "freezes / min", BAD), ("up to 2693 ms".into(), "worst freeze", BAD), ("-".into(), "", BAD), ("YES".into(), "Overwolf inside", BAD)], None);
}

#[cfg(test)]
mod tests {
    #[test]
    fn cause_is_short() {
        let c = serde_json::json!({ "where": "lwjgl.JNI.invokePV < lwjgl.GLFW.glfwSwapBuffers < com.mojang.blaze3d.systems.RenderSystem.flipFrame < mc.class_1041.method_15998", "count": 3 });
        assert_eq!(super::cause(&c).unwrap(), "waiting for the graphics card (3×)");
        let c = serde_json::json!({ "where": "a.b.Foo.x < c.d.Bar.y < e.f.Baz.z", "count": 3 });
        assert_eq!(super::cause(&c).unwrap(), "Bar.y < Baz.z  (3x)");
    }
}
