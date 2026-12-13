// Extra game instances next to Orbit's own (~/.orbit/instance): each one is ~/.orbit/instances/<id> with its own
// Minecraft version, Fabric loader, mods, configs and worlds; made from a Modrinth modpack (.mrpack), from the
// speedrunning community's legal-mods list, or empty. Port of src/instances.js (same folder layout and
// orbit-instance.json, so the web Orbit and this one see the same instances).
#![allow(dead_code)]
use crate::net;
use serde_json::{Value, json};
use std::fs;
use std::path::{Component, Path, PathBuf};
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Instant;

const API: &str = "https://api.modrinth.com/v2";
/// The Minecraft Java speedrunning community's verified legal mods (MultiMC/Prism speedrun setups use it).
const MCSR: &str = "https://raw.githubusercontent.com/tildejustin/mcsr-meta/schema-7/mods.json";

#[derive(Clone, Debug, Default)]
pub(crate) struct Inst {
    pub id: String,
    pub name: String,
    pub mc: String,
    pub loader_version: String,
    pub kind: String,
    pub icon: Option<String>,
    pub notes: String,
    pub created: i64,
    pub last_played: i64,
    pub mods: usize,
    pub dir: PathBuf,
}

pub(crate) fn root(data: &Path) -> PathBuf { data.join("instances") }
fn meta_file(data: &Path, id: &str) -> PathBuf { root(data).join(id).join("orbit-instance.json") }
fn read_json(f: &Path) -> Option<Value> { serde_json::from_str(&fs::read_to_string(f).ok()?).ok() }
fn now_ms() -> i64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0) }

/// Bumped whenever instances change, so Modpacks and Speedrun both refresh their lists.
pub(crate) static GEN: AtomicU64 = AtomicU64::new(1);
fn changed() { GEN.fetch_add(1, Ordering::SeqCst); }

fn from_meta(data: &Path, id: &str, m: &Value) -> Inst {
    let dir = root(data).join(id);
    let mods = fs::read_dir(dir.join("mods")).map(|r| r.flatten().filter(|e| e.file_name().to_string_lossy().to_lowercase().ends_with(".jar")).count()).unwrap_or(0);
    let s = |k: &str| m[k].as_str().unwrap_or("").to_string();
    Inst { id: id.into(), name: s("name"), mc: s("mc"), loader_version: s("loaderVersion"), kind: s("kind"), icon: m["icon"].as_str().filter(|s| !s.is_empty()).map(str::to_string),
        notes: s("notes"), created: m["created"].as_i64().unwrap_or(0), last_played: m["lastPlayed"].as_i64().unwrap_or(0), mods, dir }
}

/// Every instance, most recently played (or created) first.
pub(crate) fn list(data: &Path) -> Vec<Inst> {
    let mut v: Vec<Inst> = fs::read_dir(root(data)).map(|r| r.flatten().filter_map(|e| {
        let id = e.file_name().to_string_lossy().into_owned();
        read_json(&meta_file(data, &id)).map(|m| from_meta(data, &id, &m))
    }).collect()).unwrap_or_default();
    v.sort_by_key(|i| -(if i.last_played > 0 { i.last_played } else { i.created }));
    v
}
pub(crate) fn get(data: &Path, id: &str) -> Option<Inst> { read_json(&meta_file(data, id)).map(|m| from_meta(data, id, &m)) }

pub(crate) fn slug(s: &str) -> String {
    let mut out = String::new();
    for c in s.to_lowercase().chars() {
        if c.is_ascii_alphanumeric() { out.push(c); } else if !out.ends_with('-') { out.push('-'); }
    }
    let out: String = out.trim_matches('-').chars().take(40).collect::<String>().trim_end_matches('-').to_string();
    if out.is_empty() { "instance".into() } else { out }
}

pub(crate) fn create(data: &Path, name: &str, mc: &str, loader_version: &str, kind: &str, source: Value, icon: Option<&str>, notes: &str) -> Result<Inst, String> {
    let base = slug(name);
    let (mut id, mut n) = (base.clone(), 2);
    while root(data).join(&id).exists() { id = format!("{base}-{n}"); n += 1; }
    fs::create_dir_all(root(data).join(&id).join("mods")).map_err(|e| e.to_string())?;
    let m = json!({ "name": name.chars().take(60).collect::<String>(), "mc": mc, "loader": "fabric", "loaderVersion": loader_version, "kind": kind,
        "source": source, "icon": icon, "notes": notes, "created": now_ms() });
    fs::write(meta_file(data, &id), serde_json::to_string_pretty(&m).unwrap()).map_err(|e| e.to_string())?;
    changed();
    Ok(from_meta(data, &id, &m))
}

pub(crate) fn update(data: &Path, id: &str, patch: Value) {
    let Some(mut m) = read_json(&meta_file(data, id)) else { return };
    if let (Some(o), Some(p)) = (m.as_object_mut(), patch.as_object()) { for (k, v) in p { o.insert(k.clone(), v.clone()); } }
    let _ = fs::write(meta_file(data, id), serde_json::to_string_pretty(&m).unwrap());
    changed();
}

/// Moves the folder to ~/.orbit/instances-trash (worlds survive a mis-click); the UI asks first.
pub(crate) fn remove(data: &Path, id: &str) -> Result<(), String> {
    if !crate::pages::mods_page::modrinth::safe_name(id) || read_json(&meta_file(data, id)).is_none() { return Err("No such instance.".into()); }
    let trash = data.join("instances-trash");
    fs::create_dir_all(&trash).map_err(|e| e.to_string())?;
    fs::rename(root(data).join(id), trash.join(format!("{id}-{}", now_ms()))).map_err(|e| e.to_string())?;
    changed();
    Ok(())
}

/// A path inside dir, or None when a pack tries to write outside it (zip slip: "..", absolute paths, drives).
pub(crate) fn inside(dir: &Path, rel: &str) -> Option<PathBuf> {
    let rel = Path::new(rel);
    let mut out = dir.to_path_buf();
    let mut depth = 0;
    for c in rel.components() {
        match c {
            Component::Normal(p) => { out.push(p); depth += 1; }
            Component::CurDir => {}
            _ => return None,   // .., C:, \, \\?\
        }
    }
    (depth > 0).then_some(out)
}

/// Downloads with a SHA-1 and size check (what .mrpack indexes and the MCSR list publish).
fn download(url: &str, sha1: Option<&str>, size: Option<u64>) -> Result<Vec<u8>, String> {
    let b = net::get_bytes(url)?;
    let name = url.rsplit('/').next().unwrap_or(url);
    match sha1 { Some(h) => if !net::sha1_hex(&b).eq_ignore_ascii_case(h) { return Err(format!("Checksum mismatch: {name}")); }, None => return Err(format!("No checksum for {name}")) }
    if let Some(s) = size { if b.len() as u64 != s { return Err(format!("Wrong size: {name}")); } }
    Ok(b)
}

fn write(to: &Path, b: &[u8]) -> Result<(), String> {
    if let Some(d) = to.parent() { fs::create_dir_all(d).map_err(|e| e.to_string())?; }
    fs::write(to, b).map_err(|e| e.to_string())
}

/// Runs jobs `width` at a time on scoped threads; first error wins.
fn parallel<T: Sync>(items: &[T], width: usize, f: impl Fn(&T) -> Result<(), String> + Sync) -> Result<(), String> {
    for chunk in items.chunks(width) {
        let errs: Vec<String> = std::thread::scope(|s| {
            let hs: Vec<_> = chunk.iter().map(|it| s.spawn(|| f(it))).collect();
            hs.into_iter().filter_map(|h| h.join().unwrap_or(Err("worker panicked".into())).err()).collect()
        });
        if let Some(e) = errs.into_iter().next() { return Err(e); }
    }
    Ok(())
}

// ---------------------------------------------------------------- Modrinth modpacks

const MAX_OVERRIDES: usize = 1 << 30;

/// Installs the newest Fabric release of a Modrinth modpack as a new instance.
pub(crate) fn install_pack(data: &Path, project_id: &str, say: &(dyn Fn(&str) + Sync)) -> Result<Inst, String> {
    say("Reading the modpack");
    let project = net::get_json(&format!("{API}/project/{}", net::enc(project_id)))?;
    let versions = net::get_json(&format!("{API}/project/{}/version?loaders={}", net::enc(project_id), net::enc("[\"fabric\"]")))?;
    let versions = versions.as_array().cloned().unwrap_or_default();
    let v = versions.iter().find(|x| x["version_type"] == "release").or(versions.first()).ok_or("This modpack has no Fabric version.")?;
    let files = v["files"].as_array().cloned().unwrap_or_default();
    let is_pack = |f: &&Value| f["filename"].as_str().is_some_and(|n| n.ends_with(".mrpack"));
    let file = files.iter().filter(is_pack).find(|f| f["primary"] == true).or(files.iter().find(is_pack)).ok_or("This modpack has no .mrpack file.")?;
    let title = project["title"].as_str().unwrap_or("Modpack").to_string();
    say(&format!("Downloading {title}"));
    let pack = download(file["url"].as_str().unwrap_or(""), file["hashes"]["sha1"].as_str(), file["size"].as_u64())?;
    let mut index: Option<Value> = None;
    crate::mods::zip_entries(&pack, &mut |name, d| { if name == "modrinth.index.json" { index = d().and_then(|b| serde_json::from_slice(&b).ok()); true } else { false } });
    let index = index.ok_or("Not a Modrinth modpack (no modrinth.index.json).")?;
    let deps = &index["dependencies"];
    let (Some(mc), Some(loader)) = (deps["minecraft"].as_str(), deps["fabric-loader"].as_str()) else {
        return Err(format!("Orbit runs Fabric modpacks only (this one needs {}).", deps.as_object().map(|o| o.keys().cloned().collect::<Vec<_>>().join(", ")).unwrap_or_default()));
    };
    let source = json!({ "type": "modrinth", "project": project["id"], "slug": project["slug"], "version": v["id"], "versionName": v["version_number"] });
    let inst = create(data, &title, mc, loader, "modpack", source, project["icon_url"].as_str(), project["description"].as_str().unwrap_or(""))?;
    let res = (|| -> Result<(), String> {
        let files: Vec<Value> = index["files"].as_array().cloned().unwrap_or_default().into_iter().filter(|f| f["env"]["client"] != "unsupported").collect();
        let done = std::sync::atomic::AtomicUsize::new(0);
        parallel(&files, 6, |f| {
            let path = f["path"].as_str().unwrap_or("");
            let to = inside(&inst.dir, path).ok_or(format!("Unsafe path in modpack: {path}"))?;
            let host = f["downloads"].as_array().and_then(|a| a.iter().filter_map(|u| u.as_str()).find(|u| u.starts_with("https://"))).ok_or(format!("No download for {path}"))?;
            let b = download(host, f["hashes"]["sha1"].as_str(), f["fileSize"].as_u64())?;
            write(&to, &b)?;
            say(&format!("Downloading mods {}/{}", done.fetch_add(1, Ordering::SeqCst) + 1, files.len()));
            Ok(())
        })?;
        say("Copying configs");
        let (mut err, mut total) = (None, 0usize);
        crate::mods::zip_entries(&pack, &mut |name, d| {
            let rel = name.strip_prefix("client-overrides/").or_else(|| name.strip_prefix("overrides/"));
            if let (Some(rel), false) = (rel, name.ends_with('/')) {
                if let (Some(to), Some(b)) = (inside(&inst.dir, rel), d()) {
                    total += b.len();
                    if total > MAX_OVERRIDES { err = Some("This modpack's configs are too big (over 1 GB).".into()); return true; }
                    if let Err(e) = write(&to, &b) { err = Some(e); return true; }
                }
            }
            false
        });
        err.map_or(Ok(()), Err)
    })();
    if let Err(e) = res { let _ = remove(data, &inst.id); return Err(e); }
    get(data, &inst.id).ok_or("The instance vanished.".into())
}

// ---------------------------------------------------------------- speedrunning

#[derive(Clone, Debug)]
pub(crate) struct SrMod { pub id: String, pub name: String, pub description: String, pub version: String, pub url: String, pub sha1: Option<String>, pub size: Option<u64> }

static MCSR_CACHE: Mutex<Option<(Instant, Value)>> = Mutex::new(None);
fn mcsr_mods() -> Result<Value, String> {
    if let Some((at, v)) = MCSR_CACHE.lock().unwrap().as_ref() { if at.elapsed().as_secs() < 3600 { return Ok(v.clone()); } }
    let d = net::get_json(MCSR)?["mods"].clone();
    *MCSR_CACHE.lock().unwrap() = Some((Instant::now(), d.clone()));
    Ok(d)
}

fn strs(v: &Value) -> Vec<String> { v.as_array().map(|a| a.iter().filter_map(|x| x.as_str().map(str::to_string)).collect()).unwrap_or_default() }

/// The legal mods for a version and category (rsg = random seed, ssg = set seed), recommended ones only (src/instances.js pickSpeedrun).
pub(crate) fn pick_speedrun(mods: &Value, mc: &str, category: &str) -> Vec<SrMod> {
    let all = mods.as_array().cloned().unwrap_or_default();
    let ver = |m: &Value| m["versions"].as_array().and_then(|a| a.iter().find(|x| strs(&x["target_version"]).iter().any(|t| t == mc)).cloned());
    let make = |m: &Value, v: &Value| SrMod { id: m["modid"].as_str().unwrap_or("").into(), name: m["name"].as_str().unwrap_or("").into(), description: m["description"].as_str().unwrap_or("").into(),
        version: v["version"].as_str().unwrap_or("").into(), url: v["url"].as_str().unwrap_or("").into(), sha1: v["sha1"].as_str().map(str::to_string), size: v["size"].as_u64() };
    let mut ok: Vec<(SrMod, Vec<String>, Vec<String>)> = vec![];
    for m in &all {
        let Some(v) = ver(m) else { continue };
        let traits: Vec<String> = [strs(&m["traits"]), strs(&v["traits"])].concat();
        if m["obsolete"] == true || v["obsolete"] == true || m["recommended"] == false || v["recommended"] == false { continue; }
        if traits.iter().any(|t| t == "mac-only" || t == "accessibility" || t == if category == "rsg" { "ssg-only" } else { "rsg-only" }) { continue; }
        let id = m["modid"].as_str().unwrap_or("").to_string();
        ok.retain(|o| o.0.id != id);
        ok.push((make(m, &v), strs(&v["dependencies"]), [strs(&m["incompatibilities"]), strs(&v["incompatibilities"])].concat()));
    }
    // one of a clashing pair goes (walk in order, like the JS Map iteration)
    let mut i = 0;
    while i < ok.len() {
        let clash = ok[i].2.iter().any(|x| ok.iter().any(|o| &o.0.id == x));
        if clash { ok.remove(i); } else { i += 1; }
    }
    // a needed library that wasn't picked on its own
    let deps: Vec<String> = ok.iter().flat_map(|o| o.1.clone()).collect();
    for d in deps {
        if ok.iter().any(|o| o.0.id == d) { continue; }
        if let Some(lib) = all.iter().find(|x| x["modid"] == d.as_str()) { if let Some(v) = ver(lib) { ok.push((make(lib, &v), vec![], vec![])); } }
    }
    let mut out: Vec<SrMod> = ok.into_iter().map(|o| o.0).collect();
    out.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
    out
}

pub(crate) fn speedrun_preview(mc: &str, category: &str) -> Result<Vec<SrMod>, String> { Ok(pick_speedrun(&mcsr_mods()?, mc, category)) }

fn pct_decode(s: &str) -> String {
    let b = s.as_bytes();
    let mut out = Vec::with_capacity(b.len());
    let mut i = 0;
    while i < b.len() {
        if b[i] == b'%' && i + 2 < b.len() { if let Some(x) = std::str::from_utf8(&b[i + 1..i + 3]).ok().and_then(|h| u8::from_str_radix(h, 16).ok()) { out.push(x); i += 3; continue; } }
        out.push(b[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

pub(crate) fn create_speedrun(data: &Path, mc: &str, category: &str, say: &(dyn Fn(&str) + Sync)) -> Result<Inst, String> {
    say("Reading the legal mods list");
    let mods = pick_speedrun(&mcsr_mods()?, mc, category);
    if mods.is_empty() { return Err(format!("No legal speedrun mods listed for {mc}.")); }
    let inst = create(data, &format!("Speedrun {mc} {}", category.to_uppercase()), mc, "", "speedrun", json!({ "type": "mcsr", "category": category }), None,
        "Legal mods from the Minecraft speedrunning community. Timer: SpeedRunIGT. Reset: Atum (default key F6).")?;
    let done = std::sync::atomic::AtomicUsize::new(0);
    let res = parallel(&mods, 8, |m| {
        let name = pct_decode(m.url.rsplit('/').next().unwrap_or(""));
        if !crate::pages::mods_page::modrinth::safe_name(&name) || !m.url.starts_with("https://") { return Err(format!("Unusable download for {}", m.name)); }
        let b = download(&m.url, m.sha1.as_deref(), m.size)?;
        write(&inst.dir.join("mods").join(name), &b)?;
        say(&format!("Downloading speedrun mods {}/{}", done.fetch_add(1, Ordering::SeqCst) + 1, mods.len()));
        Ok(())
    });
    if let Err(e) = res { let _ = remove(data, &inst.id); return Err(e); }
    get(data, &inst.id).ok_or("The instance vanished.".into())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn picking_and_paths() {   // same cases as node src/instances.js's self-check
        let mods = json!([
            { "modid": "speedrunapi", "name": "SpeedrunAPI", "versions": [{ "target_version": ["1.16.1"], "version": "1", "url": "u/a.jar" }] },
            { "modid": "atum", "name": "Atum", "versions": [{ "target_version": ["1.16.1"], "version": "2", "url": "u/b.jar", "dependencies": ["speedrunapi"] }] },
            { "modid": "setspawn", "name": "SetSpawn", "traits": ["ssg-only"], "versions": [{ "target_version": ["1.16.1"], "url": "u/c.jar" }] },
            { "modid": "old", "name": "Old", "versions": [{ "target_version": ["1.16.1"], "obsolete": true, "url": "u/d.jar" }] },
            { "modid": "wp", "name": "WP", "incompatibilities": ["ssgx"], "versions": [{ "target_version": ["1.16.1"], "url": "u/e.jar" }] },
            { "modid": "other", "name": "Other", "versions": [{ "target_version": ["1.8.9"], "url": "u/f.jar" }] }
        ]);
        let ids = |c: &str| pick_speedrun(&mods, "1.16.1", c).into_iter().map(|m| m.id).collect::<Vec<_>>();
        assert_eq!(ids("rsg"), ["atum", "speedrunapi", "wp"]);
        assert_eq!(ids("ssg"), ["atum", "setspawn", "speedrunapi", "wp"]);
        let d = Path::new("C:\\x");
        assert!(inside(d, "../y").is_none() && inside(d, "C:/z").is_none() && inside(d, "\\abs").is_none() && inside(d, "mods/../../y").is_none());
        assert_eq!(inside(d, "mods/a.jar").unwrap(), Path::new("C:\\x\\mods\\a.jar"));
        assert_eq!(slug("Fabulously Optimized!"), "fabulously-optimized");
        assert_eq!(slug("???"), "instance");
        assert_eq!(pct_decode("SpeedRunIGT%2B14.2.jar"), "SpeedRunIGT+14.2.jar");
    }

    #[test]
    fn create_list_remove_in_temp() {
        let d = std::env::temp_dir().join(format!("orbit-inst-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d);
        let a = create(&d, "My World", "1.21.1", "", "custom", Value::Null, None, "").unwrap();
        let b = create(&d, "My World", "1.20.1", "", "custom", Value::Null, None, "").unwrap();
        assert_eq!((a.id.as_str(), b.id.as_str()), ("my-world", "my-world-2"));
        update(&d, "my-world", json!({ "lastPlayed": now_ms() + 10 }));
        assert_eq!(list(&d)[0].id, "my-world");
        remove(&d, "my-world-2").unwrap();
        assert_eq!(list(&d).len(), 1);
        assert!(remove(&d, "../evil").is_err());
        let _ = fs::remove_dir_all(d);
    }

    /// Live: the MCSR legal list parses and has the core mods (network; read-only).
    #[test]
    #[ignore]
    fn live_mcsr() {
        let m = speedrun_preview("1.16.1", "rsg").unwrap();
        assert!(m.len() > 5 && m.iter().any(|x| x.id == "speedrunigt"), "{:?}", m.iter().map(|x| &x.id).collect::<Vec<_>>());
        assert!(m.iter().all(|x| x.sha1.is_some()));
    }
}
