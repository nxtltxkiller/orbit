package orbit.crowd;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.class_1921;
import net.minecraft.class_8251;
import net.minecraft.class_9799;
import net.minecraft.class_9801;
import org.lwjgl.system.MemoryUtil;

/**
 * See-through faces are drawn far to near. Minecraft copied every face's middle into new arrays and sorted numbers through
 * a comparison method; one long per face (distance in front, number behind) sorted as plain numbers gives the same order.
 */
public final class Sort {
    private Sort() {}
    private static final boolean OFF = Crowd.off("sort"), AB = Crowd.flipped("sort");
    private static long[] keys = new long[1024];
    /** Nothing half see-through in it: any order looks the same. */
    public static boolean plain(class_9801 mesh, class_1921 type, Object from) {
        return !OFF && !(AB && !Crowd.on()) && (type == Skins.type || from instanceof Sink s && s.orbit$plain() == mesh.method_60822().comp_750());
    }
    /** The index buffer, or null: leave it to Minecraft. */
    public static class_9799.class_9800 quads(class_9801 mesh, class_9799 into, class_8251 by) {
        var d = mesh.method_60822();
        if (OFF || AB && !Crowd.on() || by != class_8251.field_43360 || d.comp_752() != VertexFormat.class_5596.field_27382) return null;
        int n = d.comp_750() / 4, size = d.comp_749().getVertexSize(), pos = d.comp_749().getOffset(VertexFormatElement.POSITION);
        if (pos < 0) return null;
        if (keys.length < n) keys = new long[n * 2];
        long[] k = keys; long a = MemoryUtil.memAddress(mesh.method_60818()) + pos, b = a + size * 2L;
        for (int i = 0; i < n; i++, a += size * 4L, b += size * 4L) {
            float x = (MemoryUtil.memGetFloat(a) + MemoryUtil.memGetFloat(b)) / 2f, y = (MemoryUtil.memGetFloat(a + 4) + MemoryUtil.memGetFloat(b + 4)) / 2f, z = (MemoryUtil.memGetFloat(a + 8) + MemoryUtil.memGetFloat(b + 8)) / 2f;
            k[i] = (long) (0x7FFFFFFF - Float.floatToRawIntBits(x * x + y * y + z * z)) << 32 | i;
        }
        java.util.Arrays.sort(k, 0, n);
        boolean small = d.comp_753() == VertexFormat.class_5595.field_27372;
        long p = into.method_60808(n * (small ? 12 : 24));   // may move the memory: the faces are not read after this
        for (int i = 0; i < n; i++) {
            int v = (int) k[i] * 4;
            if (small) { MemoryUtil.memPutLong(p, v | (v + 1L) << 16 | (v + 2L) << 32 | (v + 2L) << 48); MemoryUtil.memPutInt(p + 8, v + 3 | v << 16); p += 12; }
            else { MemoryUtil.memPutLong(p, v | (v + 1L) << 32); MemoryUtil.memPutLong(p + 8, v + 2 | (v + 2L) << 32); MemoryUtil.memPutLong(p + 16, v + 3 | (long) v << 32); p += 24; }
        }
        return into.method_60807();
    }
}
