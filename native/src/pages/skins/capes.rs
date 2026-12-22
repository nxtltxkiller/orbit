// Orbit capes (port of src/capes.js): Orbit's own capes ride inside the player's skin, in the 8x8 corner at 0,0
// Minecraft never draws, and Orbit's in-game agent reads them back. Rare capes (and the shoulder bunny) carry an
// Ed25519 signature from the Orbit owner's key over the player's UUID.
use base64::Engine;
use eframe::egui::{self, Color32, ColorImage, TextureHandle};
use ed25519_dalek::{Signature, Signer, SigningKey, Verifier, VerifyingKey};
use serde_json::Value;
use std::path::PathBuf;
use std::sync::Arc;

#[derive(Clone, Debug)]
pub struct Cape { pub id: String, pub name: String, pub rare: bool, pub pack: bool, pub unlocked: bool }

pub const BUNNY: &str = "bunny";
const BUNNY_CODE: u8 = 200;
/// The bunny's looks, in marker order (only ever append; must match VARIANTS in Pets.java).
pub const PET_VARIANTS: [(&str, &str); 6] = [("snow", "Snow"), ("storm", "Storm"), ("trapper", "Trapper"), ("midnight", "Midnight"), ("skin", "My skin"), ("chick", "Baby chicken")];
// The Orbit owner's public key (SPKI DER, Ed25519): the last 32 bytes are the key.
const PUBLIC_KEY: &str = "MCowBQYDK2VwAyEAOGacD3fcCUNiqyjeKubmV6OBWH25Z4c36zVxAJGqt34=";
// Winter calendar capes: owned only once earned (~/.orbit/winter.properties, same list as src/winter.js CAL).
const WINTER: [&str; 11] = ["pack-xmas-snowflake", "pack-xmas-candycane", "pack-xmas-ornament", "pack-xmas-wreath", "pack-xmas-gingerbread", "pack-xmas-village",
    "pack-xmas-sleigh", "pack-xmas-tree", "pack-xmas-northstar", "pack-xmas-newyear", "jobapp"];

/// Orbit's assets folder: next to the exe, the installed Orbit, or the source tree.
pub fn assets() -> PathBuf {
    let home = PathBuf::from(std::env::var("USERPROFILE").unwrap_or_default());
    let exe = std::env::current_exe().ok().and_then(|p| p.parent().map(|d| d.to_path_buf())).unwrap_or_default();
    let local = std::env::var("LOCALAPPDATA").map(PathBuf::from).unwrap_or_default();
    std::env::var("ORBIT_ASSETS").ok().map(PathBuf::from).into_iter()
        .chain([exe.join("assets"), exe.join("..\\assets"), local.join("Programs\\Orbit\\resources\\app\\assets"), home.join("Downloads\\orbit\\assets")])
        .find(|p| p.join("capes").is_dir()).unwrap_or_else(|| home.join("Downloads\\orbit\\assets"))
}
pub fn cape_dir() -> PathBuf { assets().join("capes") }
fn own(file: &str) -> PathBuf { PathBuf::from(std::env::var("USERPROFILE").unwrap_or_default()).join(".orbit\\instance\\config\\orbit\\capes").join(file) }
/// A cape's picture: the user's own (config/orbit/capes, only seen on this PC; Capes.java does the same) before Orbit's.
pub fn open(file: &str) -> Option<image::RgbaImage> {
    let own = own(file);
    image::open(if own.is_file() { own } else { cape_dir().join(file) }).ok().map(|i| i.to_rgba8())
}
/// Milliseconds a frame stays (Capes.java FRAME_MS).
pub fn frame_ms(id: &str) -> u64 { if id == "jobapp" { 260 } else { 50 } }
/// The front of every frame of a moving cape, and how much it shines: `<id>.live.jpg`, frames one under the other, and
/// `<id>.glow.jpg`, half as big, in grey (see Capes.java, scripts/capes/README.md).
pub fn faces(id: &str) -> Vec<(ColorImage, Option<ColorImage>)> {
    let Some(s) = open(&format!("{id}.live.jpg")) else { return vec![] };
    let (w, h) = (s.width(), s.width() * 16 / 10);
    let g = open(&format!("{id}.glow.jpg"));
    (0..s.height() / h.max(1)).map(|f| {
        let all = || (f * h..(f + 1) * h).flat_map(|y| (0..w).map(move |x| (x, y)));
        let img = |px: Vec<Color32>| ColorImage::new([w as usize, h as usize], px);
        let glow = g.as_ref().map(|g| img(all().map(|(x, y)| { let (p, k) = (s.get_pixel(x, y), g.get_pixel(x / 2, y / 2)[0].saturating_sub(6)); Color32::from_rgba_unmultiplied(p[0], p[1], p[2], k) }).collect()));
        (img(all().map(|(x, y)| { let p = s.get_pixel(x, y); Color32::from_rgb(p[0], p[1], p[2]) }).collect()), glow)
    }).collect()
}

/// A cape read from disk (any thread), then on the 3D model: one texture, the front of the frame that is due copied in.
pub struct Art { still: ColorImage, faces: Vec<(Arc<ColorImage>, Option<Arc<ColorImage>>)>, ms: u64 }
impl Art {
    pub fn read(id: &str) -> Option<Art> {
        let s = open(&format!("{id}.jpg"))?;
        Some(Art { still: ColorImage::from_rgba_unmultiplied([s.width() as usize, s.height() as usize], s.as_raw()), ms: frame_ms(id), faces: faces(id).into_iter().map(|(a, b)| (Arc::new(a), b.map(Arc::new))).collect() })
    }
}
pub struct Worn { tex: TextureHandle, glow: Option<TextureHandle>, art: Art, last: usize }
impl Worn {
    pub fn new(ctx: &egui::Context, name: &str, mut art: Art) -> Worn {
        let size = art.still.resolution();
        let tex = ctx.load_texture(name, std::mem::replace(&mut art.still, ColorImage::filled([1, 1], Color32::TRANSPARENT)), if size[0] <= 64 { egui::TextureOptions::NEAREST } else { egui::TextureOptions::LINEAR });
        let glow = art.faces.first().is_some_and(|f| f.1.is_some()).then(|| ctx.load_texture(format!("{name}-glow"), ColorImage::filled(size, Color32::TRANSPARENT), egui::TextureOptions::LINEAR));
        Worn { tex, glow, art, last: usize::MAX }
    }
    /// The textures to draw now; asks for the next frame's repaint.
    pub fn now(&mut self, ctx: &egui::Context, t: f64, motion: bool) -> (egui::TextureId, Option<egui::TextureId>) {
        let n = self.art.faces.len();
        if n > 0 {
            let f = if motion { (t * 1000.0) as u64 / self.art.ms } else { 0 } as usize % n;
            if f != self.last {
                let (face, glow) = &self.art.faces[f];
                let at = [face.resolution()[0] / 10; 2];   // the front starts one cape pixel in and down
                self.tex.set_partial(at, egui::ImageData::Color(face.clone()), egui::TextureOptions::LINEAR);
                if let (Some(g), Some(t)) = (glow, &mut self.glow) { t.set_partial(at, egui::ImageData::Color(g.clone()), egui::TextureOptions::LINEAR); }
                self.last = f;
            }
            if motion { ctx.request_repaint_after(std::time::Duration::from_millis(self.art.ms)); }
        }
        (self.tex.id(), self.glow.as_ref().map(|g| g.id()))
    }
}

/// The catalogue in marker order: a cape is stored in the skin as its index, so only ever append.
pub fn catalog() -> Vec<Cape> {
    let base: [(&str, &str, bool); 17] = [
        ("orbit", "Orbit", false), ("frost", "Frost", false), ("ember", "Ember", false), ("void", "Void", false),
        ("founder", "Founder", true), ("glacier", "Glacier", true), ("aurora", "Aurora", true),
        ("lightning", "Lightning", true), ("trapper", "Trapper", true), ("inferno", "Inferno", true), ("nebula", "Nebula", true),
        ("cyber", "Cyber", true), ("bloodmoon", "Blood Moon", true), ("sakura", "Sakura", true), ("dragon", "Dragon Eye", true),
        ("jobapp", "Job Cape", false), ("serpent", "Serpent Blade", true),
    ];
    let mut out: Vec<Cape> = base.iter().map(|(id, name, rare)| Cape { id: id.to_string(), name: name.to_string(), rare: *rare, pack: false, unlocked: false }).collect();
    // the cape pack, in pack.txt order (the same order the game uses)
    for line in std::fs::read_to_string(cape_dir().join("pack.txt")).unwrap_or_default().lines() {
        let mut w = line.split_whitespace();
        let Some(id) = w.next() else { continue };
        w.next();   // the frame count: the picture knows it
        let words: Vec<&str> = w.collect();
        let name = if words.is_empty() {
            id.trim_start_matches("pack-").split('-').map(|s| { let mut c = s.chars(); c.next().map(|f| f.to_uppercase().collect::<String>() + c.as_str()).unwrap_or_default() }).collect::<Vec<_>>().join(" ")
        } else { words.join(" ") };
        out.push(Cape { rare: id == "pack-centurion-gold" || id == "pack-ceo-gold", id: id.to_string(), name, pack: true, unlocked: false });
    }
    out
}

fn message(uuid: &str, id: &str) -> Vec<u8> {
    let u = uuid.replace('-', "").to_lowercase();
    if id == BUNNY { format!("orbit-pet:{u}:bunny") } else { format!("orbit-cape:{u}:{id}") }.into_bytes()
}
fn public_key() -> VerifyingKey {
    let der = base64::engine::general_purpose::STANDARD.decode(PUBLIC_KEY).unwrap();
    VerifyingKey::from_bytes(der[der.len() - 32..].try_into().unwrap()).unwrap()
}
pub fn verify(uuid: &str, id: &str, sig: &[u8]) -> bool {
    let Ok(s) = Signature::from_slice(sig) else { return false };
    public_key().verify(&message(uuid, id), &s).is_ok()
}
fn b64(s: &str) -> Option<Vec<u8>> { base64::engine::general_purpose::STANDARD.decode(s.trim()).ok() }
fn b64url(s: &str) -> Option<Vec<u8>> {
    let t = s.trim().trim_end_matches('=').replace('+', "-").replace('/', "_");
    base64::engine::general_purpose::URL_SAFE_NO_PAD.decode(t).ok()
}

/// A code's signature for `id` is valid for this account.
fn code_ok(uuid: Option<&str>, codes: &Value, id: &str) -> bool {
    match (uuid, codes[id].as_str().and_then(b64)) { (Some(u), Some(sig)) => verify(u, id, &sig), _ => false }
}
fn winter_owned() -> Vec<String> {
    let home = PathBuf::from(std::env::var("USERPROFILE").unwrap_or_default());
    std::fs::read_to_string(home.join(".orbit\\winter.properties")).unwrap_or_default().lines()
        .find_map(|l| l.strip_prefix("owned=").map(|v| v.split(',').filter(|s| !s.is_empty()).map(str::to_string).collect())).unwrap_or_default()
}
/// The catalogue for one account: which capes it can wear.
pub fn list(uuid: Option<&str>, codes: &Value) -> Vec<Cape> {
    let winter = winter_owned();
    // the cat is only offered where the user's own picture of one replaces ours (Capes.hidden)
    catalog().into_iter().filter(|c| c.id != "pack-cat-white" || own("pack-cat-white.jpg").is_file()).map(|mut c| {
        c.unlocked = (!WINTER.contains(&c.id.as_str()) || winter.contains(&c.id)) && (!c.rare || code_ok(uuid, codes, &c.id));
        c
    }).collect()
}
pub fn pet_unlocked(uuid: Option<&str>, codes: &Value) -> bool { code_ok(uuid, codes, BUNNY) }

/// An owner-issued code: "ORBIT-" + base64url(cape index byte + 64-byte signature) -> (id, signature).
pub fn decode_code(code: &str) -> Result<(String, Vec<u8>), String> {
    let t = code.trim();
    let t = if t.get(..6).is_some_and(|p| p.eq_ignore_ascii_case("ORBIT-")) { &t[6..] } else { t };
    let b = b64url(t).unwrap_or_default();
    let cat = catalog();
    if b.len() != 65 || (b[0] != BUNNY_CODE && cat.get(b[0] as usize).is_none()) { return Err("That isn't an Orbit cape code.".into()); }
    Ok((if b[0] == BUNNY_CODE { BUNNY.to_string() } else { cat[b[0] as usize].id.clone() }, b[1..].to_vec()))
}

/// Redeems one code or several pasted together; every one must be for this account. Returns the ids and
/// the new capeCodes map entries (id -> base64 signature).
pub fn redeem(uuid: &str, text: &str) -> Result<Vec<(String, String)>, String> {
    let codes: Vec<&str> = text.split_whitespace().filter(|c| c.starts_with("ORBIT-")).collect();
    if codes.is_empty() { return Err("That is not an Orbit cape code.".into()); }
    let mut out = Vec::new();
    for c in codes {
        let (id, sig) = decode_code(c)?;
        if !verify(uuid, &id, &sig) { return Err("A code there was made for a different account.".into()); }
        out.push((id, base64::engine::general_purpose::STANDARD.encode(&sig)));
    }
    Ok(out)
}

// Marker: 'ORB', version 1, cape index, flags (1 = signed), 64-byte signature: three bytes per pixel (R, G, B),
// row by row through the corner's first 24 pixels. Opaque, so no image tool or upload step drops the colour.
fn marker(idx: usize, sig: Option<&[u8]>) -> [u8; 72] {
    let mut m = [0u8; 72];
    m[..3].copy_from_slice(b"ORB");
    m[3] = 1; m[4] = idx as u8; m[5] = sig.is_some() as u8;
    if let Some(s) = sig { m[6..70].copy_from_slice(&s[..64]); }
    m
}
// Pet block right after it (pixels 24-47): 'PET', version 1, pet 1 (bunny), look, signature, seat.
fn pet_marker(variant: usize, sig: &[u8], head: bool) -> [u8; 72] {
    let mut m = [0u8; 72];
    m[..3].copy_from_slice(b"PET");
    m[3] = 1; m[4] = 1; m[5] = variant as u8;
    m[6..70].copy_from_slice(&sig[..64]);
    m[70] = head as u8;
    m
}

pub struct PetStamp { pub variant: String, pub sig: Vec<u8>, pub head: bool }

/// The skin PNG with its cape marker replaced (None = no Orbit cape) and its bunny.
pub fn stamp(png: &[u8], cape: Option<(&str, Option<&[u8]>)>, pet: Option<&PetStamp>) -> Result<Vec<u8>, String> {
    let mut img = image::load_from_memory(png).map_err(|e| e.to_string())?.to_rgba8();
    if img.width() != 64 { return Err("Unexpected skin size.".into()); }
    for y in 0..8 { for x in 0..8 { img.put_pixel(x, y, image::Rgba([0, 0, 0, 0])); } }
    let mut put = |start: u32, m: &[u8; 72]| for i in 0..24u32 {
        let k = (i * 3) as usize;
        img.put_pixel((start + i) & 7, (start + i) >> 3, image::Rgba([m[k], m[k + 1], m[k + 2], 255]));
    };
    if let Some((id, sig)) = cape {
        let idx = catalog().iter().position(|c| c.id == id).ok_or("Unknown cape.")?;
        put(0, &marker(idx, sig));
    }
    if let Some(p) = pet {
        let v = PET_VARIANTS.iter().position(|(id, _)| *id == p.variant).ok_or("Unknown bunny look.")?;
        put(24, &pet_marker(v, &p.sig, p.head));
    }
    let mut out = Vec::new();
    img.write_to(&mut std::io::Cursor::new(&mut out), image::ImageFormat::Png).map_err(|e| e.to_string())?;
    Ok(out)
}

/// The Orbit cape stamped into a skin, if any.
pub fn read(img: &image::RgbaImage) -> Option<String> {
    let mut m = [0u8; 72];
    for i in 0..24u32 { let p = img.get_pixel(i & 7, i >> 3); m[(i * 3) as usize..(i * 3 + 3) as usize].copy_from_slice(&p.0[..3]); }
    if &m[..3] != b"ORB" || m[3] != 1 { return None; }
    catalog().get(m[4] as usize).map(|c| c.id.clone())
}

// ---------------------------------------------------------------- owner side (only on the PC holding the signing key)
fn owner_dir() -> PathBuf { PathBuf::from(std::env::var("USERPROFILE").unwrap_or_default()).join(".orbit-owner") }
/// The owner's private key from its PKCS#8 PEM, or None on every other PC.
pub fn owner_key() -> Option<SigningKey> {
    let pem = std::fs::read_to_string(owner_dir().join("cape-signing-key.pem")).ok()?;
    let body: String = pem.lines().filter(|l| !l.starts_with("-----")).collect();
    let der = b64(&body)?;
    let at = der.windows(4).position(|w| w == [0x04, 0x22, 0x04, 0x20])? + 4; // OCTET STRING { OCTET STRING seed }
    Some(SigningKey::from_bytes(der.get(at..at + 32)?.try_into().ok()?))
}
pub fn make_code(key: &SigningKey, uuid: &str, id: &str) -> Result<String, String> {
    let idx = if id == BUNNY { BUNNY_CODE as usize } else { catalog().iter().position(|c| c.id == id && c.rare).ok_or("Pick a rare cape or the bunny.")? };
    let mut b = vec![idx as u8];
    b.extend_from_slice(&key.sign(&message(uuid, id)).to_bytes());
    Ok(format!("ORBIT-{}", base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(b)))
}
/// Codes the owner made: [{ name, uuid, cape, code, at }], newest first.
pub fn grants() -> Vec<Value> {
    std::fs::read_to_string(owner_dir().join("granted.json")).ok().and_then(|t| serde_json::from_str::<Vec<Value>>(&t).ok()).unwrap_or_default()
}
pub fn record_grant(g: Value) -> Vec<Value> {
    let mut list = vec![g.clone()];
    list.extend(grants().into_iter().filter(|x| !(x["uuid"] == g["uuid"] && x["cape"] == g["cape"])));
    let _ = std::fs::write(owner_dir().join("granted.json"), serde_json::to_string_pretty(&list).unwrap());
    list
}

#[cfg(test)]
mod tests {
    /// Every cape in the list has its pictures, in one size, and moves.
    #[test]
    fn every_cape_has_its_pictures() {
        unsafe { std::env::set_var("ORBIT_ASSETS", concat!(env!("CARGO_MANIFEST_DIR"), "/../assets")) };   // the project's, not the installed ones
        for c in catalog() {
            let still = open(&format!("{}.jpg", c.id)).unwrap_or_else(|| panic!("{} has no picture", c.id));
            let f = faces(&c.id);
            assert!(f.len() > 1 && still.width() * 10 == f[0].0.resolution()[0] as u32 * 64 && still.width() == still.height() * 2, "{}: {} frames, {}x{}", c.id, f.len(), still.width(), still.height());
        }
    }

    use super::*;
    #[test]
    fn markers_and_codes() {
        // a stamped skin reads back its cape; a random key's code never verifies against the owner key
        let mut png = Vec::new();
        image::RgbaImage::from_pixel(64, 64, image::Rgba([9, 9, 9, 255])).write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).unwrap();
        let out = stamp(&png, Some(("frost", None)), None).unwrap();
        assert_eq!(read(&image::load_from_memory(&out).unwrap().to_rgba8()).as_deref(), Some("frost"));
        let key = SigningKey::from_bytes(&[7u8; 32]);
        let code = make_code(&key, "00000000-0000-0000-0000-000000000001", "founder").unwrap();
        let (id, sig) = decode_code(&code).unwrap();
        assert_eq!(id, "founder");
        assert!(!verify("00000000000000000000000000000001", "founder", &sig));
        assert!(decode_code("ORBIT-abc").is_err());
        assert!(catalog().len() > 17);
    }
}
