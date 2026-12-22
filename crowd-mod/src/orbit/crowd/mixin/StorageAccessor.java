package orbit.crowd.mixin;

import java.util.List;
import net.minecraft.class_11661;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.class_11683$class_12048")
public interface StorageAccessor { @Accessor("field_62983") List<class_11661.class_11744<?>> orbit$seeThrough(); }
