// Party signalling over the public relay (port of src/party.js): an invite code ORB-XXXXX-XXXXX (50 random bits),
// a relay topic hashed from it and every message sealed with AES-256-GCM under a key derived from it (HKDF), so the
// relay sees scrambled bytes on a random-looking topic. Same format as web Orbit, so both can be in one party.
use crate::pages::support::chat;
use serde_json::Value;
use std::io::{BufRead, BufReader};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

const RELAY: &str = "https://ntfy.sh";
const ALPHABET: &[u8; 32] = b"0123456789ABCDEFGHJKMNPQRSTVWXYZ"; // Crockford base32: no I, L, O, U
const MAX_BYTES: usize = 3900; // the relay turns anything over 4096 bytes into an attachment

pub fn new_code() -> String {
    let s: String = chat::random::<10>().iter().map(|b| ALPHABET[(b & 31) as usize] as char).collect();
    format!("ORB-{}-{}", &s[..5], &s[5..])
}
/// Accepts what people paste ("orb-7kq2x-m4pzt", "7KQ2XM4PZT", spaces) and returns ORB-XXXXX-XXXXX.
pub fn normalize(code: &str) -> Result<String, String> {
    let mut s: String = code.to_uppercase().chars().filter(|c| c.is_ascii_alphanumeric()).collect();
    if s.starts_with("ORB") && s.len() == 13 { s = s[3..].to_string(); }
    let s: String = s.chars().map(|c| match c { 'O' => '0', 'I' | 'L' => '1', c => c }).collect();
    if s.len() != 10 || s.bytes().any(|c| !ALPHABET.contains(&c)) { return Err("That isn't a party code. It looks like ORB-7KQ2X-M4PZT.".into()); }
    Ok(format!("ORB-{}-{}", &s[..5], &s[5..]))
}
pub fn topic_of(code: &str) -> String { format!("orbit-party-{}", &crate::net::sha256_hex(code.as_bytes())[..24]) }
pub fn key_of(code: &str) -> [u8; 32] { chat::hkdf32(code.as_bytes(), b"orbit-party-v1") }

/// Seals one message and posts it. SENDS TO THE RELAY: only from a real party (never in demo/test mode).
pub fn send(topic: &str, key: &[u8; 32], msg: &Value) -> Result<(), String> {
    let mut m = msg.clone();
    m["at"] = crate::auth::now_ms().into();
    let body = chat::seal(key, &m);
    if body.len() > MAX_BYTES { return Err(format!("Party message too big ({} bytes).", body.len())); }
    crate::net::agent().post(&format!("{RELAY}/{topic}")).set("Content-Type", "text/plain").timeout(Duration::from_secs(15)).send_string(&body).map(|_| ()).map_err(|e| format!("relay: {e}"))
}

fn stream_agent() -> &'static ureq::Agent {
    static A: OnceLock<ureq::Agent> = OnceLock::new();
    // the relay sends a keep-alive every ~45 s: a stream quiet for 100 s is dead
    A.get_or_init(|| ureq::AgentBuilder::new().tls_connector(Arc::new(native_tls::TlsConnector::new().expect("TLS")))
        .timeout_connect(Duration::from_secs(10)).timeout_read(Duration::from_secs(100)).user_agent(crate::net::UA).build())
}

/// Listens to the party's topic (read-only GET stream) until `stop`: decrypted messages and {t:'relay', up} go into
/// `inbox`. Reconnects with backoff (1 s .. 30 s). Messages not sealed with this key, or older than 2 min, are dropped.
pub fn listen(topic: String, key: [u8; 32], inbox: Arc<Mutex<Vec<Value>>>, stop: Arc<AtomicBool>, ctx: eframe::egui::Context) {
    std::thread::spawn(move || {
        let mut wait = 1u64;
        let push = |v: Value| { inbox.lock().unwrap().push(v); ctx.request_repaint(); };
        while !stop.load(Ordering::SeqCst) {
            if let Ok(r) = stream_agent().get(&format!("{RELAY}/{topic}/json")).call() {
                for line in BufReader::new(r.into_reader()).lines() {
                    if stop.load(Ordering::SeqCst) { return; }
                    let Ok(line) = line else { break };
                    let Ok(m) = serde_json::from_str::<Value>(&line) else { continue };
                    if m["event"] == "open" { wait = 1; push(serde_json::json!({ "t": "relay", "up": true })); continue; }
                    if m["event"] != "message" { continue; }
                    let Some(obj) = m["message"].as_str().and_then(|s| chat::open(&key, s)) else { continue };
                    let Some(t) = obj["t"].as_str() else { continue };
                    if t == "relay" || (crate::auth::now_ms() - obj["at"].as_i64().unwrap_or(0)).abs() > 120_000 { continue; }
                    push(obj);
                }
            }
            if stop.load(Ordering::SeqCst) { return; }
            push(serde_json::json!({ "t": "relay", "up": false }));
            std::thread::sleep(Duration::from_secs(wait));
            wait = (wait * 2).min(30);
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn codes_topics_and_keys_match_the_web() {
        let c = new_code();
        assert!(normalize(&c).is_ok_and(|n| n == c));
        assert_ne!(new_code(), c);
        assert_eq!(normalize(" orb 7kq2x-m4pzt ").unwrap(), "ORB-7KQ2X-M4PZT");
        assert_eq!(normalize("7KQ2XM4PZT").unwrap(), "ORB-7KQ2X-M4PZT");
        assert_eq!(normalize("ORB-7KQ2X-M4PZO").unwrap(), "ORB-7KQ2X-M4PZ0");
        assert!(normalize("ORB-123").is_err() && normalize("ORB-UUUUU-UUUUU").is_err());
        let t = topic_of("ORB-7KQ2X-M4PZT");
        assert_eq!(t.len(), "orbit-party-".len() + 24);
        assert_ne!(t, topic_of("ORB-7KQ2X-M4PZV"));
        let k = key_of("ORB-7KQ2X-M4PZT");
        let msg = serde_json::json!({ "t": "hello", "f": "abc", "name": "NTx" });
        let sealed = chat::seal(&k, &msg);
        assert_eq!(chat::open(&k, &sealed), Some(msg));
        assert!(chat::open(&key_of("ORB-7KQ2X-M4PZV"), &sealed).is_none());
    }
}
