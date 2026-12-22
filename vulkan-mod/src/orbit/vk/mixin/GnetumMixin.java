package orbit.vk.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import me.decce.gnetum.FramebufferBlitter;
import me.decce.gnetum.Gnetum;
import me.decce.gnetum.mixins.Gui_Graphics_Accessor;
import net.minecraft.class_1041;
import net.minecraft.class_276;
import net.minecraft.class_310;
import net.minecraft.class_332;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Gnetum's cached HUD on screen: a texture drawn with Vulkan has its top row first, OpenGL's is upside down. */
@Pseudo
@Mixin(value = FramebufferBlitter.class, remap = false)
abstract class GnetumMixin {
    @Inject(method = "blit", at = @At("HEAD"), cancellable = true)
    private static void orbit$blit(class_276 source, class_332 ctx, CallbackInfo ci) {
        class_1041 w = class_310.method_1551().method_22683();
        int gw = ctx.method_51421(), gh = ctx.method_51443(), s = w.method_4495();
        // the scaled size is rounded up: the quad may reach past the window, and the texture has to go on with it
        ((Gui_Graphics_Accessor) ctx).invokeInnerBlit(Gnetum.config.fastFboBlit.get() ? FramebufferBlitter.DOWNSCALED_FAST_BLIT : FramebufferBlitter.DOWNSCALED_BLIT,
                source.method_71639(), RenderSystem.getSamplerCache().method_75294(FilterMode.NEAREST), 0, 0, gw, gh,
                0f, (float) (gw * s) / w.method_4489(), 0f, (float) (gh * s) / w.method_4506(), -1);
        ci.cancel();
    }
}
