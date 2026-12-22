package orbit.crowd;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.class_1011;
import net.minecraft.class_1043;
import net.minecraft.class_1044;
import net.minecraft.class_10366;
import net.minecraft.class_11661;
import net.minecraft.class_12249;
import net.minecraft.class_1921;
import net.minecraft.class_2960;
import net.minecraft.class_310;
import net.minecraft.class_3879;
import net.minecraft.class_4587;
import net.minecraft.class_4588;
import net.minecraft.class_4597;

/**
 * A crowd in one draw. Every player's skin is its own picture, so 60 players were 60 draws, and each had its faces sorted
 * because a skin could be see-through. Here the skins sit side by side on one sheet. A skin without half see-through
 * pixels needs no sorting at all, its empty faces (most hats and sleeves) are left out, and so are the far sides of boxes
 * without any hole, which the near sides cover. Skins that do have half see-through pixels stay with Minecraft.
 */
public final class Skins {
    private Skins() {}
    private static final boolean OFF = Crowd.off("skins") || Crowd.off("boxes") || Crowd.OWN_PARTS, AB = Crowd.flipped("skins") || Crowd.flipped("boxes");
    private static final int TILE = 66, ROW = 16, SIZE = TILE * ROW, SLOTS = ROW * ROW;   // 64 and a rim of one pixel, so that no neighbour shines through at an edge

    /** One skin and its place on the sheet. */
    static final class Skin {
        class_2960 id; class_1044 texture; Object card; int slot = -1, stamp; long used; boolean never; volatile class_1011 read; volatile boolean reading;
        final long[] any = new long[64], full = new long[64];   // a row of pixels each: not empty / solid
    }
    /** One box in one skin: only the faces with something on them. */
    static final class Look { int stamp; byte[] at, side; long[] uv; boolean closed; }

    private static final Map<class_1921, Skin> skins = new IdentityHashMap<>();
    private static final Skin[] slots = new Skin[SLOTS];
    private static class_1043 sheet; private static class_1011 tile; static class_1921 type;
    private static int stamps, made; private static long cleaned;
    private static final class_4587 stack = new class_4587();
    static Skin now; static boolean world;

    private static class_1921 shimmer;
    /** class_11683.render, before anything else: draws what it can and takes that out of the list of see-through models. The
     *  shimmer of enchanted armour only adds light, so its order does not matter either; left alone it was sorted with the rest. */
    public static void draw(List<class_11661.class_11744<?>> list, class_4597.class_4598 to) {
        if (OFF || AB && !Crowd.on() || list.isEmpty()) return;
        class_310 mc = class_310.method_1551();
        if (mc.method_18506() != null) { if (!skins.isEmpty()) forget(); return; }   // resources are being loaded anew: every picture may change
        long t = System.nanoTime(); made = 0;
        if (t - cleaned > 5_000_000_000L) clean(t);
        world = RenderSystem.getProjectionType() == class_10366.field_54953 && RenderSystem.getModelViewMatrix().m30() == 0 && RenderSystem.getModelViewMatrix().m31() == 0 && RenderSystem.getModelViewMatrix().m32() == 0;
        if (shimmer == null) shimmer = class_12249.method_75989();
        int keep = 0, n = list.size(); class_4588 out = null; boolean shines = false;
        for (int i = 0; i < n; i++) {
            class_11661.class_11744<?> e = list.get(i); class_11661.class_11670<?> m = e.comp_4615(); Skin s = null;
            if (m.comp_4509() >>> 24 == 255 && m.comp_4510() == null && m.comp_4511() == 0 && m.comp_4651() == null) s = skin(mc, e.comp_4616(), t);
            if (s == null) { shines |= e.comp_4616() == shimmer; if (keep != i) list.set(keep, e); keep++; continue; }
            if (out == null) { out = to.method_73477(type); if (!(out instanceof Sink k) || k.orbit$kind() != 1) return; }   // a shader pack writes its own kind of corners: nothing is taken over
            now = s;
            try { model(m, out); } finally { now = null; }
        }
        if (keep < n) list.subList(keep, n).clear();
        if (!shines) return;
        n = keep; keep = 0; out = to.method_73477(shimmer);
        for (int i = 0; i < n; i++) {
            class_11661.class_11744<?> e = list.get(i); class_11661.class_11670<?> m = e.comp_4615();
            if (e.comp_4616() == shimmer && m.comp_4510() == null && m.comp_4511() == 0 && m.comp_4651() == null) model(m, out); else { if (keep != i) list.set(keep, e); keep++; }
        }
        if (keep < n) list.subList(keep, n).clear();
    }
    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static void model(class_11661.class_11670<?> m, class_4588 out) {
        stack.method_22903(); stack.method_23760().method_66521(m.comp_4504());
        class_3879 model = m.comp_4505();
        model.method_2819(m.comp_4506());
        model.method_62100(stack, out, m.comp_4507(), m.comp_4508(), m.comp_4509());
        stack.method_22909();
    }

    /** The skin behind that render type if it is on the sheet, else null. */
    private static Skin skin(class_310 mc, class_1921 of, long t) {
        Skin s = skins.get(of);
        if (s == null) {
            s = new Skin(); s.id = ((TypeInfo) of).orbit$picture(); s.never = s.id == null || class_12249.method_76000(s.id) != of;
            skins.put(of, s);
        }
        if (s.never) return null;
        s.used = t;
        class_1044 now = mc.method_1531().method_4619(s.id); Object card;
        try { card = now.method_68004(); } catch (IllegalStateException notThereYet) { return null; }
        if (s.card == card && s.slot >= 0) return s;   // a reload gives the same texture a new picture on the card
        if (s.card != card) { drop(s); s.texture = now; s.card = card; s.read = null; s.reading = false; }
        if (made >= 4) return null;   // the others next frame: no hitch when a full lobby shows up
        class_1011 img = now instanceof class_1043 d ? d.method_4525() : s.read;
        if (img == null) { if (!(now instanceof class_1043) && !s.reading) read(mc, s); return null; }
        made++;
        if (!place(s, img, t)) return null;
        if (s.read != null) { s.read.close(); s.read = null; }
        return s;
    }
    /** A skin that comes with the game or a pack: read its file, off this thread. */
    private static void read(class_310 mc, Skin s) {
        s.reading = true; class_1044 of = s.texture;
        Thread t = new Thread(() -> {
            try (var in = mc.method_1478().method_14486(s.id).orElseThrow().method_14482()) { class_1011 i = class_1011.method_4309(in); if (s.texture == of) s.read = i; else i.close(); }
            catch (Throwable e) { s.never = true; }
        }, "Orbit skin");
        t.setDaemon(true); t.start();
    }
    private static boolean place(Skin s, class_1011 img, long t) {
        if (img.method_4307() != 64 || img.method_4323() != 64) { s.never = true; return false; }
        for (int y = 0; y < 64; y++) {
            long any = 0, full = 0;
            for (int x = 0; x < 64; x++) { int a = img.method_61940(x, y) >>> 24; if (a == 255) full |= 1L << x; else if (a > 25) { s.never = true; return false; } if (a > 25) any |= 1L << x; }   // under 0.1 the shader leaves a pixel out
            s.any[y] = any; s.full[y] = full;
        }
        int k = -1; long old = Long.MAX_VALUE;
        for (int i = 0; i < SLOTS && k < 0; i++) if (slots[i] == null) k = i;
        if (k < 0) { for (int i = 0; i < SLOTS; i++) if (slots[i].used < old) { old = slots[i].used; k = i; } if (t - old < 2_000_000_000L) return false; drop(slots[k]); }
        if (sheet == null) {
            class_2960 id = class_2960.method_60655("orbit_crowd", "skins");
            sheet = new class_1043("orbit skins", SIZE, SIZE, true); class_310.method_1551().method_1531().method_4616(id, sheet);
            type = class_12249.method_76000(id); tile = new class_1011(TILE, TILE, false);
        }
        for (int y = 0; y < TILE; y++) for (int x = 0; x < TILE; x++) tile.method_61941(x, y, img.method_61940(Math.clamp(x - 1, 0, 63), Math.clamp(y - 1, 0, 63)));
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(sheet.method_68004(), tile, 0, 0, k % ROW * TILE, k / ROW * TILE, TILE, TILE, 0, 0);
        slots[k] = s; s.slot = k; s.stamp = ++stamps;
        return true;
    }
    private static void drop(Skin s) { if (s.slot >= 0) { slots[s.slot] = null; s.slot = -1; } }
    private static void forget() { skins.values().forEach(Skins::drop); skins.clear(); }
    private static void clean(long t) { cleaned = t; skins.values().removeIf(s -> { boolean old = t - s.used > 30_000_000_000L; if (old) { drop(s); if (s.read != null) s.read.close(); } return old; }); }

    static Look look(Boxes.Box b, Skin s) {
        if (b.looks == null) b.looks = new Look[SLOTS];
        Look l = b.looks[s.slot];
        return l != null && l.stamp == s.stamp ? l : (b.looks[s.slot] = make(b, s));
    }
    private static Look make(Boxes.Box b, Skin s) {
        Look l = new Look(); l.stamp = s.stamp;
        int n = b.side.length, k = 0, solid = 0; l.at = new byte[n * 4]; l.uv = new long[n * 4]; l.side = new byte[n];
        float ox = s.slot % ROW * TILE + 1, oy = s.slot / ROW * TILE + 1;
        for (int f = 0; f < n; f++) {
            float u0 = 9, u1 = -9, v0 = 9, v1 = -9;
            for (int c = f * 4; c < f * 4 + 4; c++) { float u = Float.intBitsToFloat((int) b.uv[c]), v = Float.intBitsToFloat((int) (b.uv[c] >> 32)); u0 = Math.min(u0, u); u1 = Math.max(u1, u); v0 = Math.min(v0, v); v1 = Math.max(v1, v); }
            int x0 = (int) Math.floor(u0 * 64 + .01f), x1 = (int) Math.ceil(u1 * 64 - .01f), y0 = (int) Math.floor(v0 * 64 + .01f), y1 = (int) Math.ceil(v1 * 64 - .01f);
            boolean inside = x0 >= 0 && y0 >= 0 && x1 <= 64 && y1 <= 64, any = !inside, full = inside;
            if (inside && x1 > x0) { long m = (x1 - x0 == 64 ? -1L : (1L << x1 - x0) - 1) << x0; for (int y = y0; y < y1; y++) { any |= (s.any[y] & m) != 0; full &= (s.full[y] & m) == m; } }
            if (!any) continue;
            if (full) solid++;
            l.side[k] = b.side[f];
            for (int c = 0; c < 4; c++) { long uv = b.uv[f * 4 + c]; l.at[k * 4 + c] = b.at[f * 4 + c]; l.uv[k * 4 + c] = Boxes.pair((Float.intBitsToFloat((int) uv) * 64 + ox) / SIZE, (Float.intBitsToFloat((int) (uv >> 32)) * 64 + oy) / SIZE); }
            k++;
        }
        l.closed = n == 6 && solid == 6 && b.corner.length == 24 && b.straight;
        l.at = java.util.Arrays.copyOf(l.at, k * 4); l.uv = java.util.Arrays.copyOf(l.uv, k * 4); l.side = java.util.Arrays.copyOf(l.side, k);
        return l;
    }
    /** class_1921, by TypeMixin: its first picture. */
    public interface TypeInfo { class_2960 orbit$picture(); }
}
