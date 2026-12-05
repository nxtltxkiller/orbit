# Antlers: a pair of stag antlers on a clear leather strap. Each is one thick main beam curving outward, with a
# dark burr at its base and three evenly spaced tines pointing up and out; dark bone at the root fading to pale tips.
import math
from parts import box, seg, octo, head_ref
DARK, BONE, PALE, TIP, BURR = 0x7A5A3C, 0xB8946A, 0xD6BC94, 0xF0E2C8, 0x4A3220
BAND, BAND_HI, STUD = 0x5A3418, 0x7A4A24, 0xD8A838
PARTS = [
    box((0, 0.4, 9.5), (11.0, 2.2, 0.9), BAND),                        # strap over the head
    box((0, 0.4, 9.98), (10.4, 1.4, 0.15), BAND_HI),
    box((-5.4, 0.4, 7.6), (0.8, 2.2, 4.4), BAND), box((5.4, 0.4, 7.6), (0.8, 2.2, 4.4), BAND),
    box((-5.85, 0.4, 7.0), (0.25, 1.0, 1.0), STUD), box((5.85, 0.4, 7.0), (0.25, 1.0, 1.0), STUD),
]
# beam: a gentle outward curve through these (x, z) points, the colour lightening along it
beam = [(3.0, 10.0), (3.9, 12.4), (5.2, 14.6), (6.8, 16.4), (8.0, 18.4), (8.6, 20.4)]
cols = [DARK, BONE, BONE, PALE, PALE]
for s in (-1, 1):
    PARTS += octo((s * 3.0, 0.5, 10.25), 3.4, 0.9, BURR)               # burr
    for k, ((x0, z0), (x1, z1)) in enumerate(zip(beam, beam[1:])):
        th = 2.6 - 0.25 * k
        PARTS.append(seg((s * x0, 0.5, z0), (s * x1, 0.5, z1), th, cols[k]))
        
    PARTS.append(seg((s * 8.6, 0.5, 20.4), (s * 8.7, 0.5, 21.8), 1.5, TIP))
    for (bx, bz), (dx, dz), L in [((4.3, 13.2), (-0.55, 1.0), 3.8), ((6.0, 15.5), (-0.3, 1.0), 3.8), ((7.6, 17.6), (0.1, 1.0), 3.2)]:
        n = math.hypot(dx, dz); dx, dz = dx / n, dz / n
        mid = (s * (bx + dx * L * 0.6), -0.7, bz + dz * L * 0.6)
        PARTS.append(seg((s * bx, 0.5, bz), mid, 1.7, PALE))           # tines lean a little forward
        PARTS.append(seg(mid, (s * (bx + dx * L), -1.4, bz + dz * L), 1.3, TIP))
REF = head_ref()
