# The other subjects. Groups: 0 = white thing, 1 = accent, 2 = always light, 3 = second accent, 4 = always dark.
from lib import *
from scenes import S, scene, longsword, snake
import numpy as np
def empty(at=(0, 0, 0)): e = bpy.data.objects.new('e', None); bpy.context.scene.collection.objects.link(e); e.location = at; return e
def put(p, *obs):
    for o in obs: o.parent = p
    return p
def ring(R, r, m, group=0, line=True, seg=96, flat=None): return add(tube([(math.cos(a) * R, math.sin(a) * R, 0) for a in [TAU * k / seg for k in range(seg + 1)]], r, flat or r, side=lambda i: V(math.cos(TAU * i / seg), math.sin(TAU * i / seg), 0), seg=12, cap=False), m, group, line)
def disc(r0, r1, m, group=0, seg=128, line=True, wob=None):
    vs = []; [vs.extend([(math.cos(a) * r0, math.sin(a) * r0, 0), (math.cos(a) * r1, math.sin(a) * r1, 0)]) for a in [TAU * k / seg for k in range(seg)]]
    return add(mesh(vs, [(2 * k, 2 * k + 1, (2 * k + 3) % (2 * seg), (2 * k + 2) % (2 * seg)) for k in range(seg)]), m, group, line)
def twosided(v): m = mat(v); return m

# ---------------------------------------------------------------- planets
def banded(v0=.25, v1=.95, sc=2.6, warp=.5):
    m = mat(.8); n, l = m.node_tree.nodes, m.node_tree.links; tc = n.new('ShaderNodeTexCoord'); w = n.new('ShaderNodeTexWave'); w.wave_type = 'BANDS'; w.bands_direction = 'Z'; w.inputs['Scale'].default_value = sc; w.inputs['Distortion'].default_value = 2.2; w.inputs['Detail'].default_value = 3; w.inputs['Detail Scale'].default_value = 1.2; w.inputs['Detail Roughness'].default_value = .45
    mp = n.new('ShaderNodeMapping'); mp.inputs['Scale'].default_value = (.35, .35, 1); l.new(tc.outputs['Object'], mp.inputs[0]); l.new(mp.outputs[0], w.inputs[0]); r = n.new('ShaderNodeValToRGB'); r.color_ramp.elements[0].position = .30; r.color_ramp.elements[1].position = .62; r.color_ramp.elements[0].color = (v0,) * 3 + (1,); r.color_ramp.elements[1].color = (v1,) * 3 + (1,); l.new(w.outputs['Fac'], r.inputs[0]); l.new(r.outputs[0], n['Principled BSDF'].inputs['Base Color']); return m
@scene(40)
def orbit():
    sy = empty(); sy.rotation_euler = (math.radians(17), math.radians(24), 0); gl = ball((0, 0, 0), 2.35, banded(), 0, seg=64); w = mat(.85); rs = [disc(3.0, 3.72, w), disc(3.86, 4.35, mat(.45))]; mo = ball((0, 0, 0), .46, mat(.9)); put(sy, gl, mo, *rs); sy.location = (0, 0, .4); sy.scale = (.95,) * 3
    def step(f, t): gl.rotation_euler = (0, 0, t * TAU / 1); a = t * TAU; mo.location = (math.cos(a) * 5.1, math.sin(a) * 5.1, .5 * math.sin(a)); sy.rotation_euler[1] = math.radians(24 + 2.5 * math.sin(a))
    return step
def rock(r, seed, m, group=0):
    bpy.ops.mesh.primitive_ico_sphere_add(subdivisions=2, radius=1); o = bpy.context.object; me = o.data.copy(); bpy.data.objects.remove(o)
    for v in me.vertices: v.co = v.co * r * (1 + .45 * noise.noise(v.co * 1.3 + Vector((seed * 7.1, 0, 0))))
    return add(me, m, group, True, False)
@scene(40)
def planet():
    sy = empty((0, 0, .3)); sy.rotation_euler = (math.radians(20), math.radians(-20), 0); m = mat(.8); gl = ball((0, 0, 0), 2.7, banded(.30, 1., 1.7), 1, seg=64); rk = []; random.seed(4); w = mat(.85); put(sy, gl)
    for i in range(46): a, R = TAU * i / 46 + random.uniform(-.05, .05), random.gauss(4.15, .26); o = rock(random.choice((.10, .13, .17, .24, .34)), i, w); put(sy, o); rk.append((o, a, R, random.uniform(-.16, .16)))
    def step(f, t):
        gl.rotation_euler = (0, 0, t * TAU)
        for i, (o, a, R, z) in enumerate(rk): b = a + t * TAU; o.location = (math.cos(b) * R, math.sin(b) * R, z); o.rotation_euler = (b * 2, b, i)
    return step
@scene(40)
def void():
    # the hole, the light bent round it, the disc of matter seen almost from the side
    e = empty((0, 0, .2)); e.scale = (1.06,) * 3; bk = ball((0, 0, 0), 1.80, glow(0), 4, False, seg=64); n_ = 260
    def streak(name, r0, r1, tilt, amp, g=0):
        obs = []
        for q in range(5):
            r = lerp(r0, r1, q / 4.); vs, fs, ln = [], [], n_
            for k in range(ln + 1): a = TAU * k / ln; w = (r1 - r0) / 8.6 * (.62 + .38 * math.sin(a * (1 + q % 2) + q * 2.1)); vs += [((r - w) * math.cos(a), (r - w) * math.sin(a), 0), ((r + w) * math.cos(a), (r + w) * math.sin(a), 0)]
            fs = [(2 * k, 2 * k + 1, 2 * k + 3, 2 * k + 2) for k in range(ln)]; o = add(mesh(vs, fs), glow(1. if q < 3 else .55), g, False); o.parent = tilt; obs.append((o, 1 if q % 2 else 1))
        return obs
    fl = empty(); fl.parent = e; fl.rotation_euler = (math.radians(9), math.radians(-13), 0); up = empty(); up.parent = e; up.rotation_euler = (math.radians(90), 0, 0); up.location = (0, .3, 0)
    A = streak('d', 2.2, 4.7, fl, 1); B_ = streak('u', 2.0, 2.95, up, 1)
    def step(f, t):
        for i, (o, d) in enumerate(A + B_): o.rotation_euler = (0, 0, t * TAU * (1 if i % 9 < 5 else 1))
    return step

# ---------------------------------------------------------------- fire
def tongue_mesh(p, w, seg=16): return tube(p, lambda t: w * (math.sin(min(1, t * 2.1) * math.pi / 2) ** .8 * (1 - t) ** .72 + .012), lambda t: .55 * w * (math.sin(min(1, t * 2.1) * math.pi / 2) ** .8 * (1 - t) ** .72 + .012), side=lambda i: V(1, 0, 0), seg=seg)
def flame(at, h, w, ph, t, m, group, y=0., sway=.22, turns=1, n=26):
    p = []
    for i in range(n): u = i / (n - 1); p.append(V(at[0] + sway * h * u ** 1.4 * math.sin(TAU * (u * .9 - t * turns) + ph) * .62, at[1] + y, at[2] + h * (1 + .06 * math.sin(TAU * t * turns + ph)) * u))
    return tongue_mesh(p, w)
class Redo:
    """Objects whose shape is made again each frame."""
    def __init__(self): self.o = {}
    def __call__(self, k, me, m, group, line=True, hide=False):
        if k not in self.o: self.o[k] = add(me, m, group, line)
        else: old = self.o[k].data; me.materials.append(dress(m, group)); me.polygons.foreach_set('use_smooth', [True] * len(me.polygons)); self.o[k].data = me; bpy.data.meshes.remove(old)
        self.o[k].hide_render = hide; return self.o[k]
@scene(40)
def ember():
    st = add(tube([(-.05, 0, -6.2), (.04, 0, -3), (0, 0, .4)], lambda t: .30, .30, side=lambda i: V(1, 0, 0), seg=4), mat(.85), 0, True, False); hd = ball((0, 0, .75), .52, mat(.10), 0, scale=(1, 1, 1.35)); R_ = Redo(); g1, g2, g3 = glow(.30), glow(.60), glow(1.); random.seed(3); sp = [(random.random(), random.uniform(-1.5, 1.5), random.uniform(.06, .12)) for _ in range(14)]
    dots = [ball((0, 0, 0), s_[2], g2, 1, False, seg=8) for s_ in sp]
    def step(f, t):
        R_('a', flame((0, 0, .1), 5.6, 1.42, 0, t, g1, 1), g1, 1, False); R_('b', flame((0, -.9, .25), 4.1, .98, .3, t, g2, 1), g2, 1, False); R_('c', flame((0, -1.8, .4), 2.5, .58, .6, t, g3, 1), g3, 1, False)
        for o, (a, x, s_) in zip(dots, sp): u = (a + t) % 1; o.location = (x * (.5 + u) + .3 * math.sin(u * 9 + x * 5), -1, 1.5 + u * 5.6); o.scale = [s_ * (1 - u ** 3)] * 3
    return step

# ---------------------------------------------------------------- ice
def flakearm(L, side, w=.17):
    """One rib with its branches as flat quads, x = along."""
    out = [[(0, w), (L * .94, w * .8), (L, 0), (L * .94, -w * .8), (0, -w)]]
    for at_, ln in side:
        for s_ in (-1, 1): a = math.radians(60) * s_; d = V(math.cos(a), math.sin(a), 0); n = V(-d.y, d.x, 0) * w * .86; o = V(at_, 0, 0); out.append([tuple((o + n))[:2], tuple(o + d * ln * .92 + n)[:2], tuple(o + d * ln)[:2], tuple(o + d * ln * .92 - n)[:2], tuple(o - n)[:2]])
    return out
def crystal(L, side, hexr, group=0, w=.17, depth=.12, bev=.07):
    e = empty(); m = mat(.86, .35)
    def poly(p): o = add(slab(p, depth, bev), m, group, False, False); o.parent = e; return o
    for k in range(6):
        a = math.radians(60) * k + math.pi / 2; c, s_ = math.cos(a), math.sin(a)
        for q in flakearm(L, side, w): q = [(x * c - y * s_, x * s_ + y * c) for x, y in q]; poly(q if sum(q[i][0] * q[(i + 1) % len(q)][1] - q[(i + 1) % len(q)][0] * q[i][1] for i in range(len(q))) > 0 else q[::-1])
    if hexr:
        for r, d in ((hexr, .10), (hexr * .58, .30)): o = add(slab([(r * math.cos(math.radians(60) * k + math.pi / 2), r * math.sin(math.radians(60) * k + math.pi / 2)) for k in range(6)], depth + d, bev), m, group, True, False); o.parent = e
    return e
@scene(40)
def frost():
    e = crystal(4.4, ((1.75, 1.35), (2.75, 1.25), (3.62, .72)), .95); e.location = (0, 0, .2)
    def step(f, t): e.rotation_euler = (0, 0, math.radians(38) * math.sin(TAU * t)); 
    return step
@scene(40)
def xflake():
    e = crystal(4.3, ((1.3, .8), (2.35, 1.75), (3.35, .95)), 1.35, 1, .20); e.location = (0, 0, .2)
    def step(f, t): e.rotation_euler = (0, math.radians(60) * t, math.radians(26) * math.sin(TAU * t))
    return step
@scene(40)
def glacier():
    bpy.ops.mesh.primitive_ico_sphere_add(subdivisions=3, radius=1); o = bpy.context.object; me = o.data.copy(); bpy.data.objects.remove(o)
    for v in me.vertices:
        c = v.co.copy(); n_ = noise.noise(c * 1.5 + Vector((3.1, 1.7, .4))) * .55 + noise.noise(c * 3.3 + Vector((9, 2, 5))) * .30; k = 1 + n_; z = c.z
        v.co = Vector((c.x * 2.55 * k * (.95 if z < 0 else .74 - .34 * z), c.y * 2.3 * k * (.95 if z < 0 else .74 - .34 * z), (z * 3.0 * k if z > 0 else z * 5.0 * k) + 2.0))
    top, bot = me.copy(), me
    import bmesh
    for m_, keep in ((top, 1), (bot, -1)):
        b = bmesh.new(); b.from_mesh(m_); bmesh.ops.bisect_plane(b, geom=b.verts[:] + b.edges[:] + b.faces[:], plane_co=(0, 0, 1.9), plane_no=(0, 0, 1), clear_inner=keep > 0, clear_outer=keep < 0); b.to_mesh(m_); b.free()
    e = empty(); put(e, add(top, mat(.92), 0, True, False), add(bot, mat(.62), 1, True, False)); w = [add(tube([(x0, -3, z_), (x1, -3, z_)], .045, seg=6), glow(1.), 2, False) for x0, x1, z_ in ((-4.4, -2.5, 1.9), (2.3, 4.4, 1.9), (-3.9, -3.0, 1.55), (3.0, 3.8, 1.55))]
    def step(f, t):
        e.rotation_euler = (0, 0, t * TAU); e.location = (0, 0, .10 * math.sin(TAU * t))
        for i, o in enumerate(w): o.location = (.18 * math.sin(TAU * t + i * 1.7), 0, 0)
    return step

# ---------------------------------------------------------------- crowns, kings, emblems
@scene(48)
def founder():
    e = empty((0, 0, -.1)); g = mat(.85, .35); n = 8; R0, R1 = 2.55, 3.05; seg = 192; vs, fs = [], []
    for k in range(seg):
        a = TAU * k / seg; u = abs(((k / seg * n) % 1) - .5) * 2; top = 1.05 + 2.15 * u ** 1.25; 
        for z, r in ((-1.5, R0), (-.62, R0 + .03), (top, lerp(R0, R1, (top + .62) / 3.9)), (top, lerp(R0, R1, (top + .62) / 3.9) - .16), (-1.5, R0 - .16)): vs.append((math.cos(a) * r, math.sin(a) * r, z))
    for k in range(seg):
        for q in range(4): fs.append((k * 5 + q, ((k + 1) % seg) * 5 + q, ((k + 1) % seg) * 5 + q + 1, k * 5 + q + 1))
    b = add(mesh(vs, fs), g, 0); b.parent = e
    for z, r in ((-1.52, .17), (-.66, .12)): o = ring(R0 + .04, r, g, 0); o.location = (0, 0, z); o.parent = e
    for k in range(n):
        a = TAU * (k + 0) / n; o = ball((math.cos(a) * (R1 + .02), math.sin(a) * (R1 + .02), 3.42), .30, g, 0, seg=20); o.parent = e
        a = TAU * (k + .5) / n; o = ball((math.cos(a) * (R0 + .06), math.sin(a) * (R0 + .06), -1.08), .30, mat(.55, .1), 1, seg=16, scale=(1, 1, 1.15)); o.parent = e
    cap = ball((0, 0, .1), 2.2, mat(.30), 3, True, scale=(1, 1, .92)); cap.parent = e
    def step(f, t): e.rotation_euler = (math.radians(-13), 0, t * TAU / 4)
    return step
@scene(40)
def king():
    g = mat(.85, .3); e = empty((0, 0, -.2)); P = [(2.05, -5.2), (2.05, -4.75), (1.75, -4.6), (1.95, -4.3), (1.72, -4.0), (1.30, -3.6), (.98, -2.6), (.80, -1.2), (.74, .3), (.80, .9), (1.28, 1.15), (1.28, 1.36), (.92, 1.5), (1.10, 1.72), (.92, 1.9), (.80, 2.05), (1.05, 2.9), (1.34, 3.75), (1.20, 3.95), (.70, 4.12), (.34, 4.42), (.001, 4.5)]
    prof = []; [prof.extend([(lerp(P[i][0], P[i + 1][0], q / 4), lerp(P[i][1], P[i + 1][1], q / 4)) for q in range(4)]) for i in range(len(P) - 1)]
    for a_, b_ in ((0, 14), (14, 40), (40, 60), (60, len(prof))): put(e, add(lathe(prof[a_:b_ + 1], 64), g, 0))
    cr = [(-.17, 4.3), (.17, 4.3), (.17, 5.0), (.62, 4.86), (.62, 5.5), (.17, 5.36), (.26, 6.0), (-.26, 6.0), (-.17, 5.36), (-.62, 5.5), (-.62, 4.86), (-.17, 5.0)]; put(e, add(slab(cr, .16, .05), g, 0, True, False))
    for k in range(8): a = TAU * k / 8; put(e, ball((math.cos(a) * 1.27, math.sin(a) * 1.27, 3.72), .17, g, 0, seg=12))
    gem = ball((0, 0, -.35), .9, mat(.6, .1), 1, seg=8); bpy.data.objects.remove(gem)
    def step(f, t): e.rotation_euler = (math.radians(-6), 0, t * TAU / 2)
    return step
def text(s, size, depth, bevel, font, m, group, spacing=1.):
    c = bpy.data.curves.new('t', 'FONT'); c.body = s; c.size = size; c.extrude = depth; c.bevel_depth = bevel; c.bevel_resolution = 5; c.align_x = 'CENTER'; c.align_y = 'CENTER'; c.space_character = spacing; c.font = bpy.data.fonts.load(font); c.resolution_u = 24
    o = bpy.data.objects.new('t', c); bpy.context.scene.collection.objects.link(o); me = bpy.data.meshes.new_from_object(o.evaluated_get(bpy.context.evaluated_depsgraph_get())); bpy.data.objects.remove(o); me.transform(Matrix.Rotation(math.pi / 2, 4, 'X')); return add(me, m, group, True, True)
def chrome():
    m = mat(.9, .06, 1.); return m
def studio():
    """Bright bands for metal to mirror."""
    w = bpy.context.scene.world.node_tree; n, l = w.nodes, w.links; tc = n.new('ShaderNodeTexCoord'); s_ = n.new('ShaderNodeSeparateXYZ'); r = n.new('ShaderNodeValToRGB'); l.new(tc.outputs['Generated'], s_.inputs[0]); mp = n.new('ShaderNodeMapRange'); mp.inputs[1].default_value = -1; l.new(s_.outputs[2], mp.inputs[0]); l.new(mp.outputs[0], r.inputs[0]); e = r.color_ramp.elements
    e[0].position = 0; e[0].color = (.02, .02, .02, 1); e[1].position = 1; e[1].color = (1, 1, 1, 1)
    for p_, v in ((.40, .10), (.485, .55), (.50, .02), (.56, .30), (.70, .95), (.78, .25), (.88, 1.)): x = e.new(p_); x.color = (v, v, v, 1)
    l.new(r.outputs[0], n['Background'].inputs[0]); n['Background'].inputs[1].default_value = 1.
@scene(40)
def sixseven():
    studio(); o = text('67', 9.2, .30, .30, 'C:/Windows/Fonts/ariblk.ttf', chrome(), 0, .86); o.location = (0, 0, .1); o.scale = (.86, 1, 1.12)
    def step(f, t): o.rotation_euler = (math.radians(12), 0, math.radians(32) * math.sin(TAU * t))
    return step
@scene(48)
def celestial():
    e = empty((0, 0, .2)); w = mat(.85, .3); rs = []
    for R, r, tilt in ((4.45, .24, (90, 0, 20)), (3.80, .22, (62, 30, 0)), (3.15, .20, (25, -50, 40))):
        p = empty(); p.parent = e; p.rotation_euler = [math.radians(q) for q in tilt]; o = ring(R, r * .62, w, 0, flat=r * .8); o.parent = p; rs.append((p, o)); b = ball((R, 0, 0), .40, w, 0, seg=20); b.parent = o
    core = empty(); core.parent = e; g = mat(.8, .3)
    for k in range(12):
        a = TAU * k / 12; L = 2.25 if k % 2 == 0 else 1.5; d = V(math.cos(a), 0, math.sin(a)); n_ = V(-math.sin(a), 0, math.cos(a)); vs = [d * .55 + n_ * .34, d * .55 - n_ * .34, d * L, d * .6 + V(0, -.34, 0), d * .6 + V(0, .34, 0)]; o = add(mesh(vs, [(0, 2, 3), (3, 2, 1), (1, 2, 4), (4, 2, 0)]), g, 1, True, False); o.parent = core
    put(core, ball((0, 0, 0), .78, g, 1))
    def step(f, t):
        core.rotation_euler = (0, TAU * t / 6, 0)
        for i, (p, o) in enumerate(rs): o.rotation_euler = (0, 0, TAU * t * (1 if i % 2 else -1)); p.rotation_euler[2] = math.radians((20, 0, 40)[i]) + TAU * t * (0 if i == 0 else 1 if i % 2 else -1)
    return step

# ---------------------------------------------------------------- weather
@scene(40)
def lightning():
    w = mat(.95); bl = [(-3.1, .1, 2.6, 1.35), (-1.9, -.7, 3.5, 1.65), (-.1, -.9, 4.0, 1.95), (1.8, -.6, 3.5, 1.7), (3.1, .1, 2.6, 1.3), (-1.2, -1.2, 2.5, 1.45), (.7, -1.3, 2.5, 1.55), (2.1, -.9, 2.3, 1.2), (-2.5, -.7, 2.1, 1.05)]; cl = [ball((x, y, z), r, w, 0) for x, y, z, r in bl]
    for o in cl[1:]: same(o, cl[0])
    def bolt(p, w_): return slab(p, .10, .03)
    A = [(-.35, 1.7), (1.35, 1.7), (.25, -.75), (1.55, -.75), (-1.15, -5.9), (-.30, -2.05), (-1.45, -2.05)]; B_ = [(1.75, 1.6), (2.55, 1.6), (2.0, .25), (2.65, .25), (1.35, -2.5), (1.75, -.55), (1.2, -.55)]; D_ = [(-2.55, 1.5), (-1.8, 1.5), (-2.3, .2), (-1.7, .2), (-2.85, -2.2), (-2.5, -.5), (-3.05, -.5)]
    bs = [add(bolt(p, 1), glow(v), 1, True, False) for p, v in ((A, 1.), (B_, 1.), (D_, 1.))]; [setattr(o, 'location', (0, .6, 0)) for o in bs]; on = {0: (0, 1, 2, 3, 6, 7, 8, 9, 10, 11, 12, 13), 1: (3, 4, 7, 8, 9), 2: (20, 21, 24, 25, 26, 27)}; on[0] = on[0] + (22, 23, 26, 27, 28, 29, 30, 31, 32, 33)
    dr = [add(tube([(0, 0, 0), (-.16, 0, -.55)], .05, seg=6), glow(.7), 0, False) for _ in range(9)]; random.seed(8); dp = [(random.uniform(-3.3, 3.3), random.random()) for _ in dr]
    def step(f, t):
        for i, o in enumerate(cl): x, y, z, r = bl[i]; k = 1 + .035 * math.sin(TAU * t + i * 1.3); o.scale = (r * k, r * k, r * k); o.location = (x, y, z + .06 * math.sin(TAU * t + i))
        for i, o in enumerate(bs): o.hide_render = f not in on[i]
        for o, (x, p) in zip(dr, dp): u = (p + t * 2) % 1; o.location = (x - u * 1.6, .8, 1.3 - u * 7.4); o.hide_render = u > .93
    return step

# ---------------------------------------------------------------- spider
@scene(40)
def trapper():
    e = empty(); w = glow(0.); rs = []; n = 13; random.seed(5); C_ = V(-.6, 1.5, 3.1); sp = [(TAU * k / n + random.uniform(-.09, .09), random.uniform(8.5, 12)) for k in range(n)]
    for a, L in sp: add(tube([C_, C_ + V(math.cos(a), 0, math.sin(a)) * L], .038, seg=6), w, 4, False)
    for q in range(11):
        R_ = .55 + q * .62 + q * q * .035; p = []
        for k in range(n):
            a0, a1 = sp[k][0], sp[(k + 1) % n][0] + (TAU if k == n - 1 else 0); r0 = R_ * (1 + .06 * math.sin(k * 2.3 + q)); r1 = R_ * (1 + .06 * math.sin(((k + 1) % n) * 2.3 + q))
            for u in range(6): u_ = u / 6; a = lerp(a0, a1, u_); r = lerp(r0, r1, u_) * (1 - .17 * math.sin(math.pi * u_)); p.append(C_ + V(math.cos(a), 0, math.sin(a)) * r)
        add(tube(p + [p[0]], .032, seg=6, cap=False), w, 4, False)
    b = mat(.05, .28); body = empty(); parts = [ball((0, 0, -.9), 1.12, b, 1, scale=(1, 1, 1.28)), ball((0, -.1, .72), .74, b, 1, scale=(1, 1, .95))]
    for s_ in (-1, 1): parts += [ball((s_ * .24, -.72, .98), .13, glow(1), 2, False, seg=10), ball((s_ * .50, -.60, 1.02), .08, glow(1), 2, False, seg=10), add(tube([(s_ * .2, -.6, .2 + .3), (s_ * .26, -.8, .1)], lambda t: .10 * (1 - .8 * t), seg=8), b, 1)]
    hg = add(slab([(-.36, .1), (.36, .1), (.07, -.5), (.36, -1.1), (-.36, -1.1), (-.07, -.5)], .02), glow(1.), 3, False, False); hg.location = (0, -1.16, -.45); parts.append(hg); put(body, *parts); R2 = Redo(); th = Redo()
    L = [(.55, 1.05, 1.9, 2.35, 2.55, 4.0), (.62, .85, 2.5, 1.35, 3.6, .9), (.62, .55, 2.45, .1, 3.35, -2.1), (.5, .35, 1.75, -.9, 1.95, -3.6)]
    def step(f, t):
        z = -1.2 + .75 * math.sin(TAU * t); body.location = (.15 * math.sin(TAU * t + 1), 0, z)
        for s_ in (-1, 1):
            for i, (x0, z0, x1, z1, x2, z2) in enumerate(L):
                q = .16 * math.sin(TAU * t * 2 + i * 1.7 + s_); o = R2((s_, i), tube(spline([(s_ * x0 * .6, -.2, z0 * .8), (s_ * x1, -.6, z1 + q), (s_ * (x1 * .35 + x2 * .65), -.4, lerp(z1, z2, .5) + q * .5), (s_ * x2, .2, z2 - q * .4)], 8), lambda u: .17 * (1 - u) + .055, seg=10), b, 1); o.parent = body
        th('t', tube([(body.location.x, .1, z + 1.3), (C_.x * .2, .3, 8.4)], .05, seg=6), w, 4, False)
    return step
