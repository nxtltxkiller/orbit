# Laurel wreath: two slim gold branches resting on the top edge of the head, open at the brow. Nine leaf pairs per
# side in a tidy herringbone, every pair a V about the stem pointing toward the front, gold leaves with olive-gold
# undersides, tied at the back with a big red bow.
import math
from parts import box, seg, leaf, head_ref
GOLD, GOLD_HI, OLIVE, STEM = 0xF0BC3C, 0xFFDA70, 0xB89A2C, 0x8E6418
RED, RED_HI, RED_LO = 0xB8202C, 0xD8404A, 0x7E1420
R, Z = 5.55, 9.6
PARTS = []
ring = [(R * math.cos(math.radians(a)), R * math.sin(math.radians(a))) for a in range(-70, 251, 8)]
for (x0, y0), (x1, y1) in zip(ring, ring[1:]):                           # the stems
    PARTS.append(seg((x0, y0, Z), (x1, y1, Z), 0.55, STEM, t2=0.55))
stations = [74 - 17 * k for k in range(9)]                                # right branch, back to front
for a0 in stations:
    for a in (a0, 180 - a0):                                              # mirrored on the left
        ra = math.radians(a)
        right = a < 90
        t = (math.sin(ra), -math.cos(ra), 0) if right else (-math.sin(ra), math.cos(ra), 0)   # toward the front
        o = (math.cos(ra), math.sin(ra), 0)
        p = (R * o[0], R * o[1], Z)
        up = tuple(t[i] * 0.86 + (0.5 if i == 2 else 0) + o[i] * 0.12 for i in range(3))
        dn = tuple(t[i] * 0.9 - (0.3 if i == 2 else 0) + o[i] * 0.2 for i in range(3))
        PARTS.append(leaf(p, up, o, 3.0, 1.5, 0.4, GOLD_HI))
        PARTS.append(leaf(p, dn, o, 2.8, 1.4, 0.4, GOLD))
        PARTS.append(leaf(tuple(p[i] - o[i] * 0.25 for i in range(3)), up, o, 2.6, 1.2, 0.3, OLIVE))   # olive underside
PARTS += [                                                                 # big bow at the back
    box((0, R + 0.6, Z), (1.6, 1.0, 1.6), RED),
    box((1.6, R + 0.6, Z + 0.3), (2.4, 0.7, 1.7), RED_HI, rot=(0, 22, 0)), box((-1.6, R + 0.6, Z + 0.3), (2.4, 0.7, 1.7), RED_HI, rot=(0, -22, 0)),
    seg((0.4, R + 0.8, Z - 0.7), (1.6, R + 1.4, Z - 4.4), 1.2, RED, t2=0.3),
    seg((-0.4, R + 0.8, Z - 0.7), (-1.4, R + 1.5, Z - 4.0), 1.2, RED_LO, t2=0.3),
]
REF = head_ref()
