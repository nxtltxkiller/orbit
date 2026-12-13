package orbit.agent;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.WeakHashMap;

/**
 * Styles widget labels (buttons, sliders, cycle buttons) with Orbit's menu theme: the font from
 * the Orbit menu pack and a text colour matched to the chosen background, white on hover.
 * StutterAgent routes ClickableWidget.drawTextWithMargin's Text argument through label().
 *
 * The theme comes from config/orbit/theme.properties in the game folder, written by Orbit before
 * each launch: font=orbit:menu (empty = keep Minecraft's), label=RRGGBB, hover=RRGGBB.
 * Minecraft classes live in Fabric's class loader, so everything here goes through reflection
 * with 1.21.11 intermediary names; any failure switches the styling off and the game carries on.
 */
public final class Menu {
    private Menu() {}

    private static volatile boolean ready, failed;
    private static Method copy, fillStyle, isSelected;
    private static Field active;
    // Style objects: [0..2] with the menu font (normal, hover, disabled), [3..5] colour only.
    private static final Object[] styles = new Object[6];
    private static final Map<Object, Object[]> cache = new WeakHashMap<>();
    // The font is only used while Minecraft has it loaded. When a resource reload fails (a server
    // pack crashing VulkanMod, say), Minecraft drops every pack, the font goes with it, and labels
    // styled with it would show as empty boxes.
    private static Object fontId, fontStorages;

    public static Object label(Object text, Object widget) {
        if (failed || text == null) return text;
        try {
            if (!ready) init(text.getClass().getClassLoader());
            if (styles[0] == null) return text;
            boolean on = active.getBoolean(widget);
            boolean hot = on && (Boolean) isSelected.invoke(widget);
            int slot = (!on ? 2 : hot ? 1 : 0) + (fontLoaded() ? 0 : 3);
            Object[] styled;
            synchronized (cache) {
                styled = cache.computeIfAbsent(text, t -> new Object[6]);
            }
            if (styled[slot] == null) styled[slot] = fillStyle.invoke(copy.invoke(text), styles[slot]);
            return styled[slot];
        } catch (Throwable t) {
            failed = true;
            System.out.println("[Orbit] menu theme off: " + t);
            return text;
        }
    }

    private static synchronized void init(ClassLoader cl) throws Exception {
        if (ready) return;
        Properties p = new Properties();
        Path file = Path.of("config", "orbit", "theme.properties");
        if (Files.exists(file)) try (InputStream in = Files.newInputStream(file)) { p.load(in); }

        Class<?> text = Class.forName("net.minecraft.class_2561", false, cl);
        Class<?> mutable = Class.forName("net.minecraft.class_5250", false, cl);
        Class<?> styleC = Class.forName("net.minecraft.class_2583", false, cl);
        Class<?> widget = Class.forName("net.minecraft.class_339", false, cl);
        copy = text.getMethod("method_27661");
        fillStyle = mutable.getMethod("method_27696", styleC);
        isSelected = widget.getMethod("method_25367");
        active = widget.getField("field_22763");

        Object plain = styleC.getField("field_24360").get(null);   // Style.EMPTY
        Object base = plain;
        String font = p.getProperty("font", "").trim();
        if (!font.isEmpty()) {
            Class<?> id = Class.forName("net.minecraft.class_2960", false, cl);
            Class<?> source = Class.forName("net.minecraft.class_11719", false, cl);
            Class<?> fontSource = Class.forName("net.minecraft.class_11719$class_11721", false, cl);
            fontId = id.getMethod("method_60654", String.class).invoke(null, font);
            Constructor<?> make = fontSource.getConstructor(id);
            base = styleC.getMethod("method_27704", source).invoke(base, make.newInstance(fontId));
            fontBase = base;
            iconStyle = styleC.getMethod("method_27704", source).invoke(plain, make.newInstance(id.getMethod("method_60654", String.class).invoke(null, "orbit:icons")));
            // MinecraftClient.fontManager.fontStorages: the fonts loaded right now.
            Class<?> mc = Class.forName("net.minecraft.class_310", false, cl);
            Field fmf = mc.getDeclaredField("field_1708"); fmf.setAccessible(true);   // fontManager is private
            Object fm = fmf.get(mc.getMethod("method_1551").invoke(null));
            Field storages = fm.getClass().getDeclaredField("field_2259");
            storages.setAccessible(true);
            fontStorages = storages.get(fm);
        }
        Method withColor = styleC.getMethod("method_36139", int.class);
        String label = p.getProperty("label"), hot = p.getProperty("hover");
        styles[0] = color(withColor, base, label);  styles[1] = color(withColor, base, hot);  styles[2] = base;   // disabled keeps Minecraft's grey
        styles[3] = color(withColor, plain, label); styles[4] = color(withColor, plain, hot); styles[5] = plain;
        if (font.isEmpty() && label == null) styles[0] = null;   // no theme: leave labels alone
        ready = true;
        System.out.println("[Orbit] menu theme: font " + (font.isEmpty() ? "Minecraft" : font) + ", label #" + p.getProperty("label", "-"));
    }

    /** The menu font's style (Poppins) for Orbit's own menus, or null when the theme has no font or it isn't loaded. */
    static Object font() {
        // Joining a world straight from Orbit draws no Minecraft button first, so load the theme here too.
        if (!ready && !failed) try { init(Hud.client().getClass().getClassLoader()); } catch (Throwable t) { failed = true; System.out.println("[Orbit] menu theme off: " + t); }
        return fontBase != null && fontLoaded() ? fontBase : null;
    }
    /** The style that draws U+E000 as the Orbit planet logo (font orbit:icons, in Orbit's resource pack), or null. */
    static Object icons() { font(); return iconStyle != null && fontLoaded() ? iconStyle : null; }
    private static Object iconStyle;
    private static Object fontBase;

    private static boolean fontLoaded() {
        if (fontId == null) return false;
        long now = System.nanoTime();   // asked for every text width: the answer is kept 1 s (a resource reload re-checks within a second)
        if (loadedAt != 0 && now - loadedAt < 1_000_000_000L) return loadedMemo;
        try { loadedMemo = ((Map<?, ?>) fontStorages).containsKey(fontId); } catch (Throwable t) { loadedMemo = false; }
        loadedAt = now == 0 ? 1 : now;
        return loadedMemo;
    }
    private static volatile boolean loadedMemo; private static volatile long loadedAt;

    private static Object color(Method withColor, Object base, String hex) throws Exception {
        if (hex == null || hex.isBlank()) return base;
        return withColor.invoke(base, Integer.parseInt(hex.trim().replace("#", ""), 16));
    }
}
