package orbit.vk.mixin;

import net.minecraft.class_310;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(class_310.class)
public interface GameAccessor {
    @Accessor("field_1695") void orbit$active(boolean yes);   // test only
}
