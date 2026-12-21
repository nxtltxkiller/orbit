// The clip library: ~/.orbit/clips/library.json, rewritten atomically. The folder is the truth: entries whose file is
// gone are dropped on load, and any video in the clips folder that isn't listed (copied in, or saved while the list
// couldn't be written) is added back, so a clip on disk is never missing from the app.
use serde_json::{Value, json};
use std::path::{Path, PathBuf};
use std::sync::Mutex;

static LOCK: Mutex<()> = Mutex::new(());

pub fn file(root: &Path) -> PathBuf { root.join("library.json") }

pub fn load(root: &Path, clips_dir: &Path) -> Vec<Value> {
    let _g = LOCK.lock().unwrap();
    load_locked(root, clips_dir)
}

fn load_locked(root: &Path, clips_dir: &Path) -> Vec<Value> {
    let mut list: Vec<Value> = std::fs::read(file(root)).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
    list.retain(|c| c["file"].as_str().is_some_and(|f| Path::new(f).exists()));
    let known: std::collections::HashSet<String> = list.iter().filter_map(|c| c["file"].as_str().map(|s| s.to_lowercase())).collect();
    for f in walk(clips_dir) {
        let s = f.to_string_lossy().to_string();
        if known.contains(&s.to_lowercase()) { continue; }
        let meta = std::fs::metadata(&f).ok();
        let ms = meta.as_ref().and_then(|m| m.modified().ok()).and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok()).map(|d| d.as_millis() as i64).unwrap_or(0);
        list.push(json!({ "id": id_for(&s), "file": s, "title": f.file_stem().map(|x| x.to_string_lossy().to_string()).unwrap_or_default(),
            "game": "Minecraft", "created": ms, "size": meta.map(|m| m.len()).unwrap_or(0), "dur": 0.0 }));
    }
    list.sort_by_key(|c| std::cmp::Reverse(c["created"].as_i64().unwrap_or(0)));
    list
}

fn walk(dir: &Path) -> Vec<PathBuf> {
    let mut out = Vec::new();
    let Ok(rd) = std::fs::read_dir(dir) else { return out };
    for e in rd.flatten() {
        let p = e.path();
        let name = e.file_name().to_string_lossy().to_string();
        if name.starts_with('.') { continue; } // in-progress saves
        if p.is_dir() { out.extend(walk(&p)); } else if p.extension().is_some_and(|x| x.eq_ignore_ascii_case("mp4") || x.eq_ignore_ascii_case("ts")) { out.push(p); }
    }
    out
}

pub fn id_for(s: &str) -> String {
    use std::hash::{Hash, Hasher};
    let mut h = std::collections::hash_map::DefaultHasher::new();
    s.to_lowercase().hash(&mut h);
    format!("{:012x}", h.finish() & 0xffff_ffff_ffff)
}

fn save_locked(root: &Path, list: &[Value]) -> Result<(), String> {
    let tmp = root.join("library.json.tmp");
    std::fs::write(&tmp, serde_json::to_vec_pretty(list).unwrap()).map_err(|e| e.to_string())?;
    std::fs::rename(&tmp, file(root)).map_err(|e| e.to_string())
}

/// Adds or replaces (same id) one clip.
pub fn put(root: &Path, clips_dir: &Path, clip: Value) {
    let _g = LOCK.lock().unwrap();
    let mut list = load_locked(root, clips_dir);
    list.retain(|c| c["id"] != clip["id"] && c["file"].as_str().map(|s| s.to_lowercase()) != clip["file"].as_str().map(|s| s.to_lowercase()));
    list.insert(0, clip);
    if let Err(e) = save_locked(root, &list) { eprintln!("[Orbit] clips library: {e}"); }
}

/// Changes fields of one clip (title, favorite, share).
pub fn patch(root: &Path, clips_dir: &Path, id: &str, f: impl FnOnce(&mut Value)) -> Option<Value> {
    let _g = LOCK.lock().unwrap();
    let mut list = load_locked(root, clips_dir);
    let c = list.iter_mut().find(|c| c["id"] == id)?;
    f(c);
    let out = c.clone();
    let _ = save_locked(root, &list);
    Some(out)
}

pub fn get(root: &Path, clips_dir: &Path, id: &str) -> Option<Value> { load(root, clips_dir).into_iter().find(|c| c["id"] == id) }

/// Deletes the clip's video and thumbnail.
pub fn remove(root: &Path, clips_dir: &Path, id: &str) -> Result<(), String> {
    let _g = LOCK.lock().unwrap();
    let mut list = load_locked(root, clips_dir);
    let Some(i) = list.iter().position(|c| c["id"] == id) else { return Ok(()) };
    let c = list.remove(i);
    if let Some(f) = c["file"].as_str() { std::fs::remove_file(f).map_err(|e| e.to_string())?; }
    if let Some(t) = c["thumb"].as_str() { let _ = std::fs::remove_file(t); let _ = std::fs::remove_file(t.replace(".jpg", "-strip.jpg")); }
    save_locked(root, &list)
}
