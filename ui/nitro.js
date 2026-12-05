'use strict';
// Nitro page: every Windows tweak from the Nitro engine, ticked by group, with Apply / Undo and the network fix.
(() => {
  const $ = id => document.getElementById(id);
  const api = window.orbit && window.orbit.nitro;
  if (!api || !$('nxGroups')) return;
  const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
  const NAMES = { gaming: 'Gaming', minecraft: 'Minecraft', network: 'Network', startup: 'Startup apps', bloat: 'Bloat apps', privacy: 'Privacy' };
  const GAIN = { real: 'REAL GAIN', small: 'SMALL', placebo: 'PLACEBO', tradeoff: 'TRADE-OFF', privacy: 'PRIVACY', clean: 'CLEANUP' };
  let tweaks = [], loaded = false;
  const busy = (on, msg) => { for (const b of ['nxDoRec', 'nxApply', 'nxUndo', 'nxNet', 'nxNetUndo']) $(b).disabled = on; $('nxStatus').textContent = msg || ''; };
  const log = lines => { $('nxLog').classList.remove('hidden'); $('nxLog').textContent = (lines || []).join('\n'); };
  const clean = e => String(e && e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');

  function render() {
    const groups = {};
    for (const t of tweaks) (groups[t.group] = groups[t.group] || []).push(t);
    $('nxGroups').innerHTML = Object.keys(NAMES).filter(g => groups[g]).map(g => `<div class="nx-group"><h3>${NAMES[g]}<small>${groups[g].filter(t => t.applied).length}/${groups[g].length} on</small></h3><div class="nx-list">` +
      groups[g].map(t => `<label class="nx-item${t.applied ? ' on' : ''}"><input type="checkbox" value="${esc(t.id)}"${t.unavailable ? ' disabled' : ''}>` +
        `<span><b>${esc(t.title)}</b>${t.applied ? '<span class="nx-tag done">ON</span>' : ''}${t.admin ? '<span class="nx-tag admin">ADMIN</span>' : ''}${GAIN[t.gain] ? `<span class="nx-tag gain">${GAIN[t.gain]}</span>` : ''}` +
        `<p>${esc(t.why)}${t.unavailable ? ' (' + esc(t.unavailable) + ')' : ''}</p></span></label>`).join('') + '</div></div>').join('');
  }
  async function load() {
    busy(true, 'Reading your PC...');
    try { tweaks = await api.list(); loaded = true; render(); busy(false, `${tweaks.filter(t => t.applied).length} of ${tweaks.length} tweaks on`); }
    catch (e) { busy(false, 'Could not read the tweaks: ' + clean(e)); }
  }
  async function run(action, ids) {
    if (!ids.length) return $('nxStatus').textContent = action === 'rec' ? 'All recommended tweaks are already on.' : 'Tick some tweaks first.';
    if (action === 'rec') action = 'apply';
    busy(true, (action === 'apply' ? 'Applying ' : 'Undoing ') + ids.length + ' tweak' + (ids.length > 1 ? 's' : '') + '... (accept the admin prompt if Windows asks)');
    try {
      const r = await api.run(action, ids);
      log([...(r.log || []), ...(r.errors || []).map(e => 'ERROR: ' + e)]);
      await load();
      $('nxStatus').textContent = (r.ok ? 'Done. ' : 'Finished with problems. ') + $('nxStatus').textContent + (action === 'apply' ? ' · restart the PC for everything to kick in' : '');
    } catch (e) { busy(false, clean(e)); }
  }
  const ticked = () => [...document.querySelectorAll('#nxGroups input:checked')].map(i => i.value);
  $('nxApply').addEventListener('click', () => run('apply', ticked()));
  $('nxUndo').addEventListener('click', () => run('undo', ticked()));
  $('nxDoRec').addEventListener('click', async () => { if (!loaded) await load(); run('rec', tweaks.filter(t => t.rec === 'do' && !t.applied && !t.unavailable).map(t => t.id)); });
  const net = async undo => {
    busy(true, (undo ? 'Undoing' : 'Running') + ' the network fix... (accept the admin prompt; Wi-Fi drops for a few seconds)');
    try { log(await api.network(undo)); busy(false, undo ? 'Network settings put back.' : 'Network fix done. Your before/after ping is below.'); }
    catch (e) { busy(false, clean(e)); }
  };
  $('nxNet').addEventListener('click', () => net(false));
  $('nxNetUndo').addEventListener('click', () => net(true));
  document.querySelector('.tab[data-tab="nitro"]').addEventListener('click', () => { if (!loaded) load(); });
})();
