# Sky and space, computed: a lensed black hole, lit planets with rings, a cratered moon, a nebula, an aurora over water, a storm, fireworks.
import sys
import grade as _g
from grade import *
from grade import _bgc, _pn
def once(key, fn):
    if key not in _bgc: _bgc.clear(); _bgc[key] = fn()
    return _bgc[key]
def once2(key, fn):
    if key not in _pn: _pn[key] = fn()
    return _pn[key]
def samp(tex, u, v): return cv2.remap(tex, np.mod(u, 1).astype(np.float32) * (tex.shape[1] - 1), np.clip(v, 0, 1).astype(np.float32) * (tex.shape[0] - 1), cv2.INTER_LINEAR, borderMode=cv2.BORDER_WRAP)
# ---------------------------------------------------------------- black hole: light bent by gravity, traced once
def trace():
    p = f'{R}/hole.npz'
    if os.path.exists(p): return np.load(p)['a']
    w, h = 480, 768; y, x = np.mgrid[0:h, 0:w].astype(np.float32); u = (x + .5) / w * 2 - 1; v = 1 - (y + .5) / h * 2; inc = math.radians(9.5); roll = math.radians(-13); cam = np.array([0, -26 * math.cos(inc), 26 * math.sin(inc)]); f = -cam / np.linalg.norm(cam); r_ = np.array([1., 0, 0]); up = np.cross(r_, f); s = .235; uu, vv = u * math.cos(roll) + v * 1.6 * math.sin(roll), -u * math.sin(roll) + v * 1.6 * math.cos(roll); d = f + (uu * s)[..., None] * r_ + (vv * s)[..., None] * up; d /= np.linalg.norm(d, axis=-1, keepdims=True); P = np.broadcast_to(cam, d.shape).astype(np.float64).copy(); V = d.astype(np.float64); h2 = (np.cross(P, V) ** 2).sum(-1); hit = np.zeros((h, w, 3, 2), np.float32); cnt = np.zeros((h, w), int); dead = np.zeros((h, w), bool)
    for i in range(900):
        r = np.sqrt((P ** 2).sum(-1)); dead |= r < 1.02; go = ~dead & ((r < 32)); dt = np.clip(.09 * r, .02, .5) * go; A = -1.5 * h2[..., None] * P / (r ** 5)[..., None]; V = V + A * dt[..., None] * .5; Q = P + V * dt[..., None]; rq = np.sqrt((Q ** 2).sum(-1)); A2 = -1.5 * h2[..., None] * Q / np.maximum(rq, .5)[..., None] ** 5; V = V + A2 * dt[..., None] * .5
        c = go & (np.sign(P[..., 2]) != np.sign(Q[..., 2])); k = P[..., 2] / (P[..., 2] - Q[..., 2] + 1e-12); X = P + (Q - P) * k[..., None]; rr = np.hypot(X[..., 0], X[..., 1]); c &= (rr > 2.4) & (rr < 9.5) & (cnt < 3); j = np.nonzero(c); hit[j[0], j[1], cnt[c]] = np.stack([rr[c], np.arctan2(X[..., 1], X[..., 0])[c]], -1); cnt[c] += 1; P = Q
    a = np.concatenate([hit.reshape(h, w, 6), dead[..., None], (np.arctan2(V[..., 0], -V[..., 1]) * 0 + V[..., 0])[..., None], V[..., 2][..., None]], -1).astype(np.float32); np.savez_compressed(p, a=a); return a
HOT_ = ramp([(0, '#000000'), (.12, '#2a0500'), (.34, '#a81e00'), (.56, '#ff6a0a'), (.76, '#ffb84a'), (.90, '#ffe8b0'), (1, '#ffffff')], 512)
def hole(f, n=48):
    t = f / n; a = once('hole', lambda: cv2.resize(trace(), (W, H), interpolation=cv2.INTER_NEAREST) if False else np.stack([cv2.resize(trace()[..., k], (W, H), interpolation=cv2.INTER_NEAREST) for k in range(9)], -1)); lum = np.zeros((H, W), np.float32); tx = pnoise(71, 3, 26, 4); ty = pnoise(72, 5, 40, 3)
    for k in (2, 1, 0):
        r, p = a[..., 2 * k], a[..., 2 * k + 1]; m = r > 0; q = p / TAU; s1 = samp(tx, q * 2 + t * 2, (r - 2.4) / 7.1); s2 = samp(ty, q * 3 + t * 1, (r - 2.4) / 7.1); fr = np.clip((r - 2.4) / .5, 0, 1) * np.clip((9.5 - r) / 4.2, 0, 1) ** 1.3; dop = (1 + .62 * np.cos(p + math.pi)) ** 1.6; e = fr * (3.0 / np.maximum(r, 1)) ** 1.35 * (.35 + 1.5 * (s1 * .6 + s2 * .4) ** 1.6 * 1.6) * dop; lum = np.where(m, lum * (.45 if k else .35) + e, lum)
    st = stars(73, 150, t, 2.0) * (1 - np.clip(lum * 4, 0, 1))[..., None] * (1 - a[..., 6:7]); o = HOT_[np.clip(cv2.GaussianBlur(lum, (0, 0), 1.2) * 330, 0, 511).astype(int)]; o = screen(o, st); return finish(o, 1.1, 1.0, .5, .35, np.clip(lum * 1.2, 0, 1))
C['void'] = (48, hole)
# ---------------------------------------------------------------- planets
def ball_(cx, cz, r): x, z = (U - cx) / r, (V_ - cz) / r; q = x * x + z * z; y = np.sqrt(np.clip(1 - q, 0, 1)); return x, y, z, np.clip((1 - np.sqrt(q)) * r / .045 + .5, 0, 1)
def giant_tex(seed, cols):
    w, h = 1024, 512; a, b, c = (cv2.resize(pnoise(seed + i, nx, ny, 5), (w, h)) for i, nx, ny in ((0, 3, 5), (1, 6, 14), (2, 2, 3))); yy = np.linspace(0, 1, h)[:, None]; xx = np.arange(w)[None]; r = np.random.RandomState(seed); pr = np.interp(np.linspace(0, 1, 400), np.linspace(0, 1, 26), r.rand(26)); v = yy + (a - .5) * .075 + (b - .5) * .030; m = np.interp(v, np.linspace(0, 1, 400), pr) + (b - .5) * .35 + (c - .5) * .25
    for k in range(3): x0, y0 = r.randint(100, 900), r.uniform(.3, .7); d = np.hypot((xx - x0) / 90., (yy - y0) / .055); m = m + .55 * np.exp(-(d - .75) ** 2 * 6) * (d < 2) - .35 * np.exp(-d ** 2 * 3)
    m = (m - m.min()) / (m.max() - m.min()); return ramp(cols)[np.clip(m * 255, 0, 255).astype(int)].astype(np.float32)
SUNV = np.array([-.62, .56, .55]); SUNV = SUNV / np.linalg.norm(SUNV)      # x right, y to the eye, z up
def planet(f, n, seed, cols, atm, ringc, neb, tilt=-22, incl=17, R_=2.72, moon=False):
    t = f / n; key = ('pl', seed, cols[0])
    def mk():
        tex = giant_tex(seed, cols); q = np.interp(np.linspace(0, 1, 600), np.linspace(0, 1, 60), np.random.RandomState(seed + 5).rand(60)); q = np.clip(.25 + .9 * q, 0, 1); q[250:285] *= .05; q[:10] = 0; q[-14:] = 0; b = np.zeros((H, W, 3), np.float32) + .004; x, y, z, m = ball_(0, .3, R_); ct, st = math.cos(math.radians(tilt)), math.sin(math.radians(tilt)); ci, si = math.cos(math.radians(incl)), math.sin(math.radians(incl)); return tex, q.astype(np.float32), b, x, y, z, m, ct, st, ci, si
    tex, rp, b, x, y, z, m, ct, st, ci, si = once(key, mk); o = screen(b, stars(seed + 3, 120, t, 2.0))
    def frame_(X, Y, Z): X2, Z2 = X * ct - Z * st, X * st + Z * ct; return X2, Y * ci + Z2 * si, -Y * si + Z2 * ci         # into the planet's own axes
    px, py, pz = frame_(x, y, z); lon = np.arctan2(px, py) / TAU + t; lat = np.arcsin(np.clip(pz, -1, 1)) / math.pi + .5; al = samp(tex, lon, 1 - lat); L = np.array(frame_(*[np.float32(q) for q in SUNV])); nl = x * SUNV[0] + y * SUNV[1] + z * SUNV[2]; lit = np.clip(nl * 1.15 + .06, 0, 1) ** .8
    k = np.where(np.abs(L[2]) > 1e-3, -pz / L[2], -1); hx, hy = px + L[0] * k, py + L[1] * k; hr = np.hypot(hx, hy); sh = np.where((k > 0) & (hr > 1.28) & (hr < 2.05), np.interp(hr, np.linspace(1.28, 2.05, 600), rp), 0); lit = lit * (1 - .72 * sh); body = al * lit[..., None] * 1.25 + al * .012; fr = (1 - y) ** 2.6; body = screen(body, col(np.clip(fr * np.clip(nl + .35, 0, 1) * 1.5 + (1 - y) ** 4.5 * .60, 0, 1), atm)); out = np.clip((np.hypot(x, z) - 1) * R_, 0, 9); o = screen(o, col(np.exp(-out / .32) * (1 - m) * np.clip(.5 + .8 * (x * SUNV[0] + z * SUNV[2]) / np.maximum(.4, np.hypot(x, z)), 0, 1) * .7, atm))
    # the ring: where each ray meets its plane
    Xr, Zr = x * ct - z * st, x * st + z * ct; Yr = Zr * ci / si; Px, Py = Xr, Yr * ci + Zr * si; rr = np.hypot(Px, Py); ra = np.interp(rr, np.linspace(1.28, 2.05, 600), rp) * ((rr > 1.28) & (rr < 2.05)); pr = Px * L[0] + Py * L[1]; per = np.sqrt(np.clip(rr ** 2 - pr ** 2, 0, None)) if abs(L[2]) < 1e-6 else np.sqrt(np.clip(rr ** 2 - pr ** 2, 0, None)); shad = np.where(pr < 0, np.clip((per - .97) / .05, 0, 1), 1); rc = rgb(ringc) * (.34 + .95 * shad)[..., None] * (.72 + .28 * np.interp(rr, np.linspace(1.28, 2.05, 600), np.roll(rp, 9)))[..., None]; near = (Yr > np.where(m > .5, y, -9)); bk = np.clip(ra, 0, 1)[..., None]; bk = cv2.GaussianBlur(bk, (0, 0), 1.)[..., None]
    fr_ = bk * near[..., None]; ba = bk * (~near)[..., None]; o = o * (1 - ba) + rc * ba; o = o * (1 - m[..., None]) + body * m[..., None]; o = o * (1 - fr_) + rc * fr_
    if moon:
        a = TAU * t; mx, my, mz = 4.2 * math.cos(a), math.sin(a), .3 + 1.15 * math.sin(a) + 2.3; x2, y2, z2, m2 = ball_(mx, mz, .42); l2 = np.clip(x2 * SUNV[0] + y2 * SUNV[1] + z2 * SUNV[2], 0, 1) ** .8; g = .62 + .38 * pnoise(5, 9, 14, 4); m2 = m2 * (1 if my > 0 else 1 - m); o = o * (1 - m2[..., None]) + (l2 * g)[..., None] * np.array([.92, .90, .88]) * m2[..., None]
    return finish(o, 1.15, .6, .7, .4)
_nb = {}
def nebula_img(seed, cs, k=1., big=False):
    """Clouds bent twice by their own noise, lit in three colours, cut by dark dust."""
    a, b, c, d = pnoise(seed, 2, 3, 6), pnoise(seed + 1, 2, 3, 6), pnoise(seed + 2, 3, 4, 6), pnoise(seed + 3, 2, 2, 6); w1 = cv2.remap(b, (XX + (a - .5) * 420).astype(np.float32) % W, (YY + (c - .5) * 420).astype(np.float32) % H, cv2.INTER_LINEAR); w2 = cv2.remap(c, (XX + (w1 - .5) * 460).astype(np.float32) % W, (YY + (a - .5) * 460).astype(np.float32) % H, cv2.INTER_LINEAR); w3 = cv2.remap(d, (XX + (w2 - .5) * 380).astype(np.float32) % W, (YY + (w1 - .5) * 380).astype(np.float32) % H, cv2.INTER_LINEAR); f = lambda q, lo, p: np.clip((q - lo) / (1 - lo) * 1.7, 0, 1) ** p; o = np.zeros((H, W, 3), np.float32); o = screen(o, col(f(w1, .36, 1.5) * k, cs[0])); o = screen(o, col(f(w2, .42, 1.6) * k, cs[1])); o = screen(o, col(f(w1 * w2 * 1.9, .42, 1.8) * k * 1.1, cs[2])); du = np.clip((w3 - .50) * 4.2, 0, 1); return np.clip(o * (1 - .82 * du)[..., None], 0, 1)
PC = {'royal': (['#1a0440', '#5a18b8', '#a050f0', '#e0b0ff', '#f8e8ff', '#7a28d0'], '#c07aff', '#d8b8f0', ('#3a10a0', '#a01a90', '#ff8ad8')), 'ocean': (['#03123c', '#0a4ab0', '#2a90e8', '#8ad8ff', '#e8fbff', '#0a60c8'], '#6ac0ff', '#b8d4ec', ('#0a2a90', '#0a7aa8', '#8ae8ff')), 'crimson': (['#2a0204', '#8a0a0c', '#d83018', '#ff8a4a', '#ffd8a8', '#a8140c'], '#ff7a4a', '#e8b898', ('#8a0838', '#b80a2a', '#ff3a5a')), 'emerald': (['#02201a', '#0a6a48', '#2ab878', '#9af0b0', '#f0ffe0', '#0a8a58'], '#7affb8', '#c0e0c0', ('#032a30', '#04383a', '#0a5a58')), 'gold': (['#3a1602', '#a85a0c', '#e8a02a', '#ffd87a', '#fff6d8', '#c87a14'], '#ffd07a', '#f0d8a0', ('#101a60', '#3a1470', '#5a4ab0'))}
for i, (k, v) in enumerate(PC.items()): C['pack-planet-' + k] = (48, lambda f, i=i, v=v: planet(f, 48, 100 + i * 7, *v))
C['orbit'] = (48, lambda f: planet(f, 48, 160, ['#1a0830', '#b03a5a', '#ff8a4a', '#ffd89a', '#fff4e0', '#d85a4a', '#7a2a6a'], '#ffa07a', '#b8d8ff', ('#1a2a9a', '#6a1aa0', '#5ad0ff'), tilt=24, incl=15, R_=2.6))
C['nebula'] = (48, lambda f: nebula(f / 48))
def nebula(t):
    b = once('neb', lambda: nebula_img(204, ('#0a2aa0', '#a80f5a', '#d8604a'), .50)); dx, dy = 9 * math.cos(TAU * t), 9 * math.sin(TAU * t); M = np.float32([[1.05, 0, -16 + dx], [0, 1.05, -26 + dy]]); o = cv2.warpAffine(b, M, (W, H), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT); pu = .9 + .1 * math.sin(TAU * t); o = np.clip(o * 1.1 * pu, 0, 1) ** 1.15; o = screen(o, stars(205, 260, t, 1.6)); o = screen(o, stars(206, 26, t, 4.2, ('#ffffff', '#ffd8b0', '#b0d8ff')))
    x, y, z, m = ball_(0, -.1, 3.15); L = np.array([.80, -.28, .52]); nl = np.clip(x * L[0] + y * L[1] + z * L[2], 0, 1); tex = samp(once2('nt', lambda: giant_tex(77, ['#1a0a30', '#5a2a7a', '#c87ab0', '#ffd0c0', '#8a4a9a'])), np.arctan2(x, y) / TAU + t, .5 - np.arcsin(np.clip(z, -1, 1)) / math.pi); bd = tex * (nl ** .7)[..., None] * 1.7 + np.array([.010, .006, .022]); bd = screen(bd, col(np.clip((1 - y) ** 2.4 * np.clip(x * L[0] + z * L[2] + .25, 0, 1) * 1.9 + (1 - y) ** 5 * .55, 0, 1), '#ff5ad0')); tl, ic = math.radians(-20), math.radians(13); X, Z = x * math.cos(tl) - z * math.sin(tl), x * math.sin(tl) + z * math.cos(tl); Y = Z / math.tan(ic); rr = np.hypot(X, Y); rg = np.interp(rr, np.linspace(1.35, 2.0, 200), np.clip(.35 + .8 * np.interp(np.linspace(0, 1, 200), np.linspace(0, 1, 24), np.random.RandomState(4).rand(24)), 0, 1)) * (rr > 1.35) * (rr < 2.0); rg = cv2.GaussianBlur(rg.astype(np.float32), (0, 0), 1.); fr = (Y > np.where(m > .5, y, -9)); rc = np.array([1., .80, .88]) * (.40 + .6 * np.clip(X * .6 + .6, 0, 1))[..., None]; k1, k2 = (rg * ~fr)[..., None], (rg * fr)[..., None]; o = o * (1 - k1) + rc * k1; o = o * (1 - m[..., None]) + bd * m[..., None]; o = o * (1 - k2) + rc * k2
    for x, z, s, c in ((-3.1, 5.2, .55, '#fff4e0'), (3.4, -5.0, .4, '#cfe6ff')): q = s * (.85 + .15 * math.sin(TAU * (t * 2 + x))); d = np.hypot(U - x, V_ - z); g = np.exp(-(d / (.16 * q)) ** 2) + .55 * np.exp(-d / (.45 * q)); sp = np.exp(-np.abs(U - x) / (1.2 * q)) * np.exp(-((V_ - z) / .035) ** 2) + np.exp(-np.abs(V_ - z) / (1.2 * q)) * np.exp(-((U - x) / .035) ** 2); o = screen(o, col(np.clip(g + sp * .9, 0, 1), c))
    return finish(o, 1.2, .8, .62, .35, np.clip(o.max(-1) - .45, 0, 1))
# ---------------------------------------------------------------- the moon, face on
def moonmap(seed=3, n=520):
    r = np.random.RandomState(seed); s = 900; y, x = np.mgrid[0:s, 0:s].astype(np.float32); x, y = x / s * 2 - 1, y / s * 2 - 1; q = x * x + y * y; z = np.sqrt(np.clip(1 - q, 1e-4, 1)); hgt = np.zeros((s, s), np.float32); alb = np.zeros((s, s), np.float32); big = cv2.resize(pnoise(seed, 2, 3, 6), (s, s)); fine = cv2.resize(pnoise(seed + 1, 12, 18, 5), (s, s))
    for i in range(n):
        a = r.normal(size=3); a /= np.linalg.norm(a); a[2] = abs(a[2]); R_ = .008 + .085 * r.rand() ** 7; d = np.sqrt((x - a[0]) ** 2 + (y - a[1]) ** 2 + (z - a[2]) ** 2) / R_; hgt += R_ * np.where(d < 1, -.24 * (1 - d ** 2), 0) + R_ * .085 * np.exp(-((d - 1.02) / .17) ** 2)
        if R_ > .05: ang = np.arctan2(y - a[1], x - a[0]); alb += .22 * np.exp(-d / 3.2) * (np.sin(ang * 13 + i) * .5 + .5) ** 3 * (d > .9)
    hgt += (fine - .5) * .022; gx, gy = np.gradient(hgt, axis=1) * s / 2, np.gradient(hgt, axis=0) * s / 2; nx, ny, nz = x - gx * z * .9, y - gy * z * .9, z; ln = np.sqrt(nx ** 2 + ny ** 2 + nz ** 2); mare = np.clip((big - .47) * 3.6, 0, 1); al = .84 - .46 * mare + alb + (fine - .5) * .25; return nx / ln, ny / ln, nz / ln, np.clip(al, .1, 1.2), (np.sqrt(q) < 1).astype(np.float32)
def moon(cx, cz, r, sun=(-.55, -.45, .72), cs=('#2a0204', '#c81a10', '#ff8a4a'), seed=3):
    nx, ny, nz, al, m = moonmap(seed); s_ = np.array(sun) / np.linalg.norm(sun); l = np.clip(nx * s_[0] + ny * s_[1] + nz * s_[2], 0, 1) ** .85 * al; k = int(r * 2 / 10 * W); l = cv2.resize(l * m, (k, k), interpolation=cv2.INTER_AREA); x, z = (U - cx) / r, (V_ - cz) / r; o = np.zeros((H, W), np.float32); x0, y0 = int((cx - r + 5) / 10 * W), int((8 - cz - r) / 16 * H); a = np.zeros((H, W), np.float32); X1, Y1 = max(0, x0), max(0, y0); X2, Y2 = min(W, x0 + k), min(H, y0 + k); o[Y1:Y2, X1:X2] = l[Y1 - y0:Y2 - y0, X1 - x0:X2 - x0]; a = np.clip((1 - np.hypot(x, z)) * r / .05 + .5, 0, 1); return ramp([(0, cs[0]), (.45, cs[1]), (1, cs[2])])[np.clip(o * 255, 0, 255).astype(int)].astype(np.float32), a
def branch(seed, p, a, L, w, out, dep=0):
    r = np.random.RandomState(seed); pts = [p]; n = 7
    for i in range(n): a += r.normal(0, .16); p = (p[0] + math.cos(a) * L / n, p[1] + math.sin(a) * L / n); pts.append(p)
    out.append((pts, w))
    if dep < 4:
        for k in range(r.randint(2, 4)): i = r.randint(2, n + 1); branch(seed * 7 + k + 1, pts[i], a + r.choice([-1, 1]) * r.uniform(.35, .95), L * r.uniform(.45, .7), w * (1 - .55 * i / n) * .72, out, dep + 1)
def twigs(m, segs):
    for pts, w in segs:
        for i in range(len(pts) - 1): u = i / (len(pts) - 1); q = w * (1 - .6 * u); a, b = pts[i], pts[i + 1]; cv2.line(m, (int((a[0] + 5) / 10 * W * 16), int((8 - a[1]) / 16 * H * 16)), (int((b[0] + 5) / 10 * W * 16), int((8 - b[1]) / 16 * H * 16)), 1., max(1, int(round(q * 64))), cv2.LINE_AA, 4)
def poly(m, p, v=1.): cv2.fillPoly(m, [np.round(np.array([[(x + 5) / 10 * W * 16, (8 - z) / 16 * H * 16] for x, z in p])).astype(np.int32)], v, cv2.LINE_AA, 4)
def curve(p, n=8):
    out = []; N_ = len(p)
    for i in range(N_):
        a, b, c, d = (p[(i + q) % N_] for q in (-1, 0, 1, 2)); Q = [np.array(q[:2], float) for q in (a, b, c, d)]; Q[0] = Q[1] if len(b) > 2 else Q[0]; Q[3] = Q[2] if len(c) > 2 else Q[3]
        for j in range(n): t = j / n; out.append(.5 * (2 * Q[1] + (Q[2] - Q[0]) * t + (2 * Q[0] - 5 * Q[1] + 4 * Q[2] - Q[3]) * t * t + (3 * Q[1] - Q[0] - 3 * Q[2] + Q[3]) * t ** 3))
    return out
RAVEN = [(-1.18, .52, 1), (-.78, .70), (-.52, .92), (-.20, .90), (.02, .66), (.30, .42), (.72, .12), (1.10, -.22), (1.62, -.72), (1.78, -1.02, 1), (1.36, -.90), (.98, -.70), (.62, -.60), (.30, -.62), (.22, -.98, 1), (.12, -.62), (-.02, -.62), (-.08, -1.0, 1), (-.18, -.58), (-.48, -.36), (-.66, .02), (-.72, .36), (-.82, .44)]
def bat(x, z, s, f): return [(x + s * a, z + s * (b + f * abs(a) ** 1.3 * .55)) for a, b in ((-1.9, .55), (-1.45, .20), (-1.15, .02), (-.85, .06), (-.55, -.18), (-.30, -.10), (0, -.42), (.30, -.10), (.55, -.18), (.85, .06), (1.15, .02), (1.45, .20), (1.9, .55), (1.2, .58), (.55, .42), (.22, .30), (.16, .56), (.05, .38), (-.05, .38), (-.16, .56), (-.22, .30), (-.55, .42), (-1.2, .58))]
def bloodmoon(f, n=48):
    t = f / n
    def mk():
        m, a = moon(0, 1.5, 3.95); s = np.zeros((H, W), np.float32); seg = []; branch(11, (5.6, -4.2), math.radians(168), 5.4, .44, seg); branch(23, (5.4, 7.4), math.radians(222), 4.0, .26, seg); branch(5, (-5.6, -5.8), math.radians(35), 3.4, .24, seg); twigs(s, seg); poly(s, curve([(x * 1.75 - .30, z * 1.75 - 1.02, *q) for x, z, *q in RAVEN])); seg = []; branch(17, (-5.6, -2.9), math.radians(8), 7.4, .40, seg); twigs(s, seg); return m, a, s, pnoise(301, 2, 5, 6), pnoise(302, 3, 7, 5)
    m, a, s, c1, c2 = once('blood', mk); b = room(['#050001', '#180204', '#2a0508'], (0, 1.5, 7.5, '#d8140a', .62))(t) if False else screen(sky(['#040001', '#140203', '#260407']), col(np.exp(-(np.hypot(U, V_ - 1.5) / 5.6) ** 2 * 1.4) * .75, '#e01808')); o = b * (1 - a[..., None]) + m * a[..., None] * 1.12
    cl = np.clip((drift(c1, t * W) * .6 + drift(c2, -t * W) * .5 - .50) * 4.2, 0, 1) * (.25 + .75 * np.exp(-((V_ + 1.0) / 3.2) ** 2)); o = o * (1 - .80 * cl[..., None]) + cl[..., None] * np.array([.115, .012, .012]) * (1 + 1.6 * np.exp(-(np.hypot(U, V_ - 1.5) / 4.4) ** 2))[..., None]
    k = s.copy()
    for i, (x0, z0, sz, ph) in enumerate(((-3.2, 4.6, .72, 0.), (1.7, 3.5, .52, .37), (-1.2, .6, .38, .7))): u = (t + ph) % 1; poly(k, bat(-6.6 + 13.2 * u, z0 + .7 * math.sin(TAU * u * 1.5 + i), sz, .5 + .9 * math.sin(TAU * t * 6 + i * 2)))
    o = o * (1 - k[..., None]) + k[..., None] * np.array([.008, .002, .003]); e = np.clip(k - cv2.GaussianBlur(np.roll(k, 3, 0), (0, 0), 3), 0, 1); o = screen(o, col(e * .55 * np.clip(1.3 - np.hypot(U, V_ - 1.5) / 5, 0, 1), '#ff4a2a')); mi = np.clip(drift(c1, t * W) * .7 + drift(c2, -t * W) * .5 - .30, 0, 1) * np.clip((-2.6 - V_) / 3.4, 0, 1); o = screen(o, col(np.clip(mi * 1.5, 0, 1), '#c8180c')); return finish(screen(o, dust(303, 26, t, ['#ff5a2a'], 1, 1.8, .8)), 1.12, .65, .5, .45, a * (1 - k) * .4)
C['bloodmoon'] = (48, bloodmoon)
import shapes as _l
# ---------------------------------------------------------------- the northern lights over a lake
def aurora(f, n=48):
    t = f / n; wl = -4.9
    def mk():
        r1, r2 = pnoise(401, 4, 2, 6)[40], pnoise(402, 3, 2, 6)[300]; pk = np.minimum(np.abs(U - .7) * .95, 9); mt_ = wl + 3.7 - pk + (np.interp((U + 5) / 10, np.arange(W) / W, r1) - .5) * .9; m1 = np.clip((mt_ - V_) / .05 + .5, 0, 1) * (V_ > wl); X_ = U - .7; st = np.where(X_ < .10 * np.sin(V_ * 3), brush(435, math.radians(47), 34), brush(436, math.radians(-46), 34)); sd = np.where(X_ < .10 * np.sin(V_ * 3), 1., .42); cap_ = np.clip((1.25 + 2.3 * (st - .36) + .35 * np.sin(X_ * 6) - (mt_.max() - V_)) / .14 + .5, 0, 1); sn = np.clip(cap_ * sd * (.75 + .5 * st) + (1 - cap_) * np.clip(st - .52, 0, 1) * .9 * sd, 0, 1); near = np.zeros((H, W), np.float32)
        pass
        return m1, sn, near, [pnoise(410 + i, 4, 2, 4)[100 + 90 * i] for i in range(3)], pnoise(415, 26, 2, 3)[50], pnoise(416, 60, 2, 2)[90]
    m1, sn, near, wv, ry, ry2 = once('aur', mk); o = screen(sky([(0, '#02060f'), (.45, '#04122a'), (1, '#01030c')]), stars(404, 170, t, 1.7)); au = np.zeros((H, W, 3), np.float32); I0 = np.zeros((H, W), np.float32)
    for i, (z0, am, hgt, k, sp) in enumerate(((.2, 2.0, 5.6, 1., 1), (2.7, 1.6, 4.4, .75, -1), (-1.7, 1.2, 3.6, .75, 1))):
        x = np.arange(W) / W; w = np.interp((x * .8 + .1 * i + .03 * math.sin(TAU * t + i)) % 1, x, wv[i]); w2 = np.interp((x + .02 * math.sin(TAU * t * 1 + 2 + i)) % 1, x, wv[(i + 1) % 3]); zb = z0 + (w - .5) * am * 2.6 + .25 * np.sin(x * 7 + TAU * t + i); rays = .45 + .85 * np.interp((x + sp * t * .5 + (w - .5) * .1) % 1, x, ry * .6 + np.roll(ry, W // 2) * .4) * (.55 + .9 * np.interp((x * 1. - sp * t * .5) % 1, x, ry2 * .5 + np.roll(ry2, W // 2) * .5)); H_ = hgt * (.55 + .9 * w2); d = V_ - zb[None]; e = np.where(d > 0, np.exp(-d / (H_[None] * .42)), np.exp(-(d / .20) ** 2)); I = e * rays[None] ** 1.4 * (.42 + .95 * w2)[None] * k * 1.55; u = np.clip(d / H_[None], 0, 1); I0 += I; c = np.stack([np.interp(u, [0, .18, .5, 1], v) for v in ([.25, .10, .45, .75], [1., .95, .35, .08], [.55, .62, .85, .75])], -1); au = screen(au, np.clip(I[..., None] * c, 0, 1))
    o = screen(o, au); mt = np.stack([.02 + .62 * sn, .05 + .74 * sn, .09 + .80 * sn], -1) + soft(au, 60) * .22 * (.35 + sn[..., None]); o = o * (1 - m1[..., None]) + mt * m1[..., None]; o = o * (1 - near[..., None]) + near[..., None] * np.array([.004, .012, .018]); y = int((8 - wl) / 16 * H); nn = H - y; dep = (np.arange(nn) / nn)[:, None]; wv_ = pnoise(33, 7, 14, 3); sh = (np.roll(wv_, int(t * H), 0)[y:] - .5) * (10 + 46 * dep); my = np.broadcast_to(y - 1 - np.arange(nn)[:, None] * 1.25 - (np.roll(wv_, -int(t * H), 0)[y:] - .5) * 20 * dep, sh.shape); o[y:] = cv2.remap(o, (XX[y:] + sh).astype(np.float32), my.astype(np.float32), cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT) * (1.0 - .30 * dep[..., None]) * np.array([.9, 1.05, 1.15]) + np.array([.0, .035, .05]); return finish(o, 1.2, .55, .55, .3, np.clip(au.max(-1) * 1.1 - .15, 0, 1) * (1 - np.maximum(m1, near)) * (V_ > wl))
C['aurora'] = (48, aurora)
# ---------------------------------------------------------------- the storm
def bolt_path(seed, a, b, rough=.22):
    r = np.random.RandomState(seed); P = [np.array(a, float), np.array(b, float)]
    for i in range(7): Q = [P[0]]; [Q.extend([(p + q) / 2 + np.array([(q - p)[1], -(q - p)[0]]) * r.normal(0, rough), q]) for p, q in zip(P, P[1:])]; P = Q
    return P
def bolt_img(seed, a, b, wd=1., ro=.22):
    m = np.zeros((H, W), np.float32); r = np.random.RandomState(seed + 1); P = bolt_path(seed, a, b, ro); px = lambda p: (int((p[0] + 5) / 10 * W * 16), int((8 - p[1]) / 16 * H * 16))
    for i in range(len(P) - 1): cv2.line(m, px(P[i]), px(P[i + 1]), 1., int((7 if i < len(P) * .7 else 5) * wd), cv2.LINE_AA, 4)
    for k in range(9):
        i = r.randint(8, int(len(P) * .8)); s = r.choice([-1, 1]); L = r.uniform(1.2, 3.6); q = P[i] + np.array([s * L * r.uniform(.5, .95), -L]); B = bolt_path(seed + 20 + k, P[i], q, .24)
        for j in range(len(B) - 1): cv2.line(m, px(B[j]), px(B[j + 1]), .8, max(1, int(3 * (1 - j / len(B)) + .6)), cv2.LINE_AA, 4)
    return m
FL = {0: 0, 2: 1., 3: .5, 4: 1., 5: .8, 6: .6, 7: .42, 8: .3, 9: .2, 10: .12, 11: .06}; FL2 = {24: .9, 25: .4, 26: 1., 27: .7, 28: .5, 29: .34, 30: .22, 31: .12, 32: .06}
def storm(f, n=48):
    t = f / n; A, B, c1, c2, hl = once('storm', lambda: (bolt_img(9, (.5, 5.2), (-.1, -5.7), 3.4, .13), bolt_img(35, (-1.4, 5.0), (.5, -5.6), 2.6, .15), pnoise(501, 2, 3, 6), pnoise(502, 3, 5, 6), pnoise(503, 5, 2, 5)[70])); a, b = FL.get(f, 0), FL2.get(f, 0); w = cv2.remap(drift(c1, t * W), (XX + (drift(c2, t * W) - .5) * 190).astype(np.float32) % W, YY, cv2.INTER_LINEAR, borderMode=cv2.BORDER_WRAP); bl = cv2.GaussianBlur(w, (0, 0), 7); lt = np.clip((w - np.roll(bl, 12, 0)) * 3.2 + .42, 0, 1); den = np.clip((w - .30) * 2.6, 0, 1) * np.clip((V_ + 1.5) / 5, 0, 1) + np.clip((V_ - 3) / 4, 0, 1) * .6; den = np.clip(den, 0, 1); base = sky([(0, '#04071a'), (.35, '#0a0a2a'), (.7, '#07061c'), (1, '#03020c')]); fa = np.exp(-(np.hypot(U - .2, (V_ - 3.8) * .9) / 4.2) ** 2); fb = np.exp(-(np.hypot(U + 1.0, (V_ - 4.2) * .9) / 3.8) ** 2); amb = .16; L = amb + a * fa * 1.5 + b * fb * 1.5; cl = lt[..., None] * (np.array([.36, .30, .72]) * amb * 3.0 + (a * fa * 1.35 + b * fb * 1.35)[..., None] * np.array([.80, .78, 1.])); o = base * (1 + 1.6 * (a + b)) ; o = o * (1 - den[..., None]) + np.clip(cl, 0, 1) * den[..., None]
    for m, k in ((A, a), (B, b)):
        if k: vis = m * (1 - .85 * np.clip(den * 1.2 - .2, 0, 1) * (V_ > 2.4)); o = screen(o, vis[..., None] * k * 1.2); o = screen(o, col(np.clip(cv2.GaussianBlur(vis, (0, 0), 5) * 2.2, 0, 1) * k, '#a8a0ff')); o = screen(o, col(np.clip(soft(vis, 26) * 6.5, 0, 1) * k, '#6a5aff'))
    g = np.clip((-5.6 + 1.0 * (hl[None] - .4) - V_) / .05 + .5, 0, 1); o = o * (1 - g[..., None]) + g[..., None] * (np.array([.010, .009, .022]) + (a + b) * .03); r = np.random.RandomState(5); rn = np.zeros((H, W), np.float32)
    for i in range(150): x, u, L_ = r.uniform(-5.5, 6.5), (r.rand() + t * r.choice([3, 4])) % 1, r.uniform(.5, 1.1); z = 8.5 - 17 * u; x_ = x - .10 * (8.5 - z); cv2.line(rn, (int((x_ + 5) / 10 * W), int((8 - z) / 16 * H)), (int((x_ - .10 * L_ + 5) / 10 * W), int((8 - z + L_) / 16 * H)), r.uniform(.12, .4), 1, cv2.LINE_AA)
    o = screen(o, col(rn * (.55 + .9 * (a + b)), '#c0c8ff')); return finish(o, 1.15, .6, .7, .45, np.clip(A * a + B * b, 0, 1))
C['lightning'] = (48, storm)
# ---------------------------------------------------------------- new year
BS = [(0., 2.3, 6.2, .10, '#ffa41a', '#fff2c8', 190), (.3, 2.0, 5.8, .43, '#ff2a7a', '#ffc8e0', 170), (-.3, 2.5, 6.0, .77, '#2a8aff', '#d0f0ff', 180)]
def fireworks(f, n=48):
    t = f / n; sil, win, wl = once('ny', city), None, -4.6; o = screen(sky([(0, '#120a2c'), (.4, '#0c0a2a'), (1, '#02020a')]), stars(601, 60, t, 1.4)); li = np.zeros((H, W, 3), np.float32); px = lambda x, z: (int((x + 5) / 10 * W * 16), int((8 - z) / 16 * H * 16)); amb = np.zeros(3)
    for i, (x, z, R_, ph, c, c2, N_) in enumerate(BS):
        u = (t + ph) % 1
        if u < .16: v = u / .16; z1 = lerp_(wl, z, 1 - (1 - v) ** 1.6); [cv2.line(li, px(x + .05 * math.sin(k), z1 - k * .28), px(x + .05 * math.sin(k + 1), z1 - (k + 1) * .28), [float(q) * (1 - k / 7) for q in rgb(c2)], 2, cv2.LINE_AA, 4) for k in range(6)]; continue
        w = (u - .16) / .84; r = np.random.RandomState(610 + i); fade = np.clip(1.25 - w * 1.25, 0, 1) ** 1.1; amb = amb + rgb(c) * fade * math.exp(-w * 2.2)
        for k in range(N_):
            d = r.normal(size=3); d /= np.linalg.norm(d); sp = R_ * r.uniform(.86, 1.04); pos = lambda s: (x + d[0] * sp * (1 - math.exp(-3.4 * s)), z + d[2] * sp * (1 - math.exp(-3.4 * s)) - 2.0 * s * s); Tn = 9
            for j in range(Tn):
                s1, s0 = w - j * .026, w - (j + 1) * .026
                if s0 < 0: break
                g = fade * (1 - j / Tn) ** 1.4 * (1 if j or w < .5 else .6 + .4 * r.rand()); q = rgb(c2) * (1 - j / Tn) + rgb(c) * (j / Tn); cv2.line(li, px(*pos(s1)), px(*pos(s0)), [float(v) * g for v in q], (5 if j < 2 else 3) , cv2.LINE_AA, 4)
            if w > .45 and r.rand() < .5 and math.sin(k * 7 + f * 2.1) > .2: p = pos(w); cv2.circle(li, px(*p), 22, [float(v) * fade * 1.4 for v in rgb('#ffffff')], -1, cv2.LINE_AA, 4)
        sm = np.exp(-(np.hypot(U - x, V_ - z) / (R_ * .85)) ** 2) * fade * .30; o = screen(o, col(sm * (.6 + .6 * pnoise(605, 3, 4, 5)), c))
    o = screen(o, np.clip(li, 0, 1)); o = screen(o, glowup(li * .9, 5, 1.)); s, wn = sil; o = o * (1 - s[..., None]) + s[..., None] * (np.array([.010, .010, .022]) + amb * .035); o = screen(o, wn[..., None] * np.array([1., .72, .34]) * .85); y = int((8 - wl) / 16 * H); nn = H - y; dep = (np.arange(nn) / nn)[:, None]; wv_ = pnoise(33, 7, 14, 3); sh = (np.roll(wv_, int(t * H), 0)[y:] - .5) * (12 + 60 * dep); my = np.broadcast_to(y - 1 - np.arange(nn)[:, None] * 2.2 - (np.roll(wv_, -int(t * H), 0)[y:] - .5) * 30 * dep, sh.shape); o[y:] = cv2.remap(o, (XX[y:] + sh).astype(np.float32), my.astype(np.float32), cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT) * (.62 - .25 * dep[..., None]); return finish(o, 1.18, .75, .5, .3, np.clip(li.max(-1), 0, 1) * (V_ > wl))
def city():
    s, w = np.zeros((H, W), np.float32), np.zeros((H, W), np.float32); r = np.random.RandomState(8); x = -5.4
    while x < 5.4:
        b, h = r.uniform(.45, 1.0), r.uniform(.7, 3.0) * (1 if abs(x) > 1.2 else .7); poly(s, [(x, -4.7), (x + b, -4.7), (x + b, -4.6 + h), (x, -4.6 + h)])
        if r.rand() < .35: poly(s, [(x + b * .45, -4.6 + h), (x + b * .55, -4.6 + h), (x + b * .5, -4.6 + h + .8)])
        for i in range(int(b / .16)):
            for j in range(int(h / .2)):
                if r.rand() < .10: X, Z = x + .07 + i * .16, -4.5 + j * .2; poly(w, [(X, Z), (X + .07, Z), (X + .07, Z + .10), (X, Z + .10)], float(r.uniform(.4, 1.)))
        x += b + r.uniform(-.06, .12)
    return s, w
C['pack-xmas-newyear'] = (48, fireworks)
# ---------------------------------------------------------------- the iceberg, the tree, the cat, the eyes
def sea(t):
    wl = 1.86
    def mk(): b = sky([(0, '#000a1c'), (.35, '#012a50'), (.6165, '#0a88a8'), (.6166, '#ffb48a'), (.72, '#f07a8a'), (.86, '#6a5aa8'), (1, '#1c2456')]); return screen(b, col(np.exp(-(np.hypot(U - 2.2, (V_ - 2.6) * 1.2) / 3.2) ** 2) * .7 * (V_ > wl), '#ffd8a0'))
    b = once('sea', mk); an = np.arctan2(U - 1.4, 9 - V_); q = pnoise(701, 5, 2, 3); r1 = np.interp((an * 1.1 + .5) % 1, np.arange(W) / W, np.roll(q[100], int(6 * math.sin(TAU * t)))); r2 = np.interp((an * 1.3 + .3) % 1, np.arange(W) / W, np.roll(q[400], int(-8 * math.sin(TAU * t + 1)))); k = np.clip(r1 * r2 * 3.4 - .35, 0, 1) * (V_ < wl) * np.clip((V_ + 8) / 9.8, 0, 1) ** 1.4; return screen(b, col(k * .8, '#7af0ff'))
def water(o, t, a):
    wl = 1.86 + .05 * np.sin(XX / 46 + TAU * t) + .035 * np.sin(XX / 21 - TAU * t); d = V_ - wl; un = d < 0; dp = np.clip((wl - V_) / 9.5, 0, 1)[..., None]; o = np.where(un[..., None], o * (1 - .50 * dp) + np.array([.0, .10, .19]) * .55 * dp, o); o = screen(o, col(np.exp(-(d / .045) ** 2) * .9, '#e0fbff')); o = screen(o, col(np.exp(-np.clip(-d, 0, 9) / .35) * un * .30, '#6af0ff')); ab = (d > 0) & (d < 1.0); rp = pnoise(702, 6, 40, 3); gl = np.clip((np.roll(rp, int(t * H), 0) - .55) * 5, 0, 1); return screen(o, dust(703, 24, t, ['#c0f4ff'], 1, 1.7, .7) * un[..., None]), None
cape('glacier', 'glacier', 40, sea, lift=1.25, front=water, bloom=.5, zoom=1.0, vig=.4)
cape('pack-xmas-tree', 'xtree', 40, room('#04060c', (0, 5, 3.4, '#ffb84a', .30), seed=91), lift=1.1, sat=1.25, bloom=.4, glow=.8, gthr=.8, behind=lambda b, t: screen(b, bok(92, 30, t, ['#ffb03c', '#ff5a3a', '#ffe0a0', '#5a9aff'], (.22, .75), .45)), front=snow(93, 60))
cape('pack-cat-white', 'cat', 48, room('#050304', (0, -3, 5, '#ff8a3a', .16), seed=94), lift=1.05, gam=1.15, zoom=.94, at=(0, -.35), bloom=.3, vig=.6, behind=lambda b, t: screen(b, bok(95, 30, t, ['#ffb03c', '#ff6a4a', '#ffe0a0', '#ff9ac0'], (.25, .8), .5)))
def eye(f, hu):
    c, a = cap('eye', f); hot = np.clip(c[..., 0] - np.maximum(c[..., 2], c[..., 1] * .4) - .06, 0, 1); o = c
    if hu: h0 = rgb(hu); y_ = np.clip(c[..., 1:2] * 1.5, 0, 1); red = np.clip(c[..., 0] - np.maximum(c[..., 2], c[..., 1] * .35), 0, 1)[..., None]; o = c - red * np.array([1., 0, 0], np.float32); o[..., 1:2] *= 1 - np.clip(red * 3, 0, 1); o = o + np.clip(red * 1.2, 0, 1) * (h0 * (1 - y_) + rgb({'#0a5aff': '#b8f6ff', '#06d84a': '#e8ffb0', '#9a1aff': '#ffd8ff'}[hu]) * y_)
    o = np.clip((o - .010) * 1.12, 0, 1); o = o * np.clip(1.15 - (np.abs(V_) / 8.4) ** 3 - np.maximum(0, U / 6) ** 2 * .7, 0, 1)[..., None]; return finish(o, 1.12, .55, .62, .45, np.clip(hot * 1.5, 0, 1))
for k, h in (('crimson', None), ('ocean', '#0a5aff'), ('emerald', '#06d84a'), ('royal', '#9a1aff')): C['pack-eye-' + k] = (48, lambda f, h=h: eye(f, h))
def deye(f): c, a = cap('deye', f); hot = np.clip(c[..., 0] - c[..., 2] - .15, 0, 1); o = np.clip((c - .008) * 1.2, 0, 1) * np.clip(1.15 - (np.abs(V_) / 8.4) ** 3, 0, 1)[..., None]; return finish(o, 1.12, .6, .62, .5, np.clip(hot * 1.4, 0, 1))
C['dragon'] = (48, deye)
# ---------------------------------------------------------------- white ink on black cloth
def tattoo(f, n=40, z=.98):
    M = cv2.getRotationMatrix2D((W / 2, H / 2), 0, z); s = cv2.imread(f'{R}/tattoo/{f:02d}_s.png', cv2.IMREAD_UNCHANGED).astype(np.float32)[..., 0] / 255; i = cv2.imread(f'{R}/tattoo/{f:02d}_i.png', cv2.IMREAD_UNCHANGED).astype(np.int32); k = np.where(i[..., 3] > 127, i[..., 2] * 65536 + i[..., 1] * 256 + i[..., 0], 0); g = (k >> 8) & 255; el = lambda r: cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * r + 1,) * 2); sw, sn = ((k > 0) & (g == 0)).astype(np.uint8), ((k > 0) & (g != 0)).astype(np.uint8); gap = cv2.dilate(sn, el(5))
    kk = np.where(sw > 0, k, 0).astype(np.float32); ed = ((cv2.dilate(kk, el(2)) != cv2.erode(kk, el(2))) & (cv2.dilate(sw, el(2)) > 0)).astype(np.float32); q = cv2.GaussianBlur(s, (0, 0), 2.2) * sw; fac = np.abs(cv2.Sobel(q, cv2.CV_32F, 1, 0, ksize=3)) + np.abs(cv2.Sobel(q, cv2.CV_32F, 0, 1, ksize=3)); ins = cv2.erode(sw, el(7)); ln = np.maximum(ed, np.clip(fac * 4 - .35, 0, 1) * ins * .75); shade = np.clip(q * 1.1 - .55, 0, 1) * ins * .35; o = np.maximum(ln, shade) * (1 - gap)
    q = cv2.GaussianBlur(s, (0, 0), 1.); t1 = np.clip((q - .16) / .06, 0, 1) * .34 + np.clip((q - .50) / .08, 0, 1) * .28 + np.clip((q - .74) / .06, 0, 1) * .38; ks = np.where(sn > 0, k, 0).astype(np.float32); rim = ((cv2.dilate(ks, el(2)) > ks) & (sn > 0)).astype(np.float32); t1 = np.maximum(t1, np.clip(.55 * (cv2.dilate((1 - sn), el(3)) > 0), 0, 1)) * (1 - rim * 0); eye = ((g == 2) & (k > 0)); t1 = np.where(eye, 0, t1); o = np.where(sn > 0, t1, o)
    gl = np.exp(-((V_ - lerp_(9, -9, (f / n * 1.6) % 1.6 if f / n < .625 else 1)) / .6) ** 2) * ln * (1 - gap) if f / n < .625 else 0; o = cv2.warpAffine(np.clip(o * .93 + gl * .4, 0, 1).astype(np.float32), M, (W, H), flags=cv2.INTER_LINEAR); o = cv2.resize(o, (FW, FH), interpolation=cv2.INTER_AREA); o = np.clip(o * 1.18, 0, 1); return np.repeat(o[..., None], 3, -1).astype(np.float32), np.clip(o * .5, 0, 1).astype(np.float32)
C['serpent'] = (40, tattoo)
# ---------------------------------------------------------------- the fallen angel: white light in black clouds
def strand(m, P, w0, v=1.):
    Q = curve_open(P); n = len(Q)
    for i in range(n - 1): u = i / (n - 1); cv2.line(m, (int((Q[i][0] + 5) / 10 * W * 16), int((8 - Q[i][1]) / 16 * H * 16)), (int((Q[i + 1][0] + 5) / 10 * W * 16), int((8 - Q[i + 1][1]) / 16 * H * 16)), v, max(1, int(round(w0 * (1 - u) ** .8 * 64))), cv2.LINE_AA, 4)
def curve_open(P, n=9):
    P = [np.array(p, float) for p in P]; q = [2 * P[0] - P[1]] + P + [2 * P[-1] - P[-2]]; out = []
    for i in range(1, len(q) - 2):
        a, b, c, d = q[i - 1:i + 3]; out += [.5 * (2 * b + (c - a) * t + (2 * a - 5 * b + 4 * c - d) * t * t + (3 * b - a - 3 * c + d) * t ** 3) for t in [k / n for k in range(n)]]
    return out + [P[-1]]
def fallen(f, n=40):
    t = f / n
    def mk():
        b = nebula_img(812, ('#8a8a90', '#5a5a60', '#c8c8d0'), .9).mean(-1); return b, cv2.GaussianBlur(pnoise(820, 13, 2, 3)[200:201], (0, 0), 3)[0]
    c1, st = once('fallen', mk); a, d = pnoise(813, 3, 4, 6), pnoise(814, 4, 6, 6); w = cv2.remap(drift(a, t * W), (XX + (drift(d, -t * W) - .5) * 160).astype(np.float32) % W, YY, cv2.INTER_LINEAR, borderMode=cv2.BORDER_WRAP); lt = np.clip((w - np.roll(cv2.GaussianBlur(w, (0, 0), 6), 10, 0)) * 3.4 + .34, 0, 1); edge = np.clip(np.maximum(np.abs(U) / 5 * 1.05 + .05 - .55 * np.exp(-((V_ - 1) / 5) ** 2), np.clip((-V_ - 2.2) / 4.2, 0, 1.2) + np.clip((V_ - 5.6) / 3, 0, 1) * .8), 0, 1.2); cl = np.clip((w - .56 + edge * .46) * 4.2, 0, 1); o = np.repeat((cl * lt * (.24 + .46 * np.exp(-(np.hypot(U, V_ - 1) / 6.5) ** 2)))[..., None], 3, -1).astype(np.float32); o = screen(o, stars(815, 40, t, 1.5))
    r = np.abs(np.hypot(U, V_ - 3.1) - 2.75); o = screen(o, np.repeat((np.exp(-(r / .035) ** 2) * .8 + np.exp(-(r / .22) ** 2) * .16)[..., None], 3, -1)); bob = .10 * math.sin(TAU * t)
    c, al = cap('angel', f); kill = (V_ > 2.6) & (np.abs(U) < 1.75); al = al * ~kill; c = c * al[..., None]; M = np.float32([[1.02, 0, -W / 2 * .02], [0, .96, H / 2 * .04 - (1.35 + bob) / 16 * H]]); c = cv2.warpAffine(c, M, (W, H), flags=cv2.INTER_LINEAR); al = cv2.warpAffine(al.astype(np.float32), M, (W, H), flags=cv2.INTER_LINEAR); L = c.mean(-1); hp = L - cv2.GaussianBlur(L, (0, 0), 7); v = np.clip(L * .74 + hp * 4.6 + .12, 0, 1) * al
    body = np.zeros((H, W), np.float32); z = lambda q: q + 1.2 + bob; S_ = lambda P: poly(body, curve([(x, z(y), *q) for x, y, *q in P]))
    S_([(-.10, 1.72), (-.52, 1.50), (-.66, 1.10), (-.44, .62), (-.34, .10), (-.46, -.60), (-.52, -1.6), (-.36, -2.8), (0, -3.4), (.36, -2.8), (.52, -1.6), (.46, -.60), (.34, .10), (.44, .62), (.66, 1.10), (.52, 1.50), (.10, 1.72)]); S_([(0, 2.72), (-.24, 2.56), (-.40, 2.22), (-.40, 1.92), (-.30, 1.62), (.30, 1.62), (.40, 1.92), (.40, 2.22), (.24, 2.56)]); rn = np.random.RandomState(9)
    for s_ in (-1, 1): strand(body, [(s_ * .55, z(1.38)), (s_ * .98, z(.75)), (s_ * 1.18, z(.02)), (s_ * 1.34, z(-.55))], .22)
    for k in range(17): x = lerp_(-.46, .46, k / 16); L_ = 3.0 + 3.1 * math.exp(-(x / .24) ** 2) * rn.uniform(.75, 1.1) + rn.uniform(0, .7); sw = .16 * math.sin(TAU * t + k * .8); strand(body, [(x, z(-.9)), (x * 1.25 + sw * .3, z(-.9 - L_ * .4)), (x * 1.55 + sw, z(-.9 - L_ * .75)), (x * 1.2 + sw * 1.8, z(-.9 - L_))], rn.uniform(.26, .40))
    fold = np.interp((U * .9 + .06 * np.sin(V_ * 1.3 + TAU * t)) % 1, np.arange(W) / W, st); bv = np.clip(.74 + 1.1 * (fold - .5), .42, 1) * body; hd = np.clip(1 - np.hypot(U / .24, (V_ - z(2.08)) / .34), 0, 1); bv = bv * np.clip(.62 + .38 * np.clip((V_ - z(-5)) / 6.5, 0, 1), 0, 1) * (1 - np.clip(hd * 3, 0, 1) * .93); bv = np.maximum(bv, np.clip(body - cv2.erode(body, np.ones((5, 5))), 0, 1)); sl = cv2.GaussianBlur(body, (0, 0), 3) * (1 - body); o = o * (1 - np.maximum(al, body) * .97)[..., None]; g = np.where(body > .35, bv, v * (1 - sl * .8)); o = screen(o, np.repeat(g[..., None], 3, -1).astype(np.float32))
    fe = np.zeros((H, W), np.float32)
    for k in range(7): u = (k / 7 + t) % 1; x = -3.6 + 7.2 * ((k * .37) % 1) + .5 * math.sin(TAU * (u * 2 + k * .3)); y = 5.5 - 13 * u; an = 1.2 * math.sin(TAU * (u * 2 + k * .21)); strand(fe, [(x - .30 * math.cos(an), y - .30 * math.sin(an)), (x, y + .07), (x + .30 * math.cos(an), y + .30 * math.sin(an))], .10, .8)
    o = screen(o, np.repeat(fe[..., None], 3, -1)); return finish(o, 1., .55, .55, .5, np.clip(g * 1.1 - .2, 0, 1))
C['pack-angel-white'] = (40, fallen)
# ---------------------------------------------------------------- a red sun over the mountain, brush and paper
def brush(seed, ang, ln=26, nx=90):
    """Streaks along a direction."""
    r = np.random.RandomState(seed).rand(H, W).astype(np.float32); k = np.zeros((2 * ln + 1,) * 2, np.float32); cv2.line(k, (int(ln - ln * math.cos(ang)), int(ln + ln * math.sin(ang))), (int(ln + ln * math.cos(ang)), int(ln - ln * math.sin(ang))), 1., 2); p = 80; r = cv2.copyMakeBorder(r, p, p, p, p, cv2.BORDER_WRAP); b = cv2.filter2D(cv2.GaussianBlur(r, (0, 0), 1.6), -1, k / k.sum())[p:-p, p:-p]; b = (b - b.mean()) / b.std(); return np.clip(.5 + .24 * b, 0, 1)
def fuji(f, n=48):
    t = f / n; wl = -3.7
    def mk():
        pa = .955 + .045 * brush(831, .2, 40) + (pnoise(830, 40, 60, 3) - .5) * .035; o = np.repeat(pa[..., None], 3, -1) * np.array([1., .985, .955]); o = o * (1 - .30 * np.clip((V_ - 2) / 7, 0, 1)[..., None] * (1 - rgb('#9ad0ea'))); d = np.hypot(U + 1.35, V_ - 3.5); m = np.clip((2.35 - d) / .05 + .5, 0, 1); bs = brush(832, .06, 60); ht = np.clip(np.sin(V_ * 4.6 + (pnoise(833, 2, 3, 3) - .5) * 9) * 2.2 - 1.45, 0, 1) * np.clip((3.6 - V_) / 1.6, 0, 1); m = m * (1 - ht); sc = ramp(['#8a0a18', '#d8182a', '#f0402e', '#ff7a4a'])[np.clip((.30 + .5 * (V_ - 1.2) / 4.6 + (bs - .5) * .45) * 255, 0, 255).astype(int)]; o = o * (1 - m[..., None]) + sc * m[..., None]; hz = np.exp(-(d / 3.6) ** 2) * (1 - m) * .30; o = o * (1 - hz[..., None] * (1 - rgb('#ff9a8a')))
        x = U - .9; pk = 1.75; rg = pnoise(834, 5, 2, 6)[70]; top = pk - .12 * np.abs(np.sin(x * 9)) * (np.abs(x) < .55) - np.where(np.abs(x) < .5, 0, 0); sl = np.where(x > 0, (np.abs(x) - .42).clip(0) ** .93 * 1.02, (np.abs(x) - .42).clip(0) ** .90 * .96); mh = top - sl - .10 * np.maximum(0, np.abs(x) - 3) ** 1.2 + (rg[None] - .5) * .28; mm = np.clip((mh - V_) / .035 + .5, 0, 1) * (V_ > wl); lb, rb = brush(835, math.radians(46), 34), brush(836, math.radians(-45), 34); st = np.where(x < 0, lb, rb); shade = np.where(x < -.12 + .22 * np.sin(V_ * 2.6), .34, .66); val = np.clip(shade + (st - .5) * .55, 0, 1); rock = ramp(['#0c1740', '#1c3a86', '#3f6cb8', '#7fa6d8', '#c2d4ea'])[np.clip(val * 255, 0, 255).astype(int)]; dep = mh * 0 + (pk - V_); snl = 1.55 + 1.35 * (st - .35) + .55 * np.sin(x * 5.2) * .4; sn = np.clip((snl - dep) / .10 + .5, 0, 1); snow_ = ramp(['#7f9cc8', '#c6d8ee', '#f6fafd', '#ffffff'])[np.clip((shade * .9 + (st - .5) * .5 + .18) * 255, 0, 255).astype(int)]; mt = rock * (1 - sn[..., None]) + snow_ * sn[..., None]; mist = np.clip((-1.6 - V_) / 2.0, 0, 1) ** 1.3 * .55; mt = mt * (1 - mist[..., None]) + rgb('#dbe8f2') * mist[..., None]; o = o * (1 - mm[..., None]) + mt * mm[..., None]
        fh = wl + .30 + .55 * pnoise(837, 9, 2, 4)[30][None] + .25 * np.abs(np.sin(U * 6.5)); fm = np.clip((fh - V_) / .04 + .5, 0, 1) * (V_ > wl); o = o * (1 - fm[..., None]) + (rgb('#17315e') * (.75 + .5 * lb[..., None])) * fm[..., None]; br = np.zeros((H, W), np.float32); seg = []; branch(29, (5.5, 6.6), math.radians(196), 5.6, .30, seg); branch(47, (5.6, 4.4), math.radians(170), 3.6, .19, seg); twigs(br, seg); tips = [p for pts, w_ in seg for p in pts[2:] if w_ < .17]; rs = np.random.RandomState(4); rs.shuffle(tips); return o.astype(np.float32), br, tips[:62], brush(838, 0., 70), brush(839, .03, 44)
    b, br, tips, wb, wb2 = once('fuji', mk); o = b.copy(); y = int((8 - wl) / 16 * H); nn = H - y; dep = (np.arange(nn) / nn)[:, None]; rf = o[np.clip(y - 1 - (np.arange(nn) * 1.35).astype(int), 0, H - 1)]; w1 = drift(wb, t * W)[y:] * .55 + drift(np.roll(wb2, 90, 0), -t * W)[y:] * .45; wt = ramp(['#12306e', '#2f62b0', '#6fa4d8', '#bcdcf0', '#ffffff'])[np.clip((.50 - .22 * dep + (w1 - .5) * 1.05) * 255, 0, 255).astype(int)]; o[y:] = wt * .72 + rf * .28; ln = np.exp(-((V_ - wl) / .05) ** 2) * .6; o = o * (1 - ln[..., None]) + ln[..., None]
    for k in range(2): fg = np.clip(drift(pnoise(840 + k, 2, 6, 5), (1 if k else -1) * t * W) - .46, 0, 1) * 2.6 * np.exp(-((V_ - (-2.6 + 1.9 * k)) / .55) ** 2) * (.8 if k == 0 else .45); fg = np.clip(fg, 0, .85)[..., None]; o = o * (1 - fg) + fg * np.array([.98, .985, .99])
    o = o * (1 - br[..., None]) + br[..., None] * rgb('#3a1c1a') * (.8 + .7 * wb2[..., None]); bl = np.zeros((H, W, 3), np.float32); bm = np.zeros((H, W), np.float32)
    def flower(x, z, s, a, c):
        for q in range(5): an = a + TAU * q / 5; cx, cz = x + s * .55 * math.cos(an), z + s * .55 * math.sin(an); p = [(cx + s * .50 * math.cos(v) * math.cos(an) - s * .40 * math.sin(v) * math.sin(an), cz + s * .50 * math.cos(v) * math.sin(an) + s * .40 * math.sin(v) * math.cos(an)) for v in [TAU * j / 12 for j in range(12)]]; m = np.zeros((H, W), np.float32) if False else None; cv2.fillPoly(o_, [np.round(np.array([[(X + 5) / 10 * W * 16, (8 - Z) / 16 * H * 16] for X, Z in p])).astype(np.int32)], [float(v) for v in c * (.92 + .10 * (q % 2))], cv2.LINE_AA, 4)
        cv2.circle(o_, (int((x + 5) / 10 * W * 16), int((8 - z) / 16 * H * 16)), int(s * .20 * W / 10 * 16), [.62, .03, .16], -1, cv2.LINE_AA, 4)
    o_ = np.ascontiguousarray(np.clip(o, 0, 1).astype(np.float32)); cs = [rgb('#e8457e'), rgb('#ff8ab0'), rgb('#ffc4d6'), rgb('#d02a62')]
    for i, (x, z) in enumerate(tips): flower(x + .04 * math.sin(TAU * t + i), z + .03 * math.cos(TAU * t + i), .17 + .10 * ((i * .37) % 1), i, cs[i % 4])
    for i in range(16): u = (i / 16 + t) % 1; x = 5.6 - 10.5 * ((i * .381 + .75 * u) % 1); z = 7.2 - 13.5 * u + .4 * math.sin(TAU * u * 2 + i); a = TAU * (u * 2 + i * .3); s = .13 + .06 * (i % 3); p = [(x + s * math.cos(v) * math.cos(a) - s * .5 * math.sin(v) * math.sin(a), z + s * math.cos(v) * math.sin(a) + s * .5 * math.sin(v) * math.cos(a)) for v in [TAU * j / 10 for j in range(10)]]; cv2.fillPoly(o_, [np.round(np.array([[(X + 5) / 10 * W * 16, (8 - Z) / 16 * H * 16] for X, Z in p])).astype(np.int32)], [float(v) for v in cs[i % 3]], cv2.LINE_AA, 4)
    k = np.zeros((H, W), np.float32)
    for i in range(3): u = (t + i * .09) % 1; poly(k, bat(-5.6 + 11.2 * u, 5.2 - .5 * i + .3 * math.sin(TAU * u * 2 + i), .17, .3 + .9 * math.sin(TAU * t * 5 + i * 2)))
    o = o_ * (1 - k[..., None]) + k[..., None] * .12; o = np.clip(o, 0, 1) * (1 - .10 * np.clip(np.hypot(U / 6, V_ / 9.5) - .5, 0, 1))[..., None]; g = o @ np.array([.3, .59, .11], np.float32); o = np.clip(g[..., None] + (o - g[..., None]) * 1.12, 0, 1); return cv2.resize(o.astype(np.float32), (FW, FH), interpolation=cv2.INTER_AREA), np.zeros((FH, FW), np.float32)
C['pack-fuji-dawn'] = (48, fuji)
