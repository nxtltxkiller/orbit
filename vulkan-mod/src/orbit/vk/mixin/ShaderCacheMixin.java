package orbit.vk.mixin;

import net.vulkanmod.vulkan.shader.SPIRVUtils;
import orbit.vk.ShaderCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SPIRVUtils.class, remap = false)
abstract class ShaderCacheMixin {
    @Inject(method = "compileShader", at = @At("HEAD"), cancellable = true)
    private static void orbit$cached(String name, String source, SPIRVUtils.ShaderKind kind, CallbackInfoReturnable<SPIRVUtils.SPIRV> cir) {
        SPIRVUtils.SPIRV s = ShaderCache.get(source, kind);
        if (s != null) cir.setReturnValue(s);
    }
    @Inject(method = "compileShader", at = @At("RETURN"))
    private static void orbit$keep(String name, String source, SPIRVUtils.ShaderKind kind, CallbackInfoReturnable<SPIRVUtils.SPIRV> cir) { ShaderCache.put(source, kind, cir.getReturnValue()); }
}
