'use strict';
// Skins page: a wardrobe (Orbit's own skins, uploads, copies of any player's skin, and a backup of
// the one on the account), a big 3D preview lit in the skin's own colour, capes, and Wear it, which
// uploads the skin to the Microsoft account. Uses app.js's helpers (api, $, h, toast, modal, guard, S).
(() => {
  const K = {
    list: [], info: new Map(), sel: null, started: false, ready: null,
    acct: null, acctState: 'none', acctError: '', currentId: null, capes: [], cape: undefined,
    pose: 'idle', layer: true, busy: false, model: null, shown: '',
    ocapes: [], ocapeWorn: '', ocape: undefined,
    pet: null, petWant: undefined,   // shoulder bunny: { unlocked, on, variant, variants, worn }, and the look picked here ('' = none)   // Orbit capes: the list, the one in the worn skin, the one picked here
  };
  const SOURCE = { orbit: 'Orbit original', file: 'Uploaded', player: 'Copied from a player', account: 'Backed up from your account' };
  const DEFAULT = 'frost-knight';
  const msg = e => String(e && e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
  const reduced = () => document.body.classList.contains('reduce-motion');
  const byId = id => K.list.find(e => e.id === id);
  const activeCape = () => (K.capes.find(c => c.active) || {}).id || '';
  const wantOcape = () => (K.ocape !== undefined ? K.ocape : K.ocapeWorn);
  const wornPet = () => (K.pet ? String(K.pet.worn || '').split('@')[0] : '');
  const wornSeat = () => (K.pet && String(K.pet.worn || '').includes('@head') ? 'head' : 'shoulder');
  const wantPet = () => (K.petWant !== undefined ? K.petWant : wornPet());
  const wantSeat = () => (K.pet && K.pet.seat) || 'shoulder';

  // ---------------------------------------------------------------- reading skins
  function loadImg(src) {
    return new Promise((resolve, reject) => {
      const i = new Image();
      i.onload = () => resolve(i);
      i.onerror = () => reject(new Error('That image could not be read.'));
      i.src = src;
    });
  }
  // Old 64x32 skins have no separate left arm and leg: Minecraft mirrors the right ones, face by face.
  function legacyLimbs(g, img) {
    const copy = (sx, sy, w, h, dx, dy) => { g.save(); g.translate(dx + w, dy); g.scale(-1, 1); g.drawImage(img, sx, sy, w, h, 0, 0, w, h); g.restore(); };
    for (const [sx, sy, dx, dy] of [[0, 16, 16, 48], [40, 16, 32, 48]]) {
      copy(sx + 4, sy, 4, 4, dx + 4, dy);               // top
      copy(sx + 8, sy, 4, 4, dx + 8, dy);               // bottom
      copy(sx + 8, sy + 4, 4, 12, dx, dy + 4);          // outer side swaps with inner side
      copy(sx + 4, sy + 4, 4, 12, dx + 4, dy + 4);      // front
      copy(sx, sy + 4, 4, 12, dx + 8, dy + 4);
      copy(sx + 12, sy + 4, 4, 12, dx + 12, dy + 4);    // back
    }
  }
  function hsl(r, g, b) {
    r /= 255; g /= 255; b /= 255;
    const max = Math.max(r, g, b), min = Math.min(r, g, b), l = (max + min) / 2, d = max - min;
    if (!d) return [0, 0, l];
    const hue = max === r ? ((g - b) / d + 6) % 6 : max === g ? (b - r) / d + 2 : (r - g) / d + 4;
    return [hue * 60, d / (1 - Math.abs(2 * l - 1)), l];
  }
  // The skin's signature colour: the most common vivid hue on its base layer (the outer layer is
  // often a small accent, like the Frost Knight's gold crown).
  function accentOf(px) {
    const bins = new Float64Array(36), sat = new Float64Array(36);
    const base = (x, y) => (y < 16 ? true : y < 32 ? x < 56 : y >= 48 ? x >= 16 && x < 48 : false);
    for (let y = 0; y < 64; y++) for (let x = 0; x < 64; x++) {
      const i = (y * 64 + x) * 4;
      if (!base(x, y) || px[i + 3] < 128) continue;
      const [hue, s, l] = hsl(px[i], px[i + 1], px[i + 2]);
      const w = s * (1 - Math.abs(2 * l - 1));   // chroma: greys, black and white count for nothing
      if (w < 0.08) continue;
      const b = Math.floor(hue / 10) % 36;
      bins[b] += w; sat[b] += s * w;
    }
    let best = -1, bestV = 0;
    for (let b = 0; b < 36; b++) {
      const v = bins[(b + 35) % 36] * 0.5 + bins[b] + bins[(b + 1) % 36] * 0.5;
      if (v > bestV) { bestV = v; best = b; }
    }
    if (best < 0 || bestV < 3) return { h: 145, s: 55 };   // a colourless skin keeps Orbit's green
    let sx = 0, sy = 0, sw = 0, ss = 0;
    for (const b of [(best + 35) % 36, best, (best + 1) % 36]) {
      const a = (b * 10 + 5) * Math.PI / 180;
      sx += Math.cos(a) * bins[b]; sy += Math.sin(a) * bins[b]; sw += bins[b]; ss += sat[b];
    }
    return { h: Math.round((Math.atan2(sy, sx) * 180 / Math.PI + 360) % 360), s: Math.round(Math.min(85, Math.max(45, ss / sw * 100))) };
  }
  // White or near-black text, whichever reads better on the accent-coloured button.
  function inkFor({ h: hue, s }) {
    const c = (1 - Math.abs(2 * 0.48 - 1)) * s / 100, x = c * (1 - Math.abs((hue / 60) % 2 - 1)), m = 0.48 - c / 2;
    const [r, g, b] = hue < 60 ? [c, x, 0] : hue < 120 ? [x, c, 0] : hue < 180 ? [0, c, x] : hue < 240 ? [0, x, c] : hue < 300 ? [x, 0, c] : [c, 0, x];
    const lin = v => { v += m; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; };
    return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b) > 0.3 ? '#07121c' : '#ffffff';
  }

  async function decode(src) {
    const img = await loadImg(src);
    const w = img.naturalWidth, ht = img.naturalHeight;
    if (w !== 64 || (ht !== 64 && ht !== 32)) throw new Error(`This image is ${w} × ${ht}. Minecraft skins are 64 × 64 pixels.`);
    const c = document.createElement('canvas');
    c.width = c.height = 64;
    const g = c.getContext('2d', { willReadFrequently: true });
    g.imageSmoothingEnabled = false;
    g.drawImage(img, 0, 0);
    if (ht === 32) legacyLimbs(g, img);
    const px = g.getImageData(0, 0, 64, 64).data;
    const alpha = (x, y) => px[(y * 64 + x) * 4 + 3];
    return {
      canvas: c, url: c.toDataURL('image/png'), legacy: ht === 32, accent: accentOf(px),
      slimGuess: ht === 64 && alpha(54, 20) === 0 && alpha(55, 31) === 0,   // slim arms leave these columns empty
    };
  }
  // A flat front or back view of the whole player, 8 screen pixels per skin pixel.
  function flat(c, back, slim) {
    const Z = 8, aw = slim ? 3 : 4;
    const out = document.createElement('canvas');
    out.width = 16 * Z; out.height = 32 * Z;
    const g = out.getContext('2d');
    g.imageSmoothingEnabled = false;
    // [u, v, w, h, d, overlay u, overlay v] per part; seen from behind, left and right swap sides.
    const rArm = [40, 16, aw, 12, 4, 40, 32], lArm = [32, 48, aw, 12, 4, 48, 48];
    const rLeg = [0, 16, 4, 12, 4, 0, 32], lLeg = [16, 48, 4, 12, 4, 0, 48];
    const parts = [
      [0, 0, 8, 8, 8, 32, 0, 4, 0], [16, 16, 8, 12, 4, 16, 32, 4, 8],
      [...(back ? lArm : rArm), 4 - aw, 8], [...(back ? rArm : lArm), 12, 8],
      [...(back ? lLeg : rLeg), 4, 20], [...(back ? rLeg : lLeg), 8, 20],
    ];
    for (const layer of [0, 1]) {
      for (const [u, v, w, h, d, lu, lv, x, y] of parts) {
        const bu = layer ? lu : u, bv = layer ? lv : v;
        g.drawImage(c, back ? bu + 2 * d + w : bu + d, bv + d, w, h, x * Z, y * Z, w * Z, h * Z);
      }
    }
    return out.toDataURL('image/png');
  }
  async function info(e) {
    const key = e.data.length + ':' + e.data.slice(-32);
    let i = K.info.get(e.id);
    if (!i || i.key !== key) { i = { key, ...(await decode(e.data)) }; K.info.set(e.id, i); }
    return i;
  }
  function views(e) {
    const i = K.info.get(e.id), k = e.slim ? 'slim' : 'classic';
    return i[k] || (i[k] = { front: flat(i.canvas, false, e.slim), back: flat(i.canvas, true, e.slim) });
  }
  async function capeArt(c) {
    if (c.art !== undefined || !c.data) return;
    try {
      const img = await loadImg(c.data);
      const k = img.naturalWidth / 64;   // HD capes are larger multiples of 64x32
      const out = document.createElement('canvas');
      out.width = 60; out.height = 96;
      const g = out.getContext('2d');
      g.imageSmoothingEnabled = false;
      g.drawImage(img, 1 * k, 1 * k, 10 * k, 16 * k, 0, 0, 60, 96);
      c.art = out.toDataURL('image/png');
    } catch { c.art = null; }
  }

  // ---------------------------------------------------------------- data
  async function loadList() {
    const list = (await guard(() => api.skinList())) || [];
    const ok = [];
    for (const e of list) { try { await info(e); ok.push(e); } catch { /* unreadable file: leave it out */ } }
    K.list = ok;
    if (!byId(K.sel)) K.sel = byId(DEFAULT) ? DEFAULT : (ok[0] || {}).id || null;
  }
  // Wearing it first, then Orbit's own, then everything added (newest first).
  function ordered() {
    const cur = byId(K.currentId);
    const rest = K.list.filter(e => e !== cur);
    return [cur, ...rest.filter(e => e.builtin), ...rest.filter(e => !e.builtin).sort((a, b) => b.added - a.added)].filter(Boolean);
  }
  async function loadAccount() {
    if (!S.account) {
      Object.assign(K, { acct: null, acctState: 'none', currentId: null, capes: [], cape: undefined });
      renderAll();
      return;
    }
    K.acctState = 'loading';
    renderWear();
    try {
      const r = await api.skinAccount();
      if (!r) { K.acctState = 'none'; renderAll(); return; }
      K.acct = r.profile;
      K.currentId = r.currentId;
      K.capes = r.capes || [];
      K.cape = undefined;
      await Promise.all(K.capes.map(capeArt));
      if (r.account) { S.account = r.account; renderAccount(); }
      K.acctState = 'ready';
      await loadOrbitCapes();   // rare cape codes are tied to this account
      await loadList();   // the worn skin may just have been backed up into the wardrobe
    } catch (e) {
      K.acctState = 'error';
      K.acctError = msg(e);
    }
    renderAll();
  }
  async function loadOrbitCapes(r) {
    r = r || (await guard(() => api.capeList()));
    if (!r) return;
    K.ocapes = r.capes;
    K.ocapeWorn = r.worn || '';
    if (r.pet) K.pet = r.pet;
    await Promise.all(K.ocapes.map(capeArt));
  }
  function changes() {
    const e = byId(K.sel);
    if (!e || !K.acct) return [];
    const out = [];
    if (e.id !== K.currentId || !!e.slim !== !!K.acct.slim || wantOcape() !== K.ocapeWorn || wantPet() !== wornPet() || (wantPet() && wantSeat() !== wornSeat())) out.push('skin');   // the bunny lives in the skin too   // the Orbit cape lives in the skin
    if (K.cape !== undefined && K.cape !== activeCape()) out.push('cape');
    return out;
  }

  // ---------------------------------------------------------------- rendering
  function renderAll() { renderGrid(); renderHero(); renderCapes(); renderOrbitCapes(); }

  function renderHero() {
    const e = byId(K.sel);
    if (!e) return;
    const i = K.info.get(e.id);
    const page = $('page-skins');
    page.style.setProperty('--sk-h', i.accent.h);
    page.style.setProperty('--sk-s', Math.min(i.accent.s, 38) + '%');
    page.style.setProperty('--sk-ink', inkFor(i.accent));
    if (document.activeElement !== $('skName')) $('skName').value = e.name;
    $('skName').disabled = e.builtin;
    $('skTag').textContent = e.id === K.currentId ? 'On your account' : SOURCE[e.source] || 'Skin';
    document.querySelectorAll('#skModel button').forEach(b => {
      b.classList.toggle('on', (b.dataset.v === 'slim') === !!e.slim);
      b.disabled = e.builtin;
      b.title = e.builtin ? `${e.name} is drawn for ${e.slim ? 'slim' : 'classic'} arms` : '';
    });
    document.querySelectorAll('#skPose button').forEach(b => b.classList.toggle('on', b.dataset.p === K.pose));
    $('skDelete').classList.toggle('hidden', e.builtin);
    $('skNametag').textContent = S.account ? S.account.name : (S.settings.offlineName || 'Player');
    renderModel();
    renderWear();
  }

  function renderStage() {
    $('skStage').className = `sk-stage pose-${K.pose}` + (K.layer ? '' : ' no-layer');
  }
  function renderModel() {
    const e = byId(K.sel), stage = $('skStage');
    if (!e || !stage.clientHeight) return;   // hidden page: drawn when it opens
    const i = K.info.get(e.id);
    const capeId = K.cape !== undefined ? K.cape : activeCape(), oc = wantOcape();
    const cape = (oc && (K.ocapes.find(c => c.id === oc) || {}).data) || (capeId ? (K.capes.find(c => c.id === capeId) || {}).data : null);
    const ocInfo = oc ? K.ocapes.find(c => c.id === oc) || {} : {}, frames = ocInfo.frameUrls || null;
    const pv = wantPet(), pvar = pv && K.pet ? K.pet.variants.find(v => v.id === pv) || {} : {};
    let bunny = pvar.data || null;
    if (pvar.fromSkin) {   // dressed in the selected skin; built once per skin
      i.bunny = i.bunny || (i.canvas ? OrbitScene.bunnyFromSkin(i.canvas) : null);
      bunny = i.bunny;
    }
    const key = [e.id, i.key, e.slim, oc || capeId, pv, wantSeat(), stage.clientHeight].join('|');
    if (key === K.shown) return;
    K.shown = key;
    K.model = OrbitScene.player(stage, i.url, e.slim, { cape, capeFrames: frames, capeGlow: ocInfo.glowUrl || null, capeGlowFrames: ocInfo.glowFrameUrls || null, bunny, duck: !!pvar.duck, seat: wantSeat(), turntable: true, yaw: K.model ? K.model.yaw() : -24 });
  }

  function renderWear() {
    const e = byId(K.sel);
    let label = 'WEAR IT', sub = '', mode = '';
    if (K.busy) { label = 'SUITING UP'; sub = 'Uploading to Minecraft'; mode = 'busy'; }
    else if (!S.account) { label = 'SIGN IN TO WEAR'; sub = 'Skins live on your Microsoft account'; }
    else if (K.acctState === 'loading') { label = 'CHECKING'; sub = 'Reading your Minecraft profile'; mode = 'busy'; }
    else if (K.acctState === 'error') { label = 'TRY AGAIN'; sub = K.acctError; }
    else if (e) {
      const ch = changes();
      if (!ch.length) { label = 'WEARING'; sub = `This is ${S.account.name} right now`; mode = 'worn'; }
      else {
        const cape = K.cape ? `${(K.capes.find(c => c.id === K.cape) || {}).alias} cape` : 'no cape';
        const oc = wantOcape(), ocName = (K.ocapes.find(c => c.id === oc) || {}).name;
        sub = [
          ch.includes('skin') && (e.id !== K.currentId || !!e.slim !== !!K.acct.slim) ? `${e.name} · ${e.slim ? 'Slim' : 'Classic'}` : '',
          oc !== K.ocapeWorn ? (oc ? `${ocName} Orbit cape` : 'no Orbit cape') : '',
          K.pet && (wantPet() !== wornPet() || (wantPet() && wantSeat() !== wornSeat())) ? (wantPet() ? `${(K.pet.variants.find(v => v.id === wantPet()) || {}).name} pet on your ${wantSeat()}` : 'no pet') : '',
          ch.includes('cape') ? cape : '',
        ].filter(Boolean).join(' + ') + ` → ${S.account.name}`;
      }
    }
    $('skWear').className = 'sk-wear' + (mode ? ' ' + mode : '');
    $('skWearText').textContent = label;
    $('skWearSub').textContent = sub;
  }

  function card(e) {
    const i = K.info.get(e.id), v = views(e), worn = e.id === K.currentId;
    const el = h('button', { class: 'sk-card' + (e.id === K.sel ? ' sel' : '') + (worn ? ' worn' : ''), 'data-id': e.id, onclick: () => select(e.id) },
      h('div', { class: 'sk-card-stage' },
        h('div', { class: 'sk-flip' }, h('img', { src: v.front, alt: '', draggable: 'false' }), h('img', { class: 'sk-back', src: v.back, alt: '', draggable: 'false' }))),
      h('div', { class: 'sk-card-meta' }, h('b', {}, e.name), h('span', {}, worn ? 'On your account' : SOURCE[e.source] || 'Skin')),
      worn ? h('span', { class: 'sk-badge' }, 'Wearing') : e.builtin ? h('span', { class: 'sk-badge orbit' }, 'Orbit') : null);
    el.style.setProperty('--h', i.accent.h);
    el.style.setProperty('--s', Math.min(i.accent.s, 38) + '%');
    return el;
  }
  function renderGrid() {
    const plus = h('div', { class: 'sk-add-icon' });
    plus.innerHTML = '<svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"/></svg>';
    const add = h('button', { class: 'sk-card sk-add', onclick: () => $('skFile').click() },
      plus, h('b', {}, 'Add a skin'), h('span', {}, 'Drop a PNG anywhere in Orbit, or click to pick one'));
    $('skGrid').replaceChildren(add, ...ordered().map(card));
  }
  function renderCapes() {
    $('skCapesBand').classList.toggle('hidden', !K.capes.length);
    if (!K.capes.length) return;
    const want = K.cape !== undefined ? K.cape : activeCape(), on = activeCape();
    const tile = (id, name, art) => {
      const pic = h('div', { class: 'sk-cape-art' }, art ? h('img', { src: art, alt: '', draggable: 'false' }) : h('span', { class: 'sk-nocape' }));
      return h('button', { class: 'sk-cape' + (want === id ? ' sel' : ''), onclick: () => { K.cape = id; renderCapes(); renderModel(); renderWear(); } },
        pic, h('b', {}, name), h('span', {}, on === id ? 'Wearing' : want === id ? 'Trying on' : ''));
    };
    $('skCapes').replaceChildren(tile('', 'No cape', null), ...K.capes.map(c => tile(c.id, c.alias, c.art)));
  }

  function renderOrbitCapes() {
    const want = wantOcape();
    const tile = c => {
      const id = c ? c.id : '', locked = !!c && !c.unlocked;
      return h('button', {
        class: 'sk-cape' + (want === id ? ' sel' : '') + (c && c.rare ? ' rare' : '') + (locked ? ' locked' : ''),
        onclick: () => {
          if (locked) { $('skCode').focus(); toast(`${c.name} is a rare cape. Paste the code the Orbit owner gave you.`); return; }
          K.ocape = id;
          renderOrbitCapes(); renderModel(); renderWear();
        },
      },
      h('div', { class: 'sk-cape-art' }, c && c.art ? h('img', { src: c.art, alt: '', draggable: 'false' }) : h('span', { class: 'sk-nocape' })),
      h('b', {}, c ? c.name : 'No Orbit cape'),
      h('span', {}, id === K.ocapeWorn ? 'Wearing' : want === id ? 'Trying on' : locked ? 'Locked' : ''),
      c && c.rare ? h('span', { class: 'sk-rare' }, 'RARE') : null);
    };
    $('skOrbitCapes').replaceChildren(tile(null), ...K.ocapes.map(tile));
    renderPets();
  }
  // The bunny: pick a look (or none). Saved right away and stamped into the skin at the next Wear it.
  function renderPets() {
    const P = K.pet;
    if (!P) { $('skPets').replaceChildren(); $('skEmotes').replaceChildren(); return; }
    const want = wantPet();
    const tile = v => {
      const id = v ? v.id : '', locked = !!v && !P.unlocked;
      return h('button', {
        class: 'sk-cape rare' + (want === id ? ' sel' : '') + (locked ? ' locked' : ''),
        onclick: async () => {
          if (locked) { $('skCode').focus(); toast('The bunny is private. Paste the code the Orbit owner gave you.'); return; }
          K.petWant = id;
          const r = await guard(() => api.petSet(!!id, id || undefined));
          if (r && r.pet) K.pet = r.pet;
          renderPets(); renderModel(); renderWear();
        },
      },
      h('div', { class: 'sk-cape-art sk-pet-art' }, v ? h('img', { src: v.data, alt: '', draggable: 'false' }) : h('span', { class: 'sk-nocape' })),
      h('b', {}, v ? v.name : 'No bunny'),
      h('span', {}, id === wornPet() ? 'Wearing' : want === id ? 'Trying on' : locked ? 'Locked' : ''));
    };
    $('skPets').replaceChildren(tile(null), ...P.variants.map(tile));
    const EMOTES = [['hi', 'Say hi'], ['dance', 'Dance'], ['bunnyflip', 'Bunny flip'], ['bunnyspin', 'Bunny spin'], ['backflip', 'Backflip'], ['spin', 'Spin']];
    const seat = s => h('button', { class: 'btn small' + (wantSeat() === s ? ' primary' : ''), disabled: !want, onclick: async () => {
      const r = await guard(() => api.petSet(!!want, want || undefined, s));
      if (r && r.pet) K.pet = r.pet;
      renderPets(); renderModel(); renderWear();
    } }, s === 'head' ? 'Sits on head' : 'Sits on shoulder');
    $('skEmotes').replaceChildren(seat('shoulder'), seat('head'), ...EMOTES.map(([id, label]) => h('button', { class: 'btn small', disabled: !want && !/^(backflip|spin)$/.test(id),
      onclick: () => K.model && K.model.emote(id) }, label)));
  }
  async function redeem() {
    const code = $('skCode').value.trim();
    if (!code) { $('skCode').focus(); return; }
    const r = await guard(() => api.capeRedeem(code));
    if (!r) return;
    $('skCode').value = '';
    await loadOrbitCapes(r);
    if (r.id !== 'bunny') K.ocape = r.id;
    renderOrbitCapes(); renderModel(); renderWear();
    if (r.ids && r.ids.length > 1) { toast(`Unlocked ${r.ids.length} capes. Pick one and hit Wear it.`, 'good'); return; }
    if (r.id === 'bunny') { K.petWant = (K.pet && K.pet.variant) || 'storm'; await guard(() => api.petSet(true, K.petWant)); renderPets(); renderModel(); renderWear(); toast('Unlocked the shoulder bunny. Hit Wear it to put it on.', 'good'); return; }
    toast(`Unlocked ${(K.ocapes.find(c => c.id === r.id) || {}).name}. Hit Wear it to put it on.`, 'good');
  }

  // ---------------------------------------------------------------- owner tools (hidden unless this PC has the key)
  function renderGrants(list) {
    const name = id => (id === 'bunny' ? 'Shoulder bunny' : (K.ocapes.find(c => c.id === id) || {}).name || id);
    $('skOwnerList').replaceChildren(...(list.length ? list.map(g => h('div', { class: 'sk-grant' },
      h('div', {}, h('b', {}, g.name), h('span', {}, name(g.cape))),
      h('code', { title: g.code }, g.code),
      h('button', { class: 'btn small', onclick: () => copy(g.code) }, 'Copy'))) : [h('p', { class: 'note' }, 'No codes yet. Make one above.')]));
  }
  const copy = text => navigator.clipboard.writeText(text).then(() => toast('Code copied.', 'good'), () => toast('Copy failed: select the code and press Ctrl+C.', 'error'));
  async function loadOwner() {
    const r = await api.ownerStatus().catch(() => null);
    $('skOwner').classList.toggle('hidden', !r || !r.owner);
    if (!r || !r.owner) return;
    // every rare cape (and the bunny) as a tickable chip: gift as many as you like at once
    const picks = [{ id: 'bunny', name: 'Shoulder bunny' }, ...K.ocapes.filter(c => c.rare)];
    $('skOwnerCape').replaceChildren(...picks.map(c => h('label', { class: 'sk-pick' }, h('input', { type: 'checkbox', value: c.id }), h('span', {}, c.name))));
    // names you gifted to before, one click away
    const recent = [...new Set(r.grants.slice().reverse().map(g => g.name))].slice(0, 8);
    $('skOwnerNames').replaceChildren(...recent.map(n => h('option', { value: n })));
    $('skOwnerRecent').replaceChildren(...(recent.length ? [h('span', {}, 'Recent:'), ...recent.map(n => h('button', { class: 'btn small', type: 'button', onclick: () => { $('skOwnerName').value = n; } }, n))] : []));
    renderGrants(r.grants);
  }

  function select(id) {
    K.sel = id;
    document.querySelectorAll('#skGrid .sk-card[data-id]').forEach(c => c.classList.toggle('sel', c.dataset.id === id));
    renderHero();
  }
  function flashCard(id) {
    const c = document.querySelector(`#skGrid .sk-card[data-id="${CSS.escape(id)}"]`);
    if (!c) return;
    c.classList.remove('new');
    void c.offsetWidth;
    c.classList.add('new');
    c.scrollIntoView({ block: 'nearest', behavior: reduced() ? 'auto' : 'smooth' });
  }

  // Square Minecraft-style particles fly out of the model and the whole scene flares.
  function celebrate() {
    if (K.model) K.model.spin();
    if (reduced()) return;
    const box = $('skBurst');
    box.replaceChildren(...Array.from({ length: 36 }, () => {
      const i = document.createElement('i');
      const a = Math.random() * Math.PI * 2, d = 110 + Math.random() * 170;
      i.style.setProperty('--x', (Math.cos(a) * d).toFixed(0) + 'px');
      i.style.setProperty('--y', (Math.sin(a) * d - 50).toFixed(0) + 'px');
      i.style.setProperty('--r', (Math.random() * 720 - 360).toFixed(0) + 'deg');
      i.style.setProperty('--z', (4 + Math.random() * 9).toFixed(1) + 'px');
      i.style.animationDelay = (Math.random() * 140).toFixed(0) + 'ms';
      return i;
    }));
    const page = $('page-skins');
    page.classList.remove('flash');
    void page.offsetWidth;
    page.classList.add('flash');
    setTimeout(() => box.replaceChildren(), 1700);
  }
  function motes() {
    const box = $('skAura');
    if (box.childElementCount) return;
    box.append(...Array.from({ length: 18 }, () => {
      const i = document.createElement('i');
      i.style.left = (6 + Math.random() * 88).toFixed(1) + '%';
      i.style.setProperty('--d', (5 + Math.random() * 6).toFixed(1) + 's');
      i.style.setProperty('--z', (3 + Math.random() * 5).toFixed(1) + 'px');
      i.style.animationDelay = '-' + (Math.random() * 11).toFixed(1) + 's';
      return i;
    }));
  }

  // ---------------------------------------------------------------- actions
  async function wear() {
    if (K.busy) return;
    if (!S.account) { await login(); if (S.account) await loadAccount(); return; }
    if (K.acctState === 'error' || !K.acct) { await loadAccount(); return; }
    const e = byId(K.sel), ch = changes();
    if (!e || !ch.length) return;
    K.busy = true;
    renderWear();
    const syncCapes = list => {
      if (!list) return;
      const on = new Set(list.filter(c => c.active).map(c => c.id));
      K.capes = K.capes.map(c => ({ ...c, active: on.has(c.id) }));
    };
    try {
      if (ch.includes('skin')) {
        const r = await api.skinApply(e.id, wantOcape() || null);
        S.account = r.account;
        K.acct = r.profile;
        K.currentId = e.id;
        K.ocapeWorn = r.orbitCape || '';
        K.ocape = undefined;
        if (K.pet) K.pet.worn = r.orbitPet || '';
        K.petWant = undefined;
        syncCapes(r.profile.capes);
      }
      if (ch.includes('cape')) {
        const r = await api.skinCape(K.cape || null);
        S.account = r.account;
        syncCapes(r.capes);
      }
      K.cape = undefined;
      renderAccount();
      celebrate();
      toast(`Suited up${ch.includes('skin') ? ` as ${e.name}` : ''}. Servers show it the next time you join` +
        (S.running ? '; restart Minecraft to see it yourself.' : '.'), 'good');
    } catch (err) {
      toast(msg(err), 'error');
    }
    K.busy = false;
    await loadList();
    renderAll();
  }

  const readFile = f => new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(String(r.result).replace(/^data:[^,]*,/, 'data:image/png;base64,'));
    r.onerror = () => reject(new Error(`Could not read ${f.name}.`));
    r.readAsDataURL(f);
  });
  async function addFiles(files) {
    const tab = document.querySelector('.tab[data-tab="skins"]');
    if (!tab.classList.contains('active')) tab.click();
    await (K.ready || open());
    const pngs = files.filter(f => /\.png$/i.test(f.name) || f.type === 'image/png');
    if (!pngs.length) { toast('Skins are PNG images (64 × 64 pixels).', 'error'); return; }
    let last = null, added = 0;
    for (const f of pngs.slice(0, 20)) {
      await guard(async () => {
        if (f.size > 256 * 1024) throw new Error(`${f.name} is far too big to be a Minecraft skin.`);
        const data = await readFile(f);
        let d;
        try { d = await decode(data); } catch (e) { throw new Error(`${f.name}: ${msg(e)}`); }
        const r = await api.skinAdd({ name: f.name.replace(/\.png$/i, ''), data, slim: d.slimGuess });
        if (r.duplicate) toast(`${r.entry.name} is already in your wardrobe.`);
        else added++;
        last = r.entry.id;
      });
    }
    if (!last) return;
    await loadList();
    renderGrid();
    select(last);
    flashCard(last);
    if (added) toast(added === 1 ? 'Added to your wardrobe. Hit Wear it to put it on.' : `Added ${added} skins to your wardrobe.`, 'good');
  }

  async function copyFromPlayer() {
    const name = $('skPlayer').value.trim();
    if (!name) { $('skPlayer').focus(); return; }
    const btn = $('skStealBtn');
    btn.disabled = true;
    btn.textContent = 'Copying...';
    const r = await guard(() => api.skinFromName(name));
    btn.disabled = false;
    btn.textContent = 'Copy skin';
    if (!r) return;
    $('skPlayer').value = '';
    await loadList();
    renderGrid();
    select(r.entry.id);
    flashCard(r.entry.id);
    toast(r.duplicate ? `${r.entry.name}'s skin is already in your wardrobe.` : `Copied ${r.entry.name}'s skin into your wardrobe.`, 'good');
  }

  // ---------------------------------------------------------------- wiring
  $('skWear').addEventListener('click', () => wear());
  $('skBrowse').addEventListener('click', () => $('skFile').click());
  $('skFile').addEventListener('change', e => { const f = [...e.target.files]; e.target.value = ''; addFiles(f); });
  $('skSteal').addEventListener('submit', e => { e.preventDefault(); copyFromPlayer(); });
  $('skRedeem').addEventListener('submit', e => { e.preventDefault(); redeem(); });
  $('skOwnerGrant').addEventListener('submit', e => { e.preventDefault(); guard(async () => {
    const who = $('skOwnerName').value.trim();
    if (!who) { $('skOwnerName').focus(); return; }
    $('skOwnerGo').disabled = true;
    try {
      const ids = [...document.querySelectorAll('#skOwnerCape input:checked')].map(x => x.value);
      if (!ids.length) { toast('Tick the capes to gift first.', 'error'); return; }
      const r = await api.ownerGrant(who, ids);
      $('skOwnerName').value = '';
      document.querySelectorAll('#skOwnerCape input:checked').forEach(x => { x.checked = false; });
      renderGrants(r.grants);
      await loadOwner();
      navigator.clipboard.writeText(r.code).then(() => toast(`${ids.length} cape${ids.length > 1 ? 's' : ''} for ${r.name}: the code${ids.length > 1 ? 's are' : ' is'} copied. They paste it all at once.`, 'good'));
    } finally { $('skOwnerGo').disabled = false; }
  }); });
  $('skOwnerAll').addEventListener('click', () => {
    const boxes = [...document.querySelectorAll('#skOwnerCape input')], all = boxes.every(b => b.checked);
    boxes.forEach(b => { b.checked = !all; });
  });
  $('skOwnerMine').addEventListener('click', () => guard(async () => {
    const r = await api.ownerUnlockMine();
    await loadOrbitCapes(r);
    renderGrants(r.grants);
    renderOrbitCapes();
    toast('Every rare cape is unlocked on your account.', 'good');
  }));
  $('skName').addEventListener('keydown', e => { if (e.key === 'Enter') e.target.blur(); if (e.key === 'Escape') { e.target.value = byId(K.sel)?.name || ''; e.target.blur(); } });
  $('skName').addEventListener('change', () => guard(async () => {
    const e = byId(K.sel);
    if (!e || e.builtin) return;
    const u = await api.skinUpdate(e.id, { name: $('skName').value });
    e.name = u.name;
    renderGrid();
    renderWear();
  }));
  document.querySelectorAll('#skModel button').forEach(b => b.addEventListener('click', () => guard(async () => {
    const e = byId(K.sel), slim = b.dataset.v === 'slim';
    if (!e || e.builtin || !!e.slim === slim) return;
    e.slim = (await api.skinUpdate(e.id, { slim })).slim;
    renderHero();
    renderGrid();
  })));
  document.querySelectorAll('#skPose button').forEach(b => b.addEventListener('click', () => {
    K.pose = b.dataset.p;
    renderStage();
    renderHero();
  }));
  $('skLayer').addEventListener('change', e => { K.layer = e.target.checked; renderStage(); });
  $('skDelete').addEventListener('click', () => guard(async () => {
    const e = byId(K.sel);
    if (!e || e.builtin) return;
    const worn = e.id === K.currentId;
    const ok = await modal(`Remove ${e.name}?`, `It goes to the Recycle Bin.${worn ? ' Your account keeps wearing it.' : ''}`, [
      { label: 'Cancel', value: false }, { label: 'Remove', value: true, kind: 'danger' }]);
    if (!ok) return;
    await api.skinRemove(e.id);
    K.info.delete(e.id);
    await loadList();
    renderAll();
  }));

  // Drop skins anywhere in the window: a frosted overlay shows while a file is dragged over Orbit.
  let depth = 0;
  const hasFiles = e => !!e.dataTransfer && [...e.dataTransfer.types].includes('Files');
  window.addEventListener('dragenter', e => { if (!hasFiles(e)) return; e.preventDefault(); if (++depth === 1) $('skDrop').classList.add('on'); });
  window.addEventListener('dragover', e => { if (!hasFiles(e)) return; e.preventDefault(); e.dataTransfer.dropEffect = 'copy'; });
  window.addEventListener('dragleave', e => { if (!hasFiles(e)) return; if (--depth <= 0) { depth = 0; $('skDrop').classList.remove('on'); } });
  window.addEventListener('drop', e => {
    e.preventDefault();
    depth = 0;
    $('skDrop').classList.remove('on');
    if (hasFiles(e)) addFiles([...e.dataTransfer.files]);
  });

  let resizeT;
  window.addEventListener('resize', () => { clearTimeout(resizeT); resizeT = setTimeout(() => { if (document.body.dataset.tab === 'skins') renderModel(); }, 150); });

  function open() {
    if (K.ready) {
      // Signed in or out on the Play page since last time?
      if (!!S.account !== (K.acctState !== 'none')) loadAccount();
      K.shown = '';
      renderAll();
      return K.ready;
    }
    motes();
    renderStage();
    K.ready = (async () => {
      await loadList();
      await loadOrbitCapes();
      await loadOwner();
      renderAll();
      loadAccount();
    })();
    return K.ready;
  }
  document.addEventListener('orbit:tab', e => { if (e.detail === 'skins') open(); });
})();
