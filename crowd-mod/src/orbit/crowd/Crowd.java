package orbit.crowd;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * Players, mobs, held items and name tags drawn with far less work per player, with Sodium as well as with VulkanMod: a
 * lobby of 60 went from 488 to 984 FPS. Everything looks the same; whatever a part does not know it leaves to the game.
 * Bench: -Dorbit.crowd.ab=all|boxes|items|skins|sort|text (with -Dorbit.bench.ab=true) flips that part every 2 s.
 */
public final class Crowd {
    private Crowd() {}
    private static final String AB = System.getProperty("orbit.crowd.ab", ""), OFF = "," + System.getProperty("orbit.crowd.off", "") + ",";
    private static final VarHandle FLIP = flip();
    private static VarHandle flip() {
        if (AB.isEmpty()) return null;
        try { return MethodHandles.publicLookup().findStaticVarHandle(Class.forName("orbit.agent.Ab"), "on", boolean.class); } catch (ReflectiveOperationException e) { return null; }
    }
    static final boolean SODIUM = there("net/caffeinemc/mods/sodium/client/SodiumClientMod.class");
    /** These draw parts of a player themselves when Minecraft comes to them one by one. */
    static final boolean OWN_PARTS = there("dev/tr7zw/skinlayers/SkinLayersModBase.class") || there("traben/entity_model_features/EMF.class");
    private static boolean there(String file) { return Crowd.class.getClassLoader().getResource(file) != null; }
    /** Is that part being flipped? */
    static boolean flipped(String part) { return FLIP != null && (AB.equals("all") || AB.equals(part)); }
    static boolean off(String part) { return OFF.contains("," + part + ",") || OFF.contains(",all,"); }
    static boolean on() { return (boolean) FLIP.getVolatile(); }
}
