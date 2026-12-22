package orbit.crowd.mixin;

import net.minecraft.class_1921;
import net.minecraft.class_9801;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Bench only (Counts). */
@Mixin(class_1921.class)
abstract class CountsMixin {
    @Inject(method = "method_60895", at = @At("HEAD"))
    private void orbit$count(class_9801 mesh, CallbackInfo ci) { if (orbit.crowd.Counts.ON) orbit.crowd.Counts.draw(toString(), mesh.method_60822().comp_750()); }
}
