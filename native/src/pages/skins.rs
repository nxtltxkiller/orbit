// Skins (port of ui/skins.js + scene.js): the wardrobe, a big turntable 3D preview lit in the skin's own colour
// with Orbit capes, account capes and the shoulder bunny, and WEAR IT, which uploads to the Microsoft account.
// Test hooks: ORBIT_SKINS_SCROLL=<px>, ORBIT_SKINS_POSE=walk|wave, ORBIT_SKINS_YAW=<deg>, ORBIT_SKINS_CAPE=<orbit cape id>.
#![allow(deprecated)]
pub(crate) mod art;
pub(crate) mod capes;
mod wardrobe;

use crate::kit::*;
use crate::{App, auth};
use capes::Cape;
use eframe::egui::{self, Align, Align2, Color32, CornerRadius, FontFamily, FontId, Id, Pos2, Rect, RichText, Sense, Stroke, TextureHandle, pos2, vec2};
use serde_json::{Value, json};
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, OnceLock};
use wardrobe::{Entry, Profile};

const DEFAULT: &str = "frost-knight";
const POSES: [&str; 3] = ["Idle", "Walk", "Wave"];
const EMOTES: [(&str, &str); 6] = [("hi", "Say hi"), ("dance", "Dance"), ("bunnyflip", "Bunny flip"), ("bunnyspin", "Bunny spin"), ("backflip", "Backflip"), ("spin", "Spin")];
const GOLD: Color32 = Color32::from_rgb(255, 211, 92);

// ---------------------------------------------------------------- state

struct Item { e: Entry, img: image::RgbaImage, accent: (f32, f32), tex: TextureHandle, front: [TextureHandle; 2], back: [TextureHandle; 2], bunny: Option<TextureHandle> }
struct AcctCape { c: wardrobe::AcctCape, thumb: Option<TextureHandle>, tex: Option<TextureHandle> }
#[derive(PartialEq, Clone)]
enum Acct { None, Loading, Ready, Error(String) }

struct St {
    started: bool, signed_in: bool,
    items: Vec<Item>, sel: Option<String>,
    acct: Acct, profile: Option<Profile>, current_id: Option<String>,
    capes: Vec<AcctCape>, cape_want: Option<String>,
    ocapes: Vec<Cape>, ocape_want: Option<String>, pet_unlocked: bool, pet_want: Option<String>,
    thumbs: HashMap<String, TextureHandle>, pets: HashMap<String, TextureHandle>, cape_tex: HashMap<String, capes::Worn>, cape_loading: HashSet<String>,
    pose: usize, layer: bool, busy: bool, yaw: f32, vel: f32, last_t: f32,
    player: String, copying: bool, code: String, name_edit: Option<(String, String)>, remove_armed: f32,
    owner_name: String, owner_ticks: HashSet<String>, grants: Vec<Value>, granting: bool,
    emote: Option<(&'static str, f32)>, celebrate: f32, flash: Option<(String, f32)>,
    hue: f32, sat: f32, tab: usize,
}
impl Default for St {
    fn default() -> Self {
        let env = |k: &str| std::env::var(k).ok();
        St {
            started: false, signed_in: false, items: vec![], sel: None, acct: Acct::None, profile: None, current_id: None, capes: vec![], cape_want: None,
            ocapes: vec![], ocape_want: env("ORBIT_SKINS_CAPE"), pet_unlocked: false, pet_want: None, thumbs: HashMap::new(), pets: HashMap::new(), cape_tex: HashMap::new(), cape_loading: HashSet::new(),
            pose: env("ORBIT_SKINS_POSE").and_then(|p| POSES.iter().position(|x| x.eq_ignore_ascii_case(&p))).unwrap_or(0), layer: true, busy: false,
            yaw: env("ORBIT_SKINS_YAW").and_then(|y| y.parse::<f32>().ok()).unwrap_or(-24.0).to_radians(), vel: 0.0, last_t: 0.0,
            player: String::new(), copying: false, code: String::new(), name_edit: None, remove_armed: -10.0,
            owner_name: String::new(), owner_ticks: HashSet::new(), grants: vec![], granting: false, emote: None, celebrate: -10.0, flash: None, tab: std::env::var("ORBIT_SKINS_TAB").ok().and_then(|v| v.parse().ok()).unwrap_or(0), hue: 185.0, sat: 0.38,
        }
    }
}
impl St {
    fn item(&self, id: &str) -> Option<&Item> { self.items.iter().find(|i| i.e.id == id) }
    fn sel_item(&self) -> Option<&Item> { self.sel.as_deref().and_then(|s| self.item(s)) }
    fn active_cape(&self) -> String { self.capes.iter().find(|c| c.c.active).map(|c| c.c.id.clone()).unwrap_or_default() }
}

// Worker threads hand results back as closures run on the UI thread.
type Job = Box<dyn FnOnce(&mut App, &egui::Context) + Send>;
fn inbox() -> &'static Mutex<Vec<Job>> { static I: OnceLock<Mutex<Vec<Job>>> = OnceLock::new(); I.get_or_init(Default::default) }
fn post(ctx: &egui::Context, j: impl FnOnce(&mut App, &egui::Context) + Send + 'static) { inbox().lock().unwrap().push(Box::new(j)); ctx.request_repaint(); }
fn bg(ctx: &egui::Context, f: impl FnOnce(egui::Context) + Send + 'static) { let c = ctx.clone(); std::thread::spawn(move || f(c)); }
fn toast_later(ctx: &egui::Context, m: String) { post(ctx, move |app, _| app.toast(m)); }

// settings.json fields shared with web Orbit
fn worn_ocape(app: &App) -> String { app.settings["orbitCape"].as_str().unwrap_or("").to_string() }
fn worn_pet(app: &App) -> String { app.settings["orbitPet"].as_str().unwrap_or("").split('@').next().unwrap_or("").to_string() }
fn worn_seat(app: &App) -> &'static str { if app.settings["orbitPet"].as_str().unwrap_or("").contains("@head") { "head" } else { "shoulder" } }
fn want_seat(app: &App) -> String { app.settings["pet"]["seat"].as_str().unwrap_or("shoulder").to_string() }
fn uuid(app: &App) -> Option<String> { app.account().and_then(|a| a["profile"]["id"].as_str().map(str::to_string)) }
fn acct_name(app: &App) -> Option<String> { app.account().and_then(|a| a["profile"]["name"].as_str().map(str::to_string)) }

fn tex(ctx: &egui::Context, name: String, img: &image::RgbaImage, nearest: bool) -> TextureHandle {
    let ci = egui::ColorImage::from_rgba_unmultiplied([img.width() as usize, img.height() as usize], img.as_raw());
    ctx.load_texture(name, ci, if nearest { egui::TextureOptions::NEAREST } else { egui::TextureOptions::LINEAR })
}

// ---------------------------------------------------------------- loading

fn reload_list(app: &App, ctx: &egui::Context, select: Option<String>) {
    let data = app.paths.data.clone();
    bg(ctx, move |ctx| {
        let (list, _) = wardrobe::list(&data, &capes::assets());
        let mut out = Vec::new();
        for e in list {
            let Ok(b) = std::fs::read(&e.path) else { continue };
            let Ok(d) = art::decode(&b) else { continue }; // unreadable file: leave it out
            let views = [false, true].map(|slim| (art::flat(&d.img, false, slim), art::flat(&d.img, true, slim)));
            out.push((e, d, views));
        }
        post(&ctx, move |app, ctx| {
            let items: Vec<Item> = out.into_iter().map(|(e, d, v)| {
                let key = format!("sk-{}-{}", e.id, e.hash);
                Item {
                    tex: tex(ctx, key.clone(), &d.img, true),
                    front: [tex(ctx, format!("{key}-f0"), &v[0].0, true), tex(ctx, format!("{key}-f1"), &v[1].0, true)],
                    back: [tex(ctx, format!("{key}-b0"), &v[0].1, true), tex(ctx, format!("{key}-b1"), &v[1].1, true)],
                    img: d.img, accent: d.accent, bunny: None, e,
                }
            }).collect();
            let now = ctx.input(|i| i.time) as f32;
            let st = app.state::<St>();
            st.items = items;
            if let Some(id) = select { st.flash = Some((id.clone(), now)); st.sel = Some(id); }
            if st.sel_item().is_none() { st.sel = st.item(DEFAULT).or(st.items.first()).map(|i| i.e.id.clone()); }
        });
    });
}

fn reload_ocapes(app: &mut App) {
    let (u, codes) = (uuid(app), app.settings["capeCodes"].clone());
    let list = capes::list(u.as_deref(), &codes);
    let pet = capes::pet_unlocked(u.as_deref(), &codes);
    let st = app.state::<St>();
    st.ocapes = list;
    st.pet_unlocked = pet;
}

fn load_thumbs(ctx: &egui::Context) {
    bg(ctx, |ctx| {
        for c in capes::catalog() {
            let Some(img) = capes::open(&format!("{}.jpg", c.id)) else { continue };
            let th = art::cape_thumb(&img);
            post(&ctx, move |app, ctx| { let t = tex(ctx, format!("ocape-thumb-{}", c.id), &th, false); app.state::<St>().thumbs.insert(c.id, t); });
        }
        let pdir = capes::assets().join("pets");
        for (id, _) in capes::PET_VARIANTS {
            let Ok(img) = image::open(pdir.join(format!("bunny_{id}.png"))) else { continue };
            let img = img.to_rgba8();
            post(&ctx, move |app, ctx| { let t = tex(ctx, format!("pet-{id}"), &img, true); app.state::<St>().pets.insert(id.to_string(), t); });
        }
    });
}

/// The full (and animated) texture of an Orbit cape for the 3D model.
fn load_cape_tex(st: &mut St, ctx: &egui::Context, id: &str) {
    if st.cape_tex.contains_key(id) || st.cape_loading.contains(id) { return; }
    let Some(c) = st.ocapes.iter().find(|c| c.id == id).cloned() else { return };
    st.cape_loading.insert(id.to_string());
    bg(ctx, move |ctx| {
        let art = capes::Art::read(&c.id);
        post(&ctx, move |app, ctx| {
            let st = app.state::<St>();
            st.cape_loading.remove(&c.id);
            if let Some(a) = art { st.cape_tex.insert(c.id.clone(), capes::Worn::new(ctx, &format!("ocape-{}", c.id), a)); }
        });
    });
}

/// The account with a Minecraft token good for 10 more minutes (refreshed and saved if needed).
pub(crate) fn fresh(sh: &Arc<Mutex<crate::Shared>>, file: &Path) -> Result<Value, String> {
    let a = sh.lock().unwrap().account.clone().ok_or("Sign in with Microsoft to change your skin.")?;
    let f = auth::ensure_fresh(a.clone())?;
    if f != a {
        let mut s = sh.lock().unwrap();
        // switched to another account meanwhile: that one stays active
        if s.account.as_ref().is_some_and(|n| n["profile"]["id"] == a["profile"]["id"]) { auth::save(file, Some(&f))?; s.account = Some(f.clone()); }
    }
    Ok(f)
}
fn store_profile(app: &App, p: &Profile) {
    let mut sh = app.shared.lock().unwrap();
    let mut err = None;
    if let Some(a) = sh.account.as_mut().filter(|a| a["profile"]["id"].as_str() == Some(p.id.as_str())) { // a late answer for an account you switched away from
        let np = json!({ "id": p.id, "name": p.name, "skinUrl": p.skin_url, "slim": p.slim });
        if a["profile"] != np { a["profile"] = np; err = auth::save(&app.paths.data.join("account.bin"), Some(a)).err(); }
    }
    if let Some(e) = err { sh.toast = Some((e, std::time::Instant::now())); }
}

/// The account's skin and capes. The worn skin is copied into the wardrobe the first time it's seen (like web Orbit).
fn load_account(app: &mut App, ctx: &egui::Context) {
    let signed = app.account().is_some();
    let st = app.state::<St>();
    st.signed_in = signed;
    if !signed { st.acct = Acct::None; st.profile = None; st.current_id = None; st.capes.clear(); st.cape_want = None; return; }
    st.acct = Acct::Loading;
    let (sh, file, data) = (app.shared.clone(), app.paths.data.join("account.bin"), app.paths.data.clone());
    bg(ctx, move |ctx| {
        let r = (|| -> Result<_, String> {
            let a = fresh(&sh, &file)?;
            let p = wardrobe::profile(a["mc"]["token"].as_str().unwrap_or(""))?;
            let assets = capes::assets();
            let mut current = None;
            if let Some(url) = &p.skin_url {
                let (all, known) = wardrobe::list(&data, &assets);
                current = all.iter().find(|e| known[&e.hash].as_str() == Some(url)).map(|e| e.id.clone());
                if current.is_none() {
                    let png = wardrobe::download(url)?;
                    current = Some(wardrobe::add(&data, &assets, &format!("{}'s skin", p.name), &png, p.slim, "account", Some(url))?.0);
                }
            }
            let capes: Vec<_> = p.capes.iter().map(|c| {
                let img = wardrobe::download(&c.url).ok().and_then(|b| image::load_from_memory(&b).ok()).map(|i| i.to_rgba8());
                (c.clone(), img.as_ref().map(art::cape_thumb), img)
            }).collect();
            Ok((p, current, capes))
        })();
        post(&ctx, move |app, ctx| {
            match r {
                Ok((p, current, capes)) => {
                    store_profile(app, &p);
                    let st = app.state::<St>();
                    st.capes = capes.into_iter().map(|(c, th, img)| AcctCape {
                        thumb: th.map(|t| tex(ctx, format!("acape-th-{}", c.id), &t, false)),
                        tex: img.map(|i| tex(ctx, format!("acape-{}", c.id), &i, i.width() <= 64)), c,
                    }).collect();
                    st.cape_want = None;
                    st.current_id = current;
                    st.profile = Some(p);
                    st.acct = Acct::Ready;
                    reload_ocapes(app); // rare cape codes are tied to this account
                    reload_list(app, ctx, None); // the worn skin may just have been backed up
                }
                Err(e) => app.state::<St>().acct = Acct::Error(e),
            }
        });
    });
}

fn changes(app: &mut App) -> (bool, bool) {
    let (wo, wp, ws, seat) = (worn_ocape(app), worn_pet(app), worn_seat(app), want_seat(app));
    let st = app.state::<St>();
    let (Some(e), Some(p)) = (st.sel_item(), &st.profile) else { return (false, false) };
    let want_o = st.ocape_want.clone().unwrap_or(wo.clone());
    let want_p = st.pet_want.clone().unwrap_or(wp.clone());
    let skin = Some(&e.e.id) != st.current_id.as_ref() || e.e.slim != p.slim || want_o != wo || want_p != wp || (!want_p.is_empty() && seat != ws);
    let cape = st.cape_want.as_ref().is_some_and(|c| *c != st.active_cape());
    (skin, cape)
}

fn set_pet(app: &mut App, on: bool, variant: Option<&str>, seat: Option<&str>) {
    let cur = app.settings["pet"].clone();
    let variant = variant.map(str::to_string).or(cur["variant"].as_str().map(str::to_string)).unwrap_or("skin".into());
    let seat = seat.map(str::to_string).or(cur["seat"].as_str().map(str::to_string)).unwrap_or("shoulder".into());
    app.settings["pet"] = json!({ "on": on, "variant": variant, "seat": seat });
    app.persist();
}
/// The in-game Wardrobe reads which rare capes this account unlocked (like web Orbit's saveSettings).
fn write_cape_codes(app: &App) {
    let dir = app.paths.instance.join("config").join("orbit");
    let codes: String = app.settings["capeCodes"].as_object().map(|m| m.iter().map(|(k, v)| format!("{k}={}\n", v.as_str().unwrap_or(""))).collect()).unwrap_or_default();
    let _ = std::fs::create_dir_all(&dir);
    let _ = std::fs::write(dir.join("capes.properties"), format!("# Written by Orbit: capes this account unlocked (cape=signature)\n{codes}"));
}

// ---------------------------------------------------------------- actions

fn add_files(app: &App, ctx: &egui::Context, files: Vec<PathBuf>) {
    let pngs: Vec<PathBuf> = files.into_iter().filter(|f| f.extension().is_some_and(|e| e.eq_ignore_ascii_case("png"))).take(20).collect();
    if pngs.is_empty() { app.toast("Skins are PNG images (64 × 64 pixels)."); return; }
    let data = app.paths.data.clone();
    bg(ctx, move |ctx| {
        let (mut last, mut added) = (None, 0);
        for f in pngs {
            let name = f.file_stem().map(|s| s.to_string_lossy().into_owned()).unwrap_or_default();
            let r = (|| -> Result<(String, String, bool), String> {
                let b = std::fs::read(&f).map_err(|e| e.to_string())?;
                if b.len() > 256 * 1024 { return Err(format!("{name}.png is far too big to be a Minecraft skin.")); }
                let d = art::decode(&b).map_err(|e| format!("{name}.png: {e}"))?;
                wardrobe::add(&data, &capes::assets(), &name, &b, d.slim_guess, "file", None)
            })();
            match r {
                Ok((id, n, dup)) => { if dup { toast_later(&ctx, format!("{n} is already in your wardrobe.")); } else { added += 1; } last = Some(id); }
                Err(e) => toast_later(&ctx, e),
            }
        }
        if let Some(id) = last {
            post(&ctx, move |app, ctx| {
                reload_list(app, ctx, Some(id));
                if added > 0 { app.toast(if added == 1 { "Added to your wardrobe. Hit Wear it to put it on.".to_string() } else { format!("Added {added} skins to your wardrobe.") }); }
            });
        }
    });
}

fn copy_from_player(app: &mut App, ctx: &egui::Context) {
    let data = app.paths.data.clone();
    let st = app.state::<St>();
    let name = st.player.trim().to_string();
    if name.is_empty() || st.copying { return; }
    st.copying = true;
    bg(ctx, move |ctx| {
        let r = wardrobe::from_name(&name).and_then(|(who, png, slim, url)| wardrobe::add(&data, &capes::assets(), &who, &png, slim, "player", Some(&url)));
        post(&ctx, move |app, ctx| {
            let st = app.state::<St>();
            st.copying = false;
            match r {
                Ok((id, n, dup)) => {
                    st.player.clear();
                    reload_list(app, ctx, Some(id));
                    app.toast(if dup { format!("{n}'s skin is already in your wardrobe.") } else { format!("Copied {n}'s skin into your wardrobe.") });
                }
                Err(e) => app.toast(e),
            }
        });
    });
}

fn redeem(app: &mut App) {
    let code = app.state::<St>().code.trim().to_string();
    if code.is_empty() { return; }
    let Some(u) = uuid(app) else { app.toast("Sign in with Microsoft first: cape codes belong to one account."); return };
    match capes::redeem(&u, &code) {
        Err(e) => app.toast(e),
        Ok(got) => {
            if !app.settings["capeCodes"].is_object() { app.settings["capeCodes"] = json!({}); }
            for (id, sig) in &got { app.settings["capeCodes"][id] = json!(sig); }
            app.persist();
            write_cape_codes(app);
            reload_ocapes(app);
            let first = got[0].0.clone();
            app.state::<St>().code.clear();
            if got.len() > 1 { app.state::<St>().ocape_want = Some(first); app.toast(format!("Unlocked {} capes. Pick one and hit Wear it.", got.len())); return; }
            if first == capes::BUNNY {
                let v = app.settings["pet"]["variant"].as_str().unwrap_or("storm").to_string();
                set_pet(app, true, Some(&v), None);
                app.state::<St>().pet_want = Some(v);
                app.toast("Unlocked the shoulder bunny. Hit Wear it to put it on.");
                return;
            }
            let name = app.state::<St>().ocapes.iter().find(|c| c.id == first).map(|c| c.name.clone()).unwrap_or_default();
            app.state::<St>().ocape_want = Some(first);
            app.toast(format!("Unlocked {name}. Hit Wear it to put it on."));
        }
    }
}

/// WEAR IT. This is the only place the Minecraft account is changed (skin upload and cape switch).
fn wear(app: &mut App, ctx: &egui::Context) {
    if app.state::<St>().busy { return; }
    if app.account().is_none() { app.sign_in(ctx); return; }
    if matches!(app.state::<St>().acct, Acct::Error(_) | Acct::None) { load_account(app, ctx); return; }
    let (skin, cape) = changes(app);
    if !skin && !cape { return; }
    let wo = worn_ocape(app);
    let (sh, file, data) = (app.shared.clone(), app.paths.data.join("account.bin"), app.paths.data.clone());
    let pet_cfg = app.settings["pet"].clone();
    let codes = app.settings["capeCodes"].clone();
    let st = app.state::<St>();
    let Some(e) = st.sel_item() else { return };
    let (entry, img) = (e.e.clone(), e.img.clone());
    let ocape = st.ocape_want.clone().unwrap_or(wo);
    let cape_id = st.cape_want.clone();
    let rare = st.ocapes.iter().find(|c| c.id == ocape).is_some_and(|c| c.rare);
    st.busy = true;
    bg(ctx, move |ctx| {
        let r = (|| -> Result<(Option<Profile>, Option<String>, String, Option<Profile>, Option<String>), String> {
            let a = fresh(&sh, &file)?;
            let (id, token) = (a["profile"]["id"].as_str().unwrap_or("").to_string(), a["mc"]["token"].as_str().unwrap_or("").to_string());
            let sig_of = |k: &str| codes[k].as_str().and_then(|s| { use base64::Engine; base64::engine::general_purpose::STANDARD.decode(s).ok() });
            let (mut prof, mut pet_worn) = (None, None);
            if skin {
                let sig = if !ocape.is_empty() && rare {
                    let s = sig_of(&ocape).filter(|s| capes::verify(&id, &ocape, s));
                    if s.is_none() { return Err("That cape is locked on this account. Redeem a code first.".into()); }
                    s
                } else { None };
                let pet = match sig_of(capes::BUNNY) {
                    Some(s) if pet_cfg["on"] == true && capes::verify(&id, capes::BUNNY, &s) =>
                        Some(capes::PetStamp { variant: pet_cfg["variant"].as_str().unwrap_or("skin").into(), sig: s, head: pet_cfg["seat"] == "head" }),
                    _ => None,
                };
                let png = std::fs::read(&entry.path).map_err(|e| e.to_string())?;
                let png = capes::stamp(&png, (!ocape.is_empty()).then(|| (ocape.as_str(), sig.as_deref())), pet.as_ref())?;
                let p = wardrobe::apply(&token, &png, entry.slim)?;
                if let Some(u) = &p.skin_url { wardrobe::remember_url(&data, &entry.hash, u); }
                pet_worn = Some(pet.map(|p| if p.head { format!("{}@head", p.variant) } else { p.variant }).unwrap_or_default());
                prof = Some(p);
            }
            let (cp, cape_err) = match &cape_id {
                Some(c) if cape => match wardrobe::set_cape(&token, (!c.is_empty()).then_some(c.as_str())) {
                    Ok(v) => (Some(v), None),
                    Err(e) if prof.is_some() => (None, Some(format!("Skin is on your account, but the cape didn't change: {e}"))),
                    Err(e) => return Err(e),
                },
                _ => (None, None),
            };
            Ok((prof, pet_worn, ocape, cp, cape_err))
        })();
        post(&ctx, move |app, ctx| {
            app.state::<St>().busy = false;
            match r {
                Err(e) => app.toast(e),
                Ok((prof, pet_worn, ocape, cp, cape_err)) => {
                    if let Some(e) = cape_err { app.toast(e); }
                    if let Some(p) = &prof {
                        store_profile(app, p);
                        app.settings["orbitCape"] = json!(ocape);
                        app.settings["orbitPet"] = json!(pet_worn.unwrap_or_default());
                        app.persist();
                        app.shared.lock().unwrap().skin = Some((img, entry.slim)); // the Play page's model
                    }
                    let running = app.busy();
                    let now = ctx.input(|i| i.time) as f32;
                    let st = app.state::<St>();
                    if let Some(p) = prof.as_ref().or(cp.as_ref()) {
                        let on: HashSet<String> = p.capes.iter().filter(|c| c.active).map(|c| c.id.clone()).collect();
                        for c in &mut st.capes { c.c.active = on.contains(&c.c.id); }
                    }
                    if let Some(p) = prof { st.current_id = Some(entry.id.clone()); st.profile = Some(p); st.ocape_want = None; st.pet_want = None; }
                    st.cape_want = None;
                    st.vel = 26f32.to_radians();
                    st.celebrate = now;
                    app.toast(format!("Suited up{}. Servers show it the next time you join{}", if skin { format!(" as {}", entry.name) } else { String::new() }, if running { "; restart Minecraft to see it yourself." } else { "." }));
                    reload_list(app, ctx, None);
                }
            }
        });
    });
}

// ---------------------------------------------------------------- look helpers

#[derive(Clone, Copy)]
struct Acc { h: f32, s: f32 }
impl Acc {
    fn c(&self, l: f32, a: f32) -> Color32 { let [r, g, b] = art::hsl_rgb(self.h, self.s, l); Color32::from_rgba_unmultiplied(r, g, b, (a.clamp(0.0, 1.0) * 255.0) as u8) }
    fn sk(&self) -> Color32 { self.c(0.66, 1.0) }
    fn deep(&self) -> Color32 { self.c(0.38, 1.0) }
    fn glow(&self, a: f32) -> Color32 { self.c(0.58, 0.42 * a) }
    /// near-black or white text, whichever reads on the accent button (skins.js inkFor)
    fn ink(&self) -> Color32 {
        let [r, g, b] = art::hsl_rgb(self.h, self.s, 0.48);
        let lin = |v: u8| { let v = v as f32 / 255.0; if v <= 0.03928 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) } };
        if 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b) > 0.3 { Color32::from_rgb(7, 18, 28) } else { Color32::WHITE }
    }
}
fn ease(x: f32) -> f32 { let x = x.clamp(0.0, 1.0); x * x * (3.0 - 2.0 * x) }

/// Soft radial glow: `inner` at the centre fading to nothing at the edge.
fn radial(p: &egui::Painter, c: Pos2, r: egui::Vec2, inner: Color32) {
    let mut m = egui::Mesh::default();
    m.colored_vertex(c, inner);
    let n = 48;
    for k in 0..=n { let a = k as f32 / n as f32 * std::f32::consts::TAU; m.colored_vertex(c + vec2(a.cos() * r.x, a.sin() * r.y), Color32::TRANSPARENT); }
    for k in 1..=n as u32 { m.add_triangle(0, k, k + 1); }
    p.add(m);
}
fn rounded_path(r: Rect, rad: f32) -> Vec<Pos2> {
    let mut pts = Vec::new();
    for (c, a0) in [(pos2(r.right() - rad, r.top() + rad), -90.0f32), (pos2(r.right() - rad, r.bottom() - rad), 0.0), (pos2(r.left() + rad, r.bottom() - rad), 90.0), (pos2(r.left() + rad, r.top() + rad), 180.0)] {
        for k in 0..=6 { let a = (a0 + k as f32 * 15.0).to_radians(); pts.push(c + vec2(a.cos(), a.sin()) * rad); }
    }
    pts.push(pts[0]);
    pts
}
fn no_sign(p: &egui::Painter, c: Pos2, col: Color32) {
    p.circle_stroke(c, 20.0, Stroke::new(3.0, col));
    let d = vec2(14.0, -14.0);
    p.line_segment([c - d * 1.05, c + d * 1.05], Stroke::new(3.0, col));
}
fn lock_icon(p: &egui::Painter, c: Pos2) {
    let body = Rect::from_center_size(c + vec2(0.0, 3.0), vec2(14.0, 10.0));
    p.rect_stroke(body, CornerRadius::same(2), Stroke::new(2.0, Color32::WHITE), egui::StrokeKind::Middle);
    let arc: Vec<Pos2> = (0..=10).map(|k| { let a = std::f32::consts::PI * (1.0 + k as f32 / 10.0); c + vec2(0.0, -2.0) + vec2(a.cos() * 4.5, a.sin() * 5.0) }).collect();
    let mut pts = vec![pos2(c.x - 4.5, body.top())];
    pts.extend(arc);
    pts.push(pos2(c.x + 4.5, body.top()));
    p.add(egui::Shape::line(pts, Stroke::new(2.0, Color32::WHITE)));
}
fn star(p: &egui::Painter, c: Pos2, r: f32, col: Color32) {
    let mut m = egui::Mesh::default();
    m.colored_vertex(c, col);
    for k in 0..=10 { let a = (k as f32 * 36.0 - 90.0).to_radians(); let rr = if k % 2 == 0 { r } else { r * 0.45 }; m.colored_vertex(c + vec2(a.cos(), a.sin()) * rr, col); }
    for k in 1..=10u32 { m.add_triangle(0, k, k + 1); }
    p.add(m);
}
fn para(ui: &mut egui::Ui, parts: &[(&str, bool)], width: f32) {
    let mut job = egui::text::LayoutJob::default();
    job.wrap.max_width = width;
    for (t, strong) in parts {
        let mut f = egui::TextFormat::simple(FontId::proportional(15.5), if *strong { TEXT } else { MUTED });
        f.line_height = Some(24.0);
        job.append(t, 0.0, f);
    }
    ui.scope(|ui| { ui.set_max_width(width); ui.label(job); });
}
fn kicker(ui: &mut egui::Ui, t: &str) {
    let spaced: String = t.to_uppercase().chars().flat_map(|c| [c, '\u{2009}']).collect();
    ui.label(RichText::new(spaced).size(11.5).strong().color(Color32::from_rgba_unmultiplied(232, 234, 237, 150)));
}
fn band_head(ui: &mut egui::Ui, k: &str, h2: &str, p: &[(&str, bool)], w: f32) {
    reveal(ui, ("sk-band", h2), |ui| {
        kicker(ui, k);
        ui.add_space(4.0);
        rise_title(ui, h2, display(42.0), TEXT);
        ui.add_space(6.0);
        para(ui, p, w);
    });
}

/// Dark rounded text field; Enter = true.
fn field(ui: &mut egui::Ui, text: &mut String, hint: &str, size: egui::Vec2, max: usize, acc: Acc) -> bool {
    let (rect, _) = ui.allocate_exact_size(size, Sense::hover());
    let (bg_slot, edge_slot) = (ui.painter().add(egui::Shape::Noop), ui.painter().add(egui::Shape::Noop));
    let resp = ui.put(rect.shrink2(vec2(13.0, 0.0)), egui::TextEdit::singleline(text).frame(egui::Frame::NONE).char_limit(max).hint_text(RichText::new(hint).color(DIM))
        .font(FontId::proportional(14.0)).text_color(TEXT).vertical_align(Align::Center).desired_width(f32::INFINITY));
    let p = ui.painter();
    let focus = resp.has_focus();
    p.set(bg_slot, egui::epaint::RectShape::filled(rect, CornerRadius::same(10), Color32::from_black_alpha(95)));
    p.set(edge_slot, egui::epaint::RectShape::stroke(rect, CornerRadius::same(10), Stroke::new(1.0, if focus { acc.c(0.66, 0.8) } else { Color32::from_white_alpha(22) }), egui::StrokeKind::Inside));
    resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter))
}

/// Quiet bordered button with an optional drawn icon; `primary` = soft white (selected chips).
fn btn(ui: &mut egui::Ui, label: &str, h: f32, font: f32, enabled: bool, primary: bool, icon: bool) -> egui::Response {
    let col = if primary { Color32::from_rgb(40, 42, 48) } else if enabled { TEXT } else { DIM };
    let g = ui.painter().layout_no_wrap(label.to_string(), FontId::proportional(font), col);
    let w = g.size().x + if icon { 46.0 } else { 28.0 };
    let (r, resp) = ui.allocate_exact_size(vec2(w, h), if enabled { Sense::click() } else { Sense::hover() });
    let hov = enabled && resp.hovered();
    let p = ui.painter();
    if primary {
        p.rect_filled(r, CornerRadius::same(9), Color32::from_rgb(222, 225, 230));
        let clip = p.with_clip_rect(r.shrink(1.0));
        let mut x = r.left() - h;
        while x < r.right() { clip.add(egui::Shape::convex_polygon(vec![pos2(x, r.bottom()), pos2(x + 5.0, r.bottom()), pos2(x + 5.0 + h * 0.6, r.top()), pos2(x + h * 0.6, r.top())], Color32::from_rgba_unmultiplied(200, 150, 170, 60), Stroke::NONE)); x += 12.0; }
    } else {
        p.rect_filled(r, CornerRadius::same(9), Color32::from_white_alpha(if hov { 16 } else { 9 }));
        p.rect_stroke(r, CornerRadius::same(9), Stroke::new(1.0, Color32::from_white_alpha(if hov { 44 } else { 26 })), egui::StrokeKind::Inside);
    }
    let mut x = r.left() + 14.0;
    if icon {
        let c = pos2(x + 7.0, r.center().y);
        let s = Stroke::new(1.6, col);
        p.line_segment([c + vec2(0.0, 3.0), c + vec2(0.0, -6.0)], s);
        p.add(egui::Shape::line(vec![c + vec2(-4.0, -2.0), c + vec2(0.0, -6.0), c + vec2(4.0, -2.0)], s));
        p.line_segment([c + vec2(-6.0, 7.0), c + vec2(6.0, 7.0)], s);
        x += 20.0;
    }
    p.galley(pos2(x, r.center().y - g.size().y / 2.0), g, col);
    resp
}

/// Equal-width segmented control in the skin's colour (sk-seg).
fn seg(ui: &mut egui::Ui, items: &[&str], sel: usize, w: f32, enabled: bool, acc: Acc) -> Option<usize> {
    let (r, _) = ui.allocate_exact_size(vec2(w, 36.0), Sense::hover());
    ui.painter().rect_filled(r, CornerRadius::same(11), Color32::from_white_alpha(6));
    ui.painter().rect_stroke(r, CornerRadius::same(11), Stroke::new(1.0, Color32::from_white_alpha(18)), egui::StrokeKind::Inside);
    let inner = r.shrink(3.0);
    let bw = (inner.width() - 3.0 * (items.len() - 1) as f32) / items.len() as f32;
    let mut out = None;
    for (i, it) in items.iter().enumerate() {
        let b = Rect::from_min_size(pos2(inner.left() + i as f32 * (bw + 3.0), inner.top()), vec2(bw, inner.height()));
        let resp = ui.interact(b, ui.id().with(("seg", it, i)), if enabled { Sense::click() } else { Sense::hover() });
        let on = sel == i;
        if on {
            ui.painter().rect_filled(b, CornerRadius::same(8), acc.c(0.5, 0.22));
            ui.painter().rect_stroke(b, CornerRadius::same(8), Stroke::new(1.0, acc.c(0.66, 0.6)), egui::StrokeKind::Inside);
        } else if enabled && resp.hovered() { ui.painter().rect_filled(b, CornerRadius::same(8), Color32::from_white_alpha(10)); }
        let col = if on { TEXT } else if enabled { MUTED } else { Color32::from_white_alpha(70) };
        ui.painter().text(b.center(), Align2::CENTER_CENTER, *it, FontId::proportional(12.5), col);
        if resp.clicked() && !on { out = Some(i); }
    }
    out
}

// ---------------------------------------------------------------- the page

pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32) {
    let ctx = ui.ctx().clone();
    let jobs: Vec<Job> = std::mem::take(&mut *inbox().lock().unwrap());
    for j in jobs { j(app, &ctx); }
    if !app.state::<St>().started {
        app.state::<St>().started = true;
        app.state::<St>().grants = if app.owner_pc { capes::grants() } else { vec![] };
        reload_list(app, &ctx, None);
        reload_ocapes(app);
        load_thumbs(&ctx);
        load_account(app, &ctx);
    } else if app.state::<St>().signed_in != app.account().is_some() {
        load_account(app, &ctx); // signed in or out on another page
    }
    // drop skins anywhere on this page
    let dropped: Vec<PathBuf> = ctx.input(|i| i.raw.dropped_files.iter().filter_map(|f| Some(f.path().to_path_buf()).filter(|p| !p.as_os_str().is_empty())).collect());
    if !dropped.is_empty() { add_files(app, &ctx, dropped); }

    // the page colour follows the selected skin (red-ish skins stay soft white: no red in Orbit)
    let (h, s) = {
        let st = app.state::<St>();
        let (h, s) = st.sel_item().map(|i| i.accent).unwrap_or((185.0, 0.38));
        let s = if !(18.0..=335.0).contains(&h) { 0.1 } else { s.min(0.38) };
        let (h, s) = (h, s); // the redesigns keep one colour
        st.hue = ctx.animate_value_with_time(Id::new("sk-hue"), h, 1.1);
        st.sat = ctx.animate_value_with_time(Id::new("sk-sat"), s, 1.1);
        (st.hue, st.sat)
    };
    let acc = Acc { h, s };
    let motion = app.motion();

    let pad = 12.0; // content is already inset 28: the page edge sits at 40 like web Orbit
    let side_w = (content.width() * 0.32).clamp(300.0, 380.0);
    let side = Rect::from_min_max(pos2(content.right() - pad - side_w, content.top()), pos2(content.right() - pad, content.bottom() - 15.0));
    let main = Rect::from_min_max(pos2(content.left(), content.top()), pos2(side.left() - 20.0, content.bottom()));

    side_panel(app, ui, side, t, acc, motion);

    ui.scope_builder(egui::UiBuilder::new().max_rect(main), |ui| {
        let mut sa = egui::ScrollArea::vertical().id_salt("skins-scroll").auto_shrink([false, false]);
        if let Some(y) = std::env::var("ORBIT_SKINS_SCROLL").ok().and_then(|v| v.parse::<f32>().ok()) { sa = sa.vertical_scroll_offset(y); }
        let o = sa.show(ui, |ui| {
            ui.horizontal(|ui| {
                ui.add_space(pad);
                ui.vertical(|ui| {
                    let w = main.width() - pad - 15.0;
                    ui.set_width(w);
                    main_column(app, ui, w, t, acc);
                });
            });
        });
        track_scroll(ui.ctx(), &o);
    });

    drop_hint(ui, content);
    if motion || app.state::<St>().busy { ctx.request_repaint(); }
}

/// A file dragged over the window.
fn drop_hint(ui: &mut egui::Ui, content: Rect) {
    if ui.ctx().input(|i| !i.raw.hovered_files.is_empty()) {
        let p = ui.painter();
        p.rect_filled(content, CornerRadius::ZERO, Color32::from_rgba_unmultiplied(4, 7, 10, 160));
        let b = Rect::from_center_size(content.center(), vec2(420.0, 170.0));
        p.rect_filled(b, CornerRadius::same(26), Color32::from_white_alpha(10));
        p.extend(egui::Shape::dashed_line(&rounded_path(b, 26.0), Stroke::new(2.0, Color32::from_white_alpha(120)), 8.0, 6.0));
        p.text(b.center() - vec2(0.0, 14.0), Align2::CENTER_CENTER, "Drop to add your skin", display(26.0), TEXT);
        p.text(b.center() + vec2(0.0, 22.0), Align2::CENTER_CENTER, "64 × 64 PNG, straight into your wardrobe", FontId::proportional(13.0), MUTED);
    }
}

// ---------------------------------------------------------------- right: the pinned preview + controls

fn side_panel(app: &mut App, ui: &mut egui::Ui, side: Rect, t: f32, acc: Acc, motion: bool) {
    let ctx = ui.ctx().clone();
    let card = Rect::from_min_max(pos2(side.left(), side.bottom() - 220.0), side.max);
    let name = acct_name(app).unwrap_or_else(|| { let o = app.settings["offlineName"].as_str().unwrap_or(""); if o.is_empty() { "Player".into() } else { o.into() } });
    let feet = card.top() - 28.0;
    let top = side.top() + 62.0;
    let model = Rect::from_min_max(pos2(side.center().x - 120.0, feet - (feet - top) * 34.0 / 34.5), pos2(side.center().x + 120.0, feet));
    let p = ui.painter().clone();
    let mid = pos2(side.center().x, (top + feet) / 2.0);
    let now = ctx.input(|i| i.time) as f32;

    // aura: breathing glow, slow rays, rising motes
    let st = app.state::<St>();
    let flare = (1.0 - (now - st.celebrate) / 1.2).clamp(0.0, 1.0);
    let breathe = if motion { 0.94 + 0.06 * (t * std::f32::consts::TAU / 5.0).cos() } else { 1.0 };
    let r = side.width() * 0.55 * breathe * (1.0 + 0.25 * flare);
    radial(&p, mid, vec2(r, r * 1.05), acc.glow(1.0 + 1.6 * flare));
    let rays = if motion { t * std::f32::consts::TAU / 40.0 } else { 0.0 };
    let rr = side.width() * 0.62;
    for k in 0..16 {
        let a0 = rays + k as f32 * 22.5f32.to_radians();
        let a1 = a0 + 4f32.to_radians();
        let mut m = egui::Mesh::default();
        let (c0, c1) = (acc.c(0.7, 0.09), Color32::TRANSPARENT);
        m.colored_vertex(mid, Color32::TRANSPARENT);
        m.colored_vertex(mid + vec2(a0.cos(), a0.sin()) * rr * 0.5, c0);
        m.colored_vertex(mid + vec2(a1.cos(), a1.sin()) * rr * 0.5, c0);
        m.colored_vertex(mid + vec2(a0.cos(), a0.sin()) * rr, c1);
        m.colored_vertex(mid + vec2(a1.cos(), a1.sin()) * rr, c1);
        m.add_triangle(0, 1, 2); m.add_triangle(1, 3, 4); m.add_triangle(1, 4, 2);
        p.add(m);
    }
    if motion {
        for k in 0..18u32 {
            let d = 5.0 + hash(k) * 6.0;
            let ph = ((t + hash(k + 50) * 11.0) / d).fract();
            let x = side.left() + side.width() * (0.06 + 0.88 * hash(k + 100));
            let y = feet - 10.0 - ph * 360.0;
            let a = if ph < 0.15 { ph / 0.15 * 0.85 } else if ph < 0.8 { 0.85 - (ph - 0.15) / 0.65 * 0.35 } else { 0.5 * (1.0 - (ph - 0.8) / 0.2) };
            let z = 3.0 + hash(k + 200) * 5.0;
            let rot = ph * 220f32.to_radians();
            let pts: Vec<Pos2> = (0..4).map(|i| { let an = rot + i as f32 * std::f32::consts::FRAC_PI_2 + std::f32::consts::FRAC_PI_4; pos2(x, y) + vec2(an.cos(), an.sin()) * z * 0.7 }).collect();
            p.add(egui::Shape::convex_polygon(pts, acc.c(0.66, a * 0.6), Stroke::NONE));
        }
    }

    // pedestal
    let ped = pos2(side.center().x, feet - 4.0);
    radial(&p, ped, vec2(115.0, 22.0), acc.c(0.5, 0.38));
    p.add(egui::Shape::ellipse_stroke(ped, vec2(118.0, 22.0), Stroke::new(6.0, acc.glow(0.5))));
    p.add(egui::Shape::ellipse_stroke(ped, vec2(115.0, 22.0), Stroke::new(2.0, acc.c(0.66, 0.8))));
    if motion {
        let ph = (t / 2.8).fract();
        let k = 0.7 + 0.8 * (1.0 - (1.0 - ph).powi(3));
        p.add(egui::Shape::ellipse_stroke(ped, vec2(115.0 * k, 22.0 * k), Stroke::new(2.0, acc.c(0.66, 0.9 * (1.0 - ph)))));
    }
    p.add(egui::Shape::ellipse_filled(ped, vec2(42.0, 7.0), Color32::from_black_alpha(120)));

    // the model: turntable, drag to spin
    let stage = Rect::from_min_max(pos2(side.left(), top), pos2(side.right(), feet + 10.0));
    let drag = ui.interact(stage, Id::new("sk-stage"), Sense::drag());
    let st = app.state::<St>();
    let dt = (t - st.last_t).clamp(0.0, 0.1);
    st.last_t = t;
    let frames = dt * 60.0;
    if drag.dragged() { st.vel = (drag.drag_delta().x * 0.6).to_radians(); st.yaw += st.vel; }
    else {
        st.vel *= 0.92f32.powf(frames);
        st.yaw += st.vel * frames;
        if motion && st.vel.abs() < 0.3f32.to_radians() && std::env::var("ORBIT_SKINS_YAW").is_err() { st.yaw += 0.22f32.to_radians() * frames; }
    }
    if drag.hovered() { ctx.set_cursor_icon(if drag.dragged() { egui::CursorIcon::Grabbing } else { egui::CursorIcon::Grab }); }
    draw_model(app, ui, &ctx, model, t, motion);

    // nametag
    let g = p.layout_no_wrap(name, FontId::proportional(15.0), Color32::WHITE);
    let tag = Rect::from_center_size(pos2(side.center().x, side.top() + 24.0), g.size() + vec2(20.0, 8.0));
    p.rect_filled(tag, CornerRadius::same(3), Color32::from_black_alpha(115));
    p.galley(tag.center() - g.size() / 2.0 + vec2(1.0, 1.0), g.clone(), Color32::from_black_alpha(150));
    p.galley(tag.center() - g.size() / 2.0, g, Color32::WHITE);

    // burst of square particles when a Wear it lands
    let st = app.state::<St>();
    let age = now - st.celebrate;
    if motion && age < 1.6 {
        for k in 0..36u32 {
            let delay = hash(k + 300) * 0.14;
            let ph = ease(((age - delay) / 1.3).clamp(0.0, 1.0));
            if age < delay { continue; }
            let a = hash(k + 400) * std::f32::consts::TAU;
            let d = 110.0 + hash(k + 500) * 170.0;
            let c = pos2(mid.x, model.top() + model.height() * 0.46) + vec2(a.cos() * d, a.sin() * d - 50.0) * ph;
            let z = (4.0 + hash(k + 600) * 9.0) * (0.3 + 0.7 * ph);
            p.rect_filled(Rect::from_center_size(c, vec2(z, z)), CornerRadius::ZERO, acc.c(0.66, if ph < 0.7 { 1.0 } else { (1.0 - ph) / 0.3 }));
        }
    }

    // ---- the controls card
    ui.scope_builder(egui::UiBuilder::new().max_rect(card), |ui| glass(ui, app.winter, |ui| controls(app, ui, acc)));
}

fn draw_model(app: &mut App, ui: &egui::Ui, ctx: &egui::Context, model: Rect, t: f32, motion: bool) {
    let (wo, wp, seat) = (worn_ocape(app), worn_pet(app), want_seat(app));
    let st = app.state::<St>();
    let Some(sel) = st.sel.clone() else { return };
    let want_o = st.ocape_want.clone().unwrap_or(wo);
    if !want_o.is_empty() { load_cape_tex(st, ctx, &want_o); }
    let ocape = st.cape_tex.get_mut(&want_o).map(|c| c.now(ctx, ctx.input(|i| i.time), motion));
    let want_p = st.pet_want.clone().unwrap_or(wp);
    if want_p == "skin" {
        if let Some(i) = st.items.iter_mut().find(|i| i.e.id == sel) { if i.bunny.is_none() { i.bunny = Some(tex(ctx, format!("bunny-{}", i.e.hash), &art::dress_bunny(&i.img), true)); } }
    }
    let Some(item) = st.sel_item() else { return };
    let a = if motion { t } else { 0.0 };
    let now = ctx.input(|i| i.time) as f32;
    let mut rig = crate::skin::Rig::still(item.e.slim);
    rig.layer = st.layer;
    rig.yaw = st.yaw;
    rig.pitch = 6f32.to_radians();
    rig.breathe = (a * 1.8).sin() * 0.12;
    let tau = std::f32::consts::TAU;
    match st.pose {
        1 => { let w = (a * tau / 0.9).sin() * 32f32.to_radians(); rig.limbs = [(w, 0.0), (-w, 0.0), (-w, 0.0), (w, 0.0)]; }
        2 => { rig.limbs[0] = (0.0, -(158.5 + 13.5 * (a * tau / 0.8).sin()).to_radians()); }
        _ => {}
    }
    // cape: an Orbit cape if one is picked, else the account cape being tried / worn
    let walk = st.pose == 1;
    let wave = |tex: egui::TextureId, glow: Option<egui::TextureId>| {
        let period = if walk { 0.9 } else { 2.4 };
        let mut w = [0f32; 16];
        for (i, x) in w.iter_mut().enumerate() {
            let s = (tau * (a + i as f32 * 0.13) / period).sin();
            *x = if i == 0 { 2.0 + 2.0 * s } else { 1.0 + 2.5 * s }.to_radians() * 0.55;
        }
        crate::skin::CapeDraw {
            tex, glow: glow.map(|g| (g, 0.75 + 0.25 * (a * tau / 3.0).sin().abs())),
            angle: if walk { 22f32 } else { 6.0 }.to_radians(), wave: w,
        }
    };
    if !want_o.is_empty() {
        if let Some((t, g)) = ocape { rig.cape = Some(wave(t, g)); }
    } else {
        let cid = st.cape_want.clone().unwrap_or_else(|| st.active_cape());
        if let Some(ct) = st.capes.iter().find(|c| c.c.id == cid).and_then(|c| c.tex.as_ref()) { rig.cape = Some(wave(ct.id(), None)); }
    }
    // the bunny and its emotes
    let emote = st.emote.filter(|(_, s)| now - s < 4.2);
    let pet_tex = if want_p == "skin" { item.bunny.clone() } else { st.pets.get(&want_p).cloned() };
    if let Some(pt) = pet_tex.filter(|_| !want_p.is_empty()) {
        let mut pd = crate::skin::PetDraw { tex: pt.id(), duck: want_p == "chick", head: seat == "head", lift: if motion { 0.3 + 0.3 * (a * tau / 2.6).sin() } else { 0.0 }, rot: [0.0; 3], paw: 0.0 };
        if let Some((e, s)) = emote {
            let k = now - s;
            match e {
                "hi" if k < 2.24 => pd.paw = (135.0 + 15.0 * (k * std::f32::consts::PI / 0.32).cos()).to_radians(),
                "dance" if k < 4.05 => { let x = (k * std::f32::consts::PI / 0.45).sin(); pd.lift = 2.0 + 2.0 * x; pd.rot[2] = (14.0 * x).to_radians(); }
                "bunnyflip" if k < 1.3 => { let e = ease(k / 1.3); pd.lift = 14.0 * (std::f32::consts::PI * e).sin(); pd.rot[0] = -tau * e; }
                "bunnyspin" if k < 1.4 => { let e = ease(k / 1.4); pd.lift = 10.0 * (std::f32::consts::PI * e).sin(); pd.rot[1] = 2.0 * tau * e; }
                _ => {}
            }
        }
        rig.pet = Some(pd);
    }
    if let Some((e, s)) = emote {
        let k = now - s;
        let units = 34.0 / model.height();
        match e {
            "backflip" if k < 1.0 => { let e = ease(k); rig.lift = 40.0 * units * (std::f32::consts::PI * e).sin(); rig.flip = -tau * e; }
            "spin" if k < 1.2 => { let e = ease(k / 1.2); rig.lift = 30.0 * units * (std::f32::consts::PI * e).sin(); rig.yaw += tau * e; }
            _ => {}
        }
    }
    let meshes = crate::skin::draw(item.tex.id(), model, &rig);
    ui.painter().extend(meshes.into_iter().map(egui::Shape::mesh));
}

fn controls(app: &mut App, ui: &mut egui::Ui, acc: Acc) {
    let ctx = ui.ctx().clone();
    let now = ctx.input(|i| i.time) as f32;
    let data = app.paths.data.clone();
    let (skin_ch, cape_ch) = changes(app);
    let signed = app.account().is_some();
    let name = acct_name(app).unwrap_or_default();
    let (wo, wp, ws, seat) = (worn_ocape(app), worn_pet(app), worn_seat(app), want_seat(app));
    let st = app.state::<St>();
    let Some(item) = st.sel_item() else { ui.label(RichText::new("Loading your wardrobe…").color(MUTED)); return };
    let (e, slim, builtin) = (item.e.clone(), item.e.slim, item.e.builtin);
    let w = ui.available_width();
    ui.spacing_mut().item_spacing.y = 10.0;

    // name (editable for your own skins) + where it came from
    let mut rename = None;
    ui.horizontal(|ui| {
        let tag = if Some(&e.id) == st.current_id.as_ref() { "On your account" } else {
            match e.source.as_str() { "orbit" => "Orbit original", "file" => "Uploaded", "player" => "Copied from a player", "account" => "Backed up from your account", _ => "Skin" }
        };
        let tg = ui.painter().layout_no_wrap(tag.to_uppercase().chars().flat_map(|c| [c, '\u{200A}']).collect(), FontId::proportional(10.0), acc.sk());
        let name_w = w - tg.size().x - 12.0;
        if builtin {
            let (r, _) = ui.allocate_exact_size(vec2(name_w, 26.0), Sense::hover());
            ui.painter().text(r.left_center(), Align2::LEFT_CENTER, &e.name, display(18.0), TEXT);
        } else {
            let edit = st.name_edit.get_or_insert_with(|| (e.id.clone(), e.name.clone()));
            if edit.0 != e.id { *edit = (e.id.clone(), e.name.clone()); }
            let r = ui.add_sized(vec2(name_w, 26.0), egui::TextEdit::singleline(&mut edit.1).frame(egui::Frame::NONE).char_limit(32).font(FontId::proportional(18.0)).text_color(TEXT));
            if r.hovered() || r.has_focus() { ui.painter().rect_stroke(r.rect.expand(3.0), CornerRadius::same(7), Stroke::new(1.0, if r.has_focus() { acc.sk() } else { Color32::from_white_alpha(30) }), egui::StrokeKind::Middle); }
            if r.lost_focus() && edit.1.trim() != e.name { rename = Some(edit.1.clone()); }
        }
        let (r, _) = ui.allocate_exact_size(vec2(ui.available_width(), 26.0), Sense::hover());
        ui.painter().galley(pos2(r.right() - tg.size().x, r.center().y - tg.size().y / 2.0), tg, acc.sk());
    });
    if let Some(n) = rename { match wardrobe::update(&data, &e.id, Some(&n), None) { Ok(()) => reload_list(app, &ctx, None), Err(er) => app.toast(er) } }
    let st = app.state::<St>();
    // Classic/Slim + Idle/Walk/Wave
    let (w1, w2) = ((w - 8.0) / 2.3, (w - 8.0) * 1.3 / 2.3);
    let mut model_pick = None;
    let mut pose_pick = None;
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 8.0;
        model_pick = seg(ui, &["Classic", "Slim"], slim as usize, w1, !builtin, acc);
        pose_pick = seg(ui, &POSES, st.pose, w2, true, acc);
    });
    if let Some(p) = pose_pick { st.pose = p; }
    if let Some(m) = model_pick { match wardrobe::update(&data, &e.id, None, Some(m == 1)) { Ok(()) => reload_list(app, &ctx, None), Err(er) => app.toast(er) } }
    let st = app.state::<St>();
    // outer layer + remove
    let mut removed = false;
    ui.horizontal(|ui| {
        ui.set_height(30.0);
        switch(ui, &mut st.layer);
        ui.label(RichText::new("Outer layer").size(13.0).strong().color(TEXT));
        if !builtin {
            ui.with_layout(egui::Layout::right_to_left(Align::Center), |ui| {
                let armed = now - st.remove_armed < 3.0;
                if btn(ui, if armed { "Click again to remove" } else { "Remove" }, 30.0, 12.5, true, false, false).clicked() {
                    if armed { st.remove_armed = -10.0; removed = true; } else { st.remove_armed = now; }
                }
            });
        }
    });

    if removed {
        match wardrobe::remove(&data, &e.id) {
            Ok(()) => { app.state::<St>().sel = None; app.toast(format!("{} went to the Recycle Bin.", e.name)); reload_list(app, &ctx, None); }
            Err(er) => app.toast(er),
        }
    }
    // WEAR IT
    let st = app.state::<St>();
    let (mut label, mut sub, mut mode) = ("WEAR IT".to_string(), String::new(), "");
    if st.busy { label = "SUITING UP".into(); sub = "Uploading to Minecraft".into(); mode = "busy"; }
    else if !signed { label = "SIGN IN TO WEAR".into(); sub = "Skins live on your Microsoft account".into(); }
    else if st.acct == Acct::Loading { label = "CHECKING".into(); sub = "Reading your Minecraft profile".into(); mode = "busy"; }
    else if let Acct::Error(er) = &st.acct { label = "TRY AGAIN".into(); sub = er.clone(); }
    else if !skin_ch && !cape_ch { label = "WEARING".into(); sub = format!("This is {name} right now"); mode = "worn"; }
    else {
        let want_o = st.ocape_want.clone().unwrap_or(wo.clone());
        let want_p = st.pet_want.clone().unwrap_or(wp.clone());
        let prof_slim = st.profile.as_ref().is_some_and(|p| p.slim);
        let mut bits = vec![];
        if skin_ch && (Some(&e.id) != st.current_id.as_ref() || slim != prof_slim) { bits.push(format!("{} · {}", e.name, if slim { "Slim" } else { "Classic" })); }
        if want_o != wo { bits.push(if want_o.is_empty() { "no Orbit cape".into() } else { format!("{} Orbit cape", st.ocapes.iter().find(|c| c.id == want_o).map(|c| c.name.as_str()).unwrap_or("")) }); }
        if want_p != wp || (!want_p.is_empty() && seat != ws) {
            bits.push(if want_p.is_empty() { "no pet".into() } else { format!("{} pet on your {seat}", capes::PET_VARIANTS.iter().find(|v| v.0 == want_p).map(|v| v.1).unwrap_or("")) });
        }
        if cape_ch { let c = st.cape_want.clone().unwrap_or_default(); bits.push(if c.is_empty() { "no cape".into() } else { format!("{} cape", st.capes.iter().find(|x| x.c.id == c).map(|x| x.c.alias.as_str()).unwrap_or("")) }); }
        sub = format!("{} → {name}", bits.join(" + "));
    }
    let (r, resp) = ui.allocate_exact_size(vec2(w, 64.0), Sense::click());
    let hov = ui.ctx().animate_bool_with_time(resp.id, resp.hovered() && mode.is_empty(), 0.15);
    let r = r.translate(vec2(0.0, -2.0 * hov));
    let p = ui.painter();
    let ink = if mode == "worn" { acc.sk() } else { acc.ink() };
    if mode == "worn" {
        grad(p, r.shrink(1.0), Color32::from_rgb(42, 48, 56), Color32::from_rgb(29, 34, 40), true);
        p.rect_stroke(r, CornerRadius::same(16), Stroke::new(1.0, acc.c(0.6, 0.5)), egui::StrokeKind::Inside);
    } else {
        for k in 1..=5 { p.rect_filled(r.translate(vec2(0.0, 6.0 + k as f32 * 2.0)).expand(k as f32 * 2.0), CornerRadius::same(18), acc.glow(0.18)); }
        let bright = if mode == "busy" { 0.85 } else { 1.0 + 0.08 * hov };
        let top = acc.c(0.56 * bright, 1.0);
        let bot = acc.c(0.40 * bright, 1.0);
        let mut m = egui::Mesh::default();
        let path = rounded_path(r, 16.0);
        let c = r.center();
        m.colored_vertex(c, top.lerp_to_gamma(bot, 0.5));
        for q in &path { m.colored_vertex(*q, top.lerp_to_gamma(bot, ((q.y - r.top()) / r.height()).clamp(0.0, 1.0))); }
        for k in 1..path.len() as u32 { m.add_triangle(0, k, k + 1); }
        p.add(m);
        p.line_segment([pos2(r.left() + 14.0, r.top() + 1.0), pos2(r.right() - 14.0, r.top() + 1.0)], Stroke::new(1.0, Color32::from_white_alpha(80)));
        p.line_segment([pos2(r.left() + 14.0, r.bottom() - 1.5), pos2(r.right() - 14.0, r.bottom() - 1.5)], Stroke::new(3.0, Color32::from_black_alpha(45)));
    }
    let ic = pos2(r.left() + 33.0, r.center().y);
    if mode == "worn" { p.add(egui::Shape::line(vec![ic + vec2(-8.0, 0.5), ic + vec2(-2.5, 6.0), ic + vec2(8.0, -5.5)], Stroke::new(2.6, ink))); }
    else { star(p, ic + vec2(0.0, 1.0), 12.0, Color32::from_black_alpha(50)); star(p, ic, 12.0, ink); }
    let tx = r.left() + 60.0;
    p.text(pos2(tx, r.center().y - 8.0), Align2::LEFT_CENTER, &label, display(21.0), ink);
    // "what → who": the glow build has no arrow glyph, so the arrow is drawn
    let sc = ink.gamma_multiply(0.8);
    let (what, who) = match sub.split_once(" → ") { Some((a, b)) => (a.to_string(), Some(b.to_string())), None => (sub.clone(), None) };
    let room = r.right() - tx - 14.0 - who.as_ref().map(|w| p.layout_no_wrap(w.clone(), FontId::proportional(11.5), sc).size().x + 22.0).unwrap_or(0.0);
    let mut what = what;
    while what.len() > 1 && p.layout_no_wrap(what.clone(), FontId::proportional(11.5), sc).size().x > room { what.pop(); while !what.is_char_boundary(what.len()) { what.pop(); } if !what.ends_with('…') { what.pop(); what.push('…'); } }
    let g = p.layout_no_wrap(what, FontId::proportional(11.5), sc);
    let y = r.center().y + 14.0;
    let x2 = tx + g.size().x;
    p.galley(pos2(tx, y - g.size().y / 2.0), g, sc);
    if let Some(who) = who {
        let a = pos2(x2 + 6.0, y);
        p.line_segment([a, a + vec2(10.0, 0.0)], Stroke::new(1.2, sc));
        p.add(egui::Shape::line(vec![a + vec2(6.5, -3.0), a + vec2(10.0, 0.0), a + vec2(6.5, 3.0)], Stroke::new(1.2, sc)));
        p.text(a + vec2(16.0, 0.0), Align2::LEFT_CENTER, who, FontId::proportional(11.5), sc);
    }
    if mode.is_empty() && resp.hovered() { ctx.set_cursor_icon(egui::CursorIcon::PointingHand); }
    if resp.clicked() && mode != "busy" && mode != "worn" { wear(app, &ctx); }
}

// ---------------------------------------------------------------- left: hero, wardrobe, capes, bunny, owner

fn main_column(app: &mut App, ui: &mut egui::Ui, w: f32, t: f32, acc: Acc) {
    ui.spacing_mut().item_spacing.y = 0.0;
    ui.add_space(24.0);
    reveal(ui, "sk-hero", |ui| {
    eyebrow(ui, "Skins · straight onto your Minecraft account");
    ui.add_space(10.0);
    // "Wear your legend." with a sheen running through the accent word
    let size = (w * 0.1).clamp(46.0, 74.0);
    let mut job = egui::text::LayoutJob::default();
    job.append("Wear your ", 0.0, egui::TextFormat::simple(display(size), TEXT));
    let word = "legend.";
    let n = word.chars().count() as f32;
    let shift = if app.motion() { (t / 5.0).fract() } else { 0.3 };
    for (i, ch) in word.chars().enumerate() {
        // linear-gradient(100deg, sk 0%, #fff 45%, sk 60%, deep 100%) at 220% width, sliding
        let u = ((i as f32 + 0.5) / n / 2.2 + shift).fract();
        let stops = [(0.0, acc.sk()), (0.45, Color32::from_rgb(255, 255, 255)), (0.6, acc.sk()), (1.0, acc.deep())];
        let col = stops.windows(2).find(|s| u >= s[0].0 && u <= s[1].0).map(|s| s[0].1.lerp_to_gamma(s[1].1, (u - s[0].0) / (s[1].0 - s[0].0))).unwrap_or(acc.sk());
        job.append(&ch.to_string(), 0.0, egui::TextFormat::simple(display(size), col));
    }
    let resp = ui.label(job);
    radial(ui.painter(), pos2(resp.rect.right() - size * 1.6, resp.rect.center().y), vec2(size * 2.4, size * 0.9), acc.glow(0.18));
    ui.add_space(12.0);
    para(ui, &[("Suit up as the Frost Knight, drop in a skin you made, or copy one from any player. Wear it puts it on your Microsoft account, so every server sees it the next time you join.", false)], 600.0f32.min(w));
    });

    // ---- wardrobe
    ui.add_space(52.0);
    band_head(ui, "Wardrobe", "Every look you own.", &[("Hover a skin to see its back, click it to try it on. The skin on your account is saved here the first time you open this page, so you can always switch back.", false)], 640.0f32.min(w));
    ui.add_space(22.0);
    skin_tools(app, ui, w, acc);
    ui.add_space(14.0);
    wardrobe_grid(app, ui, w, acc);

    // ---- Orbit capes
    ui.add_space(50.0);
    band_head(ui, "Orbit capes", "Capes only Orbit players see.", &[("Your Orbit cape rides inside your skin, so everyone playing on Orbit sees it on any server. Rare ones need a code from the Orbit owner. Players without Orbit see your normal cape.", false)], 640.0f32.min(w));
    ui.add_space(22.0);
    cape_code(app, ui, w, acc);
    ui.add_space(12.0);
    orbit_capes(app, ui, w, acc);

    // ---- shoulder bunny
    ui.add_space(30.0);
    kicker(ui, "Shoulder bunny");
    ui.add_space(8.0);
    bunny_words(ui, w);
    ui.add_space(18.0);
    pets(app, ui, w, acc);

    if app.owner_pc { ui.add_space(22.0); owner_panel(app, ui, w); }

    // ---- account capes
    if !app.state::<St>().capes.is_empty() {
        ui.add_space(50.0);
        band_head(ui, "Capes", "Capes on your account.", &[("Pick one to try it on the model, then hit Wear it.", false)], 640.0f32.min(w));
        ui.add_space(22.0);
        account_capes(app, ui, w, acc);
    }
    ui.add_space(60.0);
}

/// Copy a player's skin, upload one, open the folder (two rows when it is narrow).
fn skin_tools(app: &mut App, ui: &mut egui::Ui, w: f32, acc: Acc) {
    let ctx = ui.ctx().clone();
    if w < 460.0 {
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing.x = 7.0;
            let copying = app.state::<St>().copying;
            let enter = field(ui, &mut app.state::<St>().player, "Copy a player's skin", vec2(w - 100.0, 38.0), 16, acc);
            if candy_button(ui, if copying { "Copying…" } else { "Copy" }, vec2(93.0, 38.0)).clicked() || enter { copy_from_player(app, &ctx); }
        });
        return;
    }
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 7.0;
        let copying = app.state::<St>().copying;
        let rest = 93.0 + 127.0 + 104.0 + 7.0 * 3.0;
        let enter = field(ui, &mut app.state::<St>().player, "Copy a skin from any player's name", vec2((w - rest).max(160.0), 38.0), 16, acc);
        if candy_button(ui, if copying { "Copying…" } else { "Copy skin" }, vec2(93.0, 38.0)).clicked() || enter { copy_from_player(app, &ctx); }
        if btn(ui, "Upload PNG", 38.0, 13.5, true, false, true).clicked() {
            let ctx2 = ctx.clone();
            std::thread::spawn(move || { let f = wardrobe::win::pick_pngs(); if !f.is_empty() { post(&ctx2, move |app, ctx| add_files(app, ctx, f)); } });
        }
        if btn(ui, "Open folder", 38.0, 13.5, true, false, false).clicked() {
            let d = wardrobe::dir(&app.paths.data);
            let _ = std::fs::create_dir_all(&d);
            let _ = std::process::Command::new("explorer").arg(d).spawn();
        }
    });
}

fn cape_code(app: &mut App, ui: &mut egui::Ui, w: f32, acc: Acc) {
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 7.0;
        let enter = field(ui, &mut app.state::<St>().code, "Got a rare cape code? Paste it here", vec2(430.0f32.min(w - 90.0), 38.0), 4000, acc);
        if candy_button(ui, "Redeem", vec2(82.0, 38.0)).clicked() || enter { redeem(app); }
    });
}

fn bunny_words(ui: &mut egui::Ui, w: f32) {
    para(ui, &[("A bunny that rides on your shoulder, seen by every Orbit player. In game, hold ", false), ("B", true), (" and scroll to pick an emote: say hi, dance, backflips, Kamehameha, a lightning aura. Everyone on Orbit sees it live. Try them on the model above.", false)], 660.0f32.min(w));
}

fn wardrobe_grid(app: &mut App, ui: &mut egui::Ui, w: f32, acc: Acc) {
    let ctx = ui.ctx().clone();
    let now = ctx.input(|i| i.time) as f32;
    let st = app.state::<St>();
    // wearing first, then Orbit's own, then everything added (newest first)
    let mut order: Vec<usize> = (0..st.items.len()).collect();
    let cur = st.current_id.clone();
    order.sort_by_key(|&i| { let e = &st.items[i].e; (Some(&e.id) != cur.as_ref(), !e.builtin, -e.added) });
    let gap = 12.0;
    let cols = (((w + gap) / (166.0 + gap)).floor() as usize).max(1);
    let cw = (w - gap * (cols - 1) as f32) / cols as f32;
    let ch = 268.0;
    let n = order.len() + 1;
    let rows = n.div_ceil(cols);
    let (area, _) = ui.allocate_exact_size(vec2(w, rows as f32 * (ch + gap) - gap), Sense::hover());
    let mut clicked = None;
    let mut add = false;
    for k in 0..n {
        let r = Rect::from_min_size(area.min + vec2((k % cols) as f32 * (cw + gap), (k / cols) as f32 * (ch + gap)), vec2(cw, ch));
        reveal_at(ui, ("sk-card", k), r, |ui| lean(ui, ("sk-card", k), true, |ui| { let out = (|ui: &mut egui::Ui| {
        let resp = ui.interact(r, Id::new(("sk-card", k, if k == 0 { "add".to_string() } else { st.items[order[k - 1]].e.id.clone() })), Sense::click());
        let p = ui.painter();
        if k == 0 {
            // add a skin
            let hov = resp.hovered();
            p.rect_filled(r, CornerRadius::same(18), Color32::from_white_alpha(if hov { 14 } else { 7 }));
            p.extend(egui::Shape::dashed_line(&rounded_path(r, 18.0), Stroke::new(1.0, if hov { acc.sk() } else { Color32::from_white_alpha(52) }), 6.0, 5.0));
            let c = pos2(r.center().x, r.center().y - 30.0);
            let spin = ctx.animate_bool_with_time(resp.id.with("spin"), hov, 0.4);
            radial(p, c + vec2(0.0, 12.0), vec2(40.0, 30.0), acc.glow(0.7));
            p.circle_filled(c, 28.0 + 2.0 * spin, acc.deep());
            p.circle_filled(c - vec2(5.0, 6.0), 18.0 + spin, acc.sk().gamma_multiply(0.55));
            let a = spin * std::f32::consts::FRAC_PI_2;
            let (dx, dy) = (vec2(a.cos(), a.sin()) * 9.0, vec2(-a.sin(), a.cos()) * 9.0);
            p.line_segment([c - dx, c + dx], Stroke::new(2.6, Color32::WHITE));
            p.line_segment([c - dy, c + dy], Stroke::new(2.6, Color32::WHITE));
            p.text(pos2(r.center().x, c.y + 50.0), Align2::CENTER_CENTER, "Add a skin", FontId::proportional(15.0), TEXT);
            let g = p.layout("Drop a PNG anywhere in Orbit, or click to pick one".into(), FontId::proportional(12.0), DIM, 150.0);
            p.galley(pos2(r.center().x - g.size().x / 2.0, c.y + 66.0), g, DIM);
            if resp.clicked() { add = true; }
            if hov { ctx.set_cursor_icon(egui::CursorIcon::PointingHand); }
            return;
        }
        let it = &st.items[order[k - 1]];
        let ia = Acc { h: it.accent.0, s: if !(18.0..=335.0).contains(&it.accent.0) { 0.1 } else { it.accent.1.min(0.38) } };
        let sel = st.sel.as_ref() == Some(&it.e.id);
        let worn = cur.as_ref() == Some(&it.e.id);
        let hov = resp.hovered();
        let hv = ctx.animate_bool_with_time(resp.id.with("h"), hov, 0.25);
        if sel { for j in 1..=4 { p.rect_filled(r.translate(vec2(0.0, 6.0 + j as f32 * 2.0)).expand(j as f32 * 2.5), CornerRadius::same(20), ia.c(0.55, 0.05)); } }
        p.rect_filled(r, CornerRadius::same(18), GLASS);
        if hov { if let Some(m) = resp.hover_pos() { radial(&p.with_clip_rect(r), m, vec2(150.0, 150.0), ia.c(0.62, 0.2 * hv)); } }
        let border = if sel { ia.c(0.64, 0.95) } else if hov { ia.c(0.62, 0.45) } else { Color32::from_white_alpha(18) };
        p.rect_stroke(r, CornerRadius::same(18), Stroke::new(if sel { 1.6 } else { 1.0 }, border), egui::StrokeKind::Inside);
        // the stage: checkerboard, glow, the flat figure flipping to its back on hover
        let sr = Rect::from_min_size(r.min + vec2(11.0, 11.0), vec2(r.width() - 22.0, ch - 72.0));
        p.rect_filled(sr, CornerRadius::same(12), Color32::from_black_alpha(97));
        let clip = p.with_clip_rect(sr.shrink(1.0));
        let mut y = sr.top();
        let mut row = 0;
        while y < sr.bottom() {
            let mut x = sr.left() + if row % 2 == 0 { 0.0 } else { 8.0 };
            while x < sr.right() { clip.rect_filled(Rect::from_min_size(pos2(x, y), vec2(8.0, 8.0)), CornerRadius::ZERO, Color32::from_white_alpha(5)); x += 16.0; }
            y += 8.0; row += 1;
        }
        radial(&clip, pos2(sr.center().x, sr.top() + sr.height() * 0.36), vec2(sr.width() * 0.62, sr.height() * 0.62), ia.c(0.55, 0.34));
        let flip = ease(ctx.animate_bool_with_time(resp.id.with("flip"), hov, 0.8));
        let ang = flip * std::f32::consts::PI;
        let fig = Rect::from_center_size(sr.center(), vec2((ch - 98.0) / 2.0 * ang.cos().abs().max(0.02), ch - 98.0));
        let s = it.e.slim as usize;
        let tid = if ang > std::f32::consts::FRAC_PI_2 { it.back[s].id() } else { it.front[s].id() };
        p.image(tid, fig, Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)), Color32::WHITE.gamma_multiply(0.75 + 0.25 * ang.cos().abs()));
        // name + source
        let nc = if sel { ia.c(0.8, 1.0) } else { TEXT };
        let ng = p.layout_no_wrap(it.e.name.clone(), FontId::proportional(14.5), nc);
        let ng = if ng.size().x > r.width() - 28.0 { p.layout(it.e.name.chars().take(((r.width() - 28.0) / 7.6) as usize).collect::<String>() + "…", FontId::proportional(14.5), nc, f32::INFINITY) } else { ng };
        p.galley(pos2(r.left() + 14.0, sr.bottom() + 11.0), ng, nc);
        let src = if worn { "On your account" } else { match it.e.source.as_str() { "orbit" => "Orbit original", "file" => "Uploaded", "player" => "Copied from a player", "account" => "Backed up from your account", _ => "Skin" } };
        p.text(pos2(r.left() + 14.0, sr.bottom() + 33.0), Align2::LEFT_TOP, src, FontId::proportional(11.5), DIM);
        // badge
        let badge = if worn { Some(("WEARING", FILL, ON_ACCENT)) } else if it.e.builtin { Some(("ORBIT", ia.c(0.45, 1.0), Color32::WHITE)) } else { None };
        if let Some((txt, bgc, fg)) = badge {
            let g = p.layout_no_wrap(txt.chars().flat_map(|c| [c, '\u{200A}']).collect(), FontId::proportional(10.0), fg);
            let b = Rect::from_min_size(r.min + vec2(19.0, 19.0), g.size() + vec2(16.0, 6.0));
            p.rect_filled(b.translate(vec2(0.0, 3.0)), CornerRadius::same(7), Color32::from_black_alpha(60));
            p.rect_filled(b, CornerRadius::same(7), bgc);
            p.galley(b.min + vec2(8.0, 3.0), g, fg);
        }
        // just added: a ring flies off the card
        if let Some((fid, at)) = &st.flash { if *fid == it.e.id && now - at < 1.3 { let k = (now - at) / 1.3; p.rect_stroke(r.expand(22.0 * k), CornerRadius::same(18), Stroke::new(3.0, ia.c(0.62, 0.95 * (1.0 - k))), egui::StrokeKind::Outside); ctx.request_repaint(); } }
        if hov { ctx.set_cursor_icon(egui::CursorIcon::PointingHand); }
        if resp.clicked() { clicked = Some(it.e.id.clone()); }
        })(ui); (r, out) }));
    }
    if let Some(id) = clicked { st.sel = Some(id); }
    if add { let c = ctx.clone(); std::thread::spawn(move || { let f = wardrobe::win::pick_pngs(); if !f.is_empty() { post(&c, move |app, ctx| add_files(app, ctx, f)); } }); }
}

/// One cape-style tile: art, name, status line, optional RARE badge and lock. Returns the click.
#[allow(clippy::too_many_arguments)]
fn tile(ui: &mut egui::Ui, id: Id, at: Rect, acc: Acc, art: &dyn Fn(&egui::Painter, Rect), name: &str, status: &str, sel: bool, rare: bool, locked: bool, badge: bool) -> bool {
    reveal_at(ui, id, at, |ui| tile_body(ui, id, at, acc, art, name, status, sel, rare, locked, badge))
}
#[allow(clippy::too_many_arguments)]
fn tile_body(ui: &mut egui::Ui, id: Id, at: Rect, acc: Acc, art: &dyn Fn(&egui::Painter, Rect), name: &str, status: &str, sel: bool, rare: bool, locked: bool, badge: bool) -> bool {
    let resp = ui.interact(at, id, Sense::click());
    let lift = ui.ctx().animate_bool_with_time(id.with("lift"), resp.hovered(), 0.25);
    let r = at.translate(vec2(0.0, -3.0 * lift));
    let p = ui.painter();
    if sel { for j in 1..=4 { p.rect_filled(r.translate(vec2(0.0, 5.0 + j as f32 * 2.0)).expand(j as f32 * 2.0), CornerRadius::same(18), acc.glow(0.1)); } }
    p.rect_filled(r, CornerRadius::same(16), GLASS);
    let border = if sel { acc.sk() } else if rare { Color32::from_rgba_unmultiplied(255, 211, 92, 115) } else if resp.hovered() { Color32::from_white_alpha(40) } else { Color32::from_white_alpha(18) };
    p.rect_stroke(r, CornerRadius::same(16), Stroke::new(if sel { 1.6 } else { 1.0 }, border), egui::StrokeKind::Inside);
    let ar = Rect::from_min_size(r.min + vec2(10.0, 10.0), vec2(r.width() - 20.0, 120.0));
    p.rect_filled(ar, CornerRadius::same(10), Color32::from_black_alpha(90));
    radial(&p.with_clip_rect(ar), pos2(ar.center().x, ar.top() + 48.0), vec2(ar.width() * 0.7, 84.0), if rare { Color32::from_rgba_unmultiplied(255, 211, 92, 70) } else { acc.glow(1.0) });
    art(p, ar);
    if locked { lock_icon(p, pos2(ar.center().x, ar.center().y)); }
    p.text(pos2(r.center().x, ar.bottom() + 15.0), Align2::CENTER_CENTER, name, FontId::proportional(12.5), TEXT);
    if !status.is_empty() {
        p.text(pos2(r.center().x, ar.bottom() + 32.0), Align2::CENTER_CENTER, status.to_uppercase().chars().flat_map(|c| [c, '\u{200A}']).collect::<String>(), FontId::proportional(9.5), acc.sk());
    }
    if badge {
        let b = Rect::from_min_size(r.min + vec2(14.0, 14.0), vec2(36.0, 16.0));
        p.rect_filled(b.translate(vec2(0.0, 2.0)), CornerRadius::same(6), Color32::from_black_alpha(80));
        grad(p, b.shrink(0.5), Color32::from_rgb(255, 224, 138), Color32::from_rgb(227, 163, 58), true);
        p.text(b.center(), Align2::CENTER_CENTER, "R\u{200A}A\u{200A}R\u{200A}E", FontId::proportional(9.0), Color32::from_rgb(42, 26, 4));
    }
    if resp.hovered() { ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand); }
    resp.clicked()
}
fn tiles_area(ui: &mut egui::Ui, w: f32, n: usize, th: f32) -> (Rect, usize) {
    let cols = (((w + 10.0) / 134.0).floor() as usize).max(1);
    let rows = n.div_ceil(cols);
    let (a, _) = ui.allocate_exact_size(vec2(w, rows as f32 * (th + 10.0) - 10.0), Sense::hover());
    (a, cols)
}
fn tile_rect(a: Rect, cols: usize, k: usize, th: f32) -> Rect {
    let cw = 124.0;
    Rect::from_min_size(a.min + vec2((k % cols) as f32 * (cw + 10.0), (k / cols) as f32 * (th + 10.0)), vec2(cw, th))
}

fn orbit_capes(app: &mut App, ui: &mut egui::Ui, w: f32, acc: Acc) {
    let wo = worn_ocape(app);
    let st = app.state::<St>();
    let want = st.ocape_want.clone().unwrap_or(wo.clone());
    let th = 178.0;
    let n = st.ocapes.len() + 1;
    let (a, cols) = tiles_area(ui, w, n, th);
    let mut pick: Option<String> = None;
    let mut locked_click = None;
    for k in 0..n {
        let c = if k == 0 { None } else { Some(&st.ocapes[k - 1]) };
        let id = c.map(|c| c.id.clone()).unwrap_or_default();
        let locked = c.is_some_and(|c| !c.unlocked);
        let thumb = c.and_then(|c| st.thumbs.get(&c.id)).map(|t| t.id());
        let art = |p: &egui::Painter, ar: Rect| match thumb {
            Some(tid) => {
                let ir = Rect::from_center_size(ar.center(), vec2(60.0, 96.0));
                p.rect_filled(ir.translate(vec2(0.0, 8.0)).expand(3.0), CornerRadius::same(6), Color32::from_black_alpha(50));
                p.image(tid, ir, Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)), if locked { Color32::from_gray(80) } else { Color32::WHITE });
            }
            None if k == 0 => no_sign(p, ar.center(), DIM),
            None => {}
        };
        let status = if id == wo { "Wearing" } else if want == id { "Trying on" } else if locked { "Locked" } else { "" };
        if tile(ui, Id::new(("ocape", &id)), tile_rect(a, cols, k, th), acc, &art, c.map(|c| c.name.as_str()).unwrap_or("No Orbit cape"), status, want == id, c.is_some_and(|c| c.rare), locked, c.is_some_and(|c| c.rare)) {
            if locked { locked_click = c.map(|c| c.name.clone()); } else { pick = Some(id); }
        }
    }
    if let Some(p) = pick { st.ocape_want = Some(p); }
    if let Some(n) = locked_click { app.toast(format!("{n} is a rare cape. Paste the code the Orbit owner gave you.")); }
}

fn pets(app: &mut App, ui: &mut egui::Ui, w: f32, acc: Acc) {
    let wp = worn_pet(app);
    let seat = want_seat(app);
    let st = app.state::<St>();
    let want = st.pet_want.clone().unwrap_or(wp.clone());
    let unlocked = st.pet_unlocked;
    let th = 122.0;
    let n = capes::PET_VARIANTS.len() + 1;
    let cols = (((w + 10.0) / 134.0).floor() as usize).max(1);
    let (a, _) = ui.allocate_exact_size(vec2(w, n.div_ceil(cols) as f32 * (th + 10.0) - 10.0), Sense::hover());
    let mut pick = None;
    let sel_bunny = st.sel_item().and_then(|i| i.bunny.as_ref().map(|b| b.id()));
    for k in 0..n {
        let v = if k == 0 { None } else { Some(capes::PET_VARIANTS[k - 1]) };
        let id = v.map(|v| v.0).unwrap_or("");
        let locked = v.is_some() && !unlocked;
        let texid = v.and_then(|v| if v.0 == "skin" { sel_bunny } else { st.pets.get(v.0).map(|t| t.id()) });
        let r = tile_rect(a, cols, k, th);
        let resp = ui.interact(r, Id::new(("pet", id)), Sense::click());
        let lift = ui.ctx().animate_bool_with_time(resp.id.with("l"), resp.hovered(), 0.25);
        let r = r.translate(vec2(0.0, -3.0 * lift));
        let p = ui.painter();
        let sel = want == id;
        p.rect_filled(r, CornerRadius::same(16), GLASS);
        p.rect_stroke(r, CornerRadius::same(16), Stroke::new(if sel { 1.6 } else { 1.0 }, if sel { acc.sk() } else { Color32::from_rgba_unmultiplied(255, 211, 92, 100) }), egui::StrokeKind::Inside);
        let ar = Rect::from_center_size(pos2(r.center().x, r.top() + 40.0), vec2(60.0, 60.0));
        p.rect_filled(ar, CornerRadius::same(10), Color32::from_black_alpha(90));
        radial(&p.with_clip_rect(ar), ar.center(), vec2(42.0, 42.0), Color32::from_rgba_unmultiplied(255, 211, 92, 60));
        match texid {
            Some(t) => { p.image(t, Rect::from_center_size(ar.center(), vec2(56.0, 28.0)), Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)), if locked { Color32::from_gray(90) } else { Color32::WHITE }); }
            None if k == 0 => { let s = Stroke::new(2.4, DIM); p.circle_stroke(ar.center(), 16.0, s); p.line_segment([ar.center() + vec2(-11.0, 11.0), ar.center() + vec2(11.0, -11.0)], s); }
            None => { p.rect_stroke(Rect::from_center_size(ar.center(), vec2(56.0, 28.0)), CornerRadius::ZERO, Stroke::new(1.0, Color32::from_white_alpha(200)), egui::StrokeKind::Inside); }
        }
        if locked { lock_icon(p, ar.center()); }
        p.text(pos2(r.center().x, r.top() + 85.0), Align2::CENTER_CENTER, v.map(|v| v.1).unwrap_or("No bunny"), FontId::proportional(12.5), TEXT);
        let status = if id == wp { "Wearing" } else if sel { "Trying on" } else if locked { "Locked" } else { "" };
        p.text(pos2(r.center().x, r.top() + 104.0), Align2::CENTER_CENTER, status.to_uppercase().chars().flat_map(|c| [c, '\u{200A}']).collect::<String>(), FontId::proportional(9.5), acc.sk());
        if resp.clicked() { pick = Some((id.to_string(), locked)); }
    }
    if let Some((id, locked)) = pick {
        if locked { app.toast("The bunny is private. Paste the code the Orbit owner gave you."); }
        else { app.state::<St>().pet_want = Some(id.clone()); set_pet(app, !id.is_empty(), (!id.is_empty()).then_some(id.as_str()), None); }
    }
    // seats + emotes
    ui.add_space(14.0);
    let st = app.state::<St>();
    let has = !st.pet_want.clone().unwrap_or(wp).is_empty();
    let now = ui.ctx().input(|i| i.time) as f32;
    let mut seat_pick = None;
    ui.horizontal_wrapped(|ui| {
        ui.spacing_mut().item_spacing = vec2(8.0, 8.0);
        for (s, label) in [("shoulder", "Sits on shoulder"), ("head", "Sits on head")] {
            if btn(ui, label, 30.0, 12.0, has, seat == s, false).clicked() { seat_pick = Some(s); }
        }
        for (id, label) in EMOTES {
            let ok = has || id == "backflip" || id == "spin";
            if btn(ui, label, 30.0, 12.0, ok, false, false).clicked() { st.emote = Some((id, now)); }
        }
    });
    if let Some(s) = seat_pick { let want = app.state::<St>().pet_want.clone().unwrap_or(worn_pet(app)); set_pet(app, !want.is_empty(), (!want.is_empty()).then_some(want.as_str()), Some(s)); }
}

fn account_capes(app: &mut App, ui: &mut egui::Ui, w: f32, acc: Acc) {
    let st = app.state::<St>();
    let on = st.active_cape();
    let want = st.cape_want.clone().unwrap_or(on.clone());
    let th = 178.0;
    let n = st.capes.len() + 1;
    let (a, cols) = tiles_area(ui, w, n, th);
    let mut pick = None;
    for k in 0..n {
        let c = if k == 0 { None } else { Some(&st.capes[k - 1]) };
        let id = c.map(|c| c.c.id.clone()).unwrap_or_default();
        let thumb = c.and_then(|c| c.thumb.as_ref()).map(|t| t.id());
        let art = |p: &egui::Painter, ar: Rect| match thumb {
            Some(tid) => { p.image(tid, Rect::from_center_size(ar.center(), vec2(60.0, 96.0)), Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)), Color32::WHITE); }
            None => no_sign(p, ar.center(), DIM),
        };
        let status = if on == id { "Wearing" } else if want == id { "Trying on" } else { "" };
        if tile(ui, Id::new(("acape", &id)), tile_rect(a, cols, k, th), acc, &art, c.map(|c| c.c.alias.as_str()).unwrap_or("No cape"), status, want == id, false, false, false) { pick = Some(id); }
    }
    if let Some(p) = pick { st.cape_want = Some(p); st.ocape_want = Some(String::new()); }
}

/// Owner tools: only on the PC holding the Orbit signing key. Signing happens only when these buttons are pressed.
fn owner_panel(app: &mut App, ui: &mut egui::Ui, w: f32) {
    let ctx = ui.ctx().clone();
    let pw = w.min(706.0);
    let frame = egui::Frame::new().fill(Color32::from_rgba_premultiplied(14, 13, 10, 200)).stroke(Stroke::new(1.0, Color32::from_rgba_unmultiplied(255, 211, 92, 100))).corner_radius(CornerRadius::same(14)).inner_margin(egui::Margin::same(16));
    frame.show(ui, |ui| {
        ui.set_width(pw - 32.0);
        ui.spacing_mut().item_spacing.y = 12.0;
        let iw = pw - 32.0;
        ui.horizontal(|ui| {
            ui.vertical(|ui| {
                ui.spacing_mut().item_spacing.y = 3.0;
                ui.horizontal(|ui| {
                    let (b, _) = ui.allocate_exact_size(vec2(52.0, 18.0), Sense::hover());
                    grad(ui.painter(), b, Color32::from_rgb(255, 224, 138), Color32::from_rgb(227, 163, 58), true);
                    ui.painter().text(b.center(), Align2::CENTER_CENTER, "O\u{200A}W\u{200A}N\u{200A}E\u{200A}R", FontId::proportional(10.0), Color32::from_rgb(42, 26, 4));
                    ui.label(RichText::new("Rare cape codes").size(16.0).strong().color(TEXT));
                });
                ui.label(RichText::new("Only on this PC: it holds the Orbit signing key. Each code works on one account.").size(12.0).color(DIM));
            });
            ui.with_layout(egui::Layout::right_to_left(Align::Center), |ui| {
                if btn(ui, "Unlock all on my account", 36.0, 13.0, true, false, false).clicked() {
                    match (capes::owner_key(), app.account()) {
                        (None, _) => app.toast("Owner tools only work on the PC with the Orbit signing key."),
                        (_, None) => app.toast("Sign in with Microsoft first."),
                        (Some(key), Some(a)) => {
                            let (u, n) = (a["profile"]["id"].as_str().unwrap_or("").to_string(), a["profile"]["name"].as_str().unwrap_or("").to_string());
                            if !app.settings["capeCodes"].is_object() { app.settings["capeCodes"] = json!({}); }
                            let ids: Vec<String> = capes::catalog().into_iter().filter(|c| c.rare).map(|c| c.id).chain([capes::BUNNY.to_string()]).collect();
                            let mut grants = vec![];
                            for id in ids {
                                if let Ok(code) = capes::make_code(&key, &u, &id) {
                                    if let Ok((_, sig)) = capes::decode_code(&code) { use base64::Engine; app.settings["capeCodes"][&id] = json!(base64::engine::general_purpose::STANDARD.encode(sig)); }
                                    grants = capes::record_grant(json!({ "name": n, "uuid": u, "cape": id, "code": code, "at": auth::now_ms() }));
                                }
                            }
                            app.persist();
                            write_cape_codes(app);
                            reload_ocapes(app);
                            app.state::<St>().grants = grants;
                            app.toast("Every rare cape is unlocked on your account.");
                        }
                    }
                }
            });
        });
        let acc = Acc { h: 44.0, s: 0.6 };
        let picks: Vec<(String, String)> = std::iter::once((capes::BUNNY.to_string(), "Shoulder bunny".to_string())).chain(app.state::<St>().ocapes.iter().filter(|c| c.rare).map(|c| (c.id.clone(), c.name.clone()))).collect();
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing.x = 7.0;
            let st = app.state::<St>();
            let busy = st.granting;
            field(ui, &mut st.owner_name, "Player name", vec2(iw - 98.0 - 140.0 - 14.0, 38.0), 16, acc);
            if btn(ui, "Select all", 38.0, 12.5, true, false, false).clicked() {
                if picks.iter().all(|(id, _)| st.owner_ticks.contains(id)) { st.owner_ticks.clear(); } else { st.owner_ticks = picks.iter().map(|p| p.0.clone()).collect(); }
            }
            if candy_button(ui, if busy { "Gifting…" } else { "Gift ticked capes" }, vec2(140.0, 38.0)).clicked() && !busy {
                let who = st.owner_name.trim().to_string();
                let ids: Vec<String> = picks.iter().filter(|p| st.owner_ticks.contains(&p.0)).map(|p| p.0.clone()).collect();
                if who.is_empty() { return; }
                if ids.is_empty() { app.toast("Tick the capes to gift first."); return; }
                st.granting = true;
                bg(&ctx, move |ctx| {
                    let r = (|| -> Result<(String, Vec<String>, Vec<Value>), String> {
                        let key = capes::owner_key().ok_or("Owner tools only work on the PC with the Orbit signing key.")?;
                        let (pid, pname) = wardrobe::lookup_player(&who)?;
                        let (mut codes, mut grants) = (vec![], vec![]);
                        for id in &ids {
                            let code = capes::make_code(&key, &pid, id)?;
                            grants = capes::record_grant(json!({ "name": pname, "uuid": pid, "cape": id, "code": code, "at": auth::now_ms() }));
                            codes.push(code);
                        }
                        Ok((pname, codes, grants))
                    })();
                    post(&ctx, move |app, ctx| {
                        let st = app.state::<St>();
                        st.granting = false;
                        match r {
                            Ok((name, codes, grants)) => {
                                st.grants = grants; st.owner_name.clear(); st.owner_ticks.clear();
                                ctx.copy_text(codes.join("\n"));
                                app.toast(format!("{} cape{} for {name}: the code{} copied. They paste it all at once.", codes.len(), if codes.len() > 1 { "s" } else { "" }, if codes.len() > 1 { "s are" } else { " is" }));
                            }
                            Err(e) => app.toast(e),
                        }
                    });
                });
            }
        });
        // tickable chips
        let st = app.state::<St>();
        ui.horizontal_wrapped(|ui| {
            ui.spacing_mut().item_spacing = vec2(7.0, 8.0);
            for (id, name) in &picks {
                let on = st.owner_ticks.contains(id);
                let g = ui.painter().layout_no_wrap(name.clone(), FontId::proportional(13.0), TEXT);
                let (r, resp) = ui.allocate_exact_size(vec2(g.size().x + 44.0, 32.0), Sense::click());
                let p = ui.painter();
                p.rect_filled(r, CornerRadius::same(16), Color32::from_white_alpha(if resp.hovered() { 14 } else { 8 }));
                p.rect_stroke(r, CornerRadius::same(16), Stroke::new(1.0, Color32::from_white_alpha(28)), egui::StrokeKind::Inside);
                let b = Rect::from_center_size(pos2(r.left() + 17.0, r.center().y), vec2(13.0, 13.0));
                p.rect_filled(b, CornerRadius::same(3), if on { GOLD } else { Color32::from_black_alpha(80) });
                p.rect_stroke(b, CornerRadius::same(3), Stroke::new(1.0, Color32::from_white_alpha(90)), egui::StrokeKind::Inside);
                if on { p.add(egui::Shape::line(vec![b.center() + vec2(-3.5, 0.0), b.center() + vec2(-1.0, 3.0), b.center() + vec2(4.0, -3.0)], Stroke::new(1.8, Color32::from_rgb(42, 26, 4)))); }
                p.galley(pos2(r.left() + 31.0, r.center().y - g.size().y / 2.0), g, TEXT);
                if resp.clicked() { if on { st.owner_ticks.remove(id); } else { st.owner_ticks.insert(id.clone()); } }
            }
        });
        // recent names
        let mut recent: Vec<String> = vec![];
        for g in &st.grants { if let Some(n) = g["name"].as_str() { if !recent.iter().any(|r| r == n) { recent.push(n.into()); } } }
        recent.truncate(8);
        if !recent.is_empty() {
            ui.horizontal_wrapped(|ui| {
                ui.label(RichText::new("Recent:").size(11.5).color(DIM));
                for n in &recent { if btn(ui, n, 28.0, 11.5, true, false, false).clicked() { st.owner_name = n.clone(); } }
            });
        }
        // the codes made so far
        let names: HashMap<String, String> = picks.into_iter().collect();
        if st.grants.is_empty() { ui.label(RichText::new("No codes yet. Make one above.").size(12.0).color(DIM)); }
        let mut copy = None;
        ui.scope(|ui| {
            ui.spacing_mut().item_spacing.y = 5.0;
            for g in st.grants.iter().take(8) {
                let (r, _) = ui.allocate_exact_size(vec2(iw - 8.0, 46.0), Sense::hover());
                let p = ui.painter();
                p.rect_filled(r, CornerRadius::same(10), Color32::from_white_alpha(9));
                let cape = g["cape"].as_str().unwrap_or("");
                p.text(pos2(r.left() + 10.0, r.top() + 9.0), Align2::LEFT_TOP, g["name"].as_str().unwrap_or(""), FontId::proportional(13.0), TEXT);
                p.text(pos2(r.left() + 10.0, r.top() + 27.0), Align2::LEFT_TOP, names.get(cape).map(String::as_str).unwrap_or(cape), FontId::proportional(11.0), GOLD);
                let code = g["code"].as_str().unwrap_or("");
                let cw = r.width() - 200.0 - 76.0;
                let shown: String = if code.len() as f32 * 6.6 > cw { code.chars().take((cw / 6.6) as usize).collect::<String>() + "…" } else { code.into() };
                p.text(pos2(r.left() + 200.0, r.center().y), Align2::LEFT_CENTER, shown, FontId::new(11.0, FontFamily::Monospace), MUTED);
                let br = Rect::from_min_size(pos2(r.right() - 66.0, r.center().y - 15.0), vec2(56.0, 30.0));
                if ui.put(br, |ui: &mut egui::Ui| btn(ui, "Copy", 30.0, 12.0, true, false, false)).clicked() { copy = Some(code.to_string()); }
            }
        });
        if let Some(c) = copy { ctx.copy_text(c); app.toast("Code copied."); }
    });
}

/// Another account became active: start over next time this page shows.
pub(crate) fn forget(app: &mut App) { app.states.remove(&std::any::TypeId::of::<St>()); }
