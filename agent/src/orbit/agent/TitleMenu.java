package orbit.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Orbit's main menu, in place of Minecraft's title screen. MinecraftClient.setScreen passes every screen through
 * swap(): a plain TitleScreen becomes net/minecraft/OrbitTitleScreen, an ASM-made subclass of TitleScreen. Being a
 * TitleScreen, everything that looks for one still finds it, and its init() still runs, so mods' title buttons (Mod
 * Menu's "Mods", Realms, Language, Accessibility) exist as children: they are not drawn, but the footer lists them as
 * links and presses them for real. "Classic menu" shows Minecraft's own title screen once.
 *
 * Look: the panorama stays, under a soft dark vignette. A top bar (Orbit lockup, tabs, your account), your player in
 * the middle (Minecraft's own GUI entity render of a PlayerEntityRenderState with your skin, turning towards the
 * mouse), cards on the left (profile with Orbit tier, live FPS, party) and the play card on the right
 * (singleplayer / multiplayer, your recent worlds or servers, one red PLAY).
 *
 * menu.orbit=false in hud.properties gives Minecraft's title screen back. Any failure does the same for the session.
 */
public final class TitleMenu {
    private TitleMenu() {}

    private static boolean ready, broken, classicOnce;
    private static Class<?> titleClass, screenClass, widgetClass, translatable;
    private static Constructor<?> make, newSelectWorld, newMulti, newOptions, newClick, newMouse;
    private static Method setScreen, children, getMessage, onClick, getString, getContent, getKey, clickX, clickY, clickButton, keyCode;
    private static Field fVisible, fOptions;
    private static final int RED = 0xE8EAED;   // soft white accent (no red, user asked)

    // ------------------------------------------------------------------ the swap (MinecraftClient.setScreen)
    public static Object swap(Object screen) {
        if (broken) return screen;
        try {
            if (screen == null) {   // setScreen(null) with no world: Minecraft would make a TitleScreen further down
                Object mc = mc();
                if (mc == null || mc.getClass().getField("field_1687").get(mc) != null) return null;
                screen = Class.forName("net.minecraft.class_442", false, mc.getClass().getClassLoader()).getConstructor().newInstance();
            }
            Class<?> c = screen.getClass();
            // exactly TitleScreen (or Force Close Loading Screen's empty stand-in for it), never another subclass
            if ("net.minecraft.class_433".equals(c.getName())) return PauseMenu.swap(screen);
            if ("net.minecraft.OrbitTitleScreen".equals(c.getName())) { leaving = 0; pending = null; fly = 0; return screen; }   // back from a cancelled or failed join
            if (!"net.minecraft.class_442".equals(c.getName()) && !"eu.kennytv.forcecloseloadingscreen.TitleBridgeScreen".equals(c.getName())) return screen;
            if (screen == classic) return screen;   // setScreen asks twice
            classic = null;
            if (classicOnce) { classicOnce = false; classic = screen; return screen; }
            if (!(Hud.ready() ? Hud.b("menu", "orbit", true) : Perf.boot("menu", "orbit", true))) return screen;
            if (!ready) init(c.getClassLoader());
            opened = System.currentTimeMillis();
            leaving = 0; pending = null; fly = 0;
            bx = Float.NaN; dragging = false;
            social = false;
            loadLists();
            return make.newInstance();
        } catch (Throwable t) {
            broken = true;
            System.out.println("[Orbit] title menu off: " + t);
            t.printStackTrace(System.out);
            return screen;
        }
    }

    private static synchronized void init(ClassLoader cl) throws Exception {
        if (ready) return;
        titleClass = Class.forName("net.minecraft.class_442", false, cl);
        screenClass = Class.forName("net.minecraft.class_437", false, cl);
        widgetClass = Class.forName("net.minecraft.class_339", false, cl);
        Class<?> mc = Class.forName("net.minecraft.class_310", false, cl), text = Class.forName("net.minecraft.class_2561", false, cl);
        Class<?> click = Class.forName("net.minecraft.class_11909", false, cl), mouse = Class.forName("net.minecraft.class_11910", false, cl);
        setScreen = mc.getMethod("method_1507", screenClass);
        fOptions = mc.getField("field_1690");
        children = screenClass.getMethod("method_25396");
        getMessage = widgetClass.getMethod("method_25369");
        onClick = widgetClass.getMethod("method_25348", click, boolean.class);
        fVisible = widgetClass.getField("field_22764");
        getString = text.getMethod("getString");
        getContent = text.getMethod("method_10851");
        translatable = Class.forName("net.minecraft.class_2588", false, cl);
        getKey = translatable.getMethod("method_11022");
        clickX = click.getMethod("comp_4798"); clickY = click.getMethod("comp_4799"); clickButton = click.getMethod("method_74245");
        keyCode = Class.forName("net.minecraft.class_11908", false, cl).getMethod("comp_4795");
        newClick = click.getConstructor(double.class, double.class, mouse);
        newMouse = mouse.getConstructor(int.class, int.class);
        newSelectWorld = Class.forName("net.minecraft.class_526", false, cl).getConstructor(screenClass);
        newMulti = Class.forName("net.minecraft.class_500", false, cl).getConstructor(screenClass);
        newOptions = Class.forName("net.minecraft.class_429", false, cl).getConstructor(screenClass, Class.forName("net.minecraft.class_315", false, cl));
        Class<?> gen = MethodHandles.privateLookupIn(screenClass, MethodHandles.lookup()).defineClass(screenBytes());
        make = gen.getConstructor();
        ready = true;
        System.out.println("[Orbit] title menu ready");
    }

    /** net/minecraft/OrbitTitleScreen extends TitleScreen: draws the panorama, then forwards to TitleMenu. */
    private static byte[] screenBytes() {
        String self = "net/minecraft/OrbitTitleScreen", base = "net/minecraft/class_442", me = "orbit/agent/TitleMenu";
        String ctx = "Lnet/minecraft/class_332;";
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, self, null, base, null);
        MethodVisitor m = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitInsn(Opcodes.ICONST_0);
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, base, "<init>", "(Z)V", false);
        m.visitInsn(Opcodes.RETURN); m.visitMaxs(0, 0); m.visitEnd();
        // render: renderPanoramaBackground(ctx, delta); TitleMenu.render(this, ctx, mx, my, delta)
        m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_25394", "(" + ctx + "IIF)V", null, null);
        m.visitCode();
        m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ALOAD, 1); m.visitVarInsn(Opcodes.FLOAD, 4);
        m.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_437", "method_57728", "(" + ctx + "F)V", false);
        m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ALOAD, 1); m.visitVarInsn(Opcodes.ILOAD, 2); m.visitVarInsn(Opcodes.ILOAD, 3); m.visitVarInsn(Opcodes.FLOAD, 4);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, me, "render", "(Ljava/lang/Object;Ljava/lang/Object;IIF)V", false);
        m.visitInsn(Opcodes.RETURN); m.visitMaxs(0, 0); m.visitEnd();
        // mouseClicked(click, doubled) / keyPressed(key) / mouseScrolled: all Orbit's (the hidden buttons never get input)
        m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_25402", "(Lnet/minecraft/class_11909;Z)Z", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ALOAD, 1); m.visitVarInsn(Opcodes.ILOAD, 2);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, me, "mouseClicked", "(Ljava/lang/Object;Ljava/lang/Object;Z)Z", false);
        m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_25404", "(Lnet/minecraft/class_11908;)Z", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ALOAD, 1);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, me, "keyPressed", "(Ljava/lang/Object;Ljava/lang/Object;)Z", false);
        m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_25401", "(DDDD)Z", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.DLOAD, 7);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, me, "mouseScrolled", "(D)Z", false);
        m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    // ------------------------------------------------------------------ worlds and servers
    record Entry(String name, String sub, String id, long when, byte[] icon) {}
    private static volatile int serverCount, worldCount;
    private static volatile List<Entry> worlds = List.of(), servers = List.of();
    private static volatile boolean worldsLoaded;
    private static int sel;
    private static boolean mp;

    private static void loadLists() {
        mp = "mp".equals(Hud.ready() ? Hud.s("menu", "mode", "sp") : "sp");
        sel = 0;
        worldsLoaded = false;
        Object mc = mc();
        if (mc == null) return;
        try {   // servers.dat in list order (Minecraft keeps no "last joined")
            ClassLoader cl = mc.getClass().getClassLoader();
            Class<?> sl = Class.forName("net.minecraft.class_641", false, cl);
            Object list = sl.getConstructor(mc.getClass()).newInstance(mc);
            sl.getMethod("method_2981").invoke(list);
            int n = (Integer) sl.getMethod("method_2984").invoke(list);
            List<Entry> out = new ArrayList<>();
            for (int i = 0; i < n && out.size() < 6; i++) {
                Object info = sl.getMethod("method_2982", int.class).invoke(list, i);
                String name = (String) info.getClass().getField("field_3752").get(info), addr = (String) info.getClass().getField("field_3761").get(info);
                byte[] fav = null; try { fav = (byte[]) info.getClass().getMethod("method_49306").invoke(info); } catch (Throwable ignored) {}
                out.add(new Entry(name == null || name.isBlank() ? addr : name, addr, addr, 0, fav));
            }
            servers = out; serverCount = n;
        } catch (Throwable t) { System.out.println("[Orbit] title menu: servers not read: " + t); }
        try {   // worlds, newest played first (read off-thread by Minecraft itself)
            Object storage = Refl.method(mc, "method_1586").invoke(mc);
            Object levels = Refl.method(storage, "method_235").invoke(storage);
            Method load = null;
            for (Method m : storage.getClass().getMethods()) if (m.getName().equals("method_43417")) load = m;
            CompletableFuture<?> f = (CompletableFuture<?>) load.invoke(storage, levels);
            f.thenAccept(res -> {
                try {
                    List<Entry> out = new ArrayList<>();
                    java.io.File saves = new java.io.File((java.io.File) Refl.field(mc, "field_1697").get(mc), "saves");
                    for (Object s : (List<?>) res) {
                        String id = (String) Refl.method(s, "method_248").invoke(s), name = (String) Refl.method(s, "method_252").invoke(s);
                        long when = (Long) Refl.method(s, "method_249").invoke(s);
                        out.add(new Entry(name == null || name.isBlank() ? id : name, "", id, when, null));
                    }
                    out.sort((a, b) -> Long.compare(b.when, a.when));
                    List<Entry> top = new ArrayList<>();
                    for (Entry e : out.subList(0, Math.min(6, out.size()))) {   // each world's own icon.png, read off the render thread
                        byte[] ic = null; try { ic = java.nio.file.Files.readAllBytes(new java.io.File(new java.io.File(saves, e.id), "icon.png").toPath()); } catch (Throwable ignored) {}
                        top.add(new Entry(e.name, e.sub, e.id, e.when, ic));
                    }
                    worlds = top; worldCount = out.size();
                } catch (Throwable t) { System.out.println("[Orbit] title menu: worlds not read: " + t); }
                worldsLoaded = true;
            }).exceptionally(t -> { worldsLoaded = true; return null; });
        } catch (Throwable t) { worldsLoaded = true; System.out.println("[Orbit] title menu: worlds not listed: " + t); }
    }
    private static String ago(long when) {
        if (when <= 0) return "";
        long m = (System.currentTimeMillis() - when) / 60_000;
        if (m < 1) return "just now";
        if (m < 60) return m + " min ago";
        if (m < 48 * 60) return (m / 60) + " h ago";
        return (m / 1440) + " days ago";
    }

    // ------------------------------------------------------------------ drawing
    private record Hit(float x1, float y1, float x2, float y2, int id) {}
    private static final List<Hit> hits = new ArrayList<>(), drawing = new ArrayList<>();
    private static final int H_PLAY_TAB = 1, H_WARDROBE = 2, H_SOCIAL = 3, H_STATS = 4, H_SETTINGS = 5, H_QUIT = 6, H_MORE = 7, H_MODS = 8, H_ACCOUNT = 9,
            H_SP = 10, H_MP = 11, H_ROW = 20, H_PLAY = 30, H_ALL = 31, H_LINK = 40, H_CLASSIC = 60, H_MODAL = 70, H_CLOSE_MODAL = 71, H_MODEL = 80,
            H_MPLAY = 90, H_MPREV = 91, H_MNEXT = 92, H_TOUR_NEXT = 100, H_TOUR_SKIP = 101, H_FULL = 104;
    private static long opened, lastFrame;
    private static int hover = -1;
    private static final float[] anim = new float[160];   // hover glow per hit id, eased
    private static float selAnim;                        // the selected row's highlight, eased between rows
    private static boolean social;
    private static float W, H, u;
    private static final int[] fpsHist = new int[48];
    private static int fpsAt;
    private static long fpsSampled, srAt;
    private static int sr = -1;
    private static List<Object> links = new ArrayList<>();   // the hidden title buttons shown as footer links
    private static List<String> linkNames = new ArrayList<>();
    private static long linksAt;

    public static void render(Object self, Object ctx, int mx, int my, float delta) {
        Warm.menu(self);
        long c0 = Cost.start();
        try {
            if (!Hud.ensure(ctx)) throw new IllegalStateException("HUD reflection not ready");
            Ui.frame(ctx);
            W = Hud.width(); H = Hud.height();
            u = Math.max(0.7f, Math.min(2f, Math.min(W / 640f, H / 360f)));
            long now = System.currentTimeMillis();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
            lastFrame = now;
            float fade = ease(Math.min(1f, (now - opened) / 380f));
            drawing.clear();
            // Play (OneClient's join): the menu fades away first, then the world behind blurs and washes out to white,
            // and the join card comes up out of the white (Join)
            float lt = leaving > 0 ? Math.min(1f, (now - leaving) / 760f) : 0;
            float uiFade = Math.min(1f, lt / 0.36f), wash = Math.max(0f, (lt - 0.22f) / 0.78f);
            fly = lt * lt;   // the camera is thrown up and in (panoPitch/panoYaw/panoFov, via the CubeMapRenderer hook)
            if (wash > 0.05f) try { Refl.method(ctx, "method_71278").invoke(ctx); } catch (Throwable ignored) {}
            Ui.alpha = fade * (1 - uiFade);
            Ui.push(W / 2f, H / 2f, 1 - 0.03f * uiFade);
            try {
                vignette();
                refreshLinks(self, now);
                firstRun();
                nav(mx, my);
                model(ctx, mx, my, now);
                left(self, now); right(mx, my, dt);
                tourCard();
                moreMenu();
                if (social) socialModal();
            } finally { Ui.pop(); Ui.alpha = 1f; }
            if (wash > 0) {
                Ui.rrect(0, 0, W, H, 0, ((int) (255 * wash * wash)) << 24 | 0xF4F6FA);
                if (lt >= 1 && pending != null) {
                    Runnable r = pending; pending = null;
                    Join.flash();
                    Refl.method(mc(), "execute", Runnable.class).invoke(mc(), r);
                }
            }
            hits.clear(); hits.addAll(drawing);
            hover = hitAt(mx, my);
            for (int i = 0; i < anim.length; i++) anim[i] += ((i == hover ? 1f : 0f) - anim[i]) * (1 - (float) Math.exp(-dt / 0.06f));
        } catch (Throwable t) {
            broken = true;
            System.out.println("[Orbit] title menu draw error, back to Minecraft's: " + t);
            t.printStackTrace(System.out);
            try { classicOnce = true; setScreen.invoke(mc(), titleClass.getConstructor().newInstance()); } catch (Throwable ignored) {}
        } finally { Cost.end("title menu", c0); }
    }
    // ---- join fly-in: while Play's transition runs, the panorama camera tilts up toward the sky, swings and dollies in
    private static volatile float fly;
    static void landed() { fly = 0; }
    static void flyTo(float f) { fly = f; }
    public static float panoPitch(float p) {
        if (fly > 0 && leaving == 0 && Join.idle()) fly = 0;   // a join that failed back to a menu: level the camera again
        return fly <= 0 ? p : p - 38f * fly;
    }
    public static float panoYaw(float y) { return fly <= 0 ? y : y + 24f * fly; }
    public static float panoFov(float f) { return fly <= 0 ? f : f - 52f * fly; }
    private static float ease(float t) { return 1 - (float) Math.pow(1 - t, 3); }
    private static int hitAt(double x, double y) {
        int found = -1;
        for (Hit h : hits) if (x >= h.x1 && x < h.x2 && y >= h.y1 && y < h.y2) found = h.id;   // later = on top
        return found;
    }
    private static void hit(float x1, float y1, float x2, float y2, int id) { drawing.add(new Hit(x1, y1, x2, y2, id)); }
    private static float a(int id) { return id >= 0 && id < anim.length ? anim[id] : 0; }
    private static int mix(int c1, int c2, float t) {
        int r = 0;
        for (int s = 0; s < 32; s += 8) { int x = (c1 >>> s) & 255, y = (c2 >>> s) & 255; r |= Math.round(x + (y - x) * t) << s; }
        return r;
    }

    private static Object vigL, vigR;
    private static void vignette() throws Exception {
        Ui.rrect(0, 0, W, H, 0, 0x30000000);
        Ui.rrect(0, 0, W, 74 * u, 0, 0xA0000000, 0x00000000);
        Ui.rrect(0, H - 110 * u, W, H, 0, 0x00000000, 0xC0000000);
        if (vigL == null) {
            int[] l = new int[32], r = new int[32];
            for (int i = 0; i < 32; i++) { float t = 1 - i / 31f; int al = Math.round(150 * t * t); l[i] = al << 24; r[31 - i] = al << 24; }
            vigL = Ui.strip("title-vig-l", l, true); vigR = Ui.strip("title-vig-r", r, true);
        }
        float vw = Math.min(W * 0.32f, 220 * u);
        Ui.image(vigL, 0, 0, vw, H, 0, 0, 32, 1, 32, 1);
        Ui.image(vigR, W - vw, 0, vw, H, 0, 0, 32, 1, 32, 1);
    }

    // ------------------------------------------------------------------ top bar: lockup, tabs, icon buttons, account
    private static final String[] TABS = { "Play", "Wardrobe", "Social", "Stats" };
    private static boolean more;   // the ⋮ menu: Realms, Mods, Language, Accessibility, Classic menu
    private static void nav(int mx, int my) throws Exception {
        float m = 14 * u, bh = 24 * u, cy = bh / 2;
        Ui.rrect(0, 0, W, bh, 0, 0x8C07080B);
        Ui.rrect(0, bh, W, bh + Math.max(0.5f, 1 / Ui.scale()), 0, 0x12FFFFFF);
        Ui.word(m, cy - 5.5f * u, 11 * u, false, 0xFFFFFFFF);
        // tabs, centred: the open one sits on a soft pill
        float ts = 0.7f * u, gap = 6 * u, padX = 8 * u, total = 0;
        for (String t : TABS) total += Ui.width(t, ts) + 2 * padX;
        total += gap * (TABS.length - 1);
        float x = W / 2 - total / 2;
        for (int i = 0; i < TABS.length; i++) {
            float w = Ui.width(TABS[i], ts) + 2 * padX;
            int id = H_PLAY_TAB + i;
            boolean on = i == 0 && !social || i == 2 && social;
            float ph = 15 * u, py = cy - ph / 2;
            if (on) Ui.rrect(x, py, x + w, py + ph, ph / 2, 0x24FFFFFF);
            else if (a(id) > 0.01f) Ui.rrect(x, py, x + w, py + ph, ph / 2, (Math.round(0x12 * a(id)) << 24) | 0xFFFFFF);
            Ui.text(TABS[i], x + padX, cy - 3.5f * ts, on ? 0xFFFFFFFF : mix(0x8CFFFFFF, 0xFFFFFFFF, a(id)), ts);
            hit(x, py, x + w, py + ph, id);
            x += w + gap;
        }
        // right: mods, settings, more | account | quit
        float ib = 16 * u, rx = W - m;
        rx = iconButton(rx - ib, cy - ib / 2, ib, "close", H_QUIT) - 3 * u;
        rx = iconButton(rx - ib, cy - ib / 2, ib, "full", H_FULL) - 6 * u;
        String name = name();
        float ns = 0.66f * u, nw = Ui.width(name, ns), hs = 12 * u, chipW = nw + hs + 14 * u, ch = 16 * u;
        float cx1 = rx - chipW;
        Ui.rrect(cx1, cy - ch / 2, rx, cy + ch / 2, 4 * u, mix(0x14FFFFFF, 0x24FFFFFF, a(H_ACCOUNT)));
        Ui.text(name, cx1 + 6 * u, cy - 3.5f * ns, 0xFFF4F5F8, ns);
        myHead(rx - hs - 2 * u, cy - hs / 2, hs);
        hit(cx1, cy - ch / 2, rx, cy + ch / 2, H_ACCOUNT);
        rx = cx1 - 8 * u;
        Ui.rrect(rx, cy - 6 * u, rx + Math.max(0.5f, 1 / Ui.scale()), cy + 6 * u, 0, 0x1FFFFFFF);
        rx -= 6 * u;
        rx = iconButton(rx - ib, cy - ib / 2, ib, "more", H_MORE) - 3 * u;
        rx = iconButton(rx - ib, cy - ib / 2, ib, "cog", H_SETTINGS) - 3 * u;
        if (modsLink() >= 0) iconButton(rx - ib, cy - ib / 2, ib, "mods", H_MODS);
    }
    /** A square icon button, the icon drawn from rounded boxes (the menu font has no symbol glyphs); returns its left edge. */
    private static float iconButton(float x, float y, float s, String glyph, int id) throws Exception {
        boolean on = id == H_MORE && more;
        if (on || a(id) > 0.01f) Ui.rrect(x, y, x + s, y + s, 4 * u, on ? 0x24FFFFFF : (Math.round(0x1C * a(id)) << 24) | 0xFFFFFF);
        int c = mix(0xB3FFFFFF, 0xFFFFFFFF, Math.max(a(id), on ? 1 : 0));
        float cx = x + s / 2, cy = y + s / 2, k = u, t = Math.max(0.9f * k, 1 / Ui.scale());
        switch (glyph) {
            case "close" -> Ui.text("×", cx - Ui.width("×", 0.95f * u) / 2, cy - 3.6f * u, c, 0.95f * u);
            case "more" -> { for (int i = -1; i <= 1; i++) Ui.rrect(cx - 0.9f * k, cy + i * 2.8f * k - 0.9f * k, cx + 0.9f * k, cy + i * 2.8f * k + 0.9f * k, 0.9f * k, c); }
            case "mods" -> { for (int i = -1; i <= 1; i++) Ui.rrect(cx - 3.5f * k, cy + i * 2.6f * k - t / 2, cx + 3.5f * k, cy + i * 2.6f * k + t / 2, t / 2, c); }
            case "full" -> {   // four corner brackets
                float r = 3.6f * k, l = 1.8f * k;
                for (int sx = -1; sx <= 1; sx += 2) for (int sy = -1; sy <= 1; sy += 2) {
                    float px = cx + sx * r, py = cy + sy * r;
                    Ui.rrect(Math.min(px, px - sx * l), py - t / 2, Math.max(px, px - sx * l), py + t / 2, 0, c);
                    Ui.rrect(px - t / 2, Math.min(py, py - sy * l), px + t / 2, Math.max(py, py - sy * l), 0, c);
                }
            }
            default -> {   // settings: a cog, teeth then the ring and its hole
                float r = 3.2f * k;
                Ui.rrect(cx - 0.9f * k, cy - r - 1.4f * k, cx + 0.9f * k, cy + r + 1.4f * k, 0.5f * k, c);
                Ui.rrect(cx - r - 1.4f * k, cy - 0.9f * k, cx + r + 1.4f * k, cy + 0.9f * k, 0.5f * k, c);
                float d = (r + 0.6f * k) * 0.7071f;
                for (int sx = -1; sx <= 1; sx += 2) for (int sy = -1; sy <= 1; sy += 2) Ui.rrect(cx + sx * d - 0.9f * k, cy + sy * d - 0.9f * k, cx + sx * d + 0.9f * k, cy + sy * d + 0.9f * k, 0.6f * k, c);
                Ui.rrect(cx - r, cy - r, cx + r, cy + r, r, c);
                Ui.rrect(cx - 1.3f * k, cy - 1.3f * k, cx + 1.3f * k, cy + 1.3f * k, 1.3f * k, 0xFF15161A);
            }
        }
        hit(x, y, x + s, y + s, id);
        return x;
    }
    private static int modsLink() { for (int i = 0; i < linkNames.size(); i++) if (linkNames.get(i).equals("Mods")) return i; return -1; }
    private static void moreMenu() throws Exception {
        if (!more) return;
        float w = 112 * u, rh = 15 * u, x2 = W - 14 * u - 30 * u, x1 = x2 - w, y1 = 27 * u;
        int n = linkNames.size() + 1;
        float h = n * rh + 6 * u;
        for (int i = 2; i >= 1; i--) Ui.rrect(x1 - i * u, y1 - i * u + 2 * u, x2 + i * u, y1 + h + i * u + 2 * u, (6 + i) * u, (0x20 / i) << 24);
        Ui.rrect(x1, y1, x2, y1 + h, 6 * u, 0xF5111216);
        Ui.rrect(x1 - 0.5f, y1 - 0.5f, x2 + 0.5f, y1 + h + 0.5f, 6.5f * u, 0x14FFFFFF);
        Ui.rrect(x1, y1, x2, y1 + h, 6 * u, 0xF5111216);
        hit(x1, y1, x2, y1 + h, H_MODAL);
        for (int i = 0; i < n; i++) {
            String t = i < linkNames.size() ? linkNames.get(i) : "Classic menu";
            int id = i < linkNames.size() ? H_LINK + i : H_CLASSIC;
            float ry = y1 + 3 * u + i * rh;
            if (a(id) > 0.01f) Ui.rrect(x1 + 3 * u, ry, x2 - 3 * u, ry + rh, 4 * u, (Math.round(0x16 * a(id)) << 24) | 0xFFFFFF);
            Ui.text(t, x1 + 9 * u, ry + (rh - 7 * 0.64f * u) / 2, mix(0xB3FFFFFF, 0xFFFFFFFF, a(id)), 0.64f * u);
            hit(x1 + 3 * u, ry, x2 - 3 * u, ry + rh, id);
        }
    }

    // ------------------------------------------------------------------ your player in the middle
    private static Object state, quat, vec3;
    private static MethodHandle hAddEntity;
    private static Field fSkin, fLight, fAge, fHeight, fWidth, fBodyYaw, fHeadYaw, fPitch, fLimbAmp, fLimbPhase;
    private static java.util.function.Supplier<?> skinSupplier;
    private static Object skinTextures;
    private static Method body, texPath;
    private static Object myTex;
    private static long skinCheckedAt;
    private static boolean modelOff;

    private static void skins(long now) {
        if (now - skinCheckedAt < 500) return;
        skinCheckedAt = now;
        try {
            Object mc = mc();
            if (skinSupplier == null) {
                Object profile = Refl.method(mc, "method_53462").invoke(mc);
                Object provider = Refl.method(mc, "method_1582").invoke(mc);
                for (Method m : provider.getClass().getMethods()) if (m.getName().equals("method_73544")) skinSupplier = (java.util.function.Supplier<?>) m.invoke(provider, profile, false);
            }
            Object st = skinSupplier == null ? null : skinSupplier.get();
            if (st != null && st != skinTextures) {
                skinTextures = st;
                if (body == null) { body = st.getClass().getMethod("comp_1626"); texPath = body.getReturnType().getMethod("comp_3627"); }
                myTex = texPath.invoke(body.invoke(st));
            }
        } catch (Throwable t) { System.out.println("[Orbit] title menu: skin not loaded: " + t); skinCheckedAt = Long.MAX_VALUE / 2; }
    }
    static void myHead(float x, float y, float s) throws Exception {
        Object id = myTex;
        if (id == null) { Ui.rrect(x, y, x + s, y + s, 2 * u, 0xFF2A2D35); return; }
        Ui.image(id, x, y, s, s, 8, 8, 8, 8, 64, 64);
        Ui.image(id, x, y, s, s, 40, 8, 8, 8, 64, 64);
    }

    // ---- grab and fling: hold the player and it dangles from the cursor like a pendulum (a point mass on a rigid rod,
    // Verlet), let go and it flies on, tumbles, lands on the floor line and stands back up where it fell.
    private static boolean dragging;
    private static float bx = Float.NaN, by, pbx, pby, theta, omega, rod, alpha0, lastSize;
    private static float limbPhase, limbAmp, groundT, walkDir;
    private static final float ROLL_SIGN = -1f;   // screen angle (y down) to the model's rotateZ
    private static Method glfwButton, winHandle; private static Object win;

    private static void grab(float x, float y) {
        if (Float.isNaN(bx)) return;
        float dx = bx - x, dy = by - y;
        rod = Math.max(lastSize * 0.08f, (float) Math.hypot(dx, dy));
        alpha0 = (float) Math.atan2(dx, dy) - theta;
        dragging = true;
    }
    private static final boolean TEST_DRAG = Boolean.getBoolean("orbit.test.drag");
    private static boolean testHeld;
    private static boolean buttonDown(Object ctx) {
        if (TEST_DRAG) return testHeld;
        try {
            if (glfwButton == null) {
                Object mc = mc();
                glfwButton = Class.forName("org.lwjgl.glfw.GLFW", false, ctx.getClass().getClassLoader()).getMethod("glfwGetMouseButton", long.class, int.class);
                win = Refl.method(mc, "method_22683").invoke(mc); winHandle = Refl.method(win, "method_4490");
            }
            return (Integer) glfwButton.invoke(null, (Long) winHandle.invoke(win), 0) == 1;
        } catch (Throwable t) { return false; }
    }
    private static float wrap(float a) { while (a > Math.PI) a -= 2 * Math.PI; while (a < -Math.PI) a += 2 * Math.PI; return a; }

    private static void physics(Object ctx, int mx, int my, float size, float homeX, float floorY, float dt) {
        if (Float.isNaN(bx) || Math.abs(size - lastSize) > 0.5f) { bx = pbx = homeX; by = pby = floorY; theta = omega = 0; dragging = false; }
        lastSize = size;
        if (dragging && !buttonDown(ctx)) {   // let go: keep its speed, but a flick can't throw it faster than ~10 bodies a second
            dragging = false;
            float vx = bx - pbx, vy = by - pby, v = (float) Math.hypot(vx, vy), cap = size * 0.04f;
            if (v > cap) { pbx = bx - vx / v * cap; pby = by - vy / v * cap; }
        }
        float g = 30 * size, steps = Math.max(1, Math.round(dt / 0.004f)), h = dt / steps;
        for (int i = 0; i < steps; i++) {
            float vx = (bx - pbx), vy = (by - pby);
            if (dragging) {
                float nx = bx + vx * 0.985f, ny = by + vy * 0.985f + g * h * h;
                float dx = nx - mx, dy = ny - my, d = (float) Math.hypot(dx, dy);
                if (d < 1e-3f) { dx = 0; dy = rod; d = rod; }
                nx = mx + dx / d * rod; ny = my + dy / d * rod;
                pbx = bx; pby = by; bx = nx; by = ny;
                float t = wrap((float) Math.atan2(nx - mx, ny - my) - alpha0);
                omega = wrap(t - theta) / h; theta = t;
            } else {
                float nx = bx + vx * 0.995f, ny = by + vy * 0.995f + g * h * h;
                pbx = bx; pby = by; bx = nx; by = ny;
                theta += omega * h; omega *= (float) Math.exp(-h * 0.6f);
                float lo = size * 0.45f, hi = W - size * 0.45f;
                if (bx < lo) { bx = lo; pbx = bx + (bx - pbx) * -0.4f; }   // walls bounce it back
                if (bx > hi) { bx = hi; pbx = bx + (bx - pbx) * -0.4f; }
                if (by < size) { by = size; if (pby < by) pby = by; }
                if (by >= floorY) {   // the floor: bounce a little, scrub speed, then stand up
                    float vyIn = by - pby;
                    by = floorY;
                    pby = by + (vyIn > size * 0.02f ? vyIn * 0.22f : 0);
                    pbx = bx - (bx - pbx) * 0.86f;
                    theta = wrap(theta);
                    omega += (-90f * theta - 14f * omega) * h;   // spring upright
                }
            }
        }
        // once it has stood up, it walks back to its spot (the side cards would hide it otherwise)
        boolean grounded = !dragging && by >= floorY - 0.5f && Math.abs(theta) < 0.08f && Math.abs(bx - pbx) < size * 0.002f;
        groundT = grounded ? groundT + dt : 0;
        walkDir = 0;
        if (groundT > 0.7f && Math.abs(bx - homeX) > 1f) {
            float step = Math.min(Math.abs(bx - homeX), size * 1.7f * dt);
            walkDir = Math.signum(homeX - bx);
            bx += walkDir * step; pbx = bx;
            limbPhase += dt * 9f;
            limbAmp += (0.9f - limbAmp) * (1 - (float) Math.exp(-dt / 0.1f));
            return;
        }
        float speed = (float) Math.hypot(bx - pbx, by - pby) / Math.max(h, 1e-4f);
        float target = Math.min(1f, speed / (5f * size) + Math.abs(omega) * 0.12f);
        limbAmp += (target - limbAmp) * (1 - (float) Math.exp(-dt / 0.08f));
        limbPhase += dt * (6f + speed / size * 2f);
    }

    private static void model(Object ctx, int mx, int my, long now) throws Exception {
        float feet = H - 40 * u, topY = 46 * u, size = Math.min((feet - topY) / 2.7f, W * 0.16f);
        float homeX = W / 2, floorY = feet - size * 0.9f;
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastModel) / 1000f));
        lastModel = now;
        if (TEST_DRAG) {   // -Dorbit.test.drag: a scripted grab, swing and throw, for screenshots
            float t = ((now - opened) / 1000f) % 7f - 2f;
            if (t > 0 && t < 2.6f) {
                mx = Math.round(homeX + (float) Math.sin(t * 3.2f) * size * 1.6f + t * size * 0.4f);
                my = Math.round(floorY - size * 0.7f - (float) Math.abs(Math.sin(t * 2.1f)) * size * 1.2f);
                if (!dragging) grab(homeX, floorY - size * 0.7f);
                testHeld = true;
            } else testHeld = false;
        }
        physics(ctx, mx, my, size, homeX, floorY, dt);
        float cx = bx, cy = by;
        // floor: a soft shadow under the feet that shrinks as the player leaves the ground
        float lift = Math.max(0, Math.min(1, (floorY - cy) / (size * 2.5f))), fw = size * 0.9f * (1 - 0.6f * lift);
        int sa = Math.round(0x40 * (1 - 0.7f * lift)), ra = Math.round(0x30 * (1 - lift));
        Ui.rrect(cx - fw, feet - 2.5f * u, cx + fw, feet + 3.5f * u, 3 * u, sa << 24);
        if (ra > 0) Ui.rrect(cx - fw * 0.55f, feet - 1.2f * u, cx + fw * 0.55f, feet + 1.6f * u, 1.4f * u, ra << 24 | RED);
        boolean still = !dragging && cy >= floorY - 0.5f && Math.abs(theta) < 0.05f && limbAmp < 0.05f;
        if (!modelOff) {
            float yaw = (float) Math.atan((cx - mx) / (40f * u)), pitch = (float) Math.atan((cy - size * 0.75f - my) / (40f * u));
            if (!still) { yaw *= 0.3f; pitch *= 0.3f; }
            turn += ((walkDir == 0 ? 0f : -walkDir * 90f) - turn) * (1 - (float) Math.exp(-dt / 0.12f));   // face the way it walks
            try {
                float fs = 1 - 0.5f * fly;   // the camera rising away from you
                drawModel(ctx, cx, cy + fly * size * 0.7f, size * fs, yaw * 20f + turn, yaw * 20f, pitch * 20f, now, ROLL_SIGN * theta, limbPhase, limbAmp);
            } catch (Throwable t) { modelOff = true; System.out.println("[Orbit] title menu: player model off: " + t); }
        }
        if (dragging || !still) hit(cx - size * 0.6f, cy - size * 0.9f, cx + size * 0.6f, cy + size * 0.9f, H_MODEL);
        else hit(cx - size * 0.4f, cy - size * 0.95f, cx + size * 0.4f, cy + size * 0.9f, H_MODEL);
        // name tag over the head, following the player
        String name = name(), tier = sr >= 1000 ? Ranked.tierOf(sr) : null;
        float ts = 0.8f * u, nw = Ui.width(name, ts), cw = tier == null ? 0 : Ui.width(tier, 0.62f * u) + 6 * u;
        float hx = cx - (float) Math.sin(theta) * size * 0.95f, hy = cy - (float) Math.cos(theta) * size * 0.95f;
        float tw = nw + 12 * u + (tier == null ? 0 : cw + 4 * u), th = 13 * u, ty2 = Math.min(hy, cy) - 4 * u - size * 0.05f;
        float tx = hx - tw / 2;
        Ui.rrect(tx, ty2 - th, tx + tw, ty2, th / 2, 0x8C08090B);
        Ui.rrect(tx, ty2 - th, tx + tw, ty2, th / 2, 0x10FFFFFF);
        Ui.text(name, tx + 6 * u, ty2 - th + (th - 7 * ts) / 2, 0xFFFFFFFF, ts);
        if (tier != null) {
            float x = tx + 6 * u + nw + 4 * u;
            Ui.rrect(x, ty2 - th + 2.5f * u, x + cw, ty2 - 2.5f * u, 2 * u, 0xFF000000 | RED);
            Ui.text(tier, x + 3 * u, ty2 - th + (th - 7 * 0.62f * u) / 2, 0xFFFFFFFF, 0.62f * u);
        }
    }
    private static long lastModel;
    private static float turn;

    /** Draws your player (centre cx, cy; size = GUI units per block): body turned bodyDeg from facing you, head headDeg
     *  further, looking pitchDeg up. Works without a world (no entity: a render state with your skin). */
    static void drawModel(Object ctx, float cx, float cy, float size, float bodyDeg, float headDeg, float pitchDeg, long now) throws Throwable {
        drawModel(ctx, cx, cy, size, bodyDeg, headDeg, pitchDeg, now, 0f, 0f, 0f);
    }
    /** roll: radians, turning the whole player in the screen plane about (cx, cy); limbs: walk-cycle phase and amplitude. */
    static void drawModel(Object ctx, float cx, float cy, float size, float bodyDeg, float headDeg, float pitchDeg, long now, float roll, float limbPhase, float limbAmp) throws Throwable {
        skins(now);
        if (state == null) {
            ClassLoader cl = ctx.getClass().getClassLoader();
            Class<?> pst = Class.forName("net.minecraft.class_10055", false, cl), est = Class.forName("net.minecraft.class_10017", false, cl), lst = Class.forName("net.minecraft.class_10042", false, cl);
            state = pst.getConstructor().newInstance();
            fSkin = pst.getField("field_53520");
            fLight = est.getField("field_61820"); fAge = est.getField("field_53328"); fHeight = est.getField("field_53330"); fWidth = est.getField("field_53329");
            fBodyYaw = lst.getField("field_53446"); fLimbAmp = lst.getField("field_53451"); fLimbPhase = lst.getField("field_53450"); fHeadYaw = lst.getField("field_53447"); fPitch = lst.getField("field_53448");
            Class<?> q = Class.forName("org.joml.Quaternionf", false, cl), v = Class.forName("org.joml.Vector3f", false, cl);
            quat = q; vec3 = v;
            Method add = Class.forName("net.minecraft.class_332", false, cl).getMethod("method_70856", est, float.class, v, q, q, int.class, int.class, int.class, int.class);
            hAddEntity = MethodHandles.lookup().unreflect(add);
            fHeight.setFloat(state, 1.8f); fWidth.setFloat(state, 0.6f);
            fLight.setInt(state, 0xF000F0);
        }
        if (skinTextures != null) fSkin.set(state, skinTextures);
        fAge.setFloat(state, (now % 3_600_000L) / 50f);   // ticks: Minecraft's idle arm sway
        float p = pitchDeg;
        fBodyYaw.setFloat(state, 180f + bodyDeg);
        fHeadYaw.setFloat(state, headDeg);
        fPitch.setFloat(state, -p);
        fLimbPhase.setFloat(state, limbPhase); fLimbAmp.setFloat(state, limbAmp);
        Class<?> q = (Class<?>) quat, v = (Class<?>) vec3;
        Object rot = q.getConstructor().newInstance();
        q.getMethod("rotateZ", float.class).invoke(rot, (float) Math.PI + roll);
        q.getMethod("rotateX", float.class).invoke(rot, (float) Math.toRadians(p * 0.5f));
        float c = 0.9f + 0.0625f;   // keep the body's middle on (cx, cy) whatever the roll: the pose turns about the feet
        Object at = v.getConstructor(float.class, float.class, float.class).newInstance((float) (-c * Math.sin(roll)), (float) (c * Math.cos(roll)), 0f);
        int half = Math.round(size * 1.2f);
        int x1 = Math.round(cx) - half, y1 = Math.round(cy) - half, x2 = Math.round(cx) + half, y2 = Math.round(cy) + half;
        hAddEntity.invoke(ctx, state, size, at, rot, null, x1, y1, x2, y2);
    }

    // ------------------------------------------------------------------ left: profile, FPS, party
    private static void glass(float x1, float y1, float x2, float y2) throws Exception {
        float r = 6 * u;
        Ui.rrect(x1, y1, x2, y2, r, 0xB80C0D10);
        Ui.rrect(x1, y1, x2, y2, r, 0x0CFFFFFF, 0x03FFFFFF);
        float hl = Math.max(0.5f, 1 / Ui.scale());
        Ui.rrect(x1 + r, y1, x2 - r, y1 + hl, 0, 0x1AFFFFFF);   // top edge catching the light
    }
    private static void label(String t, float x, float y) throws Exception { Ui.text(t, x, y, 0x80FFFFFF, 0.56f * u); }

    // ------------------------------------------------------------------ the hidden title buttons (shown in the ⋮ menu)
    private static void refreshLinks(Object self, long now) throws Exception {
        if (now - linksAt <= 1000) return;   // re-read now and then: mods may add buttons after init
        linksAt = now;
        List<Object> l = new ArrayList<>(); List<String> n = new ArrayList<>();
        for (Object c : (List<?>) children.invoke(self)) {
            if (!widgetClass.isInstance(c) || !fVisible.getBoolean(c)) continue;
            Object msg = getMessage.invoke(c);
            String key = null;
            try { Object content = getContent.invoke(msg); if (translatable.isInstance(content)) key = (String) getKey.invoke(content); } catch (Throwable ignored) {}
            String s = ((String) getString.invoke(msg)).trim();
            if (s.isEmpty() || s.length() > 28) continue;
            if (key != null && (key.equals("menu.singleplayer") || key.equals("menu.multiplayer") || key.equals("menu.options") || key.equals("menu.quit") || key.startsWith("title.credits"))) continue;
            if (s.startsWith("Copyright") || s.equals("Singleplayer") || s.equals("Multiplayer") || s.startsWith("Options") || s.startsWith("Quit")) continue;
            if (s.equals("Minecraft Realms")) s = "Realms";
            l.add(c); n.add(s);
            if (l.size() >= 6) break;
        }
        links = l; linkNames = n;
    }

    // ------------------------------------------------------------------ bottom left: FPS, music, friends
    private static void left(Object self, long now) throws Exception {
        if (now - srAt > 2000) { srAt = now; try { sr = Ranked.sr(); } catch (Throwable t) { sr = -1; } }
        float x1 = 14 * u, x2 = x1 + 150 * u, pad = 7 * u, gap = 5 * u;
        float foot = H - 9 * u;
        String v = "ORBIT  ·  Minecraft 1.21.11";
        Ui.text(v, x1, foot, 0x4DFFFFFF, 0.52f * u);
        // friends: your party's heads, or an invite hint
        float fy2 = foot - 5 * u, fy1 = fy2 - 18 * u;
        glass(x1, fy1, x2, fy2);
        List<Party.Member> ms = Party.members(self.getClass().getClassLoader());
        if (ms.size() < 2) {
            myHead(x1 + pad, fy1 + 4 * u, 10 * u);
            Ui.text("Press Enter to play  ·  Tab to switch", x1 + pad + 15 * u, fy1 + 6 * u, 0x80FFFFFF, 0.56f * u);
        } else {
            float hx = x1 + pad;
            for (Party.Member pm : ms) {
                Party.head(pm, hx, fy1 + 4 * u, 10 * u);
                if (pm.speaking()) Ui.rrect(hx, fy1 + 15 * u, hx + 10 * u, fy1 + 15.8f * u, 0, 0xFF4ADE80);
                hx += 13 * u;
            }
            Ui.text("Party  ·  " + ms.size(), hx + 3 * u, fy1 + 6 * u, 0xB3FFFFFF, 0.6f * u);
        }
        // music: what Windows says is playing (Spotify, a video...), with its controls
        float my2 = fy1 - gap, my1 = my2 - 46 * u;
        glass(x1, my1, x2, my2);
        boolean live = Music.live();
        float ic = 24 * u, ix = x1 + pad, iy = my1 + pad;
        Ui.rrect(ix, iy, ix + ic, iy + ic, 5 * u, 0xFF1A1C21);
        Ui.text("♫", ix + (ic - Ui.width("♫", 1.1f * u)) / 2, iy + (ic - 7.7f * u) / 2, live && Music.playing() ? 0xFF000000 | RED : 0xB3FFFFFF, 1.1f * u);
        float tx = ix + ic + 7 * u, tw = x2 - pad - 18 * u - tx;
        String lyric = live ? Music.lyricNow() : "";
        Ui.text(fit(live ? Music.title() : "Nothing playing", tw, 0.7f * u), tx, iy + 3 * u, 0xFFF4F5F8, 0.7f * u);
        String sub = live ? (!lyric.isEmpty() ? lyric : Music.artist().isEmpty() ? "Now playing" : Music.artist()) : "Play something in another app";
        Ui.text(fit(sub, tw, 0.56f * u), tx, iy + 13 * u, !lyric.isEmpty() ? 0xD9FFFFFF : 0x80FFFFFF, 0.56f * u);
        float pb = 15 * u, px = x2 - pad - pb, py = iy + (ic - pb) / 2;
        Ui.rrect(px, py, px + pb, py + pb, pb / 2, mix(0x1FFFFFFF, 0x38FFFFFF, a(H_MPLAY)));
        String pg = live && Music.playing() ? "❚❚" : "▶";
        Ui.text(pg, px + (pb - Ui.width(pg, 0.6f * u)) / 2 + (pg.equals("▶") ? 0.5f * u : 0), py + (pb - 4.2f * u) / 2, 0xFFFFFFFF, 0.6f * u);
        hit(px, py, px + pb, py + pb, H_MPLAY);
        // progress
        float by = my2 - pad - 4 * u, ts = 0.5f * u;
        double len = live ? Music.length() : 0, pos = live ? Music.position() : 0;
        String l = clock(pos), r = clock(len);
        float prevX = x1 + pad, lx = prevX + 10 * u, bx1 = lx + Ui.width(l, ts) + 5 * u, nextX = x2 - pad - 8 * u, bx2 = nextX - Ui.width(r, ts) - 7 * u;
        Ui.text("◀◀", prevX - 1 * u, by - 1 * u, mix(0x80FFFFFF, 0xFFFFFFFF, a(H_MPREV)), 0.42f * u);
        hit(prevX - 3 * u, by - 4 * u, prevX + 8 * u, by + 6 * u, H_MPREV);
        Ui.text(l, lx, by - 1 * u, 0x80FFFFFF, ts);
        Ui.rrect(bx1, by + 0.5f * u, bx2, by + 1.7f * u, 0.6f * u, 0x1FFFFFFF);
        if (len > 0) Ui.rrect(bx1, by + 0.5f * u, bx1 + (bx2 - bx1) * (float) Math.min(1, pos / len), by + 1.7f * u, 0.6f * u, 0xE6FFFFFF);
        Ui.text(r, bx2 + 5 * u, by - 1 * u, 0x80FFFFFF, ts);
        Ui.text("▶▶", nextX, by - 1 * u, mix(0x80FFFFFF, 0xFFFFFFFF, a(H_MNEXT)), 0.42f * u);
        hit(nextX - 3 * u, by - 4 * u, nextX + 9 * u, by + 6 * u, H_MNEXT);
        // FPS
        int fps;
        try { fps = (Integer) Refl.method(mc(), "method_47599").invoke(mc()); } catch (Throwable t) { fps = 0; }
        float py2 = my1 - gap, py1 = py2 - 18 * u;
        glass(x1, py1, x2, py2);
        Ui.rrect(x1 + pad, py1 + 7.5f * u, x1 + pad + 3 * u, py1 + 10.5f * u, 1.5f * u, 0xFF4ADE80);
        Ui.text(fps + " FPS", x1 + pad + 7 * u, py1 + 5.5f * u, 0xFFF4F5F8, 0.66f * u);
        String ms2 = fps > 0 ? String.format(java.util.Locale.ROOT, "%.1f ms", 1000f / fps) : "– ms";
        Ui.text(ms2, x2 - pad - Ui.width(ms2, 0.6f * u), py1 + 6 * u, 0x80FFFFFF, 0.6f * u);
    }
    private static String clock(double s) { int x = (int) Math.max(0, s); return x / 60 + ":" + String.format("%02d", x % 60); }

    // ------------------------------------------------------------------ right: the play card (your recent worlds or servers)
    private static void right(int mx, int my, float dt) throws Exception {
        float m = 14 * u, cw = 172 * u, x1 = W - m - cw, x2 = W - m, pad = 9 * u, rowH = 24 * u;
        List<Entry> list = mp ? servers : worlds;
        int shown = Math.min(5, list.size()), rows = Math.max(1, shown);
        float h = 9 * u + 18 * u + 12 * u + 10 * u + rows * rowH + 6 * u + 28 * u + 22 * u;
        float y1 = Math.max(32 * u, Math.min(H - 14 * u - h, H / 2 - h / 2 + 10 * u)), y = y1;
        cardTop = y1; cardLeft = x1;
        glass(x1, y1, x2, y1 + h);
        // singleplayer / multiplayer, the red knob sliding between them
        y += 9 * u;
        float sh = 18 * u, half = (cw - 2 * pad) / 2;
        Ui.rrect(x1 + pad, y, x2 - pad, y + sh, sh / 2, 0x1AFFFFFF);
        segAnim += ((mp ? 1 : 0) - segAnim) * (1 - (float) Math.exp(-dt / 0.07f));
        float knob = x1 + pad + segAnim * half;
        Ui.rrect(knob + 1.5f * u, y + 1.5f * u, knob + half - 1.5f * u, y + sh - 1.5f * u, (sh - 3 * u) / 2, 0x33FFFFFF);
        String[] seg = { "Singleplayer", "Multiplayer" };
        for (int i = 0; i < 2; i++) {
            float sx = x1 + pad + i * half, ss = 0.68f * u;
            boolean on = (i == 1) == mp;
            Ui.text(seg[i], sx + (half - Ui.width(seg[i], ss)) / 2, y + (sh - 7 * ss) / 2, on ? 0xFFFFFFFF : mix(0x8CFFFFFF, 0xE6FFFFFF, a(H_SP + i)), ss);
            hit(sx, y, sx + half, y + sh, H_SP + i);
        }
        y += sh + 12 * u;
        int total = mp ? serverCount : worldCount;
        label((mp ? "SERVERS" : "RECENT WORLDS") + (total > 0 ? "  ·  " + total : ""), x1 + pad, y);
        y += 10 * u;
        if (list.isEmpty()) {
            String e = mp ? "No servers saved yet" : worldsLoaded ? "No worlds yet" : "Loading worlds…";
            Ui.text(e, x1 + pad, y + 7 * u, 0x8CFFFFFF, 0.68f * u);
        } else {
            sel = Math.max(0, Math.min(shown - 1, sel));
            selAnim += (sel - selAnim) * (1 - (float) Math.exp(-dt / 0.07f));
            float hy = y + selAnim * rowH;
            Ui.rrect(x1 + pad - 3 * u, hy, x2 - pad + 3 * u, hy + 22 * u, 4 * u, 0x17FFFFFF);
            Ui.rrect(x1 + pad - 3 * u, hy + 5 * u, x1 + pad - 1.5f * u, hy + 17 * u, 0.75f * u, 0xFF000000 | RED);
            for (int i = 0; i < shown; i++) {
                Entry e = list.get(i);
                float ry = y + i * rowH;
                if (i != sel && a(H_ROW + i) > 0.01f) Ui.rrect(x1 + pad - 3 * u, ry, x2 - pad + 3 * u, ry + 22 * u, 4 * u, (Math.round(0x0E * a(H_ROW + i)) << 24) | 0xFFFFFF);
                float ic = 16 * u, ix = x1 + pad + 2 * u, iy = ry + 3 * u;
                entryIcon(e, ix, iy, ic, i == sel);
                float tx = ix + ic + 7 * u, maxW = x2 - pad - tx;
                Ui.text(fit(e.name, maxW, 0.74f * u), tx, ry + 4.5f * u, i == sel ? 0xFFFFFFFF : 0xD9FFFFFF, 0.74f * u);
                String sub = mp ? e.sub : ago(e.when);
                int subCol = 0x73FFFFFF;
                if (mp) {   // live: players online and ping, with a coloured dot
                    ServerPing.Result r = ServerPing.get(e.id);
                    if (r != null && r.ok()) {
                        Ui.rrect(tx, ry + 14.6f * u, tx + 3 * u, ry + 17.6f * u, 1.5f * u, r.ms() < 80 ? 0xFF4ADE80 : r.ms() < 160 ? 0xFFFACC15 : 0xFFF87171);
                        tx += 5 * u; maxW -= 5 * u;
                        sub = String.format(java.util.Locale.ROOT, "%,d online  ·  %d ms", r.online(), r.ms());
                        subCol = 0x99FFFFFF;
                    } else if (r != null) sub = "Offline  ·  " + e.sub;
                }
                if (!sub.isEmpty()) Ui.text(fit(sub, maxW, 0.58f * u), tx, ry + 13.5f * u, subCol, 0.58f * u);
                hit(x1 + pad - 3 * u, ry, x2 - pad + 3 * u, ry + 22 * u, H_ROW + i);
            }
        }
        y += rows * rowH + 6 * u;
        // PLAY
        float bh = 28 * u, pa = a(H_PLAY);
        Ui.rrect(x1 + pad, y, x2 - pad, y + bh, 5 * u, mix(0xFFEDEFF2, 0xFFFFFFFF, pa), mix(0xFFCDD2D9, 0xFFE2E6EB, pa));
        Ui.rrect(x1 + pad + 5 * u, y, x2 - pad - 5 * u, y + Math.max(0.5f, 1 / Ui.scale()), 0, 0x40FFFFFF);
        String play = list.isEmpty() ? (mp ? "ADD A SERVER" : "CREATE A WORLD") : "PLAY";
        float ps = 0.95f * u;
        Ui.text(play, (x1 + x2) / 2 - Ui.width(play, ps) / 2, y + (bh - 7 * ps) / 2, 0xFF121317, ps);
        hit(x1 + pad, y, x2 - pad, y + bh, H_PLAY);
        y += bh + 8 * u;
        String all = mp ? "All servers" : "All worlds";
        float as = 0.64f * u, aw = Ui.width(all + "  ›", as);
        Ui.text(all + "  ›", (x1 + x2) / 2 - aw / 2, y, mix(0x8CFFFFFF, 0xFFFFFFFF, a(H_ALL)), as);
        hit((x1 + x2) / 2 - aw / 2 - 4 * u, y - 3 * u, (x1 + x2) / 2 + aw / 2 + 4 * u, y + 9 * u, H_ALL);
    }
    private static float segAnim;
    private static float cardTop, cardLeft;
    /** A world's icon.png / a server's favicon, else its first letter on a tile. */
    private static void entryIcon(Entry e, float x, float y, float s, boolean on) throws Exception {
        Object tex = icon(e);
        Ui.rrect(x, y, x + s, y + s, Math.min(6 * u, s * 0.22f), on ? 0xFF24262D : 0xFF1A1C21);
        if (tex != null) { Ui.image(tex, x, y, s, s, 0, 0, 64, 64, 64, 64); return; }
        String letter = e.name.isEmpty() ? "?" : e.name.substring(0, 1).toUpperCase(java.util.Locale.ROOT);
        float ls = s / (16 * u) * 0.8f * u;
        Ui.text(letter, x + (s - Ui.width(letter, ls)) / 2, y + (s - 7 * ls) / 2, on ? 0xFFFFFFFF : 0xA6FFFFFF, ls);
    }
    private static final java.util.Map<String, Object> icons = new java.util.HashMap<>();
    private static Object icon(Entry e) {
        if (e.icon == null) return null;
        String key = "entry:" + java.util.Arrays.hashCode(e.icon);
        if (icons.containsKey(key)) return icons.get(key);
        Object tex = null;
        try {
            java.awt.image.BufferedImage im = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(e.icon));
            if (im != null) {
                int[] px = new int[64 * 64];
                for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) px[y * 64 + x] = im.getRGB(x * im.getWidth() / 64, y * im.getHeight() / 64);
                tex = Ui.image(key, 64, 64, px);
            }
        } catch (Throwable ignored) {}
        icons.put(key, tex);
        return tex;
    }

    // ------------------------------------------------------------------ first run: "prefer vanilla?" and a short tour
    private static int tour = -1;   // step shown, -1 none
    private static final String[][] TOUR = {
        { "Play", "Pick Singleplayer or Multiplayer, choose a world or server, then press Play. Enter does it too." },
        { "Wardrobe", "Capes, your bunny and emotes. Everyone with Orbit sees what you wear." },
        { "Your player", "Grab your player and throw it around. It walks back home." },
        { "Mods and settings", "Mods, Minecraft settings, fullscreen and the classic menu live up here." },
    };
    private static void firstRun() {
        if (!Hud.ready()) return;
        if (tour < 0 && !Hud.b("menu", "toured", false)) tour = 0;
    }
    private static void tourCard() throws Exception {
        if (tour < 0 || social) return;
        float w = 168 * u, h = 64 * u, x, y;
        switch (tour) {
            case 0 -> { x = cardLeft - w - 8 * u; y = cardTop; }
            case 1 -> { x = W / 2 - w / 2; y = 30 * u; }
            case 2 -> { x = W / 2 + 40 * u; y = H / 2 - h; }
            default -> { x = W - 14 * u - w; y = 30 * u; }
        }
        x = Math.max(8 * u, Math.min(W - w - 8 * u, x));
        for (int i = 2; i >= 1; i--) Ui.rrect(x - i * u, y - i * u + 2 * u, x + w + i * u, y + h + i * u + 2 * u, (7 + i) * u, (0x22 / i) << 24);
        Ui.rrect(x - 0.5f, y - 0.5f, x + w + 0.5f, y + h + 0.5f, 7.5f * u, 0x1FFFFFFF);
        Ui.rrect(x, y, x + w, y + h, 7 * u, 0xF7111216);
        hit(x, y, x + w, y + h, H_MODAL);
        float pad = 9 * u;
        Ui.text("Tour  ·  " + (tour + 1) + " of " + TOUR.length, x + pad, y + pad, 0x80FFFFFF, 0.54f * u);
        Ui.text(TOUR[tour][0], x + pad, y + pad + 9 * u, 0xFFFFFFFF, 0.8f * u);
        wrap(TOUR[tour][1], x + pad, y + pad + 20 * u, w - 2 * pad, 0.56f * u, 0xA6FFFFFF);
        float bw = 38 * u, bh = 13 * u, bx2 = x + w - pad, by = y + h - pad - bh;
        String next = tour == TOUR.length - 1 ? "Done" : "Next";
        Ui.rrect(bx2 - bw, by, bx2, by + bh, 4 * u, mix(0xFFE8EAED, 0xFFFFFFFF, a(H_TOUR_NEXT)));
        Ui.text(next, bx2 - bw / 2 - Ui.width(next, 0.6f * u) / 2, by + (bh - 4.2f * u) / 2, 0xFF121317, 0.6f * u);
        hit(bx2 - bw, by, bx2, by + bh, H_TOUR_NEXT);
        Ui.text("Skip tour", x + pad, by + (bh - 4 * u) / 2, mix(0x80FFFFFF, 0xFFFFFFFF, a(H_TOUR_SKIP)), 0.56f * u);
        hit(x + pad - 3 * u, by, x + pad + Ui.width("Skip tour", 0.56f * u) + 3 * u, by + bh, H_TOUR_SKIP);
    }
    /** Word-wrapped text, top-left at (x, y). */
    private static void wrap(String s, float x, float y, float w, float sc, int col) throws Exception {
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String t = line.length() == 0 ? word : line + " " + word;
            if (Ui.width(t, sc) > w && line.length() > 0) { Ui.text(line.toString(), x, y, col, sc); y += 9 * sc; line = new StringBuilder(word); }
            else line = new StringBuilder(t);
        }
        if (line.length() > 0) Ui.text(line.toString(), x, y, col, sc);
    }
    private static String fit(String t, float max, float sc) throws Exception {
        if (Ui.width(t, sc) <= max) return t;
        while (t.length() > 1 && Ui.width(t + "…", sc) > max) t = t.substring(0, t.length() - 1);
        return t.trim() + "…";
    }

    // ------------------------------------------------------------------ Social: the party, bigger
    private static long socialAt;
    private static void socialModal() throws Exception {
        float t = ease(Math.min(1f, (System.currentTimeMillis() - socialAt) / 220f));
        Ui.rrect(0, 0, W, H, 0, ((int) (0xB4 * t)) << 24);
        float cw = Math.min(W - 40 * u, 300 * u), ch = Math.min(H - 60 * u, 200 * u), x1 = W / 2 - cw / 2, y1 = H / 2 - ch / 2, pad = 14 * u;
        float prev = Ui.alpha; Ui.alpha = t;
        Ui.push(W / 2, H / 2, 0.94f + 0.06f * t);
        try {
            for (int i = 3; i >= 1; i--) Ui.rrect(x1 - i * 2 * u, y1 - i * 2 * u + 3 * u, x1 + cw + i * 2 * u, y1 + ch + i * 2 * u + 3 * u, (8 + i * 2) * u, (0x18 / i) << 24);
            Ui.rrect(x1, y1, x1 + cw, y1 + ch, 8 * u, 0xF40F1013);
            Ui.rrect(x1 + 10 * u, y1, x1 + cw - 10 * u, y1 + 0.5f * u, 0, 0x26FFFFFF);
            hit(x1, y1, x1 + cw, y1 + ch, H_MODAL);
            // header: icon chip, title, subtitle, round close button
            float hs = 20 * u;
            Ui.rrect(x1 + pad, y1 + pad, x1 + pad + hs, y1 + pad + hs, 6 * u, 0xFF1C1E24);
            peopleIcon(x1 + pad + hs / 2, y1 + pad + hs / 2, 0.9f * u, 0xE6FFFFFF);
            Ui.text("Social", x1 + pad + hs + 8 * u, y1 + pad + 1 * u, 0xFFFFFFFF, 0.95f * u);
            Ui.text("Party and voice", x1 + pad + hs + 8 * u, y1 + pad + 11.5f * u, 0x80FFFFFF, 0.6f * u);
            float bx = x1 + cw - pad - 14 * u, by = y1 + pad + 3 * u, ca = a(H_CLOSE_MODAL);
            Ui.rrect(bx, by, bx + 14 * u, by + 14 * u, 7 * u, mix(0xFF1A1C21, 0xFF2C2F37, ca));
            Ui.text("×", bx + 7 * u - Ui.width("×", 0.8f * u) / 2, by + 3 * u, mix(0x99FFFFFF, 0xFFFFFFFF, ca), 0.8f * u);
            hit(bx, by, bx + 14 * u, by + 14 * u, H_CLOSE_MODAL);
            float dy = y1 + pad + hs + 10 * u;
            Ui.rrect(x1 + pad, dy, x1 + cw - pad, dy + 0.5f * u, 0, 0x14FFFFFF);
            List<Party.Member> ms = Party.members(screenClass.getClassLoader());
            float y = dy + 10 * u;
            if (ms.size() < 2) {   // empty state, centred
                float cx = x1 + cw / 2, cy = y + 24 * u, r = 11 * u;
                for (int i = -1; i <= 1; i++) {
                    float ox = cx + i * 15 * u, sc = i == 0 ? 1.15f : 0.95f;
                    if (i == 0) continue;
                    Ui.rrect(ox - r * sc, cy - r * sc, ox + r * sc, cy + r * sc, r * sc, 0xFF16181C);
                    Ui.rrect(ox - r * sc + 1.5f * u, cy - r * sc + 1.5f * u, ox + r * sc - 1.5f * u, cy + r * sc - 1.5f * u, r * sc, 0xFF22252C);
                }
                float rc = r * 1.15f;
                Ui.rrect(cx - rc - 2 * u, cy - rc - 2 * u, cx + rc + 2 * u, cy + rc + 2 * u, rc + 2 * u, 0xFF0F1013);
                Ui.rrect(cx - rc, cy - rc, cx + rc, cy + rc, rc, 0xFF2A2D35);
                peopleIcon(cx, cy, 1.1f * u, 0xCCFFFFFF);
                String h = "No party yet";
                Ui.text(h, cx - Ui.width(h, 0.82f * u) / 2, cy + rc + 9 * u, 0xFFFFFFFF, 0.82f * u);
                String l1 = "Make one in the Orbit launcher and share its code.", l2 = "Friends show up here with live voice status.";
                Ui.text(l1, cx - Ui.width(l1, 0.6f * u) / 2, cy + rc + 21 * u, 0x80FFFFFF, 0.6f * u);
                Ui.text(l2, cx - Ui.width(l2, 0.6f * u) / 2, cy + rc + 29 * u, 0x80FFFFFF, 0.6f * u);
                String chip = "Orbit  ›  Party";
                float chw = Ui.width(chip, 0.6f * u) + 16 * u, chy = cy + rc + 42 * u;
                Ui.rrect(cx - chw / 2, chy, cx + chw / 2, chy + 13 * u, 6.5f * u, 0xFF1C1E24);
                Ui.text(chip, cx - Ui.width(chip, 0.6f * u) / 2, chy + 3.5f * u, 0xCCFFFFFF, 0.6f * u);
            } else {
                label("PARTY  ·  " + ms.size() + " / 5", x1 + pad, y);
                y += 10 * u;
                for (int i = 0; i < ms.size(); i++) {
                    Party.Member pm = ms.get(i);
                    float ry = y + i * 24 * u;
                    Ui.rrect(x1 + pad, ry, x1 + cw - pad, ry + 21 * u, 5 * u, 0x0CFFFFFF);
                    Party.head(pm, x1 + pad + 4 * u, ry + 3.5f * u, 14 * u);
                    float nx = x1 + pad + 24 * u;
                    Ui.text(pm.name(), nx, ry + 4 * u, 0xFFFFFFFF, 0.74f * u);
                    if (pm.me()) Ui.text("you", nx + Ui.width(pm.name(), 0.74f * u) + 5 * u, ry + 5 * u, 0x66FFFFFF, 0.56f * u);
                    String st = (pm.leader() ? "Leader  ·  " : "") + (pm.tier() != null ? pm.tier() : "Orbit");
                    Ui.text(st, nx, ry + 12.5f * u, 0x80FFFFFF, 0.56f * u);
                    // voice: a dot and a word on the right; green while talking
                    String vs = pm.muted() ? "Muted" : pm.speaking() ? "Talking" : "In voice";
                    int vc = pm.muted() ? 0xFF6B707C : pm.speaking() ? 0xFF4ADE80 : 0xFFB0B4BC;
                    float vw = Ui.width(vs, 0.58f * u), vx = x1 + cw - pad - 8 * u - vw;
                    Ui.rrect(vx - 9 * u, ry + 8.5f * u, vx - 5 * u, ry + 12.5f * u, 2 * u, vc);
                    Ui.text(vs, vx, ry + 7.5f * u, vc, 0.58f * u);
                }
            }
        } finally { Ui.pop(); Ui.alpha = prev; }
    }
    /** Two little people (head + shoulders), drawn with rounded boxes. */
    private static void peopleIcon(float cx, float cy, float s, int col) throws Exception {
        int back = (((col >>> 24) * 5 / 10) << 24) | (col & 0xFFFFFF);
        Ui.rrect(cx + 1.5f * s, cy - 4.5f * s, cx + 5.5f * s, cy - 0.5f * s, 2 * s, back);
        Ui.rrect(cx + 0.5f * s, cy + 0.5f * s, cx + 6.5f * s, cy + 4.5f * s, 2.5f * s, back);
        Ui.rrect(cx - 4.5f * s, cy - 5 * s, cx + 0.5f * s, cy, 2.5f * s, col);
        Ui.rrect(cx - 6 * s, cy + 1 * s, cx + 2 * s, cy + 5.5f * s, 3 * s, col);
    }

    // ------------------------------------------------------------------ input
    public static boolean mouseClicked(Object self, Object click, boolean doubled) {
        try {
            double x = (Double) clickX.invoke(click), y = (Double) clickY.invoke(click);
            if ((Integer) clickButton.invoke(click) != 0) return true;
            if (leaving > 0) return true;
            int id = hitAt(x, y);
            if (id == H_MODEL && !social) { grab((float) x, (float) y); return true; }
            if (social && id != H_MODAL && id != H_CLOSE_MODAL && id != H_SOCIAL) { social = false; return true; }
            if (more && id != H_MORE && id != H_MODAL && !(id >= H_LINK && id < H_LINK + 8) && id != H_CLASSIC) { more = false; return true; }
            if (more && (id >= H_LINK && id < H_LINK + 8 || id == H_CLASSIC)) more = false;
            act(self, id);
        } catch (Throwable t) { System.out.println("[Orbit] title menu click error: " + t); }
        return true;
    }
    private static void act(Object self, int id) throws Throwable {
        Object mc = mc();
        List<Entry> list = mp ? servers : worlds;
        switch (id) {
            case H_PLAY_TAB -> { social = false; more = false; }
            case H_MORE -> more = !more;
            case H_FULL -> { Object win = Refl.method(mc, "method_22683").invoke(mc); Refl.method(win, "method_4500").invoke(win); }
            case H_MODS -> { int i = modsLink(); if (i >= 0) onClick.invoke(links.get(i), newClick.newInstance(0.0, 0.0, newMouse.newInstance(0, 0)), false); }
            case H_ACCOUNT -> Wardrobe.open();
            case H_MPLAY -> Music.command("toggle");
            case H_MPREV -> Music.command("prev");
            case H_MNEXT -> Music.command("next");
            case H_TOUR_NEXT -> { if (++tour >= TOUR.length) { tour = -1; Hud.put("menu", "toured", "true"); Hud.save(); } }
            case H_TOUR_SKIP -> { tour = -1; Hud.put("menu", "toured", "true"); Hud.save(); }
            case H_WARDROBE -> Wardrobe.open();
            case H_SOCIAL, H_CLOSE_MODAL -> { social = !social; socialAt = System.currentTimeMillis(); }
            case H_STATS -> RankedView.open();
            case H_SETTINGS -> setScreen.invoke(mc, newOptions.newInstance(self, fOptions.get(mc)));
            case H_QUIT -> Refl.method(mc, "method_1592").invoke(mc);
            case H_SP, H_MP -> { mp = id == H_MP; sel = 0; Hud.put("menu", "mode", mp ? "mp" : "sp"); Hud.save(); }
            case H_PLAY -> play(self, list);
            case H_ALL -> setScreen.invoke(mc, (mp ? newMulti : newSelectWorld).newInstance(self));
            case H_CLASSIC -> { classicOnce = true; setScreen.invoke(mc, titleClass.getConstructor().newInstance()); }
            default -> {
                if (id >= H_ROW && id < H_ROW + 6) {
                    int i = id - H_ROW;
                    if (i == sel && System.currentTimeMillis() - lastRowClick < 400) play(self, list);   // double-click a row: play it
                    sel = i; lastRowClick = System.currentTimeMillis();
                } else if (id >= H_LINK && id < H_LINK + links.size()) {
                    Object w = links.get(id - H_LINK);
                    onClick.invoke(w, newClick.newInstance(0.0, 0.0, newMouse.newInstance(0, 0)), false);
                }
            }
        }
    }
    private static long lastRowClick;
    private static long leaving;
    private static Object classic;
    private static Runnable pending;
    private static void play(Object self, List<Entry> list) throws Throwable {
        Object mc = mc();
        if (list.isEmpty()) { setScreen.invoke(mc, (mp ? newMulti : newSelectWorld).newInstance(self)); return; }
        if (leaving > 0) return;
        Entry e = list.get(Math.max(0, Math.min(list.size() - 1, sel)));
        boolean multi = mp;
        leaving = System.currentTimeMillis();
        pending = () -> { try { start(self, e, multi); } catch (Throwable t) { leaving = 0; System.out.println("[Orbit] title menu play: " + t); } };
    }
    private static void start(Object self, Entry e, boolean mp) throws Throwable {
        Join.hint = mp ? null : e.name();   // the card names the world before the integrated server is up
        Object mc = mc();
        ClassLoader cl = mc.getClass().getClassLoader();
        if (mp) {   // ConnectScreen.connect(parent, client, ServerAddress.parse(address), info, quickPlay=false, cookies=null)
            Class<?> addr = Class.forName("net.minecraft.class_639", false, cl), info = Class.forName("net.minecraft.class_642", false, cl);
            Object address = addr.getMethod("method_2950", String.class).invoke(null, e.id);
            Object si = null;
            for (Constructor<?> k : info.getConstructors()) if (k.getParameterCount() == 3) {
                Object type = k.getParameterTypes()[2].getEnumConstants()[0];   // ServerInfo.ServerType.OTHER
                for (Object t : k.getParameterTypes()[2].getEnumConstants()) if (((Enum<?>) t).name().equals("OTHER")) type = t;
                si = k.newInstance(e.name, e.id, type);
            }
            Class<?> cs = Class.forName("net.minecraft.class_412", false, cl);
            Method connect = null;
            for (Method m : cs.getMethods()) if (m.getName().equals("method_36877")) connect = m;
            connect.invoke(null, self, mc, address, si, false, null);
        } else {    // IntegratedServerLoader.start(levelName, onCancel): back to this menu if it is cancelled
            Object loader = Refl.method(mc, "method_41735").invoke(mc);
            Runnable back = () -> { try { setScreen.invoke(mc, titleClass.getConstructor().newInstance()); } catch (Throwable ignored) {} };
            Refl.method(loader, "method_57784", String.class, Runnable.class).invoke(loader, e.id, back);
        }
    }

    public static boolean keyPressed(Object self, Object keyInput) {
        try {
            int key = (Integer) keyCode.invoke(keyInput);
            List<Entry> list = mp ? servers : worlds;
            if (key == 256) { if (more) more = false; else if (tour >= 0) act(self, H_TOUR_SKIP); else if (social) social = false; return true; }   // Esc
            if (social) return true;
            if (key == 257 || key == 335) play(self, list);                                     // Enter
            else if (key == 258) act(self, mp ? H_SP : H_MP);                                   // Tab: switch
            else if (key == 264) sel = Math.min(Math.max(0, list.size() - 1), sel + 1);        // Down
            else if (key == 265) sel = Math.max(0, sel - 1);                                    // Up
        } catch (Throwable t) { System.out.println("[Orbit] title menu key error: " + t); }
        return true;
    }
    public static boolean mouseScrolled(double v) {
        List<Entry> list = mp ? servers : worlds;
        if (v < 0) sel = Math.min(Math.max(0, list.size() - 1), sel + 1); else if (v > 0) sel = Math.max(0, sel - 1);
        return true;
    }

    // ------------------------------------------------------------------ helpers
    private static Object mc() {
        Object c = Ui.mc();
        if (c != null) return c;
        try { Ui.early = c = Class.forName("net.minecraft.class_310", false, Thread.currentThread().getContextClassLoader()).getMethod("method_1551").invoke(null); } catch (Throwable t) { }
        return c;
    }
    private static String myName;
    static String name() {
        if (myName == null) {
            try { Object mc = mc(); Object s = Refl.method(mc, "method_1548").invoke(mc); myName = (String) Refl.method(s, "method_1676").invoke(s); }
            catch (Throwable t) { myName = "Player"; }
        }
        return myName;
    }

    // Test only: -Dorbit.test.titleshot=<secs> saves a screenshot of the Orbit title menu that long after it first shows
    // (and, with -Dorbit.test.titlesocial=true, with the Social panel open).
    private static final long SHOT_MS = Long.getLong("orbit.test.titleshot", -1) * 1000;
    private static long shotAt;
    private static boolean actDone;
    static void testShot() {
        if (SHOT_MS < 0 || !ready || opened == 0 || shotAt < 0) return;
        long now = System.currentTimeMillis();
        if (shotAt == 0) { shotAt = opened + SHOT_MS; if (Boolean.getBoolean("orbit.test.titlesocial")) social = true; return; }
        int act = Integer.getInteger("orbit.test.titleact", -1);   // test only: press this menu item 2 s before the shot
        if (act >= 0 && !actDone && now >= shotAt - 2000) {
            actDone = true;
            try { Object mc = mc(); act(mc.getClass().getField("field_1755").get(mc), act); System.out.println("[Orbit] title test act " + act); }
            catch (Throwable t) { System.out.println("[Orbit] title test act failed: " + t); t.printStackTrace(System.out); }
        }
        if (now < shotAt) return;
        shotAt = -1;
        try {
            Object mc = mc();
            Object fb = Refl.method(mc, "method_1522").invoke(mc);
            java.io.File dir = (java.io.File) Refl.field(mc, "field_1697").get(mc);
            ClassLoader cl = mc.getClass().getClassLoader();
            Class<?> rec = Class.forName("net.minecraft.class_318", false, cl);
            java.util.function.Consumer<Object> done = x -> System.out.println("[Orbit] title test shot saved");
            rec.getMethod("method_1659", java.io.File.class, Class.forName("net.minecraft.class_276", false, cl), java.util.function.Consumer.class).invoke(null, dir, fb, done);
        } catch (Throwable t) { System.out.println("[Orbit] title test shot failed: " + t); }
    }
}
