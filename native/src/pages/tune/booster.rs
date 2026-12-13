// Game booster: background apps using RAM, CPU or GPU, and closing only the ones the player ticks. Port of src/booster.js.
// Windows, security software, drivers, audio, anti-cheat, Orbit and the game are never offered.
use super::sh;
use serde_json::Value;

const PROTECTED: &[&str] = &["system", "idle", "registry", "smss", "csrss", "wininit", "winlogon", "services", "lsass", "lsaiso", "svchost", "dwm", "explorer", "orbit", "orbitnative", "orbit native", "claude",
    "fontdrvhost", "sihost", "ctfmon", "runtimebroker", "searchhost", "searchindexer", "startmenuexperiencehost", "shellexperiencehost",
    "textinputhost", "conhost", "dllhost", "audiodg", "spoolsv", "taskhostw", "taskmgr", "wmiprvse", "sgrmbroker", "wudfhost",
    "memcompression", "secure system", "securityhealthservice", "securityhealthsystray", "msmpeng", "nissrv", "mpdefendercoreservice",
    "smartscreen", "microsoftsecurityapp", "applicationframehost", "systemsettings", "lockapp", "useroobebroker", "backgroundtaskhost", "widgets", "phoneexperiencehost",
    "crossdeviceservice", "unsecapp", "dashost", "wlanext", "igfxem", "rtkaudiouniversalservice", "rtkauduservice64", "nvcontainer",
    "amdrsserv", "amdrssrcext", "atieclxx", "atiesrxx", "amdfendrsr", "amdfendr", "amdow", "radeonsoftware", "cncmd",
    "orbit", "javaw", "java", "electron", "node", "claude", "powershell", "pwsh", "cmd", "windowsterminal", "openconsole"];
const PROTECTED_PREFIX: &[&str] = &["norton", "ns", "nll", "symantec", "gen", "avast", "avg", "mcafee", "bitdefender", "kaspersky", "eset", "malwarebytes",
    "riot client", "riotclient", "vgc", "vgtray", "vgk", "easyanticheat", "eacservice", "beservice", "battleye", "bedaisy", "ace-", "sgua", "crossfire"];
pub fn protected(n: &str) -> bool { PROTECTED.contains(&n) || PROTECTED_PREFIX.iter().any(|p| n.starts_with(p)) }

const RECOMMENDED: &[(&str, &str)] = &[
    ("ollama", "Local AI models: can hold gigabytes of RAM and VRAM."), ("ollama app", "Local AI models: can hold gigabytes of RAM and VRAM."),
    ("overwolf", "Injects an overlay into games; caused freezes on this setup."), ("owbrowser", "Overwolf overlay."),
    ("lunar client", "Its Overwolf host injects into every Minecraft, Orbit's included."),
    ("rainmeter", "Desktop widgets redrawing all the time."), ("lgosc", "Monitor helper that hooks the mouse."), ("onscreencontrol", "Monitor helper that hooks the mouse."),
    ("onedrive", "Syncs files in the background (disk and network)."), ("teams", "Heavy chat app."), ("ms-teams", "Heavy chat app."),
    ("epicgameslauncher", "Game launcher, idle but heavy."), ("steamwebhelper", "Steam's built-in browser."), ("gamebar", "Xbox Game Bar."),
    ("robloxplayerbeta", "Another game."), ("robloxcrashhandler", "Roblox helper."), ("oscapplicationmanager", "LG OnScreen Control: hooks the mouse."),
    ("eosoverlayrenderer", "Epic overlay: hooks into games."), ("epiconlineservicesuserhelper", "Epic background helper."), ("adobe", "Adobe background services."), ("creative_cloud", "Adobe background services."),
];
const KEEP: &[&str] = &["discord", "brave", "chrome", "msedge", "firefox", "opera", "spotify", "obs64", "playitd", "playit", "steam", "medal", "clutch"];
const PERIPHERAL: &[&str] = &["razer", "rzsynapse", "lghub", "logi", "steelseries", "corsair", "icue", "wooting", "glorious", "vxe", "atk", "mchose", "pulsar", "lamzu", "zowie", "endgame", "finalmouse", "hyperx", "ngenuity", "jabra", "roccat", "swarm", "armourycrate"];

#[derive(Clone, Debug, Default)]
pub struct App { pub name: String, pub title: String, pub ram_mb: f64, pub cpu: f64, pub gpu: f64, pub why: String, pub recommended: bool }

/// Lists background apps (read-only, ~2 s: samples CPU over 1.5 s). Run on a thread.
pub fn scan() -> Vec<App> {
    let out = sh::ps(r#"
    $me = (Get-Process -Id $PID).SessionId
    $a = @{}; Get-Process | Where-Object { $_.SessionId -eq $me } | ForEach-Object { $a[$_.Id] = $_.TotalProcessorTime.TotalMilliseconds }
    Start-Sleep -Milliseconds 1500
    $gpu = @{}
    try { (Get-Counter '\GPU Engine(*)\Utilization Percentage' -ErrorAction Stop).CounterSamples | ForEach-Object { if ($_.InstanceName -match 'pid_(\d+)_') { $gpu[[int]$matches[1]] += $_.CookedValue } } } catch {}
    $cores = [Environment]::ProcessorCount
    Get-Process | Where-Object { $_.SessionId -eq $me } | ForEach-Object {
      $cpu = if ($a.ContainsKey($_.Id)) { ($_.TotalProcessorTime.TotalMilliseconds - $a[$_.Id]) / 15 / $cores } else { 0 }
      [pscustomobject]@{ n = $_.ProcessName; t = $_.MainWindowTitle; w = [bool]$_.MainWindowHandle.ToInt64(); d = $_.Description; r = [math]::Round($_.WorkingSet64 / 1MB); c = [math]::Round($cpu, 1); g = [math]::Round([double]$gpu[$_.Id], 1) }
    } | ConvertTo-Json -Compress"#);
    let rows: Value = serde_json::from_str(out.trim()).unwrap_or(Value::Null);
    let rows = match rows { Value::Array(a) => a, Value::Null => vec![], v => vec![v] };
    let mut groups: Vec<(String, App, bool)> = vec![];
    for r in rows {
        let name = r["n"].as_str().unwrap_or("").to_string();
        let key = name.to_lowercase();
        if key.is_empty() || protected(&key) { continue; }
        let i = match groups.iter().position(|g| g.0 == key) { Some(i) => i, None => { groups.push((key.clone(), App { name, ..Default::default() }, false)); groups.len() - 1 } };
        let g = &mut groups[i];
        g.1.ram_mb += r["r"].as_f64().unwrap_or(0.0);
        g.1.cpu += r["c"].as_f64().unwrap_or(0.0);
        g.1.gpu += r["g"].as_f64().unwrap_or(0.0);
        g.2 |= r["w"] == true;
        if g.1.title.is_empty() { g.1.title = r["d"].as_str().filter(|s| !s.is_empty()).or(r["t"].as_str()).unwrap_or("").to_string(); }
    }
    let mut list: Vec<App> = groups.into_iter().filter_map(|(key, mut g, window)| {
        let known = RECOMMENDED.iter().find(|(k, _)| key == *k || key.starts_with(k)).map(|(_, w)| *w);
        if known.is_none() && g.ram_mb < 25.0 && g.cpu < 0.3 && g.gpu < 0.3 { return None; }
        let peripheral = PERIPHERAL.iter().any(|p| key.starts_with(p));
        let keep = KEEP.iter().any(|p| key.starts_with(p));
        let hidden_heavy = !window && (g.ram_mb >= 150.0 || g.cpu >= 2.0 || g.gpu >= 2.0);
        g.why = if peripheral { "Mouse/keyboard software: closing it can reset your DPI, polling rate or lighting.".into() } else { known.map(str::to_string).unwrap_or_else(|| if window { "Open app.".into() } else { "Runs in the background.".into() }) };
        g.recommended = !peripheral && !keep && (known.is_some() || hidden_heavy);
        Some(g)
    }).collect();
    let cost = |x: &App| x.ram_mb + x.cpu * 50.0 + x.gpu * 50.0;
    list.sort_by(|a, b| b.recommended.cmp(&a.recommended).then(cost(b).total_cmp(&cost(a))));
    list.truncate(30);
    list
}

/// Closes the named apps: politely, then by force after 3 s. KILLS PROCESSES: only from a Close button.
pub fn close(names: &[String], before: &[App]) -> (Vec<String>, f64) {
    let safe: Vec<String> = names.iter().filter(|n| !n.is_empty() && n.chars().all(|c| c.is_alphanumeric() || " _.()+-".contains(c)) && !protected(&n.to_lowercase())).cloned().collect();
    if safe.is_empty() { return (vec![], 0.0); }
    let list = safe.iter().map(|n| sh::q(n)).collect::<Vec<_>>().join(",");
    sh::ps(&format!("foreach ($n in @({list})) {{ Get-Process -Name $n -ErrorAction SilentlyContinue | ForEach-Object {{ [void]$_.CloseMainWindow() }} }}
    Start-Sleep -Seconds 3
    foreach ($n in @({list})) {{ Get-Process -Name $n -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue }}"));
    let freed = before.iter().filter(|b| safe.contains(&b.name)).map(|b| b.ram_mb).sum();
    (safe, freed)
}

#[cfg(test)]
mod tests {
    #[test]
    fn never_offers_the_os_or_anticheat() {
        assert!(super::protected("svchost") && super::protected("vgc") && super::protected("javaw") && super::protected("nortonsecurity"));
        assert!(!super::protected("discord"));
    }
}
