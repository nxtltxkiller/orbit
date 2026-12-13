# Orbit performance audit and roadmap (2026-12-08)

Status: the code is built (`agent\stutter-agent.jar`), but it is **not installed and not benchmarked yet**. Benchmarks need the game closed; see "How to run the benchmark" at the end.

## 1. Current architecture (from source)
- **Launcher**: Node on a signed node.exe, with an Edge `--app` window (`src/host`). `src/game.js` builds the JVM command: Temurin 25 when it is installed, G1 forced, `UseCompactObjectHeaders`, `DisableExplicitGC`, and a pre-touched heap only when RAM allows. `src/hwprofile.js` sorts the PC into a low/mid/high tier for Auto-Optimize.
- **Game**: Minecraft 1.21.11 on Fabric with a large stock mod set. Sodium (+ Sodium Extra) owns terrain meshing, chunk upload, section visibility and fog culling. Lithium, ModernFix, FerriteCore, ScalableLux, ImmediatelyFast (batching), EntityCulling, MoreCulling, Krypton and ThreadTweak are also in. Ixeris moves input polling off the render thread, and Hold-That-Chunk and Particle Core are in too.
- **Orbit's own runtime code**: one Java agent (`agent/src/orbit/agent`, about 24.5k lines), which patches Minecraft through ASM by intermediary name. It has no mixins and no compile-time Minecraft classes, and it uses reflection and MethodHandles. Every hook lives in `StutterAgent.java`. It runs the HUD, the cosmetics (pets, capes and cloth, wings, auras), name tags, Ranked, the FPS caps, the stutter meter, the fight recorder and the bot.
- **Threads**: the client thread is also the render thread (tick + render), plus netty IO (`Lag.hold`), the Sodium chunk builder workers, Orbit's daemon threads (relay, staff fetch, lyric atlas, barrier scan), and Meter's stutter sampler.

## 2. Optimizations that already exist (kept)
- **Frame meter** (`Meter`): pause, hitch and FPS-dip detection with stack sampling, a per-minute 1% low, and an allocation-free histogram.
- **Orbit Cost probes** (`Cost`), which cost one volatile read when off.
- **HUD caches**: the settings memo (`Hud.raw`), the 50 ms text-module cache, the 100 ms inventory snapshot, the Gnetum 60 Hz HUD layer, and `Ui`'s shape/text/panel caches.
- **FPS caps** (`Perf`): menu cap, background cap, the precise frame limiter, and the FPS guard.
- **Cosmetic LOD**: no cosmetics past 64 blocks (`pets.lod`).
- **JVM/GC choice, measured** (book 2026-12-05): ZGC halved average FPS, so G1 is used. `bench-sweep.js` already A/B-tested the Sodium, ImmediatelyFast, MoreCulling and GC knobs (for example, render-ahead 3 gave +15% average FPS).

## 3. Bottlenecks with source evidence (ranked; read-only audit by a sub-agent, then checked)
1. **Cloth capes** (`Cloth.vtx`): about 260 vertices per cape per frame, each making 6 `Method.invoke` calls with boxed floats. That is about 1,500 reflective calls and thousands of allocations per cape per frame. **Fixed**: exact-typed MethodHandles.
2. **`Pets.shoulder0`**, per player per frame: about 10 reflective reads, a `Proxy.newProxyInstance` per drawn feature, and `myCos()` cloning an array. **Partly fixed**: other players' cosmetics are skipped during combat (Competitive profile) and in lobbies. Still open: reusing the Proxy per player.
3. **Swing ring HUD** (`Hud.ring`): one `fill.invoke` per ring pixel, which is hundreds of GUI quads. Open; the fix is a baked texture.
4. **`Capes.apply0`**, on every `getSkinTextures` call: synchronized WeakHashMaps, string cache keys, and four or more reflective calls. Open; the fix is a per-textures-object memo.
5. **Waypoints HUD with zero waypoints**: it still does camera reflection and three arrays per frame. Open; the fix is an early-out when there are no waypoints.
6. **`Refl` key strings and varargs arrays** on every lookup, under dozens of per-frame callers. Open.
7. **Settings parsing**: `Hud.f`/`b` parse a string on every call. Open; the fix is a parsed-value memo.
8. **Ranked.tabName** has no memo, so the tab list rebuilds Text every frame while it is open. Open.

Not bottlenecks: there is no network IO on the render or tick threads. File IO on the render thread is throttled (500 ms to 60 s). Locks on the render path are uncontended.

## 4–7. Redundant work, threading, memory, rendering
- **Redundant work**: allocations per frame in Proxy cosmetics, `Hud.place` boxes, Slash and the Fx item state (listed above).
- **Threading**: Orbit adds no contention on the render thread. Meter's sampler only does a safepoint handshake on slow frames. The new bottleneck sampler runs only while monitoring is on.
- **Memory**: the heap is bounded by Minecraft and Sodium. Orbit's caches are bounded (capes, panels capped at 256, tag memo capped). One thing could not be measured without a run: the allocation rate of the render thread. The new `perf` line now reports it.
- **Rendering**: terrain is Sodium's. Orbit's own draws are cosmetics and HUD, and its HUD is already batched by Gnetum.

## 8. Compatibility risks
- Every hook is matched by intermediary name and descriptor. A Minecraft update breaks hooks silently (they just don't apply), and each feature logs `... off: <error>` and turns itself off.
- **New hook**: `EntityRenderManager.shouldRender` (class_898 method_3950). It was verified offline: the transformed class passes ASM `CheckClassAdapter` against the real 1.21.11 intermediary jar. EntityCulling and Sodium also modify this method, and Orbit's check runs first and returns early only in lobby mode, for far players only.

## 9. What was NOT done, and why (honest scope)
- **A custom chunk generator, work-stealing chunk scheduler, predictive chunk streaming or LOD mesher**: Orbit doesn't own the chunk pipeline. Sodium does (meshing and upload), and the server or integrated server does (generation). Rewriting it from an ASM agent would mean replacing Sodium, which the rules forbid and which carries huge risk.
  - For LOD, the right tool is **Voxy** (a Sodium-based LOD renderer) or Distant Horizons, as optional mods, benchmarked with `bench-suite.js`.
  - For chunk-loading speed, the knobs are Sodium's `chunk_builder_threads` and the update deferral, which `bench-sweep.js` already measured. 4 builder threads gave only +0.8%, which is noise.
- **Batched entity rendering** (armor stands, minecarts): ImmediatelyFast and EntityCulling already do this. The `entities` bench scenario measures it. Orbit adds nothing unless a measurement shows a gap.
- **GPU utilization %**: there is no portable API. GPU-bound is detected instead from render-thread time spent in swap or fence waits.
- **Disk-backed chunk cache**: world data is the server's. A client-side mesh cache on disk would be Sodium territory and is invalid across block updates, so it was skipped.

## 10. Implemented in this pass
| Change | Where | Why |
|---|---|---|
| Frame-time stats: avg, 1% low, 0.1% low, p50/p99/p99.9, worst, GC pause ms, render-thread allocation MB/s, heap, process CPU | `Stats.java` (fed by `Meter`) | Phase 13: these are the numbers the roadmap is judged by. The histogram allocates nothing per frame |
| Bottleneck classifier: render-thread samples sorted into gpu / render / tick / chunk / sync / orbit, plus gc % | `Stats.java` | Shows *why* FPS dropped before anything gets turned down. Only on with `perf.monitor`, `-Dorbit.bench` or `-Dorbit.profile` |
| Performance director: context = combat / travel / idle / lobby / normal | `Director.java`, ticked from `Fight.tick` | Phase 2/9 scheduler, scoped to what Orbit owns |
| **Competitive** profile: in combat, skip other players' Orbit cosmetics and use Lite add-on visuals. When a window is GPU-bound (light 20 ms sampler runs for this profile), cap at 95% of average FPS and hold it (shorter GPU queue = lower input latency); steps down only if the PC can't keep up | `Director`, `Pets`, `Cloth`, `Hud.lite` | Phase 8 |
| **Stable** profile: frame cap follows your 10 s 1% low ×1.15 (never under refresh), paced by Orbit's precise limiter | `Director.frame/pace`, `Perf.pace` | "2,500 avg with 2,000 lows beats 4,000 with 800" |
| **Lobby mode** (auto = server + Adventure, or on/off): particles Minimal (your setting is restored, also after a crash), other players' cosmetics skipped, players past N blocks not drawn (render only; their hitboxes and updates stay; the one under the crosshair is always drawn) | `Director`, shouldRender hook | Phase 7 |
| Cloth capes: exact MethodHandles instead of reflection | `Cloth.java` | Bottleneck #1 |
| Hardware tier cached in settings (scanned once, `hw:rescan` IPC), passed as `-Dorbit.hw.tier/threads` | `src/main.js`, `src/game.js` | Phase 11 |
| Benchmark scenarios static / spin / travel / particles / entities, and an A/B suite on a *copied* world with interleaved order, medians and a noise floor | `Bench.java`, `scripts/bench-suite.js` | Phase 14 |
| Right Shift → Performance: Performance profile, Lobby mode, Lobby: hide far players (radius), Performance monitor. The Frame Time HUD module now shows the 1% / 0.1% lows and the bottleneck | `Modules.java`, `Hud.java` | Settings for all of the above |

## 11. Roadmap (next, in order of impact ÷ risk)
1. **Benchmark A vs B** (`bench/A-installed.jar` vs `bench/B-perf.jar`) before installing.
2. Pets: reuse one Proxy per player and memoize the per-state `who`/wear lookups (bottleneck 2).
3. Swing ring as a baked texture (bottleneck 3).
4. Capes.apply0 memo per textures object (bottleneck 4).
5. Waypoints HUD early-out; `Refl` keys without concatenation; parsed-value memo in `Hud.f`.
6. Optional-mod trials through bench-suite: Voxy (LOD), and Sodium render-ahead and builder threads per hardware tier.

## Independent review (opus agent) — fixed
Lobby default mismatch, adventure-mode PvP arenas (auto lobby now off by default and ends on any hit), particle restore now written to options.txt and always run, separate failure flags (a hide/pace error can't freeze the director), Competitive cap flip-flop (limiter time classified as limiter, cap held), stutters >250 ms now count in the 0.1% low, idle sampler sleeps 250 ms, director pacing parks instead of calling GLFW (Ixeris), bench-suite refuses to overwrite a real OrbitBench world, restores options.txt and kills only a javaw playing the bench copy on timeout. Not fixed: `alloc` is the render thread's only; `-Dorbit.hw.*` reaches the game but nothing reads it yet.

## Risk assessment
- **Low**: Stats (it reads counters; the sampler only runs when asked), the Cloth MethodHandles (same calls with exact types), and the menu cards.
- **Medium**: the lobby hook (render path; verified offline, not yet in game). Director caps: they only engage on Stable, or on Competitive when GPU-bound, and the spin-wait burns a core near the cap. The particle option is changed in memory without writing options.txt, and restored on leaving or at the next start.
- **Defaults**: profile Balanced and Lobby **off** (nothing changes until chosen). Auto lobby (server + Adventure) ends on any hit, because some duel arenas run in Adventure mode.

## How to run the benchmark (game closed)
```
node scripts/bench-suite.js bench/A-installed.jar bench/B-perf.jar 3 90 static,spin,travel,particles,entities "ACTUAL REDSTONE PRAC NO BS"
```
Every run plays a fresh copy named `OrbitBench`, with cheats switched on in the copy only. The copy is deleted at the end, so the real world is never touched. Results are written to `scripts/bench-suite.json`.

# Phase 2 (2026-12-08 evening)

## Where the frame goes, measured (static, redstone world, RD32/sim32, B build)
- **Present (flipFrame = buffer swap + poll) = 46% of frame time**: avg 0.31 ms, p99 1.75 ms. This is the CPU waiting for the GPU/driver to accept the frame: the game is GPU/present-bound at ~1,500 FPS.
- Render-thread samples: gpu/present ~45%, render (draw submission) ~30%, Orbit 8-12%, chunk 9%, tick 1-2%, GC 0.2%.
- Slow frames sit in `glfwSwapBuffers` and `glFenceSync` (Minecraft's GpuFence). Capping does not remove them (Stable capped at 400 kept a 190 FPS 1% low), so they are driver/compositor stalls, not queue depth.

## Render configuration sweep (3 interleaved rounds each, bench fps)
| Variant | avg | p10 | vs yours |
|---|---|---|---|
| yours (OpenGL, render-ahead 3, motion blur on) | 1342 | 1009 | — |
| **motion blur off** | 1733 | 1164 | **+29% avg, +15% p10** |
| render-ahead 1 / 2 / 5 | 1323 / 1364 / 1366 | 928 / 1000 / 1030 | −1% / +2% / +2% (noise) |
| VulkanMod | 971 | 608 | **−28% / −40%** |
| render 12 / sim 6 (1 round, earlier) | 1654 | 1611 | +29% / +91% |
| fog occlusion on (1 round; not reproduced) | 1365 | 991 | +7% / +17% |
Motion blur is Orbit's own post effect: three full-screen passes (blend, keep history, copy back), which is the minimum for history blur, so it costs ~0.2 ms a frame. That is 25-30% at 1,500 FPS.

## Orbit code changes in phase 2
| Change | Files |
|---|---|
| Present-time measurement (flipFrame exit hook), p95, Orbit hot-path breakdown (-Dorbit.profile) | StutterAgent, Meter, Stats |
| Waypoint outlines: shape/rim/colour cached 1 s per block, exact MethodHandle draw; HUD early-out when nothing to mark; Delete only removes a marker drawn in the last 250 ms | Waypoints |
| Cape lookups: 40 ms memo per (entry, textures); MethodHandles for the hot getters; record keys instead of string keys | Capes |
| Refl: allocation-free cache hits | Refl |
| Ranked.tabName: 200 ms memo | Ranked |
| Cosmetic proxies: proxy class constructor cached (fallback kept) | Pets |
| Parsed HUD numbers cached with the settings memo | Hud |
| Competitive fight: no waypoint outlines, no aura screen edges (Lite) | Waypoints, Pets |
| Director caps judged on work time, with hysteresis (Stable) and a held cap (Competitive); menus excluded | Director |
| Low hardware tier: Lite visuals default on (the tier is now actually read) | Hud, Modules |
| Bench scenarios: tnt, items, cosmetics, combat; bench-suite reports p95, present time and share | Bench, bench-suite.js |

## Before/after (fair: same scenario driver only exists in B, so only "static" compares builds)
- **static, 5 interleaved reps**: A (session start) 1322 vs B 1485 bench fps (**+12.3%**), p5 761 vs 1172 (**+54%**). Both are inside A's run-to-run spread (A drifted 1524 → 1186 over the rounds), so: B is at least as fast, the size of the gain is not proven.
- **Noise floor**: B vs the SAME B jar on single runs differed up to 17% (tnt 1179 vs 1010). Single-run differences under ~15% are noise on this PC.
- B alone per scenario (avg / 1% low / 0.1% low / p99 ms): combat 1501/363/175/2.21, cosmetics 1409/329/160/2.54, 154 armor stands + 50 minecarts 918/285/116/2.49, 120 TNT + particles ~1010-1179/185-303, 300 items 484/179/96/4.50. Entities allocate 500-870 MB/s on the render thread (vanilla/mod entity rendering, not Orbit: Orbit stays ~8% of samples).

## Regressions
- None proven. Competitive skips waypoint outlines and aura edges during fights by design; your own cape is vanilla for 4 s after a hit in Competitive.

## Remaining bottlenecks (ranked)
1. Present/GPU wait (~46%): render distance 32 is the lever; motion blur second.
2. Draw submission (~30%): Sodium/vanilla; entity-heavy scenes (items, armor stands) dominate there.
3. Orbit (~8-12%): waypoint outline draw (vanilla drawOutline + Fabric world-event reflection), HUD text, hand embers.
4. Chunk work (~9%, 27% while items spawn).

## Needs real multiplayer testing
Competitive combat trimming of other players' cosmetics, lobby mode (player hiding, particles), Ranked tab memo, cape memo with many players, cloth capes on others.

## Recommendation
Installed: B is stable (no Orbit errors in ~20 launches) and at least as fast as the old build. The big FPS wins are settings only you can choose: render distance (32 → 12-16) and motion blur.
