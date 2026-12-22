// Every page of the launcher. Each lives in its own file: `pub fn ui(app, ui, content, t)`, with any
// backend it needs in a folder of the same name (pages/<page>/...). Order = the web Orbit's nav.
use crate::App;
use eframe::egui::{self, Rect};

mod admin;
mod ai;
pub(crate) mod clips;
mod games;
mod import;
mod log;
mod mods_page;
mod packs;
mod party;
mod play;
mod ranked;
mod rebounce;
mod skins;
mod speedrun;
mod stats;
mod support;
mod tune;
mod winter;

pub(crate) use play::prepare_menu_background;
pub(crate) use stats::local as stats_local;
pub(crate) use stats::day_month as stats_day;
pub(crate) use clips::tick as clips_tick;
pub(crate) use party::in_party;
pub(crate) use mods_page::modrinth::set_mc;
/// One mod from Modrinth into the instance, with what it needs.
pub(crate) fn install_mod(instance: &std::path::Path, data: &std::path::Path, slug: &str) -> Result<(), String> {
    let mut have = mods_page::modrinth::installed(instance).unwrap_or_default();
    mods_page::modrinth::install(instance, data, slug, "mod", &mut have, 0).map(|_| ())
}
pub(crate) use party::{dock as party_dock, popup as party_popup, tick as party_tick};
pub(crate) use tune::pack::install_starter;

/// LiquidRebounce's "High priority for games" runs from Orbit's start, not from the page's first visit.
pub(crate) use rebounce::{engine::processes, start_priority_loop};
pub(crate) use skins::fresh as fresh_account;
/// Another account is active now: pages that loaded the old one's data start over.
pub(crate) fn account_changed(app: &mut App) { skins::forget(app); ranked::forget(app); }
/// A player's face (mc-heads.net, cached on disk like the Play page's player list).
pub(crate) fn head(app: &mut App, ctx: &egui::Context, who: &str) -> Option<egui::TextureId> {
    if who.is_empty() { return None; }
    let data = app.paths.data.clone();
    app.state::<games::img::Images>().get(ctx, &data, &format!("https://mc-heads.net/avatar/{who}/32"), 64).map(|t| t.id())
}

#[derive(PartialEq, Eq, Clone, Copy, Debug)]
pub enum Page { Games, Play, Clips, Mods, Packs, Speedrun, Skins, Winter, Ranked, Ai, Stats, Tune, Rebounce, Support, Log, Admin }

/// "NTx's pack or clean?" has been answered (the owner is never asked).
pub fn pack_chosen(s: &serde_json::Value) -> bool { tune::pack::owner_pc() || s["packChoice"].is_object() }

impl Page {
    pub const MAIN: [Page; 11] = [Page::Games, Page::Play, Page::Clips, Page::Mods, Page::Packs, Page::Speedrun, Page::Skins, Page::Winter, Page::Ranked, Page::Ai, Page::Stats];
    pub const MORE: [Page; 5] = [Page::Tune, Page::Rebounce, Page::Support, Page::Log, Page::Admin];
    pub fn label(self) -> &'static str {
        match self {
            Page::Games => "Games", Page::Play => "Play", Page::Clips => "Clips", Page::Mods => "Mods", Page::Packs => "Modpacks", Page::Speedrun => "Speedrun",
            Page::Skins => "Skins", Page::Winter => "Winter", Page::Ranked => "Ranked", Page::Ai => "AI", Page::Stats => "Stats", Page::Tune => "Tune",
            Page::Rebounce => "LiquidRebounce", Page::Support => "Support", Page::Log => "Log", Page::Admin => "Admin",
        }
    }
    /// ORBIT_PAGE=<id> starts on a page (test runs); ids are the web Orbit's data-tab names.
    pub fn from_id(id: &str) -> Option<Page> {
        Some(match id {
            "games" => Page::Games, "play" => Page::Play, "clips" => Page::Clips, "mods" => Page::Mods, "packs" => Page::Packs, "speedrun" => Page::Speedrun,
            "skins" => Page::Skins, "winter" => Page::Winter, "ranked" => Page::Ranked, "ai" => Page::Ai, "history" | "stats" => Page::Stats,
            "settings" | "tune" => Page::Tune, "nitro" | "rebounce" => Page::Rebounce, "support" => Page::Support, "console" | "log" | "logs" => Page::Log, "admin" => Page::Admin,
            _ => return None,
        })
    }
}

pub fn show(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32) {
    crate::kit::set_motion(ui.ctx(), app.motion());
    tune::first_run(app, ui.ctx());
    play::prelaunch::frame(app, ui.ctx());
    match app.page {
        Page::Games => games::ui(app, ui, content, t),
        Page::Play => play::ui(app, ui, content, t),
        Page::Clips => clips::ui(app, ui, content, t),
        Page::Mods => mods_page::ui(app, ui, content, t),
        Page::Packs => packs::ui(app, ui, content, t),
        Page::Speedrun => speedrun::ui(app, ui, content, t),
        Page::Skins => skins::ui(app, ui, content, t),
        Page::Winter => winter::ui(app, ui, content, t),
        Page::Ranked => ranked::ui(app, ui, content, t),
        Page::Ai => ai::ui(app, ui, content, t),
        Page::Stats => stats::ui(app, ui, content, t),
        Page::Tune => tune::ui(app, ui, content, t),
        Page::Rebounce => rebounce::ui(app, ui, content, t),
        Page::Support => support::ui(app, ui, content, t),
        Page::Log => log::ui(app, ui, content, t),
        Page::Admin => admin::ui(app, ui, content, t),
    }
}
