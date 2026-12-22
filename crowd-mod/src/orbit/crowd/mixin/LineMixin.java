package orbit.crowd.mixin;

import net.minecraft.class_243;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** One line, readable from outside its package (Lines). */
@Mixin(targets = "net.minecraft.class_12160$class_12161")
abstract class LineMixin implements orbit.crowd.Lines.Line {
    @Shadow @Final private class_243 comp_5070;
    @Shadow @Final private class_243 comp_5071;
    @Shadow @Final private int comp_5072;
    @Shadow @Final private float comp_5073;
    @Override public class_243 orbit$from() { return comp_5070; }
    @Override public class_243 orbit$to() { return comp_5071; }
    @Override public int orbit$color() { return comp_5072; }
    @Override public float orbit$width() { return comp_5073; }
}
