// The Orbit instance's options.txt (Minecraft's own video settings) and the four presets. Port of src/options.js.
// Only safe while the game is closed: Minecraft rewrites the file when it exits.
use serde_json::{Map, Value, json};
use std::path::{Path, PathBuf};

pub fn file(instance: &Path) -> PathBuf { instance.join("options.txt") }

/// The keys the Video tab shows.
pub const KEYS: [&str; 19] = ["guiScale", "renderDistance", "simulationDistance", "maxFps", "enableVsync", "fullscreen", "particles", "renderClouds",
    "entityShadows", "biomeBlendRadius", "mipmapLevels", "entityDistanceScaling", "ao", "chunkSectionFadeInTime",
    "cutoutLeaves", "vignette", "fovEffectScale", "screenEffectScale", "inactivityFpsLimit"];

fn parse(raw: &str) -> Value {
    match raw {
        "true" => true.into(),
        "false" => false.into(),
        _ => raw.parse::<f64>().ok().filter(|_| raw.chars().all(|c| c.is_ascii_digit() || c == '.' || c == '-')).map(Value::from)
            .unwrap_or_else(|| raw.trim_matches('"').into()),
    }
}

pub fn read(f: &Path) -> Map<String, Value> {
    let mut out = Map::new();
    let Ok(text) = std::fs::read_to_string(f) else { return out };
    for line in text.lines() {
        if let Some((k, v)) = line.split_once(':') { if KEYS.contains(&k) { out.insert(k.into(), parse(v)); } }
    }
    out
}

/// Written like JS String(): integers without ".0", strings quoted unless already quoted.
fn format(v: &Value) -> String {
    match v {
        Value::String(s) if s.starts_with('"') && s.ends_with('"') && s.len() >= 2 => s.clone(),
        Value::String(s) => format!("\"{s}\""),
        Value::Number(n) => match n.as_f64() { Some(f) if f.fract() == 0.0 && f.abs() < 1e15 => format!("{}", f as i64), _ => n.to_string() },
        other => other.to_string(),
    }
}

pub fn write(f: &Path, patch: &Map<String, Value>) -> Result<Map<String, Value>, String> {
    let text = std::fs::read_to_string(f).unwrap_or_default();
    let mut done = std::collections::HashSet::new();
    let mut out: Vec<String> = text.lines().map(|line| match line.split_once(':') {
        Some((k, _)) if patch.contains_key(k) => { done.insert(k.to_string()); format!("{k}:{}", format(&patch[k])) }
        _ => line.to_string(),
    }).collect();
    while out.last().is_some_and(|l| l.is_empty()) { out.pop(); }
    for (k, v) in patch { if !done.contains(k) { out.push(format!("{k}:{}", format(v))); } }
    std::fs::write(f, out.join("\n") + "\n").map_err(|e| format!("Could not save options.txt: {e}"))?;
    Ok(read(f))
}

/// (id, name, tag, description) as the Presets row shows them.
pub const PRESETS: [(&str, &str, &str, &str); 4] = [
    ("lowend", "Low-end", "Weak PCs", "4 chunks, everything fancy off, and Lite mode: static capes, no cape physics or aura particles."),
    ("competitive", "Competitive", "Max FPS", "6 chunks. No clouds, shadows, smooth lighting or mipmaps. Minimal particles, instant chunks."),
    ("balanced", "Balanced", "Smooth + clean", "10 chunks, fast clouds, smooth lighting, fewer particles."),
    ("quality", "Quality", "Looks best", "16 chunks, fancy clouds, shadows, full particles."),
];

/// Values exactly as Minecraft 1.21.11 stores them (strings quoted).
pub fn preset(name: &str) -> Option<Map<String, Value>> {
    let v = match name {
        "lowend" => json!({ "renderDistance": 4, "simulationDistance": 5, "maxFps": 260, "enableVsync": false,
            "particles": 2, "renderClouds": "\"false\"", "entityShadows": false, "biomeBlendRadius": 0,
            "mipmapLevels": 0, "entityDistanceScaling": 0.5, "ao": false, "chunkSectionFadeInTime": 0.0,
            "cutoutLeaves": false, "improvedTransparency": false, "vignette": false, "weatherRadius": 0,
            "menuBackgroundBlurriness": 0, "textureFiltering": 0, "prioritizeChunkUpdates": 0, "graphicsPreset": "\"custom\"" }),
        "competitive" => json!({ "renderDistance": 6, "simulationDistance": 5, "maxFps": 260, "enableVsync": false,
            "particles": 2, "renderClouds": "\"false\"", "entityShadows": false, "biomeBlendRadius": 0,
            "mipmapLevels": 0, "entityDistanceScaling": 0.5, "ao": false, "chunkSectionFadeInTime": 0.0,
            "cutoutLeaves": false, "improvedTransparency": false, "vignette": false, "weatherRadius": 3,
            "menuBackgroundBlurriness": 0, "textureFiltering": 0, "prioritizeChunkUpdates": 0, "graphicsPreset": "\"custom\"" }),
        "balanced" => json!({ "renderDistance": 10, "simulationDistance": 6, "maxFps": 260, "enableVsync": false,
            "particles": 1, "renderClouds": "\"fast\"", "entityShadows": false, "biomeBlendRadius": 1,
            "mipmapLevels": 2, "entityDistanceScaling": 1.0, "ao": true, "chunkSectionFadeInTime": 0.75,
            "cutoutLeaves": true, "improvedTransparency": false, "vignette": true, "weatherRadius": 5,
            "menuBackgroundBlurriness": 2, "graphicsPreset": "\"custom\"" }),
        "quality" => json!({ "renderDistance": 16, "simulationDistance": 8, "maxFps": 260, "enableVsync": false,
            "particles": 0, "renderClouds": "\"true\"", "cloudRange": 64, "entityShadows": true, "biomeBlendRadius": 2,
            "mipmapLevels": 4, "entityDistanceScaling": 1.0, "ao": true, "chunkSectionFadeInTime": 0.75,
            "cutoutLeaves": true, "vignette": true, "weatherRadius": 10, "menuBackgroundBlurriness": 5, "graphicsPreset": "\"custom\"" }),
        _ => return None,
    };
    v.as_object().cloned()
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn round_trip() {
        let dir = std::env::temp_dir().join("orbit-tools-opt-test");
        let _ = std::fs::create_dir_all(&dir);
        let f = dir.join("options.txt");
        std::fs::write(&f, "version:4440\nrenderDistance:12\nrenderClouds:\"fast\"\nao:true\n").unwrap();
        let r = write(&f, &preset("competitive").unwrap()).unwrap();
        assert_eq!(r["renderDistance"], 6.0);
        assert_eq!(r["renderClouds"], "false");
        assert_eq!(r["ao"], false);
        let t = std::fs::read_to_string(&f).unwrap();
        assert!(t.starts_with("version:4440\nrenderDistance:6\n") && t.contains("chunkSectionFadeInTime:0\n") && t.contains("entityDistanceScaling:0.5\n"));
    }
}
