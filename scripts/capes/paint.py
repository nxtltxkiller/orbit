"""Full-colour capes: the grey render (640 x 1024) becomes rich colour through a ramp per group, over a painted background,
with coloured lines, rim light and glow, then down to 200 x 320.   paint.py view <f,f> cape.. -> view.png"""
import numpy as np, cv2, sys, os, math
from PIL import Image
cv2.setNumThreads(1)
R = os.environ.get('CAPE_RENDERS', __import__('os').path.dirname(__import__('os').path.abspath(__file__)) + '/renders'); W, H = 640, 1024; FW, FH = 200, 320; TAU = math.pi * 2
def rgb(h): h = h.lstrip('#'); return np.array([int(h[i:i + 2], 16) for i in (0, 2, 4)], np.float32) / 255
def lin(c): c = np.asarray(c, np.float32); return np.where(c <= .04045, c / 12.92, ((c + .055) / 1.055) ** 2.4)
def srgb(c): c = np.clip(c, 0, 1); return np.where(c <= .0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - .055)
_A = np.array([[.4122214708, .5363325363, .0514459929], [.2119034982, .6806995451, .1073969566], [.0883024619, .2817188376, .6299787005]]); _B = np.array([[.2104542553, .7936177850, -.0040720468], [1.9779984951, -2.4285922050, .4505937099], [.0259040371, .7827717662, -.8086757660]])
def oklab(c): return np.cbrt(lin(c) @ _A.T) @ _B.T
def unlab(L): return srgb((L @ np.linalg.inv(_B).T) ** 3 @ np.linalg.inv(_A).T)
def ramp(stops, n=256):
    """'#rrggbb' (evenly spread) or (at, '#rrggbb') stops -> n colours, mixed so the middles stay bright."""
    if isinstance(stops, str): stops = [stops, stops]
    s = [(i / (len(stops) - 1), c) if isinstance(c, str) else c for i, c in enumerate(stops)]; x = np.linspace(0, 1, n); L = np.array([oklab(rgb(c)) for _, c in s]); return np.clip(unlab(np.stack([np.interp(x, [a for a, _ in s], L[:, k]) for k in range(3)], 1)), 0, 1).astype(np.float32)
def blur(a, s): return cv2.GaussianBlur(a, (0, 0), s, borderType=cv2.BORDER_REPLICATE)
def soft(a, s):
    """A wide blur, done small."""
    k = 8; b = cv2.resize(a, (W // k, H // k), interpolation=cv2.INTER_AREA); return cv2.resize(cv2.GaussianBlur(b, (0, 0), s / k), (W, H), interpolation=cv2.INTER_CUBIC)
def load(name, f, zoom=1.):
    s = cv2.imread(f'{R}/{name}/{f:02d}_s.png', cv2.IMREAD_UNCHANGED); i = cv2.imread(f'{R}/{name}/{f:02d}_i.png', cv2.IMREAD_UNCHANGED).astype(np.int32)
    if s.shape[0] != H: s = cv2.resize(s, (W, H), interpolation=cv2.INTER_CUBIC); i = cv2.resize(i, (W, H), interpolation=cv2.INTER_NEAREST)
    if zoom != 1: M = cv2.getRotationMatrix2D((W / 2, H / 2), 0, zoom); s = cv2.warpAffine(s, M, (W, H), flags=cv2.INTER_AREA); i = cv2.warpAffine(i.astype(np.float32), M, (W, H), flags=cv2.INTER_NEAREST).astype(np.int32)
    return np.where(i[..., 3] > 127, i[..., 2] * 65536 + i[..., 1] * 256 + i[..., 0], 0), s[..., :3].astype(np.float32).mean(-1) / 255, s[..., 3].astype(np.float32) / 255
YY, XX = np.mgrid[0:H, 0:W].astype(np.float32); U = XX / W * 10 - 5; V_ = 8 - YY / H * 16        # the same units as the scenes: x -5..5, z -8..8
def col(m, c): return m[..., None] * (rgb(c) if isinstance(c, str) else np.asarray(c, np.float32))
def lerp_(a, b, t): return a + (b - a) * t
def screen(a, b): return 1 - (1 - np.clip(a, 0, 1)) * (1 - np.clip(b, 0, 1))
def steps(l, cuts, w):
    """Light 0..1 -> place on the ramp: soft steps, so it keeps form without going muddy."""
    n = len(cuts); t = sum(np.clip((l - c) / (2 * w) + .5, 0, 1) for c in cuts) / n; t = np.clip(t, 0, 1); return t
CUTS = (.14, .35, .62, .97); RIM = (1, .6)
def paint(name, f, n, pal, bg='#000000', line='#000000', cuts=None, w=.075, lw=5, iw=3, bloom=(), rim=None, keep=0, after=None, gl=None, body=.35, fade=None, light=(), sweep=None, zoom=1.):
    """pal: ramps per group. bloom: (group, strength, size)... rim: colour of the light round the edge. gl: what shines in the dark, per group (0..1)."""
    k, lum, al = load(name, f, zoom); g = (k >> 8) & 255; ln = (k & 255) > 127; m = k > 0; back = bg(f / n) if callable(bg) else np.tile(rgb(bg), (H, W, 1)); out = back.astype(np.float32).copy()
    q = blur(m.astype(np.float32), 1.6); lum = np.where(m, blur(lum * m, 1.6) / np.maximum(q, .05), 0); colr = np.zeros((H, W, 3), np.float32)
    for i, p in enumerate(pal):
        s = m & (g == i)
        if not s.any(): continue
        c = (cuts or {}).get(i, CUTS); t = steps(lum[s], c, w); t = t * (1 - body) + body * np.clip((lum[s] - c[0] * .5) / max(.05, c[-1] * 1.15 - c[0] * .5), 0, 1)
        if fade and i in fade: z0, z1, a, *o = fade[i]; at = np.hypot(U - o[0], (V_ - o[1]) * o[2])[s] if o else V_[s]; t = t * (1 - a) + a * np.clip((at - z0) / (z1 - z0), 0, 1)      # up the picture, or out from a point
        colr[s] = ramp(p)[np.clip(t * 255, 0, 255).astype(int)]
    if rim:
        d = blur(m.astype(np.float32), 9); e = np.clip((.90 - d) / .30, 0, 1) * m; hi = blur(np.where(m, 1., 0.).astype(np.float32), 7); gx = cv2.Sobel(hi, cv2.CV_32F, 1, 0, ksize=5); gy = cv2.Sobel(hi, cv2.CV_32F, 0, 1, ksize=5); nrm = np.hypot(gx, gy) + 1e-4; side = np.clip((-gx * .75 * RIM[0] + gy * RIM[1]) / nrm, 0, 1)      # only the edge that faces the light
        e = (e * side * .9)[..., None]; colr = np.where(m[..., None], colr * (1 - e) + e * rgb(rim), 0)
    if sweep:                                                                            # a band of shine that crosses polished things once per loop
        for i, v in sweep.items(): b = np.exp(-(((U * .8 + V_ * .55) - lerp_(-13, 13, f / n)) / .55) ** 2) + .5 * np.exp(-(((U * .8 + V_ * .55) - lerp_(-13, 13, f / n) + 1.3) / .22) ** 2); colr = screen(colr, col(np.clip(b, 0, 1) * v * (m & (g == i)), '#fff8e0'))
    lt = np.isin(g, light) & m; out[m & ~lt] = colr[m & ~lt]
    if len(light):                                                                       # things made of light: added on, no hard edge
        e = np.where(lt[..., None], colr, 0); out = np.where((m & ~lt)[..., None], out, screen(out, cv2.GaussianBlur(e, (0, 0), 2.2) * 1.05))
    if line and (lw or iw):
        e = np.zeros((H, W), np.uint8)
        if lw: o = cv2.dilate((~m).astype(np.uint8), cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * lw + 1,) * 2)); e |= (o > 0) & m & ln
        if iw:
            kk = np.where(ln, k, 0).astype(np.float32); mx = cv2.dilate(kk, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * iw + 1,) * 2)); e |= (mx > kk) & m & ln
        out[e > 0] = rgb(line)
    for i, st, sz in bloom:
        e = np.where((m & (g == i))[..., None], colr, 0)
        for z, s_ in ((sz, .6), (sz * 3.2, .55)): out = screen(out, np.clip(soft(e, z), 0, 1) * st * s_)
    if after is not None: out = after(out, f / n, m, g, lum)
    shine = np.zeros((H, W), np.float32)
    for i, v in (gl or {}).items(): shine[m & (g == i)] = v
    return cv2.resize(np.clip(out, 0, 1), (FW, FH), interpolation=cv2.INTER_AREA), cv2.resize(shine, (FW, FH), interpolation=cv2.INTER_AREA)
def sharp(a, k=.35): return np.clip(a + (a - cv2.GaussianBlur(a, (0, 0), .8)) * k, 0, 1)

# ---------------------------------------------------------------- backgrounds
def sky(stops, z0=-8, z1=8): r = ramp(stops); return r[np.clip((V_ - z0) / (z1 - z0) * 255, 0, 255).astype(int)].copy()
def disc_(x, z, r, edge=.05): return np.clip((r - np.hypot(U - x, V_ - z)) / edge + .5, 0, 1)
def halo(x, z, r, p=2.): return np.clip(1 - np.hypot(U - x, V_ - z) / r, 0, 1) ** p
_noise = {}
def fbm(seed, sx=3, sz=3, oct=5, per=None):
    """Cloudy noise 0..1 that wraps left to right."""
    key = (seed, sx, sz, oct)
    if key not in _noise:
        r = np.random.RandomState(seed); a = np.zeros((H, W), np.float32); amp = 1.
        for o in range(oct): nx, nz = max(2, int(sx * 2 ** o)), max(2, int(sz * 2 ** o)); g = r.rand(nz + 3, nx).astype(np.float32); g = np.concatenate([g, g[:, :4]], 1); b = cv2.resize(g, (int(W * (nx + 4) / nx), int(H * (nz + 3) / nz)), interpolation=cv2.INTER_CUBIC); a += amp * b[:H, :W]; amp *= .52
        m = np.abs(np.arange(W) / W * 2 - 1)[None].astype(np.float32); a = a * (1 - m) + np.roll(a, W // 2, 1) * m; a -= a.min(); _noise[key] = a / a.max()      # no seam where it wraps
    return _noise[key]
def drift(a, px): return np.roll(a, int(round(px)), 1)
_st = {}
def stars(seed, n, t, rmax=2.2, tint=('#ffffff', '#cfe2ff', '#ffe9c4')):
    r = np.random.RandomState(seed); o = np.zeros((H, W, 3), np.float32)
    for i in range(n):
        x, y, s, ph, sp = r.rand() * W, r.rand() * H, .7 + rmax * r.rand() ** 3, r.rand(), r.randint(1, 3); b = .45 + .55 * (.5 + .5 * math.sin(TAU * (t * sp + ph))); c = rgb(tint[i % len(tint)]) * b; cv2.circle(o, (int(x * 16), int(y * 16)), int(s * 16), [float(v) for v in c], -1, cv2.LINE_AA, 4)
        if s > rmax * .85: L = int(s * 5 * b); cv2.line(o, (int(x) - L, int(y)), (int(x) + L, int(y)), [float(v) * .7 for v in c], 1, cv2.LINE_AA); cv2.line(o, (int(x), int(y) - L), (int(x), int(y) + L), [float(v) * .7 for v in c], 1, cv2.LINE_AA)
    return o
def sparks(seed, n, t, c, up=1, r0=2.5, x0=-5, x1=5, z0=-8, z1=8, sway=.5, blurx=3):
    """Embers, snow or petals of light that travel once round the loop."""
    r = np.random.RandomState(seed); o = np.zeros((H, W, 3), np.float32); cs = [rgb(q) for q in (c if isinstance(c, (list, tuple)) else [c])]
    for i in range(n):
        u = (r.rand() + t * r.choice([1, 1, 2])) % 1; x = x0 + (x1 - x0) * r.rand() + sway * math.sin(TAU * (t + r.rand())); z = z0 + (z1 - z0) * (u if up else 1 - u); s = r0 * (.4 + .8 * r.rand()); b = math.sin(math.pi * u) ** .5; cv2.circle(o, (int((x + 5) / 10 * W * 16), int((8 - z) / 16 * H * 16)), int(s * 16), [float(v) * b for v in cs[i % len(cs)]], -1, cv2.LINE_AA, 4)
    return o
def glowup(o, s=6, k=.9): return screen(o, soft(o, s) * k)
