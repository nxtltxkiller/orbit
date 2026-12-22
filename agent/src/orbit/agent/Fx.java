package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Orbit's own versions of the Lunar-style world/screen modules (Right Shift cards): Block Outline, Shiny Pots,
 * Boss Bar / Scoreboard / Titles / Tab editors, tab ping numbers, chat tweaks (timestamps, stacked repeats,
 * click-to-copy, nick hider), Weather Changer, TNT Countdown, Snaplook, Stopwatch, Auto Text hot keys, Hypixel
 * auto-gg, Particle Changer, own nametag in F5 / hide nametags, screenshot to clipboard.
 *
 * Everything called from game code (StutterAgent's ASM hooks) is public static and reads plain static flags that
 * frame() refreshes once per HUD frame from hud.properties, so a module that is off costs one boolean test.
 */
public final class Fx {
    private Fx() {}

    // ------------------------------------------------------------------ flags (refreshed each HUD frame)
    static volatile boolean outline, shiny, tabPing, chatTime, chatStack, chatCopy, nick, autoGg, tnt, particles, ownTag, hideTags, snap, stopwatchOn, autoText, shots;
    static volatile boolean physics, uhc, tips;
    static volatile float tagBg = -1, tagScale = 1;
    static volatile int weather;   // 0 off, 1 clear, 2 rain, 3 thunder
    static final boolean[] hudOn = new boolean[4], hide = new boolean[4];
    static final float[] hudScale = { 1, 1, 1, 1 };
    static final String[] HUD_SEC = { "bossbar", "scoreboard", "titles", "tablist" };
    private static int flagsVersion = -1;

    /** Hud.render, every frame (before its HUD-off early return). */
    static void flags() {
        if (flagsVersion == Hud.version) return;   // settings only change with the layout version
        flagsVersion = Hud.version;
        outline = Hud.b("outline", "on", false);
        System.setProperty("orbit.phone", String.valueOf(Hud.b("phone", "on", Boolean.getBoolean("orbit.test.phone"))));   // the Pocket Phone mod only runs when this says true
        shiny = Hud.b("shinypots", "on", false);
        tabPing = Hud.b("tablist", "ping", false);
        chatTime = Hud.b("chat", "time", false); chatStack = Hud.b("chat", "stack", false); chatCopy = Hud.b("chat", "copy", false);
        nick = Hud.b("nick", "on", false);
        autoGg = Hud.b("autogg", "on", false);
        weather = Hud.b("weather", "on", false) ? (int) Hud.f("weather", "mode", 1) : 0;
        tnt = Hud.b("tnt", "on", false);
        particles = Hud.b("particles", "on", false);
        ownTag = Hud.b("nametag", "own", false); hideTags = Hud.b("nametag", "hide", false);
        snap = Hud.b("snaplook", "on", false);
        stopwatchOn = Hud.b("stopwatch", "on", false);
        autoText = Hud.b("autotext", "on", false);
        again = Hud.b("rematch", "on", false); alert = Hud.b("ready", "on", false); popScale = 0.8f * Hud.f("totem", "pop", 1f);
        shots = Hud.b("shots", "on", false);
        tips = Hud.b("tooltips", "on", false);
        tagBg = Hud.f("nametag", "bg", -1); tagScale = Math.max(0.3f, Math.min(3f, Hud.f("nametag", "scale", 1)));
        physics = Hud.b("itemphysics", "on", false); uhc = Hud.b("uhc", "on", false);
        for (int i = 0; i < 4; i++) {
            hide[i] = i != 3 && Hud.b(HUD_SEC[i], "hide", false);
            hudScale[i] = Math.max(0.3f, Math.min(2f, Hud.f(HUD_SEC[i], "scale", 1f)));
            hudOn[i] = hide[i] || Math.abs(hudScale[i] - 1f) > 0.001f;
        }
    }

    // ------------------------------------------------------------------ reflection (lazy, cached)
    private static Object mc;
    private static Field fPlayer, fWorld, fScreen, fOptions;
    private static Method literal, append, setStyle, withColor, getString, styleColor, styleClick, visit;
    private static Object emptyStyle;
    private static java.lang.reflect.Constructor<?> copyEvent;
    private static ClassLoader cl;
    private static boolean broken;
    private static boolean init() {
        if (mc != null) return true;
        if (broken) return false;
        try {
            Object c = Hud.client();
            if (c == null) return false;
            cl = c.getClass().getClassLoader();
            Class<?> mcc = Hud.c(cl, "class_310"), text = Hud.c(cl, "class_2561"), mut = Hud.c(cl, "class_5250"), style = Hud.c(cl, "class_2583");
            fPlayer = mcc.getField("field_1724"); fWorld = mcc.getField("field_1687"); fScreen = mcc.getField("field_1755"); fOptions = mcc.getField("field_1690");
            literal = text.getMethod("method_43470", String.class); getString = text.getMethod("getString");
            append = mut.getMethod("method_10852", text); setStyle = mut.getMethod("method_10862", style); withColor = mut.getMethod("method_54663", int.class);
            emptyStyle = style.getField("field_24360").get(null);
            styleColor = style.getMethod("method_36139", int.class);
            styleClick = style.getMethod("method_10958", Hud.c(cl, "class_2558"));
            copyEvent = Hud.c(cl, "class_2558$class_10606").getConstructor(String.class);
            visit = Hud.c(cl, "class_5348").getMethod("method_27658", Hud.c(cl, "class_5348$class_5246"), style);
            mc = c;
            return true;
        } catch (Throwable t) { broken = true; System.out.println("[Orbit] Fx off: " + t); return false; }
    }
    private static Object lit(String s, int rgb) throws Exception { Object t = literal.invoke(null, s); return rgb < 0 ? t : withColor.invoke(t, rgb); }
    static String str(Object text) { try { return text == null ? "" : (String) getString.invoke(text); } catch (Throwable t) { return ""; } }
    private static Object player() { try { return init() ? fPlayer.get(mc) : null; } catch (Throwable t) { return null; } }
    private static boolean inGame() { try { return init() && fPlayer.get(mc) != null && fScreen.get(mc) == null; } catch (Throwable t) { return false; } }

    // ------------------------------------------------------------------ Block Outline (WorldRenderer.drawBlockOutline args)
    static final String[] OUTLINE_NAMES = { "White", "Red", "Cyan", "Lime", "Gold", "Purple", "Pink", "Black", "Rainbow" };
    private static final int[] OUTLINE_RGB = { 0xFFFFFF, 0xFF2742, 0x00E5FF, 0x55FF55, 0xFFC857, 0xB061FF, 0xFF6EC7, 0x000000, -1 };
    /** The outline colour (vanilla's when off; the high-contrast black under-pass is left alone). */
    public static int outlineColor(int c) {
        if (!outline || c == 0xFF000000) return c;
        int i = Math.max(0, Math.min(OUTLINE_RGB.length - 1, (int) Hud.f("outline", "color", 0)));
        int a = Math.round(Math.max(0.1f, Math.min(1f, Hud.f("outline", "alpha", 0.8f))) * 255);
        int rgb = OUTLINE_RGB[i] >= 0 ? OUTLINE_RGB[i] : java.awt.Color.HSBtoRGB((System.currentTimeMillis() % 4000) / 4000f, 0.75f, 1f) & 0xFFFFFF;
        return (a << 24) | rgb;
    }
    public static float outlineWidth(float w) { return outline ? w * Math.max(0.5f, Math.min(4f, Hud.f("outline", "width", 1.5f))) : w; }

    // ------------------------------------------------------------------ Shiny Pots (ItemStack.hasGlint result)
    private static final Map<Object, Boolean> potions = new IdentityHashMap<>();
    private static Method itemOf, regId; private static Object itemReg;
    public static boolean glint(Object stack, boolean has) {
        if (has || !shiny || stack == null) return has;
        try {
            if (itemOf == null) {
                ClassLoader l = stack.getClass().getClassLoader();
                itemOf = stack.getClass().getMethod("method_7909");
                itemReg = Class.forName("net.minecraft.class_7923", false, l).getField("field_41178").get(null);
                regId = Class.forName("net.minecraft.class_2378", false, l).getMethod("method_10221", Object.class);
            }
            Object item = itemOf.invoke(stack);
            Boolean p = potions.get(item);
            if (p == null) { String id = String.valueOf(regId.invoke(itemReg, item)); p = id.endsWith(":potion") || id.endsWith("splash_potion") || id.endsWith("lingering_potion"); synchronized (potions) { potions.put(item, p); } }
            return p;
        } catch (Throwable t) { return false; }
    }

    // ------------------------------------------------------------------ Boss Bar / Scoreboard / Titles / Tab list editors
    private static Method getMatrices, mPush, mPop, mTranslate, mScale;
    private static final boolean[] pushed = new boolean[4];
    private static void matrices(Object ctx) throws Exception {
        if (getMatrices != null) return;
        Method get = ctx.getClass().getMethod("method_51448");
        Class<?> m = get.invoke(ctx).getClass();
        mPush = m.getMethod("pushMatrix"); mPop = m.getMethod("popMatrix");
        mTranslate = m.getMethod("translate", float.class, float.class); mScale = m.getMethod("scale", float.class, float.class);
        getMatrices = get;
    }
    /** Start of BossBarHud.render (0), renderScoreboardSidebar (1), renderTitleAndSubtitle (2), PlayerListHud.render (3). False = skip it. */
    public static boolean hudIn(int k, Object ctx) {
        if (!hudOn[k]) return true;
        if (hide[k]) return false;
        try {
            matrices(ctx);
            int W = Hud.width(), H = Hud.height();
            float px = k == 1 ? W : W / 2f, py = k == 0 || k == 3 ? 0 : H / 2f, s = hudScale[k];
            Object m = getMatrices.invoke(ctx);
            mPush.invoke(m); mTranslate.invoke(m, px, py); mScale.invoke(m, s, s); mTranslate.invoke(m, -px, -py);
            pushed[k] = true;
        } catch (Throwable t) { hudOn[k] = false; System.out.println("[Orbit] HUD editor " + HUD_SEC[k] + " off: " + t); }
        return true;
    }
    public static void hudOut(int k, Object ctx) {
        if (!pushed[k]) return;
        pushed[k] = false;
        try { mPop.invoke(getMatrices.invoke(ctx)); } catch (Throwable ignored) {}
    }

    // ------------------------------------------------------------------ tab list: ping as a number
    private static Method latency;
    /** PlayerListHud.renderLatencyIcon(ctx, width, x, y, entry): true = drawn here instead of the bars. */
    public static boolean tabPing(Object ctx, int w, int x, int y, Object entry) {
        if (!tabPing || entry == null) return false;
        try {
            if (latency == null) latency = entry.getClass().getMethod("method_2959");
            int ms = (Integer) latency.invoke(entry);
            String s = String.valueOf(ms);
            int col = ms <= 0 ? 0xFF8A8F98 : ms < 80 ? 0xFF55FF7F : ms < 150 ? 0xFFC8F55A : ms < 250 ? 0xFFFFC857 : 0xFFFF5555;
            matrices(ctx);
            Object m = getMatrices.invoke(ctx);
            float sc = 0.75f, tw = Hud.textWidth(s) * sc;
            mPush.invoke(m); mTranslate.invoke(m, x + w - 1 - tw, y + 1.5f); mScale.invoke(m, sc, sc);
            Hud.textOn(ctx, s, 0, 0, col, true);
            mPop.invoke(m);
            return true;
        } catch (Throwable t) { tabPing = false; System.out.println("[Orbit] tab ping off: " + t); return false; }
    }
    /** Ranked's tab name hook result: the nick hider. */
    public static Object tabName(Object entry, Object name) { return nick ? nickText(name) : name; }

    // ------------------------------------------------------------------ chat (ChatHud.addMessage(Text, sig, indicator) start)
    private static String lastRaw; private static int repeats = 1;
    private static Field messages; private static Method refresh;
    private static long ggAt;
    public static Object chat(Object hud, Object text) {
        if (text == null || !(chatTime || chatStack || chatCopy || nick || autoGg) || !init()) return text;
        try {
            String raw = str(text);
            if (autoGg) autoGg(raw);
            if (nick) text = nickText(text);
            if (chatStack && hud != null) {
                if (raw.equals(lastRaw) && !raw.isBlank()) {
                    if (messages == null) { messages = hud.getClass().getDeclaredField("field_2061"); messages.setAccessible(true); refresh = hud.getClass().getDeclaredMethod("method_44813"); refresh.setAccessible(true); }
                    java.util.List<?> l = (java.util.List<?>) messages.get(hud);
                    if (!l.isEmpty()) { l.remove(0); refresh.invoke(hud); }
                    repeats++;
                    text = append.invoke(append.invoke(literal.invoke(null, ""), text), lit("  x" + repeats, 0x8A8F98));
                } else repeats = 1;
                lastRaw = raw;
            }
            if (chatTime) {
                java.time.LocalTime t = java.time.LocalTime.now();
                String ts = Hud.b("chat", "h24", true) ? String.format("%02d:%02d ", t.getHour(), t.getMinute()) : String.format("%d:%02d ", (t.getHour() + 11) % 12 + 1, t.getMinute());
                text = append.invoke(lit(ts, 0x6B707C), text);
            }
            if (chatCopy) text = setStyle.invoke(append.invoke(literal.invoke(null, ""), text), styleClick.invoke(emptyStyle, copyEvent.newInstance(raw)));
            return text;
        } catch (Throwable t) { chatTime = chatStack = chatCopy = false; System.out.println("[Orbit] chat tweaks off: " + t); return text; }
    }

    // nick hider: your name -> nick.name, keeping every other style in the line
    private static String myName;
    private static String myName() {
        if (myName == null) try { Object s = Refl.method(mc, "method_1548").invoke(mc); myName = (String) Refl.method(s, "method_1676").invoke(s); } catch (Throwable t) { myName = ""; }
        return myName;
    }
    static Object nickText(Object text) {
        if (text == null || !init()) return text;
        try {
            String me = myName(), raw = str(text);
            if (me.isEmpty() || !raw.contains(me)) return text;
            String to = Hud.s("nick", "name", "You");
            Object out = literal.invoke(null, "");
            Class<?> vis = Hud.c(cl, "class_5348$class_5246");
            Object visitor = java.lang.reflect.Proxy.newProxyInstance(cl, new Class<?>[] { vis }, (p, m, a) -> {
                if (!"accept".equals(m.getName())) return m.getName().equals("hashCode") ? 0 : m.getName().equals("equals") ? p == a[0] : null;
                append.invoke(out, setStyle.invoke(literal.invoke(null, ((String) a[1]).replace(me, to)), a[0]));
                return java.util.Optional.empty();
            });
            visit.invoke(text, visitor, emptyStyle);
            return out;
        } catch (Throwable t) { return text; }
    }

    // Hypixel auto-gg: the end-of-game summary lines, once per game, a second later. Only on hypixel.net.
    private static void autoGg(String raw) {
        long now = System.currentTimeMillis();
        if (now - ggAt < 15000 || !hypixel()) return;
        String s = raw.strip();
        if (s.startsWith("1st Killer - ") || s.contains("Reward Summary") || s.startsWith("Winner: ") || s.startsWith("Winning Team: ") || s.contains("- Damage Dealt -") || s.startsWith("1st Place - ")) {
            ggAt = now;
            pending = Hud.s("autogg", "text", "gg"); pendingAt = now + 1000;
        }
    }
    static boolean hypixel() { String s = Fight.ready ? Fight.server().toLowerCase() : ""; return s.contains("hypixel.net") || s.endsWith("hypixel.io"); }
    private static volatile String pending; private static volatile long pendingAt;

    /** Sends a chat line or a /command as the player. */
    static void send(String msg) {
        if (msg == null || msg.isBlank() || !init()) return;
        try {
            Object net = Refl.method(mc, "method_1562").invoke(mc);
            if (net == null) return;
            if (msg.startsWith("/")) Refl.method(net, "method_45730", String.class).invoke(net, msg.substring(1));
            else Refl.method(net, "method_45729", String.class).invoke(net, msg.length() > 256 ? msg.substring(0, 256) : msg);
        } catch (Throwable t) { System.out.println("[Orbit] chat send: " + t); }
    }
    /** A grey Orbit line in your own chat (never sent). */
    static void note(String msg) {
        if (!init()) return;
        try {
            Object hud = Refl.method(Refl.field(mc, "field_1705").get(mc), "method_1743").invoke(Refl.field(mc, "field_1705").get(mc));
            Refl.method(hud, "method_1812", Hud.c(cl, "class_2561")).invoke(hud, append.invoke(lit("Orbit  ", 0xE8EAED), lit(msg, 0x9AA0AA)));
        } catch (Throwable t) { System.out.println("[Orbit] note: " + t); }
    }

    // ------------------------------------------------------------------ outgoing chat (ChatScreen.sendMessage start): .orbit commands
    // Rematch: the last queue command you typed on this server, once more with a key. Only ever your own line, one press = one send.
    private static final java.util.regex.Pattern QUEUE = java.util.regex.Pattern.compile("/(play|queue|q|joinqueue|join|duel|duels|ranked|unranked|match|ffa|practice|rejoin|game)\\s+\\S.*", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static String lastQueue, lastQueueAt = ""; private static long againAt;
    static boolean queue(String msg) { return QUEUE.matcher(msg.trim()).matches(); }
    private static void again() {
        long now = System.currentTimeMillis();
        if (now - againAt < 1500) return;   // a held or doubled key is one queue
        againAt = now;
        if (lastQueue == null || !lastQueueAt.equals(Fight.ready ? Fight.server() : "")) { note("Rematch: type your queue command once here (like /play or /queue), then this key repeats it"); return; }
        send(lastQueue); note("Again: " + lastQueue);
    }
    // Match alert: while you look at another window, a title or a jump to another place means it starts
    private static boolean again, alert; private static float popScale = 0.8f; private static long alertedAt; private static Object alertWorld; private static double alertX, alertZ; private static long handle;
    private static Method focused, attention, posX, posZ; private static Field titleTime;
    private static void alertTick() throws Exception {
        Object me = fPlayer.get(mc), w = fWorld.get(mc);
        if (me == null || w == null) { alertWorld = null; return; }
        if (focused == null) {
            Class<?> glfw = Class.forName("org.lwjgl.glfw.GLFW", false, cl);
            focused = mc.getClass().getMethod("method_1569"); posX = me.getClass().getMethod("method_23317"); posZ = me.getClass().getMethod("method_23321");
            titleTime = Hud.c(cl, "class_329").getDeclaredField("field_2023"); titleTime.setAccessible(true); attention = glfw.getMethod("glfwRequestWindowAttention", long.class);
            Object window = Refl.method(mc, "method_22683").invoke(mc); handle = (Long) Refl.method(window, "method_4490").invoke(window);
        }
        double x = (Double) posX.invoke(me), z = (Double) posZ.invoke(me);
        boolean moved = alertWorld != null && (alertWorld != w || Math.abs(x - alertX) + Math.abs(z - alertZ) > 24), titled = titleTime.getInt(Refl.field(mc, "field_1705").get(mc)) > 0;
        alertWorld = w; alertX = x; alertZ = z;
        long now = System.currentTimeMillis();
        if (!(moved || titled) || now - alertedAt < 8000 || (boolean) focused.invoke(mc) && !Boolean.getBoolean("orbit.test.away")) return;
        alertedAt = now;
        attention.invoke(null, handle);
        Hud.ping();
        System.out.println("[Orbit] match alert: " + (titled ? "a title" : "moved"));
    }
    /** ScreenEffectRenderer: how big the popped totem flies over the screen (Minecraft: 0.8). */
    public static float pop() { return popScale; }

    /** True = it was an Orbit command (handled here, never sent to the server). */
    public static boolean outgoing(String msg) {
        if (msg != null && queue(msg)) { lastQueue = msg.trim(); lastQueueAt = Fight.ready ? Fight.server() : ""; }
        if (msg == null || !msg.startsWith(".orbit")) return false;
        try {
            String[] p = msg.trim().split("\\s+", 3);
            String cmd = p.length > 1 ? p[1].toLowerCase() : "help", arg = p.length > 2 ? p[2] : "";
            switch (cmd) {
                case "text" -> {
                    String[] q = arg.split("\\s+", 2);
                    int n = q.length > 0 && q[0].matches("[1-3]") ? Integer.parseInt(q[0]) : 0;
                    if (n == 0 || q.length < 2) { note("Usage: .orbit text <1-3> <message or /command>"); return true; }
                    Hud.put("autotext" + n, "text", q[1]); Hud.put("autotext", "on", true); Hud.save();
                    note("Auto Text " + n + ": " + q[1] + "  (key " + HudEditor.keyName((int) Hud.f("autotext" + n, "key", AT_KEYS[n - 1])) + ")");
                }
                case "nick" -> { if (arg.isBlank()) { Hud.put("nick", "on", false); note("Nick Hider off"); } else { Hud.put("nick", "name", arg); Hud.put("nick", "on", true); note("Nick Hider: you show as " + arg); } Hud.save(); }
                case "gg" -> { if (!arg.isBlank()) Hud.put("autogg", "text", arg); Hud.put("autogg", "on", true); Hud.save(); note("Auto GG on Hypixel: " + Hud.s("autogg", "text", "gg")); }
                case "restore" -> note(Good.command(arg));
                case "doctor" -> { for (String l : Doctor.report()) note(l); }
                case "stopwatch" -> { swStart = 0; swAcc = 0; note("Stopwatch reset"); }
                default -> note("Commands: .orbit text <1-3> <msg>  ·  .orbit nick <name> (empty = off)  ·  .orbit gg <msg>  ·  .orbit stopwatch  ·  .orbit restore [date]  ·  .orbit doctor");
            }
        } catch (Throwable t) { note("That didn't work: " + t.getMessage()); }
        return true;
    }

    // ------------------------------------------------------------------ keys (Keyboard.onKey, via HudEditor.key): every action
    static final int SNAP_KEY = 293, SW_KEY = 295;   // F4, F6
    static final int[] AT_KEYS = { 0, 0, 0 };
    private static Method keyCode; private static Object perspBefore; private static Method getPersp, setPersp; private static Object[] persps;
    private static long swStart, swAcc, swTapAt;
    static void key(int action, Object keyInput) {
        if (!(snap || stopwatchOn || autoText || shots || again) || keyInput == null || action == 2 || !init()) return;
        try {
            if (keyCode == null) keyCode = keyInput.getClass().getMethod("comp_4795");
            int k = (Integer) keyCode.invoke(keyInput);
            boolean free = fPlayer.get(mc) != null && fScreen.get(mc) == null;
            if (snap && k == (int) Hud.f("snaplook", "key", SNAP_KEY)) {
                Object o = fOptions.get(mc);
                if (getPersp == null) { getPersp = o.getClass().getMethod("method_31044"); setPersp = o.getClass().getMethod("method_31043", Hud.c(cl, "class_5498")); persps = Hud.c(cl, "class_5498").getEnumConstants(); }
                if (action == 1 && free && perspBefore == null) { perspBefore = getPersp.invoke(o); setPersp.invoke(o, persps[2]); }
                else if (action == 0 && perspBefore != null) { setPersp.invoke(o, perspBefore); perspBefore = null; }
                return;
            }
            if (action != 1 || !free) { if (action == 1 && k == 291) shotAt = System.currentTimeMillis(); return; }
            if (k == 291) { shotAt = System.currentTimeMillis(); return; }   // F2: screenshot -> clipboard
            if (stopwatchOn && k == (int) Hud.f("stopwatch", "key", SW_KEY)) {
                long now = System.currentTimeMillis();
                if (now - swTapAt < 350) { swStart = 0; swAcc = 0; }   // double tap: reset
                else if (swStart != 0) { swAcc += now - swStart; swStart = 0; }
                else swStart = now;
                swTapAt = now;
                return;
            }
            if (again && k > 0 && k == (int) Hud.f("rematch", "key", 0)) { again(); return; }
            if (autoText) for (int i = 1; i <= 3; i++) {
                int bound = (int) Hud.f("autotext" + i, "key", AT_KEYS[i - 1]);
                if (bound > 0 && k == bound) { String t = Hud.s("autotext" + i, "text", ""); if (!t.isBlank()) send(t); else note("Auto Text " + i + " is empty: type .orbit text " + i + " <message>"); return; }
            }
        } catch (Throwable t) { System.out.println("[Orbit] Fx key: " + t); }
    }
    /** Stopwatch: m:ss.cc while it runs or paused, null when never started. */
    static String stopwatch() {
        long ms = swAcc + (swStart != 0 ? System.currentTimeMillis() - swStart : 0);
        if (ms == 0 && swStart == 0) return "0:00.00";
        return String.format("%d:%02d.%02d", ms / 60000, ms / 1000 % 60, ms / 10 % 100);
    }
    static boolean stopwatchRunning() { return swStart != 0; }

    // ------------------------------------------------------------------ client tick (Fight.tick): weather, TNT, delayed chat, screenshots
    private static Method setRain, setThunder, entities, fuse, setName, nameVisible;
    private static Class<?> tntClass;
    private static long shotAt;
    static void tick() {
        if (pending != null && System.currentTimeMillis() >= pendingAt) { String p = pending; pending = null; send(p); }
        if (shotAt != 0) shotTick();
        if (alert) try { if (init()) alertTick(); } catch (Throwable t) { alert = false; System.out.println("[Orbit] match alert off: " + t); }
        if (weather == 0 && !tnt && wxWorld == null) return;
        try {
            if (!init()) return;
            Object w = fWorld.get(mc);
            if (w == null) return;
            if (weather != 0) weather(w);
            else if (wxWorld != null) { if (wxWorld == w) { setRain.invoke(w, wxRain); setThunder.invoke(w, wxThunder); } wxWorld = null; }   // switched off: the server's weather again
            if (tnt) {
                if (entities == null) {
                    entities = w.getClass().getMethod("method_18112"); tntClass = Hud.c(cl, "class_1541");
                    fuse = tntClass.getMethod("method_6969");
                    Class<?> ent = Hud.c(cl, "class_1297");
                    setName = ent.getMethod("method_5665", Hud.c(cl, "class_2561")); nameVisible = ent.getMethod("method_5880", boolean.class);
                }
                for (Object e : (Iterable<?>) entities.invoke(w)) {
                    if (!tntClass.isInstance(e)) continue;
                    int f = (Integer) fuse.invoke(e);
                    float k = Math.max(0, Math.min(1, f / 80f));
                    int col = k > 0.5f ? Modules.mix(0xFFFFC857, 0xFF55FF7F, (k - 0.5f) * 2) : Modules.mix(0xFFFF4040, 0xFFFFC857, k * 2);
                    setName.invoke(e, lit(String.format("%.1fs", f / 20f), col & 0xFFFFFF));
                    nameVisible.invoke(e, true);
                }
            }
        } catch (Throwable t) { weather = 0; tnt = false; System.out.println("[Orbit] Fx tick: " + t); }
    }
    private static Object wxWorld; private static float wxRain, wxThunder;   // the weather before ours
    private static void weather(Object w) throws Exception {
        if (setRain == null) { Class<?> wc = Hud.c(cl, "class_1937"); setRain = wc.getMethod("method_8519", float.class); setThunder = wc.getMethod("method_8496", float.class); }
        if (wxWorld != w) { wxRain = (Float) Refl.method(w, "method_8430", float.class).invoke(w, 1f); wxThunder = (Float) Refl.method(w, "method_8478", float.class).invoke(w, 1f); wxWorld = w; }
        setRain.invoke(w, weather == 1 ? 0f : 1f);
        setThunder.invoke(w, weather == 3 ? 1f : 0f);
    }

    // ------------------------------------------------------------------ Screenshot Uploader: F2 -> clipboard (Windows), a toast
    static volatile String toast; static volatile long toastAt;
    private static void shotTick() {
        long now = System.currentTimeMillis();
        if (now - shotAt < 600) return;
        if (!shots) { shotAt = 0; return; }
        java.io.File dir = new java.io.File(Tweaks.gameDir(), "screenshots"), best = null;
        java.io.File[] fs = dir.listFiles((d, n) -> n.endsWith(".png"));
        if (fs != null) for (java.io.File f : fs) if (f.lastModified() >= shotAt - 1500 && (best == null || f.lastModified() > best.lastModified())) best = f;
        if (best == null) { if (now - shotAt > 4000) shotAt = 0; return; }
        shotAt = 0;
        String path = best.getAbsolutePath();   // passed as an env var: no quoting of the path into the script
        Thread th = new Thread(() -> {
            try {
                ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-STA", "-WindowStyle", "Hidden", "-Command",
                        "Add-Type -AssemblyName System.Windows.Forms,System.Drawing; $i=[Drawing.Image]::FromFile($env:ORBIT_SHOT); [Windows.Forms.Clipboard]::SetImage($i); $i.Dispose()").redirectErrorStream(true);
                pb.environment().put("ORBIT_SHOT", path);
                Process p = pb.start();
                p.getInputStream().readAllBytes();
                toast = p.waitFor() == 0 ? "Screenshot copied  ·  paste it anywhere" : "Screenshot saved (clipboard copy failed)";
            } catch (Throwable t) { toast = "Screenshot saved (clipboard copy failed)"; }
            toastAt = System.currentTimeMillis();
        }, "Orbit screenshot copy");
        th.setDaemon(true); th.start();
    }
    static void openShots() {
        try { java.io.File d = new java.io.File(Tweaks.gameDir(), "screenshots"); d.mkdirs(); new ProcessBuilder("explorer.exe", d.getAbsolutePath()).start(); } catch (Throwable t) { System.out.println("[Orbit] open screenshots: " + t); }
    }
    /** Hud.render, in the live path: the toast pill. */
    static void draw(int W, int H) {
        String t = toast;
        if (t == null) return;
        long age = System.currentTimeMillis() - toastAt;
        if (age > 2600) { toast = null; return; }
        try {
            float a = Math.min(1, Math.min(age / 150f, (2600 - age) / 300f));
            float prev = Ui.alpha; Ui.alpha = a;
            float w = Ui.width(t, 0.7f) + 16, x = (W - w) / 2, y = 8 + (1 - a) * -6;
            Ui.rrect(x, y, x + w, y + 14, 7, 0xE00F1013);
            Ui.rrect(x + 6, y + 6, x + 8, y + 8, 1, 0xFF55FF7F);
            Ui.text(t, x + 11, y + 4.6f, 0xFFF4F5F8, 0.7f);
            Ui.alpha = prev;
        } catch (Throwable ignored) {}
    }

    // ------------------------------------------------------------------ Particle Changer (Fight.attack)
    private static Object crit, sharp; private static Method emitter; private static Field pmField;
    private static Class<?> living;
    static void attack(Object player, Object target) {
        if (!particles || target == null || !init()) return;
        try {
            if (emitter == null) {
                living = Hud.c(cl, "class_1309");
                Class<?> pt = Hud.c(cl, "class_2398");
                crit = pt.getField("field_11205").get(null); sharp = pt.getField("field_11208").get(null);
                pmField = Refl.field(mc, "field_1713");
                emitter = pmField.getType().getMethod("method_3061", Hud.c(cl, "class_1297"), Hud.c(cl, "class_2394"));
            }
            if (!living.isInstance(target)) return;
            Object pm = pmField.get(mc);
            int n = Math.max(1, Math.min(5, (int) Hud.f("particles", "mult", 2)));
            boolean isCrit = critNow(player);
            for (int i = 0; i < n; i++) {
                if (isCrit && i > 0) emitter.invoke(pm, target, crit);   // the server already sends one
                if (Hud.b("particles", "sharp", true)) emitter.invoke(pm, target, sharp);
            }
        } catch (Throwable t) { particles = false; System.out.println("[Orbit] particles off: " + t); }
    }
    private static Method onGround, climbing, inWater, sprinting, vehicle; private static Field fall;
    private static boolean critNow(Object p) {
        try {
            if (onGround == null) {
                Class<?> e = Hud.c(cl, "class_1297");
                onGround = e.getMethod("method_24828"); inWater = e.getMethod("method_5799"); sprinting = e.getMethod("method_5624"); vehicle = e.getMethod("method_5765");
                climbing = living.getMethod("method_6101"); fall = e.getField("field_6017");
            }
            return ((Number) fall.get(p)).doubleValue() > 0 && !(Boolean) onGround.invoke(p) && !(Boolean) climbing.invoke(p) && !(Boolean) inWater.invoke(p) && !(Boolean) vehicle.invoke(p) && !(Boolean) sprinting.invoke(p);
        } catch (Throwable t) { return false; }
    }

    // ------------------------------------------------------------------ nametags (PlayerEntityRenderer.updateRenderState end, before Ranked)
    private static Field dispName, labelPos; private static Method height, displayNameOf; private static java.lang.reflect.Constructor<?> vec;
    public static void label(Object player, Object state) {
        if (!(ownTag || hideTags || nick) || player == null || state == null || !init()) return;
        try {
            if (dispName == null) {
                Class<?> rs = Hud.c(cl, "class_10017"), e = Hud.c(cl, "class_1297");
                dispName = rs.getField("field_53337"); labelPos = rs.getField("field_53338");
                height = e.getMethod("method_17682"); displayNameOf = e.getMethod("method_5476");
                vec = Hud.c(cl, "class_243").getConstructor(double.class, double.class, double.class);
            }
            boolean self = player == fPlayer.get(mc);
            if (hideTags && !self) { dispName.set(state, null); return; }
            if (self && ownTag && dispName.get(state) == null) {
                Object o = fOptions.get(mc);
                if (getPersp == null) { getPersp = o.getClass().getMethod("method_31044"); setPersp = o.getClass().getMethod("method_31043", Hud.c(cl, "class_5498")); persps = Hud.c(cl, "class_5498").getEnumConstants(); }
                if (getPersp.invoke(o) != persps[0]) {
                    dispName.set(state, displayNameOf.invoke(player));
                    labelPos.set(state, vec.newInstance(0.0, (double) (Float) height.invoke(player), 0.0));
                }
            }
            if (self && nick && dispName.get(state) != null) dispName.set(state, nickText(dispName.get(state)));
        } catch (Throwable t) { ownTag = hideTags = false; System.out.println("[Orbit] nametag options off: " + t); }
    }

    // ------------------------------------------------------------------ Item Physics / UHC Overlay (ItemEntityRenderer)
    // updateRenderState end: no bob, no spin (age 0, offset -pi/2 make vanilla's bob 0 and its spin a constant), and what
    // render needs remembered per state: {yaw, drop, flat, scale}. render, right after vanilla's spin: lay it down.
    private static final java.util.WeakHashMap<Object, float[]> items = new java.util.WeakHashMap<>();
    private static Field stAge, stOffset, stItem; private static Method stBox, stackOfEntity; private static Field bMinY, bMinZ, bMaxZ;
    private static java.lang.invoke.MethodHandle mTrans, mMul, mScl; private static Object quat; private static Method rotY, rotX;
    private static final Map<Object, Float> uhcScale = new IdentityHashMap<>();
    public static void itemState(Object entity, Object state) {
        if (!(physics || uhc) || entity == null || state == null) return;
        try {
            if (stAge == null) {
                ClassLoader l = state.getClass().getClassLoader();
                Class<?> rs = Class.forName("net.minecraft.class_10017", false, l), is = Class.forName("net.minecraft.class_10039", false, l);
                stAge = rs.getField("field_53328"); stOffset = is.getField("field_53435"); stItem = Class.forName("net.minecraft.class_10428", false, l).getField("field_55310");
                stBox = stItem.getType().getMethod("method_72173");
                Class<?> box = Class.forName("net.minecraft.class_238", false, l);
                bMinY = box.getField("field_1322"); bMinZ = box.getField("field_1321"); bMaxZ = box.getField("field_1324");
                stackOfEntity = entity.getClass().getMethod("method_6983");
            }
            float scale = 1;
            if (uhc) {
                Object stack = stackOfEntity.invoke(entity);
                if (itemOf == null) glint(stack, true);   // never mind the result: sets up itemOf / regId
                if (itemOf == null) { ClassLoader l = stack.getClass().getClassLoader(); itemOf = stack.getClass().getMethod("method_7909"); itemReg = Class.forName("net.minecraft.class_7923", false, l).getField("field_41178").get(null); regId = Class.forName("net.minecraft.class_2378", false, l).getMethod("method_10221", Object.class); }
                Object item = itemOf.invoke(stack);
                Float s = uhcScale.get(item);
                if (s == null) {
                    String id = String.valueOf(regId.invoke(itemReg, item));
                    s = id.endsWith("golden_apple") || id.endsWith(":gold_ingot") || id.endsWith(":gold_nugget") || id.endsWith("player_head") || id.endsWith("golden_carrot") || id.endsWith(":gold_block") ? 1.8f : 1f;
                    uhcScale.put(item, s);
                }
                scale = s;
            }
            float yaw = 0, drop = 0, flat = 0;
            if (physics) {
                yaw = stOffset.getFloat(state) * 57.3f;
                Object b = stBox.invoke(stItem.get(state));
                double minY = bMinY.getDouble(b), depth = bMaxZ.getDouble(b) - bMinZ.getDouble(b);
                flat = depth < 0.2 ? 1 : 0;
                drop = flat == 1 ? (float) (minY - 0.0625 + 0.03) : 0;   // vanilla lifts it by -minY + 1/16; lying flat it sits just above the ground
                stAge.setFloat(state, 0); stOffset.setFloat(state, (float) (-Math.PI / 2));
            }
            if (!physics && scale == 1) { synchronized (items) { items.remove(state); } return; }   // a reused state must not keep an old scale
            synchronized (items) { float[] d = items.get(state); if (d == null) items.put(state, d = new float[4]); d[0] = yaw; d[1] = drop; d[2] = flat; d[3] = scale; }   // render states are reused: no array per item per frame
        } catch (Throwable t) { physics = uhc = false; System.out.println("[Orbit] item physics off: " + t); }
    }
    public static void itemLay(Object state, Object matrices) {
        if (!(physics || uhc) || state == null) return;
        float[] d;
        synchronized (items) { d = items.get(state); }
        if (d == null) return;
        try {
            if (mTrans == null) {
                Class<?> m = matrices.getClass(), q = Class.forName("org.joml.Quaternionf", false, m.getClassLoader());
                var lk = java.lang.invoke.MethodHandles.publicLookup();
                mTrans = lk.unreflect(m.getMethod("method_46416", float.class, float.class, float.class));
                mScl = lk.unreflect(m.getMethod("method_22905", float.class, float.class, float.class));
                mMul = lk.unreflect(m.getMethod("method_22907", Class.forName("org.joml.Quaternionfc", false, m.getClassLoader())));
                quat = q.getConstructor().newInstance(); rotY = q.getMethod("rotationY", float.class); rotX = q.getMethod("rotateX", float.class);
            }
            if (physics) {
                mTrans.invoke(matrices, 0f, d[1], 0f);
                rotY.invoke(quat, (float) Math.toRadians(d[0]));
                if (d[2] == 1) rotX.invoke(quat, (float) (Math.PI / 2));
                mMul.invoke(matrices, quat);
            }
            if (d[3] != 1) mScl.invoke(matrices, d[3], d[3], d[3]);
        } catch (Throwable t) { physics = uhc = false; System.out.println("[Orbit] item physics off: " + t); }
    }

    // ------------------------------------------------------------------ Scrollable Tooltips (DrawContext.drawTooltipImmediately)
    private static long tipAt; private static int tipSize; private static float tipX, tipY; private static boolean tipPushed;
    public static void tipIn(Object ctx, Object list) {
        if (!tips || ctx == null) return;
        try {
            long now = System.currentTimeMillis();
            int size = list instanceof java.util.List<?> l ? l.size() : 0;
            if (now - tipAt > 250 || size != tipSize) { tipX = 0; tipY = 0; }   // a new tooltip starts unscrolled
            tipAt = now; tipSize = size;
            if (tipX == 0 && tipY == 0) return;
            if (getMatrices == null) { getMatrices = ctx.getClass().getMethod("method_51448"); Class<?> m = getMatrices.invoke(ctx).getClass(); mPush = m.getMethod("pushMatrix"); mPop = m.getMethod("popMatrix"); mTranslate = m.getMethod("translate", float.class, float.class); mScale = m.getMethod("scale", float.class, float.class); }
            Object m = getMatrices.invoke(ctx);
            mPush.invoke(m); mTranslate.invoke(m, tipX, tipY);
            tipPushed = true;
        } catch (Throwable t) { tips = false; System.out.println("[Orbit] scrollable tooltips off: " + t); }
    }
    public static void tipOut(Object ctx) {
        if (!tipPushed) return;
        tipPushed = false;
        try { mPop.invoke(getMatrices.invoke(ctx)); } catch (Throwable ignored) {}
    }
    private static Method shiftDown, winHandle; private static Object win;
    /** Mouse wheel (Pets.scroll): true = it scrolled a tooltip shown right now. Shift scrolls sideways. */
    static boolean tipScroll(double v) {
        if (!tips || System.currentTimeMillis() - tipAt > 120) return false;
        boolean shift = false;
        try {
            if (shiftDown == null) { shiftDown = Class.forName("org.lwjgl.glfw.GLFW", false, cl).getMethod("glfwGetKey", long.class, int.class); win = Refl.method(mc, "method_22683").invoke(mc); winHandle = Refl.method(win, "method_4490"); }
            long h = (Long) winHandle.invoke(win);
            shift = (Integer) shiftDown.invoke(null, h, 340) == 1 || (Integer) shiftDown.invoke(null, h, 344) == 1;
        } catch (Throwable ignored) {}
        if (shift) tipX += (float) v * 12; else tipY += (float) v * 12;
        return true;
    }

    // ------------------------------------------------------------------ nametag background / size (the label command's constants)
    public static float tagBg(float vanilla) { return tagBg < 0 ? vanilla : tagBg; }
    public static float tagScale(float s) { return s * tagScale; }

    // ------------------------------------------------------------------ one-off game settings (Right Shift cards)
    private static Object debugList; private static Method dbgToggle, dbgOn; private static Object hitboxId, chunkId;
    private static boolean debugInit() {
        if (debugList != null) return true;
        try {
            if (!init()) return false;
            debugList = Refl.field(mc, "field_61504").get(mc);
            Class<?> ids = Hud.c(cl, "class_11631"), id = Hud.c(cl, "class_2960");
            hitboxId = ids.getField("field_61581").get(null); chunkId = ids.getField("field_61582").get(null);
            dbgToggle = debugList.getClass().getMethod("method_72775", id); dbgOn = debugList.getClass().getMethod("method_72772", id);
            return true;
        } catch (Throwable t) { System.out.println("[Orbit] debug toggles: " + t); return false; }
    }
    // Who gets a hitbox while F3+B is on: 0 everyone (Minecraft), 1 living things, 2 players (default: the fights you
    // care about, and armour stands, item frames and dropped items stop costing frames: ~20% in a busy base).
    static final String[] HB_MODES = { "All", "Living", "Players" };
    private static Class<?> livingC, playerC;
    private static long hbAt = Long.MIN_VALUE / 2; private static int hbMode = 2;
    public static boolean hitboxFor(Object e) {
        try {
            long now = System.nanoTime();   // the mode is read 4x a second, not per entity per frame
            if (now - hbAt > 250_000_000L) { hbAt = now; hbMode = (int) Hud.f("hitbox", "mode", 2); }
            int m = hbMode;
            if (m <= 0 || e == null) return true;
            if (playerC == null) {
                ClassLoader l = e.getClass().getClassLoader();
                livingC = Class.forName("net.minecraft.class_1309", false, l); playerC = Class.forName("net.minecraft.class_1657", false, l);
            }
            return (m == 1 ? livingC : playerC).isInstance(e);
        } catch (Throwable t) { return true; }
    }
    static boolean hitboxes() { try { return debugInit() && (Boolean) dbgOn.invoke(debugList, hitboxId); } catch (Throwable t) { return false; } }
    static void toggleHitboxes() { try { if (debugInit()) dbgToggle.invoke(debugList, hitboxId); } catch (Throwable t) { System.out.println("[Orbit] hitboxes: " + t); } }
    static boolean chunks() { try { return debugInit() && (Boolean) dbgOn.invoke(debugList, chunkId); } catch (Throwable t) { return false; } }
    static void toggleChunks() { try { if (debugInit()) dbgToggle.invoke(debugList, chunkId); } catch (Throwable t) { System.out.println("[Orbit] chunk borders: " + t); } }

    // Integer options written straight into the option (past the slider's range for FOV), then saved.
    private static Object intOption(String getter) throws Exception { Object o = fOptions.get(mc); return Refl.method(o, getter).invoke(o); }
    static int optInt(String getter, int def) { try { if (!init()) return def; Object op = intOption(getter); return (Integer) Refl.method(op, "method_41753").invoke(op); } catch (Throwable t) { return def; } }
    static void setOptInt(String getter, int v) {
        try {
            if (!init()) return;
            Object op = intOption(getter);
            Field val = op.getClass().getDeclaredField("field_37868"); val.setAccessible(true);
            val.set(op, v);
            if (getter.equals(FOV)) { Hud.put("fov", "want", v > 110 ? v : -1); Hud.save(); }   // options.txt cannot hold more than 110: put back at start (Hud.toggles)
            Object o = fOptions.get(mc); Refl.method(o, "method_1640").invoke(o);   // options.txt
        } catch (Throwable t) { System.out.println("[Orbit] option " + getter + ": " + t); }
    }
    static final String FOV = "method_41808", BLUR = "method_57702";
}
