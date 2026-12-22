package orbit.vk.mixin;

import net.vulkanmod.vulkan.queue.CommandPool;
import orbit.vk.Hand;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = CommandPool.CommandBuffer.class, remap = false)
abstract class CommandBufferMixin {
    @Redirect(method = "submitCommands", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkQueueSubmit(Lorg/lwjgl/vulkan/VkQueue;Lorg/lwjgl/vulkan/VkSubmitInfo;J)I"))
    private int orbit$submit(VkQueue q, VkSubmitInfo s, long fence) { return Hand.submit(q, s, fence); }
}
