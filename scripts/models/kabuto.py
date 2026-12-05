# Samurai kabuto: a black-lacquer ridged bowl over the helmet, a flared neck guard (shikoro) of three laced plate
# tiers, turned-back side flaps (fukigaeshi), a short peak, and a gold crescent crest (maedate) on a red mount.
from parts import box, seg, octo, head_ref
LAC, LAC_HI, LAC_LO, LAC_TIER = 0x1C1C22, 0x34343F, 0x111115, 0x454552
GOLD, GOLD_HI, GOLD_LO = 0xE8B23A, 0xFFD878, 0xA87A1E
RED, RED_LO, LACE = 0xB0202A, 0x7A1018, 0xC03A2E
LAC_P1, LAC_P2 = 0x3C3C4C, 0x50506A                              # lighter lacquer for the neck guard plates
PARTS = [
    box((0, 0, 9.7), (11.0, 11.0, 1.4), LAC),                 # bowl base band
    box((0, 0, 10.45), (11.15, 11.15, 0.45), GOLD),           # one clear gold rim band
]
PARTS += octo((0, 0, 11.6), 10.6, 1.9, LAC_HI)                # rounded bowl
PARTS += octo((0, 0, 12.95), 8.8, 0.9, LAC)
PARTS += octo((0, 0, 13.6), 6.4, 0.5, LAC_HI)
PARTS += octo((0, 0, 14.0), 2.4, 0.5, GOLD)                   # tehen (top fitting)
PARTS += [
    box((0, -5.9, 9.2), (9.6, 1.6, 0.5), LAC_HI, rot=(-18, 0, 0)),   # short peak, tilted down at the front
    box((0, -6.55, 9.0), (9.8, 0.3, 0.3), GOLD),              # its gilt edge
]
for x in (-2.4, 0, 2.4):                                      # ridges (suji) down the bowl
    PARTS.append(box((x, 0, 11.8), (0.3, 10.75, 2.0), LAC_LO))
# neck guard: three broad plates flaring out and down behind and to the sides, gold only on the last edge
for i, (z, out) in enumerate([(8.3, 1.0), (6.6, 2.3), (4.9, 3.6)]):
    w = 11.4 + out * 2
    col = LAC_P1 if i % 2 == 0 else LAC_P2
    PARTS += [
        box((0, 5.7 + out * 0.6, z), (w, 1.0, 1.9), col, rot=(22, 0, 0)),
        box((-(5.6 + out * 0.6), 1.2, z), (1.0, 9.0, 1.9), col, rot=(0, -22, 0)),
        box(((5.6 + out * 0.6), 1.2, z), (1.0, 9.0, 1.9), col, rot=(0, 22, 0)),
    ]
    if i == 2:
        PARTS += [box((0, 6.35 + out * 0.6, z - 0.85), (w - 0.4, 0.3, 0.35), GOLD, rot=(22, 0, 0)),
                  box((-(5.95 + out * 0.6), 1.2, z - 0.85), (0.3, 8.8, 0.35), GOLD, rot=(0, -22, 0)),
                  box(((5.95 + out * 0.6), 1.2, z - 0.85), (0.3, 8.8, 0.35), GOLD, rot=(0, 22, 0))]
for s in (-1, 1):                                            # fukigaeshi: flaps turned back beside the face
    PARTS += [
        box((s * 6.5, -3.6, 8.6), (1.0, 3.0, 4.0), LAC_HI, rot=(0, 0, s * -20)),           # one solid flap per side
        box((s * 6.95, -3.8, 9.0), (0.3, 2.0, 2.0), GOLD, rot=(0, 0, s * -20)),            # gold mon on the flap
    ]
# maedate: a red mount on the brow and a gold crescent whose horns sweep up and out
PARTS += [
    box((0, -5.95, 10.9), (3.4, 0.8, 2.2), GOLD_LO),          # gold front plate the crest is fixed to
    box((0, -6.4, 10.9), (2.2, 0.4, 1.4), RED),
    box((0, -6.6, 12.2), (2.4, 0.8, 1.2), GOLD),
]
pts = [(0.6 * 1.3, 12.6), (1.6 * 1.3, 13.3), (2.6 * 1.3, 14.4), (3.4 * 1.3, 15.8), (4.0 * 1.3, 17.5), (4.3 * 1.3, 19.2)]
for s in (-1, 1):
    for (x0, z0), (x1, z1) in zip(pts, pts[1:]):
        t = 1.0 - 0.1 * pts.index((x0, z0))
        PARTS.append(seg((s * x0, -6.6, z0), (s * x1, -6.6, z1), t * 2.5, GOLD, t2=1.0))   # thick enough to read at game size
    PARTS.append(seg((s * 1.0, -7.1, 12.9), (s * 3.1, -7.1, 14.4), 0.6, GOLD_HI, t2=0.25))   # lit inner edge
REF = head_ref()
