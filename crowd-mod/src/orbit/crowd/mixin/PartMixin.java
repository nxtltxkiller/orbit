package orbit.crowd.mixin;

import java.util.List;
import java.util.Map;
import net.minecraft.class_4587;
import net.minecraft.class_4588;
import net.minecraft.class_630;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Models drawn by Boxes. */
@Mixin(class_630.class)
abstract class PartMixin implements orbit.crowd.Part {
    @Shadow @Final private List<class_630.class_628> field_3663;
    @Shadow @Final private Map<String, class_630> field_3661;
    @Unique private orbit.crowd.Boxes.Box[] orbit$boxes;
    @Unique private class_630[] orbit$kids; @Unique private int orbit$family = -1;
    @Override public orbit.crowd.Boxes.Box[] orbit$boxes() {
        if (orbit$boxes == null || orbit$boxes.length != field_3663.size()) orbit$boxes = field_3663.stream().map(orbit.crowd.Boxes.Box::new).toArray(orbit.crowd.Boxes.Box[]::new);
        return orbit$boxes;
    }
    @Override public class_630[] orbit$kids() {
        if (orbit$family != field_3661.size()) {
            orbit$kids = field_3661.values().stream().filter(k -> !((orbit.crowd.Part) (Object) k).orbit$bare()).toArray(class_630[]::new);
            orbit$family = field_3661.size();
        }
        return orbit$kids;
    }
    @Override public boolean orbit$bare() { return field_3663.isEmpty() && orbit$kids().length == 0; }
    @Inject(method = "method_22699", at = @At("HEAD"), cancellable = true)
    private void orbit$draw(class_4587 stack, class_4588 to, int light, int overlay, int color, CallbackInfo ci) {
        if (orbit.crowd.Boxes.draw((class_630) (Object) this, stack.method_23760(), to, light, overlay, color)) ci.cancel();
    }
}
