'use strict';
// Microsoft sign-in for the Edge-hosted launcher: Microsoft's own page in a throwaway Edge window (a fresh
// temporary profile, deleted afterwards, so no Microsoft cookies are kept). Orbit watches the window's address
// over a DevTools *pipe* (stdin-like handles only this process holds; no port is opened) and stops at the
// oauth20_desktop.srf redirect, which carries the sign-in code.
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawn, execFile } = require('child_process');

function browser() {
  for (const base of [process.env['ProgramFiles(x86)'], process.env.ProgramFiles, process.env.LOCALAPPDATA].filter(Boolean))
    for (const rel of ['Microsoft\\Edge\\Application\\msedge.exe', 'Google\\Chrome\\Application\\chrome.exe']) { const f = path.join(base, rel); if (fs.existsSync(f)) return f; }
  return null;
}

/** Opens url; resolves with the first address that starts with `until`. Rejects if the window is closed first. */
function ask(url, until) {
  return new Promise((resolve, reject) => {
    const exe = browser();
    if (!exe) { reject(new Error('Signing in needs Microsoft Edge or Google Chrome.')); return; }
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'orbit-login-'));
    const p = spawn(exe, ['--remote-debugging-pipe', `--user-data-dir=${dir}`, `--app=${url}`, '--window-size=520,720', '--no-first-run',
      '--no-default-browser-check', '--disable-background-mode', '--disable-features=msEdgeStartupBoost,Translate'], { stdio: ['ignore', 'ignore', 'ignore', 'pipe', 'pipe'] });
    let done = false, buf = '';
    const finish = (err, hit) => {
      if (done) return;
      done = true;
      try { execFile('taskkill', ['/PID', String(p.pid), '/T', '/F'], { windowsHide: true }, () => setTimeout(() => fs.rm(dir, { recursive: true, force: true }, () => {}), 1500)); } catch {}
      if (err) reject(err); else resolve(hit);
    };
    const look = info => { if (info && typeof info.url === 'string' && info.url.startsWith(until)) finish(null, info.url); };
    p.stdio[4].on('data', d => {
      buf += d.toString('utf8');
      let i;
      while ((i = buf.indexOf('\0')) >= 0) {
        const raw = buf.slice(0, i); buf = buf.slice(i + 1);
        let m; try { m = JSON.parse(raw); } catch { continue; }
        if (m.method === 'Target.targetCreated' || m.method === 'Target.targetInfoChanged') look(m.params.targetInfo);
      }
    });
    p.stdio[3].on('error', () => {}); p.stdio[4].on('error', () => {});
    p.stdio[3].write(JSON.stringify({ id: 1, method: 'Target.setDiscoverTargets', params: { discover: true } }) + '\0');
    p.on('error', e => finish(e));
    p.on('exit', () => finish(new Error('Sign-in window was closed.')));
  });
}

module.exports = { ask };
