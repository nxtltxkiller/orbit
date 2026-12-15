'use strict';
// Play page home: ranked, Orbit players and last-session cards on the left, you in the middle
// (with your worn cape + pet; click to wave, double-click to backflip), the launch card on the right
// (pick the main menu or a server, live player count + ping, Enter or PLAY).
// Uses app.js globals: S, api, h, startGame, noCodes, renderAccount.
(() => {
  const el = id => document.getElementById(id);
  const MENU = { ip: '', name: 'Main menu', sub: 'Pick a world or server in game' };
  let servers = [], picked = localStorage.getItem('orbit.homeTarget') || '';
  const live = new Map();   // ip -> ping result
  const fmt = n => Number(n).toLocaleString();

  const svg = d => {
    const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    s.setAttribute('viewBox', '0 0 24 24'); s.setAttribute('aria-hidden', 'true');
    const e = document.createElementNS('http://www.w3.org/2000/svg', 'path'); e.setAttribute('d', d); s.append(e);
    return s;
  };
  const HOME_ICON = 'M3 11l9-7 9 7M5 10v10h5v-6h4v6h5V10';
  const icon = (sv, cls) => {
    const d = h('div', { class: cls });
    if (!sv.ip) d.append(svg(HOME_ICON));
    else if (sv.icon || (live.get(sv.ip) || {}).favicon) d.style.backgroundImage = `url("${sv.icon || live.get(sv.ip).favicon}")`;
    else d.textContent = (noCodes(sv.name) || sv.ip || '?')[0].toUpperCase();
    return d;
  };
  // signal bars like the multiplayer screen: 4 bars, lit by latency
  const bars = ms => {
    const lit = ms == null ? 0 : ms < 60 ? 4 : ms < 120 ? 3 : ms < 220 ? 2 : 1;
    return h('span', { class: 'sig sig-' + lit, 'aria-hidden': 'true' }, h('i'), h('i'), h('i'), h('i'));
  };

  // giant backdrop word behind you: the place you're about to join
  function word(text) {
    const w = el('homeWord'), t = String(text).toUpperCase().slice(0, 14);
    if (w.textContent === t) return;
    w.textContent = t; w.style.setProperty('--len', Math.max(4, t.length));
    w.classList.remove('in'); void w.offsetWidth; w.classList.add('in');
  }

  // ------------------------------------------------------------------ launch card
  function renderLaunch() {
    const list = [MENU, ...servers.slice(0, 5)];
    const cur = list.find(x => x.ip === picked) || MENU;
    window.orbitHomeTarget = cur.ip;
    const st = cur.ip ? live.get(cur.ip) : null;
    const meta = !cur.ip ? h('div', { class: 'hl-tsub' }, cur.sub)
      : !st ? h('div', { class: 'hl-tsub' }, cur.ip + '  ·  checking…')
      : !st.online ? h('div', { class: 'hl-tsub' }, h('span', { class: 'hl-off' }, 'Offline'), '  ·  ' + cur.ip)
      : h('div', { class: 'hl-tsub hl-stat' }, bars(st.ms), h('b', { class: 'num' }, st.ms == null ? '—' : st.ms + ' ms'),
          h('span', { class: 'hl-sep' }), h('b', { class: 'num' }, fmt(st.players)), ' playing',
          st.version ? [h('span', { class: 'hl-sep' }), st.version.length > 18 ? st.version.slice(0, 18) + '…' : st.version] : null);
    word(cur.ip ? noCodes(cur.name) || cur.ip.split('.')[0] : 'Orbit');
    // the card takes on the server's colours: its favicon, blurred, washes the top of the card
    const fav = cur.ip && (cur.icon || (st && st.favicon));
    const card = document.querySelector('.home-launch');
    card.style.setProperty('--wash', fav ? `url("${fav}")` : 'none');
    card.classList.toggle('washed', !!fav);
    el('homeTarget').replaceChildren(...[
      h('div', { class: 'hl-thead' }, icon(cur, 'hl-ticon'), h('div', { class: 'hl-tname' }, noCodes(cur.name) || cur.ip)),
      meta,
      st && st.online && st.motd ? h('div', { class: 'hl-motd' }, st.motd.split('\n')[0]) : null].filter(Boolean));
    // the list: one row per place, live players + ping, the picked one marked
    el('homeRecent').replaceChildren(...list.map(sv => {
      const s = sv.ip ? live.get(sv.ip) : null;
      const name = noCodes(sv.name) || sv.ip;
      const right = !sv.ip ? h('span', { class: 'hr-meta' }, 'Worlds · servers')
        : !s ? h('span', { class: 'hr-meta' }, '…')
        : !s.online ? h('span', { class: 'hr-meta hl-off' }, 'Offline')
        : h('span', { class: 'hr-meta' }, h('b', { class: 'num' }, fmt(s.players)), bars(s.ms));
      return h('button', { type: 'button', class: 'hl-row' + (sv.ip ? '' : ' menu') + (s && !s.online ? ' off' : '') + (sv.ip === cur.ip ? ' on' : ''), title: name, 'aria-pressed': String(sv.ip === cur.ip),
        onclick: () => { picked = sv.ip; localStorage.setItem('orbit.homeTarget', picked); renderLaunch(); } },
        icon(sv, 'hl-tile'), h('span', { class: 'hr-name' }, name), right);
    }));
  }

  async function pingServers() {
    if (!api.serverPing || !servers.length) return;
    const res = await api.serverPing(servers.slice(0, 5).map(s => s.ip)).catch(() => []);
    for (const r of res || []) live.set(r.ip, r);
    renderLaunch();
  }

  async function loadList() {
    servers = ((await api.servers().catch(() => [])) || []).filter((s, i, a) => a.findIndex(x => x.ip.toLowerCase() === s.ip.toLowerCase()) === i);
    if (picked && !servers.some(s => s.ip === picked)) picked = '';
    renderLaunch();
    pingServers();
  }

  // ------------------------------------------------------------------ left cards
  function renderSession(liveStats) {
    renderPlaytime(liveStats);
    const hist = S.settings.history || [];
    const last = liveStats || hist[0];
    const stat = (v, l) => h('div', { class: 'hs-stat' }, h('div', { class: 'hs-num num' }, v), h('div', { class: 'hs-lbl' }, l));
    const runs = hist.slice(0, 20).reverse();
    const max = Math.max(4, ...runs.map(r => r.perMin || 0));
    const graph = h('div', { class: 'hs-bars', 'aria-hidden': 'true' }, ...runs.map(r => {
      const b = h('i', { class: (r.perMin || 0) > 3 ? 'bad' : '' });
      b.style.height = Math.max(10, Math.round(((r.perMin || 0) / max) * 100)) + '%';
      return b;
    }));
    el('homeSession').replaceChildren(...[
      h('div', { class: 'hc-head' }, h('span', {}, liveStats ? 'This session' : 'Last session'),
        h('span', { class: 'hc-tag' + (liveStats ? ' live' : '') }, liveStats ? 'LIVE' : last && last.at ? new Date(last.at).toLocaleDateString([], { day: 'numeric', month: 'short' }) : '')),
      last && last.playMin
        ? h('div', { class: 'hs-row' }, stat(String(last.perMin), 'freezes / min'), stat(last.worstMs + ' ms', 'worst freeze'), stat(String(last.hitchesPerMin), 'hitches / min'))
        : h('div', { class: 'hc-empty' }, 'Your first session shows up here.'),
      last && last.playMin && runs.length > 2 && runs.some(r => (r.perMin || 0) > 0) ? graph : null].filter(Boolean));
  }

  // ------------------------------------------------------------------ playtime: total, this week, streak, last 7 days
  const hrs = m => m >= 600 ? Math.round(m / 60) + 'h' : m >= 60 ? (m / 60).toFixed(1).replace(/\.0$/, '') + 'h' : Math.round(m) + 'm';
  async function renderPlaytime(liveStats) {
    const box = el('homePlaytime');
    const p = api.playtime ? await api.playtime().catch(() => null) : null;
    if (!p) { box.replaceChildren(); return; }
    const live = liveStats && liveStats.playMin ? liveStats.playMin : 0;
    const days = { ...p.days }; if (live) days[p.today] = (days[p.today] || 0) + live;
    const key = d => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    const week = [];
    for (let i = 6; i >= 0; i--) { const d = new Date(); d.setDate(d.getDate() - i); week.push({ d, m: days[key(d)] || 0 }); }
    let streak = 0;
    for (let i = 0; i < 120; i++) { const d = new Date(); d.setDate(d.getDate() - i); if (days[key(d)]) streak++; else if (i > 0) break; }
    const weekMin = week.reduce((a, b) => a + b.m, 0), max = Math.max(30, ...week.map(w => w.m));
    const stat = (v, l) => h('div', { class: 'hs-stat' }, h('div', { class: 'hs-num num' }, v), h('div', { class: 'hs-lbl' }, l));
    const bars = h('div', { class: 'pt-week', 'aria-label': 'Playtime, last 7 days' }, ...week.map((w, i) => {
      const col = h('div', { class: 'pt-day' + (i === 6 ? ' today' : '') }, h('i', {}), h('span', {}, w.d.toLocaleDateString([], { weekday: 'narrow' })));
      col.firstChild.style.height = Math.max(w.m ? 8 : 3, Math.round(w.m / max * 100)) + '%';
      col.title = `${w.d.toLocaleDateString([], { weekday: 'long' })}: ${hrs(w.m)}`;
      return col;
    }));
    box.replaceChildren(
      h('div', { class: 'hc-head' }, h('span', {}, 'Playtime'), h('span', { class: 'hc-tag' }, (p.sessions + (live ? 1 : 0)) + ' sessions')),
      h('div', { class: 'hs-row' }, stat(hrs(p.totalMin + live), 'all time'), stat(hrs(weekMin), 'this week'), stat(streak + (streak === 1 ? ' day' : ' days'), 'streak')),
      bars);
  }

  async function renderRanked() {
    const box = el('homeRanked');
    const st = api.ranked ? await api.ranked.state().catch(() => null) : null;
    if (!st) { box.replaceChildren(h('div', { class: 'hc-head' }, h('span', {}, 'Ranked')), h('div', { class: 'hc-empty' }, 'Ranked is offline right now.')); return; }
    const sr = st.sr, tiers = st.tiers || [];
    const into = sr < 1000 ? sr / 1000 : sr >= 1900 ? 1 : ((sr - 1000) % 100) / 100;
    const next = sr >= 1900 ? 'Top tier' : sr < 1000 ? `${1000 - sr} SR to LT5` : `${100 - (sr - 1000) % 100} SR to ${tiers[Math.min(9, Math.floor((sr - 1000) / 100) + 1)] || 'next tier'}`;
    const played = (st.wins || 0) + (st.losses || 0);
    el('nametag').dataset.tier = st.tier && st.tier !== 'Unranked' ? st.tier : '';
    const bar = h('div', { class: 'hr-bar' }, h('i', {}));
    bar.firstChild.style.width = Math.round(into * 100) + '%';
    box.replaceChildren(
      h('div', { class: 'hr-top' },
        h('div', { class: 'hr-badge' }, st.tier === 'Unranked' ? '—' : st.tier),
        h('div', { class: 'hr-main' },
          h('div', { class: 'hr-sr' }, h('b', { class: 'num' }, String(sr)), ' SR'),
          h('div', { class: 'hr-sub' }, `${st.wins || 0}W · ${st.losses || 0}L` + (played ? ` · ${Math.round((st.wins || 0) * 100 / played)}%` : '') + (st.playMin ? ` · ${(st.playMin / 60).toFixed(1)} h` : ''))),
        h('button', { type: 'button', class: 'hl-link', onclick: () => document.querySelector('.tab[data-tab="ranked"]').click() }, 'Details →')),
      bar, h('div', { class: 'hr-next' }, next));
    renderPlayers(st);
  }

  // Orbit players heard on the ranked relay in the last 12 h (real players, newest first)
  async function renderPlayers(st) {
    const box = el('homePlayers');
    const me = ((await api.rankedMe().catch(() => null)) || {}).name || '';
    const ago = t => { const s = Date.now() / 1000 - t; return !t ? '' : s < 60 ? 'now' : s < 3600 ? Math.floor(s / 60) + 'm' : Math.floor(s / 3600) + 'h'; };
    const friends = await api.friends.list().catch(() => []);
    renderFriends(st, friends, ago);
    const isFriend = p => friends.some(f => f.uuid === (p.uuid || '').replace(/-/g, '') || f.name.toLowerCase() === p.name.toLowerCase());
    const list = (st.board || []).filter(p => p.name && p.name.toLowerCase() !== me.toLowerCase() && !isFriend(p)).sort((a, b) => (b.at || 0) - (a.at || 0)).slice(0, 3);
    box.classList.toggle('hidden', !list.length || friends.length > 0);   // one social card at a time: the column is full
    if (!list.length) return;
    box.replaceChildren(
      h('div', { class: 'hc-head' }, h('span', {}, 'Orbit players'), h('span', { class: 'hc-tag' }, `${(st.board || []).length} seen today`)),
      ...list.map(p => h('div', { class: 'hp-row' },
        h('img', { class: 'hp-face', alt: '', src: `https://mc-heads.net/avatar/${encodeURIComponent(p.uuid || p.name)}/32` }),
        h('span', { class: 'hp-name' }, p.name),
        h('span', { class: 'hp-tier num' }, p.tier === 'Unranked' ? '' : p.tier),
        h('span', { class: 'hp-ago' }, ago(p.at)),
        h('button', { type: 'button', class: 'hp-act', title: 'Add friend', 'aria-label': 'Add ' + p.name + ' as a friend',
          onclick: () => guard(async () => { await api.friends.add(p.name); toast(p.name + ' added to friends.'); renderPlayers(st); }) }, '+'))));
  }

  // Friends: online = heard on the Orbit relay in the last 10 minutes; anyone can be added by name (Mojang lookup).
  function renderFriends(st, friends, ago) {
    const box = el('homeFriends');
    const seen = new Map((st.board || []).map(p => [(p.uuid || '').replace(/-/g, ''), p]));
    const rows = friends.map(f => ({ f, p: seen.get(f.uuid) })).map(x => ({ ...x, on: !!(x.p && x.p.at && Date.now() / 1000 - x.p.at < 600) }))
      .sort((a, b) => (b.on - a.on) || ((b.p && b.p.at || 0) - (a.p && a.p.at || 0)));
    const online = rows.filter(r => r.on).length;
    const input = h('input', { class: 'hf-input', type: 'text', maxlength: 16, placeholder: 'Add a friend by name', spellcheck: 'false',
      onkeydown: e => { if (e.key === 'Enter') add(); } });
    const addRow = h('div', { class: 'hf-add' + (friends.length ? ' hidden' : '') }, input, h('button', { type: 'button', class: 'hf-btn', onclick: () => add() }, 'Add'));
    const add = () => guard(async () => { const n = input.value.trim(); if (!n) return; await api.friends.add(n); input.value = ''; toast(n + ' added to friends.'); renderPlayers(st); });
    box.replaceChildren(
      h('div', { class: 'hc-head' }, h('span', {}, 'Friends'), h('span', { class: 'hf-tools' },
        h('span', { class: 'hc-tag' }, friends.length ? `${online} online` : ''),
        h('button', { type: 'button', class: 'hp-act hf-plus', title: 'Add a friend', 'aria-label': 'Add a friend',
          onclick: () => { addRow.classList.toggle('hidden'); if (!addRow.classList.contains('hidden')) input.focus(); } }, '+'))),
      ...rows.slice(0, 3).map(({ f, p, on }) => h('div', { class: 'hp-row' + (on ? ' on' : '') },
        h('img', { class: 'hp-face', alt: '', src: `https://mc-heads.net/avatar/${encodeURIComponent(f.uuid || f.name)}/32` }),
        h('span', { class: 'hp-name' }, f.name),
        h('span', { class: 'hp-tier num' }, p && p.tier && p.tier !== 'Unranked' ? p.tier : ''),
        h('span', { class: 'hp-ago' }, on ? 'online' : p && p.at ? ago(p.at) : '—'),
        h('button', { type: 'button', class: 'hp-act', title: 'Remove friend', 'aria-label': 'Remove ' + f.name,
          onclick: () => guard(async () => { await api.friends.remove(f.uuid); renderPlayers(st); }) }, '×'))),
      ...(rows.length > 3 ? [h('div', { class: 'hc-empty' }, `+${rows.length - 3} more`)] : []),
      addRow);
    box.classList.toggle('hidden', !friends.length && (st.board || []).length > 1);   // no friends yet: the Orbit players card (with its + buttons) shows instead
  }

  // ------------------------------------------------------------------ you: worn cape + pet, emotes
  // The model's size comes from the stage height when it is drawn, so redraw it once the Play page is visible.
  let dress = { cape: null, capeFrames: null, bunny: null, id: '' };
  function skinBunny() {
    const a = S.account, src = S.mode !== 'offline' && a && a.skinUrl ? a.skinUrl : 'steve.png';
    return new Promise((ok, no) => {
      const img = new Image(); img.crossOrigin = 'anonymous';
      img.onload = () => { try { ok(OrbitScene.bunnyFromSkin(img)); } catch (e) { no(e); } };
      img.onerror = no; img.src = src;
    });
  }
  async function dressModel() {
    const c = api.capeList ? await api.capeList().catch(() => null) : null;
    if (c) {
      const cape = c.worn ? (c.capes || []).find(x => x.id === c.worn && x.unlocked) : null;
      const pet = c.pet && c.pet.unlocked && c.pet.on ? (c.pet.variants || []).find(v => v.id === c.pet.variant) : null;
      // "My skin" has no file: it is dressed from your own skin here, like the Skins page does
      let tex = pet ? pet.data : null;
      if (pet && pet.fromSkin) tex = await skinBunny().catch(() => null);
      const seat = (c.pet && c.pet.seat) || 'shoulder';
      dress = { cape: cape ? cape.data : null, capeFrames: cape && cape.frameUrls || null, bunny: tex, duck: !!(pet && pet.duck), seat,
        id: (cape ? cape.id : '') + '|' + (tex ? pet.id + seat : '') };
    }
    redrawModel();
  }
  function redrawModel() {
    if (!S.settings) return;
    const hgt = el('stage').clientHeight;
    if (!hgt) return;   // page hidden: drawn when it opens
    const key = dress.id + '|' + hgt;
    if (key === window.orbitModelKey) return;
    window.orbitModelKey = key;
    window.orbitModelOpts = { cape: dress.cape, capeFrames: dress.capeFrames, bunny: dress.bunny, duck: dress.duck, seat: dress.seat };
    el('stage').parentElement.classList.toggle('has-pet', !!dress.bunny);
    renderAccount();
  }
  window.addEventListener('resize', () => { clearTimeout(redrawModel.t); redrawModel.t = setTimeout(redrawModel, 200); });
  const stage = el('stage');
  let down = null, lastTap = 0;
  stage.addEventListener('pointerdown', e => { down = [e.clientX, e.clientY, performance.now()]; });
  stage.addEventListener('pointerup', e => {
    if (!down) return;
    const still = Math.hypot(e.clientX - down[0], e.clientY - down[1]) < 5 && performance.now() - down[2] < 350;
    down = null;
    if (!still) return;
    const rig = stage.querySelector('.rig');
    if (!rig) return;
    const now = performance.now(), cls = now - lastTap < 400 ? 'emote-backflip' : 'emote-wave';
    lastTap = now;
    rig.classList.remove('emote-wave', 'emote-backflip'); void rig.offsetWidth; rig.classList.add(cls);
    setTimeout(() => rig.classList.remove(cls), 1600);
  });

  // ------------------------------------------------------------------ parallax: the camera looks toward the mouse
  const cam = { x: 0, y: 0, tx: 0, ty: 0, raf: 0 };
  const step = () => {
    cam.x += (cam.tx - cam.x) * .06; cam.y += (cam.ty - cam.y) * .06;
    const r = document.documentElement.style;
    r.setProperty('--mx', cam.x.toFixed(4)); r.setProperty('--my', cam.y.toFixed(4));
    cam.raf = Math.abs(cam.tx - cam.x) + Math.abs(cam.ty - cam.y) > .001 ? requestAnimationFrame(step) : 0;
  };
  document.addEventListener('mousemove', e => {
    if (document.body.dataset.tab !== 'play' || document.body.classList.contains('reduce-motion')) return;
    cam.tx = e.clientX / innerWidth * 2 - 1; cam.ty = e.clientY / innerHeight * 2 - 1;
    if (!cam.raf) cam.raf = requestAnimationFrame(step);
  });

  // launching: the camera pushes into the world while Minecraft loads
  new MutationObserver(() => document.body.classList.toggle('launching', el('playBtn').classList.contains('busy')))
    .observe(el('playBtn'), { attributes: true, attributeFilter: ['class'] });

  // ------------------------------------------------------------------ wiring
  el('homeAll').addEventListener('click', () => {
    if (window.orbitRail) return window.orbitRail.to(el('serversBand'));
    const page = el('page-play'), band = el('serversBand');
    page.scrollTo({ top: band.offsetTop - 20, behavior: 'smooth' });
  });
  // Enter = PLAY on the Play page (not while typing or with a dialog open)
  document.addEventListener('keydown', e => {
    if (e.key !== 'Enter' || e.repeat || document.body.dataset.tab !== 'play') return;
    if (e.target.closest('input, textarea, select, button, [contenteditable]')) return;
    if (document.querySelector('.modal:not(.hidden)') || S.running || el('playBtn').classList.contains('busy')) return;
    el('playBtn').click();
  });

  let tries = 0;
  const boot = setInterval(() => {
    if ((S.settings && S.settings.renderer) || ++tries > 60) {
      clearInterval(boot);
      loadList(); renderSession(); renderRanked(); dressModel();
    }
  }, 250);
  const refresh = () => { if (S.settings && S.settings.renderer) { loadList(); renderRanked(); dressModel(); } };
  window.addEventListener('focus', refresh);
  document.addEventListener('orbit:tab', e => { if (e.detail === 'play') { refresh(); requestAnimationFrame(redrawModel); } });
  setInterval(() => { if (document.body.dataset.tab === 'play' && document.hasFocus()) pingServers(); }, 30000);
  api.on('game:stats', s => renderSession(s));
  api.on('game:ended', () => setTimeout(() => { renderSession(); renderRanked(); }, 1500));
})();
