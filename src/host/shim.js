'use strict';
// require('electron') for the Edge-hosted launcher (src/host/start.js): the Electron APIs Orbit uses, on plain
// signed Node. The window is an Edge --app window on http://127.0.0.1:<port>; invoke/send come in as POSTs to
// /ipc and webContents.send goes out over Server-Sent Events on /events. Both need the per-run token, and the
// Host header must be ours, so web pages and DNS rebinding can't reach Orbit's IPC.
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const crypto = require('crypto');
const { EventEmitter } = require('events');
const { spawn, execFileSync, execFile } = require('child_process');
const { nativeImage } = require('./png');

const ROOT = path.join(__dirname, '..', '..');   // ...\resources\app (or the source folder)
const PKG = JSON.parse(fs.readFileSync(path.join(ROOT, 'package.json'), 'utf8').replace(/^\uFEFF/, ''));
const PS = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'WindowsPowerShell', 'v1.0', 'powershell.exe');
const TOKEN = crypto.randomBytes(24).toString('base64url');

function ps(script, input) {   // sync PowerShell, for the few Electron calls that are sync
  return execFileSync(PS, ['-NoProfile', '-NonInteractive', '-Command', script], { input, encoding: 'utf8', windowsHide: true, timeout: 20000 }).trim();
}
function psAsync(script, sta) {
  return new Promise((ok, no) => execFile(PS, ['-NoProfile', '-NonInteractive', ...(sta ? ['-STA'] : []), '-EncodedCommand', Buffer.from(script, 'utf16le').toString('base64')],
    { windowsHide: true, timeout: 600000, maxBuffer: 1 << 24 }, (e, out) => (e ? no(e) : ok(String(out).trim()))));
}

// ---------------------------------------------------------------- app
const app = new EventEmitter();
const paths = { userData: path.join(os.homedir(), '.orbit', 'electron'), temp: os.tmpdir(), home: os.homedir() };
let ready = null, quitting = false;
Object.assign(app, {
  isPackaged: path.basename(ROOT) === 'app',
  setPath: (k, v) => { paths[k] = v; },
  getPath: k => paths[k] || os.homedir(),
  getAppPath: () => ROOT,
  getVersion: () => PKG.version,
  getName: () => PKG.productName || 'Orbit',
  requestSingleInstanceLock: () => true,   // start.js holds the lock (a named pipe) before main.js loads
  whenReady: () => ready || (ready = new Promise(r => setImmediate(r))),
  isReady: () => true,
  quit() {
    if (quitting) return;
    quitting = true;
    try { app.emit('before-quit'); app.emit('will-quit', { preventDefault() {} }); } catch (e) { console.log('[host] quit:', e.message); }
    for (const w of BrowserWindow.all) w.destroy();
    setTimeout(() => process.exit(0), 300);
  },
  exit: code => process.exit(code || 0),
  focus() { for (const w of BrowserWindow.all) w.focus(); },
});

// ---------------------------------------------------------------- ipcMain
const handlers = new Map();
const ipcMain = new EventEmitter();
ipcMain.handle = (ch, fn) => handlers.set(ch, fn);
ipcMain.removeHandler = ch => handlers.delete(ch);

// ---------------------------------------------------------------- the local server
const TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.png': 'image/png', '.jpg': 'image/jpeg',
  '.svg': 'image/svg+xml', '.ico': 'image/x-icon', '.json': 'application/json', '.ttf': 'font/ttf', '.otf': 'font/otf', '.woff2': 'font/woff2', '.webp': 'image/webp', '.gif': 'image/gif', '.mp4': 'video/mp4', '.webm': 'video/webm', '.ogg': 'audio/ogg', '.mp3': 'audio/mpeg', '.wav': 'audio/wav' };
const SERVED = [/^\/ui\//, /^\/assets\//, /^\/src\/preload\.js$/, /^\/src\/host\/bridge\.js$/];
const clients = new Set();
let port = 0, server = null;
const HEAD = '<meta name="theme-color" content="#07060d"><link rel="icon" href="orbit.png">'
  + '<script src="/src/host/bridge.js"></script><script src="/src/preload.js"></script>';

function staticFile(req, res, url) {
  let rel; try { rel = decodeURIComponent(url.pathname); } catch { rel = ''; }
  const file = path.normalize(path.join(ROOT, rel));
  if (!SERVED.some(r => r.test(rel)) || !file.startsWith(ROOT + path.sep) || rel.includes('..')) { res.writeHead(404).end(); return; }
  fs.readFile(file, (e, data) => {
    if (e) { res.writeHead(404).end(); return; }
    if (rel === '/ui/index.html') data = Buffer.from(String(data).replace('<head>', '<head>' + HEAD).replace('<script src="scene.js">', '<link rel="stylesheet" href="/src/host/host.css"><script src="scene.js">'));
    res.writeHead(200, { 'Content-Type': TYPES[path.extname(file).toLowerCase()] || 'application/octet-stream', 'Cache-Control': 'no-cache' }).end(data);
  });
}

function onIpc(req, res) {
  let size = 0; const parts = [];
  req.on('data', d => { size += d.length; if (size > 64 << 20) req.destroy(); else parts.push(d); });
  req.on('end', async () => {
    let msg; try { msg = JSON.parse(Buffer.concat(parts).toString('utf8')); } catch { res.writeHead(400).end(); return; }
    const done = (body) => { if (!res.headersSent) res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify(body === undefined ? {} : body)); };
    const win = BrowserWindow.all[0], event = { sender: win ? win.webContents : null, preventDefault() {} };
    const args = Array.isArray(msg.args) ? msg.args : [];
    if (msg.kind === 'log') { console.log(`[ui:error] ${String(msg.text).slice(0, 2000)}`); done(); return; }
    if (msg.kind === 'send') { try { ipcMain.emit(String(msg.ch), event, ...args); } catch (e) { console.log('[host]', msg.ch, e.message); } done(); return; }
    const fn = handlers.get(String(msg.ch));
    if (!fn) { done({ error: `No handler registered for '${msg.ch}'` }); return; }
    try { done({ value: await fn(event, ...args) }); }
    catch (e) { done({ error: `Error invoking remote method '${msg.ch}': ${e && e.name || 'Error'}: ${e && e.message || e}` }); }
  });
}

function onEvents(req, res) {
  res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache', Connection: 'keep-alive' });
  res.write('retry: 500\n\n');
  clients.add(res);
  const ping = setInterval(() => res.write(': ping\n\n'), 15000);
  for (const w of BrowserWindow.all) w._connected();
  req.on('close', () => { clearInterval(ping); clients.delete(res); for (const w of BrowserWindow.all) w._disconnected(); });
}

function listen() {
  if (server) return Promise.resolve();
  server = http.createServer((req, res) => {
    const url = new URL(req.url, 'http://x');
    if (req.headers.host !== `127.0.0.1:${port}`) { res.writeHead(403).end(); return; }
    if (req.method === 'POST' && url.pathname === '/ipc') { if (req.headers['x-orbit'] !== TOKEN) { res.writeHead(403).end(); return; } onIpc(req, res); return; }
    if (req.method === 'GET' && url.pathname === '/events') { if (url.searchParams.get('t') !== TOKEN) { res.writeHead(403).end(); return; } onEvents(req, res); return; }
    if (req.method === 'GET' && url.pathname === '/src/host/host.css') { res.writeHead(200, { 'Content-Type': TYPES['.css'] }).end('.topbar .wbtn{display:none!important}'); return; }
    if (req.method === 'GET') { staticFile(req, res, url); return; }
    res.writeHead(405).end();
  });
  server.keepAliveTimeout = 0;
  return new Promise((ok, no) => { server.once('error', no); server.listen(0, '127.0.0.1', () => { port = server.address().port; ok(); }); });
}
function broadcast(channel, data) {
  const line = `data: ${JSON.stringify({ channel, data: data === undefined ? null : data })}\n\n`;
  for (const c of clients) c.write(line);
}

// ---------------------------------------------------------------- the window: Edge in app mode
function findBrowser() {
  const pf = [process.env['ProgramFiles(x86)'], process.env.ProgramFiles, process.env.LOCALAPPDATA].filter(Boolean);
  for (const base of pf) for (const rel of ['Microsoft\\Edge\\Application\\msedge.exe', 'Google\\Chrome\\Application\\chrome.exe', 'BraveSoftware\\Brave-Browser\\Application\\brave.exe']) {
    const f = path.join(base, rel); if (fs.existsSync(f)) return f;
  }
  return null;
}
const PROFILE = path.join(os.homedir(), '.orbit', 'edge-profile');

class WebContents extends EventEmitter {
  constructor(win) { super(); this.win = win; this.loaded = false; }
  send(channel, data) { broadcast(channel, data); }
  isLoading() { return !this.loaded; }
  isDestroyed() { return this.win.destroyed; }
  setWindowOpenHandler() {}
  openDevTools() {}
}

class BrowserWindow extends EventEmitter {
  constructor(opts = {}) {
    super();
    this.opts = opts; this.destroyed = false; this.proc = null; this.gone = null;
    this.webContents = new WebContents(this);
    BrowserWindow.all.push(this);
  }
  async loadFile(file) {
    await listen();
    const rel = '/' + path.relative(ROOT, file).split(path.sep).join('/');
    const url = `http://127.0.0.1:${port}${rel}#t=${TOKEN}`;
    const exe = findBrowser(), { width = 1200, height = 740 } = this.opts;
    if (process.env.ORBIT_HOST_URLFILE) { fs.writeFileSync(process.env.ORBIT_HOST_URLFILE, url); return; }   // tests: open it in another browser
    if (!exe) { require('child_process').spawn('rundll32', ['url.dll,FileProtocolHandler', url], { detached: true, stdio: 'ignore' }).unref(); return; }
    fs.mkdirSync(PROFILE, { recursive: true });
    this.proc = spawn(exe, [`--app=${url}`, `--user-data-dir=${PROFILE}`, `--window-size=${width},${height}`, '--no-first-run', '--no-default-browser-check',
      '--disable-background-mode', '--disable-features=msEdgeStartupBoost,Translate,msUndersideButton,msEdgeSidebarV2', '--autoplay-policy=no-user-gesture-required'],
    { stdio: 'ignore', windowsHide: false });
    this.proc.on('exit', () => { this.proc = null; });
  }
  loadURL() { return this.loadFile(path.join(ROOT, 'ui', 'index.html')); }
  _connected() {
    clearTimeout(this.gone);
    if (!this.webContents.loaded) {
      this.webContents.loaded = true;
      this.emit('ready-to-show');
      this.webContents.emit('did-finish-load');
    }
  }
  _disconnected() {   // a reload reconnects within a moment; a closed window doesn't
    clearTimeout(this.gone);
    this.gone = setTimeout(() => { if (!clients.size) this.destroy(); }, 2500);
  }
  show() {} hide() {} restore() {} minimize() {} maximize() {} setTitle() {} setBounds() {} center() {}
  isMinimized() { return false; }
  isVisible() { return !this.destroyed; }
  isDestroyed() { return this.destroyed; }
  focus() {
    if (this.proc && this.proc.pid) execFile(PS, ['-NoProfile', '-NonInteractive', '-Command', `$null=(New-Object -ComObject WScript.Shell).AppActivate(${this.proc.pid})`], { windowsHide: true }, () => {});
  }
  close() { this.destroy(); }
  destroy() {
    if (this.destroyed) return;
    this.destroyed = true;
    clearTimeout(this.gone);
    if (this.proc) { try { execFile('taskkill', ['/PID', String(this.proc.pid), '/T', '/F'], { windowsHide: true }, () => {}); } catch {} }
    for (const c of clients) c.end();
    BrowserWindow.all.splice(BrowserWindow.all.indexOf(this), 1);
    this.emit('closed');
    if (!BrowserWindow.all.length && !quitting) app.emit('window-all-closed');
  }
}
BrowserWindow.all = [];
BrowserWindow.getAllWindows = () => BrowserWindow.all.slice();
BrowserWindow.getFocusedWindow = () => BrowserWindow.all[0] || null;

// ---------------------------------------------------------------- safeStorage: Windows DPAPI (current user)
// "ODP1" + a DPAPI blob. Older files written by Electron ("v10" + AES-256-GCM, its key DPAPI-sealed in
// <userData>\Local State) still decrypt, so a signed-in account carries over from the Electron build.
const DP = 'Add-Type -AssemblyName System.Security; $b=[Convert]::FromBase64String([Console]::In.ReadToEnd().Trim());';
const dpapi = (bytes, protect) => Buffer.from(ps(DP + `[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::${protect ? 'Protect' : 'Unprotect'}($b,$null,'CurrentUser'))`, bytes.toString('base64')), 'base64');
const safeStorage = {
  isEncryptionAvailable: () => process.platform === 'win32',
  setUsePlainTextEncryption() {},
  encryptString: s => Buffer.concat([Buffer.from('ODP1'), dpapi(Buffer.from(String(s), 'utf8'), true)]),
  decryptString(buf) {
    buf = Buffer.from(buf);
    if (buf.subarray(0, 4).toString() === 'ODP1') return dpapi(buf.subarray(4), false).toString('utf8');
    if (buf.subarray(0, 3).toString() === 'v10') {
      const state = JSON.parse(fs.readFileSync(path.join(app.getPath('userData'), 'Local State'), 'utf8'));
      const key = dpapi(Buffer.from(state.os_crypt.encrypted_key, 'base64').subarray(5), false);   // drop the "DPAPI" prefix
      const iv = buf.subarray(3, 15), body = buf.subarray(15, buf.length - 16), tag = buf.subarray(buf.length - 16);
      const d = crypto.createDecipheriv('aes-256-gcm', key, iv); d.setAuthTag(tag);
      return Buffer.concat([d.update(body), d.final()]).toString('utf8');
    }
    throw new Error('Unknown encryption format.');
  },
};

// ---------------------------------------------------------------- shell, dialog, screen, net, session
const q = s => `'${String(s).replace(/'/g, "''")}'`;
const shell = {
  openExternal: url => new Promise(ok => { if (!/^(https?|mailto|ms-settings|steam|com\.epicgames\.launcher|ms-windows-store|minecraft):/i.test(url)) return ok(); spawn('rundll32', ['url.dll,FileProtocolHandler', url], { detached: true, stdio: 'ignore' }).unref(); ok(); }),
  openPath: p => new Promise(ok => { if (!fs.existsSync(p)) return ok('Path does not exist.'); spawn(fs.statSync(p).isDirectory() ? 'explorer.exe' : 'rundll32', fs.statSync(p).isDirectory() ? [p] : ['url.dll,FileProtocolHandler', p], { detached: true, stdio: 'ignore' }).unref(); ok(''); }),
  showItemInFolder: p => spawn('explorer.exe', ['/select,', p], { detached: true, stdio: 'ignore' }).unref(),
  trashItem: p => psAsync(`Add-Type -AssemblyName Microsoft.VisualBasic; $p=${q(p)}; if (Test-Path -LiteralPath $p -PathType Container) { [Microsoft.VisualBasic.FileIO.FileSystem]::DeleteDirectory($p,'OnlyErrorDialogs','SendToRecycleBin') } else { [Microsoft.VisualBasic.FileIO.FileSystem]::DeleteFile($p,'OnlyErrorDialogs','SendToRecycleBin') }`).then(() => {}),
};
const dialog = {
  async showOpenDialog(win, opts) {
    if (win && !(win instanceof BrowserWindow)) opts = win;
    opts = opts || {};
    const props = opts.properties || [];
    const filter = (opts.filters || []).map(f => `${f.name}|${f.extensions.map(e => (e === '*' ? '*.*' : '*.' + e)).join(';')}`).concat('All files|*.*').join('|');
    const pick = props.includes('openDirectory')
      ? `Add-Type -AssemblyName System.Windows.Forms; $d=New-Object Windows.Forms.FolderBrowserDialog; $d.Description=${q(opts.title || '')}; $o=New-Object Windows.Forms.Form -Property @{TopMost=$true}; if ($d.ShowDialog($o) -eq 'OK') { $d.SelectedPath }`
      : `Add-Type -AssemblyName System.Windows.Forms; $d=New-Object Windows.Forms.OpenFileDialog; $d.Title=${q(opts.title || 'Open')}; $d.Filter=${q(filter)}; $d.Multiselect=$${props.includes('multiSelections')}; $o=New-Object Windows.Forms.Form -Property @{TopMost=$true}; if ($d.ShowDialog($o) -eq 'OK') { $d.FileNames -join [char]10 }`;
    const out = await psAsync(pick, true).catch(() => '');
    const filePaths = out.split('\n').map(s => s.trim()).filter(Boolean);
    return { canceled: !filePaths.length, filePaths };
  },
  showMessageBox: async () => ({ response: 0 }),
  showErrorBox: (t, m) => console.log('[host]', t, m),
};
let display = null;
const screen = {
  getPrimaryDisplay() {
    if (display) return display;
    let w = 1920, h = 1080, hz = 60;
    try {
      const [a, b, c] = ps('$v=Get-CimInstance Win32_VideoController | Where-Object CurrentHorizontalResolution | Select-Object -First 1; "$($v.CurrentHorizontalResolution) $($v.CurrentVerticalResolution) $($v.CurrentRefreshRate)"').split(' ').map(Number);
      if (a > 0 && b > 0) { w = a; h = b; } if (c > 0) hz = c;
    } catch {}
    return (display = { size: { width: w, height: h }, workAreaSize: { width: w, height: h }, bounds: { x: 0, y: 0, width: w, height: h }, scaleFactor: 1, displayFrequency: hz });
  },
  getAllDisplays: () => [screen.getPrimaryDisplay()],
};
const net = {
  fetch(url, opts = {}) { const { cache, ...rest } = opts; return fetch(url, rest); },   // node runs with --use-system-ca, like Chromium's stack
};
const session = { fromPartition: () => ({ clearStorageData: async () => {} }), defaultSession: { clearStorageData: async () => {} } };
const contextBridge = { exposeInMainWorld() {} };
const ipcRenderer = new EventEmitter();
const Menu = { setApplicationMenu() {}, buildFromTemplate: () => ({}) };

module.exports = { app, BrowserWindow, ipcMain, safeStorage, shell, dialog, screen, net, session, nativeImage, contextBridge, ipcRenderer, Menu, hosted: true, TOKEN, ROOT, port: () => port };
