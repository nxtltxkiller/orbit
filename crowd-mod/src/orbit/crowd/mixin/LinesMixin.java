package orbit.crowd.mixin;

import java.util.List;
import net.minecraft.class_12075;
import net.minecraft.class_12249;
import net.minecraft.class_4587;
import net.minecraft.class_4597;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hitboxes and other lines written by Lines. */
@Mixin(targets = "net.minecraft.class_12160$class_12355")
abstract class LinesMixin {
    @Shadow @Final private boolean comp_5253;
    @Shadow @Final List<?> comp_5254;
    @Inject(method = "method_76664", at = @At("HEAD"), cancellable = true)
    private void orbit$lines(class_4587 stack, class_4597 to, class_12075 camera, Matrix4f view, CallbackInfo ci) {
        if (orbit.crowd.Lines.draw(comp_5254, stack, to.method_73477(comp_5253 ? class_12249.method_76015() : class_12249.method_76668()), camera, view)) ci.cancel();
    }
}
