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
 * waypoint drops where you die (numbered, the last N kept, older ones greyed). Overworld/Nether waypoints mirror at
 * x/8 or x*8. Block waypoints draw as an outline, a fill or both, optionally through walls (own see-through layers).
 * Backups (config/orbit/waypoint-backups, 10 kept, one automatic per session) and a Xaero's Minimap import.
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
    static boolean isDeath(Wp w) { return DEATHS.equals(w.group) && w.name.startsWith("Death") && !w.isBlock(); }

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

    static double[] camera(Object player) throws Exception { init(player); return cam(); }
    /** A world point on screen: { x, y, pixels per block at that depth }, or null when behind you. */
    static float[] project(Object player, double x, double y, double z, int W, int H) throws Exception {
        init(player);
        double[] cm = cam();
        double yw = Math.toRadians(cm[3]), pt = Math.toRadians(cm[4]);
        double fx = -Math.sin(yw) * Math.cos(pt), fy = -Math.sin(pt), fz = Math.cos(yw) * Math.cos(pt);
        double rx = -fz, rz = fx, rl = Math.hypot(rx, rz); rx /= rl; rz /= rl;
        double ux = -rz * fy, uy = rz * fx - rx * fz, uz = rx * fy;
        double fovDeg = ((Number) optValue.invoke(fov.invoke(optionsField.get(Hud.client())))).doubleValue(), F = (H / 2.0) / Math.tan(Math.toRadians(fovDeg) / 2);
        double dx = x - cm[0], dy = y - cm[1], dz = z - cm[2];
        double cx = dx * rx + dz * rz, cy = dx * ux + dy * uy + dz * uz, cz = dx * fx + dy * fy + dz * fz;
        if (cz < 0.2) return null;
        return new float[] { (float) (W / 2.0 + cx / cz * F), (float) (H / 2.0 - cy / cz * F), (float) (F / cz) };
    }

    // ------------------------------------------------------------------ outlines in the 3D world pass
    // Drawn with the game's own line pipeline (the one the block outline uses) from Fabric's world-render event, so the
    // frame is depth-correct and moves with the camera every frame: no tick-rate jitter, no bobbing drift, no HUD cache.
    /** The blocks to draw this frame, flat { bx, by, bz, rgb, mode } per block. Filled by the HUD frame, read by the
     *  next world pass; both run on the render thread, so one reused buffer (no per-frame lists or arrays). */
    private static final class Out {
        double[] d = new double[5 * 64];
        int n;
        void add(double x, double y, double z, int rgb, int mode) {
            if ((n + 1) * 5 > d.length) d = java.util.Arrays.copyOf(d, d.length * 2);
            int i = n++ * 5;
            d[i] = x; d[i + 1] = y; d[i + 2] = z; d[i + 3] = rgb; d[i + 4] = mode;
        }
    }
    static final int M_FILL = 1, M_EDGE = 2, M_TOP = 4, M_XRAY = 8;   // block draw modes
    private static final Out outlines = new Out();
    private static long outlinesAt;   // HUD hidden (F1, HUD off, module off): the list goes stale and stops drawing
    private static float fillA = 0.3f, edgeA = 1f;   // block style opacities, read once per HUD frame
    private static boolean worldOk;
    private static Method wMatrices, wConsumers, wState, linesLayer, getBuffer, window, lineScale;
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
            // (drawOutline / cuboid lookups removed: the rims are written directly, see box())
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
    private static final boolean PROFILE = Boolean.getBoolean("orbit.profile");
    private static long worldN;
    private static final java.util.HashMap<Long, Rim> rims = new java.util.HashMap<>();   // render thread only
    private static void world(Object ctx) {
        Out list = outlines;
        if (!worldLogged) { worldLogged = true; System.out.println("[Orbit] waypoint world pass live (" + list.n + ")"); }
        if (list.n == 0 || worldFailed || System.nanoTime() - outlinesAt > 250_000_000L || Director.lite()) return;   // Competitive fight: no block outlines
        try {
            if (hCtxMs == null) worldHandles(ctx);
            Object ms = (Object) hCtxMs.invokeExact(ctx), vcp = (Object) hCtxVcp.invokeExact(ctx);
            Object c = camVec.get(stateCam.get((Object) hCtxState.invokeExact(ctx)));
            double cx = vx.getDouble(c), cy = vy.getDouble(c), cz = vz.getDouble(c);
            float lw = (Float) lineScale.invoke(window.invoke(Hud.client()));
            Object entry = (Object) hPeek.invokeExact(ms);
            if (PROFILE && worldN++ % 20000 == 0) System.out.println("[Orbit] waypoint outlines this frame: " + list.n);
            int need = 0;   // bits: 1 fill, 2 see-through fill, 4 frame, 8 see-through frame
            for (int i = 0; i < list.n; i++) {
                int m = (int) list.d[i * 5 + 4], x = (m & M_XRAY) != 0 ? 1 : 0;
                if ((m & M_FILL) != 0) need |= 1 << x;
                if ((m & (M_EDGE | M_TOP)) != 0) need |= 4 << x;
            }
            // One layer at a time: asking the buffer source for another layer can flush the one before. Fills first
            // (under the frame), then the frames.
            if ((need & 1) != 0 && quadsLayer != null) pass(getBuffer.invoke(vcp, quadsLayer), list, entry, cx, cy, cz, lw, true, false);
            if ((need & 2) != 0 && quadsLayer != null) pass(getBuffer.invoke(vcp, quadsXray != null ? quadsXray : quadsLayer), list, entry, cx, cy, cz, lw, true, true);
            if ((need & 4) != 0) pass(getBuffer.invoke(vcp, linesLayerObj), list, entry, cx, cy, cz, lw, false, false);
            if ((need & 8) != 0) pass(getBuffer.invoke(vcp, linesXray != null ? linesXray : linesLayerObj), list, entry, cx, cy, cz, lw, false, true);
        } catch (Throwable t) {
            worldFailed = true; worldOk = false;
            System.out.println("[Orbit] waypoint world outlines error, drawing on the HUD: " + t);
        }
    }
    /** One layer's worth: fills (quads) or frames (lines), for the see-through blocks or the depth-tested ones. */
    private static void pass(Object buf, Out list, Object entry, double cx, double cy, double cz, float lw, boolean fills, boolean xray) throws Throwable {
        long now = System.nanoTime();
        for (int i = 0; i < list.n; i++) {
            double[] d = list.d;
            int b = i * 5, mode = (int) d[b + 4];
            if (((mode & M_XRAY) != 0) != xray) continue;
            if (fills ? (mode & M_FILL) == 0 : (mode & (M_EDGE | M_TOP)) == 0) continue;
            Rim e = rim(d[b], d[b + 1], d[b + 2], (int) d[b + 3], now);
            float ox = (float) (d[b] - cx), oy = (float) (d[b + 1] - cy), oz = (float) (d[b + 2] - cz);
            if (fills) { quads(buf, entry, e.box, ox, oy, oz, (Math.round(255 * fillA) << 24) | e.rgb); continue; }
            float[] bx = (mode & M_TOP) != 0 ? e.top : e.box;
            float a = (mode & M_TOP) != 0 ? 1 : edgeA;
            box(buf, entry, bx, ox, oy, oz, (Math.round(0x40 * a) << 24) | e.rgb, lw * 6f);   // soft halo
            box(buf, entry, bx, ox, oy, oz, (Math.round(0xFF * a) << 24) | e.rgb, lw * 2.5f);
        }
    }
    /** The block's shape, rims and colour only change when the block does: kept 1 s per spot. */
    private static Rim rim(double x, double y, double z, int color, long now) {
        long key = posKey((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        Rim e = rims.get(key);
        if (e != null && now - e.at <= 1_000_000_000L && e.color == color) return e;
        double[] o = shapeC((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        if (o == null) o = FULL;
        float g = 0.002f;   // a hair outside the block so frame and fill never z-fight with its faces
        // top: a sliver at the top of the real shape; its two rims sit a hair apart and read as one frame
        e = new Rim(new float[] { (float) o[0] - g, (float) o[1] - g, (float) o[2] - g, (float) o[3] + g, (float) o[4] + g, (float) o[5] + g },
                new float[] { (float) o[0], (float) (o[4] + 0.002), (float) o[2], (float) o[3], (float) (o[4] + 0.004), (float) o[5] }, bright(color), now, color);
        if (rims.size() > 256) rims.clear();
        rims.put(key, e);
        return e;
    }
    private static final double[] FULL = { 0, 0, 0, 1, 1, 1 };
    static long posKey(int x, int y, int z) { return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | ((long) y & 0xFFF); }
    private record Rim(float[] box, float[] top, int rgb, long at, int color) {}
    /** A cuboid's six faces as quads (position + colour), culling off in the layer so winding doesn't matter. */
    private static void quads(Object buf, Object entry, float[] b, float ox, float oy, float oz, int argb) throws Throwable {
        float x0 = b[0] + ox, y0 = b[1] + oy, z0 = b[2] + oz, x1 = b[3] + ox, y1 = b[4] + oy, z1 = b[5] + oz;
        quad(buf, entry, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, argb);   // bottom
        quad(buf, entry, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, argb);   // top
        quad(buf, entry, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, argb);   // north
        quad(buf, entry, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, argb);   // south
        quad(buf, entry, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, argb);   // west
        quad(buf, entry, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, argb);   // east
    }
    private static void quad(Object buf, Object e, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float dx, float dy, float dz, int argb) throws Throwable {
        Object v = (Object) hV.invokeExact(buf, e, ax, ay, az); v = (Object) hC.invokeExact(v, argb);
        v = (Object) hV.invokeExact(buf, e, bx, by, bz); v = (Object) hC.invokeExact(v, argb);
        v = (Object) hV.invokeExact(buf, e, cx, cy, cz); v = (Object) hC.invokeExact(v, argb);
        v = (Object) hV.invokeExact(buf, e, dx, dy, dz); v = (Object) hC.invokeExact(v, argb);
    }
    // A cuboid's 12 edges written straight into the line buffer, exactly as VertexRendering.drawOutline does
    // (vertex, colour, normal along the edge, line width). drawOutline walked the VoxelShape's edges through
    // AxisCycle lambdas on every call, which was most of Orbit's world cost (profile 2026-12-08).
    private static void box(Object buf, Object entry, float[] b, float ox, float oy, float oz, int argb, float width) throws Throwable {
        float x0 = b[0] + ox, y0 = b[1] + oy, z0 = b[2] + oz, x1 = b[3] + ox, y1 = b[4] + oy, z1 = b[5] + oz;
        for (int k = 0; k < 4; k++) {
            float y = (k & 1) == 0 ? y0 : y1, z = (k & 2) == 0 ? z0 : z1, x = (k & 1) == 0 ? x0 : x1;
            edge(buf, entry, x0, y, z, x1, y, z, 1, 0, 0, argb, width);   // along x
            edge(buf, entry, x, y0, z, x, y1, z, 0, 1, 0, argb, width);   // along y
            float x2 = (k & 2) == 0 ? x0 : x1, y2 = (k & 1) == 0 ? y0 : y1;
            edge(buf, entry, x2, y2, z0, x2, y2, z1, 0, 0, 1, argb, width);   // along z
        }
    }
    private static void edge(Object buf, Object entry, float ax, float ay, float az, float bx, float by, float bz, float nx, float ny, float nz, int argb, float w) throws Throwable {
        Object v = (Object) hV.invokeExact(buf, entry, ax, ay, az); v = (Object) hC.invokeExact(v, argb); v = (Object) hN.invokeExact(v, entry, nx, ny, nz); v = (Object) hW.invokeExact(v, w);
        v = (Object) hV.invokeExact(buf, entry, bx, by, bz); v = (Object) hC.invokeExact(v, argb); v = (Object) hN.invokeExact(v, entry, nx, ny, nz); v = (Object) hW.invokeExact(v, w);
    }
    private static java.lang.invoke.MethodHandle hCtxMs, hCtxVcp, hCtxState, hPeek, hV, hC, hN, hW;
    private static Object linesLayerObj;
    private static void worldHandles(Object ctx) throws Exception {
        java.lang.invoke.MethodHandles.Lookup lk = java.lang.invoke.MethodHandles.publicLookup();
        java.lang.invoke.MethodType oo = java.lang.invoke.MethodType.methodType(Object.class, Object.class);
        ClassLoader cl = ctx.getClass().getClassLoader();
        Class<?> vcc = Class.forName("net.minecraft.class_4588", false, cl), ent = Class.forName("net.minecraft.class_4587$class_4665", false, cl);
        hCtxMs = lk.unreflect(wMatrices).asType(oo); hCtxVcp = lk.unreflect(wConsumers).asType(oo); hCtxState = lk.unreflect(wState).asType(oo);
        hPeek = lk.unreflect(Class.forName("net.minecraft.class_4587", false, cl).getMethod("method_23760")).asType(oo);
        hV = lk.unreflect(vcc.getMethod("method_56824", ent, float.class, float.class, float.class)).asType(oo.appendParameterTypes(Object.class, float.class, float.class, float.class));
        hC = lk.unreflect(vcc.getMethod("method_39415", int.class)).asType(oo.appendParameterTypes(int.class));
        hN = lk.unreflect(vcc.getMethod("method_60831", ent, float.class, float.class, float.class)).asType(oo.appendParameterTypes(Object.class, float.class, float.class, float.class));   // normal(entry, x, y, z): what normal(entry, Vector3f) calls
        hW = lk.unreflect(vcc.getMethod("method_75298", float.class)).asType(oo.appendParameterTypes(float.class));
        linesLayerObj = linesLayer.invoke(null);
        Class<?> layers = Class.forName("net.minecraft.class_12249", false, cl);
        try { quadsLayer = layers.getMethod("method_76023").invoke(null); }   // debug_quads: position + colour quads, translucent, no cull
        catch (Throwable t) { System.out.println("[Orbit] waypoint block fill off: " + t); }
        // Through walls: the same two pipelines with the depth test off. Built once, the way the game builds its own
        // (RenderPipeline.builder(snippet) -> RenderSetup -> RenderLayer). If any step fails, blocks stay depth-tested.
        try {
            Class<?> rp = Class.forName("com.mojang.blaze3d.pipeline.RenderPipeline", false, cl), sn = Class.forName("com.mojang.blaze3d.pipeline.RenderPipeline$Snippet", false, cl);
            Class<?> bld = Class.forName("com.mojang.blaze3d.pipeline.RenderPipeline$Builder", false, cl), dtf = Class.forName("com.mojang.blaze3d.platform.DepthTestFunction", false, cl);
            Class<?> pipes = Class.forName("net.minecraft.class_10799", false, cl), setup = Class.forName("net.minecraft.class_12247", false, cl), sb = Class.forName("net.minecraft.class_12247$class_12248", false, cl);
            Class<?> layer = Class.forName("net.minecraft.class_1921", false, cl);
            Object noDepth = dtf.getField("NO_DEPTH_TEST").get(null);
            Method of = layer.getDeclaredMethod("method_75940", String.class, setup);
            of.setAccessible(true);
            Object[] made = new Object[2];
            String[] snip = { "field_56860", "field_56859" };   // debug (position colour quads), lines
            for (int k = 0; k < 2; k++) {
                java.lang.reflect.Field f = pipes.getDeclaredField(snip[k]);
                f.setAccessible(true);
                Object arr = java.lang.reflect.Array.newInstance(sn, 1);
                java.lang.reflect.Array.set(arr, 0, f.get(null));
                Object b = rp.getMethod("builder", arr.getClass()).invoke(null, arr);
                b = bld.getMethod("withLocation", String.class).invoke(b, k == 0 ? "pipeline/orbit_waypoint_fill_see_through" : "pipeline/orbit_waypoint_lines_see_through");
                b = bld.getMethod("withCull", boolean.class).invoke(b, false);
                b = bld.getMethod("withDepthTestFunction", dtf).invoke(b, noDepth);
                b = bld.getMethod("withDepthWrite", boolean.class).invoke(b, false);
                Object pipe = bld.getMethod("build").invoke(b);
                Object s = setup.getMethod("method_75927", rp).invoke(null, pipe);
                if (k == 0) s = sb.getMethod("method_75937").invoke(s);   // sorted like debug_quads
                else {   // the lines layer's own extras (layering + output target), as the game sets them
                    s = sb.getMethod("method_75930", Class.forName("net.minecraft.class_12245", false, cl)).invoke(s, Class.forName("net.minecraft.class_12245", false, cl).getField("field_63976").get(null));
                    s = sb.getMethod("method_75931", Class.forName("net.minecraft.class_12246", false, cl)).invoke(s, Class.forName("net.minecraft.class_12246", false, cl).getField("field_63983").get(null));
                }
                s = sb.getMethod("method_75938").invoke(s);
                made[k] = of.invoke(null, k == 0 ? "orbit_waypoint_fill_see_through" : "orbit_waypoint_lines_see_through", s);
            }
            quadsXray = made[0]; linesXray = made[1];
        } catch (Throwable t) { System.out.println("[Orbit] waypoint see-through blocks off: " + t); }
    }
    private static Object quadsLayer, quadsXray, linesXray;
    private static double px(Object p) throws Exception { return (Double) getX.invoke(p); }
    private static double py(Object p) throws Exception { return (Double) getY.invoke(p); }
    private static double pz(Object p) throws Exception { return (Double) getZ.invoke(p); }

    /** "server|dimension": waypoints only show where they were made. */
    private static String placeMemo; private static Object placeWorld; private static long placeAt;
    private static String place(Object player) {   // asked every frame: the same world gives the same place, re-read twice a second
        Object w = null; try { w = worldField.get(Hud.client()); } catch (Throwable ignored) {}
        long now = System.currentTimeMillis();
        if (placeMemo != null && w == placeWorld && now - placeAt < 500) return placeMemo;
        placeWorld = w; placeAt = now;
        return placeMemo = place0(player);
    }
    private static String place0(Object player) {
        String dim = "?";
        try { dim = String.valueOf(keyValue.invoke(worldKey.invoke(worldField.get(Hud.client())))); } catch (Throwable ignored) {}
        String server = Fight.ready ? Fight.server() : "";
        if (server.isEmpty()) {   // each singleplayer world is its own place
            server = "local";
            try { Object s = Refl.method(Hud.client(), "method_1576").invoke(Hud.client()), ses = Refl.field(s, "field_23784").get(s); server = "local:" + ses.getClass().getMethod("method_27005").invoke(ses); } catch (Throwable ignored) {}
        }
        return server + "|" + dim;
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
    // Asked 1-2 times a frame; the answer only changes with the place, the list or a setting: kept 250 ms.
    private static List<Shown> shownMemo; private static String shownHere; private static int shownSize, shownVer; private static long shownAt;
    private static List<Shown> shownHere(String here) {
        long now = System.nanoTime();
        if (shownMemo != null && here.equals(shownHere) && all.size() == shownSize && Hud.version == shownVer && now - shownAt < 250_000_000L) return shownMemo;
        List<Shown> r = shownHere0(here);
        shownMemo = r; shownHere = here; shownSize = all.size(); shownVer = Hud.version; shownAt = now;
        return r;
    }
    private static List<Shown> shownHere0(String here) {
        String legacy = here.startsWith("local:") ? "local" + here.substring(here.lastIndexOf('|')) : null;   // saved before worlds were told apart (and Xaero imports): shown in every world
        List<Shown> out = new ArrayList<>();
        boolean mirror = opt("mirror", true);
        int bar = here.lastIndexOf('|');
        String server = bar < 0 ? here : here.substring(0, bar), dim = bar < 0 ? "" : here.substring(bar + 1);
        String pair = dim.endsWith("overworld") ? server + "|minecraft:the_nether" : dim.endsWith("the_nether") ? server + "|minecraft:overworld" : null;
        double k = dim.endsWith("the_nether") ? 1 / 8.0 : 8.0;
        for (Wp w : all) {
            if (w.place.equals(here) || legacy != null && w.place.equals(legacy)) out.add(at(w));
            else if (mirror && pair != null && w.place.equals(pair) && !isDeath(w) && !w.isBlock()) out.add(new Shown(w, Math.floor(w.x * k) + 0.5, w.y, Math.floor(w.z * k) + 0.5, true));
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
    private static boolean autoBacked;
    /** Writes both files (temp file + atomic replace). False when anything wasn't written. */
    private static boolean save() {
        // once a session, before the first write; if that backup fails, this save leaves the files alone (retried next save)
        if (!autoBacked && !loadFailed) {
            if (!Files.exists(FILE) && !Files.exists(GFILE)) autoBacked = true;
            else if (backup("auto") != null) autoBacked = true;
            else { System.out.println("[Orbit] waypoints not saved: the session backup failed, files left untouched"); return false; }
        }
        boolean ok = !loadFailed && !groupsFailed;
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
            writeAtomic(FILE, b.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { ok = false; System.out.println("[Orbit] waypoints not saved: " + e); }
        if (!groupsFailed) try {
            StringBuilder b = new StringBuilder();
            for (Group g : groups) b.append(clean(g.name)).append('\t').append(g.hidden ? 1 : 0).append('\t').append(g.collapsed ? 1 : 0).append('\n');
            writeAtomic(GFILE, b.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { ok = false; System.out.println("[Orbit] waypoint groups not saved: " + e); }
        return ok;
    }
    /** Writes a sibling temp file, then swaps it in, so a crash mid-write never leaves half a file. */
    static void writeAtomic(Path target, byte[] data) throws java.io.IOException {
        if (target.getParent() != null) Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(tmp, data);
        try { Files.move(tmp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        catch (java.nio.file.AtomicMoveNotSupportedException e) { Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        finally { Files.deleteIfExists(tmp); }
    }

    // ------------------------------------------------------------------ backups: config/orbit/waypoint-backups/<time>[-kind]/
    static final Path BACKUPS = Path.of("config", "orbit", "waypoint-backups");
    static final int KEEP_BACKUPS = 10;
    /** Lists which files the backup held: "waypoints.txt=1" / "=0". Without it (old backups) a missing file means "unknown". */
    static final String MANIFEST = "manifest.txt";
    private static final java.nio.file.LinkOption NOLINK = java.nio.file.LinkOption.NOFOLLOW_LINKS;
    /** Copies both files into a staging folder, writes the manifest, then renames it into place (so a listed backup is
     *  always complete) and drops the oldest past 10. Null when there was nothing to copy or anything failed. */
    static Path backup(String kind) {
        boolean hw = Files.exists(FILE), hg = Files.exists(GFILE);
        if (!hw && !hg) return null;
        Path stage = null;
        try {
            String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + (kind == null ? "" : "-" + kind);
            Path dir = BACKUPS.resolve(stamp);
            for (int i = 2; Files.exists(dir, NOLINK); i++) dir = BACKUPS.resolve(stamp + "-" + i);
            Files.createDirectories(BACKUPS);
            stage = Files.createTempDirectory(BACKUPS, ".staging-");
            if (hw) Files.copy(FILE, stage.resolve(FILE.getFileName()));
            if (hg) Files.copy(GFILE, stage.resolve(GFILE.getFileName()));
            Files.writeString(stage.resolve(MANIFEST), FILE.getFileName() + "=" + (hw ? 1 : 0) + "\n" + GFILE.getFileName() + "=" + (hg ? 1 : 0) + "\n", StandardCharsets.UTF_8);
            try { Files.move(stage, dir, java.nio.file.StandardCopyOption.ATOMIC_MOVE); }
            catch (java.nio.file.AtomicMoveNotSupportedException e) { Files.move(stage, dir); }
            stage = null;
            List<Path> old = backups();
            for (int i = KEEP_BACKUPS; i < old.size(); i++) prune(old.get(i));
            backupRows = null;
            return dir;
        } catch (Exception e) {
            System.out.println("[Orbit] waypoint backup failed: " + e);
            if (stage != null) prune(stage);
            return null;
        }
    }
    /** Removes one backup folder: never through a link, only our three files, each checked to sit inside the backup
     *  root; the folder itself goes only if that left it empty. */
    static boolean prune(Path dir) {
        try {
            if (Files.isSymbolicLink(dir) || !Files.isDirectory(dir, NOLINK)) return false;
            Path root = BACKUPS.toRealPath(), real = dir.toRealPath();   // a junction pointing elsewhere resolves outside root
            if (!real.getParent().equals(root)) return false;
            for (String n : new String[] { FILE.getFileName().toString(), GFILE.getFileName().toString(), MANIFEST }) {
                Path p = real.resolve(n);
                if (!p.normalize().startsWith(root) || Files.isSymbolicLink(p) || !Files.isRegularFile(p, NOLINK)) continue;
                Files.delete(p);
            }
            try (var s = Files.list(real)) { if (s.findAny().isPresent()) return false; }
            Files.delete(real);
            return true;
        } catch (Exception e) { System.out.println("[Orbit] waypoint backup not pruned: " + dir + " " + e); return false; }
    }
    /** Backup folders, newest first (the names sort by time). Staging folders and links are skipped. */
    static List<Path> backups() {
        List<Path> r = new ArrayList<>();
        if (!Files.isDirectory(BACKUPS, NOLINK)) return r;
        try (var s = Files.list(BACKUPS)) {
            s.filter(p -> !p.getFileName().toString().startsWith(".") && Files.isDirectory(p, NOLINK) && !Files.isSymbolicLink(p)
                    && (Files.isRegularFile(p.resolve(MANIFEST), NOLINK) || Files.isRegularFile(p.resolve(FILE.getFileName()), NOLINK) || Files.isRegularFile(p.resolve(GFILE.getFileName()), NOLINK))).forEach(r::add);
        }
        catch (Exception e) { System.out.println("[Orbit] waypoint backups not listed: " + e); }
        // by the time in the name, then (same second) by when the folder was made
        Map<Path, Long> made = new HashMap<>();
        for (Path p : r) try { made.put(p, Files.readAttributes(p, java.nio.file.attribute.BasicFileAttributes.class).creationTime().toMillis()); } catch (Exception e) { made.put(p, 0L); }
        r.sort((a, b) -> {
            String x = a.getFileName().toString(), y = b.getFileName().toString();
            int c = y.substring(0, Math.min(19, y.length())).compareTo(x.substring(0, Math.min(19, x.length())));
            return c != 0 ? c : Long.compare(made.get(b), made.get(a));
        });
        return r;
    }
    /** Puts a backup back: the current files are backed up first (so a restore can be undone), then everything reloads. */
    static boolean restore(Path dir) {
        Path[] target = { FILE, GFILE };
        byte[][] want = new byte[2][], had = new byte[2][];
        boolean[] remove = new boolean[2];
        try {
            if (Files.isSymbolicLink(dir) || !Files.isDirectory(dir, NOLINK)) return false;
            // what the backup held: the manifest says; an old backup without one only restores the files it has
            java.util.Properties man = null;
            Path mf = dir.resolve(MANIFEST);
            if (Files.isRegularFile(mf, NOLINK)) { man = new java.util.Properties(); try (var in = Files.newBufferedReader(mf, StandardCharsets.UTF_8)) { man.load(in); } }
            // read first: the safety backup below can push this very folder out of the 10 kept
            for (int i = 0; i < 2; i++) {
                Path src = dir.resolve(target[i].getFileName());
                boolean listed = man != null && "1".equals(man.getProperty(target[i].getFileName().toString()));
                boolean absent = man != null && "0".equals(man.getProperty(target[i].getFileName().toString()));
                if (Files.isRegularFile(src, NOLINK)) want[i] = Files.readAllBytes(src);
                else if (listed) { System.out.println("[Orbit] waypoint restore refused: " + src + " is missing from the backup"); return false; }
                else remove[i] = absent;   // only the manifest may say "there was no such file"
            }
            if (want[0] == null && want[1] == null) return false;
            for (int i = 0; i < 2; i++) if (Files.exists(target[i])) had[i] = Files.readAllBytes(target[i]);
            if ((had[0] != null || had[1] != null) && backup("before-restore") == null) {
                System.out.println("[Orbit] waypoint restore refused: the safety backup of the current list failed");
                return false;
            }
        } catch (Exception e) { System.out.println("[Orbit] waypoint restore failed, nothing changed: " + e); return false; }
        // both files staged next to their targets, then swapped in together; any failure puts the old ones back
        Path[] tmp = { FILE.resolveSibling(FILE.getFileName() + ".restore"), GFILE.resolveSibling(GFILE.getFileName() + ".restore") };
        try {
            Files.createDirectories(FILE.getParent());
            for (int i = 0; i < 2; i++) if (want[i] != null) Files.write(tmp[i], want[i]);
            for (int i = 0; i < 2; i++) {
                if (want[i] != null) {
                    try { Files.move(tmp[i], target[i], java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
                    catch (java.nio.file.AtomicMoveNotSupportedException e) { Files.move(tmp[i], target[i], java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
                } else if (remove[i]) Files.deleteIfExists(target[i]);
                if (failNextSwap) { failNextSwap = false; throw new java.io.IOException("test: swap failed after " + target[i].getFileName()); }
            }
        } catch (Exception e) {
            System.out.println("[Orbit] waypoint restore failed, rolling back: " + e);
            boolean back = true;
            for (int i = 0; i < 2; i++) try {
                if (had[i] != null) writeAtomic(target[i], had[i]); else if (want[i] != null) Files.deleteIfExists(target[i]);
            } catch (Exception r) { back = false; System.out.println("[Orbit] waypoint rollback failed for " + target[i] + ": " + r); }
            if (!back) reload();   // whatever is on disk now is what the game shows
            return false;
        } finally { for (Path t : tmp) try { Files.deleteIfExists(t); } catch (Exception ignored) {} }
        autoBacked = true;   // the pre-restore backup already covers this session
        reload();
        return true;
    }
    /** Test hook: fails the next restore swap, to exercise the rollback. */
    static boolean failNextSwap;
    private static void reload() {
        all.clear(); groups.clear(); skipped.clear();
        loaded = loadFailed = groupsFailed = false;
        guide = null; aimed = null; edOpen = false; occl.clear(); shownMemo = null; orderSrc = null;
        load();
    }
    /** "2026-12-12_14-03-22-auto" -> "12 Dec 2026, 14:03:22", and its kind. */
    static String[] backupLabel(Path dir) {
        String n = dir.getFileName().toString();
        try {
            java.time.LocalDateTime t = java.time.LocalDateTime.parse(n.substring(0, 19), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
            String rest = n.length() > 20 ? n.substring(20) : "";
            String kind = rest.startsWith("auto") ? "Automatic" : rest.startsWith("before-restore") ? "Before a restore" : rest.startsWith("before-import") ? "Before an import" : "Manual";
            return new String[] { t.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss", Locale.ENGLISH)), kind };
        } catch (RuntimeException e) { return new String[] { n, "Backup" }; }
    }

    // ------------------------------------------------------------------ import from Xaero's Minimap
    /** Minecraft's 16 text colours, the indices Xaero saves. */
    private static final int[] XAERO = { 0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA, 0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF };
    /** Reads every <root>/<world>/<dim>/*.txt (Xaero's minimap waypoint files) into Orbit groups named after the Xaero
     *  set. Duplicates (same place, block and name) are skipped. Returns { added, skipped }. */
    static int MAX_FILES = 200, MAX_WAYPOINTS = 5000;   // not final: the offline checks lower them
    static long MAX_BYTES = 8L << 20;
    /** What a scan found: new waypoints, how many it already had, and whether a cap stopped it early. */
    static final class Scan { final List<Wp> found = new ArrayList<>(); int dup; boolean capped; String error; }
    /** Reads <root>/<world>/<dim>/*.txt (no links followed), up to the file, byte and waypoint caps. Safe off the client
     *  thread: touches nothing but its arguments. `have` = dupKeys of the waypoints already there (a copy). */
    static Scan scanXaero(Path root, java.util.Set<String> have) {
        Scan r = new Scan();
        try {
            if (!Files.isDirectory(root, NOLINK)) return r;
            List<Path> files = new ArrayList<>();
            try (var s = Files.walk(root, 3)) {
                s.filter(p -> Files.isRegularFile(p, NOLINK) && p.getFileName().toString().endsWith(".txt") && root.relativize(p).getNameCount() == 3).sorted().forEach(files::add);
            }
            if (files.size() > MAX_FILES) { r.capped = true; files = files.subList(0, MAX_FILES); }
            long bytes = 0;
            outer:
            for (Path f : files) {
                String place = xaeroPlace(f.getParent().getParent().getFileName().toString(), f.getParent().getFileName().toString());
                if (place == null) continue;
                long size = Files.size(f);
                if (bytes + size > MAX_BYTES) { r.capped = true; break; }
                bytes += size;
                for (String l : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    Wp w = xaeroLine(place, l);
                    if (w == null) continue;
                    if (!have.add(dupKey(w))) { r.dup++; continue; }
                    if (r.found.size() >= MAX_WAYPOINTS) { r.capped = true; break outer; }
                    r.found.add(w);
                }
            }
        } catch (Exception e) { r.error = String.valueOf(e.getMessage()); }
        return r;
    }
    /** Client thread: adds a scan's waypoints (re-checking duplicates against the list as it is now) after a backup.
     *  Returns { added, already here }, or null when the backup or the save failed (nothing kept in that case). */
    static int[] commitImport(Scan s) {
        load();
        java.util.Set<String> have = new java.util.HashSet<>();
        for (Wp w : all) have.add(dupKey(w));
        List<Wp> add = new ArrayList<>();
        int dup = s.dup;
        for (Wp w : s.found) if (have.add(dupKey(w))) add.add(w); else dup++;
        if (add.isEmpty()) return new int[] { 0, dup };
        if ((Files.exists(FILE) || Files.exists(GFILE)) && backup("before-import") == null) return null;
        int before = all.size();
        List<Group> groupsBefore = new ArrayList<>(groups);
        for (Wp w : add) { group(w.group); all.add(w); }
        if (!save()) {   // not on disk: take them back out so the list matches the file
            while (all.size() > before) all.remove(all.size() - 1);
            groups.retainAll(groupsBefore);
            return null;
        }
        return new int[] { add.size(), dup };
    }
    /** Both steps at once (the offline checks). */
    static int[] importXaero(Path root) {
        load();
        java.util.Set<String> have = new java.util.HashSet<>();
        for (Wp w : all) have.add(dupKey(w));
        return commitImport(scanXaero(root, have));
    }
    private static String dupKey(Wp w) { return w.place + "|" + (int) Math.floor(w.x) + "," + (int) Math.floor(w.y) + "," + (int) Math.floor(w.z) + "|" + w.name.toLowerCase(Locale.ROOT); }
    /** Xaero's folders -> Orbit's place: "Multiplayer_host[_port]" -> "host[:port]", any "Singleplayer_*" -> "local";
     *  "dim%0" overworld, "dim%-1" nether, "dim%1" end, "dim%ns$path" -> "ns:path". */
    static String xaeroPlace(String world, String dim) {
        String server;
        if (world.startsWith("Singleplayer_")) server = "local";
        else if (world.startsWith("Multiplayer_")) server = world.substring(12).replaceFirst("_(\\d{1,5})$", ":$1");
        else if (world.startsWith("Realms_")) server = world.substring(7);
        else return null;
        if (server.isEmpty() || !dim.startsWith("dim%")) return null;
        String d = dim.substring(4);
        String id = switch (d) {
            case "0" -> "minecraft:overworld";
            case "-1" -> "minecraft:the_nether";
            case "1" -> "minecraft:the_end";
            default -> d.contains("$") ? d.replace('$', ':') : null;
        };
        return id == null ? null : server + "|" + id;
    }
    /** One "waypoint:name:initials:x:y:z:color:disabled:type:set:..." line, or null for anything else. */
    static Wp xaeroLine(String place, String line) {
        if (!line.startsWith("waypoint:")) return null;
        String[] p = line.split(":", -1);
        if (p.length < 9) return null;
        try {
            int x = Integer.parseInt(p[3].trim()), z = Integer.parseInt(p[5].trim());
            int y = "~".equals(p[4].trim()) ? 64 : Integer.parseInt(p[4].trim());   // "~": saved without a height
            String name = p[1].replace("§§", ":").trim();
            int type = p[8].isBlank() ? 0 : Integer.parseInt(p[8].trim());
            if (name.startsWith("gui.xaero_deathpoint")) name = name.endsWith("_old") ? "Old death" : "Death";
            if (name.isEmpty()) name = p[2].trim().isEmpty() ? "Xaero waypoint" : p[2].trim();
            int ci = p[6].isBlank() ? 0 : Integer.parseInt(p[6].trim());
            Wp w = new Wp(place, clean(name), x + 0.5, y, z + 0.5, XAERO[Math.floorMod(ci, 16)]);
            w.hidden = "true".equalsIgnoreCase(p[7].trim());
            String set = p.length > 9 ? p[9].replace("§§", ":").trim() : "";
            w.group = set.isEmpty() || set.equals("gui.xaero_default") ? "Xaero" : clean("Xaero " + (set.startsWith("gui.xaero_") ? set.substring(10) : set));
            if (type == 1 || type == 2) w.icon = I_SKULL;
            return w;
        } catch (RuntimeException e) { return null; }
    }
    private static volatile boolean importing;
    private static volatile Scan importDone;   // set by the scan thread, committed by the client thread
    /** The Import button: scan on a background thread; pollImport() commits on the next client frame. */
    private static void xaeroImport() {
        if (importing) { flash("Already importing Xaero waypoints…"); return; }
        Path r0 = Path.of("xaero", "minimap");
        Path root = Files.isDirectory(r0, NOLINK) ? r0 : Path.of("XaeroWaypoints");   // Xaero's older folder
        if (!Files.isDirectory(root, NOLINK)) { flash("No Xaero's Minimap waypoints here (xaero/minimap)"); return; }
        load();
        java.util.Set<String> have = new java.util.HashSet<>();
        for (Wp w : all) have.add(dupKey(w));
        importing = true;
        flash("Importing Xaero waypoints…");
        Thread t = new Thread(() -> {
            Scan s;
            try { s = scanXaero(root, have); } catch (Throwable e) { s = new Scan(); s.error = String.valueOf(e); }
            importDone = s;
        }, "Orbit Xaero import");
        t.setDaemon(true);
        t.start();
    }
    /** Client thread, every frame (tick, HUD, screen): commits a finished scan. A volatile read when idle. */
    static void pollImport() {
        Scan s = importDone;
        if (s == null) return;
        importDone = null;
        importing = false;
        if (s.error != null) { flash("Xaero import failed: " + s.error); System.out.println("[Orbit] xaero import: " + s.error); return; }
        int[] r = commitImport(s);
        backupRows = null;
        if (r == null) { flash("Xaero import not saved (backup or save failed)  ·  nothing changed"); return; }
        flash(r[0] == 0 && r[1] == 0 ? "No Xaero waypoints found"
                : "Imported " + r[0] + " Xaero waypoint" + (r[0] == 1 ? "" : "s") + (r[1] > 0 ? "  ·  " + r[1] + " already here" : "") + (s.capped ? "  ·  stopped at the size limit" : ""));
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
            if (key == bind("removeKey", 261) && aimed != null && System.currentTimeMillis() - aimedAt < 250) {   // only a marker drawn just now
                Wp w = aimed;
                if (w.locked) { flash(w.name + " is locked  ·  unlock it in the waypoint menu"); return true; }
                all.remove(w); aimed = null;
                if (guide != null && guide.w == w) guide = null;
                save(); flash("Removed " + w.name);
                return true;
            }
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
    /** Minimap: one waypoint shown here (mirrored ones included). */
    record MapPt(double x, double y, double z, int rgb, String name) {}
    private static List<MapPt> mapPts = List.of(); private static List<Shown> mapFrom;
    /** Minimap: the visible waypoints here. The list is rebuilt only when Waypoints rebuilds its own (4 times a second at most). */
    static List<MapPt> mapPoints(Object player) {
        try {
            init(player); load();
            if (opt("hideAll", false)) return List.of();
            List<Shown> s = shownHere(place(player));
            if (s != mapFrom) {
                List<MapPt> l = new ArrayList<>(s.size());
                for (Shown sh : s) if (visible(sh.w())) l.add(new MapPt(sh.x(), sh.y(), sh.z(), sh.w().color & 0xFFFFFF, sh.w().name));
                mapPts = l; mapFrom = s;
            }
            return mapPts;
        } catch (Throwable t) { return List.of(); }
    }
    /** Minimap's full map: the Waypoints screen with a new waypoint's editor at x y z. */
    static void createAt(Object player, int x, int y, int z) {
        try {
            init(player); load();
            view = V_HERE;
            open(player);
            openEditor(null, null);
            ed[1].setLength(0); ed[1].append(x); ed[2].setLength(0); ed[2].append(y); ed[3].setLength(0); ed[3].append(z);
        } catch (Throwable t) { System.out.println("[Orbit] waypoint from map: " + t); }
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

    /** From Fight when you die: a numbered Death waypoint; the last N per place are kept (locked ones always stay). */
    static void death(Object player) {
        try {
            if (!opt("death", true)) return;
            init(player); load();
            addDeath(place(player), px(player), py(player), pz(player), Math.round(Hud.f("waypoints", "deathKeep", 3)));
            save();
        } catch (Throwable ignored) {}
    }
    static final int DEATH_NEW = 0xC9CED6, DEATH_OLD = 0x6F747E;   // soft grey, not red; older ones darker
    /** "Death #N" (one past the highest here), older deaths greyed, then only the newest `keep` unlocked ones stay. */
    static Wp addDeath(String here, double x, double y, double z, int keep) {
        int max = 0;
        for (Wp w : all) if (w.place.equals(here) && isDeath(w)) max = Math.max(max, deathNo(w.name));
        for (Wp w : all) if (w.place.equals(here) && isDeath(w) && w.color == DEATH_NEW) w.color = DEATH_OLD;   // a colour you picked stays
        Wp d = new Wp(here, "Death #" + (max + 1), x, y, z, DEATH_NEW);
        d.icon = I_SKULL; d.group = DEATHS; group(DEATHS);
        all.add(d);
        int n = 0;
        for (Wp w : all) if (w.place.equals(here) && isDeath(w) && !w.locked) n++;
        for (int i = 0; i < all.size() && n > Math.max(1, keep); i++) {   // oldest first: the list keeps creation order
            Wp w = all.get(i);
            if (w.place.equals(here) && isDeath(w) && !w.locked) { all.remove(i--); n--; if (guide != null && guide.w == w) guide = null; }
        }
        return d;
    }
    /** "Death #7" -> 7, plain "Death" (older Orbit) -> 1. */
    static int deathNo(String name) {
        int h = name.lastIndexOf('#');
        if (h < 0) return 1;
        try { return Integer.parseInt(name.substring(h + 1).trim()); } catch (NumberFormatException e) { return 1; }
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
    private static int tickVer = -1;
    private static boolean tSneak, tNoSign;
    private static long tickReadAt, pressedAt;
    static void tick() {
        if (importDone != null) try { pollImport(); } catch (Throwable t) { System.out.println("[Orbit] xaero import commit: " + t); }
        long now = System.nanoTime();
        if (tickVer != Hud.version || now - tickReadAt > 1_000_000_000L) { tickVer = Hud.version; tickReadAt = now; tSneak = opt("sneak", true); tNoSign = opt("noSign", false); }
        if (!tNoSign && !sneakHeld && !(tSneak && sneakOn)) return;   // the usual frame: nothing toggled, nothing to do
        try {
            Object mc = Hud.client();
            if (mc == null) return;
            Object screen = Refl.field(mc, "field_1755").get(mc);
            boolean want = sneakOn && tSneak && screen == null && Refl.field(mc, "field_1687").get(mc) != null;
            // Press/release only when the wanted state changes; while held, re-assert 4x a second (tapping the real
            // sneak key releases the binding).
            if (want != sneakHeld || want && now - pressedAt > 250_000_000L) {
                if (sneakKeyObj == null) { Object o = Refl.field(mc, "field_1690").get(mc); sneakKeyObj = Refl.field(o, "field_1832").get(o); setPressedM = Refl.method(sneakKeyObj, "method_23481", boolean.class); }
                setPressedM.invoke(sneakKeyObj, want);
                sneakHeld = want; pressedAt = now;
            }
            if (screen != null && screen != lastSign && tNoSign && isSignEditor(screen)) {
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
    /** Only the top face is outlined (corners with the y bit set), so the marker sits on the block like a bright frame. */
    private static final int[][] EDGES = { {2,3},{3,7},{7,6},{6,2} };
    private static double[] fc = new double[5];   // this HUD frame's camera { x, y, z, yaw, pitch }, sampled once
    private static double fpx, fpz;               // and the player's feet, for the 64-block cap
    private static void box(Shown sh, double[] r, double[] u, double[] f, double F, int W, int H) throws Exception {
        int bx = (int) Math.floor(sh.x), by = (int) Math.floor(sh.y), bz = (int) Math.floor(sh.z);
        if (far(bx, bz)) return;
        if (shapeC(bx, by, bz) == null && shapeC(bx, by - 1, bz) != null) by--;   // saved at your feet (empty cell): the block you stood on
        box(bx, by, bz, 0xE0000000 | sh.w.color, M_TOP, r, u, f, F, W, H);
    }
    private static boolean far(double bx, double bz) {
        return Math.abs(bx + 0.5 - fpx) > 64 || Math.abs(bz + 0.5 - fpz) > 64;   // ponytail: 64-block cap, it's a trap/build aid
    }
    /** shape(), remembered per block for a second (the HUD asks for the same few cells every frame). */
    private static final HashMap<Long, double[]> shapes = new HashMap<>();
    private static final double[] AIR = new double[0];
    private static long shapesAt;
    private static double[] shapeC(int x, int y, int z) {
        long now = System.nanoTime();
        if (now - shapesAt > 1_000_000_000L || shapes.size() > 4096) { shapes.clear(); shapesAt = now; }
        Long k = posKey(x, y, z);
        double[] o = shapes.get(k);
        if (o == null) { o = shape(x, y, z); shapes.put(k, o == null ? AIR : o); }
        return o == AIR ? null : o;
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
    private static void box(int bx, int by, int bz, int col, int mode, double[] r, double[] u, double[] f, double F, int W, int H) throws Exception {
        if (far(bx, bz)) return;
        if (worldOk) { outlines.add(bx, by, bz, col & 0xFFFFFF, mode); return; }
        float thick = 1.5f;
        double ex = fc[0], ey = fc[1], ez = fc[2];
        double[] o = shapeC(bx, by, bz);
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
                if (shapeC(x, y, z) != null) hit = true;
            }
        }
        if (occl.size() > 512) occl.clear();
        occl.put(sh.w, new long[] { now, hit ? 1 : 0 });
        return hit;
    }

    private static int luma(int rgb) { return (int) (((rgb >> 16) & 255) * 0.3 + ((rgb >> 8) & 255) * 0.59 + (rgb & 255) * 0.11); }
    private static String distText(double d) { return d < 1000 ? Math.round(d) + "m" : String.format(Locale.ROOT, "%.1fkm", d / 1000); }

    /** One marker on screen this frame. */
    private static final class Mk { Shown s; float sx, sy, ex, ey, a, la, sc, k = 1; boolean edge; double dist; }   // a: marker alpha, la: label alpha
    private static double normalFov = 70;
    // Reused every frame: markers, clumps and the draw order (no per-frame lists).
    private static final List<Mk> mkPool = new ArrayList<>(), mks = new ArrayList<>();
    private static final List<List<Mk>> clPool = new ArrayList<>(), cl = new ArrayList<>();
    private static int mkUsed, clUsed;
    private static Mk mk() {
        if (mkUsed == mkPool.size()) mkPool.add(new Mk());
        Mk m = mkPool.get(mkUsed++);
        m.edge = false; m.k = 1; m.sx = m.sy = m.ex = m.ey = 0;
        return m;
    }
    private static List<Mk> clump() {
        if (clUsed == clPool.size()) clPool.add(new ArrayList<>());
        List<Mk> c = clPool.get(clUsed++);
        c.clear();
        return c;
    }
    /** Waypoints in last frame's near-to-far order: distances barely change, so the markers usually come out sorted. */
    private static final List<Shown> order = new ArrayList<>();
    private static List<Shown> orderSrc;
    private static double[] od = new double[64];
    private static final java.util.Comparator<Mk> BY_DIST = (a, b) -> Double.compare(a.dist, b.dist);
    // label/display options, read once per frame
    private static boolean oDist, oDistAlways, oNameNear, oClump, oColorNames, oShadow;
    private static float oFadeNear, oLabelBg, oLabelLift;
    private static boolean oHideNear;

    /** The HUD module: markers for this place's waypoints. */
    static void hud(Object ctx, int W, int H, Object player) {
        aimed = null;   // set again only by drawMarkers this frame: Delete never removes a marker you can't see
        try {
            if (player == null) return;
            init(player); load();
            Ui.frame(ctx);
            String here = place(player);
            // nothing to mark here (the usual case): skip the camera maths, option lookups and lists every frame
            if (marks.isEmpty() && TEST_MARKS == null && (opt("hideAll", false) || shownHere(here).isEmpty())) {
                outlines.n = 0;
                outlinesAt = System.nanoTime();
                tail(W, H, player);
                return;
            }
            double[] cm = fc = cam();
            fpx = px(player); fpz = pz(player);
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
            outlines.n = 0;
            if (!opt("hideAll", false)) {
                String tm = TEST_MARKS;   // test only: "x,y,z;x,y,z"
                if (tm != null && marks.isEmpty()) for (String s : tm.split(";")) { String[] p = s.split(","); marks.add(new Mark(here, Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), COLORS[3])); }
                // block waypoints and marks: outline, fill or both, maybe through walls
                int style = Math.round(Hud.f("waypoints", "blockStyle", 0));
                int bmode = (style == 1 ? M_FILL : style == 2 ? M_FILL | M_EDGE : M_EDGE) | (opt("blockXray", false) ? M_XRAY : 0);
                fillA = Hud.f("waypoints", "fillAlpha", 30) / 100f; edgeA = Hud.f("waypoints", "edgeAlpha", 100) / 100f;
                for (Mark m : marks) if (m.place.equals(here)) box(m.x, m.y, m.z, 0xF0000000 | m.color, bmode, r, u, f, F, W, H);
                boolean outline = opt("outline", true), walls = opt("walls", true);
                oDist = opt("dist", true); oDistAlways = opt("distAlways", true); oNameNear = opt("nameNear", true); oClump = opt("clump", true);
                oColorNames = opt("colorNames", false); oShadow = opt("shadow", false); oHideNear = opt("hideNear", false);
                oFadeNear = Hud.f("waypoints", "fadeNear", 8); oLabelBg = Hud.f("waypoints", "labelBg", 50) / 100f; oLabelLift = Hud.f("waypoints", "labelLift", 0);
                mks.clear(); mkUsed = 0;
                List<Shown> src = shownHere(here);
                if (src != orderSrc) { orderSrc = src; order.clear(); order.addAll(src); }
                int n = order.size();
                if (od.length < n) od = new double[n * 2];
                for (int i = 0; i < n; i++) {
                    Shown sh = order.get(i);
                    Wp w = sh.w;
                    double dx = sh.x - cm[0], dy = sh.y + 1 - cm[1], dz = sh.z - cm[2];
                    double dist = od[i] = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (!visible(w)) continue;
                    if (w.isBlock()) { for (int b = 0; b + 2 < w.blocks.length; b += 3) box(w.blocks[b], w.blocks[b + 1], w.blocks[b + 2], 0xE0000000 | w.color, bmode, r, u, f, F, W, H); }
                    else if (outline) box(sh, r, u, f, F, W, H);
                    double cx = dx * r[0] + dy * r[1] + dz * r[2], cy = dx * u[0] + dy * u[1] + dz * u[2], cz = dx * f[0] + dy * f[1] + dz * f[2];
                    Mk m = mk();
                    m.s = sh;
                    m.dist = dist;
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
                    float edgeK = m.edge ? 0.75f : 1f;
                    m.a = edgeK * nearAlpha(m.dist, oFadeNear, false);   // the marker: close ones dim, never vanish
                    m.la = oHideNear ? edgeK * nearAlpha(m.dist, oFadeNear, true) : m.a;   // the label: Hide when near can take it away
                    if (isDeath(w) && w.color == DEATH_OLD) { m.a *= 0.7f; m.la *= 0.7f; }   // older deaths step back
                    m.k = m.edge ? 0.8f : (float) Math.max(0.45, Math.min(1, 1.1 / (1 + m.dist / 70)));   // farther = smaller
                    m.sc = (float) Math.max(0.42, 0.62 * m.k) * ls;
                    mks.add(m);
                }
                boolean sorted = true;
                for (int i = 1; i < n && sorted; i++) sorted = od[i - 1] <= od[i];
                if (!sorted) {   // someone overtook: sort this frame's markers and carry the new order into the next frame
                    mks.sort(BY_DIST);
                    Integer[] ix = new Integer[n];
                    for (int i = 0; i < n; i++) ix[i] = i;
                    double[] d = od;
                    java.util.Arrays.sort(ix, (a, b) -> Double.compare(d[a], d[b]));
                    Shown[] was = order.toArray(new Shown[0]);
                    for (int i = 0; i < n; i++) order.set(i, was[ix[i]]);
                }
                drawMarkers(mks, W, H, ls, base);
            }
            outlinesAt = System.nanoTime();
            tail(W, H, player);
        } catch (Throwable t) { /* no world yet */ }
    }
    private static final String TEST_MARKS = System.getProperty("orbit.test.marks");
    /** The parts drawn even with no markers: the guide, notices and the flash line. */
    private static void tail(int W, int H, Object player) throws Exception {
        drawGuide(W, player);
        notice(W);
        if (flashing()) {
            float fw = Ui.width(flash, 0.7f) + 16;
            Ui.rrect(W / 2f - fw / 2, H - 70, W / 2f + fw / 2, H - 57, 5, 0xE0101114);
            Ui.text(flash, W / 2f - fw / 2 + 8, H - 66.5f, 0xFFF4F5F8, 0.7f);
        }
    }

    /** The marker you're aiming at (Delete removes it); null when none. */
    private static volatile Wp aimed;
    private static volatile long aimedAt;
    /** Clumps: overlapping markers merge into one "N waypoints" marker (nearest name). Looking at a clump fans it out. */
    /** Labels fade inside the fade range (gone at a quarter of it); "Hide when near" lets them vanish instead of dimming. */
    static float nearAlpha(double dist, float fade, boolean hide) {
        if (fade <= 0) return 1;
        float lo = fade * 0.25f, t = (float) Math.max(0, Math.min(1, (dist - lo) / (fade - lo)));
        return hide ? t : Math.max(0.15f, t);
    }
    private static void drawMarkers(List<Mk> mks, int W, int H, float ls, float base) throws Exception {
        boolean clump = oClump, nameNear = oNameNear;
        float R = Hud.f("waypoints", "clumpPx", 22) * base;
        // Collapse distance: waypoints within N blocks of each other (in the world, not on screen) become one marker
        // with a count, whichever way you look, even off screen. 0 = off.
        float C = Hud.f("waypoints", "collapseBlocks", 0);
        double C2 = (double) C * C;
        cl.clear(); clUsed = 0;
        for (Mk m : mks) {
            List<Mk> into = null;
            for (List<Mk> c : cl) {
                Mk a = c.get(0);
                boolean near = C > 0 && a.edge == m.edge && sq(a.s.x() - m.s.x()) + sq(a.s.y() - m.s.y()) + sq(a.s.z() - m.s.z()) <= C2;
                boolean overlap = clump && !m.edge && !a.edge && sq(a.sx - m.sx) + sq(a.sy - m.sy) < R * R;
                if (near || overlap) { into = c; break; }
            }
            if (into != null) into.add(m); else { List<Mk> c = clump(); c.add(m); cl.add(c); }
        }
        // the one under the crosshair: full label + the remove hint
        Mk aim = null; float best = 16 * ls;
        for (List<Mk> c : cl) { Mk a = c.get(0); if (c.size() == 1 && !a.edge) { float d = (float) Math.hypot(a.sx - W / 2f, a.sy - H / 2f); if (d < best) { best = d; aim = a; } } }
        aimed = aim == null || aim.s.mirrored ? null : aim.s.w; aimedAt = System.currentTimeMillis();
        for (int i = cl.size() - 1; i >= 0; i--) {   // far first: near ones draw on top
            List<Mk> c = cl.get(i);
            Mk a = c.get(0);
            float s = ls * a.k, top = a.sy - 5.2f * s - 3 * s - oLabelLift * s;
            boolean dist = oDist && (oDistAlways || a == aim);
            if (c.size() == 1) {
                point(a, s);
                boolean named = a == aim || a.edge || Hud.zooming || !nameNear || a.dist < 48;
                String d = dist || oDist && a.edge ? distText(a.dist) : "";   // off screen the distance is the point
                label(a, named ? a.s.w.name : "", d, a.sx, top, s, W, true);
                if (a == aim && aimed != null) hint(a, a.sx, a.sy + 5.2f * s + 3 * s, s, W);
                continue;
            }
            boolean fan = Hud.zooming || Math.hypot(a.sx - W / 2f, a.sy - H / 2f) < Math.max(R * 1.6f, 20);
            if (fan) dist = oDist;   // looking right at a clump: every row says how far
            if (fan) {
                for (int k = c.size() - 1; k >= 0; k--) point(c.get(k), s * 0.85f);
                float row = 11 * s;
                boolean down = top - row * c.size() < 4;
                for (int k = 0; k < c.size(); k++) { Mk m = c.get(k); label(m, m.s.w.name, dist ? distText(m.dist) : "", a.sx, down ? a.sy + 8 * s + k * row : top - k * row, s, W, k == 0); }
            } else {
                point(a, s);
                float bxx = a.sx + 4 * s, byy = a.sy - 4 * s, br = 3.4f * s;   // count badge
                Ui.rrect(bxx - br, byy - br, bxx + br, byy + br, br, (Math.round(a.a * 255) << 24) | 0x101114);
                String n = String.valueOf(c.size());
                Ui.text(n, bxx - Ui.width(n, 0.42f * s) / 2, byy - 1.6f * s, (Math.round(a.a * 255) << 24) | 0xF4F5F8, 0.42f * s);
                label(a, c.size() + " waypoints", dist ? distText(a.dist) : "", a.sx, top, s, W, true);
            }
        }
    }
    private static double sq(double v) { return v * v; }
    /** A filled diamond: a square line turned 45 degrees (Ui.line draws a rectangle, no caps). */
    private static void diamond(float cx, float cy, float r, int col) {
        Ui.line(cx - r / 2, cy - r / 2, cx + r / 2, cy + r / 2, r * 1.4142f, col);
    }
    /** Markers used to be drawn four layers deep with Gnetum on (see Hud.render); one layer this strong looks the same. */
    private static int deep(int a) {
        if (!Hud.layered()) return a;
        float q = 1 - a / 255f;
        q *= q;
        return Math.round(255 * (1 - q * q));
    }
    private static void point(Mk m, float s) throws Exception {
        int al = Math.round(m.a * 255);
        Wp w = m.s.w;
        float r = 5.2f * s;
        diamond(m.sx, m.sy + 0.8f * s, r + 1.6f * s, (deep(Math.round(al * 0.35f)) << 24));          // soft shadow
        diamond(m.sx, m.sy, r + 1f * s, (deep(Math.round(al * 0.9f)) << 24) | 0x0E0F12);             // dark rim
        diamond(m.sx, m.sy, r, (deep(al) << 24) | w.color);
        diamond(m.sx, m.sy - r * 0.32f, r * 0.42f, (deep(Math.round(al * 0.22f)) << 24) | 0xFFFFFF);  // a little sheen on top
        int ink = (deep(al) << 24) | (luma(w.color) > 150 ? 0x101114 : 0xFFFFFF);
        if (w.icon == 0) diamond(m.sx, m.sy, r * 0.36f, ink);
        else icon(w.icon, m.sx - r * 0.5f, m.sy - r * 0.5f, r, ink, (deep(al) << 24) | w.color);
        if (m.edge) {   // a chevron pointing the way
            float len = (float) Math.hypot(m.ex, m.ey);
            if (len > 0.01f) {
                float dx = m.ex / len, dy = m.ey / len, tipX = m.sx + dx * (r + 4 * s), tipY = m.sy + dy * (r + 4 * s), bxx = m.sx + dx * (r + 1.2f * s), byy = m.sy + dy * (r + 1.2f * s);
                Ui.line(bxx - dy * 2.6f * s, byy + dx * 2.6f * s, tipX, tipY, 1.1f * s, (deep(al) << 24) | w.color);
                Ui.line(bxx + dy * 2.6f * s, byy - dx * 2.6f * s, tipX, tipY, 1.1f * s, (deep(al) << 24) | w.color);
            }
        }
    }
    /** Name in white, distance dimmer, on a slim glass pill sitting above the marker (ly = its bottom). */
    private static void label(Mk m, String name, String d, float cx, float ly, float s, int W, boolean full) throws Exception {
        if (name.isEmpty() && d.isEmpty() || m.la <= 0.01f) return;
        int al = Math.round(m.la * (full ? 255 : 230));
        float sc = Math.max(0.42f, 0.6f * s), gap = name.isEmpty() || d.isEmpty() ? 0 : 4 * s;
        float nw = name.isEmpty() ? 0 : Ui.width(name, sc), dw = d.isEmpty() ? 0 : Ui.width(d, sc * 0.9f);
        float lw = nw + gap + dw + 8 * s, lh = Math.max(7.5f, 9 * s), y1 = ly - lh;
        float lx = Math.max(2, Math.min(W - lw - 2, cx - lw / 2));
        if (oLabelBg > 0.01f) Ui.rrect(lx, y1, lx + lw, ly, lh / 2, (deep(Math.round(al * oLabelBg)) << 24) | 0x0E0F12);
        float ty = y1 + (lh - 7 * sc) / 2 + 0.3f;
        int nameRgb = oColorNames ? bright(m.s.w.color) : 0xF4F5F8;
        if (!name.isEmpty()) shadowed(name, lx + 4 * s, ty, al, nameRgb, sc);
        if (!d.isEmpty()) shadowed(d, lx + 4 * s + nw + gap, ty + 0.35f * sc, Math.round(al * 0.62f), 0xF4F5F8, sc * 0.9f);
    }
    /** Label text, with a soft drop shadow when Text shadow is on (one text-pixel down-right, dark). */
    private static void shadowed(String t, float x, float y, int al, int rgb, float sc) throws Exception {
        if (oShadow) Ui.text(t, x + sc, y + sc, (deep(Math.round(al * 0.75f)) << 24) | 0x0A0B0D, sc);
        Ui.text(t, x, y, (deep(al) << 24) | rgb, sc);
    }
    /** Under the aimed marker: how to remove it. */
    private static void hint(Mk m, float cx, float y, float s, int W) throws Exception {
        int k = bind("removeKey", 261);
        if (k <= 0) return;
        String t = (m.s.w.locked ? "Locked" : keyLabel(k) + "  remove");
        float sc = Math.max(0.4f, 0.5f * s), w = Ui.width(t, sc) + 7 * s, h = Math.max(7, 8 * s);
        float x = Math.max(2, Math.min(W - w - 2, cx - w / 2));
        Ui.rrect(x, y, x + w, y + h, h / 2, 0x990E0F12);
        Ui.text(t, x + 3.5f * s, y + (h - 7 * sc) / 2 + 0.3f, 0xB3F4F5F8, sc);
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
        backupRows = null; restoreArmed = null;   // the Restore list is re-read each time the screen opens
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
        return ("local".equals(server) ? "Singleplayer" : server.startsWith("local:") ? "Singleplayer: " + server.substring(6) : server) + ", " + d;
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
            if (importDone != null) pollImport();   // the HUD is hidden behind this screen: commit the import here too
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
        if (view == V_HERE) src = new ArrayList<>(shownHere(here));   // a copy: the memo is shared and this list gets filtered and sorted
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
    /** Moves this place's M-marked blocks into a waypoint (one waypoint for a whole trap); blocks it already has are skipped. */
    private static void addMarks(Wp w) {
        String here = place(owner);
        if (!w.place.equals(here)) { flash("Go to " + placeName(w.place) + " to add blocks to it"); return; }
        java.util.LinkedHashSet<Long> have = new java.util.LinkedHashSet<>();
        if (w.isBlock()) for (int i = 0; i + 2 < w.blocks.length; i += 3) have.add(pack(w.blocks[i], w.blocks[i + 1], w.blocks[i + 2]));
        int before = have.size();
        for (Mark m : marks) if (m.place.equals(here)) have.add(pack(m.x, m.y, m.z));
        int[] b = new int[have.size() * 3]; int i = 0;
        for (long p : have) { b[i++] = (int) (p >> 38); b[i++] = (int) (p << 52 >> 52); b[i++] = (int) (p << 26 >> 38); }
        w.blocks = b;
        marks.removeIf(m -> m.place.equals(here));
        occl.remove(w);
        save();
        int added = have.size() - before;
        flash("Added " + added + " block" + (added == 1 ? "" : "s") + " to " + w.name + "  ·  " + have.size() + " in all");
    }
    /** x (26 bits) | z (26 bits) | y (12 bits), the same packing as BlockPos.asLong. */
    private static long pack(int x, int y, int z) { return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF); }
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
            if (edWp != null) {   // traps: add blocks marked with M to this waypoint
                int nm = marksHere(here), nb = edWp.isBlock() ? edWp.blocks.length / 3 : 0;
                Ui.text(nb > 0 ? nb + " block" + (nb == 1 ? "" : "s") : "No blocks", x, y + 1, 0x80FFFFFF, 0.56f);
                if (nm > 0) btn(x + w - Ui.width("Add " + nm + " marked", 0.62f) - 14, y - 2, "Add " + nm + " marked", "ed:addmarks", null, true);
                else { String tip = keyLabel(markKey()) + " on blocks to add more"; Ui.text(tip, x + w - Ui.width(tip, 0.5f), y + 1.5f, 0x59FFFFFF, 0.5f); }
                y += 18;
            }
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
        { "b", "Names only up close", "Far markers show just distance  ·  aim to see the name", "nameNear", true },
        { "b", "Show through walls", "Off: only waypoints you can see", "walls", true },
        { "b", "Block outline", "Outline the waypoint's block within 64 blocks", "outline", true },
        { "b", "Clump nearby labels", "Overlapping labels merge into one", "clump", true },
        { "s", "Clump radius", "How close labels must be to merge", "clumpPx", 22f, new float[] { 10, 14, 18, 22, 28, 36, 48, 64 }, " px" },
        { "s", "Collapse distance", "Waypoints this many blocks apart show as one  ·  0 = off", "collapseBlocks", 0f, new float[] { 0, 1, 2, 3, 5, 8, 10, 16, 25, 32, 50, 64, 100, 128, 200, 256, 500, 1000 }, " blocks" },
        { "h", "Labels" },
        { "s", "Fade when closer than", "Labels fade as you walk up to them  ·  0 = off", "fadeNear", 8f, new float[] { 0, 2, 4, 6, 8, 12, 16, 24, 32 }, " blocks" },
        { "b", "Hide when near", "Inside the fade range labels disappear  ·  the marker stays", "hideNear", false },
        { "b", "Always show distance", "Off: only the one you aim at (and off-screen arrows)", "distAlways", true },
        { "s", "Label background", "Opacity of the pill behind each label", "labelBg", 50f, new float[] { 0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100 }, "%" },
        { "b", "Colour names", "Tint each name with its waypoint colour", "colorNames", false },
        { "b", "Text shadow", "A soft shadow under label text", "shadow", false },
        { "s", "Label height", "Lift labels further above the marker", "labelLift", 0f, new float[] { -4, -2, 0, 2, 4, 6, 8, 12, 16, 24 }, " px" },
        { "h", "Block waypoints" },
        { "c", "Block style", "How marked and saved blocks are drawn", "blockStyle", 0f, new String[] { "Outline", "Fill", "Both" } },
        { "s", "Fill opacity", "For Fill and Both", "fillAlpha", 30f, new float[] { 10, 15, 20, 25, 30, 40, 50, 60, 75, 90 }, "%" },
        { "s", "Edge opacity", "For Outline and Both", "edgeAlpha", 100f, new float[] { 20, 30, 40, 50, 60, 70, 80, 90, 100 }, "%" },
        { "b", "Blocks through walls", "See marked blocks behind other blocks", "blockXray", false },
        { "h", "Behaviour" },
        { "b", "Death waypoints", "Drop a numbered waypoint where you die", "death", true },
        { "s", "Deaths kept", "Per world, oldest removed first  ·  locked ones stay", "deathKeep", 3f, new float[] { 1, 2, 3, 5, 10, 20, 50 }, "" },
        { "b", "Overworld ↔ Nether", "Show the other dimension's waypoints at x/8 or x*8", "mirror", true },
        { "b", "Hide all waypoints", "Every marker off until you show them again", "hideAll", false },
        { "h", "Quality of life" },
        { "b", "Toggle sneak", "Its key holds sneak until you press it again", "sneak", true },
        { "b", "No sign editor popup", "Place signs without the edit screen (traps)", "noSign", false },
        { "h", "Backup & import" },
        { "a", "Back up now", "Copies waypoints and groups to config/orbit/waypoint-backups  ·  10 kept", "backup", "Back up" },
        { "a", "Import from Xaero's Minimap", "Reads xaero/minimap into groups named after each set  ·  skips ones you have", "xaero", "Import" },
        { "h", "Keybinds" },
        { "k", "Open waypoint menu", "This screen", "key", KEY },
        { "k", "Create waypoint", "Drop one where you stand", "createKey", 74 },
        { "k", "Remove waypoint", "Aim at a marker and press it", "removeKey", 261 },
        { "k", "Mark block", "Mark the block you look at  ·  Shift clears", "markKey", 77 },
        { "k", "Hide all waypoints", "Toggle every marker", "hideKey", -1 },
        { "k", "Delete unlocked", "Press twice: deletes this world's unlocked waypoints", "purgeKey", -1 },
        { "k", "Toggle sneak", "Needs Toggle sneak on", "sneakKey", -1 },
        { "k", "Sign editor popup", "Toggle No sign editor popup", "signKey", -1 },
    };
    /** OPTS plus one Restore row per backup (after the import row); rebuilt when the backups change. */
    private static List<Object[]> backupRows;
    private static Object[] restoreArmed;
    private static long restoreArmedAt;
    private static List<Object[]> rows() {
        if (backupRows != null) return backupRows;
        List<Object[]> r = new ArrayList<>();
        for (Object[] o : OPTS) {
            r.add(o);
            if ("xaero".equals(o[3])) for (Path p : backups()) {
                String[] l = backupLabel(p);
                long n = 0;
                try (var s = Files.lines(p.resolve(FILE.getFileName()), StandardCharsets.UTF_8)) { n = s.filter(x -> !x.isBlank()).count(); } catch (Exception ignored) {}
                r.add(new Object[] { "r", l[0], l[1] + "  ·  " + n + " waypoint" + (n == 1 ? "" : "s"), p });
            }
        }
        return backupRows = r;
    }
    private static void settingsPage(float dt, float slide) throws Exception {
        float x1 = X1 + SB + 12, x2 = X2 - 12;
        Ui.text("Settings", x1, Y1 + 10, 0xFFFFFFFF, 0.85f);
        Ui.text("Waypoints", x1 + Ui.width("Settings", 0.85f) + 6, Y1 + 11.6f, 0x59FFFFFF, 0.56f);
        closeX(x2 - 15, Y1 + 7);
        float top = Y1 + 30, bot = Y2 - 18, rowH = 26, headH = 20, total = 0;
        List<Object[]> rows = rows();
        for (Object[] o : rows) total += "h".equals(o[0]) ? headH : rowH;
        maxScroll = Math.max(0, total - (bot - top));
        scrollTo = Math.max(0, Math.min(maxScroll, scrollTo));
        scroll = approach(scroll, scrollTo, dt, 0.06f);
        Ui.clip(x1 - 2, top, x2 + 2, bot);
        try {
            float y = top - scroll;
            for (Object[] o : rows) {
                String kind = (String) o[0];
                float h = "h".equals(kind) ? headH : rowH;
                if (y + h < top || y > bot) { y += h; continue; }
                float x = x1 + slide, xr = x2 + slide;
                if ("h".equals(kind)) {
                    Ui.text(((String) o[1]).toUpperCase(Locale.ROOT), x, y + 9, 0x59FFFFFF, 0.54f);
                    y += h; continue;
                }
                String key = o[3] instanceof String k ? k : "";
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
                    case "a", "r" -> {
                        boolean armed = "r".equals(kind) && restoreArmed == o && System.currentTimeMillis() - restoreArmedAt < 3000;
                        String bl = "r".equals(kind) ? (armed ? "Click again" : "Restore") : (String) o[4];
                        float bw = Ui.width(bl, 0.6f) + 12, bx = xr - 8 - bw;
                        Ui.rrect(bx, cy - 6, bx + bw, cy + 6, 4, ov || armed ? 0xFF2C2F37 : 0xFF1E2026);
                        Ui.rrect(bx, cy + 5, bx + bw, cy + 6, 1, 0x50000000);
                        Ui.text(bl, bx + 6, cy - 2.6f, armed ? 0xFFFFFFFF : 0xFFE8EAF0, 0.6f);
                        if (hv) hit(x, hy1, xr, hy2, "act", o);
                    }
                    case "s", "c" -> {
                        float v = Hud.f("waypoints", key, (Float) o[4]);
                        String vs = "c".equals(kind) ? ((String[]) o[5])[Math.max(0, Math.min(((String[]) o[5]).length - 1, Math.round(v)))]
                                : ("x".equals(o[6]) ? String.format(Locale.ROOT, "%.2f", v).replaceAll("0$", "") : String.valueOf(Math.round(v))) + o[6];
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
                case "ed:addmarks" -> { if (edWp != null) addMarks(edWp); }
                case "ed:delete" -> {
                    if (edWp != null && now - edDelArmed < 3000) {
                        Wp w = edWp;
                        all.removeIf(q -> q == w);
                        if (guide != null && guide.w == w) guide = null;
                        save(); edOpen = false; flash("Deleted " + w.name);
                    } else edDelArmed = now;
                }
                case "opt" -> { Object[] o = (Object[]) ref; String k = (String) o[3]; set(k, !opt(k, (Boolean) o[4])); }
                case "act" -> {
                    Object[] o = (Object[]) ref;
                    if ("r".equals(o[0])) {
                        if (restoreArmed == o && now - restoreArmedAt < 3000) {
                            restoreArmed = null;
                            flash(restore((Path) o[3]) ? "Restored the backup from " + o[1] + "  ·  the old list was backed up first" : "Restore failed, nothing changed");
                            backupRows = null;
                        } else { restoreArmed = o; restoreArmedAt = now; }
                    } else if ("backup".equals(o[3])) {
                        Path p = backup(null);
                        flash(p == null ? "Nothing to back up yet" : "Backed up  ·  config/orbit/waypoint-backups/" + p.getFileName());
                    } else if ("xaero".equals(o[3])) xaeroImport();
                }
                case "dec", "inc" -> {
                    Object[] o = (Object[]) ref;
                    if ("c".equals(o[0])) {   // a choice: steps round
                        int len = ((String[]) o[5]).length, cur = Math.round(Hud.f("waypoints", (String) o[3], (Float) o[4]));
                        set((String) o[3], (float) Math.floorMod(cur + (act.equals("inc") ? 1 : -1), len));
                        break;
                    }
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
