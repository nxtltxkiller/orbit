// Orbit Ranked, launcher side (ports of src/ranked.js, src/relay.js, src/coach.js and admin.js demoUsers).
// The game (agent/Ranked.java) keeps ~/.orbit/ranked.json; every Orbit player posts a signed "<uuid> sr2 <SR> <name>"
// on the public relay. This only READS the relay (never posts) and keeps first-seen key pins in memory
// (seeded from ~/.orbit/relay-pins, which the game and the web launcher write).
use base64::Engine;
use serde_json::Value;
use std::collections::HashMap;
use std::path::{Path, PathBuf};

pub const TIERS: [&str; 10] = ["LT5", "HT5", "LT4", "HT4", "LT3", "HT3", "LT2", "HT2", "LT1", "HT1"];
const TOPIC: &str = "orbit-fx-9d11c15fe764aad5fce5bff5";

pub fn tier_index(sr: i64) -> i64 { if sr < 1000 { -1 } else { ((sr - 1000) / 100).min(9) } }
pub fn tier_of(sr: i64) -> &'static str { let i = tier_index(sr); if i < 0 { "Unranked" } else { TIERS[i as usize] } }
pub fn kit_name(k: &str) -> String {
    match k { "sword" => "Sword", "axe" => "Axe", "uhc" => "UHC", "pot" => "Pot", "nethpot" => "NethPot", "smp" => "SMP", "crystal" => "Crystal", "mace" => "Mace", o => o }.to_string()
}

#[derive(Clone, Debug, PartialEq)]
pub struct Player { pub uuid: String, pub name: String, pub sr: i64, pub tier: &'static str, pub best: Option<(String, i64)>, pub at: i64, pub demo: bool }
#[derive(Clone, Debug)]
pub struct Kit { pub kit: String, pub sr: i64, pub w: i64, pub l: i64 }
#[derive(Clone, Debug)]
pub struct Match { pub t: i64, pub opp: String, pub win: bool, pub delta: i64, pub opp_sr: i64, pub src: String, pub counted: bool, pub why: String, pub server: String, pub perf: RoundPerf }
/// Connection and frame data the agent saved with the round (-1 = not recorded: older rounds, singleplayer ping).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct RoundPerf { pub ping: i64, pub jitter: i64, pub ping_max: i64, pub fps: i64, pub low1: i64, pub hitches: i64 }
impl RoundPerf {
    pub fn of(m: &Value) -> Self {
        let g = |k: &str| m[k].as_i64().unwrap_or(-1);
        RoundPerf { ping: g("ping"), jitter: g("jit"), ping_max: g("pingMax"), fps: g("fps"), low1: g("low1"), hitches: g("hitch") }
    }
    /// "42 ms ±3 · 1480 fps · 1% 410 · 2 hitches", only the parts that were recorded ("" for none).
    pub fn label(&self) -> String {
        let mut v = vec![];
        if self.ping >= 0 { v.push(if self.jitter >= 0 { format!("{} ms ±{}", self.ping, self.jitter) } else { format!("{} ms", self.ping) }); }
        if self.fps >= 0 { v.push(format!("{} fps", self.fps)); }
        if self.low1 >= 0 { v.push(format!("1% {}", self.low1)); }
        if self.hitches > 0 { v.push(format!("{} hitch{}", self.hitches, if self.hitches == 1 { "" } else { "es" })); }
        v.join(" · ")
    }
}

#[derive(Clone, Debug, Default)]
pub struct Ranked { pub sr: i64, pub wins: i64, pub losses: i64, pub play_min: f64, pub kits: Vec<Kit>, pub matches: Vec<Match>, pub board: Vec<Player>, pub offline: bool }

fn home() -> PathBuf { PathBuf::from(std::env::var("USERPROFILE").unwrap_or_default()).join(".orbit") }

/// Your own record (season 2: everyone starts Unranked at 800).
pub fn mine(file: &Path) -> Ranked {
    let j: Value = std::fs::read_to_string(file).ok().and_then(|t| serde_json::from_str(&t).ok()).filter(|j: &Value| j["season"] == 2).unwrap_or(Value::Null);
    let n = |v: &Value| v.as_f64().unwrap_or(0.0) as i64;
    let mut kits: Vec<Kit> = j["kits"].as_array().map(|a| a.iter().filter(|k| n(&k["w"]) + n(&k["l"]) > 0)
        .map(|k| Kit { kit: kit_name(k["k"].as_str().unwrap_or("?")), sr: n(&k["sr"]), w: n(&k["w"]), l: n(&k["l"]) }).collect()).unwrap_or_default();
    kits.sort_by(|a, b| b.sr.cmp(&a.sr));
    let all = j["matches"].as_array().cloned().unwrap_or_default();
    let matches = all.iter().rev().take(60).map(|m| Match {
        t: n(&m["t"]), opp: m["opp"].as_str().unwrap_or("?").into(), win: m["res"] == "W", delta: n(&m["delta"]), opp_sr: n(&m["oppSr"]),
        src: m["src"].as_str().unwrap_or("").into(), counted: m["counted"] == true, why: m["why"].as_str().unwrap_or("").into(), server: m["server"].as_str().unwrap_or("").into(),
        perf: RoundPerf::of(m),
    }).collect();
    let play_min = std::fs::read_to_string(file.with_file_name("playtime.json")).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()).and_then(|v| v["minutes"].as_f64()).unwrap_or(0.0);
    Ranked { sr: if j.is_null() { 800 } else { n(&j["sr"]) }, wins: n(&j["wins"]), losses: n(&j["losses"]), play_min, kits, matches, board: vec![], offline: false }
}

pub fn ranked_file() -> PathBuf { home().join("ranked.json") }

// ---------------------------------------------------------------- relay signatures (relay.js)
pub fn load_pins() -> HashMap<String, String> {
    let mut m = HashMap::new();
    for l in std::fs::read_to_string(home().join("relay-pins")).unwrap_or_default().lines() {
        let mut p = l.trim().split(' ');
        if let (Some(u), Some(k)) = (p.next(), p.next()) { m.entry(u.to_string()).or_insert_with(|| k.to_string()); }
    }
    m
}

const SPKI_ED25519: [u8; 12] = [0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00];
fn verify(payload: &str, spki_b64: &str, sig_b64: &str) -> bool {
    use ed25519_dalek::Verifier;
    let e = base64::engine::general_purpose::URL_SAFE_NO_PAD_INDIFFERENT;
    let (Ok(spki), Ok(sig)) = (e.decode(spki_b64), e.decode(sig_b64)) else { return false };
    if spki.len() != 44 || spki[..12] != SPKI_ED25519 { return false; }
    let Ok(key) = ed25519_dalek::VerifyingKey::from_bytes(spki[12..].try_into().unwrap()) else { return false };
    let Ok(sig) = ed25519_dalek::Signature::from_slice(&sig) else { return false };
    key.verify(payload.as_bytes(), &sig).is_ok()
}

/// The payload if the message may be trusted (relay.js open, pinned mode; pins stay in memory).
pub fn open(message: &str, pins: &mut HashMap<String, String>) -> Option<String> {
    let at = message.rfind(" ~");
    let payload = at.map_or(message, |a| &message[..a]);
    let uuid: String = payload.chars().take(32).collect();
    let Some(at) = at else { return (!pins.contains_key(&uuid)).then(|| payload.to_string()) };
    let ks: Vec<&str> = message[at + 2..].split(' ').collect();
    if ks.len() != 2 || !verify(payload, ks[0], ks[1]) { return None; }
    match pins.get(&uuid) {
        Some(k) if k != ks[0] => None,
        Some(_) => Some(payload.to_string()),
        None => { pins.insert(uuid, ks[0].to_string()); Some(payload.to_string()) }
    }
}

/// Newest SR per player from relay lines (ntfy JSON, one message per line), one row per UUID.
pub fn parse_board(text: &str, pins: &mut HashMap<String, String>) -> Vec<Player> {
    let mut msgs: Vec<(i64, String)> = text.lines().filter_map(|l| serde_json::from_str::<Value>(l).ok())
        .filter(|m| m["event"] == "message" && m["message"].is_string()).map(|m| (m["time"].as_i64().unwrap_or(0), m["message"].as_str().unwrap().to_string())).collect();
    msgs.sort_by_key(|m| m.0);
    let mut by: HashMap<String, Player> = HashMap::new();
    for (time, raw) in msgs {
        let Some(m) = open(&raw, pins) else { continue };
        let parts: Vec<&str> = m.split(' ').collect();
        if !(parts.len() == 4 || parts.len() == 5) || parts[1] != "sr2" { continue; }
        let (uuid, sr, name) = (parts[0], parts[2], parts[3]);
        if uuid.len() != 32 || !uuid.bytes().all(|c| c.is_ascii_digit() || (b'a'..=b'f').contains(&c)) { continue; }
        if sr.is_empty() || sr.len() > 5 || !sr.bytes().all(|c| c.is_ascii_digit()) { continue; }
        if name.is_empty() || name.len() > 16 || !name.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_') { continue; }
        let mut best: Option<(String, i64)> = None;
        if let Some(kits) = parts.get(4) {
            let ok = kits.split(',').all(|p| p.split_once(':').is_some_and(|(k, v)| !k.is_empty() && k.bytes().all(|c| c.is_ascii_lowercase()) && !v.is_empty() && v.len() <= 5 && v.bytes().all(|c| c.is_ascii_digit())));
            if !ok { continue; }
            for p in kits.split(',') { let (k, v) = p.split_once(':').unwrap(); let v: i64 = v.parse().unwrap_or(0); if best.as_ref().is_none_or(|b| v > b.1) { best = Some((kit_name(k), v)); } }
        }
        let sr: i64 = sr.parse().unwrap_or(0);
        if by.get(uuid).is_none_or(|p| p.at <= time) { by.insert(uuid.into(), Player { uuid: uuid.into(), name: name.into(), sr, tier: tier_of(sr), best, at: time, demo: false }); }
    }
    // one row per UUID: names aren't unique proof of identity, so a forged line can't replace someone else's row
    let mut v: Vec<Player> = by.into_values().collect();
    v.sort_by(|a, b| b.sr.cmp(&a.sr).then(a.name.cmp(&b.name)));
    v
}

/// Everything the page shows; `me` = (name, uuid). Network: one GET of the relay's last 12 hours.
pub fn state(me: Option<(String, String)>) -> Ranked {
    let mut s = mine(&ranked_file());
    let mut pins = load_pins();
    match crate::net::get_bytes(&format!("https://ntfy.sh/{TOPIC}/json?since=12h&poll=1")) {
        Ok(b) => s.board = parse_board(&String::from_utf8_lossy(&b), &mut pins),
        Err(_) => s.offline = true,
    }
    if let Some((name, uuid)) = me.filter(|m| !m.0.is_empty()) {
        let uuid = uuid.replace('-', "").to_ascii_lowercase();
        if !s.board.iter().any(|p| p.uuid == uuid) {
            s.board.push(Player { uuid, name, sr: s.sr, tier: tier_of(s.sr), best: None, at: 0, demo: false });
            s.board.sort_by(|a, b| b.sr.cmp(&a.sr));
        }
    }
    s
}

// ---------------------------------------------------------------- demo users (owner's PC only, never sent)
pub fn demo_users(n: usize) -> Vec<Player> {
    const A: [&str; 40] = ["Shadow", "Frost", "Blaze", "Void", "Night", "Crystal", "Storm", "Ember", "Toxic", "Lunar", "Nova", "Iron", "Ghost", "Pixel", "Neon", "Rogue", "Turbo", "Venom", "Arctic", "Solar",
        "Silent", "Lazy", "Crimson", "Sneaky", "Salty", "Cosmic", "Feral", "Mellow", "Rusty", "Wild", "Dark", "Swift", "Hollow", "Sour", "Rapid", "Quiet", "Grim", "Lucky", "Tiny", "Big"];
    const B: [&str; 40] = ["Wolf", "Slayer", "Ninja", "Tap", "Clutch", "Sniper", "King", "Fox", "Reaper", "Strafe", "Crit", "Combo", "Hawk", "Bolt", "Rush", "Trap", "Pearl", "Totem", "Blade", "Byte",
        "Panda", "Otter", "Duck", "Pickle", "Noodle", "Bean", "Toast", "Frog", "Mango", "Raven", "Viper", "Moth", "Badger", "Cobra", "Lynx", "Comet", "Golem", "Yeti", "Owl", "Shark"];
    const SOLO: [&str; 20] = ["vxpe", "Kaizen", "Tsukio", "zyphr", "Lumen", "Orrin", "Kyzo", "Jexx", "Nyrox", "Vexa", "Zenkai", "Rizo", "Kiraz", "Myst", "Sorrow", "Aster", "Crux", "Fenn", "Ilex", "Juno"];
    let mut s: u32 = 1234567;
    let mut rnd = move || { s = s.wrapping_mul(1664525).wrapping_add(1013904223); s as f64 / 4294967296.0 };
    fn pick<'a>(r: &mut impl FnMut() -> f64, a: &[&'a str]) -> &'a str { a[(r() * a.len() as f64) as usize] }
    let mut used = std::collections::HashSet::new();
    let mut out = vec![];
    while out.len() < n {
        let style = (rnd() * 9.0) as usize;
        let name: String = match style {
            0 => format!("{}{}", pick(&mut rnd, &A), pick(&mut rnd, &B)),
            1 => { let a = pick(&mut rnd, &A); let b = pick(&mut rnd, &B); format!("{a}{b}{}", (rnd() * 999.0) as u32) }
            2 => { let a = pick(&mut rnd, &A); let b = pick(&mut rnd, &B); format!("{a}_{b}").to_lowercase() }
            3 => { let a = pick(&mut rnd, &A); let b = pick(&mut rnd, &B); format!("x{a}{b}x") }
            4 => { let a = pick(&mut rnd, &SOLO); if rnd() < 0.5 { a.to_string() } else { format!("{a}{}", (rnd() * 99.0) as u32) } }
            5 => { let b = pick(&mut rnd, &B).to_lowercase(); let sep = pick(&mut rnd, &["_", "", "."]).replacen('.', "", 1); let t = pick(&mut rnd, &["pvp", "mc", "yt", "tv", "gg", "ez"]); format!("{b}{sep}{t}") }
            6 => { let a = pick(&mut rnd, &A); let b = pick(&mut rnd, &B); format!("Its{a}{b}") }
            7 => { let a = pick(&mut rnd, &A); let b = pick(&mut rnd, &SOLO); format!("{a}{b}") }
            _ => { let a = pick(&mut rnd, &SOLO).to_lowercase(); format!("{a}_{}", 2000 + (rnd() * 12.0) as u32) }
        };
        let name: String = name.chars().take(16).collect();
        if name.len() < 3 || !name.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_') || !used.insert(name.to_lowercase()) { continue; }
        let sr = (900.0 + rnd().powf(1.8) * 1200.0).round() as i64;
        out.push(Player { uuid: String::new(), name, sr, tier: tier_of(sr), best: None, at: 0, demo: true });
    }
    out
}

/// The web's 8x8 made-up face for a demo player (deterministic from the name), as RGB pixels.
pub fn demo_face(name: &str, salt: u32) -> [[u8; 3]; 64] {
    let mut h: u32 = 2166136261u32 ^ salt;
    for ch in name.encode_utf16() { h = (h ^ ch as u32).wrapping_mul(16777619); }
    let mut r = move || { h = (h ^ (h >> 15)).wrapping_mul(2246822507); h as f64 / 4294967296.0 };
    let hex = |s: &str| { let v = u32::from_str_radix(&s[1..], 16).unwrap(); [(v >> 16) as u8, (v >> 8) as u8, v as u8] };
    let skin_l = ["#F2C9A0", "#E0AC7E", "#C68A5C", "#9A6440", "#6E4528", "#FFDDC4"];
    let hair_l = ["#2A1C12", "#5A3A22", "#C8A048", "#1A1A1E", "#8A2A1A", "#E8E0D0", "#3A6AE0", "#C83AA0", "#3ACF6A"];
    let eyes_l = ["#3A6AE0", "#3A8A3A", "#4A2A1A", "#1A1A1E", "#8A3AE0", "#E03A3A"];
    let pickc = |r: &mut dyn FnMut() -> f64, l: &[&str]| hex(l[(r() * l.len() as f64) as usize]);
    let skin = pickc(&mut r, &skin_l); let hair = pickc(&mut r, &hair_l); let eye = pickc(&mut r, &eyes_l);
    let hair_rows = 1 + (r() * 3.0) as usize; let sides = r() < 0.6; let mask = r() < 0.12;
    let hat = if r() < 0.15 { Some(pickc(&mut r, &hair_l)) } else { None };
    let shade = |c: [u8; 3], k: f64| c.map(|v| (v as f64 * k).round().clamp(0.0, 255.0) as u8);
    let mut px = [skin; 64];
    let mut set = |x: usize, y: usize, c: [u8; 3]| if x < 8 && y < 8 { px[y * 8 + x] = c; };
    for y in 0..8 { set(0, y, shade(skin, 0.86)); set(7, y, shade(skin, 0.86)); }
    let style = (r() * 5.0) as usize;
    for y in 0..hair_rows { for x in 0..8 { set(x, y, hair); } }
    if style == 1 { for x in 1..7 { set(x, hair_rows, hair); } }
    if style == 2 { for x in 0..5 { set(x, hair_rows, hair); } for x in 0..2 { set(x, hair_rows + 1, hair); } }
    if style == 3 || sides { for y in 0..6 { set(0, y, hair); set(7, y, hair); } }
    if style == 4 { for x in (0..8).step_by(2) { set(x, hair_rows, hair); } }
    for _ in 0..3 { let x = 1 + (r() * 6.0) as usize; let y = (r() * hair_rows as f64) as usize; set(x, y, shade(hair, 1.35)); }
    let white = [255, 255, 255];
    set(1, 4, white); set(2, 4, white); set(5, 4, white); set(6, 4, white);
    set(2, 4, eye); set(5, 4, eye);
    if r() < 0.7 { let b = shade(hair, 0.8); set(1, 3, b); set(2, 3, b); set(5, 3, b); set(6, 3, b); }
    set(3, 5, shade(skin, 0.8)); set(4, 5, shade(skin, 0.8));
    let mouth = if r() < 0.5 { shade(skin, 0.62) } else { hex("#8A3A3A") }; set(3, 6, mouth); set(4, 6, mouth);
    if r() < 0.18 { let b = shade(hair, 0.9); for y in 6..8 { for x in 1..7 { set(x, y, b); } } set(3, 6, shade(skin, 0.62)); set(4, 6, shade(skin, 0.62)); }
    if r() < 0.14 { let d = hex("#16161A"); for x in 1..7 { set(x, 4, d); } set(3, 4, hex("#3A3A40")); set(4, 4, hex("#3A3A40")); }
    if mask { let c = if r() < 0.5 { hex("#1A1A1E") } else { hex("#2A6AE0") }; for y in 5..8 { for x in 0..8 { set(x, y, c); } } }
    if r() < 0.12 { let c = pickc(&mut r, &hair_l); for x in 0..8 { set(x, 2, c); } }
    if let Some(hc) = hat { for y in 0..2 { for x in 0..8 { set(x, y, hc); } } let b = shade(hc, 0.7); for x in 0..8 { set(x, 2, b); } }
    if r() < 0.1 { let hood = pickc(&mut r, &hair_l); for i in 0..8 { set(i, 0, hood); set(0, i, hood); set(7, i, hood); } }
    px
}

// ---------------------------------------------------------------- coach (coach.js): your own recorded fights only
#[allow(dead_code)]
pub struct Skill { pub id: &'static str, pub name: &'static str, pub unit: &'static str, pub target: f64, pub decimals: usize, pub what: &'static str, pub tip: &'static str, pub videos: &'static [(&'static str, &'static str)] }
pub const SKILLS: [Skill; 9] = [
    Skill { id: "aim", name: "Aim tracking", unit: "%", target: 55.0, decimals: 0, what: "Time your crosshair is on them when they are in reach.",
        tip: "Keep your crosshair on their chest, not their head: it is the biggest part of the hitbox. Lower your sensitivity a little and track with your arm, and practise on a strafing target (Orbit's AI bot in your practice world is perfect for this).",
        videos: &[("Minecraft PvP aim tracking tutorial", "minecraft pvp aim tracking tutorial"), ("Best sensitivity for Minecraft PvP", "best sensitivity minecraft pvp 1.21")] },
    Skill { id: "timing", name: "Hit timing", unit: "%", target: 80.0, decimals: 0, what: "Hits thrown with the cooldown at least 90% charged.",
        tip: "In 1.21 a half-charged hit does almost nothing. Click once per cooldown: sword about every 0.6 s, axe every 1 s. Watch Orbit's swing ring and only click when it is full.",
        videos: &[("1.21 PvP cooldown and hit timing", "minecraft 1.21 pvp cooldown timing tutorial"), ("Stop spam clicking in 1.9+ PvP", "minecraft 1.9 pvp stop spam clicking")] },
    Skill { id: "accuracy", name: "Click accuracy", unit: "%", target: 45.0, decimals: 0, what: "Clicks in range that actually landed a hit.",
        tip: "Every whiffed click resets nothing but your rhythm. Wait for them to step into reach, then click: fewer, cleaner clicks win trades.",
        videos: &[("Minecraft PvP spacing and reach", "minecraft pvp spacing reach tutorial 1.21")] },
    Skill { id: "crits", name: "Crits", unit: "%", target: 35.0, decimals: 0, what: "Hits that were critical (falling, not sprinting, fully charged).",
        tip: "Jump, and hit on the way down with a full cooldown: +50% damage. Crit when they are slowed or after you have taken their knockback; don't crit-jump into a fresh sprint hit.",
        videos: &[("How to crit in Minecraft 1.21 PvP", "how to crit minecraft 1.21 pvp tutorial"), ("Crit chaining / crit tapping", "minecraft crit tapping tutorial")] },
    Skill { id: "sprint", name: "Sprint hits (W-tap)", unit: "%", target: 30.0, decimals: 0, what: "Hits landed while sprinting, which deal the extra knockback.",
        tip: "A sprint hit knocks them back further and wins the next exchange. Release W (or tap S) right after each hit and press it again, so every hit is a fresh sprint hit.",
        videos: &[("W-tapping tutorial 1.21", "minecraft w tap tutorial 1.21"), ("S-tapping explained", "minecraft s tap pvp tutorial")] },
    Skill { id: "jr", name: "Jump resets", unit: "%", target: 50.0, decimals: 0, what: "Times you jumped within one tick of getting hit on the ground.",
        tip: "Jump the instant you get hit: it cancels much of the knockback, so you stay in range to hit back. Watch for the red hurt flash and press space with it; Orbit's Jump Resets HUD shows early/late.",
        videos: &[("Jump reset tutorial", "minecraft jump reset tutorial"), ("How to reduce knockback", "minecraft reduce knockback pvp tutorial")] },
    Skill { id: "strafe", name: "Strafing", unit: "%", target: 40.0, decimals: 0, what: "Close-range time spent moving sideways (A or D).",
        tip: "Standing still or walking straight in makes you easy to track. Strafe left and right in close range, and switch direction when they commit to a side.",
        videos: &[("Minecraft PvP strafing tutorial", "minecraft pvp strafing tutorial"), ("Movement tips for 1.21 PvP", "minecraft 1.21 pvp movement tips")] },
    Skill { id: "spacing", name: "Spacing", unit: " blocks", target: 2.7, decimals: 2, what: "Your average distance when you land a hit (3 is max reach).",
        tip: "Hitting from far out (2.7 to 3 blocks) means you hit them before they reach you. If this is low, you are walking into their hits: back off a step, then step in with a sprint hit.",
        videos: &[("Spacing and range control in PvP", "minecraft pvp spacing range control")] },
    Skill { id: "trade", name: "Trading", unit: "x", target: 1.2, decimals: 2, what: "Hits you landed for every hit you took.",
        tip: "Under 1 means they out-hit you. Most of it comes from the skills above: full-charged sprint hits first, jump resets on the hits you take, then crits when they are stunned.",
        videos: &[("How to win trades in Minecraft PvP", "minecraft pvp how to win trades combos")] },
];

#[derive(Clone, Copy, Default)]
pub struct Tick { d: f64, on: bool, lc: f64, k: i64, g: bool, vy: f64, sp: bool, atk: Option<f64>, hurt: bool }

#[derive(Clone, Default)]
pub struct Coach { pub values: Vec<Option<f64>>, pub scores: Vec<Option<f64>>, pub focus: Vec<usize>, pub strengths: Vec<usize>, pub fights: usize, pub seconds: i64, pub hits: i64, pub taken: i64 }

fn tick(o: &Value) -> Tick {
    let f = |k: &str| o[k].as_f64().unwrap_or(0.0);
    let b = |k: &str| o[k].as_bool().unwrap_or(false) || o[k].as_f64().is_some_and(|v| v != 0.0);
    Tick { d: f("d"), on: b("on"), lc: f("lc"), k: f("k") as i64, g: b("g"), vy: f("vy"), sp: b("sp"), atk: o["atk"].as_f64(), hurt: b("hurt") }
}

pub fn measure(fights: &[Vec<Tick>]) -> (Vec<Option<f64>>, i64, i64, i64) {
    let (mut in_reach, mut on_target, mut hits, mut charged, mut crits, mut sprint_hits, mut clicks, mut taken) = (0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0f64);
    let (mut ground_hurts, mut resets, mut close, mut strafing, mut reach_sum) = (0.0, 0.0, 0.0, 0.0, 0.0f64);
    for t in fights {
        for i in 0..t.len() {
            let x = &t[i];
            if x.d <= 3.2 { in_reach += 1.0; if x.on { on_target += 1.0; } clicks += x.lc; }
            if x.d <= 4.0 { close += 1.0; if x.k & 2 != 0 || x.k & 8 != 0 { strafing += 1.0; } }
            if let Some(atk) = x.atk {
                hits += 1.0; reach_sum += x.d;
                if atk >= 0.9 { charged += 1.0; }
                if atk >= 0.9 && !x.g && x.vy < 0.0 && !x.sp { crits += 1.0; }
                if x.sp { sprint_hits += 1.0; }
            }
            if x.hurt {
                taken += 1.0;
                if i > 0 && t[i - 1].g {
                    ground_hurts += 1.0;
                    let jump_at = |j: i64| j >= 0 && (j as usize) < t.len() && t[j as usize].k & 16 != 0 && !(j > 0 && t[j as usize - 1].k & 16 != 0);
                    let ii = i as i64;
                    if jump_at(ii - 1) || jump_at(ii) || jump_at(ii + 1) { resets += 1.0; }
                }
            }
        }
    }
    let pct = |a: f64, b: f64| if b > 0.0 { Some((a * 1000.0 / b).round() / 10.0) } else { None };
    let vals = vec![pct(on_target, in_reach), pct(charged, hits), pct(hits, clicks), pct(crits, charged), pct(sprint_hits, hits), pct(resets, ground_hurts), pct(strafing, close),
        if hits > 0.0 { Some((reach_sum / hits * 100.0).round() / 100.0) } else { None },
        if taken > 0.0 { Some((hits / taken * 100.0).round() / 100.0) } else if hits > 0.0 { Some(hits) } else { None }];
    let secs = (fights.iter().map(|f| f.len()).sum::<usize>() as f64 / 20.0).round() as i64;
    (vals, hits as i64, taken as i64, secs)
}

pub fn report(fights: &[Vec<Tick>]) -> Coach {
    let (values, hits, taken, seconds) = measure(fights);
    let scores: Vec<Option<f64>> = values.iter().zip(SKILLS.iter()).map(|(v, s)| v.map(|v| (v / s.target).clamp(0.0, 1.25))).collect();
    let mut rated: Vec<usize> = (0..SKILLS.len()).filter(|i| scores[*i].is_some()).collect();
    rated.sort_by(|a, b| scores[*a].partial_cmp(&scores[*b]).unwrap());
    let focus = rated.iter().filter(|i| scores[**i].unwrap() < 1.0).take(3).copied().collect();
    let strengths = rated.iter().rev().filter(|i| scores[**i].unwrap() >= 1.0).take(3).copied().collect();
    Coach { values, scores, focus, strengths, fights: fights.len(), seconds, hits, taken }
}

/// The last 40 real fights (at least 5 s), newest first, from instance\fights\*.jsonl.
pub fn load_fights(instance: &Path) -> Vec<Vec<Tick>> {
    let mut files: Vec<String> = std::fs::read_dir(instance.join("fights")).map(|d| d.flatten().map(|e| e.file_name().to_string_lossy().into_owned()).filter(|f| f.ends_with(".jsonl")).collect()).unwrap_or_default();
    files.sort_unstable_by(|a, b| b.cmp(a));
    let mut out = vec![];
    for f in files {
        if out.len() >= 40 { break; }
        let Ok(text) = std::fs::read_to_string(instance.join("fights").join(&f)) else { continue };
        let ticks: Vec<Tick> = text.lines().filter_map(|l| serde_json::from_str::<Value>(l).ok()).filter(|o| o.get("v").is_none() && o.get("result").is_none() && o.get("t").is_some()).map(|o| tick(&o)).collect();
        if ticks.len() >= 100 { out.push(ticks); }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn tiers() { assert_eq!(tier_of(1000), "LT5"); assert_eq!(tier_of(1150), "HT5"); assert_eq!(tier_of(1950), "HT1"); assert_eq!(tier_of(800), "Unranked"); }
    #[test]
    fn board_like_ranked_js() {
        let l = |t: i64, m: String| serde_json::json!({ "event": "message", "time": t, "message": m }).to_string();
        let text = [l(1, format!("{} sr2 1100 Old", "a".repeat(32))), l(2, format!("{} sr2 1260 Alice", "a".repeat(32))), l(3, format!("{} sr2 1500 Bob", "b".repeat(32))),
            l(4, format!("{} cos 1,1,0,0,0", "b".repeat(32))), l(5, format!("{} sr2 1300 bob", "c".repeat(32))), l(6, format!("{} sr 1900 OldSeason", "d".repeat(32))), "junk".into()].join("\n");
        let b = parse_board(&text, &mut HashMap::new());
        assert_eq!(b.iter().map(|p| (p.name.as_str(), p.sr, p.tier)).collect::<Vec<_>>(), vec![("Bob", 1500, "HT3"), ("bob", 1300, "HT4"), ("Alice", 1260, "LT4")]); // one row per UUID
    }
    #[test]
    fn signatures() {
        use ed25519_dalek::{Signer, SigningKey};
        let e = base64::engine::general_purpose::URL_SAFE_NO_PAD;
        let sk = SigningKey::from_bytes(&[7u8; 32]);
        let mut spki = SPKI_ED25519.to_vec(); spki.extend_from_slice(sk.verifying_key().as_bytes());
        let u = "a".repeat(32);
        let signed = |p: &str| format!("{p} ~{} {}", e.encode(&spki), e.encode(sk.sign(p.as_bytes()).to_bytes()));
        let mut pins = HashMap::new();
        assert_eq!(open(&signed(&format!("{u} dab")), &mut pins), Some(format!("{u} dab")));
        assert_eq!(open(&signed(&format!("{u} dab")).replace(" dab", " slap"), &mut pins), None); // tampered
        assert_eq!(open(&format!("{u} dab"), &mut pins), None); // unsigned for a pinned player
        assert_eq!(open(&format!("{} dab", "b".repeat(32)), &mut pins), Some(format!("{} dab", "b".repeat(32))));
    }
    #[test]
    fn round_perf() {
        let m: Value = serde_json::from_str(r#"{"t":1,"opp":"a","res":"W","ping":42,"jit":3,"pingMax":60,"fps":1480,"low1":410,"hitch":2}"#).unwrap();
        let p = RoundPerf::of(&m);
        assert_eq!(p, RoundPerf { ping: 42, jitter: 3, ping_max: 60, fps: 1480, low1: 410, hitches: 2 });
        assert_eq!(p.label(), "42 ms ±3 · 1480 fps · 1% 410 · 2 hitches");
        assert_eq!(RoundPerf::of(&serde_json::json!({"t":1})).label(), "");
        assert_eq!(RoundPerf::of(&serde_json::json!({"fps":900,"low1":300,"hitch":0})).label(), "900 fps · 1% 300");
    }
    #[test]
    fn demo_is_stable() { let d = demo_users(50); assert_eq!(d.len(), 50); assert_eq!(d.iter().map(|p| &p.name).collect::<Vec<_>>(), demo_users(50).iter().map(|p| &p.name).collect::<Vec<_>>()); assert!(d.iter().all(|p| (900..=2100).contains(&p.sr))); }
    #[test]
    fn coach_matches_js() {
        let mut ticks = vec![];
        for t in 0..200i64 {
            let mut x = Tick { d: 2.8, on: t % 2 == 1, lc: if t % 10 == 0 { 2.0 } else { 0.0 }, k: if t % 4 == 0 { 2 } else { 1 }, g: true, vy: 0.0, sp: false, atk: None, hurt: false };
            if t % 20 == 0 { x.atk = Some(1.0); x.sp = true; }
            if t % 50 == 5 { x.atk = Some(1.0); x.sp = false; x.g = false; x.vy = -0.3; }
            if t % 33 == 10 { x.hurt = true; if (t / 33) % 2 == 0 { x.k |= 16; } }
            ticks.push(x);
        }
        let (m, ..) = measure(&[ticks.clone()]);
        assert_eq!((m[0], m[1], m[3], m[5], m[8]), (Some(50.0), Some(100.0), Some(28.6), Some(50.0), Some(2.33)));
        let r = report(&[ticks]);
        assert!(!r.focus.is_empty() && !r.focus.contains(&1));
    }
}
