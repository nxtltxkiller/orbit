// Orbit AI backend: the trainer process (ai/trainer.py, PyTorch), its status.json, and videos fed to it.
// Port of src/ai.js. The pilot (F8 in game) and the trainer talk through files in ~/.orbit/ai.
use super::super::tune::sh;
use serde_json::{Value, json};
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::Mutex;
use std::time::{Duration, SystemTime};

const FRAME: (u32, u32, u32) = (128, 72, 20); // w, h, fps: small grey frames, 20 a second like game ticks
const VIDEO_EXT: [&str; 5] = ["mp4", "mkv", "mov", "webm", "avi"];

fn home() -> PathBuf { PathBuf::from(std::env::var("USERPROFILE").unwrap_or_else(|_| ".".into())) }
pub fn dir(data: &Path) -> PathBuf { data.join("ai") }
fn videos_dir(data: &Path) -> PathBuf { dir(data).join("videos") }

/// ai/trainer.py: next to this exe, the installed Orbit, then the source tree.
fn trainer_py() -> Option<PathBuf> {
    let exe = std::env::current_exe().ok().and_then(|p| p.parent().map(Path::to_path_buf)).unwrap_or_default();
    let local = std::env::var("LOCALAPPDATA").map(PathBuf::from).unwrap_or_default();
    [exe.join("ai\\trainer.py"), local.join("Programs\\Orbit\\resources\\app\\ai\\trainer.py"), home().join("Downloads\\orbit\\ai\\trainer.py")].into_iter().find(|p| p.exists())
}
/// A Python with PyTorch: the one in settings (aiPython), else the brain project's venv.
pub fn python(custom: &str) -> Option<PathBuf> {
    [PathBuf::from(custom), home().join("Downloads\\brain\\.venv\\Scripts\\python.exe")].into_iter().find(|p| !p.as_os_str().is_empty() && p.exists())
}
fn ffmpeg() -> Option<PathBuf> { Some(home().join("Downloads\\clutch\\bin\\ffmpeg.exe")).filter(|p| p.exists()) }
fn ytdlp(data: &Path) -> PathBuf { data.join("tools\\yt-dlp") }

static TRAINER: Mutex<Option<Child>> = Mutex::new(None);
static EXTRACTING: Mutex<Vec<PathBuf>> = Mutex::new(Vec::new());
static DOWNLOADS: Mutex<Vec<(String, String, u32)>> = Mutex::new(Vec::new()); // (url, name, pct)

fn ours_running() -> bool {
    let mut t = TRAINER.lock().unwrap();
    if let Some(c) = t.as_mut() { if c.try_wait().ok().flatten().is_some() { *t = None; } }
    t.is_some()
}
/// A trainer started elsewhere keeps status.json fresh: never run two.
fn other_trainer(data: &Path) -> bool {
    std::fs::metadata(dir(data).join("status.json")).and_then(|m| m.modified()).ok().and_then(|m| SystemTime::now().duration_since(m).ok()).is_some_and(|d| d < Duration::from_secs(5))
}

/// Starts the trainer. Only from the Start training button.
pub fn start(data: &Path, custom_python: &str, log: impl Fn(String) + Send + Sync + 'static) -> Result<(), String> {
    if ours_running() || other_trainer(data) { return Ok(()); }
    let py = python(custom_python).ok_or("Training needs Python with PyTorch. Set its python.exe in settings (aiPython).")?;
    let script = trainer_py().ok_or("ai\\trainer.py is missing from this Orbit.")?;
    let d = dir(data);
    std::fs::create_dir_all(&d).map_err(|e| e.to_string())?;
    let _ = std::fs::remove_file(d.join("stop"));
    let mut child = Command::new(py).arg(&script).arg(&d).current_dir(script.parent().unwrap()).stdout(Stdio::piped()).stderr(Stdio::piped()).creation_flags(0x0800_0000)
        .spawn().map_err(|e| format!("Could not start the trainer: {e}"))?;
    let log = std::sync::Arc::new(log);
    for s in [child.stdout.take().map(|s| Box::new(s) as Box<dyn std::io::Read + Send>), child.stderr.take().map(|s| Box::new(s) as Box<dyn std::io::Read + Send>)].into_iter().flatten() {
        let log = log.clone();
        std::thread::spawn(move || { use std::io::BufRead; for l in std::io::BufReader::new(s).lines().map_while(Result::ok) { let l = l.trim().to_string(); if !l.is_empty() && !l.contains("offload-arch") { log(l); } } });
    }
    *TRAINER.lock().unwrap() = Some(child);
    Ok(())
}

/// Asks the trainer to stop after its current step (it checkpoints every update), then makes sure after 8 s.
pub fn stop(data: &Path) {
    let _ = std::fs::write(dir(data).join("stop"), "");
    let pid = TRAINER.lock().unwrap().as_ref().map(|c| c.id()); // this one, not one started again within the 8 s
    std::thread::spawn(move || { std::thread::sleep(Duration::from_secs(8)); let mut t = TRAINER.lock().unwrap(); if t.as_ref().map(|c| c.id()) == pid { if let Some(mut c) = t.take() { let _ = c.kill(); } } });
}

#[derive(Clone, Debug, Default)]
pub struct Video { pub name: String, pub ready: bool, pub watched: bool, pub working: bool, pub minutes: f64, pub progress: String }

pub fn videos(data: &Path) -> Vec<Video> {
    let vd = videos_dir(data);
    let ext = EXTRACTING.lock().unwrap().clone();
    let mut list: Vec<Video> = std::fs::read_dir(&vd).map(|r| r.flatten().map(|e| e.path()).filter(|p| p.extension().is_some_and(|x| VIDEO_EXT.contains(&x.to_string_lossy().to_lowercase().as_str()))).collect::<Vec<_>>()).unwrap_or_default()
        .into_iter().map(|v| {
            let meta: Option<Value> = std::fs::read_to_string(format!("{}.json", v.display())).ok().and_then(|t| serde_json::from_str(&t).ok());
            Video { name: v.file_name().unwrap().to_string_lossy().into_owned(), ready: meta.is_some(), watched: Path::new(&format!("{}.labels.npz", v.display())).exists(), working: ext.contains(&v),
                minutes: meta.map(|m| (m["frames"].as_f64().unwrap_or(0.0) / FRAME.2 as f64 / 60.0 * 10.0).round() / 10.0).unwrap_or(0.0), progress: String::new() }
        }).collect();
    list.sort_by(|a, b| a.name.cmp(&b.name));
    for (_, name, pct) in DOWNLOADS.lock().unwrap().iter() { list.push(Video { name: name.clone(), working: true, progress: format!("Downloading {pct}%"), ..Default::default() }); }
    list
}

/// Turns a video into raw grey frames for the video model (ffmpeg), then writes <video>.json.
fn extract(video: PathBuf) {
    let Some(ff) = ffmpeg() else { return };
    let meta = PathBuf::from(format!("{}.json", video.display()));
    if meta.exists() || EXTRACTING.lock().unwrap().contains(&video) { return; }
    EXTRACTING.lock().unwrap().push(video.clone());
    std::thread::spawn(move || {
        let out = PathBuf::from(format!("{}.frames", video.display()));
        let ok = Command::new(ff).args(["-v", "error", "-y", "-i"]).arg(&video).args(["-vf", &format!("fps={},scale={}:{},format=gray", FRAME.2, FRAME.0, FRAME.1), "-f", "rawvideo"]).arg(&out)
            .creation_flags(0x0800_0000).status().is_ok_and(|s| s.success());
        if ok { if let Ok(m) = std::fs::metadata(&out) { let _ = std::fs::write(&meta, json!({ "w": FRAME.0, "h": FRAME.1, "fps": FRAME.2, "frames": m.len() / (FRAME.0 * FRAME.1) as u64 }).to_string()); } }
        EXTRACTING.lock().unwrap().retain(|v| v != &video);
    });
}

/// Windows' file picker (through PowerShell; no extra crate), then copies each video in and reads its frames.
pub fn add_videos(data: &Path) -> Result<usize, String> {
    let out = sh::ps("Add-Type -AssemblyName System.Windows.Forms; $d = New-Object System.Windows.Forms.OpenFileDialog; $d.Title = 'Feed Orbit AI videos'; $d.Multiselect = $true; $d.Filter = 'Videos|*.mp4;*.mkv;*.mov;*.webm;*.avi'; if ($d.ShowDialog() -eq 'OK') { $d.FileNames }");
    let files: Vec<PathBuf> = out.lines().map(str::trim).filter(|l| !l.is_empty()).map(PathBuf::from).filter(|p| p.exists()).collect();
    let vd = videos_dir(data);
    std::fs::create_dir_all(&vd).map_err(|e| e.to_string())?;
    for f in &files {
        let dst = vd.join(f.file_name().unwrap());
        if !dst.exists() { std::fs::copy(f, &dst).map_err(|e| e.to_string())?; }
        extract(dst);
    }
    Ok(files.len())
}

/// Downloads YouTube links with yt-dlp (360p, no audio), then reads their frames.
pub fn add_links(data: &Path, text: &str, custom_python: &str) -> Result<usize, String> {
    let links: Vec<String> = text.split_whitespace().filter(|u| (u.starts_with("https://") || u.starts_with("http://")) && (u.contains("youtube.com/") || u.contains("youtu.be/"))).map(str::to_string).collect();
    if links.is_empty() { return Err("Paste a YouTube link (youtube.com or youtu.be).".into()); }
    let py = python(custom_python);
    let yd = ytdlp(data);
    let (Some(py), true) = (py, yd.exists()) else { return Err(format!("YouTube links need yt-dlp in {}", yd.display())) };
    let vd = videos_dir(data);
    std::fs::create_dir_all(&vd).map_err(|e| e.to_string())?;
    for url in &links {
        if DOWNLOADS.lock().unwrap().iter().any(|d| &d.0 == url) { continue; }
        DOWNLOADS.lock().unwrap().push((url.clone(), url.clone(), 0));
        let (py, yd, vd, url) = (py.clone(), yd.clone(), vd.clone(), url.clone());
        std::thread::spawn(move || {
            let child = Command::new(py).args(["-m", "yt_dlp", "--js-runtimes", "node", "--no-playlist", "--restrict-filenames", "--no-overwrites", "-f", "bv*[height<=360]/b[height<=360]/b", "-o"])
                .arg(vd.join("%(title).60B [%(id)s].%(ext)s")).args(["--print", "before_dl:TITLE %(title)s", "--print", "after_move:FILE %(filepath)s", "--progress", "--newline", "--progress-template", "download:PCT %(progress._percent)d", &url])
                .env("PYTHONPATH", &yd).stdout(Stdio::piped()).stderr(Stdio::null()).creation_flags(0x0800_0000).spawn();
            if let Ok(mut c) = child {
                use std::io::BufRead;
                for l in std::io::BufReader::new(c.stdout.take().unwrap()).lines().map_while(Result::ok) {
                    let mut d = DOWNLOADS.lock().unwrap();
                    let Some(job) = d.iter_mut().find(|j| j.0 == url) else { continue };
                    if let Some(t) = l.strip_prefix("TITLE ") { job.1 = t.into(); job.2 = 0; }
                    else if let Some(p) = l.strip_prefix("PCT ") { job.2 = p.trim().parse().unwrap_or(0); }
                    else if let Some(f) = l.strip_prefix("FILE ") { drop(d); extract(PathBuf::from(f.trim())); }
                }
                let _ = c.wait();
            }
            DOWNLOADS.lock().unwrap().retain(|j| j.0 != url);
        });
    }
    Ok(links.len())
}

/// status.json plus what this Orbit knows (trainer running, python, ffmpeg, videos).
pub fn status(data: &Path, custom_python: &str) -> (Value, Vec<Video>) {
    let mut s: Value = std::fs::read_to_string(dir(data).join("status.json")).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or(json!({}));
    if !s.is_object() { s = json!({}); }
    s["trainerRunning"] = (ours_running() || other_trainer(data)).into();
    s["python"] = python(custom_python).is_some().into();
    s["ffmpeg"] = ffmpeg().is_some().into();
    (s, videos(data))
}
