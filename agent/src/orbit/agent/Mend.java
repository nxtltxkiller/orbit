package orbit.agent;

/**
 * Perfect Mend: every hit costs all four armour pieces the same durability, but they start with different amounts, so
 * some break long before the others. This works out how many XP bottles each piece still needs for all of them to give
 * out together. Mending gives each orb to one random damaged piece you wear, so to fill one piece, wear only that one.
 * It only shows numbers; you throw the bottles. Assumes the pieces share the same Unbreaking level.
 */
final class Mend {
    private Mend() {}
    /** A bottle drops 3 to 11 XP (7 on average) and Mending turns 1 XP into 2 durability. */
    static final int PER_BOTTLE = 14;

    /** goal: the durability all pieces can meet at. need[i]: bottles for piece i (-1 not worn / no durability).
     *  total: all of them. next: the piece to mend first (-1: they are even). */
    record Plan(int goal, int[] need, int total, int next) {}

    /**
     * Levels the pieces up to the strongest one, as far as each can be filled. With {@code have} >= 0 bottles it aims
     * only as high as those bottles reach, so nothing is wasted on one piece while another is still lower.
     */
    static Plan plan(int[] left, int[] max, int have) {
        int top = 0;
        for (int i = 0; i < left.length; i++) if (max[i] > 0) top = Math.max(top, left[i]);
        int goal = top;
        if (have >= 0) {   // the highest level these bottles can pay for
            int lo = 0, hi = top;
            while (lo < hi) { int mid = (lo + hi + 1) / 2; if (cost(left, max, mid) <= have) lo = mid; else hi = mid - 1; }
            goal = lo;
        }
        int[] need = new int[left.length];
        int total = 0, next = -1;
        for (int i = 0; i < left.length; i++) {
            need[i] = max[i] <= 0 ? -1 : bottles(left[i], max[i], goal);
            if (need[i] > 0) { total += need[i]; if (next < 0 || left[i] < left[next]) next = i; }
        }
        return new Plan(goal, need, total, next);
    }
    private static int cost(int[] left, int[] max, int goal) { int n = 0; for (int i = 0; i < left.length; i++) if (max[i] > 0) n += bottles(left[i], max[i], goal); return n; }
    /** Within half a bottle counts as there: one more would overshoot by as much. */
    private static int bottles(int left, int max, int goal) { int gap = Math.min(goal, max) - left; return gap <= PER_BOTTLE / 2 ? 0 : (gap + PER_BOTTLE - 1) / PER_BOTTLE; }

    // ------------------------------------------------------------------ the HUD module
    static final String[] PIECES = { "Helmet", "Chestplate", "Leggings", "Boots" };
    private static long at;
    private static Object[] stacks = new Object[4];
    private static int[] left = new int[4], max = new int[4];
    private static int bottles;
    private static boolean holding;
    private static Plan plan;
    private static String[] txt = new String[4];
    private static String line1, line2;

    static void draw(String id, Object player) throws Exception {
        long now = System.nanoTime();
        if (plan == null || now - at > 100_000_000L || Hud.editing) { at = now; read(id, player); }
        int worn = 0;
        for (int i = 0; i < 4; i++) if (max[i] > 0) worn++;
        if (worn == 0 && !Hud.editing) return;
        if (!Hud.editing && (plan.total == 0 && Hud.b(id, "hideEven", false) || !holding && Hud.s(id, "when", "hold").equals("hold"))) return;
        int w = 142, rows = Hud.editing && worn == 0 ? 4 : worn, h = 24 + rows * 17;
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
            int c = plan.need[i] <= 0 ? 0x7FD6A0 : next ? 0xE8D98A : 0xF4F5F8;
            Hud.text(txt[i], w - 5 - Hud.tw(txt[i]), y + 4, c, sh);
            y += 17;
        }
        Hud.end();
    }

    private static void read(String id, Object player) throws Exception {
        Object[] slots = { Hud.head, Hud.chest, Hud.legs, Hud.feet };
        for (int i = 0; i < 4; i++) {
            Object st = Hud.equipped.invoke(player, slots[i]);
            boolean ok = st != null && !(Boolean) Hud.isEmpty.invoke(st) && (Boolean) Hud.damageable.invoke(st);
            stacks[i] = ok ? st : null;
            max[i] = ok ? (Integer) Hud.maxDamage.invoke(st) : 0;
            left[i] = ok ? max[i] - (Integer) Hud.damage.invoke(st) : 0;
        }
        bottles = Hud.count(player, "experience_bottle");
        holding = false;
        for (String hand : new String[] { "method_6047", "method_6079" }) holding |= Hud.itemId(Refl.method(player, hand).invoke(player)).endsWith("experience_bottle");
        Plan all = plan(left, max, -1);
        // enough bottles (or none to go by): the full goal; else the best these can do
        boolean short_ = bottles > 0 && bottles < all.total;
        plan = short_ && !"full".equals(Hud.s(id, "goal", "bottles")) ? plan(left, max, bottles) : all;
        for (int i = 0; i < 4; i++) txt[i] = plan.need[i] < 0 ? "-" : plan.need[i] == 0 ? "even" : "+" + plan.need[i] + (plan.need[i] == 1 ? " bottle" : " bottles");
        if (plan.total == 0) { line1 = "All even"; line2 = "Breaks together at " + plan.goal; }
        else {
            line1 = PIECES[plan.next] + " only: " + plan.need[plan.next] + (plan.need[plan.next] == 1 ? " bottle" : " bottles");
            line2 = "Even at " + plan.goal + "  ·  you have " + bottles;
        }
    }

    /** Self-check: java -ea orbit.agent.Mend */
    public static void main(String[] a) {
        int[] nm = { 407, 592, 555, 481 };   // netherite helmet, chestplate, leggings, boots
        Plan p = plan(new int[] { 407, 592, 555, 481 }, nm, -1);
        assert p.total == 0 && p.next == -1 : "full armour needs nothing";
        p = plan(new int[] { 300, 100, 300, 300 }, nm, -1);
        assert p.need[1] == 15 && p.need[0] == 0 && p.total == 15 && p.next == 1 && p.goal == 300 : java.util.Arrays.toString(p.need);
        p = plan(new int[] { 100, 592, 555, 481 }, nm, -1);
        assert p.need[0] == 22 : "a helmet stops at its own maximum: " + p.need[0];
        p = plan(new int[] { 100, 100, 400, 400 }, nm, 10);   // 10 bottles: both low ones together, not one to the top
        assert p.need[0] == 5 && p.need[1] == 5 && p.total <= 10 : java.util.Arrays.toString(p.need);
        p = plan(new int[] { 0, 250, 0, 0 }, new int[] { 0, 592, 0, 0 }, -1);
        assert p.need[0] == -1 && p.total == 0 : "one piece is even with itself";
        // mending as it says really ends with them together
        java.util.Random r = new java.util.Random(1);
        int[] l = { 60, 210, 340, 150 };
        for (int guard = 0; guard < 200; guard++) {
            p = plan(l, nm, -1);
            if (p.total == 0) break;
            l[p.next] = Math.min(nm[p.next], l[p.next] + 2 * (3 + r.nextInt(5) + r.nextInt(5)));
        }
        int lo = java.util.Arrays.stream(l).min().getAsInt(), hi = java.util.Arrays.stream(l).max().getAsInt();
        assert hi - lo <= 24 : lo + ".." + hi;
        System.out.println("mend self-check ok: " + java.util.Arrays.toString(l));
    }
}
