// Modrinth: search, which projects are already on disk, install (with required dependencies) and remove.
// Port of src/modrinth.js (+ the modpack search of src/instances.js). Every download is checked against
// Modrinth's SHA-512 before it lands. Other pages (Play's "Popular on Modrinth", Modpacks) reuse this.
#![allow(dead_code)]
use crate::net;
use serde_json::{Value, json};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

pub(crate) const API: &str = "https://api.modrinth.com/v2";
/// The game version Orbit's own instance runs (P.MC_VERSION).
static GAME: Mutex<String> = Mutex::new(String::new());
pub(crate) fn set_mc(v: &str) { *GAME.lock().unwrap() = v.to_string(); } // whenever the settings are read or saved
pub(crate) fn mc() -> String { let g = GAME.lock().unwrap(); if g.is_empty() { "1.21.11".into() } else { g.clone() } }

/// Where each project type lives in the instance, and which loaders Modrinth should match.
pub(crate) fn type_dir(kind: &str) -> (&'static str, &'static [&'static str]) {
    match kind {
        "resourcepack" => ("resourcepacks", &["minecraft"]),
        "shader" => ("shaderpacks", &["iris", "optifine"]),
        _ => ("mods", &["fabric"]),
    }
}
const KINDS: [&str; 3] = ["mod", "resourcepack", "shader"];

#[derive(Clone, Debug, Default)]
pub(crate) struct Hit {
    pub id: String,
    pub slug: String,
    pub title: String,
    pub author: String,
    pub description: String,
    pub downloads: u64,
    pub follows: u64,
    pub icon: Option<String>,
    pub categories: Vec<String>,
    pub kind: String,
    /// Newest game version it lists (modpacks show it on the card).
    pub version: Option<String>,
}

/// One page of search results. kind = mod | resourcepack | shader | modpack; sort = relevance | downloads | follows | updated | newest.
/// Mods, packs and shaders are limited to what's built for the chosen Minecraft (mods: Fabric); modpacks to Fabric ones.
pub(crate) fn search(query: &str, kind: &str, sort: &str, offset: usize, limit: usize) -> Result<(u64, Vec<Hit>), String> {
    let mc = mc();
    let facets = if kind == "modpack" { json!([["project_type:modpack"], ["categories:fabric"]]) }
        else if kind == "mod" { json!([[format!("project_type:{kind}")], [format!("versions:{mc}")], ["categories:fabric"]]) }
        else { json!([[format!("project_type:{kind}")], [format!("versions:{mc}")]]) };
    let url = format!("{API}/search?query={}&facets={}&index={}&offset={offset}&limit={limit}", net::enc(query), net::enc(&facets.to_string()), net::enc(sort));
    let d = net::get_json(&url).map_err(|e| format!("Modrinth: {e}"))?;
    Ok((d["total_hits"].as_u64().unwrap_or(0), d["hits"].as_array().map(|a| a.iter().map(parse_hit).collect()).unwrap_or_default()))
}

fn parse_hit(h: &Value) -> Hit {
    let s = |k: &str| h[k].as_str().unwrap_or("").to_string();
    let cats = if h["display_categories"].as_array().is_some_and(|a| !a.is_empty()) { &h["display_categories"] } else { &h["categories"] };
    Hit {
        id: s("project_id"), slug: s("slug"), title: s("title"), author: s("author"), description: s("description"),
        downloads: h["downloads"].as_u64().unwrap_or(0), follows: h["follows"].as_u64().unwrap_or(0),
        icon: h["icon_url"].as_str().filter(|u| !u.is_empty()).map(str::to_string),
        categories: cats.as_array().map(|a| a.iter().filter_map(|c| c.as_str().map(str::to_string)).take(4).collect()).unwrap_or_default(),
        kind: s("project_type"),
        version: h["versions"].as_array().and_then(|a| a.last()).and_then(|v| v.as_str()).map(str::to_string),
    }
}

/// 12.3M / 456K / 789, like the web's fmtNum.
pub(crate) fn fmt_num(n: u64) -> String {
    if n >= 1_000_000 { format!("{:.1}M", n as f64 / 1e6) } else if n >= 1000 { format!("{}K", (n as f64 / 1e3).round()) } else { n.to_string() }
}

// ---------------------------------------------------------------- what's on disk

#[derive(Clone, Debug)]
pub(crate) struct Have { pub file: Option<PathBuf>, pub kind: String, pub version_id: String }
pub(crate) type HaveMap = HashMap<String, Have>;

static SHA1_CACHE: Mutex<Option<HashMap<String, String>>> = Mutex::new(None);
fn sha1_file(file: &Path) -> Option<String> {
    let m = fs::metadata(file).ok()?;
    let key = format!("{}|{}|{:?}", file.display(), m.len(), m.modified().ok());
    if let Some(h) = SHA1_CACHE.lock().unwrap().get_or_insert_with(HashMap::new).get(&key) { return Some(h.clone()); }
    let h = net::sha1_hex(&fs::read(file).ok()?);
    SHA1_CACHE.lock().unwrap().as_mut().unwrap().insert(key, h.clone());
    Some(h)
}

fn is_content(name: &str) -> bool {
    let l = name.to_lowercase();
    let l = l.strip_suffix(".disabled").unwrap_or(&l);
    l.ends_with(".jar") || l.ends_with(".zip")
}

/// Modrinth projects already in the instance (mods, resource packs, shaders), matched by file hash so
/// mods imported from Lunar count too. project id -> where it is.
pub(crate) fn installed(instance: &Path) -> Result<HaveMap, String> {
    let mut files: Vec<(String, PathBuf, String)> = Vec::new();
    for kind in KINDS {
        let dir = instance.join(type_dir(kind).0);
        let Ok(rd) = fs::read_dir(&dir) else { continue };
        for e in rd.flatten() {
            let n = e.file_name().to_string_lossy().into_owned();
            if !is_content(&n) { continue; }
            if let Some(h) = sha1_file(&e.path()) { files.push((kind.to_string(), e.path(), h)); }
        }
    }
    if files.is_empty() { return Ok(HashMap::new()); }
    let found = net::post_json(&format!("{API}/version_files"), &json!({ "hashes": files.iter().map(|f| &f.2).collect::<Vec<_>>(), "algorithm": "sha1" }))?;
    let mut map = HashMap::new();
    for (kind, file, hash) in files {
        let v = &found[&hash];
        if let Some(pid) = v["project_id"].as_str() {
            map.insert(pid.to_string(), Have { file: Some(file), kind, version_id: v["id"].as_str().unwrap_or("").into() });
        }
    }
    Ok(map)
}

// ---------------------------------------------------------------- install / remove

/// Versions held back on purpose (src/modrinth.js PINS): Entity Culling 1.11+ dropped an API ClientProjectiles
/// still calls (crash on joining a world, 2026-12-05). Lift once ClientProjectiles is updated.
const PINS: &[(&str, &str)] = &[("entityculling", "1.10.5"), ("NNAgCjsB", "1.10.5")];

#[derive(Clone, Debug)]
pub(crate) struct Done { pub project_id: String, pub file: String, pub version: String }

/// A file name Modrinth gave us that is safe to join onto a folder.
pub(crate) fn safe_name(n: &str) -> bool { !n.is_empty() && !n.contains(['/', '\\']) && !n.contains("..") && !n.contains(':') }

/// Writes `bytes` to `dest` only if they match Modrinth's hashes (sha512, else sha1). Never writes on a mismatch.
pub(crate) fn save_verified(bytes: &[u8], hashes: &Value, dest: &Path) -> Result<(), String> {
    let name = dest.file_name().map(|f| f.to_string_lossy().into_owned()).unwrap_or_default();
    let ok = if let Some(h) = hashes["sha512"].as_str() { net::sha512_hex(bytes).eq_ignore_ascii_case(h) }
        else if let Some(h) = hashes["sha1"].as_str() { net::sha1_hex(bytes).eq_ignore_ascii_case(h) }
        else { return Err(format!("{name} has no checksum on Modrinth; nothing was installed.")) };
    if !ok { return Err(format!("{name} failed its hash check; nothing was installed.")); }
    if let Some(d) = dest.parent() { fs::create_dir_all(d).map_err(|e| e.to_string())?; }
    let tmp = dest.with_extension("part");
    fs::write(&tmp, bytes).map_err(|e| e.to_string())?;
    fs::rename(&tmp, dest).map_err(|e| { let _ = fs::remove_file(&tmp); e.to_string() })
}

/// Installs the newest 1.21.11 build of a project into `instance` (Orbit's game folder), plus its required
/// dependencies for mods. `have` (from installed()) is updated; ids already in it are skipped.
/// `data` = ~/.orbit: a mod that replaces another copy of the same mod id parks the old jar in mods-replaced.
pub(crate) fn install(instance: &Path, data: &Path, project: &str, kind: &str, have: &mut HaveMap, depth: u32) -> Result<Vec<Done>, String> {
    let (dir_name, loaders) = type_dir(kind);
    let mc = mc();
    let url = format!("{API}/project/{}/version?loaders={}&game_versions={}", net::enc(project), net::enc(&json!(loaders).to_string()), net::enc(&json!([mc]).to_string()));
    let versions = net::get_json(&url)?;
    let versions = versions.as_array().cloned().unwrap_or_default();
    if versions.is_empty() { return Err(format!("No {}{mc} version of this on Modrinth.", if kind == "mod" { "Fabric " } else { "" })); }
    let pin = PINS.iter().find(|p| p.0 == project).map(|p| p.1);
    let v = pin.and_then(|p| versions.iter().find(|x| x["version_number"] == p))
        .or_else(|| versions.iter().find(|x| x["version_type"] == "release")).unwrap_or(&versions[0]);
    let files = v["files"].as_array().cloned().unwrap_or_default();
    let f = files.iter().find(|x| x["primary"] == true).or(files.first()).ok_or("Modrinth listed no file.")?;
    let filename = f["filename"].as_str().unwrap_or("");
    if !safe_name(filename) { return Err("Modrinth returned an unusable file name.".into()); }
    let bytes = net::get_bytes(f["url"].as_str().ok_or("Modrinth listed no download.")?)?;
    let dir = instance.join(dir_name);
    let dest = dir.join(filename);
    save_verified(&bytes, &f["hashes"], &dest)?;
    let version_id = v["id"].as_str().unwrap_or("").to_string();
    // The same mod id under another file name (Lunar's copies differ from Modrinth's): Fabric refuses duplicates.
    // A dependency already there is kept and the download dropped; a mod the player asked for replaces the old copy,
    // which is moved to ~/.orbit/mods-replaced rather than deleted.
    if kind == "mod" {
        if let Some(id) = crate::mods::read_mod_info(&dest).map(|i| i.id) {
            let others: Vec<PathBuf> = fs::read_dir(&dir).map(|rd| rd.flatten().map(|e| e.path()).filter(|p| {
                let n = p.file_name().map(|n| n.to_string_lossy().to_lowercase()).unwrap_or_default();
                *p != dest && (n.ends_with(".jar") || n.ends_with(".jar.disabled")) && crate::mods::read_mod_info(p).is_some_and(|i| i.id == id)
            }).collect()).unwrap_or_default();
            if !others.is_empty() && depth > 0 {
                let _ = fs::remove_file(&dest);
                have.insert(project.into(), Have { file: None, kind: kind.into(), version_id });
                return Ok(vec![]);
            }
            if !others.is_empty() {
                let keep = data.join("mods-replaced");
                fs::create_dir_all(&keep).map_err(|e| e.to_string())?;
                for o in others { let Some(n) = o.file_name().map(|n| n.to_string_lossy().into_owned()) else { continue }; let _ = fs::rename(&o, crate::modcheck::unique_in(&keep, &n)); }
            }
        }
    }
    if let Some(old) = have.get(project).and_then(|h| h.file.clone()) { if old != dest && old.exists() { let _ = fs::remove_file(old); } }
    have.insert(project.into(), Have { file: Some(dest), kind: kind.into(), version_id });
    let mut done = vec![Done { project_id: project.into(), file: filename.into(), version: v["version_number"].as_str().unwrap_or("").into() }];
    if kind == "mod" && depth < 4 {
        for dep in v["dependencies"].as_array().cloned().unwrap_or_default() {
            let Some(pid) = dep["project_id"].as_str() else { continue };
            if dep["dependency_type"] == "required" && !have.contains_key(pid) { done.extend(install(instance, data, pid, "mod", have, depth + 1)?); }
        }
    }
    Ok(done)
}

pub(crate) fn remove(project: &str, have: &mut HaveMap) -> Result<(), String> {
    let e = have.get(project).ok_or("Not installed.")?;
    if let Some(f) = &e.file { if f.exists() { fs::remove_file(f).map_err(|e| e.to_string())?; } }
    have.remove(project);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    fn tmp(name: &str) -> PathBuf { let d = std::env::temp_dir().join(format!("orbit-mr-test-{name}-{}", std::process::id())); let _ = fs::remove_dir_all(&d); fs::create_dir_all(&d).unwrap(); d }

    #[test]
    fn hash_check_guards_the_write() {
        let d = tmp("hash");
        let bytes = b"hello orbit";
        let good = json!({ "sha512": net::sha512_hex(bytes), "sha1": "ignored-when-sha512-present" });
        save_verified(bytes, &good, &d.join("a.jar")).unwrap();
        assert_eq!(fs::read(d.join("a.jar")).unwrap(), bytes);
        let bad = json!({ "sha512": net::sha512_hex(b"other") });
        assert!(save_verified(bytes, &bad, &d.join("b.jar")).is_err());
        assert!(!d.join("b.jar").exists() && !d.join("b.part").exists());
        assert!(save_verified(bytes, &json!({ "sha1": net::sha1_hex(bytes) }), &d.join("c.jar")).is_ok());
        assert!(save_verified(bytes, &json!({}), &d.join("d.jar")).is_err());
        let _ = fs::remove_dir_all(d);
    }

    #[test]
    fn names_and_numbers() {
        assert!(safe_name("sodium-0.6.jar"));
        assert!(!safe_name("../x.jar") && !safe_name("a/b.jar") && !safe_name("C:x") && !safe_name(""));
        assert_eq!(fmt_num(12_345_678), "12.3M");
        assert_eq!(fmt_num(45_600), "46K");
        assert_eq!(fmt_num(789), "789");
    }

    /// Live: the search Orbit's Mods/Modpacks pages run (network; read-only).
    #[test]
    #[ignore]
    fn live_search() {
        let (total, hits) = search("sodium", "mod", "relevance", 0, 10).unwrap();
        assert!(total > 0 && hits.iter().any(|h| h.slug == "sodium"), "{hits:?}");
        let (_, packs) = search("", "modpack", "downloads", 0, 5).unwrap();
        assert!(!packs.is_empty() && packs[0].version.is_some());
        let (_, shaders) = search("", "shader", "downloads", 0, 5).unwrap();
        assert!(shaders.iter().all(|h| h.kind == "shader"));
    }

    /// Live: downloads one small real file into a temp folder and checks Modrinth's sha512 (never the real instance).
    #[test]
    #[ignore]
    fn live_install_into_temp() {
        let d = tmp("install");
        let mut have = HaveMap::new();
        // Mod Menu needs Fabric API: the dependency must come along.
        let done = install(&d, &d, "modmenu", "mod", &mut have, 0).unwrap();
        assert!(done.len() >= 2, "{done:?}");
        assert!(have.contains_key("modmenu") && have.contains_key("P7dR8mSH"), "{:?}", have.keys());
        for h in have.values() { assert!(h.file.as_ref().unwrap().exists()); }
        let found = installed(&d).unwrap();
        assert!(found.contains_key("mOgUt4GM"));
        remove("modmenu", &mut have).unwrap();
        assert!(!have.contains_key("modmenu"));
        let _ = fs::remove_dir_all(d);
    }
}
