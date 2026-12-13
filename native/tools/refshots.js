// Reference screenshots of the web Orbit UI (served by scripts/preview-server.js with dev-mock.js) for the native port.
// node native/tools/refshots.js [outDir]   -> <outDir>/<tab>.png (full page, 1200 wide)
const { spawn } = require('child_process');
const fs = require('fs'), path = require('path'), os = require('os');
const out = path.resolve(process.argv[2] || path.join(__dirname, '..', 'ref'));
fs.mkdirSync(out, { recursive: true });
const edge = ['C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe', 'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe'].find(fs.existsSync);
const prof = fs.mkdtempSync(path.join(os.tmpdir(), 'orbit-ref-'));
const tabs = ['games', 'play', 'mods', 'packs', 'speedrun', 'hud', 'skins', 'winter', 'ranked', 'ai', 'history', 'settings', 'nitro', 'support', 'console', 'admin'];
const sleep = ms => new Promise(r => setTimeout(r, ms));

(async () => {
  const p = spawn(edge, ['--headless=new', '--remote-debugging-port=0', `--user-data-dir=${prof}`, '--window-size=1200,740', '--hide-scrollbars', 'about:blank']);
  let port;
  for (let i = 0; i < 100 && !port; i++) { await sleep(100); try { port = +fs.readFileSync(path.join(prof, 'DevToolsActivePort'), 'utf8').split('\n')[0]; } catch {} }
  const list = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
  const ws = new WebSocket(list.find(t => t.type === 'page').webSocketDebuggerUrl);
  await new Promise(r => ws.onopen = r);
  let id = 0; const waits = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (waits.has(m.id)) { waits.get(m.id)(m.result); waits.delete(m.id); } };
  const cmd = (method, params = {}) => new Promise(r => { const i = ++id; waits.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const evalJs = async expr => (await cmd('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }))?.result?.value;
  await cmd('Emulation.setDeviceMetricsOverride', { width: 1200, height: 740, deviceScaleFactor: 1, mobile: false });
  await cmd('Page.enable');
  await cmd('Page.navigate', { url: 'http://localhost:5178/' });
  await sleep(4000);
  for (const t of tabs) {
    await evalJs(`(document.querySelector('button.tab[data-tab="${t}"]')||{click(){}}).click()`);
    await sleep(2500);
    // let scroll-driven reveals run, then back to top
    const h = await evalJs(`(() => { const s = document.querySelector('#page-${t}') ; const el = document.scrollingElement; let H = Math.max(el.scrollHeight, s ? s.scrollHeight : 0); return H; })()`) || 740;
    for (let y = 0; y < h; y += 500) { await evalJs(`window.scrollTo(0, ${y}); document.querySelectorAll('.page.active, .page.active *').forEach(e => { if (e.scrollHeight > e.clientHeight + 50 && getComputedStyle(e).overflowY !== 'visible') e.scrollTop = ${y}; })`); await sleep(120); }
    await evalJs(`window.scrollTo(0,0); document.querySelectorAll('.page.active, .page.active *').forEach(e => e.scrollTop = 0)`);
    await sleep(600);
    // shots of the viewport while scrolling the page's scroller, up to 6 screens
    const scroller = `(() => { const c = [document.scrollingElement, ...document.querySelectorAll('.page.active, .page.active *')]; return c.filter(e => e.scrollHeight > e.clientHeight + 50 && (e === document.scrollingElement || getComputedStyle(e).overflowY !== 'visible')).sort((a,b) => b.scrollHeight - a.scrollHeight)[0] || document.scrollingElement; })()`;
    const total = await evalJs(`${scroller}.scrollHeight`) || 740;
    let n = 0;
    for (let y = 0; y < total && n < 6; y += 700, n++) {
      await evalJs(`${scroller}.scrollTop = ${y}; window.scrollTo(0, ${y})`);
      await sleep(900);
      const shot = await cmd('Page.captureScreenshot', { format: 'png' });
      fs.writeFileSync(path.join(out, `${t}-${n}.png`), Buffer.from(shot.data, 'base64'));
    }
    await evalJs(`${scroller}.scrollTop = 0; window.scrollTo(0,0)`);
    console.log(t, n, 'shots');
  }
  ws.close(); p.kill();
  await sleep(500); try { fs.rmSync(prof, { recursive: true, force: true }); } catch {}
})().catch(e => { console.error(e); process.exit(1); });
