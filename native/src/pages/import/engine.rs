// Import from another launcher: finds Lunar, Feather, vanilla .minecraft, Modrinth App, CurseForge and
// Prism/PolyMC/MultiMC setups (read-only), plans what would come over, and copies it into Orbit's instance.
// Data safety: the source is only ever read; anything in Orbit that gets replaced is moved to
// <backups>/<time>/ first; mods swap in from a staging folder; worlds/packs land via a temp name + rename.
use crate::{mods, modcheck};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};

pub const CATS: [&str; 5] = ["Mods", "Worlds", "Resource packs", "Shaders", "Settings"];
pub const MODS: usize = 0;
pub const WORLDS: usize = 1;
pub const PACKS: usize = 2;
pub const SHADERS: usize = 3;
pub const SETTINGS: usize = 4;

/// One launcher profile/instance found on disk.
#[derive(Clone, Debug, PartialEq)]
pub struct Source {
    pub launcher: &'static str,
    pub profile: String,
    pub mc: String,               // Minecraft version ("" = unknown / mixed)
    pub mods_dir: Option<PathBuf>,
    pub game_dirs: Vec<PathBuf>,  // searched in order for saves, packs, shaders, options, servers, config
}

/// Where the import goes. `mc_dir` = the .minecraft whose saves/packs/shaders the instance may junction to;
/// `link` = keep those junctions up (Orbit's own instance only).
#[derive(Clone, Debug)]
pub struct Target { pub instance: PathBuf, pub backups: PathBuf, pub mc: String, pub mc_dir: Option<PathBuf>, pub link: bool }

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Have { New, Replace, Already, Unfit }

#[derive(Clone, Debug)]
pub struct Item {
    pub src: PathBuf,
    pub dest: String,    // file/folder name (or relative path for config) in the target
    pub bytes: u64,
    pub have: Have,
    pub why: String,     // shown next to it: "replaces 1.2", "needs Minecraft 1.20", "as Foo (Lunar)"
    pub replaces: Option<String>, // mods: the older jar in Orbit that moves to the backup
}

pub type Plan = [Vec<Item>; 5];

// ---------------------------------------------------------------- detection

fn dirs(p: &Path) -> Vec<PathBuf> {
    let mut v: Vec<PathBuf> = fs::read_dir(p).into_iter().flatten().flatten().filter(|e| e.file_type().is_ok_and(|t| t.is_dir())).map(|e| e.path()).collect();
    v.sort();
    v
}
fn name_of(p: &Path) -> String { p.file_name().unwrap_or_default().to_string_lossy().into_owned() }
fn read_json(p: &Path) -> Option<serde_json::Value> { serde_json::from_str(fs::read_to_string(p).ok()?.trim_start_matches('\u{feff}')).ok() }
fn has_jars(d: &Path) -> bool { fs::read_dir(d).into_iter().flatten().flatten().any(|e| e.file_name().to_string_lossy().to_lowercase().ends_with(".jar")) }

/// Minecraft version from fabric-api's file name (fabric-api-0.141.6+1.21.11.jar), for launchers that don't say.
fn infer_mc(mods_dir: &Path) -> String {
    fs::read_dir(mods_dir).into_iter().flatten().flatten().map(|e| e.file_name().to_string_lossy().into_owned())
        .find(|n| n.starts_with("fabric-api-") && n.ends_with(".jar") && n.contains('+'))
        .map(|n| n.trim_end_matches(".jar").rsplit('+').next().unwrap_or("").to_string()).unwrap_or_default()
}

/// Every setup on this PC, best first is up to the caller. `home` = %USERPROFILE% (tests pass a fake one).
/// Roaming is resolved from `home`, not %APPDATA% (Claude's MSIX container redirects that).
pub fn detect(home: &Path) -> Vec<Source> {
    let roaming = home.join("AppData\\Roaming");
    let dot_mc = roaming.join(".minecraft");
    let mut out = vec![];
    // Lunar: .lunarclient/profiles/<profile>/mods/fabric-<mc>/; the game dir is in settings/launcher.json (usually .minecraft).
    let lunar = home.join(".lunarclient");
    let lunar_game = read_json(&lunar.join("settings\\launcher.json")).and_then(|j| j["settings"]["gameDirectory"].as_str().map(PathBuf::from))
        .filter(|p| p.is_dir()).unwrap_or_else(|| dot_mc.clone());
    for prof in dirs(&lunar.join("profiles")) {
        for m in dirs(&prof.join("mods")) {
            let n = name_of(&m);
            let Some(mc) = n.strip_prefix("fabric-") else { continue };
            if !has_jars(&m) { continue; }
            out.push(Source { launcher: "Lunar", profile: name_of(&prof), mc: mc.to_string(), mods_dir: Some(m), game_dirs: vec![prof.clone(), lunar_game.clone()] });
        }
    }
    // Feather: %APPDATA%/.feather/user-mods/<mc>-fabric/ (its own mods), game dir .minecraft (Feather's settings live in .minecraft/feather).
    for m in dirs(&roaming.join(".feather\\user-mods")) {
        let n = name_of(&m);
        let mc = n.split('-').next().unwrap_or("").to_string();
        if !has_jars(&m) { continue; }
        out.push(Source { launcher: "Feather", profile: n.clone(), mc, mods_dir: Some(m), game_dirs: vec![dot_mc.clone()] });
    }
    // The vanilla launcher's .minecraft (its mods folder if Fabric was installed by hand).
    if dot_mc.join("saves").is_dir() || dot_mc.join("options.txt").is_file() {
        let md = dot_mc.join("mods");
        out.push(Source { launcher: "Minecraft", profile: ".minecraft".into(), mc: infer_mc(&md), mods_dir: md.is_dir().then_some(md), game_dirs: vec![dot_mc.clone()] });
    }
    // Modrinth App (and its old name, Theseus): profiles/<name>/ is the game dir.
    for root in [roaming.join("ModrinthApp\\profiles"), roaming.join("com.modrinth.theseus\\profiles")] {
        for p in dirs(&root) {
            let mc = read_json(&p.join("profile.json")).and_then(|j| j["metadata"]["game_version"].as_str().map(str::to_string)).unwrap_or_else(|| infer_mc(&p.join("mods")));
            out.push(Source { launcher: "Modrinth", profile: name_of(&p), mc, mods_dir: Some(p.join("mods")).filter(|d| d.is_dir()), game_dirs: vec![p] });
        }
    }
    // CurseForge: ~/curseforge/minecraft/Instances/<name>/ with minecraftinstance.json.
    for p in dirs(&home.join("curseforge\\minecraft\\Instances")) {
        let j = read_json(&p.join("minecraftinstance.json"));
        let mc = j.as_ref().and_then(|j| j["gameVersion"].as_str().or(j["baseModLoader"]["minecraftVersion"].as_str()).map(str::to_string)).unwrap_or_else(|| infer_mc(&p.join("mods")));
        let name = j.as_ref().and_then(|j| j["name"].as_str().map(str::to_string)).unwrap_or_else(|| name_of(&p));
        out.push(Source { launcher: "CurseForge", profile: name, mc, mods_dir: Some(p.join("mods")).filter(|d| d.is_dir()), game_dirs: vec![p] });
    }
    // Prism / PolyMC / MultiMC: instances/<id>/{.minecraft|minecraft}/, version in mmc-pack.json, name in instance.cfg.
    for (label, root) in [("Prism", roaming.join("PrismLauncher\\instances")), ("PolyMC", roaming.join("PolyMC\\instances")), ("MultiMC", roaming.join("MultiMC\\instances"))] {
        for p in dirs(&root) {
            let Some(game) = [p.join(".minecraft"), p.join("minecraft")].into_iter().find(|d| d.is_dir()) else { continue };
            let mc = read_json(&p.join("mmc-pack.json")).and_then(|j| j["components"].as_array()?.iter().find(|c| c["uid"] == "net.minecraft")?["version"].as_str().map(str::to_string))
                .unwrap_or_else(|| infer_mc(&game.join("mods")));
            let name = fs::read_to_string(p.join("instance.cfg")).ok().and_then(|t| t.lines().find_map(|l| l.strip_prefix("name=").map(str::to_string))).unwrap_or_else(|| name_of(&p));
            out.push(Source { launcher: label, profile: name, mc, mods_dir: Some(game.join("mods")).filter(|d| d.is_dir()), game_dirs: vec![game] });
        }
    }
    out
}

// ---------------------------------------------------------------- planning

fn same_path(a: &Path, b: &Path) -> bool {
    match (fs::canonicalize(a), fs::canonicalize(b)) { (Ok(x), Ok(y)) => x == y, _ => false }
}

/// Size of a file or folder (links/junctions inside are not followed; a world's session.lock doesn't count).
pub fn size_of(p: &Path) -> u64 {
    let Ok(m) = fs::symlink_metadata(p) else { return 0 };
    if m.is_file() { return m.len(); }
    if !m.is_dir() { return 0; }
    fs::read_dir(p).into_iter().flatten().flatten().filter(|e| e.file_name() != "session.lock").map(|e| size_of(&e.path())).sum()
}

fn files_equal(a: &Path, b: &Path) -> bool {
    use std::io::Read;
    let (Ok(ma), Ok(mb)) = (fs::metadata(a), fs::metadata(b)) else { return false };
    if ma.len() != mb.len() { return false; }
    let (Ok(mut fa), Ok(mut fb)) = (fs::File::open(a), fs::File::open(b)) else { return false };
    let (mut x, mut y) = (vec![0u8; 1 << 16], vec![0u8; 1 << 16]);
    loop {
        let n = match fa.read(&mut x) { Ok(n) => n, Err(_) => return false };
        if n == 0 { return true; }
        if fb.read_exact(&mut y[..n]).is_err() || x[..n] != y[..n] { return false; }
    }
}

/// `<name> (<label>)`, then `<name> (<label> 2)`... until free in `dir`.
pub fn free_name(dir: &Path, name: &str, label: &str) -> String {
    let mut n = format!("{name} ({label})");
    let mut i = 2;
    while dir.join(&n).exists() { n = format!("{name} ({label} {i})"); i += 1; }
    n
}

fn is_source_jar(f: &str) -> bool {
    let l = f.to_lowercase();
    // disabled jars stay out (the user switched them off), except VulkanMod, which Orbit switches per renderer
    l.ends_with(".jar") || (l.starts_with("vulkanmod") && l.ends_with(".jar.disabled"))
}

/// Mods that fit Orbit's Minecraft version; the newest jar per mod id; ones Orbit already has (same or newer) are marked.
pub fn plan_mods(src: &Path, src_mc: &str, target_mods: &Path, mc: &str) -> Vec<Item> {
    let mut have: HashMap<String, (String, String)> = HashMap::new(); // id -> (version, file) in Orbit
    for e in fs::read_dir(target_mods).into_iter().flatten().flatten() {
        let f = e.file_name().to_string_lossy().into_owned();
        let l = f.to_lowercase();
        if !(l.ends_with(".jar") || l.ends_with(".jar.disabled")) { continue; }
        if let Some(i) = mods::read_mod_info(&e.path()) {
            if have.get(&i.id).is_none_or(|(v, _)| mods::cmp_ver(&i.version, v) > 0) { have.insert(i.id, (i.version, f)); }
        }
    }
    let mut best: HashMap<String, (mods::ModInfo, PathBuf)> = HashMap::new();
    let mut out = vec![];
    let mut files: Vec<PathBuf> = fs::read_dir(src).into_iter().flatten().flatten().map(|e| e.path()).filter(|p| p.is_file() && is_source_jar(&name_of(p))).collect();
    files.sort();
    for p in files {
        let Some(info) = mods::read_mod_info(&p) else { continue }; // not a Fabric mod (Forge, a library zip...)
        if mods::REMOVED.contains(&info.id.as_str()) { continue; } // Orbit deletes these on its own
        // a mod that doesn't name its Minecraft version (Iris) is trusted only from a profile for Orbit's version
        let unnamed = (!src_mc.is_empty() && src_mc != mc && !info.depends.iter().any(|d| d == "minecraft")).then(|| format!("built for Minecraft {src_mc}"));
        if let Some(why) = unnamed.or_else(|| modcheck::problem(&p, "", mc)) {
            out.push(Item { dest: name_of(&p), bytes: size_of(&p), src: p, have: Have::Unfit, why, replaces: None });
            continue;
        }
        match best.get(&info.id) {
            Some((prev, _)) if mods::cmp_ver(&info.version, &prev.version) <= 0 => {}
            _ => { best.insert(info.id.clone(), (info, p)); }
        }
    }
    let mut ids: Vec<&String> = best.keys().collect();
    ids.sort();
    for id in ids {
        let (info, p) = &best[id];
        let f = name_of(p);
        let dest = f.strip_suffix(".disabled").unwrap_or(&f).to_string();
        let (have_, why, replaces) = match have.get(id) {
            Some((v, _)) if mods::cmp_ver(&info.version, v) <= 0 => (Have::Already, format!("{} already in Orbit", info.name), None),
            Some((v, of)) => (Have::Replace, format!("{} {} replaces {}", info.name, info.version, v), Some(of.clone())),
            None => (Have::New, format!("{} {}", info.name, info.version), None),
        };
        out.push(Item { src: p.clone(), dest, bytes: size_of(p), have: have_, why, replaces });
    }
    out
}

/// Worlds (folders with level.dat). Never overwrites: a different world with the same name comes in as "<name> (<label>)".
pub fn plan_worlds(src_saves: &[PathBuf], target_saves: &Path, label: &str) -> Vec<Item> {
    let mut seen = HashSet::new();
    let mut taken = HashSet::new();
    let mut out = vec![];
    for s in src_saves {
        let shared = same_path(s, target_saves);
        for w in dirs(s) {
            if !w.join("level.dat").is_file() { continue; }
            let n = name_of(&w);
            if !seen.insert(n.clone()) { continue; }
            let t = target_saves.join(&n);
            let bytes = size_of(&w);
            let item = if shared || same_path(&w, &t) {
                Item { src: w, dest: n, bytes, have: Have::Already, why: "already in Orbit".into(), replaces: None }
            } else if t.exists() || taken.contains(&n) {
                // the same world (here, or brought over before as "<name> (<label>...)") = already in Orbit
                let same = |t: &Path| files_equal(&w.join("level.dat"), &t.join("level.dat")) && size_of(&w) == size_of(t);
                let prefix = format!("{n} ({label}");
                if same(&t) || dirs(target_saves).iter().any(|d| name_of(d).starts_with(&prefix) && same(d)) { Item { src: w, dest: n, bytes, have: Have::Already, why: "already in Orbit".into(), replaces: None } } else {
                    let mut d = free_name(target_saves, &n, label);
                    let mut i = 2;
                    while taken.contains(&d) { d = format!("{n} ({label} {i})"); i += 1; }
                    Item { src: w, why: format!("as \"{d}\""), dest: d, bytes, have: Have::New, replaces: None }
                }
            } else { Item { src: w, dest: n, bytes, have: Have::New, why: String::new(), replaces: None } };
            taken.insert(item.dest.clone());
            out.push(item);
        }
    }
    out
}

/// Resource/shader packs: files or folders; identical ones are skipped, a different one with the same name replaces (backed up).
pub fn plan_packs(src_dirs: &[PathBuf], target: &Path) -> Vec<Item> {
    let mut seen = HashSet::new();
    let mut out = vec![];
    for s in src_dirs {
        let shared = same_path(s, target);
        // links are never followed: a linked pack could point anywhere
        let mut entries: Vec<PathBuf> = fs::read_dir(s).into_iter().flatten().flatten().filter(|e| e.file_type().is_ok_and(|t| !t.is_symlink())).map(|e| e.path()).collect();
        entries.sort();
        for p in entries {
            let n = name_of(&p);
            if !seen.insert(n.clone()) { continue; }
            let t = target.join(&n);
            let bytes = size_of(&p);
            let (have, why) = if shared || same_path(&p, &t) { (Have::Already, "already in Orbit") }
                else if !t.exists() { (Have::New, "") }
                else if (p.is_file() && files_equal(&p, &t)) || (p.is_dir() && t.is_dir() && bytes == size_of(&t)) { (Have::Already, "already in Orbit") }
                else { (Have::Replace, "replaces Orbit's copy (backed up)") };
            out.push(Item { src: p, dest: n, bytes, have, why: why.into(), replaces: None });
        }
    }
    out
}

fn walk_files(root: &Path, rel: &Path, out: &mut Vec<PathBuf>) {
    for e in fs::read_dir(root.join(rel)).into_iter().flatten().flatten() {
        let r = rel.join(e.file_name());
        match e.file_type() { Ok(t) if t.is_dir() => walk_files(root, &r, out), Ok(t) if t.is_file() => out.push(r), _ => {} }
    }
}

/// options.txt (keybinds + video merge), servers.dat (new servers only) and mod configs Orbit doesn't have yet.
pub fn plan_settings(game_dirs: &[PathBuf], instance: &Path) -> Vec<Item> {
    let mut out = vec![];
    if let Some(o) = game_dirs.iter().map(|d| d.join("options.txt")).find(|p| p.is_file()) {
        let t = instance.join("options.txt");
        let cur = fs::read_to_string(&t).unwrap_or_default();
        let merged = merge_options(&cur, &fs::read_to_string(&o).unwrap_or_default());
        let (have, why) = if same_path(&o, &t) || merged == cur { (Have::Already, "already in Orbit".to_string()) } else { (Have::Replace, "keybinds + video settings".to_string()) };
        out.push(Item { bytes: size_of(&o), src: o, dest: "options.txt".into(), have, why, replaces: None });
    }
    if let Some(s) = game_dirs.iter().map(|d| d.join("servers.dat")).find(|p| p.is_file()) {
        let t = instance.join("servers.dat");
        let n = if same_path(&s, &t) { 0 } else { merge_servers(fs::read(&t).ok().as_deref(), &fs::read(&s).unwrap_or_default()).map(|(_, n)| n).unwrap_or(0) };
        let (have, why) = if n == 0 { (Have::Already, "no new servers".to_string()) } else { (Have::Replace, format!("{n} new server{}", if n == 1 { "" } else { "s" })) };
        out.push(Item { bytes: size_of(&s), src: s, dest: "servers.dat".into(), have, why, replaces: None });
    }
    let mut seen = HashSet::new();
    for d in game_dirs {
        let c = d.join("config");
        if same_path(&c, &instance.join("config")) { continue; }
        let mut files = vec![];
        walk_files(&c, Path::new(""), &mut files);
        files.sort();
        for r in files {
            let rs = r.to_string_lossy().replace('\\', "/");
            if !seen.insert(rs.clone()) { continue; }
            let have = if instance.join("config").join(&r).exists() { Have::Already } else { Have::New };
            out.push(Item { bytes: size_of(&c.join(&r)), src: c.join(&r), dest: format!("config/{rs}"), have, why: String::new(), replaces: None });
        }
    }
    out
}

pub fn plan(src: &Source, t: &Target) -> Plan {
    let sub = |n: &str| src.game_dirs.iter().map(|d| d.join(n)).filter(|p| p.is_dir()).collect::<Vec<_>>();
    [
        src.mods_dir.as_ref().map(|d| plan_mods(d, &src.mc, &t.instance.join("mods"), &t.mc)).unwrap_or_default(),
        plan_worlds(&sub("saves"), &t.instance.join("saves"), src.launcher),
        plan_packs(&sub("resourcepacks"), &t.instance.join("resourcepacks")),
        plan_packs(&sub("shaderpacks"), &t.instance.join("shaderpacks")),
        plan_settings(&src.game_dirs, &t.instance),
    ]
}

/// What will move: (items, bytes) that are New or Replace.
pub fn todo(items: &[Item]) -> (usize, u64) {
    items.iter().filter(|i| matches!(i.have, Have::New | Have::Replace)).fold((0, 0), |(n, b), i| (n + 1, b + i.bytes))
}

// ---------------------------------------------------------------- options.txt

/// Keys taken from the other launcher: every keybind, mouse/controls feel and video settings.
const TAKE: &[&str] = &[
    "mouseSensitivity", "invertYMouse", "rawMouseInput", "mouseWheelSensitivity", "discrete_mouse_scroll", "toggleCrouch", "toggleSprint", "autoJump",
    "renderDistance", "simulationDistance", "maxFps", "enableVsync", "graphicsMode", "guiScale", "fov", "fovEffectScale", "screenEffectScale", "gamma",
    "darknessEffectScale", "entityShadows", "entityDistanceScaling", "particles", "renderClouds", "cloudRange", "biomeBlendRadius", "mipmapLevels", "ao",
    "bobView", "prioritizeChunkUpdates", "fullscreen", "fullscreenResolution", "attackIndicator", "chatScale", "chatOpacity", "textBackgroundOpacity",
    "menuBackgroundBlurriness", "glintSpeed", "glintStrength", "damageTiltStrength", "hideLightningFlashes", "showAutosaveIndicator", "inactivityFpsLimit",
];
fn take(k: &str) -> bool { k.starts_with("key_") || TAKE.contains(&k) }

/// Orbit's options.txt with the other launcher's keybinds + video settings; every other Orbit key stays as is.
pub fn merge_options(orbit: &str, other: &str) -> String {
    let src: HashMap<&str, &str> = other.lines().filter_map(|l| l.split_once(':')).filter(|(k, _)| take(k)).collect();
    let mut done = HashSet::new();
    let mut out: Vec<String> = orbit.lines().map(|l| match l.split_once(':') {
        Some((k, _)) if src.contains_key(k) => { done.insert(k.to_string()); format!("{k}:{}", src[k]) }
        _ => l.to_string(),
    }).collect();
    for l in other.lines() {
        if let Some((k, v)) = l.split_once(':') { if take(k) && done.insert(k.to_string()) { out.push(format!("{k}:{v}")); } }
    }
    let mut s = out.join("\n");
    if !s.is_empty() { s.push('\n'); }
    s
}

// ---------------------------------------------------------------- servers.dat (uncompressed NBT)

#[derive(Clone, Debug, PartialEq)]
pub enum Tag { End, Byte(i8), Short(i16), Int(i32), Long(i64), Float(f32), Double(f64), Bytes(Vec<u8>), Str(Vec<u8>), List(u8, Vec<Tag>), Compound(Vec<(Vec<u8>, Tag)>), Ints(Vec<i32>), Longs(Vec<i64>) }

struct Rd<'a> { b: &'a [u8], p: usize }
impl Rd<'_> {
    fn take(&mut self, n: usize) -> Option<&[u8]> { let s = self.b.get(self.p..self.p.checked_add(n)?)?; self.p += n; Some(s) }
    fn u8(&mut self) -> Option<u8> { Some(self.take(1)?[0]) }
    fn i16(&mut self) -> Option<i16> { Some(i16::from_be_bytes(self.take(2)?.try_into().ok()?)) }
    fn i32(&mut self) -> Option<i32> { Some(i32::from_be_bytes(self.take(4)?.try_into().ok()?)) }
    fn i64(&mut self) -> Option<i64> { Some(i64::from_be_bytes(self.take(8)?.try_into().ok()?)) }
    fn str(&mut self) -> Option<Vec<u8>> { let n = self.i16()? as u16 as usize; Some(self.take(n)?.to_vec()) }
    fn len(&mut self) -> Option<usize> { let n = self.i32()?; (n >= 0).then_some(n as usize) }
    fn tag(&mut self, t: u8, depth: u32) -> Option<Tag> {
        if depth > 64 { return None; }
        Some(match t {
            0 => Tag::End, 1 => Tag::Byte(self.u8()? as i8), 2 => Tag::Short(self.i16()?), 3 => Tag::Int(self.i32()?), 4 => Tag::Long(self.i64()?),
            5 => Tag::Float(f32::from_bits(self.i32()? as u32)), 6 => Tag::Double(f64::from_bits(self.i64()? as u64)),
            7 => { let n = self.len()?; Tag::Bytes(self.take(n)?.to_vec()) }
            8 => Tag::Str(self.str()?),
            9 => { let et = self.u8()?; let n = self.len()?; let mut v = Vec::with_capacity(n.min(4096)); for _ in 0..n { v.push(self.tag(et, depth + 1)?); } Tag::List(et, v) }
            10 => { let mut v = vec![]; loop { let ct = self.u8()?; if ct == 0 { break; } let k = self.str()?; v.push((k, self.tag(ct, depth + 1)?)); } Tag::Compound(v) }
            11 => { let n = self.len()?; let mut v = Vec::with_capacity(n.min(4096)); for _ in 0..n { v.push(self.i32()?); } Tag::Ints(v) }
            12 => { let n = self.len()?; let mut v = Vec::with_capacity(n.min(4096)); for _ in 0..n { v.push(self.i64()?); } Tag::Longs(v) }
            _ => return None,
        })
    }
}
impl Tag {
    fn id(&self) -> u8 { match self { Tag::End => 0, Tag::Byte(_) => 1, Tag::Short(_) => 2, Tag::Int(_) => 3, Tag::Long(_) => 4, Tag::Float(_) => 5, Tag::Double(_) => 6, Tag::Bytes(_) => 7, Tag::Str(_) => 8, Tag::List(..) => 9, Tag::Compound(_) => 10, Tag::Ints(_) => 11, Tag::Longs(_) => 12 } }
    fn write(&self, o: &mut Vec<u8>) {
        let s = |o: &mut Vec<u8>, b: &[u8]| { o.extend((b.len() as u16).to_be_bytes()); o.extend(b); };
        match self {
            Tag::End => {}
            Tag::Byte(x) => o.push(*x as u8), Tag::Short(x) => o.extend(x.to_be_bytes()), Tag::Int(x) => o.extend(x.to_be_bytes()), Tag::Long(x) => o.extend(x.to_be_bytes()),
            Tag::Float(x) => o.extend(x.to_bits().to_be_bytes()), Tag::Double(x) => o.extend(x.to_bits().to_be_bytes()),
            Tag::Bytes(b) => { o.extend((b.len() as i32).to_be_bytes()); o.extend(b); }
            Tag::Str(b) => s(o, b),
            Tag::List(et, v) => { o.push(*et); o.extend((v.len() as i32).to_be_bytes()); for t in v { t.write(o); } }
            Tag::Compound(v) => { for (k, t) in v { o.push(t.id()); s(o, k); t.write(o); } o.push(0); }
            Tag::Ints(v) => { o.extend((v.len() as i32).to_be_bytes()); for x in v { o.extend(x.to_be_bytes()); } }
            Tag::Longs(v) => { o.extend((v.len() as i32).to_be_bytes()); for x in v { o.extend(x.to_be_bytes()); } }
        }
    }
    fn get(&self, k: &str) -> Option<&Tag> { if let Tag::Compound(v) = self { v.iter().find(|(n, _)| n == k.as_bytes()).map(|(_, t)| t) } else { None } }
}

/// Root compound of an uncompressed NBT file: (root name, compound).
pub fn nbt_read(b: &[u8]) -> Option<(Vec<u8>, Tag)> {
    let mut r = Rd { b, p: 0 };
    if r.u8()? != 10 { return None; }
    let name = r.str()?;
    Some((name, r.tag(10, 0)?))
}
pub fn nbt_write(name: &[u8], root: &Tag) -> Vec<u8> {
    let mut o = vec![10];
    o.extend((name.len() as u16).to_be_bytes());
    o.extend(name);
    root.write(&mut o);
    o
}

fn server_key(t: &Tag) -> String {
    let ip = match t.get("ip") { Some(Tag::Str(b)) => String::from_utf8_lossy(b).trim().to_lowercase(), _ => String::new() };
    ip.strip_suffix(":25565").unwrap_or(&ip).trim_end_matches('.').to_string()
}

/// Orbit's servers.dat with the other list's servers appended (same address = skipped). (file bytes, servers added)
pub fn merge_servers(orbit: Option<&[u8]>, other: &[u8]) -> Result<(Vec<u8>, usize), String> {
    let (_, src) = nbt_read(other).ok_or("the other launcher's servers.dat is unreadable")?;
    let (name, mut root) = match orbit { Some(b) if !b.is_empty() => nbt_read(b).ok_or("Orbit's servers.dat is unreadable")?, _ => (vec![], Tag::Compound(vec![])) };
    let Tag::Compound(fields) = &mut root else { unreachable!() };
    if !fields.iter().any(|(k, t)| k == b"servers" && matches!(t, Tag::List(..))) {
        fields.retain(|(k, _)| k != b"servers");
        fields.push((b"servers".to_vec(), Tag::List(10, vec![])));
    }
    let list = fields.iter_mut().find(|(k, _)| k == b"servers").map(|(_, t)| t).unwrap();
    let Tag::List(et, list) = list else { unreachable!() };
    if list.is_empty() { *et = 10; }
    let mut have: HashSet<String> = list.iter().map(server_key).collect();
    let mut n = 0;
    if let Some(Tag::List(_, theirs)) = src.get("servers") {
        for s in theirs {
            let k = server_key(s);
            if k.is_empty() || !matches!(s, Tag::Compound(_)) || !have.insert(k) { continue; }
            list.push(s.clone());
            n += 1;
        }
    }
    Ok((nbt_write(&name, &root), n))
}

// ---------------------------------------------------------------- running

pub struct Progress<'a> { pub done: u64, pub total: u64, pub say: &'a (dyn Fn(f32, &str) + Sync), pub cancel: &'a AtomicBool }
impl Progress<'_> {
    fn step(&mut self, bytes: u64, text: &str) -> Result<(), String> {
        if self.cancel.load(Ordering::Relaxed) { return Err("Import cancelled. Nothing half-copied was left behind.".into()); }
        self.done += bytes;
        (self.say)(if self.total == 0 { 1.0 } else { self.done as f32 / self.total as f32 }, text);
        Ok(())
    }
}

fn is_link(p: &Path) -> bool { fs::symlink_metadata(p).is_ok_and(|m| m.file_type().is_symlink()) }

static SEQ: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
fn unique(prefix: &str) -> String {
    let t = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0);
    format!("{prefix}.orbit-tmp-{}-{t}-{}", std::process::id(), SEQ.fetch_add(1, Ordering::Relaxed))
}

/// A staging folder this job created itself (fs::create_dir fails on anything already there); removed on drop.
/// Only ever deletes what it made, never a pre-existing path.
struct Stage(PathBuf);
impl Stage {
    fn new(parent: &Path) -> Result<Stage, String> {
        fs::create_dir_all(parent).map_err(|e| format!("{}: {e}", parent.display()))?;
        for _ in 0..100 {
            let p = parent.join(unique(".import"));
            match fs::create_dir(&p) {
                Ok(()) => return Ok(Stage(p)),
                Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => continue,
                Err(e) => return Err(format!("{}: {e}", p.display())),
            }
        }
        Err("couldn't make a staging folder".into())
    }
}
impl Drop for Stage { fn drop(&mut self) { let _ = fs::remove_dir_all(&self.0); } }

/// Hard-link count of a file (1 = only this name).
fn link_count(p: &Path) -> u32 {
    #[repr(C)]
    #[derive(Default)]
    struct Info { attrs: u32, times: [u32; 6], vol: u32, size_hi: u32, size_lo: u32, links: u32, idx_hi: u32, idx_lo: u32 }
    unsafe extern "system" { fn GetFileInformationByHandle(h: *mut std::ffi::c_void, info: *mut Info) -> i32; }
    use std::os::windows::io::AsRawHandle;
    let Ok(f) = fs::File::open(p) else { return 1 };
    let mut i = Info::default();
    if unsafe { GetFileInformationByHandle(f.as_raw_handle(), &mut i) } == 0 { return 1; }
    i.links
}

/// Refuses to write through a link: a symlink/junction, or a file with other hard-linked names.
fn plain_target(p: &Path) -> Result<(), String> {
    if is_link(p) { return Err(format!("Import stopped: {} is a link, Orbit won't write through it.", p.display())); }
    if p.is_file() && link_count(p) > 1 { return Err(format!("Import stopped: {} is hard-linked to another file, Orbit won't write through it.", p.display())); }
    Ok(())
}

/// Writes `to` via a sibling temp file and a rename (the old file is never half-written).
fn write_atomic(to: &Path, bytes: &[u8]) -> Result<(), String> {
    use std::io::Write;
    let dir = to.parent().ok_or("bad path")?;
    let tmp = dir.join(unique(&format!(".{}", name_of(to))));
    let r = (|| -> std::io::Result<()> {
        let mut f = fs::OpenOptions::new().write(true).create_new(true).open(&tmp)?;
        f.write_all(bytes)?;
        f.sync_all()?;
        drop(f);
        fs::rename(&tmp, to)
    })();
    if r.is_err() { let _ = fs::remove_file(&tmp); }
    r.map_err(|e| format!("{}: {e}", to.display()))
}

/// Makes the folders from `root` down to `to`'s parent one at a time, refusing any that is a link
/// (a junction nested inside config could otherwise lead the write anywhere).
fn safe_parents(root: &Path, to: &Path) -> Result<(), String> {
    let rel = to.parent().and_then(|p| p.strip_prefix(root).ok()).ok_or_else(|| format!("{} is outside {}", to.display(), root.display()))?;
    let mut p = root.to_path_buf();
    if is_link(&p) { return Err(format!("Import stopped: {} is a link.", p.display())); }
    for c in rel.components() {
        p.push(c);
        if is_link(&p) { return Err(format!("Import stopped: {} is a link, Orbit won't write through it.", p.display())); }
        if !p.exists() { fs::create_dir(&p).map_err(|e| format!("{}: {e}", p.display()))?; }
        else if !p.is_dir() { return Err(format!("{} is not a folder.", p.display())); }
    }
    if is_link(to) { return Err(format!("Import stopped: {} is a link.", to.display())); }
    Ok(())
}

/// Copies `src` to a new file `to` through a sibling temp file; `to` must not exist. The temp is removed on failure.
fn copy_atomic(src: &Path, to: &Path) -> Result<(), String> {
    let dir = to.parent().ok_or("bad path")?;
    fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    let tmp = dir.join(unique(&format!(".{}", name_of(to))));
    let r = (|| -> std::io::Result<()> {
        if is_link(src) { return Err(std::io::Error::other("source is a link")); }
        let mut i = fs::File::open(src)?;
        let mut o = fs::OpenOptions::new().write(true).create_new(true).open(&tmp)?;
        std::io::copy(&mut i, &mut o)?;
        o.sync_all()?;
        drop(o);
        if to.exists() { return Err(std::io::Error::from(std::io::ErrorKind::AlreadyExists)); }
        fs::rename(&tmp, to)
    })();
    if r.is_err() { let _ = fs::remove_file(&tmp); }
    r.map_err(|e| format!("{}: {e}", to.display()))
}

/// Copies a file or folder (session.lock skipped), checking cancel per file. Links inside the source stop the copy.
fn copy_tree(src: &Path, dst: &Path, pr: &mut Progress, label: &str) -> Result<(), String> {
    let m = fs::symlink_metadata(src).map_err(|e| format!("{}: {e}", src.display()))?;
    if m.file_type().is_symlink() { return Err(format!("{} contains a link ({}); skipped it, nothing was changed.", label, src.display())); }
    if m.is_dir() {
        fs::create_dir_all(dst).map_err(|e| format!("{}: {e}", dst.display()))?;
        for e in fs::read_dir(src).map_err(|e| e.to_string())?.flatten() {
            if e.file_name() == "session.lock" { continue; }
            copy_tree(&e.path(), &dst.join(e.file_name()), pr, label)?;
        }
        Ok(())
    } else if m.is_file() {
        pr.step(0, label)?;
        fs::copy(src, dst).map_err(|e| format!("{}: {e}", src.display()))?;
        pr.step(m.len(), label)
    } else { Ok(()) }
}

/// Moves `p` into the backup folder (same relative name), copying if a rename can't (other drive).
fn back_up(p: &Path, backup: &Path, rel: &str) -> Result<(), String> {
    let to = backup.join(rel);
    fs::create_dir_all(to.parent().unwrap()).map_err(|e| e.to_string())?;
    if fs::rename(p, &to).is_ok() { return Ok(()); }
    if p.is_dir() { return Err(format!("couldn't back up {} (is it open?)", p.display())); }
    fs::copy(p, &to).map_err(|e| format!("couldn't back up {}: {e}", p.display()))?;
    fs::remove_file(p).map_err(|e| format!("couldn't replace {}: {e}", p.display()))
}
fn copy_backup(p: &Path, backup: &Path, rel: &str) -> Result<(), String> {
    if !p.exists() { return Ok(()); }
    let to = backup.join(rel);
    fs::create_dir_all(to.parent().unwrap()).map_err(|e| e.to_string())?;
    fs::copy(p, &to).map(|_| ()).map_err(|e| format!("couldn't back up {}: {e}", p.display()))
}

/// Puts `add` (source jar, file name) into `mods_dir` and moves `remove` (file names) to `backup`, all or nothing:
/// the new jars are copied into this job's own staging folder first; then old jars move aside and new ones move in.
/// Any failure puts every original back and takes every addition out. Shared by the import and the Mods page.
pub fn swap_mods(mods_dir: &Path, add: &[(PathBuf, String)], remove: &[String], backup: &Path, pr: &mut Progress) -> Result<(), String> {
    fs::create_dir_all(mods_dir).map_err(|e| e.to_string())?;
    let stage = Stage::new(mods_dir.parent().unwrap_or(mods_dir))?;
    for (src, f) in add {
        pr.step(0, f)?;
        copy_atomic(src, &stage.0.join(f)).map_err(|e| format!("Import stopped, your mods are unchanged: {e}"))?;
        let _ = pr.step(size_of(src), f);
    }
    let old_dir = backup.join("mods");
    let mut displaced: Vec<(PathBuf, PathBuf)> = vec![]; // (original place, where it went)
    let mut added: Vec<PathBuf> = vec![];
    let rollback = |added: &[PathBuf], displaced: &[(PathBuf, PathBuf)]| {
        for a in added { let _ = fs::remove_file(a); }
        for (orig, moved) in displaced.iter().rev() { let _ = fs::rename(moved, orig); }
    };
    let res = (|| -> Result<(), String> {
        fs::create_dir_all(&old_dir).map_err(|e| e.to_string())?;
        let aside = |from: PathBuf, f: &str, displaced: &mut Vec<(PathBuf, PathBuf)>| -> Result<(), String> {
            let to = old_dir.join(f);
            if to.exists() { return Err(format!("Import stopped: {} is already in the backup.", f)); }
            fs::rename(&from, &to).map_err(|_| format!("Import stopped (a mod is in use: {f}), your mods are unchanged."))?;
            displaced.push((from, to));
            Ok(())
        };
        for f in remove {
            let from = mods_dir.join(f);
            if from.exists() { aside(from, f, &mut displaced)?; }
        }
        for (_, f) in add {
            let to = mods_dir.join(f);
            if to.exists() { aside(to.clone(), f, &mut displaced)?; } // Orbit's copy under the same name
            fs::rename(stage.0.join(f), &to).map_err(|e| format!("Import stopped, your mods are unchanged: {e}"))?;
            added.push(to);
        }
        Ok(())
    })();
    if res.is_err() { rollback(&added, &displaced); }
    res
}

/// Keeps Orbit's instance folders that are shared with .minecraft as junctions (only fills empty/missing ones).
pub fn link_shared(mc: &Path, instance: &Path) {
    for d in ["saves", "resourcepacks", "shaderpacks", "screenshots", "schematics"] {
        let (target, link) = (mc.join(d), instance.join(d));
        let _ = fs::create_dir_all(&target);
        match fs::symlink_metadata(&link) {
            Ok(m) if m.file_type().is_symlink() => continue,
            Ok(_) => { if fs::read_dir(&link).map(|mut r| r.next().is_some()).unwrap_or(true) { continue; } let _ = fs::remove_dir(&link); }
            Err(_) => {}
        }
        let _ = crate::sys::junction(&link, &target);
    }
}

/// The instance folders the import writes into must be real folders, or junctions onto the matching .minecraft folder.
pub fn check_links(t: &Target) -> Result<(), String> {
    if is_link(&t.instance) { return Err(format!("Import stopped: Orbit's instance folder {} is a link.", t.instance.display())); }
    for d in ["saves", "resourcepacks", "shaderpacks", "mods", "config"] {
        let p = t.instance.join(d);
        if !is_link(&p) { continue; }
        let ok = matches!(d, "saves" | "resourcepacks" | "shaderpacks") && t.mc_dir.as_ref().is_some_and(|mc| same_path(&p, &mc.join(d)));
        if !ok {
            let to = fs::canonicalize(&p).map(|x| x.display().to_string()).unwrap_or_else(|_| "nowhere".into());
            return Err(format!("Import stopped: Orbit's {d} folder is a link to {to}, not to .minecraft\\{d}. Nothing was changed."));
        }
    }
    Ok(())
}

pub fn stamp() -> String {
    let s = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0);
    let (d, r) = (s.div_euclid(86400), s.rem_euclid(86400));
    format!("{}_{:02}{:02}{:02}", crate::kit::day_key(d), r / 3600, r / 60 % 60, r % 60)
}

/// Re-plans (disk may have changed since the scan) and copies the chosen categories. Returns the summary text.
pub fn run(src: &Source, on: [bool; 5], t: &Target, say: &(dyn Fn(f32, &str) + Sync), cancel: &AtomicBool) -> Result<String, String> {
    if t.link { if let Some(mc) = &t.mc_dir { link_shared(mc, &t.instance); } }
    check_links(t)?;
    let p = plan(src, t);
    let total: u64 = (0..5).filter(|&c| on[c]).map(|c| todo(&p[c]).1).sum();
    let mut pr = Progress { done: 0, total, say, cancel };
    let mut backup = t.backups.join(stamp());
    for i in 2.. { if !backup.exists() { break; } backup = t.backups.join(format!("{}-{i}", stamp())); }
    let mut said: Vec<String> = vec![];
    let n_of = |c: usize| p[c].iter().filter(|i| matches!(i.have, Have::New | Have::Replace)).collect::<Vec<_>>();
    let res = (|| -> Result<(), String> {
        if on[SETTINGS] {
            let mut cfg = 0;
            for i in n_of(SETTINGS) {
                pr.step(0, &i.dest)?;
                let to = t.instance.join(&i.dest);
                match i.dest.as_str() {
                    "options.txt" => {
                        plain_target(&to)?;
                        let merged = merge_options(&fs::read_to_string(&to).unwrap_or_default(), &fs::read_to_string(&i.src).map_err(|e| e.to_string())?);
                        copy_backup(&to, &backup, "options.txt")?;
                        write_atomic(&to, merged.as_bytes())?;
                        said.push("settings + keybinds".into());
                    }
                    "servers.dat" => {
                        plain_target(&to)?;
                        let (b, n) = merge_servers(fs::read(&to).ok().as_deref(), &fs::read(&i.src).map_err(|e| e.to_string())?)?;
                        if n > 0 {
                            copy_backup(&to, &backup, "servers.dat")?;
                            fs::create_dir_all(&t.instance).map_err(|e| e.to_string())?;
                            write_atomic(&to, &b)?;
                            said.push(format!("{n} server{}", if n == 1 { "" } else { "s" }));
                        }
                    }
                    _ => {
                        if to.exists() || is_link(&to) { continue; }
                        safe_parents(&t.instance.join("config"), &to)?;
                        copy_atomic(&i.src, &to)?;
                        cfg += 1;
                    }
                }
                pr.step(i.bytes, &i.dest)?;
            }
            if cfg > 0 { said.push(format!("{cfg} mod config{}", if cfg == 1 { "" } else { "s" })); }
        }
        if on[MODS] {
            let items = n_of(MODS);
            if !items.is_empty() {
                let add: Vec<(PathBuf, String)> = items.iter().map(|i| (i.src.clone(), i.dest.clone())).collect();
                let remove: Vec<String> = items.iter().filter_map(|i| i.replaces.clone()).filter(|r| !add.iter().any(|(_, a)| a == r)).collect();
                swap_mods(&t.instance.join("mods"), &add, &remove, &backup, &mut pr)?;
                said.push(format!("{} mod{}", items.len(), if items.len() == 1 { "" } else { "s" }));
            }
        }
        for (c, folder, what) in [(PACKS, "resourcepacks", "resource pack"), (SHADERS, "shaderpacks", "shader")] {
            if !on[c] { continue; }
            let items = n_of(c);
            for i in &items {
                let dir = t.instance.join(folder);
                let stage = Stage::new(&dir)?;
                let (to, tmp) = (dir.join(&i.dest), stage.0.join(&i.dest));
                copy_tree(&i.src, &tmp, &mut pr, &i.dest)?;
                // the staged copy must be whole before Orbit's current one moves aside
                if !tmp.exists() || size_of(&tmp) != size_of(&i.src) { return Err(format!("{}: the copy came out incomplete, Orbit's copy is unchanged.", i.dest)); }
                if is_link(&to) { return Err(format!("Import stopped: {} is a link.", to.display())); }
                if to.exists() { back_up(&to, &backup, &format!("{folder}/{}", i.dest))?; }
                fs::rename(&tmp, &to).map_err(|e| format!("{}: {e}", i.dest))?;
            }
            if !items.is_empty() { said.push(format!("{} {what}{}", items.len(), if items.len() == 1 { "" } else { "s" })); }
        }
        if on[WORLDS] {
            let items = n_of(WORLDS);
            let saves = t.instance.join("saves");
            for i in &items {
                let to = saves.join(&i.dest);
                if to.exists() || is_link(&to) { continue; } // never overwrite a world
                let stage = Stage::new(&saves)?;
                let tmp = stage.0.join(&i.dest);
                copy_tree(&i.src, &tmp, &mut pr, &i.dest)?;
                if size_of(&tmp) != size_of(&i.src) { return Err(format!("{}: the copy came out incomplete.", i.dest)); }
                fs::rename(&tmp, &to).map_err(|e| format!("{}: {e}", i.dest))?;
            }
            if !items.is_empty() { said.push(format!("{} world{}", items.len(), if items.len() == 1 { "" } else { "s" })); }
        }
        Ok(())
    })();
    let backed = backup.exists();
    if !backed || fs::read_dir(&backup).map(|mut r| r.next().is_none()).unwrap_or(true) { let _ = fs::remove_dir(&backup); }
    let note = if backup.exists() { format!(" Replaced files are backed up in import-backups\\{}.", name_of(&backup)) } else { String::new() };
    match res {
        Ok(()) if said.is_empty() => Ok(format!("Nothing new to bring over from {}: Orbit already has it all.", src.launcher)),
        Ok(()) => Ok(format!("Imported from {}: {}.{note}", src.launcher, said.join(", "))),
        Err(e) => Err(if said.is_empty() { e } else { format!("{e} Already brought over: {}.{note}", said.join(", ")) }),
    }
}

// ---------------------------------------------------------------- tests

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// A minimal stored (uncompressed) jar with a fabric.mod.json, readable by mods::read_entry.
    pub(crate) fn jar(path: &Path, id: &str, version: &str, mc: &str) {
        let dep = if mc.is_empty() { String::new() } else { format!(r#""minecraft":"{mc}""#) };
        let body = format!(r#"{{"schemaVersion":1,"id":"{id}","version":"{version}","name":"{id}","depends":{{{dep}}}}}"#).into_bytes();
        let name = b"fabric.mod.json";
        let mut crc = flate2::Crc::new();
        crc.update(&body);
        let crc = crc.sum();
        let mut z = vec![];
        let le16 = |z: &mut Vec<u8>, v: u16| z.extend(v.to_le_bytes());
        let le32 = |z: &mut Vec<u8>, v: u32| z.extend(v.to_le_bytes());
        le32(&mut z, 0x04034b50); le16(&mut z, 20); le16(&mut z, 0); le16(&mut z, 0); le32(&mut z, 0); le32(&mut z, crc);
        le32(&mut z, body.len() as u32); le32(&mut z, body.len() as u32); le16(&mut z, name.len() as u16); le16(&mut z, 0);
        z.extend(name); z.extend(&body);
        let cd = z.len() as u32;
        le32(&mut z, 0x02014b50); le16(&mut z, 20); le16(&mut z, 20); le16(&mut z, 0); le16(&mut z, 0); le32(&mut z, 0); le32(&mut z, crc);
        le32(&mut z, body.len() as u32); le32(&mut z, body.len() as u32); le16(&mut z, name.len() as u16); le16(&mut z, 0); le16(&mut z, 0);
        le16(&mut z, 0); le16(&mut z, 0); le32(&mut z, 0); le32(&mut z, 0); z.extend(name);
        let cd_len = z.len() as u32 - cd;
        le32(&mut z, 0x06054b50); le16(&mut z, 0); le16(&mut z, 0); le16(&mut z, 1); le16(&mut z, 1); le32(&mut z, cd_len); le32(&mut z, cd); le16(&mut z, 0);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(path, z).unwrap();
    }
    pub(crate) fn world(dir: &Path, seed: &str) { fs::create_dir_all(dir.join("region")).unwrap(); fs::write(dir.join("level.dat"), seed).unwrap(); fs::write(dir.join("region\\r.0.0.mca"), vec![7u8; 4096]).unwrap(); fs::write(dir.join("session.lock"), "x").unwrap(); }
    pub(crate) fn servers(list: &[(&str, &str)]) -> Vec<u8> {
        let l = list.iter().map(|(n, ip)| Tag::Compound(vec![(b"name".to_vec(), Tag::Str(n.as_bytes().to_vec())), (b"ip".to_vec(), Tag::Str(ip.as_bytes().to_vec())), (b"acceptTextures".to_vec(), Tag::Byte(1))])).collect();
        nbt_write(b"", &Tag::Compound(vec![(b"servers".to_vec(), Tag::List(10, l))]))
    }

    fn tmp(name: &str) -> PathBuf {
        let root = std::env::var("ORBIT_TEST_TMP").map(PathBuf::from).unwrap_or_else(|_| std::env::temp_dir());
        let d = root.join(format!("orbit-import-test-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d);
        fs::create_dir_all(&d).unwrap();
        d
    }

    /// Builds fake Lunar / Feather / Prism / Modrinth / CurseForge / .minecraft trees under `home`.
    pub(crate) fn fake_home(home: &Path) {
        let r = home.join("AppData\\Roaming");
        let mc = r.join(".minecraft");
        let lunar = home.join(".lunarclient");
        fs::create_dir_all(lunar.join("settings")).unwrap();
        fs::write(lunar.join("settings\\launcher.json"), format!(r#"{{"settings":{{"gameDirectory":{}}}}}"#, serde_json::Value::from(mc.display().to_string()))).unwrap();
        let lm = lunar.join("profiles\\1.21\\mods\\fabric-1.21.11");
        jar(&lm.join("sodium-0.6.0.jar"), "sodium", "0.6.0", ">=1.21.11");
        jar(&lm.join("sodium-0.6.5.jar"), "sodium", "0.6.5", "~1.21.11");
        jar(&lm.join("freelook-1.2.8.jar"), "freelook", "1.2.8", "1.21.x");
        jar(&lm.join("oldmod-1.0.jar"), "oldmod", "1.0", "1.20.1");
        jar(&lm.join("zoomify-2.0.jar.disabled"), "zoomify", "2.0", "*");
        jar(&lm.join("VulkanMod_1.21.11-0.6.1.jar.disabled"), "vulkanmod", "0.6.1", "1.21.11");
        jar(&lunar.join("profiles\\1.21\\mods\\fabric-1.21.4\\x-1.jar"), "x", "1", "1.21.4");
        world(&mc.join("saves\\Skyblock"), "sky");
        world(&mc.join("saves\\Practice"), "lunar-practice");
        fs::create_dir_all(mc.join("resourcepacks")).unwrap();
        fs::write(mc.join("resourcepacks\\Faithful.zip"), vec![1u8; 2000]).unwrap();
        fs::write(mc.join("resourcepacks\\Same.zip"), b"same").unwrap();
        fs::create_dir_all(mc.join("shaderpacks")).unwrap();
        fs::write(mc.join("shaderpacks\\Complementary.zip"), vec![2u8; 3000]).unwrap();
        fs::write(mc.join("options.txt"), "version:4671\nkey_key.drop:key.keyboard.q\nkey_key.sprint:key.keyboard.left.control\nrenderDistance:16\nfov:0.5\nlang:de_de\n").unwrap();
        fs::write(mc.join("servers.dat"), servers(&[("Hypixel", "mc.hypixel.net"), ("Orbit", "play.orbit.gg:25565")])).unwrap();
        fs::create_dir_all(mc.join("config\\sodium")).unwrap();
        fs::write(mc.join("config\\sodium\\options.json"), "{}").unwrap();
        fs::write(mc.join("config\\freelook.json"), "{}").unwrap();
        // Feather
        jar(&r.join(".feather\\user-mods\\1.21.11-fabric\\zoomify-2.1.jar"), "zoomify", "2.1", ">=1.21.10");
        // Prism
        let p = r.join("PrismLauncher\\instances\\pvp");
        fs::write(p.join("instance.cfg"), "").ok();
        fs::create_dir_all(p.join(".minecraft\\saves")).unwrap();
        fs::write(p.join("instance.cfg"), "InstanceType=OneSix\nname=PvP Pack\n").unwrap();
        fs::write(p.join("mmc-pack.json"), r#"{"components":[{"uid":"net.minecraft","version":"1.21.11"},{"uid":"net.fabricmc.fabric-loader","version":"0.17.2"}]}"#).unwrap();
        jar(&p.join(".minecraft\\mods\\appleskin-3.0.8.jar"), "appleskin", "3.0.8", "~1.21.11");
        world(&p.join(".minecraft\\saves\\Practice"), "prism-practice");
        // Modrinth (version only in the fabric-api file name), CurseForge
        jar(&r.join("ModrinthApp\\profiles\\Fabulously Optimized\\mods\\fabric-api-0.141.6+1.21.11.jar"), "fabric-api", "0.141.6+1.21.11", "1.21.11");
        let cf = home.join("curseforge\\minecraft\\Instances\\Cobblemon");
        fs::create_dir_all(cf.join("mods")).unwrap();
        fs::write(cf.join("minecraftinstance.json"), r#"{"name":"Cobblemon Official","gameVersion":"1.21.1"}"#).unwrap();
    }

    /// An Orbit instance that already has some of it.
    pub(crate) fn fake_orbit(inst: &Path) {
        jar(&inst.join("mods\\sodium-0.6.1.jar"), "sodium", "0.6.1", "~1.21.11");
        jar(&inst.join("mods\\freelook-1.2.8.jar"), "freelook", "1.2.8", "1.21.x");
        jar(&inst.join("mods\\orbit-only-1.0.jar"), "orbitonly", "1.0", "*");
        world(&inst.join("saves\\Practice"), "orbit-practice");
        fs::create_dir_all(inst.join("resourcepacks")).unwrap();
        fs::write(inst.join("resourcepacks\\Same.zip"), b"same").unwrap();
        fs::write(inst.join("options.txt"), "version:4671\nkey_key.drop:key.keyboard.g\nrenderDistance:8\norbitHud:true\nlang:en_us\n").unwrap();
        fs::write(inst.join("servers.dat"), servers(&[("Hypixel", "MC.Hypixel.net"), ("Friend", "friend.example")])).unwrap();
        fs::create_dir_all(inst.join("config")).unwrap();
        fs::write(inst.join("config\\freelook.json"), "{\"orbit\":1}").unwrap();
    }

    #[test]
    fn detects_every_launcher() {
        let home = tmp("detect");
        fake_home(&home);
        let s = detect(&home);
        let find = |l: &str| s.iter().find(|x| x.launcher == l).cloned();
        let lunar: Vec<_> = s.iter().filter(|x| x.launcher == "Lunar").collect();
        assert_eq!(lunar.len(), 2);
        assert!(lunar.iter().any(|x| x.mc == "1.21.11" && x.profile == "1.21"));
        assert_eq!(lunar[0].game_dirs[1], home.join("AppData\\Roaming\\.minecraft"));
        assert_eq!(find("Feather").unwrap().mc, "1.21.11");
        let prism = find("Prism").unwrap();
        assert_eq!((prism.profile.as_str(), prism.mc.as_str()), ("PvP Pack", "1.21.11"));
        assert_eq!(find("Modrinth").unwrap().mc, "1.21.11");
        let cf = find("CurseForge").unwrap();
        assert_eq!((cf.profile.as_str(), cf.mc.as_str()), ("Cobblemon Official", "1.21.1"));
        assert!(find("Minecraft").is_some());
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn mods_fit_newest_wins() {
        let home = tmp("mods");
        fake_home(&home);
        let inst = home.join("orbit\\instance");
        fake_orbit(&inst);
        let items = plan_mods(&home.join(".lunarclient\\profiles\\1.21\\mods\\fabric-1.21.11"), "1.21.11", &inst.join("mods"), "1.21.11");
        // from a 26.2 profile, a jar without a minecraft dependency doesn't count as fitting
        let other = home.join("other");
        jar(&other.join("iris-1.11.jar"), "iris", "1.11", "");
        let fs_ = std::fs::read(other.join("iris-1.11.jar")).unwrap();
        assert!(!fs_.is_empty());
        assert_eq!(plan_mods(&other, "26.2", &inst.join("mods"), "1.21.11")[0].have, Have::Unfit);
        assert_eq!(plan_mods(&other, "1.21.11", &inst.join("mods"), "1.21.11")[0].have, Have::New);
        let get = |d: &str| items.iter().find(|i| i.dest.starts_with(d)).unwrap_or_else(|| panic!("{d}: {items:?}"));
        assert_eq!(get("sodium-0.6.5").have, Have::Replace);
        assert_eq!(get("sodium-0.6.5").replaces.as_deref(), Some("sodium-0.6.1.jar"));
        assert!(!items.iter().any(|i| i.dest == "sodium-0.6.0.jar"), "older duplicate dropped");
        assert_eq!(get("freelook").have, Have::Already);
        assert_eq!(get("oldmod").have, Have::Unfit);
        assert!(!items.iter().any(|i| i.dest.starts_with("zoomify")), "disabled jars stay out");
        assert_eq!(get("VulkanMod").dest, "VulkanMod_1.21.11-0.6.1.jar");
        // run it: the newer sodium swaps in, the old one goes to the backup, nothing else in Orbit moves
        let t = Target { instance: inst.clone(), backups: home.join("orbit\\import-backups"), mc: "1.21.11".into(), mc_dir: None, link: false };
        let src = detect(&home).into_iter().find(|s| s.launcher == "Lunar" && s.mc == "1.21.11").unwrap();
        let msg = run(&src, [true, false, false, false, false], &t, &|_, _| {}, &AtomicBool::new(false)).unwrap();
        assert!(msg.contains("2 mods"), "{msg}");
        let names: HashSet<String> = fs::read_dir(inst.join("mods")).unwrap().flatten().map(|e| name_of(&e.path())).collect();
        assert!(names.contains("sodium-0.6.5.jar") && names.contains("orbit-only-1.0.jar") && names.contains("VulkanMod_1.21.11-0.6.1.jar") && !names.contains("sodium-0.6.1.jar"));
        let bk = dirs(&t.backups);
        assert_eq!(bk.len(), 1);
        assert!(bk[0].join("mods\\sodium-0.6.1.jar").is_file());
        assert!(home.join(".lunarclient\\profiles\\1.21\\mods\\fabric-1.21.11\\sodium-0.6.0.jar").is_file(), "source untouched");
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn world_names_never_collide() {
        let home = tmp("worlds");
        let (src, dst) = (home.join("src"), home.join("dst"));
        world(&src.join("Practice"), "theirs");
        world(&src.join("Same"), "same");
        world(&src.join("Fresh"), "fresh");
        world(&dst.join("Practice"), "mine");
        world(&dst.join("Same"), "same");
        fs::create_dir_all(dst.join("Practice (Lunar)")).unwrap();
        let items = plan_worlds(&[src.clone()], &dst, "Lunar");
        let get = |n: &str| items.iter().find(|i| name_of(&i.src) == n).unwrap();
        assert_eq!((get("Practice").have, get("Practice").dest.as_str()), (Have::New, "Practice (Lunar 2)"));
        assert_eq!(get("Same").have, Have::Already);
        assert_eq!((get("Fresh").have, get("Fresh").dest.as_str()), (Have::New, "Fresh"));
        // the shared-junction case: same folder = already in Orbit
        assert!(plan_worlds(&[src.clone()], &src, "Lunar").iter().all(|i| i.have == Have::Already));
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn options_merge_keeps_orbit_keys() {
        let m = merge_options("version:4671\nkey_key.drop:key.keyboard.g\nrenderDistance:8\norbitHud:true\nlang:en_us\n",
            "version:3000\nkey_key.drop:key.keyboard.q\nkey_key.sprint:key.keyboard.left.control\nrenderDistance:16\nlang:de_de\n");
        assert_eq!(m, "version:4671\nkey_key.drop:key.keyboard.q\nrenderDistance:16\norbitHud:true\nlang:en_us\nkey_key.sprint:key.keyboard.left.control\n");
        assert_eq!(merge_options(&m, "key_key.drop:key.keyboard.q\n"), m, "idempotent");
    }

    #[test]
    fn servers_merge_skips_duplicates() {
        let orbit = servers(&[("Hypixel", "MC.Hypixel.net"), ("Friend", "friend.example")]);
        let theirs = servers(&[("Hyp", "mc.hypixel.net:25565"), ("Orbit", "play.orbit.gg"), ("", "")]);
        let (b, n) = merge_servers(Some(&orbit), &theirs).unwrap();
        assert_eq!(n, 1);
        let (_, root) = nbt_read(&b).unwrap();
        let Some(Tag::List(10, l)) = root.get("servers") else { panic!() };
        let ips: Vec<String> = l.iter().map(server_key).collect();
        assert_eq!(ips, ["mc.hypixel.net", "friend.example", "play.orbit.gg"]);
        assert_eq!(nbt_write(b"", &nbt_read(&orbit).unwrap().1), orbit, "round trip is lossless");
        assert_eq!(merge_servers(None, &theirs).unwrap().1, 2);
    }

    #[test]
    fn full_import_is_safe() {
        let home = tmp("full");
        fake_home(&home);
        let inst = home.join("orbit\\instance");
        fake_orbit(&inst);
        let t = Target { instance: inst.clone(), backups: home.join("orbit\\import-backups"), mc: "1.21.11".into(), mc_dir: None, link: false };
        let src = detect(&home).into_iter().find(|s| s.launcher == "Lunar" && s.mc == "1.21.11").unwrap();
        // cancelled before anything: nothing changes
        let before = size_of(&inst);
        assert!(run(&src, [true; 5], &t, &|_, _| {}, &AtomicBool::new(true)).is_err());
        assert_eq!(size_of(&inst), before);
        let msg = run(&src, [true; 5], &t, &|_, _| {}, &AtomicBool::new(false)).unwrap();
        assert!(msg.contains("world") && msg.contains("1 server") && msg.contains("resource pack") && msg.contains("shader"), "{msg}");
        assert_eq!(fs::read_to_string(inst.join("saves\\Practice\\level.dat")).unwrap(), "orbit-practice");
        assert_eq!(fs::read_to_string(inst.join("saves\\Practice (Lunar)\\level.dat")).unwrap(), "lunar-practice");
        assert!(!inst.join("saves\\Skyblock\\session.lock").exists() && inst.join("saves\\Skyblock\\region\\r.0.0.mca").is_file());
        assert_eq!(fs::read_to_string(inst.join("config\\freelook.json")).unwrap(), "{\"orbit\":1}", "existing config kept");
        assert!(inst.join("config\\sodium\\options.json").is_file());
        assert!(fs::read_to_string(inst.join("options.txt")).unwrap().contains("orbitHud:true"));
        let bk = dirs(&t.backups)[0].clone();
        assert!(bk.join("options.txt").is_file() && bk.join("servers.dat").is_file());
        // second run: nothing left to do
        let again = run(&src, [true; 5], &t, &|_, _| {}, &AtomicBool::new(false)).unwrap();
        assert!(again.starts_with("Nothing new"), "{again}");
        let _ = fs::remove_dir_all(&home);
    }

    fn junction(link: &Path, target: &Path) {
        crate::sys::junction(link, target).unwrap();
        assert!(is_link(link));
    }
    fn no_temps(dir: &Path) -> bool {
        fs::read_dir(dir).unwrap().flatten().all(|e| !e.file_name().to_string_lossy().contains(".orbit-tmp-"))
    }
    fn lunar(home: &Path) -> Source { detect(home).into_iter().find(|s| s.launcher == "Lunar" && s.mc == "1.21.11").unwrap() }
    const NONE: [bool; 5] = [false; 5];
    fn only(c: usize) -> [bool; 5] { let mut o = NONE; o[c] = true; o }

    #[test]
    fn risk1_links_must_point_at_minecraft() {
        let home = tmp("r1");
        fake_home(&home);
        let inst = home.join("orbit\\instance");
        fake_orbit(&inst);
        let mc = home.join("AppData\\Roaming\\.minecraft");
        let elsewhere = home.join("elsewhere");
        fs::create_dir_all(&elsewhere).unwrap();
        fs::rename(inst.join("saves"), home.join("saves-old")).unwrap();
        junction(&inst.join("saves"), &elsewhere);
        let t = Target { instance: inst.clone(), backups: home.join("orbit\\import-backups"), mc: "1.21.11".into(), mc_dir: Some(mc.clone()), link: false };
        let e = run(&lunar(&home), [true; 5], &t, &|_, _| {}, &AtomicBool::new(false)).unwrap_err();
        assert!(e.contains("saves folder is a link"), "{e}");
        assert_eq!(fs::read_dir(&elsewhere).unwrap().count(), 0, "nothing written through the stray link");
        assert!(!inst.join("mods\\sodium-0.6.5.jar").exists(), "stopped before any write");
        // the junction Orbit makes itself (onto .minecraft\\saves) is fine
        fs::remove_dir(inst.join("saves")).unwrap();
        junction(&inst.join("saves"), &mc.join("saves"));
        run(&lunar(&home), [true; 5], &t, &|_, _| {}, &AtomicBool::new(false)).unwrap();
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn risk2_pack_and_world_staging_leave_old_paths_alone() {
        let home = tmp("r2");
        fake_home(&home);
        let inst = home.join("orbit\\instance");
        fake_orbit(&inst);
        for p in ["resourcepacks\\Faithful.zip.orbit-import", "saves\\Skyblock.orbit-import", "shaderpacks\\Complementary.zip.orbit-import"] {
            fs::create_dir_all(inst.join(p)).unwrap();
            fs::write(inst.join(p).join("keep.txt"), "mine").unwrap();
        }
        let t = Target { instance: inst.clone(), backups: home.join("orbit\\import-backups"), mc: "1.21.11".into(), mc_dir: None, link: false };
        run(&lunar(&home), [true; 5], &t, &|_, _| {}, &AtomicBool::new(false)).unwrap();
        for p in ["resourcepacks\\Faithful.zip.orbit-import", "saves\\Skyblock.orbit-import", "shaderpacks\\Complementary.zip.orbit-import"] {
            assert_eq!(fs::read_to_string(inst.join(p).join("keep.txt")).unwrap(), "mine", "{p}");
        }
        assert!(inst.join("resourcepacks\\Faithful.zip").is_file() && inst.join("saves\\Skyblock\\level.dat").is_file());
        for d in ["resourcepacks", "saves", "shaderpacks", ""] { assert!(no_temps(&inst.join(d)), "{d}"); }
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn risk3_mods_staging_leaves_old_paths_alone() {
        let home = tmp("r3");
        fake_home(&home);
        let inst = home.join("orbit\\instance");
        fake_orbit(&inst);
        fs::create_dir_all(inst.join("mods-import-staging")).unwrap();
        fs::write(inst.join("mods-import-staging\\keep.txt"), "mine").unwrap();
        let t = Target { instance: inst.clone(), backups: home.join("orbit\\import-backups"), mc: "1.21.11".into(), mc_dir: None, link: false };
        run(&lunar(&home), only(MODS), &t, &|_, _| {}, &AtomicBool::new(false)).unwrap();
        assert_eq!(fs::read_to_string(inst.join("mods-import-staging\\keep.txt")).unwrap(), "mine");
        assert!(inst.join("mods\\sodium-0.6.5.jar").is_file() && no_temps(&inst));
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn risk4_settings_refuse_links_and_write_atomically() {
        let home = tmp("r4");
        fake_home(&home);
        let inst = home.join("orbit\\instance");
        fake_orbit(&inst);
        let t = Target { instance: inst.clone(), backups: home.join("orbit\\import-backups"), mc: "1.21.11".into(), mc_dir: None, link: false };
        // options.txt hard-linked to a file elsewhere: refused, the other file untouched
        let other = home.join("other-options.txt");
        fs::rename(inst.join("options.txt"), &other).unwrap();
        fs::hard_link(&other, inst.join("options.txt")).unwrap();
        let before = fs::read_to_string(&other).unwrap();
        let e = run(&lunar(&home), only(SETTINGS), &t, &|_, _| {}, &AtomicBool::new(false)).unwrap_err();
        assert!(e.contains("hard-linked"), "{e}");
        assert_eq!(fs::read_to_string(&other).unwrap(), before);
        // a plain file: merged through a temp + rename, no temp left behind
        fs::remove_file(inst.join("options.txt")).unwrap();
        fs::copy(&other, inst.join("options.txt")).unwrap();
        run(&lunar(&home), only(SETTINGS), &t, &|_, _| {}, &AtomicBool::new(false)).unwrap();
        assert!(fs::read_to_string(inst.join("options.txt")).unwrap().contains("renderDistance:16"));
        assert_eq!(fs::read_to_string(&other).unwrap(), before);
        assert!(no_temps(&inst));
        // servers.dat hard-linked: refused too
        let so = home.join("other-servers.dat");
        fs::rename(inst.join("servers.dat"), &so).unwrap();
        fs::write(&so, servers(&[("Hypixel", "MC.Hypixel.net"), ("Friend", "friend.example")])).unwrap(); // back to before the merge above
        fs::hard_link(&so, inst.join("servers.dat")).unwrap();
        let e = run(&lunar(&home), only(SETTINGS), &t, &|_, _| {}, &AtomicBool::new(false)).unwrap_err();
        assert!(e.contains("servers.dat") && e.contains("hard-linked"), "{e}");
        assert_eq!(fs::read(&so).unwrap(), servers(&[("Hypixel", "MC.Hypixel.net"), ("Friend", "friend.example")]));
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn risk5_linked_packs_skipped_incomplete_copy_never_replaces() {
        let home = tmp("r5");
        let (src, dst, far) = (home.join("src"), home.join("dst"), home.join("far"));
        fs::create_dir_all(&far).unwrap();
        fs::write(far.join("x.png"), "far").unwrap();
        fs::create_dir_all(src.join("Big")).unwrap();
        fs::write(src.join("Big\\pack.mcmeta"), "theirs").unwrap();
        junction(&src.join("Big\\inner"), &far);
        junction(&src.join("Linked"), &far);
        fs::create_dir_all(dst.join("Big")).unwrap();
        fs::write(dst.join("Big\\pack.mcmeta"), "mine, different").unwrap();
        let items = plan_packs(&[src.clone()], &dst);
        assert!(!items.iter().any(|i| i.dest == "Linked"), "a linked pack is never planned");
        let big = items.iter().find(|i| i.dest == "Big").unwrap();
        assert_eq!(big.have, Have::Replace);
        // the copy hits the link inside Big: Orbit's Big stays as it was, nothing backed up
        let s = Source { launcher: "Lunar", profile: "p".into(), mc: "1.21.11".into(), mods_dir: None, game_dirs: vec![home.join("game")] };
        fs::create_dir_all(home.join("game")).unwrap();
        junction(&home.join("game\\resourcepacks"), &src); // the source folder itself may be a link; its entries are what matter
        let inst = home.join("inst");
        fs::create_dir_all(&inst).unwrap();
        fs::rename(&dst, inst.join("resourcepacks")).unwrap();
        let t = Target { instance: inst.clone(), backups: home.join("bk"), mc: "1.21.11".into(), mc_dir: None, link: false };
        let e = run(&s, only(PACKS), &t, &|_, _| {}, &AtomicBool::new(false)).unwrap_err();
        assert!(e.contains("link"), "{e}");
        assert_eq!(fs::read_to_string(inst.join("resourcepacks\\Big\\pack.mcmeta")).unwrap(), "mine, different");
        assert!(!home.join("bk").exists() || size_of(&home.join("bk")) == 0);
        assert!(no_temps(&inst.join("resourcepacks")));
        assert_eq!(fs::read_to_string(far.join("x.png")).unwrap(), "far");
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn risk6_config_copy_is_temp_then_rename() {
        let home = tmp("r6");
        let dir = home.join("config");
        fs::create_dir_all(&dir).unwrap();
        assert!(copy_atomic(&home.join("missing.json"), &dir.join("a.json")).is_err());
        assert!(!dir.join("a.json").exists() && no_temps(&dir));
        fs::write(home.join("src.json"), "new").unwrap();
        fs::write(dir.join("b.json"), "mine").unwrap();
        assert!(copy_atomic(&home.join("src.json"), &dir.join("b.json")).is_err(), "never replaces an existing config");
        assert_eq!(fs::read_to_string(dir.join("b.json")).unwrap(), "mine");
        assert!(no_temps(&dir));
        copy_atomic(&home.join("src.json"), &dir.join("sub\\c.json")).unwrap();
        assert_eq!(fs::read_to_string(dir.join("sub\\c.json")).unwrap(), "new");
        assert!(no_temps(&dir) && no_temps(&dir.join("sub")));
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn risk7_swap_mods_rolls_everything_back() {
        use std::os::windows::fs::OpenOptionsExt;
        let home = tmp("r7");
        let mods = home.join("inst\\mods");
        jar(&mods.join("old.jar"), "old", "1", "*");
        jar(&mods.join("same.jar"), "same", "1", "*");
        jar(&home.join("src\\new1.jar"), "new1", "1", "*");
        jar(&home.join("src\\same.jar"), "same", "2", "*");
        let before: Vec<(String, Vec<u8>)> = { let mut v: Vec<_> = fs::read_dir(&mods).unwrap().flatten().map(|e| (name_of(&e.path()), fs::read(e.path()).unwrap())).collect(); v.sort(); v };
        let lock = fs::OpenOptions::new().read(true).share_mode(0).open(mods.join("same.jar")).unwrap(); // in use: can't be moved aside
        let add = vec![(home.join("src\\new1.jar"), "new1.jar".to_string()), (home.join("src\\same.jar"), "same.jar".to_string())];
        let mut pr = Progress { done: 0, total: 0, say: &|_, _| {}, cancel: &AtomicBool::new(false) };
        let e = swap_mods(&mods, &add, &["old.jar".to_string()], &home.join("bk"), &mut pr).unwrap_err();
        drop(lock);
        assert!(e.contains("same.jar"), "{e}");
        let after: Vec<(String, Vec<u8>)> = { let mut v: Vec<_> = fs::read_dir(&mods).unwrap().flatten().map(|e| (name_of(&e.path()), fs::read(e.path()).unwrap())).collect(); v.sort(); v };
        assert_eq!(after, before, "additions gone, originals back, byte for byte");
        assert!(no_temps(&home.join("inst")));
        // and with nothing locked it goes through
        swap_mods(&mods, &add, &["old.jar".to_string()], &home.join("bk"), &mut pr).unwrap();
        assert!(mods.join("new1.jar").is_file() && !mods.join("old.jar").exists() && home.join("bk\\mods\\old.jar").is_file() && home.join("bk\\mods\\same.jar").is_file());
        let _ = fs::remove_dir_all(&home);
    }

    #[test]
    fn risk8_config_never_writes_through_nested_junction() {
        let home = tmp("r8");
        fake_home(&home);
        let inst = home.join("orbit\\instance");
        fake_orbit(&inst);
        let far = home.join("far");
        fs::create_dir_all(&far).unwrap();
        junction(&inst.join("config\\sodium"), &far); // source has config\\sodium\\options.json
        let t = Target { instance: inst.clone(), backups: home.join("orbit\\import-backups"), mc: "1.21.11".into(), mc_dir: None, link: false };
        let e = run(&lunar(&home), only(SETTINGS), &t, &|_, _| {}, &AtomicBool::new(false)).unwrap_err();
        assert!(e.contains("sodium") && e.contains("link"), "{e}");
        assert_eq!(fs::read_dir(&far).unwrap().count(), 0, "nothing written through the junction");
        // deeper: a new folder under a linked one is refused too, before it's created
        assert!(safe_parents(&inst.join("config"), &inst.join("config\\sodium\\deep\\x.json")).is_err());
        assert!(!far.join("deep").exists());
        safe_parents(&inst.join("config"), &inst.join("config\\fresh\\a\\x.json")).unwrap();
        assert!(inst.join("config\\fresh\\a").is_dir());
        let _ = fs::remove_dir_all(&home);
    }

    /// Writes the fake launcher trees + a fake Orbit target for screenshots: ORBIT_IMPORT_FIXTURE=<dir> cargo test -- --ignored fixture
    #[test]
    #[ignore]
    fn fixture() {
        let d = PathBuf::from(std::env::var("ORBIT_IMPORT_FIXTURE").unwrap());
        let _ = fs::remove_dir_all(&d);
        fake_home(&d.join("home"));
        fake_orbit(&d.join("target\\instance"));
        println!("fixture at {}", d.display());
    }

    /// Read-only dry run against the real PC: what would come over. `cargo test -- --ignored real_dry_run --nocapture`
    #[test]
    #[ignore]
    fn real_dry_run() {
        let home = PathBuf::from(std::env::var("USERPROFILE").unwrap());
        let t = Target { instance: home.join(".orbit\\instance"), backups: home.join(".orbit\\import-backups"), mc: "1.21.11".into(), mc_dir: None, link: false };
        for s in detect(&home) {
            let p = plan(&s, &t);
            let line: Vec<String> = (0..5).map(|c| { let (n, b) = todo(&p[c]); format!("{} {n}/{} ({} KB)", CATS[c], p[c].len(), b / 1024) }).collect();
            println!("{} {} [{}]: {}", s.launcher, s.profile, s.mc, line.join(" | "));
            for i in p[MODS].iter().filter(|i| i.have != Have::Already) { println!("    mod {:?} {} {}", i.have, i.dest, i.why); }
        }
    }
}
