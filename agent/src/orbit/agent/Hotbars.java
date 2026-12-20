package orbit.agent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Saved creative hotbars (hotbar.nbt) are read the first time the creative inventory opens, on the game's own thread.
 * With kits full of shulkers that froze the game for 0.9 to 2 seconds (five times in the player's December logs). This
 * reads them at the title screen, on a background thread, with a second manager, and hands the result over.
 */
final class Hotbars {
    private Hotbars() {}

    /** Warm start's thread. */
    static void preload(Object mc) {
        try {
            Object real = mc.getClass().getMethod("method_1571").invoke(mc);
            Class<?> c = real.getClass();
            Field file = open(c, "field_1646"), fixer = open(c, "field_1648"), bars = open(c, "field_1644"), loaded = open(c, "field_1645");
            Path p = (Path) file.get(real);
            if (loaded.getBoolean(real) || !Files.exists(p)) return;
            long t = System.nanoTime();
            Constructor<?> make = c.getConstructor(Path.class, fixer.getType());
            Object mine = make.newInstance(p.toAbsolutePath().getParent(), fixer.get(real));
            c.getMethod("method_1410", int.class).invoke(mine, 0);
            Object[] from = (Object[]) bars.get(mine);
            long ms = (System.nanoTime() - t) / 1_000_000;
            ((java.util.concurrent.Executor) mc).execute(() -> {
                try {
                    if (loaded.getBoolean(real)) return;   // the player was quicker, and may have changed them
                    Object[] to = (Object[]) bars.get(real);
                    System.arraycopy(from, 0, to, 0, to.length);
                    loaded.setBoolean(real, true);
                    System.out.println("[Orbit] saved hotbars read in the background (" + ms + " ms)");
                } catch (Throwable e) { System.out.println("[Orbit] saved hotbars: " + e); }
            });
        } catch (Throwable e) { System.out.println("[Orbit] saved hotbars are read when first opened: " + e); }
    }

    private static Field open(Class<?> c, String name) throws Exception { Field f = c.getDeclaredField(name); f.setAccessible(true); return f; }
}
