package orbit.vk.mixin;

import net.vulkanmod.render.chunk.WorldRenderer;
import net.vulkanmod.render.vertex.TerrainRenderType;
import orbit.vk.GpuTime;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Bench only (GpuTime). */
@Mixin(value = WorldRenderer.class, remap = false)
abstract class TerrainTimeMixin {
    @Inject(method = "renderSectionLayer", at = @At("HEAD")) private void orbit$before(TerrainRenderType t, double x, double y, double z, Matrix4f m, Matrix4f p, CallbackInfo ci) { if (GpuTime.ON) GpuTime.mark("before " + t); }
    @Inject(method = "renderSectionLayer", at = @At("RETURN")) private void orbit$after(TerrainRenderType t, double x, double y, double z, Matrix4f m, Matrix4f p, CallbackInfo ci) { if (GpuTime.ON) GpuTime.mark("terrain " + t); }
}
