# Bakes the Orbit lockup (planet mark + "ORBIT" in Poppins SemiBold) into assets/ui/word_<h>.png, one per pixel
# height, so the agent can draw it 1:1 in real pixels (crisp at any GUI scale) on the loading screen and the title
# menu, before Minecraft's fonts exist. Run: python scripts/make-wordmark.py
import os
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FONT = os.path.join(ROOT, 'assets', 'fonts', 'Poppins-SemiBold.ttf')
OUT = os.path.join(ROOT, 'assets', 'ui')
RED = (229, 48, 58, 255)
WHITE = (244, 245, 248, 255)
HEIGHTS = [12, 14, 16, 18, 20, 24, 28, 32, 36, 40, 48, 56, 64, 72, 80, 96, 112, 128]
SS = 4  # supersampling


def lockup(h):
    H = h * SS
    font = ImageFont.truetype(FONT, int(H * 0.86))
    text, track = 'ORBIT', H * 0.16
    widths = [font.getbbox(c)[2] - font.getbbox(c)[0] for c in text]
    tw = sum(widths) + track * (len(text) - 1)
    mark = H
    pad = H * 0.12   # the tilted ring reaches past the disc's box
    gap = H * 0.36
    W = int(pad + mark + gap + tw + H * 0.1)
    im = Image.new('RGBA', (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    # planet: back half of the ring, the disc, then the front half of the ring
    cx, cy, r = pad + mark / 2, H / 2, H * 0.30
    ring = Image.new('RGBA', (int(mark * 2), int(mark * 2)), (0, 0, 0, 0))
    rd = ImageDraw.Draw(ring)
    rw, rh, lw = mark * 0.96, mark * 0.34, max(SS, H * 0.075)
    box = (mark - rw / 2 * 1.0, mark - rh / 2, mark + rw / 2, mark + rh / 2)
    back = ring.copy(); bd = ImageDraw.Draw(back)
    bd.arc(box, 180, 360, fill=RED, width=int(lw))
    rd.arc(box, 0, 180, fill=RED, width=int(lw))
    back = back.rotate(18, resample=Image.BICUBIC)
    ring = ring.rotate(18, resample=Image.BICUBIC)
    off = (int(cx - mark), int(cy - mark))
    im.alpha_composite(back, off)
    d.ellipse((cx - r, cy - r, cx + r, cy + r), fill=WHITE)
    im.alpha_composite(ring, off)
    # wordmark, optically centred on the cap height
    x = pad + mark + gap
    top = font.getbbox('O')[1]
    capH = font.getbbox('O')[3] - top
    y = (H - capH) / 2 - top
    for c, w in zip(text, widths):
        d.text((x - font.getbbox(c)[0], y), c, font=font, fill=WHITE)
        x += w + track
    return im.resize((max(1, W // SS), h), Image.LANCZOS)


os.makedirs(OUT, exist_ok=True)
for h in HEIGHTS:
    lockup(h).save(os.path.join(OUT, f'word_{h}.png'))
print('wrote', len(HEIGHTS), 'lockups to', OUT)
