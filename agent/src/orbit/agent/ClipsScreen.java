package orbit.agent;

import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clips in game (Right Shift > Clips): your clips as thumbnails, the recorder's state, Clip now, the clip length / key /
 * auto-clip settings, and per clip Share (link straight to the clipboard) and Studio (opens the full editor window).
 * It talks to the clip studio's local server (whichever Orbit runs it: native, or web Orbit's helper), found through
 * ~/.orbit/clips/studio.json, from a background thread; the screen only draws what it last heard. Same glass as Looks.
 */
public final class ClipsScreen {
    private ClipsScreen() {}

    private static final int ACC = Modules.ACC, INK = 0xFF121317;
    private static final int[] KEYS = { 61, 295, 299, 260, 268 };
    private static java.lang.reflect.Constructor<?> make;
    private static Method setScreen, literal, clickX, clickY, keyCode, setClipboard;
    private static long openedAt, closingAt, lastFrame;
    private static float X1, Y1, X2, Y2, scroll, scrollTo, maxScroll;
    private static final List<Object[]> hits = new ArrayList<>();
    private static String hoverAct; private static Object hoverRef;
    private static final Map<Object, float[]> anim = new HashMap<>();

    // what the studio last said (written by the poller thread)
    private record ClipRow(String id, String title, float dur, long created, String tag, boolean fav, String share, String thumb) {}
    private static volatile List<ClipRow> clips = List.of();
    private static volatile String state = "", detail = "", lastMsg = "", error = null;
    private static volatile float buffered;
    private static volatile int seconds = 60, key = 61;
    private static volatile boolean autoWin = true, enabled = true, open, loaded;
    private static volatile String note; private static volatile long noteAt;
    private static final Map<String, int[]> thumbPx = new ConcurrentHashMap<>();
    private static final Map<String, String> busy = new ConcurrentHashMap<>();   // clip id -> "Sharing 40%"

    // ------------------------------------------------------------------ open / close
    static void open() {
        try {
            Object mc = Hud.client();
            if (make == null) {
                ClassLoader cl = mc.getClass().getClassLoader();
                Class<?> text = Class.forName("net.minecraft.class_2561", false, cl), click = Class.forName("net.minecraft.class_11909", false, cl), ki = Class.forName("net.minecraft.class_11908", false, cl);
                setScreen = Refl.method(mc, "method_1507", Class.forName("net.minecraft.class_437", false, cl));
                literal = text.getMethod("method_43470", String.class);
                clickX = click.getMethod("comp_4798"); clickY = click.getMethod("comp_4799");
                keyCode = ki.getMethod("comp_4795");
                setClipboard = Class.forName("net.minecraft.class_309", false, cl).getMethod("method_1455", String.class);
                make = Wardrobe.defineScreen(cl, "net/minecraft/OrbitClipsScreen", "orbit/agent/ClipsScreen");
            }
            Hud.save();
            openedAt = System.currentTimeMillis(); closingAt = 0; lastFrame = 0; scroll = scrollTo = 0; anim.clear();
            open = true;
            Thread t = new Thread(ClipsScreen::poll, "Orbit clips screen");
            t.setDaemon(true); t.start();
            setScreen.invoke(mc, make.newInstance(literal.invoke(null, "Orbit Clips")));
        } catch (Throwable t) { System.out.println("[Orbit] clips open: " + t); }
    }
    public static void removed() { open = false; HudEditor.hideHud(false); }
    private static void requestClose() { if (closingAt == 0) closingAt = System.currentTimeMillis(); }

    // ------------------------------------------------------------------ the studio's server
    private static final Pattern PORT = Pattern.compile("\"port\"\\s*:\\s*(\\d+)"), KEY = Pattern.compile("\"key\"\\s*:\\s*\"([0-9a-f]+)\"");
    private static String http(String method, String path, String body, int readMs) throws Exception {
        String s = new String(Files.readAllBytes(Path.of(System.getProperty("user.home"), ".orbit", "clips", "studio.json")), StandardCharsets.UTF_8);
        Matcher p = PORT.matcher(s), k = KEY.matcher(s);
        if (!p.find() || !k.find()) throw new IllegalStateException("no studio");
        URL u = new URL("http://127.0.0.1:" + p.group(1) + path + (path.contains("?") ? "&" : "?") + "k=" + k.group(1));
        HttpURLConnection c = (HttpURLConnection) u.openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(700); c.setReadTimeout(readMs); c.setRequestMethod(method);
        if (body != null) { c.setDoOutput(true); c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8)); }
        try (var in = c.getInputStream()) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
    }
    private static void poll() {
        while (open) {
            try {
                String r = http("GET", "/api/game", null, 4000);
                List<ClipRow> l = new ArrayList<>();
                for (String line : r.split("\n")) {
                    String[] f = line.split("\t", -1);
                    if (f[0].equals("status") && f.length >= 9) {
                        state = f[1]; buffered = Float.parseFloat(f[2]); detail = f[3]; seconds = Integer.parseInt(f[4]); key = Integer.parseInt(f[5]);
                        autoWin = Boolean.parseBoolean(f[6]); enabled = Boolean.parseBoolean(f[7]); lastMsg = f[8];
                    } else if (f[0].equals("clip") && f.length >= 9) {
                        l.add(new ClipRow(f[1], f[2], Float.parseFloat(f[3]), Long.parseLong(f[4]), f[5], Boolean.parseBoolean(f[6]), f[7], f[8]));
                    }
                }
                clips = l; error = null; loaded = true;
                for (ClipRow c : l) if (!c.thumb.isEmpty() && !thumbPx.containsKey(c.id)) thumbPx.put(c.id, thumb(c.thumb));
            } catch (Throwable t) { error = "Open Orbit to see your clips (it keeps the recorder)"; loaded = true; }
            try { Thread.sleep(1200); } catch (InterruptedException e) { return; }
        }
    }
    private static final int TW = 192, TH = 108;
    private static int[] thumb(String file) {
        try {
            java.awt.image.BufferedImage src = javax.imageio.ImageIO.read(new java.io.File(file));
            if (src == null) return new int[0];
            java.awt.image.BufferedImage dst = new java.awt.image.BufferedImage(TW, TH, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g = dst.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src, 0, 0, TW, TH, null); g.dispose();
            int[] px = dst.getRGB(0, 0, TW, TH, null, 0, TW); float r = 7;   // round corners, like the frame around it
            for (int y = 0; y < TH; y++) for (int x = 0; x < TW; x++) {
                float dx = Math.max(0, Math.max(r - x - 0.5f, x + 0.5f - (TW - r))), dy = Math.max(0, Math.max(r - y - 0.5f, y + 0.5f - (TH - r)));
                if (dx > 0 && dy > 0) px[y * TW + x] = Math.round(255 * Math.max(0, Math.min(1, r + 0.5f - (float) Math.sqrt(dx * dx + dy * dy)))) << 24 | px[y * TW + x] & 0xFFFFFF;
            }
            return px;
        } catch (Throwable t) { return new int[0]; }
    }
    private static void say(String s) { note = s; noteAt = System.currentTimeMillis(); }
    private static void async(Runnable r) { Thread t = new Thread(r, "Orbit clips action"); t.setDaemon(true); t.start(); }
    private static void setting(String json) { async(() -> { try { http("POST", "/api/settings", json, 3000); } catch (Throwable t) { say("Couldn't save: open Orbit"); } }); }

    private static final Pattern JOB = Pattern.compile("\"job\"\\s*:\\s*(\\d+)"), URLP = Pattern.compile("\"url\"\\s*:\\s*\"([^\"]+)\""),
        STATE = Pattern.compile("\"state\"\\s*:\\s*\"(\\w+)\""), PROG = Pattern.compile("\"progress\"\\s*:\\s*([0-9.]+)"), MSG = Pattern.compile("\"msg\"\\s*:\\s*\"([^\"]*)\"");
    private static void share(ClipRow c) {
        if (!c.share.isEmpty()) { copy(c.share); say("Link copied  ·  paste it anywhere"); return; }
        if (busy.containsKey(c.id)) return;
        busy.put(c.id, "Sharing…");
        async(() -> {
            try {
                Matcher j = JOB.matcher(http("POST", "/api/share", "{\"id\":\"" + c.id + "\"}", 5000));
                if (!j.find()) throw new IllegalStateException("the studio refused");
                for (int i = 0; i < 900; i++) {
                    Thread.sleep(400);
                    String r = http("GET", "/api/job?j=" + j.group(1), null, 3000);
                    Matcher st = STATE.matcher(r);
                    String s = st.find() ? st.group(1) : "gone";
                    if (s.equals("done")) { Matcher u = URLP.matcher(r); if (u.find()) { copy(u.group(1)); say("Link copied  ·  paste it anywhere, it plays in Discord"); } break; }
                    if (!s.equals("run")) { Matcher m = MSG.matcher(r); say("Share failed: " + (m.find() ? m.group(1) : s)); break; }
                    Matcher p = PROG.matcher(r);
                    busy.put(c.id, "Sharing " + (p.find() ? Math.round(Float.parseFloat(p.group(1)) * 100) : 0) + "%");
                }
            } catch (Throwable t) { say("Share failed: " + t.getMessage()); }
            busy.remove(c.id);
        });
    }
    private static void copy(String s) {
        try { Object mc = Hud.client(); setClipboard.invoke(Refl.field(mc, "field_1774").get(mc), s); } catch (Throwable t) { System.out.println("[Orbit] clips copy: " + t); }
    }

    // ------------------------------------------------------------------ helpers
    private static float anim(Object k, boolean on, float dt, float tau) {
        float[] a = anim.computeIfAbsent(k, x -> new float[] { on ? 1 : 0 });
        a[0] = Modules.approach(a[0], on ? 1 : 0, dt, tau);
        return a[0];
    }
    private static void hit(float x1, float y1, float x2, float y2, String act, Object ref) { hits.add(new Object[] { x1, y1, x2, y2, act, ref }); }
    private static Object[] hitAt(double x, double y) {
        Object[] f = null;
        for (Object[] h : hits) if (x >= (Float) h[0] && x < (Float) h[2] && y >= (Float) h[1] && y < (Float) h[3]) f = h;
        return f;
    }
    private static boolean over(String act, Object ref) { return act.equals(hoverAct) && (ref == null || ref.equals(hoverRef)); }
    private static void sw(float x, float y, boolean on, Object k, float dt) throws Exception {
        Win.toggle(x, y, anim(k, on, dt, 0.045f));
    }
    private static float pill(float x, float y, String label, String act, Object ref, boolean on) throws Exception {
        float w = Ui.width(label, 0.6f) + 12, h = 13;
        boolean o = over(act, ref);
        Ui.rrect(x, y, x + w, y + h, 3, on ? (o ? 0xFFFFFFFF : ACC) : o ? 0xFF30333B : 0xFF23252B);
        Ui.text(label, x + 6, Win.mid(y + h / 2, 0.6f), on ? INK : o ? 0xFFFFFFFF : 0xB3FFFFFF, 0.6f);
        hit(x, y, x + w, y + h, act, ref);
        return w + 3;
    }
    private static String mmss(float s) { int t = Math.max(0, Math.round(s)); return t / 60 + ":" + String.format("%02d", t % 60); }
    /** "win vs x 2026-12-22 22-55-13": the time is said under it already. */
    private static String title(String t) { t = t.replaceFirst("\\s+\\d{4}-\\d\\d-\\d\\d \\d\\d-\\d\\d-\\d\\d$", ""); return t.isEmpty() || t.equals("Minecraft") ? "Clip" : Character.toUpperCase(t.charAt(0)) + t.substring(1); }
    private static String when(long ms) {
        java.time.LocalDateTime d = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), java.time.ZoneId.systemDefault());
        return d.getDayOfMonth() + " " + d.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH) + "  " + String.format("%02d:%02d", d.getHour(), d.getMinute());
    }

    // ------------------------------------------------------------------ frame
    private static void layout() { Win.layout(); X1 = Win.X1; Y1 = Win.Y1; X2 = Win.X2; Y2 = Win.Y2; }
    public static void background(Object ctx, int mx, int my, float d) { Win.background(ctx, d); }
    public static void render(Object ctx, int mx, int my, float delta) {
        try {
            Ui.frame(ctx);
            HudEditor.hideHud(true);
            Ui.coveredAt = System.currentTimeMillis();
            layout();
            long now = System.currentTimeMillis();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
            lastFrame = now;
            float op = Modules.ease((now - openedAt) / 190f);
            if (closingAt != 0) {
                float c = Math.min(1, (now - closingAt) / 130f);
                op = Math.min(op, 1 - c * c);
                if (c >= 1) { setScreen.invoke(Hud.client(), (Object) null); return; }
            }
            Hud.fillOn(ctx, 0, 0, Hud.width(), Hud.height(), Math.round(0x70 * op) << 24);
            hits.clear();
            float prev = Ui.alpha;
            Ui.alpha = op;
            Ui.push((X1 + X2) / 2, (Y1 + Y2) / 2, 0.97f + 0.03f * op);
            try {
                Win.frame(op);
                Win.head(4, null, hoverAct, dt, ClipsScreen::winHit);
                bar(dt, now);
                grid(dt, mx, my);
                float fx = Win.button("Clip the last " + (seconds >= 60 ? "minute" : seconds + " s"), null, X1 + Win.PAD, "now", hoverAct, dt, ClipsScreen::winHit);
                fx = Win.button("Open the studio", null, fx, "studio", hoverAct, dt, ClipsScreen::winHit) + 5;
                boolean said = note != null && now - noteAt < 5000;
                Win.note(said ? note : !lastMsg.isEmpty() ? lastMsg : clips.size() + (clips.size() == 1 ? " clip" : " clips"), fx, said ? 0xFFFFFFFF : Win.DIM);
            } finally { Ui.pop(); Ui.alpha = prev; }
            Object[] h = hitAt(mx, my);
            hoverAct = h == null ? null : (String) h[4];
            hoverRef = h == null ? null : h[5];
        } catch (Throwable t) { System.out.println("[Orbit] clips draw error: " + t); }
    }

    private static void winHit(float x1, float y1, float x2, float y2, String act) { hit(x1, y1, x2, y2, act, null); }
    /** Where the other screens have their categories: is it recording, and how. */
    private static void bar(float dt, long now) throws Exception {
        float x = X1 + Win.PAD, cy = Y1 + Win.HEAD + 14, r = X2 - Win.PAD;
        boolean rec = "recording".equals(state);
        String st = error != null ? "Orbit isn't open" : rec ? "Recording, " + mmss(buffered) + " kept" : "starting".equals(state) ? "Starting…" : "error".equals(state) ? "Can't record" + (detail.isEmpty() ? "" : ": " + detail) : !enabled ? "Recording is off" : "Waiting for the game";
        r = option("Record", enabled, r, cy, "rec", dt); r = option(Win.cols < 3 ? "Won fights" : "Clip won fights", autoWin, r, cy, "auto", dt);
        String kn = HudEditor.keyName(key); float kw = Math.max(13, Ui.width(kn, 0.58f) + 9), kh = Win.hov("clipkey", over("key", null), dt);
        Ui.rrect(r - kw, cy - 5.5f, r, cy + 6.5f, 2.5f, 0xFF0C0D0F); Ui.rrect(r - kw, cy - 5.5f, r, cy + 5.5f, 2.5f, Win.mix(0xFF33353C, 0xFF484B54, kh)); Win.centre(kn, r - kw / 2, Win.mid(cy, 0.58f), 0xFFFFFFFF, 0.58f); hit(r - kw, cy - 7, r, cy + 7, "key", null); r -= kw + 5;
        if (Win.cols > 2) { r -= Ui.width("Key", 0.6f); Ui.text("Key", r, Win.mid(cy, 0.6f), Win.QUIET, 0.6f); r -= 14; }
        for (int s : new int[] { 60, 30 }) {
            String t = s == 60 ? "1 min" : "30 s"; float w = Ui.width(t, 0.6f) + 10, h = Win.hov("cliplen" + s, over("len", s), dt); boolean on = s == 60 ? seconds >= 60 : seconds == s;
            if (on) Ui.rrect(r - w, cy - 6, r, cy + 6, 3, Win.CHIP); Ui.text(t, r - w + 5, Win.mid(cy, 0.6f), on ? 0xFFFFFFFF : Win.mix(Win.QUIET, 0xFFFFFFFF, h), 0.6f); hit(r - w, cy - 7, r, cy + 7, "len", s); r -= w + 2;
        }
        Ui.rrect(x, cy - 2.2f, x + 4.4f, cy + 2.2f, 2.2f, rec ? 0xFF8FD6AA : 0xFF6B7180);
        if (r - x > 40) Ui.text(Modules.fit(st, r - x - 16, 0.62f), x + 9, Win.mid(cy, 0.62f), 0xFFFFFFFF, 0.62f);
    }
    private static float option(String t, boolean on, float r, float cy, String act, float dt) throws Exception {
        float w = Ui.width(t, 0.6f), h = Win.hov("clipo" + act, over(act, null), dt); sw(r - 18, cy - 5, on, act, dt);
        Ui.text(t, r - 23 - w, Win.mid(cy, 0.6f), Win.mix(Win.SOFT, 0xFFFFFFFF, h), 0.6f); hit(r - 25 - w, cy - 7, r, cy + 7, act, null);
        return r - 37 - w;
    }

    private static void grid(float dt, int mx, int my) throws Exception {
        float gx1 = X1 + Win.PAD, gx2 = X2 - Win.PAD, gy1 = Y1 + Win.HEAD + Win.CHIPS + 1, gy2 = Y2 - Win.FOOT;
        List<ClipRow> l = clips;
        if (!loaded) { Ui.text("Loading…", gx1, gy1 + 6, 0x80FFFFFF, 0.7f); return; }
        if (error != null) { Ui.text(error, gx1, gy1 + 6, 0xB3FFFFFF, 0.7f); return; }
        if (l.isEmpty()) {
            Ui.text("No clips yet", gx1, gy1 + 6, 0xFFFFFFFF, 0.8f);
            Ui.text("Press " + HudEditor.keyName(key) + " in game to save the last " + (seconds >= 60 ? "minute" : seconds + " seconds") + ". Won fights clip themselves.", gx1, gy1 + 20, 0x80FFFFFF, 0.6f);
            return;
        }
        int cols = (gx2 - gx1) > 420 ? 3 : 2;
        float gap = 8, cw = (gx2 - gx1 - gap * (cols - 1)) / cols, th = cw * 9 / 16, ch = th + 26;
        int rows = (l.size() + cols - 1) / cols;
        maxScroll = Math.max(0, rows * (ch + gap) - gap + 6 - (gy2 - gy1));
        scrollTo = Math.max(0, Math.min(maxScroll, scrollTo));
        scroll = Modules.approach(scroll, scrollTo, dt, 0.06f);
        Ui.clip(gx1 - 2, gy1 - 2, gx2 + 2, gy2);
        try {
            for (int i = 0; i < l.size(); i++) {
                ClipRow c = l.get(i);
                float x = gx1 + (i % cols) * (cw + gap), y = gy1 + (i / cols) * (ch + gap) - scroll;
                if (y + ch < gy1 - 4 || y > gy2 + 4) continue;
                boolean hv = mx >= x && mx < x + cw && my >= y && my < y + ch && my >= gy1 && my < gy2;
                float lift = anim("lift:" + c.id, hv, dt, 0.05f);
                float ty = y - 1.5f * lift;
                Ui.rrect(x - 1, ty - 1, x + cw + 1, ty + th + 1, 6, Modules.mix(0x14FFFFFF, 0x40FFFFFF, lift));
                hit(x, ty, x + cw, ty + ch, "card", c.id);   // first: the pills drawn on it are hit later, so they win
                int[] px = thumbPx.get(c.id);
                if (px != null && px.length == TW * TH) Ui.image(Ui.image("clipthumb:" + c.id, TW, TH, px), x, ty, cw, th, 0, 0, TW, TH, TW, TH);
                else Ui.rrect(x, ty, x + cw, ty + th, 5, 0xFF1A1C21);
                // duration + tags
                String d = mmss(c.dur);
                float dw = Ui.width(d, 0.55f) + 8;
                Ui.rrect(x + cw - dw - 4, ty + th - 12, x + cw - 4, ty + th - 4, 3, 0xB3000000);
                Ui.text(d, x + cw - dw, ty + th - 10, 0xFFFFFFFF, 0.55f);
                float tx = x + 4;
                if (!c.tag.isEmpty() && !title(c.title).toLowerCase().startsWith(c.tag.toLowerCase())) { String tg = Character.toUpperCase(c.tag.charAt(0)) + c.tag.substring(1); float w = Ui.width(tg, 0.5f) + 8; Ui.rrect(tx, ty + 4, tx + w, ty + 12, 3, 0xB3000000); Ui.text(tg, tx + 4, ty + 6, 0xFF8FD6AA, 0.5f); tx += w + 3; }
                if (!c.share.isEmpty()) { float w = Ui.width("Link", 0.5f) + 8; Ui.rrect(tx, ty + 4, tx + w, ty + 12, 3, 0xB3000000); Ui.text("Link", tx + 4, ty + 6, 0xFF82BEF0, 0.5f); }
                // hover: the two actions over the picture
                if (lift > 0.02f) {
                    float a = Ui.alpha; Ui.alpha = a * lift;
                    Ui.rrect(x, ty + th - 24, x + cw, ty + th, 0, 0x99000000);
                    String b = busy.get(c.id);
                    String s1 = b != null ? b : c.share.isEmpty() ? "Share link" : "Copy link";
                    float bx = x + 6, by = ty + th - 19;
                    bx += pill(bx, by, s1, "share", c.id, false) + 2;
                    pill(bx, by, "Studio", "open", c.id, false);
                    Ui.alpha = a;
                }
                Ui.text(Modules.fit(title(c.title), cw - 4, 0.62f), x, ty + th + 4, 0xFFF4F5F8, 0.62f);
                Ui.text(when(c.created) + (c.fav ? "  ·  ★" : ""), x, ty + th + 14.5f, Win.QUIET, 0.52f);
            }
        } finally { Ui.unclip(); }
        Win.scrollbar(gy1, gy2, scroll, maxScroll);
    }

    // ------------------------------------------------------------------ input
    private static ClipRow row(Object id) { for (ClipRow c : clips) if (c.id.equals(id)) return c; return null; }
    public static boolean mouseClicked(Object click, boolean doubled) {
        try {
            double x = (Double) clickX.invoke(click), y = (Double) clickY.invoke(click);
            if (closingAt != 0) return true;
            Object[] h = hitAt(x, y);
            if (h == null) { if (x < X1 || x >= X2 || y < Y1 || y >= Y2) requestClose(); return true; }
            String act = (String) h[4];
            Object ref = h[5];
            switch (act) {
                case "close" -> requestClose();
                case String s when s.startsWith("go:") -> Win.go(Integer.parseInt(s.substring(3)));
                case "now" -> async(() -> { try { http("POST", "/api/clipnow", "{}", 3000); say("Clipping the last " + (seconds >= 60 ? "minute" : seconds + " seconds") + "…"); } catch (Throwable t) { say("Open Orbit to record clips"); } });
                case "len" -> { seconds = (Integer) ref; setting("{\"seconds\":" + seconds + "}"); }
                case "key" -> { int i = 0; while (i < KEYS.length && KEYS[i] != key) i++; key = KEYS[(i + 1) % KEYS.length]; setting("{\"key\":" + key + "}"); }
                case "auto" -> { autoWin = !autoWin; setting("{\"autoWin\":" + autoWin + "}"); }
                case "rec" -> { enabled = !enabled; setting("{\"enabled\":" + enabled + "}"); }
                case "studio" -> async(() -> { try { http("POST", "/api/open", "{\"id\":\"\"}", 3000); } catch (Throwable t) { say("Open Orbit first"); } });
                case "open" -> { String id = (String) ref; async(() -> { try { http("POST", "/api/open", "{\"id\":\"" + id + "\"}", 3000); } catch (Throwable t) { say("Open Orbit first"); } }); }
                case "share" -> { ClipRow c = row(ref); if (c != null) share(c); }
                case "card" -> { if (doubled) { String id = (String) ref; async(() -> { try { http("POST", "/api/open", "{\"id\":\"" + id + "\"}", 3000); } catch (Throwable t) { say("Open Orbit first"); } }); } }
                default -> {}
            }
        } catch (Throwable t) { System.out.println("[Orbit] clips click: " + t); }
        return true;
    }
    public static boolean mouseDragged(Object click, double dx, double dy) { return true; }
    public static boolean mouseReleased(Object click) { return true; }
    public static boolean mouseScrolled(double mx, double my, double h, double v) { scrollTo -= (float) v * 30; return true; }
    public static boolean charTyped(Object ch) { return true; }
    public static boolean keyPressed(Object keyInput) {
        try { int k = (Integer) keyCode.invoke(keyInput); if (k == 256 || k == (int) Hud.f("editor", "key", 344)) requestClose(); } catch (Throwable ignored) {}
        return true;
    }
}
