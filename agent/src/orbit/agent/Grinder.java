package orbit.agent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Orbit Grinder (F9): an optional survival helper, separate from the PvP bot (F8), with the same lock (singleplayer and
 * the servers in ai.properties: servers=, or grinder.servers= for the grinder alone). It works even when Orbit was launched
 * with "No bot". It works through its steps in order; F9 again stops it.
 *  1 SCAN    every villager with a job (no unemployed, nitwits or babies) within grinder.range blocks: Baritone walks it over, it opens their trades and notes what
 *            each one buys and sells (config/orbit/grinder-villagers.txt, and a summary in chat);
 *  2 STRING  /str (the server's string kit, grinder.stringCommand), then the villagers that buy string, up to its
 *            emerald goal (grinder.emeralds; server villagers often never lock): emeralds, and the XP each trade pays;
 *  3 BOOKS   every enchanted book its gear still needs (each piece's list below, grinder.enchants.<piece> to change it;
 *            Unbreaking and Mending once per piece), one at a time (a shift-click buys a dozen off an infinite villager),
 *            back to STRING when short of emeralds;
 *  4 MINE    diamonds (grinder.diamonds: 29, the armour, a sword and an axe): first out of the chests within 16 blocks
 *            of where it started (and an iron/diamond/netherite pickaxe if it has none), then Baritone strip mines at
 *            grinder.mineY (-58) with that pickaxe, taking only the ores it can see (Baritone's legitMine);
 *  5 WOOD    one log (Baritone) when it has no sticks or planks, for the sword's and axe's handles;
 *  6 CRAFT   planks, sticks, a diamond helmet, chestplate, leggings, boots, sword and axe at the nearest crafting table;
 *  7 ANVIL   every book onto a piece it fits, at the nearest anvil, if its XP covers the cost (short: back to string
 *            trades, which pay XP; "Too Expensive" is skipped);
 *  8 STORE   the finished gear into the nearest chest with room (spare books and diamonds stay on it for the next set),
 *            then the next set (grinder.sets, 0: until F9);
 *  9 CHEST   every chest within 16 blocks full: Baritone chops 2 logs, it crafts a chest and places it, back to STORE.
 * Always, before its step: a monster it can see within 3.5 blocks gets fought (fully charged swings), it eats when hungry,
 * and it stops if it dies. Baritone breaks and places nothing at its base, only while strip mining (Baritone's mob
 * avoidance on, the shaft over its head sealed as it digs down), chopping or 24+ blocks away, and never beds, storage or
 * villager workstations (all of Baritone's settings back as they were on F9 off).
 * A trade or craft that gives nothing in half a second (the first one after opening sometimes sticks) closes the screen
 * and opens it again; three times stuck and it moves on.
 * Everything goes through reflection with 1.21.11 intermediary names (Baritone's API by name); a failure stops the
 * grinder, never the game.
 */
public final class Grinder {
    private Grinder() {}
    static final int KEY = 298;   // F9

    private enum Step { SCAN, STRING, BOOKS, MINE, WOOD, CRAFT, ANVIL, STORE, CHEST, DONE }

    // What each piece wants (grinder.enchants.<piece>=a,b,c to change it).
    private static final Map<String, String> WANTS = new LinkedHashMap<>();
    static {
        WANTS.put("helmet", "protection,unbreaking,mending,respiration,aqua_affinity");
        WANTS.put("chestplate", "protection,unbreaking,mending");
        WANTS.put("leggings", "protection,unbreaking,mending,swift_sneak");
        WANTS.put("boots", "protection,unbreaking,mending,feather_falling,depth_strider");
        WANTS.put("sword", "sharpness,unbreaking,mending,fire_aspect,looting,sweeping_edge");
        WANTS.put("axe", "sharpness,efficiency,unbreaking,mending");
    }
    private enum Visit { WALK, OPEN, ACT }

    private static boolean on, ready, failed;
    private static Step step = Step.SCAN;
    private static String status = "", blocked;
    private static long lastToggle;

    // A villager's trades as last seen: index, what it takes (1 or 2 items), what it gives, enchantment, locked.
    private record Offer(int index, String buy, int buyN, String buy2, int buy2N, String sell, int sellN, String ench, boolean locked) {}
    private static final Map<Integer, String> professions = new LinkedHashMap<>();   // entity id -> profession
    private static final Map<Integer, List<Offer>> offers = new LinkedHashMap<>();
    private static final ArrayDeque<Integer> queue = new ArrayDeque<>();
    private static final Set<Integer> stuck = new TreeSet<>();   // villagers whose trades kept sticking (this step)
    private static final Set<Integer> unreachable = new TreeSet<>();   // villagers Baritone couldn't get to (this run)
    private static final Set<String> fullChests = new TreeSet<>();     // "x y z" of chests it found full (this run)
    private static int sets;                                           // sets stored this run

    // The villager being visited.
    private static Integer target;
    private static Visit visit;
    private static int waited, strTries, lastStr, mineWatch, stringNeed = 1;   // stringNeed: what one string trade takes
    private static long clock;

    /** F9, from HudEditor.key. */
    static void toggle() {
        long now = System.currentTimeMillis();
        if (now - lastToggle < 300) return;
        lastToggle = now;
        if (!on && Ai.isOn()) { say("Turn the PvP bot off first (F8): they would fight over your controls."); return; }
        on = !on;
        if (on) {
            step = Step.SCAN; queue.clear(); offers.clear(); professions.clear(); stuck.clear(); skipped.clear(); skippedRecipes.clear(); noSecond.clear();
            unreachable.clear(); fullChests.clear(); known.clear(); sets = 0; lootState = 0; hadPick = false; base = null; eating = fighting = 0; groundY = Integer.MAX_VALUE;
            target = null; blockAt = null; strTries = 0; stringNeed = 1; afterString = Step.BOOKS; afterAnvil = Step.STORE; stringFailed = false;
            gridFilled = anvilLoaded = false; storePasses = 0;
            say("Grinder on: checking every villager's trades first.");
        }
        else { try { stopAll(); } catch (Throwable ignored) {} say("Grinder off."); }
    }

    static boolean isOn() { return on; }

    /** The HUD line (always shown while it runs, like the PvP bot's). */
    static String label() {
        if (!on) return null;
        if (blocked != null) return "Grinder off here: " + blocked + "  (F9)";
        return "Grinder: " + status + "  (F9 to stop)";
    }

    /** Every client tick, from Fight.tick. */
    static void tick(Object me, Object world) {
        if (!on || failed) return;
        clock++;
        try {
            if (!ready) init();
            blocked = Ai.allowed() || Ai.listed("grinder.servers") ? null : "singleplayer and your own servers only";
            if (blocked != null) return;
            digNow = false;   // set by the steps that strip mine or chop this tick
            if (safety(me, world)) return;   // a mob, hunger or death comes first
            switch (step) {
                case SCAN -> scan(me, world);
                case STRING -> string(me, world);
                case BOOKS -> books(me, world);
                case MINE -> mine(me, world);
                case WOOD -> wood(me);
                case CRAFT -> craft(me, world);
                case ANVIL -> anvil(me, world);
                case STORE -> store(me, world);
                case CHEST -> chest(me, world);
                case DONE -> { status = "done"; }
            }
            baritoneMode(digNow || far(me));
        } catch (Throwable t) {
            failed = true;
            Throwable c = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            System.out.println("[Orbit] Grinder stopped after an error: " + c);
            c.printStackTrace(System.out);
            try { stopAll(); say("Grinder stopped after an error: " + c); } catch (Throwable ignored) {}
            on = false;
        }
    }

    // ------------------------------------------------------------------ 1 SCAN
    private static void scan(Object me, Object world) throws Exception {
        if (queue.isEmpty() && target == null && offers.isEmpty()) {
            double range = num(props().getProperty("grinder.range", "48"), 48);
            List<double[]> found = new ArrayList<>();   // {id, distance}
            for (Object e : (Iterable<?>) entities.invoke(world))
                if (villagerClass.isInstance(e) && !(Boolean) isBaby.invoke(e) && !prof(e).matches("none|nitwit")) {   // no job, no trades
                    double d = dist(me, e);
                    if (d <= range) found.add(new double[] {(Integer) entityId.invoke(e), d});
                }
            found.sort((a, b) -> Double.compare(a[1], b[1]));
            for (double[] f : found) queue.add((int) f[0]);
            base = feet(me);
            for (String n : new String[] {"crafting_table", "anvil", "chest"}) { int[] p = findBlock(me, world, n); if (p != null) known.put(n, p); }   // its base, before it wanders
            if (queue.isEmpty()) { say("No villagers with a job within " + (int) range + " blocks."); next(Step.MINE); return; }
            say("Found " + queue.size() + " villagers with a job. Checking their trades.");
        }
        if (target == null) {
            if (queue.isEmpty()) { report(); next(Step.MINE); return; }   // gear first, so books go straight onto it
            begin(queue.poll());
        }
        status = "checking villager " + (offers.size() + 1) + " of " + (offers.size() + queue.size() + 1);
        if (visitStep(me, world)) {   // the trade screen is open: note it all, close, on to the next
            offers.put(target, readOffers());
            closeScreen(me);
            target = null;
        }
    }

    // ------------------------------------------------------------------ 2 STRING
    private static void string(Object me, Object world) throws Exception {
        if (afterString == Step.ANVIL && xpLevel.getInt(me) >= needLevel) { closeIfOpen(me); next(Step.ANVIL); return; }   // enough XP now
        // Server villagers often never lock (infinite trades): it stops at its emerald goal, not when they run out.
        int goal = (int) num(props().getProperty("grinder.emeralds", "64"), 64);
        if (afterString == Step.BOOKS && count(me, "minecraft:emerald") >= goal) { closeIfOpen(me); say("Got " + goal + " emeralds."); next(Step.BOOKS); return; }
        if (target == null) {
            Integer buyer = firstVillager(o -> o.buy().equals("minecraft:string") && !o.locked());   // (stuck ones left out)
            if (buyer == null) { say("No villager buys string any more (all locked or none). Emeralds: " + count(me, "minecraft:emerald") + "."); next(afterString); return; }
            if (count(me, "minecraft:string") < stringNeed) {   // not enough for one trade: the server's string kit
                if (clock - lastStr < 100) { status = "waiting for /" + strCommand(); return; }
                if (++strTries > 3) { say("/" + strCommand() + " gave no string after 3 tries (inventory full?)."); stringFailed = true; next(afterString); return; }
                lastStr = (int) clock;
                command(strCommand());
                status = "/" + strCommand();
                return;
            }
            strTries = 0; stringFailed = false;
            begin(buyer);
        }
        status = "trading string for emeralds (" + count(me, "minecraft:emerald") + ")";
        if (!visitStep(me, world)) return;
        List<Offer> now = readOffers();
        offers.put(target, now);
        Offer o = now.stream().filter(x -> x.buy().equals("minecraft:string") && !x.locked()).findFirst().orElse(null);
        if (o != null) stringNeed = o.buyN();
        if (o == null || count(me, "minecraft:string") < stringNeed) { closeScreen(me); target = null; return; }   // locked or too little: next one, or more /str
        trade(me, o, false);   // as many as a shift-click takes, a tick; the screen stays open
    }

    // ------------------------------------------------------------------ 3 BOOKS
    private static final Set<String> noSecond = new TreeSet<>();   // books it can't buy: the villager also wants something it lacks

    private static void books(Object me, Object world) throws Exception {
        // Down to 3 free slots: the books it has go onto the gear first (that frees their slots), then back here.
        if (freeSlots(me) <= 3 && anvilPair(me) != null) { closeIfOpen(me); say("Inventory nearly full: enchanting what it has first."); afterAnvil = Step.BOOKS; next(Step.ANVIL); return; }
        if (target == null) {
            Integer seller = firstVillager(o -> !o.locked() && wantedBook(me, o) != null);
            if (seller == null) { say("Books done: " + bookSummary(me) + ". Enchanting."); afterAnvil = Step.STORE; next(Step.ANVIL); return; }
            begin(seller);
        }
        status = "buying enchanted books (" + count(me, "minecraft:emerald") + " emeralds)";
        if (!visitStep(me, world)) return;
        List<Offer> now = readOffers();
        offers.put(target, now);
        for (Offer o : now) {
            if (o.locked()) continue;
            String w = wantedBook(me, o);
            if (w == null) continue;
            if (purse(me, o.buy()) < o.buyN()) {   // short of emeralds: back to string (unless string just failed: no loop)
                closeScreen(me); target = null;
                if (stringFailed) { say("Can't get more string: enchanting what it has."); afterAnvil = Step.STORE; next(Step.ANVIL); return; }
                say("Need " + o.buyN() + " emeralds for " + w + ": back to string.");
                afterString = Step.BOOKS; next(Step.STRING); return;
            }
            if (!o.buy2().isEmpty() && purse(me, o.buy2()) < o.buy2N()) { noSecond.add(w); say("Skipping " + w + ": it also wants " + o.buy2N() + " " + o.buy2().replace("minecraft:", "") + "."); continue; }
            status = "buying " + w.replace('_', ' ') + " (" + needed(me, w) + " more)";
            trade(me, o, true);   // one book; counts only once it's really in the inventory
            return;
        }
        closeScreen(me); target = null;   // nothing more here
    }

    /** The enchantment of a book offer its gear still needs, or null. */
    private static String wantedBook(Object me, Offer o) {
        if (!o.sell().equals("minecraft:enchanted_book")) return null;
        for (String piece : WANTS.keySet()) for (String e : wants(piece))
            if (o.ench().contains("minecraft:" + e + "]") && !noSecond.contains(e) && needed(me, e) > 0) return e;
        return null;
    }

    private static String[] wants(String piece) { return props().getProperty("grinder.enchants." + piece, WANTS.get(piece)).replace(" ", "").split(","); }

    /** Books of that enchantment it still needs: one per piece that wants it and doesn't have it yet, less the books of
     *  it already in the inventory. */
    private static int needed(Object me, String e) {
        int want = 0;
        try {
            for (String piece : WANTS.keySet()) {
                if (!java.util.Arrays.asList(wants(piece)).contains(e)) continue;
                int slot = findSlot(me, "minecraft:diamond_" + piece);
                if (slot >= 0 && ench(getStack.invoke(inventory.invoke(me), slot), enchantmentsType).contains("minecraft:" + e + "]")) continue;   // already on it
                want++;
            }
            Object inv = inventory.invoke(me);
            for (int i = 0; i < 36; i++) {
                Object s = getStack.invoke(inv, i);
                if ("minecraft:enchanted_book".equals(id(s)) && ench(s, storedEnchantments).contains("minecraft:" + e + "]")) want -= n(s);
            }
        } catch (Exception ignored) {}
        return want;
    }

    /** The inventory's count plus the open trade screen's two payment slots (picking a trade moves the payment there). */
    private static int purse(Object me, String item) throws Exception {
        int n = count(me, item);
        Object h = merchant();
        if (h != null) for (int s = 0; s < 2; s++) { Object st = slotStack.invoke(getSlot.invoke(h, s)); if (item.equals(id(st))) n += n(st); }
        return n;
    }

    private static String bookSummary(Object me) throws Exception {
        Map<String, Integer> have = new java.util.TreeMap<>();
        Object inv = inventory.invoke(me);
        for (int i = 0; i < 36; i++) {
            Object s = getStack.invoke(inv, i);
            if (!"minecraft:enchanted_book".equals(id(s))) continue;
            for (String name : enchName(ench(s, storedEnchantments)).replaceAll("[\\[\\] ]", "").split(",")) if (!name.isEmpty()) have.merge(name, n(s), Integer::sum);
        }
        return have.isEmpty() ? "none on offer" : have.toString();
    }

    // ------------------------------------------------------------------ trading (with the stuck-trade retry)
    private static int tradeTicks, tradeTries, tradeHad;

    /** One go at trade o. Nothing new in 10 ticks: close, open again and retry (the first trade after opening sometimes
     *  sticks); stuck 3 times and that villager is left out for this step. */
    private static void trade(Object me, Offer o, boolean one) throws Exception {
        int now = count(me, o.sell());
        if (tradeTicks == 0) tradeHad = now;
        if (now > tradeHad) { tradeHad = now; tradeTicks = 1; tradeTries = 0; }   // it worked: keep going
        if (++tradeTicks > 10) {
            closeScreen(me); visit = Visit.OPEN; waited = 0; tradeTicks = 0;
            if (++tradeTries >= 3) { say("That trade keeps sticking: moving on."); stuck.add(target); target = null; tradeTries = 0; }
            return;
        }
        take(me, o.index(), one);
    }

    // ------------------------------------------------------------------ 4 MINE
    private static int lootState;   // the chests by its villagers, each set: 0 to check, 1 checking, 2 done
    private static boolean hadPick;
    private static int[] base;      // where it started (its villagers, anvil, chests)
    private static final ArrayDeque<int[]> lootQueue = new ArrayDeque<>();

    private static void mine(Object me, Object world) throws Exception {
        int want = (int) num(props().getProperty("grinder.diamonds", "29"), 29), have = count(me, "minecraft:diamond");
        Object b = baritone();
        if (have >= want) { cancel(b); say("Got " + have + " diamonds."); next(Step.WOOD); return; }
        if (lootState < 2) { loot(me, world); return; }   // diamonds from its chests first
        boolean pick = findPick(me);
        if (!pick && hadPick) { hadPick = false; lootState = 0; cancel(b); say("Pickaxe broke: checking the chests for another."); return; }
        if (!pick) { say("Need " + (want - have) + " more diamonds but no iron, diamond or netherite pickaxe (on it or in the chests by the villagers): put one in. Stopping."); next(Step.DONE); return; }
        hadPick = true;
        status = "strip mining for diamonds (" + have + " / " + want + ")";
        dig();   // Baritone strip mines at grinder.mineY, taking the ores it actually sees (legitMine)
        bset("legitMineYLevel", String.valueOf((int) num(props().getProperty("grinder.mineY", "-58"), -58)));
        seal(me, world);
        if (!(Boolean) isPathing.invoke(pathing.invoke(b)) && ++mineWatch % 40 == 1)   // (re)start it when it goes idle
            mineByName.invoke(mineProcess.invoke(b), want, new String[] {"diamond_ore", "deepslate_diamond_ore"});   // want: Baritone counts the whole inventory
    }

    /** Every chest within 16 blocks of where it started, nearest first: its diamonds, and a pickaxe if it has none. */
    private static void loot(Object me, Object world) throws Exception {
        if (lootState == 0) {
            int[] c = base != null ? base : feet(me);
            List<int[]> all = findBlocks(world, c, "chest");
            all.sort(java.util.Comparator.comparingInt(p -> (p[0] - c[0]) * (p[0] - c[0]) + (p[1] - c[1]) * (p[1] - c[1]) + (p[2] - c[2]) * (p[2] - c[2])));
            lootQueue.clear(); lootQueue.addAll(all); lootState = 1; blockAt = null;
        }
        if (blockAt == null) {
            if (lootQueue.isEmpty()) { closeIfOpen(me); lootState = 2; say("Chests checked: " + count(me, "minecraft:diamond") + " diamonds."); return; }
            blockAt = lootQueue.poll(); waited = 0;
        }
        status = "checking the chests for diamonds";
        Object h = openBlock(me, world, "chest", containerClass, Step.MINE);
        if (h == null) return;
        int sid = syncId.getInt(h), slots = (Integer) getRows.invoke(h) * 9;
        boolean pick = findPick(me), wood = countLike(me, P) + 4 * countLike(me, L) >= 16, food = foodSlot(me) >= 0;   // wood: a chest and handles, without chopping
        for (int s = 0; s < slots; s++) {
            Object st = slotStack.invoke(getSlot.invoke(h, s));
            String id = id(st);
            boolean p = !pick && id.matches("minecraft:(iron|diamond|netherite)_pickaxe"), w = !wood && (id.endsWith(P) || id.endsWith(L)), f = !food && isFood(st);
            if (p || w || f || id.equals("minecraft:diamond")) { click(sid, s, 0, quickMove); pick |= p; wood |= w; food |= f; }
        }
        closeScreen(me); blockAt = null;
    }

    private static boolean findPick(Object me) throws Exception {
        Object inv = inventory.invoke(me);
        for (int i = 0; i < 36; i++) if (id(getStack.invoke(inv, i)).matches("minecraft:(iron|diamond|netherite)_pickaxe")) return true;
        return false;
    }

    // ------------------------------------------------------------------ Baritone's settings while it runs
    // Walking about the base (villagers, chests, anvil) it breaks and places nothing; only strip mining and chopping may,
    // and even then never these (beds, storage, every villager workstation). All back as they were when it stops.
    private static final String COLORS = "white,orange,magenta,light_blue,yellow,lime,pink,gray,light_gray,cyan,purple,blue,brown,green,red,black";
    private static final String PROTECT = "chest,trapped_chest,barrel,ender_chest,shulker_box,lectern,composter,blast_furnace,smoker,cartography_table,"
        + "brewing_stand,cauldron,water_cauldron,fletching_table,smithing_table,stonecutter,loom,grindstone,furnace,crafting_table,anvil,chipped_anvil,"
        + "damaged_anvil,enchanting_table,bell,beacon,hopper," + COLORS.replace(",", "_bed,") + "_bed," + COLORS.replace(",", "_shulker_box,") + "_shulker_box";
    private static boolean digNow, protectSet;
    private static final Map<Object, Object> saved = new LinkedHashMap<>();   // Baritone setting -> its value before the grinder

    private static void baritoneMode(boolean dig) throws Exception {
        if (!protectSet) { bset("blocksToDisallowBreaking", PROTECT); protectSet = true; }
        bset("allowBreak", String.valueOf(dig)); bset("allowPlace", String.valueOf(dig));
        bset("legitMine", String.valueOf(dig && step == Step.MINE));
        bset("avoidance", String.valueOf(dig));   // its paths keep clear of mobs
    }

    /** This tick digs (strip mining, chopping): on before Baritone gets the order, which it checks straight away. */
    private static void dig() throws Exception { digNow = true; baritoneMode(true); }

    /** Away from its base (24+ blocks off or 8+ down): there it may dig, so it can find its way back up. */
    private static boolean far(Object me) throws Exception {
        if (base == null) return false;
        int[] f = feet(me);
        return Math.hypot(f[0] - base[0], f[2] - base[2]) > 24 || f[1] < base[1] - 8;
    }

    // ------------------------------------------------------------------ staying alive (every tick, before its step)
    // A monster it can see within 3.5 blocks: Baritone stops, it faces it and swings only fully charged (the knockback keeps
    // it off); endermen and zombified piglins are left alone. 7 drumsticks or fewer with food on it: it eats. Dead: it stops.
    private static int eating, fighting, groundY = Integer.MAX_VALUE;
    private static final String NOT_FOOD = "minecraft:(golden_apple|enchanted_golden_apple|rotten_flesh|spider_eye|poisonous_potato|pufferfish|chorus_fruit|suspicious_stew)";

    private static boolean safety(Object me, Object world) throws Exception {
        if ((Boolean) isDead.invoke(me)) {
            int[] f = feet(me);
            say("Died at " + f[0] + " " + f[1] + " " + f[2] + ": stopping.");
            on = false; stopAll(); return true;
        }
        Object inv = inventory.invoke(me), use = useKey.get(Fight.options);
        if (eating > 0) {
            if (++eating > 45 || eating > 4 && !(Boolean) Fight.usingItem.invoke(me)) { setPressed.invoke(use, false); eating = 0; return false; }
            setPressed.invoke(use, true);
            return true;
        }
        if (handlerOpen() != null) return false;   // trading, crafting, the anvil: those first
        Object mob = monster(me, world);
        if (mob != null) {
            if (fighting++ == 0) cancel(baritone());
            double dx = Fight.num(Fight.getX, mob) - Fight.num(Fight.getX, me), dz = Fight.num(Fight.getZ, mob) - Fight.num(Fight.getZ, me);
            double dy = Fight.num(Fight.eyeY, mob) - Fight.num(Fight.eyeY, me);
            setYaw.invoke(me, (float) Math.toDegrees(Math.atan2(-dx, dz)));
            setPitch.invoke(me, (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))));
            if ((Float) Fight.cooldown.invoke(me, 0f) >= 0.95f) { attackEntity.invoke(im(), me, mob); swingHand.invoke(me, mainHand); }
            status = "fighting a mob";
            return true;
        }
        fighting = 0;
        if ((Integer) foodLevel.invoke(hunger.invoke(me)) > 14) return false;
        int f = foodSlot(me);
        if (f < 0) return false;
        if (f >= 9) {   // into a free hotbar slot first (never over its pickaxe)
            int bar = freeHotbar(inv);
            if (bar >= 0) clickSlot.invoke(im(), syncId.getInt(playerHandler.get(me)), f, bar, swap, me);
            return bar >= 0;
        }
        cancel(baritone());
        setSelected.invoke(inv, f); setPressed.invoke(use, true);
        eating = 1; status = "eating";
        return true;
    }

    private static Object monster(Object me, Object world) throws Exception {
        Object best = null;
        double bestD = 3.5;
        for (Object e : (Iterable<?>) entities.invoke(world)) {
            if (!monsterClass.isInstance(e) || endermanClass.isInstance(e) || zPiglinClass.isInstance(e) || !(Boolean) Fight.alive.invoke(e)) continue;
            double d = dist(me, e);
            if (d <= bestD && (Boolean) canSee.invoke(me, e)) { bestD = d; best = e; }   // none through walls
        }
        return best;
    }

    private static boolean isFood(Object stack) {
        try { return component.invoke(stack, foodType) != null && !id(stack).matches(NOT_FOOD); } catch (Exception e) { return false; }
    }
    private static int foodSlot(Object me) throws Exception {
        Object inv = inventory.invoke(me);
        for (int i = 0; i < 36; i++) if (isFood(getStack.invoke(inv, i))) return i;
        return -1;
    }
    private static int freeHotbar(Object inv) throws Exception {
        for (int i = 0; i < 9; i++) if ("minecraft:air".equals(id(getStack.invoke(inv, i)))) return i;
        return -1;
    }

    /** Digging straight down: a block in the shaft just over its head, so nothing follows it down. */
    private static void seal(Object me, Object world) throws Exception {
        if (!(Boolean) Fight.onGround.invoke(me)) return;
        int[] f = feet(me);
        boolean down = f[1] < groundY;
        groundY = f[1];
        int[] p = {f[0], f[1] + 2, f[2]};
        if (!down || !blockIs(world, p, "air")) return;
        for (int[] s : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {   // a 1x1 shaft, not a cave
            int[] n = {p[0] + s[0], p[1], p[2] + s[1]};
            if (blockIs(world, n, "air") || blockIs(world, n, "water") || blockIs(world, n, "lava")) return;
        }
        Object inv = inventory.invoke(me);
        int slot = -1;
        for (int i = 0; i < 36 && slot < 0; i++) if (id(getStack.invoke(inv, i)).matches("minecraft:(cobblestone|cobbled_deepslate|stone|deepslate|dirt|netherrack|andesite|diorite|granite|tuff)")) slot = i;
        if (slot < 0) return;
        if (slot >= 9) {
            int bar = freeHotbar(inv);
            if (bar < 0) return;
            clickSlot.invoke(im(), syncId.getInt(playerHandler.get(me)), slot, bar, swap, me);
            slot = bar;
        }
        int was = (Integer) getSelected.invoke(inv);
        setSelected.invoke(inv, slot);   // onto the east wall's west face: the block lands over its head
        interactBlock.invoke(im(), me, mainHand, blockHit.newInstance(vec3d.newInstance(p[0] + 1.0, p[1] + .5, p[2] + .5), west, blockPos.newInstance(p[0] + 1, p[1], p[2]), false));
        setSelected.invoke(inv, was);
    }

    private static void bset(String name, String value) throws Exception {
        Object s = Refl.field(settings, name).get(settings);
        if (value.equals(settingValueToString.invoke(null, s))) return;
        saved.putIfAbsent(s, settingValue.get(s));
        parseAndApply.invoke(null, settings, name.toLowerCase(), value);
    }

    private static void baritoneRestore() throws Exception {
        for (Map.Entry<Object, Object> e : saved.entrySet()) settingValue.set(e.getKey(), e.getValue());
        saved.clear(); protectSet = false;
    }

    // ------------------------------------------------------------------ 5 WOOD
    private static final String[] LOGS = {"oak_log", "spruce_log", "birch_log", "jungle_log", "acacia_log", "dark_oak_log", "mangrove_log", "cherry_log", "pale_oak_log"};

    private static void wood(Object me) throws Exception {
        Object b = baritone();
        if (countLike(me, "_planks") + countLike(me, "_log") + count(me, "minecraft:stick") > 0) { cancel(b); next(Step.CRAFT); return; }
        status = "chopping a log for sticks";
        dig();
        if (!(Boolean) isPathing.invoke(pathing.invoke(b)) && ++mineWatch % 40 == 1) mineByName.invoke(mineProcess.invoke(b), 1, LOGS);
        if (mineWatch > 2400) { say("No log found in 2 minutes: no sword or axe this time."); next(Step.CRAFT); }
    }

    // ------------------------------------------------------------------ 6 CRAFT
    // What it makes, in order: the item, how many it wants on it, and what goes in each cell of the 3x3 grid (slots 1-9).
    private record Recipe(String out, int want, String[] grid) {}
    private static final String D = "minecraft:diamond", S = "minecraft:stick", P = "_planks", L = "_log";
    private static final Recipe[] RECIPES = {
        new Recipe("_planks", 2, new String[] {L, null, null, null, null, null, null, null, null}),           // any log -> 4 planks
        new Recipe("minecraft:stick", 3, new String[] {P, null, null, P, null, null, null, null, null}),      // 2 planks -> 4 sticks
        new Recipe("minecraft:diamond_helmet", 1, new String[] {D, D, D, D, null, D, null, null, null}),
        new Recipe("minecraft:diamond_chestplate", 1, new String[] {D, null, D, D, D, D, D, D, D}),
        new Recipe("minecraft:diamond_leggings", 1, new String[] {D, D, D, D, null, D, D, null, D}),
        new Recipe("minecraft:diamond_boots", 1, new String[] {null, null, null, D, null, D, D, null, D}),
        new Recipe("minecraft:diamond_sword", 1, new String[] {null, D, null, null, D, null, null, S, null}),
        new Recipe("minecraft:diamond_axe", 1, new String[] {D, D, null, D, S, null, null, S, null}),
    };
    private static boolean gridFilled;
    private static int craftTicks, craftTries, craftHad;
    private static Recipe crafting;

    private static void craft(Object me, Object world) throws Exception {
        if (!gridFilled) {
            crafting = null;
            for (Recipe r : RECIPES) if (have(me, r.out()) < r.want() && canMake(me, r)) { crafting = r; break; }
            if (crafting == null) { closeIfOpen(me); say("Crafting done. Buying the books for it."); afterString = Step.BOOKS; next(Step.BOOKS); return; }
        }
        status = "crafting " + crafting.out().replace("minecraft:", "").replace('_', ' ').trim();
        craftOne(me, world, Step.DONE);
    }

    /** Crafts `crafting` once at the nearest crafting table (none there: on to ifNone). */
    private static void craftOne(Object me, Object world, Step ifNone) throws Exception {
        Object h = openBlock(me, world, "crafting_table", craftingClass, ifNone);
        if (h == null) return;
        int sid = syncId.getInt(h);
        if (gridFilled) {   // a tick after filling: the result out, and only counted once it's really there
            if (have(me, crafting.out()) > craftHad) { gridFilled = false; craftTicks = craftTries = 0; return; }
            click(sid, 0, 0, quickMove);
            if (++craftTicks > 10) {   // stuck: everything back off the grid (closing does that), open again
                closeScreen(me); gridFilled = false; craftTicks = 0; blockAt = null;
                if (++craftTries >= 3) { say("Couldn't craft " + crafting.out().replace("minecraft:", "") + ": skipping it."); craftTries = 0; skippedRecipes.add(crafting.out()); }
            }
            return;
        }
        craftHad = have(me, crafting.out());
        // Each ingredient: its stack onto the cursor, one into each of its cells, the rest back.
        for (String item : new TreeSet<>(java.util.Arrays.stream(crafting.grid()).filter(x -> x != null).toList())) {
            int from = handlerSlot(findLike(me, item), 10);   // the crafting screen's inventory starts at slot 10
            click(sid, from, 0, pickup);
            for (int g = 0; g < 9; g++) if (item.equals(crafting.grid()[g])) click(sid, g + 1, 1, pickup);
            click(sid, from, 0, pickup);
        }
        gridFilled = true; craftTicks = 0;
    }
    private static final Set<String> skippedRecipes = new TreeSet<>();

    /** Enough of everything in its grid (and not given up on)? */
    private static boolean canMake(Object me, Recipe r) throws Exception {
        if (skippedRecipes.contains(r.out())) return false;
        Map<String, Integer> need = new LinkedHashMap<>();
        for (String g : r.grid()) if (g != null) need.merge(g, 1, Integer::sum);
        for (Map.Entry<String, Integer> e : need.entrySet()) if (have(me, e.getKey()) < e.getValue() || findLike(me, e.getKey()) < 0) return false;
        // A stick or plank only when the sword or axe still needs one.
        if (r.out().equals("minecraft:stick") || r.out().equals("_planks"))
            return have(me, "minecraft:diamond_sword") == 0 || have(me, "minecraft:diamond_axe") == 0;
        return true;
    }

    // An item id, or "_planks" / "_log" for any kind.
    private static int have(Object me, String item) throws Exception { return item.startsWith("_") ? countLike(me, item) : count(me, item); }
    private static int findLike(Object me, String item) throws Exception {
        Object inv = inventory.invoke(me);
        for (int i = 0; i < 36; i++) { String id = id(getStack.invoke(inv, i)); if (item.startsWith("_") ? id.endsWith(item) : item.equals(id)) return i; }
        return -1;
    }
    private static int countLike(Object me, String suffix) throws Exception {
        Object inv = inventory.invoke(me);
        int n = 0;
        for (int i = 0; i < 36; i++) { Object s = getStack.invoke(inv, i); if (id(s).endsWith(suffix)) n += n(s); }
        return n;
    }

    // ------------------------------------------------------------------ 6 ANVIL
    private static Step afterString = Step.BOOKS, afterAnvil = Step.STORE;
    private static boolean stringFailed;   // the last /str gave nothing (inventory full?): no string-books loop
    private static int needLevel, anvilWait;
    private static boolean anvilLoaded;
    private static final Set<String> skipped = new TreeSet<>();   // "piece slot|book" pairs that gave no result

    private static void anvil(Object me, Object world) throws Exception {
        int[] pair = anvilPair(me);   // {piece slot, book slot}
        if (pair == null && !anvilLoaded) {   // nothing more to put on: back for more books, or on to the chest
            closeIfOpen(me);
            say(afterAnvil == Step.BOOKS ? "Books applied: buying the rest." : "Enchanting done. Storing it all.");
            next(afterAnvil); return;
        }
        status = "enchanting at an anvil (level " + xpLevel.getInt(me) + ")";
        Object h = openBlock(me, world, "anvil", anvilClass, Step.DONE);   // never stores it unenchanted
        if (h == null) return;
        int sid = syncId.getInt(h);
        if (!anvilLoaded) {   // the piece left, the book right (the anvil screen's inventory starts at slot 3)
            click(sid, handlerSlot(pair[0], 3), 0, pickup); click(sid, 0, 0, pickup);
            click(sid, handlerSlot(pair[1], 3), 0, pickup); click(sid, 1, 0, pickup);
            anvilLoaded = true; anvilWait = 0; lastPair = pair[0] + "|" + ench(getStack.invoke(inventory.invoke(me), pair[1]), storedEnchantments);
            return;
        }
        if (++anvilWait < 4) return;   // the server prices it
        int cost = (Integer) levelCost.invoke(h), level = xpLevel.getInt(me);
        if (cost <= 0 || cost >= 40) {   // no result (they clash) or "Too Expensive": both back, that pair skipped
            click(sid, 0, 0, quickMove); click(sid, 1, 0, quickMove); anvilLoaded = false; skipped.add(lastPair);
            if (cost >= 40) say("That one's Too Expensive: skipped.");
            return;
        }
        if (level < cost) {   // short of XP: both back, string trades for XP, then back here
            click(sid, 0, 0, quickMove); click(sid, 1, 0, quickMove); anvilLoaded = false;
            closeIfOpen(me); needLevel = cost; afterString = Step.ANVIL;
            say("Need " + cost + " levels (have " + level + "): trading string for XP.");
            next(Step.STRING); return;
        }
        click(sid, 2, 0, quickMove);   // the enchanted piece back into the inventory
        anvilLoaded = false;
    }
    private static String lastPair = "";

    /** The next book that fits a piece that doesn't have it yet: {piece slot, book slot}, or null. */
    private static int[] anvilPair(Object me) throws Exception {
        Object inv = inventory.invoke(me);
        for (int b = 0; b < 36; b++) {
            Object book = getStack.invoke(inv, b);
            if (!"minecraft:enchanted_book".equals(id(book))) continue;
            String e = ench(book, storedEnchantments);
            for (int p = 0; p < 36; p++) {
                Object piece = getStack.invoke(inv, p);
                String pid = id(piece);
                if (!pid.startsWith("minecraft:diamond_") || pid.equals("minecraft:diamond") || skipped.contains(p + "|" + e)) continue;
                if (fits(e, pid) && !sameEnch(e, ench(piece, enchantmentsType))) return new int[] {p, b};
            }
        }
        return null;
    }

    private static boolean fits(String e, String piece) {
        boolean sword = piece.endsWith("_sword"), axe = piece.endsWith("_axe");
        if (sword || axe) {
            if (e.contains("unbreaking") || e.contains("mending") || e.contains("sharpness") || e.contains("smite") || e.contains("bane_of_arthropods")) return true;
            return sword ? e.contains("fire_aspect") || e.contains("looting") || e.contains("sweeping") || e.contains("knockback")
                         : e.contains("efficiency") || e.contains("fortune") || e.contains("silk_touch");
        }
        boolean armour = piece.endsWith("_helmet") || piece.endsWith("_chestplate") || piece.endsWith("_leggings") || piece.endsWith("_boots");
        if (!armour) return false;
        if (e.contains("feather_falling") || e.contains("depth_strider") || e.contains("soul_speed")) return piece.endsWith("_boots");
        if (e.contains("respiration") || e.contains("aqua_affinity")) return piece.endsWith("_helmet");
        if (e.contains("swift_sneak")) return piece.endsWith("_leggings");
        return e.contains("protection") || e.contains("unbreaking") || e.contains("mending") || e.contains("thorns");
    }

    /** Does the piece already carry the book's enchantment? */
    private static boolean sameEnch(String book, String piece) {
        Matcher m = Pattern.compile("minecraft:([a-z_]+)\\]").matcher(book);
        while (m.find()) if (!m.group(1).equals("enchantment") && piece.contains("minecraft:" + m.group(1) + "]")) return true;
        return false;
    }

    // ------------------------------------------------------------------ 7 STORE
    private static int storePasses;

    private static void store(Object me, Object world) throws Exception {
        Object inv = inventory.invoke(me);
        boolean any = false;
        for (int i = 0; i < 36; i++) if (storable(id(getStack.invoke(inv, i)))) { any = true; break; }
        if (!any) {   // this set is in: the next one, until grinder.sets (0: until F9)
            closeIfOpen(me);
            sets++;
            int wantSets = (int) num(props().getProperty("grinder.sets", "0"), 0);
            if (wantSets > 0 && sets >= wantSets) { say("Set " + sets + " stored: all " + wantSets + " done."); next(Step.DONE); return; }
            say("Set " + sets + " stored in the chest. Starting set " + (sets + 1) + ".");
            lootState = 0; next(Step.MINE); return;
        }
        if (storePasses > 2) {   // still on it after 3 goes: that chest is full, the next nearest one
            closeIfOpen(me);
            if (blockAt != null) fullChests.add(blockAt[0] + " " + blockAt[1] + " " + blockAt[2]);
            blockAt = null; storePasses = 0;
            say("That chest is full: using the next one.");
            return;
        }
        status = "storing set " + (sets + 1) + " in a chest";
        Object h = openBlock(me, world, "chest", containerClass, Step.CHEST);
        if (h == null) return;
        int sid = syncId.getInt(h), base = (Integer) getRows.invoke(h) * 9;   // a chest's own rows, then the inventory
        for (int i = 0; i < 36; i++) if (storable(id(getStack.invoke(inv, i)))) click(sid, handlerSlot(i, base), 0, quickMove);
        storePasses++;
    }

    // Only the finished gear: loose diamonds and spare books stay on it for the next set.
    private static boolean storable(String id) {
        return id.matches("minecraft:diamond_(helmet|chestplate|leggings|boots|sword|axe)");
    }

    // ------------------------------------------------------------------ 9 CHEST
    private static final Recipe PLANKS = RECIPES[0], CHEST_RECIPE = new Recipe("minecraft:chest", 1, new String[] {P, P, P, P, null, P, P, P, P});
    private static final int[][] AROUND = {{2, 0}, {-2, 0}, {0, 2}, {0, -2}, {2, 2}, {-2, -2}, {2, -2}, {-2, 2}};
    private static boolean placing;
    private static int placeTries;

    /** Every chest nearby is full: 2 logs (Baritone), 8 planks, a chest, placed two blocks off, then back to STORE. */
    private static void chest(Object me, Object world) throws Exception {
        if (gridFilled) { craftOne(me, world, Step.DONE); return; }
        int slot = findSlot(me, "minecraft:chest");
        if (placing && slot < 0) { say("New chest placed."); next(Step.STORE); return; }
        if (slot >= 0) { closeIfOpen(me); placeChest(me, world, slot); return; }
        int planks = countLike(me, P);
        crafting = planks >= 8 ? CHEST_RECIPE : countLike(me, L) > 0 ? PLANKS : null;
        Object b = baritone();
        if (crafting == null) {
            status = "chopping wood for a chest";
            dig();
            if (!(Boolean) isPathing.invoke(pathing.invoke(b)) && ++mineWatch % 40 == 1) mineByName.invoke(mineProcess.invoke(b), (8 - planks + 3) / 4, LOGS);
            if (mineWatch > 2400) { say("No wood found in 2 minutes: can't make a chest. Stopping."); next(Step.DONE); }
            return;
        }
        if (mineWatch > 0) { cancel(b); mineWatch = 0; }   // chopping done (once: the walk to the table is Baritone too)
        status = "crafting a chest";
        craftOne(me, world, Step.DONE);
    }

    /** The chest into the hotbar and held, then onto solid ground two blocks off (the next spot each try). */
    private static void placeChest(Object me, Object world, int slot) throws Exception {
        status = "placing a chest";
        if (slot >= 9) { clickSlot.invoke(im(), syncId.getInt(playerHandler.get(me)), slot, 8, swap, me); return; }   // like pressing 9 over it
        setSelected.invoke(inventory.invoke(me), slot);
        if (clock % 10 != 0) return;
        if (++placeTries > 30) { say("Couldn't place the chest: stopping."); next(Step.DONE); return; }
        int fx = (int) Math.floor(Fight.num(Fight.getX, me)), fy = (int) Math.floor(Fight.num(Fight.getY, me)), fz = (int) Math.floor(Fight.num(Fight.getZ, me));
        for (int k = 0; k < AROUND.length; k++) {
            int[] d = AROUND[(k + placeTries) % AROUND.length], at = {fx + d[0], fy, fz + d[1]}, below = {at[0], fy - 1, at[2]};
            if (!blockIs(world, at, "air") || blockIs(world, below, "air") || blockIs(world, below, "water") || blockIs(world, below, "lava")) continue;
            interactBlock.invoke(im(), me, mainHand, blockHit.newInstance(vec3d.newInstance(at[0] + .5, fy, at[2] + .5), up, blockPos.newInstance(below[0], below[1], below[2]), false));
            placing = true;
            return;
        }
    }

    // ------------------------------------------------------------------ blocks it uses
    private static int[] blockAt;
    private static final Map<String, int[]> known = new LinkedHashMap<>();   // block name -> where it last found one (this run)

    /** Walks to the nearest such block and opens it; the screen's handler once it's open, else null. */
    private static Object openBlock(Object me, Object world, String name, Class<?> want, Step ifNone) throws Exception {
        Object h = handlerOpen();
        if (h != null && want.isInstance(h)) return h;
        if (blockAt == null || !blockIs(world, blockAt, name)) {
            int[] k = known.get(name);   // where it saw one last (it wanders off to villagers and trees)
            blockAt = k != null && blockIs(world, k, name) && !fullChests.contains(k[0] + " " + k[1] + " " + k[2]) ? k : findBlock(me, world, name);
            waited = 0;
            if (blockAt == null) {
                say(ifNone == Step.CHEST ? "No chest with room within 16 blocks: chopping wood to make one."
                  : ifNone == Step.DONE ? "No " + name.replace('_', ' ') + " here or where it started: stopping. Put one near the villagers."
                  : "No " + name.replace('_', ' ') + " within 16 blocks: skipping that step.");
                next(ifNone); return null;
            }
            known.put(name, blockAt);
        }
        waited++;
        double cx = blockAt[0] + .5, cy = blockAt[1] + .5, cz = blockAt[2] + .5;
        double d = Math.sqrt(Math.pow(Fight.num(Fight.getX, me) - cx, 2) + Math.pow(Fight.num(Fight.getY, me) + 1 - cy, 2) + Math.pow(Fight.num(Fight.getZ, me) - cz, 2));
        if (d > 3.5) {
            if (waited % 40 == 1) setGoalAndPath.invoke(goalProcess.invoke(baritone()), goalNear.newInstance(blockPos.newInstance(blockAt[0], blockAt[1], blockAt[2]), 2));
            if (waited > 1200) { say("Couldn't reach the " + name.replace('_', ' ') + (ifNone == Step.DONE ? ": stopping." : ": skipping that step.")); next(ifNone); }
            return null;
        }
        cancel(baritone());
        if (waited % 20 == 1)
            interactBlock.invoke(im(), me, mainHand, blockHit.newInstance(vec3d.newInstance(cx, blockAt[1] + 1.0, cz), up, blockPos.newInstance(blockAt[0], blockAt[1], blockAt[2]), false));
        return null;
    }

    private static int[] findBlock(Object me, Object world, String name) throws Exception {
        int[] f = feet(me), best = null;
        double bestD = 1e9;
        for (int[] p : findBlocks(world, f, name)) {
            if (name.equals("chest") && fullChests.contains(p[0] + " " + p[1] + " " + p[2])) continue;
            double d = (p[0] - f[0]) * (p[0] - f[0]) + (p[1] - f[1]) * (p[1] - f[1]) + (p[2] - f[2]) * (p[2] - f[2]);
            if (d < bestD) { bestD = d; best = p; }
        }
        return best;
    }

    /** Every such block within 16 blocks (6 up or down) of c. */
    private static List<int[]> findBlocks(Object world, int[] c, String name) throws Exception {
        List<int[]> out = new ArrayList<>();
        for (int x = c[0] - 16; x <= c[0] + 16; x++) for (int z = c[2] - 16; z <= c[2] + 16; z++) for (int y = c[1] - 6; y <= c[1] + 6; y++)
            if (blockIs(world, new int[] {x, y, z}, name)) out.add(new int[] {x, y, z});
        return out;
    }

    private static int[] feet(Object me) throws Exception {
        return new int[] {(int) Math.floor(Fight.num(Fight.getX, me)), (int) Math.floor(Fight.num(Fight.getY, me)), (int) Math.floor(Fight.num(Fight.getZ, me))};
    }

    // "anvil" also takes chipped and damaged ones; "chest" also trapped chests.
    private static boolean blockIs(Object world, int[] p, String name) throws Exception {
        String b = String.valueOf(getBlock.invoke(blockState.invoke(world, blockPos.newInstance(p[0], p[1], p[2]))));
        return b.contains("minecraft:" + name) || b.contains("_" + name + "}");
    }

    /** Player inventory slot (0-8 hotbar, 9-35 main) to that screen's slot, its inventory starting at base. */
    private static int handlerSlot(int i, int base) { return i < 9 ? base + 27 + i : base + i - 9; }

    private static int freeSlots(Object me) throws Exception {
        Object inv = inventory.invoke(me);
        int n = 0;
        for (int i = 0; i < 36; i++) if ("minecraft:air".equals(id(getStack.invoke(inv, i)))) n++;
        return n;
    }

    private static int findSlot(Object me, String item) throws Exception {
        Object inv = inventory.invoke(me);
        for (int i = 0; i < 36; i++) if (item.equals(id(getStack.invoke(inv, i)))) return i;
        return -1;
    }

    private static void click(int sid, int slot, int button, Object action) throws Exception {
        clickSlot.invoke(im(), sid, slot, button, action, Fight.fPlayer.get(Fight.client));
    }

    private static String ench(Object stack, Object type) { try { return String.valueOf(component.invoke(stack, type)); } catch (Exception e) { return ""; } }

    private static void closeIfOpen(Object me) throws Exception { if (handlerOpen() != null) closeScreen(me); }

    // ------------------------------------------------------------------ visiting a villager
    private static void begin(Integer id) { target = id; visit = Visit.WALK; waited = 0; }

    /** WALK (Baritone to within 2 blocks), OPEN (right-click, wait for the trade screen); true once it's open. */
    private static boolean visitStep(Object me, Object world) throws Exception {
        Object v = byId(world, target);
        if (v == null) { offers.remove(target); target = null; return false; }   // gone (unloaded, died, moved off)
        waited++;
        if (visit == Visit.WALK) {
            if (dist(me, v) <= 3.5) { cancel(baritone()); visit = Visit.OPEN; waited = 0; return false; }   // the server takes a right-click from there
            if (waited % 40 == 1) {   // re-aim at it every 2 s: villagers wander
                Object pos = blockPos.newInstance((int) Math.floor(Fight.num(Fight.getX, v)), (int) Math.floor(Fight.num(Fight.getY, v)), (int) Math.floor(Fight.num(Fight.getZ, v)));
                setGoalAndPath.invoke(goalProcess.invoke(baritone()), goalNear.newInstance(pos, 2));
            }
            if (waited > 1200) { say("Couldn't reach a villager in a minute: leaving it out from now on."); unreachable.add(target); target = null; }
            return false;
        }
        if (visit == Visit.OPEN) {
            Object h = merchant();
            if (h != null) { visit = Visit.ACT; return true; }
            if (waited % 20 == 1) interactEntity.invoke(im(), me, v, mainHand);   // right-click it (again if the first was eaten)
            if (waited > 100) { closeScreen(me); visit = Visit.WALK; waited = 0; }   // no screen: walk up again
            return false;
        }
        return merchant() != null;
    }

    private static List<Offer> readOffers() throws Exception {
        List<Offer> out = new ArrayList<>();
        Object h = merchant();
        if (h == null) return out;
        int i = 0;
        for (Object t : (List<?>) recipes.invoke(h)) {
            Object a = firstBuy.invoke(t), s = sellItem.invoke(t);
            java.util.Optional<?> b2 = (java.util.Optional<?>) secondBuy.invoke(t);
            Object b = b2.isPresent() ? tradedStack.invoke(b2.get()) : null;
            String ench = "minecraft:enchanted_book".equals(id(s)) ? String.valueOf(component.invoke(s, storedEnchantments)) : "";
            out.add(new Offer(i++, id(a), n(a), b == null ? "" : id(b), b == null ? 0 : n(b), id(s), n(s), ench, (Boolean) disabled.invoke(t)));
        }
        return out;
    }

    /** Picks trade i (as the trade screen does: the slots fill from the inventory) and takes the result: a shift-click
     *  (as many as it can pay for), or with one, a single one into a free slot. */
    private static void take(Object me, int i, boolean one) throws Exception {
        Object h = merchant();
        setRecipeIndex.invoke(h, i);
        switchTo.invoke(h, i);
        sendPacket.invoke(net(), selectTrade.newInstance(i));
        int sid = syncId.getInt(h), free = one ? findSlot(me, "minecraft:air") : -1;
        if (free < 0) { click(sid, 2, 0, quickMove); return; }
        click(sid, 2, 0, pickup);
        click(sid, handlerSlot(free, 3), 0, pickup);   // the trade screen's inventory starts at slot 3
    }

    // ------------------------------------------------------------------ helpers
    private static Integer firstVillager(java.util.function.Predicate<Offer> t) {
        for (Map.Entry<Integer, List<Offer>> v : offers.entrySet())
            if (!stuck.contains(v.getKey()) && !unreachable.contains(v.getKey())) for (Offer o : v.getValue()) if (t.test(o)) return v.getKey();
        return null;
    }

    private static void next(Step s) throws Exception {
        step = s; target = null; cancel(baritone()); mineWatch = 0; stuck.clear(); tradeTicks = tradeTries = 0;
        blockAt = null; waited = 0; gridFilled = false; craftTicks = craftTries = 0; anvilLoaded = false; storePasses = 0;
        placing = false; placeTries = 0;
    }

    private static void report() {
        StringBuilder all = new StringBuilder();
        int strings = 0, books = 0;
        for (Map.Entry<Integer, List<Offer>> v : offers.entrySet()) {
            all.append("Villager ").append(v.getKey()).append(" (").append(professions.getOrDefault(v.getKey(), "?")).append(")\n");
            for (Offer o : v.getValue()) {
                all.append("  ").append(o.buyN()).append(' ').append(o.buy()).append(o.buy2().isEmpty() ? "" : " + " + o.buy2N() + " " + o.buy2())
                   .append(" -> ").append(o.sellN()).append(' ').append(o.sell()).append(enchName(o.ench())).append(o.locked() ? "  (locked)" : "").append('\n');
                if (o.buy().equals("minecraft:string")) strings++;
                if (o.sell().equals("minecraft:enchanted_book")) books++;
            }
        }
        try { Files.writeString(Path.of("config", "orbit", "grinder-villagers.txt"), all); } catch (Exception ignored) {}
        say("Checked " + offers.size() + " villagers: " + strings + " buy string, " + books + " sell enchanted books (all trades: config/orbit/grinder-villagers.txt).");
    }

    private static String enchName(String e) {
        if (e.isEmpty()) return "";
        Matcher m = Pattern.compile("minecraft:([a-z_]+)").matcher(e);
        List<String> names = new ArrayList<>();
        while (m.find()) if (!m.group(1).equals("enchantment")) names.add(m.group(1));
        return names.isEmpty() ? "" : " " + names;
    }

    private static void stopAll() throws Exception {
        target = null;
        if (ready) {
            try { cancel(baritone()); baritoneRestore(); } catch (Throwable ignored) {}
            if (eating > 0) try { setPressed.invoke(useKey.get(Fight.options), false); eating = 0; } catch (Throwable ignored) {}
            Object me = Fight.fPlayer.get(Fight.client);
            if (me != null && merchant() != null) closeScreen(me);
        }
    }

    private static String strCommand() { return props().getProperty("grinder.stringCommand", "str").replaceFirst("^/", ""); }

    private static void command(String c) throws Exception { sendChatCommand.invoke(net(), c); }   // the grinder's own: its kit command on the server

    private static void say(String s) {
        System.out.println("[Orbit] Grinder: " + s);
        try { addMessage.invoke(getChatHud.invoke(inGameHud.get(Fight.client)), literal.invoke(null, "[Grinder] " + s)); } catch (Throwable ignored) {}
    }

    private static Properties props() {
        Properties p = new Properties();
        try (var in = Files.newInputStream(Path.of("config", "orbit", "ai.properties"))) { p.load(in); } catch (Exception ignored) {}
        return p;
    }

    private static double num(String s, double d) { try { return Double.parseDouble(s.trim()); } catch (Exception e) { return d; } }
    private static double dist(Object a, Object b) throws Exception {
        return Math.sqrt(Math.pow(Fight.num(Fight.getX, a) - Fight.num(Fight.getX, b), 2) + Math.pow(Fight.num(Fight.getY, a) - Fight.num(Fight.getY, b), 2)
                + Math.pow(Fight.num(Fight.getZ, a) - Fight.num(Fight.getZ, b), 2));
    }
    private static Object byId(Object world, int id) throws Exception {
        for (Object e : (Iterable<?>) entities.invoke(world)) if (villagerClass.isInstance(e) && (Integer) entityId.invoke(e) == id) {
            if (!professions.containsKey(id)) professions.put(id, prof(e));
            return e;
        }
        return null;
    }
    private static String prof(Object villager) throws Exception {
        Matcher m = Pattern.compile("minecraft:([a-z_]+)\\]").matcher(String.valueOf(profession.invoke(villagerData.invoke(villager))));
        return m.find() ? m.group(1) : "?";
    }
    private static int count(Object me, String item) throws Exception {
        Object inv = inventory.invoke(me);
        int n = 0;
        for (int i = 0; i < 36; i++) { Object s = getStack.invoke(inv, i); if (item.equals(id(s))) n += n(s); }
        return n;
    }
    private static String id(Object stack) { try { return String.valueOf(Fight.getItem.invoke(stack)); } catch (Exception e) { return ""; } }
    private static int n(Object stack) { try { return (Integer) count.invoke(stack); } catch (Exception e) { return 0; } }
    /** The open container screen's handler (trades, crafting table, anvil, chest), or null. */
    private static Object handlerOpen() throws Exception {
        Object s = currentScreen.get(Fight.client);
        return s == null || !handledScreen.isInstance(s) ? null : handler.get(s);
    }
    private static Object merchant() throws Exception {
        Object h = handlerOpen();
        return merchantClass.isInstance(h) ? h : null;
    }
    private static void closeScreen(Object me) throws Exception { closeHandled.invoke(me); }
    private static Object im() throws Exception { return interactionManager.get(Fight.client); }
    private static Object net() throws Exception { return getNetworkHandler.invoke(Fight.client); }
    private static Object baritone() throws Exception { return primary.invoke(getProvider.invoke(null)); }
    private static void cancel(Object b) throws Exception { if (b != null) cancelEverything.invoke(pathing.invoke(b)); }

    // ------------------------------------------------------------------ reflection
    private static Class<?> villagerClass, merchantClass, handledScreen, craftingClass, anvilClass, containerClass;
    private static Method entities, entityId, villagerData, profession, interactEntity, recipes, firstBuy, secondBuy, tradedStack,
            sellItem, disabled, setRecipeIndex, switchTo, sendPacket, sendChatCommand, clickSlot, closeHandled, getNetworkHandler,
            inventory, getStack, count, component, getChatHud, addMessage, literal, interactBlock, blockState, getBlock, levelCost, getRows, setSelected, getSlot, slotStack,
            getProvider, primary, pathing, isPathing, cancelEverything, goalProcess, setGoalAndPath, mineProcess, mineByName;
    private static Method isBaby, isDead, canSee, attackEntity, swingHand, setYaw, setPitch, hunger, foodLevel, getSelected, setPressed;
    private static Class<?> monsterClass, endermanClass, zPiglinClass;
    private static Object foodType, west;
    private static Field useKey;
    private static Method parseAndApply, settingValueToString;
    private static Field currentScreen, handler, syncId, interactionManager, inGameHud, xpLevel, playerHandler, settingValue;
    private static Object settings;   // Baritone's
    private static Constructor<?> selectTrade, blockPos, goalNear, blockHit, vec3d;
    private static Object mainHand, quickMove, pickup, swap, up, storedEnchantments, enchantmentsType;

    private static void init() throws Exception {
        ClassLoader cl = Fight.client.getClass().getClassLoader();
        Class<?> mc = Fight.client.getClass(), stack = c(cl, "class_1799");
        villagerClass = c(cl, "class_1646"); merchantClass = c(cl, "class_1728"); handledScreen = c(cl, "class_465");
        entities = c(cl, "class_638").getMethod("method_18112");
        entityId = c(cl, "class_1297").getMethod("method_5628");
        villagerData = c(cl, "class_3851").getMethod("method_7231"); profession = c(cl, "class_3850").getMethod("comp_3521");
        Class<?> imc = c(cl, "class_636");
        interactEntity = imc.getMethod("method_2905", Fight.playerClass, c(cl, "class_1297"), c(cl, "class_1268"));
        clickSlot = imc.getMethod("method_2906", int.class, int.class, int.class, c(cl, "class_1713"), Fight.playerClass);
        recipes = merchantClass.getMethod("method_17438"); setRecipeIndex = merchantClass.getMethod("method_7650", int.class); switchTo = merchantClass.getMethod("method_20215", int.class);
        Class<?> offer = c(cl, "class_1914");
        firstBuy = offer.getMethod("method_19272"); secondBuy = offer.getMethod("method_57557"); sellItem = offer.getMethod("method_8250"); disabled = offer.getMethod("method_8255");
        tradedStack = c(cl, "class_9306").getMethod("comp_2427");
        sendPacket = c(cl, "class_8673").getMethod("method_52787", c(cl, "class_2596"));
        sendChatCommand = c(cl, "class_634").getMethod("method_45730", String.class);
        selectTrade = c(cl, "class_2863").getConstructor(int.class);
        closeHandled = Fight.playerClass.getMethod("method_7346");
        getNetworkHandler = mc.getMethod("method_1562");
        inventory = Fight.playerClass.getMethod("method_31548");
        getStack = c(cl, "class_1661").getMethod("method_5438", int.class);
        count = stack.getMethod("method_7947");
        component = stack.getMethod("method_58694", c(cl, "class_9331"));
        storedEnchantments = c(cl, "class_9334").getField("field_49643").get(null);
        currentScreen = mc.getField("field_1755");
        handler = handledScreen.getDeclaredField("field_2797"); handler.setAccessible(true);   // protected
        syncId = c(cl, "class_1703").getField("field_7763");
        interactionManager = mc.getField("field_1761");
        inGameHud = mc.getField("field_1705");
        getChatHud = c(cl, "class_329").getMethod("method_1743");
        addMessage = c(cl, "class_338").getMethod("method_1812", c(cl, "class_2561"));
        literal = c(cl, "class_2561").getMethod("method_43470", String.class);
        mainHand = c(cl, "class_1268").getField("field_5808").get(null);
        quickMove = c(cl, "class_1713").getField("field_7794").get(null);
        blockPos = c(cl, "class_2338").getConstructor(int.class, int.class, int.class);
        craftingClass = c(cl, "class_1714"); anvilClass = c(cl, "class_1706"); containerClass = c(cl, "class_1707");
        levelCost = anvilClass.getMethod("method_17369"); getRows = containerClass.getMethod("method_17388");
        xpLevel = Fight.playerClass.getField("field_7520");
        pickup = c(cl, "class_1713").getField("field_7790").get(null);
        swap = c(cl, "class_1713").getField("field_7791").get(null);
        setSelected = c(cl, "class_1661").getMethod("method_61496", int.class);
        playerHandler = Fight.playerClass.getField("field_7498");
        getSlot = c(cl, "class_1703").getMethod("method_7611", int.class); slotStack = c(cl, "class_1735").getMethod("method_7677");
        enchantmentsType = c(cl, "class_9334").getField("field_49633").get(null);
        interactBlock = imc.getMethod("method_2896", c(cl, "class_746"), c(cl, "class_1268"), c(cl, "class_3965"));
        blockHit = c(cl, "class_3965").getConstructor(c(cl, "class_243"), c(cl, "class_2350"), c(cl, "class_2338"), boolean.class);
        vec3d = c(cl, "class_243").getConstructor(double.class, double.class, double.class);
        up = c(cl, "class_2350").getField("field_11036").get(null);
        blockState = c(cl, "class_1937").getMethod("method_8320", c(cl, "class_2338"));
        getBlock = c(cl, "class_4970$class_4971").getMethod("method_26204");
        // Baritone (its API by name; it must be in the mods folder)
        Class<?> api;
        try { api = Class.forName("baritone.api.BaritoneAPI", true, cl); }
        catch (ClassNotFoundException e) { throw new IllegalStateException("Baritone isn't installed (baritone-api-fabric for 1.21.11 in the mods folder)"); }
        getProvider = api.getMethod("getProvider");
        primary = Class.forName("baritone.api.IBaritoneProvider", true, cl).getMethod("getPrimaryBaritone");
        Class<?> ib = Class.forName("baritone.api.IBaritone", true, cl);
        pathing = ib.getMethod("getPathingBehavior"); goalProcess = ib.getMethod("getCustomGoalProcess"); mineProcess = ib.getMethod("getMineProcess");
        Class<?> pb = Class.forName("baritone.api.behavior.IPathingBehavior", true, cl);
        isPathing = pb.getMethod("isPathing"); cancelEverything = pb.getMethod("cancelEverything");
        setGoalAndPath = Class.forName("baritone.api.process.ICustomGoalProcess", true, cl).getMethod("setGoalAndPath", Class.forName("baritone.api.pathing.goals.Goal", true, cl));
        mineByName = Class.forName("baritone.api.process.IMineProcess", true, cl).getMethod("mineByName", int.class, String[].class);
        goalNear = Class.forName("baritone.api.pathing.goals.GoalNear", true, cl).getConstructor(c(cl, "class_2338"), int.class);
        settings = api.getMethod("getSettings").invoke(null);
        Class<?> setting = Class.forName("baritone.api.Settings$Setting", true, cl), su = Class.forName("baritone.api.utils.SettingsUtil", true, cl);
        settingValue = setting.getField("value");
        parseAndApply = su.getMethod("parseAndApply", settings.getClass(), String.class, String.class);
        settingValueToString = su.getMethod("settingValueToString", setting);
        isBaby = c(cl, "class_1309").getMethod("method_6109");
        isDead = c(cl, "class_1309").getMethod("method_29504");
        canSee = c(cl, "class_1309").getMethod("method_6057", c(cl, "class_1297"));
        swingHand = c(cl, "class_1309").getMethod("method_6104", c(cl, "class_1268"));
        attackEntity = imc.getMethod("method_2918", Fight.playerClass, c(cl, "class_1297"));
        setYaw = c(cl, "class_1297").getMethod("method_36456", float.class); setPitch = c(cl, "class_1297").getMethod("method_36457", float.class);
        hunger = Fight.playerClass.getMethod("method_7344"); foodLevel = c(cl, "class_1702").getMethod("method_7586");
        getSelected = c(cl, "class_1661").getMethod("method_67532");
        monsterClass = c(cl, "class_1569"); endermanClass = c(cl, "class_1560"); zPiglinClass = c(cl, "class_1590");
        foodType = c(cl, "class_9334").getField("field_50075").get(null);
        west = c(cl, "class_2350").getField("field_11039").get(null);
        useKey = Refl.field(Fight.options, "field_1904"); setPressed = c(cl, "class_304").getMethod("method_23481", boolean.class);
        ready = true;
        System.out.println("[Orbit] Grinder ready (Baritone found)");
    }

    private static Class<?> c(ClassLoader cl, String n) throws ClassNotFoundException { return Class.forName("net.minecraft." + n, false, cl); }
}
