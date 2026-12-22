// Port of ui/mod-warnings.js: mods that hurt Orbit's setup (asked before installing or switching on),
// and the server-safety label every installed mod gets (SAFE / CHECK SERVER / BAN RISK).
#![allow(dead_code)]

const VULKAN: &str = "Does not work with VulkanMod: it renders through OpenGL. Orbit turns it off in Vulkan mode anyway.";
const WARNINGS: &[(&[&str], &str)] = &[
    (&["windchargeoptimizer", "wind-charge-optimizer"], "Caused FPS drops on every wind charge in testing on this setup."),
    (&["pearloptimizer", "projectileoptimizer", "projectile-optimizer", "pearl-optimizer"], "Duplicates ClientProjectiles. Two projectile predictors at once made pearl catches stutter."),
    (&["instantpearlcatch", "instant-pearl-catch"], "Server-side mod; with ClientProjectiles it caused pearl-catch stutter. Only does anything in singleplayer."),
    (&["sound_physics_remastered", "sound-physics-remastered"], "Ray-traces every sound. Crystal and anchor fights (dozens of explosions) cause CPU spikes and stutter."),
    (&["no-input-lag-tick-rate", "no_input_lag_tick_rate"], "Its own page warns it can trigger anticheats. Risk of a ban on servers."),
    (&["knockback-optimizer", "knockbackoptimizer"], "Moves you on predicted knockback before the server confirms it. Anticheats that simulate movement (Grim and similar) see that as a velocity cheat: ban risk on servers."),
    (&["c2me-fabric", "c2me"], "Experimental alpha that rewrites chunk and world saving: stutters and world-corruption risk."),
    (&["distanthorizons", "voxy"], "Level-of-detail renderer: heavy CPU and GPU load and stutter while it builds, and not compatible with VulkanMod."),
    (&["physicsmod", "physics-mod"], "Physics simulation for blocks and entities: big FPS drops in fights with explosions."),
    (&["axolotlclient"], "Orbit has its own HUD and editor; running both draws two HUDs and doubles the cost."),
    (&["asynclogger"], "Changes the game's console output, which breaks Orbit's stutter meter and session reports."),
    (&["sodium", "sodium-extra", "iris", "immediatelyfast", "moreculling", "exordium", "nvidium", "better-block-entities", "betterblockentities", "reeses-sodium-options", "reeses_sodium_options",
       "xaeros-minimap", "xaeros-world-map", "xaerominimap", "xaeroworldmap", "xaerolib", "xaeros-minimap-fair-play-edition"], VULKAN),
];

const OK: &str = "Performance, visuals or a library: allowed on practically every server.";
const PRED: &str = "Predicts crystals, anchors, projectiles or blocks client-side before the server confirms them. Most PvP servers allow it; some ban it. Check the server's allowed-mods list.";
const SAFETY: &[(&str, &str, &[&str])] = &[
    ("ok", OK, &["sodium", "sodium-extra", "sodium_extra", "lithium", "immediatelyfast", "entityculling", "moreculling", "modernfix", "krypton", "badoptimizations", "scalablelux", "threadtweak",
        "ksyxis", "debugify", "fastquit", "forcecloseworldloadingscreen", "languagereload", "modmenu", "cloth-config", "yet_another_config_lib_v3", "yacl", "midnightlib", "malilib", "placeholder-api",
        "fabric-api", "fabric-language-kotlin", "voicechat", "simple-voice-chat", "nuit", "iris", "ferritecore", "c2me", "dynamic-fps", "dynamic_fps", "enhancedblockentities", "cull-leaves"]),
    ("ok", "Visual only (hit colour, crosshair, swing, hurt camera, hitboxes, name tags): allowed almost everywhere.", &["hitcolorplus", "crosshair-health-indicator", "crosshairindicator", "orbit_crosshair",
        "smoothhits", "no_hurtcam", "nameskinchanger", "combat-hitboxes", "tiers", "swordswingoptimizer", "trender", "bactromod", "appleskin", "shieldstatus", "zoomify", "tpshud"]),
    ("ok", "Only works where the server opts in (its MOTD turns it on).", &["orbit_finder"]),
    ("ok", "Practice bot for your own singleplayer world.", &["herobot"]),
    ("check", PRED, &["clientsidecrystals", "clientsidecrystals_bundle", "marlowcrystal", "client_side_anchors", "kinds_anchor_optimizer", "clientprojectiles", "totemoptimizer", "potoptimizer",
        "g1axbowoptimizer", "g1axspearoptimizer", "imwhys_shield_optimizer", "oneauras-cart-optimizer", "shieldfixes", "betterhitreg"]),
    ("check", "Free look (turn the camera without turning your player): banned on Hypixel and several other servers.", &["freelook", "perspective-mod", "perspectivemod"]),
    ("check", "Binds commands to keys. Fine for chat commands; servers that ban macros may count it.", &["commandkeys"]),
    ("check", "Changes or hides network timing. Some servers treat any ping changer as a lag switch.", &["ravenclawspingequalizer"]),
    ("risk", "Automates aim or clicks (a macro): ban risk on most servers.", &["quick_flick", "autoclicker", "auto-clicker"]),
    ("risk", "Its own page warns it can trigger anticheats.", &["no-input-lag-tick-rate", "no_input_lag_tick_rate"]),
    ("risk", "Moves you on predicted knockback before the server confirms it: Grim-style anticheats flag it.", &["knockback-optimizer", "knockbackoptimizer"]),
];

/// The name as given, with spaces/underscores as dashes, and with spaces/dashes as underscores (the web's lookup order).
fn variants(n: &str) -> [String; 3] {
    let k = n.to_lowercase();
    let dashed: String = k.split([' ', '_']).filter(|s| !s.is_empty()).collect::<Vec<_>>().join("-");
    let under: String = k.split([' ', '-']).filter(|s| !s.is_empty()).collect::<Vec<_>>().join("_");
    [k, dashed, under]
}

/// Why a mod (by slug, id or title) makes Orbit's game worse, or None.
pub(crate) fn mod_warning(names: &[&str]) -> Option<&'static str> {
    names.iter().filter(|n| !n.is_empty()).flat_map(|n| variants(n)).find_map(|v| WARNINGS.iter().find(|(keys, _)| keys.contains(&v.as_str())).map(|w| w.1))
}

/// (level ok|check|risk, why) for a mod by id or slug; None when Orbit doesn't know it.
pub(crate) fn mod_safety(names: &[&str]) -> Option<(&'static str, &'static str)> {
    names.iter().filter(|n| !n.is_empty()).flat_map(|n| variants(n)).find_map(|v| SAFETY.iter().find(|(_, _, keys)| keys.contains(&v.as_str())).map(|s| (s.0, s.1)))
}

pub(crate) fn safety_label(level: &str) -> &'static str { match level { "ok" => "Safe", "check" => "Check server", _ => "Ban risk" } }

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn lookups() {
        assert_eq!(mod_safety(&["sodium"]).unwrap().0, "ok");
        assert_eq!(mod_safety(&["quick_flick"]).unwrap().0, "risk");
        assert_eq!(mod_safety(&["Quick Flick"]).unwrap().0, "risk"); // title -> quick_flick
        assert_eq!(mod_safety(&["freelook"]).unwrap().0, "check");
        assert!(mod_safety(&["unknown-mod"]).is_none());
        assert!(mod_warning(&["", "Sound Physics Remastered"]).is_some());
        assert!(mod_warning(&["xaeros-minimap"]).unwrap().contains("VulkanMod"));
        assert!(mod_warning(&["lithium"]).is_none());
    }
}
