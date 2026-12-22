package orbit.crowd.mixin;

import net.minecraft.class_9799;
import net.minecraft.class_9801;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(class_9801.class)
public interface MeshAccessor {
    @Accessor("field_52094") void orbit$order(class_9799.class_9800 indices);
}
