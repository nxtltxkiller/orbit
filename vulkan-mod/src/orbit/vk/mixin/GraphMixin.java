package orbit.vk.mixin;

import net.vulkanmod.render.chunk.WorldRenderer;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * VulkanMod worked out anew which chunks can be seen on every frame in which the player had moved at all: 20 us of each
 * frame while walking, 200 now and then. What it works out holds for the whole 8-block cube the camera is in (the view is
 * widened until that cube fits, SectionGraph.update), so, as in Minecraft itself, leaving that cube is the time to do it.
 */
@Mixin(value = WorldRenderer.class, remap = false)
abstract class GraphMixin {
    @Shadow @Final private Vector3d cameraPos;
    @Shadow private float lastCameraX;
    @Shadow private float lastCameraY;
    @Shadow private float lastCameraZ;
    /** Same cube: "it has not moved". */
    private static float orbit$same(double now, float last) { return orbit.vk.Hand.abx && Math.floor(now / 8) == Math.floor(last / 8.0) ? (float) now : last; }
    @Redirect(method = "setupRenderer", at = @At(value = "FIELD", target = "Lnet/vulkanmod/render/chunk/WorldRenderer;lastCameraX:F", opcode = 180)) private float orbit$x(WorldRenderer w) { return orbit$same(this.cameraPos.x(), this.lastCameraX); }
    @Redirect(method = "setupRenderer", at = @At(value = "FIELD", target = "Lnet/vulkanmod/render/chunk/WorldRenderer;lastCameraY:F", opcode = 180)) private float orbit$y(WorldRenderer w) { return orbit$same(this.cameraPos.y(), this.lastCameraY); }
    @Redirect(method = "setupRenderer", at = @At(value = "FIELD", target = "Lnet/vulkanmod/render/chunk/WorldRenderer;lastCameraZ:F", opcode = 180)) private float orbit$z(WorldRenderer w) { return orbit$same(this.cameraPos.z(), this.lastCameraZ); }
}
