package orbit.crowd.mixin;

import net.minecraft.class_12247;
import net.minecraft.class_1921;
import net.minecraft.class_2960;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Which picture a render type draws with (Skins). */
@Mixin(class_1921.class)
abstract class TypeMixin implements orbit.crowd.Skins.TypeInfo {
    @Shadow @Final private class_12247 field_64013;
    @Override public class_2960 orbit$picture() { Object p = ((SetupAccessor) (Object) field_64013).orbit$pictures().get("Sampler0"); return p == null ? null : ((PictureAccessor) p).orbit$id(); }
}
