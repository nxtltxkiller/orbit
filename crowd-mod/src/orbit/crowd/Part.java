package orbit.crowd;

import net.minecraft.class_630;

/** A model part with its boxes and children ready for Boxes (class_630, by PartMixin). */
public interface Part {
    Boxes.Box[] orbit$boxes();
    /** Children with boxes somewhere below them (armour is a whole body with most of it empty). */
    class_630[] orbit$kids();
    /** No boxes in it or below. */
    boolean orbit$bare();
}
