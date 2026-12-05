# Pirate tricorn: a wide black felt brim turned up steeply on three sides into a triangle (one point at the front,
# two at the back), gold braid along every top edge, a low crown dome just showing above, a gold-and-red cockade on
# the front-left face and a red plume sweeping back on the left.
import math
from parts import box, seg, octo, head_ref, _rot
FELT, FELT_HI, FELT_LO = 0x2E2A26, 0x4C463F, 0x1C1916
GOLD, GOLD_HI, RED, RED_HI, BONE = 0xD8A838, 0xF6D272, 0xB82230, 0xE04A50, 0xF2ECDC
H, TILT, Z = 4.4, -8, 9.4
CORNERS = [(0, -9.0), (8.0, 5.2), (-8.0, 5.2)]   # front point, back right, back left
PARTS = [box((0, 0.2, 9.65), (8.4, 8.4, 0.5), FELT_LO)]           # brim floor, inside the triangle
PARTS += octo((0, 0.4, 12.9), 8.6, 6.0, FELT_HI)                    # crown
PARTS += octo((0, 0.4, 16.2), 7.2, 1.0, FELT_HI)                       # dome
PARTS += octo((0, 0.4, 16.9), 4.8, 0.5, FELT_HI)
cx, cy = sum(c[0] for c in CORNERS) / 3, sum(c[1] for c in CORNERS) / 3
def slab(p0, p1, z, h, lean, th, col):
    """A board standing on the edge p0-p1 at height z, h tall, its top leaning outward by 'lean' degrees, th thick."""
    ex, ey = (p1[0] - p0[0]) / 2, (p1[1] - p0[1]) / 2
    mx, my = (p0[0] + p1[0]) / 2, (p0[1] + p1[1]) / 2
    L = math.hypot(ex, ey); nx, ny = ey / L, -ex / L
    if nx * (mx - cx) + ny * (my - cy) < 0: nx, ny = -nx, -ny             # outward normal
    s, c = math.sin(math.radians(lean)), math.cos(math.radians(lean))
    d = (nx * s * h / 2, ny * s * h / 2, c * h / 2)
    return {'c': (mx + d[0], my + d[1], z + d[2]), 'a': (ex, ey, 0), 'b': (nx * c * th / 2, ny * c * th / 2, -s * th / 2),
            'd': d, 'color': col, 'group': 0, 'glow': False}
for i in range(3):
    p0, p1 = CORNERS[i], CORNERS[(i + 1) % 3]
    PARTS.append(slab(p0, p1, Z, H, TILT, 1.4, FELT))                       # the turned-up brim
    PARTS.append(slab(p0, p1, Z + H - 0.4, 0.8, TILT, 1.8, GOLD))           # gold braid on the top edge
for (x, y) in CORNERS:                                              # gold tips on the three points
    k = 1.04
    PARTS.append(box((cx + (x - cx) * k, cy + (y - cy) * k, Z + H * math.cos(math.radians(TILT)) + 0.1), (2.0, 2.0, 1.4), GOLD_HI, rot=(0, 0, 45)))
    PARTS.append(box((x * 1.02, y * 1.02, Z + H / 2 + 0.3), (1.9, 1.9, H + 0.6), FELT_HI, rot=(0, 0, 45)))   # the point rises a little
# cockade on the front-left face: a round gold rosette with a red centre
fx, fy = -4.2, -2.4
yaw = math.degrees(math.atan2(CORNERS[0][1] - CORNERS[2][1], CORNERS[0][0] - CORNERS[2][0]))
n = _rot((0, -1, 0), 0, 0, yaw)
for (d, w, c) in [(0.75, 2.6, GOLD), (0.95, 1.4, RED), (1.05, 0.6, GOLD_HI)]:
    PARTS += [box((fx + n[0] * d, fy + n[1] * d, Z + 2.6), (w, 0.3, w * 0.72), c, rot=(-TILT, 0, yaw)),
              box((fx + n[0] * d, fy + n[1] * d, Z + 2.6), (w * 0.72, 0.3, w), c, rot=(-TILT, 0, yaw))]
PARTS += [                                                          # red plume behind the cockade, curling back
    seg((-4.6, 1.0, 14.0), (-6.4, 2.6, 17.4), 2.8, RED, t2=0.6),
    seg((-6.4, 2.6, 17.4), (-6.8, 5.6, 19.2), 2.5, RED, t2=0.6),
    seg((-6.8, 5.6, 19.2), (-6.4, 8.8, 18.8), 2.0, RED_HI, t2=0.5),
    seg((-6.4, 8.8, 18.8), (-5.8, 10.4, 17.0), 1.4, RED_HI, t2=0.45),
    seg((-4.5, 0.8, 13.8), (-6.8, 5.8, 19.4), 0.3, BONE, t2=0.3),
]
REF = head_ref()
PARTS += [                                                          # skull on the crown front, above the front point
    box((0, -4.45, 14.4), (2.2, 0.4, 1.8), BONE), box((0, -4.45, 13.2), (1.4, 0.4, 0.7), BONE),
    box((-0.5, -4.7, 14.4), (0.55, 0.2, 0.6), FELT_LO), box((0.5, -4.7, 14.4), (0.55, 0.2, 0.6), FELT_LO),
    seg((-1.9, -4.5, 12.4), (1.9, -4.5, 15.0), 0.45, BONE, t2=0.3), seg((1.9, -4.5, 12.4), (-1.9, -4.5, 15.0), 0.45, BONE, t2=0.3),
]
