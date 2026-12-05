# Helpers for model files: box() for axis-aligned (optionally rotated) boxes, seg() for a limb between two points.
import math

def _rot(v, rx, ry, rz):
    x, y, z = v
    for ax, ang in (('x', rx), ('y', ry), ('z', rz)):
        c, s = math.cos(math.radians(ang)), math.sin(math.radians(ang))
        if ax == 'x': y, z = y * c - z * s, y * s + z * c
        elif ax == 'y': x, z = x * c + z * s, -x * s + z * c
        else: x, y = x * c - y * s, x * s + y * c
    return (x, y, z)

def box(c, size, color, rot=(0, 0, 0), group=0, glow=False):
    """Centre c (x, y, z), size (w, d, h), Euler rotation in degrees (XYZ)."""
    w, d, h = size
    return {'c': c, 'a': _rot((w / 2, 0, 0), *rot), 'b': _rot((0, d / 2, 0), *rot), 'd': _rot((0, 0, h / 2), *rot),
            'color': color, 'group': group, 'glow': glow}

def seg(p, q, t, color, group=0, glow=False, t2=None):
    """A square limb from point p to q, t thick (t2 = depth if different)."""
    v = [q[i] - p[i] for i in range(3)]
    L = math.sqrt(sum(x * x for x in v)) or 1e-6
    ax = [x / L for x in v]
    ref = (0, 0, 1) if abs(ax[2]) < 0.9 else (1, 0, 0)
    u = [ax[1] * ref[2] - ax[2] * ref[1], ax[2] * ref[0] - ax[0] * ref[2], ax[0] * ref[1] - ax[1] * ref[0]]
    ul = math.sqrt(sum(x * x for x in u)); u = [x / ul for x in u]
    w = [ax[1] * u[2] - ax[2] * u[1], ax[2] * u[0] - ax[0] * u[2], ax[0] * u[1] - ax[1] * u[0]]
    c = tuple((p[i] + q[i]) / 2 for i in range(3))
    return {'c': c, 'a': tuple(x * t / 2 for x in u), 'b': tuple(x * (t2 or t) / 2 for x in w), 'd': tuple(x * L / 2 for x in ax),
            'color': color, 'group': group, 'glow': glow}

def head_ref():
    """A head with a diamond helmet, for hat previews only (not exported)."""
    return [box((0, 0, 4), (8, 8, 8), 0xB07A55), box((0, 0, 4.6), (10, 10, 9.2), 0x3FC4C4)]

def octo(c, w, h, color, group=0, glow=False):
    """An octagonal slab (two crossed boxes), w across, h tall: reads round where a box reads square."""
    k = 0.72
    return [box(c, (w, w * k, h), color, group=group, glow=glow), box(c, (w * k, w, h), color, group=group, glow=glow)]

def ball(c, r, color, color2=None, n=5):
    """A sphere from n octagonal slices (color2 tints the lower half)."""
    out = []
    for i in range(n):
        f = -1 + (2 * i + 1) / n
        w = 2 * r * math.sqrt(max(0.0, 1 - f * f)) + 0.35
        out += octo((c[0], c[1], c[2] + f * r), w, 2 * r / n + 0.02, color2 if (color2 and f < -0.2) else color)
    return out

def _n(v):
    l = math.sqrt(sum(x * x for x in v)) or 1e-6
    return tuple(x / l for x in v)

def _x(a, b):
    return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

def leaf(base, dir, face, L, W, t, color, group=0):
    """A pointed leaf (a rhombus slab) starting at base, pointing along dir, its flat side facing roughly 'face'."""
    d = _n(dir); s = _n(_x(d, face)); n = _x(s, d)
    c = tuple(base[i] + d[i] * L / 2 for i in range(3))
    a = tuple(d[i] * L / 4 + s[i] * W / 4 for i in range(3))
    b = tuple(d[i] * L / 4 - s[i] * W / 4 for i in range(3))
    return {'c': c, 'a': a, 'b': b, 'd': tuple(n[i] * t / 2 for i in range(3)), 'color': color, 'group': group, 'glow': False}
