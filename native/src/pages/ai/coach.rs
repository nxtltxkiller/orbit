// Orbit Coach: reads the fights the game records (instance/fights/*.jsonl, one line per tick) and scores aim, hit
// timing, crits, sprint hits, jump resets, strafing, spacing and trading. Port of src/coach.js. Read-only.
use serde_json::Value;
use std::path::Path;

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

pub struct Fight { pub ticks: Vec<Value>, pub result: String }

#[derive(Default, Debug)]
pub struct Measure { pub vals: Vec<(&'static str, Option<f64>)>, pub fights: usize, pub hits: u32, pub taken: u32, pub seconds: u32 }

pub fn measure(fights: &[Fight]) -> Measure {
    let (mut in_reach, mut on_target, mut hits, mut charged, mut crits, mut sprint_hits, mut clicks, mut taken) = (0u32, 0u32, 0u32, 0u32, 0u32, 0u32, 0f64, 0u32);
    let (mut ground_hurts, mut resets, mut close, mut strafing, mut reach_sum) = (0u32, 0u32, 0u32, 0u32, 0f64);
    let num = |v: &Value| v.as_f64().unwrap_or(0.0);
    let truthy = |v: &Value| match v { Value::Bool(b) => *b, Value::Number(n) => n.as_f64().unwrap_or(0.0) != 0.0, _ => false };
    for f in fights {
        let t = &f.ticks;
        let k = |i: usize| t[i]["k"].as_i64().unwrap_or(0);
        for i in 0..t.len() {
            let x = &t[i];
            let d = num(&x["d"]);
            if d <= 3.2 { in_reach += 1; if truthy(&x["on"]) { on_target += 1; } clicks += num(&x["lc"]); }
            if d <= 4.0 { close += 1; if k(i) & 2 != 0 || k(i) & 8 != 0 { strafing += 1; } }
            if !x["atk"].is_null() {
                hits += 1; reach_sum += d;
                let atk = num(&x["atk"]);
                if atk >= 0.9 { charged += 1; }
                if atk >= 0.9 && !truthy(&x["g"]) && num(&x["vy"]) < 0.0 && !truthy(&x["sp"]) { crits += 1; }
                if truthy(&x["sp"]) { sprint_hits += 1; }
            }
            if truthy(&x["hurt"]) {
                taken += 1;
                if i > 0 && truthy(&t[i - 1]["g"]) {
                    ground_hurts += 1;
                    let jump_at = |j: isize| j >= 0 && (j as usize) < t.len() && k(j as usize) & 16 != 0 && !(j > 0 && k(j as usize - 1) & 16 != 0);
                    if jump_at(i as isize - 1) || jump_at(i as isize) || jump_at(i as isize + 1) { resets += 1; }
                }
            }
        }
    }
    let pct = |a: f64, b: f64| if b > 0.0 { Some((a * 1000.0 / b).round() / 10.0) } else { None };
    Measure {
        vals: vec![("aim", pct(on_target as f64, in_reach as f64)), ("timing", pct(charged as f64, hits as f64)), ("accuracy", pct(hits as f64, clicks)), ("crits", pct(crits as f64, charged as f64)),
            ("sprint", pct(sprint_hits as f64, hits as f64)), ("jr", pct(resets as f64, ground_hurts as f64)), ("strafe", pct(strafing as f64, close as f64)),
            ("spacing", (hits > 0).then(|| (reach_sum / hits as f64 * 100.0).round() / 100.0)),
            ("trade", if taken > 0 { Some((hits as f64 / taken as f64 * 100.0).round() / 100.0) } else if hits > 0 { Some(hits as f64) } else { None })],
        fights: fights.len(), hits, taken, seconds: (fights.iter().map(|f| f.ticks.len()).sum::<usize>() / 20) as u32,
    }
}

pub struct Report { pub scored: Vec<(usize, Option<f64>, Option<f64>)>, pub focus: Vec<usize>, pub wins: usize, pub losses: usize, pub m: Measure }

pub fn report(fights: &[Fight]) -> Report {
    let m = measure(fights);
    let scored: Vec<(usize, Option<f64>, Option<f64>)> = SKILLS.iter().enumerate().map(|(i, s)| { let v = m.vals.iter().find(|x| x.0 == s.id).and_then(|x| x.1); (i, v, v.map(|v| (v / s.target).clamp(0.0, 1.25))) }).collect();
    let mut rated: Vec<_> = scored.iter().filter_map(|(i, _, s)| s.map(|s| (*i, s))).collect();
    rated.sort_by(|a, b| a.1.total_cmp(&b.1));
    Report { focus: rated.iter().filter(|r| r.1 < 1.0).take(3).map(|r| r.0).collect(), wins: fights.iter().filter(|f| f.result == "won").count(), losses: fights.iter().filter(|f| f.result == "lost").count(), scored, m }
}

/// The last 40 real fights (at least 5 s), newest first.
pub fn load(instance: &Path) -> Vec<Fight> {
    let dir = instance.join("fights");
    let mut files: Vec<_> = std::fs::read_dir(&dir).map(|r| r.flatten().map(|e| e.path()).filter(|p| p.extension().is_some_and(|x| x == "jsonl")).collect()).unwrap_or_default();
    files.sort();
    files.reverse();
    let mut out = vec![];
    for f in files {
        if out.len() >= 40 { break; }
        let Ok(text) = std::fs::read_to_string(&f) else { continue };
        let mut fight = Fight { ticks: vec![], result: String::new() };
        for l in text.lines() {
            let Ok(o) = serde_json::from_str::<Value>(l) else { continue };
            if !o["v"].is_null() { continue; }
            if let Some(r) = o["result"].as_str() { fight.result = r.into(); } else if !o["t"].is_null() { fight.ticks.push(o); }
        }
        if fight.ticks.len() >= 100 { out.push(fight); }
    }
    out
}

pub fn yt(q: &str) -> String { format!("https://www.youtube.com/results?search_query={}", crate::net::enc(q)) }

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    #[test]
    fn same_numbers_as_coach_js() {
        let mut ticks = vec![];
        for t in 0..200i64 {
            let mut x = json!({ "t": t, "d": 2.8, "on": t % 2, "lc": if t % 10 == 0 { 2 } else { 0 }, "k": if t % 4 == 0 { 2 } else { 1 }, "g": 1, "vy": 0, "sp": 0 });
            if t % 20 == 0 { x["atk"] = 1.into(); x["sp"] = 1.into(); }
            if t % 50 == 5 { x["atk"] = 1.into(); x["sp"] = 0.into(); x["g"] = 0.into(); x["vy"] = json!(-0.3); }
            if t % 33 == 10 { x["hurt"] = 1.into(); if (t / 33) % 2 == 0 { x["k"] = (x["k"].as_i64().unwrap() | 16).into(); } }
            ticks.push(x);
        }
        let m = measure(&[Fight { ticks, result: "won".into() }]);
        let v = |id: &str| m.vals.iter().find(|x| x.0 == id).unwrap().1.unwrap();
        assert_eq!(v("aim"), 50.0); assert_eq!(v("timing"), 100.0); assert_eq!(v("crits"), 28.6); assert_eq!(v("jr"), 50.0); assert_eq!(v("trade"), 2.33);
    }
}
