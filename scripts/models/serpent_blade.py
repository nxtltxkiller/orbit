# Serpent Blade, the real one: a longsword with a snake coiled round it, modelled from code and rendered in Cycles
# like a studio product shot (key + rims + a soft shadow on the cape cloth). 12 frames: a slow light sweep down the
# steel, the coils breathing and shifting a little, the tongue flicking once.
#   "C:/Program Files/Blender Foundation/Blender 4.5/blender.exe" -b --factory-startup --python scripts/models/serpent_blade.py
# Writes scripts/models/serpent_cape/f<i>.bin: zlib( W*H RGBA beauty, then W*H RGB tint mask (R gem, G grip wrap,
# B snake skin) ), top row first, 32 px per cape unit (320x512). make-cape-pack.js serpentBlade() and the serpent
# cape in make-hd-capes.js composite these. Env: SB_FRAMES=0,4 (only some), SB_SAMPLES=160, SB_PREVIEW=dir (png only).
import bpy, bmesh, math, os, sys, zlib
import numpy as np
from mathutils import Vector

W, H, PPU = 320, 512, 32
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.environ.get('SB_PREVIEW') or os.path.join(HERE, 'serpent_cape')
SAMPLES = int(os.environ.get('SB_SAMPLES', '160'))
FRAMES = [int(x) for x in os.environ['SB_FRAMES'].split(',')] if os.environ.get('SB_FRAMES') else list(range(12))
T2 = math.pi * 2
sm = lambda a, b, x: (lambda t: t * t * (3 - 2 * t))(min(1, max(0, (x - a) / (b - a))))
# cape face: u 0..10 -> x -5..5, v 0..16 -> z 8..-8; the camera looks down +y, so "in front" is -y.
X = lambda u: u - 5
Z = lambda v: 8 - v

# ---------------------------------------------------------------- scene
bpy.ops.wm.read_factory_settings(use_empty=True)
sc = bpy.context.scene
sc.render.engine = 'CYCLES'
sc.cycles.device = 'CPU'
sc.cycles.samples = SAMPLES
sc.cycles.use_denoising = True
sc.cycles.max_bounces = 8
sc.render.resolution_x, sc.render.resolution_y = W, H
sc.render.film_transparent = True
sc.render.image_settings.file_format = 'PNG'
sc.render.image_settings.color_mode = 'RGBA'
sc.view_settings.view_transform = 'AgX'
sc.view_settings.look = 'AgX - Base Contrast'
cam_d = bpy.data.cameras.new('cam'); cam_d.type = 'ORTHO'; cam_d.ortho_scale = 16
cam = bpy.data.objects.new('cam', cam_d); sc.collection.objects.link(cam); sc.camera = cam
cam.location = (0, -40, 0); cam.rotation_euler = (math.pi / 2, 0, 0)

def mat(name, mask=(0, 0, 0)):
    m = bpy.data.materials.new(name); m.use_nodes = True
    m.diffuse_color = (*mask, 1)   # the flat colour the Workbench mask pass sees
    return m, m.node_tree.nodes, m.node_tree.links, m.node_tree.nodes['Principled BSDF']

def link_obj(name, me, m):
    o = bpy.data.objects.new(name, me); sc.collection.objects.link(o)
    if m: o.data.materials.append(m)
    return o

def loft(name, rings, m, smooth=None, cap0=True, cap1=True, uvs=None):
    """rings: list of lists of Vector (same length, closed loops). smooth(j): face between point j and j+1 smooth?"""
    bm = bmesh.new()
    vs = [[bm.verts.new(p) for p in r] for r in rings]
    n = len(rings[0])
    uvl = bm.loops.layers.uv.new('UVMap') if uvs else None
    uvn = bm.loops.layers.uv.new('UVn') if uvs else None
    for i in range(len(rings) - 1):
        for j in range(n):
            k = (j + 1) % n
            f = bm.faces.new((vs[i][j], vs[i][k], vs[i + 1][k], vs[i + 1][j]))
            f.smooth = smooth(j) if smooth else True
            if uvs:
                for lp, (ii, jj, wrap) in zip(f.loops, ((i, j, 0), (i, k, k == 0), (i + 1, k, k == 0), (i + 1, j, 0))):
                    a, b, c, d = uvs(ii, n if wrap else jj)
                    lp[uvl].uv = (a, b); lp[uvn].uv = (c, d)
    for ring, on in ((vs[0], cap0), (vs[-1], cap1)):
        if not on: continue
        c = bm.verts.new(sum((v.co for v in ring), Vector()) / n)
        for j in range(n):
            f = bm.faces.new((ring[j], ring[(j + 1) % n], c)) if ring is vs[-1] else bm.faces.new((ring[(j + 1) % n], ring[j], c))
            f.smooth = True
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    me = bpy.data.meshes.new(name); bm.to_mesh(me); bm.free()
    return link_obj(name, me, m)

# ---------------------------------------------------------------- materials
def steel(name, base, rough, brushed=0.015):
    m, N, L, b = mat(name)
    b.inputs['Base Color'].default_value = (*base, 1); b.inputs['Metallic'].default_value = 1
    b.inputs['Roughness'].default_value = rough
    tc = N.new('ShaderNodeTexCoord'); mp = N.new('ShaderNodeMapping'); mp.inputs['Scale'].default_value = (90, 90, 2.5)
    nz = N.new('ShaderNodeTexNoise'); nz.inputs['Scale'].default_value = 3; nz.inputs['Detail'].default_value = 8
    bump = N.new('ShaderNodeBump'); bump.inputs['Strength'].default_value = brushed; bump.inputs['Distance'].default_value = 0.02
    L.new(tc.outputs['Object'], mp.inputs['Vector']); L.new(mp.outputs['Vector'], nz.inputs['Vector'])
    L.new(nz.outputs['Fac'], bump.inputs['Height']); L.new(bump.outputs['Normal'], b.inputs['Normal'])
    rr = N.new('ShaderNodeMapRange'); rr.inputs['To Min'].default_value = rough * 0.75; rr.inputs['To Max'].default_value = rough * 1.35
    L.new(nz.outputs['Fac'], rr.inputs['Value']); L.new(rr.outputs['Result'], b.inputs['Roughness'])
    return m

M_BLADE = steel('blade', (0.93, 0.94, 0.95), 0.11)
M_FULLER = steel('fuller', (0.3, 0.31, 0.33), 0.3, 0.03)
M_FIT = steel('fittings', (0.70, 0.70, 0.71), 0.22, 0.03)
M_LEATHER, N, L, b = mat('leather', (0, 1, 0))
b.inputs['Base Color'].default_value = (0.11, 0.06, 0.035, 1); b.inputs['Roughness'].default_value = 0.5
b.inputs['Coat Weight'].default_value = 0.15; b.inputs['Coat Roughness'].default_value = 0.35
nz = N.new('ShaderNodeTexNoise'); nz.inputs['Scale'].default_value = 60; nz.inputs['Detail'].default_value = 6
bp = N.new('ShaderNodeBump'); bp.inputs['Strength'].default_value = 0.25
L.new(nz.outputs['Fac'], bp.inputs['Height']); L.new(bp.outputs['Normal'], b.inputs['Normal'])
M_GEM, N, L, b = mat('gem', (1, 0, 0))
b.inputs['Base Color'].default_value = (0.75, 0.06, 0.09, 1); b.inputs['Roughness'].default_value = 0.0
b.inputs['Transmission Weight'].default_value = 0.85; b.inputs['IOR'].default_value = 1.77
b.inputs['Coat Weight'].default_value = 1.0; b.inputs['Coat Roughness'].default_value = 0.0
b.inputs['Subsurface Weight'].default_value = 0.0
M_EYE, N, L, b = mat('eye')
b.inputs['Base Color'].default_value = (0.32, 0.17, 0.02, 1); b.inputs['Roughness'].default_value = 0.2
b.inputs['Coat Weight'].default_value = 1.0; b.inputs['Coat Roughness'].default_value = 0.02
M_PUPIL, N, L, b = mat('pupil')
b.inputs['Base Color'].default_value = (0.005, 0.005, 0.005, 1); b.inputs['Roughness'].default_value = 0.05
M_TONGUE, N, L, b = mat('tongue')
b.inputs['Base Color'].default_value = (0.22, 0.02, 0.035, 1); b.inputs['Roughness'].default_value = 0.3
b.inputs['Subsurface Weight'].default_value = 0.3

# the snake's skin: scales from a Voronoi on the physical UV (U along the body, V round it), wide belly plates,
# darker saddles down the back, a glossy coat and a little subsurface.
M_SKIN, N, L, b = mat('skin', (0, 0, 1))
uv = N.new('ShaderNodeUVMap'); uv.uv_map = 'UVMap'
uvn = N.new('ShaderNodeUVMap'); uvn.uv_map = 'UVn'
sep = N.new('ShaderNodeSeparateXYZ'); L.new(uv.outputs['UV'], sep.inputs['Vector'])
sepn = N.new('ShaderNodeSeparateXYZ'); L.new(uvn.outputs['UV'], sepn.inputs['Vector'])
def math_(op, a, bb=None, c=None):
    n = N.new('ShaderNodeMath'); n.operation = op
    for i, v in enumerate((a, bb, c)):
        if v is None: continue
        if isinstance(v, (int, float)): n.inputs[i].default_value = v
        else: L.new(v, n.inputs[i])
    return n.outputs[0]
# rotate the scale grid 45 degrees so the scales sit as diamonds, like real keeled scales
comb = N.new('ShaderNodeCombineXYZ')
L.new(math_('ADD', sep.outputs['X'], sep.outputs['Y']), comb.inputs['X'])
L.new(math_('SUBTRACT', sep.outputs['X'], sep.outputs['Y']), comb.inputs['Y'])
vor = N.new('ShaderNodeTexVoronoi'); vor.voronoi_dimensions = '2D'; vor.feature = 'DISTANCE_TO_EDGE'
vor.inputs['Scale'].default_value = 9.5; vor.inputs['Randomness'].default_value = 0.25
vorc = N.new('ShaderNodeTexVoronoi'); vorc.voronoi_dimensions = '2D'; vorc.inputs['Scale'].default_value = 9.5
vorc.inputs['Randomness'].default_value = 0.25
L.new(comb.outputs['Vector'], vor.inputs['Vector']); L.new(comb.outputs['Vector'], vorc.inputs['Vector'])
groove = math_('SMOOTH_MIN', math_('MULTIPLY', vor.outputs['Distance'], 9.0), 1.0, 0.3)   # 0 in the seams, 1 on the scale
# belly: V_n 0 = spine, 0.5 = belly; plates are bands across the body
bdist = math_('ABSOLUTE', math_('SUBTRACT', sepn.outputs['Y'], 0.5))
belly = math_('SUBTRACT', 1.0, math_('SMOOTH_MIN', math_('MULTIPLY', math_('MAXIMUM', math_('SUBTRACT', bdist, 0.085), 0.0), 16.0), 1.0, 0.1))
plate = math_('MINIMUM', math_('MULTIPLY', math_('ABSOLUTE', math_('SUBTRACT', math_('FRACT', math_('MULTIPLY', sep.outputs['X'], 6.0)), 0.5)), 9.0), 1.0)
height = N.new('ShaderNodeMix'); height.data_type = 'FLOAT'
L.new(belly, height.inputs['Factor']); L.new(groove, height.inputs[2]); L.new(plate, height.inputs[3])
# saddles: darker blotches down the back, phased along the body
sad = math_('MAXIMUM', math_('SINE', math_('MULTIPLY', sep.outputs['X'], 2.6)), 0.0)
spine = math_('SUBTRACT', 1.0, math_('MINIMUM', math_('MULTIPLY', math_('SUBTRACT', 0.5, bdist), 3.2), 1.0))   # 1 on the spine
sad = math_('MULTIPLY', sad, spine)
cdark = N.new('ShaderNodeMix'); cdark.data_type = 'RGBA'
L.new(sad, cdark.inputs['Factor'])
cdark.inputs[6].default_value = (0.014, 0.015, 0.014, 1); cdark.inputs[7].default_value = (0.004, 0.004, 0.004, 1)
vary = N.new('ShaderNodeMix'); vary.data_type = 'RGBA'; vary.blend_type = 'MULTIPLY'; vary.inputs['Factor'].default_value = 0.35
L.new(cdark.outputs[2], vary.inputs[6]); L.new(vorc.outputs['Color'], vary.inputs[7])
cseam = N.new('ShaderNodeMix'); cseam.data_type = 'RGBA'
L.new(groove, cseam.inputs['Factor']); cseam.inputs[6].default_value = (0.006, 0.006, 0.006, 1); L.new(vary.outputs[2], cseam.inputs[7])
cbel = N.new('ShaderNodeMix'); cbel.data_type = 'RGBA'
L.new(belly, cbel.inputs['Factor']); L.new(cseam.outputs[2], cbel.inputs[6]); cbel.inputs[7].default_value = (0.075, 0.07, 0.06, 1)
cbel2 = N.new('ShaderNodeMix'); cbel2.data_type = 'RGBA'   # plate seams on the belly
L.new(plate, cbel2.inputs['Factor']); cbel2.inputs[6].default_value = (0.03, 0.028, 0.024, 1); L.new(cbel.outputs[2], cbel2.inputs[7])
fin = N.new('ShaderNodeMix'); fin.data_type = 'RGBA'
L.new(belly, fin.inputs['Factor']); L.new(cbel.outputs[2], fin.inputs[6]); L.new(cbel2.outputs[2], fin.inputs[7])
mouth = math_('MULTIPLY', math_('LESS_THAN', sepn.outputs['X'], 0.78),
              math_('LESS_THAN', math_('MINIMUM', math_('ABSOLUTE', math_('SUBTRACT', sepn.outputs['Y'], 0.315)), math_('ABSOLUTE', math_('SUBTRACT', sepn.outputs['Y'], 0.685))), 0.012))
mth = N.new('ShaderNodeMix'); mth.data_type = 'RGBA'
L.new(mouth, mth.inputs['Factor']); L.new(fin.outputs[2], mth.inputs[6]); mth.inputs[7].default_value = (0.0, 0.0, 0.0, 1)
L.new(mth.outputs[2], b.inputs['Base Color'])
bp = N.new('ShaderNodeBump'); bp.inputs['Strength'].default_value = 0.8; bp.inputs['Distance'].default_value = 0.04
L.new(height.outputs[0], bp.inputs['Height']); L.new(bp.outputs['Normal'], b.inputs['Normal'])
b.inputs['Roughness'].default_value = 0.62; b.inputs['Specular IOR Level'].default_value = 0.18
b.inputs['Coat Weight'].default_value = 0.6; b.inputs['Coat Roughness'].default_value = 0.06
L.new(bp.outputs['Normal'], b.inputs['Coat Normal'])
b.inputs['Subsurface Weight'].default_value = 0.08; b.inputs['Subsurface Radius'].default_value = (0.05, 0.03, 0.02)
b.inputs['Subsurface Scale'].default_value = 0.05

# ---------------------------------------------------------------- the sword (static)
TIP, TOP = Z(14.8), Z(3.15)   # blade from just under the guard to the point
def blade_w(z):
    d = z - TIP
    return 0.40 * (d / 2.6) ** 0.72 if d < 2.6 else 0.40 + 0.12 * (d - 2.6) / (TOP - TIP - 2.6)
def blade_ring(z):
    w = max(0.004, blade_w(z)); t = 0.07 + 0.06 * (z - TIP) / (TOP - TIP)
    g = sm(Z(11.2), Z(10.2), z)                       # the fuller runs two thirds of the way down
    xs = [1, 0.72, 0.30, 0.20, 0.10, 0, -0.10, -0.20, -0.30, -0.72]
    dep = [0, 0.5, 1, 1 - 0.38 * g, 1 - 0.58 * g, 1 - 0.64 * g, 1 - 0.58 * g, 1 - 0.38 * g, 1, 0.5]
    front = [Vector((x * w, -d * t, z)) for x, d in zip(xs, dep)]
    back = [Vector((-x * w, d * t, z)) for x, d in zip(xs, dep)]
    return front + back
FULLER = {2, 3, 4, 5, 6, 7, 12, 13, 14, 15, 16, 17}
zs = [TOP - (TOP - TIP) * (i / 240) ** 1.0 for i in range(241)]
bl = loft('blade', [blade_ring(z) for z in zs], M_BLADE, smooth=lambda j: j in FULLER, cap0=True, cap1=True)
bl.data.materials.append(M_FULLER)   # the fuller is ground, not polished: darker and softer, so it reads as a channel
for i, z in enumerate(zs[:-1]):
    if z > Z(10.9):
        for j in (3, 4, 5, 6, 13, 14, 15, 16): bl.data.polygons[i * 20 + j].material_index = 1

# crossguard: an octagonal bar, thickest at the centre, the quillons dropping a little toward the point, ball ends
GZ = Z(3.05)
def guard_ring(x):
    a = abs(x) / 2.15
    z = GZ - 0.16 * a ** 2.2; hh = 0.2 - 0.06 * a; hd = 0.15 - 0.04 * a
    return [Vector((x, hd * math.sin(k * T2 / 8 + math.pi / 8) * 1.08, z + hh * math.cos(k * T2 / 8 + math.pi / 8) * 1.08)) for k in range(8)]
loft('guard', [guard_ring(-2.15 + 4.3 * i / 120) for i in range(121)], M_FIT, smooth=lambda j: False)
for s in (-1, 1):
    bpy.ops.mesh.primitive_uv_sphere_add(radius=0.17, location=(s * 2.2, 0, GZ - 0.17), segments=24, ring_count=12)
    o = bpy.context.object; o.scale = (1.0, 0.9, 1.15); o.data.materials.append(M_FIT); bpy.ops.object.shade_smooth()
bpy.ops.mesh.primitive_cube_add(size=1, location=(0, 0, GZ))   # the centre block
o = bpy.context.object; o.scale = (0.7, 0.3, 0.46); o.data.materials.append(M_FIT)
bv = o.modifiers.new('bv', 'BEVEL'); bv.width = 0.05; bv.segments = 3
# grip: a slightly barrelled core with a spiral leather wrap, steel ferrules at both ends
G0, G1 = Z(2.9), Z(1.12)
def grip_ring(z):
    k = (z - G0) / (G1 - G0); r0 = 0.17 + 0.03 * math.sin(math.pi * k)
    pts = []
    for j in range(40):
        a = j / 40 * T2
        band = (a / T2 + k * 6.5) % 1.0
        r = r0 + 0.022 * math.sin(math.pi * min(1, band / 0.92)) ** 0.5   # the strips, with a seam between them
        pts.append(Vector((r * math.cos(a), r * math.sin(a), z)))
    return pts
loft('grip', [grip_ring(G0 + (G1 - G0) * i / 200) for i in range(201)], M_LEATHER)
for z in (G0 + 0.04, G1 - 0.04):
    bpy.ops.mesh.primitive_cylinder_add(radius=0.215, depth=0.11, location=(0, 0, z), vertices=48)
    o = bpy.context.object; o.data.materials.append(M_FIT); bpy.ops.object.shade_smooth()
    bv = o.modifiers.new('bv', 'BEVEL'); bv.width = 0.025; bv.segments = 2
# pommel: a wheel with bevelled faces and a cut gem in a bezel, a peen block on top
PZ = Z(0.82)
bpy.ops.mesh.primitive_cylinder_add(radius=0.48, depth=0.34, location=(0, 0, PZ), rotation=(math.pi / 2, 0, 0), vertices=64)
o = bpy.context.object; o.data.materials.append(M_FIT); bpy.ops.object.shade_smooth()
bv = o.modifiers.new('bv', 'BEVEL'); bv.width = 0.09; bv.segments = 4; bv.limit_method = 'ANGLE'
bpy.ops.mesh.primitive_torus_add(major_radius=0.27, minor_radius=0.04, location=(0, -0.18, PZ), rotation=(math.pi / 2, 0, 0), major_segments=48, minor_segments=12)
o = bpy.context.object; o.data.materials.append(M_FIT); bpy.ops.object.shade_smooth()
bpy.ops.mesh.primitive_uv_sphere_add(radius=0.25, location=(0, -0.15, PZ), segments=10, ring_count=6)
o = bpy.context.object; o.scale = (1, 0.55, 1); o.rotation_euler = (math.pi / 2, 0, math.pi / 10); o.data.materials.append(M_GEM)
bpy.ops.mesh.primitive_cylinder_add(radius=0.09, depth=0.12, location=(0, 0, PZ + 0.5), vertices=6)
o = bpy.context.object; o.data.materials.append(M_FIT)
bv = o.modifiers.new('bv', 'BEVEL'); bv.width = 0.02; bv.segments = 2

# ---------------------------------------------------------------- the snake (rebuilt every frame)
def catmull(pts, n_per):
    out = []
    P = [pts[0]] + pts + [pts[-1]]
    for i in range(1, len(P) - 2):
        p0, p1, p2, p3 = P[i - 1], P[i], P[i + 1], P[i + 2]
        for k in range(n_per):
            t = k / n_per
            out.append(0.5 * ((2 * p1) + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t + (-p0 + 3 * p1 - 3 * p2 + p3) * t * t * t))
    out.append(pts[-1])
    return out

def resample(pts, step):
    acc = [0.0]
    for a, b in zip(pts, pts[1:]): acc.append(acc[-1] + (b - a).length)
    out, j = [], 0
    for k in range(int(acc[-1] / step) + 1):
        s = k * step
        while j < len(acc) - 2 and acc[j + 1] < s: j += 1
        t = (s - acc[j]) / max(1e-9, acc[j + 1] - acc[j])
        out.append(pts[j].lerp(pts[j + 1], min(1, t)))
    return out

def build_snake(f):
    breath = math.sin(f * T2)
    VT, VB = 5.25, 14.0                     # coils from just under the head down to the tail
    pts = []
    v = VB
    while v > VT:
        k = (v - VT) / (VB - VT)
        ph = -(v - VT) * 1.35 + 0.3 * math.sin(f * T2) * sm(0, 0.35, k)        # the coils shift a touch, the neck holds
        A = (1.18 - 0.42 * k) * (1 + 0.012 * breath); B = 0.42 - 0.12 * k
        pts.append(Vector((A * math.sin(ph), -B * math.cos(ph), Z(v))))
        v -= 0.25
    hb = 0.02 * math.sin(f * T2 + 1.0)       # the head rises and settles with the breath
    pts += [Vector((0.0, -0.42, Z(VT))), Vector((0.3, -0.5, Z(4.75))), Vector((0.62, -0.52, Z(4.32) + hb * 0.5)),
            Vector((1.0, -0.5, Z(4.08) + hb)), Vector((1.45, -0.46, Z(3.98) + hb)), Vector((2.0, -0.42, Z(3.98) + hb))]
    c = resample(catmull(pts, 12), 0.03)
    n = len(c); Ltot = (n - 1) * 0.03
    rings, info = [], []
    up_prev = None
    for i, p in enumerate(c):
        tng = (c[min(n - 1, i + 1)] - c[max(0, i - 1)]).normalized()
        s_t = i * 0.03; s_h = Ltot - s_t       # distance from the tail tip / from the snout tip
        outward = Vector((p.x / 1.0, p.y / 0.18, 0)); outward = outward.normalized() if outward.length > 1e-6 else Vector((0, -1, 0))
        wgt = sm(2.6, 1.3, s_h)
        up = outward.lerp(Vector((0, 0, 1)), wgt)
        up = (up - tng * up.dot(tng)).normalized()
        if up_prev is not None and up.dot(up_prev) < 0: up = -up
        up_prev = up
        side = tng.cross(up).normalized()
        body = (0.36 * (1 + 0.025 * breath)) * min(1, (s_t / 4.2)) ** 0.62 + 0.012
        neck = body * (1 - 0.25 * sm(2.6, 1.3, s_h))
        if s_h < 1.3:                        # the head: broad at the jaws, flatter on top, a rounded snout
            prof = lambda a, b, c: a + (b - a) * math.sin(math.pi / 2 * min(1, s_h / 0.85)) ** 0.8 if s_h < 0.85 else b + (c - b) * sm(0.85, 1.3, s_h)
            ws = prof(0.17, 0.38, neck); wd = prof(0.1, 0.22, neck)
            if s_h < 0.18: q = math.sqrt(max(0, 1 - ((0.18 - s_h) / 0.18) ** 2)); ws *= q; wd *= q
        else:
            ws = wd = neck
        ring = []
        for j in range(32):
            th = j / 32 * T2                 # 0 = spine, pi = belly
            cb = math.cos(th)
            ring.append(p + side * (ws * math.sin(th)) + up * (wd * cb * (0.82 if cb < 0 else 1.0)))
        rings.append(ring); info.append((s_t, ws, wd, p, side, up, tng, s_h))
    def uvs(i, j):
        s_t, ws, wd = info[i][:3]
        circ = math.pi * (ws + wd)
        return (s_t, j / 32 * circ, info[i][7], j / 32)
    o = loft('snake', rings, M_SKIN, uvs=uvs)
    # eyes on both sides, set into the head a little behind the snout; amber with a slit pupil
    for sgn in (1, -1):
        i = max(range(n), key=lambda q: -abs(info[q][7] - 0.5))
        s_t, ws, wd, p, side, up, tng, s_h = info[i]
        ec = p + side * (ws * 0.8 * sgn) + up * (wd * 0.38)
        bpy.ops.mesh.primitive_uv_sphere_add(radius=0.08, location=ec, segments=20, ring_count=12)
        e = bpy.context.object; e.data.materials.append(M_EYE); bpy.ops.object.shade_smooth(); e.name = 'snake_eye'
        bpy.ops.mesh.primitive_uv_sphere_add(radius=0.082, location=ec + side * 0.014 * sgn, segments=16, ring_count=8)
        pu = bpy.context.object; pu.scale = (0.28, 0.28, 0.28); pu.data.materials.append(M_PUPIL); pu.name = 'snake_eye'
        pu.scale = (0.25 if abs(tng.x) > 0.5 else 0.9, 0.9 if abs(tng.x) > 0.5 else 0.25, 0.95)   # a vertical slit
    # the tongue: out for a moment (frames 3..5), forked
    ext = [0, 0, 0, 0.55, 1, 0.7, 0.15, 0, 0, 0, 0, 0][int(round(f * 12)) % 12]
    if ext > 0:
        p, tng, up = info[-1][3], info[-1][6], info[-1][5]
        d = (tng - up * 0.18).normalized()
        mouth = p - up * 0.05 - tng * 0.04
        def rod(a, b, r):
            mid = (a + b) / 2; ln = (b - a).length
            bpy.ops.mesh.primitive_cylinder_add(radius=r, depth=ln, location=mid, vertices=10)
            t = bpy.context.object; t.rotation_mode = 'QUATERNION'; t.rotation_quaternion = (b - a).to_track_quat('Z', 'Y')
            t.data.materials.append(M_TONGUE); bpy.ops.object.shade_smooth(); t.name = 'snake_tongue'
        a = mouth; bpt = a + d * 0.34 * ext
        rod(a, bpt, 0.022)
        for s in (1, -1):
            dd = (d + up * 0.42 * s).normalized()
            rod(bpt, bpt + dd * 0.15 * ext, 0.016)

def clear_snake():
    for o in list(sc.objects):
        if o.name.startswith('snake'): bpy.data.objects.remove(o, do_unlink=True)

# ---------------------------------------------------------------- lights, world, the cloth that takes the shadow
def area(name, loc, target, size, energy, shape='RECTANGLE', sy=None, diffuse=True):
    d = bpy.data.lights.new(name, 'AREA'); d.shape = shape; d.size = size; d.size_y = sy or size; d.energy = energy
    o = bpy.data.objects.new(name, d); sc.collection.objects.link(o); o.location = loc
    o.rotation_euler = (Vector(target) - Vector(loc)).to_track_quat('-Z', 'Y').to_euler()
    if not diffuse: o.visible_diffuse = False
    return o
area('key', (-9, -14, 11), (0, 0, 0), 7, 5200)
area('fill', (8, -16, -2), (0, 0, 0), 10, 900)
area('rimL', (-7, 9, 3), (0, 0, 0), 1.5, 5200, sy=16).data.color = (0.85, 0.9, 1.0)
area('rimR', (7, 9, -1), (0, 0, 0), 1.5, 4400, sy=16).data.color = (0.85, 0.9, 1.0)
area('bevel', (-16, -12, 0), (0, 0, 0), 2, 1800, sy=30, diffuse=False)   # only the left bevels catch it: a hard light/dark split down the edges
sweep = area('sweep', (0, -12, 0), (0, 0, 0), 30, 0, sy=0.7, diffuse=False)   # only the steel sees it
sweep.rotation_euler.y = math.radians(-18)
wd = bpy.data.worlds.new('w'); sc.world = wd; wd.use_nodes = True
WN, WL = wd.node_tree.nodes, wd.node_tree.links
tc = WN.new('ShaderNodeTexCoord'); se = WN.new('ShaderNodeSeparateXYZ'); WL.new(tc.outputs['Generated'], se.inputs['Vector'])
ramp = WN.new('ShaderNodeValToRGB'); mr = WN.new('ShaderNodeMapRange'); mr.inputs['From Min'].default_value = -1
WL.new(se.outputs['Z'], mr.inputs['Value']); WL.new(mr.outputs['Result'], ramp.inputs['Fac'])
ramp.color_ramp.elements[0].color = (0.015, 0.015, 0.017, 1); ramp.color_ramp.elements[1].color = (0.42, 0.42, 0.43, 1)
WL.new(ramp.outputs['Color'], WN['Background'].inputs['Color']); WN['Background'].inputs['Strength'].default_value = 0.6
# a graded softbox in front of the sword that only the steel's reflections see: bright high, a dark band low,
# so the polished flats carry a real studio gradient instead of a flat grey
bpy.ops.mesh.primitive_plane_add(size=1, location=(0, -6, 0), rotation=(math.pi / 2, 0, 0))
sb = bpy.context.object; sb.name = 'softbox'; sb.scale = (14, 30, 1)
for k in ('visible_camera', 'visible_diffuse', 'visible_shadow', 'visible_transmission', 'visible_volume_scatter'): setattr(sb, k, False)
m, N, L, b = mat('softbox'); N.remove(b)
tc = N.new('ShaderNodeTexCoord'); se = N.new('ShaderNodeSeparateXYZ'); L.new(tc.outputs['Object'], se.inputs['Vector'])
rp = N.new('ShaderNodeValToRGB'); mr = N.new('ShaderNodeMapRange'); mr.inputs['From Min'].default_value = -0.5; mr.inputs['From Max'].default_value = 0.5
L.new(se.outputs['Y'], mr.inputs['Value']); L.new(mr.outputs['Result'], rp.inputs['Fac'])
els = rp.color_ramp.elements
els[0].position = 0.0; els[0].color = (0.05, 0.05, 0.05, 1); els[1].position = 1.0; els[1].color = (1.0, 1.0, 1.0, 1)
for pos, val in ((0.3, 0.02), (0.42, 0.35), (0.5, 0.06), (0.62, 0.7), (0.8, 0.9)):
    e = els.new(pos); e.color = (val, val, val, 1)
em = N.new('ShaderNodeEmission'); em.inputs['Strength'].default_value = 1.6
L.new(rp.outputs['Color'], em.inputs['Color']); L.new(em.outputs['Emission'], N['Material Output'].inputs['Surface'])
sb.data.materials.append(m)
bpy.ops.mesh.primitive_plane_add(size=40, location=(0, 0.95, 0), rotation=(math.pi / 2, 0, 0))
cloth = bpy.context.object; cloth.name = 'cloth'; cloth.is_shadow_catcher = True

# ---------------------------------------------------------------- render
os.makedirs(OUT, exist_ok=True)
tmp = os.path.join(OUT, '_tmp.png')
def grab(path):
    img = bpy.data.images.load(path)
    px = (np.array(img.pixels[:]).reshape(H, W, 4)[::-1] * 255 + 0.5).clip(0, 255).astype(np.uint8)
    bpy.data.images.remove(img); return px
for fi in FRAMES:
    f = fi / 12
    clear_snake(); build_snake(f)
    zc = 6.5 - 14.5 * (fi / 8)                # the sweep runs down the blade over 8 frames, then rests off it
    sweep.location = (0, -12, zc); sweep.data.energy = 900 if fi < 9 else 0
    sc.render.engine = 'CYCLES'; sc.view_settings.view_transform = 'AgX'; sc.view_settings.look = 'AgX - Base Contrast'
    cloth.hide_render = False; sb.hide_render = False
    sc.render.filepath = os.path.join(OUT, f'f{fi}.png') if os.environ.get('SB_PREVIEW') else tmp
    bpy.ops.render.render(write_still=True)
    beauty = grab(sc.render.filepath)
    # the tint mask: same frame in Workbench, flat material colours, no cloth
    sc.render.engine = 'BLENDER_WORKBENCH'; sc.view_settings.view_transform = 'Standard'; sc.view_settings.look = 'None'
    sc.display.shading.light = 'FLAT'; sc.display.shading.color_type = 'MATERIAL'; sc.display.render_aa = '16'
    cloth.hide_render = True; sb.hide_render = True
    sc.render.filepath = tmp
    bpy.ops.render.render(write_still=True)
    mask = grab(tmp)[:, :, :3]
    with open(os.path.join(OUT, f'f{fi}.bin'), 'wb') as fh:
        fh.write(zlib.compress(beauty.tobytes() + mask.tobytes(), 9))
    print('[serpent_blade] frame', fi)
if os.path.exists(tmp): os.remove(tmp)
