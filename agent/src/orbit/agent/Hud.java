package orbit.agent;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Orbit's in-game HUD: keystrokes, CPS, FPS, ping, coordinates, armour, totems, day, speed and a
 * clock, laid out in Orbit's HUD editor (launcher) and drawn here. Not a Fabric mod: StutterAgent
 * calls render() at the end of InGameHud.renderMainHud (so F1 hides it like vanilla) and click()
 * from Mouse.onMouseButton for exact CPS.
 *
 * Layout lives in config/orbit/hud.properties and is re-read within half a second of the launcher
 * saving it, so moving things in the editor updates a running game. Positions follow Lunar's
 * model: an anchor (topLeft ... bottomRight, plus bottomCenterLeft/Right beside the hotbar), an
 * offset in GUI pixels from it, and a scale. The launcher's editor uses the same geometry.
 *
 * Minecraft classes live in Fabric's class loader, so everything goes through reflection with
 * 1.21.11 intermediary names. Any failure turns the HUD off for the session; the game carries on.
 */
public final class Hud {
    private Hud() {}

    // ------------------------------------------------------------------ config
    private static final Path FILE = Path.of("config", "orbit", "hud.properties");
    private static long stamp = Long.MIN_VALUE, nextCheck;
    static Properties cfg = new Properties();
    static final String[] IDS = {"keystrokes", "cps", "fps", "ping", "coords", "armor", "totems", "day", "speed", "clock", "effects", "ring", "opparmor", "jr", "hittype", "waypoints", "server", "biome", "memory", "session", "rotation", "compass", "entities", "players", "target", "combo", "reach", "pots", "gapples", "pearls", "arrows", "crystals", "webs", "xp", "kd", "streak", "srhud", "kit", "lowhp", "lowarmor", "zoom", "sprint", "fullbright", "motionblur", "hunger", "cost", "net", "wind", "anchors", "glow", "obby", "timers", "frametime", "music", "fightcard", "deathrecap", "loadout", "cart", "topbar", "vitals", "perfgraph", "potions", "resources", "invgrid", "position", "stopwatch", "packs", "tracker", "pvpinfo", "waila", "cooldowns", "bedwars", "lyrics", "minimap", "mend"};
    static final String[] NAMES = {"Keystrokes", "CPS", "FPS", "Ping", "Coordinates", "Armor Status", "Totem Counter", "Day Counter", "Speed", "Clock", "Potion Effects", "Swing Ring", "Opponent Armor", "Jump Resets", "Hit Type", "Waypoints", "Server", "Biome", "Memory", "Session Time", "Rotation", "Compass", "Entities", "Players Online", "Target HUD", "Combo", "Reach", "Potions", "Golden Apples", "Pearls", "Arrows", "Crystals", "Cobwebs", "XP Bottles", "Session K/D", "Win Streak", "SR & Tier", "Kit", "Low HP Warning", "Armor Warning", "Zoom (C)", "Toggle Sprint", "Fullbright", "Motion Blur", "Hunger", "Orbit Cost", "Connection", "Wind Charges", "Respawn Anchors", "Glowstone", "Obsidian", "Combat Timers", "Frame Time", "Music & Lyrics", "Fight Card", "Death Recap", "Loadout Check", "Ride HUD", "Info Bar", "Vitals", "FPS Graph", "Potion Panel", "Resources", "Inventory Grid", "Position", "Stopwatch", "Pack Display", "Item Tracker", "PvP Info", "WAILA", "Cooldowns", "Bed Wars", "Lyrics", "Minimap", "Perfect Mend"};
    static { if (NAMES.length != IDS.length) System.out.println("[Orbit] HUD error: " + IDS.length + " ids but " + NAMES.length + " names"); }
    // Which panel tab each module is listed under (Right Shift): PvP ones, everything else is HUD.
    static final String[] DESC = {
        "W A S D, both mouse buttons and space, lit while held.", "Clicks per second from real mouse presses (left | right).", "Frames per second.",
        "Your latency to the server.", "X, Y, Z and the way you face.", "Worn armour and held item with durability.", "Totems of Undying you carry.",
        "Days passed in this world.", "Horizontal speed in blocks per second.", "Real-world time (12 or 24 h).", "Active effects with time left.",
        "Attack cooldown ring around the crosshair.", "Armour of the player you fight.", "Counts your jump resets in a fight.", "Crit, sprint or normal hit.",
        "Saved waypoints on screen (N adds one).", "The server you are on.", "The biome you stand in.", "Java memory in use.", "Time since the game started.",
        "Yaw and pitch.", "A compass strip at the top.", "Entities loaded in the world.", "Players on the server.", "Health and armour of your target.",
        "Hits in a row without being hit.", "Distance of your last hit.", "Splash potions you carry.", "Golden apples you carry.", "Ender pearls you carry.",
        "Arrows you carry.", "End crystals you carry.", "Cobwebs you carry.", "XP bottles you carry.", "Kills and deaths this session.",
        "Wins in a row (and your best).", "Your Orbit Ranked SR and tier.", "The kit Orbit thinks you are playing.", "Flashes when your health is low.",
        "Warns when armour is nearly broken.", "Hold C to zoom.", "Sprint stays on without holding the key.", "See in the dark (raises gamma).", "Blends each frame into the last for a smooth, Lunar-style blur when you turn.",
        "Food and saturation.", "What Orbit itself costs per frame, top features first. Profiles only while it is on.", "Ping with jitter, and a live warning the moment the server stops sending (lag spike).",
        "Wind charges you carry, with their cooldown.", "Respawn anchors you carry.", "Glowstone you carry (anchor charges).", "Obsidian you carry (traps and crystals).",
        "Their shield after your axe hit, your own shield cooldown, and mace fall damage while you drop.",
        "Frame pacing: FPS over the last second and its slowest frame, so you can tell a hitch from server lag.",
        "Spotify (or any player) song and time. Numpad 5 play/pause, 6 next, 4 previous.",
        "After each round: result, hits, best combo, damage, shield breaks, their totem pops and your SR change.",
        "On the death screen: who killed you and with what, your armour left, and the pearls and totems you never used.",
        "Out of a fight: what your kit is short of (totems, pearls, crystals, wind charges...) and armour about to break.",
        "While riding a minecart or boat: its speed, the way it moves, and the block under it.",
        "Info bar: Orbit, your name, the server and the clock, with FPS, ping and TPS chips under it.",
        "Health, food, armour and level as bars in one panel above the hotbar.",
        "Performance: your FPS as a line over the last few seconds.",
        "Potions: a titled panel with each effect and the time left.",
        "Resources: golden apples, pearls, totems, XP bottles, arrows and webs on you, with counts.",
        "Inventory: your 27 inventory slots in a grid.",
        "Position: X Y Z and your speed in blocks a second.",
        "A stopwatch: its key starts and pauses it, a double tap resets it.",
        "The resource packs you have on, top first.",
        "Items you pick up or lose: +3 Oak Log, -1 Ender Pearl.",
        "Reach and combo of your last hit, and the gap to the player you fight.",
        "The block or mob you look at: its name, mod, and health.",
        "Items on cooldown (pearls, wind charges, shields...) with the seconds left.",
        "Hypixel Bed Wars: every team's bed and players, and the next upgrade.", "The song's words in time, big and movable (needs the Orbit launcher open).",
        "A map around you: waypoints, structures, nearby players. Comma opens the full map, which remembers where you have been.",
        "XP bottles each armour piece still needs so they all break together, last and at once."
    };
    static String desc(String id) { for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return i < DESC.length ? DESC[i] : ""; return ""; }
    static final java.util.Set<String> PVP = java.util.Set.of("armor", "totems", "ring", "opparmor", "jr", "hittype", "target", "combo", "reach", "pots", "gapples",
            "pearls", "arrows", "crystals", "webs", "xp", "kd", "streak", "srhud", "kit", "lowhp", "lowarmor", "zoom", "sprint", "hunger", "wind", "anchors", "glow", "obby", "timers", "fightcard", "deathrecap", "loadout", "cart", "pvpinfo", "cooldowns", "mend");
    // Where new modules start (anchor, x, y) so they don't all pile up in the top-left corner.
    private static final java.util.Map<String, String[]> DEF = java.util.Map.ofEntries(
            java.util.Map.entry("server", new String[] { "topRight", "-4", "60" }), java.util.Map.entry("sprint", new String[] { "topLeft", "4", "118" }), java.util.Map.entry("fullbright", new String[] { "topLeft", "4", "132" }), java.util.Map.entry("motionblur", new String[] { "topLeft", "4", "174" }), java.util.Map.entry("hunger", new String[] { "topLeft", "4", "146" }), java.util.Map.entry("biome", new String[] { "topRight", "-4", "74" }),
            java.util.Map.entry("memory", new String[] { "topRight", "-4", "88" }), java.util.Map.entry("session", new String[] { "topRight", "-4", "102" }),
            java.util.Map.entry("rotation", new String[] { "topRight", "-4", "116" }), java.util.Map.entry("compass", new String[] { "topCenter", "0", "4" }),
            java.util.Map.entry("entities", new String[] { "topRight", "-4", "130" }), java.util.Map.entry("players", new String[] { "topRight", "-4", "144" }),
            java.util.Map.entry("target", new String[] { "middleCenter", "95", "-30" }), java.util.Map.entry("combo", new String[] { "middleCenter", "0", "-36" }),
            java.util.Map.entry("reach", new String[] { "middleCenter", "0", "-24" }), java.util.Map.entry("pots", new String[] { "middleRight", "-4", "-40" }),
            java.util.Map.entry("gapples", new String[] { "middleRight", "-4", "-22" }), java.util.Map.entry("pearls", new String[] { "middleRight", "-4", "-4" }),
            java.util.Map.entry("arrows", new String[] { "middleRight", "-4", "14" }), java.util.Map.entry("crystals", new String[] { "middleRight", "-4", "32" }),
            java.util.Map.entry("webs", new String[] { "middleRight", "-4", "50" }), java.util.Map.entry("xp", new String[] { "middleRight", "-4", "68" }),
            java.util.Map.entry("kd", new String[] { "topLeft", "4", "110" }), java.util.Map.entry("streak", new String[] { "topLeft", "4", "124" }),
            java.util.Map.entry("srhud", new String[] { "topLeft", "4", "138" }), java.util.Map.entry("kit", new String[] { "topLeft", "4", "152" }),
            java.util.Map.entry("lowhp", new String[] { "topCenter", "0", "40" }), java.util.Map.entry("lowarmor", new String[] { "topCenter", "0", "54" }),
            java.util.Map.entry("zoom", new String[] { "bottomCenter", "0", "-60" }), java.util.Map.entry("cost", new String[] { "topRight", "-4", "158" }), java.util.Map.entry("net", new String[] { "topRight", "-4", "18" }),
            java.util.Map.entry("wind", new String[] { "middleRight", "-4", "86" }), java.util.Map.entry("anchors", new String[] { "middleRight", "-4", "104" }),
            java.util.Map.entry("glow", new String[] { "middleRight", "-4", "122" }), java.util.Map.entry("obby", new String[] { "middleRight", "-4", "140" }),
            java.util.Map.entry("timers", new String[] { "middleCenter", "0", "24" }), java.util.Map.entry("frametime", new String[] { "topLeft", "4", "18" }), java.util.Map.entry("music", new String[] { "bottomLeft", "4", "-40" }),
            java.util.Map.entry("fightcard", new String[] { "topCenter", "0", "70" }), java.util.Map.entry("deathrecap", new String[] { "topCenter", "0", "70" }),
            java.util.Map.entry("loadout", new String[] { "middleLeft", "4", "40" }), java.util.Map.entry("cart", new String[] { "bottomCenter", "0", "-74" }),
            java.util.Map.entry("topbar", new String[] { "topLeft", "4", "4" }), java.util.Map.entry("vitals", new String[] { "bottomCenter", "0", "-64" }),
            java.util.Map.entry("perfgraph", new String[] { "bottomLeft", "4", "-22" }), java.util.Map.entry("potions", new String[] { "topLeft", "4", "40" }),
            java.util.Map.entry("resources", new String[] { "bottomLeft", "4", "-72" }), java.util.Map.entry("invgrid", new String[] { "middleLeft", "4", "34" }),
            java.util.Map.entry("position", new String[] { "bottomLeft", "4", "-4" }),
            java.util.Map.entry("stopwatch", new String[] { "bottomRight", "-4", "-40" }), java.util.Map.entry("lyrics", new String[] { "bottomCenter", "0", "-62" }), java.util.Map.entry("packs", new String[] { "bottomRight", "-4", "-4" }),
            java.util.Map.entry("tracker", new String[] { "middleLeft", "4", "-60" }), java.util.Map.entry("pvpinfo", new String[] { "middleCenter", "-95", "-30" }),
            java.util.Map.entry("waila", new String[] { "topCenter", "0", "20" }), java.util.Map.entry("cooldowns", new String[] { "middleCenter", "0", "40" }),
            java.util.Map.entry("bedwars", new String[] { "middleLeft", "4", "-20" }), java.util.Map.entry("minimap", new String[] { "topRight", "-4", "4" }), java.util.Map.entry("mend", new String[] { "middleCenter", "112", "48" }));

    /** Each drawn module's box this frame: {left, top, width, height, scale} in GUI pixels (for the editor). */
    static final Map<String, float[]> boxes = new LinkedHashMap<>();
    /** True while the in-game editor is open: empty modules draw a placeholder so they can be grabbed. */
    static boolean editing;

    private static void reload() {
        long now = System.currentTimeMillis();
        if (now < nextCheck || editing) return;   // the editor owns the layout while it is open
        nextCheck = now + 500;
        try {
            long m = Files.exists(FILE) ? Files.getLastModifiedTime(FILE).toMillis() : -1;
            if (m == stamp) return;
            stamp = m;
            Properties p = new Properties();
            if (m >= 0) try (InputStream in = Files.newInputStream(FILE)) { p.load(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)); }
            cfg = p; version++;
        } catch (Exception ignored) {}
    }

    /** Writes the layout back in the launcher's format (sorted id.key=value lines). */
    // ------------------------------------------------------------------ HUD profiles
    // Four layouts (PvP, Crystal, Mace, Build). Only module keys (prefix in IDS) are swapped; cosmetics, keys and
    // everything else in hud.properties stay. Each profile lives in config/orbit/profiles/<name>.properties; a new one
    // starts as a copy of the layout you switch from. Numpad + cycles (profile.key), the panel button too; with
    // profile.auto=true the HUD follows what you hold: mace -> Mace, crystal/anchor -> Crystal, a block -> Build.
    static final String[] PROFILES = { "PvP", "Crystal", "Mace", "Build" };
    private static final Path PROFILE_DIR = Path.of("config", "orbit", "profiles");
    private static long profileAt, autoAt;
    static String profile() { return s("profile", "name", "PvP"); }
    static void cycleProfile() { String cur = profile(); int i = 0; while (i < PROFILES.length && !PROFILES[i].equals(cur)) i++; switchProfile(PROFILES[(i + 1) % PROFILES.length]); }
    static void switchProfile(String to) {
        String from = profile();
        if (to.equals(from)) return;
        java.util.Set<String> ids = new java.util.HashSet<>(java.util.Arrays.asList(IDS));
        try {
            Files.createDirectories(PROFILE_DIR);
            Properties mine = new Properties();
            for (String k : cfg.stringPropertyNames()) if (layoutKey(k, ids)) mine.setProperty(k, cfg.getProperty(k));
            try (var w = Files.newBufferedWriter(PROFILE_DIR.resolve(from + ".properties"))) { mine.store(w, "Orbit HUD profile " + from); }
            Path f = PROFILE_DIR.resolve(to + ".properties");
            if (Files.exists(f)) {
                Properties next = new Properties();
                try (InputStream in = Files.newInputStream(f)) { next.load(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)); }
                Properties p = new Properties();
                for (String k : cfg.stringPropertyNames()) if (!layoutKey(k, ids)) p.setProperty(k, cfg.getProperty(k));
                for (String k : next.stringPropertyNames()) if (layoutKey(k, ids)) p.setProperty(k, next.getProperty(k));
                cfg = p; version++;
            }
            cfg.setProperty("profile.name", to);
            version++;
            save();
            profileAt = System.currentTimeMillis();
        } catch (Exception e) { System.out.println("[Orbit] HUD profile not switched: " + e); }
    }
    private static Class<?> blockItem;
    /** A module's layout key (shown, place, size, colours); its key bindings and loadout targets are shared by all profiles. */
    private static boolean layoutKey(String k, java.util.Set<String> ids) {
        String[] p = k.split("\\.", 2);
        return p.length == 2 && ids.contains(p[0]) && !p[1].toLowerCase().endsWith("key") && !(p[0].equals("loadout") && p[1].contains("_")) && !(p[0].equals("loadout") && (p[1].equals("obsidian") || p[1].equals("arrow")));
    }
    /** Each frame: auto profile (twice a second) and the "HUD: <profile>" note for 1.5 s after a switch. */
    // Per-server memory: the HUD layout and Performance profile you last used on a server come back when you join it
    // again (srvprof.<address>=<HUD profile>|<performance profile>, kept up to date while you play there). Nothing to set up.
    // Stream-safe mode (stream.on): coordinates, the server address and F3's position lines are hidden while you record or
    // stream. F3 uses Minecraft's own "Reduced Debug Info" option; your setting is put back when the mode goes off.
    static boolean streamSafe() { return b("stream", "on", false); }
    private static int streamSeen = -1;
    private static void streamTick() {
        if (streamSeen == version) return;
        streamSeen = version;
        try {
            Object opts = Refl.field(client, "field_1690").get(client), opt = Refl.method(opts, "method_42442").invoke(opts);   // Reduced Debug Info
            boolean on = streamSafe(), cur = (Boolean) Refl.method(opt, "method_41753").invoke(opt);
            String saved = s("stream", "savedDebug", "");
            Boolean want = on ? (saved.isEmpty() ? null : Boolean.TRUE) : saved.isEmpty() ? null : Boolean.valueOf(saved);
            if (on && saved.isEmpty()) { put("stream", "savedDebug", cur); save(); want = Boolean.TRUE; }
            if (!on && !saved.isEmpty()) { cfg.remove("stream.savedDebug"); save(); }
            if (want != null && want != cur) { Refl.method(opt, "method_41748", Object.class).invoke(opt, want); Refl.method(opts, "method_1640").invoke(opts); System.out.println("[Orbit] stream-safe: reduced F3 " + want); }
        } catch (Throwable t) { System.out.println("[Orbit] stream-safe F3 off: " + t); streamSeen = Integer.MAX_VALUE; }
    }
    private static String lastSrv = "";
    private static long srvAt;
    private static void serverMemory(long now) {
        if (now - srvAt < 1000) return;
        srvAt = now;
        String srv = Fight.server().toLowerCase(java.util.Locale.ROOT).trim();
        if (srv.isEmpty() || srv.contains("=") || srv.contains(":") && !srv.matches("[a-z0-9.\\-]+:\\d+")) { lastSrv = srv; return; }
        srv = srv.replace(':', '_');   // hud.properties keys: ':' would split key and value
        String mine = profile() + "|" + s("perf", "profile", "balanced");
        if (!srv.equals(lastSrv)) {
            lastSrv = srv;
            String[] v = s("srvprof", srv, "").split("\\|");
            if (v.length == 2) {
                if (!b("profile", "auto", false) && java.util.Arrays.asList(PROFILES).contains(v[0])) switchProfile(v[0]);
                if (java.util.Arrays.asList(Director.PROFILES).contains(v[1]) && !v[1].equals(s("perf", "profile", "balanced"))) { put("perf", "profile", v[1]); save(); }
                System.out.println("[Orbit] " + srv + ": HUD " + profile() + ", performance " + s("perf", "profile", "balanced") + " (remembered)");
            }
            return;
        }
        if (!mine.equals(s("srvprof", srv, ""))) { put("srvprof", srv, mine); save(); }
    }
    private static void profileTick(Object player) throws Exception {
        long now = System.currentTimeMillis();
        if (!editing) serverMemory(now);
        Good.tick(now);
        if (streamSeen != Integer.MAX_VALUE) streamTick();
        if (!editing && b("profile", "auto", false) && now - autoAt > 500) {
            autoAt = now;
            Object st = Refl.method(player, "method_6047").invoke(player), item = stackItemOf(st);
            String id = String.valueOf(item);
            if (blockItem == null) blockItem = Class.forName("net.minecraft.class_1747", false, client.getClass().getClassLoader());
            String want = id.endsWith("mace") ? "Mace" : id.endsWith("end_crystal") || id.endsWith("respawn_anchor") || id.endsWith("glowstone") ? "Crystal"
                    : Fight.currentOpponent() == null && blockItem.isInstance(item) && !id.endsWith("cobweb") && !id.endsWith("obsidian") ? "Build" : "PvP";
            if (!want.equals(profile())) switchProfile(want);
        }
        if (now - profileAt < 1500) { String t = "HUD: " + profile(); text(t, W / 2 - tw(t) / 2, H / 2 + 24, 0xFFFFFF, true); }
    }

    /** Writes the layout back in the launcher's format (sorted id.key=value lines). */
    static void save() {
        try {
            StringBuilder out = new StringBuilder("# Orbit HUD layout. Edit it in game (Right Shift) or in Orbit > HUD.\n");
            new TreeMap<>(cfg).forEach((k, v) -> out.append(k).append('=').append(String.valueOf(v).replace("\\", "\\\\")).append('\n'));
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, out);
            stamp = Files.getLastModifiedTime(FILE).toMillis();
        } catch (Exception e) {
            System.out.println("[Orbit] HUD layout not saved: " + e);
        }
    }

    /** Bumped on every layout change (file reload or put), so prepared HUD data rebuilds. */
    static int version;
    static void unset(String id, String key) { cfg.remove(id + "." + key); version++; }
    static void put(String id, String key, Object value) { cfg.setProperty(id + "." + key, String.valueOf(value)); version++; }

    // Parsed-value cache, two map hops and no string building: the HUD asks for ~40 settings per module per frame and
    // "id.key" concatenation + synchronized Properties lookups + parsing was ~4% of the render thread (JFR, 2026-12-05).
    // Cleared whenever the layout changes (version) or the Properties object is swapped.
    private static final java.util.HashMap<String, java.util.HashMap<String, Object>> memo = new java.util.HashMap<>();
    private static int memoVersion = -1;
    private static final java.util.HashMap<String, java.util.HashMap<String, float[]>> fmemo = new java.util.HashMap<>();
    private static Properties memoCfg;
    private static String lastMemoId; private static java.util.HashMap<String, Object> lastMemo;
    private static final Object NONE = new Object();
    private static Object raw(String id, String k) {
        if (memoVersion != version || memoCfg != cfg || !onRender()) { if (onRender()) { memo.clear(); fmemo.clear(); imemo.clear(); memoVersion = version; memoCfg = cfg; lastMemoId = null; } else { String v = cfg.getProperty(id + "." + k); return v == null ? NONE : v; } }
        java.util.HashMap<String, Object> m;   // a module asks for many keys in a row: the same id skips the outer lookup
        if (id == lastMemoId) m = lastMemo; else { m = memo.computeIfAbsent(id, x -> new java.util.HashMap<>()); lastMemoId = id; lastMemo = m; }
        Object v = m.get(k);
        if (v == null) { String p = cfg.getProperty(id + "." + k); v = p == null ? NONE : p; m.put(k, v); }
        return v;
    }
    private static Thread renderThread;
    private static boolean onRender() { Thread t = Thread.currentThread(); if (renderThread == null && "Render thread".equals(t.getName())) renderThread = t; return t == renderThread; }
    static String s(String id, String k, String d) { Object v = raw(id, k); return v == NONE ? d : (String) v; }
    static boolean b(String id, String k, boolean d) { return Boolean.parseBoolean(s(id, k, String.valueOf(d))); }
    // Unset keys return the default without parsing: a NumberFormatException per missing key per frame (bg, color,
    // outline, minWidth on every module) was thousands of thrown exceptions a second.
    static float f(String id, String k, float d) {
        // render thread: the parsed number is kept next to the string memo (same lifetime), so a frame parses nothing
        if (onRender() && memoVersion == version && memoCfg == cfg) {
            java.util.HashMap<String, float[]> m = fmemo.get(id);
            if (m == null) fmemo.put(id, m = new java.util.HashMap<>());
            float[] c = m.get(k);
            if (c != null && c[1] == d) return c[0];
            float v = f0(id, k, d);
            m.put(k, new float[] { v, d });
            return v;
        }
        return f0(id, k, d);
    }
    private static float f0(String id, String k, float d) { String v = s(id, k, null); if (v == null || v.isEmpty()) return d; try { return Float.parseFloat(v); } catch (NumberFormatException e) { return d; } }
    // parsed colours, same lifetime as fmemo: a colour key was a substring + parseLong per module per frame
    private static final java.util.HashMap<String, java.util.HashMap<String, int[]>> imemo = new java.util.HashMap<>();
    private static final boolean IMEMO = !"off".equals(System.getProperty("orbit.hud.memo"));
    static int argb(String id, String k, int d) {
        if (IMEMO && onRender() && memoVersion == version && memoCfg == cfg) {
            java.util.HashMap<String, int[]> m = imemo.get(id);
            if (m == null) imemo.put(id, m = new java.util.HashMap<>());
            int[] c = m.get(k);
            if (c != null && c[1] == d) return c[0];
            int v = argb0(id, k, d);
            if (c != null) { c[0] = v; c[1] = d; } else m.put(k, new int[] { v, d });
            return v;
        }
        return argb0(id, k, d);
    }
    private static int argb0(String id, String k, int d) {
        String v = s(id, k, null);
        if (v == null || v.isEmpty()) return d;
        try { return (int) Long.parseLong(v.charAt(0) == '#' ? v.substring(1) : v, 16); } catch (NumberFormatException e) { return d; }
    }

    // ------------------------------------------------------------------ reflection
    private static boolean ready, failed;
    static Object head, chest, legs, feet;
    private static Object client, options, totem, totemStack;
    private static Field fPlayer, fText, fWorld, vx, vz;
    private static Field[] keys;
    private static Object[] keyObj; private static Object keyOpts; private static java.lang.invoke.MethodHandle hPressed;
    static Method drawItem, equipped, isEmpty, damage, maxDamage, damageable;
    private static Method getFps, getNet, fill, drawText, getMatrices, scaledW, scaledH, width,
            isPressed, keyText, getString, getX, getY, getZ, getYaw, mainHand, inventory, invSize, invGet,
            count, isOf, uuid, entry, latency, timeOfDay, button,
            effectsOf, effType, effAmp, effDur, effInf, regValue, effName, effColor;
    private static Method push, pop, translate, scale;

    private static void init(Object ctx) throws Exception {
        ClassLoader cl = ctx.getClass().getClassLoader();
        Class<?> mc = c(cl, "class_310"), dc = c(cl, "class_332"), tr = c(cl, "class_327"), stack = c(cl, "class_1799");
        Class<?> entity = c(cl, "class_1297"), living = c(cl, "class_1309"), player = c(cl, "class_1657"), inv = c(cl, "class_1263");
        Class<?> kb = c(cl, "class_304"), slot = c(cl, "class_1304"), item = c(cl, "class_1792"), opts = c(cl, "class_315");
        client = mc.getMethod("method_1551").invoke(null);
        fPlayer = mc.getField("field_1724"); fText = mc.getField("field_1772"); fWorld = mc.getField("field_1687");
        options = mc.getField("field_1690").get(client);
        getFps = mc.getMethod("method_47599"); getNet = mc.getMethod("method_1562");
        fill = dc.getMethod("method_25294", int.class, int.class, int.class, int.class, int.class);
        drawText = dc.getMethod("method_51433", tr, String.class, int.class, int.class, int.class, boolean.class);
        drawItem = dc.getMethod("method_51427", stack, int.class, int.class);
        getMatrices = dc.getMethod("method_51448");
        scaledW = dc.getMethod("method_51421"); scaledH = dc.getMethod("method_51443");
        width = tr.getMethod("method_1727", String.class);
        String[] keyFields = {"field_1894", "field_1913", "field_1881", "field_1849", "field_1886", "field_1904", "field_1903"}; // W A S D attack use jump
        keys = new Field[keyFields.length];
        for (int i = 0; i < keys.length; i++) keys[i] = opts.getField(keyFields[i]);
        isPressed = kb.getMethod("method_1434"); keyText = kb.getMethod("method_16007");
        getString = c(cl, "class_2561").getMethod("getString");
        getX = entity.getMethod("method_23317"); getY = entity.getMethod("method_23318"); getZ = entity.getMethod("method_23321");
        getYaw = entity.getMethod("method_36454"); uuid = entity.getMethod("method_5667");
        equipped = living.getMethod("method_6118", slot); mainHand = living.getMethod("method_6047");
        inventory = player.getMethod("method_31548"); invSize = inv.getMethod("method_5439"); invGet = inv.getMethod("method_5438", int.class);
        head = slot.getField("field_6169").get(null); chest = slot.getField("field_6174").get(null);
        legs = slot.getField("field_6172").get(null); feet = slot.getField("field_6166").get(null);
        isEmpty = stack.getMethod("method_7960"); damage = stack.getMethod("method_7919"); maxDamage = stack.getMethod("method_7936");
        damageable = stack.getMethod("method_7963"); count = stack.getMethod("method_7947"); isOf = stack.getMethod("method_31574", item);
        totem = c(cl, "class_1802").getField("field_8288").get(null);
        Constructor<?> make = stack.getConstructor(c(cl, "class_1935"));
        totemStack = make.newInstance(totem);
        entry = c(cl, "class_634").getMethod("method_2871", UUID.class); latency = c(cl, "class_640").getMethod("method_2959");
        timeOfDay = c(cl, "class_1937").getMethod("method_8532");
        Class<?> inst = c(cl, "class_1293"), eff = c(cl, "class_1291");
        effectsOf = living.getMethod("method_6026"); effType = inst.getMethod("method_5579"); effAmp = inst.getMethod("method_5578");
        effDur = inst.getMethod("method_5584"); effInf = inst.getMethod("method_48559"); regValue = c(cl, "class_6880").getMethod("comp_349");
        effName = eff.getMethod("method_5560"); effColor = eff.getMethod("method_5556");
        Class<?> vec = c(cl, "class_243"); vx = vec.getField("field_1352"); vz = vec.getField("field_1350");
        handles();
        ready = true;
        System.out.println("[Orbit] HUD ready");
    }

    static Class<?> c(ClassLoader cl, String n) throws ClassNotFoundException { return Class.forName("net.minecraft." + n, false, cl); }

    // ------------------------------------------------------------------ clicks (Mouse.onMouseButton)
    private static final ArrayDeque<Long> left = new ArrayDeque<>(), right = new ArrayDeque<>();

    public static void click(Object mouseInput, int action) {
        if (action != 1 || mouseInput == null) return;   // presses only
        try {
            if (button == null) button = Refl.method(mouseInput, "comp_4801");
            int b = (Integer) button.invoke(mouseInput);
            ArrayDeque<Long> q = b == 0 ? left : b == 1 ? right : null;
            if (q != null) synchronized (q) { q.addLast(System.nanoTime()); }
            Fight.clicked(b);
        } catch (Throwable ignored) {}
    }

    private static int cps(ArrayDeque<Long> q) {
        long cut = System.nanoTime() - 1_000_000_000L;
        synchronized (q) { while (!q.isEmpty() && q.peekFirst() < cut) q.pollFirst(); return q.size(); }
    }

    // ------------------------------------------------------------------ drawing
    static Object ctx;
    private static Object tr, mat;
    private static int W, H;

    // ------------------------------------------------------------------ cached HUD (Gnetum)
    // The module loop is also registered as a Fabric HUD element ("orbit:hud"), so Gnetum redraws it at its HUD rate
    // (60/s, spread over passes) into its cached layer instead of every frame. JFR 2026-12-05: drawing it every frame
    // was ~15% of the render thread at ~1800 FPS. Off when Gnetum isn't installed, or while the HUD editor is open.
    static boolean cached; private static boolean cachedTried; private static long cachedCalls, cachedLog;
    private static void registerCached(ClassLoader cl) {
        if (cached || Boolean.getBoolean("orbit.hud.live")) return;
        try {
            boolean gnetum = false;
            Throwable why = null;
            try { Class.forName("me.decce.gnetum.versioned.StatefulHudHandler", false, cl); gnetum = true; } catch (Throwable e) { why = e; }
            if (!gnetum) { System.out.println("[Orbit] cached HUD off: no Gnetum (" + why + ")"); return; }
            Class<?> reg = Class.forName("net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry", false, cl);
            Class<?> el = Class.forName("net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement", false, cl);
            Class<?> idc = Class.forName("net.minecraft.class_2960", false, cl);
            Object id = idc.getMethod("method_60655", String.class, String.class).invoke(null, "orbit", "hud");
            Object element = java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { el }, (proxy, m, a) -> {
                switch (m.getName()) {
                    case "render" -> cachedRender(a[0]);
                    case "hashCode" -> { return System.identityHashCode(proxy); }
                    case "equals" -> { return proxy == a[0]; }
                    case "toString" -> { return "Orbit HUD"; }
                }
                return null;
            });
            try { hRendering = java.lang.invoke.MethodHandles.lookup().findStaticGetter(Class.forName("me.decce.gnetum.Gnetum", false, cl), "rendering", boolean.class);
                hUncached = java.lang.invoke.MethodHandles.lookup().findStatic(Class.forName("me.decce.gnetum.Gnetum", false, cl), "isCurrentElementUncached", java.lang.invoke.MethodType.methodType(boolean.class)); }
            catch (Throwable t) { System.out.println("[Orbit] live markers also go into the cached layer: " + t); }
            reg.getMethod("addLast", idc, el).invoke(null, id, element);
            cached = true;
            System.out.println("[Orbit] HUD modules draw in Gnetum's cached layer");
        } catch (Throwable t) { System.out.println("[Orbit] cached HUD off: " + t); }
    }
    /** The screen effects are in Gnetum's cached layer right now (60 draws a second are plenty for flames that move 20 times). */
    static boolean fxCached() { return !editing && layered(); }
    /** Gnetum really keeps Orbit's modules in its layer (not just installed: it can be switched off, or told not to keep them). */
    static boolean layered() { return cached && System.nanoTime() - fxCachedAt < 500_000_000L; }
    private static long fxCachedAt;
    private static void cachedRender(Object context) {
        if (!cached || editing || failed || !ready || context == null) return;
        if (Boolean.getBoolean("orbit.bench")) { cachedCalls++; long n = System.currentTimeMillis(); if (n - cachedLog > 5000) { System.out.println("[Orbit] cached HUD redraws/s " + cachedCalls * 1000 / Math.max(1, n - cachedLog)); cachedCalls = 0; cachedLog = n; } }
        try {
            boolean layer = intoLayer();
            if (layer) fxCachedAt = System.nanoTime();
            for (int i = layer ? 0 : 4; i < 4; i++) Pets.screenFx(context, sW(context), sH(context), System.currentTimeMillis());   // the full glow: it was four layers deep before, when live drawing also ended up in this layer
            boolean hudOn = Boolean.parseBoolean(cfg.getProperty("hud.enabled", "true")) && !cfg.isEmpty() && !Pets.wheelOpen();   // the emote wheel gets a clean screen
            if (!hudOn) return;
            Object player = fPlayer.get(client);
            if (player == null) return;
            Object prevCtx = ctx;
            ctx = context; tr = fText.get(client); mat = mats(ctx);
            Ui.frame(ctx);
            matrixHandles();
            W = sW(ctx); H = sH(ctx);
            modules(player);
            if (prevCtx != null) { ctx = prevCtx; }
        } catch (Throwable t) {
            cached = false;   // fall back to drawing every frame
            System.out.println("[Orbit] cached HUD error, drawing live: " + t);
            t.printStackTrace(System.out);
        }
    }
    private static void modules(Object player) throws Exception {
            boolean aiOn = Ai.isOn();
            for (String id : aiOn && !editing ? withGlass() : enabled()) {
                if (!editing && !aiOn && GLASS.contains(id)) continue;   // the Glass panels are the AI's HUD: only while it plays (F8)
                if (aiOn && !editing && (id.equals("effects") || id.equals("net") || id.equals("ping"))) continue;   // Glass covers these then
                long m0 = Cost.start();
                one(id, player);
                Cost.end(id, m0);
            }
    }

    private static void one(String id, Object player) throws Exception {
        switch (id) {
            case "keystrokes" -> keystrokes(id);
            case "armor" -> armor(id, player);
            case "totems" -> totems(id, player);
            case "mend" -> Mend.draw(id, player);
            case "effects" -> effects(id, player);
            case "ring" -> ring(id, player);
            case "opparmor" -> oppArmor(id, player);
            case "jr" -> jumpResets(id);
            case "hittype" -> hitType(id);
            case "waypoints" -> { if (!cached || editing) Waypoints.hud(ctx, W, H, player); }
            case "target" -> target(id, player);
            case "compass" -> compass(id, player);
            case "pots", "gapples", "pearls", "arrows", "crystals", "webs", "xp", "wind", "anchors", "glow", "obby" -> counter(id, player);
            case "lowhp" -> lowHp(id, player);
            case "zoom" -> zoomHud(id);
            case "lyrics" -> { if (editing || !s(id, "style", "world").equals("world")) lyricsHud(id); else if (!cached) LyricWorld.draw(ctx, W, H, player); }
            case "topbar" -> gTopbar(id, player);
            case "vitals" -> gVitals(id, player);
            case "perfgraph" -> gPerf(id);
            case "potions" -> gPotions(id, player);
            case "resources" -> gResources(id, player);
            case "invgrid" -> gInv(id, player);
            case "position" -> gPosition(id, player);
            case "waila" -> waila(id, player);
            case "cooldowns" -> cooldowns(id, player);
            case "tracker" -> tracker(id, player);
            case "bedwars" -> bedwars(id);
            case "minimap" -> { if (!cached || editing) minimap(id, player); }   // live, like the markers
            default -> textModule(id, player);
        }
    }
    // ------------------------------------------------------------------ a module inside the Right Shift menu
    private static float[] tileAt; private static boolean tileEmpty; static float tileZoom;
    private static final java.util.Set<String> NO_TILE = new java.util.HashSet<>(java.util.List.of("waypoints", "lowhp", "zoom", "lyrics", "minimap", "motionblur", "topbar", "vitals", "perfgraph", "waila", "tracker", "bedwars", "ring"));
    /** Draws the module, with its sample values, around (cx, cy) and no bigger than maxW x maxH, on Ui's context. False: it has nothing to show there. */
    static boolean tile(String id, float cx, float cy, float maxW, float maxH) {
        if (NO_TILE.contains(id) || failed || !ready || Ui.ctx == null) return false;
        boolean known = false; for (String k : IDS) if (k.equals(id)) { known = true; break; }
        if (!known) return false;
        Object c0 = ctx, m0 = mat, t0 = tr; int w0 = W, h0 = H;
        try {
            Object player = fPlayer.get(client); if (player == null || hPush == null) return false;
            ctx = Ui.ctx; mat = mats(ctx); tr = fText.get(client); tileAt = new float[] { cx, cy, maxW, maxH }; tileEmpty = false;
            one(id, player);
            return !tileEmpty && tileAt.length == 5;
        } catch (Throwable t) { NO_TILE.add(id); System.out.println("[Orbit] no live tile for " + id + ": " + t); return false; }
        finally { tileAt = null; ctx = c0; mat = m0; tr = t0; W = w0; H = h0; }
    }

    // DrawContext getters as exact MethodHandles: Hud.render asked for them by reflection 6 times a frame
    private static java.lang.invoke.MethodHandle hSW, hSH, hMats;
    private static void dcHandles() throws Exception {
        java.lang.invoke.MethodHandles.Lookup lk = java.lang.invoke.MethodHandles.publicLookup();
        hSW = lk.unreflect(scaledW).asType(java.lang.invoke.MethodType.methodType(int.class, Object.class));
        hSH = lk.unreflect(scaledH).asType(java.lang.invoke.MethodType.methodType(int.class, Object.class));
        hMats = lk.unreflect(getMatrices).asType(java.lang.invoke.MethodType.methodType(Object.class, Object.class));
    }
    private static int sW(Object c) throws Exception { if (hSW == null) dcHandles(); try { return (int) hSW.invokeExact(c); } catch (Exception | Error e) { throw e; } catch (Throwable e) { throw new RuntimeException(e); } }
    private static int sH(Object c) throws Exception { if (hSH == null) dcHandles(); try { return (int) hSH.invokeExact(c); } catch (Exception | Error e) { throw e; } catch (Throwable e) { throw new RuntimeException(e); } }
    private static Object mats(Object c) throws Exception { if (hMats == null) dcHandles(); try { return (Object) hMats.invokeExact(c); } catch (Exception | Error e) { throw e; } catch (Throwable e) { throw new RuntimeException(e); } }

    /** The main HUD has drawn. While Gnetum is filling its cached layer this context goes into that layer (three times a
     *  refresh), so what must follow the camera waits for renderLive: it used to be baked in too, and the 60-a-second
     *  copy trailed behind the live marker while turning. */
    public static void render(Object context) {
        Fences.early();
        liveLater = intoGnetum();
        if (!liveLater) draw(context);
    }
    /** Gnetum is about to put its layer on the screen (so this lands under chat and the tab list, as it always did), or
     *  the whole HUD is done and it never got there. */
    public static void renderLive(Object context) {
        if (liveLater) { liveLater = false; draw(context); }
    }
    private static boolean liveLater;
    private static java.lang.invoke.MethodHandle hRendering;   // Gnetum.rendering, once its layer holds Orbit's modules
    private static boolean intoGnetum() {
        if (!cached || hRendering == null) return false;
        try { return (boolean) hRendering.invokeExact(); } catch (Throwable t) { hRendering = null; return false; }
    }
    /** In cachedRender: is this going into the layer, or straight to the screen because Gnetum does not keep this element? */
    private static boolean intoLayer() {
        if (!intoGnetum() || hUncached == null) return false;
        try { return !(boolean) hUncached.invokeExact(); } catch (Throwable t) { hUncached = null; return false; }
    }
    private static java.lang.invoke.MethodHandle hUncached;
    private static void draw(Object context) {
        if (failed || context == null) return;
        try {
            if (!ready) init(context);
            if (!cachedTried) { cachedTried = true; registerCached(client.getClass().getClassLoader()); }   // once, even when the title menu ran init first
            Playtime.tick(fWorld.get(client) != null);
            Warm.hud(client);
            Staff.any();
            Troll.tick();   // troll week: holds a freeze
            toggles();      // Toggle Sprint / Fullbright modules
            Waypoints.tick();   // Toggle sneak, no sign editor popup   // keeps the signed staff list fresh (fetches in the background every 15 min)
            Cost.frame();
            int sw = sW(context), sh = sH(context);
            Join.reveal(context, sw, sh);
            long c0 = Cost.start();
            Pets.hud(context, sw, sh);
            Cost.end("screen fx", c0); c0 = Cost.start();
            Ranked.hud(context, sw, sh);
            Cost.end("ranked hud", c0);
            Fx.flags();   // the hooks' on/off flags, once per layout change
            Tweaks.frame(context, sw, sh);   // client time of day, barrier outlines, the Orbit Tweaks reload
            Perf.guard(context, sw, sh);
            reload();
            boxes.clear();
            boolean hudOn = editing || (Boolean.parseBoolean(cfg.getProperty("hud.enabled", "true")) && !cfg.isEmpty() && !Pets.wheelOpen());
            String ai = Ai.label();   // shown even with the HUD off: you must always see when the AI has control
            String grinder = Grinder.label();   // likewise the grinder
            if (!hudOn && ai == null && grinder == null && !botInv) return;
            Object player = fPlayer.get(client);
            if (player == null) return;
            ctx = context; tr = fText.get(client); mat = mats(ctx);
            Ui.frame(ctx);   // panels draw through Ui (baked images): it must hold this frame's context
            if (push == null) {
                Class<?> m = mat.getClass();
                push = m.getMethod("pushMatrix"); pop = m.getMethod("popMatrix");
                translate = m.getMethod("translate", float.class, float.class); scale = m.getMethod("scale", float.class, float.class);
            }
            matrixHandles();
            W = sW(ctx); H = sH(ctx);
            Fx.draw(W, H);   // screenshot toast
            Ui.bakeTest();
            if (hudOn) Pets.killHud(ctx, W, H, player);
            if (hudOn) DeathScene.hud(ctx, W, H);
            if (hudOn) trackSpeed(player);
            if (hudOn && isOn("minimap")) { long s0 = Cost.start(); Minimap.scan(player); Cost.end("minimap scan", s0); }
            if (hudOn && cached && !editing) {   // modules draw in Gnetum's cached pass (cachedRender); markers follow the camera so stay live
                if (isOn("waypoints")) Waypoints.hud(ctx, W, H, player);
                if (isOn("lyrics") && s("lyrics", "style", "world").equals("world")) LyricWorld.draw(ctx, W, H, player);   // hangs in the world: live like the markers
                if (isOn("minimap")) { long m0 = Cost.start(); minimap("minimap", player); Cost.end("minimap", m0); }   // turns with you every frame: never cached
            } else if (hudOn) modules(player);
            if (hudOn) try { profileTick(player); } catch (Throwable ignored) {}
            if (botInv) try { botInventory(player); } catch (Throwable t) { botInv = false; System.out.println("[Orbit] bot inventory off: " + t); }
            if (ai != null) {
                int w = tw(ai) + 12, x = (W - w) / 2;
                rect(x + 1, 3, x + w - 1, 17, 0xC0000000);
                rect(x + 1, 3, x + w - 1, 4, 0xFF3FCF6D);
                text(ai, x + 6, 6, 0x5EE08F, true);
            }
            if (grinder != null) {   // gold, under the AI's line
                int w = tw(grinder) + 12, x = (W - w) / 2, y = ai != null ? 19 : 3;
                rect(x + 1, y, x + w - 1, y + 14, 0xC0000000);
                rect(x + 1, y, x + w - 1, y + 1, 0xFFE0B040);
                text(grinder, x + 6, y + 3, 0xFFD36A, true);
            }
        } catch (Throwable t) {
            failed = true;
            System.out.println("[Orbit] HUD off after an error: " + t);
            t.printStackTrace(System.out);
        }
    }

    // ------------------------------------------------------------------ swing ring
    // A smooth ring around the screen centre (where every crosshair sits, so it lines up with any crosshair) that
    // fills clockwise as the swing charges: gold when a crit is possible, blue when what you aim at is in hit range,
    // green when fully charged, white while charging. Drawn in real screen pixels with soft (anti-aliased) edges.
    // It only shows what the game already knows about your own player and your crosshair.
    private static Method rCooldown, rGround, rClimb, rWater, rEffect, rVehicle, rSprint, rWindow, rScale, rPersp, rFirst, rHitEntity, rAlive;
    private static Field rFall, rHidden, rCross;
    private static Object rBlind;
    private static Class<?> rEntityHit, rLiving;

    private static float ringShown;
    private static long ringLast;

    private static int mix(int a, int b, float t) {
        int r = 0;
        for (int s = 0; s <= 24; s += 8) r |= Math.round(((a >>> s) & 255) * (1 - t) + ((b >>> s) & 255) * t) << s;
        return r;
    }

    private static final boolean RING_TEX = !"off".equals(System.getProperty("orbit.ring.tex"));
    private static boolean ringTexOff;
    private static Object[] ringCanvas;
    private static int ringN, ringCount, ringKCol, ringKBack;
    private static float ringKR = -1, ringKT = -1, ringKProg = Float.NaN;
    private static int[] ringIdx, ringPx;
    private static double[] ringCover, ringAng, ringDist;
    /** Bakes the ring (same per-pixel maths as the fill loop in ring()) into one texture and draws it at -reach. */
    private static void ringTex(float R, float T, int reach, float prog, int col, int back) throws Exception {
        int n = 2 * reach;
        if (R != ringKR || T != ringKT || ringCanvas == null) {   // geometry: once per size / thickness / GUI scale
            int[] idx = new int[n * n]; double[] cv = new double[n * n], an = new double[n * n], di = new double[n * n];
            int k = 0;
            for (int y = -reach; y < reach; y++) for (int x = -reach; x < reach; x++) {
                double cx = x + 0.5, cy = y + 0.5, d = Math.sqrt(cx * cx + cy * cy);
                double cover = Math.min(1, T / 2 + 0.5 - Math.abs(d - R));
                if (cover <= 0) continue;
                double a = Math.atan2(cx, -cy);
                if (a < 0) a += 2 * Math.PI;
                idx[k] = (y + reach) * n + (x + reach); cv[k] = cover; an[k] = a; di[k] = d; k++;
            }
            if (ringCanvas == null || ringN != n) { ringCanvas = Ui.canvas("hud/ring", n, n); ringN = n; }
            else Ui.canvasClear(ringCanvas, n, n);
            ringIdx = idx; ringCover = cv; ringAng = an; ringDist = di; ringCount = k; ringPx = new int[k];
            ringKR = R; ringKT = T; ringKProg = Float.NaN;
        }
        if (prog != ringKProg || col != ringKCol || back != ringKBack) {
            for (int i = 0; i < ringCount; i++) {
                double t = Math.max(0, Math.min(1, (prog * 2 * Math.PI - ringAng[i]) * ringDist[i] + 0.5));
                int base = t >= 1 ? col : t <= 0 ? back : mix(back, col, (float) t);
                int alpha = (int) Math.round((base >>> 24) * ringCover[i]);
                ringPx[i] = alpha > 0 ? (alpha << 24) | (base & 0xFFFFFF) : 0;
            }
            Ui.canvasPut(ringCanvas, n, ringIdx, ringPx, ringCount);
            ringKProg = prog; ringKCol = col; ringKBack = back;
        }
        Ui.imageGui(ringCanvas[0], -reach, -reach, n, n);
    }

    private static void ring(String id, Object player) throws Exception {
        if (rCooldown == null) {
            ClassLoader cl = player.getClass().getClassLoader();
            Class<?> pl = c(cl, "class_1657"), ent = c(cl, "class_1297"), liv = c(cl, "class_1309"), mc = c(cl, "class_310");
            rCooldown = pl.getMethod("method_7261", float.class); rFall = ent.getField("field_6017");
            rGround = ent.getMethod("method_24828"); rWater = ent.getMethod("method_5799"); rVehicle = ent.getMethod("method_5765"); rSprint = ent.getMethod("method_5624");
            rClimb = liv.getMethod("method_6101"); rEffect = liv.getMethod("method_6059", c(cl, "class_6880")); rAlive = ent.getMethod("method_5805");
            rBlind = c(cl, "class_1294").getField("field_5919").get(null);
            rWindow = mc.getMethod("method_22683"); rScale = c(cl, "class_1041").getMethod("method_4495");
            rPersp = c(cl, "class_315").getMethod("method_31044"); rFirst = c(cl, "class_5498").getMethod("method_31034"); rHidden = c(cl, "class_315").getField("field_1842");
            rCross = mc.getField("field_1765"); rEntityHit = c(cl, "class_3966"); rHitEntity = rEntityHit.getMethod("method_17782"); rLiving = liv;
        }
        float radius = Math.max(4f, f(id, "radius", 8f)), thick = Math.max(0.5f, f(id, "thickness", 1.0f));
        float box = 2 * radius + 4;
        float[] p = place(id, box, box);
        if (!editing && ((Boolean) rHidden.get(options) || !(Boolean) rFirst.invoke(rPersp.invoke(options)))) return;
        // the game updates the charge 20x a second: glide between ticks at frame rate, snap down when you swing
        float target = editing ? 0.7f : Math.min(1f, (Float) rCooldown.invoke(player, 0f));
        long now = System.nanoTime();
        float dt = ringLast == 0 ? 0 : Math.min(0.1f, (now - ringLast) / 1e9f);
        ringLast = now;
        if (target < ringShown - 0.05f) ringShown = target;
        else ringShown += (target - ringShown) * Math.min(1f, dt * 22f);
        float prog = target >= 1f && ringShown > 0.995f ? 1f : ringShown;
        boolean crit = prog >= 0.9f && ((Number) rFall.get(player)).doubleValue() > 0 && !(Boolean) rGround.invoke(player)
                && !(Boolean) rClimb.invoke(player) && !(Boolean) rWater.invoke(player) && !(Boolean) rEffect.invoke(player, rBlind)
                && !(Boolean) rVehicle.invoke(player) && !(Boolean) rSprint.invoke(player);
        Object hit = rCross.get(client);
        boolean inRange = hit != null && rEntityHit.isInstance(hit) && rLiving.isInstance(rHitEntity.invoke(hit)) && (Boolean) rAlive.invoke(rHitEntity.invoke(hit));
        int col = crit ? argb(id, "critColor", 0xFFFFC857) : inRange ? argb(id, "rangeColor", 0xFF4DA3FF)
                : prog >= 1f ? argb(id, "readyColor", 0xFF5EE08F) : argb(id, "color", 0xFFF5F6F7);
        int back = argb(id, "trackColor", 0x40FFFFFF);
        int gs = Math.max(1, ((Number) rScale.invoke(rWindow.invoke(client))).intValue());
        float R = radius * p[2] * gs, T = thick * p[2] * gs;
        int reach = (int) Math.ceil(R + T / 2 + 1);
        if (RING_TEX && !ringTexOff) {   // the same pixels from one texture: re-baked only when the charge or colour changes
            push.invoke(mat);
            try {   // centre snapped to a real pixel: the 1x1 fills below rasterise to the same pixels
                translate.invoke(mat, Math.round((p[0] + box * p[2] / 2f) * gs) / (float) gs, Math.round((p[1] + box * p[2] / 2f) * gs) / (float) gs);
                scale.invoke(mat, 1f / gs, 1f / gs);
                ringTex(R, T, reach, prog, col, back);
                return;
            } catch (Throwable t) { ringTexOff = true; System.out.println("[Orbit] ring texture off: " + t); }
            finally { pop.invoke(mat); }
        }
        // switch to real screen pixels around the ring's centre
        push.invoke(mat);
        translate.invoke(mat, p[0] + box * p[2] / 2f, p[1] + box * p[2] / 2f);
        scale.invoke(mat, 1f / gs, 1f / gs);
        for (int y = -reach; y < reach; y++) for (int x = -reach; x < reach; x++) {
            double cx = x + 0.5, cy = y + 0.5, d = Math.sqrt(cx * cx + cy * cy);
            double cover = Math.min(1, T / 2 + 0.5 - Math.abs(d - R));
            if (cover <= 0) continue;
            double a = Math.atan2(cx, -cy);                 // 0 at the top, clockwise
            if (a < 0) a += 2 * Math.PI;
            // soft arc end: blend the filled and empty colours across one pixel of angle
            double t = Math.max(0, Math.min(1, (prog * 2 * Math.PI - a) * d + 0.5));
            int base = t >= 1 ? col : t <= 0 ? back : mix(back, col, (float) t);
            int alpha = (int) Math.round((base >>> 24) * cover);
            if (alpha > 0) fill.invoke(ctx, x, y, x + 1, y + 1, (alpha << 24) | (base & 0xFFFFFF));
        }
        pop.invoke(mat);
    }

    /** Places a w x h box (unscaled) by its anchor, offset and scale; returns {left, top, scale}. */
    static float[] place(String id, float w, float h) {
        if (tileAt != null) {   // in the menu: centred on its tile, as big as fits
            float k = Math.min(Math.min(tileAt[2] / w, tileAt[3] / h), tileZoom > 0 ? tileZoom : 1f), cx = tileAt[0], cy = tileAt[1];
            tileAt = new float[] { cx, cy, tileAt[2], tileAt[3], 1 };
            return new float[] { cx - w * k / 2, cy - h * k / 2, k };
        }
        float sc = Math.max(0.25f, f(id, "scale", 1f));
        String[] d = DEF.get(id);
        String a = s(id, "anchor", d != null ? d[0] : "topLeft");
        float ax, ay, px, py;
        switch (a) {
            case "bottomCenterLeft" -> { ax = W / 2f - 91; ay = H; px = 1; py = 1; }
            case "bottomCenterRight" -> { ax = W / 2f + 91; ay = H; px = 0; py = 1; }
            default -> {
                px = a.endsWith("Left") ? 0 : a.endsWith("Right") ? 1 : 0.5f;
                py = a.startsWith("top") ? 0 : a.startsWith("bottom") ? 1 : 0.5f;
                ax = W * px; ay = H * py;
            }
        }
        float left = ax + f(id, "x", d != null ? Float.parseFloat(d[1]) : 0) - px * w * sc, top = ay + f(id, "y", d != null ? Float.parseFloat(d[2]) : 0) - py * h * sc;
        // a bottom-corner box that runs into the hotbar on a narrow window: shrink it to fit beside it, else lift it clear
        if (!editing && py == 1 && px != 0.5f && top + h * sc > H - 24) {
            float room = W / 2f - 91 - 4 - (px == 0 ? left : W - (left + w * sc));
            if (w * sc > room) {
                float s2 = Math.max(0.25f, room / w);
                if (s2 >= sc * 0.6f) { float bottom = top + h * sc; if (px == 1) left += w * (sc - s2); top = bottom - h * s2; sc = s2; }
                else top = Math.min(top, H - 64 - h * sc);
            }
        }
        boxes.put(id, new float[] {left, top, w, h, sc});
        return new float[] {left, top, sc};
    }

    /** Screen size in GUI pixels, as of the last frame. */
    // The window's scaled size (not the last HUD frame's): Orbit screens open from the title screen, before any HUD frame.
    private static java.lang.invoke.MethodHandle hWinW, hWinH;
    private static Object window;
    static int width() { return win(true, W); }
    static int height() { return win(false, H); }
    private static int win(boolean w, int fallback) {
        try {
            if (window == null) {
                if (client == null) return fallback;
                window = client.getClass().getMethod("method_22683").invoke(client);
                hWinW = mh(window.getClass().getMethod("method_4486"), int.class, Object.class);
                hWinH = mh(window.getClass().getMethod("method_4502"), int.class, Object.class);
            }
            return w ? (int) hWinW.invokeExact(window) : (int) hWinH.invokeExact(window);
        } catch (Throwable t) { return fallback; }
    }

    // The per-frame draw calls go through MethodHandles (compiled to direct calls) instead of Method.invoke, which boxes
    // every int and float; the same change made the cosmetics 41% faster (Vtx).
    private static java.lang.invoke.MethodHandle hFill, hText, hWidth, hPush, hPop, hTranslate, hScale;
    private static java.lang.invoke.MethodHandle mh(Method m, Class<?> ret, Class<?>... params) throws IllegalAccessException {
        return java.lang.invoke.MethodHandles.lookup().unreflect(m).asType(java.lang.invoke.MethodType.methodType(ret, params));
    }
    private static void handles() throws Exception {
        hFill = mh(fill, void.class, Object.class, int.class, int.class, int.class, int.class, int.class);
        hText = mh(drawText, void.class, Object.class, Object.class, String.class, int.class, int.class, int.class, boolean.class);
        hWidth = mh(width, int.class, Object.class, String.class);
    }
    private static void matrixHandles() throws Exception {
        if (hPush != null) return;
        hPush = mh(push, void.class, Object.class); hPop = mh(pop, void.class, Object.class);
        hTranslate = mh(translate, void.class, Object.class, float.class, float.class); hScale = mh(scale, void.class, Object.class, float.class, float.class);
    }
    private static RuntimeException wrap(Throwable t) { return t instanceof RuntimeException r ? r : new RuntimeException(t); }
    static void begin(float[] p) {
        try { hPush.invokeExact(mat); hTranslate.invokeExact(mat, p[0], p[1]); hScale.invokeExact(mat, p[2], p[2]); } catch (Throwable t) { throw wrap(t); }
    }
    static void end() { try { hPop.invokeExact(mat); } catch (Throwable t) { throw wrap(t); } }
    static Object ctxNow() { return ctx; }
    private static java.lang.invoke.MethodHandle hRotate;
    /** push; move to x,y; turn by rot radians; squash x by sx */
    static void matPush(float x, float y, float rot, float sx) {
        try {
            if (hRotate == null) hRotate = mh(mat.getClass().getMethod("rotate", float.class), Object.class, Object.class, float.class);
            hPush.invokeExact(mat); hTranslate.invokeExact(mat, x, y); Object ignored = (Object) hRotate.invokeExact(mat, rot); hScale.invokeExact(mat, sx, 1f);
        } catch (Throwable t) { throw wrap(t); }
    }
    static void matPop() { end(); }
    static void rect(int x1, int y1, int x2, int y2, int argb) { if ((argb >>> 24) != 0) fillOn(ctx, x1, y1, x2, y2, argb); }
    static void text(String t, int x, int y, int rgb, boolean shadow) {
        try { hText.invokeExact(ctx, tr, t, x, y, 0xFF000000 | rgb, shadow); } catch (Throwable th) { throw wrap(th); }
    }
    static int tw(String t) { try { return (int) hWidth.invokeExact(tr, t); } catch (Throwable th) { throw wrap(th); } }

    /**
     * A module panel: rounded corners, a 1px outline on the box's own edge (white unless the layout
     * says otherwise; keys 2px apart keep separate outlines), and a faint glass line along the top.
     * The launcher's editor draws the same pixels (hud-editor.js panel()).
     */
    static final String[] LOOKS = { "clean", "glass", "square", "none" }, LOOK_NAMES = { "Clean", "Glass", "Square", "Text only" };
    /** The widgets' look (hud.look), for all of them: 0 clean, 1 glass (the old one), 2 square, 3 text only. */
    static int look() { if (lookVersion != version) { lookVersion = version; look = Math.max(0, java.util.Arrays.asList(LOOKS).indexOf(s("hud", "look", "clean"))); } return look; }
    private static int look, lookVersion = -1;
    static void panel(String id, int x1, int y1, int x2, int y2, int bg, int defOutline) throws Exception {
        int ol = argb(id, "outline", defOutline), look = look();
        if (look == 3 && !id.equals("keystrokes")) return;
        if (look != 1) {   // flat: no rim, no shine. An outline only if the player chose a colour for it (white was the old look's)
            if ((ol & 0xFFFFFF) == 0xFFFFFF) ol = 0;
            if ((bg & 0xFFFFFF) == 0 && (bg >>> 24) != 0) bg = (look == 2 ? 0x80 : 0xA6) << 24 | (look == 2 ? 0 : 0x0C0D10);
            if ((bg >>> 24) == 0 && ol == 0) return;
            Object flat = look == 2 ? null : Ui.flatImage(x2 - x1, y2 - y1, bg, ol);
            if (flat != null) { int w = x2 - x1, h = y2 - y1; Ui.imageGui(flat, x1, y1, w, h, 0, 0, w * Ui.PS, h * Ui.PS, w * Ui.PS, h * Ui.PS); }
            else { rect(x1, y1, x2, y2, bg); if (ol != 0) { rect(x1, y1, x2, y1 + 1, ol); rect(x1, y2 - 1, x2, y2, ol); rect(x1, y1 + 1, x1 + 1, y2 - 1, ol); rect(x2 - 1, y1 + 1, x2, y2 - 1, ol); } }
            return;
        }
        if ((bg & 0xFFFFFF) == 0 && (bg >>> 24) != 0) bg = (Math.max(0x86, bg >>> 24) << 24) | 0x0D0F13;   // plain black -> Orbit slate glass
        boolean fillOn = (bg >>> 24) != 0, lineOn = (ol >>> 24) != 0;
        if (!fillOn && !lineOn) return;
        // One image instead of up to 6 fills: every draw is one more element the game's GUI renderer sorts each frame
        // (profiled: the GUI renderer was ~60% of the render thread's Java time, Orbit's HUD feeding it ~40%).
        Object baked = Ui.panelImage(x2 - x1, y2 - y1, bg, ol);
        if (baked != null) { int w = x2 - x1 + 2 * Ui.PP, h = y2 - y1 + 2 * Ui.PP; Ui.imageGui(baked, x1 - Ui.PP, y1 - Ui.PP, w, h, 0, 0, w * Ui.PS, h * Ui.PS, w * Ui.PS, h * Ui.PS); return; }
        if (fillOn) {
            if (lineOn) rect(x1 + 1, y1 + 1, x2 - 1, y2 - 1, bg);
            else { rect(x1 + 1, y1, x2 - 1, y2, bg); rect(x1, y1 + 1, x1 + 1, y2 - 1, bg); rect(x2 - 1, y1 + 1, x2, y2 - 1, bg); }
            rect(x1 + 1, y1 + 1, x2 - 1, y1 + 2, 0x18FFFFFF);
        }
        if (lineOn) {
            rect(x1 + 1, y1, x2 - 1, y1 + 1, ol); rect(x1 + 1, y2 - 1, x2 - 1, y2, ol);
            rect(x1, y1 + 1, x1 + 1, y2 - 1, ol); rect(x2 - 1, y1 + 1, x2, y2 - 1, ol);
        }
    }

    // Drawing for the editor screen, which gets its own DrawContext.
    /** An item at (x, y) on Ui's current context (menus). False when it can't be drawn. */
    /** An item drawn size x size GUI px with its centre at (cx, cy), on Ui's context. */
    static boolean item(Object stack, float cx, float cy, float size) {
        if (drawItem == null || Ui.ctx == null || hPush == null) return false;
        try {
            Object m = getMatrices.invoke(Ui.ctx);
            float k = size / 16f;
            hPush.invokeExact(m); hTranslate.invokeExact(m, cx - size / 2, cy - size / 2); hScale.invokeExact(m, k, k);
            try { drawItem.invoke(Ui.ctx, stack, 0, 0); } finally { hPop.invokeExact(m); }
            return true;
        } catch (Throwable t) { return false; }
    }
    static boolean item(Object stack, int x, int y) {
        if (drawItem == null || Ui.ctx == null) return false;
        try { drawItem.invoke(Ui.ctx, stack, x, y); return true; } catch (Throwable t) { return false; }
    }
    static void fillOn(Object c, int x1, int y1, int x2, int y2, int argb) {
        try { hFill.invokeExact(c, x1, y1, x2, y2, argb); } catch (Throwable th) { throw wrap(th); }
    }
    static void textOn(Object c, String t, int x, int y, int argb, boolean shadow) throws Exception {
        Object r = fText.get(client);
        try { hText.invokeExact(c, r, t, x, y, argb, shadow); } catch (Throwable th) { throw wrap(th); }
    }
    private static java.lang.invoke.MethodHandle hGrad;
    /** DrawContext.fillGradient (top colour to bottom colour), for screen effects. */
    static void gradOn(Object c, int x1, int y1, int x2, int y2, int top, int bottom) throws Exception {
        if (hGrad == null) hGrad = mh(c.getClass().getMethod("method_25296", int.class, int.class, int.class, int.class, int.class, int.class), void.class, Object.class, int.class, int.class, int.class, int.class, int.class, int.class);
        try { hGrad.invokeExact(c, x1, y1, x2, y2, top, bottom); } catch (Throwable th) { throw wrap(th); }
    }
    static Object textRenderer() throws Exception { return fText.get(client); }
    static int textWidth(String t) throws Exception { Object r = fText.get(client); try { return (int) hWidth.invokeExact(r, t); } catch (Throwable th) { throw wrap(th); } }
    static Object client() { return client; }
    /** For Orbit UI on menu screens (Party), before any world: loads Hud's reflection and hud.properties there too. */
    static boolean ensure(Object context) {
        if (failed) return false;
        try { if (!ready) init(context); reload(); return true; }
        catch (Throwable t) { System.out.println("[Orbit] HUD not ready on the menu: " + t); return false; }
    }
    /** That player's ping from the player list, or -1. */
    static int pingOf(java.util.UUID id) {
        try { Object net = getNet.invoke(client), e = net == null ? null : entry.invoke(net, id); return e == null ? -1 : (Integer) latency.invoke(e); } catch (Exception ex) { return -1; }
    }
    /** Modules that are on until you turn them off. */
    static boolean defOn(String id) { return id.equals("effects") || id.equals("waypoints") || id.equals("fightcard") || id.equals("lyrics"); }
    /** Lite mode (Low-end preset, or lite=true in the perf section): skip the costly add-on visuals. */
    static final boolean LITE_FLAG = Boolean.getBoolean("orbit.lite");
    static boolean lite() { return LITE_FLAG || Director.lite() || b("perf", "lite", LOW_TIER); }
    // The launcher passes the PC's tier (src/hwprofile.js): on a low-end PC Lite visuals start on unless the player chose
    static final boolean LOW_TIER = "low".equals(System.getProperty("orbit.hw.tier"));
    static boolean ready() { return ready && !failed; }

    /** A grabbable stand-in for a module that has nothing to show right now (editor only). */
    private static void placeholder(String id, String label, int w, int h) throws Exception {
        if (tileAt != null) { tileEmpty = true; return; }
        float[] p = place(id, w, h);
        begin(p);
        rect(0, 0, w, h, 0x55000000);
        text(label, (w - tw(label)) / 2, (h - 8) / 2, 0xAAAAAA, true);
        end();
    }

    // Text boxes: 5px side padding, 3px top/bottom, 10px per line; one line is 15px tall.
    // Change-driven text modules: their text only changes with game state, which moves once per tick (50 ms), so the
    // lines, their widths and the box size are rebuilt at most every 50 ms (or when the layout reloads / the editor
    // toggles) and every other frame just draws the prepared strings. Render thread only.
    private static final class Prepared { long at; int version; boolean editing; String[] shown; int[] widths; int w, h; String[][] part; int[][] at2; boolean[][] quiet; }
    private static final Map<String, Prepared> prepared = new java.util.HashMap<>();
    private static void textModule(String id, Object player) throws Exception {
        long now = System.nanoTime();
        Prepared pr = prepared.get(id);
        if (pr == null || now - pr.at >= 50_000_000L || pr.version != version || pr.editing != editing) {
            if (pr == null) prepared.put(id, pr = new Prepared());
            List<String> lines = lines(id, player);
            boolean brackets = b(id, "brackets", false);
            pr.shown = new String[lines.size()]; pr.widths = new int[lines.size()];
            int tw = 0;
            for (int i = 0; i < pr.shown.length; i++) { String l = brackets ? "[" + lines.get(i) + "]" : lines.get(i); pr.shown[i] = l; pr.widths[i] = tw(l); tw = Math.max(tw, pr.widths[i]); }
            pr.w = Math.max((int) f(id, "minWidth", 0), tw + 10); pr.h = pr.shown.length * 10 + 5;
            tones(pr);
            pr.at = now; pr.version = version; pr.editing = editing;
        }
        if (pr.shown.length == 0) { if (editing) placeholder(id, id, 40, 15); return; }
        String[] shown = pr.shown;
        int w = pr.w, h = pr.h;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, argb(id, "bg", 0x6F000000), 0xFFFFFFFF);
        int color = argb(id, "color", 0xFFFFFF) & 0xFFFFFF;
        boolean shadow = b(id, "shadow", true), center = shown.length == 1;
        int soft = look() == 1 ? color : quieter(color);
        for (int i = 0; i < shown.length; i++) {
            int x = center ? (w - pr.widths[i]) / 2 : 5, y = 4 + i * 10;
            for (int k = 0; k < pr.part[i].length; k++) text(pr.part[i][k], x + pr.at2[i][k], y, pr.quiet[i][k] ? soft : color, shadow);
        }
        end();
    }

    /** "240 FPS" -> 240 bright, FPS quiet. Words without a digit are quiet, in lines that have a digit. */
    private static void tones(Prepared pr) {
        int n = pr.shown.length; pr.part = new String[n][]; pr.at2 = new int[n][]; pr.quiet = new boolean[n][];
        for (int i = 0; i < n; i++) {
            String l = pr.shown[i]; List<String> parts = new ArrayList<>(); List<Boolean> q = new ArrayList<>();
            boolean any = false; for (int c = 0; c < l.length() && !any; c++) any = Character.isDigit(l.charAt(c));
            if (!any || l.indexOf('\u00A7') >= 0) { parts.add(l); q.add(false); }
            else for (int from = 0; from < l.length(); ) {   // runs of words of the same kind, spaces kept with the run before them
                int to = from; Boolean kind = null;
                while (to < l.length()) {
                    int e = l.indexOf(' ', to); if (e < 0) e = l.length(); else while (e < l.length() && l.charAt(e) == ' ') e++;
                    boolean digit = false, letter = false; for (int c = to; c < e; c++) { digit |= Character.isDigit(l.charAt(c)); letter |= Character.isLetter(l.charAt(c)); }
                    boolean quiet = !digit && letter; if (!digit && !letter) quiet = kind != null && kind;   // "|", "/": as what came before
                    if (kind != null && kind != quiet) break;
                    kind = quiet; to = e;
                }
                parts.add(l.substring(from, to)); q.add(kind); from = to;
            }
            int m = parts.size(); pr.part[i] = parts.toArray(new String[0]); pr.at2[i] = new int[m]; pr.quiet[i] = new boolean[m];
            for (int k = 0, x = 0; k < m; k++) { pr.at2[i][k] = x; pr.quiet[i][k] = q.get(k); x += tw(pr.part[i][k]); }
        }
    }
    static int quieter(int rgb) { return (int) (((rgb >> 16) & 255) * 0.66f) << 16 | (int) (((rgb >> 8) & 255) * 0.67f) << 8 | (int) ((rgb & 255) * 0.70f); }

    static final java.util.Set<String> GLASS = java.util.Set.of("topbar", "vitals", "perfgraph", "potions", "resources", "position");
    private static String[] withGlassIds = new String[0];
    private static int withGlassVersion = -1;
    /** The enabled modules plus the Glass set (the AI's HUD), cached per layout version. */
    private static String[] withGlass() {
        if (withGlassVersion == version && enabledVersion == version) return withGlassIds;
        java.util.LinkedHashSet<String> s = new java.util.LinkedHashSet<>(java.util.Arrays.asList(enabled()));
        s.addAll(GLASS);
        withGlassIds = s.toArray(new String[0]); withGlassVersion = version;
        return withGlassIds;
    }
    private static String[] enabledIds = new String[0];
    private static int enabledVersion = -1;
    /** Modules switched on (effects and waypoints are on unless turned off), cached per layout version. */
    /** Is this module on (no list allocation: runs every frame). */
    private static boolean isOn(String id) { for (String e : enabled()) if (e.equals(id)) return true; return false; }
    private static String[] enabled() {
        if (enabledVersion == version) return enabledIds;
        List<String> on = new ArrayList<>();
        for (String id : IDS) if (b(id, "on", defOn(id))) on.add(id);
        enabledIds = on.toArray(new String[0]); enabledVersion = version;
        Cost.on = Cost.FORCED || b("cost", "on", false);
        return enabledIds;
    }

    private static List<String> lines(String id, Object player) throws Exception {
        List<String> out = new ArrayList<>(4);
        switch (id) {
            case "fps" -> out.add(getFps.invoke(client) + " FPS");
            case "cps" -> out.add(b(id, "right", true) ? cps(left) + " | " + cps(right) + " CPS" : cps(left) + " CPS");
            case "ping" -> {
                Object net = getNet.invoke(client), e = net == null ? null : entry.invoke(net, uuid.invoke(player));
                out.add((e == null ? 0 : (Integer) latency.invoke(e)) + " ms");
            }
            case "coords" -> {
                if (streamSafe()) { out.add("Coords hidden"); break; }
                out.add("X: " + (long) Math.floor((Double) getX.invoke(player)));
                out.add("Y: " + (long) Math.floor((Double) getY.invoke(player)));
                out.add("Z: " + (long) Math.floor((Double) getZ.invoke(player)));
                if (b(id, "facing", true)) out.add(facing((Float) getYaw.invoke(player)));
            }
            case "day" -> { Object w = fWorld.get(client); if (w != null) out.add("Day " + ((Long) timeOfDay.invoke(w) / 24000L + 1)); }
            case "speed" -> out.add(String.format("%.2f m/s", speed));
            case "server" -> { String sv = Fight.ready ? Fight.server() : ""; out.add(sv.isEmpty() ? "Singleplayer" : streamSafe() ? "Server hidden" : sv); }
            case "biome" -> out.add(biome(player));
            case "sprint" -> out.add(sprintingNow() ? "Sprinting (Toggled)" : "Sprint (Toggled)");
            case "fullbright" -> out.add("Fullbright");
            case "motionblur" -> { }   // an effect, nothing to draw
            case "net" -> { Object net = getNet.invoke(client), e = net == null ? null : entry.invoke(net, uuid.invoke(player)); Net.lines(e == null ? 0 : (Integer) latency.invoke(e), Fight.ready ? Fight.server() : "", out); }
            case "cost" -> { String[] t = Cost.top(); if (t.length == 0) out.add("Orbit cost: measuring..."); else java.util.Collections.addAll(out, t); }
            case "hunger" -> { Object hm = Refl.method(player, "method_7344").invoke(player); out.add(String.format("Food %d  Sat %.1f", (Integer) Refl.method(hm, "method_7586").invoke(hm), (Float) Refl.method(hm, "method_7589").invoke(hm))); }
            case "memory" -> { Runtime r = Runtime.getRuntime(); long used = (r.totalMemory() - r.freeMemory()) >> 20, max = r.maxMemory() >> 20; out.add("Mem " + used * 100 / Math.max(1, max) + "% " + used + "/" + max + "MB"); }
            case "session" -> { long s = (System.currentTimeMillis() - STARTED) / 1000; out.add(String.format("Session %d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)); }
            case "rotation" -> out.add(String.format("Yaw %.1f  Pitch %.1f", ((((Float) getYaw.invoke(player)) % 360) + 540) % 360 - 180, (Float) Refl.method(player, "method_36455").invoke(player)));
            case "entities" -> { Object w = fWorld.get(client); if (w != null) out.add(Refl.method(w, "method_18120").invoke(w) + " entities"); }
            case "players" -> { Object net = getNet.invoke(client); if (net != null) out.add("Players " + ((java.util.Collection<?>) Refl.method(net, "method_2880").invoke(net)).size()); }
            case "combo" -> { if (Fight.combo >= 2 || editing) out.add((editing ? 3 : Fight.combo) + " Combo"); }
            case "reach" -> { if (System.currentTimeMillis() - Fight.lastHitAt < 3000 || editing) out.add(String.format("%.2f blocks", editing ? 2.87 : Fight.lastReach)); }
            case "kd" -> out.add("K " + Fight.kills + "  D " + Fight.deaths + "  " + (Fight.deaths == 0 ? Fight.kills + ".00" : String.format("%.2f", Fight.kills / (double) Fight.deaths)));
            case "streak" -> out.add("Streak " + Fight.streak + (Fight.bestStreak > Fight.streak ? "  (best " + Fight.bestStreak + ")" : ""));
            case "srhud" -> { int sr = Ranked.sr(); Object[] bk = Ranked.bestKit(); out.add(sr + " SR \u00B7 " + Ranked.tierOf(sr) + (bk == null ? "" : "  " + Kits.name((String) bk[0]) + " " + Ranked.tierOf((Integer) bk[1]))); }
            case "kit" -> out.add("Kit: " + Kits.name(Fight.kit) + (Kits.name(Fight.kit).equals("Other") ? "" : "  " + Ranked.tierOf(Ranked.kitSr(Fight.kit))));
            case "lowarmor" -> { String low = lowArmor(player); if (low != null) out.add(low); else if (editing) out.add("Helmet 8%"); }
            case "timers" -> timers(player, out);
            case "music" -> Music.lines(out, editing);
            case "fightcard" -> { String[] c = Fight.card; if (editing) java.util.Collections.addAll(out, "WON vs Opponent  \u00B7  Sword  \u00B7  0:42", "Hits 14 / 9  \u00B7  Best combo 5  \u00B7  Damage 21 / 12", "Shield breaks 2  \u00B7  Their pops 1  \u00B7  SR +12");
                else if (c != null && System.currentTimeMillis() - Fight.cardAt < f(id, "secs", 8) * 1000) java.util.Collections.addAll(out, c); }
            case "deathrecap" -> { String[] c = Fight.recap; if (editing) java.util.Collections.addAll(out, "Killed by Opponent (Netherite Sword)", "Armour left 34%  \u00B7  Unused: 3 pearls, 1 totem", "Death waypoint saved (N to see it)"); else if (c != null && System.currentTimeMillis() - Fight.recapAt < f(id, "secs", 10) * 1000) java.util.Collections.addAll(out, c); }
            case "loadout" -> loadout(player, out);
            case "cart" -> ride(player, out);
            case "frametime" -> { out.add(String.format("%d fps  ·  worst %.1f ms  ·  %d drops", Meter.secFps, Meter.secWorst, Meter.drops60)); if (Stats.low1 > 0) out.add("1% low " + Stats.low1 + "  ·  0.1% " + Stats.low01 + (Stats.top().isEmpty() ? "" : "  ·  " + Stats.top())); }
            case "stopwatch" -> out.add(Fx.stopwatch() + (Fx.stopwatchRunning() || Fx.stopwatch().equals("0:00.00") ? "" : "  ·  paused"));
            case "packs" -> packs(id, out);
            case "pvpinfo" -> pvpInfo(player, out);
            case "clock" -> { LocalTime t = LocalTime.now(); out.add(String.format(b(id, "h24", true) ? "%02d:%02d" : "%d:%02d", b(id, "h24", true) ? t.getHour() : (t.getHour() + 11) % 12 + 1, t.getMinute())); }
        }
        return out;
    }

    // ------------------------------------------------------------------ Pack Display, PvP Info (text)
    private static long packsAt; private static final List<String> packLines = new ArrayList<>();
    private static void packs(String id, List<String> out) throws Exception {
        long now = System.currentTimeMillis();
        if (now - packsAt > 2000 || editing) {   // the pack list only changes on a reload
            packsAt = now; packLines.clear();
            Object mgr = Refl.method(client, "method_1520").invoke(client);
            List<String> names = new ArrayList<>();
            for (Object prof : (java.util.Collection<?>) Refl.method(mgr, "method_14444").invoke(mgr)) {
                String pid = (String) Refl.method(prof, "method_14463").invoke(prof);
                if (!pid.startsWith("file/") && !pid.equals("server")) continue;   // the game's and mods' built-in packs
                if (pid.equals(Tweaks.PACK_ID) || pid.startsWith("file/Orbit ")) continue;   // Orbit's own packs
                Object nm = Refl.method(prof, "method_14457").invoke(prof);
                names.add(0, String.valueOf(Refl.method(nm, "getString").invoke(nm)).replaceAll("\u00A7.", "").replace(".zip", "").replaceFirst("^[^\\p{L}\\p{N}]+(?=[\\p{L}\\p{N}])", ""));   // "! Pack": the mark only sorts it first
            }
            int max = Math.max(1, (int) f(id, "max", 3));
            for (int i = 0; i < Math.min(max, names.size()); i++) packLines.add(names.get(i));
            if (names.size() > max) packLines.add("+" + (names.size() - max) + " more");
            if (packLines.isEmpty()) packLines.add("No resource packs");
        }
        out.addAll(packLines);
    }
    private static void pvpInfo(Object player, List<String> out) throws Exception {
        if (editing) { out.add("Reach 2.91  ·  Combo 3"); out.add("3.1m  ·  +2.5 \u2764"); return; }
        boolean recent = System.currentTimeMillis() - Fight.lastHitAt < 5000;
        out.add((recent ? String.format("Reach %.2f", Fight.lastReach) : "Reach -") + "  ·  Combo " + Fight.combo);
        Object opp = Fight.currentOpponent();
        if (opp != null) {
            float gap = ((Float) Fight.health.invoke(player) + (Float) Fight.absorption.invoke(player) - (Float) Fight.health.invoke(opp) - (Float) Fight.absorption.invoke(opp)) / 2;
            out.add(String.format("%.1fm  ·  ", Fight.dist(player, opp)) + (Math.abs(gap) < 0.25f ? "Even" : String.format("%+.1f \u2764", gap)));
        }
    }

    // ------------------------------------------------------------------ WAILA: what you look at
    private static Object wHit, wIcon; private static String wName, wSub; private static int wSubCol;
    private static Class<?> wBlockHit, wEntityHit, wLiving; private static Object blockReg; private static Method regIdOf; private static Constructor<?> stackOf;
    private static void waila(String id, Object player) throws Exception {
        Object hit = Refl.field(client, "field_1765").get(client);
        if (hit != wHit) {   // a new crosshair target each tick at most
            wHit = hit; wName = null; wIcon = null;
            ClassLoader cl = client.getClass().getClassLoader();
            if (wBlockHit == null) {
                wBlockHit = c(cl, "class_3965"); wEntityHit = c(cl, "class_3966"); wLiving = c(cl, "class_1309");
                blockReg = c(cl, "class_7923").getField("field_41175").get(null); regIdOf = c(cl, "class_2378").getMethod("method_10221", Object.class);
                stackOf = c(cl, "class_1799").getConstructor(c(cl, "class_1935"));
            }
            if (hit != null && wBlockHit.isInstance(hit) && ((Enum<?>) Refl.method(hit, "method_17783").invoke(hit)).ordinal() != 0) {
                Object w = fWorld.get(client), pos = Refl.method(hit, "method_17777").invoke(hit);
                Object st = Refl.method(w, "method_8320", c(cl, "class_2338")).invoke(w, pos), blk = Refl.method(st, "method_26204").invoke(st);
                Object nm = Refl.method(blk, "method_9518").invoke(blk);
                wName = (String) getString.invoke(nm);
                String ns = String.valueOf(regIdOf.invoke(blockReg, blk));
                ns = ns.contains(":") ? ns.substring(0, ns.indexOf(':')) : "minecraft";
                wSub = Character.toUpperCase(ns.charAt(0)) + ns.substring(1); wSubCol = 0x6FA8FF;
                Object item = Refl.method(blk, "method_8389").invoke(blk);
                wIcon = stackOf.newInstance(item);
                if ((Boolean) isEmpty.invoke(wIcon)) wIcon = null;
                if (wName.equals("Air")) wName = null;
            } else if (hit != null && wEntityHit.isInstance(hit)) {
                Object e = Refl.method(hit, "method_17782").invoke(hit);
                wName = (String) getString.invoke(Refl.method(e, "method_5476").invoke(e));
                if (wLiving.isInstance(e)) { float hp = (Float) Fight.health.invoke(e), max = (Float) Fight.maxHealth.invoke(e); wSub = String.format("\u2764 %.1f / %.0f", hp / 2, max / 2); wSubCol = 0xFF6B7A; }
                else { wSub = "Entity"; wSubCol = 0x6FA8FF; }
            }
        }
        String name = wName, sub = wSub;
        if (name == null) { if (!editing) return; name = "Grass Block"; sub = "Minecraft"; }
        boolean icon = wIcon != null && wName != null;
        int tx = icon ? 24 : 6, w = tx + Math.max(tw(name), tw(sub)) + 6, h = 26;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, argb(id, "bg", 0xB0101114), 0x00000000);
        if (icon) drawItem.invoke(ctx, wIcon, 5, 5);
        text(name, tx, 4, 0xFFFFFF, b(id, "shadow", true));
        text(sub, tx, 14, wName == null ? 0x6FA8FF : wSubCol, b(id, "shadow", true));
        end();
    }

    // ------------------------------------------------------------------ Cooldowns: items on cooldown, seconds left
    private static Field cdMap, cdTick; private static Method cdGroup, cdEnd;
    private static final List<Object[]> cdShown = new ArrayList<>();
    private static void cooldowns(String id, Object player) throws Exception {
        Object inv = inventory.invoke(player);
        if (cooldowns == null) { cooldowns = Refl.method(player, "method_7357"); cdProgress = cooldowns.getReturnType().getMethod("method_7905", c(client.getClass().getClassLoader(), "class_1799"), float.class); }
        Object mgr = cooldowns.invoke(player);
        if (cdMap == null) {
            cdMap = mgr.getClass().getDeclaredField("field_8024"); cdMap.setAccessible(true);
            cdTick = mgr.getClass().getDeclaredField("field_8025"); cdTick.setAccessible(true);
            cdGroup = mgr.getClass().getMethod("method_62836", c(client.getClass().getClassLoader(), "class_1799"));
            Class<?> entry = c(client.getClass().getClassLoader(), "class_1796$class_1797");
            cdEnd = entry.getDeclaredMethod("comp_3084"); cdEnd.setAccessible(true);
        }
        cdShown.clear();
        java.util.Map<?, ?> map = (java.util.Map<?, ?>) cdMap.get(mgr);
        if (!map.isEmpty()) {
            int tick = cdTick.getInt(mgr);
            java.util.HashSet<Object> seen = new java.util.HashSet<>();
            for (int slot : new int[] { 0, 1, 2, 3, 4, 5, 6, 7, 8, 40 }) {
                Object st = invGet.invoke(inv, slot);
                if ((Boolean) isEmpty.invoke(st)) continue;
                float k = (Float) cdProgress.invoke(mgr, st, 0f);
                if (k <= 0) continue;
                Object g = cdGroup.invoke(mgr, st);
                if (!seen.add(g)) continue;
                Object e = map.get(g);
                float secs = e == null ? 0 : Math.max(0, ((Integer) cdEnd.invoke(e) - tick) / 20f);
                cdShown.add(new Object[] { st, k, secs });
            }
        }
        if (cdShown.isEmpty()) { if (editing) placeholder(id, "Cooldowns", 60, 22); return; }
        int cw = 30, w = cdShown.size() * cw + 2, h = 30;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, argb(id, "bg", 0x9A101114), 0x00000000);
        for (int i = 0; i < cdShown.size(); i++) {
            Object[] c = cdShown.get(i);
            int x = 1 + i * cw + 7;
            drawItem.invoke(ctx, c[0], x, 3);
            float k = (Float) c[1];
            fillOn(ctx, x, 20, x + 16, 22, 0x55000000);
            fillOn(ctx, x, 20, x + Math.round(16 * k), 22, 0xFFE8EAED);
            String t = String.format("%.1f", (Float) c[2]);
            text(t, x + 8 - tw(t) / 2, 22, 0xFFFFFF, true);
        }
        end();
    }

    // ------------------------------------------------------------------ Item Tracker: +3 Oak Log / -1 Ender Pearl
    private static final java.util.HashMap<Object, Integer> trackPrev = new java.util.HashMap<>();
    private static final List<Object[]> trackEvents = new ArrayList<>();   // {stack, delta, name, time}
    private static long trackAt; private static Object trackPlayer;
    private static void tracker(String id, Object player) throws Exception {
        long now = System.currentTimeMillis();
        if (now - trackAt >= 250) {
            trackAt = now;
            if (stackItem == null) stackItem = c(client.getClass().getClassLoader(), "class_1799").getMethod("method_7909");
            Object inv = inventory.invoke(player);
            java.util.HashMap<Object, Integer> cur = new java.util.HashMap<>();
            java.util.HashMap<Object, Object> icons = new java.util.HashMap<>();
            int size = (Integer) invSize.invoke(inv);
            for (int i = 0; i < size; i++) {
                Object st = invGet.invoke(inv, i);
                if ((Boolean) isEmpty.invoke(st)) continue;
                Object it = stackItem.invoke(st);
                cur.merge(it, (Integer) count.invoke(st), Integer::sum);
                icons.putIfAbsent(it, st);
            }
            if (player == trackPlayer) {   // a new player object (join, respawn) only sets the baseline
                java.util.HashSet<Object> all = new java.util.HashSet<>(cur.keySet()); all.addAll(trackPrev.keySet());
                for (Object it : all) {
                    int d = cur.getOrDefault(it, 0) - trackPrev.getOrDefault(it, 0);
                    if (d == 0) continue;
                    Object[] ev = null;
                    for (Object[] e : trackEvents) if (e[4] == it && now - (Long) e[3] < 1500 && Integer.signum((Integer) e[1]) == Integer.signum(d)) ev = e;
                    if (ev != null) { ev[1] = (Integer) ev[1] + d; ev[3] = now; }
                    else {
                        Object icon = icons.get(it);
                        if (icon == null) icon = stackOf != null ? stackOf.newInstance(it) : null;
                        if (icon == null) { ClassLoader cl = client.getClass().getClassLoader(); stackOf = c(cl, "class_1799").getConstructor(c(cl, "class_1935")); icon = stackOf.newInstance(it); }
                        String nm = (String) getString.invoke(Refl.method(icon, "method_7964").invoke(icon));
                        trackEvents.add(0, new Object[] { icon, d, nm, now, it });
                    }
                }
            }
            trackPrev.clear(); trackPrev.putAll(cur); trackPlayer = player;
            trackEvents.removeIf(e -> now - (Long) e[3] > 3500 || (Integer) e[1] == 0);
            while (trackEvents.size() > 6) trackEvents.remove(trackEvents.size() - 1);
        }
        if (trackEvents.isEmpty()) { if (editing) placeholder(id, "+3 Oak Log", 70, 16); return; }
        int w = 0;
        for (Object[] e : trackEvents) w = Math.max(w, 20 + tw(((Integer) e[1] > 0 ? "+" : "") + e[1] + " " + e[2]) + 4);
        int h = trackEvents.size() * 17;
        float[] p = place(id, w, h);
        begin(p);
        for (int i = 0; i < trackEvents.size(); i++) {
            Object[] e = trackEvents.get(i);
            long age = now - (Long) e[3];
            int a = age < 3000 ? 255 : (int) Math.max(0, 255 - (age - 3000) * 255 / 500);
            if (a < 8) continue;
            int d = (Integer) e[1], y = i * 17;
            fillOn(ctx, 0, y, w, y + 16, (Math.min(a, 0x90) << 24) | 0x101114);
            drawItem.invoke(ctx, e[0], 1, y);
            text((d > 0 ? "+" : "") + d + " " + e[2], 20, y + 4, d > 0 ? 0x55FF7F : 0xFF6B6B, true);
        }
        end();
    }

    // ------------------------------------------------------------------ Hypixel Bed Wars overlay (sidebar parsed twice a second)
    private static long bwAt; private static String bwEvent; private static final List<String[]> bwTeams = new ArrayList<>();   // {letter, status, you}
    private static final java.util.regex.Pattern BW_TEAM = java.util.regex.Pattern.compile("^([RBGYAWPS]) [A-Za-z]+: (\\S+)(.*)$");
    private static void bedwars(String id) throws Exception {
        long now = System.currentTimeMillis();
        if (!editing && !Fx.hypixel()) return;
        if (now - bwAt > 500) {
            bwAt = now; bwTeams.clear(); bwEvent = null;
            Object w = fWorld.get(client);
            Object sb = w == null ? null : Refl.method(w, "method_8428").invoke(w);
            ClassLoader cl = client.getClass().getClassLoader();
            Object obj = sb == null ? null : Refl.method(sb, "method_1189", c(cl, "class_8646")).invoke(sb, c(cl, "class_8646").getEnumConstants()[1]);
            if (obj != null && ((String) getString.invoke(Refl.method(obj, "method_1114").invoke(obj))).toUpperCase().contains("BED WARS")) {
                Method team = Refl.method(sb, "method_1164", String.class), deco = c(cl, "class_268").getMethod("method_1142", c(cl, "class_270"), c(cl, "class_2561"));
                List<Object> entries = new ArrayList<>((java.util.Collection<?>) Refl.method(sb, "method_1184", c(cl, "class_266")).invoke(sb, obj));
                entries.sort((a, b2) -> { try { return Integer.compare((Integer) Refl.method(b2, "comp_2128").invoke(b2), (Integer) Refl.method(a, "comp_2128").invoke(a)); } catch (Exception ex) { return 0; } });
                for (Object e : entries) {
                    String owner = (String) Refl.method(e, "comp_2127").invoke(e);
                    Object disp = Refl.method(e, "comp_2129").invoke(e);
                    if (disp == null) disp = c(cl, "class_2561").getMethod("method_43470", String.class).invoke(null, owner);
                    String line = ((String) getString.invoke(deco.invoke(null, team.invoke(sb, owner), disp))).replaceAll("\u00A7.", "").trim();
                    java.util.regex.Matcher m = BW_TEAM.matcher(line);
                    if (m.matches()) bwTeams.add(new String[] { m.group(1), m.group(2), m.group(3).contains("YOU") ? "1" : "" });
                    else if (bwEvent == null && line.contains(" in ") && line.matches(".*\\d+:\\d\\d.*")) bwEvent = line;
                }
            }
        }
        List<String[]> teams = bwTeams;
        String ev = bwEvent;
        if (teams.isEmpty()) {
            if (!editing) return;
            teams = List.of(new String[] { "R", "\u2714", "1" }, new String[] { "B", "\u2714", "" }, new String[] { "G", "2", "" }, new String[] { "Y", "\u2716", "" });
            ev = "Diamond II in 4:12";
        }
        int chip = 26, w = Math.max(teams.size() * chip + 8, ev == null ? 0 : tw(ev) + 10), h = ev == null ? 22 : 33;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, argb(id, "bg", 0xB0101114), 0x00000000);
        int y = 4;
        if (ev != null) { text(ev, 5, y, 0xC8CCD4, true); y += 11; }
        for (int i = 0; i < teams.size(); i++) {
            String[] t = teams.get(i);
            int x = 4 + i * chip, col = switch (t[0]) { case "R" -> 0xFF5555; case "B" -> 0x5577FF; case "G" -> 0x55FF55; case "Y" -> 0xFFFF55; case "A" -> 0x55FFFF; case "W" -> 0xFFFFFF; case "P" -> 0xFF77D0; default -> 0xAAAAAA; };
            boolean out = t[1].equals("\u2716");
            if (!t[2].isEmpty()) fillOn(ctx, x - 1, y - 2, x + chip - 3, y + 10, 0x30FFFFFF);
            text(t[0], x + 1, y, out ? 0x555555 : col, true);
            text(t[1], x + 9, y, t[1].equals("\u2714") ? 0x7FD6A0 : out ? 0xF0A070 : 0xFFD23C, true);
        }
        end();
    }

    static final long STARTED = System.currentTimeMillis();
    private static Method biomeAt, entryKey, idPath, posCtor;
    private static String biome(Object player) {
        try {
            Object w = fWorld.get(client);
            if (biomeAt == null) {
                ClassLoader cl = client.getClass().getClassLoader();
                biomeAt = Class.forName("net.minecraft.class_4538", false, cl).getMethod("method_23753", Class.forName("net.minecraft.class_2338", false, cl));
                entryKey = Class.forName("net.minecraft.class_6880", false, cl).getMethod("method_40230");
                idPath = Class.forName("net.minecraft.class_2960", false, cl).getMethod("method_12832");
            }
            Object pos = Class.forName("net.minecraft.class_2338", false, client.getClass().getClassLoader()).getConstructor(int.class, int.class, int.class)
                    .newInstance((int) Math.floor((Double) getX.invoke(player)), (int) Math.floor((Double) getY.invoke(player)), (int) Math.floor((Double) getZ.invoke(player)));
            java.util.Optional<?> k = (java.util.Optional<?>) entryKey.invoke(biomeAt.invoke(w, pos));
            if (k.isEmpty()) return "Biome ?";
            Object id = Refl.method(k.get(), "method_29177").invoke(k.get());
            String path = (String) idPath.invoke(id);
            StringBuilder b = new StringBuilder();
            for (String part : path.split("_")) if (!part.isEmpty()) b.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1)).append(' ');
            return b.toString().trim();
        } catch (Throwable t) { return "Biome ?"; }
    }

    // Item counters: the first stack found is the icon (a potion keeps its colour), the number is every one you carry.
    static final java.util.Map<String, String[]> COUNT = java.util.Map.ofEntries(
            java.util.Map.entry("pots", new String[] { "splash_potion" }),
            java.util.Map.entry("gapples", new String[] { "golden_apple" }),
            java.util.Map.entry("pearls", new String[] { "ender_pearl" }),
            java.util.Map.entry("arrows", new String[] { "arrow" }),
            java.util.Map.entry("crystals", new String[] { "end_crystal" }),
            java.util.Map.entry("webs", new String[] { "cobweb" }),
            java.util.Map.entry("xp", new String[] { "experience_bottle" }),
            java.util.Map.entry("wind", new String[] { "wind_charge" }),
            java.util.Map.entry("anchors", new String[] { "respawn_anchor" }),
            java.util.Map.entry("glow", new String[] { "glowstone" }),
            java.util.Map.entry("obby", new String[] { "obsidian" }));
    private static Method stackItem, cooldowns, cdProgress;
    private static void counter(String id, Object player) throws Exception {
        Object icon = null;
        int n = 0;
        String want = COUNT.get(id)[0];
        Snap sn = snap(player);
        for (var e : sn.n.entrySet()) {
            String item = e.getKey();
            if (item.endsWith(want) || item.endsWith(want + "s") || (id.equals("arrows") && item.contains("arrow")) || (id.equals("gapples") && item.contains("golden_apple"))) { n += e.getValue(); if (icon == null) icon = sn.first.get(item); }
        }
        if (n == 0 && !editing && tileAt == null && !b(id, "showZero", false)) return;
        if (icon == null) icon = Modules.stackOf(Modules.ITEMS.get(id));   // none carried: still say what it counts
        String t = (editing || tileAt != null) && n == 0 ? "x16" : "x" + n;
        float cd = 0;
        if (icon != null) {   // item cooldown (pearl, wind charge, chorus...), as a bar under the number
            if (cooldowns == null) { cooldowns = Refl.method(player, "method_7357"); cdProgress = cooldowns.getReturnType().getMethod("method_7905", icon.getClass(), float.class); }
            cd = (Float) cdProgress.invoke(cooldowns.invoke(player), icon, 0f);
        }
        int w = 18 + tw(t) + 2, h = 16;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, argb(id, "bg", 0x00000000), 0x00000000);
        if (icon != null) drawItem.invoke(ctx, icon, 0, 0);
        text(t, 18, 4, n == 0 ? 0xF0A070 : argb(id, "color", 0xFFFFFF) & 0xFFFFFF, b(id, "shadow", true));
        if (cd > 0) { fillOn(ctx, 18, 14, w - 1, 15, 0x66000000); fillOn(ctx, 18, 14, 18 + Math.round((w - 19) * cd), 15, 0xFFE8EAED); }
        end();
    }

    // Target HUD: the player you fight, their health, the gap to yours, and how far away they are.
    private static void target(String id, Object player) throws Exception {
        Object opp = Fight.currentOpponent();
        if (opp == null && !editing) return;
        String name = opp == null ? "Opponent" : Fight.name(opp);
        float hp = opp == null ? 14 : (Float) Fight.health.invoke(opp) + (Float) Fight.absorption.invoke(opp), max = opp == null ? 20 : (Float) Fight.maxHealth.invoke(opp);
        float mine = (Float) Fight.health.invoke(player) + (Float) Fight.absorption.invoke(player);
        double dist = opp == null ? 3.1 : Fight.dist(player, opp);
        int w = 120, h = 34;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, argb(id, "bg", 0xB0101114), 0x00000000);
        boolean sh = b(id, "shadow", true);
        int pop = opp == null ? (editing ? 2 : 0) : Fight.pops(opp);
        text(name, 5, 4, 0xFFFFFF, sh);
        if (pop > 0) { String pt = pop + " pop" + (pop == 1 ? "" : "s"); text(pt, 5 + tw(name) + 5, 4, 0xFFD23C, sh); }
        String d = String.format("%.1fm", dist);
        text(d, w - 5 - tw(d), 4, 0xA8ADBB, sh);
        float k = Math.max(0, Math.min(1, hp / Math.max(1, max)));
        fillOn(ctx, 5, 16, w - 5, 21, 0x55000000);
        int col = k > 0.6f ? 0xFF7FD6A0 : k > 0.3f ? 0xFFFFD23C : 0xFFF0A070;
        fillOn(ctx, 5, 16, 5 + Math.round((w - 10) * k), 21, col);
        String hpT = String.format("%.1f \u2764", hp / 2);
        text(hpT, 5, 24, col & 0xFFFFFF, sh);
        float gap = (mine - hp) / 2;
        String g = Math.abs(gap) < 0.25f ? "Even" : (gap > 0 ? "+" : "") + String.format("%.1f", gap) + " \u2764";
        text(g, w - 5 - tw(g), 24, gap >= 0 ? 0x7FD6A0 : 0xF0A070, sh);
        end();
    }

    // Minimap: placed like any module; Minimap draws the map, its marks and the coordinates in the module's space.
    private static void minimap(String id, Object player) throws Exception {
        if (Minimap.off()) { if (editing) placeholder(id, "Minimap", 60, 60); return; }
        float[] sz = Minimap.box(), p = place(id, sz[0], sz[1]);
        begin(p);
        try { Minimap.draw(ctx, player, p[2]); } finally { end(); }
    }

    // Compass: a strip of headings that slides as you turn.
    private static void compass(String id, Object player) throws Exception {
        float yaw = (((Float) getYaw.invoke(player) % 360) + 360) % 360, w = 160, h = 14;
        float[] p = place(id, (int) w, (int) h);
        begin(p);
        panel(id, 0, 0, (int) w, (int) h, argb(id, "bg", 0x6F000000), 0x00000000);
        String[] marks = { "S", "SW", "W", "NW", "N", "NE", "E", "SE" };
        for (int i = 0; i < 8; i++) {
            float deg = i * 45, rel = ((deg - yaw + 540) % 360) - 180, x = w / 2 + rel * 1.2f;
            if (x < 6 || x > w - 6) continue;
            String m = marks[i];
            text(m, Math.round(x - tw(m) / 2f), 3, m.length() == 1 ? (m.equals("N") ? 0xE8C38A : 0xFFFFFF) : 0xA8ADBB, true);
        }
        fillOn(ctx, (int) (w / 2), 11, (int) (w / 2) + 1, 14, 0xFFE8EAED);
        end();
    }

    // Low health: the screen edges pulse red and a warning shows (it's never in the way when you're healthy).
    private static void lowHp(String id, Object player) throws Exception {
        float hp = (Float) Fight.health.invoke(player);
        if (hp > f(id, "below", 6) && !editing) return;
        float t = (System.currentTimeMillis() % 100000) / 1000f, pulse = 0.5f + 0.5f * (float) Math.sin(t * 6);
        int depth = Math.max(8, Math.min(W, H) / 10);
        for (int i = 0; i < 8; i++) {
            int a = Math.round(90 * pulse * (1 - i / 8f)), c = (a << 24) | 0xFF1020, d0 = depth * i / 8, d1 = depth * (i + 1) / 8;
            fillOn(ctx, 0, d0, W, d1, c); fillOn(ctx, 0, H - d1, W, H - d0, c);
            fillOn(ctx, d0, depth, d1, H - depth, c); fillOn(ctx, W - d1, depth, W - d0, H - depth, c);
        }
        String s = "LOW HP  " + String.format("%.1f", hp / 2) + " \u2764";
        float[] p = place(id, tw(s) + 10, 14);
        begin(p);
        text(s, 5, 3, 0xF0A070, true);
        end();
    }
    // Combat Timers: their shield (5 s after your axe hit), your shield cooldown, mace fall bonus while you drop.
    private static java.lang.reflect.Field fallDist;
    private static void timers(Object player, List<String> out) throws Exception {
        if (editing) { out.add("Their shield 3.2s"); out.add("Mace +11"); return; }
        long since = System.currentTimeMillis() - Fight.shieldBrokeAt;
        if (since < 5000) out.add(String.format("Their shield %.1fs", (5000 - since) / 1000.0));
        Object off = Refl.method(player, "method_6079").invoke(player);
        if (String.valueOf(stackItemOf(off)).endsWith("shield")) {
            if (cooldowns == null) { cooldowns = Refl.method(player, "method_7357"); cdProgress = cooldowns.getReturnType().getMethod("method_7905", off.getClass(), float.class); }
            float cd = (Float) cdProgress.invoke(cooldowns.invoke(player), off, 0f);
            if (cd > 0) out.add(String.format("Your shield %.1fs", cd * 5));
        }
        Object main = Refl.method(player, "method_6047").invoke(player);
        if (String.valueOf(stackItemOf(main)).endsWith("mace")) {
            if (fallDist == null) { fallDist = Refl.field(player, "field_6017"); }
            double f = ((Number) fallDist.get(player)).doubleValue();
            if (f > 1.5) {   // the mace's smash bonus: +4 per block for the first 3, +2 for the next 5, +1 after
                double bonus = 4 * Math.min(f, 3) + 2 * Math.max(0, Math.min(f, 8) - 3) + Math.max(0, f - 8);
                out.add(String.format("Mace +%d", Math.round(bonus)));
            }
        }
    }
    private static Object stackItemOf(Object st) throws Exception {
        if (stackItem == null) stackItem = Class.forName("net.minecraft.class_1799", false, client.getClass().getClassLoader()).getMethod("method_7909");
        return st == null ? null : stackItem.invoke(st);
    }

    // Death recap, built once at death (Fight.tick): killer and weapon, armour left, unused pearls/totems/gapples.
    static String[] recap(Object me, Object opp) {
        try {
            Object killer = opp;
            if (killer == null) try { killer = Refl.method(me, "method_6065").invoke(me); } catch (Throwable ignored) {}   // getAttacker
            String who = killer == null ? "Killed" : "Killed by " + Fight.name(killer);
            if (killer != null) try { Object st = Refl.method(killer, "method_6047").invoke(killer); if (!(Boolean) isEmpty.invoke(st)) { Object nm = Refl.method(st, "method_7964").invoke(st); who += " (" + Refl.method(nm, "getString").invoke(nm) + ")"; } } catch (Throwable ignored) {}
            int arm = armourPct(me), pearls = count(me, "ender_pearl"), totems = count(me, "totem_of_undying"), gaps = count(me, "golden_apple");
            StringBuilder un = new StringBuilder();
            if (pearls > 0) un.append(pearls).append(pearls == 1 ? " pearl" : " pearls");
            if (totems > 0) un.append(un.length() > 0 ? ", " : "").append(totems).append(totems == 1 ? " totem" : " totems");
            if (gaps > 0) un.append(un.length() > 0 ? ", " : "").append(gaps).append(gaps == 1 ? " gapple" : " gapples");
            int gods = count(me, "enchanted_golden_apple");
            if (gods > 0) un.append(un.length() > 0 ? ", " : "").append(gods).append(gods == 1 ? " god apple" : " god apples");
            return new String[] { who, (arm >= 0 ? "Armour left " + arm + "%" : "No armour") + (un.length() > 0 ? "  \u00B7  Unused: " + un : ""), "Death waypoint saved (N to see it)" };
        } catch (Throwable t) { return null; }
    }

    // Loadout check (out of a fight): what the detected kit is short of. Targets per kit; any can be set as loadout.<item id>=N.
    private static final java.util.Map<String, String[][]> KIT_NEEDS = java.util.Map.of(
            "crystal", new String[][] { { "totem_of_undying", "1", "totem" }, { "end_crystal", "16", "crystals" }, { "obsidian", "16", "obsidian" }, { "ender_pearl", "4", "pearls" } },
            "smp", new String[][] { { "totem_of_undying", "1", "totem" }, { "ender_pearl", "4", "pearls" }, { "golden_apple", "4", "gapples" } },
            "mace", new String[][] { { "wind_charge", "8", "wind charges" }, { "ender_pearl", "4", "pearls" }, { "totem_of_undying", "1", "totem" } },
            "uhc", new String[][] { { "golden_apple", "4", "gapples" }, { "arrow", "16", "arrows" } },
            "sword", new String[][] { { "golden_apple", "2", "gapples" } }, "axe", new String[][] { { "golden_apple", "2", "gapples" } });
    private static long loadoutAt; private static final List<String> loadoutLines = new ArrayList<>();
    private static void loadout(Object player, List<String> out) throws Exception {
        if (editing) { out.add("Short: 2 / 4 pearls, 0 / 1 totem"); out.add("Boots 12%"); return; }
        if (Fight.currentOpponent() != null) return;   // never during a fight
        long now = System.currentTimeMillis();
        if (now - loadoutAt > 1000) {   // inventory scan once a second
            loadoutAt = now; loadoutLines.clear();
            StringBuilder sb = new StringBuilder();
            for (String[] n : KIT_NEEDS.getOrDefault(Kits.detect(player), new String[0][])) {
                int want = (int) f("loadout", n[0], Integer.parseInt(n[1])), have = count(player, n[0]);
                if (want > 0 && have < want) sb.append(sb.length() > 0 ? ", " : "").append(have).append(" / ").append(want).append(' ').append(n[2]);
            }
            if (sb.length() > 0) loadoutLines.add("Short: " + sb);
            String low = lowArmor(player);
            if (low != null) loadoutLines.add(low);
        }
        out.addAll(loadoutLines);
    }

    // Ride HUD: speed (blocks/s from the vehicle's velocity), heading of travel, and the rail or block under it.
    private static void ride(Object player, List<String> out) throws Exception {
        Object v = Refl.method(player, "method_5854").invoke(player);   // getVehicle
        if (v == null) { if (editing) { out.add("Minecart  \u00B7  8.0 b/s  \u00B7  North"); out.add("On powered_rail"); } return; }
        Object vel = Refl.method(v, "method_18798").invoke(v);   // getVelocity (blocks per tick)
        double vx = (Double) Refl.field(vel, "field_1352").get(vel), vz = (Double) Refl.field(vel, "field_1350").get(vel), sp = Math.hypot(vx, vz) * 20;
        String kind = String.valueOf(Refl.method(v, "method_5864").invoke(v));   // getType: entity.minecraft.minecart
        kind = kind.substring(kind.lastIndexOf('.') + 1).replace('_', ' ');
        String dir = sp < 0.05 ? "Stopped" : new String[] { "South", "West", "North", "East" }[(int) Math.floorMod(Math.round(Math.toDegrees(Math.atan2(-vx, vz)) / 90.0), 4L)];
        out.add(Character.toUpperCase(kind.charAt(0)) + kind.substring(1) + String.format("  \u00B7  %.1f b/s  \u00B7  ", sp) + dir);
        Object pos = Refl.method(v, "method_24515").invoke(v), w = fWorld.get(client);   // getBlockPos
        Object st = Refl.method(w, "method_8320", Class.forName("net.minecraft.class_2338", false, client.getClass().getClassLoader())).invoke(w, pos);   // getBlockState(BlockPos)
        String blk = String.valueOf(Refl.method(st, "method_26204").invoke(st));   // getBlock: Block{minecraft:rail}
        if (blk.contains("rail")) out.add("On " + blk.substring(blk.indexOf(':') + 1).replace("}", ""));
    }

    // One inventory scan per 100 ms shared by every counter module (totems, pots, pearls, webs...): each used to walk all
    // 41 slots through reflection every frame (~4 us per module, bench 2026-12-06).
    private static final class Snap { final java.util.LinkedHashMap<String, Integer> n = new java.util.LinkedHashMap<>(); final java.util.HashMap<String, Object> first = new java.util.HashMap<>(); }
    private static volatile Snap snap; private static long snapAt; private static Object snapOf;
    /** "minecraft:shield", or "" for an empty stack. */
    static String itemId(Object st) throws Exception {
        if ((Boolean) isEmpty.invoke(st)) return "";
        if (stackItem == null) stackItem = Class.forName("net.minecraft.class_1799", false, client.getClass().getClassLoader()).getMethod("method_7909");
        return String.valueOf(stackItem.invoke(st));
    }
    private static Snap snap(Object player) throws Exception {
        long now = System.nanoTime();
        Snap sn = snap;
        if (sn != null && snapOf == player && now - snapAt < 100_000_000L) return sn;
        if (stackItem == null) stackItem = Class.forName("net.minecraft.class_1799", false, client.getClass().getClassLoader()).getMethod("method_7909");
        sn = new Snap();
        Object inv = inventory.invoke(player);
        int size = (Integer) invSize.invoke(inv);
        for (int i = 0; i < size; i++) {
            Object st = invGet.invoke(inv, i);
            if ((Boolean) isEmpty.invoke(st)) continue;
            String it = String.valueOf(stackItem.invoke(st));
            sn.n.merge(it, (Integer) count.invoke(st), Integer::sum);
            sn.first.putIfAbsent(it, st);
        }
        snap = sn; snapAt = now; snapOf = player;
        return sn;
    }
    static int count(Object player, String want) throws Exception {
        int n = 0;
        for (var e : snap(player).n.entrySet()) { String it = e.getKey(); if (it.equals(want) || it.endsWith(":" + want)) n += e.getValue(); }   // exact id: golden_apple is not enchanted_golden_apple
        return n;
    }
    static int armourPct(Object player) throws Exception {
        int min = -1;
        for (Object slot : new Object[] { head, chest, legs, feet }) {
            Object st = equipped.invoke(player, slot);
            if ((Boolean) isEmpty.invoke(st) || !(Boolean) damageable.invoke(st)) continue;
            int max = (Integer) maxDamage.invoke(st), pct = max > 0 ? (max - (Integer) damage.invoke(st)) * 100 / max : 100;
            min = min < 0 ? pct : Math.min(min, pct);
        }
        return min;
    }

    private static String lowArmor(Object player) throws Exception {
        String[] names = { "Helmet", "Chestplate", "Leggings", "Boots" };
        Object[] slots = { head, chest, legs, feet };
        for (int i = 0; i < 4; i++) {
            Object st = equipped.invoke(player, slots[i]);
            if ((Boolean) isEmpty.invoke(st) || !(Boolean) damageable.invoke(st)) continue;
            int max = (Integer) maxDamage.invoke(st), left = max - (Integer) damage.invoke(st);
            if (max > 0 && left * 100 / max < f("lowarmor", "below", 15)) return names[i] + " " + (left * 100 / max) + "%";
        }
        return null;
    }

    // Toggle Sprint keeps the sprint key held while the module is on (not while frozen by troll week, not in menus);
    // Fullbright raises gamma past the slider's limit and puts the old value back when switched off.
    private static Object gammaOpt; private static java.lang.reflect.Field gammaVal; private static boolean bright, fovBack;
    private static Method setPressed; private static Object sprintKey;
    private static boolean sprintingNow() { try { Object pl = fPlayer.get(client); return pl != null && (Boolean) Refl.method(pl, "method_5624").invoke(pl); } catch (Throwable t) { return false; } }
    /** Client tick: what has to go on while the HUD is hidden (F1) and does not draw. */
    static void tick() throws Exception { if (ready && !failed && fWorld.get(client) != null) { toggles(); Waypoints.tick(); Tweaks.time(); } }
    private static void toggles() {
        try {
            if (b("sprint", "on", false) && fWorld.get(client) != null) {
                if (sprintKey == null) { sprintKey = Refl.field(options, "field_1867").get(options); setPressed = Refl.method(sprintKey, "method_23481", boolean.class); }
                Object screen = Refl.field(client, "field_1755").get(client);
                if (screen == null) setPressed.invoke(sprintKey, true);
            }
            boolean fb = b("fullbright", "on", false);
            if (gammaOpt == null) { gammaOpt = Refl.method(options, "method_42473").invoke(options); gammaVal = gammaOpt.getClass().getDeclaredField("field_37868"); gammaVal.setAccessible(true); }
            float kept = f("gamma", "before", -1);   // options.txt cannot hold 15 and drops the line, so the player's own value is kept here
            if (fb && !bright) { if (kept < 0) { put("gamma", "before", gammaVal.get(gammaOpt)); save(); } gammaVal.set(gammaOpt, 15.0); bright = true; }
            else if (!fb && (bright || kept >= 0)) { gammaVal.set(gammaOpt, kept < 0 ? 0.5 : (double) kept); bright = false; if (kept >= 0) { put("gamma", "before", -1); save(); } }
            if (!fovBack && !cfg.isEmpty()) {   // FOV Changer above 110: the game reads it back as 70
                fovBack = true;
                int want = (int) f("fov", "want", -1);
                if (want > 110 && Fx.optInt(Fx.FOV, 70) == 70) Fx.setOptInt(Fx.FOV, want);
            }
        } catch (Throwable t) { System.out.println("[Orbit] toggles: " + t); }
        motionBlur();
    }
    // Motion Blur module: the post effect orbit:motion_blur (in Orbit Effects.zip, written by the launcher each launch)
    // mixes every frame with the one before through a persistent target. It goes through the game's own post-effect
    // slot, so vanilla effects (spectating a creeper or spider) win and are never replaced.
    private static Object mbId, mbRenderer; private static Method mbSet, mbClear, mbGet; private static boolean mbFailed, mbWanted;
    private static void motionBlur() {
        boolean want = b("motionblur", "on", false);
        if (want != mbWanted) { mbWanted = want; mbFailed = false; }
        if (mbFailed || (!want && mbId == null)) return;
        try {
            if (mbId == null) {
                mbRenderer = Refl.field(client, "field_1773").get(client);
                Class<?> gr = mbRenderer.getClass(), idc = Class.forName("net.minecraft.class_2960", false, gr.getClassLoader());
                mbId = idc.getMethod("method_60655", String.class, String.class).invoke(null, "orbit", "motion_blur");
                mbSet = gr.getDeclaredMethod("method_62904", idc); mbSet.setAccessible(true);
                mbClear = gr.getMethod("method_62905"); mbGet = gr.getMethod("method_62906");
            }
            Object cur = mbGet.invoke(mbRenderer);
            if (want && cur == null) {
                mbSet.invoke(mbRenderer, mbId);   // the game loads it on its next frame (missing pack = vanilla logs it, nothing breaks)
                System.out.println("[Orbit] motion blur on");
            } else if (!want && mbId.equals(cur)) mbClear.invoke(mbRenderer);
        } catch (Throwable t) { mbFailed = true; System.out.println("[Orbit] motion blur off: " + t); }
    }
    // Zoom: hold C (Zoom module on). Shows the zoom level while held; scroll is left to the hotbar.
    static volatile boolean zooming;
    private static Object fovOption;
    private static Integer fovBefore;
    private static Method optSet, optGet;
    static void zoomKey(boolean down) {
        try {
            if (down && !b("zoom", "on", false)) return;
            if (fovOption == null) {
                fovOption = Refl.method(options, "method_41808").invoke(options);
                optGet = Refl.method(fovOption, "method_41753"); optSet = Refl.method(fovOption, "method_41748", Object.class);
            }
            if (down && !zooming) { fovBefore = (Integer) optGet.invoke(fovOption); optSet.invoke(fovOption, 30); zooming = true; }
            else if (!down && zooming) { zooming = false; if (fovBefore != null) { java.lang.reflect.Field val = fovOption.getClass().getDeclaredField("field_37868"); val.setAccessible(true); val.set(fovOption, fovBefore); }   /* written straight in: the setter refuses more than 110 */ }
        } catch (Throwable t) { System.out.println("[Orbit] zoom off: " + t); }
    }
    // Lyrics: no box, just the words. The line being sung is big and white, the next one smaller and grey (below, above or
    // hidden), long lines wrap instead of cutting off, and a new line slides up into place.
    private static String lyricLast = ""; private static long lyricAt;
    private static void lyricsHud(String id) throws Exception {
        String[] nn = Music.nowNext();
        String cur = nn[0], next = nn[1];
        if (cur.isEmpty() && editing) { cur = "The words show up here"; next = "and the next line here"; }
        if (cur.isEmpty()) return;
        if (!cur.equals(lyricLast)) { lyricLast = cur; lyricAt = System.currentTimeMillis(); }
        String where = s(id, "next", "below"), align = s(id, "align", "center");
        float big = Math.max(1, Math.min(2.5f, f(id, "big", 1.3f)));
        int maxW = (int) Math.max(120, f(id, "width", 240));
        List<String> a = wrapText(cur, (int) (maxW / big)), b = where.equals("off") || next.isEmpty() ? List.of() : wrapText(next, maxW);
        float w = 0; for (String t : a) w = Math.max(w, tw(t) * big); for (String t : b) w = Math.max(w, tw(t));
        float hA = a.size() * 10 * big, hB = b.size() * 10, gap = b.isEmpty() ? 0 : 3;
        float[] p = place(id, w, hA + gap + hB);
        begin(p);
        float slide = Math.max(0, 1 - (System.currentTimeMillis() - lyricAt) / 160f) * 5;
        float yA = where.equals("above") ? hB + gap : 0, yB = where.equals("above") ? 0 : hA + gap;
        for (int i = 0; i < b.size(); i++) { String t = b.get(i); text(t, (int) alignX(align, w, tw(t)), (int) (yB + i * 10), 0x9AA0AA, true); }
        try {
            hPush.invokeExact(mat); hTranslate.invokeExact(mat, 0f, yA + slide); hScale.invokeExact(mat, big, big);
            for (int i = 0; i < a.size(); i++) { String t = a.get(i); text(t, (int) (alignX(align, w, tw(t) * big) / big), i * 10, 0xFFFFFF, true); }
            hPop.invokeExact(mat);
        } catch (Throwable t) { throw wrap(t); }
        end();
    }
    private static float alignX(String align, float w, float lw) { return align.equals("left") ? 0 : align.equals("right") ? w - lw : (w - lw) / 2; }
    private static List<String> wrapText(String s, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String t = line.length() == 0 ? word : line + " " + word;
            if (tw(t) > max && line.length() > 0) { out.add(line.toString()); line = new StringBuilder(word); } else line = new StringBuilder(t);
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    private static void zoomHud(String id) throws Exception {
        if (!zooming && !editing) return;
        String s = "Zoom 4x";
        float[] p = place(id, tw(s) + 10, 13);
        begin(p);
        panel(id, 0, 0, tw(s) + 10, 13, argb(id, "bg", 0x6F000000), 0x00000000);
        text(s, 5, 3, 0xFFFFFF, true);
        end();
    }

    private static String facing(float yaw) {
        float y = ((yaw % 360) + 360) % 360;
        String[] n = {"South (+Z)", "West (-X)", "North (-Z)", "East (+X)"};
        return n[Math.round(y / 90f) % 4];
    }

    // Speed: horizontal blocks per second, smoothed over the last 0.5 s.
    private static double speed, lastX = Double.NaN, lastZ, speedSum;
    private static long speedAt;
    private static final ArrayDeque<double[]> samples = new ArrayDeque<>();

    private static void trackSpeed(Object player) throws Exception {
        if (!b("speed", "on", false) && !b("position", "on", false) && !Ai.isOn()) return;
        long t = System.nanoTime();
        if (t - speedAt < 20_000_000L) return;   // one sample per 20 ms: at 2000 FPS the window held ~1000 samples, summed every frame
        if (t - speedAt > 200_000_000L) { lastX = Double.NaN; samples.clear(); speedSum = 0; }   // after a pause: no jump from the old spot
        speedAt = t;
        double x = (Double) getX.invoke(player), z = (Double) getZ.invoke(player);
        if (!Double.isNaN(lastX)) { double d = Math.hypot(x - lastX, z - lastZ); samples.addLast(new double[] {t, d}); speedSum += d; }
        lastX = x; lastZ = z;
        while (!samples.isEmpty() && samples.peekFirst()[0] < t - 500_000_000L) speedSum -= samples.pollFirst()[1];
        double dist = Math.max(0, speedSum);
        double span = samples.isEmpty() ? 0 : (t - samples.peekFirst()[0]) / 1e9;
        speed = span > 0.05 ? dist / span : 0;
    }

    // Keystrokes: 22px keys, 2px gaps; W / A S D / LMB RMB (with CPS) / space bar. 70px wide.
    private static final float[] fade = new float[7];
    private static long lastFrame;

    private static void keystrokes(String id) throws Exception {
        boolean mouse = b(id, "mouse", true), space = b(id, "space", true), cpsLine = b(id, "cps", true);
        int h = 46 + (mouse ? 24 : 0) + (space ? 14 : 0);
        float[] p = place(id, 70, h);
        long now = System.nanoTime();
        float step = lastFrame == 0 ? 1 : Math.min(1, (now - lastFrame) / 80_000_000f);   // ~80 ms fade
        lastFrame = now;
        if (keyObj == null || keyOpts != options) {   // the key bindings are fixed objects: look them up once, not 7 reflective reads a frame
            Object[] ko = new Object[keys.length];
            for (int i = 0; i < keys.length; i++) ko[i] = keys[i].get(options);
            if (hPressed == null) hPressed = mh(isPressed, boolean.class, Object.class);
            keyObj = ko; keyOpts = options;
        }
        for (int i = 0; i < fade.length; i++) {
            boolean down;
            try { down = (boolean) hPressed.invokeExact(keyObj[i]); } catch (Throwable t) { throw wrap(t); }
            fade[i] = down ? Math.min(1, fade[i] + step) : Math.max(0, fade[i] - step);
        }
        int up = argb(id, "bg", 0x66000000), pressed = argb(id, "pressedBg", 0xCCFFFFFF);
        int color = argb(id, "color", 0xFFFFFF) & 0xFFFFFF, pressedColor = argb(id, "pressedColor", 0x000000) & 0xFFFFFF;
        boolean shadow = b(id, "shadow", true);
        begin(p);
        key(0, 24, 0, 22, 22, label(0), up, pressed, color, pressedColor, shadow);
        key(1, 0, 24, 22, 22, label(1), up, pressed, color, pressedColor, shadow);
        key(2, 24, 24, 22, 22, label(2), up, pressed, color, pressedColor, shadow);
        key(3, 48, 24, 22, 22, label(3), up, pressed, color, pressedColor, shadow);
        int y = 48;
        if (mouse) {
            key(4, 0, y, 34, 22, cpsLine ? null : "LMB", up, pressed, color, pressedColor, shadow);
            key(5, 36, y, 34, 22, cpsLine ? null : "RMB", up, pressed, color, pressedColor, shadow);
            if (cpsLine) {
                mouseLabel(0, y, "LMB", cps(left), 4, up, pressed, color, pressedColor, shadow);
                mouseLabel(36, y, "RMB", cps(right), 5, up, pressed, color, pressedColor, shadow);
            }
            y += 24;
        }
        if (space) {
            key(6, 0, y, 70, 12, null, up, pressed, color, pressedColor, shadow);
            int c = lerp(color, pressedColor, fade[6]);
            rect(24, y + 5, 46, y + 6, 0xFF000000 | c);
        }
        end();
    }

    private static final String[] keyLabel = new String[4]; private static long keyLabelAt;
    private static String label(int i) throws Exception {   // the key names change only when rebound: read twice a second
        long now = System.currentTimeMillis();
        if (now - keyLabelAt > 500) { keyLabelAt = now; for (int k = 0; k < 4; k++) keyLabel[k] = label0(k); }
        return keyLabel[i];
    }
    private static String label0(int i) throws Exception {
        String t = (String) getString.invoke(keyText.invoke(keys[i].get(options)));
        return t.length() > 3 ? t.substring(0, 3) : t;
    }

    static boolean showPressed;   // a module's page: W is drawn held down, to see the colour
    private static void key(int i, int x, int y, int w, int h, String label, int up, int pressed, int color, int pressedColor, boolean shadow) throws Exception {
        float f = i == 0 && showPressed ? 1 : fade[i];
        // fade in 8 steps: each step is one baked panel, so held/tapped keys never re-bake (profiled: 16% of the render thread)
        panel("keystrokes", x, y, x + w, y + h, lerpArgb(up, pressed, Math.round(f * 8) / 8f), 0xFFFFFFFF);
        if (label != null) {
            int c = lerp(color, pressedColor, f);
            text(label, x + (w - tw(label)) / 2, y + (h - 8) / 2, c, shadow && f < 0.5f);
        }
    }

    private static void mouseLabel(int x, int y, String name, int cps, int i, int up, int pressed, int color, int pressedColor, boolean shadow) throws Exception {
        int c = lerp(color, pressedColor, fade[i]);
        boolean sh = shadow && fade[i] < 0.5f;
        text(name, x + (34 - tw(name)) / 2, y + 3, c, sh);
        String sub = cps + " CPS";
        try { hPush.invokeExact(mat); hTranslate.invokeExact(mat, x + 17f, y + 13f); hScale.invokeExact(mat, 0.75f, 0.75f); } catch (Throwable t) { throw wrap(t); }
        text(sub, -tw(sub) / 2, 0, c, sh);
        try { hPop.invokeExact(mat); } catch (Throwable t) { throw wrap(t); }
    }

    private static int lerp(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int g = (int) (((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bl = (int) ((a & 255) + ((b & 255) - (a & 255)) * t);
        return (r << 16) | (g << 8) | bl;
    }

    private static int lerpArgb(int a, int b, float t) {
        int al = (int) (((a >>> 24) & 255) + (((b >>> 24) & 255) - ((a >>> 24) & 255)) * t);
        return (al << 24) | lerp(a, b, t);
    }

    // ------------------------------------------------------------------ U: the bot's inventory (singleplayer only)
    static final int BOT_INV_KEY = 85;   // U
    static volatile boolean botInv;
    private static Method getServer, playerManager, playerList, getHealth, getName, overlay;
    private static Object offhand;

    /** Press U in singleplayer: the nearest other player's (your practice bot's) armour with durability, hands and whole
     *  inventory, read from the integrated server. A client only ever sees another player's armour and hands, so this
     *  never works on a real server (and isn't meant to). */
    private static void botInventory(Object self) throws Exception {
        if (getServer == null) {
            ClassLoader cl = client.getClass().getClassLoader();
            getServer = c(cl, "class_310").getMethod("method_1576");
            playerManager = c(cl, "server.MinecraftServer").getMethod("method_3760");
            playerList = c(cl, "class_3324").getMethod("method_14571");
            getHealth = c(cl, "class_1309").getMethod("method_6032");
            getName = c(cl, "class_1297").getMethod("method_5477");
            overlay = c(cl, "class_332").getMethod("method_51431", c(cl, "class_327"), c(cl, "class_1799"), int.class, int.class);
            offhand = c(cl, "class_1304").getField("field_6171").get(null);
        }
        Object server = getServer.invoke(client);
        int x0 = W - 172, y0 = 4;
        if (server == null) { botLine("U: bot inventory works in singleplayer only", x0, y0); return; }
        Object selfId = uuid.invoke(self), bot = null;
        double sx = (Double) getX.invoke(self), sz = (Double) getZ.invoke(self), best = Double.MAX_VALUE;
        for (Object p : (List<?>) playerList.invoke(playerManager.invoke(server))) {
            if (uuid.invoke(p).equals(selfId)) continue;
            double dx = (Double) getX.invoke(p) - sx, dz = (Double) getZ.invoke(p) - sz, d = dx * dx + dz * dz;
            if (d < best) { best = d; bot = p; }
        }
        if (bot == null) { botLine("U: no bot in this world", x0, y0); return; }
        rect(x0 - 4, y0 - 2, W - 2, y0 + 112, 0xB0000000);
        rect(x0 - 4, y0 - 2, W - 2, y0 - 1, 0xFF5EC8FF);
        float hp = (Float) getHealth.invoke(bot);
        text((String) getString.invoke(getName.invoke(bot)), x0, y0 + 2, 0xFFFFFF, true);
        String h = String.format("%.1f ❤", hp / 2f);
        text(h, W - 6 - tw(h), y0 + 2, hp > 12 ? 0x7FD6A0 : hp > 6 ? 0xE8C38A : 0xF0A070, true);
        // armour + offhand with durability left
        Object[] gear = {equipped.invoke(bot, head), equipped.invoke(bot, chest), equipped.invoke(bot, legs), equipped.invoke(bot, feet), equipped.invoke(bot, offhand)};
        for (int i = 0; i < gear.length; i++) {
            int x = x0 + i * 33, y = y0 + 14;
            Object st = gear[i];
            if ((Boolean) isEmpty.invoke(st)) continue;
            drawItem.invoke(ctx, st, x, y);
            overlay.invoke(ctx, tr, st, x, y);
            if ((Boolean) damageable.invoke(st)) {
                int max = (Integer) maxDamage.invoke(st), left = max - (Integer) damage.invoke(st);
                float r = max == 0 ? 1 : left / (float) max;
                text(String.valueOf(left), x + 17, y + 4, r > 0.6f ? 0x7FD6A0 : r > 0.3f ? 0xE8D98A : r > 0.12f ? 0xE8C38A : 0xF0A070, true);
            }
        }
        // hotbar (selected slot outlined) then the three inventory rows
        Object inv = inventory.invoke(bot);
        for (int i = 0; i < 36; i++) {
            int col = i % 9, row = i / 9, x = x0 + col * 18, y = y0 + 34 + (row == 0 ? 0 : 4 + row * 18);
            rect(x - 1, y - 1, x + 17, y + 17, 0x60FFFFFF);
            Object st = invGet.invoke(inv, i);
            if ((Boolean) isEmpty.invoke(st)) continue;
            drawItem.invoke(ctx, st, x, y);
            overlay.invoke(ctx, tr, st, x, y);
        }
    }

    private static void botLine(String t, int x, int y) throws Exception {
        rect(x - 4, y - 2, W - 2, y + 11, 0xB0000000);
        text(t, x, y, 0xAAAAAA, true);
    }

    // Armour: one 16px row per piece (helmet to boots, then the held item), durability beside it.
    // The armor read (14 reflective calls + strings) is redone every 100 ms; each frame only draws the items.
    private static long armorAt; private static Object armorFor;
    private static Object[] armorShown = new Object[0]; private static String[] armorTxt; private static int[] armorCol;
    private static void armor(String id, Object player) throws Exception {
        long now = System.nanoTime();
        if (tileAt != null) {   // the menu shows armour, not what happens to be in your hand
            armorShown = new Object[] { Modules.stackOf("diamond_helmet"), Modules.stackOf("diamond_chestplate") }; armorTxt = new String[] { "341", "498" }; armorCol = new int[] { 0x7FD6A0, 0x7FD6A0 }; armorAt = 0;
        } else if (now - armorAt > 100_000_000L || player != armorFor || editing) {
            armorAt = now; armorFor = player;
            Object[] stacks = {equipped.invoke(player, head), equipped.invoke(player, chest), equipped.invoke(player, legs),
                    equipped.invoke(player, feet), b(id, "hand", true) ? mainHand.invoke(player) : null};
            crack(stacks);
            List<Object> shown = new ArrayList<>(5);
            for (Object st : stacks) if (st != null && !(Boolean) isEmpty.invoke(st)) shown.add(st);
            int n = shown.size(); armorShown = shown.toArray(); armorTxt = new String[n]; armorCol = new int[n];
            for (int i = 0; i < n; i++) {
                Object st = armorShown[i];
                if ((Boolean) damageable.invoke(st)) {
                    int max = (Integer) maxDamage.invoke(st), left = max - (Integer) damage.invoke(st);
                    float r = max == 0 ? 1 : left / (float) max;
                    armorTxt[i] = String.valueOf(left);
                    armorCol[i] = r > 0.6f ? 0x7FD6A0 : r > 0.3f ? 0xE8D98A : r > 0.12f ? 0xE8C38A : 0xF0A070;   // sage, sand, amber, orange: no red
                } else {
                    int c = (Integer) count.invoke(st);
                    armorTxt[i] = c > 1 ? String.valueOf(c) : null; armorCol[i] = argb(id, "color", 0xFFFFFF) & 0xFFFFFF;
                }
            }
        }
        Object[] shown = armorShown;
        if (shown.length == 0) { if (editing) placeholder(id, "Armor", 44, 84); return; }
        boolean leftText = "left".equals(s(id, "durability", "right"));
        int w = 44, h = shown.length * 17 - 1;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, argb(id, "bg", 0x00000000), 0x00000000);
        boolean shadow = b(id, "shadow", true);
        for (int i = 0; i < shown.length; i++) {
            int y = i * 17, ix = leftText ? w - 16 : 0;
            drawItem.invoke(ctx, shown[i], ix, y);
            String t = armorTxt[i];
            if (t != null) text(t, leftText ? w - 18 - tw(t) : 18, y + 4, armorCol[i], shadow);
            String xp = tileAt != null ? null : Mend.beside(player, shown[i]);   // Perfect Mend: bottles this piece needs, on the side away from the screen's edge
            if (xp != null) text(xp, p[0] + w * p[2] / 2 > W / 2f ? -5 - tw(xp) : w + 5, y + 4, Mend.color, shadow);
        }
        end();
    }

    // Any worn piece under 5% durability: the item-break crunch every 2.5 s, so you hear it before it goes.
    // "crackSound=false" in the Armor module turns it off.
    private static long lastCrack;
    private static Object crackSound;
    private static Method soundManager, playSound, uiSound;
    private static void crack(Object[] stacks) throws Exception {
        if (editing || !b("armor", "crackSound", true) || System.currentTimeMillis() - lastCrack < 2500) return;
        boolean low = false;
        for (int i = 0; i < 4; i++) {
            Object st = stacks[i];
            if (st == null || (Boolean) isEmpty.invoke(st) || !(Boolean) damageable.invoke(st)) continue;
            int max = (Integer) maxDamage.invoke(st);
            if (max > 0 && (max - (Integer) damage.invoke(st)) < max * 0.05f) low = true;
        }
        if (!low) return;
        lastCrack = System.currentTimeMillis();
        if (crackSound == null) crackSound = sound("field_15075");   // SoundEvents.ENTITY_ITEM_BREAK
        playSound.invoke(soundManager.invoke(client), uiSound.invoke(null, crackSound, 0.75f + (float) Math.random() * 0.3f));
    }
    /** Two soft bell notes: something wants you back in the game (Fx.alertTick). */
    static void ping() throws Exception { Object bell = sound("field_14793"); playSound.invoke(soundManager.invoke(client), uiSound.invoke(null, bell, 1f)); playSound.invoke(soundManager.invoke(client), uiSound.invoke(null, bell, 1.5f)); }
    private static Object sound(String field) throws Exception {
        ClassLoader cl = client.getClass().getClassLoader();
        if (playSound == null) {
            Class<?> entry = Class.forName("net.minecraft.class_6880", false, cl), inst = Class.forName("net.minecraft.class_1113", false, cl);
            uiSound = Class.forName("net.minecraft.class_1109", false, cl).getMethod("method_47978", entry, float.class);   // PositionedSoundInstance.ui
            soundManager = Refl.method(client, "method_1483");
            playSound = soundManager.getReturnType().getMethod("method_4873", inst);
        }
        return Class.forName("net.minecraft.class_3417", false, cl).getField(field).get(null);
    }

    // Jump resets (above the hotbar): the last result for 1.5 s and your session rate. Only real ones count: on the
    // ground when the hit landed and the jump started within one tick of it.
    private static void jumpResets(String id) throws Exception {
        long age = System.currentTimeMillis() - Fight.jrAt;
        String rate = Fight.jrChances == 0 ? tileAt != null || editing ? "JR 4/5 (80%)" : "JR --" : "JR " + Fight.jrMade + "/" + Fight.jrChances + " (" + Math.round(100f * Fight.jrMade / Fight.jrChances) + "%)";
        String main = age < 1500 ? switch (Fight.jrResult) {
            case 0 -> "JUMP RESET ✔ perfect"; case -1 -> "JUMP RESET ✔ 1 tick early"; case 1 -> "JUMP RESET ✔ 1 tick late";
            default -> "NO JUMP RESET"; } : (editing ? "JUMP RESET ✔ perfect" : null);
        if (main == null && Fight.jrChances == 0 && !editing) return;
        int w = Math.max(tw(rate), main == null ? 0 : tw(main)) + 8, h = main == null ? 11 : 21;
        float[] p = place(id, w, h);
        begin(p);
        boolean shadow = b(id, "shadow", true);
        if (main != null) {
            int col = Fight.jrResult == 9 && !editing ? 0xF0A070 : Fight.jrResult == 0 || editing ? 0x7FD6A0 : 0xE8D98A;
            text(main, (w - tw(main)) / 2, 0, col, shadow);
        }
        text(rate, (w - tw(rate)) / 2, main == null ? 0 : 11, argb(id, "color", 0xBBBBBB) & 0xFFFFFF, shadow);
        end();
    }

    // Hit type (right of the crosshair): what your last hit was, for 1 s. CRIT / SPRINT (knockback) / SWEEP / HIT / WEAK.
    private static void hitType(String id) throws Exception {
        long age = System.currentTimeMillis() - Fight.lastHitAt;
        String t2 = age < 1000 ? Fight.lastHitType : editing ? "CRIT" : null;
        if (t2 == null || t2.isEmpty()) return;
        int col = switch (t2) { case "CRIT" -> 0xFFC857; case "SPRINT" -> 0x55DDFF; case "SWEEP" -> 0xC98BFF; case "WEAK" -> 0xF0A070; default -> 0xFFFFFF; };
        float[] p = place(id, tw(t2) + 4, 10);
        begin(p);
        text(t2, 2, 1, col, b(id, "shadow", true));
        end();
    }

    // Opponent armour: the player you are fighting (or the nearest within 8 blocks), their four pieces and the
    // durability left. Real numbers when the server sends them; when it hides durability, an estimate from the
    // hits you landed (marked ~). Only uses what your client already receives plus your own hits.
    private static final java.util.WeakHashMap<Object, Boolean> realDurability = new java.util.WeakHashMap<>();

    private static Object nearCache, nearWorld;   // ponytail: a 100 ms stale opponent is invisible on a HUD panel
    private static long nearAt;
    private static void oppArmor(String id, Object player) throws Exception {
        Object world = fWorld.get(client), opp = Fight.currentOpponent();
        if (opp == null && world != null) {
            long now = System.nanoTime();
            if (now - nearAt > 100_000_000L || nearWorld != world) { nearCache = Fight.nearestPlayer(world, player, 8); nearAt = now; nearWorld = world; }
            opp = nearCache;
        }
        if (opp == null) { if (editing) placeholder(id, "Opponent armor", 84, 34); return; }
        Object[] pieces = {equipped.invoke(opp, head), equipped.invoke(opp, chest), equipped.invoke(opp, legs), equipped.invoke(opp, feet)};
        int wear = Fight.wearOn(opp);
        for (Object st : pieces) if (!(Boolean) isEmpty.invoke(st) && (Boolean) damageable.invoke(st) && (Integer) damage.invoke(st) > 0) realDurability.put(opp, true);
        boolean real = realDurability.containsKey(opp);
        // Who is ahead on durability: your four pieces against theirs, as shares of each side's total.
        int mineLeft = 0, mineMax = 0, theirLeft = 0, theirMax = 0;
        Object[] mine = {equipped.invoke(player, head), equipped.invoke(player, chest), equipped.invoke(player, legs), equipped.invoke(player, feet)};
        for (int i = 0; i < 4; i++) {
            if (!(Boolean) isEmpty.invoke(mine[i]) && (Boolean) damageable.invoke(mine[i])) { int mx = (Integer) maxDamage.invoke(mine[i]); mineMax += mx; mineLeft += mx - (Integer) damage.invoke(mine[i]); }
            if (!(Boolean) isEmpty.invoke(pieces[i]) && (Boolean) damageable.invoke(pieces[i])) { int mx = (Integer) maxDamage.invoke(pieces[i]); theirMax += mx; theirLeft += real ? mx - (Integer) damage.invoke(pieces[i]) : Math.max(0, mx - wear); }
        }
        int w = 84, h = 44;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, argb(id, "bg", 0x66000000), 0x00000000);
        boolean shadow = b(id, "shadow", true);
        String name = Fight.name(opp);
        text(name, (w - tw(name)) / 2, 2, argb(id, "color", 0xFFFFFF) & 0xFFFFFF, shadow);
        for (int i = 0; i < 4; i++) {
            Object st = pieces[i];
            int x = 2 + i * 20;
            if ((Boolean) isEmpty.invoke(st)) { text("-", x + 6, 18, 0x888888, shadow); continue; }
            drawItem.invoke(ctx, st, x + 1, 11);
            if (!(Boolean) damageable.invoke(st)) continue;
            int max = (Integer) maxDamage.invoke(st);
            int left = real ? max - (Integer) damage.invoke(st) : Math.max(0, max - wear);
            int pct = max == 0 ? 100 : Math.round(left * 100f / max);
            String t2 = (real ? "" : "~") + left;
            int c = pct > 60 ? 0x7FD6A0 : pct > 30 ? 0xE8D98A : pct > 12 ? 0xE8C38A : 0xF0A070;
            begin(new float[] {x + 9 - tw(t2) * 0.35f, 27, 0.7f});
            text(t2, 0, 0, c, shadow);
            end();
        }
        if (mineMax > 0 && theirMax > 0) {
            int diff = Math.round((mineLeft / (float) mineMax - theirLeft / (float) theirMax) * 100);
            String verdict = Math.abs(diff) < 3 ? "EVEN ON DURA" : diff > 0 ? "WINNING DURA +" + diff + "%" : "LOSING DURA " + diff + "%";
            int vc = Math.abs(diff) < 3 ? 0xE8D98A : diff > 0 ? 0x7FD6A0 : 0xF0A070;
            begin(new float[] {(w - tw(verdict) * 0.75f) / 2, 35, 0.75f});
            text(verdict, 0, 0, vc, shadow);
            end();
        }
        end();
    }

    // Potion effects: each active one in its potion's colour with the time left (m:ss; **:** for infinite), the one
    // running out first on top; the timer turns red under 10 s. Nothing shows without effects (a sample in the editor).
    private static void effects(String id, Object player) throws Exception {
        List<Object[]> rows = new ArrayList<>();   // {name, time, colour, ticks left}
        for (Object e : (java.util.Collection<?>) effectsOf.invoke(player)) {
            Object type = regValue.invoke(effType.invoke(e));
            int amp = (Integer) effAmp.invoke(e), ticks = (Integer) effDur.invoke(e);
            boolean inf = (Boolean) effInf.invoke(e);
            String name = getString.invoke(effName.invoke(type)) + (amp > 0 ? " " + roman(amp + 1) : "");
            String time = inf ? "**:**" : String.format("%d:%02d", ticks / 1200, ticks / 20 % 60);
            rows.add(new Object[] {name, time, brighten((Integer) effColor.invoke(type)), inf ? Integer.MAX_VALUE : ticks});
        }
        if (rows.isEmpty()) {
            if (!editing) return;
            rows.add(new Object[] {"Speed II", "1:30", 0x33EBFF, 1800});
            rows.add(new Object[] {"Strength II", "0:08", 0xFFC700, 160});
        }
        rows.sort((a, c) -> Integer.compare((Integer) a[3], (Integer) c[3]));
        int nameW = 0, timeW = 0;
        for (Object[] r : rows) { nameW = Math.max(nameW, tw((String) r[0])); timeW = Math.max(timeW, tw((String) r[1])); }
        int w = Math.max((int) f(id, "minWidth", 0), nameW + 6 + timeW + 10), h = rows.size() * 10 + 5;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, argb(id, "bg", 0x6F000000), 0xFFFFFFFF);
        boolean shadow = b(id, "shadow", true);
        int timeColor = argb(id, "color", 0xFFFFFF) & 0xFFFFFF;
        for (int i = 0; i < rows.size(); i++) {
            Object[] r = rows.get(i);
            text((String) r[0], 5, 4 + i * 10, (Integer) r[2], shadow);
            text((String) r[1], w - 5 - tw((String) r[1]), 4 + i * 10, (Integer) r[3] < 200 ? 0xF0A070 : timeColor, shadow);
        }
        end();
    }

    private static String roman(int n) { return n >= 1 && n <= 10 ? new String[] {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"}[n - 1] : String.valueOf(n); }

    // Dark potion colours (Weakness, Wither, Slowness) lifted so they read on the dark panel.
    private static int brighten(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255, max = Math.max(r, Math.max(g, b));
        if (max >= 140) return rgb & 0xFFFFFF;
        if (max == 0) return 0xAAAAAA;
        float k = 140f / max;
        return (Math.min(255, (int) (r * k)) << 16) | (Math.min(255, (int) (g * k)) << 8) | Math.min(255, (int) (b * k));
    }

    // Totems: icon plus how many are in the inventory (red at zero).
    private static void totems(String id, Object player) throws Exception {
        int n = snap(player).n.getOrDefault("minecraft:totem_of_undying", 0);
        if (n == 0 && !b(id, "showZero", true) && !editing) return;
        String t = "x" + n;
        int w = 18 + tw(t) + 2, h = 16;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, argb(id, "bg", 0x00000000), 0x00000000);
        drawItem.invoke(ctx, totemStack, 0, 0);
        text(t, 18, 4, n == 0 ? 0xF0A070 : argb(id, "color", 0xFFFFFF) & 0xFFFFFF, b(id, "shadow", true));
        end();
    }


    // ------------------------------------------------------------------ Glass panels (Orbit's own look): dark rounded
    // glass, titled headers with a count badge, mint accents. Every panel is one baked image (panel()), text and the few
    // bars on top, so a full set costs about as much as the old text modules.
    private static final int G_BG = 0xD80D1015, G_LINE = 0x22FFFFFF, G_MINT = 0xFF3CD6A6, G_DIM = 0x8B93A1, G_TRACK = 0x30FFFFFF;

    private static void gHeader(String title, String badge, int w) {
        text(title, 6, 5, 0xFFFFFF, false);
        if (badge != null) text(badge, w - 6 - tw(badge), 5, G_DIM, false);
        rect(5, 16, w - 5, 17, G_LINE);
    }

    private static Method gArmor, gLevel, gFood, gHunger;
    private static int gFps() throws Exception { return (Integer) getFps.invoke(client); }

    // Glass text is rebuilt 10x a second (game state moves at 20 TPS, the clock by the minute); frames only draw it.
    private static long gTopAt;
    private static String gTopRow, gChips[] = new String[3];
    private static int gTopW, gChipW[] = new int[3], gPing;
    private static void gTopbar(String id, Object player) throws Exception {
        long now = System.nanoTime();
        if (gTopRow == null || now - gTopAt > 100_000_000L || editing) {
            gTopAt = now;
            String sv = Fight.ready ? Fight.server() : "";
            LocalTime t = LocalTime.now();
            gTopRow = "\u00a7f\u00a7lORBIT\u00a7r\u00a78  |  \u00a7r" + Fight.name(player) + "\u00a78  |  \u00a7r" + (sv.isEmpty() ? "Singleplayer" : sv)
                    + "\u00a78  |  \u00a7r" + String.format("%d:%02d %s", (t.getHour() + 11) % 12 + 1, t.getMinute(), t.getHour() < 12 ? "AM" : "PM");
            gTopW = tw(gTopRow) + 14;
            Object net = getNet.invoke(client), e = net == null ? null : entry.invoke(net, uuid.invoke(player));
            gPing = e == null ? 0 : (Integer) latency.invoke(e);
            String pc = gPing < 60 ? "\u00a7a" : gPing < 120 ? "\u00a7e" : "\u00a7c";
            gChips[0] = "\u00a7a\u258c \u00a7f" + gFps() + " FPS"; gChips[1] = pc + "\u258c \u00a7f" + gPing + " ms"; gChips[2] = "\u00a79\u258c \u00a7f" + Net.tpsText();
            for (int i = 0; i < 3; i++) gChipW[i] = tw(gChips[i]) + 12;
        }
        int h = 32;
        float[] p = place(id, gTopW, h);
        begin(p);
        panel(id, 0, 0, gTopW, 15, G_BG, G_LINE);
        text(gTopRow, 7, 4, 0xD8DCE3, false);
        int cx = 0;
        for (int i = 0; i < 3; i++) { panel(id, cx, 17, cx + gChipW[i], h, G_BG, G_LINE); text(gChips[i], cx + 5, 21, 0xFFFFFF, false); cx += gChipW[i] + 3; }
        end();
    }

    private static void gBar(int x, int y, int w, String label, String value, float k) {
        text(label, x, y, G_DIM, false);
        text(value, x + w - tw(value), y, 0xFFFFFF, false);
        rect(x, y + 11, x + w, y + 13, G_TRACK);
        rect(x, y + 11, x + Math.round(w * Math.max(0, Math.min(1, k))), y + 13, G_MINT);
    }

    private static long gVitAt;
    private static final String[] gVitT = new String[4];
    private static final int[] gVitVx = new int[4];
    private static final float[] gVitK = new float[4];
    private static void gVitals(String id, Object player) throws Exception {
        int w = 200, h = 38, cw = (w - 18) / 2;
        long now = System.nanoTime();
        if (gVitT[0] == null || now - gVitAt > 100_000_000L || editing) {
            gVitAt = now;
            if (gArmor == null) {
                gArmor = Class.forName("net.minecraft.class_1309", false, client.getClass().getClassLoader()).getMethod("method_6096");
                gHunger = Refl.method(player, "method_7344");
            }
            float hp = (Float) Fight.health.invoke(player), abs = (Float) Fight.absorption.invoke(player), max = (Float) Fight.maxHealth.invoke(player);
            Object hm = gHunger.invoke(player);
            if (gFood == null) gFood = Refl.method(hm, "method_7586");
            int food = (Integer) gFood.invoke(hm), armor = (Integer) gArmor.invoke(player), level = Refl.field(player, "field_7520").getInt(player);
            String[] lab = {"HEALTH", "FOOD", "ARMOR", "LEVEL"}, val = {Math.round(hp) + (abs > 0 ? "+" + Math.round(abs) : ""), String.valueOf(food), String.valueOf(armor), String.valueOf(level)};
            gVitK[0] = hp / Math.max(1, max); gVitK[1] = food / 20f; gVitK[2] = armor / 20f; gVitK[3] = Refl.field(player, "field_7510").getFloat(player);
            for (int i = 0; i < 4; i++) {   // label and value in one draw: grey label, the value pushed right with spaces
                int gap = cw - tw(lab[i]) - tw(val[i]), sp = Math.max(1, gap / tw(" "));
                gVitT[i] = "\u00a77" + lab[i] + " ".repeat(sp) + "\u00a7f" + val[i];
                gVitVx[i] = 0;
            }
        }
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, G_BG, G_LINE);
        for (int i = 0; i < 4; i++) {
            int x = i % 2 == 0 ? 6 : 12 + cw, y = i < 2 ? 4 : 21;
            text(gVitT[i], x, y, 0xFFFFFF, false);
            rect(x, y + 11, x + cw, y + 13, G_TRACK);
            rect(x, y + 11, x + Math.round(cw * Math.max(0, Math.min(1, gVitK[i]))), y + 13, G_MINT);
        }
        end();
    }

    // FPS samples, one every 200 ms (5 s on screen)
    private static final int[] gFpsHist = new int[24];
    private static int gHistN;
    private static long gHistAt;
    private static void gPerf(String id) throws Exception {
        long now = System.nanoTime();
        int fps = gFps();
        if (now - gHistAt > 200_000_000L) { gHistAt = now; System.arraycopy(gFpsHist, 1, gFpsHist, 0, gFpsHist.length - 1); gFpsHist[gFpsHist.length - 1] = fps; gHistN = Math.min(gHistN + 1, gFpsHist.length); }
        int w = 120, h = 46, gx = 6, gy = 18, gw = w - 12, gh = 18;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, G_BG, G_LINE);
        text("Performance", 6, 5, 0xFFFFFF, false);
        String f = fps + " FPS";
        text(f, w - 6 - tw(f), 5, 0x3CD6A6, false);
        int max = 1;
        for (int v : gFpsHist) max = Math.max(max, v);
        int prevY = -1, prevX = 0;
        for (int i = gFpsHist.length - gHistN; i < gFpsHist.length; i++) {
            int x = gx + i * gw / (gFpsHist.length - 1), y = gy + gh - Math.round(gh * 0.85f * gFpsHist[i] / max);
            if (prevY >= 0) rect(prevX, Math.min(prevY, y), x + 1, Math.max(prevY, y) + 1, G_MINT);   // one fill per sample: the line
            prevY = y; prevX = x;
        }
        rect(gx, gy + gh + 1, gx + gw, gy + gh + 2, G_LINE);
        text("-5s", gx, gy + gh + 4, 0x5E6672, false);
        text("now", gx + gw - tw("now"), gy + gh + 4, 0x5E6672, false);
        end();
    }

    private static void gPotions(String id, Object player) throws Exception {
        List<Object[]> rows = new ArrayList<>();
        for (Object e : (java.util.Collection<?>) effectsOf.invoke(player)) {
            Object type = regValue.invoke(effType.invoke(e));
            int amp = (Integer) effAmp.invoke(e), ticks = (Integer) effDur.invoke(e);
            boolean inf = (Boolean) effInf.invoke(e);
            rows.add(new Object[] {getString.invoke(effName.invoke(type)) + (amp > 0 ? " " + roman(amp + 1) : ""), inf || ticks < 0 || ticks > 72000 ? "\u221e" : String.format("%d:%02d", ticks / 1200, ticks / 20 % 60), brighten((Integer) effColor.invoke(type)), inf || ticks < 0 ? Integer.MAX_VALUE : ticks});
        }
        if (rows.isEmpty()) { if (!editing) return; rows.add(new Object[] {"Absorption", "1:58", 0xF0C030, 2360}); rows.add(new Object[] {"Regeneration II", "0:03", 0xF06AA0, 60}); }
        rows.sort((a, c) -> Integer.compare((Integer) a[3], (Integer) c[3]));
        int nw = 0;
        for (Object[] r : rows) nw = Math.max(nw, tw((String) r[0]) + tw((String) r[1]));
        int w = Math.max(100, nw + 34), h = 22 + rows.size() * 11;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, G_BG, G_LINE);
        gHeader("Potions", String.valueOf(rows.size()), w);
        for (int i = 0; i < rows.size(); i++) {
            Object[] r = rows.get(i);
            int y = 21 + i * 11;
            rect(6, y + 1, 10, y + 5, 0xFF000000 | (Integer) r[2]);
            text((String) r[0], 14, y, 0xFFFFFF, false);
            text((String) r[1], w - 6 - tw((String) r[1]), y, (Integer) r[3] < 200 ? 0xE8C38A : G_DIM, false);
        }
        end();
    }

    private static final String[] G_RES = {"golden_apple", "ender_pearl", "totem_of_undying", "experience_bottle", "arrow", "cobweb"};
    private static final Object[] gResIcon = new Object[G_RES.length];
    private static final int[] gResN = new int[G_RES.length];
    private static long gResAt;
    private static void gResources(String id, Object player) throws Exception {
        if (stackItem == null) stackItem = Class.forName("net.minecraft.class_1799", false, client.getClass().getClassLoader()).getMethod("method_7909");
        Object inv = inventory.invoke(player);
        int[] n = gResN;
        int size = (Integer) invSize.invoke(inv), shown = 0;
        long now = System.nanoTime();
        boolean scan = now - gResAt > 100_000_000L || editing;
        if (scan) { gResAt = now; java.util.Arrays.fill(n, 0); }
        for (int i = 0; scan && i < size; i++) {
            Object st = invGet.invoke(inv, i);
            if ((Boolean) isEmpty.invoke(st)) continue;
            String it = String.valueOf(stackItem.invoke(st));
            for (int k = 0; k < G_RES.length; k++) if (it.endsWith(":" + G_RES[k]) || it.equals(G_RES[k])) { n[k] += (Integer) count.invoke(st); gResIcon[k] = st; }
        }
        for (int k = 0; k < G_RES.length; k++) if (n[k] > 0 || editing) shown++;
        if (shown == 0) return;
        int w = Math.max(90, 8 + shown * 30), h = 40;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, G_BG, G_LINE);
        gHeader("Resources", null, w);
        int x = 6;
        for (int k = 0; k < G_RES.length; k++) {
            if (n[k] == 0 && !editing) continue;
            if (gResIcon[k] != null) drawItem.invoke(ctx, gResIcon[k], x, 20);
            text(String.valueOf(n[k]), x + 17, 24, n[k] == 0 ? 0x5E6672 : 0xFFFFFF, false);
            x += 30;
        }
        end();
    }

    private static void gInv(String id, Object player) throws Exception {
        Object inv = inventory.invoke(player);
        int cell = 18, w = 9 * cell + 8, h = 3 * cell + 8;
        float[] p = place(id, w, h);
        begin(p);
        panel(id, 0, 0, w, h, G_BG, G_LINE);
        for (int i = 0; i < 27; i++) {
            Object st = invGet.invoke(inv, 9 + i);
            int x = 4 + i % 9 * cell, y = 4 + i / 9 * cell;
            if ((Boolean) isEmpty.invoke(st)) rect(x + 8, y + 8, x + 10, y + 10, G_TRACK);
            else drawItem.invoke(ctx, st, x + 1, y + 1);
        }
        end();
    }

    private static long gPosAt;
    private static String gPosT;
    private static int gPosW;
    private static void gPosition(String id, Object player) throws Exception {
        long now = System.nanoTime();
        if (gPosT == null || now - gPosAt > 100_000_000L) {
            gPosAt = now;
            gPosT = "\u00a7a\u258c \u00a77X \u00a7f" + (int) Math.floor(Fight.num(Fight.getX, player)) + "  \u00a77Y \u00a7f" + (int) Math.floor(Fight.num(Fight.getY, player))
                    + "  \u00a77Z \u00a7f" + (int) Math.floor(Fight.num(Fight.getZ, player)) + "  \u00a7f" + String.format("%.1f", speed) + " \u00a77BPS";
            gPosW = tw(gPosT) + 12;
        }
        int h = 15;
        float[] p = place(id, gPosW, h);
        begin(p);
        panel(id, 0, 0, gPosW, h, G_BG, G_LINE);
        text(gPosT, 6, 4, 0xFFFFFF, false);
        end();
    }


}
