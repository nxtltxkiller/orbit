// Modpack version: which Minecraft and Fabric loader the Orbit instance runs. Port of src/versions.js.
// Switching Minecraft parks the current mods in ~/.orbit/modsets/<old>/ and fills mods/ for the new version: its own
// parked set if you played it before, else the same mods from Modrinth (sha1 lookup, sha512-checked downloads).
use crate::net;
use serde_json::{Value, json};
use std::path::Path;

pub const AGENT_MC: &str = "1.21.11";
const META: &str = "https://meta.fabricmc.net/v2/versions";

pub fn game_versions() -> Vec<String> {
    net::get_json(&format!("{META}/game")).ok().and_then(|v| v.as_array().cloned()).unwrap_or_default().iter()
        .filter(|v| v["stable"] == true).filter_map(|v| v["version"].as_str().map(str::to_string)).take(40).collect()
}
pub fn loaders(mc: &str) -> Vec<(String, bool)> {
    net::get_json(&format!("{META}/loader/{mc}")).ok().and_then(|v| v.as_array().cloned()).unwrap_or_default().iter()
        .filter_map(|l| Some((l["loader"]["version"].as_str()?.to_string(), l["loader"]["stable"] == true))).take(40).collect()
}

fn jars(dir: &Path) -> Vec<String> {
    std::fs::read_dir(dir).map(|r| r.flatten().map(|e| e.file_name().to_string_lossy().into_owned())
        .filter(|n| { let l = n.to_lowercase(); l.ends_with(".jar") || l.ends_with(".jar.disabled") }).collect()).unwrap_or_default()
}
fn move_all(from: &Path, to: &Path) -> Result<(), String> {
    std::fs::create_dir_all(to).map_err(|e| e.to_string())?;
    for n in jars(from) { std::fs::rename(from.join(&n), to.join(&n)).map_err(|e| format!("{n}: {e}"))?; }
    Ok(())
}

/// Moves the instance's mods from Minecraft `from` to `to`. CHANGES the mods folder: only from the version picker.
pub fn switch_game(mods: &Path, sets: &Path, from: &str, to: &str, say: &dyn Fn(String)) -> Result<String, String> {
    if from == to { return Ok(String::new()); }
    let (old_set, new_set) = (sets.join(from), sets.join(to));
    if let Err(e) = move_all(mods, &old_set) { let _ = move_all(&old_set, mods); return Err(format!("A mod is in use, nothing changed: {e}")); } // parked, never deleted
    std::fs::create_dir_all(mods).map_err(|e| e.to_string())?;
    let back = jars(&new_set).len();
    if back > 0 {
        if let Err(e) = move_all(&new_set, mods) { let _ = move_all(mods, &new_set); let _ = move_all(&old_set, mods); return Err(format!("A mod is in use, nothing changed: {e}")); }
        return Ok(format!("Minecraft {to}: your {back} mods for it are back."));
    }
    say(format!("Finding your mods for {to}"));
    let files: Vec<(String, String, bool)> = jars(&old_set).into_iter().filter_map(|n| {
        let b = std::fs::read(old_set.join(&n)).ok()?;
        Some((n.clone(), net::sha1_hex(&b), n.to_lowercase().ends_with(".disabled")))
    }).collect();
    let body = json!({ "hashes": files.iter().map(|f| f.1.clone()).collect::<Vec<_>>(), "algorithm": "sha1", "loaders": ["fabric"], "game_versions": [to] });
    let found = match net::post_json("https://api.modrinth.com/v2/version_files/update", &body) {
        Ok(v) => v,
        Err(e) => { move_all(&old_set, mods)?; return Err(format!("Could not reach Modrinth, nothing changed: {e}")); }
    };
    let (mut updated, mut missing) = (0, vec![]);
    for (i, (n, hash, off)) in files.iter().enumerate() {
        say(format!("Downloading mods for {to} {}/{}", i + 1, files.len()));
        let v = &found[hash];
        let file = v["files"].as_array().and_then(|f| f.iter().find(|x| x["primary"] == true).or(f.first())).cloned().unwrap_or(Value::Null);
        let fname = file["filename"].as_str().unwrap_or("");
        let ok_ver = v["game_versions"].as_array().is_some_and(|g| g.iter().any(|x| x == to));
        if fname.is_empty() || !ok_ver || fname.contains(['/', '\\']) || fname.contains("..") { missing.push(n.clone()); continue; }
        let dest = mods.join(format!("{fname}{}", if *off { ".disabled" } else { "" }));
        match file["hashes"]["sha512"].as_str() {
            Some(h) if net::download_verified(file["url"].as_str().unwrap_or(""), ("sha512", h), &dest).is_ok() => updated += 1,
            _ => missing.push(n.clone()),
        }
    }
    let mut msg = format!("Minecraft {to}: {updated} mods updated");
    if !missing.is_empty() { msg += &format!(", {} have no {to} build yet (kept in .orbit/modsets): {}{}", missing.len(), missing.iter().take(6).cloned().collect::<Vec<_>>().join(", "), if missing.len() > 6 { "..." } else { "" }); } else { msg.push('.'); }
    if to != AGENT_MC { msg += &format!(" Orbit's in-game HUD and cosmetics only run on {AGENT_MC}."); }
    Ok(msg)
}
