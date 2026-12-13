# Porting a web Orbit page to native Orbit (Rust + egui)

The user wants **every page of the web Orbit, as it is in the browser, but better** in the native app.
The web app: `Downloads\orbit\ui` (index.html, style.css, ui/*.js) + its backend `Downloads\orbit\src\*.js` (Node).
Reference screenshots of every web page: `ref\<tab>-<n>.png` (1200x740, n = scroll position 0,1,2…). MATCH THEM.

## Your copy
You work in your own copy `Downloads\orbit\native-<you>` (same layout as `native`). Never edit `native` or another worker's copy.
Build (Git Bash):
```
cd "/c/Users/Abdul Ahad/Downloads/orbit/native-<you>"
export PATH="/c/ProgramData/OrbitBuild/mingw64/bin:$HOME/.cargo/bin:$PATH"
export CARGO_TARGET_DIR="C:/ProgramData/OrbitBuild/t-<you>"
cargo build --release      # first build ~2-3 min (deps), then ~20 s
cargo test --release
```
(If build.rs/windres fails because another worker wrote the same file at that moment, just rebuild.)
Screenshot a page without stealing focus (the user may be gaming; NEVER take focus):
```
powershell -File tools\shoot.ps1 -Exe "C:\ProgramData\OrbitBuild\t-<you>\release\orbit.exe" -Page skins -Out "C:\ProgramData\OrbitBuild\t-<you>\skins.png"
```
then Read the PNG and compare with `ref\skins-0.png`. Page ids = web data-tab names (games, play, mods, packs, speedrun, hud, skins, winter, ranked, ai, history, settings, nitro, support, console, admin).
You cannot click in the window. To show a sub-tab/state in a screenshot, add an env-var test hook in YOUR file (e.g. `ORBIT_SUBTAB=boost`) and pass `-Env "ORBIT_SUBTAB=boost"`.

## Structure (already set up)
- `src/pages/mod.rs`: the Page enum + dispatch. Each page is `src/pages/<page>.rs` with `pub fn ui(app: &mut App, ui: &mut egui::Ui, content: Rect, t: f32)`; `content` = area under the nav, `t` = seconds (for animation).
- Put the page's backend (ports of src/*.js) in `src/pages/<page>/<x>.rs` (declare `mod x;` inside `<page>.rs`). Sibling pages can use each other's modules via `super::<page>::<x>` if you make items `pub(crate)`.
- `src/kit.rs` = the shared look: colours (TEXT, MUTED, DIM, ACCENT, GOOD, WARN, GLASS, GLASS_HI), `glass(ui, app.winter, |ui| ..)` frosted card with snow drift, `switch`, `row`, `label_small`, `eyebrow`, `hero(ui, "Wear your legend.", Some("legend"), 64.0)`, `page_head`, `candy_button`, `ghost_button`, `segmented`, `stat_tile`, `status_pill`, `tag`, `empty_state`, `center_col`, `display(size)` (Poppins), `day_key`/`days_from_civil`. Use them; you may ADD new helpers to kit.rs only inside a clearly marked block `// ---- <you> helpers` at the end (the merge appends those blocks).
- `src/net.rs` = HTTP: `net::get_json`, `get_json_auth`, `post_json`, `get_bytes`, `download_verified(url, ("sha512", hex), dest)`, `enc`. Always verify downloads.
- App (src/main.rs) fields you can use: `app.paths` (mc, data=~/.orbit, instance, mods()), `app.settings` (serde_json Value of settings.json; change then `app.persist()`), `app.shared` (Mutex: state, log, account, mods, pings…), `app.account()` (account.bin JSON: profile{id,name,skinUrl,slim}, mc{token,expiresAt}, msaRefresh), `app.toast("…")`, `app.state::<MyState>()` (your page's own persistent state, any `Default` type), `app.winter`, `app.motion()`, `app.busy()` (game running/preparing), `app.skin_tex`, `app.start_game(&ctx)`, `app.go(Page::X, &ctx)`.
- Long work (network, disk scans) runs on a `std::thread`, results into an `Arc<Mutex<..>>` in your state, then `ctx.request_repaint()`. Never block the UI thread.
- The glow renderer has NO symbol fonts: draw icons (arrows, chevrons, X, checkmarks, play triangles) with the painter, don't use Unicode symbols. Plain text glyphs are fine.
- If you truly need a change in a shared file (main.rs, launch.rs, mods.rs, auth.rs, net.rs, Cargo.toml), make it in your copy AND write it in `PATCHES.md` in your copy (file, what, why, exact code), so the merge can apply it. Keep such changes minimal. New crates: add with `cargo add` and list them in PATCHES.md.

## Look
Copy the reference screenshots closely: layout, spacing, type sizes, the big Poppins headings with the icy accent word, glass cards, candy-striped primary buttons, sub-tab segmented controls, the 3D player where the web shows one. "Better" = smoother, faster, crisper, no layout jank, real data. The user hates flat "AI slop" and purple gradients, and NO red in Orbit UI (soft white accent). He rejected a plain generic egui UI on sight: it must look like Orbit.

## Hard safety rules (the user's real PC and accounts)
- Never start Minecraft or java. Never kill processes. Never apply PC tweaks, registry, DNS, power-plan or network changes, never run elevated commands. Implement those buttons, but do not trigger them.
- Never upload or change the user's skin or cape (Mojang API), never post to ntfy/relay/chat/support endpoints, never call owner/admin signing actions. Reading public APIs (Modrinth, Mojang profile lookups, tier lists) is fine.
- Do not write into `%USERPROFILE%\.orbit` or `.minecraft` while testing, except what simply opening a page already does in the web app (caches). No test downloads of mods into the real instance.
- Don't touch `native` (the user's installed build comes from it).

## Report back (short)
Files you created/changed, what works, what's not done, anything in PATCHES.md, and the path of one screenshot per page.

## Codex (OpenAI) as reviewer
`tools/codex.sh ask|reply|review|ideas|model` talks to Codex read-only; the whole conversation is in `collab/THREAD.md`, ideas in `IDEAS.md`. Claude builds, Codex reviews; never both editing.

## UPDATE (user is gaming right now)
Test windows now open OFF-SCREEN (ORBIT_NO_FOCUS puts them at -4000,-4000, no taskbar). Run the shooter with
`powershell -ExecutionPolicy Bypass -File tools\shoot.ps1 ...`. NEVER open any visible window, never take focus,
never launch java/Minecraft. If your copy's main.rs lacks the off-screen line, it was added for you already.
