// Small shared helpers for the tools pages: hidden-window processes, PowerShell, local time, a tiny pattern matcher.
#![allow(dead_code)]
use std::os::windows::process::CommandExt;
use std::process::{Command, Stdio};

const NO_WINDOW: u32 = 0x0800_0000;

/// Runs a program with no console window; (ok, stdout).
pub fn run(exe: &str, args: &[&str]) -> (bool, String) {
    match Command::new(exe).args(args).stdin(Stdio::null()).stderr(Stdio::null()).creation_flags(NO_WINDOW).output() {
        Ok(o) => (o.status.success(), String::from_utf8_lossy(&o.stdout).into_owned()),
        Err(_) => (false, String::new()),
    }
}

pub fn powershell() -> String {
    let root = std::env::var("SystemRoot").unwrap_or_else(|_| "C:\\Windows".into());
    format!("{root}\\System32\\WindowsPowerShell\\v1.0\\powershell.exe")
}

/// A PowerShell script's output ('' on failure).
pub fn ps(script: &str) -> String {
    run(&powershell(), &["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", script]).1
}

/// A PowerShell single-quoted string.
pub fn q(s: &str) -> String { format!("'{}'", s.replace('\'', "''")) }

/// Opens a URL or folder with the shell (explorer handles both).
pub fn open(target: &str) { let _ = Command::new("explorer").arg(target).spawn(); }

pub fn now_ms() -> i64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0) }

#[link(name = "kernel32", kind = "raw-dylib")]
unsafe extern "system" { fn GetLocalTime(t: *mut [u16; 8]); }

/// Minutes the local clock is ahead of UTC.
pub fn tz_offset_min() -> i64 {
    let mut t = [0u16; 8];
    unsafe { GetLocalTime(&mut t) };
    let local = crate::kit::days_from_civil(t[0] as i32, t[1] as u32, t[3] as u32) * 1440 + t[4] as i64 * 60 + t[5] as i64;
    let utc = now_ms() / 60000;
    ((local - utc) as f64 / 15.0).round() as i64 * 15
}

/// "11 Dec, 02:05 pm" in local time (web Orbit's toLocaleString day/month/hour/minute).
pub fn when(ms: i64) -> String {
    let m = ms / 60000 + tz_offset_min();
    let (_, mo, d) = crate::kit::civil_from_days(m.div_euclid(1440));
    let mins = m.rem_euclid(1440);
    let (h, mi) = (mins / 60, mins % 60);
    const MON: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
    format!("{d} {}, {:02}:{mi:02} {}", MON[(mo - 1) as usize], if h % 12 == 0 { 12 } else { h % 12 }, if h < 12 { "am" } else { "pm" })
}

/// Finds `pat` anywhere in `s` (both lowercase). `#` = any digit, `[a-b]` = a char range, everything else literal.
pub fn find(s: &str, pat: &str) -> bool {
    let s: Vec<char> = s.chars().collect();
    let mut toks: Vec<(char, char)> = vec![];
    let p: Vec<char> = pat.chars().collect();
    let mut i = 0;
    while i < p.len() {
        if p[i] == '#' { toks.push(('0', '9')); i += 1; }
        else if p[i] == '[' && i + 4 < p.len() && p[i + 4] == ']' { toks.push((p[i + 1], p[i + 3])); i += 5; }
        else { toks.push((p[i], p[i])); i += 1; }
    }
    (0..=s.len().saturating_sub(toks.len())).any(|st| s.len() >= st + toks.len() && toks.iter().enumerate().all(|(k, (a, b))| (*a..=*b).contains(&s[st + k])))
}

#[cfg(test)]
mod tests {
    #[test]
    fn pattern() {
        assert!(super::find("amd radeon rx 7900 xt", "rx 7[7-9]##"));
        assert!(!super::find("amd radeon rx 7600", "rx 7[7-9]##"));
        assert!(super::find("nvidia geforce gtx 1650", "gtx 1"));
        assert!(super::when(0).contains(", "));
    }
}
