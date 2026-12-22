package orbit.vk.mixin;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import net.vulkanmod.vulkan.framebuffer.SwapChain;
import net.vulkanmod.vulkan.queue.Queue;
import orbit.vk.Hand;
import orbit.vk.Screen;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkExtent2D;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** VulkanMod draws into pictures of our own; the window's go to the hand-off thread (Screen). */
@Mixin(value = SwapChain.class, remap = false)
abstract class SwapChainMixin {
    @Shadow private boolean vsync;
    @Shadow private VkExtent2D extent2D;
    @Redirect(method = "createSwapChain", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkGetSwapchainImagesKHR(Lorg/lwjgl/vulkan/VkDevice;JLjava/nio/IntBuffer;Ljava/nio/LongBuffer;)I"))
    private int orbit$images(VkDevice d, long chain, IntBuffer n, LongBuffer out) {
        if (Hand.OFF) return KHRSwapchain.vkGetSwapchainImagesKHR(d, chain, n, out);
        if (out != null) Hand.rebuilt();
        return Screen.images(d, chain, n, out, ((SwapChain) (Object) this).getFormat(), this.extent2D.width(), this.extent2D.height());
    }
    /** Without VSync two more: Windows may hold some while the next is already being shown. */
    @ModifyArg(method = "createSwapChain", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;minImageCount(I)Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;"))
    private int orbit$count(int n) { return this.vsync || Hand.OFF ? n : n + 2; }
    @ModifyArg(method = "createSwapChain", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;imageUsage(I)Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;"))
    private int orbit$usage(int u) { return u | VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT | (Screen.CHECK ? VK10.VK_IMAGE_USAGE_TRANSFER_SRC_BIT : 0); }

    /** Two queues use the window's pictures (Screen.second): one draws into them, one shows them. */
    @Redirect(method = "createSwapChain", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;imageSharingMode(I)Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;"))
    private VkSwapchainCreateInfoKHR orbit$share(VkSwapchainCreateInfoKHR info, int mode) {
        if (!Screen.second()) return info.imageSharingMode(mode);
        var f = Queue.getQueueFamilies();
        if (orbit$families == null) orbit$families = org.lwjgl.system.MemoryUtil.memAllocInt(2);
        return info.imageSharingMode(VK10.VK_SHARING_MODE_CONCURRENT).pQueueFamilyIndices(orbit$families.put(0, f.graphicsFamily).put(1, f.computeFamily));
    }
    @Unique private static IntBuffer orbit$families;

    @Inject(method = "cleanUp", at = @At("HEAD"))
    private void orbit$close(CallbackInfo ci) { if (!Hand.OFF) Screen.close(); }
}
