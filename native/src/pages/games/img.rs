// Web images (game covers, panorama previews, Modrinth icons, player faces): fetched by a few worker
// threads, kept on disk for a week (~/.orbit/native-cache/img), decoded and shrunk off the UI thread.
use eframe::egui::{self, ColorImage, TextureHandle};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::mpsc::{Receiver, Sender, channel};
use std::sync::{Arc, Mutex};
use std::time::Duration;

enum Slot { Loading, Ready(TextureHandle), Failed }

#[derive(Default)]
pub(crate) struct Images {
    map: HashMap<String, Slot>,
    tx: Option<Sender<(String, u32)>>,
    done: Arc<Mutex<Vec<(String, Option<ColorImage>)>>>,
}

const WORKERS: usize = 6;

fn cache_file(dir: &std::path::Path, url: &str) -> PathBuf { dir.join(format!("{:x}.img", md5::compute(url.as_bytes()))) }

/// Downloads (or reads from cache) and decodes one image, shrunk so its longer side is at most `max` px.
fn fetch(dir: &std::path::Path, url: &str, max: u32) -> Option<ColorImage> {
    let f = cache_file(dir, url);
    let fresh = std::fs::metadata(&f).ok().and_then(|m| m.modified().ok()).and_then(|t| t.elapsed().ok()).is_some_and(|age| age < Duration::from_secs(7 * 86400));
    let bytes = match fresh.then(|| std::fs::read(&f).ok()).flatten() {
        Some(b) => b,
        None => {
            let b = crate::net::get_bytes(url).ok().or_else(|| std::fs::read(&f).ok())?;
            if image::guess_format(&b).is_ok() { let _ = std::fs::create_dir_all(dir); let _ = std::fs::write(&f, &b); }
            b
        }
    };
    let img = image::load_from_memory(&bytes).ok()?;
    let img = if img.width().max(img.height()) > max { img.resize(max, max, image::imageops::FilterType::Triangle) } else { img };
    let rgba = img.to_rgba8();
    Some(ColorImage::from_rgba_unmultiplied([rgba.width() as usize, rgba.height() as usize], rgba.as_raw()))
}

impl Images {
    /// The texture for `url` once loaded (None while loading or if it failed). `max` caps the decoded size.
    pub(crate) fn get(&mut self, ctx: &egui::Context, data_dir: &std::path::Path, url: &str, max: u32) -> Option<TextureHandle> {
        if url.is_empty() { return None; }
        let done: Vec<_> = self.done.lock().unwrap().drain(..).collect();
        for (u, img) in done {
            let slot = match img { Some(i) => Slot::Ready(ctx.load_texture(&u, i, egui::TextureOptions::LINEAR)), None => Slot::Failed };
            self.map.insert(u, slot);
        }
        match self.map.get(url) {
            Some(Slot::Ready(t)) => return Some(t.clone()),
            Some(_) => return None,
            None => {}
        }
        if self.tx.is_none() {
            let (tx, rx) = channel::<(String, u32)>();
            let rx: Arc<Mutex<Receiver<(String, u32)>>> = Arc::new(Mutex::new(rx));
            let dir = data_dir.join("native-cache").join("img");
            for _ in 0..WORKERS {
                let (rx, done, ctx, dir) = (rx.clone(), self.done.clone(), ctx.clone(), dir.clone());
                std::thread::spawn(move || loop {
                    let Ok((url, max)) = rx.lock().unwrap().recv() else { return };
                    let img = fetch(&dir, &url, max);
                    done.lock().unwrap().push((url, img));
                    ctx.request_repaint();
                });
            }
            self.tx = Some(tx);
        }
        self.map.insert(url.to_string(), Slot::Loading);
        let _ = self.tx.as_ref().unwrap().send((url.to_string(), max));
        None
    }
}
