// The wardrobe (port of src/skins.js): PNGs in ~/.orbit/skins + skins.json, the built-in skins in assets\skins,
// and the Minecraft services calls that put a skin or cape on the account. Tokens only go to api.minecraftservices.com.
use crate::net;
use serde_json::{Value, json};
use std::io::Read;
use std::path::{Path, PathBuf};

const API: &str = "https://api.minecraftservices.com";
const MAX_BYTES: usize = 256 * 1024;
const BUILTIN: [(&str, &str, bool, &str); 1] = [("frost-knight", "Frost Knight", false, "frost-knight.png")];

#[derive(Clone, Debug)]
pub struct Entry { pub id: String, pub name: String, pub slim: bool, pub builtin: bool, pub source: String, pub added: i64, pub hash: String, pub path: PathBuf }

pub fn dir(data: &Path) -> PathBuf { data.join("skins") }
fn index_file(data: &Path) -> PathBuf { dir(data).join("skins.json") }
/// skins.json: { entries: [{ id, name, slim, file, hash, added, source }], known: { hash: textureUrl } }.
fn read_index(data: &Path) -> Value {
    let mut j: Value = std::fs::read_to_string(index_file(data)).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or(json!({}));
    if !j["entries"].is_array() { j["entries"] = json!([]); }
    if !j["known"].is_object() { j["known"] = json!({}); }
    j
}
fn write_index(data: &Path, ix: &Value) -> Result<(), String> {
    std::fs::create_dir_all(dir(data)).map_err(|e| e.to_string())?;
    std::fs::write(index_file(data), serde_json::to_string_pretty(ix).unwrap()).map_err(|e| e.to_string())
}
pub fn hash_of(b: &[u8]) -> String { net::sha1_hex(b)[..12].to_string() }
fn clean_name(s: &str) -> String {
    let t: String = s.chars().filter(|c| !c.is_control() && *c != '<' && *c != '>').collect::<String>().trim().chars().take(32).collect();
    if t.is_empty() { "Skin".into() } else { t }
}
/// Width and height from a PNG header.
pub fn png_size(b: &[u8]) -> Option<(u32, u32)> {
    if b.len() < 33 || b[..4] != [0x89, 0x50, 0x4e, 0x47] || &b[12..16] != b"IHDR" { return None; }
    Some((u32::from_be_bytes(b[16..20].try_into().ok()?), u32::from_be_bytes(b[20..24].try_into().ok()?)))
}
pub fn check_skin(b: &[u8]) -> Result<(), String> {
    let (w, h) = png_size(b).ok_or("That file is not a PNG image.")?;
    if w != 64 || (h != 64 && h != 32) { return Err(format!("Minecraft skins are 64 × 64 pixels; this image is {w} × {h}.")); }
    if b.len() > MAX_BYTES { return Err("That skin file is too large to be a Minecraft skin.".into()); }
    Ok(())
}

/// Built-ins first, then the wardrobe file's entries whose PNG still exists. Also returns the known-URL map.
pub fn list(data: &Path, assets: &Path) -> (Vec<Entry>, Value) {
    let ix = read_index(data);
    let mut out = Vec::new();
    for (id, name, slim, file) in BUILTIN {
        let p = assets.join("skins").join(file);
        if let Ok(b) = std::fs::read(&p) { out.push(Entry { id: id.into(), name: name.into(), slim, builtin: true, source: "orbit".into(), added: 0, hash: hash_of(&b), path: p }); }
    }
    for e in ix["entries"].as_array().unwrap() {
        let p = dir(data).join(e["file"].as_str().unwrap_or(""));
        if !p.is_file() { continue; }
        out.push(Entry {
            id: e["id"].as_str().unwrap_or("").into(), name: e["name"].as_str().unwrap_or("Skin").into(), slim: e["slim"] == true, builtin: false,
            source: e["source"].as_str().unwrap_or("file").into(), added: e["added"].as_i64().unwrap_or(0), hash: e["hash"].as_str().unwrap_or("").into(), path: p,
        });
    }
    (out, ix["known"].clone())
}

/// Adds a PNG (or finds the identical one already there): (id, duplicate).
pub fn add(data: &Path, assets: &Path, name: &str, png: &[u8], slim: bool, source: &str, url: Option<&str>) -> Result<(String, String, bool), String> {
    check_skin(png)?;
    let (all, _) = list(data, assets);
    let mut ix = read_index(data);
    let hash = hash_of(png);
    let found = all.iter().find(|e| e.hash == hash).map(|e| (e.id.clone(), e.name.clone()));
    let duplicate = found.is_some();
    let (id, name) = match found {
        Some(f) => f,
        None => {
            let (id, name) = (format!("u-{hash}"), clean_name(name));
            std::fs::create_dir_all(dir(data)).map_err(|e| e.to_string())?;
            std::fs::write(dir(data).join(format!("{id}.png")), png).map_err(|e| e.to_string())?;
            ix["entries"].as_array_mut().unwrap().push(json!({ "id": id, "name": name, "slim": slim, "file": format!("{id}.png"), "hash": hash, "added": crate::auth::now_ms(), "source": source }));
            (id, name)
        }
    };
    if let Some(u) = url { ix["known"][&hash] = json!(u); }
    write_index(data, &ix)?;
    Ok((id, name, duplicate))
}

pub fn update(data: &Path, id: &str, name: Option<&str>, slim: Option<bool>) -> Result<(), String> {
    let mut ix = read_index(data);
    let e = ix["entries"].as_array_mut().unwrap().iter_mut().find(|e| e["id"] == id).ok_or("Orbit's own skins can't be changed.")?;
    if let Some(n) = name { e["name"] = json!(clean_name(n)); }
    if let Some(s) = slim { e["slim"] = json!(s); }
    write_index(data, &ix)
}

/// Moves a wardrobe skin to the Recycle Bin (never deletes it outright).
pub fn remove(data: &Path, id: &str) -> Result<(), String> {
    let mut ix = read_index(data);
    let arr = ix["entries"].as_array_mut().unwrap();
    let i = arr.iter().position(|e| e["id"] == id).ok_or("Orbit's own skins can't be removed.")?;
    let file = dir(data).join(arr[i]["file"].as_str().unwrap_or(""));
    if file.is_file() { win::recycle(&file)?; }
    arr.remove(i);
    write_index(data, &ix)
}

pub fn remember_url(data: &Path, hash: &str, url: &str) {
    let mut ix = read_index(data);
    ix["known"][hash] = json!(url);
    let _ = write_index(data, &ix);
}

// ---------------------------------------------------------------- Minecraft services
fn https(u: &str) -> String { u.replacen("http:", "https:", 1) }
fn mc_error(status: u16, d: &Value) -> String {
    match status {
        401 => "Your Microsoft sign-in has expired. Sign out, then sign in again.".into(),
        429 => "Minecraft only allows a few skin changes at a time. Wait a minute, then try again.".into(),
        _ => match d["errorMessage"].as_str().or(d["error"].as_str()) { Some(m) => format!("Minecraft said: {m}"), None => format!("Minecraft's servers answered HTTP {status}.") },
    }
}
enum Body<'a> { None, Json(Value), Raw(&'a [u8], &'a str) }
fn mc(method: &str, path: &str, token: &str, body: Body) -> Result<Value, String> {
    let req = net::agent().request(method, &format!("{API}{path}")).set("Authorization", &format!("Bearer {token}")).set("Accept", "application/json");
    let res = match body { Body::None => req.call(), Body::Json(j) => req.send_json(j), Body::Raw(b, t) => req.set("Content-Type", t).send_bytes(b) };
    match res {
        Ok(r) => Ok(r.into_json().unwrap_or(Value::Null)),
        Err(ureq::Error::Status(c, r)) => Err(mc_error(c, &r.into_json().unwrap_or(Value::Null))),
        Err(e) => Err(format!("Network error: {e}")),
    }
}

/// A multipart/form-data body. Fields: (name, Some((filename, type)) for files, bytes).
pub fn multipart(fields: &[(&str, Option<(&str, &str)>, &[u8])]) -> (Vec<u8>, String) {
    let boundary = format!("----OrbitSkin{}", &net::sha1_hex(&crate::auth::now_ms().to_le_bytes())[..24]);
    let mut b = Vec::new();
    for (name, file, data) in fields {
        let mut head = format!("--{boundary}\r\nContent-Disposition: form-data; name=\"{name}\"");
        if let Some((f, t)) = file { head += &format!("; filename=\"{f}\"\r\nContent-Type: {t}"); }
        b.extend_from_slice(head.as_bytes());
        b.extend_from_slice(b"\r\n\r\n");
        b.extend_from_slice(data);
        b.extend_from_slice(b"\r\n");
    }
    b.extend_from_slice(format!("--{boundary}--\r\n").as_bytes());
    (b, format!("multipart/form-data; boundary={boundary}"))
}

#[derive(Clone, Debug, Default)]
pub struct AcctCape { pub id: String, pub alias: String, pub url: String, pub active: bool }
#[derive(Clone, Debug, Default)]
pub struct Profile { pub id: String, pub name: String, pub skin_url: Option<String>, pub slim: bool, pub capes: Vec<AcctCape> }
fn shape(d: &Value) -> Profile {
    let skins = d["skins"].as_array().cloned().unwrap_or_default();
    let skin = skins.iter().find(|s| s["state"] == "ACTIVE").or(skins.first());
    Profile {
        id: d["id"].as_str().unwrap_or("").into(), name: d["name"].as_str().unwrap_or("").into(),
        skin_url: skin.and_then(|s| s["url"].as_str()).map(https), slim: skin.is_some_and(|s| s["variant"] == "SLIM"),
        capes: d["capes"].as_array().cloned().unwrap_or_default().iter().map(|c| AcctCape {
            id: c["id"].as_str().unwrap_or("").into(), alias: c["alias"].as_str().unwrap_or("Cape").into(), url: c["url"].as_str().map(https).unwrap_or_default(), active: c["state"] == "ACTIVE",
        }).collect(),
    }
}
pub fn profile(token: &str) -> Result<Profile, String> { Ok(shape(&mc("GET", "/minecraft/profile", token, Body::None)?)) }

/// Skin and cape images come only from Mojang's texture server.
pub fn download(url: &str) -> Result<Vec<u8>, String> {
    let u = https(url);
    if !u.starts_with("https://textures.minecraft.net/") { return Err("Unexpected texture address.".into()); }
    let r = net::agent().get(&u).call().map_err(|e| format!("Could not download the texture ({e})."))?;
    let mut b = Vec::new();
    r.into_reader().take(MAX_BYTES as u64 + 1).read_to_end(&mut b).map_err(|e| e.to_string())?;
    if b.len() > MAX_BYTES || png_size(&b).is_none() { return Err("The texture was not a valid PNG.".into()); }
    Ok(b)
}

/// Uploads a skin PNG with its arm model. THE ACCOUNT CHANGES: only ever called from the Wear it button.
pub fn apply(token: &str, png: &[u8], slim: bool) -> Result<Profile, String> {
    check_skin(png)?;
    let (body, ty) = multipart(&[("variant", None, if slim { b"slim" } else { b"classic" }), ("file", Some(("skin.png", "image/png")), png)]);
    let d = mc("POST", "/minecraft/profile/skins", token, Body::Raw(&body, &ty))?;
    if d["id"].is_string() { Ok(shape(&d)) } else { profile(token) }
}
/// Shows one of the account's capes, or hides it (None). THE ACCOUNT CHANGES: only from the Wear it button.
pub fn set_cape(token: &str, cape: Option<&str>) -> Result<Profile, String> {
    let d = match cape {
        Some(id) => mc("PUT", "/minecraft/profile/capes/active", token, Body::Json(json!({ "capeId": id })))?,
        None => mc("DELETE", "/minecraft/profile/capes/active", token, Body::None)?,
    };
    if d["id"].is_string() { Ok(shape(&d)) } else { profile(token) }
}

/// A player's { id, name } from their name (public).
pub fn lookup_player(name: &str) -> Result<(String, String), String> {
    if name.is_empty() || name.len() > 16 || !name.chars().all(|c| c.is_ascii_alphanumeric() || c == '_') { return Err("Minecraft names are 1 to 16 letters, digits or underscores.".into()); }
    match net::agent().get(&format!("https://api.mojang.com/users/profiles/minecraft/{name}")).call() {
        Ok(r) if r.status() == 204 => Err(format!("No Minecraft account is called {name}.")),
        Ok(r) => { let j: Value = r.into_json().map_err(|e| e.to_string())?; Ok((j["id"].as_str().unwrap_or("").into(), j["name"].as_str().unwrap_or(name).into())) }
        Err(ureq::Error::Status(404, _)) => Err(format!("No Minecraft account is called {name}.")),
        Err(ureq::Error::Status(c, _)) => Err(format!("Mojang answered HTTP {c}. Try again in a minute.")),
        Err(e) => Err(format!("Network error: {e}")),
    }
}
/// Any player's current skin (skins are public): (name, png, slim, url).
pub fn from_name(name: &str) -> Result<(String, Vec<u8>, bool, String), String> {
    let (id, who) = lookup_player(name)?;
    let s = net::get_json(&format!("https://sessionserver.mojang.com/session/minecraft/profile/{id}"))?;
    let prop = s["properties"].as_array().and_then(|a| a.iter().find(|p| p["name"] == "textures").cloned());
    let tex: Value = prop.and_then(|p| p["value"].as_str().and_then(|v| { use base64::Engine; base64::engine::general_purpose::STANDARD.decode(v).ok() }))
        .and_then(|b| serde_json::from_slice::<Value>(&b).ok()).map(|j| j["textures"].clone()).unwrap_or(Value::Null);
    let Some(url) = tex["SKIN"]["url"].as_str() else { return Err(format!("{who} wears one of Minecraft's default skins.")) };
    let png = download(url)?;
    Ok((who, png, tex["SKIN"]["metadata"]["model"] == "slim", https(url)))
}

// ---------------------------------------------------------------- the few Windows calls this page needs
pub mod win {
    use std::ffi::c_void;
    use std::path::{Path, PathBuf};
    #[repr(C)]
    struct FileOp { hwnd: *mut c_void, func: u32, from: *const u16, to: *const u16, flags: u16, aborted: i32, maps: *mut c_void, title: *const u16 }
    #[repr(C)]
    struct OpenFile {
        size: u32, owner: *mut c_void, inst: *mut c_void, filter: *const u16, custom: *mut u16, max_custom: u32, filter_index: u32,
        file: *mut u16, max_file: u32, title_out: *mut u16, max_title: u32, initial_dir: *const u16, title: *const u16, flags: u32,
        file_offset: u16, ext_offset: u16, def_ext: *const u16, cust: isize, hook: *mut c_void, template: *const u16, reserved: *mut c_void, reserved2: u32, flags_ex: u32,
    }
    #[link(name = "shell32", kind = "raw-dylib")]
    unsafe extern "system" { fn SHFileOperationW(op: *mut FileOp) -> i32; }
    #[link(name = "comdlg32", kind = "raw-dylib")]
    unsafe extern "system" { fn GetOpenFileNameW(o: *mut OpenFile) -> i32; }
    fn wide(s: &str) -> Vec<u16> { s.encode_utf16().chain([0]).collect() }

    /// To the Recycle Bin, silently, undoable.
    pub fn recycle(p: &Path) -> Result<(), String> {
        let from: Vec<u16> = p.to_string_lossy().encode_utf16().chain([0, 0]).collect();
        let mut op = FileOp { hwnd: std::ptr::null_mut(), func: 3, from: from.as_ptr(), to: std::ptr::null(), flags: 0x40 | 0x10 | 0x4 | 0x400, aborted: 0, maps: std::ptr::null_mut(), title: std::ptr::null() };
        if unsafe { SHFileOperationW(&mut op) } == 0 { Ok(()) } else { Err("Could not move it to the Recycle Bin.".into()) }
    }
    /// The Windows "Open" dialog for PNGs (blocks: call it from a thread).
    pub fn pick_pngs() -> Vec<PathBuf> {
        let filter: Vec<u16> = "Skins (*.png)\0*.png\0\0".encode_utf16().collect();
        let title = wide("Add skins to your wardrobe");
        let mut buf = vec![0u16; 32768];
        let mut o: OpenFile = unsafe { std::mem::zeroed() };
        o.size = std::mem::size_of::<OpenFile>() as u32;
        o.filter = filter.as_ptr();
        o.file = buf.as_mut_ptr();
        o.max_file = buf.len() as u32;
        o.title = title.as_ptr();
        o.flags = 0x80000 | 0x200 | 0x1000 | 0x800 | 0x8; // explorer, multi-select, must exist, no chdir
        if unsafe { GetOpenFileNameW(&mut o) } == 0 { return vec![]; }
        let parts: Vec<String> = buf.split(|c| *c == 0).take_while(|s| !s.is_empty()).map(String::from_utf16_lossy).collect();
        match parts.len() { 0 => vec![], 1 => vec![PathBuf::from(&parts[0])], _ => parts[1..].iter().map(|f| Path::new(&parts[0]).join(f)).collect() }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn multipart_and_png() {
        let (b, t) = multipart(&[("variant", None, b"slim"), ("file", Some(("skin.png", "image/png")), b"PNGDATA")]);
        let s = String::from_utf8_lossy(&b);
        let boundary = t.split("boundary=").nth(1).unwrap();
        assert!(s.starts_with(&format!("--{boundary}\r\nContent-Disposition: form-data; name=\"variant\"\r\n\r\nslim\r\n")));
        assert!(s.contains("filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\nPNGDATA\r\n"));
        assert!(s.ends_with(&format!("--{boundary}--\r\n")));
        assert!(check_skin(b"nope").is_err());
        assert_eq!(clean_name("  <b>x</b> "), "bx/b");
    }
}
