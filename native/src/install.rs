// Installs Minecraft and a Fabric loader into .minecraft when they are missing (port of src/install.js),
// and fetches Java 25 once (port of src/runtime.js). Every file is checked against its published hash.
use crate::launch::{self, Paths};
use crate::net;
use serde_json::Value;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Mutex;

const MANIFEST: &str = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
const RESOURCES: &str = "https://resources.download.minecraft.net";
const FABRIC_META: &str = "https://meta.fabricmc.net/v2/versions/loader";
const MIN_FABRIC: &str = "0.19.5"; // Sodium Extra, Sword Swing Optimizer and Pitch Display need 0.19.2+

struct Job { url: String, file: PathBuf, sha1: Option<String> }

/// Skips files already there with the right SHA-1; else downloads from a Mojang/Fabric host and checks it.
fn fetch(j: &Job) -> Result<(), String> { net::fetch_game_file(&j.url, &j.file, j.sha1.as_deref()).map(|_| ()) }

/// Runs downloads `width` at a time; say(done, total).
fn pool(jobs: Vec<Job>, width: usize, say: &(dyn Fn(usize, usize) + Sync)) -> Result<(), String> {
    let next = AtomicUsize::new(0);
    let done = AtomicUsize::new(0);
    let err: Mutex<Option<String>> = Mutex::new(None);
    std::thread::scope(|s| {
        for _ in 0..width.min(jobs.len()) {
            s.spawn(|| loop {
                let i = next.fetch_add(1, Ordering::Relaxed);
                if i >= jobs.len() || err.lock().unwrap().is_some() { break; }
                if let Err(e) = fetch(&jobs[i]) { *err.lock().unwrap() = Some(e); break; }
                say(done.fetch_add(1, Ordering::Relaxed) + 1, jobs.len());
            });
        }
    });
    match err.into_inner().unwrap() { Some(e) => Err(e), None => Ok(()) }
}

/// The newest installed Fabric loader for `mc` that Orbit can use.
fn installed(p: &Paths, mc: &str) -> Option<String> {
    launch::find_fabric_version(p, mc, "").ok().filter(|id| crate::mods::cmp_ver(id.split('-').nth(2).unwrap_or("0"), MIN_FABRIC) >= 0)
}

pub fn latest_loader(mc: &str) -> Option<String> {
    let l = net::get_json(&format!("{FABRIC_META}/{mc}")).ok()?;
    let arr = l.as_array()?;
    arr.iter().find(|x| x["loader"]["stable"] == true).or(arr.first()).and_then(|x| x["loader"]["version"].as_str().map(str::to_string))
}

fn install_vanilla(p: &Paths, mc: &str, say: &(dyn Fn(String) + Sync)) -> Result<(), String> {
    say(format!("Finding Minecraft {mc}"));
    let man = net::get_json(MANIFEST)?;
    let entry = man["versions"].as_array().and_then(|v| v.iter().find(|x| x["id"] == mc)).ok_or(format!("Mojang does not list Minecraft {mc}."))?;
    let json = net::get_json(entry["url"].as_str().unwrap_or(""))?;
    let dir = p.mc.join("versions").join(mc);
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    std::fs::write(dir.join(format!("{mc}.json")), json.to_string()).map_err(|e| e.to_string())?;
    let job = |a: &Value, file: PathBuf| Job { url: a["url"].as_str().unwrap_or("").into(), file, sha1: a["sha1"].as_str().map(str::to_string) };
    let libs = p.mc.join("libraries");
    let lib_job = |a: &Value| -> Result<Job, String> {
        let rel = a["path"].as_str().unwrap_or("");
        Ok(job(a, net::safe_join(&libs, rel).ok_or(format!("Unsafe library path from Mojang: {rel}"))?))
    };
    let mut jobs = vec![job(&json["downloads"]["client"], dir.join(format!("{mc}.jar")))];
    for lib in json["libraries"].as_array().into_iter().flatten() {
        let a = &lib["downloads"]["artifact"];
        if a.is_object() && launch::rules_allow_pub(&lib["rules"]) { jobs.push(lib_job(a)?); }
        if let Some(n) = lib["natives"]["windows"].as_str() { // pre-1.19 native classifier jars
            let c = &lib["downloads"]["classifiers"][n.replace("${arch}", "64")];
            if c.is_object() { jobs.push(lib_job(c)?); }
        }
    }
    pool(jobs, 8, &|n, all| say(format!("Downloading Minecraft {n}/{all}")))?;
    let ai = &json["assetIndex"];
    let index = net::get_json(ai["url"].as_str().unwrap_or(""))?;
    let idx_dir = p.mc.join("assets").join("indexes");
    std::fs::create_dir_all(&idx_dir).map_err(|e| e.to_string())?;
    let assets: Vec<Job> = index["objects"].as_object().into_iter().flatten().filter_map(|(_, o)| {
        let h = o["hash"].as_str().filter(|h| net::sha1_ok(h))?;
        Some(Job { url: format!("{RESOURCES}/{}/{h}", &h[..2]), file: p.mc.join("assets").join("objects").join(&h[..2]).join(h), sha1: Some(h.into()) })
    }).collect();
    pool(assets, 16, &|n, all| if n % 50 == 0 || n == all { say(format!("Downloading sounds and textures {n}/{all}")) })?;
    // last: its presence says the assets are all there
    std::fs::write(idx_dir.join(format!("{}.json", ai["id"].as_str().unwrap_or(mc))), index.to_string()).map_err(|e| e.to_string())
}

fn install_fabric(p: &Paths, mc: &str, version: Option<String>, say: &(dyn Fn(String) + Sync)) -> Result<(), String> {
    say("Finding Fabric".into());
    let version = match version { Some(v) => v, None => latest_loader(mc).ok_or(format!("Fabric has no loader for {mc} yet."))? };
    let profile = net::get_json(&format!("{FABRIC_META}/{mc}/{version}/profile/json"))?;
    let id = profile["id"].as_str().ok_or("bad Fabric profile")?.to_string();
    if net::safe_join(&p.mc, &id).is_none() || id.contains('/') { return Err("Fabric sent an unusable profile id.".into()); }
    let libs = p.mc.join("libraries");
    let jobs: Vec<Job> = profile["libraries"].as_array().into_iter().flatten().map(|lib| {
        let name = lib["name"].as_str().unwrap_or("");
        let rel = net::maven_path(name).ok_or(format!("Fabric listed an unusable library: {name}"))?;
        let base = lib["url"].as_str().unwrap_or("https://maven.fabricmc.net/").trim_end_matches('/').to_string() + "/";
        Ok(Job { url: base + &rel, file: net::safe_join(&libs, &rel).ok_or(format!("Unsafe library path: {rel}"))?, sha1: lib["sha1"].as_str().map(str::to_string) })
    }).collect::<Result<_, String>>()?;
    pool(jobs, 8, &|n, all| say(format!("Downloading Fabric {n}/{all}")))?;
    // the profile last: a loader whose download broke off must never look installed (the newest installed one is used)
    let dir = p.mc.join("versions").join(&id);
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    std::fs::write(dir.join(format!("{id}.json")), profile.to_string()).map_err(|e| e.to_string())
}

/// A newer stable Fabric loader for the next start. Runs while a game is already up: asking Fabric's server before
/// every launch made Play wait for the internet.
pub fn update_loader(p: &Paths, mc: &str) { if let Some(v) = latest_loader(mc) { let _ = ensure(p, mc, &v, &|_| {}); } }

/// Makes sure Minecraft + Fabric are installed. Instant when nothing is missing. Ok(true) = Minecraft itself was new.
pub fn ensure(p: &Paths, mc: &str, pinned_loader: &str, say: &(dyn Fn(String) + Sync)) -> Result<bool, String> {
    if pinned_loader.is_empty() && installed(p, mc).is_some() && launch::complete(p, mc, "") { return Ok(false); }
    let has = |v: &str| p.mc.join("versions").join(format!("fabric-loader-{v}-{mc}")).join(format!("fabric-loader-{v}-{mc}.json")).exists();
    let want = if pinned_loader.is_empty() { latest_loader(mc) } else { Some(pinned_loader.to_string()) };
    let fabric_ok = match &want {
        Some(w) => has(w),
        None => installed(p, mc).is_some(),
    };
    let loader_now = || if fabric_ok { want.clone().unwrap_or_default() } else { String::new() };
    if fabric_ok && launch::complete(p, mc, &loader_now()) { return Ok(false); }
    let had_vanilla = p.mc.join("versions").join(mc).join(format!("{mc}.json")).exists();
    if !fabric_ok { say(match &want { Some(w) => format!("Updating Fabric loader to {w}"), None => "Installing Fabric".into() }); install_fabric(p, mc, want.clone(), say)?; }
    if !had_vanilla || !launch::complete(p, mc, want.as_deref().unwrap_or("")) { install_vanilla(p, mc, say)?; }
    if !launch::complete(p, mc, want.as_deref().unwrap_or("")) { return Err("Minecraft is still missing files after the download. Check the connection and press Play again.".into()); }
    Ok(!had_vanilla)
}

// ---------------------------------------------------------------- Java 25 (runtime.js)

/// Fetches Eclipse Temurin 25 (JRE) once into ~/.orbit/runtime/jre25, SHA-256 checked against Adoptium's listing.
pub fn ensure_java25(data: &Path, say: &(dyn Fn(String) + Sync)) -> Result<bool, String> {
    let home = data.join("runtime").join("jre25");
    if home.join("bin").join("javaw.exe").exists() { return Ok(false); }
    let list = net::get_json("https://api.adoptium.net/v3/assets/latest/25/hotspot?os=windows&architecture=x64&image_type=jre&vendor=eclipse")?;
    let pkg = &list[0]["binary"]["package"];
    let (link, sum) = (pkg["link"].as_str().unwrap_or(""), pkg["checksum"].as_str().unwrap_or(""));
    if !link.starts_with("https://github.com/adoptium/") || sum.len() != 64 { return Err("unexpected Adoptium listing".into()); }
    say(format!("Downloading Java 25 ({} MB) for more FPS…", pkg["size"].as_u64().unwrap_or(0) / 1048576));
    let dir = data.join("runtime");
    let zip = dir.join("jre25.zip");
    net::download_verified(link, ("sha256", sum), &zip)?;
    let tmp = dir.join("unpack");
    let _ = std::fs::remove_dir_all(&tmp);
    std::fs::create_dir_all(&tmp).map_err(|e| e.to_string())?;
    let tar = Path::new(&std::env::var("SystemRoot").unwrap_or("C:\\Windows".into())).join("System32\\tar.exe");
    use std::os::windows::process::CommandExt;
    let ok = std::process::Command::new(tar).arg("-xf").arg(&zip).arg("-C").arg(&tmp).creation_flags(0x0800_0000).status().map(|s| s.success()).unwrap_or(false);
    if !ok { return Err("could not unpack Java 25".into()); }
    let top = std::fs::read_dir(&tmp).map_err(|e| e.to_string())?.flatten().map(|e| e.path()).find(|d| d.join("bin\\javaw.exe").exists()).ok_or("no javaw.exe in the archive")?;
    let _ = std::fs::remove_dir_all(&home);
    std::fs::rename(&top, &home).map_err(|e| e.to_string())?;
    let _ = std::fs::remove_dir_all(&tmp);
    let _ = std::fs::remove_file(&zip);
    say("Java 25 ready: it is used from the next launch.".into());
    Ok(true)
}

#[cfg(test)]
mod tests {
    #[test]
    fn maven() { assert_eq!(crate::net::maven_path("net.fabricmc:fabric-loader:0.19.5").unwrap(), "net/fabricmc/fabric-loader/0.19.5/fabric-loader-0.19.5.jar"); }
}
