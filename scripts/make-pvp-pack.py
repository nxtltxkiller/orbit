# Orbit PvP pack: an 8x "low texture" pack built from the game's own 1.21.11 textures, with PvP items drawn for clarity.
#   python scripts/make-pvp-pack.py [path to 1.21.11.jar]  ->  assets/packs/Orbit PvP 8x.zip
# - Blocks: every block texture downscaled 16 -> 8 (2x2 box average; animated strips and their .mcmeta kept), the flat
#   low-res look PvP players use. Fewer texels to sample; the measured FPS effect is in LOOP.md.
# - Items: downscaled the same way, except the PvP items, which are drawn here at 16x so they read instantly: short
#   swords for every tier, a bright ender pearl, golden and enchanted golden apples.
# - Low fire (the burning overlay covers far less of the screen), frame-only glass, a softer enchantment glint, a crisp
#   crosshair. Original art for the swords/pearl/apples; everything else is derived from the vanilla textures.
import io, os, sys, zipfile, json
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAR = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.environ['APPDATA'], '.minecraft', 'versions', '1.21.11', '1.21.11.jar')
OUT = os.path.join(ROOT, 'assets', 'packs', 'Orbit PvP 8x.zip')
T = 'assets/minecraft/textures/'

def down(im):
    """16 -> 8 (or any 2x) with a 2x2 box average that keeps hard alpha edges."""
    im = im.convert('RGBA')
    w, h = im.size
    if w < 2 or h < 2: return im
    small = im.resize((max(1, w // 2), max(1, h // 2)), Image.BOX)
    px = small.load()
    for y in range(small.size[1]):
        for x in range(small.size[0]):
            r, g, b, a = px[x, y]
            px[x, y] = (r, g, b, 0 if a < 96 else 255 if a > 200 else a)   # no fuzzy half-transparent fringes on cutouts
    return small

def png(im):
    b = io.BytesIO(); im.save(b, 'PNG'); return b.getvalue()

# ---------------------------------------------------------------- 16x PvP items, drawn (x, y from the top left)
OUTLINE = (24, 18, 22, 255)
def sword(blade, edge, dark, guard, grip):
    """A short, clean sword pointing up-right: 8 px of blade instead of vanilla's 11, a wide guard, a 3 px grip."""
    im = Image.new('RGBA', (16, 16), (0, 0, 0, 0)); p = im.load()
    def put(x, y, c):
        if 0 <= x < 16 and 0 <= y < 16: p[x, y] = c
    # blade along the diagonal from (6,9) to (13,2), 3 px wide: dark edge / face / light edge, outlined
    for i in range(8):
        x, y = 6 + i, 9 - i
        put(x - 1, y - 1, OUTLINE); put(x + 1, y + 1, OUTLINE)
        put(x, y - 1, edge); put(x, y, blade); put(x + 1, y, dark)
        put(x - 1, y, OUTLINE if i == 7 else blade)
    put(14, 1, OUTLINE); put(13, 1, edge); put(14, 2, OUTLINE); put(13, 2, edge)   # point
    # guard: a solid 2 px bar across the blade at (5,10), outlined, with a light top face
    for d in range(-2, 3):
        put(5 + d, 10 + d, guard); put(6 + d, 10 + d, guard)
        put(5 + d, 9 + d, OUTLINE) if d > -2 else None
        put(7 + d, 11 + d, OUTLINE) if d < 2 else None
    for d in range(-2, 3): put(5 + d, 10 + d, tuple(min(255, c + 40) for c in guard[:3]) + (255,))
    put(2, 8, OUTLINE); put(3, 7, OUTLINE); put(8, 13, OUTLINE); put(9, 12, OUTLINE)
    # grip (2 px wide) and a round pommel
    for i in range(3):
        put(4 - i, 11 + i, grip); put(3 - i, 11 + i, grip)
        put(2 - i, 11 + i, OUTLINE); put(5 - i, 12 + i, OUTLINE)
    put(0, 14, guard); put(1, 14, guard); put(0, 15, OUTLINE); put(1, 15, OUTLINE)
    return im

SWORDS = {   # blade, light edge, dark edge, guard, grip
    'wooden_sword':    ((150, 110, 62, 255), (190, 150, 92, 255), (104, 74, 40, 255), (120, 86, 46, 255), (70, 48, 26, 255)),
    'stone_sword':     ((140, 140, 140, 255), (188, 188, 188, 255), (92, 92, 92, 255), (70, 66, 74, 255), (78, 54, 30, 255)),
    'iron_sword':      ((214, 214, 214, 255), (255, 255, 255, 255), (150, 150, 156, 255), (70, 66, 74, 255), (78, 54, 30, 255)),
    'golden_sword':    ((250, 212, 64, 255), (255, 246, 160, 255), (196, 140, 24, 255), (70, 66, 74, 255), (78, 54, 30, 255)),
    'diamond_sword':   ((84, 230, 216, 255), (196, 255, 248, 255), (32, 156, 150, 255), (70, 66, 74, 255), (78, 54, 30, 255)),
    'netherite_sword': ((92, 84, 92, 255), (150, 140, 150, 255), (52, 46, 54, 255), (40, 36, 42, 255), (70, 48, 26, 255)),
}

def pearl():
    im = Image.new('RGBA', (16, 16), (0, 0, 0, 0)); p = im.load()
    for y in range(16):
        for x in range(16):
            d = ((x - 7.5) ** 2 + (y - 7.5) ** 2) ** 0.5
            if d < 6.2:
                t = min(1, d / 6.2)
                p[x, y] = (int(20 + 30 * t), int(170 - 90 * t), int(150 - 70 * t), 255)
            elif d < 7.2: p[x, y] = OUTLINE
    for (x, y) in [(5, 5), (6, 5), (5, 6)]: p[x, y] = (220, 255, 245, 255)   # highlight
    for (x, y) in [(7, 7), (8, 7), (7, 8), (8, 8)]: p[x, y] = (12, 60, 58, 255)   # dark core
    return im

def apple(body, light, dark):
    im = Image.new('RGBA', (16, 16), (0, 0, 0, 0)); p = im.load()
    for y in range(16):
        for x in range(16):
            d = (((x - 7.5) / 6.2) ** 2 + ((y - 9.0) / 5.8) ** 2) ** 0.5
            if d < 1:
                p[x, y] = light if (x < 7 and y < 8) else dark if (x > 9 and y > 10) else body
            elif d < 1.16: p[x, y] = OUTLINE
    for y in range(1, 4): p[8, y] = (90, 60, 30, 255)        # stem
    for (x, y) in [(9, 2), (10, 2), (10, 1), (11, 1)]: p[x, y] = (70, 170, 60, 255)   # leaf
    return im

def crosshair():
    im = Image.new('RGBA', (15, 15), (0, 0, 0, 0)); p = im.load()
    for i in range(4, 11):
        if i != 7: p[i, 7] = (255, 255, 255, 255); p[7, i] = (255, 255, 255, 255)
    p[7, 7] = (255, 255, 255, 255)
    return im

def low_fire(im):
    """The burning overlay: keep only the bottom third of each frame, and make it see-through."""
    im = im.convert('RGBA'); w, h = im.size; px = im.load()
    frame = w
    for y in range(h):
        fy = y % frame
        for x in range(w):
            r, g, b, a = px[x, y]
            px[x, y] = (r, g, b, 0 if fy < frame * 0.68 else int(a * 0.65))
    return im

def clear_glass(im):
    im = im.convert('RGBA'); w, h = im.size; px = im.load()
    for y in range(h):
        for x in range(w):
            if 0 < x < w - 1 and 0 < y < h - 1: px[x, y] = (0, 0, 0, 0)
    return im

def soft_glint(im):
    im = im.convert('RGBA'); px = im.load()
    for y in range(im.size[1]):
        for x in range(im.size[0]):
            r, g, b, a = px[x, y]; px[x, y] = (int(r * 0.45), int(g * 0.45), int(b * 0.5), a)
    return im

def main():
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    src = zipfile.ZipFile(JAR)
    out = zipfile.ZipFile(OUT, 'w', zipfile.ZIP_DEFLATED)
    out.writestr('pack.mcmeta', json.dumps({'pack': {'description': 'Orbit PvP 8x: low textures, short swords, low fire, clean glass', 'pack_format': 75, 'min_format': 75, 'max_format': 75}}, indent=2))
    n = 0
    for name in src.namelist():
        if not name.startswith(T) or not (name.startswith(T + 'block/') or name.startswith(T + 'item/')): continue
        if name.endswith('.mcmeta'): out.writestr(name, src.read(name)); continue
        if not name.endswith('.png'): continue
        base = os.path.basename(name)[:-4]
        im = Image.open(io.BytesIO(src.read(name)))
        if name.startswith(T + 'item/') and base in SWORDS: im = sword(*SWORDS[base])
        elif name == T + 'item/ender_pearl.png': im = pearl()
        elif name == T + 'item/golden_apple.png': im = apple((250, 200, 50, 255), (255, 240, 150, 255), (190, 130, 20, 255))
        elif name == T + 'item/enchanted_golden_apple.png': im = apple((255, 170, 60, 255), (255, 230, 170, 255), (210, 110, 30, 255))
        elif base in ('fire_0', 'fire_1', 'soul_fire_0', 'soul_fire_1'): im = low_fire(down(im))
        elif base in ('glass',) or (base.endswith('_stained_glass') and not base.endswith('pane_top')): im = clear_glass(down(im))
        else: im = down(im)
        out.writestr(name, png(im)); n += 1
    out.writestr(T + 'misc/enchanted_glint_item.png', png(soft_glint(Image.open(io.BytesIO(src.read(T + 'misc/enchanted_glint_item.png'))))))
    out.writestr(T + 'gui/sprites/hud/crosshair.png', png(crosshair()))
    out.close()
    print(f'{n} textures -> {OUT} ({os.path.getsize(OUT) // 1024} KB)')

if __name__ == '__main__':
    main()
