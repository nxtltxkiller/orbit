package orbit.agent;

/**
 * Perfect Mend: every hit costs all four armour pieces the same durability, but they start with different amounts, so
 * some break long before the others. This works out how many XP bottles each piece still needs for all of them to give
 * out together. Mending gives each orb to one random damaged piece you wear, so to fill one piece, wear only that one.
 * Unbreaking counts (a piece with a lower level wears faster), and a piece without Mending is told apart.
 * It only shows numbers; you throw the bottles.
 */
final class Mend {
    private Mend() {}
    /** A bottle drops 3 to 11 XP (7 on average) and Mending turns 1 XP into 2 durability. */
    static final int PER_BOTTLE = 14;

    /** How much of each hit's wear a piece really takes: armour with Unbreaking skips some (60% + 40% / (level + 1) lands). */
    static double wear(int unbreaking) { return 0.6 + 0.4 / (unbreaking + 1); }

    /** goal: the hits all pieces can meet at. need[i]: bottles for piece i (-1: not worn, -2: too low but has no Mending).
     *  total: all of them. next: the piece to mend first (-1: nothing to do). */
    record Plan(double goal, int[] need, int total, int next) {}

    /**
     * Levels the pieces up to the strongest one, as far as each can be filled. With {@code have} >= 0 bottles it aims
     * only as high as those bottles reach, so nothing is wasted on one piece while another is still lower.
     * wear[i]: durability a hit costs piece i, on average; mends[i]: it has Mending.
     */
    static Plan plan(int[] left, int[] max, double[] wear, boolean[] mends, int have) {
        double top = 0;
        for (int i = 0; i < left.length; i++) if (max[i] > 0) top = Math.max(top, left[i] / wear[i]);
        double goal = top;
        if (have >= 0 && cost(left, max, wear, mends, top) > have) {   // the highest level these bottles can pay for
            double lo = 0, hi = top;
            for (int k = 0; k < 30; k++) { double mid = (lo + hi) / 2; if (cost(left, max, wear, mends, mid) <= have) lo = mid; else hi = mid; }
            goal = lo;
        }
        int[] need = new int[left.length];
        int total = 0, next = -1;
        for (int i = 0; i < left.length; i++) {
            int n = max[i] <= 0 ? -1 : bottles(left[i], max[i], wear[i], goal);
            need[i] = n > 0 && !mends[i] ? -2 : n;
            if (need[i] > 0) { total += n; if (next < 0 || left[i] / wear[i] < left[next] / wear[next]) next = i; }
        }
        return new Plan(goal, need, total, next);
    }
    private static int cost(int[] left, int[] max, double[] wear, boolean[] mends, double goal) {
        int n = 0;
        for (int i = 0; i < left.length; i++) if (max[i] > 0 && mends[i]) n += bottles(left[i], max[i], wear[i], goal);
        return n;
    }
    /** Within half a bottle counts as there: one more would overshoot by as much. */
    private static int bottles(int left, int max, double wear, double goal) {
        double gap = Math.min(goal * wear, max) - left;
        return gap <= PER_BOTTLE / 2.0 ? 0 : (int) Math.ceil(gap / PER_BOTTLE - 1e-9);
    }

    // ------------------------------------------------------------------ the HUD module
    static final String[] PIECES = { "Helmet", "Chestplate", "Leggings", "Boots" };
    private static long at;
    private static Object[] stacks = new Object[4];
    private static int[] left = new int[4], max = new int[4];
    private static final double[] wear = { 1, 1, 1, 1 };
    private static final boolean[] mends = new boolean[4];
    private static int bottles;
    private static boolean holding;
    private static Plan plan;
    private static String[] txt = new String[4];
    private static String line1, line2;

    static void draw(String id, Object player) throws Exception {
        long now = System.nanoTime();
        if (beside(id)) return;   // the armour HUD shows it
        if (plan == null || now - at > 100_000_000L || Hud.editing) { at = now; read(id, player); }
        int worn = 0;
        for (int i = 0; i < 4; i++) if (max[i] > 0) worn++;
        if (worn == 0 && !Hud.editing) return;
        if (!Hud.editing && (plan.total == 0 && Hud.b(id, "hideEven", false) || !holding && Hud.s(id, "when", "hold").equals("hold"))) return;
        int w = 152, rows = Hud.editing && worn == 0 ? 4 : worn, h = 24 + rows * 17;
        Hud.begin(Hud.place(id, w, h));
        Hud.panel(id, 0, 0, w, h, Hud.argb(id, "bg", 0xB0101114), 0x00000000);
        boolean sh = Hud.b(id, "shadow", true);
        Hud.text(line1, 5, 4, 0xF4F5F8, sh);
        Hud.text(line2, 5, 14, 0xA3A7AE, sh);
        int y = 25;
        for (int i = 0; i < 4; i++) {
            if (max[i] <= 0 && worn > 0) continue;
            boolean next = i == plan.next;
            if (next) Hud.rect(2, y - 1, w - 2, y + 16, 0x1FFFFFFF);
            if (stacks[i] != null) Hud.drawItem.invoke(Hud.ctx, stacks[i], 4, y);
            Hud.text(String.valueOf(left[i]), 24, y + 4, 0xC9CCD1, sh);
            int c = plan.need[i] == -2 ? 0xE8C38A : plan.need[i] <= 0 ? 0x7FD6A0 : next ? 0xE8D98A : 0xF4F5F8;
            Hud.text(txt[i], w - 5 - Hud.tw(txt[i]), y + 4, c, sh);
            y += 17;
        }
        Hud.end();
    }

    private static boolean beside(String id) { return Hud.s(id, "where", "armor").equals("armor") && Hud.b("armor", "on", false); }

    /** For the armour HUD: what to write beside this piece ("+12 xp"), or null for nothing. {@link #color} goes with it. */
    static String beside(Object player, Object stack) throws Exception {
        if (!Hud.b("mend", "on", false) || !beside("mend")) return null;
        long now = System.nanoTime();
        if (plan == null || now - at > 100_000_000L || Hud.editing) { at = now; read("mend", player); }
        if (!Hud.editing && (plan.total == 0 && Hud.b("mend", "hideEven", false) || !holding && Hud.s("mend", "when", "hold").equals("hold"))) return null;
        for (int i = 0; i < 4; i++) if (stacks[i] == stack) {
            int n = plan.need[i];
            color = n == -2 ? 0xE8C38A : n <= 0 ? 0x7FD6A0 : i == plan.next ? 0xE8D98A : 0xF4F5F8;
            return n == -2 ? "no mending" : n <= 0 ? "even" : "+" + n + " xp";
        }
        return null;
    }
    static int color;

    private static void read(String id, Object player) throws Exception {
        Object[] slots = { Hud.head, Hud.chest, Hud.legs, Hud.feet };
        for (int i = 0; i < 4; i++) {
            Object st = Hud.equipped.invoke(player, slots[i]);
            boolean ok = st != null && !(Boolean) Hud.isEmpty.invoke(st) && (Boolean) Hud.damageable.invoke(st) && !Hud.itemId(st).contains("elytra");   // hits do not wear an elytra
            stacks[i] = ok ? st : null;
            max[i] = ok ? (Integer) Hud.maxDamage.invoke(st) : 0;
            left[i] = ok ? max[i] - (Integer) Hud.damage.invoke(st) : 0;
            wear[i] = wear(ok ? level(st, "minecraft:unbreaking") : 0);
            mends[i] = ok && level(st, "minecraft:mending") > 0;
        }
        bottles = Hud.count(player, "experience_bottle");
        holding = false;
        for (String hand : new String[] { "method_6047", "method_6079" }) holding |= Hud.itemId(Refl.method(player, hand).invoke(player)).endsWith("experience_bottle");
        Plan all = plan(left, max, wear, mends, -1);
        // enough bottles (or none to go by): the full goal; else the best these can do
        boolean short_ = bottles > 0 && bottles < all.total;
        plan = short_ && !"full".equals(Hud.s(id, "goal", "bottles")) ? plan(left, max, wear, mends, bottles) : all;
        boolean stuck = false;
        for (int i = 0; i < 4; i++) {
            int n = plan.need[i];
            stuck |= n == -2;
            txt[i] = n == -2 ? "no Mending" : n == -1 ? "-" : n == 0 ? "even" : "+" + n + (n == 1 ? " bottle" : " bottles");
        }
        if (plan.next < 0) { line1 = stuck ? "Nothing to throw" : "All even"; line2 = stuck ? "A piece has no Mending" : "They break together"; }
        else {
            line1 = PIECES[plan.next] + " only: " + plan.need[plan.next] + (plan.need[plan.next] == 1 ? " bottle" : " bottles");
            line2 = "Fill it to " + Math.min(max[plan.next], Math.round(plan.goal * wear[plan.next])) + "  \u00b7  you have " + bottles;
        }
    }

    private static Object enchantments;
    private static java.lang.reflect.Method component, entries;
    /** An enchantment's level on a piece, 0 without it. */
    private static int level(Object stack, String id) throws Exception {
        if (component == null) {
            ClassLoader cl = stack.getClass().getClassLoader();
            enchantments = Class.forName("net.minecraft.class_9334", false, cl).getField("field_49633").get(null);
            entries = Class.forName("net.minecraft.class_9304", false, cl).getMethod("method_57539");
            component = stack.getClass().getMethod("method_58694", Class.forName("net.minecraft.class_9331", false, cl));
        }
        Object all = component.invoke(stack, enchantments);
        if (all == null) return 0;
        for (Object e : (java.util.Set<?>) entries.invoke(all)) if (((java.util.Map.Entry<?, ?>) e).getKey().toString().contains(id + "]")) return (Integer) ((java.util.Map.Entry<?, ?>) e).getValue();
        return 0;
    }

    /** Self-check: java -ea orbit.agent.Mend */
    public static void main(String[] a) {
        int[] nm = { 407, 592, 555, 481 };   // netherite helmet, chestplate, leggings, boots
        double[] same = { 1, 1, 1, 1 };
        boolean[] yes = { true, true, true, true };
        Plan p = plan(new int[] { 407, 592, 555, 481 }, nm, same, yes, -1);
        assert p.total == 0 && p.next == -1 : "full armour needs nothing";
        p = plan(new int[] { 300, 100, 300, 300 }, nm, same, yes, -1);
        assert p.need[1] == 15 && p.need[0] == 0 && p.total == 15 && p.next == 1 && p.goal == 300 : java.util.Arrays.toString(p.need);
        p = plan(new int[] { 100, 592, 555, 481 }, nm, same, yes, -1);
        assert p.need[0] == 22 : "a helmet stops at its own maximum: " + p.need[0];
        p = plan(new int[] { 100, 100, 400, 400 }, nm, same, yes, 10);   // 10 bottles: both low ones together, not one to the top
        assert p.need[0] == 5 && p.need[1] == 5 : java.util.Arrays.toString(p.need);
        p = plan(new int[] { 0, 250, 0, 0 }, new int[] { 0, 592, 0, 0 }, same, yes, -1);
        assert p.need[0] == -1 && p.total == 0 : "one piece is even with itself";
        p = plan(new int[] { 300, 300, 300, 300 }, nm, new double[] { wear(3), wear(3), wear(0), wear(3) }, yes, -1);
        assert p.next == 2 && p.need[2] == 10 && p.total == 10 : "leggings without Unbreaking need 429 to last as long: " + java.util.Arrays.toString(p.need);
        p = plan(new int[] { 300, 100, 300, 200 }, nm, same, new boolean[] { true, false, true, true }, 4);
        assert p.need[1] == -2 && p.need[3] > 0 && p.need[3] <= 4 && p.next == 3 : "no bottles go to a piece without Mending: " + java.util.Arrays.toString(p.need);
        // doing as it says, with real random bottles, then taking hits with real random Unbreaking: how far apart do they break?
        java.util.Random r = new java.util.Random(1);
        int[] ub = { 3, 3, 0, 2 }, l = { 60, 210, 340, 150 };
        double[] w = new double[4];
        for (int i = 0; i < 4; i++) w[i] = wear(ub[i]);
        for (int guard = 0; guard < 200; guard++) {
            p = plan(l, nm, w, yes, -1);
            if (p.next < 0) break;
            l[p.next] = Math.min(nm[p.next], l[p.next] + 2 * (3 + r.nextInt(5) + r.nextInt(5)));
        }
        int[] broke = new int[4];
        for (int hit = 1; java.util.Arrays.stream(broke).anyMatch(x -> x == 0); hit++)
            for (int i = 0; i < 4; i++) if (broke[i] == 0 && r.nextDouble() < w[i] && --l[i] <= 0) broke[i] = hit;
        int lo = java.util.Arrays.stream(broke).min().getAsInt(), hi = java.util.Arrays.stream(broke).max().getAsInt();
        assert (hi - lo) / (double) hi < 0.15 : java.util.Arrays.toString(broke);
        System.out.println("mend self-check ok, pieces broke at hits " + java.util.Arrays.toString(broke));
    }
}
