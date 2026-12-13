// One game session read from Minecraft's output (port of main.js onGameLine/summarize): freezes and
// hitches from Orbit's in-game meter, their causes, FPS dips, and which enabled mods Fabric loaded.
use serde_json::{Value, json};
use std::collections::{HashMap, HashSet};
use std::time::Instant;

#[derive(Default)]
pub struct Session {
    pub started_ms: i64,
    pub renderer: String,
    pub joined: Option<Instant>,
    pub ended: Option<Instant>,
    pub exit_code: Option<i32>,
    pauses: Vec<u64>,
    hitches: Vec<u64>,
    freeze_causes: HashMap<String, u64>,
    hitch_causes: HashMap<String, u64>,
    dips: u64,
    dip_causes: HashMap<String, u64>,
    pub overwolf: bool,
    pub expected_mods: Vec<String>,
    loaded_mods: HashSet<String>,
    listing: bool,
    pub missing_mods: Option<Vec<String>>, // set once the mod list has been checked
    pub reload_failed: bool,
}

/// " @ <code> (n/m)" at the end of a meter line: what the game was running then.
fn cause(line: &str) -> Option<&str> {
    let i = line.rfind(" @ ")?;
    let rest = &line[i + 3..];
    let j = rest.rfind(" (")?;
    let tail = &rest[j + 2..];
    (tail.ends_with(')') && tail[..tail.len() - 1].split('/').all(|n| n.chars().all(|c| c.is_ascii_digit()) && !n.is_empty())).then(|| &rest[..j])
}
fn num_after(line: &str, key: &str) -> Option<u64> {
    let i = line.find(key)? + key.len();
    line[i..].chars().take_while(char::is_ascii_digit).collect::<String>().parse().ok()
}

impl Session {
    pub fn new(started_ms: i64, renderer: String, expected_mods: Vec<String>) -> Self {
        Session { started_ms, renderer, expected_mods: expected_mods.into_iter().map(|m| m.to_lowercase()).collect(), ..Default::default() }
    }

    /// Output ended: close a mod listing that never got its terminating line.
    pub fn finish(&mut self) {
        if self.listing { self.listing = false; self.missing_mods = Some(self.expected_mods.iter().filter(|id| !self.loaded_mods.contains(*id)).cloned().collect()); }
    }

    /// Feeds one (already redacted) output line. Returns a message for the player when something needs their attention.
    pub fn line(&mut self, line: &str) -> Option<String> {
        let mut note = None;
        if line.contains("Loading ") && line.contains(" mods:") && line.split("Loading ").nth(1).is_some_and(|r| r.split(' ').next().is_some_and(|n| n.parse::<u32>().is_ok())) {
            self.listing = true;
        } else if self.listing {
            if let Some(rest) = line.strip_prefix('\t') {
                let body = rest.strip_prefix("- ").or_else(|| rest.find("-- ").map(|i| &rest[i + 3..]));
                if let Some(id) = body.and_then(|b| b.split(' ').next()) { self.loaded_mods.insert(id.to_lowercase()); }
            } else {
                self.listing = false;
                let missing: Vec<String> = self.expected_mods.iter().filter(|id| !self.loaded_mods.contains(*id)).cloned().collect();
                if !missing.is_empty() {
                    note = Some(format!("{} mod{} did not load ({}). Close Minecraft and press Play again.", missing.len(), if missing.len() > 1 { "s" } else { "" }, missing.iter().take(4).cloned().collect::<Vec<_>>().join(", ")));
                }
                self.missing_mods = Some(missing);
            }
        }
        if line.contains("Caught error loading resourcepacks") && !self.reload_failed {
            self.reload_failed = true;
            note = Some("Resource packs failed to reload (a VulkanMod bug). Restart Minecraft to get your packs back.".into());
        }
        if self.joined.is_none() && ((line.contains("Connecting to ") && line.contains(", ")) || line.contains("Starting integrated minecraft server")) { self.joined = Some(Instant::now()); }
        if self.joined.is_some() {
            if let Some(n) = num_after(line, "[Orbit] FPS dips - ") {
                self.dips += n;
                if let Some(c) = cause(line) { *self.dip_causes.entry(c.into()).or_default() += n; }
            }
            let pause = num_after(line, "Pause - pollEvents - ");
            if let Some(ms) = pause { self.pauses.push(ms); }
            if let Some(ms) = num_after(line, "[Orbit] Hitch - ") { self.hitches.push(ms); }
            if let Some(c) = cause(line) {
                if pause.is_some() { *self.freeze_causes.entry(c.into()).or_default() += 1; }
                else if line.contains("[Orbit] Hitch - ") { *self.hitch_causes.entry(c.into()).or_default() += 1; }
            }
        }
        note
    }

    pub fn play_min(&self) -> f64 {
        match self.joined { Some(j) => (self.ended.unwrap_or_else(Instant::now).duration_since(j).as_secs_f64() / 60.0).max(0.1), None => 0.0 }
    }

    /// The history entry, same fields as main.js summarize().
    pub fn summary(&self, errors: &[String]) -> Value {
        let pm = self.play_min();
        let r1 = |x: f64| (x * 10.0).round() / 10.0;
        let top = |m: &HashMap<String, u64>| m.iter().max_by_key(|e| e.1).map(|(k, v)| json!({ "where": k, "count": v })).unwrap_or(Value::Null);
        json!({
            "at": self.started_ms, "renderer": self.renderer, "playMin": r1(pm),
            "freezes": self.pauses.len(), "perMin": if pm > 0.0 { r1(self.pauses.len() as f64 / pm) } else { 0.0 },
            "worstMs": self.pauses.iter().max().copied().unwrap_or(0), "frozenSec": r1(self.pauses.iter().sum::<u64>() as f64 / 1000.0),
            "hitches": self.hitches.len(), "hitchesPerMin": if pm > 0.0 { r1(self.hitches.len() as f64 / pm) } else { 0.0 },
            "overwolf": self.overwolf, "exitCode": self.exit_code, "freezeCause": top(&self.freeze_causes), "hitchCause": top(&self.hitch_causes),
            "dips": self.dips, "dipCause": top(&self.dip_causes), "missingMods": self.missing_mods.clone().unwrap_or_default(),
            "errors": if self.exit_code.unwrap_or(0) != 0 { errors.iter().rev().take(12).rev().cloned().collect::<Vec<_>>() } else { vec![] },
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn parses_meter_and_mods() {
        let mut s = Session { expected_mods: vec!["sodium".into(), "ixeris".into()], ..Default::default() };
        s.line("[main/INFO]: Loading 2 mods:");
        s.line("\t- sodium 0.6");
        let note = s.line("[main/INFO]: next");
        assert!(note.unwrap().contains("ixeris"));
        s.line("Starting integrated minecraft server version 1.21.11");
        s.line("[Orbit] Pause - pollEvents - 120ms @ net.Foo.bar (1/3)");
        s.line("[Orbit] Hitch - 40ms @ gl.Swap (2/3)");
        s.line("[Orbit] FPS dips - 7 frames @ gl.Swap (1/1)");
        let v = s.summary(&[]);
        assert_eq!(v["freezes"], 1);
        assert_eq!(v["worstMs"], 120);
        assert_eq!(v["hitches"], 1);
        assert_eq!(v["dips"], 7);
        assert_eq!(v["freezeCause"]["where"], "net.Foo.bar");
        assert_eq!(v["missingMods"][0], "ixeris");
    }
}
