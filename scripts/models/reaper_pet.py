# Grim Reaper toy pet: a small floating reaper figurine. Hooded robe with a tattered hem (group 1, sways), bone skull
# in a dark hood with glowing red eyes, skeletal hands gripping a scythe (group 2, idles) with a crimson grip wrap and a
# curved steel blade with a bright edge. Matches the Reaper capes (crimson accents). Feet level is z 0; it floats.
from parts import box, seg
ROBE, ROBE_SH, RIM, VOID, PANEL = 0x55515F, 0x625D6E, 0x7A7487, 0x0A090D, 0x3A3743
BONE, BONE_SH, SOCKET, EYE = 0xEDE5D0, 0xC9BFA6, 0x08070A, 0xFF3344
SHAFT, WRAP, METAL, BLADE, EDGE = 0x5A3E2A, 0x9E2230, 0x6A6F78, 0xB4BCC6, 0xF6F9FC
PARTS = [
    # robe, tapering up from the hem
    box((0, 0, 3.0), (8.0, 7.6, 2.2), ROBE),                   # flared hem
    box((0, 0, 4.6), (6.4, 6.0, 1.4), ROBE),
    box((0, 0.1, 6.2), (5.6, 5.2, 2.8), ROBE),
    box((0, 0.2, 8.8), (4.6, 4.4, 2.4), ROBE_SH),               # shoulders taper
    box((0, 0.3, 10.4), (5.4, 4.8, 1.0), RIM),                 # cowl over the shoulders
    box((-3.05, 0.4, 6.0), (0.3, 3.6, 5.6), PANEL), box((3.05, 0.4, 6.0), (0.3, 3.6, 5.6), PANEL),   # shadow panels on the sides
    box((0, 3.3, 7.4), (3.4, 1.0, 7.6), ROBE),                 # the back drape falling from the hood, with depth
    box((0, 3.82, 7.4), (0.25, 0.1, 7.2), PANEL),               # one shadow line down its middle
    box((-1.75, 3.35, 7.4), (0.25, 1.05, 7.6), RIM), box((1.75, 3.35, 7.4), (0.25, 1.05, 7.6), RIM),   # its lit edges
    box((0, 3.15, 3.4), (2.4, 0.5, 1.4), PANEL),
    box((0, -2.35, 6.0), (0.6, 0.3, 6.4), ROBE_SH),            # front seam
    box((-1.2, -3.1, 4.6), (0.4, 0.2, 5.0), 0x7E778A), box((1.6, -2.75, 5.4), (0.4, 0.2, 4.2), 0x7E778A),   # lighter fold lines belt to hem
    box((0, 0.1, 7.7), (5.5, 5.0, 0.55), WRAP),                 # crimson cord belt all round the waist
    box((1.2, -2.6, 6.6), (0.6, 0.45, 2.0), WRAP), box((1.2, -2.65, 5.35), (0.9, 0.55, 0.6), WRAP),   # 2px hanging tail and tassel
    # hood: shell around a dark cavity, peak at the back, brim over the face
    box((0, 0.5, 13.2), (4.4, 4.0, 4.0), VOID),
    box((0, 0.4, 15.4), (5.8, 5.2, 0.8), ROBE),
    box((0, 2.6, 13.1), (5.8, 0.8, 4.6), ROBE),
    box((-2.6, 0.2, 13.1), (0.8, 5.0, 4.6), ROBE), box((2.6, 0.2, 13.1), (0.8, 5.0, 4.6), ROBE),
    box((0, 1.4, 16.1), (3.8, 3.0, 0.8), ROBE_SH, rot=(-12, 0, 0)),
    box((0, 2.95, 15.5), (5.0, 0.3, 0.5), 0x7E778A),           # lit rim on the hood back too
    box((0, 3.3, 15.6), (2.2, 1.8, 1.2), ROBE_SH, rot=(-35, 0, 0)), box((0, 4.1, 14.9), (1.0, 1.2, 1.0), ROBE_SH, rot=(-50, 0, 0)),   # hood point
    box((0, -2.55, 15.0), (5.4, 1.4, 0.9), 0x7E778A),           # deeper brim framing the skull, lit rim
    box((-2.6, -2.5, 12.8), (0.9, 1.4, 4.2), RIM), box((2.6, -2.5, 12.8), (0.9, 1.4, 4.2), RIM),
    # skull, set back in the hood
    box((0, -1.4, 13.1), (3.9, 1.4, 3.4), BONE),                # skull a size up: it has to read at pet size
    box((0, -1.6, 11.5), (2.4, 1.0, 0.9), BONE_SH),            # jaw
    box((-0.8, -2.15, 13.25), (1.2, 0.3, 1.4), SOCKET), box((0.8, -2.15, 13.25), (1.2, 0.3, 1.4), SOCKET),   # socket rings
    box((-0.8, -2.25, 13.25), (0.5, 0.2, 0.9), EYE, glow=True), box((0.8, -2.25, 13.25), (0.5, 0.2, 0.9), EYE, glow=True),   # 1x2 eyes
    box((0, -2.15, 12.45), (0.45, 0.25, 0.55), SOCKET),        # nose
    box((-0.5, -2.15, 11.7), (0.3, 0.2, 0.4), SOCKET), box((0.5, -2.15, 11.7), (0.3, 0.2, 0.4), SOCKET),   # teeth gaps
    # arms: sleeves reaching forward, bony hands on the shaft
    seg((2.5, 0.0, 10.0), (3.0, -2.0, 9.0), 1.8, ROBE),
    seg((-2.5, 0.0, 10.0), (2.2, -2.4, 6.8), 1.8, ROBE),           # the far arm crosses to grip lower
    seg((2.9, -1.8, 9.15), (3.1, -2.2, 8.95), 2.5, ROBE_SH),       # wide draped cuffs
    seg((1.9, -2.2, 7.0), (2.3, -2.5, 6.8), 2.5, ROBE_SH),
    box((3.45, -2.6, 8.7), (1.5, 1.5, 1.5), BONE),                 # bone hands wrapped round the snath
    box((3.4, -2.6, 6.5), (1.5, 1.5, 1.5), BONE_SH),
]
# tattered hem: three wide strips per side with 1px gaps, ragged (stepped) ends (group 1 sways)
for side in range(4):
    for k, L in enumerate((2.4, 3.0, 2.0) if side % 2 else (2.8, 2.2, 3.1)):
        along = -2.6 + k * 2.6
        x, y = [(along, -3.4), (along, 3.4), (-3.6, along), (3.6, along)][side]
        sx, sy = (1.6, 0.55) if side < 2 else (0.55, 1.6)
        col = [ROBE, ROBE_SH][(side + k) % 2]
        PARTS.append(box((x, y, 2.2 - L / 2), (sx, sy, L), col, group=1))
        nx, ny = (0.5, 0) if side < 2 else (0, 0.5)   # a short ragged tooth off one side of each strip
        PARTS.append(box((x + nx, y + ny, 2.2 - L - 0.35), (sx * 0.45, sy * 0.45 if side < 2 else sy * 0.45, 0.7), col, group=1))
# scythe (group 2): a tall shaft, crimson grip, collar, and a big swept blade arcing over the head, two-tone steel
PARTS += [
    seg((3.3, -2.6, 0.2), (3.6, -2.6, 21.2), 0.66, SHAFT, group=2),
    seg((3.35, -2.6, 7.4), (3.42, -2.6, 9.6), 0.86, WRAP, group=2),
    seg((3.55, -2.6, 20.4), (3.6, -2.6, 21.6), 1.1, METAL, group=2),
    box((3.0, -2.6, 21.4), (1.4, 1.2, 1.4), METAL, group=2),       # collar binding blade to snath
]
arc = [(3.4, 21.2), (1.8, 21.9), (0.0, 22.0), (-1.8, 21.5), (-3.3, 20.5), (-4.4, 19.0), (-5.0, 17.4)]
for i in range(len(arc) - 1):
    (x0, z0), (x1, z1) = arc[i], arc[i + 1]
    t = 2.4 - i * 0.3
    PARTS.append(seg((x0, -2.6, z0), (x1, -2.6, z1), t, BLADE, group=2, t2=0.55))
    PARTS.append(seg((x0, -2.6, z0 - t * 0.5), (x1, -2.6, z1 - t * 0.5), 0.45, EDGE, group=2, t2=0.6))
VIEWS = [(25, 10), (150, 10), (90, 5), (0, 0)]
