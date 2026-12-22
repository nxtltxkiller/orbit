package orbit.vk.mixin;

import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.class_276;
import net.vulkanmod.render.engine.VkCommandEncoder;
import net.vulkanmod.vulkan.Renderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * "Is this the screen?" VulkanMod asked Minecraft's main render target, but mods that cache the HUD (Gnetum) put their own
 * one there while they draw: the HUD then went to the screen in pieces instead of into the cache, and was gone. The
 * screen is whatever the main pass draws to.
 */
@Mixin(value = VkCommandEncoder.class, remap = false)
abstract class EncoderMixin {
    @Redirect(method = { "createRenderPass(Ljava/util/function/Supplier;Lcom/mojang/blaze3d/textures/GpuTextureView;Ljava/util/OptionalInt;Lcom/mojang/blaze3d/textures/GpuTextureView;Ljava/util/OptionalDouble;)Lcom/mojang/blaze3d/systems/RenderPass;",
            "clearColorTexture", "clearColorAndDepthTextures(Lcom/mojang/blaze3d/textures/GpuTexture;ILcom/mojang/blaze3d/textures/GpuTexture;D)V" },
            at = @At(value = "INVOKE", target = "Lnet/minecraft/class_276;method_30277()Lcom/mojang/blaze3d/textures/GpuTexture;"))
    private GpuTexture orbit$screen(class_276 main) { return Renderer.getInstance().getMainPass().getColorAttachment(); }
}
