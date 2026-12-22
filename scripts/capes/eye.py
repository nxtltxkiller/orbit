"""The burning eye: skin, lid, lashes and a wet eyeball in full colour. blender -b -P eye.py -- <frames|f,f,f>  -> r/eye/NN_c.png"""
import sys; sys.path.insert(0, __import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from lib import *
import numpy as np
N = 48; EX = .15; DR = 'dragon' in sys.argv
def sm(a, b, x): t = np.clip((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t)
def noise2(seed, nx, nz, x, z, oct=5, x0=-7., x1=7., z0=-10., z1=10., ridge=False):
    r = np.random.RandomState(seed); o = np.zeros_like(x); amp = 1.; tot = 0
    for k in range(oct):
        g = r.rand(int(nz * 2 ** k) + 2, int(nx * 2 ** k) + 2); u = (x - x0) / (x1 - x0) * (g.shape[1] - 2); v = (z - z0) / (z1 - z0) * (g.shape[0] - 2); i, j = np.clip(u.astype(int), 0, g.shape[1] - 2), np.clip(v.astype(int), 0, g.shape[0] - 2); a, b = u - i, v - j; a, b = a * a * (3 - 2 * a), b * b * (3 - 2 * b); q = (g[j, i] * (1 - a) + g[j, i + 1] * a) * (1 - b) + (g[j + 1, i] * (1 - a) + g[j + 1, i + 1] * a) * b
        o += amp * (1 - np.abs(2 * q - 1) if ridge else q); tot += amp; amp *= .55
    return o / tot
def lids(x, shut):
    q = np.clip(np.abs(x + .15) / 4.45, 0, 1); mid = -.10 + .055 * x; up = mid + 2.05 * (1 - q ** 2.1) ** .85 * (1 + .06 * x / 4.4); lo = mid - 1.50 * (1 - q ** 2.4) ** .95; c = lo + .12 * (1 - q ** 4); return up + (c - up) * shut, lo
RE, YC = 5.2, 4.9
def ball_y(x, z): return YC - np.sqrt(np.maximum(RE ** 2 - x ** 2 - z ** 2, .8))
def face_y(x, z): return -.35 - 1.7 * np.exp(-((z - 5.6 - .05 * x) / 1.9) ** 2) - 1.5 * np.exp(-((x - 6.2) / 2.2) ** 2) + .05 * np.maximum(0, -x - 1.5) ** 1.8 - .5 * np.exp(-((z + 5.5) / 2.6) ** 2)
def sheet(top, shut):
    NX, NV = 420, 330; x = np.linspace(-6.2, 6.2, NX); up, lo = lids(x, shut); up0, lo0 = lids(x, 0.); e = up if top else lo; end = 9.6 if top else -9.6; v = np.linspace(0, 1, NV) ** 1.55; X = np.tile(x, (NV, 1)); Z = e + (end - e) * v[:, None]; ex = np.maximum(0, np.abs(X + .15) - 3.9) * .9; s = np.hypot(np.abs(Z - e), ex); s0 = np.hypot(np.abs(Z - (up0 if top else lo0)), ex); wrap = sm(1.0, 3.2, s); Y = (ball_y(X, Z) - .34) * (1 - wrap) + face_y(X, Z) * wrap; side = sm(3.2, 6.6, np.abs(X)); Y = Y * (1 - side) + (face_y(X, Z) * .55 + .7) * side
    if top: Y += .42 * np.exp(-((s0 - 1.25 - .10 * np.sin(X * .6)) / .20) ** 2) * (1 - .85 * shut) * (1 - side); Y -= .30 * np.exp(-((s0 - 1.75) / .45) ** 2) * (1 - side)
    else: Y += .16 * np.exp(-((s - .85) / .14) ** 2) * (1 - side); Y += .20 * np.exp(-((s - 2.1 - .1 * X) / .22) ** 2); Y -= .14 * np.exp(-((s - .40) / .25) ** 2)
    rr = np.hypot(X, Z * 1.25); th = np.arctan2(Z, X); wr = noise2(5, 26, 10, th * 2.2, rr * 1.6 - 6, 4, ridge=True); po = noise2(8 + top, 60, 90, X, Z, 3, ridge=True); lump = noise2(12, 9, 12, X, Z, 4); soft_ = sm(.10, .9, s)
    Y -= soft_ * (.20 * (wr - .5) + .05 * (po - .5) + .30 * (lump - .5)); Y[0] = ball_y(x, e) + .05; Z[0] = e; Y[1] -= .02                # first row tucks in to the eyeball: the wet edge
    V_ = np.stack([X, Y, Z], -1).reshape(-1, 3); i = np.arange((NV - 1) * (NX - 1)); r, c = i // (NX - 1), i % (NX - 1); a = r * NX + c; F = np.stack([a, a + 1, a + NX + 1, a + NX], 1); F = F if top else F[:, ::-1]; me = bpy.data.meshes.new('lid'); me.vertices.add(len(V_)); me.vertices.foreach_set('co', V_.astype(np.float32).ravel()); me.loops.add(F.size); me.loops.foreach_set('vertex_index', F.astype(np.int32).ravel()); me.polygons.add(len(F)); me.polygons.foreach_set('loop_start', np.arange(0, F.size, 4, dtype=np.int32)); me.polygons.foreach_set('use_smooth', [True] * len(F)); me.update(); return me
def skin():
    m = bpy.data.materials.new('skin'); m.use_nodes = True; n, l = m.node_tree.nodes, m.node_tree.links; b = n['Principled BSDF']; b.inputs['Base Color'].default_value = (.040, .008, .006, 1) if DR else (.060, .026, .022, 1); b.inputs['Roughness'].default_value = .30; b.inputs['Specular IOR Level'].default_value = .75; b.inputs['Coat Weight'].default_value = .5; b.inputs['Coat Roughness'].default_value = .16
    t = n.new('ShaderNodeTexCoord'); v = n.new('ShaderNodeTexVoronoi'); v.inputs['Scale'].default_value = 3.6 if DR else 13.; v.feature = 'DISTANCE_TO_EDGE'; w = n.new('ShaderNodeTexNoise'); w.inputs['Scale'].default_value = 3.; w.inputs['Detail'].default_value = 8; mx = n.new('ShaderNodeMix'); mx.data_type = 'VECTOR'; mx.inputs[0].default_value = .22; l.new(t.outputs['Object'], w.inputs['Vector']); l.new(t.outputs['Object'], mx.inputs[4]); l.new(w.outputs['Color'], mx.inputs[5]); l.new(mx.outputs[1], v.inputs['Vector'])
    p = n.new('ShaderNodeMath'); p.operation = 'POWER'; p.inputs[1].default_value = .5; l.new(v.outputs['Distance'], p.inputs[0]); bp = n.new('ShaderNodeBump'); bp.inputs['Distance'].default_value = .22 if DR else .045; bp.inputs['Strength'].default_value = .9 if DR else .55; l.new(p.outputs[0], bp.inputs['Height']); l.new(bp.outputs[0], b.inputs['Normal']); l.new(bp.outputs[0], b.inputs['Coat Normal']); return m
TX = 1024
def eye_tex(t):
    """The front of the eyeball, -3.4..3.4 across: white with veins, the burning iris, the pupil."""
    g = np.linspace(-3.4, 3.4, TX); X, Z = np.meshgrid(g, g); r = np.hypot(X, Z); a = np.arctan2(Z, X); R_ = 2.75 if DR else 2.22; pr = .70 + .07 * math.sin(TAU * t * 2) + .05 * math.sin(TAU * t); u = (r - pr) / (R_ - pr); A = (a + math.pi) / TAU
    def fib(seed, na, nr, w): q = np.random.RandomState(seed).rand(nr + 2, na); q = np.concatenate([q, q[:, :2]], 1); i = ((A + .020 * w * np.sin(r * 5 + seed + TAU * t)) % 1) * na; j = np.clip(u, 0, 1) * nr; i0, j0 = i.astype(int), j.astype(int); fa, fb = i - i0, j - j0; fa, fb = fa * fa * (3 - 2 * fa), fb * fb * (3 - 2 * fb); return (q[j0, i0] * (1 - fa) + q[j0, i0 + 1] * fa) * (1 - fb) + (q[j0 + 1, i0] * (1 - fa) + q[j0 + 1, i0 + 1] * fa) * fb
    if DR: slit = .30 + .10 * math.sin(TAU * t); q_ = np.hypot(X / slit, Z / 1.62); pr = 1.; u = np.clip((np.hypot(X * 1.25, Z * .92) - .25) / (R_ - .25), 0, 1.3)
    c_, s_ = .5 + .5 * math.cos(TAU * t), .5 + .5 * math.sin(TAU * t); f1 = 1 - np.abs(2 * fib(1, 46, 3, 1) - 1); f2 = 1 - np.abs(2 * (fib(2, 90, 4, .6) * c_ + fib(3, 90, 4, .6) * (1 - c_)) - 1); f3 = fib(4, 190, 3, .3); f4 = 1 - np.abs(2 * (fib(6, 30, 5, 2) * s_ + fib(7, 30, 5, 2) * (1 - s_)) - 1); f = (f1 ** 3 * .9 + f2 ** 3 * .8 + f4 ** 4 * .9 + f3 * .25); core = np.exp(-np.clip(u, 0, 1) * 2.3); h = np.clip(f * (.26 + .85 * core) + .34 * core ** 1.6, 0, 1.5) * np.clip((1.02 - u) / .24, 0, 1) ** .8
    col_ = np.stack([np.clip(h * 1.9, 0, 1.3), np.clip(h - .62, 0, 1) ** 1.5 * .55, np.clip(h - 1.05, 0, 1) * .2], -1) + np.array([.030, .0, .001]); ir = np.clip((R_ - r) / .06 + .5, 0, 1)[..., None]; pu = np.clip(((q_ - 1) * .3 if DR else r - pr) / .05 + .5, 0, 1)[..., None]; em = col_ * ir * pu
    v = np.zeros((TX, TX), np.float32); rn = random.Random(7)
    def vein(x, z, d, L, w):
        while L > 0 and w > .4:
            nx, nz = x + math.cos(d) * .07, z + math.sin(d) * .07; n = 12
            for k in range(n): px, pz = int((x + (nx - x) * k / n + 3.4) / 6.8 * TX), int((z + (nz - z) * k / n + 3.4) / 6.8 * TX); q = int(math.ceil(w)); v[max(0, pz - q):pz + q + 1, max(0, px - q):px + q + 1] = np.maximum(v[max(0, pz - q):pz + q + 1, max(0, px - q):px + q + 1], min(1, w / 2.6))
            x, z, L = nx, nz, L - .07; d += rn.gauss(0, .34); w *= .985
            if rn.random() < .13: vein(x, z, d + rn.choice((-1, 1)) * rn.uniform(.4, .9), L * .6, w * .7)
    for k in range(0 if not DR else 34): s_g = -1 if k % 5 else 1; vein(s_g * 3.35, rn.uniform(-1.5, 1.3), (0 if s_g < 0 else math.pi) + rn.gauss(0, .35), rn.uniform(.5, 1.25), rn.uniform(1.0, 2.6))
    v[:, :6] = v[:, -6:] = v[:6] = v[-6:] = 0
    if DR: col_ = np.stack([np.clip(h * 1.9, 0, 1.3), np.clip(h * 1.25 - .12, 0, 1) ** 1.25 * .62, np.clip(h - 1.0, 0, 1) * .25], -1) + np.array([.05, .012, .0]); em = col_ * ir * pu
    lim = np.clip((r - R_) / .30, 0, 1)[..., None]; wh = (.25 if DR else 1.) * np.array([.26, .36, .39]) * (.80 + .20 * lim) * np.clip(1.25 - np.abs(X) * .20 - np.maximum(0, X) * .10, .25, 1)[..., None]; wh = wh * (1 - v[..., None] * .85) + np.array([.42, .010, .012]) * v[..., None] * .85; bc = wh * (lim * .9 + .1) * (1 - ir) + np.array([.012, .0, .0]) * ir * pu; return bc, em
def image(name, a):
    im = bpy.data.images.get(name) or bpy.data.images.new(name, TX, TX, float_buffer=True); im.colorspace_settings.name = 'Non-Color'; q = np.ones((TX, TX, 4), np.float32); q[..., :3] = a; im.pixels.foreach_set(q.ravel()); im.update(); return im
def eyeball():
    m = bpy.data.materials.new('eye'); m.use_nodes = True; n, l = m.node_tree.nodes, m.node_tree.links; b = n['Principled BSDF']; b.inputs['Roughness'].default_value = .22; b.inputs['Coat Weight'].default_value = 1.; b.inputs['Coat Roughness'].default_value = .015; b.inputs['Coat IOR'].default_value = 1.7; b.inputs['Subsurface Weight'].default_value = 0; b.inputs['Emission Strength'].default_value = 1.2
    t = n.new('ShaderNodeTexCoord'); s_ = n.new('ShaderNodeSeparateXYZ'); c = n.new('ShaderNodeCombineXYZ'); l.new(t.outputs['Object'], s_.inputs[0]); out = []
    for k, o in ((0, 0), (1, 2)): q = n.new('ShaderNodeMath'); q.operation = 'MULTIPLY_ADD'; q.inputs[1].default_value = RE / 6.8; q.inputs[2].default_value = .5; l.new(s_.outputs[o], q.inputs[0]); l.new(q.outputs[0], c.inputs[k])
    for nm, so in (('white', 'Base Color'), ('fire', 'Emission Color')): i = n.new('ShaderNodeTexImage'); i.image = image(nm, np.zeros((TX, TX, 3))); i.extension = 'EXTEND'; l.new(c.outputs[0], i.inputs[0]); l.new(i.outputs[0], b.inputs[so])
    o = ball((0, YC, 0), RE, m, 0, seg=128); return o
def lashes(shut, m, old=[None]):
    cu = bpy.data.curves.new('l', 'CURVE'); cu.dimensions = '3D'; cu.bevel_depth = 1.; cu.bevel_resolution = 1; r = random.Random(3)
    for top, n in ((1, 120), (0, 74)):
        for i in range(n):
            x = lerp(-4.25, 4.05, (i + r.random() * .8) / n); up, lo = [float(q[0]) for q in lids(np.array([x]), shut)]; z = up if top else lo; y = float(ball_y(np.array([x]), np.array([z]))[0]) - .36; f = x / 4.2; L = (1.75 - .35 * abs(f + .25) + r.gauss(0, .22)) if top else (.85 + r.gauss(0, .16)); k = 1 if top else -1; dn = shut if top else 0; w = .030 if top else .018; sx = f * .55 + r.gauss(0, .12) - (.12 if top else 0)
            P = [(x, y, z), (x + sx * L * .30, y - L * .42, z + k * L * (.05 - .30 * dn)), (x + sx * L * .75, y - L * .66, z + k * L * (.42 - .62 * dn)), (x + sx * L * 1.15, y - L * .70, z + k * L * (.88 - 1.05 * dn))]; q = spline(P, 4); s = cu.splines.new('POLY'); s.points.add(len(q) - 1)
            for j, p in enumerate(q): s.points[j].co = (*p, 1); s.points[j].radius = w * (1 - .88 * j / (len(q) - 1))
    cu.materials.append(m)
    if old[0]: d = old[0].data; bpy.data.objects.remove(old[0]); bpy.data.curves.remove(d)
    o = bpy.data.objects.new('l', cu); bpy.context.scene.collection.objects.link(o); old[0] = o
reset(); s = bpy.context.scene; s.render.resolution_x, s.render.resolution_y = 400, 640; s.cycles.samples = 8; s.cycles.use_denoising = True; s.cycles.max_bounces = 3; s.render.film_transparent = False; s.world.node_tree.nodes['Background'].inputs[1].default_value = .004; s.view_settings.view_transform = 'Standard'
for o in [o for o in bpy.data.objects if o.type == 'LIGHT']: bpy.data.objects.remove(o)
light((-15, -9, 7), 4.5, 1500, (0, 0, 0), (.42, .92, 1.)); light((-11, -12, -8), 3, 330, (-1, 0, -2), (.30, .85, 1.)); light((13, -5, 7), 3, 160, (3, 0, 2), (1., .35, .25)); w_ = light((-5.2, -13, 4.6), 1.9, 420, (0, 0, 0), (.92, .98, 1.)); w_.data.shape = 'DISK'
sk, ey, la = skin(), eyeball(), bpy.data.materials.new('lash'); la.use_nodes = True; la.node_tree.nodes['Principled BSDF'].inputs['Base Color'].default_value = (.004, .003, .004, 1); la.node_tree.nodes['Principled BSDF'].inputs['Roughness'].default_value = .35
A, B = add(sheet(True, 0), sk), add(sheet(False, 0), sk); os.makedirs(OUT + ('/deye' if DR else '/eye'), exist_ok=True); a_ = sys.argv[sys.argv.index('--') + 1]
def key(t, *k):
    for (a, x), (b, y) in zip(k, k[1:]):
        if a <= t <= b: q = (t - a) / (b - a); return lerp(x, y, q * q * (3 - 2 * q))
for f in (range(0, N, int(os.environ.get('STEP', 1))) if a_ == 'all' else [int(x) for x in a_.split(',')]):
    t = f / N; shut = key(t, (0, .04), (.30, .04), (.36, .16), (.60, .16), (.70, .02), (.80, .02), (.845, 1.), (.875, 1.), (.95, .04), (1, .04)); gx = key(t, (0, 0), (.12, 0), (.17, -13), (.36, -13), (.42, 12), (.62, 12), (.68, 0), (1, 0)); gz = key(t, (0, 0), (.12, 0), (.17, 2), (.36, 2), (.42, -2), (.62, -2), (.68, 0), (1, 0)); bc, em = eye_tex(t); image('white', bc); image('fire', em * (1 + .12 * math.sin(TAU * t * 3)))
    ey.rotation_euler = (math.radians(gz), 0, math.radians(gx)); 
    for o, top in ((A, True), (B, False)): d = o.data; o.data = sheet(top, shut); o.data.materials.append(sk); bpy.data.meshes.remove(d)
    if not DR: lashes(shut, la)
    s.render.filepath = f'{OUT}/{"deye" if DR else "eye"}/{f:02d}_c.png'; bpy.ops.render.render(write_still=True); print('DONE eye', f, flush=True)
