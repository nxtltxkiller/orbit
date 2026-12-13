# Minecraft FPS report (for a second opinion)

**Goal:** maximum FPS and the best possible 1% lows for competitive PvP. Average FPS today is about 1,500 (bench mode) on my own redstone practice world.

## System
- **CPU:** Ryzen 5 7600X3D (6 cores, 12 threads).
- **GPU:** Sapphire RX 7900 XT 20 GB (AMD, OpenGL).
- **RAM:** 16 GB on one stick, which means single channel, at 6000.
- **Storage:** 1 TB NVMe.
- **OS:** Windows 11 Pro.
- **Driver/BIOS:** BIOS update pending. AMD driver version not recorded.

## Software stack
- **Game:** Minecraft 1.21.11 with Fabric Loader 0.20.1.
- **Java:** Temurin 25 with G1GC, `-Xmx4608M`, a fixed pre-touched heap, `UseCompactObjectHeaders`, `DisableExplicitGC` and `PerfDisableSharedMem`.
  - Measured earlier: ZGC halved average FPS here, so G1 is used.
- **Launcher:** my own, Orbit. It runs a Java agent (an ASM patcher, not a mod) for the HUD, cosmetics, capes and a frame meter.
- **Mods (91 jars, highlights):**
  - Rendering: Sodium, Sodium Extra, ImmediatelyFast, MoreCulling, EntityCulling.
  - Logic and memory: Lithium, FerriteCore, ModernFix, ScalableLux, Krypton, ThreadTweak.
  - Input: Ixeris (moves input polling off the render thread; this fixed my input freezes).
  - Other: Gnetum (draws the HUD at a lower FPS), Particle Core, Hold-That-Chunk, BadOptimizations, Clumps, Debugify, Simple Voice Chat, plus many small PvP mods (shield, totem and crystal optimizers, hitboxes and so on).

## Current settings
- **Video:** render distance 12, simulation distance 6 (both just lowered from 32/32). Max FPS 260 (unlimited), vsync off, fullscreen.
- **Visual options:** ambient occlusion off, biome blend 0, mipmaps 0, entity shadows off, particles Decreased, entity distance 50%, clouds off, vignette off, chunk fade-in 0.
- **Sodium:**
  - render-ahead 3 (CPU frames queued ahead of the GPU)
  - chunk builder threads auto, chunk build defer ALWAYS
  - fog occlusion off
  - entity culling on, block face culling on, no-error GL context on
  - animate only visible textures on
  - advanced staging buffers on
- **Orbit's motion blur:** just turned off (it's a 3-pass post effect).

## Measurements
Benchmark conditions: hidden 1080p-ish window, bench mode, the same world, 45–75 s per run.

### Where the frame time goes
This is the render thread at render distance 32, from stack sampling plus flipFrame timing.
- **Present (buffer swap + poll): 46% of frame time.** Average 0.31 ms, p99 1.75 ms. The CPU is waiting on the GPU or driver.
- **Draw submission:** about 30%.
- **Orbit's own code:** 8–12%.
- **Chunk work:** about 9%. **Game tick:** 1–2%. **GC:** 0.2% (about 20 ms of pauses per 15 s).
- **Frame-time spread:** p50 0.56 ms, p95 1.5 ms, p99 2.1 ms, p99.9 3 ms.
  - 1% low is about 380 FPS and 0.1% low about 190, against an average of about 1,500.
- **Where the slow frames are:** inside `glfwSwapBuffers` and `glFenceSync`, i.e. the AMD OpenGL driver or present.
  - A frame cap does NOT fix them: capped at 400 FPS, the 1% low was still 190.
- **Allocation on the render thread:** about 180 MB/s standing still, 500–870 MB/s with many entities.

### Settings sweep
Each variant ran in alternating order against a baseline, 3 rounds unless noted.

| Change | Avg FPS | Low end (p10) |
|---|---|---|
| Motion blur off | **+29%** | **+15%** |
| Render 12 / sim 6 (vs 32/32, 1 round) | **+29%** | **+91%** |
| Render 16 / sim 8 (1 round) | +22% | +52% |
| Render 32 / sim 8 (1 round) | 0% | +11% |
| Sodium fog occlusion on (1 round, did not reproduce later) | +7% | +17% |
| Sodium render-ahead 1 / 2 / 5 (vs 3) | −1% / +2% / +2% | noise |
| Sodium render-ahead 3 (vs default, earlier) | +15% | +7% |
| Sodium chunk builder threads 4 (earlier) | +1% | noise |
| VulkanMod instead of OpenGL | **−28%** | **−40%** |
| ZGC instead of G1 (earlier) | about −50% | — |

### Heavy scenes (current build, render distance 32)
- 150 armor stands + 50 minecarts: about 920 FPS average, 1% low 285.
- 120 TNT + particles: about 1,000–1,180 FPS average, 1% low 185–300.
- 300 dropped items: about 480 FPS average, 1% low 180.

**Noise:** the same build run twice can differ by up to about 17% in a single run, so I only trust 3 or more alternating rounds.

## Already done
- Orbit's own per-frame work cut: cape cloth, cape lookups, waypoint outlines, HUD setting parsing, reflection caches, tab list.
- Competitive profile: in fights, skips other players' cosmetics and Orbit visual extras.
- G1 tuned, Java 25, fixed heap, Ixeris, plus the settings above.

## Open questions for you
1. **The AMD OpenGL present/fence stalls** set the 1% lows. Are there driver settings that help Minecraft OpenGL on RDNA3? For example: Adrenalin Anti-Lag on/off, Enhanced Sync, Radeon Chill off, the OpenGL triple-buffering toggle, shader cache, a specific driver version.
2. Is **fullscreen vs borderless** worth testing for the present time on Windows 11 (flip model, MPO)?
3. RAM is **one 16 GB stick (single channel)**. How much would dual channel 2×16 GB add for Minecraft on a 7600X3D?
4. Are there more Fabric 1.21.11 mods worth adding for FPS or lows that I don't have? I already run Sodium, Lithium, ImmediatelyFast, MoreCulling, EntityCulling, FerriteCore, ModernFix, ScalableLux, BadOptimizations and Gnetum.
5. Any JVM flags beyond G1 + Java 25 + compact headers that help 1% lows at 1,500 FPS?
6. Windows-side changes: HAGS, Game Mode, power plan, core parking, process priority for javaw, and pinning javaw to the X3D cache cores. Note this is a single-CCD chip, so every core already has the 3D cache.
