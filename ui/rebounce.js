'use strict';
// LiquidRebounce page: dashboard, latency, DNS, games & apps, privacy. The tweak list (Boost) is nitro.js.
(() => {
  const $ = id => document.getElementById(id);
  const api = window.orbit && window.orbit.rebounce;
  if (!api || !$('lrTabs')) return;
  const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
  const clean = e => String(e && e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
  const pageOn = () => document.body.dataset.tab === 'nitro';
  const region = c => { try { return new Intl.DisplayNames(['en'], { type: 'region' }).of(c); } catch { return c || ''; } };
  const gb = b => (b / 1073741824).toFixed(1);
  let shown = 'dash', status = null, tweaks = null, warpOn = false, warpInstalled = false;

  // ---------- sub-tabs ----------
  const loaded = {};
  function show(name) {
    shown = name;
    for (const b of $('lrTabs').querySelectorAll('button')) b.classList.toggle('active', b.dataset.lr === name);
    for (const p of document.querySelectorAll('.lr-pane')) p.classList.toggle('active', p.id === 'lr-' + name);
    const first = !loaded[name]; loaded[name] = true;
    if (name === 'dash') dash();
    if (name === 'latency' && first) ping();
    if (name === 'network' && first) dnsRun();
    if (name === 'games' && first) { gamesLoad(); appsScan(); }
    if (name === 'privacy') ipLoad();
    if (name === 'boost' && first) document.querySelector('.tab[data-tab="nitro"]').click();
  }
  for (const b of $('lrTabs').querySelectorAll('button')) b.addEventListener('click', () => show(b.dataset.lr));
  document.querySelector('.tab[data-tab="nitro"]').addEventListener('click', () => setTimeout(() => show(shown), 0));

  // ---------- dashboard ----------
  const check = (ok, text) => `<div class="lr-check ${ok ? 'ok' : 'no'}"><i></i>${esc(text)}</div>`;
  async function dash() {
    status = await api.status().catch(() => status);
    if (!tweaks) window.orbit.nitro.list().then(t => { tweaks = t; renderDash(); }).catch(() => {});
    renderDash();
  }
  function renderDash() {
    const s = status;
    if (!s) return;
    const rec = tweaks ? tweaks.filter(t => t.rec === 'do' && !t.unavailable) : [], recOn = rec.filter(t => t.applied).length;
    const on = tweaks ? tweaks.filter(t => t.applied).length : null;
    $('lrChecks').innerHTML = check(s.online, s.online ? 'Internet connected' : 'No internet') + check(s.os.supported, `${s.os.name} supported`) +
      check(!!tweaks, tweaks ? 'Tweak engine ready' : 'Reading tweaks...') + check(s.warp.connected, s.warp.connected ? 'IP hidden (WARP)' : 'Real IP visible');
    const tile = (k, v, sub, cls = '') => `<div class="lr-tile glass ${cls}"><span class="lr-k">${k}</span><b class="num">${v}</b><small>${sub}</small></div>`;
    $('lrTiles').innerHTML =
      tile('Boost', tweaks ? `${recOn}/${rec.length}` : '...', tweaks ? `recommended on · ${on} tweaks total` : 'reading your PC') +
      tile('Ping', s.ping == null ? '--' : s.ping + '<em>ms</em>', 'to Cloudflare', s.ping == null ? '' : s.ping < 40 ? 'good' : s.ping < 90 ? 'ok' : 'bad') +
      tile('CPU', s.cpu + '<em>%</em>', 'in use right now') +
      tile('RAM', gb(s.ramUsed) + '<em>/' + gb(s.ramTotal) + ' GB</em>', 'in use') +
      tile('Game priority', s.autoPriority ? 'On' : 'Off', 'High priority while games run');
    const full = tweaks && rec.length && recOn === rec.length;
    $('lrHeroSub').textContent = full ? 'Every recommended tweak is on. Check Latency and Network next.' : 'Applies every recommended tweak in one go. Windows asks for admin once.';
    $('lrBoostNow').textContent = full ? 'Review tweaks' : 'Start boosting';
  }
  $('lrBoostNow').addEventListener('click', () => {
    const full = $('lrBoostNow').textContent === 'Review tweaks';
    show('boost');
    if (!full) setTimeout(() => $('nxDoRec').click(), 50);
  });
  setInterval(() => { if (pageOn() && shown === 'dash' && !document.hidden) dash(); }, 4000);

  // ---------- latency ----------
  const DEF = [{ name: 'Cloudflare', host: '1.1.1.1', port: 443 }, { name: 'Google', host: '8.8.8.8', port: 443 },
    { name: 'Hypixel', host: 'mc.hypixel.net', port: 25565 }, { name: 'CubeCraft', host: 'play.cubecraft.net', port: 25565 }];
  let targets; try { targets = JSON.parse(localStorage.getItem('lr.targets')) || DEF; } catch { targets = DEF; }
  const saveT = () => localStorage.setItem('lr.targets', JSON.stringify(targets));
  let pinging = false;
  async function ping() {
    if (pinging) return;
    pinging = true; $('lrPingRun').disabled = true;
    if (!$('lrPing').children.length) $('lrPing').innerHTML = '<div class="lr-msg">Testing...</div>';
    try { renderPing(await api.latency(targets)); } catch (e) { $('lrPing').innerHTML = `<div class="lr-msg">${esc(clean(e))}</div>`; }
    pinging = false; $('lrPingRun').disabled = false;
  }
  function bars(samples) {
    const ok = samples.filter(v => v != null), max = Math.max(60, ...ok);
    return `<svg class="lr-bars" viewBox="0 0 ${samples.length * 8} 30" preserveAspectRatio="none">${samples.map((v, i) =>
      v == null ? `<rect x="${i * 8}" y="0" width="6" height="30" class="lost"/>` : `<rect x="${i * 8}" y="${30 - Math.max(2, (v / max) * 30)}" width="6" height="${Math.max(2, (v / max) * 30)}"/>`).join('')}</svg>`;
  }
  function renderPing(rows) {
    $('lrPing').innerHTML = rows.map((r, i) => {
      const cls = r.avg == null ? 'bad' : r.avg < 40 ? 'good' : r.avg < 90 ? 'ok' : 'bad';
      return `<div class="lr-ping glass"><div class="lr-pn"><b>${esc(r.name)}</b><small>${esc(r.host)}:${r.port}</small></div>
        ${r.error ? `<div class="lr-msg">${esc(r.error)}</div>` : `<div class="lr-pv ${cls}"><b class="num">${r.avg ?? '--'}</b><em>ms</em></div>
        <div class="lr-ps"><span>min <b class="num">${r.min ?? '--'}</b></span><span>jitter <b class="num">${r.jitter}</b></span><span>loss <b class="num">${r.loss}%</b></span></div>${bars(r.samples)}`}
        <button class="lr-x" data-i="${i}" title="Remove" type="button">&times;</button></div>`;
    }).join('');
  }
  $('lrPing').addEventListener('click', e => { const b = e.target.closest('.lr-x'); if (!b) return; targets.splice(+b.dataset.i, 1); saveT(); ping(); });
  $('lrPingRun').addEventListener('click', ping);
  $('lrPingAdd').addEventListener('submit', e => {
    e.preventDefault();
    const host = $('lrPingHost').value.trim(), port = +$('lrPingPort').value || 25565;
    if (!/^[\w.-]+$/.test(host)) return $('lrPingHost').focus();
    targets.push({ name: host, host, port }); saveT();
    $('lrPingHost').value = ''; $('lrPingPort').value = ''; ping();
  });
  setInterval(() => { if ($('lrPingLive').checked && pageOn() && shown === 'latency' && !document.hidden) ping(); }, 6000);

  // ---------- DNS ----------
  async function dnsRun() {
    $('lrDnsRun').disabled = true; $('lrDns').innerHTML = '<div class="lr-msg">Timing each DNS server from your connection...</div>';
    try {
      const r = await api.dns();
      $('lrDnsCur').textContent = `Now: ${r.current.adapter} · ${r.current.servers.join(', ') || 'automatic'}`;
      const max = Math.max(...r.rows.map(x => x.ms || 0), 1);
      $('lrDns').innerHTML = r.rows.map((x, i) => `<div class="lr-dns${x.current ? ' cur' : ''}"><b>${esc(x.name)}${i === 0 && x.ms != null ? '<span class="lr-tag">FASTEST</span>' : ''}${x.current ? '<span class="lr-tag dim">IN USE</span>' : ''}</b>
        <small>${esc(x.servers.join(', '))}</small><div class="lr-meter"><i class="${x.ms == null || x.ms > 70 ? 'bad' : x.ms > 35 ? 'ok' : ''}" data-w="${x.ms == null ? 0 : Math.max(4, (x.ms / max) * 100)}"></i></div>
        <span class="num lr-ms">${x.ms == null ? 'no answer' : x.ms + ' ms'}</span>${x.current ? '<span></span>' : `<button class="btn small" data-dns="${esc(x.servers.join(','))}" type="button">Use</button>`}</div>`).join('');
      for (const i of $('lrDns').querySelectorAll('[data-w]')) i.style.width = i.dataset.w + '%';   // CSP blocks inline style attributes
      $('lrDnsRestore').classList.toggle('hidden', !(status && status.dnsRestore));
    } catch (e) { $('lrDns').innerHTML = `<div class="lr-msg">${esc(clean(e))}</div>`; }
    $('lrDnsRun').disabled = false;
  }
  $('lrDns').addEventListener('click', async e => {
    const b = e.target.closest('[data-dns]'); if (!b) return;
    $('lrDnsMsg').textContent = 'Switching DNS... (accept the admin prompt)';
    try { await api.dnsSet(b.dataset.dns.split(',')); $('lrDnsMsg').textContent = 'Switched. Put it back any time with the button above.'; status = await api.status(); dnsRun(); }
    catch (err) { $('lrDnsMsg').textContent = clean(err); }
  });
  $('lrDnsRestore').addEventListener('click', async () => {
    $('lrDnsMsg').textContent = 'Putting your old DNS back... (accept the admin prompt)';
    try { await api.dnsSet(null); $('lrDnsMsg').textContent = 'Your old DNS is back.'; status = await api.status(); dnsRun(); }
    catch (err) { $('lrDnsMsg').textContent = clean(err); }
  });
  $('lrDnsFlush').addEventListener('click', async () => { $('lrDnsMsg').textContent = (await api.dnsFlush().catch(() => false)) ? 'DNS cache flushed.' : 'Could not flush the DNS cache.'; });
  $('lrDnsRun').addEventListener('click', dnsRun);

  // ---------- games & apps ----------
  async function gamesLoad() {
    try {
      const g = await api.games();
      $('lrRunning').innerHTML = g.running.length ? g.running.map(n => `<span class="lr-tag">${esc(n.replace(/\.exe$/, ''))}</span>`).join('') : '<span class="lr-dim">No game running</span>';
      $('lrPrio').checked = g.autoPriority;
      $('lrGamesCount').textContent = `${g.installed.length} found`;
      $('lrGames').innerHTML = g.installed.map(x => `<div class="lr-game"><span class="lr-store">${esc(x.store)}</span><b>${esc(x.name)}</b>${x.launch ? `<button class="btn small" data-launch="${esc(x.launch)}" type="button">Launch</button>` : ''}</div>`).join('') ||
        '<div class="lr-dim">No Steam or Epic games found. Minecraft launches from Play.</div>';
    } catch (e) { $('lrGames').innerHTML = `<div class="lr-msg">${esc(clean(e))}</div>`; }
  }
  $('lrGames').addEventListener('click', e => { const b = e.target.closest('[data-launch]'); if (b) api.launch(b.dataset.launch); });
  $('lrPrio').addEventListener('change', async () => { $('lrPrio').checked = await api.priority($('lrPrio').checked); });
  let apps = [];
  async function appsScan() {
    $('lrApps').disabled = true; $('lrAppsMsg').textContent = 'Looking at what is running...';
    apps = await window.orbit.boostScan().catch(() => []);
    $('lrAppList').innerHTML = apps.map((a, i) => `<label class="lr-app"><input type="checkbox" data-i="${i}"${a.recommended ? ' checked' : ''}><b>${esc(a.name)}</b><small>${esc(a.note || a.title || '')}</small>
      <span class="num">${a.ramMb >= 1024 ? (a.ramMb / 1024).toFixed(1) + ' GB' : a.ramMb + ' MB'}</span><span class="num">${Math.round(a.cpu)}% CPU</span></label>`).join('') || '<div class="lr-dim">Nothing worth closing.</div>';
    $('lrAppsMsg').textContent = apps.length ? `${apps.length} apps using RAM or CPU. Ticked ones are safe to close.` : '';
    $('lrApps').disabled = false; $('lrAppsClose').disabled = !apps.length;
  }
  $('lrApps').addEventListener('click', appsScan);
  $('lrAppsClose').addEventListener('click', async () => {
    const names = [...$('lrAppList').querySelectorAll('input:checked')].map(i => apps[+i.dataset.i].name);
    if (!names.length) return $('lrAppsMsg').textContent = 'Tick the apps to close first.';
    $('lrAppsClose').disabled = true;
    const r = await window.orbit.boostClose(names).catch(e => ({ closed: [], error: clean(e) }));
    $('lrAppsMsg').textContent = r.error || `Closed ${r.closed.length} app${r.closed.length === 1 ? '' : 's'}, about ${((r.freedMb || 0) / 1024).toFixed(1)} GB RAM freed.`;
    setTimeout(appsScan, 1500);
  });

  // ---------- privacy ----------
  async function ipLoad() {
    $('lrIp').textContent = '...';
    const [ip, s] = await Promise.all([api.ip().catch(() => ({})), api.status().catch(() => status)]);
    status = s || status;
    $('lrIp').textContent = ip.ip || 'offline';
    $('lrIpWhere').textContent = ip.ip ? `${region(ip.country)} · ${ip.warp ? 'through Cloudflare WARP (hidden)' : 'your real connection'}` : '';
    warpInstalled = !!(status && status.warp.installed); warpOn = !!(status && status.warp.connected);
    $('lrWarp').textContent = !warpInstalled ? 'Get WARP' : warpOn ? 'Turn off' : 'Turn on';
    $('lrWarpSub').textContent = warpInstalled ? $('lrWarpSub').textContent : 'Routes everything through Cloudflare so sites and games see a Cloudflare IP, not yours. Free; install it once, then switch it here.';
  }
  $('lrIpRefresh').addEventListener('click', ipLoad);
  $('lrWarp').addEventListener('click', async () => {
    if (!warpInstalled) { api.openWarp(); $('lrIpMsg').textContent = 'Install WARP from the page that opened, then come back and press Check again.'; return; }
    $('lrWarp').disabled = true; $('lrIpMsg').textContent = warpOn ? 'Turning WARP off...' : 'Connecting through Cloudflare...';
    try { const r = await api.warp(!warpOn); $('lrIpMsg').textContent = r.warp.connected ? `Done. Your IP is now ${r.ip.ip} (Cloudflare).` : `WARP off. Your IP is ${r.ip.ip || 'back to normal'}.`; }
    catch (e) { $('lrIpMsg').textContent = clean(e); }
    $('lrWarp').disabled = false; ipLoad();
  });
  $('lrRenew').addEventListener('click', async () => {
    if (!confirm('Renew your connection? The internet drops for a few seconds (games and calls disconnect).')) return;
    const before = $('lrIp').textContent;
    $('lrRenew').disabled = true; $('lrIpMsg').textContent = 'Renewing... (accept the admin prompt)';
    try { const ip = await api.renew(); $('lrIpMsg').textContent = ip.ip && ip.ip !== before ? `New public IP: ${ip.ip}` : 'Connection renewed. Your ISP kept the same public IP (normal for most connections; WARP changes it every time).'; }
    catch (e) { $('lrIpMsg').textContent = clean(e); }
    $('lrRenew').disabled = false; ipLoad();
  });
})();
