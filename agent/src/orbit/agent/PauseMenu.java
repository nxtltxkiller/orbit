package orbit.agent;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Orbit's pause menu in place of Minecraft's Game Menu (Esc). Same trick as TitleMenu: a plain GameMenuScreen becomes
 * net/minecraft/OrbitPauseScreen, an ASM-made subclass, so it still IS a GameMenuScreen (pausing, mods that look for it,
 * Esc to close all keep working) and its vanilla buttons still exist as hidden children: Orbit's buttons press them,
 * so Options, Advancements, Open to LAN and Save and Quit run Minecraft's own code. Mod Menu's "Mods" button too.
 *
 * Look: the world stays visible behind a soft dark wash; a glass column slides in from the left with where you are
 * (server or world, ping, players), one light "Back to game", a grid of tiles (Options, Orbit, Wardrobe, Ranked,
 * Advancements, Statistics, Mods, LAN) and Save and Quit / Disconnect at the bottom. Winter adds a little snowfall.
 * menu.pause=false in hud.properties (Right Shift > Orbit pause menu) gives Minecraft's menu back; any failure too.
 */
public final class PauseMenu {
    private PauseMenu() {}

    private static boolean ready, broken;
    private static Constructor<?> make, newClick, newMouse;
    private static Method children, getMessage, onClick, getString, getContent, getKey, clickX, clickY, clickButton, showsMenu, setScreen, fps, serverEntry, uuid;
    private static Field fVisible, fPlayer;
    private static Class<?> widgetClass, translatable;

    public static Object swap(Object screen) {
        if (broken) return screen;
        try {
            if (!"net.minecraft.class_433".equals(screen.getClass().getName())) return screen;
            if (!(Hud.ready() ? Hud.b("menu", "pause", true) : Perf.boot("menu", "pause", true))) return screen;
            if (!ready) init(screen.getClass().getClassLoader());
            if (!(Boolean) showsMenu.invoke(screen)) return screen;   // F3+Esc: paused without a menu, leave it alone
            opened = System.currentTimeMillis();
            Object menu = make.newInstance(true);
            HudEditor.hideHud(true);   // a clean screen: HUD and hotbar step aside while the menu is up
            return menu;
        } catch (Throwable t) {
            broken = true;
            System.out.println("[Orbit] pause menu off: " + t);
            return screen;
        }
    }

    private static synchronized void init(ClassLoader cl) throws Exception {
        if (ready) return;
        Class<?> screen = Class.forName("net.minecraft.class_437", false, cl), mc = Class.forName("net.minecraft.class_310", false, cl);
        Class<?> text = Class.forName("net.minecraft.class_2561", false, cl), click = Class.forName("net.minecraft.class_11909", false, cl), mouse = Class.forName("net.minecraft.class_11910", false, cl);
        widgetClass = Class.forName("net.minecraft.class_339", false, cl);
        children = screen.getMethod("method_25396");
        getMessage = widgetClass.getMethod("method_25369");
        onClick = widgetClass.getMethod("method_25348", click, boolean.class);
        fVisible = widgetClass.getField("field_22764");
        getString = text.getMethod("getString");
        getContent = text.getMethod("method_10851");
        translatable = Class.forName("net.minecraft.class_2588", false, cl);
        getKey = translatable.getMethod("method_11022");
        clickX = click.getMethod("comp_4798"); clickY = click.getMethod("comp_4799"); clickButton = click.getMethod("method_74245");
        newClick = click.getConstructor(double.class, double.class, mouse);
        newMouse = mouse.getConstructor(int.class, int.class);
        showsMenu = Class.forName("net.minecraft.class_433", false, cl).getMethod("method_53558");
        setScreen = mc.getMethod("method_1507", screen);
        fps = mc.getMethod("method_47599");
        serverEntry = mc.getMethod("method_1558");
        fPlayer = mc.getField("field_1724");
        uuid = Class.forName("net.minecraft.class_1297", false, cl).getMethod("method_5667");
        Class<?> gen = MethodHandles.privateLookupIn(screen, MethodHandles.lookup()).defineClass(screenBytes());
        make = gen.getConstructor(boolean.class);
        ready = true;
        System.out.println("[Orbit] pause menu ready");
    }

    private static java.lang.reflect.Method bgM;
    /** The blurred world behind the menu. Minecraft allows one blur per frame and throws on a second; another mod (or a
     *  screen drawn under this one) may already have blurred this frame, so that case just skips the blur instead of
     *  crashing the game ("Can only blur once per frame"). */
    public static void background(Object screen, Object ctx, int mx, int my, float delta) {
        try {
            if (bgM == null) { ClassLoader l = screen.getClass().getClassLoader(); bgM = Class.forName("net.minecraft.class_437", false, l).getMethod("method_25420", Class.forName("net.minecraft.class_332", false, l), int.class, int.class, float.class); }
            bgM.invoke(screen, ctx, mx, my, delta);
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (!(e.getCause() instanceof IllegalStateException)) throw new RuntimeException(e.getCause());
        } catch (Throwable t) { /* no background this frame */ }
    }

    /** net/minecraft/OrbitPauseScreen extends GameMenuScreen: blurred world, then Orbit draws; clicks go to Orbit. */
    private static byte[] screenBytes() {
        String self = "net/minecraft/OrbitPauseScreen", base = "net/minecraft/class_433", me = "orbit/agent/PauseMenu", ctx = "Lnet/minecraft/class_332;";
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, self, null, base, null);
        MethodVisitor m = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Z)V", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ILOAD, 1);
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, base, "<init>", "(Z)V", false);
        m.visitInsn(Opcodes.RETURN); m.visitMaxs(0, 0); m.visitEnd();
        // render: Screen.renderBackground (the world, blurred) then PauseMenu.render; the vanilla buttons are not drawn
        m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_25394", "(" + ctx + "IIF)V", null, null);
        m.visitCode();
        m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ALOAD, 1); m.visitVarInsn(Opcodes.ILOAD, 2); m.visitVarInsn(Opcodes.ILOAD, 3); m.visitVarInsn(Opcodes.FLOAD, 4);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, me, "background", "(Ljava/lang/Object;Ljava/lang/Object;IIF)V", false);
        m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ALOAD, 1); m.visitVarInsn(Opcodes.ILOAD, 2); m.visitVarInsn(Opcodes.ILOAD, 3);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, me, "render", "(Ljava/lang/Object;Ljava/lang/Object;II)V", false);
        m.visitInsn(Opcodes.RETURN); m.visitMaxs(0, 0); m.visitEnd();
        // the background is drawn once above (GameMenuScreen.renderBackground would draw it a second time)
        m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_25420", "(" + ctx + "IIF)V", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ALOAD, 1); m.visitVarInsn(Opcodes.ILOAD, 2); m.visitVarInsn(Opcodes.ILOAD, 3); m.visitVarInsn(Opcodes.FLOAD, 4);
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, base, "method_25420", "(" + ctx + "IIF)V", false);
        m.visitInsn(Opcodes.RETURN); m.visitMaxs(0, 0); m.visitEnd();
        // removed(): put the HUD back, then Minecraft's own
        m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_25432", "()V", null, null);
        m.visitCode();
        m.visitMethodInsn(Opcodes.INVOKESTATIC, me, "closed", "()V", false);
        m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, base, "method_25432", "()V", false);
        m.visitInsn(Opcodes.RETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_25402", "(Lnet/minecraft/class_11909;Z)Z", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ALOAD, 1);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, me, "mouseClicked", "(Ljava/lang/Object;Ljava/lang/Object;)Z", false);
        m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    // ------------------------------------------------------------------ drawing
    private record Hit(float x1, float y1, float x2, float y2, int id) {}
    private static final List<Hit> hits = new ArrayList<>();
    private static final int BACK = 1, OPTIONS = 2, ORBIT = 3, WARDROBE = 4, RANKED = 5, ADV = 6, STATS = 7, MODS = 8, LAN = 9, QUIT = 10, LOOKS = 11, MUSIC = 12;
    private static final float[] glow = new float[64];
    private static long opened, lastFrame;
    private static float u;
    private static final float[][] snow = new float[70][];

    // Light frosted glass, ink text: the one look for every card
    private static final int INK = 0xFF121317, INK2 = 0x99121317, INK3 = 0x66121317;
    private static void glass(float x1, float y1, float x2, float y2, float r) throws Exception {
        Ui.rrect(x1 - u * 0.5f, y1 - u * 0.5f, x2 + u * 0.5f, y2 + u * 0.5f, r + u * 0.5f, 0x38FFFFFF);   // soft rim
        Ui.rrect(x1, y1, x2, y2, r, 0xD6F4F5F7, 0xC8E6E9ED);
        Ui.rrect(x1 + r, y1, x2 - r, y1 + Math.max(0.5f, 1 / Ui.scale()), 0, 0xB3FFFFFF);       // top highlight
    }

    public static void render(Object self, Object ctx, int mx, int my) {
        try {
            if (!Hud.ensure(ctx)) throw new IllegalStateException("HUD not ready");
            Ui.frame(ctx);
            HudEditor.hideHud(true);   // as Wardrobe does: the HUD steps aside while the menu is up (set every frame, something resets it after open)
            float W = Hud.width(), H = Hud.height();
            u = Math.max(0.75f, Math.min(1.8f, Math.min(W / 640f, H / 360f)));
            long now = System.currentTimeMillis();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
            lastFrame = now;
            float in = ease(Math.min(1f, (now - opened) / 240f)), lift = (1 - in) * 10 * u;
            hits.clear();
            // the world stays bright; only a soft shade under the top bar and along the bottom so text reads
            Ui.rrect(0, 0, W, 34 * u, 0, (Math.round(0x8C * in) << 24), 0);
            Ui.rrect(0, H - 70 * u, W, H, 0, 0, (Math.round(0x59 * in) << 24));
            float prev = Ui.alpha; Ui.alpha = in;
            try {
                if (winter()) snowfall(0, 0, W, H, dt);
                topBar(self, W, mx, my, dt, lift);
                left(self, W, H, mx, my, dt, lift);
                right(self, W, H, mx, my, dt, lift);
                int f = 0; try { f = (Integer) fps.invoke(Hud.client()); } catch (Throwable ignored) {}
                Ui.text("ORBIT", 12 * u, H - 9 * u, 0xD9FFFFFF, 0.5f * u);
                Ui.text("Fabric 1.21.11  ·  " + f + " FPS", 12 * u + Ui.width("ORBIT", 0.5f * u) + 6 * u, H - 9 * u, 0x8CFFFFFF, 0.5f * u);
            } finally { Ui.alpha = prev; }
        } catch (Throwable t) {
            broken = true;
            System.out.println("[Orbit] pause menu draw error, back to Minecraft's: " + t);
            try { setScreen.invoke(Hud.client(), (Object) null); } catch (Throwable ignored) {}
        }
    }

    /** Wordmark left, tabs in the middle (each opens its screen), your name and a leave button right. */
    private static void topBar(Object self, float W, int mx, int my, float dt, float lift) throws Exception {
        float y = 9 * u - lift;
        Ui.text("ORBIT", 12 * u, y - 1.5f * u, 0xFFFFFFFF, 0.95f * u);
        String[] tabs = { "Game", "Options", "HUD", "Wardrobe", "Looks", "Ranked", "Stats" };
        int[] ids = { BACK, OPTIONS, ORBIT, WARDROBE, LOOKS, RANKED, STATS };
        float sc = 0.66f * u, gap = 15 * u, total = -gap;
        for (String t : tabs) total += Ui.width(t, sc) + gap;
        float x = W / 2 - total / 2;
        for (int i = 0; i < tabs.length; i++) {
            float w = Ui.width(tabs[i], sc);
            boolean over = mx >= x - 4 * u && mx <= x + w + 4 * u && my >= y - 5 * u && my <= y + 10 * u;
            float g = hover(ids[i], over, dt);
            boolean active = i == 0;
            Ui.text(tabs[i], x, y, active ? 0xFFFFFFFF : mix(0xB3FFFFFF, 0xFFFFFFFF, g), sc);
            if (active) Ui.rrect(x + w * 0.2f, y + 9 * u, x + w * 0.8f, y + 10 * u, 0.5f * u, 0xFFE8EAED);
            else if (g > 0.02f) Ui.rrect(x + w * 0.5f * (1 - g), y + 9 * u, x + w - w * 0.5f * (1 - g), y + 10 * u, 0.5f * u, mix(0x00E8EAED, 0x80E8EAED, g));
            hits.add(new Hit(x - 4 * u, y - 5 * u, x + w + 4 * u, y + 11 * u, ids[i]));
            x += w + gap;
        }
        // right: name chip, then a quiet X that leaves (Save and quit / Disconnect)
        String name = TitleMenu.name();
        float nx2 = W - 30 * u, nw = Ui.width(name, 0.62f * u) + 14 * u;
        Ui.rrect(nx2 - nw, y - 4 * u, nx2, y + 9 * u, 6.5f * u, 0x33FFFFFF);
        Ui.text(name, nx2 - nw + 7 * u, y, 0xF2FFFFFF, 0.62f * u);
        float qx1 = W - 24 * u, qy1 = y - 4 * u, qx2 = W - 11 * u, qy2 = y + 9 * u;
        boolean over = mx >= qx1 && mx <= qx2 && my >= qy1 && my <= qy2;
        float g = hover(QUIT, over, dt);
        Ui.rrect(qx1, qy1, qx2, qy2, 6.5f * u, mix(0x00FFFFFF, 0x33FFFFFF, g));
        float cx = (qx1 + qx2) / 2, cy = (qy1 + qy2) / 2, d = 2.6f * u, th = Math.max(0.6f, 0.7f * u);
        int c = mix(0xB3FFFFFF, 0xFFFFFFFF, g);
        Ui.line(cx - d, cy - d, cx + d, cy + d, th, c); Ui.line(cx - d, cy + d, cx + d, cy - d, th, c);
        hits.add(new Hit(qx1, qy1, qx2, qy2, QUIT));
    }

    /** Bottom left: now playing (when a song is on), frame time, where you are, and you with quick buttons. */
    private static void left(Object self, float W, float H, int mx, int my, float dt, float lift) throws Exception {
        float x1 = 12 * u, x2 = x1 + 150 * u, r = 7 * u, gap = 5 * u, y2 = H - 15 * u + lift;
        // you: name, and Mods / LAN / Advancements as small squares
        float py1 = y2 - 24 * u;
        glass(x1, py1, x1 + 80 * u, y2, r);
        Ui.text(Modules.fit(TitleMenu.name(), 66 * u, 0.62f * u), x1 + 8 * u, py1 + 5.5f * u, INK, 0.62f * u);
        Ui.text("You", x1 + 8 * u, py1 + 14 * u, INK2, 0.52f * u);
        glass(x1 + 84 * u, py1, x2, y2, r);
        List<Object[]> quick = new ArrayList<>();
        quick.add(new Object[] { ADV, "★", "Awards" });
        if (find(self, null, "Mods") != null) quick.add(new Object[] { MODS, "☰", "Mods" });
        if (find(self, "menu.shareToLan", null) != null) quick.add(new Object[] { LAN, "⇄", "LAN" });
        float qw = (x2 - x1 - 84 * u - 8 * u) / quick.size();
        for (int i = 0; i < quick.size(); i++) {
            float bx1 = x1 + 88 * u + i * qw, bx2 = bx1 + qw - 4 * u + 4 * u / quick.size();
            int id = (Integer) quick.get(i)[0];
            boolean over = mx >= bx1 && mx <= bx2 && my >= py1 + 4 * u && my <= y2 - 4 * u;
            float g = hover(id, over, dt);
            if (g > 0.02f) Ui.rrect(bx1, py1 + 4 * u, bx2, y2 - 4 * u, 5 * u, mix(0x00121317, 0x14121317, g));
            String s = (String) quick.get(i)[1];
            String lb = (String) quick.get(i)[2];
            Ui.text(s, (bx1 + bx2) / 2 - Ui.width(s, 0.66f * u) / 2, py1 + 5 * u, INK, 0.66f * u);
            Ui.text(lb, (bx1 + bx2) / 2 - Ui.width(lb, 0.44f * u) / 2, py1 + 14.5f * u, INK2, 0.44f * u);
            hits.add(new Hit(bx1, py1 + 4 * u, bx2, y2 - 4 * u, id));
        }
        // where you are
        float wy2 = py1 - gap, wy1 = wy2 - 18 * u;
        glass(x1, wy1, x2, wy2, r);
        String[] where = where();
        Ui.text(Modules.fit(where[1], 134 * u, 0.58f * u), x1 + 8 * u, wy1 + 6.5f * u, INK2, 0.58f * u);
        // frame time
        int f = 0; try { f = (Integer) fps.invoke(Hud.client()); } catch (Throwable ignored) {}
        float fy2 = wy1 - gap, fy1 = fy2 - 18 * u;
        glass(x1, fy1, x2, fy2, r);
        Ui.text(f + " FPS", x1 + 8 * u, fy1 + 6.5f * u, INK, 0.62f * u);
        String ms = f > 0 ? String.format("%.1f ms", 1000f / f) : "";
        Ui.text(ms, x2 - 8 * u - Ui.width(ms, 0.58f * u), fy1 + 6.8f * u, INK2, 0.58f * u);
        // now playing
        if (Music.live()) {
            float my2 = fy1 - gap, my1 = my2 - 38 * u;
            glass(x1, my1, x2, my2, r);
            Ui.text(Modules.fit(Music.title(), 106 * u, 0.64f * u), x1 + 8 * u, my1 + 7 * u, INK, 0.64f * u);
            Ui.text(Modules.fit(Music.artist(), 106 * u, 0.54f * u), x1 + 8 * u, my1 + 16 * u, INK2, 0.54f * u);
            double len = Music.length(), pos = Music.position();
            float bx1 = x1 + 8 * u, bx2 = x2 - 8 * u, by = my2 - 8 * u;
            Ui.rrect(bx1, by, bx2, by + 1.6f * u, 0.8f * u, 0x26121317);
            if (len > 0) Ui.rrect(bx1, by, bx1 + (bx2 - bx1) * (float) Math.min(1, pos / len), by + 1.6f * u, 0.8f * u, INK);
            // play / pause disc
            float cx = x2 - 16 * u, cy = my1 + 13 * u, rr = 8 * u;
            boolean over = mx >= cx - rr && mx <= cx + rr && my >= cy - rr && my <= cy + rr;
            float g = hover(MUSIC, over, dt);
            Ui.rrect(cx - rr, cy - rr, cx + rr, cy + rr, rr, mix(0xFF121317, 0xFF2A2C31, g));
            String s = Music.playing() ? "❚❚" : "▶";
            float ss = Music.playing() ? 0.42f * u : 0.6f * u;
            Ui.text(s, cx - Ui.width(s, ss) / 2 + (Music.playing() ? 0 : 0.5f * u), cy - 3.2f * ss / 0.6f, 0xFFE8EAED, ss);
            hits.add(new Hit(cx - rr, cy - rr, cx + rr, cy + rr, MUSIC));
        }
    }

    /** Bottom right: the world or server card with the big Resume button. */
    private static void right(Object self, float W, float H, int mx, int my, float dt, float lift) throws Exception {
        float x2 = W - 12 * u, x1 = x2 - 178 * u, y2 = H - 15 * u + lift, y1 = y2 - 112 * u, pad = 8 * u, r = 8 * u;
        glass(x1, y1, x2, y2, r);
        boolean sp = find(self, "menu.returnToMenu", null) != null;
        // segmented Singleplayer / Multiplayer (shows which one you are in)
        float sy1 = y1 + pad, sy2 = sy1 + 15 * u, mid = (x1 + x2) / 2;
        Ui.rrect(x1 + pad, sy1, x2 - pad, sy2, 5 * u, 0x1A121317);
        float ax1 = sp ? x1 + pad + 1.5f * u : mid, ax2 = sp ? mid : x2 - pad - 1.5f * u;
        Ui.rrect(ax1, sy1 + 1.5f * u, ax2, sy2 - 1.5f * u, 4 * u, 0xFF121317);
        float ls = 0.6f * u;
        Ui.text("Singleplayer", (x1 + pad + mid) / 2 - Ui.width("Singleplayer", ls) / 2, sy1 + 4.6f * u, sp ? 0xFFE8EAED : INK2, ls);
        Ui.text("Multiplayer", (mid + x2 - pad) / 2 - Ui.width("Multiplayer", ls) / 2, sy1 + 4.6f * u, sp ? INK2 : 0xFFE8EAED, ls);
        // where
        String[] where = where();
        float ty = sy2 + 9 * u;
        Ui.text(Modules.fit(where[0].toUpperCase(), x2 - x1 - 2 * pad, 0.9f * u), x1 + pad, ty, INK, 0.9f * u);
        Ui.text(sp ? "Paused  ·  your world waits" : "Paused  ·  the server keeps going", x1 + pad, ty + 12 * u, INK2, 0.56f * u);
        // Resume (big, ink) + Open to LAN / Options square
        float by2 = y2 - 26 * u, by1 = by2 - 30 * u, sq = 40 * u;
        boolean over = mx >= x1 + pad && mx <= x2 - pad - sq - 4 * u && my >= by1 && my <= by2;
        float g = hover(BACK, over, dt);
        Ui.rrect(x1 + pad, by1, x2 - pad - sq - 4 * u, by2, 6 * u, mix(0xFF121317, 0xFF24262B, g), mix(0xFF1B1D21, 0xFF2E3036, g));
        if (winter()) Ui.rrect(x1 + pad + 6 * u, by2 - 1.6f * u, x2 - pad - sq - 10 * u, by2 - 0.8f * u, 0, 0xB3D97F7B);   // a soft candy-cane edge in winter
        Ui.text("Resume", x1 + pad + 10 * u, by1 + 7 * u, 0xFFF4F5F7, 0.95f * u);
        Ui.text("Back to the game", x1 + pad + 10 * u, by1 + 19 * u, 0x8CF4F5F7, 0.5f * u);
        String esc = "ESC";
        float ew = Ui.width(esc, 0.48f * u) + 7 * u, ex2 = x2 - pad - sq - 10 * u, ecy = (by1 + by2) / 2;
        Ui.rrect(ex2 - ew, ecy - 5 * u, ex2, ecy + 5 * u, 3 * u, 0x2EFFFFFF);
        Ui.text(esc, ex2 - ew + 3.5f * u, ecy - 1.7f * u, 0xCCF4F5F7, 0.48f * u);
        hits.add(new Hit(x1 + pad, by1, x2 - pad - sq - 4 * u, by2, BACK));
        boolean lan = find(self, "menu.shareToLan", null) != null;
        int sid = lan ? LAN : OPTIONS;
        float qx1 = x2 - pad - sq;
        over = mx >= qx1 && mx <= x2 - pad && my >= by1 && my <= by2;
        g = hover(sid + 20, over, dt);
        Ui.rrect(qx1, by1, x2 - pad, by2, 6 * u, mix(0xFFFFFFFF, 0xFFF4F5F7, g));
        String ic = lan ? "⇄" : "⚙", lb = lan ? "Host" : "Options";
        Ui.text(ic, qx1 + sq / 2 - Ui.width(ic, 0.85f * u) / 2, by1 + 6 * u, INK, 0.85f * u);
        Ui.text(lb, qx1 + sq / 2 - Ui.width(lb, 0.5f * u) / 2, by1 + 19 * u, INK2, 0.5f * u);
        hits.add(new Hit(qx1, by1, x2 - pad, by2, sid));
        // footer: quiet links
        float fy = y2 - 15 * u;
        Ui.rrect(x1 + pad, fy - 4 * u, x2 - pad, fy - 4 * u + Math.max(0.5f, 1 / Ui.scale()), 0, 0x1A121317);
        String[] links = { "Advancements", "Statistics", sp ? "Save and quit" : "Disconnect" };
        int[] lid = { ADV, STATS, QUIT };
        float lx = x1 + pad;
        for (int i = 0; i < links.length; i++) {
            float w = Ui.width(links[i], 0.54f * u);
            boolean o = mx >= lx - 2 * u && mx <= lx + w + 2 * u && my >= fy - 3 * u && my <= fy + 8 * u;
            float lg = hover(lid[i] + 40, o, dt);
            Ui.text(links[i], lx, fy, mix(INK2, INK, lg), 0.54f * u);
            hits.add(new Hit(lx - 2 * u, fy - 3 * u, lx + w + 2 * u, fy + 8 * u, lid[i]));
            lx += w + 10 * u;
        }
    }

    private static float hover(int id, boolean over, float dt) {
        glow[id] += ((over ? 1 : 0) - glow[id]) * Math.min(1, dt * 14);
        return glow[id];
    }

    private static boolean winter() { java.time.LocalDate d = java.time.LocalDate.now(); return d.getMonthValue() == 12 || (d.getMonthValue() == 1 && d.getDayOfMonth() <= 6); }
    private static void snowfall(float x1, float y1, float x2, float y2, float dt) throws Exception {
        java.util.Random r = java.util.concurrent.ThreadLocalRandom.current();
        for (int i = 0; i < snow.length; i++) {
            float[] s = snow[i];
            if (s == null || s[1] > y2) { s = snow[i] = new float[] { x1 + r.nextFloat() * (x2 - x1), s == null ? y1 + r.nextFloat() * (y2 - y1) : y1 - 4, 10 + r.nextFloat() * 22, r.nextFloat() * 6.28f, 0.6f + r.nextFloat() * 1.1f }; }
            s[1] += s[2] * dt * u; s[3] += dt; float x = s[0] + (float) Math.sin(s[3]) * 4 * u, d = s[4] * u;
            Ui.rrect(x - d / 2, s[1] - d / 2, x + d / 2, s[1] + d / 2, d / 2, 0x8CF7F9FB);
        }
    }

    /** { where you are, details } */
    private static String[] where() {
        try {
            Object mc = Hud.client(), e = serverEntry.invoke(mc);
            if (e != null) {
                String name = (String) e.getClass().getField("field_3752").get(e), addr = (String) e.getClass().getField("field_3761").get(e);
                Object pl = fPlayer.get(mc);
                int ping = pl == null ? -1 : Hud.pingOf((java.util.UUID) uuid.invoke(pl));
                return new String[] { name == null || name.isBlank() ? addr : name, addr + (ping >= 0 ? "  ·  " + ping + " ms" : "") };
            }
        } catch (Throwable ignored) {}
        try {
            Object srv = Refl.method(Hud.client(), "method_1576").invoke(Hud.client());
            if (srv != null) {
                Object props = Refl.method(srv, "method_27728").invoke(srv);
                String n = (String) Refl.method(props, "method_150").invoke(props);
                if (n != null && !n.isBlank()) return new String[] { n, "Singleplayer  ·  " + n };
            }
        } catch (Throwable ignored) {}
        return new String[] { "Singleplayer", "Your world is paused" };
    }

    /** The hidden vanilla (or mod) button by translation key, or by its text. */
    private static Object find(Object self, String key, String text) {
        try {
            for (Object c : (List<?>) children.invoke(self)) {
                if (!widgetClass.isInstance(c) || !fVisible.getBoolean(c)) continue;
                Object msg = getMessage.invoke(c);
                if (key != null) {
                    Object content = getContent.invoke(msg);
                    if (translatable.isInstance(content) && key.equals(getKey.invoke(content))) return c;
                }
                if (text != null && text.equals(((String) getString.invoke(msg)).trim())) return c;
            }
        } catch (Throwable ignored) {}
        return null;
    }
    private static boolean press(Object self, String key, String text) throws Exception {
        Object b = find(self, key, text);
        if (b == null) return false;
        onClick.invoke(b, newClick.newInstance(0.0, 0.0, newMouse.newInstance(0, 0)), false);
        return true;
    }

    public static boolean mouseClicked(Object self, Object click) {
        try {
            if ((Integer) clickButton.invoke(click) != 0) return true;
            double x = (Double) clickX.invoke(click), y = (Double) clickY.invoke(click);
            int id = -1;
            for (Hit h : hits) if (x >= h.x1 && x <= h.x2 && y >= h.y1 && y <= h.y2) { id = h.id; break; }
            switch (id) {
                case BACK -> { if (!press(self, "menu.returnToGame", null)) setScreen.invoke(Hud.client(), (Object) null); }
                case OPTIONS -> press(self, "menu.options", null);
                case ADV -> press(self, "gui.advancements", null);
                case STATS -> press(self, "gui.stats", null);
                case LAN -> press(self, "menu.shareToLan", null);
                case MODS -> press(self, null, "Mods");
                case QUIT -> { if (!press(self, "menu.returnToMenu", null)) press(self, "menu.disconnect", null); }
                case ORBIT -> HudEditor.openFromMenu();
                case WARDROBE -> Wardrobe.open();
                case LOOKS -> Looks.open(0);
                case RANKED -> RankedView.open();
                case MUSIC -> Music.command("toggle");
                default -> {}
            }
        } catch (Throwable t) { System.out.println("[Orbit] pause menu click: " + t); }
        return true;
    }

    public static void closed() { HudEditor.hideHud(false); }

    /** Test only (-Dorbit.test.screen=pause): opens Minecraft's game menu, which the setScreen hook turns into this one. */
    static void testOpen() {
        try {
            Object mc = Hud.client();
            Object vanilla = Class.forName("net.minecraft.class_433", false, mc.getClass().getClassLoader()).getConstructor(boolean.class).newInstance(true);
            mc.getClass().getMethod("method_1507", Class.forName("net.minecraft.class_437", false, mc.getClass().getClassLoader())).invoke(mc, vanilla);
        } catch (Throwable t) { System.out.println("[Orbit] pause test open failed: " + t); }
    }

    private static float ease(float t) { return 1 - (float) Math.pow(1 - t, 3); }
    private static int mix(int a, int b, float t) {
        int r = 0;
        for (int s = 0; s < 32; s += 8) { int ca = (a >>> s) & 255, cb = (b >>> s) & 255; r |= Math.round(ca + (cb - ca) * t) << s; }
        return r;
    }
}
