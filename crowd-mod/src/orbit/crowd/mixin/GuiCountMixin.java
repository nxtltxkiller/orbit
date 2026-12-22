package orbit.crowd.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.class_11228;
import net.minecraft.class_11231;
import net.minecraft.class_287;
import net.minecraft.class_8030;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Bench only (Counts): the menus' and the HUD's draws, by picture. */
@Mixin(class_11228.class)
abstract class GuiCountMixin {
    @Inject(method = "method_71286", at = @At("HEAD"))
    private void orbit$count(class_287 b, RenderPipeline p, class_11231 t, class_8030 s, CallbackInfo ci) {
        if (orbit.crowd.Counts.ON) orbit.crowd.Counts.draw("GUI " + p.getLocation().method_12832() + " " + (t.comp_4052() == null ? "-" : t.comp_4052().texture().getLabel()) + (s == null ? "" : " clip"), 4);
    }
}
