"""Film look: puts the rendered subject (cine.py) in front of a painted or computed background, with fire, haze, bokeh, glow and grain-free grading.
grade.py view <f,f> cape.. -> view.png;  grade.py out <dir> [cape..]"""
from paint import *
import paint as _p, glob
def cap(name, f):
    p = f'{R}/{name}/{f:02d}_c.png'; a = cv2.imread(p, cv2.IMREAD_UNCHANGED).astype(np.float32); a /= 65535 if a.max() > 255 else 255; a = cv2.resize(a, (W, H), interpolation=cv2.INTER_CUBIC); a = np.clip(a, 0, 1); al = a[..., 3] if a.shape[2] > 3 else np.ones((H, W), np.float32); return a[..., 2::-1] * al[..., None], al      # PNG keeps the colour apart from the see-through part
HX = {'crimson': '#ff0a1e', 'ocean': '#0a6cff', 'emerald': '#00e06a', 'royal': '#8a1cff', 'ice': '#3cc8ff', 'gold': '#ffb000', 'shadow': '#dfe6ff', 'rose': '#ff2a7a', 'black': '#24242c'}
def tint(c, to, dim=1.):
    """Everything red becomes another colour; highlights, steel and leaves stay."""
    if not to: return c
    gb = np.maximum(c[..., 1], c[..., 2] ); a = np.clip(c[..., 0] - gb, 0, 1); o = c.copy(); o[..., 0] = c[..., 0] - a; t = rgb(to); t = t / max(.35, t.max()); return np.clip(o + a[..., None] * t * (1.0 + .5 * (1 - t.mean())) * dim, 0, 1)
def hue(c, fn, sat=1.):
    h = cv2.cvtColor(np.clip(c, 0, 1).astype(np.float32), cv2.COLOR_RGB2HSV); h[..., 0] = fn(np.where(h[..., 0] > 300, h[..., 0] - 360, h[..., 0])) % 360; h[..., 1] = np.clip(h[..., 1] * sat, 0, 1); return cv2.cvtColor(h, cv2.COLOR_HSV2RGB)
def bok(seed, n, t, cs, r=(.12, .5), k=.5, zone=None):
    """Lights far out of focus."""
    q = np.random.RandomState(seed); o = np.zeros((H, W, 3), np.float32)
    for i in range(n):
        x, z, s = q.uniform(-5.4, 5.4), q.uniform(-8.4, 8.4), q.uniform(*r); ph = q.rand(); b = k * (.45 + .55 * q.rand()) * (.75 + .25 * math.sin(TAU * (t + ph)))
        if zone and np.hypot(x / zone[0], (z - zone[2]) / zone[1]) < 1: continue
        d = np.hypot(U - x - .1 * math.sin(TAU * (t + ph)), V_ - z); m = np.clip((s - d) / .05 + .5, 0, 1) * (.62 + .38 * np.clip(d / s, 0, 1) ** 4); o = screen(o, m[..., None] * rgb(cs[i % len(cs)]) * b)
    return o
def dust(seed, n, t, c, up=1, r0=2.2, k=1.):
    """Glowing specks: sharp ones near, soft ones far."""
    a = sparks(seed, n, t, c, up, r0); b = cv2.GaussianBlur(sparks(seed + 1, n // 3, t, c, up, r0 * 3.2), (0, 0), 5) * 1.6; return screen(a + 0, screen(b, soft(a, 7) * .9)) * k
_bgc = {}
def room(base, *spots, seed=1, smoke=.0, smc='#ffffff'):
    """A dark place: base colour top/bottom, soft lights (x, z, r, colour, strength), a little drifting smoke."""
    key = repr((base, spots, seed, smoke, smc))
    def f(t):
        if key not in _bgc:
            _bgc.clear(); b = sky(base) if isinstance(base, (list, tuple)) else np.tile(rgb(base), (H, W, 1)).astype(np.float32)
            for x, z, r, c, k in spots: d = np.hypot(U - x, (V_ - z) * .8) / r; b = screen(b, col(np.exp(-d * d * 2.2) * k, c))
            _bgc[key] = (b, pnoise(seed, 2, 3, 6) if smoke else None)
        b, s = _bgc[key]
        if s is None: return b
        m = np.clip(drift(s, t * W) * .6 + drift(np.roll(s, 300, 0)[::-1], -t * W) * .6 - .35, 0, 1) ** 1.3 * smoke; return screen(b, col(m * np.clip(1.1 - np.abs(V_) / 9, 0, 1), smc) * (.35 + b * 2.2))
    return f
def edges(c, a, s=2.2, k=3.): L = c.max(-1); return np.clip((L - cv2.GaussianBlur(L, (0, 0), s)) * k, 0, 1) * a + np.clip(a - cv2.GaussianBlur(a, (0, 0), 3), 0, 1) * .8
def rimmed(c1, k=1., then=None):
    """A front that lights every edge of the subject in one colour."""
    def f(o, t, a): e = edges(o * a[..., None], a); o = screen(o, col(np.clip(e * k, 0, 1), c1)); return then(o, t, a) if then else (o, None)
    return f
def blade(h, then):
    """A white edge on the scythe, a glow in its colour round it."""
    def f(o, t, a): e = edges(o * a[..., None], a, 1.6, 4.) * np.clip((V_ - 3.6) / .5, 0, 1); o = screen(o, col(np.clip(e, 0, 1), '#ffffff')); o = screen(o, col(np.clip(cv2.GaussianBlur(e, (0, 0), 9) * 2.4, 0, 1), h)); return then(o, t, a)
    return f
def gild(c, to): m = 1 - np.clip((c.max(-1) - c.min(-1)) / np.maximum(c.max(-1), .05) * 3, 0, 1); return c * (1 - m[..., None]) + c * m[..., None] * rgb(to) * 1.25
# ---------------------------------------------------------------- fire: noise that rises, twice bent
_pn = {}
def pnoise(seed, nx, ny, oct=4):
    """Noise that repeats both ways."""
    k = (seed, nx, ny, oct)
    if k not in _pn:
        r = np.random.RandomState(seed); a = np.zeros((H, W), np.float32); amp = 1.; tot = 0
        for o in range(oct): x, y = nx * 2 ** o, ny * 2 ** o; g = r.rand(y, x).astype(np.float32); g = np.tile(g, (3, 3))[y - 2:2 * y + 2, x - 2:2 * x + 2]; b = cv2.resize(g, (W * (x + 4) // x, H * (y + 4) // y), interpolation=cv2.INTER_CUBIC); ox, oy = 2 * W // x, 2 * H // y; a += amp * b[oy:oy + H, ox:ox + W]; tot += amp; amp *= .55
        _pn[k] = a / tot
    return _pn[k]
FIRE_ = ramp([(0, '#000000'), (.18, '#3a0400'), (.38, '#c41a00'), (.56, '#ff5a00'), (.72, '#ffa01a'), (.86, '#ffe06a'), (1, '#fffbe6')], 512)
def fire(t, cx, z0, h, w, seed=3, k=1., lean=0.):
    """A burning column at cx, from z0 up h, about w to each side. Loops."""
    s = lambda a, up, sx=0: np.roll(np.roll(a, -int(t * up * H), 0), int(sx * W), 1); a, b, c = pnoise(seed, 3, 4, 4), pnoise(seed + 1, 5, 6, 4), pnoise(seed + 2, 9, 9, 3); u = np.clip((V_ - z0) / h, -.2, 1.4); wx = (s(a, 1) - .5) * 5.0 * np.clip(u + .15, 0, 1) + lean * u; x = (U - cx - wx); n1 = s(b, 2); mx = (XX + (s(a, 1, .3) - .5) * 180 * np.clip(u + .2, 0, 1.2)) % W; my = (YY + t * 2 * H) % H; n = cv2.remap(b, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_WRAP); n2 = cv2.remap(c, mx, (YY + t * 3 * H) % H, cv2.INTER_LINEAR, borderMode=cv2.BORDER_WRAP)
    wd = w * (1.05 - .80 * np.clip(u, 0, 1) ** 1.3); d = 1 - (np.abs(x) / np.maximum(wd, .05)) ** 1.7; v = d * 1.0 - np.clip(u, 0, 2) * .55 + (n - .5) * (1.0 + 1.6 * np.clip(u, 0, 1)) + (n2 - .5) * .55; v = np.clip(v * 1.15, 0, 1) * np.clip((V_ - z0 + .6) / .9, 0, 1); return FIRE_[np.clip(v * 511 * k, 0, 511).astype(int)], v
def comp(name, f, n, bg, *, to=None, hu=None, lift=1.0, gam=1.0, sat=1.12, bloom=.55, thr=.62, vig=.55, front=None, behind=None, floor=None, glow=.0, gthr=.55, zoom=1., at=(0, 0), only=None, sil=None, metal=None, dim=1.):
    c, a = cap(name, f); t = f / n
    if zoom != 1 or at != (0, 0): M = np.float32([[zoom, 0, W / 2 * (1 - zoom) - at[0] / 10 * W * zoom], [0, zoom, H / 2 * (1 - zoom) + at[1] / 16 * H * zoom]]); c = cv2.warpAffine(c, M, (W, H), flags=cv2.INTER_CUBIC); a = np.clip(cv2.warpAffine(a, M, (W, H), flags=cv2.INTER_CUBIC), 0, 1); c = np.clip(c, 0, 1)
    c = gild(c, metal) if metal else c; c = np.repeat(c.mean(-1, keepdims=True), 3, -1) * np.array([.92, .96, 1.06], np.float32) if hu == 'silver' else c; hu = None if hu == 'silver' else hu; c = tint(c, to, dim); c = hue(c, hu) if hu else c; c = np.clip(c * lift, 0, 1) ** gam; b = bg(t).astype(np.float32)
    if behind is not None: b = behind(b, t)
    if floor is not None:
        y = int((8 - floor) / 16 * H); fl = np.zeros_like(c); fa = np.zeros_like(a); h = H - y; fl[y:] = c[y - h:y][::-1] if y >= h else 0; fa[y:] = a[y - h:y][::-1]; k = (np.clip(1 - (np.arange(H) - y) / (h * .9), 0, 1) ** 1.5 * .34)[:, None]; fl = cv2.GaussianBlur(fl, (0, 0), 3); b = b * (1 - (fa * k)[..., None]) + fl * (fa * k)[..., None]
    a3 = a[..., None]; o = b * (1 - a3) + c * a3 if False else b * (1 - a3) + c
    sh = np.clip((c.max(-1) - gthr) / (1 - gthr), 0, 1) * a * glow
    if front is not None: o, s2 = front(o, t, a); sh = np.maximum(sh, s2) if s2 is not None else sh
    return finish(o, sat, bloom, thr, vig, sh)
def finish(o, sat=1.1, bloom=.5, thr=.62, vig=.5, sh=None):
    hot = np.clip(o - thr, 0, 1) / (1 - thr); hot = hot * o; o = screen(o, soft(hot, 14) * bloom); o = screen(o, soft(hot, 55) * bloom * .8); g = o @ np.array([.3, .59, .11], np.float32); o = g[..., None] + (o - g[..., None]) * sat; o = o * (1 - vig * np.clip(np.hypot(U / 6.6, V_ / 10.2) - .45, 0, 1) ** 1.6)[..., None]; o = np.clip(o, 0, 1); o = o * .72 + .28 * o * o * (3 - 2 * o); sh = np.zeros((H, W), np.float32) if sh is None else sh; return cv2.resize(o.astype(np.float32), (FW, FH), interpolation=cv2.INTER_AREA), cv2.resize(sh.astype(np.float32), (FW, FH), interpolation=cv2.INTER_AREA)
C = {}
def cape(id, name, n, bg, **k): C[id] = (n, lambda f, a=(name, n, bg), k=k: comp(a[0], f, a[1], a[2], **k))
def light_rays(o, t, x, z, c, k, seed=5): an = np.arctan2(U - x, z - V_); q = pnoise(seed, 6, 2, 3)[H // 2]; r = q[np.clip(((an / 3.2 + .5) * W).astype(int), 0, W - 1)] ** 2.2; r2 = q[::-1][np.clip(((an / 3.2 + .5) * W + 30 * math.sin(TAU * t)).astype(int), 0, W - 1)]; d = np.hypot(U - x, V_ - z); return screen(o, col(np.clip(r * r2 * 3.2, 0, 1) * np.exp(-d / 7.5) * k, c))
D = lambda seed, n, c, up=1, r0=2.2, k=1.: (lambda o, t, a: (screen(o, dust(seed, n, t, c, up, r0, k)), None))
snow = lambda seed, n=46, k=.9: D(seed, n, ['#ffffff', '#dcebff'], 0, 2.6, k)
for k in ('crimson', 'ice', 'gold', 'royal', 'emerald', 'shadow'): h = HX[k]; cape('pack-swords-' + k, 'swords', 40, room('#050508', (0, .4, 6.5, h, .34), (3.6, 5, 4, h, .16), seed=2, smoke=.5, smc=h), to=None if k == 'crimson' else {'emerald': '#00a040', 'shadow': '#3a3a46'}.get(k, h), dim={'emerald': .72, 'shadow': .15, 'royal': .85}.get(k, 1.), zoom=1.14, lift=1.12, gam=1.15, front=rimmed('#ffffff' if k == 'shadow' else {'crimson': '#ff8a7a', 'emerald': '#8affb0', 'royal': '#e0b0ff', 'ice': '#d0f8ff', 'gold': '#fff0a0'}[k], 4.5 if k == 'shadow' else .7, D(3, 20, [h], 1, 1.8, .8)))
cape('serpent', 'serpent', 40, room('#030605', (-1, 0, 6.5, '#00c060', .26), (3.6, 5, 4, '#0affa0', .10), seed=3, smoke=.5, smc='#30ff9a'), zoom=1.12, lift=1.45, glow=.8, gthr=.7, front=D(4, 16, ['#6affb0'], 1, 1.6, .7))
cape('pack-cross-silver', 'cross', 40, room('#060608', (0, 1, 6.5, '#7a86b0', .26), (0, -4, 5, '#ff1a2a', .12), seed=4, smoke=.5), zoom=1.26, lift=.98, gam=1.12, front=D(5, 14, ['#ffb0b0'], 1, 1.6, .6))
for k, h in (('crimson', None), ('ocean', '#0a50ff'), ('royal', '#8a14ff'), ('shadow', '#e8ecff')): cape('pack-rose-' + k, 'rose', 40, room('#040405', (0, 2, 5.5, h or '#ff1428', .22), seed=5, smoke=.45, smc=h or '#ff5a5a'), to=h, zoom=1.72, at=(0, 1.9), lift=1.05 if k != 'shadow' else .42, gam=1.2, front=rimmed({'ocean': '#a8ecff', 'royal': '#e6bcff', 'shadow': '#ffffff'}.get(k, '#ff7a6a'), 1.6 if k != 'shadow' else 7., D(6, 26, [h or '#ff5a5a'], 0, 3.2, .8)))
cape('founder', 'founder', 48, room('#040203', (0, .2, 4.6, '#ff9a1a', .22), seed=6), zoom=1.42, at=(0, .1), lift=1.25, gam=1.15, bloom=.8, front=D(7, 34, ['#ffc84a', '#fff0b8'], 1, 2.))
cape('pack-ceo-gold', 'king', 40, room(['#050404', '#0c0806', '#120c08'], (0, 0, 6.5, '#b06a1a', .34), (-4, 5, 4, '#ff9a2a', .12), seed=7), zoom=1.16, lift=1.45, bloom=.7, front=D(8, 22, ['#ffc86a'], 1, 1.8, .8))
cape('pack-sixseven-gold', 'sixseven', 40, room('#080503', (0, 0, 6.5, '#ff8a0a', .34), seed=8), lift=1.1, gam=1.05, zoom=1.04, bloom=.5, front=lambda o, t, a: (screen(o, dust(9, 30, t, ['#ffd06a'], 1, 2.)), None), behind=lambda b, t: screen(b, bok(9, 16, t, ['#ffb03c', '#ff7a1a', '#ffe0a0'], (.25, .7), .34)))
cape('pack-sixseven-shadow', 'sixsteel', 40, room('#040509', (0, 0, 6.5, '#3a5aff', .32), seed=9), lift=1.05, gam=1.1, zoom=1.04, bloom=.5, behind=lambda b, t: screen(b, bok(10, 16, t, ['#5a7aff', '#a04aff', '#c8dcff'], (.25, .7), .32)))
cape('trapper', 'trapper', 40, room('#070203', (0, 1, 6.5, '#b0000e', .50), (3, -5, 5, '#ff1a1a', .14), seed=10, smoke=.4, smc='#ff3a3a'), lift=1.6, zoom=1.08, glow=1., gthr=.8)
for k in ('shadow', 'crimson', 'emerald', 'royal', 'ice'): h = HX[k]; cape('pack-reaper-' + k, 'reaper', 40, room('#030304', (0, 2.6, 6, h, .30), (0, -6, 6, h, .22), seed=11, smoke=1.5, smc=h), to=h, zoom=1.2, at=(0, .9), lift=1.35, bloom=1., glow=1., gthr=.75, front=blade(h, D(12, 22, [h], 1, 1.8, .8)))
cape('cyber', 'cyber', 48, room('#05030c', (-3, 2, 5, '#ff0a8a', .34), (3.4, 0, 5, '#00b4ff', .32), seed=12), lift=1.3, zoom=1.0, bloom=1., glow=1., gthr=.7, behind=lambda b, t: screen(b, bok(13, 26, t, ['#ff2a9a', '#00c8ff', '#8a3cff', '#ffd0f0'], (.2, .75), .42)))
cape('pack-xmas-snowflake', 'xflake', 40, room(['#020818', '#06245a', '#020818'], (0, 0, 6, '#2a8aff', .5), seed=13), lift=.95, gam=1.1, bloom=.35, behind=lambda b, t: screen(b, bok(14, 22, t, ['#5ab8ff', '#bfe4ff', '#2a6aff'], (.2, .7), .34)), front=snow(15))
cape('frost', 'frost', 40, room(['#01040e', '#041a46', '#01040e'], (0, .4, 6, '#0a6aff', .55), seed=14, smoke=.5, smc='#6ab8ff'), lift=.86, gam=1.15, sat=1.2, bloom=.45, glow=.35, front=D(16, 34, ['#bfe6ff', '#ffffff'], 1, 1.9))
SUN = {'ocean': '#0a46e0', 'royal': '#6a10e0', 'crimson': '#5a0210', 'emerald': '#00803e', 'shadow': '#0c1c4a'}
def disk(b, t, i, h):
    """Enamel inside the ring, deeper to the edge, with fine stars."""
    d = np.hypot(U, V_ - .1) / 4.36; m = np.clip((1 - d) * 40, 0, 1); c = col(np.clip(1.05 - .62 * d ** 2, 0, 1), h); c = screen(c, stars(40 + i, 120, t, 2.2) * .8); return b * (1 - m[..., None]) + c * m[..., None]
for i, (k, h) in enumerate(SUN.items()): cape('pack-celestial-' + k, 'celestial', 48, room(['#030308', '#07070f', '#030308'], (0, 0, 6.8, h, .10), seed=15 + i), lift=1.35, bloom=.8, sat=1.1 if k != 'shadow' else 1., hu=None if k != 'shadow' else 'silver', behind=lambda b, t, i=i, h=h: disk(b, t, i, h), front=D(17, 16, ['#ffd88a'] if k != 'shadow' else ['#ffffff'], 1, 1.7, .7))
cape('pack-centurion-gold', 'helmet', 40, room('#080403', (0, 0, 6.2, '#c83a0a', .42), (0, 5, 5, '#ff7a1a', .16), seed=21, smoke=.9, smc='#ff7a3a'), lift=1.45, zoom=1.24, at=(0, -.4), bloom=.7, front=D(22, 40, ['#ffa03c', '#ff5a1a'], 1, 2.2))
cape('pack-angel-white', 'angel', 40, room(['#0a1226', '#1a2a52', '#0a1024'], (0, 4.4, 6.5, '#ffd890', .75), (0, 0, 6, '#5a8ae0', .35), seed=23, smoke=.6), lift=.86, gam=1.15, zoom=.95, bloom=.6, glow=.35, gthr=.8, behind=lambda b, t: light_rays(b, t, 0, 9, '#ffe2a8', .8), front=D(24, 34, ['#fff0c8'], 1, 2.))
cape('pack-angel-shadow', 'fallen', 40, room('#050102', (0, 3.2, 5, '#ff1a10', .42), seed=25, smoke=.5, smc='#ff4a2a'), lift=.62, zoom=1.02, bloom=1., glow=1., gthr=.75, front=rimmed('#ff5a1a', 5., D(26, 60, ['#ff7a2a', '#ff3a10', '#ffc06a'], 1, 2.4)))
PHH = {'sunset': None, 'crimson': lambda h: h * .62 - 5, 'ocean': lambda h: 226 - h * .85, 'emerald': lambda h: 152 - h * 1.1, 'royal': lambda h: 268 + h}
PHC = {'sunset': '#ff5a0a', 'crimson': '#ff0a1e', 'ocean': '#0a6cff', 'emerald': '#00d868', 'royal': '#a02aff'}
for k, fn in PHH.items(): h = PHC[k]; cape('pack-phoenix-' + k, 'phoenix', 40, room('#040203', (0, 1, 6.6, h, .42), (0, -6, 5, h, .2), seed=27, smoke=.8, smc=h), hu=fn, zoom=1.02, bloom=.6, gam=1.12, lift=1.25, glow=.9, gthr=.45, front=D(28, 70, [h, '#ffffff'], 1, 2.2))
SK = {'ocean': (['#0a2a6a', '#061a4a', '#020a24'], '#dfeaff', '#5a8aff'), 'royal': (['#7a1a8a', '#3a0a6a', '#10042a'], '#ffe0f4', '#d05aff'), 'rose': (['#ffc06a', '#ff5a8a', '#5a1a5a'], '#fffbe4', '#ffb06a')}
def torii(k):
    s, m, h = SK[k]; wl = -4.95
    def sky_(t):
        key = ('torii', k)
        if key not in _bgc: _bgc.clear(); b = sky([(0, s[2]), (.32, s[0]), (.55, s[1]), (1, s[2])]); b = screen(b, col(np.exp(-(np.hypot(U, V_ - 1.2) / 5.2) ** 2 * 1.6) * .75, h)); d = np.clip((3.0 - np.hypot(U, V_ - 1.2)) / .06 + .5, 0, 1); tx = .80 + .20 * fbm(7, 5, 8, 6); b = b * (1 - d[..., None]) + d[..., None] * rgb(m) * tx[..., None]; mt = np.zeros((H, W), np.float32); r = pnoise(31, 4, 2, 5)[100]; y = wl + .4 + 2.1 * r ** 1.6; mt = np.clip((y[None] - V_) / .05 + .5, 0, 1) * (V_ > wl); b = b * (1 - mt[..., None]) + mt[..., None] * (rgb(s[1]) * .45 + rgb(h) * .10); _bgc[key] = b
        return _bgc[key]
    def front(o, t, a):
        y = int((8 - wl) / 16 * H); n = H - y; dep = (np.arange(n) / n)[:, None]; w = pnoise(33, 7, 14, 3); sh = (np.roll(w, int(t * H), 0)[y:] - .5) * (14 + 70 * dep) + 6 * np.sin(np.arange(n)[:, None] / (3 + 10 * dep) + TAU * t * 2) * (.3 + dep); mx = (XX[y:] + sh).astype(np.float32); my = (y - 1 - (np.arange(n)[:, None] * (1.0) + (np.roll(w, -int(t * H), 0)[y:] - .5) * 26 * dep)).astype(np.float32); my = np.broadcast_to(my, mx.shape).copy(); rf = cv2.remap(o, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT); rf = rf * (.78 - .35 * dep[..., None]) * np.array([.80, .88, 1.]); o = o.copy(); o[y:] = rf; ln = np.clip((np.roll(pnoise(34, 5, 40, 2), int(t * H), 0) - .60) * 6, 0, 1) * (V_ < wl) * np.exp(-(U / (1.2 + .5 * (wl - V_))) ** 2); o = screen(o, col(ln * .55, m)); fog = np.clip(drift(fbm(8, 2, 5, 5), t * W) - .32, 0, 1) * np.exp(-((V_ - wl) / 1.3) ** 2) * 1.2; return screen(o, col(fog * .7, h)), None
    cape('pack-toriimoon-' + k, 'torii', 40, sky_, lift=1.45 if k != 'rose' else .30, front=front, bloom=.5, vig=.6)
for k in SK: torii(k)
def behindfire(b, t): v1, m1 = fire(t, 0, -3.4, 11.5, 3.4, 3); v2, m2 = fire(t, -1.9, -3.8, 8., 1.6, 13, lean=-.6); v3, m3 = fire(t, 2.0, -3.8, 8.6, 1.6, 23, lean=.6); return screen(screen(screen(b, v2), v3), v1)
def frontfire(o, t, a):
    v, m = fire(t, 0, .9, 7.4, 2.5, 43, .92); top = np.clip((V_ - .9) / 1.6, 0, 1); o = screen(o, v * top[..., None]); hot = np.exp(-((np.abs(U) - 1.02) / .30) ** 2 - ((V_ + 2.05) / .26) ** 2) * (.8 + .2 * math.sin(TAU * t * 3)); o = screen(o, col(hot, '#ff6a00')); o = screen(o, col(np.exp(-((np.abs(U) - 1.02) / .12) ** 2 - ((V_ + 2.05) / .11) ** 2), '#fff0b0')); e = dust(44, 60, t, ['#ff8a2a', '#ffc85a'], 1, 2.2); return screen(o, e), np.clip(m * top + hot, 0, 1)
cape('inferno', 'inferno', 40, room('#050101', (0, 1, 7, '#c82a00', .40), seed=41), lift=1.5, gam=1.55, behind=behindfire, front=frontfire, bloom=.7, thr=.7)
def match(o, t, a):
    v, m = fire(t, 0, -3.3, 11.2, 3.3, 53); v2, m2 = fire(t, 0, -3.1, 7.0, 1.9, 63); v3, m3 = fire(t, -.9, -3.2, 7.6, 1.5, 73, lean=-.4); v4, m4 = fire(t, .9, -3.2, 8.2, 1.5, 83, lean=.4); fr = np.clip((V_ + 3.35) / .5, 0, 1)[..., None]; o = screen(screen(screen(screen(o, v * fr), v2 * .8 * fr), v3 * fr), v4 * fr); return screen(o, dust(54, 40, t, ['#ff8a2a', '#ffc85a'], 1, 2.)), np.clip(m + m3 + m4, 0, 1)
cape('ember', 'ember', 40, room('#040202', (0, 0, 7, '#b03000', .36), seed=51), lift=1.5, zoom=1.0, front=match, bloom=.7, thr=.7)
cape('sakura', 'sakura', 40, room(['#160812', '#2a0e20', '#0c0510'], (2, 3, 6, '#ff5a9a', .42), (-3, -3, 5, '#ff8ab8', .2), seed=61), lift=1.05, gam=1.1, zoom=1.04, bloom=.4, behind=lambda b, t: screen(b, bok(62, 26, t, ['#ff8ab8', '#ffc0d8', '#ff5a9a'], (.25, .8), .34)))
cape('pack-xmas-candycane', 'candycane', 40, room(['#0a0305', '#2a060c', '#0a0305'], (0, 0, 6.5, '#c8142a', .4), seed=71), lift=1.05, bloom=.35, behind=lambda b, t: screen(b, bok(72, 26, t, ['#ffb03c', '#ff4a3a', '#4ad87a', '#ffe0a0'], (.22, .7), .5)), front=snow(73, 40))
cape('pack-xmas-gingerbread', 'ginger', 40, room(['#0c0503', '#2c1006', '#0c0503'], (0, 0, 6.5, '#d86a1a', .4), seed=74), lift=1.3, bloom=.5, zoom=.96, at=(.35, 0), behind=lambda b, t: screen(b, bok(75, 28, t, ['#ffb03c', '#ff6a3a', '#ffe0a0'], (.22, .7), .5)), front=snow(76, 30, .7))
cape('pack-xmas-ornament', 'ornament', 48, room(['#020a06', '#06281a', '#020a06'], (0, 0, 6.5, '#0a8a4a', .4), seed=77), lift=1.35, zoom=1.22, at=(0, .3), bloom=.5, behind=lambda b, t: screen(b, bok(78, 30, t, ['#ffb03c', '#ff4a3a', '#4ad87a', '#ffe0a0'], (.22, .75), .5)))
cape('pack-xmas-northstar', 'northstar', 40, room(['#02040e', '#081a48', '#02040e'], (0, .6, 6.5, '#2a5ad8', .4), (0, .6, 3.6, '#ffb84a', .55), seed=79), lift=1.9, gam=.85, bloom=.8, glow=.9, gthr=.5, behind=lambda b, t: light_rays(screen(b, stars(80, 110, t, 2.4)), t, 0, .6, '#ffd890', .55), front=D(81, 26, ['#ffe0a0'], 1, 1.8))
cape('pack-xmas-sleigh', 'sleigh', 48, room(['#030814', '#0a2048', '#081430'], (0, 0, 6.5, '#3a7ad8', .42), seed=82), lift=1.3, bloom=.4, zoom=.98, behind=lambda b, t: screen(b, bok(83, 22, t, ['#9ac8ff', '#ffe0a0', '#5a9aff'], (.2, .7), .38)), front=snow(84, 70))
cape('pack-xmas-wreath', 'wreath', 40, room('#020203', seed=85), lift=1.45, bloom=.6, behind=lambda b, t: screen(b, bok(86, 28, t, ['#ffb03c', '#ffd88a', '#ff5a3a'], (.2, .7), .5)), front=snow(87, 40))
cape('pack-xmas-village', 'village', 48, room(['#0a0610', '#26102a', '#0a0610'], (0, 0, 6.5, '#d8542a', .36), seed=88), lift=1.1, zoom=1.14, bloom=.45, glow=.5, gthr=.8, behind=lambda b, t: screen(b, bok(89, 30, t, ['#ffb03c', '#ff6a4a', '#ffe0a0', '#5a9aff'], (.22, .75), .5)))
if __name__ == "__main__": sys.modules["grade"] = sys.modules["__main__"]
from space import *
def layout(pic):
    """One plain black cape, the picture printed on its back (and on both elytra wings): sides, top and lining stay black."""
    S = FW // 10; o = np.zeros((32 * S, 64 * S, 3), np.float32) + .012; o[S:S + FH, S:S + FW] = pic; wg = cv2.resize(pic, (FW, 20 * S), interpolation=cv2.INTER_CUBIC); o[2 * S:22 * S, 36 * S:46 * S] = wg; o[2 * S:22 * S, 24 * S:34 * S] = wg[:, ::-1]; return np.clip(o, 0, 1)
FULL = ('nebula', 'aurora', 'glacier', 'bloodmoon', 'pack-toriimoon', 'pack-fuji', 'pack-eye', 'dragon'); INK = ('serpent', 'jobapp')
def onblack(a, i):
    """The picture runs out into the black cloth, so no frame and no glowing patch shows. Scenes (FULL) fill the back to its edge; objects lose their glow on the way out but keep every bright line; ink is on black already."""
    if i in INK or i.startswith(FULL): return a
    h, w = a.shape[:2]; y, x = np.mgrid[0:h, 0:w]
    d = (np.abs((x + .5) / w * 2 - 1) ** 2.6 + np.abs((y + .5) / h * 2 - 1) ** 2.6) ** (1 / 2.6); e = np.clip((d - .30) / .68, 0, 1); e = e * e * (3 - 2 * e); l = cv2.GaussianBlur(cv2.dilate(a.max(-1), np.ones((5, 5))), (0, 0), 2.2); k = 1 - e * (1 - np.clip((l - .30) / .22, 0, 1))
    return a * k[..., None].astype(np.float32) + .012 * (1 - k[..., None].astype(np.float32))
STILL = {'pack-xmas-newyear': 12, 'lightning': 4}
def jpg(p, a, q): Image.fromarray(np.clip(a * 255 + .5, 0, 255).astype(np.uint8)).save(p, quality=q, subsampling=0, optimize=True)
def make(i, d):
    """<id>.jpg: the whole cape standing still; <id>.live.jpg: its front, every frame, one under the other; <id>.glow.jpg: how much of it shines, half as big."""
    _pn.clear(); _bgc.clear(); _p._noise.clear(); n, fn = C[i]; F = [fn(f) for f in range(n)]; A = [sharp(a, .25) for a, _ in F]; A = [onblack(a, i) for a in A]; jpg(f'{d}/{i}.live.jpg', np.concatenate(A), 86); G = np.concatenate([cv2.resize(np.clip(q, 0, 1), (FW // 2, FH // 2), interpolation=cv2.INTER_AREA) for _, q in F]); g = f'{d}/{i}.glow.jpg'
    if G.max() > .1: jpg(g, G, 80)
    elif os.path.exists(g): os.remove(g)
    jpg(f'{d}/{i}.jpg', layout(A[STILL.get(i, 0)]), 90); return i, n, *(os.path.getsize(f'{d}/{i}{e}.jpg') // 1024 for e in ('', '.live'))
if __name__ == '__main__' and sys.argv[1] == 'out':
    from concurrent.futures import ProcessPoolExecutor; import ctypes; ctypes.windll.kernel32.SetPriorityClass(ctypes.windll.kernel32.GetCurrentProcess(), 0x40); os.makedirs(sys.argv[2], exist_ok=True); ids = sys.argv[3:] or list(C)
    with ProcessPoolExecutor(int(os.environ.get('CORES', 3)), max_tasks_per_child=4) as ex:
        for r in ex.map(make, ids, [sys.argv[2]] * len(ids)): print(*r, flush=True)
if __name__ == '__main__' and sys.argv[1] == 'view':
    fs = sys.argv[2].split(','); ids = sys.argv[3:]; n = len(fs) * len(ids); cols = min(int(os.environ.get('COLS', 8)), n); S = np.full(((n + cols - 1) // cols * 328 + 8, cols * 208 + 8, 3), .24, np.float32)
    for q, (i, f) in enumerate((i, f) for i in ids for f in fs): a, _ = C[i][1](int(f)); y, x = q // cols * 328 + 8, q % cols * 208 + 8; S[y:y + 320, x:x + 200] = sharp(a, .25)
    Image.fromarray((np.clip(S, 0, 1) * 255 + .5).astype(np.uint8)).save(os.environ.get('TO', 'view.png')); print(S.shape)
