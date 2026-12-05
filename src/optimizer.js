'use strict';
// Auto-Optimize: the player picks render/simulation distance and what they care
// about; everything else is chosen for the highest, smoothest frame rate.
const fs = require('fs');
const path = require('path');
const P = require('./paths');
const gameOptions = require('./options');

const CONFIG = path.join(P.INSTANCE, 'config');

function mergeJson(file, patch) {
  let cur = {};
  try { cur = JSON.parse(fs.readFileSync(file, 'utf8')); } catch {}
  const merge = (a, b) => {
    for (const [k, v] of Object.entries(b)) {
      if (v && typeof v === 'object' && !Array.isArray(v)) a[k] = merge(a[k] && typeof a[k] === 'object' ? a[k] : {}, v);
      else a[k] = v;
    }
    return a;
  };
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, JSON.stringify(merge(cur, patch), null, 2));
}

/**
 * answers: { renderDistance, simulationDistance, play: 'pvp'|'survival'|'both',
 *            priority: 'fps'|'balanced'|'looks', trimMods: boolean }
 * sys:     { totalRamMb, refreshHz }
 */
function plan(answers, sys) {
  const rd = Math.min(32, Math.max(2, answers.renderDistance | 0));
  const sd = Math.min(32, Math.max(5, answers.simulationDistance | 0));
  const pvp = answers.play !== 'survival';
  const pr = answers.priority;
  const refresh = sys.refreshHz || 60;

  const look = {
    fps:      { particles: 2, renderClouds: '"false"', entityShadows: false, biomeBlendRadius: 0, mipmapLevels: 0, ao: false, cutoutLeaves: false, vignette: false, weatherRadius: 3, entityDistanceScaling: pvp ? 0.75 : 0.5 },
    balanced: { particles: 1, renderClouds: '"fast"', entityShadows: false, biomeBlendRadius: 1, mipmapLevels: 2, ao: true, cutoutLeaves: true, vignette: true, weatherRadius: 5, entityDistanceScaling: 1.0 },
    looks:    { particles: 0, renderClouds: '"true"', entityShadows: true, biomeBlendRadius: 2, mipmapLevels: 4, ao: true, cutoutLeaves: true, vignette: true, weatherRadius: 10, entityDistanceScaling: 1.0 },
  }[pr] || {};

  const options = {
    renderDistance: rd,
    simulationDistance: sd,
    // PvP wants the lowest input latency (uncapped); survival gets a steady cap
    // at twice the monitor's refresh, which evens out frame pacing.
    maxFps: pvp ? 260 : Math.min(260, refresh * 2),
    enableVsync: false,
    fullscreen: true,
    inactivityFpsLimit: '"afk"',
    prioritizeChunkUpdates: 0,
    chunkSectionFadeInTime: pr === 'looks' ? 0.75 : 0.0,
    menuBackgroundBlurriness: pr === 'looks' ? 5 : 0,
    improvedTransparency: false,
    textureFiltering: 0,
    graphicsPreset: '"custom"',
    ...(pvp ? { fovEffectScale: 0.0 } : {}),
    ...look,
  };

  // Sodium: render-ahead is how many frames the CPU may queue; fewer = snappier aim.
  const sodium = {
    quality: { hidden_fluid_culling: true },
    performance: {
      chunk_builder_threads: 0,
      chunk_build_defer_mode: 'ALWAYS',
      animate_only_visible_textures: true,
      use_entity_culling: true,
      use_fog_occlusion: true,
      use_block_face_culling: true,
      use_no_error_g_l_context: true,
    },
    advanced: { cpu_render_ahead_limit: answers.renderAhead || (answers.play === 'pvp' ? 1 : answers.play === 'both' ? 2 : 3) },
  };

  const vulkan = {
    frameQueueSize: pvp ? 2 : 3,
    textureAnimations: pr !== 'fps',
    ambientOcclusion: look.ao === false ? 0 : 1,
    entityCulling: true,
    indirectDraw: true,
    backFaceCulling: true,
    builderThreads: 0,
    windowMode: 0,
  };

  // Heap sized to the world you keep loaded. Too big on 15 GB just pushes Windows into paging.
  const zgc = false;   // ZGC measured at half G1's average FPS here (2026-12 benches)
  let ram = rd <= 8 ? 3584 : rd <= 12 ? 4096 : rd <= 16 ? 5120 : rd <= 24 ? 6144 : 7168;
  if (zgc) ram += 512; // ZGC needs headroom to stay pause-free
  const cap = Math.max(2560, (sys.totalRamMb || 16384) - 7168);
  ram = Math.min(ram, cap);

  // Low-end mode (weak GPU, <= 8 GB RAM or <= 4 threads): the heavy eye-candy mods go, the HUD redraws at 30 fps.
  const low = !!answers.lowEnd;
  const HEAVY = ['entity_texture_features', 'entity_model_features', 'continuity', 'lambdynlights', 'skinlayers3d', 'waveycapes', 'animatica', 'particlerain', 'visuality', 'falling_leaves'];
  const disableMods = [...(answers.trimMods || low ? ['sound_physics_remastered'] : []), ...(low ? HEAVY : [])];
  const gnetum = { enabled: { value: 'ON' }, maxFps: low ? 30 : 60, screenMaxFps: 240 };   // menus uncached: Orbit's animate, and a 20 fps cache drew the HUD over them
  if (low) Object.assign(options, { renderDistance: Math.min(rd, 6), entityDistanceScaling: 0.5, particles: 2, mipmapLevels: 0 });

  const changes = [
    `Render distance ${rd}, simulation distance ${sd}`,
    options.maxFps >= 260 ? 'FPS cap: unlimited, VSync off' : `FPS cap ${options.maxFps} (2x your ${refresh} Hz), VSync off`,
    pr === 'fps' ? 'Clouds, shadows, smooth lighting, mipmaps and vignette off; minimal particles' :
      pr === 'balanced' ? 'Fast clouds, fewer particles, smooth lighting on' : 'Fancy clouds, shadows, full particles',
    'Chunks built on background threads, updates deferred (no chunk-load hitches)',
    `Sodium render-ahead ${sodium.advanced.cpu_render_ahead_limit} frame(s)` + (answers.play === 'pvp' ? ' for the lowest input lag' : ''),
    `VulkanMod frame queue ${vulkan.frameQueueSize}` + (vulkan.textureAnimations ? '' : ', texture animations off'),
    `${(ram / 1024).toFixed(1)} GB RAM, fixed size (no heap resizing mid-game)`,
    zgc ? 'Generational ZGC: garbage-collection pauses under 1 ms' : 'G1 garbage collector tuned for 50 ms max pauses',
    'Minecraft runs at High CPU priority',
    ...(pvp ? ['Sprint/speed FOV change off (steadier aim)'] : []),
    ...(disableMods.includes('sound_physics_remastered') ? ['Sound Physics Remastered off (it raycasts every sound on the main thread)'] : []),
    ...(low ? ['Low-end mode: 3D skin layers, dynamic lights, connected textures, entity models off; HUD redrawn at 30 fps'] : [`HUD redrawn at ${gnetum.maxFps} fps (Gnetum), the world at full speed`]),
  ];

  return { options, sodium, vulkan, launcher: { ramMb: ram, gc: zgc ? 'zgc' : 'g1', fixedHeap: true, highPriority: true }, disableMods, gnetum, changes };
}

function apply(p) {
  gameOptions.write(p.options);
  mergeJson(path.join(CONFIG, 'sodium-options.json'), p.sodium);
  mergeJson(path.join(CONFIG, 'vulkanmod_settings.json'), p.vulkan);
  if (p.gnetum) mergeJson(path.join(CONFIG, 'gnetum.json'), p.gnetum);
}

module.exports = { plan, apply };
