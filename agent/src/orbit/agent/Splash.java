package orbit.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;

/**
 * Orbit's loading screen: Minecraft's SplashOverlay (class_425) keeps all of its own logic (reload progress, fades,
 * when it hands over to the title screen); StutterAgent only swaps what it draws. The Mojang red becomes Orbit's dark
 * background (bg), the Mojang logo and progress bar are skipped (logo, bar), and draw() adds the Orbit lockup with a
 * thin yellow bar fed by the overlay's own smoothed progress. Everything is a handful of quads, nothing per frame is
 * allocated. menu.splash=false in hud.properties keeps Minecraft's look (read when the class loads: next launch).
 *
 * perf.fastSplash (default on): when a reload finishes, Minecraft holds the full overlay for 1 s and then fades for
 * 1 s. enter() moves the finish time back 1.85 s, so it goes straight into a 0.15 s fade: 1.85 s saved on every launch,
 * F3+T and resource-pack change.
 */
public final class Splash {
    private Splash() {}

    static final int BG = 0x0A0B0E, BAR = 0xFFCD78;
    private static boolean failed, ready;
    private static Field fClient, fProgress, fComplete, fStart, fReloading;
    private static MethodHandle hW, hH;
    private static Object adjusted;   // the overlay whose finish time was already moved (each reload is a new overlay)

    /** Every BRAND_ARGB read in render: Orbit's background, Minecraft's alpha. */
    public static int bg(int argb) { return (argb & 0xFF000000) | BG; }
    /** The two Mojang logo halves: not drawn. */
    public static void logo(Object ctx, Object pipeline, Object id, int x, int y, float u, float v, int w, int h, int rw, int rh, int tw, int th, int color) {}
    /** Minecraft's progress bar: not drawn (draw() has Orbit's). */
    public static void bar(Object overlay, Object ctx, int x1, int y1, int x2, int y2, float opacity) {}

    /** Start of SplashOverlay.render. */
    public static void enter(Object overlay) {
        if (failed || overlay == null || overlay == adjusted) return;
        try {
            if (!ready) init(overlay);
            long done = fComplete.getLong(overlay);
            if (done == -1L) return;
            adjusted = overlay;
            if (fast()) fComplete.setLong(overlay, done - 1850);
        } catch (Throwable t) { off(t); }
    }

    /** End of SplashOverlay.render: the lockup and the bar, faded exactly as Minecraft fades its own. */
    public static void draw(Object overlay, Object ctx) {
        if (failed || overlay == null || ctx == null || !Perf.boot("menu", "splash", true)) return;
        try {
            if (!ready) init(overlay);
            if (Ui.early == null) Ui.early = fClient.get(overlay);
            long now = System.nanoTime() / 1_000_000L;   // Util.getMeasuringTimeMs is nanoTime / 1e6 too
            long done = fComplete.getLong(overlay), start = fStart.getLong(overlay);
            float f = done > -1L ? (now - done) / 1000f : -1f, g = start > -1L ? (now - start) / 500f : -1f;
            float a = f >= 1 ? 1 - clamp(f - 1) : fReloading.getBoolean(overlay) ? clamp(g) : 1;
            float barA = f < 1 ? a * (1 - clamp(f)) : 0;   // the bar fades first, as Minecraft's does
            if (a <= 0.004f) return;
            Ui.frame(ctx);
            int w = (int) hW.invokeExact(ctx), h = (int) hH.invokeExact(ctx);
            float gs = Ui.scale(), lh = Math.max(14, Math.min(h * 0.075f, 46)) ;
            float prev = Ui.alpha;
            Ui.alpha = a;
            try {
                float lw = Ui.word(w / 2f, h / 2f - lh / 2 - 6, lh, true, 0xFFFFFFFF);
                if (lw <= 0) lw = w * 0.3f;
                Ui.alpha = barA;
                if (barA > 0.004f) {
                    float bw = Math.max(80, lw * 0.8f), bx = Math.round((w - bw) / 2 * gs) / gs, by = Math.round((h / 2f + lh / 2 + 10) * gs) / gs, bh = Math.max(1, Math.round(2 * gs * 0.6f)) / gs;
                    float p = clamp(fProgress.getFloat(overlay));
                    Ui.rrect(bx, by, bx + bw, by + bh, bh / 2, 0x1FFFFFFF);
                    if (p > 0) Ui.rrect(bx, by, bx + Math.max(bh, bw * p), by + bh, bh / 2, 0xFF000000 | BAR);
                }
            } finally { Ui.alpha = prev; }
        } catch (Throwable t) { off(t); }
    }

    private static float clamp(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
    private static boolean fast() { return Hud.ready() ? Hud.b("perf", "fastSplash", true) : Perf.boot("perf", "fastSplash", true); }

    private static synchronized void init(Object overlay) throws Exception {
        if (ready) return;
        Class<?> c = overlay.getClass();
        fClient = field(c, "field_18217"); fProgress = field(c, "field_17770"); fComplete = field(c, "field_17771");
        fStart = field(c, "field_18220"); fReloading = field(c, "field_18219");
        Class<?> dc = Class.forName("net.minecraft.class_332", false, c.getClassLoader());
        MethodType t = MethodType.methodType(int.class, Object.class);
        hW = MethodHandles.lookup().unreflect(dc.getMethod("method_51421")).asType(t);
        hH = MethodHandles.lookup().unreflect(dc.getMethod("method_51443")).asType(t);
        ready = true;
    }
    private static Field field(Class<?> c, String n) throws NoSuchFieldException { Field f = c.getDeclaredField(n); f.setAccessible(true); return f; }
    private static void off(Throwable t) { failed = true; System.out.println("[Orbit] loading screen off: " + t); }
}
