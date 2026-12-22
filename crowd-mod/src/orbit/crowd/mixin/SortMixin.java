package orbit.crowd.mixin;

import net.minecraft.class_1921;
import net.minecraft.class_287;
import net.minecraft.class_4597;
import net.minecraft.class_8251;
import net.minecraft.class_9799;
import net.minecraft.class_9801;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Far to near, sorted by Sort. */
@Mixin(class_4597.class_4598.class)
abstract class SortMixin {
    @Redirect(method = "method_60893", at = @At(value = "INVOKE", target = "Lnet/minecraft/class_9801;method_60819(Lnet/minecraft/class_9799;Lnet/minecraft/class_8251;)Lnet/minecraft/class_9801$class_9802;"))
    private class_9801.class_9802 orbit$sort(class_9801 mesh, class_9799 into, class_8251 by, class_1921 type, class_287 from) {
        if (orbit.crowd.Sort.plain(mesh, type, from)) return null;
        class_9799.class_9800 order = orbit.crowd.Sort.quads(mesh, into, by);
        if (order == null) return mesh.method_60819(into, by);
        ((MeshAccessor) (Object) mesh).orbit$order(order);
        return null;
    }
}
