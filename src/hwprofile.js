'use strict';
// What kind of PC is this? Read once (GPU name + VRAM from Windows, CPU threads, RAM) and sorted into
// low / mid / high, so Orbit can auto-tune a friend's PC on its first launch without asking anything.
const os = require('os');
const { execFile } = require('child_process');

function gpus() {
  if (process.platform !== 'win32') return Promise.resolve([]);
  const ps = 'Get-CimInstance Win32_VideoController | ForEach-Object { $_.Name + "|" + $_.AdapterRAM }';
  return new Promise(ok => execFile('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', ps], { timeout: 8000, windowsHide: true }, (e, out) =>
    ok(e ? [] : String(out).split(/\r?\n/).filter(Boolean).map(l => { const [name, ram] = l.split('|'); return { name: name.trim(), vramMb: Math.round((+ram || 0) / 1048576) }; }))));
}

// iGPUs and old low-end cards; AdapterRAM caps at 4 GB on Windows, so the name decides more than the number.
const WEAK = /intel\(r\) (uhd|hd|iris)|radeon\(tm\) graphics|radeon graphics|vega \d|gt (7|10|1030)|gtx (6|7|9)\d0|mx\d{3}|microsoft basic/i;
const STRONG = /rtx [2-9]0[6-9]0|rtx [4-9]0[7-9]0|rx (6[7-9]|7[7-9]|9[0-9])\d\d|arc a7/i;

function tier({ gpu, threads, ramMb }) {
  const name = gpu ? gpu.name : '';
  if (WEAK.test(name) || ramMb <= 8400 || threads <= 4) return 'low';
  if (STRONG.test(name) && threads >= 8 && ramMb >= 15000) return 'high';
  return 'mid';
}

async function profile() {
  const list = await gpus();
  // the real card: prefer one that isn't an integrated/basic adapter
  const gpu = list.find(g => !WEAK.test(g.name)) || list[0] || null;
  const p = { gpu, threads: os.cpus().length, cpu: (os.cpus()[0] || {}).model || '', ramMb: Math.round(os.totalmem() / 1048576) };
  p.tier = tier(p);
  return p;
}

// The Auto-Optimize answers each tier gets (PvP first: it is a PvP client).
const ANSWERS = {
  low: { renderDistance: 5, simulationDistance: 5, play: 'pvp', priority: 'fps', trimMods: true, lowEnd: true },
  mid: { renderDistance: 8, simulationDistance: 5, play: 'pvp', priority: 'fps', trimMods: true },
  high: { renderDistance: 12, simulationDistance: 6, play: 'pvp', priority: 'balanced', trimMods: true, renderAhead: 3 },   // bench: +15% avg FPS; 3 frames at 1000+ fps is ~2 ms
};

// Memory sticks: one stick = single channel, the biggest cheap FPS upgrade on a CPU-bound game like Minecraft.
function sticks() {
  if (process.platform !== 'win32') return Promise.resolve([]);
  const ps = 'Get-CimInstance Win32_PhysicalMemory | ForEach-Object { [string]$_.Capacity + "|" + $_.ConfiguredClockSpeed }';
  return new Promise(ok => execFile('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', ps], { timeout: 8000, windowsHide: true }, (e, out) =>
    ok(e ? [] : String(out).split(/\r?\n/).filter(Boolean).map(l => { const [c, mhz] = l.split('|'); return { gb: Math.round((+c || 0) / 1073741824), mhz: +mhz || 0 }; }))));
}

// What holds this PC back, in plain words, most useful first.
async function report() {
  const [p, ram] = await Promise.all([profile(), sticks()]);
  const tips = [];
  if (ram.length === 1) tips.push({ k: 'RAM', t: `One ${ram[0].gb} GB stick runs single-channel: a matching second stick usually adds 20-40% FPS in Minecraft.` });
  if (ram.length && ram[0].mhz && ram[0].mhz < 3000 && /ryzen/i.test(p.cpu)) tips.push({ k: 'RAM', t: `Memory runs at ${ram[0].mhz} MT/s: turn on EXPO/XMP in the BIOS (Ryzen loves fast RAM).` });
  if (p.ramMb <= 8400) tips.push({ k: 'RAM', t: 'Only 8 GB of RAM: close the browser and Discord overlay while playing.' });
  if (p.gpu && WEAK.test(p.gpu.name)) tips.push({ k: 'GPU', t: `${p.gpu.name} is an integrated/entry GPU: Orbit's low-end mode is on; render distance 5-6 is the sweet spot.` });
  if (p.threads <= 4) tips.push({ k: 'CPU', t: `${p.threads} CPU threads: Minecraft's main thread is the limit; keep simulation distance at 5.` });
  if (!tips.length) tips.push({ k: 'OK', t: 'Nothing holding this PC back: it is tuned for maximum FPS.' });
  return { ...p, ram, tips };
}

module.exports = { profile, tier, report, ANSWERS };

if (require.main === module) {   // self-check: node src/hwprofile.js
  const assert = require('assert');
  assert.equal(tier({ gpu: { name: 'Intel(R) UHD Graphics 620' }, threads: 8, ramMb: 16000 }), 'low');
  assert.equal(tier({ gpu: { name: 'NVIDIA GeForce GTX 1650' }, threads: 8, ramMb: 8000 }), 'low');
  assert.equal(tier({ gpu: { name: 'NVIDIA GeForce GTX 1660 SUPER' }, threads: 12, ramMb: 16000 }), 'mid');
  assert.equal(tier({ gpu: { name: 'AMD Radeon RX 7900 XT' }, threads: 12, ramMb: 15478 }), 'high');
  assert.equal(tier({ gpu: { name: 'NVIDIA GeForce RTX 4070' }, threads: 16, ramMb: 32000 }), 'high');
  profile().then(p => console.log('ok', p.tier, p.gpu && p.gpu.name, p.threads, p.ramMb));
}
