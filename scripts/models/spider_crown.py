# Spider crown: a big spider perched on your head, legs gripping down the sides. Purple-grey with lighter joint caps,
# a red hourglass on the abdomen, six red eyes and bone fangs facing forward.
from parts import box, seg, head_ref
HEAD = 0x3E3650
BODY, BODY_HI, LEG, LEG2, CAP, TIP, RED, FANG = 0x5E5470, 0x7A6E8E, 0x4A4158, 0x40384D, 0x7E7096, 0x2E2836, 0xFF2E3E, 0x6E1A22
PARTS = [
    box((0, 1.4, 11.4), (7.0, 6.8, 3.2), BODY), box((0, 1.8, 11.4), (6.0, 7.6, 3.2), BODY),   # abdomen: big, raised, back corners rounded
    box((0, 1.8, 13.3), (5.4, 6.6, 0.9), BODY), box((0, 1.8, 13.3), (6.2, 5.8, 0.9), BODY),   # corners trimmed: rounder
    box((0, 1.8, 13.95), (3.6, 5.0, 0.5), BODY_HI), box((0, 1.8, 13.95), (4.2, 4.4, 0.5), BODY_HI),
    box((0, 1.6, 14.35), (2.6, 3.2, 0.4), BODY_HI),            # rounded cap
    box((0, 1.8, 13.82), (6.4, 7.0, 0.22), 0x9A8CB4),         # light rim round the top
    box((0, 5.5, 11.2), (5.8, 1.4, 2.2), BODY, rot=(40, 0, 0)), # back slopes down
    box((0, 0.3, 14.65), (2.6, 0.6, 0.3), 0xFF3A48), box((0, 0.9, 14.65), (1.7, 0.6, 0.3), 0xFF3A48), box((0, 1.5, 14.65), (0.5, 0.6, 0.3), 0xFF3A48), box((0.7, 1.5, 14.62), (0.6, 0.6, 0.3), 0x1E1A24), box((-0.7, 1.5, 14.62), (0.6, 0.6, 0.3), 0x1E1A24), box((0, 2.1, 14.65), (1.7, 0.6, 0.3), 0xFF3A48), box((0, 2.7, 14.65), (2.6, 0.6, 0.3), 0xFF3A48),   # an hourglass: two stepped triangles;   # 3x3 hourglass, bright
    box((0, -3.0, 11.0), (4.2, 3.4, 2.4), HEAD),           # head, a shade darker than the abdomen
    box((0, -3.0, 12.35), (3.2, 2.6, 0.4), HEAD),
    box((-0.6, -4.85, 11.7), (1.0, 0.3, 0.9), 0xFF3A48, glow=True), box((0.6, -4.85, 11.7), (1.0, 0.3, 0.9), 0xFF3A48, glow=True),   # main pair
    box((-1.55, -4.8, 11.0), (0.6, 0.3, 0.6), 0xFF3A48, glow=True), box((1.55, -4.8, 11.0), (0.6, 0.3, 0.6), 0xFF3A48, glow=True),   # side pair
    box((-0.55, -4.8, 10.6), (0.55, 0.3, 0.55), 0xFF3A48, glow=True), box((0.55, -4.8, 10.6), (0.55, 0.3, 0.55), 0xFF3A48, glow=True),   # one bright 2x2 eye block that survives the downscale
    box((0, -1.25, 11.0), (3.6, 0.7, 1.8), 0x9A8CB4),          # lighter seam between head and abdomen, 2px
    box((-0.55, -4.65, 11.05), (0.8, 0.3, 0.8), RED, glow=True), box((0.55, -4.65, 11.05), (0.8, 0.3, 0.8), RED, glow=True),   # 2x2 eyes
    box((-0.55, -4.62, 10.25), (0.6, 0.3, 0.6), RED, glow=True), box((0.55, -4.62, 10.25), (0.6, 0.3, 0.6), RED, glow=True),
    box((-1.45, -4.55, 10.85), (0.45, 0.3, 0.45), RED, glow=True), box((1.45, -4.55, 10.85), (0.45, 0.3, 0.45), RED, glow=True),   # side eyes
    box((-0.6, -4.75, 9.1), (0.5, 0.5, 0.6), FANG), box((0.6, -4.75, 9.1), (0.5, 0.5, 0.6), FANG),   # a dark gap under the eyes
]
for s in (-1, 1):
    for i, y in enumerate((-3.4, 0.0, 3.4)):   # six legs, pairs well apart: they read as separate strokes
        reach = (-2.2, 0.0, 2.2)[i]          # front legs reach forward, back legs back
        lift = 1.0 if i == 1 else 0.0                             # the middle pair rides higher, so it doesn't hide behind the front
        hip = (s * 2.2, y * 0.8, 11.6 + lift)
        mid1 = (s * 4.2, y + reach * 0.4, 13.6 + lift)                   # up at 45 degrees
        knee = (s * 6.4, y + reach * 0.8, 13.6 + lift)                   # across the top: the arch stands above the body
        ankle = (s * 7.2, y + reach * 1.3, 10.6)                  # down
        tip = (s * 5.3, y + reach * 2.0, 8.2)                     # 45 degrees in, onto the helmet edge
        PARTS += [seg(hip, mid1, 1.4, LEG, group=1), box(mid1, (1.4, 1.4, 1.4), LEG, group=1),
                  seg(mid1, knee, 1.25, LEG, group=1), box(knee, (1.5, 1.5, 1.5), 0x9A8CB4, group=1),
                  seg(knee, ankle, 0.95, LEG2, group=1), box(ankle, (1.0, 1.0, 1.0), 0x9A8CB4, group=1),
                  seg(ankle, tip, 0.55, CAP, group=1)]
REF = head_ref()
