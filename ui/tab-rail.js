'use strict';
// Every tab sits on one sideways rail: switching tabs slides the old page out and the new one in from
// the side you're moving toward, the world camera turns with it, and the new page's blocks arrive staggered.
// Horizontal swipes (trackpad) and Shift+wheel move to the next or previous tab.
(() => {
  const body = document.body;
  const reduced = () => body.classList.contains('reduce-motion');
  const tabs = () => [...document.querySelectorAll('.tab[data-tab]')];
  const idxOf = name => tabs().findIndex(t => t.dataset.tab === name);
  let last = body.dataset.tab || 'play', yaw = 0, yawTarget = 0, raf = 0, lock = 0;

  const turn = () => {
    yaw += (yawTarget - yaw) * (reduced() ? 1 : 0.07);
    body.style.setProperty('--tab-yaw', yaw.toFixed(3) + 'deg');
    raf = Math.abs(yawTarget - yaw) > 0.02 ? requestAnimationFrame(turn) : 0;
  };

  document.addEventListener('orbit:tab', e => {
    const name = e.detail, from = last;
    if (name === from) return;
    last = name;
    const dir = idxOf(name) >= idxOf(from) ? 1 : -1;
    yawTarget = idxOf(name) * 24;
    if (!raf) raf = requestAnimationFrame(turn);
    if (reduced()) return;
    const inPage = document.getElementById('page-' + name), outPage = document.getElementById('page-' + from);
    body.style.setProperty('--slide-dir', dir);
    if (outPage) {
      outPage.classList.remove('slide-in'); outPage.classList.add('leaving');
      clearTimeout(outPage._t); outPage._t = setTimeout(() => outPage.classList.remove('leaving'), 460);
    }
    if (inPage) {
      clearTimeout(inPage._t); inPage.classList.remove('leaving', 'slide-in'); void inPage.offsetWidth; inPage.classList.add('slide-in');
      // stagger the page's top-level blocks (the Play page's rail handles its own)
      const kids = name === 'play' ? [] : [...inPage.children].filter(k => k.offsetParent !== null).slice(0, 10);
      kids.forEach((k, i) => { k.style.setProperty('--si', i); k.classList.remove('stagger'); void k.offsetWidth; k.classList.add('stagger'); });
      inPage._t = setTimeout(() => { inPage.classList.remove('slide-in'); kids.forEach(k => k.classList.remove('stagger')); }, 1200);
    }
  });

  // scrolling past a page's end (or start) carries on sideways into the next (or previous) tab
  const strip = () => tabs().filter(t => !t.closest('#navMoreMenu'));
  window.orbitTabStep = dir => {
    if (performance.now() < lock || document.querySelector('.modal:not(.hidden)')) return false;
    const list = strip(), i = list.findIndex(t => t.dataset.tab === body.dataset.tab), next = list[i + dir];
    if (i < 0 || !next) return false;
    lock = performance.now() + 900;
    next.click();
    return true;
  };
  let push = 0, pushAt = 0;
  window.orbitOverscroll = d => {   // called with the wheel delta that could not scroll the page any further
    const now = performance.now();
    if (now - pushAt > 450 || Math.sign(d) !== Math.sign(push)) push = 0;
    push += d; pushAt = now;
    const release = () => { push = 0; body.style.setProperty('--edge-pull', '0'); setTimeout(() => { if (!push) body.classList.remove('pulling'); }, 360); };
    body.classList.add('pulling');
    body.style.setProperty('--edge-pull', Math.max(-1, Math.min(1, push / 520)).toFixed(3));
    clearTimeout(window.orbitOverscroll.t);
    window.orbitOverscroll.t = setTimeout(release, 450);
    if (Math.abs(push) > 520) { release(); window.orbitTabStep(Math.sign(d)); }
  };

  // horizontal swipe / Shift+wheel -> neighbouring tab
  document.addEventListener('wheel', e => {
    const dx = e.shiftKey ? e.deltaY : e.deltaX;
    if (e.ctrlKey || Math.abs(dx) < 30 || (!e.shiftKey && Math.abs(e.deltaX) < Math.abs(e.deltaY) * 1.5)) return;
    if (e.target instanceof Element && e.target.closest('input, textarea, select, .log, [data-hscroll]')) return;
    if (document.querySelector('.modal:not(.hidden)') || performance.now() < lock) return;
    const list = tabs().filter(t => !t.closest('#navMoreMenu')), i = list.findIndex(t => t.dataset.tab === body.dataset.tab);
    const next = list[i + Math.sign(dx)];
    if (i < 0 || !next) return;
    lock = performance.now() + 700;
    next.click();
  }, { passive: true });

  yawTarget = yaw = Math.max(0, idxOf(last)) * 24;
  body.style.setProperty('--tab-yaw', yaw + 'deg');
})();
