'use strict';
// Scroll choreography for the Play page: momentum scrolling, the hero flying apart,
// the camera diving into the world, split-text reveals, count-ups, a pinned sideways
// server gallery, floating Minecraft blocks, cursor-tilt cards, and a filling wordmark.
(() => {
  const page = document.getElementById('page-play');
  const body = document.body;
  const reduced = () => body.classList.contains('reduce-motion'); // Orbit setting (Tune > Launcher)
  const clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v));

  // ------------------------------------------------ momentum scrolling (wheel -> eased scrollTop)
  const smooth = (() => {
    let target = page.scrollTop, current = target, running = false;
    const max = () => page.scrollHeight - page.clientHeight;
    const step = () => {
      current += (target - current) * 0.1;
      if (Math.abs(target - current) < 0.4) { current = target; running = false; }
      page.scrollTop = current;
      if (running) requestAnimationFrame(step);
    };
    const go = () => { if (!running) { running = true; current = page.scrollTop; requestAnimationFrame(step); } };
    {
      page.addEventListener('wheel', e => {
        if (e.ctrlKey || reduced()) return;
        e.preventDefault();
        const d = e.deltaMode === 1 ? e.deltaY * 40 : e.deltaMode === 2 ? e.deltaY * page.clientHeight : e.deltaY;
        target = clamp(target + d, 0, max());
        go();
      }, { passive: false });
    }
    // Keyboard, scrollbar drags and anchor jumps move the page directly; follow them.
    page.addEventListener('scroll', () => { if (!running) target = current = page.scrollTop; }, { passive: true });
    return { to(y) { target = clamp(y, 0, max()); if (reduced()) page.scrollTop = target; else go(); } };
  })();
  document.getElementById('scrollHint').addEventListener('click', () => smooth.to(page.clientHeight - 60));

  // ------------------------------------------------ hero title: one span per letter, each flies its own way
  const title = document.querySelector('.title');
  const chars = [...title.textContent.trim()];
  title.setAttribute('aria-label', title.textContent.trim());
  title.replaceChildren(...chars.map((c, i) => {
    const s = document.createElement('span');
    s.className = 'ch';
    s.textContent = c;
    s.setAttribute('aria-hidden', 'true');
    const off = i - (chars.length - 1) / 2;
    s.style.setProperty('--dx', Math.round(off * 110));
    s.style.setProperty('--dy', Math.round(-140 - Math.abs(off) * 50 - (i % 2) * 70));
    s.style.setProperty('--r', Math.round(off * 16 + (i % 2 ? 8 : -8)));
    return s;
  }));

  // ------------------------------------------------ section headings rise in word by word
  for (const h2 of page.querySelectorAll('.band-head h2')) {
    const words = h2.textContent.trim().split(/\s+/);
    h2.replaceChildren(...words.flatMap((w, i) => {
      const outer = document.createElement('span');
      outer.className = 'w';
      const inner = document.createElement('span');
      inner.textContent = w;
      inner.style.setProperty('--wi', i);
      outer.append(inner);
      return i < words.length - 1 ? [outer, ' '] : [outer];
    }));
  }

  // ------------------------------------------------ things that play once when they come into view
  function countUp(el) {
    const m = /^(-?\d+(?:\.\d+)?)(.*)$/.exec(el.textContent.trim());
    if (!m || reduced()) return;
    const to = parseFloat(m[1]), suffix = m[2], dec = (m[1].split('.')[1] || '').length;
    const t0 = performance.now();
    const tick = now => {
      const p = clamp((now - t0) / 1400);
      const eased = p === 1 ? 1 : 1 - Math.pow(2, -10 * p);
      el.textContent = (to * eased).toFixed(dec) + suffix;
      if (p < 1) requestAnimationFrame(tick);
    };
    requestAnimationFrame(tick);
  }
  const io = new IntersectionObserver(entries => {
    for (const e of entries) {
      if (!e.isIntersecting) continue;
      e.target.classList.add('in');
      if (e.target.classList.contains('count')) countUp(e.target);
      io.unobserve(e.target);
    }
  }, { root: page, threshold: 0.35 });
  page.querySelectorAll('.band-head, .count, .versus, #chart').forEach(el => io.observe(el));

  // ------------------------------------------------ servers: the section pins and the cards slide sideways
  const hband = document.getElementById('serversBand');
  const track = document.getElementById('serverGrid');
  let hExtra = 0;
  function layoutH() {
    hExtra = Math.max(0, track.offsetWidth - (hband.clientWidth - 80));
    hband.style.height = page.clientHeight + hExtra + 'px';
    frame();
  }
  new ResizeObserver(layoutH).observe(track);

  // ------------------------------------------------ floating blocks between the sections
  const BLOCKS = {
    grass: [{ top: 'grass_block_top', side: 'grass_block_side', bottom: 'dirt' }, true],
    diamond: [{ side: 'diamond_block' }],
    tnt: [{ top: 'tnt_top', side: 'tnt_side', bottom: 'tnt_bottom' }],
    table: [{ top: 'crafting_table_top', front: 'crafting_table_front', side: 'crafting_table_side', bottom: 'oak_planks' }],
    gold: [{ side: 'gold_block' }],
    emerald: [{ side: 'emerald_block' }],
    ore: [{ side: 'diamond_ore' }],
    obsidian: [{ side: 'obsidian' }],
  };
  // [band index, x %, offset from the band's top (px), size, block, parallax speed, far?]
  const SPOTS = [
    [0, 90, 40, 78, 'diamond', 0.35], [0, 3, 320, 46, 'grass', 0.2, true],
    [1, 93, 60, 60, 'table', 0.3], [1, 1, 260, 40, 'gold', 0.5, true],
    [2, 90, 20, 50, 'tnt', 0.4], [3, 4, 30, 70, 'grass', 0.25],
    [3, 88, 360, 44, 'emerald', 0.45, true], [4, 92, 120, 56, 'ore', 0.3], [4, 2, 520, 38, 'obsidian', 0.4, true],
  ];
  const layer = document.createElement('div');
  layer.className = 'floaters';
  layer.setAttribute('aria-hidden', 'true');
  page.prepend(layer);
  const bands = page.querySelectorAll('.band');
  const floaters = SPOTS.filter(s => bands[s[0]]).map(([bi, x, off, size, kind, speed, far], i) => {
    const wrap = document.createElement('div');
    wrap.className = 'floater' + (far ? ' far' : '');
    wrap.style.left = x + '%';
    wrap.style.width = wrap.style.height = size + 'px';
    const cube = OrbitScene.block(size, ...BLOCKS[kind]);
    wrap.append(cube);
    layer.append(wrap);
    return { wrap, cube, band: bands[bi], off, speed, rx: -20 + i * 23, ry: 30 + i * 41, vx: 0.04 + (i % 3) * 0.02, vy: 0.07 + (i % 4) * 0.025 };
  });

  // ------------------------------------------------ everything scroll-linked, once per frame
  const mega = document.getElementById('mega');
  function frame() {
    const y = page.scrollTop, vh = page.clientHeight, max = page.scrollHeight - vh;
    if (!vh) return;   // Play is hidden (another tab): 0/0 would make every model's angle NaN and freeze it
    const sp = clamp(y / (vh * 0.8));
    body.style.setProperty('--sp', sp.toFixed(4));
    body.style.setProperty('--prog', max > 0 ? (y / max).toFixed(4) : '0');
    body.classList.toggle('scrolled', sp > 0.55);
    OrbitScene.setScrollYaw(sp * 200);

    const hp = clamp((y - hband.offsetTop) / Math.max(1, hband.offsetHeight - vh));
    track.style.transform = `translate3d(${(-hp * hExtra).toFixed(1)}px, 0, 0)`;

    for (const f of floaters) {
      const top = f.band.offsetTop + f.off;
      const d = y + vh / 2 - top;
      f.wrap.style.top = top + 'px';
      f.wrap.style.transform = `translate3d(0, ${(-d * f.speed).toFixed(1)}px, 0)`;
      f.cube.style.transform = `rotateX(${(f.rx + y * f.vx).toFixed(1)}deg) rotateY(${(f.ry + y * f.vy).toFixed(1)}deg)`;
    }

    const mt = mega.offsetTop, mh = mega.offsetHeight;
    mega.style.setProperty('--mf', (clamp((y + vh - mt - mh * 0.2) / (mh * 1.1)) * 100).toFixed(1) + '%');
  }
  let queued = false;
  page.addEventListener('scroll', () => {
    if (queued) return;
    queued = true;
    requestAnimationFrame(() => { queued = false; frame(); });
  }, { passive: true });
  new MutationObserver(() => { if (body.dataset.tab === 'play') layoutH(); }).observe(body, { attributes: true, attributeFilter: ['data-tab'] });
  window.addEventListener('resize', layoutH);

  // ------------------------------------------------ cards lean toward the cursor, with a soft spotlight
  {
    const TILT = '.stat, .server, .mr-card, .tile, .world';
    let last = null;
    const reset = c => { c.style.transform = ''; };
    page.addEventListener('pointermove', e => {
      const card = reduced() ? null : e.target.closest(TILT);
      if (card !== last) { if (last) reset(last); last = card; }
      if (!card) return;
      const r = card.getBoundingClientRect();
      const x = (e.clientX - r.left) / r.width, yy = (e.clientY - r.top) / r.height;
      card.style.setProperty('--mx', (x * 100).toFixed(1) + '%');
      card.style.setProperty('--my', (yy * 100).toFixed(1) + '%');
      card.style.transform = `perspective(900px) rotateX(${((0.5 - yy) * 7).toFixed(2)}deg) rotateY(${((x - 0.5) * 9).toFixed(2)}deg) translateY(-3px)`;
    });
    page.addEventListener('pointerleave', () => { if (last) reset(last); last = null; });
  }

  layoutH();
})();
