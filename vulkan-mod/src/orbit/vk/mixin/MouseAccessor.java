package orbit.vk.mixin;

import net.minecraft.class_312;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** What the mouse moved since the camera was last turned. */
@Mixin(class_312.class)
public interface MouseAccessor {
    @Accessor("field_1789") double orbit$dx();
    @Accessor("field_1787") double orbit$dy();
    @Accessor("field_1783") void orbit$grab(boolean yes);   // test only
}
