package orbit.agent;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Live capes: every cape is drawn as cloth (16 strips that ripple in the wind and swing harder as you move)
 * instead of Minecraft's stiff box, and Orbit capes get a glow pass (their "_glow" texture drawn in the
 * full-bright additive eyes layer) so bright parts shine in the dark. Replaces CapeFeatureRenderer.render for
 * the frame it draws; on any error it hands the cape back to Minecraft for good.
 */
public final class Cloth {
    private static final boolean CLOTH_OFF = "off".equals(System.getProperty("orbit.cloth"));
    private static java.lang.invoke.MethodHandle hVertex, hColor, hTexture, hOverlay, hLight, hNormal;
    private static int overlayInt;
    private Cloth() {}

    static final int ROWS = 16;
    private static volatile boolean ready, failed;
    private static ClassLoader cl;
    private static Field fId, fInvisible, fCapeVisible, fSkin, fChest, fSneak, fAge, fPitchV, fFlap, fRoll, fOutline;
    private static Method capeOf, texturePath, solid, eyes, submitCustom, vertex, color, texture, overlay, light, normal, getNs, getPath, identifier, read, register, textureManager, isEmpty;
    private static Class<?> customIface;
    private static Object overlayUv, client;
    private static java.lang.reflect.Constructor<?> backedTexture;
    private static final Map<Object, Object> glows = new ConcurrentHashMap<>();   // cape texture id -> glow layer (or NONE)
    private static final Object NONE = new Object();

    /** CapeFeatureRenderer.render(matrices, queue, light, state, ...): true = drawn here, skip Minecraft's cape. */
    public static boolean render(Object matrices, Object queue, int lightUv, Object state) {
        if (failed || state == null || CLOTH_OFF || Hud.lite()) return false;   // Lite: Minecraft's own cape
        try {
            if (!ready) init(state.getClass().getClassLoader());
            if (fInvisible.getBoolean(state) || !fCapeVisible.getBoolean(state)) return false;
            if (Director.trimOthers() && !Director.isSelf(fId.getInt(state))) return false;   // combat/lobby: Minecraft's own cape for others
            Object chest = fChest.get(state);
            // chestplates: leave to Minecraft. An elytra that Orbit wings replace: keep the cape (Minecraft would hide it)
            if (chest != null && !(Boolean) isEmpty.invoke(chest) && !Pets.hideElytra(state)) return false;
            Object asset = capeOf.invoke(fSkin.get(state));
            if (asset == null) return false;
            Object id = texturePath.invoke(asset);
            float pitch = (6 + fFlap.getFloat(state) / 2 + fPitchV.getFloat(state)) * 0.0174533f;
            float roll = fRoll.getFloat(state) / 2 * 0.0174533f;
            float age = fAge.getFloat(state), move = Math.min(1, fFlap.getFloat(state) / 50f);
            boolean sneak = fSneak.getBoolean(state);
            final float[] sim = step(fId.getInt(state), pitch + (sneak ? 0.45f : 0), roll, move, age);
            Object cloth = Proxy.newProxyInstance(cl, new Class<?>[] { customIface }, handler((entry, vc) -> draw(entry, vc, lightUv, sim, roll, age, move, sneak, false)));
            submitCustom.invoke(queue, matrices, solid.invoke(null, id), cloth);
            Object glow = glow(id);
            if (glow != NONE) {
                Object shine = Proxy.newProxyInstance(cl, new Class<?>[] { customIface }, handler((entry, vc) -> draw(entry, vc, 0xF000F0, sim, roll, age, move, sneak, true)));
                submitCustom.invoke(queue, matrices, glow, shine);
            }
            return true;
        } catch (Throwable t) {
            off(t);
            return false;
        }
    }

    // The cape in model space (y down, +z = behind the player), hanging from the top of the back.
    // ------------------------------------------------------------------ physics
    // Each player's cape is a chain of 16 hinged strips. Every strip is a damped spring pulled toward the strip
    // above it and toward where Minecraft says the cape should hang (that target already swings up as you run,
    // jump or fall). The lag down the chain gives the ripple; wind adds a little life when you stand still.
    private record Sim(float[] a, float[] v, long[] last) {}
    private static final Map<Integer, Sim> sims = new ConcurrentHashMap<>();
    private static float[] step(int id, float target, float roll, float move, float age) {
        Sim s = sims.computeIfAbsent(id, k -> { float[] a = new float[ROWS + 1]; java.util.Arrays.fill(a, target); return new Sim(a, new float[ROWS + 1], new long[] { System.nanoTime() }); });
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - s.last[0]) / 1e9f);
        if (dt < 0.002f) return s.a.clone();   // drawn twice this frame (shadow, inventory): same pose
        s.last[0] = now;
        if (sims.size() > 256) sims.clear();
        int sub = 3;
        float h = dt / sub, t = age * 0.05f;
        for (int n = 0; n < sub; n++) {
            for (int i = 0; i <= ROWS; i++) {
                float k = i / (float) ROWS;
                float above = i == 0 ? target : s.a[i - 1];
                float wind = (float) (Math.sin(t * 2.1 + i * 0.5) * 0.5 + Math.sin(t * 3.7 - i * 0.9) * 0.3) * (0.05f + 0.1f * move) * k;
                float goal = target * (1 - 0.65f * k) + above * 0.65f * k + k * 0.12f * move + wind;
                float stiff = i == 0 ? 160 : 90 - 40 * k, damp = 9;
                s.v[i] += ((goal - s.a[i]) * stiff - s.v[i] * damp) * h;
                s.a[i] += s.v[i] * h;
                s.a[i] = Math.max(-0.2f, Math.min(1.9f, s.a[i]));   // never through the body, never above the head
            }
        }
        return s.a.clone();
    }

    private static void draw(Object e, Object vc, int lightUv, float[] sim, float roll, float age, float move, boolean sneak, boolean glowPass) throws Exception {
        float[] y = new float[ROWS + 1], z = new float[ROWS + 1], ang = new float[ROWS + 1];
        float px = 1 / 16f, t = age * 0.09f;
        y[0] = sneak ? 0.16f : 0f;
        z[0] = sneak ? 0.2f + 2 * px : 2 * px;
        for (int i = 0; i <= ROWS; i++) {
            ang[i] = sim[i];
            if (i > 0) {
                y[i] = y[i - 1] + (float) Math.cos(ang[i - 1]) * px;
                z[i] = z[i - 1] + (float) Math.sin(ang[i - 1]) * px;
            }
        }
        float half = 5 * px, thick = glowPass ? 0.56f * px : 0.5f * px;   // the glow floats a hair above the face (same depth flickered)
        float ripple = 0.35f * px * (0.3f + move);
        for (int i = 0; i < ROWS; i++) {
            float a0 = ang[i], a1 = ang[Math.min(ROWS, i + 1)];
            // Outer face normal points back (+z) when the cape hangs straight.
            float n0y = (float) -Math.sin(a0), n0z = (float) Math.cos(a0), n1y = (float) -Math.sin(a1), n1z = (float) Math.cos(a1);
            float v0 = (1 + i) / 32f, v1 = (2 + i) / 32f;
            // A sideways ripple: the left and right edges lag a little behind the middle.
            float r0 = (float) Math.sin(t * 3 - i * 0.6f) * ripple * i / ROWS, r1 = (float) Math.sin(t * 3 - (i + 1) * 0.6f) * ripple * (i + 1) / ROWS;
            float sx0 = (float) Math.sin(roll) * y[i], sx1 = (float) Math.sin(roll) * y[i + 1];
            // outer face (texture 1..11, 1..17), seen from behind: player's left on the viewer's left
            quad(vc, e, lightUv,
                    sx0 - half, y[i] + n0y * thick, z[i] + n0z * thick + r0, 11 / 64f, v0,
                    sx0 + half, y[i] + n0y * thick, z[i] + n0z * thick + r0, 1 / 64f, v0,
                    sx1 + half, y[i + 1] + n1y * thick, z[i + 1] + n1z * thick + r1, 1 / 64f, v1,
                    sx1 - half, y[i + 1] + n1y * thick, z[i + 1] + n1z * thick + r1, 11 / 64f, v1, 0, n0y, n0z);
            if (glowPass) continue;   // the glow is on the outer face only
            // inner face (12..22, 1..17)
            quad(vc, e, lightUv,
                    sx1 - half, y[i + 1] - n1y * thick, z[i + 1] - n1z * thick + r1, 12 / 64f, v1,
                    sx1 + half, y[i + 1] - n1y * thick, z[i + 1] - n1z * thick + r1, 22 / 64f, v1,
                    sx0 + half, y[i] - n0y * thick, z[i] - n0z * thick + r0, 22 / 64f, v0,
                    sx0 - half, y[i] - n0y * thick, z[i] - n0z * thick + r0, 12 / 64f, v0, 0, -n0y, -n0z);
            // edges (0..1 and 11..12)
            for (int side = -1; side <= 1; side += 2) {
                float x0 = sx0 + side * half, x1 = sx1 + side * half, u = side < 0 ? 11 / 64f : 0, u2 = side < 0 ? 12 / 64f : 1 / 64f;
                quad(vc, e, lightUv,
                        x0, y[i] + n0y * thick, z[i] + n0z * thick + r0, u, v0,
                        x0, y[i] - n0y * thick, z[i] - n0z * thick + r0, u2, v0,
                        x1, y[i + 1] - n1y * thick, z[i + 1] - n1z * thick + r1, u2, v1,
                        x1, y[i + 1] + n1y * thick, z[i + 1] + n1z * thick + r1, u, v1, side, 0, 0);
            }
        }
        // bottom edge (11..21, 0..1)
        int b = ROWS;
        float ny = (float) -Math.sin(ang[b]), nz = (float) Math.cos(ang[b]), sxb = (float) Math.sin(roll) * y[b];
        if (!glowPass) quad(vc, e, lightUv,
                sxb - half, y[b] + ny * thick, z[b] + nz * thick, 21 / 64f, 0,
                sxb + half, y[b] + ny * thick, z[b] + nz * thick, 11 / 64f, 0,
                sxb + half, y[b] - ny * thick, z[b] - nz * thick, 11 / 64f, 1 / 32f,
                sxb - half, y[b] - ny * thick, z[b] - nz * thick, 21 / 64f, 1 / 32f, 0, 1, 0);
    }

    private static void quad(Object vc, Object e, int lightUv, float x0, float y0, float z0, float u0, float v0, float x1, float y1, float z1, float u1, float v1,
                             float x2, float y2, float z2, float u2, float v2, float x3, float y3, float z3, float u3, float v3, float nx, float ny, float nz) throws Exception {
        vtx(vc, e, x0, y0, z0, u0, v0, lightUv, nx, ny, nz);
        vtx(vc, e, x1, y1, z1, u1, v1, lightUv, nx, ny, nz);
        vtx(vc, e, x2, y2, z2, u2, v2, lightUv, nx, ny, nz);
        vtx(vc, e, x3, y3, z3, u3, v3, lightUv, nx, ny, nz);
    }
    private static void vtx(Object vc, Object e, float x, float y, float z, float u, float v, int lightUv, float nx, float ny, float nz) throws Exception {
        // MethodHandles with exact types: no boxing or argument arrays (this runs ~260 times per cape per frame)
        try {
            Object c = (Object) hVertex.invokeExact(vc, e, x, y, z);
            c = (Object) hColor.invokeExact(c, -1);
            c = (Object) hTexture.invokeExact(c, u, v);
            c = (Object) hOverlay.invokeExact(c, overlayInt);
            c = (Object) hLight.invokeExact(c, lightUv);
            Object ignored = (Object) hNormal.invokeExact(c, e, nx, ny, nz);
        } catch (Exception | Error x2) { throw x2; } catch (Throwable x2) { throw new RuntimeException(x2); }
    }

    // orbit:capes/<name> -> orbit:capes/<name>_glow, drawn full-bright and additive. Only Orbit capes have one.
    private static Object glow(Object id) throws Exception {
        Object g = glows.get(id);
        if (g != null) return g;
        g = NONE;
        if ("orbit".equals(getNs.invoke(id))) {
            String path = (String) getPath.invoke(id);   // capes/<name>
            try (InputStream in = Cloth.class.getResourceAsStream("/orbit/" + path + "_glow.png")) {
                if (in != null) {
                    Object gid = identifier.invoke(null, "orbit", path + "_glow");
                    Supplier<String> label = () -> "Orbit cape glow " + path;
                    register.invoke(textureManager.invoke(client), gid, backedTexture.newInstance(label, read.invoke(null, in)));
                    g = eyes.invoke(null, gid);
                }
            }
        }
        glows.put(id, g);
        return g;
    }

    private interface Draw { void run(Object entry, Object vc) throws Exception; }
    private static InvocationHandler handler(Draw d) {
        return (proxy, m, args) -> {
            switch (m.getName()) {
                case "render" -> { try { d.run(args[0], args[1]); } catch (Throwable t) { off(t); } return null; }
                case "hashCode" -> { return System.identityHashCode(proxy); }
                case "equals" -> { return proxy == args[0]; }
                default -> { return "OrbitCloth"; }
            }
        };
    }

    private static Class<?> c(String n) throws ClassNotFoundException { return Class.forName("net.minecraft." + n, false, cl); }

    private static synchronized void init(ClassLoader loader) throws Exception {
        if (ready) return;
        cl = loader;
        Class<?> st = c("class_10055"), entry = c("class_4587$class_4665"), vcc = c("class_4588"), layers = c("class_12249"), ident = c("class_2960");
        Class<?> image = c("class_1011"), mc = c("class_310");
        customIface = c("class_11659$class_11660");
        fInvisible = st.getField("field_53333"); fCapeVisible = st.getField("field_53532"); fSkin = st.getField("field_53520");
        fChest = st.getField("field_53418"); fSneak = st.getField("field_53410"); fAge = st.getField("field_53328");
        fId = st.getField("field_53528");
        fPitchV = st.getField("field_53536"); fFlap = st.getField("field_53537"); fRoll = st.getField("field_53538"); fOutline = st.getField("field_61821");
        isEmpty = c("class_1799").getMethod("method_7960");
        capeOf = c("class_8685").getMethod("comp_1627");
        texturePath = c("class_12079$class_12081").getMethod("comp_3627");
        solid = layers.getMethod("method_75982", ident);
        eyes = layers.getMethod("method_76014", ident);
        submitCustom = c("class_11785").getMethod("method_73483", c("class_4587"), c("class_1921"), customIface);
        vertex = vcc.getMethod("method_56824", entry, float.class, float.class, float.class);
        color = vcc.getMethod("method_39415", int.class);
        texture = vcc.getMethod("method_22913", float.class, float.class);
        overlay = vcc.getMethod("method_22922", int.class);
        light = vcc.getMethod("method_60803", int.class);
        normal = vcc.getMethod("method_60831", entry, float.class, float.class, float.class);
        overlayUv = c("class_4608").getField("field_21444").get(null);
        overlayInt = ((Number) overlayUv).intValue();
        java.lang.invoke.MethodHandles.Lookup lk = java.lang.invoke.MethodHandles.lookup();
        java.lang.invoke.MethodType O = java.lang.invoke.MethodType.methodType(Object.class, Object.class);
        hVertex = lk.unreflect(vertex).asType(O.appendParameterTypes(Object.class, float.class, float.class, float.class));
        hColor = lk.unreflect(color).asType(O.appendParameterTypes(int.class));
        hTexture = lk.unreflect(texture).asType(O.appendParameterTypes(float.class, float.class));
        hOverlay = lk.unreflect(overlay).asType(O.appendParameterTypes(int.class));
        hLight = lk.unreflect(light).asType(O.appendParameterTypes(int.class));
        hNormal = lk.unreflect(normal).asType(O.appendParameterTypes(Object.class, float.class, float.class, float.class));
        getNs = ident.getMethod("method_12836"); getPath = ident.getMethod("method_12832");
        identifier = ident.getMethod("method_60655", String.class, String.class);
        read = image.getMethod("method_4309", InputStream.class);
        backedTexture = c("class_1043").getConstructor(Supplier.class, image);
        client = mc.getMethod("method_1551").invoke(null);
        textureManager = mc.getMethod("method_1531");
        register = c("class_1060").getMethod("method_4616", ident, c("class_1044"));
        ready = true;
        System.out.println("[Orbit] live capes ready");
    }

    private static void off(Throwable t) {
        if (failed) return;
        failed = true;
        System.out.println("[Orbit] live capes off (Minecraft draws capes again): " + t);
        t.printStackTrace(System.out);
    }
}
