'use strict';
// Turns the Fabric + vanilla version JSONs already in .minecraft into a java
// command line. Nothing is downloaded: every library and asset is local.
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const P = require('./paths');
const PHONE = path.join(path.dirname(P.AGENT), 'pocket-phone.jar'), VULKAN = path.join(path.dirname(P.AGENT), 'orbit-vulkan.jar'), CROWD = path.join(path.dirname(P.AGENT), 'orbit-crowd.jar');
// the phone needs Fabric API, and a missing dependency would stop the whole game from starting
const hasFabricApi = () => { try { return fs.readdirSync(path.join(P.INSTANCE, 'mods')).some(f => /^fabric-api-.*\.jar$/i.test(f)); } catch { return false; } };

const readJson = p => JSON.parse(fs.readFileSync(p, 'utf8'));
// Mojang's name for this OS in library and argument rules (Orbit runs on Windows and on Submergeble OS).
const OS_NAME = process.platform === 'win32' ? 'windows' : process.platform === 'darwin' ? 'osx' : 'linux';

function cmpVer(a, b) {
  const x = String(a).split(/[.+-]/).map(n => parseInt(n, 10) || 0);
  const y = String(b).split(/[.+-]/).map(n => parseInt(n, 10) || 0);
  for (let i = 0; i < Math.max(x.length, y.length); i++) {
    const d = (x[i] || 0) - (y[i] || 0);
    if (d) return d;
  }
  return 0;
}

function findFabricVersion(mc = P.MC_VERSION, loader = P.LOADER_VERSION) {
  const dir = path.join(P.MC, 'versions');
  const re = new RegExp(`^fabric-loader-([\\d.]+)-${mc.replace(/\./g, '\\.')}$`);
  const ids = fs.readdirSync(dir)
    .filter(n => re.test(n) && fs.existsSync(path.join(dir, n, n + '.json')))
    .sort((a, b) => cmpVer(a.match(re)[1], b.match(re)[1]));
  if (!ids.length) throw new Error(`No Fabric profile for ${mc} in ${dir}`);
  const pinned = `fabric-loader-${loader}-${mc}`;
  return loader && ids.includes(pinned) ? pinned : ids.pop();
}

function loadVersion(id) {
  const json = readJson(path.join(P.MC, 'versions', id, id + '.json'));
  if (!json.inheritsFrom) {
    return { ...json, clientJar: path.join(P.MC, 'versions', id, id + '.jar') };
  }
  const parent = loadVersion(json.inheritsFrom);
  return {
    ...parent,
    id,
    mainClass: json.mainClass || parent.mainClass,
    // Child libraries first so Fabric's versions win the de-duplication below.
    libraries: [...(json.libraries || []), ...(parent.libraries || [])],
    arguments: {
      game: [...(parent.arguments?.game || []), ...(json.arguments?.game || [])],
      jvm: [...(parent.arguments?.jvm || []), ...(json.arguments?.jvm || [])],
    },
  };
}

function rulesAllow(rules, features = {}) {
  if (!rules || !rules.length) return true;
  let allow = false;
  for (const r of rules) {
    let match = true;
    if (r.os) {
      if (r.os.name && r.os.name !== OS_NAME) match = false;
      if (r.os.arch && r.os.arch !== 'x86_64') match = false; // Mojang's "x86" means 32-bit
    }
    if (r.features) {
      for (const [k, v] of Object.entries(r.features)) if (!!features[k] !== v) match = false;
    }
    if (match) allow = r.action === 'allow';
  }
  return allow;
}

function libraryPath(lib) {
  if (lib.downloads?.artifact?.path) return lib.downloads.artifact.path;
  const [group, artifact, version, classifier] = lib.name.split(':');
  return [...group.split('.'), artifact, version, `${artifact}-${version}${classifier ? '-' + classifier : ''}.jar`].join('/');
}

function classpath(version) {
  const seen = new Set();
  const jars = [];
  const missing = [];
  for (const lib of version.libraries) {
    if (!rulesAllow(lib.rules)) continue;
    const [group, artifact, , classifier = ''] = lib.name.split(':');
    if (/natives-(windows|linux|macos)-(arm64|arm32|x86)$/.test(classifier)) continue; // same rule as x64, wrong CPU
    if (!lib.downloads?.artifact && lib.downloads?.classifiers) continue;   // natives-only entry (old versions): unpacked, not on the classpath
    const key = `${group}:${artifact}:${classifier}`;
    if (seen.has(key)) continue;
    seen.add(key);
    const file = path.join(P.MC, 'libraries', libraryPath(lib));
    (fs.existsSync(file) ? jars : missing).push(file);
  }
  if (!fs.existsSync(version.clientJar)) missing.push(version.clientJar);
  jars.push(version.clientJar);
  return { jars, missing };
}

function expand(list, vars, features) {
  const out = [];
  for (const a of list) {
    if (typeof a === 'string') out.push(a);
    else if (rulesAllow(a.rules, features)) out.push(...[].concat(a.value));
  }
  return out.map(s => s.replace(/\$\{(\w+)\}/g, (m, k) => (k in vars ? vars[k] : m)));
}

// Java 21 first: it is what 1.21.11's LWJGL supports. Java 25 benchmarked ~6% more FPS here with the
// same near-zero ZGC pauses, but LWJGL warns its JNI version is unsupported ("may result in a crash")
// and a Java 25 test run died with VK_ERROR_DEVICE_LOST (2026-09-27), so it is only the fallback.
function findJava(min = 21) {
  if (process.platform !== 'win32') return findJavaUnix(min);
  // The installer ships a trimmed Temurin 21 next to Orbit.exe, so a fresh PC needs no Java of its own.
  const bundled = path.join(path.dirname(process.execPath), 'jre', 'bin', 'javaw.exe');
  // An installed Java 25 goes first: compact object headers + a newer JIT gave 10-40% more FPS than 21 here.
  const roots =['C:\\Program Files\\Eclipse Adoptium', 'C:\\Program Files\\Java', 'C:\\Program Files\\Zulu', 'C:\\Program Files\\Microsoft'];
  if (require('./runtime').ready()) return require('./runtime').javaw();   // Orbit's own Java 25 (src/runtime.js)
  for (const ver of ['25', '21'].filter(v => +v >= min)) {
    if (ver === '21' && fs.existsSync(bundled)) return bundled;
    for (const root of roots) {
      let dirs = [];
      try { dirs = fs.readdirSync(root); } catch { continue; }
      for (const d of dirs.filter(d => new RegExp(`(jdk|jre|zulu)[-_]?${ver}\\b`, 'i').test(d)).sort().reverse()) {
        const exe = path.join(root, d, 'bin', 'javaw.exe');
        if (fs.existsSync(exe)) return exe;
      }
    }
  }
  const lunarJre = path.join(os.homedir(), '.lunarclient', 'jre');
  if (min <= 21) try {
    for (const h of fs.readdirSync(lunarJre)) {
      for (const d of fs.readdirSync(path.join(lunarJre, h)).filter(d => /zulu21/i.test(d))) {
        const exe = path.join(lunarJre, h, d, 'bin', 'javaw.exe');
        if (fs.existsSync(exe)) return exe;
      }
    }
  } catch {}
  if (min > 21) throw new Error(`Minecraft ${P.MC_VERSION} needs Java ${min}. Install Temurin ${min} or set the Java path in Settings.`);
  throw new Error('No Java 21 found. Install Temurin 21 or set the Java path in Settings.');
}

// Linux: the distribution's JREs live in /usr/lib/jvm (Arch: java-21-openjdk); PATH's java is the fallback.
function findJavaUnix(min = 21) {
  for (const ver of ['21', '25'].filter(v => +v >= min)) {
    let dirs = [];
    try { dirs = fs.readdirSync('/usr/lib/jvm'); } catch {}
    for (const d of dirs.filter(d => new RegExp(`(java|jdk|jre)[-_]?${ver}\\b`, 'i').test(d)).sort().reverse()) {
      const exe = path.join('/usr/lib/jvm', d, 'bin', 'java');
      if (fs.existsSync(exe)) return exe;
    }
  }
  for (const dir of String(process.env.PATH || '').split(path.delimiter)) {
    const exe = path.join(dir, 'java');
    if (dir && fs.existsSync(exe)) return exe;
  }
  throw new Error('No Java 21 found. Install jre21-openjdk or set the Java path in Settings.');
}

/** The Java feature version of a javaw.exe, read from its JDK's release file (0 if unknown). */
function javaMajor(exe) {
  try { return +/JAVA_VERSION="(\d+)/.exec(fs.readFileSync(path.join(path.dirname(path.dirname(exe)), 'release'), 'utf8'))[1]; } catch { return 0; }
}

// Same UUID the vanilla server derives for a cracked/offline player.
function offlineUuid(name) {
  const h = crypto.createHash('md5').update('OfflinePlayer:' + name).digest();
  h[6] = (h[6] & 0x0f) | 0x30;
  h[8] = (h[8] & 0x3f) | 0x80;
  return h.toString('hex');
}

function splitArgs(s) {
  return (String(s || '').match(/(?:[^\s"]+|"[^"]*")+/g) || []).map(a => a.replace(/^"|"$/g, ''));
}

/**
 * account: { name, uuid, token, type: 'msa' | 'legacy', xuid }
 * opts:    { ramMb, javaPath, extraJvmArgs, jvmArgs, stutterMeter, clientId, quickPlayServer, quickPlayWorld,
 *          }
 */
// Minecraft before 1.19 lists LWJGL's DLLs as "natives" classifier jars that the launcher unpacks itself.
const OS_KEY = process.platform === 'win32' ? 'windows' : process.platform === 'darwin' ? 'osx' : 'linux';
function nativeDownload(lib) {
  const key = lib.natives && lib.natives[OS_KEY];
  return key && rulesAllow(lib.rules) ? lib.downloads?.classifiers?.[key.replace('${arch}', '64')] || null : null;
}
/** Unpacks an old version's native jars into natives/<version>; null when the version has none (1.19+). */
function legacyNatives(v) {
  const out = path.join(P.NATIVES, v.id);
  let any = false;
  for (const lib of v.libraries) {
    const c = nativeDownload(lib);
    if (!c) continue;
    any = true;
    const file = path.join(P.MC, 'libraries', c.path);
    if (!fs.existsSync(file)) throw new Error('Missing game files:\n' + file);
    require('./modinfo').zipEntries(fs.readFileSync(file), (name, data) => {
      if (name.endsWith('/') || name.startsWith('META-INF')) return;
      const to = path.join(out, path.basename(name));
      if (!fs.existsSync(to)) { fs.mkdirSync(out, { recursive: true }); fs.writeFileSync(to, data()); }
    });
  }
  return any ? out : null;
}

function buildLaunch(account, opts) {
  // opts.mc / loaderVersion / gameDir: another instance (instances.js); left out = Orbit's own instance
  const mc = opts.mc || P.MC_VERSION, gameDir = opts.gameDir || P.INSTANCE;
  const id = findFabricVersion(mc, opts.mc ? opts.loaderVersion || '' : P.LOADER_VERSION);
  const v = loadVersion(id);
  const { jars, missing } = classpath(v);
  if (missing.length) throw new Error('Missing game files:\n' + missing.join('\n'));
  fs.mkdirSync(P.NATIVES, { recursive: true });
  const natives = legacyNatives(v) || P.NATIVES;
  fs.mkdirSync(P.NIO_TMP, { recursive: true });

  const features = { is_quick_play_multiplayer: !!opts.quickPlayServer, is_quick_play_singleplayer: !opts.quickPlayServer && !!opts.quickPlayWorld };
  const vars = {
    natives_directory: natives,
    launcher_name: 'Orbit',
    launcher_version: '1.0',
    classpath: jars.join(path.delimiter),
    classpath_separator: path.delimiter,
    library_directory: path.join(P.MC, 'libraries'),
    auth_player_name: account.name,
    version_name: id,
    game_directory: gameDir,
    assets_root: path.join(P.MC, 'assets'),
    assets_index_name: v.assetIndex.id,
    auth_uuid: account.uuid,
    auth_access_token: account.token,
    clientid: opts.clientId || '0',
    auth_xuid: account.xuid || '0',
    user_type: account.type,
    version_type: 'release',
    quickPlayMultiplayer: opts.quickPlayServer || '',
    quickPlaySingleplayer: opts.quickPlayWorld || '',
  };
  const ram = Math.max(1024, opts.ramMb | 0 || 4096);
  const java = opts.javaPath || findJava(v.javaVersion?.majorVersion || 21), major = javaMajor(java);   // newer Minecraft needs newer Java (26.x: 25)
  // Generational ZGC keeps GC pauses near zero (measured 0.02 ms worst vs G1's 35-64 ms here) at the
  // cost of some extra RAM; from Java 23 it is the only ZGC, so the switch is only needed before that.
  // A fixed, pre-touched heap claims all of it from Windows at startup; with too little free memory the
  // JVM dies before Minecraft starts (ERROR_COMMITMENT_LIMIT 1455, exit 1). Only fix it when there's room.
  const fixed = opts.fixedHeap && os.freemem() / 1048576 > ram + 3072;
  // G1 scans the whole heap once the long-lived part passes a limit, and each scan stops the game for 11-14 ms. Left to
  // itself G1 put that limit (27%) just above what the game always uses, so it scanned every ~5 s without end.
  // A heap that grows keeps G1's own limit: 40% of a small start would be reached at once.
  const scans = fixed ? ['-XX:-G1UseAdaptiveIHOP', '-XX:InitiatingHeapOccupancyPercent=40'] : [];
  const gc = opts.gc === 'zgc'
    ? ['-XX:+UseZGC', ...(major >= 23 ? [] : ['-XX:+ZGenerational'])]
    : opts.gc === 'shenandoah' && major >= 25   // generational Shenandoah (product in Java 25): benchmarked in scripts/bench-sweep.js
    ? ['-XX:+UseShenandoahGC', '-XX:ShenandoahGCMode=generational']
    : opts.gc === 'g1x'   // G1 with a bigger young generation (fewer, cheaper collections for Minecraft's short-lived garbage)
    ? ['-XX:+UseG1GC', '-XX:MaxGCPauseMillis=30', '-XX:+ParallelRefProcEnabled', '-XX:G1HeapRegionSize=16M', '-XX:+UnlockExperimentalVMOptions', '-XX:G1NewSizePercent=40', '-XX:G1MaxNewSizePercent=60', '-XX:G1ReservePercent=15', '-XX:G1MixedGCCountTarget=4', ...scans]
    : ['-XX:+UseG1GC', '-XX:MaxGCPauseMillis=50', '-XX:+ParallelRefProcEnabled', '-XX:G1HeapRegionSize=16M', ...scans];
  const jvm = [
    `-Xmx${ram}M`,
    // A fixed heap never resizes mid-game (resizing costs a GC and a stall).
    `-Xms${fixed ? ram : Math.min(1024, ram)}M`,
    ...gc,
    '-XX:+UseStringDeduplication',
    // Touch the whole fixed heap at startup, so Windows never stalls the game mid-fight to hand
    // it fresh memory pages; and stop the JVM mirroring its counters to a disk-backed file.
    ...(fixed ? ['-XX:+AlwaysPreTouch'] : []),
    '-XX:+PerfDisableSharedMem',
    // JVM crash dumps go to the game's logs, not whatever folder Orbit was started from (same as native).
    `-XX:ErrorFile=${path.join(gameDir, 'logs', 'hs_err_%p.log')}`,
    // Java 25: 8-byte object headers instead of 12, so less memory to allocate and collect.
    ...(major >= 25 ? ['-XX:+UseCompactObjectHeaders'] : []),
    // Mods may not force a full collection (Litematica does on quit: a 1.4 s freeze).
    '-XX:+DisableExplicitGC',
    // Linux: back the heap with 2 MB transparent huge pages instead of 4 KB pages, so the CPU spends
    // less time on page-table walks (fewer TLB misses). The flag is Linux-only; Windows would warn.
    ...(process.platform === 'linux' ? ['-XX:+UseTransparentHugePages'] : []),
    `-Djdk.net.unixdomain.tmpdir=${P.NIO_TMP}`,
    // The agent patches LWJGL and Minecraft, which Fabric's Knot loader owns; Knot only lets
    // game classes reach it if the jar is declared a system library. It always loads, because
    // it also keeps world saves off the saves junction; the meter part can be switched off.
    ...(opts.agent !== false && fs.existsSync(P.AGENT) && mc === require('./versions').AGENT_MC   // the agent's hooks are built for one version
      ? [`-javaagent:${P.AGENT}`, `-Dfabric.systemLibraries=${P.AGENT}`, ...(opts.stutterMeter === false ? ['-Dorbit.meter=off'] : []),
        ...(extraMods().length ? [`-Dfabric.addMods=${extraMods().join(';')}`] : [])]
      : []),
    ...(opts.hw && opts.hw.tier ? [`-Dorbit.hw.tier=${opts.hw.tier}`, `-Dorbit.hw.threads=${opts.hw.threads | 0}`] : []),   // cached hardware profile (settings.hw), read by the agent
    ...splitArgs(opts.extraJvmArgs),
    ...(opts.jvmArgs || []),   // Orbit's own flags (e.g. the AI pilot), already split
    ...expand(v.arguments.jvm, vars, features),
  ];
  // Resource packs live behind a junction too; give Minecraft the real folder so adding a
  // pack (a create-new copy) never goes through it.
  let packDir = [];
  if (!opts.gameDir) try { packDir = ['--resourcePackDir', fs.realpathSync.native(path.join(P.INSTANCE, 'resourcepacks'))]; } catch {}
  return {
    versionId: id,
    java,
    args: [...jvm, v.mainClass, ...expand(v.arguments.game, vars, features), ...packDir],
    cwd: gameDir,
  };
}

// For logs and the console: never show the access token.
function redact(args, token) {
  return args.map(a => (token && token.length > 8 && a === token ? '<token>' : a));
}

// Orbit's own mods, loaded from beside the agent so only Orbit has them: Pocket Phone (off until switched on in Right Shift)
// and Orbit Vulkan, made for this exact VulkanMod (next to another one Fabric would refuse to start). As in native/src/launch.rs.
function extraMods() {
  let mods = []; try { mods = fs.readdirSync(path.join(P.INSTANCE, 'mods')).map(f => f.toLowerCase()); } catch {}
  return [...(fs.existsSync(PHONE) && hasFabricApi() ? [PHONE] : []),
    ...(fs.existsSync(CROWD) && !mods.includes('orbit-crowd.jar') ? [CROWD] : []),
    ...(fs.existsSync(VULKAN) && mods.includes('vulkanmod-0.6.8+1.21.11.jar') && !mods.includes('orbit-vulkan.jar') ? [VULKAN] : [])];
}

module.exports = { nativeDownload, legacyNatives, buildLaunch, redact, offlineUuid, findJava, javaMajor, findFabricVersion, cmpVer, loadVersion, classpath, rulesAllow };
