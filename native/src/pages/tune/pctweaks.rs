// Consent-first Windows tweaks for Minecraft: per-user settings only (no admin), the old values remembered so every
// change can be undone. Port of src/pctweaks.js. Nothing changes unless the player clicks Optimize.
use super::sh;
use serde_json::{Value, json};

const HIGH_PERF: &str = "8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c";
const ULTIMATE: &str = "e9a42b02-d5df-448d-aa00-03f14749eb61";
const GAMEBAR: &str = "HKCU\\Software\\Microsoft\\GameBar";
const DVR_STORE: &str = "HKCU\\System\\GameConfigStore";
const DVR_CAPTURE: &str = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\GameDVR";
const GPU_PREFS: &str = "HKCU\\Software\\Microsoft\\DirectX\\UserGpuPreferences";

#[derive(Clone, Debug)]
pub struct Item { pub id: &'static str, pub title: &'static str, pub why: &'static str, pub done: bool }

/// A registry value: DWORD as a number, anything else as a string, Null if unset.
fn reg_get(key: &str, name: &str) -> Value {
    let (ok, out) = sh::run("reg", &["query", key, "/v", name]);
    if !ok { return Value::Null; }
    for l in out.lines() {
        let t = l.trim_start();
        if let Some(rest) = t.strip_prefix(name) {
            let mut it = rest.split_whitespace();
            let kind = it.next().unwrap_or("");
            let val: String = rest.trim_start().strip_prefix(kind).unwrap_or("").trim().to_string();
            return if kind == "REG_DWORD" { i64::from_str_radix(val.trim_start_matches("0x"), 16).map(Value::from).unwrap_or(Value::Null) } else { val.into() };
        }
    }
    Value::Null
}
fn reg_set(key: &str, name: &str, kind: &str, value: &str) -> Result<(), String> {
    if sh::run("reg", &["add", key, "/v", name, "/t", kind, "/d", value, "/f"]).0 { Ok(()) } else { Err(format!("Could not change {name}.")) }
}
fn reg_restore(key: &str, name: &str, kind: &str, prev: &Value) {
    match prev {
        Value::Null => { sh::run("reg", &["delete", key, "/v", name, "/f"]); }
        Value::Number(n) => { let _ = reg_set(key, name, kind, &n.to_string()); }
        v => { let _ = reg_set(key, name, kind, v.as_str().unwrap_or("")); }
    }
}
fn active_scheme() -> Option<String> {
    let (_, out) = sh::run("powercfg", &["/getactivescheme"]);
    out.split(|c: char| !(c.is_ascii_hexdigit() || c == '-')).find(|w| w.len() == 36 && w.matches('-').count() == 4).map(|s| s.to_lowercase())
}
fn gpu_count() -> usize { sh::ps("(Get-CimInstance Win32_VideoController | Measure-Object).Count").trim().parse().unwrap_or(1) }

fn done(id: &str, javaw: &str) -> bool {
    match id {
        "power" => active_scheme().is_some_and(|s| s == HIGH_PERF || s == ULTIMATE),
        "gamemode" => reg_get(GAMEBAR, "AutoGameModeEnabled") != json!(0),
        "gamedvr" => reg_get(DVR_STORE, "GameDVR_Enabled") == json!(0) && reg_get(DVR_CAPTURE, "AppCaptureEnabled") == json!(0),
        "gpu" => reg_get(GPU_PREFS, javaw).as_str().unwrap_or("").contains("GpuPreference=2;"),
        _ => true,
    }
}

const ALL: [(&str, &str, &str); 4] = [
    ("power", "High performance power plan", "Stops Windows lowering CPU clocks and parking cores in the middle of a fight."),
    ("gamemode", "Windows Game Mode", "Windows puts the game first and holds back updates and background work while you play."),
    ("gamedvr", "Turn off background recording", "Xbox Game Bar can record your gameplay in the background all the time, which costs FPS."),
    ("gpu", "Run Minecraft on your fast GPU", "Your PC has more than one graphics chip. This tells Windows to always give Java the high-performance one."),
];

/// Every tweak that applies to this PC, with whether it is already set. Read-only (reg query, powercfg query).
pub fn status(javaw: &str) -> Vec<Item> {
    ALL.iter().filter(|(id, ..)| *id != "gpu" || (!javaw.is_empty() && gpu_count() > 1))
        .map(|(id, title, why)| Item { id, title, why, done: done(id, javaw) }).collect()
}

/// Applies the chosen tweaks; returns ({id: restore data}, errors). CHANGES THE PC: only from the Optimize button.
pub fn apply(ids: &[&str], javaw: &str) -> (serde_json::Map<String, Value>, Vec<String>) {
    let (mut saved, mut errors) = (serde_json::Map::new(), vec![]);
    for (id, title, _) in ALL {
        if !ids.contains(&id) || done(id, javaw) { continue; }
        let r: Result<Value, String> = (|| Ok(match id {
            "power" => { let prev = active_scheme(); if !sh::run("powercfg", &["/setactive", HIGH_PERF]).0 { return Err("Windows refused the power plan change.".to_string()); } json!({ "previous": prev }) }
            "gamemode" => { let prev = reg_get(GAMEBAR, "AutoGameModeEnabled"); reg_set(GAMEBAR, "AutoGameModeEnabled", "REG_DWORD", "1")?; json!({ "previous": prev }) }
            "gamedvr" => {
                let prev = json!({ "store": reg_get(DVR_STORE, "GameDVR_Enabled"), "capture": reg_get(DVR_CAPTURE, "AppCaptureEnabled") });
                reg_set(DVR_STORE, "GameDVR_Enabled", "REG_DWORD", "0")?;
                reg_set(DVR_CAPTURE, "AppCaptureEnabled", "REG_DWORD", "0")?;
                json!({ "previous": prev })
            }
            "gpu" => { let prev = reg_get(GPU_PREFS, javaw); reg_set(GPU_PREFS, javaw, "REG_SZ", "GpuPreference=2;")?; json!({ "previous": prev }) }
            _ => Value::Null,
        }))();
        match r { Ok(v) => { saved.insert(id.into(), v); } Err(e) => errors.push(format!("{title}: {e}")) }
    }
    (saved, errors)
}

/// Puts back every value Orbit changed. CHANGES THE PC: only from the Undo button.
pub fn undo(saved: &Value, javaw: &str) {
    let Some(m) = saved.as_object() else { return };
    for (id, s) in m {
        let p = &s["previous"];
        match id.as_str() {
            "power" => if let Some(g) = p.as_str() { sh::run("powercfg", &["/setactive", g]); },
            "gamemode" => reg_restore(GAMEBAR, "AutoGameModeEnabled", "REG_DWORD", p),
            "gamedvr" => { reg_restore(DVR_STORE, "GameDVR_Enabled", "REG_DWORD", &p["store"]); reg_restore(DVR_CAPTURE, "AppCaptureEnabled", "REG_DWORD", &p["capture"]); }
            "gpu" => reg_restore(GPU_PREFS, javaw, "REG_SZ", p),
            _ => {}
        }
    }
}
