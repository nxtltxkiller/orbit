# Cowboy hat: tan felt, a tall tapered crown pinched at the front with a centre dent on top, a wide brim whose sides
# curl up hard, a near-black leather band with a bright gold buckle and turquoise stone, and a dark stitched brim edge.
from parts import box, octo, head_ref
TAN, TAN_HI, TAN_LO, TAN_DK = 0xB8864F, 0xD2A26A, 0x946A3A, 0x6A4828
BAND, BAND_HI, GOLD, GOLD_HI, TURQ = 0x22140C, 0x3A2416, 0xE8B23A, 0xFFE08A, 0x2FC4B2
PARTS = [
    box((0, 0, 9.5), (11.0, 20.0, 0.8), TAN),                          # brim middle (long front to back)
    box((0, -10.4, 9.75), (10.6, 1.2, 0.7), TAN, rot=(-14, 0, 0)),     # front tip lifts
    box((0, 10.4, 9.75), (10.6, 1.2, 0.7), TAN, rot=(14, 0, 0)),       # back tip lifts
    box((0, -11.0, 9.95), (10.2, 0.3, 0.7), TAN_DK, rot=(-14, 0, 0)),  # stitched edges
    box((0, 11.0, 9.95), (10.2, 0.3, 0.7), TAN_DK, rot=(14, 0, 0)),
    box((0, 0, 9.05), (10.4, 19.0, 0.15), TAN_LO),                     # underside shade
]
for s in (-1, 1):                                                       # side brims curling up in three steps
    PARTS += [
        box((s * 6.6, 0, 10.0), (2.6, 18.6, 0.8), TAN, rot=(0, s * -30, 0)),
        box((s * 8.1, 0, 11.4), (2.4, 16.6, 0.8), TAN_HI, rot=(0, s * -58, 0)),
        box((s * 8.9, 0, 13.3), (1.8, 14.0, 0.8), TAN, rot=(0, s * -80, 0)),
        box((s * 9.05, 0, 14.25), (0.9, 13.4, 0.5), TAN_DK),                # rolled edge
    ]
PARTS += [
    box((0, 0, 10.9), (9.4, 9.4, 1.9), BAND),                          # band
    box((0, 0, 11.9), (9.45, 9.45, 0.2), BAND_HI),
    box((0, -4.8, 10.9), (2.6, 0.5, 1.9), GOLD),                       # buckle
    box((0, -5.1, 10.9), (1.6, 0.3, 1.2), GOLD_HI),
    box((0, -5.3, 10.9), (0.8, 0.2, 0.7), TURQ),
]
for i, (z, w, d) in enumerate([(12.9, 9.0, 9.0), (14.2, 8.6, 8.6), (15.4, 8.0, 8.2), (16.3, 7.2, 7.6)]):   # crown, tapering
    PARTS.append(box((0, 0.2 * i, z), (w, d, 1.3 if i < 3 else 0.6), TAN))
for s in (-1, 1):
    PARTS += [box((s * 2.0, 0.6, 16.85), (2.8, 6.4, 0.5), TAN_HI),     # the two ridges either side of the dent
              box((s * 3.4, -3.3, 15.4), (1.6, 1.8, 2.2), TAN_LO, rot=(0, 0, s * 30))]   # front pinches
PARTS.append(box((0, 0.6, 16.7), (1.0, 6.0, 0.3), TAN_LO))             # centre dent
REF = head_ref()
