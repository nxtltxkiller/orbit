// Turns the Fabric + vanilla version JSONs already in .minecraft into a java command line
// (port of src/game.js buildLaunch: same flags, same order, same agent wiring).
use crate::mods::cmp_ver;
use serde_json::{Map, Value};
use std::collections::HashSet;
use std::fs;
use std::path::{Path, PathBuf};

pub struct Paths { pub mc: PathBuf, pub data: PathBuf, pub instance: PathBuf, pub natives: PathBuf, pub nio_tmp: PathBuf, pub agent: Option<PathBuf>, pub assets: Option<PathBuf> }

impl Paths {
    pub fn new() -> Self {
        let home = PathBuf::from(std::env::var("USERPROFILE").unwrap_or_else(|_| ".".into()));
        let appdata = std::env::var("APPDATA").map(PathBuf::from).unwrap_or_else(|_| home.join("AppData\\Roaming"));
        let data = home.join(".orbit");
        // The agent jar: next to this exe, then the installed Orbit, then the source tree.
        let exe_dir = std::env::current_exe().ok().and_then(|p| p.parent().map(Path::to_path_buf)).unwrap_or_default();
        let local = std::env::var("LOCALAPPDATA").map(PathBuf::from).unwrap_or_default();
        let agent = std::env::var("ORBIT_AGENT_JAR").ok().map(PathBuf::from).into_iter()
            .chain([exe_dir.join("agent\\stutter-agent.jar"), local.join("Programs\\Orbit\\resources\\app\\agent\\stutter-agent.jar"),
                home.join("Downloads\\orbit\\agent\\stutter-agent.jar")])
            .find(|p| p.exists());
        // Orbit's assets folder (packs, capes, skins): same places as the agent.
        let assets = [exe_dir.join("assets"), local.join("Programs\\Orbit\\resources\\app\\assets"), home.join("Downloads\\orbit\\assets")].into_iter().find(|p| p.is_dir());
        Paths { mc: appdata.join(".minecraft"), instance: data.join("instance"), natives: data.join("natives"), nio_tmp: "C:\\ProgramData\\Orbit".into(), data, agent, assets }
    }
    pub fn mods(&self) -> PathBuf { self.instance.join("mods") }
}

pub struct Account { pub name: String, pub uuid: String, pub token: String, pub kind: &'static str, pub xuid: String }

pub fn offline_uuid(name: &str) -> String {
    let mut h = md5::compute(format!("OfflinePlayer:{name}")).0;
    h[6] = (h[6] & 0x0f) | 0x30;
    h[8] = (h[8] & 0x3f) | 0x80;
    h.iter().map(|b| format!("{b:02x}")).collect()
}

fn read_json(p: &Path) -> Result<Value, String> {
    serde_json::from_str(&fs::read_to_string(p).map_err(|e| format!("{}: {e}", p.display()))?).map_err(|e| format!("{}: {e}", p.display()))
}

pub fn find_fabric_version(p: &Paths, mc: &str, loader: &str) -> Result<String, String> {
    let dir = p.mc.join("versions");
    let prefix = "fabric-loader-";
    let suffix = format!("-{mc}");
    let mut ids: Vec<(String, String)> = fs::read_dir(&dir).map_err(|e| format!("{}: {e}", dir.display()))?.flatten()
        .map(|e| e.file_name().to_string_lossy().into_owned())
        .filter_map(|n| {
            let ver = n.strip_prefix(prefix)?.strip_suffix(&suffix)?.to_string();
            (ver.chars().all(|c| c.is_ascii_digit() || c == '.') && dir.join(&n).join(format!("{n}.json")).exists()).then_some((ver, n))
        }).collect();
    ids.sort_by(|a, b| cmp_ver(&a.0, &b.0).cmp(&0));
    let pinned = format!("fabric-loader-{loader}-{mc}");
    if !loader.is_empty() && ids.iter().any(|i| i.1 == pinned) { return Ok(pinned); }
    ids.pop().map(|i| i.1).ok_or(format!("No Fabric profile for {mc} in {}", dir.display()))
}

struct Version { id: String, main_class: String, libraries: Vec<Value>, game: Vec<Value>, jvm: Vec<Value>, client_jar: PathBuf, asset_index: String, java_major: u64 }

fn load_version(p: &Paths, id: &str) -> Result<Version, String> {
    let j = read_json(&p.mc.join("versions").join(id).join(format!("{id}.json")))?;
    let arr = |v: &Value| v.as_array().cloned().unwrap_or_default();
    let Some(parent_id) = j["inheritsFrom"].as_str() else {
        return Ok(Version {
            id: id.into(), main_class: j["mainClass"].as_str().unwrap_or("").into(), libraries: arr(&j["libraries"]),
            game: arr(&j["arguments"]["game"]), jvm: arr(&j["arguments"]["jvm"]),
            client_jar: p.mc.join("versions").join(id).join(format!("{id}.jar")),
            asset_index: j["assetIndex"]["id"].as_str().unwrap_or("").into(), java_major: j["javaVersion"]["majorVersion"].as_u64().unwrap_or(21),
        });
    };
    let mut v = load_version(p, parent_id)?;
    v.id = id.into();
    if let Some(m) = j["mainClass"].as_str() { v.main_class = m.into(); }
    // Child libraries first so Fabric's versions win the de-duplication.
    v.libraries = [arr(&j["libraries"]), v.libraries].concat();
    v.game.extend(arr(&j["arguments"]["game"]));
    v.jvm.extend(arr(&j["arguments"]["jvm"]));
    Ok(v)
}

pub(crate) fn rules_allow(rules: &Value, features: &Map<String, Value>) -> bool {
    let Some(rules) = rules.as_array().filter(|r| !r.is_empty()) else { return true };
    let mut allow = false;
    for r in rules {
        let mut matched = true;
        if let Some(os) = r["os"].as_object() {
            if os.get("name").and_then(Value::as_str).is_some_and(|n| n != "windows") { matched = false; }
            if os.get("arch").and_then(Value::as_str).is_some_and(|a| a != "x86_64") { matched = false; }
        }
        if let Some(f) = r["features"].as_object() {
            for (k, v) in f { if features.get(k).and_then(Value::as_bool).unwrap_or(false) != v.as_bool().unwrap_or(false) { matched = false; } }
        }
        if matched { allow = r["action"] == "allow"; }
    }
    allow
}

fn library_path(lib: &Value) -> String {
    if let Some(p) = lib["downloads"]["artifact"]["path"].as_str() { return p.into(); }
    let parts: Vec<&str> = lib["name"].as_str().unwrap_or("").split(':').collect();
    let (g, a, v) = (parts.first().copied().unwrap_or(""), parts.get(1).copied().unwrap_or(""), parts.get(2).copied().unwrap_or(""));
    let c = parts.get(3).map(|c| format!("-{c}")).unwrap_or_default();
    format!("{}/{a}/{v}/{a}-{v}{c}.jar", g.replace('.', "/"))
}

fn classpath(p: &Paths, v: &Version) -> (Vec<PathBuf>, Vec<PathBuf>) {
    let (mut seen, mut jars, mut missing) = (HashSet::new(), Vec::new(), Vec::new());
    let none = Map::new();
    for lib in &v.libraries {
        if !rules_allow(&lib["rules"], &none) { continue; }
        let parts: Vec<&str> = lib["name"].as_str().unwrap_or("").split(':').collect();
        let classifier = parts.get(3).copied().unwrap_or("");
        // same rule as x64, wrong CPU
        if ["windows", "linux", "macos"].iter().any(|o| classifier.starts_with(&format!("natives-{o}-"))) && ["arm64", "arm32", "x86"].iter().any(|c| classifier.ends_with(&format!("-{c}"))) { continue; }
        if lib["downloads"]["artifact"].is_null() && !lib["downloads"]["classifiers"].is_null() { continue; }
        if !seen.insert(format!("{}:{}:{}", parts.first().unwrap_or(&""), parts.get(1).unwrap_or(&""), classifier)) { continue; }
        let file = p.mc.join("libraries").join(library_path(lib).replace('/', "\\"));
        if file.exists() { jars.push(file) } else { missing.push(file) }
    }
    if !v.client_jar.exists() { missing.push(v.client_jar.clone()); }
    jars.push(v.client_jar.clone());
    (jars, missing)
}

fn expand(list: &[Value], vars: &[(&str, String)], features: &Map<String, Value>) -> Vec<String> {
    let mut out = Vec::new();
    for a in list {
        match a {
            Value::String(s) => out.push(s.clone()),
            _ if rules_allow(&a["rules"], features) => match &a["value"] {
                Value::String(s) => out.push(s.clone()),
                Value::Array(xs) => out.extend(xs.iter().filter_map(|x| x.as_str().map(str::to_string))),
                _ => {}
            },
            _ => {}
        }
    }
    out.into_iter().map(|mut s| { for (k, v) in vars { s = s.replace(&format!("${{{k}}}"), v); } s }).collect()
}

pub fn rules_allow_pub(rules: &Value) -> bool { rules_allow(rules, &Map::new()) }

/// True when the Fabric profile, every library (and old-version native jar), the client jar and the asset index are on disk.
pub fn complete(p: &Paths, mc: &str, loader: &str) -> bool { game_complete(p, mc, loader) }

/// Reads the files a start needs (Java, Minecraft, libraries, mods) once, so Windows already has them in memory when Java
/// asks: a start with cold files takes several seconds longer. `s` = settings.json.
pub fn prefetch(p: &Paths, s: &Value) {
    let mc = s["gameVersion"].as_str().unwrap_or("1.21.11");
    let loader = match s["loaderVersion"].as_str() { Some("auto") | None => "", Some(l) => l };
    let mut files: Vec<PathBuf> = find_fabric_version(p, mc, loader).and_then(|id| load_version(p, &id)).map(|v| { let java = find_java(p, v.java_major); let mut f = classpath(p, &v).0; f.extend(java); f }).unwrap_or_default();
    if let Some(bin) = files.last().filter(|f| f.ends_with("javaw.exe")).and_then(|f| f.parent()).map(Path::to_path_buf) {
        files.extend([bin.join("server\\jvm.dll"), bin.join("server\\classes.jsa"), bin.join("server\\classes_coh.jsa"), bin.with_file_name("lib").join("modules")]);
    }
    files.extend(p.agent.clone());
    let jars = |dir: PathBuf, deep: bool| fs::read_dir(dir).into_iter().flatten().flatten().map(|e| e.path()).flat_map(|f| if deep && f.is_dir() { fs::read_dir(f).into_iter().flatten().flatten().map(|e| e.path()).collect() } else { vec![f] })
        .filter(|f| f.extension().is_some_and(|x| x == "jar")).collect::<Vec<_>>();
    files.extend(jars(p.mods(), false));
    files.extend(jars(p.instance.join(".fabric\\processedMods"), false));
    files.extend(jars(p.instance.join(".fabric\\remappedJars"), true));
    let next = std::sync::atomic::AtomicUsize::new(0);
    std::thread::scope(|sc| for _ in 0..3 { sc.spawn(|| {
        let mut buf = vec![0u8; 1 << 20];
        while let Some(f) = files.get(next.fetch_add(1, std::sync::atomic::Ordering::Relaxed)) {
            if let Ok(mut f) = fs::File::open(f) { while std::io::Read::read(&mut f, &mut buf).is_ok_and(|n| n > 0) {} }
        }
    }); });
}

pub fn java_major(exe: &Path) -> u32 {
    let rel = exe.parent().and_then(Path::parent).map(|d| d.join("release"));
    rel.and_then(|r| fs::read_to_string(r).ok())
        .and_then(|t| t.split("JAVA_VERSION=\"").nth(1).map(|s| s.chars().take_while(char::is_ascii_digit).collect::<String>()))
        .and_then(|n| n.parse().ok()).unwrap_or(0)
}

/// Same order as game.js findJava: Orbit's own Java 25, then installed 25, bundled/installed 21, Lunar's.
pub fn find_java(p: &Paths, min: u64) -> Result<PathBuf, String> {
    let own = p.data.join("runtime\\jre25\\bin\\javaw.exe");
    if own.exists() { return Ok(own); }
    let roots = ["C:\\Program Files\\Eclipse Adoptium", "C:\\Program Files\\Java", "C:\\Program Files\\Zulu", "C:\\Program Files\\Microsoft"];
    let bundled = std::env::current_exe().ok().and_then(|e| e.parent().map(|d| d.join("jre\\bin\\javaw.exe")));
    for ver in ["25", "21"].into_iter().filter(|v| v.parse::<u64>().unwrap() >= min) {
        if ver == "21" { if let Some(b) = bundled.as_ref().filter(|b| b.exists()) { return Ok(b.clone()); } }
        for root in roots {
            let Ok(rd) = fs::read_dir(root) else { continue };
            let mut dirs: Vec<String> = rd.flatten().map(|e| e.file_name().to_string_lossy().into_owned()).filter(|d| {
                let l = d.to_lowercase();   // (jdk|jre|zulu)[-_]?<ver>\b
                ["jdk", "jre", "zulu"].iter().flat_map(|k| ["-", "_", ""].map(|sep| format!("{k}{sep}{ver}")))
                    .any(|pat| l.match_indices(&pat).any(|(i, _)| !l[i + pat.len()..].starts_with(|c: char| c.is_alphanumeric() || c == '_')))
            }).collect();
            dirs.sort();
            for d in dirs.iter().rev() {
                let exe = Path::new(root).join(d).join("bin\\javaw.exe");
                if exe.exists() { return Ok(exe); }
            }
        }
    }
    // Lunar's bundled Zulu 21 (~/.lunarclient/jre/<hash>/zulu21*/bin/javaw.exe), like game.js
    if min <= 21 {
        let lunar = PathBuf::from(std::env::var("USERPROFILE").unwrap_or_default()).join(".lunarclient\\jre");
        for h in fs::read_dir(&lunar).into_iter().flatten().flatten() {
            for d in fs::read_dir(h.path()).into_iter().flatten().flatten() {
                let exe = d.path().join("bin\\javaw.exe");
                if d.file_name().to_string_lossy().to_lowercase().contains("zulu21") && exe.exists() { return Ok(exe); }
            }
        }
    }
    Err(format!("No Java {min} found. Install Temurin {min} or set the Java path in Settings."))
}

pub fn split_args(s: &str) -> Vec<String> {
    let (mut out, mut cur, mut quoted) = (Vec::new(), String::new(), false);
    for c in s.chars() {
        match c {
            '"' => quoted = !quoted,
            c if c.is_whitespace() && !quoted => { if !cur.is_empty() { out.push(std::mem::take(&mut cur)); } }
            c => cur.push(c),
        }
    }
    if !cur.is_empty() { out.push(cur); }
    out
}

pub struct Launch { pub java: PathBuf, pub args: Vec<String>, pub cwd: PathBuf }

/// Another instance (modpack, speedrun, custom; pages/packs): its own folder, Minecraft and Fabric versions,
/// and none of Orbit's own setup (no agent, no bot, no quick play, no shared resource-pack folder).
#[derive(Clone, Debug)]
pub struct Alt { pub mc: String, pub loader: String, pub game_dir: PathBuf }

/// Minecraft before 1.19 lists LWJGL's DLLs as "natives" classifier jars the launcher unpacks itself.
pub(crate) fn native_download(lib: &Value) -> Option<&Value> {
    let key = lib["natives"]["windows"].as_str()?;
    if !rules_allow(&lib["rules"], &Map::new()) { return None; }
    lib["downloads"]["classifiers"].get(key.replace("${arch}", "64")).filter(|c| c.is_object())
}

/// Unpacks an old version's native jars into natives/<version>; None when it has none (1.19+).
fn legacy_natives(p: &Paths, v: &Version) -> Result<Option<PathBuf>, String> {
    let out = p.natives.join(&v.id);
    let mut any = false;
    for lib in &v.libraries {
        let Some(c) = native_download(lib) else { continue };
        any = true;
        let file = p.mc.join("libraries").join(c["path"].as_str().unwrap_or("").replace('/', "\\"));
        let buf = fs::read(&file).map_err(|_| format!("Missing game files:\n{}", file.display()))?;
        crate::mods::zip_entries(&buf, &mut |name, data| {
            if name.ends_with('/') || name.starts_with("META-INF") { return false; }
            let to = out.join(Path::new(name).file_name().unwrap_or_default());
            if !to.exists() { if let Some(d) = data() { let _ = fs::create_dir_all(&out); let _ = fs::write(&to, d); } }
            false
        });
    }
    Ok(any.then_some(out))
}

/// True when the Fabric profile, every library (and old-version native jar), the client jar and the asset index are on disk.
pub fn game_complete(p: &Paths, mc: &str, loader: &str) -> bool {
    let Ok(id) = find_fabric_version(p, mc, loader) else { return false };
    let Ok(v) = load_version(p, &id) else { return false };
    classpath(p, &v).1.is_empty()
        && v.libraries.iter().filter_map(native_download).all(|c| p.mc.join("libraries").join(c["path"].as_str().unwrap_or("").replace('/', "\\")).exists())
        && p.mc.join("assets\\indexes").join(format!("{}.json", v.asset_index)).exists()
}

/// settings = the whole settings.json object.
pub fn build_launch(p: &Paths, acc: &Account, s: &Value, server: &str, bot: bool) -> Result<Launch, String> { build_launch_for(p, acc, s, server, bot, None) }

pub fn build_launch_for(p: &Paths, acc: &Account, s: &Value, server: &str, bot: bool, alt: Option<&Alt>) -> Result<Launch, String> {
    let mc = alt.map(|a| a.mc.as_str()).unwrap_or_else(|| s["gameVersion"].as_str().unwrap_or("1.21.11"));
    let loader = match alt { Some(a) => a.loader.as_str(), None => match s["loaderVersion"].as_str() { Some("auto") | None => "", Some(l) => l } };
    let game_dir = alt.map(|a| a.game_dir.clone()).unwrap_or_else(|| p.instance.clone());
    let (server, bot) = if alt.is_some() { ("", false) } else { (server, bot) };
    let id = find_fabric_version(p, mc, loader)?;
    let v = load_version(p, &id)?;
    let (jars, missing) = classpath(p, &v);
    if !missing.is_empty() { return Err(format!("Missing game files:\n{}", missing.iter().map(|m| m.display().to_string()).collect::<Vec<_>>().join("\n"))); }
    let _ = fs::create_dir_all(&p.natives);
    let natives = legacy_natives(p, &v)?.unwrap_or_else(|| p.natives.clone());
    let _ = fs::create_dir_all(&p.nio_tmp);
    let quick_server = if !server.is_empty() && server.chars().all(|c| c.is_alphanumeric() || "_.-:[]".contains(c)) { server } else { "" };
    let mut features = Map::new();
    features.insert("is_quick_play_multiplayer".into(), Value::Bool(!quick_server.is_empty()));
    features.insert("is_quick_play_singleplayer".into(), Value::Bool(false));
    let cp = jars.iter().map(|j| j.display().to_string()).collect::<Vec<_>>().join(";");
    let vars: Vec<(&str, String)> = vec![
        ("natives_directory", natives.display().to_string()), ("launcher_name", "Orbit".into()), ("launcher_version", "1.0".into()),
        ("classpath", cp), ("classpath_separator", ";".into()), ("library_directory", p.mc.join("libraries").display().to_string()),
        ("auth_player_name", acc.name.clone()), ("version_name", id.clone()), ("game_directory", game_dir.display().to_string()),
        ("assets_root", p.mc.join("assets").display().to_string()), ("assets_index_name", v.asset_index.clone()),
        ("auth_uuid", acc.uuid.clone()), ("auth_access_token", acc.token.clone()), ("clientid", s["clientId"].as_str().unwrap_or("0").into()),
        ("auth_xuid", acc.xuid.clone()), ("user_type", acc.kind.into()), ("version_type", "release".into()),
        ("quickPlayMultiplayer", quick_server.into()), ("quickPlaySingleplayer", String::new()),
    ];
    let ram = s["ramMb"].as_u64().unwrap_or(4096).max(1024);
    let java = match s["javaPath"].as_str().filter(|j| !j.is_empty()) { Some(j) => PathBuf::from(j), None => find_java(p, v.java_major)? };
    let major = java_major(&java);
    // A fixed, pre-touched heap kills the JVM at start when Windows can't commit it: only with room to spare.
    let fixed = s["fixedHeap"].as_bool().unwrap_or(false) && crate::sys::mem_mb().0 > ram + 3072;
    let mut gc: Vec<&str> = match s["gc"].as_str().unwrap_or("g1") {
        "zgc" => if major >= 23 { vec!["-XX:+UseZGC"] } else { vec!["-XX:+UseZGC", "-XX:+ZGenerational"] },
        "shenandoah" if major >= 25 => vec!["-XX:+UseShenandoahGC", "-XX:ShenandoahGCMode=generational"],
        "g1x" => vec!["-XX:+UseG1GC", "-XX:MaxGCPauseMillis=30", "-XX:+ParallelRefProcEnabled", "-XX:G1HeapRegionSize=16M", "-XX:+UnlockExperimentalVMOptions", "-XX:G1NewSizePercent=40", "-XX:G1MaxNewSizePercent=60", "-XX:G1ReservePercent=15", "-XX:G1MixedGCCountTarget=4"],
        _ => vec!["-XX:+UseG1GC", "-XX:MaxGCPauseMillis=50", "-XX:+ParallelRefProcEnabled", "-XX:G1HeapRegionSize=16M"],
    };
    if fixed && gc[0] == "-XX:+UseG1GC" { gc.extend(["-XX:-G1UseAdaptiveIHOP", "-XX:InitiatingHeapOccupancyPercent=40"]); }   // see scans in game.js
    let mut jvm: Vec<String> = vec![format!("-Xmx{ram}M"), format!("-Xms{}M", if fixed { ram } else { ram.min(1024) })];
    jvm.extend(gc.iter().map(|g| g.to_string()));
    jvm.push("-XX:+UseStringDeduplication".into());
    if fixed { jvm.push("-XX:+AlwaysPreTouch".into()); }
    jvm.push("-XX:+PerfDisableSharedMem".into());
    if major >= 25 { jvm.push("-XX:+UseCompactObjectHeaders".into()); }
    jvm.push("-XX:+DisableExplicitGC".into());
    // crash logs in Orbit's own folder, not the game dir (JVM falls back to its default if the folder is missing)
    jvm.push(format!("-XX:ErrorFile={}", p.data.join("logs").join("hs_err_%p.log").display()));
    jvm.push(format!("-Djdk.net.unixdomain.tmpdir={}", p.nio_tmp.display()));
    if let Some(agent) = p.agent.as_ref().filter(|_| mc == "1.21.11" && alt.is_none()) { // the agent's hooks are built for one version
        jvm.push(format!("-javaagent:{}", agent.display()));
        jvm.push(format!("-Dfabric.systemLibraries={}", agent.display()));
        if s["stutterMeter"] == false { jvm.push("-Dorbit.meter=off".into()); }
        let phone = agent.with_file_name("pocket-phone.jar"); // loaded from here, so only Orbit has it; off until switched on in Right Shift
        // it needs Fabric API, and a missing dependency would stop the whole game from starting
        let api = std::fs::read_dir(p.instance.join("mods")).is_ok_and(|d| d.flatten().any(|f| { let n = f.file_name().to_string_lossy().to_lowercase(); n.starts_with("fabric-api-") && n.ends_with(".jar") }));
        let mut extra: Vec<String> = Vec::new();
        if api && phone.exists() { extra.push(phone.display().to_string()); }
        let crowd = agent.with_file_name("orbit-crowd.jar"); // crowd-mod: players, items and name tags for far less work, on both renderers
        if crowd.exists() { extra.push(crowd.display().to_string()); }
        // Orbit Vulkan (vulkan-mod): made for this exact VulkanMod; next to another one Fabric would refuse to start
        let vk = agent.with_file_name("orbit-vulkan.jar");
        let vkmod = || std::fs::read_dir(p.instance.join("mods")).is_ok_and(|d| d.flatten().any(|f| { let n = f.file_name().to_string_lossy().to_lowercase();
            n.starts_with("vulkanmod") && n.ends_with(".jar") && crate::mods::read_mod_info(&f.path()).is_some_and(|m| m.id == "vulkanmod" && m.version == "0.6.8+1.21.11") }));
        if s["renderer"] == "vulkan" && vk.exists() && vkmod() { extra.push(vk.display().to_string()); }
        if !extra.is_empty() { jvm.push(format!("-Dfabric.addMods={}", extra.join(";"))); }
    }
    if let Some(tier) = s["hw"]["tier"].as_str() { jvm.push(format!("-Dorbit.hw.tier={tier}")); jvm.push(format!("-Dorbit.hw.threads={}", s["hw"]["threads"].as_u64().unwrap_or(0))); }
    jvm.extend(split_args(s["extraJvmArgs"].as_str().unwrap_or("")));
    if alt.is_none() {   // Orbit's own flags (AI pilot, Lite mode): the main game only
        if bot { jvm.push(format!("-Dorbit.ai.dir={}", p.data.join("ai").display())); } else { jvm.push("-Dorbit.ai.off=true".into()); }
        if s["standby"] == true { jvm.push("-Dorbit.standby=true".into()); }
        if s["fpsPreset"] == "lowend" { jvm.push("-Dorbit.lite=true".into()); }
    }
    jvm.extend(expand(&v.jvm, &vars, &features));
    let mut args = jvm;
    args.push(v.main_class.clone());
    args.extend(expand(&v.game, &vars, &features));
    // Resource packs live behind a junction: give Minecraft the real folder.
    if let Some(real) = fs::canonicalize(p.instance.join("resourcepacks")).ok().filter(|_| alt.is_none()) {
        let r = real.display().to_string();
        args.extend(["--resourcePackDir".into(), r.strip_prefix("\\\\?\\").unwrap_or(&r).to_string()]);
    }
    Ok(Launch { java, args, cwd: game_dir })
}

#[cfg(test)]
mod tests {
    #[test]
    fn offline() { assert_eq!(super::offline_uuid("Notch"), "b50ad385829d3141a2167e7d7539ba7f"); }
    #[test]
    fn args() { assert_eq!(super::split_args(r#"-Da=1  "-Dp=C:\a b" -X"#), vec!["-Da=1", r"-Dp=C:\a b", "-X"]); }
}
