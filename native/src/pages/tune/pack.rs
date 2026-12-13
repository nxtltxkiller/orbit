// "NTx's pack or clean?" (port of src/pack.js): keep the owner's mods + settings, keep only his mods, or start clean
// with Orbit's performance set. Nothing is deleted: anything taken away is MOVED to ~/.orbit/fresh-backups/<time>/.
// Asked once before the first Play (never on the owner's PC) and from Tune > Launcher > Start fresh.
use serde_json::{Value, json};
use std::path::Path;

/// Launcher settings the pack carries, reset to Orbit's defaults when settings aren't kept (main.js DEFAULTS).
const PACK_SETTINGS: [(&str, fn() -> Value); 10] = [
    ("renderer", || json!("opengl")), ("ramMb", || json!(4096)), ("stutterMeter", || json!(true)), ("hideWhilePlaying", || json!(true)),
    ("highPriority", || json!(true)), ("gc", || json!("g1")), ("fixedHeap", || json!(false)), ("fpsPreset", || json!("")),
    ("autoAnswers", || Value::Null), ("menuFont", || json!(true)),
];
/// What Clean installs on the next Play (main.js STARTER_MODS).
pub(crate) const STARTER: [&str; 6] = ["sodium", "lithium", "ferrite-core", "immediatelyfast", "entityculling", "vulkanmod"];

/// The owner's own PC never asks: it is his pack.
pub(crate) fn owner_pc() -> bool { std::env::var("USERPROFILE").is_ok_and(|h| Path::new(&h).join(".orbit-owner\\cape-signing-key.pem").exists()) }

/// The Tune line under "Your setup" (app.js packLabel).
pub(crate) fn label(s: &Value) -> &'static str {
    let c = &s["packChoice"];
    if owner_pc() { "Owner PC: this is the pack." } else if !c.is_object() { "Not chosen yet (asked at first Play)." }
    else if c["mods"] == "clean" { "Clean Orbit." } else if c["keepSettings"] == true { "NTx's mods + settings." } else { "NTx's mods, your settings." }
}

fn mod_jar(n: &str) -> bool { let n = n.to_lowercase(); n.ends_with(".jar") || n.ends_with(".jar.disabled") }

/// What a choice would move, for the confirm step: (mod jars, options.txt?, config entries).
pub(crate) fn preview(instance: &Path, clean: bool, keep_settings: bool) -> (usize, bool, usize) {
    let count = |d: &Path, f: &dyn Fn(&str) -> bool| std::fs::read_dir(d).map(|r| r.flatten().filter(|e| f(&e.file_name().to_string_lossy())).count()).unwrap_or(0);
    (if clean { count(&instance.join("mods"), &mod_jar) } else { 0 },
     !keep_settings && instance.join("options.txt").exists(),
     if keep_settings { 0 } else { count(&instance.join("config"), &|_| true) })
}

fn mv(src: &Path, dst_dir: &Path) -> Result<bool, String> {
    if !src.exists() { return Ok(false); }
    std::fs::create_dir_all(dst_dir).map_err(|e| e.to_string())?;
    let dst = dst_dir.join(src.file_name().unwrap_or_default());
    if std::fs::rename(src, &dst).is_err() { // another drive: copy, then remove
        copy_all(src, &dst)?;
        if src.is_dir() { std::fs::remove_dir_all(src) } else { std::fs::remove_file(src) }.map_err(|e| e.to_string())?;
    }
    Ok(true)
}
fn copy_all(src: &Path, dst: &Path) -> Result<(), String> {
    if src.is_dir() {
        std::fs::create_dir_all(dst).map_err(|e| e.to_string())?;
        for e in std::fs::read_dir(src).map_err(|e| e.to_string())?.flatten() { copy_all(&e.path(), &dst.join(e.file_name()))?; }
        Ok(())
    } else { std::fs::copy(src, dst).map(|_| ()).map_err(|e| e.to_string()) }
}

/// Applies a choice. clean: move the mods out (Orbit installs its performance set on the next Play).
/// keep_settings false: move options.txt + mod configs out and reset the pack's launcher settings.
/// MOVES FILES: only from a confirmed button. Returns the summary line.
pub(crate) fn choose(clean: bool, keep_settings: bool, settings: &mut Value, instance: &Path, data: &Path) -> Result<String, String> {
    let stamp = crate::auth::now_ms();
    let backup = data.join("fresh-backups").join(stamp.to_string());
    let mut moved = 0usize;
    if clean {
        let dir = instance.join("mods");
        for e in std::fs::read_dir(&dir).into_iter().flatten().flatten() {
            if mod_jar(&e.file_name().to_string_lossy()) && mv(&e.path(), &backup.join("mods"))? { moved += 1; }
        }
        settings["overrides"] = json!({});
        settings["needStarter"] = true.into();
    }
    if !keep_settings {
        if mv(&instance.join("options.txt"), &backup)? { moved += 1; }
        for e in std::fs::read_dir(instance.join("config")).into_iter().flatten().flatten() { if mv(&e.path(), &backup.join("config"))? { moved += 1; } }
        for (k, v) in PACK_SETTINGS { settings[k] = v(); }
    }
    settings["packChoice"] = json!({ "mods": if clean { "clean" } else { "owner" }, "keepSettings": keep_settings, "at": stamp });
    Ok(if moved > 0 { format!("Moved {moved} item(s) to {}", backup.display()) } else { "Nothing to move".into() })
}

/// After Clean: Sodium, Lithium, FerriteCore, ImmediatelyFast, Entity Culling and VulkanMod from Modrinth (hash-checked),
/// only while the mods folder is empty (an imported pack is left alone). Runs on the launch thread.
pub(crate) fn install_starter(instance: &Path, data: &Path, say: &dyn Fn(String)) -> Vec<String> {
    let mods = instance.join("mods");
    if std::fs::read_dir(&mods).map(|r| r.flatten().any(|e| mod_jar(&e.file_name().to_string_lossy()))).unwrap_or(false) { return vec![]; }
    let mut have = super::super::mods_page::modrinth::installed(instance).unwrap_or_default();
    let mut errs = vec![];
    for slug in STARTER {
        say(format!("Installing {slug}"));
        if let Err(e) = super::super::mods_page::modrinth::install(instance, data, slug, "mod", &mut have, 0) { errs.push(format!("starter mod {slug}: {e}")); }
    }
    errs
}

#[cfg(test)]
mod tests {
    #[test]
    fn choose_moves_and_resets_in_a_temp_folder() {
        let root = std::env::temp_dir().join(format!("orbit-pack-test-{}", std::process::id()));
        let (inst, data) = (root.join("inst"), root.join("data"));
        std::fs::create_dir_all(inst.join("mods")).unwrap();
        std::fs::create_dir_all(inst.join("config\\sodium")).unwrap();
        std::fs::write(inst.join("mods\\a.jar"), b"x").unwrap();
        std::fs::write(inst.join("mods\\b.jar.disabled"), b"x").unwrap();
        std::fs::write(inst.join("mods\\notes.txt"), b"x").unwrap();
        std::fs::write(inst.join("options.txt"), b"x").unwrap();
        assert_eq!(super::preview(&inst, true, false), (2, true, 1));
        let mut s = serde_json::json!({ "renderer": "vulkan", "overrides": { "opengl:x": false } });
        let msg = super::choose(true, false, &mut s, &inst, &data).unwrap();
        assert!(msg.starts_with("Moved 4 item(s)"), "{msg}");
        assert!(inst.join("mods\\notes.txt").exists() && !inst.join("mods\\a.jar").exists() && !inst.join("options.txt").exists());
        assert_eq!(s["renderer"], "opengl");
        assert_eq!(s["needStarter"], true);
        assert_eq!(s["packChoice"]["mods"], "clean");
        let mut s2 = serde_json::json!({ "renderer": "vulkan" });
        assert_eq!(super::choose(false, true, &mut s2, &inst, &data).unwrap(), "Nothing to move");
        assert_eq!(s2["renderer"], "vulkan");
        let _ = std::fs::remove_dir_all(&root);
    }
}
