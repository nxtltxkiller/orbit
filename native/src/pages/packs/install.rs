// Installs a Minecraft version + its Fabric loader into .minecraft when they are missing (port of src/install.js
// ensure(), for any version: modpack and speedrun instances need 1.16.1, 1.20.1, ...). Every file is checked
// against its published SHA-1 (and size) before it lands. Runs only when the player presses Play on an instance.
use crate::launch::{self, Paths};
use crate::mods::cmp_ver;
use crate::net;
use serde_json::Value;
use std::fs;
use std::path::PathBuf;
use std::sync::Mutex;
use std::sync::atomic::{AtomicUsize, Ordering};

const MANIFEST: &str = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
const RESOURCES: &str = "https://resources.download.minecraft.net";
const FABRIC_META: &str = "https://meta.fabricmc.net/v2/versions";
const MIN_FABRIC: &str = "0.19.5";

pub(crate) struct Job { pub url: String, pub file: PathBuf, pub sha1: Option<String> }

fn job(url: &str, file: PathBuf, o: &Value) -> Job {
    Job { url: url.into(), file, sha1: o["sha1"].as_str().map(str::to_string) }
}

/// Downloads url to file unless a file with the expected SHA-1 is already there. Never writes unchecked bytes,
/// only fetches from Mojang/Fabric hosts, and refuses files with no checksum.
pub(crate) fn fetch_file(j: &Job) -> Result<bool, String> { net::fetch_game_file(&j.url, &j.file, j.sha1.as_deref()) }

/// Runs the downloads `width` at a time; progress(done, all) from the calling thread. Stops at the first error.
pub(crate) fn pool(jobs: &[Job], width: usize, progress: &dyn Fn(usize, usize)) -> Result<(), String> {
    let (next, done, err) = (AtomicUsize::new(0), AtomicUsize::new(0), Mutex::new(None::<String>));
    std::thread::scope(|s| {
        for _ in 0..width.min(jobs.len()) {
            s.spawn(|| loop {
                if err.lock().unwrap().is_some() { break; }
                let i = next.fetch_add(1, Ordering::SeqCst);
                let Some(j) = jobs.get(i) else { break };
                if let Err(e) = fetch_file(j) { err.lock().unwrap().get_or_insert(e); break; }
                done.fetch_add(1, Ordering::SeqCst);
            });
        }
        let mut last = usize::MAX;
        loop {
            let d = done.load(Ordering::SeqCst);
            if d != last { progress(d, jobs.len()); last = d; }
            if d >= jobs.len() || err.lock().unwrap().is_some() { break; }
            std::thread::sleep(std::time::Duration::from_millis(120));
        }
    });
    match err.into_inner().unwrap() { Some(e) => Err(e), None => Ok(()) }
}

/// Stable Minecraft releases Fabric supports, newest first.
pub(crate) fn game_versions() -> Result<Vec<String>, String> {
    Ok(net::get_json(&format!("{FABRIC_META}/game"))?.as_array().map(|a| a.iter().filter(|v| v["stable"] == true).filter_map(|v| v["version"].as_str().map(str::to_string)).collect()).unwrap_or_default())
}

/// The newest stable Fabric loader for a version, or None offline.
pub(crate) fn latest_loader(mc: &str) -> Option<String> {
    let l = net::get_json(&format!("{FABRIC_META}/loader/{mc}")).ok()?;
    let a = l.as_array()?;
    a.iter().find(|x| x["loader"]["stable"] == true).or(a.first()).and_then(|x| x["loader"]["version"].as_str().map(str::to_string))
}

fn has_loader(p: &Paths, mc: &str, v: &str) -> bool {
    let id = format!("fabric-loader-{v}-{mc}");
    p.mc.join("versions").join(&id).join(format!("{id}.json")).exists()
}

pub(crate) fn install_fabric(p: &Paths, mc: &str, version: &str, say: &dyn Fn(&str)) -> Result<(), String> {
    say(&format!("Installing Fabric {version}"));
    let profile = net::get_json(&format!("{FABRIC_META}/loader/{mc}/{version}/profile/json"))?;
    let id = profile["id"].as_str().ok_or("Fabric sent no profile.")?.to_string();
    if !crate::pages::mods_page::modrinth::safe_name(&id) { return Err("Fabric sent an unusable profile id.".into()); }
    let dir = p.mc.join("versions").join(&id);
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let libs = p.mc.join("libraries");
    let jobs: Vec<Job> = profile["libraries"].as_array().cloned().unwrap_or_default().iter().map(|lib| {
        let name = lib["name"].as_str().unwrap_or("");
        let rel = net::maven_path(name).ok_or(format!("Fabric listed an unusable library: {name}"))?;
        let base = lib["url"].as_str().unwrap_or("https://maven.fabricmc.net/").trim_end_matches('/').to_string() + "/";
        Ok(job(&(base + &rel), net::safe_join(&libs, &rel).ok_or(format!("Unsafe library path: {rel}"))?, lib))
    }).collect::<Result<_, String>>()?;
    pool(&jobs, 8, &|n, all| say(&format!("Downloading Fabric {n}/{all}")))?;
    // the profile goes last: its presence is what marks the loader as installed
    fs::write(dir.join(format!("{id}.json")), profile.to_string()).map_err(|e| e.to_string())
}

pub(crate) fn install_vanilla(p: &Paths, mc: &str, say: &dyn Fn(&str)) -> Result<(), String> {
    say(&format!("Finding Minecraft {mc}"));
    let manifest = net::get_json(MANIFEST)?;
    let entry = manifest["versions"].as_array().and_then(|a| a.iter().find(|v| v["id"] == mc)).ok_or(format!("Mojang does not list Minecraft {mc}."))?;
    let json = net::get_json(entry["url"].as_str().unwrap_or(""))?;
    let dir = p.mc.join("versions").join(mc);
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    fs::write(dir.join(format!("{mc}.json")), json.to_string()).map_err(|e| e.to_string())?;
    let libs = p.mc.join("libraries");
    let c = &json["downloads"]["client"];
    let mut jobs = vec![job(c["url"].as_str().unwrap_or(""), dir.join(format!("{mc}.jar")), c)];
    let lib_job = |a: &Value| -> Result<Job, String> {
        let rel = a["path"].as_str().unwrap_or("");
        Ok(job(a["url"].as_str().unwrap_or(""), net::safe_join(&libs, rel).ok_or(format!("Unsafe library path from Mojang: {rel}"))?, a))
    };
    for lib in json["libraries"].as_array().cloned().unwrap_or_default() {
        let a = &lib["downloads"]["artifact"];
        if a.is_object() && launch::rules_allow(&lib["rules"], &Default::default()) { jobs.push(lib_job(a)?); }
        if let Some(n) = launch::native_download(&lib) { jobs.push(lib_job(&n)?); }
    }
    pool(&jobs, 8, &|n, all| say(&format!("Downloading Minecraft {n}/{all}")))?;
    let ai = &json["assetIndex"];
    let index = net::get_json(ai["url"].as_str().unwrap_or(""))?;
    let idir = p.mc.join("assets\\indexes");
    fs::create_dir_all(&idir).map_err(|e| e.to_string())?;
    let objects: Vec<Job> = index["objects"].as_object().map(|m| m.values().filter_map(|o| {
        let h = o["hash"].as_str()?;
        if !net::sha1_ok(h) { return None; }
        let rel = format!("{}/{h}", &h[..2]);
        Some(Job { url: format!("{RESOURCES}/{rel}"), file: p.mc.join("assets\\objects").join(rel.replace('/', "\\")), sha1: Some(h.into()) })
    }).collect()).unwrap_or_default();
    pool(&objects, 16, &|n, all| if n % 50 == 0 || n == all { say(&format!("Downloading sounds and textures {n}/{all}")) })?;
    // the index goes last, like the profile: complete() looks for it
    fs::write(idir.join(format!("{}.json", ai["id"].as_str().unwrap_or(mc))), index.to_string()).map_err(|e| e.to_string())
}

/// Makes sure Minecraft `mc` + Fabric (pinned `loader`, or the newest stable when empty) are installed. Fast when nothing is missing.
pub(crate) fn ensure(p: &Paths, mc: &str, loader: &str, say: &dyn Fn(&str)) -> Result<(), String> {
    let want = if loader.is_empty() { latest_loader(mc) } else { Some(loader.to_string()) };
    let fabric_ok = match &want {
        Some(v) => has_loader(p, mc, v),
        None => launch::find_fabric_version(p, mc, "").ok().and_then(|id| id.split('-').nth(2).map(|v| cmp_ver(v, MIN_FABRIC) >= 0)).unwrap_or(false),
    };
    let pick = want.clone().unwrap_or_default();
    if fabric_ok && launch::game_complete(p, mc, &pick) { return Ok(()); }
    if !fabric_ok {
        let v = match want { Some(v) => v, None => return Err(format!("Fabric has no loader for {mc} (or Fabric's server is unreachable).")) };
        install_fabric(p, mc, &v, say)?;
    }
    if !launch::game_complete(p, mc, &pick) { install_vanilla(p, mc, say)?; }
    if !launch::game_complete(p, mc, &pick) { return Err("Minecraft is still missing files after the download. Check the connection and press Play again.".into()); }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn refuses_unknown_hosts_and_missing_hashes() {
        let f = std::env::temp_dir().join(format!("orbit-inst-host-{}", std::process::id())).join("x.jar");
        let j = |url: &str, sha1: Option<&str>| fetch_file(&Job { url: url.into(), file: f.clone(), sha1: sha1.map(str::to_string) });
        assert!(j("https://evil.example/x.jar", Some(&"0".repeat(40))).unwrap_err().contains("unknown host"));
        assert!(j("https://libraries.minecraft.net/x.jar", None).unwrap_err().contains("No checksum"));
        assert!(j("https://libraries.minecraft.net/x.jar", Some("abc")).unwrap_err().contains("Bad checksum"));
        assert!(!f.exists());
    }

    #[test]
    fn checked_fetch_refuses_bad_bytes() {
        let d = std::env::temp_dir().join(format!("orbit-inst-fetch-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d);
        let j = Job { url: "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json".into(), file: d.join("x.json"), sha1: Some("0".repeat(40)) };
        // offline or not, a wrong checksum never leaves a file behind
        assert!(fetch_file(&j).is_err());
        assert!(!j.file.exists());
        let _ = fs::remove_dir_all(&d);
    }

    /// Live: the Fabric half of an instance install, into a temp .minecraft (never the real one).
    #[test]
    #[ignore]
    fn live_fabric_into_temp() {
        let d = std::env::temp_dir().join(format!("orbit-inst-mc-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d);
        let mut p = Paths::new();
        p.mc = d.clone();
        let v = latest_loader("1.16.1").expect("fabric meta");
        install_fabric(&p, "1.16.1", &v, &|_| {}).unwrap();
        assert!(has_loader(&p, "1.16.1", &v));
        assert!(!launch::game_complete(&p, "1.16.1", &v)); // vanilla still missing
        assert!(game_versions().unwrap().iter().any(|g| g == "1.16.1"));
        let _ = fs::remove_dir_all(d);
    }
}
