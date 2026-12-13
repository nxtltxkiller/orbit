'use strict';
// Orbit on signed Node + an Edge app window, for PCs where Smart App Control blocks the unsigned Electron
// runtime. Run as: node.exe --use-system-ca src\host\start.js  (the shortcut runs it through conhost --headless).
// require('electron') resolves to ./shim.js; main.js runs unchanged.
const Module = require('module');
const net = require('net');
const os = require('os');
const path = require('path');
const fs = require('fs');

const SHIM = path.join(__dirname, 'shim.js');
const resolve = Module._resolveFilename;
Module._resolveFilename = function (request, ...rest) { return request === 'electron' ? SHIM : resolve.call(this, request, ...rest); };

// Log to ~/.orbit/launcher.log when started hidden (the shortcut: conhost --headless ... --hidden) or with no console.
if (process.argv.includes('--hidden') || !process.stdout.isTTY) {
  try {
    const log = fs.createWriteStream(path.join(os.homedir(), '.orbit', 'launcher.log'), { flags: 'w' });
    for (const k of ['log', 'warn', 'error', 'info']) console[k] = (...a) => log.write(a.map(x => (typeof x === 'string' ? x : require('util').inspect(x))).join(' ') + '\n');
  } catch {}
}
process.on('uncaughtException', e => console.log('[host] uncaught:', e && e.stack || e));
process.on('unhandledRejection', e => console.log('[host] unhandled:', e && e.stack || e));

// One Orbit at a time: the pipe is the lock; a second start asks the first to show its window, then exits.
const PIPE = `\\\\.\\pipe\\orbit-launcher-${os.userInfo().username.replace(/[^\w-]/g, '_')}`;
const lock = net.createServer(c => { c.on('error', () => {}); c.end(); require('./shim').app.emit('second-instance'); });
lock.on('error', () => {
  const c = net.connect(PIPE, () => { c.end(); process.exit(0); });
  c.on('error', () => process.exit(0));
});
lock.listen(PIPE, () => { lock.unref(); require('../main.js'); setTimeout(repoint, 5000); });

// Shortcuts left from the Electron build (Orbit.exe, which Smart App Control blocks) are pointed at this host.
function repoint() {
  const dest = path.dirname(process.execPath), app = path.join(__dirname, '..', '..');
  if (path.basename(app) !== 'app' || !fs.existsSync(path.join(dest, 'resources', 'app'))) return;   // installed copies only
  const q = s => `'${s.replace(/'/g, "''")}'`;
  const script = `$sh=New-Object -ComObject WScript.Shell; foreach ($d in [Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('Programs')) {
    $f=Join-Path $d 'Orbit.lnk'; if (-not (Test-Path $f)) { continue }; $l=$sh.CreateShortcut($f); if ($l.TargetPath -notlike '*\\Orbit.exe') { continue }
    $l.TargetPath="$env:SystemRoot\\System32\\conhost.exe"; $l.Arguments='--headless "' + ${q(process.execPath)} + '" --use-system-ca "' + ${q(path.join(__dirname, 'start.js'))} + '" --hidden'; $l.Save() }`;
  require('child_process').execFile('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand', Buffer.from(script, 'utf16le').toString('base64')], { windowsHide: true }, () => {});
}
