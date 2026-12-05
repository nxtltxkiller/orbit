# NTxSWEAT Pack: the user's whole setup in one resource pack (personal: it bundles other people's packs, not shipped).
#   python scripts/make-ntxsweat-pack.py  ->  ~/.orbit/instance/resourcepacks/NTxSWEAT Pack.zip
# Layers, bottom to top (a higher layer wins a file both have, like a higher pack in Minecraft's list):
#   NTx Dark Emo (dark 8x blocks, gradient sky, clear water/lava fog, moon/sun/clouds), Fullbright, LowSword,
#   No Explosion Particles, SideShield, itz, Legacy Glint, Yellow Cobwebs, Dramatic Skys (skyboxes, needs the Nuit mod), NTx Skin Totem 3D v7.
import os, io, json, zipfile, subprocess, sys

RP = os.path.join(os.path.expanduser('~'), '.orbit', 'instance', 'resourcepacks')
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(RP, '! NTxSWEAT Pack.zip')   # the ! sorts it to the top of the resource pack list
LAYERS = ['NTx Dark Emo.zip', 'Fullbright-UB-1.21 fub-6.0.zip', 'LowSword.zip', 'No Explosion Particles.zip', 'SideShieldPack.zip',
          'clItzRealMe_zeq_edit.zip', '§6Legacy§eGlint §7v1.2.1 §8[Universal].zip', 'Yellow Cobwebs.zip', 'Dramatic Skys Demo 1.5.3.36.6.zip', 'Clear Water.zip', 'NTx Skin Totem 3D v7.zip']
# The sky comes from Dramatic Skys (needs the Nuit mod): the Dark Emo base's own sky is left out.
OWN_SKY = ('assets/minecraft/shaders/core/sky.vsh', 'assets/minecraft/shaders/core/sky.fsh', 'assets/minecraft/textures/environment/sun.png',
           'assets/minecraft/textures/environment/moon_phases.png', 'assets/minecraft/textures/environment/clouds.png', 'assets/minecraft/textures/environment/end_sky.png')

# Dramatic Skys is written for FabricSkyboxes (schema 2). Nuit (the 1.21.11 skybox mod) only reads its own schema 1:
# priority -> layer, fade start/end ticks -> keyFrames, blend object -> a blend name, worlds/weather lists -> condition
# entries, and decorations (sun/moon/stars) become their own "decorations" layer. Its square-textured type takes the
# same 3x2 sheet Dramatic Skys uses ("single-sprite-square-textured"), so textures are used as they are.
def nuit_fade(f):
    if not f or f.get('alwaysOn'): return None
    kf = {}
    for key, alpha in (('startFadeIn', 0.0), ('endFadeIn', 1.0), ('startFadeOut', 1.0), ('endFadeOut', 0.0)):
        if key in f: kf[str(int(f[key]) % 24000)] = alpha
    return {'duration': 24000, 'keyFrames': kf} if kf else None

def nuit_conditions(c):
    out = {}
    if c.get('worlds'): out['dimensions'] = {'entries': c['worlds']}
    if c.get('weather'): out['weather'] = {'entries': c['weather']}
    return out

# Low fire on top of everything: the itz pack's fire showed at the top of the screen while burning. Built from the game's
# own fire (flame tips at the top of each frame, base at the bottom), keeping only the bottom third of every frame.
def low_fire(files):
    from PIL import Image
    jar = zipfile.ZipFile(os.path.join(os.environ['APPDATA'], '.minecraft', 'versions', '1.21.11', '1.21.11.jar'))
    for f in ('fire_0', 'fire_1', 'soul_fire_0', 'soul_fire_1'):
        base = 'assets/minecraft/textures/block/' + f + '.png'
        im = Image.open(io.BytesIO(jar.read(base))).convert('RGBA'); w, h = im.size; px = im.load()
        for y in range(h):
            fy = y % w
            for x in range(w):
                r, g, b, a = px[x, y]
                px[x, y] = (r, g, b, 0 if fy < w * 0.66 else int(a * 0.7))
        out = io.BytesIO(); im.save(out, 'PNG')
        files[base] = out.getvalue()
        files[base + '.mcmeta'] = jar.read(base + '.mcmeta')   # the game's own animation timing for these frames

def convert_skies(files):
    n = 0
    for name in [k for k in files if k.startswith('assets/nuit/sky/') and k.endswith('.json')]:
        j = json.loads(files[name].decode('utf-8-sig'))
        if j.get('schemaVersion') == 1: continue
        props = j.get('properties', {})
        np = {'layer': props.get('priority', 0)}
        if j.get('blend', {}).get('type'): np['blend'] = j['blend']['type']
        fade = nuit_fade(props.get('fade'))
        if fade: np['fade'] = fade
        rot = props.get('rotation') or {}
        if rot.get('skyboxRotation'): np['rotation'] = {'skyboxRotation': True}   # follows the sun (flares, sun/moon glow)
        typ = {'single-sprite-square-textured': 'square-textured'}.get(j['type'], j['type'])
        nj = {'schemaVersion': 1, 'type': typ, 'properties': np, 'conditions': nuit_conditions(j.get('conditions', {}))}
        if 'texture' in j: nj['texture'] = j['texture']
        if 'color' in j: nj['color'] = j['color']
        files[name] = json.dumps(nj, indent=2).encode('utf-8'); n += 1
        d = j.get('decorations') or {}
        if any(d.get(k) for k in ('showSun', 'showMoon', 'showStars')):   # sun/moon/stars: a separate decorations layer
            dj = {'schemaVersion': 1, 'type': 'decorations', 'showSun': bool(d.get('showSun')), 'showMoon': bool(d.get('showMoon')),
                  'showStars': bool(d.get('showStars')), 'properties': dict(np, blend='decorations'), 'conditions': nj['conditions']}
            dj['properties'].pop('rotation', None)
            files[name[:-5] + '_decorations.json'] = json.dumps(dj, indent=2).encode('utf-8')
    print('skies converted to Nuit schema 1:', n)

def main():
    subprocess.run([sys.executable, os.path.join(HERE, 'make-dark-pack.py')], check=True)   # rebuild the base first
    files, owner, clashes = {}, {}, []
    for layer in LAYERS:
        path = os.path.join(RP, layer)
        if not os.path.exists(path): print('MISSING', layer); continue
        z = zipfile.ZipFile(path)
        for name in z.namelist():
            if name.endswith('/') or not name.startswith('assets/'): continue
            if layer == 'NTx Dark Emo.zip' and name in OWN_SKY: continue
            if name == 'assets/minecraft/shaders/include/fog.glsl': continue   # Sodium draws terrain with its own fog: this only earned an incompatibility warning
            if '.DS_Store' in name or '__MACOSX' in name: continue   # Mac junk from one of the bundled packs
            if name in owner and owner[name] != layer: clashes.append((name, owner[name], layer))
            files[name] = z.read(name); owner[name] = layer
            if name.startswith('assets/fabricskyboxes/sky/') and name.endswith('.json'):   # Nuit (the 1.21.11 skybox mod) reads assets/nuit/sky, same format
                files['assets/nuit/sky/' + name[len('assets/fabricskyboxes/sky/'):]] = files[name]
    convert_skies(files)
    low_fire(files)
    out = zipfile.ZipFile(OUT, 'w', zipfile.ZIP_DEFLATED)
    out.writestr('pack.mcmeta', json.dumps({'pack': {'description': 'NTxSWEAT Pack: dark emo + Dramatic Skys + itz + glint + cobwebs + low sword + side shield + fullbright + NTx totem', 'pack_format': 75, 'min_format': 75, 'max_format': 75}}, indent=2))
    t = zipfile.ZipFile(os.path.join(RP, 'NTx Skin Totem 3D v7.zip'))
    if 'pack.png' in t.namelist(): out.writestr('pack.png', t.read('pack.png'))
    for k, v in files.items(): out.writestr(k, v)
    out.close()
    os.remove(os.path.join(RP, 'NTx Dark Emo.zip'))   # only an ingredient: keep the pack list to the one NTxSWEAT Pack
    print(f'{len(files)} files from {len(LAYERS)} packs -> {OUT} ({os.path.getsize(OUT) // 1024} KB)')
    print(f'{len(clashes)} files overridden by a higher layer:')
    for name, lo, hi in clashes[:40]: print(f'  {name}: {lo} -> {hi}')

if __name__ == '__main__':
    main()
