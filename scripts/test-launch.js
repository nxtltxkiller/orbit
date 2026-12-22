'use strict';
// What: Pipeline test without Electron or a Microsoft login:
//   node scripts/test-launch.js [opengl|vulkan] [seconds] [world folder]
//   Imports (first run, when Lunar's mods are there), applies the renderer, starts the game offline
//   and windowed, waits for the title screen, then closes it and prints a verdict. With a world folder
//   it Quick Plays into that world instead and waits until the world has loaded.
// Why: Lets a script (and Submergeble's auto-tuner, which runs it under ELECTRON_RUN_AS_NODE=1) launch
//   Orbit's exact game command and read the game's log lines, e.g. "[Orbit] Agent bench fps N" when
//   ORBIT_TEST_JVM has -Dorbit.bench=true. It never edits settings.json.
// Undo: Nothing to undo: the player's options.txt is restored on exit, Ctrl+C or SIGTERM.
const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');
const P = require('../src/paths');
const game = require('../src/game');
const inst = require('../src/instance');
const options = require('../src/options');

const renderer = process.argv[2] || 'opengl';
const seconds = Number(process.argv[3] || 120);
const world = process.argv[4] || '';

if (!inst.isImported() && fs.existsSync(P.LUNAR_MODS)) inst.importFromLunar(m => console.log('[import]', m));
// Use the player's own mod switches so a test never turns mods back on that they disabled.
let overrides = {};
try { overrides = JSON.parse(fs.readFileSync(path.join(P.DATA, 'settings.json'), 'utf8')).overrides || {}; } catch {}
// ORBIT_TEST_NO_SWITCH=1 launches the mods folder as-is, like a plain launcher would.
const mods = process.env.ORBIT_TEST_NO_SWITCH ? [] : inst.applyRenderer(renderer, overrides);
console.log(`[mods] ${mods.filter(m => m.enabled).length} on, ${mods.filter(m => !m.enabled).length} off for ${renderer}`);

// Windowed for the test only; the player's own options.txt is restored afterwards.
const opts = path.join(P.INSTANCE, 'options.txt');
const original = fs.existsSync(opts) ? fs.readFileSync(opts, 'utf8') : null;
if (original) fs.writeFileSync(opts, (!process.env.ORBIT_TEST_SOUND ? original.replace(/^soundCategory_master:.*$/m, 'soundCategory_master:0.0') : original).replace(/^fullscreen:(true|false)$/m, process.env.ORBIT_TEST_FULLSCREEN === '1' ? 'fullscreen:true' : 'fullscreen:false').replace(/^pauseOnLostFocus:true$/m, 'pauseOnLostFocus:false'));   // a hidden test window never has focus
// ORBIT_TEST_UNCAPPED=1: no VSync, no FPS cap and no unfocused-window limit, so a benchmark measures the PC.
if (process.env.ORBIT_TEST_UNCAPPED === '1') options.write({ enableVsync: false, maxFps: 260, inactivityFpsLimit: 'minimized' });
let restored = false;
const restore = () => {
  if (restored) return;
  restored = true;
  try { if (original !== null) fs.writeFileSync(opts, original); else if (process.env.ORBIT_TEST_UNCAPPED === '1') fs.rmSync(opts, { force: true }); } catch {}
};

// ORBIT_TEST_NAME/ORBIT_TEST_UUID: play offline as a real account, so the game fetches that account's public skin (no token).
const name = process.env.ORBIT_TEST_NAME || 'OrbitTest';
const launch = game.buildLaunch({ name, uuid: process.env.ORBIT_TEST_UUID || game.offlineUuid(name), token: '0', type: 'legacy' }, {
  // ORBIT_TEST_RAM (MB) and ORBIT_TEST_FIXED_HEAP (0|1): the heap Orbit's settings would use
  ramMb: +process.env.ORBIT_TEST_RAM || 4096, quickPlayWorld: world, quickPlayServer: process.env.ORBIT_TEST_SERVER || "", fixedHeap: process.env.ORBIT_TEST_FIXED_HEAP !== '0',
  // benchmarks: ORBIT_TEST_GC (g1|zgc), ORBIT_TEST_JAVA (javaw path), ORBIT_TEST_JVM (extra flags)
  gc: process.env.ORBIT_TEST_GC || 'g1', javaPath: process.env.ORBIT_TEST_JAVA || '', extraJvmArgs: process.env.ORBIT_TEST_JVM || '',
  jvmArgs: [...(process.env.ORBIT_TEST_AI ? [] : ['-Dorbit.ai.off=true']), '-Dorbit.test=true'],   // orbit.test: never saved as "last known good" settings (Good.java)   // Orbit's "No bot" launch (ORBIT_TEST_AI=1: the AI tuner's games keep the bot)
});
console.log(`[launch] ${launch.java} (${launch.versionId}), ${launch.args.length} args`);

if (process.env.ORBIT_TEST_SIZE) launch.args.push("--width", process.env.ORBIT_TEST_SIZE.split("x")[0], "--height", process.env.ORBIT_TEST_SIZE.split("x")[1]);   // e.g. 1600x900: bigger screenshots
const child = spawn(launch.java, launch.args, { cwd: launch.cwd, windowsHide: !process.env.ORBIT_TEST_SHOW && process.env.ORBIT_TEST_FULLSCREEN !== '1' });   // ORBIT_TEST_FULLSCREEN=1: real fullscreen, full-resolution screenshots   // ORBIT_TEST_SHOW=1: visible window, for screenshots
let verdict = 'timeout';
const errors = [];
const t0 = Date.now(), stamps = process.env.ORBIT_TEST_STAMPS ? fs.createWriteStream(process.env.ORBIT_TEST_STAMPS) : null;   // ORBIT_TEST_STAMPS=<file>: every line with the ms since Java was started
const onLine = line => {
  if (stamps) stamps.write(`${Date.now() - t0} ${line}\n`);
  if (/Pause - pollEvents|\[Orbit\]|ERROR|FATAL|Exception|Incompatible|requires|Stopping!|Sound engine started|Loading \d+ mods|Backend library|Saving|joined the game|Preparing/.test(line)) {
    console.log(line.slice(0, /\[Orbit\] perf /.test(line) ? 900 : 300));
  }
  if (/ERROR|FATAL|Incompatible mod set/.test(line)) errors.push(line.slice(0, 300));
  if (process.env.ORBIT_TEST_UNTIL && line.includes(process.env.ORBIT_TEST_UNTIL)) setTimeout(() => child.kill(), 500);   // stop as soon as this text is logged
  if (world && /joined the game/.test(line) && verdict === 'timeout') {
    verdict = 'world loaded';
    setTimeout(() => child.kill(), (+process.env.ORBIT_TEST_HOLD || 10) * 1000);
  }
  if (!world && /Sound engine started/.test(line) && verdict === 'timeout') {
    verdict = 'title screen reached';
    setTimeout(() => child.kill(), (+process.env.ORBIT_TEST_HOLD || 8) * 1000);   // hold longer to screenshot it
  }
};
for (const s of [child.stdout, child.stderr]) {
  let buf = '';
  s.on('data', d => { buf += d; let i; while ((i = buf.indexOf('\n')) >= 0) { onLine(buf.slice(0, i).trimEnd()); buf = buf.slice(i + 1); } });
}
const timer = setTimeout(() => child.kill(), seconds * 1000);
// Stopped from outside (Ctrl+C, the tuner's deadline): close the game and put options.txt back.
for (const sig of ['SIGINT', 'SIGTERM']) {
  process.on(sig, () => {
    verdict = 'interrupted';
    process.exitCode = 130;
    child.kill();   // Minecraft saves options.txt as it quits, so restore after it has exited
    setTimeout(() => { restore(); process.exit(130); }, 5000).unref();
  });
}
child.on('exit', code => {
  clearTimeout(timer);
  restore();
  console.log(`\n[result] ${verdict}; exit code ${code}; ${errors.length} error lines`);
});
