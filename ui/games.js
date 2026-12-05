'use strict';
// Game hub, Orbit's start screen. Click a game: installed -> its own launcher starts it (Minecraft -> Play);
// missing -> it installs (the store's install dialog, or the official launcher installer, signature-checked).
(() => {
  const $ = id => document.getElementById(id);
  const api = window.orbit && window.orbit.games;
  if (!api || !$('ghGrid')) return;
  const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
  const clean = e => String(e && e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
  let all = [], filter = 'all', q = '', hideT = 0;

  async function load() {
    try { all = (await api.list()).games; render(); }
    catch (e) { $('ghGrid').innerHTML = `<div class="gh-empty">Could not read your games: ${esc(clean(e))}</div>`; }
  }
  function render() {
    const list = all.filter(g => (filter === 'all' || (filter === 'installed' ? g.installed : !g.installed)) && (!q || g.name.toLowerCase().includes(q)))
      .sort((a, b) => (b.id === 'minecraft') - (a.id === 'minecraft') || b.installed - a.installed);
    $('ghGrid').innerHTML = list.map(g => {
      const art = esc(g.id.split(':')[0]);
      const pill = g.id === 'minecraft' ? 'Play with Orbit' : g.installed ? `Installed · ${esc(g.via)}` : `${esc(g.tag)} · ${esc(g.via)}`;
      return `<button class="gh-card${g.installed ? ' have' : ''}" data-id="${esc(g.id)}" type="button">
        <div class="gh-cover gh-art-${art}">${g.cover ? `<img src="${esc(g.cover)}" alt="" loading="lazy" draggable="false">` : ''}<span class="gh-title">${esc(g.name)}</span>
          <span class="gh-cta">${g.installed ? 'Launch' : 'Install'}</span></div>
        <div class="gh-meta"><b>${esc(g.name)}</b><span class="gh-pill${g.installed ? ' ok' : ''}">${pill}</span></div></button>`;
    }).join('') || '<div class="gh-empty">No games match.</div>';
    for (const img of $('ghGrid').querySelectorAll('img')) img.addEventListener('error', () => img.remove());   // falls back to the drawn cover
    [...$('ghGrid').children].forEach((c, i) => setTimeout(() => c.classList.add('in'), 30 * Math.min(i, 20)));
    const n = all.filter(g => g.installed).length;
    $('ghSub').textContent = `${n} installed, ${all.length - n} more you can get. Click to launch, or to install from the official store.`;
  }

  function status(text, pct, bad) {
    clearTimeout(hideT);
    $('ghStatus').classList.remove('hidden'); $('ghStatus').classList.toggle('bad', !!bad);
    $('ghStatusText').textContent = text;
    $('ghBar').parentElement.classList.toggle('hidden', pct == null);
    if (pct != null) $('ghBar').style.width = Math.max(2, pct) + '%';
  }
  const hideSoon = ms => { hideT = setTimeout(() => $('ghStatus').classList.add('hidden'), ms); };
  window.orbit.on('games:progress', p => status(p.text, p.stage === 'download' ? (p.pct ?? 50) : null));

  // click a card: its details page (hover button = launch straight away)
  $('ghGrid').addEventListener('click', e => {
    const card = e.target.closest('.gh-card');
    if (!card) return;
    const g = all.find(x => x.id === card.dataset.id);
    if (!g) return;
    if (e.target.closest('.gh-cta')) return go(g, card);
    openDetail(g);
  });
  let current = null;
  async function openDetail(g) {
    current = g;
    $('ghDetail').classList.remove('hidden'); $('ghGrid').classList.add('hidden');
    document.querySelector('.gh-head').classList.add('hidden');
    $('page-games').scrollTop = 0;
    $('ghDName').textContent = g.name;
    $('ghGo').textContent = g.id === 'minecraft' ? 'Play' : g.installed ? 'Launch' : 'Install';
    $('ghGo').classList.toggle('get', !g.installed);
    $('ghDVia').textContent = g.id === 'minecraft' ? 'Plays through Orbit' : g.installed ? `Installed · ${g.via}` : `${g.tag} · installs through ${g.via}`;
    $('ghDCover').innerHTML = g.cover ? `<img src="${esc(g.cover)}" alt="">` : `<div class="gh-cover gh-art-${esc(g.id.split(':')[0])}"><span class="gh-title">${esc(g.name)}</span></div>`;
    $('ghHero').querySelector('img')?.remove(); $('ghHero').classList.add(`gh-art-${g.id.split(':')[0]}`);
    $('ghDFacts').textContent = ''; $('ghDShort').textContent = ''; $('ghDDesc').textContent = 'Loading details...'; $('ghDShots').innerHTML = '';
    const m = await api.meta(g.id).catch(() => null);
    if (current !== g) return;
    if (!m) { $('ghDDesc').textContent = 'No description available.'; return; }
    if (m.hero) { const img = new Image(); img.src = m.hero; img.alt = ''; img.className = 'gh-d-heroimg'; img.addEventListener('error', () => img.remove()); $('ghHero').prepend(img); }
    const facts = [m.dev, (m.genres || []).join(' · '), m.released, m.price].filter(Boolean);
    $('ghDFacts').innerHTML = facts.map(f => `<span>${esc(f)}</span>`).join('');
    $('ghDShort').textContent = m.short || '';
    $('ghDDesc').textContent = m.desc || '';
    $('ghDShots').innerHTML = (m.shots || []).map(s => `<img src="${esc(s)}" alt="" loading="lazy">`).join('');
    for (const img of $('ghDShots').querySelectorAll('img')) { img.addEventListener('error', () => img.remove()); img.addEventListener('click', () => img.classList.toggle('big')); }
  }
  function closeDetail() {
    current = null;
    $('ghDetail').classList.add('hidden'); $('ghGrid').classList.remove('hidden'); document.querySelector('.gh-head').classList.remove('hidden');
    $('ghHero').className = 'gh-d-hero';
  }
  $('ghClose').addEventListener('click', closeDetail);
  document.addEventListener('keydown', e => { if (e.key === 'Escape' && current && document.body.dataset.tab === 'games') closeDetail(); });
  $('ghGo').addEventListener('click', () => current && go(current, $('ghGo')));

  async function go(g, card) {
    if (card.classList.contains('busy')) return;
    if (g.id === 'minecraft') return document.querySelector('.tab[data-tab="play"]').click();
    card.classList.add('busy');
    // same booster as Minecraft: close the background apps the player ticks, before the game starts
    if (g.installed && typeof boostBeforePlay === 'function' && !await boostBeforePlay(g.name, g.via).catch(() => true)) { card.classList.remove('busy'); return; }
    status(g.installed ? `Starting ${g.name}...` : `Getting ${g.name}...`, null);
    try {
      const r = await api.launch(g.id);
      if (r === 'launching') status(`${g.name} is starting through ${g.via}.`, null);
      else if (r === 'direct') status(`${g.name} is running. Riot Client stays in the background.`, null);
      else if (r === 'running') status(`${g.name} is already running.`, null);
      else if (r === 'riot') status(`Riot Client needs you first (sign in with "Stay signed in", or let it update). After that, ${g.name} starts straight from here.`, null);
      else if (r === 'store') status(`${g.via} opened for ${g.name}: press Install there. It shows up here as installed when it's done.`, null);
      else if (r === 'installer') status(`The ${g.via === 'Steam' || g.via === 'Epic' ? g.via : g.name} installer is open. Finish it, then click ${g.name} again.`, null);
      hideSoon(9000);
    } catch (err) { status(clean(err), null, true); hideSoon(12000); }
    card.classList.remove('busy');
  }

  for (const b of $('ghFilter').querySelectorAll('button')) b.addEventListener('click', () => {
    filter = b.dataset.f;
    for (const x of $('ghFilter').querySelectorAll('button')) x.classList.toggle('active', x === b);
    render();
  });
  $('ghSearch').addEventListener('input', () => { q = $('ghSearch').value.trim().toLowerCase(); render(); });

  // covers lean toward the cursor
  let tilted = null;
  $('ghGrid').addEventListener('pointermove', e => {
    const c = e.target.closest('.gh-cover');
    if (c !== tilted) { if (tilted) tilted.style.transform = ''; tilted = c; }
    if (!c) return;
    const r = c.getBoundingClientRect(), x = (e.clientX - r.left) / r.width, y = (e.clientY - r.top) / r.height;
    c.style.transform = `perspective(800px) rotateX(${((0.5 - y) * 8).toFixed(2)}deg) rotateY(${((x - 0.5) * 10).toFixed(2)}deg) translateY(-4px)`;
  });
  $('ghGrid').addEventListener('pointerleave', () => { if (tilted) tilted.style.transform = ''; tilted = null; });

  // re-check what's installed when you come back (after installing something)
  document.querySelector('.tab[data-tab="games"]').addEventListener('click', load);
  window.addEventListener('focus', () => { if (document.body.dataset.tab === 'games') load(); });
  load();
})();
