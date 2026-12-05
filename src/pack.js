'use strict';
// What: The "NTx's pack or clean?" choice. Orbit's installer ships the owner's pack (his mods, resource packs,
//   options and mod configs) into a new profile; players were stuck with all of it. Now each player picks once (and
//   can redo it from Settings): keep his mods and settings, keep only his mods, or start clean with Orbit's
//   performance set.
// How: anything taken away is MOVED to ~/.orbit/fresh-backups/<time>/ (never deleted), so it can be put back.
// Why here: main.js calls choose(); the launch then installs the starter performance mods when needStarter is set.
const fs = require('fs');
const path = require('path');
const P = require('./paths');

const INST = P.INSTANCE;
// Launcher settings the pack carries (stage.ps1 copies these): reset to Orbit's defaults when settings aren't kept.
const PACK_SETTINGS = ['renderer', 'ramMb', 'stutterMeter', 'hideWhilePlaying', 'highPriority', 'gc', 'fixedHeap', 'fpsPreset', 'autoAnswers', 'menuFont'];

function move(src, dstDir) {
  if (!fs.existsSync(src)) return false;
  fs.mkdirSync(dstDir, { recursive: true });
  const dst = path.join(dstDir, path.basename(src));
  try { fs.renameSync(src, dst); }
  catch { fs.cpSync(src, dst, { recursive: true }); fs.rmSync(src, { recursive: true, force: true }); }   // another drive
  return true;
}

/**
 * mods: 'owner' (keep the pack's mods) | 'clean' (move them out; Orbit installs its performance set on launch)
 * keepSettings: keep options.txt, mod configs and the pack's launcher settings, or reset them.
 * settings/defaults: the launcher settings object (changed in place) and its defaults. Returns a summary line.
 */
function choose({ mods, keepSettings }, settings, defaults) {
  const backup = path.join(P.DATA, 'fresh-backups', new Date().toISOString().replace(/[:.]/g, '-'));
  const moved = [];
  if (mods === 'clean') {
    const dir = path.join(INST, 'mods');
    if (fs.existsSync(dir)) for (const f of fs.readdirSync(dir)) if (/\.jar(\.disabled)?$/i.test(f)) { move(path.join(dir, f), path.join(backup, 'mods')); moved.push(f); }
    settings.overrides = {};
    settings.needStarter = true;
  }
  if (!keepSettings) {
    if (move(path.join(INST, 'options.txt'), backup)) moved.push('options.txt');
    const cfg = path.join(INST, 'config');
    if (fs.existsSync(cfg)) for (const f of fs.readdirSync(cfg)) { move(path.join(cfg, f), path.join(backup, 'config')); moved.push('config/' + f); }
    for (const k of PACK_SETTINGS) settings[k] = defaults[k];
  }
  settings.packChoice = { mods, keepSettings: !!keepSettings, at: Date.now() };
  return moved.length ? `Moved ${moved.length} item(s) to ${backup}` : 'Nothing to move';
}

module.exports = { choose };
