package orbit.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * The Right Shift menu: tiles. Each shows the module itself, live, on a plate; the strip under it carries the name and turns
 * soft white when it is on. Click = on/off, the sliders or a right click = its settings page, typing searches.
 *
 * HudEditor owns the screen and the HUD dragging; it calls draw / click / scroll / key while the panel shows. Every
 * setting is the same hud.properties key as before (or Perf's), so nothing a player set is lost.
 */
final class Modules {
    private Modules() {}

    private static java.lang.reflect.Method rootLayer;
    private static boolean layerWarned;
    static final int ACC = 0xFFE8EAED;   // soft white: the only accent here (no red in this menu)
    private static final int INK = 0xFF121317;
    static final String[] CATS = { "All", "PvP", "HUD", "Visual", "Performance", "QoL", "Hypixel", "Starred" };
    private static final int STARRED = 7;
    private static final int[] ORDER = { 0, STARRED, 1, 2, 3, 4, 5, 6 };   // how the sidebar lists them
    private static int place(int c) { for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == c) return i; return 0; }
    private static final int C_PVP = 1, C_HUD = 2, C_VISUAL = 3, C_PERF = 4, C_QOL = 5, C_HYP = 6;

    /** One card. on/toggle: the switch (null = none). value/step: a stepper. gear: settings action. key/bindTo: a key. */
    static final class Card {
        final String id, name, desc; final int cat;
        BooleanSupplier on; Runnable toggle; Supplier<String> value; IntConsumer step; Runnable gear; Supplier<String> key; String bindTo; boolean go;
        Card(String id, String name, String desc, int cat) { this.id = id; this.name = title(name); this.desc = desc; this.cat = cat; }
    }
    /** Every name the same way: "Fast loading screen" -> "Fast Loading Screen". */
    private static String title(String s) { StringBuilder b = new StringBuilder(s); for (int i = 0; i < b.length(); i++) if (i == 0 || b.charAt(i - 1) == ' ') b.setCharAt(i, Character.toUpperCase(b.charAt(i))); return b.toString(); }
    private static volatile List<Card> cards;

    private static final Set<String> VISUAL = Set.of("fullbright", "motionblur", "zoom"), QOL = Set.of("sprint", "waypoints", "music", "lyrics", "stopwatch"), HYP = Set.of("bedwars");
    private static Card flag(String id, String name, String desc, int cat, String sec, String key, boolean def) {
        Card c = new Card(id, name, desc, cat);
        c.on = () -> Hud.b(sec, key, def);
        c.toggle = () -> { Hud.put(sec, key, !Hud.b(sec, key, def)); Hud.save(); };
        return c;
    }
    private static Supplier<String> keyOf(String sec, int def) { return () -> HudEditor.keyName((int) Hud.f(sec, "key", def)); }
    private static IntConsumer steps(String sec, String key, int[] values, int def) {
        return d -> {
            int cur = (int) Hud.f(sec, key, def), i = 0;
            while (i < values.length - 1 && values[i] < cur) i++;
            Hud.put(sec, key, values[Math.max(0, Math.min(values.length - 1, i + d))]); Hud.save();
        };
    }
    private static IntConsumer modSteps(Perf.ModOpt o, String[] values) {
        return d -> {
            String cur = Perf.mod(o); int i = 0;
            for (int k = 0; k < values.length; k++) if (values[k].equals(cur)) i = k;
            Perf.setMod(o, values[Math.max(0, Math.min(values.length - 1, i + d))]);
        };
    }
    private static Card mod(Perf.ModOpt o, String name, String desc) {
        if (Perf.mod(o) == null || VK && name.startsWith("Sodium")) return null;
        Card c = new Card("mod:" + o.key(), name, desc, C_PERF);
        c.on = () -> Perf.modOn(o);
        c.toggle = () -> Perf.setMod(o, Perf.modOn(o) ? o.off() : o.on());
        return c;
    }

    private static final boolean VK = System.getProperty("orbit.vk.on") != null;   // Sodium is not in the game then
    /** Off the game's thread, once a world is up: the first Right Shift used to wait 35 ms for this list. */
    static void warm() { if (cards == null) { List<Card> l = build(); if (cards == null) cards = l; } }
    private static List<Card> build() {
        List<Card> l = new ArrayList<>();
        for (int i = 0; i < Hud.IDS.length; i++) {
            String id = Hud.IDS[i];
            int cat = HYP.contains(id) ? C_HYP : VISUAL.contains(id) ? C_VISUAL : QOL.contains(id) ? C_QOL : Hud.PVP.contains(id) || Hud.COUNT.containsKey(id) ? C_PVP : C_HUD;
            Card c = flag(id, Hud.NAMES[i], Hud.desc(id), cat, id, "on", Hud.defOn(id));
            c.gear = () -> page(id);   // its settings sheet (Move on screen is in it)
            if ("stopwatch".equals(id)) { c.key = keyOf("stopwatch", Fx.SW_KEY); c.bindTo = "stopwatch"; }
            if ("minimap".equals(id)) { c.key = keyOf("minimap", Minimap.KEY); c.bindTo = "minimap"; }   // the full map
            l.add(c);
        }
        // Visual
        l.add(flag("x:pet", "Pet", "Your pet on your shoulder or head", C_VISUAL, "pets", "bunny", true));
        Card em = flag("x:emotes", "Emotes", "Hold the key, scroll, let go to play", C_VISUAL, "pets", "emotes", true);
        em.key = keyOf("pets", Pets.KEY_B); em.bindTo = "pets"; l.add(em);
        l.add(flag("x:party", "Party lineup", "Your party beside you in the menus", C_VISUAL, "party", "on", true));
        l.add(flag("x:menu", "Orbit main menu", "Orbit's title screen (off: Minecraft's)", C_VISUAL, "menu", "orbit", true));
        l.add(flag("x:pause", "Orbit pause menu", "Orbit's Esc menu in game (off: Minecraft's)", C_VISUAL, "menu", "pause", true));
        l.add(flag("x:splash", "Orbit loading screen", "Orbit's loading screen  ·  next launch", C_VISUAL, "menu", "splash", true));
        l.add(flag("x:deathscene", "Death scene", "A short cinematic when you die", C_VISUAL, "death", "scene", true));
        l.add(flag("x:edges", "Aura screen edges", "Your aura's glow around the screen", C_VISUAL, "cos", "edges", true));
        l.add(flag("x:hands", "Flames on screen", "Flaming hands in first person", C_VISUAL, "cos", "handsScreen", true));
        // Looks: Pack Tweaks, Custom Skies, PvP Packs (the gear opens each page)
        Card pt = new Card("x:packtweaks", "Pack Tweaks", "Low fire, low shield, small sword, clear glass", C_VISUAL);
        pt.gear = () -> { Hud.save(); Looks.open(Looks.TWEAKS); }; l.add(pt);
        Card sk = new Card("x:skies", "Custom Skies", "Change the sky: Orbit skies, pack skies, time of day", C_VISUAL);
        sk.gear = () -> { Hud.save(); Looks.open(Looks.SKIES); }; l.add(sk);
        Card pp = new Card("x:pvppacks", "PvP Packs", "Your packs: turn on, reorder, Orbit PvP preset", C_VISUAL);
        pp.gear = () -> { Hud.save(); Looks.open(Looks.PACKS); }; l.add(pp);
        Card pm = new Card("x:packmaker", "Pack Maker", "Paint any item, or pick a quick look", C_VISUAL);
        pm.gear = () -> { Hud.save(); Looks.open(Looks.PAINT); }; l.add(pm);
        if (phoneMod()) {
            Card ph = flag("x:phone", "Pocket Phone", "A phone in your off hand: calls, reels, photos  ·  Page Up opens it", C_QOL, "phone", "on", false);
            ph.gear = Modules::phoneSettings; l.add(ph);
        }
        // QoL
        Card knife = new Card("x:knife", "Knife inspect", "Inspect and slash with any axe", C_QOL);
        knife.key = keyOf("karambit", Slash.KEY_Y); knife.bindTo = "karambit"; l.add(knife);
        Card troll = new Card("x:troll", "Troll week", "Let the Orbit owner prank you (online servers)", C_QOL);
        troll.on = Troll::on; troll.toggle = () -> { Hud.put("troll", "optin", !Troll.on()); Hud.save(); }; l.add(troll);
        Card clipsCard = new Card("x:clips", "Clips", "Your clips: share links, the studio, 30 s or 1 min  ·  = saves one", C_QOL);
        clipsCard.gear = ClipsScreen::open; l.add(clipsCard);
        l.add(flag("x:stream", "Stream-safe mode", "Hides coordinates, the server address and F3 positions while you record", C_QOL, "stream", "on", false));
        l.add(flag("x:autohud", "Auto HUD preset", "Mace, crystals or blocks pick the layout", C_QOL, "profile", "auto", false));
        lunar(l);
        // Performance
        Card c = flag("p:menucap", "Menu FPS cap", "Inventory, chests and pause menu", C_PERF, "perf", "menuCap", false);
        c.value = () -> (int) Hud.f("perf", "menuFps", 60) + " fps"; c.step = steps("perf", "menuFps", new int[] { 30, 45, 60, 90, 120, 144 }, 60); l.add(c);
        c = flag("p:bgcap", "Background FPS cap", "While another window has focus", C_PERF, "perf", "bgCap", false);
        c.value = () -> (int) Hud.f("perf", "bgFps", 30) + " fps"; c.step = steps("perf", "bgFps", new int[] { 5, 10, 15, 30, 60 }, 30); l.add(c);
        if (VK) l.add(flag("p:warp", "Orbit Warp", "Turning stays smooth even when the game hitches  ·  it shows pictures between frames, turned to where your mouse points now", C_PERF, "perf", "warp", true));
        Card fsr = new Card("p:fsr", "FSR upscaling", FsrKeys.present() ? "Draws fewer pixels, then sharpens" : "Draws fewer pixels, then sharpens. Installs at the next start", C_PERF);
        if (!FsrKeys.present()) fsr.on = FsrKeys::queued; else fsr.gear = () -> { try { action(4, 1); } catch (Exception ignored) {} };
        fsr.toggle = () -> { try { action(4, 0); } catch (Exception ignored) {} }; l.add(fsr);
        l.add(flag("p:guard", "FPS guard", "Steps settings down when FPS stays under refresh", C_PERF, "perf", "guard", false));
        l.add(flag("p:precise", "Precise frame limiter", "Even frame pacing at your FPS cap", C_PERF, "perf", "precise", false));
        l.add(flag("p:fastsplash", "Fast loading screen", "Skips 1.5 s of fade on launch and reloads", C_PERF, "perf", "fastSplash", true));
        l.add(flag("p:lite", "Lite visuals", "Skips Orbit's costly add-on visuals", C_PERF, "perf", "lite", Hud.LOW_TIER));
        c = new Card("p:profile", "Performance profile", "How far Orbit trades looks for FPS  ·  Competitive: lean in fights, Stable: flat frame times", C_PERF);
        c.value = () -> { String p = Director.PROFILES[Director.profile()]; return Character.toUpperCase(p.charAt(0)) + p.substring(1); };
        c.step = d -> { Hud.put("perf", "profile", Director.PROFILES[Math.floorMod(Director.profile() + d, Director.PROFILES.length)]); Hud.save(); }; l.add(c);
        c = new Card("p:lobby", "Lobby mode", "Fewer particles, near players only, no cosmetics  ·  auto = server + Adventure", C_PERF);
        final String[] LM = { "auto", "on", "off" };
        c.value = () -> { String v = Hud.s("perf", "lobby", "off"); return Character.toUpperCase(v.charAt(0)) + v.substring(1); };
        c.step = d -> { int i = java.util.Arrays.asList(LM).indexOf(Hud.s("perf", "lobby", "off")); Hud.put("perf", "lobby", LM[Math.floorMod(Math.max(0, i) + d, LM.length)]); Hud.save(); }; l.add(c);
        c = flag("p:lobbyhide", "Lobby: hide far players", "Only draws players near you or under your crosshair", C_PERF, "perf", "lobbyHidePlayers", true);
        c.value = () -> (int) Hud.f("perf", "lobbyRadius", 10) + " blocks"; c.step = steps("perf", "lobbyRadius", new int[] { 4, 6, 10, 16, 32, 64 }, 10); l.add(c);
        l.add(flag("p:warm", "Warm start", "Preloads game classes in menus so first hits and explosions don't hitch", C_PERF, "perf", "warm", true));
        l.add(flag("p:monitor", "Performance monitor", "Logs 1%/0.1% lows and what limits your FPS each minute", C_PERF, "perf", "monitor", false));
        // FPS experiments (Exp): compare them with the A/B test in real fights
        l.add(flag("p:borderless", "Borderless fullscreen", "Monitor-sized window instead of exclusive fullscreen  ·  live", C_PERF, "perf", "borderless", false));
        if (!VK && Perf.mod(Perf.SODIUM_AHEAD) != null) {
            c = new Card("p:ahead", "Sodium render-ahead", "CPU frames queued ahead of the GPU: fewer = less input lag  ·  live", C_PERF);
            c.value = () -> { int a = Exp.ahead(); return (a < 0 ? Perf.mod(Perf.SODIUM_AHEAD) : String.valueOf(a)) + " frames"; };
            c.step = d -> { int a = Exp.ahead(); if (a < 0) a = Integer.parseInt(Perf.mod(Perf.SODIUM_AHEAD)); Exp.setAhead(Math.max(1, Math.min(3, a + d)), true); }; l.add(c);
        }
        c = new Card("p:core", "Render thread core hint", "Asks Windows to prefer one core for rendering (a hint, never pinned)", C_PERF);
        c.value = () -> { int v = (int) Hud.f("perf", "idealCore", -1); return v < 0 ? "Off" : "CPU " + v; };
        c.step = d -> { int v = (int) Hud.f("perf", "idealCore", -1), i = 0; for (int k = 0; k < Exp.CORES.length; k++) if (Exp.CORES[k] == v) i = k;
            int n = Exp.CORES[Math.floorMod(i + d, Exp.CORES.length)]; Hud.put("perf", "idealCore", n < Runtime.getRuntime().availableProcessors() ? n : -1); Hud.save(); }; l.add(c);
        l.add(flag("p:memwatch", "Memory watch", "RAM + heap in the perf log, warns when memory runs low", C_PERF, "perf", "memWatch", false));
        c = new Card("p:ab", "FPS A/B test", "Flips the experiment every 15 s  ·  results: config/orbit/fps-experiments.txt", C_PERF);
        c.on = Exp::abRunning; c.toggle = Exp::abToggle;
        c.value = Exp::abLabel; c.step = d -> { if (!Exp.abRunning()) { Hud.put("perf", "abExp", Math.floorMod(Exp.abExp() + d, Exp.AB_NAMES.length)); Hud.save(); } };
        c.key = keyOf("fpsab", 0); c.bindTo = "fpsab"; l.add(c);
        c = new Card("p:entitydist", "Entity distance", "How far mobs and players render", C_PERF);
        c.value = () -> Perf.entityDistance() + "%"; c.step = Perf::stepEntityDistance; l.add(c);
        c = new Card("p:particles", "Particles", "How many particles Minecraft spawns", C_PERF);
        c.value = () -> Perf.enumName("method_42475"); c.step = d -> Perf.stepEnum("method_42475", d); l.add(c);
        c = new Card("p:shadows", "Entity shadows", "The round shadow under mobs and players", C_PERF);
        c.on = () -> Perf.bool("method_42435"); c.toggle = () -> Perf.flip("method_42435"); l.add(c);
        c = new Card("p:clouds", "Clouds", "Off is the fastest", C_PERF);
        c.value = () -> Perf.enumName("method_42528"); c.step = d -> Perf.stepEnum("method_42528", d); l.add(c);
        Card g = mod(Perf.GNETUM, "Gnetum", "Draws the HUD at its own lower FPS  ·  next launch");
        if (g != null) {
            if (Perf.mod(Perf.GNETUM_FPS) != null) {
                String[] fs = new String[Perf.GNETUM_FPS_STEPS.length];
                for (int i = 0; i < fs.length; i++) fs[i] = String.valueOf(Perf.GNETUM_FPS_STEPS[i]);
                g.value = () -> Perf.mod(Perf.GNETUM_FPS) + " fps"; g.step = modSteps(Perf.GNETUM_FPS, fs);
            }
            l.add(g);
        }
        for (Card m : new Card[] {
                mod(Perf.GNETUM_HUD, "Gnetum FPS counter", "Gnetum's own FPS readout  ·  next launch"),
                mod(Perf.CULL, "Entity culling", "Skips entities behind walls  ·  next launch"),
                mod(Perf.CULL_BE, "Block entity culling", "Skips chests and signs behind walls  ·  next launch"),
                mod(Perf.SODIUM_CULL, "Sodium entity culling", "Sodium's own culling  ·  OpenGL, next launch"),
                mod(Perf.SODIUM_FOG, "Sodium fog occlusion", "Skips chunks hidden in fog  ·  next launch"),
                mod(Perf.SODIUM_ANIM, "Animate visible only", "Animated textures on screen only  ·  next launch") }) if (m != null) l.add(m);
        if (Perf.mod(Perf.PARTICLE_DIST) != null) {
            c = new Card("mod:particleDist", "Particle distance", "Particle Core's render range  ·  next launch", C_PERF);
            c.value = () -> Math.round(Float.parseFloat(Perf.mod(Perf.PARTICLE_DIST)) * 100) + "%"; c.step = modSteps(Perf.PARTICLE_DIST, Perf.PARTICLE_STEPS); l.add(c);
        }
        return l;
    }

    // ------------------------------------------------------------------ Orbit's Lunar-style modules (Fx)
    private static int nearest(float[] v, float cur) { int b = 0; for (int i = 0; i < v.length; i++) if (Math.abs(v[i] - cur) < Math.abs(v[b] - cur)) b = i; return b; }
    private static Card stepper(Card c, String sec, String key, float[] v, String[] labels, float def) {
        c.value = () -> labels[nearest(v, Hud.f(sec, key, def))];
        c.step = d -> { Hud.put(sec, key, v[Math.max(0, Math.min(v.length - 1, nearest(v, Hud.f(sec, key, def)) + d))]); Hud.save(); };
        return c;
    }
    private static final float[] SCALES = { 0.5f, 0.6f, 0.75f, 0.85f, 1f, 1.15f, 1.25f, 1.5f };
    private static final String[] SCALE_N = { "50%", "60%", "75%", "85%", "100%", "115%", "125%", "150%" };
    private static Card hudEditor(String sec, String name, String desc) {
        Card c = new Card("x:" + sec, name, desc, C_HUD);
        c.on = () -> !Hud.b(sec, "hide", false);
        c.toggle = () -> { Hud.put(sec, "hide", !Hud.b(sec, "hide", false)); Hud.save(); };
        return stepper(c, sec, "scale", SCALES, SCALE_N, 1f);
    }
    private static Card optStep(String id, String name, String desc, int cat, String getter, int[] values, String[] labels) {
        Card c = new Card(id, name, desc, cat);
        c.value = () -> { int cur = Fx.optInt(getter, values[0]); if (labels != null) for (int i = 0; i < values.length; i++) if (values[i] == cur) return labels[i]; return String.valueOf(cur); };
        c.step = d -> { int cur = Fx.optInt(getter, values[0]), i = 0; while (i < values.length - 1 && values[i] < cur) i++; Fx.setOptInt(getter, values[Math.max(0, Math.min(values.length - 1, i + d))]); };
        return c;
    }
    private static final String[][] QUICKPLAY = {
            { "Bed Wars Solo", "bedwars_eight_one" }, { "Bed Wars Doubles", "bedwars_eight_two" }, { "Bed Wars 3v3v3v3", "bedwars_four_three" }, { "Bed Wars 4v4v4v4", "bedwars_four_four" },
            { "SkyWars Solo", "solo_normal" }, { "SkyWars Insane", "solo_insane" }, { "SkyWars Doubles", "teams_normal" }, { "Murder Mystery", "murder_classic" },
            { "Duels Classic", "duels_classic_duel" }, { "Duels Sumo", "duels_sumo_duel" }, { "Duels UHC", "duels_uhc_duel" }, { "Duels Bridge", "duels_bridge_duel" }, { "Duels OP", "duels_op_duel" },
            { "TNT Run", "tnt_tntrun" }, { "Build Battle", "build_battle_solo_normal" } };
    private static void lunar(List<Card> l) {
        // PvP
        float[] colours = new float[Fx.OUTLINE_NAMES.length];
        for (int i = 0; i < colours.length; i++) colours[i] = i;
        l.add(stepper(flag("x:outline", "Block Outline", "The outline on the block you aim at", C_PVP, "outline", "on", false), "outline", "color", colours, Fx.OUTLINE_NAMES, 0));
        l.add(stepper(new Card("x:outlinew", "Outline width", "Block Outline's line thickness", C_PVP), "outline", "width", new float[] { 0.75f, 1f, 1.5f, 2f, 3f, 4f }, new String[] { "Thin", "1x", "1.5x", "2x", "3x", "4x" }, 1.5f));
        Card hb = new Card("x:hitbox", "Hitboxes", "Entity hitboxes (F3+B): everyone, living or players", C_PVP);
        hb.on = Fx::hitboxes; hb.toggle = Fx::toggleHitboxes;
        stepper(hb, "hitbox", "mode", new float[] { 0, 1, 2 }, Fx.HB_MODES, 2); l.add(hb);
        l.add(stepper(flag("x:particles", "Particle Changer", "Sharpness sparks on every hit, more crits", C_PVP, "particles", "on", false), "particles", "mult", new float[] { 1, 2, 3, 4, 5 }, new String[] { "x1", "x2", "x3", "x4", "x5" }, 2));
        Card sn = flag("x:snaplook", "Snaplook", "Hold the key to look back at yourself", C_PVP, "snaplook", "on", false);
        sn.key = keyOf("snaplook", Fx.SNAP_KEY); sn.bindTo = "snaplook"; l.add(sn);
        // HUD: vanilla element editors
        Card look = new Card("x:hudlook", "HUD look", "How all HUD boxes look: clean, glass, square or only text", C_HUD);
        look.value = () -> Hud.LOOK_NAMES[Hud.look()]; look.step = d -> { Hud.put("hud", "look", Hud.LOOKS[Math.floorMod(Hud.look() + d, Hud.LOOKS.length)]); Hud.save(); }; l.add(look);
        l.add(hudEditor("bossbar", "Boss Bar", "Show, hide or resize the boss bar"));
        l.add(hudEditor("scoreboard", "Scoreboard", "Show, hide or resize the sidebar"));
        l.add(hudEditor("titles", "Titles", "Show, hide or resize big titles"));
        l.add(stepper(flag("x:tabping", "Tab List", "Ping in ms instead of bars, and its size", C_HUD, "tablist", "ping", false), "tablist", "scale", SCALES, SCALE_N, 1f));
        // Visual
        l.add(flag("x:shinypots", "Shiny Pots", "Potions get the enchant glint back", C_VISUAL, "shinypots", "on", false));
        l.add(stepper(flag("x:weather", "Weather Changer", "Your own weather, only you see it", C_VISUAL, "weather", "on", false), "weather", "mode", new float[] { 1, 2, 3 }, new String[] { "Clear", "Rain", "Thunder" }, 1));
        int[] fovs = new int[21]; for (int i = 0; i < fovs.length; i++) fovs[i] = 30 + i * 5;
        l.add(optStep("x:fov", "FOV Changer", "Field of view, up to 130", C_VISUAL, Fx.FOV, fovs, null));
        l.add(optStep("x:menublur", "Menu Blur", "How much menus blur the world behind", C_VISUAL, Fx.BLUR, new int[] { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 }, new String[] { "Off", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10" }));
        Card cb = new Card("x:chunks", "Chunk Borders", "Chunk edges around you (F3+G)", C_VISUAL);
        cb.on = Fx::chunks; cb.toggle = Fx::toggleChunks; l.add(cb);
        l.add(flag("x:itemphysics", "Item Physics", "Dropped items lie flat and stop spinning", C_VISUAL, "itemphysics", "on", false));
        l.add(flag("x:uhc", "UHC Overlay", "Dropped gold, golden apples and heads drawn bigger", C_VISUAL, "uhc", "on", false));
        float[] gl = new float[Tweaks.GLINT_NAMES.length]; for (int i = 0; i < gl.length; i++) gl[i] = i;
        Card gc = stepper(new Card("x:glint", "Glint Colorizer", "Enchant glint in your colour  ·  reloads packs", C_VISUAL), "tweaks", "glintColor", gl, Tweaks.GLINT_NAMES, 0);
        gc.on = () -> Tweaks.on("glint");
        gc.toggle = () -> { Hud.put("tweaks", "glint", !Tweaks.on("glint")); Hud.save(); Tweaks.apply(null); };
        java.util.function.IntConsumer gs = gc.step; gc.step = d -> { gs.accept(d); if (Tweaks.on("glint")) Tweaks.apply(null); };
        l.add(gc);
        l.add(stepper(new Card("x:pop", "Totem pop size", "How big the popped totem flies over your screen", C_VISUAL), "totem", "pop", new float[] { 0.0001f, 0.25f, 0.4f, 0.6f, 0.8f, 1f }, new String[] { "Off", "25%", "40%", "60%", "80%", "100%" }, 1f));
        l.add(flag("x:tnt", "TNT Countdown", "Seconds left above lit TNT", C_VISUAL, "tnt", "on", false));
        l.add(flag("x:owntag", "Own Nametag", "See your own nametag in F5", C_VISUAL, "nametag", "own", false));
        l.add(stepper(new Card("x:tagbg", "Nametag Background", "How dark the box behind nametags is", C_VISUAL), "nametag", "bg", new float[] { -1, 0, 0.15f, 0.25f, 0.4f, 0.6f }, new String[] { "Game", "Off", "15%", "25%", "40%", "60%" }, -1));
        l.add(stepper(new Card("x:tagscale", "Nametag Size", "Bigger or smaller nametags", C_VISUAL), "nametag", "scale", SCALES, SCALE_N, 1f));
        l.add(flag("x:hidetags", "Hide Nametags", "Hide other players' nametags", C_VISUAL, "nametag", "hide", false));
        // QoL: chat and keys
        l.add(flag("x:chattime", "Chat Timestamps", "The time before every chat line", C_QOL, "chat", "time", false));
        l.add(flag("x:chatstack", "Stack Repeats", "Repeated chat lines become one with x3", C_QOL, "chat", "stack", false));
        l.add(flag("x:chatcopy", "Click to Copy", "Click a chat line to copy it", C_QOL, "chat", "copy", false));
        l.add(flag("x:nick", "Nick Hider", "Your name shows as a nick  ·  .orbit nick <name>", C_QOL, "nick", "on", false));
        l.add(flag("x:autotext", "Auto Text", "Keys that send your lines  ·  .orbit text 1 <msg>", C_QOL, "autotext", "on", false));
        for (int i = 1; i <= 3; i++) {
            Card at = new Card("x:autotext" + i, "Auto Text " + i, "Key for line " + i + "  ·  .orbit text " + i + " <msg>", C_QOL);
            at.key = keyOf("autotext" + i, 0); at.bindTo = "autotext" + i; l.add(at);
        }
        Card rm = flag("x:rematch", "Rematch key", "Repeats the last queue command you typed (/play, /queue, /duel ...)", C_PVP, "rematch", "on", false);
        rm.key = keyOf("rematch", 0); rm.bindTo = "rematch"; l.add(rm);
        l.add(flag("x:ready", "Match alert", "Tabbed out while queued: the taskbar flashes and a sound plays when it starts", C_QOL, "ready", "on", false));
        l.add(flag("x:tooltips", "Scrollable Tooltips", "Mouse wheel scrolls long tooltips (Shift: sideways)", C_QOL, "tooltips", "on", false));
        Card sh = flag("x:shots", "Screenshot Copy", "F2 also copies the shot to your clipboard", C_QOL, "shots", "on", false);
        sh.gear = Fx::openShots; l.add(sh);
        // Hypixel (only acts on hypixel.net)
        l.add(flag("x:autogg", "Auto GG", "Says gg when a game ends  ·  .orbit gg <msg>", C_HYP, "autogg", "on", false));
        for (String[] q : QUICKPLAY) {
            Card c = new Card("q:" + q[1], q[0], "/play " + q[1], C_HYP);
            c.go = true;
            c.gear = () -> { if (!Fx.hypixel()) { HudEditor.hostMsg = "Quickplay works on Hypixel (mc.hypixel.net)"; return; } Hud.save(); HudEditor.close(); Fx.send("/play " + q[1]); };
            l.add(c);
        }
        Card lobby = new Card("q:lobby", "Lobby", "Back to the main lobby  ·  /lobby", C_HYP);
        lobby.go = true;
        lobby.gear = () -> { if (!Fx.hypixel()) { HudEditor.hostMsg = "Quickplay works on Hypixel (mc.hypixel.net)"; return; } Hud.save(); HudEditor.close(); Fx.send("/lobby"); };
        l.add(lobby);
    }

    // ------------------------------------------------------------------ state
    static int cat;
    static String query = "";
    private static float scroll, scrollTo, maxScroll, indY = -1, contentIn = 1;
    private static long openedAt, catAt, lastFrame, closingAt;
    private static int catDir = 1;
    private static final Map<String, float[]> anim = new HashMap<>();   // card id -> {hover, switch}
    private static final List<Object[]> hits = new ArrayList<>();       // {x1, y1, x2, y2, action}
    private static String hoverAct;

    static void opened() {
        openedAt = System.currentTimeMillis();
        closingAt = 0; cfg = null;
        Perf.refresh();
        if (cards == null) cards = build();
        scroll = scrollTo = 0;
    }
    /** Esc / Right Shift / the close button: plays the close animation, then HudEditor closes. */
    static void requestClose() { if (closingAt == 0) { closingAt = System.currentTimeMillis(); Hud.save(); } }
    static boolean closing() { return closingAt != 0; }

    // Starred modules (menu.stars, a comma list of card ids): their own tab, and first in "All"
    private static java.util.LinkedHashSet<String> stars;
    private static String starsFrom;
    private static java.util.Set<String> stars() {
        String s = Hud.s("menu", "stars", "");
        if (stars == null || !s.equals(starsFrom)) { starsFrom = s; stars = new java.util.LinkedHashSet<>(); for (String i : s.split(",")) if (!i.isBlank()) stars.add(i); }
        return stars;
    }
    private static void star(Card c) {
        java.util.LinkedHashSet<String> n = new java.util.LinkedHashSet<>(stars());
        if (!n.remove(c.id)) n.add(c.id);
        Hud.put("menu", "stars", String.join(",", n)); Hud.save();
    }

    private static Class<?> phone;
    private static boolean phoneLooked;
    /** The Pocket Phone mod is in this game (Orbit's launcher puts it there). */
    private static boolean phoneMod() {
        if (!phoneLooked) { phoneLooked = true; try { phone = Class.forName("pocket.PhoneMod", false, Hud.client().getClass().getClassLoader()); } catch (Throwable ignored) {} }
        return phone != null;
    }
    private static void phoneSettings() {
        if (!Hud.b("phone", "on", false)) { HudEditor.hostMsg = "Turn the phone on first"; return; }
        Hud.save(); HudEditor.close();
        try { phone.getMethod("openSettings").invoke(null); } catch (Throwable t) { System.out.println("[Orbit] phone settings: " + t); }
    }

    private static List<Card> shown() {
        String q = query.trim().toLowerCase();
        List<Card> out = new ArrayList<>();
        for (Card c : cards) {
            boolean match = q.isEmpty() ? cat == 0 || (cat == STARRED ? stars().contains(c.id) : c.cat == cat) : c.name.toLowerCase().contains(q) || c.id.substring(c.id.indexOf(':') + 1).toLowerCase().contains(q) || c.desc.toLowerCase().contains(q) || CATS[c.cat].toLowerCase().contains(q);
            if (match) out.add(c);
        }
        if (q.isEmpty() && cat == 0) out.sort((a, b) -> { boolean x = stars().contains(a.id), y = stars().contains(b.id); return x != y ? (x ? -1 : 1) : Integer.compare(a.cat, b.cat); });
        return out;
    }
    private static int count(int k) { int n = 0; for (Card c : cards) if (k == 0 || (k == STARRED ? stars().contains(c.id) : c.cat == k)) n++; return n; }
    static float ease(float t) { t = Math.max(0, Math.min(1, t)); return 1 - (t = 1 - t) * t * t; }
    static float approach(float cur, float to, float dt, float tau) { return cur + (to - cur) * (1 - (float) Math.exp(-dt / tau)); }
    static int mix(int a, int b, float t) {
        int r = 0;
        for (int s = 0; s < 32; s += 8) { int x = (a >>> s) & 255, y = (b >>> s) & 255; r |= Math.round(x + (y - x) * t) << s; }
        return r;
    }
    private static float hitTop = -9999, hitBot = 9999;   // while a scrolled part is drawn: a click only counts where it is seen
    private static void hit(float x1, float y1, float x2, float y2, String act) { y1 = Math.max(y1, hitTop); y2 = Math.min(y2, hitBot); if (y2 > y1) hits.add(new Object[] { x1, y1, x2, y2, act }); }
    private static String hitAt(double x, double y) {
        String f = null;
        for (Object[] h : hits) if (x >= (Float) h[0] && x < (Float) h[2] && y >= (Float) h[1] && y < (Float) h[3]) f = (String) h[4];
        return f;
    }
    static String fit(String t, float max, float sc) throws Exception {
        if (Ui.width(t, sc) <= max) return t;
        while (t.length() > 1 && Ui.width(t + "…", sc) > max) t = t.substring(0, t.length() - 1);
        return t.trim() + "…";
    }

    // ------------------------------------------------------------------ geometry
    // A window in the middle with the game around it, not a wall over it: a head with the way to Orbit's other screens, a row
    // of categories, and tiles. A tile shows the thing itself, live, on its plate; the foot says its name and whether it is on.
    private static final float TW = Win.TW, PLATE = 45, STRIP = 17, TH = PLATE + STRIP, GAP = Win.GAP, PAD = Win.PAD, HEAD = Win.HEAD, CHIPS = Win.CHIPS, FOOT = Win.FOOT;
    private static float X1, Y1, X2, Y2; private static int cols = 4;
    private static void layout() { Win.layout(); X1 = Win.X1; Y1 = Win.Y1; X2 = Win.X2; Y2 = Win.Y2; cols = Win.cols; }

    // ------------------------------------------------------------------ drawing
    private static final int LINE = Win.LINE, DIM = Win.DIM;
    static void draw(Object ctx, int mx, int my) throws Exception {
        if (cards == null) opened();
        Ui.frame(ctx);
        layout();
        long now = System.currentTimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        float open = ease((now - openedAt) / 170f);
        if (closingAt != 0) {
            float c = Math.min(1, (now - closingAt) / 110f);
            open = Math.min(open, 1 - c * c);
            if (c >= 1) { HudEditor.close(); return; }
        }
        contentIn = ease((now - catAt) / 150f);
        hits.clear();
        // its own layer above the HUD the editor draws behind it, and a dim so the world falls back a little
        try { if (rootLayer == null) rootLayer = ctx.getClass().getMethod("method_71048"); rootLayer.invoke(ctx); } catch (Throwable t) { if (!layerWarned) { layerWarned = true; System.out.println("[Orbit] modules layer: " + t); } }
        Ui.rrect(0, 0, Hud.width(), Hud.height(), 0, ((int) (0x70 * open)) << 24);
        float prev = Ui.alpha;
        Ui.alpha = open;
        Ui.push((X1 + X2) / 2, (Y1 + Y2) / 2, 0.97f + 0.03f * open);
        try {
            Win.frame(open);
            Win.head(0, query, hoverAct, dt, Modules::hit);
            if (cfg != null) settings(dt);
            else { Win.chips(CATS, ORDER, query.isEmpty() ? cat : -1, hoverAct, dt, Modules::hit); grid(X1 + PAD, Y1 + HEAD + CHIPS, X2 - PAD, Y2 - FOOT, dt); }
            foot(dt);
        } finally { Ui.pop(); Ui.alpha = prev; }
        hoverAct = hitAt(mx, my);
    }
    private static float hov(String k, boolean over, float dt) { return Win.hov(k, over, dt); }
    private static void centre(String t, float cx, float y, int col, float sc) throws Exception { Win.centre(t, cx, y, col, sc); }
    private static void chevron(float x, float y, int dir, int col) throws Exception { Win.chevron(x, y, dir, col); }

    private static void grid(float x1, float top, float x2, float y2, float dt) throws Exception {
        List<Card> list = new ArrayList<>(), games = new ArrayList<>();
        for (Card c : shown()) (c.go ? games : list).add(c);
        float tiles = (list.size() + cols - 1) / cols * (TH + GAP), gTop = tiles + (list.isEmpty() ? 0 : 6);
        maxScroll = Math.max(0, (games.isEmpty() ? tiles - GAP : gTop + 15 + (games.size() + cols - 1) / cols * (20 + GAP) - GAP) + 7 - (y2 - top));
        scrollTo = Math.max(0, Math.min(maxScroll, scrollTo));
        scroll = approach(scroll, scrollTo, dt, 0.055f);
        if (list.isEmpty() && games.isEmpty()) { centre(query.isEmpty() ? "Nothing starred yet. The star on a tile keeps it here." : "Nothing called \u201C" + query + "\u201D", (x1 + x2) / 2, (top + y2) / 2 - 3, DIM, 0.64f); return; }
        float prev = Ui.alpha, off = top + 1 - scroll + (1 - contentIn) * 5;
        Ui.alpha = prev * contentIn;
        Ui.clip(X1 + 1, top, X2 - 1, y2); hitTop = top; hitBot = y2;
        try {
            for (int i = 0; i < list.size(); i++) {
                float cx = x1 + (i % cols) * (TW + GAP), cy = off + (i / cols) * (TH + GAP);
                if (cy + TH < top || cy > y2) continue;
                tile(list.get(i), cx, cy, dt, Math.max(cy, top), Math.min(cy + TH, y2));
            }
            boolean there = Fx.hypixel();
            if (!games.isEmpty()) { Ui.text("Join a game", x1, Win.mid(off + gTop + 6, 0.62f), Win.QUIET, 0.62f); if (!there) { String t = "Only on Hypixel"; Ui.text(t, x2 - Ui.width(t, 0.58f), Win.mid(off + gTop + 6, 0.58f), Win.QUIET, 0.58f); Ui.alpha = prev * contentIn * 0.5f; } }
            for (int i = 0; i < games.size(); i++) {
                float cx = x1 + (i % cols) * (TW + GAP), cy = off + gTop + 15 + (i / cols) * (20 + GAP);
                if (cy + 20 < top || cy > y2) continue;
                Card c = games.get(i); String act = "card:" + c.id + ":gear"; float h = hov(c.id, act.equals(hoverAct), dt);
                Ui.rrect(cx, cy, cx + TW, cy + 20, 4, mix(Win.PLATE, Win.PLATE_HOT, h));
                Object st = Ui.alpha > 0.45f ? stackFor(c) : null; if (st != null) { Hud.item(st, cx + 13, cy + 10, Ui.crisp(11)); if (!there) { float al = Ui.alpha; Ui.alpha = 1; Ui.rrect(cx + 4, cy + 2, cx + 22, cy + 18, 0, 0xA0151619); Ui.alpha = al; } }
                Ui.text(fit(c.name, TW - 36, 0.61f), cx + 23, Win.mid(cy + 10, 0.61f), mix(0xFFC6C9CF, 0xFFFFFFFF, h), 0.61f);
                chevron(cx + TW - 8, cy + 10, 1, mix(0x4DFFFFFF, 0xFFFFFFFF, h));
                if (there) hit(cx, cy, cx + TW, cy + 20, act);
            }
        } finally { Ui.unclip(); Ui.alpha = prev; hitTop = -9999; hitBot = 9999; }
        Win.scrollbar(top, y2, scroll, maxScroll);
    }

    private static void tile(Card c, float x, float y, float dt, float visTop, float visBot) throws Exception {
        String val = c.value == null ? null : c.value.get();
        boolean on = c.on != null ? c.on.getAsBoolean() : val != null && !val.equalsIgnoreCase("off"), perf = c.cat == C_PERF;
        if (c.on != null && !on && val != null && !OWN.contains(c.id)) val = "Off";
        float[] a = anim.computeIfAbsent(c.id, k -> new float[] { 0, on ? 1 : 0 });
        String pre = "card:" + c.id + ":"; boolean over = hoverAct != null && hoverAct.startsWith(pre);
        a[0] = approach(a[0], over ? 1 : 0, dt, 0.045f); a[1] = approach(a[1], on ? 1 : 0, dt, 0.04f);
        float py = y + PLATE, cx = x + TW / 2, cy = y + PLATE / 2;
        int plate = mix(mix(Win.PLATE, Win.PLATE_ON, a[1]), Win.PLATE_HOT, a[0] * 0.55f);
        Win.tile(x, y, TW, PLATE, STRIP, plate, mix(mix(Win.STRIP, Win.STRIP_HOT, a[0]), ACC, a[1]));
        // what it is, live
        boolean shown = false;
        if (c.value != null || c.key != null || c.go) shown = false;
        else if (Ui.alpha > 0.5f) shown = Hud.tile(c.id, cx, cy, TW - 16, PLATE - 10);
        if (!shown && perf) {   // no picture for these: say what it does
            String d = c.desc; int cut = d.indexOf("  "); if (cut > 0) d = d.substring(0, cut);
            List<String> ls = wrap(d, TW - 14, 0.55f, val == null ? 3 : 2); float at = val == null ? cy - (ls.size() - 1) * 3.7f : y + (ls.size() == 1 ? 32 : 28.5f);
            for (int i = 0; i < ls.size(); i++) centre(ls.get(i), cx, Win.mid(at + i * 7.4f, 0.55f), 0xFFA6A9B2, 0.55f);
        } else if (!shown && !perf) {
            float iy = val != null || c.key != null ? cy - 6.5f : cy, size = Ui.crisp(val != null || c.key != null ? 16 : 21);
            if (c.id.equals("x:phone")) phonePic(cx, iy);
            else if (Ui.alpha > 0.5f) { Object st = stackFor(c); if (st == null || !Hud.item(st, cx, iy, size)) icon(c.cat, cx - 5, iy - 5, 10, 0xCCFFFFFF); }
        }
        if (!perf && (c.on != null || val != null) && a[1] < 0.99f) { int v = ((int) (0x59 * (1 - a[1]) * (1 - a[0] * 0.5f))) << 24 | plate & 0xFFFFFF; Ui.rrect(x, y, x + TW, py, 4.5f, v); }   // off: it falls back
        // the setting that is the whole point of it: a stepper or a key
        if (val != null) {
            float sc = perf ? 0.86f : 0.62f, vy = perf ? y + 14 : y + PLATE - 10.5f; String v = fit(val, TW - 34, sc);
            float l = hov(c.id + "<", (pre + "dec").equals(hoverAct), dt), r = hov(c.id + ">", (pre + "inc").equals(hoverAct), dt);
            centre(v, cx, Win.mid(vy, sc), on ? 0xFFFFFFFF : 0xA6FFFFFF, sc);
            chevron(x + 11, vy, -1, mix(DIM, 0xFFFFFFFF, l)); chevron(x + TW - 11, vy, 1, mix(DIM, 0xFFFFFFFF, r));
        } else if (c.key != null) {
            String k = fit(keyLabel(c), TW - 26, 0.6f); float kw = Math.max(16, Ui.width(k, 0.6f) + 9), ky = y + PLATE - 16.5f, kh = hov(c.id + "k", (pre + "key").equals(hoverAct), dt);
            Ui.rrect(cx - kw / 2, ky, cx + kw / 2, ky + 12, 2.5f, 0xFF0C0D0F); Ui.rrect(cx - kw / 2, ky, cx + kw / 2, ky + 11, 2.5f, mix(0xFF33353C, 0xFF484B54, kh));
            centre(k, cx, Win.mid(ky + 5.5f, 0.6f), 0xFFFFFFFF, 0.6f);
        }
        // the foot: name, and the way to its settings
        int ink = mix(mix(0xFFB4B7BD, 0xFFFFFFFF, a[0]), INK, a[1]);
        boolean opts = c.gear != null && !c.go;
        Ui.text(fit(c.name, TW - 13 - (opts ? 13 : 0), 0.64f), x + 6.5f, Win.mid(py + STRIP / 2, 0.64f), ink, 0.64f);
        float hy1 = Math.max(y, visTop), hy2 = Math.min(y + TH, visBot);
        if (hy2 <= hy1) return;
        hit(x, hy1, x + TW, hy2, pre + (c.go ? "gear" : c.toggle != null ? "toggle" : c.gear != null ? "gear" : "none"));
        if (c.value != null && py <= visBot) { hit(x, hy1, cx - 14, py, pre + "dec"); hit(cx + 14, hy1, x + TW, py, pre + "inc"); }
        else if (c.key != null && py <= visBot) hit(x, y + PLATE - 19, x + TW, py, pre + "key");
        if (opts) {
            float g = hov(c.id + "g", (pre + "gear").equals(hoverAct), dt);
            gear(x + TW - 15, py + 4.1f, mix(ink & 0xFFFFFF | 0x80000000, ink, g));
            if (py + STRIP <= visBot) hit(x + TW - 20, py, x + TW, py + STRIP, pre + "gear");
        }
        boolean starred = stars().contains(c.id);
        if (starred || a[0] > 0.02f) {
            boolean so = (pre + "star").equals(hoverAct);
            Ui.text(starred ? "\u2605" : "\u2606", x + TW - 11.5f, y + 3, starred ? ACC : mix(0x00FFFFFF, so ? 0xFFFFFFFF : 0x80FFFFFF, a[0]), 0.8f);
            if (y >= visTop - 2) hit(x + TW - 15, y, x + TW, y + 13, pre + "star");
        }
    }
    private static final Set<String> OWN = Set.of("p:ab", "x:tabping");   // their value counts while the switch is off
    private static final Map<String, List<String>> wraps = new HashMap<>();
    /** Wrapped into as few lines as it takes, and those about equally long. */
    private static List<String> wrap(String t, float w, float sc, int max) throws Exception {
        String key = t + '|' + w + '|' + sc + '|' + max; List<String> l = wraps.get(key);
        if (l != null) return l;
        l = wrap0(t, w, sc, max);
        for (float n = w - 3; n > w * 0.4f; n -= 3) { List<String> k = wrap0(t, n, sc, max); if (k.size() != l.size() || k.get(k.size() - 1).endsWith("\u2026") || Ui.width(k.get(0), sc) > w) break; l = k; }
        if (wraps.size() > 300) wraps.clear();
        wraps.put(key, l); return l;
    }
    private static List<String> wrap0(String t, float w, float sc, int max) throws Exception {
        List<String> l = new ArrayList<>(); String cur = "";
        for (String s : t.split(" ")) {
            String n = cur.isEmpty() ? s : cur + " " + s;
            if (Ui.width(n, sc) <= w || cur.isEmpty()) { cur = n; continue; }
            if (l.size() == max - 1) { l.add(fit(n + "\u2026\u2026", w, sc)); return l; }
            l.add(cur); cur = s;
        }
        l.add(cur); return l;
    }
    /** The phone, seen from the front with its screen on. */
    private static void phonePic(float cx, float cy) throws Exception {
        Ui.rrect(cx - 7, cy - 13, cx + 7, cy + 13, 3, 0xFF3A3D45); Ui.rrect(cx - 6, cy - 12, cx + 6, cy + 12, 2.2f, 0xFFDDE3EC);
        Ui.rrect(cx - 2, cy - 11, cx + 2, cy - 9.8f, 0.6f, 0xFF15171B);
        int[] apps = { 0xFF6FA8F0, 0xFF7CCB8F, 0xFFF0B96F, 0xFFB79BEA, 0xFF7FC8D8, 0xFF9AA0AA };
        for (int i = 0; i < 6; i++) { float ax = cx - 4.6f + (i % 3) * 3.3f, ay = cy - 6.5f + (i / 3) * 3.6f; Ui.rrect(ax, ay, ax + 2.6f, ay + 2.6f, 0.7f, apps[i]); }
        Ui.rrect(cx - 4.6f, cy + 7.6f, cx + 4.6f, cy + 10.6f, 1.2f, 0x66FFFFFF);
    }
    private static String keyLabel(Card c) { return HudEditor.binding && c.bindTo != null && c.bindTo.equals(HudEditor.bindTo) ? "press a key" : c.key.get(); }

    // ------------------------------------------------------------------ card icons: a vanilla item per module
    static final Map<String, String> ITEMS = Map.ofEntries(
            Map.entry("keystrokes", "stone_button"),
            Map.entry("cps", "oak_button"),
            Map.entry("fps", "redstone"),
            Map.entry("ping", "ender_eye"),
            Map.entry("coords", "map"),
            Map.entry("armor", "diamond_chestplate"),
            Map.entry("totems", "totem_of_undying"),
            Map.entry("day", "sunflower"),
            Map.entry("speed", "sugar"),
            Map.entry("clock", "clock"),
            Map.entry("effects", "potion"),
            Map.entry("ring", "iron_sword"),
            Map.entry("opparmor", "diamond_chestplate"),
            Map.entry("jr", "rabbit_foot"),
            Map.entry("hittype", "diamond_sword"),
            Map.entry("waypoints", "beacon"),
            Map.entry("server", "command_block"),
            Map.entry("biome", "grass_block"),
            Map.entry("memory", "redstone_block"),
            Map.entry("session", "candle"),
            Map.entry("rotation", "magenta_glazed_terracotta"),
            Map.entry("compass", "compass"),
            Map.entry("entities", "zombie_head"),
            Map.entry("players", "player_head"),
            Map.entry("target", "target"),
            Map.entry("combo", "blaze_powder"),
            Map.entry("reach", "stick"),
            Map.entry("pots", "splash_potion"),
            Map.entry("gapples", "golden_apple"),
            Map.entry("pearls", "ender_pearl"),
            Map.entry("arrows", "arrow"),
            Map.entry("crystals", "end_crystal"),
            Map.entry("webs", "cobweb"),
            Map.entry("xp", "experience_bottle"),
            Map.entry("kd", "skeleton_skull"),
            Map.entry("streak", "fire_charge"),
            Map.entry("srhud", "nether_star"),
            Map.entry("kit", "chest"),
            Map.entry("lowhp", "red_dye"),
            Map.entry("lowarmor", "iron_chestplate"),
            Map.entry("zoom", "spyglass"),
            Map.entry("sprint", "leather_boots"),
            Map.entry("fullbright", "torch"),
            Map.entry("motionblur", "feather"),
            Map.entry("hunger", "cooked_beef"),
            Map.entry("cost", "comparator"),
            Map.entry("net", "repeater"),
            Map.entry("wind", "wind_charge"),
            Map.entry("anchors", "respawn_anchor"),
            Map.entry("glow", "glowstone"),
            Map.entry("obby", "obsidian"),
            Map.entry("timers", "redstone_torch"),
            Map.entry("frametime", "daylight_detector"),
            Map.entry("music", "jukebox"),
            Map.entry("lyrics", "writable_book"),
            Map.entry("fightcard", "paper"),
            Map.entry("deathrecap", "bone"),
            Map.entry("loadout", "bundle"),
            Map.entry("cart", "minecart"),
            Map.entry("topbar", "oak_sign"),
            Map.entry("vitals", "glistering_melon_slice"),
            Map.entry("perfgraph", "observer"),
            Map.entry("potions", "brewing_stand"),
            Map.entry("resources", "iron_ingot"),
            Map.entry("invgrid", "barrel"),
            Map.entry("position", "recovery_compass"),
            Map.entry("stopwatch", "clock"),
            Map.entry("packs", "painting"),
            Map.entry("tracker", "ender_chest"),
            Map.entry("pvpinfo", "shield"),
            Map.entry("waila", "knowledge_book"),
            Map.entry("cooldowns", "mace"),
            Map.entry("mend", "experience_bottle"),
            Map.entry("minimap", "filled_map"),
            Map.entry("x:phone", "shield"),
            Map.entry("bedwars", "red_bed"),
            Map.entry("x:pet", "carrot"),
            Map.entry("x:emotes", "goat_horn"),
            Map.entry("x:party", "cake"),
            Map.entry("x:menu", "item_frame"),
            Map.entry("x:splash", "clock"),
            Map.entry("x:edges", "amethyst_shard"),
            Map.entry("x:hands", "blaze_powder"),
            Map.entry("x:packtweaks", "netherite_sword"),
            Map.entry("x:skies", "phantom_membrane"),
            Map.entry("x:pvppacks", "painting"),
            Map.entry("x:packmaker", "brush"),
            Map.entry("x:knife", "iron_axe"),
            Map.entry("x:troll", "pufferfish"),
            Map.entry("x:autohud", "crafter"),
            Map.entry("x:autogg", "emerald"),
            Map.entry("x:autotext", "writable_book"),
            Map.entry("x:chunks", "scaffolding"),
            Map.entry("x:glint", "enchanted_book"),
            Map.entry("x:hitbox", "armor_stand"),
            Map.entry("x:outline", "white_stained_glass"),
            Map.entry("x:outlinew", "white_stained_glass"),
            Map.entry("x:tagbg", "name_tag"),
            Map.entry("x:tagscale", "name_tag"),
            Map.entry("x:owntag", "name_tag"),
            Map.entry("x:hidetags", "name_tag"),
            Map.entry("x:nick", "name_tag"),
            Map.entry("x:itemphysics", "slime_ball"),
            Map.entry("x:particles", "firework_star"),
            Map.entry("x:shinypots", "lingering_potion"),
            Map.entry("x:shots", "glow_item_frame"),
            Map.entry("x:snaplook", "ender_eye"),
            Map.entry("x:tabping", "bell"),
            Map.entry("x:tnt", "tnt"),
            Map.entry("x:tooltips", "book"),
            Map.entry("x:uhc", "enchanted_golden_apple"),
            Map.entry("x:weather", "snowball"),
            Map.entry("x:chattime", "paper"),
            Map.entry("x:chatstack", "paper"),
            Map.entry("x:chatcopy", "paper"),
            Map.entry("x:fov", "spyglass"),
            Map.entry("x:menublur", "tinted_glass"),
            Map.entry("x:bossbar", "dragon_head"),
            Map.entry("x:scoreboard", "oak_sign"),
            Map.entry("x:titles", "name_tag"),
            Map.entry("p:menucap", "chest"),
            Map.entry("p:bgcap", "ender_chest"),
            Map.entry("p:guard", "shield"),
            Map.entry("p:precise", "repeater"),
            Map.entry("p:fastsplash", "sugar"),
            Map.entry("x:stream", "ender_eye"),
            Map.entry("p:lite", "feather"),
            Map.entry("p:entitydist", "spyglass"),
            Map.entry("p:particles", "firework_star"),
            Map.entry("p:shadows", "black_dye"),
            Map.entry("p:clouds", "white_wool"),
            Map.entry("p:warp", "ender_pearl"), Map.entry("p:profile", "comparator"), Map.entry("p:lobby", "oak_door"), Map.entry("p:lobbyhide", "leather_boots"), Map.entry("p:warm", "campfire"),
            Map.entry("p:monitor", "observer"), Map.entry("p:borderless", "glass_pane"), Map.entry("p:ahead", "hopper"), Map.entry("p:core", "redstone_torch"), Map.entry("p:memwatch", "bookshelf"), Map.entry("p:ab", "lever"),
            Map.entry("mod:particleDist", "gunpowder"), Map.entry("x:clips", "music_disc_13"), Map.entry("x:deathscene", "skeleton_skull"), Map.entry("x:hudlook", "item_frame"), Map.entry("x:pause", "light_gray_bed"),
            Map.entry("x:pop", "totem_of_undying"), Map.entry("x:ready", "bell"), Map.entry("x:rematch", "recovery_compass"), Map.entry("q:lobby", "oak_door"));
    /** Quickplay: the game's own thing. */
    private static String game(String id) {
        return id.contains("bedwars") ? "red_bed" : id.startsWith("q:solo") || id.startsWith("q:teams") ? "ender_eye" : id.contains("sumo") ? "slime_ball" : id.contains("uhc") ? "golden_apple" : id.contains("bridge") ? "white_terracotta" : id.contains("duel") ? "iron_sword"
                : id.contains("murder") ? "bow" : id.contains("tnt") ? "tnt" : id.contains("build") ? "bricks" : "firework_rocket";
    }
    private static final Map<String, Object> stacks = new HashMap<>();
    private static Object itemReg;
    private static java.lang.reflect.Method regGet, isEmpty, newId;
    private static java.lang.reflect.Constructor<?> newStack;
    private static boolean itemsFailed;
    /** The card's item, or null (no mapping / unknown item / lookup failed): the category glyph is drawn instead. */
    private static Object stackFor(Card c) {
        if (itemsFailed) return null;
        String item = ITEMS.get(c.id);
        if (item == null) item = c.id.startsWith("q:") ? game(c.id) : c.id.startsWith("mod:") ? "redstone" : null;
        return stackOf(item);
    }
    /** A cached item stack by vanilla id ("bell"), or null. */
    static Object stackOf(String item) {
        if (itemsFailed || item == null) return null;
        if (stacks.containsKey(item)) return stacks.get(item);
        Object st = null;
        try {
            if (newStack == null) {
                ClassLoader cl = Hud.client().getClass().getClassLoader();
                itemReg = Class.forName("net.minecraft.class_7923", false, cl).getField("field_41178").get(null);
                Class<?> id = Class.forName("net.minecraft.class_2960", false, cl);
                regGet = Class.forName("net.minecraft.class_2378", false, cl).getMethod("method_63535", id);
                newId = id.getMethod("method_60655", String.class, String.class);
                Class<?> stackC = Class.forName("net.minecraft.class_1799", false, cl);
                newStack = stackC.getConstructor(Class.forName("net.minecraft.class_1935", false, cl));
                isEmpty = stackC.getMethod("method_7960");
            }
            st = newStack.newInstance(regGet.invoke(itemReg, newId.invoke(null, "minecraft", item)));
            if ((Boolean) isEmpty.invoke(st)) st = null;
        } catch (Throwable t) { itemsFailed = true; System.out.println("[Orbit] module icons off: " + t); }
        stacks.put(item, st);
        return st;
    }
    /** Settings glyph: two slider rails with knobs. */
    private static void gear(float x, float y, int col) throws Exception {
        Ui.rrect(x, y + 2, x + 9, y + 2.8f, 0.4f, col);
        Ui.rrect(x, y + 6, x + 9, y + 6.8f, 0.4f, col);
        Ui.rrect(x + 1.5f, y + 0.9f, x + 4.5f, y + 3.9f, 1.5f, col);
        Ui.rrect(x + 5, y + 4.9f, x + 8, y + 7.9f, 1.5f, col);
    }
    /** A small line icon per category, s units square. */
    private static void icon(int cat, float x, float y, float s, int col) throws Exception {
        float t = Math.max(0.8f, s / 9);
        switch (cat) {
            case 0 -> { float q = s * 0.42f; for (int i = 0; i < 4; i++) { float ox = x + (i % 2) * (s - q), oy = y + (i / 2) * (s - q); Ui.rrect(ox, oy, ox + q, oy + q, 1, col); } }
            case C_PVP -> { Ui.line(x + 1, y + s - 1, x + s - 0.5f, y + 0.5f, t * 1.2f, col); Ui.line(x + 1.5f, y + s * 0.5f, x + s * 0.5f, y + s - 1.5f, t, col); }
            case C_HUD -> { Ui.rrect(x, y + 1, x + s, y + s - 1, 1.5f, col); Ui.rrect(x + t, y + 1 + t, x + s - t, y + s - 1 - t, 1, 0xFF15171B); Ui.rrect(x + 2, y + 3, x + s * 0.55f, y + 4, 0.5f, col); }
            case C_VISUAL -> { Ui.rrect(x, y + s * 0.2f, x + s, y + s * 0.8f, s * 0.3f, col); Ui.rrect(x + t, y + s * 0.2f + t, x + s - t, y + s * 0.8f - t, s * 0.25f, 0xFF15171B); Ui.rrect(x + s * 0.35f, y + s * 0.35f, x + s * 0.65f, y + s * 0.65f, s * 0.15f, col); }
            case C_PERF -> { Ui.line(x + s * 0.62f, y, x + s * 0.2f, y + s * 0.55f, t * 1.1f, col); Ui.line(x + s * 0.2f, y + s * 0.55f, x + s * 0.8f, y + s * 0.45f, t * 1.1f, col); Ui.line(x + s * 0.8f, y + s * 0.45f, x + s * 0.38f, y + s, t * 1.1f, col); }
            case C_HYP -> { Ui.rrect(x + 0.5f, y, x + 0.5f + t * 1.2f, y + s, 0.4f, col); Ui.rrect(x + s - 0.5f - t * 1.2f, y, x + s - 0.5f, y + s, 0.4f, col); Ui.rrect(x + 0.5f, y + s / 2 - t / 2, x + s - 0.5f, y + s / 2 + t / 2, 0.4f, col); }
            default -> { Ui.line(x + 0.5f, y + s * 0.55f, x + s * 0.4f, y + s - 1, t * 1.2f, col); Ui.line(x + s * 0.4f, y + s - 1, x + s, y + 1, t * 1.2f, col); }
        }
    }

    /** The foot of the window: edit the HUD, which preset, and what the tile under the mouse does. */
    private static void foot(float dt) throws Exception {
        float x = Win.button("Edit HUD", null, X1 + PAD, "act:0", hoverAct, dt, Modules::hit);
        x = Win.button("Preset", Hud.profile() + (Hud.b("profile", "auto", false) ? " (auto)" : ""), x, "act:5", hoverAct, dt, Modules::hit) + 5;
        if (cfg != null) { Win.button("Reset", null, X2 - PAD - Ui.width("Reset", 0.61f) - 15, "cfg:reset", hoverAct, dt, Modules::hit); return; }
        String help = HudEditor.binding ? "Press the new key. Esc cancels." : HudEditor.hostMsg;
        if (help == null && hoverAct != null && hoverAct.startsWith("card:")) { String id = hoverAct.substring(5, hoverAct.lastIndexOf(':')); for (Card c : cards) if (c.id.equals(id)) help = c.desc; }
        if (help == null) { int on = 0; for (Card c : cards) if (c.on != null && c.on.getAsBoolean()) on++; help = on + " on"; }
        Win.note(help, x, HudEditor.binding ? 0xFFFFFFFF : DIM);
    }

    // ------------------------------------------------------------------ a HUD module's settings sheet (the card's sliders button)
    static String cfg;
    private static long cfgAt;
    /** { label, key, kind (b = switch, n = number), default, min, max, step } ; module extras first, then the common rows */
    private static final Set<String> TEXTS = Set.of("fps", "cps", "ping", "coords", "day", "speed", "clock", "server", "biome", "memory", "session", "rotation", "entities", "players", "combo", "reach", "kd", "streak", "srhud", "kit", "hunger", "net", "frametime", "stopwatch");
    private static Object[][] cfgRows(String id) {
        List<Object[]> r = new ArrayList<>();
        if (id.equals("music")) r.add(new Object[] { "Lyrics", "lyrics", "b", true, 0f, 0f, 0f });
        if (id.equals("lyrics")) {   // c = tap to cycle: { label, key, "c", default, String[] values, String[] names, 0 }
            r.add(new Object[] { "Style", "style", "c", "world", new String[] { "world", "classic" }, new String[] { "In the world", "Classic" }, 0f });
            r.add(new Object[] { "Colours", "colours", "c", "soft", new String[] { "soft", "white", "sand" }, new String[] { "Teal & lilac", "White", "Sand & sage" }, 0f });
            r.add(new Object[] { "Height", "height", "n", 1.4f, 0f, 3f, 0.2f });
            r.add(new Object[] { "Next line", "next", "c", "below", new String[] { "below", "above", "off" }, new String[] { "Below", "Above", "Hidden" }, 0f });
            r.add(new Object[] { "Line up", "align", "c", "center", new String[] { "left", "center", "right" }, new String[] { "Left", "Centre", "Right" }, 0f });
            r.add(new Object[] { "Sung line size", "big", "n", 1.3f, 1f, 2.5f, 0.1f });
            r.add(new Object[] { "Wrap width", "width", "n", 240f, 120f, 400f, 20f });
        }
        if (id.equals("mend")) {
            r.add(new Object[] { "Where", "where", "c", "armor", new String[] { "armor", "own" }, new String[] { "Beside armor", "Own box" }, 0f });
            r.add(new Object[] { "Show", "when", "c", "hold", new String[] { "hold", "always" }, new String[] { "Holding XP", "Always" }, 0f });
            r.add(new Object[] { "Plan for", "goal", "c", "bottles", new String[] { "bottles", "full" }, new String[] { "My bottles", "All even" }, 0f });
            r.add(new Object[] { "Hide when even", "hideEven", "b", false, 0f, 0f, 0f });
        }
        if (id.equals("deathrecap")) r.add(new Object[] { "Show for (seconds)", "secs", "n", 10f, 3f, 30f, 1f });
        if (id.equals("minimap")) {
            r.add(new Object[] { "Map size", "px", "n", 100f, 60f, 240f, 10f });
            r.add(new Object[] { "Zoom", "zoom", "c", "1", new String[] { "1", "2", "4" }, new String[] { "1x", "2x", "4x" }, 0f });
            r.add(new Object[] { "Shape", "shape", "c", "square", new String[] { "square", "round" }, new String[] { "Square", "Round" }, 0f });
            r.add(new Object[] { "Turns with you", "rotate", "b", true, 0f, 0f, 0f });
            r.add(new Object[] { "Coordinates", "coords", "b", true, 0f, 0f, 0f });
            r.add(new Object[] { "Waypoints", "waypoints", "b", true, 0f, 0f, 0f });
            r.add(new Object[] { "Players", "players", "b", true, 0f, 0f, 0f });
            r.add(new Object[] { "Structures", "structures", "b", true, 0f, 0f, 0f });
            r.add(new Object[] { "Cave view", "cave", "c", "auto", new String[] { "auto", "on", "off" }, new String[] { "Auto", "On", "Off" }, 0f });
            r.add(new Object[] { "Opacity", "opacity", "c", "1", new String[] { "1", "0.85", "0.7", "0.5" }, new String[] { "100%", "85%", "70%", "50%" }, 0f });
        }
        switch (id) {
            case "keystrokes" -> {
                r.add(new Object[] { "Mouse buttons", "mouse", "b", true, 0f, 0f, 0f }); r.add(new Object[] { "Clicks a second", "cps", "b", true, 0f, 0f, 0f }); r.add(new Object[] { "Space bar", "space", "b", true, 0f, 0f, 0f });
                r.add(new Object[] { "Pressed colour", "pressedBg", "c", "ccffffff", new String[] { "ccffffff", "ccf2e3bd", "cc9fdcc0", "cca9c8f5", "ccd0bdf0" }, new String[] { "White", "Sand", "Mint", "Sky", "Lilac" }, 0f });
            }
            case "cps" -> r.add(new Object[] { "Right clicks too", "right", "b", true, 0f, 0f, 0f });
            case "coords" -> r.add(new Object[] { "Direction", "facing", "b", true, 0f, 0f, 0f });
            case "clock" -> r.add(new Object[] { "24 hours", "h24", "b", true, 0f, 0f, 0f });
            case "armor" -> { r.add(new Object[] { "Held item", "hand", "b", true, 0f, 0f, 0f }); r.add(new Object[] { "Numbers", "durability", "c", "right", new String[] { "right", "left" }, new String[] { "Right", "Left" }, 0f }); }
            case "totems" -> r.add(new Object[] { "Show at zero", "showZero", "b", true, 0f, 0f, 0f });
            case "ring" -> { r.add(new Object[] { "Radius", "radius", "n", 8f, 4f, 20f, 1f }); r.add(new Object[] { "Thickness", "thickness", "n", 1f, 0.5f, 4f, 0.5f }); }
            case "fightcard" -> r.add(new Object[] { "Show for (seconds)", "secs", "n", 8f, 3f, 20f, 1f });
            default -> { if (Hud.COUNT.containsKey(id)) r.add(new Object[] { "Show at zero", "showZero", "b", false, 0f, 0f, 0f }); }
        }
        if (!r.isEmpty()) { r.add(0, new Object[] { id.equals("keystrokes") ? "Keys" : "Options", "", "g" }); r.add(new Object[] { "Look", "", "g" }); }
        r.add(new Object[] { "Size", "scale", "n", 1f, 0.5f, 4f, 0.1f });
        if (!NO_COLOR.contains(id)) r.add(new Object[] { "Text colour", "color", "c", id.equals("jr") ? "" : "ffffff", new String[] { "ffffff", "f2e3bd", "9fdcc0", "a9c8f5", "d0bdf0", "f0c3a8", "9aa0aa" }, new String[] { "White", "Sand", "Mint", "Sky", "Lilac", "Peach", "Grey" }, 0f });
        if (!NO_BG.contains(id)) r.add(bare(id) ? new Object[] { "Background", "bg", "c", "", new String[] { "", "4d0c0d10", "6f000000", "e60c0d10" }, new String[] { "None", "Lighter", "Normal", "Darker" }, 0f }
                : new Object[] { "Background", "bg", "c", "", new String[] { "", "e60c0d10", "4d0c0d10", "00000000" }, new String[] { "Normal", "Darker", "Lighter", "None" }, 0f });
        r.add(new Object[] { "Text shadow", "shadow", "b", true, 0f, 0f, 0f });
        if (TEXTS.contains(id)) r.add(new Object[] { "Brackets", "brackets", "b", false, 0f, 0f, 0f });
        return r.toArray(new Object[0][]);
    }
    private static final Set<String> GLASS = Set.of("topbar", "vitals", "perfgraph", "potions", "resources", "position");
    private static final Set<String> NO_COLOR = plus(GLASS, "ring", "minimap", "lyrics", "target", "compass", "hittype", "lowhp", "zoom", "waila", "cooldowns", "tracker", "bedwars", "mend", "invgrid"),
            NO_BG = plus(GLASS, "ring", "minimap", "lyrics", "jr", "hittype", "lowhp", "tracker", "invgrid");   // they never look at these
    private static Set<String> plus(Set<String> a, String... b) { Set<String> r = new java.util.HashSet<>(a); r.addAll(List.of(b)); return r; }
    private static boolean bare(String id) { return Hud.COUNT.containsKey(id) || id.equals("armor") || id.equals("totems"); }   // no box unless asked for
    /** Which of a "c" row's values is set; -1 = one of the player's own (the launcher has a colour picker). */
    private static int chosen(String id, Object[] r) {
        String v = Hud.s(id, (String) r[1], (String) r[3]).toLowerCase(); int k = java.util.Arrays.asList((String[]) r[4]).indexOf(v);
        return k < 0 && r[1].equals("bg") && (bare(id) ? v.equals("00000000") : v.equals("6f000000") || v.equals("66000000")) ? 0 : k;
    }
    private static String cfgName(String id) { for (int i = 0; i < Hud.IDS.length; i++) if (Hud.IDS[i].equals(id)) return Hud.NAMES[i]; return id; }
    private static float cfgScroll, cfgScrollTo, cfgMax;
    static void page(String id) { if (id.equals("waypoints")) { Waypoints.openSettings(); return; } cfg = id; cfgAt = System.currentTimeMillis(); cfgScroll = cfgScrollTo = 0; }
    /** A module's own page, in place of the tiles: the widget big on the left as it will look, its settings on the right. */
    private static void settings(float dt) throws Exception {
        String id = cfg; float in = ease((System.currentTimeMillis() - cfgAt) / 150f), prev = Ui.alpha;
        float x1 = X1 + PAD, x2 = X2 - PAD, top = Y1 + HEAD, bot = Y2 - FOOT, mid = x1 + (x2 - x1) * (cols < 3 ? 0.36f : 0.46f);
        Ui.alpha = prev * in;
        try {
            float h = hov("back", "cfg:close".equals(hoverAct), dt);
            chevron(x1 + 3, top + 14, -1, mix(DIM, 0xFFFFFFFF, h)); Ui.text("Modules", x1 + 9, Win.mid(top + 14, 0.6f), mix(DIM, 0xFFFFFFFF, h), 0.6f);
            hit(x1 - 4, top + 5, x1 + 12 + Ui.width("Modules", 0.6f), top + 23, "cfg:close");
            Ui.text(cfgName(id), x1 + 17 + Ui.width("Modules", 0.6f), Win.mid(top + 14, 0.7f), 0xFFFFFFFF, 0.7f);
            // the main switch, level with the name
            float son = hov("cfgon" + id, Hud.b(id, "on", Hud.defOn(id)), dt), sh0 = hov("cfgonh", "cfg:on".equals(hoverAct), dt), swW = Ui.width("On screen", 0.6f);
            toggle(x2 - 18, top + 14, son); Ui.text("On screen", x2 - 24 - swW, Win.mid(top + 14, 0.6f), mix(Win.SOFT, 0xFFFFFFFF, sh0), 0.6f); hit(x2 - 28 - swW, top + 3, x2, top + 21, "cfg:on");
            float py = top + 29, pb = bot - 9, ph = Math.min(132, pb - py - 44);
            Ui.rrect(x1, py, mid, py + ph, 5, Win.PLATE);
            float zoom = Math.max(0.5f, Math.min(2f, Hud.f(id, "scale", 1f)));
            Hud.tileZoom = zoom * 2.1f; Hud.showPressed = true;
            boolean live; try { live = Hud.tile(id, (x1 + mid) / 2, py + ph / 2, mid - x1 - 16, ph - 16); } finally { Hud.tileZoom = 0; Hud.showPressed = false; }
            if (!live) { Object st = stackOf(ITEMS.get(id)); if (st == null || !Hud.item(st, (x1 + mid) / 2, py + ph / 2, Ui.crisp(42))) icon(C_HUD, (x1 + mid) / 2 - 9, py + ph / 2 - 9, 18, 0xCCFFFFFF); }
            float mh = hov("move", "cfg:move".equals(hoverAct), dt), my1 = py + ph + 6;
            Ui.rrect(x1, my1, mid, my1 + 15, 3, mix(0xFF23252B, 0xFF30333B, mh)); centre("Move on screen", (x1 + mid) / 2, Win.mid(my1 + 7.5f, 0.62f), mix(ACC, 0xFFFFFFFF, mh), 0.62f); hit(x1, my1, mid, my1 + 15, "cfg:move");
            List<String> ds = wrap(Hud.desc(id), mid - x1 - 2, 0.6f, Math.max(1, (int) ((pb - my1 - 21) / 8)));
            for (int i = 0; i < ds.size(); i++) Ui.text(ds.get(i), x1 + 1, my1 + 22 + i * 8, Win.QUIET, 0.6f);
            // rows
            Object[][] rows = cfgRows(id); float rx = mid + 12, all = 0; for (int i = 0; i < rows.length; i++) all += rowH(rows, i);
            cfgMax = Math.max(0, all - (pb - py)); cfgScrollTo = Math.max(0, Math.min(cfgMax, cfgScrollTo)); cfgScroll = approach(cfgScroll, cfgScrollTo, dt, 0.055f);
            Ui.clip(rx - 4, py, X2 - 1, pb); hitTop = py; hitBot = pb;
            try {
                float ry = py - cfgScroll;
                for (int i = 0; i < rows.length; ry += rowH(rows, i++)) {
                    Object[] r = rows[i]; float rh = rowH(rows, i), cy = ry + rh / 2;
                    if (ry + rh < py || ry > pb) continue;
                    if (r[2].equals("g")) { Ui.text((String) r[0], rx, Win.mid(ry + rh - 8, 0.58f), Win.QUIET, 0.58f); continue; }
                    if (i > 0 && !rows[i - 1][2].equals("g")) Ui.rrect(rx, ry, x2, ry + 0.5f, 0, LINE);
                    boolean in2 = ry >= py - 2 && ry + rh <= pb + 2; float ho = hov("cfgr" + i, hoverAct != null && (hoverAct.equals("cfg:row:" + i) || hoverAct.startsWith("cfg:pick:" + i + ":")), dt);
                    Ui.text(cols < 3 ? fit((String) r[0], x2 - rx - 62, 0.6f) : (String) r[0], rx, Win.mid(cy, 0.64f), mix(0xFFC6C9CF, 0xFFFFFFFF, ho), 0.64f);
                    if (r[2].equals("b")) {
                        toggle(x2 - 18, cy, hov("cfgs" + id + i, Hud.b(id, (String) r[1], (Boolean) r[3]), dt));
                        if (in2) hit(rx, ry, x2, ry + rh, "cfg:row:" + i);
                    } else if (r[1].equals("color") || r[1].equals("pressedBg")) {   // the colours themselves
                        String[] vals = (String[]) r[4]; int at = chosen(id, r);
                        for (int k = 0; k < vals.length; k++) {
                            float sx = x2 - 9 - (vals.length - 1 - k) * (cols < 3 ? 10.5f : 12), ho2 = hov("cfgp" + i + "." + k, ("cfg:pick:" + i + ":" + k).equals(hoverAct), dt);
                            if (k == at) { Ui.rrect(sx - 2, cy - 6.5f, sx + 11, cy + 6.5f, 3.6f, 0xFFFFFFFF); Ui.rrect(sx - 1, cy - 5.5f, sx + 10, cy + 5.5f, 2.8f, 0xFF101114); }
                            else if (ho2 > 0.02f) Ui.rrect(sx - 1, cy - 5.5f, sx + 10, cy + 5.5f, 2.8f, (Math.round(0x40 * ho2) << 24) | 0xFFFFFF);
                            Ui.rrect(sx, cy - 4.5f, sx + 9, cy + 4.5f, 2, 0xFF000000 | (int) (Long.parseLong(vals[k], 16) & 0xFFFFFF));
                            if (in2) hit(sx - 1.5f, ry, sx + 10.5f, ry + rh, "cfg:pick:" + i + ":" + k);
                        }
                    } else {
                        String t; boolean cyc = r[2].equals("c");
                        if (cyc) { int k = chosen(id, r); t = k < 0 ? "Custom" : ((String[]) r[5])[k]; }
                        else { float v = Hud.f(id, (String) r[1], (Float) r[3]), step = (Float) r[6]; t = r[1].equals("scale") ? Math.round(v * 100) + "%" : step < 1 ? String.format(java.util.Locale.ROOT, "%.1f", v) : String.valueOf(Math.round(v)); }
                        float bw = cols < 3 ? 58 : 82, bx = x2 - bw, l = hov("cfgl" + i, ("cfg:dec:" + i).equals(hoverAct), dt), rr = hov("cfgg" + i, ("cfg:inc:" + i).equals(hoverAct), dt);
                        Win.stepper(x2, cy, bw, t, l, rr);
                        if (in2) { hit(bx, ry, bx + bw / 2, ry + rh, "cfg:dec:" + i); hit(bx + bw / 2, ry, x2, ry + rh, "cfg:inc:" + i); }
                    }
                }
            } finally { Ui.unclip(); hitTop = -9999; hitBot = 9999; }
        } finally { Ui.alpha = prev; }
    }
    private static float rowH(Object[][] rows, int i) { return rows[i][2].equals("g") ? i == 0 ? 14 : 22 : 21; }
    private static void toggle(float x, float cy, float on) throws Exception { Win.toggle(x, cy - 5, on); }
    private static void cfgClick(String act) {
        String id = cfg;
        if (act.equals("cfg:close")) { cfg = null; Hud.save(); return; }
        if (act.equals("cfg:move")) { cfg = null; Hud.put(id, "on", true); Hud.save(); HudEditor.selected = id; HudEditor.panelHidden = true; return; }
        if (act.equals("cfg:on")) { Hud.put(id, "on", !Hud.b(id, "on", Hud.defOn(id))); Hud.save(); return; }
        if (act.equals("cfg:reset")) { for (Object[] r : cfgRows(id)) if (!r[2].equals("g")) Hud.unset(id, (String) r[1]); Hud.save(); return; }
        String[] p = act.split(":");
        if (p.length < 3) return;
        Object[] r = cfgRows(id)[Integer.parseInt(p[2])];
        if (r[2].equals("c")) {
            List<String> vals = java.util.Arrays.asList((String[]) r[4]);
            String v = vals.get(p[1].equals("pick") ? Integer.parseInt(p[3]) : Math.floorMod(Math.max(0, chosen(id, r)) + (p[1].equals("dec") ? -1 : 1), vals.size()));
            if (v.isEmpty()) Hud.unset(id, (String) r[1]); else Hud.put(id, (String) r[1], v);
        } else if (p[1].equals("row")) Hud.put(id, (String) r[1], !Hud.b(id, (String) r[1], (Boolean) r[3]));
        else {
            float v = Hud.f(id, (String) r[1], (Float) r[3]) + (p[1].equals("inc") ? 1 : -1) * (Float) r[6];
            v = Math.round(Math.max((Float) r[4], Math.min((Float) r[5], v)) * 10) / 10f;
            Hud.put(id, (String) r[1], v);
        }
        Hud.save();
    }

    // ------------------------------------------------------------------ input
    static boolean contains(double x, double y) { layout(); return x >= X1 && x < X2 && y >= Y1 && y < Y2; }

    static boolean click(double x, double y, int button) throws Exception {
        if (!contains(x, y)) return false;
        HudEditor.hostMsg = null;
        String act = hitAt(x, y);
        if (act == null) return true;
        if (cfg != null && act.startsWith("cfg:")) { cfgClick(act); return true; }
        if (act.startsWith("go:")) { Win.go(Integer.parseInt(act.substring(3))); return true; }
        if (act.startsWith("cat:")) { int k = Integer.parseInt(act.substring(4)); if (k != cat || !query.isEmpty()) { catDir = place(k) >= place(cat) ? 1 : -1; cat = k; query = ""; scrollTo = scroll = 0; catAt = System.currentTimeMillis(); } return true; }
        if (act.equals("close")) { requestClose(); return true; }
        if (act.equals("search")) return true;
        if (act.equals("clear")) { query = ""; scrollTo = scroll = 0; return true; }
        if (act.startsWith("act:")) { action(Integer.parseInt(act.substring(4)), button); return true; }
        if (act.startsWith("card:")) {
            int cut = act.lastIndexOf(':');
            String id = act.substring(5, cut), what = act.substring(cut + 1);
            Card c = null;
            for (Card k : cards) if (k.id.equals(id)) c = k;
            if (c == null) return true;
            switch (what) {
                case "toggle" -> { if (button == 1 && c.gear != null) c.gear.run(); else if (button == 1 && c.bindTo != null) bind(c); else if (c.toggle != null) c.toggle.run(); }
                case "star" -> star(c);
                case "dec", "inc" -> { if (c.on != null && !c.on.getAsBoolean() && c.toggle != null && !OWN.contains(c.id)) c.toggle.run(); else c.step.accept(what.equals("inc") ? 1 : -1); }
                case "key" -> bind(c);
                case "gear" -> c.gear.run();
                default -> { if (c.bindTo != null) bind(c); else if (c.gear != null) c.gear.run(); }
            }
        }
        return true;
    }
    /** Test only (Booth's "monkey"): clicks something at random; never what reaches outside the game or other mods' settings. */
    static String monkey(java.util.Random r) throws Exception {
        if (hits.isEmpty()) return null;
        Object[] h = hits.get(r.nextInt(hits.size())); String a = (String) h[4];
        if (a.startsWith("go:") || a.equals("act:4") || a.equals("close") || a.contains("mod:") || a.contains("q:") || a.contains("p:fsr") || a.contains("p:ab") || a.contains("p:borderless") || a.matches("card:x:(phone|clips|packtweaks|skies|pvppacks|packmaker|shots|glint).*") || a.startsWith("card:waypoints")) return null;
        click((Float) h[0] + r.nextDouble() * ((Float) h[2] - (Float) h[0] - 0.01), (Float) h[1] + r.nextDouble() * ((Float) h[3] - (Float) h[1] - 0.01), r.nextInt(6) == 0 ? 1 : 0);
        if (HudEditor.binding) HudEditor.binding = false;
        if (r.nextInt(5) == 0) scroll((X1 + X2) / 2, (Y1 + Y2) / 2, r.nextInt(7) - 3);
        if (r.nextInt(25) == 0) key(65 + r.nextInt(26)); if (r.nextInt(9) == 0) key(259);
        HudEditor.panelHidden = false; closingAt = 0;
        return a;
    }
    private static void bind(Card c) { HudEditor.binding = true; HudEditor.bindTo = c.bindTo; }
    private static void action(int i, int button) throws Exception {
        switch (i) {
            case 0 -> HudEditor.panelHidden = true;                                   // Edit HUD: drag modules on screen
            case 1 -> { Hud.save(); Wardrobe.open(); }
            case 2 -> { Hud.save(); RankedView.open(); }
            case 3 -> HudEditor.hostMsg = Host.host();
            case 6 -> { Hud.save(); ClipsScreen.open(); }
            case 4 -> {
                if (!FsrKeys.present()) { boolean q = !FsrKeys.queued(); FsrKeys.queue(q); HudEditor.hostMsg = q ? "FSR installs when you next start Minecraft from Orbit" : "FSR install cancelled"; }
                else if (button == 1) { Hud.save(); HudEditor.close(); FsrKeys.press(FsrKeys.SETTINGS); }
                else { FsrKeys.press(FsrKeys.TOGGLE); HudEditor.hostMsg = "FSR toggled"; }
            }
            case 5 -> {
                if (button == 1) { boolean a = !Hud.b("profile", "auto", false); Hud.put("profile", "auto", a); Hud.save(); HudEditor.hostMsg = a ? "Auto HUD: mace = Mace, crystals/anchors = Crystal, blocks = Build" : "Auto HUD off"; }
                else { Hud.editing = false; Hud.cycleProfile(); Hud.editing = true; HudEditor.hostMsg = "HUD preset " + Hud.profile() + "  ·  right-click for auto"; }
            }
            default -> {}
        }
    }
    static boolean scroll(double x, double y, double v) {
        if (!contains(x, y)) return false;
        if (cfg != null) { cfgScrollTo -= (float) v * 21; return true; }
        scrollTo -= (float) v * (TH + GAP) * 0.6f;
        return true;
    }
    /** Typing searches; Backspace edits; Esc clears the search first. True when used. */
    static boolean key(int key) {
        if (key >= 65 && key <= 90 && query.length() < 24) { query += (char) ('a' + key - 65); cfg = null; scrollTo = scroll = 0; return true; }
        if (key >= 48 && key <= 57 && query.length() < 24) { query += (char) key; cfg = null; scrollTo = scroll = 0; return true; }
        if (key == 32 && !query.isEmpty() && query.length() < 24) { query += ' '; return true; }
        if (key == 259 && !query.isEmpty()) { query = query.substring(0, query.length() - 1); return true; }
        if (key == 256 && cfg != null) { cfg = null; Hud.save(); return true; }
        if (key == 256 && !query.isEmpty()) { query = ""; return true; }
        return false;
    }
}
