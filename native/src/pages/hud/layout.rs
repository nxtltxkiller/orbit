// The HUD layout file (port of src/hud.js): instance\config\orbit\hud.properties, which the in-game agent
// (agent/Hud.java) re-reads twice a second. Lunar's position model: anchor + x/y offset in GUI pixels + scale.
// Better than the web: lines for modules this editor doesn't know (the game writes a few more) are kept on save.
use serde_json::{Map, Value, json};
use std::path::{Path, PathBuf};

pub const ORDER: [&str; 11] = ["keystrokes", "cps", "fps", "ping", "coords", "armor", "totems", "day", "speed", "clock", "effects"];
pub const TEXT_IDS: [&str; 7] = ["cps", "fps", "ping", "coords", "day", "speed", "clock"];
const COLOR_KEYS: [&str; 5] = ["color", "bg", "outline", "pressedBg", "pressedColor"];
const LUNAR_IDS: [(&str, &str); 10] = [("KEYSTROKES", "keystrokes"), ("CPS", "cps"), ("FPS", "fps"), ("PING", "ping"), ("COORDINATES", "coords"),
    ("ARMORSTATUS", "armor"), ("TOTEM_COUNTER", "totems"), ("DAY_COUNTER", "day"), ("MOMENTUM", "speed"), ("CLOCK", "clock")];

pub fn name(id: &str) -> (&'static str, &'static str) {
    match id {
        "keystrokes" => ("Keystrokes", "WASD, mouse buttons and space, with a press fade."),
        "cps" => ("CPS", "Clicks per second, left and right, counted from real mouse presses."),
        "fps" => ("FPS", "Frames per second."),
        "ping" => ("Ping", "Your latency to the server."),
        "coords" => ("Coordinates", "X, Y, Z and the way you are facing."),
        "armor" => ("Armor Status", "Armour and held item with durability left."),
        "totems" => ("Totem Counter", "Totems of Undying in your inventory."),
        "day" => ("Day Counter", "Days in this world."),
        "speed" => ("Speed", "Horizontal speed in blocks per second."),
        "clock" => ("Clock", "Real-world time."),
        _ => ("Potion Effects", "Active effects in their potion colour, with time left (red under 10 s)."),
    }
}

fn module_defaults(id: &str) -> Value {
    match id {
        "keystrokes" => json!({ "on": true, "anchor": "topRight", "x": -4, "y": 24, "bg": "66000000", "pressedBg": "ccffffff", "pressedColor": "000000", "mouse": true, "space": true, "cps": true }),
        "cps" => json!({ "on": true, "anchor": "topRight", "x": -4, "y": 4, "right": true, "brackets": false }),
        "fps" => json!({ "on": true, "anchor": "topLeft", "x": 4, "y": 4, "brackets": false }),
        "ping" => json!({ "on": true, "anchor": "topLeft", "x": 4, "y": 22, "brackets": false }),
        "coords" => json!({ "on": false, "anchor": "topLeft", "x": 4, "y": 40, "facing": true }),
        "armor" => json!({ "on": true, "anchor": "bottomRight", "x": -4, "y": -4, "bg": "00000000", "outline": "00000000", "durability": "right", "hand": true }),
        "totems" => json!({ "on": true, "anchor": "bottomCenterRight", "x": 4, "y": -3, "bg": "00000000", "outline": "00000000", "showZero": true }),
        "day" => json!({ "on": false, "anchor": "topLeft", "x": 4, "y": 90, "brackets": false }),
        "speed" => json!({ "on": false, "anchor": "bottomCenterLeft", "x": -4, "y": -3, "brackets": false }),
        "clock" => json!({ "on": false, "anchor": "topCenter", "x": 0, "y": 4, "h24": true, "brackets": false }),
        _ => json!({ "on": true, "anchor": "middleLeft", "x": 4, "y": 0 }),
    }
}

#[derive(Clone, PartialEq, Debug)]
pub struct Layout {
    pub enabled: bool,
    pub modules: Vec<(String, Map<String, Value>)>, // ORDER
    pub extra: Vec<String>,                         // lines of modules this editor doesn't draw, kept verbatim
}

impl Layout {
    pub fn get(&self, id: &str) -> &Map<String, Value> { &self.modules.iter().find(|(i, _)| i == id).unwrap().1 }
    pub fn get_mut(&mut self, id: &str) -> &mut Map<String, Value> { &mut self.modules.iter_mut().find(|(i, _)| i == id).unwrap().1 }
}

pub fn defaults() -> Layout {
    let modules = ORDER.iter().map(|id| {
        let mut m = Map::new();
        for (k, v) in [("color", json!("ffffff")), ("bg", json!("6f000000")), ("outline", json!("ffffffff")), ("shadow", json!(true)), ("scale", json!(1))] { m.insert(k.into(), v); }
        for (k, v) in module_defaults(id).as_object().unwrap() { m.insert(k.clone(), v.clone()); }
        (id.to_string(), m)
    }).collect();
    Layout { enabled: true, modules, extra: vec![] }
}

// ---- value helpers (JS semantics of the web editor)
pub fn num(m: &Map<String, Value>, k: &str, def: f64) -> f64 {
    match m.get(k) { Some(Value::Number(n)) => n.as_f64().unwrap_or(def), Some(Value::String(s)) => s.parse().unwrap_or(def), _ => def }
}
/// `m.k !== false`
pub fn flag(m: &Map<String, Value>, k: &str) -> bool { m.get(k) != Some(&Value::Bool(false)) }
/// `m.k ?? def` for booleans
pub fn flag_or(m: &Map<String, Value>, k: &str, def: bool) -> bool { m.get(k).and_then(Value::as_bool).unwrap_or(def) }
pub fn on(m: &Map<String, Value>) -> bool { m.get("on").is_some_and(|v| v.as_bool().unwrap_or(false) || v.as_f64().is_some_and(|n| n != 0.0)) }
pub fn s<'a>(m: &'a Map<String, Value>, k: &str, def: &'a str) -> &'a str { m.get(k).and_then(Value::as_str).unwrap_or(def) }
fn str_of(v: &Value) -> String { match v { Value::String(s) => s.clone(), Value::Number(n) => fmt_num(n.as_f64().unwrap_or(0.0)), o => o.to_string() } }
/// A colour as exactly `n` hex digits (left-padded, last `n` kept), always ASCII; a non-hex value falls back to `def`.
fn hexn(m: &Map<String, Value>, k: &str, def: &str, n: usize) -> String {
    let norm = |v: String| { let v = v.replace('#', ""); (!v.is_empty() && v.bytes().all(|b| b.is_ascii_hexdigit())).then(|| { let p = format!("{v:0>n$}"); p[p.len() - n..].to_string() }) };
    m.get(k).map(str_of).and_then(norm).or_else(|| norm(def.into())).unwrap_or_else(|| "f".repeat(n))
}
pub fn hex6(m: &Map<String, Value>, k: &str, def: &str) -> String { hexn(m, k, def, 6) }
pub fn hex8(m: &Map<String, Value>, k: &str, def: &str) -> String { hexn(m, k, def, 8) }

/// `+v.toFixed(2)` printed the way JS prints numbers.
pub fn fmt_num(v: f64) -> String {
    let r = (v * 100.0).round() / 100.0;
    if r == 0.0 { return "0".into(); }
    if r.fract() == 0.0 { format!("{}", r as i64) } else { format!("{r}") }
}
pub fn round2(v: f64) -> Value { let r = (v * 100.0).round() / 100.0; if r.fract() == 0.0 { json!(r as i64) } else { json!(r) } }

fn parse_value(key: &str, raw: &str) -> Value {
    if raw == "true" { return json!(true); }
    if raw == "false" { return json!(false); }
    let numeric = !raw.is_empty() && { let t = raw.strip_prefix('-').unwrap_or(raw); let mut p = t.splitn(2, '.'); let a = p.next().unwrap_or(""); let b = p.next();
        !a.is_empty() && a.bytes().all(|c| c.is_ascii_digit()) && b.is_none_or(|b| !b.is_empty() && b.bytes().all(|c| c.is_ascii_digit())) };
    if numeric && !COLOR_KEYS.contains(&key) { if let Ok(i) = raw.parse::<i64>() { return json!(i); } if let Ok(f) = raw.parse::<f64>() { return json!(f); } }
    json!(raw)
}

pub fn file(instance: &Path) -> PathBuf {
    std::env::var("ORBIT_HUD_FILE").map(PathBuf::from).unwrap_or_else(|_| instance.join("config").join("orbit").join("hud.properties"))
}

pub fn parse(text: &str) -> Layout {
    let mut l = defaults();
    for line in text.lines() {
        let line = line.trim();
        let Some((lhs, raw)) = line.split_once('=') else { continue };
        let Some((id, key)) = lhs.split_once('.') else { continue };
        let word = |s: &str| !s.is_empty() && s.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_');
        if !word(id) || !word(key) { continue; }
        let v = parse_value(key, raw);
        if id == "hud" { if key == "enabled" { l.enabled = v != json!(false); } }
        else if let Some((_, m)) = l.modules.iter_mut().find(|(i, _)| i == id) { m.insert(key.into(), v); }
        else { l.extra.push(line.to_string()); }
    }
    l
}

pub fn read(path: &Path) -> Layout { std::fs::read_to_string(path).map(|t| parse(&t)).unwrap_or_else(|_| defaults()) }

pub fn serialize(l: &Layout) -> String {
    let mut lines = vec!["# Orbit HUD layout. Edit it in Orbit > HUD; the game picks up changes within half a second.".to_string(), format!("hud.enabled={}", l.enabled)];
    for (id, m) in &l.modules {
        for (k, v) in m {
            if !k.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_') || v.is_null() || v.is_object() || v.is_array() { continue; }
            let val = match v { Value::Number(n) => fmt_num(n.as_f64().unwrap_or(0.0)), Value::String(s) => s.replace(['\r', '\n'], ""), o => o.to_string() };
            lines.push(format!("{id}.{k}={val}"));
        }
    }
    lines.extend(l.extra.iter().cloned());
    lines.join("\n") + "\n"
}

/// Writes atomically (the agent may be reading it right now).
pub fn write(path: &Path, l: &Layout) -> std::io::Result<()> {
    if let Some(d) = path.parent() { std::fs::create_dir_all(d)?; }
    let tmp = path.with_extension("properties.tmp");
    std::fs::write(&tmp, serialize(l))?;
    std::fs::rename(&tmp, path)
}

// ---- Lunar import
fn lunar_dir() -> PathBuf { PathBuf::from(std::env::var("USERPROFILE").unwrap_or_default()).join(".lunarclient\\settings\\game") }
pub fn lunar_profiles() -> Vec<String> {
    let mut v: Vec<String> = std::fs::read_dir(lunar_dir()).map(|d| d.flatten().filter(|e| e.path().join("mods.json").is_file()).map(|e| e.file_name().to_string_lossy().into_owned()).collect()).unwrap_or_default();
    v.sort();
    v
}
/// The layout from a Lunar profile's mods.json, plus which modules were on.
pub fn import_lunar(profile: &str) -> Result<(Layout, Vec<String>), String> {
    if !lunar_profiles().iter().any(|p| p == profile) { return Err(format!("No Lunar profile named \"{profile}\".")); }
    let mods: Value = std::fs::read_to_string(lunar_dir().join(profile).join("mods.json")).ok().and_then(|t| serde_json::from_str(&t).ok()).ok_or("That Lunar profile's mods.json can't be read.")?;
    Ok(from_lunar(&mods))
}
pub fn from_lunar(mods: &Value) -> (Layout, Vec<String>) {
    let mut l = defaults();
    let mut found = vec![];
    for (lid, id) in LUNAR_IDS {
        let m = &mods[lid];
        let md = l.get_mut(id);
        if !m.is_object() { md.insert("on".into(), json!(false)); continue; }
        let is_on = m["enabled"] == json!(true);
        md.insert("on".into(), json!(is_on));
        if let Some(p) = m["position"].as_str() { md.insert("anchor".into(), json!(p)); }
        if m["x"].is_number() { md.insert("x".into(), m["x"].clone()); }
        if m["y"].is_number() { md.insert("y".into(), m["y"].clone()); }
        if m["options"]["scale"].is_number() { md.insert("scale".into(), m["options"]["scale"].clone()); }
        if id == "armor" { if let Some(d) = m["options"]["durabilityPosition"].as_str().filter(|d| *d == "left" || *d == "right") { md.insert("durability".into(), json!(d)); } }
        if is_on { found.push(id.to_string()); }
    }
    (l, found)
}

/// The game's GUI size: (screen w, h, gui scale, W, H) like hud.js screenInfo (Auto = largest that fits).
pub fn screen_info(w: u32, h: u32, instance: &Path) -> (u32, u32, u32, u32, u32) {
    let gs: u32 = std::fs::read_to_string(instance.join("options.txt")).ok()
        .and_then(|t| t.lines().find_map(|l| l.strip_prefix("guiScale:").and_then(|v| v.trim().parse().ok()))).unwrap_or(0);
    let auto = (w / 320).min(h / 240).max(1);
    let scale = if gs > 0 { gs.min(auto) } else { auto };
    (w, h, scale, w / scale, h / scale)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn hex_never_panics_on_odd_input() {
        let m: Map<String, Value> = serde_json::from_str(r##"{"a":"ééé","b":"#12","c":"zzzzzz","d":"123456789a","e":12}"##).unwrap();
        assert_eq!(hex8(&m, "a", "ccffffff"), "ccffffff");
        assert_eq!(hex6(&m, "b", "000000"), "000012");
        assert_eq!(hex6(&m, "c", "abcdef"), "abcdef");
        assert_eq!(hex8(&m, "d", "0"), "3456789a");
        assert_eq!(hex6(&m, "e", "0"), "000012");
        assert_eq!(hex6(&m, "none", "ü"), "ffffff");
    }
    #[test]
    fn round_trip_keeps_values_and_unknown_modules() {
        let text = "hud.enabled=false\nkeystrokes.x=-6.5\nkeystrokes.pressedColor=000000\narmor.durability=left\narrows.on=false\nfps.scale=1.26\n";
        let l = parse(text);
        assert!(!l.enabled);
        assert_eq!(num(l.get("keystrokes"), "x", 0.0), -6.5);
        assert_eq!(s(l.get("keystrokes"), "pressedColor", ""), "000000"); // colours stay strings
        assert_eq!(s(l.get("armor"), "durability", ""), "left");
        let out = serialize(&l);
        assert!(out.contains("arrows.on=false") && out.contains("fps.scale=1.26") && out.contains("keystrokes.x=-6.5") && out.contains("hud.enabled=false"));
        assert_eq!(parse(&out), l);
        let tmp = std::env::temp_dir().join(format!("orbit-hud-test-{}.properties", std::process::id()));
        write(&tmp, &l).unwrap();
        assert_eq!(read(&tmp), l);
        let _ = std::fs::remove_file(&tmp);
        assert_eq!(fmt_num(4.0), "4"); assert_eq!(fmt_num(-0.001), "0"); assert_eq!(fmt_num(20.9), "20.9");
    }
    #[test]
    fn lunar_import() {
        let mods = json!({ "FPS": { "enabled": true, "position": "bottomLeft", "x": 2.0, "y": -10, "options": { "scale": 1.5 } }, "ARMORSTATUS": { "enabled": false, "options": { "durabilityPosition": "left" } } });
        let (l, found) = from_lunar(&mods);
        assert_eq!(found, vec!["fps"]);
        assert_eq!(s(l.get("fps"), "anchor", ""), "bottomLeft");
        assert_eq!(num(l.get("fps"), "scale", 0.0), 1.5);
        assert!(!on(l.get("cps")) && !on(l.get("armor")) && on(l.get("effects")));
        assert_eq!(s(l.get("armor"), "durability", ""), "left");
    }
    #[test]
    fn gui_size() { assert_eq!(screen_info(1920, 1080, Path::new("Z:\\nope")), (1920, 1080, 4, 480, 270)); }
}
