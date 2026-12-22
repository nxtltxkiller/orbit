package orbit.agent;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Orbit's in-game HUD editor, Lunar style: Right Shift in a world opens it over the live game.
 * Drag a module to move it, drag its corner or scroll over it to resize, right-click to hide,
 * click a name in the centre list to show or hide it, arrows nudge, Esc or Right Shift saves.
 *
 * Minecraft screens must extend Screen, which lives in Fabric's class loader, so the screen class
 * is generated here with ASM and defined next to Screen (net/minecraft/OrbitHudScreen). It only
 * forwards to the static methods below. The layout is Hud's; saving writes the same
 * config/orbit/hud.properties the launcher edits.
 */
public final class HudEditor {
    private HudEditor() {}

    private static final int KEY_ESC = 256, KEY_RSHIFT = 344, KEY_RIGHT = 262, KEY_LEFT = 263, KEY_DOWN = 264, KEY_UP = 265;

    private static boolean ready, broken;
    private static Constructor<?> make;
    private static Method setScreen, literal, clickX, clickY, clickButton, keyCode, keyMods;
    private static Field currentScreen, player;
    private static long openedAt;

    // ------------------------------------------------------------------ opening (Keyboard.onKey)
    public static void key(int action, Object keyInput) {
        Fx.key(action, keyInput);   // Snaplook (hold), Stopwatch, Auto Text, F2 screenshot copy
        Pets.key(action, keyInput);
        Slash.key(action, keyInput);   // karambit inspect   // the emote wheel needs presses and releases
        if (action == 0 && Hud.zooming && ready && keyInput != null) try { if ((Integer) keyCode.invoke(keyInput) == 67) Hud.zoomKey(false); } catch (Throwable ignored) {}   // C let go, also under a screen
        if (action != 1 || keyInput == null || broken || !Hud.ready()) return;
        try {
            if (!ready) init(keyInput.getClass().getClassLoader());
            int key = (Integer) keyCode.invoke(keyInput);
            if (key == 67 && currentScreen.get(Hud.client()) == null) Hud.zoomKey(true);
            if (currentScreen.get(Hud.client()) == null && Clip.key(key)) return;   // Clips: save the last moments (Orbit's replay buffer)   // C: hold to zoom (Zoom module)
            if (currentScreen.get(Hud.client()) == null && Music.key(key)) return;   // Now Playing: numpad play/pause/next/prev
            if (currentScreen.get(Hud.client()) == null && key == (int) Hud.f("profile", "key", 334)) { Hud.cycleProfile(); return; }   // Numpad +: next HUD profile
            int abKey = (int) Hud.f("fpsab", "key", 0);   // FPS A/B test (Exp): unbound until set on its card
            if (abKey > 0 && key == abKey && currentScreen.get(Hud.client()) == null) { Exp.abToggle(); return; }
            if (key == Ai.KEY) { if (currentScreen.get(Hud.client()) == null) Ai.toggle(); return; }
            if (key == Grinder.KEY) { Grinder.toggle(); return; }
            if (currentScreen.get(Hud.client()) == null && key == Minimap.key() && Minimap.enabled()) { Minimap.openFull(); return; }   // comma: the full map
            if (currentScreen.get(Hud.client()) == null && Waypoints.hotkey(player.get(Hud.client()), key, (Integer) keyMods.invoke(keyInput))) return;   // N menu, J add, M mark, hide/delete/sneak/sign keys
            if (key == Hud.BOT_INV_KEY) { if (currentScreen.get(Hud.client()) == null) Hud.botInv = !Hud.botInv; return; }   // U: bot inventory   // F9, even with its trade screen open ("No bot" only turns off F8)
            if (key != (int) Hud.f("editor", "key", KEY_RSHIFT)) return;
            Object mc = Hud.client();
            if (currentScreen.get(mc) != null || player.get(mc) == null) return;
            Hud.editing = true;
            openedAt = System.currentTimeMillis();
            selected = null;
            panelHidden = false; hostMsg = null;
            Modules.query = "";
            Modules.opened();
            setScreen.invoke(mc, make.newInstance(literal.invoke(null, "Orbit HUD")));
        } catch (Throwable t) {
            broken = true;
            Hud.editing = false;
            System.out.println("[Orbit] HUD editor off: " + t);
            t.printStackTrace(System.out);
        }
    }

    private static void init(ClassLoader cl) throws Exception {
        Class<?> screen = Class.forName("net.minecraft.class_437", false, cl);
        Class<?> text = Class.forName("net.minecraft.class_2561", false, cl);
        Class<?> mc = Class.forName("net.minecraft.class_310", false, cl);
        Class<?> click = Class.forName("net.minecraft.class_11909", false, cl);
        Class<?> keyInput = Class.forName("net.minecraft.class_11908", false, cl);
        setScreen = mc.getMethod("method_1507", screen);
        currentScreen = mc.getField("field_1755");
        player = mc.getField("field_1724");
        literal = text.getMethod("method_43470", String.class);
        clickX = click.getMethod("comp_4798"); clickY = click.getMethod("comp_4799"); clickButton = click.getMethod("method_74245");
        keyCode = keyInput.getMethod("comp_4795"); keyMods = keyInput.getMethod("comp_4797");
        Class<?> generated = MethodHandles.privateLookupIn(screen, MethodHandles.lookup()).defineClass(screenClass());
        make = generated.getConstructor(text);
        ready = true;
        System.out.println("[Orbit] HUD editor ready (Right Shift in a world)");
    }

    /** net/minecraft/OrbitHudScreen extends Screen; every override forwards to HudEditor. */
    private static byte[] screenClass() {
        String self = "net/minecraft/OrbitHudScreen", base = "net/minecraft/class_437", ed = "orbit/agent/HudEditor";
        String ctx = "Lnet/minecraft/class_332;", click = "Lnet/minecraft/class_11909;";
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, self, null, base, null);
        MethodVisitor m = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Lnet/minecraft/class_2561;)V", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ALOAD, 1);
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, base, "<init>", "(Lnet/minecraft/class_2561;)V", false);
        m.visitInsn(Opcodes.RETURN); m.visitMaxs(0, 0); m.visitEnd();
        // render / renderBackground (no blur: the game stays visible under the editor)
        forward(cw, "method_25394", "(" + ctx + "IIF)V", "render", "(Ljava/lang/Object;IIF)V", new int[] {Opcodes.ALOAD, Opcodes.ILOAD, Opcodes.ILOAD, Opcodes.FLOAD}, Opcodes.RETURN);
        forward(cw, "method_25420", "(" + ctx + "IIF)V", "background", "(Ljava/lang/Object;IIF)V", new int[] {Opcodes.ALOAD, Opcodes.ILOAD, Opcodes.ILOAD, Opcodes.FLOAD}, Opcodes.RETURN);
        forward(cw, "method_25402", "(" + click + "Z)Z", "mouseClicked", "(Ljava/lang/Object;Z)Z", new int[] {Opcodes.ALOAD, Opcodes.ILOAD}, Opcodes.IRETURN);
        forward(cw, "method_25403", "(" + click + "DD)Z", "mouseDragged", "(Ljava/lang/Object;DD)Z", new int[] {Opcodes.ALOAD, Opcodes.DLOAD, Opcodes.DLOAD}, Opcodes.IRETURN);
        forward(cw, "method_25406", "(" + click + ")Z", "mouseReleased", "(Ljava/lang/Object;)Z", new int[] {Opcodes.ALOAD}, Opcodes.IRETURN);
        forward(cw, "method_25401", "(DDDD)Z", "mouseScrolled", "(DDDD)Z", new int[] {Opcodes.DLOAD, Opcodes.DLOAD, Opcodes.DLOAD, Opcodes.DLOAD}, Opcodes.IRETURN);
        forward(cw, "method_25404", "(Lnet/minecraft/class_11908;)Z", "keyPressed", "(Ljava/lang/Object;)Z", new int[] {Opcodes.ALOAD}, Opcodes.IRETURN);
        forward(cw, "method_25432", "()V", "removed", "()V", new int[] {}, Opcodes.RETURN);
        m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_25421", "()Z", null, null);   // shouldPause: no, keep the game live
        m.visitCode(); m.visitInsn(Opcodes.ICONST_0); m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void forward(ClassWriter cw, String name, String desc, String target, String targetDesc, int[] loads, int ret) {
        MethodVisitor m = cw.visitMethod(Opcodes.ACC_PUBLIC, name, desc, null, null);
        m.visitCode();
        int slot = 1;
        for (int op : loads) { m.visitVarInsn(op, slot); slot += op == Opcodes.DLOAD || op == Opcodes.LLOAD ? 2 : 1; }
        m.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/HudEditor", target, targetDesc, false);
        m.visitInsn(ret);
        m.visitMaxs(0, 0);
        m.visitEnd();
    }

    // ------------------------------------------------------------------ state
    private static String hover, drag;
    static String selected;
    private static boolean resizing;
    private static float[] start;
    private static double sx, sy;
    private static float guideX = Float.NaN, guideY = Float.NaN;

    // ------------------------------------------------------------------ drawing
    public static void background(Object ctx, int mx, int my, float delta) {
        try { Hud.fillOn(ctx, 0, 0, Hud.width(), Hud.height(), 0x22000000); } catch (Throwable ignored) {}
    }

    public static void render(Object ctx, int mx, int my, float delta) {
        long c0 = Cost.start();
        try { render0(ctx, mx, my, delta); } finally { Cost.end("hud editor", c0); }
    }
    private static void render0(Object ctx, int mx, int my, float delta) {
        try {
            if (drag == null) hover = hit(mx, my);
            hideHud(drag == null && !panelHidden);   // the HUD (Gnetum caches it on top) would show through the panel
            if (drag == null && !panelHidden) panel(ctx, mx, my);   // hidden while dragging so it never covers the drop spot
            else arrange(ctx, mx, my);
        } catch (Throwable t) {
            System.out.println("[Orbit] HUD editor draw error: " + t);
        }
    }

    // ------------------------------------------------------------------ arranging: hairlines, the name of the one in hand, and a way out
    static boolean arranging() { return Hud.editing && panelHidden; }
    private static final List<Object[]> bar = new ArrayList<>();   // {x1, x2, y1, y2, what}
    private static String barHover;
    private static void arrange(Object ctx, int mx, int my) throws Exception {
        int W = Hud.width(), H = Hud.height(); Ui.frame(ctx);
        if (!Float.isNaN(guideX)) Ui.rrect(guideX - 0.25f, 0, guideX + 0.5f, H, 0, 0xE6FFFFFF);
        if (!Float.isNaN(guideY)) Ui.rrect(0, guideY - 0.25f, W, guideY + 0.5f, 0, 0xE6FFFFFF);
        String hand = drag != null ? drag : hover != null && barHover == null ? hover : selected;
        for (Map.Entry<String, float[]> e : Hud.boxes.entrySet()) {
            float[] b = e.getValue(); float x1 = b[0] - 1, y1 = b[1] - 1, x2 = b[0] + b[2] * b[4] + 1, y2 = b[1] + b[3] * b[4] + 1; boolean hot = e.getKey().equals(hand);
            if (hot) Ui.rrect(x1, y1, x2, y2, 0, 0x14FFFFFF);
            line(x1, y1, x2, y2, hot ? 0xFFFFFFFF : 0x4DFFFFFF, hot ? 0.75f : 0.4f);
        }
        float[] b = hand == null ? null : Hud.boxes.get(hand);
        if (b != null) {   // its corner to pull, its name and size
            float x1 = b[0] - 1, y1 = b[1] - 1, x2 = b[0] + b[2] * b[4] + 1, y2 = b[1] + b[3] * b[4] + 1;
            Ui.rrect(x2 - 2, y2 - 2, x2 + 2, y2 + 2, 1, 0xFF0D0E11); Ui.rrect(x2 - 1.4f, y2 - 1.4f, x2 + 1.4f, y2 + 1.4f, 0.6f, 0xFFFFFFFF);
        }
        bar.clear();
        if (drag == null) {
            // the one under the mouse (or picked) and its size, else how this works
            String t = "Drag to move, scroll to resize, right-click for settings"; float tw = Ui.width(t, 0.6f), w = tw + 24 + 46 + 40, x = W / 2f - w / 2, y = Math.round(H * 0.70f);
            Ui.rrect(x - 0.5f, y - 0.5f, x + w + 0.5f, y + 21.5f, 5.5f, 0x1FFFFFFF); Ui.rrect(x, y, x + w, y + 21, 5, Win.BODY);
            if (b == null) Ui.text(t, x + 9, Win.mid(y + 10.5f, 0.6f), Win.SOFT, 0.6f);
            else {
                String n = name(hand), s = Math.round(b[4] * 100) + "%", k = Ui.width(n, 0.64f) + Ui.width(s, 0.6f) < tw - Ui.width("Scroll to resize, right-click for settings", 0.56f) - 12 ? "Scroll to resize, right-click for settings" : "Right-click for settings";
                Ui.text(n, x + 9, Win.mid(y + 10.5f, 0.64f), 0xFFFFFFFF, 0.64f); Ui.text(s, x + 14 + Ui.width(n, 0.64f), Win.mid(y + 10.5f, 0.6f), Win.QUIET, 0.6f);
                Ui.text(k, x + 9 + tw - Ui.width(k, 0.56f), Win.mid(y + 10.5f, 0.56f), Win.QUIET, 0.56f);
            }
            float bx = x + tw + 17; bx = barButton("Modules", bx, y + 4, 46, mx, my); barButton("Done", bx, y + 4, 36, mx, my);
        }
        barHover = null; for (Object[] k : bar) if (mx >= (Float) k[0] && mx < (Float) k[1] && my >= (Float) k[2] && my < (Float) k[3]) barHover = (String) k[4];
    }
    private static float barButton(String t, float x, float y, float w, int mx, int my) throws Exception {
        float h = Win.hov("bar" + t, t.equals(barHover), 0.016f);
        Ui.rrect(x, y, x + w, y + 13, 3, Win.mix(0xFF23252B, 0xFF30333B, h)); Win.centre(t, x + w / 2, Win.mid(y + 6.5f, 0.6f), Win.mix(Win.ACC, 0xFFFFFFFF, h), 0.6f);
        bar.add(new Object[] { x, x + w, y, y + 13, t });
        return x + w + 4;
    }
    private static void line(float x1, float y1, float x2, float y2, int c, float t) throws Exception {
        Ui.rrect(x1, y1, x2, y1 + t, 0, c); Ui.rrect(x1, y2 - t, x2, y2, 0, c); Ui.rrect(x1, y1 + t, x1 + t, y2 - t, 0, c); Ui.rrect(x2 - t, y1 + t, x2, y2 - t, 0, c);
    }

    // The panel itself is Modules (the module browser); this class keeps the screen and the on-screen HUD dragging.
    static boolean panelHidden, binding;
    static String hostMsg;           // what the last Orbit action said (Host world, FSR, HUD preset)
    static String bindTo = "pets";   // which key the next press sets: "pets", "karambit" or "waypoints"
    static void close() { try { setScreen.invoke(Hud.client(), (Object) null); } catch (Throwable t) { System.out.println("[Orbit] HUD editor close: " + t); } }
    private static void panel(Object ctx, int mx, int my) throws Exception { Modules.draw(ctx, mx, my); }

    /** From the pause menu's "Orbit HUD" tile: the same as pressing Right Shift in game. */
    static void openFromMenu() {
        try {
            Object mc = Hud.client();
            if (!ready) init(mc.getClass().getClassLoader());
            Hud.editing = true;
            openedAt = System.currentTimeMillis();
            selected = null;
            panelHidden = false; hostMsg = null;
            Modules.query = "";
            Modules.opened();
            setScreen.invoke(mc, make.newInstance(literal.invoke(null, "Orbit HUD")));
        } catch (Throwable t) { Hud.editing = false; System.out.println("[Orbit] HUD editor from menu: " + t); }
    }

    /** Test only (-Dorbit.test.screen=hud): opens the panel without a key press. */
    static void testOpen() {
        try {
            Object mc = Hud.client();
            if (!ready) init(mc.getClass().getClassLoader());
            Hud.editing = true;
            openedAt = System.currentTimeMillis();
            Modules.opened();
            String cat = System.getProperty("orbit.test.cat");   // test only: which category to show
            if (cat != null) Modules.cat = Integer.parseInt(cat);
            Modules.cfg = System.getProperty("orbit.test.cfg"); panelHidden = Boolean.getBoolean("orbit.test.arrange");
            setScreen.invoke(mc, make.newInstance(literal.invoke(null, "Orbit HUD")));
        } catch (Throwable t) { System.out.println("[Orbit] test open failed: " + t); }
    }

    /** A short readable name for a GLFW key code. */
    static String keyName(int k) {
        if (k >= 65 && k <= 90) return String.valueOf((char) k);
        if (k >= 48 && k <= 57) return String.valueOf((char) k);
        if (k >= 290 && k <= 314) return "F" + (k - 289);
        return switch (k) {
            case 0 -> "None"; case 61 -> "="; case 268 -> "Home"; case 44 -> ","; case 46 -> "."; case 261 -> "Del"; case 260 -> "Ins";
            case 32 -> "Space"; case 340 -> "LShift"; case 344 -> "RShift"; case 341 -> "LCtrl"; case 345 -> "RCtrl";
            case 342 -> "LAlt"; case 346 -> "RAlt"; case 258 -> "Tab"; case 280 -> "Caps"; case 96 -> "`";
            case 320, 321, 322, 323, 324, 325, 326, 327, 328, 329 -> "Num" + (k - 320);
            default -> "#" + k;
        };
    }

    private static String name(String id) {
        for (int i = 0; i < Hud.IDS.length; i++) if (Hud.IDS[i].equals(id)) return Hud.NAMES[i];
        return id;
    }

    /** Topmost module under the point (modules drawn later are on top). */
    private static String hit(double x, double y) {
        String found = null;
        for (Map.Entry<String, float[]> e : Hud.boxes.entrySet()) {
            float[] b = e.getValue();
            if (x >= b[0] - 1 && x <= b[0] + b[2] * b[4] + 1 && y >= b[1] - 1 && y <= b[1] + b[3] * b[4] + 1) found = e.getKey();
        }
        return found;
    }

    private static boolean onCorner(String id, double x, double y) {
        float[] b = Hud.boxes.get(id);
        return b != null && Math.abs(x - (b[0] + b[2] * b[4])) <= 3 && Math.abs(y - (b[1] + b[3] * b[4])) <= 3;
    }

    // ------------------------------------------------------------------ input
    public static boolean mouseClicked(Object click, boolean doubled) {
        try {
            double x = (Double) clickX.invoke(click), y = (Double) clickY.invoke(click);
            int button = (Integer) clickButton.invoke(click);
            binding = false;   // a click instead of a key: they changed their mind
            if (!panelHidden) { if (!Modules.click(x, y, button)) Modules.requestClose(); return true; }   // beside the menu: close it, like the other screens
            if (panelHidden && barHover != null) { if (barHover.equals("Done")) { Hud.save(); close(); } else panelHidden = false; barHover = null; return true; }
            String id = selected != null && onCorner(selected, x, y) ? selected : hit(x, y);
            if (id == null) { selected = null; return true; }
            if (button == 1) { selected = null; panelHidden = false; Modules.page(id); return true; }
            if (button != 0) return true;
            selected = drag = id;
            resizing = onCorner(id, x, y);
            start = Hud.boxes.get(id).clone();
            sx = x; sy = y;
        } catch (Throwable t) { System.out.println("[Orbit] HUD editor click error: " + t); }
        return true;
    }

    public static boolean mouseDragged(Object click, double dx, double dy) {
        if (drag == null || start == null) return true;
        try {
            double x = (Double) clickX.invoke(click), y = (Double) clickY.invoke(click);
            float w = start[2], h = start[3];
            if (resizing) {
                float sc = (float) Math.max((x - start[0]) / w, (y - start[1]) / h);
                sc = Math.round(Math.max(0.5f, Math.min(4f, sc)) * 20) / 20f;
                setBox(drag, start[0], start[1], w, h, sc);
            } else {
                float[] p = snap(drag, (float) (start[0] + x - sx), (float) (start[1] + y - sy), w * start[4], h * start[4]);
                setBox(drag, Math.round(p[0] * 2) / 2f, Math.round(p[1] * 2) / 2f, w, h, start[4]);
            }
        } catch (Throwable t) { System.out.println("[Orbit] HUD editor drag error: " + t); }
        return true;
    }

    public static boolean mouseReleased(Object click) {
        if (drag != null) { drag = null; guideX = guideY = Float.NaN; Hud.save(); }
        return true;
    }

    public static boolean mouseScrolled(double mx, double my, double h, double v) {
        if (!panelHidden) { Modules.scroll(mx, my, v); return true; }
        String id = hit(mx, my);
        if (id == null || v == 0) return true;
        float[] b = Hud.boxes.get(id);
        float sc = Math.round(Math.max(0.5f, Math.min(4f, b[4] + (float) Math.signum(v) * 0.05f)) * 20) / 20f;
        float cx = b[0] + b[2] * b[4] / 2, cy = b[1] + b[3] * b[4] / 2;   // grow around the centre
        setBox(id, cx - b[2] * sc / 2, cy - b[3] * sc / 2, b[2], b[3], sc);
        selected = id;
        Hud.save();
        return true;
    }

    public static boolean keyPressed(Object keyInput) {
        try {
            int key = (Integer) keyCode.invoke(keyInput);
            boolean shift = ((Integer) keyMods.invoke(keyInput) & 1) != 0;
            if (binding) {   // the next key opens the emote wheel (Esc keeps the old one)
                binding = false;
                if (key != KEY_ESC && key > 0) { Hud.put(bindTo, "key", key); Hud.save(); }
                return true;
            }
            if (key == 258) { panelHidden = !panelHidden; return true; }   // Tab: hide the panel to reach modules under it
            if (!panelHidden && key != (int) Hud.f("editor", "key", KEY_RSHIFT) && Modules.key(key)) return true;   // type to search (never eats the editor key)
            if (key == KEY_ESC && panelHidden) { panelHidden = false; return true; }   // Esc in Edit HUD: back to the modules
            if (key == KEY_ESC || key == (int) Hud.f("editor", "key", KEY_RSHIFT) && System.currentTimeMillis() - openedAt > 300) {
                Hud.save();
                if (panelHidden) setScreen.invoke(Hud.client(), (Object) null);
                else Modules.requestClose();   // fades and scales out, then closes
                return true;
            }
            if (panelHidden && selected != null && Hud.boxes.containsKey(selected)) {
                if (key == 261) { Hud.put(selected, "on", false); Hud.save(); selected = null; return true; }   // Delete takes it off the screen
                int step = shift ? 5 : 1, ddx = key == KEY_LEFT ? -step : key == KEY_RIGHT ? step : 0, ddy = key == KEY_UP ? -step : key == KEY_DOWN ? step : 0;
                if (ddx != 0 || ddy != 0) {
                    float[] b = Hud.boxes.get(selected);
                    setBox(selected, b[0] + ddx, b[1] + ddy, b[2], b[3], b[4]);
                    Hud.save();
                }
            }
        } catch (Throwable t) { System.out.println("[Orbit] HUD editor key error: " + t); }
        return true;
    }

    private static java.lang.reflect.Field fHudHidden;
    private static Boolean hudWas;
    /** F1-hides the HUD while the module panel is up; puts back what the player had when it goes. */
    static void hideHud(boolean hide) {
        try {
            Object opts = Hud.client().getClass().getField("field_1690").get(Hud.client());
            if (fHudHidden == null) fHudHidden = opts.getClass().getField("field_1842");
            if (hide && hudWas == null) { hudWas = fHudHidden.getBoolean(opts); fHudHidden.setBoolean(opts, true); }
            else if (!hide && hudWas != null) { fHudHidden.setBoolean(opts, hudWas); hudWas = null; }
        } catch (Throwable t) { }
    }
    public static void removed() {
        hideHud(false);
        binding = false;
        drag = null;
        guideX = guideY = Float.NaN;
        Hud.save();
        Hud.editing = false;
    }

    // ------------------------------------------------------------------ layout maths (same as the launcher's editor)
    /** Re-anchors to the third of the screen the module's centre sits in, keeping it where it is. */
    private static void setBox(String id, float x, float y, float w, float h, float sc) {
        int W = Hud.width(), H = Hud.height();
        float cx = x + w * sc / 2, cy = y + h * sc / 2;
        float px = cx < W / 3f ? 0 : cx > W * 2 / 3f ? 1 : 0.5f, py = cy < H / 3f ? 0 : cy > H * 2 / 3f ? 1 : 0.5f;
        String anchor = (py == 0 ? "top" : py == 1 ? "bottom" : "middle") + (px == 0 ? "Left" : px == 1 ? "Right" : "Center");
        Hud.put(id, "anchor", anchor);
        Hud.put(id, "x", Math.round((x + px * w * sc - W * px) * 100) / 100f);
        Hud.put(id, "y", Math.round((y + py * h * sc - H * py) * 100) / 100f);
        Hud.put(id, "scale", sc);
    }

    /** Snaps to the screen edges (4 units in), the centre lines, other modules' edges, and 4 units beside them. */
    private static float[] snap(String id, float x, float y, float w, float h) {
        int W = Hud.width(), H = Hud.height();
        final float T = 3;
        guideX = guideY = Float.NaN;
        float[][] xs = {{x, 4}, {x + w, W - 4}, {x + w / 2, W / 2f}}, ys = {{y, 4}, {y + h, H - 4}, {y + h / 2, H / 2f}};
        for (float[] c : xs) if (Math.abs(c[0] - c[1]) < T) { x += c[1] - c[0]; guideX = c[1]; break; }
        for (float[] c : ys) if (Math.abs(c[0] - c[1]) < T) { y += c[1] - c[0]; guideY = c[1]; break; }
        for (Map.Entry<String, float[]> e : Hud.boxes.entrySet()) {
            if (e.getKey().equals(id)) continue;
            float[] o = e.getValue();
            float ox2 = o[0] + o[2] * o[4], oy2 = o[1] + o[3] * o[4];
            if (Float.isNaN(guideX)) { if (Math.abs(x - ox2 - 4) < T / 2) { x = ox2 + 4; guideX = x; } else if (Math.abs(x + w + 4 - o[0]) < T / 2) { x = o[0] - 4 - w; guideX = x + w; } }
            if (Float.isNaN(guideY)) { if (Math.abs(y - oy2 - 4) < T / 2) { y = oy2 + 4; guideY = y; } else if (Math.abs(y + h + 4 - o[1]) < T / 2) { y = o[1] - 4 - h; guideY = y + h; } }
            if (Float.isNaN(guideX)) for (float t : new float[] {o[0], ox2}) for (float edge : new float[] {0, w})
                if (Math.abs(x + edge - t) < T) { x = t - edge; guideX = t; }
            if (Float.isNaN(guideY)) for (float t : new float[] {o[1], oy2}) for (float edge : new float[] {0, h})
                if (Math.abs(y + edge - t) < T) { y = t - edge; guideY = t; }
        }
        return new float[] {Math.max(0, Math.min(W - w, x)), Math.max(0, Math.min(H - h, y))};
    }
}
