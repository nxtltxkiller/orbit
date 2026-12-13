// Setups (Lunar/Dawn-style profiles): named bundles of how the game is set up, kept in ~/.orbit/setups/<name>/:
//   hud.properties       Orbit HUD layout, perf profile and FPS experiment settings (config/orbit/hud.properties)
//   options.txt          keybinds, video options and the resource pack order (resourcePacks:)
//   sodium-options.json  Sodium (render-ahead and the rest), when the instance has one
//   setup.json           { renderer, overrides }: which mods are on (settings.json's per-renderer switches)
// Switching saves the live state into the setup that was active, backs everything up to setups/.backups/<time>/,
// then writes the chosen one into the instance. Only ever called when no game runs (the caller checks).
// Every write is atomic (temp file + rename); a deleted setup goes to setups/.trash, never straight away.
use serde_json::{Value, json};
use std::path::{Path, PathBuf};

/// (file in the setup folder, path inside the instance)
pub const FILES: &[(&str, &str)] = &[("hud.properties", "config/orbit/hud.properties"), ("options.txt", "options.txt"), ("sodium-options.json", "config/sodium-options.json")];
const KEEP_BACKUPS: usize = 10;

pub fn root(data: &Path) -> PathBuf { data.join("setups") }
fn now_ms() -> u128 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis()).unwrap_or(0) }

/// A usable setup name: 1-32 letters, digits, spaces, - or _ (trimmed), so it is always a plain folder name.
pub fn valid_name(s: &str) -> Option<String> {
    let t = s.trim();
    (!t.is_empty() && t.len() <= 32 && t.chars().all(|c| c.is_ascii_alphanumeric() || c == ' ' || c == '-' || c == '_')).then(|| t.to_string())
}

/// Setup names, sorted (case-insensitive).
pub fn list(data: &Path) -> Vec<String> {
    let mut v: Vec<String> = std::fs::read_dir(root(data)).map(|d| d.flatten()
        .filter(|e| e.path().join("setup.json").is_file())
        .map(|e| e.file_name().to_string_lossy().into_owned())
        .filter(|n| valid_name(n).as_deref() == Some(n.as_str())).collect()).unwrap_or_default();
    v.sort_by_key(|n| n.to_lowercase());
    v
}

/// Atomic file write: temp file next to it, then rename over.
pub fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(p) = path.parent() { std::fs::create_dir_all(p).map_err(|e| format!("{}: {e}", p.display()))?; }
    let tmp = path.with_extension(format!("orbit-tmp{}", now_ms()));
    std::fs::write(&tmp, bytes).map_err(|e| format!("{}: {e}", tmp.display()))?;
    std::fs::rename(&tmp, path).map_err(|e| { let _ = std::fs::remove_file(&tmp); format!("{}: {e}", path.display()) })
}

/// Copies the instance's files + the mod switches into folder `dir` (which must not exist yet).
fn snapshot(dir: &Path, inst: &Path, settings: &Value) -> Result<(), String> {
    std::fs::create_dir_all(dir).map_err(|e| format!("{}: {e}", dir.display()))?;
    for (name, rel) in FILES {
        let src = inst.join(rel);
        if src.is_file() { std::fs::copy(&src, dir.join(name)).map_err(|e| format!("{}: {e}", src.display()))?; }
    }
    let meta = json!({ "renderer": settings["renderer"].as_str().unwrap_or("opengl"), "overrides": settings["overrides"].as_object().cloned().unwrap_or_default(), "saved": now_ms() as u64 });
    std::fs::write(dir.join("setup.json"), serde_json::to_vec_pretty(&meta).unwrap()).map_err(|e| e.to_string())
}

/// Builds `final_dir` in a temp folder, then swaps it in (the old one is removed only after the swap).
fn replace_dir(final_dir: &Path, build: impl FnOnce(&Path) -> Result<(), String>) -> Result<(), String> {
    let r = final_dir.parent().ok_or("bad path")?;
    let stamp = now_ms();
    let tmp = r.join(format!(".tmp-{stamp}"));
    if let Err(e) = build(&tmp) { let _ = std::fs::remove_dir_all(&tmp); return Err(e); }
    let old = r.join(format!(".old-{stamp}"));
    let had = final_dir.exists();
    if had { std::fs::rename(final_dir, &old).map_err(|e| { let _ = std::fs::remove_dir_all(&tmp); format!("{}: {e}", final_dir.display()) })?; }
    if let Err(e) = std::fs::rename(&tmp, final_dir) {
        if had { let _ = std::fs::rename(&old, final_dir); }
        let _ = std::fs::remove_dir_all(&tmp);
        return Err(format!("{}: {e}", final_dir.display()));
    }
    if had { let _ = std::fs::remove_dir_all(&old); }
    Ok(())
}

/// Saves the current state as setup `name` (overwrites a setup of that name).
pub fn save(data: &Path, inst: &Path, settings: &Value, name: &str) -> Result<(), String> {
    let n = valid_name(name).ok_or("Use 1-32 letters, digits, spaces, - or _.")?;
    replace_dir(&root(data).join(&n), |d| snapshot(d, inst, settings))
}

/// "Save current as new": the live state becomes setup `name`, and the active one (it is what the game has now).
pub fn save_new(data: &Path, inst: &Path, settings: &mut Value, name: &str) -> Result<String, String> {
    let n = valid_name(name).ok_or("Use 1-32 letters, digits, spaces, - or _.")?;
    if list(data).iter().any(|x| x.eq_ignore_ascii_case(&n)) { return Err(format!("{n} already exists: pick another name.")); }
    save(data, inst, settings, &n)?;
    settings["setup"] = n.clone().into();
    Ok(n)
}

/// First visit: the current state becomes "Default" and is marked active.
pub fn ensure_default(data: &Path, inst: &Path, settings: &mut Value) -> Result<bool, String> {
    if !list(data).is_empty() {
        if settings["setup"].as_str().is_none_or(|s| !list(data).iter().any(|n| n == s)) { settings["setup"] = list(data)[0].clone().into(); return Ok(true); }
        return Ok(false);
    }
    save(data, inst, settings, "Default")?;
    settings["setup"] = "Default".into();
    Ok(true)
}

pub fn duplicate(data: &Path, from: &str, to: &str) -> Result<(), String> {
    let to = valid_name(to).ok_or("Use 1-32 letters, digits, spaces, - or _.")?;
    let src = root(data).join(from);
    if !src.join("setup.json").is_file() { return Err(format!("No setup called {from}.")); }
    if root(data).join(&to).exists() { return Err(format!("{to} already exists.")); }
    replace_dir(&root(data).join(&to), |d| {
        std::fs::create_dir_all(d).map_err(|e| e.to_string())?;
        for f in std::fs::read_dir(&src).map_err(|e| e.to_string())?.flatten() {
            if f.path().is_file() { std::fs::copy(f.path(), d.join(f.file_name())).map_err(|e| e.to_string())?; }
        }
        Ok(())
    })
}

/// Moves the setup to setups/.trash (recoverable by hand). The active setup can't be deleted.
pub fn delete(data: &Path, settings: &Value, name: &str) -> Result<(), String> {
    if settings["setup"].as_str() == Some(name) { return Err("Switch to another setup first.".into()); }
    let src = root(data).join(name);
    if valid_name(name).as_deref() != Some(name) || !src.is_dir() { return Err(format!("No setup called {name}.")); }
    let trash = root(data).join(".trash");
    std::fs::create_dir_all(&trash).map_err(|e| e.to_string())?;
    std::fs::rename(&src, trash.join(format!("{name}-{}", now_ms()))).map_err(|e| e.to_string())
}

/// Writes setup `name` into the instance (after a backup of what is there now) and its mod switches into settings.
fn apply(data: &Path, inst: &Path, settings: &mut Value, name: &str) -> Result<(), String> {
    let dir = root(data).join(name);
    let meta: Value = std::fs::read_to_string(dir.join("setup.json")).ok().and_then(|t| serde_json::from_str(&t).ok()).ok_or(format!("Setup {name} is damaged (setup.json)."))?;
    // backup first: the instance files and the switches as they are now
    let backups = root(data).join(".backups");
    snapshot(&backups.join(now_ms().to_string()), inst, settings)?;
    let mut old: Vec<PathBuf> = std::fs::read_dir(&backups).map(|d| d.flatten().map(|e| e.path()).collect()).unwrap_or_default();
    old.sort();
    while old.len() > KEEP_BACKUPS { let _ = std::fs::remove_dir_all(old.remove(0)); }
    for (file, rel) in FILES {
        let src = dir.join(file);
        if !src.is_file() { continue; }   // a setup saved without Sodium leaves today's Sodium file alone
        let bytes = std::fs::read(&src).map_err(|e| format!("{}: {e}", src.display()))?;
        write_atomic(&inst.join(rel), &bytes)?;
    }
    if let Some(r) = meta["renderer"].as_str() { settings["renderer"] = r.into(); }
    if let Some(o) = meta["overrides"].as_object() { settings["overrides"] = Value::Object(o.clone()); }
    settings["setup"] = name.into();
    Ok(())
}

/// Switches to `to`: the live state is saved into the active setup first (so its changes made in game are kept),
/// then `to` is applied. Ok(false) = already active. The caller makes sure no game runs and persists settings.
pub fn switch(data: &Path, inst: &Path, settings: &mut Value, to: &str) -> Result<bool, String> {
    if !root(data).join(to).join("setup.json").is_file() { return Err(format!("No setup called {to}.")); }
    let cur = settings["setup"].as_str().map(str::to_string);
    if cur.as_deref() == Some(to) { return Ok(false); }
    if let Some(c) = cur.filter(|c| root(data).join(c).join("setup.json").is_file()) { save(data, inst, settings, &c)?; }
    apply(data, inst, settings, to)?;
    Ok(true)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tmp(tag: &str) -> PathBuf {
        let d = std::env::temp_dir().join(format!("orbit-setups-{tag}-{}", now_ms()));
        std::fs::create_dir_all(d.join("inst/config/orbit")).unwrap();
        d
    }
    fn put(inst: &Path, hud: &str, opts: &str) {
        std::fs::write(inst.join("config/orbit/hud.properties"), hud).unwrap();
        std::fs::write(inst.join("options.txt"), opts).unwrap();
    }
    fn read(p: PathBuf) -> String { std::fs::read_to_string(p).unwrap() }

    #[test]
    fn names() {
        assert_eq!(valid_name("  Bedwars 1 "), Some("Bedwars 1".into()));
        for bad in ["", "..", "a/b", "a\\b", ".hidden", "x".repeat(33).as_str(), "con:"] { assert_eq!(valid_name(bad), None, "{bad}"); }
    }

    #[test]
    fn default_switch_keeps_both_and_backs_up() {
        let d = tmp("switch");
        let (data, inst) = (d.join("data"), d.join("inst"));
        put(&inst, "perf.profile=balanced\n", "resourcePacks:[\"vanilla\"]\nkey_key.jump:key.keyboard.space\n");
        let mut s = json!({ "renderer": "opengl", "overrides": { "opengl:sodium": true } });
        assert!(ensure_default(&data, &inst, &mut s).unwrap());
        assert_eq!(s["setup"], "Default");
        assert!(!ensure_default(&data, &inst, &mut s).unwrap());
        // a PvP setup: different HUD, packs and mods
        put(&inst, "perf.profile=competitive\n", "resourcePacks:[\"vanilla\",\"file/pvp.zip\"]\n");
        s["overrides"] = json!({ "opengl:sodium": false });
        assert_eq!(save_new(&data, &inst, &mut s, "PvP").unwrap(), "PvP");
        assert_eq!(s["setup"], "PvP");
        assert!(save_new(&data, &inst, &mut s, "pvp").is_err());
        // back to Default (PvP keeps its files), then edit the live HUD: switching to PvP saves that edit into Default first
        assert!(switch(&data, &inst, &mut s, "Default").unwrap());
        assert_eq!(read(root(&data).join("PvP/hud.properties")), "perf.profile=competitive\n");
        assert_eq!(read(inst.join("config/orbit/hud.properties")), "perf.profile=balanced\n");
        assert_eq!(s["overrides"]["opengl:sodium"], true);
        std::fs::write(inst.join("config/orbit/hud.properties"), "perf.profile=stable\n").unwrap();
        assert!(switch(&data, &inst, &mut s, "PvP").unwrap());
        assert_eq!(s["setup"], "PvP");
        assert_eq!(s["overrides"]["opengl:sodium"], false);
        assert!(read(inst.join("options.txt")).contains("file/pvp.zip"));
        assert_eq!(read(root(&data).join("Default/hud.properties")), "perf.profile=stable\n");
        assert!(!switch(&data, &inst, &mut s, "PvP").unwrap(), "already active");
        assert!(std::fs::read_dir(root(&data).join(".backups")).unwrap().count() >= 2);
        // duplicate / delete
        duplicate(&data, "PvP", "PvP 2").unwrap();
        assert!(duplicate(&data, "PvP", "PvP 2").is_err());
        assert_eq!(list(&data), vec!["Default", "PvP", "PvP 2"]);
        assert!(delete(&data, &s, "PvP").is_err(), "active");
        delete(&data, &s, "PvP 2").unwrap();
        assert_eq!(list(&data), vec!["Default", "PvP"]);
        assert!(switch(&data, &inst, &mut s, "Nope").is_err());
        let _ = std::fs::remove_dir_all(&d);
    }
}
