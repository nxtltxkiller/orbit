package orbit.vk.mixin;

import orbit.vk.Hand;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkQueue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = net.vulkanmod.vulkan.queue.Queue.class, remap = false)
abstract class WaitsQueueMixin {
    @Redirect(method = "waitIdle", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkQueueWaitIdle(Lorg/lwjgl/vulkan/VkQueue;)I"))
    private int orbit$idle(VkQueue q) { Hand.drain(); return org.lwjgl.vulkan.VK10.vkQueueWaitIdle(q); }
}
