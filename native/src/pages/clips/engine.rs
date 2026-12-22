// The replay buffer. While Minecraft's window exists, ffmpeg captures that window only (Windows Graphics Capture:
// works in fullscreen, behind other windows, and never shows your desktop, Discord pop-ups or the Orbit window),
// encodes it on the GPU and writes 1-second MPEG-TS segments into ~/.orbit/clips/buf/run-<ms>/. We keep the newest
// `buffer` seconds and delete older ones. A clip = the newest segments stream-copied into one MP4 (no re-encode).
//
// Why Clutch lost clips, and what this does instead:
//  - Clutch threw the clip away when the buffer wasn't in state "recording" (ffmpeg restarting after a capture
//    hiccup, a fullscreen switch, sleep), and its restart wiped the whole buffer first. Here segments outlive runs:
//    a restart starts a new run folder, and a clip takes from every run still on disk.
//  - A clip whose remux failed, or whose library/thumbnail step threw, was reported as lost. Here the video is written
//    under a temp name, checked with ffprobe and renamed; if the full remux fails it retries plain, then falls back to
//    the raw segments as a .ts. Thumbnails and the library are best effort and never undo a saved clip.
//  - The clip key went through a global keyboard hook. Here the key is read by Orbit's in-game agent (it can't miss
//    a press the game saw) and sent over 127.0.0.1 UDP, which also gives the game a "Clipped" note back.
use super::audio::{self, Source};
use super::library;
use serde_json::{Value, json};
use std::collections::HashMap;
use std::ffi::c_void;
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::mpsc::{Receiver, Sender, channel};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

pub const PORT: u16 = 47719;
const NO_WINDOW: u32 = 0x0800_0000;
const BELOW_NORMAL: u32 = 0x0000_4000;
/// How late a captured sample reaches the mixer after it was played (WASAPI period + our 10 ms pacing).
const AUDIO_LAG_US: i64 = 15_000;

pub fn root() -> PathBuf { PathBuf::from(std::env::var("USERPROFILE").unwrap_or_else(|_| ".".into())).join(".orbit").join("clips") }

// ---------------------------------------------------------------------------------------------- settings
pub fn defaults() -> Value {
    let videos = PathBuf::from(std::env::var("USERPROFILE").unwrap_or_else(|_| ".".into())).join("Videos").join("Orbit Clips");
    json!({ "enabled": true, "key": 61, "seconds": 60, "buffer": 120, "fps": 60, "height": 1080, "mbps": 30,
        "gameAudio": true, "otherAudio": true, "mic": false, "micGain": 1.0, "otherGain": 0.8,
        "autoWin": true, "autoSeconds": 20, "dir": videos.to_string_lossy(), "audioOffsetMs": 0 })
}
pub fn load_cfg() -> Value {
    let mut v: Value = std::fs::read(root().join("settings.json")).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(json!({}));
    for (k, d) in defaults().as_object().unwrap() { if v.get(k).is_none() { v[k] = d.clone(); } }
    v
}
pub fn save_cfg(v: &Value) {
    let _ = std::fs::create_dir_all(root());
    let tmp = root().join("settings.json.tmp");
    if std::fs::write(&tmp, serde_json::to_vec_pretty(v).unwrap()).is_ok() { let _ = std::fs::rename(&tmp, root().join("settings.json")); }
}
pub fn clips_dir(cfg: &Value) -> PathBuf { PathBuf::from(cfg["dir"].as_str().unwrap_or("")) }

// ---------------------------------------------------------------------------------------------- tools
pub fn ffmpeg() -> Option<PathBuf> {
    let mut c = Vec::new();
    if let Ok(exe) = std::env::current_exe() { if let Some(d) = exe.parent() { c.push(d.join("ffmpeg").join("ffmpeg.exe")); c.push(d.join("ffmpeg.exe")); } }
    c.push(root().join("ffmpeg").join("ffmpeg.exe"));
    c.into_iter().find(|p| p.exists())
}

/// Orbit's pinned FFmpeg 9.0.1 build (gfxcapture + AMF/NVENC/QSV), gzipped on the orbit-releases repo. Checked against
/// this SHA-256 after unpacking, so a swapped download never runs.
const FFMPEG_URL: &str = "https://github.com/nxtltxkiller/orbit-releases/releases/download/ffmpeg-9.0.1/ffmpeg.exe.gz";
pub const FFMPEG_SHA256: &str = "72a489eccd008c2ec2c0a5856c5c75bc3d8bbfa90166c4566865c246445e6aa3";
pub static FETCH: Mutex<Option<String>> = Mutex::new(None); // progress / error text while it downloads

/// Downloads the recorder once (friends' installs don't ship the 100 MB exe). Blocks; call from a worker thread.
pub fn fetch_ffmpeg() -> Result<PathBuf, String> {
    use sha2::Digest;
    use std::io::{Read, Write};
    let dir = root().join("ffmpeg");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let (part, dst) = (dir.join("ffmpeg.exe.part"), dir.join("ffmpeg.exe"));
    *FETCH.lock().unwrap() = Some("Downloading the recorder (FFmpeg, once)".into());
    let agent = ureq::AgentBuilder::new().tls_connector(Arc::new(native_tls::TlsConnector::new().map_err(|e| e.to_string())?))
        .timeout_connect(Duration::from_secs(20)).timeout_read(Duration::from_secs(60)).build();
    let res = agent.get(FFMPEG_URL).call().map_err(|e| format!("download failed: {e}"))?;
    let total: f64 = res.header("Content-Length").and_then(|v| v.parse().ok()).unwrap_or(45e6);
    struct Count<R> { r: R, n: f64, total: f64 }
    impl<R: Read> Read for Count<R> {
        fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
            let k = self.r.read(b)?; self.n += k as f64;
            *FETCH.lock().unwrap() = Some(format!("Downloading the recorder (FFmpeg, once): {:.0}%", 100.0 * self.n / self.total));
            Ok(k)
        }
    }
    let mut gz = flate2::read::GzDecoder::new(Count { r: res.into_reader(), n: 0.0, total });
    let mut f = std::fs::File::create(&part).map_err(|e| e.to_string())?;
    let mut h = sha2::Sha256::new();
    let mut buf = vec![0u8; 1 << 16];
    loop {
        let k = gz.read(&mut buf).map_err(|e| format!("download broke off: {e}"))?;
        if k == 0 { break; }
        h.update(&buf[..k]);
        f.write_all(&buf[..k]).map_err(|e| e.to_string())?;
    }
    drop(f);
    let got: String = h.finalize().iter().map(|b| format!("{b:02x}")).collect();
    if got != FFMPEG_SHA256 { let _ = std::fs::remove_file(&part); return Err("the recorder download didn't match its checksum".into()); }
    std::fs::rename(&part, &dst).map_err(|e| e.to_string())?;
    *FETCH.lock().unwrap() = None;
    Ok(dst)
}
pub fn cmd(exe: &Path) -> Command { let mut c = Command::new(exe); c.creation_flags(NO_WINDOW | BELOW_NORMAL); c }
/// Runs ffmpeg/ffprobe to the end; Err = its last stderr lines.
pub fn run(exe: &Path, args: &[String], cwd: Option<&Path>) -> Result<String, String> {
    let mut c = cmd(exe);
    c.args(args).stdin(Stdio::null());
    if let Some(d) = cwd { c.current_dir(d); }
    let out = c.output().map_err(|e| e.to_string())?;
    if out.status.success() { return Ok(String::from_utf8_lossy(&out.stdout).into_owned()); }
    let err = String::from_utf8_lossy(&out.stderr);
    Err(err.lines().rev().take(3).collect::<Vec<_>>().into_iter().rev().collect::<Vec<_>>().join(" | "))
}
/// Length in seconds from ffmpeg's own header read ("Duration: 00:01:00.02"); 0 when it can't be read.
pub fn probe_duration(path: &Path) -> f64 {
    let Some(p) = ffmpeg() else { return 0.0 };
    let Ok(out) = cmd(&p).args(["-hide_banner", "-i"]).arg(path).stdin(Stdio::null()).output() else { return 0.0 };
    let e = String::from_utf8_lossy(&out.stderr);
    let Some(d) = e.split("Duration: ").nth(1).and_then(|s| s.split(',').next()) else { return 0.0 };
    let p: Vec<f64> = d.trim().split(':').filter_map(|x| x.parse().ok()).collect();
    if p.len() == 3 { p[0] * 3600.0 + p[1] * 60.0 + p[2] } else { 0.0 }
}
fn now_ms() -> i64 { SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0) }

/// Test hook: ORBIT_CLIP_WINDOW=<title text> records any window with that in its title (sync tests, no game needed).
fn test_window() -> Option<String> { std::env::var("ORBIT_CLIP_WINDOW").ok().filter(|s| !s.is_empty()) }

// ---------------------------------------------------------------------------------------------- Windows bits
#[repr(C)] #[derive(Default)] struct RectI { l: i32, t: i32, r: i32, b: i32 }
#[link(name = "user32", kind = "raw-dylib")]
unsafe extern "system" {
    fn EnumWindows(cb: unsafe extern "system" fn(*mut c_void, isize) -> i32, l: isize) -> i32;
    fn GetWindowThreadProcessId(h: *mut c_void, pid: *mut u32) -> u32;
    fn IsWindowVisible(h: *mut c_void) -> i32;
    fn GetClassNameW(h: *mut c_void, s: *mut u16, n: i32) -> i32;
    fn GetWindowTextW(h: *mut c_void, s: *mut u16, n: i32) -> i32;
    fn GetClientRect(h: *mut c_void, r: *mut RectI) -> i32;
    fn IsWindow(h: *mut c_void) -> i32;
    fn ClientToScreen(h: *mut c_void, p: *mut [i32; 2]) -> i32;
    fn SetProcessDpiAwarenessContext(ctx: isize) -> i32;
}
#[link(name = "dwmapi", kind = "raw-dylib")]
unsafe extern "system" { fn DwmGetWindowAttribute(h: *mut c_void, attr: u32, out: *mut c_void, size: u32) -> i32; }
#[link(name = "kernel32", kind = "raw-dylib")]
unsafe extern "system" {
    fn CreateJobObjectW(a: *const c_void, n: *const u16) -> *mut c_void;
    fn SetInformationJobObject(j: *mut c_void, class: i32, info: *const c_void, len: u32) -> i32;
    fn AssignProcessToJobObject(j: *mut c_void, p: *mut c_void) -> i32;
    fn CreateMutexW(a: *const c_void, own: i32, name: *const u16) -> *mut c_void;
    fn WaitForSingleObject(h: *mut c_void, ms: u32) -> u32;
    fn OpenProcess(access: u32, inherit: i32, pid: u32) -> *mut c_void;
    fn CloseHandle(h: *mut c_void) -> i32;
}

/// Is process `pid` still running? (SYNCHRONIZE handle, not signalled yet)
pub fn alive(pid: u32) -> bool {
    let h = unsafe { OpenProcess(0x0010_0000, 0, pid) };
    if h.is_null() { return false; }
    let r = unsafe { WaitForSingleObject(h, 0) };
    unsafe { CloseHandle(h) };
    r == 0x102
}

/// One recorder per user session: whichever Orbit (native, web Orbit's helper) gets this first records; the others
/// ask it over UDP and read its status file. Held for the life of the process.
fn try_own() -> bool {
    let w: Vec<u16> = "Local\\OrbitClipsEngine\0".encode_utf16().collect();
    let h = unsafe { CreateMutexW(std::ptr::null(), 0, w.as_ptr()) };
    !h.is_null() && matches!(unsafe { WaitForSingleObject(h, 0) }, 0 | 0x80)
}

/// Kill-on-close job: ffmpeg dies with Orbit, even if Orbit crashes, instead of recording forever.
fn job() -> *mut c_void {
    static JOB: std::sync::OnceLock<usize> = std::sync::OnceLock::new();
    *JOB.get_or_init(|| unsafe {
        let j = CreateJobObjectW(std::ptr::null(), std::ptr::null());
        // JOBOBJECT_EXTENDED_LIMIT_INFORMATION (class 9), LimitFlags = KILL_ON_JOB_CLOSE (0x2000)
        let mut info = [0u8; 144];
        info[16..20].copy_from_slice(&0x2000u32.to_le_bytes());
        SetInformationJobObject(j, 9, info.as_ptr() as _, info.len() as u32);
        j as usize
    }) as *mut c_void
}
fn adopt(child: &Child) {
    use std::os::windows::io::AsRawHandle;
    unsafe { AssignProcessToJobObject(job(), child.as_raw_handle() as _) };
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub struct GameWin { pub hwnd: usize, pub pid: u32, pub w: i32, pub h: i32, pub crop: [i32; 4] }

/// Minecraft's window: a visible GLFW window whose title starts with "Minecraft".
pub fn find_game() -> Option<GameWin> {
    unsafe extern "system" fn each(h: *mut c_void, l: isize) -> i32 {
        let out = unsafe { &mut *(l as *mut Option<GameWin>) };
        if unsafe { IsWindowVisible(h) } == 0 { return 1; }
        let mut b = [0u16; 256];
        let n = unsafe { GetWindowTextW(h, b.as_mut_ptr(), 256) };
        let title = String::from_utf16_lossy(&b[..n.max(0) as usize]);
        if let Some(t) = test_window() { if !title.contains(&t) { return 1; } } else {
            let n = unsafe { GetClassNameW(h, b.as_mut_ptr(), 256) };
            if String::from_utf16_lossy(&b[..n.max(0) as usize]) != "GLFW30" || !title.starts_with("Minecraft") { return 1; }
        }
        let mut pid = 0;
        unsafe { GetWindowThreadProcessId(h, &mut pid) };
        let mut r = RectI::default();
        unsafe { GetClientRect(h, &mut r) };
        // Windows Graphics Capture takes the whole visible window: crop the title bar and frame of a windowed game
        // down to its client area (left, top, right, bottom). Fullscreen/borderless: all zero.
        let mut f = RectI::default();
        let mut o = [0i32; 2];
        let mut crop = [0; 4];
        if unsafe { DwmGetWindowAttribute(h, 9, &mut f as *mut _ as _, 16) } == 0 && unsafe { ClientToScreen(h, &mut o) } != 0 {
            let (cw, ch) = (r.r - r.l, r.b - r.t);
            crop = [(o[0] - f.l).max(0), (o[1] - f.t).max(0), (f.r - o[0] - cw).max(0), (f.b - o[1] - ch).max(0)];
        }
        *out = Some(GameWin { hwnd: h as usize, pid, w: r.r - r.l, h: r.b - r.t, crop });
        0
    }
    static DPI: std::sync::Once = std::sync::Once::new();
    DPI.call_once(|| unsafe { SetProcessDpiAwarenessContext(-4); }); // real pixels (the helper has no window to set it)
    let mut out: Option<GameWin> = None;
    unsafe { EnumWindows(each, &mut out as *mut _ as isize) };
    out
}

// ---------------------------------------------------------------------------------------------- state
#[derive(Clone, Default)]
pub struct Status {
    pub state: String,           // off | waiting | starting | recording | error
    pub detail: String,          // encoder + size, or the error
    pub buffered: f64,
    pub saving: usize,
    pub last: Option<(String, Instant, bool)>, // message, when, ok
    pub version: u64,            // bumps when the library changes
}

pub enum Cmd { Clip { secs: f64, post: f64, tag: String, reply: Option<std::net::SocketAddr> }, Reload }

pub struct Engine { pub tx: Sender<Cmd>, pub status: Arc<Mutex<Status>>, pub owner: Arc<std::sync::atomic::AtomicBool> }

pub fn engine() -> &'static Engine {
    static E: std::sync::OnceLock<Engine> = std::sync::OnceLock::new();
    E.get_or_init(|| {
        let (tx, rx) = channel();
        let status = Arc::new(Mutex::new(Status { state: "waiting".into(), ..Default::default() }));
        let owner = Arc::new(std::sync::atomic::AtomicBool::new(false));
        let (st, own, tx2) = (status.clone(), owner.clone(), tx.clone());
        std::thread::Builder::new().name("orbit-clips".into()).spawn(move || {
            // another Orbit records: wait until it's gone, then take over
            while !try_own() { std::thread::sleep(Duration::from_secs(3)); }
            own.store(true, std::sync::atomic::Ordering::Relaxed);
            std::thread::Builder::new().name("orbit-clips-udp".into()).spawn(move || listen(tx2)).ok();
            if ffmpeg().is_none() {
                st.lock().unwrap().state = "starting".into();
                if let Err(e) = fetch_ffmpeg() { *FETCH.lock().unwrap() = Some(format!("Couldn't get the recorder: {e}")); }
            }
            Recorder::new(st).main(rx)
        }).ok();
        Engine { tx, status, owner }
    })
}

/// The recorder's status file (written by whichever process records), for the others.
fn status_file() -> PathBuf { root().join("status.json") }
fn write_status(s: &Status) {
    let v = json!({ "state": s.state, "detail": s.detail, "buffered": s.buffered, "saving": s.saving, "version": s.version, "at": now_ms(),
        "last": s.last.as_ref().map(|(m, t, ok)| json!({ "msg": m, "ago": t.elapsed().as_secs_f64(), "ok": ok })) });
    let tmp = root().join("status.json.tmp");
    if std::fs::write(&tmp, v.to_string()).is_ok() { let _ = std::fs::rename(&tmp, status_file()); }
}
fn read_status() -> Status {
    let v: Value = std::fs::read(status_file()).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(json!({}));
    if now_ms() - v["at"].as_i64().unwrap_or(0) > 5000 { return Status { state: "waiting".into(), ..Default::default() }; }
    Status { state: v["state"].as_str().unwrap_or("waiting").into(), detail: v["detail"].as_str().unwrap_or("").into(), buffered: v["buffered"].as_f64().unwrap_or(0.0),
        saving: v["saving"].as_u64().unwrap_or(0) as usize, version: v["version"].as_u64().unwrap_or(0),
        last: v["last"].as_object().map(|l| (l["msg"].as_str().unwrap_or("").to_string(), Instant::now() - Duration::from_secs_f64(l["ago"].as_f64().unwrap_or(99.0)), l["ok"].as_bool().unwrap_or(false))) }
}

/// "clip [seconds] [post] [tag...]" from the game; answers "ack" now and "ok ..."/"err ..." when saved.
fn listen(tx: Sender<Cmd>) {
    let Ok(sock) = std::net::UdpSocket::bind(("127.0.0.1", PORT)) else { eprintln!("[Orbit] clips: port {PORT} busy"); return };
    let mut buf = [0u8; 512];
    loop {
        let Ok((n, from)) = sock.recv_from(&mut buf) else { continue };
        let msg = String::from_utf8_lossy(&buf[..n]).to_string();
        let mut it = msg.split_whitespace();
        match it.next() {
            Some("clip") => {}
            Some("reload") => { let _ = tx.send(Cmd::Reload); continue; }
            _ => continue,
        }
        let cfg = load_cfg();
        let secs = it.next().and_then(|s| s.parse::<f64>().ok()).filter(|s| *s > 0.0).unwrap_or(cfg["seconds"].as_f64().unwrap_or(60.0));
        let post = it.next().and_then(|s| s.parse::<f64>().ok()).unwrap_or(0.0).clamp(0.0, 10.0);
        let tag: String = it.collect::<Vec<_>>().join(" ");
        let _ = sock.send_to(b"ack", from);
        let _ = tx.send(Cmd::Clip { secs: secs.clamp(3.0, 600.0), post, tag, reply: Some(from) });
    }
}
pub fn reply(to: Option<std::net::SocketAddr>, msg: &str) {
    if let (Some(to), Ok(s)) = (to, std::net::UdpSocket::bind(("127.0.0.1", 0))) { let _ = s.send_to(msg.as_bytes(), to); }
}

#[derive(Clone, Debug)]
struct Seg { path: PathBuf, dur: f64, run: usize }

struct Run {
    dir: PathBuf, child: Child, _audio: audio::Audio, started: Instant, list_off: u64,
    win: GameWin, last_seg: Instant, err: Arc<Mutex<String>>, audio_noted: bool,
}

struct Pending { secs: f64, tag: String, reply: Option<std::net::SocketAddr>, ready_at: Instant, after_run: usize, after_n: u64, deadline: Instant }

struct Recorder {
    st: Arc<Mutex<Status>>, cfg: Value, run: Option<Run>, runs: Vec<(PathBuf, Vec<&'static str>, bool)>,
    segs: Vec<Seg>, seen: u64, locked: Arc<Mutex<HashMap<PathBuf, usize>>>, pending: Vec<Pending>, // seen: segments ever finished (segs is pruned)
    fails: u32, retry_at: Instant, encoder_i: usize, idle: Option<Instant>, wrote: Option<(Instant, String)>,
}

const ENCODERS: [&str; 4] = ["hevc_amf", "hevc_nvenc", "hevc_qsv", "libx264"];

impl Recorder {
    fn new(st: Arc<Mutex<Status>>) -> Self {
        // Old buffers from an earlier Orbit session: gone (they'd be clips of a game you already closed).
        let _ = std::fs::remove_dir_all(root().join("buf"));
        Recorder { st, cfg: load_cfg(), run: None, runs: Vec::new(), segs: Vec::new(), seen: 0, locked: Arc::default(), pending: Vec::new(),
            fails: 0, retry_at: Instant::now(), encoder_i: 0, idle: None, wrote: None }
    }
    fn set(&self, state: &str, detail: impl Into<String>) {
        let mut s = self.st.lock().unwrap();
        s.state = state.into(); s.detail = detail.into();
        s.buffered = self.segs.iter().map(|s| s.dur).sum::<f64>().min(self.cfg["buffer"].as_f64().unwrap_or(120.0));
    }
    fn note(&self, msg: impl Into<String>, ok: bool) { self.st.lock().unwrap().last = Some((msg.into(), Instant::now(), ok)); }

    fn main(mut self, rx: Receiver<Cmd>) {
        loop {
            match rx.recv_timeout(Duration::from_millis(200)) {
                Ok(Cmd::Clip { secs, post, tag, reply }) => self.queue(secs, post, tag, reply),
                Ok(Cmd::Reload) => { self.cfg = load_cfg(); self.stop(); self.encoder_i = 0; self.fails = 0; }
                Err(std::sync::mpsc::RecvTimeoutError::Disconnected) => return,
                Err(_) => {}
            }
            self.tick();
        }
    }

    fn tick(&mut self) {
        let enabled = self.cfg["enabled"].as_bool().unwrap_or(true);
        let game = if enabled { find_game() } else { None };
        // the running ffmpeg: dead, or the window it captures is gone / resized a lot / another one
        if let Some(r) = &mut self.run {
            let dead = r.child.try_wait().ok().flatten().is_some();
            let gone = unsafe { IsWindow(r.win.hwnd as _) } == 0 || game.map(|g| g.hwnd) != Some(r.win.hwnd)
                // windowed <-> fullscreen: capture size is fixed per run, so start a new run at the new size
                || game.is_some_and(|g| g.w >= 200 && g.h >= 150 && ((g.w - r.win.w).abs() > 32 || (g.h - r.win.h).abs() > 32));
            if !r.audio_noted && r.started.elapsed() > Duration::from_secs(3) {
                r.audio_noted = true;
                let e = r._audio.errors.lock().unwrap().clone();
                if !e.is_empty() { eprintln!("[Orbit] clips audio: {}", e.join("; ")); self.st.lock().unwrap().last = Some((format!("Audio: {}", e.join("; ")), Instant::now(), false)); }
            }
            let stalled = r.started.elapsed() > Duration::from_secs(15) && r.last_seg.elapsed() > Duration::from_secs(20);
            if dead || gone || stalled {
                let had = r.last_seg > r.started;
                let why = if dead { self.ffmpeg_error() } else if stalled { "capture stalled".into() } else { String::new() };
                self.poll();
                self.stop();
                if !why.is_empty() {
                    eprintln!("[Orbit] clips: run ended: {why}");
                    if !had { self.fails += 1; if self.fails % 2 == 0 { self.encoder_i = (self.encoder_i + 1) % ENCODERS.len(); } }
                    self.retry_at = Instant::now() + Duration::from_secs(if self.fails >= 8 { 60 } else if had { 1 } else { 3 }); // keeps failing: once a minute
                    if self.fails >= 8 { self.set("error", format!("Can't record: {why}")); }
                }
            }
        }
        if self.run.is_none() {
            match game {
                Some(g) if g.w >= 200 && g.h >= 150 && Instant::now() >= self.retry_at => {
                    if let Err(e) = self.start(g) { self.fails += 1; self.retry_at = Instant::now() + Duration::from_secs(if self.fails >= 8 { 60 } else { 5 }); self.set("error", e); }
                }
                Some(g) if g.w < 200 || g.h < 150 => self.set("waiting", "Paused: Minecraft is minimised"),
                None => { self.fails = 0; self.set(if enabled { "waiting" } else { "off" }, ""); } // the next game starts fresh
                _ => {}
            }
        }
        self.poll();
        self.prune();
        self.serve_pending();
        // No game for 5 minutes: its buffer (hundreds of MB) goes. Until then the last moments can still be clipped.
        if game.is_some() || self.run.is_some() { self.idle = None; }
        else if self.idle.get_or_insert_with(Instant::now).elapsed() > Duration::from_secs(300) && !self.runs.is_empty() && self.pending.is_empty() && self.st.lock().unwrap().saving == 0 {
            self.segs.clear();
            self.runs.clear();
            let _ = std::fs::remove_dir_all(root().join("buf"));
        }
        if let Some(f) = FETCH.lock().unwrap().clone() { let mut s = self.st.lock().unwrap(); if self.run.is_none() { s.state = if f.starts_with("Downloading") { "starting" } else { "error" }.into(); s.detail = f; } }
        // on every change, else once a second (readers take a file older than 5 s for a dead recorder)
        let s = self.st.lock().unwrap().clone();
        let key = format!("{}|{}|{}|{}|{:?}", s.state, s.detail, s.saving, s.version, s.last);
        if self.wrote.as_ref().is_none_or(|(t, k)| *k != key || t.elapsed() >= Duration::from_secs(1)) { write_status(&s); self.wrote = Some((Instant::now(), key)); }
    }

    fn ffmpeg_error(&mut self) -> String {
        let Some(r) = &mut self.run else { return String::new() };
        std::thread::sleep(Duration::from_millis(100)); // let the reader take the last lines
        let s = r.err.lock().unwrap().clone();
        s.lines().filter(|l| !l.trim().is_empty()).last().unwrap_or("ffmpeg stopped").to_string()
    }

    fn start(&mut self, g: GameWin) -> Result<(), String> {
        let ff = ffmpeg().ok_or("ffmpeg is missing (Orbit\\ffmpeg\\ffmpeg.exe)")?;
        let c = &self.cfg;
        let fps = c["fps"].as_u64().unwrap_or(60).clamp(24, 240);
        let target_h = c["height"].as_i64().unwrap_or(1080);
        let (mut w, mut h) = (g.w.max(16) as i64, g.h.max(16) as i64);
        if target_h > 0 && h > target_h { w = w * target_h / h; h = target_h; }
        let (w, h) = (w / 2 * 2, h / 2 * 2);
        let enc = ENCODERS[self.encoder_i];
        let t0 = Instant::now();
        let t0_us = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_micros() as i64;
        let base = t0_us / 1_000_000 * 1_000_000;
        let anchor = format!("setpts='if(eq(N\\,0)\\,st(0\\,RTCTIME-{base}))\\;ld(0)/1000000/TB+PTS-STARTPTS'");
        let [cl, ct, cr, cb] = g.crop;
        let mut vf = format!("gfxcapture=hwnd={}:max_framerate={fps}:capture_cursor=1:crop_left={cl}:crop_top={ct}:crop_right={cr}:crop_bottom={cb}:width={w}:height={h}:resize_mode=scale_aspect,{anchor},fps={fps}", g.hwnd);
        // AMF and NVENC take the captured D3D11 frames as they are; QSV and x264 get them in system memory, converted
        // with the BT.709 matrix (swscale's default is 601: colours would shift).
        match enc {
            "hevc_qsv" => vf += ",hwdownload,format=bgra,scale=out_color_matrix=bt709:out_range=tv,format=nv12",
            "libx264" => vf += ",hwdownload,format=bgra,scale=out_color_matrix=bt709:out_range=tv,format=yuv420p",
            _ => {}
        }

        let mut sources = Vec::new();
        let mut tracks = Vec::new();
        if c["gameAudio"].as_bool().unwrap_or(true) { sources.push(Source::Game); }
        if c["otherAudio"].as_bool().unwrap_or(true) { sources.push(Source::Others); }
        if c["mic"].as_bool().unwrap_or(false) { sources.push(Source::Mic); }
        let a0 = ((t0_us - base - AUDIO_LAG_US + c["audioOffsetMs"].as_i64().unwrap_or(0) * 1000) as i128 * audio::RATE as i128 / 1_000_000) as i64;
        let mut graph = vec![format!("[1:a]asetpts=N{}{a0},asplit={}{}", if a0 >= 0 { "+" } else { "" }, sources.len().max(1),
            (0..sources.len().max(1)).map(|i| format!("[s{i}]")).collect::<String>())];
        for (i, s) in sources.iter().enumerate() {
            let ch = *s as usize * 2;
            graph.push(format!("[s{i}]pan=stereo|c0=c{}|c1=c{}[t{i}]", ch, ch + 1));
            tracks.push(match s { Source::Game => "Game", Source::Others => "Other apps", Source::Mic => "Microphone" });
        }
        let kb = c["mbps"].as_u64().unwrap_or(30).clamp(4, 150) * 1000;
        let mut a: Vec<String> = ["-hide_banner", "-loglevel", "error", "-nostats", "-copyts", "-thread_queue_size", "256", "-f", "lavfi", "-i"].iter().map(|s| s.to_string()).collect();
        a.push(vf);
        a.extend(["-thread_queue_size", "4096", "-f", "f32le", "-ar", "48000", "-ac", "6", "-i", "pipe:0"].map(String::from));
        if !sources.is_empty() { a.extend(["-filter_complex".into(), graph.join(";")]); }
        a.extend(["-map".into(), "0:v".into()]);
        for i in 0..sources.len() { a.extend(["-map".into(), format!("[t{i}]")]); }
        let gop = fps.to_string();
        a.extend(match enc {
            "hevc_amf" => vec!["-c:v", "hevc_amf", "-usage", "transcoding", "-quality", "balanced", "-rc", "vbr_peak", "-forced_idr", "1", "-header_insertion_mode", "idr", "-gops_per_idr", "1"],
            "hevc_nvenc" => vec!["-c:v", "hevc_nvenc", "-preset", "p4", "-rc", "vbr", "-forced-idr", "1", "-bf", "0"],
            "hevc_qsv" => vec!["-c:v", "hevc_qsv", "-preset", "medium", "-bf", "0"],
            _ => vec!["-c:v", "libx264", "-preset", "veryfast", "-bf", "0"],
        }.into_iter().map(String::from));
        a.extend(["-b:v".into(), format!("{kb}k"), "-maxrate".into(), format!("{}k", kb * 3 / 2), "-bufsize".into(), format!("{}k", kb * 2),
            "-g".into(), gop, "-force_key_frames".into(), "expr:gte(t,n_forced*1)".into(),
            "-colorspace".into(), "bt709".into(), "-color_primaries".into(), "bt709".into(), "-color_trc".into(), "bt709".into()]);
        if !sources.is_empty() { a.extend(["-c:a", "aac", "-b:a", "160k"].map(String::from)); }
        a.extend(["-max_muxing_queue_size", "4096", "-f", "segment", "-segment_time", "1", "-segment_format", "mpegts",
            "-segment_list", "list.csv", "-segment_list_type", "csv", "-reset_timestamps", "0", "seg%06d.ts"].map(String::from));

        let dir = root().join("buf").join(format!("run-{}", now_ms()));
        std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        let mut child = cmd(&ff).args(&a).current_dir(&dir).stdin(Stdio::piped()).stdout(Stdio::null()).stderr(Stdio::piped()).spawn().map_err(|e| format!("ffmpeg: {e}"))?;
        adopt(&child);
        let stdin = child.stdin.take().unwrap();
        // drain stderr (a full pipe would stall ffmpeg) and keep its tail for errors
        let err = Arc::new(Mutex::new(String::new()));
        if let Some(e) = child.stderr.take() {
            let tail = err.clone();
            std::thread::spawn(move || {
                use std::io::BufRead;
                for l in std::io::BufReader::new(e).lines().map_while(Result::ok) {
                    eprintln!("[Orbit] clips ffmpeg: {l}");
                    let mut t = tail.lock().unwrap(); t.push_str(&l); t.push('\n');
                    if t.len() > 4000 { let cut = t.len() - 3000; t.drain(..cut); }
                }
            });
        }
        let au = audio::start(g.pid, &sources, stdin, t0);
        self.runs.push((dir.clone(), tracks, enc.starts_with("hevc")));
        self.run = Some(Run { dir, child, _audio: au, started: Instant::now(), list_off: 0, win: g, err, audio_noted: false, last_seg: Instant::now() - Duration::from_secs(3600) });
        self.set("starting", format!("{} · {w}x{h} · {fps} fps", enc.replace('_', " ").to_uppercase()));
        Ok(())
    }

    fn stop(&mut self) {
        if let Some(mut r) = self.run.take() { let _ = r.child.kill(); let _ = r.child.wait(); }
    }

    /// New finished segments from ffmpeg's list.csv.
    fn poll(&mut self) {
        let Some(r) = &mut self.run else { return };
        let list = r.dir.join("list.csv");
        let Ok(text) = std::fs::read(&list) else { return };
        if (text.len() as u64) <= r.list_off { return; }
        let new = &text[r.list_off as usize..];
        let Some(end) = new.iter().rposition(|&b| b == b'\n') else { return };
        let run_i = self.runs.len() - 1;
        for line in String::from_utf8_lossy(&new[..=end]).lines() {
            let p: Vec<&str> = line.trim().split(',').collect();
            if p.len() < 3 || !p[0].ends_with(".ts") { continue; }
            let dur = p[2].parse::<f64>().unwrap_or(0.0) - p[1].parse::<f64>().unwrap_or(0.0);
            self.segs.push(Seg { path: r.dir.join(p[0]), dur: dur.clamp(0.0, 5.0), run: run_i });
            self.seen += 1;
        }
        r.list_off += end as u64 + 1;
        r.last_seg = Instant::now();
        self.fails = 0;
        let d = self.st.lock().unwrap().detail.clone();
        self.set("recording", d);
    }

    fn prune(&mut self) {
        let keep = self.cfg["buffer"].as_f64().unwrap_or(120.0).max(self.cfg["seconds"].as_f64().unwrap_or(30.0)) + 15.0;
        let mut total = 0.0;
        let mut cut = None;
        for (i, s) in self.segs.iter().enumerate().rev() { total += s.dur; if total > keep { cut = Some(i); break; } }
        let Some(cut) = cut else { return };
        let locked = self.locked.lock().unwrap();
        let mut keep_old = Vec::new();
        for s in self.segs.drain(..=cut) {
            if locked.contains_key(&s.path) { keep_old.push(s); continue; }
            let _ = std::fs::remove_file(&s.path);
        }
        drop(locked);
        self.segs.splice(0..0, keep_old);
        // run folders with nothing left and not recording
        let live = self.run.as_ref().map(|r| r.dir.clone());
        for (d, _, _) in &self.runs {
            if Some(d) != live.as_ref() && !self.segs.iter().any(|s| self.runs[s.run].0 == *d) && d.exists() { let _ = std::fs::remove_dir_all(d); }
        }
    }

    fn queue(&mut self, secs: f64, post: f64, tag: String, reply: Option<std::net::SocketAddr>) {
        let now = Instant::now();
        self.pending.push(Pending { secs: secs + post, tag, reply, ready_at: now + Duration::from_secs_f64(post),
            after_run: self.runs.len(), after_n: self.seen, deadline: now + Duration::from_secs_f64(post + 3.0) });
    }

    /// A clip waits for its post-roll, then for the segment that was being written at the press to be finished
    /// (at most 3 s), then takes the newest segments.
    fn serve_pending(&mut self) {
        let now = Instant::now();
        let recording = self.run.is_some();
        let mut i = 0;
        while i < self.pending.len() {
            let p = &self.pending[i];
            let newer = self.seen > p.after_n || self.runs.len() > p.after_run;
            if now < p.ready_at || (recording && !newer && now < p.deadline) { i += 1; continue; }
            let p = self.pending.remove(i);
            self.save(p);
        }
    }

    fn save(&mut self, p: Pending) {
        if self.segs.is_empty() {
            let msg = if self.run.is_some() { "err Still starting: nothing buffered yet" } else { "err Clips aren't recording (is Minecraft open in Orbit?)" };
            reply(p.reply, msg); self.note(&msg[4..], false); return;
        }
        // newest segments back to `secs`, only from runs with the newest run's track layout
        let layout = &self.runs[self.segs.last().unwrap().run].1;
        let mut picked: Vec<Seg> = Vec::new();
        let mut total = 0.0;
        for s in self.segs.iter().rev() {
            if total >= p.secs - 0.05 || &self.runs[s.run].1 != layout { break; }
            picked.push(s.clone()); total += s.dur;
        }
        picked.reverse();
        {
            let mut l = self.locked.lock().unwrap();
            for s in &picked { *l.entry(s.path.clone()).or_default() += 1; }
        }
        let job = SaveJob { segs: picked, tracks: layout.clone(), hevc: self.runs[self.segs.last().unwrap().run].2, tag: p.tag, cfg: self.cfg.clone(),
            runs: self.runs.iter().map(|r| r.0.clone()).collect() };
        let (locked, st, reply_to) = (self.locked.clone(), self.st.clone(), p.reply);
        st.lock().unwrap().saving += 1;
        std::thread::Builder::new().name("orbit-clip-save".into()).spawn(move || {
            let res = job.run();
            {
                let mut l = locked.lock().unwrap();
                for s in &job.segs { if let Some(n) = l.get_mut(&s.path) { *n -= 1; if *n == 0 { l.remove(&s.path); } } }
            }
            let mut s = st.lock().unwrap();
            s.saving -= 1;
            s.version += 1;
            match res {
                Ok(c) => {
                    let msg = format!("Clipped {:.0}s", c["dur"].as_f64().unwrap_or(0.0));
                    reply(reply_to, &format!("ok {msg}"));
                    s.last = Some((format!("{msg} · {}", c["title"].as_str().unwrap_or("")), Instant::now(), true));
                }
                Err(e) => { reply(reply_to, &format!("err {e}")); s.last = Some((format!("Clip failed: {e}"), Instant::now(), false)); }
            }
        }).ok();
    }
}

/// A save's working folder: gone however the save ends.
struct Scratch(PathBuf);
impl Drop for Scratch { fn drop(&mut self) { let _ = std::fs::remove_dir_all(&self.0); } }

struct SaveJob { segs: Vec<Seg>, tracks: Vec<&'static str>, hevc: bool, tag: String, cfg: Value, runs: Vec<PathBuf> }

pub fn sanitize(s: &str) -> String {
    s.chars().map(|c| if "\\/:*?\"<>|".contains(c) || c.is_control() { '-' } else { c }).collect::<String>().trim().trim_end_matches('.').to_string()
}

pub fn unique(p: PathBuf) -> PathBuf {
    if !p.exists() { return p; }
    let stem = p.file_stem().unwrap().to_string_lossy().to_string();
    let ext = p.extension().map(|e| e.to_string_lossy().to_string()).unwrap_or_default();
    (2..).map(|i| p.with_file_name(format!("{stem} ({i}).{ext}"))).find(|q| !q.exists()).unwrap()
}

pub fn stamp(ms: i64) -> (String, String) {
    let (y, mo, d, h, mi) = crate::pages::stats_local(ms);
    let sec = (ms / 1000).rem_euclid(60);
    (format!("{y}-{mo:02}-{d:02}"), format!("{h:02}-{mi:02}-{sec:02}"))
}

/// The thumbnail of a clip (best effort).
pub fn thumb(video: &Path, id: &str, dur: f64) -> Option<PathBuf> {
    let ff = ffmpeg()?;
    let dir = root().join("thumbs");
    let _ = std::fs::create_dir_all(&dir);
    let out = dir.join(format!("{id}.jpg"));
    let a: Vec<String> = vec!["-v".into(), "error".into(), "-y".into(), "-ss".into(), format!("{:.2}", (dur * 0.7).max(0.0)), "-i".into(), video.to_string_lossy().into(),
        "-frames:v".into(), "1".into(), "-vf".into(), "scale=640:-2".into(), "-q:v".into(), "4".into(), out.to_string_lossy().into()];
    run(&ff, &a, None).ok().filter(|_| out.exists()).map(|_| out)
}

impl SaveJob {
    fn run(&self) -> Result<Value, String> {
        let ff = ffmpeg().ok_or("ffmpeg is missing")?;
        let created = now_ms();
        let (date, time) = stamp(created);
        let tag = sanitize(&self.tag);
        let title = if tag.is_empty() { format!("Minecraft {date} {time}") } else { format!("{tag} {date} {time}") };
        let dir = clips_dir(&self.cfg).join("Minecraft");
        std::fs::create_dir_all(&dir).map_err(|e| format!("can't make {}: {e}", dir.display()))?;
        // several saves can run at once (a press during a WIN auto-clip): every temp name is unique per save
        static SEQ: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        let n = format!("{}-{}", now_ms(), SEQ.fetch_add(1, std::sync::atomic::Ordering::Relaxed));
        let tmp = dir.join(format!(".{n}.saving.mp4"));
        let scratch = root().join("buf").join(format!("save-{n}"));
        let _ = std::fs::create_dir_all(&scratch);
        let _gone = Scratch(scratch.clone());

        // One input: byte-joined segments of each run (their timestamps continue), joined across runs by the concat demuxer.
        let mut groups: Vec<(usize, Vec<&Seg>)> = Vec::new();
        for s in &self.segs { match groups.last_mut() { Some((r, g)) if *r == s.run => g.push(s), _ => groups.push((s.run, vec![s])) } }
        let input: Vec<String> = if groups.len() == 1 {
            let (run, g) = &groups[0];
            let joined = scratch.join("in.ts");
            let mut f = std::fs::File::create(&joined).map_err(|e| e.to_string())?;
            for s in g { let mut r = std::fs::File::open(self.runs[*run].join(&s.path)).map_err(|e| e.to_string())?; std::io::copy(&mut r, &mut f).map_err(|e| e.to_string())?; }
            vec!["-i".into(), joined.to_string_lossy().into()]
        } else {
            let mut list = String::from("ffconcat version 1.0\n");
            for (k, (run, g)) in groups.iter().enumerate() {
                let part = scratch.join(format!("part{k}.ts"));
                let mut f = std::fs::File::create(&part).map_err(|e| e.to_string())?;
                for s in g { let mut r = std::fs::File::open(self.runs[*run].join(&s.path)).map_err(|e| e.to_string())?; std::io::copy(&mut r, &mut f).map_err(|e| e.to_string())?; }
                list += &format!("file '{}'\n", part.to_string_lossy().replace('\\', "/").replace('\'', "'\\''"));
            }
            std::fs::write(scratch.join("list.ffconcat"), list).map_err(|e| e.to_string())?;
            vec!["-f".into(), "concat".into(), "-safe".into(), "0".into(), "-i".into(), scratch.join("list.ffconcat").to_string_lossy().into()]
        };
        let n = self.tracks.len();
        let mut tries: Vec<Vec<String>> = Vec::new();
        // 1) a "Mix" track first (what players hear), then every source on its own track for editing
        if n >= 2 {
            let gains: Vec<f64> = self.tracks.iter().map(|t| match *t { "Other apps" => self.cfg["otherGain"].as_f64().unwrap_or(0.8), "Microphone" => self.cfg["micGain"].as_f64().unwrap_or(1.0), _ => 1.0 }).collect();
            let mut fc = String::new();
            for i in 0..n { fc += &format!("[0:a:{i}]volume={}[g{i}];", gains[i]); }
            fc += &format!("{}amix=inputs={n}:normalize=0:duration=longest[mix]", (0..n).map(|i| format!("[g{i}]")).collect::<String>());
            let mut a: Vec<String> = vec!["-filter_complex".into(), fc, "-map".into(), "0:v:0".into(), "-map".into(), "[mix]".into()];
            for i in 0..n { a.extend(["-map".into(), format!("0:a:{i}")]); }
            a.extend(["-c:v".into(), "copy".into(), "-c:a".into(), "copy".into(), "-c:a:0".into(), "aac".into(), "-b:a:0".into(), "192k".into()]);
            a.extend(["-metadata:s:a:0".into(), "title=Mix".into(), "-disposition:a:0".into(), "default".into()]);
            for (i, t) in self.tracks.iter().enumerate() { a.extend([format!("-metadata:s:a:{}", i + 1), format!("title={t}"), format!("-disposition:a:{}", i + 1), "0".into()]); }
            tries.push(a);
        }
        // 2) everything as it is
        let mut plain: Vec<String> = vec!["-map".into(), "0:v:0".into(), "-map".into(), "0:a?".into(), "-c".into(), "copy".into()];
        for (i, t) in self.tracks.iter().enumerate() { plain.extend([format!("-metadata:s:a:{i}"), format!("title={t}")]); }
        tries.push(plain);
        let mut last_err = String::new();
        let mut saved = None;
        for t in tries {
            let mut a: Vec<String> = vec!["-hide_banner".into(), "-loglevel".into(), "error".into(), "-y".into()];
            a.extend(input.iter().cloned());
            a.extend(t);
            if self.hevc { a.extend(["-tag:v".into(), "hvc1".into()]); }
            a.extend(["-metadata".into(), format!("title={title}"), "-metadata".into(), "comment=Clipped with Orbit".into(), "-movflags".into(), "+faststart".into(), tmp.to_string_lossy().into()]);
            match run(&ff, &a, None) {
                Ok(_) if probe_duration(&tmp) > 0.5 => { saved = Some(()); break; }
                Ok(_) => last_err = "the saved file didn't play".into(),
                Err(e) => last_err = e,
            }
        }
        static NAMES: Mutex<()> = Mutex::new(());
        let names = NAMES.lock().unwrap(); // pick a free name and take it in one step
        let out = unique(dir.join(format!("{}.mp4", sanitize(&title))));
        let (file, dur) = if saved.is_some() {
            std::fs::rename(&tmp, &out).map_err(|e| e.to_string())?;
            drop(names);
            let d = probe_duration(&out);
            (out, d)
        } else {
            // 3) never lose it: the raw segments as one .ts next to the clips
            let _ = std::fs::remove_file(&tmp);
            let raw = unique(out.with_extension("ts"));
            let srcs: Vec<PathBuf> = if groups.len() == 1 { vec![scratch.join("in.ts")] } else { (0..groups.len()).map(|k| scratch.join(format!("part{k}.ts"))).collect() };
            let mut f = std::fs::File::create(&raw).map_err(|e| format!("{last_err}; raw copy failed too: {e}"))?;
            for p in &srcs { let mut r = std::fs::File::open(p).map_err(|e| e.to_string())?; std::io::copy(&mut r, &mut f).map_err(|e| e.to_string())?; }
            drop(names);
            eprintln!("[Orbit] clips: remux failed ({last_err}), kept raw {}", raw.display());
            let d: f64 = self.segs.iter().map(|s| s.dur).sum();
            (raw, d)
        };
        let s = file.to_string_lossy().to_string();
        let id = library::id_for(&s);
        let th = thumb(&file, &id, dur);
        let clip = json!({ "id": id, "file": s, "title": title, "game": "Minecraft", "tag": self.tag, "created": created, "dur": dur,
            "size": std::fs::metadata(&file).map(|m| m.len()).unwrap_or(0), "tracks": self.tracks, "thumb": th.map(|p| p.to_string_lossy().to_string()) });
        library::put(&root(), &clips_dir(&self.cfg), clip.clone());
        Ok(clip)
    }
}

/// The engine's state for the UI.
pub fn status() -> Status {
    let e = engine();
    if e.owner.load(std::sync::atomic::Ordering::Relaxed) { e.status.lock().unwrap().clone() } else { read_status() }
}
/// Both go over UDP, so they reach the recorder whichever Orbit process owns it.
pub fn clip_now() { udp("clip"); }
pub fn reload() { udp("reload"); }
fn udp(msg: &str) { if let Ok(s) = std::net::UdpSocket::bind(("127.0.0.1", 0)) { let _ = s.send_to(msg.as_bytes(), ("127.0.0.1", PORT)); } }

/// `--clip-test`: the engine without the UI, end to end through the same UDP path the game uses.
pub fn clip_test(secs: f64, restart: bool) {
    let _ = engine();
    let t = Instant::now();
    let mut restarted = false;
    loop {
        let s = status();
        eprintln!("[clip-test] {:>5.1}s  {}  {}  buffered {:.1}s", t.elapsed().as_secs_f64(), s.state, s.detail, s.buffered);
        if restart && s.state == "recording" && s.buffered >= secs / 2.0 && !restarted { restarted = true; reload(); eprintln!("[clip-test] restarting the run"); }
        if s.state == "recording" && s.buffered >= secs + 1.0 && (!restart || restarted) { break; }
        if t.elapsed() > Duration::from_secs(90) { eprintln!("[clip-test] FAIL: never buffered"); return; }
        std::thread::sleep(Duration::from_secs(1));
    }
    let sock = std::net::UdpSocket::bind(("127.0.0.1", 0)).unwrap();
    sock.set_read_timeout(Some(Duration::from_secs(40))).unwrap();
    let t1 = Instant::now();
    sock.send_to(format!("clip {secs} 0 test").as_bytes(), ("127.0.0.1", PORT)).unwrap();
    let mut b = [0u8; 600];
    for _ in 0..2 {
        match sock.recv_from(&mut b) {
            Ok((n, _)) => eprintln!("[clip-test] {:.2}s reply: {}", t1.elapsed().as_secs_f64(), String::from_utf8_lossy(&b[..n])),
            Err(e) => { eprintln!("[clip-test] FAIL: {e}"); return; }
        }
    }
    let cfg = load_cfg();
    if let Some(c) = library::load(&root(), &clips_dir(&cfg)).first() { println!("{}", serde_json::to_string_pretty(c).unwrap()); }
}
