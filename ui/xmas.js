'use strict';
// Winter / Christmas look: soft snowfall, snow resting on the panels, a string of warm lights under the top bar.
// On by itself from 1 December to 6 January; the snowflake button in the top bar turns it on or off (remembered).
// Palette stays Orbit's: icy white, warm gold, muted pine and a soft friendly red (asked for, this theme only). The snow sleeps while the window is unfocused
// (you're playing) and with reduced motion.
(() => {
  const d = new Date(), season = (d.getMonth() === 11) || (d.getMonth() === 0 && d.getDate() <= 6);
  const saved = localStorage.getItem('orbit.xmas');
  let on = saved === null ? season : saved === '1';

  // ---- snowfall: one canvas, ~90 flakes, 30 fps, three depth layers
  const cv = document.createElement('canvas');
  cv.id = 'xmasSnow';
  document.body.prepend(cv);
  const g = cv.getContext('2d');
  let W = 0, H = 0, flakes = [], last = 0, raf = 0;
  const size = () => { W = cv.width = innerWidth; H = cv.height = innerHeight; };
  const flake = top => { const z = Math.random(); return { x: Math.random() * W, y: top ? -10 : Math.random() * H, r: 0.8 + z * 2.4, v: 18 + z * 42, s: Math.random() * 6.28, a: 0.35 + z * 0.55 }; };
  function frame(t) {
    raf = requestAnimationFrame(frame);
    if (t - last < 33) return;   // 30 fps is plenty for snow
    const dt = Math.min(0.1, (t - last) / 1000); last = t;
    if (document.body.classList.contains('win-blur') || document.body.classList.contains('reduce-motion')) return;
    g.clearRect(0, 0, W, H);
    for (const f of flakes) {
      f.y += f.v * dt; f.s += dt * (0.6 + f.r * 0.2); f.x += Math.sin(f.s) * 12 * dt;
      if (f.y > H + 6) Object.assign(f, flake(true));
      g.globalAlpha = f.a;
      g.drawImage(sprite, f.x - f.r * 2, f.y - f.r * 2, f.r * 4, f.r * 4);
    }
  }
  // one soft round flake, drawn once and stamped (no per-flake paths or blur)
  const sprite = document.createElement('canvas'); sprite.width = sprite.height = 32;
  { const s = sprite.getContext('2d'), gr = s.createRadialGradient(16, 16, 0, 16, 16, 16);
    gr.addColorStop(0, 'rgba(250,252,255,1)'); gr.addColorStop(0.45, 'rgba(244,248,252,.9)'); gr.addColorStop(1, 'rgba(244,248,252,0)');
    s.fillStyle = gr; s.fillRect(0, 0, 32, 32); }
  function start() { size(); flakes = Array.from({ length: Math.round(Math.min(110, W * H / 14000)) }, () => flake(false)); cancelAnimationFrame(raf); raf = requestAnimationFrame(frame); }
  function stop() { cancelAnimationFrame(raf); g.clearRect(0, 0, W, H); }

  // ---- fairy lights under the top bar (CSS does the twinkle)
  const lights = document.createElement('div');
  lights.id = 'xmasLights';
  for (let i = 0; i < 26; i++) lights.append(Object.assign(document.createElement('i'), { style: `--d:${(i * 0.37) % 2.2}s` }));
  document.body.append(lights);

  // ---- a Christmas tree with gifts on the Play page, beside your skin
  const TREE = `<svg viewBox="0 0 140 210" aria-hidden="true">
    <defs>
      <linearGradient id="xp1" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#5E9277"/><stop offset="1" stop-color="#3C6853"/></linearGradient>
      <linearGradient id="xp2" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#56886E"/><stop offset="1" stop-color="#355E4A"/></linearGradient>
      <radialGradient id="xst"><stop offset="0" stop-color="#FFF4D0"/><stop offset=".55" stop-color="#F3DFA2"/><stop offset="1" stop-color="#F3DFA2" stop-opacity="0"/></radialGradient>
    </defs>
    <rect x="62" y="150" width="16" height="22" rx="2" fill="#6B4F3A"/>
    <path d="M70 92 L118 156 Q70 166 22 156 Z" fill="url(#xp2)"/>
    <path d="M22 156 Q34 149 46 156 T70 156 T94 156 T118 156 Q70 166 22 156Z" fill="#EEF3F7"/>
    <path d="M70 58 L108 118 Q70 128 32 118 Z" fill="url(#xp1)"/>
    <path d="M32 118 Q42 112 51 118 T70 118 T89 118 T108 118 Q70 128 32 118Z" fill="#F2F6F9"/>
    <path d="M70 26 L97 80 Q70 89 43 80 Z" fill="url(#xp1)"/>
    <path d="M43 80 Q52 74 61 80 T79 80 T97 80 Q70 89 43 80Z" fill="#F4F7FA"/>
    <path d="M48 104 Q70 112 96 98 M40 140 Q70 150 104 134" stroke="#F3DFA2" stroke-width="1.4" fill="none" opacity=".75"/>
    <g class="xo">
      <circle cx="58" cy="70" r="3.4" fill="#E58E8A"/><circle cx="82" cy="66" r="3" fill="#F3DFA2"/>
      <circle cx="50" cy="100" r="3.6" fill="#DDEBF2"/><circle cx="74" cy="104" r="3.6" fill="#E58E8A"/><circle cx="92" cy="96" r="3.2" fill="#F3DFA2"/>
      <circle cx="40" cy="138" r="3.8" fill="#F3DFA2"/><circle cx="62" cy="144" r="3.8" fill="#DDEBF2"/><circle cx="86" cy="140" r="4" fill="#E58E8A"/><circle cx="104" cy="134" r="3.4" fill="#DDEBF2"/>
    </g>
    <circle class="xs-glow" cx="70" cy="24" r="13" fill="url(#xst)" opacity=".55"/>
    <path d="M70 13 L73.2 20.6 81.4 21.2 75.1 26.4 77.1 34.4 70 30 62.9 34.4 64.9 26.4 58.6 21.2 66.8 20.6Z" fill="#F6E4AE" stroke="#FFF6DA" stroke-width=".8"/>
    <rect x="16" y="168" width="34" height="28" rx="3" fill="#D97F7B"/><rect x="30" y="168" width="6" height="28" fill="#F4F7FA"/><rect x="16" y="177" width="34" height="5" fill="#F4F7FA"/>
    <path d="M33 168 q-8 -9 -12 -3 q4 5 12 3 q8 -9 12 -3 q-4 5 -12 3" fill="#F4F7FA"/>
    <rect x="86" y="174" width="40" height="22" rx="3" fill="#4E7F66"/><rect x="102" y="174" width="6" height="22" fill="#F3DFA2"/><rect x="86" y="182" width="40" height="5" fill="#F3DFA2"/>
    <rect x="54" y="180" width="26" height="16" rx="2.5" fill="#DDEBF2"/><rect x="64" y="180" width="5" height="16" fill="#E58E8A"/>
    <ellipse cx="70" cy="200" rx="64" ry="7" fill="#F2F6F9" opacity=".9"/>
  </svg>`;
  const tree = document.createElement('div');
  tree.className = 'xmas-tree';
  tree.innerHTML = TREE;
  (document.querySelector('#page-play .home-center') || document.getElementById('page-play') || document.body).append(tree);

  // ---- toggle button next to Party
  const btn = document.createElement('button');
  btn.className = 'xmas-btn'; btn.title = 'Winter theme'; btn.setAttribute('aria-label', 'Winter theme');
  btn.innerHTML = '<svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><path d="M12 2v20M4.2 6.5l15.6 9M4.2 17.5l15.6-9M9.5 3.5 12 6l2.5-2.5M9.5 20.5 12 18l2.5 2.5M3 9.7l3.4.9-.9 3.4M21 14.3l-3.4-.9.9-3.4M3 14.3l3.4-.9-.9-3.4M21 9.7l-3.4.9.9 3.4"/></svg>';
  const dock = document.getElementById('partyDock');
  dock.parentElement.insertBefore(btn, dock);
  btn.addEventListener('click', () => { on = !on; localStorage.setItem('orbit.xmas', on ? '1' : '0'); apply(); });

  function apply() {
    document.body.classList.toggle('xmas', on);
    btn.classList.toggle('active', on);
    if (on) start(); else stop();
  }
  addEventListener('resize', () => { if (on) start(); });
  apply();
})();
