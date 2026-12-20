// Party (port of ui/party.js + src/party.js): up to 5 players share an invite code, see who's in from the nav dock,
// stand beside you on the Play page, and follow the leader into the game when they press Play. Signalling is the
// web Orbit's sealed relay messages, so native and web players can share a party. Voice chat (WebRTC in the web
// window) is not in native yet: native members show as "mic off" to everyone.
// Test hooks: ORBIT_PARTY=open (popover open), ORBIT_PARTY=demo (a fake 3-player party: no relay, no files).
mod relay;

use crate::kit::*;
use crate::App;
use eframe::egui::{self, Align2, Color32, CornerRadius, FontId, Margin, Pos2, Rect, RichText, Sense, Stroke, pos2, vec2};
use serde_json::{Value, json};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

const MAX: usize = 5;
const BEAT: f64 = 15.0;
const GONE: f64 = 45.0;

#[derive(Clone, Default)]
struct Member { id: String, name: String, uuid: String, skin: String, slim: bool, tier: String, since: i64, seen: f64, muted: bool, deaf: bool }

#[derive(Default)]
pub(crate) struct Party {
    started: bool,
    open: bool,
    code: String,
    id: String,
    since: i64,
    created: bool,
    relay_up: bool,
    members: Vec<Member>,
    inbox: Arc<Mutex<Vec<Value>>>,
    stop: Option<Arc<AtomicBool>>,
    input: String,
    err: String,
    last_play: Option<(String, String)>,
    leader: String,
    beat_at: f64,
    follow: Option<bool>,
    copied_at: f64,
    sent_state: String,
    demo: bool,
    dock: Option<Rect>,
    skins: std::collections::HashMap<String, Option<egui::TextureHandle>>, // skin url -> texture (lineup)
    skin_rx: Arc<Mutex<Vec<(String, Option<image::RgbaImage>)>>>,
}

fn rid() -> String { super::support::chat::random::<8>().iter().map(|b| format!("{b:02x}")).collect() }
fn is_id(s: &str) -> bool { s.len() == 16 && s.bytes().all(|b| b.is_ascii_hexdigit() && !b.is_ascii_uppercase()) }
fn skin_ok(s: &str) -> bool {
    s.strip_prefix("https://textures.minecraft.net/texture/").is_some_and(|h| (16..=96).contains(&h.len()) && h.bytes().all(|b| b.is_ascii_hexdigit()))
}
fn uuid_ok(s: &str) -> bool { (s.len() == 32 && s.bytes().all(|b| b.is_ascii_hexdigit())) || (s.len() == 36 && s.bytes().all(|b| b.is_ascii_hexdigit() || b == b'-')) }
/// Everything a peer says about itself is untrusted (web `clean`).
fn clean(m: &Value, id: &str, now: f64) -> Member {
    let name: String = m["name"].as_str().unwrap_or("").chars().filter(|c| c.is_ascii_alphanumeric() || " _.-".contains(*c)).take(16).collect();
    let tier = m["tier"].as_str().unwrap_or("");
    let tier_ok = (2..=4).contains(&tier.len()) && tier.chars().take_while(|c| c.is_ascii_uppercase()).count() >= 1 && tier.chars().skip_while(|c| c.is_ascii_uppercase()).all(|c| c.is_ascii_digit()) && tier.chars().filter(|c| c.is_ascii_digit()).count() <= 1 && tier.chars().filter(|c| c.is_ascii_uppercase()).count() <= 3;
    Member {
        id: id.into(), name: if name.is_empty() { "Player".into() } else { name },
        uuid: m["uuid"].as_str().filter(|u| uuid_ok(u)).unwrap_or("").into(),
        skin: m["skin"].as_str().filter(|s| skin_ok(s)).unwrap_or("").into(),
        slim: m["slim"].as_bool().unwrap_or(false), tier: if tier_ok { tier.into() } else { String::new() },
        since: m["since"].as_i64().unwrap_or_else(crate::auth::now_ms), seen: now, muted: false, deaf: false,
    }
}

/// You, as the party sees you (web `me()`).
fn me(app: &App) -> Value {
    let acc = app.account();
    let offline = app.offline || acc.is_none();
    let p = acc.as_ref().map(|a| a["profile"].clone()).unwrap_or(Value::Null);
    let off = app.settings["offlineName"].as_str().unwrap_or("");
    let tier = app.ranked["sr"].as_i64().map(super::play::players::tier).unwrap_or("");
    json!({
        "name": if offline { if off.is_empty() { "Player" } else { off } } else { p["name"].as_str().unwrap_or("Player") },
        "uuid": if offline { "" } else { p["id"].as_str().unwrap_or("") },
        "skin": if offline { "" } else { p["skinUrl"].as_str().unwrap_or("") },
        "slim": !offline && p["slim"] == true, "tier": tier,
    })
}

pub(crate) fn in_party(app: &mut App) -> bool { !st(app).code.is_empty() }
fn st(app: &mut App) -> &mut Party { app.state::<Party>() }

/// Everyone, sorted by time in the party: the first is the leader (the same on every PC).
fn roster(app: &App, p: &Party) -> Vec<(Member, bool)> {
    let m = me(app);
    let mut r = vec![(Member { id: p.id.clone(), name: m["name"].as_str().unwrap_or("Player").into(), uuid: m["uuid"].as_str().unwrap_or("").into(), skin: m["skin"].as_str().unwrap_or("").into(),
        slim: m["slim"] == true, tier: m["tier"].as_str().unwrap_or("").into(), since: p.since, seen: 0.0, muted: true, deaf: false }, true)];
    r.extend(p.members.iter().cloned().map(|x| (x, false)));
    r.sort_by(|a, b| a.0.since.cmp(&b.0.since).then(a.0.id.cmp(&b.0.id)));
    r
}

fn send(app: &mut App, mut msg: Value) {
    let p = st(app);
    if p.code.is_empty() || p.demo { return; }
    msg["f"] = p.id.clone().into();
    let (topic, key) = (relay::topic_of(&p.code), relay::key_of(&p.code));
    let sh = app.shared.clone();
    std::thread::spawn(move || if let Err(e) = relay::send(&topic, &key, &msg) { crate::push_log(&sh, format!("[Orbit] party send failed: {e}")); });
}
fn hello(app: &mut App, to: Option<&str>, ask: bool) {
    let mut m = me(app);
    m["t"] = "hello".into();
    m["since"] = st(app).since.into();
    if let Some(to) = to { m["to"] = to.into(); }
    if ask { m["ask"] = 1.into(); }
    send(app, m);
}
fn send_state(app: &mut App) { send(app, json!({ "t": "state", "muted": true, "deaf": false })); } // no voice in native: always mic off

fn enter(app: &mut App, ctx: &egui::Context, code: &str) {
    let code = if code.is_empty() { relay::new_code() } else {
        match relay::normalize(code) { Ok(c) => c, Err(e) => { st(app).err = e; return; } }
    };
    leave(app);
    let p = st(app);
    let stop = Arc::new(AtomicBool::new(false));
    p.created = p.input.trim().is_empty();
    (p.code, p.id, p.since, p.err, p.last_play, p.relay_up, p.stop) = (code.clone(), rid(), crate::auth::now_ms(), String::new(), None, false, Some(stop.clone()));
    p.input.clear();
    relay::listen(relay::topic_of(&code), relay::key_of(&code), p.inbox.clone(), stop, ctx.clone());
}

fn leave(app: &mut App) {
    if st(app).code.is_empty() { return; }
    send(app, json!({ "t": "leave" }));
    let demo = st(app).demo;
    let p = st(app);
    if let Some(s) = p.stop.take() { s.store(true, Ordering::SeqCst); }
    (p.code, p.id, p.members, p.sent_state, p.last_play, p.relay_up, p.leader, p.demo) = (String::new(), String::new(), vec![], String::new(), None, false, String::new(), false);
    p.inbox.lock().unwrap().clear();
    if !demo { write_file(app, &json!({ "v": 1, "members": [] })); }
}

/// The in-game agent draws the party on the title/multiplayer screens from <instance>/config/orbit/party.json.
fn write_file(app: &App, v: &Value) {
    let f = app.paths.instance.join("config").join("orbit").join("party.json");
    let _ = std::fs::create_dir_all(f.parent().unwrap());
    let tmp = f.with_extension("json.tmp");
    if std::fs::write(&tmp, v.to_string()).is_ok() { let _ = std::fs::rename(&tmp, &f); }
}
fn push_state(app: &mut App, force: bool) {
    let p = std::mem::take(st(app));
    if !p.code.is_empty() && !p.demo {
        let r = roster(app, &p);
        let lead = r[0].0.id.clone();
        let members: Vec<Value> = r.iter().take(MAX).map(|(m, me)| json!({ "id": m.id, "name": m.name, "uuid": m.uuid, "skin": m.skin, "slim": m.slim, "leader": m.id == lead, "me": me,
            "muted": if *me { true } else { m.muted || m.deaf }, "speaking": false })).collect();
        let snap = Value::Array(members.clone()).to_string();
        if force || snap != p.sent_state {
            write_file(app, &json!({ "v": 1, "updated": crate::auth::now_ms(), "code": p.code, "members": members }));
            *st(app) = Party { sent_state: snap, ..p };
            return;
        }
    }
    *st(app) = p;
}

/// The leader pressed Play (prelaunch::press): the party follows into the same server.
pub(crate) fn on_play(app: &mut App) {
    let p = std::mem::take(st(app));
    let lead = !p.code.is_empty() && !p.members.is_empty() && roster(app, &p)[0].1;
    *st(app) = p;
    if lead { let s = app.server.clone(); send(app, json!({ "t": "play", "server": s })); }
}

fn server_ok(s: &str) -> bool {
    let (host, port) = match s.rsplit_once(':') { Some((h, p)) => (h, Some(p)), None => (s, None) };
    !host.is_empty() && host.len() <= 253 && host.chars().all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '-') && port.is_none_or(|p| (1..=5).contains(&p.len()) && p.chars().all(|c| c.is_ascii_digit()))
}

fn on_message(app: &mut App, ctx: &egui::Context, msg: Value, now: f64) {
    if msg["t"] == "relay" {
        let was = st(app).relay_up;
        st(app).relay_up = msg["up"] == true;
        if st(app).relay_up && !was && !st(app).code.is_empty() { hello(app, None, false); send_state(app); }
        return;
    }
    let f = msg["f"].as_str().unwrap_or("").to_string();
    let (code, myid) = (st(app).code.clone(), st(app).id.clone());
    if code.is_empty() || !is_id(&f) || f == myid { return; }
    if msg["to"].as_str().is_some_and(|t| t != myid) { return; }
    let idx = st(app).members.iter().position(|m| m.id == f);
    match msg["t"].as_str().unwrap_or("") {
        "leave" => if let Some(i) = idx { let m = st(app).members.remove(i); app.toast(format!("{} left the party.", m.name)); },
        "hello" => {
            let info = clean(&msg, &f, now);
            match idx {
                None => {
                    let p = std::mem::take(st(app));
                    let rank = roster(app, &p).iter().filter(|(x, _)| x.since < info.since || (x.since == info.since && x.id < f)).count();
                    let joined = info.since > p.since;
                    *st(app) = p;
                    if rank >= MAX { return; } // the party is full: they'll see it and leave
                    if joined { app.toast(format!("{} joined the party.", info.name)); }
                    st(app).members.push(info);
                }
                Some(i) => { let m = &mut st(app).members[i]; let (mu, de) = (m.muted, m.deaf); *m = Member { muted: mu, deaf: de, ..info }; }
            }
            if msg.get("to").is_none() || msg.get("ask").is_some() { hello(app, Some(&f), false); }
            let p = std::mem::take(st(app));
            let full = roster(app, &p).iter().position(|x| x.1).unwrap_or(0) >= MAX;
            *st(app) = p;
            if full { leave(app); st(app).err = "That party is full (5 players).".into(); }
        }
        t => {
            let Some(i) = idx else { hello(app, Some(&f), true); return }; // someone we missed: ask who they are
            st(app).members[i].seen = now;
            match t {
                "state" => { let m = &mut st(app).members[i]; m.muted = msg["muted"] == true; m.deaf = msg["deaf"] == true; }
                "play" => {
                    let p = std::mem::take(st(app));
                    let lead = roster(app, &p)[0].0.id.clone();
                    *st(app) = p;
                    if f != lead { return; }
                    let server = msg["server"].as_str().filter(|s| server_ok(s)).unwrap_or("").to_string();
                    let name = st(app).members[i].name.clone();
                    app.toast(format!("{name} is joining {}.", if server.is_empty() { "the main menu" } else { &server }));
                    st(app).last_play = Some((name, server.clone()));
                    if st(app).follow.unwrap_or(app.settings["partyFollow"] != false) && !app.busy() {
                        app.server = server;
                        super::play::prelaunch::press(app, ctx);
                    }
                }
                _ => {} // offer / answer / ice: voice, web only
            }
        }
    }
}

fn demo(app: &mut App) {
    let p = st(app);
    let now = crate::auth::now_ms();
    (p.demo, p.code, p.id, p.since, p.relay_up, p.created) = (true, "ORB-7KQ2X-M4PZT".into(), "ffffffffffffff01".into(), now, true, true);
    p.members = vec![
        Member { id: "0000000000000a01".into(), name: "Frostbyte".into(), tier: "HT3".into(), since: now - 600_000, seen: f64::MAX, ..Default::default() },
        Member { id: "0000000000000a02".into(), name: "Kai_".into(), since: now - 60_000, seen: f64::MAX, muted: true, ..Default::default() },
    ];
    p.last_play = Some(("Frostbyte".into(), "play.orbitpvp.net".into()));
}

/// Every frame (main): relay messages, heartbeat, dropping the silent, party.json.
pub(crate) fn tick(app: &mut App, ctx: &egui::Context) {
    let now = ctx.input(|i| i.time);
    if !st(app).started {
        st(app).started = true;
        match std::env::var("ORBIT_PARTY").as_deref() { Ok("open") => st(app).open = true, Ok("demo") => { demo(app); st(app).open = true; } _ => {} }
    }
    let msgs: Vec<Value> = std::mem::take(&mut *st(app).inbox.lock().unwrap());
    for m in msgs { on_message(app, ctx, m, now); }
    if st(app).code.is_empty() { return; }
    // heartbeat + drop anyone silent for 45 s
    let gone: Vec<String> = st(app).members.iter().filter(|m| now - m.seen > GONE).map(|m| m.name.clone()).collect();
    if !gone.is_empty() { st(app).members.retain(|m| now - m.seen <= GONE); for n in gone { app.toast(format!("{n} lost connection.")); } }
    if now - st(app).beat_at >= BEAT - 0.5 { st(app).beat_at = now; send_state(app); push_state(app, true); } else { push_state(app, false); }
    // leader changes
    let p = std::mem::take(st(app));
    let lead = roster(app, &p)[0].0.clone();
    let was = p.leader.clone();
    let gone_leader = !was.is_empty() && was != lead.id && was != p.id && !p.members.iter().any(|m| m.id == was);
    *st(app) = Party { leader: lead.id.clone(), ..p };
    let myid = st(app).id.clone();
    if gone_leader { app.toast(if lead.id == myid { "You are the party leader now.".to_string() } else { format!("{} is the party leader now.", lead.name) }); }
    ctx.request_repaint_after(std::time::Duration::from_secs(5));
}

// ------------------------------------------------------------------ drawing

/// The web's line icons (24x24 viewBox), drawn with strokes.
fn icon(p: &egui::Painter, c: Pos2, s: f32, which: &str, col: Color32) {
    let k = s / 24.0;
    let at = |x: f32, y: f32| c + vec2((x - 12.0) * k, (y - 12.0) * k);
    let st = Stroke::new(1.8 * k.max(0.6), col);
    let arc = |cx: f32, cy: f32, r: f32, a0: f32, a1: f32| egui::Shape::line((0..=16).map(|i| { let a = a0 + (a1 - a0) * i as f32 / 16.0; at(cx + r * a.cos(), cy + r * a.sin()) }).collect(), st);
    use std::f32::consts::PI;
    match which {
        "party" => {
            p.add(arc(9.5, 7.5, 3.5, 0.0, 2.0 * PI));
            p.add(arc(9.5, 18.5, 6.5, PI, 2.0 * PI));
            p.line_segment([at(3.0, 18.5), at(3.0, 20.0)], st); p.line_segment([at(16.0, 18.5), at(16.0, 20.0)], st);
            p.add(arc(15.5, 7.5, 3.5, -PI / 2.0, PI / 2.0));
            p.add(arc(18.0, 18.5, 3.0, -PI / 2.0, 0.0)); p.line_segment([at(21.0, 18.5), at(21.0, 20.0)], st);
        }
        "micoff" | "mic" => {
            p.rect_stroke(Rect::from_min_max(at(9.0, 3.0), at(15.0, 15.0)), CornerRadius::same((3.0 * k) as u8), st, egui::StrokeKind::Middle);
            p.add(arc(12.0, 11.0, 7.0, 0.0, PI));
            p.line_segment([at(12.0, 18.0), at(12.0, 21.0)], st);
            if which == "micoff" { p.line_segment([at(4.0, 4.0), at(20.0, 20.0)], st); }
        }
        "crown" => {
            let pts = [(4.0, 8.0), (8.0, 12.0), (12.0, 6.0), (16.0, 12.0), (20.0, 8.0), (18.5, 18.0), (5.5, 18.0)].map(|(x, y)| at(x, y)).to_vec();
            p.add(egui::Shape::convex_polygon(vec![at(5.5, 18.0), at(4.0, 8.0), at(8.0, 12.0), at(12.0, 6.0), at(16.0, 12.0), at(20.0, 8.0), at(18.5, 18.0)], Color32::from_rgba_unmultiplied(242, 193, 78, 60), Stroke::NONE));
            p.add(egui::Shape::closed_line(pts, Stroke::new(1.6 * k.max(0.6), Color32::from_rgb(242, 193, 78))));
        }
        "copy" => {
            p.rect_stroke(Rect::from_min_max(at(9.0, 9.0), at(20.0, 20.0)), CornerRadius::same(1), st, egui::StrokeKind::Middle);
            p.add(egui::Shape::line(vec![at(5.0, 15.0), at(4.0, 15.0), at(4.0, 4.0), at(15.0, 4.0), at(15.0, 5.0)], st));
        }
        "leave" => {
            p.add(egui::Shape::line(vec![at(14.0, 4.0), at(19.0, 4.0), at(19.0, 20.0), at(14.0, 20.0)], st));
            p.add(egui::Shape::line(vec![at(10.0, 16.0), at(6.0, 12.0), at(10.0, 8.0)], st));
            p.line_segment([at(6.0, 12.0), at(16.0, 12.0)], st);
        }
        _ => {}
    }
}

fn face_url(m: &Member) -> String { format!("https://mc-heads.net/avatar/{}/64", if m.uuid.is_empty() { &m.name } else { &m.uuid }) }
fn face(app: &mut App, ctx: &egui::Context, p: &egui::Painter, r: Rect, m: &Member, radius: u8) {
    p.rect_filled(r, CornerRadius::same(radius), Color32::from_rgb(26, 27, 32));
    let data = app.paths.data.clone();
    if let Some(t) = app.state::<super::games::img::Images>().get(ctx, &data, &face_url(m), 64) {
        p.add(egui::epaint::RectShape::filled(r, CornerRadius::same(radius), Color32::WHITE).with_texture(t.id(), Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0))));
    }
}

/// The nav button (left of your avatar). Call inside the nav's right-to-left row.
pub(crate) fn dock(app: &mut App, ui: &mut egui::Ui) {
    let ctx = ui.ctx().clone();
    let inp = !st(app).code.is_empty();
    let p0 = std::mem::take(st(app));
    let r = if inp { roster(app, &p0) } else { vec![] };
    *st(app) = p0;
    // the nav is tight at 1200 px: drop the mic icon, then faces, then the count / label until it fits beside "More"
    let room = ui.available_width() - 14.0;
    let wf = |k: usize, count: bool, mic: bool| 5.0 + 26.0 + (k as f32 - 1.0) * 17.0 + if count { 13.0 + 26.0 } else { 0.0 } + if mic { 27.0 } else { 0.0 } + if count || mic { 12.0 } else { 5.0 };
    let n = r.len().min(MAX).max(1);
    let (k, count, mic, label) = if !inp { (0, false, false, room >= 87.0) } else {
        [(n, true, true), (n, true, false)].into_iter().chain((1..n).rev().map(|k| (k, true, false))).chain([(1, false, false)])
            .find(|v| wf(v.0, v.1, v.2) <= room).map(|v| (v.0, v.1, v.2, true)).unwrap_or((1, false, false, true))
    };
    let w = if inp { wf(k, count, mic) } else if label { 87.0 } else { 38.0 };
    let (rect, resp) = ui.allocate_exact_size(vec2(w, 38.0), Sense::click());
    let open = st(app).open;
    let h = ctx.animate_bool_with_time(resp.id, resp.hovered() || open, 0.18);
    let p = ui.painter().clone();
    p.rect_filled(rect, CornerRadius::same(19), Color32::from_rgba_unmultiplied(10 + (8.0 * h) as u8, 10 + (8.0 * h) as u8, 14 + (10.0 * h) as u8, 153 + (31.0 * h) as u8));
    p.rect_stroke(rect, CornerRadius::same(19), Stroke::new(1.0, Color32::from_white_alpha((18.0 + 28.0 * h) as u8)), egui::StrokeKind::Inside);
    if inp {
        let mut x = rect.left() + 5.0;
        for (m, _) in r.iter().take(k) {
            let fr = Rect::from_min_size(pos2(x, rect.center().y - 13.0), vec2(26.0, 26.0));
            p.rect_filled(fr.expand(2.0), CornerRadius::same(9), Color32::from_rgb(13, 13, 17));
            face(app, &ctx, &p, fr, m, 7);
            x += 17.0;
        }
        let gx = x + 9.0 + 4.0;
        let mut end = gx;
        if count {
            let g = p.layout_no_wrap(format!("{}/{MAX}", r.len()), FontId::proportional(13.0), MUTED);
            end += g.size().x;
            p.galley(pos2(gx, rect.center().y - g.size().y / 2.0), g, MUTED);
        }
        if mic { icon(&p, pos2(end + 15.0, rect.center().y), 15.0, "micoff", MUTED); }
    } else if label {
        icon(&p, pos2(rect.left() + 12.0 + 8.5, rect.center().y), 17.0, "party", TEXT);
        p.text(pos2(rect.left() + 12.0 + 17.0 + 8.0, rect.center().y), Align2::LEFT_CENTER, "Party", FontId::proportional(13.0), TEXT);
    } else {
        icon(&p, rect.center(), 17.0, "party", TEXT);
    }
    let resp = resp.on_hover_text("Party");
    if resp.clicked() { st(app).open = !open; app.account_menu = false; app.more_menu = false; }
    st(app).dock = Some(rect);
}

/// The popover under the dock (web .pd-pop, 340 wide).
pub(crate) fn popup(app: &mut App, ctx: &egui::Context) {
    if !st(app).open { return; }
    let Some(dock) = st(app).dock else { return };
    let now = ctx.input(|i| i.time);
    let mut close = false;
    let a = ctx.animate_bool_with_time(egui::Id::unique("pd-pop-anim"), true, if app.motion() { 0.18 } else { 0.0 });
    let area = egui::Area::new(egui::Id::unique("pd-pop")).order(egui::Order::Foreground).fixed_pos(pos2(dock.right() - 340.0, dock.bottom() + 10.0 - (1.0 - a) * 6.0)).show(ctx, |ui| {
        ui.multiply_opacity(a);
        egui::Frame::new().fill(Color32::from_rgba_unmultiplied(13, 13, 17, 240)).stroke(Stroke::new(1.0, Color32::from_white_alpha(18))).corner_radius(CornerRadius::same(14)).inner_margin(Margin::same(16))
            .shadow(egui::Shadow { offset: [0, 24], blur: 60, spread: 0, color: Color32::from_black_alpha(170) })
            .show(ui, |ui| { ui.set_width(308.0); ui.spacing_mut().item_spacing.y = 12.0; body(app, ui, now); });
    });
    // outside click / Escape closes (web pointerdown outside the dock)
    let clicked_out = ctx.input(|i| i.pointer.any_pressed()) && ctx.pointer_interact_pos().is_some_and(|p| !area.response.rect.contains(p) && !dock.contains(p));
    if clicked_out || ctx.input(|i| i.key_pressed(egui::Key::Escape)) { close = true; }
    if close { st(app).open = false; }
}

fn title_row(ui: &mut egui::Ui, title: &str, n: Option<String>, hint: &str, right: impl FnOnce(&mut egui::Ui) -> bool) -> bool {
    let mut hit = false;
    ui.horizontal_top(|ui| {
        ui.vertical(|ui| {
            ui.spacing_mut().item_spacing.y = 3.0;
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = 6.0;
                ui.label(RichText::new(title).font(display(18.0)).color(TEXT));
                if let Some(n) = n { ui.label(RichText::new(n).size(13.0).strong().color(DIM)); }
            });
            ui.label(RichText::new(hint).size(12.0).color(Color32::from_white_alpha(148)));
        });
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Min), |ui| hit = right(ui));
    });
    hit
}

/// A small bordered button with a drawn icon (web .pd-leave / .pd-copy).
fn icon_btn(ui: &mut egui::Ui, ic: &str, label: &str, filled: bool, done: bool) -> bool {
    let g = ui.painter().layout_no_wrap(label.into(), FontId::proportional(12.0), TEXT);
    let (r, resp) = ui.allocate_exact_size(vec2(10.0 + 14.0 + 6.0 + g.size().x + 12.0, if filled { 32.0 } else { 30.0 }), Sense::click());
    let h = ui.ctx().animate_bool_with_time(resp.id, resp.hovered(), 0.15);
    let p = ui.painter();
    let fill = if done { Color32::from_white_alpha(40) } else if filled { Color32::from_white_alpha((20.0 + 16.0 * h) as u8) } else { Color32::from_white_alpha((10.0 * h) as u8) };
    p.rect_filled(r, CornerRadius::same(8), fill);
    p.rect_stroke(r, CornerRadius::same(8), Stroke::new(1.0, Color32::from_white_alpha((20.0 + 40.0 * h) as u8)), egui::StrokeKind::Inside);
    let col = if filled || h > 0.5 { TEXT } else { Color32::from_white_alpha(178) };
    icon(p, pos2(r.left() + 10.0 + 7.0, r.center().y), 14.0, ic, col);
    p.galley(pos2(r.left() + 30.0, r.center().y - g.size().y / 2.0), g, col);
    resp.clicked()
}

fn body(app: &mut App, ui: &mut egui::Ui, now: f64) {
    let ctx = ui.ctx().clone();
    if st(app).code.is_empty() {
        title_row(ui, "Party", None, "Play together with up to 4 friends.", |_| false);
        let w = ui.available_width();
        if candy_button(ui, "Create party", vec2(w, 42.0)).clicked() { enter(app, &ctx, ""); }
        // "or join with a code"
        let (r, _) = ui.allocate_exact_size(vec2(w, 14.0), Sense::hover());
        let g = ui.painter().layout_no_wrap("or join with a code".into(), FontId::proportional(12.0), Color32::from_white_alpha(115));
        let gx = r.center().x - g.size().x / 2.0;
        ui.painter().line_segment([pos2(r.left(), r.center().y), pos2(gx - 10.0, r.center().y)], Stroke::new(1.0, Color32::from_white_alpha(18)));
        ui.painter().line_segment([pos2(gx + g.size().x + 10.0, r.center().y), pos2(r.right(), r.center().y)], Stroke::new(1.0, Color32::from_white_alpha(18)));
        ui.painter().galley(pos2(gx, r.center().y - g.size().y / 2.0), g, Color32::from_white_alpha(115));
        let mut go = false;
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing.x = 8.0;
            let p = st(app);
            let resp = egui::Frame::new().fill(Color32::from_white_alpha(10)).stroke(Stroke::new(1.0, Color32::from_white_alpha(20))).corner_radius(CornerRadius::same(10)).inner_margin(Margin::symmetric(12, 10))
                .show(ui, |ui| ui.add(egui::TextEdit::singleline(&mut p.input).hint_text(RichText::new("ORB-XXXXX-XXXXX").color(Color32::from_white_alpha(70))).font(FontId::monospace(14.0)).char_limit(20).frame(egui::Frame::NONE).desired_width(w - 24.0 - 70.0 - 8.0))).inner;
            if resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) { go = true; }
            p.input = p.input.to_uppercase();
            let (r, b) = ui.allocate_exact_size(vec2(70.0, 40.0), Sense::click());
            ui.painter().rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha(if b.hovered() { 33 } else { 20 }));
            ui.painter().rect_stroke(r, CornerRadius::same(10), Stroke::new(1.0, Color32::from_white_alpha(20)), egui::StrokeKind::Inside);
            ui.painter().text(r.center(), Align2::CENTER_CENTER, "Join", FontId::proportional(13.0), TEXT);
            if b.clicked() { go = true; }
        });
        if go { let c = st(app).input.trim().to_string(); if c.is_empty() { st(app).err = "Paste the code a friend sent you first.".into(); } else { enter(app, &ctx, &c); } }
        err_box(ui, &st(app).err.clone());
        return;
    }
    let p0 = std::mem::take(st(app));
    let r = roster(app, &p0);
    *st(app) = p0;
    let lead = r[0].0.id.clone();
    let i_lead = r[0].1;
    let hint = if !st(app).relay_up { "Connecting to the relay...".to_string() } else if i_lead { "You lead: when you press Play, the party follows.".into() } else { format!("{} leads the party.", r[0].0.name) };
    if title_row(ui, "Party", Some(format!("{}/{MAX}", r.len())), &hint, |ui| icon_btn(ui, "leave", "Leave", false, false)) { leave(app); return; }
    // invite code + copy
    let copied = now - st(app).copied_at < 1.4;
    egui::Frame::new().fill(Color32::from_white_alpha(9)).stroke(Stroke::new(1.0, Color32::from_white_alpha(15))).corner_radius(CornerRadius::same(10)).inner_margin(Margin { left: 12, right: 10, top: 10, bottom: 10 }).show(ui, |ui| {
        ui.set_width(ui.available_width());
        ui.horizontal(|ui| {
            ui.vertical(|ui| {
                ui.spacing_mut().item_spacing.y = 2.0;
                let spaced: String = "INVITE CODE".chars().flat_map(|c| [c, '\u{200A}']).collect();
                ui.label(RichText::new(spaced).size(11.5).strong().color(Color32::from_white_alpha(128)));
                let code: String = st(app).code.chars().flat_map(|c| [c, '\u{2009}']).collect();
                ui.label(RichText::new(code.trim_end()).size(18.0).strong().color(TEXT));
            });
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                if icon_btn(ui, "copy", if copied { "Copied" } else { "Copy" }, true, copied) { ui.ctx().copy_text(st(app).code.clone()); st(app).copied_at = now; }
            });
        });
    });
    if copied { ctx.request_repaint_after(std::time::Duration::from_millis(300)); }
    // members
    ui.vertical(|ui| {
        ui.spacing_mut().item_spacing.y = 2.0;
        for (m, me) in &r {
            let (row, resp) = ui.allocate_exact_size(vec2(ui.available_width(), 48.0), Sense::hover());
            let p = ui.painter().clone();
            if resp.hovered() { p.rect_filled(row.expand2(vec2(6.0, 0.0)), CornerRadius::same(10), Color32::from_white_alpha(8)); }
            let av = Rect::from_min_size(pos2(row.left(), row.center().y - 17.0), vec2(34.0, 34.0));
            face(app, &ctx, &p, av, m, 9);
            let mut x = av.right() + 11.0;
            let ny = row.center().y - 9.0;
            if m.id == lead { icon(&p, pos2(x + 7.0, ny), 14.0, "crown", TEXT); x += 20.0; }
            let ng = p.layout_no_wrap(m.name.clone(), FontId::proportional(13.5), TEXT);
            let nw = ng.size().x;
            p.galley(pos2(x, ny - ng.size().y / 2.0), ng, TEXT);
            x += nw + 6.0;
            if *me { p.text(pos2(x, ny), Align2::LEFT_CENTER, "You", FontId::proportional(12.0), Color32::from_white_alpha(115)); x += 30.0; }
            if !m.tier.is_empty() {
                let tg = p.layout_no_wrap(m.tier.clone(), FontId::proportional(11.5), Color32::from_rgb(14, 15, 18));
                let tr = Rect::from_min_size(pos2(x, ny - 8.0), vec2(tg.size().x + 10.0, 16.0));
                p.rect_filled(tr, CornerRadius::same(4), Color32::from_rgb(232, 236, 242));
                p.galley(tr.center() - tg.size() / 2.0, tg, Color32::from_rgb(14, 15, 18));
            }
            let sub = if *me { "Voice chat: web Orbit only for now" } else if m.deaf { "Deafened" } else if m.muted { "In party · mic off" } else { "In party" };
            p.text(pos2(av.right() + 11.0, row.center().y + 10.0), Align2::LEFT_CENTER, sub, FontId::proportional(12.0), Color32::from_white_alpha(128));
            if *me || m.muted || m.deaf { icon(&p, pos2(row.right() - 10.0, row.center().y), 16.0, "micoff", MUTED); }
        }
    });
    if r.len() == 1 {
        ui.vertical_centered(|ui| ui.label(RichText::new(if st(app).created { "Send the code to a friend. They paste it into Party > Join." } else { "Nobody here yet. Check the code with whoever sent it." }).size(12.0).color(Color32::from_white_alpha(128))));
    }
    if !i_lead {
        egui::Frame::new().fill(Color32::from_white_alpha(9)).stroke(Stroke::new(1.0, Color32::from_white_alpha(15))).corner_radius(CornerRadius::same(10)).inner_margin(Margin::symmetric(12, 10)).show(ui, |ui| {
            ui.set_width(ui.available_width());
            ui.horizontal(|ui| {
                ui.vertical(|ui| {
                    ui.spacing_mut().item_spacing.y = 2.0;
                    ui.label(RichText::new("Follow leader").size(13.0).strong().color(TEXT));
                    ui.label(RichText::new("Launch and join their server when they press Play").size(12.0).color(Color32::from_white_alpha(128)));
                });
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    let mut on = st(app).follow.unwrap_or(app.settings["partyFollow"] != false);
                    if switch(ui, &mut on) { st(app).follow = Some(on); app.settings["partyFollow"] = on.into(); app.persist(); }
                });
            });
        });
    }
    if let Some((who, server)) = st(app).last_play.clone() {
        let (row, _) = ui.allocate_exact_size(vec2(ui.available_width(), 18.0), Sense::hover());
        ui.painter().rect_filled(Rect::from_min_size(row.left_top(), vec2(2.0, row.height())), CornerRadius::same(1), ACCENT);
        ui.painter().text(pos2(row.left() + 10.0, row.center().y), Align2::LEFT_CENTER, format!("{who} joined {}", if server.is_empty() { "the main menu" } else { &server }), FontId::proportional(12.0), Color32::from_white_alpha(153));
    }
    err_box(ui, &st(app).err.clone());
}

fn err_box(ui: &mut egui::Ui, e: &str) {
    if e.is_empty() { return; }
    egui::Frame::new().fill(Color32::from_rgba_unmultiplied(240, 205, 140, 22)).stroke(Stroke::new(1.0, Color32::from_rgba_unmultiplied(240, 205, 140, 70))).corner_radius(CornerRadius::same(10)).inner_margin(Margin::symmetric(11, 9))
        .show(ui, |ui| { ui.set_width(ui.available_width()); ui.add(egui::Label::new(RichText::new(e).size(12.0).color(WARN)).wrap()); });
}

// ------------------------------------------------------------------ lineup beside your model (Play page)

/// Two members on your left, two on your right, ~70% of your height, on the same floor; name tags above.
/// `model` = your model's rect on the Play page. Draw before your own model so you stand in front.
pub(crate) fn lineup(app: &mut App, ui: &egui::Ui, model: Rect, col: Rect, t: f32) {
    if st(app).code.is_empty() { return; }
    let ctx = ui.ctx().clone();
    // skins arriving from the download threads
    let got: Vec<_> = std::mem::take(&mut *st(app).skin_rx.lock().unwrap());
    for (url, img) in got {
        let tex = img.map(|i| ctx.load_texture(format!("party-skin-{url}"), egui::ColorImage::from_rgba_unmultiplied([64, 64], i.as_raw()), egui::TextureOptions::NEAREST));
        st(app).skins.insert(url, tex);
    }
    let p0 = std::mem::take(st(app));
    let r = roster(app, &p0);
    *st(app) = p0;
    let lead = r[0].0.id.clone();
    let others: Vec<Member> = r.into_iter().filter(|x| !x.1).map(|x| x.0).take(MAX - 1).collect();
    let hh = model.height();
    let (h2, w2) = (hh * 0.7, hh * 0.35);
    let d1 = (hh * 0.32).max((hh * 0.44).min(col.width() / 2.0 - w2 / 2.0 + 24.0));
    let slots = [-d1, d1, -(d1 + w2 * 0.95), d1 + w2 * 0.95];
    let motion = app.motion();
    for (i, m) in others.iter().enumerate() {
        let key = if m.skin.is_empty() { String::new() } else { m.skin.clone() };
        if !key.is_empty() && !st(app).skins.contains_key(&key) {
            st(app).skins.insert(key.clone(), None);
            let (rx, c, url) = (st(app).skin_rx.clone(), ctx.clone(), key.clone());
            std::thread::spawn(move || {
                let img = crate::net::get_bytes(&url).ok().and_then(|b| crate::decode_skin(&b));
                rx.lock().unwrap().push((url, img)); c.request_repaint();
            });
        }
        let tex = st(app).skins.get(&key).cloned().flatten().map(|t| t.id()).or_else(|| steve(app, &ctx));
        let Some(tex) = tex else { continue };
        let cx = model.center().x + slots[i];
        let stage = Rect::from_min_max(pos2(cx - w2, model.bottom() - h2), pos2(cx + w2, model.bottom()));
        let p = ui.painter();
        p.add(egui::Shape::ellipse_filled(pos2(cx, stage.bottom() - 1.0), vec2(w2 * 0.6, h2 * 0.03), Color32::from_black_alpha(100)));
        let a = if motion { t + i as f32 * 1.3 } else { 0.0 };
        let mut rig = crate::skin::Rig::still(m.slim);
        rig.yaw = if slots[i] < 0.0 { 0.35 } else { -0.35 } + (a * 0.5).sin() * 0.04;
        rig.breathe = (a * 1.8).sin() * 0.12;
        let s = (a * 1.3).sin() * 0.07;
        rig.limbs = [(-s * 0.8, 0.0), (s * 0.8, 0.0), (s, 0.0), (-s, 0.0)];
        p.extend(crate::skin::draw(tex, stage, &rig).into_iter().map(egui::Shape::mesh));
        // name tag
        let g = p.layout_no_wrap(m.name.clone(), FontId::proportional(12.0), Color32::WHITE);
        let extra = if m.id == lead { 19.0 } else { 0.0 } + if m.muted || m.deaf { 19.0 } else { 0.0 };
        let tag = Rect::from_center_size(pos2(cx, stage.top() + h2 * 0.056 - 22.0), vec2(g.size().x + 18.0 + extra, 22.0));
        p.rect_filled(tag, CornerRadius::same(6), Color32::from_black_alpha(140));
        let mut x = tag.left() + 9.0;
        if m.id == lead { icon(p, pos2(x + 6.5, tag.center().y), 13.0, "crown", TEXT); x += 19.0; }
        p.galley(pos2(x, tag.center().y - g.size().y / 2.0), g.clone(), Color32::WHITE);
        if m.muted || m.deaf { icon(p, pos2(x + g.size().x + 12.5, tag.center().y), 13.0, "micoff", MUTED); }
    }
}

fn steve(app: &mut App, ctx: &egui::Context) -> Option<egui::TextureId> {
    let key = String::from("steve");
    if !st(app).skins.contains_key(&key) {
        let t = crate::decode_skin(crate::STEVE).map(|i| ctx.load_texture("party-steve", egui::ColorImage::from_rgba_unmultiplied([64, 64], i.as_raw()), egui::TextureOptions::NEAREST));
        st(app).skins.insert(key.clone(), t);
    }
    st(app).skins.get(&key).cloned().flatten().map(|t| t.id())
}

#[cfg(test)]
mod tests {
    #[test]
    fn untrusted_members_are_cleaned() {
        let m = super::clean(&serde_json::json!({ "name": "Ev<il>\"", "skin": "javascript:x", "uuid": "zz", "slim": true, "tier": "HT3", "since": 5 }), "abc", 0.0);
        assert_eq!((m.name.as_str(), m.skin.as_str(), m.uuid.as_str(), m.slim, m.tier.as_str(), m.since), ("Evil", "", "", true, "HT3", 5));
        assert_eq!(super::clean(&serde_json::json!({ "skin": "https://textures.minecraft.net/texture/0123456789abcdef0123" }), "a", 0.0).skin, "https://textures.minecraft.net/texture/0123456789abcdef0123");
        assert_eq!(super::clean(&serde_json::json!({ "tier": "<b>" }), "a", 0.0).tier, "");
        assert!(super::server_ok("play.orbit.net:25565") && super::server_ok("") == false && !super::server_ok("a b"));
        assert!(super::is_id("0123456789abcdef") && !super::is_id("0123456789ABCDEF"));
    }
}
