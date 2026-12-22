package orbit.crowd.mixin;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.class_287;
import net.minecraft.class_290;
import net.minecraft.class_9799;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Room for many vertices at once (Boxes). */
@Mixin(class_287.class)
abstract class SinkMixin implements orbit.crowd.Sink {
    @Shadow @Final private class_9799 field_52071;
    @Shadow private long field_52072;
    @Shadow private int field_1554;
    @Shadow @Final private VertexFormat field_1565;
    @Shadow @Final private VertexFormat.class_5596 field_52073;
    @Shadow @Final private int field_52074;
    @Shadow protected abstract void method_60802();
    @Shadow protected abstract void method_60806();
    @org.spongepowered.asm.mixin.Unique private int orbit$plain;
    @Override public void orbit$plain(int n) { orbit$plain += n; }
    @Override public int orbit$plain() { return orbit$plain; }
    @Override public int orbit$kind() { return field_52073 == VertexFormat.class_5596.field_27377 && field_1565 == class_290.field_63455 && field_52074 == 24 ? 5 : field_52073 != VertexFormat.class_5596.field_27382 ? 0 : field_1565 == class_290.field_1580 ? 1 : field_1565 == class_290.field_1585 ? 2 : field_1565 == class_290.field_20888 ? 3 : field_1565 == class_290.field_21468 ? 4 : 0; }
    @Override public long orbit$take(int n) {
        method_60802(); method_60806();
        if (field_1554 + n > 16777215) throw new IllegalStateException("Trying to write too many vertices (>16777215) into BufferBuilder");
        long p = field_52071.method_60808(n * field_52074);
        field_1554 += n; field_52072 = p + (long) (n - 1) * field_52074;
        return p;
    }
}
