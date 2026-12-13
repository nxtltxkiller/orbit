package orbit.agent;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * The death scene: when the death screen opens, letterbox bars slide in, the world dims, "ELIMINATED" rises with the
 * cause under it and your recap lines (Fight.recap) after, one by one. Vanilla's own "You Died!", cause and score text are
 * blanked so they don't fight it; its Respawn / Title buttons stay where they are and stay clickable (we draw around them).
 * Runs from the Screen.render hook (Party.render). Off: Right Shift > Death scene.
 */
final class DeathScene {
    private DeathScene() {}

    private static Class<?> deathCls;
    private static Object lastScreen;
    private static long openedAt;
    private static String cause = "";
    private static boolean failed;

    static void render(Object screen, Object ctx) {
        if (failed || screen == null) return;
        try {
            if (deathCls == null) deathCls = Class.forName("net.minecraft.class_418", false, screen.getClass().getClassLoader());
            if (!deathCls.isInstance(screen) || !Hud.b("death", "scene", true)) { lastScreen = null; return; }
            if (screen != lastScreen) { lastScreen = screen; openedAt = System.currentTimeMillis(); cause = blank(screen); }
            if (!Hud.ensure(ctx)) return;
            Ui.frame(ctx);
            shownAt = System.currentTimeMillis();
            scene(Hud.width(), Hud.height(), (System.currentTimeMillis() - openedAt) / 1000f, 1, cause);
        } catch (Throwable e) { failed = true; System.out.println("[Orbit] death scene off: " + e); }
    }
    private static volatile long shownAt;
    /** Instant-respawn worlds and servers never open the death screen: the scene plays on the HUD for 3.5 s instead. */
    static void hud(Object ctx, int W, int H) {
        if (failed || !Hud.b("death", "scene", true)) return;
        long age = System.currentTimeMillis() - Fight.recapAt;
        if (Fight.recapAt == 0 || age > 3500 || System.currentTimeMillis() - shownAt < 1000) return;
        try {
            Ui.frame(ctx);
            scene(W, H, age / 1000f, Math.min(1, (3500 - age) / 600f), "");
        } catch (Throwable e) { failed = true; System.out.println("[Orbit] death scene off: " + e); }
    }
    private static void scene(int W, int H, float t, float out, String cause) throws Exception {
        {
            float in = Modules.ease(Math.min(1, t / 0.5f)) * out;
            // the world dims from the top (the buttons below stay readable)
            Ui.rrect(0, 0, W, H * 0.62f, 0, Math.round(0x90 * in) << 24 | 0x050608, 0x00050608);
            // letterbox bars
            float bar = H * 0.1f * in;
            Ui.rrect(0, 0, W, bar, 0, 0xF0000000);
            Ui.rrect(0, H - bar, W, H, 0, 0xF0000000);
            // ELIMINATED, rising and tracking out
            float a1 = Modules.ease(clamp((t - 0.15f) / 0.5f)) * out;
            String big = "ELIMINATED";
            float bs = 2.4f, track = 3.5f + 2.5f * (1 - a1), y = H * 0.2f + (1 - a1) * 10;
            float bw = 0; for (char c : big.toCharArray()) bw += Ui.width(String.valueOf(c), bs) + track;
            bw -= track;
            float x = W / 2f - bw / 2;
            for (char c : big.toCharArray()) { String s = String.valueOf(c); Ui.text(s, x, y, alpha(0xF4F5F8, a1), bs); x += Ui.width(s, bs) + track; }
            // a hairline that draws itself out from the middle
            float lw = bw * 0.6f * Modules.ease(clamp((t - 0.45f) / 0.5f));
            Ui.rrect(W / 2f - lw / 2, y + 7 * bs + 6, W / 2f + lw / 2, y + 7 * bs + 6.6f, 0, alpha(0xFFFFFF, 0.45f * a1));
            // the cause, then the recap lines
            float ly = y + 7 * bs + 14;
            if (!cause.isEmpty()) {
                float a2 = Modules.ease(clamp((t - 0.6f) / 0.4f)) * out;
                String c = Modules.fit(cause, W - 40, 0.85f);
                Ui.text(c, W / 2f - Ui.width(c, 0.85f) / 2, ly + (1 - a2) * 4, alpha(0xDDE1E6, a2), 0.85f);
                ly += 13;
            }
            String[] rc = Fight.recap;
            if (rc != null && System.currentTimeMillis() - Fight.recapAt < 60_000) {
                for (int i = 0; i < rc.length; i++) {
                    float a3 = Modules.ease(clamp((t - 0.85f - i * 0.15f) / 0.35f)) * out;
                    if (a3 <= 0) break;
                    String s = Modules.fit(rc[i], W - 40, 0.62f);
                    Ui.text(s, W / 2f - Ui.width(s, 0.62f) / 2, ly + (1 - a3) * 4, alpha(0xFFFFFF, 0.6f * a3), 0.62f);
                    ly += 10;
                }
            }
        }
    }

    /** Reads vanilla's death text (the cause) and blanks every text field on the screen so only the scene shows. */
    private static String blank(Object screen) throws Exception {
        ClassLoader cl = screen.getClass().getClassLoader();
        Class<?> text = Class.forName("net.minecraft.class_2561", false, cl);
        Object empty = text.getMethod("method_43473").invoke(null);
        List<Field> fs = new ArrayList<>();
        for (Field f : deathCls.getDeclaredFields()) if (text.isAssignableFrom(f.getType()) && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) fs.add(f);
        Field title = null;   // Screen's own title (protected): the first Text field declared on Screen
        for (Field f : Class.forName("net.minecraft.class_437", false, cl).getDeclaredFields()) if (text.isAssignableFrom(f.getType()) && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) { title = f; break; }
        if (title != null) fs.add(title);
        String c = "";
        for (Field f : fs) {
            f.setAccessible(true);
            Object v = f.get(screen);
            String s = v == null ? "" : String.valueOf(text.getMethod("getString").invoke(v));
            if (f != title && c.isEmpty() && !s.isEmpty() && !s.startsWith("Score")) c = s;
            try { f.set(screen, empty); } catch (Throwable ignored) {}
        }
        return c;
    }
    private static float clamp(float v) { return Math.max(0, Math.min(1, v)); }
    private static int alpha(int rgb, float a) { return (Math.round(255 * Math.max(0, Math.min(1, a))) << 24) | (rgb & 0xFFFFFF); }
}
