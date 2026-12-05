package orbit.agent;

import java.lang.reflect.Method;

/**
 * Which kit you are fighting with, from your own inventory: crystal, mace, uhc, smp, nethpot, pot, axe or sword.
 * Ranked keeps a separate SR and tier per kit (Fight reads this when a fight starts).
 */
final class Kits {
    private Kits() {}

    static final String[] ALL = { "sword", "axe", "uhc", "pot", "nethpot", "smp", "crystal", "mace" };
    static final String[] NAMES = { "Sword", "Axe", "UHC", "Pot", "NethPot", "SMP", "Crystal", "Mace" };
    // the matching mode keys on the tier lists (PvPTiers / SubTiers / PvPHQ use different names for a few)
    static final String[][] MODES = { { "sword" }, { "axe" }, { "uhc" }, { "pot" }, { "nethop", "neth_pot", "netherite_pot", "nethpot" }, { "smp", "diamond_smp", "dia_smp" }, { "vanilla", "crystal" }, { "mace", "spear_mace" } };

    static String name(String kit) { for (int i = 0; i < ALL.length; i++) if (ALL[i].equals(kit)) return NAMES[i]; return "Other"; }
    static String[] modes(String kit) { for (int i = 0; i < ALL.length; i++) if (ALL[i].equals(kit)) return MODES[i]; return new String[0]; }

    private static Method inventory, invSize, invGet, getItem, isEmpty;

    /** The kit from the items you carry (all slots, armour and offhand included). */
    static String detect(Object player) {
        try {
            if (inventory == null) {
                ClassLoader cl = player.getClass().getClassLoader();
                Class<?> p = Class.forName("net.minecraft.class_1657", false, cl), inv = Class.forName("net.minecraft.class_1661", false, cl), st = Class.forName("net.minecraft.class_1799", false, cl);
                inventory = p.getMethod("method_31548"); invSize = inv.getMethod("method_5439"); invGet = inv.getMethod("method_5438", int.class);
                getItem = st.getMethod("method_7909"); isEmpty = st.getMethod("method_7960");
            }
            Object inv = inventory.invoke(player);
            StringBuilder all = new StringBuilder();
            int n = (Integer) invSize.invoke(inv);
            for (int i = 0; i < n; i++) {
                Object s = invGet.invoke(inv, i);
                if (s != null && !(Boolean) isEmpty.invoke(s)) all.append(' ').append(getItem.invoke(s));
            }
            return classify(all.toString());
        } catch (Throwable t) { return "other"; }
    }

    /** The rules, on the item ids found (kept apart so they can be checked without the game). */
    static String classify(String items) {
        boolean crystal = items.contains("end_crystal"), mace = items.contains("minecraft:mace") || items.contains(" mace");
        boolean bucket = items.contains("lava_bucket") || items.contains("water_bucket"), bow = items.contains("bow");
        boolean totem = items.contains("totem_of_undying"), pearl = items.contains("ender_pearl"), splash = items.contains("splash_potion");
        boolean neth = items.contains("netherite_chestplate") || items.contains("netherite_helmet"), shield = items.contains("shield");
        boolean axe = items.matches("(?s).*(?<!pick)axe.*") && !items.contains("pickaxe ") || items.contains("_axe");
        boolean sword = items.contains("_sword");
        if (crystal) return "crystal";
        if (mace) return "mace";
        if (bucket && bow) return "uhc";
        if (totem && pearl) return "smp";
        if (splash) return neth ? "nethpot" : "pot";
        if (axe && shield) return "axe";
        if (sword) return "sword";
        if (axe) return "axe";
        return "other";
    }

    /** Self-check: java -cp stutter-agent.jar orbit.agent.Kits */
    public static void main(String[] a) {
        check(classify(" minecraft:diamond_sword minecraft:golden_apple").equals("sword"), "sword");
        check(classify(" minecraft:diamond_axe minecraft:shield minecraft:diamond_sword").equals("axe"), "axe");
        check(classify(" minecraft:diamond_sword minecraft:lava_bucket minecraft:bow minecraft:cobweb").equals("uhc"), "uhc");
        check(classify(" minecraft:diamond_sword minecraft:splash_potion").equals("pot"), "pot");
        check(classify(" minecraft:netherite_sword minecraft:splash_potion minecraft:netherite_chestplate").equals("nethpot"), "nethpot");
        check(classify(" minecraft:netherite_sword minecraft:totem_of_undying minecraft:ender_pearl").equals("smp"), "smp");
        check(classify(" minecraft:end_crystal minecraft:obsidian minecraft:totem_of_undying").equals("crystal"), "crystal");
        check(classify(" minecraft:mace minecraft:wind_charge").equals("mace"), "mace");
        check(classify(" minecraft:netherite_pickaxe minecraft:netherite_sword").equals("sword"), "pickaxe is not an axe");
        System.out.println("ok");
    }
    private static void check(boolean ok, String w) { if (!ok) throw new AssertionError(w); }
}
