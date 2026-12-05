"""Draws the "Job Application" cape (the meme cape: a paper form on your back) at 2048x1024 into assets/capes.
Run: python scripts/make-jobapp.py   (needs Pillow; uses Windows' Consolas/Arial)."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

S = 32                                      # pixels per cape pixel: 64x32 -> 2048x1024
OUT = Path(__file__).resolve().parent.parent / "assets" / "capes" / "jobapp.png"
FONTS = Path("C:/Windows/Fonts")
mono = lambda size: ImageFont.truetype(str(FONTS / "consolab.ttf"), size)
sans = lambda size: ImageFont.truetype(str(FONTS / "arialbd.ttf"), size)

def face(w, h, word="PENDING", ink_rgb=(36, 64, 160), scale=1.0):
    """The outer face (10x16 cape pixels): a white paper form with a stamp."""
    img = Image.new("RGB", (w, h), (252, 251, 247))
    d = ImageDraw.Draw(img)
    ink, line, blue = (14, 15, 20), (20, 22, 30), ink_rgb
    m = 18
    def header(y, text):
        d.rectangle([m, y, w - m, y + 34], outline=line, width=3)
        tw = d.textlength(text, font=sans(22))
        d.text(((w - tw) / 2, y + 5), text, font=sans(22), fill=ink)
        return y + 50
    def field(y, label, x=m, width=None, size=15):
        width = width or (w - m - x)
        d.text((x, y), label, font=mono(size), fill=ink)
        lx = x + d.textlength(label, font=mono(size)) + 6
        d.line([lx, y + size + 2, x + width, y + size + 2], fill=line, width=2)
        return y + size + 16
    def yesno(y, q):
        d.text((m, y), q, font=mono(14), fill=ink)
        x = m + d.textlength(q, font=mono(14)) + 8
        for opt in ("YES", "NO"):
            d.text((x, y), opt, font=mono(14), fill=ink)
            x += d.textlength(opt, font=mono(14)) + 4
            d.rectangle([x, y + 2, x + 13, y + 15], outline=line, width=2)
            x += 24
        return y + 30
    y = header(16, "INFORMATION")
    y = field(y, "FULL NAME", width=w - 2 * m - 90)
    d.text((w - m - 82, y - 31), "DATE", font=mono(15), fill=ink)
    d.line([w - m - 40, y - 13, w - m, y - 13], fill=line, width=2)
    y = field(y, "SOCIAL SECURITY NO.")
    y = field(y, "ADDRESS")
    y = header(y + 4, "ELIGIBILITY")
    y = yesno(y, "ARE YOU A U.S. CITIZEN?")
    y = yesno(y, "ANY FELONY CONVICTIONS?")
    y = field(y, "IF YES, PLEASE EXPLAIN")
    y = field(y, "")
    y = header(y + 4, "EDUCATION")
    y = field(y, "HIGH SCHOOL", width=(w - 2 * m) // 2 - 6)
    d.text((w // 2 + 4, y - 31), "CITY/STATE", font=mono(15), fill=ink)
    y = field(y, "COLLEGE", width=(w - 2 * m) // 2 - 6)
    d.text((w // 2 + 4, y - 31), "CITY/STATE", font=mono(15), fill=ink)
    y = yesno(y, "GRADUATED?")
    # a "HIRED?" stamp, slightly crooked, in blue ink
    stamp = Image.new("RGBA", (200, 70), (0, 0, 0, 0))
    sd = ImageDraw.Draw(stamp)
    sd.rectangle([2, 2, 197, 67], outline=blue + (210,), width=5)
    tw = sd.textlength(word, font=sans(38))
    sd.text(((200 - tw) / 2, 12), word, font=sans(38), fill=blue + (210,))
    stamp = stamp.rotate(10, expand=True, resample=Image.BICUBIC)
    if scale != 1.0: stamp = stamp.resize((int(stamp.width * scale), int(stamp.height * scale)), Image.BICUBIC)
    img.paste(stamp, (int(w - 120 - stamp.width / 2), int(h - 46 - stamp.height / 2)), stamp)
    # paper grain and a soft shadow at the edges so it reads as a sheet, not flat white
    px = img.load()
    import random
    rnd = random.Random(7)
    for yy in range(h):
        for xx in range(w):
            e = min(xx, yy, w - 1 - xx, h - 1 - yy)
            k = 1 - 0.05 * max(0, 1 - e / 22) - rnd.random() * 0.015
            r, g, b = px[xx, yy]
            px[xx, yy] = (int(r * k), int(g * k), int(b * k))
    return img

def cape(S, word="PENDING", ink_rgb=(36, 64, 160), scale=1.0):
    W, H = 64 * S, 32 * S
    out = Image.new("RGB", (W, H), (214, 212, 204))
    f = face(10 * S, 16 * S, word, ink_rgb, scale)
    out.paste(f, (1 * S, 1 * S))
    out.paste(Image.new("RGB", (10 * S, 16 * S), (240, 238, 232)), (12 * S, 1 * S))
    ew = f.resize((10 * S, 20 * S))
    out.paste(ew.transpose(Image.FLIP_LEFT_RIGHT), (24 * S, 2 * S))
    out.paste(ew, (36 * S, 2 * S))
    return out

cape(32).save(OUT)
# 12 frames: each stamp slams in (big, then normal) and holds; PENDING, HIRED, REJECTED
STAMPS = [("PENDING", (36, 64, 160)), ("HIRED", (20, 140, 60)), ("REJECTED", (190, 24, 30))]
for i in range(12):
    word, col = STAMPS[i // 4]
    scale = [1.6, 1.15, 1.0, 1.0][i % 4]
    big = cape(32, word, col, scale)   # draw at full size (the fonts are sized for it), then halve
    big.resize((big.width // 2, big.height // 2), Image.LANCZOS).save(OUT.with_name(f"jobapp_{i}.png"))
print("wrote", OUT, "and 12 frames")
