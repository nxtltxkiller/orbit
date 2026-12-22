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
 * The Right Shift menu: a module browser. Categories on the left (All, PvP, HUD, Visual, Performance, QoL) with
 * Orbit's own actions under them (Edit HUD, Wardrobe, Ranked, Host world, FSR, HUD preset, Clips), a search box, and a grid
 * of cards: icon, name, one-line description, switch, and a settings control (gear = place it on screen, a value
 * stepper, or a key to rebind). Muted dark glass, soft-white accent, short eases (no bounce): it scales and fades in
 * and out, categories slide, cards lift on hover, switch knobs ease.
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
        Card(String id, String name, String desc, int cat) { this.id = id; this.name = name; this.desc = desc; this.cat = cat; }
    }
    private static List<Card> cards;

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
        if (Perf.mod(o) == null) return null;
        Card c = new Card("mod:" + o.key(), name, desc, C_PERF);
        c.on = () -> Perf.modOn(o);
        c.toggle = () -> Perf.setMod(o, Perf.modOn(o) ? o.off() : o.on());
        return c;
    }

    private static List<Card> build() {
        List<Card> l = new ArrayList<>();
        for (int i = 0; i < Hud.IDS.length; i++) {
            String id = Hud.IDS[i];
            int cat = HYP.contains(id) ? C_HYP : VISUAL.contains(id) ? C_VISUAL : QOL.contains(id) ? C_QOL : Hud.PVP.contains(id) || Hud.COUNT.containsKey(id) ? C_PVP : C_HUD;
            Card c = flag(id, Hud.NAMES[i], Hud.desc(id), cat, id, "on", Hud.defOn(id));
            c.gear = () -> { cfg = id; cfgAt = System.currentTimeMillis(); };   // its settings sheet (Move on screen is in it)
            if ("waypoints".equals(id)) c.gear = Waypoints::openSettings;   // its own screen: groups, keybinds, settings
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
        if (System.getProperty("orbit.vk.on") != null) l.add(flag("p:warp", "Orbit Warp", "Pictures between frames, turned to where your mouse points now: turning stays smooth in heavy fights and hitches", C_PERF, "perf", "warp", true));
        l.add(flag("p:guard", "FPS guard", "Steps settings down when FPS stays under refresh", C_PERF, "perf", "guard", false));
        l.add(flag("p:precise", "Precise frame limiter", "Even frame pacing at your FPS cap", C_PERF, "perf", "precise", false));
        l.add(flag("p:fastsplash", "Fast loading screen", "Skips 1.5 s of fade on launch and reloads", C_PERF, "perf", "fastSplash", true));
        l.add(flag("p:lite", "Lite visuals", "Skips Orbit's costly add-on visuals", C_PERF, "perf", "lite", Hud.LOW_TIER));
        c = new Card("p:profile", "Performance profile", "Balanced · Competitive (lean in fights) · Stable (flat frame times)", C_PERF);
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
        if (Perf.mod(Perf.SODIUM_AHEAD) != null) {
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
            { "SkyWars Solo", "solo_normal" }, { "SkyWars Solo Insane", "solo_insane" }, { "SkyWars Doubles", "teams_normal" },
            { "Duels Classic", "duels_classic_duel" }, { "Duels Sumo", "duels_sumo_duel" }, { "Duels UHC", "duels_uhc_duel" }, { "Duels Bridge", "duels_bridge_duel" }, { "Duels OP", "duels_op_duel" },
            { "Murder Mystery", "murder_classic" }, { "TNT Run", "tnt_tntrun" }, { "Build Battle", "build_battle_solo_normal" } };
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
        closingAt = 0;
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
    private static void hit(float x1, float y1, float x2, float y2, String act) { hits.add(new Object[] { x1, y1, x2, y2, act }); }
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
    private static float X1, Y1, X2, Y2, SB, HEAD = 30, FOOT = 16;
    private static void layout() {
        int W = Hud.width(), H = Hud.height();
        float pw = Math.min(W - 16, 600), ph = Math.min(H - 16, 344);
        X1 = Math.round((W - pw) / 2); Y1 = Math.round((H - ph) / 2); X2 = X1 + pw; Y2 = Y1 + ph;
        SB = pw < 430 ? 92 : 112;
    }

    // ------------------------------------------------------------------ drawing
    static void draw(Object ctx, int mx, int my) throws Exception {
        if (cards == null) opened();
        Ui.frame(ctx);
        layout();
        long now = System.currentTimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        float open = ease((now - openedAt) / 190f);
        if (closingAt != 0) {
            float c = Math.min(1, (now - closingAt) / 130f);
            open = Math.min(open, 1 - c * c);
            if (c >= 1) { HudEditor.close(); return; }
        }
        contentIn = ease((now - catAt) / 170f);
        hits.clear();
        float x1 = X1, y1 = Y1, x2 = X2, y2 = Y2;
        // its own layer above the HUD the editor draws behind it, and a dim so the world and HUD fall back
        try { if (rootLayer == null) rootLayer = ctx.getClass().getMethod("method_71048"); rootLayer.invoke(ctx); } catch (Throwable t) { if (!layerWarned) { layerWarned = true; System.out.println("[Orbit] modules layer: " + t); } }
        Ui.rrect(0, 0, Hud.width(), Hud.height(), 0, ((int) (0x8C * open)) << 24);
        float prev = Ui.alpha;
        Ui.alpha = open;
        Ui.push((x1 + x2) / 2, (y1 + y2) / 2, 0.95f + 0.05f * open);
        try {
            // the glass: soft drop shadow, body, a hairline, the top edge catching light
            for (int i = 3; i >= 1; i--) Ui.rrect(x1 - i * 2, y1 - i * 2 + 3, x2 + i * 2, y2 + i * 2 + 3, 10 + i * 2, (0x16 / i) << 24);
            Ui.rrect(x1, y1, x2, y2, 10, 0xF20F1013);
            Ui.rrect(x1 + SB, y1 + 1, x2 - 1, y2 - 1, 0, 0x00000000);
            Ui.rrect(x1, y1, x1 + SB, y2, 10, 0x40000000);   // sidebar, a shade darker
            Ui.rrect(x1 + SB, y1 + 8, x1 + SB + 0.5f, y2 - 8, 0, 0x14FFFFFF);
            Ui.rrect(x1 + 10, y1, x2 - 10, y1 + 0.5f, 0, 0x22FFFFFF);
            sidebar(x1, y1, y2, mx, my, dt);
            header(x1 + SB, y1, x2, mx, my);
            grid(x1 + SB + 10, y1 + HEAD + 4, x2 - 10, y2 - FOOT - 2, mx, my, dt);
            footer(x1 + SB + 10, x2 - 10, y2);
            if (cfg != null) cfgSheet(x1, y1, x2, y2);
        } finally { Ui.pop(); Ui.alpha = prev; }
        hoverAct = hitAt(mx, my);
    }

    private static final String[] ACTIONS = { "Edit HUD", "Wardrobe", "Ranked", "Host world", "FSR", "HUD preset", "Clips" };
    private static void sidebar(float x1, float y1, float y2, int mx, int my, float dt) throws Exception {
        Ui.text("Orbit", x1 + 12, y1 + 11, 0xFFF4F5F8, 0.85f);
        Ui.text("Modules", x1 + 12 + Ui.width("Orbit ", 0.85f), y1 + 11, 0x80FFFFFF, 0.85f);
        float y = y1 + HEAD + 4, rh = 17;
        boolean searching = !query.isEmpty();
        float target = y + place(cat) * rh;
        indY = indY < 0 ? target : approach(indY, target, dt, 0.05f);
        if (!searching) {
            Ui.rrect(x1 + 6, indY, x1 + SB - 6, indY + rh - 2, 4, 0x14FFFFFF);
            Ui.rrect(x1 + 6, indY + 4, x1 + 7.5f, indY + rh - 6, 0.75f, ACC);
        }
        for (int p = 0; p < ORDER.length; p++) {
            int i = ORDER[p];
            float ry = y + p * rh;
            boolean on = !searching && i == cat, over = ("cat:" + i).equals(hoverAct);
            if (over && !on) Ui.rrect(x1 + 6, ry, x1 + SB - 6, ry + rh - 2, 4, 0x0AFFFFFF);
            if (i == STARRED) Ui.text("★", x1 + 13, ry + 3.4f, on ? 0xFFFFFFFF : 0x80FFFFFF, 0.9f);
            else icon(i, x1 + 13, ry + 3.5f, 8, on ? 0xFFFFFFFF : 0x80FFFFFF);
            Ui.text(CATS[i], x1 + 26, ry + 4.6f, on ? 0xFFFFFFFF : over ? 0xE6FFFFFF : 0x99FFFFFF, 0.7f);
            String n = String.valueOf(count(i));
            Ui.text(n, x1 + SB - 12 - Ui.width(n, 0.56f), ry + 5.4f, 0x59FFFFFF, 0.56f);
            hit(x1 + 6, ry, x1 + SB - 6, ry + rh - 2, "cat:" + i);
        }
        // Orbit's actions
        float ay = y + CATS.length * rh + 8;
        Ui.rrect(x1 + 12, ay - 4, x1 + SB - 12, ay - 3.5f, 0, 0x12FFFFFF);
        Ui.text("ORBIT", x1 + 12, ay + 1, 0x59FFFFFF, 0.52f);
        ay += 9;
        // short window: two columns, so the chips never squash (they used to shrink to ~9 px and overlap)
        int cols = (y2 - 8 - ay) / ACTIONS.length < 12 ? 2 : 1, rows = (ACTIONS.length + cols - 1) / cols;
        float ah = Math.max(10, Math.min(15, (y2 - 8 - ay) / rows)), cw = (SB - 16) / (float) cols, ts = cols == 2 ? 0.56f : 0.62f;
        for (int i = 0; i < ACTIONS.length; i++) {
            float ry = ay + (i / cols) * ah, ax1 = x1 + 8 + (i % cols) * cw, ax2 = ax1 + cw - (cols == 2 ? 2 : 0);
            String t = i == 4 ? (FsrKeys.present() ? "FSR" : FsrKeys.queued() ? "FSR: next start" : "Get FSR") : i == 5 ? "HUD: " + Hud.profile() + (Hud.b("profile", "auto", false) ? " (auto)" : "") : ACTIONS[i];
            boolean over = ("act:" + i).equals(hoverAct);
            if (i == 0) {   // the main action: a soft filled chip, brighter on hover
                Ui.rrect(ax1, ry, ax2, ry + ah - 2, 4, over ? 0x2EFFFFFF : 0x1AFFFFFF);
                Ui.text(fit(t, ax2 - ax1 - 6, ts), (ax1 + ax2) / 2 - Ui.width(fit(t, ax2 - ax1 - 6, ts), ts) / 2, ry + (ah - 2 - 4.5f) / 2, 0xFFF4F5F8, ts);
            } else {
                if (over) Ui.rrect(ax1, ry, ax2, ry + ah - 2, 4, 0x0FFFFFFF);
                Ui.text(fit(t, ax2 - ax1 - 10, ts), ax1 + 6, ry + (ah - 2 - 4.4f) / 2, over ? 0xFFFFFFFF : 0x99FFFFFF, ts);
            }
            hit(ax1, ry, ax2, ry + ah - 2, "act:" + i);
        }
    }

    private static void header(float x1, float y1, float x2, int mx, int my) throws Exception {
        // search
        float sx = x1 + 10, sw = Math.min(190, x2 - x1 - 70), sy = y1 + 8, sh = 15;
        boolean active = !query.isEmpty();
        if (active) Ui.rrect(sx - 1, sy - 1, sx + sw + 1, sy + sh + 1, sh / 2 + 1, 0xB3E8EAED);   // searching: a clear soft-white ring
        Ui.rrect(sx, sy, sx + sw, sy + sh, sh / 2, active ? 0xFF22252C : 0xFF16181C);
        Ui.rrect(sx, sy, sx + sw, sy + sh, sh / 2, active ? 0x14FFFFFF : 0x08FFFFFF);
        int mg = active ? 0xFFFFFFFF : 0x99FFFFFF;
        float cx = sx + 9, cy = sy + sh / 2 - 0.6f;   // magnifier
        Ui.rrect(cx - 3, cy - 3, cx + 3, cy + 3, 3, mg);
        Ui.rrect(cx - 2, cy - 2, cx + 2, cy + 2, 2, active ? 0xFF22252C : 0xFF16181C);
        Ui.line(cx + 2, cy + 2, cx + 4.3f, cy + 4.3f, 1.1f, mg);
        hit(sx, sy, sx + sw, sy + sh, "search");
        boolean caret = (System.currentTimeMillis() / 530) % 2 == 0;
        if (active) {
            Ui.text(fit(query, sw - 44, 0.68f) + (caret ? "|" : ""), sx + 17, sy + 4.4f, 0xFFFFFFFF, 0.68f);
            float kx = sx + sw - 13, ky = sy + sh / 2;   // clear: Esc or click
            boolean ov = "clear".equals(hoverAct);
            Ui.rrect(kx - 5, ky - 5, kx + 5, ky + 5, 5, ov ? 0x33FFFFFF : 0x1AFFFFFF);
            Ui.line(kx - 2, ky - 2, kx + 2, ky + 2, 1, 0xE6FFFFFF);
            Ui.line(kx - 2, ky + 2, kx + 2, ky - 2, 1, 0xE6FFFFFF);
            hit(kx - 6, ky - 6, kx + 6, ky + 6, "clear");
        } else Ui.text("Search modules  ·  just type", sx + 17, sy + 4.4f, 0x66FFFFFF, 0.68f);
        // close
        float kx = x2 - 22, ky = sy;
        boolean over = "close".equals(hoverAct);
        if (over) Ui.rrect(kx, ky, kx + 15, ky + 15, 7.5f, 0x14FFFFFF);
        Ui.line(kx + 5, ky + 5, kx + 10, ky + 10, 1.1f, over ? 0xFFFFFFFF : 0x99FFFFFF);
        Ui.line(kx + 10, ky + 5, kx + 5, ky + 10, 1.1f, over ? 0xFFFFFFFF : 0x99FFFFFF);
        hit(kx, ky, kx + 15, ky + 15, "close");
        // what's on
        int on = 0, all = 0;
        for (Card c : cards) if (c.on != null) { all++; if (c.on.getAsBoolean()) on++; }
        String t = on + " of " + all + " on";
        Ui.text(t, kx - 8 - Ui.width(t, 0.58f), sy + 5, 0x59FFFFFF, 0.58f);
    }

    private static void grid(float x1, float y1, float x2, float y2, int mx, int my, float dt) throws Exception {
        List<Card> list = shown();
        String title = query.isEmpty() ? CATS[cat] : "Search results for “" + query.trim() + "”";
        Ui.text(title, x1, y1 + 2, 0xFFFFFFFF, 0.85f);
        Ui.text(String.valueOf(list.size()), x1 + Ui.width(title, 0.85f) + 5, y1 + 3.2f, 0x59FFFFFF, 0.62f);
        float top = y1 + 15, gap = 5, ch = 34;
        int cols = Math.max(1, (int) ((x2 - x1 + gap) / (138 + gap)));
        float cw = (x2 - x1 - (cols - 1) * gap) / cols;
        int rows = (list.size() + cols - 1) / cols;
        maxScroll = Math.max(0, rows * (ch + gap) - gap - (y2 - top));
        scrollTo = Math.max(0, Math.min(maxScroll, scrollTo));
        scroll = approach(scroll, scrollTo, dt, 0.06f);
        if (list.isEmpty()) { Ui.text(query.isEmpty() ? "Nothing starred yet: tap the ★ on any module to keep it here" : "Nothing matches “" + query + "”", x1, top + 6, 0x80FFFFFF, 0.68f); return; }
        float slide = (1 - contentIn) * 10 * catDir, prev = Ui.alpha;
        Ui.alpha = prev * contentIn;
        Ui.clip(x1 - 2, top, x2 + 2, y2);
        try {
            for (int i = 0; i < list.size(); i++) {
                Card c = list.get(i);
                float cx = x1 + (i % cols) * (cw + gap) + slide, cy = top + (i / cols) * (ch + gap) - scroll;
                if (cy + ch < top || cy > y2) continue;
                card(c, cx, cy, cw, ch, dt, Math.max(cy, top), Math.min(cy + ch, y2));
            }
        } finally { Ui.unclip(); Ui.alpha = prev; }
        if (maxScroll > 0) {   // thin scrollbar
            float th = Math.max(16, (y2 - top) * (y2 - top) / (y2 - top + maxScroll)), ty = top + (y2 - top - th) * (scroll / maxScroll);
            Ui.rrect(x2 + 4, ty, x2 + 5.5f, ty + th, 0.75f, 0x33FFFFFF);
        }
    }

    private static void card(Card c, float x, float y, float w, float h, float dt, float visTop, float visBot) throws Exception {
        float[] a = anim.computeIfAbsent(c.id, k -> new float[] { 0, c.on != null && c.on.getAsBoolean() ? 1 : 0 });
        boolean over = hoverAct != null && hoverAct.startsWith("card:" + c.id);
        a[0] = approach(a[0], over ? 1 : 0, dt, 0.05f);
        boolean on = c.on == null || c.on.getAsBoolean();
        a[1] = approach(a[1], c.on != null && on ? 1 : 0, dt, 0.045f);
        float lift = a[0] * 1.5f;   // hover: the card rises a little and its shadow grows
        y -= lift;
        if (a[0] > 0.01f) Ui.rrect(x + 1, y + 2 + lift, x + w - 1, y + h + 1.5f + lift, 6, (Math.round(0x30 * a[0]) << 24));
        Ui.rrect(x, y, x + w, y + h, 6, mix(0x0BFFFFFF, 0x17FFFFFF, a[0]));
        if (c.on != null && on) Ui.rrect(x + 6, y, x + w - 6, y + 0.5f, 0, 0x30FFFFFF);
        // icon tile
        float is = 18, ix = x + 7, iy = y + (h - is) / 2;
        Ui.rrect(ix, iy, ix + is, iy + is, 4.5f, mix(0xFF1B1D22, 0xFF2E3138, a[1]));
        Object st = Ui.alpha > 0.6f ? stackFor(c) : null;
        if (st != null && Hud.item(st, Math.round(ix + 1), Math.round(iy + 1))) {
            if (c.on != null) Ui.rrect(ix, iy, ix + is, iy + is, 4.5f, ((int) (0x99 * (1 - a[1]))) << 24 | 0x1B1D22);   // off: dimmed
        } else icon(c.cat, ix + 5, iy + 5, 8, mix(0x8CFFFFFF, 0xFFFFFFFF, c.on == null ? 0.6f : a[1]));
        // text
        float tx = ix + is + 7, right = x + w - 7, ctrlW = c.on != null ? 18 : 0;
        float valW = c.value != null ? Ui.width(c.value.get(), 0.58f) + 18 : 0, keyW = c.key != null ? Ui.width(keyLabel(c), 0.56f) + 8 : 0;
        Ui.text(fit(c.name, right - tx - ctrlW - 2, 0.7f), tx, y + 8, c.on == null || on ? 0xFFF4F5F8 : 0xB3FFFFFF, 0.7f);
        Ui.text(fit(c.desc, right - tx - Math.max(valW, Math.max(keyW, c.gear != null ? 12 : 0)) - 2, 0.54f), tx, y + 19.5f, 0x73FFFFFF, 0.54f);
        float hy1 = Math.max(y, visTop), hy2 = Math.min(y + h, visBot);
        // switch (top right)
        if (c.on != null) {
            float sw = 15, sh = 8, sx = right - sw, sy = y + 6.5f, t = a[1];
            Ui.rrect(sx, sy, sx + sw, sy + sh, sh / 2, mix(0xFF2A2D35, ACC, t));
            float kx = sx + 1 + (sw - sh) * t;
            Ui.rrect(kx, sy + 1, kx + sh - 2, sy + sh - 1, (sh - 2) / 2, mix(0xFF6B707C, INK, t));
            if (hy2 > hy1) hit(x, hy1, x + w, hy2, "card:" + c.id + ":toggle");
        } else if (hy2 > hy1) hit(x, hy1, x + w, hy2, "card:" + c.id + ":none");
        // star (the icon's corner): shown when starred, or faintly while you hover the card
        boolean starred = stars().contains(c.id), sover = ("card:" + c.id + ":star").equals(hoverAct);
        if (starred || a[0] > 0.02f) {
            int sc = starred ? 0xFFF0DFAE : mix(0x00FFFFFF, sover ? 0xFFFFFFFF : 0x80FFFFFF, a[0]);
            Ui.text(starred ? "★" : "☆", x + 2.5f, y + 1.5f, sc, sover ? 0.95f : 0.8f);
        }
        if (y + 12 <= visBot && y >= visTop - 2) hit(x, y, x + 12, y + 12, "card:" + c.id + ":star");
        // settings (bottom right): stepper, key chip or gear
        float by = y + h - 13;
        if (c.value != null) {
            String v = c.value.get();
            float vw = Ui.width(v, 0.58f), vx = right - vw - 7;
            boolean l = ("card:" + c.id + ":dec").equals(hoverAct), r = ("card:" + c.id + ":inc").equals(hoverAct);
            Ui.rrect(vx - 9, by - 1, right, by + 9, 4, 0xFF15171B);
            Ui.text("‹", vx - 6.5f, by + 1, l ? 0xFFFFFFFF : 0x80FFFFFF, 0.62f);
            Ui.text(v, vx, by + 1.5f, 0xE6FFFFFF, 0.58f);
            Ui.text("›", right - 5, by + 1, r ? 0xFFFFFFFF : 0x80FFFFFF, 0.62f);
            if (by + 9 <= visBot && by - 1 >= visTop) { hit(vx - 10, by - 2, vx + vw / 2, by + 10, "card:" + c.id + ":dec"); hit(vx + vw / 2, by - 2, right + 1, by + 10, "card:" + c.id + ":inc"); }
        } else if (c.key != null) {
            String k = keyLabel(c);
            float kw = Ui.width(k, 0.56f) + 8, kx = right - kw;
            boolean kover = ("card:" + c.id + ":key").equals(hoverAct);
            Ui.rrect(kx, by - 1, right, by + 9, 3, kover ? 0xFF2C2F37 : 0xFF1E2026);
            Ui.rrect(kx, by + 8, right, by + 9, 1, 0x50000000);
            Ui.text(k, kx + 4, by + 1.5f, 0xFFE8EAF0, 0.56f);
            if (by + 9 <= visBot && by - 1 >= visTop) hit(kx - 2, by - 2, right + 1, by + 10, "card:" + c.id + ":key");
        } else if (c.go) {   // an action (Quickplay): a small "Play" chip
            boolean gover = hoverAct != null && hoverAct.startsWith("card:" + c.id);
            float kw = Ui.width("Play", 0.56f) + 12, kx = right - kw;
            Ui.rrect(kx, by - 1, right, by + 9, 3, gover ? ACC : 0xFF1E2026);
            Ui.text("Play", kx + 4, by + 1.5f, gover ? INK : 0xFFE8EAF0, 0.56f);
            Ui.line(right - 6, by + 2, right - 3.5f, by + 4, 0.9f, gover ? INK : 0xFFE8EAF0);
            Ui.line(right - 3.5f, by + 4, right - 6, by + 6, 0.9f, gover ? INK : 0xFFE8EAF0);
        } else if (c.gear != null) {
            boolean gover = ("card:" + c.id + ":gear").equals(hoverAct);
            gear(right - 9, by, gover ? 0xFFFFFFFF : 0x66FFFFFF);
            if (by + 9 <= visBot && by - 1 >= visTop) hit(right - 12, by - 2, right + 1, by + 10, "card:" + c.id + ":gear");
        }
    }
    private static String keyLabel(Card c) { return HudEditor.binding && c.bindTo != null && c.bindTo.equals(HudEditor.bindTo) ? "press a key" : c.key.get(); }

    // ------------------------------------------------------------------ card icons: a vanilla item per module
    private static final Map<String, String> ITEMS = Map.ofEntries(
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
            Map.entry("opparmor", "netherite_chestplate"),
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
            Map.entry("mend", "anvil"),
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
            Map.entry("p:clouds", "white_wool"));
    private static final Map<String, Object> stacks = new HashMap<>();
    private static Object itemReg;
    private static java.lang.reflect.Method regGet, isEmpty, newId;
    private static java.lang.reflect.Constructor<?> newStack;
    private static boolean itemsFailed;
    /** The card's item, or null (no mapping / unknown item / lookup failed): the category glyph is drawn instead. */
    private static Object stackFor(Card c) {
        if (itemsFailed) return null;
        String item = ITEMS.get(c.id);
        if (item == null) item = c.id.startsWith("q:") ? "firework_rocket" : c.id.startsWith("mod:") ? "redstone" : null;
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

    private static void footer(float x1, float x2, float y2) throws Exception {
        String help = HudEditor.binding ? "Press a key to bind it  ·  Esc cancels"
                : HudEditor.hostMsg != null ? HudEditor.hostMsg
                : "Type to search  ·  Tab hides this panel  ·  Esc saves and closes";
        Ui.text(fit(help, x2 - x1, 0.56f), x1, y2 - 11, HudEditor.binding ? 0xFFFFFFFF : 0x59FFFFFF, 0.56f);
    }

    // ------------------------------------------------------------------ a HUD module's settings sheet (the card's sliders button)
    static String cfg;
    private static long cfgAt;
    /** { label, key, kind (b = switch, n = number), default, min, max, step } ; module extras first, then the common rows */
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
        r.add(new Object[] { "Show on screen", "on", "b", Hud.defOn(id), 0f, 0f, 0f });
        r.add(new Object[] { "Size", "scale", "n", 1f, 0.5f, 2f, 0.1f });
        r.add(new Object[] { "Text shadow", "shadow", "b", true, 0f, 0f, 0f });
        return r.toArray(new Object[0][]);
    }
    private static String cfgName(String id) { for (int i = 0; i < Hud.IDS.length; i++) if (Hud.IDS[i].equals(id)) return Hud.NAMES[i]; return id; }
    private static void cfgSheet(float X1, float Y1, float X2, float Y2) throws Exception {
        String id = cfg;
        float in = ease((System.currentTimeMillis() - cfgAt) / 160f);
        Ui.rrect(X1, Y1, X2, Y2, 10, Math.round(0x99 * in) << 24);
        hit(X1, Y1, X2, Y2, "cfg:bg");
        Object[][] rows = cfgRows(id);
        float w = 210, rh = 19, h = 34 + rows.length * rh + 26, x1 = (X1 + X2) / 2 - w / 2, y1 = (Y1 + Y2) / 2 - h / 2 + (1 - in) * 6, x2 = x1 + w;
        float prev = Ui.alpha; Ui.alpha = prev * in;
        try {
            for (int i = 2; i >= 1; i--) Ui.rrect(x1 - i * 2, y1 - i * 2 + 3, x2 + i * 2, y1 + h + i * 2 + 3, 9 + i * 2, (0x22 / i) << 24);
            Ui.rrect(x1, y1, x2, y1 + h, 9, 0xFA15171B);
            Ui.rrect(x1 + 8, y1, x2 - 8, y1 + 0.5f, 0, 0x26FFFFFF);
            hit(x1, y1, x2, y1 + h, "cfg:sheet");
            Ui.text(cfgName(id), x1 + 12, y1 + 11, 0xFFFFFFFF, 0.8f);
            Ui.text("Settings", x1 + 12 + Ui.width(cfgName(id) + " ", 0.8f), y1 + 12.2f, 0x66FFFFFF, 0.6f);
            float kx = x2 - 20, ky = y1 + 7;
            boolean ov = "cfg:close".equals(hoverAct);
            if (ov) Ui.rrect(kx, ky, kx + 13, ky + 13, 6.5f, 0x14FFFFFF);
            Ui.line(kx + 4, ky + 4, kx + 9, ky + 9, 1.1f, ov ? 0xFFFFFFFF : 0x99FFFFFF);
            Ui.line(kx + 9, ky + 4, kx + 4, ky + 9, 1.1f, ov ? 0xFFFFFFFF : 0x99FFFFFF);
            hit(kx, ky, kx + 13, ky + 13, "cfg:close");
            float y = y1 + 30;
            for (int i = 0; i < rows.length; i++) {
                Object[] r = rows[i];
                float ry = y + i * rh;
                if (i > 0) Ui.rrect(x1 + 12, ry, x2 - 12, ry + 0.5f, 0, 0x0FFFFFFF);
                Ui.text((String) r[0], x1 + 12, ry + 6.5f, 0xE6FFFFFF, 0.66f);
                if (r[2].equals("c")) {
                    String[] vals = (String[]) r[4], names = (String[]) r[5];
                    String v = Hud.s(id, (String) r[1], (String) r[3]);
                    int k = Math.max(0, java.util.Arrays.asList(vals).indexOf(v));
                    float bx2 = x2 - 12, bx1 = bx2 - 58;
                    boolean o = ("cfg:row:" + i).equals(hoverAct);
                    Ui.rrect(bx1, ry + 3.5f, bx2, ry + 15.5f, 6, o ? 0x24FFFFFF : 0x12FFFFFF);
                    Ui.text(names[k], (bx1 + bx2) / 2 - Ui.width(names[k], 0.62f) / 2, ry + 6.8f, 0xFFFFFFFF, 0.62f);
                    hit(x1 + 6, ry, x2 - 6, ry + rh, "cfg:row:" + i);
                } else if (r[2].equals("b")) {
                    boolean on = Hud.b(id, (String) r[1], (Boolean) r[3]);
                    float sx = x2 - 12 - 16, sy = ry + 5.5f;
                    Ui.rrect(sx, sy, sx + 16, sy + 8, 4, on ? ACC : 0xFF2A2D35);
                    float kx2 = on ? sx + 9 : sx + 1;
                    Ui.rrect(kx2, sy + 1, kx2 + 6, sy + 7, 3, on ? 0xFF121317 : 0xFF6B707C);
                    hit(x1 + 6, ry, x2 - 6, ry + rh, "cfg:row:" + i);
                } else {
                    float v = Hud.f(id, (String) r[1], (Float) r[3]), step = (Float) r[6];
                    String t = step < 1 ? String.format(java.util.Locale.ROOT, "%.1fx", v) : String.valueOf(Math.round(v));
                    float bx2 = x2 - 12, bx1 = bx2 - 58;
                    Ui.rrect(bx1, ry + 3.5f, bx2, ry + 15.5f, 6, 0x12FFFFFF);
                    Ui.text(t, (bx1 + bx2) / 2 - Ui.width(t, 0.62f) / 2, ry + 6.8f, 0xFFFFFFFF, 0.62f);
                    for (int k = 0; k < 2; k++) {
                        float cx = k == 0 ? bx1 + 7 : bx2 - 7, cy = ry + 9.5f;
                        boolean o = ("cfg:" + (k == 0 ? "dec:" : "inc:") + i).equals(hoverAct);
                        if (o) Ui.rrect(cx - 5, cy - 5, cx + 5, cy + 5, 5, 0x1FFFFFFF);
                        Ui.rrect(cx - 2.5f, cy - 0.5f, cx + 2.5f, cy + 0.5f, 0, 0xCCFFFFFF);
                        if (k == 1) Ui.rrect(cx - 0.5f, cy - 2.5f, cx + 0.5f, cy + 2.5f, 0, 0xCCFFFFFF);
                        hit(cx - 6, cy - 6, cx + 6, cy + 6, "cfg:" + (k == 0 ? "dec:" : "inc:") + i);
                    }
                }
            }
            // move it on screen: the HUD editor, as before
            float by = y + rows.length * rh + 4;
            boolean mo = "cfg:move".equals(hoverAct);
            Ui.rrect(x1 + 12, by, x2 - 12, by + 15, 5, mo ? 0xFFFFFFFF : ACC);
            String mt = "Move it on screen";
            Ui.text(mt, (x1 + x2) / 2 - Ui.width(mt, 0.64f) / 2, by + 4.3f, 0xFF121317, 0.64f);
            hit(x1 + 12, by, x2 - 12, by + 15, "cfg:move");
        } finally { Ui.alpha = prev; }
    }
    private static void cfgClick(String act) {
        String id = cfg;
        if (act.equals("cfg:bg") || act.equals("cfg:close")) { cfg = null; Hud.save(); return; }
        if (act.equals("cfg:move")) { cfg = null; Hud.put(id, "on", true); Hud.save(); HudEditor.selected = id; HudEditor.panelHidden = true; return; }
        String[] p = act.split(":");
        if (p.length < 3) return;
        Object[] r = cfgRows(id)[Integer.parseInt(p[2])];
        if (p[1].equals("row") && r[2].equals("c")) {
            List<String> vals = java.util.Arrays.asList((String[]) r[4]);
            Hud.put(id, (String) r[1], vals.get((vals.indexOf(Hud.s(id, (String) r[1], (String) r[3])) + 1) % vals.size()));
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
        String act = hitAt(x, y);
        if (cfg != null) { if (act != null && act.startsWith("cfg:")) cfgClick(act); else { cfg = null; Hud.save(); } return true; }
        if (act == null) return true;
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
                case "toggle" -> { if (button == 1 && c.bindTo != null) bind(c); else if (button == 1 && c.gear != null) c.gear.run(); else if (c.toggle != null) c.toggle.run(); }
                case "star" -> star(c);
                case "dec" -> c.step.accept(-1);
                case "inc" -> c.step.accept(1);
                case "key" -> bind(c);
                case "gear" -> c.gear.run();
                default -> { if (c.bindTo != null) bind(c); else if (c.gear != null) c.gear.run(); }
            }
        }
        return true;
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
                else { FsrKeys.press(FsrKeys.TOGGLE); HudEditor.hostMsg = "FSR toggled  ·  right-click FSR for its settings"; }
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
        scrollTo -= (float) v * 24;
        return true;
    }
    /** Typing searches; Backspace edits; Esc clears the search first. True when used. */
    static boolean key(int key) {
        if (key >= 65 && key <= 90 && query.length() < 24) { query += (char) ('a' + key - 65); scrollTo = scroll = 0; return true; }
        if (key >= 48 && key <= 57 && query.length() < 24) { query += (char) key; return true; }
        if (key == 32 && !query.isEmpty() && query.length() < 24) { query += ' '; return true; }
        if (key == 259 && !query.isEmpty()) { query = query.substring(0, query.length() - 1); return true; }
        if (key == 256 && cfg != null) { cfg = null; Hud.save(); return true; }
        if (key == 256 && !query.isEmpty()) { query = ""; return true; }
        return false;
    }
}
