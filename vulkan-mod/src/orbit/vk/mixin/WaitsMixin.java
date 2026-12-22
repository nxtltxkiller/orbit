package orbit.vk.mixin;

import orbit.vk.Hand;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkQueue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** A wait for a fence first waits until its submit has been handed over. */
@Mixin(value = net.vulkanmod.vulkan.texture.ImageUtil.class, remap = false)
abstract class WaitsMixin {
    @Redirect(method = { "downloadTexture", "copyImageToBuffer", "generateMipmaps" }, at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkWaitForFences(Lorg/lwjgl/vulkan/VkDevice;JZJ)I"))
    private static int orbit$wait(VkDevice d, long fence, boolean all, long timeout) { return Hand.waitFence(d, fence, all, timeout); }
}
