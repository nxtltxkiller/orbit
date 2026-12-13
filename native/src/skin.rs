// A 3D Minecraft player drawn from a 64x64 skin: boxes -> transformed faces -> back-face cull (screen winding) ->
// one depth sort across every texture (skin, cape, cape glow, pet) -> textured egui meshes.
// Units are skin pixels, feet at y=0, front faces +Z (the viewer), player's right arm at -X.
#![allow(dead_code)]
use eframe::egui::{Color32, Mesh, Pos2, Rect, TextureId, pos2};

type V3 = [f32; 3];

/// Affine transform: m * p + t.
#[derive(Clone, Copy)]
pub struct Xf { m: [[f32; 3]; 3], t: V3 }
impl Xf {
    pub const ID: Xf = Xf { m: [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]], t: [0.0; 3] };
    pub fn tr(x: f32, y: f32, z: f32) -> Xf { Xf { t: [x, y, z], ..Xf::ID } }
    pub fn scale(s: f32) -> Xf { Xf { m: [[s, 0.0, 0.0], [0.0, s, 0.0], [0.0, 0.0, s]], t: [0.0; 3] } }
    pub fn rx(a: f32) -> Xf { let (s, c) = a.sin_cos(); Xf { m: [[1.0, 0.0, 0.0], [0.0, c, -s], [0.0, s, c]], t: [0.0; 3] } }
    pub fn ry(a: f32) -> Xf { let (s, c) = a.sin_cos(); Xf { m: [[c, 0.0, s], [0.0, 1.0, 0.0], [-s, 0.0, c]], t: [0.0; 3] } }
    pub fn rz(a: f32) -> Xf { let (s, c) = a.sin_cos(); Xf { m: [[c, -s, 0.0], [s, c, 0.0], [0.0, 0.0, 1.0]], t: [0.0; 3] } }
    pub fn apply(&self, p: V3) -> V3 {
        let m = &self.m;
        [m[0][0] * p[0] + m[0][1] * p[1] + m[0][2] * p[2] + self.t[0],
         m[1][0] * p[0] + m[1][1] * p[1] + m[1][2] * p[2] + self.t[1],
         m[2][0] * p[0] + m[2][1] * p[1] + m[2][2] * p[2] + self.t[2]]
    }
    /// self ∘ o (apply o first).
    pub fn then(&self, o: &Xf) -> Xf {
        let mut m = [[0.0; 3]; 3];
        for i in 0..3 { for j in 0..3 { m[i][j] = (0..3).map(|k| self.m[i][k] * o.m[k][j]).sum(); } }
        Xf { m, t: self.apply(o.t) }
    }
}
fn chain(xs: &[Xf]) -> Xf { xs.iter().fold(Xf::ID, |a, b| a.then(b)) }

/// Standard Minecraft box UVs (u, v, w, h) in texture pixels: front, back, right(-x), left(+x), top, bottom.
pub fn std_uv(u: f32, v: f32, w: f32, h: f32, d: f32) -> [Option<(f32, f32, f32, f32)>; 6] {
    [Some((u + d, v + d, w, h)), Some((u + 2.0 * d + w, v + d, w, h)), Some((u, v + d, d, h)), Some((u + d + w, v + d, d, h)), Some((u + d, v, w, d)), Some((u + d + w, v, w, d))]
}

struct Quad { depth: f32, pts: [Pos2; 4], uv: [Pos2; 4], tex: TextureId, col: Color32 }

/// Collects faces of every box, then sorts and emits them.
pub struct Painter3 { quads: Vec<Quad>, view: Xf, origin: Pos2, scale: f32 }
impl Painter3 {
    pub fn new(rect: Rect, yaw: f32, pitch: f32) -> Self {
        Painter3 { quads: Vec::new(), view: chain(&[Xf::rx(pitch), Xf::ry(yaw), Xf::tr(0.0, -16.0, 0.0)]), origin: pos2(rect.center().x, rect.bottom()), scale: rect.height() / 34.0 }
    }
    fn project(&self, q: V3) -> Pos2 {
        let f = 90.0 / (90.0 - q[2]).max(20.0); // mild perspective
        pos2(self.origin.x + q[0] * self.scale * f, self.origin.y - (q[1] + 16.0) * self.scale * f)
    }
    /// A box of `size` centred on xf's origin. uvs in texture pixels of a `tex_wh` texture. `glow`: additive tint.
    pub fn add_box(&mut self, xf: &Xf, size: V3, inflate: f32, uvs: [Option<(f32, f32, f32, f32)>; 6], tex_wh: (f32, f32), tex: TextureId, bias: f32, glow: Option<f32>) {
        let (x, y, z) = (size[0] / 2.0 + inflate, size[1] / 2.0 + inflate, size[2] / 2.0 + inflate);
        let corners: [[V3; 4]; 6] = [
            [[-x, y, z], [x, y, z], [x, -y, z], [-x, -y, z]],     // front
            [[x, y, -z], [-x, y, -z], [-x, -y, -z], [x, -y, -z]], // back
            [[-x, y, -z], [-x, y, z], [-x, -y, z], [-x, -y, -z]], // right side (-x)
            [[x, y, z], [x, y, -z], [x, -y, -z], [x, -y, z]],     // left side (+x)
            [[-x, y, -z], [x, y, -z], [x, y, z], [-x, y, z]],     // top
            [[-x, -y, z], [x, -y, z], [x, -y, -z], [-x, -y, -z]], // bottom
        ];
        let full = self.view.then(xf);
        for (f, uv) in uvs.iter().enumerate() {
            let Some((u, v, w, h)) = *uv else { continue };
            let wv: Vec<V3> = corners[f].iter().map(|c| full.apply(*c)).collect();
            let p: Vec<Pos2> = wv.iter().map(|q| self.project(*q)).collect();
            let cross = (p[1].x - p[0].x) * (p[2].y - p[0].y) - (p[1].y - p[0].y) * (p[2].x - p[0].x);
            if cross <= 0.01 { continue; }
            // light from the viewer, top faces a little brighter
            let (a, b) = ([wv[1][0] - wv[0][0], wv[1][1] - wv[0][1], wv[1][2] - wv[0][2]], [wv[3][0] - wv[0][0], wv[3][1] - wv[0][1], wv[3][2] - wv[0][2]]);
            let n = [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
            let len = (n[0] * n[0] + n[1] * n[1] + n[2] * n[2]).sqrt().max(1e-6);
            let nz = (-n[2] / len).clamp(0.0, 1.0);
            let ny = -n[1] / len;
            let shade = (0.62 + 0.38 * nz * if ny > 0.5 { 1.08 } else { 1.0 }).min(1.0);
            let col = match glow {
                Some(g) => { let c = (255.0 * g.clamp(0.0, 1.0)) as u8; Color32::from_rgba_premultiplied(c, c, c, 0) } // additive
                None => { let c = (255.0 * shade) as u8; Color32::from_rgb(c, c, c) }
            };
            let depth = wv.iter().map(|w| w[2]).sum::<f32>() / 4.0 + inflate * 0.5 + bias;
            let (tw, th) = tex_wh;
            let uvp = [pos2(u / tw, v / th), pos2((u + w) / tw, v / th), pos2((u + w) / tw, (v + h) / th), pos2(u / tw, (v + h) / th)];
            self.quads.push(Quad { depth, pts: [p[0], p[1], p[2], p[3]], uv: uvp, tex, col });
        }
    }
    /// Back to front; a new mesh whenever the texture changes.
    pub fn finish(mut self) -> Vec<Mesh> {
        self.quads.sort_by(|a, b| a.depth.partial_cmp(&b.depth).unwrap_or(std::cmp::Ordering::Equal));
        let mut out: Vec<Mesh> = Vec::new();
        for q in self.quads {
            if out.last().is_none_or(|m| m.texture_id != q.tex) { out.push(Mesh::with_texture(q.tex)); }
            let m = out.last_mut().unwrap();
            let i = m.vertices.len() as u32;
            for k in 0..4 { m.vertices.push(eframe::egui::epaint::Vertex { pos: q.pts[k], uv: q.uv[k], color: q.col }); }
            m.indices.extend([i, i + 1, i + 2, i, i + 2, i + 3]);
        }
        out
    }
}

pub struct Pose { pub yaw: f32, pub pitch: f32, pub head_yaw: f32, pub head_pitch: f32, pub swing: f32, pub breathe: f32 }

/// A cape on the back: 16 hinged strips (one texture row each), like Orbit draws it in game.
pub struct CapeDraw { pub tex: TextureId, pub glow: Option<(TextureId, f32)>, pub angle: f32, pub wave: [f32; 16] }
/// The shoulder bunny (or the chick): a 64x32-layout texture, seat, idle bob and emote motion.
pub struct PetDraw { pub tex: TextureId, pub duck: bool, pub head: bool, pub lift: f32, pub rot: V3, pub paw: f32 }

/// Everything about one frame of the player.
pub struct Rig {
    pub slim: bool, pub legacy: bool, pub layer: bool,
    pub yaw: f32, pub pitch: f32, pub head_yaw: f32, pub head_pitch: f32, pub breathe: f32,
    /// (x, z) rotations at the shoulder / hip: right arm, left arm, right leg, left leg
    pub limbs: [(f32, f32); 4],
    /// whole-body flip around its middle (backflip emote) and lift, in skin pixels
    pub flip: f32, pub lift: f32,
    pub cape: Option<CapeDraw>,
    pub pet: Option<PetDraw>,
}
impl Rig {
    pub fn still(slim: bool) -> Rig {
        Rig { slim, legacy: false, layer: true, yaw: 0.0, pitch: 0.1, head_yaw: 0.0, head_pitch: 0.0, breathe: 0.0, limbs: [(0.0, 0.0); 4], flip: 0.0, lift: 0.0, cape: None, pet: None }
    }
}

// Minecraft's rabbit (64x32 texture): uv, box [x, y, z, w, h, d] in model space (y down, facing -z), pivot, [rx, ry], children.
struct PetPart { uv: (f32, f32), bx: [f32; 6], pivot: V3, rot: (f32, f32), kids: &'static [PetPart], paw: bool }
const fn pp(uv: (f32, f32), bx: [f32; 6], pivot: V3, rot: (f32, f32), kids: &'static [PetPart]) -> PetPart { PetPart { uv, bx, pivot, rot, kids, paw: false } }
const RABBIT: &[PetPart] = &[
    pp((30.0, 15.0), [-1.0, 0.0, 0.0, 2.0, 4.0, 5.0], [3.0, 17.5, 3.7], (-0.3665, 0.0), &[pp((26.0, 24.0), [-1.0, 5.5, -3.7, 2.0, 1.0, 7.0], [0.0; 3], (0.3665, 0.0), &[])]),
    pp((16.0, 15.0), [-1.0, 0.0, 0.0, 2.0, 4.0, 5.0], [-3.0, 17.5, 3.7], (-0.3665, 0.0), &[pp((8.0, 24.0), [-1.0, 5.5, -3.7, 2.0, 1.0, 7.0], [0.0; 3], (0.3665, 0.0), &[])]),
    pp((0.0, 0.0), [-3.0, -2.0, -10.0, 6.0, 5.0, 10.0], [0.0, 19.0, 8.0], (-0.349, 0.0), &[]),
    pp((8.0, 15.0), [-1.0, 0.0, -1.0, 2.0, 7.0, 2.0], [3.0, 17.0, -1.0], (-0.192, 0.0), &[]),
    PetPart { uv: (0.0, 15.0), bx: [-1.0, 0.0, -1.0, 2.0, 7.0, 2.0], pivot: [-3.0, 17.0, -1.0], rot: (-0.192, 0.0), kids: &[], paw: true },
    pp((32.0, 0.0), [-2.5, -4.0, -5.0, 5.0, 4.0, 5.0], [0.0, 16.0, -1.0], (0.0, 0.0), &[
        pp((52.0, 0.0), [-2.5, -9.0, -1.0, 2.0, 5.0, 1.0], [0.0; 3], (0.0, -0.2618), &[]),
        pp((58.0, 0.0), [0.5, -9.0, -1.0, 2.0, 5.0, 1.0], [0.0; 3], (0.0, 0.2618), &[]),
        pp((32.0, 9.0), [-0.5, -2.5, -5.5, 1.0, 1.0, 1.0], [0.0; 3], (0.0, 0.0), &[]),
    ]),
    pp((52.0, 6.0), [-1.5, -1.5, 0.0, 3.0, 3.0, 2.0], [0.0, 20.0, 7.0], (-0.349, 0.0), &[]),
];
// The baby chicken (same boxes as CHICK in Pets.java / scene.js).
const CHICK: &[PetPart] = &[
    pp((0.0, 0.0), [-2.0, 18.0, -2.0, 4.0, 4.0, 4.0], [0.0; 3], (0.0, 0.0), &[]),
    pp((0.0, 8.0), [-1.0, 20.0, -3.0, 2.0, 1.0, 1.0], [0.0; 3], (0.0, 0.0), &[]),
    pp((8.0, 8.0), [-1.25, 22.0, 0.0, 0.5, 2.0, 0.5], [0.0; 3], (0.0, 0.0), &[]),
    pp((8.0, 8.0), [0.75, 22.0, 0.0, 0.5, 2.0, 0.5], [0.0; 3], (0.0, 0.0), &[]),
    pp((12.0, 8.0), [-1.75, 23.7, -1.2, 1.5, 0.3, 1.7], [0.0; 3], (0.0, 0.0), &[]),
    pp((12.0, 8.0), [0.25, 23.7, -1.2, 1.5, 0.3, 1.7], [0.0; 3], (0.0, 0.0), &[]),
    PetPart { uv: (16.0, 0.0), bx: [-2.5, 19.5, -1.0, 0.5, 2.0, 2.5], pivot: [0.0; 3], rot: (0.0, 0.0), kids: &[], paw: true },
    pp((16.0, 0.0), [2.0, 19.5, -1.0, 0.5, 2.0, 2.5], [0.0; 3], (0.0, 0.0), &[]),
];

fn pet_parts(p3: &mut Painter3, base: &Xf, parent: &Xf, parts: &[PetPart], pet: &PetDraw) {
    let c = Xf::rx(std::f32::consts::PI); // model space (y down, facing -z) <-> ours
    for p in parts {
        let paw = if p.paw { Xf::rx(-pet.paw) } else { Xf::ID };
        let here = parent.then(&chain(&[Xf::tr(p.pivot[0], p.pivot[1], p.pivot[2]), Xf::ry(p.rot.1), Xf::rx(p.rot.0), paw]));
        let [x, y, z, w, h, d] = p.bx;
        let xf = chain(&[*base, c, here, Xf::tr(x + w / 2.0, y + h / 2.0, z + d / 2.0), c]);
        p3.add_box(&xf, [w, h, d], 0.0, std_uv(p.uv.0, p.uv.1, w, h, d), (64.0, 32.0), pet.tex, 0.0, None);
        pet_parts(p3, base, &here, p.kids, pet);
    }
}

/// The whole player with cape and pet, as meshes to paint in order.
pub fn draw(skin: TextureId, rect: Rect, rig: &Rig) -> Vec<Mesh> {
    let mut p3 = Painter3::new(rect, rig.yaw, rig.pitch);
    let aw = if rig.slim { 3.0 } else { 4.0 };
    let ax = 4.0 + aw / 2.0;
    let br = rig.breathe;
    // the body: lift, then a flip around its middle (y = 16)
    let body = chain(&[Xf::tr(0.0, rig.lift, 0.0), Xf::tr(0.0, 16.0, 0.0), Xf::rx(rig.flip), Xf::tr(0.0, -16.0, 0.0)]);
    let (la, ll) = if rig.legacy { ((40.0, 16.0), (0.0, 16.0)) } else { ((32.0, 48.0), (16.0, 48.0)) };
    // (uv, overlay uv, size, pivot, offset from pivot to centre, limb rotation, breathes)
    let limb = |i: usize| Xf::rz(rig.limbs[i].1).then(&Xf::rx(rig.limbs[i].0));
    let parts: [((f32, f32), (f32, f32), V3, V3, Xf, f32); 5] = [
        ((0.0, 16.0), (0.0, 32.0), [4.0, 12.0, 4.0], [-2.0, 12.0, 0.0], limb(2), 0.0),
        (ll, (0.0, 48.0), [4.0, 12.0, 4.0], [2.0, 12.0, 0.0], limb(3), 0.0),
        ((16.0, 16.0), (16.0, 32.0), [8.0, 12.0, 4.0], [0.0, 24.0, 0.0], Xf::ID, br),
        ((40.0, 16.0), (40.0, 32.0), [aw, 12.0, 4.0], [-ax, 22.0, 0.0], limb(0), br),
        (la, (48.0, 48.0), [aw, 12.0, 4.0], [ax, 22.0, 0.0], limb(1), br),
    ];
    for (uv, ov, size, pivot, rot, lift) in parts {
        let centre_off = if pivot[1] == 22.0 { -4.0 } else { -6.0 };
        let xf = chain(&[body, Xf::tr(pivot[0], pivot[1] + lift, pivot[2]), rot, Xf::tr(0.0, centre_off, 0.0)]);
        p3.add_box(&xf, size, 0.0, std_uv(uv.0, uv.1, size[0], size[1], size[2]), (64.0, 64.0), skin, 0.0, None);
        if rig.layer && !rig.legacy { p3.add_box(&xf, size, 0.25, std_uv(ov.0, ov.1, size[0], size[1], size[2]), (64.0, 64.0), skin, 0.0, None); }
    }
    let head = chain(&[body, Xf::tr(0.0, 24.0 + br, 0.0), Xf::ry(rig.head_yaw), Xf::rx(rig.head_pitch), Xf::tr(0.0, 4.0, 0.0)]);
    p3.add_box(&head, [8.0; 3], 0.0, std_uv(0.0, 0.0, 8.0, 8.0, 8.0), (64.0, 64.0), skin, 0.0, None);
    if rig.layer { p3.add_box(&head, [8.0; 3], 0.5, std_uv(32.0, 0.0, 8.0, 8.0, 8.0), (64.0, 64.0), skin, 0.0, None); }

    if let Some(c) = &rig.cape {
        // hinged from the top of the back; positive angles swing the bottom away from the body
        let (mut y, mut z, mut a) = (0.0f32, 0.0f32, c.angle);
        for i in 0..16 {
            a += c.wave[i];
            let xf = chain(&[body, Xf::tr(0.0, 24.0 + br + y, -2.0 + z), Xf::rx(a), Xf::tr(0.0, -0.5, -0.55)]);
            let r = 1.0 + i as f32;
            // outer side (seen from behind) is the texture's front rectangle, so front/back and the sides swap
            let uvs = [Some((12.0, r, 10.0, 1.0)), Some((1.0, r, 10.0, 1.0)), Some((11.0, r, 1.0, 1.0)), Some((0.0, r, 1.0, 1.0)),
                if i == 0 { Some((1.0, 0.0, 10.0, 1.0)) } else { None }, if i == 15 { Some((11.0, 0.0, 10.0, 1.0)) } else { None }];
            p3.add_box(&xf, [10.0, 1.06, 1.0], 0.0, uvs, (64.0, 32.0), c.tex, 0.0, None);
            if let Some((g, k)) = c.glow {
                p3.add_box(&xf, [10.0, 1.06, 1.0], 0.0, [None, Some((1.0, r, 10.0, 1.0)), None, None, None, None], (64.0, 32.0), g, 0.02, Some(k));
            }
            y -= a.cos();
            z -= a.sin();
        }
    }

    if let Some(pet) = &rig.pet {
        let (seat, b) = if pet.head { ([0.0, 32.0 + br, 0.0], 0.65) } else { ([7.0, 24.0 + br, 0.5], 0.8) };
        let b = if pet.duck { 1.3 } else { b };
        let base = chain(&[body, Xf::tr(seat[0], seat[1] + pet.lift * b, seat[2]), Xf::scale(b),
            Xf::tr(0.0, 3.0, 0.0), Xf::ry(pet.rot[1]), Xf::rx(pet.rot[0]), Xf::rz(pet.rot[2]), Xf::tr(0.0, -3.0, 0.0), Xf::tr(0.0, 24.0, 0.0)]);
        pet_parts(&mut p3, &base, &Xf::ID, if pet.duck { CHICK } else { RABBIT }, pet);
    }
    p3.finish()
}

/// Mesh of the whole player (skin only), centred horizontally on `rect`, feet on its bottom edge.
pub fn mesh(tex: TextureId, rect: Rect, slim: bool, legacy: bool, pose: &Pose) -> Mesh {
    let s = pose.swing;
    let rig = Rig {
        slim, legacy, layer: true, yaw: pose.yaw, pitch: pose.pitch, head_yaw: pose.head_yaw, head_pitch: pose.head_pitch, breathe: pose.breathe,
        limbs: [(-s * 0.8, 0.0), (s * 0.8, 0.0), (s, 0.0), (-s, 0.0)], flip: 0.0, lift: 0.0, cape: None, pet: None,
    };
    draw(tex, rect, &rig).into_iter().next().unwrap_or_else(|| Mesh::with_texture(tex))
}

/// The 8x8 face (plus hat) as RGBA, for the avatar chip.
pub fn face(rgba: &image::RgbaImage) -> image::RgbaImage {
    let mut out = image::RgbaImage::new(8, 8);
    for y in 0..8 { for x in 0..8 {
        let base = *rgba.get_pixel(8 + x, 8 + y);
        let hat = if rgba.height() >= 64 || rgba.width() >= 48 { *rgba.get_pixel(40 + x, 8 + y) } else { image::Rgba([0, 0, 0, 0]) };
        let a = hat[3] as f32 / 255.0;
        let mix = |i: usize| (base[i] as f32 * (1.0 - a) + hat[i] as f32 * a) as u8;
        out.put_pixel(x, y, image::Rgba([mix(0), mix(1), mix(2), 255]));
    } }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use eframe::egui::{TextureId, pos2, Rect};
    #[test]
    fn front_faces_only() {
        // a still player seen from the front: 6 boxes x 3 visible faces at most, never the backs
        let r = Rect::from_min_max(pos2(0.0, 0.0), pos2(100.0, 340.0));
        let mut rig = Rig::still(false);
        rig.pitch = 0.0;
        rig.layer = false;
        let n: usize = draw(TextureId::Managed(1), r, &rig).iter().map(|m| m.vertices.len() / 4).sum();
        assert!(n >= 6 && n <= 18, "{n}");
        // the head's front face is the biggest thing at the top, centred
        let m = mesh(TextureId::Managed(1), r, false, false, &Pose { yaw: 0.0, pitch: 0.0, head_yaw: 0.0, head_pitch: 0.0, swing: 0.0, breathe: 0.0 });
        assert!(m.vertices.iter().all(|v| v.pos.x > -35.0 && v.pos.x < 135.0));
    }
    #[test]
    fn xf_compose() {
        let a = Xf::tr(1.0, 0.0, 0.0).then(&Xf::rz(std::f32::consts::FRAC_PI_2));
        let p = a.apply([1.0, 0.0, 0.0]);
        assert!((p[0] - 1.0).abs() < 1e-5 && (p[1] - 1.0).abs() < 1e-5);
    }
}
