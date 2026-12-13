
## Codex ideas: native Orbit's GUI and performance overall: look at native/src/main.rs, kit.rs, pages/*.rs vs the web UI in orbit/ui (style.css, page-fx.js, scroll-fx.js). Focus: making the native GUI match the web 1:1 (motion, scroll reveals, typography, spacing) and making it faster (frame time, idle CPU/GPU, startup, memory). (2026-12-12)

1. In `main.rs:535,595`, replace the always-on 33 ms repaint with repaint requests only while an animation is active; the current loop redraws at ~30 FPS even when idle and caps motion at 30 FPS.

2. Port `page-fx.js` into shared page helpers: stagger cards and headings as they enter view, and add the scroll progress indicator and subtle pointer spotlight; these effects are missing across most native pages.

3. Match Play’s scroll story from `scroll-fx.js` in `pages/play.rs`: drive the hero, panorama camera, server gallery, and section reveals from one normalized scroll position; that is the web UI’s biggest motion difference.

4. Match the web type system in `main.rs:337–340` and `kit.rs`: the native app loads only Poppins SemiBold for display text and uses egui defaults for body text, while the web uses Segoe UI Variable; align font, weight, tracking, and line height so headings and controls feel consistent.

5. Define shared spacing and type tokens in `kit.rs` from the web’s CSS values, then use them across pages; native currently mixes hand-set sizes and spacing, which makes page headers and cards drift from the web layout.

6. Make scroll easing consistent for mouse wheels and trackpads in `main.rs:492–510`; the native hook smooths only wheel/unknown sources, while the web eases all non-zoom wheel input, so trackpad scrolling can feel different.

7. Use reduced-motion and window/game state to pause nonessential animation and repaint work; web pauses animations behind a running game, while native’s global animation repaint continues.

8. Keep panorama rendering static on pages that do not need camera motion, and animate only the active Play scene; this cuts repeated image drawing and texture work while preserving the world backdrop.