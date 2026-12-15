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
            boolean armored = chest != null && !(Boolean) isEmpty.invoke(chest);
            // an elytra Orbit's wings don't replace: Minecraft hides the cape for it, so leave it to Minecraft
            if (armored && Pets.wearsElytra(state) && !Pets.hideElytra(state)) return false;
            Object asset = capeOf.invoke(fSkin.get(state));
            if (asset == null) return false;
            Object id = texturePath.invoke(asset);
            float pitch = (6 + fFlap.getFloat(state) / 2 + fPitchV.getFloat(state)) * 0.0174533f;
            float roll = fRoll.getFloat(state) / 2 * 0.0174533f;
            float age = fAge.getFloat(state), move = Math.min(1, fFlap.getFloat(state) / 50f);
            boolean sneak = fSneak.getBoolean(state);
            // pinned at the top of the back; a chestplate (armor = 1 px out) pushes the cape and the body wall out with it
            float out = armored ? PX : 0, y0 = sneak ? 0.16f : 0f, z0 = (sneak ? 0.2f : 0f) + 2 * PX + out;
            final float[] sim = step(fId.getInt(state), pitch + (sneak ? 0.45f : 0), roll, move, age, y0, z0, z0 - 0.25f * PX);
            final float[] nrm = normalsOf(fId.getInt(state));
            Object cloth = Proxy.newProxyInstance(cl, new Class<?>[] { customIface }, handler((entry, vc) -> draw(entry, vc, lightUv, sim, nrm, false)));
            submitCustom.invoke(queue, matrices, solid.invoke(null, id), cloth);
            Object glow = glow(id);
            if (glow != NONE) {
                Object shine = Proxy.newProxyInstance(cl, new Class<?>[] { customIface }, handler((entry, vc) -> draw(entry, vc, 0xF000F0, sim, nrm, true)));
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
    // Each player's cape is a small cloth: a grid of particles (5 across, 13 down) moved by Verlet integration and held
    // together by distance links (along, across, diagonal for shear, and every-other for bend), the top row pinned to the
    // back. Gravity pulls it along the angle Minecraft says the cape should hang at (that angle already swings up as you
    // run, jump or fall) and sideways with strafing, so it keeps vanilla's feel while folding, lagging and rippling like
    // cloth. It can't pass into the body (or the chestplate). Steps run at a fixed 240 Hz and the pose is interpolated.
    static final int GW = 3, GH = 9, NX = GW + 1, NY = GH + 1, N = NX * NY;
    private static final float PX = 1 / 16f, HALF = 5 * PX, SX = 2 * HALF / GW, SY = 16 * PX / GH, STEP = 1 / 240f;
    private static final int[] LINKS;   // pairs of particle indices
    private static final float[] REST;
    static {
        java.util.List<int[]> l = new java.util.ArrayList<>();
        for (int i = 0; i < NY; i++) for (int j = 0; j < NX; j++) {
            int p = i * NX + j;
            if (j + 1 < NX) l.add(new int[] { p, p + 1 });
            if (i + 1 < NY) l.add(new int[] { p, p + NX });
            if (i + 1 < NY && j + 1 < NX) { l.add(new int[] { p, p + NX + 1 }); l.add(new int[] { p + 1, p + NX }); }
            if (j + 2 < NX) l.add(new int[] { p, p + 2 });
            if (i + 2 < NY) l.add(new int[] { p, p + 2 * NX });
        }
        LINKS = new int[l.size() * 2]; REST = new float[l.size()];
        for (int k = 0; k < l.size(); k++) {
            int a = l.get(k)[0], b = l.get(k)[1];
            LINKS[2 * k] = a; LINKS[2 * k + 1] = b;
            float dx = (b % NX - a % NX) * SX, dy = (b / NX - a / NX) * SY;
            REST[k] = (float) Math.sqrt(dx * dx + dy * dy);
        }
    }
    /** x/y/z = now, px/py/pz = one step ago (Verlet), acc = time not yet stepped, last = clock. */
    private static final class Sim { final float[] x = new float[N], y = new float[N], z = new float[N], px = new float[N], py = new float[N], pz = new float[N], pose = new float[N * 3], nrm = new float[N * 3]; float acc; long last; float y0, z0; }
    private static final Map<Integer, Sim> sims = new ConcurrentHashMap<>();

    /** Steps this player's cloth and returns its pose (x, y, z per particle; model space: y down, +z behind). */
    private static float[] step(int id, float target, float roll, float move, float age, float y0, float z0, float wall) {
        long now = System.nanoTime();
        Sim s = sims.get(id);
        if (s == null || now - s.last > 250_000_000L || Math.abs(s.y0 - y0) > 0.3f) {   // new, unseen for a while, or teleported pin: lay it flat
            if (sims.size() > 256) sims.clear();
            s = new Sim();
            for (int p = 0; p < N; p++) {
                float r = p / NX * SY;
                s.x[p] = s.px[p] = -HALF + p % NX * SX;
                s.y[p] = s.py[p] = y0 + (float) Math.cos(target) * r;
                s.z[p] = s.pz[p] = z0 + (float) Math.sin(target) * r;
            }
            s.last = now;
            sims.put(id, s);
        }
        float dt = Math.min(0.1f, (now - s.last) / 1e9f);
        s.last = now; s.y0 = y0; s.z0 = z0;
        s.acc += dt;
        // gravity along Minecraft's cape angle, sideways with strafing; a soft wind that grows with speed
        float g = 14f, gy = (float) Math.cos(target) * g, gz = (float) Math.sin(target) * g, gx = (float) Math.sin(roll) * g * 0.6f;
        float t = age * 0.05f;
        int steps = 0;
        while (s.acc >= STEP && steps++ < 24) {
            s.acc -= STEP;
            for (int p = NX; p < N; p++) {   // row 0 is pinned
                float k = (p / NX) / (float) GH;
                float wind = (float) (Math.sin(t * 2.3 + p * 0.37) * 0.6 + Math.sin(t * 4.1 - (p / NX) * 0.8)) * (0.6f + 3f * move) * k;
                float vx = (s.x[p] - s.px[p]) * 0.985f, vy = (s.y[p] - s.py[p]) * 0.985f, vz = (s.z[p] - s.pz[p]) * 0.985f;
                s.px[p] = s.x[p]; s.py[p] = s.y[p]; s.pz[p] = s.z[p];
                s.x[p] += vx + (gx + wind * 0.4f) * STEP * STEP;
                s.y[p] += vy + gy * STEP * STEP;
                s.z[p] += vz + (gz + wind) * STEP * STEP;
            }
            for (int j = 0; j < NX; j++) { s.x[j] = s.px[j] = -HALF + j * SX; s.y[j] = s.py[j] = y0; s.z[j] = s.pz[j] = z0; }
            for (int it = 0; it < 5; it++) {
                for (int k = 0; k < REST.length; k++) {
                    int a = LINKS[2 * k], b = LINKS[2 * k + 1];
                    float dx = s.x[b] - s.x[a], dy = s.y[b] - s.y[a], dz = s.z[b] - s.z[a];
                    float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d < 1e-6f) continue;
                    float f = (d - REST[k]) / d;
                    boolean pa = a < NX, pb = b < NX;   // pinned particles don't move
                    float wa = pa ? 0 : pb ? 1 : 0.5f, wb = pb ? 0 : pa ? 1 : 0.5f;
                    s.x[a] += dx * f * wa; s.y[a] += dy * f * wa; s.z[a] += dz * f * wa;
                    s.x[b] -= dx * f * wb; s.y[b] -= dy * f * wb; s.z[b] -= dz * f * wb;
                }
                for (int p = NX; p < N; p++) {
                    if (s.z[p] < wall) s.z[p] = wall;                 // never through the back (or the chestplate)
                    if (s.y[p] < y0 - 0.1f) s.y[p] = y0 - 0.1f;       // never far above the shoulders
                }
            }
        }
        float[] o2 = s.pose;   // interpolate between the last two steps for smooth high-FPS motion (reused: no garbage per frame)
        float a = Math.min(1, s.acc / STEP);
        for (int p = 0; p < N; p++) {
            o2[3 * p] = s.px[p] + (s.x[p] - s.px[p]) * a;
            o2[3 * p + 1] = s.py[p] + (s.y[p] - s.py[p]) * a;
            o2[3 * p + 2] = s.pz[p] + (s.z[p] - s.pz[p]) * a;
        }
        normals(o2, s.nrm);
        return o2;
    }
    /** The sim's normals, for the pose step() just returned (filled in the same call). */
    private static float[] normalsOf(int id) { Sim s = sims.get(id); return s == null ? null : s.nrm; }

    private static void normals(float[] q, float[] n) {
        // per-particle normals from the neighbours (outer face points back, +z, when hanging straight)
        for (int i = 0; i < NY; i++) for (int j = 0; j < NX; j++) {
            int l = i * NX + Math.max(0, j - 1), r = i * NX + Math.min(GW, j + 1), u = Math.max(0, i - 1) * NX + j, d = Math.min(GH, i + 1) * NX + j;
            float ax = q[3 * r] - q[3 * l], ay = q[3 * r + 1] - q[3 * l + 1], az = q[3 * r + 2] - q[3 * l + 2];
            float bx = q[3 * d] - q[3 * u], by = q[3 * d + 1] - q[3 * u + 1], bz = q[3 * d + 2] - q[3 * u + 2];
            float cx = ay * bz - az * by, cy = az * bx - ax * bz, cz = ax * by - ay * bx;
            float len = (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
            int p = i * NX + j;
            if (len < 1e-7f) { n[3 * p] = 0; n[3 * p + 1] = 0; n[3 * p + 2] = 1; continue; }
            n[3 * p] = cx / len; n[3 * p + 1] = cy / len; n[3 * p + 2] = cz / len;
        }
    }

    private static void draw(Object e, Object vc, int lightUv, float[] q, float[] n, boolean glowPass) throws Exception {
        float th = glowPass ? 0.56f * PX : 0.5f * PX;   // the glow floats a hair above the face (same depth flickered)
        for (int i = 0; i < GH; i++) for (int j = 0; j < GW; j++) {
            int a = i * NX + j, b = a + 1, c = a + NX + 1, d = a + NX;
            float ua = (11 - 10f * j / GW) / 64f, ub = (11 - 10f * (j + 1) / GW) / 64f, v0 = (1 + 16f * i / GH) / 32f, v1 = (1 + 16f * (i + 1) / GH) / 32f;
            // outer face (texture 1..11, 1..17), seen from behind: player's left on the viewer's left
            side(vc, e, lightUv, q, n, th, a, ua, v0); side(vc, e, lightUv, q, n, th, b, ub, v0);
            side(vc, e, lightUv, q, n, th, c, ub, v1); side(vc, e, lightUv, q, n, th, d, ua, v1);
            if (glowPass) continue;   // the glow is on the outer face only
            float ia = (12 + 10f * j / GW) / 64f, ib = (12 + 10f * (j + 1) / GW) / 64f;   // inner face (12..22, 1..17)
            side(vc, e, lightUv, q, n, -th, d, ia, v1); side(vc, e, lightUv, q, n, -th, c, ib, v1);
            side(vc, e, lightUv, q, n, -th, b, ib, v0); side(vc, e, lightUv, q, n, -th, a, ia, v0);
        }
        if (glowPass) return;
        for (int i = 0; i < GH; i++) {   // side edges (texture 0..1 and 11..12)
            float v0 = (1 + 16f * i / GH) / 32f, v1 = (1 + 16f * (i + 1) / GH) / 32f;
            for (int sd = -1; sd <= 1; sd += 2) {
                int a = i * NX + (sd < 0 ? 0 : GW), b = a + NX;
                float u = sd < 0 ? 11 / 64f : 0, u2 = sd < 0 ? 12 / 64f : 1 / 64f;
                edge(vc, e, lightUv, q, n, th, a, u, v0, sd, 0); edge(vc, e, lightUv, q, n, -th, a, u2, v0, sd, 0);
                edge(vc, e, lightUv, q, n, -th, b, u2, v1, sd, 0); edge(vc, e, lightUv, q, n, th, b, u, v1, sd, 0);
            }
        }
        for (int j = 0; j < GW; j++) {   // bottom edge (11..21, 0..1)
            int a = GH * NX + j, b = a + 1;
            float u0 = (21 - 10f * j / GW) / 64f, u1 = (21 - 10f * (j + 1) / GW) / 64f;
            edge(vc, e, lightUv, q, n, th, a, u0, 0, 0, 1); edge(vc, e, lightUv, q, n, th, b, u1, 0, 0, 1);
            edge(vc, e, lightUv, q, n, -th, b, u1, 1 / 32f, 0, 1); edge(vc, e, lightUv, q, n, -th, a, u0, 1 / 32f, 0, 1);
        }
    }
    /** One vertex of a face: the particle pushed along its normal by `off` (negative = the inner face, normal flipped). */
    private static void side(Object vc, Object e, int lightUv, float[] q, float[] n, float off, int p, float u, float v) throws Exception {
        float s = Math.signum(off);
        vtx(vc, e, q[3 * p] + n[3 * p] * off, q[3 * p + 1] + n[3 * p + 1] * off, q[3 * p + 2] + n[3 * p + 2] * off, u, v, lightUv, n[3 * p] * s, n[3 * p + 1] * s, n[3 * p + 2] * s);
    }
    private static void edge(Object vc, Object e, int lightUv, float[] q, float[] n, float off, int p, float u, float v, float nx, float ny) throws Exception {
        vtx(vc, e, q[3 * p] + n[3 * p] * off, q[3 * p + 1] + n[3 * p + 1] * off, q[3 * p + 2] + n[3 * p + 2] * off, u, v, lightUv, nx, ny, 0);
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
            byte[] png;
            try { png = Capes.png(path.substring(path.indexOf('/') + 1) + "_glow"); } catch (IllegalStateException none) { png = new byte[0]; }
            if (png == null) return NONE;   // its glow sheet is still being cut: ask again next frame (not cached)
            if (png.length > 0) {
                Object gid = identifier.invoke(null, "orbit", path + "_glow");
                Supplier<String> label = () -> "Orbit cape glow " + path;
                register.invoke(textureManager.invoke(client), gid, backedTexture.newInstance(label, read.invoke(null, new java.io.ByteArrayInputStream(png))));
                g = eyes.invoke(null, gid);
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
