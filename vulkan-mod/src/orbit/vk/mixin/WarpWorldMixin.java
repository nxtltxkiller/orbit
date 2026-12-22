package orbit.vk.mixin;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import net.minecraft.class_4184;
import net.minecraft.class_761;
import net.minecraft.class_9779;
import net.minecraft.class_9922;
import orbit.vk.Warp;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The world is drawn; next comes the hand. */
@Mixin(value = class_761.class, priority = 2000)
abstract class WarpWorldMixin {
    @Inject(method = "method_22710", at = @At("RETURN"))
    private void orbit$world(class_9922 a, class_9779 b, boolean c, class_4184 camera, Matrix4f view, Matrix4f projection, Matrix4f culling, GpuBufferSlice fog, Vector4f d, boolean e, CallbackInfo ci) { orbit.vk.GpuTime.mark("rest of the world"); Warp.world(camera, projection); orbit.vk.GpuTime.mark("copy 1"); }
}
