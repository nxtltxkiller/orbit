// The winter calendar and Points shop (port of src/winter.js). Same file and rules as the agent's Winter.java:
// ~/.orbit/winter.properties, points = 100 + minutes played (earned) + 50 per event day - spent.
// The agent counts minutes and days; the launcher only reads, and buys (bought + spent).
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};

pub const DAY_MIN: i64 = 15;
const DAY_BONUS: i64 = 50;
const START: i64 = 100;
pub const SEASON_DAYS: usize = 27;
/// (cape id, name, days needed (0 = Christmas Day special), price (0 = not for sale)): same order as Winter.CAL
pub const CAL: [(&str, &str, usize, i64); 11] = [
    ("pack-xmas-snowflake", "Snowflake", 3, 300), ("pack-xmas-candycane", "Candy Cane", 6, 400), ("pack-xmas-ornament", "Ornament", 9, 500),
    ("pack-xmas-wreath", "Wreath", 12, 600), ("pack-xmas-gingerbread", "Gingerbread", 15, 700), ("pack-xmas-village", "Snowy Village", 18, 800),
    ("pack-xmas-sleigh", "Sleigh Ride", 21, 900), ("pack-xmas-tree", "Christmas Tree", 24, 1000), ("pack-xmas-northstar", "Christmas Star", 0, 0),
    ("pack-xmas-newyear", "New Year", 27, 0), ("jobapp", "Job Cape", 27, 0)];

#[derive(Clone, Debug)]
pub struct Reward { pub id: &'static str, pub name: &'static str, pub need: usize, pub price: i64, pub earned: bool, pub bought: bool, pub owned: bool, pub special: bool }

#[derive(Clone, Debug)]
pub struct Winter {
    pub points: i64, pub days: usize, pub today_minutes: i64, pub today_counted: bool, pub in_season: bool,
    pub rewards: Vec<Reward>, pub next: Option<usize>, pub tryhard: bool,
}

pub fn file() -> PathBuf {
    std::env::var("ORBIT_WINTER_FILE").map(PathBuf::from).unwrap_or_else(|_| PathBuf::from(std::env::var("USERPROFILE").unwrap_or_default()).join(".orbit").join("winter.properties"))
}

pub fn read(path: &Path) -> BTreeMap<String, String> {
    let mut p = BTreeMap::new();
    for l in std::fs::read_to_string(path).unwrap_or_default().lines() {
        if l.starts_with('#') { continue; }
        if let Some(i) = l.find('=').filter(|i| *i > 0) { p.insert(l[..i].trim().to_string(), l[i + 1..].trim().to_string()); }
    }
    p
}

fn write(path: &Path, p: &BTreeMap<String, String>) -> std::io::Result<()> {
    if let Some(d) = path.parent() { std::fs::create_dir_all(d)?; }
    let tmp = path.with_extension("properties.tmp");
    std::fs::write(&tmp, p.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("\n") + "\n")?;
    std::fs::rename(&tmp, path)
}

fn list(p: &BTreeMap<String, String>, k: &str) -> Vec<String> { p.get(k).map(|v| v.split(',').map(|s| s.trim().to_string()).filter(|s| !s.is_empty()).collect()).unwrap_or_default() }
fn num(p: &BTreeMap<String, String>, k: &str) -> i64 { p.get(k).and_then(|v| v.parse::<f64>().ok()).unwrap_or(0.0) as i64 }

/// `today` = local "YYYY-MM-DD"; `month`/`day` = today's local date (season: December and 1 January).
pub fn compute(p: &BTreeMap<String, String>, today: &str, month: u32, day: u32) -> Winter {
    let days = list(p, "days");
    let bought = list(p, "bought");
    let points = START + num(p, "earned") + DAY_BONUS * days.len() as i64 - num(p, "spent");
    let christmas = days.iter().any(|d| d.ends_with("-12-25"));
    let rewards: Vec<Reward> = CAL.iter().map(|&(id, name, need, price)| {
        let earned = if id == "pack-xmas-northstar" { christmas } else { days.len() >= need };
        let b = bought.iter().any(|x| x == id);
        Reward { id, name, need, price, earned, bought: b, owned: earned || b, special: id == "pack-xmas-northstar" }
    }).collect();
    let next = rewards.iter().enumerate().filter(|(_, r)| r.need > days.len()).min_by_key(|(_, r)| r.need).map(|(i, _)| i);
    Winter {
        points, days: days.len(), today_minutes: if p.get("today").map(String::as_str) == Some(today) { num(p, "todayMin") } else { 0 },
        today_counted: days.iter().any(|d| d == today), in_season: month == 12 || (month == 1 && day == 1), rewards, next, tryhard: days.len() >= SEASON_DAYS,
    }
}

/// Buys a missed cape with points; returns the new state.
pub fn buy(path: &Path, id: &str, today: &str, month: u32, day: u32) -> Result<Winter, String> {
    let mut p = read(path);
    let row = CAL.iter().find(|r| r.0 == id).ok_or("Not a winter cape.")?;
    if row.3 == 0 { return Err("This one can only be earned by playing.".into()); }
    let s = compute(&p, today, month, day);
    if s.rewards.iter().any(|r| r.id == id && r.owned) { return Err("You already own it.".into()); }
    if s.points < row.3 { return Err(format!("Not enough points: it costs {}, you have {}.", row.3, s.points)); }
    let mut b = list(&p, "bought");
    b.push(id.to_string());
    p.insert("bought".into(), b.join(","));
    p.insert("spent".into(), (num(&p, "spent") + row.3).to_string());
    let after = compute(&p, today, month, day);
    p.insert("owned".into(), after.rewards.iter().filter(|r| r.owned).map(|r| r.id).collect::<Vec<_>>().join(",")); // what the Skins page unlocks
    write(path, &p).map_err(|e| format!("Couldn't save: {e}"))?;
    Ok(after)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn same_rules_as_winter_js() {
        let mut p = BTreeMap::new();
        for (k, v) in [("days", "2026-12-03,2026-12-04,2026-12-05,2026-12-06,2026-12-07,2026-12-25"), ("earned", "600"), ("spent", "400"), ("bought", "pack-xmas-ornament")] { p.insert(k.to_string(), v.to_string()); }
        let s = compute(&p, "2026-12-11", 12, 11);
        assert_eq!(s.points, 100 + 600 + 300 - 400);
        let own = |id: &str| s.rewards.iter().find(|r| r.id == id).unwrap().owned;
        assert!(!s.tryhard && !own("jobapp") && own("pack-xmas-candycane") && own("pack-xmas-ornament") && own("pack-xmas-northstar") && !own("pack-xmas-wreath"));
        assert_eq!(s.rewards[s.next.unwrap()].id, "pack-xmas-ornament"); // next by days, even though it was bought
        // buying (temp file only)
        let tmp = std::env::temp_dir().join(format!("orbit-winter-test-{}.properties", std::process::id()));
        write(&tmp, &p).unwrap();
        assert!(buy(&tmp, "pack-xmas-northstar", "2026-12-11", 12, 11).is_err());
        let after = buy(&tmp, "pack-xmas-wreath", "2026-12-11", 12, 11).unwrap();
        assert_eq!(after.points, 600 - 600);
        assert!(read(&tmp)["owned"].contains("pack-xmas-wreath"));
        assert!(buy(&tmp, "pack-xmas-gingerbread", "2026-12-11", 12, 11).unwrap_err().starts_with("Not enough points"));
        let _ = std::fs::remove_file(&tmp);
    }
}
