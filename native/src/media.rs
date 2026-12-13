// Port of src/media.js + src/roman.js: system media session (SMTC) via a hidden PowerShell loop, plus synced lyrics.
// The loop writes <data>/media.json; commands go through <data>/media-cmd. A watcher thread fetches LRCLIB lyrics
// when the song changes and writes <data>/lyrics.txt (title line, then "<secs.2>\t<roman line>").
use regex::Regex;
use serde_json::Value;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::{LazyLock, Mutex};
use std::time::Duration;

const PS_TEMPLATE: &str = r#"
$ErrorActionPreference = 'SilentlyContinue'
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
function Await($op, [Type]$t) { $task = $asTask.MakeGenericMethod($t).Invoke($null, @($op)); $null = $task.Wait(3000); $task.Result }
$M = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager,Windows.Media.Control,ContentType=WindowsRuntime]
$P = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties,Windows.Media.Control,ContentType=WindowsRuntime]
$mgr = Await ($M::RequestAsync()) $M
$out = '__OUT__'; $cmdFile = '__CMD__'
while (Get-Process -Id __PID__) {   # ends with the launcher, even if it crashed
  $all = @($mgr.GetSessions())   # what is playing wins (a video over a paused Spotify), then Spotify, then Windows' pick
  $s = $all | Where-Object { [int]$_.GetPlaybackInfo().PlaybackStatus -eq 4 } | Sort-Object { $_.SourceAppUserModelId -notmatch 'Spotify' } | Select-Object -First 1
  if (-not $s) { $s = $all | Where-Object { $_.SourceAppUserModelId -match 'Spotify' } | Select-Object -First 1 }
  if (-not $s) { $s = $mgr.GetCurrentSession() }
  if (Test-Path -LiteralPath $cmdFile) {
    $c = (Get-Content -LiteralPath $cmdFile -Raw).Trim(); Remove-Item -LiteralPath $cmdFile -Force
    if ($s) { switch ($c) { 'toggle' { $null = Await ($s.TryTogglePlayPauseAsync()) ([bool]) } 'next' { $null = Await ($s.TrySkipNextAsync()) ([bool]) } 'prev' { $null = Await ($s.TrySkipPreviousAsync()) ([bool]) } } }
  }
  $j = '{}'
  if ($s) {
    $props = Await ($s.TryGetMediaPropertiesAsync()) $P   # not $p: PowerShell names ignore case, $p would overwrite the $P type
    $t = $s.GetTimelineProperties(); $st = [int]$s.GetPlaybackInfo().PlaybackStatus
    $pos = $t.Position.TotalSeconds
    if ($st -eq 4 -and $t.LastUpdatedTime.Year -gt 2000) { $pos += ([DateTimeOffset]::Now - $t.LastUpdatedTime).TotalSeconds }
    $j = (@{ title = [string]$props.Title; artist = [string]$props.Artist; app = [string]$s.SourceAppUserModelId; pos = [math]::Round($pos, 1); len = [math]::Round($t.EndTime.TotalSeconds, 1); playing = ($st -eq 4); at = [DateTimeOffset]::Now.ToUnixTimeMilliseconds() } | ConvertTo-Json -Compress)
  }
  [IO.File]::WriteAllText($out, $j)   # every loop: the fresh 'at' stamp tells the game the loop is alive
  Start-Sleep -Milliseconds 500
}"#;

fn ps_script(out: &str, cmd: &str, parent: u32) -> String {
    PS_TEMPLATE.replace("__OUT__", &out.replace('\'', "''")).replace("__CMD__", &cmd.replace('\'', "''")).replace("__PID__", &parent.to_string())
}

fn re(p: &str) -> Regex { Regex::new(p).unwrap() }

// ---- lyrics lookup ----------------------------------------------------------------------------------------------

struct Re { edit: Regex, topic: Regex, junk: Regex, bar: Regex, feat: Regex, plus: Regex, ws2: Regex, tail: Regex, dash: Regex, split_x: Regex, tag: Regex, bracket: Regex }
static RE: LazyLock<Re> = LazyLock::new(|| Re {
    edit: re(r"(?i)\b(?:slowed|reverb(?:ed)?|sped\s*up|speed\s*up|nightcore|lo-?fi|8d(?:\s*audio)?|bass\s*boosted|daycore|super\s*slowed)\b"),
    topic: re(r"(?i)\s*-\s*Topic$|VEVO$|\s*Official$"),
    junk: re(r"(?i)[(\[](?:[^)\]]*?(?:official|video|audio|lyrics?|visuali[sz]er|4k|hd|hq|mv|m/v|live|remaster(?:ed)?|slowed|reverb|sped|lofi|lo-fi)[^)\]]*)[)\]]"),
    bar: re(r"\s*\|.*$"),
    feat: re(r"(?i)\s+(?:ft\.?|feat\.?)\s.*$"),
    // JS had a lookahead (?=\s|$) on the third branch; consuming that char instead is the same after the \s{2,} collapse
    plus: re(r"[+&]\s*$|^\s*[+&]|\s[+&]\s(?:\s|$)"),
    ws2: re(r"\s{2,}"),
    tail: re(r"[-–—+&,]+$"),
    dash: re(r"^(.+?)\s+[-–—]\s+(.+)$"),
    split_x: re(r"\s+(?:x|X|×)\s+"),
    tag: re(r"\[(\d+):(\d+(?:\.\d+)?)\]"),
    bracket: re(r"\[[^\]]*\]"),
});

/// "Artist - Song (Official Video) [4K]" from a video title, the channel as the artist otherwise.
/// Returns (title, artist, edit, parts).
pub fn guess(title: &str, artist: &str) -> (String, String, bool, Vec<String>) {
    let r = &*RE;
    let a = r.topic.replace(artist, "").trim().to_string();
    let mut a = a;
    let edit = r.edit.is_match(title);
    let t = r.junk.replace_all(title, "");
    let t = r.bar.replace(&t, "");
    let t = r.feat.replace(&t, "");
    let t = r.edit.replace_all(&t, "");
    let t = r.plus.replace_all(&t, " ");
    let t = r.ws2.replace_all(&t, " ");
    let t = r.tail.replace(t.trim(), "").trim().to_string();
    let mut t = t;
    if let Some(c) = r.dash.captures(&t) {
        a = c[1].trim().to_string();
        t = c[2].trim().to_string();
    }
    let parts: Vec<String> = r.split_x.split(&t).map(|s| s.trim().to_string()).filter(|s| !s.is_empty()).collect();
    (parts.first().cloned().unwrap_or(t), a, edit, parts)
}

/// LRC text -> (seconds, line), instrumental gaps kept as empty lines.
pub fn parse_lrc(lrc: &str) -> Vec<(f64, String)> {
    let r = &*RE;
    let mut out = Vec::new();
    for row in lrc.split('\n') {
        let row = row.strip_suffix('\r').unwrap_or(row);
        let text = r.bracket.replace_all(row, "").trim().to_string();
        for m in r.tag.captures_iter(row) {
            let t = m[1].parse::<f64>().unwrap_or(0.0) * 60.0 + m[2].parse::<f64>().unwrap_or(0.0);
            out.push((t, text.clone()));
        }
    }
    out.sort_by(|x, y| x.0.partial_cmp(&y.0).unwrap_or(std::cmp::Ordering::Equal));
    out
}

fn get(u: &str) -> Option<Value> { crate::net::get_json(u).ok().filter(|v| !v.is_null()) }
fn synced(v: &Value) -> Option<&str> { v.get("syncedLyrics").and_then(Value::as_str).filter(|s| !s.is_empty()) }
fn dur(v: &Value) -> f64 { v.get("duration").and_then(Value::as_f64).unwrap_or(0.0) }

/// Synced lyrics from LRCLIB (exact match, then searches); empty when nothing is found.
pub fn lyrics(title: &str, artist: &str, len: f64) -> Vec<(f64, String)> {
    let (gt, ga, edit, parts) = guess(title, artist);
    let mut hit: Option<Value> = None;
    if !ga.is_empty() && !edit && parts.len() < 2 {   // the exact match first (needs a real artist and the original length)
        let mut u = format!("https://lrclib.net/api/get?track_name={}&artist_name={}", crate::net::enc(&gt), crate::net::enc(&ga));
        if len > 0.0 { u += &format!("&duration={}", len.round() as i64); }
        hit = get(&u);
    }
    // then searches: with the artist, then the title alone (on YouTube the "artist" is often just the uploader)
    let mut qs: Vec<String> = Vec::new();
    for q in std::iter::once(format!("{ga} {gt}").trim().to_string()).chain(std::iter::once(gt.clone())).chain(parts.iter().skip(1).cloned()) {
        if !qs.contains(&q) { qs.push(q); }
    }
    for q in qs {
        if hit.as_ref().is_some_and(|h| synced(h).is_some()) { break; }
        let list = get(&format!("https://lrclib.net/api/search?q={}", crate::net::enc(&q)));
        let list: Vec<Value> = list.and_then(|v| v.as_array().cloned()).unwrap_or_default().into_iter().filter(|x| synced(x).is_some()).collect();
        let want = if edit { len * 0.8 } else { len };   // an edit runs ~20% slower than the original (and never shorter than a snippet)
        let off = |x: &Value| (dur(x) - want).abs() + if dur(x) < 90.0 { 1e6 } else { 0.0 };
        hit = if want != 0.0 {
            list.into_iter().min_by(|x, y| off(x).partial_cmp(&off(y)).unwrap_or(std::cmp::Ordering::Equal))
        } else { list.into_iter().next() };
    }
    let Some(hit) = hit else { return vec![] };
    let Some(s) = synced(&hit) else { return vec![] };
    let rows = parse_lrc(s);
    let k = if edit && parts.len() < 2 && dur(&hit) > 0.0 && len > 0.0 { len / dur(&hit) } else { 1.0 };   // mashups are cut up: no stretch
    if k == 1.0 || k < 0.5 || k > 2.0 { rows } else { rows.into_iter().map(|(t, l)| (t * k, l)).collect() }   // slowed / sped up: stretch the timing
}

// ---- roman.js: Hindi / Punjabi / Bengali / Gujarati in Roman letters ---------------------------------------------

const BLOCKS: [u32; 4] = [0x0900, 0x0980, 0x0A00, 0x0A80];

fn cons(o: u32) -> Option<&'static str> {
    Some(match o {
        0x15 => "k", 0x16 => "kh", 0x17 => "g", 0x18 => "gh", 0x19 => "n", 0x1A => "ch", 0x1B => "chh", 0x1C => "j", 0x1D => "jh", 0x1E => "ny",
        0x1F => "t", 0x20 => "th", 0x21 => "d", 0x22 => "dh", 0x23 => "n", 0x24 => "t", 0x25 => "th", 0x26 => "d", 0x27 => "dh", 0x28 => "n", 0x29 => "n",
        0x2A => "p", 0x2B => "ph", 0x2C => "b", 0x2D => "bh", 0x2E => "m", 0x2F => "y", 0x30 => "r", 0x31 => "r", 0x32 => "l", 0x33 => "l", 0x34 => "l",
        0x35 => "v", 0x36 => "sh", 0x37 => "sh", 0x38 => "s", 0x39 => "h", 0x58 => "q", 0x59 => "kh", 0x5A => "gh", 0x5B => "z", 0x5C => "r", 0x5D => "rh", 0x5E => "f", 0x5F => "y",
        _ => return None,
    })
}
fn nukta(c: &str) -> Option<&'static str> {
    Some(match c { "k" => "q", "j" => "z", "ph" => "f", "d" => "r", "dh" => "rh", "g" => "g", "kh" => "kh", _ => return None })
}
fn vowel(o: u32) -> Option<&'static str> {
    Some(match o {
        0x05 => "a", 0x06 => "aa", 0x07 => "i", 0x08 => "ee", 0x09 => "u", 0x0A => "oo", 0x0B => "ri", 0x0C => "li", 0x0D | 0x0E | 0x0F => "e",
        0x10 => "ai", 0x11 | 0x12 | 0x13 => "o", 0x14 => "au",
        _ => return None,
    })
}
fn matra(o: u32) -> Option<&'static str> {
    Some(match o {
        0x3E => "aa", 0x3F => "i", 0x40 => "ee", 0x41 => "u", 0x42 => "oo", 0x43 | 0x44 => "ri", 0x45 | 0x46 | 0x47 => "e",
        0x48 => "ai", 0x49 | 0x4A | 0x4B => "o", 0x4C => "au",
        _ => return None,
    })
}
fn off(ch: char) -> Option<u32> {
    let c = ch as u32;
    BLOCKS.iter().find(|&&b| c >= b && c < b + 0x80).map(|b| c - b)
}
fn is_indic(c: char) -> bool { ('\u{0900}'..='\u{0AFF}').contains(&c) }

#[derive(Default)]
struct Syl { raw: Option<String>, c: Option<String>, v: String, inh: bool, n: bool, dropped: bool }

/// One word: syllables, then Roman. Inherent "a" is dropped at word ends and between voiced syllables.
fn word(w: &[char]) -> String {
    let mut syl: Vec<Syl> = Vec::new();
    let mut double = false;
    let mut i = 0;
    while i < w.len() {
        let o = off(w[i]);
        i += 1;
        let Some(o) = o else { syl.push(Syl { raw: Some(w[i - 1].to_string()), ..Default::default() }); continue };
        if let Some(c0) = cons(o) {
            let mut c = c0.to_string();
            if i < w.len() && off(w[i]) == Some(0x3C) { c = nukta(&c).map(str::to_string).unwrap_or(c); i += 1; }
            if double { c = format!("{}{}", &c[..1], c); double = false; }
            syl.push(Syl { c: Some(c), v: "a".into(), inh: true, ..Default::default() });
            continue;
        }
        let last_has_c = syl.last().is_some_and(|l| l.c.as_deref().is_some_and(|c| !c.is_empty()));
        if o == 0x4D { if last_has_c { let l = syl.last_mut().unwrap(); l.v.clear(); l.inh = false; } continue; }   // virama: no vowel
        if let Some(m) = matra(o) { if last_has_c { let l = syl.last_mut().unwrap(); l.v = m.into(); l.inh = false; } continue; }
        if let Some(v) = vowel(o) { syl.push(Syl { c: Some(String::new()), v: v.into(), ..Default::default() }); continue; }
        if matches!(o, 0x01 | 0x02 | 0x70) { if let Some(l) = syl.last_mut() { l.n = true; } continue; }   // chandrabindu, anusvara / bindi, tippi
        if o == 0x71 { double = true; continue; }   // Gurmukhi addak: doubles the next consonant
        if o == 0x03 { syl.push(Syl { raw: Some("h".into()), ..Default::default() }); continue; }
        if o == 0x64 || o == 0x65 { syl.push(Syl { raw: Some(".".into()), ..Default::default() }); continue; }
        if (0x66..=0x6F).contains(&o) { syl.push(Syl { raw: Some((o - 0x66).to_string()), ..Default::default() }); continue; }
    }
    // schwa deletion: the last one goes (unless the word is a single letter), and a middle one between two voiced syllables
    let cs: Vec<usize> = (0..syl.len()).filter(|&i| syl[i].c.is_some()).collect();
    if cs.len() > 1 && syl[cs[cs.len() - 1]].inh { syl[cs[cs.len() - 1]].v.clear(); }
    for k in 1..cs.len().saturating_sub(1) {
        let (p, s, n) = (cs[k - 1], cs[k], cs[k + 1]);
        let nonempty = |x: &Syl| x.c.as_deref().is_some_and(|c| !c.is_empty());
        if syl[s].inh && nonempty(&syl[s]) && !syl[p].v.is_empty() && !syl[p].dropped && nonempty(&syl[n]) && !syl[n].v.is_empty() {
            syl[s].v.clear();
            syl[s].dropped = true;
        }
    }
    let mut out = String::new();
    for (i, s) in syl.iter().enumerate() {
        if let Some(r) = &s.raw { out += r; continue; }
        let mut v = s.v.as_str();
        let end = !syl[i + 1..].iter().any(|t| t.c.is_some());
        if end && v == "ee" { v = "i"; }   // texting style: "teri", not "teree"
        if end && v == "oo" { v = "u"; }   // "tu", "hu"
        if end && v == "aa" && !s.n { v = "a"; }   // "karna", "baitha" (but "haan")
        out += s.c.as_deref().unwrap_or("");
        out += v;
        if s.n { out.push('n'); }
    }
    out
}

/// A whole line: only words with Indic letters change.
pub fn roman(line: &str) -> String {
    if !line.chars().any(is_indic) { return line.to_string(); }
    let mut out = String::new();
    let mut run: Vec<char> = Vec::new();
    for ch in line.chars() {
        if is_indic(ch) { run.push(ch); } else {
            if !run.is_empty() { out += &word(&run); run.clear(); }
            out.push(ch);
        }
    }
    if !run.is_empty() { out += &word(&run); }
    out.split_whitespace().collect::<Vec<_>>().join(" ")
}

// ---- process + watcher -------------------------------------------------------------------------------------------

#[derive(Default)]
struct State { child: Option<Child>, watch_gen: u64, watching: bool, last: String }
static STATE: LazyLock<Mutex<State>> = LazyLock::new(|| Mutex::new(State::default()));

fn st() -> std::sync::MutexGuard<'static, State> { STATE.lock().unwrap_or_else(|e| e.into_inner()) }

fn watch(dir: PathBuf, gen_id: u64) {
    let (src, out) = (dir.join("media.json"), dir.join("lyrics.txt"));
    loop {
        std::thread::sleep(Duration::from_secs(1));
        if st().watch_gen != gen_id { return; }
        let Some(m) = std::fs::read_to_string(&src).ok().and_then(|s| serde_json::from_str::<Value>(&s).ok()) else { continue };
        let title = m.get("title").and_then(Value::as_str).unwrap_or("");
        if title.is_empty() { continue; }
        let artist = m.get("artist").and_then(Value::as_str).unwrap_or("");
        let song = format!("{title}\u{1}{artist}");
        {
            let mut s = st();
            if s.watch_gen != gen_id { return; }
            if s.last == song { continue; }
            s.last = song.clone();
        }
        let rows = lyrics(title, artist, m.get("len").and_then(Value::as_f64).unwrap_or(0.0));
        let s = st();
        if s.watch_gen != gen_id { return; }
        if s.last != song { continue; }   // skipped again meanwhile
        let mut lines = vec![title.split_whitespace().collect::<Vec<_>>().join(" ")];
        lines.extend(rows.iter().map(|(t, l)| format!("{t:.2}\t{}", roman(l).split_whitespace().collect::<Vec<_>>().join(" "))));
        let _ = std::fs::write(&out, lines.join("\n"));
    }
}

/// Starts the SMTC loop and the lyrics watcher (idempotent).
pub fn start(data: &Path) {
    let mut s = st();
    if !s.watching {
        s.watching = true;
        s.watch_gen += 1;
        let (d, g) = (data.to_path_buf(), s.watch_gen);
        std::thread::spawn(move || watch(d, g));
    }
    if let Some(c) = s.child.as_mut() {
        if matches!(c.try_wait(), Ok(None)) { return; }
        s.child = None;
    }
    use base64::Engine;
    let script = ps_script(&data.join("media.json").to_string_lossy(), &data.join("media-cmd").to_string_lossy(), std::process::id());
    let bytes: Vec<u8> = script.encode_utf16().flat_map(|u| u.to_le_bytes()).collect();
    let mut cmd = Command::new("powershell.exe");
    cmd.args(["-NoProfile", "-NonInteractive", "-EncodedCommand", &base64::engine::general_purpose::STANDARD.encode(bytes)])
        .stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
    #[cfg(windows)]
    { use std::os::windows::process::CommandExt; cmd.creation_flags(0x0800_0000); }
    s.child = cmd.spawn().ok();
}

/// Kills the PowerShell loop, stops the watcher and forgets the last song.
pub fn stop() {
    let mut s = st();
    if let Some(mut c) = s.child.take() { let _ = c.kill(); let _ = c.wait(); }
    s.watch_gen += 1;
    s.watching = false;
    s.last.clear();
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn guess_cases() {
        let g = guess("Daft Punk - Get Lucky (Official Audio) ft. Pharrell", "DaftPunkVEVO");
        assert_eq!((g.0.as_str(), g.1.as_str(), g.2), ("Get Lucky", "Daft Punk", false));
        let g = guess("Blinding Lights", "The Weeknd");
        assert_eq!((g.0.as_str(), g.1.as_str()), ("Blinding Lights", "The Weeknd"));
        let g = guess("Kalyani x Majboor Slowed + Reverb", "Anvi Holic");
        assert_eq!(g.0, "Kalyani");
        assert!(g.2);
        assert_eq!(g.3, vec!["Kalyani", "Majboor"]);
        let g = guess("Tum Hi Ho (Slowed + Reverb) | Lofi", "x");
        assert_eq!(g.0, "Tum Hi Ho");
        assert!(g.2);
    }

    #[test]
    fn lrc() {
        assert_eq!(
            parse_lrc("[00:01.50]Hello\n[01:02.00][00:03.00]Again\n[00:05.00]"),
            vec![(1.5, "Hello".to_string()), (3.0, "Again".to_string()), (5.0, String::new()), (62.0, "Again".to_string())]
        );
    }

    #[test]
    fn roman_words() {
        for (a, b) in [("तेरे", "tere"), ("मैं", "main"), ("करना", "karna"), ("हाँ", "haan"), ("तू", "tu"), ("समझ", "samajh"), ("ਤੇਰੇ", "tere"),
            ("hello दिल", "hello dil"), ("ਤੇਰੇ ਨਾਲ ਮੈਂ ਬੈਠਾ", "tere naal main baitha"), ("ਸੱਚੀ", "sacchi"), ("ਪਿਆਰ", "piaar"),
            ("क़ज़ा फ़िर", "qaza fir"), ("plain  text ", "plain  text "), ("दिल  से", "dil se"), ("आँखें", "aankhen"), ("ज़िंदगी", "zindgi"),
            ("शुक्रिया", "shukriya"), ("१२३", "123"),
            ("सच्ची तू या मैं झूठा, हुन की करना, हाँ हाँ", "sachchi tu ya main jhootha, hun ki karna, haan haan")] {
            assert_eq!(roman(a), b, "{a}");
        }
    }

    #[test]
    fn script_and_encoding() {
        let s = ps_script("C:\\d'x\\media.json", "C:\\d\\media-cmd", 4242);
        assert!(s.starts_with("\n$ErrorActionPreference"));
        assert!(s.contains("$out = 'C:\\d''x\\media.json'; $cmdFile = 'C:\\d\\media-cmd'"));
        assert!(s.contains("Get-Process -Id 4242)"));
        assert!(s.contains("'IAsyncOperation`1'"));
        assert!(!s.contains("__"));
    }
}
