package orbit.agent;

import java.util.HashMap;
import java.util.Map;

/**
 * The window all of Orbit's in-game screens share: one size and place (going from one to the next, nothing jumps), the head
 * with the ways to the others and the search, a row of categories, and the colours. Soft white is the only accent.
 */
final class Win {
    private Win() {}
    static final float PAD = 11, HEAD = 30, CHIPS = 28, FOOT = 25;
    static final int BODY = 0xFF101114, PLATE = 0xFF191A1E, PLATE_ON = 0xFF212328, PLATE_HOT = 0xFF2B2D34, STRIP = 0xFF1E1F24, STRIP_HOT = 0xFF282A30, LINE = 0x12FFFFFF;
    static final int ACC = 0xFFE8EAED, CHIP = 0xFF2A2C33, QUIET = 0xFF9A9DA6, INK = 0xFF121317, WHITE = 0xFFFFFFFF, SOFT = 0xFFB4B7BD, DIM = 0x8CFFFFFF, FAINT = 0x59FFFFFF;
    static final String[] GO = { "Modules", "Wardrobe", "Packs", "Ranked", "Clips", "Host" };
    static float X1, Y1, X2, Y2; static int cols = 4;
    static final float TW = 101, GAP = 6;

    /** Where text of this size starts so its capitals sit in the middle of cy (measured: 6.8 high, from its very top). */
    static float mid(float cy, float sc) { return cy - 3.4f * sc; }
    interface Hit { void at(float x1, float y1, float x2, float y2, String act); }

    static void layout() {
        int W = Hud.width(), H = Hud.height();
        if (W == 0) { W = 427; H = 240; }
        cols = Math.max(2, Math.min(5, (int) ((W * 0.80f - 2 * PAD + GAP) / (TW + GAP))));
        float pw = cols * TW + (cols - 1) * GAP + 2 * PAD, ph = Math.min(H - 20, Math.max(250, Math.min(H * 0.84f, 330)));
        X1 = Math.round((W - pw) / 2); Y1 = Math.round((H - ph) / 2); X2 = X1 + pw; Y2 = Y1 + ph;
    }
    private static java.lang.reflect.Method panorama;
    /** Opened from the title screen: its panorama behind the window, not a black hole. */
    static void background(Object ctx, float delta) {
        try {
            if (inWorld()) return;
            Object s = Refl.field(Hud.client(), "field_1755").get(Hud.client());
            if (panorama == null) { panorama = Class.forName("net.minecraft.class_437", false, ctx.getClass().getClassLoader()).getDeclaredMethod("method_57728", ctx.getClass(), float.class); panorama.setAccessible(true); }
            panorama.invoke(s, ctx, delta);
        } catch (Throwable ignored) {}
    }
    /** A hairline, the body, and the lines of the head and the foot. */
    static void frame(float open) throws Exception {
        Ui.rrect(X1 - 0.5f, Y1 - 0.5f, X2 + 0.5f, Y2 + 0.5f, 7.5f, 0x1FFFFFFF);
        Ui.rrect(X1, Y1, X2, Y2, 7, BODY);
        Ui.rrect(X1, Y1 + HEAD, X2, Y1 + HEAD + 0.5f, 0, LINE);
        Ui.rrect(X1, Y2 - FOOT, X2, Y2 - FOOT + 0.5f, 0, LINE);
    }

    private static final Map<String, float[]> hovers = new HashMap<>();
    static float hov(String k, boolean over, float dt) { float[] a = hovers.computeIfAbsent(k, x -> new float[1]); return a[0] = Modules.approach(a[0], over ? 1 : 0, dt, 0.045f); }
    static int mix(int a, int b, float t) { return Modules.mix(a, b, t); }
    static void centre(String t, float cx, float y, int col, float sc) throws Exception { Ui.text(t, cx - Ui.width(t, sc) / 2, y, col, sc); }
    static void chevron(float x, float y, int dir, int col) throws Exception { Ui.line(x - dir * 1.5f, y - 2.8f, x + dir * 1.5f, y, 1.1f, col); Ui.line(x + dir * 1.5f, y, x - dir * 1.5f, y + 2.8f, 1.1f, col); }

    /** `at` = which of GO this screen is; -1 - n: a page that belongs to n (lit, and a click goes there). Clicks come back as "go:n", "clear" and "close". */
    static void head(int at, String query, String hover, float dt, Hit hit) throws Exception {
        float cy = Y1 + HEAD / 2, x = X1 + PAD + 1;
        boolean small = cols < 3, typed = query != null && !query.isEmpty();
        if (!small) x += Ui.word(x, cy - 4.5f, 9, false, WHITE) + 13;
        float ts = small ? 0.58f : 0.66f, tg = small ? 8 : 13, box = cols > 3 || typed ? 82 : 14;   // a narrow window: the search is only its glass until you type
        boolean world = inWorld();
        int lit = at < 0 ? -1 - at : at;
        for (int i = 0; i < GO.length; i++) {
            if (i != at && !world && (i == 0 || i == 5)) continue;   // the HUD and hosting need a world
            float w = Ui.width(GO[i], ts), h = hov("go" + i, ("go:" + i).equals(hover), dt);
            if (x + w > X2 - PAD - 9 - (query == null ? 0 : box + 14)) break;
            Ui.text(GO[i], x, mid(cy, ts), i == lit ? WHITE : mix(DIM, WHITE, h), ts);
            if (i == lit) Ui.rrect(x, Y1 + HEAD - 1.5f, x + w, Y1 + HEAD, 0, ACC);
            if (i != at) hit.at(x - 5, Y1 + 4, x + w + 5, Y1 + HEAD, "go:" + i);
            x += w + tg;
        }
        float kx = X2 - PAD - 9, sw = box, sx = kx - 8 - sw, sy = cy - 7;
        if (query != null) {   // just type
            boolean on = !query.isEmpty(); int bg = on ? 0xFF2A2C32 : 0xFF1A1B1F, mg = on ? WHITE : FAINT;
            Ui.rrect(sx, sy, sx + sw, sy + 14, 3, bg);
            Ui.rrect(sx + 5, sy + 4, sx + 10.4f, sy + 9.4f, 2.7f, mg); Ui.rrect(sx + 6, sy + 5, sx + 9.4f, sy + 8.4f, 1.7f, bg); Ui.line(sx + 9.6f, sy + 8.6f, sx + 11.6f, sy + 10.6f, 1f, mg);
            if (on) Ui.text(Modules.fit(query, sw - 24, 0.62f) + ((System.currentTimeMillis() / 530) % 2 == 0 ? "|" : ""), sx + 15, mid(cy, 0.62f), WHITE, 0.62f); else if (sw > 20) Ui.text("Type to search", sx + 15, mid(cy, 0.58f), FAINT, 0.58f);
            if (on) hit.at(sx, sy, sx + sw, sy + 14, "clear");
        }
        int cc = mix(DIM, WHITE, hov("close", "close".equals(hover), dt));
        Ui.line(kx + 1, cy - 3.5f, kx + 8, cy + 3.5f, 1f, cc); Ui.line(kx + 8, cy - 3.5f, kx + 1, cy + 3.5f, 1f, cc);
        hit.at(kx - 4, Y1 + 4, X2 - 4, Y1 + HEAD - 2, "close");
    }
    /** Clicks come back as "cat:n" (n = index in names). sel -1: none is lit (searching). */
    static void chips(String[] names, int[] order, int sel, String hover, float dt, Hit hit) throws Exception {
        float x = X1 + PAD, y = Y1 + HEAD + 8, all = 0;
        for (int i : order) all += Ui.width(names[i], 0.6f) + 15;
        float in = Math.min(5.5f, Math.max(2.5f, 5.5f - (all - 4 - (X2 - X1 - 2 * PAD)) / order.length / 2)), gap = in < 5 ? 2 : 3;   // many of them: a little tighter
        float room = X2 - X1 - 2 * PAD, sum = 0, mid = room / 2; for (int i : order) { float w = Ui.width(names[i], 0.6f) + 2 * in; if (i == sel) mid = sum + w / 2; sum += w + gap; }
        chipX = Modules.approach(chipX, Math.max(0, Math.min(sum - gap - room, mid - room / 2)), dt, 0.07f);   // still too many: the row slides, the chosen one stays in view
        x -= sum - gap > room + 1 ? chipX : 0;
        Ui.clip(X1 + PAD - 1, y - 1, X2 - PAD + 1, y + 13);
        try {
        for (int i : order) {
            float w = Ui.width(names[i], 0.6f) + 2 * in, a = hov("chip" + names[i], i == sel, dt), h = hov("chiph" + names[i], ("cat:" + i).equals(hover), dt);
            if (x + w < X1 + PAD || x > X2 - PAD) { x += w + gap; continue; }
            if (a > 0.02f) Ui.rrect(x, y, x + w, y + 12, 3, (Math.round(255 * a) << 24) | CHIP & 0xFFFFFF);
            Ui.text(names[i], x + in, mid(y + 6, 0.6f), mix(mix(QUIET, WHITE, h), WHITE, a), 0.6f);
            hit.at(Math.max(x, X1 + PAD), y, Math.min(x + w, X2 - PAD), y + 12, "cat:" + i);
            x += w + gap;
        }
        } finally { Ui.unclip(); }
    }
    private static float chipX;
    /** A button in the foot; returns where the next one starts. A value: said brighter, with an arrow (it goes to the next one). */
    static float button(String t, String value, float x, String act, String hover, float dt, Hit hit) throws Exception {
        float cy = Y2 - FOOT / 2, tw = Ui.width(t, 0.61f), w = tw + 15 + (value == null ? 0 : Ui.width(value, 0.61f) + 11), h = hov("b" + act, act.equals(hover), dt);
        Ui.rrect(x, cy - 7, x + w, cy + 7, 3, mix(0xFF23252B, 0xFF30333B, h));
        Ui.text(t, x + 7.5f, mid(cy, 0.61f), value != null ? QUIET : mix(ACC, WHITE, h), 0.61f);
        if (value != null) { Ui.text(value, x + 10.5f + tw, mid(cy, 0.61f), mix(ACC, WHITE, h), 0.61f); chevron(x + w - 7, cy, 1, mix(DIM, WHITE, h)); }
        hit.at(x, cy - 7, x + w, cy + 7, act);
        return x + w + 5;
    }
    /** The quiet line at the right of the foot. */
    static void note(String t, float from, int col) throws Exception { t = Modules.fit(t, X2 - PAD - from, 0.58f); Ui.text(t, X2 - PAD - Ui.width(t, 0.58f), mid(Y2 - FOOT / 2, 0.58f), col, 0.58f); }
    /** A switch, 18 x 10; t = how far on. */
    static void toggle(float x, float y, float t) throws Exception {
        float k = x + 1.5f + 8 * t;
        Ui.rrect(x, y, x + 18, y + 10, 3, mix(0xFF2B2D34, ACC, t)); Ui.rrect(k, y + 1.5f, k + 7, y + 8.5f, 2, mix(0xFF7C8089, INK, t));
    }
    /** < value >, right edge at x2; l and r = how lit each arrow is. */
    static void stepper(float x2, float cy, float w, String t, float l, float r) throws Exception {
        float x = x2 - w;
        Ui.rrect(x, cy - 6.5f, x2, cy + 6.5f, 3, mix(0xFF1E1F24, 0xFF26282E, Math.max(l, r)));
        centre(Modules.fit(t, w - 28, 0.6f), x + w / 2, mid(cy, 0.6f), WHITE, 0.6f);
        chevron(x + 8, cy, -1, mix(DIM, WHITE, l)); chevron(x2 - 8, cy, 1, mix(DIM, WHITE, r));
    }
    static void scrollbar(float top, float bot, float scroll, float max) throws Exception {
        if (max <= 0) return;
        float h = bot - top, th = Math.max(18, h * h / (h + max)), y = top + (h - th) * (scroll / max);
        Ui.rrect(X2 - 5, y, X2 - 3, y + th, 1, 0x38FFFFFF);
    }
    /** Plate over strip: the strip is drawn first, it has the lower corners. */
    static void tile(float x, float y, float w, float plate, float strip, int plateCol, int stripCol) throws Exception {
        Ui.rrect(x, y, x + w, y + plate + strip, 4.5f, stripCol);
        Ui.rrect(x, y, x + w, y + plate, 4.5f, plateCol); Ui.rrect(x, y + plate - 5, x + w, y + plate, 0, plateCol);
    }

    private static boolean inWorld() { try { Object c = Hud.client(); return c != null && Refl.field(c, "field_1724").get(c) != null; } catch (Throwable t) { return false; } }
    static void go(int i) throws Exception {
        Hud.save();
        switch (i) { case 0 -> HudEditor.openFromMenu(); case 1 -> Wardrobe.open(); case 2 -> Looks.open(Looks.PACKS); case 3 -> RankedView.open(); case 4 -> ClipsScreen.open(); default -> { String m = Host.host(); if (!Hud.editing) HudEditor.openFromMenu(); HudEditor.hostMsg = m; } }
    }
}
