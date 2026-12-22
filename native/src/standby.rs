// Instant start: with the switch on the Play screen on, Minecraft starts hidden as soon as Orbit opens and sleeps at its
// title screen (agent Standby.java: no window, no frames, no CPU). Play then only has to say "go" on its standard input:
// 0.01 s instead of ~9. Pressed before it is ready, the game shows itself as it is and keeps its head start.
//
// The waiting game was started from the settings and files of that moment. Anything that changes them (another renderer,
// account, setup; opening Mods, Modpacks, Tune, Speedrun or LiquidRebounce) ends it first, and a new one starts once you are done.
use crate::{App, State, launch, pages, sys};
use crate::pages::Page;
use eframe::egui;
use serde_json::Value;
use std::sync::{Arc, Condvar, Mutex};
use std::sync::atomic::{AtomicUsize, Ordering::Relaxed};
use std::time::{Duration, Instant};

#[derive(Clone)]
enum Say { Wait, Go { server: String, pressed: Instant, close: bool }, Stop }

/// Between the Play button and the thread that owns the waiting game (main.rs play).
pub struct Gate { say: Mutex<Say>, cv: Condvar }
pub struct Pressed { pub server: String, pub at: Instant, pub close: bool }
impl Gate {
    pub fn going(&self) -> bool { matches!(*self.say.lock().unwrap(), Say::Go { .. }) }
    fn waiting(&self) -> bool { matches!(*self.say.lock().unwrap(), Say::Wait) }
    /// False: it has been told something already. The first word counts: a game being ended cannot be handed over any more, nor the other way round.
    fn tell(&self, s: Say) -> bool { let mut n = self.say.lock().unwrap(); if !matches!(*n, Say::Wait) { return false; } *n = s; self.cv.notify_all(); true }
    /// Until Play (Ok), or the end: Orbit does not want it any more, or `dead` says the game is gone (Err).
    pub fn wait(&self, mut dead: impl FnMut() -> bool) -> Result<Pressed, ()> {
        let mut s = self.say.lock().unwrap();
        loop {
            match &*s { Say::Go { server, pressed, close } => return Ok(Pressed { server: server.clone(), at: *pressed, close: *close }), Say::Stop => return Err(()), Say::Wait => {} }
            s = self.cv.wait_timeout(s, Duration::from_millis(300)).unwrap().0;
            if matches!(*s, Say::Wait) && dead() { return Err(()); }
        }
    }
}

struct Warm { gate: Arc<Gate>, key: String, pid: u32, ready: bool, since: Instant, over: bool }
static NOW: Mutex<Option<Warm>> = Mutex::new(None);

#[derive(PartialEq, Clone, Copy, Debug)]
pub enum Status { Off, Loading, Ready, NoRoom }

fn enabled(s: &Value) -> bool { s["instantStart"].as_bool().unwrap_or(sys::mem_mb().1 >= 15_000) }
/// What the waiting game was started with. The game's own values in the files do not count: only Orbit changes these.
fn key(app: &App) -> String {
    const KEYS: [&str; 19] = ["renderer", "ramMb", "javaPath", "extraJvmArgs", "stutterMeter", "gc", "fixedHeap", "fpsPreset", "fsrMod", "overrides", "gameVersion", "loaderVersion", "capeCodes",
        "menuBackgrounds", "bgShuffle", "menuFont", "setup", "offlineName", "weakPc"];
    let id = app.account().map(|a| a["profile"]["id"].as_str().unwrap_or("").to_string()).unwrap_or_default();
    KEYS.iter().map(|k| app.settings[*k].to_string()).chain([app.offline.to_string(), app.bot.to_string(), id]).collect::<Vec<_>>().join("\n")
}
/// Pages that write into the game's folder: no game may sleep there with its files open.
fn quiet_page(p: Page) -> bool { !matches!(p, Page::Mods | Page::Packs | Page::Tune | Page::Speedrun | Page::Rebounce) }
/// Only a game with Orbit's agent can be hidden (launch.rs: this version, and the meter carries the hooks).
fn can_hide(app: &App) -> bool { app.paths.agent.is_some() && app.settings["stutterMeter"] != false && app.settings["gameVersion"].as_str().unwrap_or("1.21.11") == "1.21.11" }
fn need_mb(s: &Value) -> u64 { s["ramMb"].as_u64().unwrap_or(4096) + 1500 }

/// The waiting game signed in with this account's token, which servers refuse once it has run out: a new one is started before that.
fn sign_in_ends(app: &App) -> bool { !app.offline && app.account().is_some_and(|a| a["mc"]["expiresAt"].as_i64().is_some_and(|t| t - crate::auth::now_ms() < 10 * 60 * 1000)) }

pub fn status(app: &App) -> Status {
    if !enabled(&app.settings) { return Status::Off; }
    match &*NOW.lock().unwrap() {
        Some(w) if !w.over => if w.ready { Status::Ready } else { Status::Loading },
        _ => if app.mem.0 < need_mb(&app.settings) { Status::NoRoom } else { Status::Off },
    }
}
pub fn toggle(app: &mut App) {
    let on = !enabled(&app.settings);
    app.settings["instantStart"] = on.into();
    app.persist();
    if !on { std::thread::spawn(stop); }
}
pub fn is_enabled(app: &App) -> bool { enabled(&app.settings) }

/// Every frame. Starts the waiting game when nothing speaks against it, ends it when it no longer fits.
pub fn tick(app: &mut App, ctx: &egui::Context) {
    static LAST: Mutex<Option<(String, Instant)>> = Mutex::new(None);   // the settings, and since when they are like this
    static LOOKED: Mutex<Option<Instant>> = Mutex::new(None);
    static AGAIN: Mutex<Option<Instant>> = Mutex::new(None);            // one was just ended: not at once again
    static FAILS: Mutex<Option<(String, u32, Instant)>> = Mutex::new(None);   // ended by itself with these settings, how often, when
    if std::env::var_os("ORBIT_SHOT").is_some() || std::env::var_os("ORBIT_NO_STANDBY").is_some() { return; }
    { let mut l = LOOKED.lock().unwrap(); if l.is_some_and(|t| t.elapsed() < Duration::from_millis(100)) { return; } *l = Some(Instant::now()); }
    let on = enabled(&app.settings) && quiet_page(app.page) && can_hide(app) && PAUSED.load(Relaxed) == 0;
    if on { ctx.request_repaint_after(Duration::from_secs(1)); }
    let k = key(app);
    let since = { let mut l = LAST.lock().unwrap(); if l.as_ref().is_none_or(|x| x.0 != k) { *l = Some((k.clone(), Instant::now())); } l.as_ref().unwrap().1 };
    let end = { let n = NOW.lock().unwrap(); n.as_ref().is_some_and(|w| !w.over && !w.gate.going() && (!on || w.key != k || w.since.elapsed() > Duration::from_secs(12 * 3600) || w.since.elapsed() > Duration::from_secs(900) && sign_in_ends(app))) };
    if end { std::thread::spawn(stop); *AGAIN.lock().unwrap() = Some(Instant::now() + Duration::from_secs(3)); return; }
    { let mut n = NOW.lock().unwrap();
      if let Some(w) = n.as_ref() { if !w.over { return; } if w.gate.waiting() {   // it ended by itself (a broken mod, no internet): two more tries, then not until something changes
          let mut f = FAILS.lock().unwrap(); let n = f.as_ref().filter(|f| f.0 == w.key).map_or(1, |f| f.1 + 1);
          *f = Some((w.key.clone(), n, Instant::now()));
      } *n = None; return; } }
    if !on || app.busy() || app.games_running() > 0 || since.elapsed() < Duration::from_millis(1200) || app.mem.0 < need_mb(&app.settings) { return; }
    if AGAIN.lock().unwrap().is_some_and(|t| t > Instant::now()) { return; }
    if FAILS.lock().unwrap().as_ref().is_some_and(|f| f.0 == k && (f.1 >= 3 || f.2.elapsed() < Duration::from_secs(120))) { return; }
    if !app.offline && app.account().is_none() || !pages::pack_chosen(&app.settings) || !launch::complete(&app.paths, app.settings["gameVersion"].as_str().unwrap_or("1.21.11"), "") { return; }
    let gate = Arc::new(Gate { say: Mutex::new(Say::Wait), cv: Condvar::new() });
    *NOW.lock().unwrap() = Some(Warm { gate: gate.clone(), key: k, pid: 0, ready: false, since: Instant::now(), over: false });
    let (p, mut s, sh, c, off, bot) = (app.paths.clone(), app.settings.clone(), app.shared.clone(), ctx.clone(), app.offline, app.bot);
    s["standby"] = true.into();
    crate::keep_game(std::thread::spawn(move || { crate::play(p, s, sh, c, off, String::new(), bot, None, Some(gate)); if let Some(w) = NOW.lock().unwrap().as_mut() { w.over = true; } }), app);
}

/// Play: hands the waiting game over, also one that is still being prepared. False: there is none that fits; start one the
/// normal way, after stop() (not here: that waits, and this is the window's thread).
pub fn take(app: &App, close: bool) -> bool {
    let k = key(app);
    let n = NOW.lock().unwrap();
    let Some(w) = n.as_ref().filter(|w| !w.over && w.key == k) else { return false };
    if w.pid != 0 { sys::allow_foreground(w.pid); }   // Windows only lets the program you just clicked hand the keyboard on
    app.shared.lock().unwrap().state = State::Busy("Opening Minecraft".into());
    w.gate.tell(Say::Go { server: app.server.trim().to_string(), pressed: Instant::now(), close })
}
/// Ends the waiting game and waits until it has let go of its files (a game that was already handed over is not touched).
pub fn stop() {
    let gate = match NOW.lock().unwrap().as_ref() { Some(w) if !w.over && !w.gate.going() => w.gate.clone(), _ => return };
    if !gate.tell(Say::Stop) && gate.going() { return; }
    for _ in 0..60 { if NOW.lock().unwrap().as_ref().is_none_or(|w| w.over) { return; } std::thread::sleep(Duration::from_millis(50)); }
}
static PAUSED: AtomicUsize = AtomicUsize::new(0);
/// While this lives no game waits: something rewrites the game's files (an import, an update).
pub struct Pause;
pub fn pause() -> Pause { PAUSED.fetch_add(1, Relaxed); stop(); Pause }
impl Drop for Pause { fn drop(&mut self) { PAUSED.fetch_sub(1, Relaxed); } }
pub fn started(pid: u32) { if let Some(w) = NOW.lock().unwrap().as_mut() { w.pid = pid; if w.gate.going() { sys::allow_foreground(pid); } } }
pub fn ready() { if let Some(w) = NOW.lock().unwrap().as_mut() { w.ready = true; } }

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn gate() {
        let g = Arc::new(Gate { say: Mutex::new(Say::Wait), cv: Condvar::new() });
        assert!(!g.going());
        let mut n = 0;
        assert!(g.wait(|| { n += 1; n > 1 }).is_err(), "a game that died while waiting");
        let h = { let g = g.clone(); std::thread::spawn(move || g.wait(|| false).map(|p| (p.server, p.close)).ok()) };
        assert!(g.tell(Say::Go { server: "a.b".into(), pressed: Instant::now(), close: true }));
        assert_eq!(h.join().unwrap(), Some(("a.b".to_string(), true)));
        assert!(!g.tell(Say::Stop), "Play was pressed: it stays");
        let g = Gate { say: Mutex::new(Say::Stop), cv: Condvar::new() };
        assert!(g.wait(|| false).is_err() && !g.tell(Say::Go { server: String::new(), pressed: Instant::now(), close: true }), "a game being ended is not handed over");
    }
}
