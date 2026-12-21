// Clips for web Orbit: the recorder and the clip studio live in bin\orbit-clips.exe (native Orbit's binary in helper
// mode). Started with Orbit, it ends with it (--parent). Only one recorder runs per PC: if native Orbit is open too,
// the helper lets that one record and both share the same clips, settings and studio.
const { spawn } = require('child_process');
const fs = require('fs');
const path = require('path');

const EXE = path.join(__dirname, '..', 'bin', 'orbit-clips.exe');
let proc = null, failed = '';

function start(name) {
  if (proc || !fs.existsSync(EXE)) return;
  try {
    proc = spawn(EXE, ['--clips', '--parent', String(process.pid), '--name', String(name || '')], { windowsHide: true, stdio: 'ignore' });
    proc.on('error', e => { failed = e.message; proc = null; console.log('[clips] helper failed:', e.message); });
    proc.on('exit', code => { proc = null; if (code) console.log('[clips] helper exited', code); });
  } catch (e) { failed = e.message; }
}

/** Opens the studio window. Returns an error text for a toast, or ''. */
function open() {
  if (!fs.existsSync(EXE)) return 'Clips aren\'t installed in this copy of Orbit.';
  return new Promise(resolve => {
    try {
      const p = spawn(EXE, ['--open-clips'], { detached: true, windowsHide: true, stdio: 'ignore' });
      p.on('error', e => resolve(/EACCES|EPERM|UNKNOWN/.test(e.code || '') ? 'Windows blocked the clip helper (Smart App Control).' : 'Clips: ' + e.message));
      p.on('spawn', () => { p.unref(); resolve(''); });
    } catch (e) { resolve('Clips: ' + e.message); }
  });
}

/** Before Orbit quits (an update swaps resources\\app, which a running helper would block). */
function stop() { try { if (proc) proc.kill(); } catch {} proc = null; }

module.exports = { start, open, stop, status: () => ({ running: !!proc, failed }) };
