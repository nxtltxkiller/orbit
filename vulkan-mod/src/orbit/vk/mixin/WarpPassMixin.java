package orbit.vk.mixin;

import net.vulkanmod.vulkan.pass.DefaultMainPass;
import orbit.vk.GpuTime;
import orbit.vk.Hand;
import orbit.vk.Warp;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The frame is complete, and about to be made ready for the screen. */
@Mixin(value = DefaultMainPass.class, remap = false)
abstract class WarpPassMixin {
    @Inject(method = "end", at = @At(value = "INVOKE", target = "Lnet/vulkanmod/vulkan/Renderer;endRenderPass(Lorg/lwjgl/vulkan/VkCommandBuffer;)V", shift = At.Shift.AFTER))
    private void orbit$frame(VkCommandBuffer cb, CallbackInfo ci) { GpuTime.mark("hand and HUD"); Warp.frame(cb); GpuTime.mark("copy 2"); }
    /** Not for the window (Screen): to be copied. */
    @ModifyArg(method = "end", at = @At(value = "INVOKE", target = "Lnet/vulkanmod/vulkan/texture/VulkanImage;transitionImageLayout(Lorg/lwjgl/system/MemoryStack;Lorg/lwjgl/vulkan/VkCommandBuffer;I)V"), index = 2)
    private int orbit$layout(int window) { return Hand.OFF ? window : org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL; }
    @Inject(method = "begin", at = @At("HEAD"))
    private void orbit$begin(VkCommandBuffer cb, org.lwjgl.system.MemoryStack s, CallbackInfo ci) { if (GpuTime.ON) GpuTime.begin(cb); }
}
