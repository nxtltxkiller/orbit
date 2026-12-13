package orbit.agent;

import java.io.ByteArrayInputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The party lineup on the title, multiplayer and world-select screens, like the launcher's: each member as a flat
 * front-view player from their skin, a dark pill name tag over the head (crown for the leader, red tier chip when
 * their tier is known, mute icon when muted) and a thin red underline under the name while they talk.
 *
 * The launcher writes the party to config/orbit/party.json (atomically). A daemon thread checks its mtime every
 * 500 ms while one of these screens is showing; an `updated` older than 60 s, a missing or broken file, or a party of
 * just you draws nothing. StutterAgent calls render() at the end of Screen.render. party.on=false in hud.properties
 * turns it off. Minecraft classes go through reflection with 1.21.11 intermediary names; any failure switches the
 * lineup off and the game carries on.
 */
public final class Party {
    private Party() {}

    record Member(String name, String uuid, String skin, boolean slim, boolean leader, boolean me, boolean muted, boolean speaking, String tier) {}
    private record Snap(List<Member> members, long updated, String header) {}
    private record Skin(Object id, boolean legacy) {}

    private static final Path FILE = Path.of("config", "orbit", "party.json");
    private static final int RED = 0xFFE8EAED;
    private static volatile Snap snap;          // null: no party
    private static volatile long drawnAt;       // last frame one of the screens showed; the poller idles otherwise
    private static volatile boolean off;
    private static boolean ready;
    private static Class<?> title, multi, world;
    private static MethodHandle hW, hH;
    private static Method ident, readImage, imgW, imgH, imgArgb;
    private static Skin steve, alex;

    // ------------------------------------------------------------------ drawing (render thread)
    /** End of Screen.render(ctx, mx, my, delta). */
    public static void render(Object screen, Object ctx) {
        Warm.menu(screen);
        DeathScene.render(screen, ctx);
        if (off || screen == null || ctx == null) return;
        try {
            if (!ready) init(screen.getClass().getClassLoader());
            int kind = title.isInstance(screen) ? 0 : multi.isInstance(screen) ? 1 : world.isInstance(screen) ? 2 : -1;
            if (kind < 0) return;
            long now = System.currentTimeMillis();
            drawnAt = now;
            testScreens(screen, now);
            Snap s = snap;
            if (s == null || now - s.updated > 60_000) return;
            if (!Hud.ensure(ctx) || !Hud.b("party", "on", true)) return;
            Ui.frame(ctx);
            int w = (int) hW.invokeExact(ctx), h = (int) hH.invokeExact(ctx);
            if (s != laidFor || w != laidW || h != laidH || kind != laidKind || Ui.scale() != laidGs) layout(s, w, h, kind);
            if (p <= 0) return;
            Ui.rrect(hx, hy + 1.5f, hx + 4, hy + 5.5f, 1, RED);
            Ui.text(s.header, hx + 7, hy, 0xE6FFFFFF, ts);
            List<Member> ms = s.members;
            for (int i = 0; i < ms.size(); i++) figure(ms.get(i), i);
        } catch (Throwable t) {
            off = true;
            System.out.println("[Orbit] party lineup off: " + t);
        }
    }

    // Layout, cached per party snapshot and screen size: each figure's centre x and feet y, one pixel size p (GUI units
    // per skin pixel, snapped so skin pixels land on whole screen pixels), the tag text scale and the names cut to fit.
    private static Snap laidFor;
    private static int laidW, laidH, laidKind;
    private static float laidGs, p, ts, tagMax, hx, hy;
    private static float[] fx = new float[5], feet = new float[5];
    private static final String[] cut = new String[5];

    private static void layout(Snap s, int w, int h, int kind) throws Exception {
        laidFor = s; laidW = w; laidH = h; laidKind = kind; laidGs = Ui.scale();
        int n = s.members.size(), left = (n + 1) / 2, right = n - left;
        // The middle column holds the screen's own buttons and lists; the lineup takes the sides.
        float centre = kind == 0 ? 256 : 330, top = kind == 0 ? 6 : 34, bottom = kind == 0 ? h - 13 : h - 4;
        float side = (w - centre) / 2 - 8, gs = laidGs;
        ts = Math.max(0.62f, Math.min(0.9f, h / 390f));
        float tagH = 9 * ts + 3.5f, pMax = Math.min(3.5f, h * 0.2f / 32);
        p = 0;
        if (side < 28) return;
        float slot = side / left;
        if (slot >= 48) {   // a row on each side, feet on the bottom line
            slot = Math.min(slot, 90);
            p = snapP(Math.min((slot - 12) / 16, pMax), gs);
            tagMax = slot - 4;
            float lx = 8 + (side - left * slot) / 2, rx = w - 8 - side + (side - right * slot) / 2;
            for (int i = 0; i < n; i++) {
                fx[i] = i < left ? lx + slot * (i + 0.5f) : rx + slot * (i - left + 0.5f);
                feet[i] = bottom - 2;
            }
            hx = lx + slot / 2 - 8 * p;
            hy = bottom - 2 - 32 * p - 2 - tagH - 12;
        } else {            // narrow: a column on each side
            float colTop = top + 12, cell = (bottom - colTop) / left;
            p = snapP(Math.min(Math.min((cell - tagH - 8) / 32, (side - 4) / 16), pMax), gs);
            tagMax = side;
            for (int i = 0; i < n; i++) {
                boolean l = i < left;
                fx[i] = l ? 8 + side / 2 : w - 8 - side / 2;
                feet[i] = colTop + cell * ((l ? i : i - left) + 1) - 4;
            }
            hx = 10; hy = feet[0] - 32 * p - 2 - tagH - 11;   // just over the first tag: clear of top-corner buttons and overlays
        }
        if (p < 0.75f) { p = 0; return; }
        for (int i = 0; i < n; i++) {
            Member m = s.members.get(i);
            float room = tagMax - 6 - (m.leader ? crownW() + 2 : 0) - (m.tier != null ? chipW(m.tier) + 3 : 0) - (m.muted ? muteW() + 3 : 0);
            String name = m.name;
            while (name.length() > 2 && Ui.width(name, ts) > room) name = name.substring(0, name.length() - 2) + "…";
            cut[i] = name;
        }
    }
    private static float snapP(float want, float gs) { return Math.max(1, Math.round(want * gs)) / gs; }
    private static float px(float v) { float gs = laidGs; return Math.round(v * gs) / gs; }
    private static float unit() { return (9 * ts) / 7; }   // icon unit: icons are about 5.5 units wide, as tall as the text
    private static float crownW() { return 5.5f * unit(); }
    private static float muteW() { return 5.6f * unit(); }
    private static float chipW(String tier) throws Exception { return Ui.width(tier, ts * 0.8f) + 4; }

    private static void figure(Member m, int i) throws Exception {
        float cx = fx[i], fy = feet[i];
        float ox = px(cx - 8 * p), oy = px(fy - 32 * p);
        Skin sk = skin(m);
        Object id = sk.id;
        boolean lg = sk.legacy;
        int th = lg ? 32 : 64, aw = m.slim ? 3 : 4;
        Ui.rrect(cx - 6 * p, fy - 0.8f * p, cx + 6 * p, fy + 0.8f * p, p, 0x38000000);   // contact shadow
        // base layer (front faces): legs, body, arms, head
        part(id, ox, oy, 4, 20, 4, 12, 4, 20, th);
        part(id, ox, oy, 8, 20, 4, 12, lg ? 4 : 20, lg ? 20 : 52, th);
        part(id, ox, oy, 4, 8, 8, 12, 20, 20, th);
        part(id, ox, oy, 4 - aw, 8, aw, 12, 44, 20, th);
        part(id, ox, oy, 12, 8, aw, 12, lg ? 44 : 36, lg ? 20 : 52, th);
        part(id, ox, oy, 4, 0, 8, 8, 8, 8, th);
        if (!lg) {   // second layer: pants, jacket, sleeves, hat (a touch bigger, as in game)
            part(id, ox, oy, 4, 20, 4, 12, 4, 36, th);
            part(id, ox, oy, 8, 20, 4, 12, 4, 52, th);
            part(id, ox, oy, 4, 8, 8, 12, 20, 36, th);
            part(id, ox, oy, 4 - aw, 8, aw, 12, 44, 36, th);
            part(id, ox, oy, 12, 8, aw, 12, 52, 52, th);
            float g = Math.round(0.5f * p * laidGs) / laidGs;
            Ui.image(id, ox + 4 * p - g, oy - g, 8 * p + 2 * g, 8 * p + 2 * g, 40, 8, 8, 8, 64, th);
        }
        // name tag: [crown] name [tier] [mute], centred over the head
        float tagH = 9 * ts + 3.5f, u = unit();
        float nameW = Ui.width(cut[i], ts), cw = m.tier != null ? chipW(m.tier) : 0;
        float w = 6 + (m.leader ? crownW() + 2 : 0) + nameW + (m.tier != null ? cw + 3 : 0) + (m.muted ? muteW() + 3 : 0);
        float x1 = cx - w / 2, y2 = oy - 2, y1 = y2 - tagH, x = x1 + 3, ty = y1 + 2;
        Ui.rrect(x1, y1, x1 + w, y2, tagH / 2, 0x80000000);
        if (m.leader) {   // crown: a zigzag outline
            float by = ty + 6.2f * ts, cy0 = ty + 1.2f * ts;
            Ui.line(x, by, x + 5.5f * u, by, 0.8f, RED);
            Ui.line(x, by, x, cy0 + u, 0.8f, RED);
            Ui.line(x, cy0 + u, x + 1.5f * u, cy0 + 2.4f * u, 0.8f, RED);
            Ui.line(x + 1.5f * u, cy0 + 2.4f * u, x + 2.75f * u, cy0, 0.8f, RED);
            Ui.line(x + 2.75f * u, cy0, x + 4 * u, cy0 + 2.4f * u, 0.8f, RED);
            Ui.line(x + 4 * u, cy0 + 2.4f * u, x + 5.5f * u, cy0 + u, 0.8f, RED);
            Ui.line(x + 5.5f * u, cy0 + u, x + 5.5f * u, by, 0.8f, RED);
            x += crownW() + 2;
        }
        Ui.text(cut[i], x, ty, 0xFFFFFFFF, ts);
        if (m.speaking) Ui.rrect(x, y2 - 1.4f, x + nameW, y2 - 0.6f, 0, RED);
        x += nameW;
        if (m.tier != null) {
            x += 3;
            Ui.rrect(x, y1 + 1.5f, x + cw, y2 - 1.5f, 2, RED);
            Ui.text(m.tier, x + 2, y1 + (tagH - 7 * ts * 0.8f) / 2 - 0.2f, 0xFFFFFFFF, ts * 0.8f);
            x += cw;
        }
        if (m.muted) {    // speaker with a red slash
            x += 3;
            float y = ty;
            Ui.rrect(x, y + 2 * u, x + 1.6f * u, y + 4 * u, 0, 0xE6FFFFFF);
            Ui.line(x + 1.6f * u, y + 2 * u, x + 3.4f * u, y + 0.6f * u, 0.8f, 0xE6FFFFFF);
            Ui.line(x + 3.4f * u, y + 0.6f * u, x + 3.4f * u, y + 5.4f * u, 0.8f, 0xE6FFFFFF);
            Ui.line(x + 3.4f * u, y + 5.4f * u, x + 1.6f * u, y + 4 * u, 0.8f, 0xE6FFFFFF);
            Ui.line(x + 0.2f * u, y + 0.4f * u, x + 5.4f * u, y + 5.8f * u, 0.9f, RED);
        }
    }
    /** One skin face: skin pixels (dx, dy, w x h) of the figure from texture pixels (u, v). */
    private static void part(Object id, float ox, float oy, int dx, int dy, int w, int h, int u, int v, int th) throws Exception {
        Ui.image(id, ox + dx * p, oy + dy * p, w * p, h * p, u, v, w, h, 64, th);
    }

    /** For the Orbit title menu (which draws the party itself): the current party, you included, or empty. Keeps the
     *  poller awake like a lineup screen would. */
    static List<Member> members(ClassLoader cl) {
        if (off) return List.of();
        try {
            if (!ready) init(cl);
            drawnAt = System.currentTimeMillis();
            Snap s = snap;
            return s == null || drawnAt - s.updated > 60_000 ? List.of() : s.members;
        } catch (Throwable t) { return List.of(); }
    }
    /** A member's face (base + hat layer), s GUI units square. */
    static void head(Member m, float x, float y, float s) throws Exception {
        Skin sk = skin(m);
        Ui.image(sk.id, x, y, s, s, 8, 8, 8, 8, 64, sk.legacy ? 32 : 64);
        if (!sk.legacy) Ui.image(sk.id, x, y, s, s, 40, 8, 8, 8, 64, 64);
    }

    // ------------------------------------------------------------------ skins
    // Downloaded off-thread from textures.minecraft.net only, decoded with Minecraft's NativeImage there, and turned
    // into a texture on the render thread (Ui.image). Steve / Alex stand in until then, and for good if it fails
    // (retried after 30 s).
    // Made on first use, not in the static initialiser: a failing static init would throw out of every Screen.render.
    private static HttpClient http;
    private static final Map<String, Skin> skins = new HashMap<>();                    // render thread: url -> texture
    private static final Map<String, int[]> decoded = new ConcurrentHashMap<>();       // url -> 64 x h ARGB, waiting for the render thread
    private static final Map<String, Long> asked = new ConcurrentHashMap<>();          // url -> when asked (Long.MAX_VALUE: never again)

    private static Skin skin(Member m) throws Exception {
        String url = m.skin;
        Skin fallback = m.slim ? alex : steve;
        if (url.isEmpty()) return fallback;
        Skin s = skins.get(url);
        if (s != null) return s;
        int[] px = decoded.remove(url);
        if (px != null) {
            int h = px.length / 64;
            s = new Skin(Ui.image("party-skin:" + url, 64, h, px), h == 32);
            skins.put(url, s);
            return s;
        }
        request(url);
        return fallback;
    }

    private static void request(String url) {
        long now = System.currentTimeMillis();
        Long at = asked.get(url);
        if (at != null && (at == Long.MAX_VALUE || now - at < 30_000)) return;
        URI uri;
        try { uri = URI.create(url); } catch (IllegalArgumentException e) { asked.put(url, Long.MAX_VALUE); return; }
        if (!"textures.minecraft.net".equals(uri.getHost()) || !("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))) { asked.put(url, Long.MAX_VALUE); return; }
        asked.put(url, now);
        if (http == null) {
            try { http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build(); }
            catch (Throwable t) { System.out.println("[Orbit] party skins off: " + t); asked.put(url, Long.MAX_VALUE); return; }
        }
        HttpRequest req = HttpRequest.newBuilder(uri).header("User-Agent", "Orbit").timeout(Duration.ofSeconds(5)).build();
        http.sendAsync(req, HttpResponse.BodyHandlers.ofByteArray()).thenAccept(r -> {
            if (r.statusCode() != 200 || r.body().length > 256 * 1024) return;
            try {
                Object img = readImage.invoke(null, new ByteArrayInputStream(r.body()));
                try {
                    int w = (Integer) imgW.invoke(img), h = (Integer) imgH.invoke(img);
                    if (w != 64 || (h != 64 && h != 32)) { asked.put(url, Long.MAX_VALUE); return; }
                    int[] a = new int[w * h];
                    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) a[y * w + x] = (Integer) imgArgb.invoke(img, x, y);
                    decoded.put(url, a);
                    asked.put(url, Long.MAX_VALUE);
                } finally { ((AutoCloseable) img).close(); }
            } catch (Throwable t) { System.out.println("[Orbit] party skin not loaded: " + t); }
        }).exceptionally(t -> null);
    }

    // ------------------------------------------------------------------ party.json (poller thread)
    private static final Pattern UPDATED = Pattern.compile("\"updated\"\\s*:\\s*(\\d+)");
    private static final Pattern OBJ = Pattern.compile("\\{[^{}]*\\}");
    private static final Pattern FIELD = Pattern.compile("\"(\\w+)\"\\s*:\\s*(?:\"((?:\\\\.|[^\"\\\\])*)\"|(true|false|null|-?[0-9.eE+-]+))");

    private static void poll() {
        long stamp = Long.MIN_VALUE, updated = 0;
        List<Member> raw = List.of();
        while (true) {
            try {
                Thread.sleep(500);
                if (System.currentTimeMillis() - drawnAt > 3000) continue;
                long m = Files.exists(FILE) ? Files.getLastModifiedTime(FILE).toMillis() : -1;
                if (m != stamp) {
                    stamp = m; raw = List.of(); updated = 0;
                    try {
                        if (m >= 0 && Files.size(FILE) <= 65_536) {
                            String s = Files.readString(FILE);
                            Matcher u = UPDATED.matcher(s);
                            if (u.find()) updated = Long.parseLong(u.group(1));
                            raw = parse(s);
                        }
                    } catch (Exception e) { raw = List.of(); }   // half-written or broken: no party until it changes
                }
                List<Member> ms = withTiers(raw);
                Snap cur = snap;
                if (ms.size() < 2) snap = null;
                else if (cur == null || cur.updated != updated || !cur.members.equals(ms)) snap = new Snap(ms, updated, "PARTY  ·  " + ms.size());
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                snap = null;
            }
        }
    }

    /** The members, at most 5 with you, ordered for the lineup: you in the middle, the others either side. */
    static List<Member> parse(String s) {
        int at = s.indexOf("\"members\"");
        int open = at < 0 ? -1 : s.indexOf('[', at);
        if (open < 0) return List.of();
        List<Member> others = new ArrayList<>();
        Member me = null;
        Matcher o = OBJ.matcher(s);
        o.region(open, s.length());
        int prev = open;
        while (o.find()) {
            int close = s.indexOf(']', prev);
            if (close >= 0 && close < o.start()) break;   // past the members array
            prev = o.end();
            Map<String, String> f = new HashMap<>();
            Matcher m = FIELD.matcher(o.group());
            while (m.find()) f.put(m.group(1), m.group(2) != null ? unescape(m.group(2)) : m.group(3));
            String name = clean(f.getOrDefault("name", ""));
            if (name.isEmpty()) continue;
            Member mm = new Member(name, f.getOrDefault("uuid", ""), f.getOrDefault("skin", "").trim(), "true".equals(f.get("slim")),
                    "true".equals(f.get("leader")), "true".equals(f.get("me")), "true".equals(f.get("muted")), "true".equals(f.get("speaking")), null);
            if (mm.me && me == null) me = mm; else if (others.size() < 5) others.add(mm);
        }
        List<Member> out = new ArrayList<>(others.subList(0, Math.min(others.size(), me != null ? 4 : 5)));
        if (me != null) out.add(out.size() / 2, me);
        return out;
    }
    private static String clean(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < 24; i++) { char c = s.charAt(i); if (c >= ' ' && c != 0x7F && c != '§') b.append(c); }
        return b.toString().trim();
    }
    private static String unescape(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) { b.append(c); continue; }
            char e = s.charAt(++i);
            switch (e) {
                case 'n' -> b.append('\n'); case 't' -> b.append('\t'); case 'r' -> b.append('\r'); case 'b' -> b.append('\b'); case 'f' -> b.append('\f');
                case 'u' -> { if (i + 4 < s.length()) { try { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); } catch (NumberFormatException x) { } i += 4; } }
                default -> b.append(e);
            }
        }
        return b.toString();
    }
    /** Tiers: yours from your Orbit SR, the others' from the SR they publish on the Orbit relay (no lookups). */
    private static List<Member> withTiers(List<Member> raw) {
        List<Member> out = new ArrayList<>(raw.size());
        for (Member m : raw) {
            String tier = null;
            try {
                int sr = -1;
                if (m.me) sr = Ranked.sr();
                else { UUID u = uuid(m.uuid); Integer k = u == null ? null : Ranked.known.get(u); if (k != null) sr = k; }
                if (Ranked.tierIndex(sr) >= 0) tier = Ranked.tierOf(sr);
            } catch (Throwable ignored) {}
            out.add(new Member(m.name, m.uuid, m.skin, m.slim, m.leader, m.me, m.muted, m.speaking, tier));
        }
        return out;
    }
    private static UUID uuid(String s) {
        String h = s.replace("-", "");
        if (!h.matches("[0-9a-fA-F]{32}")) return null;
        return UUID.fromString(h.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5"));
    }

    // ------------------------------------------------------------------ setup
    private static synchronized void init(ClassLoader cl) throws Exception {
        if (ready) return;
        title = Class.forName("net.minecraft.class_442", false, cl);   // TitleScreen
        multi = Class.forName("net.minecraft.class_500", false, cl);   // MultiplayerScreen
        world = Class.forName("net.minecraft.class_526", false, cl);   // SelectWorldScreen
        Class<?> dc = Class.forName("net.minecraft.class_332", false, cl), img = Class.forName("net.minecraft.class_1011", false, cl);
        MethodHandles.Lookup l = MethodHandles.lookup();
        MethodType t = MethodType.methodType(int.class, Object.class);
        hW = l.unreflect(dc.getMethod("method_51421")).asType(t);
        hH = l.unreflect(dc.getMethod("method_51443")).asType(t);
        Class<?> id = Class.forName("net.minecraft.class_2960", false, cl);
        ident = id.getMethod("method_60655", String.class, String.class);
        steve = new Skin(ident.invoke(null, "minecraft", "textures/entity/player/wide/steve.png"), false);
        alex = new Skin(ident.invoke(null, "minecraft", "textures/entity/player/slim/alex.png"), false);
        readImage = img.getMethod("method_4309", java.io.InputStream.class);   // NativeImage.read
        imgW = img.getMethod("method_4307"); imgH = img.getMethod("method_4323"); imgArgb = img.getMethod("method_61940", int.class, int.class);
        Thread th = new Thread(Party::poll, "Orbit party");
        th.setDaemon(true);
        th.start();
        ready = true;
        System.out.println("[Orbit] party lineup ready");
    }

    // ------------------------------------------------------------------ test only
    // -Dorbit.test.partyshot=<secs>: that long after the title screen first shows, saves a screenshot of the title screen, then
    // opens the multiplayer and world screens and saves one of each (instance screenshots folder).
    private static final long SHOT_MS = Long.getLong("orbit.test.partyshot", -1) * 1000;
    private static long shotAt;
    private static int shotStep;
    private static volatile boolean shotDue;
    private static void testScreens(Object screen, long now) throws Exception {
        if (SHOT_MS < 0 || shotStep > 2 || shotDue) return;
        if (shotAt == 0) { shotAt = now + SHOT_MS; return; }
        Class<?> want = shotStep == 0 ? title : shotStep == 1 ? multi : world;
        if (!want.isInstance(screen)) {
            Object mc = Hud.client();
            Class<?> sc = Class.forName("net.minecraft.class_437", false, screen.getClass().getClassLoader());
            Refl.method(mc, "method_1507", sc).invoke(mc, want.getConstructor(sc).newInstance(screen));
            shotAt = now + 3000;
            return;
        }
        if (now >= shotAt) shotDue = true;
    }
    /** Meter.frame (the frame flip): takes the screenshot asked for above. */
    static void testShot() {
        if (SHOT_MS < 0 || !shotDue) return;
        shotDue = false;
        shotStep++;
        try {
            Object mc = Hud.client();
            Object fb = Refl.method(mc, "method_1522").invoke(mc);
            java.io.File dir = (java.io.File) Refl.field(mc, "field_1697").get(mc);
            Class<?> rec = Class.forName("net.minecraft.class_318", false, mc.getClass().getClassLoader());
            java.util.function.Consumer<Object> done = x -> System.out.println("[Orbit] party test shot saved");
            rec.getMethod("method_1659", java.io.File.class, Class.forName("net.minecraft.class_276", false, mc.getClass().getClassLoader()), java.util.function.Consumer.class).invoke(null, dir, fb, done);
        } catch (Throwable t) { System.out.println("[Orbit] party test shot failed: " + t); }
    }
}
