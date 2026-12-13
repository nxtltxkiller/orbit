'use strict';
// Orbit's HUD editor: a pixel-exact preview of the game screen (Minecraft's own font and
// textures from the client jar) where modules are dragged, scaled and styled. The geometry here
// mirrors agent/src/orbit/agent/Hud.java, which draws the same layout in game; every change is
// saved to config/orbit/hud.properties and a running game picks it up within half a second.
(() => {
  const NAMES = {
    keystrokes: ['Keystrokes', 'WASD, mouse buttons and space, with a press fade.'],
    cps: ['CPS', 'Clicks per second, left and right, counted from real mouse presses.'],
    fps: ['FPS', 'Frames per second.'],
    ping: ['Ping', 'Your latency to the server.'],
    coords: ['Coordinates', 'X, Y, Z and the way you are facing.'],
    armor: ['Armor Status', 'Armour and held item with durability left.'],
    totems: ['Totem Counter', 'Totems of Undying in your inventory.'],
    day: ['Day Counter', 'Days in this world.'],
    speed: ['Speed', 'Horizontal speed in blocks per second.'],
    clock: ['Clock', 'Real-world time.'],
    effects: ['Potion Effects', 'Active effects in their potion colour, with time left (red under 10 s).'],
  };
  // The editor's sample effects (the game shows your real ones, the one running out first on top).
  const EFFECTS = [['Strength II', '0:08', 'ffc700', true], ['Speed II', '1:30', '33ebff'], ['Fire Resistance', '4:52', 'ff9900']];
  const ORDER = Object.keys(NAMES);
  const TEXT_IDS = ['cps', 'fps', 'ping', 'coords', 'day', 'speed', 'clock'];

  const E = { layout: null, screen: null, tex: {}, img: {}, sel: 'keystrokes', drag: null, guides: [], k: 2, ready: false, saveT: 0 };

  // ------------------------------------------------------------------ Minecraft bitmap font
  const font = { widths: new Array(256).fill(6), atlas: null, tinted: new Map() };
  function loadFont(img) {
    const c = document.createElement('canvas'); c.width = img.width; c.height = img.height;
    const g = c.getContext('2d'); g.drawImage(img, 0, 0);
    const cell = img.width / 16, px = g.getImageData(0, 0, img.width, img.height).data;
    for (let ch = 0; ch < 256; ch++) {
      const cx = (ch % 16) * cell, cy = Math.floor(ch / 16) * cell;
      let w = 0;
      for (let x = cell - 1; x >= 0 && !w; x--) for (let y = 0; y < cell; y++) if (px[((cy + y) * img.width + cx + x) * 4 + 3] > 0) { w = x + 1; break; }
      font.widths[ch] = ch === 32 ? 4 : w ? Math.round(w * 8 / cell) + 1 : 6;
    }
    font.atlas = c; font.cell = cell;
  }
  const tw = s => [...s].reduce((a, ch) => a + (font.widths[ch.charCodeAt(0)] ?? 6), 0) - (s ? 1 : 0);
  function tinted(rgb) {
    if (!font.atlas) return null;
    if (!font.tinted.has(rgb)) {
      const c = document.createElement('canvas'); c.width = font.atlas.width; c.height = font.atlas.height;
      const g = c.getContext('2d'); g.drawImage(font.atlas, 0, 0);
      g.globalCompositeOperation = 'source-in'; g.fillStyle = '#' + rgb; g.fillRect(0, 0, c.width, c.height);
      font.tinted.set(rgb, c);
    }
    return font.tinted.get(rgb);
  }
  function text(g, s, x, y, rgb, shadow) {
    const draw = (col, ox, oy) => {
      const atlas = tinted(col);
      let cx = x + ox;
      for (const chr of s) {
        const code = chr.charCodeAt(0) & 255;
        if (atlas && code !== 32) g.drawImage(atlas, (code % 16) * font.cell, Math.floor(code / 16) * font.cell, font.cell, font.cell, cx, y + oy, 8, 8);
        cx += font.widths[code] ?? 6;
      }
      if (!atlas) { g.fillStyle = '#' + col; g.font = '8px monospace'; g.textBaseline = 'top'; g.fillText(s, x + ox, y + oy); }
    };
    if (shadow) draw(shade(rgb), 1, 1);
    draw(rgb, 0, 0);
  }
  const shade = rgb => [0, 2, 4].map(i => Math.floor(parseInt(rgb.slice(i, i + 2), 16) / 4).toString(16).padStart(2, '0')).join('');
  const css = argb => { const a = parseInt(argb.slice(0, 2), 16) / 255; const [r, g, b] = [2, 4, 6].map(i => parseInt(argb.slice(i, i + 2), 16)); return `rgba(${r},${g},${b},${a})`; };
  const hex6 = v => String(v || 'ffffff').replace('#', '').padStart(6, '0').slice(-6);
  const hex8 = v => String(v ?? '00000000').replace('#', '').padStart(8, '0').slice(-8);

  // ------------------------------------------------------------------ geometry (mirrors Hud.java)
  function lines(id, m) {
    const l = {
      fps: ['240 FPS'], cps: [m.right !== false ? '12 | 4 CPS' : '12 CPS'], ping: ['23 ms'], day: ['Day 12'], speed: ['5.61 m/s'],
      coords: ['X: 128', 'Y: 64', 'Z: -302', ...(m.facing !== false ? ['North (-Z)'] : [])], clock: [m.h24 !== false ? '21:37' : '9:37'],
    }[id] || [];
    return m.brackets ? l.map(s => `[${s}]`) : l;
  }
  function size(id, m) {
    if (id === 'keystrokes') return [70, 46 + (m.mouse !== false ? 24 : 0) + (m.space !== false ? 14 : 0)];
    if (id === 'armor') return [44, (m.hand !== false ? 5 : 4) * 17 - 1];
    if (id === 'totems') return [18 + tw('x3') + 2, 16];
    if (id === 'effects') {
      const nw = Math.max(...EFFECTS.map(e => tw(e[0]))), t = Math.max(...EFFECTS.map(e => tw(e[1])));
      return [Math.max(+m.minWidth || 0, nw + 6 + t + 10), EFFECTS.length * 10 + 5];
    }
    const ls = lines(id, m);
    return [Math.max(+m.minWidth || 0, Math.max(...ls.map(tw)) + 10), ls.length * 10 + 5];
  }
  function pivot(anchor) {
    if (anchor === 'bottomCenterLeft') return { ax: E.screen.W / 2 - 91, ay: E.screen.H, px: 1, py: 1 };
    if (anchor === 'bottomCenterRight') return { ax: E.screen.W / 2 + 91, ay: E.screen.H, px: 0, py: 1 };
    const px = anchor.endsWith('Left') ? 0 : anchor.endsWith('Right') ? 1 : 0.5;
    const py = anchor.startsWith('top') ? 0 : anchor.startsWith('bottom') ? 1 : 0.5;
    return { ax: E.screen.W * px, ay: E.screen.H * py, px, py };
  }
  function box(id) {
    const m = E.layout.modules[id], [w, h] = size(id, m), sc = Math.max(0.25, +m.scale || 1);
    const { ax, ay, px, py } = pivot(m.anchor || 'topLeft');
    return { x: ax + (+m.x || 0) - px * w * sc, y: ay + (+m.y || 0) - py * h * sc, w, h, sc };
  }
  /** Re-anchors a module to the third of the screen its centre sits in, keeping it where it is. */
  function setBox(id, x, y, sc) {
    const m = E.layout.modules[id], [w, h] = size(id, m), { W, H } = E.screen;
    const cx = x + w * sc / 2, cy = y + h * sc / 2;
    const px = cx < W / 3 ? 0 : cx > W * 2 / 3 ? 1 : 0.5, py = cy < H / 3 ? 0 : cy > H * 2 / 3 ? 1 : 0.5;
    m.anchor = (py === 0 ? 'top' : py === 1 ? 'bottom' : 'middle') + (px === 0 ? 'Left' : px === 1 ? 'Right' : 'Center');
    m.x = +(x + px * w * sc - W * px).toFixed(2);
    m.y = +(y + py * h * sc - H * py).toFixed(2);
    m.scale = +sc.toFixed(2);
  }

  // ------------------------------------------------------------------ drawing
  const canvas = () => $('hudCanvas');
  const outlineOf = (id, m) => hex8(m.outline ?? (id === 'armor' || id === 'totems' ? '00000000' : 'ffffffff'));
  // The same pixels as Hud.panel() in the agent: rounded corners, a 1px outline on the box's own
  // edge, and a faint glass line along the top.
  function panel(g, x, y, w, hh, bg, ol) {
    const fillOn = parseInt(bg.slice(0, 2), 16) > 0, lineOn = parseInt(ol.slice(0, 2), 16) > 0;
    if (fillOn) {
      g.fillStyle = css(bg);
      if (lineOn) g.fillRect(x + 1, y + 1, w - 2, hh - 2);
      else { g.fillRect(x + 1, y, w - 2, hh); g.fillRect(x, y + 1, 1, hh - 2); g.fillRect(x + w - 1, y + 1, 1, hh - 2); }
      g.fillStyle = 'rgba(255,255,255,.094)'; g.fillRect(x + 1, y + 1, w - 2, 1);
    }
    if (lineOn) {
      g.fillStyle = css(ol);
      g.fillRect(x + 1, y, w - 2, 1); g.fillRect(x + 1, y + hh - 1, w - 2, 1); g.fillRect(x, y + 1, 1, hh - 2); g.fillRect(x + w - 1, y + 1, 1, hh - 2);
    }
  }
  function drawModule(g, id, m, fadeIn = 1) {
    const [w, h] = size(id, m);
    const color = hex6(m.color), shadow = m.shadow !== false;
    if (id === 'keystrokes') {
      const up = hex8(m.bg ?? '66000000'), down = hex8(m.pressedBg ?? 'ccffffff'), dc = hex6(m.pressedColor ?? '000000'), ol = outlineOf(id, m);
      const keyAt = (x, y, kw, kh, label, pressed) => {
        panel(g, x, y, kw, kh, pressed ? down : up, ol);
        if (label) text(g, label, x + Math.floor((kw - tw(label)) / 2), y + Math.floor((kh - 8) / 2), pressed ? dc : color, shadow && !pressed);
      };
      keyAt(24, 0, 22, 22, 'W', true); keyAt(0, 24, 22, 22, 'A'); keyAt(24, 24, 22, 22, 'S'); keyAt(48, 24, 22, 22, 'D');
      let y = 48;
      if (m.mouse !== false) {
        keyAt(0, y, 34, 22, m.cps !== false ? null : 'LMB', true); keyAt(36, y, 34, 22, m.cps !== false ? null : 'RMB');
        if (m.cps !== false) {
          text(g, 'LMB', Math.floor((34 - tw('LMB')) / 2), y + 3, dc, false);
          text(g, 'RMB', 36 + Math.floor((34 - tw('RMB')) / 2), y + 3, color, shadow);
          g.save(); g.translate(17, y + 13); g.scale(0.75, 0.75); text(g, '12 CPS', -Math.floor(tw('12 CPS') / 2), 0, dc, false); g.restore();
          g.save(); g.translate(53, y + 13); g.scale(0.75, 0.75); text(g, '4 CPS', -Math.floor(tw('4 CPS') / 2), 0, color, shadow); g.restore();
        }
        y += 24;
      }
      if (m.space !== false) { keyAt(0, y, 70, 12, null); g.fillStyle = '#' + color; g.fillRect(24, y + 5, 22, 1); }
      return;
    }
    panel(g, 0, 0, w, h, hex8(m.bg ?? (id === 'armor' || id === 'totems' ? '00000000' : '6f000000')), outlineOf(id, m));
    if (id === 'armor') {
      const items = ['helmet', 'chestplate', 'leggings', 'boots', ...(m.hand !== false ? ['sword'] : [])];
      const dur = [363, 528, 495, 429, 1561], left = m.durability === 'left';
      items.forEach((it, i) => {
        const y = i * 17, ix = left ? w - 16 : 0;
        if (E.img[it]) g.drawImage(E.img[it], ix, y, 16, 16);
        const t = String(dur[i]);
        text(g, t, left ? w - 18 - tw(t) : 18, y + 4, '55ff55', shadow);
      });
      return;
    }
    if (id === 'totems') {
      if (E.img.totem) g.drawImage(E.img.totem, 0, 0, 16, 16);
      text(g, 'x3', 18, 4, color, shadow);
      return;
    }
    if (id === 'effects') {
      EFFECTS.forEach(([name, time, col, low], i) => {
        text(g, name, 5, 4 + i * 10, col, shadow);
        text(g, time, w - 5 - tw(time), 4 + i * 10, low ? 'ff5555' : color, shadow);
      });
      return;
    }
    const ls = lines(id, m), center = ls.length === 1;
    ls.forEach((l, i) => text(g, l, center ? Math.floor((w - tw(l)) / 2) : 5, 4 + i * 10, color, shadow));
  }

  function drawScene(g) {
    const { W, H } = E.screen;
    if (E.img.backdrop) {
      const im = E.img.backdrop, s = Math.max(W / im.width, H / im.height);
      g.imageSmoothingEnabled = true;
      g.drawImage(im, (W - im.width * s) / 2, (H - im.height * s) / 2, im.width * s, im.height * s);
      g.imageSmoothingEnabled = false;
    } else { const gr = g.createLinearGradient(0, 0, 0, H); gr.addColorStop(0, '#6aa0d8'); gr.addColorStop(1, '#2f4a2a'); g.fillStyle = gr; g.fillRect(0, 0, W, H); }
    g.fillStyle = 'rgba(0,0,0,.18)'; g.fillRect(0, 0, W, H);
    const hx = Math.floor(W / 2) - 91;
    if (E.img.crosshair) g.drawImage(E.img.crosshair, Math.floor(W / 2) - 7, Math.floor(H / 2) - 7);
    if (E.img.hotbar) g.drawImage(E.img.hotbar, hx, H - 22);
    if (E.img.selection) g.drawImage(E.img.selection, hx - 1, H - 23);
    ['sword', 'pearl', 'gapple', 'totem'].forEach((it, i) => E.img[it] && g.drawImage(E.img[it], hx + 3 + i * 20, H - 19, 16, 16));
    if (E.img.xp) g.drawImage(E.img.xp, hx, H - 29);
    for (let i = 0; i < 10; i++) {
      if (E.img.heartBg) g.drawImage(E.img.heartBg, hx + i * 8, H - 39);
      if (E.img.heart) g.drawImage(E.img.heart, hx + i * 8, H - 39);
      if (E.img.food) g.drawImage(E.img.food, hx + 182 - 9 - i * 8, H - 39);
    }
  }

  function render() {
    if (!E.ready) return;
    const cv = canvas(), g = cv.getContext('2d'), { W, H } = E.screen, k = E.k;
    g.setTransform(k, 0, 0, k, 0, 0);
    g.imageSmoothingEnabled = false;
    g.clearRect(0, 0, W, H);
    drawScene(g);
    for (const id of ORDER) {
      const m = E.layout.modules[id];
      if (!m.on && id !== E.sel) continue;
      const b = box(id);
      g.save();
      g.globalAlpha = E.layout.enabled === false ? 0.35 : m.on ? 1 : 0.35;
      g.translate(b.x, b.y); g.scale(b.sc, b.sc);
      drawModule(g, id, m);
      g.restore();
    }
    // Selection frame, corner handle and snap guides, drawn at screen resolution for crisp lines.
    g.setTransform(1, 0, 0, 1, 0, 0);
    const b = box(E.sel), x = b.x * k, y = b.y * k, w = b.w * b.sc * k, h = b.h * b.sc * k;
    g.strokeStyle = '#e8eaed'; g.lineWidth = 2; g.setLineDash([]); g.strokeRect(x - 1, y - 1, w + 2, h + 2);
    g.fillStyle = '#e8eaed'; g.fillRect(x + w - 5, y + h - 5, 10, 10);
    g.fillStyle = '#05070a'; g.fillRect(x + w - 2, y + h - 2, 4, 4);
    g.strokeStyle = 'rgba(232,234,237,.8)'; g.lineWidth = 1; g.setLineDash([6, 5]);
    for (const gd of E.guides) { g.beginPath(); if (gd.x != null) { g.moveTo(gd.x * k, 0); g.lineTo(gd.x * k, H * k); } else { g.moveTo(0, gd.y * k); g.lineTo(W * k, gd.y * k); } g.stroke(); }
    g.setLineDash([]);
  }

  function resize() {
    if (!E.ready) return;
    const cv = canvas(), stage = $('hudStage'), { W, H } = E.screen;
    const cssW = stage.clientWidth, dpr = window.devicePixelRatio || 1;
    E.k = Math.max(1, Math.ceil(cssW * dpr / W));
    cv.width = W * E.k; cv.height = H * E.k;
    cv.style.aspectRatio = `${W} / ${H}`;
    $('hudRes').textContent = `${E.screen.width}×${E.screen.height} · GUI scale ${E.screen.guiScale} · ${W}×${H}`;
    render();
  }

  // ------------------------------------------------------------------ interaction
  function toGui(ev) {
    const r = canvas().getBoundingClientRect();
    return { x: (ev.clientX - r.left) / r.width * E.screen.W, y: (ev.clientY - r.top) / r.height * E.screen.H };
  }
  function hit(p) {
    const s = box(E.sel), hs = 6 / (canvas().getBoundingClientRect().width / E.screen.W);
    if (Math.abs(p.x - (s.x + s.w * s.sc)) < hs && Math.abs(p.y - (s.y + s.h * s.sc)) < hs) return { id: E.sel, corner: true };
    for (const id of [...ORDER].reverse()) {
      const m = E.layout.modules[id]; if (!m.on && id !== E.sel) continue;
      const b = box(id);
      if (p.x >= b.x && p.x <= b.x + b.w * b.sc && p.y >= b.y && p.y <= b.y + b.h * b.sc) return { id, corner: false };
    }
    return null;
  }
  function snap(id, x, y, w, h) {
    const { W, H } = E.screen, T = 3, M = 2;
    E.guides = [];
    const sx = [[x, M], [x + w, W - M], [x + w / 2, W / 2]], sy = [[y, M], [y + h, H - M], [y + h / 2, H / 2]];
    for (const [edge, target] of sx) if (Math.abs(edge - target) < T) { x += target - edge; E.guides.push({ x: target }); break; }
    for (const [edge, target] of sy) if (Math.abs(edge - target) < T) { y += target - edge; E.guides.push({ y: target }); break; }
    // Line up with other modules' edges too.
    for (const other of ORDER) {
      if (other === id || !E.layout.modules[other].on) continue;
      const o = box(other), ow = o.w * o.sc, oh = o.h * o.sc;
      if (!E.guides.some(g => g.x != null)) for (const t of [o.x, o.x + ow]) for (const e of [0, w]) if (Math.abs(x + e - t) < T) { x = t - e; E.guides.push({ x: t }); }
      if (!E.guides.some(g => g.y != null)) for (const t of [o.y, o.y + oh]) for (const e of [0, h]) if (Math.abs(y + e - t) < T) { y = t - e; E.guides.push({ y: t }); }
    }
    return [Math.max(0, Math.min(W - w, x)), Math.max(0, Math.min(H - h, y))];
  }

  function bind() {
    const cv = canvas();
    cv.addEventListener('pointerdown', ev => {
      const p = toGui(ev), t = hit(p);
      if (!t) return;
      select(t.id);
      const b = box(t.id);
      E.drag = { id: t.id, corner: t.corner, start: p, b };
      cv.setPointerCapture(ev.pointerId);
      cv.focus();
    });
    cv.addEventListener('pointermove', ev => {
      const p = toGui(ev);
      if (!E.drag) { const t = hit(p); cv.style.cursor = t ? (t.corner ? 'nwse-resize' : 'grab') : 'default'; return; }
      const d = E.drag, b = d.b;
      if (d.corner) {
        const sc = Math.max(0.5, Math.min(4, Math.max((p.x - b.x) / b.w, (p.y - b.y) / b.h)));
        setBox(d.id, b.x, b.y, Math.round(sc * 20) / 20);
      } else {
        const [x, y] = snap(d.id, b.x + p.x - d.start.x, b.y + p.y - d.start.y, b.w * b.sc, b.h * b.sc);
        setBox(d.id, Math.round(x * 2) / 2, Math.round(y * 2) / 2, b.sc);
        cv.style.cursor = 'grabbing';
      }
      render(); renderProps(true);
    });
    const end = () => { if (!E.drag) return; E.drag = null; E.guides = []; render(); save(); };
    cv.addEventListener('pointerup', end); cv.addEventListener('pointercancel', end);
    cv.addEventListener('keydown', ev => {
      const step = ev.shiftKey ? 5 : 1, b = box(E.sel);
      const mv = { ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step] }[ev.key];
      if (mv) { ev.preventDefault(); setBox(E.sel, b.x + mv[0], b.y + mv[1], b.sc); render(); renderProps(true); save(); }
      if (ev.key === 'Delete' || ev.key === 'Backspace') { E.layout.modules[E.sel].on = false; render(); renderList(); renderProps(); save(); }
    });
    new ResizeObserver(resize).observe($('hudStage'));
    $('hudEnabled').addEventListener('change', e => { E.layout.enabled = e.target.checked; render(); save(); });
    $('hudResetBtn').addEventListener('click', () => guard(async () => {
      if (await modal('Reset the HUD?', 'Every module goes back to Orbit\'s default place, size and colours.', [{ label: 'Cancel', value: false }, { label: 'Reset', value: true, kind: 'danger' }])) {
        E.layout = await api.hudReset(); refresh(); toast('HUD reset.');
      }
    }));
    $('hudLunarBtn').addEventListener('click', () => guard(async () => {
      const r = await api.hudLunar($('hudLunarProfile').value);
      E.layout = r.layout; refresh();
      toast(r.found.length ? `Imported from Lunar: ${r.found.map(id => NAMES[id][0]).join(', ')}.` : 'That Lunar profile has none of these modules switched on.');
    }));
  }

  function save() {
    clearTimeout(E.saveT);
    E.saveT = setTimeout(() => guard(async () => { await api.hudSet(E.layout); }), 180);
  }

  // ------------------------------------------------------------------ side panel
  function select(id) { E.sel = id; renderList(); renderProps(); render(); }

  function renderList() {
    $('hudList').replaceChildren(...ORDER.map(id => {
      const m = E.layout.modules[id];
      const box = h('input', { type: 'checkbox', 'aria-label': `Show ${NAMES[id][0]}` });
      box.checked = !!m.on;
      box.addEventListener('click', ev => ev.stopPropagation());
      box.addEventListener('change', () => { m.on = box.checked; if (m.on) E.sel = id; render(); renderList(); renderProps(); renderGallery(); save(); });
      return h('div', { class: 'hud-item' + (id === E.sel ? ' sel' : '') + (m.on ? '' : ' off'), onclick: () => select(id) },
        h('span', { class: 'hud-item-name' }, NAMES[id][0]),
        h('label', { class: 'toggle' }, box, h('span')));
    }));
  }

  function renderProps(positionOnly) {
    const id = E.sel, m = E.layout.modules[id];
    if (positionOnly) { const pos = $('hudPos'); if (pos) pos.textContent = posText(m); const sv = $('hudScaleVal'); if (sv) sv.textContent = (+m.scale || 1).toFixed(2) + '×'; const sr = $('hudScale'); if (sr) { sr.value = m.scale || 1; fill(sr); } return; }
    const set = (k, v, redraw = true) => { m[k] = v; if (redraw) render(); renderGallery(); save(); };
    const row = (label, ...kids) => h('div', { class: 'hp-row' }, h('span', { class: 'hp-label' }, label), h('div', { class: 'hp-ctl' }, ...kids));
    const check = (k, label, def = true) => {
      const i = h('input', { type: 'checkbox' }); i.checked = m[k] ?? def;
      i.addEventListener('change', () => set(k, i.checked));
      return h('label', { class: 'switch-row compact' }, i, h('span', { class: 'switch' }), h('span', {}, label));
    };
    const colour = (k, def) => {
      const i = h('input', { type: 'color', class: 'hp-color' }); i.value = '#' + hex6(m[k] ?? def);
      i.addEventListener('input', () => set(k, i.value.slice(1)));
      return i;
    };
    const background = (k, def) => {
      const v = hex8(m[k] ?? def), c = h('input', { type: 'color', class: 'hp-color' }), a = h('input', { type: 'range', min: 0, max: 100, step: 1 });
      c.value = '#' + v.slice(2); a.value = Math.round(parseInt(v.slice(0, 2), 16) / 2.55); fill(a);
      const out = h('span', { class: 'num hp-val' }, a.value + '%');
      const upd = () => { fill(a); out.textContent = a.value + '%'; set(k, Math.round(a.value * 2.55).toString(16).padStart(2, '0') + c.value.slice(1)); };
      c.addEventListener('input', upd); a.addEventListener('input', upd);
      return [c, a, out];
    };
    const scale = h('input', { type: 'range', id: 'hudScale', min: 0.5, max: 4, step: 0.05 }); scale.value = m.scale || 1; fill(scale);
    scale.addEventListener('input', () => { const b = box(id); setBox(id, b.x, b.y, +scale.value); fill(scale); $('hudScaleVal').textContent = (+scale.value).toFixed(2) + '×'; render(); save(); });

    const opts = [];
    if (id === 'keystrokes') opts.push(check('mouse', 'Mouse buttons'), check('cps', 'CPS under mouse buttons'), check('space', 'Space bar'),
      row('Pressed', colour('pressedColor', '000000'), ...background('pressedBg', 'ccffffff')));
    if (id === 'cps') opts.push(check('right', 'Right-click CPS'));
    if (id === 'coords') opts.push(check('facing', 'Facing direction'));
    if (id === 'armor') {
      opts.push(check('hand', 'Held item'));
      const sel = h('select', {}, h('option', { value: 'right' }, 'Durability right'), h('option', { value: 'left' }, 'Durability left'));
      sel.value = m.durability || 'right'; sel.addEventListener('change', () => set('durability', sel.value));
      opts.push(row('Layout', sel));
    }
    if (id === 'totems') opts.push(check('showZero', 'Show when you have none'));
    if (id === 'clock') opts.push(check('h24', '24-hour'));
    if (TEXT_IDS.includes(id)) opts.push(check('brackets', '[Brackets]', false));

    const on = h('input', { type: 'checkbox' }); on.checked = !!m.on;
    on.addEventListener('change', () => { m.on = on.checked; render(); renderList(); renderGallery(); save(); });
    $('hudProps').replaceChildren(
      h('div', { class: 'hp-head' },
        h('div', {}, h('div', { class: 'hp-title' }, NAMES[id][0]), h('div', { class: 'hp-desc' }, NAMES[id][1])),
        h('label', { class: 'toggle' }, on, h('span'))),
      row('Size', scale, h('span', { class: 'num hp-val', id: 'hudScaleVal' }, (+m.scale || 1).toFixed(2) + '×')),
      id !== 'armor' ? row('Text', colour('color', 'ffffff')) : null,
      row('Background', ...background('bg', id === 'keystrokes' ? '66000000' : id === 'armor' || id === 'totems' ? '00000000' : '6f000000')),
      row('Outline', ...background('outline', id === 'armor' || id === 'totems' ? '00000000' : 'ffffffff')),
      check('shadow', 'Text shadow'),
      ...opts,
      h('div', { class: 'hp-pos num', id: 'hudPos' }, posText(m)));
  }
  const posText = m => `${m.anchor} · ${(+m.x || 0).toFixed(1)}, ${(+m.y || 0).toFixed(1)}`;

  // ------------------------------------------------------------------ gallery (scroll band)
  function renderGallery() {
    const host = $('hudGallery'); if (!host || !E.ready) return;
    // After the first slide-in (page-fx.js), redrawn cards appear in place instead of animating again.
    const seen = host.firstElementChild?.classList.contains('shown') ? ' fx-in shown' : '';
    const cards = ORDER.map(id => {
      const m = E.layout.modules[id], [w, hh] = size(id, m), k = 3;
      const cv = h('canvas', { class: 'hud-card-art' }); cv.width = (w + 8) * k; cv.height = (hh + 8) * k;
      const g = cv.getContext('2d'); g.imageSmoothingEnabled = false; g.setTransform(k, 0, 0, k, 4 * k, 4 * k);
      drawModule(g, id, m);
      return h('button', { class: 'hud-card' + (m.on ? ' on' : '') + seen, onclick: () => {
        m.on = true; select(id); save(); renderGallery();
        $('page-hud').scrollTo({ top: 0, behavior: 'smooth' });
      } },
      h('div', { class: 'hud-card-stage' }, cv),
      h('div', { class: 'hud-card-meta' }, h('b', {}, NAMES[id][0]), h('span', {}, m.on ? 'On' : 'Off')),
      h('p', {}, NAMES[id][1]));
    });
    host.replaceChildren(...cards);
  }

  // ------------------------------------------------------------------ load
  function refresh() {
    $('hudEnabled').checked = E.layout.enabled !== false;
    if (!E.layout.modules[E.sel]) E.sel = ORDER[0];
    renderList(); renderProps(); render(); renderGallery();
  }

  const loadImg = src => new Promise(res => { const i = new Image(); i.onload = () => res(i); i.onerror = () => res(null); i.src = src; });

  async function open() {
    if (E.ready) { resize(); return; }
    const d = await guard(() => api.hudGet());
    if (!d) return;
    E.layout = d.layout; E.screen = d.screen;
    const faces = await guard(() => api.bgFaces()).catch(() => null);
    const loads = Object.entries(d.textures || {}).map(async ([k, src]) => { E.img[k] = await loadImg(src); });
    if (faces && faces[0]) loads.push(loadImg(faces[0]).then(i => { E.img.backdrop = i; }));
    await Promise.all(loads);
    if (E.img.font) loadFont(E.img.font);
    $('hudLunarProfile').replaceChildren(...(d.lunar.length ? d.lunar : ['Default']).map(p => h('option', { value: p }, p)));
    if (d.lunar.includes('Default')) $('hudLunarProfile').value = 'Default';
    $('hudLunarBtn').disabled = !d.lunar.length;
    E.ready = true;
    bind();
    refresh();
    resize();
  }

  document.addEventListener('orbit:tab', e => { if (e.detail === 'hud') open(); });
  // The in-game editor (Right Shift) saves to the same file: pick its changes up on return.
  window.addEventListener('focus', () => guard(async () => {
    if (!E.ready || E.drag || document.body.dataset.tab !== 'hud') return;
    const d = await api.hudGet();
    if (JSON.stringify(d.layout) !== JSON.stringify(E.layout)) { E.layout = d.layout; refresh(); }
  }));
})();
