// Menu backgrounds, a port of src/panoramas.js + src/menutheme.js: shader-rendered panoramas from Modrinth
// (downloaded into ~/.orbit/panoramas, hash-checked), and before each launch one small pack,
// "Orbit Menu Background.zip": the six faces of the chosen world, widgets tinted to match it, the Poppins menu
// font, Orbit's name-tag glyphs, plus "Orbit Effects.zip" (motion blur). Same files the web build writes.
use crate::launch::Paths;
use serde_json::Value;
use std::path::PathBuf;

pub(crate) struct World { pub id: &'static str, pub name: &'static str, pub source: &'static str, img: &'static str, pub mb: f32, accent: (f32, f32) }

const SP: &str = "ARZFlF6E/images/";
const MMP: &str = "tk0q8cyJ/images/";
macro_rules! w { ($id:expr, $n:expr, $s:expr, $img:expr, $mb:expr, $h:expr, $sat:expr) => { World { id: $id, name: $n, source: $s, img: $img, mb: $mb, accent: ($h, $sat) } }; }
pub(crate) const CATALOG: &[World] = &[
    w!("fVaGxgZD", "Mounts of Mayhem, Day", "Shader Panorama 1.21.11", "2f735468c871d75f4ec8c79163c277aeac1e6ea0", 7.5, 112.0, 0.55),
    w!("okChkpAt", "Mounts of Mayhem, Night", "Shader Panorama 1.21.11", "9472cacf68b3db2aa0a334f5f0c00608aa66c728", 6.2, 228.0, 0.6),
    w!("4JFhYXZN", "Cherry Grove", "Main Menu Panoramas", "706347d2d5c07ec729914b95c491eaf013856678", 18.6, 330.0, 0.7),
    w!("I14gX2jJ", "Snowy Peaks", "Main Menu Panoramas", "eca6e2cd384de2ff9f3ff3905ba04107638d1689", 25.3, 200.0, 0.55),
    w!("NAsXAt0K", "Coral Reef", "Main Menu Panoramas", "4c9c4f81c16e8a8b5f16658f5a19d3789ecf8768", 20.3, 178.0, 0.65),
    w!("HpB8ZbWD", "Amplified Terrain", "Main Menu Panoramas", "76b55404b8f3eacff9159bab3da0154b7b5e6f0d", 20.1, 95.0, 0.5),
    w!("9ICQCpU5", "Pale Garden", "Main Menu Panoramas", "ccb9a7b227a96e9a2e250cb3fb50af82e9463dd1", 12.7, 150.0, 0.18),
    w!("YuXmN02x", "Lush Cave", "Main Menu Panoramas", "c0724f119e793423f62e235cd9962ae561a4449a", 27.4, 125.0, 0.6),
    w!("UxhGGkIQ", "Dripstone Cave", "Main Menu Panoramas", "4fdf220052d9385c5d74d0086c04617222a10ddb", 20.2, 30.0, 0.5),
    w!("xb5aieuH", "Ancient City", "Main Menu Panoramas", "2efe94dccc4fbe6df53688ca9dfaf17ac670e1c1", 15.5, 186.0, 0.7),
    w!("2Allk8ov", "Trial Chamber", "Main Menu Panoramas", "43030739c38f1afdf01868c3e8a7898fa6e2df86", 15.1, 22.0, 0.65),
    w!("REaAsEr1", "End City", "Main Menu Panoramas", "51e2e68d049fb74808a475601b166eeef5b1821e", 13.8, 285.0, 0.6),
    w!("6J6xazCQ", "Nether", "Main Menu Panoramas", "e96fc5361f70e9299dd582c561f8eedc8868caa6", 29.1, 4.0, 0.75),
    w!("G1VWzetF", "Sinkhole", "Main Menu Panoramas", "ea6e1c5ecb24badf09134c0cddd9291f76b92267", 27.8, 90.0, 0.45),
    w!("3PVMmgvL", "Snowy Mountains", "Main Menu Panoramas", "9fd934455d56ce25260cffc174a133587111d377", 23.2, 205.0, 0.5),
    w!("ONbiyaGI", "Vanilla Spawn", "Main Menu Panoramas", "99517586376eb18c385de2ee6384ef4e48644a45", 21.6, 100.0, 0.55),
];
fn img_path(w: &World) -> String { format!("{}{}", if w.source.starts_with("Shader") { SP } else { MMP }, w.img) }
impl World { pub fn preview_url(&self) -> String { format!("https://cdn.modrinth.com/data/{}_350.webp", img_path(self)) } }

const PACK: &str = "Orbit Menu Background.zip";
const EFFECTS: &str = "Orbit Effects.zip";
const PACK_FORMAT: u32 = 75; // resource_major of 1.21.11
fn face(i: usize) -> String { format!("assets/minecraft/textures/gui/title/background/panorama_{i}.png") }
fn store(p: &Paths) -> PathBuf { p.data.join("panoramas") }
pub(crate) fn file(p: &Paths, id: &str) -> PathBuf { store(p).join(format!("{id}.zip")) }
pub(crate) fn installed(p: &Paths, id: &str) -> bool { file(p, id).exists() }
pub(crate) fn world(id: &str) -> Option<&'static World> { CATALOG.iter().find(|w| w.id == id) }

/// Downloads one background from Modrinth (sha512-checked) into ~/.orbit/panoramas.
pub(crate) fn download(p: &Paths, id: &str) -> Result<(), String> {
    world(id).ok_or("Unknown background.")?;
    if installed(p, id) { return Ok(()); }
    let v = crate::net::get_json(&format!("https://api.modrinth.com/v2/version/{id}"))?;
    let files = v["files"].as_array().ok_or("Modrinth sent no files")?;
    let f = files.iter().find(|f| f["primary"] == true).or(files.first()).ok_or("Modrinth sent no files")?;
    let dest = file(p, id);
    let tmp = dest.with_extension("dl");
    crate::net::download_verified(f["url"].as_str().ok_or("no url")?, ("sha512", f["hashes"]["sha512"].as_str().unwrap_or("")), &tmp)?;
    if crate::mods::read_entry(&tmp, &face(0)).is_none() { let _ = std::fs::remove_file(&tmp); return Err("That pack has no panorama in it.".into()); }
    std::fs::rename(&tmp, &dest).map_err(|e| e.to_string())
}

/// The four side faces of an installed background, decoded (for the launcher's own backdrop).
pub(crate) fn side_faces(p: &Paths, id: &str) -> Option<Vec<image::RgbaImage>> {
    let f = file(p, id);
    (0..4).map(|i| crate::mods::read_entry(&f, &face(i)).and_then(|b| image::load_from_memory(&b).ok()).map(|i| i.to_rgba8())).collect()
}

/// Picks the background for this launch: a fresh one each time when shuffling, else the chosen one.
pub(crate) fn choose(p: &Paths, selected: &[String], shuffle: bool, current: &str) -> Option<String> {
    let ready: Vec<&String> = selected.iter().filter(|id| installed(p, id)).collect();
    if ready.is_empty() { return None; }
    if !shuffle { return Some(if ready.iter().any(|r| *r == current) { current.to_string() } else { ready[0].clone() }); }
    let pool: Vec<&&String> = if ready.len() > 1 { ready.iter().filter(|id| ***id != current).collect() } else { ready.iter().collect() };
    let n = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.subsec_nanos() as usize).unwrap_or(0);
    Some((*pool[n % pool.len()]).clone())
}

/// What main's launch calls before starting Minecraft: writes Orbit Effects.zip and the menu pack for this
/// launch's background. Returns the background written (store it as settings.bgCurrent).
pub(crate) fn prepare_menu_background(settings: &Value, paths: &Paths) -> Option<String> {
    if let Err(e) = write_effects(paths) { eprintln!("[Orbit] effects pack: {e}"); }
    let selected: Vec<String> = settings["menuBackgrounds"].as_array().map(|a| a.iter().filter_map(|v| v.as_str().map(str::to_string)).collect()).unwrap_or_default();
    let bg = choose(paths, &selected, settings["bgShuffle"] != false, settings["bgCurrent"].as_str().unwrap_or(""))?;
    write_pack(paths, &bg, settings["menuFont"] != false).ok().map(|_| bg)
}

// ---------------------------------------------------------------- zip + png

fn zip(entries: &[(String, Vec<u8>)]) -> Vec<u8> {
    let (mut out, mut central) = (Vec::new(), Vec::new());
    let date: u16 = ((2026 - 1980) << 9) | (9 << 5) | 26;
    for (name, data) in entries {
        let mut crc = flate2::Crc::new();
        crc.update(data);
        let (crc, size, off) = (crc.sum(), data.len() as u32, out.len() as u32);
        let n = name.as_bytes();
        let mut lh = Vec::with_capacity(30);
        for v in [0x04034b50u32] { lh.extend(v.to_le_bytes()); }
        for v in [20u16, 0x0800, 0, 0, date] { lh.extend(v.to_le_bytes()); }
        for v in [crc, size, size] { lh.extend(v.to_le_bytes()); }
        for v in [n.len() as u16, 0] { lh.extend(v.to_le_bytes()); }
        out.extend(lh); out.extend(n); out.extend(data);
        central.extend(0x02014b50u32.to_le_bytes());
        for v in [20u16, 20, 0x0800, 0, 0, date] { central.extend(v.to_le_bytes()); }
        for v in [crc, size, size] { central.extend(v.to_le_bytes()); }
        for v in [n.len() as u16, 0, 0, 0, 0] { central.extend(v.to_le_bytes()); }
        central.extend(0u32.to_le_bytes()); central.extend(off.to_le_bytes()); central.extend(n);
    }
    let (cd_off, cd_len) = (out.len() as u32, central.len() as u32);
    out.extend(central);
    out.extend(0x06054b50u32.to_le_bytes());
    for v in [0u16, 0, entries.len() as u16, entries.len() as u16] { out.extend(v.to_le_bytes()); }
    out.extend(cd_len.to_le_bytes()); out.extend(cd_off.to_le_bytes()); out.extend(0u16.to_le_bytes());
    out
}
fn png(img: &image::RgbaImage) -> Vec<u8> {
    let mut b = std::io::Cursor::new(Vec::new());
    let _ = img.write_to(&mut b, image::ImageFormat::Png);
    b.into_inner()
}
fn mcmeta(desc: &str) -> Vec<u8> { serde_json::to_vec_pretty(&serde_json::json!({ "pack": { "description": desc, "pack_format": PACK_FORMAT, "min_format": PACK_FORMAT, "max_format": PACK_FORMAT } })).unwrap() }

// ---------------------------------------------------------------- menutheme.js

type Rgb = [u8; 3];
fn to_rgb(h: f32, s: f32, l: f32) -> Rgb {
    if s == 0.0 { let v = (l * 255.0).round() as u8; return [v, v, v]; }
    let q = if l < 0.5 { l * (1.0 + s) } else { l + s - l * s };
    let p = 2.0 * l - q;
    let f = |t: f32| { let t = (t + 1.0) % 1.0; if t < 1.0 / 6.0 { p + (q - p) * 6.0 * t } else if t < 0.5 { q } else if t < 2.0 / 3.0 { p + (q - p) * (2.0 / 3.0 - t) * 6.0 } else { p } };
    [f(h + 1.0 / 3.0), f(h), f(h - 1.0 / 3.0)].map(|v| (v * 255.0).round() as u8)
}
fn luminance(c: Rgb) -> f32 {
    let lin = |v: u8| { let v = v as f32 / 255.0; if v <= 0.04045 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) } };
    0.2126 * lin(c[0]) + 0.7152 * lin(c[1]) + 0.0722 * lin(c[2])
}
/// The colour of hue h, saturation s whose luminance is y (so every biome's buttons are equally dark).
fn shade(h: f32, s: f32, y: f32) -> Rgb {
    let (mut lo, mut hi) = (0.0f32, 1.0f32);
    for _ in 0..20 { let mid = (lo + hi) / 2.0; if luminance(to_rgb(h, s, mid)) < y { lo = mid } else { hi = mid } }
    to_rgb(h, s, (lo + hi) / 2.0)
}
struct Panel { ring: (Rgb, u8), top: (Rgb, u8), fill: ((Rgb, u8), (Rgb, u8)), bottom: (Rgb, u8), shine: f32 }
fn panel(w: u32, h: u32, p: &Panel) -> image::RgbaImage {
    let blend = |a: Rgb, b: Rgb, t: f32| [0, 1, 2].map(|k| (a[k] as f32 + (b[k] as f32 - a[k] as f32) * t).round() as u8);
    image::RgbaImage::from_fn(w, h, |x, y| {
        let t = if h > 4 { (y as f32 - 2.0) / (h as f32 - 5.0) } else { 0.0 };
        let (f0, f1) = p.fill;
        let mix = blend(f0.0, f1.0, t);
        let mix_a = (f0.1 as f32 + (f1.1 as f32 - f0.1 as f32) * t).round() as u8;
        let (ex, ey) = (x == 0 || x == w - 1, y == 0 || y == h - 1);
        if ex && ey { return image::Rgba([0, 0, 0, 0]); }
        let near = (x <= 1 || x >= w - 2) && (y <= 1 || y >= h - 2);
        let (mut rgb, mut a) = if ex || ey { p.ring } else if y == 1 { p.top } else if y == h - 2 { p.bottom } else { (mix, mix_a) };
        if p.shine > 0.0 && !(ex || ey) && y >= 2 && (y as f32) < h as f32 / 2.0 { rgb = blend(rgb, [255; 3], p.shine * (1.0 - (y as f32 - 2.0) / (h as f32 / 2.0 - 2.0))); }
        if near && (ex || ey) { a = (a as f32 * 0.55).round() as u8; }
        image::Rgba([rgb[0], rgb[1], rgb[2], a])
    })
}
fn nine(w: u32, h: u32, border: u32) -> Vec<u8> { format!("{{\"gui\":{{\"scaling\":{{\"type\":\"nine_slice\",\"width\":{w},\"height\":{h},\"border\":{border}}}}}}}").into_bytes() }

/// Widget sprites in the background's colours; returns (entries, label hex).
fn theme(hue_deg: f32, s: f32) -> (Vec<(String, Vec<u8>)>, String) {
    let h = hue_deg / 360.0;
    let y = |l: f32, sat: f32| shade(h, sat.min(1.0), l);
    let ys = |l: f32| y(l, s);
    let f = s * 0.85;
    const SPR: &str = "assets/minecraft/textures/gui/sprites/widget/";
    const GUI: &str = "assets/minecraft/textures/gui/";
    let mut out: Vec<(String, Vec<u8>)> = Vec::new();
    let mut add = |name: String, img: image::RgbaImage, meta: Option<Vec<u8>>| { if let Some(m) = meta { out.push((format!("{name}.mcmeta"), m)); } out.push((name, png(&img))); };
    let btn = || Some(nine(200, 20, 2));
    add(format!("{SPR}button.png"), panel(200, 20, &Panel { ring: (y(0.02, f), 235), top: (y(0.34, f), 235), fill: ((y(0.19, f), 222), (y(0.11, f), 228)), bottom: (y(0.06, f), 240), shine: 0.1 }), btn());
    add(format!("{SPR}button_highlighted.png"), panel(200, 20, &Panel { ring: (y(0.9, s * 0.25), 255), top: (y(0.5, f), 245), fill: ((y(0.28, f), 235), (y(0.16, f), 238)), bottom: (y(0.09, f), 245), shine: 0.14 }), btn());
    add(format!("{SPR}button_disabled.png"), panel(200, 20, &Panel { ring: (y(0.008, 0.2), 220), top: (y(0.07, 0.18), 225), fill: ((y(0.05, 0.18), 215), (y(0.035, 0.18), 215)), bottom: (y(0.02, 0.15), 225), shine: 0.0 }), btn());
    add(format!("{SPR}slider.png"), panel(200, 20, &Panel { ring: (ys(0.012), 255), top: (ys(0.05), 250), fill: ((ys(0.035), 245), (ys(0.05), 245)), bottom: (ys(0.09), 250), shine: 0.0 }), btn());
    add(format!("{SPR}slider_highlighted.png"), panel(200, 20, &Panel { ring: (y(0.6, s * 0.4), 255), top: (ys(0.06), 250), fill: ((ys(0.045), 245), (ys(0.065), 245)), bottom: (ys(0.11), 250), shine: 0.0 }), btn());
    let handle = || Some(nine(8, 20, 2));
    add(format!("{SPR}slider_handle.png"), panel(8, 20, &Panel { ring: (ys(0.012), 255), top: (ys(0.62), 255), fill: ((ys(0.38), 255), (ys(0.24), 255)), bottom: (ys(0.14), 255), shine: 0.0 }), handle());
    add(format!("{SPR}slider_handle_highlighted.png"), panel(8, 20, &Panel { ring: (y(0.85, s * 0.35), 255), top: (ys(0.75), 255), fill: ((ys(0.5), 255), (ys(0.33), 255)), bottom: (ys(0.2), 255), shine: 0.0 }), handle());
    let field = || Some(nine(200, 20, 1));
    let dark = y(0.012, s * 0.6);
    add(format!("{SPR}text_field.png"), panel(200, 20, &Panel { ring: (ys(0.16), 255), top: (dark, 240), fill: ((dark, 240), (dark, 240)), bottom: (dark, 240), shine: 0.0 }), field());
    let dark2 = y(0.016, s * 0.6);
    add(format!("{SPR}text_field_highlighted.png"), panel(200, 20, &Panel { ring: (y(0.6, s * 0.5), 255), top: (dark2, 245), fill: ((dark2, 245), (dark2, 245)), bottom: (dark2, 245), shine: 0.0 }), field());
    let line = |a: (Rgb, u8), b: (Rgb, u8)| image::RgbaImage::from_fn(32, 2, |_, yy| { let (c, al) = if yy == 0 { a } else { b }; image::Rgba([c[0], c[1], c[2], al]) });
    add(format!("{GUI}header_separator.png"), line((ys(0.3), 230), ([0; 3], 120)), None);
    add(format!("{GUI}footer_separator.png"), line(([0; 3], 120), (ys(0.3), 230)), None);
    let tint = |l: f32, a: u8| { let c = y(l, s * 0.7); image::RgbaImage::from_pixel(16, 16, image::Rgba([c[0], c[1], c[2], a])) };
    add(format!("{GUI}menu_list_background.png"), tint(0.02, 160), None);
    add(format!("{GUI}menu_background.png"), tint(0.025, 170), None);
    let label = y(0.72, (s * 1.1).min(1.0));
    (out, label.iter().map(|v| format!("{v:02x}")).collect())
}

// ---------------------------------------------------------------- packs

const FONT: &[u8] = include_bytes!("../../../../ui/fonts/Poppins-SemiBold.ttf");
const LOGO: &[u8] = include_bytes!("../../../../ui/orbit.png");
const ICONS: &[(&str, u32, &[u8])] = &[
    ("owner", 0xE001, include_bytes!("../../../../assets/icons/owner.png")), ("ceo", 0xE002, include_bytes!("../../../../assets/icons/ceo.png")), ("staff", 0xE003, include_bytes!("../../../../assets/icons/staff.png")),
    ("ht1", 0xE010, include_bytes!("../../../../assets/icons/ht1.png")), ("ht2", 0xE011, include_bytes!("../../../../assets/icons/ht2.png")), ("ht3", 0xE012, include_bytes!("../../../../assets/icons/ht3.png")),
    ("ht4", 0xE013, include_bytes!("../../../../assets/icons/ht4.png")), ("ht5", 0xE014, include_bytes!("../../../../assets/icons/ht5.png")),
    ("lt1", 0xE015, include_bytes!("../../../../assets/icons/lt1.png")), ("lt2", 0xE016, include_bytes!("../../../../assets/icons/lt2.png")), ("lt3", 0xE017, include_bytes!("../../../../assets/icons/lt3.png")),
    ("lt4", 0xE018, include_bytes!("../../../../assets/icons/lt4.png")), ("lt5", 0xE019, include_bytes!("../../../../assets/icons/lt5.png")),
];

#[link(name = "user32", kind = "raw-dylib")]
unsafe extern "system" { fn GetSystemMetrics(i: i32) -> i32; }
/// The GUI scale the game will run at (options.txt, or Auto = the largest scale keeping 320x240 GUI pixels).
fn gui_scale(p: &Paths) -> u32 {
    let gs = std::fs::read_to_string(p.instance.join("options.txt")).ok().and_then(|t| t.lines().find_map(|l| l.strip_prefix("guiScale:").and_then(|v| v.trim().parse::<u32>().ok()))).unwrap_or(0);
    if gs > 0 { return gs; }
    let (w, h) = unsafe { (GetSystemMetrics(0), GetSystemMetrics(1)) };
    if w <= 0 { 3 } else { ((w / 320).min(h / 240)).max(1) as u32 }
}

/// Puts `pack` on top of the enabled resource packs in the instance's options.txt.
fn enable_in_options(p: &Paths, pack: &str) -> std::io::Result<()> {
    let opts = p.instance.join("options.txt");
    let entry = format!("file/{pack}");
    let text = std::fs::read_to_string(&opts).unwrap_or_default();
    let mut found = false;
    let mut out: Vec<String> = text.split('\n').map(|l| l.trim_end_matches('\r').to_string()).map(|line| {
        for key in ["resourcePacks", "incompatibleResourcePacks"] {
            let Some(rest) = line.strip_prefix(&format!("{key}:")) else { continue };
            let mut list: Vec<String> = serde_json::from_str(rest).unwrap_or_default();
            list.retain(|x| *x != entry);
            if key == "resourcePacks" { list.push(entry.clone()); found = true; }
            return format!("{key}:{}", serde_json::to_string(&list).unwrap());
        }
        line
    }).collect();
    if !found { let at = out.len().saturating_sub(1); out.insert(at, format!("resourcePacks:{}", serde_json::to_string(&["vanilla", "fabric", &entry]).unwrap())); }
    std::fs::write(opts, out.join("\n"))
}

fn write_to_instance(p: &Paths, name: &str, entries: &[(String, Vec<u8>)]) -> Result<(), String> {
    let dir = p.instance.join("resourcepacks");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    std::fs::write(dir.join(name), zip(entries)).map_err(|e| e.to_string())?;
    enable_in_options(p, name).map_err(|e| e.to_string())
}

/// Writes the menu pack for background `id` (+ config/orbit/theme.properties for the agent's button labels).
pub(crate) fn write_pack(p: &Paths, id: &str, menu_font: bool) -> Result<(), String> {
    let w = world(id).ok_or("Unknown background")?;
    let f = file(p, id);
    let raw: Vec<Vec<u8>> = (0..6).map(|i| crate::mods::read_entry(&f, &face(i))).collect::<Option<_>>().ok_or("That background is not downloaded.")?;
    let imgs: Vec<image::DynamicImage> = raw.iter().map(|b| image::load_from_memory(b)).collect::<Result<_, _>>().map_err(|e| e.to_string())?;
    // 1.21.11 builds the menu cube map from all six faces: they must share one square size.
    let side = imgs.iter().map(|i| i.width().max(i.height())).max().unwrap_or(1024).min(2048);
    let (theme, label) = theme(w.accent.0, w.accent.1);
    let mut entries = vec![("pack.mcmeta".to_string(), mcmeta(&format!("Orbit menu: {} ({}, Modrinth)", w.name, w.source)))];
    for (i, im) in imgs.iter().enumerate() {
        let data = if im.width() == side && im.height() == side { raw[i].clone() } else { png(&im.resize_exact(side, side, image::imageops::FilterType::Lanczos3).to_rgba8()) };
        entries.push((face(i), data));
    }
    entries.extend(theme);
    if let Some(icon) = crate::mods::read_entry(&f, "pack.png").and_then(|b| image::load_from_memory(&b).ok()) { entries.push(("pack.png".into(), png(&icon.resize_exact(128, 128, image::imageops::FilterType::Lanczos3).to_rgba8()))); }
    if menu_font {
        entries.push(("assets/orbit/font/poppins-semibold.ttf".into(), FONT.to_vec()));
        entries.push(("assets/orbit/font/menu.json".into(), serde_json::to_vec_pretty(&serde_json::json!({ "providers": [
            { "type": "ttf", "file": "orbit:poppins-semibold.ttf", "size": 10, "oversample": gui_scale(p), "shift": [0, 0] },
            { "type": "reference", "id": "minecraft:include/default" }] })).unwrap()));
    }
    // the Orbit planet (U+E000) and rank icons as font glyphs, for name tags and the tab list
    if let Ok(logo) = image::load_from_memory(LOGO) { entries.push(("assets/orbit/textures/font/logo.png".into(), png(&logo.resize_exact(64, 64, image::imageops::FilterType::Lanczos3).to_rgba8()))); }
    let mut providers = vec![serde_json::json!({ "type": "bitmap", "file": "orbit:font/logo.png", "ascent": 8, "height": 9, "chars": ["\u{E000}"] })];
    for (name, code, bytes) in ICONS {
        entries.push((format!("assets/orbit/textures/font/{name}.png"), bytes.to_vec()));
        providers.push(serde_json::json!({ "type": "bitmap", "file": format!("orbit:font/{name}.png"), "ascent": 7, "height": 8, "chars": [char::from_u32(*code).unwrap().to_string()] }));
    }
    entries.push(("assets/orbit/font/icons.json".into(), serde_json::to_vec(&serde_json::json!({ "providers": providers })).unwrap()));
    write_to_instance(p, PACK, &entries)?;
    let cfg = p.instance.join("config").join("orbit");
    std::fs::create_dir_all(&cfg).map_err(|e| e.to_string())?;
    std::fs::write(cfg.join("theme.properties"), format!("# Written by Orbit before each launch; read by Orbit's agent to style button labels.\nfont={}\nlabel={label}\nhover=ffffff\n", if menu_font { "orbit:menu" } else { "" })).map_err(|e| e.to_string())
}

/// Orbit Effects.zip: the motion-blur post effect the agent switches on from its Right Shift menu.
pub(crate) fn write_effects(p: &Paths) -> Result<(), String> {
    let s = 0.6;
    let blit = serde_json::json!([{ "name": "ColorModulate", "type": "vec4", "value": [1, 1, 1, 1] }]);
    let quad = |inputs: Value, output: &str, fsh: &str, uniforms: Value| serde_json::json!({ "vertex_shader": "minecraft:core/screenquad", "fragment_shader": fsh, "inputs": inputs, "output": output, "uniforms": uniforms });
    let chain = serde_json::json!({
        "targets": { "swap": {}, "previous": { "persistent": true } },
        "passes": [
            quad(serde_json::json!([{ "sampler_name": "In", "target": "minecraft:main" }, { "sampler_name": "Prev", "target": "previous" }]), "swap", "orbit:post/motion_blur",
                serde_json::json!({ "MotionBlurConfig": [{ "name": "Strength", "type": "float", "value": s }] })),
            quad(serde_json::json!([{ "sampler_name": "In", "target": "swap" }]), "previous", "minecraft:post/blit", serde_json::json!({ "BlitConfig": blit })),
            quad(serde_json::json!([{ "sampler_name": "In", "target": "swap" }]), "minecraft:main", "minecraft:post/blit", serde_json::json!({ "BlitConfig": blit })),
        ] });
    let fsh = "#version 330\n\nuniform sampler2D InSampler;\nuniform sampler2D PrevSampler;\n\nlayout(std140) uniform MotionBlurConfig {\n    float Strength;\n};\n\nin vec2 texCoord;\nout vec4 fragColor;\n\nvoid main() {\n    vec4 now = texture(InSampler, texCoord);\n    vec4 before = texture(PrevSampler, texCoord);\n    // the very first frame has an empty history (alpha 0): show the frame as it is\n    fragColor = vec4(mix(now.rgb, before.rgb, Strength * before.a), 1.0);\n}\n";
    write_to_instance(p, EFFECTS, &[
        ("pack.mcmeta".into(), mcmeta("Orbit effects (motion blur)")),
        ("assets/orbit/post_effect/motion_blur.json".into(), serde_json::to_vec_pretty(&chain).unwrap()),
        ("assets/orbit/shaders/post/motion_blur.fsh".into(), fsh.as_bytes().to_vec()),
    ])
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn zip_reads_back() {
        let dir = std::env::temp_dir().join("orbit-games-zip-test");
        let _ = std::fs::create_dir_all(&dir);
        let f = dir.join("t.zip");
        std::fs::write(&f, zip(&[("a/b.txt".into(), b"hello".to_vec()), ("c".into(), vec![1, 2, 3])])).unwrap();
        assert_eq!(crate::mods::read_entry(&f, "a/b.txt").unwrap(), b"hello");
        assert_eq!(crate::mods::read_entry(&f, "c").unwrap(), [1, 2, 3]);
    }
    #[test]
    fn shade_hits_luminance() { let c = shade(330.0 / 360.0, 0.7, 0.16); assert!((luminance(c) - 0.16).abs() < 0.01); }
    /// Writes the real pack for an installed background into a TEMP instance (never the real one).
    #[test]
    fn writes_pack_to_temp_instance() {
        let real = Paths::new();
        let Some(id) = CATALOG.iter().map(|w| w.id).find(|id| installed(&real, id)) else { return };
        let tmp = std::env::temp_dir().join("orbit-games-pack-test");
        let _ = std::fs::remove_dir_all(&tmp);
        let p = Paths { instance: tmp.clone(), ..Paths::new() };
        let s = serde_json::json!({ "menuBackgrounds": [id], "bgShuffle": false, "bgCurrent": id, "menuFont": true });
        assert_eq!(prepare_menu_background(&s, &p).as_deref(), Some(id));
        let pack = tmp.join("resourcepacks").join(PACK);
        assert!(crate::mods::read_entry(&pack, &face(5)).is_some());
        assert!(crate::mods::read_entry(&pack, "assets/minecraft/textures/gui/sprites/widget/button.png").is_some());
        assert!(crate::mods::read_entry(&tmp.join("resourcepacks").join(EFFECTS), "pack.mcmeta").is_some());
        let opts = std::fs::read_to_string(tmp.join("options.txt")).unwrap();
        assert!(opts.contains("file/Orbit Menu Background.zip") && opts.contains("file/Orbit Effects.zip"));
    }
}
