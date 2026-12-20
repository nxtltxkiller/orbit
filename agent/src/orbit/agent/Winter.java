package orbit.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;

/**
 * The winter event and the Points shop, kept in ~/.orbit/winter.properties.
 * Points: 1 per minute in a world, +50 for every day played in the event, 100 to start.
 * Event (1 Dec - 1 Jan): a day counts after 15 minutes in a world; days played unlock the Christmas capes,
 * playing on Christmas Day gives the Christmas Star, playing every day to New Year gives New Year.
 * Missed a day? Every calendar cape except the two specials can be bought with Points.
 * ponytail: a local file, so anyone can edit it; signed points need a server.
 */
final class Winter {
    private Winter() {}
    private static final Path FILE = Path.of(System.getProperty("user.home"), ".orbit", "winter.properties");
    static final int DAY_MIN = 15, DAY_BONUS = 50, START = 100;

    /** { cape id, days needed (0 = special), price in points (0 = not for sale) } */
    static final Object[][] CAL = {
        { "pack-xmas-snowflake", 3, 300 }, { "pack-xmas-candycane", 6, 400 }, { "pack-xmas-ornament", 9, 500 },
        { "pack-xmas-wreath", 12, 600 }, { "pack-xmas-gingerbread", 15, 700 }, { "pack-xmas-village", 18, 800 },
        { "pack-xmas-sleigh", 21, 900 }, { "pack-xmas-tree", 24, 1000 }, { "pack-xmas-northstar", 0, 0 },
        { "pack-xmas-newyear", 27, 0 }, { "jobapp", 27, 0 } };   // day 27 = every day to New Year: New Year, the Job cape and the Tryhard rank
    static final int TRYHARD_DAYS = 27;
    /** Played every day to New Year: the Tryhard rank, shown by your name to every Orbit player. */
    static boolean tryhard() { return days() >= TRYHARD_DAYS; }

    private static Properties p;
    private static long checkedAt;
    private static long pendingAt; private static String pending;

    private static long seen = -1;   // the file's time when last read or written: the launcher's Winter page buys too
    private static long mtime() { try { return Files.getLastModifiedTime(FILE).toMillis(); } catch (Exception e) { return 0; } }
    private static synchronized Properties props() {
        long now = System.currentTimeMillis();
        if (p == null || now - checkedAt > 2000) {   // look at the file at most every 2 s (the Wardrobe asks every frame)
            checkedAt = now;
            long mt = mtime();
            if (p == null || mt != seen) {
                seen = mt;
                Properties q = new Properties();
                try { if (Files.exists(FILE)) q.load(new java.io.StringReader(Ranked.read(FILE))); p = q; unread = false; }
                catch (Exception e) { if (p == null) p = q; unread = true; seen = -1; }   // keep what we had, look again in 2 s
            }
        }
        return p;
    }
    private static boolean unread;   // the file could not be read: never write over it
    private static synchronized void save() {
        if (unread) return;
        try {
            Files.createDirectories(FILE.getParent());
            Set<String> own = new LinkedHashSet<>();   // for the launcher's Skins page
            for (Object[] r : CAL) if (owns((String) r[0])) own.add((String) r[0]);
            props().setProperty("owned", String.join(",", own));
            StringBuilder b = new StringBuilder();
            for (String k : new java.util.TreeSet<>(props().stringPropertyNames())) b.append(k).append('=').append(props().getProperty(k)).append('\n');
            Ranked.atomicWrite(FILE, b.toString());
            seen = mtime();
        } catch (Exception ignored) {}
    }
    private static long num(String k) { try { return Long.parseLong(props().getProperty(k, "0")); } catch (Exception e) { return 0; } }
    private static Set<String> set(String k) {
        Set<String> s = new LinkedHashSet<>();
        for (String x : props().getProperty(k, "").split(",")) if (!x.isBlank()) s.add(x.trim());
        return s;
    }

    static LocalDate today() { return LocalDate.now(); }
    /** 1 Dec to 1 Jan. */
    static boolean season(LocalDate d) { return d.getMonthValue() == 12 || (d.getMonthValue() == 1 && d.getDayOfMonth() == 1); }
    static int days() { return set("days").size(); }
    static boolean playedOn(int month, int day) {
        for (String d : set("days")) { LocalDate x = LocalDate.parse(d); if (x.getMonthValue() == month && x.getDayOfMonth() == day) return true; }
        return false;
    }
    static long points() { return START + num("earned") + (long) DAY_BONUS * days() - num("spent"); }
    static long todayMinutes() { return today().toString().equals(props().getProperty("today")) ? num("todayMin") : 0; }

    /** One minute played (from Playtime.tick). */
    static synchronized void minute() {
        checkedAt = 0;   // the launcher may have bought something a second ago
        Properties q = props();
        String d = today().toString();
        if (!d.equals(q.getProperty("today"))) { q.setProperty("today", d); q.setProperty("todayMin", "0"); }
        long tm = num("todayMin") + 1;
        q.setProperty("todayMin", String.valueOf(tm));
        q.setProperty("earned", String.valueOf(num("earned") + 1));
        if (tm == DAY_MIN && season(today())) {
            Set<String> s = set("days");
            if (s.add(d)) {
                q.setProperty("days", String.join(",", s));
                for (Object[] r : CAL) if (earned((String) r[0]) && !set("told").contains(r[0])) {
                    Set<String> t = set("told"); t.add((String) r[0]); q.setProperty("told", String.join(",", t));
                    Fx.note("Winter reward unlocked: " + Capes.pretty((String) r[0]) + " cape  ·  Wardrobe → Winter");
                }
                Fx.note("Winter day " + s.size() + " played  ·  +" + DAY_BONUS + " points");
                if (s.size() == TRYHARD_DAYS) Fx.note("Every day to New Year: you are a Tryhard. Everyone on Orbit sees it by your name.");
            }
        }
        save();
    }

    static Object[] row(String cape) { for (Object[] r : CAL) if (r[0].equals(cape)) return r; return null; }
    static boolean gated(String cape) { return row(cape) != null; }
    /** Unlocked by playing (not bought). */
    static boolean earned(String cape) {
        Object[] r = row(cape);
        if (r == null) return true;
        if ("pack-xmas-northstar".equals(cape)) return playedOn(12, 25);
        return days() >= (int) r[1];
    }
    static boolean owns(String cape) { return !gated(cape) || earned(cape) || set("bought").contains(cape); }
    static int price(String cape) { Object[] r = row(cape); return r == null ? 0 : (int) r[2]; }
    /** Why it's locked, as a short chip. */
    static String lockText(String cape) {
        if ("pack-xmas-northstar".equals(cape)) return "Play on 25 Dec";
        Object[] r = row(cape);
        int need = (int) r[1], pr = (int) r[2];
        if (pending != null && pending.equals(cape) && System.currentTimeMillis() - pendingAt < 4000) return "Click to buy";
        return pr > 0 ? "Day " + need + "  ·  " + pr + " pts" : "Day " + need;
    }
    /** A click on a locked cape: first click arms, a second within 4 s buys. True if bought. */
    static synchronized boolean tryBuy(String cape) {
        checkedAt = 0;
        int pr = price(cape);
        if (pr <= 0 || owns(cape)) return false;
        if (points() < pr) { Fx.note("Not enough points: " + Capes.pretty(cape) + " costs " + pr + ", you have " + points()); pending = null; return false; }
        long now = System.currentTimeMillis();
        if (!cape.equals(pending) || now - pendingAt > 4000) { pending = cape; pendingAt = now; return false; }
        pending = null;
        Set<String> b = set("bought"); b.add(cape);
        props().setProperty("bought", String.join(",", b));
        props().setProperty("spent", String.valueOf(num("spent") + pr));
        save();
        Fx.note("Bought " + Capes.pretty(cape) + " for " + pr + " points");
        return true;
    }
    /** The next calendar reward by days, or null. */
    static Object[] next() {
        Object[] best = null;
        for (Object[] r : CAL) { int n = (int) r[1]; if (n > days() && (best == null || n < (int) best[1])) best = r; }
        return best;
    }
    static String status() {
        StringBuilder s = new StringBuilder(String.format("%,d points", points()));
        if (season(today())) {
            s.append("  ·  ").append(days()).append(days() == 1 ? " day played" : " days played");
            long tm = todayMinutes();
            s.append(tm >= DAY_MIN ? "  ·  today counted" : "  ·  today " + tm + "/" + DAY_MIN + " min");
            Object[] n = next();
            if (n != null) s.append("  ·  next: ").append(Capes.pretty((String) n[0])).append(" on day ").append(n[1]);
            s.append(tryhard() ? "  ·  Tryhard rank" : "  ·  day 27: Tryhard rank");
        } else s.append("  ·  the winter calendar runs 1 Dec to 1 Jan  ·  click a price to buy");
        return s.toString();
    }
}
