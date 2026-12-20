package orbit.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Minimap (HUD module "minimap") and the full-screen map (its key, comma by default). Orbit's own code.
 *
 * Cache: one 1024 x 1024 texture, 1 pixel per block, wrapped (world x mod 1024), so it never moves as you walk. Each
 * 16 x 16 chunk slot remembers which chunk it holds; chunks are scanned on the render thread (where the client world
 * lives, so no locking) a few per frame within a time budget, nearest first, re-scanned on a timer (near ones often),
 * and each scan uploads only its own 16 x 16 rectangle. Colours are the blocks' map colours, shaded by the height
 * step to the north neighbour, water by its depth. Dimensions with a ceiling (Nether) use cave mode: a slice from the
 * player's head down to the first floor, walls dark.
 *
 * Drawing: the map is ONE GUI element per frame (a fan of quads for the round map, one quad for the square one),
 * built straight from the texture with a repeating sampler, so rotation and the wrap cost nothing extra.
 * Any reflection failure turns the minimap off with one "[Orbit] minimap off: ..." line; the game carries on.
 */
public final class Minimap {
    private Minimap() {}

    static final int KEY = 44;   // comma: the full map
    static int key() { return (int) Hud.f(ID, "key", KEY); }
    private static final String ID = "minimap";
    static boolean enabled() { return !off && Hud.b(ID, "on", false); }

    private static final int S = 1024, SC = S >> 4, R = 31;   // texture size in blocks, chunk slots per side, scan radius in chunks
    private static final long EMPTY = Long.MIN_VALUE;
    private static boolean ready, off;
    static boolean off() { return off; }
    private static void fail(String where, Throwable t) {
        if (off) return;
        off = true;
        System.out.println("[Orbit] minimap off: " + where + ": " + t);
    }

    // ------------------------------------------------------------------ reflection
    private static MethodHandle hWorld, hChunkMgr, hGetChunk, hSections, hSecEmpty, hSecState, hMapColor, hRgb, hBottom, hDim, hCeiling;
    private static MethodHandle hSetPx, hFill, hWrite, hEncoder, hUpload, hLerp, hTicks, hTickProg, hVx, hVy, hVz, hYaw, hPlayers, hInvisible, hSpectator;
    private static MethodHandle hState, hAdd, hMats, hM00, hM01, hM10, hM11, hM20, hM21, hRect, hVertex, hTex, hColor, hPush, hPop, hTranslate, hRotate;
    private static Object FULL, CLEAR, WATER, image, texture, gpuTex, setup, pipeline, device, SKY;
    private static MethodHandle hBlock, hClose, hCopyPx, hGetPx, hNewImg, hNewTex, hGpu, hView, hSampler, hSetup, hServerOf, hWorldKey, hSky, hPos, hEntities, hType;
    private static ClassLoader cl0;
    private static Class<?> simple;

    private static MethodHandle mh(Method m, Class<?> ret, Class<?>... params) throws IllegalAccessException {
        return MethodHandles.lookup().unreflect(m).asType(MethodType.methodType(ret, params));
    }
    private static MethodHandle getter(Field f, Class<?> ret) throws IllegalAccessException {
        f.setAccessible(true);
        return MethodHandles.lookup().unreflectGetter(f).asType(MethodType.methodType(ret, Object.class));
    }
    private static Class<?> c(ClassLoader cl, String n) throws ClassNotFoundException { return Class.forName(n.contains(".") ? n : "net.minecraft." + n, false, cl); }

    private static void init() throws Throwable {
        Object mc = Hud.client();
        ClassLoader cl = mc.getClass().getClassLoader();
        Class<?> mcC = c(cl, "class_310"), world = c(cl, "class_1937"), cworld = c(cl, "class_638"), mgr = c(cl, "class_631"), status = c(cl, "class_2806");
        Class<?> chunk = c(cl, "class_2791"), sec = c(cl, "class_2826"), state = c(cl, "class_4970$class_4971"), color = c(cl, "class_3620");
        Class<?> entity = c(cl, "class_1297"), vec = c(cl, "class_243"), img = c(cl, "class_1011"), tex = c(cl, "class_1043"), atex = c(cl, "class_1044");
        hWorld = getter(mcC.getField("field_1687"), Object.class);
        hChunkMgr = mh(cworld.getMethod("method_2935"), Object.class, Object.class);
        hGetChunk = mh(mgr.getMethod("method_2857", int.class, int.class, status, boolean.class), Object.class, Object.class, int.class, int.class, Object.class, boolean.class);
        FULL = status.getField("field_12803").get(null);
        hSections = mh(chunk.getMethod("method_12006"), Object.class, Object.class);
        hSecEmpty = mh(sec.getMethod("method_38292"), boolean.class, Object.class);
        hSecState = mh(sec.getMethod("method_12254", int.class, int.class, int.class), Object.class, Object.class, int.class, int.class, int.class);
        hMapColor = getter(state.getDeclaredField("field_23171"), Object.class);
        hRgb = getter(color.getField("field_16011"), int.class);
        CLEAR = color.getField("field_16008").get(null); WATER = color.getField("field_16019").get(null);
        hBottom = mh(world.getMethod("method_31607"), int.class, Object.class);
        hDim = mh(world.getMethod("method_8597"), Object.class, Object.class);
        hCeiling = mh(c(cl, "class_2874").getMethod("comp_643"), boolean.class, Object.class);
        hSetPx = mh(img.getMethod("method_61941", int.class, int.class, int.class), void.class, Object.class, int.class, int.class, int.class);
        hFill = mh(img.getMethod("method_4326", int.class, int.class, int.class, int.class, int.class), void.class, Object.class, int.class, int.class, int.class, int.class, int.class);
        Class<?> rs = c(cl, "com.mojang.blaze3d.systems.RenderSystem"), dev = c(cl, "com.mojang.blaze3d.systems.GpuDevice"), enc = c(cl, "com.mojang.blaze3d.systems.CommandEncoder");
        Class<?> gtex = c(cl, "com.mojang.blaze3d.textures.GpuTexture");
        device = rs.getMethod("getDevice").invoke(null);
        hEncoder = mh(dev.getMethod("createCommandEncoder"), Object.class, Object.class);
        Class<?>[] wp = { gtex, img, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class };
        Class<?>[] wt = { Object.class, Object.class, Object.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class };
        hWrite = mh(enc.getMethod("writeToTexture", wp), void.class, wt);
        hUpload = mh(tex.getMethod("method_4524"), void.class, Object.class);
        // the texture: allocated once, cleared, uploaded by its constructor
        image = img.getConstructor(int.class, int.class, boolean.class).newInstance(S, S, false);
        hFill.invokeExact(image, 0, 0, S, S, 0);
        java.util.function.Supplier<String> label = () -> "Orbit minimap";
        cl0 = cl;
        hNewImg = MethodHandles.lookup().unreflectConstructor(img.getConstructor(int.class, int.class, boolean.class)).asType(MethodType.methodType(Object.class, int.class, int.class, boolean.class));
        hNewTex = MethodHandles.lookup().unreflectConstructor(tex.getConstructor(java.util.function.Supplier.class, img)).asType(MethodType.methodType(Object.class, java.util.function.Supplier.class, Object.class));
        hGpu = mh(atex.getMethod("method_68004"), Object.class, Object.class);
        hView = mh(atex.getMethod("method_71659"), Object.class, Object.class);
        hSampler = mh(atex.getMethod("method_75484"), Object.class, Object.class);   // NativeImageBackedTexture: repeating, nearest
        hSetup = mh(c(cl, "class_11231").getMethod("method_70900", c(cl, "com.mojang.blaze3d.textures.GpuTextureView"), c(cl, "class_12137")), Object.class, Object.class, Object.class);
        hClose = mh(atex.getMethod("close"), void.class, Object.class);
        hCopyPx = mh(img.getMethod("method_61942"), int[].class, Object.class);
        hGetPx = mh(img.getMethod("method_61940", int.class, int.class), int.class, Object.class, int.class, int.class);
        hBlock = mh(state.getMethod("method_26204"), Object.class, Object.class);
        hServerOf = mh(mcC.getMethod("method_1576"), Object.class, Object.class);
        hWorldKey = mh(world.getMethod("method_27983"), Object.class, Object.class);
        Class<?> bp = c(cl, "class_2338"), lt = c(cl, "class_1944");
        SKY = lt.getField("field_9284").get(null);
        hSky = mh(c(cl, "class_1920").getMethod("method_8314", lt, bp), int.class, Object.class, Object.class, Object.class);
        hPos = MethodHandles.lookup().unreflectConstructor(bp.getConstructor(int.class, int.class, int.class)).asType(MethodType.methodType(Object.class, int.class, int.class, int.class));
        hEntities = mh(cworld.getMethod("method_18112"), Object.class, Object.class);
        hType = mh(entity.getMethod("method_5864"), Object.class, Object.class);
        texture = (Object) hNewTex.invokeExact((java.util.function.Supplier<String>) label, image);
        gpuTex = (Object) hGpu.invokeExact(texture);
        setup = (Object) hSetup.invokeExact((Object) hView.invokeExact(texture), (Object) hSampler.invokeExact(texture));
        structInit(cl);
        pipeline = c(cl, "class_10799").getField("field_56883").get(null);   // RenderPipelines.GUI_TEXTURED
        // player, camera
        hLerp = mh(entity.getMethod("method_30950", float.class), Object.class, Object.class, float.class);
        hTicks = mh(mcC.getMethod("method_61966"), Object.class, Object.class);
        hTickProg = mh(c(cl, "class_9779").getMethod("method_60637", boolean.class), float.class, Object.class, boolean.class);
        hVx = getter(vec.getField("field_1352"), double.class); hVy = getter(vec.getField("field_1351"), double.class); hVz = getter(vec.getField("field_1350"), double.class);
        hYaw = mh(entity.getMethod("method_36454"), float.class, Object.class);
        hPlayers = mh(world.getMethod("method_18456"), Object.class, Object.class);
        hInvisible = mh(entity.getMethod("method_5767"), boolean.class, Object.class);
        hSpectator = mh(c(cl, "class_1657").getMethod("method_7325"), boolean.class, Object.class);
        // GUI: our own element in the GUI render state
        Class<?> dc = c(cl, "class_332"), grs = c(cl, "class_11246"), vc = c(cl, "class_4588"), m2 = c(cl, "org.joml.Matrix3x2fc"), stack = c(cl, "org.joml.Matrix3x2fStack");
        simple = c(cl, "class_11244");
        hState = getter(dc.getDeclaredField("field_59826"), Object.class);
        hAdd = mh(grs.getMethod("method_70919", simple), void.class, Object.class, Object.class);
        hMats = mh(dc.getMethod("method_51448"), Object.class, Object.class);
        hM00 = mh(m2.getMethod("m00"), float.class, Object.class); hM01 = mh(m2.getMethod("m01"), float.class, Object.class);
        hM10 = mh(m2.getMethod("m10"), float.class, Object.class); hM11 = mh(m2.getMethod("m11"), float.class, Object.class);
        hM20 = mh(m2.getMethod("m20"), float.class, Object.class); hM21 = mh(m2.getMethod("m21"), float.class, Object.class);
        hRect = MethodHandles.lookup().unreflectConstructor(c(cl, "class_8030").getConstructor(int.class, int.class, int.class, int.class)).asType(MethodType.methodType(Object.class, int.class, int.class, int.class, int.class));
        hVertex = mh(vc.getMethod("method_22912", float.class, float.class, float.class), Object.class, Object.class, float.class, float.class, float.class);
        hTex = mh(vc.getMethod("method_22913", float.class, float.class), Object.class, Object.class, float.class, float.class);
        hColor = mh(vc.getMethod("method_39415", int.class), Object.class, Object.class, int.class);
        hPush = mh(stack.getMethod("pushMatrix"), Object.class, Object.class); hPop = mh(stack.getMethod("popMatrix"), Object.class, Object.class);
        hTranslate = mh(stack.getMethod("translate", float.class, float.class), Object.class, Object.class, float.class, float.class);
        hRotate = mh(stack.getMethod("rotate", float.class), Object.class, Object.class, float.class);
        hud = new Element(setup); full = new Element(setup);
        hud.proxy = java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { simple }, hud);
        full.proxy = java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { simple }, full);
        java.util.Arrays.fill(tag, EMPTY);
        ready = true;
        System.out.println("[Orbit] minimap ready");
    }
    private static boolean ensure() {
        if (off) return false;
        if (ready) return true;
        try { init(); return true; } catch (Throwable t) { fail("setup", t); return false; }
    }

    // ------------------------------------------------------------------ the GUI element: quads straight from our texture
    private static Element hud, full;
    /** One SimpleGuiElementRenderState (a Proxy): vertices in GUI coordinates (already through the pose), our texture. */
    private static final class Element implements InvocationHandler {
        float[] v = new float[4 * 4 * 32];   // x, y, u, v per vertex
        int n, color = -1;
        Object bounds, proxy, tsetup;
        Element(Object tsetup) { this.tsetup = tsetup; }
        Element(Object tsetup, ClassLoader cl) { this.tsetup = tsetup; proxy = java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { simple }, this); }
        float minX, minY, maxX, maxY;
        float a, b, cc, d, e, f;   // pose: x' = a x + cc y + e, y' = b x + d y + f
        void begin(Object ctx, int argb) throws Throwable {
            Object m = (Object) hMats.invokeExact(ctx);
            a = (float) hM00.invokeExact(m); b = (float) hM01.invokeExact(m); cc = (float) hM10.invokeExact(m);
            d = (float) hM11.invokeExact(m); e = (float) hM20.invokeExact(m); f = (float) hM21.invokeExact(m);
            n = 0; color = argb; minX = minY = Float.MAX_VALUE; maxX = maxY = -Float.MAX_VALUE;
        }
        void add(float x, float y, float u, float w) {
            if ((n + 1) * 4 > v.length) v = java.util.Arrays.copyOf(v, v.length * 2);
            float X = a * x + cc * y + e, Y = b * x + d * y + f;
            int i = n++ * 4;
            v[i] = X; v[i + 1] = Y; v[i + 2] = u; v[i + 3] = w;
            if (X < minX) minX = X; if (X > maxX) maxX = X; if (Y < minY) minY = Y; if (Y > maxY) maxY = Y;
        }
        void submit(Object ctx) throws Throwable {
            if (n < 4) return;
            int x = (int) Math.floor(minX), y = (int) Math.floor(minY);
            bounds = (Object) hRect.invokeExact(x, y, Math.max(1, (int) Math.ceil(maxX) - x), Math.max(1, (int) Math.ceil(maxY) - y));
            hAdd.invokeExact((Object) hState.invokeExact(ctx), proxy);
        }
        @Override public Object invoke(Object p, Method m, Object[] args) {
            try { return invoke0(p, m, args); } catch (Throwable t) { fail("element", t); return zero(m.getReturnType()); }
        }
        private Object invoke0(Object p, Method m, Object[] args) throws Throwable {
            switch (m.getName()) {
                case "method_70917" -> emit(args[0]);   // setupVertices
                case "comp_4055" -> { return pipeline; }
                case "comp_4056" -> { return tsetup; }
                case "comp_4069" -> { return null; }      // scissorArea
                case "comp_4274" -> { return bounds; }
                case "hashCode" -> { return System.identityHashCode(p); }
                case "equals" -> { return p == args[0]; }
                case "toString" -> { return "Orbit map"; }
                default -> { if (m.isDefault()) return InvocationHandler.invokeDefault(p, m, args); return zero(m.getReturnType()); }
            }
            return null;
        }
        private static Object zero(Class<?> r) {
            return r == boolean.class ? Boolean.FALSE : r == int.class ? (Object) 0 : r == float.class ? (Object) 0f : r == long.class ? (Object) 0L : r == double.class ? (Object) 0d : null;
        }
        private void emit(Object vc) {
            if (broken) return;   // a failed vertex call is never retried mid-quad
            try {   // runs inside the GUI renderer: never let anything escape into it
                int col = color, cnt = n - n % 4;
                for (int i = 0; i < cnt; i++) {
                    int k = i * 4;
                    Object o = (Object) hVertex.invokeExact(vc, v[k], v[k + 1], 0f);
                    o = (Object) hTex.invokeExact(vc, v[k + 2], v[k + 3]);
                    o = (Object) hColor.invokeExact(vc, col);
                }
            } catch (Throwable t) { broken = true; fail("draw", t); }
        }
    }
    private static boolean broken;

    // ------------------------------------------------------------------ the cache: scanning
    private static final long[] tag = new long[SC * SC];          // which chunk each slot holds (EMPTY: none)
    private static final int[] nextAt = new int[SC * SC], scanY = new int[SC * SC];
    private static final boolean[] scanned = new boolean[SC * SC];
    private static final int[] SPIRAL;   // chunk offsets, nearest first: ((dx + 64) << 8) | (dz + 64)
    static {
        int n = 2 * R + 1;
        Integer[] o = new Integer[n * n];
        int k = 0;
        for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) o[k++] = ((dx + 64) << 8) | (dz + 64);
        java.util.Arrays.sort(o, (p, q) -> { int px = (p >> 8) - 64, pz = (p & 255) - 64, qx = (q >> 8) - 64, qz = (q & 255) - 64; return Integer.compare(px * px + pz * pz, qx * qx + qz * qz); });
        SPIRAL = new int[o.length];
        for (int i = 0; i < o.length; i++) SPIRAL[i] = o[i];
    }
    private static final long T0 = System.currentTimeMillis();
    private static Object lastWorld;
    private static boolean cave, subUpload = true;
    private static long fullAt;
    private static int bottom, cursor, lastPcx = Integer.MIN_VALUE, lastPcz, lastFeet;
    private static Object[] secs;
    private static double camX, camY, camZ;
    private static float camYaw;
    static long scanNs;   // for tests: total scan time

    private static long key(int cx, int cz) { return ((long) cx << 32) | (cz & 0xFFFFFFFFL); }

    /** Each frame the minimap or the full map shows: follows the player and scans a few chunks (time-boxed). */
    static void scan(Object player) {
        if (!ensure() || player == null) return;
        long t0 = System.nanoTime();
        try {
            Object w = (Object) hWorld.invokeExact(Hud.client());
            if (w == null) { lastWorld = null; owner = null; return; }
            if (w != lastWorld) {   // new world or dimension: start over
                lastWorld = w;
                resetLive();
                bottom = (int) hBottom.invokeExact(w);
                ceiling = (boolean) hCeiling.invokeExact((Object) hDim.invokeExact(w));
                sp = (Object) hServerOf.invokeExact(Hud.client()) != null;
                worldChanged(w);
            }
            float tp = (float) hTickProg.invokeExact((Object) hTicks.invokeExact(Hud.client()), true);
            Object pos = (Object) hLerp.invokeExact(player, tp);
            camX = (double) hVx.invokeExact(pos); camY = (double) hVy.invokeExact(pos); camZ = (double) hVz.invokeExact(pos);
            camYaw = (float) hYaw.invokeExact(player);
            int pcx = (int) Math.floor(camX) >> 4, pcz = (int) Math.floor(camZ) >> 4, feet = (int) Math.floor(camY + 0.2);
            long ms = System.currentTimeMillis();
            // cave view: on, off, or auto (a dimension with a roof, or no sky above your head)
            String cm = Hud.s(ID, "cave", "auto");
            if (ms - skyAt > 500) {   // no sky at your head: underground (0 to go in, 3+ to come out, so it doesn't flap)
                skyAt = ms;
                int sky = (int) hSky.invokeExact(w, SKY, (Object) hPos.invokeExact((int) Math.floor(camX), feet + 1, (int) Math.floor(camZ)));
                underground = underground ? sky < 3 : sky == 0;
            }
            boolean want = cm.equals("on") || cm.equals("auto") && (ceiling || underground);
            if (want != cave) { cave = want; resetLive(); }
            if (pcx != lastPcx || pcz != lastPcz || cave && Math.abs(feet - lastFeet) >= 2) { cursor = 0; lastPcx = pcx; lastPcz = pcz; lastFeet = feet; }
            Object mgr = (Object) hChunkMgr.invokeExact(w);
            int now = (int) (ms - T0), chunks = 0, clears = 0;
            for (int i = 0; i < 640; i++) {
                if (cursor >= SPIRAL.length) cursor = 0;
                int off = SPIRAL[cursor++], dx = (off >> 8) - 64, dz = (off & 255) - 64, cx = pcx + dx, cz = pcz + dz;
                int slot = (cx & (SC - 1)) | (cz & (SC - 1)) << 6;
                long k = key(cx, cz);
                boolean mine = tag[slot] == k;
                if (mine && now - nextAt[slot] < 0 && !(cave && scanned[slot] && Math.abs(scanY[slot] - lastFeet) >= 2)) continue;
                Object ch = (Object) hGetChunk.invokeExact(mgr, cx, cz, FULL, false);
                if (ch == null) {
                    if (!mine) {
                        if (tag[slot] != EMPTY) { if (clears++ >= 16) { cursor--; break; } clearSlot(slot); }
                        tag[slot] = k; scanned[slot] = false;
                    }
                    nextAt[slot] = now + 500;
                    continue;
                }
                boolean saved = scanChunk(mgr, ch, cx, cz, slot, lastFeet);
                tag[slot] = k; scanned[slot] = true; scanY[slot] = lastFeet;
                int dist = Math.max(Math.abs(dx), Math.abs(dz));
                nextAt[slot] = now + (!saved ? 300 : dist <= 1 ? 700 : dist <= 4 ? 3000 : 12000);   // not saved yet: its region is still loading
                if (++chunks >= 4 || System.nanoTime() - t0 > 200_000) break;
            }
            if (!fullDirty.isEmpty() && ms - fullAt > 250) { fullAt = ms; for (Object t : fullDirty) hUpload.invokeExact(t); fullDirty.clear(); }
            regionsTick(ms);
            structTick(w, ms);
        } catch (Throwable t) { fail("scan", t); }
        scanNs += System.nanoTime() - t0;
    }
    private static boolean ceiling, underground, sp;
    private static long skyAt;
    /** Forget the live cache (world change, cave view switched): it refills in a moment. */
    private static void resetLive() throws Throwable {
        hFill.invokeExact(image, 0, 0, S, S, 0);
        hUpload.invokeExact(texture);
        java.util.Arrays.fill(tag, EMPTY);
        java.util.Arrays.fill(scanned, false);
        cursor = 0;
    }
    private static void clearSlot(int slot) throws Throwable {
        int x0 = (slot & (SC - 1)) << 4, z0 = (slot >> 6) << 4;
        hFill.invokeExact(image, x0, z0, 16, 16, 0);
        upload(texture, gpuTex, image, x0, z0, 16);
    }
    /** Sends a size x size square of img to the GPU (or the whole texture a moment later where that isn't supported). */
    private static void upload(Object tex, Object gpu, Object img, int x0, int z0, int size) throws Throwable {
        if (subUpload) {
            try { hWrite.invokeExact((Object) hEncoder.invokeExact(device), gpu, img, 0, 0, x0, z0, size, size, x0, z0); return; }
            catch (Throwable t) { subUpload = false; System.out.println("[Orbit] minimap: partial uploads unsupported here, uploading whole (" + t + ")"); }
        }
        fullDirty.add(tex);
    }
    private static final java.util.Set<Object> fullDirty = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private static final int[] northY = new int[16], rowY = new int[16], hits = new int[16], hitX = new int[hits.length], hitZ = new int[hits.length];
    private static int colY, colRgb, colDepth;   // column(): the surface's y, colour (0 = none), water depth
    private static boolean colWall;
    private static Object colState, atState;      // the block shown (under water: the floor), the last mcAt's block state

    /** Scans one chunk into the live cache, and (surface view) into its saved region. False: its region wasn't ready. */
    private static boolean scanChunk(Object mgr, Object ch, int cx, int cz, int slot, int feet) throws Throwable {
        Object north = (Object) hGetChunk.invokeExact(mgr, cx, cz - 1, FULL, false);
        if (north != null) {
            secs = (Object[]) (Object) hSections.invokeExact(north);
            for (int lx = 0; lx < 16; lx++) { column(lx, 15, feet); northY[lx] = colRgb != 0 ? colY : Integer.MIN_VALUE; }
        } else java.util.Arrays.fill(northY, Integer.MIN_VALUE);
        secs = (Object[]) (Object) hSections.invokeExact(ch);
        Region reg = null;
        boolean saved = true, look = !sp && structOn && Hud.b(ID, "structures", true);
        if (!cave && folder != null) { reg = region(cx >> 5, cz >> 5, true); saved = reg != null; }
        if (look) { java.util.Arrays.fill(hits, 0); java.util.Arrays.fill(hitX, 0); java.util.Arrays.fill(hitZ, 0); }
        int x0 = (slot & (SC - 1)) << 4, z0 = (slot >> 6) << 4, rx0 = (cx & 31) << 4, rz0 = (cz & 31) << 4;
        for (int lz = 0; lz < 16; lz++) for (int lx = 0; lx < 16; lx++) {
            column(lx, lz, feet);
            int up = lz == 0 ? northY[lx] : rowY[lx], argb = 0;
            if (colRgb != 0) {
                int rgb = colRgb & 0xFFFFFF;
                if (colWall) rgb = mul(rgb, 0.42f);
                else if (colDepth == 0 && up != Integer.MIN_VALUE) { int dh = colY - up; rgb = mul(rgb, dh > 2 ? 1.08f : dh > 0 ? 1f : dh == 0 ? 0.9f : dh >= -2 ? 0.78f : 0.7f); }
                argb = 0xFF000000 | rgb;
                rowY[lx] = colY;
                if (look && colState != null) {   // servers: only what this surface pass already shows
                    Integer t = SURFACE.get((Object) hBlock.invokeExact(colState));
                    if (t != null) { hits[t]++; hitX[t] += lx; hitZ[t] += lz; }
                }
            } else rowY[lx] = Integer.MIN_VALUE;
            hSetPx.invokeExact(image, x0 + lx, z0 + lz, argb);
            if (reg != null && argb != 0) hSetPx.invokeExact(reg.img, rx0 + lx, rz0 + lz, argb);
        }
        upload(texture, gpuTex, image, x0, z0, 16);
        if (reg != null) { upload(reg.tex, reg.gpu, reg.img, rx0, rz0, 16); reg.dirty = true; }
        if (look) for (int t = 0; t < hits.length; t++) if (hits[t] >= SURFACE_MIN[t] && SURFACE_MIN[t] > 0) seen(t, (cx << 4) + hitX[t] / hits[t], (cz << 4) + hitZ[t] / hits[t]);
        return saved;
    }
    private static Object mcAt(int y, int lx, int lz) throws Throwable {
        int si = (y - bottom) >> 4;
        if (si < 0 || si >= secs.length) return CLEAR;
        Object sec = secs[si];
        if (sec == null || (boolean) hSecEmpty.invokeExact(sec)) return CLEAR;
        atState = (Object) hSecState.invokeExact(sec, lx, (y - bottom) & 15, lz);
        return (Object) hMapColor.invokeExact(atState);
    }
    /** The top of one column (cave mode: the floor under the player's head, or a wall). */
    private static void column(int lx, int lz, int feet) throws Throwable {
        colRgb = 0; colDepth = 0; colWall = false; colState = null;
        Object mc = CLEAR;
        int y = Integer.MIN_VALUE;
        if (cave) {
            int head = feet + 1;
            mc = mcAt(head, lx, lz);
            if (mc != CLEAR && mc != WATER) { colY = head; colRgb = 0xFF000000 | (int) hRgb.invokeExact(mc); colWall = true; colState = atState; return; }
            int stop = Math.max(bottom, feet - (sp ? 64 : 24));   // servers: only the layer around your own height
            for (y = mc == WATER ? head : feet; y >= stop; y--) { mc = mcAt(y, lx, lz); if (mc != CLEAR) break; }
            if (y < stop) return;
            colState = atState;
        } else {
            outer:
            for (int si = secs.length - 1; si >= 0; si--) {
                Object sec = secs[si];
                if (sec == null || (boolean) hSecEmpty.invokeExact(sec)) continue;
                for (int ly = 15; ly >= 0; ly--) {
                    Object st = (Object) hSecState.invokeExact(sec, lx, ly, lz), m = (Object) hMapColor.invokeExact(st);
                    if (m != CLEAR) { mc = m; y = bottom + (si << 4) + ly; colState = st; break outer; }
                }
            }
            if (y == Integer.MIN_VALUE) return;
        }
        colY = y;
        int rgb = (int) hRgb.invokeExact(mc);
        if (mc == WATER) {   // depth: deeper is darker; shallow water shows a little of its floor
            int depth = 1, stop = Math.max(bottom, y - 24);
            Object floor = CLEAR;
            for (int yy = y - 1; yy >= stop; yy--) { floor = mcAt(yy, lx, lz); if (floor != WATER) { if (floor != CLEAR) colState = atState; break; } depth++; }
            float t = Math.min(depth, 10) / 10f;
            if (floor != WATER && floor != CLEAR && depth <= 3) rgb = mix((int) hRgb.invokeExact(floor), rgb, 0.55f + 0.15f * depth);
            rgb = mul(rgb, 1.0f - 0.38f * t);
            colDepth = depth;
        }
        colRgb = 0xFF000000 | rgb;
    }
    private static int mul(int rgb, float k) {
        int r = Math.min(255, (int) (((rgb >> 16) & 255) * k)), g = Math.min(255, (int) (((rgb >> 8) & 255) * k)), b = Math.min(255, (int) ((rgb & 255) * k));
        return r << 16 | g << 8 | b;
    }
    private static int mix(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t), g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t), bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | bl;
    }

    // ------------------------------------------------------------------ explored regions, saved (like a world map)
    // Surface scans also go into 512 x 512 region images kept per server/world and dimension in orbit-map/, written in
    // the background every 10 s and when you leave, read back lazily when the full map shows them. A small overview
    // texture (one 32 x 32 tile per region) draws everything at once when zoomed far out. Cave view is never saved.
    private static final int RS = 512, LOW = 32, OV = 64, MAXR = 48;
    private static final class Region {
        final long key; final int rx, rz; final Object img, tex, gpu; final Element el; boolean dirty; long used;
        Region(long key, int rx, int rz, Object img) throws Throwable {
            this.key = key; this.rx = rx; this.rz = rz; this.img = img;
            java.util.function.Supplier<String> l = () -> "Orbit map region";
            tex = (Object) hNewTex.invokeExact(l, img);
            gpu = (Object) hGpu.invokeExact(tex);
            el = new Element((Object) hSetup.invokeExact((Object) hView.invokeExact(tex), (Object) hSampler.invokeExact(tex)), cl0);
        }
    }
    private static final java.util.HashMap<Long, Region> regions = new java.util.HashMap<>();
    private static final java.util.HashSet<Long> wantFull = new java.util.HashSet<>(), wantLow = new java.util.HashSet<>();
    private static final java.util.concurrent.ConcurrentLinkedQueue<Object[]> arrived = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final java.util.Set<Long> onDisk = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.ExecutorService io = java.util.concurrent.Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "Orbit map files"); t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); return t; });
    private static java.nio.file.Path folder;
    private static volatile int gen;
    private static volatile boolean listed;   // the folder listing is done: a region not on disk is really unexplored
    private static long savedAt;
    private static boolean ioWarned;
    private static MethodHandle hRead, hWritePng, hImgClose, hImgW;
    private static void ioWarn(String what, Throwable t) { if (!ioWarned) { ioWarned = true; System.out.println("[Orbit] minimap: " + what + ": " + t); } }
    private static String safe(String s) { return s.isEmpty() ? "unknown" : s.replaceAll("[^A-Za-z0-9._-]", "_"); }

    private static void worldChanged(Object w) throws Throwable {
        if (folder != null) for (Region r : regions.values()) if (r.dirty) save(r);
        for (Region r : regions.values()) { fullDirty.remove(r.tex); hClose.invokeExact(r.tex); }
        regions.clear(); wantFull.clear(); wantLow.clear(); onDisk.clear(); gen++;
        for (Object[] a; (a = arrived.poll()) != null; ) if (a[2] != null) hImgClose.invokeExact(a[2]);
        if (ovImg != null) { hFill.invokeExact(ovImg, 0, 0, OV * LOW, OV * LOW, 0); hUpload.invokeExact(ovTex); java.util.Arrays.fill(ovTag, EMPTY); }
        seenList.clear(); spFound = new St[16]; qWorld = null; qGen++; qBusy = false; fullDirty.clear(); listed = false;
        folder = null;
        if (hRead == null) {
            Class<?> img = c(cl0, "class_1011");
            hRead = mh(img.getMethod("method_4309", java.io.InputStream.class), Object.class, java.io.InputStream.class);
            hWritePng = mh(img.getMethod("method_4314", java.nio.file.Path.class), void.class, Object.class, java.nio.file.Path.class);
            hImgClose = mh(img.getMethod("close"), void.class, Object.class);
            hImgW = mh(img.getMethod("method_4307"), int.class, Object.class);
        }
        String name;
        Object server = (Object) hServerOf.invokeExact(Hud.client());
        if (server != null) {
            String dir = "world";
            try { Object ses = Refl.field(server, "field_23784").get(server); dir = (String) ses.getClass().getMethod("method_27005").invoke(ses); } catch (Throwable ignored) {}
            name = "sp-" + dir;
        } else name = "mp-" + (Fight.ready ? Fight.server() : "");
        Object key = (Object) hWorldKey.invokeExact(w);
        String dim = String.valueOf(key.getClass().getMethod("method_29177").invoke(key));
        java.nio.file.Path f = java.nio.file.Path.of("orbit-map", safe(name), safe(dim));
        folder = f;
        int g = gen;
        io.execute(() -> {   // what was explored here before: listed once
            try (var ls = java.nio.file.Files.newDirectoryStream(f, "r.*.png")) {
                for (java.nio.file.Path p : ls) {
                    String[] q = p.getFileName().toString().split("\\.");
                    try { if (q.length == 4 && g == gen) onDisk.add(key(Integer.parseInt(q[1]), Integer.parseInt(q[2]))); } catch (NumberFormatException ignored) {}
                }
            } catch (java.nio.file.NoSuchFileException ignored) {
            } catch (Throwable t) { ioWarn("map folder not read", t); }
            if (g == gen) listed = true;
        });
    }
    /** Back on the title screen (Hud, every frame without a world): save what was explored and let the world go. */
    static void left() {
        if (folder == null && lastWorld == null) return;
        try {
            for (Region r : regions.values()) { if (r.dirty && folder != null) save(r); fullDirty.remove(r.tex); hClose.invokeExact(r.tex); }
            regions.clear(); wantFull.clear(); wantLow.clear(); gen++;
        } catch (Throwable t) { fail("save on leave", t); }
        folder = null; lastWorld = null; owner = null; qGen++; qBusy = false;
    }
    /** The loaded region (marked used), or null; request: start loading it if it isn't. */
    private static Region region(int rx, int rz, boolean request) {
        long k = key(rx, rz);
        Region r = regions.get(k);
        if (r != null) { r.used = System.currentTimeMillis(); return r; }
        if (request && folder != null && wantFull.add(k)) load(rx, rz, true);
        return null;
    }
    private static void load(int rx, int rz, boolean full) {
        long k = key(rx, rz); int g = gen;
        java.nio.file.Path f = folder.resolve("r." + rx + "." + rz + ".png");
        io.execute(() -> {
            Object img = null; int[] low = null;
            try {
                if (java.nio.file.Files.exists(f)) {
                    try (java.io.InputStream in = java.nio.file.Files.newInputStream(f)) { img = (Object) hRead.invokeExact(in); }
                    if ((int) hImgW.invokeExact(img) != RS) { hImgClose.invokeExact(img); img = null; }
                    else {
                        low = new int[LOW * LOW];
                        for (int i = 0; i < low.length; i++) low[i] = (int) hGetPx.invokeExact(img, (i & (LOW - 1)) * 16 + 8, (i / LOW) * 16 + 8);
                        if (!full) { hImgClose.invokeExact(img); img = null; }
                    }
                }
            } catch (Throwable t) {
                ioWarn("region not read", t);
                if (img != null) try { hImgClose.invokeExact(img); } catch (Throwable ignored) {}
                img = null;
            }
            if (low == null) { low = new int[LOW * LOW]; onDisk.remove(k); }   // missing or unreadable: blank, and never asked for again
            arrived.add(new Object[] { k, g, img, low, full });
        });
    }
    private static void save(Region r) throws Throwable {
        r.dirty = false;
        int[] px = (int[]) hCopyPx.invokeExact(r.img);
        int[] low = new int[LOW * LOW];
        for (int i = 0; i < low.length; i++) low[i] = px[((i / LOW) * 16 + 8) * RS + (i & (LOW - 1)) * 16 + 8];
        overviewPut(r.rx, r.rz, low);
        onDisk.add(r.key);
        java.nio.file.Path f = folder.resolve("r." + r.rx + "." + r.rz + ".png");
        io.execute(() -> {
            Object im = null;
            try {
                java.nio.file.Files.createDirectories(f.getParent());
                im = (Object) hNewImg.invokeExact(RS, RS, false);
                for (int i = 0; i < px.length; i++) hSetPx.invokeExact(im, i & (RS - 1), i >> 9, px[i]);
                java.nio.file.Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
                hWritePng.invokeExact(im, tmp);
                java.nio.file.Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (Throwable t) { ioWarn("map not saved", t); }
            finally { if (im != null) try { hImgClose.invokeExact(im); } catch (Throwable ignored) {} }
        });
    }
    /** Each scan: loaded regions arrive (two a frame at most), autosave every 10 s, the least used ones go past MAXR. */
    private static void regionsTick(long now) throws Throwable {
        for (int i = 0; i < 2; i++) {
            Object[] a = arrived.poll();
            if (a == null) break;
            long k = (Long) a[0]; boolean isFull = (Boolean) a[4]; Object img = a[2];
            (isFull ? wantFull : wantLow).remove(k);
            if ((Integer) a[1] != gen) { if (img != null) hImgClose.invokeExact(img); continue; }
            int rx = (int) (k >> 32), rz = (int) k;
            if (a[3] != null) overviewPut(rx, rz, (int[]) a[3]);
            if (isFull && !regions.containsKey(k)) {
                if (img == null) { img = (Object) hNewImg.invokeExact(RS, RS, false); hFill.invokeExact(img, 0, 0, RS, RS, 0); }
                Region r = new Region(k, rx, rz, img); r.used = now; regions.put(k, r);
            } else if (img != null) hImgClose.invokeExact(img);
        }
        if (now - savedAt > 10_000) { savedAt = now; for (Region r : regions.values()) if (r.dirty) save(r); }
        if (regions.size() > MAXR) {
            int prx = (int) Math.floor(camX) >> 9, prz = (int) Math.floor(camZ) >> 9;
            Region old = null;
            for (Region r : regions.values()) if (now - r.used > 2000 && (Math.abs(r.rx - prx) > 1 || Math.abs(r.rz - prz) > 1) && (old == null || r.used < old.used)) old = r;
            if (old != null) { if (old.dirty) save(old); fullDirty.remove(old.tex); hClose.invokeExact(old.tex); regions.remove(old.key); }
        }
    }
    // overview: one 32 x 32 tile per region, 64 x 64 regions, wrapped like the live cache
    private static Object ovImg, ovTex, ovGpu;
    private static Element ovEl;
    private static long[] ovTag;
    private static void overviewInit() throws Throwable {
        if (ovImg != null) return;
        ovImg = (Object) hNewImg.invokeExact(OV * LOW, OV * LOW, false);
        hFill.invokeExact(ovImg, 0, 0, OV * LOW, OV * LOW, 0);
        java.util.function.Supplier<String> l = () -> "Orbit map overview";
        ovTex = (Object) hNewTex.invokeExact(l, ovImg);
        ovGpu = (Object) hGpu.invokeExact(ovTex);
        ovEl = new Element((Object) hSetup.invokeExact((Object) hView.invokeExact(ovTex), (Object) hSampler.invokeExact(ovTex)), cl0);
        ovTag = new long[OV * OV];
        java.util.Arrays.fill(ovTag, EMPTY);
    }
    private static void overviewPut(int rx, int rz, int[] low) throws Throwable {
        if (ovImg == null) return;
        int x0 = (rx & (OV - 1)) * LOW, z0 = (rz & (OV - 1)) * LOW;
        for (int i = 0; i < low.length; i++) hSetPx.invokeExact(ovImg, x0 + (i & (LOW - 1)), z0 + i / LOW, low[i]);
        upload(ovTex, ovGpu, ovImg, x0, z0, LOW);
        ovTag[(rx & (OV - 1)) | (rz & (OV - 1)) << 6] = key(rx, rz);
    }

    // ------------------------------------------------------------------ structures
    // Singleplayer (the integrated server): the real structure starts near you, the same lookup /locate does, one type
    // every half second on the server thread, refreshed when you move 300 blocks. Servers: only what you can already
    // see, recognised from the surface pass (a bell, prismarine, purpur, nether bricks...) and from mobs the game
    // already shows (villagers, golems, pillagers, guardians). Nothing underground is ever looked at for this.
    static final String[] ST_NAMES = { "Village", "Pillager Outpost", "Desert Temple", "Jungle Temple", "Witch Hut", "Igloo", "Ocean Monument", "Shipwreck",
            "Ruined Portal", "Ancient City", "Trial Chambers", "Stronghold", "Woodland Mansion", "Nether Fortress", "Bastion", "End City" };
    private static final String[][] ST_IDS = { { "village_plains", "village_desert", "village_savanna", "village_snowy", "village_taiga" }, { "pillager_outpost" },
            { "desert_pyramid" }, { "jungle_pyramid" }, { "swamp_hut" }, { "igloo" }, { "monument" }, { "shipwreck", "shipwreck_beached" },
            { "ruined_portal", "ruined_portal_desert", "ruined_portal_jungle", "ruined_portal_swamp", "ruined_portal_mountain", "ruined_portal_ocean", "ruined_portal_nether" },
            { "ancient_city" }, { "trial_chambers" }, { "stronghold" }, { "mansion" }, { "fortress" }, { "bastion_remnant" }, { "end_city" } };
    private static final int[] ST_RGB = { 0xE9D3A4, 0xC9B9A3, 0xEAD9A6, 0xB9CFA0, 0xA9C2A6, 0xE4EEF4, 0x9ED8CF, 0xCDB394,
            0xC3B2DE, 0x8FB7BF, 0xE0C08E, 0xD3DCAE, 0xC8AE91, 0xD2AEA6, 0xB8B4B0, 0xDCCDEB };
    record St(int type, int x, int z) {}
    private static volatile St[] spFound = new St[16];
    private static final java.util.ArrayList<St> seenList = new java.util.ArrayList<>();
    private static final java.util.IdentityHashMap<Object, Integer> SURFACE = new java.util.IdentityHashMap<>();
    private static final int[] SURFACE_MIN = new int[16];
    private static Object E_VILLAGER, E_GOLEM, E_PILLAGER, E_GUARDIAN, E_ELDER;
    private static volatile boolean structOn = true, qBusy;
    private static volatile int qGen;
    private static Object qWorld;
    private static double qx, qz;
    private static int qIdx;
    private static long qAt, entAt;
    private static void structOff(Throwable t) { if (structOn) { structOn = false; System.out.println("[Orbit] minimap structures off: " + t); } }

    private static void structInit(ClassLoader cl) {
        try {
            Class<?> idc = c(cl, "class_2960");
            Method of = idc.getMethod("method_60655", String.class, String.class), get = c(cl, "class_2378").getMethod("method_63535", idc);
            Object blocks = c(cl, "class_7923").getField("field_41175").get(null), ents = c(cl, "class_7923").getField("field_41177").get(null);
            Object air = get.invoke(blocks, of.invoke(null, "minecraft", "air"));
            Object[][] surf = { { 0, 1, "bell" }, { 6, 8, "prismarine", "prismarine_bricks", "dark_prismarine", "sea_lantern" },
                    { 8, 2, "crying_obsidian" }, { 13, 8, "nether_bricks", "nether_brick_fence", "nether_brick_stairs", "nether_brick_slab" },
                    { 14, 8, "polished_blackstone_bricks", "cracked_polished_blackstone_bricks", "gilded_blackstone", "polished_blackstone_brick_stairs", "polished_blackstone_brick_slab" },
                    { 15, 8, "purpur_block", "purpur_pillar", "purpur_stairs", "purpur_slab", "end_stone_bricks" } };
            for (Object[] e : surf) {
                int t = (Integer) e[0];
                SURFACE_MIN[t] = (Integer) e[1];
                for (int i = 2; i < e.length; i++) { Object b = get.invoke(blocks, of.invoke(null, "minecraft", e[i])); if (b != null && b != air) SURFACE.put(b, t); }
            }
            E_VILLAGER = get.invoke(ents, of.invoke(null, "minecraft", "villager")); E_GOLEM = get.invoke(ents, of.invoke(null, "minecraft", "iron_golem"));
            E_PILLAGER = get.invoke(ents, of.invoke(null, "minecraft", "pillager")); E_GUARDIAN = get.invoke(ents, of.invoke(null, "minecraft", "guardian"));
            E_ELDER = get.invoke(ents, of.invoke(null, "minecraft", "elder_guardian"));
        } catch (Throwable t) { structOff(t); }
    }
    private static void seen(int t, int x, int z) {
        for (St s : seenList) if (s.type() == t && Math.abs(s.x() - x) < 96 && Math.abs(s.z() - z) < 96) return;
        if (seenList.size() < 256) seenList.add(new St(t, x, z));
    }
    private static final double[] ex = new double[192], ez = new double[192];
    private static final int[] et = new int[192];
    private static void structTick(Object w, long ms) throws Throwable {
        if (!structOn || !Hud.b(ID, "structures", true)) return;
        if (sp) {
            if (w != qWorld || Math.hypot(camX - qx, camZ - qz) > 300) { if (w != qWorld) spFound = new St[16]; qWorld = w; qx = camX; qz = camZ; qIdx = 0; qGen++; }
            if (!qBusy && qIdx < 16 && ms - qAt > 500) {
                Object server = (Object) hServerOf.invokeExact(Hud.client());
                if (!(server instanceof java.util.concurrent.Executor ex0)) return;
                Object key = (Object) hWorldKey.invokeExact(w);
                int type = qIdx++, g = qGen, bx = (int) Math.floor(qx), bz = (int) Math.floor(qz);
                qBusy = true; qAt = ms;
                ex0.execute(() -> {
                    try { St r = locate(server, key, type, bx, bz); if (g == qGen) { St[] a = spFound.clone(); a[type] = r; spFound = a; } }
                    catch (Throwable t) { structOff(t); }
                    finally { if (g == qGen) qBusy = false; }
                });
            }
            return;
        }
        if (ms - entAt < 500) return;   // servers: mobs the game already shows, twice a second
        entAt = ms;
        int n = 0;
        for (Object o : (Iterable<?>) (Object) hEntities.invokeExact(w)) {
            Object ty = (Object) hType.invokeExact(o);
            int k = ty == E_VILLAGER || ty == E_GOLEM ? 0 : ty == E_PILLAGER ? 1 : ty == E_GUARDIAN ? 6 : ty == E_ELDER ? 7 : -1;
            if (k < 0 || n >= et.length) continue;
            Object pp = (Object) hLerp.invokeExact(o, 1f);
            ex[n] = (double) hVx.invokeExact(pp); ez[n] = (double) hVz.invokeExact(pp); et[n++] = k;
        }
        for (int i = 0; i < n; i++) {
            if (et[i] == 7) { seen(6, (int) ex[i], (int) ez[i]); continue; }   // an elder guardian lives only in a monument
            int near = 0;
            for (int j = 0; j < n; j++) if ((et[j] == et[i] || et[i] == 6 && et[j] == 7) && Math.abs(ex[j] - ex[i]) < 48 && Math.abs(ez[j] - ez[i]) < 48) near++;
            if (et[i] == 0 && near >= 2 || et[i] == 1 && near >= 3 || et[i] == 6 && near >= 2) seen(et[i], (int) ex[i], (int) ez[i]);
        }
    }
    private static Method mGetWorld, mChunkMgrS, mGenerator, mRegs, mRegGet, mGetEntry, mListOf, mLocate, mBX, mBZ, mIdOf;
    private static Object STRUCT_KEY;
    private static java.lang.reflect.Constructor<?> bpNew;
    /** Server thread: the nearest start of one structure type within 1000 blocks, or null. */
    private static St locate(Object server, Object worldKey, int type, int bx, int bz) throws Throwable {
        if (mLocate == null) {
            ClassLoader cl = cl0;
            Class<?> rk = c(cl, "class_5321"), idc = c(cl, "class_2960");
            mGetWorld = server.getClass().getMethod("method_3847", rk);
            mChunkMgrS = c(cl, "class_3218").getMethod("method_14178");
            mGenerator = c(cl, "class_3215").getMethod("method_12129");
            mRegs = server.getClass().getMethod("method_30611");
            mRegGet = c(cl, "class_5455").getMethod("method_30530", rk);
            mGetEntry = c(cl, "class_2378").getMethod("method_10223", idc);
            mListOf = c(cl, "class_6885").getMethod("method_40242", List.class);
            mLocate = c(cl, "class_2794").getMethod("method_12103", c(cl, "class_3218"), c(cl, "class_6885"), c(cl, "class_2338"), int.class, boolean.class);
            mBX = c(cl, "class_2382").getMethod("method_10263"); mBZ = c(cl, "class_2382").getMethod("method_10260");
            mIdOf = idc.getMethod("method_60655", String.class, String.class);
            STRUCT_KEY = c(cl, "class_7924").getField("field_41246").get(null);
            bpNew = c(cl, "class_2338").getConstructor(int.class, int.class, int.class);
        }
        Object sw = mGetWorld.invoke(server, worldKey);
        if (sw == null) return null;
        Object reg = mRegGet.invoke(mRegs.invoke(server), STRUCT_KEY);
        List<Object> es = new java.util.ArrayList<>();
        for (String id : ST_IDS[type]) ((java.util.Optional<?>) mGetEntry.invoke(reg, mIdOf.invoke(null, "minecraft", id))).ifPresent(es::add);
        if (es.isEmpty()) return null;
        Object pair = mLocate.invoke(mGenerator.invoke(mChunkMgrS.invoke(sw)), sw, mListOf.invoke(null, es), bpNew.newInstance(bx, 64, bz), 63, false);
        if (pair == null) return null;
        Object b = pair.getClass().getMethod("getFirst").invoke(pair);
        int x = (Integer) mBX.invoke(b), z = (Integer) mBZ.invoke(b);
        return Math.hypot(x - bx, z - bz) > 1000 ? null : new St(type, x, z);
    }
    /** The structures to show now (render thread; rebuilt only when the data changes). */
    private static final java.util.ArrayList<St> shownSt = new java.util.ArrayList<>();
    private static Object shownFrom; private static int shownN = -1;
    private static List<St> structures() {
        if (!structOn || !Hud.b(ID, "structures", true)) return List.of();
        Object from = sp ? spFound : seenList; int n = sp ? -2 : seenList.size();
        if (from != shownFrom || n != shownN) {
            shownFrom = from; shownN = n; shownSt.clear();
            if (sp) { for (St x : spFound) if (x != null) shownSt.add(x); } else shownSt.addAll(seenList);
        }
        return shownSt;
    }
    // icons: 16 glyphs drawn from simple shapes, baked once into one 768 x 48 texture (white with a dark rim, tinted per type)
    private static Object icons;
    private static void icon(int t, float x, float y, float s) throws Throwable {
        if (icons == null) icons = Ui.image("minimap-icons", 48 * 16, 48, iconPixels());
        Ui.image(icons, x - s / 2, y - s / 2, s, s, t * 48, 0, 48, 48, 48 * 16, 48, 0xFF000000 | ST_RGB[t]);
    }
    private static float[] R(float x1, float y1, float x2, float y2) { return new float[] { 0, x1, y1, x2, y1, x2, y2, x1, y2 }; }
    private static float[] P(float... p) { float[] r = new float[p.length + 1]; System.arraycopy(p, 0, r, 1, p.length); return r; }
    private static float[] C(float x, float y, float r) { return new float[] { 2, x, y, r }; }
    private static float[] cut(float[] s) { s[0] += 1; return s; }
    private static float[][] glyph(int t) {
        return switch (t) {
            case 0 -> new float[][] { R(4, 8, 12, 14), P(2, 8, 8, 2.5f, 14, 8), cut(R(7, 10.5f, 9, 14)) };
            case 1 -> new float[][] { R(6.2f, 6, 9.8f, 14), R(5, 4, 11, 6), R(5, 2, 6.8f, 4), R(9.2f, 2, 11, 4) };
            case 2 -> new float[][] { P(1, 14, 8, 3, 15, 14), cut(R(7, 11, 9, 14)) };
            case 3 -> new float[][] { R(2, 11, 14, 14), R(4, 8, 12, 11), R(6, 5, 10, 8), cut(R(7, 12, 9, 14)) };
            case 4 -> new float[][] { P(2, 7, 8, 2, 14, 7), R(4, 7, 12, 11), R(4.5f, 11, 6, 15), R(10, 11, 11.5f, 15) };
            case 5 -> new float[][] { C(8, 13, 6), cut(R(0, 13, 16, 16)), cut(R(7, 10, 9, 13)) };
            case 6 -> new float[][] { R(3, 9, 13, 14), R(3, 5, 5, 9), R(7, 3, 9, 9), R(11, 5, 13, 9) };
            case 7 -> new float[][] { P(2, 9, 14, 9, 12, 13, 4, 13), R(7.4f, 2, 8.6f, 9), P(8.6f, 3, 13, 8, 8.6f, 8) };
            case 8 -> new float[][] { R(4, 2, 12, 14), cut(R(6, 4, 10, 12)), cut(R(10, 2, 12, 5)) };
            case 9 -> new float[][] { C(8, 7, 5.5f), R(5, 10, 11, 14), cut(C(6, 7, 1.5f)), cut(C(10, 7, 1.5f)), cut(R(7.4f, 12, 8.6f, 14)) };
            case 10 -> new float[][] { R(3, 3, 13, 13), cut(R(5, 5, 11, 11)), R(7, 5, 9, 11), R(5, 7, 11, 9) };
            case 11 -> new float[][] { C(8, 8, 6), cut(C(8, 8, 3.6f)), C(8, 8, 2) };
            case 12 -> new float[][] { R(2, 8, 14, 14), P(1, 8, 4, 4, 12, 4, 15, 8), cut(R(4, 10, 6, 12)), cut(R(10, 10, 12, 12)), cut(R(7, 11, 9, 14)) };
            case 13 -> new float[][] { R(2, 7, 14, 14), R(2, 4, 5, 7), R(6.5f, 4, 9.5f, 7), R(11, 4, 14, 7), cut(R(7, 10, 9, 14)) };
            case 14 -> new float[][] { P(3, 3, 13, 3, 13, 9, 8, 14, 3, 9), cut(R(7.2f, 5, 8.8f, 11)) };
            default -> new float[][] { R(6, 2, 10, 14), R(3, 6, 13, 8.5f), cut(R(7.2f, 10, 8.8f, 14)) };
        };
    }
    private static boolean inside(float[][] g, float x, float y) {
        boolean in = false;
        for (float[] s : g) {
            boolean hit;
            if (s[0] >= 2) hit = (x - s[1]) * (x - s[1]) + (y - s[2]) * (y - s[2]) <= s[3] * s[3];
            else {
                hit = false;
                for (int i = 1, j = s.length - 2; i < s.length; j = i, i += 2) if ((s[i + 1] > y) != (s[j + 1] > y) && x < s[i] + (y - s[i + 1]) * (s[j] - s[i]) / (s[j + 1] - s[i + 1])) hit = !hit;
            }
            if (hit) in = s[0] != 1 && s[0] != 3;
        }
        return in;
    }
    private static int[] iconPixels() {
        int N = 192, rad = 9;   // 4 x 4 samples per pixel; the rim is ~2 px
        int[] out = new int[48 * 16 * 48];
        boolean[] in = new boolean[N * N], tmp = new boolean[N * N], dil = new boolean[N * N];
        for (int t = 0; t < 16; t++) {
            float[][] g = glyph(t);
            for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) in[y * N + x] = inside(g, 1 + (x + 0.5f) / N * 14, 1 + (y + 0.5f) / N * 14);   // 1 unit of margin for the rim
            for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) { boolean v = false; for (int d = -rad; d <= rad && !v; d++) { int q = x + d; v = q >= 0 && q < N && in[y * N + q]; } tmp[y * N + x] = v; }
            for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) { boolean v = false; for (int d = -rad; d <= rad && !v; d++) { int q = y + d; v = q >= 0 && q < N && tmp[q * N + x]; } dil[y * N + x] = v; }
            for (int y = 0; y < 48; y++) for (int x = 0; x < 48; x++) {
                float fill = 0, line = 0;
                for (int sy = 0; sy < 4; sy++) for (int sx = 0; sx < 4; sx++) { int i = (y * 4 + sy) * N + x * 4 + sx; if (in[i]) fill++; else if (dil[i]) line++; }
                fill /= 16; line /= 16;
                float a = fill + line * 0.9f;
                if (a <= 0) continue;
                out[y * 48 * 16 + t * 48 + x] = (Math.min(255, Math.round(a * 255)) << 24) | mix(0x0D0F13, 0xFFFFFF, fill / a);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ the HUD minimap
    private static float uOf(double wx) { return (float) ((Math.floorMod((long) Math.floor(camX), S) + (wx - Math.floor(camX))) / S); }
    private static float vOf(double wz) { return (float) ((Math.floorMod((long) Math.floor(camZ), S) + (wz - Math.floor(camZ))) / S); }

    /** The module's box (unscaled GUI px): { width, height }. */
    static float[] box() {
        float d = size();
        return new float[] { d, d + (Hud.b(ID, "coords", true) ? 12 : 0) };
    }
    private static float size() { return Math.max(60, Math.min(240, Hud.f(ID, "px", 100))); }
    private static final String[] DIRS = { "S", "SW", "W", "NW", "N", "NE", "E", "SE" };
    private static String coordText; private static long coordKey = Long.MIN_VALUE;
    private static Object arrowTex;

    /** Draws the minimap at (0, 0) in the module's space (Hud has placed and scaled it). sc: the module's scale. */
    static void draw(Object ctx, Object player, float sc) {
        if (!ensure() || player == null || camYaw != camYaw) return;
        try {
            float D = size(), r = D / 2f, cx = r, cy = r;
            boolean round = "round".equals(Hud.s(ID, "shape", "square")), rot = Hud.b(ID, "rotate", true);
            float zoom = Hud.f(ID, "zoom", 1), op = Math.max(0.2f, Math.min(1f, Hud.f(ID, "opacity", 1f)));
            int alpha = Math.round(255 * op);
            double phi = rot ? Math.toRadians(camYaw - 180) : 0, cs = Math.cos(phi), sn = Math.sin(phi);
            // glass under the map (shows where nothing is scanned yet)
            int bg = (Math.round(0xC8 * op) << 24) | 0x0D0F13;
            Ui.rrect(0, 0, D, D, round ? r : 4, bg);
            // the map: one element
            float in = 2, mr = r - in;
            hud.begin(ctx, (alpha << 24) | 0xFFFFFF);
            if (round) {
                int N = 48;
                for (int i = 0; i < N; i += 2) {   // counter-clockwise on screen, like vanilla quads
                    vert(hud, cx, cy, 0, 0, zoom, cs, sn);
                    for (int j = 0; j < 3; j++) {
                        double t = -2 * Math.PI * (i + j) / N;
                        vert(hud, cx, cy, (float) (Math.cos(t) * mr), (float) (Math.sin(t) * mr), zoom, cs, sn);
                    }
                }
            } else {
                float h = r - in;
                vert(hud, cx, cy, -h, -h, zoom, cs, sn); vert(hud, cx, cy, -h, h, zoom, cs, sn);
                vert(hud, cx, cy, h, h, zoom, cs, sn); vert(hud, cx, cy, h, -h, zoom, cs, sn);
            }
            hud.submit(ctx);
            float edge = (round ? mr : r - in) - 3;
            // waypoints: dots in their colour, held at the edge when off the map
            if (Hud.b(ID, "waypoints", true)) for (Waypoints.MapPt p : Waypoints.mapPoints(player)) {
                float sx = (float) ((cs * (p.x() - camX) + sn * (p.z() - camZ)) * zoom), sy = (float) ((-sn * (p.x() - camX) + cs * (p.z() - camZ)) * zoom);
                boolean clamped = false;
                if (round) { float l = (float) Math.hypot(sx, sy); if (l > edge) { sx *= edge / l; sy *= edge / l; clamped = true; } }
                else if (Math.abs(sx) > edge || Math.abs(sy) > edge) { float m = edge / Math.max(Math.abs(sx), Math.abs(sy)); sx *= m; sy *= m; clamped = true; }
                float s = clamped ? 2.2f : 2.8f;
                Ui.rrect(cx + sx - s - 0.8f, cy + sy - s - 0.8f, cx + sx + s + 0.8f, cy + sy + s + 0.8f, s + 0.8f, 0xD0000000);
                Ui.rrect(cx + sx - s, cy + sy - s, cx + sx + s, cy + sy + s, s, (clamped ? 0xB0000000 : 0xFF000000) | p.rgb());
            }
            // other players the game already shows you (tracked by the client; nothing beyond that)
            if (Hud.b(ID, "players", true)) {
                Object w = (Object) hWorld.invokeExact(Hud.client());
                List<?> ps = w == null ? List.of() : (List<?>) (Object) hPlayers.invokeExact(w);
                for (Object o : ps) {
                    if (o == player || (boolean) hInvisible.invokeExact(o) || (boolean) hSpectator.invokeExact(o)) continue;
                    Object pp = (Object) hLerp.invokeExact(o, 1f);
                    double dx = (double) hVx.invokeExact(pp) - camX, dz = (double) hVz.invokeExact(pp) - camZ;
                    float sx = (float) ((cs * dx + sn * dz) * zoom), sy = (float) ((-sn * dx + cs * dz) * zoom);
                    if (round ? Math.hypot(sx, sy) > edge : Math.abs(sx) > edge || Math.abs(sy) > edge) continue;
                    Ui.rrect(cx + sx - 2.6f, cy + sy - 2.6f, cx + sx + 2.6f, cy + sy + 2.6f, 2.6f, 0xD0000000);
                    Ui.rrect(cx + sx - 1.9f, cy + sy - 1.9f, cx + sx + 1.9f, cy + sy + 1.9f, 1.9f, 0xFFE8EAED);
                }
            }
            // structures: icons where they are (not held at the edge)
            for (St st : structures()) {
                float sx = (float) ((cs * (st.x() - camX) + sn * (st.z() - camZ)) * zoom), sy = (float) ((-sn * (st.x() - camX) + cs * (st.z() - camZ)) * zoom);
                if (round ? Math.hypot(sx, sy) > edge : Math.abs(sx) > edge || Math.abs(sy) > edge) continue;
                icon(st.type(), cx + sx, cy + sy, 9);
            }
            // north, when the map turns
            if (rot) {
                float nx = (float) (cx - sn * (edge - 1)), ny = (float) (cy - cs * (edge - 1));
                Hud.text("N", Math.round(nx - Hud.tw("N") / 2f), Math.round(ny - 4), 0xE8EAED, true);
            }
            // you: an arrow in the middle (turns with you on a north-up map)
            arrow(ctx, cx, cy, 9, rot ? 0 : (float) Math.toRadians(camYaw - 180));
            if (Hud.b(ID, "coords", true) && !Hud.streamSafe()) {
                long k = ((long) Math.floor(camX) * 31 + (long) Math.floor(camY)) * 1_000_003L + (long) Math.floor(camZ) * 8 + Math.floorMod(Math.round(camYaw / 45f), 8);
                if (k != coordKey) {
                    coordKey = k;
                    coordText = (long) Math.floor(camX) + ", " + (long) Math.floor(camY) + ", " + (long) Math.floor(camZ) + "  " + DIRS[Math.floorMod(Math.round(camYaw / 45f), 8)];
                }
                Hud.text(coordText, Math.round(cx - Hud.tw(coordText) / 2f), Math.round(D + 3), 0xE8EAED, Hud.b(ID, "shadow", true));
            }
        } catch (Throwable t) { fail("hud", t); }
    }
    /** One map vertex at screen offset (ox, oy) from the centre: its texture point turns with the map. */
    private static void vert(Element el, float cx, float cy, float ox, float oy, float zoom, double cs, double sn) {
        double wx = (cs * ox - sn * oy) / zoom, wz = (sn * ox + cs * oy) / zoom;
        el.add(cx + ox, cy + oy, uOf(camX + wx), vOf(camZ + wz));
    }
    /** The player arrow (baked once, anti-aliased): s GUI px, centred on x, y, turned by rot radians. */
    private static void arrow(Object ctx, float x, float y, float s, float rot) throws Throwable {
        if (arrowTex == null) arrowTex = Ui.image("minimap-arrow", 48, 48, arrowPixels());
        Object m = (Object) hMats.invokeExact(ctx);
        Object o = (Object) hPush.invokeExact(m);
        try {
            o = (Object) hTranslate.invokeExact(m, x, y);
            if (rot != 0) o = (Object) hRotate.invokeExact(m, rot);
            Ui.image(arrowTex, -s / 2, -s / 2, s, s, 0, 0, 48, 48, 48, 48);
        } finally { o = (Object) hPop.invokeExact(m); }
    }
    private static int[] arrowPixels() {
        float[][] poly = { { 24, 4 }, { 41, 43 }, { 24, 34 }, { 7, 43 } };
        int[] px = new int[48 * 48];
        for (int y = 0; y < 48; y++) for (int x = 0; x < 48; x++) {
            float fill = 0, line = 0;
            for (int sy = 0; sy < 4; sy++) for (int sx = 0; sx < 4; sx++) {
                float X = x + (sx + 0.5f) / 4, Y = y + (sy + 0.5f) / 4, d = polyDist(poly, X, Y);
                if (d <= 0) fill++; else if (d <= 3.2f) line++;
            }
            fill /= 16; line /= 16;
            float a = fill + line * 0.85f;
            if (a <= 0) continue;
            int c = mix(0x0D0F13, 0xF4F5F7, fill / a);
            px[y * 48 + x] = (Math.min(255, Math.round(a * 255)) << 24) | c;
        }
        return px;
    }
    /** Distance to a polygon's outline, negative inside. */
    private static float polyDist(float[][] p, float x, float y) {
        float best = Float.MAX_VALUE; boolean in = false;
        for (int i = 0, j = p.length - 1; i < p.length; j = i++) {
            float ax = p[j][0], ay = p[j][1], bx = p[i][0], by = p[i][1], dx = bx - ax, dy = by - ay;
            float t = Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy)));
            best = Math.min(best, (float) Math.hypot(x - ax - t * dx, y - ay - t * dy));
            if ((ay > y) != (by > y) && x < ax + (y - ay) * dx / dy) in = !in;
        }
        return in ? -best : best;
    }

    // ------------------------------------------------------------------ the full-screen map
    private static java.lang.reflect.Constructor<?> make;
    private static Method setScreen, literal, clickX, clickY, clickBtn, keyCode;
    private static double fcx, fcz, pressX, pressY;
    private static float fk = 2, mouseX = -1, mouseY = -1;
    private static boolean pressed, moved;
    private static long openedAt;
    private static Object owner;
    private static float AX1, AY1, AX2, AY2, CH1, CH2;   // the map area, the cave view chip, GUI px

    /** The map key in game: the full map (the minimap module must be on). */
    static void openFull() {
        if (!ensure()) return;
        try {
            Object mc = Hud.client(), p = Refl.field(mc, "field_1724").get(mc);
            if (p == null) return;
            if (make == null) {
                ClassLoader cl = mc.getClass().getClassLoader();
                Class<?> text = c(cl, "class_2561"), click = c(cl, "class_11909");
                setScreen = Refl.method(mc, "method_1507", c(cl, "class_437"));
                literal = text.getMethod("method_43470", String.class);
                clickX = click.getMethod("comp_4798"); clickY = click.getMethod("comp_4799"); clickBtn = click.getMethod("method_74245");
                keyCode = c(cl, "class_11908").getMethod("comp_4795");
                make = Wardrobe.defineScreen(cl, "net/minecraft/OrbitMapScreen", "orbit/agent/Minimap");
            }
            owner = p;
            scan(p);
            fcx = camX; fcz = camZ; fk = 1; pressed = false; openedAt = System.currentTimeMillis();
            setScreen.invoke(mc, make.newInstance(literal.invoke(null, "Orbit Map")));
        } catch (Throwable t) { fail("full map", t); }
    }
    private static void close() { try { setScreen.invoke(Hud.client(), (Object) null); } catch (Throwable ignored) {} }

    public static void background(Object ctx, int mx, int my, float d) { }
    public static void render(Object ctx, int mx, int my, float delta) {
        if (off) { close(); return; }
        try {
            Ui.frame(ctx);
            HudEditor.hideHud(true);
            Ui.coveredAt = System.currentTimeMillis();
            mouseX = mx; mouseY = my;
            scan(owner);
            int W = Hud.width(), H = Hud.height();
            float open = Modules.ease((System.currentTimeMillis() - openedAt) / 180f);
            Hud.fillOn(ctx, 0, 0, W, H, Math.round(0x9C * open) << 24 | 0x050608);
            float X1 = 14, Y1 = 14, X2 = W - 14, Y2 = H - 14;
            float prev = Ui.alpha; Ui.alpha = open;
            try {
                Ui.rrect(X1, Y1 + 2, X2, Y2 + 2, 11, 0x30000000);
                Ui.rrect(X1, Y1, X2, Y2, 10, 0xF215171B);
                Ui.rrect(X1 + 10, Y1, X2 - 10, Y1 + 0.5f, 0, 0x26FFFFFF);
                Ui.text("Map", X1 + 12, Y1 + 9, 0xFFFFFFFF, 0.85f);
                String mode = Hud.s(ID, "cave", "auto"), chip = "Cave view: " + (mode.equals("on") ? "On" : mode.equals("off") ? "Off" : "Auto") + (cave ? "  ·  caves" : "  ·  surface");
                float cw = Ui.width(chip, 0.56f) + 12;
                CH1 = X1 + 12 + Ui.width("Map  ", 0.85f); CH2 = CH1 + cw;
                boolean ho = mx >= CH1 && mx < CH2 && my >= Y1 + 7 && my < Y1 + 20;
                Ui.rrect(CH1, Y1 + 7, CH2, Y1 + 20, 6.5f, ho ? 0x24FFFFFF : 0x12FFFFFF);
                Ui.text(chip, CH1 + 6, Y1 + 10.6f, 0xD9FFFFFF, 0.56f);
                String me = (long) Math.floor(camX) + ", " + (long) Math.floor(camY) + ", " + (long) Math.floor(camZ) + "  " + DIRS[Math.floorMod(Math.round(camYaw / 45f), 8)];
                Ui.text(me, X2 - 12 - Ui.width(me, 0.62f), Y1 + 10.2f, 0xB3FFFFFF, 0.62f);
                AX1 = X1 + 8; AY1 = Y1 + 26; AX2 = X2 - 8; AY2 = Y2 - 20;
                Ui.rrect(AX1, AY1, AX2, AY2, 6, 0xFF0B0C0F);
                if (!cave) explored(ctx, open);
                else {   // cave view: the live slice around you (never saved)
                int pcx = (int) Math.floor(camX) >> 4, pcz = (int) Math.floor(camZ) >> 4;
                double wx1 = Math.max(fcx + (AX1 - (AX1 + AX2) / 2) / fk, (pcx - R) * 16.0), wx2 = Math.min(fcx + (AX2 - (AX1 + AX2) / 2) / fk, (pcx + R + 1) * 16.0);
                double wz1 = Math.max(fcz + (AY1 - (AY1 + AY2) / 2) / fk, (pcz - R) * 16.0), wz2 = Math.min(fcz + (AY2 - (AY1 + AY2) / 2) / fk, (pcz + R + 1) * 16.0);
                if (wx2 > wx1 && wz2 > wz1) {
                    float sx1 = sx(wx1), sx2 = sx(wx2), sy1 = sy(wz1), sy2 = sy(wz2);
                    full.begin(ctx, (Math.round(255 * open) << 24) | 0xFFFFFF);
                    full.add(sx1, sy1, uOf(wx1), vOf(wz1)); full.add(sx1, sy2, uOf(wx1), vOf(wz2));
                    full.add(sx2, sy2, uOf(wx2), vOf(wz2)); full.add(sx2, sy1, uOf(wx2), vOf(wz1));
                    full.submit(ctx);
                }
                }
                // structures with names
                for (St st : structures()) {
                    float x = sx(st.x()), y = sy(st.z());
                    if (x < AX1 + 6 || x > AX2 - 6 || y < AY1 + 6 || y > AY2 - 6) continue;
                    icon(st.type(), x, y, 12);
                    if (fk >= 0.3f) { String nm = ST_NAMES[st.type()]; float tw = Ui.width(nm, 0.5f); Ui.text(nm, x - tw / 2, y + 7.5f, 0xD9FFFFFF, 0.5f); }
                }
                // waypoints with names
                for (Waypoints.MapPt p : Waypoints.mapPoints(owner)) {
                    float x = sx(p.x()), y = sy(p.z());
                    if (x < AX1 + 3 || x > AX2 - 3 || y < AY1 + 3 || y > AY2 - 3) continue;
                    Ui.rrect(x - 3.6f, y - 3.6f, x + 3.6f, y + 3.6f, 3.6f, 0xD0000000);
                    Ui.rrect(x - 2.8f, y - 2.8f, x + 2.8f, y + 2.8f, 2.8f, 0xFF000000 | p.rgb());
                    float tw = Ui.width(p.name(), 0.55f);
                    Ui.rrect(x - tw / 2 - 3, y + 5, x + tw / 2 + 3, y + 13, 4, 0xB0000000);
                    Ui.text(p.name(), x - tw / 2, y + 6.4f, 0xFFFFFFFF, 0.55f);
                }
                if (Hud.b(ID, "players", true)) {
                    Object w = (Object) hWorld.invokeExact(Hud.client());
                    List<?> ps = w == null ? List.of() : (List<?>) (Object) hPlayers.invokeExact(w);
                    for (Object o : ps) {
                        if (o == owner || (boolean) hInvisible.invokeExact(o) || (boolean) hSpectator.invokeExact(o)) continue;
                        Object pp = (Object) hLerp.invokeExact(o, 1f);
                        float x = sx((double) hVx.invokeExact(pp)), y = sy((double) hVz.invokeExact(pp));
                        if (x < AX1 + 3 || x > AX2 - 3 || y < AY1 + 3 || y > AY2 - 3) continue;
                        Ui.rrect(x - 2.8f, y - 2.8f, x + 2.8f, y + 2.8f, 2.8f, 0xD0000000);
                        Ui.rrect(x - 2f, y - 2f, x + 2f, y + 2f, 2f, 0xFFE8EAED);
                    }
                }
                float px = sx(camX), py = sy(camZ);
                if (px > AX1 && px < AX2 && py > AY1 && py < AY2) arrow(ctx, px, py, 11, (float) Math.toRadians(camYaw - 180));
                // footer: hints, and the block under the cursor
                String hint = "Drag to move  ·  Scroll to zoom  ·  Click to add a waypoint  ·  Space centres  ·  Esc closes";
                Ui.text(Modules.fit(hint, AX2 - AX1 - 90, 0.56f), AX1 + 2, Y2 - 13, 0x66FFFFFF, 0.56f);
                if (mx >= AX1 && mx < AX2 && my >= AY1 && my < AY2) {
                    String at = (long) Math.floor(wx(mx)) + ", " + (long) Math.floor(wz(my));
                    Ui.text(at, AX2 - 2 - Ui.width(at, 0.62f), Y2 - 13.5f, 0xE6FFFFFF, 0.62f);
                }
            } finally { Ui.alpha = prev; }
        } catch (Throwable t) { fail("full map", t); close(); }
    }
    /** Surface view: saved regions up close (one quad each), the overview when zoomed far out (one quad). */
    private static void explored(Object ctx, float open) throws Throwable {
        if (folder == null) return;
        double vx1 = wx(AX1), vx2 = wx(AX2), vz1 = wz(AY1), vz2 = wz(AY2);
        int rx1 = (int) Math.floor(vx1 / RS), rx2 = (int) Math.floor(vx2 / RS), rz1 = (int) Math.floor(vz1 / RS), rz2 = (int) Math.floor(vz2 / RS);
        int tint = (Math.round(255 * open) << 24) | 0xFFFFFF, prx = (int) Math.floor(camX) >> 9, prz = (int) Math.floor(camZ) >> 9;
        if (fk >= 0.35f && (rx2 - rx1 + 1) * (rz2 - rz1 + 1) <= MAXR - 9) {
            for (int rz = rz1; rz <= rz2; rz++) for (int rx = rx1; rx <= rx2; rx++) {
                long k = key(rx, rz);
                Region r = region(rx, rz, onDisk.contains(k) || Math.abs(rx - prx) <= 1 && Math.abs(rz - prz) <= 1);
                if (r == null) continue;
                double x1 = Math.max(vx1, rx * (double) RS), x2 = Math.min(vx2, (rx + 1) * (double) RS), z1 = Math.max(vz1, rz * (double) RS), z2 = Math.min(vz2, (rz + 1) * (double) RS);
                float u1 = (float) ((x1 - rx * (double) RS) / RS), u2 = (float) ((x2 - rx * (double) RS) / RS), v1 = (float) ((z1 - rz * (double) RS) / RS), v2 = (float) ((z2 - rz * (double) RS) / RS);
                r.el.begin(ctx, tint);
                r.el.add(sx(x1), sy(z1), u1, v1); r.el.add(sx(x1), sy(z2), u1, v2); r.el.add(sx(x2), sy(z2), u2, v2); r.el.add(sx(x2), sy(z1), u2, v1);
                r.el.submit(ctx);
            }
            return;
        }
        overviewInit();
        int ops = 0, crx = (int) Math.floor(fcx / RS), crz = (int) Math.floor(fcz / RS);
        outer:   // only the 64 x 64 window the quad below shows: regions 64 apart share a tile
        for (int rz = Math.max(rz1, crz - 31); rz <= Math.min(rz2, crz + 32); rz++) for (int rx = Math.max(rx1, crx - 31); rx <= Math.min(rx2, crx + 32); rx++) {
            long k = key(rx, rz);
            int slot = (rx & (OV - 1)) | (rz & (OV - 1)) << 6;
            if (ovTag[slot] == k) continue;
            Region r = regions.get(k);
            if (r != null) {   // explored this session: its tile from memory
                int[] low = new int[LOW * LOW];
                for (int i = 0; i < low.length; i++) low[i] = (int) hGetPx.invokeExact(r.img, (i & (LOW - 1)) * 16 + 8, (i / LOW) * 16 + 8);
                overviewPut(rx, rz, low);
            } else if (onDisk.contains(k)) { if (wantLow.add(k)) load(rx, rz, false); continue; }
            else if (!listed) continue;
            else {   // never explored: an empty tile
                int x0 = (rx & (OV - 1)) * LOW, z0 = (rz & (OV - 1)) * LOW;
                hFill.invokeExact(ovImg, x0, z0, LOW, LOW, 0);
                upload(ovTex, ovGpu, ovImg, x0, z0, LOW);
                ovTag[slot] = k;
            }
            if (++ops >= 12) break outer;
        }
        // one quad over the 64 x 64 region window around the view centre (16 blocks per texel)
        double x1 = Math.max(vx1, (crx - 31) * (double) RS), x2 = Math.min(vx2, (crx + 33) * (double) RS), z1 = Math.max(vz1, (crz - 31) * (double) RS), z2 = Math.min(vz2, (crz + 33) * (double) RS);
        if (x2 <= x1 || z2 <= z1) return;
        double ox = Math.floor(x1 / 16), oz = Math.floor(z1 / 16), T = OV * LOW;
        float u1 = (float) ((Math.floorMod((long) ox, OV * LOW) + (x1 / 16 - ox)) / T), u2 = (float) ((Math.floorMod((long) ox, OV * LOW) + (x2 / 16 - ox)) / T);
        float v1 = (float) ((Math.floorMod((long) oz, OV * LOW) + (z1 / 16 - oz)) / T), v2 = (float) ((Math.floorMod((long) oz, OV * LOW) + (z2 / 16 - oz)) / T);
        ovEl.begin(ctx, tint);
        ovEl.add(sx(x1), sy(z1), u1, v1); ovEl.add(sx(x1), sy(z2), u1, v2); ovEl.add(sx(x2), sy(z2), u2, v2); ovEl.add(sx(x2), sy(z1), u2, v1);
        ovEl.submit(ctx);
    }
    private static float sx(double wx) { return (float) ((AX1 + AX2) / 2 + (wx - fcx) * fk); }
    private static float sy(double wz) { return (float) ((AY1 + AY2) / 2 + (wz - fcz) * fk); }
    private static double wx(double x) { return fcx + (x - (AX1 + AX2) / 2) / fk; }
    private static double wz(double y) { return fcz + (y - (AY1 + AY2) / 2) / fk; }

    public static boolean mouseClicked(Object click, boolean doubled) {
        try {
            double x = (Double) clickX.invoke(click), y = (Double) clickY.invoke(click);
            if ((Integer) clickBtn.invoke(click) != 0) { pressed = false; return true; }
            if (x >= CH1 && x < CH2 && y < AY1 && y > AY1 - 26) {   // the cave view chip: Auto -> On -> Off
                String m = Hud.s(ID, "cave", "auto");
                Hud.put(ID, "cave", m.equals("auto") ? "on" : m.equals("on") ? "off" : "auto"); Hud.save();
                pressed = false; return true;
            }
            pressed = x >= AX1 && x < AX2 && y >= AY1 && y < AY2; moved = false; pressX = x; pressY = y;
        } catch (Throwable ignored) {}
        return true;
    }
    public static boolean mouseDragged(Object click, double dx, double dy) {
        if (!pressed) return true;
        fcx -= dx / fk; fcz -= dy / fk;
        try { if (Math.hypot((Double) clickX.invoke(click) - pressX, (Double) clickY.invoke(click) - pressY) > 3) moved = true; } catch (Throwable ignored) { moved = true; }
        return true;
    }
    public static boolean mouseReleased(Object click) {
        if (pressed && !moved) {
            pressed = false;
            int x = (int) Math.floor(wx(pressX)), z = (int) Math.floor(wz(pressY));
            Object p = owner;
            Waypoints.createAt(p, x, surfaceY(x, z), z);   // the Waypoints editor, filled in: name it, pick a colour, save
            return true;
        }
        pressed = false;
        return true;
    }
    /** The ground's y at a block (loaded chunks; else your own y). */
    private static int surfaceY(int x, int z) {
        try {
            Object w = (Object) hWorld.invokeExact(Hud.client());
            Object ch = (Object) hGetChunk.invokeExact((Object) hChunkMgr.invokeExact(w), x >> 4, z >> 4, FULL, false);
            if (ch != null) {
                secs = (Object[]) (Object) hSections.invokeExact(ch);
                column(x & 15, z & 15, (int) Math.floor(camY + 0.2));
                if (colRgb != 0) return colWall ? (int) Math.floor(camY + 0.2) : colY + 1;
            }
        } catch (Throwable ignored) {}
        return (int) Math.floor(camY);
    }
    public static boolean mouseScrolled(double mx, double my, double h, double v) {
        if (v == 0) return true;
        double wx = wx(mx), wz = wz(my);
        fk = (float) Math.max(0.04, Math.min(8, fk * Math.pow(1.25, v)));
        fcx = wx - (mx - (AX1 + AX2) / 2) / fk; fcz = wz - (my - (AY1 + AY2) / 2) / fk;   // zoom about the cursor
        return true;
    }
    public static boolean keyPressed(Object keyInput) {
        try {
            int k = (Integer) keyCode.invoke(keyInput);
            if (k == 256 || k == key() && System.currentTimeMillis() - openedAt > 300) { close(); return true; }   // the opening press reaches us too
            if (k == 32) { fcx = camX; fcz = camZ; return true; }
        } catch (Throwable ignored) {}
        return false;
    }
    public static boolean charTyped(Object ch) { return false; }
    public static void removed() { HudEditor.hideHud(false); pressed = false; owner = null; }
}
