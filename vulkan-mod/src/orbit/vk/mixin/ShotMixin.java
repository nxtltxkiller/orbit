package orbit.vk.mixin;

import java.util.function.Consumer;
import net.minecraft.class_1011;
import net.minecraft.class_276;
import net.vulkanmod.vulkan.util.ScreenshotUtil;
import orbit.vk.Shot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ScreenshotUtil.class, remap = false)
abstract class ShotMixin {
    @Inject(method = "takeScreenshot", at = @At("HEAD"), cancellable = true)
    private static void orbit$shot(class_276 target, int size, Consumer<class_1011> consumer, CallbackInfo ci) { if (size == 1 && Shot.take(target, consumer)) ci.cancel(); }
}
