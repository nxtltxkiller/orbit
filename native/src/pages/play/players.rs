// "Orbit players": who posted their SR on the public ranked relay (ntfy) in the last 12 hours. Read-only.
#[derive(Clone, Debug)]
pub(crate) struct Player { pub uuid: String, pub name: String, pub sr: i64, pub at: i64 }

const TOPIC: &str = "orbit-fx-9d11c15fe764aad5fce5bff5"; // src/relay.js TOPIC

pub(crate) fn tier(sr: i64) -> &'static str {
    const T: [&str; 10] = ["LT5", "HT5", "LT4", "HT4", "LT3", "HT3", "LT2", "HT2", "LT1", "HT1"];
    if sr < 1000 { "" } else { T[((sr - 1000) / 100).min(9) as usize] }
}

/// "<uuid32> sr2 <SR> <name>[ kits]" (+ an optional " ~key sig" signature) -> (uuid, sr, name).
// ponytail: the signature is stripped, not verified (no ed25519 crate); fine for a read-only name list.
fn parse(msg: &str) -> Option<(String, i64, String)> {
    let body = msg.split(" ~").next()?;
    let mut it = body.split(' ');
    let uuid = it.next()?;
    if uuid.len() != 32 || !uuid.bytes().all(|c| c.is_ascii_hexdigit() && !c.is_ascii_uppercase()) || it.next()? != "sr2" { return None; }
    let sr: i64 = it.next()?.parse().ok()?;
    let name = it.next()?;
    if name.is_empty() || name.len() > 16 || !name.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_') || sr > 99999 { return None; }
    Some((uuid.into(), sr, name.into()))
}

/// Newest SR per name heard on the relay, newest first.
pub(crate) fn board() -> Result<Vec<Player>, String> {
    let text = String::from_utf8_lossy(&crate::net::get_bytes(&format!("https://ntfy.sh/{TOPIC}/json?since=12h&poll=1"))?).into_owned();
    let mut by: std::collections::HashMap<String, Player> = std::collections::HashMap::new();
    for line in text.lines() {
        let Ok(m) = serde_json::from_str::<serde_json::Value>(line) else { continue };
        if m["event"] != "message" { continue; }
        let Some((uuid, sr, name)) = m["message"].as_str().and_then(parse) else { continue };
        let at = m["time"].as_i64().unwrap_or(0);
        let k = name.to_lowercase();
        if by.get(&k).is_none_or(|p| p.at <= at) { by.insert(k, Player { uuid, name, sr, at }); }
    }
    let mut v: Vec<Player> = by.into_values().collect();
    v.sort_by_key(|p| -p.at);
    Ok(v)
}

#[cfg(test)]
mod tests {
    #[test]
    fn parses_relay_lines() {
        let u = "0123456789abcdef0123456789abcdef";
        assert_eq!(super::parse(&format!("{u} sr2 1368 Swight sword:1400 ~key sig")).unwrap().2, "Swight");
        assert!(super::parse(&format!("{u} dab")).is_none());
        assert_eq!(super::tier(1368), "HT4");
        assert_eq!(super::tier(800), "");
    }
}
