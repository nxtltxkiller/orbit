package orbit.crowd.mixin;

import net.minecraft.class_2561;
import net.minecraft.class_327;
import net.minecraft.class_4597;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Texts in the world drawn by Labels. */
@Mixin(class_327.class)
abstract class LabelsMixin {
    @Inject(method = "method_27522", at = @At("HEAD"), cancellable = true)
    private void orbit$draw(class_2561 text, float x, float y, int color, boolean shadow, Matrix4f m, class_4597 to, class_327.class_6415 mode, int back, int light, CallbackInfo ci) {
        if (orbit.crowd.Labels.draw((class_327) (Object) this, text, x, y, color, shadow, m, to, mode, back, light)) ci.cancel();
    }
}
