package orbit.vk.mixin;

import orbit.vk.Bar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = net.vulkanmod.render.chunk.WorldRenderer.class, remap = false)
abstract class BarWorldMixin {
    @Inject(method = "allocateIndirectBuffers", at = @At("HEAD")) private void orbit$begin(CallbackInfo ci) { Bar.begin(); }
    @Inject(method = "allocateIndirectBuffers", at = @At("RETURN")) private void orbit$end(CallbackInfo ci) { Bar.end(); }
}
