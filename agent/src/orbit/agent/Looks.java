package orbit.agent;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Looks: Orbit's screen for Pack Tweaks, Custom Skies and PvP Packs (Tweaks does the work). Same glass as the Right Shift
 * menu: slate panel, sidebar with the three pages, soft-white accent, eased open/close, page fades, card lift, knobs.
 * Live tweaks change as you click; anything that lives in a resource pack (clear glass, ores, XP bar, pumpkin, sun/moon,
 * the sky, the pack order) is applied in one reload when the screen closes.
 */
public final class Looks {
    private Looks() {}

    static final int TWEAKS = 0, SKIES = 1, PACKS = 2, PAINT = 3;
    private static final String[] PAGES = { "Pack Tweaks", "Custom Skies", "PvP Packs", "Pack Maker" };
    private static final int ACC = Modules.ACC, INK = 0xFF121317;

    private static java.lang.reflect.Constructor<?> make;
    private static Method setScreen, literal, clickX, clickY, clickBtn, keyCode, codepoint;
    private static int page;
    private static long openedAt, closingAt, lastFrame, pageAt;
    private static float X1, Y1, X2, Y2, SB, scroll, scrollTo, maxScroll;
    private static boolean skyJump = true;
    private static final List<Object[]> hits = new ArrayList<>();
    private static String hoverAct, drag;
    private static Object hoverRef, dragRef;
    private static final Map<Object, float[]> anim = new HashMap<>();
    private static String sigAtOpen;
    private static List<String> order;            // enabled user packs, top first (what PvP Packs edits)
    private static boolean packsDirty;
    private static volatile List<Tweaks.PackInfo> packs;
    private static final StringBuilder search = new StringBuilder();
    private static float hue, sat, bri;           // the XP colour picker, kept in HSV so dragging is smooth

    // ------------------------------------------------------------------ open / close
    static void open(int tab) {
        try {
            Object mc = Hud.client();
            if (make == null) {
                ClassLoader cl = mc.getClass().getClassLoader();
                Class<?> text = Class.forName("net.minecraft.class_2561", false, cl), click = Class.forName("net.minecraft.class_11909", false, cl), ki = Class.forName("net.minecraft.class_11908", false, cl);
                setScreen = Refl.method(mc, "method_1507", Class.forName("net.minecraft.class_437", false, cl));
                literal = text.getMethod("method_43470", String.class);
                clickX = click.getMethod("comp_4798"); clickY = click.getMethod("comp_4799"); clickBtn = click.getMethod("method_74245");
                keyCode = ki.getMethod("comp_4795");
                codepoint = Class.forName("net.minecraft.class_11905", false, cl).getMethod("comp_4793");
                make = Wardrobe.defineScreen(cl, "net/minecraft/OrbitLooksScreen", "orbit/agent/Looks");
            }
            Hud.save();
            page = tab; openedAt = pageAt = System.currentTimeMillis(); closingAt = 0; lastFrame = 0;
            scroll = scrollTo = 0; anim.clear(); drag = null; search.setLength(0); skyJump = true;
            sigAtOpen = sig(); order = Tweaks.enabledTopFirst(); packsDirty = false; PackMaker.changed = false; PackMaker.load(); pmScroll = pmScrollTo = 0; pmNote = null; PackMaker.query.setLength(0); PackMaker.searchFocus = false;
            float[] h = java.awt.Color.RGBtoHSB((Tweaks.xpRgb() >> 16) & 255, (Tweaks.xpRgb() >> 8) & 255, Tweaks.xpRgb() & 255, null);
            hue = h[0]; sat = h[1]; bri = h[2];
            if (packs == null) {
                Thread t = new Thread(() -> {
                    List<Tweaks.PackInfo> l = Tweaks.scanPacks();
                    for (String id : Tweaks.SKY_IDS) thumbs.put(id, Tweaks.thumb(id, 160, 90));
                    thumbs.put("vanilla", Tweaks.thumb("vanilla", 160, 90));
                    packs = l;
                }, "Orbit packs scan");
                t.setDaemon(true); t.start();
            }
            setScreen.invoke(mc, make.newInstance(literal.invoke(null, "Orbit Looks")));
        } catch (Throwable t) { System.out.println("[Orbit] looks open: " + t); }
    }
    private static final Map<String, int[]> thumbs = new java.util.concurrent.ConcurrentHashMap<>();
    /** The settings that live in the pack: when these change, closing rebuilds it. */
    private static String sig() {
        StringBuilder b = new StringBuilder();
        for (String k : new String[] { "glass", "ores", "xp", "pumpkin" }) b.append(Tweaks.on(k)).append(',');
        return b.append(Tweaks.on("xp") ? Tweaks.xpRgb() : 0).append(',').append(Hud.s("sky", "id", "vanilla")).append(',').append(Hud.b("sky", "sun", true)).append(',').append(Hud.b("sky", "moon", true)).append(',').append(Hud.b("sky", "timeOfDay", true)).toString();
    }
    private static void requestClose() { if (closingAt == 0) closingAt = System.currentTimeMillis(); }
    private static boolean dirty() { return packsDirty || PackMaker.changed || !sig().equals(sigAtOpen); }
    public static void removed() {
        HudEditor.hideHud(false);
        Hud.save();
        if (dirty()) { Tweaks.apply(packsDirty ? order : null); sigAtOpen = sig(); packsDirty = false; PackMaker.changed = false; }
        packs = null;   // rescan next time: the folder may have changed
    }

    // ------------------------------------------------------------------ helpers
    private static float anim(Object key, boolean on, float dt, float tau) {
        float[] a = anim.computeIfAbsent(key, k -> new float[] { on ? 1 : 0 });
        a[0] = Modules.approach(a[0], on ? 1 : 0, dt, tau);
        return a[0];
    }
    private static float animTo(Object key, float to, float dt, float tau) {
        float[] a = anim.computeIfAbsent(key, k -> new float[] { to });
        a[0] = Modules.approach(a[0], to, dt, tau);
        return a[0];
    }
    private static void hit(float x1, float y1, float x2, float y2, String act, Object ref) { hits.add(new Object[] { x1, y1, x2, y2, act, ref }); }
    private static Object[] hitAt(double x, double y) {
        Object[] f = null;
        for (Object[] h : hits) if (x >= (Float) h[0] && x < (Float) h[2] && y >= (Float) h[1] && y < (Float) h[3]) f = h;
        return f;
    }
    private static boolean over(String act, Object ref) { return act.equals(hoverAct) && (ref == null || ref.equals(hoverRef)); }
    private static void sw(float x, float y, boolean on, Object key, float dt) throws Exception {
        float t = anim(key, on, dt, 0.045f), w = 15, h = 8;
        Ui.rrect(x, y, x + w, y + h, h / 2, Modules.mix(0xFF2A2D35, ACC, t));
        float kx = x + 1 + (w - h) * t;
        Ui.rrect(kx, y + 1, kx + h - 2, y + h - 1, (h - 2) / 2f, Modules.mix(0xFF6B707C, INK, t));
    }
    private static float btn(float x, float y, String label, String act, Object ref, boolean primary) throws Exception {
        float w = Ui.width(label, 0.62f) + 14, h = 14;
        boolean o = over(act, ref);
        if (primary) Ui.rrect(x, y, x + w, y + h, 4, o ? 0xFFFFFFFF : ACC);
        else Ui.rrect(x, y, x + w, y + h, 4, o ? 0x24FFFFFF : 0x10FFFFFF);
        Ui.text(label, x + 7, y + 4.2f, primary ? INK : o ? 0xFFFFFFFF : 0xCCFFFFFF, 0.62f);
        hit(x, y, x + w, y + h, act, ref);
        return w;
    }
    private static void closeX(float kx, float ky) throws Exception {
        boolean o = over("close", null);
        if (o) Ui.rrect(kx, ky, kx + 15, ky + 15, 7.5f, 0x14FFFFFF);
        Ui.line(kx + 5, ky + 5, kx + 10, ky + 10, 1.1f, o ? 0xFFFFFFFF : 0x99FFFFFF);
        Ui.line(kx + 10, ky + 5, kx + 5, ky + 10, 1.1f, o ? 0xFFFFFFFF : 0x99FFFFFF);
        hit(kx, ky, kx + 15, ky + 15, "close", null);
    }
    private static void layout() {
        int W = Hud.width(), H = Hud.height();
        float pw = Math.min(W - 16, 640), ph = Math.min(H - 16, 360);
        X1 = Math.round((W - pw) / 2); Y1 = Math.round((H - ph) / 2); X2 = X1 + pw; Y2 = Y1 + ph;
        SB = pw < 460 ? 104 : 124;
    }

    // ------------------------------------------------------------------ frame
    public static void background(Object ctx, int mx, int my, float d) { }
    public static void render(Object ctx, int mx, int my, float delta) {
        try {
            Ui.frame(ctx);
            HudEditor.hideHud(true);
            Ui.coveredAt = System.currentTimeMillis();
            Tweaks.pollReload();
            layout();
            long now = System.currentTimeMillis();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
            lastFrame = now;
            float open = Modules.ease((now - openedAt) / 190f);
            if (closingAt != 0) {
                float c = Math.min(1, (now - closingAt) / 130f);
                open = Math.min(open, 1 - c * c);
                if (c >= 1) { setScreen.invoke(Hud.client(), (Object) null); return; }
            }
            Hud.fillOn(ctx, 0, 0, Hud.width(), Hud.height(), Math.round(0x8C * open) << 24 | 0x050608);
            hits.clear();
            float prev = Ui.alpha;
            Ui.alpha = open;
            Ui.push((X1 + X2) / 2, (Y1 + Y2) / 2, 0.95f + 0.05f * open);
            try {
                for (int i = 3; i >= 1; i--) Ui.rrect(X1 - i * 2, Y1 - i * 2 + 3, X2 + i * 2, Y2 + i * 2 + 3, 10 + i * 2, (0x16 / i) << 24);
                Ui.rrect(X1, Y1, X2, Y2, 10, 0xE6101114);
                Ui.rrect(X1, Y1, X1 + SB, Y2, 10, 0x40000000);
                Ui.rrect(X1 + SB, Y1 + 8, X1 + SB + 0.5f, Y2 - 8, 0, 0x14FFFFFF);
                Ui.rrect(X1 + 10, Y1, X2 - 10, Y1 + 0.5f, 0, 0x22FFFFFF);
                sidebar(dt);
                float fade = Modules.ease((now - pageAt) / 170f), p2 = Ui.alpha;
                Ui.alpha = p2 * fade;
                float slide = (1 - fade) * 8;
                try {
                    if (page == TWEAKS) tweaksPage(dt, slide, mx, my);
                    else if (page == SKIES) skiesPage(dt, slide);
                    else if (page == PAINT) paintPage(dt, slide, mx, my);
                    else packsPage(dt, slide);
                } finally { Ui.alpha = p2; }
                footer();
            } finally { Ui.pop(); Ui.alpha = prev; }
            Object[] h = hitAt(mx, my);
            hoverAct = h == null ? null : (String) h[4];
            hoverRef = h == null ? null : h[5];
        } catch (Throwable t) { System.out.println("[Orbit] looks draw error: " + t); }
    }

    private static void sidebar(float dt) throws Exception {
        float x1 = X1, x2 = X1 + SB;
        Ui.text("Orbit", x1 + 12, Y1 + 11, 0xFFF4F5F8, 0.85f);
        Ui.text("Looks", x1 + 12 + Ui.width("Orbit ", 0.85f), Y1 + 11, 0x80FFFFFF, 0.85f);
        float y = Y1 + 34, rh = 17;
        float ind = animTo("ind", y + page * rh, dt, 0.05f);
        Ui.rrect(x1 + 6, ind, x2 - 6, ind + rh - 2, 4, 0x14FFFFFF);
        Ui.rrect(x1 + 6, ind + 4, x1 + 7.5f, ind + rh - 6, 0.75f, ACC);
        for (int i = 0; i < PAGES.length; i++) {
            float ry = y + i * rh;
            boolean on = i == page, o = over("page", i);
            if (o && !on) Ui.rrect(x1 + 6, ry, x2 - 6, ry + rh - 2, 4, 0x0AFFFFFF);
            pageIcon(i, x1 + 13, ry + 3.5f, on ? 0xFFFFFFFF : 0x80FFFFFF);
            Ui.text(PAGES[i], x1 + 26, ry + 4.6f, on ? 0xFFFFFFFF : o ? 0xE6FFFFFF : 0x99FFFFFF, 0.7f);
            hit(x1 + 6, ry, x2 - 6, ry + rh - 2, "page", i);
        }
        // what's on, at a glance
        float sy = y + PAGES.length * rh + 10;
        Ui.rrect(x1 + 12, sy - 4, x2 - 12, sy - 3.5f, 0, 0x12FFFFFF);
        Ui.text("ACTIVE", x1 + 12, sy + 1, 0x59FFFFFF, 0.52f);
        sy += 10;
        int n = 0;
        for (T t : TW) if (Tweaks.on(t.key)) n++;
        String sky = Hud.s("sky", "id", "vanilla");
        String[][] rows = { { n + " of " + TW.length, "tweaks" }, { sky.startsWith("pack:") ? packName(sky.substring(5)) : Tweaks.skyName(sky), "sky" }, { String.valueOf(order == null ? 0 : order.size()), "packs on" } };
        for (String[] r : rows) {
            Ui.text(Modules.fit(r[0], SB - 30 - Ui.width(r[1], 0.56f), 0.62f), x1 + 12, sy, 0xE6FFFFFF, 0.62f);
            Ui.text(r[1], x2 - 12 - Ui.width(r[1], 0.56f), sy + 0.6f, 0x59FFFFFF, 0.56f);
            sy += 11;
        }
        // the preset, always one click away
        float by = Y2 - 30;
        boolean o = over("preset", null), all = presetOn();
        Ui.rrect(x1 + 8, by, x2 - 8, by + 20, 5, all ? 0x14FFFFFF : o ? 0xFFFFFFFF : ACC);
        String l1 = all ? "Orbit PvP is on" : "Orbit PvP preset";
        Ui.text(l1, x1 + SB / 2 - Ui.width(l1, 0.64f) / 2, by + 3.6f, all ? 0xCCFFFFFF : INK, 0.64f);
        String l2 = all ? "click to turn it off" : "fire, shield, sword, glass";
        Ui.text(l2, x1 + SB / 2 - Ui.width(l2, 0.5f) / 2, by + 12, all ? 0x66FFFFFF : 0x99121317, 0.5f);
        hit(x1 + 8, by, x2 - 8, by + 20, "preset", null);
    }
    private static void pageIcon(int i, float x, float y, int col) throws Exception {
        if (i == 0) { Ui.rrect(x, y + 1, x + 8, y + 2, 0.5f, col); Ui.rrect(x, y + 6, x + 8, y + 7, 0.5f, col); Ui.rrect(x + 1, y, x + 4, y + 3, 1.5f, col); Ui.rrect(x + 4.5f, y + 5, x + 7.5f, y + 8, 1.5f, col); }
        else if (i == 1) { Ui.rrect(x + 1, y + 1, x + 7, y + 7, 3, col); Ui.rrect(x + 2.2f, y + 2.2f, x + 5.8f, y + 5.8f, 1.8f, 0xFF15171B); Ui.line(x - 0.5f, y + 5.5f, x + 8.5f, y + 2.5f, 0.9f, col); }
        else if (i == 3) { Ui.line(x + 1.5f, y + 6.5f, x + 6.5f, y + 1.5f, 1.6f, col); Ui.rrect(x, y + 6, x + 2.5f, y + 8.5f, 1.2f, col); }
        else { Ui.rrect(x, y + 2, x + 6, y + 8, 1, col); Ui.rrect(x + 2, y, x + 8, y + 6, 1, col); Ui.rrect(x + 3, y + 1, x + 7, y + 5, 0.5f, 0xFF15171B); }
    }
    private static void footer() throws Exception {
        float x1 = X1 + SB + 12, x2 = X2 - 12;
        String s = Tweaks.busy() && Tweaks.status != null ? Tweaks.status
                : dirty() ? "Pack changes apply when you close  ·  one reload"
                : page == TWEAKS ? "Live tweaks change as you click  ·  Esc closes"
                : page == SKIES ? "Skies render through Nuit  ·  the time is only on your screen"
                : page == PAINT ? (pmNote != null ? pmNote : "Type to find any item  ·  left paints, right erases  ·  Z undoes  ·  applies when you close")
                : "Top of the list wins  ·  type to search  ·  Esc closes";
        Ui.text(Modules.fit(s, x2 - x1, 0.56f), x1, Y2 - 12, dirty() || Tweaks.busy() ? 0xE6FFFFFF : 0x59FFFFFF, 0.56f);
    }
    private static float header(String title, String sub) throws Exception {
        float x1 = X1 + SB + 12, x2 = X2 - 12;
        Ui.text(title, x1, Y1 + 10, 0xFFFFFFFF, 0.85f);
        Ui.text(sub, x1 + Ui.width(title, 0.85f) + 6, Y1 + 11.6f, 0x59FFFFFF, 0.56f);
        closeX(x2 - 15, Y1 + 7);
        return x2 - 22;
    }

    // ------------------------------------------------------------------ Pack Tweaks
    /** One tweak: kind 0 switch, 1 switch + slider, 2 switch + colour. */
    private record T(String key, String name, String desc, int icon, int kind, String slider, String label, float min, float max, float def, boolean pack) {}
    private static final T[] TW = {
            new T("fire", "Low fire", "Flames sit low when you burn", 0, 1, "fireH", "Lower", 0.1f, 1f, 0.6f, false),
            new T("shield", "Low shield", "Your shield lower and a touch smaller", 1, 1, "shieldH", "Lower", 0.1f, 1f, 0.5f, false),
            new T("sword", "Small sword", "Swords, axes, maces and spears in hand", 2, 1, "swordS", "Size", 0.45f, 1f, 0.75f, false),
            new T("glass", "Clear glass", "Glass keeps its frame, loses the streaks", 3, 0, null, null, 0, 0, 0, true),
            new T("ores", "Ore outlines", "Each ore ringed in its own colour", 4, 0, null, null, 0, 0, 0, true),
            new T("barrier", "Barrier outlines", "See invisible barriers around you", 5, 0, null, null, 0, 0, 0, false),
            new T("xp", "Custom XP colour", "The XP bar and level in your colour", 6, 2, null, null, 0, 0, 0, true),
            new T("pumpkin", "No pumpkin blur", "A clear view with a pumpkin on", 7, 0, null, null, 0, 0, 0, true) };
    private static void toggle(String key) { Hud.put("tweaks", key, !Tweaks.on(key)); Hud.save(); }
    private static final String[] PRESET = { "fire", "shield", "sword", "glass" };
    private static boolean presetOn() { for (String k : PRESET) if (!Tweaks.on(k)) return false; return true; }
    private static void preset() {
        boolean off = presetOn();
        for (String k : PRESET) Hud.put("tweaks", k, !off);
        Hud.save();
    }

    private static void tweaksPage(float dt, float slide, int mx, int my) throws Exception {
        float right = header("Pack Tweaks", "PvP textures, made from your own packs");
        float x1 = X1 + SB + 12 + slide, x2 = X2 - 12 + slide, top = Y1 + 30, bot = Y2 - 18, gap = 6;
        float cw = (x2 - x1 - gap) / 2;
        float[] colY = { 0, 0 };
        // masonry: each card goes in the shorter column; heights ease as cards open
        float[][] place = new float[TW.length][];
        for (int i = 0; i < TW.length; i++) {
            T t = TW[i];
            float full = t.kind == 0 ? 36 : t.kind == 1 ? 54 : 100;
            float h = 36 + (full - 36) * anim("open:" + t.key, Tweaks.on(t.key), dt, 0.06f);
            int c = colY[0] <= colY[1] + 0.5f ? 0 : 1;
            place[i] = new float[] { x1 + c * (cw + gap), colY[c], h };
            colY[c] += h + gap;
        }
        maxScroll = Math.max(0, Math.max(colY[0], colY[1]) - gap - (bot - top));
        scrollTo = Math.max(0, Math.min(maxScroll, scrollTo));
        scroll = Modules.approach(scroll, scrollTo, dt, 0.06f);
        Ui.clip(x1 - 2 - slide, top, x2 + 2, bot);
        try {
            for (int i = 0; i < TW.length; i++) {
                float cy = top + place[i][1] - scroll;
                if (cy + place[i][2] < top || cy > bot) continue;
                tweakCard(TW[i], place[i][0], cy, cw, place[i][2], dt, top, bot);
            }
        } finally { Ui.unclip(); }
        if (maxScroll > 0) {
            float th = Math.max(16, (bot - top) * (bot - top) / (bot - top + maxScroll)), ty = top + (bot - top - th) * (scroll / maxScroll);
            Ui.rrect(x2 + 4, ty, x2 + 5.5f, ty + th, 0.75f, 0x33FFFFFF);
        }
    }
    private static void tweakCard(T t, float x, float y, float w, float h, float dt, float top, float bot) throws Exception {
        boolean on = Tweaks.on(t.key), o = hoverRef == t;
        float hv = anim("hov:" + t.key, o, dt, 0.05f), a = anim("sw:" + t.key, on, dt, 0.045f);
        y -= hv * 1.2f;
        if (hv > 0.01f) Ui.rrect(x + 1, y + 2, x + w - 1, y + h + 1.5f, 6, Math.round(0x30 * hv) << 24);
        Ui.rrect(x, y, x + w, y + h, 6, Modules.mix(0x0BFFFFFF, 0x17FFFFFF, hv));
        if (on) Ui.rrect(x + 6, y, x + w - 6, y + 0.5f, 0, 0x30FFFFFF);
        float is = 20, ix = x + 7, iy = y + 8;
        Ui.rrect(ix, iy, ix + is, iy + is, 5, Modules.mix(0xFF1B1D22, 0xFF2E3138, a));
        tweakIcon(t.icon, ix + 5, iy + 5, 10, Modules.mix(0x8CFFFFFF, 0xFFFFFFFF, a));
        float tx = ix + is + 7;
        Ui.text(Modules.fit(t.name, w - (tx - x) - 30, 0.7f), tx, y + 9, on ? 0xFFF4F5F8 : 0xCCFFFFFF, 0.7f);
        Ui.text(Modules.fit(t.desc, w - (tx - x) - 10, 0.54f), tx, y + 20, 0x73FFFFFF, 0.54f);
        if (t.pack) { String c = "PACK"; float cw2 = Ui.width(c, 0.44f) + 6, cx = tx + Ui.width(t.name, 0.7f) + 5;
            if (cx + cw2 <= x + w - 28) { Ui.rrect(cx, y + 8, cx + cw2, y + 15, 2, 0x12FFFFFF); Ui.text(c, cx + 3, y + 9.7f, 0x66FFFFFF, 0.44f); } }
        sw(x + w - 22, y + 8, on, "k:" + t.key, dt);
        float hy1 = Math.max(y, top), hy2 = Math.min(y + 34, bot);
        if (hy2 > hy1) hit(x, hy1, x + w, hy2, "tweak", t);
        if (h < 40) return;
        float prev = Ui.alpha;
        Ui.alpha = prev * Math.min(1, (h - 38) / 14);
        try {
            if (t.kind == 1) slider(t, x + 12, x + w - 12, y + 40, top, bot);
            else if (t.kind == 2) picker(x + 12, x + w - 12, y + 38, top, bot);
        } finally { Ui.alpha = prev; }
    }
    private static void slider(T t, float x1, float x2, float y, float top, float bot) throws Exception {
        float v = Tweaks.val(t.slider, t.def), k = (v - t.min) / (t.max - t.min);
        String vs = Math.round(v * 100) + "%";
        Ui.text(t.label, x1, y + 0.5f, 0x80FFFFFF, 0.56f);
        float lw = 30, tx1 = x1 + lw, tx2 = x2 - 26;
        Ui.rrect(tx1, y + 2, tx2, y + 4, 1, 0xFF23262D);
        Ui.rrect(tx1, y + 2, tx1 + (tx2 - tx1) * k, y + 4, 1, ACC);
        float kx = tx1 + (tx2 - tx1) * k;
        boolean o = over("slider", t) || drag != null && drag.equals("slider") && dragRef == t;
        float r = o ? 4 : 3.4f;
        Ui.rrect(kx - r, y + 3 - r, kx + r, y + 3 + r, r, 0xFFF4F5F8);
        Ui.text(vs, x2 - Ui.width(vs, 0.58f), y + 0.5f, 0xE6FFFFFF, 0.58f);
        if (y - 4 >= top && y + 10 <= bot) hit(tx1 - 4, y - 4, tx2 + 4, y + 10, "slider", t);
        sliderGeo.put(t.key, new float[] { tx1, tx2 });
    }
    private static final Map<String, float[]> sliderGeo = new HashMap<>();
    private static final int[] SWATCH = { 0x4FC3F7, 0x7CF29A, 0xFFD54F, 0xFF8A65, 0xF06292, 0xB388FF, 0xFFFFFF, 0x80FF20 };
    private static float[] svGeo = new float[4], hueGeo = new float[4], timeGeo = { 0, 1 };
    private static void picker(float x1, float x2, float y, float top, float bot) throws Exception {
        float sh = 52, sw = Math.min(110, (x2 - x1) * 0.55f);
        // saturation x brightness square for the current hue: columns of vertical gradients (no per-hue textures)
        int cols = 36;
        for (int i = 0; i < cols; i++) {
            float s = (i + 0.5f) / cols, cx = x1 + sw * i / cols;
            int topC = 0xFF000000 | (java.awt.Color.HSBtoRGB(hue, s, 1f) & 0xFFFFFF);
            Ui.rrect(cx, y, x1 + sw * (i + 1) / cols + 0.3f, y + sh, 0, topC, 0xFF000000);
        }
        float kx = x1 + sw * sat, ky = y + sh * (1 - bri);
        Ui.rrect(kx - 3.5f, ky - 3.5f, kx + 3.5f, ky + 3.5f, 3.5f, 0xFFFFFFFF);
        Ui.rrect(kx - 2.3f, ky - 2.3f, kx + 2.3f, ky + 2.3f, 2.3f, 0xFF000000 | Tweaks.xpRgb());
        svGeo = new float[] { x1, y, x1 + sw, y + sh };
        // hue strip
        float hx = x1 + sw + 6, hw = 7;
        int[] hc = new int[48];
        for (int i = 0; i < hc.length; i++) hc[i] = 0xFF000000 | (java.awt.Color.HSBtoRGB(i / (float) (hc.length - 1), 1f, 1f) & 0xFFFFFF);
        Object hueTex = Ui.strip("looks:hue", hc);
        Ui.image(hueTex, hx, y, hw, sh, 0, 0, 1, hc.length, 1, hc.length);
        float hy = y + sh * hue;
        Ui.rrect(hx - 1.5f, hy - 1.5f, hx + hw + 1.5f, hy + 1.5f, 1.5f, 0xFFFFFFFF);
        hueGeo = new float[] { hx, y, hx + hw, y + sh };
        if (y >= top && y + sh <= bot) { hit(x1 - 2, y - 2, x1 + sw + 2, y + sh + 2, "sv", null); hit(hx - 3, y - 2, hx + hw + 3, y + sh + 2, "hue", null); }
        // preview, hex and swatches
        float px = hx + hw + 10;
        int rgb = Tweaks.xpRgb();
        Ui.rrect(px, y, x2, y + 8, 2, 0xFF1A1C21);
        Ui.rrect(px, y, px + (x2 - px) * 0.68f, y + 8, 2, 0xFF000000 | rgb);
        String hex = String.format(Locale.ROOT, "#%06X", rgb);
        Ui.text(hex, px, y + 13, 0xE6FFFFFF, 0.6f);
        Ui.text("27", x2 - Ui.width("27", 0.7f), y + 12.5f, 0xFF000000 | rgb, 0.7f);
        float s = 10, g = 3;
        int per = Math.max(1, (int) ((x2 - px + g) / (s + g)));
        for (int i = 0; i < SWATCH.length; i++) {
            float sx = px + (i % per) * (s + g), sy = y + 24 + (i / per) * (s + g);
            if (sy + s > y + sh + 2) break;
            boolean sel = (SWATCH[i] & 0xFFFFFF) == rgb, o = over("swatch", i);
            if (sel || o) Ui.rrect(sx - 1.2f, sy - 1.2f, sx + s + 1.2f, sy + s + 1.2f, 3.5f, sel ? 0xFFFFFFFF : 0x66FFFFFF);
            Ui.rrect(sx, sy, sx + s, sy + s, 2.5f, 0xFF000000 | SWATCH[i]);
            if (sy >= top && sy + s <= bot) hit(sx, sy, sx + s, sy + s, "swatch", i);
        }
    }
    private static void setColour(int rgb) { Hud.put("tweaks", "xpRgb", String.format(Locale.ROOT, "%06X", rgb & 0xFFFFFF)); }
    private static void tweakIcon(int i, float x, float y, float s, int col) throws Exception {
        float t = 1.1f;
        switch (i) {
            case 0 -> { Ui.rrect(x + s * 0.3f, y + s * 0.35f, x + s * 0.7f, y + s, s * 0.2f, col); Ui.rrect(x, y + s * 0.55f, x + s * 0.32f, y + s, s * 0.16f, col); Ui.rrect(x + s * 0.68f, y + s * 0.5f, x + s, y + s, s * 0.16f, col); Ui.rrect(x + s * 0.42f, y, x + s * 0.58f, y + s * 0.4f, s * 0.08f, col); }
            case 1 -> { Ui.rrect(x + s * 0.12f, y, x + s * 0.88f, y + s * 0.6f, s * 0.12f, col); Ui.line(x + s * 0.12f, y + s * 0.55f, x + s * 0.5f, y + s, t * 1.4f, col); Ui.line(x + s * 0.88f, y + s * 0.55f, x + s * 0.5f, y + s, t * 1.4f, col); }
            case 2 -> { Ui.line(x + s * 0.15f, y + s * 0.85f, x + s, y, t * 1.3f, col); Ui.line(x, y + s * 0.6f, x + s * 0.4f, y + s, t * 1.2f, col); }
            case 3 -> { Ui.rrect(x, y, x + s, y + s, 1.5f, col); Ui.rrect(x + t, y + t, x + s - t, y + s - t, 1, 0xFF22252B); Ui.line(x + s * 0.3f, y + s * 0.6f, x + s * 0.6f, y + s * 0.3f, 0.8f, col); }
            case 4 -> { Ui.rrect(x, y, x + s, y + s, 1.5f, col); Ui.rrect(x + t, y + t, x + s - t, y + s - t, 1, 0xFF22252B); Ui.rrect(x + s * 0.25f, y + s * 0.25f, x + s * 0.45f, y + s * 0.45f, 0.6f, col); Ui.rrect(x + s * 0.55f, y + s * 0.55f, x + s * 0.75f, y + s * 0.75f, 0.6f, col); }
            case 5 -> { Ui.rrect(x, y, x + s, y + s, s / 2, col); Ui.rrect(x + t * 1.2f, y + t * 1.2f, x + s - t * 1.2f, y + s - t * 1.2f, s / 2 - t, 0xFF22252B); Ui.line(x + s * 0.2f, y + s * 0.2f, x + s * 0.8f, y + s * 0.8f, t * 1.2f, col); }
            case 6 -> { Ui.rrect(x, y + s * 0.35f, x + s, y + s * 0.65f, s * 0.15f, 0x40FFFFFF); Ui.rrect(x, y + s * 0.35f, x + s * 0.65f, y + s * 0.65f, s * 0.15f, col); }
            default -> { Ui.rrect(x, y + s * 0.15f, x + s, y + s, s * 0.3f, col); Ui.rrect(x + s * 0.2f, y + s * 0.4f, x + s * 0.4f, y + s * 0.6f, 0.5f, 0xFF22252B); Ui.rrect(x + s * 0.6f, y + s * 0.4f, x + s * 0.8f, y + s * 0.6f, 0.5f, 0xFF22252B); Ui.rrect(x + s * 0.45f, y, x + s * 0.55f, y + s * 0.2f, 0.3f, col); }
        }
    }

    // ------------------------------------------------------------------ Custom Skies
    private static final List<String> skyList = new ArrayList<>();
    private static void skiesPage(float dt, float slide) throws Exception {
        header("Custom Skies", Tweaks.nuit() ? "Orbit's own skies, or one from your packs" : "Nuit isn't installed: Orbit skies need it");
        float x1 = X1 + SB + 12 + slide, x2 = X2 - 12 + slide, top = Y1 + 30, bot = Y2 - 18;
        // controls: time of day, sun, moon
        float ch = 40;
        Ui.rrect(x1, top, x2, top + ch, 6, 0x0BFFFFFF);
        boolean tOn = Hud.b("sky", "timeOn", false);
        float tv = tOn ? Hud.f("sky", "time", 6000) : Tweaks.timeNow(), k = tv / 24000f;
        Ui.text("Time of day", x1 + 9, top + 6, 0xFFF4F5F8, 0.66f);
        float cx0 = x1 + 9 + Ui.width("Time of day", 0.66f) + 6;
        Ui.text(clock(tv), cx0, top + 6.6f, tOn ? 0xE6FFFFFF : 0x66FFFFFF, 0.6f);
        float swx = cx0 + Ui.width("00:00", 0.6f) + 8;
        sw(swx, top + 6, tOn, "k:time", dt);
        Ui.text(tOn ? "only on your screen" : "following the world", swx + 20, top + 7.2f, 0x59FFFFFF, 0.5f);
        hit(x1, top, swx + 18, top + 18, "timeOn", null);
        float sx1 = x1 + 10, sx2 = x2 - 10, sy0 = top + 26;
        timeGeo = new float[] { sx1, sx2 };
        int[] grad = new int[192];   // the day as a colour strip: dawn, day, dusk, night, dawn
        for (int i = 0; i < grad.length; i++) grad[i] = 0xFF000000 | dayColour(i * 24000f / (grad.length - 1));
        Ui.image(Ui.strip("looks:day2", grad, true), sx1, sy0 - 1.5f, sx2 - sx1, 3, 0, 0, grad.length, 1, grad.length, 1, tOn ? 0xFFFFFFFF : 0x80FFFFFF);
        for (int q = 0; q <= 4; q++) Ui.rrect(sx1 + (sx2 - sx1) * q / 4f - 0.25f, sy0 + 3, sx1 + (sx2 - sx1) * q / 4f + 0.25f, sy0 + 5, 0, 0x33FFFFFF);
        float kx = sx1 + (sx2 - sx1) * k;
        boolean ko = over("time", null) || "time".equals(drag);
        float kr = ko ? 4.5f : 4;
        Ui.rrect(kx - kr, sy0 - kr, kx + kr, sy0 + kr, kr, 0xFFF4F5F8);
        Ui.rrect(kx - 2, sy0 - 2, kx + 2, sy0 + 2, 2, 0xFF000000 | dayColour(tv));
        hit(sx1 - 5, sy0 - 7, sx2 + 5, sy0 + 8, "time", null);
        float bx = x2 - 192;
        for (String s2 : new String[] { "timeOfDay", "sun", "moon" }) {   // timeOfDay: the Orbit sky follows the world's day (day, sunset, night, sunrise)
            boolean on = Hud.b("sky", s2, true);
            String lb = s2.equals("sun") ? "Sun" : s2.equals("moon") ? "Moon" : "Day cycle";
            float lw = Math.max(28, Ui.width(lb, 0.62f) + 5);
            Ui.text(lb, bx, top + 6.6f, 0xE6FFFFFF, 0.62f);
            sw(bx + lw, top + 6, on, "k:" + s2, dt);
            hit(bx - 4, top + 2, bx + lw + 18, top + 17, "celestial", s2);
            bx += lw + 32;
        }
        // tiles
        skyList.clear();
        skyList.add("vanilla");
        for (String s : Tweaks.SKY_IDS) skyList.add(s);
        List<Tweaks.PackInfo> ps = packs;
        if (ps != null) for (Tweaks.PackInfo p : ps) if (p.sky) skyList.add("pack:" + p.id);
        float gt = top + ch + 8, gap = 6;
        int cols = x2 - x1 > 380 ? 4 : 3;
        float tw = (x2 - x1 - gap * (cols - 1)) / cols, th = tw * 9 / 16 + 18;
        int rows = (skyList.size() + cols - 1) / cols;
        maxScroll = Math.max(0, rows * (th + gap) - gap - (bot - gt));
        scrollTo = Math.max(0, Math.min(maxScroll, scrollTo));
        scroll = Modules.approach(scroll, scrollTo, dt, 0.06f);
        String cur = Hud.s("sky", "id", "vanilla");
        if (skyJump) {   // opening the page: bring the sky you're using into view
            skyJump = false;
            int si = skyList.indexOf(cur);
            if (si >= 0) { float ry = (si / cols) * (th + gap); if (ry + th > bot - gt) scroll = scrollTo = Math.min(maxScroll, ry + th - (bot - gt) + gap); }
        }
        boolean nuit = Tweaks.nuit();
        Ui.clip(x1 - 2 - slide, gt, x2 + 2, bot);
        try {
            for (int i = 0; i < skyList.size(); i++) {
                String id = skyList.get(i);
                float tx = x1 + (i % cols) * (tw + gap), ty = gt + (i / cols) * (th + gap) - scroll;
                if (ty + th < gt || ty > bot) continue;
                boolean sel = id.equals(cur), o = over("sky", id), usable = id.equals("vanilla") || nuit;
                float hv = anim("skyh:" + id, o, dt, 0.05f), sa = anim("skys:" + id, sel, dt, 0.05f);
                float ly = ty - hv * 1.2f, ih = tw * 9 / 16;
                if (hv > 0.01f) Ui.rrect(tx + 1, ly + 2, tx + tw - 1, ly + th + 1.5f, 6, Math.round(0x30 * hv) << 24);
                Ui.rrect(tx, ly, tx + tw, ly + th, 6, Modules.mix(0x0BFFFFFF, 0x17FFFFFF, Math.max(hv, sa * 0.6f)));
                if (sa > 0.01f) Ui.rrect(tx - 1.2f, ly - 1.2f, tx + tw + 1.2f, ly + th + 1.2f, 7, (Math.round(0xE6 * sa) << 24) | 0xFFFFFF);
                if (sa > 0.01f) Ui.rrect(tx, ly, tx + tw, ly + th, 6, 0xFF17191E);
                // the picture
                Object tex = skyTex(id);
                if (tex != null) {
                    int iw = id.startsWith("pack:") ? 48 : 160, ihh = id.startsWith("pack:") ? 48 : 90;
                    if (id.startsWith("pack:")) {   // pack icon, centred on a soft backdrop
                        Ui.rrect(tx + 3, ly + 3, tx + tw - 3, ly + ih, 4, 0xFF1C1F26);
                        float s = ih - 10;
                        Ui.image(tex, tx + tw / 2 - s / 2, ly + 5, s, s, 0, 0, iw, ihh, iw, ihh, usable ? 0xFFFFFFFF : 0x66FFFFFF);
                    } else Ui.image(tex, tx + 3, ly + 3, tw - 6, ih - 3, 0, 0, iw, ihh, iw, ihh, usable ? 0xFFFFFFFF : 0x59FFFFFF);
                } else Ui.rrect(tx + 3, ly + 3, tx + tw - 3, ly + ih, 4, 0xFF1C1F26);
                String name = id.startsWith("pack:") ? packName(id.substring(5)) : Tweaks.skyName(id);
                Ui.text(Modules.fit(name, tw - 24, 0.62f), tx + 6, ly + ih + 4.5f, sel ? 0xFFFFFFFF : 0xD9FFFFFF, 0.62f);
                String sub = id.equals("vanilla") ? "Minecraft" : !usable ? "Needs Nuit" : id.startsWith("pack:") ? "From a pack" : "Orbit";
                Ui.text(sub, tx + tw - 6 - Ui.width(sub, 0.48f), ly + ih + 5.6f, 0x59FFFFFF, 0.48f);
                if (sa > 0.01f) {   // check badge
                    float bx2 = tx + tw - 10, by2 = ly + 9, r = 5 * sa;
                    Ui.rrect(bx2 - r, by2 - r, bx2 + r, by2 + r, r, 0xFFF4F5F8);
                    Ui.line(bx2 - 2.3f * sa, by2, bx2 - 0.6f * sa, by2 + 1.8f * sa, 1.1f, INK);
                    Ui.line(bx2 - 0.6f * sa, by2 + 1.8f * sa, bx2 + 2.6f * sa, by2 - 1.8f * sa, 1.1f, INK);
                }
                float hy1 = Math.max(ly, gt), hy2 = Math.min(ly + th, bot);
                if (hy2 > hy1 && usable) hit(tx, hy1, tx + tw, hy2, "sky", id);
            }
        } finally { Ui.unclip(); }
        if (ps == null) Ui.text("Looking for skies in your packs…", x1, bot - 9, 0x66FFFFFF, 0.54f);
    }
    private static Object skyTex(String id) throws Exception {
        if (id.startsWith("pack:")) { Tweaks.PackInfo p = pack(id.substring(5)); return p == null || p.icon == null ? null : Ui.image("looks:icon:" + p.id, p.iw, p.ih, p.icon); }
        int[] px = thumbs.get(id);
        return px == null ? null : Ui.image("looks:sky:" + id, 160, 90, px);
    }
    private static Tweaks.PackInfo pack(String id) { List<Tweaks.PackInfo> l = packs; if (l != null) for (Tweaks.PackInfo p : l) if (p.id.equals(id)) return p; return null; }
    private static String packName(String id) { String n = id.startsWith("file/") ? id.substring(5) : id; return n.toLowerCase(Locale.ROOT).endsWith(".zip") ? n.substring(0, n.length() - 4) : n; }
    private static String clock(float t) { int m = Math.round((t / 1000f + 6) * 60) % 1440; return String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60); }
    /** The sky's colour through the day (game time: 0 sunrise, 6000 noon, 12000 sunset, 18000 midnight). */
    private static int dayColour(float t) {
        int[] key = { 0xF2A65E, 0x7FB2F0, 0x5B9BE8, 0x7FB2F0, 0xE7795F, 0x1B2142, 0x0B0E1C, 0x1B2142, 0xF2A65E };
        float[] at = { 0, 1500, 6000, 10500, 12300, 13800, 18000, 22300, 24000 };
        for (int i = 0; i < at.length - 1; i++) if (t <= at[i + 1]) return Tweaks.mixc(key[i], key[i + 1], (t - at[i]) / (at[i + 1] - at[i]));
        return key[0];
    }
    private static void pickSky(String id) {
        String cur = Hud.s("sky", "id", "vanilla");
        if (cur.equals(id)) return;
        if (cur.startsWith("pack:")) { order.remove(cur.substring(5)); packsDirty = true; }   // the old sky pack goes off with its sky
        if (id.startsWith("pack:") && !order.contains(id.substring(5))) { order.add(0, id.substring(5)); packsDirty = true; }
        Hud.put("sky", "id", id); Hud.save();
    }

    // ------------------------------------------------------------------ PvP Packs
    private static void packsPage(float dt, float slide) throws Exception {
        float right = header("PvP Packs", "Your resourcepacks folder");
        float x1 = X1 + SB + 12 + slide, x2 = X2 - 12 + slide, top = Y1 + 30, bot = Y2 - 18;
        // search
        float sw = Math.min(150, (x2 - x1) * 0.35f), sx = right - 6 - sw, sy = Y1 + 7, sh = 15;
        boolean act = search.length() > 0;
        Ui.rrect(sx, sy, sx + sw, sy + sh, sh / 2, act ? 0xFF1C1E24 : 0xFF16181C);
        float mgx = sx + 9, mgy = sy + sh / 2 - 0.6f;
        Ui.rrect(mgx - 3, mgy - 3, mgx + 3, mgy + 3, 3, 0x99FFFFFF);
        Ui.rrect(mgx - 2, mgy - 2, mgx + 2, mgy + 2, 2, act ? 0xFF1C1E24 : 0xFF16181C);
        Ui.line(mgx + 2, mgy + 2, mgx + 4.3f, mgy + 4.3f, 1.1f, 0x99FFFFFF);
        boolean caret = (System.currentTimeMillis() / 530) % 2 == 0;
        if (act) Ui.text(Modules.fit(search.toString(), sw - 24, 0.66f) + (caret ? "|" : ""), sx + 17, sy + 4.4f, 0xFFFFFFFF, 0.66f);
        else Ui.text("Search packs", sx + 17, sy + 4.4f, 0x66FFFFFF, 0.66f);
        List<Tweaks.PackInfo> ps = packs;
        if (ps == null) { Ui.text("Reading your packs…", x1, top + 6, 0x80FFFFFF, 0.66f); return; }
        // the preset banner
        float bh = 30;
        Ui.rrect(x1, top, x2, top + bh, 6, 0x10FFFFFF);
        Ui.rrect(x1 + 6, top, x2 - 6, top + 0.5f, 0, 0x26FFFFFF);
        Ui.text("Orbit PvP", x1 + 10, top + 6, 0xFFF4F5F8, 0.72f);
        Ui.text("Low fire, low shield, small sword and clear glass, made from your own packs", x1 + 10, top + 17.5f, 0x80FFFFFF, 0.54f);
        boolean all = presetOn();
        String bl = all ? "On  ·  turn off" : "Turn on";
        float bw = Ui.width(bl, 0.62f) + 14;
        btn(x2 - 8 - bw, top + 8, bl, "preset", null, !all);
        String q = search.toString().trim().toLowerCase(Locale.ROOT);
        List<Object> rows = new ArrayList<>();   // String = section header, PackInfo = a pack
        rows.add("ENABLED  ·  TOP WINS");
        int nOn = 0;
        for (String id : order) { Tweaks.PackInfo p = pack(id); if (p != null && matches(p, q)) { rows.add(p); nOn++; } }
        if (nOn == 0) rows.add(q.isEmpty() ? "-Nothing on: Minecraft's own textures" : "-No enabled pack matches");
        rows.add("IN YOUR FOLDER");
        int nOff = 0;
        for (Tweaks.PackInfo p : ps) if (!order.contains(p.id) && matches(p, q)) { rows.add(p); nOff++; }
        if (nOff == 0) rows.add("-" + (q.isEmpty() ? "Every pack is on" : "Nothing matches “" + q + "”"));
        float lt = top + bh + 6, rh = 30, hh = 16, total = 0;
        for (Object r : rows) total += r instanceof String s ? (s.startsWith("-") ? 18 : hh) : rh + 3;
        maxScroll = Math.max(0, total - (bot - lt));
        scrollTo = Math.max(0, Math.min(maxScroll, scrollTo));
        scroll = Modules.approach(scroll, scrollTo, dt, 0.06f);
        Ui.clip(x1 - 2 - slide, lt, x2 + 2, bot);
        try {
            float y = lt - scroll;
            int idx = 0;
            for (Object r : rows) {
                if (r instanceof String s) {
                    if (s.startsWith("-")) { if (y + 18 > lt && y < bot) Ui.text(s.substring(1), x1 + 4, y + 4, 0x59FFFFFF, 0.58f); y += 18; }
                    else { if (y + hh > lt && y < bot) Ui.text(s, x1 + 2, y + 6, 0x59FFFFFF, 0.52f); y += hh; idx = 0; }
                    continue;
                }
                Tweaks.PackInfo p = (Tweaks.PackInfo) r;
                if (y + rh > lt && y < bot) packRow(p, x1, y, x2, rh, dt, lt, bot);
                y += rh + 3; idx++;
            }
        } finally { Ui.unclip(); }
        if (maxScroll > 0) {
            float th = Math.max(16, (bot - lt) * (bot - lt) / (bot - lt + maxScroll)), ty = lt + (bot - lt - th) * (scroll / maxScroll);
            Ui.rrect(x2 + 4, ty, x2 + 5.5f, ty + th, 0.75f, 0x33FFFFFF);
        }
    }
    private static boolean matches(Tweaks.PackInfo p, String q) { return q.isEmpty() || strip(p.name).toLowerCase(Locale.ROOT).contains(q) || strip(p.desc).toLowerCase(Locale.ROOT).contains(q); }
    private static String strip(String s) { return s.replaceAll("§.", ""); }
    private static void packRow(Tweaks.PackInfo p, float x1, float y, float x2, float h, float dt, float top, float bot) throws Exception {
        boolean on = order.contains(p.id), o = hoverRef == p;
        float hv = anim("ph:" + p.id, o, dt, 0.05f);
        float ay = animTo("py:" + p.id, y, dt, 0.07f);   // rows glide when the order changes
        if (Math.abs(ay - y) > 200) { anim.put("py:" + p.id, new float[] { y }); ay = y; }
        y = ay;
        Ui.rrect(x1, y, x2, y + h, 6, Modules.mix(on ? 0x10FFFFFF : 0x08FFFFFF, 0x1AFFFFFF, hv));
        if (on) Ui.rrect(x1 + 6, y, x2 - 6, y + 0.5f, 0, 0x26FFFFFF);
        float is = h - 8;
        Object tex = p.icon == null ? null : Ui.image("looks:icon:" + p.id, p.iw, p.ih, p.icon);
        Ui.rrect(x1 + 4, y + 4, x1 + 4 + is, y + 4 + is, 3, 0xFF1C1F26);
        if (tex != null) Ui.image(tex, x1 + 4, y + 4, is, is, 0, 0, p.iw, p.ih, p.iw, p.ih, on ? 0xFFFFFFFF : 0xB3FFFFFF);
        float tx = x1 + 10 + is, ctrl = on ? 64 : 30;
        String nm = p.name + (p.sky ? "  §8· sky" : "");
        Ui.text(Modules.fit(nm, x2 - tx - ctrl, 0.66f), tx, y + 6, on ? 0xFFF4F5F8 : 0xCCFFFFFF, 0.66f);
        String d = p.desc.isEmpty() ? "§8No description" : "§7" + p.desc;
        Ui.text(Modules.fit(d, x2 - tx - ctrl, 0.54f), tx, y + 17, on ? 0xB3FFFFFF : 0x80FFFFFF, 0.54f);
        float swx = x2 - 22;
        sw(swx, y + h / 2 - 4, on, "pk:" + p.id, dt);
        boolean vis = y >= top && y + h <= bot;
        if (vis) hit(x1, y, x2, y + h, "pack", p);
        if (on) {   // move up / down
            int i = order.indexOf(p.id);
            float ux = swx - 34;
            for (int k = 0; k < 2; k++) {
                boolean can = k == 0 ? i > 0 : i < order.size() - 1, ov = over(k == 0 ? "up" : "down", p);
                float cx = ux + k * 14, cy = y + h / 2;
                if (ov && can) Ui.rrect(cx - 6, cy - 6, cx + 6, cy + 6, 6, 0x1AFFFFFF);
                int col = !can ? 0x26FFFFFF : ov ? 0xFFFFFFFF : 0x99FFFFFF;
                float dy = k == 0 ? -1.5f : 1.5f;
                Ui.line(cx - 3, cy - dy, cx, cy + dy, 1.1f, col);
                Ui.line(cx, cy + dy, cx + 3, cy - dy, 1.1f, col);
                if (vis && can) hit(cx - 6, cy - 7, cx + 6, cy + 7, k == 0 ? "up" : "down", p);
            }
        }
    }


    // ------------------------------------------------------------------ Pack Maker
    private static float pmScroll, pmScrollTo;
    private static boolean pmErase;
    private static String pmNote;
    private static final float[] canvasGeo = new float[3];   // x, y, size
    private static void paintPage(float dt, float slide, int mx, int my) throws Exception {
        float right = header("Pack Maker", "paint any item or pick a look");
        float x1 = X1 + SB + 12 - slide, x2 = right + 22, top = Y1 + 30, bot = Y2 - 20;
        List<String[]> items = PackMaker.items;
        if (items == null) { Ui.text("Reading your item textures…", x1, top + 6, 0x80FFFFFF, 0.64f); return; }
        if (PackMaker.sel < 0 && !items.isEmpty()) PackMaker.select(0);
        // left: search, then the items as an icon grid (the name shows under the canvas)
        int cols = 4; float ic = 16, lw = cols * ic + 4;
        {
            boolean f = PackMaker.searchFocus, act = f || PackMaker.query.length() > 0;
            if (f) Ui.rrect(x1 - 1, top - 1, x1 + lw + 1, top + 14, 7.5f, 0xB3E8EAED);
            Ui.rrect(x1, top, x1 + lw, top + 13, 6.5f, act ? 0xFF22252C : 0xFF16181C);
            float mx0 = x1 + 7, my0 = top + 6;
            Ui.rrect(mx0 - 2.5f, my0 - 2.5f, mx0 + 2.5f, my0 + 2.5f, 2.5f, act ? 0xFFFFFFFF : 0x99FFFFFF);
            Ui.rrect(mx0 - 1.6f, my0 - 1.6f, mx0 + 1.6f, my0 + 1.6f, 1.6f, act ? 0xFF22252C : 0xFF16181C);
            Ui.line(mx0 + 1.6f, my0 + 1.6f, mx0 + 3.6f, my0 + 3.6f, 1, act ? 0xFFFFFFFF : 0x99FFFFFF);
            boolean caret = f && (System.currentTimeMillis() / 530) % 2 == 0;
            String q = PackMaker.query.toString();
            if (q.isEmpty() && !f) Ui.text("Search", x1 + 13, top + 3.8f, 0x66FFFFFF, 0.56f);
            else Ui.text(Modules.fit(q, lw - 18, 0.56f) + (caret ? "|" : ""), x1 + 13, top + 3.8f, 0xFFFFFFFF, 0.56f);
            hit(x1, top, x1 + lw, top + 13, "pmSearch", null);
        }
        List<Integer> vis = PackMaker.shown();
        float gtop = top + 17;
        int rowsN = (vis.size() + cols - 1) / cols;
        float maxS = Math.max(0, rowsN * ic + 4 - (bot - gtop));
        pmScrollTo = Math.max(0, Math.min(maxS, pmScrollTo));
        pmScroll = Modules.approach(pmScroll, pmScrollTo, dt, 0.06f);
        Ui.rrect(x1, gtop, x1 + lw, bot, 6, 0x0BFFFFFF);
        int hoverItem = -1;
        if (vis.isEmpty()) Ui.text("No match", x1 + 6, gtop + 6, 0x66FFFFFF, 0.54f);
        Ui.clip(x1, gtop + 2, x1 + lw, bot - 2);
        try {
            for (int k = 0; k < vis.size(); k++) {
                int i = vis.get(k);
                float ix = x1 + 2 + (k % cols) * ic, iy = gtop + 2 + (k / cols) * ic - pmScroll;
                if (iy + ic < gtop || iy > bot) continue;
                boolean on = i == PackMaker.sel, o = over("pmItem", i);
                if (o) hoverItem = i;
                if (on) Ui.rrect(ix, iy, ix + ic, iy + ic, 4, 0x2EFFFFFF);
                else if (o) Ui.rrect(ix, iy, ix + ic, iy + ic, 4, 0x14FFFFFF);
                java.awt.image.BufferedImage b = PackMaker.origs[i];
                int bw = b.getWidth();
                Object tex = Ui.image("pm:o:" + items.get(i)[0], bw, bw, b.getRGB(0, 0, bw, bw, null, 0, bw));
                Ui.image(tex, ix + 2, iy + 2, ic - 4, ic - 4, 0, 0, bw, bw, bw, bw);
                if (PackMaker.painted(i)) Ui.rrect(ix + ic - 4.5f, iy + 1.5f, ix + ic - 1.5f, iy + 4.5f, 1.5f, ACC);
                float hy1 = Math.max(iy, gtop), hy2 = Math.min(iy + ic, bot);
                if (hy2 > hy1) hit(ix, hy1, ix + ic, hy2, "pmItem", i);
            }
        } finally { Ui.unclip(); }
        // right: tools, colours, quick looks
        float tw = 90, tx1 = x2 - tw, ty = top;
        Ui.text("TOOLS", tx1, ty, 0x59FFFFFF, 0.5f); ty += 8;
        float bw2 = (tw - 3) / 2;
        for (int i = 0; i < 4; i++) {
            float bx = tx1 + (i % 2) * (bw2 + 3), by = ty + (i / 2) * 15;
            boolean on = PackMaker.tool == i, o = over("pmTool", i);
            Ui.rrect(bx, by, bx + bw2, by + 13, 4, on ? ACC : o ? 0x24FFFFFF : 0x10FFFFFF);
            String t = PackMaker.TOOLS[i];
            Ui.text(t, bx + bw2 / 2 - Ui.width(t, 0.58f) / 2, by + 3.8f, on ? INK : 0xCCFFFFFF, 0.58f);
            hit(bx, by, bx + bw2, by + 13, "pmTool", i);
        }
        ty += 34;
        Ui.text("COLOUR", tx1, ty, 0x59FFFFFF, 0.5f);
        Ui.rrect(tx1 + tw - 22, ty - 1.5f, tx1 + tw, ty + 6, 3, PackMaker.colour);   // the current colour
        ty += 9;
        float sz = (tw - 7 * 2) / 8;
        for (int i = 0; i < PackMaker.PALETTE.length; i++) {
            float sx = tx1 + (i % 8) * (sz + 2), sy = ty + (i / 8) * (sz + 2);
            int c = PackMaker.PALETTE[i];
            if (c == PackMaker.colour) Ui.rrect(sx - 1, sy - 1, sx + sz + 1, sy + sz + 1, 3, 0xFFFFFFFF);
            if ((c & 0xFFFFFF) < 0x303030) Ui.rrect(sx - 0.6f, sy - 0.6f, sx + sz + 0.6f, sy + sz + 0.6f, 3, 0x33FFFFFF);
            Ui.rrect(sx, sy, sx + sz, sy + sz, 2.5f, c);
            if (over("pmCol", i)) Ui.rrect(sx, sy, sx + sz, sy + sz, 2.5f, 0x26FFFFFF);
            hit(sx, sy, sx + sz, sy + sz, "pmCol", i);
        }
        ty += 2 * (sz + 2) + 8;
        Ui.text("QUICK LOOKS", tx1, ty, 0x59FFFFFF, 0.5f); ty += 9;
        float lz = (tw - 4 * 2.5f) / 5;
        for (int i = 0; i < PackMaker.LOOKS.length; i++) {
            float sx = tx1 + (i % 5) * (lz + 2.5f), sy = ty + (i / 5) * (lz * 0.6f + 2.5f);
            int c = 0xFF000000 | PackMaker.LOOKS[i];
            boolean o = over("pmLook", i);
            if ((c & 0xFFFFFF) < 0x303030) Ui.rrect(sx - 0.6f, sy - 0.6f, sx + lz + 0.6f, sy + lz * 0.6f + 0.6f, 3.5f, 0x33FFFFFF);
            Ui.rrect(sx, sy, sx + lz, sy + lz * 0.6f, 3, c);
            if (o) Ui.rrect(sx - 0.8f, sy - 0.8f, sx + lz + 0.8f, sy + lz * 0.6f + 0.8f, 3.5f, 0x66FFFFFF);
            hit(sx, sy, sx + lz, sy + lz * 0.6f, "pmLook", i);
        }
        ty += 2 * (lz * 0.6f + 2.5f) + 4;
        String[][] acts = { { "Outline", "outline" }, { "Brighter", "brighter" }, { "Darker", "darker" }, { "Undo", "undo" }, { "Reset", "reset" }, { "Export", "export" } };
        for (int i = 0; i < acts.length; i++) {
            float bx = tx1 + (i % 2) * (bw2 + 3), by = ty + (i / 2) * 15;
            boolean o = over("pmAct", acts[i][1]), dim = acts[i][1].equals("undo") && !PackMaker.canUndo(), prim = acts[i][1].equals("export");
            Ui.rrect(bx, by, bx + bw2, by + 13, 4, prim ? (o ? 0xFFFFFFFF : ACC) : o && !dim ? 0x24FFFFFF : 0x10FFFFFF);
            Ui.text(acts[i][0], bx + bw2 / 2 - Ui.width(acts[i][0], 0.58f) / 2, by + 3.8f, prim ? INK : dim ? 0x40FFFFFF : 0xCCFFFFFF, 0.58f);
            hit(bx, by, bx + bw2, by + 13, "pmAct", acts[i][1]);
        }
        // middle: the canvas
        int[] px = PackMaker.px;
        if (px == null) return;
        float cx1 = x1 + lw + 10, cx2 = tx1 - 10, avail = Math.min(cx2 - cx1, bot - top - 14);
        int W = PackMaker.w, Hh = PackMaker.h;
        float cell = (float) Math.floor(avail / W), size = cell * W, gx = cx1 + (cx2 - cx1 - size) / 2, gy = top + 2;
        canvasGeo[0] = gx; canvasGeo[1] = gy; canvasGeo[2] = size;
        Ui.rrect(gx - 4, gy - 4, gx + size + 4, gy + size + 4, 6, 0x0BFFFFFF);
        for (int y = 0; y < Hh; y++) for (int x = 0; x < W; x++) {
            float px1 = gx + x * cell, py1 = gy + y * cell;
            int c = px[y * W + x];
            Ui.rrect(px1, py1, px1 + cell, py1 + cell, 0, ((x + y) & 1) == 0 ? 0xFF1E2026 : 0xFF181A1F);   // transparency checks
            if ((c >>> 24) != 0) Ui.rrect(px1, py1, px1 + cell, py1 + cell, 0, c);
        }
        if (mx >= gx && mx < gx + size && my >= gy && my < gy + size) {   // the pixel under the mouse
            int hx = (int) ((mx - gx) / cell), hy = (int) ((my - gy) / cell);
            float px1 = gx + hx * cell, py1 = gy + hy * cell, t = Math.max(0.6f, cell * 0.08f);
            Ui.rrect(px1, py1, px1 + cell, py1 + t, 0, 0xCCFFFFFF); Ui.rrect(px1, py1 + cell - t, px1 + cell, py1 + cell, 0, 0xCCFFFFFF);
            Ui.rrect(px1, py1, px1 + t, py1 + cell, 0, 0xCCFFFFFF); Ui.rrect(px1 + cell - t, py1, px1 + cell, py1 + cell, 0, 0xCCFFFFFF);
        }
        hit(gx, gy, gx + size, gy + size, "canvas", null);
        int ni = hoverItem >= 0 ? hoverItem : PackMaker.sel;
        String nm = items.get(ni)[1] + (hoverItem >= 0 && hoverItem != PackMaker.sel ? "" : PackMaker.painted(PackMaker.sel) ? "  ·  painted" : "  ·  original");
        Ui.text(Modules.fit(nm, cx2 - cx1, 0.62f), (cx1 + cx2) / 2 - Ui.width(Modules.fit(nm, cx2 - cx1, 0.62f), 0.62f) / 2, gy + size + 6, hoverItem >= 0 ? 0xE6FFFFFF : 0x99FFFFFF, 0.62f);
    }

    // ------------------------------------------------------------------ input
    private static void setPage(int p) { if (p != page) { page = p; pageAt = System.currentTimeMillis(); scroll = scrollTo = 0; skyJump = true; } }
    public static boolean mouseClicked(Object click, boolean doubled) {
        try {
            double x = (Double) clickX.invoke(click), y = (Double) clickY.invoke(click);
            if (closingAt != 0) return true;
            Object[] h = hitAt(x, y);
            if (h == null) { if (x < X1 || x >= X2 || y < Y1 || y >= Y2) requestClose(); return true; }
            String act = (String) h[4];
            Object ref = h[5];
            PackMaker.searchFocus = "pmSearch".equals(act);
            switch (act) {
                case "close" -> requestClose();
                case "page" -> setPage((Integer) ref);
                case "preset" -> preset();
                case "tweak" -> toggle(((T) ref).key);
                case "slider", "sv", "hue", "time" -> { drag = act; dragRef = ref; dragTo(x, y); }
                case "swatch" -> { int c = SWATCH[(Integer) ref]; setColour(c); float[] hs = java.awt.Color.RGBtoHSB((c >> 16) & 255, (c >> 8) & 255, c & 255, null); hue = hs[0]; sat = hs[1]; bri = hs[2]; Hud.save(); }
                case "timeOn" -> { boolean on = !Hud.b("sky", "timeOn", false); if (on) Hud.put("sky", "time", (float) Tweaks.timeNow()); Hud.put("sky", "timeOn", on); Hud.save(); }
                case "celestial" -> { Hud.put("sky", (String) ref, !Hud.b("sky", (String) ref, true)); Hud.save(); }
                case "sky" -> pickSky((String) ref);
                case "pmItem" -> PackMaker.select((Integer) ref);
                case "pmTool" -> PackMaker.tool = (Integer) ref;
                case "pmCol" -> { PackMaker.colour = PackMaker.PALETTE[(Integer) ref]; if (PackMaker.tool == PackMaker.ERASER || PackMaker.tool == PackMaker.PICK) PackMaker.tool = PackMaker.PENCIL; }
                case "pmLook" -> PackMaker.recolour(PackMaker.LOOKS[(Integer) ref]);
                case "pmAct" -> {
                    switch ((String) ref) {
                        case "outline" -> PackMaker.outline();
                        case "brighter" -> PackMaker.shade(1.18f);
                        case "darker" -> PackMaker.shade(0.82f);
                        case "undo" -> PackMaker.undo();
                        case "reset" -> PackMaker.reset();
                        case "export" -> pmNote = PackMaker.export();
                        default -> {}
                    }
                }
                case "canvas" -> { drag = "canvas"; pmErase = (Integer) clickBtn.invoke(click) == 1; dragTo(x, y); }
                case "pack" -> { String id = ((Tweaks.PackInfo) ref).id; if (order.contains(id)) order.remove(id); else order.add(0, id); packsDirty = true; }
                case "up", "down" -> { String id = ((Tweaks.PackInfo) ref).id; int i = order.indexOf(id), j = i + (act.equals("up") ? -1 : 1); if (i >= 0 && j >= 0 && j < order.size()) { order.set(i, order.get(j)); order.set(j, id); packsDirty = true; } }
                default -> {}
            }
        } catch (Throwable t) { System.out.println("[Orbit] looks click: " + t); }
        return true;
    }
    private static void dragTo(double x, double y) {
        switch (drag) {
            case "slider" -> {
                T t = (T) dragRef;
                float[] g = sliderGeo.get(t.key);
                if (g == null) return;
                float k = (float) Math.max(0, Math.min(1, (x - g[0]) / (g[1] - g[0])));
                Hud.put("tweaks", t.slider, Math.round((t.min + (t.max - t.min) * k) * 100) / 100f);
            }
            case "sv" -> { sat = (float) Math.max(0, Math.min(1, (x - svGeo[0]) / (svGeo[2] - svGeo[0]))); bri = (float) Math.max(0, Math.min(1, 1 - (y - svGeo[1]) / (svGeo[3] - svGeo[1]))); setColour(java.awt.Color.HSBtoRGB(hue, sat, bri)); }
            case "hue" -> { hue = (float) Math.max(0, Math.min(0.999, (y - hueGeo[1]) / (hueGeo[3] - hueGeo[1]))); setColour(java.awt.Color.HSBtoRGB(hue, sat, bri)); }
            case "canvas" -> {
                float[] g = canvasGeo;
                if (g[2] <= 0) return;
                PackMaker.paint((int) Math.floor((x - g[0]) / g[2] * PackMaker.w), (int) Math.floor((y - g[1]) / g[2] * PackMaker.h), pmErase);
            }
            case "time" -> {
                float x1 = timeGeo[0], x2 = timeGeo[1];
                float k = (float) Math.max(0, Math.min(1, (x - x1) / (x2 - x1)));
                Hud.put("sky", "time", (float) Math.round(k * 24000 / 50) * 50);
                Hud.put("sky", "timeOn", true);
            }
            default -> {}
        }
    }
    public static boolean mouseDragged(Object click, double dx, double dy) {
        try { if (drag != null) dragTo((Double) clickX.invoke(click), (Double) clickY.invoke(click)); } catch (Throwable ignored) {}
        return true;
    }
    public static boolean mouseReleased(Object click) { if ("canvas".equals(drag)) PackMaker.endStroke(); if (drag != null) { drag = null; Hud.save(); } return true; }
    public static boolean mouseScrolled(double mx, double my, double h, double v) { if (page == PAINT) pmScrollTo -= (float) v * 24; else scrollTo -= (float) v * 24; return true; }
    public static boolean charTyped(Object ch) {
        try {
            int c = (Integer) codepoint.invoke(ch);
            if (page == PAINT) {   // the item search: typing searches (z undoes unless the search box is focused)
                if (!PackMaker.searchFocus && (c == 'z' || c == 'Z')) return true;
                if (c >= 32 && c != 127 && PackMaker.query.length() < 24) { PackMaker.query.appendCodePoint(c); PackMaker.searchFocus = true; pmScroll = pmScrollTo = 0; }
                return true;
            }
            if (page != PACKS) return true;
            if (c >= 32 && c != 127 && search.length() < 32) { search.appendCodePoint(c); scroll = scrollTo = 0; }
        } catch (Throwable ignored) {}
        return true;
    }
    public static boolean keyPressed(Object keyInput) {
        try {
            int k = (Integer) keyCode.invoke(keyInput);
            if (page == PAINT && k == 256 && (PackMaker.query.length() > 0 || PackMaker.searchFocus)) { PackMaker.query.setLength(0); PackMaker.searchFocus = false; return true; }
            if (page == PAINT && k == 259 && PackMaker.query.length() > 0) { PackMaker.query.setLength(PackMaker.query.length() - 1); return true; }
            if (k == 256) { if (search.length() > 0) search.setLength(0); else requestClose(); return true; }
            if (k == 259 && search.length() > 0) { search.setLength(search.length() - 1); return true; }
            if (k == 258) { setPage((page + 1) % PAGES.length); return true; }
            if (page == PAINT && k == 90 && !PackMaker.searchFocus) { PackMaker.undo(); return true; }
        } catch (Throwable ignored) {}
        return true;
    }
}
