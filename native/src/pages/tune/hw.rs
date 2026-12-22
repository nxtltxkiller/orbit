// What kind of PC is this: GPU, CPU, threads, RAM sticks, monitor refresh, sorted into low / mid / high, plus what holds
// it back. Port of src/hwprofile.js (+ main.js monitorRefresh). Read-only.
use super::sh;

#[derive(Clone, Default, Debug)]
pub struct Report { pub gpu: String, pub cpu: String, pub threads: usize, pub ram_mb: u64, pub sticks: Vec<(u64, u64)>, pub refresh_hz: i64, pub tier: &'static str, pub tips: Vec<(&'static str, String)> }

const WEAK: [&str; 17] = ["gtx 105#", "intel(r) uhd", "intel(r) hd", "intel(r) iris", "radeon(tm) graphics", "radeon graphics", "vega #", "gt 7", "gt 10", "gt 1030",
    "gtx 6#0", "gtx 7#0", "gtx 9#0", "mx###", "microsoft basic", "intel(r) arc(tm) graphics", "uhd graphics"];
const STRONG: [&str; 6] = ["rtx [2-9]0[6-9]0", "rtx [4-9]0[7-9]0", "rx 6[7-9]##", "rx 7[7-9]##", "rx 9[0-9]##", "arc a7"];
pub fn weak(name: &str) -> bool { let n = name.to_lowercase(); WEAK.iter().any(|p| sh::find(&n, p)) }
fn strong(name: &str) -> bool { let n = name.to_lowercase(); STRONG.iter().any(|p| sh::find(&n, p)) }

pub fn tier(gpu: &str, threads: usize, ram_mb: u64) -> &'static str {
    if weak(gpu) || ram_mb <= 8400 || threads <= 4 { "low" }
    else if strong(gpu) && threads >= 8 && ram_mb >= 15000 { "high" }
    else { "mid" }
}

pub fn cpu_name() -> String {
    let (_, out) = sh::run("reg", &["query", "HKLM\\HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0", "/v", "ProcessorNameString"]);
    out.lines().find_map(|l| l.split_once("REG_SZ").map(|(_, v)| v.trim().to_string())).unwrap_or_default()
}

/// Everything at once (two PowerShell calls, ~1-2 s): run on a thread.
pub fn report() -> Report {
    let out = sh::ps("Get-CimInstance Win32_VideoController | ForEach-Object { 'G|' + $_.Name + '|' + $_.CurrentRefreshRate }; Get-CimInstance Win32_PhysicalMemory | ForEach-Object { 'M|' + [string]$_.Capacity + '|' + $_.ConfiguredClockSpeed }");
    let mut gpus = vec![];
    let mut sticks = vec![];
    let mut hz = 0i64;
    for l in out.lines() {
        let p: Vec<&str> = l.trim().split('|').collect();
        if p.len() < 3 { continue; }
        if p[0] == "G" { gpus.push(p[1].trim().to_string()); hz = hz.max(p[2].trim().parse().unwrap_or(0)); }
        if p[0] == "M" { sticks.push(((p[1].trim().parse::<f64>().unwrap_or(0.0) / 1073741824.0).round() as u64, p[2].trim().parse().unwrap_or(0))); }
    }
    let gpu = gpus.iter().find(|g| !weak(g)).or(gpus.first()).cloned().unwrap_or_default();
    let threads = std::thread::available_parallelism().map(|n| n.get()).unwrap_or(4);
    let ram_mb = crate::sys::mem_mb().1;
    let cpu = cpu_name();
    let mut tips = vec![];
    if sticks.len() == 1 { tips.push(("RAM", format!("One {} GB stick runs single-channel: a matching second stick usually adds 20-40% FPS in Minecraft.", sticks[0].0))); }
    if let Some((_, mhz)) = sticks.first() { if *mhz > 0 && *mhz < 3000 && cpu.to_lowercase().contains("ryzen") { tips.push(("RAM", format!("Memory runs at {mhz} MT/s: turn on EXPO/XMP in the BIOS (Ryzen loves fast RAM)."))); } }
    if ram_mb <= 8400 { tips.push(("RAM", "Only 8 GB of RAM: close the browser and Discord overlay while playing.".into())); }
    if weak(&gpu) { tips.push(("GPU", format!("{gpu} is an integrated/entry GPU: Orbit's low-end mode is on; render distance 5-6 is the sweet spot."))); }
    if threads <= 4 { tips.push(("CPU", format!("{threads} CPU threads: Minecraft's main thread is the limit; keep simulation distance at 5."))); }
    if tips.is_empty() { tips.push(("OK", "Nothing holding this PC back: it is tuned for maximum FPS.".into())); }
    Report { tier: tier(&gpu, threads, ram_mb), gpu, cpu, threads, ram_mb, sticks, refresh_hz: if hz > 0 { hz } else { 60 }, tips }
}

#[cfg(test)]
mod tests {
    use super::tier;
    #[test]
    fn tiers() {
        assert_eq!(tier("Intel(R) UHD Graphics 620", 8, 16000), "low");
        assert_eq!(tier("NVIDIA GeForce GTX 1650", 8, 8000), "low");
        assert_eq!(tier("NVIDIA GeForce GTX 1050 Ti", 8, 16000), "low");
        assert_eq!(tier("NVIDIA GeForce GTX 1660 SUPER", 12, 16000), "mid");
        assert_eq!(tier("AMD Radeon RX 7900 XT", 12, 15478), "high");
        assert_eq!(tier("NVIDIA GeForce RTX 4070", 16, 32000), "high");
    }
}
