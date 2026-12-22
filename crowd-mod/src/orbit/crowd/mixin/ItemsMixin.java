package orbit.crowd.mixin;

import java.util.List;
import net.minecraft.class_4587;
import net.minecraft.class_4588;
import net.minecraft.class_777;
import net.minecraft.class_918;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Items drawn by Items. */
@Mixin(class_918.class)
abstract class ItemsMixin {
    @Inject(method = "method_23180", at = @At("HEAD"), cancellable = true)
    private static void orbit$draw(class_4587 stack, class_4588 to, List<class_777> quads, int[] tints, int light, int overlay, CallbackInfo ci) {
        if (orbit.crowd.Items.draw(stack.method_23760(), to, quads, tints, light, overlay)) ci.cancel();
    }
}
