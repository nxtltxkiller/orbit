// Weak PC: one switch. On: everything that costs a weak graphics card or a 4-core processor and does not help you play
// goes off. What it was is kept in settings.json ("weakPc"); off puts exactly that back.
// Measured 2026-12-22: a custom sky pack is half of the card's work in a frame (91 -> 46 us on an RX 7900 XT). Mipmaps
// are left alone: 23 against 24 us with and without. Only while the game is closed: it rewrites options.txt when it exits.
use super::optimizer::HEAVY;
use serde_json::{Map, Value, json};
use std::path::Path;

pub fn is_on(s: &Value) -> bool { s["weakPc"].is_object() }

fn options(cur_render: i64) -> Map<String, Value> {
    json!({ "renderDistance": if cur_render > 0 { cur_render.min(6) } else { 6 }, "simulationDistance": 5, "maxFps": 260, "enableVsync": false,
        "particles": 2, "renderClouds": "\"false\"", "entityShadows": false, "biomeBlendRadius": 0, "ao": false, "cutoutLeaves": false,
        "vignette": false, "weatherRadius": 3 /* the least it takes */, "entityDistanceScaling": 0.75, "chunkSectionFadeInTime": 0.0, "improvedTransparency": false,
        "menuBackgroundBlurriness": 0, "textureFiltering": 0, "graphicsPreset": "\"custom\"" }).as_object().cloned().unwrap()
}
/// (config file, where in it, value): only in files that are there (no file: the mod is not installed).
fn configs() -> [(&'static str, &'static str, Value); 3] {
    [("nuit-config.json", "/generalSettings/enable", json!(false)), ("gnetum.json", "/maxFps", json!(30)), ("vulkanmod_settings.json", "/textureAnimations", json!(false))]
}

/// options.txt as it is written: key -> the text after the colon.
fn raw(text: &str) -> Map<String, Value> { text.lines().filter_map(|l| l.split_once(':')).map(|(k, v)| (k.to_string(), Value::from(v))).collect() }

fn json_file(f: &Path) -> Option<Value> { std::fs::read_to_string(f).ok().and_then(|t| serde_json::from_str(&t).ok()) }
fn save_json(f: &Path, v: &Value) -> Result<(), String> { std::fs::write(f, serde_json::to_string_pretty(v).unwrap()).map_err(|e| format!("{}: {e}", f.display())) }

pub fn on(instance: &Path, s: &mut Value, ram_total_mb: i64) -> Result<(), String> {
    if is_on(s) { return Ok(()); }
    let f = super::options::file(instance);
    let old = raw(&std::fs::read_to_string(&f).unwrap_or_default());
    let set = options(old.get("renderDistance").and_then(|v| v.as_str()).and_then(|v| v.trim().parse().ok()).unwrap_or(0));
    let was_options: Map<String, Value> = set.keys().map(|k| (k.clone(), old.get(k).cloned().unwrap_or(Value::Null))).collect();
    let (mut was_files, mut new_files) = (vec![], vec![]);
    for (name, at, value) in configs() {
        let file = instance.join("config").join(name);
        let Some(mut v) = json_file(&file) else { continue };
        let Some(slot) = v.pointer_mut(at) else { continue };
        was_files.push(json!({ "file": name, "at": at, "was": slot.clone() }));
        *slot = value; new_files.push((file, v));
    }
    // 8 GB of RAM: 2.5 GB for the game leaves Windows enough; more only when there is more
    let new = [("fpsPreset", json!("lowend")), ("ramMb", json!((ram_total_mb - 7168).clamp(2560, 3584))), ("gc", json!("g1")), ("highPriority", json!(true))];
    let was_settings: Map<String, Value> = new.iter().map(|(k, _)| (k.to_string(), s[*k].clone())).collect();
    let mods: Vec<String> = HEAVY.iter().chain(["sound_physics_remastered"].iter()).flat_map(|m| ["opengl", "vulkan"].map(|r| format!("{r}:{m}"))).collect();
    if !s["overrides"].is_object() { s["overrides"] = json!({}); }
    let was_mods: Map<String, Value> = mods.iter().map(|m| (m.clone(), s["overrides"][m.as_str()].clone())).collect();
    let was = json!({ "options": was_options, "files": was_files, "settings": was_settings, "overrides": was_mods });

    let done = super::options::write(&f, &set).map(|_| ()).and_then(|_| new_files.iter().try_for_each(|(f, v)| save_json(f, v)));
    if let Err(e) = done { let _ = put_back(instance, &was); return Err(e); }   // half done is worse than not done
    for (k, v) in new { s[k] = v; }
    for m in mods { s["overrides"][m] = false.into(); }
    s["weakPc"] = was;
    Ok(())
}

/// The files, as they were. A key that was not there before goes again.
fn put_back(instance: &Path, was: &Value) -> Result<(), String> {
    let f = super::options::file(instance);
    let text = std::fs::read_to_string(&f).unwrap_or_default();
    let old = was["options"].as_object().cloned().unwrap_or_default();
    let mut missing: Vec<String> = old.keys().filter(|k| !text.lines().any(|l| l.split_once(':').is_some_and(|(n, _)| n == *k))).cloned().collect();
    missing.retain(|k| !old[k].is_null());
    let mut out: Vec<String> = text.lines().filter_map(|l| match l.split_once(':').and_then(|(k, _)| old.get(k).map(|v| (k, v))) {
        Some((_, Value::Null)) => None,
        Some((k, v)) => Some(format!("{k}:{}", v.as_str().unwrap_or_default())),
        None => Some(l.to_string()),
    }).collect();
    out.extend(missing.iter().map(|k| format!("{k}:{}", old[k].as_str().unwrap_or_default())));
    std::fs::write(&f, out.join("\n") + "\n").map_err(|e| format!("Could not save options.txt: {e}"))?;
    for x in was["files"].as_array().into_iter().flatten() {
        let file = instance.join("config").join(x["file"].as_str().unwrap_or_default());
        let Some(mut v) = json_file(&file) else { continue };
        if let Some(slot) = v.pointer_mut(x["at"].as_str().unwrap_or_default()) { *slot = x["was"].clone(); save_json(&file, &v)?; }
    }
    Ok(())
}

pub fn off(instance: &Path, s: &mut Value) -> Result<(), String> {
    if !is_on(s) { return Ok(()); }
    let was = s["weakPc"].clone();
    put_back(instance, &was)?;
    for (k, v) in was["settings"].as_object().into_iter().flatten() { s[k.as_str()] = v.clone(); }
    if let (Some(o), Some(w)) = (s["overrides"].as_object_mut(), was["overrides"].as_object()) {
        for (k, v) in w { if v.is_null() { o.remove(k); } else { o.insert(k.clone(), v.clone()); } }
    }
    s.as_object_mut().unwrap().remove("weakPc");
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn on_and_off_again() {
        let d = std::env::temp_dir().join(format!("orbit-weak-{}", std::process::id()));
        std::fs::create_dir_all(d.join("config")).unwrap();
        let text = "version:4671\nrenderDistance:12\nrenderClouds:\"true\"\nmipmapLevels:4\nentityDistanceScaling:1.25\nkey_key.drop:key.keyboard.q\n";
        std::fs::write(d.join("options.txt"), text).unwrap();
        let sky = json!({ "generalSettings": { "enable": true, "debugMode": false } });
        save_json(&d.join("config/nuit-config.json"), &sky).unwrap();
        let before = json!({ "ramMb": 6144, "fpsPreset": "quality", "overrides": { "opengl:continuity": true, "opengl:other": false } });
        let mut s = before.clone();
        on(&d, &mut s, 8192).unwrap();
        assert!(is_on(&s));
        let o = raw(&std::fs::read_to_string(d.join("options.txt")).unwrap());
        assert_eq!((o["renderDistance"].as_str(), o["renderClouds"].as_str(), o["mipmapLevels"].as_str(), o["key_key.drop"].as_str()), (Some("6"), Some("\"false\""), Some("4"), Some("key.keyboard.q")));
        assert_eq!(json_file(&d.join("config/nuit-config.json")).unwrap()["generalSettings"]["enable"], false);
        assert_eq!((s["ramMb"].as_i64(), s["overrides"]["opengl:continuity"].as_bool(), s["fpsPreset"].as_str()), (Some(2560), Some(false), Some("lowend")));
        assert!(!d.join("config/gnetum.json").exists(), "no config for a mod that is not there");
        let once = s.clone(); on(&d, &mut s, 8192).unwrap(); assert_eq!(s, once, "twice on must not forget what was there");
        off(&d, &mut s).unwrap();
        assert_eq!(std::fs::read_to_string(d.join("options.txt")).unwrap(), text);
        assert_eq!(json_file(&d.join("config/nuit-config.json")).unwrap(), sky);
        for k in ["ramMb", "fpsPreset", "overrides"] { assert_eq!(s[k], before[k], "{k}"); }
        assert!(!is_on(&s));
        std::fs::remove_dir_all(&d).unwrap();
    }
}
