'use strict';
// Admin page (owner only): staff roles, real downloads, Orbit players seen, and a private demo-users view.
(() => {
  const $ = id => document.getElementById(id);
  const o = window.orbit;
  if (!o || !o.admin || !o.ownerStatus) return;
  const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
  const say = (m, k) => (window.toast ? window.toast(m, k) : console.log(m));
  let staff = [], players = [], demo = null;

  function renderStaff() {
    $('adStaff').innerHTML = staff.length ? staff.map((s, i) => `<div class="sp-card glass ad-role"><span><b>${esc(s.name)}</b><em>[${esc(s.role)}]</em></span>${$('adStaffForm').classList.contains('hidden') ? '' : `<button class="btn small" data-rm="${i}">Remove</button>`}</div>`).join('')
      : '<div class="sp-empty">No staff yet. Appoint someone above.</div>';
  }
  async function publish(next, msg) {
    try { staff = await o.admin.setStaff(next); renderStaff(); say(msg); }
    catch (e) { say('Could not publish: ' + e.message, 'error'); }
  }
  $('adStaffForm').addEventListener('submit', e => {
    e.preventDefault();
    const name = $('adName').value.trim(), role = $('adRole').value.trim();
    if (!/^[A-Za-z0-9_]{1,16}$/.test(name)) return say('That is not a Minecraft name.', 'error');
    if (!/^[A-Za-z0-9 +&.-]{1,16}$/.test(role)) return say('Role: up to 16 letters, numbers, spaces or + & . -', 'error');
    publish([...staff.filter(s => s.name.toLowerCase() !== name.toLowerCase()), { name, role }], `${name} is now ${role}. Shows in game within 15 minutes.`);
    $('adName').value = ''; $('adRole').value = '';
  });
  $('adStaff').addEventListener('click', e => {
    const i = e.target.dataset && e.target.dataset.rm;
    if (i === undefined) return;
    const gone = staff[+i];
    publish(staff.filter((_, k) => k !== +i), `${gone.name} is no longer ${gone.role}.`);
  });

  function renderPlayers() {
    const rows = [...players, ...(demo || [])].sort((a, b) => b.sr - a.sr);
    $('adPlayers').innerHTML = rows.length ? rows.map(p => `<div class="ad-player"><b>${esc(p.name)}</b><small>${p.sr} SR · ${esc(p.tier)}</small></div>`).join('')
      : '<div class="sp-empty">No Orbit players on the relay in the last 12 hours.</div>';
  }

  async function load() {
    const who = await o.admin.who().catch(() => null);
    if (!who || (!who.owner && !who.viewer)) return;
    $('adminTab').classList.remove('hidden');
    $('adStaffForm').classList.toggle('hidden', !who.owner);   // read-only for staff viewers
    if (who.owner) o.admin.playtime().then(list => {   // everyone's playtime: the owner only
      $('adPlayHead').classList.remove('hidden'); $('adPlay').classList.remove('hidden');
      $('adPlay').innerHTML = list.length ? list.map(p => `<div class="ad-player"><b>${esc(p.name)}</b><small>${(p.minutes / 60).toFixed(1)} h</small></div>`).join('') : '<div class="sp-empty">No playtime reported in the last 12 hours yet (Orbit sends it every 30 minutes of play).</div>';
    }).catch(() => {});
    $('adPlayersHead').textContent = 'Orbit players seen (last 12 h, incl. demo players)';   // the same heading for everyone who sees demo users
    staff = await o.admin.staff().catch(() => []); renderStaff();
    players = await o.admin.players().catch(() => []);
    if (!demo) demo = await o.admin.demo().catch(() => []);
    renderPlayers();
    try {
      const d = await o.admin.downloads();
      $('adStats').innerHTML = [[d.installs, 'installer downloads'], [d.updates, 'auto-updates'], [players.length + (demo || []).length, 'players seen (12 h)']]
        .map(([n, l]) => `<div class="ad-stat"><b>${Number(n).toLocaleString()}</b><span>${l}</span></div>`).join('');
    } catch (e) { $('adStats').innerHTML = `<div class="sp-empty">Downloads unavailable: ${esc(e.message)}</div>`; }
  }
  document.querySelector('.tab[data-tab="admin"]').addEventListener('click', load);
  load();
})();
