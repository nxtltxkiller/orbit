// What you stand on: snowy (or grassy) blocks, a spruce with lights and a few presents in winter. Real boxes with little
// pixel textures made here, drawn by the painter that draws you (skin.rs), at the same scale: one block = 16 skin pixels.
use crate::kit::*;
use crate::skin::{Painter3, Xf, std_uv};
use eframe::egui::{self, Color32, Rect, TextureHandle, vec2};

const T: u32 = 16;
/// 8 x 2 tiles of 16 px: snow, snowy dirt side, dirt, leaves, log, present, its lid, light | grass, grassy side, leaves with snow, second present, its lid
fn atlas() -> egui::ColorImage {
    let mut img = egui::ColorImage::filled([128, 32], Color32::TRANSPARENT);
    let mut put = |tx: u32, ty: u32, f: &dyn Fn(u32, u32, f32) -> Color32| for y in 0..T { for x in 0..T {
        let n = hash(tx * 971 + ty * 337 + y * 31 + x * 7 + (x * y) % 13); // the same speckle every start
        img[((tx * T + x) as usize, (ty * T + y) as usize)] = f(x, y, n);
    } };
    let c = |r: f32, g: f32, b: f32, k: f32| Color32::from_rgb((r * k).min(255.0) as u8, (g * k).min(255.0) as u8, (b * k).min(255.0) as u8);
    let snow = move |n: f32| c(236.0, 243.0, 250.0, 0.95 + n * 0.07);
    let dirt = move |n: f32| c(124.0, 88.0, 62.0, if n > 0.82 { 1.22 } else { 0.80 + n * 0.32 });
    let leaf = move |n: f32| c(46.0, 86.0, 62.0, if n < 0.16 { 0.62 } else { 0.84 + n * 0.42 });
    let grass = move |n: f32| c(106.0, 158.0, 74.0, 0.82 + n * 0.32);
    let edge = |x: u32| 3 + (hash(x * 53 + 5) * 3.0) as u32; // how far snow or grass hangs over the side, column by column
    put(0, 0, &|_, _, n| snow(n));
    put(1, 0, &|x, y, n| if y < edge(x) { snow(n) } else { dirt(n) });
    put(2, 0, &|_, _, n| dirt(n));
    put(3, 0, &|_, _, n| leaf(n));
    put(4, 0, &|x, _, n| c(88.0, 62.0, 40.0, if x % 4 == 0 { 0.7 } else { 0.86 + n * 0.25 }));
    let gift = |paper: (f32, f32, f32), ribbon: (f32, f32, f32), lid: bool| move |x: u32, y: u32, n: f32| {
        let on = (7..9).contains(&x) || lid && (7..9).contains(&y);
        let q = if on { ribbon } else { paper };
        c(q.0, q.1, q.2, 0.92 + n * 0.12)
    };
    put(5, 0, &gift((236.0, 196.0, 104.0), (250.0, 246.0, 236.0), false));
    put(6, 0, &gift((236.0, 196.0, 104.0), (250.0, 246.0, 236.0), true));
    put(7, 0, &|_, _, _| Color32::from_rgb(255, 214, 130));
    put(0, 1, &|_, _, n| grass(n));
    put(1, 1, &|x, y, n| if y < edge(x) { grass(n) } else { dirt(n) });
    put(2, 1, &|_, _, n| if n > 0.30 { snow(n) } else { leaf(n) });
    put(3, 1, &gift((74.0, 122.0, 150.0), (240.0, 232.0, 214.0), false));
    put(4, 1, &gift((74.0, 122.0, 150.0), (240.0, 232.0, 214.0), true));
    img
}

type Uv = Option<(f32, f32, f32, f32)>;
/// Faces of a box: `side` all around, `top` above; w x h x d skin pixels show that many texture pixels.
fn faces(side: (u32, u32), top: (u32, u32), w: f32, h: f32, d: f32) -> [Uv; 6] {
    let at = |t: (u32, u32), w: f32, h: f32| Some(((t.0 * T) as f32, (t.1 * T) as f32, w.min(16.0), h.min(16.0)));
    let mut u = std_uv(0.0, 0.0, w, h, d);
    u[0] = at(side, w, h); u[1] = u[0]; u[2] = at(side, d, h); u[3] = u[2]; u[4] = at(top, w, d); u[5] = None;
    u
}

/// `model` = the rect the player is drawn in (his feet are at its bottom).
pub(super) fn paint(p: &egui::Painter, tex: &TextureHandle, model: Rect, winter: bool, t: f32, motion: bool) {
    let mut p3 = Painter3::new(model, -0.55, 0.1);
    let (side, top) = if winter { ((1, 0), (0, 0)) } else { ((1, 1), (0, 1)) };
    for (x, z, y) in [(-1, -1, 0), (0, -1, 0), (1, -1, 0), (2, -1, 0), (3, -1, -8), (-1, 0, -8), (0, 0, 0), (1, 0, 0), (2, 0, 0)] {
        p3.add_box(&Xf::tr(x as f32 * 16.0, y as f32 - 8.0, z as f32 * 16.0), [16.0; 3], 0.0, faces(side, top, 16.0, 16.0, 16.0), (128.0, 32.0), tex.id(), 0.0, None);
        // the painter lights faces from the front; the sky lights the top
        p3.add_box(&Xf::tr(x as f32 * 16.0, y as f32 - 8.0, z as f32 * 16.0), [16.0; 3], 0.01, [None, None, None, None, faces(side, top, 16.0, 16.0, 16.0)[4], None], (128.0, 32.0), tex.id(), 0.01, Some(if winter { 0.30 } else { 0.18 }));
    }
    let mut cube = |x: f32, y: f32, z: f32, (w, h, d): (f32, f32, f32), side, top, glow| p3.add_box(&Xf::tr(x, y + h / 2.0, z), [w, h, d], 0.0, faces(side, top, w, h, d), (128.0, 32.0), tex.id(), 0.0, glow);
    if winter {
        let (tx, tz) = (21.0, -13.0);
        let s = 0.69; // of a real sapling's size: the whole tree stays in the window
        cube(tx, 0.0, tz, (2.4, 4.0, 2.4), (4, 0), (4, 0), None);
        // wide, narrow, wide, narrow, as a spruce grows; snow lies on the wide ones
        let layers = [(4.0, 15.0, 3.0), (7.0, 11.0, 2.0), (9.0, 14.0, 3.0), (12.0, 9.0, 2.0), (14.0, 11.0, 3.0), (17.0, 7.0, 2.0), (19.0, 8.0, 3.0), (22.0, 4.0, 2.0), (24.0, 4.5, 2.5), (26.5, 2.0, 2.0)].map(|(y, w, h)| (y * s, w * s, h * s));
        for (i, (y, w, h)) in layers.into_iter().enumerate() { cube(tx, y, tz, (w, h, w), (3, 0), if i % 2 == 0 { (2, 1) } else { (3, 0) }, None); }
        cube(tx, 28.5 * s, tz, (1.6, 1.6, 1.6), (7, 0), (7, 0), None);
        // lights on the two faces you see, one after another
        for k in 0..13u32 {
            let (y, w, h) = layers[(k as usize % 5) * 2];
            let along = (hash(k * 91 + 3) - 0.5) * (w - 2.0);
            let front = k % 2 == 0;
            let tw = if motion { 0.55 + 0.45 * (t * 1.6 + k as f32 * 2.1).sin() } else { 0.8 };
            let (dx, dz) = if front { (along, w / 2.0 + 0.3) } else { (w / 2.0 + 0.3, along) };
            cube(tx + dx, y + 0.3 + hash(k * 17) * (h - 1.4), tz + dz, (1.0, 1.0, 1.0), (7, 0), (7, 0), None);
            cube(tx + dx, y - 0.2 + hash(k * 17) * (h - 1.4), tz + dz, (1.6, 1.6, 1.6), (7, 0), (7, 0), Some(0.34 * tw));
        }
        for (x, z, s, a, b) in [(17.5, -4.0, 4.6, (5, 0), (6, 0)), (24.0, -2.0, 3.6, (3, 1), (4, 1)), (29.5, -9.0, 4.0, (5, 0), (6, 0))] {
            // the whole wrapping on each face, however small the box
            let t16 = |t: (u32, u32)| Some(((t.0 * T) as f32, (t.1 * T) as f32, 16.0, 16.0));
            p3.add_box(&Xf::tr(x, s * 0.4, z), [s, s * 0.8, s], 0.0, [t16(a), None, t16(a), t16(a), t16(b), None], (128.0, 32.0), tex.id(), 0.0, None);
        }
    }
    for m in p3.finish() { p.add(m); }
    // where the light doesn't reach, under your feet
    let k = model.height() / 34.0;
    p.add(egui::Shape::ellipse_filled(model.center_bottom() - vec2(0.0, k * 0.4), vec2(k * 7.5, k * 1.0), Color32::from_black_alpha(70)));
}

pub(super) fn texture(ctx: &egui::Context) -> TextureHandle { ctx.load_texture("play-scene", atlas(), egui::TextureOptions::NEAREST) }

#[cfg(test)]
mod tests {
    #[test]
    fn atlas_has_every_tile() {
        let a = super::atlas();
        for (x, y) in [(0, 0), (1, 0), (2, 0), (3, 0), (4, 0), (5, 0), (6, 0), (7, 0), (0, 1), (1, 1), (2, 1), (3, 1), (4, 1)] { assert_eq!(a[(x * 16 + 15, y * 16 + 15)].a(), 255, "{x},{y}"); }
    }
}
