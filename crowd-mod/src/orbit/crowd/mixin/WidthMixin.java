package orbit.crowd.mixin;

import net.minecraft.class_327;
import net.minecraft.class_5348;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** How wide a name tag is (Labels). */
@Mixin(targets = "net.minecraft.class_11689$class_12050")
abstract class WidthMixin {
    @Redirect(method = "method_74829", at = @At(value = "INVOKE", target = "Lnet/minecraft/class_327;method_27525(Lnet/minecraft/class_5348;)I"))
    private int orbit$width(class_327 font, class_5348 text) { return orbit.crowd.Labels.width(font, text); }
}
