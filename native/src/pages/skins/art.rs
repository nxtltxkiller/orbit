// Pixel work for the Skins page (ports of ui/skins.js decode/flat/accentOf and scene.js dressSkin):
// reading skins, flat front/back views, the skin's signature colour, cape thumbnails, the "My skin" bunny.
use image::{Rgba, RgbaImage, imageops};

pub struct Decoded { pub img: RgbaImage, pub legacy: bool, pub accent: (f32, f32), pub slim_guess: bool }

/// A 64x64 skin with old 64x32 limbs mirrored the way Minecraft does, base layer opaque.
pub fn decode(bytes: &[u8]) -> Result<Decoded, String> {
    let src = image::load_from_memory(bytes).map_err(|_| "That image could not be read.".to_string())?.to_rgba8();
    let (w, h) = src.dimensions();
    if w != 64 || (h != 64 && h != 32) { return Err(format!("This image is {w} × {h}. Minecraft skins are 64 × 64 pixels.")); }
    let mut img = RgbaImage::new(64, 64);
    imageops::overlay(&mut img, &src, 0, 0);
    if h == 32 {
        // the left arm and leg reuse the right ones, mirrored face by face
        let mut copy = |sx: u32, sy: u32, w: u32, h: u32, dx: u32, dy: u32| for y in 0..h { for x in 0..w { img.put_pixel(dx + w - 1 - x, dy + y, *src.get_pixel(sx + x, sy + y)); } };
        for (sx, sy, dx, dy) in [(0, 16, 16, 48), (40, 16, 32, 48)] {
            copy(sx + 4, sy, 4, 4, dx + 4, dy);
            copy(sx + 8, sy, 4, 4, dx + 8, dy);
            copy(sx + 8, sy + 4, 4, 12, dx, dy + 4);
            copy(sx + 4, sy + 4, 4, 12, dx + 4, dy + 4);
            copy(sx, sy + 4, 4, 12, dx + 8, dy + 4);
            copy(sx + 12, sy + 4, 4, 12, dx + 12, dy + 4);
        }
    }
    let slim_guess = h == 64 && src.get_pixel(54, 20)[3] == 0 && src.get_pixel(55, 31)[3] == 0; // slim arms leave these empty
    let accent = accent_of(&img);
    // the base layer is opaque in game; some skins leave stray transparent pixels there
    let base = |x: u32, y: u32| (y < 16 && (8..32).contains(&x) && !(y < 8 && (x < 8 || x >= 24))) || ((16..32).contains(&y) && x < 56) || ((48..64).contains(&y) && (16..48).contains(&x));
    for (x, y, p) in img.enumerate_pixels_mut() { if base(x, y) && p[3] > 0 { p[3] = 255; } }
    Ok(Decoded { img, legacy: h == 32, accent, slim_guess })
}

pub fn hsl(r: u8, g: u8, b: u8) -> (f32, f32, f32) {
    let (r, g, b) = (r as f32 / 255.0, g as f32 / 255.0, b as f32 / 255.0);
    let (max, min) = (r.max(g).max(b), r.min(g).min(b));
    let (l, d) = ((max + min) / 2.0, max - min);
    if d == 0.0 { return (0.0, 0.0, l); }
    let hue = if max == r { ((g - b) / d + 6.0) % 6.0 } else if max == g { (b - r) / d + 2.0 } else { (r - g) / d + 4.0 };
    (hue * 60.0, d / (1.0 - (2.0 * l - 1.0).abs()), l)
}
pub fn hsl_rgb(h: f32, s: f32, l: f32) -> [u8; 3] {
    let c = (1.0 - (2.0 * l - 1.0).abs()) * s;
    let x = c * (1.0 - ((h / 60.0) % 2.0 - 1.0).abs());
    let m = l - c / 2.0;
    let (r, g, b) = match (h.rem_euclid(360.0) / 60.0) as u32 { 0 => (c, x, 0.0), 1 => (x, c, 0.0), 2 => (0.0, c, x), 3 => (0.0, x, c), 4 => (x, 0.0, c), _ => (c, 0.0, x) };
    [((r + m) * 255.0) as u8, ((g + m) * 255.0) as u8, ((b + m) * 255.0) as u8]
}

/// The skin's signature colour (hue, saturation 0..1): the most common vivid hue on its base layer.
pub fn accent_of(img: &RgbaImage) -> (f32, f32) {
    let (mut bins, mut sat) = ([0f64; 36], [0f64; 36]);
    let base = |x: u32, y: u32| if y < 16 { true } else if y < 32 { x < 56 } else if y >= 48 { (16..48).contains(&x) } else { false };
    for y in 0..64 { for x in 0..64 {
        let p = img.get_pixel(x, y);
        if !base(x, y) || p[3] < 128 { continue; }
        let (h, s, l) = hsl(p[0], p[1], p[2]);
        let w = (s * (1.0 - (2.0 * l - 1.0).abs())) as f64; // chroma: greys count for nothing
        if w < 0.08 { continue; }
        let b = (h / 10.0) as usize % 36;
        bins[b] += w; sat[b] += s as f64 * w;
    } }
    let (mut best, mut best_v) = (usize::MAX, 0.0);
    for b in 0..36 {
        let v = bins[(b + 35) % 36] * 0.5 + bins[b] + bins[(b + 1) % 36] * 0.5;
        if v > best_v { best_v = v; best = b; }
    }
    if best == usize::MAX || best_v < 3.0 { return (145.0, 0.55); } // a colourless skin keeps Orbit's green
    let (mut sx, mut sy, mut sw, mut ss) = (0.0, 0.0, 0.0, 0.0);
    for b in [(best + 35) % 36, best, (best + 1) % 36] {
        let a = ((b * 10 + 5) as f64).to_radians();
        sx += a.cos() * bins[b]; sy += a.sin() * bins[b]; sw += bins[b]; ss += sat[b];
    }
    (((sy.atan2(sx).to_degrees() + 360.0) % 360.0).round() as f32, (ss / sw).clamp(0.45, 0.85) as f32)
}

/// A flat front or back view of the whole player, 16x32 skin pixels (base then outer layer).
pub fn flat(img: &RgbaImage, back: bool, slim: bool) -> RgbaImage {
    let aw = if slim { 3 } else { 4 };
    // (u, v, w, h, d, overlay u, overlay v, x, y); seen from behind, left and right swap sides
    let r_arm = (40, 16, aw, 12, 4, 40, 32);
    let l_arm = (32, 48, aw, 12, 4, 48, 48);
    let r_leg = (0, 16, 4, 12, 4, 0, 32);
    let l_leg = (16, 48, 4, 12, 4, 0, 48);
    let with = |p: (u32, u32, u32, u32, u32, u32, u32), x: u32, y: u32| (p.0, p.1, p.2, p.3, p.4, p.5, p.6, x, y);
    let parts = [
        (0, 0, 8, 8, 8, 32, 0, 4, 0), (16, 16, 8, 12, 4, 16, 32, 4, 8),
        with(if back { l_arm } else { r_arm }, 4 - aw, 8), with(if back { r_arm } else { l_arm }, 12, 8),
        with(if back { l_leg } else { r_leg }, 4, 20), with(if back { r_leg } else { l_leg }, 8, 20),
    ];
    let mut out = RgbaImage::new(16, 32);
    for layer in [false, true] {
        for (u, v, w, h, d, lu, lv, x, y) in parts {
            let (bu, bv) = if layer { (lu, lv) } else { (u, v) };
            let sx = if back { bu + 2 * d + w } else { bu + d };
            for j in 0..h { for i in 0..w {
                let p = *img.get_pixel(sx + i, bv + d + j);
                if p[3] == 0 { continue; }
                let q = out.get_pixel_mut(x + i, y + j);
                let a = p[3] as f32 / 255.0;
                for k in 0..3 { q[k] = (p[k] as f32 * a + q[k] as f32 * (1.0 - a)) as u8; }
                q[3] = q[3].max(p[3]);
            } }
        }
    }
    out
}

/// The cape's outer side (the 10x16 rectangle at 1,1 of a 64x32 layout, any HD multiple) as a 60x96 picture.
pub fn cape_thumb(img: &RgbaImage) -> RgbaImage {
    let k = img.width() as f32 / 64.0;
    let crop = imageops::crop_imm(img, k as u32, k as u32, (10.0 * k) as u32, (16.0 * k) as u32).to_image();
    imageops::resize(&crop, 60, 96, if k <= 1.0 { imageops::FilterType::Nearest } else { imageops::FilterType::Triangle })
}

/// HD frames are scaled down to at most `max_w` wide (the model never shows them bigger).
pub fn fit(img: RgbaImage, max_w: u32) -> RgbaImage {
    if img.width() <= max_w { return img; }
    let h = img.height() * max_w / img.width();
    imageops::resize(&img, max_w, h, imageops::FilterType::Triangle)
}

/// "My skin" bunny: a 64x32 rabbit texture in the skin's colours (scene.js dressSkin / Pets.dress()).
pub fn dress_bunny(skin: &RgbaImage) -> RgbaImage {
    type C = [f32; 3];
    let get = |x: u32, y: u32| { let p = skin.get_pixel(x.min(63), y.min(63)); [p[0] as f32, p[1] as f32, p[2] as f32, p[3] as f32] };
    let px = |x: u32, y: u32| { let o = get(x + 32, y); if o[3] > 16.0 { o } else { get(x, y) } };
    let lay = |bx: u32, by: u32, ox: u32, oy: u32| { let o = get(ox, oy); if o[3] > 16.0 { o } else { get(bx, by) } };
    let rgb = |c: [f32; 4]| -> C { [c[0], c[1], c[2]] };
    let avg = |l: &[C]| -> C { let n = l.len().max(1) as f32; [0, 1, 2].map(|i| l.iter().map(|c| c[i]).sum::<f32>() / n) };
    let lum = |c: C| 0.3 * c[0] + 0.59 * c[1] + 0.11 * c[2];
    let mixc = |a: C, b: C, t: f32| -> C { [0, 1, 2].map(|i| a[i] + (b[i] - a[i]) * t) };
    let top: Vec<C> = (0..8).flat_map(|y| (8..16).map(move |x| (x, y))).map(|(x, y)| rgb(px(x, y))).collect();
    let hair = avg(&top);
    let (mut eye, mut best) = ([40.0, 40.0, 50.0], -1.0);
    for x in 9..15 {
        let c = get(x, 12);
        let s = c[0].max(c[1]).max(c[2]) - c[0].min(c[1]).min(c[2]);
        if s > best && c[3] > 0.0 { best = s; eye = rgb(c); }
    }
    let tone = avg(&[rgb(get(9, 14)), rgb(get(14, 14)), rgb(get(10, 15)), rgb(get(13, 15))]);
    let shoe = avg(&[rgb(get(4, 31)), rgb(get(5, 31)), rgb(get(6, 31)), rgb(get(20, 63)), rgb(get(21, 63))]);
    let fur = hair;
    let light = mixc(hair, [255.0; 3], if lum(hair) < 90.0 { 0.35 } else { 0.18 });
    let pink = [255.0, 158.0, 178.0];
    let mut out: Vec<C> = vec![fur; 64 * 32];
    let faces6 = |r: [u32; 5]| { let [u, v, w, h, d] = r; [[u + d, v, w, d], [u + d + w, v, w, d], [u, v + d, d, h], [u + d, v + d, w, h], [u + d + w, v + d, d, h], [u + 2 * d + w, v + d, w, h]] };
    let fill = |out: &mut Vec<C>, r: [u32; 5], f: &dyn Fn(usize, f32, f32) -> C| for (fi, rr) in faces6(r).iter().enumerate() {
        for y in 0..rr[3] { for x in 0..rr[2] {
            out[((rr[1] + y) * 64 + rr[0] + x) as usize] = f(fi, x as f32 / (rr[2].max(2) - 1) as f32, y as f32 / (rr[3].max(2) - 1) as f32);
        } }
    };
    let from_skin = |out: &mut Vec<C>, r: [u32; 5], base: [u32; 5], over: [u32; 5], map: [usize; 6]| {
        let (rf, bf, of) = (faces6(r), faces6(base), faces6(over));
        for (fi, rr) in rf.iter().enumerate() {
            let (b, o) = (bf[map[fi]], of[map[fi]]);
            for y in 0..rr[3] { for x in 0..rr[2] {
                let sx = ((x as f32 + 0.5) / rr[2] as f32 * b[2] as f32) as u32;
                let sy = ((y as f32 + 0.5) / rr[3] as f32 * b[3] as f32) as u32;
                out[((rr[1] + y) * 64 + rr[0] + x) as usize] = rgb(lay(b[0] + sx, b[1] + sy, o[0] + sx, o[1] + sy));
            } }
        }
    };
    // head: fur, lighter muzzle, bunny eyes in the eye colour
    fill(&mut out, [32, 0, 5, 4, 5], &|f, u, v| {
        if f != 3 { return if f == 0 { mixc(fur, [255.0; 3], 0.08) } else { fur }; }
        if ((u - 0.18).abs() < 0.13 || (u - 0.82).abs() < 0.13) && v > 0.2 && v < 0.62 { return if v < 0.36 && (u < 0.12 || (u > 0.68 && u < 0.76)) { [255.0; 3] } else { eye }; }
        if v > 0.6 { light } else { fur }
    });
    fill(&mut out, [32, 9, 1, 1, 1], &|_, _, _| pink); // nose
    for ear in [[52, 0, 2, 5, 1], [58, 0, 2, 5, 1]] { fill(&mut out, ear, &|f, u, v| if f == 3 && u > 0.2 && u < 0.8 && v > 0.15 { mixc(pink, tone, 0.35) } else { fur }); }
    fill(&mut out, [52, 6, 3, 3, 2], &|_, _, _| light); // tail
    from_skin(&mut out, [0, 0, 6, 5, 10], [16, 16, 8, 12, 4], [16, 32, 8, 12, 4], [3, 5, 2, 0, 4, 1]); // body = shirt
    from_skin(&mut out, [8, 15, 2, 7, 2], [32, 48, 4, 12, 4], [48, 48, 4, 12, 4], [0, 1, 2, 3, 4, 5]); // paws = sleeves
    from_skin(&mut out, [0, 15, 2, 7, 2], [40, 16, 4, 12, 4], [40, 32, 4, 12, 4], [0, 1, 2, 3, 4, 5]);
    for r in [[8, 15, 2, 7, 2], [0, 15, 2, 7, 2]] { for (fi, rr) in faces6(r).iter().enumerate() { if fi >= 2 { for x in 0..rr[2] { out[((rr[1] + rr[3] - 1) * 64 + rr[0] + x) as usize] = tone; } } } }
    from_skin(&mut out, [30, 15, 2, 4, 5], [16, 48, 4, 12, 4], [0, 48, 4, 12, 4], [0, 1, 2, 3, 4, 5]); // haunches = pants
    from_skin(&mut out, [16, 15, 2, 4, 5], [0, 16, 4, 12, 4], [0, 32, 4, 12, 4], [0, 1, 2, 3, 4, 5]);
    for r in [[26, 24, 2, 1, 7], [8, 24, 2, 1, 7]] { fill(&mut out, r, &|_, _, _| shoe); }
    if lum(fur) < 70.0 { // a light rim on dark skins so the bunny never vanishes into a dark outfit
        for r in [[32, 0, 5, 4, 5], [0, 0, 6, 5, 10]] { for rr in faces6(r) { for x in 0..rr[2] { let i = (rr[1] * 64 + rr[0] + x) as usize; out[i] = mixc(out[i], [255.0; 3], 0.22); } } }
    }
    RgbaImage::from_fn(64, 32, |x, y| { let c = out[(y * 64 + x) as usize]; Rgba([c[0] as u8, c[1] as u8, c[2] as u8, 255]) })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn accent_and_flat() {
        // a mostly-cyan skin reads as cyan; a grey one falls back to Orbit's green
        let mut img = RgbaImage::from_pixel(64, 64, Rgba([40, 200, 220, 255]));
        assert!((accent_of(&img).0 - 188.0).abs() < 8.0, "{:?}", accent_of(&img));
        assert_eq!(accent_of(&RgbaImage::from_pixel(64, 64, Rgba([90, 90, 90, 255]))).0, 145.0);
        for y in 0..16 { for x in 32..64 { img.put_pixel(x, y, Rgba([0, 0, 0, 0])); } } // no hat over it
        img.put_pixel(24 + 1, 8 + 1, Rgba([255, 0, 0, 255])); // the back of the head
        let back = flat(&img, true, false);
        assert_eq!(back.dimensions(), (16, 32));
        assert_eq!(*back.get_pixel(4 + 1, 1), Rgba([255, 0, 0, 255]));
        assert_eq!(dress_bunny(&img).dimensions(), (64, 32));
        let mut png = Vec::new();
        RgbaImage::from_pixel(64, 32, Rgba([1, 2, 3, 255])).write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).unwrap();
        assert!(decode(&png).unwrap().legacy);
    }
}
