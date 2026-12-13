// The multiplayer list (instance\servers.dat, uncompressed NBT) and a Server List Ping for player counts.
use std::io::{Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::path::Path;
use std::time::Duration;

#[derive(Clone, Debug)]
pub struct Server { pub name: String, pub ip: String, pub icon: Option<Vec<u8>> }

struct Nbt<'a> { b: &'a [u8], p: usize }
impl Nbt<'_> {
    fn take(&mut self, n: usize) -> Option<&[u8]> { let s = self.b.get(self.p..self.p + n)?; self.p += n; Some(s) }
    fn u8(&mut self) -> Option<u8> { Some(self.take(1)?[0]) }
    fn i32(&mut self) -> Option<i32> { Some(i32::from_be_bytes(self.take(4)?.try_into().ok()?)) }
    fn str(&mut self) -> Option<String> { let n = u16::from_be_bytes(self.take(2)?.try_into().ok()?) as usize; Some(String::from_utf8_lossy(self.take(n)?).into_owned()) }
    /// Skips a payload of tag type t; for compounds, collects string fields into `out`.
    fn payload(&mut self, t: u8, out: &mut Vec<(String, String)>, servers: &mut Vec<Vec<(String, String)>>, in_servers: bool) -> Option<()> {
        match t {
            1 => { self.take(1)?; }
            2 => { self.take(2)?; }
            3 | 5 => { self.take(4)?; }
            4 | 6 => { self.take(8)?; }
            7 => { let n = self.i32()? as usize; self.take(n)?; }
            8 => { let _ = self.str()?; }
            9 => {
                let (et, n) = (self.u8()?, self.i32()?.max(0));
                for _ in 0..n {
                    let mut fields = Vec::new();
                    self.payload(et, &mut fields, servers, false)?;
                    if in_servers && et == 10 { servers.push(fields); }
                }
            }
            10 => loop {
                let ct = self.u8()?;
                if ct == 0 { break; }
                let name = self.str()?;
                if ct == 8 { let v = self.str()?; out.push((name, v)); } else { let is = ct == 9 && name == "servers"; self.payload(ct, out, servers, is)?; }
            },
            11 => { let n = self.i32()? as usize; self.take(n * 4)?; }
            12 => { let n = self.i32()? as usize; self.take(n * 8)?; }
            _ => return None,
        }
        Some(())
    }
}

fn b64(s: &str) -> Option<Vec<u8>> {
    let val = |c: u8| match c { b'A'..=b'Z' => Some(c - b'A'), b'a'..=b'z' => Some(c - b'a' + 26), b'0'..=b'9' => Some(c - b'0' + 52), b'+' => Some(62), b'/' => Some(63), _ => None };
    let mut out = Vec::new();
    let (mut acc, mut bits) = (0u32, 0);
    for c in s.bytes().filter(|c| !c.is_ascii_whitespace() && *c != b'=') {
        acc = (acc << 6) | val(c)? as u32;
        bits += 6;
        if bits >= 8 { bits -= 8; out.push((acc >> bits) as u8); }
    }
    Some(out)
}

pub fn list(file: &Path) -> Vec<Server> {
    let Ok(b) = std::fs::read(file) else { return vec![] };
    let mut n = Nbt { b: &b, p: 0 };
    let mut servers = Vec::new();
    let ok = (|| { if n.u8()? != 10 { return None; } n.str()?; n.payload(10, &mut Vec::new(), &mut servers, false) })();
    if ok.is_none() && servers.is_empty() { return vec![]; }
    servers.into_iter().filter_map(|f| {
        let get = |k: &str| f.iter().find(|(n, _)| n == k).map(|(_, v)| v.clone());
        let ip = get("ip")?;
        Some(Server { name: get("name").unwrap_or_else(|| ip.clone()), icon: get("icon").and_then(|i| b64(&i)), ip })
    }).collect()
}

fn varint(mut v: i32, out: &mut Vec<u8>) {
    loop {
        let b = (v & 0x7f) as u8;
        v = ((v as u32) >> 7) as i32;
        if v == 0 { out.push(b); return; }
        out.push(b | 0x80);
    }
}
fn read_varint(s: &mut impl Read) -> Option<i32> {
    let mut v = 0i32;
    for i in 0..5 {
        let mut b = [0u8];
        s.read_exact(&mut b).ok()?;
        v |= ((b[0] & 0x7f) as i32) << (7 * i);
        if b[0] & 0x80 == 0 { return Some(v); }
    }
    None
}

/// Players online via the vanilla status ping (None = offline/unreachable).
// ponytail: no SRV lookup; servers that only publish an SRV record show as offline.
pub fn ping(ip: &str) -> Option<i64> {
    let (host, port) = match ip.rsplit_once(':') { Some((h, p)) if p.parse::<u16>().is_ok() => (h.to_string(), p.parse().unwrap()), _ => (ip.to_string(), 25565u16) };
    let addr = (host.as_str(), port).to_socket_addrs().ok()?.next()?;
    let mut s = TcpStream::connect_timeout(&addr, Duration::from_secs(3)).ok()?;
    s.set_read_timeout(Some(Duration::from_secs(3))).ok()?;
    let mut hs = vec![0u8];
    varint(-1, &mut hs);
    varint(host.len() as i32, &mut hs);
    hs.extend(host.as_bytes());
    hs.extend(port.to_be_bytes());
    varint(1, &mut hs);
    let mut pkt = Vec::new();
    varint(hs.len() as i32, &mut pkt);
    pkt.extend(hs);
    pkt.extend([1, 0]);
    s.write_all(&pkt).ok()?;
    let len = read_varint(&mut s)? as usize;
    if len > 1 << 21 { return None; }
    let mut body = vec![0u8; len];
    s.read_exact(&mut body).ok()?;
    let mut c = std::io::Cursor::new(&body);
    read_varint(&mut c)?;
    let n = read_varint(&mut c)? as usize;
    let at = c.position() as usize;
    let j: serde_json::Value = serde_json::from_slice(body.get(at..at + n)?).ok()?;
    j["players"]["online"].as_i64()
}

#[cfg(test)]
mod tests {
    #[test]
    fn base64() { assert_eq!(super::b64("aGVsbG8=").unwrap(), b"hello"); }
    #[test]
    fn varint() { let mut v = Vec::new(); super::varint(300, &mut v); assert_eq!(v, [0xac, 0x02]); let mut w = Vec::new(); super::varint(-1, &mut w); assert_eq!(w.len(), 5); }
}
