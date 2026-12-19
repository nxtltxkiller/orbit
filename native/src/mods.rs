// Mod jars: fabric.mod.json reader, the OpenGL scan and the per-renderer enable/disable pass.
// A straight port of src/modinfo.js + src/instance.js applyRenderer (same rules, same file names).
use serde_json::{Map, Value};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;
use std::sync::Mutex;

// Zip reading is defensive: jars, packs and modpacks come from the internet. Every read is bounds-checked and every size
// capped, so a malformed or hostile zip returns None instead of panicking or eating memory.
const MAX_ENTRY: usize = 64 << 20;      // one inflated entry
const MAX_CD: usize = 16 << 20;         // central directory
const MAX_ENTRIES: usize = 200_000;
fn u16le(b: &[u8], i: usize) -> Option<usize> { Some(u16::from_le_bytes(b.get(i..i.checked_add(2)?)?.try_into().ok()?) as usize) }
fn u32le(b: &[u8], i: usize) -> Option<usize> { Some(u32::from_le_bytes(b.get(i..i.checked_add(4)?)?.try_into().ok()?) as usize) }

fn inflate(method: usize, raw: &[u8]) -> Option<Vec<u8>> {
    match method {
        0 => (raw.len() <= MAX_ENTRY).then(|| raw.to_vec()),
        8 => {
            let mut out = Vec::new();
            flate2::read::DeflateDecoder::new(raw).take(MAX_ENTRY as u64 + 1).read_to_end(&mut out).ok()?;
            (out.len() <= MAX_ENTRY).then_some(out)
        }
        _ => None,
    }
}

/// One central-directory record: (method, compressed size, name, local header offset, record length).
struct Cd<'a> { method: usize, csize: usize, name: &'a [u8], loff: usize, len: usize }
fn cd_at(cd: &[u8], p: usize) -> Option<Cd<'_>> {
    if u32le(cd, p)? != 0x02014b50 { return None; }
    let (nlen, xlen, clen) = (u16le(cd, p + 28)?, u16le(cd, p + 30)?, u16le(cd, p + 32)?);
    let name = cd.get(p + 46..p + 46 + nlen)?;
    Some(Cd { method: u16le(cd, p + 10)?, csize: u32le(cd, p + 20)?, name, loff: u32le(cd, p + 42)?, len: 46 + nlen + xlen + clen })
}
fn find_eocd(tail: &[u8]) -> Option<usize> { (0..=tail.len().checked_sub(22)?).rev().find(|&i| u32le(tail, i) == Some(0x06054b50)) }

/// One entry of a jar on disk, without reading the whole jar.
pub fn read_entry(file: &Path, wanted: &str) -> Option<Vec<u8>> {
    let mut f = fs::File::open(file).ok()?;
    let size = f.metadata().ok()?.len() as usize;
    let tail_len = size.min(65557);
    let mut tail = vec![0; tail_len];
    f.seek(SeekFrom::Start((size - tail_len) as u64)).ok()?;
    f.read_exact(&mut tail).ok()?;
    let eocd = find_eocd(&tail)?;
    let (cd_size, cd_off) = (u32le(&tail, eocd + 12)?, u32le(&tail, eocd + 16)?);
    if cd_size > MAX_CD || cd_off.checked_add(cd_size)? > size { return None; }
    let mut cd = vec![0; cd_size];
    f.seek(SeekFrom::Start(cd_off as u64)).ok()?;
    f.read_exact(&mut cd).ok()?;
    let mut p = 0;
    for _ in 0..MAX_ENTRIES {
        let e = cd_at(&cd, p)?;
        if e.name == wanted.as_bytes() {
            if e.csize > MAX_ENTRY || e.loff.checked_add(30)? > size { return None; }
            let mut lh = [0u8; 30];
            f.seek(SeekFrom::Start(e.loff as u64)).ok()?;
            f.read_exact(&mut lh).ok()?;
            let start = e.loff + 30 + u16le(&lh, 26)? + u16le(&lh, 28)?;
            if start.checked_add(e.csize)? > size { return None; }
            let mut data = vec![0; e.csize];
            f.seek(SeekFrom::Start(start as u64)).ok()?;
            f.read_exact(&mut data).ok()?;
            return inflate(e.method, &data);
        }
        p += e.len;
    }
    None
}

/// Calls each(name, data) for every entry of a zip in memory; stops when it returns true.
pub fn zip_entries(buf: &[u8], each: &mut dyn FnMut(&str, &dyn Fn() -> Option<Vec<u8>>) -> bool) -> bool {
    let lo = buf.len().saturating_sub(65557);
    let Some(eocd) = buf.get(lo..).and_then(find_eocd).map(|i| i + lo) else { return false };
    let (Some(cd_size), Some(cd_off)) = (u32le(buf, eocd + 12), u32le(buf, eocd + 16)) else { return false };
    let Some(cd) = buf.get(cd_off..cd_off.saturating_add(cd_size.min(MAX_CD)).min(buf.len())) else { return false };
    let mut p = 0;
    for _ in 0..MAX_ENTRIES {
        let Some(e) = cd_at(cd, p) else { break };
        let name = String::from_utf8_lossy(e.name).into_owned();
        let (method, csize, loff) = (e.method, e.csize, e.loff);
        let data = || {
            let start = loff.checked_add(30)? + u16le(buf, loff.checked_add(26)?)? + u16le(buf, loff + 28)?;
            inflate(method, buf.get(start..start.checked_add(csize)?)?)
        };
        if each(&name, &data) { return true; }
        p += e.len;
    }
    false
}

#[derive(Clone, Debug, Default)]
pub struct ModInfo {
    pub id: String,
    pub name: String,
    pub version: String,
    pub description: String,
    pub icon_path: Option<String>,
    pub breaks: Map<String, Value>,
    pub conflicts: Map<String, Value>,
    pub depends: Vec<String>,
    pub provides: Vec<String>,
}

fn parse_lenient(text: &str) -> Option<Value> {
    if let Ok(v) = serde_json::from_str(text) { return Some(v); }
    // fabric.mod.json files in the wild have // comments and trailing commas
    let no_comments: String = text.lines().filter(|l| !l.trim_start().starts_with("//")).collect::<Vec<_>>().join("\n");
    let mut out = String::with_capacity(no_comments.len());
    let chars: Vec<char> = no_comments.chars().collect();
    for (i, &c) in chars.iter().enumerate() {
        if c == ',' && chars[i + 1..].iter().find(|c| !c.is_whitespace()).is_some_and(|n| *n == '}' || *n == ']') { continue; }
        out.push(c);
    }
    serde_json::from_str(&out).ok()
}

static INFO_CACHE: Mutex<Option<HashMap<String, Option<ModInfo>>>> = Mutex::new(None);

fn stat_key(file: &Path) -> Option<String> {
    let m = fs::metadata(file).ok()?;
    let t = m.modified().ok()?.duration_since(std::time::UNIX_EPOCH).ok()?.as_millis();
    Some(format!("{}|{}", m.len(), t))
}

pub fn read_mod_info(file: &Path) -> Option<ModInfo> {
    let key = format!("{}|{}", file.display(), stat_key(file)?);
    if let Some(hit) = INFO_CACHE.lock().unwrap().get_or_insert_with(HashMap::new).get(&key) { return hit.clone(); }
    let info = (|| {
        let buf = read_entry(file, "fabric.mod.json")?;
        let text = String::from_utf8_lossy(&buf);
        let j = parse_lenient(text.trim_start_matches('\u{feff}'))?;
        let id = j["id"].as_str()?.to_string();
        let obj = |k: &str| j[k].as_object().cloned().unwrap_or_default();
        Some(ModInfo {
            name: j["name"].as_str().map(str::to_string).unwrap_or_else(|| id.clone()),
            version: match &j["version"] { Value::String(s) => s.clone(), Value::Null => String::new(), v => v.to_string() },
            description: j["description"].as_str().unwrap_or("").to_string(),
            icon_path: match &j["icon"] { Value::String(s) => Some(s.clone()), Value::Object(m) => m.values().last().and_then(|v| v.as_str()).map(str::to_string), _ => None },
            breaks: obj("breaks"),
            conflicts: obj("conflicts"),
            depends: obj("depends").keys().cloned().collect(),
            provides: j["provides"].as_array().map(|a| a.iter().filter_map(|v| v.as_str().map(str::to_string)).collect()).unwrap_or_default(),
            id,
        })
    })();
    INFO_CACHE.lock().unwrap().as_mut().unwrap().insert(key, info.clone());
    info
}

pub fn read_icon(file: &Path, icon_path: &str) -> Option<Vec<u8>> { read_entry(file, icon_path.trim_start_matches('/')) }

// ---- Vulkan check: does this jar call OpenGL itself? (VulkanMod has no OpenGL.)
const GL: &[u8] = b"org/lwjgl/opengl/GL";
fn buf_uses_gl(buf: &[u8], depth: u32) -> bool {
    zip_entries(buf, &mut |name, data| {
        if name.ends_with(".class") { return data().is_some_and(|d| d.windows(GL.len()).any(|w| w == GL)); }
        if depth < 2 && name.ends_with(".jar") { return data().is_some_and(|d| buf_uses_gl(&d, depth + 1)); }
        false
    })
}
static GL_CACHE: Mutex<Option<HashMap<String, bool>>> = Mutex::new(None);
pub fn uses_opengl(file: &Path) -> bool {
    let Some(sk) = stat_key(file) else { return false };
    let key = format!("{}|{}", sk, file.display().to_string().trim_end_matches(".disabled"));
    if let Some(&r) = GL_CACHE.lock().unwrap().get_or_insert_with(HashMap::new).get(&key) { return r; }
    let r = fs::read(file).map(|b| buf_uses_gl(&b, 0)).unwrap_or(false);
    GL_CACHE.lock().unwrap().as_mut().unwrap().insert(key, r);
    r
}

// ---- versions
fn lead_num(s: &str) -> i64 { s.chars().take_while(|c| c.is_ascii_digit()).collect::<String>().parse().unwrap_or(0) }
pub fn cmp_ver(a: &str, b: &str) -> i64 {
    let x: Vec<i64> = a.split(['.', '+', '-']).map(lead_num).collect();
    let y: Vec<i64> = b.split(['.', '+', '-']).map(lead_num).collect();
    for i in 0..x.len().max(y.len()) {
        let d = x.get(i).copied().unwrap_or(0) - y.get(i).copied().unwrap_or(0);
        if d != 0 { return d; }
    }
    0
}

/// Fabric version predicates ("*", ">=1.2", "<0.5 >0.3", "~1.2", "^1.2", "1.2.x", or an array = any of).
// ponytail: no pre-release ordering (1.0-beta == 1.0); Fabric's own check is the final word at launch.
pub fn satisfies(version: &str, pred: &Value) -> bool {
    if let Value::Array(a) = pred { return a.iter().any(|p| satisfies(version, p)); }
    let v = version.split('+').next().unwrap_or("");
    let pred = pred.as_str().map(str::to_string).unwrap_or_else(|| pred.to_string());
    pred.split_whitespace().all(|p| {
        let op = ["<=", ">=", "<", ">", "=", "~", "^"].into_iter().find(|o| p.starts_with(o)).unwrap_or("");
        let want = &p[op.len()..];
        if want == "*" || want.is_empty() { return true; }
        let mut w = want.split('+').next().unwrap_or("").to_string();
        while w.ends_with(".x") || w.ends_with(".X") || w.ends_with(".*") { w.truncate(w.len() - 2); }
        let c = cmp_ver(v, &w);
        let nums: Vec<i64> = w.split('.').map(lead_num).collect();
        let bump = |i: usize| nums.iter().take(i).enumerate().map(|(k, n)| if k == i - 1 { n + 1 } else { *n }).map(|n| n.to_string()).collect::<Vec<_>>().join(".");
        match op {
            ">=" => c >= 0, "<=" => c <= 0, ">" => c > 0, "<" => c < 0,
            "~" => c >= 0 && cmp_ver(v, &bump(nums.len().min(2))) < 0,
            "^" => c >= 0 && cmp_ver(v, &bump(1)) < 0,
            _ => if want.ends_with(['x', 'X', '*']) { cmp_ver(&v.split('.').take(nums.len()).collect::<Vec<_>>().join("."), &w) == 0 } else { c == 0 },
        }
    })
}

#[derive(Clone, Debug)]
pub struct ModEntry {
    pub info: ModInfo,
    pub file: String,
    pub enabled: bool,
    pub blocked: bool,
    pub clash: Option<String>,
}

const OFF_IN_VULKAN: &[&str] = &["sodium", "sodium-extra", "moreculling", "immediatelyfast", "iris", "reeses-sodium-options",
    "exordium", "nvidium", "betterblockentities", "distanthorizons", "voxy", "essential-container", "essential"];
fn off_in_vulkan(id: &str) -> bool { OFF_IN_VULKAN.contains(&id) || id.starts_with("xaero") }
pub const REMOVED: &[&str] = &["quick_flick", "marlowcrystal"];
const DEFAULT_OFF: &[&str] = &["controlify", "skinlayers3d", "waveycapes", "lootbeams", "cleanf3", "detailabreconst", "lambdynlights", "betternightvision", "optigui"];
const AUTO_LIBS: &[&str] = &["resourcefulconfig"];

fn is_jar(f: &str) -> bool { let l = f.to_lowercase(); l.ends_with(".jar") || l.ends_with(".jar.disabled") }
fn provides_or_is(m: &ModEntry, d: &str) -> bool { m.info.id == d || m.info.provides.iter().any(|p| p == d) }

/// Enables/disables jars for the chosen renderer (renames *.jar <-> *.jar.disabled) and returns the list.
/// overrides = { "vulkan:modid": false, ... } from settings.json.
/// write=false only computes the list (safe while the game holds the jars open).
/// Sodium Extra's fog hooks cost 5% of the render thread even with its fog settings off: not loaded until they are used (see instance.js).
fn quiet_fog(instance: &Path) {
    let dir = instance.join("config");
    let Some(o) = fs::read_to_string(dir.join("sodium-extra-options.json")).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()) else { return };
    let f = &o["render_settings"]["fog_settings"];
    let a = &f["atmospheric"];
    let used = f["advanced"] == true || f["multi_dimension_fog_control"] == true || f["protected_gameplay"]["enabled_when_allowed"] == true
        || a["distance_chunks"].as_f64().unwrap_or(0.0) != 0.0 || a["start_percent"].as_f64().unwrap_or(100.0) != 100.0
        || a["cloud_fog_percent"].as_f64().unwrap_or(100.0) != 100.0 || a["shape_mode"].as_str().unwrap_or("VANILLA") != "VANILLA";
    let file = dir.join("sodium-extra.properties");
    let was = fs::read_to_string(&file).unwrap_or_default();
    let mut now: String = was.lines().filter(|l| *l != "mixin.fog=false").collect::<Vec<_>>().join("\n").trim_end().to_string() + "\n";
    if !used { now.push_str("mixin.fog=false\n"); }
    if now != was { let _ = fs::write(&file, now); }
}

pub fn apply_renderer(mods_dir: &Path, instance: &Path, renderer: &str, overrides: &Map<String, Value>, write: bool) -> Vec<ModEntry> {
    let mut list: Vec<ModEntry> = Vec::new();
    let Ok(rd) = fs::read_dir(mods_dir) else { return list };
    // Gnetum must cache "unknown" HUD elements or Orbit's HUD redraws every frame (see instance.js).
    let g = instance.join("config").join("gnetum.json");
    if write { if let Ok(mut j) = fs::read_to_string(&g).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()).ok_or(()) {
        if j.get("map").is_some_and(|m| m.is_object()) && j["map"]["_unknown_"]["enabled"]["value"] != "ON" {
            j["map"]["_unknown_"] = serde_json::json!({ "enabled": { "value": "ON" } });
            let _ = fs::write(&g, serde_json::to_string_pretty(&j).unwrap());
        }
    } }
    if write { quiet_fog(instance); }
    let shaders_on = fs::read_to_string(instance.join("config").join("iris.properties"))
        .map(|t| t.lines().any(|l| l.split('=').next().is_some_and(|k| k.trim() == "enableShaders") && l.split('=').nth(1).is_some_and(|v| v.trim().starts_with("true"))))
        .unwrap_or(false);
    let vk = renderer == "vulkan";
    let mut files: Vec<String> = rd.flatten().map(|e| e.file_name().to_string_lossy().into_owned()).filter(|f| is_jar(f)).collect();
    files.sort();
    for f in files {
        let path = mods_dir.join(&f);
        let info = read_mod_info(&path).unwrap_or_else(|| ModInfo { id: f.clone(), name: f.clone(), ..Default::default() });
        if REMOVED.contains(&info.id.as_str()) { if write { let _ = fs::remove_file(&path); } continue; }
        let vk_clash = vk && info.id != "vulkanmod" && (info.breaks.contains_key("vulkanmod") || info.conflicts.contains_key("vulkanmod") || uses_opengl(&path));
        let blocked = (if vk { off_in_vulkan(&info.id) || vk_clash } else { info.id == "vulkanmod" }) || (info.id == "iris" && !shaders_on);
        let key = format!("{}:{}", renderer, info.id);
        let tag = DEFAULT_OFF.contains(&info.id.as_str());
        let enabled = match overrides.get(&key) { Some(v) => v.as_bool().unwrap_or(false), None => !blocked && !tag };
        let clash = (vk_clash && !off_in_vulkan(&info.id)).then(|| "Uses OpenGL directly: off in Vulkan".to_string());
        list.push(ModEntry { info, file: f, enabled, blocked, clash });
    }
    // auto libraries: on only while something enabled needs them
    let libs: Vec<usize> = (0..list.len()).filter(|&i| AUTO_LIBS.contains(&list[i].info.id.as_str()) && !list[i].blocked && !overrides.contains_key(&format!("{}:{}", renderer, list[i].info.id))).collect();
    for &l in &libs { list[l].enabled = false; }
    let mut changed = true;
    while changed {
        changed = false;
        for &l in &libs {
            if !list[l].enabled && list.iter().any(|m| m.enabled && m.info.depends.iter().any(|d| provides_or_is(&list[l], d))) { list[l].enabled = true; changed = true; }
        }
    }
    resolve_clashes(&mut list);
    // a mod that needs a switched-off mod would stop the game starting: switch it off too
    let mut changed = true;
    while changed {
        changed = false;
        let on: HashSet<String> = list.iter().filter(|m| m.enabled).flat_map(|m| std::iter::once(m.info.id.clone()).chain(m.info.provides.clone())).collect();
        for i in 0..list.len() {
            if !list[i].enabled { continue; }
            let missing = list[i].info.depends.iter().find(|d| list.iter().any(|x| provides_or_is(x, d) && !x.enabled) && !on.contains(*d)).cloned();
            if let Some(d) = missing { list[i].enabled = false; list[i].clash = Some(format!("Needs {}, which is off", d)); changed = true; }
        }
    }
    for m in list.iter_mut().filter(|_| write) {
        let base = m.file.strip_suffix(".disabled").unwrap_or(&m.file).to_string();
        let target = if m.enabled { base } else { base + ".disabled" };
        if m.file != target && fs::rename(mods_dir.join(&m.file), mods_dir.join(&target)).is_ok() { m.file = target; }
    }
    list.sort_by_key(|m| m.info.name.to_lowercase());
    list
}

fn resolve_clashes(list: &mut [ModEntry]) {
    let mut order: Vec<usize> = (0..list.len()).filter(|&i| list[i].enabled).collect();
    order.sort_by(|&a, &b| cmp_ver(&list[b].info.version, &list[a].info.version).cmp(&0));
    let mut on: HashMap<String, usize> = HashMap::new();
    for i in order {
        if let Some(&first) = on.get(&list[i].info.id) { list[i].enabled = false; list[i].clash = Some(format!("Older copy of {}", list[first].info.name)); } else { on.insert(list[i].info.id.clone(), i); }
    }
    for a in 0..list.len() {
        if !list[a].enabled { continue; }
        for (id, pred) in list[a].info.breaks.clone() {
            if let Some(&b) = on.get(&id) {
                if b != a && list[b].enabled && satisfies(&list[b].info.version, &pred) { list[b].enabled = false; list[b].clash = Some(format!("Clashes with {}", list[a].info.name)); }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn versions() {
        assert!(cmp_ver("1.21.11", "1.21.2") > 0);
        assert!(satisfies("0.6.8", &Value::from(">=0.6 <0.7")));
        assert!(!satisfies("0.7.0", &Value::from("~0.6")));
        assert!(satisfies("1.21.11", &Value::from("1.21.x")));
        assert!(satisfies("2.0", &Value::from("*")));
        assert!(!satisfies("1.0", &serde_json::json!(["2.x", ">3"])));
    }
    /// Malformed zips never panic: a valid stored zip, then every truncation and a sweep of single-byte corruptions.
    #[test]
    fn hostile_zip_never_panics() {
        let z = { use std::io::Write; let mut w = flate2::write::DeflateEncoder::new(Vec::new(), flate2::Compression::best()); w.write_all(&vec![0u8; 80 << 20]).unwrap(); w.finish().unwrap() };
        assert!(inflate(8, &z).is_none(), "deflate bomb must be refused");
        let body = b"hello"; let name = b"a.txt";
        let mut b = vec![];
        let le16 = |z: &mut Vec<u8>, v: u16| z.extend(v.to_le_bytes());
        let le32 = |z: &mut Vec<u8>, v: u32| z.extend(v.to_le_bytes());
        le32(&mut b, 0x04034b50); for _ in 0..5 { le16(&mut b, 0); } le32(&mut b, 0); le32(&mut b, 5); le32(&mut b, 5); le16(&mut b, 5); le16(&mut b, 0);
        b.extend(name); b.extend(body);
        let cd = b.len() as u32;
        le32(&mut b, 0x02014b50); for _ in 0..4 { le16(&mut b, 0); } le16(&mut b, 0); le16(&mut b, 0); le32(&mut b, 0); le32(&mut b, 5); le32(&mut b, 5);
        le16(&mut b, 5); for _ in 0..4 { le16(&mut b, 0); } le32(&mut b, 0); le32(&mut b, 0); b.extend(name);
        let cdl = b.len() as u32 - cd;
        le32(&mut b, 0x06054b50); for _ in 0..2 { le16(&mut b, 0); } le16(&mut b, 1); le16(&mut b, 1); le32(&mut b, cdl); le32(&mut b, cd); le16(&mut b, 0);
        let mut got = None;
        zip_entries(&b, &mut |n, d| { if n == "a.txt" { got = d(); } false });
        assert_eq!(got.as_deref(), Some(&body[..]));
        let dir = std::env::temp_dir().join(format!("orbit-zipfuzz-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let f = dir.join("z.zip");
        fs::write(&f, &b).unwrap();
        assert_eq!(read_entry(&f, "a.txt").as_deref(), Some(&body[..]));
        for cut in 0..b.len() { zip_entries(&b[..cut], &mut |_, d| { d(); false }); }
        for i in 0..b.len() { for v in [0u8, 0x7f, 0xff] {
            let mut m = b.clone(); m[i] = v;
            zip_entries(&m, &mut |_, d| { d(); false });
            fs::write(&f, &m).unwrap(); read_entry(&f, "a.txt");
        } }
        let _ = fs::remove_dir_all(&dir);
    }
}

#[cfg(test)]
mod real {
    /// Read-only: does the native renderer pass agree with the jar states the node launcher left? `cargo test -- --ignored`
    #[test]
    #[ignore]
    fn agrees_with_disk() {
        let home = std::path::PathBuf::from(std::env::var("USERPROFILE").unwrap());
        let s: serde_json::Value = serde_json::from_str(&std::fs::read_to_string(home.join(".orbit\\settings.json")).unwrap()).unwrap();
        let inst = home.join(".orbit\\instance");
        let list = super::apply_renderer(&inst.join("mods"), &inst, s["renderer"].as_str().unwrap(), s["overrides"].as_object().unwrap(), false);
        let mut bad = 0;
        for m in &list { if m.enabled == m.file.ends_with(".disabled") { bad += 1; println!("DIFFERS {} enabled={} file={}", m.info.id, m.enabled, m.file); } }
        println!("{} mods, {} differ", list.len(), bad);
    }
}
