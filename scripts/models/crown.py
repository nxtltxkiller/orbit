# Crown: a royal crown sized to sit over a helmet. Ermine band (white fur, black tail spots), a gold circlet set with
# a ruby front and alternating sapphires/emeralds, pearls on its rim, four crosses pattee and four fleurs-de-lis, a red
# velvet cap, two pearled arches crossing over it, and a gold orb (monde) with a small cross on top.
import math
from parts import box, seg, head_ref
GOLD, GOLD_LO, GOLD_HI = 0xF0BE38, 0xB0821E, 0xFFE07A
ERMINE, SPOT, VELVET, VELVET_HI = 0xF2EFE8, 0x1C1A1E, 0x8E1022, 0xA8182E
RUBY, SAPPHIRE, EMERALD, PEARL = 0xD0182E, 0x2448C8, 0x1EA050, 0xF6F2E8
PARTS = [
    box((0, 0, 9.55), (11.2, 11.2, 1.5), ERMINE),           # ermine band
    box((0, 0, 10.95), (10.8, 10.8, 1.5), GOLD),            # circlet
    box((0, 0, 10.3), (10.9, 10.9, 0.25), GOLD_LO),         # its lower edge
    box((0, 0, 11.75), (10.9, 10.9, 0.25), GOLD_HI),        # its upper rim, lit
    box((0, 0, 12.6), (9.4, 9.4, 1.6), VELVET),             # velvet cap
    box((0, 0, 13.6), (7.6, 7.6, 0.8), VELVET_HI),
    box((0, 0, 14.2), (5.4, 5.4, 0.6), VELVET),
]
# ermine tails: eight 1x2 marks set flush into the band's faces
for (x, y) in [(-3, -5.62), (3, -5.62), (-3, 5.62), (3, 5.62), (-5.62, -3), (-5.62, 3), (5.62, -3), (5.62, 3)]:
    PARTS.append(box((x, y, 9.45), (0.55 if abs(y) > 5 else 0.12, 0.12 if abs(y) > 5 else 0.55, 1.0), SPOT))
# jewels on the circlet: a big ruby front and back, sapphires and emeralds between
gems = [((0, -5.45), RUBY, 1.3), ((0, 5.45), RUBY, 1.3), ((-5.45, 0), SAPPHIRE, 1.0), ((5.45, 0), SAPPHIRE, 1.0),
        ((-2.9, -5.45), EMERALD, 0.8), ((2.9, -5.45), EMERALD, 0.8), ((-2.9, 5.45), EMERALD, 0.8), ((2.9, 5.45), EMERALD, 0.8),
        ((-5.45, -2.9), EMERALD, 0.8), ((-5.45, 2.9), EMERALD, 0.8), ((5.45, -2.9), EMERALD, 0.8), ((5.45, 2.9), EMERALD, 0.8)]
for (x, y), col, s in gems:
    front = abs(y) > 5
    PARTS.append(box((x, y * 1.01, 10.95), (s + 0.4 if front else 0.35, 0.35 if front else s + 0.4, s + 0.4), GOLD_HI))   # setting
    PARTS.append(box((x * 1.03 if not front else x, y * 1.03 if front else y, 10.95), (s if front else 0.3, 0.3 if front else s, s), col, glow=False))
# pearls on the rim
for i in range(24):
    a = i / 24 * 2 * math.pi
    x, y = math.cos(a), math.sin(a)
    m = max(abs(x), abs(y)); x, y = x / m * 5.4, y / m * 5.4
    PARTS.append(box((x, y, 12.0), (0.5, 0.5, 0.5), PEARL))
# four big points, alternating: crosses pattee front and back, fleurs-de-lis on the sides (about 3px tall)
for (x, y, ry) in [(0, -5.3, 0), (0, 5.3, 0)]:
    PARTS += [box((x, y, 13.6), (1.3, 0.8, 3.2), GOLD), box((x, y, 14.2), (3.0, 0.8, 1.1), GOLD), box((x, y, 15.25), (1.0, 0.8, 0.3), GOLD_HI),
              box((x, y * 1.03, 13.9), (0.8, 0.5, 0.8), RUBY)]
for (x, y) in [(-5.3, 0), (5.3, 0)]:
    PARTS += [box((x, y, 13.4), (0.8, 1.2, 2.8), GOLD),                                   # centre petal
              box((x, y - 1.0, 13.1), (0.8, 0.9, 1.6), GOLD), box((x, y + 1.0, 13.1), (0.8, 0.9, 1.6), GOLD),   # curled side petals
              box((x, y, 12.6), (0.9, 2.8, 0.5), GOLD_HI), box((x, y, 14.95), (0.8, 0.6, 0.4), GOLD_HI)]
# two arches crossing over the cap, pearled
for ax in ('x', 'y'):
    pts = []
    for k in range(13):
        t = k / 12 * math.pi
        u, z = 5.1 * math.cos(t), 12.2 + 4.5 * math.sin(t)
        pts.append((u, 0, z) if ax == 'x' else (0, u, z))
    for k in range(12):
        PARTS.append(seg(pts[k], pts[k + 1], 1.05, GOLD))
        if k % 2 == 0 and 0 < k < 12: PARTS.append(box(pts[k], (0.55, 0.55, 0.55), PEARL))
# the orb and its cross
PARTS += [box((0, 0, 17.1), (1.7, 1.7, 1.5), GOLD), box((0, 0, 17.1), (2.0, 1.2, 1.1), GOLD), box((0, 0, 17.1), (1.2, 2.0, 1.1), GOLD),
          box((0, 0, 17.9), (2.0, 0.35, 0.3), GOLD_HI), box((0, 0, 18.7), (0.5, 0.5, 1.6), GOLD), box((0, 0, 19.0), (1.3, 0.5, 0.45), GOLD)]
REF = head_ref()
