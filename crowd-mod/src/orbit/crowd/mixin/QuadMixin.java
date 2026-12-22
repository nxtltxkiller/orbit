package orbit.crowd.mixin;

import net.minecraft.class_777;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** What Items keeps with a baked face. */
@Mixin(class_777.class)
abstract class QuadMixin implements orbit.crowd.Items.Quad {
    @Unique private orbit.crowd.Items.Flat orbit$flat;
    @Override public orbit.crowd.Items.Flat orbit$flat() { return orbit$flat; }
    @Override public void orbit$flat(orbit.crowd.Items.Flat f) { orbit$flat = f; }
    @Unique private byte orbit$plain;   // 1 yes, 2 no
    @Override public boolean orbit$plain() {
        if (orbit$plain == 0) orbit$plain = (byte) (orbit.crowd.Items.plain(((SpriteAccessor) (Object) ((class_777) (Object) this).comp_3724().method_45851()).orbit$picture()) ? 1 : 2);
        return orbit$plain == 1;
    }
}
