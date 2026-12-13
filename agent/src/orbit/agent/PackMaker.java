package orbit.agent;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

/**
 * Pack Maker: pick an item, paint its texture pixel by pixel or pick a quick look (recolour, outline, brighter, darker).
 * Painted textures live in config/orbit/painted/<path> and go into the Orbit Tweaks pack (Tweaks.build), so they apply in
 * the same one reload as every other pack tweak. Looks draws the page; this holds the state and the image work.
 */
final class PackMaker {
    private PackMaker() {}

    /** { texture path under textures/, display name } */
    private static final String[][] ALL = {
            { "item/diamond_sword.png", "Diamond Sword" }, { "item/netherite_sword.png", "Netherite Sword" }, { "item/iron_sword.png", "Iron Sword" },
            { "item/golden_sword.png", "Golden Sword" }, { "item/stone_sword.png", "Stone Sword" }, { "item/wooden_sword.png", "Wooden Sword" },
            { "item/diamond_axe.png", "Diamond Axe" }, { "item/netherite_axe.png", "Netherite Axe" }, { "item/mace.png", "Mace" },
            { "item/diamond_spear.png", "Diamond Spear" }, { "item/netherite_spear.png", "Netherite Spear" }, { "item/trident.png", "Trident" },
            { "item/totem_of_undying.png", "Totem" }, { "item/ender_pearl.png", "Ender Pearl" }, { "item/golden_apple.png", "Golden Apple" },
            { "item/end_crystal.png", "End Crystal" }, { "item/wind_charge.png", "Wind Charge" }, { "item/experience_bottle.png", "XP Bottle" },
            { "item/bow.png", "Bow" }, { "item/crossbow_standby.png", "Crossbow" }, { "item/arrow.png", "Arrow" },
            { "item/firework_rocket.png", "Firework" }, { "item/snowball.png", "Snowball" }, { "item/egg.png", "Egg" },
            { "item/fishing_rod.png", "Fishing Rod" }, { "item/flint_and_steel.png", "Flint and Steel" }, { "item/lava_bucket.png", "Lava Bucket" },
            { "item/water_bucket.png", "Water Bucket" }, { "item/cooked_beef.png", "Steak" }, { "item/golden_carrot.png", "Golden Carrot" },
            { "item/diamond_pickaxe.png", "Diamond Pickaxe" }, { "item/netherite_pickaxe.png", "Netherite Pickaxe" }, { "item/elytra.png", "Elytra" },
            { "item/diamond_helmet.png", "Diamond Helmet" }, { "item/diamond_chestplate.png", "Diamond Chestplate" }, { "item/diamond_leggings.png", "Diamond Leggings" },
            { "item/diamond_boots.png", "Diamond Boots" }, { "item/netherite_helmet.png", "Netherite Helmet" }, { "item/netherite_chestplate.png", "Netherite Chestplate" },
            { "item/netherite_leggings.png", "Netherite Leggings" }, { "item/netherite_boots.png", "Netherite Boots" },
            { "block/cobweb.png", "Cobweb" }, { "block/obsidian.png", "Obsidian" }, { "block/glowstone.png", "Glowstone" },
            { "block/respawn_anchor_side0.png", "Anchor (side)" }, { "block/respawn_anchor_top_off.png", "Anchor (top)" } };

    static final int PENCIL = 0, ERASER = 1, FILL = 2, PICK = 3;
    static final String[] TOOLS = { "Pencil", "Eraser", "Fill", "Pick" };
    static final int[] PALETTE = { 0xFFFFFFFF, 0xFFC9CED6, 0xFF7D838E, 0xFF3A3E46, 0xFF121317, 0xFFE24B4B, 0xFFF08A3C, 0xFFF2CD4A,
            0xFF5CCB6A, 0xFF3FC6B8, 0xFF4A9DF0, 0xFF6C6FF0, 0xFFA55CF0, 0xFFF06CB8, 0xFF8A5A34, 0xFF2E7D4F };
    /** Quick looks: a hue (or white / black) the whole item takes, keeping its own shading. */
    static final int[] LOOKS = { 0xE24B4B, 0xF08A3C, 0xF2CD4A, 0x5CCB6A, 0x3FC6B8, 0x4A9DF0, 0x8A6CF0, 0xF06CB8, 0xFFFFFF, 0x202228 };

    static volatile List<String[]> items;          // the ones this game actually has
    static volatile BufferedImage[] origs;
    static int sel = -1, w = 16, h = 16, tool = PENCIL, colour = 0xFFFFFFFF, version;
    static int[] px, orig;
    static boolean changed;                         // something saved since the screen opened: closing rebuilds the pack
    private static final ArrayDeque<int[]> undo = new ArrayDeque<>();
    private static boolean stroke;

    static File dir() { return new File(Tweaks.gameDir(), "config/orbit/painted"); }
    private static File file(String rel) { return new File(dir(), rel); }

    /** Loads the item list (off the render thread: textures come through the resource manager). */
    static void load() {
        if (items != null) return;
        Thread t = new Thread(() -> {
            List<String[]> l = new ArrayList<>();
            List<BufferedImage> o = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (String[] it : ALL) { seen.add(it[0]); BufferedImage b = Tweaks.tex(it[0]); if (b != null && b.getWidth() <= 64 && b.getHeight() == b.getWidth()) { l.add(it); o.add(b); } }
            for (String rel : jarItems()) {   // then every other item in the game, A to Z, for the search
                if (!seen.add(rel)) continue;
                BufferedImage b = Tweaks.tex(rel);
                if (b == null || b.getWidth() > 64 || b.getHeight() != b.getWidth()) continue;   // animated strips (clock, compass) skipped
                l.add(new String[] { rel, pretty(rel) }); o.add(b);
            }
            origs = o.toArray(new BufferedImage[0]);
            items = l;
        }, "Orbit pack maker");
        t.setDaemon(true); t.start();
    }

    /** Every item texture in the client jar ("item/<name>.png"), sorted. */
    private static List<String> jarItems() {
        List<String> out = new ArrayList<>();
        try {
            java.net.URL u = Hud.client().getClass().getClassLoader().getResource("assets/minecraft/textures/item/diamond_sword.png");
            if (u == null || !"jar".equals(u.getProtocol())) return out;
            String f = u.getPath();
            f = f.substring(0, f.indexOf("!/"));
            try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(new File(new java.net.URI(f)))) {
                var en = z.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (n.startsWith("assets/minecraft/textures/item/") && n.endsWith(".png") && n.indexOf('/', 31) < 0) out.add(n.substring(26));
                }
            }
        } catch (Exception e) { System.out.println("[Orbit] pack maker item list: " + e); }
        java.util.Collections.sort(out);
        return out;
    }
    private static String pretty(String rel) {
        String n = rel.substring(rel.lastIndexOf('/') + 1, rel.length() - 4);
        StringBuilder b = new StringBuilder();
        for (String w : n.split("_")) if (!w.isEmpty()) b.append(b.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return b.toString();
    }
    static final StringBuilder query = new StringBuilder();
    static boolean searchFocus;
    /** Items matching the search, as indices into items. */
    static List<Integer> shown() {
        List<Integer> r = new ArrayList<>();
        List<String[]> l = items;
        if (l == null) return r;
        String q = query.toString().trim().toLowerCase(java.util.Locale.ROOT);
        for (int i = 0; i < l.size(); i++) if (q.isEmpty() || l.get(i)[1].toLowerCase(java.util.Locale.ROOT).contains(q)) r.add(i);
        return r;
    }

    static void select(int i) {
        List<String[]> l = items;
        if (l == null || i < 0 || i >= l.size() || i == sel) return;
        sel = i; undo.clear();
        BufferedImage o = origs[i];
        w = o.getWidth(); h = o.getHeight();
        orig = o.getRGB(0, 0, w, h, null, 0, w);
        px = orig.clone();
        File f = file(l.get(i)[0]);
        if (f.exists()) try { BufferedImage p = ImageIO.read(f); if (p != null && p.getWidth() == w && p.getHeight() == h) px = Tweaks.argb(p).getRGB(0, 0, w, h, null, 0, w); } catch (Exception ignored) {}
    }
    static boolean painted(int i) { List<String[]> l = items; return l != null && file(l.get(i)[0]).exists(); }
    static int paintedCount() { int n = 0; List<String[]> l = items; if (l != null) for (int i = 0; i < l.size(); i++) if (painted(i)) n++; return n; }

    private static void snap() { if (px == null) return; undo.push(px.clone()); while (undo.size() > 60) undo.removeLast(); }
    static boolean canUndo() { return !undo.isEmpty(); }
    static void undo() { if (undo.isEmpty()) return; px = undo.pop(); save(); }

    /** One click or drag step on pixel (x, y); erase = right button. */
    static void paint(int x, int y, boolean erase) {
        if (px == null || x < 0 || y < 0 || x >= w || y >= h) return;
        int t = erase ? ERASER : tool;
        if (t == PICK) { int c = px[y * w + x]; if ((c >>> 24) != 0) { colour = c | 0xFF000000; tool = PENCIL; } return; }
        if (!stroke) { snap(); stroke = true; }
        if (t == FILL) { fill(x, y, colour); return; }
        px[y * w + x] = t == ERASER ? 0 : colour;
    }
    /** Mouse up: the stroke becomes one undo step and is saved. */
    static void endStroke() { if (stroke) { stroke = false; save(); } }
    private static void fill(int x0, int y0, int c) {
        int from = px[y0 * w + x0];
        if (from == c) return;
        ArrayDeque<int[]> q = new ArrayDeque<>();
        q.add(new int[] { x0, y0 });
        while (!q.isEmpty()) {
            int[] p = q.poll();
            int x = p[0], y = p[1];
            if (x < 0 || y < 0 || x >= w || y >= h || px[y * w + x] != from) continue;
            px[y * w + x] = c;
            q.add(new int[] { x + 1, y }); q.add(new int[] { x - 1, y }); q.add(new int[] { x, y + 1 }); q.add(new int[] { x, y - 1 });
        }
    }

    // ------------------------------------------------------------------ quick looks
    /** The whole item in one hue (white / near-black: greyscale), keeping light and shade; greys stay grey. */
    static void recolour(int rgb) {
        if (px == null) return;
        snap();
        float[] t = java.awt.Color.RGBtoHSB((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, null);
        boolean grey = t[1] < 0.1f;
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            if ((c >>> 24) == 0) continue;
            float[] s = java.awt.Color.RGBtoHSB((c >> 16) & 255, (c >> 8) & 255, c & 255, null);
            if (s[1] < 0.12f && !grey) continue;   // outlines and greys keep their look
            float b = grey ? (t[2] > 0.5f ? Math.min(1, 0.35f + s[2] * 0.75f) : s[2] * 0.42f) : s[2];
            int n = java.awt.Color.HSBtoRGB(t[0], grey ? 0 : Math.max(0.35f, Math.min(1, s[1] * 0.6f + t[1] * 0.5f)), b);
            px[i] = (c & 0xFF000000) | (n & 0xFFFFFF);
        }
        save();
    }
    /** A 1-pixel dark ring around the shape. */
    static void outline() {
        if (px == null) return;
        snap();
        int[] o = px.clone();
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if ((px[y * w + x] >>> 24) != 0) continue;
            if (solid(x + 1, y) || solid(x - 1, y) || solid(x, y + 1) || solid(x, y - 1)) o[y * w + x] = 0xFF101114;
        }
        px = o; save();
    }
    private static boolean solid(int x, int y) { return x >= 0 && y >= 0 && x < w && y < h && (px[y * w + x] >>> 24) > 40; }
    static void shade(float k) {
        if (px == null) return;
        snap();
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            if ((c >>> 24) == 0) continue;
            int r = clamp(((c >> 16) & 255) * k), g = clamp(((c >> 8) & 255) * k), b = clamp((c & 255) * k);
            px[i] = (c & 0xFF000000) | r << 16 | g << 8 | b;
        }
        save();
    }
    private static int clamp(float v) { return Math.max(0, Math.min(255, Math.round(v))); }
    static void reset() { if (px == null) return; snap(); px = orig.clone(); save(); }

    // ------------------------------------------------------------------ files
    /** Writes the painted texture, or deletes it when it matches the original again. */
    private static void save() {
        List<String[]> l = items;
        if (l == null || sel < 0 || px == null) return;
        version++;
        changed = true;
        File f = file(l.get(sel)[0]);
        try {
            if (Arrays.equals(px, orig)) { f.delete(); return; }
            f.getParentFile().mkdirs();
            BufferedImage b = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            b.setRGB(0, 0, w, h, px, 0, w);
            ImageIO.write(b, "png", f);
        } catch (Exception e) { System.out.println("[Orbit] pack maker save: " + e); }
    }
    static boolean any() {
        File d = dir();
        if (!d.isDirectory()) return false;
        try (var s = Files.walk(d.toPath())) { return s.anyMatch(p -> p.toString().endsWith(".png")); } catch (Exception e) { return false; }
    }
    /** Tweaks.build: every painted texture into the pack. */
    static void copyInto(Path texRoot) throws Exception {
        Path d = dir().toPath();
        if (!Files.isDirectory(d)) return;
        List<Path> ps;
        try (var s = Files.walk(d)) { ps = s.filter(p -> p.toString().endsWith(".png")).toList(); }
        for (Path p : ps) {
            Path to = texRoot.resolve(d.relativize(p).toString().replace('\\', '/'));
            Files.createDirectories(to.getParent());
            Files.copy(p, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }
    /** A stand-alone pack in resourcepacks with just your painted items: share it or keep it. */
    static String export() {
        Path d = dir().toPath();
        if (!any()) return "Paint something first";
        File out = new File(Tweaks.packsDir(), "Orbit Painted.zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(out.toPath()))) {
            z.putNextEntry(new ZipEntry("pack.mcmeta"));
            z.write("{\n  \"pack\": {\n    \"description\": \"§fOrbit Painted §7· made in Orbit's Pack Maker\",\n    \"pack_format\": 75,\n    \"min_format\": 75,\n    \"max_format\": 75\n  }\n}\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            z.closeEntry();
            z.putNextEntry(new ZipEntry("pack.png"));
            ImageIO.write(Tweaks.packIcon(), "png", z);
            z.closeEntry();
            List<Path> ps;
            try (var s = Files.walk(d)) { ps = s.filter(p -> p.toString().endsWith(".png")).toList(); }
            for (Path p : ps) {
                z.putNextEntry(new ZipEntry("assets/minecraft/textures/" + d.relativize(p).toString().replace('\\', '/')));
                Files.copy(p, z);
                z.closeEntry();
            }
        } catch (Exception e) { return "Export failed: " + e.getMessage(); }
        return "Saved resourcepacks/Orbit Painted.zip";
    }
}
