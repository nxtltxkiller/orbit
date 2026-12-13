// More than one Minecraft at a time (like Lunar's multi-instance): which games this process runs, which log file
// each one writes, whether another game already uses Orbit's own instance (then nothing in it may be rewritten:
// mods, packs, agent config), and how a finished game lands in settings (history + playtime) without two games
// overwriting each other's entry.
use serde_json::{Value, json};
use std::path::{Path, PathBuf};

#[derive(Clone, Debug, PartialEq)]
pub struct Game { pub id: u32, pub slot: usize, pub name: String, pub main: bool }

/// The games this process is running.
#[derive(Default)]
pub struct Games { next: u32, pub live: Vec<Game> }
impl Games {
    /// A game started: its id and log slot (the lowest free one; slot 0 writes game-latest.log).
    pub fn begin(&mut self, name: &str, main: bool) -> Game {
        self.next += 1;
        let slot = (0..).find(|s| !self.live.iter().any(|g| g.slot == *s)).unwrap();
        let g = Game { id: self.next, slot, name: name.to_string(), main };
        self.live.push(g.clone());
        g
    }
    pub fn end(&mut self, id: u32) { self.live.retain(|g| g.id != id); }
    pub fn count(&self) -> usize { self.live.len() }
    pub fn main_running(&self) -> bool { self.live.iter().any(|g| g.main) }
}

/// Slot 0 keeps the old names (game-latest.log, previous one kept as game-previous.log); others game-2.log, ...
pub fn log_name(slot: usize) -> String { if slot == 0 { "game-latest.log".into() } else { format!("game-{}.log", slot + 1) } }

// Orbit's own instance in use by a game of ANOTHER Orbit process (the window was closed, then Orbit opened again):
// each main game leaves ~/.orbit/games/<java pid>.run while it runs.
fn marker_dir(data: &Path) -> PathBuf { data.join("games") }
pub fn mark(data: &Path, pid: u32) { let _ = std::fs::create_dir_all(marker_dir(data)); let _ = std::fs::write(marker_dir(data).join(format!("{pid}.run")), std::process::id().to_string()); }
pub fn unmark(data: &Path, pid: u32) { let _ = std::fs::remove_file(marker_dir(data).join(format!("{pid}.run"))); }
/// Java pids from markers whose process is still alive (`alive` checks one pid); dead markers are cleaned up.
pub fn marked_alive(data: &Path, alive: impl Fn(u32) -> bool) -> Vec<u32> {
    let mut out = Vec::new();
    for e in std::fs::read_dir(marker_dir(data)).into_iter().flatten().flatten() {
        let name = e.file_name().to_string_lossy().into_owned();
        let Some(pid) = name.strip_suffix(".run").and_then(|p| p.parse::<u32>().ok()) else { continue };
        if alive(pid) { out.push(pid); } else { let _ = std::fs::remove_file(e.path()); }
    }
    out
}

/// A finished game into settings: newest first in history (last 20), and its minutes into playtime.
pub fn record(settings: &mut Value, report: &Value, code: i32, day: &str, started_ms: i64) {
    let min = report["playMin"].as_f64().unwrap_or(0.0);
    if min > 0.0 || code != 0 {
        let mut h = vec![report.clone()];
        h.extend(settings["history"].as_array().cloned().unwrap_or_default().into_iter().take(19));
        settings["history"] = Value::Array(h);
    }
    if min > 0.0 {
        let p = &mut settings["playtime"];
        if !p.is_object() { *p = json!({ "totalMin": 0, "sessions": 0, "longestMin": 0, "firstAt": 0, "days": {} }); }
        let r1 = |x: f64| (x * 10.0).round() / 10.0;
        p["totalMin"] = json!(r1(p["totalMin"].as_f64().unwrap_or(0.0) + min));
        p["sessions"] = json!(p["sessions"].as_i64().unwrap_or(0) + 1);
        p["longestMin"] = json!(p["longestMin"].as_f64().unwrap_or(0.0).max(min));
        if p["firstAt"].as_i64().unwrap_or(0) == 0 { p["firstAt"] = json!(started_ms); }
        p["days"][day] = json!(r1(p["days"][day].as_f64().unwrap_or(0.0) + min));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn slots_and_logs() {
        let mut g = Games::default();
        let a = g.begin("Alpha", true);
        let b = g.begin("Beta", true);
        let c = g.begin("Pack", false);
        assert_eq!((a.slot, b.slot, c.slot), (0, 1, 2));
        assert_eq!((log_name(a.slot), log_name(b.slot)), ("game-latest.log".to_string(), "game-2.log".to_string()));
        g.end(a.id);
        assert_eq!(g.count(), 2);
        let d = g.begin("Alpha", true); // the freed slot is reused
        assert_eq!(d.slot, 0);
        assert!(d.id != a.id);
        g.end(b.id); g.end(d.id);
        assert!(!g.main_running() && g.count() == 1);
        g.end(c.id);
        assert_eq!(g.count(), 0);
    }

    #[test]
    fn two_games_both_recorded() {
        let mut s = json!({});
        record(&mut s, &json!({ "playMin": 30.0, "who": "a" }), 0, "2026-12-13", 111);
        record(&mut s, &json!({ "playMin": 12.5, "who": "b" }), 0, "2026-12-13", 222);
        record(&mut s, &json!({ "playMin": 0.0, "who": "crash" }), 1, "2026-12-13", 333);
        record(&mut s, &json!({ "playMin": 0.0, "who": "nothing" }), 0, "2026-12-13", 444);
        let h: Vec<&str> = s["history"].as_array().unwrap().iter().map(|r| r["who"].as_str().unwrap()).collect();
        assert_eq!(h, ["crash", "b", "a"]);
        assert_eq!(s["playtime"]["totalMin"], 42.5);
        assert_eq!(s["playtime"]["sessions"], 2);
        assert_eq!(s["playtime"]["longestMin"], 30.0);
        assert_eq!(s["playtime"]["firstAt"], 111);
        assert_eq!(s["playtime"]["days"]["2026-12-13"], 42.5);
        for i in 0..30 { record(&mut s, &json!({ "playMin": 1.0, "i": i }), 0, "2026-12-14", 0); }
        assert_eq!(s["history"].as_array().unwrap().len(), 20);
    }

    #[test]
    fn markers() {
        let d = std::env::temp_dir().join(format!("orbit-multi-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        mark(&d, 111); mark(&d, 222);
        assert_eq!(marked_alive(&d, |p| p == 222), vec![222]);
        assert!(!marker_dir(&d).join("111.run").exists()); // the dead one is cleaned up
        unmark(&d, 222);
        assert!(marked_alive(&d, |_| true).is_empty());
        let _ = std::fs::remove_dir_all(&d);
    }
}
