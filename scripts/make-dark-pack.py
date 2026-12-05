# NTx Dark Emo: the user's personal pack (not shipped in Orbit: it carries someone else's pack and his own totem).
#   python scripts/make-dark-pack.py  ->  ~/.orbit/instance/resourcepacks/NTx Dark Emo.zip
# - Every block from the game's 1.21.11 textures, darkened into a moody violet-black theme: lower brightness, colour
#   pulled toward a cool violet, while bright saturated detail (ore specks, redstone, lava, flowers) keeps its colour
#   so the world stays readable in a fight. 8x like Orbit PvP 8x (low textures).
# - The itz pack (clItzRealMe_zeq_edit.zip) on top: its particles, blocks and item models.
# - His NTx Skin Totem 3D v7 on top of that.
# - The sky: a big pale moon (all 8 phases), a soft sun, violet-tinted clouds, a deep End sky.
import io, os, json, zipfile, math
from PIL import Image

HOME = os.path.expanduser('~')
RP = os.path.join(HOME, '.orbit', 'instance', 'resourcepacks')
JAR = os.path.join(os.environ['APPDATA'], '.minecraft', 'versions', '1.21.11', '1.21.11.jar')
ITZ = os.path.join(RP, 'clItzRealMe_zeq_edit.zip')
TOTEM = os.path.join(RP, 'NTx Skin Totem 3D v7.zip')
OUT = os.path.join(RP, 'NTx Dark Emo.zip')
T = 'assets/minecraft/textures/'
VIOLET = (92, 70, 120)

def png(im):
    b = io.BytesIO(); im.save(b, 'PNG'); return b.getvalue()

def down(im):
    w, h = im.size
    if w < 2 or h < 2: return im
    small = im.resize((max(1, w // 2), max(1, h // 2)), Image.BOX); px = small.load()
    for y in range(small.size[1]):
        for x in range(small.size[0]):
            r, g, b, a = px[x, y]; px[x, y] = (r, g, b, 0 if a < 96 else 255 if a > 200 else a)
    return small

def dark(im, base_k=0.5, tint_k=0.18, texture=1.6):
    """Moody, not muddy: darken by luminance, pull toward violet, keep vivid detail vivid."""
    im = im.convert('RGBA'); px = im.load()
    # more texture: boost each texture's own variation around its mean before darkening, so detail survives the dark
    ls = [px[x, y][0] * 0.3 + px[x, y][1] * 0.59 + px[x, y][2] * 0.11 for y in range(im.size[1]) for x in range(im.size[0]) if px[x, y][3]]
    mean = sum(ls) / len(ls) if ls else 128
    for y in range(im.size[1]):
        for x in range(im.size[0]):
            r, g, b, a = px[x, y]
            if a == 0: continue
            l = r * 0.3 + g * 0.59 + b * 0.11
            boost = (mean + (l - mean) * texture) / max(1.0, l)
            r, g, b = min(255, r * boost), min(255, g * boost), min(255, b * boost)
            mx, mn = max(r, g, b), min(r, g, b)
            sat = (mx - mn) / (mx + 1)
            keep = min(1, max(0, (sat - 0.45) / 0.3)) * (mx > 140)   # bright saturated detail: ores, redstone, flowers, lava
            k = base_k + 0.22 * keep
            dr, dg, db = r * k, g * k, b * k
            t = tint_k * (1 - keep)                                       # tint the rest toward violet
            dr, dg, db = dr + (VIOLET[0] * 0.45 - dr) * t, dg + (VIOLET[1] * 0.45 - dg) * t, db + (VIOLET[2] * 0.45 - db) * t
            px[x, y] = (int(min(255, dr)), int(min(255, dg)), int(min(255, db)), a)
    return im

def scale(im, k):
    im = im.convert('RGBA'); px = im.load()
    for y in range(im.size[1]):
        for x in range(im.size[0]):
            r, g, b, a = px[x, y]; px[x, y] = (int(r * k), int(g * k), int(b * k), a)
    return im

def yellow(im):
    """Ice in yellow with its real texture: each texture's own light/dark range is stretched across a yellow ramp, so the
    cracks and streaks of ice stay visible (ice is nearly one pale blue, so a straight recolour flattened it)."""
    im = im.convert('RGBA'); px = im.load(); w, h = im.size
    ls = [(px[x, y][0] * 0.3 + px[x, y][1] * 0.59 + px[x, y][2] * 0.11) for y in range(h) for x in range(w) if px[x, y][3]]
    lo, hi = (min(ls), max(ls)) if ls else (0, 255)
    for y in range(h):
        for x in range(w):
            r, g, b, a = px[x, y]
            t = ((r * 0.3 + g * 0.59 + b * 0.11) - lo) / max(1, hi - lo)
            px[x, y] = (int(170 + 85 * t), int(118 + 120 * t), int(18 + 70 * t), a)
    return im

NETHER = ('netherrack', 'nether_brick', 'basalt', 'blackstone', 'soul_sand', 'soul_soil', 'crimson', 'warped', 'nether_gold_ore', 'nether_quartz_ore',
          'magma', 'glowstone', 'shroomlight', 'ancient_debris', 'nether_wart', 'weeping_vines', 'twisting_vines', 'nether_sprouts')

def clear_water(im):
    im = im.convert('RGBA'); px = im.load()
    for y in range(im.size[1]):
        for x in range(im.size[0]):
            r, g, b, a = px[x, y]; px[x, y] = (min(255, r + 40), min(255, g + 40), min(255, b + 40), int(a * 0.45))
    return im

GRASS = ('grass_block_top', 'grass_block_side_overlay', 'short_grass', 'tall_grass_top', 'tall_grass_bottom', 'fern', 'large_fern_top', 'large_fern_bottom', 'short_dry_grass', 'tall_dry_grass')
ICE = ('ice', 'packed_ice', 'blue_ice', 'frosted_ice_0', 'frosted_ice_1', 'frosted_ice_2', 'frosted_ice_3')

# Clear water and lava: thin the fog inside them. Lava fog is orange with an end of ~1 block, water fog is blue; both are
# told apart from blindness/darkness fog (black), which stays untouched (clearing that would be cheating).
FOG = """
float orbit_env_end(float envEnd, vec4 c) {
    bool lava = c.r > 0.45 && c.g < 0.35 && c.b < 0.2;
    bool water = c.b > c.r + 0.05 && envEnd > 4.0;
    if (lava) return max(envEnd, 18.0);
    if (water) return envEnd * 3.0;
    return envEnd;
}
"""

def sun():
    im = Image.new('RGBA', (32, 32), (0, 0, 0, 0)); p = im.load()
    for y in range(32):
        for x in range(32):
            d = math.hypot(x - 15.5, y - 15.5)
            if d < 7: p[x, y] = (255, 214, 232, 255)            # a pale rose sun, flat, hard-edged
            elif d < 8: p[x, y] = (236, 170, 200, 255)
    return im

def moon_phases():
    """moon_phases.png: 4x2 cells of 32 px. A big pale moon with craters; the shadow sweeps across the phases."""
    im = Image.new('RGBA', (128, 64), (0, 0, 0, 0)); p = im.load()
    for ph in range(8):
        cx0, cy0 = (ph % 4) * 32, (ph // 4) * 32
        lit = math.cos(ph / 8 * 2 * math.pi)            # 1 full .. -1 new
        for y in range(32):
            for x in range(32):
                dx, dy = x - 15.5, y - 15.5
                d = math.hypot(dx, dy)
                if d > 10: continue
                # terminator: an ellipse moving across the disc
                term = dx / 10 - (lit if ph <= 4 else -lit)
                shadow = (term > 0) if ph <= 4 else (term < 0)
                if ph == 0: shadow = False
                if ph == 4: shadow = True
                c = (226, 220, 240) if not shadow else (52, 46, 70)
                if not shadow and (math.hypot(dx + 3, dy - 2) < 2.2 or math.hypot(dx - 4, dy + 3) < 1.6 or math.hypot(dx - 1, dy - 5) < 1.2): c = (196, 188, 214)
                if d > 9: c = tuple(int(v * 0.85) for v in c)
                p[cx0 + x, cy0 + y] = c + (255,)
    return im

def clouds(src):
    im = src.convert('RGBA'); px = im.load()
    for y in range(im.size[1]):
        for x in range(im.size[0]):
            r, g, b, a = px[x, y]
            if a: px[x, y] = (186, 160, 214, a)          # soft lilac clouds
    return im

def end_sky(src):
    im = src.convert('RGBA'); px = im.load()
    for y in range(im.size[1]):
        for x in range(im.size[0]):
            r, g, b, a = px[x, y]; px[x, y] = (int(r * 0.5 + 20), int(g * 0.35 + 6), int(b * 0.6 + 34), a)
    return im

def main():
    src = zipfile.ZipFile(JAR)
    files = {}
    n = 0
    for name in src.namelist():
        if name.startswith(T + 'block/'):
            if name.endswith('.mcmeta'): files[name] = src.read(name); continue
            if not name.endswith('.png'): continue
            base = os.path.basename(name)[:-4]
            im = Image.open(io.BytesIO(src.read(name))).convert('RGBA')   # full 16x (the player asked for higher quality)
            if base in ICE: im = yellow(im)
            elif base in ('water_still', 'water_flow', 'water_overlay'): im = clear_water(im)
            elif base in GRASS: im = dark(im, 0.6, 0.14, 2.1)   # grass: lighter, more texture
            elif any(base.startswith(nm) or nm in base for nm in NETHER): im = dark(im, 0.68, 0.08)   # the Nether a little lighter
            else: im = dark(im)
            files[name] = png(im); n += 1
    fog = src.read('assets/minecraft/shaders/include/fog.glsl').decode('utf-8')
    fog = fog.replace('vec4 apply_fog(', FOG + chr(10) + 'vec4 apply_fog(', 1)
    fog = fog.replace('    float fogValue = total_fog_value(sphericalVertexDistance, cylindricalVertexDistance, environmentalStart, environmantalEnd,',
                      '    float fogValue = total_fog_value(sphericalVertexDistance, cylindricalVertexDistance, environmentalStart, orbit_env_end(environmantalEnd, fogColor),', 1)
    assert 'orbit_env_end(environmantalEnd' in fog
    files['assets/minecraft/shaders/include/fog.glsl'] = fog.encode('utf-8')
    here = os.path.dirname(os.path.abspath(__file__))
    for f in ('sky.vsh', 'sky.fsh'):   # the gradient sky (scripts/packsrc/sky)
        files['assets/minecraft/shaders/core/' + f] = open(os.path.join(here, 'packsrc', 'sky', f), 'rb').read()
    files[T + 'environment/sun.png'] = png(sun())
    files[T + 'environment/moon_phases.png'] = png(moon_phases())
    files[T + 'environment/clouds.png'] = png(clouds(Image.open(io.BytesIO(src.read(T + 'environment/clouds.png')))))
    files[T + 'environment/end_sky.png'] = png(end_sky(Image.open(io.BytesIO(src.read(T + 'environment/end_sky.png')))))
    for layer in (ITZ, TOTEM):   # later layers win
        if not os.path.exists(layer): print('missing', layer); continue
        z = zipfile.ZipFile(layer)
        for name in z.namelist():
            if name.startswith('assets/') and not name.endswith('/'): files[name] = z.read(name)
    out = zipfile.ZipFile(OUT, 'w', zipfile.ZIP_DEFLATED)
    out.writestr('pack.mcmeta', json.dumps({'pack': {'description': 'NTx Dark Emo: dark blocks, itz, NTx totem, moonlit sky', 'pack_format': 75, 'min_format': 75, 'max_format': 75}}, indent=2))
    for k, v in files.items(): out.writestr(k, v)
    out.close()
    print(f'{n} dark blocks + sky + itz + totem -> {OUT} ({os.path.getsize(OUT) // 1024} KB)')

if __name__ == '__main__':
    main()
