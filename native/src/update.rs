// Native auto-update (the node updater swapped resources\app; this swaps the exe). On start, read latest.json
// from the newest orbit-releases release. If it lists "native": { version, url, sha256 } newer than this build,
// download that orbit.exe, check SHA-256 and park it beside the running exe as <exe>.new. On quit the running
// exe is renamed to <exe>.old (Windows allows renaming a running exe) and .new takes its place; the next start
// deletes .old. Private releases: ~/.orbit/update-key (a read-only GitHub token), same as the node updater.
// Every update must carry an Ed25519 signature (native.sig, base64) over "version\nsha256" from the owner's key
// (~/.orbit-owner/update-signing-key.pem, signed with tools/sign-update.ps1); unsigned or mis-signed updates are refused.
use crate::net;
use serde_json::Value;
use std::path::{Path, PathBuf};

const FEED: &str = "https://github.com/nxtltxkiller/orbit-releases/releases/latest/download/latest.json";
const REPO: &str = "nxtltxkiller/orbit-releases";
pub const VERSION: &str = env!("CARGO_PKG_VERSION");

/// Raw Ed25519 public key that signs updates. The private half never leaves the owner's PC.
const UPDATE_PUB: &str = "r3IEu3ob4OeSpqTeHYjpPGqCbRSaopiTvOkwZkKP7Ig=";
const MAX_EXE: u64 = 256 << 20;

fn verify_sig(ver: &str, sha: &str, sig_b64: &str) -> bool {
    use base64::Engine;
    use ed25519_dalek::{Signature, Verifier, VerifyingKey};
    let b64 = base64::engine::general_purpose::STANDARD;
    let Some(pk) = b64.decode(UPDATE_PUB).ok().and_then(|k| <[u8; 32]>::try_from(k).ok()).and_then(|k| VerifyingKey::from_bytes(&k).ok()) else { return false };
    let Some(sig) = b64.decode(sig_b64.trim()).ok().and_then(|s| <[u8; 64]>::try_from(s).ok()).map(|s| Signature::from_bytes(&s)) else { return false };
    sha.len() == 64 && pk.verify(format!("{ver}\n{}", sha.to_ascii_lowercase()).as_bytes(), &sig).is_ok()
}

/// The GitHub token only ever goes to GitHub's own https hosts.
fn auth_host(url: &str) -> bool { net::https_host(url).is_some_and(|h| ["api.github.com", "github.com", "objects.githubusercontent.com"].contains(&h.as_str())) }

/// GET with manual redirects so the token is re-checked against each hop's host and dropped elsewhere.
fn get_auth(url: &str, h: &[(String, String)], accept: &str) -> Result<ureq::Response, String> {
    static A: std::sync::OnceLock<ureq::Agent> = std::sync::OnceLock::new();
    let agent = A.get_or_init(|| ureq::AgentBuilder::new()
        .tls_connector(std::sync::Arc::new(native_tls::TlsConnector::new().expect("TLS")))
        .timeout_connect(std::time::Duration::from_secs(10)).timeout_read(std::time::Duration::from_secs(60))
        .user_agent(net::UA).redirects(0).build());
    let mut url = url.to_string();
    for _ in 0..6 {
        if net::https_host(&url).is_none() { return Err("update link is not https".into()); }
        let mut r = agent.get(&url).set("Accept", accept);
        if auth_host(&url) { for (k, v) in h { r = r.set(k, v); } }
        let res = r.call().map_err(|e| e.to_string())?;
        if !(300..400).contains(&res.status()) { return Ok(res); }
        url = res.header("Location").ok_or("redirect without a location")?.to_string();
    }
    Err("too many redirects".into())
}

fn exe() -> Option<PathBuf> { std::env::current_exe().ok() }
fn with_ext(p: &Path, ext: &str) -> PathBuf { let mut s = p.as_os_str().to_owned(); s.push(ext); PathBuf::from(s) }
/// Only the installed copy updates itself (not a cargo build in target\).
fn installed(e: &Path) -> bool { !e.components().any(|c| c.as_os_str() == "target") }

/// Tune's update-key box (src/update.js setKey): saves a GitHub token to ~/.orbit/update-key, or removes it when empty.
pub fn set_key(data: &Path, k: &str) -> Result<bool, String> {
    let k = k.trim();
    if !k.is_empty() && !valid_key(k) { return Err("That does not look like a GitHub key (github_pat_... or ghp_...).".into()); }
    std::fs::create_dir_all(data).map_err(|e| e.to_string())?;
    if k.is_empty() { let _ = std::fs::remove_file(data.join("update-key")); } else { std::fs::write(data.join("update-key"), k).map_err(|e| e.to_string())?; }
    Ok(!k.is_empty())
}
fn valid_key(k: &str) -> bool {
    let rest = k.strip_prefix("github_pat_").or_else(|| k.strip_prefix("ghp_"));
    rest.is_some_and(|r| r.len() >= 20 && r.chars().all(|c| c.is_ascii_alphanumeric() || c == '_'))
}
pub fn has_key(data: &Path) -> bool { !key(data).is_empty() }

fn key(data: &Path) -> String { std::fs::read_to_string(data.join("update-key")).map(|k| k.trim().to_string()).unwrap_or_default() }

fn fetch_latest(data: &Path) -> Result<(Value, Vec<(String, String)>), String> {
    let k = key(data);
    if k.is_empty() { return net::get_json(FEED).map(|v| (v, vec![])).map_err(|e| if e.contains("404") { "Updates are private: paste the update key in Tune.".into() } else { e }); }
    let auth = vec![("Authorization".to_string(), format!("Bearer {k}")), ("X-GitHub-Api-Version".to_string(), "2022-11-28".to_string())];
    let rel = req_json(&format!("https://api.github.com/repos/{REPO}/releases/latest"), &auth, "application/vnd.github+json")?;
    let asset = rel["assets"].as_array().and_then(|a| a.iter().find(|x| x["name"] == "latest.json")).ok_or("The newest release has no update files.")?;
    let latest = req_json(asset["url"].as_str().unwrap_or(""), &auth, "application/octet-stream")?;
    Ok((latest, auth))
}
fn req_json(url: &str, h: &[(String, String)], accept: &str) -> Result<Value, String> {
    get_auth(url, h, accept)?.into_json().map_err(|e| e.to_string())
}
fn req_bytes(url: &str, h: &[(String, String)]) -> Result<Vec<u8>, String> {
    if h.is_empty() { return net::get_bytes_max(url, MAX_EXE); }
    let mut b = Vec::new();
    std::io::Read::read_to_end(&mut std::io::Read::take(get_auth(url, h, "application/octet-stream")?.into_reader(), MAX_EXE + 1), &mut b).map_err(|e| e.to_string())?;
    if b.len() as u64 > MAX_EXE { return Err("update is too big".into()); }
    Ok(b)
}

/// The stamp beside <exe>.new: "version\nsha256\nsig". Some only when it is signed and .new still matches it.
fn staged(new: &Path, stamp: &Path) -> Option<String> {
    let st = std::fs::read_to_string(stamp).ok()?;
    let mut l = st.lines();
    let (ver, sha, sig) = (l.next()?, l.next()?, l.next()?);
    let b = std::fs::read(new).ok()?;
    (verify_sig(ver, sha, sig) && net::sha256_hex(&b).eq_ignore_ascii_case(sha)).then(|| ver.to_string())
}

/// Checks for and downloads an update. Returns a message for the player, or None when there is nothing to say.
pub fn check(data: &Path, manual: bool) -> Result<Option<String>, String> {
    let Some(e) = exe() else { return Ok(None) };
    let _ = std::fs::remove_file(with_ext(&e, ".old"));
    if !installed(&e) { return Ok(manual.then(|| "Updates only work in the installed Orbit.".to_string())); }
    let (latest, auth) = fetch_latest(data)?;
    let n = &latest["native"];
    let Some(ver) = n["version"].as_str() else { return Ok(manual.then(|| format!("Orbit {VERSION} is the newest."))) };
    if crate::mods::cmp_ver(ver, VERSION) <= 0 { return Ok(manual.then(|| format!("Orbit {VERSION} is the newest."))); }
    let new = with_ext(&e, ".new");
    let stamp = with_ext(&e, ".new.version");
    let (sha, sig) = (n["sha256"].as_str().unwrap_or(""), n["sig"].as_str().unwrap_or(""));
    if !verify_sig(ver, sha, sig) { return Err("update is not signed by Orbit: refused".into()); }
    if staged(&new, &stamp).as_deref() == Some(ver) { return Ok(Some(format!("Orbit {ver} is ready: it installs when you close Orbit."))); }
    let b = req_bytes(n["url"].as_str().ok_or("update has no url")?, &auth)?;
    if !net::sha256_hex(&b).eq_ignore_ascii_case(sha) { return Err("update download was corrupted".into()); }
    let part = with_ext(&e, ".new.part");
    std::fs::write(&part, &b).map_err(|e| e.to_string())?;
    if std::fs::read(&part).map(|r| net::sha256_hex(&r)).ok().as_deref() != Some(&sha.to_ascii_lowercase()) { let _ = std::fs::remove_file(&part); return Err("update did not save cleanly".into()); }
    let _ = std::fs::remove_file(&stamp);
    std::fs::rename(&part, &new).map_err(|e| e.to_string())?;
    std::fs::write(&stamp, format!("{ver}\n{}\n{sig}", sha.to_ascii_lowercase())).map_err(|e| e.to_string())?;
    Ok(Some(format!("Orbit {ver} downloaded: it installs when you close Orbit.")))
}

/// On quit: put a downloaded update in place of the running exe (rolled back if that fails).
pub fn apply() {
    let Some(e) = exe() else { return };
    let (new, old) = (with_ext(&e, ".new"), with_ext(&e, ".old"));
    if !new.exists() || !installed(&e) { return; }
    let stamp = with_ext(&e, ".new.version");
    // re-checked at the last moment: a .new swapped on disk since the download is thrown away, not run
    if staged(&new, &stamp).is_none_or(|v| crate::mods::cmp_ver(&v, VERSION) <= 0) { /* also one older than what runs now */ let _ = std::fs::remove_file(&new); let _ = std::fs::remove_file(&stamp); return; }
    let _ = std::fs::remove_file(&old);
    if std::fs::rename(&e, &old).is_ok() {
        if std::fs::rename(&new, &e).is_err() { let _ = std::fs::rename(&old, &e); }
        else { let _ = std::fs::remove_file(with_ext(&e, ".new.version")); }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn signatures_and_token_hosts() {
        let sha = "a".repeat(64);
        assert!(!verify_sig("2.1.0", &sha, ""));
        assert!(!verify_sig("2.1.0", &sha, &"A".repeat(88)));
        assert!(auth_host("https://api.github.com/repos/x") && auth_host("https://objects.githubusercontent.com/a"));
        for bad in ["http://api.github.com/x", "https://github.com.evil.io/x", "https://evil.io/?u=https://github.com", "https://release-assets.githubusercontent.com/x"] { assert!(!auth_host(bad), "{bad}"); }
        // the stamp check needs a valid signature and the matching file
        let d = std::env::temp_dir().join(format!("orbit-upd-{}", std::process::id()));
        std::fs::create_dir_all(&d).unwrap();
        let (new, stamp) = (d.join("o.exe.new"), d.join("o.exe.new.version"));
        std::fs::write(&new, b"exe").unwrap();
        std::fs::write(&stamp, format!("9.9.9\n{}\nAAAA", net::sha256_hex(b"exe"))).unwrap();
        assert!(staged(&new, &stamp).is_none());
        let _ = std::fs::remove_dir_all(&d);
    }
    /// Run by hand with ORBIT_SIG_TEST="version|sha256|sig" from tools/sign-update.ps1 to prove the key pair matches.
    #[test]
    fn owner_signature_matches_embedded_key() {
        let Ok(v) = std::env::var("ORBIT_SIG_TEST") else { return };
        let p: Vec<&str> = v.split('|').collect();
        assert!(verify_sig(p[0], p[1], p[2]));
        assert!(!verify_sig("0.0.1", p[1], p[2]));
    }
}

#[cfg(test)]
mod key_tests {
    #[test]
    fn update_key_shape() {
        assert!(super::valid_key("github_pat_ABCDEFGHIJ0123456789_xyz"));
        assert!(super::valid_key("ghp_abcdefghij0123456789"));
        assert!(!super::valid_key("ghp_short"));
        assert!(!super::valid_key("ghp_abcdefghij01234567-89"));
    }
}
