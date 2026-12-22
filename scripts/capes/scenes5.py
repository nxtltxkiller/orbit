# Second round: bigger, bolder versions of the ones that were too small or too plain. Same names win over the older files.
from lib import *
import numpy as np
from scenes import S, scene, longsword, snake, tongue
from scenes2 import empty, put, ring, disc, banded, Redo, flame, studio, chrome, ball, text
from scenes3 import rosehead, leafat, quadleaf, _ball, same_
from scenes4 import fir, snowfall
def hull(m, c=(0, 0, 0)):                       # flat-shaded facets
    return m
@scene(40)
def ember():
    for P, g in (([(.62, -10), (.70, -6.9)], 6), ([(.80, -6.9), (.92, -6.7), (.80, -6.45)], 5), ([(.70, -6.45), (.86, -5.6)], 6), ([(.98, -5.6), (1.12, -5.4), (.98, -5.2)], 5), ([(.92, -5.2), (1.35, -4.6), (1.75, -3.7), (1.85, -3.2)], 6), ([(1.98, -3.25), (2.12, -3.0), (1.98, -2.75), (1.70, -2.75), (1.5, -3.2)], 5)): add(lathe(P, 64), mat(.8), g)
    for k in range(8): a = TAU * k / 8; add(tube([(math.cos(a) * 1.05, math.sin(a) * 1.05, -5.1), (math.cos(a) * 1.5, math.sin(a) * 1.5, -4.4), (math.cos(a) * 1.94, math.sin(a) * 1.94, -3.2)], .10, seg=8), mat(.8), 5)
    ball((0, 0, -3.1), 1.5, mat(.07, .5), 4, scale=(1, 1, .4)); R_ = Redo(); gs = [glow(v) for v in (.12, .34, .62, 1.)]; random.seed(3); sp = [(random.random(), random.uniform(-3.2, 3.2), random.uniform(.10, .20)) for _ in range(12)]; dots = [ball((0, 0, 0), s_[2], gs[2], 1, False, seg=8) for s_ in sp]
    def step(f, t):
        for k, (h, w, z, ph) in enumerate(((10.6, 3.1, -4.6, 0), (8.3, 2.3, -4.2, .25), (6.0, 1.6, -3.8, .5), (3.7, .95, -3.4, .7))): R_(k, flame((0, -.9 * k, z), h, w, ph, t, gs[k], 1, sway=.17), gs[k], 1, k == 0)
        for i, (x, w, h, ph) in enumerate(((-2.35, 1.0, 4.4, 2.), (2.3, .95, 4.9, 4.))): R_(('s', i), flame((x * .8, .5, -3.6), h, w, ph, t, gs[0], 1, sway=.2), gs[0], 1, True); same_(R_.o[('s', i)], R_.o[0])
        for o, (a, x, s_) in zip(dots, sp): u = (a + t) % 1; o.location = (x * (.6 + .6 * u) + .4 * math.sin(u * 8 + x * 5), -1, -1 + u * 9); o.scale = [s_ * (1 - u ** 3)] * 3
    return step
def heartpts(n=60): return [(16 * math.sin(a) ** 3 / 16, (13 * math.cos(a) - 5 * math.cos(2 * a) - 2 * math.cos(3 * a) - math.cos(4 * a)) / 14.5) for a in [TAU * k / n for k in range(n)]]
@scene(40)
def frost():
    e = empty((0, 0, .5)); H = [(x, max(y, -1.02)) for x, y in heartpts(18)]; random.seed(12); R = 4.05; A = [V(x * R, 0, y * R) for x, y in H]; B = [V(x * R * .62 + random.uniform(-.2, .2), -1.35 + random.uniform(-.25, .15), y * R * .62 + random.uniform(-.2, .2)) for x, y in H[::2]]; C = [V(-.9, -1.9, .9), V(.95, -1.8, 1.0), V(0, -2.05, -.9)]; F = []; n = len(A); m_ = len(B)
    for k in range(m_): a, b, c = 2 * k, 2 * k + 1, (2 * k + 2) % n; F += [(A[a], A[b], B[k]), (A[b], A[c], B[(k + 1) % m_]), (A[b], B[(k + 1) % m_], B[k])]
    for k in range(m_): p, q = B[k], B[(k + 1) % m_]; mid = (p + q) / 2; c = min(C, key=lambda z: (z - mid).length); F.append((p, q, c)); c2 = min(C, key=lambda z: (z - q).length); F += [(q, c2, c)] if c2 != c else []
    F.append((C[0], C[1], C[2])); ms = [mat(v, .25) for v in (.30, .48, .66, .84, 1.)]
    for i, t in enumerate(F): put(e, add(mesh(list(t), [(0, 1, 2)]), random.choice(ms), 0, True, False)); same_(e.children[-1], e.children[0])
    bk = add(slab([(x * R * 1.0, max(y, -1.02) * R * 1.0) for x, y in heartpts(90)][::-1], .5, .1), mat(.35), 0); same_(bk, e.children[0]); bk.location = (0, .55, 0); put(e, bk); cr = []
    for x, z, h, w, a in ((-3.2, -2.6, 2.6, .55, 38), (3.3, -2.4, 2.9, .6, -34), (-2.3, -3.6, 2.0, .45, 22), (2.3, -3.6, 1.8, .42, -20), (3.4, 3.3, 1.7, .4, -140), (-3.5, 3.1, 1.5, .36, 140)): o = add(lathe([(w * .7, -h * .5), (w, -h * .1), (w, h * .3), (.001, h * .75)], 6), mat(.8, .25), 1, True, False); o.location = (x, .5, z); o.rotation_euler = (0, math.radians(-a), .4); put(e, o)
    def step(f, t): e.rotation_euler = (math.radians(4) * math.cos(TAU * t), 0, math.radians(26) * math.sin(TAU * t)); q = 1 + .03 * math.sin(TAU * t * 2) ** 3; e.scale = (q, q, q)
    return step
@scene(40)
def orbit():
    sy = empty((0, 0, .3)); sy.rotation_euler = (math.radians(19), math.radians(24), 0); gl = ball((0, 0, 0), 2.75, banded(.30, .95, 1.9), 0, seg=64); w = mat(.9); mo = ball((0, 0, 0), .55, mat(.9), 3); put(sy, gl, mo, disc(3.35, 4.1, w, 1), disc(4.28, 4.85, mat(.5), 1))
    def step(f, t): gl.rotation_euler = (0, 0, t * TAU); a = t * TAU; mo.location = (math.cos(a) * 3.2, math.sin(a) * 3.2, 3.0 + .3 * math.sin(a)); sy.rotation_euler[1] = math.radians(24 + 2.5 * math.sin(a))
    return step
@scene(40)
def planet():
    sy = empty((0, 0, .2)); sy.rotation_euler = (math.radians(16), math.radians(-28), 0); gl = ball((0, 0, 0), 3.15, banded(.30, 1., 1.3), 1, seg=64); put(sy, gl, disc(3.7, 4.95, mat(.92), 0)); ms = [ball((0, 0, 0), r, mat(.9), 3, seg=20) for r in (.50, .30)]; put(sy, *ms)
    def step(f, t):
        gl.rotation_euler = (0, 0, t * TAU)
        for o, R, p, z in zip(ms, (4.3, 4.3), (0, .55), (.5, -.35)): a = TAU * (t + p); o.location = (math.cos(a) * R, math.sin(a) * R, z)
    return step
@scene(48)
def celestial():
    e = empty((0, 0, .1)); g = mat(.88, .35); w = mat(.88, .3); rs = []
    p = empty(); p.parent = e; p.rotation_euler = (math.radians(74), math.radians(18), 0); o = ring(4.5, .20, w, 0, flat=.34); o.parent = p; b = ball((4.5, 0, 0), .62, w, 0, seg=24); b2 = ball((-4.5, 0, 0), .40, g, 1, seg=20); put(o, b, b2); core = empty(); core.parent = e
    for k in range(16):
        a = TAU * k / 16; L = 3.75 if k % 2 == 0 else 3.0; d = V(math.cos(a), 0, math.sin(a)); n_ = V(-math.sin(a), 0, math.cos(a))
        if True: vs = [d * 1.7 + n_ * (.52 if k % 2 == 0 else .36), d * 1.7 - n_ * (.52 if k % 2 == 0 else .36), d * L, d * 1.8 + V(0, -.5, 0), d * 1.8 + V(0, .4, 0)]; q = add(mesh(vs, [(0, 2, 3), (3, 2, 1), (1, 2, 4), (4, 2, 0)]), g, 1, True, False)
        else: q = add(tube(spline([d * 1.7, d * 2.1 + n_ * .18, d * 2.55 - n_ * .18, d * L + n_ * .05], 7), lambda t: .34 * (1 - t) + .02, .20, seg=10), g, 1)
        q.parent = core
    fc = ball((0, 0, 0), 1.95, g, 1, scale=(1, .62, 1), seg=64); put(e, fc); dk = glow(0)
    def on(x, z): return V(x, -1.95 * .62 * math.sqrt(max(0, 1 - (x / 1.95) ** 2 - (z / 1.95) ** 2)) - .03, z)
    def dr(P, r): put(e, add(tube([on(x, z) for x, z in [tuple(q)[:2] for q in spline([(x, z, 0) for x, z in P], 7)]], lambda t: r * math.sin(math.pi * min(1, max(0, t * .94 + .03))) ** .5 + .01, seg=8), dk, 4, False))
    for s_ in (-1, 1): dr([(s_ * .35, .32), (s_ * .72, .16), (s_ * 1.12, .36)], .14); dr([(s_ * .30, .72), (s_ * .72, .92), (s_ * 1.18, .72)], .12); [dr([(s_ * (.55 + .22 * k), .16), (s_ * (.55 + .28 * k), -.04)], .085) for k in range(3)]; put(e, ball(on(s_ * 1.12, -.42) + V(0, .06, 0), .28, mat(.6), 3, False, scale=(1, .25, .8)))
    dr([(.10, .45), (-.08, -.05), (-.16, -.32), (.14, -.36)], .10); dr([(-.42, -.82), (-.15, -.92), (0, -.88), (.15, -.92), (.42, -.82)], .13); dr([(-.20, -1.10), (0, -1.17), (.20, -1.10)], .09)
    def step(f, t): core.rotation_euler = (0, TAU * t / 8, 0); o.rotation_euler = (0, 0, TAU * t); e.rotation_euler = (0, 0, math.radians(9) * math.sin(TAU * t))
    return step
@scene(40)
def lightning():
    w = mat(.95); bl = [(-3.0, .1, 3.3, 1.5), (-1.6, -.6, 4.4, 2.0), (1.1, -.6, 4.7, 2.3), (3.1, .1, 3.5, 1.6)]; cl = [ball((x, y, z), r, w, 0, seg=48) for x, y, z, r in bl] + [ball((0, -.7, 2.75), 1, w, 0, scale=(4.25, 1.9, 1.05), seg=48)]
    for o in cl[1:]: same(o, cl[0])
    A = [(-1.15, 2.4), (2.15, 2.4), (.70, -.75), (2.65, -.75), (-1.9, -7.2), (-.45, -2.35), (-2.35, -2.35)]; B_ = [(2.35, 2.2), (3.85, 2.2), (3.15, .55), (4.0, .55), (2.1, -3.0), (2.65, -.45), (1.9, -.45)]; D_ = [(-3.9, 2.2), (-2.5, 2.2), (-3.0, .7), (-2.2, .7), (-3.9, -2.6), (-3.45, -.3), (-4.2, -.3)]
    bs = [add(slab(p, .14, .06), glow(1.), 1, True, False) for p in (A, B_, D_)]; [setattr(o, 'location', (0, .6, 0)) for o in bs]; on = {0: set(range(0, 14)) | set(range(16, 19)), 1: {22, 23, 24, 26, 27, 28, 29, 30}, 2: {31, 32, 34, 35, 36, 37, 38}}
    def step(f, t):
        for i, o in enumerate(cl[:4]): x, y, z, r = bl[i]; k = 1 + .03 * math.sin(TAU * t + i * 1.6); o.scale = (r * k, r * k, r * k)
        for i, o in enumerate(bs): o.hide_render = f not in on[i]
    return step
@scene(40)
def trapper():
    w = glow(0.); n = 9; random.seed(5); C_ = V(-.4, 1.5, 3.6); sp = [(TAU * k / n + .17 + random.uniform(-.09, .09), 13) for k in range(n)]
    for a, L in sp: add(tube([C_, C_ + V(math.cos(a), 0, math.sin(a)) * L], .05, seg=6), w, 4, False)
    for q in range(8):
        R_ = .75 + q * 1.12 + q * q * .05; p = []
        for k in range(n):
            a0, a1 = sp[k][0], sp[(k + 1) % n][0] + (TAU if k == n - 1 else 0); r0 = R_ * (1 + .05 * math.sin(k * 2.3 + q)); r1 = R_ * (1 + .05 * math.sin(((k + 1) % n) * 2.3 + q))
            for u in range(8): u_ = u / 8; a = lerp(a0, a1, u_); r = lerp(r0, r1, u_) * (1 - .20 * math.sin(math.pi * u_)); p.append(C_ + V(math.cos(a), 0, math.sin(a)) * r)
        add(tube(p + [p[0]], .04, seg=6, cap=False), w, 4, False)
    b = mat(.05, .28); body = empty(); body.scale = (1.5,) * 3; parts = [ball((0, 0, -.9), 1.15, b, 1, scale=(1, 1, 1.28)), ball((0, -.1, .72), .78, b, 1, scale=(1, 1, .95))]
    for s_ in (-1, 1): parts += [ball((s_ * .25, -.76, .98), .17, glow(1), 2, False, seg=10), ball((s_ * .54, -.62, 1.02), .10, glow(1), 2, False, seg=10), add(tube([(s_ * .2, -.6, .5), (s_ * .28, -.8, .05)], lambda t: .12 * (1 - .8 * t), seg=8), b, 1)]
    hg = add(slab([(-.42, .15), (.42, .15), (.08, -.5), (.42, -1.15), (-.42, -1.15), (-.08, -.5)], .02), glow(1.), 3, False, False); hg.location = (0, -1.2, -.45); parts.append(hg); put(body, *parts); R2 = Redo(); th = Redo(); L = [(.55, 1.05, 1.7, 2.35, 2.2, 3.7), (.62, .85, 2.2, 1.35, 3.0, .7), (.62, .55, 2.2, .1, 2.9, -1.9), (.5, .35, 1.65, -.9, 1.85, -3.3)]
    def step(f, t):
        z = -1.0 + .55 * math.sin(TAU * t); body.location = (.12 * math.sin(TAU * t + 1), 0, z)
        for s_ in (-1, 1):
            for i, (x0, z0, x1, z1, x2, z2) in enumerate(L): q = .16 * math.sin(TAU * t * 2 + i * 1.7 + s_); o = R2((s_, i), tube(spline([(s_ * x0 * .6, -.2, z0 * .8), (s_ * x1, -.6, z1 + q), (s_ * (x1 * .35 + x2 * .65), -.4, lerp(z1, z2, .5) + q * .5), (s_ * x2, .2, z2 - q * .4)], 8), lambda u: .20 * (1 - u) + .07, seg=10), b, 1); o.parent = body
    return step
@scene(40)
def sixseven():
    e = empty((0, 0, .1)); e.scale = (.92, 1, 1.18); ft = 'C:/Windows/Fonts/ariblk.ttf'; a = text('67', 9.0, .16, .10, ft, mat(.9, .3), 0, .92); a.location = (0, -1.25, 0); b = text('67', 9.0, .95, .36, ft, mat(.75, .4), 1, .92); put(e, a, b)
    def step(f, t): e.rotation_euler = (math.radians(9), math.radians(-7 + 3 * math.sin(TAU * t)), math.radians(15) * math.sin(TAU * t))
    return step
@scene(40)
def serpent():
    longsword(6.4, -7.0, .66, 2.75); r = snake(2.35, 1.30, 1.15, -4.9, 1.35, .66, start=1.2, head=1.15); tg = tongue(r, 3, 1.3)
    for o in [o for o in r.children if o.type == 'MESH' and len(o.data.vertices) < 200]: o.scale = [k * 1.45 for k in o.scale]
    def step(f, t):
        r.rotation_euler = (0, 0, -t * TAU)
        for o in tg: o.hide_render = f % 20 not in (4, 5, 6, 7, 9, 10, 11, 12)
    return step
@scene(40)
def torii():
    e = empty((0, 0, -.1)); m = mat(.86); dk = mat(.5)
    for s_ in (-1, 1): put(e, add(tube([(s_ * 2.85, 0, -5.0), (s_ * 2.4, 0, 2.2)], .46, seg=20), m, 0), add(tube([(s_ * 2.86, 0, -5.1), (s_ * 2.83, 0, -4.2)], .62, seg=20), dk, 3))
    put(e, add(slab([(-3.6, .35), (3.6, .35), (3.6, 1.05), (-3.6, 1.05)], .22, .02), m, 0, True, False), add(slab([(-.32, 1.05), (.32, 1.05), (.32, 2.2), (-.32, 2.2)], .2, .02), m, 0, True, False)); X = [lerp(-4.4, 4.4, k / 24) for k in range(25)]; put(e, add(slab(([(x * .955, 2.1 + .04 * x * x) for x in X] + [(x, 3.0 + .055 * x * x) for x in X[::-1]]), .42, .02), m, 0, True, False), add(slab(([(x, 3.03 + .055 * x * x) for x in X] + [(x * 1.03, 3.62 + .062 * x * x) for x in X[::-1]]), .6, .02), dk, 3, True, False)); sun = add(slab([(3.3 * math.cos(TAU * k / 96), 3.3 * math.sin(TAU * k / 96)) for k in range(96)], .02), glow(1.), 1, False, False); sun.location = (0, 5, .7); R_ = Redo(); g1, g2 = glow(1.), glow(.55); bd = glow(0.); r = random.Random(4); W_ = [(i, x + r.uniform(-.3, .3), r.uniform(.35, .95) * k, g, r.random()) for i in range(7) for x, k, g in ((-.9, 1.3, 1), (1.0, 1.2, 1), (-2.85, .75, 0), (2.85, .75, 0))]
    def step(f, t):
        e.rotation_euler = (0, 0, math.radians(11) * math.sin(TAU * t))
        import lib; sun.hide_render = bool(lib.LOOK)
        for q, (i, x, w, g, p) in enumerate([] if lib.LOOK else W_): z = -5.75 - i * .36; k = 1 + .35 * math.sin(TAU * (t + p)); x_ = x + .22 * math.sin(TAU * (t + p * 3)); w_ = w * k * (1 - .06 * i); R_(q, tube([(x_ + w_ * u, 1, z + .03 * math.sin(u * 4 + q)) for u in (-1, -.6, 0, .6, 1)], lambda u: .115 * math.sin(math.pi * min(1, max(0, u * .96 + .02))) ** .6 + .005, .03, side=lambda i_: V(0, 0, 1), seg=8), g1 if g else g2, 1 if g else 0, False)
    return step
@scene(40)
def xtree():
    e = empty(); wh = mat(.95); put(e, add(lathe([(.62, -7.0), (.55, -4.6)]), mat(.5), 5)); random.seed(2)
    for i, (z, r, h) in enumerate(((-5.4, 4.1, 4.6), (-2.6, 3.25, 4.2), (.1, 2.35, 3.9))):
        seg = 72; prof = lambda u: r * u ** .82; vs, fs = [], []; NV = 12
        for j in range(NV + 1):
            u = j / NV
            for k in range(seg): a = TAU * k / seg; q = prof(max(.01, u)) * (1 + .07 * u * math.sin(a * 9 + i)); vs.append((math.cos(a) * q, math.sin(a) * q, z + h * (1 - u) - (.28 * (1 + math.sin(a * 9 + i)) if j == NV else 0)))
        for j in range(NV): fs += [(j * seg + k, j * seg + (k + 1) % seg, (j + 1) * seg + (k + 1) % seg, (j + 1) * seg + k) for k in range(seg)]
        vs += [(x * .92, y * .92, z + .05) for x, y, _ in vs[-seg:]]; fs.append(tuple(range(len(vs) - seg, len(vs)))); fs += [(NV * seg + k, NV * seg + (k + 1) % seg, (NV + 1) * seg + (k + 1) % seg, (NV + 1) * seg + k) for k in range(seg)]; put(e, add(mesh(vs, fs), mat(.82), 1))
        v2, f2 = [], []; NV = 7
        for j in range(NV + 1):
            u = j / NV * .62
            for k in range(seg): a = TAU * k / seg; dr = (.16 + .30 * max(0, math.sin(a * 7 + i * 2)) ** .7) if j == NV else 0; q = prof(max(.01, u + dr / h * .8)) + .13; v2.append((math.cos(a) * q, math.sin(a) * q, z + h * (1 - u) + .08 - dr))
        for j in range(NV): f2 += [(j * seg + k, j * seg + (k + 1) % seg, (j + 1) * seg + (k + 1) % seg, (j + 1) * seg + k) for k in range(seg)]
        put(e, add(mesh(v2, f2), wh, 0))
        for k in range((7, 5, 4)[i]): a = TAU * (k + .5 * i) / (7, 5, 4)[i]; o = ball((math.cos(a) * (r * .93), math.sin(a) * (r * .93), z + .62), .47, mat(.9, .25), (3, 6, 7)[(k + i) % 3], seg=20); o.parent = e
    s_ = empty((0, 0, 4.75)); s_.parent = e; m = mat(.9); s_.scale = (1.35,) * 3
    for k in range(5): a = TAU * k / 5 + math.pi / 2; d = V(math.cos(a), 0, math.sin(a)); n = V(-math.sin(a), 0, math.cos(a)); q = add(mesh([d * 1.15, n * .36 + d * .30, -n * .36 + d * .30, V(0, -.38, 0), V(0, .38, 0)], [(0, 1, 3), (2, 0, 3), (1, 0, 4), (0, 2, 4)]), m, 3 + 3, True, False); put(s_, q)
    R_ = Redo()
    def step(f, t): e.rotation_euler = (math.radians(6), 0, TAU * t); s_.rotation_euler = (0, 0, -TAU * t + math.radians(20) * math.sin(TAU * t)); snowfall(R_, t, 26, big=.16)
    return step
def striped(P, r, m, g0, g1, e, step_=26, tw=1, seg=72):
    n = len(P); F = []; N_ = V(0, 1, 0); fr, fw = [], []
    for i in range(n): T = (P[min(n - 1, i + 1)] - P[max(0, i - 1)]).normalized(); a = (N_ - T * N_.dot(T)).normalized(); b = T.cross(a); F += [P[i] + (a * math.cos(TAU * k / seg) + b * math.sin(TAU * k / seg)) * r for k in range(seg)]
    for i in range(n - 1):
        for k in range(seg): (fr if ((i / step_ + tw * k / seg) % 1) < .42 else fw).append((i * seg + k, i * seg + (k + 1) % seg, (i + 1) * seg + (k + 1) % seg, (i + 1) * seg + k))
    put(e, add(mesh(F, fr), m, g1), add(mesh(F, fw), m, g0), ball(P[-1], r, m, g0), ball(P[0], r, m, g0))
@scene(40)
def candycane():
    e = empty((0, 0, .1)); m = mat(.90, .25)
    for s_, y in ((-1, .8), (1, -.7)): striped(spline([(-s_ * 2.35, y, -6.3), (-s_ * 1.1, y, -3.6), (s_ * .55, y, -.9), (s_ * 2.75, y, 1.6), (s_ * 3.35, y, 3.9), (s_ * 2.15, y, 5.3), (s_ * .85, y, 4.35), (s_ * .80, y, 2.9)], 60), .78, m, 0, 1, e, 34, s_)
    bw = mat(.88)
    for s_ in (-1, 1): put(e, ball((s_ * 1.6, -2.0, -2.35), 1.35, bw, 3, scale=(1.2, .5, .80)), ball((s_ * 1.75, -2.65, -2.35), .60, mat(.25), 3, True, scale=(1.3, .3, .5)), add(tube(spline([(s_ * .2, -1.9, -2.8), (s_ * 1.0, -1.95, -4.2), (s_ * 1.0, -1.95, -5.6), (s_ * 1.8, -1.95, -6.9)]), [.44 + .16 * k / 36 for k in range(37)], .12, side=lambda i: V(1, 0, .15 * s_), seg=10), bw, 3))
    put(e, ball((0, -2.4, -2.4), .70, bw, 3, scale=(.95, .8, 1.05)))
    def step(f, t): e.rotation_euler = (0, math.radians(3) * math.sin(TAU * t), math.radians(24) * math.sin(TAU * t))
    return step
_cross = S['cross'][0]
@scene(40)
def cross():
    r_ = _cross(); e = [o for o in bpy.data.objects if o.type == 'EMPTY'][0]; rs = rosehead(1.28, mat(.88), 1, 18); rs.location = (0, -.7, -.25); rs.rotation_euler = (math.radians(80), 0, 0); lf = mat(.75); put(e, rs)
    for a, L in ((28, 1.5), (150, 1.5), (-38, 1.35), (215, 1.35)): put(e, leafat((1.0 * math.cos(math.radians(a)), -.75, -.1 + 1.0 * math.sin(math.radians(a))), a, L, lf, 3))
    P = [V(math.cos(u * TAU * 2.2 + 2) * .95, math.sin(u * TAU * 2.2 + 2) * .8, lerp(-5.0, -1.2, u)) for u in [k / 90 for k in range(91)]]; put(e, add(tube(P, .17, seg=8), mat(.6), 3))
    return r_
@scene(48)
def cyber():
    e = empty((0, 0, .2)); sh = mat(.55, .28); dk = glow(.0); A, B, C_ = 3.35, 3.0, 3.9
    def sup(x_, y_, z_, k=1.): p = .78; f = lambda v: math.copysign(abs(v) ** p, v); return V(f(x_) * A * k, f(y_) * B * k, f(z_) * C_ * k)
    bpy.ops.mesh.primitive_uv_sphere_add(segments=128, ring_count=80, radius=1); o = bpy.context.object; me = o.data.copy(); bpy.data.objects.remove(o)
    for v in me.vertices: q = sup(*v.co); j = smooth(-.6, -3.2, q.z); v.co = V(q.x * (1 - .34 * j), q.y * (1 - .15 * j), q.z)
    put(e, add(me, sh, 0))
    def at(x, z, k=1.0):
        """The point of the shell in front of (x, z)."""
        p = .78; j = smooth(-.6, -3.2, z); X = abs(x / (1 - .34 * j)) / A; Z = abs(z) / C_; r = max(0, 1 - X ** (2 / p) - Z ** (2 / p)); return V(x, -(r ** (p / 2)) * B * (1 - .15 * j) - k * .12, z)
    n = 40; vs = [at(lerp(-2.75, 2.75, i / n), lerp(-1.05, 1.55, j / 20) + .12 * (1 - (lerp(-1, 1, i / n)) ** 2), 1) for j in range(21) for i in range(n + 1)]; put(e, add(mesh(vs, [(j * (n + 1) + i, j * (n + 1) + i + 1, (j + 1) * (n + 1) + i + 1, (j + 1) * (n + 1) + i) for j in range(20) for i in range(n)]), dk, 4, True, False))
    bo = [vs[i] for i in range(n + 1)] + [vs[j * (n + 1) + n] for j in range(1, 21)] + [vs[20 * (n + 1) + i] for i in range(n - 1, -1, -1)] + [vs[j * (n + 1)] for j in range(19, -1, -1)]; put(e, add(tube([p + V(0, -.06, 0) for p in bo], .06, seg=8), sh, 0, False))
    for s_ in (-1, 1):
        q = add(lathe([(1.25, -.30), (1.25, .12), (.95, .34), (.001, .36)], 48), sh, 0); q.rotation_euler = (0, math.radians(90 * s_), 0); q.location = (s_ * 3.2, .3, .3); r_ = ring(.80, .12, glow(1.), 3, False); r_.rotation_euler = (0, math.radians(90), 0); r_.location = (s_ * 3.60, .3, .3); put(e, q, r_); put(e)
        put(e, add(tube([at(s_ * 1.15, z, 1.1) for z in [lerp(1.95, 3.35, k / 10) for k in range(11)]], .10, seg=8), glow(1.), 3, False))
    for k in range(3): z = -1.95 - k * .42; w = 1.0 - .2 * k; put(e, add(tube([at(x, z, .9) for x in [lerp(-w, w, q / 12) for q in range(13)]], .10, seg=8), dk, 4, False))
    for s_ in (-1, 1): put(e, add(tube([at(s_ * x, z, .8) for x, z in ((2.55, -1.0), (2.0, -1.9), (1.25, -2.7))], .09, seg=8), glow(1.), 3, False))
    R_ = Redo(); px = glow(1.); n2 = 60
    def step(f, t):
        e.rotation_euler = (math.radians(3) * math.sin(TAU * t + 1), 0, math.radians(26) * math.sin(TAU * t)); o = R_('f', tube([at(lerp(-2.35, 2.35, k / n2), .34 + .10 * (1 - lerp(-1, 1, k / n2) ** 2), 1.9) for k in range(n2 + 1)], lambda u: .17 * math.sin(math.pi * min(1, max(0, u * .96 + .02))) ** .35 + .12 * math.exp(-((u - (.5 + .5 * math.sin(TAU * t * 2))) / .07) ** 2) + .01, .05, side=lambda i: V(0, 0, 1), seg=8), px, 1, False); o.parent = e
    e.location = (0, 0, -.2); e.scale = (1.16,) * 3; return step

_inf = S['inferno'][0]
@scene(40)
def inferno():
    st = _inf(); e = [o for o in bpy.data.objects if o.type == 'EMPTY' and len(o.children) > 5][0]; e.scale = (1.16,) * 3; e.location = (0, 0, -1.9); dk = glow(0)
    for o in list(bpy.data.objects):
        if o.type != 'MESH' or not o.parent: continue
        if o.color[1] * 255 == 4 or abs(o.color[1] * 255 - 4) < .5:
            if abs(abs(o.location.x) - .82) < .01: s_ = 1 if o.location.x > 0 else -1; o.scale = (.72, .30, .50); o.rotation_euler = (0, math.radians(20 * s_), 0); o.location.z = -.02
        if abs(o.color[1] * 255 - 1) < .5 and abs(abs(o.location.x) - .82) < .01: o.location.z = -.10
    for s_ in (-1, 1): put(e, add(tube(spline([(s_ * .16, -2.32, .18), (s_ * .62, -2.36, .44), (s_ * 1.12, -2.12, .72), (s_ * 1.52, -1.55, .80)], 6), lambda t: .15 * math.sin(math.pi * min(1, t * .9 + .08)) + .03, seg=10), mat(.86), 0))
    for P in ([(.55, 1.95), (.35, 1.55), (.62, 1.28), (.42, .98), (.55, .78)], [(.62, 1.28), (.92, 1.12), (.98, .90)], [(-1.25, 1.15), (-1.0, .95), (-1.15, .70)]): put(e, add(tube([(x, -math.sqrt(max(.1, 1 - (x / 2.1) ** 2 - (z / 2.25) ** 2)) * 2.42 - .05, z) for x, z in P], lambda t: .075 * (1 - .8 * t) + .012, seg=6), dk, 4, False))
    return st
_dr = S['dragon'][0]
@scene(48)
def dragon():
    st = _dr(); hd = [o for o in bpy.data.objects if o.type == 'EMPTY' and o.parent][0]; hd.scale = (1.5,) * 3; jw = hd.children[1]; jw.rotation_euler = (math.radians(24), 0, 0); jw.location = (0, .1, -.12); mo = add(tube([(0, .1, -.22), (0, -.6, -.36), (0, -1.35, -.55)], [.42, .38, .22], [.16, .18, .14], side=lambda i: V(1, 0, 0), seg=14), glow(.0), 4, False); put(hd, mo); tg = add(tube(spline([(0, -.3, -.45), (0, -1.1, -.62), (0, -1.75, -.60), (0, -2.1, -.38)]), lambda t: .20 * (1 - .6 * t), .05, side=lambda i: V(1, 0, 0), seg=10), glow(1.), 3, False); put(hd, tg)
    def step(f, t): st(f, t); hd.rotation_euler = (math.radians(4 + 3 * math.sin(TAU * t)), 0, math.radians(-46 + 9 * math.sin(TAU * t + .8))); hd.location = hd.location + V(.35, -.6, .15)
    return step
_king = S['king'][0]
def _solo(e, st): e.location = (0, 0, -.1); e.scale = (1.12,) * 3; return st
@scene(40)
def king():
    st = _king(); e = [o for o in bpy.data.objects if o.type == 'EMPTY'][0]; ms = [o for o in e.children if len(o.data.vertices) > 500]; bl = mat(.80, .22)
    for i, o in enumerate(ms):
        if i in (1, 3): o.data.materials[0] = dress(bl, 1) or bl; o.color = (o.color[0], 1 / 255, 1., 1)
    return _solo(e, st)
    p = empty((2.35, -2.6, -5.0)); w = mat(.92, .25); P = [(1.05, 0), (1.05, .35), (.80, .5), (.62, .8), (.42, 1.4), (.40, 2.0), (.68, 2.15), (.68, 2.3), (.40, 2.4)]; put(p, add(lathe(P, 48), w, 5), ball((0, 0, 3.0), .74, w, 5)); p.rotation_euler = (math.radians(8), math.radians(-78), math.radians(18)); p.location = (3.5, -2.4, -5.15); p.scale = (.72,) * 3
    e.location = (-.65, 0, -.1); e.scale = (1.06,) * 3; return st
_tide = S['tide'][0]
@scene(40)
def tide():
    st = _tide(); W_ = glow(1.); D_ = glow(.62); R_ = Redo(); crest = [(-5.6, .2), (-4.6, 2.9), (-3.2, 4.5), (-1.4, 5.3), (.6, 5.1), (2.0, 4.1), (2.7, 2.9), (2.45, 1.8), (1.75, 1.45)]; C_ = spline([(x, 0, z) for x, z in crest], 14); n = len(C_); r = random.Random(3); B = []
    for i in range(0, n, 3): u = i / (n - 1); B.append((i, (.34 + .62 * math.sin(min(1, u * 1.25) * math.pi / 2) ** 1.4) * (1 - .55 * max(0, u - .82) / .18) * r.uniform(.86, 1.12), r.uniform(-.12, .12), r.random()))
    K = [(.40, 1.25, -118), (.52, 1.55, -112), (.64, 1.7, -104), (.76, 1.5, -92), (.88, 1.05, -70)]
    def disc2(k, x, z, rr, m, g, y): o = R_(k, slab([(rr * math.cos(TAU * q / 28), rr * math.sin(TAU * q / 28)) for q in range(28)], .02), m, g, True); o.location = (x, y, z); same_(o, R_.o[('b' if g == 2 else 'd', 0)]) if ('b' if g == 2 else 'd', 0) in R_.o else None; return o
    def step(f, t):
        st(f, t)
        for k, o in list(bpy.data.objects.items()):
            pass
        for o in OLD: o.hide_render = True
        b = .16 * math.sin(TAU * t)
        for j, (i, rr, off, p) in enumerate(B): c = C_[i]; k = 1 + .10 * math.sin(TAU * (t + p)); disc2(('b', j), c.x + off, c.z + b + off, rr * k, W_, 2, 1.2)
        for j, (i, rr, off, p) in enumerate(B[4:]): c = C_[i]; d = (V(-.3, 0, .6) - c); d.normalize(); k = 1 + .10 * math.sin(TAU * (t + p + .3)); disc2(('d', j), c.x + d.x * .62 * rr, c.z + d.z * .62 * rr + b, rr * k * .95, D_, 1, 1.6)
        for j, (u, L, a) in enumerate(K):
            c = C_[int(u * (n - 1))]; a = math.radians(a + 7 * math.sin(TAU * t + j))
            for q in range(5): v = q / 4; x, z = c.x + L * v * math.cos(a + .5 * v), c.z + L * v * math.sin(a + .5 * v) - .15; disc2(('c', j, q), x, z + b, .40 * (1 - .62 * v), W_, 2, 1.1)
        for j in range(9): u = (j / 9 + t) % 1; disc2(('p', j), 2.7 + 1.9 * u + .3 * math.sin(j * 3), 3.6 + 1.5 * math.sin(u * math.pi) - 3.6 * u * u, .16 * (1 - .5 * u) + .04 * (j % 3), W_, 2, 1.0)
        for j, (x0, z0, w) in enumerate(((-3.4, -4.35, 1.1), (.6, -4.55, .8), (3.3, -4.2, 1.2), (-1.6, -5.9, 1.3), (2.2, -6.2, 1.0), (-4.2, -6.9, .8))): x = x0 + .35 * math.sin(TAU * t + j * 2); R_(('w', j), tube([(x + w * q, 0, z0 + .16 * math.cos(q * 1.5) + .08 * math.sin(TAU * t + j)) for q in (-1, -.5, 0, .5, 1)], lambda v: .15 * math.sin(math.pi * min(1, max(0, v * .96 + .02))) ** .7 + .01, .02, side=lambda i_: V(0, 0, 1), seg=8), W_, 2, False).location = (0, .2, 0)
    bpy.context.view_layer.update(); st(0, 0.); OLD = []
    for o in bpy.data.objects:
        if o.type == 'MESH' and abs(o.color[1] * 255 - 2) < .5 and abs(o.location.x - 1.9) > .01: OLD.append(o)
    OLD += [o for o in bpy.data.objects if o.type == 'MESH' and abs(o.location.x - 1.9) < .01]        # the painted sky has its own sun
    return step
@scene(40)
def tattoo():
    """White ink on black: a thin sword, a pale snake wound round its grip and the top of the blade."""
    gz = longsword(6.4, -7.4, .58, 2.6, mat(.8)); pit = 2.7; ang = lambda z: -math.pi / 2 + (z - gz) / pit * TAU; z0, z1 = -3.6, gz + 1.45; r = snake((z1 - z0) / pit, .98, .98, z0, z1, .60, 1, mat(.92, .75, bump=diamonds(7, 84)), start=ang(z0), head=1.2); tg = tongue(r, 3, .95)
    def step(f, t):
        r.rotation_euler = (0, 0, math.radians(11) * math.sin(TAU * t)); r.location = (0, 0, .06 * math.sin(TAU * t + 1))
        for o in tg: o.hide_render = f % 20 not in (4, 5, 6, 7, 9, 10, 11)
    return step

_reap = S['reaper'][0]
@scene(40)
def reaper():
    """The robe torn: long rags at the hem, holes, deep folds."""
    st = _reap(); e = [o for o in bpy.data.objects if o.type == 'EMPTY'][0]
    for o in e.children:
        if o.type == 'MESH' and abs(abs(o.location.x) - .36) < .01: o.location.x *= 1.1
    def step(f, t):
        st(f, t)
        for o in bpy.data.objects:
            if o.type == 'MESH' and len(o.data.vertices) == 120 * 45:
                n = len(o.data.vertices); a = np.empty(n * 3, np.float32); o.data.vertices.foreach_get('co', a); a = a.reshape(-1, 3); ang = np.arctan2(a[:, 0], -a[:, 1]); z = a[:, 2]; v = np.clip((1.2 - z) / 6.6, 0, 1); k = v ** 1.6; rag = np.abs(np.sin(ang * 4.5 + 1.1)) ** .7 * 1.5 + np.abs(np.sin(ang * 10.5 + 2 + .35 * np.sin(TAU * t))) * .8 + .35 * np.sin(ang * 23); fold = .11 * np.sin(ang * 14 + 2.2 * np.sin(z * .8)) + .06 * np.sin(ang * 27 + z * 1.7); a[:, 2] -= k * (rag - .6) * 1.15; a[:, 0] *= 1 + fold * v; a[:, 1] *= 1 + fold * v; o.data.vertices.foreach_set('co', a.ravel()); o.data.update()
        for o in e.children:
            if o.type == 'MESH' and abs(o.color[1] * 255 - 1) < .5: o.scale = [q * 1.45 for q in o.scale]
    return step

_sak = S['sakura'][0]
@scene(40)
def sakura():
    """Fewer blossoms, the sword on top of the branch."""
    before = set(bpy.data.objects); st = _sak(); bl = [o for o in bpy.data.objects if o.type == 'EMPTY' and len(o.children) > 9]; drop = bl[3:12:2] + [b for b in bl if abs(b.location.x) < .8 and b.location.z < 1]
    for b in set(drop):
        for c in b.children: c.hide_render = True
        b.scale = (.001,) * 3
    for b in bl:
        if b not in drop: b.scale = [k * 1.22 for k in b.scale]; b.location.y += .6
    k = [o for o in bpy.data.objects if o.type == 'EMPTY' and abs(o.rotation_euler[1] - math.radians(13)) < 1e-4][0]; k.location = (.1, -2.6, .3); k.scale = (1.45, 1.2, 1.1); return st
_gin = S['ginger'][0]
@scene(40)
def ginger():
    """With a candy cane for a sword."""
    st = _gin(); arm = min([o for o in bpy.data.objects if o.type == 'EMPTY' and o.parent and abs(o.location.x - 1.1) < .01], key=lambda o: abs(o.location.x - 1.1)); q = V(math.cos(math.radians(28)), 0, math.sin(math.radians(28))) * 2.45; e = empty(q); e.parent = arm; e.rotation_euler = (0, math.radians(-10), 0); striped(spline([(0, -.75, -1.5), (0, -.75, 1.4), (.05, -.75, 3.3), (.55, -.75, 4.1), (1.25, -.75, 4.0), (1.5, -.75, 3.2)], 40), .36, mat(.9, .25), 2, 3, e, 26, 1); return st
_sle = S['sleigh'][0]
@scene(48)
def sleigh():
    """Heaped with presents."""
    st = _sle(); e = [o for o in bpy.data.objects if o.type == 'EMPTY' and len(o.children) > 12][0]
    for o in e.children:
        if o.type == 'MESH' and abs(o.color[1] * 255 - 3) < .5: o.hide_render = True
        if o.type == 'MESH' and abs(o.location.z - 0) < .01 and len(o.data.vertices) == 25 * 8: o.hide_render = True
    def gift(x, y, z, w, h, a, gr):
        p = empty((x, y, z)); p.rotation_euler = (0, 0, math.radians(a)); p.parent = e; b = [(sx * w, sy * w, sz * h) for sz in (0, 1) for sx, sy in ((-1, -1), (1, -1), (1, 1), (-1, 1))]; put(p, add(mesh(b, [(0, 1, 5, 4), (1, 2, 6, 5), (2, 3, 7, 6), (3, 0, 4, 7), (4, 5, 6, 7)]), mat(.85), gr, True, False)); k = 1.02
        for q in ([(-.18, -1, 0), (.18, -1, 0), (.18, -1, 1), (-.18, -1, 1)], [(1, -.18, 0), (1, .18, 0), (1, .18, 1), (1, -.18, 1)], [(-1, .18, 0), (-1, -.18, 0), (-1, -.18, 1), (-1, .18, 1)], [(-.18, -1, 1.01), (.18, -1, 1.01), (.18, 1, 1.01), (-.18, 1, 1.01)], [(-1, -.18, 1.01), (1, -.18, 1.01), (1, .18, 1.01), (-1, .18, 1.01)]): put(p, add(mesh([(u * w * k, v * w * k, s_ * h * 1.01) for u, v, s_ in q], [(0, 1, 2, 3)]), mat(.9), 2, False, False))
        for s_ in (-1, 1): put(p, ball((s_ * .26, 0, h + .18), .28, mat(.9), 2, seg=14, scale=(1.2, .5, .7)))
    for g in ((-1.75, -.3, .45, .80, 2.3, 14, 4), (-.35, -.55, .45, .72, 1.7, -12, 0), (-.9, .55, .45, .75, 3.1, 30, 5), (.95, .4, .45, .66, 2.4, 8, 4), (-1.2, -.2, 2.75, .58, 1.2, -20, 0), (.15, .2, 2.2, .55, 1.25, 24, 5)): gift(*g)
    e.scale = (1.14,) * 3; return st
