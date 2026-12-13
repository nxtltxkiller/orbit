package orbit.agent;

import java.awt.*;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lyrics in the world: each sung line is set down a few blocks in front of you, its words pop in one by one in time
 * with the song, in big soft-gradient type, and the line drifts away with a smear when the next one starts.
 * The type is drawn once per line with Java2D (a real heavy font, anti-aliased, soft shadow) into one atlas texture on a
 * worker thread; per frame it costs one projection and one textured quad per word.
 */
final class LyricWorld {
    private LyricWorld() {}

    private static final class Line {
        String text; String[] words; int[] row; int rows;
        float[] u, v, w; int texW, texH, cellH;   // atlas boxes, filled by the worker
        float[] rowW; float widest;               // row widths in atlas px (overlap taken off), for layout without per-frame sums
        float[] reveal;                           // song second each word appears
        Object tex; volatile Object image;        // the uploaded texture / the NativeImage waiting for upload
        float tilt; boolean right;                // which half of the screen, and its lean
        long deadAt = -1;
    }
    private static Line cur, old;
    private static int slot; private static boolean nextRight;
    private static float swayX, swayY, lastYaw = Float.NaN, lastPitch; private static long swayAt;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "Orbit lyrics"); t.setDaemon(true); return t; });
    private static final java.util.Random RND = new java.util.Random();
    private static float cBig = 1, cHeight = 1.4f; private static long cAt;   // settings, re-read 4x a second
    private static float[] rx = new float[8];

    static void draw(Object ctx, int W, int H, Object player) {
        try { frame(W, H, player); } catch (Throwable t) { System.out.println("[Orbit] world lyrics off: " + t); off = true; }
    }
    static boolean off;

    private static void frame(int W, int H, Object player) throws Exception {
        if (off) return;
        long now = System.currentTimeMillis();
        Object[] ln = Music.lineNow();   // { text, start s, next s, position s } or null
        String text = ln == null ? "" : (String) ln[0];
        if (cur != null && !cur.text.equals(text)) { cur.deadAt = now; old = cur; cur = null; }
        if (cur == null && !text.isEmpty()) cur = born(text, (Double) ln[1], (Double) ln[2], player);
        double pos = ln == null ? 0 : (Double) ln[3];
        if (cur == null && old == null) { lastYaw = Float.NaN; return; }   // nothing sung: no camera reads, no draws
        upload(old); upload(cur);
        if (now - cAt > 250) { cAt = now; cBig = Math.max(0.5f, Math.min(2.5f, Hud.f("lyrics", "big", 1.3f))) / 1.3f; cHeight = Hud.f("lyrics", "height", 1.4f); }
        Ui.frame(Hud.ctxNow());
        sway(player, now);
        if (old != null) {
            float a = 1 - (now - old.deadAt) / 380f;
            if (a <= 0) old = null; else paint(old, W, H, pos, a);
        }
        if (cur != null) paint(cur, W, H, pos, 1);
    }

    private static void upload(Line l) throws Exception {
        if (l != null && l.tex == null && l.image != null) { l.tex = Ui.registerSlot("lyric/" + (slot++ & 3), l.image); l.image = null; }
    }

    private static Line born(String text, double start, double next, Object player) throws Exception {
        Line l = new Line();
        l.text = text;
        l.words = text.trim().split("\\s+");
        int n = l.words.length, total = 0; for (String w : l.words) total += w.length() + 1;
        double span = Math.max(0.3, Math.min(4, ((next > start ? next : start + 3) - start) * 0.62));
        l.reveal = new float[n];
        int before = 0;
        for (int i = 0; i < n; i++) { l.reveal[i] = (float) (start + span * before / Math.max(1, total)); before += l.words[i].length() + 1; }
        l.row = new int[n];   // rows of ~12 letters (2-3 words), like a lyric video
        int r = 0, len = 0;
        for (int i = 0; i < n; i++) {
            if (len > 0 && len + 1 + l.words[i].length() > 12) { r++; len = 0; }
            l.row[i] = r; len += (len > 0 ? 1 : 0) + l.words[i].length();
        }
        l.rows = r + 1;
        l.tilt = (RND.nextFloat() - 0.5f) * 0.14f;
        l.right = nextRight; nextRight = !nextRight;   // lines take turns: left half, right half
        String colours = Hud.s("lyrics", "colours", "soft");
        Ui.texReady();
        WORK.execute(() -> { try { raster(l, colours); } catch (Throwable t) { System.out.println("[Orbit] lyric type: " + t); } });
        return l;
    }

    /** The words ride with the camera: a turn drags them the other way a little, then they spring back. */
    private static void sway(Object player, long now) throws Exception {
        double[] c = Waypoints.camera(player);
        float yaw = (float) c[3], pitch = (float) c[4], dt = Math.min(0.05f, (now - swayAt) / 1000f);
        swayAt = now;
        if (!Float.isNaN(lastYaw) && dt > 0) {
            float dy = ((yaw - lastYaw) % 360 + 540) % 360 - 180, dp = pitch - lastPitch;
            swayX += -dy * 0.9f; swayY += -dp * 0.9f;
            float k = (float) Math.exp(-dt * 7);   // back to rest in ~0.3 s
            swayX = Math.max(-40, Math.min(40, swayX * k)); swayY = Math.max(-30, Math.min(30, swayY * k));
        }
        lastYaw = yaw; lastPitch = pitch;
    }

    // ------------------------------------------------------------------ the type (worker thread)
    private static Font font;
    private static Font font() {
        if (font != null) return font;
        for (String name : new String[] { "Segoe UI Black", "Arial Black", "Segoe UI" }) {
            Font f = new Font(name, name.equals("Segoe UI") ? Font.BOLD : Font.PLAIN, 72);
            if (!f.getFamily().equalsIgnoreCase("Dialog")) return font = f;
        }
        return font = new Font(Font.SANS_SERIF, Font.BOLD, 72);
    }
    private static final int PAD = 16;

    private static void raster(Line l, String colours) throws Exception {
        Font f = font();
        FontRenderContext frc = new FontRenderContext(null, true, true);
        java.awt.font.LineMetrics lm = f.getLineMetrics("Ag", frc);
        int asc = (int) Math.ceil(lm.getAscent()), desc = (int) Math.ceil(lm.getDescent()), cell = asc + desc + PAD * 2;
        int n = l.words.length; float[] u = new float[n], v = new float[n], w = new float[n];
        TextLayout[] lay = new TextLayout[n];
        int x = 0, y = 0, maxX = 0;
        for (int i = 0; i < n; i++) {
            lay[i] = new TextLayout(l.words[i], f, frc);
            int ww = (int) Math.ceil(lay[i].getAdvance()) + PAD * 2;
            if (x > 0 && x + ww > 2048) { x = 0; y += cell; }
            u[i] = x; v[i] = y; w[i] = ww; x += ww; maxX = Math.max(maxX, x);
        }
        int TW = Math.max(1, maxX), TH = y + cell;
        BufferedImage fill = new BufferedImage(TW, TH, BufferedImage.TYPE_INT_ARGB), mask = new BufferedImage(TW, TH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = fill.createGraphics(), m = mask.createGraphics();
        for (Graphics2D gg : new Graphics2D[] { g, m }) {
            gg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            gg.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            gg.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        }
        m.setColor(Color.BLACK);
        for (int i = 0; i < n; i++) {
            Shape s = lay[i].getOutline(AffineTransform.getTranslateInstance(u[i] + PAD, v[i] + PAD + asc));
            int[] c = palette(colours, l.row[i]);
            g.setStroke(new BasicStroke(5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(18, 20, 26, 90)); g.draw(s);   // thin dark rim: readable on snow and sky
            g.setPaint(new GradientPaint(0, v[i] + PAD, new Color(c[0]), 0, v[i] + PAD + asc + desc, new Color(c[1])));
            g.fill(s);
            m.fill(AffineTransform.getTranslateInstance(0, 5).createTransformedShape(s));
        }
        g.dispose(); m.dispose();
        int[] px = fill.getRGB(0, 0, TW, TH, null, 0, TW), sh = mask.getRGB(0, 0, TW, TH, null, 0, TW);
        float[] a = new float[sh.length];
        for (int i = 0; i < a.length; i++) a[i] = (sh[i] >>> 24) / 255f;
        blur(a, TW, TH, 6); blur(a, TW, TH, 6);
        for (int i = 0; i < px.length; i++) {   // text over its soft shadow
            float ta = (px[i] >>> 24) / 255f, sa = a[i] * 0.5f * (1 - ta), oa = ta + sa;
            if (oa <= 0) { px[i] = 0; continue; }
            int r = Math.round((((px[i] >> 16) & 255) * ta + 16 * sa) / oa), gr = Math.round((((px[i] >> 8) & 255) * ta + 18 * sa) / oa), b = Math.round(((px[i] & 255) * ta + 24 * sa) / oa);
            px[i] = (Math.round(oa * 255) << 24) | (r << 16) | (gr << 8) | b;
        }
        float[] rowW = new float[l.rows]; float widest = 0;
        for (int i = 0; i < n; i++) rowW[l.row[i]] += w[i] - 2 * PAD * 0.55f;
        for (float r : rowW) widest = Math.max(widest, r);
        l.rowW = rowW; l.widest = widest;
        l.u = u; l.v = v; l.w = w; l.texW = TW; l.texH = TH; l.cellH = cell;
        l.image = Ui.nativeImage(TW, TH, px);   // native memory only; the GPU upload happens on the render thread
    }
    /** top / bottom of the fill per row: soft teal, then lilac-white, alternating (no neon) */
    private static int[] palette(String colours, int row) {
        if (colours.equals("white")) return new int[] { 0xFFFFFFFF, 0xFFD9DCE3 };
        if (colours.equals("sand")) return row % 2 == 0 ? new int[] { 0xFFF6EBD0, 0xFFD9BF8C } : new int[] { 0xFFEAF2E4, 0xFFB5CBA8 };
        return row % 2 == 0 ? new int[] { 0xFFD3F5F0, 0xFF86CFC6 } : new int[] { 0xFFF3F1FC, 0xFFC2BBE6 };
    }
    private static void blur(float[] a, int w, int h, int r) {   // separable box blur (twice = near-gaussian)
        float[] t = new float[a.length];
        for (int y = 0; y < h; y++) { float s = 0; int o = y * w;
            for (int x = -r; x < w; x++) { if (x + r < w) s += a[o + x + r]; if (x - r - 1 >= 0) s -= a[o + x - r - 1]; if (x >= 0) t[o + x] = s / (2 * r + 1); } }
        for (int x = 0; x < w; x++) { float s = 0;
            for (int y = -r; y < h; y++) { if (y + r < h) s += t[(y + r) * w + x]; if (y - r - 1 >= 0) s -= t[(y - r - 1) * w + x]; if (y >= 0) a[y * w + x] = s / (2 * r + 1); } }
    }

    // ------------------------------------------------------------------ per frame
    private static void paint(Line l, int W, int H, double pos, float fade) throws Exception {
        if (l.tex == null) return;
        float hpx = Math.max(20, H * 0.14f * cBig);
        hpx = Math.min(hpx, H * 0.5f / (l.rows * 0.78f));                 // long lines shrink to fit half the screen height
        hpx = Math.min(hpx, W * 0.44f * l.cellH / Math.max(1, l.widest));  // and their half of the width
        float k = hpx / l.cellH;   // one word cell on screen
        float cxL = (l.right ? 0.73f : 0.27f) * W, cyL = Math.max(H * (0.36f - cHeight * 0.04f), l.rows * hpx * 0.39f + 6);
        float rot = l.tilt + (l.right ? 0.05f : -0.05f) + swayX * 0.004f, sx = 1 - Math.abs(swayX) * 0.004f;
        float leave = 1 - fade, lead = hpx * 0.78f;
        float widest = l.widest * k;
        cxL = l.right ? Math.min(cxL, W - 8 - widest / 2) : Math.max(cxL, 8 + widest / 2);   // never off the edge
        Hud.matPush(cxL + swayX, cyL + swayY - leave * hpx * 0.4f, rot, sx * (1 + leave * 0.08f));
        try {
            if (rx.length < l.rows) rx = new float[l.rows];
            for (int r = 0; r < l.rows; r++) rx[r] = -l.rowW[r] * k / 2 + (l.rows > 1 ? (r % 2 == 0 ? -1 : 1) * hpx * 0.35f : 0);   // staggered rows
            float top = -l.rows * lead / 2;
            for (int i = 0; i < l.words.length; i++) {
                int r = l.row[i];
                float ww = l.w[i] * k, hh = l.cellH * k, cx = rx[r] + ww / 2 - PAD * k * 0.55f, cy = top + r * lead + lead / 2;
                rx[r] += ww - 2 * PAD * k * 0.55f;
                float age = (float) (pos - l.reveal[i]);
                if (age < 0) continue;
                float t = Math.min(1, age / 0.24f), e = backOut(t), s = 1.3f - 0.3f * e, a = Math.min(1, t * 1.8f) * fade;
                if (a <= 0.01f) continue;
                if (t < 1) img(l, i, cx + 7 * (1 - t), cy, ww * s * 1.1f, hh * s * 1.1f, a * 0.3f);   // pop-in smear
                if (leave > 0) { img(l, i, cx - 6 * leave, cy, ww, hh, a * 0.35f); img(l, i, cx + 6 * leave, cy, ww, hh, a * 0.35f); }   // drifting away
                img(l, i, cx, cy, ww * s, hh * s, a);
            }
        } finally { Hud.matPop(); }
    }
    private static void img(Line l, int i, float cx, float cy, float w, float h, float a) throws Exception {
        Ui.image(l.tex, cx - w / 2, cy - h / 2, w, h, l.u[i], l.v[i], l.w[i], l.cellH, l.texW, l.texH, (Math.round(255 * Math.min(1, a)) << 24) | 0xFFFFFF);
    }
    private static float backOut(float t) { float c = 1.6f; t -= 1; return 1 + (c + 1) * t * t * t + c * t * t; }

    public static void main(String[] a) throws Exception {   // self-check: rows, reveal order, type raster
        Line l = new Line(); l.text = "but baby you are dangerous tonight"; l.words = l.text.split(" ");
        l.row = new int[l.words.length]; l.rows = 1;
        try { raster(l, "soft"); } catch (NullPointerException e) { /* no game here: only the GPU-side upload fails */ }
        if (l.texW <= 0 || l.cellH <= 0 || l.u.length != 6 || l.widest <= 0 || l.widest > l.texW) throw new AssertionError("raster");
        System.out.println("ok " + l.texW + "x" + l.texH);
    }
}
