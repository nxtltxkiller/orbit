package orbit.vk.mixin;

import orbit.vk.Hand;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkQueue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = net.vulkanmod.vulkan.Synchronization.class, remap = false)
abstract class WaitsSyncMixin {
    @Redirect(method = "waitFence", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkWaitForFences(Lorg/lwjgl/vulkan/VkDevice;JZJ)I"))
    private static int orbit$wait(VkDevice d, long fence, boolean all, long timeout) { return Hand.waitFence(d, fence, all, timeout); }
    @Redirect(method = "waitFences", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkWaitForFences(Lorg/lwjgl/vulkan/VkDevice;Ljava/nio/LongBuffer;ZJ)I"))
    private int orbit$waitAll(VkDevice d, java.nio.LongBuffer f, boolean all, long timeout) { return Hand.waitFences(d, f, all, timeout); }
    @Redirect(method = "checkFenceStatus", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkGetFenceStatus(Lorg/lwjgl/vulkan/VkDevice;J)I"))
    private static int orbit$status(VkDevice d, long fence) { return Hand.status(d, fence); }
}
