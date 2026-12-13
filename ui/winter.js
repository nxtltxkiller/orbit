'use strict';
// Winter page: the calendar (days played unlock capes), your points, and buying a missed cape (click twice).
(() => {
  const $ = id => document.getElementById(id);
  const api = window.orbit && window.orbit.winter;
  if (!api || !$('page-winter')) return;
  const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
  const say = (m, k) => (window.toast ? window.toast(m, k) : console.log(m));
  let armed = null, armedAt = 0, timers = [];

  function render(s) {
    if (!s) return;
    $('wtPoints').textContent = s.points.toLocaleString();
    $('wtDays').textContent = `${s.days} of ${s.seasonDays} days played`;
    $('wtToday').textContent = !s.inSeason ? 'The calendar runs 1 December to 1 January'
      : s.todayCounted ? 'Today counted' : `Today: ${s.todayMinutes} of ${s.dayMinutes} minutes`;
    const nx = s.rewards.find(r => r.id === s.next);
    $('wtRank').classList.toggle('on', !!s.tryhard);
    $('wtRankState').textContent = s.tryhard ? 'Yours: everyone on Orbit sees [Tryhard] by your name' : `Play all ${s.seasonDays} days to New Year`;
    $('wtNext').textContent = nx ? `Next: ${nx.name} on day ${nx.need}` : 'Every calendar cape unlocked';
    // the track: one tick per day to New Year, rewards marked on their day
    const marks = new Map(s.rewards.filter(r => r.need > 0).map(r => [r.need, r]));
    let t = '';
    for (let d = 1; d <= s.seasonDays; d++) {
      const r = marks.get(d);
      t += `<span class="wt-day${d <= s.days ? ' on' : ''}${r ? ' gift' : ''}" title="${r ? esc(`Day ${d}: ${r.name}`) : `Day ${d}`}">${r ? d : ''}</span>`;
    }
    $('wtTrack').innerHTML = t;

    timers.forEach(clearInterval); timers = [];
    const grid = $('wtGrid');
    grid.replaceChildren();
    for (const r of s.rewards) {
      const card = document.createElement('div');
      card.className = 'wt-card' + (r.owned ? ' owned' : '');
      const how = r.special ? 'Play on 25 Dec' : `Day ${r.need}`;
      const state = r.owned ? (r.bought && !r.earned ? 'Bought' : 'Unlocked') : how;
      let btn = '';
      if (!r.owned && r.price) {
        const can = s.points >= r.price, isArmed = armed === r.id && Date.now() - armedAt < 4000;
        btn = `<button class="btn small ${isArmed ? 'primary' : ''} wt-buy" ${can ? '' : 'disabled'} data-id="${esc(r.id)}">${isArmed ? `Confirm · ${r.price}` : `Buy · ${r.price}`}</button>`;
      } else if (!r.owned) btn = '<span class="wt-only">Earn only</span>';
      card.innerHTML = `<div class="wt-pic"><div class="wt-cape"></div>${r.owned ? '' : '<span class="wt-lock"><svg viewBox="0 0 24 24"><path d="M7 11V8a5 5 0 0 1 10 0v3"/><rect x="5" y="11" width="14" height="10" rx="2"/></svg></span>'}</div>
        <div class="wt-info"><b>${esc(r.name)}</b><span class="wt-state">${esc(state)}</span>${btn}</div>`;
      const cape = card.querySelector('.wt-cape');
      cape.style.backgroundImage = `url("${r.data || ''}")`;   // set from script: the page's CSP blocks inline style attributes
      if (r.frameUrls && r.frameUrls.length) {   // animated capes play on hover
        let i = 0, iv = 0;
        card.addEventListener('mouseenter', () => { iv = setInterval(() => { cape.style.backgroundImage = `url("${r.frameUrls[i++ % r.frameUrls.length]}")`; }, 120); timers.push(iv); });
        card.addEventListener('mouseleave', () => { clearInterval(iv); cape.style.backgroundImage = `url("${r.data || ''}")`; });
      }
      grid.append(card);
    }
  }

  $('wtGrid').addEventListener('click', async e => {
    const b = e.target.closest('.wt-buy');
    if (!b || b.disabled) return;
    const id = b.dataset.id;
    if (armed !== id || Date.now() - armedAt > 4000) {   // first click arms, the second buys
      armed = id; armedAt = Date.now();
      refresh();
      setTimeout(() => { if (armed === id && Date.now() - armedAt >= 4000) { armed = null; refresh(); } }, 4100);
      return;
    }
    armed = null;
    try { render(await api.buy(id)); say('Cape bought. Wear it from Skins or the in-game Wardrobe.', 'good'); }
    catch (err) { say(err.message, 'error'); refresh(); }
  });

  const refresh = () => api.state().then(render).catch(err => console.log('[winter]', err));
  document.addEventListener('orbit:tab', e => { if (e.detail === 'winter') refresh(); });
  refresh();
})();
