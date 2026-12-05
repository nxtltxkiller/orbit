'use strict';
// Scroll choreography for every page except Play (scroll-fx.js owns that one): momentum wheel
// scrolling, headings that rise in word by word, content that slides in staggered as it comes
// into view (including lists that load later), cards that lean toward the cursor with a
// spotlight, a scroll progress bar and a green glow that follows the scroll.
(() => {
  const body = document.body;
  const reduced = () => body.classList.contains('reduce-motion');
  const clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v));

  // What slides in, and what tilts. Headings are handled on their own.
  const REVEAL = '.auto-card, .preset, .video-item, .form > *, .mod, .mr-card, .hist, .hud-card, .sk-card, .sk-cape, .section-label, .note, .empty, .mr-empty';
  const TILT = '.preset, .auto-card, .hud-card, .sk-card, .hist, .video-item';

  const glow = document.createElement('div');
  glow.className = 'page-glow';
  glow.setAttribute('aria-hidden', 'true');
  document.querySelector('main').prepend(glow);

  function splitWords(h2) {
    if (h2.dataset.split) return;
    h2.dataset.split = '1';
    h2.setAttribute('aria-label', h2.textContent.trim());
    // Split only the heading's own text: child elements (the live mod counter in "Mods") must survive.
    let i = 0;
    for (const node of [...h2.childNodes]) {
      if (node.nodeType !== Node.TEXT_NODE) continue;
      const words = node.textContent.trim().split(/\s+/).filter(Boolean);
      node.replaceWith(...words.flatMap(w => {
        const outer = document.createElement('span');
        outer.className = 'w';
        outer.setAttribute('aria-hidden', 'true');
        const inner = document.createElement('span');
        inner.textContent = w;
        inner.style.setProperty('--wi', i++);
        outer.append(inner);
        return [outer, ' '];
      }));
    }
  }

  function setup(page) {
    if (page.dataset.fx) return;
    page.dataset.fx = '1';

    // Momentum scrolling: the wheel sets a target and the page eases toward it.
    let target = page.scrollTop, current = target, running = false;
    const max = () => page.scrollHeight - page.clientHeight;
    const step = () => {
      current += (target - current) * 0.12;
      if (Math.abs(target - current) < 0.4) { current = target; running = false; }
      page.scrollTop = current;
      if (running) requestAnimationFrame(step);
    };
    page.addEventListener('wheel', e => {
      if (e.ctrlKey || reduced() || e.target.closest('.log, select, textarea, .sk-owner-list')) return;
      e.preventDefault();
      const d = e.deltaMode === 1 ? e.deltaY * 40 : e.deltaMode === 2 ? e.deltaY * page.clientHeight : e.deltaY;
      if ((d > 0 && target >= max() - 1) || (d < 0 && target <= 0)) { if (!running && window.orbitOverscroll && !e.target.closest('.modal')) window.orbitOverscroll(d); return; }   // settled at the edge first, so a fast scroll never overshoots into the next tab
      target = clamp(target + d, 0, max());
      if (!running) { running = true; current = page.scrollTop; requestAnimationFrame(step); }
    }, { passive: false });
    page.addEventListener('scroll', () => { if (!running) target = current = page.scrollTop; }, { passive: true });

    page.querySelectorAll('.page-head h2, .band-head h2').forEach(splitWords);

    // Slide-ins: staggered among siblings; watches for content that renders later (mod lists, stats).
    const io = new IntersectionObserver(entries => {
      for (const e of entries) {
        if (!e.isIntersecting) continue;
        e.target.classList.add('shown', 'in');
        io.unobserve(e.target);
      }
    }, { root: page, threshold: 0.08 });
    const scan = () => {
      page.querySelectorAll('.band-head:not([data-fx])').forEach(el => { el.dataset.fx = '1'; io.observe(el); });
      let n = 0;
      page.querySelectorAll(REVEAL).forEach(el => {
        if (el.classList.contains('fx-in') || el.closest('.hud-side, .modal')) return;
        el.classList.add('fx-in');
        el.style.setProperty('--fd', ((n++ % 8) * 55) + 'ms');
        io.observe(el);
      });
    };
    let pending = false;
    new MutationObserver(() => { if (!pending) { pending = true; requestAnimationFrame(() => { pending = false; scan(); }); } })
      .observe(page, { childList: true, subtree: true });
    scan();

    // Progress bar and glow follow the scroll.
    let queued = false;
    page.addEventListener('scroll', () => {
      if (queued) return;
      queued = true;
      requestAnimationFrame(() => { queued = false; progress(page); });
    }, { passive: true });

    // Cards lean toward the cursor, with a spotlight where it points.
    let last = null;
    page.addEventListener('pointermove', e => {
      const card = reduced() ? null : e.target.closest(TILT);
      if (card !== last) { if (last) last.style.transform = ''; last = card; }
      if (!card || !card.classList.contains('shown') && card.classList.contains('fx-in')) return;
      const r = card.getBoundingClientRect();
      const x = (e.clientX - r.left) / r.width, y = (e.clientY - r.top) / r.height;
      card.style.setProperty('--mx', (x * 100).toFixed(1) + '%');
      card.style.setProperty('--my', (y * 100).toFixed(1) + '%');
      card.style.transform = `perspective(900px) rotateX(${((0.5 - y) * 7).toFixed(2)}deg) rotateY(${((x - 0.5) * 9).toFixed(2)}deg) translateY(-3px)`;
    });
    page.addEventListener('pointerleave', () => { if (last) last.style.transform = ''; last = null; });
  }

  function progress(page) {
    const max = page.scrollHeight - page.clientHeight;
    body.style.setProperty('--pp', max > 0 ? (page.scrollTop / max).toFixed(4) : '0');
  }

  // Safety net: IntersectionObserver only reports while the window is being painted, so after a
  // tab switch anything already on screen is revealed on a timer too. Content never stays hidden.
  function revealVisible(page) {
    const view = page.getBoundingClientRect();
    page.querySelectorAll('.fx-in:not(.shown), .band-head:not(.in)').forEach(el => {
      const r = el.getBoundingClientRect();
      if (r.height && r.bottom > view.top && r.top < view.bottom) el.classList.add('shown', 'in');
    });
  }

  function activate(tab) {
    if (tab === 'play') return;
    const page = document.getElementById('page-' + tab);
    if (!page) return;
    setup(page);
    progress(page);
    setTimeout(() => revealVisible(page), 700);
  }
  // Sub-tabs (Tune, Mods) swap content without scrolling; check what came into view.
  document.addEventListener('click', e => {
    if (!e.target.closest('.subtabs button')) return;
    const page = e.target.closest('.page');
    if (page && page.dataset.fx) setTimeout(() => revealVisible(page), 700);
  });
  document.addEventListener('orbit:tab', e => activate(e.detail));
  activate(body.dataset.tab);
})();
