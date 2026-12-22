package orbit.agent;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Orbit Wardrobe: one glass panel in the same kit as the Right Shift module browser and Waypoints. Categories on the
 * left (icon, name, count, white pill on the one you're in), your player live in the middle on a soft spotlight (drag
 * to spin), the category's options as a segmented control under it, and a grid of item cards on the right (tinted
 * tile + glyph, name, Equipped chip). Search looks through every category. Opened from the Right Shift menu.
 * Everything it changes is the Clothes setting (cos.* in hud.properties), sent to every Orbit player at once.
 */
public final class Wardrobe {
    private Wardrobe() {}

    private static boolean ready, broken;
    private static Constructor<?> make;
    private static Method setScreen, literal, clickX, clickY, clickButton, keyCode, codepoint, drawEntity, rootLayer;
    private static Field player;
    private static final String[] TABS = { "Pets", "Hats", "Wings", "Auras", "Hands", "Emotes", "Capes", "Back", "Effects", "Trapper", "Winter" };
    private static final int[] ORDER = { 0, 6, 10, 1, 7, 2, 3, 4, 8, 5, 9 };   // the order tabs are listed in
    static int tab;
    static float spinYaw = 25, spinTilt = 8, lastDragX, lastDragY;   // the preview's turn (degrees, any amount) and tilt
    private static double dragStart = Double.NaN;
    private static long lastTouch;
    private static Method stateOf, addEntity, getHeight;
    private static Class<?> quat, vec3;
    private static java.lang.reflect.Field fBodyYaw, fHeadYaw, fPitch;

    /** Opens the wardrobe (from the Right Shift menu or the title screen). */
    static void open() {
        try {
            Object mc = Hud.client();
            if (!ready) init(mc.getClass().getClassLoader());
            scroll = scrollTo = 0; query = ""; closingAt = 0; lastFrame = 0;
            wornTab = -1; openedAt = catAt = System.currentTimeMillis();
            // test only: -Dorbit.test.tab=<n> opens that tab, -Dorbit.test.spin=<deg> holds the preview at that angle
            if (Integer.getInteger("orbit.test.tab") != null) tab = Integer.getInteger("orbit.test.tab");
            if (System.getProperty("orbit.test.query") != null) query = System.getProperty("orbit.test.query");
            if (System.getProperty("orbit.test.spin") != null) { spinYaw = Float.parseFloat(System.getProperty("orbit.test.spin")); spinTilt = 0; lastTouch = Long.MAX_VALUE / 2; }
            setScreen.invoke(mc, make.newInstance(literal.invoke(null, "Orbit Wardrobe")));
        } catch (Throwable t) {
            broken = true;
            System.out.println("[Orbit] wardrobe off: " + t);
            t.printStackTrace(System.out);
        }
    }

    // ------------------------------------------------------------------ the items in each tab
    private record Item(String name, int value, int[] colors) {}
    private static Item[] items(int t) {
        return switch (t) {
            case 0 -> new Item[] {
                new Item("As in skin", -1, new int[] { 0x5A5F6A }), new Item("None", 255, new int[] { 0x2A2C32 }),
                new Item("Snow bunny", 0, new int[] { 0xF4F5F8, 0xFFB7C8 }), new Item("Storm bunny", 1, new int[] { 0xF7F8FB, 0xFFC93D }),
                new Item("Trapper bunny", 2, new int[] { 0x567F66, 0x3B1F5C }), new Item("Midnight bunny", 3, new int[] { 0x1B1C22, 0x9C3B43 }),
                new Item("Baby chick", 5, new int[] { 0xFFD21F, 0x7A4E26 }),
                new Item("PvP wolf", 6, new int[] { 0x1C1C21, 0x9C3B43 }), new Item("Trapper wolf", 7, new int[] { 0x3B1F5C, 0x567F66 }),
                new Item("Totem buddy", 8, new int[] { 0xC6A86A, 0x567F66 }), new Item("Crystal buddy", 9, new int[] { 0xC9C2D6, 0xA1707C }),
                new Item("Pearl buddy", 10, new int[] { 0x0F5A55, 0x776491 }), new Item("Mini spider", 11, new int[] { 0x2A2124, 0x8E2F36 }),
                new Item("Anchor buddy", 12, new int[] { 0x2A1645, 0xA8653F }), new Item("Grim Reaper", 13, new int[] { 0x23212A, 0xEDE5D0, 0x8E1E2A }),
                new Item("Ghost buddy", 14, new int[] { 0xEEF4FF, 0x10131C }), new Item("Spirit wolf", 15, new int[] { 0xBFE6FF, 0x5AB8FF }) };
            case 1 -> {   // everyone's hats: 0-10 and 13 on (11-12 are the Trapper catalog's)
                java.util.List<Item> a = new java.util.ArrayList<>();
                for (int i = 0; i < Pets.HATS.length; i++) if (i < Pets.TRAPPER_HAT || (i > 12 && HAT_READY.contains(i))) a.add(new Item(Pets.HATS[i], i, Pets.HAT_SWATCH[i]));
                yield a.toArray(new Item[0]);
            }
            case 9 -> {   // the Trapper catalog: value = slot * 100 + choice (slots as in Pets.myCos)
                boolean me = Pets.trapper();
                int[] lock = { 0x2A2C32, 0x44474F };
                yield new Item[] {
                    new Item("Trapper hat" + (me ? "" : "  \u00B7  inwardo"), 4 * 100 + 11, me ? Pets.HAT_SWATCH[11] : lock),
                    new Item("Spider crown" + (me ? "" : "  \u00B7  inwardo"), 4 * 100 + 12, me ? Pets.HAT_SWATCH[12] : lock),
                    new Item("Silk thread trail" + (me ? "" : "  \u00B7  inwardo"), 11 * 100 + 4, me ? new int[] { 0xF2F4F8, 0xA8B0BC } : lock),
                    new Item("Web snare kill" + (me ? "" : "  \u00B7  inwardo"), 12 * 100 + 4, me ? new int[] { 0xEEF2F8, 0x6A7280 } : lock),
                    new Item("Trapper pack", 10 * 100 + 2, Pets.BACK_SWATCH[2]),
                    new Item("Mini spider", 11, new int[] { 0x2A2124, 0x8E2F36 }),
                    new Item("Trapper wolf", 7, new int[] { 0x3B1F5C, 0x567F66 }),
                    new Item("Trapper bunny", 2, new int[] { 0x567F66, 0x3B1F5C }) };
            }
            case 2 -> { Item[] a = new Item[Pets.WINGS.length]; for (int i = 0; i < a.length; i++) a[i] = new Item(Pets.WINGS[i], i, Pets.wingSwatch(i)); yield a; }
            case 3 -> { Item[] a = new Item[Pets.AURAS.length]; for (int i = 0; i < a.length; i++) a[i] = new Item(Pets.AURAS[i], i, swatch(Pets.AURA_RGB[i])); yield a; }
            case 4 -> { Item[] a = new Item[Pets.HANDS.length]; for (int i = 0; i < a.length; i++) a[i] = new Item(Pets.HANDS[i], i, swatch(Pets.HAND_RGB[i])); yield a; }
            case 8 -> {   // playtime rewards: trails, kill effects, name glow (value = group * 10 + choice)
                java.util.List<Item> l = new java.util.ArrayList<>();
                String[][] names = { Pets.TRAILS, Pets.KILLFX, Pets.GLOWS };
                String[] group = { "Trail", "Kill", "Name" };
                int[][] sw = { { 0x2A2C32 }, { 0xFF9A1A, 0xFFF3A0 }, { 0xA8E8FF, 0xFFFFFF }, { 0xFF5A10, 0x9A1408 } };
                for (int g = 0; g < 3; g++) for (int v = 0; v < (g < 2 ? Pets.TRAPPER_FX : names[g].length); v++) {   // trapper effects live in the Trapper tab
                    int need = Playtime.hoursFor(g, v);
                    boolean open = v == 0 || Playtime.unlocked(need);
                    int[] cs = g == 0 ? sw[v] : g == 1 ? new int[][] { { 0x2A2C32 }, { 0xFFD23C, 0xFFF8D8 }, { 0x7AF8FF, 0x2AA8C8 }, { 0xFFFFFF, 0xA8D8FF } }[v] : new int[][] { { 0x2A2C32 }, { 0xFFD23C, 0xFFE88A }, { 0xFF3040, 0x3CA8FF } }[v];
                    l.add(new Item(group[g] + ": " + names[g][v] + (open ? "" : "  \u00B7  " + need + "h"), g * 10 + v, open ? cs : new int[] { 0x2A2C32, 0x44474F }));
                }
                yield l.toArray(new Item[0]);
            }
            case 7 -> { Item[] a = new Item[Pets.BACKS.length]; for (int i = 0; i < a.length; i++) a[i] = new Item(Pets.BACKS[i], i, Pets.BACK_SWATCH[i]); yield a; }
            case 6 -> {   // capes: the free ones, plus rare ones this account unlocked
                java.util.List<Item> l = new java.util.ArrayList<>();
                l.add(new Item("As in skin", -1, new int[] { 0x5A5F6A }));
                for (int i = 0; i < Capes.CAPES.length; i++) {
                    String c = Capes.CAPES[i];
                    if (Capes.hidden(c)) continue;
                    // every cape the Skins page has; ones you don't own yet show locked (value -100 - i: not equippable)
                    if (Capes.owns(Pets.me(), c)) l.add(new Item(Capes.pretty(c), i, new int[] { 0x2A2C32 }));
                    else l.add(new Item(Capes.pretty(c) + (Winter.gated(c) ? "  ·  Winter" : "  ·  locked"), -100 - i, new int[] { 0x2A2C32, 0x44474F }));
                }
                yield l.toArray(new Item[0]);
            }
            case 10 -> {   // the winter calendar: capes by days played, or bought with points (value as on the Capes tab)
                java.util.List<Item> l = new java.util.ArrayList<>();
                for (Object[] w : Winter.CAL) {
                    int i = java.util.Arrays.asList(Capes.CAPES).indexOf((String) w[0]);
                    if (i < 0) continue;
                    String c = Capes.CAPES[i];
                    if (Winter.owns(c)) l.add(new Item(Capes.pretty(c), i, new int[] { 0x2A2C32 }));
                    else l.add(new Item(Capes.pretty(c) + "  ·  " + Winter.lockText(c), -100 - i, new int[] { 0x2A2C32, 0x44474F }));
                }
                yield l.toArray(new Item[0]);
            }
            default -> { Item[] a = new Item[Pets.EMOTES.length]; for (int i = 0; i < a.length; i++) a[i] = new Item(Pets.NAMES[i], i, new int[] { 0x26282D }); yield a; }
        };
    }
    private static int[] swatch(int rgb) {
        if (rgb == 0) return new int[] { 0x2A2C32 };
        if (rgb == -1) return new int[] { 0xFF3040, 0xFFD23C, 0x5CFF4A, 0x3CA8FF, 0xB45CFF };   // rainbow
        if (rgb == -6) return new int[] { 0xFF3040, 0x22F0FF, 0xB8FF2A, 0xFF2AE0 };                       // multicolour flames
        if (rgb == -2) return new int[] { 0xFFF3A0, 0xA8E4FF };                                 // lightning
        if (rgb == -3) return new int[] { 0xC81E1E, 0x5A2EA8, 0x1E8A3A };                       // dragons
        if (rgb == -4) return new int[] { 0x1E6AE0, 0x8CDCFF };                                 // water
        if (rgb == -5) return new int[] { 0xFF4A08, 0xFFC83A };                                 // lava
        if (rgb <= -10 && -10 - rgb < Auras.SWATCH.length) return Auras.SWATCH[-10 - rgb];       // the newer auras
        return new int[] { rgb };
    }
    private static boolean trapperOn(int value) {
        int[] c = Pets.myCos();
        return value < 100 ? c[0] == value : c[value / 100] == value % 100;
    }
    private static int equipped(int t) {
        int[] c = Pets.myCos();
        return t == 0 ? c[0] : t == 1 ? c[4] : t == 2 ? c[5] : t == 3 ? c[2] : t == 4 ? c[3] : t == 6 || t == 10 ? c[9] : t == 7 ? c[10] : -999;
    }
    private static boolean worn(int t, Item it) {
        if (t == 5) { for (int v : Pets.slots()) if (v == it.value) return true; return false; }   // on the wheel
        return t == 8 ? it.value % 10 == Pets.myCos()[11 + it.value / 10] : t == 9 ? trapperOn(it.value) : it.value == equipped(t);
    }
    /** Puts on the item (as the old card click did, per category). */
    private static int wheelSlot;
    private static final String[] HAT_ICONS = { null, "golden_helmet", "gold_nugget", "blaze_rod", "leather_helmet", "enchanted_book", "cat_spawn_egg", "iron_helmet", "note_block",
        "snowball", "black_dye", "cobweb", "spider_eye", "netherite_helmet", "map", "lead", "white_wool", "dead_bush", "vine" };
    private static final String[] BACK_ICONS = { null, "diamond_sword", "cobweb", "totem_of_undying", "firework_rocket", "end_crystal" };
    private static final String[] PET_ICONS = { "rabbit_foot", "rabbit_hide", "rabbit_foot", "ink_sac", "player_head", "egg", "bone", "bone", "totem_of_undying",
        "end_crystal", "ender_pearl", "spider_eye", "respawn_anchor", "wither_skeleton_skull" };
    private static final java.util.Map<Integer, String> FX_ICONS = java.util.Map.of(1, "blaze_powder", 2, "nether_star", 3, "dragon_breath", 4, "string",
        11, "gold_ingot", 12, "soul_torch", 13, "lightning_rod", 14, "cobweb", 21, "raw_gold", 22, "name_tag");
    private static final java.util.Map<Integer, String> TRAPPER_ICONS = java.util.Map.of(411, "cobweb", 412, "spider_eye", 1104, "string", 1204, "cobweb",
        1002, "cobweb", 11, "spider_eye", 7, "bone", 2, "rabbit_foot");
    private static String iconOf(int t, int v) {
        if (t == 0) return v == -1 ? "player_head" : v >= 0 && v < PET_ICONS.length ? PET_ICONS[v] : null;
        if (t == 8) return FX_ICONS.get(v);
        if (t == 9) return TRAPPER_ICONS.get(v);
        String[] a = t == 5 ? Pets.EMOTE_ICONS : t == 1 ? HAT_ICONS : t == 7 ? BACK_ICONS : null;
        return a != null && v >= 0 && v < a.length ? a[v] : null;
    }
    private static void wear(int t, Item it) {
        if (t == 5) { Hud.put("pets", "slot" + wheelSlot, it.value); Hud.save(); Pets.preview(it.value); wheelSlot = (wheelSlot + 1) % 4; return; }   // emotes: onto the wheel slot
        if (t == 10) {   // winter: wear if owned, take off if worn, else buy (two clicks) and wear
            if (worn(t, it)) { Pets.cosSet(9, -1); return; }
            if (it.value >= 0) { Pets.cosSet(9, it.value); return; }
            int i = -100 - it.value;
            if (i >= 0 && i < Capes.CAPES.length && Winter.tryBuy(Capes.CAPES[i])) Pets.cosSet(9, i);
            return;
        }
        // clicking what you already wear takes it off: pets go to none (255), capes back to the skin's (-1), the rest to None (0)
        if (t != 5 && t != 9 && worn(t, it)) {
            if (t == 8) Pets.cosSet(11 + it.value / 10, 0);
            else Pets.cosSet(t == 0 ? 0 : t == 1 ? 4 : t == 2 ? 5 : t == 3 ? 2 : t == 4 ? 3 : t == 6 ? 9 : 10, t == 0 ? 255 : t == 6 ? -1 : 0);
            return;
        }
        if (t == 0) Pets.cosSet(0, it.value);
        else if (t == 1) Pets.cosSet(4, it.value);
        else if (t == 2) Pets.cosSet(5, it.value);
        else if (t == 3) Pets.cosSet(2, it.value);
        else if (t == 4) Pets.cosSet(3, it.value);
        else if (t == 6) { if (it.value >= -1) Pets.cosSet(9, it.value); }   // locked capes can't be worn
        else if (t == 7) Pets.cosSet(10, it.value);
        else if (t == 8) { int g = it.value / 10, v = it.value % 10; if (v == 0 || Playtime.unlocked(Playtime.hoursFor(g, v))) Pets.cosSet(11 + g, v); }
        else if (t == 9) {
            if (it.value < 100) Pets.cosSet(0, Pets.myCos()[0] == it.value ? 255 : it.value);   // pets: click again for none
            else {
                int slot = it.value / 100, v = it.value % 100;
                boolean exclusive = slot == 4 || slot == 11 || slot == 12;
                if (!exclusive || Pets.trapper()) Pets.cosSet(slot, Pets.myCos()[slot] == v ? 0 : v);
            }
        }
        else Pets.preview(it.value);
    }

    // Wings: size (%), height and distance from the back (px): min, max, step per click
    private static final int[][] ADJ = { { 40, 180, 10 }, { -8, 8, 1 }, { -2, 6, 1 } };
    // New Blender hats (13 kabuto, 14 tricorn, 15 cowboy, 16 beanie, 17 antlers, 18 laurel) show only once the strict rater gives them 9+.
    private static final java.util.Set<Integer> HAT_READY = java.util.Set.of();
    private static final String[] ADJ_NAMES = { "Size", "Height", "Distance" };

    // ------------------------------------------------------------------ state (same kit and timings as Modules)
    private static final int ACC = Modules.ACC, INK = 0xFF121317;
    private static String query = "";
    private static float scroll, scrollTo, maxScroll, segX = -1, flagT = -1;
    private static String segFor = "";
    private static long openedAt, catAt, lastFrame, closingAt;
    private static int catDir = 1;
    private static final Map<String, Float> hov = new HashMap<>();
    private static final List<Object[]> hits = new ArrayList<>();   // {x1, y1, x2, y2, action}
    private static String hoverAct;
    private record Entry(int t, int idx, Item it) {}

    private static List<Entry> shown() {
        String q = query.trim().toLowerCase();
        List<Entry> out = new ArrayList<>();
        for (int t : q.isEmpty() ? new int[] { tab } : ORDER) {
            Item[] a = items(t);
            for (int i = 0; i < a.length; i++) if (q.isEmpty() || a[i].name.toLowerCase().contains(q) || TABS[t].toLowerCase().contains(q)) out.add(new Entry(t, i, a[i]));
        }
        return out;
    }
    private static void requestClose() { if (closingAt == 0) closingAt = System.currentTimeMillis(); }
    private static float hover(String k, boolean over, float dt) { float v = approach(hov.getOrDefault(k, 0f), over ? 1 : 0, dt, 0.05f); hov.put(k, v); return v; }
    private static void hit(float x1, float y1, float x2, float y2, String act) { hits.add(new Object[] { x1, y1, x2, y2, act }); }
    private static String hitAt(double x, double y) {
        String f = null;
        for (Object[] h : hits) if (x >= (Float) h[0] && x < (Float) h[2] && y >= (Float) h[1] && y < (Float) h[3]) f = (String) h[4];
        return f;
    }
    // the same eases as Modules (copied: Modules keeps its own private)
    private static float ease(float t) { t = Math.max(0, Math.min(1, t)); return 1 - (t = 1 - t) * t * t; }
    private static float approach(float cur, float to, float dt, float tau) { return cur + (to - cur) * (1 - (float) Math.exp(-dt / tau)); }
    private static int mix(int a, int b, float t) {
        int r = 0;
        for (int s = 0; s < 32; s += 8) { int x = (a >>> s) & 255, y = (b >>> s) & 255; r |= Math.round(x + (y - x) * t) << s; }
        return r;
    }
    private static String fit(String t, float max, float sc) throws Exception {
        if (Ui.width(t, sc) <= max) return t;
        while (t.length() > 1 && Ui.width(t + "…", sc) > max) t = t.substring(0, t.length() - 1);
        return t.trim() + "…";
    }
    private static int row(int t) { for (int r = 0; r < ORDER.length; r++) if (ORDER[r] == t) return r; return 0; }

    // ------------------------------------------------------------------ geometry
    private static float X1, Y1, X2, Y2, GX1, GY1, GX2, GY2;
    private static void layout() { Win.layout(); X1 = Win.X1; Y1 = Win.Y1; X2 = Win.X2; Y2 = Win.Y2; }

    // ------------------------------------------------------------------ drawing
    public static void background(Object ctx, int mx, int my, float delta) { Win.background(ctx, delta); }

    public static void render(Object ctx, int mx, int my, float delta) {
        long c0 = Cost.start();
        try { render0(ctx, mx, my, delta); } finally { Cost.end("wardrobe menu", c0); }
    }
    private static boolean layerWarned;
    private static void render0(Object ctx, int mx, int my, float delta) {
        Ui.coveredAt = System.currentTimeMillis();
        try {
            Ui.frame(ctx);
            HudEditor.hideHud(true);   // the HUD (Gnetum caches it on top) would show through the panel
            layout();
            if (Booth.ON) { Booth.wall(ctx); spinYaw = Booth.yaw(); spinTilt = -16; lastTouch = Long.MAX_VALUE / 2; model(ctx, 0, 0, Hud.width(), Hud.height(), Hud.height() * 10 / 36, delta); return; }
            if (query.isBlank()) query = "";
            long now = System.currentTimeMillis();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
            lastFrame = now;
            float open = ease((now - openedAt) / 190f);
            if (closingAt != 0) {
                float c = Math.min(1, (now - closingAt) / 130f);
                open = Math.min(open, 1 - c * c);
                if (c >= 1) { setScreen.invoke(Hud.client(), (Object) null); return; }
            }
            float content = ease((now - catAt) / 170f);
            try { if (rootLayer == null) rootLayer = ctx.getClass().getMethod("method_71048"); rootLayer.invoke(ctx); } catch (Throwable t) { if (!layerWarned) { layerWarned = true; System.out.println("[Orbit] wardrobe layer: " + t); } }
            Hud.fillOn(ctx, 0, 0, Hud.width(), Hud.height(), Math.round(0x70 * open) << 24);
            hits.clear();
            float prev = Ui.alpha;
            Ui.alpha = open;
            Ui.push((X1 + X2) / 2, (Y1 + Y2) / 2, 0.97f + 0.03f * open);
            try {
                Win.frame(open);
                Win.head(1, query, hoverAct, dt, Wardrobe::hit);
                Win.chips(TABS, ORDER, query.isEmpty() ? tab : -1, hoverAct, dt, Wardrobe::hit);
                float cx1 = X1 + Win.PAD, cx2 = X2 - Win.PAD, top = Y1 + Win.HEAD + Win.CHIPS + 1, bot = Y2 - Win.FOOT - 8, pv = Math.max(104, (cx2 - cx1) * 0.345f);
                stage(ctx, cx1, top, cx1 + pv, bot, dt, delta, open);
                grid(cx1 + pv + 8, top, cx2, Y2 - Win.FOOT, dt, content);
                Win.note(help(), X1 + Win.PAD, Win.DIM);
            } finally { Ui.pop(); Ui.alpha = prev; }
            hoverAct = hitAt(mx, my);
        } catch (Throwable t) {
            System.out.println("[Orbit] wardrobe draw error: " + t);
        }
    }

    // the live preview: spotlight, floor shadow, the player, then the category's options under it
    private static void stage(Object ctx, float x1, float y1, float x2, float y2, float dt, float delta, float open) throws Exception {
        boolean seat = Pets.sits(); int rows = tab == 2 ? 3 : (tab == 0 || tab == 9) && seat || tab == 3 || tab == 4 || tab == 5 ? 1 : 0;
        int slotCols = y2 - y1 < 150 ? 4 : 2;   // a low window: the wheel's slots in one row
        float oh = tab == 5 ? 16 + 8 + 14 + 4 / slotCols * 18 + 8 : rows == 0 ? 0 : rows == 3 ? 3 * 15 + 2 * 3 + 7 : 16 + 7;   // emotes: + the 4 wheel slots
        float sy2 = y2 - oh, w = x2 - x1, h = sy2 - y1, cx = (x1 + x2) / 2;
        float bt = y1 + 22, bh = sy2 - bt;   // the model's box: under the Wearing label (the model draws over anything in its box)
        int[] cos = Pets.myCos();
        boolean hats = upClose() || tab == 1 && Booth.ON; float span = hats ? 1.3f : cos[5] != 0 || tab == 2 ? Math.min(3.6f, 2.6f + cos[6] / 100f * 0.8f) : petHere() ? 2.7f : 1.9f;   // wings: room for most of their tips; big wings may clip at the edge rather than shrink the player to a speck
        int size = (int) Math.max(18, Math.min(bh / (hats ? 1.7f : 2.6f), w / span)); focus = hats ? 0.86f : 0.6f;   // hats: up close
        float feet = (bt + sy2) / 2 + size * 1.08f;   // the model is centred at 60% of its height (see model())
        Ui.rrect(x1, y1, x2, sy2, 5, 0xFF1D1E23, 0xFF141519);
        if (!hats) for (int k = 1; k <= 3; k++) for (int i = -4; i <= 4; i++) {   // the shadow it stands on: an oval, darker to the middle
            float fw = size * (0.35f + 0.17f * k) * (float) Math.sqrt(1 - i * i / 20f), fy = feet + i * size * (0.010f + 0.007f * k);
            Ui.rrect(cx - fw, fy, cx + fw, fy + size * (0.012f + 0.007f * k), 0, 0x16000000);
        }
        // what's worn in this category
        if (equipped(tab) != -999 && query.isEmpty()) {
            for (Item it : items(tab)) if (worn(tab, it)) {
                Ui.text("Wearing", x1 + 8, y1 + 7, Win.QUIET, 0.54f);
                Ui.text(fit(it.name.split("  ·  ")[0], w - 16, 0.66f), x1 + 8, y1 + 14, 0xFFFFFFFF, 0.66f);
                break;
            }
        }
        Ui.text("Drag to spin", x2 - 8 - Ui.width("Drag to spin", 0.54f), y1 + 7, Win.FAINT, 0.54f);
        hit(x1, y1, x2, sy2, "stage");
        if (open > 0.4f && bh >= 34) model(ctx, (int) x1, (int) bt, (int) w, (int) bh, size, delta);
        // options
        float oy = sy2 + 7;
        if (tab == 3 || tab == 4) {   // auras and hands: their screen effect can be turned off
            String key = tab == 3 ? "edges" : "handsScreen";
            boolean v = Hud.b("cos", key, true);
            float hv = hover("flag", "flag".equals(hoverAct), dt);
            Ui.rrect(x1, oy, x2, oy + 16, 4, mix(Win.PLATE, Win.PLATE_HOT, hv));
            Ui.text(fit(tab == 3 ? "Screen edge effect" : "Flames on my screen", w - 34, 0.62f), x1 + 8, Win.mid(oy + 8, 0.62f), 0xE6FFFFFF, 0.62f);
            flagT = flagT < 0 ? (v ? 1 : 0) : approach(flagT, v ? 1 : 0, dt, 0.045f);
            Win.toggle(x2 - 25, oy + 3, flagT);
            hit(x1, oy, x2, oy + 16, "flag");
        } else if (tab == 5) {
            segmented(x1, oy, x2, new String[] { "Front", "Back", "Off" }, (int) Hud.f("pets", "emoteCam", 1), "cam:", dt);
            // the wheel's 4 slots: pick a slot, then click an emote on the right to put it there
            float wy = oy + 24;
            Ui.text("On your wheel", x1 + 1, wy, Win.QUIET, 0.56f);
            int[] sl = Pets.slots();
            float sw = (x2 - x1 - 3 * (slotCols - 1)) / slotCols, sh = 15;
            for (int k = 0; k < 4; k++) {
                float bx = x1 + (k % slotCols) * (sw + 3), by = wy + 10 + (k / slotCols) * (sh + 3);
                boolean on = k == wheelSlot;
                float hv = hover("slot" + k, ("slot:" + k).equals(hoverAct), dt);
                Ui.rrect(bx, by, bx + sw, by + sh, 4, on ? 0xFF34373F : mix(Win.PLATE, Win.PLATE_HOT, hv));
                Ui.text(String.valueOf(k + 1), bx + 5, Win.mid(by + sh / 2, 0.54f), on ? 0xFFFFFFFF : Win.QUIET, 0.54f);
                if (slotCols == 2) Ui.text(fit(Pets.NAMES[sl[k]], sw - 18, 0.58f), bx + 13, Win.mid(by + sh / 2, 0.58f), on ? 0xFFFFFFFF : Win.SOFT, 0.58f);
                hit(bx, by, bx + sw, by + sh, "slot:" + k);
            }
        }
        else if ((tab == 0 || tab == 9) && seat) segmented(x1, oy, x2, new String[] { "On shoulder", "On head" }, Pets.myCos()[1] - 1, "seat:", dt);
        else if (tab == 2) {
            int[] c = Pets.myCos();
            for (int r = 0; r < ADJ.length; r++) {
                float ry = oy + r * 18;
                Ui.rrect(x1, ry, x2, ry + 15, 5, 0x0BFFFFFF);
                Ui.text(ADJ_NAMES[r], x1 + 8, ry + 4.8f, 0x99FFFFFF, 0.62f);
                String val = c[6 + r] + (r == 0 ? "%" : " px");
                float fw = Ui.width("-8 px", 0.62f) + 4, px2 = x2 - 2, px1 = px2 - 13, vx = px1 - 3 - fw, mx2 = vx - 3, mx1 = mx2 - 13;
                stepButton(mx1, ry + 2, mx2, ry + 13, false, "adj:" + r + ":-1", dt);
                Ui.text(val, vx + (fw - Ui.width(val, 0.62f)) / 2, ry + 4.8f, 0xFFFFFFFF, 0.62f);
                stepButton(px1, ry + 2, px2, ry + 13, true, "adj:" + r + ":1", dt);
            }
        }
    }
    private static void stepButton(float x1, float y1, float x2, float y2, boolean plus, String act, float dt) throws Exception {
        float hv = hover(act, act.equals(hoverAct), dt), cx = (x1 + x2) / 2, cy = (y1 + y2) / 2;
        Ui.rrect(x1, y1, x2, y2, 3.5f, mix(0xFF1C1E24, 0xFF2E3138, hv));
        int col = mix(0xB3FFFFFF, 0xFFFFFFFF, hv);
        Ui.line(cx - 2.5f, cy, cx + 2.5f, cy, 1, col);
        if (plus) Ui.line(cx, cy - 2.5f, cx, cy + 2.5f, 1, col);
        hit(x1 - 1, y1 - 2, x2 + 1, y2 + 2, act);
    }
    /** A segmented control: one white segment slides to the selected option. */
    private static void segmented(float x1, float y, float x2, String[] labels, int sel, String act, float dt) throws Exception {
        float h = 16, sw = (x2 - x1 - 3) / labels.length;
        Ui.rrect(x1, y, x2, y + h, 4, Win.PLATE);
        float tx = x1 + 1.5f + Math.max(0, sel) * sw;
        segX = segX < 0 || !segFor.equals(act) ? tx : approach(segX, tx, dt, 0.05f);
        segFor = act;
        if (sel >= 0 && sel < labels.length) Ui.rrect(segX, y + 1.5f, segX + sw, y + h - 1.5f, 3, 0xFF34373F);
        for (int i = 0; i < labels.length; i++) {
            float bx = x1 + 1.5f + i * sw;
            boolean on = i == sel;
            float hv = hover(act + i, !on && (act + i).equals(hoverAct), dt);
            if (hv > 0.02f) Ui.rrect(bx, y + 1.5f, bx + sw, y + h - 1.5f, 4, (Math.round(0x0E * hv) << 24) | 0xFFFFFF);
            String l = fit(labels[i], sw - 6, 0.62f);
            float lw = Ui.width(l, 0.62f);
            boolean under = Math.abs(segX - bx) < sw * 0.5f;   // the white segment is here (as it slides)
            Ui.text(l, bx + (sw - lw) / 2, Win.mid(y + h / 2, 0.62f), under && sel >= 0 ? 0xFFFFFFFF : mix(Win.QUIET, 0xFFFFFFFF, hv), 0.62f);
            hit(bx, y, bx + sw, y + h, act + i);
        }
    }

    private static int wornTab = -1; static Object shownState; private static float focus = 0.6f;
    /** In the preview your pet is only there where you pick one. */
    static boolean upClose() { return tab == 1 && query.isEmpty() && !Booth.ON; }   // hats: no auras and hand flames, their light is made of squares
    static boolean petHere() { return Booth.ON || tab == 0 || tab == 9 || !query.isEmpty(); }
    private static void model(Object ctx, int px, int py, int pw, int ph, int size, float delta) throws Exception {
        boolean idle = Double.isNaN(dragStart) && System.currentTimeMillis() - lastTouch > 4000 && lastTouch < Long.MAX_VALUE / 4;
        if (idle && (tab == 6 || tab == 10) && query.isEmpty()) {   // capes: turn to show the back (a little off-centre, so the cloth reads in depth) and hold there
            float goal = 200 + 360 * Math.round((spinYaw - 200) / 360f);
            spinYaw += (goal - spinYaw) * Math.min(1, delta * 0.08f);
        } else if (idle && petHere()) {   // a pet stands at your side: from the front it never hides behind you
            float goal = 14 + 360 * Math.round((spinYaw - 14) / 360f) + 16 * (float) Math.sin(System.currentTimeMillis() / 2600.0);
            spinYaw += (goal - spinYaw) * Math.min(1, delta * 0.08f);
        } else if (idle) spinYaw += delta * 0.6f;   // turns slowly by itself until you grab it
        Object p = player.get(Hud.client());
        if (p == null) {   // from the title menu: no player entity yet, so draw the menu's model of you
            try { TitleMenu.drawModel(ctx, px + pw / 2f, py + ph / 2f, size, spinYaw, 0, spinTilt, System.currentTimeMillis()); } catch (Throwable ignored) {}
            return;
        }
        try {   // full 360: build the player's render state ourselves and turn it with a quaternion
            if (stateOf == null) throw new IllegalStateException("no spin");
            Object st = shownState = stateOf.invoke(null, p);
            for (String hand : new String[] { "field_55305", "field_55307" }) { Object it = st.getClass().getField(hand).get(st); it.getClass().getMethod("method_65605").invoke(it); }   // empty hands
            if (Booth.ON) { st.getClass().getField("field_53333").setBoolean(st, true); st.getClass().getField("field_53461").setBoolean(st, true); }
            fBodyYaw.setFloat(st, 180f); fHeadYaw.setFloat(st, 0f); fPitch.setFloat(st, 0f);
            float h = (Float) getHeight.invoke(p);
            Object rot = quat.getConstructor().newInstance();
            quat.getMethod("rotateZ", float.class).invoke(rot, (float) Math.PI);
            quat.getMethod("rotateX", float.class).invoke(rot, (float) Math.toRadians(spinTilt));
            quat.getMethod("rotateY", float.class).invoke(rot, (float) Math.toRadians(spinYaw));
            Object at = vec3.getConstructor(float.class, float.class, float.class).newInstance(0f, h * focus, 0f);
            addEntity.invoke(ctx, st, (float) size, at, rot, null, px, py, px + pw, py + ph);
        } catch (Throwable t) {   // fall back to Minecraft's own (turns only a little)
            float cx = px + pw / 2f, cy = py + ph / 2f;
            drawEntity.invoke(null, ctx, px, py, px + pw, py + ph, size, 0.0625f, cx, cy - size * 0.6f, p);
        }
    }

    private static void grid(float x1, float y1, float x2, float y2, float dt, float content) throws Exception {
        GX1 = x1; GY1 = y1; GX2 = x2; GY2 = y2;
        List<Entry> list = shown(); float top = y1;
        if (tab == 10 && query.isEmpty()) {   // the calendar's progress: days played of the 27 to New Year
            String pts = String.format("%,d pts", Winter.points());
            float bx1 = x1, bx2 = x2 - Ui.width(pts, 0.62f) - 8, by = y1 + 4.5f;
            top += 14;
            if (bx2 - bx1 > 40) {
                float k = Math.min(1f, Winter.days() / 27f);
                Ui.rrect(bx1, by, bx2, by + 3, 1.5f, 0x1FFFFFFF);
                if (k > 0) Ui.rrect(bx1, by, bx1 + (bx2 - bx1) * k, by + 3, 1.5f, ACC);
                for (Object[] w : Winter.CAL) { int n = (int) w[1]; if (n > 0) { float mx = bx1 + (bx2 - bx1) * Math.min(1f, n / 27f); Ui.rrect(mx - 1, by - 1, mx + 1, by + 4, 1, Winter.days() >= n ? ACC : 0x66FFFFFF); } }
                Ui.text(pts, bx2 + 8, y1 + 3.2f, 0xCCFFFFFF, 0.62f);
            }
        }
        float gap = 6, pad = 0; int cols = Math.max(1, (int) ((x2 - x1 + gap) / (78 + gap)));
        float cw = (x2 - x1 - (cols - 1) * gap) / cols, th = 52, ch = th + 17;
        int rows = (list.size() + cols - 1) / cols;
        if (wornTab != tab && query.isEmpty()) { wornTab = tab; for (int i = 0; i < list.size(); i++) if (worn(list.get(i).t, list.get(i).it)) { scroll = scrollTo = Math.max(0, i / cols * (ch + gap) - (ch + gap) / 2); break; } }   // what you wear is in view
        maxScroll = Math.max(0, pad * 2 + rows * (ch + gap) - gap - (y2 - top));
        scrollTo = Math.max(0, Math.min(maxScroll, scrollTo));
        scroll = approach(scroll, scrollTo, dt, 0.06f);
        if (list.isEmpty()) { Ui.text("Nothing matches “" + query + "”", x1, top + 6, 0x80FFFFFF, 0.68f); return; }
        float slide = (1 - content) * 10 * catDir, prev = Ui.alpha;
        Ui.alpha = prev * content;
        Ui.clip(x1 - 3, top, x2 + 3, y2);
        try {
            for (int i = 0; i < list.size(); i++) {
                float cx = x1 + (i % cols) * (cw + gap) + slide, cy = top + pad + (i / cols) * (ch + gap) - scroll;
                if (cy + ch < top - 2 || cy > y2 + 2) continue;
                card(list.get(i), cx, cy, cw, ch, th, dt, Math.max(cy, top), Math.min(cy + ch, y2));
            }
        } finally { Ui.unclip(); Ui.alpha = prev; }
        Win.scrollbar(top, y2, scroll, maxScroll);
    }

    private static void card(Entry e, float x, float y, float w, float h, float th, float dt, float visTop, float visBot) throws Exception {
        String act = "item:" + e.t + ":" + e.idx, key = e.t + "/" + e.it.value; String[] parts = e.it.name.split("  \u00B7  ", 2);
        boolean on = worn(e.t, e.it), locked = parts.length > 1;
        float hv = hover(act, act.equals(hoverAct), dt), wo = Win.hov("w" + key, on, dt), cx = x + w / 2, cy = y + th / 2;
        int plate = mix(mix(0xFF32353D, 0xFF393C45, wo), 0xFF444853, hv * 0.6f);
        Win.tile(x, y, w, th, h - th, plate, mix(mix(Win.STRIP, Win.STRIP_HOT, hv), ACC, wo));
        boolean cape = (e.t == 6 || e.t == 10) && (e.it.value >= 0 || e.it.value <= -100);
        boolean none = parts[0].endsWith("None");
        Object[] pic = cape || none ? null : Ui.png("/orbit/thumbs/" + thumbOf(e.t, e.it.value) + ".png");
        if (cape) {   // the cape's front (locked ones too)
            String cn = Capes.CAPES[e.it.value >= 0 ? e.it.value : -100 - e.it.value]; Object tid = Capes.textureId(cn); int[] ts = Capes.size(cn);
            float fh = th - 9, fw = fh * 10 / 16f, k = ts[0] / 64f;
            Ui.image(tid, cx - fw / 2, y + 4.5f, fw, fh, k, k, 10 * k, 16 * k, ts[0], ts[1], locked ? 0x8CFFFFFF : 0xFFFFFFFF);
        } else if (none) {   // nothing: a circle with a line through it
            Ui.rrect(cx - 8, cy - 8, cx + 8, cy + 8, 8, 0x8CFFFFFF); Ui.rrect(cx - 6.8f, cy - 6.8f, cx + 6.8f, cy + 6.8f, 6.8f, plate); Ui.line(cx - 5.2f, cy + 5.2f, cx + 5.2f, cy - 5.2f, 1.2f, 0x8CFFFFFF);
        } else if (pic != null) {   // its own picture (the photo booth's)
            int pw = (Integer) pic[1], ph = (Integer) pic[2]; float fh = th - 4 + hv * 2, fw = fh * pw / ph;
            Ui.image(pic[0], cx - fw / 2, cy - fh / 2, fw, fh, 0, 0, pw, ph, pw, ph, locked ? 0x66FFFFFF : 0xFFFFFFFF);
        } else if (iconOf(e.t, e.it.value) == null || Modules.stackOf(iconOf(e.t, e.it.value)) == null || !Hud.item(Modules.stackOf(iconOf(e.t, e.it.value)), cx, cy, 22)) glyph(e.t, cx - 7, cy - 7, 14, locked ? 0x4DFFFFFF : 0xA6FFFFFF);
        if (locked) { float tw = Ui.width(parts[1], 0.5f) + 7; Ui.rrect(x + 4, y + 4, x + 4 + tw, y + 12.5f, 2.5f, 0xE60D0E11); Ui.text(parts[1], x + 7.5f, y + 6.2f, 0xCCFFFFFF, 0.5f); }
        String tail = null;
        if (e.t == 5) { int[] sl = Pets.slots(); for (int k = 0; k < 4; k++) if (sl[k] == e.it.value) tail = String.valueOf(k + 1); }
        int ink = mix(locked ? 0xFF85888F : mix(Win.SOFT, 0xFFFFFFFF, hv), INK, wo);
        Ui.text(fit(parts[0], w - 13 - (tail == null ? 0 : 9), 0.62f), x + 6.5f, Win.mid(y + th + 8.5f, 0.62f), ink, 0.62f);
        if (tail != null) Ui.text(tail, x + w - 11, Win.mid(y + th + 8.5f, 0.62f), ink, 0.62f);
        float hy1 = Math.max(y, visTop), hy2 = Math.min(y + h, visBot);
        if (hy2 > hy1) hit(x, hy1, x + w, hy2, act);
    }
    /** The Trapper tab's things are pictured where they come from (value = slot * 100 + choice). */
    private static String thumbOf(int t, int v) {
        if (t == 9) return v < 100 ? "0-" + v : v / 100 == 4 ? "1-" + v % 100 : v / 100 == 10 ? "7-" + v % 100 : "9-" + v;
        return t + "-" + v;
    }

    /** A small line glyph per category, s units square (sidebar icons and card tiles). */
    private static void glyph(int t, float x, float y, float s, int col) throws Exception {
        float u = s / 8, lw = Math.max(0.7f, s / 10);
        switch (t) {
            case 0 -> {   // bunny: head and two ears
                Ui.rrect(x + 1.4f * u, y + 3.6f * u, x + 6.6f * u, y + 8 * u, 2.2f * u, col);
                Ui.rrect(x + 2.0f * u, y, x + 3.5f * u, y + 4.6f * u, 0.75f * u, col);
                Ui.rrect(x + 4.5f * u, y, x + 6.0f * u, y + 4.6f * u, 0.75f * u, col);
            }
            case 1 -> {   // top hat
                Ui.rrect(x, y + 6.2f * u, x + 8 * u, y + 7.4f * u, 0.6f * u, col);
                Ui.rrect(x + 1.8f * u, y + 0.8f * u, x + 6.2f * u, y + 6.6f * u, 0.9f * u, col);
            }
            case 2 -> {   // wings: a fan of feathers each side
                for (int sd = -1; sd <= 1; sd += 2) for (int k = 0; k < 3; k++)
                    Ui.line(x + 4 * u + sd * 0.7f * u, y + 6.5f * u, x + 4 * u + sd * (3.9f - k * 0.5f) * u, y + (1.2f + k * 2.0f) * u, lw * 1.2f, col);
            }
            case 3 -> { ring(x + 4 * u, y + 4 * u, 3.5f * u, lw, col); ring(x + 4 * u, y + 4 * u, 1.8f * u, lw, col); }   // aura
            case 4 -> {   // flame
                Ui.rrect(x + 1.6f * u, y + 3.4f * u, x + 6.4f * u, y + 8 * u, 2.4f * u, col);
                for (int k = 0; k <= 4; k++) Ui.line(x + (2.2f + k * 0.9f) * u, y + 5 * u, x + 4.6f * u, y + 0.2f * u, lw * 1.1f, col);
            }
            case 5 -> star(x + 4 * u, y + 4 * u, 4 * u, lw, col);   // emote: a sparkle
            case 6 -> {   // cape
                Ui.rrect(x + 0.6f * u, y + 0.4f * u, x + 7.4f * u, y + 1.8f * u, 0.7f * u, col);
                Ui.rrect(x + 1.6f * u, y + 1.2f * u, x + 6.4f * u, y + 8 * u, 1.1f * u, col);
            }
            case 7 -> {   // backpack
                Ui.line(x + 2.8f * u, y + 2.4f * u, x + 2.8f * u, y + 0.6f * u, lw, col);
                Ui.line(x + 5.2f * u, y + 2.4f * u, x + 5.2f * u, y + 0.6f * u, lw, col);
                Ui.line(x + 2.8f * u, y + 0.6f * u, x + 5.2f * u, y + 0.6f * u, lw, col);
                Ui.rrect(x + 1.2f * u, y + 2 * u, x + 6.8f * u, y + 8 * u, 1.6f * u, col);
                Ui.line(x + 2.4f * u, y + 5 * u, x + 5.6f * u, y + 5 * u, lw, 0x55000000);
            }
            case 8 -> { star(x + 3.2f * u, y + 4.8f * u, 3.2f * u, lw, col); star(x + 6.6f * u, y + 1.6f * u, 1.5f * u, lw * 0.8f, col); }   // effects
            case 10 -> {   // winter: a snowflake
                for (int k = 0; k < 3; k++) { double a = k * Math.PI / 3 + Math.PI / 2; float dx = (float) Math.cos(a) * 4 * u, dy = (float) Math.sin(a) * 4 * u; Ui.line(x + 4 * u - dx, y + 4 * u - dy, x + 4 * u + dx, y + 4 * u + dy, lw, col); }
                for (int k = 0; k < 6; k++) { double a = k * Math.PI / 3 + Math.PI / 2; float bx = x + 4 * u + (float) Math.cos(a) * 2.6f * u, by = y + 4 * u + (float) Math.sin(a) * 2.6f * u;
                    for (int sd = -1; sd <= 1; sd += 2) { double b = a + sd * 0.7; Ui.line(bx, by, bx + (float) Math.cos(b) * 1.3f * u, by + (float) Math.sin(b) * 1.3f * u, lw * 0.8f, col); } }
            }
            default -> {   // trapper: a web
                for (int k = 0; k < 4; k++) { double a = k * Math.PI / 4; float dx = (float) Math.cos(a) * 4 * u, dy = (float) Math.sin(a) * 4 * u; Ui.line(x + 4 * u - dx, y + 4 * u - dy, x + 4 * u + dx, y + 4 * u + dy, lw * 0.8f, col); }
                ring(x + 4 * u, y + 4 * u, 2.7f * u, lw * 0.8f, col);
                ring(x + 4 * u, y + 4 * u, 1.3f * u, lw * 0.8f, col);
            }
        }
    }
    private static void ring(float cx, float cy, float r, float lw, int col) {
        int n = r > 6 ? 20 : 12;
        for (int i = 0; i < n; i++) {
            double a0 = i * 2 * Math.PI / n, a1 = (i + 1) * 2 * Math.PI / n;
            Ui.line(cx + r * (float) Math.cos(a0), cy + r * (float) Math.sin(a0), cx + r * (float) Math.cos(a1), cy + r * (float) Math.sin(a1), lw, col);
        }
    }
    private static void star(float cx, float cy, float r, float lw, int col) {
        Ui.line(cx, cy - r, cx, cy + r, lw * 1.3f, col);
        Ui.line(cx - r, cy, cx + r, cy, lw * 1.3f, col);
        float d = r * 0.42f;
        Ui.line(cx - d, cy - d, cx + d, cy + d, lw, col);
        Ui.line(cx + d, cy - d, cx - d, cy + d, lw, col);
    }

    private static String help() {
        return !query.isEmpty() ? "From every category"
                : tab == 8 ? String.format("%.1f hours on Orbit. Rewards unlock at the hours shown.", Playtime.hours())
                : tab == 10 ? Winter.status()
                : tab == 9 ? (Pets.trapper() ? "Made for trappers" : "The Trapper catalog is inwardo's. The pets and the pack are free for everyone.")
                : tab == 5 ? "Pick a slot, then an emote. In game: hold " + HudEditor.keyName((int) Hud.f("pets", "key", Pets.KEY_B)) + " and scroll."
                : "Every Orbit player sees what you wear";
    }

    // ------------------------------------------------------------------ input
    public static boolean mouseClicked(Object click, boolean doubled) {
        try {
            double x = (Double) clickX.invoke(click), y = (Double) clickY.invoke(click);
            int button = (Integer) clickButton.invoke(click);
            if (button != 0 || closingAt != 0) return true;
            String act = hitAt(x, y);
            if (act == null) { if (x < X1 || x >= X2 || y < Y1 || y >= Y2) requestClose(); return true; }
            String[] a = act.split(":");
            switch (a[0]) {
                case "cat" -> { int t = Integer.parseInt(a[1]); if (t != tab || !query.isEmpty()) { catDir = row(t) >= row(tab) ? 1 : -1; tab = t; query = ""; scroll = scrollTo = 0; catAt = System.currentTimeMillis(); if (t == 6 || t == 10) lastTouch = Math.min(lastTouch, System.currentTimeMillis() - 4001); } }
                case "close" -> requestClose();
                case "go" -> Win.go(Integer.parseInt(a[1]));
                case "clear" -> { query = ""; scroll = scrollTo = 0; }
                case "seat" -> Pets.cosSet(1, Integer.parseInt(a[1]) + 1);
                case "slot" -> wheelSlot = Integer.parseInt(a[1]);
                case "cam" -> { Hud.put("pets", "emoteCam", Integer.parseInt(a[1])); Hud.save(); }
                case "flag" -> { String key = tab == 3 ? "edges" : "handsScreen"; Hud.put("cos", key, !Hud.b("cos", key, true)); Hud.save(); }
                case "adj" -> { int r = Integer.parseInt(a[1]), v = Pets.myCos()[6 + r] + Integer.parseInt(a[2]) * ADJ[r][2]; Pets.cosSet(6 + r, Math.max(ADJ[r][0], Math.min(ADJ[r][1], v))); }
                case "stage" -> { dragStart = x; lastDragX = (float) x; lastDragY = (float) y; lastTouch = System.currentTimeMillis(); }
                case "item" -> { int t = Integer.parseInt(a[1]), i = Integer.parseInt(a[2]); Item[] l = items(t); if (i < l.length) wear(t, l[i]); }
                default -> {}
            }
        } catch (Throwable t) { System.out.println("[Orbit] wardrobe click error: " + t); }
        return true;
    }
    public static boolean mouseDragged(Object click, double dx, double dy) {
        try {
            if (!Double.isNaN(dragStart)) {
                float x = ((Double) clickX.invoke(click)).floatValue(), y = ((Double) clickY.invoke(click)).floatValue();
                spinYaw += (x - lastDragX) * 1.8f;                                   // sideways: turn, all the way round
                spinTilt = Math.max(-30, Math.min(40, spinTilt + (y - lastDragY) * 0.8f));   // up/down: tilt
                lastDragX = x; lastDragY = y; lastTouch = System.currentTimeMillis();
            }
        } catch (Throwable ignored) {}
        return true;
    }
    public static boolean mouseReleased(Object click) { dragStart = Double.NaN; return true; }
    public static boolean mouseScrolled(double mx, double my, double h, double v) {
        if (mx >= GX1 && mx < GX2 + 8 && my >= GY1 && my < GY2) scrollTo -= (float) v * 26;
        return true;
    }
    public static boolean keyPressed(Object keyInput) {
        try {
            int k = (Integer) keyCode.invoke(keyInput);
            if (k == 256) { if (!query.isEmpty()) { query = ""; scroll = scrollTo = 0; } else requestClose(); return true; }   // Esc
            if (k == 259) { if (!query.isEmpty()) { query = query.substring(0, query.length() - 1); scroll = scrollTo = 0; } return true; }   // Backspace
        } catch (Throwable ignored) {}
        return false;
    }
    public static boolean charTyped(Object ch) {
        try {
            int cp = (Integer) codepoint.invoke(ch);
            if (cp >= 32 && query.length() < 24 && !(cp == ' ' && query.isEmpty())) { query += new String(Character.toChars(cp)); scroll = scrollTo = 0; }
        } catch (Throwable ignored) {}
        return true;
    }
    public static void removed() { dragStart = Double.NaN; HudEditor.hideHud(false); }

    // ------------------------------------------------------------------ setup: a Screen subclass made with ASM (as for the HUD editor)
    private static void init(ClassLoader cl) throws Exception {
        Class<?> screen = Class.forName("net.minecraft.class_437", false, cl), text = Class.forName("net.minecraft.class_2561", false, cl);
        Class<?> mc = Class.forName("net.minecraft.class_310", false, cl), click = Class.forName("net.minecraft.class_11909", false, cl);
        Class<?> dc = Class.forName("net.minecraft.class_332", false, cl), living = Class.forName("net.minecraft.class_1309", false, cl);
        setScreen = mc.getMethod("method_1507", screen);
        player = mc.getField("field_1724");
        literal = text.getMethod("method_43470", String.class);
        clickX = click.getMethod("comp_4798"); clickY = click.getMethod("comp_4799"); clickButton = click.getMethod("method_74245");
        keyCode = Class.forName("net.minecraft.class_11908", false, cl).getMethod("comp_4795");
        drawEntity = Class.forName("net.minecraft.class_490", false, cl).getMethod("method_2486", dc, int.class, int.class, int.class, int.class, int.class, float.class, float.class, float.class, living);
        try {   // the 360 spin (optional: without it the preview turns a little, as before)
            stateOf = Class.forName("net.minecraft.class_490", false, cl).getDeclaredMethod("method_48472", living);   // InventoryScreen's private entity -> render state
            stateOf.setAccessible(true);
            Class<?> st = Class.forName("net.minecraft.class_10017", false, cl), lst = Class.forName("net.minecraft.class_10042", false, cl);
            quat = Class.forName("org.joml.Quaternionf", false, cl); vec3 = Class.forName("org.joml.Vector3f", false, cl);
            addEntity = dc.getMethod("method_70856", st, float.class, vec3, quat, quat, int.class, int.class, int.class, int.class);
            fBodyYaw = lst.getField("field_53446"); fHeadYaw = lst.getField("field_53447"); fPitch = lst.getField("field_53448");
            getHeight = Class.forName("net.minecraft.class_1297", false, cl).getMethod("method_17682");
        } catch (Throwable t) { stateOf = null; System.out.println("[Orbit] wardrobe: 360 spin off (" + t + ")"); }
        codepoint = Class.forName("net.minecraft.class_11905", false, cl).getMethod("comp_4793");
        make = defineScreen(cl, "net/minecraft/OrbitWardrobeScreen", "orbit/agent/Wardrobe");
        ready = true;
    }

    /** Defines a Minecraft Screen subclass whose input and drawing go to static methods of `owner` (render, background,
     *  mouseClicked, mouseDragged, mouseReleased, mouseScrolled, keyPressed, removed). Returns its (Text) constructor. */
    static Constructor<?> defineScreen(ClassLoader cl, String self, String owner) throws Exception {
        Class<?> screen = Class.forName("net.minecraft.class_437", false, cl), text = Class.forName("net.minecraft.class_2561", false, cl);
        forwardTo = owner;
        return MethodHandles.privateLookupIn(screen, MethodHandles.lookup()).defineClass(screenClass(self)).getConstructor(text);
    }
    private static String forwardTo;
    private static byte[] screenClass(String self) {
        String base = "net/minecraft/class_437";
        String ctx = "Lnet/minecraft/class_332;", click = "Lnet/minecraft/class_11909;";
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, self, null, base, null);
        MethodVisitor m = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Lnet/minecraft/class_2561;)V", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(Opcodes.ALOAD, 1);
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, base, "<init>", "(Lnet/minecraft/class_2561;)V", false);
        m.visitInsn(Opcodes.RETURN); m.visitMaxs(0, 0); m.visitEnd();
        forward(cw, "method_25394", "(" + ctx + "IIF)V", "render", "(Ljava/lang/Object;IIF)V", new int[] { Opcodes.ALOAD, Opcodes.ILOAD, Opcodes.ILOAD, Opcodes.FLOAD }, Opcodes.RETURN);
        forward(cw, "method_25420", "(" + ctx + "IIF)V", "background", "(Ljava/lang/Object;IIF)V", new int[] { Opcodes.ALOAD, Opcodes.ILOAD, Opcodes.ILOAD, Opcodes.FLOAD }, Opcodes.RETURN);
        forward(cw, "method_25402", "(" + click + "Z)Z", "mouseClicked", "(Ljava/lang/Object;Z)Z", new int[] { Opcodes.ALOAD, Opcodes.ILOAD }, Opcodes.IRETURN);
        forward(cw, "method_25403", "(" + click + "DD)Z", "mouseDragged", "(Ljava/lang/Object;DD)Z", new int[] { Opcodes.ALOAD, Opcodes.DLOAD, Opcodes.DLOAD }, Opcodes.IRETURN);
        forward(cw, "method_25406", "(" + click + ")Z", "mouseReleased", "(Ljava/lang/Object;)Z", new int[] { Opcodes.ALOAD }, Opcodes.IRETURN);
        forward(cw, "method_25401", "(DDDD)Z", "mouseScrolled", "(DDDD)Z", new int[] { Opcodes.DLOAD, Opcodes.DLOAD, Opcodes.DLOAD, Opcodes.DLOAD }, Opcodes.IRETURN);
        forward(cw, "method_25404", "(Lnet/minecraft/class_11908;)Z", "keyPressed", "(Ljava/lang/Object;)Z", new int[] { Opcodes.ALOAD }, Opcodes.IRETURN);
        forward(cw, "method_25432", "()V", "removed", "()V", new int[] {}, Opcodes.RETURN);
        forward(cw, "method_25400", "(Lnet/minecraft/class_11905;)Z", "charTyped", "(Ljava/lang/Object;)Z", new int[] { Opcodes.ALOAD }, Opcodes.IRETURN);
        m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_25421", "()Z", null, null);   // shouldPause: no
        m.visitCode(); m.visitInsn(Opcodes.ICONST_0); m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void forward(ClassWriter cw, String name, String desc, String target, String targetDesc, int[] loads, int ret) {
        MethodVisitor m = cw.visitMethod(Opcodes.ACC_PUBLIC, name, desc, null, null);
        m.visitCode();
        int slot = 1;
        for (int op : loads) { m.visitVarInsn(op, slot); slot += op == Opcodes.DLOAD || op == Opcodes.LLOAD ? 2 : 1; }
        m.visitMethodInsn(Opcodes.INVOKESTATIC, forwardTo, target, targetDesc, false);
        m.visitInsn(ret);
        m.visitMaxs(0, 0);
        m.visitEnd();
    }
}
