'use strict';
// Play page: the home, then ONE move right to Explore, which scrolls down. The world camera turns on the way.
// Explore has a sticky section index (scroll-spy) and a giant backdrop word for the section you're reading.
// Loaded after scroll-fx.js; its wheel handler is bypassed (capture phase) and page.scrollTop stays 0.
(() => {
  const page = document.getElementById('page-play');
  const body = document.body;
  const reduced = () => body.classList.contains('reduce-motion');
  const make = (tag, cls) => { const e = document.createElement(tag); if (cls) e.className = cls; return e; };

  // track: [home][explore]
  const track = make('div', 'rail-track');
  const kids = [...page.children].filter(el => !el.matches('#lunarBanner, .floaters'));
  const hero = kids.find(el => el.classList.contains('hero'));
  const more = make('section', 'rail-more');
  const index = make('nav', 'more-index'); index.setAttribute('aria-label', 'Sections');
  const word = make('div', 'more-word'); word.setAttribute('aria-hidden', 'true');
  const content = make('div', 'more-body');
  for (const el of kids) if (el !== hero) content.append(el);
  more.append(word, index, content);
  track.append(hero, more);
  page.append(track);
  page.classList.add('rail');

  const label = b => ((b.querySelector('.kicker') || {}).textContent || '').trim();
  const bands = () => [...content.querySelectorAll(':scope > .band')].filter(b => !b.classList.contains('hidden') && label(b));

  // section index
  let spy = null;
  function drawIndex() {
    const back = make('button', 'mi mi-home'); back.type = 'button'; back.textContent = '← Home'; back.onclick = () => go(0);
    index.replaceChildren(back, ...bands().map((b, i) => {
      const a = make('button', 'mi' + (b === spy ? ' on' : ''));
      a.type = 'button';
      a.append(Object.assign(make('span', 'mi-n'), { textContent: String(i + 1).padStart(2, '0') }), Object.assign(make('span', 'mi-t'), { textContent: label(b) }));
      a.onclick = () => content.scrollTo({ top: b.offsetTop - 40, behavior: reduced() ? 'auto' : 'smooth' });
      return a;
    }));
  }
  function setSpy(b) {
    if (!b || b === spy) return;
    spy = b;
    const w = label(b).split(' ').pop().toUpperCase();
    word.textContent = w; word.style.setProperty('--len', Math.max(5, w.length));
    word.classList.remove('in'); void word.offsetWidth; word.classList.add('in');
    for (const a of index.querySelectorAll('.mi-t')) a.parentElement.classList.toggle('on', a.textContent === label(b));
  }
  content.addEventListener('scroll', () => {
    const y = content.scrollTop + content.clientHeight * 0.35;
    let cur = bands()[0];
    for (const b of bands()) if (b.offsetTop <= y) cur = b;
    setSpy(cur);
    for (const el of content.querySelectorAll('.band-head:not(.in), .count:not(.in), #chart:not(.in), .versus:not(.in)')) if (el.getBoundingClientRect().top < innerHeight * .9) el.classList.add('in', 'shown');
  }, { passive: true });

  // bottom pill: Home / Explore
  const dots = make('nav', 'rail-dots'); dots.setAttribute('aria-label', 'Play page');
  page.append(dots);
  let idx = 0, yaw = 0, yawTarget = 0, yawRaf = 0, lockUntil = 0;
  const drawDots = () => dots.replaceChildren(...['Home', 'Explore →'].map((t, i) => {
    const b = make('button', i === idx ? 'on' : ''); b.type = 'button'; b.textContent = t; b.onclick = () => go(i); return b;
  }));

  // the move right: track slides, the camera turns, the world softens
  const turn = () => {
    yaw += (yawTarget - yaw) * (reduced() ? 1 : 0.06);
    body.style.setProperty('--rail-yaw', yaw.toFixed(3) + 'deg');
    yawRaf = Math.abs(yawTarget - yaw) > 0.02 ? requestAnimationFrame(turn) : 0;
  };
  function go(i) {
    idx = Math.max(0, Math.min(1, i));
    track.style.transform = `translate3d(${-idx * 100}%, 0, 0)`;
    body.classList.toggle('rail-away', idx === 1);
    yawTarget = idx * 70;
    if (!yawRaf) yawRaf = requestAnimationFrame(turn);
    hero.toggleAttribute('inert', idx === 1); more.toggleAttribute('inert', idx === 0);
    more.classList.toggle('arrived', idx === 1);
    if (idx === 1) content.querySelectorAll('.band-head, .count, .versus, #chart, .reveal').forEach(el => { if (el.getBoundingClientRect().top < innerHeight * 2) el.classList.add('in', 'shown'); });
    drawDots();
    lockUntil = performance.now() + (reduced() ? 150 : 800);
  }

  // momentum scrolling for Explore (the wheel sets a target, the list eases toward it)
  const sm = { target: 0, cur: 0, run: false, max: () => content.scrollHeight - content.clientHeight,
    by(d) { this.target = Math.max(0, Math.min(this.max(), this.target + d)); if (reduced()) { content.scrollTop = this.target; return; } if (!this.run) { this.run = true; this.cur = content.scrollTop; requestAnimationFrame(smStep); } } };
  const smStep = () => {
    sm.cur += (sm.target - sm.cur) * 0.12;
    if (Math.abs(sm.target - sm.cur) < 0.4) { sm.cur = sm.target; sm.run = false; }
    content.scrollTop = sm.cur;
    if (sm.run) requestAnimationFrame(smStep);
  };
  content.addEventListener('scroll', () => { if (!sm.run) sm.target = sm.cur = content.scrollTop; }, { passive: true });

  // wheel: down on home -> right; inside Explore it scrolls down natively; up at its top -> back left
  page.addEventListener('wheel', e => {
    if (e.ctrlKey) return;
    e.stopPropagation();
    const d = e.deltaMode === 1 ? e.deltaY * 40 : e.deltaMode === 2 ? e.deltaY * page.clientHeight : e.deltaY;
    e.preventDefault();
    if (idx === 1 && !(d < 0 && sm.target <= 0)) {
      if (performance.now() < lockUntil) return;
      if (d > 0 && sm.target >= sm.max() - 1) { if (!sm.run && window.orbitOverscroll) window.orbitOverscroll(d); return; }   // past the end: on to the next tab
      sm.by(d);   // eased, like every other page
      return;
    }
    if (!d || performance.now() < lockUntil || Math.abs(d) < 4) return;   // trackpad momentum
    if (idx === 0 && d > 0) go(1);
    else if (idx === 1 && d < 0) go(0);
    else if (idx === 0 && d < 0 && window.orbitOverscroll) window.orbitOverscroll(d);   // up on the home: back to the previous tab
  }, { capture: true, passive: false });

  document.addEventListener('keydown', e => {
    const t = e.target instanceof Element ? e.target : body;
    if (body.dataset.tab !== 'play' || t.closest('input, textarea, select, [contenteditable]') || document.querySelector('.modal:not(.hidden)')) return;
    if (e.key === 'ArrowRight' && idx === 0) { e.preventDefault(); go(1); }
    else if ((e.key === 'ArrowLeft' || e.key === 'Escape') && idx === 1) { e.preventDefault(); go(0); }
  });

  // jump to a section from anywhere: window.orbitRail.to(element)
  window.orbitRail = {
    to: el => { const b = el.closest('.band'); go(1); if (b) setTimeout(() => content.scrollTo({ top: b.offsetTop - 40, behavior: reduced() ? 'auto' : 'smooth' }), reduced() ? 0 : 500); },
    home: () => go(0),
  };
  const shown = new MutationObserver(drawIndex);   // bands shown/hidden later
  for (const b of content.children) shown.observe(b, { attributes: true, attributeFilter: ['class'] });
  drawIndex();
  setSpy(bands()[0]);
  go(0);
})();
