package orbit.crowd;

import java.util.List;
import net.minecraft.class_4587;
import net.minecraft.class_4588;
import net.minecraft.class_765;
import net.minecraft.class_777;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Items in hands, on heads and on the ground. A sword is ~100 little faces, and an enchanted one sent each of their corners
 * twice through three layers of calls. Here a face keeps its corners in one array and goes straight into both buffers.
 */
public final class Items {
    private Items() {}
    private static final boolean OFF = Crowd.off("items") || Crowd.SODIUM /* its own way is as fast */, AB = Crowd.flipped("items");

    /** class_777 (a baked face), by QuadMixin. */
    public interface Quad { boolean orbit$plain(); Flat orbit$flat(); void orbit$flat(Flat f); }
    /** class_4720$class_4589: one corner to two buffers. */
    public interface Both { class_4588 orbit$first(); class_4588 orbit$second(); }

    private static final java.util.WeakHashMap<net.minecraft.class_1011, Boolean> known = new java.util.WeakHashMap<>();
    /** Every pixel is either there or not: such faces look the same in any order. */
    public static boolean plain(net.minecraft.class_1011 img) {
        return known.computeIfAbsent(img, i -> { try { for (int p : i.method_48463()) { int a = p >>> 24; if (a != 255 && a > 25) return false; } return true; } catch (RuntimeException closed) { return false; } });
    }
    /** The faces of one item in a few arrays (kept with its first face): they are spread all over the memory otherwise. */
    public static final class Flat {
        final class_777[] of; final float[] corner; final long[] uv; final byte[] way, glow; final int[] tint; final boolean plain;
        Flat(List<class_777> l) {
            int n = l.size(); of = l.toArray(new class_777[0]); corner = new float[n * 12]; uv = new long[n * 4]; way = new byte[n]; glow = new byte[n]; tint = new int[n]; boolean p = true;
            for (int i = 0; i < n; i++) {
                class_777 q = of[i]; way[i] = (byte) q.comp_3723().ordinal(); glow[i] = (byte) q.comp_3726(); tint[i] = q.comp_3722(); p &= ((Quad) (Object) q).orbit$plain();
                for (int v = 0; v < 4; v++) { var c = q.method_76648(v); int k = i * 12 + v * 3; corner[k] = c.x(); corner[k + 1] = c.y(); corner[k + 2] = c.z(); uv[i * 4 + v] = Long.rotateLeft(q.method_76649(v), 32); }   // packed u above v; in memory u comes first
            }
            plain = p;
        }
        boolean is(List<class_777> l) { if (l.size() != of.length) return false; for (int i = 0; i < of.length; i++) if (l.get(i) != of[i]) return false; return true; }
    }
    private static Flat flat(List<class_777> l) {
        Quad first = (Quad) (Object) l.get(0); Flat f = first.orbit$flat();
        if (f == null || !f.is(l)) first.orbit$flat(f = new Flat(l));
        return f;
    }
    private static final int[] dir = new int[6];
    /** class_918.renderQuadList: true = done. */
    public static boolean draw(class_4587.class_4665 pose, class_4588 to, List<class_777> quads, int[] tints, int light, int overlay) {
        if (OFF || AB && !Crowd.on()) return false;
        Sink full, bare = null;
        if (to instanceof Both b) {
            if (!(b.orbit$first() instanceof Sink one) || !(b.orbit$second() instanceof Sink two) || one.orbit$kind() != 2) return false;
            bare = one; full = two;
        } else if (to instanceof Sink one) full = one; else return false;
        if (full.orbit$kind() != 1) return false;
        int n = quads.size();
        if (n == 0) return true;
        Matrix4f m = pose.method_23761(); Matrix3f r = pose.method_23762();
        float a0 = m.m00(), a1 = m.m01(), a2 = m.m02(), a3 = m.m10(), a4 = m.m11(), a5 = m.m12(), a6 = m.m20(), a7 = m.m21(), a8 = m.m22(), a9 = m.m30(), aa = m.m31(), ab = m.m32();
        // class_2350 order: down up north south west east
        way(r.m10(), r.m11(), r.m12(), 1, 0); way(r.m20(), r.m21(), r.m22(), 3, 2); way(r.m00(), r.m01(), r.m02(), 5, 4);
        long p = full.orbit$take(n * 4), g = bare == null ? 0 : bare.orbit$take(n * 4);
        Flat f = flat(quads); boolean plain = f.plain; float[] c = f.corner; long[] uvs = f.uv; long white = 0xFFFFFFFFL << 32, tail0 = overlay & 0xFFFFFFFFL | (long) light << 32;
        for (int i = 0; i < n; i++) {
            int t = f.tint[i], glow = f.glow[i]; long col = white, tail = glow == 0 ? tail0 : overlay & 0xFFFFFFFFL | (long) class_765.method_62228(light, glow) << 32;
            if (t >= 0 && t < tints.length) { int argb = tints[t]; plain &= argb >>> 24 == 255; col = (long) (argb & 0xFF00FF00 | (argb & 0xFF) << 16 | argb >> 16 & 0xFF) << 32; }
            int d = dir[f.way[i]];
            for (int v = 0; v < 4; v++) {
                int k = i * 12 + v * 3; float x = c[k], y = c[k + 1], z = c[k + 2];
                long xy = Float.floatToRawIntBits(a0 * x + a3 * y + a6 * z + a9) & 0xFFFFFFFFL | (long) Float.floatToRawIntBits(a1 * x + a4 * y + a7 * z + aa) << 32;
                int zz = Float.floatToRawIntBits(a2 * x + a5 * y + a8 * z + ab);
                long uv = uvs[i * 4 + v];
                MemoryUtil.memPutLong(p, xy); MemoryUtil.memPutLong(p + 8, zz & 0xFFFFFFFFL | col); MemoryUtil.memPutLong(p + 16, uv); MemoryUtil.memPutLong(p + 24, tail); MemoryUtil.memPutInt(p + 32, d); p += 36;
                if (g != 0) { MemoryUtil.memPutLong(g, xy); MemoryUtil.memPutInt(g + 8, zz); MemoryUtil.memPutLong(g + 12, uv); g += 20; }
            }
        }
        if (plain) full.orbit$plain(n * 4);
        return true;
    }
    private static void way(float x, float y, float z, int plus, int minus) {
        float l = 127f / (float) Math.sqrt(x * x + y * y + z * z); int ix = (int) (x * l), iy = (int) (y * l), iz = (int) (z * l);
        dir[plus] = ix & 255 | (iy & 255) << 8 | (iz & 255) << 16; dir[minus] = -ix & 255 | (-iy & 255) << 8 | (-iz & 255) << 16;
    }
}
