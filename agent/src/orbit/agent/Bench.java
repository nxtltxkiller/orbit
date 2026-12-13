package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Benchmark scenarios for scripts/bench-suite.js. Test only: does nothing unless -Dorbit.bench.scenario is set, and
 * the commands only run in singleplayer (the suite launches a COPY of the world with cheats on, never the real save).
 *   static     stand still (the baseline)
 *   spin       camera turns 9 degrees a tick: frustum culling + chunk visibility churn every frame
 *   travel     teleports 16 blocks forward every second in creative: chunk loading, meshing and upload under load
 *   particles  2000 flame particles a second around you
 *   entities   154 armor stands and 50 minecarts once (repeated entities), then stand still
 *   tnt        120 TNT that never goes off (Fuse 32767, NoGravity) plus 2000 particles a second
 *   items      300 dropped items that can't be picked up or despawn
 *   cosmetics  third-person view of yourself wearing what -Dorbit.pets.force / -Dorbit.capes.force give
 *   combat     camera snapping +-40 degrees every 3 ticks next to 6 armor stands (PvP-like aim churn)
 */
final class Bench {
    private Bench() {}
    static final String SCENARIO = System.getProperty("orbit.bench.scenario", "");
    private static boolean failed;
    private static int ticks;
    private static Field fPlayer;
    private static Method single, net, cmd, getYaw, setYaw;

    /** Fight.tick, every client tick. */
    static void tick(Object mc) {
        if (SCENARIO.isEmpty() || SCENARIO.equals("static") || failed || mc == null) return;
        try {
            if (fPlayer == null) {
                Class<?> c = mc.getClass();
                fPlayer = c.getField("field_1724"); single = c.getMethod("method_1542"); net = c.getMethod("method_1562");
                Class<?> ent = Class.forName("net.minecraft.class_1297", false, c.getClassLoader());
                getYaw = ent.getMethod("method_36454"); setYaw = ent.getMethod("method_36456", float.class);
            }
            Object me = fPlayer.get(mc);
            if (me == null || !(Boolean) single.invoke(mc)) return;
            int t = ticks++;
            if (t < 100) return;   // 5 s for the world to settle
            switch (SCENARIO) {
                case "spin" -> setYaw.invoke(me, (Float) getYaw.invoke(me) + 9f);
                case "travel" -> { if (t == 100) run(mc, "gamemode creative"); if (t % 20 == 0) run(mc, "tp @s ^ ^ ^16"); }
                case "particles" -> { if (t % 20 == 0) run(mc, "particle minecraft:flame ~ ~1 ~ 3 2 3 0.02 2000 force"); }
                case "entities" -> {
                    if (t == 100) for (int i = 0; i < 4; i++) run(mc, "execute positioned ~ ~ ~ run summon armor_stand ~" + (i * 3 - 4) + " ~ ~6 {NoGravity:1b}");
                    if (t > 100 && t <= 150) { run(mc, "summon armor_stand ~" + ((t % 10) - 5) + " ~ ~" + (8 + t % 7) + " {NoGravity:1b}"); run(mc, "summon armor_stand ~" + ((t % 10) - 5) + " ~1 ~" + (8 + t % 7) + " {NoGravity:1b}");
                        run(mc, "summon armor_stand ~" + ((t % 10) - 5) + " ~2 ~" + (8 + t % 5) + " {NoGravity:1b}"); run(mc, "summon minecart ~" + ((t % 10) - 5) + " ~ ~" + (5 + t % 3)); }
                }
                case "tnt" -> {
                    if (t > 100 && t <= 160 ) for (int k = 0; k < 2; k++) run(mc, "summon tnt ~" + ((t + k * 5) % 11 - 5) + " ~" + (k * 2) + " ~" + (6 + (t % 6)) + " {fuse:32767,NoGravity:1b}");
                    if (t % 20 == 0) run(mc, "particle minecraft:flame ~ ~1 ~ 3 2 3 0.02 2000 force");
                }
                case "items" -> { if (t > 100 && t <= 160) for (int k = 0; k < 5; k++) run(mc, "summon item ~" + ((t + k) % 11 - 5) + " ~1 ~" + (5 + k) + " {Item:{id:\"minecraft:diamond_sword\",count:1},PickupDelay:32767,Age:-32768,NoGravity:1b}"); }
                case "cosmetics" -> { if (t == 100) perspective(mc, 1); }
                case "combat" -> {
                    if (t == 100) for (int k = 0; k < 6; k++) run(mc, "summon armor_stand ~" + (k - 3) + " ~ ~3 {NoGravity:1b}");
                    if (t % 3 == 0) setYaw.invoke(me, (Float) getYaw.invoke(me) + ((t / 3) % 2 == 0 ? 40f : -40f));
                }
                default -> {}
            }
        } catch (Throwable e) { failed = true; System.out.println("[Orbit] bench scenario off: " + e); }
    }
    private static void perspective(Object mc, int ordinal) throws Exception {
        Object opts = mc.getClass().getField("field_1690").get(mc);
        java.lang.reflect.Method set = null;
        for (java.lang.reflect.Method m : opts.getClass().getMethods()) if (m.getName().equals("method_31043")) set = m;
        Object[] all = set.getParameterTypes()[0].getEnumConstants();
        set.invoke(opts, all[ordinal]);   // Perspective: FIRST_PERSON, THIRD_PERSON_BACK, THIRD_PERSON_FRONT
    }
    private static void run(Object mc, String command) throws Exception {
        Object h = net.invoke(mc);
        if (h == null) return;
        if (cmd == null) cmd = h.getClass().getMethod("method_45730", String.class);
        cmd.invoke(h, command);
    }
}
