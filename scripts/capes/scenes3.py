from lib import *
from scenes import S, scene, longsword, snake
from scenes2 import empty, put, ring, disc, rock, Redo, flame, studio, chrome, ball
def flat(p, v=1., y=0., d=.02): return slab(p, d)
def quadleaf(L, w, bend=.12, fold=.16, n=10, tip=.9):
    """A feather or leaf along +x, folded a little along the middle."""
    vs, fs = [], []
    for i in range(n + 1):
        t = i / n; k = w * math.sin(min(1, t * 1.7 + .12) * math.pi / 2) * (1 if t < .55 else math.sqrt(max(0, 1 - ((t - .55) / .45) ** 2 * tip ** .01))); z = -bend * L * t * t; vs += [(t * L, 0, z + k), (t * L, -fold * k * 1.2, z), (t * L, 0, z - k)]
    for i in range(n): a = i * 3; fs += [(a, a + 1, a + 4, a + 3), (a + 1, a + 2, a + 5, a + 4)]
    return mesh(vs, fs)
def wing(side, m, group, rows, root):
    """rows: (how many, inner angle, outer angle, inner length, outer length, width, y, spread of the roots)."""
    e = empty(); e.parent = root; out = []
    for r, (n, a0, a1, L0, L1, w, y, sp) in enumerate(rows):
        for i in range(n):
            t = i / (n - 1); a = math.radians(lerp(a0, a1, t)); o = add(quadleaf(lerp(L0, L1, t ** .8), w * (1 - .18 * t)), m, group, True, False); o.parent = e
            o.location = (side * (.25 + sp * t), y - .012 * i, .35 * t * sp); o.rotation_euler = (0, -a if side > 0 else -(math.pi - a), 0)
            if side < 0: o.scale = (1, 1, -1)
            out.append((o, r, t))
    return e, out
WROWS = ((10, -78, 62, 2.3, 4.7, .40, .30, 1.25), (9, -70, 58, 1.7, 3.3, .38, .12, 1.15), (7, -58, 54, 1.1, 2.0, .36, -.06, 1.0), (4, -40, 50, .7, 1.1, .34, -.2, .8))

@scene(40)
def phoenix():
    root = empty((0, 0, 1.0)); m = mat(.88); wl, wr = wing(1, m, 1, WROWS, root)[0], wing(-1, m, 1, WROWS, root)[0]
    bd = add(tube([(0, -.25, 2.55), (0, -.32, 1.9), (0, -.38, 1.0), (0, -.36, .2), (0, -.25, -.9), (0, -.1, -1.6)], [.26, .30, .56, .66, .42, .16], seg=24), m, 1); hd = ball((0, -.35, 2.75), .46, m, 1); bk = add(lathe([(.17, 0), (.10, .25), (.001, .55)]), mat(.9), 0); bk.location = (0, -.8, 2.70); bk.rotation_euler = (math.radians(112), 0, 0); put(root, bd, hd, bk)
    for s_ in (-1, 1): put(root, ball((s_ * .19, -.76, 2.84), .075, glow(0), 4, False, seg=10))
    for k, a in enumerate((64, 90, 116)): o = add(quadleaf(1.15 if k == 1 else .95, .15), m, 1, True, False); o.location = (0, -.2, 3.05); o.rotation_euler = (0, -math.radians(a), 0); o.parent = root
    R_ = Redo(); T = [(-.95, 4.1), (.95, 4.1), (-.5, 5.0), (.5, 5.0), (0, 5.6)]
    def step(f, t):
        k = math.sin(TAU * t); root.location = (0, 0, .95 - .20 * k)
        for w, s_ in ((wl, 1), (wr, -1)): w.rotation_euler = (math.radians(6 * k), -s_ * math.radians(8 + 15 * k), s_ * math.radians(-10 + 12 * k)); w.location = (0, 0, .75)
        for i, (x, L) in enumerate(T):
            p = [V(x * .35 + x * 1.25 * (u ** 1.2) + .30 * u * math.sin(TAU * (t - u * .8) + i), .05 * i, -.2 - L * u) for u in [q / 22 for q in range(23)]]
            o = R_(i, tube(p, lambda u: .17 + .10 * math.sin(u * 3) + .20 * math.exp(-((u - .90) / .07) ** 2) - .16 * max(0, u - .93) / .07, .06, side=lambda i_: V(1, 0, 0), seg=10), m, 1); o.parent = root
            b = R_(('e', i), _ball(.15), glow(1.), 2, False); b.parent = root; b.location = p[-3] + V(0, -.15, 0)
    return step
def _ball(r):
    bpy.ops.mesh.primitive_uv_sphere_add(segments=14, ring_count=8, radius=r); o = bpy.context.object; me = o.data.copy(); bpy.data.objects.remove(o); return me
@scene(40)
def angel():
    root = empty((0, 0, .2)); m = mat(.92); A_ = ((11, -86, 66, 3.6, 5.2, .44, .30, 1.0), (10, -80, 62, 2.6, 3.7, .42, .12, .95), (8, -72, 58, 1.7, 2.4, .40, -.06, .85), (5, -58, 54, 1.0, 1.4, .38, -.2, .7)); wl, wr = wing(1, m, 0, A_, root)[0], wing(-1, m, 0, A_, root)[0]
    h = ring(1.15, .13, mat(.95, .3), 1); h.location = (0, -.4, 4.5)
    def step(f, t):
        k = math.sin(TAU * t); root.location = (0, 0, .1 - .14 * k)
        for w, s_ in ((wl, 1), (wr, -1)): w.rotation_euler = (0, -s_ * math.radians(-6 + 9 * k), s_ * math.radians(-14 + 13 * k)); w.location = (s_ * .12, 0, .4)
        h.rotation_euler = (math.radians(-22 + 3 * math.sin(TAU * t + 1)), math.radians(5 * math.sin(TAU * t)), 0); h.location = (0, -.4, 4.55 + .10 * math.sin(TAU * t + 1.4))
    return step

# ---------------------------------------------------------------- bone
def skullhead(m, group=0):
    B = [((.62, -.70, -.22), .30, .20), ((-.62, -.70, -.22), .30, .20), ((.34, -.86, .22), .20, .17), ((-.34, -.86, .22), .20, .17), ((0, -.74, -.66), .52, .30), ((.38, -.90, -.02), -.95, .185), ((-.38, -.90, -.02), -.95, .185), ((.07, -.93, -.33), -.42, .085), ((-.07, -.93, -.33), -.42, .085), ((0, -.95, -.24), -.30, .08), ((.95, -.2, .05), -.24, .30), ((-.95, -.2, .05), -.24, .30), ((0, -.6, .75), .12, .5)]
    bpy.ops.mesh.primitive_uv_sphere_add(segments=160, ring_count=100, radius=1); o = bpy.context.object; me = o.data.copy(); bpy.data.objects.remove(o)
    for v in me.vertices:
        d = v.co.normalized(); r = 1 / math.sqrt((d.x / 2.05) ** 2 + (d.y / 2.35) ** 2 + (d.z / 2.15) ** 2)
        for c, h, w in B: c = Vector(c).normalized(); r += h * math.exp(-((d - c).length / w) ** 2)
        p = d * r; k = 1 - .40 * smooth(-.15, -2.0, p.z) * (1 if True else 0); v.co = Vector((p.x * k, p.y, p.z * (1.0 if p.z > 0 else .98)))
    return add(me, m, group)
@scene(40)
def inferno():
    e = empty((0, 0, -1.2)); b = mat(.86); sk = skullhead(b); dk = glow(0); eyes = [ball((s_ * .82, -1.62, -.06), .52, dk, 4, False, scale=(1, .5, 1)) for s_ in (-1, 1)]; pu = [ball((s_ * .82, -2.05, -.08), .15, glow(1.), 1, False, seg=12) for s_ in (-1, 1)]; no = add(slab([(0, .32), (.22, -.24), (.06, -.18), (0, -.28), (-.06, -.18), (-.22, -.24)], .05, .03), dk, 4, False, False); no.location = (0, -2.12, -.82)
    up = [ball((x, -2.02 + abs(x) ** 2 * .30, -1.92), .175, b, 0, scale=(.92, .7, 1.35), seg=14) for x in [(-.96 + q * .32) for q in range(7)]]; jaw = empty(); lo = [ball((x, -1.96 + abs(x) ** 2 * .30, -2.34), .165, b, 0, scale=(.92, .7, 1.25), seg=14) for x in [(-.80 + q * .32) for q in range(6)]]
    jw = add(tube(spline([(-1.42, .2, -1.2), (-1.40, -.5, -2.1), (-1.0, -1.45, -2.85), (0, -1.9, -3.0), (1.0, -1.45, -2.85), (1.40, -.5, -2.1), (1.42, .2, -1.2)]), lambda t: .27 + .12 * math.sin(math.pi * t), .30, seg=16), b, 0); put(jaw, jw, *lo); put(e, sk, no, jaw, *eyes, *pu, *up); R_ = Redo(); g = [glow(.30), glow(.60), glow(1.)]
    F = [(-2.05, .1, 3.7, .95, 0.), (-1.35, 1.0, 5.2, 1.05, 1.9), (-.45, 1.6, 5.9, 1.1, 3.6), (.5, 1.6, 6.3, 1.1, .8), (1.35, 1.0, 4.9, 1.05, 2.7), (2.05, .1, 3.9, .95, 4.4), (-2.3, -1.2, 2.6, .7, 5.2), (2.3, -1.2, 2.5, .7, 1.2)]
    def step(f, t):
        for i, (x, z, h, w, ph) in enumerate(F):
            for q, (k, kw, kh) in enumerate(((0, 1, 1), (1, .66, .70), (2, .36, .42))): o = R_((i, q), flame((x, 0, z), h * kh, w * kw, ph, t, g[q], 1, y=2.4 - q * .5 + (i % 3) * .06, turns=1 if i % 2 else 2 if i in (0, 6) else 1), g[q], 1, False); o.parent = e
        jaw.location = (0, 0, -.10 - .10 * math.sin(TAU * t * 2)); e.rotation_euler = (0, math.radians(2.5) * math.sin(TAU * t), math.radians(9) * math.sin(TAU * t))
        for o in pu: o.scale = [.15 * (1 + .25 * math.sin(TAU * t * 3))] * 3
    return step

# ---------------------------------------------------------------- the wolf, in facets
@scene(40)
def wolf():
    P = [(0, -.50, 2.75), (0, .9, 3.45), (.70, .3, 3.30), (1.70, .45, 5.6), (2.35, .5, 2.15), (1.34, -.25, 2.65), (0, -1.45, 1.25), (1.30, -1.15, 1.45), (.50, -1.62, .62), (1.62, -1.05, 1.02), (2.60, .1, .95), (3.45, .7, -.55), (2.95, .6, -2.0), (1.45, -1.2, -.40), (0, -2.05, .45), (0, -3.7, -1.15), (.56, -2.0, -.25), (.50, -3.5, -1.42), (1.00, -2.0, -1.42), (0, -2.9, -2.45), (.80, -1.6, -2.20), (1.60, .3, -3.5), (0, -.7, -3.7), (1.10, -1.42, .42), (0, -3.82, -1.78), (.36, -3.45, -1.92), (2.25, .4, -3.0), (.75, .2, -4.5)]
    F = [(0, 2, 5), (0, 1, 2), (0, 5, 7), (0, 7, 6), (5, 4, 7), (4, 10, 7), (7, 10, 9), (6, 7, 8), (7, 9, 8), (9, 10, 11), (9, 11, 13), (9, 13, 23), (23, 13, 16), (23, 16, 8), (8, 16, 14), (6, 8, 14), (14, 16, 17), (14, 17, 15), (16, 13, 18), (16, 18, 17), (13, 11, 12), (13, 12, 18), (18, 12, 26), (18, 26, 20), (17, 18, 25), (18, 20, 25), (25, 20, 19), (19, 20, 21), (20, 26, 21), (19, 21, 22), (22, 21, 27)]
    e = empty((0, 0, -.2)); e.scale = (1.12, 1, 1.12); m = mat(.80); md = mat(.30); TONE = [mat(.20), mat(.42), mat(.70), mat(.98)]      # a wolf's markings: dark crown and bridge, pale brows, cheeks and chin
    COAT = {0: 0, 1: 0, 2: 0, 3: 0, 4: 1, 5: 1, 6: 1, 7: 3, 8: 3, 15: 0, 16: 0, 17: 0, 12: 1, 13: 2, 18: 3, 19: 3, 20: 1, 21: 2, 22: 2, 9: 2, 10: 2, 11: 1, 24: 3, 25: 3, 26: 3, 27: 3, 28: 2, 29: 3, 30: 3}
    for s_ in (-1, 1):
        T = [V(s_ * x, y, z) for x, y, z in P]
        for q, fc in enumerate(F): put(e, add(mesh([T[i] for i in fc], [(0, 1, 2)]), TONE[COAT.get(q, 2)], 0, True, False))
        put(e, add(mesh([T[2], T[3], T[5]], [(0, 1, 2)]), m, 0, True, False), add(mesh([T[5], T[3], T[4]], [(0, 1, 2)]), md, 0, True, False))
        put(e, add(mesh([T[8] + V(-s_ * .02, -.06, .10), T[9] + V(s_ * .10, -.06, .14), T[23] + V(s_ * .02, -.06, -.12)], [(0, 1, 2)]), glow(1.), 1, True, False)); put(e, ball((s_ * 1.06, -1.60, .70), .13, glow(0), 4, False, seg=10, scale=(.7, .6, 1.3)))
        put(e, add(mesh([T[15], T[17], T[24]], [(0, 1, 2)]), glow(0), 4, False, False), add(mesh([T[17], T[25], T[24]], [(0, 1, 2)]), glow(0), 4, False, False)); put(e, add(mesh([T[24], T[25], T[19]], [(0, 1, 2)]), md, 0, True, False))
    mo = add(slab([(3.9 * math.cos(TAU * k / 96), 3.9 * math.sin(TAU * k / 96)) for k in range(96)], .02), glow(1.), 3, False, False); mo.location = (0, 3, 1.3)
    for x, z, r in ((-2.3, 3.4, .55), (2.6, 2.4, .42), (-2.9, .6, .38), (.2, 4.4, .34), (2.9, .1, .3)): o = add(slab([(r * math.cos(TAU * k / 32), r * math.sin(TAU * k / 32)) for k in range(32)], .02), glow(.4), 3, False, False); o.location = (x, 2.9, z + 0)
    def step(f, t): e.rotation_euler = (math.radians(3) * math.sin(TAU * t + 1), 0, math.radians(17) * math.sin(TAU * t))
    return step

# ---------------------------------------------------------------- the reaper
@scene(40)
def reaper():
    e = empty(); m = mat(.62); R_ = Redo(); bk = ball((0, -.25, 2.72), 1.0, glow(0), 4, False, scale=(.92, .9, 1.25)); eyes = [ball((s_ * .36, -1.22, 2.86), .15, glow(1.), 1, False, seg=12, scale=(1.15, .6, .75)) for s_ in (-1, 1)]; w = mat(.92)
    sc = empty(); po = add(tube([(1.9, -1.2, -5.8), (2.05, -1.3, 0), (2.25, -1.3, 5.6)], .11, seg=10), mat(.5), 0)
    up = spline([(2.55, 5.75), (1.2, 6.15), (-.6, 5.95), (-2.2, 5.1), (-3.4, 3.5)], 10); lo = spline([(-3.4, 3.5), (-1.9, 4.5), (-.3, 5.0), (1.1, 5.05), (2.4, 4.9)], 10); bl = add(slab([(p.x, p.y) for p in [V(q[0], q[1], 0) for q in up + lo[1:]]][::-1], .03, .07), w, 0, True, False); bl.location = (0, -1.3, 0); put(sc, po, bl)
    for k in range(4): put(sc, add(tube([(1.45, -1.35, .55 - k * .27), (1.8, -1.62, .60 - k * .27), (2.2, -1.5, .62 - k * .27)], .12, seg=8), w, 0))
    put(e, bk, *eyes, sc)
    def robe(t):
        vs, fs = [], []; N, M = 120, 44; vis = []
        for j in range(M + 1):
            v = j / M; z = lerp(4.6, -5.4, v)
            for i in range(N):
                a = TAU * i / N; x_, y_ = math.sin(a), -math.cos(a)     # a = 0 looks at you
                if z > 1.35: q = (4.6 - z) / 3.25; r = 1.42 * math.sin(min(1, q * 1.25 + .02) * math.pi / 2) ** .75 * (1 - .10 * q); off = -.35 * (1 - q)
                else: q = (1.35 - z) / 6.75; r = lerp(1.28, 1.95, smooth(0, .16, q)) + .55 * q - .25 * math.sin(q * math.pi); off = 0
                fo = (.05 + .20 * max(0, v - .3)) * (math.sin(a * 9 + 1.3 * math.sin(v * 5)) + .5 * math.sin(a * 5 + 2)); zz = z
                if v > .72: zz -= (v - .72) / .28 * (.85 * math.sin(a * 6 + TAU * t) + .55 * math.sin(a * 11 - TAU * t))
                r *= 1 + fo; vs.append((x_ * r + .10 * v * math.sin(TAU * t + v * 5), y_ * r * .82 + off, zz)); vis.append(((x_ * 1.35) / .98) ** 2 + ((z - 2.72) / 1.42) ** 2 < .62 and y_ < 0 and z > 1.2)
        for j in range(M):
            for i in range(N):
                q = (j * N + i, j * N + (i + 1) % N, (j + 1) * N + (i + 1) % N, (j + 1) * N + i)
                if not any(vis[k] for k in q): fs.append(q)
        return mesh(vs, fs)
    hem = []
    for k in range(49): a = TAU * k / 48; z = 2.72 + 1.13 * math.sin(a); x_ = .575 * math.cos(a); q = (4.6 - z) / 3.25; r = 1.42 * math.sin(min(1, q * 1.25 + .02) * math.pi / 2) ** .75 * (1 - .10 * q); hem.append((x_ * r, -math.sqrt(1 - x_ * x_) * r * .82 - .35 * (1 - q) - .02, z))
    put(e, add(tube(hem, .15, seg=12, cap=False), m, 0))                # the hood's edge
    sl = [add(tube([(s_ * 1.2, -.3, .9), (s_ * 1.9, -.9, .2), (s_ * 1.75, -1.35, .15)], [.62, .62, .74], seg=20, cap=False), m, 0) for s_ in (1,)]; put(e, *sl)
    def step(f, t):
        R_('r', robe(t), m, 0).parent = e; e.location = (0, 0, -.2 + .16 * math.sin(TAU * t)); sc.rotation_euler = (0, math.radians(1.5) * math.sin(TAU * t + 1), 0)
        for o in eyes: o.scale = (.17, .09, .11 * (1 + .25 * math.sin(TAU * t * 2)))
    return step

# ---------------------------------------------------------------- the dragon
@scene(48)
def dragon():
    e = empty(); R_ = Redo(); m = mat(.86); ms = mat(.86, .6, bump=diamonds(9, 62)); b = mat(.55); g = mat(.8); wh = mat(.92); hd = empty(); hd.parent = e
    def path(t, n=150):
        P = []
        for i in range(n): u = i / (n - 1); z = lerp(-6.6, 3.9, u); a = u * TAU * 1.72 - TAU * t; A_ = 1.95 * math.sin(min(1, u * 2.6) * math.pi / 2) * (1 - .55 * smooth(.80, 1, u)); P.append(V(A_ * math.sin(a), 1.25 * math.cos(a) * (1 - smooth(.85, 1, u)) - 1.1 * smooth(.85, 1, u), z))
        return P
    # the head: a long snout, brows, horns, a mane, whiskers
    sn = add(tube([(0, .9, .1), (0, .2, .16), (0, -.5, .12), (0, -1.2, -.12), (0, -1.75, -.30)], [.62, .80, .62, .50, .30], [.52, .66, .42, .30, .20], side=lambda i: V(1, 0, 0), seg=20), m, 1); jw = add(tube([(0, .2, -.42), (0, -.6, -.62), (0, -1.35, -.74)], [.52, .44, .24], [.20, .16, .10], side=lambda i: V(1, 0, 0), seg=16), m, 1); put(hd, sn, jw)
    for s_ in (-1, 1):
        put(hd, ball((s_ * .50, -.42, .52), .20, glow(1.), 2, True, seg=14), ball((s_ * .53, -.60, .53), .075, glow(0), 4, False, seg=8), ball((s_ * .24, -1.72, -.06), .15, m, 1, seg=12), add(tube([(s_ * .32, -.75, .66), (s_ * .62, -.25, .84), (s_ * .95, .3, .80)], [.10, .18, .03], seg=8), m, 1), add(tube(spline([(s_ * .38, .1, .62), (s_ * .85, .5, 1.5), (s_ * .95, .7, 2.3), (s_ * 1.45, .8, 2.9)]), lambda t: .17 * (1 - t) + .02, seg=8), wh, 0), add(tube([(s_ * .92, .55, 1.75), (s_ * 1.3, .6, 1.95), (s_ * 1.55, .6, 1.9)], lambda t: .10 * (1 - t) + .015, seg=6), wh, 0))
        for k in range(4): put(hd, add(tube(spline([(s_ * .6, .5, .35 - k * .26), (s_ * (1.25 + .1 * k), .8, .35 - k * .34), (s_ * (1.75 - .1 * k), .9, .05 - k * .46)]), lambda t: .20 * (1 - t) + .02, seg=8), wh, 0))
        for k in range(3): put(hd, add(lathe([(.07, 0), (.001, -.26)]), glow(1.), 2, False)); hd.children[-1].location = (s_ * (.20 + .10 * k), -1.45 + k * .36, -.34 + .06 * k)
    leg = [(.30, 1), (.36, -1), (.66, 1), (.71, -1)]
    def step(f, t):
        P = path(t); n = len(P); rad = lambda u: .16 + .62 * math.sin(min(1, u * 1.9) * math.pi / 2) * (1 - .22 * smooth(.75, 1, u))
        R_('b', tube(P, rad, seg=24), ms, 1).parent = e
        for k in range(26):   # the comb along its back, belly plates on the other side
            u = .10 + .86 * k / 26; i = int(u * (n - 1)); T = (P[min(n - 1, i + 2)] - P[i - 2]).normalized(); out = V(math.sin(u * TAU * 1.72 - TAU * t) * 1.0, 0, 0) + V(0, .0, 0); N_ = (V(0, 1, 0).cross(T) * (1 if True else 1)).normalized(); r = rad(u); s_ = .55 * r / .7
            a = P[i] + N_ * r * .82; R_(('s', k), mesh([a - T * s_ * .55, a + T * s_ * .55, a + N_ * s_ * 1.5 - T * s_ * .55, a + V(0, -.16, 0), a + V(0, .16, 0)], [(0, 3, 2), (3, 1, 2), (1, 4, 2), (4, 0, 2)]), wh, 0, True).parent = e; R_.o[('s', k)].data.polygons.foreach_set('use_smooth', [False] * 4)
        for k, (u, sd) in enumerate(leg):
            i = int(u * (n - 1)); p = P[i]; q = sd * (1 if True else 1); x = p.x + q * .5; w_ = .25 * math.sin(TAU * t + k * 1.9)
            R_(('l', k), tube(spline([(p.x, p.y - .3, p.z), (x + q * .7, p.y - .7, p.z + .25 + w_ * .3), (x + q * 1.25, p.y - 1., p.z - .35 + w_)], 6), lambda v: .30 - .13 * v, seg=10), m, 1).parent = e
            for c in range(3): o = V(x + q * 1.25, p.y - 1., p.z - .35 + w_); R_(('c', k, c), tube([o, o + V(q * (.18 + .12 * (c - 1)), -.25, -.12 + .16 * (c - 1)), o + V(q * .5, -.3, -.42 + .26 * (c - 1))], lambda v: .10 * (1 - v) + .012, seg=6), wh, 0).parent = e
        hd.location = P[-1] + V(0, -.45, .25); hd.rotation_euler = (math.radians(6 + 3 * math.sin(TAU * t)), 0, math.radians(22 * math.sin(TAU * t + .8)))
        for s_ in (-1, 1):
            p = [hd.location + V(s_ * (.35 + 2.1 * v), -1.4 + .8 * v, -.35 + .9 * math.sin(v * 2.4 + .3) - .9 * v + .28 * v * math.sin(TAU * (t - v * .7) + s_)) for v in [q / 16 for q in range(17)]]; R_(('w', s_), tube(p, lambda v: .065 * (1 - v) + .015, seg=6), wh, 0, False).parent = e
    e.scale = (1.06, 1.06, 1.06); e.location = (0, 0, -.2); return step

# ---------------------------------------------------------------- blades and blossom
def rosehead(R, m, group, n=20, open_=1.):
    e = empty(); random.seed(2)
    for i in range(n):
        t = i / (n - 1); a = i * 2.39996; sp = lerp(1.75, .72, t); h = R * lerp(1.0, .98, t); lean = lerp(.05, 1.12, t ** 1.2) * open_; r0 = R * lerp(.05, .34, t); vs, fs = [], []; U, K = 12, 9
        for j in range(K + 1):
            v = j / K
            for k in range(U + 1):
                u = k / U * 2 - 1; ed = 1 - .16 * abs(u) ** 3 - .05 * math.cos(u * 9 + i); q = v * h * ed; cu = max(0, v - .72) / .28; r = r0 + math.sin(lean) * q + cu ** 2 * R * .16 * (t ** .5) + R * .10 * v * (1 - u * u) * .5; z = math.cos(lean) * q - cu ** 2 * R * .10 * t; b = a + u * sp * (.35 + .65 * min(1, v * 2.2)) * .62
                vs.append((math.cos(b) * r, math.sin(b) * r, z))
        for j in range(K):
            for k in range(U): q = j * (U + 1) + k; fs.append((q, q + 1, q + U + 2, q + U + 1))
        put(e, add(mesh(vs, fs), m, group))
    return e
def leafat(p, a, L, m, group, tilt=0.): o = add(quadleaf(L, L * .30, .10, .35), m, group, True, False); o.location = p; o.rotation_euler = (math.radians(tilt), -math.radians(a), 0); return o
@scene(40)
def swords():
    longsword(6.0, -6.6, .60, 2.35); g = mat(.60); lf = mat(.75); rs = rosehead(1.75, mat(.85), 1); rs.location = (0, -.75, .55); rs.rotation_euler = (math.radians(78), 0, 0); L = 4.4; P = []
    for i in range(120): u = i / 119; a = u * TAU * 2.3 + 1.1; P.append(V(math.cos(a) * .86, math.sin(a) * .62, lerp(-.2, -5.0, u)))
    add(tube(P, lambda t: .15 - .07 * t, seg=8), g, 3)
    for i in range(8, 116, 9): p = P[i]; o = V(p.x, p.y, 0).normalized(); add(tube([p, p + o * .20 + V(0, 0, .05), p + o * .42 + V(0, 0, .16)], lambda t: .09 * (1 - t) + .01, seg=6), g, 3, False)
    for i, a, l in ((22, 200, 1.05), (49, -18, 1.0), (75, 205, .9), (101, -25, .8)): p = P[i]; leafat(p + V(0, -.2, 0), a, l, lf, 3)
    leafat((.9, -.6, .3), 8, 1.5, lf, 3); leafat((-.9, -.6, .3), 172, 1.5, lf, 3); random.seed(6); pm = mat(.85); pt = [(add(quadleaf(.62, .26, .3, .5), pm, 1, True, False), random.random(), random.uniform(-2.6, 2.6), random.uniform(0, 6)) for _ in range(5)]
    def step(f, t):
        for o, p0, x, r in pt: u = (p0 + t) % 1; o.location = (x * (.4 + .6 * u) + .5 * math.sin(u * 7 + r), -1.5, .4 - u * 8.2); o.rotation_euler = (r + u * 6, u * 5 + r, r + u * 4)
        rs.rotation_euler = (math.radians(78 + 3 * math.sin(TAU * t)), 0, math.radians(6 * math.sin(TAU * t)))
    return step
def blossom(R, m, mc, group):
    e = empty()
    for k in range(5):
        a = TAU * k / 5; p = [(0, 0), (.30 * R, .30 * R), (.72 * R, .42 * R), (1.0 * R, .20 * R), (.86 * R, 0), (1.0 * R, -.20 * R), (.72 * R, -.42 * R), (.30 * R, -.30 * R)]; q = spline([(x, y, 0) for x, y in p], 5, True); c, s_ = math.cos(a), math.sin(a); o = add(slab([(v.x * c - v.y * s_, v.x * s_ + v.y * c) for v in q][::-1], .02, .03), m, group, True, False); o.rotation_euler = (0, 0, 0); o.location = (0, -.01 * k, 0); o.parent = e
        put(e, ball((.30 * R * c, -.12, .30 * R * s_), .05 * R + .02, mc, 3, False, seg=8))
    put(e, ball((0, -.12, 0), .11 * R, mc, 3, False, seg=10)); return e
@scene(40)
def sakura():
    st = mat(.88); k = empty(); k.rotation_euler = (0, math.radians(13), 0); k.location = (.35, 0, .3); n = 40; vs, fs = [], []
    for i in range(n + 1): t = i / n; z = lerp(2.55, -6.3, t); x = .85 * (t ** 2) ; w = .36 * (1 if t < .93 else math.sqrt(max(0, 1 - ((t - .93) / .07) ** 2))); vs += [(x - w, 0, z), (x - w * .1, -.22, z), (x + w, -.05, z)]
    for i in range(n): a = i * 3; fs += [(a, a + 1, a + 4, a + 3), (a + 1, a + 2, a + 5, a + 4)]
    put(k, add(mesh(vs, fs), st, 0, True, False)); ts = ring(.0, .0, st) if False else add(tube([(0, 0, 2.50), (0, 0, 2.72)], [.86, .86], [.55, .55], side=lambda i: V(1, 0, 0), seg=40), mat(.35), 0, True, False); gr = add(tube([(0, 0, 2.72), (-.10, 0, 4.4), (-.26, 0, 5.9)], .33, .27, side=lambda i: V(1, 0, 0), seg=16), mat(.03), 1, True); put(k, ts, gr)
    for q in range(6): z = 3.05 + q * .47; x = -.02 - .028 * q * q * .35; o = add(slab([(x, z + .17), (x + .17, z), (x, z - .17), (x - .17, z)][::-1], .02), glow(1.), 2, False, False); o.location = (0, -.30, 0); put(k, o)
    br = mat(.03); B_ = spline([(-5.6, .5, -4.6), (-3.6, .4, -3.3), (-1.9, .1, -1.9), (-.2, -.55, -.9), (1.5, -.6, .7), (2.7, -.3, 2.7), (4.3, .1, 4.3)], 14); add(tube(B_, lambda t: .34 - .24 * t, seg=12), br, 1)
    for p, w in (([(-1.9, .1, -1.9), (-2.5, 0, -.4), (-2.3, 0, 1.2), (-3.0, 0, 2.6)], .17), ([(1.5, -.6, .7), (2.7, -.6, .5), (3.7, -.4, -.5)], .15), ([(-3.6, .4, -3.3), (-2.6, .2, -4.2), (-1.5, 0, -4.7)], .15), ([(-2.3, 0, 1.2), (-1.4, 0, 2.2)], .10), ([(2.7, -.3, 2.7), (2.0, -.2, 3.8), (2.2, -.2, 4.8)], .12)): add(tube(spline(p, 8), lambda t, w=w: w * (1 - .7 * t), seg=8), br, 1)
    pk, yl = mat(.92), glow(.5); fl = []
    for i, (x, z, R) in enumerate(((-.2, -.75, 1.05), (1.35, .75, .92), (-2.45, .1, .80), (-2.95, 2.5, .70), (3.45, -.35, .78), (2.55, 2.65, .86), (2.15, 4.6, .60), (-1.6, -4.6, .72), (-3.4, -3.1, .82), (-1.35, 2.2, .52), (3.9, 3.9, .62), (-1.3, -1.7, .55))): b = blossom(R, pk, yl, 3 if False else 4); b.location = (x, -1.0 - .05 * i, z); b.rotation_euler = (math.radians(12 * math.sin(i)), i * .7, math.radians(14 * math.cos(i * 2))); fl.append((b, i))
    random.seed(9); pt = [(add(quadleaf(.50, .22, .3, .5), pk, 4, True, False), random.random(), random.uniform(-3.6, 3.6), random.uniform(0, 6)) for _ in range(8)]
    def step(f, t):
        for b, i in fl: b.rotation_euler[1] = i * .7 + math.radians(4) * math.sin(TAU * t + i)
        for o, p0, x, r in pt: u = (p0 + t) % 1; o.location = (x + 1.6 * u + .5 * math.sin(u * 8 + r), -2, 6.5 - u * 14); o.rotation_euler = (r + u * 6, u * 6 + r, r + u * 5)
    return step

# ---------------------------------------------------------------- the gate, the helmet, the wave
@scene(40)
def torii():
    e = empty((0, 0, -.6)); m = mat(.86); 
    for s_ in (-1, 1): put(e, add(tube([(s_ * 2.75, 0, -4.6), (s_ * 2.35, 0, 2.2)], .33, seg=20), m, 0), add(tube([(s_ * 2.76, 0, -4.7), (s_ * 2.74, 0, -4.0)], .46, seg=20), mat(.25), 0))
    put(e, add(slab([(-3.5, .55), (3.5, .55), (3.5, 1.05), (-3.5, 1.05)], .18, .02), m, 0, True, False), add(slab([(-.24, 1.05), (.24, 1.05), (.24, 2.2), (-.24, 2.2)], .16, .02), m, 0, True, False)); up = [(x, 2.95 + .055 * x * x) for x in [lerp(-4.35, 4.35, k / 24) for k in range(25)]]; lo = [(x * .955, 2.2 + .040 * x * x) for x in [lerp(4.35, -4.35, k / 24) for k in range(25)]]; put(e, add(slab((up + lo)[::-1], .42, .02), m, 0, True, False)); up2 = [(x * 1.02, 3.32 + .060 * x * x) for x in [lerp(-4.45, 4.45, k / 24) for k in range(25)]]; lo2 = [(x, 2.98 + .055 * x * x) for x in [lerp(4.42, -4.42, k / 24) for k in range(25)]]; put(e, add(slab((up2 + lo2)[::-1], .58, .02), mat(.25), 0, True, False))
    sun = add(slab([(3.25 * math.cos(TAU * k / 96), 3.25 * math.sin(TAU * k / 96)) for k in range(96)], .02), glow(.60), 1, False, False); sun.location = (0, 5, .9)
    R_ = Redo(); wl = glow(.60); w2 = glow(1.); bd = glow(0.)
    def step(f, t):
        e.rotation_euler = (0, 0, math.radians(13) * math.sin(TAU * t))
        for i in range(6): z = -5.75 - i * .42; w = 3.6 - i * .42 + .35 * math.sin(TAU * t + i * 2.1); x = .3 * math.sin(TAU * t * 1 + i * 1.3); R_(('w', i), tube([(x - w, 0, z), (x + w, 0, z)], .055, seg=6), wl if i % 2 else w2, 1 if i % 2 else 2, False)
        for i in range(3):
            u = (t + i * .21) % 1; x, z = lerp(-4.4, 4.4, (u * .9 + .05)), 3.3 + .5 * math.sin(u * 5 + i) - i * .7; fl = math.sin(TAU * t * 5 + i * 2) * .30; R_(('b', i), tube(spline([(x - .55, 4, z + fl), (x - .22, 4, z + .10), (x, 4, z - .06), (x + .22, 4, z + .10), (x + .55, 4, z + fl)], 5), lambda v: .085 * math.sin(v * math.pi) + .012, seg=6), bd, 4, False, hide=not (abs(x) < 2.9))
    return step
@scene(40)
def helmet():
    e = empty((0, 0, -.5)); m = mat(.84, .3); vs, fs, keep = [], [], []; N, M = 160, 70
    for j in range(M + 1):
        v = j / M
        for i in range(N):
            a = TAU * i / N; x_, y_ = math.sin(a), -math.cos(a); q_ = abs((a + math.pi) % TAU - math.pi); zb = lerp(-3.9, -3.2, smooth(.2, .5, q_)) if q_ < .5 else lerp(-3.2, -1.7, smooth(.55, 1.25, q_)) + .0; z = lerp(3.0, zb, v); fr = max(0, y_ * -1)
            r = 2.15 * math.sqrt(max(0, 1 - ((z - .6) / 2.45) ** 2)) if z > .6 else 2.15 - .10 * (.6 - z) + (.32 * smooth(-1.6, -3.4, z) if fr < .3 else -.30 * smooth(-.8, -3.4, z)); flare = .14 * math.exp(-((z - .55) / .16) ** 2); r += flare; vs.append((x_ * r, y_ * r * 1.10 - .10 * fr * smooth(.4, -3, z), z))
            X_ = x_ * r; eye = (abs(X_) > .30) and ((abs(X_) - .98) / .72) ** 2 + ((z + .18 - .16 * abs(X_)) / .34) ** 2 < 1; slit = abs(X_) < lerp(.30, .62, smooth(-.6, -3.4, z)) and z < -.62; hole = y_ < 0 and (eye or slit); low = z < -2.5 and fr < .35 and fr > -.2 and False; keep.append(not hole)
    for j in range(M):
        for i in range(N):
            q = (j * N + i, j * N + (i + 1) % N, (j + 1) * N + (i + 1) % N, (j + 1) * N + i)
            if all(keep[k] for k in q): fs.append(q)
    h = add(mesh(vs, fs), m, 0); so = h.modifiers.new('s', 'SOLIDIFY'); so.thickness = .16; put(e, h, ball((0, .1, -.6), 1.92, glow(0), 4, False, scale=(1, 1, 1.35))); put(e, add(tube([(0, -2.42, .55), (0, -2.50, -.2), (0, -2.42, -.95)], [.24, .20, .30], [.10, .12, .10], side=lambda i: V(1, 0, 0), seg=12), m, 0))
    br = ring(2.22, .15, m, 0); br.scale = (1, 1.10, 1); br.location = (0, 0, .58); put(e, br); cr = empty(); cr.parent = e; hr = mat(.85); n = 23; R_ = Redo()
    put(cr, add(tube([(2.35 * math.cos(a), .0, .75 + 2.35 * math.sin(a)) for a in [lerp(.18, math.pi - .18, k / 40) for k in range(41)]], .17, .26, side=lambda i: V(0, 1, 0), seg=12), m, 0))
    def step(f, t):
        e.rotation_euler = (math.radians(-4), 0, math.radians(27) * math.sin(TAU * t))
        for k in range(n):   # hair of the crest, side to side as a centurion wore it
            a = lerp(.16, math.pi - .16, k / (n - 1)); d = V(math.cos(a), 0, math.sin(a)); L = 1.75 + .14 * math.sin(k * 2.4); s_ = .10 * math.sin(TAU * t * 2 - k * .45); q = V(-d.z, 0, d.x); p = V(0, 0, .75) + d * 2.45; o = R_(k, tube([p, p + d * L * .55 + q * s_ * .5, p + d * L + q * s_ * 1.3], [.27, .31, .13], [.30, .34, .10], side=lambda i: q, seg=10), hr, 1); o.parent = cr
    e.scale = (.94, .94, .94); return step
@scene(40)
def tide():
    R_ = Redo(); g = {v: glow(v) for v in (.05, .30, .60, 1.)}; mo = add(slab([(1.5 * math.cos(TAU * k / 64), 1.5 * math.sin(TAU * k / 64)) for k in range(64)], .02), g[1.], 2, False, False); mo.location = (1.9, 6, 4.3)
    def shape(k, p, v, group, y, line=True): o = R_(k, slab([(q[0], q[1]) for q in p], .02), g[v], group, line); o.location = (0, y, 0)
    def ccw(p): return p if sum(p[i][0] * p[(i + 1) % len(p)][1] - p[(i + 1) % len(p)][0] * p[i][1] for i in range(len(p))) > 0 else p[::-1]
    crest = [(-5.4, .6), (-4.6, 2.9), (-3.2, 4.5), (-1.4, 5.3), (.6, 5.1), (2.1, 4.0), (2.75, 2.5)]; under = [(2.75, 2.5), (1.6, 3.1), (.3, 2.9), (-.7, 1.9), (-.9, .3), (-.3, -1.6), (1.2, -3.1), (3.2, -3.9), (5.6, -4.1)]
    def step(f, t):
        b = .16 * math.sin(TAU * t); w = lambda p, k=1.: [(x + .10 * k * math.sin(TAU * t + y), y + b * k) for x, y in p]; C_ = [tuple(v)[:2] for v in spline([(x, y, 0) for x, y in w(crest)], 10)]; U_ = [tuple(v)[:2] for v in spline([(x, y, 0) for x, y in w(under)], 10)]; shape('body', ccw(C_ + U_[1:] + [(5.6, -9), (-5.4, -9)]), .30, 1, 3)
        for i, k in enumerate((.16, .32, .48, .64, .80)):   # the water running up inside it
            L_ = []; n = 40
            for q in range(n + 1):
                u = q / n; a = C_[min(len(C_) - 1, int(u * .80 * (len(C_) - 1)))]; c = U_[min(len(U_) - 1, int((.18 + (1 - u) * .82) * (len(U_) - 1)))]; L_.append((lerp(a[0], c[0], k + .05 * math.sin(TAU * (t + u * 1.5) + i)), lerp(a[1], c[1], k + .05 * math.sin(TAU * (t + u * 1.5) + i))))
            o = R_(('l', i), tube([(x, 0, z) for x, z in L_], lambda v: .13 * math.sin(math.pi * min(1, v * 1.04)) + .012, .02, side=lambda i_: V(1, 0, 0), seg=8), g[.60 if i % 2 else 1.], 1, False); o.location = (0, 2.4 - i * .02, 0)
        # foam: one white lip along the crest and claws that reach down from it
        lip = [(x, 0, z) for x, z in C_]; o = R_('lip', tube(lip, lambda v: .20 + .34 * v ** .7, .02, side=lambda i_: V(0, 0, 1) if False else (V(lip[min(len(lip) - 1, i_ + 1)][2] - lip[max(0, i_ - 1)][2], 0, -(lip[min(len(lip) - 1, i_ + 1)][0] - lip[max(0, i_ - 1)][0]))), seg=8), g[1.], 2, True); o.location = (0, 1.6, 0)
        for i in range(9):
            u = .30 + .70 * i / 8; p = C_[min(len(C_) - 1, int(u * (len(C_) - 1)))]; L = (.7 + 1.1 * u) * (1 + .12 * math.sin(TAU * t + i * 1.7)); a = math.radians(lerp(-112, -128, u) + 8 * math.sin(TAU * t + i)); q = [(p[0], 0, p[1]), (p[0] + L * .55 * math.cos(a + .35), 0, p[1] + L * .55 * math.sin(a + .35)), (p[0] + L * math.cos(a - .25), 0, p[1] + L * math.sin(a - .25))]; o = R_(('c', i), tube(spline(q, 7), lambda v: .30 * (1 - v) ** .8 + .07, .02, side=lambda i_: V(1, 0, .3), seg=8), g[1.], 2, True); o.location = (0, 1.7 + i * .01, 0); same_(o, R_.o['lip'])
            b_ = R_(('f', i), _ball(.13 + .05 * (i % 3)), g[1.], 2, False); b_.location = (q[2][0] + .1, 1.5, q[2][2] - .12); 
        for i in range(12): u = (i / 12 + t) % 1; r = R_(('s', i), _ball(.05 + .05 * (i % 3)), g[1.], 2, False); r.location = (2.2 + 1.9 * u + .5 * math.sin(i * 3), 1, 3.9 + 1.5 * math.sin(u * math.pi) * (.4 + (i % 4) * .2) - 3.4 * u * u)
        for i, (z0, am, v) in enumerate(((-4.3, .34, .60), (-5.7, .30, .05))):   # swells in front
            p = [(x, z0 + am * math.sin(x * TAU / 5.5 * (1 if i == 0 else 1) + TAU * t * (1 if i else -1) + i * 2)) for x in [lerp(-5.6, 5.6, k / 60) for k in range(61)]]; shape(('sw', i), ccw(p + [(5.6, -9), (-5.6, -9)]), v, 1, .8 - i * .4); o = R_(('sl', i), tube([(x, 0, z) for x, z in p], .10, .02, side=lambda i_: V(0, 0, 1), seg=6), g[1.], 2, False); o.location = (0, .7 - i * .4, 0)
    return step
def same_(a, b): a.color = b.color
