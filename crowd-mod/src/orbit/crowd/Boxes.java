package orbit.crowd;

import net.minecraft.class_4587;
import net.minecraft.class_630;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Players, mobs and armour. Minecraft walks a model part by part, copies two matrices for each, and hands over one corner
 * at a time, each with its own bookkeeping: with 60 players in view that alone was a third of the frame. Here the walk
 * keeps its matrices in one array, a box has its corners, texture places and faces worked out once, and all of a box is
 * written in one go. The numbers written are the same.
 */
public final class Boxes {
    private Boxes() {}
    private static final boolean AB = Crowd.flipped("boxes");
    private static boolean off = Crowd.off("boxes") || Crowd.OWN_PARTS;
    private static Thread owner;

    /** One box: its different corners, and for every corner of every face which one it is and where in the texture. */
    public static final class Box {
        final float[] corner; final byte[] at; final long[] uv; final byte[] side; final float[] normal; final boolean straight; Skins.Look[] looks;
        public Box(class_630.class_628 cube) {
            var faces = cube.field_3649; int n = faces.length, c = 0;
            float[] all = new float[n * 12]; at = new byte[n * 4]; uv = new long[n * 4]; side = new byte[n]; normal = new float[n * 3];
            for (int f = 0; f < n; f++) {
                var v = faces[f].comp_3184(); var d = faces[f].comp_3185();
                if (v.length != 4) throw new IllegalArgumentException("a face with " + v.length + " corners");
                for (int k = 0; k < 4; k++) {
                    float x = v[k].method_74250(), y = v[k].method_74251(), z = v[k].method_74252(); int i = 0;
                    while (i < c && (all[i * 3] != x || all[i * 3 + 1] != y || all[i * 3 + 2] != z)) i++;
                    if (i == c) { all[c * 3] = x; all[c * 3 + 1] = y; all[c++ * 3 + 2] = z; }
                    at[f * 4 + k] = (byte) i; uv[f * 4 + k] = pair(v[k].comp_3187(), v[k].comp_3188());
                }
                normal[f * 3] = d.x(); normal[f * 3 + 1] = d.y(); normal[f * 3 + 2] = d.z();
                side[f] = (byte) (d.y() == 0 && d.z() == 0 && Math.abs(d.x()) == 1 ? d.x() > 0 ? 0 : 1 : d.x() == 0 && d.z() == 0 && Math.abs(d.y()) == 1 ? d.y() > 0 ? 2 : 3
                        : d.x() == 0 && d.y() == 0 && Math.abs(d.z()) == 1 ? d.z() > 0 ? 4 : 5 : -1);
            }
            corner = java.util.Arrays.copyOf(all, c * 3);
            boolean s = true; for (byte d : side) s &= d >= 0; straight = s;
        }
    }
    static long pair(float a, float b) { return Float.floatToRawIntBits(a) & 0xFFFFFFFFL | (long) Float.floatToRawIntBits(b) << 32; }

    // one level of the walk: the 3x4 matrix (three columns, then the offset) and the 3x3 one for the faces' directions
    private static final int LEVEL = 21;
    private static float[] s = new float[LEVEL * 32];
    private static final long[] xy = new long[64], zc = new long[64]; private static final int[] dir = new int[6];
    private static Sink out; private static boolean entity; private static long tail; private static int color;

    /** class_630.render: true = drawn. */
    public static boolean draw(class_630 part, class_4587.class_4665 pose, Object consumer, int light, int overlay, int argb) {
        if (off || AB && !Crowd.on() || !(consumer instanceof Sink sink)) return false;
        int kind = sink.orbit$kind();
        if (kind == 0) return false;
        if (owner == null) owner = Thread.currentThread();
        if (owner != Thread.currentThread()) return false;
        Matrix4f m = pose.method_23761(); Matrix3f n = pose.method_23762();
        if (m.m03() != 0 || m.m13() != 0 || m.m23() != 0 || m.m33() != 1) return false;
        float[] a = s;
        a[0] = m.m00(); a[1] = m.m01(); a[2] = m.m02(); a[3] = m.m10(); a[4] = m.m11(); a[5] = m.m12(); a[6] = m.m20(); a[7] = m.m21(); a[8] = m.m22(); a[9] = m.m30(); a[10] = m.m31(); a[11] = m.m32();
        a[12] = n.m00(); a[13] = n.m01(); a[14] = n.m02(); a[15] = n.m10(); a[16] = n.m11(); a[17] = n.m12(); a[18] = n.m20(); a[19] = n.m21(); a[20] = n.m22();
        out = sink; entity = kind == 1; tail = overlay & 0xFFFFFFFFL | (long) light << 32;
        color = argb & 0xFF00FF00 | (argb & 0xFF) << 16 | argb >> 16 & 0xFF;
        walk(part, 0);
        out = null;
        return true;
    }

    private static void walk(class_630 p, int i) {
        if (!p.field_3665) return;
        Part x = (Part) (Object) p;
        Box[] boxes = x.orbit$boxes(); class_630[] kids = x.orbit$kids();
        if (boxes.length == 0 && kids.length == 0) return;
        int o = i + LEVEL;
        if (o + LEVEL > s.length) s = java.util.Arrays.copyOf(s, s.length * 2);
        float[] a = s;
        float tx = p.field_3657 / 16f, ty = p.field_3656 / 16f, tz = p.field_3655 / 16f;
        a[o + 9] = a[i] * tx + a[i + 3] * ty + a[i + 6] * tz + a[i + 9];
        a[o + 10] = a[i + 1] * tx + a[i + 4] * ty + a[i + 7] * tz + a[i + 10];
        a[o + 11] = a[i + 2] * tx + a[i + 5] * ty + a[i + 8] * tz + a[i + 11];
        float rx = p.field_3654, ry = p.field_3675, rz = p.field_3674;
        if (rx != 0 || ry != 0 || rz != 0) {
            float sx = 0, cx = 1, sy = 0, cy = 1, sz = 0, cz = 1;
            if (rx != 0) { long w = turnOf(rx); sx = Float.intBitsToFloat((int) w); cx = Float.intBitsToFloat((int) (w >> 32)); }
            if (ry != 0) { long w = turnOf(ry); sy = Float.intBitsToFloat((int) w); cy = Float.intBitsToFloat((int) (w >> 32)); }
            if (rz != 0) { long w = turnOf(rz); sz = Float.intBitsToFloat((int) w); cz = Float.intBitsToFloat((int) (w >> 32)); }
            float r0 = cz * cy, r1 = sz * cy, r2 = -sy, r3 = cz * sy * sx - sz * cx, r4 = sz * sy * sx + cz * cx, r5 = cy * sx, r6 = cz * sy * cx + sz * sx, r7 = sz * sy * cx - cz * sx, r8 = cy * cx;
            turn(a, i, o, r0, r1, r2, r3, r4, r5, r6, r7, r8);
            turn(a, i + 12, o + 12, r0, r1, r2, r3, r4, r5, r6, r7, r8);
        } else {
            for (int k = 0; k < 9; k++) { a[o + k] = a[i + k]; a[o + 12 + k] = a[i + 12 + k]; }
        }
        float qx = p.field_37938, qy = p.field_37939, qz = p.field_37940;
        if (qx != 1 || qy != 1 || qz != 1) {
            for (int k = 0; k < 3; k++) { a[o + k] *= qx; a[o + 3 + k] *= qy; a[o + 6 + k] *= qz; }
            if (Math.abs(qx) == Math.abs(qy) && Math.abs(qy) == Math.abs(qz)) { qx = Math.signum(qx); qy = Math.signum(qy); qz = Math.signum(qz); } else { qx = 1 / qx; qy = 1 / qy; qz = 1 / qz; }
            for (int k = 0; k < 3; k++) { a[o + 12 + k] *= qx; a[o + 15 + k] *= qy; a[o + 18 + k] *= qz; }
        }
        if (boxes.length != 0 && !p.field_38456) {
            if (entity) for (int k = 0; k < 3; k++) {
                int c = o + 12 + k * 3; float nx = a[c], ny = a[c + 1], nz = a[c + 2], l = 127f / (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                int ix = (int) (nx * l), iy = (int) (ny * l), iz = (int) (nz * l);
                dir[k * 2] = ix & 255 | (iy & 255) << 8 | (iz & 255) << 16; dir[k * 2 + 1] = -ix & 255 | (-iy & 255) << 8 | (-iz & 255) << 16;
            }
            for (Box b : boxes) if (!entity) bare(b, a, o); else if (Skins.now != null) skin(Skins.look(b, Skins.now), b, a, o); else box(b, a, o);
        }
        for (class_630 k : kids) walk(k, o);
    }
    /** Sine and cosine at once, exact to a float's last digit or two (the usual short polynomials): Java's own were the largest part of the walk. */
    static long turnOf(float x) {
        if (!(Math.abs(x) < 1000)) return pair((float) Math.sin(x), (float) Math.cos(x));
        int q = (int) (x * 0.63661977f + (x < 0 ? -.5f : .5f)); float r = x - q * 1.5707964f + q * 4.371139E-8f, h = r * r;
        float s = r + r * h * (-1.6666654611e-1f + h * (8.3321608736e-3f - h * 1.9515295891e-4f)), c = 1 - h * .5f + h * h * (4.166664568298827e-2f + h * (-1.388731625493765e-3f + h * 2.443315711809948e-5f));
        return switch (q & 3) { case 0 -> pair(s, c); case 1 -> pair(c, -s); case 2 -> pair(-s, -c); default -> pair(-c, s); };
    }
    public static void main(String[] a) {   // java -cp ... orbit.crowd.Boxes
        double worst = 0;
        for (float x = -40; x < 40; x += .00137f) { long p = turnOf(x); worst = Math.max(worst, Math.max(Math.abs(Float.intBitsToFloat((int) p) - Math.sin(x)), Math.abs(Float.intBitsToFloat((int) (p >> 32)) - Math.cos(x)))); }
        if (worst > 2e-6) throw new AssertionError("sine off by " + worst); System.out.println("sine ok, worst " + worst);
    }
    private static void turn(float[] a, int i, int o, float r0, float r1, float r2, float r3, float r4, float r5, float r6, float r7, float r8) {
        for (int k = 0; k < 3; k++) {
            float x = a[i + k], y = a[i + 3 + k], z = a[i + 6 + k];
            a[o + k] = x * r0 + y * r1 + z * r2; a[o + 3 + k] = x * r3 + y * r4 + z * r5; a[o + 6 + k] = x * r6 + y * r7 + z * r8;
        }
    }
    private static int corners(Box b, float[] a, int o, int c) {
        float a0 = a[o], a1 = a[o + 1], a2 = a[o + 2], a3 = a[o + 3], a4 = a[o + 4], a5 = a[o + 5], a6 = a[o + 6], a7 = a[o + 7], a8 = a[o + 8], a9 = a[o + 9], aa = a[o + 10], ab = a[o + 11];
        float[] v = b.corner; int n = v.length / 3; long[] p = xy, q = zc; long hi = (long) c << 32;
        for (int i = 0, k = 0; i < n; i++, k += 3) {
            float x = v[k], y = v[k + 1], z = v[k + 2];
            p[i] = pair(a0 * x + a3 * y + a6 * z + a9, a1 * x + a4 * y + a7 * z + aa);
            q[i] = Float.floatToRawIntBits(a2 * x + a5 * y + a8 * z + ab) & 0xFFFFFFFFL | hi;
        }
        return n;
    }
    private static void box(Box b, float[] a, int o) {
        corners(b, a, o, color);
        byte[] at = b.at, side = b.side; long[] uv = b.uv, p = xy, q = zc; long t = tail, m = out.orbit$take(at.length);
        for (int f = 0, v = 0; f < side.length; f++) {
            int d = side[f] >= 0 ? dir[side[f]] : slanted(b, f, a, o + 12);
            for (int e = v + 4; v < e; v++, m += 36) {
                int c = at[v];
                MemoryUtil.memPutLong(m, p[c]); MemoryUtil.memPutLong(m + 8, q[c]); MemoryUtil.memPutLong(m + 16, uv[v]); MemoryUtil.memPutLong(m + 24, t); MemoryUtil.memPutInt(m + 32, d);
            }
        }
    }
    /** A box of a skin on the shared sheet: only faces with something on them, and of a box without holes only those that look this way. */
    private static void skin(Skins.Look l, Box b, float[] a, int o) {
        byte[] at = l.at, side = l.side; int faces = side.length;
        if (faces == 0) return;
        corners(b, a, o, color);
        long[] uv = l.uv, p = xy, q = zc; int see = -1;
        if (l.closed && Skins.world && a[o + 9] * a[o + 9] + a[o + 10] * a[o + 10] + a[o + 11] * a[o + 11] > 4) {
            see = 0;
            for (int f = 0; f < 6; f++) {   // which way does it look, seen from the camera (0, 0, 0)? A little more than edge-on stays: walking sways the view by up to 0.2
                int c = at[f * 4], n = o + 12 + (side[f] >> 1) * 3; float w = (side[f] & 1) == 0 ? 1 : -1;
                float d = (a[n] * Float.intBitsToFloat((int) p[c]) + a[n + 1] * Float.intBitsToFloat((int) (p[c] >> 32)) + a[n + 2] * Float.intBitsToFloat((int) q[c])) * w;
                if (d < 0.3f) see |= 1 << f;
            }
            if (see == 0) see = -1; else faces = Integer.bitCount(see);   // none: the camera is inside a giant
        }
        long t = tail, m = out.orbit$take(faces * 4);
        for (int f = 0; f < side.length; f++) {
            if ((see >> f & 1) == 0) continue;
            int d = side[f] >= 0 ? dir[side[f]] : slanted(b, f, a, o + 12);
            for (int v = f * 4, e = v + 4; v < e; v++, m += 36) {
                int c = at[v];
                MemoryUtil.memPutLong(m, p[c]); MemoryUtil.memPutLong(m + 8, q[c]); MemoryUtil.memPutLong(m + 16, uv[v]); MemoryUtil.memPutLong(m + 24, t); MemoryUtil.memPutInt(m + 32, d);
            }
        }
    }
    private static int slanted(Box b, int f, float[] a, int n) {
        float x = b.normal[f * 3], y = b.normal[f * 3 + 1], z = b.normal[f * 3 + 2];
        float nx = a[n] * x + a[n + 3] * y + a[n + 6] * z, ny = a[n + 1] * x + a[n + 4] * y + a[n + 7] * z, nz = a[n + 2] * x + a[n + 5] * y + a[n + 8] * z, l = 127f / (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        return (int) (nx * l) & 255 | ((int) (ny * l) & 255) << 8 | ((int) (nz * l) & 255) << 16;
    }
    /** The enchantment shimmer: places and texture only. */
    private static void bare(Box b, float[] a, int o) {
        corners(b, a, o, 0);
        byte[] at = b.at; long[] uv = b.uv, p = xy, q = zc; long m = out.orbit$take(at.length);
        for (int v = 0; v < at.length; v++, m += 20) { int c = at[v]; MemoryUtil.memPutLong(m, p[c]); MemoryUtil.memPutInt(m + 8, (int) q[c]); MemoryUtil.memPutLong(m + 12, uv[v]); }
    }
}
