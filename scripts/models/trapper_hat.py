# Trapper hat: a fur ushanka over a helmet. Rounded fur crown, tall cream front flap turned up with a bone fang on a
# leather strap, brown ear flaps that taper with cream edges and tie cords, a back flap.
from parts import box, seg, head_ref
FUR, FUR_LO, FUR_HI, FUR_TOP = 0x7E5434, 0x5A3A22, 0x936541, 0xA27349
CREAM, CREAM_HI, BONE, LEATHER, CORD = 0xF5E2BC, 0xFFF0D2, 0xF4EEDC, 0x4A2E1C, 0x3A2618
PARTS = [
    box((0, 0, 9.6), (11.2, 11.2, 1.3), 0x4A2E1A),          # a clearly darker fur band at the base, standing out 0.2
    box((0, -0.15, 11.1), (10.2, 10.5, 1.6), FUR),            # crown front flush with the flap
    box((0, -0.4, 12.2), (8.8, 8.0, 0.8), FUR),          # stepped top, set forward: bevels the rear edge
    box((0, -0.6, 12.75), (6.6, 5.8, 0.5), 0xB8875A),        # light top: reads as fur catching the light
    box((0, 4.9, 11.75), (10.2, 0.6, 0.5), FUR_LO),           # rear bevel step
    # front flap, turned up: tall cream with a lighter fur lip, fang clasp on a strap
    box((0, -5.45, 9.95), (10.8, 1.2, 3.9), CREAM),            # full head width, taller           # flap top 1px under the crown top, wrapping its front
    box((0, -5.3, 11.95), (10.8, 1.2, 0.4), CREAM_HI),
    box((0, -5.95, 11.9), (10.8, 0.3, 0.35), CREAM),          # bevel on the flap's top front corner
    box((0, -4.75, 12.2), (10.4, 0.3, 0.5), 0x4A2E1A),       # dark seam where the flap meets the crown
    box((-5.45, -4.6, 9.95), (1.2, 2.0, 3.9), CREAM), box((5.45, -4.6, 9.95), (1.2, 2.0, 3.9), CREAM),   # flap wraps the corners
    box((-5.35, -4.6, 11.85), (1.3, 2.1, 0.5), CREAM_HI), box((5.35, -4.6, 11.85), (1.3, 2.1, 0.5), CREAM_HI),
    box((0, -6.15, 10.7), (3.0, 0.3, 0.9), LEATHER),
    box((0, -6.6, 9.35), (1.1, 0.5, 0.35), 0x2A1A10),         # shadow under the tooth
    box((0, -6.75, 11.6), (3.0, 0.5, 1.0), 0xFFEFCB),         # an ivory tooth, warmer and brighter than the flap: 3 wide...
    box((0, -6.75, 10.7), (2.0, 0.5, 1.0), 0xFFEFCB),
    box((0, -6.75, 9.75), (1.0, 0.5, 1.0), 0xFFEFCB),
    # back flap down, cream hem
    box((0, 5.8, 8.0), (10.6, 1.3, 5.2), FUR),
    box((0, 5.85, 5.5), (10.8, 1.4, 0.8), CREAM),
]
for s in (-1, 1):   # ear flaps: brown, tapering, cream edge, cord and knot
    PARTS += [
        box((s * 5.6, -0.3, 7.8), (0.9, 6.0, 4.2), 0x8C5E3A),   # a step lighter: side faces shade darker        # flaps in the crown's brown (lit side reads lighter)
        box((s * 5.6, -0.3, 5.15), (0.9, 4.0, 1.1), 0x8C5E3A),
        box((s * 5.65, -3.2, 7.0), (1.0, 0.5, 5.4), CREAM), box((s * 5.65, 2.6, 7.0), (1.0, 0.5, 5.4), CREAM),   # cream trim on the flap edges
        box((s * 5.6, -0.3, 4.3), (0.9, 2.0, 0.6), 0x8C5E3A),
        box((s * 5.6, -0.3, 3.4), (0.9, 1.4, 1.2), 0x8C5E3A),     # longer: shows past the helmet sides
        box((s * 5.65, -0.3, 2.75), (1.0, 1.6, 0.5), CREAM),        # cream trim on the flap bottom     # dark band edge, like the crown base
        box((s * 5.75, -0.3, 2.1), (0.6, 0.6, 0.9), LEATHER),
        box((s * 5.75, -0.3, 1.2), (1.3, 1.3, 1.3), CREAM),         # cream knot
    ]
for i, (x, y, z) in enumerate([(-4.2, -3.0, 11.6), (3.6, -2.2, 11.9), (-2.0, 3.8, 11.5), (4.4, 2.6, 11.4), (0.6, 4.6, 11.8), (-4.8, 1.2, 12.0)]):
    PARTS.append(box((x, y, z), (1.4, 1.4, 0.9), FUR_HI if i % 2 else FUR_LO))   # fur tufts
REF = head_ref()
