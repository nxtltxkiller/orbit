// LiquidRebounce's backend: live stats, ping, DNS speed, public IP, WARP, games and the Nitro tweak engine.
// Port of src/rebounce.js + src/nitro.js. Measuring runs freely; anything that changes the PC (DNS servers,
// renewing the connection, WARP, game priority, tweaks) runs only when the player clicks it.
use super::super::tune::sh;
use serde_json::{Value, json};
use std::net::{SocketAddr, TcpStream, ToSocketAddrs, UdpSocket};
use std::path::PathBuf;
use std::time::{Duration, Instant};

fn home() -> PathBuf { PathBuf::from(std::env::var("USERPROFILE").unwrap_or_else(|_| ".".into())) }
pub fn state_dir() -> PathBuf { home().join(".nitro") }
fn conf_file() -> PathBuf { home().join(".orbit").join("rebounce.json") }
fn warp_cli() -> PathBuf { PathBuf::from(std::env::var("ProgramFiles").unwrap_or_else(|_| "C:\\Program Files".into())).join("Cloudflare\\Cloudflare WARP\\warp-cli.exe") }

/// assets\nitro: next to this exe, then the installed Orbit, then the source tree.
pub fn nitro_dir() -> Option<PathBuf> {
    let exe = std::env::current_exe().ok().and_then(|p| p.parent().map(|p| p.to_path_buf())).unwrap_or_default();
    let local = std::env::var("LOCALAPPDATA").map(PathBuf::from).unwrap_or_default();
    [exe.join("assets\\nitro"), local.join("Programs\\Orbit\\resources\\app\\assets\\nitro"), home().join("Downloads\\orbit\\assets\\nitro")].into_iter().find(|p| p.join("engine.ps1").exists())
}

// ---------------------------------------------------------------- CPU / RAM / ping
#[repr(C)] #[derive(Default, Clone, Copy)] struct FileTime { lo: u32, hi: u32 }
#[repr(C)] struct ProcEntry { size: u32, usage: u32, pid: u32, heap: usize, module: u32, threads: u32, parent: u32, base: i32, flags: u32, exe: [u16; 260] }
#[link(name = "kernel32", kind = "raw-dylib")]
unsafe extern "system" {
    fn GetSystemTimes(idle: *mut FileTime, kernel: *mut FileTime, user: *mut FileTime) -> i32;
    fn OpenProcess(access: u32, inherit: i32, pid: u32) -> *mut std::ffi::c_void;
    fn SetPriorityClass(h: *mut std::ffi::c_void, class: u32) -> i32;
    fn GetPriorityClass(h: *mut std::ffi::c_void) -> u32;
    fn CloseHandle(h: *mut std::ffi::c_void) -> i32;
    fn CreateToolhelp32Snapshot(flags: u32, pid: u32) -> *mut std::ffi::c_void;
    fn Process32FirstW(snap: *mut std::ffi::c_void, e: *mut ProcEntry) -> i32;
    fn Process32NextW(snap: *mut std::ffi::c_void, e: *mut ProcEntry) -> i32;
}
fn times() -> (u64, u64) {
    let (mut i, mut k, mut u) = (FileTime::default(), FileTime::default(), FileTime::default());
    unsafe { GetSystemTimes(&mut i, &mut k, &mut u) };
    let f = |t: FileTime| (t.hi as u64) << 32 | t.lo as u64;
    (f(i), f(k) + f(u)) // kernel time includes idle
}
pub fn cpu_percent() -> u32 {
    let (i0, t0) = times();
    std::thread::sleep(Duration::from_millis(400));
    let (i1, t1) = times();
    let (di, dt) = (i1 - i0, t1 - t0);
    if dt == 0 { 0 } else { ((1.0 - di as f64 / dt as f64) * 100.0).round().clamp(0.0, 100.0) as u32 }
}

fn resolve(host: &str, port: u16) -> Option<SocketAddr> { (host, port).to_socket_addrs().ok()?.find(|a| a.is_ipv4()) }
pub fn connect_ms(addr: SocketAddr, timeout: Duration) -> Option<f64> {
    let t = Instant::now();
    TcpStream::connect_timeout(&addr, timeout).ok().map(|_| t.elapsed().as_secs_f64() * 1000.0)
}

#[derive(Clone, Debug, Default)]
pub struct Status { pub online: bool, pub ping: Option<u32>, pub cpu: u32, pub ram_used: u64, pub ram_total: u64, pub os_name: String, pub os_ok: bool, pub warp_installed: bool, pub warp_on: bool, pub auto_priority: bool, pub dns_restore: bool }

fn os_build() -> u32 {
    static BUILD: std::sync::OnceLock<u32> = std::sync::OnceLock::new(); // it can't change while Orbit runs
    *BUILD.get_or_init(read_build)
}
fn read_build() -> u32 {
    let (_, out) = sh::run("reg", &["query", "HKLM\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion", "/v", "CurrentBuildNumber"]);
    out.lines().find_map(|l| l.split_once("REG_SZ").map(|(_, v)| v.trim().parse().unwrap_or(0))).unwrap_or(0)
}

pub fn status() -> Status {
    let ping = std::thread::spawn(|| connect_ms("1.1.1.1:443".parse().unwrap(), Duration::from_secs(2)));
    let cpu = cpu_percent();
    let (free, total) = crate::sys::mem_mb();
    let w = warp_seen();
    let build = os_build();
    let ping = ping.join().ok().flatten();
    Status { online: ping.is_some(), ping: ping.map(|p| p.round() as u32), cpu, ram_used: total.saturating_sub(free), ram_total: total,
        os_name: if build >= 22000 { "Windows 11".into() } else { "Windows 10".into() }, os_ok: build >= 19041 || build == 0,
        warp_installed: w.0, warp_on: w.1, auto_priority: auto_priority(), dns_restore: state_dir().join("orbit-dns-prev.json").exists() }
}

// ---------------------------------------------------------------- latency
#[derive(Clone, Debug)]
pub struct Target { pub name: String, pub host: String, pub port: u16 }
#[derive(Clone, Debug, Default)]
pub struct PingRow { pub name: String, pub host: String, pub port: u16, pub error: Option<String>, pub samples: Vec<Option<f64>>, pub min: Option<u32>, pub avg: Option<u32>, pub jitter: f64, pub loss: u32 }

pub fn default_targets() -> Vec<Target> {
    [("Cloudflare", "1.1.1.1", 443), ("Google", "8.8.8.8", 443), ("Hypixel", "mc.hypixel.net", 25565), ("CubeCraft", "play.cubecraft.net", 25565)]
        .iter().map(|(n, h, p)| Target { name: n.to_string(), host: h.to_string(), port: *p }).collect()
}
pub fn valid_host(h: &str) -> bool { !h.is_empty() && h.chars().all(|c| c.is_ascii_alphanumeric() || "._-".contains(c)) }

/// `f` over every item at once, results in order.
fn each<T: Sync, R: Send>(items: &[T], f: impl Fn(&T) -> R + Sync) -> Vec<R> {
    std::thread::scope(|s| { let h: Vec<_> = items.iter().map(|t| s.spawn(|| f(t))).collect(); h.into_iter().map(|h| h.join().unwrap()).collect() })
}

pub fn latency(targets: &[Target]) -> Vec<PingRow> {
    each(&targets[..targets.len().min(8)], |t| {
        let mut r = PingRow { name: t.name.clone(), host: t.host.clone(), port: t.port, ..Default::default() };
        if !valid_host(&t.host) { r.error = Some("bad address".into()); return r; }
        let Some(addr) = resolve(&t.host, t.port) else { r.error = Some("name not found".into()); return r };
        for _ in 0..8 { r.samples.push(connect_ms(addr, Duration::from_secs(2)).map(|v| (v * 10.0).round() / 10.0)); std::thread::sleep(Duration::from_millis(120)); }
        let ok: Vec<f64> = r.samples.iter().flatten().copied().collect();
        if !ok.is_empty() {
            r.min = Some(ok.iter().cloned().fold(f64::MAX, f64::min).round() as u32);
            r.avg = Some((ok.iter().sum::<f64>() / ok.len() as f64).round() as u32);
        }
        if ok.len() > 1 { r.jitter = (ok.windows(2).map(|w| (w[1] - w[0]).abs()).sum::<f64>() / (ok.len() - 1) as f64 * 10.0).round() / 10.0; }
        r.loss = (((r.samples.len() - ok.len()) as f64 / r.samples.len() as f64) * 100.0).round() as u32;
        r
    })
}

// ---------------------------------------------------------------- DNS
pub const DNS: [(&str, &str, &str); 5] = [("Cloudflare", "1.1.1.1", "1.0.0.1"), ("Google", "8.8.8.8", "8.8.4.4"), ("Quad9", "9.9.9.9", "149.112.112.112"),
    ("AdGuard (blocks ads)", "94.140.14.14", "94.140.15.15"), ("OpenDNS", "208.67.222.222", "208.67.220.220")];
const NAMES: [&str; 6] = ["mc.hypixel.net", "discord.com", "api.minecraftservices.com", "store.steampowered.com", "youtube.com", "riotgames.com"];
const ADAPTER: &str = "(Get-NetRoute -DestinationPrefix 0.0.0.0/0 | Sort-Object RouteMetric, InterfaceMetric | Select-Object -First 1).InterfaceIndex";

#[derive(Clone, Debug, Default)]
pub struct DnsRow { pub name: String, pub servers: Vec<String>, pub ms: Option<u32>, pub current: bool }
#[derive(Clone, Debug, Default)]
pub struct DnsBench { pub adapter: String, pub current: Vec<String>, pub rows: Vec<DnsRow> }

pub fn current_dns() -> (String, Vec<String>) {
    let r = sh::ps(&format!("$i = {ADAPTER}; $a = Get-NetAdapter -InterfaceIndex $i; $s = (Get-DnsClientServerAddress -AddressFamily IPv4 -InterfaceIndex $i).ServerAddresses -join ','; \"$i|$($a.Name)|$s\""));
    let p: Vec<&str> = r.trim().split('|').collect();
    (p.get(1).unwrap_or(&"").to_string(), p.get(2).unwrap_or(&"").split(',').filter(|s| !s.is_empty()).map(str::to_string).collect())
}

/// One A-record query over UDP, timed (ms), or None.
pub fn query_ms(server: &str, name: &str) -> Option<f64> {
    let sock = UdpSocket::bind("0.0.0.0:0").ok()?;
    sock.set_read_timeout(Some(Duration::from_millis(1500))).ok()?;
    let id = (sh::now_ms() & 0xffff) as u16 ^ name.len() as u16;
    let mut q = vec![(id >> 8) as u8, id as u8, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0];
    for part in name.split('.') { q.push(part.len() as u8); q.extend_from_slice(part.as_bytes()); }
    q.extend_from_slice(&[0, 0, 1, 0, 1]);
    let t = Instant::now();
    sock.send_to(&q, (server, 53)).ok()?;
    let mut buf = [0u8; 1500];
    loop {
        let (n, _) = sock.recv_from(&mut buf).ok()?;
        if n >= 12 && buf[0] == q[0] && buf[1] == q[1] { return (buf[3] & 0x0f == 0).then(|| t.elapsed().as_secs_f64() * 1000.0); }
    }
}
fn time_server(ip: &str) -> Option<u32> {
    let mut ok: Vec<f64> = NAMES.iter().filter_map(|n| query_ms(ip, n)).collect();
    if (ok.len() as f64) < NAMES.len() as f64 / 2.0 { return None; }
    ok.sort_by(f64::total_cmp);
    Some(ok[ok.len() / 2].round() as u32)
}
pub fn dns_bench() -> DnsBench {
    let (adapter, cur) = current_dns();
    let mut rows: Vec<DnsRow> = each(&DNS, |(n, a, b)| DnsRow { name: n.to_string(), servers: vec![a.to_string(), b.to_string()], ms: time_server(a), current: cur.iter().any(|c| c == a) });
    if let Some(c0) = cur.first() { if !DNS.iter().any(|d| d.1 == c0 || d.2 == c0) { rows.push(DnsRow { name: "Your current DNS".into(), servers: cur.clone(), ms: time_server(c0), current: true }); } }
    rows.sort_by_key(|r| r.ms.unwrap_or(u32::MAX));
    DnsBench { adapter, current: cur, rows }
}

/// Switches the active adapter's DNS (elevated, UAC). None = put the remembered old DNS back. CHANGES THE PC.
pub fn dns_set(servers: Option<&[String]>) -> Result<(), String> {
    let st = state_dir();
    std::fs::create_dir_all(&st).map_err(|e| e.to_string())?;
    let (prev, done) = (st.join("orbit-dns-prev.json").display().to_string(), st.join("orbit-dns.done"));
    let set = match servers {
        Some(list) => {
            let ips: Vec<String> = list.iter().filter(|s| s.parse::<std::net::Ipv4Addr>().is_ok()).take(2).map(|s| sh::q(s)).collect();
            if ips.is_empty() { return Err("No DNS servers given.".into()); }
            format!("Set-DnsClientServerAddress -InterfaceIndex $i -ServerAddresses @({})", ips.join(","))
        }
        None => format!("$p = Get-Content -LiteralPath {0} -Raw | ConvertFrom-Json\nif ($p.static) {{ Set-DnsClientServerAddress -InterfaceIndex $p.ifIndex -ServerAddresses ($p.static -split '[, ]+' | Where-Object {{ $_ }}) }} else {{ Set-DnsClientServerAddress -InterfaceIndex $p.ifIndex -ResetServerAddresses }}\nRemove-Item -LiteralPath {0}", sh::q(&prev)),
    };
    let script = format!("$i = {ADAPTER}; $g = (Get-NetAdapter -InterfaceIndex $i).InterfaceGuid
$ns = (Get-ItemProperty -LiteralPath \"HKLM:\\SYSTEM\\CurrentControlSet\\Services\\Tcpip\\Parameters\\Interfaces\\$g\" -ErrorAction SilentlyContinue).NameServer
if (-not (Test-Path -LiteralPath {p})) {{ @{{ ifIndex = $i; static = \"$ns\" }} | ConvertTo-Json | Set-Content -LiteralPath {p} }}
{set}
Clear-DnsClientCache
Set-Content -LiteralPath {d} -Value ok", p = sh::q(&prev), d = sh::q(&done.display().to_string()));
    elevated(&script, &done).map(|_| ())
}
pub fn dns_flush() -> bool { sh::run("ipconfig", &["/flushdns"]).0 }

// ---------------------------------------------------------------- IP / WARP / renew
#[derive(Clone, Debug, Default)]
pub struct IpInfo { pub ip: Option<String>, pub country: String, pub warp: bool }
pub fn ip_info() -> IpInfo {
    let Ok(r) = crate::net::agent().get("https://1.1.1.1/cdn-cgi/trace").timeout(Duration::from_secs(6)).call() else { return IpInfo::default() };
    let t = r.into_string().unwrap_or_default();
    let kv = |k: &str| t.lines().find_map(|l| l.strip_prefix(&format!("{k}="))).unwrap_or("").to_string();
    IpInfo { ip: Some(kv("ip")).filter(|s| !s.is_empty()), country: kv("loc"), warp: matches!(kv("warp").as_str(), "on" | "plus") }
}
/// (installed, connected). Read-only.
pub fn warp_status() -> (bool, bool) {
    let cli = warp_cli();
    if !cli.exists() { return (false, false); }
    let (_, out) = sh::run(&cli.display().to_string(), &["--accept-tos", "status"]);
    (true, out.contains("Connected") && out.to_lowercase().contains("status update"))
}
/// `warp_status`, asked at most every 20 s: the dashboard reads this every 2 s and each answer starts warp-cli.exe.
fn warp_seen() -> (bool, bool) {
    static LAST: std::sync::Mutex<Option<(Instant, (bool, bool))>> = std::sync::Mutex::new(None);
    let mut l = LAST.lock().unwrap();
    if let Some((at, w)) = *l { if at.elapsed() < Duration::from_secs(20) && !WARP_CHANGED.swap(false, std::sync::atomic::Ordering::Relaxed) { return w; } }
    let w = warp_status();
    *l = Some((Instant::now(), w));
    w
}
static WARP_CHANGED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
/// CHANGES THE PC: only from the WARP button.
pub fn warp(on: bool) -> Result<IpInfo, String> {
    let cli = warp_cli().display().to_string();
    if !warp_cli().exists() { return Err("Cloudflare WARP is not installed.".into()); }
    if on {
        let (_, out) = sh::run(&cli, &["--accept-tos", "connect"]);
        if out.to_lowercase().contains("registration") { sh::run(&cli, &["--accept-tos", "registration", "new"]); sh::run(&cli, &["--accept-tos", "connect"]); }
    } else { sh::run(&cli, &["--accept-tos", "disconnect"]); }
    for _ in 0..12 { std::thread::sleep(Duration::from_millis(700)); if warp_status().1 == on { break; } }
    WARP_CHANGED.store(true, std::sync::atomic::Ordering::Relaxed);
    Ok(ip_info())
}
/// Drops and re-requests the connection (elevated). CHANGES THE PC: only from the Renew button.
pub fn renew() -> Result<IpInfo, String> {
    let done = state_dir().join("orbit-renew.done");
    std::fs::create_dir_all(state_dir()).map_err(|e| e.to_string())?;
    elevated(&format!("ipconfig /release | Out-Null; ipconfig /renew | Out-Null; Clear-DnsClientCache; Set-Content -LiteralPath {} -Value ok", sh::q(&done.display().to_string())), &done)?;
    std::thread::sleep(Duration::from_millis(2500));
    Ok(ip_info())
}

// ---------------------------------------------------------------- games + priority
const GAME_EXE: &[&str] = &["javaw.exe", "minecraft.windows.exe", "robloxplayerbeta.exe", "valorant-win64-shipping.exe", "cs2.exe",
    "fortniteclient-win64-shipping.exe", "r5apex.exe", "r5apex_dx12.exe", "leagueoflegends.exe", "overwatch.exe", "gta5.exe", "gta5_enhanced.exe",
    "rocketleague.exe", "eldenring.exe", "cod.exe", "destiny2.exe", "rainbowsix.exe", "dota2.exe", "marvel-win64-shipping.exe", "deadlock.exe",
    "thefinals.exe", "tslgame.exe", "genshinimpact.exe", "starrail.exe"];

#[derive(Clone, Debug, Default)]
pub struct Game { pub store: &'static str, pub name: String, pub launch: String, pub exe: String }
#[derive(Clone, Debug, Default)]
pub struct Games { pub installed: Vec<Game>, pub running: Vec<String> }

fn steam_games() -> Vec<Game> {
    let root = PathBuf::from(std::env::var("ProgramFiles(x86)").unwrap_or_else(|_| "C:\\Program Files (x86)".into())).join("Steam");
    let Ok(vdf) = std::fs::read_to_string(root.join("steamapps\\libraryfolders.vdf")) else { return vec![] };
    let mut roots = vec![root];
    for l in vdf.lines() { let t = l.trim(); if let Some(rest) = t.strip_prefix("\"path\"") { roots.push(PathBuf::from(rest.trim().trim_matches('"').replace("\\\\", "\\"))); } }
    roots.dedup();
    let field = |t: &str, k: &str| t.lines().find_map(|l| { let l = l.trim(); l.strip_prefix(&format!("\"{k}\"")).map(|v| v.trim().trim_matches('"').to_string()) });
    let skip = ["redistributable", "proton", "steamvr", "steam linux", "dedicated server", "sdk", "wallpaper engine", "soundpad"];
    let mut out: Vec<Game> = vec![];
    for lib in roots {
        let Ok(rd) = std::fs::read_dir(lib.join("steamapps")) else { continue };
        for e in rd.flatten() {
            let n = e.file_name().to_string_lossy().into_owned();
            if !(n.starts_with("appmanifest_") && n.ends_with(".acf")) { continue; }
            let Ok(t) = std::fs::read_to_string(e.path()) else { continue };
            let (Some(id), Some(name)) = (field(&t, "appid"), field(&t, "name")) else { continue };
            if skip.iter().any(|s| name.to_lowercase().contains(s)) || out.iter().any(|g| g.launch.ends_with(&format!("/{id}"))) { continue; }
            out.push(Game { store: "Steam", name, launch: format!("steam://rungameid/{id}"), exe: String::new() });
        }
    }
    out
}
fn epic_games() -> Vec<Game> {
    let dir = PathBuf::from(std::env::var("ProgramData").unwrap_or_else(|_| "C:\\ProgramData".into())).join("Epic\\EpicGamesLauncher\\Data\\Manifests");
    let Ok(rd) = std::fs::read_dir(dir) else { return vec![] };
    rd.flatten().filter(|e| e.file_name().to_string_lossy().ends_with(".item")).filter_map(|e| {
        let j: Value = serde_json::from_str(&std::fs::read_to_string(e.path()).ok()?).ok()?;
        let name = j["DisplayName"].as_str()?.to_string();
        let l = name.to_lowercase();
        if ["unreal engine", "launcher", "plugin", "quixel", "bridge", " fab"].iter().any(|s| l.contains(s)) { return None; }
        let exe = std::path::Path::new(j["LaunchExecutable"].as_str().unwrap_or("")).file_name().map(|f| f.to_string_lossy().to_lowercase()).unwrap_or_default();
        let id = format!("{}:{}:{}", j["CatalogNamespace"].as_str().unwrap_or(""), j["CatalogItemId"].as_str().unwrap_or(""), j["AppName"].as_str().unwrap_or(""));
        Some(Game { store: "Epic", name, exe, launch: format!("com.epicgames.launcher://apps/{}?action=launch&silent=true", crate::net::enc(&id)) })
    }).collect()
}
/// Every running process (lower-case exe name, pid), straight from Windows: this runs every 10 s while games are up,
/// and starting tasklist.exe for it cost a new process each time.
pub(crate) fn processes() -> Vec<(String, u32)> {
    let mut out = vec![];
    unsafe {
        let snap = CreateToolhelp32Snapshot(2, 0);
        if snap as isize == -1 { return out; }
        let mut e: ProcEntry = std::mem::zeroed();
        e.size = std::mem::size_of::<ProcEntry>() as u32;
        let mut more = Process32FirstW(snap, &mut e) != 0;
        while more {
            let n = e.exe.iter().position(|c| *c == 0).unwrap_or(260);
            out.push((String::from_utf16_lossy(&e.exe[..n]).to_lowercase(), e.pid));
            more = Process32NextW(snap, &mut e) != 0;
        }
        CloseHandle(snap);
    }
    out
}
pub fn games() -> Games {
    let mut list = steam_games();
    list.extend(epic_games());
    let procs = processes();
    let mut running: Vec<String> = procs.iter().filter(|(n, _)| GAME_EXE.contains(&n.as_str()) || list.iter().any(|g| !g.exe.is_empty() && g.exe == *n)).map(|p| p.0.clone()).collect();
    running.dedup();
    if PathBuf::from(std::env::var("LOCALAPPDATA").unwrap_or_default()).join("Roblox\\Versions").exists() { list.push(Game { store: "Roblox", name: "Roblox".into(), ..Default::default() }); }
    list.sort_by_key(|g| g.name.to_lowercase());
    Games { installed: list, running }
}

pub fn auto_priority() -> bool { std::fs::read_to_string(conf_file()).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()).is_some_and(|v| v["autoPriority"] == true) }
pub fn set_auto_priority(on: bool) -> bool {
    let mut v: Value = std::fs::read_to_string(conf_file()).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or(json!({}));
    v["autoPriority"] = on.into();
    let _ = std::fs::write(conf_file(), v.to_string());
    on
}
/// Raises running games to High while Auto priority is on, and puts the ones it raised back to Normal once it is off.
fn priority_tick(raised: &mut Vec<u32>) {
    let set = |pid: u32, from: u32, to: u32| unsafe {
        let h = OpenProcess(0x0200 | 0x1000, 0, pid); // set information + query limited information
        if h.is_null() { return false; }
        let ok = GetPriorityClass(h) == from && SetPriorityClass(h, to) != 0;
        CloseHandle(h);
        ok
    };
    const NORMAL: u32 = 0x20;
    const HIGH: u32 = 0x80;
    let games: Vec<u32> = if raised.is_empty() && !auto_priority() { return } else { processes().into_iter().filter(|(n, _)| GAME_EXE.contains(&n.as_str())).map(|p| p.1).collect() };
    raised.retain(|p| games.contains(p)); // a closed game's pid can come back as something else
    if auto_priority() { for pid in games { if !raised.contains(&pid) && set(pid, NORMAL, HIGH) { raised.push(pid); } } }
    else { for pid in raised.drain(..) { set(pid, HIGH, NORMAL); } }
}
/// The 10 s priority loop, started with Orbit. Not in test runs (ORBIT_NO_FOCUS): tests never change the PC.
pub fn start_priority_loop() {
    if std::env::var("ORBIT_NO_FOCUS").is_ok() { return; }
    std::thread::spawn(|| { let mut b = vec![]; loop { priority_tick(&mut b); std::thread::sleep(Duration::from_secs(10)); } });
}
pub fn launch(url: &str) {
    if url.starts_with("steam://") || url.starts_with("com.epicgames.launcher://") { sh::open(url); }
}

// ---------------------------------------------------------------- Nitro tweaks
#[derive(Clone, Debug, Default)]
pub struct Tweak { pub id: String, pub group: String, pub title: String, pub why: String, pub gain: String, pub rec: String, pub admin: bool, pub applied: bool, pub done: bool, pub after: String, pub unavailable: String }
impl Tweak {
    /// Turned on by Orbit but no longer in effect (a Windows update or the app itself put it back).
    pub fn reverted(&self) -> bool { self.applied && !self.done }
    /// Worth turning on: recommended, possible here, not in effect.
    pub fn wanted(&self) -> bool { self.rec == "do" && !self.done && self.unavailable.is_empty() }
}

/// Every tweak with its status (engine.ps1 -Action list: read-only).
pub fn nitro_list() -> Result<Vec<Tweak>, String> {
    let dir = nitro_dir().ok_or("The Nitro engine (assets\\nitro\\engine.ps1) is missing.")?;
    let (_, out) = sh::run(&sh::powershell(), &["-NoProfile", "-ExecutionPolicy", "Bypass", "-File", &dir.join("engine.ps1").display().to_string(), "-Action", "list", "-State", &state_dir().display().to_string()]);
    let start = out.find('[').ok_or("The Nitro engine gave no list.")?;
    let v: Value = serde_json::from_str(out[start..].trim()).map_err(|e| e.to_string())?;
    Ok(v.as_array().cloned().unwrap_or_default().iter().map(|t| Tweak {
        id: t["id"].as_str().unwrap_or("").into(), group: t["group"].as_str().unwrap_or("").into(), title: t["title"].as_str().unwrap_or("").into(),
        why: t["why"].as_str().unwrap_or("").into(), gain: t["gain"].as_str().unwrap_or("").into(), rec: t["rec"].as_str().unwrap_or("").into(),
        admin: t["admin"] == true, applied: t["applied"] == true, done: t["done"] == true, after: t["after"].as_str().unwrap_or("").into(),
        unavailable: match &t["unavailable"] { Value::String(s) => s.clone(), Value::Bool(true) => "not on this PC".into(), _ => String::new() },
    }).collect())
}

/// Runs a PowerShell script elevated (one UAC prompt), waits, and returns what it wrote to `out`. CHANGES THE PC.
pub fn elevated(script: &str, out: &std::path::Path) -> Result<String, String> {
    let _ = std::fs::remove_file(out);
    let err = PathBuf::from(format!("{}.log", out.display()));
    let _ = std::fs::remove_file(&err);
    let wrapper = state_dir().join("orbit-elevated.ps1");
    std::fs::write(&wrapper, format!("$ErrorActionPreference = 'Continue'\ntry {{ & {{ {script} }} *> {e} }} catch {{ $_ | Out-File -Append {e} }}\n", e = sh::q(&err.display().to_string()))).map_err(|e| e.to_string())?;
    let inner = format!("-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File \"{}\"", wrapper.display());
    let code = sh::ps(&format!("try {{ $p = Start-Process -FilePath {} -Verb RunAs -Wait -PassThru -WindowStyle Hidden -ArgumentList {}; 'ok' }} catch {{ 'declined' }}", sh::q(&sh::powershell()), sh::q(&inner)));
    if code.contains("declined") { return Err("Windows admin permission was declined (or the prompt was closed), so nothing was changed.".into()); }
    if !out.exists() {
        let why = std::fs::read_to_string(&err).unwrap_or_default().replace('\r', "");
        let tail: Vec<&str> = why.trim().lines().rev().take(6).collect();
        return Err(format!("The admin step did not finish{}", if tail.is_empty() { ".".into() } else { format!(": {}", tail.into_iter().rev().collect::<Vec<_>>().join(" | ")) }));
    }
    Ok(std::fs::read_to_string(out).unwrap_or_default().trim_start_matches('\u{feff}').to_string())
}

/// apply | undo the given tweaks: per-user ones directly, machine-wide ones elevated. CHANGES THE PC.
pub fn nitro_run(action: &str, ids: &[String], all: &[Tweak]) -> (bool, Vec<String>) {
    let Some(dir) = nitro_dir() else { return (false, vec!["ERROR: Nitro engine missing".into()]) };
    let engine = dir.join("engine.ps1").display().to_string();
    let st = state_dir();
    let _ = std::fs::create_dir_all(&st);
    let (mut ok, mut log) = (true, vec![]);
    let merge = |text: &str, ok: &mut bool, log: &mut Vec<String>| {
        let Ok(v) = serde_json::from_str::<Value>(text.trim()) else { return };
        if v["ok"] == false { *ok = false; }
        for l in v["log"].as_array().into_iter().flatten() { log.push(l.as_str().unwrap_or("").into()); }
        for e in v["errors"].as_array().into_iter().flatten() { log.push(format!("ERROR: {}", e.as_str().unwrap_or(""))); }
    };
    let pick = |admin: bool| all.iter().filter(|t| t.admin == admin && ids.contains(&t.id)).map(|t| t.id.clone()).collect::<Vec<_>>().join(",");
    let (admin_ids, user_ids) = (pick(true), pick(false));
    if !admin_ids.is_empty() {
        let out = st.join("orbit-admin-result.json");
        let call = format!("& {} -Action {action} -Admin -Ids {} -State {} -Out {}", sh::q(&engine), sh::q(&admin_ids), sh::q(&st.display().to_string()), sh::q(&out.display().to_string()));
        match elevated(&call, &out) { Ok(t) => merge(&t, &mut ok, &mut log), Err(e) => return (false, vec![format!("ERROR: {e}")]) }
    }
    if !user_ids.is_empty() {
        let out = st.join("orbit-user-result.json");
        let _ = std::fs::remove_file(&out);
        sh::run(&sh::powershell(), &["-NoProfile", "-ExecutionPolicy", "Bypass", "-File", &engine, "-Action", action, "-User", "-Ids", &user_ids, "-State", &st.display().to_string(), "-Out", &out.display().to_string()]);
        if let Ok(t) = std::fs::read_to_string(&out) { merge(t.trim_start_matches('\u{feff}'), &mut ok, &mut log); }
    }
    (ok, log)
}

/// The network fix (or its undo), elevated; returns its printout. CHANGES THE PC.
pub fn network(undo: bool) -> Result<Vec<String>, String> {
    let dir = nitro_dir().ok_or("The Nitro engine is missing.")?;
    let st = state_dir();
    std::fs::create_dir_all(&st).map_err(|e| e.to_string())?;
    let done = st.join("orbit-network.done");
    let script = dir.join(if undo { "netfix-undo.ps1" } else { "netfix.ps1" });
    elevated(&format!("& {} -NoPause; Set-Content -LiteralPath {} -Value done", sh::q(&script.display().to_string()), sh::q(&done.display().to_string())), &done)?;
    let text = std::fs::read_to_string(format!("{}.log", done.display())).unwrap_or_default();
    let lines: Vec<String> = text.replace('\r', "").lines().filter(|l| !l.trim().is_empty()).map(str::to_string).collect();
    Ok(lines[lines.len().saturating_sub(40)..].to_vec())
}

#[cfg(test)]
mod tests {
    #[test]
    fn processes_lists_this_one() { let me = std::process::id(); assert!(super::processes().iter().any(|(n, p)| *p == me && n.ends_with(".exe"))); }
    #[test]
    fn reverted_tweaks_are_wanted_again() {
        let t = super::Tweak { rec: "do".into(), applied: true, done: false, ..Default::default() };
        assert!(t.reverted() && t.wanted());
        assert!(!super::Tweak { done: true, ..t }.wanted());
    }
    #[test]
    fn hosts() { assert!(super::valid_host("play.example.net") && !super::valid_host("a b") && !super::valid_host("")); }
}
