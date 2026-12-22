package orbit.agent;

/**
 * Test only (-Dorbit.test.booth=pets,hats,...): the photo booth for the Wardrobe's pictures. With the Wardrobe open it puts on one
 * thing after the other, on an invisible player, before a black and then a white wall; scripts/booth.py makes the cut-outs.
 */
final class Booth {
    private Booth() {}
    static final boolean ON = System.getProperty("orbit.test.booth") != null;
    /** Tab, how many things, the slot in Pets.myCos, the preview's turn. */
    private static final int[][] TABS = { { 0, Pets.VARIANTS.length, 0, 20 }, { 1, 19, 4, 25 }, { 7, Pets.BACKS.length, 10, 205 }, { 2, Pets.WINGS.length, 5, 188 }, { 3, Pets.AURAS.length, 2, 12 }, { 4, Pets.HANDS.length, 3, 20 } };
    private static int at, value = -1, frames; private static boolean white; private static int exposure; private static long since;
    static int[] wear;
    static float yaw() { return TABS[at][3]; }

    private static boolean next() {
        String want = "," + System.getProperty("orbit.test.booth") + ",";   // value 0 is "None" everywhere but at the pets
        for (value++; at < TABS.length; at++, value = 1) if (want.contains("," + TABS[at][0] + ",") || want.equals(",all,")) if (value < TABS[at][1]) break;
        if (at >= TABS.length) { at = TABS.length - 1; System.out.println("[Orbit] booth done"); wear = null; return false; }
        wear = new int[] { 255, 1, 0, 0, 0, 0, 100, 0, 0, -1, 0, 0, 0, 0, 0 };
        wear[TABS[at][2]] = value; white = false; frames = 0; since = System.currentTimeMillis();
        return true;
    }
    private static boolean done;
    /** Once a frame while the Wardrobe is open. */
    static void step(Object client) throws Exception {
        if (done || !open) return;   // the Wardrobe is not up yet
        if (wear == null) { if (!next()) done = true; return; }
        frames++;
        if (System.currentTimeMillis() - since < 260 || frames < 4) return;
        if (TABS[at][0] == 3 || TABS[at][0] == 4) {   // light: several moments on black, booth.py lays them over each other
            shoot(client, "booth-" + TABS[at][0] + "-" + value + "-g" + exposure); frames = 0; since += 90;
            if (++exposure == 7) { exposure = 0; if (!next()) done = true; }
            return;
        }
        shoot(client, "booth-" + TABS[at][0] + "-" + value + (white ? "-w" : "-b"));
        frames = 0;
        if (!white) { white = true; since = 0; } else if (!next()) done = true;
    }
    static void shoot(Object client, String name) throws Exception {
        Object fb = Refl.method(client, "method_1522").invoke(client); java.io.File dir = (java.io.File) Refl.field(client, "field_1697").get(client);
        Class<?> rec = Class.forName("net.minecraft.class_318", false, client.getClass().getClassLoader());
        java.util.function.Consumer<Object> saved = t -> {};
        rec.getMethod("method_22690", java.io.File.class, String.class, Class.forName("net.minecraft.class_276", false, rec.getClassLoader()), int.class, java.util.function.Consumer.class)
                .invoke(null, dir, name + ".png", fb, 1, saved);
    }

    // Test only: -Dorbit.test.tour=hud,hud:3,cfg:fps,arrange,wardrobe:6,packs:1,ranked,clips,pause,none : opens one screen after the other and
    // takes a picture of each (screenshots/tour-<n>.png): every screen in one game.
    private static final String[] TOUR = System.getProperty("orbit.test.tour", "").split(",");
    private static final java.util.Random dice = new java.util.Random(7); private static final java.util.Map<String, Integer> seen = new java.util.HashMap<>(); private static int monkeys;
    private static int stop = -1; private static long stopAt; private static boolean shot;
    static void tour(Object client) throws Exception {
        long now = System.currentTimeMillis();
        if (TOUR[0].isEmpty() || client == null || stop >= TOUR.length || Refl.field(client, "field_1724").get(client) == null) return;
        if (stopAt == 0) { stopAt = now + 5000; return; }
        if (stop >= 0 && !shot && TOUR[stop].startsWith("monkey") && now < stopAt + 9000) {
            if (monkeys++ % 2 == 0) { String a = Modules.monkey(dice); if (a != null) seen.merge(a.replaceAll("\\d+$", ""), 1, Integer::sum); }
            return;
        }
        if (now < stopAt) return;
        if (!seen.isEmpty()) { System.out.println("[Orbit] tour monkey: " + monkeys / 2 + " tries, " + seen.values().stream().mapToInt(i -> i).sum() + " clicks on " + seen.size() + " different things"); seen.clear(); }
        if (stop >= 0 && !shot) { shoot(client, "tour-" + stop); shot = true; stopAt = now + 200; return; }
        if (++stop >= TOUR.length) { System.out.println("[Orbit] tour done"); return; }
        shot = false; stopAt = now + Long.getLong("orbit.test.stay", 1500);
        String[] p = TOUR[stop].split(":"); int n = p.length > 1 && p[1].matches("\\d+") ? Integer.parseInt(p[1]) : 0;
        HudEditor.close();
        switch (p[0]) {
            case "monkey" -> HudEditor.openFromMenu();
            case "hud", "find" -> { HudEditor.openFromMenu(); Modules.cat = n; if (p[0].equals("find")) Modules.query = p[1]; }
            case "cfg" -> { HudEditor.openFromMenu(); Modules.page(p[1]); }
            case "arrange" -> { HudEditor.openFromMenu(); HudEditor.panelHidden = true; HudEditor.selected = p.length > 1 ? p[1] : null; }
            case "wardrobe" -> { Wardrobe.open(); Wardrobe.tab = n; }
            case "packs" -> Looks.open(n);
            case "ranked" -> RankedView.open();
            case "clips" -> ClipsScreen.open();
            case "waypoints" -> Waypoints.openSettings(n);
            case "pause" -> PauseMenu.testOpen();
            default -> {}
        }
    }
    private static boolean open;
    static void wall(Object ctx) throws Exception { open = true; Hud.fillOn(ctx, 0, 0, Hud.width(), Hud.height(), white ? 0xFFFFFFFF : 0xFF000000); }
}
