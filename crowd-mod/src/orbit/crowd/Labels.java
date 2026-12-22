package orbit.crowd;

import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.class_1921;
import net.minecraft.class_2561;
import net.minecraft.class_290;
import net.minecraft.class_310;
import net.minecraft.class_327;
import net.minecraft.class_4588;
import net.minecraft.class_5348;
import net.minecraft.class_4597;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Name tags. Every tag's text was split, measured and laid out letter by letter twice a frame. Here the finished letters of
 * a text are kept for a second and only moved to where the tag is now. A text that is a new object is a new text.
 */
public final class Labels {
    private Labels() {}
    private static final boolean OFF = Crowd.off("text"), AB = Crowd.flipped("text");
    private static final long LIFE = 1_000_000_000L;

    /** The letters of one kind (one font picture, or the box behind them): 4 corners each, before they are placed. */
    private static final class Tape implements class_4588 {
        final class_1921 type; final boolean letters; float[] at = new float[5 * 64]; int[] look = new int[2 * 64]; int n = -1;   // x y z u v | colour light
        Tape(class_1921 type, boolean letters) { this.type = type; this.letters = letters; }
        @Override public class_4588 method_22912(float x, float y, float z) {
            if (++n * 5 == at.length) { at = java.util.Arrays.copyOf(at, at.length * 2); look = java.util.Arrays.copyOf(look, look.length * 2); }
            at[n * 5] = x; at[n * 5 + 1] = y; at[n * 5 + 2] = z; return this;
        }
        @Override public class_4588 method_1336(int r, int g, int b, int a) { look[n * 2] = (a & 255) << 24 | (b & 255) << 16 | (g & 255) << 8 | r & 255; return this; }
        @Override public class_4588 method_39415(int c) { look[n * 2] = c & 0xFF00FF00 | (c & 255) << 16 | c >> 16 & 255; return this; }
        @Override public class_4588 method_22913(float u, float v) { at[n * 5 + 3] = u; at[n * 5 + 4] = v; return this; }
        @Override public class_4588 method_60796(int u, int v) { return this; }
        @Override public class_4588 method_22921(int u, int v) { look[n * 2 + 1] = u & 0xFFFF | v << 16; return this; }
        @Override public class_4588 method_22914(float x, float y, float z) { return this; }
        @Override public class_4588 method_75298(float w) { return this; }
    }
    private static final class Text { float x, y; int color, back, light; boolean shadow; Object mode; Tape[] tapes; long born, used; }

    private static final Map<class_2561, List<Text>> known = new IdentityHashMap<>();
    private static final Matrix4f plain = new Matrix4f();
    private static boolean busy; private static long cleaned; private static int stagger;

    /** class_327.drawInBatch of a text in the world: true = drawn. */
    public static boolean draw(class_327 font, class_2561 what, float x, float y, int color, boolean shadow, Matrix4f m, class_4597 to, class_327.class_6415 mode, int back, int light) {
        if (OFF || busy || AB && !Crowd.on() || to.getClass() != class_4597.class_4598.class || m.m03() != 0 || m.m13() != 0 || m.m23() != 0 || m.m33() != 1) return false;
        long t = System.nanoTime();
        if (class_310.method_1551().method_18506() != null) { known.clear(); return false; }   // fonts may be loaded anew
        if (t - cleaned > 2 * LIFE) { cleaned = t; known.values().removeIf(l -> { l.removeIf(e -> t - e.used > 2 * LIFE); return l.isEmpty(); }); }
        List<Text> l = known.computeIfAbsent(what, k -> new ArrayList<>(2)); Text e = null;
        for (int i = 0; i < l.size() && e == null; i++) { Text o = l.get(i); if (o.color == color && o.light == light && o.back == back && o.mode == mode && o.x == x && o.y == y && o.shadow == shadow) e = o; }
        if (e != null && t - e.born > LIFE) { l.remove(e); e = null; }
        if (e == null) {
            e = new Text(); e.x = x; e.y = y; e.color = color; e.shadow = shadow; e.mode = mode; e.back = back; e.light = light; e.born = t - (stagger++ & 15) * (LIFE / 64);
            e.tapes = record(font, what, e, mode); l.add(e);
        }
        e.used = t;
        if (e.tapes == null) return false;
        for (Tape p : e.tapes) if (!(to.method_73477(p.type) instanceof Sink s) || s.orbit$kind() != (p.letters ? 3 : 4)) return false; else place(p, m, s);
        return true;
    }
    private static final Object[] text = new Object[1024]; private static final int[] wide = new int[1024]; private static final long[] measured = new long[1024];
    /** font.width(text), measured once a second. */
    public static int width(class_327 font, class_5348 what) {
        if (OFF || AB && !Crowd.on()) return font.method_27525(what);
        int h = System.identityHashCode(what) & 1023; long t = System.nanoTime();
        if (text[h] == what && t - measured[h] < LIFE && class_310.method_1551().method_18506() == null) return wide[h];
        text[h] = what; measured[h] = t;
        return wide[h] = font.method_27525(what);
    }
    /** null: letters that change by themselves, or a kind that is not known here. */
    private static Tape[] record(class_327 font, class_2561 what, Text e, class_327.class_6415 mode) {
        if (!what.method_30937().accept((i, style, c) -> !style.method_10987())) return null;
        Map<class_1921, Tape> tapes = new LinkedHashMap<>(); boolean[] odd = new boolean[1];
        busy = true;
        try {
            font.method_27522(what, e.x, e.y, e.color, e.shadow, plain, type -> tapes.computeIfAbsent(type, k -> {
                VertexFormat f = k.method_23031(); boolean letters = f == class_290.field_20888;
                if (k.method_23033() != VertexFormat.class_5596.field_27382 || !letters && f != class_290.field_21468) odd[0] = true;
                return new Tape(k, letters);
            }), mode, e.back, e.light);
        } finally { busy = false; }
        return odd[0] ? null : tapes.values().toArray(new Tape[0]);
    }
    private static void place(Tape p, Matrix4f m, Sink s) {
        int n = p.n + 1; if (n <= 0) return;
        float a0 = m.m00(), a1 = m.m01(), a2 = m.m02(), a3 = m.m10(), a4 = m.m11(), a5 = m.m12(), a6 = m.m20(), a7 = m.m21(), a8 = m.m22(), a9 = m.m30(), aa = m.m31(), ab = m.m32();
        float[] v = p.at; int[] c = p.look; long o = s.orbit$take(n);
        for (int i = 0, k = 0; i < n; i++, k += 5) {
            float x = v[k], y = v[k + 1], z = v[k + 2];
            MemoryUtil.memPutLong(o, Boxes.pair(a0 * x + a3 * y + a6 * z + a9, a1 * x + a4 * y + a7 * z + aa));
            MemoryUtil.memPutLong(o + 8, Float.floatToRawIntBits(a2 * x + a5 * y + a8 * z + ab) & 0xFFFFFFFFL | (long) c[i * 2] << 32);
            if (p.letters) { MemoryUtil.memPutLong(o + 16, Boxes.pair(v[k + 3], v[k + 4])); MemoryUtil.memPutInt(o + 24, c[i * 2 + 1]); o += 28; }
            else { MemoryUtil.memPutInt(o + 16, c[i * 2 + 1]); o += 20; }
        }
    }
}
