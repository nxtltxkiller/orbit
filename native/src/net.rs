// HTTP for every page: one TLS agent (Windows certificate store via schannel), JSON helpers and
// downloads that are checked against a hash before they land on disk.
#![allow(dead_code)]
use serde_json::Value;
use sha1::Digest;
use std::io::Read;
use std::path::Path;
use std::sync::{Arc, OnceLock};
use std::time::Duration;

pub const UA: &str = "Orbit/2.0 (personal Minecraft launcher)";

pub fn agent() -> &'static ureq::Agent {
    static A: OnceLock<ureq::Agent> = OnceLock::new();
    A.get_or_init(|| ureq::AgentBuilder::new()
        .tls_connector(Arc::new(native_tls::TlsConnector::new().expect("TLS")))
        .timeout_connect(Duration::from_secs(10)).timeout_read(Duration::from_secs(60))
        .user_agent(UA).build())
}

fn take(res: Result<ureq::Response, ureq::Error>) -> Result<ureq::Response, String> {
    match res {
        Ok(r) => Ok(r),
        Err(ureq::Error::Status(c, r)) => Err(format!("HTTP {c}: {}", r.into_string().unwrap_or_default().chars().take(200).collect::<String>())),
        Err(e) => Err(format!("Network error: {e}")),
    }
}

pub fn get_json(url: &str) -> Result<Value, String> { take(agent().get(url).call())?.into_json().map_err(|e| e.to_string()) }
pub fn get_json_auth(url: &str, bearer: &str) -> Result<Value, String> { take(agent().get(url).set("Authorization", &format!("Bearer {bearer}")).call())?.into_json().map_err(|e| e.to_string()) }
pub fn post_json(url: &str, body: &Value) -> Result<Value, String> { take(agent().post(url).send_json(body.clone()))?.into_json().map_err(|e| e.to_string()) }

/// Downloads at most 256 MB; anything bigger is an error, not a silent truncation.
pub fn get_bytes(url: &str) -> Result<Vec<u8>, String> { get_bytes_max(url, 256 << 20) }
pub fn get_bytes_max(url: &str, max: u64) -> Result<Vec<u8>, String> {
    let r = take(agent().get(url).call())?;
    let mut b = Vec::new();
    r.into_reader().take(max + 1).read_to_end(&mut b).map_err(|e| e.to_string())?;
    if b.len() as u64 > max { return Err(format!("Download too big (over {} MB).", max >> 20)); }
    Ok(b)
}

/// The host of an https:// URL (lower-cased, no port), or None for anything else.
pub fn https_host(url: &str) -> Option<String> {
    let rest = url.strip_prefix("https://")?;
    let auth = rest.split(['/', '?', '#']).next()?;
    if auth.contains('@') || auth.is_empty() { return None; }
    Some(auth.split(':').next()?.to_ascii_lowercase())
}
/// Game libraries, the client jar and assets come only from Mojang's and Fabric's own hosts.
pub fn game_host_ok(url: &str) -> bool {
    https_host(url).is_some_and(|h| ["maven.fabricmc.net", "libraries.minecraft.net", "resources.download.minecraft.net", "piston-data.mojang.com", "piston-meta.mojang.com"].contains(&h.as_str()))
}
/// `root` joined with a '/'-separated relative path, or None if it could leave root (.., absolute, drive, UNC, ADS).
pub fn safe_join(root: &Path, rel: &str) -> Option<std::path::PathBuf> {
    if rel.is_empty() || rel.contains(['\\', ':', '\0']) { return None; }
    let mut out = root.to_path_buf();
    for c in rel.split('/') {
        if c.is_empty() || c == "." || c == ".." || c.ends_with('.') || c.ends_with(' ') { return None; }
        out.push(c);
    }
    Some(out)
}
/// "group:artifact:version[:classifier]" to its Maven path, or None if any part is unsafe.
pub fn maven_path(name: &str) -> Option<String> {
    let p: Vec<&str> = name.split(':').collect();
    let ok = |s: &str| !s.is_empty() && !s.starts_with('.') && s.chars().all(|c| c.is_ascii_alphanumeric() || "._-+".contains(c));
    if !(3..=4).contains(&p.len()) || !p.iter().all(|s| ok(s)) || p[0].split('.').any(str::is_empty) { return None; }
    let c = p.get(3).map(|c| format!("-{c}")).unwrap_or_default();
    Some(format!("{}/{a}/{v}/{a}-{v}{c}.jar", p[0].replace('.', "/"), a = p[1], v = p[2]))
}
/// A hash's hex, checked: 40 hex chars for sha1.
pub fn sha1_ok(h: &str) -> bool { h.len() == 40 && h.chars().all(|c| c.is_ascii_hexdigit()) }
/// True when the file on disk has this SHA-1 (cached files are trusted by content, never by size).
pub fn file_sha1_is(path: &Path, h: &str) -> bool { std::fs::read(path).is_ok_and(|b| sha1_hex(&b).eq_ignore_ascii_case(h)) }
/// The SHA-1 Maven publishes next to an artifact (`<url>.sha1`), for Fabric profiles that carry no hashes.
pub fn maven_sha1(url: &str) -> Result<String, String> {
    let b = get_bytes_max(&format!("{url}.sha1"), 1024)?;
    let h: String = String::from_utf8_lossy(&b).split_whitespace().next().unwrap_or("").to_string();
    if sha1_ok(&h) { Ok(h) } else { Err(format!("No checksum published for {url}")) }
}

pub fn sha1_hex(b: &[u8]) -> String { hex(&sha1::Sha1::digest(b)) }
pub fn sha256_hex(b: &[u8]) -> String { hex(&sha2::Sha256::digest(b)) }
pub fn sha512_hex(b: &[u8]) -> String { hex(&sha2::Sha512::digest(b)) }
fn hex(d: &[u8]) -> String { d.iter().map(|x| format!("{x:02x}")).collect() }

/// Downloads `url` to `dest` only if its hash matches. `hash` = ("sha1"|"sha256"|"sha512", hex).
pub fn download_verified(url: &str, hash: (&str, &str), dest: &Path) -> Result<(), String> {
    let b = get_bytes(url)?;
    let got = match hash.0 { "sha1" => sha1_hex(&b), "sha256" => sha256_hex(&b), "sha512" => sha512_hex(&b), h => return Err(format!("unknown hash {h}")) };
    if !got.eq_ignore_ascii_case(hash.1) { return Err(format!("{} checksum mismatch", dest.file_name().map(|f| f.to_string_lossy().into_owned()).unwrap_or_default())); }
    write_atomic(dest, &b)
}

/// One game file (library, client jar, asset): only from Mojang/Fabric hosts, only with a SHA-1 (Fabric's Maven
/// sidecar when the profile has none), and a file already on disk counts only if its content matches. Fails closed.
/// Ok(true) = downloaded.
pub fn fetch_game_file(url: &str, file: &Path, sha1: Option<&str>) -> Result<bool, String> {
    let name = file.file_name().map(|f| f.to_string_lossy().into_owned()).unwrap_or_default();
    if !game_host_ok(url) { return Err(format!("Refused download of {name} from an unknown host.")); }
    let h = match sha1 {
        Some(h) if sha1_ok(h) => h.to_string(),
        Some(_) => return Err(format!("Bad checksum listed for {name}")),
        None if https_host(url).as_deref() == Some("maven.fabricmc.net") => maven_sha1(url)?,
        None => return Err(format!("No checksum listed for {name}")),
    };
    if file_sha1_is(file, &h) { return Ok(false); }
    let b = get_bytes(url)?;
    if !sha1_hex(&b).eq_ignore_ascii_case(&h) { return Err(format!("Checksum mismatch: {name}")); }
    write_atomic(file, &b)?;
    Ok(true)
}

/// Writes through a uniquely named .part file then renames, so parallel writers never share a temp file.
pub fn write_atomic(dest: &Path, b: &[u8]) -> Result<(), String> {
    static N: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
    if let Some(d) = dest.parent() { std::fs::create_dir_all(d).map_err(|e| e.to_string())?; }
    let n = N.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let tmp = dest.with_file_name(format!("{}.{}-{n}.part", dest.file_name().map(|f| f.to_string_lossy().into_owned()).unwrap_or_default(), std::process::id()));
    std::fs::write(&tmp, b).map_err(|e| e.to_string())?;
    std::fs::rename(&tmp, dest).map_err(|e| { let _ = std::fs::remove_file(&tmp); e.to_string() })
}

/// Percent-encodes a query value.
pub fn enc(s: &str) -> String { s.bytes().map(|c| if c.is_ascii_alphanumeric() || b"-_.~".contains(&c) { (c as char).to_string() } else { format!("%{c:02X}") }).collect() }

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn paths_and_hosts() {
        let r = Path::new("C:\\mc\\libraries");
        assert!(safe_join(r, "org/ow2/asm/asm-9.jar").is_some());
        for bad in ["", "../x.jar", "a/../../x", "C:/Windows/x", "/abs", "a\\..\\b", "a//b", "a/./b", "x.jar:ads", "a/b. ", "\\\\srv\\s"] { assert!(safe_join(r, bad).is_none(), "{bad}"); }
        assert_eq!(maven_path("net.fabricmc:fabric-loader:0.16.0").unwrap(), "net/fabricmc/fabric-loader/0.16.0/fabric-loader-0.16.0.jar");
        assert_eq!(maven_path("org.ow2.asm:asm:9.6:sources").unwrap(), "org/ow2/asm/asm/9.6/asm-9.6-sources.jar");
        for bad in ["a:b", "..:x:1", "a:../b:1", "a:b:1:2:3", "a..b:c:1", "a:b:1/2", "a:b:C\\x"] { assert!(maven_path(bad).is_none(), "{bad}"); }
        assert!(game_host_ok("https://maven.fabricmc.net/x") && game_host_ok("https://Libraries.minecraft.net:443/x"));
        for bad in ["http://maven.fabricmc.net/x", "https://maven.fabricmc.net.evil.com/x", "https://evil.com/maven.fabricmc.net", "https://maven.fabricmc.net@evil.com/x"] { assert!(!game_host_ok(bad), "{bad}"); }
    }
    #[test]
    fn atomic_writes_unique_parts() {
        let d = std::env::temp_dir().join(format!("orbit-net-{}", std::process::id()));
        let f = d.join("x.bin");
        std::thread::scope(|s| for i in 0..8u8 { let f = &f; s.spawn(move || write_atomic(f, &[i; 1000]).unwrap()); });
        assert_eq!(std::fs::read(&f).unwrap().len(), 1000);
        assert_eq!(std::fs::read_dir(&d).unwrap().count(), 1);
        let _ = std::fs::remove_dir_all(&d);
    }
}
