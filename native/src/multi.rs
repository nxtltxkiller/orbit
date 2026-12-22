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
    /// A game started with log slot `slot` (from claim): its id.
    pub fn begin(&mut self, name: &str, main: bool, slot: usize) -> Game {
        self.next += 1;
        let g = Game { id: self.next, slot, name: name.to_string(), main };
        self.live.push(g.clone());
        g
    }
    pub fn end(&mut self, id: u32) { self.live.retain(|g| g.id != id); }
    pub fn count(&self) -> usize { self.live.len() }
    pub fn main_running(&self) -> bool { self.live.iter().any(|g| g.main) }
    pub fn slots(&self) -> Vec<usize> { self.live.iter().map(|g| g.slot).collect() }
}

/// Slot 0 keeps the old names (game-latest.log, previous one kept as game-previous.log); others game-2.log, ...
pub fn log_name(slot: usize) -> String { if slot == 0 { "game-latest.log".into() } else { format!("game-{}.log", slot + 1) } }

// Every running game, from ANY Orbit process (the window closed, then Orbit opened again), leaves
// ~/.orbit/games/<java pid>.run = "<log slot> <main 0|1>" while it runs. Slots are claimed under a cross-process lock,
// so two Orbits never write the same log; "main" says the game uses Orbit's own instance.
#[derive(Debug, PartialEq)]
pub struct Marker { pub pid: u32, pub slot: usize, pub main: bool }
fn marker_dir(data: &Path) -> PathBuf { data.join("games") }
/// Live games' markers (`alive` checks one pid); markers of ended games are cleaned up.
pub fn markers(data: &Path, alive: impl Fn(u32) -> bool) -> Vec<Marker> {
    let mut out = Vec::new();
    for e in std::fs::read_dir(marker_dir(data)).into_iter().flatten().flatten() {
        let name = e.file_name().to_string_lossy().into_owned();
        let Some(pid) = name.strip_suffix(".run").and_then(|p| p.parse::<u32>().ok()) else { continue };
        if !alive(pid) { let _ = std::fs::remove_file(e.path()); continue; }
        let t = std::fs::read_to_string(e.path()).unwrap_or_default();
        let mut w = t.split_whitespace();
        let slot = w.next().and_then(|x| x.parse().ok()).unwrap_or(usize::MAX); // unreadable: holds no slot
        out.push(Marker { pid, slot, main: w.next() != Some("0") });
    }
    out
}
/// Claims the lowest log slot no running game (here or in another Orbit) holds, and marks game `pid` as running.
pub fn claim(data: &Path, pid: u32, main: bool, local: &[usize], alive: impl Fn(u32) -> bool) -> usize {
    let _lock = crate::sys::named_lock("Games");
    let taken: Vec<usize> = markers(data, alive).iter().map(|m| m.slot).chain(local.iter().copied()).collect();
    let slot = (0..).find(|s| !taken.contains(s)).unwrap();
    let _ = std::fs::create_dir_all(marker_dir(data));
    let _ = crate::net::write_atomic(&marker_dir(data).join(format!("{pid}.run")), format!("{slot} {}", main as u8).as_bytes());
    slot
}
pub fn unmark(data: &Path, pid: u32) { let _ = std::fs::remove_file(marker_dir(data).join(format!("{pid}.run"))); }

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

// settings.json is shared by every Orbit process (a reopened window while the old one still tracks a game) and by
// threads of one. History and playtime are written ONLY by record_file, under a cross-process lock, as a
// read-merge-write of the file; every other save keeps the file's copy of them, so nothing can erase a recorded game.
pub const RECORDED: [&str; 2] = ["history", "playtime"];
/// {} only when there is no file. One that is held open or half written is tried again for a moment; damaged for good, it
/// is kept as settings.json.bad. An Err means: do not write, or everything in it is lost.
pub fn read_json(file: &Path) -> Result<Value, String> {
    let mut err = String::new();
    for i in 0..6 {
        if i > 0 { std::thread::sleep(std::time::Duration::from_millis(50)); }
        match std::fs::read_to_string(file) {
            Ok(t) => match serde_json::from_str::<Value>(t.trim_start_matches('\u{feff}')) { Ok(v) if v.is_object() => return Ok(v), Ok(_) => err = "damaged".into(), Err(e) => err = format!("damaged: {e}") },
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(json!({})),
            Err(e) if e.kind() == std::io::ErrorKind::InvalidData => err = "damaged: not text".into(),
            Err(e) => err = e.to_string(),
        }
    }
    if err.starts_with("damaged") { std::fs::copy(file, file.with_extension("json.bad")).map_err(|e| e.to_string())?; return Ok(json!({})); }
    Err(format!("{}: {err}", file.display()))
}
fn write_json(file: &Path, v: &Value) -> Result<(), String> { crate::net::write_atomic(file, serde_json::to_string_pretty(v).unwrap().as_bytes()) }

/// Saves `s`, keeping the file's history and playtime.
pub fn save_merged(file: &Path, s: &Value) -> Result<(), String> {
    let _lock = crate::sys::named_lock("Settings");
    let disk = read_json(file)?;
    let mut out = s.clone();
    for k in RECORDED { if disk.get(k).is_some() { out[k] = disk[k].clone(); } }
    write_json(file, &out)
}

/// Sets a few keys in the file (read-modify-write under the lock).
pub fn patch_file(file: &Path, patches: &[(String, Value)]) -> Result<(), String> {
    let _lock = crate::sys::named_lock("Settings");
    let mut disk = read_json(file)?;
    for (k, v) in patches { if !RECORDED.contains(&k.as_str()) { disk[k] = v.clone(); } }
    write_json(file, &disk)
}

/// Finished games (report, exit code, day, start ms) into the file; returns the file as written.
pub fn record_file(file: &Path, done: &[(Value, i32, String, i64)]) -> Result<Value, String> {
    let _lock = crate::sys::named_lock("Settings");
    let mut disk = read_json(file)?;
    for (report, code, day, at) in done { record(&mut disk, report, *code, day, *at); }
    write_json(file, &disk)?;
    Ok(disk)
}

// A PC switched off (or Orbit killed) with a game open used to lose that whole session. While a game runs, its session so
// far is kept in ~/.orbit/games/<start ms>.part; the normal end deletes it, a later Orbit records what was left behind.
fn part(data: &Path, at: i64) -> PathBuf { marker_dir(data).join(format!("{at}.part")) }
pub fn save_part(data: &Path, report: &Value, day: &str, at: i64, game: u32) {
    let v = json!({ "report": report, "day": day, "at": at, "game": game, "orbit": std::process::id() });
    let _ = crate::net::write_atomic(&part(data, at), v.to_string().as_bytes());
}
pub fn drop_part(data: &Path, at: i64) { let _ = std::fs::remove_file(part(data, at)); }
/// Sessions whose game and Orbit are both gone, into settings.json. Returns how many.
pub fn recover(data: &Path, file: &Path, alive: impl Fn(u32) -> bool) -> Result<usize, String> {
    let _lock = crate::sys::named_lock("Settings"); // two Orbits starting together: only one finds the files
    let mut found: Vec<(PathBuf, Value)> = std::fs::read_dir(marker_dir(data)).into_iter().flatten().flatten().map(|e| e.path())
        .filter(|p| p.extension().is_some_and(|x| x == "part"))
        .filter_map(|p| { let v = serde_json::from_slice::<Value>(&std::fs::read(&p).ok()?).ok()?; Some((p, v)) })
        .filter(|(_, v)| !["game", "orbit"].iter().any(|k| alive(v[*k].as_u64().unwrap_or(0) as u32))).collect();
    if found.is_empty() { return Ok(0); }
    found.sort_by_key(|f| f.1["at"].as_i64());
    let mut disk = read_json(file)?;
    let mut n = 0;
    for (_, v) in &found {
        if disk["history"].as_array().is_some_and(|h| h.iter().any(|r| r["at"] == v["at"])) { continue; } // it did get recorded
        record(&mut disk, &v["report"], 0, v["day"].as_str().unwrap_or(""), v["at"].as_i64().unwrap_or(0));
        n += 1;
    }
    write_json(file, &disk)?;
    for (p, _) in found { let _ = std::fs::remove_file(p); }
    Ok(n)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_session_cut_off_is_recovered_once() {
        let d = std::env::temp_dir().join(format!("orbit-part-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        std::fs::create_dir_all(marker_dir(&d)).unwrap();
        let f = d.join("settings.json");
        write_json(&f, &json!({ "ramMb": 4096, "history": [{ "at": 3, "playMin": 5.0 }] })).unwrap();
        for (at, game) in [(1, 11), (2, 22), (3, 33)] { save_part(&d, &json!({ "at": at, "playMin": 80.0 }), "2026-12-21", at, game); }
        assert_eq!(recover(&d, &f, |p| p == 22 || p == std::process::id()).unwrap(), 0); // this Orbit still tracks them
        assert_eq!(recover(&d, &f, |p| p == 22).unwrap(), 1); // 1 was cut off, 2 still runs, 3 was recorded
        assert_eq!(recover(&d, &f, |p| p == 22).unwrap(), 0);
        let s = read_json(&f).unwrap();
        assert_eq!((s["playtime"]["totalMin"].as_f64(), s["history"].as_array().unwrap().len(), s["ramMb"].as_i64()), (Some(80.0), 2, Some(4096)));
        assert!(part(&d, 2).exists() && !part(&d, 1).exists() && !part(&d, 3).exists());
        let _ = std::fs::remove_dir_all(&d);
    }

    #[test]
    fn slots_and_logs() {
        let mut g = Games::default();
        let a = g.begin("Alpha", true, 0);
        let b = g.begin("Beta", true, 1);
        assert_eq!((log_name(a.slot), log_name(b.slot)), ("game-latest.log".to_string(), "game-2.log".to_string()));
        g.end(a.id);
        assert_eq!((g.count(), g.slots()), (1, vec![1]));
        let c = g.begin("Pack", false, 0);
        assert!(c.id != a.id && g.main_running());
        g.end(b.id);
        assert!(!g.main_running());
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
    fn slots_across_processes() {
        let d = std::env::temp_dir().join(format!("orbit-multi-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        // another Orbit's game holds slot 0; this process holds slot 1: the next game gets 2
        assert_eq!(claim(&d, 111, true, &[], |_| true), 0);
        assert_eq!(claim(&d, 222, false, &[1], |_| true), 2);
        let m = markers(&d, |_| true);
        assert!(m.contains(&Marker { pid: 111, slot: 0, main: true }) && m.contains(&Marker { pid: 222, slot: 2, main: false }));
        // a game that ended without cleaning up frees its slot (and its marker goes)
        assert_eq!(claim(&d, 333, true, &[], |p| p != 111), 0);
        assert!(!marker_dir(&d).join("111.run").exists());
        unmark(&d, 222); unmark(&d, 333);
        assert!(markers(&d, |_| true).is_empty());
        let _ = std::fs::remove_dir_all(&d);
    }

    #[test]
    fn games_ending_together_all_land() {
        let d = std::env::temp_dir().join(format!("orbit-settings-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        std::fs::create_dir_all(&d).unwrap();
        let f = d.join("settings.json");
        write_json(&f, &json!({ "ramMb": 4096 })).unwrap();
        std::thread::scope(|sc| for i in 0..8 {
            let f = &f;
            sc.spawn(move || {
                record_file(f, &[(json!({ "playMin": 1.0, "i": i }), 0, "2026-12-13".into(), 1)]).unwrap();
                // a stale window saving its old copy at the same time must not erase anything
                save_merged(f, &json!({ "ramMb": 8192, "history": [] })).unwrap();
            });
        });
        let s = read_json(&f).unwrap();
        assert_eq!(s["history"].as_array().unwrap().len(), 8);
        assert_eq!(s["playtime"]["sessions"], 8);
        assert_eq!(s["ramMb"], 8192);
        assert!(std::fs::read_dir(&d).unwrap().count() == 1); // no temp files left
        let _ = std::fs::remove_dir_all(&d);
    }
}
