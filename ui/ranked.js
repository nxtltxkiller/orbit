'use strict';
// Ranked page: your SR card, the Orbit tier list (Tier 1..5, high and low), and your recent rounds.
(() => {
  const $ = id => document.getElementById(id);
  const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
  const head = (who, size) => `https://mc-heads.net/avatar/${encodeURIComponent(who || 'MHF_Steve')}/${size}`;
  const ago = t => { const s = (Date.now() - t) / 1000; return s < 60 ? 'just now' : s < 3600 ? Math.floor(s / 60) + 'm ago' : s < 86400 ? Math.floor(s / 3600) + 'h ago' : Math.floor(s / 86400) + 'd ago'; };
  // Demo users (owner's PC only): an 8x8 Minecraft-style face drawn from the name, so they don't all look like Steve
  const faces = new Map();
  const usedFaces = new Set();   // no two demo players share a face
  const demoFace = (name, salt = 0) => {
    if (!salt && faces.has(name)) return faces.get(name);
    let h = 2166136261 ^ salt; for (const ch of name) h = Math.imul(h ^ ch.charCodeAt(0), 16777619);
    const r = () => ((h = Math.imul(h ^ (h >>> 15), 2246822507) >>> 0) / 4294967296);
    const SKIN = ['#F2C9A0', '#E0AC7E', '#C68A5C', '#9A6440', '#6E4528', '#FFDDC4'], HAIR = ['#2A1C12', '#5A3A22', '#C8A048', '#1A1A1E', '#8A2A1A', '#E8E0D0', '#3A6AE0', '#C83AA0', '#3ACF6A'];
    const EYES = ['#3A6AE0', '#3A8A3A', '#4A2A1A', '#1A1A1E', '#8A3AE0', '#E03A3A'];
    const skin = SKIN[Math.floor(r() * SKIN.length)], hair = HAIR[Math.floor(r() * HAIR.length)], eye = EYES[Math.floor(r() * EYES.length)];
    const hairRows = 1 + Math.floor(r() * 3), sides = r() < 0.6, mask = r() < 0.12, hat = r() < 0.15 ? HAIR[Math.floor(r() * HAIR.length)] : null;
    const shade = (hex, k) => { const n = parseInt(hex.slice(1), 16); const f = v => Math.max(0, Math.min(255, Math.round(v * k))); return `rgb(${f(n >> 16)},${f((n >> 8) & 255)},${f(n & 255)})`; };
    const c = document.createElement('canvas'); c.width = c.height = 8;
    const g = c.getContext('2d');
    const px = (x, y, col) => { g.fillStyle = col; g.fillRect(x, y, 1, 1); };
    g.fillStyle = skin; g.fillRect(0, 0, 8, 8);
    for (let y = 0; y < 8; y++) { px(0, y, shade(skin, 0.86)); px(7, y, shade(skin, 0.86)); }   // shaded cheeks / jaw
    // hair: a style (short, fringe, side part, long, spiky), with highlight pixels
    const style = Math.floor(r() * 5);
    g.fillStyle = hair; g.fillRect(0, 0, 8, hairRows);
    if (style === 1) g.fillRect(1, hairRows, 6, 1);                                   // fringe
    if (style === 2) { g.fillRect(0, hairRows, 5, 1); g.fillRect(0, hairRows + 1, 2, 1); }   // side part
    if (style === 3 || sides) { g.fillRect(0, 0, 1, 6); g.fillRect(7, 0, 1, 6); }        // long sides
    if (style === 4) for (let x = 0; x < 8; x += 2) px(x, hairRows, hair);             // spikes
    for (let i = 0; i < 3; i++) px(1 + Math.floor(r() * 6), Math.floor(r() * hairRows), shade(hair, 1.35));   // highlights
    // eyes, brows, nose, mouth
    g.fillStyle = '#FFFFFF'; g.fillRect(1, 4, 2, 1); g.fillRect(5, 4, 2, 1);
    g.fillStyle = eye; g.fillRect(2, 4, 1, 1); g.fillRect(5, 4, 1, 1);
    if (r() < 0.7) { g.fillStyle = shade(hair, 0.8); g.fillRect(1, 3, 2, 1); g.fillRect(5, 3, 2, 1); }   // brows
    px(3, 5, shade(skin, 0.8)); px(4, 5, shade(skin, 0.8));                           // nose shadow
    g.fillStyle = r() < 0.5 ? shade(skin, 0.62) : '#8A3A3A'; g.fillRect(3, 6, 2, 1);  // mouth
    if (r() < 0.18) { g.fillStyle = shade(hair, 0.9); g.fillRect(1, 6, 6, 2); px(3, 6, shade(skin, 0.62)); px(4, 6, shade(skin, 0.62)); }   // beard
    if (r() < 0.14) { g.fillStyle = '#16161A'; g.fillRect(1, 4, 6, 1); px(3, 4, '#3A3A40'); px(4, 4, '#3A3A40'); }   // shades
    if (mask) { g.fillStyle = r() < 0.5 ? '#1A1A1E' : '#2A6AE0'; g.fillRect(0, 5, 8, 3); }   // face mask
    if (r() < 0.12) { g.fillStyle = HAIR[Math.floor(r() * HAIR.length)]; g.fillRect(0, 2, 8, 1); }   // headband
    if (hat) { g.fillStyle = hat; g.fillRect(0, 0, 8, 2); g.fillStyle = shade(hat, 0.7); g.fillRect(0, 2, 8, 1); }   // beanie / cap brim
    if (r() < 0.1) { const hood = HAIR[Math.floor(r() * HAIR.length)]; g.fillStyle = hood; g.fillRect(0, 0, 8, 1); g.fillRect(0, 0, 1, 8); g.fillRect(7, 0, 1, 8); }   // hoodie
    const url = c.toDataURL();
    if (usedFaces.has(url) && salt < 50) return demoFace(name, salt + 1);   // a twin: draw again with another seed
    usedFaces.add(url); faces.set(name, url); return url;
  };
  const tierClass = t => (t === 'Unranked' ? 'ur' : 't' + t.slice(2));   // t1 .. t5

  let view = 'all';
  document.getElementById('rkView').addEventListener('click', e => {
    const b = e.target.closest('button[data-view]');
    if (!b || b.dataset.view === view) return;
    view = b.dataset.view;
    document.querySelectorAll('#rkView button').forEach(x => x.classList.toggle('active', x === b));
    load();
  });
  async function load() {
    const api = window.orbit && window.orbit.ranked;
    if (!api) return;
    const s = await api.state().catch(() => null);
    if (!s) return;
    const me = (window.orbit.rankedMe && await window.orbit.rankedMe().catch(() => null)) || {};
    // owner only: the Admin page's demo users join this PC's tier list (never sent anywhere; other PCs can't load them)
    // All = everyone (on the owner's PC that includes the Admin page's demo users); Verified = players heard on the relay
    const real = s.board;
    const demo = window.orbit.admin ? await window.orbit.admin.demo().catch(() => []) : [];
    s.board = view === 'verified' ? real : [...real, ...demo].sort((a, b) => b.sr - a.sr);
    document.querySelector('#rkView [data-view=all]').textContent = demo.length ? 'All (incl. demo)' : 'All';
    // the All tab also lists every player as a grid, highest SR first (the tab's name says it includes demo users)
    const showAll = view === 'all';
    $('rkAllHead').classList.toggle('hidden', !showAll); $('rkAll').classList.toggle('hidden', !showAll);
    if (showAll) {
      $('rkAllNote').textContent = `${s.board.length.toLocaleString()} players${demo.length ? ' (incl. demo)' : ''}`;
      $('rkAll').innerHTML = s.board.map(p => `<div class="ad-player"><b>${esc(p.name)}</b><small>${p.sr} SR · ${esc(p.tier)}</small></div>`).join('');
    }
    // hero
    const face = $('rkFace');
    face.style.backgroundImage = `url("${head(me.uuid || me.name, 96)}")`;
    $('rkName').textContent = me.name || 'You';
    $('rkSr').textContent = s.sr;
    const badge = $('rkTier');
    badge.textContent = s.tier;
    badge.className = 'rk-badge ' + tierClass(s.tier);
    const played = s.wins + s.losses;
    $('rkRecord').textContent = `${s.wins}W · ${s.losses}L · ${played ? Math.round(s.wins * 100 / played) : 0}% win rate · ${((s.playMin || 0) / 60).toFixed(1)} h played on Orbit`;
    const into = s.sr < 1000 ? s.sr / 1000 : s.sr >= 1900 ? 1 : ((s.sr - 1000) % 100) / 100;
    $('rkBar').style.setProperty('--p', Math.round(into * 100) + '%');
    $('rkNext').textContent = s.sr >= 1900 ? 'Top tier' : s.sr < 1000 ? `${1000 - s.sr} SR to LT5` : `${100 - (s.sr - 1000) % 100} SR to ${s.tiers[Math.min(9, Math.floor((s.sr - 1000) / 100) + 1)]}`;
    // tier per kit
    const kb = $('rkKits');
    kb.replaceChildren(...(s.kits || []).map(k => { const c = document.createElement('span'); c.className = 'rk-kit ' + tierClass(k.tier); c.innerHTML = `<b>${esc(k.kit)}</b> ${esc(k.tier)} <small>${k.w}W ${k.l}L</small>`; return c; }));
    if (!(s.kits || []).length) kb.innerHTML = '<span class="rk-kit-note">Kit tiers (Sword, UHC, Pot, Crystal...) appear after your first rounds in each kit</span>';
    // tier list
    const cols = $('rkTiers');
    cols.replaceChildren();
    for (let n = 1; n <= 5; n++) {
      const col = document.createElement('div');
      col.className = 'rk-col t' + n;
      const people = s.board.filter(p => p.tier.endsWith(String(n)));
      col.innerHTML = `<div class="rk-col-head"><b>Tier ${n}</b><span>${people.length}</span></div>`;
      const list = document.createElement('div');
      list.className = 'rk-col-list';
      if (!people.length) list.innerHTML = '<div class="rk-empty">Nobody yet</div>';
      for (const p of people.slice(0, 60)) {
        const row = document.createElement('div');
        row.className = 'rk-player' + (p.tier.startsWith('HT') ? ' high' : '') + (me.name && p.name.toLowerCase() === me.name.toLowerCase() ? ' me' : '');
        row.innerHTML = `<span class="rk-head"></span><b>${esc(p.name)}</b><span class="rk-chip">${p.tier.slice(0, 2)}</span><span class="rk-sr">${p.best ? esc(p.best.kit) : p.sr}</span>`;
        row.firstChild.style.backgroundImage = `url("${p.demo ? demoFace(p.name) : head(p.uuid || p.name, 32)}")`;
        list.append(row);
      }
      if (people.length > 60) list.insertAdjacentHTML('beforeend', `<div class="rk-empty">+${people.length - 60} more</div>`);
      col.append(list);
      cols.append(col);
    }
    $('rkBoardNote').textContent = (s.offline ? 'Relay unreachable: showing only you.' : `${s.board.length} Orbit player${s.board.length === 1 ? '' : 's'} seen in the last 12 hours`)
      + (s.sr < 1000 ? ` · You're Unranked (${s.sr} SR): ${1000 - s.sr} SR to LT5` : '');
    // matches
    const box = $('rkMatches');
    box.replaceChildren();
    if (!s.matches.length) box.innerHTML = '<div class="rk-empty">No rounds yet. Fight someone 1v1 on any server: the round counts when one of you dies.</div>';
    for (const m of s.matches) {
      const row = document.createElement('div');
      row.className = 'rk-match ' + (m.res === 'W' ? 'win' : 'loss') + (m.counted ? '' : ' void');
      const delta = m.counted ? `<span class="rk-delta">${m.delta >= 0 ? '+' : ''}${m.delta}</span>` : `<span class="rk-why">Not counted · ${esc(m.why)}</span>`;
      row.innerHTML = `<span class="rk-res">${m.res === 'W' ? 'WIN' : 'LOSS'}</span><span class="rk-head"></span><div><b>${esc(m.opp)}</b><span>${m.oppSr} SR (${esc(m.src)}) · ${esc(m.server || 'server')} · ${ago(m.t)}</span></div>${delta}`;
      row.children[1].style.backgroundImage = `url("${head(m.opp, 32)}")`;
      box.append(row);
    }
  }

  // ---------------------------------------------------------------- coach
  const fmt = s => (s.value === null ? '–' : s.decimals ? s.value.toFixed(s.decimals) : Math.round(s.value)) + (s.value === null ? '' : s.unit);
  async function coach() {
    const api = window.orbit && window.orbit.coach;
    const box = $('coach');
    if (!api || !box) return;
    const r = await api.report().catch(() => null);
    box.replaceChildren();
    if (!r || !r.samples.fights) {
      $('coachNote').textContent = '';
      box.innerHTML = '<div class="rk-empty">No fights recorded yet. Fight a few players (or Orbit\'s bot in your practice world) and the coach reads them here.</div>';
      return;
    }
    $('coachNote').textContent = `From your last ${r.samples.fights} fights · ${Math.round(r.samples.seconds / 60)} min · ${r.samples.hits} hits landed, ${r.samples.taken} taken`;
    const by = Object.fromEntries(r.skills.map(s => [s.id, s]));
    // what to work on: the three weakest, each with a tip and videos
    const focus = document.createElement('div');
    focus.className = 'coach-focus';
    r.focus.forEach((id, i) => {
      const s = by[id];
      const card = document.createElement('div');
      card.className = 'coach-card';
      card.innerHTML = `<div class="coach-card-head"><span class="coach-rank">${i + 1}</span><div><span class="coach-kicker">Work on</span><b>${esc(s.name)}</b></div><span class="coach-val">${fmt(s)}<small>goal ${s.decimals ? s.target.toFixed(s.decimals) : s.target}${s.unit}</small></span></div>
        <p class="coach-what">${esc(s.what)}</p><p class="coach-tip">${esc(s.tip)}</p><div class="coach-vids"></div>`;
      for (const v of s.videos) {
        const a = document.createElement('button');
        a.className = 'coach-vid';
        a.innerHTML = `<span class="coach-play"></span>${esc(v.title)}`;
        a.onclick = () => api.open(v.url);
        card.querySelector('.coach-vids').append(a);
      }
      focus.append(card);
    });
    if (!r.focus.length) focus.innerHTML = '<div class="rk-empty">Every skill is at or above its goal. Keep it up.</div>';
    box.append(focus);
    // all skills as bars
    const bars = document.createElement('div');
    bars.className = 'coach-bars';
    for (const s of r.skills) {
      const row = document.createElement('div');
      const pct = s.score === null ? 0 : Math.min(100, Math.round(s.score * 80));   // the goal sits at 80% of the bar
      row.className = 'coach-bar' + (s.score === null ? ' none' : s.score >= 1 ? ' good' : s.score >= 0.75 ? ' ok' : ' bad');
      row.innerHTML = `<span>${esc(s.name)}</span><div class="coach-track"><div class="coach-fill"></div><div class="coach-goal"></div></div><b>${fmt(s)}</b>`;
      row.querySelector('.coach-fill').style.width = pct + '%';
      row.title = s.what;
      bars.append(row);
    }
    box.append(bars);
    if (r.strengths.length) {
      const st = document.createElement('div');
      st.className = 'coach-strengths';
      st.textContent = 'Strengths: ' + r.strengths.map(id => by[id].name).join(', ');
      box.append(st);
    }
  }

  document.addEventListener('orbit:tab', e => { if (e.detail === 'ranked') { load(); coach(); } });
  const wire = () => { const b = $('rkRefresh'); if (b) b.onclick = () => { load(); coach(); }; };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', wire); else wire();
})();
