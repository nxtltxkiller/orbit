'use strict';
// Pure-CSS 3D: Minecraft's own title-screen panorama as a spinning skybox, and the
// player's skin as a posable model (6 cuboids + the outer skin layer).
window.OrbitScene = (() => {
  const FACE = 1024; // panorama textures are 1024x1024

  // .pano-cam pitches the camera (driven by scroll); .pano-cube inside it spins, like the title screen.
  // faces: optional array of 6 image URLs (a chosen menu background); defaults to the vanilla panorama.
  function panorama(host, faces) {
    host.replaceChildren();
    const cam = document.createElement('div');
    cam.className = 'pano-cam';
    const cube = document.createElement('div');
    cube.className = 'pano-cube';
    cam.append(cube);
    const half = FACE / 2;
    const sides = [
      `translateZ(${-half}px)`,                  // 0 front
      `rotateY(-90deg) translateZ(${-half}px)`,  // 1 right
      `rotateY(180deg) translateZ(${-half}px)`,  // 2 back
      `rotateY(90deg) translateZ(${-half}px)`,   // 3 left
      `rotateX(-90deg) translateZ(${-half}px)`,  // 4 top
      `rotateX(90deg) translateZ(${-half}px)`,   // 5 bottom
    ];
    sides.forEach((t, i) => {
      const f = document.createElement('div');
      f.className = 'pano-face';
      f.style.backgroundImage = `url("${faces && faces[i] ? faces[i] : `pano/panorama_${i}.png`}")`;
      f.style.transform = t;
      cube.append(f);
    });
    host.append(cam);
  }

  let scrollYaw = 0; // extra spin added while the page scrolls

  // ---------------------------------------------------------------- player model
  // UV rectangles on a 64x64 skin: [u, v] of each face; sizes come from the part's w/h/d.
  function uvSet(u, v, w, h, d) {
    return {
      top: [u + d, v, w, d], bottom: [u + d + w, v, w, d],
      right: [u, v + d, d, h], front: [u + d, v + d, w, h],
      left: [u + d + w, v + d, d, h], back: [u + d + w + d, v + d, w, h],
    };
  }

  // tex: the texture's size in pixels (skins are 64x64, capes 64x32).
  function cuboid(skin, s, w, h, d, uv, inflate = 0, tex = [64, 64]) {
    const box = document.createElement('div');
    box.className = 'cub';
    const W = (w + inflate * 2) * s, H = (h + inflate * 2) * s, D = (d + inflate * 2) * s;
    const faces = [
      ['front', W, H, `translateZ(${D / 2}px)`],
      ['back', W, H, `rotateY(180deg) translateZ(${D / 2}px)`],
      ['left', D, H, `rotateY(90deg) translateZ(${W / 2}px)`],   // viewer's right = player's left side
      ['right', D, H, `rotateY(-90deg) translateZ(${W / 2}px)`],
      ['top', W, D, `rotateX(90deg) translateZ(${H / 2}px)`],
      ['bottom', W, D, `rotateX(-90deg) translateZ(${H / 2}px)`],
    ];
    for (const [name, fw, fh, t] of faces) {
      const [u, v, rw, rh] = uv[name];
      const f = document.createElement('div');
      f.className = 'cub-face';
      f.style.width = fw + 'px';
      f.style.height = fh + 'px';
      f.style.left = -fw / 2 + 'px';
      f.style.top = -fh / 2 + 'px';
      f.style.transform = t;
      const sx = fw / rw, sy = fh / rh;
      f.style.backgroundImage = `url("${skin}")`;
      f.style.backgroundSize = `${tex[0] * sx}px ${tex[1] * sy}px`;
      f.style.backgroundPosition = `${-u * sx}px ${-v * sy}px`;
      box.append(f);
    }
    return box;
  }

  // A limb/head pivots at `pivot` (skin units, relative to the model centre); the box hangs from it.
  function part(skin, s, { w, h, d, base, layer, pivot, offsetY, cls }) {
    const p = document.createElement('div');
    p.className = 'part ' + (cls || '');
    p.style.transform = `translate3d(${pivot[0] * s}px, ${pivot[1] * s}px, 0)`;
    const inner = document.createElement('div');
    inner.className = 'part-inner';
    inner.style.transform = `translate3d(0, ${offsetY * s}px, 0)`;
    inner.append(cuboid(skin, s, w, h, d, uvSet(...base, w, h, d)));
    if (layer) {
      const outer = cuboid(skin, s, w, h, d, uvSet(...layer, w, h, d), w === 8 && h === 8 ? 0.5 : 0.25);
      outer.classList.add('layer');
      inner.append(outer);
    }
    const swing = document.createElement('div'); // sits exactly on the pivot, so CSS rotations hinge there
    swing.className = 'swing';
    swing.append(inner);
    p.append(swing);
    return p;
  }

  // The cape hangs from the top of the back. Its outer side (what you see from behind the player)
  // is the texture's "front" rectangle at (1, 1), so front and back swap on this box.
  function cape(url, s) {
    const p = document.createElement('div');
    p.className = 'part cape';
    p.style.transform = `translate3d(0, ${-8 * s}px, ${-2.5 * s}px)`;
    const swing = document.createElement('div');
    swing.className = 'swing';
    const inner = document.createElement('div');
    inner.className = 'part-inner';
    inner.style.transform = `translate3d(0, ${8 * s}px, 0)`;
    const uv = uvSet(0, 0, 10, 16, 1);
    inner.append(cuboid(url, s, 10, 16, 1, { ...uv, front: uv.back, back: uv.front, left: uv.right, right: uv.left }, 0, [64, 32]));
    swing.append(inner);
    p.append(swing);
    return p;
  }

  // Live cape (like Orbit draws it in game): 16 hinged strips, each one row of the texture, with a wave running
  // down them; glowUrl (optional) is screened on top of the outer side so bright parts shine.
  function liveCape(url, s, glowUrl) {
    const p = document.createElement('div');
    p.className = 'part cape live';
    p.style.transform = `translate3d(0, ${-8 * s}px, ${-2.5 * s}px) rotateX(-8deg)`;
    const face = (cls, u, v, w, flip, tex) => {
      const f = document.createElement('div');
      f.className = 'cub-face ' + cls;
      // property by property: Orbit's CSP blocks cssText / style attributes
      Object.assign(f.style, { width: w * s + 'px', height: s + 0.6 + 'px', left: -w * s / 2 + 'px', top: '0', backgroundImage: `url("${tex}")`,
        backgroundSize: `${64 * s}px ${32 * s}px`, backgroundPosition: `${-u * s}px ${-v * s}px`, transform: `${flip ? 'rotateY(180deg) ' : ''}translateZ(${s / 2}px)` });
      return f;
    };
    let parent = p;
    for (let i = 0; i < 16; i++) {
      const st = document.createElement('div');
      st.className = 'cstrip';
      st.style.setProperty('--i', i);
      if (i) st.style.translate = `0 ${s}px`;
      st.append(face('outer', 1, 1 + i, 10, true, url), face('inner', 12, 1 + i, 10, false, url));
      if (glowUrl) st.append(face('glow', 1, 1 + i, 10, true, glowUrl));
      parent.append(st);
      parent = st;
    }
    return p;
  }

  // The Orbit shoulder bunny: Minecraft's rabbit (same boxes, pivots and 64x32 layout as the game) at 'b' px per
  // rabbit pixel. MC model space is y-down with the rabbit facing -z; CSS is y-down with +z toward the viewer.
  const RABBIT = [
    { cls: 'b-lhaunch', uv: [30, 15], box: [-1, 0, 0, 2, 4, 5], pivot: [3, 17.5, 3.7], rot: [-0.3665, 0], kids: [{ uv: [26, 24], box: [-1, 5.5, -3.7, 2, 1, 7], pivot: [0, 0, 0], rot: [0.3665, 0] }] },
    { cls: 'b-rhaunch', uv: [16, 15], box: [-1, 0, 0, 2, 4, 5], pivot: [-3, 17.5, 3.7], rot: [-0.3665, 0], kids: [{ uv: [8, 24], box: [-1, 5.5, -3.7, 2, 1, 7], pivot: [0, 0, 0], rot: [0.3665, 0] }] },
    { cls: 'b-body', uv: [0, 0], box: [-3, -2, -10, 6, 5, 10], pivot: [0, 19, 8], rot: [-0.349, 0] },
    { cls: 'b-lfront', uv: [8, 15], box: [-1, 0, -1, 2, 7, 2], pivot: [3, 17, -1], rot: [-0.192, 0] },
    { cls: 'b-rfront', uv: [0, 15], box: [-1, 0, -1, 2, 7, 2], pivot: [-3, 17, -1], rot: [-0.192, 0] },
    { cls: 'b-head', uv: [32, 0], box: [-2.5, -4, -5, 5, 4, 5], pivot: [0, 16, -1], rot: [0, 0], kids: [
      { cls: 'b-rear', uv: [52, 0], box: [-2.5, -9, -1, 2, 5, 1], pivot: [0, 0, 0], rot: [0, -0.2618] },
      { cls: 'b-lear', uv: [58, 0], box: [0.5, -9, -1, 2, 5, 1], pivot: [0, 0, 0], rot: [0, 0.2618] },
      { uv: [32, 9], box: [-0.5, -2.5, -5.5, 1, 1, 1], pivot: [0, 0, 0], rot: [0, 0] }] },
    { cls: 'b-tail', uv: [52, 6], box: [-1.5, -1.5, 0, 3, 3, 2], pivot: [0, 20, 7], rot: [-0.349, 0] },
  ];
  function rabbitPart(tex, b, p) {
    const el = document.createElement('div');
    el.className = 'bpart ' + (p.cls || '');
    el.style.transform = `translate3d(${p.pivot[0] * b}px, ${p.pivot[1] * b}px, ${-p.pivot[2] * b}px) rotateX(${-p.rot[0]}rad) rotateY(${-p.rot[1]}rad)`;
    const [x, y, z, w, h, d] = p.box;
    const holder = document.createElement('div');
    holder.className = 'bpart';
    holder.style.transform = `translate3d(${(x + w / 2) * b}px, ${(y + h / 2) * b}px, ${-(z + d / 2) * b}px)`;
    holder.append(cuboid(tex, b, w, h, d, uvSet(p.uv[0], p.uv[1], w, h, d), 0, [64, 32]));
    el.append(holder);
    for (const k of p.kids || []) el.append(rabbitPart(tex, b, k));
    return el;
  }
  // "My skin" bunny: a 64x32 rabbit texture in the owner's colours. Fur = hair, face = a bunny face with their eye
  // colour, back = their shirt pattern, legs = pants, feet = shoes. Same as Pets.dress() in the agent.
  const faces6 = (u, v, w, h, d) => [[u + d, v, w, d], [u + d + w, v, w, d], [u, v + d, d, h], [u + d, v + d, w, h], [u + d + w, v + d, d, h], [u + 2 * d + w, v + d, w, h]];
  function dressSkin(get) {   // get(x, y) -> [r, g, b, a] of the 64x64 skin; returns a 64*32 array of [r, g, b]
    const px = (x, y) => { const o = get(x + 32, y), b = get(x, y); return o[3] > 16 ? o : b; };   // with the outer layer (head)
    const lay = (bx, by, ox, oy) => { const o = get(ox, oy); return o[3] > 16 ? o : get(bx, by); };
    const avg = list => { const n = list.length || 1; return [0, 1, 2].map(i => list.reduce((s, c) => s + c[i], 0) / n); };
    const lum = c => 0.3 * c[0] + 0.59 * c[1] + 0.11 * c[2];
    const mixc = (a, b, t) => [0, 1, 2].map(i => a[i] + (b[i] - a[i]) * t);
    // hair: the top of the head; eyes: the most colourful pixel in the eye row; skin tone: the cheeks
    const top = []; for (let y = 0; y < 8; y++) for (let x = 8; x < 16; x++) top.push(px(x, y));
    const hair = avg(top);
    let eye = [40, 40, 50], best = -1;
    for (let x = 9; x < 15; x++) { const c = get(x, 12), sat = Math.max(...c.slice(0, 3)) - Math.min(...c.slice(0, 3)); if (sat > best && c[3] > 0) { best = sat; eye = c; } }
    const tone = avg([get(9, 14), get(14, 14), get(10, 15), get(13, 15)]);
    const shoe = avg([get(4, 31), get(5, 31), get(6, 31), get(20, 63), get(21, 63)]);
    const fur = hair, light = mixc(hair, [255, 255, 255], lum(hair) < 90 ? 0.35 : 0.18), pink = [255, 158, 178];
    const out = new Array(64 * 32).fill(null).map(() => fur);
    const fill = (r, fn) => { faces6(...r).forEach((R, f) => { for (let y = 0; y < R[3]; y++) for (let x = 0; x < R[2]; x++) out[(R[1] + y) * 64 + R[0] + x] = fn(f, x / Math.max(1, R[2] - 1), y / Math.max(1, R[3] - 1), R); }); };
    const fromSkin = (r, base, over, map) => { const rf = faces6(...r), B = faces6(...base), O = faces6(...over);
      rf.forEach((R, f) => { const b = B[map[f]], o = O[map[f]]; for (let y = 0; y < R[3]; y++) for (let x = 0; x < R[2]; x++) {
        const sx = Math.floor((x + 0.5) / R[2] * b[2]), sy = Math.floor((y + 0.5) / R[3] * b[3]);
        out[(R[1] + y) * 64 + R[0] + x] = lay(b[0] + sx, b[1] + sy, o[0] + sx, o[1] + sy); } }); };
    // head: fur, lighter muzzle, bunny eyes in your eye colour
    fill([32, 0, 5, 4, 5], (f, u, v) => {
      if (f !== 3) return f === 0 ? mixc(fur, [255, 255, 255], 0.08) : fur;
      if ((Math.abs(u - 0.18) < 0.13 || Math.abs(u - 0.82) < 0.13) && v > 0.2 && v < 0.62) return v < 0.36 && (u < 0.12 || (u > 0.68 && u < 0.76)) ? [255, 255, 255] : eye;
      return v > 0.6 ? light : fur;
    });
    fill([32, 9, 1, 1, 1], () => pink);   // nose
    for (const ear of [[52, 0, 2, 5, 1], [58, 0, 2, 5, 1]]) fill(ear, (f, u, v) => (f === 3 && u > 0.2 && u < 0.8 && v > 0.15 ? mixc(pink, tone, 0.35) : fur));
    fill([52, 6, 3, 3, 2], () => light);   // tail
    // body: its back is your shirt front (pattern and all), the belly your shirt back
    fromSkin([0, 0, 6, 5, 10], [16, 16, 8, 12, 4], [16, 32, 8, 12, 4], [3, 5, 2, 0, 4, 1]);
    // front paws: sleeves, with your hands at the bottom
    fromSkin([8, 15, 2, 7, 2], [32, 48, 4, 12, 4], [48, 48, 4, 12, 4], [0, 1, 2, 3, 4, 5]);
    fromSkin([0, 15, 2, 7, 2], [40, 16, 4, 12, 4], [40, 32, 4, 12, 4], [0, 1, 2, 3, 4, 5]);
    for (const r of [[8, 15, 2, 7, 2], [0, 15, 2, 7, 2]]) faces6(...r).forEach((R, f) => { if (f >= 2) for (let x = 0; x < R[2]; x++) out[(R[1] + R[3] - 1) * 64 + R[0] + x] = tone; });
    // haunches: pants; hind feet: shoes
    fromSkin([30, 15, 2, 4, 5], [16, 48, 4, 12, 4], [0, 48, 4, 12, 4], [0, 1, 2, 3, 4, 5]);
    fromSkin([16, 15, 2, 4, 5], [0, 16, 4, 12, 4], [0, 32, 4, 12, 4], [0, 1, 2, 3, 4, 5]);
    for (const r of [[26, 24, 2, 1, 7], [8, 24, 2, 1, 7]]) fill(r, () => shoe);
    // a soft light rim on dark skins so the bunny never vanishes into a dark outfit
    if (lum(fur) < 70) for (const r of [[32, 0, 5, 4, 5], [0, 0, 6, 5, 10]]) faces6(...r).forEach(R => {
      for (let x = 0; x < R[2]; x++) { const i = R[1] * 64 + R[0] + x; out[i] = mixc(out[i], [255, 255, 255], 0.22); } });
    return out;
  }
  function bunnyFromSkin(img) {
    const src = document.createElement('canvas'); src.width = 64; src.height = 64;
    const g = src.getContext('2d'); g.drawImage(img, 0, 0, 64, (img.naturalHeight || img.height) === 32 ? 32 : 64);
    const d = g.getImageData(0, 0, 64, 64).data;
    const px = dressSkin((x, y) => { const i = (y * 64 + x) * 4; return [d[i], d[i + 1], d[i + 2], d[i + 3]]; });
    const out = document.createElement('canvas'); out.width = 64; out.height = 32;
    const o = out.getContext('2d'), od = o.createImageData(64, 32);
    px.forEach((c, i) => { od.data[i * 4] = c[0]; od.data[i * 4 + 1] = c[1]; od.data[i * 4 + 2] = c[2]; od.data[i * 4 + 3] = 255; });
    o.putImageData(od, 0, 0);
    return out.toDataURL('image/png');
  }

  // The new baby chicken: a yellow cube with a beak, wings and thin legs. Same boxes as CHICK in Pets.java.
  const CHICK = [
    { cls: 'b-body', uv: [0, 0], box: [-2, 18, -2, 4, 4, 4], pivot: [0, 0, 0], rot: [0, 0] },
    { uv: [0, 8], box: [-1, 20, -3, 2, 1, 1], pivot: [0, 0, 0], rot: [0, 0] },
    { uv: [8, 8], box: [-1.25, 22, 0, 0.5, 2, 0.5], pivot: [0, 0, 0], rot: [0, 0] }, { uv: [8, 8], box: [0.75, 22, 0, 0.5, 2, 0.5], pivot: [0, 0, 0], rot: [0, 0] },
    { uv: [12, 8], box: [-1.75, 23.7, -1.2, 1.5, 0.3, 1.7], pivot: [0, 0, 0], rot: [0, 0] }, { uv: [12, 8], box: [0.25, 23.7, -1.2, 1.5, 0.3, 1.7], pivot: [0, 0, 0], rot: [0, 0] },
    { cls: 'b-rfront', uv: [16, 0], box: [-2.5, 19.5, -1, 0.5, 2, 2.5], pivot: [0, 0, 0], rot: [0, 0] },
    { cls: 'b-lfront', uv: [16, 0], box: [2, 19.5, -1, 0.5, 2, 2.5], pivot: [0, 0, 0], rot: [0, 0] },
  ];
  function bunny(tex, s, duck, seat) {
    const seatAt = seat;
    seat = document.createElement('div');
    seat.className = 'part bunny';
    seat.style.transform = seatAt === 'head' ? `translate3d(0, ${-16 * s}px, 0)` : `translate3d(${7 * s}px, ${-8 * s}px, ${0.5 * s}px)`;   // on the head, or on the left shoulder clear of the head
    const b = s * (duck ? 1.3 : seatAt === 'head' ? 0.65 : 0.8), body = document.createElement('div');
    body.className = 'bunny-body';
    body.style.transform = `translate3d(0, ${-24 * b}px, 0)`;   // the rabbit's feet are at y = 24
    body.style.setProperty('--b', b + 'px');
    for (const p of duck ? CHICK : RABBIT) body.append(rabbitPart(tex, b, p));
    seat.append(body);
    return seat;
  }

  // opts: cape (texture URL), capeGlow / capeGlowFrames (what shines), live (false = the old stiff box), capeFrames (URLs of an animated cape, played ~12 fps), bunny (texture URL),
  // turntable (keep turning slowly instead of swaying), yaw (start angle).
  // Returns { spin(), yaw(), emote(name) } so a caller can show off a change and keep the angle across rebuilds.
  function player(stage, skin, slim, opts = {}) {
    stage.replaceChildren();
    const s = Math.round(stage.clientHeight / 36) || 10; // 32 units tall plus headroom
    const rig = document.createElement('div');
    rig.className = 'rig';
    const aw = slim ? 3 : 4;
    const ax = 4 + aw / 2;
    rig.append(
      part(skin, s, { w: 8, h: 8, d: 8, base: [0, 0], layer: [32, 0], pivot: [0, -8], offsetY: -4, cls: 'head' }),
      part(skin, s, { w: 8, h: 12, d: 4, base: [16, 16], layer: [16, 32], pivot: [0, -8], offsetY: 6, cls: 'body' }),
      part(skin, s, { w: aw, h: 12, d: 4, base: [40, 16], layer: [40, 32], pivot: [-ax, -8], offsetY: 6, cls: 'arm arm-r' }),
      part(skin, s, { w: aw, h: 12, d: 4, base: [32, 48], layer: [48, 48], pivot: [ax, -8], offsetY: 6, cls: 'arm arm-l' }),
      part(skin, s, { w: 4, h: 12, d: 4, base: [0, 16], layer: [0, 32], pivot: [-2, 4], offsetY: 6, cls: 'leg leg-r' }),
      part(skin, s, { w: 4, h: 12, d: 4, base: [16, 48], layer: [0, 48], pivot: [2, 4], offsetY: 6, cls: 'leg leg-l' }),
    );
    if (opts.cape) rig.append(opts.live === false ? cape(opts.cape, s) : liveCape(opts.cape, s, opts.capeGlow));
    let bun = null;
    if (opts.bunny) { bun = bunny(opts.bunny, s, opts.duck, opts.seat); rig.append(bun); }
    stage.append(rig);
    // Animated capes: swap every cape face's texture in step (the frames are preloaded so nothing flickers).
    if (opts.capeFrames && opts.capeFrames.length && opts.cape) {
      const faces = [...rig.querySelectorAll('.cape .cub-face:not(.glow)')], glows = [...rig.querySelectorAll('.cape .glow')];
      opts.capeFrames.forEach(u => { new Image().src = u; });
      (opts.capeGlowFrames || []).forEach(u => { new Image().src = u; });
      let f = 0;
      const timer = setInterval(() => {
        if (!rig.isConnected) { clearInterval(timer); return; }   // redrawn or page gone
        f = (f + 1) % opts.capeFrames.length;
        const url = `url("${opts.capeFrames[f]}")`;
        for (const el of faces) el.style.backgroundImage = url;
        if (opts.capeGlowFrames) { const g = `url("${opts.capeGlowFrames[f]}")`; for (const el of glows) el.style.backgroundImage = g; }
      }, 85);
    }

    // Drag to spin; it eases back to a gentle idle sway.
    let yaw = opts.yaw ?? -24, dragging = false, lastX = 0, vel = 0;
    const apply = () => { rig.style.transform = `rotateX(-6deg) rotateY(${yaw + scrollYaw}deg)`; };
    if (opts.fling) fling(stage, v => { vel = v; });   // home: grab and throw the player instead of spinning it
    else {
      stage.onpointerdown = e => { dragging = true; lastX = e.clientX; stage.setPointerCapture(e.pointerId); };
      stage.onpointermove = e => { if (!dragging) return; vel = (e.clientX - lastX) * 0.6; yaw += vel; lastX = e.clientX; apply(); };
      stage.onpointerup = () => { dragging = false; };
    }
    let t0 = performance.now();
    const tick = now => {
      if (!rig.isConnected) return;   // a redraw replaced this rig: stop its loop
      if (!dragging) {
        vel *= 0.92;
        yaw += vel;
        if (opts.turntable) { if (Math.abs(vel) < 0.3 && !document.body.classList.contains('reduce-motion')) yaw += 0.22; }
        else {
          const target = -24 + Math.sin((now - t0) / 2600) * 14;
          if (Math.abs(vel) < 0.05) yaw += (target - yaw) * 0.02;
        }
        apply();
      }
      if (document.body.classList.contains('game-on') && document.body.classList.contains('win-blur')) setTimeout(() => requestAnimationFrame(tick), 1000);   // game running: 1 fps idle
      else requestAnimationFrame(tick);
    };
    apply();
    requestAnimationFrame(tick);
    // Bunny emotes: the same set as in game (CSS animations on the bunny; flips and spins on the player too).
    const emote = name => {
      const target = /^(backflip|spin)$/.test(name) ? rig : bun;
      if (!target) return;
      const cls = 'emote-' + name;
      target.classList.remove(cls);
      void target.offsetWidth;
      target.classList.add(cls);
      setTimeout(() => target.classList.remove(cls), 4200);
    };
    return { spin: () => { vel = 26; }, yaw: () => yaw, emote };
  }

  // Drag and throw in 3D: a point mass on a rod while held (the grab point trails the cursor a little, so it feels
  // heavy), then a free body in a world with depth. Fling it upward and it sails back into the scene, smaller with
  // distance (perspective), lands on the ground plane, tumbles, stands up and walks back to its spot.
  function fling(stage, spin) {
    if (stage._fling) { stage._fling.stop(); }
    const st = { x: 0, y: 0, z: 0, px: 0, py: 0, pz: 0, th: 0, om: 0, drag: false, mx: 0, my: 0, gx: 0, gy: 0, rod: 0, a0: 0, bx: 0, by: 0, raf: 0, last: 0, ground: 0 };
    const plat = stage.parentElement && stage.parentElement.querySelector('.platform');
    const wrap = a => { while (a > Math.PI) a -= 2 * Math.PI; while (a < -Math.PI) a += 2 * Math.PI; return a; };
    const view = H => ({ D: H * 2.4, hz: H * 0.42 });   // camera distance, and how far above the feet the horizon is
    const proj = (H, z) => { const { D, hz } = view(H), s = D / (D + Math.max(0, z)); return { s, lift: -hz * (1 - s) }; };
    const draw = () => {
      const H = stage.clientHeight || 400, { s, lift } = proj(H, st.z);
      stage.style.translate = `${(st.x * s).toFixed(1)}px ${(st.y * s + lift).toFixed(1)}px`;
      stage.style.rotate = `${st.th.toFixed(4)}rad`;
      stage.style.scale = s.toFixed(4);
      stage.style.filter = st.z > H * 0.3 ? `brightness(${(0.78 + 0.22 * s).toFixed(3)}) saturate(${(0.8 + 0.2 * s).toFixed(3)})` : '';   // distance haze
      stage.classList.toggle('flung', st.drag || Math.abs(st.x) + Math.abs(st.y) + st.z > 1);
      if (plat) {
        const air = Math.min(1, -st.y / (H * 0.9));
        plat.style.opacity = ((1 - 0.75 * air) * (0.5 + 0.5 * s)).toFixed(2);
        plat.style.translate = `${(st.x * s).toFixed(1)}px ${lift.toFixed(1)}px`;
        plat.style.scale = ((1 - 0.4 * air) * s).toFixed(3);
      }
    };
    const step = now => {
      if (!stage.isConnected) return;
      const H = stage.clientHeight || 400, g = 5.2 * H, far = H * 7;
      const dt = Math.min(0.05, Math.max(0.001, (now - (st.last || now)) / 1000)); st.last = now;
      const n = Math.max(1, Math.round(dt / 0.004)), h = dt / n;
      // the hand trails the cursor (about 70 ms), which slows the swing down and gives it weight
      const k = 1 - Math.exp(-dt / 0.07); st.gx += (st.mx - st.gx) * k; st.gy += (st.my - st.gy) * k;
      const x0 = st.x, y0 = st.y;
      for (let i = 0; i < n; i++) {
        const air = st.drag ? 0.982 : 0.996;
        let nx = st.x + (st.x - st.px) * air, ny = st.y + (st.y - st.py) * air + g * h * h, nz = st.z + (st.z - st.pz) * air;
        if (st.drag) {
          nz = st.z * Math.exp(-h * 9);   // picked up: it comes to your hand
          const cx = st.gx - st.bx, cy = st.gy - st.by;
          let dx = nx - cx, dy = ny - cy, d = Math.hypot(dx, dy);
          if (d < 0.001) { dx = 0; dy = st.rod; d = st.rod; }
          nx = cx + dx / d * st.rod; ny = cy + dy / d * st.rod;
          const t = wrap(Math.atan2(nx - cx, ny - cy) - st.a0);
          st.om = wrap(t - st.th) / h; st.th = t;
          st.px = st.x; st.py = st.y; st.pz = st.z; st.x = nx; st.y = ny; st.z = nz;
        } else {
          st.px = st.x; st.py = st.y; st.pz = st.z; st.x = nx; st.y = ny; st.z = nz;
          st.th += st.om * h; st.om *= Math.exp(-h * 0.5);
          const s = proj(H, st.z).s, lim = (innerWidth / 2 - H * 0.2) / s;   // side walls widen with distance
          const home = st.bx - innerWidth / 2;
          if (st.x + home < -lim) { st.px = -lim - home + (st.x - st.px) * 0.4; st.x = -lim - home; }
          if (st.x + home > lim) { st.px = lim - home + (st.x - st.px) * 0.4; st.x = lim - home; }
          if (st.z > far) { st.pz = far + (st.z - st.pz) * 0.3; st.z = far; }
          if (st.z < 0) { st.pz = -(st.z - st.pz) * 0.3; st.z = 0; }
          const top = -st.by / s;
          if (st.y < top) { st.y = top; if (st.py < top) st.py = top; }
          if (st.y >= 0) {   // the ground: bounce a little, scrub speed (more the harder it lands), spring upright
            const vin = st.y - st.py;
            st.y = 0; st.py = vin > H * 0.004 ? vin * 0.28 : 0;
            const grip = vin > H * 0.01 ? 0.8 : 0.9;
            st.px = st.x - (st.x - st.px) * grip; st.pz = st.z - (st.z - st.pz) * grip;
            if (vin > H * 0.01) st.om += (st.x - st.px) / H * 40;   // a skid tips it over
            st.th = wrap(st.th); st.om += (-80 * st.th - 12 * st.om) * h;
          }
        }
      }
      if (st.drag) { const e = 1 - Math.exp(-dt / 0.05); st.vx = (st.vx || 0) + ((st.x - x0) / dt - (st.vx || 0)) * e; st.vy = (st.vy || 0) + ((st.y - y0) / dt - (st.vy || 0)) * e; }   // the hand's throw speed, px/s
      const moving = Math.abs(st.x - st.px) + Math.abs(st.z - st.pz);
      const grounded = !st.drag && st.y > -H * 0.02 && Math.abs(st.th) < 0.08 && moving < 0.25;
      st.ground = grounded ? st.ground + dt : 0;
      if (st.ground > 0.6 && (Math.abs(st.x) > 0.5 || st.z > 0.5)) {   // stood up: walk back to its spot, nearer = bigger
        const d = Math.hypot(st.x, st.z), v = Math.min(d, H * 0.5 * dt);
        st.x -= st.x / d * v; st.z -= st.z / d * v; st.px = st.x; st.pz = st.z;
        st.y = -Math.abs(Math.sin(now / 95)) * H * 0.012; st.py = st.y;
        spin(st.x / d * 6);
      }
      if (st.drag) spin((st.x - st.px) * 0.4);
      draw();
      const rest = !st.drag && Math.abs(st.x) < 0.5 && st.z < 0.5 && st.y > -0.5 && Math.abs(st.th) < 0.002 && Math.abs(st.om) < 0.01;
      if (rest) { st.x = st.y = st.z = st.px = st.py = st.pz = st.th = st.om = 0; draw(); st.raf = 0; st.last = 0; return; }
      st.raf = requestAnimationFrame(step);
    };
    const kick = () => { if (!st.raf) { st.last = 0; st.raf = requestAnimationFrame(step); } };
    let downAt = null;
    stage.onpointerdown = e => {
      if (document.body.classList.contains('reduce-motion')) return;
      downAt = [e.clientX, e.clientY]; stage.setPointerCapture(e.pointerId);
    };
    stage.onpointermove = e => {
      st.mx = e.clientX; st.my = e.clientY;
      if (downAt && !st.drag && Math.hypot(e.clientX - downAt[0], e.clientY - downAt[1]) > 5) {
        const H = stage.clientHeight || 400, { s, lift } = proj(H, st.z);
        st.x *= s; st.y = st.y * s + lift; st.z = 0; st.px = st.x; st.py = st.y; st.pz = 0;   // grab it where it is on screen
        const r = stage.getBoundingClientRect(), cx = r.left + r.width / 2, cy = r.top + r.height / 2;   // rotation keeps the box centred
        st.bx = cx - st.x; st.by = cy - st.y;
        const dx = cx - downAt[0], dy = cy - downAt[1];
        st.rod = Math.max(8, Math.hypot(dx, dy)); st.a0 = Math.atan2(dx, dy) - st.th;
        st.gx = downAt[0]; st.gy = downAt[1];
        st.drag = true; kick();
      }
    };
    const up = () => {
      downAt = null;
      if (!st.drag) return;
      st.drag = false;
      const H = stage.clientHeight || 400, cap = H * 0.017;   // per 4 ms step
      let vx = (st.vx || 0) * 0.004, vy = (st.vy || 0) * 0.004;   // per 4 ms step
      st.vx = st.vy = 0;
      const v = Math.hypot(vx, vy);
      if (v > cap) { vx = vx / v * cap; vy = vy / v * cap; }
      // a throw upward or a hard flick pushes it away into the scene
      const vz = Math.max(0, -vy) * 1.6 + Math.max(0, v - cap * 0.5) * 0.6;
      st.px = st.x - vx; st.py = st.y - vy * 0.75; st.pz = st.z - vz;
      kick();
    };
    stage.onpointerup = up; stage.onpointercancel = up;
    st.stop = () => { cancelAnimationFrame(st.raf); st.raf = 0; };
    stage._fling = st;
    draw();
  }

  // A floating Minecraft block: faces = { top, bottom, side, front? } texture paths.
  function block(size, faces, tintTop) {
    const b = document.createElement('div');
    b.className = 'mc-block';
    const half = size / 2;
    const defs = [
      ['front', faces.front || faces.side, `translateZ(${half}px)`],
      ['back', faces.side, `rotateY(180deg) translateZ(${half}px)`],
      ['right', faces.side, `rotateY(90deg) translateZ(${half}px)`],
      ['left', faces.side, `rotateY(-90deg) translateZ(${half}px)`],
      ['top', faces.top || faces.side, `rotateX(90deg) translateZ(${half}px)`],
      ['bottom', faces.bottom || faces.side, `rotateX(-90deg) translateZ(${half}px)`],
    ];
    for (const [name, tex, t] of defs) {
      const f = document.createElement('div');
      f.className = 'mc-face mc-' + name + (name === 'top' && tintTop ? ' tint' : '');
      f.style.width = f.style.height = size + 'px';
      f.style.left = f.style.top = -half + 'px';
      f.style.transform = t;
      f.style.backgroundImage = `url("blocks/${tex}.png")`;
      b.append(f);
    }
    return b;
  }

  return { panorama, player, block, bunnyFromSkin, setScrollYaw: v => { scrollYaw = v; } };
})();
