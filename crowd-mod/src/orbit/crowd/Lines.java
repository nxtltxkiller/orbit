package orbit.crowd;

import java.util.List;
import net.minecraft.class_12075;
import net.minecraft.class_243;
import net.minecraft.class_4587;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/** Hitboxes and other lines in the world: the same vertices as Minecraft's, without its per-vertex calls (they were the busiest code of a fight). */
public final class Lines {
    private Lines() {}
    static final boolean AB = Crowd.flipped("lines"), OFF = Crowd.off("lines") || Crowd.SODIUM;   // with Sodium it was 4% slower, twice
    /** A line as Minecraft keeps it (LineMixin). */
    public interface Line { class_243 orbit$from(); class_243 orbit$to(); int orbit$color(); float orbit$width(); }

    /** to: the buffer of the lines (24 bytes: position, colour, direction, width). False: Minecraft draws them. */
    public static boolean draw(List<?> lines, class_4587 stack, Object to, class_12075 camera, Matrix4f view) {
        if (OFF || AB && !Crowd.on() || !(to instanceof Sink sink) || sink.orbit$kind() != 5) return false;
        if (lines.isEmpty()) return true;
        if ((stack.method_23760().method_23761().properties() & Matrix4f.PROPERTY_IDENTITY) == 0) return false;
        float zx = view.m02(), zy = view.m12(), zz = view.m22(), zw = view.m32();
        class_243 eye = camera.field_63078; double ex = eye.field_1352, ey = eye.field_1351, ez = eye.field_1350;
        for (int i = 0, n = lines.size(); i < n; i++) {
            Line l = (Line) lines.get(i); class_243 a = l.orbit$from(), b = l.orbit$to();
            float ax = (float) (a.field_1352 - ex), ay = (float) (a.field_1351 - ey), az = (float) (a.field_1350 - ez), bx = (float) (b.field_1352 - ex), by = (float) (b.field_1351 - ey), bz = (float) (b.field_1350 - ez);
            float da = zx * ax + zy * ay + zz * az + zw, db = zx * bx + zy * by + zz * bz + zw;
            boolean ha = da > -0.05f, hb = db > -0.05f;   // behind the eye
            if (ha && hb) continue;
            if (ha || hb) {   // half behind: cut where it leaves the picture
                float g = db - da;
                if (Math.abs(g) < 1e-9f) continue;
                float t = Math.max(0, Math.min(1, (-0.05f - da) / g)), cx = ax + (bx - ax) * t, cy = ay + (by - ay) * t, cz = az + (bz - az) * t;
                if (ha) { ax = cx; ay = cy; az = cz; } else { bx = cx; by = cy; bz = cz; }
            }
            int c = l.orbit$color(), abgr = c & 0xFF00FF00 | (c & 0xFF) << 16 | c >> 16 & 0xFF, dir = dir(bx - ax) | dir(by - ay) << 8 | dir(bz - az) << 16; float w = l.orbit$width();
            long p = sink.orbit$take(3);   // each end twice; the second copy of the last one is made by the game when the next vertex begins
            put(p, ax, ay, az, abgr, dir, w); put(p + 24, ax, ay, az, abgr, dir, w); put(p + 48, bx, by, bz, abgr, dir, w);
        }
        return true;
    }
    private static int dir(float f) { return (int) (Math.max(-1f, Math.min(1f, f)) * 127f) & 0xFF; }
    private static void put(long p, float x, float y, float z, int color, int dir, float w) {
        MemoryUtil.memPutFloat(p, x); MemoryUtil.memPutFloat(p + 4, y); MemoryUtil.memPutFloat(p + 8, z);
        MemoryUtil.memPutInt(p + 12, color); MemoryUtil.memPutInt(p + 16, dir); MemoryUtil.memPutFloat(p + 20, w);
    }
}
