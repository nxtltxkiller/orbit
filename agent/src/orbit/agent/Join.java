package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Joining a server or a world: one small card in the middle of the screen, over the game's own dimmed background,
 * from the first "Connecting" to the last chunk. Icon (the server's favicon, or a grass block for a world), name,
 * address, what is happening now, one thin bar that only ever moves forward, and Cancel while it can still be
 * cancelled. Minecraft keeps all of its own logic; the three screens involved only have their drawing swapped:
 * ConnectScreen (class_412), LevelLoadingScreen (class_3928) and MessageScreen (class_424, "Loading world").
 * menu.splash=false in hud.properties keeps Minecraft's screens.
 */
public final class Join {
    private Join() {}

    private static final int ACC = 0xFFE8EAED;
    private static boolean failed, ready;
    private static Method currentServer, integrated, saveProps, levelName, getString, children, setX, setY, setW, setH, titleOf, favicon;
    private static Field status, fName, fAddress, fLevel;
    private static Class<?> button;
    private static Field msgText;

    // One join = one sequence: the bar and the fade carry over from screen to screen until the world is up.
    private static long seqAt, lastFrame;
    private static float progress;
    private static Object favId; private static int favHash;
    // The menu's white flash hands over to the card (flashAt), and the world fades in from bright when it is up (revealAt).
    private static long flashAt, revealAt, introAt;
    static volatile String hint;
    static void flash() { flashAt = System.currentTimeMillis(); }
    static boolean idle() { return System.currentTimeMillis() - lastFrame > 2000; }

    /** Every HUD frame: once the card has gone and the world is drawing, a short bright fade-in. */
    static void reveal(Object ctx, int W, int H) {
        long now = System.currentTimeMillis();
        if (lastFrame > 0 && revealAt < lastFrame && now - lastFrame < 600) { revealAt = now; TitleMenu.landed(); }
        if (revealAt == 0) return;
        float t = (now - revealAt) / 260f;   // near-cut into the world, as OneClient does: a short dark fade
        if (t >= 1) return;
        float a = (1 - t) * (1 - t) * 0.9f;
        Hud.fillOn(ctx, 0, 0, W, H, ((int) (255 * a)) << 24 | 0x0B0C0F);
    }

    /** ConnectScreen.render. */
    public static boolean connect(Object screen, Object ctx, int mx, int my, float delta) {
        return draw(screen, ctx, mx, my, 0);
    }
    /** LevelLoadingScreen.render. */
    public static boolean level(Object screen, Object ctx, int mx, int my, float delta) {
        if (Warm.TEST) WorldsTest.menu(screen, Warm.mc(screen.getClass()));
        return draw(screen, ctx, mx, my, 1);
    }
    /** End of MessageScreen.renderBackground ("Loading world", "Saving world"...): the card goes on its background layer. */
    public static boolean message(Object screen, Object ctx, int mx, int my, float delta) {
        return draw(screen, ctx, mx, my, 2);
    }

    private static boolean draw(Object screen, Object ctx, int mx, int my, int kind) {
        if (failed || screen == null || ctx == null) return false;
        try {
            if (!Hud.ensure(ctx)) return false;
            if (!ready) init(screen);
            long now = System.currentTimeMillis();
            if (now - lastFrame > 1500) { seqAt = now; progress = 0; introAt = kind == 0 && now - flashAt > 3000 ? now : 0; }   // a new join
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
            lastFrame = now;
            Ui.frame(ctx);
            int W = Hud.width(), H = Hud.height();
            // a server joined from Minecraft's own list gets the same throw as Orbit's menu: the camera flies up and
            // in while the screen washes to white, then the card comes up out of it
            if (introAt > 0) {
                float lt = Math.min(1f, (now - introAt) / 760f);
                TitleMenu.flyTo(lt * lt);
                if (lt < 1) {
                    float wash = Math.max(0f, (lt - 0.22f) / 0.78f);
                    if (wash > 0) Ui.rrect(0, 0, W, H, 0, ((int) (255 * wash * wash)) << 24 | 0xF4F6FA);
                    seqAt = now;   // the card's own ease-in starts when the white is full
                    return true;
                }
                introAt = 0; flashAt = now;
            }
            float in = Math.min(1, (now - seqAt) / 220f), ease = 1 - (1 - in) * (1 - in) * (1 - in);

            // what is happening, and how far along it is
            String state; float target;
            if (kind == 0) {
                Object st = status.get(screen);
                state = st == null ? "Connecting" : (String) getString.invoke(st);
                String s = state.toLowerCase(java.util.Locale.ROOT);
                target = s.contains("encrypt") ? 0.38f : s.contains("logging") ? 0.5f : s.contains("join") || s.contains("loading") ? 0.62f : 0.22f;
            } else if (kind == 1) {
                state = "Loading terrain";
                target = 0.66f + 0.34f * Math.max(0, Math.min(1, fLevel.getFloat(screen)));
            } else {
                if (msgText == null) { msgText = Class.forName("net.minecraft.class_424", false, screen.getClass().getClassLoader()).getDeclaredField("field_49496"); msgText.setAccessible(true); }
                Object tw = msgText.get(screen);
                if (tw != null) setY.invoke(tw, -10000);   // Minecraft's own line: off screen, the card says it
                Object t = titleOf.invoke(screen);
                state = t == null ? "Loading" : (String) getString.invoke(t);
                target = state.toLowerCase(java.util.Locale.ROOT).contains("sav") ? 0.9f : 0.3f;
            }
            state = state.replaceAll("\\.+$", "").replace("…", "") + "…";
            // eases toward the stage's mark, never backwards, and creeps on so it never looks stuck
            progress = Math.max(progress, progress + (target - progress) * Math.min(1, dt * 4f));
            if (progress < 0.97f) progress += dt * 0.004f;

            // who: the server, or the world
            Object entry = currentServer.invoke(Hud.client());
            String name, sub;
            if (entry != null) {
                name = String.valueOf(fName.get(entry)); sub = String.valueOf(fAddress.get(entry));
                if (name.isBlank() || name.equals("Minecraft Server")) name = sub;
            } else if (kind == 0) {
                name = "Multiplayer"; sub = "Joining server";
            } else {
                name = hint != null && now - flashAt < 30_000 ? hint : "Singleplayer"; sub = "Local world";
                try { Object srv = integrated.invoke(Hud.client()); if (srv != null) { name = (String) levelName.invoke(saveProps.invoke(srv)); } } catch (Throwable ignored) {}
            }

            // a join from Orbit's menu arrives out of its white flash
            // OneClient cuts straight from the white to the dark card, so no white is carried over here
            float white = 0;
            // the room goes dark and quiet behind the card (a cut, not a fade, after the menu's white)
            Ui.rrect(0, 0, W, H, 0, 0xB0000000 | 0x07080A);

            boolean cancel = kind == 0;
            float cw = 168, ch = cancel ? 136 : 108, cx = W / 2f, cy = H / 2f;
            float x1 = cx - cw / 2, y1 = cy - ch / 2, x2 = cx + cw / 2, y2 = cy + ch / 2;
            float prev = Ui.alpha;
            Ui.alpha = ease;
            Ui.push(cx, cy, 0.96f + 0.04f * ease);
            try {
                for (int i = 3; i >= 1; i--) Ui.rrect(x1 - i * 2, y1 - i * 2 + 3, x2 + i * 2, y2 + i * 2 + 3, 10 + i * 2, (0x18 / i) << 24);
                Ui.rrect(x1 - 0.5f, y1 - 0.5f, x2 + 0.5f, y2 + 0.5f, 10.5f, 0x1AFFFFFF);   // hairline
                Ui.rrect(x1, y1, x2, y2, 10, 0xF5111216);
                Ui.rrect(x1 + 12, y1, x2 - 12, y1 + 0.5f, 0, 0x26FFFFFF);                // top edge catching light

                // icon
                float is = 28, ix = cx - is / 2, iy = y1 + 14;
                Ui.rrect(ix, iy, ix + is, iy + is, 7, 0xFF1C1E24);
                Object fav = entry == null ? null : favicon(entry);
                if (fav != null) Ui.imageGui(fav, Math.round(ix + 2), Math.round(iy + 2), (int) is - 4, (int) is - 4, 0, 0, 64, 64, 64, 64);
                else if (entry == null) Hud.item(grass(), Math.round(ix + 6), Math.round(iy + 6));
                else { String m = name.substring(0, 1).toUpperCase(java.util.Locale.ROOT); Ui.text(m, cx - Ui.width(m, 1.3f) / 2, iy + 9, 0xFFF4F5F8, 1.3f); }

                // name, address, state
                float ty = iy + is + 9;
                String n = fit(name, cw - 24, 0.85f);
                Ui.text(n, cx - Ui.width(n, 0.85f) / 2, ty, 0xFFF4F5F8, 0.85f);
                String a = fit(sub, cw - 24, 0.6f);
                Ui.text(a, cx - Ui.width(a, 0.6f) / 2, ty + 11, 0x8CFFFFFF, 0.6f);
                Ui.text(state, cx - Ui.width(state, 0.62f) / 2, ty + 26, 0x73FFFFFF, 0.62f);

                // the bar, with a soft light running along the filled part
                float bx1 = x1 + 14, bx2 = x2 - 14, by = ty + 38;
                Ui.rrect(bx1, by, bx2, by + 1.5f, 0.75f, 0x1AFFFFFF);
                float fx = bx1 + (bx2 - bx1) * Math.min(1, progress);
                Ui.rrect(bx1, by, Math.max(bx1 + 1.5f, fx), by + 1.5f, 0.75f, ACC);
                float run = ((now - seqAt) % 1400) / 1400f, rx = bx1 + (fx - bx1) * run;
                if (fx - bx1 > 12) Ui.rrect(Math.max(bx1, rx - 6), by, Math.min(fx, rx + 6), by + 1.5f, 0.75f, 0x66FFFFFF);

                // Cancel: Minecraft's own button, moved under the card's and drawn by us
                if (cancel) {
                    float kx1 = x1 + 14, kx2 = x2 - 14, ky1 = y2 - 30, ky2 = y2 - 13;
                    Object b = cancelButton(screen);
                    if (b != null) {
                        setX.invoke(b, Math.round(kx1)); setY.invoke(b, Math.round(ky1));
                        setW.invoke(b, Math.round(kx2 - kx1)); setH.invoke(b, Math.round(ky2 - ky1));
                    }
                    boolean over = mx >= kx1 && mx < kx2 && my >= ky1 && my < ky2;
                    Ui.rrect(kx1 - 0.5f, ky1 - 0.5f, kx2 + 0.5f, ky2 + 0.5f, 5.5f, over ? 0x33FFFFFF : 0x1AFFFFFF);
                    Ui.rrect(kx1, ky1, kx2, ky2, 5, over ? 0xFF262931 : 0xFF1A1C21);
                    Ui.text("Cancel", cx - Ui.width("Cancel", 0.68f) / 2, ky1 + (ky2 - ky1) / 2 - 2.6f, over ? 0xFFFFFFFF : 0xD9FFFFFF, 0.68f);
                }
            } finally { Ui.pop(); Ui.alpha = prev; }
            if (white > 0) Ui.rrect(0, 0, W, H, 0, ((int) (255 * white * white)) << 24 | 0xF4F6FA);
            return true;
        } catch (Throwable t) {
            failed = true;
            System.out.println("[Orbit] join screen off: " + t);
            return false;
        }
    }

    private static String fit(String s, float w, float sc) throws Exception {
        if (Ui.width(s, sc) <= w) return s;
        while (s.length() > 1 && Ui.width(s + "…", sc) > w) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    private static Object cancelButton(Object screen) throws Exception {
        for (Object c : (List<?>) children.invoke(screen)) if (button.isInstance(c)) return c;
        return null;
    }

    /** The server's own icon as a texture, or null. Made once per icon. */
    private static Object favicon(Object entry) {
        try {
            byte[] png = (byte[]) favicon.invoke(entry);
            if (png == null || png.length == 0) return null;
            int h = java.util.Arrays.hashCode(png);
            if (favId != null && h == favHash) return favId;
            java.awt.image.BufferedImage im = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
            if (im == null) return null;
            int[] px = new int[64 * 64];
            for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) {
                px[y * 64 + x] = im.getRGB(x * im.getWidth() / 64, y * im.getHeight() / 64);
            }
            favId = Ui.image("favicon:" + h, 64, 64, px); favHash = h;
            return favId;
        } catch (Throwable t) { return null; }
    }

    private static Object grassStack;
    private static Object grass() throws Exception {
        if (grassStack == null) {
            ClassLoader cl = Hud.client().getClass().getClassLoader();
            Object reg = Class.forName("net.minecraft.class_7923", false, cl).getField("field_41178").get(null);
            Class<?> id = Class.forName("net.minecraft.class_2960", false, cl);
            Object item = Class.forName("net.minecraft.class_2378", false, cl).getMethod("method_63535", id).invoke(reg, id.getMethod("method_60655", String.class, String.class).invoke(null, "minecraft", "grass_block"));
            grassStack = Class.forName("net.minecraft.class_1799", false, cl).getConstructor(Class.forName("net.minecraft.class_1935", false, cl)).newInstance(item);
        }
        return grassStack;
    }

    private static synchronized void init(Object screen) throws Exception {
        if (ready) return;
        ClassLoader cl = screen.getClass().getClassLoader();
        Class<?> mc = Class.forName("net.minecraft.class_310", false, cl), scr = Class.forName("net.minecraft.class_437", false, cl);
        Class<?> entry = Class.forName("net.minecraft.class_642", false, cl), widget = Class.forName("net.minecraft.class_339", false, cl);
        currentServer = mc.getMethod("method_1558"); integrated = mc.getMethod("method_1576");
        saveProps = Class.forName("net.minecraft.server.MinecraftServer", false, cl).getMethod("method_27728");
        levelName = Class.forName("net.minecraft.class_5219", false, cl).getMethod("method_150");
        getString = Class.forName("net.minecraft.class_2561", false, cl).getMethod("getString");
        children = scr.getMethod("method_25396"); titleOf = scr.getMethod("method_25440");
        setX = widget.getMethod("method_46421", int.class); setY = widget.getMethod("method_46419", int.class);
        setW = widget.getMethod("method_25358", int.class); setH = widget.getMethod("method_53533", int.class);
        button = Class.forName("net.minecraft.class_4185", false, cl);
        fName = entry.getField("field_3752"); fAddress = entry.getField("field_3761"); favicon = entry.getMethod("method_49306");
        status = Class.forName("net.minecraft.class_412", false, cl).getDeclaredField("field_2413"); status.setAccessible(true);
        fLevel = Class.forName("net.minecraft.class_3928", false, cl).getDeclaredField("field_61632"); fLevel.setAccessible(true);
        ready = true;
    }
}
