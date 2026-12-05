'use strict';
// Stats page: "Your PC" — the hardware Orbit tuned for, its tier, and what is holding it back.
(() => {
  const box = document.createElement('section');
  box.className = 'pc-card glass'; box.id = 'pcReport';
  const page = document.getElementById('page-history');
  page.insertBefore(box, page.querySelector('.note'));
  const row = (k, v) => h('div', { class: 'pc-row' }, h('span', {}, k), h('b', {}, v));
  let loaded = false;
  async function load() {
    if (loaded || !api.pcReport) return;
    loaded = true;
    const r = await api.pcReport().catch(() => null);
    if (!r) { box.remove(); return; }
    box.replaceChildren(
      h('div', { class: 'pc-head' }, h('span', { class: 'kicker' }, 'Your PC'), h('span', { class: 'pc-tier t-' + r.tier }, r.tier + '-end')),
      h('div', { class: 'pc-grid' },
        row('GPU', r.gpu ? r.gpu.name : 'Unknown'), row('CPU', `${r.cpu.replace(/\s+\d+-Core Processor/i, '').replace(/^(AMD|Intel\(R\)) /, '')} · ${r.threads} threads`),
        row('RAM', `${Math.round(r.ramMb / 1024)} GB` + (r.ram.length ? ` · ${r.ram.length} stick${r.ram.length > 1 ? 's' : ''}${r.ram[0].mhz ? ' @ ' + r.ram[0].mhz + ' MT/s' : ''}` : ''))),
      h('div', { class: 'pc-tips' }, ...r.tips.map(t => h('div', { class: 'pc-tip' }, h('span', { class: 'pc-k' }, t.k), t.t))));
  }
  document.addEventListener('orbit:tab', e => { if (e.detail === 'history') load(); });
})();
