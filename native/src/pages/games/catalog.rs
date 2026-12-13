// Game hub backend, a port of src/games.js: the catalog, what's installed (Steam, Epic, Riot, Start menu /
// Microsoft Store), launching through each game's own launcher, store pages for the rest, and the
// store details (art, description, screenshots) cached a week in ~/.orbit/games-meta.json like the web app.
use serde_json::{Value, json};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

#[derive(Clone, Debug)]
pub(crate) struct Game { pub id: String, pub name: String, pub tag: String, pub installed: bool, pub via: String, pub cover: String }

struct Def {
    id: &'static str, name: &'static str, tag: &'static str,
    steam: u32,                // Steam app id (0 = none)
    epic: &'static str,        // Epic AppName ("" = none)
    epic_like: &'static str,   // or: Epic display name contains this (lowercase)
    slug: &'static str,        // Epic store slug
    riot: &'static str,        // Riot product id
    app: &'static str,         // Start-menu app name (exact, any case)
    ms: &'static str,          // Microsoft Store id
    art: u32,                  // Steam app whose cover art to borrow
    desc: (&'static str, &'static str, &'static [&'static str]), // hand-written (desc, dev, genres)
}
const D: Def = Def { id: "", name: "", tag: "Free", steam: 0, epic: "", epic_like: "", slug: "", riot: "", app: "", ms: "", art: 0, desc: ("", "", &[]) };

const CATALOG: &[Def] = &[
    Def { id: "minecraft", name: "Minecraft", tag: "Your Orbit", ms: "9NXP44L49SHJ", ..D },
    Def { id: "roblox", name: "Roblox", app: "Roblox", ms: "9PMF91N3LZ3M", ..D },
    Def { id: "cs2", name: "Counter-Strike 2", steam: 730, ..D },
    Def { id: "valorant", name: "VALORANT", riot: "valorant", app: "VALORANT", ms: "9NKCCHCFTHV2", ..D },
    Def { id: "fortnite", name: "Fortnite", epic: "Fortnite", slug: "fortnite", ms: "BT5P2X999VH2", ..D },
    Def { id: "lol", name: "League of Legends", riot: "league_of_legends", app: "League of Legends", ms: "9PB301R051CQ", ..D },
    Def { id: "rocketleague", name: "Rocket League", epic: "Sugar", slug: "rocket-league", art: 252950, ..D },
    Def { id: "marvel", name: "Marvel Rivals", steam: 2767030, ..D },
    Def { id: "apex", name: "Apex Legends", steam: 1172470, ..D },
    Def { id: "ow2", name: "Overwatch 2", steam: 2357570, ..D },
    Def { id: "thefinals", name: "THE FINALS", steam: 2073850, ..D },
    Def { id: "deltaforce", name: "Delta Force", steam: 2507950, ..D },
    Def { id: "dota2", name: "Dota 2", steam: 570, ..D },
    Def { id: "pubg", name: "PUBG: BATTLEGROUNDS", steam: 578080, ..D },
    Def { id: "warframe", name: "Warframe", steam: 230410, ..D },
    Def { id: "genshin", name: "Genshin Impact", epic_like: "genshin", slug: "genshin-impact",
        desc: ("An open-world action RPG set in Teyvat. Explore seven nations, switch between a party of four characters with elemental abilities in real-time combat, and play solo or co-op with up to three friends. Free to play, with cross-play on PC, mobile and console.", "HoYoverse", &["Open world", "RPG", "Action"]), ..D },
    Def { id: "r6", name: "Rainbow Six Siege X", steam: 359550, ..D },
    Def { id: "gtav", name: "GTA V Enhanced", tag: "Paid", steam: 3240220, ..D },
];

fn def(id: &str) -> Option<&'static Def> { CATALOG.iter().find(|d| d.id == id) }
fn env(k: &str, or: &str) -> PathBuf { PathBuf::from(std::env::var(k).unwrap_or_else(|_| or.into())) }
fn steam_dir() -> PathBuf { env("ProgramFiles(x86)", "C:\\Program Files (x86)").join("Steam") }
fn program_data() -> PathBuf { env("ProgramData", "C:\\ProgramData") }

/// The quoted value after `"key"` on each line (Valve's VDF/ACF text format).
fn vdf_values<'a>(text: &'a str, key: &str) -> Vec<&'a str> {
    let k = format!("\"{key}\"");
    text.lines().filter_map(|l| {
        let rest = l.trim().strip_prefix(&k)?.trim();
        rest.strip_prefix('"')?.strip_suffix('"')
    }).collect()
}

fn steam_installed() -> HashMap<u32, String> {
    let mut libs = vec![steam_dir()];
    if let Ok(t) = std::fs::read_to_string(steam_dir().join("steamapps\\libraryfolders.vdf")) {
        for p in vdf_values(&t, "path") { let p = PathBuf::from(p.replace("\\\\", "\\")); if !libs.contains(&p) { libs.push(p); } }
    }
    let mut out = HashMap::new();
    for lib in libs {
        let Ok(rd) = std::fs::read_dir(lib.join("steamapps")) else { continue };
        for e in rd.flatten() {
            let n = e.file_name().to_string_lossy().into_owned();
            if !(n.starts_with("appmanifest_") && n.ends_with(".acf")) { continue; }
            let Ok(t) = std::fs::read_to_string(e.path()) else { continue };
            if let (Some(id), Some(name)) = (vdf_values(&t, "appid").first().and_then(|v| v.parse::<u32>().ok()), vdf_values(&t, "name").first()) { out.insert(id, name.to_string()); }
        }
    }
    out
}

struct Epic { app: String, name: String }
fn epic_installed() -> Vec<Epic> {
    let Ok(rd) = std::fs::read_dir(program_data().join("Epic\\EpicGamesLauncher\\Data\\Manifests")) else { return vec![] };
    rd.flatten().filter(|e| e.path().extension().is_some_and(|x| x == "item")).filter_map(|e| {
        let j: Value = serde_json::from_str(&std::fs::read_to_string(e.path()).ok()?).ok()?;
        Some(Epic { app: j["AppName"].as_str()?.into(), name: j["DisplayName"].as_str().unwrap_or("").into() })
    }).collect()
}
fn epic_match(d: &Def, e: &Epic) -> bool { if d.epic_like.is_empty() { !d.epic.is_empty() && e.app == d.epic } else { e.name.to_lowercase().contains(d.epic_like) } }

fn riot_client() -> Option<PathBuf> {
    let j: Value = serde_json::from_str(&std::fs::read_to_string(program_data().join("Riot Games\\RiotClientInstalls.json")).ok()?).ok()?;
    let p = PathBuf::from(j["rc_default"].as_str().or(j["rc_live"].as_str())?);
    p.exists().then_some(p)
}
fn riot_has(product: &str) -> bool { program_data().join(format!("Riot Games\\Metadata\\{product}.live\\{product}.live.product_settings.yaml")).exists() }

fn hidden(cmd: &mut std::process::Command) -> &mut std::process::Command { use std::os::windows::process::CommandExt; cmd.creation_flags(0x0800_0000) }

/// Start-menu apps (Microsoft Store games included): (name, AppID), cached a minute.
fn start_apps() -> Vec<(String, String)> {
    static CACHE: Mutex<Option<(Instant, Vec<(String, String)>)>> = Mutex::new(None);
    if let Some((at, v)) = CACHE.lock().unwrap().as_ref() { if at.elapsed() < Duration::from_secs(60) { return v.clone(); } }
    let ps = env("SystemRoot", "C:\\Windows").join("System32\\WindowsPowerShell\\v1.0\\powershell.exe");
    let out = hidden(std::process::Command::new(ps).args(["-NoProfile", "-NonInteractive", "-Command", "Get-StartApps | ForEach-Object { \"$($_.Name)`t$($_.AppID)\" }"])).output();
    let v: Vec<(String, String)> = out.map(|o| String::from_utf8_lossy(&o.stdout).lines().filter_map(|l| { let (a, b) = l.trim().split_once('\t')?; (!b.is_empty()).then(|| (a.to_string(), b.to_string())) }).collect()).unwrap_or_default();
    *CACHE.lock().unwrap() = Some((Instant::now(), v.clone()));
    v
}
fn find_app(name: &str) -> Option<(String, String)> { if name.is_empty() { return None; } start_apps().into_iter().find(|(n, _)| n.eq_ignore_ascii_case(name)) }

struct Launchers { steam: bool, epic: bool, riot: bool }
fn launchers() -> Launchers {
    Launchers {
        steam: steam_dir().join("steam.exe").exists(),
        epic: Path::new("C:\\Program Files\\Epic Games\\Launcher\\Portal\\Binaries\\Win64\\EpicGamesLauncher.exe").exists()
            || env("ProgramFiles(x86)", "C:\\Program Files (x86)").join("Epic Games\\Launcher\\Portal\\Binaries\\Win64\\EpicGamesLauncher.exe").exists(),
        riot: riot_client().is_some(),
    }
}

fn steam_cover(id: u32) -> String { format!("https://cdn.cloudflare.steamstatic.com/steam/apps/{id}/library_600x900.jpg") }

/// Everything for the hub: the catalog (installed or not) plus other installed Steam / Epic games.
pub(crate) fn list(data: &Path) -> Vec<Game> {
    // official Store posters for the non-Steam games: fetched once a week, never waited on longer than 5 s
    let (tx, rx) = std::sync::mpsc::channel();
    let stale: Vec<&Def> = CATALOG.iter().filter(|d| !d.ms.is_empty() && !fresh(data, d.id)).collect();
    for d in &stale { let (tx, data) = (tx.clone(), data.to_path_buf()); let id = d.id; std::thread::spawn(move || { meta(&data, id); let _ = tx.send(()); }); }
    let until = Instant::now() + Duration::from_secs(5);
    for _ in 0..stale.len() { if rx.recv_timeout(until.saturating_duration_since(Instant::now())).is_err() { break; } }

    let (steam, epic, have) = (steam_installed(), epic_installed(), launchers());
    let cache = meta_cache(data).lock().unwrap().clone();
    let mut out: Vec<Game> = CATALOG.iter().map(|d| {
        let (mut installed, mut via) = (false, String::new());
        if d.id == "minecraft" { installed = true; via = "Orbit".into(); }
        else if d.steam > 0 { installed = steam.contains_key(&d.steam); via = "Steam".into(); }
        else if !d.epic.is_empty() || !d.epic_like.is_empty() { installed = epic.iter().any(|e| epic_match(d, e)); via = "Epic".into(); }
        else if !d.riot.is_empty() { installed = riot_has(d.riot) && have.riot; via = "Riot".into(); }
        if d.id == "roblox" { via = "Roblox".into(); }
        if !installed { if let Some((_, aid)) = find_app(d.app) { installed = true; via = if aid.contains('!') { "Microsoft Store".into() } else if via.is_empty() { "Installed".into() } else { via }; } }
        let art = if d.steam > 0 { d.steam } else { d.art };
        let cover = if art > 0 { steam_cover(art) } else { cache[d.id]["cover"].as_str().unwrap_or("").to_string() };
        Game { id: d.id.into(), name: d.name.into(), tag: d.tag.into(), installed, via, cover }
    }).collect();
    let skip = ["redistributable", "wallpaper engine", "soundpad", "proton", "steamvr", "sdk", "server"];
    let mut extra: Vec<(&u32, &String)> = steam.iter().filter(|(id, n)| !CATALOG.iter().any(|d| d.steam == **id) && !skip.iter().any(|s| n.to_lowercase().contains(s))).collect();
    extra.sort_by(|a, b| a.1.cmp(b.1));
    for (id, name) in extra { out.push(Game { id: format!("steam:{id}"), name: name.clone(), tag: "Yours".into(), installed: true, via: "Steam".into(), cover: steam_cover(*id) }); }
    let skip_epic = ["unreal engine", "quixel", "bridge", "plugin", " fab", "fab "];
    for e in &epic {
        if CATALOG.iter().any(|d| epic_match(d, e)) || skip_epic.iter().any(|s| format!(" {} ", e.name.to_lowercase()).contains(s)) { continue; }
        out.push(Game { id: format!("epic:{}", e.app), name: e.name.replace(['®', '™'], ""), tag: "Yours".into(), installed: true, via: "Epic".into(), cover: String::new() });
    }
    out
}

// ---------- opening things

#[link(name = "shell32", kind = "raw-dylib")]
unsafe extern "system" { fn ShellExecuteW(h: *mut std::ffi::c_void, op: *const u16, file: *const u16, params: *const u16, dir: *const u16, show: i32) -> isize; }
fn w(s: &str) -> Vec<u16> { s.encode_utf16().chain([0]).collect() }
/// Opens a URL / protocol link (steam://, com.epicgames.launcher://, https://) with its registered app.
pub(crate) fn open_url(url: &str) -> Result<(), String> {
    let r = unsafe { ShellExecuteW(std::ptr::null_mut(), w("open").as_ptr(), w(url).as_ptr(), std::ptr::null(), std::ptr::null(), 1) };
    if r > 32 { Ok(()) } else { Err(format!("Windows could not open {url} (error {r}).")) }
}

/// Starts an installed game, or opens where to get it. Returns what happened, for the status line:
/// "launching" | "store" | "orbit". Runs on a worker thread (the Start-menu lookup takes a moment).
pub(crate) fn launch(data: &Path, id: &str) -> Result<&'static str, String> {
    if let Some(app) = id.strip_prefix("steam:") { open_url(&format!("steam://rungameid/{app}"))?; return Ok("launching"); }
    if let Some(app) = id.strip_prefix("epic:") { open_url(&format!("com.epicgames.launcher://apps/{}?action=launch&silent=true", crate::net::enc(app)))?; return Ok("launching"); }
    let d = def(id).ok_or("Unknown game")?;
    if d.id == "minecraft" { return Ok("orbit"); }
    let me = list(data).into_iter().find(|g| g.id == id);
    let have = launchers();
    if me.is_some_and(|g| g.installed) {
        if d.steam > 0 { open_url(&format!("steam://rungameid/{}", d.steam))?; return Ok("launching"); }
        if !d.epic.is_empty() || !d.epic_like.is_empty() {
            let app = epic_installed().into_iter().find(|e| epic_match(d, e)).map(|e| e.app).unwrap_or(d.epic.into());
            open_url(&format!("com.epicgames.launcher://apps/{}?action=launch&silent=true", crate::net::enc(&app)))?;
            return Ok("launching");
        }
        // ponytail: Riot Client opens with its window showing; the web build also hid it while the game loads.
        if !d.riot.is_empty() { if let Some(rc) = riot_client() { riot(&rc, d.riot)?; return Ok("launching"); } }
        if let Some((_, aid)) = find_app(d.app) { hidden(std::process::Command::new("explorer.exe").arg(format!("shell:AppsFolder\\{aid}"))).spawn().map_err(|e| e.to_string())?; return Ok("launching"); }
    }
    // not installed: the store's install page (its app when that launcher is here, else the official website)
    let url = if d.steam > 0 { if have.steam { format!("steam://install/{}", d.steam) } else { format!("https://store.steampowered.com/app/{}", d.steam) } }
        else if !d.slug.is_empty() { if have.epic { format!("com.epicgames.launcher://store/p/{}", d.slug) } else { format!("https://store.epicgames.com/p/{}", d.slug) } }
        else if !d.riot.is_empty() {
            if let Some(rc) = riot_client() { riot(&rc, d.riot)?; return Ok("store"); }
            if d.riot == "valorant" { "https://playvalorant.com/download/".into() } else { "https://signup.leagueoflegends.com/en-us/signup/redownload".into() }
        }
        else if !d.ms.is_empty() { format!("ms-windows-store://pdp/?ProductId={}", d.ms) }
        else { return Err("No way to get this one yet.".into()) };
    open_url(&url)?;
    Ok("store")
}
fn riot(rc: &Path, product: &str) -> Result<(), String> {
    hidden(std::process::Command::new(rc).args([format!("--launch-product={product}"), "--launch-patchline=live".into()])).spawn().map(|_| ()).map_err(|e| e.to_string())
}

// ---------- details: art, description, screenshots (Steam store / Microsoft Store), cached a week

fn meta_file(data: &Path) -> PathBuf { data.join("games-meta.json") }
fn meta_cache(data: &Path) -> &'static Mutex<Value> {
    static C: OnceLock<Mutex<Value>> = OnceLock::new();
    C.get_or_init(|| Mutex::new(std::fs::read_to_string(meta_file(data)).ok().and_then(|t| serde_json::from_str(&t).ok()).filter(Value::is_object).unwrap_or(json!({}))))
}
fn now_ms() -> i64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0) }
fn fresh(data: &Path, id: &str) -> bool { meta_cache(data).lock().unwrap()[id]["at"].as_i64().is_some_and(|at| now_ms() - at < 7 * 86_400_000) }

/// Strips store HTML down to text with line breaks.
pub(crate) fn strip(h: &str) -> String {
    let mut s = h.replace("<br>", "\n").replace("<br/>", "\n").replace("<br />", "\n");
    for t in ["</p>", "</li>", "</h1>", "</h2>", "</h3>"] { s = s.replace(t, "\n"); }
    let mut out = String::with_capacity(s.len());
    let mut tag = false;
    for c in s.chars() { match c { '<' => tag = true, '>' if tag => tag = false, _ if !tag => out.push(c), _ => {} } }
    let out = out.replace("&quot;", "\"").replace("&amp;", "&").replace("&#39;", "'").replace("&nbsp;", " ").replace('\r', "");
    let mut res = String::new();
    let mut blank = 0;
    for l in out.lines() { if l.trim().is_empty() { blank += 1; if blank == 1 && !res.is_empty() { res.push('\n'); } } else { blank = 0; res.push_str(l.trim_end()); res.push('\n'); } }
    res.trim().to_string()
}
fn trunc(s: String, n: usize) -> String { s.chars().take(n).collect() }

fn ms_meta(id: &str) -> Option<Value> {
    let r = crate::net::get_json(&format!("https://displaycatalog.mp.microsoft.com/v7.0/products?bigIds={id}&market=US&languages=en-US")).ok()?;
    let p = &r["Products"][0];
    let lp = &p["LocalizedProperties"][0];
    let img = |u: &str, w: u32| if u.is_empty() { String::new() } else { format!("{}{u}?w={w}&q=90", if u.starts_with("//") { "https:" } else { "" }) };
    let pick = |k: &str| { let mut v: Vec<&Value> = lp["Images"].as_array().map(|a| a.iter().filter(|i| i["ImagePurpose"] == k).collect()).unwrap_or_default(); v.sort_by_key(|i| -i["Width"].as_i64().unwrap_or(0)); v };
    let uri = |v: Vec<&Value>| v.first().and_then(|i| i["Uri"].as_str()).unwrap_or("").to_string();
    let hero = [pick("SuperHeroArt"), pick("TitledHeroArt"), pick("Screenshot")].into_iter().map(uri).find(|u| !u.is_empty()).unwrap_or_default();
    let poster = { let a = uri(pick("Poster")); if a.is_empty() { uri(pick("BoxArt")) } else { a } };
    let shots: Vec<String> = pick("Screenshot").iter().take(8).filter_map(|i| i["Uri"].as_str()).map(|u| img(u, 900)).collect();
    let desc = lp["ProductDescription"].as_str().or(lp["ShortDescription"].as_str()).unwrap_or("");
    let dev = lp["DeveloperName"].as_str().filter(|s| !s.is_empty()).or(lp["PublisherName"].as_str()).unwrap_or("");
    let genres: Vec<&str> = p["Properties"]["Categories"].as_array().map(|a| a.iter().filter_map(Value::as_str).filter(|c| !["other", "tools", "music"].contains(&c.to_lowercase().as_str())).take(4).collect()).unwrap_or_default();
    Some(json!({ "cover": img(&poster, 600), "hero": img(&hero, 1600), "shots": shots, "desc": trunc(strip(desc), 2500), "dev": dev, "genres": genres }))
}
fn steam_meta(appid: u32) -> Option<Value> {
    let r = crate::net::get_json(&format!("https://store.steampowered.com/api/appdetails?appids={appid}&l=english")).ok()?;
    let d = &r[appid.to_string()]["data"];
    if !d.is_object() { return None; }
    let shots: Vec<&str> = d["screenshots"].as_array().map(|a| a.iter().take(8).filter_map(|s| s["path_full"].as_str()).collect()).unwrap_or_default();
    let price = if d["is_free"] == true { "Free to play".to_string() } else { d["price_overview"]["final_formatted"].as_str().unwrap_or("").to_string() };
    Some(json!({ "cover": steam_cover(appid), "hero": shots.first().copied().or(d["header_image"].as_str()).unwrap_or(""), "shots": shots,
        "short": strip(d["short_description"].as_str().unwrap_or("")), "desc": trunc(strip(d["about_the_game"].as_str().unwrap_or("")), 2500),
        "dev": d["developers"].as_array().map(|a| a.iter().filter_map(Value::as_str).collect::<Vec<_>>().join(", ")).unwrap_or_default(),
        "genres": d["genres"].as_array().map(|a| a.iter().filter_map(|g| g["description"].as_str()).take(4).collect::<Vec<_>>()).unwrap_or_default(),
        "released": d["release_date"]["date"].as_str().unwrap_or(""), "price": price }))
}

/// Store details for a game (cached a week; the same file and shape as the web app's games-meta.json).
pub(crate) fn meta(data: &Path, id: &str) -> Option<Value> {
    if fresh(data, id) { return Some(meta_cache(data).lock().unwrap()[id].clone()); }
    let d = def(id);
    let mut m = if let Some(app) = id.strip_prefix("steam:") { app.parse().ok().and_then(steam_meta) }
        else if let Some(d) = d.filter(|d| !d.ms.is_empty()) { ms_meta(d.ms) }
        else if let Some(d) = d.filter(|d| d.steam > 0 || d.art > 0) { steam_meta(if d.steam > 0 { d.steam } else { d.art }) }
        else { None };
    if let Some(d) = d.filter(|d| !d.desc.0.is_empty()) {
        let mut v = m.unwrap_or(json!({}));
        v["desc"] = d.desc.0.into(); v["dev"] = d.desc.1.into(); v["genres"] = json!(d.desc.2);
        m = Some(v);
    }
    let mut m = match m { Some(m) => m, None => { let c = meta_cache(data).lock().unwrap()[id].clone(); return c.is_object().then_some(c); } };
    m["at"] = now_ms().into();
    let snapshot = { let mut c = meta_cache(data).lock().unwrap(); c[id] = m.clone(); c.to_string() };
    let _ = std::fs::write(meta_file(data), snapshot);
    Some(m)
}

#[cfg(test)]
mod tests {
    #[test]
    fn vdf() {
        let t = "\"AppState\"\n{\n\t\"appid\"\t\t\"730\"\n\t\"name\"\t\t\"Counter-Strike 2\"\n}";
        assert_eq!(super::vdf_values(t, "appid"), ["730"]);
        assert_eq!(super::vdf_values(t, "name"), ["Counter-Strike 2"]);
    }
    #[test]
    fn strip_html() { assert_eq!(super::strip("<p>Hi &amp; bye</p><br><b>x</b>"), "Hi & bye\n\nx"); }
}
