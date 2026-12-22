from lib import *
from scenes import S, scene, longsword
from scenes2 import empty, put, ring, rock, Redo, flame, studio, chrome, crystal, ball
from scenes3 import rosehead, leafat, quadleaf, _ball, same_
def circle(r, n=96): return [(r * math.cos(TAU * k / n), r * math.sin(TAU * k / n)) for k in range(n)]
def dots(P, r, m, group, seed=0):
    """Many small beads as one thing."""
    vs, fs = [], []; O = [V(1, 0, 0), V(-1, 0, 0), V(0, 1, 0), V(0, -1, 0), V(0, 0, 1), V(0, 0, -1)]; T = [(0, 2, 4), (2, 1, 4), (1, 3, 4), (3, 0, 4), (2, 0, 5), (1, 2, 5), (3, 1, 5), (0, 3, 5)]
    for p, k in P: b = len(vs); vs += [V(*p) + o * r * k for o in O]; fs += [tuple(b + q for q in t) for t in T]
    return add(mesh(vs, fs), m, group, False, False)
@scene(48)
def nebula():
    random.seed(11); tilt = empty((0, 0, .2)); tilt.rotation_euler = (math.radians(58), math.radians(-28), 0); e = empty(); e.parent = tilt; A_, B_, C_ = [], [], []
    for i in range(5200):
        r = random.expovariate(1 / 1.55) + .15
        if r > 5.6: continue
        arm = random.randrange(2) * math.pi; sp = math.log(r + .5) * 2.55; w = random.gauss(0, .24 + .05 * r) if random.random() < .86 else random.uniform(-1.6, 1.6); a = arm + sp + w; z = random.gauss(0, .10 + .30 * math.exp(-(r / .8) ** 2)); p = (math.cos(a) * r, math.sin(a) * r, z); q = abs(w)
        (A_ if q < .16 and random.random() < .7 or r < .7 else B_ if q < .42 else C_).append((p, random.uniform(.6, 1.35)))
    put(e, dots(A_, .078, glow(1.), 0), dots(B_, .066, glow(.6), 0), dots(C_, .056, glow(.35), 1)); co = ball((0, 0, 0), .42, glow(1.), 2, False); co.parent = e; bg = []
    for i in range(26): bg.append(((random.uniform(-4.8, 4.8), 5, random.uniform(-7.6, 7.6)), random.uniform(.6, 1.2)))
    st = dots(bg, .06, glow(1.), 2)
    def step(f, t): e.rotation_euler = (0, 0, t * math.pi)       # two arms: half a turn is the whole loop
    return step
@scene(40)
def cyber():
    studio(); e = empty((0, 0, .2)); m = chrome()
    def thorn(p, w, k=.5): o = add(tube(spline(p, 10), lambda t: w * math.sin(math.pi * min(1, t * .98 + .02)) ** .8 + .012, lambda t: .55 * w * math.sin(math.pi * min(1, t * .98 + .02)) ** .8 + .012, side=lambda i: V(1, 0, .001) if False else None, seg=14) if False else tube(spline(p, 10), lambda t: w * max(0, math.sin(math.pi * (t ** k))) ** .8 + .012, seg=14), m, 0, True); o.parent = e; return o
    for s_ in (-1, 1):
        for p, w in (([(s_ * .1, 0, -.4), (s_ * 1.5, 0, .3), (s_ * 2.9, 0, 1.7), (s_ * 3.4, 0, 3.6)], .40), ([(s_ * .3, 0, .4), (s_ * 1.3, 0, 1.6), (s_ * 1.5, 0, 3.0), (s_ * 1.0, 0, 4.5)], .32), ([(s_ * .1, 0, -.6), (s_ * 1.7, 0, -.5), (s_ * 3.2, 0, -1.2), (s_ * 4.3, 0, -.4)], .34), ([(s_ * .2, 0, -.9), (s_ * 1.3, 0, -1.7), (s_ * 1.9, 0, -3.0), (s_ * 1.3, 0, -4.4)], .32), ([(s_ * 1.9, 0, .7), (s_ * 2.9, 0, .5), (s_ * 3.9, 0, 1.2)], .20), ([(s_ * 1.4, 0, -1.8), (s_ * 2.5, 0, -2.2), (s_ * 3.3, 0, -3.3)], .22), ([(s_ * 1.4, 0, 2.2), (s_ * 2.2, 0, 2.8), (s_ * 2.3, 0, 4.1)], .20)): thorn(p, w)
    thorn([(0, -.1, 5.9), (0, -.15, 2.4), (0, -.2, -2.4), (0, -.1, -6.6)], .52, .62); put(e, ball((0, -.35, .15), .62, m, 0, scale=(1, .7, 1.5)))
    def step(f, t): e.rotation_euler = (math.radians(6) * math.cos(TAU * t), 0, math.radians(34) * math.sin(TAU * t))
    return step
def craters(o, seed, n, big):
    random.seed(seed); C = [(Vector((random.gauss(0, 1), random.gauss(0, 1), random.gauss(0, 1))).normalized(), random.uniform(.08, big)) for _ in range(n)]; me = o.data
    for v in me.vertices:
        d = v.co.normalized(); h = 0
        for c, r in C: q = (d - c).length / r; h += (-.55 * r * (1 - q * q) if q < .85 else .22 * r * math.exp(-((q - 1.02) / .16) ** 2)) if q < 1.6 else 0
        v.co = d * (1 + h * .55 + .012 * noise.noise(d * 7))
@scene(48)
def bloodmoon():
    e = empty((0, 0, 1.2)); mo = ball((0, 0, 0), 3.7, mat(.86), 1, seg=128); craters(mo, 7, 46, .34); mo.parent = e; R_ = Redo(); k = glow(0)
    B_ = [([(5.6, -5, -3.2), (3.4, -5, -2.2), (1.6, -5, -1.9), (-.2, -5, -1.1), (-1.9, -5, -1.2)], .26), ([(2.6, -5, -2.0), (1.9, -5, -.6), (2.1, -5, .8), (1.5, -5, 2.0)], .15), ([(.6, -5, -1.45), (.2, -5, -2.5), (-.7, -5, -3.0)], .12), ([(3.6, -5, -2.3), (3.3, -5, -3.5), (2.5, -5, -4.2)], .14), ([(2.0, -5, .2), (3.0, -5, 1.1), (3.2, -5, 2.0)], .09), ([(-.6, -5, -1.0), (-1.0, -5, -.2), (-.8, -5, .7)], .08)]
    for p, w in B_: add(tube(spline(p, 9), lambda t, w=w: w * (1 - .82 * t), seg=8), k, 4, False)
    cr = add(slab([tuple(v)[:2] for v in spline([(-.62, 1.02, 0), (-.30, 1.18, 0), (-.05, .95, 0), (.30, .55, 0), (.62, -.05, 0), (.95, -.75, 0), (.55, -.45, 0), (.25, -.20, 0), (-.10, -.12, 0), (-.40, .20, 0), (-.50, .60, 0), (-.98, .82, 0)], 5, True)][::-1], .02), k, 4, False, False); cr.location = (1.2, -5, -1.25); ey = ball((.80, -5.3, -.28), .07, glow(1.), 1, False, seg=8)
    drips = [(-2.6, -2.6, 1.1), (-1.5, -3.35, 1.9), (-.3, -3.7, 1.2), (.7, -3.62, 2.3), (1.9, -3.15, 1.4), (2.8, -2.4, .9)]
    def step(f, t):
        mo.rotation_euler = (0, 0, math.radians(8) * math.sin(TAU * t))
        for i, (x, z, L) in enumerate(drips): l = L * (.86 + .14 * math.sin(TAU * t + i * 1.6)); o = R_(('d', i), tube([(x, -.4, z + .35), (x, -.4, z - l * .5), (x, -.4, z - l), (x, -.4, z - l - .28)], [.20, .12, .19, .02], seg=12), mat(.86) if ('d', i) not in R_.o else R_.o[('d', i)].data.materials[0], 1, False); o.parent = e; same_(o, mo)
        for i, (x, L, ph) in enumerate(((-1.5, 1.9, .0), (.7, 2.3, .5), (1.9, 1.4, .75))): u = (t + ph) % 1; q = R_(('q', i), _ball(.15), glow(.5), 1, False, hide=u > .85); q.parent = e; q.location = (x, -.4, -3.6 - L - 3.6 * u * u)
        for i in range(4):
            u = (t + i * .26) % 1; x = lerp(-5.4, 5.4, u) ; z = 3.6 + .8 * math.sin(u * 6 + i * 2) - i * .9; fl = math.sin(TAU * t * 6 + i * 2) * .30; s_ = .8 - .1 * i
            R_(('b', i), tube(spline([(x - .85 * s_, -4, z + fl), (x - .40 * s_, -4, z + .20), (x - .12 * s_, -4, z), (x + .12 * s_, -4, z), (x + .40 * s_, -4, z + .20), (x + .85 * s_, -4, z + fl)], 5), lambda v: .16 * math.sin(v * math.pi) ** .7 + .012, .05, side=lambda i_: V(0, 0, 1), seg=8), k, 4, False)
        o = R_('h', _ball(0.001), k, 4, False)
    return step
def fir(x, z, h, w, m, group=0, y=0., n=6, snow=None, seg=40):
    """A spruce: skirts of branches with a ragged edge; snow on each when given."""
    out = []
    for i in range(n):
        t = i / (n - 1); r = w * (1 - t) ** .85 + w * .16; zz = z + h * (.10 + .78 * t); hh = h * .30 * (1 - .35 * t); vs, fs = [(x, y, zz + hh)], []
        for k in range(seg): a = TAU * k / seg; q = 1 + .16 * math.sin(a * 9 + i * 1.7); vs.append((x + math.cos(a) * r * q, y + math.sin(a) * r * q, zz - .10 * hh * (1 + math.sin(a * 9 + i * 1.7))))
        fs = [(0, 1 + k, 1 + (k + 1) % seg) for k in range(seg)]; out.append(add(mesh(vs, fs), m, group))
        if snow: vs2 = [(x, y - .05, zz + hh * 1.02)] + [(x + (vx - x) * .72, y + (vy - y) * .72 - .05, lerp(zz + hh, vz, .70)) for vx, vy, vz in vs[1:]]; out.append(add(mesh(vs2, fs), snow, 2, True))
    return out
@scene(48)
def aurora():
    wh = mat(.9); R_ = Redo(); gl = {v: glow(v) for v in (.30, .62, 1.)}
    for x, z, h, w, y in ((-4.3, -8.4, 6.6, 1.35, -1), (-2.5, -8.6, 4.4, 1.05, 0), (-.9, -8.4, 3.0, .85, 1), (1.1, -8.6, 3.5, .9, 1), (2.7, -8.6, 5.2, 1.15, 0), (4.5, -8.4, 7.6, 1.45, -1)): fir(x, z, h, w, wh, 0, y)
    st = [((random.Random(i).uniform(-4.8, 4.8), 6, random.Random(i + 99).uniform(-1, 7.7)), random.Random(i + 7).uniform(.5, 1.2)) for i in range(34)]; dots(st, .06, glow(1.), 2); N = 120
    def curtain(k, t, z0, amp, ph, tall, y, g):
        parts = {.30: ([], []), .62: ([], []), 1.: ([], [])}
        for i in range(N):
            u = i / (N - 1); x = lerp(-5.3, 5.3, u); z = z0 + amp * math.sin(u * 5.2 + ph + math.sin(TAU * t) * .55) + .35 * math.sin(u * 13 + ph * 2 + TAU * t); L = tall * (.62 + .16 * math.sin(u * 7 + ph + TAU * t) + .12 * math.sin(u * 17 + ph * 3 - TAU * t) + .10 * math.sin(u * 61 + ph)); L = max(.5, L); w = .045
            for v, a, b in ((1., 0, .24), (.62, .24, .60), (.30, .60, 1.)): vs, fs = parts[v]; q = len(vs); vs += [(x - w, y, z + L * a), (x + w, y, z + L * a), (x + w * (1 - .5 * (v < .5)), y, z + L * b), (x - w * (1 - .5 * (v < .5)), y, z + L * b)]; fs.append((q, q + 1, q + 2, q + 3))
        for v, (vs, fs) in parts.items(): R_((k, v), mesh(vs, fs), gl[v], g, False)
    def step(f, t): curtain('a', t, -.2, 1.25, .4, 5.2, 3, 1); curtain('b', t, 2.4, .9, 2.6, 4.2, 4, 3)
    return step

# ---------------------------------------------------------------- small and simple: rose, clover, cross, cat
@scene(40)
def rose():
    e = empty((0, 0, 0)); h = rosehead(2.05, mat(.88), 0, 22, .92); h.location = (.1, -.3, 2.3); h.rotation_euler = (math.radians(46), 0, 0); st = mat(.55); P = spline([(.1, 0, 2.3), (-.15, 0, .4), (.15, 0, -2.4), (-.25, 0, -5.9)], 14); put(e, h, add(tube(P, .15, seg=10), st, 0)); lf = mat(.75)
    for k, s_ in ((9, 1), (17, -1), (26, 1), (34, -1)): p = P[k]; put(e, add(tube([p, p + V(s_ * .22, -.05, .06), p + V(s_ * .42, -.05, .20)], lambda t: .10 * (1 - t) + .01, seg=6), st, 0, False))
    for p, a, L in ((P[20], 34, 2.3), (P[27], 148, 2.0), (P[23], 160, 1.1), (P[31], 22, 1.2)): put(e, leafat(p + V(0, -.12, 0), a, L, lf, 0))
    for k in range(5): a = TAU * k / 5; o = add(quadleaf(1.25, .26, -.5, .3), st, 0, True, False); o.location = (.1, -.1, 1.7); o.rotation_euler = (0, math.radians(20), a); o.parent = e
    random.seed(4); pm = mat(.88); pt = [(add(quadleaf(.66, .30, .3, .5), pm, 0, True, False), .1 + i / 3, x, i * 2.) for i, x in enumerate((-1.6, 1.5, .3))]
    def step(f, t):
        e.rotation_euler = (0, math.radians(1.6) * math.sin(TAU * t), math.radians(16) * math.sin(TAU * t))
        for o, p0, x, r in pt: u = (p0 + t) % 1; o.location = (x * (.3 + .9 * u) + .5 * math.sin(u * 7 + r), -1.2, 2.2 - u * 10.6); o.rotation_euler = (r + u * 6, u * 5 + r, r + u * 4)
    return step
@scene(40)
def clover():
    e = empty((0, 0, .5)); m = mat(.86); H_ = []
    for k in range(60): a = TAU * k / 60; H_.append((16 * math.sin(a) ** 3 / 16, (13 * math.cos(a) - 5 * math.cos(2 * a) - 2 * math.cos(3 * a) - math.cos(4 * a)) / 16))
    for k in range(4):
        g = empty(); g.parent = e; g.rotation_euler = (0, math.radians(45 + 90 * k), 0); R_ = 1.42; n = len(H_); C_ = V(0, -.30, 1.35); vs = [C_] + [V(x * R_ * 1.12, -.02 - .10 * abs(x), y * R_ * 1.12 + 1.80) for x, y in H_]; mid = [V(x * R_ * .62, -.36, y * R_ * .62 + 1.66) for x, y in H_]; vs += mid; fs = [(0, 1 + n + i, 1 + n + (i + 1) % n) for i in range(n)] + [(1 + n + i, 1 + i, 1 + (i + 1) % n, 1 + n + (i + 1) % n) for i in range(n)]; put(g, add(mesh(vs, fs), m, 0)); put(g, add(tube([(0, -.40, .35), (0, -.44, 1.6), (0, -.30, 2.5)], lambda t: .055 * (1 - .7 * t), seg=6), mat(.25), 0, False))
    put(e, add(tube(spline([(0, .1, 0), (.25, .1, -1.8), (.9, .1, -3.6), (1.9, .1, -4.9)]), lambda t: .14 + .06 * t, seg=10), mat(.7), 0))
    def step(f, t): e.rotation_euler = (math.radians(5) * math.sin(TAU * t + 1), math.radians(7) * math.sin(TAU * t), math.radians(30) * math.sin(TAU * t))
    return step
@scene(40)
def cross():
    e = empty((0, 0, .3)); m = mat(.86, .3); W_ = .52
    def arm(L, w0, w1): return [(w0, w0), (w0, L * .58), (w1, L * .80), (w1 * 1.25, L * .86), (w0 * 1.1, L * .93), (0, L * 1.06)]
    def star(arms):
        out = []
        for k, (L, w0, w1) in enumerate(arms):
            a = -TAU * k / 4; c, s_ = math.cos(a), math.sin(a); h = arm(L, w0, w1); p = [(-x, y) for x, y in h[1:]] + [(x, y) for x, y in h[-2::-1]]; out += [(x * c - y * s_, x * s_ + y * c) for x, y in p]
        return out[::-1]
    put(e, add(slab(star(((3.4, .30, .66), (2.9, .30, .66), (6.1, .30, .66), (2.9, .30, .66))), .22, .16), m, 0, True, False)); put(e, add(slab(star(((2.7, .07, .20), (2.2, .07, .20), (5.2, .07, .20), (2.2, .07, .20))), .10, .05), mat(.12), 0, False, False)); e.children[-1].location = (0, -.34, 0)
    c_ = ring(.98, .12, m, 0); c_.rotation_euler = (math.radians(90), 0, 0); c_.location = (0, -.18, 0); put(e, c_, ball((0, -.42, 0), .40, m, 1, scale=(1, .6, 1))); P = []
    for i in range(150): u = i / 149; a = u * TAU * 3.1 + .6; P.append(V(math.cos(a) * .86, math.sin(a) * .74, lerp(-5.0, -.9, u)))
    th = mat(.62); put(e, add(tube(P, lambda t: .13 * (.4 + .6 * math.sin(math.pi * t)), seg=8), th, 0))
    for i in range(6, 146, 8): p = P[i]; o = V(p.x, p.y, 0).normalized(); put(e, add(tube([p, p + o * .22, p + o * .46 + V(0, 0, .14)], lambda t: .10 * (1 - t) + .01, seg=6), th, 0, False))
    def step(f, t): e.rotation_euler = (0, 0, math.radians(30) * math.sin(TAU * t))
    return step
@scene(48)
def cat():
    e = empty((0, 0, -4.4)); e.scale = (1.24,) * 3; w = mat(.90); gr = mat(.30); pk = mat(.8); hd = ball((0, 0, 0), 3.05, w, 0, seg=64, scale=(1.12, .95, .88)); put(e, hd); ears = []
    for s_ in (-1, 1):
        p = empty((s_ * 1.95, .2, 1.75)); p.parent = e; vs = [(-1.05, 0, -.5), (1.05, 0, -.5), (s_ * .55, .25, 2.15), (0, -.55, -.3), (0, .6, -.3)]; put(p, add(mesh(vs, [(0, 3, 2), (3, 1, 2), (1, 4, 2), (4, 0, 2)]), w, 0)); q = add(mesh([(-.55, -.50, -.15), (.55, -.50, -.15), (s_ * .45, -.18, 1.45)], [(0, 1, 2)]), pk, 1, False, False); q.parent = p; ears.append((p, s_))
    def on(x, z, r=3.05, k=1.012): a, b, c = 1.12 * r, .95 * r, .88 * r; return V(x, -b * k * math.sqrt(max(0, 1 - (x / a) ** 2 - (z / c) ** 2)), z)
    def draw(p, w_, m, g=0, n=8): o = add(tube([on(x, z) for x, z in [tuple(v)[:2] for v in spline([(x, z, 0) for x, z in p], n)]], w_, seg=8), m, g, False); o.parent = e; return o
    tap = lambda k: (lambda t: k * math.sin(math.pi * t) ** .6 + .01)
    for x0, z0, x1, z1 in ((0, 2.45, 0, 1.35), (-.62, 2.35, -.50, 1.45), (.62, 2.35, .50, 1.45), (-3.1, .55, -2.2, .30), (-3.2, -.15, -2.3, -.20), (3.1, .55, 2.2, .30), (3.2, -.15, 2.3, -.20)): draw([(x0, z0), ((x0 + x1) / 2, (z0 + z1) / 2 + .03), (x1, z1)], tap(.17), gr)
    dk = glow(0); ey = []
    for s_ in (-1, 1):   # smug: the lid cuts the eye in half
        o = add(slab([(.66 * math.cos(TAU * k / 48), .50 * math.sin(TAU * k / 48)) for k in range(25, 49)] + [(.66, 0)], .02), glow(.62), 3, True, False); c = on(s_ * 1.25, .30); o.location = c + V(0, -.12, 0); o.parent = e; q = ball(c + V(-.12 * s_ + .06, -.24, -.20), .23, dk, 4, False, seg=16, scale=(1, .4, 1)); q.parent = e; g = ball(c + V(-.12 * s_ - .02, -.40, -.10), .075, glow(1.), 2, False, seg=8); g.parent = e; l = draw([(s_ * .52, .24), (s_ * 1.25, .36), (s_ * 2.05, .44)], .10, dk, 4); b = draw([(s_ * .62, 1.02), (s_ * 1.3, 1.22), (s_ * 1.95, 1.05)], tap(.09), dk, 4); ey.append((o, q, g, l))
    ns = add(slab([(-.26, .14), (.26, .14), (.05, -.16), (-.05, -.16)][::-1], .05, .05), pk, 1, False, False); ns.location = on(0, -.55) + V(0, -.05, 0); ns.parent = e
    draw([(0, -.72), (0, -.98)], .055, dk, 4); draw([(-1.25, -.86), (-.85, -1.22), (-.35, -1.24), (0, -.98)], .07, dk, 4); draw([(0, -.98), (.35, -1.24), (.95, -1.22), (1.45, -.72)], .07, dk, 4); draw([(1.36, -.66), (1.52, -.70), (1.60, -.84)], .05, dk, 4)
    for s_ in (-1, 1):
        for k in range(3): a = on(s_ * 1.75, -.75 - .20 * k); put(e, add(tube([a, a + V(s_ * 1.1, -.35, .16 - .16 * k), a + V(s_ * 2.1, -.2, .10 - .34 * k)], lambda t: .038 * (1 - .8 * t), seg=6), glow(1.), 2, False))
        p = ball((s_ * 1.95, -2.75, -2.05), .92, w, 0, scale=(1.05, .8, .78)); put(e, p); [put(e, add(tube([(s_ * 1.95 + x, -3.50, -2.35), (s_ * 1.95 + x * .9, -3.46, -1.95)], .05, seg=6), dk, 4, False)) for x in (-.30, .30)]
    def step(f, t):
        e.location = (0, 0, -4.15 + .14 * math.sin(TAU * t)); e.rotation_euler = (0, math.radians(2.4) * math.sin(TAU * t), 0); tw = math.exp(-((t - .30) / .035) ** 2) - .6 * math.exp(-((t - .36) / .03) ** 2)
        for p, s_ in ears: p.rotation_euler = (0, math.radians(s_ * (16 * tw if s_ > 0 else 0)), 0)
        bl = f in (30, 31, 32)
        for o, q, g, l in ey: o.hide_render = q.hide_render = g.hide_render = bl
    return step

# ---------------------------------------------------------------- winter
LIT = (1, 2, 3)
@scene(40)
def xtree():
    e = empty((0, 0, 0)); g = mat(.80); put(e, *fir(0, -5.2, 9.6, 3.05, g, 1, 0, 6)); put(e, add(lathe([(.42, -6.0), (.42, -4.4)]), mat(.5), 0)); g_ = add(tube([(math.cos(a) * r, math.sin(a) * r, z) for a, r, z in [(k / 160 * TAU * 4.5, lerp(3.25, .55, k / 160), lerp(-4.35, 3.1, k / 160)) for k in range(161)]], .085, seg=8), glow(1.), 2, True); put(e, g_); bs = []
    for k in range(34): q = (k + .5) / 34; a = q * TAU * 4.5; r = lerp(3.32, .62, q); o = ball((math.cos(a) * r, math.sin(a) * r, lerp(-4.55, 2.95, q)), .23, mat(.85, .3), (0, 3, 3, 0)[k % 4], seg=16); o.parent = e; bs.append(o)
    s_ = empty((0, 0, 4.75)); s_.parent = e; m = mat(.9)
    for k in range(5):
        a = TAU * k / 5 + math.pi / 2; d = V(math.cos(a), 0, math.sin(a)); n = V(-math.sin(a), 0, math.cos(a)); put(s_, add(mesh([d * 1.15, n * .36 + d * .30, -n * .36 + d * .30, V(0, -.38, 0), V(0, .38, 0)], [(0, 1, 3), (2, 0, 3), (1, 0, 4), (0, 2, 4)]), m, 3, True, False))
    fl = Redo()
    def step(f, t):
        e.rotation_euler = (0, 0, TAU * t / 4.5 * 0 + TAU * t); 
        for k, o in enumerate(bs): q = 1 + .35 * math.sin(TAU * t * 2 + k * 1.7); o.scale = [.23 * q] * 3
        snowfall(fl, t)
    return step
def snowfall(R_, t, n=22, y=-6, big=.11, z0=8.2, z1=-8.2):
    for i in range(n): r = random.Random(i * 31 + 5); u = (r.random() + t * (1 if i % 3 else 2)) % 1; o = R_(('sn', i), _ball(big * r.uniform(.5, 1.1)) if ('sn', i) not in R_.o else R_.o[('sn', i)].data.copy(), glow(1.) if ('sn', i) not in R_.o else R_.o[('sn', i)].data.materials[0], 2, False); o.location = (r.uniform(-4.9, 4.9) + .4 * math.sin(TAU * (t + r.random())), y if i % 2 else 6, lerp(z0, z1, u))
@scene(40)
def candycane():
    e = empty((0, 0, 0)); m = mat(.90, .25)
    def cane(s_, y):
        P = spline([(-s_ * 2.0, y, -5.4), (-s_ * .3, y, -1.2), (s_ * 1.35, y, 2.7), (s_ * 1.95, y, 4.6), (s_ * 1.25, y, 5.8), (s_ * -.05, y, 5.75), (s_ * -.75, y, 4.7)], 90); n = len(P); r = .62; vs = {0: ([], []), 1: ([], [])}; seg = 96; F = []; N_ = V(0, 1, 0)
        for i in range(n): T = (P[min(n - 1, i + 1)] - P[max(0, i - 1)]).normalized(); a = (N_ - T * N_.dot(T)).normalized(); b = T.cross(a); F.append([P[i] + (a * math.cos(TAU * k / seg) + b * math.sin(TAU * k / seg)) * r for k in range(seg)])
        pts = [q for ring_ in F for q in ring_]; fr, fw = [], []
        for i in range(n - 1):
            for k in range(seg): (fr if ((i / 26 + s_ * k / seg) % 1) < .42 else fw).append((i * seg + k, i * seg + (k + 1) % seg, (i + 1) * seg + (k + 1) % seg, (i + 1) * seg + k))
        A_ = add(mesh(pts, fr), m, 1); B_ = add(mesh(pts, fw), m, 0); put(e, A_, B_, ball(P[-1], r, m, 0), ball(P[0], r, m, 0))
    cane(-1, .75); cane(1, -.65); bw = mat(.88)
    for s_ in (-1, 1):
        put(e, ball((s_ * 1.25, -1.75, -1.15), 1.0, bw, 3, scale=(1.18, .5, .78))); put(e, add(tube(spline([(s_ * .2, -1.7, -1.5), (s_ * .9, -1.75, -2.7), (s_ * 1.0, -1.75, -4.1), (s_ * 1.6, -1.75, -5.2)]), [.34 + .10 * k / 36 for k in range(37)], .10, side=lambda i: V(1, 0, .15 * s_), seg=10), bw, 3)); put(e, ball((s_ * 1.35, -2.25, -1.15), .42, mat(.25), 3, True, scale=(1.3, .3, .55)))
    put(e, ball((0, -2.05, -1.2), .52, bw, 3, scale=(.95, .8, 1.05)))
    def step(f, t): e.rotation_euler = (0, math.radians(3) * math.sin(TAU * t), math.radians(24) * math.sin(TAU * t))
    return step
@scene(40)
def ginger():
    e = empty((0, 0, -.2)); m = mat(.80); ic = glow(1.); limbs = []
    def cap(p, r, d=.30): return tube(p, r, d, side=lambda i: V(0, 1, 0).cross((V(*p[min(len(p) - 1, i + 1)]) - V(*p[max(0, i - 1)])).normalized()), seg=24)
    def part(at_, L, r, a): g = empty(at_); g.parent = e; q = V(math.cos(math.radians(a)), 0, math.sin(math.radians(a))); n = 14; o = add(tube([q * (L * k / n) for k in range(n + 1)] + [q * (L + r * .5), q * (L + r * .86), q * (L + r)], [r] * (n + 1) + [r * .86, r * .5, .02], .34, side=lambda i: V(0, 1, 0).cross(q), seg=24), m, 1); o.parent = g; [put(g, add(tube([q * (L + r * .30 - .28 * k) + V(0, -.36, 0).cross(q) * 0 + V(0, -.36, 0) + V(0, 1, 0).cross(q) * x for x in (-.62 * r, -.2 * r, .2 * r, .62 * r)], .075, seg=8), ic, 2, False)) for k in (0,)]; limbs.append((g, o)); return g
    bd = ball((0, 0, -.6), 2.0, m, 1, scale=(.92, .20, 1.18)); hd = ball((0, 0, 3.25), 2.05, m, 1, scale=(1.05, .20, 1.0)); put(e, bd, hd); same_(hd, bd); aL, aR = part((-1.1, 0, .75), 2.15, .82, 200), part((1.1, 0, .75), 2.15, .82, 28); lL, lR = part((-.75, 0, -2.0), 2.5, .95, 252), part((.75, 0, -2.0), 2.5, .95, 288)
    for g, o in limbs: same_(o, bd)
    for s_ in (-1, 1): put(e, ball((s_ * .78, -.44, 3.6), .23, glow(0), 4, False, seg=16, scale=(1, .4, 1.15)), ball((s_ * .78 - .07, -.60, 3.70), .08, ic, 2, False, seg=8), ball((s_ * 1.28, -.42, 2.95), .26, mat(.8), 3, False, seg=14, scale=(1.2, .3, .8)))
    put(e, add(tube(spline([(-.85, -.42, 2.75), (-.4, -.45, 2.38), (0, -.45, 2.28), (.4, -.45, 2.38), (.85, -.42, 2.75)]), .10, seg=8), ic, 2, False)); ha = add(tube(spline([(-1.7, -.34, 4.05), (-1.25, -.42, 4.55), (-.75, -.42, 4.40), (-.25, -.42, 4.80), (.25, -.42, 4.40), (.75, -.42, 4.80), (1.25, -.42, 4.45), (1.65, -.34, 4.10)]), .095, seg=8), ic, 2, False); put(e, ha)
    for z in (.35, -.65, -1.65): put(e, ball((0, -.45, z), .27, mat(.9, .3), 3, True, seg=16, scale=(1, .6, 1)))
    def step(f, t): k = math.sin(TAU * t); aR.rotation_euler = (0, math.radians(-14 + 20 * math.sin(TAU * t * 2)), 0); aL.rotation_euler = (0, math.radians(8 * k), 0); lL.rotation_euler = (0, math.radians(5 * k), 0); lR.rotation_euler = (0, math.radians(5 * k), 0); e.rotation_euler = (0, math.radians(4 * k), math.radians(18 * k))
    return step
@scene(48)
def ornament():
    e = empty((0, 0, 8.6)); g = empty((0, 0, -8.9)); g.parent = e; b = ball((0, 0, 0), 2.95, mat(.80, .15), 1, seg=64); m = mat(.88, .3); put(g, b)
    for z, r in ((1.05, .10), (-1.05, .10)): o = ring(2.95 * math.sqrt(1 - (z / 2.95) ** 2) + .03, r, m, 0); o.location = (0, 0, z); put(g, o)
    for k in range(9):
        a = TAU * k / 9; c = V(math.cos(a), math.sin(a), 0); tn = V(-math.sin(a), math.cos(a), 0); vs = [c * 3.13] + [c * 2.98 + tn * (q * math.cos(h)) + V(0, 0, q * math.sin(h)) for h, q in [(TAU * j / 8 + math.pi / 2, .80 if j % 2 == 0 else .28) for j in range(8)]]; put(g, add(mesh(vs, [(0, 1 + j, 1 + (j + 1) % 8) for j in range(8)]), m, 0, True, False))
    put(g, add(lathe([(.72, 2.72), (.72, 3.35), (.58, 3.45), (.001, 3.5)], 32), m, 0)); r = ring(.42, .09, m, 0); r.rotation_euler = (math.radians(90), 0, math.radians(30)); r.location = (0, 0, 3.82); put(g, r); put(e, add(tube([(0, 0, 0), (0, 0, -4.7)], .045, seg=6), glow(1.), 2, False)); R_ = Redo()
    def step(f, t): e.rotation_euler = (0, math.radians(5.5) * math.sin(TAU * t), 0); g.rotation_euler = (0, 0, TAU * t / 3); snowfall(R_, t, 18)
    return step
@scene(40)
def wreath():
    e = empty((0, 0, .5)); random.seed(3); lf = mat(.80); L_ = []
    for i in range(330):
        a = i * 2.39996; q = i / 330; rr = 2.95 + random.gauss(0, .40); tn = a + math.pi / 2 + random.gauss(.15, .55); o = add(quadleaf(1.30, .25, .1, .35), lf, 1, True, False); o.location = (rr * math.cos(a), random.uniform(-.25, .35) - q * .6, rr * math.sin(a)); o.rotation_euler = (random.uniform(-.5, .5), -tn, 0); o.parent = e
    for i in range(15): a = TAU * i / 15 + .1; rr = 2.95 + .42 * (-1) ** i; o = ball((rr * math.cos(a), -1.15, rr * math.sin(a)), .30, mat(.88, .2), 3 if i % 3 else 0, seg=18); o.parent = e; L_.append(o)
    bw = mat(.88); B_ = empty((0, -1.6, -3.0)); B_.parent = e
    for s_ in (-1, 1): put(B_, ball((s_ * 1.20, 0, .15), 1.05, bw, 3, scale=(1.15, .45, .74)), ball((s_ * 1.30, -.42, .15), .45, mat(.2), 3, True, scale=(1.3, .3, .5)), add(tube(spline([(s_ * .2, 0, -.2), (s_ * .8, 0, -1.4), (s_ * .9, 0, -2.4), (s_ * 1.45, 0, -3.3)]), [.34 + .12 * k / 36 for k in range(37)], .10, side=lambda i: V(1, 0, .15 * s_), seg=10), bw, 3))
    put(B_, ball((0, -.35, .05), .55, bw, 3, scale=(.95, .8, 1.05))); R_ = Redo()
    def step(f, t):
        e.rotation_euler = (0, math.radians(3) * math.sin(TAU * t), math.radians(16) * math.sin(TAU * t)); snowfall(R_, t, 16)
        for i, o in enumerate(L_): o.scale = [.30 * (1 + .14 * math.sin(TAU * t * 2 + i * 1.9))] * 3
    return step
def cottage(at_, w, h, roofh, m, r, g=0, a=0.):
    e = empty(at_); e.rotation_euler = (0, 0, math.radians(a)); d = w * .8; b = [(-w, -d, 0), (w, -d, 0), (w, d, 0), (-w, d, 0), (-w, -d, h), (w, -d, h), (w, d, h), (-w, d, h), (0, -d, h + roofh), (0, d, h + roofh)]; put(e, add(mesh(b, [(0, 1, 5, 8, 4), (1, 2, 6, 5), (2, 3, 7, 9, 6), (3, 0, 4, 7)]), m, g, True, False)); k = 1.22; y = d * 1.18; z0 = h - roofh * (k - 1); rf = [(-w * k, -y, z0), (0, -y, h + roofh), (w * k, -y, z0), (-w * k, y, z0), (0, y, h + roofh), (w * k, y, z0)]; th = .20; rf += [(x, y_, z + th) for x, y_, z in rf]; put(e, add(mesh(rf, [(6, 7, 10, 9), (7, 8, 11, 10), (0, 1, 7, 6), (1, 2, 8, 7), (0, 6, 9, 3), (2, 5, 11, 8), (0, 3, 4, 1), (1, 4, 5, 2)]), r, 2, True, False))
    put(e, add(mesh([(x + sx, -d - .03, z) for x, z, sx in ((-w * .28, h * .30, 0), (w * .28, h * .30, 0), (w * .28, h * .82, 0), (-w * .28, h * .82, 0))], [(0, 1, 2, 3)]), glow(.62), 3, True, False), add(mesh([(w + .03, -d * .35, h * .34), (w + .03, d * .35, h * .34), (w + .03, d * .35, h * .80), (w + .03, -d * .35, h * .80)], [(0, 1, 2, 3)]), glow(.62), 3, True, False)); return e
@scene(48)
def village():
    e = empty((0, 0, .4)); w = mat(.86); sn = mat(.95); bs = mat(.5); put(e, add(lathe([(2.75, -5.4), (3.05, -5.3), (3.05, -4.7), (2.7, -4.45), (2.45, -3.9), (2.6, -3.65)], 64), bs, 1), ring(3.05, .13, w, 0), ring(2.55, .12, w, 0)); e.children[-2].location = (0, 0, -4.7); e.children[-1].location = (0, 0, -3.75); inn = empty((0, 0, -1.9)); inn.parent = e
    put(inn, ball((0, 0, -2.2), 2.6, sn, 2, True, scale=(1.18, 1.18, .62))); put(inn, cottage((-.95, -.5, -.95), .85, 1.25, 1.05, w, sn, 0, 22), cottage((1.05, .5, -1.1), .75, 1.1, .95, w, sn, 0, -28))
    for x, y, z, h, r in ((.35, 1.5, -1.0, 3.4, .85), (-2.0, .9, -1.4, 2.6, .7), (2.15, -.6, -1.6, 2.3, .62), (.45, -1.75, -1.5, 1.5, .45)): put(inn, *fir(x, z, h, r, mat(.8), 1, y, 5))
    gl = add(slab(circle(3.55), .02), glow(.10), 4, False, False); gl.location = (0, 6, -.35); gl.parent = e; g_ = ring(3.55, .10, glow(1.), 2, False); g_.rotation_euler = (math.radians(90), 0, 0); g_.location = (0, -4, -.35); g_.parent = e
    for a0, a1, r in ((112, 160, 3.0), (100, 106, 3.0)): hl = add(tube([(r * math.cos(math.radians(a)), -4.2, r * math.sin(math.radians(a)) - .35) for a in [lerp(a0, a1, k / 16) for k in range(17)]], lambda t: .10 * math.sin(math.pi * t) ** .5 + .01, seg=8), glow(1.), 2, False); hl.parent = e
    R_ = Redo()
    def step(f, t):
        inn.rotation_euler = (0, 0, TAU * t)
        for i in range(34):
            r = random.Random(i * 17 + 3); u = (r.random() + t * (1 if i % 3 else 2)) % 1; a = r.random() * TAU + 1.5 * TAU * t * 0; z = lerp(2.9, -2.6, u); rr = math.sqrt(max(0, 3.2 ** 2 - z * z)) * r.uniform(-.92, .92); o = R_(('s', i), _ball(.055 + .05 * r.random()) if ('s', i) not in R_.o else R_.o[('s', i)].data.copy(), glow(1.) if ('s', i) not in R_.o else R_.o[('s', i)].data.materials[0], 2, False); o.location = (rr + .2 * math.sin(TAU * (t + r.random())), -3.2 if i % 2 else 2.8, z - .35); o.parent = e
    return step
@scene(40)
def northstar():
    e = empty((0, 0, .6)); m = mat(.88)
    def spike(a, L, w, d): D = V(math.cos(a), 0, math.sin(a)); n = V(-math.sin(a), 0, math.cos(a)); h = V(0, -d, 0); put(e, add(mesh([D * L, D * w * .8 + n * w, D * w * .8 - n * w, h, -h], [(0, 1, 3), (2, 0, 3), (1, 0, 4), (0, 2, 4)]), m, 1, True, False))
    for k in range(8): spike(TAU * k / 8 + TAU / 16, 1.75, .30, .45)
    for k in range(4): spike(TAU * k / 4 + TAU / 8, 2.7, .52, .55)
    for k, L in enumerate((3.7, 4.6, 3.7, 6.6)): spike(TAU * k / 4, L, .74, .72)
    R_ = Redo(); st = [((random.Random(i).uniform(-4.7, 4.7), 6, random.Random(i + 50).uniform(-7.6, 7.6)), random.Random(i + 9).uniform(.5, 1.3)) for i in range(30)]; A_, B_ = dots(st[:15], .07, glow(1.), 2), dots(st[15:], .07, glow(1.), 2)
    def step(f, t): e.rotation_euler = (0, 0, math.radians(32) * math.sin(TAU * t)); q = 1 + .035 * math.sin(TAU * t * 2); e.scale = (q, q, q); A_.hide_render = (f // 5) % 4 == 0; B_.hide_render = (f // 5) % 4 == 2
    return step
@scene(48)
def sleigh():
    e = empty((0, 0, -.5)); r_ = mat(.84); g = mat(.88, .3); R_ = Redo(); L = [(-2.9, .3), (-3.1, 2.6), (-2.55, 3.0), (-1.9, 2.5), (-1.55, .85), (-.4, .15), (1.3, .15), (2.3, .55), (2.75, 1.5), (3.35, 1.95), (3.6, 1.2), (3.2, -.5), (2.3, -1.35), (-1.9, -1.35), (-2.7, -.6)]; Lp = [tuple(v)[:2] for v in spline([(x, y, 0) for x, y in L], 5, True)][::-1]
    for y in (-1.15, 1.15): o = add(slab(Lp, .10, .06), r_, 1); o.location = (0, y, 0); put(e, o)
    put(e, add(mesh([(-2.6, -1.1, .4), (2.6, -1.1, .4), (2.6, 1.1, .4), (-2.6, 1.1, .4)], [(0, 1, 2, 3)]), mat(.3), 1)); 
    for y in (-1.25, 1.25):
        put(e, add(tube(spline([(-3.3, y, -2.45), (-1.5, y, -2.6), (2.2, y, -2.6), (3.8, y, -2.2), (4.6, y, -1.1), (4.35, y, -.15), (3.75, y, -.35), (3.85, y, -.85)], 10), .15, seg=10), g, 0)); [put(e, add(tube([(x, y, -2.5), (x, y * .95, -1.2)], .11, seg=8), g, 0)) for x in (-1.9, .1, 2.0)]; put(e, add(tube([(x, y * 1.12, z) for x, z in [tuple(v)[:2] for v in spline([(-2.6, .35, 0), (-1.2, -.35, 0), (1.2, -.35, 0), (2.8, .55, 0)], 8)]], .075, seg=6), g, 0, False))
    sk = ball((-.75, 0, 1.75), 1.75, mat(.72), 3, scale=(1., .82, 1.12)); put(e, sk, ball((-.55, 0, 3.65), .55, mat(.72), 3, scale=(1, .8, .7)), add(tube([(math.cos(a) * .52 - .6, math.sin(a) * .45, 3.32) for a in [TAU * k / 24 for k in range(25)]], .13, seg=8, cap=False), g, 0))
    def gift(x, y, z, w, h, a, gr): p = empty((x, y, z)); p.rotation_euler = (0, 0, math.radians(a)); p.parent = e; b = [(sx * w, sy * w, sz * h) for sz in (0, 1) for sx, sy in ((-1, -1), (1, -1), (1, 1), (-1, 1))]; put(p, add(mesh(b, [(0, 1, 5, 4), (1, 2, 6, 5), (2, 3, 7, 6), (3, 0, 4, 7), (4, 5, 6, 7)]), mat(.85), gr, True, False)); k = 1.02; [put(p, add(mesh([(qx * k, qy * k, qz * h * 1.01) for qx, qy, qz in q], [(0, 1, 2, 3)]), glow(1.), 2, False, False)) for q in ([(-.16 * w, -w, 0), (.16 * w, -w, 0), (.16 * w, -w, 1), (-.16 * w, -w, 1)], [(w, -.16 * w, 0), (w, .16 * w, 0), (w, .16 * w, 1), (w, -.16 * w, 1)], [(-.16 * w, -w, 1.01), (.16 * w, -w, 1.01), (.16 * w, w, 1.01), (-.16 * w, w, 1.01)], [(-w, -.16 * w, 1.01), (w, -.16 * w, 1.01), (w, .16 * w, 1.01), (-w, .16 * w, 1.01)])]; [put(p, ball((s_ * .20, 0, h + .16), .22, glow(1.), 2, False, seg=10, scale=(1.2, .5, .7))) for s_ in (-1, 1)]
    gift(1.25, -.35, .45, .62, 1.25, 12, 0); gift(2.05, .35, .45, .48, .9, -20, 1); gift(.75, .55, .45, .5, 1.9, 5, 1)
    def step(f, t): e.rotation_euler = (math.radians(14), math.radians(3) * math.sin(TAU * t), math.radians(-24) + math.radians(12) * math.sin(TAU * t)); e.location = (0, 0, -.5 + .16 * math.sin(TAU * t + 1)); snowfall(R_, t, 24)
    e.scale = (1.02,) * 3; return step
@scene(48)
def newyear():
    B_ = [(0, 2.4, 4.6, 0., 0, 26), (-2.3, -2.4, 2.9, .36, 1, 18), (2.3, -3.4, 2.7, .68, 3, 18)]; R_ = Redo(); gl = {v: glow(v) for v in (.30, .62, 1.)}; random.seed(1)
    def step(f, t):
        for i, (x, z, R, ph, g, n) in enumerate(B_):
            u = (t + ph) % 1; up = u < .16; o = R_(('up', i), tube([(x + .08 * math.sin(q * 3), 0, lerp(-8.2, z, max(0, (u / .16) - .22 * (1 - q)) if up else 0)) for q in [k / 8 for k in range(9)]], lambda v: .02 + .09 * v, seg=6), gl[1.], 2, False, hide=not up); w = (u - .16) / .84; P1, P2, P3 = [], [], []
            if not up:
                g_ = 1 - (1 - min(1, w * 1.7)) ** 3
                for k in range(n):
                    for rr, m_ in ((1., 0), (.62, 1)):
                        a = TAU * (k + .5 * m_) / n; L = R * g_ * rr; N_ = 15
                        for q in range(N_):
                            s_ = q / (N_ - 1); tail = max(0, w * 1.25 - .15); 
                            if s_ < tail: continue
                            y_ = L * s_ * math.sin(a) - 1.6 * w * w * s_; p = (x + L * s_ * math.cos(a), 0, z + y_); k_ = (1.15 if q == N_ - 1 else .35 + .5 * s_) * (1 if w < .62 else max(0, 1 - (w - .62) / .38))
                            if k_ > .05: (P1 if q == N_ - 1 else P2 if s_ > .55 else P3).append((p, k_))
            for key, P, v in (('1', P1, 1.), ('2', P2, .62), ('3', P3, .62)):
                me_ = dots(P or [((0, 0, -20), .1)], .17, gl[v], g, 0); d = me_.data.copy(); bpy.data.objects.remove(me_); R_((i, key), d, gl[v], g, False)
    return step
