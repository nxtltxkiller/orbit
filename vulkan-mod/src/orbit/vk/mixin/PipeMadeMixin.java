package orbit.vk.mixin;

import java.nio.LongBuffer;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import orbit.vk.PipeCache;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = GraphicsPipeline.class, remap = false)
abstract class PipeMadeMixin {
    @Redirect(method = "createGraphicsPipeline", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkCreateGraphicsPipelines(Lorg/lwjgl/vulkan/VkDevice;JLorg/lwjgl/vulkan/VkGraphicsPipelineCreateInfo$Buffer;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I"))
    private int orbit$make(VkDevice d, long cache, VkGraphicsPipelineCreateInfo.Buffer info, VkAllocationCallbacks a, LongBuffer out) {
        long t = System.nanoTime(); int r = VK10.vkCreateGraphicsPipelines(d, cache, info, a, out); PipeCache.made(System.nanoTime() - t); return r;
    }
}
