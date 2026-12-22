package orbit.crowd.mixin;

import net.minecraft.class_11683;
import net.minecraft.class_11788;
import net.minecraft.class_4597;
import net.minecraft.class_4618;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Players whose skins are on the shared sheet are drawn by Skins, the rest as before. */
@Mixin(class_11683.class)
abstract class CrowdMixin {
    @Inject(method = "method_73001", at = @At("HEAD"))
    private void orbit$crowd(class_11788 from, class_4597.class_4598 to, class_4618 outline, class_4597.class_4598 cracks, CallbackInfo ci) { orbit.crowd.Skins.draw(((StorageAccessor) from.method_74771()).orbit$seeThrough(), to); }
}
