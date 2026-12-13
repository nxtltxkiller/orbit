// Owner-only Admin backend: signed staff roles (published with gh), GitHub download counts, Orbit players and
// playtime heard on the relay (signature-checked), and made-up demo users. Port of src/admin.js (+ relay.js, ranked.js board).
use super::super::tune::sh;
use base64::Engine;
use ed25519_dalek::{Signer, Verifier};
use serde_json::{Value, json};
use std::path::PathBuf;

const REPO: &str = "nxtltxkiller/orbit-releases";
const TOPIC: &str = "orbit-fx-9d11c15fe764aad5fce5bff5";
const TIERS: [&str; 10] = ["LT5", "HT5", "LT4", "HT4", "LT3", "HT3", "LT2", "HT2", "LT1", "HT1"];
fn home() -> PathBuf { PathBuf::from(std::env::var("USERPROFILE").unwrap_or_else(|_| ".".into())) }
fn owner_dir() -> PathBuf { home().join(".orbit-owner") }

pub fn valid_name(n: &str) -> bool { (1..=16).contains(&n.len()) && n.chars().all(|c| c.is_ascii_alphanumeric() || c == '_') }
pub fn valid_role(r: &str) -> bool { (1..=16).contains(&r.len()) && r.chars().all(|c| c.is_ascii_alphanumeric() || " +&.-".contains(c)) }
pub fn tier_of(sr: i64) -> String { if sr < 1000 { "Unranked".into() } else { TIERS[((sr - 1000) / 100).min(9) as usize].into() } }

pub fn staff() -> Vec<(String, String)> {
    std::fs::read_to_string(owner_dir().join("staff.json")).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()).and_then(|v| v.as_array().cloned()).unwrap_or_default()
        .iter().filter_map(|s| Some((s["name"].as_str()?.to_string(), s["role"].as_str()?.to_string()))).collect()
}

fn signing_key() -> Result<ed25519_dalek::SigningKey, String> {
    let pem = std::fs::read_to_string(owner_dir().join("cape-signing-key.pem")).map_err(|_| "Owner tools only work on the PC with the Orbit signing key.")?;
    let b64: String = pem.lines().filter(|l| !l.starts_with("-----")).collect();
    let der = base64::engine::general_purpose::STANDARD.decode(b64.trim()).map_err(|e| e.to_string())?;
    let seed: [u8; 32] = der.get(der.len().saturating_sub(32)..).and_then(|s| s.try_into().ok()).ok_or("Bad signing key.")?;
    Ok(ed25519_dalek::SigningKey::from_bytes(&seed))
}

/// "name<TAB>role" lines, then "sig<TAB>base64" over everything before it (what the game's Staff.java checks).
pub fn signed_text(list: &[(String, String)], key: &ed25519_dalek::SigningKey) -> String {
    let body = std::iter::once("# Orbit staff roles, signed by the Orbit owner".to_string()).chain(list.iter().map(|(n, r)| format!("{n}\t{r}"))).collect::<Vec<_>>().join("\n");
    let sig = base64::engine::general_purpose::STANDARD.encode(key.sign(body.as_bytes()).to_bytes());
    format!("{body}\nsig\t{sig}\n")
}

fn gh(args: &[&str]) -> Result<String, String> {
    use std::os::windows::process::CommandExt;
    let o = std::process::Command::new("gh").args(args).creation_flags(0x0800_0000).output().map_err(|e| format!("gh: {e}"))?;
    if o.status.success() { Ok(String::from_utf8_lossy(&o.stdout).into()) } else { Err(String::from_utf8_lossy(&o.stderr).trim().to_string()) }
}

/// Saves the list and publishes it (release asset + staff.txt in the repo). PUBLISHES: only from Appoint / Remove.
pub fn set_staff(list: Vec<(String, String)>) -> Result<Vec<(String, String)>, String> {
    let key = signing_key()?;
    let list: Vec<_> = list.into_iter().map(|(n, r)| (n.trim().to_string(), r.trim().to_string())).filter(|(n, r)| valid_name(n) && valid_role(r)).collect();
    std::fs::write(owner_dir().join("staff.json"), serde_json::to_string_pretty(&list.iter().map(|(n, r)| json!({ "name": n, "role": r })).collect::<Vec<_>>()).unwrap()).map_err(|e| e.to_string())?;
    let file = std::env::temp_dir().join("staff.txt");
    let text = signed_text(&list, &key);
    std::fs::write(&file, &text).map_err(|e| e.to_string())?;
    let f = file.display().to_string();
    if gh(&["release", "view", "staff", "--repo", REPO]).is_err() {
        gh(&["release", "create", "staff", "--repo", REPO, "--prerelease", "--latest=false", "--title", "Orbit staff", "--notes", "Signed staff roles shown in game. Managed from the Orbit Admin page."])?;
    }
    gh(&["release", "upload", "staff", &f, "--clobber", "--repo", REPO])?;
    let sha = gh(&["api", &format!("repos/{REPO}/contents/staff.txt")]).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()).and_then(|v| v["sha"].as_str().map(str::to_string)).unwrap_or_default();
    let content = format!("content={}", base64::engine::general_purpose::STANDARD.encode(text.as_bytes()));
    let path = format!("repos/{REPO}/contents/staff.txt");
    let sha_arg = format!("sha={sha}");
    let mut args = vec!["api", "-X", "PUT", path.as_str(), "-f", "message=Update Orbit staff roles", "-f", content.as_str()];
    if !sha.is_empty() { args.extend(["-f", sha_arg.as_str()]); }
    gh(&args)?;
    Ok(list)
}

/// (installer downloads, auto-updates) over every release. Public GitHub API, read-only.
pub fn downloads() -> Result<(i64, i64), String> {
    let v = crate::net::get_json(&format!("https://api.github.com/repos/{REPO}/releases?per_page=100"))?;
    let (mut i, mut u) = (0, 0);
    for r in v.as_array().into_iter().flatten().filter(|r| r["tag_name"] != "staff") {
        for a in r["assets"].as_array().into_iter().flatten() {
            let n = a["download_count"].as_i64().unwrap_or(0);
            match a["name"].as_str() { Some("Orbit-Setup.exe") => i += n, Some("app.zip") => u += n, _ => {} }
        }
    }
    Ok((i, u))
}

/// Relay messages from the last 12 h, oldest first, signature-checked like relay.js (pins read, never written here).
fn relay_messages() -> Vec<(String, i64)> {
    let Ok(r) = crate::net::agent().get(&format!("https://ntfy.sh/{TOPIC}/json?since=12h&poll=1")).call() else { return vec![] };
    let text = r.into_string().unwrap_or_default();
    let mut pins: std::collections::HashMap<String, String> = std::fs::read_to_string(home().join(".orbit\\relay-pins")).unwrap_or_default().lines()
        .filter_map(|l| { let mut p = l.trim().split(' '); Some((p.next()?.to_string(), p.next()?.to_string())) }).collect();
    let url = base64::engine::general_purpose::URL_SAFE_NO_PAD;
    let mut out = vec![];
    for line in text.lines() {
        let Ok(m) = serde_json::from_str::<Value>(line) else { continue };
        let (Some("message"), Some(msg)) = (m["event"].as_str(), m["message"].as_str()) else { continue };
        let at = msg.rfind(" ~");
        let payload = at.map(|a| &msg[..a]).unwrap_or(msg);
        let uuid: String = payload.chars().take(32).collect();
        let ok = match at {
            None => !pins.contains_key(&uuid),
            Some(a) => {
                let ks: Vec<&str> = msg[a + 2..].split(' ').collect();
                ks.len() == 2 && (|| -> Option<bool> {
                    let spki = url.decode(ks[0].trim_end_matches('=')).ok()?;
                    let pk = ed25519_dalek::VerifyingKey::from_bytes(spki.get(spki.len().checked_sub(32)?..)?.try_into().ok()?).ok()?;
                    let sig = ed25519_dalek::Signature::from_slice(&url.decode(ks[1].trim_end_matches('=')).ok()?).ok()?;
                    if pk.verify(payload.as_bytes(), &sig).is_err() { return Some(false); }
                    match pins.get(&uuid) { Some(k) if k != ks[0] => Some(false), Some(_) => Some(true), None => { pins.insert(uuid.clone(), ks[0].into()); Some(true) } }
                })().unwrap_or(false)
            }
        };
        if ok { out.push((payload.to_string(), m["time"].as_i64().unwrap_or(0))); }
    }
    out.sort_by_key(|m| m.1);
    out
}

#[derive(Clone, Debug)]
pub struct Player { pub name: String, pub sr: i64, pub tier: String, pub demo: bool }

/// Orbit players heard in the last 12 h ("<uuid> sr2 <SR> <name> ...") and playtime ("<uuid> pt <min> <name>").
pub fn relay_players() -> (Vec<Player>, Vec<(String, i64)>) {
    let mut board: std::collections::HashMap<String, (Player, i64)> = Default::default();
    let mut pt: std::collections::HashMap<String, (String, i64, i64)> = Default::default();
    for (msg, time) in relay_messages() {
        let p: Vec<&str> = msg.split(' ').collect();
        if p.len() < 4 || p[0].len() != 32 || !p[0].chars().all(|c| c.is_ascii_hexdigit()) || !valid_name(p[3]) { continue; }
        let Ok(n) = p[2].parse::<i64>() else { continue };
        // SR is 0..=99999 like the web; playtime minutes capped at ~19 years so a forged line can't overflow sums
        if n < 0 || n > if p[1] == "sr2" { 99_999 } else { 10_000_000 } { continue; }
        let key = p[0].to_ascii_lowercase();
        if p[1] == "sr2" && board.get(&key).is_none_or(|b| b.1 <= time) { board.insert(key, (Player { name: p[3].into(), sr: n, tier: tier_of(n), demo: false }, time)); }
        else if p[1] == "pt" && p.len() == 4 && pt.get(&key).is_none_or(|b| b.2 <= time) { pt.insert(key, (p[3].into(), n, time)); }
    }
    let mut players: Vec<Player> = board.into_values().map(|b| b.0).collect();
    players.sort_by_key(|p| std::cmp::Reverse(p.sr));
    let mut times: Vec<(String, i64)> = pt.into_values().map(|p| (p.0, p.1)).collect();
    times.sort_by_key(|p| std::cmp::Reverse(p.1));
    (players, times)
}

/// Deterministic made-up players (marked DEMO), the same 1000 the web builds; never saved or sent.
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
            1 => { let (a, b) = (pick(&mut rnd, &A), pick(&mut rnd, &B)); format!("{a}{b}{}", (rnd() * 999.0) as u32) }
            2 => format!("{}_{}", pick(&mut rnd, &A), pick(&mut rnd, &B)).to_lowercase(),
            3 => format!("x{}{}x", pick(&mut rnd, &A), pick(&mut rnd, &B)),
            4 => { let a = pick(&mut rnd, &SOLO); if rnd() < 0.5 { a.to_string() } else { format!("{a}{}", (rnd() * 99.0) as u32) } }
            5 => { let b = pick(&mut rnd, &B).to_lowercase(); let sep = pick(&mut rnd, &["_", "", "."]).replace('.', ""); format!("{b}{sep}{}", pick(&mut rnd, &["pvp", "mc", "yt", "tv", "gg", "ez"])) }
            6 => format!("Its{}{}", pick(&mut rnd, &A), pick(&mut rnd, &B)),
            7 => format!("{}{}", pick(&mut rnd, &A), pick(&mut rnd, &SOLO)),
            _ => format!("{}_{}", pick(&mut rnd, &SOLO).to_lowercase(), 2000 + (rnd() * 12.0) as u32),
        }.chars().take(16).collect();
        if name.len() < 3 || !valid_name(&name) || !used.insert(name.to_lowercase()) { continue; }
        let sr = (900.0 + rnd().powf(1.8) * 1200.0).round() as i64;
        out.push(Player { tier: tier_of(sr), name, sr, demo: true });
    }
    out
}

#[allow(dead_code)]
pub fn open_releases() { sh::open(&format!("https://github.com/{REPO}/releases")); }

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn signing_and_demo() {
        let k = ed25519_dalek::SigningKey::from_bytes(&[3u8; 32]);
        let t = signed_text(&[("inwardo".into(), "CEO".into())], &k);
        let at = t.rfind("\nsig\t").unwrap();
        let sig = base64::engine::general_purpose::STANDARD.decode(t[at + 5..].trim()).unwrap();
        assert!(k.verifying_key().verify(t[..at].as_bytes(), &ed25519_dalek::Signature::from_slice(&sig).unwrap()).is_ok());
        let d = demo_users(1000);
        assert_eq!(d.len(), 1000);
        assert_eq!(d.iter().map(|p| p.name.to_lowercase()).collect::<std::collections::HashSet<_>>().len(), 1000);
        assert_eq!(demo_users(5).iter().map(|p| p.name.clone()).collect::<Vec<_>>(), demo_users(5).iter().map(|p| p.name.clone()).collect::<Vec<_>>());
    }
}
