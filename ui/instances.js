'use strict';
// Modpacks (your instances + Modrinth modpacks) and Speedrun (a one-click legal speedrun setup + a starter guide).
// Uses app.js helpers: $, h, guard, toast, modal, fmtNum, api.
(() => {
  const I = { list: [], hits: [], total: 0, seq: 0, started: false, busy: '', preview: [], srMc: '1.16.1', srCat: 'rsg' };

  // ---------------------------------------------------------------- shared
  api.instances.onProgress(d => {
    I.busy = d.text || '';
    for (const id of ['instBusy', 'srBusy']) { const el = $(id); if (el) { el.textContent = I.busy; el.classList.toggle('hidden', !I.busy); } }
    if (!I.busy) { renderPacks(); renderSr(); }
  });
  async function refresh() { I.list = (await guard(() => api.instances.list())) || []; renderLibrary(); renderSrLibrary(); }
  const icon = (src, letter, cls = 'mr-icon') => { const el = h('div', { class: cls }); if (src) el.style.backgroundImage = `url("${src}")`; else el.textContent = letter; return el; };
  const ago = t => { if (!t) return 'never'; const m = (Date.now() - t) / 60000; return m < 60 ? Math.max(1, Math.round(m)) + ' min ago' : m < 1440 ? Math.round(m / 60) + ' h ago' : Math.round(m / 1440) + ' d ago'; };

  async function play(inst) {
    toast(`Starting ${inst.name} (Minecraft ${inst.mc})`);
    const r = await guard(() => api.launch({ instance: inst.id, offline: S.mode === 'offline' || !S.account }));
    if (r && r.needsLunarClosed) toast('Close Lunar Client first.', 'error');
    refresh();
  }
  async function remove(inst) {
    const ok = await modal(`Remove ${inst.name}?`, 'Moves the whole folder (mods, configs, worlds) to ~/.orbit/instances-trash, so it can still be recovered by hand.',
      [{ label: 'Cancel', value: false }, { label: 'Remove', value: true, kind: 'danger' }]);
    if (!ok) return;
    if (await guard(() => api.instances.remove(inst.id))) { toast(`Removed ${inst.name}`); refresh(); }
  }
  function instCard(inst) {
    const kind = inst.kind === 'speedrun' ? 'Speedrun' : inst.kind === 'modpack' ? 'Modpack' : 'Custom';
    return h('div', { class: 'inst-card' },
      icon(inst.icon, inst.name[0], 'mr-icon inst-icon'),
      h('div', { class: 'inst-main' },
        h('div', { class: 'mr-title' }, inst.name),
        h('div', { class: 'mr-by' }, `${kind} · Minecraft ${inst.mc} · Fabric${inst.loaderVersion ? ' ' + inst.loaderVersion : ''} · ${inst.mods} mods`),
        h('div', { class: 'mr-by' }, `Played ${ago(inst.lastPlayed)}`)),
      h('div', { class: 'inst-actions' },
        h('button', { class: 'btn small primary', onclick: () => play(inst) }, 'Play'),
        h('button', { class: 'btn small', onclick: () => api.instances.open(inst.id) }, 'Folder'),
        h('button', { class: 'btn small', onclick: () => remove(inst) }, 'Remove')));
  }

  // ---------------------------------------------------------------- Modpacks page
  document.querySelectorAll('#packTabs button').forEach(b => b.addEventListener('click', () => {
    document.querySelectorAll('#packTabs button').forEach(x => x.classList.toggle('active', x === b));
    document.querySelectorAll('.ptab').forEach(t => t.classList.toggle('active', t.id === 'ptab-' + b.dataset.ptab));
    if (b.dataset.ptab === 'browse' && !I.started) search(true);
  }));
  function renderLibrary() {
    const own = I.list.filter(i => i.kind !== 'speedrun');
    $('instGrid').replaceChildren(
      h('div', { class: 'inst-card inst-orbit' },
        icon('orbit.png', 'O', 'mr-icon inst-icon'),
        h('div', { class: 'inst-main' }, h('div', { class: 'mr-title' }, 'Orbit'), h('div', { class: 'mr-by' }, 'Your main game: Orbit HUD, cosmetics, PvP mods and tuning')),
        h('div', { class: 'inst-actions' }, h('button', { class: 'btn small primary', onclick: () => document.querySelector('.tab[data-tab="play"]').click() }, 'Open Play'))),
      ...own.map(instCard));
    $('instEmpty').classList.toggle('hidden', own.length > 0);
  }
  async function search(reset) {
    const seq = ++I.seq;
    I.started = true;
    if (reset) { I.hits = []; renderPacks(true); }
    const res = await guard(() => api.instances.packs({ query: $('packQuery').value.trim(), sort: $('packSort').value, offset: I.hits.length }));
    if (!res || seq !== I.seq) return;
    I.total = res.total; I.hits.push(...res.hits);
    renderPacks();
  }
  function renderPacks(loading) {
    const grid = $('packGrid');
    if (!grid) return;
    if (!I.hits.length) { grid.replaceChildren(h('div', { class: 'mr-empty' }, loading ? 'Searching Modrinth modpacks...' : 'No Fabric modpack matches that.')); $('packMore').classList.add('hidden'); return; }
    grid.replaceChildren(...I.hits.map(p => h('div', { class: 'mr-card' }, icon(p.icon, p.title[0]),
      h('div', {}, h('div', { class: 'mr-title' }, p.title), h('div', { class: 'mr-by' }, `by ${p.author}${p.versions[0] ? ' · ' + p.versions[0] : ''}`)),
      h('div', { class: 'mr-desc' }, p.description),
      h('div', { class: 'mr-foot' }, h('div', { class: 'mr-stats' }, h('b', {}, fmtNum(p.downloads)), ` downloads${p.categories.length ? ' · ' + p.categories.join(', ') : ''}`),
        h('button', { class: 'btn small primary', disabled: !!I.busy, onclick: () => installPack(p) }, I.busy ? 'Busy' : 'Install')))));
    $('packMore').classList.toggle('hidden', I.hits.length >= I.total);
  }
  async function installPack(p) {
    const inst = await guard(() => api.instances.installPack(p.id));
    if (inst) { toast(`${inst.name} is ready: Minecraft ${inst.mc}, ${inst.mods} mods`, 'good'); await refresh(); document.querySelector('#packTabs [data-ptab="library"]').click(); }
  }
  let packTimer;
  $('packQuery').addEventListener('input', () => { clearTimeout(packTimer); packTimer = setTimeout(() => search(true), 350); });
  $('packSort').addEventListener('change', () => search(true));
  $('packMore').addEventListener('click', () => search(false));
  $('newInstBtn').addEventListener('click', async () => {
    const form = $('newInstForm');
    if (!form.classList.toggle('hidden')) {
      const versions = (await guard(() => api.instances.versions())) || ['1.21.11'];
      $('newInstMc').replaceChildren(...versions.map(v => h('option', { value: v }, v)));
      $('newInstName').focus();
    }
  });
  $('newInstGo').addEventListener('click', async () => {
    const name = $('newInstName').value.trim() || 'My instance';
    const inst = await guard(() => api.instances.create({ name, mc: $('newInstMc').value }));
    if (inst) { $('newInstForm').classList.add('hidden'); $('newInstName').value = ''; toast(`Created ${inst.name}. Drop mods into its folder, then press Play.`, 'good'); refresh(); api.instances.open(inst.id); }
  });

  // ---------------------------------------------------------------- Speedrun page
  document.querySelectorAll('#srVersions button').forEach(b => b.addEventListener('click', () => {
    document.querySelectorAll('#srVersions button').forEach(x => x.classList.toggle('active', x === b));
    I.srMc = b.dataset.mc; loadPreview();
  }));
  document.querySelectorAll('#srCats button').forEach(b => b.addEventListener('click', () => {
    document.querySelectorAll('#srCats button').forEach(x => x.classList.toggle('active', x === b));
    I.srCat = b.dataset.cat; loadPreview();
  }));
  async function loadPreview() {
    $('srMods').replaceChildren(h('div', { class: 'mr-empty' }, 'Reading the legal mods list...'));
    const list = await guard(() => api.instances.speedrunPreview({ mc: I.srMc, category: I.srCat }));
    I.preview = list || [];
    renderSr();
  }
  function renderSr() {
    const box = $('srMods');
    if (!box) return;
    box.replaceChildren(...I.preview.map(m => h('div', { class: 'sr-mod' }, h('b', {}, m.name), h('span', {}, m.description || ''))));
    $('srCount').textContent = I.preview.length ? `${I.preview.length} legal mods for ${I.srMc} ${I.srCat.toUpperCase()}` : '';
    $('srCreate').disabled = !!I.busy || !I.preview.length;
    $('srCreate').textContent = I.busy ? 'Setting up...' : `Create ${I.srMc} ${I.srCat.toUpperCase()} instance`;
  }
  function renderSrLibrary() {
    const mine = I.list.filter(i => i.kind === 'speedrun');
    $('srLibrary').replaceChildren(...mine.map(instCard));
    $('srLibraryWrap').classList.toggle('hidden', !mine.length);
  }
  $('srCreate').addEventListener('click', async () => {
    const inst = await guard(() => api.instances.createSpeedrun({ mc: I.srMc, category: I.srCat }));
    if (inst) { toast(`${inst.name} is ready with ${inst.mods} legal mods. Press Play, then F6 resets a run.`, 'good'); refresh(); }
  });
  document.querySelectorAll('[data-srlink]').forEach(a => a.addEventListener('click', e => { e.preventDefault(); api.openUrl(a.dataset.srlink); }));

  // first visit of each page loads its data
  document.querySelectorAll('.tab[data-tab="packs"], .tab[data-tab="speedrun"]').forEach(t => t.addEventListener('click', () => {
    refresh();
    if (t.dataset.tab === 'speedrun' && !I.preview.length) loadPreview();
  }));
})();
