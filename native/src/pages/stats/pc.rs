// "Your PC", a port of src/hwprofile.js: GPU, CPU, RAM sticks (one PowerShell CIM query, read-only),
// the low / mid / high tier and what holds the PC back. Read once per run, shared by Stats and Play.
use eframe::egui;
use std::sync::Mutex;

#[derive(Clone, Debug, Default)]
pub(crate) struct Report { pub gpu: String, pub cpu: String, pub threads: u32, pub ram_mb: u64, pub sticks: Vec<(u64, u32)>, pub tier: &'static str, pub tips: Vec<(&'static str, String)> }

fn has_digit_after(s: &str, pat: &str, ok: impl Fn(&[u8]) -> bool) -> bool {
    s.match_indices(pat).any(|(i, _)| ok(s[i + pat.len()..].as_bytes()))
}
fn d(b: &[u8], i: usize) -> Option<u8> { b.get(i).filter(|c| c.is_ascii_digit()).map(|c| c - b'0') }

/// Integrated / entry GPUs (hwprofile.js WEAK).
pub(crate) fn weak(name: &str) -> bool {
    let n = name.to_lowercase();
    ["intel(r) uhd", "intel(r) hd", "intel(r) iris", "radeon(tm) graphics", "radeon graphics", "microsoft basic"].iter().any(|p| n.contains(p))
        || has_digit_after(&n, "vega ", |b| d(b, 0).is_some())
        || has_digit_after(&n, "gt ", |b| b.starts_with(b"7") || b.starts_with(b"10"))
        || has_digit_after(&n, "gtx ", |b| matches!(d(b, 0), Some(6 | 7 | 9)) && d(b, 1).is_some() && d(b, 2) == Some(0))
        || has_digit_after(&n, "mx", |b| d(b, 0).is_some() && d(b, 1).is_some() && d(b, 2).is_some())
}
/// Strong GPUs (hwprofile.js STRONG).
pub(crate) fn strong(name: &str) -> bool {
    let n = name.to_lowercase();
    has_digit_after(&n, "rtx ", |b| match (d(b, 0), d(b, 1), d(b, 2), d(b, 3)) {
        (Some(a), Some(0), Some(c), Some(0)) => (a >= 2 && c >= 6) || (a >= 4 && c >= 7),
        _ => false })
        || has_digit_after(&n, "rx ", |b| match (d(b, 0), d(b, 1), d(b, 2), d(b, 3)) {
        (Some(a), Some(c), Some(_), Some(_)) => (a == 6 && c >= 7) || (a == 7 && c >= 7) || a == 9,
        _ => false })
        || n.contains("arc a7")
}
pub(crate) fn tier(gpu: &str, threads: u32, ram_mb: u64) -> &'static str {
    if weak(gpu) || ram_mb <= 8400 || threads <= 4 { "low" } else if strong(gpu) && threads >= 8 && ram_mb >= 15000 { "high" } else { "mid" }
}

fn read() -> Report {
    use std::os::windows::process::CommandExt;
    let ps = "Get-CimInstance Win32_VideoController | ForEach-Object { 'G|' + $_.Name }; Get-CimInstance Win32_PhysicalMemory | ForEach-Object { 'M|' + [string]$_.Capacity + '|' + $_.ConfiguredClockSpeed }; Get-CimInstance Win32_Processor | ForEach-Object { 'C|' + $_.Name + '|' + $_.NumberOfLogicalProcessors }";
    let out = std::process::Command::new("powershell.exe").args(["-NoProfile", "-NonInteractive", "-Command", ps]).creation_flags(0x0800_0000).output().map(|o| String::from_utf8_lossy(&o.stdout).into_owned()).unwrap_or_default();
    let (mut gpus, mut r) = (Vec::new(), Report::default());
    for l in out.lines() {
        let f: Vec<&str> = l.trim().split('|').collect();
        match f.as_slice() {
            ["G", n] => gpus.push(n.trim().to_string()),
            ["M", c, mhz] => r.sticks.push(((c.parse::<u64>().unwrap_or(0) as f64 / 1073741824.0).round() as u64, mhz.parse().unwrap_or(0))),
            ["C", n, t] => { r.cpu = n.trim().to_string(); r.threads = t.parse().unwrap_or(0); }
            _ => {}
        }
    }
    if r.threads == 0 { r.threads = std::thread::available_parallelism().map(|n| n.get() as u32).unwrap_or(4); }
    r.gpu = gpus.iter().find(|g| !weak(g)).or(gpus.first()).cloned().unwrap_or_default();
    r.ram_mb = crate::sys::mem_mb().1;
    r.tier = tier(&r.gpu, r.threads, r.ram_mb);
    if r.sticks.len() == 1 { r.tips.push(("RAM", format!("One {} GB stick runs single-channel: a matching second stick usually adds 20-40% FPS in Minecraft.", r.sticks[0].0))); }
    if let Some(&(_, mhz)) = r.sticks.first() { if mhz > 0 && mhz < 3000 && r.cpu.to_lowercase().contains("ryzen") { r.tips.push(("RAM", format!("Memory runs at {mhz} MT/s: turn on EXPO/XMP in the BIOS (Ryzen loves fast RAM)."))); } }
    if r.ram_mb <= 8400 { r.tips.push(("RAM", "Only 8 GB of RAM: close the browser and Discord overlay while playing.".into())); }
    if !r.gpu.is_empty() && weak(&r.gpu) { r.tips.push(("GPU", format!("{} is an integrated/entry GPU: Orbit's low-end mode is on; render distance 5-6 is the sweet spot.", r.gpu))); }
    if r.threads <= 4 { r.tips.push(("CPU", format!("{} CPU threads: Minecraft's main thread is the limit; keep simulation distance at 5.", r.threads))); }
    if r.tips.is_empty() { r.tips.push(("OK", "Nothing holding this PC back: it is tuned for maximum FPS.".into())); }
    r
}

/// Short CPU name like the web ("Ryzen 5 7600X3D").
pub(crate) fn short_cpu(cpu: &str) -> String {
    let mut s = cpu.trim().to_string();
    for p in ["AMD ", "Intel(R) "] { if let Some(x) = s.strip_prefix(p) { s = x.to_string(); } }
    if let Some(i) = s.find("-Core Processor") { s = s[..i].rsplit_once(' ').map(|(a, _)| a.to_string()).unwrap_or(s.clone()); }
    s.trim().to_string()
}

/// The report once it's read (None until then; the first call starts reading).
pub(crate) fn report(ctx: &egui::Context) -> Option<Report> {
    static R: Mutex<Option<Option<Report>>> = Mutex::new(None);
    let mut g = R.lock().unwrap();
    match &*g {
        Some(r) => r.clone(),
        None => {
            *g = Some(None);
            let ctx = ctx.clone();
            std::thread::spawn(move || { let r = read(); *R.lock().unwrap() = Some(Some(r)); ctx.request_repaint(); });
            None
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn tiers() {
        assert_eq!(tier("Intel(R) UHD Graphics 620", 8, 16000), "low");
        assert_eq!(tier("NVIDIA GeForce GTX 1650", 8, 8000), "low");
        assert_eq!(tier("NVIDIA GeForce GTX 1660 SUPER", 12, 16000), "mid");
        assert_eq!(tier("AMD Radeon RX 7900 XT", 12, 15478), "high");
        assert_eq!(tier("NVIDIA GeForce RTX 4070", 16, 32000), "high");
        assert_eq!(short_cpu("AMD Ryzen 5 7600X3D 6-Core Processor"), "Ryzen 5 7600X3D");
    }
}
