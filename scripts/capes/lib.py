# Blender side of Orbit's capes: small modelling helpers + two renders per frame: light (…_s.png) and what is what (…_i.png).
# The Python side (ink.py) turns them into flat ink: a few tones, one-pixel lines.  1 unit = 1 cape pixel, the cape is 10 x 16, y goes in.
import bpy, math, os, sys, random, ctypes
ctypes.windll.kernel32.SetPriorityClass(ctypes.windll.kernel32.GetCurrentProcess(), 0x40)   # idle priority: his games and videos come first (rendering on the graphics card made YouTube stutter)
from mathutils import Vector, Matrix, noise
TAU = math.tau
OUT = os.environ.get('CAPE_RENDERS', __import__('os').path.dirname(__import__('os').path.abspath(__file__)) + '/renders')
def V(*a): return Vector(a)
def lerp(a, b, t): return a + (b - a) * t
def smooth(a, b, v): t = max(0, min(1, (v - a) / (b - a))); return t * t * (3 - 2 * t)

def reset(gpu=False, samples=16):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    s = bpy.context.scene; s.render.engine = 'CYCLES'; s.cycles.samples = samples; s.cycles.use_denoising = True; s.render.threads_mode = 'FIXED'; s.render.threads = int(os.environ.get('CORES', 8)); s.cycles.use_adaptive_sampling = True; s.cycles.adaptive_threshold = .05; s.render.use_persistent_data = True
    if gpu:
        p = bpy.context.preferences.addons['cycles'].preferences; p.compute_device_type = 'HIP'; p.get_devices()
        for d in p.devices: d.use = d.type == 'HIP' and '7900' in d.name
        s.cycles.device = 'GPU'
    s.render.resolution_x, s.render.resolution_y = 640, 1024; s.render.film_transparent = True; s.render.dither_intensity = 0; s.view_settings.view_transform = 'Standard'
    s.render.image_settings.file_format = 'PNG'; s.render.image_settings.color_mode = 'RGBA'; s.cycles.max_bounces = 4
    c = bpy.data.cameras.new('c'); o = bpy.data.objects.new('c', c); s.collection.objects.link(o); s.camera = o; o.location = (0, -70, 0); o.rotation_euler = (math.pi / 2, 0, 0); c.sensor_fit = 'VERTICAL'; c.angle = 2 * math.atan(8 / 70)
    w = bpy.data.worlds.new('w'); s.world = w; w.use_nodes = True; w.node_tree.nodes['Background'].inputs[0].default_value = (1, 1, 1, 1); w.node_tree.nodes['Background'].inputs[1].default_value = .12
    light((-14, -26, 18), 9, 9000); return s
def light(at, size, power, to=(0, 0, 0), color=(1, 1, 1)):
    l = bpy.data.lights.new('l', 'AREA'); l.size = size; l.energy = power; l.color = color; o = bpy.data.objects.new('l', l); bpy.context.scene.collection.objects.link(o); o.location = at; o.rotation_euler = (Vector(to) - Vector(at)).to_track_quat('-Z', 'Y').to_euler(); return o
def mat(v=.8, rough=1., metal=0., bump=None, name='m'):
    """Grey v 0..1. bump = fn(nodes, links) -> height socket."""
    m = bpy.data.materials.new(name); m.use_nodes = True; b = m.node_tree.nodes['Principled BSDF']; b.inputs['Base Color'].default_value = (v, v, v, 1); b.inputs['Roughness'].default_value = rough; b.inputs['Metallic'].default_value = metal; b.inputs['Specular IOR Level'].default_value = .5 if rough < .9 else 0
    m['v'] = v
    if bump:
        h = bump(m.node_tree.nodes, m.node_tree.links); n = m.node_tree.nodes.new('ShaderNodeBump'); n.inputs['Distance'].default_value = .12; m.node_tree.links.new(h, n.inputs['Height']); m.node_tree.links.new(n.outputs[0], b.inputs['Normal'])
    return m
def glow(v=1.):
    m = bpy.data.materials.new('g'); m['v'] = v; m['glow'] = 1; m.use_nodes = True; n = m.node_tree.nodes; n.clear(); e = n.new('ShaderNodeEmission'); e.inputs[0].default_value = (v, v, v, 1); o = n.new('ShaderNodeOutputMaterial'); m.node_tree.links.new(e.outputs[0], o.inputs[0]); return m

_n = [0]
LOOK = None
def dress(m, g):
    """cine.py swaps the grey for a real material, per group."""
    r = LOOK.get(g, LOOK.get('*')) if LOOK else None; return (r(m) if callable(r) else r) or m
def add(mesh, m, group=0, line=True, smooth_=True, name='o'):
    """group: which palette it gets; line: whether ink.py draws a line where it meets its neighbours."""
    o = bpy.data.objects.new(name, mesh); bpy.context.scene.collection.objects.link(o); _n[0] += 1
    if m: mesh.materials.clear(); mesh.materials.append(dress(m, group))
    o.color = ((_n[0] % 250 + 1) / 255, group / 255, 1. if line else 0., 1)
    if smooth_ and hasattr(mesh, 'polygons'): mesh.polygons.foreach_set('use_smooth', [True] * len(mesh.polygons))
    return o
def same(a, b): a.color = b.color; return a          # no line between them
def mesh(vs, fs, uv=None):
    me = bpy.data.meshes.new('m'); me.from_pydata([tuple(v) for v in vs], [], fs); me.update()
    if uv: l = me.uv_layers.new(); [setattr(l.data[i], 'uv', uv[me.loops[i].vertex_index]) for i in range(len(me.loops))]
    return me
def tube(p, rw, rh=None, side=None, seg=20, cap=True):
    """Skin along points p; rw/rh = half width/height at each (number, list or fn of 0..1); side(i) = the direction rw lies in."""
    n = len(p); f = lambda r, i: r(i / (n - 1)) if callable(r) else r[i] if isinstance(r, (list, tuple)) else r
    rh = rw if rh is None else rh; vs, fs, uv = [], [], []; N = None
    for i in range(n):
        t = (Vector(p[min(n - 1, i + 1)]) - Vector(p[max(0, i - 1)])).normalized()
        if side: a = Vector(side(i))
        else: a = N if N else (Vector((0, 1, 0)) if abs(t.y) < .9 else Vector((1, 0, 0)))
        a = (a - t * a.dot(t)).normalized(); N = a; b = t.cross(a)
        for k in range(seg): q = TAU * k / seg; vs.append(Vector(p[i]) + a * (math.cos(q) * f(rw, i)) + b * (math.sin(q) * f(rh, i))); uv.append((k / seg, i / (n - 1)))
    for i in range(n - 1):
        for k in range(seg): fs.append((i * seg + k, i * seg + (k + 1) % seg, (i + 1) * seg + (k + 1) % seg, (i + 1) * seg + k))
    if cap: fs += [tuple(reversed(range(seg))), tuple(range((n - 1) * seg, n * seg))]
    return mesh(vs, fs, uv)
def lathe(prof, seg=48): return tube([(0, 0, z) for r, z in prof], [max(.001, r) for r, z in prof], seg=seg)
def slab(outline, depth, bevel=0., z=0.):
    """A flat shape (x, z points) with thickness in y; bevel makes a ridge-like edge."""
    c = bpy.data.curves.new('c', 'CURVE'); c.dimensions = '2D'; c.fill_mode = 'BOTH'; c.extrude = depth; c.bevel_depth = bevel; c.bevel_resolution = 2
    sp = c.splines.new('POLY'); sp.points.add(len(outline) - 1); sp.use_cyclic_u = True
    for i, (x, y) in enumerate(outline): sp.points[i].co = (x, y, 0, 1)
    o = bpy.data.objects.new('t', c); bpy.context.scene.collection.objects.link(o); me = bpy.data.meshes.new_from_object(o.evaluated_get(bpy.context.evaluated_depsgraph_get())); bpy.data.objects.remove(o)
    me.transform(Matrix.Rotation(math.pi / 2, 4, 'X')); return me
def spline(p, n=12, closed=False):
    p = [Vector(q) for q in p]; q = ([p[-1]] + p + [p[0], p[1]]) if closed else [2 * p[0] - p[1]] + p + [2 * p[-1] - p[-2]]; out = []
    for i in range(1, len(q) - 2):
        a, b, c, e = q[i - 1:i + 3]
        for k in range(n): t = k / n; out.append(.5 * (2 * b + (c - a) * t + (2 * a - 5 * b + 4 * c - e) * t * t + (3 * b - a - 3 * c + e) * t ** 3))
    return out if closed else out + [p[-1]]
def ball(at, r, m, group=0, line=True, scale=(1, 1, 1), seg=32):
    bpy.ops.mesh.primitive_uv_sphere_add(segments=seg, ring_count=seg // 2, radius=1); o = bpy.context.object; me = o.data.copy(); bpy.data.objects.remove(o); o = add(me, m, group, line); o.location = at; o.scale = [r * k for k in scale]; return o
def diamonds(u, v):
    """Scales: domes on a diamond grid over the tube's UV."""
    def f(n, l):
        uv = n.new('ShaderNodeTexCoord'); mp = n.new('ShaderNodeMapping'); mp.inputs['Scale'].default_value = (u, v, 1); l.new(uv.outputs['UV'], mp.inputs[0]); r = n.new('ShaderNodeMapping'); r.inputs['Rotation'].default_value = (0, 0, math.pi / 4); r.inputs['Scale'].default_value = (.7071,) * 3; l.new(mp.outputs[0], r.inputs[0])
        t = n.new('ShaderNodeTexVoronoi'); t.inputs['Randomness'].default_value = 0; t.distance = 'CHEBYCHEV'; t.voronoi_dimensions = '2D'; t.inputs['Scale'].default_value = 1; l.new(r.outputs[0], t.inputs[0]); k = n.new('ShaderNodeMath'); k.operation = 'SUBTRACT'; k.inputs[0].default_value = 1; l.new(t.outputs[0], k.inputs[1]); return k.outputs[0]
    return f

def shoot(name, frames, step, still=None):
    """step(f, t) poses frame f (t = 0..1 round the loop)."""
    s = bpy.context.scene; idm = bpy.data.materials.new('id'); idm.use_nodes = True; n = idm.node_tree.nodes; n.clear(); i = n.new('ShaderNodeObjectInfo'); e = n.new('ShaderNodeEmission'); o = n.new('ShaderNodeOutputMaterial'); idm.node_tree.links.new(i.outputs['Color'], e.inputs[0]); idm.node_tree.links.new(e.outputs[0], o.inputs[0])
    os.makedirs(f'{OUT}/{name}', exist_ok=True); vl = s.view_layers[0]
    for f in ([still] if still is not None else range(frames)):
        if step(f, f / frames) == 'skip': continue
        bpy.context.view_layer.update()
        vl.material_override = None; s.cycles.samples = 12; s.cycles.use_denoising = False; s.cycles.pixel_filter_type = 'BLACKMAN_HARRIS'; s.cycles.filter_width = 1.5; s.view_settings.view_transform = 'Standard'; s.render.filepath = f'{OUT}/{name}/{f:02d}_s.png'; print('T', f, flush=True); bpy.ops.render.render(write_still=True)
        vl.material_override = idm; s.cycles.samples = 1; s.cycles.use_denoising = False; s.cycles.pixel_filter_type = 'BOX'; s.cycles.filter_width = .01; s.view_settings.view_transform = 'Raw'; s.render.filepath = f'{OUT}/{name}/{f:02d}_i.png'; bpy.ops.render.render(write_still=True)
    vl.material_override = None
