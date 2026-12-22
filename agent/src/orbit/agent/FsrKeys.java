package orbit.agent;

import java.lang.reflect.Field;
import java.util.Map;

/**
 * The FSR button in the Right Shift panel. FSR Reloaded (installed by the launcher's FSR switch) has its own key
 * bindings ("Toggle FSR Upscaling", "Open Settings"); Orbit presses them for you, so there is one source of truth (the
 * mod's state) and it works whether or not those keys are bound. Absent mod = no button.
 */
final class FsrKeys {
    private FsrKeys() {}
    static final String TOGGLE = "key.fsr-reloaded.toggle", SETTINGS = "key.fsr-reloaded.settings";
    private static Map<?, ?> byId;
    private static Field times;

    private static Object binding(String id) {
        try {
            if (byId == null) {
                Class<?> kb = Class.forName("net.minecraft.class_304", false, Hud.client().getClass().getClassLoader());
                Field f = kb.getDeclaredField("field_1657");   // KeyBinding.KEYS_BY_ID
                f.setAccessible(true);
                byId = (Map<?, ?>) f.get(null);
                times = kb.getDeclaredField("field_1661");      // timesPressed
                times.setAccessible(true);
            }
            return byId.get(id);
        } catch (Throwable t) { return null; }
    }

    // Not installed yet: the button queues it. The launcher reads this file at the next Play and installs FSR Reloaded
    // (same as its Tune > FPS Boost switch), since a mod can only load when the game starts.
    static final java.nio.file.Path REQUEST = java.nio.file.Path.of(System.getProperty("user.home"), ".orbit", "fsr-request");
    private static boolean asked; private static long askedAt;
    static boolean queued() { long now = System.currentTimeMillis(); if (now - askedAt > 700) { askedAt = now; asked = java.nio.file.Files.exists(REQUEST); } return asked; }   // the menu asks every frame
    static void queue(boolean on) {
        askedAt = 0;
        try { if (on) java.nio.file.Files.writeString(REQUEST, "on"); else java.nio.file.Files.deleteIfExists(REQUEST); }
        catch (Exception e) { System.out.println("[Orbit] FSR request not saved: " + e); }
    }

    /** Is FSR Reloaded loaded in this game? */
    static boolean present() { return binding(TOGGLE) != null; }

    /** One press of the mod's key, handled on its next client tick. */
    static boolean press(String id) {
        Object b = binding(id);
        if (b == null) return false;
        try { times.setInt(b, times.getInt(b) + 1); return true; } catch (Throwable t) { return false; }
    }
}
