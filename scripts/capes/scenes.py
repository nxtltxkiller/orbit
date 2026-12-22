import sys; sys.path.insert(0, __import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from lib import *
S = {}
def scene(frames=32):
    def r(fn): S[fn.__name__] = (fn, frames); return fn
    return r

def longsword(top=5.6, tip=-6.4, w=.52, guard=2.1, steel=None):
    """Blade with two bevels and a fuller, a guard with ball ends, a cross-wrapped grip, a round pommel."""
    st = steel or mat(.82); gz = top - 2.5; vs, fs = [], []; n = 26
    for i in range(n + 1):
        t = i / n; z = lerp(gz - .1, tip, t); k = w * (1 - .16 * t) * (1 if t < .88 else 1 - ((t - .88) / .12) ** 1.35); d = min(1, k * 2.4); vs += [(-k, 0, z), (-k * .26, -.42 * d, z), (0, -.10 if t < .70 else -.50 * d, z), (k * .26, -.42 * d, z), (k, 0, z), (0, .2, z)]
    for i in range(n):
        for k in range(6): a, b = i * 6 + k, i * 6 + (k + 1) % 6; fs.append((a, b, b + 6, a + 6))
    b = add(mesh(vs, fs), st, 0, True, False)
    g = add(tube(spline([(-guard, 0, gz - .16), (-guard * .5, 0, gz + .02), (0, 0, gz + .06), (guard * .5, 0, gz + .02), (guard, 0, gz - .16)]), lambda t: .15 + .10 * (1 - abs(2 * t - 1)), .22), st)
    for sd in (-1, 1): ball((sd * guard, 0, gz - .17), .30, st)
    add(lathe([(.21, gz + .2), (.25, gz + .9), (.21, gz + 1.9)]), mat(.05, .5), 1)
    for sd in (-1, 1): add(tube([(math.cos(a) * .27 * sd, math.sin(a) * .27, gz + .22 + a / TAU * .52) for a in [k / 14 * TAU for k in range(45)]], .055, seg=8), st, 0, False)
    ball((0, 0, gz + 2.2), .42, st); return gz

def snake(turns, r0, r1, z0, z1, thick=.42, group=1, m=None, n=260, start=0., head=1.):
    """Coils up a pole from the tail at z0 to the head at z1, which leaves the coil and looks out."""
    m = m or mat(.03, .34, bump=diamonds(8, 110)); P, W, HH = [], [], []
    for i in range(n):
        t = i / (n - 1); a = start + t * turns * TAU; r = lerp(r0, r1, t); z = lerp(z0, z1, t) + .10 * math.sin(t * 9)
        P.append(V(math.cos(a) * r, math.sin(a) * r, z))
    # the neck lifts off and the head comes round
    a = start + turns * TAU; d = V(-math.sin(a), math.cos(a), 0); o = V(math.cos(a), math.sin(a), 0); e = P[-1]
    neck = spline([P[-6], P[-1], e + d * .8 + o * .35 + V(0, 0, .55), e + d * 1.5 + o * .75 + V(0, 0, .75), e + d * 2.35 + o * .95 + V(0, 0, .52)], 9); P = P[:-6] + neck[:]; m_ = len(P); k0 = m_ - len(neck)
    for i in range(m_):
        t = i / (m_ - 1); w = thick * min(1, (t * 3.4) ** .75) * (1 if i < k0 else 1); h = w
        if i >= k0:
            q = (i - k0) / (m_ - 1 - k0); w = thick * (lerp(1, .78, smooth(0, .42, q)) + .82 * math.exp(-((q - .70) / .16) ** 2) * head) * (1 - smooth(.86, 1.0, q) * .72); h = thick * (lerp(1, .72, smooth(0, .4, q)) + .12 * math.exp(-((q - .7) / .14) ** 2)) * (1 - smooth(.84, 1., q) * .66)
        W.append(max(.02, w)); HH.append(max(.02, h))
    def side(i): return V(0, 0, 1).cross((P[min(m_ - 1, i + 1)] - P[max(0, i - 1)]).normalized())
    body = add(tube(P, W, HH, side, 24), m, group, name='snake'); parts = [body]
    hd = P[-7]; f_ = (P[-1] - P[-9]).normalized(); sd_ = V(0, 0, 1).cross(f_).normalized(); up = f_.cross(sd_)
    for s_ in (-1, 1): parts.append(ball(hd + sd_ * s_ * thick * .98 + up * thick * .34 + f_ * .1, thick * .24, glow(1.), group + 1, False, seg=12))
    root = bpy.data.objects.new('root', None); bpy.context.scene.collection.objects.link(root)
    for p_ in parts: p_.parent = root
    root['tip'] = (P[-1] + f_ * .05)[:]; root['dir'] = f_[:]; return root
def tongue(root, group, L=.75):
    t, d = V(*root['tip']), V(*root['dir']); s_ = V(0, 0, 1).cross(d); o = []
    for k in (-1, 1): o.append(add(tube([t, t + d * L * .6, t + d * L + s_ * k * .16 - V(0, 0, .06)], .05, seg=6), glow(.5), group, False)); o[-1].parent = root
    return o

@scene(40)
def serpent():
    longsword(); r = snake(2.65, .98, .86, -4.6, 1.55, .40, start=1.2); tg = tongue(r, 1)
    def step(f, t):
        r.rotation_euler = (0, 0, -t * TAU)
        for o in tg: o.hide_render = f % 20 not in (4, 5, 6, 9, 10, 11)
    return step

from importlib import import_module
if __name__ == "__main__" and "scenes.py" in " ".join(sys.argv):
    sys.modules['scenes'] = sys.modules['__main__']
    for m_ in ('scenes2', 'scenes3', 'scenes4', 'scenes5'):
        if True: import_module(m_)
    a = sys.argv[sys.argv.index('--') + 1:]; still = None
    if a[0] == '--still': still = int(a[1]); a = a[2:]
    for name in a: fn, n = S[name]; reset(); st = fn(); shoot(name, n, st, still); print('DONE', name)
