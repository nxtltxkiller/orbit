package orbit.agent;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Built-in waypoints (HUD module "Waypoints"). Markers float over the world with an icon, name and distance, stick to
 * the screen edge with an arrow when off screen, merge into one "N waypoints" label when they overlap (clumps; look at
 * a clump to fan it out), and grow when you zoom. Waypoints live in groups (folders) you can hide or collapse, can be
 * locked (survive "Delete unlocked"), and can be block waypoints: blocks marked with M, saved and named. A Death
 * waypoint drops where you die. Overworld/Nether waypoints mirror at x/8 or x*8.
 *
 * Also two QoL toggles: Toggle sneak (holds the sneak key until pressed again) and no sign editor popup (traps).
 *
 * Saved per server and dimension in config/orbit/waypoints.txt (old lines still load; new fields are appended) and
 * config/orbit/waypoint-groups.txt. Only uses your own position: nothing is sent anywhere.
 */
public final class Waypoints {
    private Waypoints() {}

    static final int KEY = 78;   // N: open the menu
    static int key() { return (int) Hud.f("waypoints", "key", KEY); }
    static int markKey() { return (int) Hud.f("waypoints", "markKey", 77); }
    private static int bind(String k, int def) { return (int) Hud.f("waypoints", k, def); }
    private static boolean opt(String k, boolean def) { return Hud.b("waypoints", k, def); }
    private static void set(String k, Object v) { Hud.put("waypoints", k, v); Hud.save(); }

    private static final int[] COLORS = { 0xFF2742, 0xFF7A3C, 0xFFD23C, 0x5CFF7A, 0x3FE8C8, 0x3CA8FF, 0x6C7BFF, 0xB45CFF, 0xFF5CC8, 0xFFFFFF, 0x9AA0AC, 0xA8743C };
    static final String GENERAL = "General", DEATHS = "Deaths";
    private static final String[] ICONS = { "Dot", "Home", "Star", "Skull", "Flag", "Pickaxe", "Sword", "Chest" };
    private static final int I_SKULL = 3, I_CHEST = 7;

    static final class Wp {
        String place, name, group = GENERAL;
        double x, y, z;
        int color, icon;
        boolean hidden, locked;
        int[] blocks;   // block waypoint: x,y,z triples; null for a point
        Wp(String place, String name, double x, double y, double z, int color) { this.place = place; this.name = name; this.x = x; this.y = y; this.z = z; this.color = color; }
        boolean isBlock() { return blocks != null && blocks.length >= 3; }
    }
    static final class Group { String name; boolean hidden, collapsed; Group(String n) { name = n; } }
    private static final List<Wp> all = new ArrayList<>();
    private static final List<Group> groups = new ArrayList<>();
    private static boolean loaded;
    private static final Path FILE = Path.of("config", "orbit", "waypoints.txt"), GFILE = Path.of("config", "orbit", "waypoint-groups.txt");

    private static Group findGroup(String n) { for (Group g : groups) if (g.name.equals(n)) return g; return null; }
    private static Group group(String n) { Group g = findGroup(n); if (g == null) { g = new Group(n); groups.add(g); } return g; }
    private static boolean visible(Wp w) { Group g = findGroup(w.group); return !w.hidden && (g == null || !g.hidden); }

    private static Method getX, getY, getZ, eyeY, yaw, pitch, worldKey, keyValue, fov, optValue;
    private static java.lang.reflect.Field optionsField, worldField;

    private static void init(Object player) throws Exception {
        if (getX != null) return;
        ClassLoader cl = player.getClass().getClassLoader();
        Class<?> entity = Class.forName("net.minecraft.class_1297", false, cl);
        getX = entity.getMethod("method_23317"); getY = entity.getMethod("method_23318"); getZ = entity.getMethod("method_23321");
        eyeY = entity.getMethod("method_23320"); yaw = entity.getMethod("method_36454"); pitch = entity.getMethod("method_36455");
        worldField = Hud.client().getClass().getField("field_1687");   // MinecraftClient.world
        worldKey = Class.forName("net.minecraft.class_1937", false, cl).getMethod("method_27983");
        keyValue = Class.forName("net.minecraft.class_5321", false, cl).getMethod("method_29177");
        Class<?> opts = Class.forName("net.minecraft.class_315", false, cl);
        optionsField = Hud.client().getClass().getField("field_1690");
        fov = opts.getMethod("method_41808");
        optValue = Class.forName("net.minecraft.class_7172", false, cl).getMethod("method_41753");
        gameRenderer = Hud.client().getClass().getField("field_1773");
        getCamera = Class.forName("net.minecraft.class_757", false, cl).getMethod("method_19418");
        Class<?> cam = Class.forName("net.minecraft.class_4184", false, cl), v3 = Class.forName("net.minecraft.class_243", false, cl);
        camPos = cam.getMethod("method_71156"); camPitch = cam.getMethod("method_19329"); camYaw = cam.getMethod("method_19330");
        vx = v3.getField("field_1352"); vy = v3.getField("field_1351"); vz = v3.getField("field_1350");
        worldHook(cl);
    }
    private static java.lang.reflect.Field gameRenderer, vx, vy, vz;
    private static Method getCamera, camPos, camPitch, camYaw;
    /** The render camera: interpolated every frame, bobbing-free eye, third person aware. { x, y, z, yaw, pitch } */
    private static double[] cam() throws Exception {
        Object c = getCamera.invoke(gameRenderer.get(Hud.client())), p = camPos.invoke(c);
        return new double[] { vx.getDouble(p), vy.getDouble(p), vz.getDouble(p), (Float) camYaw.invoke(c), (Float) camPitch.invoke(c) };
    }

    // ------------------------------------------------------------------ outlines in the 3D world pass
    // Drawn with the game's own line pipeline (the one the block outline uses) from Fabric's world-render event, so the
    // frame is depth-correct and moves with the camera every frame: no tick-rate jitter, no bobbing drift, no HUD cache.
    private static volatile List<double[]> outlines = new ArrayList<>();
    private static volatile long outlinesAt;   // HUD hidden (F1, HUD off, module off): the list goes stale and stops drawing   // { bx, by, bz, rgb } from the last HUD frame
    private static boolean worldOk;
    private static Method wMatrices, wConsumers, wState, linesLayer, getBuffer, drawLayer, cuboid, drawOutline, window, lineScale;
    private static java.lang.reflect.Field stateCam, camVec;
    private static void worldHook(ClassLoader cl) {
        try {
            Class<?> ctx = Class.forName("net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext", false, cl);
            wMatrices = ctx.getMethod("matrices"); wConsumers = ctx.getMethod("consumers"); wState = ctx.getMethod("worldState");
            stateCam = Class.forName("net.minecraft.class_11658", false, cl).getField("field_63082");
            camVec = Class.forName("net.minecraft.class_12075", false, cl).getField("field_63078");
            Class<?> layer = Class.forName("net.minecraft.class_1921", false, cl), vcp = Class.forName("net.minecraft.class_4597", false, cl);
            linesLayer = Class.forName("net.minecraft.class_12249", false, cl).getMethod("method_76015");
            getBuffer = vcp.getMethod("method_73477", layer);
            drawLayer = Class.forName("net.minecraft.class_4597$class_4598", false, cl).getMethod("method_22994", layer);
            cuboid = Class.forName("net.minecraft.class_259", false, cl).getMethod("method_1081", double.class, double.class, double.class, double.class, double.class, double.class);
            drawOutline = Class.forName("net.minecraft.class_9974", false, cl).getMethod("method_62296", Class.forName("net.minecraft.class_4587", false, cl),
                    Class.forName("net.minecraft.class_4588", false, cl), Class.forName("net.minecraft.class_265", false, cl), double.class, double.class, double.class, int.class, float.class);
            window = Hud.client().getClass().getMethod("method_22683");
            lineScale = Class.forName("net.minecraft.class_1041", false, cl).getMethod("method_75291");
            Class<?> ev = Class.forName("net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents", true, cl);
            Class<?> li = Class.forName("net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents$EndMain", false, cl);
            Object listener = java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { li }, (proxy, m, a) -> {
                switch (m.getName()) {
                    case "endMain" -> world(a[0]);
                    case "hashCode" -> { return System.identityHashCode(proxy); }
                    case "equals" -> { return proxy == a[0]; }
                    case "toString" -> { return "Orbit waypoint outlines"; }
                }
                return null;
            });
            Class.forName("net.fabricmc.fabric.api.event.Event", false, cl).getMethod("register", Object.class).invoke(ev.getField("END_MAIN").get(null), listener);
            worldOk = true;
        } catch (Throwable t) { System.out.println("[Orbit] waypoint world outlines off, drawing on the HUD: " + t); }
    }
    private static boolean worldFailed, worldLogged;
    private static void world(Object ctx) {
        List<double[]> list = outlines;
        if (!worldLogged) { worldLogged = true; System.out.println("[Orbit] waypoint world pass live (" + list.size() + ")"); }
        if (list.isEmpty() || worldFailed || System.nanoTime() - outlinesAt > 250_000_000L) return;
        try {
            Object ms = wMatrices.invoke(ctx), vcp = wConsumers.invoke(ctx), layer = linesLayer.invoke(null);
            Object c = camVec.get(stateCam.get(wState.invoke(ctx)));
            double cx = vx.getDouble(c), cy = vy.getDouble(c), cz = vz.getDouble(c);
            float lw = (Float) lineScale.invoke(window.invoke(Hud.client()));
            Object buf = getBuffer.invoke(vcp, layer);
            for (double[] t : list) {
                double[] o = shape(t[0], t[1], t[2]);
                if (o == null) o = new double[] { 0, 0, 0, 1, 1, 1 };
                // A sliver at the top of the block's real shape: its two rims sit a hair apart and read as one frame.
                Object top = cuboid.invoke(null, o[0], o[4] + 0.002, o[2], o[3], o[4] + 0.004, o[5]);
                int rgb = bright((int) t[3]);
                drawOutline.invoke(null, ms, buf, top, t[0] - cx, t[1] - cy, t[2] - cz, 0x40000000 | rgb, lw * 6f);   // soft halo
                drawOutline.invoke(null, ms, buf, top, t[0] - cx, t[1] - cy, t[2] - cz, 0xFF000000 | rgb, lw * 2.5f);
            }
        } catch (Throwable t) {
            worldFailed = true; worldOk = false;
            System.out.println("[Orbit] waypoint world outlines error, drawing on the HUD: " + t);
        }
    }
    private static double px(Object p) throws Exception { return (Double) getX.invoke(p); }
    private static double py(Object p) throws Exception { return (Double) getY.invoke(p); }
    private static double pz(Object p) throws Exception { return (Double) getZ.invoke(p); }

    /** "server|dimension": waypoints only show where they were made. */
    private static String place(Object player) {
        String dim = "?";
        try { dim = String.valueOf(keyValue.invoke(worldKey.invoke(worldField.get(Hud.client())))); } catch (Throwable ignored) {}
        String server = Fight.ready ? Fight.server() : "";
        return (server.isEmpty() ? "local" : server) + "|" + dim;
    }

    /** Where a waypoint is drawn: its point, or the middle of its blocks. */
    private record Shown(Wp w, double x, double y, double z, boolean mirrored) {}
    private static Shown at(Wp w) {
        if (!w.isBlock()) return new Shown(w, w.x, w.y, w.z, false);
        double sx = 0, sy = 0, sz = 0; int n = w.blocks.length / 3;
        for (int i = 0; i + 2 < w.blocks.length; i += 3) { sx += w.blocks[i]; sy += w.blocks[i + 1]; sz += w.blocks[i + 2]; }
        return new Shown(w, sx / n + 0.5, sy / n, sz / n + 0.5, false);
    }
    /** Waypoints to show here: this place's, plus (when on) the paired Overworld/Nether ones at x/8 or x*8, marked. */
    private static List<Shown> shownHere(String here) {
        List<Shown> out = new ArrayList<>();
        boolean mirror = opt("mirror", true);
        int bar = here.lastIndexOf('|');
        String server = bar < 0 ? here : here.substring(0, bar), dim = bar < 0 ? "" : here.substring(bar + 1);
        String pair = dim.endsWith("overworld") ? server + "|minecraft:the_nether" : dim.endsWith("the_nether") ? server + "|minecraft:overworld" : null;
        double k = dim.endsWith("the_nether") ? 1 / 8.0 : 8.0;
        for (Wp w : all) {
            if (w.place.equals(here)) out.add(at(w));
            else if (mirror && pair != null && w.place.equals(pair) && !w.name.equals("Death") && !w.isBlock()) out.add(new Shown(w, Math.floor(w.x * k) + 0.5, w.y, Math.floor(w.z * k) + 0.5, true));
        }
        return out;
    }

    // ------------------------------------------------------------------ saving
    private static void load() {
        if (loaded) return;
        loaded = true;
        if (Files.exists(GFILE)) {
            try {
                for (String l : Files.readAllLines(GFILE, StandardCharsets.UTF_8)) {
                    String[] p = l.split("\t");
                    if (p.length == 0 || p[0].isBlank()) continue;
                    Group g = group(p[0]);
                    g.hidden = p.length > 1 && "1".equals(p[1]);
                    g.collapsed = p.length > 2 && "1".equals(p[2]);
                }
            } catch (Exception e) { groupsFailed = true; System.out.println("[Orbit] waypoint groups not read: " + e); }
        }
        if (findGroup(GENERAL) == null) groups.add(0, new Group(GENERAL));
        if (!Files.exists(FILE)) return;
        List<String> lines;
        try { lines = Files.readAllLines(FILE, StandardCharsets.UTF_8); }
        catch (Exception e) { loadFailed = true; System.out.println("[Orbit] waypoints not read (file left untouched): " + e); return; }
        for (String l : lines) {   // one bad line is skipped, never the rest of the file
            String[] p = l.split("\t");
            if (p.length < 6) continue;
            try {
                // place, name, x, y, z, colour, [hidden|-], [group], [icon], [lock|-], [blocks x,y,z;x,y,z|-]
                Wp w = new Wp(p[0], p[1], Double.parseDouble(p[2]), Double.parseDouble(p[3]), Double.parseDouble(p[4]), Integer.parseUnsignedInt(p[5], 16));
                w.hidden = p.length > 6 && "hidden".equals(p[6]);
                if (p.length > 7 && !p[7].isBlank()) w.group = p[7];
                if (p.length > 8) w.icon = Math.max(0, Math.min(ICONS.length - 1, Integer.parseInt(p[8].trim())));
                w.locked = p.length > 9 && "lock".equals(p[9]);
                if (p.length > 10 && !"-".equals(p[10]) && !p[10].isBlank()) {
                    String[] bs = p[10].split(";");
                    int[] b = new int[bs.length * 3];
                    for (int i = 0; i < bs.length; i++) { String[] c = bs[i].split(","); b[i * 3] = Integer.parseInt(c[0]); b[i * 3 + 1] = Integer.parseInt(c[1]); b[i * 3 + 2] = Integer.parseInt(c[2]); }
                    w.blocks = b;
                }
                group(w.group);
                all.add(w);
            } catch (RuntimeException e) { skipped.add(l); System.out.println("[Orbit] waypoint line skipped: " + l); }
        }
    }
    /** Read failed: never overwrite the file with an empty list. Lines that didn't parse are written back as they were. */
    private static boolean loadFailed, groupsFailed;
    private static final List<String> skipped = new ArrayList<>();
    private static String clean(String s) { return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }
    private static void save() {
        if (!loadFailed) try {
            StringBuilder b = new StringBuilder();
            for (String l : skipped) b.append(l).append('\n');
            for (Wp w : all) {
                b.append(w.place).append('\t').append(clean(w.name)).append('\t').append(String.format(Locale.ROOT, "%.2f\t%.2f\t%.2f", w.x, w.y, w.z)).append('\t').append(Integer.toHexString(w.color))
                 .append('\t').append(w.hidden ? "hidden" : "-").append('\t').append(clean(w.group)).append('\t').append(w.icon).append('\t').append(w.locked ? "lock" : "-").append('\t');
                if (w.isBlock()) for (int i = 0; i + 2 < w.blocks.length; i += 3) b.append(i == 0 ? "" : ";").append(w.blocks[i]).append(',').append(w.blocks[i + 1]).append(',').append(w.blocks[i + 2]);
                else b.append('-');
                b.append('\n');
            }
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, b, StandardCharsets.UTF_8);
        } catch (Exception e) { System.out.println("[Orbit] waypoints not saved: " + e); }
        if (!groupsFailed) try {
            StringBuilder b = new StringBuilder();
            for (Group g : groups) b.append(clean(g.name)).append('\t').append(g.hidden ? 1 : 0).append('\t').append(g.collapsed ? 1 : 0).append('\n');
            Files.createDirectories(GFILE.getParent());
            Files.writeString(GFILE, b, StandardCharsets.UTF_8);
        } catch (Exception e) { System.out.println("[Orbit] waypoint groups not saved: " + e); }
    }

    // ------------------------------------------------------------------ keys, death, quick add
    /** N pressed in game (and the test hook): the Waypoints screen. */
    static void key(Object player) {
        try { if (player == null) return; init(player); load(); open(player); } catch (Throwable t) { System.out.println("[Orbit] waypoints screen: " + t); }
    }
    /** The Waypoints card's gear in the Right Shift menu: the settings page. */
    static void openSettings() {
        try {
            Hud.save();
            Object p = Refl.field(Hud.client(), "field_1724").get(Hud.client());
            if (p == null) return;
            init(p); load();
            view = V_SETTINGS;
            open(p);
        } catch (Throwable t) { System.out.println("[Orbit] waypoint settings: " + t); }
    }

    /** Every Waypoints key, in game with no screen open. True when the key was ours. */
    static boolean hotkey(Object player, int key, int mods) {
        if (player == null || key <= 0) return false;
        try {
            if (key == bind("sneakKey", -1)) {
                if (!opt("sneak", true)) flash("Toggle sneak is off in Waypoints settings");
                else { sneakOn = !sneakOn; flash(sneakOn ? "Sneak toggled on" : "Sneak toggled off"); }
                return true;
            }
            if (key == bind("signKey", -1)) { boolean v = !opt("noSign", false); set("noSign", v); flash(v ? "Sign editor won't pop up" : "Sign editor pops up again"); return true; }
            if (!Hud.b("waypoints", "on", true)) return false;
            init(player); load();
            if (key == markKey()) { mark(player, (mods & 1) != 0); return true; }
            if (key == key()) { open(player); return true; }
            if (key == bind("createKey", 74)) { quickAdd(player); return true; }
            if (key == bind("hideKey", -1)) { boolean v = !opt("hideAll", false); set("hideAll", v); flash(v ? "Waypoints hidden" : "Waypoints shown"); return true; }
            if (key == bind("purgeKey", -1)) {
                String here = place(player);
                int n = unlockedHere(here);
                if (n == 0) flash("No unlocked waypoints here");
                else if (System.currentTimeMillis() - purgeArmed < 3000) { purgeArmed = 0; purge(here); }
                else { purgeArmed = System.currentTimeMillis(); flash("Press again to delete " + n + " unlocked waypoint" + (n == 1 ? "" : "s")); }
                return true;
            }
        } catch (Throwable t) { System.out.println("[Orbit] waypoint key: " + t); }
        return false;
    }
    private static void quickAdd(Object player) throws Exception {
        add(player, null, Math.floor(px(player)) + 0.5, Math.floor(py(player)), Math.floor(pz(player)) + 0.5, -1);
        flash = flash + "  ·  " + keyLabel(key()) + " to edit";
    }
    private static long purgeArmed;
    private static int unlockedHere(String here) { int n = 0; for (Wp w : all) if (w.place.equals(here) && !w.locked) n++; return n; }
    private static void purge(String here) {
        int n = unlockedHere(here);
        all.removeIf(w -> w.place.equals(here) && !w.locked);
        if (guide != null && !all.contains(guide.w)) guide = null;
        save();
        flash("Deleted " + n + " unlocked waypoint" + (n == 1 ? "" : "s"));
    }

    /** From Fight when you die: one Death waypoint per place, the newest (a locked one stays). */
    static void death(Object player) {
        try {
            if (!opt("death", true)) return;
            init(player); load();
            String here = place(player);
            all.removeIf(w -> w.place.equals(here) && w.name.equals("Death") && !w.locked);
            Wp w = new Wp(here, "Death", px(player), py(player), pz(player), 0xFF3030);
            w.icon = I_SKULL; w.group = DEATHS; group(DEATHS);
            all.add(w);
            save();
        } catch (Throwable ignored) {}
    }

    private static String flash;
    private static long flashAt;
    private static void flash(String s) { flash = s; flashAt = System.currentTimeMillis(); }
    private static boolean flashing() { return flash != null && System.currentTimeMillis() - flashAt < 2500; }

    private static Shown guide;
    private static String guidePlace = "";
    private static int lastColor = 0x3FE8C8;
    private static void add(Object player, String name, double x, double y, double z, int color) {
        String here = place(player);
        int n = 1;
        for (Wp w : all) if (w.place.equals(here)) n++;
        Wp w = new Wp(here, name == null || name.isBlank() ? "Waypoint " + n : clean(name.trim()), x, y, z, color >= 0 ? color : COLORS[(n - 1) % COLORS.length]);
        all.add(w);
        save();
        flash("Added " + w.name + "  " + (int) Math.floor(x) + " " + (int) Math.floor(y) + " " + (int) Math.floor(z));
    }
    private static Method raycast, hitType, blockPos, bx, by, bz;
    /** The block you are looking at, up to 160 blocks away (for marking traps), or null. */
    private static int[] lookedAt(Object player) throws Exception {
        if (raycast == null) {
            ClassLoader cl = player.getClass().getClassLoader();
            raycast = Class.forName("net.minecraft.class_1297", false, cl).getMethod("method_5745", double.class, float.class, boolean.class);
            hitType = Class.forName("net.minecraft.class_239", false, cl).getMethod("method_17783");
            blockPos = Class.forName("net.minecraft.class_3965", false, cl).getMethod("method_17777");
            Class<?> v = Class.forName("net.minecraft.class_2382", false, cl);
            bx = v.getMethod("method_10263"); by = v.getMethod("method_10264"); bz = v.getMethod("method_10260");
        }
        Object hit = raycast.invoke(player, 160.0, 1f, false);
        if (hit == null || !"BLOCK".equals(String.valueOf(hitType.invoke(hit)))) return null;
        Object p = blockPos.invoke(hit);
        return new int[] { (Integer) bx.invoke(p), (Integer) by.invoke(p), (Integer) bz.invoke(p) };
    }

    // ------------------------------------------------------------------ block marks (M): a selection you can save as a block waypoint
    private record Mark(String place, int x, int y, int z, int color) {}
    private static final List<Mark> marks = new ArrayList<>();
    static void mark(Object player, boolean clear) {
        try {
            if (player == null) return;
            init(player);
            String here = place(player);
            if (clear) { marks.removeIf(m -> m.place.equals(here)); flash("Block marks cleared"); return; }
            int[] bp = lookedAt(player);
            if (bp == null) { flash("Look at a block to mark it"); return; }
            if (marks.removeIf(m -> m.place.equals(here) && m.x == bp[0] && m.y == bp[1] && m.z == bp[2])) return;
            marks.add(new Mark(here, bp[0], bp[1], bp[2], lastColor));
            int n = marksHere(here);
            if (n == 1 || n % 5 == 0) flash(n + " block" + (n == 1 ? "" : "s") + " marked  ·  save them as a waypoint in the " + keyLabel(key()) + " menu");
        } catch (Throwable t) { System.out.println("[Orbit] block mark: " + t); }
    }
    private static int marksHere(String here) { int n = 0; for (Mark m : marks) if (m.place.equals(here)) n++; return n; }

    // ------------------------------------------------------------------ per frame: toggle sneak, sign editor popup
    private static boolean sneakOn, sneakHeld;
    private static Object sneakKeyObj, lastSign;
    private static Method setPressedM, setScreenM;
    /** From Hud.render every frame. */
    static void tick() {
        try {
            Object mc = Hud.client();
            if (mc == null) return;
            Object screen = Refl.field(mc, "field_1755").get(mc);
            boolean want = sneakOn && opt("sneak", true) && Refl.field(mc, "field_1687").get(mc) != null;
            if (want || sneakHeld) {
                if (sneakKeyObj == null) { Object o = Refl.field(mc, "field_1690").get(mc); sneakKeyObj = Refl.field(o, "field_1832").get(o); setPressedM = Refl.method(sneakKeyObj, "method_23481", boolean.class); }
                if (want && screen == null) { setPressedM.invoke(sneakKeyObj, true); sneakHeld = true; }
                else if (!want) { setPressedM.invoke(sneakKeyObj, false); sneakHeld = false; }
            }
            if (screen != null && screen != lastSign && opt("noSign", false) && isSignEditor(screen)) {
                lastSign = screen;
                if (setScreenM == null) setScreenM = Refl.method(mc, "method_1507", Class.forName("net.minecraft.class_437", false, mc.getClass().getClassLoader()));
                setScreenM.invoke(mc, (Object) null);   // closing sends the sign as it is (blank): the sign stays placed
            }
        } catch (Throwable t) { if (!tickFailed) { tickFailed = true; System.out.println("[Orbit] waypoint tick: " + t); } }
    }
    private static boolean tickFailed;
    private static boolean isSignEditor(Object s) {
        for (Class<?> c = s.getClass(); c != null; c = c.getSuperclass()) {
            String n = c.getName();
            if (n.endsWith(".class_7743") || n.endsWith(".class_498") || n.endsWith(".class_7744") || n.contains("SignEditScreen")) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ the world markers
    private static double[] dir(Object player, double x, double y, double z) throws Exception {
        double[] c = cam();
        return new double[] { x - c[0], y + 1 - c[1], z - c[2] };
    }
    /** Only the top face is outlined (corners with the y bit set), so the marker sits on the block like a bright frame. */
    private static final int[][] EDGES = { {2,3},{3,7},{7,6},{6,2} };
    private static List<double[]> queue = new ArrayList<>();
    private static void box(Object player, Shown sh, double[] r, double[] u, double[] f, double F, int W, int H) throws Exception {
        double bx = Math.floor(sh.x), by = Math.floor(sh.y), bz = Math.floor(sh.z);
        if (far(player, bx, bz)) return;
        if (shape(bx, by, bz) == null && shape(bx, by - 1, bz) != null) by--;   // saved at your feet (empty cell): the block you stood on
        box(player, bx, by, bz, 0xE0000000 | sh.w.color, 1.5f, r, u, f, F, W, H);
    }
    private static boolean far(Object player, double bx, double bz) throws Exception {
        return Math.abs(bx + 0.5 - px(player)) > 64 || Math.abs(bz + 0.5 - pz(player)) > 64;   // ponytail: 64-block cap, it's a trap/build aid
    }
    private static java.lang.reflect.Constructor<?> newPos;
    private static Method blockState, outlineShape, shapeEmpty, shapeBox;
    private static final java.lang.reflect.Field[] BB = new java.lang.reflect.Field[6];
    /** The real block's outline there: { minX, minY, minZ, maxX, maxY, maxZ } inside the cell, or null for air/liquid. */
    private static double[] shape(double x, double y, double z) {
        try {
            Object world = worldField.get(Hud.client());
            if (shapeBox == null) {
                ClassLoader cl = world.getClass().getClassLoader();
                Class<?> view = Class.forName("net.minecraft.class_1922", false, cl), pos = Class.forName("net.minecraft.class_2338", false, cl);
                Class<?> vs = Class.forName("net.minecraft.class_265", false, cl), bb = Class.forName("net.minecraft.class_238", false, cl);
                newPos = pos.getConstructor(int.class, int.class, int.class);
                blockState = view.getMethod("method_8320", pos);
                outlineShape = Class.forName("net.minecraft.class_4970$class_4971", false, cl).getMethod("method_26218", view, pos);
                shapeEmpty = vs.getMethod("method_1110");
                String[] n = { "field_1323", "field_1322", "field_1321", "field_1320", "field_1325", "field_1324" };
                for (int i = 0; i < 6; i++) BB[i] = bb.getField(n[i]);
                shapeBox = vs.getMethod("method_1107");
            }
            Object p = newPos.newInstance((int) x, (int) y, (int) z), s = outlineShape.invoke(blockState.invoke(world, p), world, p);
            if ((Boolean) shapeEmpty.invoke(s)) return null;
            Object b = shapeBox.invoke(s);
            double[] o = new double[6];
            for (int i = 0; i < 6; i++) o[i] = BB[i].getDouble(b);
            return o;
        } catch (Throwable t) {
            if (!shapeFailed) { shapeFailed = true; System.out.println("[Orbit] block outline shape: " + t); }
            return null;
        }
    }
    private static boolean shapeFailed;
    /** The waypoint colour lifted to full brightness (dark picks stay their hue, just visible). */
    private static int bright(int rgb) {
        float[] h = java.awt.Color.RGBtoHSB((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, null);
        return java.awt.Color.HSBtoRGB(h[0], h[1], Math.max(0.92f, h[2])) & 0xFFFFFF;
    }
    private static void box(Object player, double bx, double by, double bz, int col, float thick, double[] r, double[] u, double[] f, double F, int W, int H) throws Exception {
        if (far(player, bx, bz)) return;
        if (worldOk) { queue.add(new double[] { bx, by, bz, col & 0xFFFFFF }); return; }
        double[] cm = cam();
        double ex = cm[0], ey = cm[1], ez = cm[2];
        double[] o = shape(bx, by, bz);
        if (o == null) o = new double[] { 0, 0, 0, 1, 1, 1 };
        double[][] c = new double[8][];   // camera space: right, up, forward
        for (int i = 0; i < 8; i++) {
            double dx = bx + o[(i & 1) * 3] - ex, dy = by + o[((i >> 1) & 1) * 3 + 1] - ey, dz = bz + o[((i >> 2) & 1) * 3 + 2] - ez;
            c[i] = new double[] { dx * r[0] + dy * r[1] + dz * r[2], dx * u[0] + dy * u[1] + dz * u[2], dx * f[0] + dy * f[1] + dz * f[2] };
        }
        final double near = 0.05;
        int rgb = bright(col & 0xFFFFFF);
        for (int[] e : EDGES) {
            double[] a = c[e[0]], b = c[e[1]];
            if (a[2] < near && b[2] < near) continue;
            if (a[2] < near || b[2] < near) {   // clip the end behind the camera
                double t = (near - a[2]) / (b[2] - a[2]);
                double[] m = { a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, near };
                if (a[2] < near) a = m; else b = m;
            }
            float x1 = (float) (W / 2.0 + a[0] / a[2] * F), y1 = (float) (H / 2.0 - a[1] / a[2] * F);
            float x2 = (float) (W / 2.0 + b[0] / b[2] * F), y2 = (float) (H / 2.0 - b[1] / b[2] * F);
            Ui.line(x1, y1, x2, y2, thick * 3.2f, 0x38000000 | rgb);   // soft halo so it reads on any block
            Ui.line(x1, y1, x2, y2, thick * 1.5f, 0xFF000000 | rgb);
        }
    }

    /** "Show through walls" off: is a block between your eyes and the waypoint? Sampled every half block, cached 250 ms. */
    private static final Map<Wp, long[]> occl = new IdentityHashMap<>();
    private static boolean occluded(Object player, Shown sh) throws Exception {
        long now = System.currentTimeMillis();
        long[] c = occl.get(sh.w);
        if (c != null && now - c[0] < 250) return c[1] == 1;
        double ex = px(player), ey = (Double) eyeY.invoke(player), ez = pz(player);
        double tx = sh.x, ty = sh.y + 0.5, tz = sh.z, dx = tx - ex, dy = ty - ey, dz = tz - ez, len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        boolean hit = false;
        if (len < 128) {   // ponytail: past 128 blocks counts as visible (unloaded chunks, sampling cost); a real raycast if that matters
            int steps = (int) Math.ceil(len / 0.5), lx = Integer.MIN_VALUE, ly = 0, lz = 0;
            int gx = (int) Math.floor(tx), gy = (int) Math.floor(ty), gz = (int) Math.floor(tz);
            for (int i = 1; i < steps && !hit; i++) {
                double t = i / (double) steps;
                int x = (int) Math.floor(ex + dx * t), y = (int) Math.floor(ey + dy * t), z = (int) Math.floor(ez + dz * t);
                if (x == lx && y == ly && z == lz || x == gx && y == gy && z == gz) continue;
                lx = x; ly = y; lz = z;
                if (shape(x, y, z) != null) hit = true;
            }
        }
        if (occl.size() > 512) occl.clear();
        occl.put(sh.w, new long[] { now, hit ? 1 : 0 });
        return hit;
    }

    private static int luma(int rgb) { return (int) (((rgb >> 16) & 255) * 0.3 + ((rgb >> 8) & 255) * 0.59 + (rgb & 255) * 0.11); }
    private static String distText(double d) { return d < 1000 ? Math.round(d) + "m" : String.format(Locale.ROOT, "%.1fkm", d / 1000); }

    /** One marker on screen this frame. */
    private static final class Mk { Shown s; float sx, sy, ex, ey, a, sc; boolean edge; double dist; }
    private static double normalFov = 70;

    /** The HUD module: markers for this place's waypoints. */
    static void hud(Object ctx, int W, int H, Object player) {
        try {
            if (player == null) return;
            init(player); load();
            Ui.frame(ctx);
            String here = place(player);
            double[] cm = cam();
            double yw = Math.toRadians(cm[3]), pt = Math.toRadians(cm[4]);
            double fx = -Math.sin(yw) * Math.cos(pt), fy = -Math.sin(pt), fz = Math.cos(yw) * Math.cos(pt);
            double rx = -fz, rz = fx, rl = Math.hypot(rx, rz); rx /= rl; rz /= rl;
            double[] r = { rx, 0, rz }, f = { fx, fy, fz };
            double[] u = { r[1] * f[2] - r[2] * f[1], r[2] * f[0] - r[0] * f[2], r[0] * f[1] - r[1] * f[0] };
            double fovDeg = ((Number) optValue.invoke(fov.invoke(optionsField.get(Hud.client())))).doubleValue();
            if (!Hud.zooming) normalFov = fovDeg;
            double F = (H / 2.0) / Math.tan(Math.toRadians(fovDeg) / 2);
            float base = Hud.f("waypoints", "scale", 1f), ls = base;
            if (opt("fovZoom", true)) ls *= (float) Math.max(1, Math.min(3.5, normalFov / fovDeg));   // zoomed in: labels grow
            queue = new ArrayList<>();
            if (!opt("hideAll", false)) {
                String tm = System.getProperty("orbit.test.marks");   // test only: "x,y,z;x,y,z"
                if (tm != null && marks.isEmpty()) for (String s : tm.split(";")) { String[] p = s.split(","); marks.add(new Mark(here, Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), COLORS[3])); }
                for (Mark m : marks) if (m.place.equals(here)) box(player, m.x, m.y, m.z, 0xF0000000 | m.color, 1.5f, r, u, f, F, W, H);
                boolean outline = opt("outline", true), walls = opt("walls", true);
                List<Mk> mks = new ArrayList<>();
                for (Shown sh : shownHere(here)) {
                    Wp w = sh.w;
                    if (!visible(w)) continue;
                    if (w.isBlock()) { for (int i = 0; i + 2 < w.blocks.length; i += 3) box(player, w.blocks[i], w.blocks[i + 1], w.blocks[i + 2], 0xE0000000 | w.color, 1.5f, r, u, f, F, W, H); }
                    else if (outline) box(player, sh, r, u, f, F, W, H);
                    double[] d = dir(player, sh.x, sh.y, sh.z);
                    double cx = d[0] * r[0] + d[1] * r[1] + d[2] * r[2], cy = d[0] * u[0] + d[1] * u[1] + d[2] * u[2], cz = d[0] * f[0] + d[1] * f[1] + d[2] * f[2];
                    Mk m = new Mk();
                    m.s = sh;
                    m.dist = Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
                    if (cz > 0.1) { m.sx = (float) (W / 2.0 + cx / cz * F); m.sy = (float) (H / 2.0 - cy / cz * F); }
                    else { m.sx = (float) (W / 2.0 + Math.signum(cx == 0 ? 1 : cx) * W); m.sy = H / 2f; m.edge = true; }
                    float mg = 14;
                    m.ex = m.sx - W / 2f; m.ey = m.sy - H / 2f;
                    if (m.sx < mg || m.sx > W - mg || m.sy < mg || m.sy > H - mg) {   // keep it on screen, pointing the way
                        m.edge = true;
                        float k = Math.min((W / 2f - mg) / Math.max(1e-3f, Math.abs(m.ex)), (H / 2f - mg) / Math.max(1e-3f, Math.abs(m.ey)));
                        m.sx = W / 2f + m.ex * Math.min(1, k); m.sy = H / 2f + m.ey * Math.min(1, k);
                    }
                    if (!m.edge && !walls && occluded(player, sh)) continue;
                    m.a = (m.edge ? 0.75f : 1f) * (float) Math.max(0.15, Math.min(1, (m.dist - 2) / 6));   // close ones fade so they never sit in your face
                    m.sc = (m.edge ? 0.62f : (float) Math.max(0.5, Math.min(0.68, 0.68 - (m.dist - 20) / 2000))) * ls;
                    mks.add(m);
                }
                drawMarkers(mks, W, H, ls, base);
            }
            outlines = queue; outlinesAt = System.nanoTime();
            drawGuide(W, player);
            notice(W);
            if (flashing()) {
                float fw = Ui.width(flash, 0.7f) + 16;
                Ui.rrect(W / 2f - fw / 2, H - 70, W / 2f + fw / 2, H - 57, 5, 0xE0101114);
                Ui.text(flash, W / 2f - fw / 2 + 8, H - 66.5f, 0xFFF4F5F8, 0.7f);
            }
        } catch (Throwable t) { /* no world yet */ }
    }

    /** Clumps: overlapping labels merge into one "N waypoints" label (nearest name). Looking at a clump fans it out. */
    private static void drawMarkers(List<Mk> mks, int W, int H, float ls, float base) throws Exception {
        mks.sort((a, b) -> Double.compare(a.dist, b.dist));
        boolean clump = opt("clump", true), dist = opt("dist", true);
        float R = Hud.f("waypoints", "clumpPx", 22) * base;
        List<List<Mk>> cl = new ArrayList<>();
        for (Mk m : mks) {
            List<Mk> into = null;
            if (clump && !m.edge) for (List<Mk> c : cl) { Mk a = c.get(0); if (!a.edge && Math.hypot(a.sx - m.sx, a.sy - m.sy) < R) { into = c; break; } }
            if (into != null) into.add(m); else { List<Mk> c = new ArrayList<>(); c.add(m); cl.add(c); }
        }
        for (int i = cl.size() - 1; i >= 0; i--) {   // far first: near ones draw on top
            List<Mk> c = cl.get(i);
            Mk a = c.get(0);
            if (c.size() == 1) { point(a, ls); label(a, text(a, dist), a.sx, a.sy < 22 * ls ? a.sy + 7 * ls : a.sy - 17 * ls, ls, W, true); continue; }
            boolean fan = Hud.zooming || Math.hypot(a.sx - W / 2f, a.sy - H / 2f) < Math.max(R * 1.6f, 20);
            if (fan) {
                for (int k = c.size() - 1; k >= 0; k--) point(c.get(k), ls * 0.85f);
                float row = 12.5f * ls;
                boolean down = a.sy - 17 * ls - row * (c.size() - 1) < 4;
                for (int k = 0; k < c.size(); k++) label(c.get(k), text(c.get(k), dist), a.sx, down ? a.sy + 7 * ls + k * row : a.sy - 17 * ls - k * row, ls, W, k == 0);
            } else {
                point(a, ls);
                float r = 4.5f * ls, bxx = a.sx + r * 0.7f, byy = a.sy - r * 1.3f, br = 3.6f * ls;   // count badge
                Ui.rrect(bxx - br, byy - br, bxx + br, byy + br, br, (Math.round(a.a * 255) << 24) | 0x101114);
                String n = String.valueOf(c.size());
                Ui.text(n, bxx - Ui.width(n, 0.45f * ls) / 2, byy - 1.8f * ls, (Math.round(a.a * 255) << 24) | 0xF4F5F8, 0.45f * ls);
                label(a, c.size() + " waypoints  ·  " + text(a, dist), a.sx, a.sy < 22 * ls ? a.sy + 7 * ls : a.sy - 17 * ls, ls, W, true);
            }
        }
    }
    private static String text(Mk m, boolean dist) { return m.s.w.name + (dist ? "  " + distText(m.dist) : ""); }
    private static void point(Mk m, float s) throws Exception {
        int al = Math.round(m.a * 255);
        Wp w = m.s.w;
        float r = 4.5f * s;
        Ui.rrect(m.sx - r, m.sy - r, m.sx + r, m.sy + r, r * 0.55f, (al << 24) | w.color);
        int ink = (al << 24) | (luma(w.color) > 150 ? 0x101114 : 0xFFFFFF);
        if (w.icon == 0) {
            String ini = w.name.isEmpty() ? "?" : w.name.substring(0, 1).toUpperCase(Locale.ROOT);
            Ui.text(ini, m.sx - Ui.width(ini, 0.55f * s) / 2, m.sy - 2.4f * s, ink, 0.55f * s);
        } else icon(w.icon, m.sx - r * 0.62f, m.sy - r * 0.62f, r * 1.24f, ink, (al << 24) | w.color);
        if (m.edge) {   // a chevron pointing the way
            float len = (float) Math.hypot(m.ex, m.ey);
            if (len > 0.01f) {
                float dx = m.ex / len, dy = m.ey / len, tipX = m.sx + dx * (r + 4 * s), tipY = m.sy + dy * (r + 4 * s), bxx = m.sx + dx * (r + 1.2f * s), byy = m.sy + dy * (r + 1.2f * s);
                Ui.line(bxx - dy * 2.6f * s, byy + dx * 2.6f * s, tipX, tipY, 1.1f * s, (al << 24) | w.color);
                Ui.line(bxx + dy * 2.6f * s, byy - dx * 2.6f * s, tipX, tipY, 1.1f * s, (al << 24) | w.color);
            }
        } else Ui.rrect(m.sx - 0.5f, m.sy - r - 1.5f * s, m.sx + 0.5f, m.sy - r, 0, (Math.round(al * 0.7f) << 24) | w.color);
    }
    private static void label(Mk m, String t, float cx, float ly, float ls, int W, boolean full) throws Exception {
        int al = Math.round(m.a * (full ? 255 : 230));
        float lw = Ui.width(t, m.sc) + 14 * ls, lh = 11 * ls;
        float lx = Math.max(2, Math.min(W - lw - 2, cx - lw / 2));
        Ui.rrect(lx, ly, lx + lw, ly + lh, 4 * ls, (Math.round(al * 0.85f) << 24) | 0x101114);
        Ui.rrect(lx + 4 * ls, ly + 3.5f * ls, lx + 6 * ls, ly + 7.5f * ls, ls, (al << 24) | m.s.w.color);
        Ui.text(t, lx + 9 * ls, ly + (lh - 8 * m.sc) / 2 + 0.5f, (al << 24) | 0xF4F5F8, m.sc);
    }
    /** The small status pill: what's hidden or held right now. */
    private static void notice(int W) throws Exception {
        List<String> on = new ArrayList<>();
        if (opt("hideAll", false)) on.add("Waypoints hidden" + (bind("hideKey", -1) > 0 ? " (" + keyLabel(bind("hideKey", -1)) + ")" : ""));
        if (sneakHeld) on.add("Sneak toggled");
        if (opt("noSign", false)) on.add("Sign editor off");
        if (on.isEmpty()) return;
        String t = String.join("  ·  ", on);
        float w = Ui.width(t, 0.6f) + 14, x = W / 2f - w / 2, y = 6;
        Ui.rrect(x, y, x + w, y + 11, 5.5f, 0xB0101114);
        Ui.text(t, x + 7, y + 3, 0xCCE8EAED, 0.6f);
    }

    // the guide: an arrow at the top of the screen toward the chosen waypoint, until you are there
    private static void drawGuide(int W, Object player) throws Exception {
        Shown gs = guide;
        if (gs == null) return;
        if (!all.contains(gs.w) || !place(player).equals(guidePlace) || gs.mirrored && !opt("mirror", true)) { guide = null; return; }   // portal, server change or mirror off: the arrow would lie
        Wp g = gs.w;
        double dx = gs.x - px(player), dz = gs.z - pz(player), dist = Math.hypot(dx, dz);
        if (dist < 2.5) { flash("You're at " + g.name); guide = null; return; }
        double target = Math.toDegrees(Math.atan2(-dx, dz)), rel = ((target - (Float) yaw.invoke(player)) % 360 + 540) % 360 - 180;
        String[] arrows = { "↑", "↗", "→", "↘", "↓", "↙", "←", "↖" };
        String arrow = arrows[(int) Math.round(((rel + 360) % 360) / 45.0) % 8];
        String label = arrow + "  " + g.name + "  " + Math.round(dist) + "m";
        float lw = Ui.width(label, 0.85f) + 20;
        Ui.rrect(W / 2f - lw / 2, 22, W / 2f + lw / 2, 38, 6, 0xE0101114);
        Ui.rrect(W / 2f - lw / 2, 22, W / 2f - lw / 2 + 3, 38, 1.5f, 0xFF000000 | g.color);
        Ui.text(label, W / 2f - lw / 2 + 10, 26.5f, Math.abs(rel) < 12 ? 0xFF5CFF7A : 0xFFF4F5F8, 0.85f);
    }

    // ------------------------------------------------------------------ icons, drawn by code
    private static void rect(float x1, float y1, float x2, float y2, float t, int col) {
        Ui.line(x1, y1, x2, y1, t, col); Ui.line(x2, y1, x2, y2, t, col); Ui.line(x2, y2, x1, y2, t, col); Ui.line(x1, y2, x1, y1, t, col);
    }
    /** Waypoint icon kind in an s-unit square. hole: the colour behind (skull eyes, chest latch). */
    private static void icon(int kind, float x, float y, float s, int col, int hole) throws Exception {
        float t = Math.max(0.6f, s / 8);
        switch (kind) {
            case 1 -> {   // home
                Ui.line(x, y + s * 0.5f, x + s / 2, y + s * 0.05f, t, col); Ui.line(x + s / 2, y + s * 0.05f, x + s, y + s * 0.5f, t, col);
                Ui.line(x + s * 0.18f, y + s * 0.42f, x + s * 0.18f, y + s * 0.95f, t, col); Ui.line(x + s * 0.82f, y + s * 0.42f, x + s * 0.82f, y + s * 0.95f, t, col);
                Ui.line(x + s * 0.18f, y + s * 0.95f, x + s * 0.82f, y + s * 0.95f, t, col);
                Ui.rrect(x + s * 0.42f, y + s * 0.62f, x + s * 0.58f, y + s * 0.95f, 0, col);
            }
            case 2 -> {   // star: a pentagram
                float cx = x + s / 2, cy = y + s * 0.54f, R = s * 0.5f;
                float[] px = new float[5], py = new float[5];
                for (int i = 0; i < 5; i++) { double a = -Math.PI / 2 + i * 2 * Math.PI / 5; px[i] = cx + (float) Math.cos(a) * R; py[i] = cy + (float) Math.sin(a) * R; }
                for (int i = 0; i < 5; i++) Ui.line(px[i], py[i], px[(i + 2) % 5], py[(i + 2) % 5], t, col);
            }
            case 3 -> {   // skull
                Ui.rrect(x + s * 0.1f, y, x + s * 0.9f, y + s * 0.68f, s * 0.32f, col);
                Ui.rrect(x + s * 0.28f, y + s * 0.6f, x + s * 0.72f, y + s, s * 0.08f, col);
                Ui.rrect(x + s * 0.24f, y + s * 0.3f, x + s * 0.44f, y + s * 0.5f, s * 0.08f, hole);
                Ui.rrect(x + s * 0.56f, y + s * 0.3f, x + s * 0.76f, y + s * 0.5f, s * 0.08f, hole);
            }
            case 4 -> {   // flag
                Ui.line(x + s * 0.2f, y, x + s * 0.2f, y + s, t, col);
                Ui.rrect(x + s * 0.2f, y + s * 0.04f, x + s * 0.92f, y + s * 0.5f, 0, col);
            }
            case 5 -> {   // pickaxe
                Ui.line(x + s * 0.12f, y + s * 0.92f, x + s * 0.68f, y + s * 0.36f, t * 1.1f, col);
                Ui.line(x + s * 0.1f, y + s * 0.3f, x + s * 0.45f, y + s * 0.06f, t * 1.2f, col);
                Ui.line(x + s * 0.45f, y + s * 0.06f, x + s * 0.94f, y + s * 0.55f, t * 1.2f, col);
            }
            case 6 -> {   // sword
                Ui.line(x + s * 0.18f, y + s * 0.82f, x + s * 0.94f, y + s * 0.06f, t * 1.3f, col);
                Ui.line(x + s * 0.12f, y + s * 0.52f, x + s * 0.48f, y + s * 0.88f, t * 1.1f, col);
                Ui.rrect(x, y + s * 0.84f, x + s * 0.16f, y + s, s * 0.08f, col);
            }
            case 7 -> {   // chest
                Ui.rrect(x, y + s * 0.12f, x + s, y + s * 0.92f, s * 0.12f, col);
                Ui.rrect(x + s * 0.06f, y + s * 0.42f, x + s * 0.94f, y + s * 0.5f, 0, hole);
                Ui.rrect(x + s * 0.4f, y + s * 0.34f, x + s * 0.6f, y + s * 0.62f, s * 0.04f, hole);
                Ui.rrect(x + s * 0.45f, y + s * 0.4f, x + s * 0.55f, y + s * 0.56f, 0, col);
            }
            default -> Ui.rrect(x + s * 0.25f, y + s * 0.25f, x + s * 0.75f, y + s * 0.75f, s * 0.25f, col);   // dot
        }
    }
    private static void eye(float x, float y, float s, boolean open, int col) throws Exception {
        float cy = y + s / 2, t = Math.max(0.7f, s / 9);
        Ui.line(x, cy, x + s / 2, cy - s * 0.32f, t, col); Ui.line(x + s / 2, cy - s * 0.32f, x + s, cy, t, col);
        Ui.line(x, cy, x + s / 2, cy + s * 0.32f, t, col); Ui.line(x + s / 2, cy + s * 0.32f, x + s, cy, t, col);
        Ui.rrect(x + s * 0.38f, cy - s * 0.12f, x + s * 0.62f, cy + s * 0.12f, s * 0.12f, col);
        if (!open) Ui.line(x + s * 0.1f, y + s * 0.92f, x + s * 0.9f, y + s * 0.08f, t, col);
    }
    private static void padlock(float x, float y, float s, boolean shut, int col) throws Exception {
        float t = Math.max(0.7f, s / 9), l = x + s * 0.3f, r = x + s * 0.7f;
        Ui.line(l, y + s * 0.5f, l, y + s * 0.25f, t, col);
        Ui.line(l, y + s * 0.25f, x + s / 2, y + s * 0.06f, t, col);
        Ui.line(x + s / 2, y + s * 0.06f, r, y + s * 0.25f, t, col);
        Ui.line(r, y + s * 0.25f, r, y + (shut ? s * 0.5f : s * 0.32f), t, col);
        Ui.rrect(x + s * 0.16f, y + s * 0.48f, x + s * 0.84f, y + s * 0.96f, s * 0.1f, col);
    }
    private static void compass(float x, float y, float s, int col) throws Exception {
        float t = Math.max(0.7f, s / 9);
        Ui.line(x + s / 2, y, x + s * 0.9f, y + s, t, col); Ui.line(x + s * 0.9f, y + s, x + s / 2, y + s * 0.72f, t, col);
        Ui.line(x + s / 2, y + s * 0.72f, x + s * 0.1f, y + s, t, col); Ui.line(x + s * 0.1f, y + s, x + s / 2, y, t, col);
    }
    private static void sliders(float x, float y, int col) throws Exception {
        Ui.rrect(x, y + 2, x + 9, y + 2.8f, 0.4f, col); Ui.rrect(x, y + 6, x + 9, y + 6.8f, 0.4f, col);
        Ui.rrect(x + 1.5f, y + 0.9f, x + 4.5f, y + 3.9f, 1.5f, col); Ui.rrect(x + 5, y + 4.9f, x + 8, y + 7.9f, 1.5f, col);
    }
    private static void folder(float x, float y, float s, int col) throws Exception {
        Ui.rrect(x, y + s * 0.08f, x + s * 0.45f, y + s * 0.3f, s * 0.08f, col);
        Ui.rrect(x, y + s * 0.22f, x + s, y + s * 0.9f, s * 0.12f, col);
    }

    // ------------------------------------------------------------------ the Waypoints screen
    private static final int ACC = 0xFFE8EAED, INK = 0xFF121317;   // soft white accent, like the Right Shift menu (no red)
    private static java.lang.reflect.Constructor<?> make;
    private static Method setScreen, literal, clickX, clickY, clickBtn, keyCode, keyMods, codepoint;
    private static Object owner;
    private static final int V_HERE = 0, V_ALL = 1, V_GROUP = 2, V_SETTINGS = 3;
    private static int view;
    private static String viewGroup = GENERAL;
    private static final StringBuilder search = new StringBuilder(), grpInput = new StringBuilder();
    private static boolean searchFocus;
    private static Group renamingGroup;
    private static String bindingKey;
    private static float scroll, scrollTo, maxScroll, sbScroll, sbScrollTo, sbMax, sbTop, sbBot;
    private static long openedAt, closingAt, lastFrame, viewAt, grpDelArmed, purgeBtnArmed;
    private static final List<Object[]> hits = new ArrayList<>();   // {x1, y1, x2, y2, act, ref}
    private static String hoverAct;
    private static Object hoverRef;
    private static final Map<Object, float[]> anim = new HashMap<>();
    private static float X1, Y1, X2, Y2, SB;

    private static void open(Object player) throws Exception {
        owner = player;
        Object mc = Hud.client();
        if (make == null) {
            ClassLoader cl = mc.getClass().getClassLoader();
            Class<?> text = Class.forName("net.minecraft.class_2561", false, cl), click = Class.forName("net.minecraft.class_11909", false, cl), ki = Class.forName("net.minecraft.class_11908", false, cl);
            setScreen = Refl.method(mc, "method_1507", Class.forName("net.minecraft.class_437", false, cl));
            literal = text.getMethod("method_43470", String.class);
            clickX = click.getMethod("comp_4798"); clickY = click.getMethod("comp_4799"); clickBtn = click.getMethod("method_74245");
            keyCode = ki.getMethod("comp_4795"); keyMods = ki.getMethod("comp_4797");
            codepoint = Class.forName("net.minecraft.class_11905", false, cl).getMethod("comp_4793");
            make = Wardrobe.defineScreen(cl, "net/minecraft/OrbitWaypointsScreen", "orbit/agent/Waypoints");
        }
        openedAt = System.currentTimeMillis(); closingAt = 0; lastFrame = 0; viewAt = openedAt;
        anim.clear(); edOpen = false; edAnim = 0; renamingGroup = null; bindingKey = null; searchFocus = false;
        scroll = scrollTo = 0;
        setScreen.invoke(mc, make.newInstance(literal.invoke(null, "Orbit Waypoints")));
    }
    private static void requestClose() { if (closingAt == 0) closingAt = System.currentTimeMillis(); }

    private static float ease(float t) { t = Math.max(0, Math.min(1, t)); return 1 - (t = 1 - t) * t * t; }
    private static float approach(float cur, float to, float dt, float tau) { return cur + (to - cur) * (1 - (float) Math.exp(-dt / tau)); }
    private static int mix(int a, int b, float t) {
        int r = 0;
        for (int s = 0; s < 32; s += 8) { int x = (a >>> s) & 255, y = (b >>> s) & 255; r |= Math.round(x + (y - x) * t) << s; }
        return r;
    }
    private static float anim(Object key, boolean on, float dt, float tau) {
        float[] a = anim.computeIfAbsent(key, k -> new float[] { on ? 1 : 0 });
        a[0] = approach(a[0], on ? 1 : 0, dt, tau);
        return a[0];
    }
    private static void hit(float x1, float y1, float x2, float y2, String act, Object ref) { hits.add(new Object[] { x1, y1, x2, y2, act, ref }); }
    private static Object[] hitAt(double x, double y) {
        Object[] f = null;
        for (Object[] h : hits) if (x >= (Float) h[0] && x < (Float) h[2] && y >= (Float) h[1] && y < (Float) h[3]) f = h;
        return f;
    }
    private static boolean over(String act, Object ref) { return act.equals(hoverAct) && (ref == null || ref == hoverRef || ref.equals(hoverRef)); }
    private static String fit(String t, float max, float sc) throws Exception {
        if (Ui.width(t, sc) <= max) return t;
        while (t.length() > 1 && Ui.width(t + "…", sc) > max) t = t.substring(0, t.length() - 1);
        return t.trim() + "…";
    }
    private static String keyLabel(int k) { return k <= 0 ? "None" : HudEditor.keyName(k); }
    /** "server|minecraft:the_nether" -> "server, Nether". */
    private static String placeName(String place) {
        int bar = place.lastIndexOf('|');
        String server = bar < 0 ? place : place.substring(0, bar), dim = bar < 0 ? "" : place.substring(bar + 1);
        String d = dim.endsWith("overworld") ? "Overworld" : dim.endsWith("the_nether") ? "Nether" : dim.endsWith("the_end") ? "End" : dim.replace("minecraft:", "");
        return ("local".equals(server) ? "Singleplayer" : server) + ", " + d;
    }

    private static void layout() {
        int W = Hud.width(), H = Hud.height();
        float pw = Math.min(W - 16, 640), ph = Math.min(H - 16, 360);
        X1 = Math.round((W - pw) / 2); Y1 = Math.round((H - ph) / 2); X2 = X1 + pw; Y2 = Y1 + ph;
        SB = pw < 460 ? 104 : 124;
    }

    public static void background(Object ctx, int mx, int my, float d) { }
    public static void render(Object ctx, int mx, int my, float delta) {
        try {
            Ui.frame(ctx);
            HudEditor.hideHud(true);   // the HUD would show through the panel
            Ui.coveredAt = System.currentTimeMillis();
            layout();
            long now = System.currentTimeMillis();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
            lastFrame = now;
            float open = ease((now - openedAt) / 190f);
            if (closingAt != 0) {
                float c = Math.min(1, (now - closingAt) / 130f);
                open = Math.min(open, 1 - c * c);
                if (c >= 1) { setScreen.invoke(Hud.client(), (Object) null); return; }
            }
            Hud.fillOn(ctx, 0, 0, Hud.width(), Hud.height(), Math.round(0x8C * open) << 24 | 0x050608);
            edAnim = approach(edAnim, edOpen ? 1 : 0, dt, 0.055f);
            hits.clear();
            float prev = Ui.alpha;
            Ui.alpha = open;
            Ui.push((X1 + X2) / 2, (Y1 + Y2) / 2, 0.95f + 0.05f * open);
            try {
                for (int i = 3; i >= 1; i--) Ui.rrect(X1 - i * 2, Y1 - i * 2 + 3, X2 + i * 2, Y2 + i * 2 + 3, 10 + i * 2, (0x16 / i) << 24);
                Ui.rrect(X1, Y1, X2, Y2, 10, 0xE6101114);
                Ui.rrect(X1, Y1, X1 + SB, Y2, 10, 0x40000000);
                Ui.rrect(X1 + SB, Y1 + 8, X1 + SB + 0.5f, Y2 - 8, 0, 0x14FFFFFF);
                Ui.rrect(X1 + 10, Y1, X2 - 10, Y1 + 0.5f, 0, 0x22FFFFFF);
                sidebar(dt);
                float fade = ease((now - viewAt) / 170f), p2 = Ui.alpha;
                Ui.alpha = p2 * fade;
                try { if (view == V_SETTINGS) settingsPage(dt, (1 - fade) * 8); else listPage(dt, (1 - fade) * 8); } finally { Ui.alpha = p2; }
                if (edAnim > 0.01f && view != V_SETTINGS) editor(dt);
                footer();
            } finally { Ui.pop(); Ui.alpha = prev; }
            Object[] h = hitAt(mx, my);
            hoverAct = h == null ? null : (String) h[4];
            hoverRef = h == null ? null : h[5];
        } catch (Throwable t) { System.out.println("[Orbit] waypoints draw error: " + t); }
    }

    // ------------------------------------------------------------------ sidebar: views and groups
    private static void sidebar(float dt) throws Exception {
        float x1 = X1, x2 = X1 + SB;
        Ui.text("Orbit", x1 + 12, Y1 + 11, 0xFFF4F5F8, 0.85f);
        Ui.text("Waypoints", x1 + 12 + Ui.width("Orbit ", 0.85f), Y1 + 11, 0x80FFFFFF, 0.85f);
        float y = Y1 + 34, rh = 17;
        String here = place(owner);
        int nHere = 0;
        for (Wp w : all) if (w.place.equals(here)) nHere++;
        nav(x1, x2, y, "This world", 0, view == V_HERE, nHere, V_HERE, dt); y += rh;
        nav(x1, x2, y, "All worlds", 1, view == V_ALL, all.size(), V_ALL, dt); y += rh + 6;
        Ui.rrect(x1 + 12, y - 3, x2 - 12, y - 2.5f, 0, 0x12FFFFFF);
        Ui.text("GROUPS", x1 + 12, y + 2, 0x59FFFFFF, 0.52f);
        boolean po = over("gnew", null);
        Ui.line(x2 - 16, y + 4.5f, x2 - 10, y + 4.5f, 1, po ? 0xFFFFFFFF : 0x80FFFFFF);
        Ui.line(x2 - 13, y + 1.5f, x2 - 13, y + 7.5f, 1, po ? 0xFFFFFFFF : 0x80FFFFFF);
        hit(x2 - 19, y - 1, x2 - 7, y + 10, "gnew", null);
        sbTop = y + 11; sbBot = Y2 - 30;
        sbMax = Math.max(0, (groups.size() + 1) * rh - (sbBot - sbTop));
        sbScrollTo = Math.max(0, Math.min(sbMax, sbScrollTo));
        sbScroll = approach(sbScroll, sbScrollTo, dt, 0.06f);
        Ui.clip(x1, sbTop, x2, sbBot);
        try {
            for (int i = 0; i <= groups.size(); i++) {
                float ry = sbTop + i * rh - sbScroll;
                if (ry + rh < sbTop || ry > sbBot) continue;
                boolean vis = ry >= sbTop - 1 && ry + rh - 2 <= sbBot + 1;
                if (i == groups.size()) {   // "+ New group"
                    boolean o = over("gnew", "row");
                    Ui.text("+ New group", x1 + 26, ry + 4.6f, o ? 0xE6FFFFFF : 0x66FFFFFF, 0.66f);
                    if (vis) hit(x1 + 6, ry, x2 - 6, ry + rh - 2, "gnew", "row");
                    continue;
                }
                Group g = groups.get(i);
                boolean on = view == V_GROUP && viewGroup.equals(g.name), o = over("group", g);
                float a = anim("sb:" + g.name, on, dt, 0.05f), ho = anim("sbh:" + g.name, o, dt, 0.05f);
                if (a > 0.01f || ho > 0.01f) Ui.rrect(x1 + 6, ry, x2 - 6, ry + rh - 2, 4, (Math.round(a * 0x14 + (1 - a) * ho * 0x0A) << 24) | 0xFFFFFF);
                if (a > 0.01f) Ui.rrect(x1 + 6, ry + 4, x1 + 7.5f, ry + rh - 6, 0.75f, (Math.round(255 * a) << 24) | (ACC & 0xFFFFFF));
                folder(x1 + 13, ry + 4, 8, on ? 0xFFFFFFFF : g.hidden ? 0x40FFFFFF : 0x80FFFFFF);
                int n = 0;
                for (Wp w : all) if (w.group.equals(g.name)) n++;
                String cnt = String.valueOf(n);
                float cw = Ui.width(cnt, 0.56f);
                Ui.text(fit(g.name, x2 - x1 - 54 - cw, 0.68f), x1 + 26, ry + 4.6f, g.hidden ? 0x59FFFFFF : on ? 0xFFFFFFFF : o ? 0xE6FFFFFF : 0x99FFFFFF, 0.68f);
                Ui.text(cnt, x2 - 12 - cw, ry + 5.4f, 0x59FFFFFF, 0.56f);
                boolean eo = over("geye", g);
                if (o || eo || g.hidden) eye(x2 - 26 - cw, ry + 3.5f, 8, !g.hidden, eo ? 0xFFFFFFFF : 0x80FFFFFF);
                if (vis) { hit(x1 + 6, ry, x2 - 6, ry + rh - 2, "group", g); hit(x2 - 28 - cw, ry, x2 - 16 - cw, ry + rh - 2, "geye", g); }
            }
        } finally { Ui.unclip(); }
        nav(x1, x2, Y2 - 24, "Settings", 3, view == V_SETTINGS, -1, V_SETTINGS, dt);
    }
    private static void nav(float x1, float x2, float y, String label, int glyph, boolean on, int count, int v, float dt) throws Exception {
        float rh = 17;
        boolean o = over("view", v);
        float a = anim("nav" + v, on, dt, 0.05f), ho = anim("navh" + v, o, dt, 0.05f);
        if (a > 0.01f || ho > 0.01f) Ui.rrect(x1 + 6, y, x2 - 6, y + rh - 2, 4, (Math.round((a * 0x14 + (1 - a) * ho * 0x0A)) << 24) | 0xFFFFFF);
        if (a > 0.01f) Ui.rrect(x1 + 6, y + 4, x1 + 7.5f, y + rh - 6, 0.75f, (Math.round(255 * a) << 24) | (ACC & 0xFFFFFF));
        int col = on ? 0xFFFFFFFF : 0x80FFFFFF;
        float gx = x1 + 13, gy = y + 3.5f;
        if (glyph == 0) { Ui.rrect(gx + 1, gy, gx + 7, gy + 6, 3, col); Ui.line(gx + 4, gy + 5, gx + 4, gy + 8.5f, 1, col); }
        else if (glyph == 1) { float q = 3.4f; for (int i = 0; i < 4; i++) { float ox = gx + (i % 2) * (8 - q), oy = gy + (i / 2) * (8 - q); Ui.rrect(ox, oy, ox + q, oy + q, 1, col); } }
        else sliders(gx, gy, col);
        Ui.text(label, x1 + 26, y + 4.6f, on ? 0xFFFFFFFF : o ? 0xE6FFFFFF : 0x99FFFFFF, 0.7f);
        if (count >= 0) { String n = String.valueOf(count); Ui.text(n, x2 - 12 - Ui.width(n, 0.56f), y + 5.4f, 0x59FFFFFF, 0.56f); }
        hit(x1 + 6, y, x2 - 6, y + rh - 2, "view", v);
    }

    // ------------------------------------------------------------------ list page
    private static float btn(float x, float y, String label, String act, Object ref, boolean primary) throws Exception {
        float w = Ui.width(label, 0.62f) + 14, h = 14;
        boolean o = over(act, ref);
        if (primary) Ui.rrect(x, y, x + w, y + h, 4, o ? 0xFFFFFFFF : ACC);
        else Ui.rrect(x, y, x + w, y + h, 4, o ? 0x24FFFFFF : 0x10FFFFFF);
        Ui.text(label, x + 7, y + 4.2f, primary ? INK : o ? 0xFFFFFFFF : 0xCCFFFFFF, 0.62f);
        hit(x, y, x + w, y + h, act, ref);
        return w;
    }
    private static void closeX(float kx, float ky) throws Exception {
        boolean o = over("close", null);
        if (o) Ui.rrect(kx, ky, kx + 15, ky + 15, 7.5f, 0x14FFFFFF);
        Ui.line(kx + 5, ky + 5, kx + 10, ky + 10, 1.1f, o ? 0xFFFFFFFF : 0x99FFFFFF);
        Ui.line(kx + 10, ky + 5, kx + 5, ky + 10, 1.1f, o ? 0xFFFFFFFF : 0x99FFFFFF);
        hit(kx, ky, kx + 15, ky + 15, "close", null);
    }
    private static void searchBox(float sx, float sy, float sw) throws Exception {
        float sh = 15;
        boolean active = search.length() > 0 || searchFocus;
        Ui.rrect(sx, sy, sx + sw, sy + sh, sh / 2, active ? 0xFF1C1E24 : 0xFF16181C);
        Ui.rrect(sx, sy, sx + sw, sy + sh, sh / 2, active ? 0x14FFFFFF : 0x08FFFFFF);
        float cx = sx + 9, cy = sy + sh / 2 - 0.6f;
        Ui.rrect(cx - 3, cy - 3, cx + 3, cy + 3, 3, 0x99FFFFFF);
        Ui.rrect(cx - 2, cy - 2, cx + 2, cy + 2, 2, active ? 0xFF1C1E24 : 0xFF16181C);
        Ui.line(cx + 2, cy + 2, cx + 4.3f, cy + 4.3f, 1.1f, 0x99FFFFFF);
        boolean caret = typingTarget() == search && (System.currentTimeMillis() / 530) % 2 == 0;
        if (search.length() > 0) Ui.text(fit(search.toString(), sw - 24, 0.68f) + (caret ? "|" : ""), sx + 17, sy + 4.4f, 0xFFFFFFFF, 0.68f);
        else Ui.text("Search waypoints", sx + 17, sy + 4.4f, 0x66FFFFFF, 0.68f);
        hit(sx, sy, sx + sw, sy + sh, "search", null);
    }
    private static boolean matches(Wp w) {
        String q = search.toString().trim().toLowerCase(Locale.ROOT);
        return q.isEmpty() || w.name.toLowerCase(Locale.ROOT).contains(q) || w.group.toLowerCase(Locale.ROOT).contains(q) || placeName(w.place).toLowerCase(Locale.ROOT).contains(q);
    }
    private static List<Shown> rowsFor(String here) throws Exception {
        List<Shown> src = new ArrayList<>();
        if (view == V_HERE) src = shownHere(here);
        else for (Wp w : all) if (view == V_ALL || w.group.equals(viewGroup)) src.add(at(w));
        src.removeIf(s -> !matches(s.w));
        double ppx = px(owner), ppz = pz(owner);
        src.sort((a, b) -> {
            boolean ha = a.w.place.equals(here) || a.mirrored, hb = b.w.place.equals(here) || b.mirrored;
            if (ha != hb) return ha ? -1 : 1;
            if (!ha && !a.w.place.equals(b.w.place)) return placeName(a.w.place).compareTo(placeName(b.w.place));
            if (!ha) return a.w.name.compareToIgnoreCase(b.w.name);
            return Double.compare(Math.hypot(a.x - ppx, a.z - ppz), Math.hypot(b.x - ppx, b.z - ppz));
        });
        return src;
    }

    private static void listPage(float dt, float slide) throws Exception {
        float x1 = X1 + SB + 12, x2 = X2 - 12;
        String here = place(owner);
        Group vg = view == V_GROUP ? findGroup(viewGroup) : null;
        if (view == V_GROUP && vg == null) { view = V_HERE; vg = null; }
        // title
        String title = view == V_HERE ? "This world" : view == V_ALL ? "All worlds" : viewGroup;
        float sw = Math.min(150, (x2 - x1) * 0.4f), sx = x2 - 20 - sw;
        if (renamingGroup != null && view == V_GROUP) {
            field(x1, Y1 + 7, sx - x1 - 10, grpInput.toString(), "Group name", true, "grpfield", null);
        } else {
            Ui.text(fit(title, sx - x1 - 10, 0.85f), x1, Y1 + 10, 0xFFFFFFFF, 0.85f);
            String sub = view == V_HERE ? placeName(here) : view == V_ALL ? "Every server and dimension" : "Group";
            float tw = Ui.width(fit(title, sx - x1 - 10, 0.85f), 0.85f) + 6;
            if (tw + 30 < sx - x1) Ui.text(fit(sub, sx - x1 - tw - 10, 0.56f), x1 + tw, Y1 + 11.6f, 0x59FFFFFF, 0.56f);
        }
        searchBox(sx, Y1 + 7, sw);
        closeX(x2 - 15, Y1 + 7);
        // toolbar
        float ty = Y1 + 28, bx = x1;
        bx += btn(bx, ty, "+ New waypoint", "new", null, true) + 5;
        int nm = marksHere(here);
        if (nm > 0) bx += btn(bx, ty, "Save " + nm + " marked block" + (nm == 1 ? "" : "s"), "savemarks", null, false) + 5;
        if (vg != null) {
            bx += btn(bx, ty, vg.hidden ? "Show group" : "Hide group", "geye", vg, false) + 5;
            if (renamingGroup == null) bx += btn(bx, ty, "Rename", "grename", null, false) + 5;
            if (!GENERAL.equals(vg.name)) bx += btn(bx, ty, System.currentTimeMillis() - grpDelArmed < 3000 ? "Click again to delete" : "Delete group", "gdelete", null, false) + 5;
        }
        int unlocked = unlockedHere(here);
        if (unlocked > 0 && view != V_GROUP) {
            String pl = System.currentTimeMillis() - purgeBtnArmed < 3000 ? "Delete " + unlocked + "? Click again" : "Delete unlocked";
            float pw = Ui.width(pl, 0.62f) + 14;
            if (x2 - pw > bx) btn(x2 - pw, ty, pl, "purge", null, false);
        }
        // the list: group headers (collapsible) and cards
        float top = ty + 20, bot = Y2 - 18;
        List<Shown> src = rowsFor(here);
        List<Object> rows = new ArrayList<>();
        if (view == V_GROUP) rows.addAll(src);
        else for (Group g : groups) {
            List<Shown> in = new ArrayList<>();
            for (Shown s : src) if (s.w.group.equals(g.name)) in.add(s);
            if (in.isEmpty()) continue;
            rows.add(g);
            if (!g.collapsed || search.length() > 0) rows.addAll(in);
        }
        float headH = 18, cardH = 28, gap = 4, total = 0;
        for (Object o : rows) total += o instanceof Group ? headH : cardH + gap;
        maxScroll = Math.max(0, total - (bot - top));
        scrollTo = Math.max(0, Math.min(maxScroll, scrollTo));
        scroll = approach(scroll, scrollTo, dt, 0.06f);
        if (rows.isEmpty()) {
            String m = search.length() > 0 ? "Nothing matches “" + search + "”" : view == V_GROUP ? "This group is empty" : view == V_HERE ? "No waypoints in this world yet" : "No waypoints yet";
            String h = search.length() > 0 ? "Esc clears the search" : keyLabel(bind("createKey", 74)) + " drops one where you stand  ·  " + keyLabel(markKey()) + " marks blocks";
            Ui.text(m, (x1 + x2) / 2 - Ui.width(m, 0.75f) / 2, (top + bot) / 2 - 10, 0x99FFFFFF, 0.75f);
            Ui.text(h, (x1 + x2) / 2 - Ui.width(h, 0.58f) / 2, (top + bot) / 2 + 2, 0x59FFFFFF, 0.58f);
            return;
        }
        double ppx = px(owner), ppy = py(owner), ppz = pz(owner);
        Ui.clip(x1 - 2, top, x2 + 2, bot);
        try {
            float y = top - scroll;
            for (Object o : rows) {
                float h = o instanceof Group ? headH : cardH;
                if (y + h >= top && y <= bot) {
                    if (o instanceof Group g) header(g, x1 + slide, y, x2 + slide, top, bot, dt);
                    else card((Shown) o, here, x1 + slide, y, x2 + slide, cardH, top, bot, dt, ppx, ppy, ppz);
                }
                y += o instanceof Group ? headH : cardH + gap;
            }
        } finally { Ui.unclip(); }
        if (maxScroll > 0) {
            float th = Math.max(16, (bot - top) * (bot - top) / (bot - top + maxScroll)), tyy = top + (bot - top - th) * (scroll / maxScroll);
            Ui.rrect(x2 + 4, tyy, x2 + 5.5f, tyy + th, 0.75f, 0x33FFFFFF);
        }
    }
    private static void header(Group g, float x1, float y, float x2, float top, float bot, float dt) throws Exception {
        boolean o = over("gcollapse", g);
        float open = anim("caret:" + g.name, !g.collapsed || search.length() > 0, dt, 0.05f);
        float cx = x1 + 4, cy = y + 8;   // caret: rotates from right to down
        double ang = Math.toRadians(90 * open);
        float ax = (float) Math.cos(ang), ay = (float) Math.sin(ang);
        int col = o ? 0xFFFFFFFF : 0x80FFFFFF;
        Ui.line(cx - ay * 2.5f - ax * 1.5f, cy + ax * 2.5f - ay * 1.5f, cx + ax * 1.8f, cy + ay * 1.8f, 1, col);
        Ui.line(cx + ay * 2.5f - ax * 1.5f, cy - ax * 2.5f - ay * 1.5f, cx + ax * 1.8f, cy + ay * 1.8f, 1, col);
        int n = 0;
        for (Wp w : all) if (w.group.equals(g.name)) n++;
        String t = g.name.toUpperCase(Locale.ROOT);
        Ui.text(t, x1 + 12, y + 5.5f, g.hidden ? 0x59FFFFFF : o ? 0xE6FFFFFF : 0x99FFFFFF, 0.6f);
        float tw = Ui.width(t, 0.6f);
        Ui.text(String.valueOf(n), x1 + 17 + tw, y + 6, 0x4DFFFFFF, 0.54f);
        Ui.rrect(x1 + 24 + tw + Ui.width(String.valueOf(n), 0.54f), y + 8.5f, x2 - 20, y + 9, 0, 0x0FFFFFFF);
        boolean eo = over("geye", g);
        eye(x2 - 13, y + 4.5f, 9, !g.hidden, eo ? 0xFFFFFFFF : g.hidden ? 0x80FFFFFF : 0x4DFFFFFF);
        float hy1 = Math.max(y, top), hy2 = Math.min(y + 16, bot);
        if (hy2 > hy1) { hit(x1, hy1, x2 - 16, hy2, "gcollapse", g); hit(x2 - 16, hy1, x2, hy2, "geye", g); }
    }
    private static void card(Shown r, String here, float x, float y, float x2, float h, float top, float bot, float dt, double ppx, double ppy, double ppz) throws Exception {
        Wp w = r.w;
        float w0 = x2 - x;
        boolean o = hoverRef == r.w && hoverAct != null && (hoverAct.equals("card") || hoverAct.equals("eye") || hoverAct.equals("lock") || hoverAct.equals("guide"));
        boolean editing = edOpen && edWp == w;
        float a = anim(w, o || editing, dt, 0.05f), vis = visible(w) ? 1 : 0.45f;
        float lift = a * 1.2f;
        y -= lift;
        if (a > 0.01f) Ui.rrect(x + 1, y + 2 + lift, x2 - 1, y + h + 1.5f + lift, 6, Math.round(0x30 * a) << 24);
        Ui.rrect(x, y, x2, y + h, 6, mix(0x0AFFFFFF, 0x17FFFFFF, a));
        Ui.rrect(x + 1.5f, y + 6, x + 3, y + h - 6, 0.75f, (Math.round(255 * vis) << 24) | w.color);   // the colour swatch
        // icon tile
        float is = 18, ix = x + 8, iy = y + (h - is) / 2;
        Ui.rrect(ix, iy, ix + is, iy + is, 4.5f, (Math.round(0x30 * vis) << 24) | w.color);
        icon(w.isBlock() && w.icon == 0 ? I_CHEST : w.icon, ix + 4.5f, iy + 4.5f, 9, (Math.round(255 * vis) << 24) | Ui.lighten(w.color), 0xFF15171B);
        // text
        float tx = ix + is + 8;
        boolean local = w.place.equals(here) || r.mirrored;
        String co = (int) Math.floor(r.x) + "  " + (int) Math.floor(r.y) + "  " + (int) Math.floor(r.z);
        if (w.isBlock()) co += "  ·  " + w.blocks.length / 3 + " block" + (w.blocks.length == 3 ? "" : "s");
        if (local) co += "  ·  " + distText(Math.sqrt(Math.pow(r.x - ppx, 2) + Math.pow(r.y - ppy, 2) + Math.pow(r.z - ppz, 2)));
        if (r.mirrored) co += "  ·  " + (here.endsWith("the_nether") ? "Overworld ÷8" : "Nether ×8");
        else if (!local) co += "  ·  " + placeName(w.place);
        if (view != V_GROUP && view != V_HERE && !GENERAL.equals(w.group)) co += "  ·  " + w.group;
        float btnW = (local ? 3 : 2) * 16 + 4;
        float nameMax = x2 - tx - btnW - 6;
        String nm = fit(w.name, nameMax - (w.locked ? 10 : 0), 0.72f);
        Ui.text(nm, tx, y + 6.5f, visible(w) ? 0xFFF4F5F8 : 0x80FFFFFF, 0.72f);
        if (w.locked) padlock(tx + Ui.width(nm, 0.72f) + 3, y + 6, 6, true, 0x80FFFFFF);
        Ui.text(fit(co, nameMax, 0.56f), tx, y + 17, 0x73FFFFFF, 0.56f);
        // buttons: guide, lock, eye
        float bx = x2 - 20, by = y + (h - 14) / 2;
        float hy1 = Math.max(y, top), hy2 = Math.min(y + h, bot);
        if (hy2 > hy1) hit(x, hy1, x2, hy2, "card", w);
        boolean bvis = by >= top && by + 14 <= bot;
        boolean eo = over("eye", w);
        if (eo) Ui.rrect(bx, by, bx + 14, by + 14, 7, 0x14FFFFFF);
        eye(bx + 3, by + 3, 8, !w.hidden, eo ? 0xFFFFFFFF : w.hidden ? 0x99FFFFFF : 0x59FFFFFF);
        if (bvis) hit(bx, by, bx + 14, by + 14, "eye", w);
        bx -= 16;
        boolean lo = over("lock", w);
        if (lo) Ui.rrect(bx, by, bx + 14, by + 14, 7, 0x14FFFFFF);
        padlock(bx + 3, by + 3, 8, w.locked, lo ? 0xFFFFFFFF : w.locked ? 0xCCFFFFFF : 0x59FFFFFF);
        if (bvis) hit(bx, by, bx + 14, by + 14, "lock", w);
        if (local) {
            bx -= 16;
            boolean g = guide != null && guide.w == w, go = over("guide", w);
            if (go || g) Ui.rrect(bx, by, bx + 14, by + 14, 7, g ? 0x26FFFFFF : 0x14FFFFFF);
            compass(bx + 3.5f, by + 3, 7, go || g ? 0xFFFFFFFF : 0x59FFFFFF);
            if (bvis) hit(bx, by, bx + 14, by + 14, "guide", r);
        }
    }

    /** A text field; placeholder shows grey while empty. */
    private static void field(float x, float y, float w, String value, String placeholder, boolean focused, String act, Object ref) throws Exception {
        float h = 15;
        Ui.rrect(x, y, x + w, y + h, 4, focused ? 0xFF1E2026 : 0xFF15171B);
        Ui.rrect(x, y, x + w, y + h, 4, focused ? 0x1FFFFFFF : 0x0AFFFFFF);
        if (focused) Ui.rrect(x + 4, y + h - 1, x + w - 4, y + h - 0.5f, 0, 0x66FFFFFF);
        boolean empty = value.isEmpty();
        String t = fit(empty ? placeholder : value, w - 10, 0.66f);
        Ui.text(t, x + 5, y + 4.4f, empty ? 0x4DFFFFFF : 0xFFF4F5F8, 0.66f);
        if (focused && (System.currentTimeMillis() / 530) % 2 == 0) { float cx = x + 5.5f + (empty ? 0 : Ui.width(t, 0.66f)); Ui.rrect(cx, y + 3.5f, cx + 0.6f, y + h - 3.5f, 0, ACC); }
        hit(x, y, x + w, y + h, act, ref);
    }
    private static void sw(float x, float y, boolean on, Object key, float dt) throws Exception {
        float t = anim(key, on, dt, 0.045f), w = 15, h = 8;
        Ui.rrect(x, y, x + w, y + h, h / 2, mix(0xFF2A2D35, ACC, t));
        float kx = x + 1 + (w - h) * t;
        Ui.rrect(kx, y + 1, kx + h - 2, y + h - 1, (h - 2) / 2f, mix(0xFF6B707C, INK, t));
    }

    // ------------------------------------------------------------------ editor
    private static boolean edOpen;
    private static float edAnim;
    private static Wp edWp;   // null = a new one
    private static final StringBuilder[] ed = { new StringBuilder(), new StringBuilder(), new StringBuilder(), new StringBuilder() };
    private static int edFocus, edColor, edIcon;
    private static String edGroup = GENERAL;
    private static boolean edLock, edVisible;
    private static int[] edBlocks;
    private static long edDelArmed;

    private static void openEditor(Wp w, int[] blocks) throws Exception {
        edWp = w; edBlocks = blocks; edDelArmed = 0; edFocus = 0; searchFocus = false;
        for (StringBuilder b : ed) b.setLength(0);
        if (w != null) {
            ed[0].append(w.name);
            ed[1].append((long) Math.floor(w.x)); ed[2].append((long) Math.floor(w.y)); ed[3].append((long) Math.floor(w.z));
            edColor = w.color; edIcon = w.icon; edGroup = w.group; edLock = w.locked; edVisible = !w.hidden;
        } else {
            String here = place(owner);
            int n = 1;
            for (Wp q : all) if (q.place.equals(here)) n++;
            if (blocks != null) { ed[1].append(blocks[0]); ed[2].append(blocks[1]); ed[3].append(blocks[2]); edIcon = I_CHEST; ed[0].append("Marked blocks"); }
            else { ed[1].append((long) Math.floor(px(owner))); ed[2].append((long) Math.floor(py(owner))); ed[3].append((long) Math.floor(pz(owner))); edIcon = 0; }
            edColor = blocks != null ? lastColor : COLORS[(n - 1) % COLORS.length];
            edGroup = view == V_GROUP ? viewGroup : GENERAL; edLock = false; edVisible = true;
        }
        edOpen = true;
    }
    private static void saveEditor() throws Exception {
        double[] me = { px(owner), py(owner), pz(owner) };
        double[] c = new double[3];
        try {
            for (int i = 0; i < 3; i++) {
                String v = ed[i + 1].toString().trim();
                c[i] = Math.floor(v.isEmpty() ? me[i] : v.startsWith("~") ? Math.floor(me[i]) + (v.length() > 1 ? Double.parseDouble(v.substring(1)) : 0) : Double.parseDouble(v));
            }
        } catch (NumberFormatException e) { flash("X, Y and Z must be numbers (or ~ for where you are)"); return; }
        Wp w = edWp;
        String name = clean(ed[0].toString().trim());
        if (w == null) {
            String here = place(owner);
            int n = 1;
            for (Wp q : all) if (q.place.equals(here)) n++;
            w = new Wp(here, name.isEmpty() ? "Waypoint " + n : name, c[0] + 0.5, c[1], c[2] + 0.5, edColor);
            if (edBlocks != null) {
                w.blocks = edBlocks;
                int[] b = edBlocks;
                marks.removeIf(m -> { for (int i = 0; i + 2 < b.length; i += 3) if (m.place.equals(here) && m.x == b[i] && m.y == b[i + 1] && m.z == b[i + 2]) return true; return false; });
            }
            all.add(w);
            flash("Added " + w.name);
        } else {
            if (!name.isEmpty()) w.name = name;
            if (w.isBlock()) {   // moving a block waypoint moves all its blocks
                int dx = (int) (c[0] - Math.floor(w.x)), dy = (int) (c[1] - Math.floor(w.y)), dz = (int) (c[2] - Math.floor(w.z));
                for (int i = 0; i + 2 < w.blocks.length; i += 3) { w.blocks[i] += dx; w.blocks[i + 1] += dy; w.blocks[i + 2] += dz; }
            }
            w.x = c[0] + 0.5; w.y = c[1]; w.z = c[2] + 0.5;
            w.color = edColor;
            flash("Saved " + w.name);
        }
        w.icon = edIcon; w.group = edGroup; group(edGroup); w.locked = edLock; w.hidden = !edVisible;
        lastColor = edColor;
        occl.remove(w);
        save();
        edOpen = false;
    }
    private static void copy(Wp w) throws Exception {
        String txt = w.name + ": " + (int) Math.floor(w.x) + " " + (int) Math.floor(w.y) + " " + (int) Math.floor(w.z);
        Object kb = Refl.field(Hud.client(), "field_1774").get(Hud.client());
        Refl.method(kb, "method_1455", String.class).invoke(kb, txt);
        flash("Copied " + txt);
    }

    private static void editor(float dt) throws Exception {
        float cx1 = X1 + SB + 1, top = Y1 + 1, bot = Y2 - 1;
        float ew = Math.min(252, (X2 - cx1) * 0.66f), e = ease(edAnim), ex = X2 - ew * e;
        Ui.rrect(cx1, top, X2 - 1, bot, 0, Math.round(0x70 * edAnim) << 24);   // dim the list
        hit(cx1, top, X2, bot, "ed:close", null);
        float prev = Ui.alpha;
        Ui.alpha = prev * Math.min(1, edAnim * 1.4f);
        Ui.clip(X1, Y1, X2, Y2);
        try {
            for (int i = 1; i <= 3; i++) Ui.rrect(ex - i * 2, top + 4, ex, bot - 4, 0, (0x0C / i) << 24);
            Ui.rrect(ex, top, X2, bot, 9, 0xF6131519);
            Ui.rrect(ex, top + 8, ex + 0.5f, bot - 8, 0, 0x1AFFFFFF);
            hit(ex, top, X2, bot, "ed:panel", null);
            float p = 12, x = ex + p, w = X2 - ex - 2 * p, y = top + 10;
            Ui.text(edWp == null ? (edBlocks != null ? "Save marked blocks" : "New waypoint") : "Edit waypoint", x, y + 1, 0xFFFFFFFF, 0.8f);
            boolean co = over("ed:close", "x");
            Ui.line(X2 - p - 9, y, X2 - p - 2, y + 7, 1.1f, co ? 0xFFFFFFFF : 0x99FFFFFF);
            Ui.line(X2 - p - 2, y, X2 - p - 9, y + 7, 1.1f, co ? 0xFFFFFFFF : 0x99FFFFFF);
            hit(X2 - p - 12, y - 3, X2 - p + 1, y + 10, "ed:close", "x");
            y += 18;
            label("NAME", x, y); y += 8;
            String here = place(owner);
            int n = 1;
            for (Wp q : all) if (q.place.equals(here)) n++;
            field(x, y, w, ed[0].toString(), edWp == null ? "Waypoint " + n : edWp.name, edFocus == 0, "ed:field", 0); y += 21;
            label("POSITION", x, y);
            String use = "Use my position";
            boolean uo = over("ed:here", null);
            Ui.text(use, x + w - Ui.width(use, 0.52f), y, uo ? 0xFFFFFFFF : 0x80FFFFFF, 0.52f);
            hit(x + w - Ui.width(use, 0.52f) - 2, y - 2, x + w, y + 6, "ed:here", null);
            y += 8;
            float fw = (w - 8) / 3;
            String[] ax = { "X", "Y", "Z" };
            for (int i = 0; i < 3; i++) field(x + i * (fw + 4), y, fw, ed[i + 1].toString(), ax[i], edFocus == i + 1, "ed:field", i + 1);
            y += 21;
            label("COLOUR", x, y); y += 8;
            float s = Math.min(13, (w - (COLORS.length - 1) * 4) / COLORS.length);
            for (int i = 0; i < COLORS.length; i++) {
                float sx = x + i * (s + 4);
                boolean on = (edColor & 0xFFFFFF) == COLORS[i], o = over("ed:color", i);
                if (on) Ui.rrect(sx - 1.5f, y - 1.5f, sx + s + 1.5f, y + s + 1.5f, 4.5f, 0xCCFFFFFF);
                else if (o) Ui.rrect(sx - 1, y - 1, sx + s + 1, y + s + 1, 4, 0x40FFFFFF);
                Ui.rrect(sx, y, sx + s, y + s, 3.5f, 0xFF000000 | COLORS[i]);
                hit(sx, y, sx + s, y + s, "ed:color", i);
            }
            y += s + 8;
            label("ICON", x, y); y += 8;
            float is = Math.min(20, (w - (ICONS.length - 1) * 4) / ICONS.length);
            for (int i = 0; i < ICONS.length; i++) {
                float ix = x + i * (is + 4);
                boolean on = edIcon == i, o = over("ed:icon", i);
                float t = anim("icon" + i, on, dt, 0.05f);
                Ui.rrect(ix, y, ix + is, y + is, 5, mix(o ? 0x18FFFFFF : 0x0CFFFFFF, (0x40 << 24) | edColor, t));
                if (t > 0.01f) Ui.rrect(ix, y + is - 1, ix + is, y + is - 0.5f, 0, (Math.round(255 * t) << 24) | edColor);
                icon(i, ix + is * 0.25f, y + is * 0.25f, is * 0.5f, on ? 0xFF000000 | Ui.lighten(edColor) : o ? 0xE6FFFFFF : 0x99FFFFFF, 0xFF15171B);
                hit(ix, y, ix + is, y + is, "ed:icon", i);
            }
            y += is + 3;
            Ui.text(ICONS[edIcon], x, y, 0x59FFFFFF, 0.52f);
            y += 10;
            label("GROUP", x, y); y += 8;
            float gx = x;
            for (Group g : groups) {
                float gw = Ui.width(g.name, 0.6f) + 12;
                if (gx + gw > x + w && gx > x) { gx = x; y += 15; }
                boolean on = g.name.equals(edGroup), o = over("ed:group", g.name);
                Ui.rrect(gx, y, gx + gw, y + 12, 6, on ? ACC : o ? 0x24FFFFFF : 0x10FFFFFF);
                Ui.text(g.name, gx + 6, y + 3.4f, on ? INK : 0xCCFFFFFF, 0.6f);
                hit(gx, y, gx + gw, y + 12, "ed:group", g.name);
                gx += gw + 4;
            }
            y += 20;
            // switches
            Ui.text("Locked", x, y + 1, 0xE6FFFFFF, 0.64f);
            Ui.text("Survives Delete unlocked", x, y + 9.5f, 0x59FFFFFF, 0.5f);
            sw(x + w - 15, y + 2, edLock, "ed:lock", dt);
            hit(x, y - 2, x + w, y + 16, "ed:lock", null);
            y += 20;
            Ui.text("Visible", x, y + 1, 0xE6FFFFFF, 0.64f);
            Ui.text("Show its marker in the world", x, y + 9.5f, 0x59FFFFFF, 0.5f);
            sw(x + w - 15, y + 2, edVisible, "ed:vis", dt);
            hit(x, y - 2, x + w, y + 16, "ed:vis", null);
            // buttons at the bottom
            float byy = Math.max(y + 22, bot - 24);
            float rx = x + w;
            String saveL = edWp == null ? "Create" : "Save";
            float sw = Ui.width(saveL, 0.62f) + 14;
            rx -= sw; btn(rx, byy, saveL, "ed:save", null, true);
            float cw = Ui.width("Cancel", 0.62f) + 14;
            rx -= cw + 5; btn(rx, byy, "Cancel", "ed:close", "btn", false);
            float lx = x;
            if (edWp != null) {
                lx += btn(lx, byy, System.currentTimeMillis() - edDelArmed < 3000 ? "Sure?" : "Delete", "ed:delete", null, false) + 5;
                if (lx + Ui.width("Copy", 0.62f) + 14 < rx - 5) btn(lx, byy, "Copy", "ed:copy", null, false);
            }
        } finally { Ui.unclip(); Ui.alpha = prev; }
    }
    private static void label(String t, float x, float y) throws Exception { Ui.text(t, x, y, 0x59FFFFFF, 0.52f); }

    // ------------------------------------------------------------------ settings page
    // { kind, label, description, key, default, (steps), (unit) }: b = switch, s = stepper, k = key, h = heading
    private static final Object[][] OPTS = {
        { "h", "Markers" },
        { "s", "Label size", "Markers and labels over the world", "scale", 1f, new float[] { 0.6f, 0.75f, 0.9f, 1f, 1.15f, 1.3f, 1.5f, 1.75f, 2f }, "x" },
        { "b", "Labels grow when zooming", "Bigger labels at a lower FOV (Zoom key)", "fovZoom", true },
        { "b", "Show distance", "Metres to each waypoint on its label", "dist", true },
        { "b", "Show through walls", "Off: only waypoints you can see", "walls", true },
        { "b", "Block outline", "Outline the waypoint's block within 64 blocks", "outline", true },
        { "b", "Clump nearby labels", "Overlapping labels merge into one", "clump", true },
        { "s", "Clump radius", "How close labels must be to merge", "clumpPx", 22f, new float[] { 10, 14, 18, 22, 28, 36, 48, 64 }, " px" },
        { "h", "Behaviour" },
        { "b", "Death waypoints", "Drop a waypoint where you die", "death", true },
        { "b", "Overworld ↔ Nether", "Show the other dimension's waypoints at x/8 or x*8", "mirror", true },
        { "b", "Hide all waypoints", "Every marker off until you show them again", "hideAll", false },
        { "h", "Quality of life" },
        { "b", "Toggle sneak", "Its key holds sneak until you press it again", "sneak", true },
        { "b", "No sign editor popup", "Place signs without the edit screen (traps)", "noSign", false },
        { "h", "Keybinds" },
        { "k", "Open waypoint menu", "This screen", "key", KEY },
        { "k", "Create waypoint", "Drop one where you stand", "createKey", 74 },
        { "k", "Mark block", "Mark the block you look at  ·  Shift clears", "markKey", 77 },
        { "k", "Hide all waypoints", "Toggle every marker", "hideKey", -1 },
        { "k", "Delete unlocked", "Press twice: deletes this world's unlocked waypoints", "purgeKey", -1 },
        { "k", "Toggle sneak", "Needs Toggle sneak on", "sneakKey", -1 },
        { "k", "Sign editor popup", "Toggle No sign editor popup", "signKey", -1 },
    };
    private static void settingsPage(float dt, float slide) throws Exception {
        float x1 = X1 + SB + 12, x2 = X2 - 12;
        Ui.text("Settings", x1, Y1 + 10, 0xFFFFFFFF, 0.85f);
        Ui.text("Waypoints", x1 + Ui.width("Settings", 0.85f) + 6, Y1 + 11.6f, 0x59FFFFFF, 0.56f);
        closeX(x2 - 15, Y1 + 7);
        float top = Y1 + 30, bot = Y2 - 18, rowH = 26, headH = 20, total = 0;
        for (Object[] o : OPTS) total += "h".equals(o[0]) ? headH : rowH;
        maxScroll = Math.max(0, total - (bot - top));
        scrollTo = Math.max(0, Math.min(maxScroll, scrollTo));
        scroll = approach(scroll, scrollTo, dt, 0.06f);
        Ui.clip(x1 - 2, top, x2 + 2, bot);
        try {
            float y = top - scroll;
            for (Object[] o : OPTS) {
                String kind = (String) o[0];
                float h = "h".equals(kind) ? headH : rowH;
                if (y + h < top || y > bot) { y += h; continue; }
                float x = x1 + slide, xr = x2 + slide;
                if ("h".equals(kind)) {
                    Ui.text(((String) o[1]).toUpperCase(Locale.ROOT), x, y + 9, 0x59FFFFFF, 0.54f);
                    y += h; continue;
                }
                String key = (String) o[3];
                boolean ov = hoverRef == o;
                float a = anim(o, ov, dt, 0.05f);
                Ui.rrect(x, y, xr, y + rowH - 3, 5, mix(0x08FFFFFF, 0x12FFFFFF, a));
                Ui.text((String) o[1], x + 8, y + 5, 0xFFF4F5F8, 0.68f);
                Ui.text(fit((String) o[2], xr - x - 120, 0.54f), x + 8, y + 14.5f, 0x66FFFFFF, 0.54f);
                float hy1 = Math.max(y, top), hy2 = Math.min(y + rowH - 3, bot);
                boolean hv = hy2 > hy1, full = y >= top && y + rowH - 3 <= bot;
                float cy = y + (rowH - 3) / 2;
                switch (kind) {
                    case "b" -> {
                        sw(xr - 23, cy - 4, opt(key, (Boolean) o[4]), "sw:" + key, dt);
                        if (hv) hit(x, hy1, xr, hy2, "opt", o);
                    }
                    case "s" -> {
                        float v = Hud.f("waypoints", key, (Float) o[4]);
                        String vs = ("x".equals(o[6]) ? String.format(Locale.ROOT, "%.2f", v).replaceAll("0$", "") : String.valueOf(Math.round(v))) + o[6];
                        float vw = Ui.width(vs, 0.6f), r = xr - 8, vx = r - vw - 9;
                        boolean l = over("dec", o), rr = over("inc", o);
                        Ui.rrect(vx - 11, cy - 6, r, cy + 6, 4, 0xFF15171B);
                        Ui.text("‹", vx - 8, cy - 3.5f, l ? 0xFFFFFFFF : 0x80FFFFFF, 0.66f);
                        Ui.text(vs, vx, cy - 2.6f, 0xE6FFFFFF, 0.6f);
                        Ui.text("›", r - 6, cy - 3.5f, rr ? 0xFFFFFFFF : 0x80FFFFFF, 0.66f);
                        if (hv) hit(x, hy1, xr, hy2, "row", o);
                        if (full) { hit(vx - 12, cy - 7, vx + vw / 2, cy + 7, "dec", o); hit(vx + vw / 2, cy - 7, r + 1, cy + 7, "inc", o); }
                    }
                    case "k" -> {
                        String k = key.equals(bindingKey) ? "Press a key" : keyLabel(bind(key, (Integer) o[4]));
                        float kw = Ui.width(k, 0.6f) + 10, kx = xr - 8 - kw;
                        boolean kov = over("bind", o) || key.equals(bindingKey);
                        Ui.rrect(kx, cy - 6, kx + kw, cy + 6, 3, kov ? 0xFF2C2F37 : 0xFF1E2026);
                        Ui.rrect(kx, cy + 5, kx + kw, cy + 6, 1, 0x50000000);
                        Ui.text(k, kx + 5, cy - 2.6f, key.equals(bindingKey) ? 0xFFFFFFFF : 0xFFE8EAF0, 0.6f);
                        if (hv) hit(x, hy1, xr, hy2, "bind", o);
                    }
                    default -> {}
                }
                y += h;
            }
        } finally { Ui.unclip(); }
        if (maxScroll > 0) {
            float th = Math.max(16, (bot - top) * (bot - top) / (bot - top + maxScroll)), tyy = top + (bot - top - th) * (scroll / maxScroll);
            Ui.rrect(x2 + 4, tyy, x2 + 5.5f, tyy + th, 0.75f, 0x33FFFFFF);
        }
    }

    private static void footer() throws Exception {
        float x1 = X1 + SB + 12, x2 = X2 - 12;
        String help = bindingKey != null ? "Press a key to bind  ·  Backspace clears  ·  Esc cancels"
                : flashing() ? flash
                : view == V_SETTINGS ? "Settings save as you change them"
                : edOpen ? "Tab next field  ·  Enter saves  ·  Esc closes the editor"
                : "Click a waypoint to edit  ·  type to search  ·  Esc closes";
        Ui.text(fit(help, x2 - x1, 0.56f), x1, Y2 - 12, flashing() || bindingKey != null ? 0xE6FFFFFF : 0x59FFFFFF, 0.56f);
    }

    // ------------------------------------------------------------------ input
    private static StringBuilder typingTarget() {
        if (renamingGroup != null) return grpInput;
        if (edOpen && view != V_SETTINGS) return ed[edFocus];
        return view == V_SETTINGS ? null : search;
    }
    private static void setView(int v) { if (v != view) { view = v; viewAt = System.currentTimeMillis(); scroll = scrollTo = 0; } edOpen = false; renamingGroup = null; }

    public static boolean mouseClicked(Object click, boolean doubled) {
        try {
            double x = (Double) clickX.invoke(click), y = (Double) clickY.invoke(click);
            int button = (Integer) clickBtn.invoke(click);
            if (closingAt != 0) return true;
            bindingKey = null;
            Object[] h = hitAt(x, y);
            if (h == null) { if (x < X1 || x >= X2 || y < Y1 || y >= Y2) requestClose(); return true; }
            String act = (String) h[4];
            Object ref = h[5];
            long now = System.currentTimeMillis();
            if (!act.equals("search")) searchFocus = false;
            if (renamingGroup != null && !act.equals("grpfield")) commitRename();
            switch (act) {
                case "close" -> requestClose();
                case "view" -> setView((Integer) ref);
                case "group" -> { viewGroup = ((Group) ref).name; if (view != V_GROUP) setView(V_GROUP); else { viewAt = now; scroll = scrollTo = 0; edOpen = false; } }
                case "geye" -> { Group g = (Group) ref; g.hidden = !g.hidden; save(); }
                case "gcollapse" -> { Group g = (Group) ref; g.collapsed = !g.collapsed; save(); }
                case "gnew" -> {
                    String n = "New group";
                    for (int i = 2; findGroup(n) != null; i++) n = "New group " + i;
                    Group g = group(n); save();
                    viewGroup = g.name; setView(V_GROUP);
                    renamingGroup = g; grpInput.setLength(0); grpInput.append(g.name);
                    sbScrollTo = sbMax + 100;
                }
                case "grename" -> { Group g = findGroup(viewGroup); if (g != null) { renamingGroup = g; grpInput.setLength(0); grpInput.append(g.name); } }
                case "gdelete" -> {
                    if (now - grpDelArmed < 3000) {
                        grpDelArmed = 0;
                        Group g = findGroup(viewGroup);
                        if (g != null && !GENERAL.equals(g.name)) {
                            int n = 0;
                            for (Wp w : all) if (w.group.equals(g.name)) { w.group = GENERAL; n++; }
                            groups.remove(g); save();
                            flash("Deleted group " + g.name + (n > 0 ? "  ·  " + n + " moved to General" : ""));
                            setView(V_HERE);
                        }
                    } else grpDelArmed = now;
                }
                case "search" -> searchFocus = true;
                case "new" -> openEditor(null, null);
                case "savemarks" -> {
                    String here = place(owner);
                    List<Integer> b = new ArrayList<>();
                    for (Mark m : marks) if (m.place.equals(here)) { b.add(m.x); b.add(m.y); b.add(m.z); }
                    if (!b.isEmpty()) { int[] arr = new int[b.size()]; for (int i = 0; i < arr.length; i++) arr[i] = b.get(i); openEditor(null, arr); }
                }
                case "purge" -> { if (now - purgeBtnArmed < 3000) { purgeBtnArmed = 0; purge(place(owner)); } else purgeBtnArmed = now; }
                case "card" -> { Wp w = (Wp) ref; if (button == 1) { w.hidden = !w.hidden; save(); } else openEditor(w, null); }
                case "eye" -> { Wp w = (Wp) ref; w.hidden = !w.hidden; save(); }
                case "lock" -> { Wp w = (Wp) ref; w.locked = !w.locked; save(); flash(w.locked ? w.name + " locked" : w.name + " unlocked"); }
                case "guide" -> { Shown r = (Shown) ref; guide = guide != null && guide.w == r.w ? null : r; guidePlace = place(owner); if (guide != null) flash("Guiding to " + r.w.name); }
                case "ed:close" -> edOpen = false;
                case "ed:panel" -> {}
                case "ed:field" -> edFocus = (Integer) ref;
                case "ed:color" -> edColor = COLORS[(Integer) ref];
                case "ed:icon" -> edIcon = (Integer) ref;
                case "ed:group" -> edGroup = (String) ref;
                case "ed:lock" -> edLock = !edLock;
                case "ed:vis" -> edVisible = !edVisible;
                case "ed:here" -> { for (int i = 1; i < 4; i++) ed[i].setLength(0); ed[1].append((long) Math.floor(px(owner))); ed[2].append((long) Math.floor(py(owner))); ed[3].append((long) Math.floor(pz(owner))); }
                case "ed:save" -> saveEditor();
                case "ed:copy" -> { if (edWp != null) copy(edWp); }
                case "ed:delete" -> {
                    if (edWp != null && now - edDelArmed < 3000) {
                        Wp w = edWp;
                        all.removeIf(q -> q == w);
                        if (guide != null && guide.w == w) guide = null;
                        save(); edOpen = false; flash("Deleted " + w.name);
                    } else edDelArmed = now;
                }
                case "opt" -> { Object[] o = (Object[]) ref; String k = (String) o[3]; set(k, !opt(k, (Boolean) o[4])); }
                case "dec", "inc" -> {
                    Object[] o = (Object[]) ref;
                    float[] st = (float[]) o[5];
                    float cur = Hud.f("waypoints", (String) o[3], (Float) o[4]);
                    int i = 0;
                    while (i < st.length - 1 && st[i] < cur - 1e-4f) i++;
                    set((String) o[3], st[Math.max(0, Math.min(st.length - 1, i + (act.equals("inc") ? 1 : -1)))]);
                }
                case "bind" -> bindingKey = (String) ((Object[]) ref)[3];
                default -> {}
            }
        } catch (Throwable t) { System.out.println("[Orbit] waypoints click: " + t); }
        return true;
    }
    private static void commitRename() {
        Group g = renamingGroup;
        renamingGroup = null;
        if (g == null) return;
        String n = clean(grpInput.toString().trim());
        if (n.isEmpty() || n.equals(g.name)) return;
        if (findGroup(n) != null) { flash("A group called " + n + " already exists"); return; }
        for (Wp w : all) if (w.group.equals(g.name)) w.group = n;
        if (viewGroup.equals(g.name)) viewGroup = n;
        if (edGroup.equals(g.name)) edGroup = n;
        g.name = n;
        save();
    }
    public static boolean mouseDragged(Object click, double dx, double dy) { return true; }
    public static boolean mouseReleased(Object click) { return true; }
    public static boolean mouseScrolled(double mx, double my, double h, double v) {
        if (mx >= X1 && mx < X1 + SB && my >= sbTop && my < sbBot) sbScrollTo -= (float) v * 17;
        else if (!(edOpen && view != V_SETTINGS && mx > X2 - Math.min(252, (X2 - X1 - SB) * 0.66f))) scrollTo -= (float) v * 26;
        return true;
    }
    public static boolean charTyped(Object ch) {
        try {
            int cp = (Integer) codepoint.invoke(ch);
            if (cp < 32 || bindingKey != null) return true;
            StringBuilder t = typingTarget();
            if (t == null) return true;
            if (t == search) { if (t.length() < 24) { t.appendCodePoint(cp); scrollTo = 0; } }
            else if (t == grpInput) { if (t.length() < 24) t.appendCodePoint(cp); }
            else if (edFocus == 0) { if (t.length() < 32) t.appendCodePoint(cp); }
            else if ((Character.isDigit(cp) || cp == '-' || cp == '~' || cp == '.') && t.length() < 9) t.appendCodePoint(cp);
            else if (cp == ' ' && edFocus < 3) edFocus++;   // "100 64 -200" typed in one go moves across the fields
        } catch (Throwable ignored) {}
        return true;
    }
    public static boolean keyPressed(Object keyInput) {
        try {
            int k = (Integer) keyCode.invoke(keyInput), mods = (Integer) keyMods.invoke(keyInput);
            if (bindingKey != null) {
                if (k == 259 || k == 261) set(bindingKey, -1);
                else if (k != 256 && k > 0) {
                    set(bindingKey, k);
                    for (Object[] o : OPTS) if ("k".equals(o[0]) && !o[3].equals(bindingKey) && bind((String) o[3], (Integer) o[4]) == k) flash(keyLabel(k) + " is also " + o[1]);
                }
                bindingKey = null;
                return true;
            }
            if (k == 256) {
                if (renamingGroup != null) renamingGroup = null;
                else if (edOpen && view != V_SETTINGS) edOpen = false;
                else if (search.length() > 0) search.setLength(0);
                else requestClose();
                return true;
            }
            StringBuilder t = typingTarget();
            if (k == 259) { if (t != null && t.length() > 0) t.setLength(t.length() - 1); return true; }
            if (k == 86 && (mods & 2) != 0 && t != null) {   // Ctrl+V
                Object kb = Refl.field(Hud.client(), "field_1774").get(Hud.client());
                String clip = String.valueOf(Refl.method(kb, "method_1460").invoke(kb)).replaceAll("[\\t\\r\\n]", " ");
                int max = t == search || t == grpInput ? 24 : edOpen && edFocus == 0 ? 32 : 9;
                t.append(clip, 0, Math.min(clip.length(), Math.max(0, max - t.length())));
                return true;
            }
            if (k == 258 && edOpen) { edFocus = (edFocus + ((mods & 1) != 0 ? 3 : 1)) % 4; return true; }
            if (k == 257 || k == 335) {
                if (renamingGroup != null) commitRename();
                else if (edOpen && view != V_SETTINGS) saveEditor();
                return true;
            }
        } catch (Throwable t) { System.out.println("[Orbit] waypoints key: " + t); }
        return true;
    }
    public static void removed() { HudEditor.hideHud(false); renamingGroup = null; bindingKey = null; edOpen = false; Hud.save(); }
}
