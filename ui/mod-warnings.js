'use strict';
// Mods that cause stutters, FPS drops or bans with Orbit's setup, and why. Checked before a mod
// is installed from Modrinth or switched on, so the player can back out. Keys are Modrinth slugs
// and Fabric mod ids (a mod can be listed under both). Sources: measured on this setup with
// Orbit's stutter meter, the mods' own pages, and VulkanMod's known incompatibilities.
const MOD_WARNINGS = (() => {
  const vulkan = 'Does not work with VulkanMod: it renders through OpenGL. Orbit turns it off in Vulkan mode anyway.';
  const list = [
    [['windchargeoptimizer', 'wind-charge-optimizer'], 'Caused FPS drops on every wind charge in testing on this setup.'],
    [['pearloptimizer', 'projectileoptimizer', 'projectile-optimizer', 'pearl-optimizer'], 'Duplicates ClientProjectiles. Two projectile predictors at once made pearl catches stutter.'],
    [['instantpearlcatch', 'instant-pearl-catch'], 'Server-side mod; with ClientProjectiles it caused pearl-catch stutter. Only does anything in singleplayer.'],
    [['sound_physics_remastered', 'sound-physics-remastered'], 'Ray-traces every sound. Crystal and anchor fights (dozens of explosions) cause CPU spikes and stutter.'],
    [['no-input-lag-tick-rate', 'no_input_lag_tick_rate'], 'Its own page warns it can trigger anticheats. Risk of a ban on servers.'],
    [['knockback-optimizer', 'knockbackoptimizer'], 'Moves you on predicted knockback before the server confirms it. Anticheats that simulate movement (Grim and similar) see that as a velocity cheat: ban risk on servers.'],
    [['c2me-fabric', 'c2me'], 'Experimental alpha that rewrites chunk and world saving: stutters and world-corruption risk.'],
    [['distanthorizons', 'voxy'], 'Level-of-detail renderer: heavy CPU and GPU load and stutter while it builds, and not compatible with VulkanMod.'],
    [['physicsmod', 'physics-mod'], 'Physics simulation for blocks and entities: big FPS drops in fights with explosions.'],
    [['axolotlclient'], 'Orbit has its own HUD and editor; running both draws two HUDs and doubles the cost.'],
    [['asynclogger'], "Changes the game's console output, which breaks Orbit's stutter meter and session reports."],
    [['sodium', 'sodium-extra', 'iris', 'immediatelyfast', 'moreculling', 'exordium', 'nvidium', 'better-block-entities', 'betterblockentities', 'reeses-sodium-options', 'reeses_sodium_options',
      'xaeros-minimap', 'xaeros-world-map', 'xaerominimap', 'xaeroworldmap', 'xaerolib', 'xaeros-minimap-fair-play-edition'], vulkan],
  ];
  const map = new Map();
  for (const [keys, why] of list) for (const k of keys) map.set(k.toLowerCase(), why);
  return map;
})();

/** The warning for a mod (by slug, id or title), or null. */
function modWarning(...names) {
  for (const n of names) {
    if (!n) continue;
    const k = String(n).toLowerCase();
    if (MOD_WARNINGS.has(k)) return MOD_WARNINGS.get(k);
    const dashed = k.replace(/[\s_]+/g, '-'), under = k.replace(/[\s-]+/g, '_');
    if (MOD_WARNINGS.has(dashed)) return MOD_WARNINGS.get(dashed);
    if (MOD_WARNINGS.has(under)) return MOD_WARNINGS.get(under);
  }
  return null;
}

// Server safety per mod (Fabric id or Modrinth slug): 'ok' = performance, visuals or info servers allow almost
// everywhere; 'check' = client-side prediction or extra info that most PvP servers allow but some ban (read the
// server's allowed-mods list); 'risk' = automates input or changes what the server sees: ban risk on most servers.
// A mod that isn't listed gets no label rather than a guess.
const MOD_SAFETY = (() => {
  const ok = 'Performance, visuals or a library: allowed on practically every server.';
  const pred = 'Predicts crystals, anchors, projectiles or blocks client-side before the server confirms them. Most PvP servers allow it; some ban it. Check the server\'s allowed-mods list.';
  const list = [
    ['ok', ok, ['sodium', 'sodium-extra', 'sodium_extra', 'lithium', 'immediatelyfast', 'entityculling', 'moreculling', 'modernfix', 'krypton', 'badoptimizations', 'scalablelux', 'threadtweak',
      'ksyxis', 'debugify', 'fastquit', 'forcecloseworldloadingscreen', 'languagereload', 'modmenu', 'cloth-config', 'yet_another_config_lib_v3', 'yacl', 'midnightlib', 'malilib', 'placeholder-api',
      'fabric-api', 'fabric-language-kotlin', 'voicechat', 'simple-voice-chat', 'nuit', 'iris', 'ferritecore', 'c2me', 'dynamic-fps', 'dynamic_fps', 'enhancedblockentities', 'cull-leaves']],
    ['ok', 'Visual only (hit colour, crosshair, swing, hurt camera, hitboxes, name tags): allowed almost everywhere.', ['hitcolorplus', 'crosshair-health-indicator', 'crosshairindicator', 'orbit_crosshair',
      'smoothhits', 'no_hurtcam', 'nameskinchanger', 'combat-hitboxes', 'tiers', 'swordswingoptimizer', 'trender', 'bactromod', 'appleskin', 'shieldstatus', 'zoomify', 'tpshud']],
    ['ok', 'Only works where the server opts in (its MOTD turns it on).', ['orbit_finder']],
    ['ok', 'Practice bot for your own singleplayer world.', ['herobot']],
    ['check', pred, ['clientsidecrystals', 'clientsidecrystals_bundle', 'marlowcrystal', 'client_side_anchors', 'kinds_anchor_optimizer', 'clientprojectiles', 'totemoptimizer', 'potoptimizer',
      'g1axbowoptimizer', 'g1axspearoptimizer', 'imwhys_shield_optimizer', 'oneauras-cart-optimizer', 'shieldfixes', 'betterhitreg']],
    ['check', 'Free look (turn the camera without turning your player): banned on Hypixel and several other servers.', ['freelook', 'perspective-mod', 'perspectivemod']],
    ['check', 'Binds commands to keys. Fine for chat commands; servers that ban macros may count it.', ['commandkeys']],
    ['check', 'Changes or hides network timing. Some servers treat any ping changer as a lag switch.', ['ravenclawspingequalizer']],
    ['risk', 'Automates aim or clicks (a macro): ban risk on most servers.', ['quick_flick', 'autoclicker', 'auto-clicker']],
    ['risk', 'Its own page warns it can trigger anticheats.', ['no-input-lag-tick-rate', 'no_input_lag_tick_rate']],
    ['risk', 'Moves you on predicted knockback before the server confirms it: Grim-style anticheats flag it.', ['knockback-optimizer', 'knockbackoptimizer']],
  ];
  const map = new Map();
  for (const [level, why, keys] of list) for (const k of keys) map.set(k.toLowerCase(), { level, why });
  return map;
})();

/** {level: 'ok'|'check'|'risk', why} for a mod (by id or slug), or null when Orbit doesn't know it. */
function modSafety(...names) {
  for (const n of names) {
    if (!n) continue;
    const k = String(n).toLowerCase();
    for (const v of [k, k.replace(/[\s_]+/g, '-'), k.replace(/[\s-]+/g, '_')]) if (MOD_SAFETY.has(v)) return MOD_SAFETY.get(v);
  }
  return null;
}
