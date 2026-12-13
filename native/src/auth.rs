// Microsoft -> Xbox Live -> XSTS -> Minecraft sign-in (port of src/auth.js). The player types their
// password into Microsoft's own page in a throwaway Edge window; Orbit only sees the resulting tokens.
// account.bin is "ODP1" + a DPAPI blob of the same JSON the node launcher wrote, so both read it.
use crate::sys::dpapi;
use serde_json::{Value, json};
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const CLIENT_ID: &str = "00000000402b5328"; // the official Minecraft launcher's Microsoft app
const REDIRECT: &str = "https://login.live.com/oauth20_desktop.srf";
const SCOPE: &str = "service::user.auth.xboxlive.com::MBI_SSL";

pub fn now_ms() -> i64 { SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_millis() as i64 }

fn agent() -> ureq::Agent { ureq::AgentBuilder::new().tls_connector(std::sync::Arc::new(native_tls::TlsConnector::new().expect("TLS"))).timeout(Duration::from_secs(20)).user_agent("Orbit/2.0").build() }

/// (status, body json or Null). Never errors on HTTP status: callers read it.
fn send(req: ureq::Request, body: Option<Body>) -> Result<(u16, Value), String> {
    let req = req.set("Accept", "application/json");
    let res = match body {
        Some(Body::Json(v)) => req.send_json(v),
        Some(Body::Form(f)) => req.send_form(&f.iter().map(|(k, v)| (*k, v.as_str())).collect::<Vec<_>>()),
        None => req.call(),
    };
    let r = match res { Ok(r) => r, Err(ureq::Error::Status(_, r)) => r, Err(e) => return Err(format!("Network error: {e}")) };
    let status = r.status();
    Ok((status, r.into_json::<Value>().unwrap_or(Value::Null)))
}
enum Body { Json(Value), Form(Vec<(&'static str, String)>) }

fn query_param(url: &str, key: &str) -> Option<String> {
    let q = url.split_once('?')?.1.split('#').next()?;
    q.split('&').find_map(|kv| {
        let (k, v) = kv.split_once('=')?;
        (k == key).then(|| decode(v))
    })
}
fn decode(s: &str) -> String {
    let b = s.as_bytes();
    let mut out = Vec::new();
    let mut i = 0;
    while i < b.len() {
        match b[i] {
            b'+' => out.push(b' '),
            b'%' if i + 2 < b.len() => { if let Ok(n) = u8::from_str_radix(&s[i + 1..i + 3], 16) { out.push(n); i += 2; } else { out.push(b'%'); } }
            c => out.push(c),
        }
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}
fn encode(s: &str) -> String {
    s.bytes().map(|c| if c.is_ascii_alphanumeric() || b"-_.~".contains(&c) { (c as char).to_string() } else { format!("%{c:02X}") }).collect()
}

fn edge_exe() -> Option<PathBuf> {
    ["ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA"].iter()
        .filter_map(|v| std::env::var(v).ok())
        .map(|d| Path::new(&d).join("Microsoft\\Edge\\Application\\msedge.exe"))
        .find(|p| p.exists())
}

/// Microsoft's sign-in page in a throwaway Edge window; returns the auth code from the final redirect.
/// The redirect is read from Edge's DevTools target list (local only), then the window is closed.
fn ask_microsoft() -> Result<String, String> {
    let url = format!("https://login.live.com/oauth20_authorize.srf?client_id={CLIENT_ID}&response_type=code&scope={}&redirect_uri={}&prompt=select_account", encode(SCOPE), encode(REDIRECT));
    let edge = edge_exe().ok_or("Microsoft Edge is needed for sign-in and was not found.")?;
    let profile = std::env::temp_dir().join(format!("orbit-login-{}", now_ms()));
    let mut child = std::process::Command::new(edge)
        .args([format!("--user-data-dir={}", profile.display()), "--remote-debugging-port=0".into(), "--no-first-run".into(),
            "--no-default-browser-check".into(), "--window-size=520,720".into(), format!("--app={url}")])
        .spawn().map_err(|e| format!("Could not open the sign-in window: {e}"))?;
    let result = (|| {
        let deadline = std::time::Instant::now() + Duration::from_secs(600);
        let mut port = None;
        while std::time::Instant::now() < deadline {
            std::thread::sleep(Duration::from_millis(300));
            if let Ok(Some(_)) = child.try_wait() { return Err("Sign-in window was closed.".to_string()); }
            if port.is_none() { port = std::fs::read_to_string(profile.join("DevToolsActivePort")).ok().and_then(|t| t.lines().next()?.trim().parse::<u16>().ok()); }
            let Some(p) = port else { continue };
            let Ok((_, list)) = send(agent().get(&format!("http://127.0.0.1:{p}/json/list")), None) else { continue };
            for t in list.as_array().into_iter().flatten() {
                let u = t["url"].as_str().unwrap_or("");
                if !u.starts_with(REDIRECT) { continue; }
                if let Some(code) = query_param(u, "code") { return Ok(code); }
                return Err(query_param(u, "error_description").or_else(|| query_param(u, "error")).unwrap_or("Sign-in was cancelled.".into()));
            }
        }
        Err("Sign-in timed out.".into())
    })();
    let _ = child.kill();
    let _ = child.wait();
    std::thread::sleep(Duration::from_millis(500));
    let _ = std::fs::remove_dir_all(&profile); // no Microsoft cookies kept
    result
}

fn msa_token(params: Vec<(&'static str, String)>) -> Result<Value, String> {
    let mut form = vec![("client_id", CLIENT_ID.to_string()), ("redirect_uri", REDIRECT.to_string()), ("scope", SCOPE.to_string())];
    form.extend(params);
    let (status, d) = send(agent().post("https://login.live.com/oauth20_token.srf"), Some(Body::Form(form)))?;
    if d["access_token"].is_string() { Ok(d) } else { Err(format!("Microsoft sign-in failed: {}", d["error_description"].as_str().map(str::to_string).unwrap_or(format!("HTTP {status}")))) }
}

fn xbox_user_token(msa_access: &str) -> Result<String, String> {
    for prefix in ["t=", "d=", ""] {
        let body = json!({ "Properties": { "AuthMethod": "RPS", "SiteName": "user.auth.xboxlive.com", "RpsTicket": format!("{prefix}{msa_access}") }, "RelyingParty": "http://auth.xboxlive.com", "TokenType": "JWT" });
        let (_, d) = send(agent().post("https://user.auth.xboxlive.com/user/authenticate"), Some(Body::Json(body)))?;
        if let Some(t) = d["Token"].as_str() { return Ok(t.to_string()); }
    }
    Err("Xbox Live rejected the Microsoft sign-in.".into())
}

fn xsts(user_token: &str, rp: &str) -> Result<(String, String, String), String> {
    let body = json!({ "Properties": { "SandboxId": "RETAIL", "UserTokens": [user_token] }, "RelyingParty": rp, "TokenType": "JWT" });
    let (status, d) = send(agent().post("https://xsts.auth.xboxlive.com/xsts/authorize"), Some(Body::Json(body)))?;
    if let Some(t) = d["Token"].as_str() {
        let c = &d["DisplayClaims"]["xui"][0];
        return Ok((t.to_string(), c["uhs"].as_str().unwrap_or("").into(), c["xid"].as_str().unwrap_or("0").into()));
    }
    let code = d["XErr"].as_u64().unwrap_or(0);
    Err(match code {
        2148916233 => "This Microsoft account has no Xbox profile yet. Sign in once at minecraft.net, then try again.".into(),
        2148916235 => "Xbox Live is not available in your country.".into(),
        2148916236 | 2148916237 => "This account needs adult verification before it can play.".into(),
        2148916238 => "This is a child account: an adult has to add it to a Microsoft Family first.".into(),
        0 => format!("Xbox authorization failed (HTTP {status})."),
        c => format!("Xbox authorization failed ({c})."),
    })
}

pub fn minecraft_profile(mc_token: &str) -> Result<Value, String> {
    let (status, d) = send(agent().get("https://api.minecraftservices.com/minecraft/profile").set("Authorization", &format!("Bearer {mc_token}")), None)?;
    if status == 404 { return Err("This account does not own Minecraft: Java Edition.".into()); }
    let Some(id) = d["id"].as_str() else { return Err(format!("Could not load your Minecraft profile (HTTP {status}).")) };
    let skins = d["skins"].as_array().cloned().unwrap_or_default();
    let skin = skins.iter().find(|s| s["state"] == "ACTIVE").or(skins.first());
    Ok(json!({
        "id": id, "name": d["name"],
        "skinUrl": skin.and_then(|s| s["url"].as_str()).map(|u| u.replacen("http:", "https:", 1)),
        "slim": skin.is_some_and(|s| s["variant"] == "SLIM"),
    }))
}

fn from_msa(msa: &Value) -> Result<Value, String> {
    let user = xbox_user_token(msa["access_token"].as_str().unwrap_or(""))?;
    let (xt, uhs, _) = xsts(&user, "rp://api.minecraftservices.com/")?;
    let (status, d) = send(agent().post("https://api.minecraftservices.com/authentication/login_with_xbox"), Some(Body::Json(json!({ "identityToken": format!("XBL3.0 x={uhs};{xt}") }))))?;
    let Some(token) = d["access_token"].as_str() else { return Err(format!("Minecraft sign-in failed (HTTP {status}).")) };
    let profile = minecraft_profile(token)?;
    let xuid = xsts(&user, "http://xboxlive.com").map(|x| x.2).unwrap_or("0".into());
    Ok(json!({
        "msaRefresh": msa["refresh_token"],
        "mc": { "token": token, "expiresAt": now_ms() + d["expires_in"].as_i64().unwrap_or(86400) * 1000 },
        "profile": profile, "xuid": xuid,
    }))
}

pub fn login() -> Result<Value, String> {
    let code = ask_microsoft()?;
    from_msa(&msa_token(vec![("grant_type", "authorization_code".into()), ("code", code)])?)
}

/// The account with a Minecraft token valid for at least 10 more minutes.
pub fn ensure_fresh(a: Value) -> Result<Value, String> {
    if a["mc"]["expiresAt"].as_i64().unwrap_or(0) - now_ms() > 10 * 60 * 1000 { return Ok(a); }
    let Some(r) = a["msaRefresh"].as_str() else { return Err("Your session expired. Sign in again.".into()) };
    let mut fresh = from_msa(&msa_token(vec![("grant_type", "refresh_token".into()), ("refresh_token", r.into())])?)?;
    keep_refresh(&mut fresh, r);
    Ok(fresh)
}
/// Microsoft may omit a new refresh token; then the old one stays valid and must be kept.
fn keep_refresh(fresh: &mut Value, old: &str) { if !fresh["msaRefresh"].is_string() { fresh["msaRefresh"] = old.into(); } }

pub fn load(file: &Path) -> Option<Value> {
    let buf = std::fs::read(file).ok()?;
    let plain = if buf.starts_with(b"ODP1") { dpapi(&buf[4..], false)? } else { return None }; // ponytail: Electron "v10" files not read; sign in again
    serde_json::from_slice(&plain).ok()
}

/// Seals and writes (atomically) or deletes the account file. Errors say what failed, never what was in it.
pub fn save(file: &Path, a: Option<&Value>) -> Result<(), String> {
    let name = file.file_name().map(|f| f.to_string_lossy().into_owned()).unwrap_or_default();
    match a {
        Some(a) => {
            let sealed = dpapi(a.to_string().as_bytes(), true).ok_or_else(|| format!("Could not encrypt {name} (Windows DPAPI)."))?;
            crate::net::write_atomic(file, &[b"ODP1".as_slice(), &sealed].concat()).map_err(|e| format!("Could not save {name}: {e}"))
        }
        None => match std::fs::remove_file(file) {
            Err(e) if e.kind() != std::io::ErrorKind::NotFound => Err(format!("Could not remove {name}: {e}")),
            _ => Ok(()),
        },
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn query() {
        assert_eq!(super::query_param("https://x/y?code=M.C5%2F_a&lc=1", "code").unwrap(), "M.C5/_a");
        assert_eq!(super::query_param("https://x/y?error=access_denied", "code"), None);
        let mut a = serde_json::json!({ "msaRefresh": null });
        super::keep_refresh(&mut a, "old");
        assert_eq!(a["msaRefresh"], "old");
        let mut b = serde_json::json!({ "msaRefresh": "new" });
        super::keep_refresh(&mut b, "old");
        assert_eq!(b["msaRefresh"], "new");
    }
}
