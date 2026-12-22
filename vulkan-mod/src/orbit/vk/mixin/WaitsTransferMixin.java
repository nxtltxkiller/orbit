package orbit.vk.mixin;

import orbit.vk.Hand;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkQueue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = net.vulkanmod.vulkan.queue.TransferQueue.class, remap = false)
abstract class WaitsTransferMixin {
    @Redirect(method = "uploadBufferImmediate", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkWaitForFences(Lorg/lwjgl/vulkan/VkDevice;JZJ)I"))
    private int orbit$wait(VkDevice d, long fence, boolean all, long timeout) { return Hand.waitFence(d, fence, all, timeout); }
}
