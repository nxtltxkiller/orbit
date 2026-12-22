package orbit.vk.mixin;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import net.vulkanmod.vulkan.shader.Pipeline;
import orbit.vk.PipeCache;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPipelineCacheCreateInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = Pipeline.class, remap = false)
abstract class PipeCacheMixin {
    @Redirect(method = "createPipelineCache", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkCreatePipelineCache(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkPipelineCacheCreateInfo;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I"))
    private static int orbit$open(VkDevice d, VkPipelineCacheCreateInfo info, VkAllocationCallbacks a, LongBuffer out) {
        ByteBuffer b = PipeCache.read(info);
        int r = VK10.vkCreatePipelineCache(d, info, a, out);
        if (r != 0 && b != null) { info.pInitialData(null); r = VK10.vkCreatePipelineCache(d, info, a, out); }   // the driver does not want it: start empty
        PipeCache.opened(b, r == 0 ? out.get(0) : 0);
        return r;
    }
    @Redirect(method = "destroyPipelineCache", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkDestroyPipelineCache(Lorg/lwjgl/vulkan/VkDevice;JLorg/lwjgl/vulkan/VkAllocationCallbacks;)V"))
    private static void orbit$close(VkDevice d, long cache, VkAllocationCallbacks a) { PipeCache.closing(); VK10.vkDestroyPipelineCache(d, cache, a); }
}
