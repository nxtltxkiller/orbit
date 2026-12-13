// "Popular on Modrinth": the most downloaded Fabric mods for the game version that you don't have yet,
// and a one-click install (latest compatible version + required dependencies, every file sha512-checked).
use crate::launch::Paths;
use serde_json::json;
use std::collections::HashSet;

#[derive(Clone, Debug)]
pub(crate) struct Proj { pub id: String, pub title: String, pub author: String, pub desc: String, pub downloads: i64, pub categories: Vec<String>, pub icon: String }

const API: &str = "https://api.modrinth.com/v2";

/// Modrinth project ids of the jars already in the mods folder (looked up by sha1).
pub(crate) fn installed(p: &Paths) -> HashSet<String> {
    let hashes: Vec<String> = std::fs::read_dir(p.mods()).map(|rd| rd.flatten().filter(|e| { let n = e.file_name().to_string_lossy().to_lowercase(); n.ends_with(".jar") || n.ends_with(".jar.disabled") })
        .filter_map(|e| std::fs::read(e.path()).ok()).map(|b| crate::net::sha1_hex(&b)).collect()).unwrap_or_default();
    if hashes.is_empty() { return HashSet::new(); }
    crate::net::post_json(&format!("{API}/version_files"), &json!({ "hashes": hashes, "algorithm": "sha1" })).ok()
        .and_then(|v| v.as_object().map(|m| m.values().filter_map(|x| x["project_id"].as_str().map(str::to_string)).collect())).unwrap_or_default()
}

pub(crate) fn trending(p: &Paths, game: &str) -> Result<Vec<Proj>, String> {
    let facets = format!("[[\"project_type:mod\"],[\"categories:fabric\"],[\"versions:{game}\"]]");
    let r = crate::net::get_json(&format!("{API}/search?index=downloads&limit=30&facets={}", crate::net::enc(&facets)))?;
    let have = installed(p);
    Ok(r["hits"].as_array().map(|a| a.iter().filter(|h| !have.contains(h["project_id"].as_str().unwrap_or(""))).take(6).map(|h| Proj {
        id: h["project_id"].as_str().unwrap_or("").into(), title: h["title"].as_str().unwrap_or("").into(), author: h["author"].as_str().unwrap_or("").into(),
        desc: h["description"].as_str().unwrap_or("").into(), downloads: h["downloads"].as_i64().unwrap_or(0),
        categories: h["display_categories"].as_array().or(h["categories"].as_array()).map(|c| c.iter().filter_map(|x| x.as_str().map(str::to_string)).filter(|c| !["fabric", "forge", "neoforge", "quilt", "bukkit", "spigot", "paper", "datapack", "liteloader"].contains(&c.as_str())).take(3).collect()).unwrap_or_default(),
        icon: h["icon_url"].as_str().unwrap_or("").into(),
    }).collect()).unwrap_or_default())
}

/// Installs a project (and its required dependencies) into the instance's mods folder.
pub(crate) fn install(p: &Paths, id: &str, game: &str) -> Result<(), String> {
    let mut have = installed(p);
    let mut queue = vec![id.to_string()];
    let mut n = 0;
    while let Some(pid) = queue.pop() {
        if have.contains(&pid) { continue; }
        n += 1;
        if n > 12 { return Err("Too many dependencies; stopped.".into()); }
        let q = format!("{API}/project/{pid}/version?loaders={}&game_versions={}", crate::net::enc("[\"fabric\"]"), crate::net::enc(&format!("[\"{game}\"]")));
        let versions = crate::net::get_json(&q)?;
        let v = versions.as_array().and_then(|a| a.first()).ok_or(format!("No Fabric {game} version of that mod."))?;
        let files = v["files"].as_array().ok_or("no files")?;
        let f = files.iter().find(|f| f["primary"] == true).or(files.first()).ok_or("no files")?;
        let name = f["filename"].as_str().ok_or("no file name")?;
        if name.contains(['/', '\\']) || name.contains("..") { return Err("Bad file name from Modrinth.".into()); }
        crate::net::download_verified(f["url"].as_str().ok_or("no url")?, ("sha512", f["hashes"]["sha512"].as_str().unwrap_or("")), &p.mods().join(name))?;
        have.insert(pid);
        for d in v["dependencies"].as_array().into_iter().flatten() {
            if d["dependency_type"] == "required" { if let Some(dp) = d["project_id"].as_str() { queue.push(dp.into()); } }
        }
    }
    Ok(())
}
