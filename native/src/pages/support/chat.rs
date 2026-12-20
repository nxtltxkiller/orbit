// Support messages to the Orbit owner, sealed so only the owner can read them, over the public relay (ntfy.sh).
// Port of the support part of src/chat.js: same key file (~/.orbit/chat.json), same crypto (X25519 + HKDF-SHA256 +
// AES-256-GCM over raw-deflated JSON), same inbox topics, so web and native Orbit see the same tickets.
use aes_gcm::aead::{Aead, KeyInit, Payload};
use base64::Engine;
use serde_json::{Value, json};
use sha2::Digest;
use std::path::{Path, PathBuf};

pub const OWNER_PUB: &str = "MCowBQYDK2VuAyEAEagAeWWn5Uq/gwEvKboHw1vyAzwtN4oVyLyJp5MgKVU=";
const RELAY: &str = "https://ntfy.sh";
const B64: base64::engine::GeneralPurpose = base64::engine::general_purpose::STANDARD;

pub fn file(data: &Path) -> PathBuf { data.join("chat.json") }
pub fn load(data: &Path) -> Value { std::fs::read_to_string(file(data)).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or(json!({})) }
fn save(data: &Path, s: &Value) -> Result<(), String> {
    let tmp = file(data).with_extension("json.tmp");
    std::fs::write(&tmp, s.to_string()).map_err(|e| e.to_string())?;
    std::fs::rename(&tmp, file(data)).map_err(|e| e.to_string())
}

#[link(name = "bcrypt", kind = "raw-dylib")]
unsafe extern "system" { fn BCryptGenRandom(alg: *mut std::ffi::c_void, buf: *mut u8, len: u32, flags: u32) -> i32; }
pub fn random<const N: usize>() -> [u8; N] { let mut b = [0u8; N]; unsafe { BCryptGenRandom(std::ptr::null_mut(), b.as_mut_ptr(), N as u32, 2) }; b }
pub fn msg_id() -> String { random::<8>().iter().map(|b| format!("{b:02x}")).collect() }

fn hmac(key: &[u8], msg: &[u8]) -> [u8; 32] {
    let mut k = [0u8; 64];
    if key.len() > 64 { k[..32].copy_from_slice(&sha2::Sha256::digest(key)); } else { k[..key.len()].copy_from_slice(key); }
    let mut inner = sha2::Sha256::new();
    inner.update(k.map(|b| b ^ 0x36)); inner.update(msg);
    let mut outer = sha2::Sha256::new();
    outer.update(k.map(|b| b ^ 0x5c)); outer.update(inner.finalize());
    outer.finalize().into()
}
/// HKDF-SHA256, one block (32 bytes), as node's hkdfSync('sha256', ikm, empty salt, info, 32).
pub fn hkdf32(ikm: &[u8], info: &[u8]) -> [u8; 32] {
    let prk = hmac(&[0u8; 32], ikm);
    let mut m = info.to_vec(); m.push(1);
    hmac(&prk, &m)
}

/// The raw 32-byte key out of node's DER exports (SPKI for public, PKCS#8 for private: the key is the tail).
fn tail32(b64: &str) -> Option<[u8; 32]> { let b = B64.decode(b64).ok()?; (b.len() >= 32).then(|| b[b.len() - 32..].try_into().unwrap()) }

pub fn pair_key(my_priv: &str, their_pub: &str) -> Option<[u8; 32]> {
    let sk = x25519_dalek::StaticSecret::from(tail32(my_priv)?);
    let shared = sk.diffie_hellman(&x25519_dalek::PublicKey::from(tail32(their_pub)?));
    Some(hkdf32(shared.as_bytes(), b"orbit-chat-v1"))
}

pub fn seal(key: &[u8; 32], obj: &Value) -> String {
    use std::io::Write;
    let mut z = flate2::write::DeflateEncoder::new(Vec::new(), flate2::Compression::default());
    let _ = z.write_all(obj.to_string().as_bytes());
    let plain = z.finish().unwrap_or_default();
    let iv = random::<12>();
    let ct = aes_gcm::Aes256Gcm::new(key.into()).encrypt((&iv).into(), Payload { msg: &plain, aad: b"" }).unwrap_or_default();
    let (body, tag) = ct.split_at(ct.len() - 16);
    let mut out = iv.to_vec(); out.extend_from_slice(tag); out.extend_from_slice(body);
    B64.encode(out)
}
pub fn open(key: &[u8; 32], b64: &str) -> Option<Value> {
    use std::io::Read;
    let b = B64.decode(b64).ok()?;
    if b.len() < 28 { return None; }
    let mut ct = b[28..].to_vec(); ct.extend_from_slice(&b[12..28]);
    let plain = aes_gcm::Aes256Gcm::new(key.into()).decrypt(b[..12].into(), Payload { msg: &ct, aad: b"" }).ok()?;
    let mut s = String::new();
    flate2::read::DeflateDecoder::new(&plain[..]).take(1 << 20).read_to_string(&mut s).ok()?;
    serde_json::from_str(&s).ok()
}

pub fn inbox_of(pubk: &str) -> String { format!("orbit-in-{}", &crate::net::sha256_hex(format!("inbox:{pubk}").as_bytes())[..24]) }

fn post(topic: &str, text: &str) -> Result<(), String> {
    crate::net::agent().post(&format!("{RELAY}/{topic}")).set("Content-Type", "text/plain").send_string(text).map(|_| ()).map_err(|e| format!("relay: {e}"))
}
/// Sealed for one key, posted to its inbox (in numbered parts over 3400 chars). SENDS A MESSAGE.
fn envelope_to(s: &Value, to: &str, obj: &Value) -> Result<(), String> {
    let me = s["key"]["pub"].as_str().ok_or("No chat key yet: open web Orbit once.")?;
    let key = pair_key(s["key"]["priv"].as_str().unwrap_or(""), to).ok_or("Bad chat key.")?;
    let c = seal(&key, obj);
    let topic = inbox_of(to);
    if c.len() < 3400 { return post(&topic, &json!({ "f": me, "c": c }).to_string()); }
    let (id, n) = (msg_id(), c.len().div_ceil(3400));
    for i in 0..n { post(&topic, &json!({ "f": me, "id": id, "i": i, "n": n, "p": &c[i * 3400..((i + 1) * 3400).min(c.len())] }).to_string())?; }
    Ok(())
}

const MAX_PARTS: u64 = 64;
const MAX_PART: usize = 8 << 10;
const MAX_TOTAL: usize = 256 << 10;
/// Files one numbered relay part; returns the whole ciphertext once every part is in. Bounds n, i and sizes so a
/// hostile relay can't make us allocate much.
fn add_part(parts: &mut std::collections::HashMap<String, Vec<Option<String>>>, id: &str, n: u64, i: u64, p: Option<&str>) -> Option<String> {
    let p = p?;
    if n == 0 || n > MAX_PARTS || i >= n || p.len() > MAX_PART || parts.len() > 256 { return None; }
    let slot = parts.entry(id.to_string()).or_insert_with(|| vec![None; n as usize]);
    if slot.len() != n as usize { return None; }
    slot[i as usize] = Some(p.to_string());
    if slot.iter().any(Option::is_none) { return None; }
    let c: String = slot.iter().flatten().map(String::as_str).collect();
    (c.len() <= MAX_TOTAL).then_some(c)
}

pub fn is_owner(s: &Value) -> bool { s["key"]["pub"] == OWNER_PUB }
fn sorted(m: &Value) -> Vec<Value> { let mut v: Vec<Value> = m.as_object().map(|o| o.values().cloned().collect()).unwrap_or_default(); v.sort_by_key(|t| -t["at"].as_i64().unwrap_or(0)); v }
pub fn inbox(s: &Value) -> Vec<Value> { sorted(&s["support"]) }
pub fn mine(s: &Value) -> Vec<Value> { sorted(&s["mine"]) }

/// chat.json is read, changed and written by three threads, with the network in between: one at a time.
static IO: std::sync::Mutex<()> = std::sync::Mutex::new(());
/// A question / idea / bug to the owner. SENDS A MESSAGE: only from the Send button.
pub fn send(data: &Path, kind: &str, text: &str, name: &str, uuid: &str) -> Result<(), String> {
    let text: String = text.trim().chars().take(1500).collect();
    if text.is_empty() { return Err("Write something first.".into()); }
    let _io = IO.lock().unwrap_or_else(|e| e.into_inner());
    let mut s = load(data);
    let kind = if ["question", "idea", "bug"].contains(&kind) { kind } else { "question" };
    let t = json!({ "id": msg_id(), "kind": kind, "text": text, "at": super::super::tune::sh::now_ms(), "replies": [] });
    envelope_to(&s, OWNER_PUB, &json!({ "t": "support", "id": t["id"], "kind": kind, "text": text, "name": name, "uuid": uuid, "at": t["at"] }))?;
    if !s["mine"].is_object() { s["mine"] = json!({}); }
    let id = t["id"].as_str().unwrap().to_string();
    s["mine"][id] = t;
    save(data, &s)
}
/// The owner's reply to one ticket. SENDS A MESSAGE: only from a Reply button.
pub fn reply(data: &Path, id: &str, text: &str) -> Result<(), String> {
    let text: String = text.trim().chars().take(1500).collect();
    if text.is_empty() { return Err("Write a reply first.".into()); }
    let _io = IO.lock().unwrap_or_else(|e| e.into_inner());
    let mut s = load(data);
    let to = s["support"][id]["from"].as_str().ok_or("That message is gone.")?.to_string();
    let now = super::super::tune::sh::now_ms();
    envelope_to(&s, &to, &json!({ "t": "supportReply", "ticket": id, "text": text, "at": now }))?;
    if let Some(r) = s["support"][id]["replies"].as_array_mut() { r.push(json!({ "text": text, "at": now, "me": true })); }
    save(data, &s)
}

/// Reads our inbox on the relay (GET only) and files new support messages/replies. Returns how many arrived.
/// `write` = false keeps chat.json untouched (test runs).
pub fn poll(data: &Path, write: bool) -> Result<usize, String> {
    let _io = IO.lock().unwrap_or_else(|e| e.into_inner());
    let mut s = load(data);
    let (Some(me), Some(priv_k)) = (s["key"]["pub"].as_str().map(str::to_string), s["key"]["priv"].as_str().map(str::to_string)) else { return Ok(0) };
    let topic = inbox_of(&me);
    let since = s["since"][&topic].as_str().unwrap_or("12h").to_string();
    let text = crate::net::agent().get(&format!("{RELAY}/{topic}/json?poll=1&since={}", crate::net::enc(&since))).call().map_err(|e| e.to_string())?.into_string().map_err(|e| e.to_string())?;
    let owner = me == OWNER_PUB;
    let mut parts: std::collections::HashMap<String, Vec<Option<String>>> = Default::default();
    let mut got = 0;
    for line in text.lines() {
        let Ok(m) = serde_json::from_str::<Value>(line) else { continue };
        if m["event"] != "message" { continue; }
        if let Some(id) = m["id"].as_str() { s["since"][&topic] = id.into(); }
        let Ok(mut env) = serde_json::from_str::<Value>(m["message"].as_str().unwrap_or("")) else { continue };
        if let (Some(id), Some(n), Some(i)) = (env["id"].as_str(), env["n"].as_u64(), env["i"].as_u64()) {
            let Some(c) = add_part(&mut parts, id, n, i, env["p"].as_str()) else { continue };
            env["c"] = c.into();
        }
        let (Some(from), Some(c)) = (env["f"].as_str(), env["c"].as_str()) else { continue };
        let Some(obj) = pair_key(&priv_k, from).and_then(|k| open(&k, c)) else { continue };
        let time = m["time"].as_i64().unwrap_or(0) * 1000;
        if obj["t"] == "support" && owner {
            let id = obj["id"].as_str().map(str::to_string).unwrap_or_else(msg_id);
            if !s["support"].is_object() { s["support"] = json!({}); }
            let replies = s["support"][&id]["replies"].clone();
            s["support"][&id] = json!({ "id": id, "from": from, "name": obj["name"].as_str().unwrap_or("Player").chars().take(32).collect::<String>(), "uuid": obj["uuid"].as_str().unwrap_or(""),
                "kind": obj["kind"].as_str().unwrap_or("question"), "text": obj["text"].as_str().unwrap_or("").chars().take(1500).collect::<String>(), "at": obj["at"].as_i64().unwrap_or(time),
                "replies": if replies.is_array() { replies } else { json!([]) } });
            got += 1;
        } else if obj["t"] == "supportReply" && from == OWNER_PUB {
            let tk = obj["ticket"].as_str().unwrap_or("");
            if let Some(r) = s["mine"][tk]["replies"].as_array_mut() { r.push(json!({ "text": obj["text"].as_str().unwrap_or(""), "at": obj["at"].as_i64().unwrap_or(time) })); got += 1; }
        }
    }
    if write { save(data, &s)?; }
    Ok(got)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn seal_open_and_hkdf() {
        // RFC 5869 test case 3 (empty salt and info), first 32 bytes of OKM
        let okm = hkdf32(&[0x0b; 22], b"");
        assert_eq!(okm.iter().map(|b| format!("{b:02x}")).collect::<String>(), "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d");
        let k = [7u8; 32];
        let v = json!({ "t": "support", "text": "hi" });
        assert_eq!(open(&k, &seal(&k, &v)).unwrap(), v);
        assert!(inbox_of("abc").starts_with("orbit-in-") && inbox_of("abc").len() == 33);
    }
    #[test]
    fn relay_parts_bounded() {
        let mut m = Default::default();
        assert!(add_part(&mut m, "a", 1_000_000, 0, Some("x")).is_none() && m.is_empty());
        assert!(add_part(&mut m, "a", 2, 2, Some("x")).is_none());
        assert!(add_part(&mut m, "a", 2, 0, Some(&"x".repeat(9000))).is_none());
        assert!(add_part(&mut m, "b", 2, 1, Some("y")).is_none());
        assert!(add_part(&mut m, "b", 3, 0, Some("x")).is_none()); // n changed mid-message
        assert_eq!(add_part(&mut m, "b", 2, 0, Some("x")).as_deref(), Some("xy"));
        // a deflate bomb opens to nothing instead of eating memory
        use std::io::Write;
        let mut z = flate2::write::DeflateEncoder::new(Vec::new(), flate2::Compression::best());
        z.write_all(&vec![b' '; 4 << 20]).unwrap();
        let plain = z.finish().unwrap();
        let k = [7u8; 32]; let iv = [1u8; 12];
        let ct = aes_gcm::Aes256Gcm::new((&k).into()).encrypt((&iv).into(), Payload { msg: &plain, aad: b"" }).unwrap();
        let (body, tag) = ct.split_at(ct.len() - 16);
        let mut out = iv.to_vec(); out.extend_from_slice(tag); out.extend_from_slice(body);
        assert!(open(&k, &B64.encode(out)).is_none());
    }
}
