package orbit.agent;

import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Performance modules in the Right Shift menu. All settings live in hud.properties (perf.*), or in the game's own
 * options / the mods' own config files, so they survive restarts.
 *
 *  - Menu FPS cap (perf.menuCap, perf.menuFps): in-world menus (inventory, chests, pause; not chat) draw at most N fps.
 *    Minecraft already holds the title screen at 60; this covers the menus it doesn't.
 *  - Background FPS cap (perf.bgCap, perf.bgFps): at most N fps while the window isn't focused (alt-tabbed but visible).
 *    Both go through InactivityFpsLimiter.update's result (fps()), so Minecraft's own limiter applies them.
 *  - Precise frame limiter (perf.precise): Minecraft waits for the next frame with glfwWaitEventsTimeout, which on
 *    Windows wakes on whole milliseconds, so a 144 cap runs 142-147 with uneven frames. limit() waits the same way
 *    until 1.5 ms are left (input keeps being handled) and spins the rest: frames land on time.
 *  - Fast loading screen (perf.fastSplash): see Splash.
 *  - Vanilla options (entity distance, particles, entity shadows, clouds): set and saved with options.txt.
 *  - Mod configs (Gnetum, EntityCulling, Particle Core, Sodium): written to their files and re-applied at every start
 *    before the mods read them (applyModConfigs, from premain), because some mods rewrite their file on exit.
 * Every hot call is a couple of field reads; settings are re-read only when hud.properties changes (Hud.version).
 */
public final class Perf {
    private Perf() {}

    // ------------------------------------------------------------------ hud.properties as it was at launch
    private static final Properties BOOT = new Properties();
    static void loadBoot() {
        Path f = Path.of("config", "orbit", "hud.properties");
        try { if (Files.exists(f)) try (InputStream in = Files.newInputStream(f)) { BOOT.load(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)); } } catch (Exception ignored) {}
    }
    static boolean boot(String id, String key, boolean d) { return Boolean.parseBoolean(BOOT.getProperty(id + "." + key, String.valueOf(d))); }

    // ------------------------------------------------------------------ FPS caps (InactivityFpsLimiter.update result)
    private static int seen = -1;
    private static boolean menuCap, bgCap, precise;
    private static int menuFps = 60, bgFps = 30;
    private static boolean broken;
    private static final boolean BENCH = Boolean.getBoolean("orbit.bench");
    private static Field fScreen, fWorld;
    private static MethodHandle hFocused;
    private static Class<?> chat;
    private static void settings() {
        if (seen == Hud.version) return;
        seen = Hud.version;
        menuCap = Hud.b("perf", "menuCap", false); bgCap = Hud.b("perf", "bgCap", false); precise = Hud.b("perf", "precise", false);
        menuFps = (int) Hud.f("perf", "menuFps", 60); bgFps = (int) Hud.f("perf", "bgFps", 30);
    }
    /** The cap this frame waits for when it is below the player's own FPS limit (menus, AFK, tabbed out), else 0. The
     *  meter leaves frames at that pace out: they are not slow, the game is waiting on purpose. */
    static volatile int idleCap;
    private static int ownMax; private static long ownAt;
    /** The frame cap Minecraft will use this frame (vanilla's, or lower). */
    public static int fps(int vanilla) {
        int r = cap(vanilla);
        long now = System.nanoTime();
        if (Hud.ready() && (ownMax == 0 || now - ownAt > 1_000_000_000L)) {
            ownAt = now;
            try { ownMax = ((Number) get(option("method_42524"))).intValue(); } catch (Throwable t) { ownMax = -1; }
        }
        idleCap = r < ownMax ? r : 0;
        return r;
    }
    private static int cap(int vanilla) {
        if (broken || !Hud.ready()) return vanilla;
        try {
            settings();
            if (!menuCap && !bgCap) return vanilla;
            Object mc = Hud.client();
            if (fScreen == null) {
                ClassLoader cl = mc.getClass().getClassLoader();
                fScreen = mc.getClass().getField("field_1755"); fWorld = mc.getClass().getField("field_1687");
                hFocused = MethodHandles.lookup().unreflect(mc.getClass().getMethod("method_1569")).asType(MethodType.methodType(boolean.class, Object.class));
                chat = Class.forName("net.minecraft.class_408", false, cl);
            }
            int r = vanilla;
            if (bgCap && !BENCH && !(boolean) hFocused.invokeExact(mc)) r = Math.min(r, bgFps);   // benchmarks run unfocused
            if (menuCap) {
                Object s = fScreen.get(mc);
                if (s != null && fWorld.get(mc) != null && !chat.isInstance(s)) r = Math.min(r, menuFps);
            }
            return r;
        } catch (Throwable t) { broken = true; System.out.println("[Orbit] fps caps off: " + t); return vanilla; }
    }

    // ------------------------------------------------------------------ precise frame limiter (RenderSystem.limitDisplayFPS)
    private static long next;
    private static MethodHandle waitEvents;
    /** True when it paced the frame (Minecraft's limiter is skipped). */
    public static boolean limit(int fps) {
        if (broken || !precise || fps <= 0) return false;
        try { next = pace(fps, next); return true; }
        catch (Throwable t) { broken = true; System.out.println("[Orbit] precise limiter off: " + t); return false; }
    }
    /** Waits until the frame due at `due` (0 = now), handling input while more than 1.5 ms are left, spinning the rest.
     *  Returns when the next frame is due. Also used by Director's caps. */
    static long pace(int fps, long due) throws Throwable {
        if (waitEvents == null) waitEvents = MethodHandles.lookup().findStatic(Exp.lw("org.lwjgl.glfw.GLFW"), "glfwWaitEventsTimeout", MethodType.methodType(void.class, double.class));
        long period = 1_000_000_000L / fps, now = System.nanoTime(), target = due;
        if (target == 0 || now - target > period) target = now;   // more than a frame late (loading, a hitch): start over
        long rem;
        while ((rem = target - System.nanoTime()) > 1_500_000L) waitEvents.invokeExact((rem - 1_000_000L) / 1e9);
        while (System.nanoTime() < target) Thread.onSpinWait();
        return target + period;
    }

    // ------------------------------------------------------------------ FPS guard (perf.guard, off by default)
    // In a world, once a second: the last 5 seconds' average FPS. Below the monitor's refresh rate for 10 seconds in a
    // row: one setting steps down (entity distance, then particles, then render distance, never below 5 chunks), then
    // 20 s of quiet before it may step again. It never steps back up by itself, so it can't oscillate.
    private static final int[] last5 = new int[5];
    private static int n5, lowFor, refresh = -1;
    private static long guardSec, quietUntil, toastAt;
    private static String toast;
    static void guard(Object ctx, int w, int h) {
        try {
            long now = System.currentTimeMillis();
            if (toast != null && now - toastAt < 4000) drawToast(ctx, w, now);
            if (!Hud.b("perf", "guard", false) || now - guardSec < 1000) return;
            guardSec = now;
            Object mc = Hud.client();   // a menu or another window in front: those frames are capped on purpose
            if (Refl.field(mc, "field_1755").get(mc) != null || !(Boolean) Refl.method(mc, "method_1569").invoke(mc)) { n5 = 0; lowFor = 0; return; }
            refresh = refreshHz();
            last5[n5++ % 5] = Meter.secFps;
            if (n5 < 5 || now < quietUntil) return;
            int avg = 0; for (int v : last5) avg += v; avg /= 5;
            int goal = Math.min(refresh, ((Number) get(option("method_42524"))).intValue());   // the player's own FPS limit
            lowFor = avg > 0 && avg < goal * 0.95 ? lowFor + 1 : 0;
            if (lowFor < 10) return;
            lowFor = 0; quietUntil = now + 20_000;
            String did = stepDown();
            if (did == null) return;
            toast = "FPS guard: " + did; toastAt = now;
            System.out.println("[Orbit] FPS guard: " + did + " (5 s average " + avg + " fps, refresh " + refresh + " Hz)");
        } catch (Throwable t) { System.out.println("[Orbit] FPS guard off: " + t); Hud.put("perf", "guard", false); }
    }
    private static String stepDown() throws Exception {
        int ed = entityDistance();
        if (ed > 50) { stepEntityDistance(-1); return "entity distance " + ed + "% -> " + entityDistance() + "%"; }
        Object po = option("method_42475");
        Enum<?> p = (Enum<?>) get(po);
        Object[] all = p.getDeclaringClass().getEnumConstants();
        if (p.ordinal() < all.length - 1) { set(po, all[p.ordinal() + 1]); return "particles " + enumName("method_42475"); }
        Object vo = option("method_42503");
        int vd = ((Number) get(vo)).intValue();
        if (vd > 5) { set(vo, vd - 1); return "render distance " + vd + " -> " + (vd - 1); }
        return null;
    }
    private static volatile int refreshNow; private static volatile long refreshAt;
    /** The refresh rate of the monitor the game window is on, re-read every 2 s (window moved, mode changed). */
    /** The last value refreshHz() read, without asking GLFW (render-thread hot paths). 0 = not read yet. */
    static int refreshCached() { return refreshNow; }
    static int refreshHz() {
        long now = System.currentTimeMillis();
        if (refreshNow <= 0 || now - refreshAt > 2000) { refreshNow = refreshRate(); refreshAt = now; }
        return refreshNow;
    }
    /** A short note at the top of the screen for 4 s (drawn with the HUD). */
    static void toast(String s) { toast = s; toastAt = System.currentTimeMillis(); }
    private static int refreshRate() {
        try {
            // the monitor the game window is on: its fullscreen monitor, else the one holding the window's centre
            // (borderless and windowed), else the primary. Caps and the guard never sit under that screen's refresh.
            Class<?> g = Exp.lw("org.lwjgl.glfw.GLFW");
            Object mc = Hud.client(), w = mc == null ? null : Refl.method(mc, "method_22683").invoke(mc);
            long win = w == null ? 0 : (Long) Refl.method(w, "method_4490").invoke(w);
            java.lang.reflect.Method vm = g.getMethod("glfwGetVideoMode", long.class);
            long mon = win == 0 ? 0 : (Long) g.getMethod("glfwGetWindowMonitor", long.class).invoke(null, win);
            if (mon == 0 && win != 0) {
                int[] wx = new int[1], wy = new int[1], ww = new int[1], wh = new int[1], mx = new int[1], my = new int[1];
                g.getMethod("glfwGetWindowPos", long.class, int[].class, int[].class).invoke(null, win, wx, wy);
                g.getMethod("glfwGetWindowSize", long.class, int[].class, int[].class).invoke(null, win, ww, wh);
                int cx = wx[0] + ww[0] / 2, cy = wy[0] + wh[0] / 2;
                Object mons = g.getMethod("glfwGetMonitors").invoke(null);
                int n = mons == null ? 0 : (Integer) mons.getClass().getMethod("remaining").invoke(mons);
                java.lang.reflect.Method get = mons == null ? null : mons.getClass().getMethod("get", int.class), pos = g.getMethod("glfwGetMonitorPos", long.class, int[].class, int[].class);
                for (int i = 0; i < n && mon == 0; i++) {
                    long m = (Long) get.invoke(mons, i);
                    Object mode = vm.invoke(null, m);
                    if (mode == null) continue;
                    pos.invoke(null, m, mx, my);
                    int mw = (Integer) mode.getClass().getMethod("width").invoke(mode), mh = (Integer) mode.getClass().getMethod("height").invoke(mode);
                    if (cx >= mx[0] && cx < mx[0] + mw && cy >= my[0] && cy < my[0] + mh) mon = m;
                }
            }
            if (mon == 0) mon = (Long) g.getMethod("glfwGetPrimaryMonitor").invoke(null);
            Object mode = vm.invoke(null, mon);
            int r = mode == null ? 0 : (Integer) mode.getClass().getMethod("refreshRate").invoke(mode);
            return r > 0 ? r : 60;
        } catch (Throwable t) { return 60; }
    }
    private static void drawToast(Object ctx, int w, long now) throws Exception {
        Ui.frame(ctx);
        float t = (now - toastAt) / 4000f, a = Math.min(1, Math.min(t * 8, (1 - t) * 6));
        float prev = Ui.alpha; Ui.alpha = a;
        try {
            float tw = Ui.width(toast, 0.62f) + 16, x = w / 2f - tw / 2, y = 8 - (1 - a) * 4;
            Ui.rrect(x, y, x + tw, y + 13, 6.5f, 0xD9101114);
            Ui.text(toast, x + 8, y + 4, 0xFFE8EAED, 0.62f);
        } finally { Ui.alpha = prev; }
    }

    // ------------------------------------------------------------------ vanilla options
    static final int[] ENTITY_DIST = { 50, 75, 100, 125, 150, 200, 250, 300, 400, 500 };
    private static Object option(String getter) throws Exception {
        Object opts = Refl.field(Hud.client(), "field_1690").get(Hud.client());
        return Refl.method(opts, getter).invoke(opts);
    }
    private static Object get(Object opt) throws Exception { return Refl.method(opt, "method_41753").invoke(opt); }
    private static void set(Object opt, Object v) throws Exception {
        Refl.method(opt, "method_41748", Object.class).invoke(opt, v);
        Object opts = Refl.field(Hud.client(), "field_1690").get(Hud.client());
        Refl.method(opts, "method_1640").invoke(opts);   // options.write()
    }
    /** Entity render distance in percent. */
    static int entityDistance() { try { return (int) Math.round(((Number) get(option("method_42517"))).doubleValue() * 100); } catch (Throwable t) { return -1; } }
    static void stepEntityDistance(int dir) {
        try {
            int cur = entityDistance(), i = 0;
            while (i < ENTITY_DIST.length - 1 && ENTITY_DIST[i] < cur) i++;
            if (ENTITY_DIST[i] != cur && dir < 0) i++;   // between two steps: the first step down lands on the lower one
            i = Math.max(0, Math.min(ENTITY_DIST.length - 1, i + dir));
            set(option("method_42517"), ENTITY_DIST[i] / 100.0);
        } catch (Throwable t) { System.out.println("[Orbit] entity distance: " + t); }
    }
    /** An enum option's value name (particles, clouds), or "?". */
    static String enumName(String getter) {
        try { Object v = get(option(getter)); return pretty(((Enum<?>) v).name()); } catch (Throwable t) { return "?"; }
    }
    static void stepEnum(String getter, int dir) {
        try {
            Object opt = option(getter);
            Enum<?> v = (Enum<?>) get(opt);
            Object[] all = v.getDeclaringClass().getEnumConstants();
            set(opt, all[Math.floorMod(v.ordinal() + dir, all.length)]);
        } catch (Throwable t) { System.out.println("[Orbit] option " + getter + ": " + t); }
    }
    /** An enum option's ordinal, or -1. */
    static int enumOrdinal(String getter) { try { return ((Enum<?>) get(option(getter))).ordinal(); } catch (Throwable t) { System.out.println("[Orbit] option " + getter + ": " + t); return -1; } }
    /** Sets an enum option by ordinal; write=false leaves options.txt alone (a temporary change). */
    static void setEnum(String getter, int ordinal, boolean write) {
        try {
            Object opt = option(getter);
            Object[] all = ((Enum<?>) get(opt)).getDeclaringClass().getEnumConstants();
            if (ordinal < 0 || ordinal >= all.length) return;
            if (write) set(opt, all[ordinal]); else Refl.method(opt, "method_41748", Object.class).invoke(opt, all[ordinal]);
        } catch (Throwable t) { System.out.println("[Orbit] option " + getter + ": " + t); }
    }
    static boolean bool(String getter) { try { return (Boolean) get(option(getter)); } catch (Throwable t) { return false; } }
    static void flip(String getter) { try { Object o = option(getter); set(o, !(Boolean) get(o)); } catch (Throwable t) { System.out.println("[Orbit] option " + getter + ": " + t); } }
    private static String pretty(String n) { String s = n.toLowerCase().replace('_', ' '); return Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    // ------------------------------------------------------------------ mod configs
    /** One setting in a mod's config file: a regex whose group 2 is the value, between groups 1 and 3. */
    record ModOpt(String key, String file, Pattern pat, String on, String off) {
        Path path() { return Path.of("config", file); }
        boolean present() { return Files.exists(path()); }
    }
    static final ModOpt GNETUM = new ModOpt("gnetum", "gnetum.json", Pattern.compile("(\"enabled\"\\s*:\\s*\\{\\s*\"value\"\\s*:\\s*\")(ON|OFF)(\")"), "ON", "OFF");
    static final ModOpt GNETUM_HUD = new ModOpt("gnetumHud", "gnetum.json", Pattern.compile("(\"showHudFps\"\\s*:\\s*\\{\\s*\"value\"\\s*:\\s*\")(ON|OFF)(\")"), "ON", "OFF");
    static final ModOpt GNETUM_FPS = new ModOpt("gnetumFps", "gnetum.json", Pattern.compile("(\"maxFps\"\\s*:\\s*)(\\d+)()"), null, null);
    static final ModOpt CULL = new ModOpt("entityCulling", "entityculling.json", Pattern.compile("(\"skipEntityCulling\"\\s*:\\s*)(true|false)()"), "false", "true");
    static final ModOpt CULL_BE = new ModOpt("blockEntityCulling", "entityculling.json", Pattern.compile("(\"skipBlockEntityCulling\"\\s*:\\s*)(true|false)()"), "false", "true");
    static final ModOpt PARTICLE_DIST = new ModOpt("particleDist", "particle_core_config.toml", Pattern.compile("(particleRenderDistanceMultiplier\\s*=\\s*)([0-9.]+)()"), null, null);
    static final ModOpt SODIUM_CULL = new ModOpt("sodiumCull", "sodium-options.json", Pattern.compile("(\"use_entity_culling\"\\s*:\\s*)(true|false)()"), "true", "false");
    static final ModOpt SODIUM_FOG = new ModOpt("sodiumFog", "sodium-options.json", Pattern.compile("(\"use_fog_occlusion\"\\s*:\\s*)(true|false)()"), "true", "false");
    static final ModOpt SODIUM_ANIM = new ModOpt("sodiumAnim", "sodium-options.json", Pattern.compile("(\"animate_only_visible_textures\"\\s*:\\s*)(true|false)()"), "true", "false");
    static final ModOpt SODIUM_AHEAD = new ModOpt("sodiumAhead", "sodium-options.json", Pattern.compile("(\"cpu_render_ahead_limit\"\\s*:\\s*)(\\d+)()"), null, null);
    static final ModOpt[] MODS = { GNETUM, GNETUM_HUD, GNETUM_FPS, CULL, CULL_BE, PARTICLE_DIST, SODIUM_CULL, SODIUM_FOG, SODIUM_ANIM, SODIUM_AHEAD };
    static final int[] GNETUM_FPS_STEPS = { 20, 30, 45, 60, 90, 120, 144 };
    static final String[] PARTICLE_STEPS = { "0.25", "0.5", "0.75", "1.0" };

    private static final java.util.Map<String, String> modCache = new java.util.HashMap<>();
    /** The option's current value in its file (cached; refresh() re-reads), or null if the file or key is missing. */
    static String mod(ModOpt o) {
        if (modCache.containsKey(o.key)) return modCache.get(o.key);
        String v = null;
        try { if (o.present()) { Matcher m = o.pat.matcher(Files.readString(o.path())); if (m.find()) v = m.group(2); } } catch (Exception ignored) {}
        modCache.put(o.key, v);
        return v;
    }
    static boolean modOn(ModOpt o) { return o.on.equals(mod(o)); }
    static void refresh() { modCache.clear(); }
    /** Puts a file value back exactly (no hud.properties change): an experiment's undo. */
    static void restoreMod(ModOpt o, String value) { if (write(o, value)) modCache.put(o.key, value); }
    /** Writes the value into the mod's file and remembers it (perf.mod.<key>) so the next start re-applies it. */
    static void setMod(ModOpt o, String value) {
        if (write(o, value)) { modCache.put(o.key, value); Hud.put("perf", "mod." + o.key, value); Hud.save(); }
    }
    private static boolean write(ModOpt o, String value) {
        try {
            if (!o.present()) return false;
            String s = Files.readString(o.path());
            Matcher m = o.pat.matcher(s);
            if (!m.find()) return false;
            if (m.group(2).equals(value)) return true;
            String out = s.substring(0, m.start(2)) + value + s.substring(m.end(2));
            Path tmp = o.path().resolveSibling(o.file + ".orbit-tmp");
            Files.writeString(tmp, out);
            Files.move(tmp, o.path(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (Exception e) { System.out.println("[Orbit] " + o.file + " not written: " + e); return false; }
    }
    /** premain: puts the values chosen in the Right Shift menu back into the mods' files before the mods load them. */
    static void applyModConfigs() {
        int n = 0;
        for (ModOpt o : MODS) {
            String want = BOOT.getProperty("perf.mod." + o.key);
            if (want != null && !want.isEmpty() && want.matches("[A-Za-z0-9.]{1,8}") && write(o, want)) n++;
        }
        if (n > 0) System.out.println("[Orbit] performance: " + n + " mod setting(s) applied");
    }
}
