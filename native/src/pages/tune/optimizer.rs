// Auto-Optimize: the player picks render/simulation distance and what they care about; everything else is chosen
// for the highest, smoothest frame rate. Port of src/optimizer.js (same numbers, same files).
use serde_json::{Map, Value, json};
use std::path::Path;

#[derive(Clone, Debug)]
pub struct Answers { pub render: i64, pub sim: i64, pub play: String, pub priority: String, pub trim_mods: bool, pub low_end: bool, pub render_ahead: Option<i64> }

impl Answers {
    pub fn to_json(&self) -> Value {
        let mut v = json!({ "renderDistance": self.render, "simulationDistance": self.sim, "play": self.play, "priority": self.priority, "trimMods": self.trim_mods });
        if self.low_end { v["lowEnd"] = true.into(); }
        if let Some(r) = self.render_ahead { v["renderAhead"] = r.into(); }
        v
    }
    pub fn from_json(v: &Value, cur_render: i64, cur_sim: i64) -> Self {
        Answers {
            render: v["renderDistance"].as_i64().filter(|x| *x > 0).unwrap_or(if cur_render > 0 { cur_render } else { 8 }),
            sim: v["simulationDistance"].as_i64().filter(|x| *x > 0).unwrap_or(if cur_sim > 0 { cur_sim } else { 5 }),
            play: v["play"].as_str().unwrap_or("pvp").into(),
            priority: v["priority"].as_str().unwrap_or("fps").into(),
            trim_mods: v["trimMods"].as_bool().unwrap_or(true),
            low_end: v["lowEnd"] == true,
            render_ahead: v["renderAhead"].as_i64(),
        }
    }
}

pub struct Plan { pub options: Map<String, Value>, pub sodium: Value, pub vulkan: Value, pub gnetum: Value, pub ram_mb: i64, pub disable_mods: Vec<String>, pub changes: Vec<String> }

/// Mods that only change how things look, and cost a weak PC a lot.
pub const HEAVY: [&str; 10] = ["entity_texture_features", "entity_model_features", "continuity", "lambdynlights", "skinlayers3d", "waveycapes", "animatica", "particlerain", "visuality", "falling_leaves"];

pub fn plan(a: &Answers, total_ram_mb: i64, refresh_hz: i64) -> Plan {
    let rd = a.render.clamp(2, 32);
    let sd = a.sim.clamp(5, 32);
    let pvp = a.play != "survival";
    let pr = a.priority.as_str();
    let refresh = if refresh_hz > 0 { refresh_hz } else { 60 };
    let look = match pr {
        "fps" => json!({ "particles": 2, "renderClouds": "\"false\"", "entityShadows": false, "biomeBlendRadius": 0, "mipmapLevels": 0, "ao": false, "cutoutLeaves": false, "vignette": false, "weatherRadius": 3, "entityDistanceScaling": if pvp { 0.75 } else { 0.5 } }),
        "balanced" => json!({ "particles": 1, "renderClouds": "\"fast\"", "entityShadows": false, "biomeBlendRadius": 1, "mipmapLevels": 2, "ao": true, "cutoutLeaves": true, "vignette": true, "weatherRadius": 5, "entityDistanceScaling": 1.0 }),
        "looks" => json!({ "particles": 0, "renderClouds": "\"true\"", "entityShadows": true, "biomeBlendRadius": 2, "mipmapLevels": 4, "ao": true, "cutoutLeaves": true, "vignette": true, "weatherRadius": 10, "entityDistanceScaling": 1.0 }),
        _ => json!({}),
    };
    let max_fps = if pvp { 260 } else { (refresh * 2).min(260) };
    let mut options = json!({
        "renderDistance": rd, "simulationDistance": sd, "maxFps": max_fps, "enableVsync": false, "fullscreen": true,
        "inactivityFpsLimit": "\"afk\"", "prioritizeChunkUpdates": 0, "chunkSectionFadeInTime": if pr == "looks" { 0.75 } else { 0.0 },
        "menuBackgroundBlurriness": if pr == "looks" { 5 } else { 0 }, "improvedTransparency": false, "textureFiltering": 0, "graphicsPreset": "\"custom\"",
    }).as_object().cloned().unwrap();
    if pvp { options.insert("fovEffectScale".into(), 0.0.into()); }
    for (k, v) in look.as_object().unwrap() { options.insert(k.clone(), v.clone()); }

    let ahead = a.render_ahead.unwrap_or(match a.play.as_str() { "pvp" => 1, "both" => 2, _ => 3 });
    let sodium = json!({
        "quality": { "hidden_fluid_culling": true },
        "performance": { "chunk_builder_threads": 0, "chunk_build_defer_mode": "ALWAYS", "animate_only_visible_textures": true, "use_entity_culling": true,
            "use_fog_occlusion": true, "use_block_face_culling": true, "use_no_error_g_l_context": true },
        "advanced": { "cpu_render_ahead_limit": ahead },
    });
    let tex_anim = pr != "fps";
    let vulkan = json!({ "frameQueueSize": if pvp { 2 } else { 3 }, "textureAnimations": tex_anim, "ambientOcclusion": if look["ao"] == false { 0 } else { 1 },
        "entityCulling": true, "indirectDraw": true, "backFaceCulling": true, "builderThreads": 0, "windowMode": 0 });

    // Heap sized to the world you keep loaded; too big on 15 GB just pushes Windows into paging. G1 only (ZGC halved FPS here).
    let mut ram = match rd { ..=8 => 3584, ..=12 => 4096, ..=16 => 5120, ..=24 => 6144, _ => 7168 };
    let total = if total_ram_mb > 0 { total_ram_mb } else { 16384 };
    ram = ram.min((total - 7168).max(2560));

    let low = a.low_end;
    let mut disable_mods: Vec<String> = vec![];
    if a.trim_mods || low { disable_mods.push("sound_physics_remastered".into()); }
    if low { disable_mods.extend(HEAVY.iter().map(|s| s.to_string())); }
    let hud_fps = if low { 30 } else { 60 };
    let gnetum = json!({ "enabled": { "value": "ON" }, "maxFps": hud_fps, "screenMaxFps": 240 });
    if low {
        options.insert("renderDistance".into(), rd.min(6).into());
        options.insert("entityDistanceScaling".into(), 0.5.into());
        options.insert("particles".into(), 2.into());
        options.insert("mipmapLevels".into(), 0.into());
    }

    let mut changes = vec![
        format!("Render distance {rd}, simulation distance {sd}"),
        if max_fps >= 260 { "FPS cap: unlimited, VSync off".into() } else { format!("FPS cap {max_fps} (2x your {refresh} Hz), VSync off") },
        match pr { "fps" => "Clouds, shadows, smooth lighting, mipmaps and vignette off; minimal particles", "balanced" => "Fast clouds, fewer particles, smooth lighting on", _ => "Fancy clouds, shadows, full particles" }.into(),
        "Chunks built on background threads, updates deferred (no chunk-load hitches)".into(),
        format!("Sodium render-ahead {ahead} frame(s){}", if a.play == "pvp" { " for the lowest input lag" } else { "" }),
        format!("VulkanMod frame queue {}{}", if pvp { 2 } else { 3 }, if tex_anim { "" } else { ", texture animations off" }),
        format!("{:.1} GB RAM, fixed size (no heap resizing mid-game)", ram as f64 / 1024.0),
        "G1 garbage collector tuned for 50 ms max pauses".into(),
        "Minecraft runs at High CPU priority".into(),
    ];
    if pvp { changes.push("Sprint/speed FOV change off (steadier aim)".into()); }
    if disable_mods.iter().any(|m| m == "sound_physics_remastered") { changes.push("Sound Physics Remastered off (it raycasts every sound on the main thread)".into()); }
    changes.push(if low { "Low-end mode: 3D skin layers, dynamic lights, connected textures, entity models off; HUD redrawn at 30 fps".into() } else { format!("HUD redrawn at {hud_fps} fps (Gnetum), the world at full speed") });
    Plan { options, sodium, vulkan, gnetum, ram_mb: ram, disable_mods, changes }
}

fn merge(a: &mut Value, b: &Value) {
    if !a.is_object() { *a = json!({}); }
    for (k, v) in b.as_object().unwrap() {
        if v.is_object() { merge(&mut a[k], v); } else { a[k] = v.clone(); }
    }
}

fn merge_json(file: &Path, patch: &Value) -> Result<(), String> {
    let mut cur: Value = std::fs::read_to_string(file).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or(json!({}));
    merge(&mut cur, patch);
    if let Some(d) = file.parent() { std::fs::create_dir_all(d).map_err(|e| e.to_string())?; }
    std::fs::write(file, serde_json::to_string_pretty(&cur).unwrap()).map_err(|e| e.to_string())
}

/// Writes the plan into the instance: options.txt and the Sodium, VulkanMod and Gnetum configs.
pub fn apply(p: &Plan, instance: &Path) -> Result<(), String> {
    super::options::write(&super::options::file(instance), &p.options)?;
    let cfg = instance.join("config");
    merge_json(&cfg.join("sodium-options.json"), &p.sodium)?;
    merge_json(&cfg.join("vulkanmod_settings.json"), &p.vulkan)?;
    merge_json(&cfg.join("gnetum.json"), &p.gnetum)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn plans() {
        let a = Answers { render: 8, sim: 5, play: "pvp".into(), priority: "fps".into(), trim_mods: true, low_end: false, render_ahead: None };
        let p = plan(&a, 15478, 165);
        assert_eq!(p.ram_mb, 3584);
        assert_eq!(p.options["maxFps"], 260);
        assert_eq!(p.options["fovEffectScale"], 0.0);
        assert_eq!(p.sodium["advanced"]["cpu_render_ahead_limit"], 1);
        assert_eq!(p.disable_mods, vec!["sound_physics_remastered".to_string()]);
        let s = Answers { play: "survival".into(), priority: "looks".into(), render: 20, low_end: true, ..a };
        let p = plan(&s, 8192, 60);
        assert_eq!(p.options["maxFps"], 120);
        assert_eq!(p.options["renderDistance"], 6);
        assert_eq!(p.ram_mb, 2560);
        assert_eq!(p.disable_mods.len(), 11);
    }
}
