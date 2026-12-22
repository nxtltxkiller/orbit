"""The capes as film stills: the models of scenes*.py in real materials under real light.  blender -b -P cine.py -- <all|f,f> scene..  -> r/<scene>/NN_c.png (with see-through background)"""
import sys; sys.path.insert(0, __import__('os').path.dirname(__import__('os').path.abspath(__file__)))
import lib; from lib import *
import scenes; sys.modules['scenes'] = scenes
import scenes2, scenes3, scenes4, scenes5
from scenes import S
from scenes2 import empty, put, ring, ball
_c = {}
def P(name, base, rough=.4, metal=0., bump=(0, 0, 0), vary=0., bumpfn=None, **k):
    """A real surface. bump = (scale, strength, detail) of fine noise; vary = how much the roughness wanders; k = Principled inputs."""
    if name in _c: return _c[name]
    m = bpy.data.materials.new(name); m.use_nodes = True; n, l = m.node_tree.nodes, m.node_tree.links; b = n['Principled BSDF']; b.inputs['Base Color'].default_value = (*base, 1); b.inputs['Roughness'].default_value = rough; b.inputs['Metallic'].default_value = metal
    for q, v in k.items(): b.inputs[q.replace('_', ' ')].default_value = (*v, 1) if isinstance(v, tuple) and len(v) == 3 and 'Radius' not in q.replace('_', ' ') else v
    t = n.new('ShaderNodeTexCoord'); last = None
    if bumpfn: h = bumpfn(n, l); bp = n.new('ShaderNodeBump'); bp.inputs['Distance'].default_value = .12; bp.inputs['Strength'].default_value = .8; l.new(h, bp.inputs['Height']); last = bp
    if bump[1]:
        w = n.new('ShaderNodeTexNoise'); w.inputs['Scale'].default_value = bump[0]; w.inputs['Detail'].default_value = bump[2]; l.new(t.outputs['Object'], w.inputs['Vector']); bp = n.new('ShaderNodeBump'); bp.inputs['Distance'].default_value = .1; bp.inputs['Strength'].default_value = bump[1]; l.new(w.outputs['Fac'], bp.inputs['Height'])
        if last: l.new(last.outputs[0], bp.inputs['Normal'])
        last = bp
    if last: l.new(last.outputs[0], b.inputs['Normal'])
    if vary: w = n.new('ShaderNodeTexNoise'); w.inputs['Scale'].default_value = 1.6; w.inputs['Detail'].default_value = 6; l.new(t.outputs['Object'], w.inputs['Vector']); r = n.new('ShaderNodeMapRange'); r.inputs[1].default_value = .3; r.inputs[2].default_value = .7; r.inputs[3].default_value = max(.02, rough - vary); r.inputs[4].default_value = rough + vary; l.new(w.outputs['Fac'], r.inputs[0]); l.new(r.outputs[0], b.inputs['Roughness'])
    _c[name] = m; return m
def E_(name, c, s=1.):
    if name in _c: return _c[name]
    m = bpy.data.materials.new(name); m.use_nodes = True; n = m.node_tree.nodes; n.clear(); e = n.new('ShaderNodeEmission'); e.inputs[0].default_value = (*c, 1); e.inputs[1].default_value = s; o = n.new('ShaderNodeOutputMaterial'); m.node_tree.links.new(e.outputs[0], o.inputs[0]); _c[name] = m; return m
STEEL = lambda m=None: P('steel', (.93, .95, .98), .27, 1., (9, .06, 8), .08)
DSTEEL = lambda m=None: P('dsteel', (.16, .17, .20), .28, 1., (7, .15, 8), .12)
GOLD = lambda m=None: P('gold', (1., .56, .13), .17, 1., (6, .10, 6), .09)
BLACK = lambda m=None: P('black', (.006, .006, .008), .16, 0., (5, .05, 4), .05, Coat_Weight=1., Coat_Roughness=.04, Specular_IOR_Level=.7)
ROSE = lambda m=None: P('rose', (.52, .004, .012), .50, 0., (26, .22, 6), 0, Sheen_Weight=.35, Sheen_Tint=(1., .25, .3), Subsurface_Weight=.12, Subsurface_Radius=(.6, .1, .08), Specular_IOR_Level=.35)
LEAF = lambda m=None: P('leaf', (.018, .10, .022), .38, 0., (14, .35, 6), .1, Coat_Weight=.3, Coat_Roughness=.2)
BONE = lambda m=None: P('bone', (.56, .47, .34), .48, 0., (5, .55, 10), .12, Subsurface_Weight=.08, Subsurface_Radius=(.5, .3, .15))
RUBY = lambda m=None: P('ruby', (.8, .0, .02), .04, 0., Transmission_Weight=.6, IOR=1.77, Coat_Weight=1., Emission_Color=(1., .0, .03), Emission_Strength=.35)
DARK = lambda m=None: P('dark', (.004, .004, .005), .6)
def red(s): return lambda m=None: E_(f'red{s}', (1., .001, .001), s)
RIG = {}
def look(name, mats, rim=(1., .05, .06), key=1., rimp=1., fill=.25, world=.02, base=None, **k): RIG[name] = dict(mats=mats, rim=rim, key=key, rimp=rimp, fill=fill, world=world, base=base or name, **k)
def lights(r):
    for o in [o for o in bpy.data.objects if o.type == 'LIGHT']: bpy.data.objects.remove(o)
    bpy.context.scene.world.node_tree.nodes['Background'].inputs[1].default_value = r['world']; k, m, f = r['key'], r['rimp'], r['fill']
    kl = light((-15, -20, 14), 8, 5200 * k, color=r.get('kc', (.86, .93, 1.))); kl.data.shape = 'DISK'                      # key: a softbox up on the left
    a = light((-8.5, -16, -1), 1.4, 1500 * k, color=(.8, .9, 1.)); a.data.shape = 'RECTANGLE'; a.data.size_y = 16      # tall strips: the long highlights on metal
    a = light((9.5, -13, 1), 1.0, 700 * k, color=(.9, .95, 1.)); a.data.shape = 'RECTANGLE'; a.data.size_y = 16
    light((13, 11, 7), 7, 9000 * m, color=r['rim']); light((-13, 12, -3), 7, 5200 * m, color=r['rim'])           # coloured edge light from behind
    if r.get('front'): light((0, -42, 3), 26, 5200 * r['front'], color=(.95, .97, 1.)).data.shape = 'DISK'          # a wide soft wall in front: flat blades mirror it
    light((0, -30, -14), 14, 2600 * f, color=r.get('fc', (.6, .7, 1.))).data.shape = 'DISK'
def go(name, frames):
    r = RIG[name]; fn, n = S[r['base']]; reset(); _c.clear(); [m_._c.clear() for m_ in (sys.modules.get('cine'),) if m_]; s = bpy.context.scene; s.render.resolution_x, s.render.resolution_y = 400, 640; s.render.image_settings.color_depth = '16'; s.cycles.max_bounces = min(6, r.get('bounces', 5)); s.cycles.transparent_max_bounces = 8; s.cycles.caustics_reflective = s.cycles.caustics_refractive = False; s.cycles.sample_clamp_indirect = 4; s.cycles.samples = r.get('spp', 10); s.cycles.use_denoising = True; s.cycles.adaptive_threshold = .03; s.view_settings.view_transform = 'Standard'; s.view_settings.exposure = r.get('ev', 0.)
    lib.LOOK = r['mats']; st = fn(); lights(r)
    if r.get('extra'): st = r['extra'](st) or st
    lib.LOOK = None if r.get('late') else lib.LOOK; os.makedirs(f'{OUT}/{name}', exist_ok=True)
    for f in (range(n) if frames == 'all' else [int(x) for x in frames.split(',')]):
        p_ = f'{OUT}/{name}/{f:02d}_c.png'
        if frames == 'all' and f % int(os.environ.get('STEP', 1)): continue          # tween.py makes the ones between
        if frames == 'all' and os.path.exists(p_) and os.path.getmtime(p_) > float(os.environ.get('SINCE', 9e18)): continue
        st(f, f / n); bpy.context.view_layer.update(); s.render.filepath = p_; bpy.ops.render.render(write_still=True)
    lib.LOOK = None; print('DONE', name, flush=True)

from cinelooks import *
if __name__ == '__main__':
    a = sys.argv[sys.argv.index('--') + 1:]
    for nm in a[1:]:
        try: go(nm, a[0])
        except Exception as x: import traceback; traceback.print_exc(); print('error in', nm, x, flush=True)
