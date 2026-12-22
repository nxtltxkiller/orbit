// AI: train the PvP bot, watch it get better, its report card, feed it videos, and the coach's read of your own
// fights. Port of web Orbit's page-ai (ui/ai-page.js, src/ai.js) plus src/coach.js.
mod brain;
mod coach;

use crate::App;
use crate::kit::*;
use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontId, Layout, Margin, Rect, RichText, Sense, Stroke, pos2, vec2};
use serde_json::Value;

#[derive(Default)]
struct Ai { at: f64, pending: Option<std::sync::Arc<std::sync::Mutex<Option<(Value, Vec<brain::Video>)>>>>, s: Value, videos: Vec<brain::Video>, link: String, scroll: Option<f32>, started: bool, coach: Option<coach::Report> }

const RANKS: [(f64, &str); 7] = [(0.0, "Clueless"), (15.0, "Finding its feet"), (30.0, "Learning to aim"), (45.0, "Landing hits"), (60.0, "Winning fights"), (75.0, "Dangerous"), (90.0, "Sweat")];

fn fmt(n: f64) -> String { if n >= 1e6 { format!("{:.2}M", n / 1e6) } else if n >= 1e3 { format!("{:.1}K", n / 1e3) } else { format!("{}", n as i64) } }
fn hm(s: f64) -> String { let s = s as i64; if s >= 3600 { format!("{}h {}m", s / 3600, s % 3600 / 60) } else { format!("{}m", s / 60) } }

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32) {
    let mut st = std::mem::take(app.state::<Ai>());
    if !st.started { st.started = true; st.scroll = std::env::var("ORBIT_SCROLL").ok().and_then(|s| s.parse().ok()); st.coach = Some(coach::report(&coach::load(&app.paths.instance))); }
    // status.json + the video folder are read on a worker (a big video library must never freeze the UI)
    if let Some(done) = st.pending.as_ref().and_then(|p| p.lock().unwrap().take()) { st.s = done.0; st.videos = done.1; st.pending = None; }
    if st.pending.is_none() && (st.s.is_null() || t as f64 - st.at > 2.0) {
        st.at = t as f64;
        let slot = std::sync::Arc::new(std::sync::Mutex::new(None));
        let (out, data, py, ctx) = (slot.clone(), app.paths.data.clone(), app.settings["aiPython"].as_str().unwrap_or("").to_string(), ui.ctx().clone());
        std::thread::spawn(move || { *out.lock().unwrap() = Some(brain::status(&data, &py)); ctx.request_repaint(); });
        st.pending = Some(slot);
    }
    ui.ctx().request_repaint_after(std::time::Duration::from_secs(2));
    let r = center_col(content, 1120.0);
    ui.scope_builder(egui::UiBuilder::new().max_rect(r), |ui| {
        let mut sa = egui::ScrollArea::vertical().auto_shrink(false);
        if let Some(y) = st.scroll.take() { sa = sa.vertical_scroll_offset(y); }
        let o = sa.show(ui, |ui| { ui.set_width(ui.available_width() - 6.0); page(app, &mut st, ui, t); ui.add_space(40.0); });
        track_scroll(ui.ctx(), &o);
    });
    *app.state::<Ai>() = st;
}

fn glass_box(ui: &mut egui::Ui, w: f32, h: f32, m: i8, add: impl FnOnce(&mut egui::Ui)) -> Rect {
    let id = ui.next_auto_id();
    reveal(ui, id, |ui| ui.allocate_ui_with_layout(vec2(w, h), Layout::top_down(Align::Min), |ui| {
        egui::Frame::new().fill(GLASS).stroke(Stroke::new(1.0, Color32::from_white_alpha(18))).corner_radius(CornerRadius::same(R)).inner_margin(Margin::same(m))
            .show(ui, |ui| { ui.set_width(w - 2.0 * m as f32 - 2.0); ui.set_min_height((h - 2.0 * m as f32 - 2.0).max(0.0)); add(ui) }).response.rect
    }).inner)
}

fn band_head(ui: &mut egui::Ui, kicker: &str, title: &str, lede: &str) {
    ui.add_space(46.0);
    reveal(ui, ("ai-band", title), |ui| {
        tools_kicker(ui, kicker, MUTED);
        rise_title(ui, title, display(44.0), TEXT);
        if !lede.is_empty() { ui.allocate_ui(vec2(660.0, 0.0), |ui| ui.add(egui::Label::new(RichText::new(lede).size(16.0).color(MUTED)).wrap())); }
    });
    ui.add_space(10.0);
}

/// Start / stop training: one wide button that says what to do next.
fn start_button(app: &mut App, st: &mut Ai, ui: &mut egui::Ui, w: f32) {
    let s = st.s.clone();
    let n = |k: &str| s[k].as_f64().unwrap_or(0.0);
    let training = s["trainerRunning"] == true;
    let data = app.paths.data.clone();
    let py = app.settings["aiPython"].as_str().unwrap_or("").to_string();
    let resp = candy_button(ui, "", vec2(w, 66.0));
    let r = resp.rect;
    let p = ui.painter();
    let c = pos2(r.left() + 40.0, r.center().y);
    let col = if training { Color32::from_rgb(110, 200, 150) } else { ON_ACCENT };
    p.add(egui::Shape::convex_polygon(vec![c + vec2(-6.0, -9.0), c + vec2(10.0, 0.0), c + vec2(-6.0, 9.0)], Color32::TRANSPARENT, Stroke::new(2.0, col)));
    p.text(pos2(r.left() + 72.0, r.center().y - 9.0), Align2::LEFT_CENTER, if training { "TRAINING" } else { "START TRAINING" }, display(20.0), col);
    let sub = if !training { "Then press F8 in your practice world".to_string() } else if n("fights") > 0.0 { format!("Learning · brain v{}", n("version")) } else { "Ready: press F8 next to your PvP bot".into() };
    p.text(pos2(r.left() + 72.0, r.center().y + 13.0), Align2::LEFT_CENTER, sub, FontId::proportional(11.5), col.gamma_multiply(0.75));
    if app.winter { // the bow on the button, like the web's winter play button
        let b = pos2(r.right() - 36.0, r.top() + 2.0);
        let pink = Color32::from_rgb(232, 150, 168);
        p.add(egui::Shape::convex_polygon(vec![b, b + vec2(-12.0, -7.0), b + vec2(-12.0, 7.0)], pink, Stroke::NONE));
        p.add(egui::Shape::convex_polygon(vec![b, b + vec2(12.0, -7.0), b + vec2(12.0, 7.0)], pink, Stroke::NONE));
        p.circle_filled(b, 3.0, Color32::from_rgb(210, 120, 140));
    }
    if resp.clicked() && !training {
        let sh = app.shared.clone();
        match brain::start(&data, &py, move |l| crate::push_log(&sh, l)) {
            Ok(()) => app.toast("Training is on. Open a singleplayer world with a PvP bot and press F8 next to it."),
            Err(e) => app.toast(e),
        }
        st.at = -10.0;
    }
    if training && ghost_button(ui, "Stop training").clicked() { brain::stop(&data); app.toast("Training stopped. Everything it learned is saved."); }
}

fn page(app: &mut App, st: &mut Ai, ui: &mut egui::Ui, t: f32) {
    let s = st.s.clone();
    let n = |k: &str| s[k].as_f64().unwrap_or(0.0);
    let full = ui.available_width();
    let data = app.paths.data.clone();
    let py = app.settings["aiPython"].as_str().unwrap_or("").to_string();

    let w2 = (full - 14.0) / 2.0;
    {
    ui.add_space(6.0);
    reveal(ui, "ai-hero", |ui| {
        eyebrow(ui, "Orbit AI · your PvP bot");
        hero(ui, "Teach it to fight.", Some("to fight."), 76.0);
        ui.allocate_ui(vec2(660.0, 0.0), |ui| ui.add(egui::Label::new(RichText::new("You set up the practice, it does the fighting. Every fight teaches it a little more, and the bars fill as it gets better. It only ever plays in singleplayer and on servers you list as your own.").size(16.0).color(MUTED)).wrap()));
    });
    ui.add_space(16.0);
    ui.horizontal(|ui| {
        start_button(app, st, ui, 300.0);
    });
    if s["python"] == false { ui.label(RichText::new("Training needs Python with PyTorch on this PC.").size(13.0).color(WARN)); }
    ui.add_space(34.0);
    glass_box(ui, 700f32.min(full), 0.0, 20, |ui| {
        ui.spacing_mut().item_spacing.y = 8.0;
        for (i, parts) in [
            vec![("Start training", true), (" here. It keeps learning in the background while it runs.", false)],
            vec![("In Minecraft, open a ", false), ("singleplayer world", true), (" with something to fight: a PvP bot, a practice map. Stand near it.", false)],
            vec![("Press ", false), ("F8", true), (". The AI takes over your player and practises on it. ", false), ("F8", true), (" again gives you control back.", false)],
            vec![("No training running? F8 still works: it fights with the best brain it has, so you can watch how good it got.", false)],
        ].into_iter().enumerate() {
            let mut job = egui::text::LayoutJob::default();
            job.wrap.max_width = ui.available_width();
            job.append(&format!("{}. ", i + 1), 0.0, egui::TextFormat::simple(FontId::proportional(14.0), MUTED));
            for (txt, b) in parts { job.append(txt, 0.0, if b { bold(14.0) } else { egui::TextFormat::simple(FontId::proportional(14.0), MUTED) }); }
            ui.label(job);
        }
    });
    ui.add_space(24.0);

    // bars
    let u = n("understanding").clamp(0.0, 100.0);
    let target = if n("target") > 0.0 { n("target") } else { 2e6 };
    let pr = (n("steps") / target * 100.0).clamp(0.0, 100.0);
    ui.horizontal_top(|ui| {
        ui.spacing_mut().item_spacing.x = 14.0;
        for (label, val, frac, foot, note, prog) in [
            ("Understanding", format!("{}%", u.round()), u / 100.0, RANKS.iter().filter(|r| u >= r.0).last().unwrap().1.to_string(), "Wins and how well it trades hits, over its last 100 fights.", false),
            ("Training progress", if pr < 10.0 { format!("{pr:.1}%") } else { format!("{}%", pr.round()) }, pr / 100.0, format!("{} steps · brain v{}", fmt(n("steps")), n("version")), "Fighting practice toward version 1 (2 million steps).", true),
        ] {
            glass_box(ui, w2, 132.0, 20, |ui| {
                ui.horizontal(|ui| {
                    ui.add_space(0.0);
                    ui.vertical(|ui| { ui.add_space(18.0); tools_kicker(ui, label, MUTED); });
                    ui.with_layout(Layout::right_to_left(Align::Min), |ui| ui.label(RichText::new(&val).font(display(38.0)).color(TEXT)));
                });
                let (b, _) = ui.allocate_exact_size(vec2(ui.available_width(), 14.0), Sense::hover());
                tools_bar(ui.painter(), b, frac as f32, if prog { Color32::from_rgb(110, 200, 235) } else { FILL });
                ui.horizontal(|ui| {
                    ui.label(RichText::new(&foot).size(if prog { 12.0 } else { 11.5 }).color(if prog { MUTED } else { GOOD }).strong());
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.label(RichText::new(note).size(11.0).color(DIM)));
                });
            });
        }
    });
    ui.add_space(14.0);
    let w4 = (full - 42.0) / 4.0;
    let tiles = [
        (fmt(n("fights")), "fights fought"), (format!("{}%", (n("winRate") * 100.0).round()), "wins, last 100 fights"),
        (format!("{}%", (n("accuracy") * 100.0).round()), "swings that land"), (format!("{}%", (n("critRate") * 100.0).round()), "hits that are crits"),
        (format!("{:.1}", n("avgHits")), "hits landed per fight"), (format!("{:.1}", n("avgHitsTaken")), "hits taken per fight"),
        (format!("{:.2}", n("avgReach")), "blocks, average hit reach (3.00 max)"), (hm(n("uptimeSec")), "trained this session"),
    ];
    for row in tiles.chunks(4) {
        ui.horizontal_top(|ui| {
            ui.spacing_mut().item_spacing.x = 14.0;
            for (v, l) in row { glass_box(ui, w4, 80.0, 16, |ui| { ui.spacing_mut().item_spacing.y = 2.0; ui.label(RichText::new(v).font(display(24.0)).color(TEXT)); ui.label(RichText::new(*l).size(12.5).color(MUTED)); }); }
        });
        ui.add_space(10.0);
    }

    }

    // report card
    let ex = &s["exam"];
    if ex.is_object() || s["examRunning"] == true {
        band_head(ui, "Exam", "Report card.", "");
        let share = |v: &Value| v.as_f64().map(|v| format!("{}%", (v * 100.0).round())).unwrap_or("-".into());
        let bar_row = |ui: &mut egui::Ui, label: &str, v: &Value, note: Option<String>| {
            ui.horizontal(|ui| {
                let none = v.is_null();
                let (lr, _) = ui.allocate_exact_size(vec2(124.0, 18.0), Sense::hover());
                ui.painter().text(lr.left_center(), Align2::LEFT_CENTER, label, FontId::proportional(14.0), if none { DIM } else { TEXT });
                let (b, _) = ui.allocate_exact_size(vec2(ui.available_width() - 60.0, 5.0), Sense::hover());
                tools_bar(ui.painter(), b, v.as_f64().unwrap_or(0.0) as f32, FILL);
                ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.label(RichText::new(share(v)).size(12.5).color(TEXT).strong()));
            });
            if let Some(n) = note { ui.horizontal(|ui| { ui.add_space(124.0); ui.label(RichText::new(n).size(11.5).color(MUTED)); }); }
        };
        ui.horizontal_top(|ui| {
            ui.spacing_mut().item_spacing.x = 14.0;
            let th = &ex["theory"];
            glass_box(ui, w2, 0.0, 18, |ui| {
                ui.label(RichText::new("Theory").font(display(16.0)).color(TEXT));
                ui.label(RichText::new(th["moves"].as_f64().map(|m| format!("{} moves from videos he never studied", format_count(m as i64))).unwrap_or("Not taken yet".into())).size(12.0).color(MUTED));
                ui.add_space(4.0);
                for k in ["forward/back", "strafe", "jump", "sprint"] { if th[k].is_object() { bar_row(ui, k, &th[k]["score"], Some(format!("guessing the most common key: {}", share(&th[k]["guessing"])))); } }
                if !th["overall"].is_null() { bar_row(ui, "overall", &th["overall"], None); }
            });
            let p = &ex["practical"];
            glass_box(ui, w2, 0.0, 18, |ui| {
                ui.label(RichText::new("Practical").font(display(16.0)).color(TEXT));
                ui.label(RichText::new(if p.is_object() { format!("{} rounds, best moves only · won {}/{} · {} hits a round", p["rounds"], p["wins"], p["rounds"], p["hitsPerRound"]) } else { "Running now: 20 rounds, best moves only...".into() }).size(12.0).color(MUTED));
                ui.add_space(4.0);
                if p.is_object() { for (l, k) in [("hit trade", "trade"), ("mace smashes", "smashes"), ("stun slams", "stunSlams"), ("pearl catches", "pearlCatches"), ("lunges", "lunges"), ("webs", "webs"), ("crits", "crits")] { bar_row(ui, l, &p[k], None); } }
            });
        });
    }

    // videos
    band_head(ui, "Videos", "Feed it videos.", "PvP clips, your own recordings, YouTube links (1.9+ sword fights work best). While he trains, he practises reading footage on his own fights; then he watches these, works out what the player pressed, and copies how they move.");
    ui.horizontal(|ui| {
        let r = candy_button(ui, "     Add videos", vec2(124.0, 38.0));
        let c = pos2(r.rect.left() + 22.0, r.rect.center().y);
        let st2 = Stroke::new(1.6, ON_ACCENT);
        ui.painter().line_segment([c + vec2(0.0, 5.0), c + vec2(0.0, -6.0)], st2);
        ui.painter().line_segment([c + vec2(-4.0, -2.0), c + vec2(0.0, -6.0)], st2);
        ui.painter().line_segment([c + vec2(4.0, -2.0), c + vec2(0.0, -6.0)], st2);
        ui.painter().line_segment([c + vec2(-6.0, 7.0), c + vec2(6.0, 7.0)], st2);
        if r.clicked() {
            let (d, sh, c) = (data.clone(), app.shared.clone(), ui.ctx().clone());
            std::thread::spawn(move || { let r = brain::add_videos(&d); if let Err(e) = r { sh.lock().unwrap().toast = Some((e, std::time::Instant::now())); } c.request_repaint(); });
        }
        let vm: f64 = st.videos.iter().map(|v| v.minutes).sum();
        ui.label(RichText::new(if !st.videos.is_empty() { format!("{} video{} · {:.1} min ready", st.videos.len(), if st.videos.len() > 1 { "s" } else { "" }, vm) } else if s["ffmpeg"] == true { "No videos yet".into() } else { "Needs ffmpeg to read videos".into() }).size(13.0).color(MUTED));
    });
    ui.add_space(8.0);
    ui.horizontal(|ui| {
        let go = tools_field(ui, &mut st.link, "Paste YouTube links (videos or playlists)", 660.0).lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
        if ghost_button(ui, "Add links").clicked() || go {
            match brain::add_links(&data, &st.link, &py) { Ok(_) => { st.link.clear(); app.toast("Downloading. Each video shows up below when it is ready."); } Err(e) => app.toast(e) }
        }
    });
    let vid = &s["video"];
    ui.add_space(4.0);
    ui.label(RichText::new(if vid["readerVersion"].is_null() { "His video reader starts practising after a few minutes of his fights (training on, F8 in your world).".to_string() }
        else { format!("Video reader v{}: reads moves {}% right on fights it hasn't seen · practised on {} min of his fights · watched {} min of video", vid["readerVersion"], (vid["readerAccuracy"].as_f64().unwrap_or(0.0) * 100.0).round(), vid["practiceMinutes"], vid["watchedMinutes"]) }).size(12.5).color(MUTED));
    for v in &st.videos {
        glass_box(ui, 760f32.min(full), 0.0, 12, |ui| {
            ui.horizontal(|ui| {
                ui.label(RichText::new(&v.name).color(TEXT).strong());
                ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                    let (txt, col) = if v.ready { (if v.watched { format!("watched · {} min", v.minutes) } else { format!("{} min · waiting to be watched", v.minutes) }, GOOD) }
                        else if !v.progress.is_empty() { (v.progress.clone(), WARN) } else if v.working { ("Reading frames...".into(), WARN) } else { ("Waiting".into(), DIM) };
                    ui.label(RichText::new(txt).size(12.5).color(col).strong());
                });
            });
        });
        ui.add_space(2.0);
    }

    // coach
    if let Some(rep) = &st.coach {
        band_head(ui, "Coach", "Your weak spots.", "From your own recorded fights, nothing leaves the PC. The three things holding you back most, with what to practise.");
        if rep.m.fights == 0 { ui.label(RichText::new("No fights recorded yet. Fight a few players (or Orbit's bot in your practice world) and the coach reads them here.").color(MUTED)); return; }
        ui.label(RichText::new(format!("From your last {} fights · {} min · {} hits landed, {} taken · {}W {}L", rep.m.fights, rep.m.seconds / 60, rep.m.hits, rep.m.taken, rep.wins, rep.losses)).size(12.5).color(MUTED));
        ui.add_space(6.0);
        let w3 = (full - 28.0) / 3.0;
        ui.horizontal_top(|ui| {
            ui.spacing_mut().item_spacing.x = 14.0;
            for &i in &rep.focus {
                let sk = &coach::SKILLS[i];
                let (_, v, sc) = rep.scored[i];
                glass_box(ui, w3, 0.0, 18, |ui| {
                    ui.horizontal(|ui| { ui.label(RichText::new(sk.name).font(display(17.0)).color(TEXT)); ui.with_layout(Layout::right_to_left(Align::Center), |ui| ui.label(RichText::new(format!("{:.*}{} / {}{}", sk.decimals, v.unwrap_or(0.0), sk.unit, sk.target, sk.unit)).size(12.0).color(WARN))); });
                    let (b, _) = ui.allocate_exact_size(vec2(ui.available_width(), 5.0), Sense::hover());
                    tools_bar(ui.painter(), b, sc.unwrap_or(0.0) as f32 / 1.25, WARN);
                    ui.label(RichText::new(sk.what).size(12.0).color(DIM));
                    ui.add(egui::Label::new(RichText::new(sk.tip).size(13.0).color(MUTED)).wrap());
                    for (title, q) in sk.videos { if ui.link(RichText::new(*title).size(12.5)).clicked() { super::tune::sh::open(&coach::yt(q)); } }
                });
            }
        });
    }
    let _ = t;
}
