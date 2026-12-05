# Knit beanie: a ribbed fold-up cuff, a burgundy knit dome with one cream stripe, a small maroon woven label on the
# cuff, and a round cream pompom on top.
import math
from parts import box, octo, ball, head_ref
BODY, BODY_HI, BODY_LO, RIB = 0x8A1E34, 0xA02840, 0x6A1628, 0x641426
CREAM, CREAM_LO, LABEL, LABEL_TX = 0xF4E2C0, 0xCDB088, 0x4A0E1C, 0xE8D8C8
POM, POM_LO = 0xF6E6C8, 0xD6BC94
PARTS = [
    box((0, 0, 9.6), (11.2, 11.2, 2.2), BODY),               # cuff
    box((0, 0, 8.55), (11.3, 11.3, 0.2), BODY_LO),           # cuff bottom edge
    box((0, 0, 10.85), (10.7, 10.7, 0.3), BODY_LO),          # fold shadow above the cuff
    box((3.2, -5.72, 9.6), (2.4, 0.3, 1.3), LABEL),          # woven label on the cuff
    box((3.2, -5.9, 9.6), (1.5, 0.1, 0.35), LABEL_TX),
]
for i in range(-4, 5):                                       # cuff ribs
    x = i * 1.2
    if i % 2: continue
    PARTS += [box((x, -5.64, 9.6), (1.2, 0.1, 2.1), RIB), box((x, 5.64, 9.6), (1.2, 0.1, 2.1), RIB),
              box((-5.64, x, 9.6), (0.1, 1.2, 2.1), RIB), box((5.64, x, 9.6), (0.1, 1.2, 2.1), RIB)]
# knit dome: a quarter-ellipse profile, square at the bottom (it wraps a square head), rounder toward the top
Z0, ZH, W0 = 11.0, 4.2, 10.5
n = 10
for i in range(n):
    f = (i + 0.5) / n
    w = W0 * math.sqrt(1 - f ** 2.2) + 0.6
    z = Z0 + f * ZH
    col = CREAM if i in (1, 2, 3) else BODY
    if f < 0.45: PARTS.append(box((0, 0, z), (w, w, ZH / n + 0.02), col))
    else: PARTS += octo((0, 0, z), w * 1.05, ZH / n + 0.02, col)
PARTS += ball((0, 0, 16.3), 1.9, POM, POM_LO, n=6)       # pompom
PARTS += [box((0.8, -1.6, 16.8), (0.5, 0.3, 0.5), POM_LO), box((-1.4, -1.0, 16.0), (0.3, 0.5, 0.5), POM_LO),
          box((1.2, 1.2, 17.2), (0.5, 0.5, 0.3), POM_LO)]  # tufts so it reads fluffy, not plastic
REF = head_ref()
