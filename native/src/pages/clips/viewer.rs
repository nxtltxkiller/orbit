// The clip studio: a local web page in an Edge app window (real video playback with sound, scrubbing, trimming),
// served by this tiny HTTP server on 127.0.0.1. Every request needs the per-run key, and the Host header must be ours,
// so other sites can't reach it. It also runs the jobs: precise trims, and Share (H.264 for every player, under
// catbox's 200 MB, uploaded with a thumbnail; the link is an orbitmc.netlify.app/c/... page that plays inline in Discord).
use super::engine::{self, ffmpeg, root, clips_dir, load_cfg, cmd, unique, sanitize, probe_duration};
use super::library;
use serde_json::{Value, json};
use std::collections::HashMap;
use std::io::{BufRead, BufReader, Read, Seek, SeekFrom, Write};
use std::net::{TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::sync::Mutex;

const PAGE: &str = include_str!("viewer.html");
pub const SITE: &str = "https://orbitmc.netlify.app";

struct Server { port: u16, key: String }
static SERVER: std::sync::OnceLock<Server> = std::sync::OnceLock::new();
static JOBS: Mutex<Option<HashMap<u64, Value>>> = Mutex::new(None);
pub static PLAYER: Mutex<String> = Mutex::new(String::new());

fn server() -> &'static Server {
    SERVER.get_or_init(|| {
        let l = TcpListener::bind(("127.0.0.1", 0)).expect("bind");
        let port = l.local_addr().unwrap().port();
        let mut k = [0u8; 16];
        for (i, c) in k.chunks_mut(8).enumerate() {
            use std::hash::{BuildHasher, Hasher};
            let mut h = std::collections::hash_map::RandomState::new().build_hasher();
            h.write_usize(i); h.write_u128(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos());
            c.copy_from_slice(&h.finish().to_le_bytes());
        }
        let key: String = k.iter().map(|b| format!("{b:02x}")).collect();
        let host = format!("127.0.0.1:{port}");
        let key2 = key.clone();
        std::thread::Builder::new().name("orbit-clip-web".into()).spawn(move || {
            for s in l.incoming().flatten() {
                let (h, k) = (host.clone(), key2.clone());
                std::thread::spawn(move || { let _ = handle(s, &h, &k); });
            }
        }).ok();
        // where web Orbit (and `--open`) find a running studio
        let _ = std::fs::create_dir_all(root());
        let _ = std::fs::write(root().join("studio.json"), json!({ "port": port, "key": key, "pid": std::process::id() }).to_string());
        Server { port, key }
    })
}

/// The studio's address for one clip (starts the server).
pub fn url(id: &str) -> String { let s = server(); format!("http://127.0.0.1:{}/?k={}&id={}", s.port, s.key, id) }

/// Opens the studio in its own Edge app window.
pub fn open(id: &str) { open_url(&url(id)); }

/// The address of a studio some Orbit process already serves (studio.json + it answers), if any.
pub fn running_url() -> Option<String> {
    let v: Value = serde_json::from_slice(&std::fs::read(root().join("studio.json")).ok()?).ok()?;
    let (port, key, pid) = (v["port"].as_u64()? as u16, v["key"].as_str()?.to_string(), v["pid"].as_u64()? as u32);
    if !engine::alive(pid) { return None; }
    std::net::TcpStream::connect_timeout(&std::net::SocketAddr::from(([127, 0, 0, 1], port)), std::time::Duration::from_millis(500)).ok()?;
    Some(format!("http://127.0.0.1:{port}/?k={key}&id="))
}

pub fn open_url(u: &str) {
    let u = u.to_string();
    let edge = ["ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA"].iter().filter_map(|v| std::env::var(v).ok())
        .map(|d| Path::new(&d).join("Microsoft\\Edge\\Application\\msedge.exe")).find(|p| p.exists());
    let prof = root().join("studio-edge");
    match edge {
        Some(e) => { let _ = std::process::Command::new(e).arg(format!("--app={u}")).arg(format!("--user-data-dir={}", prof.display()))
            .args(["--window-size=1360,900", "--no-first-run", "--no-default-browser-check", "--autoplay-policy=no-user-gesture-required"]).spawn(); }
        None => { let _ = std::process::Command::new("explorer").arg(u).spawn(); }
    }
}

fn query(path: &str) -> HashMap<String, String> {
    path.split_once('?').map(|(_, q)| q.split('&').filter_map(|kv| kv.split_once('=')).map(|(k, v)| (k.to_string(), decode(v))).collect()).unwrap_or_default()
}
fn decode(s: &str) -> String {
    let b = s.as_bytes();
    let mut out = Vec::new();
    let mut i = 0;
    while i < b.len() {
        if b[i] == b'%' && i + 2 < b.len() {
            if let Ok(v) = u8::from_str_radix(std::str::from_utf8(&b[i + 1..i + 3]).unwrap_or(""), 16) { out.push(v); i += 3; continue; }
        }
        out.push(if b[i] == b'+' { b' ' } else { b[i] });
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}
pub fn encode(s: &str) -> String { s.bytes().map(|c| if c.is_ascii_alphanumeric() || b"-_.~".contains(&c) { (c as char).to_string() } else { format!("%{c:02X}") }).collect() }

fn respond(s: &mut TcpStream, code: &str, ctype: &str, body: &[u8]) -> std::io::Result<()> {
    write!(s, "HTTP/1.1 {code}\r\nContent-Type: {ctype}\r\nContent-Length: {}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n", body.len())?;
    s.write_all(body)
}
fn json_out(s: &mut TcpStream, v: &Value) -> std::io::Result<()> { respond(s, "200 OK", "application/json", v.to_string().as_bytes()) }

fn handle(mut s: TcpStream, host: &str, key: &str) -> std::io::Result<()> {
    let mut r = BufReader::new(s.try_clone()?);
    let mut line = String::new();
    r.read_line(&mut line)?;
    let mut parts = line.split_whitespace();
    let (method, path) = (parts.next().unwrap_or("").to_string(), parts.next().unwrap_or("/").to_string());
    let mut headers = HashMap::new();
    loop {
        let mut h = String::new();
        if r.read_line(&mut h)? == 0 || h.trim().is_empty() { break; }
        if let Some((k, v)) = h.split_once(':') { headers.insert(k.trim().to_lowercase(), v.trim().to_string()); }
    }
    let q = query(&path);
    if headers.get("host").map(|h| h.as_str()) != Some(host) || q.get("k").map(|k| k.as_str()) != Some(key) {
        return respond(&mut s, "403 Forbidden", "text/plain", b"no");
    }
    let mut body = Vec::new();
    if let Some(n) = headers.get("content-length").and_then(|n| n.parse::<usize>().ok()) { body.resize(n.min(1 << 20), 0); r.read_exact(&mut body)?; }
    let body: Value = serde_json::from_slice(&body).unwrap_or(json!({}));
    let cfg = load_cfg();
    let (lib_root, dir) = (root(), clips_dir(&cfg));
    let route = path.split('?').next().unwrap_or("/");
    let clip = |id: &str| library::get(&lib_root, &dir, id);
    match (method.as_str(), route) {
        ("GET", "/") => respond(&mut s, "200 OK", "text/html; charset=utf-8", PAGE.as_bytes()),
        ("GET", "/video") => match clip(q.get("id").map(|s| s.as_str()).unwrap_or("")) {
            Some(c) => send_file(&mut s, Path::new(c["file"].as_str().unwrap_or("")), headers.get("range")),
            None => respond(&mut s, "404 Not Found", "text/plain", b"gone"),
        },
        ("GET", "/thumb") => {
            let t = clip(q.get("id").map(|s| s.as_str()).unwrap_or("")).and_then(|c| c["thumb"].as_str().map(PathBuf::from));
            match t.and_then(|p| std::fs::read(p).ok()) { Some(b) => respond(&mut s, "200 OK", "image/jpeg", &b), None => respond(&mut s, "404 Not Found", "text/plain", b"") }
        }
        ("GET", "/strip") => match clip(q.get("id").map(|s| s.as_str()).unwrap_or("")).and_then(|c| strip(&c)) {
            Some(b) => respond(&mut s, "200 OK", "image/jpeg", &b), None => respond(&mut s, "404 Not Found", "text/plain", b""),
        },
        ("GET", "/api/clips") => json_out(&mut s, &json!({ "clips": library::load(&lib_root, &dir), "player": PLAYER.lock().unwrap().clone() })),
        ("GET", "/api/job") => {
            let j = q.get("j").and_then(|j| j.parse::<u64>().ok()).unwrap_or(0);
            let v = JOBS.lock().unwrap().as_ref().and_then(|m| m.get(&j).cloned()).unwrap_or(json!({ "state": "gone" }));
            json_out(&mut s, &v)
        }
        ("POST", "/api/trim") | ("POST", "/api/share") => {
            let Some(c) = clip(body["id"].as_str().unwrap_or("")) else { return json_out(&mut s, &json!({ "error": "clip not found" })) };
            let share = route == "/api/share";
            let j = start_job(move |j| if share { share_job(j, &c, &body) } else { trim_job(j, &c, &body) });
            json_out(&mut s, &json!({ "job": j }))
        }
        ("POST", "/api/rename") => {
            let t = sanitize(body["title"].as_str().unwrap_or(""));
            let r = if t.is_empty() { None } else { rename(body["id"].as_str().unwrap_or(""), &t) };
            engine::engine().status.lock().unwrap().version += 1;
            json_out(&mut s, &json!({ "clip": r }))
        }
        ("POST", "/api/fav") => {
            let r = library::patch(&lib_root, &dir, body["id"].as_str().unwrap_or(""), |c| { let f = c["fav"].as_bool().unwrap_or(false); c["fav"] = json!(!f); });
            engine::engine().status.lock().unwrap().version += 1;
            json_out(&mut s, &json!({ "clip": r }))
        }
        ("POST", "/api/delete") => {
            let r = library::remove(&lib_root, &dir, body["id"].as_str().unwrap_or(""));
            engine::engine().status.lock().unwrap().version += 1;
            json_out(&mut s, &json!({ "ok": r.is_ok(), "error": r.err() }))
        }
        ("GET", "/api/status") => {
            let st = engine::status();
            json_out(&mut s, &json!({ "state": st.state, "detail": st.detail, "buffered": st.buffered, "saving": st.saving, "version": st.version,
                "last": st.last.as_ref().filter(|l| l.1.elapsed().as_secs() < 15).map(|l| json!({ "msg": l.0, "ok": l.2 })) }))
        }
        ("GET", "/api/settings") => json_out(&mut s, &cfg),
        ("POST", "/api/settings") => {
            let mut c = cfg.clone();
            const ALLOWED: [&str; 10] = ["enabled", "key", "seconds", "fps", "height", "mbps", "gameAudio", "otherAudio", "mic", "autoWin"];
            if let Some(o) = body.as_object() { for (k, v) in o { if ALLOWED.contains(&k.as_str()) && (v.is_boolean() || v.is_number()) { c[k] = v.clone(); } } }
            engine::save_cfg(&c);
            if ["enabled", "fps", "height", "mbps", "gameAudio", "otherAudio", "mic"].iter().any(|k| c[*k] != cfg[*k]) { engine::reload(); }
            json_out(&mut s, &c)
        }
        // the in-game Clips screen (agent ClipsScreen.java): tab-separated lines, no JSON parser needed there
        ("GET", "/api/game") => {
            let st = engine::status();
            let f = |v: &str| v.replace(['\t', '\n', '\r'], " ");
            let last = st.last.as_ref().filter(|l| l.1.elapsed().as_secs() < 8).map(|l| l.0.clone()).unwrap_or_default();
            let mut out = format!("status\t{}\t{:.1}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\n", st.state, st.buffered, f(&st.detail), cfg["seconds"].as_i64().unwrap_or(60),
                cfg["key"].as_i64().unwrap_or(61), cfg["autoWin"].as_bool().unwrap_or(true), cfg["enabled"].as_bool().unwrap_or(true), f(&last), st.version);
            for c in library::load(&lib_root, &dir).iter().take(60) {
                out += &format!("clip\t{}\t{}\t{:.1}\t{}\t{}\t{}\t{}\t{}\n", c["id"].as_str().unwrap_or(""), f(c["title"].as_str().unwrap_or("")), c["dur"].as_f64().unwrap_or(0.0),
                    c["created"].as_i64().unwrap_or(0), f(c["tag"].as_str().unwrap_or("")), c["fav"].as_bool().unwrap_or(false), f(c["share"]["url"].as_str().unwrap_or("")), f(c["thumb"].as_str().unwrap_or("")));
            }
            respond(&mut s, "200 OK", "text/plain; charset=utf-8", out.as_bytes())
        }
        ("POST", "/api/open") => { open(body["id"].as_str().unwrap_or("")); json_out(&mut s, &json!({ "ok": true })) }
        ("POST", "/api/clipnow") => { engine::clip_now(); json_out(&mut s, &json!({ "ok": true })) }
        ("POST", "/api/folder") => { let _ = std::fs::create_dir_all(&dir); let _ = std::process::Command::new("explorer").arg(&dir).spawn(); json_out(&mut s, &json!({ "ok": true })) }
        ("POST", "/api/reveal") => {
            if let Some(c) = clip(body["id"].as_str().unwrap_or("")) { reveal(c["file"].as_str().unwrap_or("")); }
            json_out(&mut s, &json!({ "ok": true }))
        }
        _ => respond(&mut s, "404 Not Found", "text/plain", b"?"),
    }
}

pub fn reveal(file: &str) { let _ = std::process::Command::new("explorer").arg(format!("/select,{file}")).spawn(); }

pub fn rename(id: &str, title: &str) -> Option<Value> {
    let (r, d) = (root(), clips_dir(&load_cfg()));
    let c = library::get(&r, &d, id)?;
    let old = PathBuf::from(c["file"].as_str()?);
    let new = unique(old.with_file_name(format!("{}.{}", title, old.extension()?.to_string_lossy())));
    std::fs::rename(&old, &new).ok()?;
    let mut nc = c.clone();
    nc["file"] = json!(new.to_string_lossy());
    nc["title"] = json!(title);
    library::put(&r, &d, nc.clone());
    Some(nc)
}

fn send_file(s: &mut TcpStream, p: &Path, range: Option<&String>) -> std::io::Result<()> {
    let Ok(mut f) = std::fs::File::open(p) else { return respond(s, "404 Not Found", "text/plain", b"") };
    let len = f.metadata()?.len();
    let ctype = if p.extension().is_some_and(|e| e == "ts") { "video/mp2t" } else { "video/mp4" };
    let (start, end) = range.and_then(|r| r.strip_prefix("bytes=")).and_then(|r| r.split_once('-'))
        .map(|(a, b)| { let a = a.parse::<u64>().unwrap_or(0); let b = b.parse::<u64>().unwrap_or(u64::MAX).min(len.saturating_sub(1)); (a.min(len), b) })
        .unwrap_or((0, len.saturating_sub(1)));
    let n = if len == 0 { 0 } else { (end + 1).saturating_sub(start) };
    if range.is_some() {
        write!(s, "HTTP/1.1 206 Partial Content\r\nContent-Type: {ctype}\r\nAccept-Ranges: bytes\r\nContent-Range: bytes {start}-{end}/{len}\r\nContent-Length: {n}\r\nConnection: close\r\n\r\n")?;
    } else {
        write!(s, "HTTP/1.1 200 OK\r\nContent-Type: {ctype}\r\nAccept-Ranges: bytes\r\nContent-Length: {len}\r\nConnection: close\r\n\r\n")?;
    }
    f.seek(SeekFrom::Start(start))?;
    std::io::copy(&mut f.take(n), s)?;
    Ok(())
}

/// 24 frames across the clip as one strip image (the timeline background), cached next to the thumbnail.
fn strip(c: &Value) -> Option<Vec<u8>> {
    let out = root().join("thumbs").join(format!("{}-strip.jpg", c["id"].as_str()?));
    if let Ok(b) = std::fs::read(&out) { return Some(b); }
    let file = c["file"].as_str()?;
    let dur = c["dur"].as_f64().filter(|d| *d > 0.0).unwrap_or_else(|| probe_duration(Path::new(file))).max(1.0);
    let a: Vec<String> = vec!["-v".into(), "error".into(), "-y".into(), "-hwaccel".into(), "d3d11va".into(), "-i".into(), file.into(),
        "-vf".into(), format!("fps={:.4},scale=160:-2,tile=24x1", 24.0 / dur), "-frames:v".into(), "1".into(), "-q:v".into(), "5".into(), out.to_string_lossy().into()];
    engine::run(&ffmpeg()?, &a, None).ok()?;
    std::fs::read(&out).ok()
}

// ---------------------------------------------------------------------------------------------- jobs
fn start_job(f: impl FnOnce(u64) -> Result<Value, String> + Send + 'static) -> u64 {
    static N: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
    let j = N.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    set_job(j, json!({ "state": "run", "progress": 0.0, "msg": "Starting" }));
    std::thread::spawn(move || {
        match f(j) {
            Ok(mut v) => { v["state"] = json!("done"); v["progress"] = json!(1.0); set_job(j, v); }
            Err(e) => set_job(j, json!({ "state": "error", "msg": e })),
        }
        engine::engine().status.lock().unwrap().version += 1;
    });
    j
}
fn set_job(j: u64, v: Value) { JOBS.lock().unwrap().get_or_insert_with(HashMap::new).insert(j, v); }
fn progress(j: u64, p: f64, msg: &str) { set_job(j, json!({ "state": "run", "progress": p, "msg": msg })); }

/// ffmpeg with -progress: reports 0..1 of `dur` seconds as it goes.
fn encode_with_progress(args: Vec<String>, dur: f64, j: u64, msg: &str, scale: (f64, f64)) -> Result<(), String> {
    let ff = ffmpeg().ok_or("ffmpeg is missing")?;
    let mut a = vec!["-hide_banner".to_string(), "-loglevel".into(), "error".into(), "-y".into(), "-progress".into(), "pipe:1".into(), "-nostats".into()];
    a.extend(args);
    let mut child = cmd(&ff).args(&a).stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::piped()).spawn().map_err(|e| e.to_string())?;
    let mut err = child.stderr.take().unwrap();
    let et = std::thread::spawn(move || { let mut s = String::new(); let _ = err.read_to_string(&mut s); s });
    for line in BufReader::new(child.stdout.take().unwrap()).lines().map_while(Result::ok) {
        if let Some(us) = line.strip_prefix("out_time_us=").and_then(|v| v.parse::<f64>().ok()) {
            progress(j, scale.0 + scale.1 * (us / 1e6 / dur.max(0.1)).clamp(0.0, 1.0), msg);
        }
    }
    let ok = child.wait().map(|s| s.success()).unwrap_or(false);
    let e = et.join().unwrap_or_default();
    if ok { Ok(()) } else { Err(e.lines().filter(|l| !l.trim().is_empty()).last().unwrap_or("ffmpeg failed").to_string()) }
}

fn range(c: &Value, body: &Value) -> (f64, f64) {
    let dur = c["dur"].as_f64().filter(|d| *d > 0.0).unwrap_or_else(|| probe_duration(Path::new(c["file"].as_str().unwrap_or(""))));
    let a = body["start"].as_f64().unwrap_or(0.0).clamp(0.0, dur);
    let b = body["end"].as_f64().unwrap_or(dur).clamp(a, dur);
    (a, if b - a < 0.5 { dur } else { b })
}

/// A new clip from start..end, frame-exact (video re-encoded on the GPU at high quality, all audio tracks kept).
fn trim_job(j: u64, c: &Value, body: &Value) -> Result<Value, String> {
    let (a, b) = range(c, body);
    let src = PathBuf::from(c["file"].as_str().unwrap_or(""));
    let title = sanitize(body["title"].as_str().filter(|t| !t.trim().is_empty()).unwrap_or(&format!("{} (cut)", c["title"].as_str().unwrap_or("Clip"))));
    let out = unique(src.with_file_name(format!("{title}.mp4")));
    let tmp = src.with_file_name(format!(".{}.cut.mp4", c["id"].as_str().unwrap_or("x")));
    let mut last = String::new();
    for enc in [vec!["-c:v", "hevc_amf", "-usage", "transcoding", "-quality", "quality", "-rc", "cqp", "-qp_i", "18", "-qp_p", "20"],
                vec!["-c:v", "hevc_nvenc", "-preset", "p6", "-cq", "19"], vec!["-c:v", "libx264", "-preset", "fast", "-crf", "17"]] {
        let mut args: Vec<String> = vec!["-ss".into(), format!("{a:.3}"), "-i".into(), src.to_string_lossy().into(), "-t".into(), format!("{:.3}", b - a),
            "-map".into(), "0:v:0".into(), "-map".into(), "0:a?".into(), "-c:a".into(), "aac".into(), "-b:a".into(), "192k".into(), "-map_metadata".into(), "0".into()];
        args.extend(enc.iter().map(|s| s.to_string()));
        if enc[1].starts_with("hevc") { args.extend(["-tag:v".into(), "hvc1".into()]); }
        args.extend(["-colorspace".into(), "bt709".into(), "-color_primaries".into(), "bt709".into(), "-color_trc".into(), "bt709".into(), "-movflags".into(), "+faststart".into(), tmp.to_string_lossy().into()]);
        match encode_with_progress(args, b - a, j, "Cutting", (0.0, 0.95)) { Ok(()) => { last.clear(); break; } Err(e) => last = e }
    }
    if !last.is_empty() { let _ = std::fs::remove_file(&tmp); return Err(last); }
    std::fs::rename(&tmp, &out).map_err(|e| e.to_string())?;
    let s = out.to_string_lossy().to_string();
    let id = library::id_for(&s);
    let dur = probe_duration(&out);
    let th = engine::thumb(&out, &id, dur);
    let mut nc = c.clone();
    for (k, v) in [("id", json!(id)), ("file", json!(s)), ("title", json!(title)), ("dur", json!(dur)), ("created", json!(now_ms())),
        ("size", json!(std::fs::metadata(&out).map(|m| m.len()).unwrap_or(0))), ("thumb", json!(th.map(|p| p.to_string_lossy().to_string()))), ("share", Value::Null)] { nc[k] = v; }
    library::put(&root(), &clips_dir(&load_cfg()), nc.clone());
    Ok(json!({ "clip": nc }))
}
fn now_ms() -> i64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0) }

/// H.264 + AAC (plays everywhere, Discord inline), max 1080p, sized under catbox's 200 MB, then uploaded.
fn share_job(j: u64, c: &Value, body: &Value) -> Result<Value, String> {
    let (a, b) = range(c, body);
    let len = b - a;
    let src = PathBuf::from(c["file"].as_str().unwrap_or(""));
    let work = root().join("share");
    let _ = std::fs::create_dir_all(&work);
    let out = work.join(format!("{}.mp4", c["id"].as_str().unwrap_or("x")));
    // 190 MB budget, minus audio, capped at 16 Mbps (more doesn't show after Discord's player scales it)
    let kbps = ((190.0 * 8.0 * 1000.0 / len.max(1.0)) - 192.0).clamp(1500.0, 16000.0) as u64;
    let mut last = String::new();
    for enc in [vec!["-c:v", "h264_amf", "-usage", "transcoding", "-quality", "quality", "-rc", "vbr_peak"], vec!["-c:v", "h264_nvenc", "-preset", "p5", "-rc", "vbr"],
                vec!["-c:v", "libx264", "-preset", "veryfast"]] {
        let mut args: Vec<String> = vec!["-ss".into(), format!("{a:.3}"), "-i".into(), src.to_string_lossy().into(), "-t".into(), format!("{len:.3}"),
            "-map".into(), "0:v:0".into(), "-map".into(), "0:a:0?".into(), "-vf".into(), "scale=-2:'min(1080,ih)',format=yuv420p".into()];
        args.extend(enc.iter().map(|s| s.to_string()));
        args.extend(["-b:v".into(), format!("{kbps}k"), "-maxrate".into(), format!("{}k", kbps * 5 / 4), "-bufsize".into(), format!("{}k", kbps * 2),
            "-pix_fmt".into(), "yuv420p".into(), "-color_range".into(), "tv".into(), "-colorspace".into(), "bt709".into(), "-color_primaries".into(), "bt709".into(), "-color_trc".into(), "bt709".into(),
            "-c:a".into(), "aac".into(), "-b:a".into(), "192k".into(), "-ac".into(), "2".into(), "-movflags".into(), "+faststart".into(), out.to_string_lossy().into()]);
        match encode_with_progress(args, len, j, "Preparing video", (0.0, 0.45)) { Ok(()) => { last.clear(); break; } Err(e) => last = e }
    }
    if !last.is_empty() { return Err(format!("couldn't convert: {last}")); }
    if std::fs::metadata(&out).map(|m| m.len()).unwrap_or(0) > 199 * 1_000_000 { return Err("still over 200 MB: trim it shorter".into()); }
    let thumb = work.join(format!("{}.jpg", c["id"].as_str().unwrap_or("x")));
    let ta: Vec<String> = vec!["-v".into(), "error".into(), "-y".into(), "-ss".into(), format!("{:.2}", len * 0.5), "-i".into(), out.to_string_lossy().into(),
        "-frames:v".into(), "1".into(), "-vf".into(), "scale=1280:-2".into(), "-q:v".into(), "3".into(), thumb.to_string_lossy().into()];
    let _ = engine::run(&ffmpeg().ok_or("ffmpeg is missing")?, &ta, None);
    let v = upload(&out, "video/mp4", j, (0.45, 0.5))?;
    let t = if thumb.exists() { upload(&thumb, "image/jpeg", j, (0.95, 0.04)).ok() } else { None };
    let _ = std::fs::remove_file(&out); let _ = std::fs::remove_file(&thumb);
    let vid = catbox_id(&v).ok_or_else(|| format!("unexpected upload answer: {v}"))?;
    let title = body["title"].as_str().filter(|t| !t.trim().is_empty()).or(c["title"].as_str()).unwrap_or("Orbit clip").to_string();
    let who = PLAYER.lock().unwrap().clone();
    let mut link = format!("{SITE}/c/{vid}");
    if let Some(t) = t.as_deref().and_then(catbox_id) { link += &format!("/{t}"); }
    link += &format!("?t={}&g=Minecraft&d={:.0}", encode(&title), len);
    if !who.is_empty() { link += &format!("&by={}", encode(&who)); }
    let nc = library::patch(&root(), &clips_dir(&load_cfg()), c["id"].as_str().unwrap_or(""), |x| x["share"] = json!({ "url": link, "file": v, "at": now_ms() }));
    Ok(json!({ "url": link, "file": v, "clip": nc }))
}

fn catbox_id(url: &str) -> Option<String> {
    let name = url.trim().rsplit('/').next()?;
    let id = name.split('.').next()?;
    (id.len() == 6 && id.bytes().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit()) && url.contains("files.catbox.moe")).then(|| id.to_string())
}

struct Counting<R> { r: R, n: u64, total: u64, j: u64, at: std::time::Instant, scale: (f64, f64) }
impl<R: Read> Read for Counting<R> {
    fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
        let k = self.r.read(b)?;
        self.n += k as u64;
        if self.at.elapsed().as_millis() > 200 { self.at = std::time::Instant::now(); progress(self.j, self.scale.0 + self.scale.1 * self.n as f64 / self.total.max(1) as f64, "Uploading"); }
        Ok(k)
    }
}

/// catbox.moe anonymous upload (permanent, max 200 MB). Returns the file URL.
fn upload(file: &Path, ctype: &str, j: u64, scale: (f64, f64)) -> Result<String, String> {
    let boundary = format!("----orbit{}", now_ms());
    let name = file.file_name().unwrap().to_string_lossy();
    let head = format!("--{boundary}\r\nContent-Disposition: form-data; name=\"reqtype\"\r\n\r\nfileupload\r\n--{boundary}\r\nContent-Disposition: form-data; name=\"fileToUpload\"; filename=\"{name}\"\r\nContent-Type: {ctype}\r\n\r\n");
    let tail = format!("\r\n--{boundary}--\r\n");
    let size = std::fs::metadata(file).map_err(|e| e.to_string())?.len();
    let total = head.len() as u64 + size + tail.len() as u64;
    let f = std::fs::File::open(file).map_err(|e| e.to_string())?;
    let body = Counting { r: head.as_bytes().chain(f).chain(tail.as_bytes()), n: 0, total, j, at: std::time::Instant::now(), scale };
    let tls = native_tls::TlsConnector::new().map_err(|e| e.to_string())?;
    let agent = ureq::AgentBuilder::new().tls_connector(std::sync::Arc::new(tls)).timeout_connect(std::time::Duration::from_secs(15)).timeout_read(std::time::Duration::from_secs(300)).build();
    let res = agent.post("https://catbox.moe/user/api.php")
        .set("Content-Type", &format!("multipart/form-data; boundary={boundary}"))
        .set("Content-Length", &total.to_string())
        .set("User-Agent", "Orbit-Clips/1.0")
        .send(body);
    match res {
        Ok(r) => { let t = r.into_string().map_err(|e| e.to_string())?; if t.starts_with("https://") { Ok(t.trim().to_string()) } else { Err(format!("catbox: {}", t.trim())) } }
        Err(ureq::Error::Status(code, r)) => Err(format!("catbox answered {code}: {}", r.into_string().unwrap_or_default().trim())),
        Err(e) => Err(format!("upload failed: {e}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn ids_and_encoding() {
        assert_eq!(catbox_id("https://files.catbox.moe/ab12cd.mp4").as_deref(), Some("ab12cd"));
        assert_eq!(catbox_id("https://evil.com/ab12cd.mp4"), None);
        assert_eq!(catbox_id("https://files.catbox.moe/AB12cd.mp4"), None);
        assert_eq!(encode("a b&c"), "a%20b%26c");
        assert_eq!(decode("a%20b+c%26"), "a b c&");
        assert_eq!(query("/x?k=1&id=ab")["id"], "ab");
    }
}
