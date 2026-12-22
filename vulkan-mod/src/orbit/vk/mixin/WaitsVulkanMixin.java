package orbit.vk.mixin;

import orbit.vk.Hand;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkQueue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = net.vulkanmod.vulkan.Vulkan.class, remap = false)
abstract class WaitsVulkanMixin {
    @Redirect(method = { "waitIdle", "cleanUp" }, at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkDeviceWaitIdle(Lorg/lwjgl/vulkan/VkDevice;)I"))
    private static int orbit$idle(VkDevice d) { Hand.drain(); return org.lwjgl.vulkan.VK10.vkDeviceWaitIdle(d); }
}
