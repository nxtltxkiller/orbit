package orbit.vk.mixin;

import java.nio.IntBuffer;
import java.util.ArrayList;
import net.vulkanmod.config.Config;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.framebuffer.SwapChain;
import net.vulkanmod.vulkan.shader.Pipeline;
import orbit.vk.Hand;
import orbit.vk.Warp;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Renderer.class, remap = false)
abstract class RendererMixin implements Warp.Bound {
    @Shadow private SwapChain swapChain;
    @Shadow private Pipeline boundPipeline;
    @Shadow private long boundPipelineHandle;
    @Override public void orbit$unbind() { this.boundPipeline = null; this.boundPipelineHandle = 0; }

    /** Three frames on their way instead of two: the card then never waits for the next one (+20% standing still). */
    @Redirect(method = { "<init>", "recreateSwapChain" }, at = @At(value = "FIELD", target = "Lnet/vulkanmod/config/Config;frameQueueSize:I", opcode = 180))
    private int orbit$queue(Config c) { return Hand.OFF ? c.frameQueueSize : Math.max(3, c.frameQueueSize); }
    /** ... as long as they are short. Over 1.5 ms a frame waiting in line would be felt: then it is two, as VulkanMod has it. */
    @Redirect(method = "beginFrame", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkWaitForFences(Lorg/lwjgl/vulkan/VkDevice;JZJ)I"))
    private int orbit$wait(VkDevice d, long fence, boolean all, long timeout) {
        int r = Hand.waitFence(d, fence, all, timeout);
        if (this.framesNum > 2 && Hand.slow()) Hand.waitFence(d, this.inFlightFences.get((currentFrame + 1) % this.framesNum), all, timeout);
        return r;
    }
    @Shadow private ArrayList<Long> inFlightFences;
    @Shadow private int framesNum;
    @Shadow private static int currentFrame;

    @Redirect(method = { "flushCmds", "waitForSwapChain" }, at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkWaitForFences(Lorg/lwjgl/vulkan/VkDevice;JZJ)I"))
    private int orbit$waitNow(VkDevice d, long fence, boolean all, long timeout) { return Hand.waitFence(d, fence, all, timeout); }

    @Redirect(method = "submitFrame", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkQueueSubmit(Lorg/lwjgl/vulkan/VkQueue;Lorg/lwjgl/vulkan/VkSubmitInfo;J)I"))
    private int orbit$frame(VkQueue q, VkSubmitInfo s, long fence) { return Hand.OFF ? Hand.submit(q, s, fence) : Hand.frame(q, s, fence); }

    @Redirect(method = "flushCmds", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK10;vkQueueSubmit(Lorg/lwjgl/vulkan/VkQueue;Lorg/lwjgl/vulkan/VkSubmitInfo;J)I"))
    private int orbit$submit(VkQueue q, VkSubmitInfo s, long fence) { return Hand.submit(q, s, fence); }

    @Redirect(method = "submitFrame", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkQueuePresentKHR(Lorg/lwjgl/vulkan/VkQueue;Lorg/lwjgl/vulkan/VkPresentInfoKHR;)I"))
    private int orbit$present(VkQueue q, VkPresentInfoKHR p) { return Hand.OFF ? KHRSwapchain.vkQueuePresentKHR(q, p) : Hand.show(); }

    @Redirect(method = "beginFrame", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkAcquireNextImageKHR(Lorg/lwjgl/vulkan/VkDevice;JJJJLjava/nio/IntBuffer;)I"))
    private int orbit$acquire(VkDevice d, long chain, long timeout, long semaphore, long fence, IntBuffer index) {
        if (Hand.OFF) return KHRSwapchain.vkAcquireNextImageKHR(d, chain, timeout, semaphore, fence, index);
        Hand.vsync = this.swapChain.isVsync();
        return Hand.next(index);
    }

    @Shadow private static boolean swapChainUpdate;
    /**
     * When a server moves the player, Minecraft shows a whole frame in the middle of another one (setScreenAndShow). The
     * outer frame then goes on by beginning a new one here, in the middle of drawing, with the window's pictures already in
     * hand. If the window had just been minimised, VulkanMod took them down at that moment and the game crashed
     * (NullPointerException: getDepthAttachment() is null). The window is rebuilt between two frames only.
     */
    @Redirect(method = "beginRenderPass(Lnet/vulkanmod/vulkan/framebuffer/RenderPass;Lnet/vulkanmod/vulkan/framebuffer/Framebuffer;)Z", at = @At(value = "INVOKE", target = "Lnet/vulkanmod/vulkan/Renderer;beginFrame()V"))
    private void orbit$within(Renderer r) {
        boolean later = swapChainUpdate; swapChainUpdate = false;
        r.beginFrame();
        swapChainUpdate |= later;
    }

    @Inject(method = "recreateSwapChain", at = @At("HEAD"))
    private void orbit$drain(CallbackInfo ci) { Hand.drain(); }
}
