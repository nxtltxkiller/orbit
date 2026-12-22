package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Live capes: every cape is drawn as cloth (16 strips that ripple in the wind and swing harder as you move)
 * instead of Minecraft's stiff box, and Orbit capes get a glow pass (their "_glow" texture drawn in the
 * full-bright additive eyes layer) so bright parts shine in the dark. Replaces CapeFeatureRenderer.render for
 * the frame it draws; on any error it hands the cape back to Minecraft for good.
 */
public final class Cloth {
    private static final boolean CLOTH_OFF = "off".equals(System.getProperty("orbit.cloth"));
    // the pose's two matrices as numbers; one corner in one call; whole capes at once: orbit-crowd.jar's way and Sodium's
    private static java.lang.invoke.MethodHandle hPose, hDirs, hMat, hRot, hBulk, hKind, hTake, hCopy, hCan, hPush, hStack, hPop; private static Class<?> vkSink, writer; private static Object format;
    private static int overlayInt;
    private Cloth() {}

    private static volatile boolean ready, failed;
    private static ClassLoader cl;
    private static Field fId, fInvisible, fCapeVisible, fSkin, fChest, fSneak, fAge, fPitchV, fFlap, fRoll, fOutline, fDist;
    private static Method capeOf, texturePath, solid, eyes, submitCustom, getNs, getPath, isEmpty;
    private static Class<?> customIface;
    private static Object overlayUv;
    private static final Map<Object, Object> glows = new ConcurrentHashMap<>();   // cape texture id -> glow layer (or NONE)
    private static final Object NONE = new Object();

    /** CapeFeatureRenderer.render(matrices, queue, light, state, ...): true = drawn here, skip Minecraft's cape. */
    public static boolean render(Object matrices, Object queue, int lightUv, Object state) {
        if (failed || state == null || CLOTH_OFF || Hud.lite()) return false;   // Lite: Minecraft's own cape
        try {
            if (!ready) init(state.getClass().getClassLoader());
            if (fInvisible.getBoolean(state) || !fCapeVisible.getBoolean(state)) return false;
            if (Director.trimOthers() && !Director.isSelf(fId.getInt(state))) return false;   // combat/lobby: Minecraft's own cape for others
            double far = fDist.getDouble(state);
            if (far > FAR * FAR) return false;   // a few pixels wide: Minecraft's own stiff cape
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
            final Sim sim = step(fId.getInt(state), pitch + (sneak ? 0.45f : 0), roll, move, age, y0, z0, z0 - 0.25f * PX);
            final boolean near = far < NEAR * NEAR;
            Object cloth = Proxy.newProxyInstance(cl, new Class<?>[] { customIface }, handler((entry, vc) -> draw(entry, vc, lightUv, sim, near ? FULL : SMALL)));
            submitCustom.invoke(queue, matrices, solid.invoke(null, id), cloth);
            Object glow = glow(id);
            if (glow != NONE) {
                Object shine = Proxy.newProxyInstance(cl, new Class<?>[] { customIface }, handler((entry, vc) -> draw(entry, vc, 0xF000F0, sim, near ? FULL_GLOW : SMALL_GLOW)));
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
    /** x/y/z = now, px/py/pz = one step ago (Verlet), clock = the time they stand for: all the cloth thread's. It hands over
     *  the last two states in one of three sets; the render thread draws in between them. */
    private static final class Sim {
        final float[] x = new float[N], y = new float[N], z = new float[N], px = new float[N], py = new float[N], pz = new float[N], wind = new float[N]; long clock;
        final float[][] from = new float[3][N * 3], to = new float[3][N * 3]; final long[] at = new long[3]; volatile int shown;
        volatile float target, roll, move, age, y0, z0, wall; volatile long last;
        final float[] pose = new float[N * 3], nrm = new float[N * 3];
        void show() { int k = (shown + 1) % 3; float[] a = from[k], b = to[k]; for (int p = 0; p < N; p++) { a[3 * p] = px[p]; a[3 * p + 1] = py[p]; a[3 * p + 2] = pz[p]; b[3 * p] = x[p]; b[3 * p + 1] = y[p]; b[3 * p + 2] = z[p]; } at[k] = clock; shown = k; }
    }
    private static final Map<Integer, Sim> sims = new ConcurrentHashMap<>();

    private static final long STEP_NS = 1_000_000_000L / 240;
    private static final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "Orbit cape cloth"); t.setDaemon(true); return t; });
    private static volatile boolean stepping; private static long askedAt;

    /** This player's cloth as it hangs now (x, y, z per particle; model space: y down, +z behind). The steps themselves are
     *  made by another thread: with a cape on everyone in a lobby they took a tenth of every frame. */
    private static Sim step(int id, float target, float roll, float move, float age, float y0, float z0, float wall) {
        long now = System.nanoTime();
        Sim s = sims.get(id);
        if (s == null || now - s.last > 250_000_000L || Math.abs(s.y0 - y0) > 0.3f) {   // new, unseen for a while, or teleported pin: lay it flat
            s = new Sim();
            for (int p = 0; p < N; p++) {
                float r = p / NX * SY;
                s.x[p] = s.px[p] = -HALF + p % NX * SX;
                s.y[p] = s.py[p] = y0 + (float) Math.cos(target) * r;
                s.z[p] = s.pz[p] = z0 + (float) Math.sin(target) * r;
            }
            s.clock = now; s.show();
            sims.put(id, s);
        }
        s.target = target; s.roll = roll; s.move = move; s.age = age; s.y0 = y0; s.z0 = z0; s.wall = wall; s.last = now;
        if (!stepping && now - askedAt >= STEP_NS) { askedAt = now; stepping = true; worker.execute(() -> stepAll(now)); }
        int k = s.shown; float[] from = s.from[k], to = s.to[k], o = s.pose; float a = Math.clamp((now - s.at[k]) / (float) STEP_NS, 0f, 1f);
        for (int i = 0; i < o.length; i++) o[i] = from[i] + (to[i] - from[i]) * a;   // smooth at any FPS
        return s;
    }
    private static void stepAll(long now) {
        try { sims.values().removeIf(s -> now - s.last > 5_000_000_000L); for (Sim s : sims.values()) if (now - s.last < 250_000_000L) advance(s, now); }
        catch (Throwable t) { off(t); } finally { stepping = false; }
    }
    static void advance(Sim s, long now) {
        float target = s.target, y0 = s.y0, z0 = s.z0, wall = s.wall;
        // gravity along Minecraft's cape angle, sideways with strafing; a soft wind that grows with speed
        float g = 14f, gy = (float) Math.cos(target) * g, gz = (float) Math.sin(target) * g, gx = (float) Math.sin(s.roll) * g * 0.6f, t = s.age * 0.05f, blow = 0.6f + 3f * s.move;
        float[] x = s.x, y = s.y, z = s.z, px = s.px, py = s.py, pz = s.pz, wind = s.wind;
        for (int p = NX; p < N; p++) wind[p] = (float) (Math.sin(t * 2.3 + p * 0.37) * 0.6 + Math.sin(t * 4.1 - (p / NX) * 0.8)) * blow * ((p / NX) / (float) GH);
        int steps = 0;
        while (now - s.clock >= STEP_NS && steps++ < 24) {
            s.clock += STEP_NS;
            for (int p = NX; p < N; p++) {   // row 0 is pinned
                float vx = (x[p] - px[p]) * 0.985f, vy = (y[p] - py[p]) * 0.985f, vz = (z[p] - pz[p]) * 0.985f;
                px[p] = x[p]; py[p] = y[p]; pz[p] = z[p];
                x[p] += vx + (gx + wind[p] * 0.4f) * STEP * STEP;
                y[p] += vy + gy * STEP * STEP;
                z[p] += vz + (gz + wind[p]) * STEP * STEP;
            }
            for (int j = 0; j < NX; j++) { x[j] = px[j] = -HALF + j * SX; y[j] = py[j] = y0; z[j] = pz[j] = z0; }
            for (int it = 0; it < 5; it++) {
                for (int k = 0; k < REST.length; k++) {
                    int a = LINKS[2 * k], b = LINKS[2 * k + 1];
                    float dx = x[b] - x[a], dy = y[b] - y[a], dz = z[b] - z[a];
                    float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d < 1e-6f) continue;
                    float f = (d - REST[k]) / d;
                    boolean pa = a < NX, pb = b < NX;   // pinned particles don't move
                    float wa = pa ? 0 : pb ? 1 : 0.5f, wb = pb ? 0 : pa ? 1 : 0.5f;
                    x[a] += dx * f * wa; y[a] += dy * f * wa; z[a] += dz * f * wa;
                    x[b] -= dx * f * wb; y[b] -= dy * f * wb; z[b] -= dz * f * wb;
                }
                for (int p = NX; p < N; p++) {
                    if (z[p] < wall) z[p] = wall;                 // never through the back (or the chestplate)
                    if (y[p] < y0 - 0.1f) y[p] = y0 - 0.1f;       // never far above the shoulders
                }
            }
        }
        if (steps >= 24) s.clock = now;   // it was asleep: carry on from here
        if (steps > 0) s.show();
    }

    private static void normals(float[] q, float[] n, int every) {
        // per-particle normals from the neighbours (outer face points back, +z, when hanging straight)
        for (int i = 0; i < NY; i += every) for (int j = 0; j < NX; j += every) {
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

    // ------------------------------------------------------------------ drawing
    /** Up to NEAR blocks away all of it is drawn, up to FAR every third point, beyond that Minecraft's own cape. */
    private static final float NEAR = 14, FAR = 30;
    /** What to draw: for each corner which point (the inner face's come after the outer's), which direction and where in the picture. */
    private static final class Mesh { int[] point, dir; float[] u, v; int every, n; float thick; boolean outer; }
    private static final Mesh FULL = mesh(1, false), FULL_GLOW = mesh(1, true), SMALL = mesh(3, false), SMALL_GLOW = mesh(3, true);
    private static Mesh mesh(int s, boolean glow) {
        Mesh m = new Mesh(); m.every = s; m.outer = glow; m.point = new int[400]; m.dir = new int[400]; m.u = new float[400]; m.v = new float[400];
        m.thick = glow ? 0.56f * PX : 0.5f * PX;   // the glow floats a hair above the face (same depth flickered)
        for (int i = 0; i < GH; i += s) for (int j = 0; j < GW; j += s) {
            int a = i * NX + j, b = a + s, c = a + s * NX + s, d = a + s * NX;
            float ua = (11 - 10f * j / GW) / 64f, ub = (11 - 10f * (j + s) / GW) / 64f, v0 = (1 + 16f * i / GH) / 32f, v1 = (1 + 16f * (i + s) / GH) / 32f;
            // outer face (texture 1..11, 1..17), seen from behind: player's left on the viewer's left
            add(m, a, a, ua, v0); add(m, b, b, ub, v0); add(m, c, c, ub, v1); add(m, d, d, ua, v1);
            if (glow) continue;   // the glow is on the outer face only
            float ia = (12 + 10f * j / GW) / 64f, ib = (12 + 10f * (j + s) / GW) / 64f;   // inner face (12..22, 1..17)
            add(m, N + d, N + d, ia, v1); add(m, N + c, N + c, ib, v1); add(m, N + b, N + b, ib, v0); add(m, N + a, N + a, ia, v0);
        }
        for (int i = 0; i < GH && !glow; i += s) for (int sd = 0; sd < 2; sd++) {   // side edges (texture 0..1 and 11..12)
            int a = i * NX + (sd == 0 ? 0 : GW), b = a + s * NX; float v0 = (1 + 16f * i / GH) / 32f, v1 = (1 + 16f * (i + s) / GH) / 32f, u = sd == 0 ? 11 / 64f : 0, u2 = sd == 0 ? 12 / 64f : 1 / 64f;
            add(m, a, 2 * N + sd, u, v0); add(m, N + a, 2 * N + sd, u2, v0); add(m, N + b, 2 * N + sd, u2, v1); add(m, b, 2 * N + sd, u, v1);
        }
        for (int j = 0; j < GW && !glow; j += s) {   // bottom edge (11..21, 0..1)
            int a = GH * NX + j, b = a + s; float u0 = (21 - 10f * j / GW) / 64f, u1 = (21 - 10f * (j + s) / GW) / 64f;
            add(m, a, 2 * N + 2, u0, 0); add(m, b, 2 * N + 2, u1, 0); add(m, N + b, 2 * N + 2, u1, 1 / 32f); add(m, N + a, 2 * N + 2, u0, 1 / 32f);
        }
        return m;
    }
    private static void add(Mesh m, int point, int dir, float u, float v) { m.point[m.n] = point; m.dir[m.n] = dir; m.u[m.n] = u; m.v[m.n++] = v; }

    // render thread only: this cape's points and directions in the world, and its corners as the card wants them (36 bytes each)
    private static final float[] at = new float[2 * N * 3], way = new float[(2 * N + 3) * 3], mat = new float[16], rot = new float[9]; private static final int[] packed = new int[2 * N + 3];
    private static final java.nio.ByteBuffer corners = java.nio.ByteBuffer.allocateDirect(400 * 36).order(java.nio.ByteOrder.nativeOrder()); private static long address;
    private static void draw(Object e, Object vc, int light, Sim s, Mesh m) throws Exception {
        try {
            float[] ignored = (float[]) hMat.invokeExact((Object) hPose.invokeExact(e), mat), ignored2 = (float[]) hRot.invokeExact((Object) hDirs.invokeExact(e), rot);
            float[] q = s.pose, n = s.nrm, a = mat, r = rot;
            normals(q, n, m.every);
            for (int i = 0; i < NY; i += m.every) for (int j = 0; j < NX; j += m.every) {
                int p = i * NX + j; float nx = n[3 * p], ny = n[3 * p + 1], nz = n[3 * p + 2];
                for (int side = 0; side < (m.outer ? 1 : 2); side++) {
                    float t = side == 0 ? m.thick : -m.thick, x = q[3 * p] + nx * t, y = q[3 * p + 1] + ny * t, z = q[3 * p + 2] + nz * t; int o = (p + side * N) * 3;
                    at[o] = a[0] * x + a[4] * y + a[8] * z + a[12]; at[o + 1] = a[1] * x + a[5] * y + a[9] * z + a[13]; at[o + 2] = a[2] * x + a[6] * y + a[10] * z + a[14];
                }
                dir(p, r, nx, ny, nz); dir(p + N, r, -nx, -ny, -nz);
            }
            dir(2 * N, r, -1, 0, 0); dir(2 * N + 1, r, 1, 0, 0); dir(2 * N + 2, r, 0, 1, 0);
            boolean vk = vkSink != null && vkSink.isInstance(vc) && (int) hKind.invokeExact(vc) == 1, so = !vk && writer != null && writer.isInstance(vc) && (boolean) hCan.invokeExact(vc);
            if (!vk && !so) {
                for (int k = 0; k < m.n; k++) { int o = m.point[k] * 3, d = m.dir[k] * 3; hBulk.invokeExact(vc, at[o], at[o + 1], at[o + 2], -1, m.u[k], m.v[k], overlayInt, light, way[d], way[d + 1], way[d + 2]); }
                return;
            }
            java.nio.ByteBuffer b = corners;
            for (int k = 0, w = 0; k < m.n; k++, w += 36) {
                int o = m.point[k] * 3;
                b.putFloat(w, at[o]); b.putFloat(w + 4, at[o + 1]); b.putFloat(w + 8, at[o + 2]); b.putInt(w + 12, -1); b.putFloat(w + 16, m.u[k]); b.putFloat(w + 20, m.v[k]);
                b.putInt(w + 24, overlayInt); b.putInt(w + 28, light); b.putInt(w + 32, packed[m.dir[k]]);
            }
            if (vk) hCopy.invokeExact(address, (long) hTake.invokeExact(vc, m.n), m.n * 36L);
            else { Object stack = (Object) hStack.invokeExact(); try { hPush.invokeExact(vc, stack, address, m.n, format); } finally { hPop.invokeExact(stack); } }
        } catch (Exception | Error x) { throw x; } catch (Throwable x) { throw new RuntimeException(x); }
    }
    private static void dir(int k, float[] r, float x, float y, float z) {
        float a = r[0] * x + r[3] * y + r[6] * z, b = r[1] * x + r[4] * y + r[7] * z, c = r[2] * x + r[5] * y + r[8] * z, l = 1 / (float) Math.sqrt(a * a + b * b + c * c);
        way[k * 3] = a *= l; way[k * 3 + 1] = b *= l; way[k * 3 + 2] = c *= l;
        packed[k] = (int) (a * 127) & 255 | ((int) (b * 127) & 255) << 8 | ((int) (c * 127) & 255) << 16;
    }

    // orbit:capes/<name> -> orbit:capes/<name>_glow, drawn full-bright and additive. Only Orbit capes have one.
    private static Object glow(Object id) throws Exception {
        Object g = glows.get(id);
        if (g != null) return g;
        g = NONE;
        if ("orbit".equals(getNs.invoke(id))) {
            String path = (String) getPath.invoke(id);   // capes/<name>
            Object gid = Capes.glowId(path.substring(path.indexOf('/') + 1));
            if (gid != null) g = eyes.invoke(null, gid);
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

    private static java.lang.invoke.MethodType mt(Class<?> r, Class<?>... p) { return java.lang.invoke.MethodType.methodType(r, p); }
    private static Class<?> c(String n) throws ClassNotFoundException { return Class.forName("net.minecraft." + n, false, cl); }

    private static synchronized void init(ClassLoader loader) throws Exception {
        if (ready) return;
        cl = loader;
        Class<?> st = c("class_10055"), entry = c("class_4587$class_4665"), vcc = c("class_4588"), layers = c("class_12249"), ident = c("class_2960");
        customIface = c("class_11659$class_11660");
        fInvisible = st.getField("field_53333"); fCapeVisible = st.getField("field_53532"); fSkin = st.getField("field_53520");
        fChest = st.getField("field_53418"); fSneak = st.getField("field_53410"); fAge = st.getField("field_53328");
        fId = st.getField("field_53528");
        fPitchV = st.getField("field_53536"); fFlap = st.getField("field_53537"); fRoll = st.getField("field_53538"); fOutline = st.getField("field_61821"); fDist = st.getField("field_53332");
        isEmpty = c("class_1799").getMethod("method_7960");
        capeOf = c("class_8685").getMethod("comp_1627");
        texturePath = c("class_12079$class_12081").getMethod("comp_3627");
        solid = layers.getMethod("method_75982", ident);
        eyes = layers.getMethod("method_76014", ident);
        submitCustom = c("class_11785").getMethod("method_73483", c("class_4587"), c("class_1921"), customIface);
        overlayUv = c("class_4608").getField("field_21444").get(null);
        overlayInt = ((Number) overlayUv).intValue();
        java.lang.invoke.MethodHandles.Lookup lk = java.lang.invoke.MethodHandles.lookup();
        Method pose = entry.getMethod("method_23761"), dirs = entry.getMethod("method_23762");
        hPose = lk.unreflect(pose).asType(mt(Object.class, Object.class)); hDirs = lk.unreflect(dirs).asType(mt(Object.class, Object.class));
        hMat = lk.unreflect(pose.getReturnType().getMethod("get", float[].class)).asType(mt(float[].class, Object.class, float[].class)); hRot = lk.unreflect(dirs.getReturnType().getMethod("get", float[].class)).asType(mt(float[].class, Object.class, float[].class));
        hBulk = lk.unreflect(vcc.getMethod("method_23919", float.class, float.class, float.class, int.class, float.class, float.class, int.class, int.class, float.class, float.class, float.class))
                .asType(mt(void.class, Object.class, float.class, float.class, float.class, int.class, float.class, float.class, int.class, int.class, float.class, float.class, float.class));
        try {
            Class<?> mem = Class.forName("org.lwjgl.system.MemoryUtil", true, cl), stack = Class.forName("org.lwjgl.system.MemoryStack", true, cl);
            address = (long) mem.getMethod("memAddress", java.nio.ByteBuffer.class).invoke(null, corners);
            format = c("class_290").getField("field_1580").get(null);
            try {
                Class<?> k = Class.forName("orbit.crowd.Sink", false, cl);
                hKind = lk.unreflect(k.getMethod("orbit$kind")).asType(mt(int.class, Object.class)); hTake = lk.unreflect(k.getMethod("orbit$take", int.class)).asType(mt(long.class, Object.class, int.class));
                hCopy = lk.unreflect(mem.getMethod("memCopy", long.class, long.class, long.class)); vkSink = k;
            } catch (ClassNotFoundException notVulkan) {}
            try {
                Class<?> k = Class.forName("net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter", false, cl);
                hCan = lk.unreflect(k.getMethod("canUseIntrinsics")).asType(mt(boolean.class, Object.class));
                hPush = lk.unreflect(k.getMethod("push", stack, long.class, int.class, format.getClass())).asType(mt(void.class, Object.class, Object.class, long.class, int.class, Object.class));
                hStack = lk.unreflect(stack.getMethod("stackPush")).asType(mt(Object.class)); hPop = lk.unreflect(stack.getMethod("close")).asType(mt(void.class, Object.class)); writer = k;
            } catch (ClassNotFoundException noSodium) {}
        } catch (Throwable t) { vkSink = writer = null; System.out.println("[Orbit] live capes: corner by corner: " + t); }
        getNs = ident.getMethod("method_12836"); getPath = ident.getMethod("method_12832");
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
