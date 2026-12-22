package orbit.agent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The in-game Ranked & Coach screen (Right Shift > Ranked & Coach): your SR, tier and record, the Orbit players in this
 * lobby with their SR, your recent rounds, and the coach's three things to work on with a tutorial button each.
 * Same look as the Right Shift panel: a dark card, small type, Orbit red as the only accent.
 */
public final class RankedView {
    private RankedView() {}

    private static Constructor<?> make;
    private static Method setScreen, literal, clickX, clickY, clickButton, keyCode, netHandler, playerList, profileOf;
    private static final List<float[]> watch = new ArrayList<>();   // { x, y, w, h, skill } of the Watch buttons this frame

    static void open() {
        try {
            Object mc = Hud.client();
            if (make == null) {
                ClassLoader cl = mc.getClass().getClassLoader();
                Class<?> text = Class.forName("net.minecraft.class_2561", false, cl), click = Class.forName("net.minecraft.class_11909", false, cl);
                setScreen = Refl.method(mc, "method_1507", Class.forName("net.minecraft.class_437", false, cl));
                literal = text.getMethod("method_43470", String.class);
                clickX = click.getMethod("comp_4798"); clickY = click.getMethod("comp_4799"); clickButton = click.getMethod("method_74245");
                keyCode = Class.forName("net.minecraft.class_11908", false, cl).getMethod("comp_4795");
                netHandler = Refl.method(mc, "method_1562");
                playerList = Class.forName("net.minecraft.class_634", false, cl).getMethod("method_2880");
                profileOf = Class.forName("net.minecraft.class_640", false, cl).getMethod("method_2966");
                make = Wardrobe.defineScreen(cl, "net/minecraft/OrbitRankedScreen", "orbit/agent/RankedView");
            }
            openedAt = System.currentTimeMillis(); lastFrame = 0;
            setScreen.invoke(mc, make.newInstance(literal.invoke(null, "Orbit Ranked")));
        } catch (Throwable t) { System.out.println("[Orbit] ranked screen off: " + t); }
    }

    // ------------------------------------------------------------------ drawing
    private static final float S = 0.75f, T = 0.62f;
    public static void background(Object ctx, int mx, int my, float d) { Win.background(ctx, d); }

    public static void render(Object ctx, int mx, int my, float delta) {
        long c0 = Cost.start();
        try { render0(ctx, mx, my, delta); } finally { Cost.end("ranked menu", c0); }
    }
    private static final List<Object[]> heads = new ArrayList<>();   // {x1, y1, x2, y2, action} of the window's head
    private static String hoverAct; private static long openedAt, lastFrame;
    private static void render0(Object ctx, int mx, int my, float delta) {
        Ui.coveredAt = System.currentTimeMillis();
        float prev = 1;
        try {
            Ui.frame(ctx); Win.layout(); HudEditor.hideHud(true);
            long now = System.nanoTime(); float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1e9f); lastFrame = now;
            float open = Modules.ease((System.currentTimeMillis() - openedAt) / 170f), p = Win.PAD, x1 = Win.X1, y1 = Win.Y1, x2 = Win.X2, y2 = Win.Y2 - Win.FOOT, cw = x2 - x1;
            Ui.rrect(0, 0, Hud.width(), Hud.height(), 0, Math.round(0x70 * open) << 24);
            prev = Ui.alpha; Ui.alpha = open;
            heads.clear();
            Win.frame(open);
            Win.head(3, null, hoverAct, dt, (a, b, c, d, act) -> heads.add(new Object[] { a, b, c, d, act }));
            hoverAct = null; for (Object[] h : heads) if (mx >= (Float) h[0] && mx < (Float) h[2] && my >= (Float) h[1] && my < (Float) h[3]) hoverAct = (String) h[4];
            float colW = (cw - 2 * p - 2 * 10) / 3, cx1 = x1 + p, cx2 = cx1 + colW + 10, cx3 = cx2 + colW + 10, top = y1 + Win.HEAD + 10;
            // column 1: you
            int sr = Ranked.sr();
            int[] rec = Ranked.record();
            label("Your rating", cx1, top);
            Ui.text(String.valueOf(sr), cx1, top + 10, 0xFFFFFFFF, 2.2f);
            float bx = cx1 + Ui.width(String.valueOf(sr), 2.2f) + 4;
            Ui.text("SR", bx, top + 22, 0xFF8A8F9C, S);
            String tier = Ranked.tierOf(sr);
            float tw = Ui.width(tier, 0.85f) + 12;
            Ui.rrect(cx1 + colW - tw, top + 12, cx1 + colW, top + 26, 4, 0xFF000000 | Ranked.tierColor(sr));
            Ui.text(tier, cx1 + colW - tw + 6, top + 15.5f, 0xFF0D0E12, 0.85f);
            int played = rec[0] + rec[1];
            Ui.text(rec[0] + "W  ·  " + rec[1] + "L  ·  " + (played == 0 ? 0 : Math.round(rec[0] * 100f / played)) + "% wins", cx1, top + 33, 0xFFA8ADBB, S);
            float into = sr < 1000 ? sr / 1000f : sr >= 1900 ? 1 : ((sr - 1000) % 100) / 100f;
            Ui.rrect(cx1, top + 44, cx1 + colW, top + 47, 1.5f, 0x14FFFFFF);
            Ui.rrect(cx1, top + 44, cx1 + Math.max(3, colW * into), top + 47, 1.5f, Win.ACC);
            String next = sr >= 1900 ? "Top tier" : sr < 1000 ? (1000 - sr) + " SR to LT5" : (100 - (sr - 1000) % 100) + " SR to " + Ranked.TIERS[Math.min(9, (sr - 1000) / 100 + 1)];
            Ui.text(next, cx1, top + 51, 0xFF6E7383, T);
            // tiers per kit (only kits you have played)
            float ky = top + 62, kx = cx1;
            int shownKits = 0;
            for (java.util.Map.Entry<String, int[]> e : Ranked.kits().entrySet()) {
                int[] v = e.getValue();
                if (v[1] + v[2] == 0) continue;
                String chip = Kits.name(e.getKey()) + " " + Ranked.tierOf(v[0]);
                float w = Ui.width(chip, T) + 10;
                if (kx + w > cx1 + colW) { kx = cx1; ky += 12; }
                Ui.rrect(kx, ky, kx + w, ky + 10, 3, 0x14FFFFFF);
                Ui.rrect(kx, ky, kx + 2, ky + 10, 1, 0xFF000000 | Ranked.tierColor(v[0]));
                Ui.text(chip, kx + 6, ky + 2.2f, 0xFFE9ECF2, T);
                kx += w + 4; shownKits++;
            }
            if (shownKits == 0) Ui.text("Kit tiers appear after your first kit rounds", cx1, ky + 1, 0xFF5E6372, T);
            float shift = ky + 14 - (top + 66);
            // in this lobby
            label("Orbit players here", cx1, top + 66 + shift);
            List<Object[]> here = lobby();
            float ly = top + 77 + shift;
            if (here.isEmpty()) Ui.text("None yet in this lobby", cx1, ly, 0xFF5E6372, S);
            for (int i = 0; i < Math.min(here.size(), 6); i++, ly += 12) {
                String name = (String) here.get(i)[0];
                int s = (Integer) here.get(i)[1];
                Ui.rrect(cx1, ly + 1.5f, cx1 + 4, ly + 5.5f, 2, 0xFFE8EAED);
                Ui.text(fit(name, colW - 60, S), cx1 + 8, ly, 0xFFE9ECF2, S);
                String t = s + " · " + Ranked.tierOf(s);
                Ui.text(t, cx1 + colW - Ui.width(t, S), ly, 0xFF000000 | Ranked.tierColor(s), S);
            }
            Ui.text(fit("Singleplayer never counts. At most 6 rounds a day against one player.", x2 - x1 - 2 * p, T), cx1, Win.mid(Win.Y2 - Win.FOOT / 2, T), Win.DIM, T);

            // column 2: coach
            Coach.Report read = Coach.report(), r = read == null ? Coach.Empty.REPORT : read;
            label("Work on these", cx2, top);
            watch.clear();
            int[] focus = r.focus();
            float fy = top + 10;
            if (read == null) wrap("Reading your last fights...", cx2, fy, colW, 0xFF8A8F9C);
            else if (r.fights() == 0) wrap("No fights recorded yet. Fight a few players and the coach reads them here.", cx2, fy, colW, 0xFF8A8F9C);
            int fit = (int) ((y2 - 20 - fy + 4) / 62);   // only whole cards: the third used to run under the footer
            for (int k = 0; k < Math.min(focus.length, fit); k++) {
                int i = focus[k];
                float h = 62;
                Ui.rrect(cx2, fy, cx2 + colW, fy + h - 4, 4.5f, Win.PLATE);
                Ui.text(Coach.SKILLS[i].name(), cx2 + 6, fy + 5, 0xFFF4F5F8, S);
                String v = Coach.fmt(i, r.value()[i]), goal = "goal " + Coach.fmt(i, Coach.SKILLS[i].target());
                Ui.text(v, cx2 + colW - 6 - Ui.width(v, S), fy + 5, 0xFFE8C38A, S);
                Ui.text(goal, cx2 + colW - 6 - Ui.width(goal, T), fy + 14, 0xFF6E7383, T);
                wrap(Coach.SKILLS[i].tip(), cx2 + 6, fy + 23, colW - 12, 0xFFC8CCD6);
                float wx = cx2 + 6, wy = fy + h - 16, ww = Ui.width("Watch tutorial", T) + 18;
                boolean over = mx >= wx && mx < wx + ww && my >= wy && my < wy + 10;
                Ui.rrect(wx, wy, wx + ww, wy + 10, 3, over ? 0x30FFFFFF : 0x14FFFFFF);
                for (int q = 0; q < 4; q++) Ui.rrect(wx + 5 + q, wy + 2.8f + q * 0.55f, wx + 6 + q, wy + 7.2f - q * 0.55f, 0, 0xFFE8EAED);   // a play triangle
                Ui.text("Watch tutorial", wx + 12, wy + 2.2f, 0xFFFFFFFF, T);
                watch.add(new float[] { wx, wy, ww, 10, i });
                fy += h;
            }
            if (r.fights() > 0 && focus.length == 0) Ui.text("Every skill is at its goal. Nice.", cx2, fy, 0xFF7FD6A0, S);
            if (r.fights() > 0) Ui.text(fit("From " + r.fights() + " fights · " + r.hits() + " hits, " + r.taken() + " taken", colW, T), cx2, y2 - 14, 0xFF5E6372, T);

            // column 3: recent rounds, then every skill as a bar
            label("Recent rounds", cx3, top);
            float ry = top + 10;
            List<Ranked.Match> ms = Ranked.recent(5);
            if (ms.isEmpty()) Ui.text("No rounds yet", cx3, ry, 0xFF5E6372, S);
            for (Ranked.Match m : ms) {
                Ui.rrect(cx3, ry, cx3 + 22, ry + 9, 2.5f, m.won() ? 0x2E7FD6A0 : 0x18FFFFFF);
                Ui.text(m.won() ? "WIN" : "LOSS", cx3 + 11 - Ui.width(m.won() ? "WIN" : "LOSS", T) / 2, ry + 2, m.won() ? 0xFF7FD6A0 : 0xFF9AA0AA, T);
                Ui.text(fit(m.opp(), colW - 56, S), cx3 + 26, ry + 1, 0xFFE9ECF2, S);
                String d = m.counted() ? (m.delta() >= 0 ? "+" : "") + m.delta() : "–";
                Ui.text(d, cx3 + colW - Ui.width(d, S), ry + 1, m.counted() ? (m.won() ? 0xFF7FD6A0 : 0xFF9AA0AA) : 0xFF6E7383, S);
                ry += 13;
            }
            label("All skills", cx3, top + 80);
            for (int i = 0; i < Coach.SKILLS.length; i++) {
                float yy = top + 91 + i * Math.min(11, (y2 - 10 - (top + 91)) / Coach.SKILLS.length);   // short windows: rows tighten instead of spilling out
                double sc = r.score()[i];
                Ui.text(fit(Coach.SKILLS[i].name(), 54, T), cx3, yy, 0xFFA8ADBB, T);
                float bx1 = cx3 + 58, bx2 = cx3 + colW - 30;
                Ui.rrect(bx1, yy + 1.5f, bx2, yy + 4.5f, 1.5f, 0x14FFFFFF);
                if (!Double.isNaN(sc)) {
                    int col = sc >= 1 ? 0xFF7FD6A0 : sc >= 0.75 ? 0xFFE8C38A : 0xFFB8BEC8;
                    Ui.rrect(bx1, yy + 1.5f, bx1 + (float) Math.max(2, (bx2 - bx1) * Math.min(1, sc * 0.8)), yy + 4.5f, 1.5f, col);
                }
                Ui.rrect(bx1 + (bx2 - bx1) * 0.8f, yy, bx1 + (bx2 - bx1) * 0.8f + 0.7f, yy + 6, 0, 0x99FFFFFF);
                String v = Coach.fmt(i, r.value()[i]);
                Ui.text(v, cx3 + colW - Ui.width(v, T), yy, 0xFFE9ECF2, T);
            }
        } catch (Throwable t) { System.out.println("[Orbit] ranked screen draw error: " + t); }
        finally { Ui.alpha = prev; }
    }

    private static void label(String t, float x, float y) throws Exception { Ui.text(t, x, y, Win.QUIET, T); }
    private static String fit(String t, float max, float sc) throws Exception {
        if (Ui.width(t, sc) <= max) return t;
        while (t.length() > 1 && Ui.width(t + "…", sc) > max) t = t.substring(0, t.length() - 1);
        return t + "…";
    }
    private static void wrap(String text, float x, float y, float w, int col) throws Exception {   // up to three lines at the tiny size
        StringBuilder line = new StringBuilder();
        int lines = 0;
        for (String word : text.split(" ")) {
            String tryLine = line.length() == 0 ? word : line + " " + word;
            if (Ui.width(tryLine, T) > w && line.length() > 0) {
                if (lines == 2) { Ui.text(fit(line + "…", w, T), x, y + lines * 8, col, T); return; }
                Ui.text(line.toString(), x, y + lines++ * 8, col, T);
                line = new StringBuilder(word);
            } else line = new StringBuilder(tryLine);
        }
        if (line.length() > 0) Ui.text(line.toString(), x, y + lines * 8, col, T);
    }

    /** { name, SR } of Orbit players in this server's tab list (you included), highest first. */
    private static List<Object[]> lobby() {
        List<Object[]> out = new ArrayList<>();
        try {
            Object nh = netHandler.invoke(Hud.client());
            if (nh == null) return out;
            for (Object e : (Collection<?>) playerList.invoke(nh)) {
                Object gp = profileOf.invoke(e);
                UUID id;
                String name;
                try { id = (UUID) Refl.method(gp, "id").invoke(gp); name = (String) Refl.method(gp, "name").invoke(gp); }
                catch (NoSuchMethodException x) { id = (UUID) Refl.method(gp, "getId").invoke(gp); name = (String) Refl.method(gp, "getName").invoke(gp); }
                Integer s = Ranked.known.get(id);
                if (s != null) out.add(new Object[] { name, s });
            }
        } catch (Throwable ignored) {}
        out.sort((a, b) -> (Integer) b[1] - (Integer) a[1]);
        return out;
    }

    // ------------------------------------------------------------------ input
    public static boolean mouseClicked(Object click, boolean doubled) {
        try {
            double x = (Double) clickX.invoke(click), y = (Double) clickY.invoke(click);
            if ((Integer) clickButton.invoke(click) != 0) return true;
            for (Object[] h : heads) if (x >= (Float) h[0] && x < (Float) h[2] && y >= (Float) h[1] && y < (Float) h[3]) {
                String act = (String) h[4];
                if (act.startsWith("go:")) Win.go(Integer.parseInt(act.substring(3))); else setScreen.invoke(Hud.client(), (Object) null);
                return true;
            }
            if (x < Win.X1 || x > Win.X2 || y < Win.Y1 || y > Win.Y2) { setScreen.invoke(Hud.client(), (Object) null); return true; }
            for (float[] b : watch) if (x >= b[0] && x < b[0] + b[2] && y >= b[1] && y < b[1] + b[3]) { Coach.watch((int) b[4]); return true; }
        } catch (Throwable ignored) {}
        return true;
    }
    public static boolean mouseDragged(Object click, double dx, double dy) { return true; }
    public static boolean mouseReleased(Object click) { return true; }
    public static boolean mouseScrolled(double mx, double my, double h, double v) { return true; }
    public static boolean keyPressed(Object keyInput) {
        try { if ((Integer) keyCode.invoke(keyInput) == 256) { setScreen.invoke(Hud.client(), (Object) null); return true; } } catch (Throwable ignored) {}
        return false;
    }
    public static void removed() { HudEditor.hideHud(false); }
    public static boolean charTyped(Object ch) { return false; }
}
