package orbit.vk.mixin;

import orbit.vk.Bar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = net.vulkanmod.vulkan.Drawer.class, remap = false)
abstract class BarDrawerMixin {
    @Inject(method = "createResources", at = @At("HEAD")) private void orbit$begin(int n, CallbackInfo ci) { Bar.begin(); }
    @Inject(method = "createResources", at = @At("RETURN")) private void orbit$end(int n, CallbackInfo ci) { Bar.end(); }
}
