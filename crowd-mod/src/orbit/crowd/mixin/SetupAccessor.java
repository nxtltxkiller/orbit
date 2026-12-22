package orbit.crowd.mixin;

import java.util.Map;
import net.minecraft.class_12247;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(class_12247.class)
public interface SetupAccessor { @Accessor("field_63987") Map<String, ?> orbit$pictures(); }
