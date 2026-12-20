package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Orbit Ranked: your SR (skill rating) from the 1v1 fights you win and lose on any server, and the tier it puts you
 * in (1000 SR = LT5, every 100 SR one tier up, HT1 at 1900). Fight.java decides who won a round (someone died or went
 * spectator); this file rates it like Elo: beating someone above you gains more, losing to someone below costs more,
 * and a clean win (health left) counts a bit more than a scrape.
 *
 * How strong the opponent is: their SR if they use Orbit (heard on the relay), otherwise their best tier on the public
 * tier lists (PvPTiers etc.). Strict (season 2): everyone starts Unranked at 800 SR; an opponent Orbit can't verify
 * counts as 900 SR (below LT5) and wins against unverified players can never lift you past LT5, so tiers above LT5
 * only come from beating verified players. Farming is capped: at most 6 counted matches against the
 * same player per 24 h, and a match only counts if it lasted 4 s and you landed 2 hits. Singleplayer never counts.
 *
 * Everyone on Orbit publishes their SR on the relay, and name tags of Orbit players get the Orbit mark, SR and tier.
 * State lives in ~/.orbit/ranked.json (the launcher's Ranked page reads it).
 */
public final class Ranked {
    private Ranked() {}

    static final String[] TIERS = { "LT5", "HT5", "LT4", "HT4", "LT3", "HT3", "LT2", "HT2", "LT1", "HT1" };
    private static final Path FILE = Path.of(System.getProperty("user.home"), ".orbit", "ranked.json");
    private static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final int CAP = 6;
    static final int SEASON = 2, START = 800, UNVERIFIED = 900, UNVERIFIED_CEILING = 1099;   // season 2: strict, everyone reset

    // ------------------------------------------------------------------ rating
    static int tierIndex(int sr) { return sr < 1000 ? -1 : Math.min(9, (sr - 1000) / 100); }
    static String tierOf(int sr) { int i = tierIndex(sr); return i < 0 ? "Unranked" : TIERS[i]; }
    static int tierColor(int sr) {
        int i = tierIndex(sr);
        return i >= 8 ? 0xDCC488 : i >= 6 ? 0xD8AE8E : i >= 4 ? 0xBFAADA : i >= 2 ? 0xA2BBD8 : i >= 0 ? 0xA2CBB0 : 0xB0B4C0;   // muted tier palette, same as the launcher
    }
    /** Elo with a margin: won = 1/0, hpLeft = the winner's health share at the end (0..1). */
    static int delta(int me, int opp, boolean won, float hpLeft, int played) {
        // Hard to climb on purpose: small K (it shrinks further up the ladder), wins pay 70% of what an equal loss costs,
        // and a clean win only adds a little. An even match at HT2 is about +6 / -8.
        double k = played < 10 ? 28 : me >= 1700 ? 12 : me >= 1400 ? 16 : 20;
        double expected = 1 / (1 + Math.pow(10, (opp - me) / 400.0));
        double margin = 1 + 0.25 * Math.max(0, Math.min(1, hpLeft));
        double d = k * margin * ((won ? 1 : 0) - expected);
        return (int) Math.round(won ? d * 0.7 : d);
    }

    // ------------------------------------------------------------------ state
    /** perf: {ping avg, jitter, ping max, fps avg, 1% low, hitches} during the round, -1 = not known (older rounds). */
    record Match(long t, String opp, boolean won, int delta, int oppSr, String src, boolean counted, String why, String server, String kit, int[] perf) {}
    private static final String[] PERF_KEYS = { "ping", "jit", "pingMax", "fps", "low1", "hitch" };
    // Per kit (Kits.ALL): { sr, wins, losses }. A kit starts from your overall SR the first time you play it.
    private static final Map<String, int[]> kits = new java.util.LinkedHashMap<>();
    static synchronized Map<String, int[]> kits() { load(); Map<String, int[]> c = new java.util.LinkedHashMap<>(); kits.forEach((k, v) -> c.put(k, v.clone())); return c; }
    /** Your best kit, or null before any kit round: { kit, sr }. */
    static synchronized Object[] bestKit() {
        load();
        String best = null; int bs = -1;
        for (Map.Entry<String, int[]> e : kits.entrySet()) if (e.getValue()[1] + e.getValue()[2] > 0 && e.getValue()[0] > bs) { bs = e.getValue()[0]; best = e.getKey(); }
        return best == null ? null : new Object[] { best, bs };
    }
    private static int sr = START, wins, losses;
    private static final List<Match> matches = new ArrayList<>();
    private static boolean loaded, loadFailed;   // loadFailed: the file is there but could not be read, so never write over it
    // The skill model: what Orbit has worked out about each unranked opponent from fighting them, { sr, rounds seen }.
    private static final Map<String, int[]> skill = new ConcurrentHashMap<>();

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        try {
            if (!Files.exists(FILE)) return;
            String s = read(FILE);
            if (num(s, "season", 1) != SEASON) {   // a new season: everyone starts again from Unranked
                System.out.println("[Orbit] ranked: season " + SEASON + " - ratings reset");
                save();
                return;
            }
            sr = num(s, "sr", START); wins = num(s, "wins", 0); losses = num(s, "losses", 0);
            Matcher m = Pattern.compile("\\{\"t\":\\d+[^{}]*\\}").matcher(s);
            while (m.find()) {
                String o = m.group();
                matches.add(new Match(Long.parseLong(str(o, "t", "0")), str(o, "opp", ""), "W".equals(str(o, "res", "")), num(o, "delta", 0), num(o, "oppSr", 0),
                        str(o, "src", ""), !"false".equals(str(o, "counted", "true")), str(o, "why", ""), str(o, "server", ""), str(o, "kit", ""), perfOf(o)));
            }
            Matcher kk = Pattern.compile("\\{\"k\":\"([a-z]+)\",\"sr\":(\\d+),\"w\":(\\d+),\"l\":(\\d+)\\}").matcher(s);
            while (kk.find()) kits.put(kk.group(1), new int[] { Integer.parseInt(kk.group(2)), Integer.parseInt(kk.group(3)), Integer.parseInt(kk.group(4)) });
            Matcher k = Pattern.compile("\\{\"n\":\"([A-Za-z0-9_]{1,16})\",\"sr\":(\\d+),\"c\":(\\d+)\\}").matcher(s);
            while (k.find()) skill.put(k.group(1).toLowerCase(), new int[] { Integer.parseInt(k.group(2)), Integer.parseInt(k.group(3)) });
        } catch (Exception e) { loadFailed = true; System.out.println("[Orbit] ranked: could not read " + FILE + ": " + e); }
    }
    /** Reads a small file, trying again for a moment when something else (antivirus, the launcher) has it open. */
    static String read(java.nio.file.Path f) throws Exception {
        for (int i = 0; ; i++) try { return Files.readString(f); } catch (java.io.IOException e) { if (i >= 3) throw e; Thread.sleep(40); }
    }
    private static synchronized void save() {
        if (loadFailed) return;
        StringBuilder b = new StringBuilder("{\"season\":").append(SEASON).append(",\"sr\":").append(sr).append(",\"tier\":\"").append(tierOf(sr)).append("\",\"wins\":").append(wins).append(",\"losses\":").append(losses).append(",\"matches\":[\n");
        for (int i = 0; i < matches.size(); i++) {
            Match x = matches.get(i);
            b.append("{\"t\":").append(x.t).append(",\"opp\":").append(q(x.opp)).append(",\"res\":\"").append(x.won ? "W" : "L").append("\",\"delta\":").append(x.delta)
             .append(",\"oppSr\":").append(x.oppSr).append(",\"src\":").append(q(x.src)).append(",\"counted\":").append(x.counted).append(",\"why\":").append(q(x.why))
             .append(",\"server\":").append(q(x.server)).append(",\"kit\":").append(q(x.kit == null ? "" : x.kit));
            if (x.perf != null) for (int k = 0; k < PERF_KEYS.length; k++) if (x.perf[k] >= 0) b.append(",\"").append(PERF_KEYS[k]).append("\":").append(x.perf[k]);
            b.append('}').append(i < matches.size() - 1 ? ",\n" : "\n");
        }
        b.append("],\"kits\":[\n");
        int j = 0;
        for (Map.Entry<String, int[]> e : kits.entrySet()) b.append(j++ > 0 ? ",\n" : "").append("{\"k\":").append(q(e.getKey())).append(",\"sr\":").append(e.getValue()[0]).append(",\"w\":").append(e.getValue()[1]).append(",\"l\":").append(e.getValue()[2]).append('}');
        b.append("\n],\"skill\":[\n");
        int i = 0;
        for (Map.Entry<String, int[]> e : skill.entrySet()) b.append(i++ > 0 ? ",\n" : "").append("{\"n\":").append(q(e.getKey())).append(",\"sr\":").append(e.getValue()[0]).append(",\"c\":").append(e.getValue()[1]).append('}');
        b.append("\n]}\n");
        try { Files.createDirectories(FILE.getParent()); atomicWrite(FILE, b); } catch (Exception e) { System.out.println("[Orbit] ranked: not saved: " + e); }
    }
    static synchronized int sr() { load(); return sr; }
    static synchronized int[] record() { load(); return new int[] { wins, losses }; }
    /** The newest n rounds, newest first. */
    static synchronized List<Match> recent(int n) {
        load();
        List<Match> out = new ArrayList<>();
        for (int i = matches.size() - 1; i >= 0 && out.size() < n; i--) out.add(matches.get(i));
        return out;
    }

    /** Matches against this name that counted in the last 24 h (the anti-farm cap). */
    static synchronized int recentAgainst(String name, long now) {
        int n = 0;
        for (Match x : matches) if (x.counted && x.opp.equalsIgnoreCase(name) && now - x.t < 86_400_000L) n++;
        return n;
    }

    /**
     * A finished round, from Fight: won or lost against oppName. hpLeft = the winner's health share, seconds = how long
     * it lasted, hits = hits you landed. Runs the tier-list lookup off the game thread.
     */
    private static int[] perfOf(String o) { int[] p = new int[PERF_KEYS.length]; for (int k = 0; k < p.length; k++) p[k] = num(o, PERF_KEYS[k], -1); return p; }
    static void result(boolean won, String oppName, UUID oppId, float hpLeft, double seconds, int hits, int hitsTaken, float dealt, float taken, String server, boolean singleplayer, String kit, int[] perf) {
        final String kitNow = kit == null || "other".equals(kit) ? "" : kit;
        if (singleplayer || oppName == null || oppName.isEmpty()) return;
        Thread t = new Thread(() -> {
            try {
                load();
                long now = System.currentTimeMillis();
                String why = seconds < 4 ? "too short" : hits < 2 ? "too few hits" : recentAgainst(oppName, now) >= CAP ? CAP + " matches vs " + oppName + " today" : "";
                int[] opp = opponentSr(oppName, oppId, kitNow);
                final boolean verified = opp[1] != 0;
                if (!verified && opp.length > 2 && why.isEmpty()) why = "tier lists not reachable";   // don't rate an HT2 as a nobody
                if (!verified) opp[0] = UNVERIFIED;   // strict: no guessing an unknown player's skill from one fight
                Match m;
                synchronized (Ranked.class) {
                    boolean counted = why.isEmpty();
                    int d = counted ? delta(sr, opp[0], won, hpLeft, wins + losses) : 0;
                    final int before = sr;
                    if (counted) { sr = Math.max(0, clampUnverified(sr, sr + d, verified)); if (won) wins++; else losses++; }
                    if (counted && !kitNow.isEmpty()) {   // the kit's own rating moves too, from its own number
                        int[] k = kits.computeIfAbsent(kitNow, x -> new int[] { before, 0, 0 });
                        int kd = delta(k[0], opp[0], won, hpLeft, k[1] + k[2]);
                        k[0] = Math.max(0, clampUnverified(k[0], k[0] + kd, verified));
                        if (won) k[1]++; else k[2]++;
                    }
                    m = new Match(now, oppName, won, d, opp[0], SOURCE_NAMES[opp[1]], counted, why, server, kitNow, perf);
                    matches.add(m);
                    while (matches.size() > 300) matches.remove(0);
                    save();
                }
                String[] c = Fight.card;
                if (c != null && m.delta != 0) { c = c.clone(); c[2] += "  \u00B7  SR " + (m.delta > 0 ? "+" : "") + m.delta; Fight.card = c; }
                popup = m; popupAt = System.currentTimeMillis();
                if (m.counted) publish();
                System.out.println("[Orbit] ranked: " + (won ? "won" : "lost") + " vs " + oppName + " (" + opp[0] + " SR from " + SOURCE_NAMES[opp[1]] + ") " + (m.counted ? (m.delta >= 0 ? "+" : "") + m.delta + " -> " + sr : "not counted: " + why));
            } catch (Throwable e) { System.out.println("[Orbit] ranked: " + e); }
        }, "Orbit ranked");
        t.setDaemon(true);
        t.start();
    }

    /** Wins over unverified players can't carry you past LT5 (you keep what you already had). */
    /** Write via a temp file + atomic rename, so a crash mid-write can't leave a half file (which reset ratings). */
    static void atomicWrite(java.nio.file.Path f, CharSequence text) throws java.io.IOException {
        java.nio.file.Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        Files.writeString(tmp, text);
        try { Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE); }
        catch (java.nio.file.AtomicMoveNotSupportedException e) { Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
    }

    static int clampUnverified(int before, int after, boolean verified) {
        return verified || after <= before ? after : Math.min(after, Math.max(before, UNVERIFIED_CEILING));
    }

    // ------------------------------------------------------------------ how strong is the opponent
    // Tier lists, all public and keyless: PvPTiers and SubTiers (MCTiers-style JSON: tier 1-5, pos 0 = high),
    // PvPHQ (JSON, tiers as "HT2"/"MT2"/"LT2"), MCPVP (no API: its search page gives the profile, the profile page the
    // kit tiers, HT/MT/LT/ST 1-6). Every tier becomes one level: (5 - n) * 2 + 1 for HT, + 0.5 MT, + 0 LT, - 0.5 ST,
    // so LT5 = 0 and HT1 = 9 as in Orbit's own ladder. The best level on any list wins.
    static final String[] SOURCE_NAMES = { "Assessed", "Orbit", "PvPTiers", "SubTiers", "PvPHQ", "MCPVP" };
    private static final Pattern TIER = Pattern.compile("\"tier\":(\\d),\"pos\":(\\d)");
    private static final Pattern NAMED_TIER = Pattern.compile("\"tier\":\"(HT|MT|LT|ST)(\\d)\"");
    private static final Pattern MCPVP_KIT = Pattern.compile("title=\"[^\"]+? (HT|MT|LT|ST)(\\d) \u2014 counts toward overall points\"");
    private static final Map<String, long[]> lookups = new ConcurrentHashMap<>();   // name -> { sr, source, when }

    /** { sr, source index }: Orbit SR if they publish one, else their best tier on the tier lists, else yours. */
    static synchronized int kitSr(String kit) { load(); int[] k = kits.get(kit); return k == null ? sr : k[0]; }
    static int[] opponentSr(String name, UUID id) { return opponentSr(name, id, ""); }
    /** As above, for one kit: their Orbit rating in it, else their tier in that mode on the lists (else their best). */
    static int[] opponentSr(String name, UUID id, String kit) {
        if (id != null) {
            Map<String, Integer> ok = knownKits.get(id);
            if (ok != null && !kit.isEmpty() && ok.containsKey(kit)) return new int[] { ok.get(kit), 1 };
            Integer orbit = known.get(id);
            if (orbit != null) return new int[] { orbit, 1 };
        }
        String key = name.toLowerCase() + "|" + kit;
        long[] c = lookups.get(key);
        if (c != null && System.currentTimeMillis() - c[2] < 3_600_000L) return c[3] != 0 ? new int[] { (int) c[0], 0, 1 } : new int[] { (int) c[0], (int) c[1] };
        double best = Double.NEGATIVE_INFINITY, bestKit = Double.NEGATIVE_INFINITY;
        int src = 0, srcKit = 0;
        boolean bad = false;
        for (int s = 2; s < SOURCE_NAMES.length; s++) {
            double[] lv;
            try { lv = levels(s, name, kit); } catch (Exception e) { bad = true; lv = new double[] { Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY }; }
            if (lv[0] > best) { best = lv[0]; src = s; }
            if (lv[1] > bestKit) { bestKit = lv[1]; srcKit = s; }
        }
        int[] r = srcKit != 0 ? new int[] { srOfLevel(bestKit), srcKit } : src == 0 ? new int[] { kit.isEmpty() ? sr() : kitSr(kit), 0 } : new int[] { srOfLevel(best), src };
        bad &= r[1] == 0;   // nothing found, but a list did not answer: ask again in a minute
        lookups.put(key, new long[] { r[0], r[1], System.currentTimeMillis() - (bad ? 3_540_000L : 0), bad ? 1 : 0 });
        return bad ? new int[] { r[0], 0, 1 } : r;
    }
    private static final Map<String, Object[]> pages = new ConcurrentHashMap<>();   // name|source -> { body, when }
    private static String page(int source, String name) throws Exception {
        String k = name.toLowerCase() + "|" + source;
        Object[] c = pages.get(k);
        if (c != null && System.currentTimeMillis() - (Long) c[1] < 3_600_000L) return (String) c[0];
        String n = URLEncoder.encode(name, StandardCharsets.UTF_8), body;
        switch (source) {
            case 2 -> body = get("https://pvptiers.com/api/search_profile/" + n);
            case 3 -> body = get("https://subtiers.net/api/players/" + n.toLowerCase());
            case 4 -> body = get("https://pvphq.com/api/v1/players/by-name/" + n);
            default -> {
                String search = get("https://www.mcpvp.com/search?q=" + n);
                Matcher m = Pattern.compile("href=\"https://www\\.mcpvp\\.com/profile/([0-9a-f]{32})\"[\\s\\S]{0,1500}?class=\"search-player-name\">" + Pattern.quote(name) + "<", Pattern.CASE_INSENSITIVE).matcher(search);
                body = m.find() ? get("https://www.mcpvp.com/profile/" + m.group(1)) : "";
            }
        }
        pages.put(k, new Object[] { body, System.currentTimeMillis() });
        return body;
    }
    /** { best level on this list, level in this kit's mode } (-infinity when not found). */
    static double[] levels(int source, String name, String kit) throws Exception {
        String body = page(source, name);
        double best = source == 4 ? bestNamed(body, NAMED_TIER) : source == 5 ? bestNamed(body, MCPVP_KIT) : bestTier(body), inKit = Double.NEGATIVE_INFINITY;
        if (!kit.isEmpty()) for (String mode : Kits.modes(kit)) {
            Matcher m;
            if (source == 4) m = Pattern.compile("\"gametype\":\"" + mode + "\",\"tier\":\"(HT|MT|LT|ST)(\\d)\"").matcher(body);
            else if (source == 5) m = Pattern.compile("title=\"" + Pattern.quote(Kits.name(kit)) + " (HT|MT|LT|ST)(\\d) \u2014 counts toward overall points\"", Pattern.CASE_INSENSITIVE).matcher(body);
            else m = Pattern.compile("\"" + mode + "\":\\{\"tier\":(\\d),\"pos\":(\\d)").matcher(body);
            if (!m.find()) continue;
            double lv = source == 4 || source == 5 ? bestNamed(m.group(), source == 4 ? NAMED_TIER : MCPVP_KIT) : bestTier(m.group());
            inKit = Math.max(inKit, lv);
        }
        return new double[] { best, inKit };
    }
    /**
     * An opponent on no tier list and not on Orbit: rate them from how the round went. Their share of the hits and
     * the damage traded is a performance, turned into a rating gap the way Elo does (a 76% share = +200 SR over you),
     * capped at 400 either way, and nudged by the result (whoever won did a bit better than the numbers show).
     * Each round's reading is averaged into what Orbit already knows about them, so the estimate firms up the more you fight.
     */
    static int assess(String name, int mine, boolean won, int hits, int hitsTaken, float dealt, float taken, boolean remember) {
        double hitShare = hits + hitsTaken == 0 ? 0.5 : hitsTaken / (double) (hits + hitsTaken);
        double dmgShare = dealt + taken <= 0 ? 0.5 : taken / (double) (dealt + taken);
        double share = Math.max(0.05, Math.min(0.95, 0.5 * hitShare + 0.5 * dmgShare + (won ? -0.04 : 0.04)));
        int reading = mine + (int) Math.round(Math.max(-400, Math.min(400, 400 * Math.log10(share / (1 - share)))));
        int[] k = skill.get(name.toLowerCase());
        int est = k == null ? reading : (int) Math.round((k[0] * (double) k[1] + reading) / (k[1] + 1));
        if (remember) skill.put(name.toLowerCase(), new int[] { est, Math.min(10, k == null ? 1 : k[1] + 1) });
        return est;
    }
    static int srOfLevel(double level) { return (int) Math.round(1000 + level * 100 + 50); }   // the middle of the tier

    /** The player's best level on one tier list; -infinity when unranked, unknown or unreachable. */
    static double level(int source, String name) throws Exception {
        String n = URLEncoder.encode(name, StandardCharsets.UTF_8);
        return switch (source) {
            case 2 -> bestTier(get("https://pvptiers.com/api/search_profile/" + n));
            case 3 -> bestTier(get("https://subtiers.net/api/players/" + n.toLowerCase()));
            case 4 -> bestNamed(get("https://pvphq.com/api/v1/players/by-name/" + n), NAMED_TIER);
            default -> {   // MCPVP: search -> the card with exactly this name -> its profile
                String page = get("https://www.mcpvp.com/search?q=" + n);
                Matcher m = Pattern.compile("href=\"https://www\\.mcpvp\\.com/profile/([0-9a-f]{32})\"[\\s\\S]{0,1500}?class=\"search-player-name\">" + Pattern.quote(name) + "<", Pattern.CASE_INSENSITIVE).matcher(page);
                yield m.find() ? bestNamed(get("https://www.mcpvp.com/profile/" + m.group(1)), MCPVP_KIT) : Double.NEGATIVE_INFINITY;
            }
        };
    }
    private static String get(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "Mozilla/5.0 (Orbit)").timeout(Duration.ofSeconds(8)).build();
        HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() == 429 || r.statusCode() == 408 || r.statusCode() >= 500) throw new java.io.IOException("HTTP " + r.statusCode());   // not "unknown player"
        return r.statusCode() == 200 ? r.body() : "";
    }
    static double bestTier(String json) {
        double active = Double.NEGATIVE_INFINITY, any = active;   // retired tiers are stale: only used when nothing is active
        Matcher m = TIER.matcher(json);
        while (m.find()) {
            int tier = Integer.parseInt(m.group(1)), pos = Integer.parseInt(m.group(2));
            if (tier < 1 || tier > 5) continue;
            double lvl = (5 - tier) * 2 + (pos == 0 ? 1 : 0);   // LT5 = 0, HT5 = 1 ... HT1 = 9
            int end = json.indexOf('}', m.end());
            boolean retired = end > 0 && json.substring(m.end(), end).contains("\"retired\":true");
            any = Math.max(any, lvl);
            if (!retired) active = Math.max(active, lvl);
        }
        return active > Double.NEGATIVE_INFINITY ? active : any;
    }
    static double bestNamed(String text, Pattern p) {
        double best = Double.NEGATIVE_INFINITY;
        Matcher m = p.matcher(text);
        while (m.find()) {
            int n = Integer.parseInt(m.group(2));
            double off = switch (m.group(1)) { case "HT" -> 1; case "MT" -> 0.5; case "LT" -> 0; default -> -0.5; };
            if (n >= 1 && n <= 6) best = Math.max(best, (5 - n) * 2 + off);
        }
        return best;
    }

    // ------------------------------------------------------------------ the relay: everyone's SR
    static final Map<UUID, Integer> known = new ConcurrentHashMap<>();
    static final Map<UUID, String> names = new ConcurrentHashMap<>();
    private static final Pattern SR_LINE = Pattern.compile("\"message\":\"([0-9a-f]{32}) sr2 (\\d{1,5}) ([A-Za-z0-9_]{1,16})(?: ([a-z]+:\\d{1,5}(?:,[a-z]+:\\d{1,5})*))?\"");
    static final Map<UUID, Map<String, Integer>> knownKits = new ConcurrentHashMap<>();
    /** Called by Pets' relay reader for every line; true when it was an SR message. */
    static boolean relayLine(String line) {
        Matcher m = SR_LINE.matcher(line);
        if (!m.find()) return false;
        UUID u = UUID.fromString(m.group(1).replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5"));
        known.put(u, Integer.parseInt(m.group(2)));
        if (m.group(4) != null) {
            Map<String, Integer> k = new java.util.LinkedHashMap<>();
            for (String part : m.group(4).split(",")) { String[] kv = part.split(":"); k.put(kv[0], Integer.parseInt(kv[1])); }
            knownKits.put(u, k);
        }
        names.put(u, m.group(3));
        return true;
    }
    private static UUID me;
    private static String myName = "";
    static String myName() { return myName; }
    private static volatile long publishedAt;
    private static void publish() {
        if (me == null) return;
        publishedAt = System.currentTimeMillis();
        known.put(me, sr());
        StringBuilder kl = new StringBuilder();
        Map<String, Integer> mine = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, int[]> e : kits().entrySet()) if (e.getValue()[1] + e.getValue()[2] > 0) { kl.append(kl.length() > 0 ? "," : "").append(e.getKey()).append(':').append(e.getValue()[0]); mine.put(e.getKey(), e.getValue()[0]); }
        knownKits.put(me, mine);
        String body = me.toString().replace("-", "") + " sr2 " + sr()   // "sr2" = season 2: older Orbits ignore it, and old-season ranks are ignored here
 + " " + myName + (kl.length() > 0 ? " " + kl : "");
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://ntfy.sh/" + Pets.TOPIC)).header("User-Agent", "Orbit").POST(HttpRequest.BodyPublishers.ofString(Relay.sign(body))).build();
        http.sendAsync(req, HttpResponse.BodyHandlers.discarding()).whenComplete((r, e) -> { if (e != null || r.statusCode() != 200) publishedAt = System.currentTimeMillis() - 6 * 3_600_000L + 300_000; });   // not sent: again in 5 minutes
    }
    /** Every client tick with a player (from Fight): start listening, and publish your SR now and then (the relay forgets after 12 h). */
    static void tick(UUID id, String name) {
        if (id == null) return;
        Pets.relayCheck();
        if (!id.equals(me)) { me = id; myName = name; publishedAt = 0; Pets.relay(); }
        if (System.currentTimeMillis() - publishedAt > 6 * 3_600_000L) publish();
    }

    // ------------------------------------------------------------------ name tags
    private static Method getUuid, literal, append, withColor;
    private static Field displayName;
    private static boolean labelOff;
    private static final Map<UUID, Object[]> tagMemo = new java.util.HashMap<>();
    private static void memoTag(UUID id, Object[] v) { if (tagMemo.size() > 256) tagMemo.clear(); tagMemo.put(id, v); }   // { the name it was built from, the tag (null = none), at, keep ms }
    /** PlayerEntityRenderer.updateRenderState(player, state, tickDelta), on exit: "Name ◉ 1250 SR · HT3" for Orbit players. */
    public static void label(Object player, Object state) {
        Fx.label(player, state);   // own nametag in F5, hide nametags, nick hider
        if (labelOff || player == null || state == null || !Hud.b("ranked", "tags", true)) return;
        try {
            if (getUuid == null) {
                ClassLoader cl = player.getClass().getClassLoader();
                getUuid = Class.forName("net.minecraft.class_1297", false, cl).getMethod("method_5667");
                Class<?> text = Class.forName("net.minecraft.class_2561", false, cl), mutable = Class.forName("net.minecraft.class_5250", false, cl);
                literal = text.getMethod("method_43470", String.class);
                append = mutable.getMethod("method_10852", text);
                withColor = mutable.getMethod("method_54663", int.class);
                displayName = Class.forName("net.minecraft.class_10017", false, cl).getField("field_53337");
            }
            Object name = displayName.get(state);
            if (name == null) return;
            UUID pid = (UUID) getUuid.invoke(player);
            // built name tags are reused for 200 ms (a rainbow name 50 ms): every player was rebuilt every frame with
            // reflection + String.format, a crowded lobby paid that per player per frame
            long nowMs = System.currentTimeMillis();
            Object[] memo = tagMemo.get(pid);
            if (memo != null && name.equals(memo[0]) && nowMs - (Long) memo[2] < (Integer) memo[3]) { if (memo[1] != null) displayName.set(state, memo[1]); return; }
            Object before = name;
            Integer s = known.get(pid);
            String role = Staff.role(pid);
            int glow = Pets.glowOf(pid);
            Object st = stats(player);   // health, distance, ping (Glass name tag), others only
            int title = Pets.titleOf(pid);
            if (s == null && role == null && glow == 0 && st == null && title == 0) { memoTag(pid, new Object[] { before, null, nowMs, 200 }); return; }
            Object out = literal.invoke(null, "");
            if (glow > 0) {   // playtime reward: the name in gold, or a rainbow sliding along it
                String plain = profileName(player);
                if (plain == null) plain = String.valueOf(Refl.method(name, "getString").invoke(name));
                long tm = System.currentTimeMillis();
                for (int i = 0; i < plain.length(); i++) {
                    int col = glow == 1 ? (i % 2 == 0 ? 0xFFD23C : 0xFFE88A) : java.awt.Color.HSBtoRGB(((i * 0.08f) + tm / 1500f) % 1, 0.75f, 1f) & 0xFFFFFF;
                    append.invoke(out, withColor.invoke(literal.invoke(null, String.valueOf(plain.charAt(i))), col));
                }
            } else append.invoke(out, name);
            if (role != null) {   // name tag: the role's icon (crown / star / shield) and its [tag]
                append.invoke(out, literal.invoke(null, " "));
                Object ri = glyph(roleIcon(role)); if (ri != null) append.invoke(out, ri);
                append.invoke(out, withColor.invoke(literal.invoke(null, "[" + role + "]"), STAFF_GOLD));
            }
            if (title == 1) append.invoke(out, withColor.invoke(literal.invoke(null, " [Tryhard]"), TRYHARD));   // winter: every day to New Year
            if (s == null) { if (st != null) append.invoke(out, st); displayName.set(state, out); memoTag(pid, new Object[] { before, out, nowMs, glow == 2 ? 50 : 200 }); return; }
            append.invoke(out, literal.invoke(null, " "));
            append.invoke(out, mark());
            Map<String, Integer> kk = knownKits.get((UUID) getUuid.invoke(player));
            String bk = null; int bs = -1;
            if (kk != null) for (Map.Entry<String, Integer> e : kk.entrySet()) if (e.getValue() > bs) { bs = e.getValue(); bk = e.getKey(); }
            Object ti = tierIcon(bk != null ? bs : s);   // the HT/LT badge before the tier text
            if (ti != null) { append.invoke(out, literal.invoke(null, " ")); append.invoke(out, ti); }
            if (bk != null) append.invoke(out, withColor.invoke(literal.invoke(null, " " + tierOf(bs) + " " + Kits.name(bk)), tierColor(bs)));
            else append.invoke(out, withColor.invoke(literal.invoke(null, " " + s + " SR \u00B7 " + tierOf(s)), tierColor(s)));
            if (st != null) append.invoke(out, st);
            displayName.set(state, out);
            memoTag(pid, new Object[] { before, out, nowMs, glow == 2 ? 50 : 200 });
        } catch (Throwable t) { labelOff = true; System.out.println("[Orbit] ranked name tags off: " + t); }
    }

    /** "  17.3 (heart) . 5m . 23ms" after another player's name (nametag.stats, on by default): health with absorption, how
     *  far, their ping. Shows in first and third person (it's the world name tag). Within 48 blocks only. */
    private static Object stats(Object player) throws Exception {
        if (!Hud.b("nametag", "stats", true)) return null;
        Object me = Fight.fPlayer.get(Hud.client());
        if (me == null || player == me) return null;
        double d = Fight.dist(me, player);
        if (d > 48) return null;
        float hp = (Float) Fight.health.invoke(player) + (Float) Fight.absorption.invoke(player);
        int ping = Hud.pingOf((UUID) getUuid.invoke(player));
        int col = hp > 12 ? 0x55FF77 : hp > 6 ? 0xFFD23C : 0xFF5555;
        Object out = withColor.invoke(literal.invoke(null, String.format("  %.1f \u2764", hp / 2)), col);
        append.invoke(out, withColor.invoke(literal.invoke(null, String.format(" \u00B7 %dm" + (ping > 0 ? " \u00B7 %dms" : ""), Math.round(d), ping)), 0xB8BEC8));
        return out;
    }

    private static final int STAFF_GOLD = 0xFFC93D, TRYHARD = 0xA9D4F0;   // Tryhard: a soft winter ice blue
    private static Method gameProfile;
    /** A player entity's account name (its GameProfile), or null. */
    private static String profileName(Object player) {
        try {
            if (gameProfile == null) gameProfile = Refl.method(player, "method_7334");
            return nameOf(gameProfile.invoke(player));
        } catch (Throwable t) { return null; }
    }
    private static String nameOf(Object gp) throws Exception {
        try { return (String) Refl.method(gp, "name").invoke(gp); } catch (NoSuchMethodException x) { return (String) Refl.method(gp, "getName").invoke(gp); }
    }
    private static Method profileOf, fillStyle;
    /** One rank icon from Orbit's icon font (see src/panoramas.js), or null when the pack isn't loaded. */
    private static Object glyph(char ch) {
        try {
            Object icons = Menu.icons();
            if (icons == null) return null;
            if (fillStyle == null) fillStyle = append.getDeclaringClass().getMethod("method_27696", icons.getClass());
            return fillStyle.invoke(literal.invoke(null, String.valueOf(ch)), icons);
        } catch (Throwable t) { return null; }
    }
    private static char roleIcon(String role) { String r = role.toLowerCase(); return r.equals("owner") ? '' : r.equals("ceo") ? '' : ''; }
    /** HT/LT badge for this SR (tier index: even = LT, odd = HT; index 9 = HT1). */
    private static Object tierIcon(int sr) { int i = tierIndex(sr); if (i < 0) return null; int n = 5 - i / 2; return glyph(i % 2 == 1 ? (char) (0xE00F + n) : (char) (0xE014 + n)); }
    /** The Orbit planet logo as text (a font glyph from Orbit's pack), or a red mark when the pack isn't loaded. */
    private static Object mark() throws Exception {
        Object icons = Menu.icons();
        if (icons != null) {
            if (fillStyle == null) fillStyle = append.getDeclaringClass().getMethod("method_27696", icons.getClass());
            return fillStyle.invoke(literal.invoke(null, ""), icons);
        }
        return withColor.invoke(literal.invoke(null, "◉"), 0xE8EAED);
    }
    /** PlayerListHud.getPlayerName(entry), on exit: a red Orbit mark before Orbit players' names in the tab list. */
    public static Object tabName(Object entry, Object name) {
        if (labelOff || name == null || entry == null || (known.isEmpty() && !Staff.any())) return name;
        // Runs per tab-list row per frame (render thread only) with 5-8 reflective calls + new Text objects: the built
        // name is reused for 200 ms per (entry, name it was built from); rank/staff/title changes show once it expires.
        long nowMs = System.currentTimeMillis();
        Object[] memo = tabMemo.get(entry);
        if (memo != null && nowMs - (Long) memo[2] < 200 && (name == memo[0] || name.equals(memo[0]))) return memo[1] == null ? name : memo[1];
        Object out = tabName0(entry, name);
        if (tabMemo.size() > 256) tabMemo.clear();
        tabMemo.put(entry, new Object[] { name, out == name ? null : out, nowMs });   // { built from, result (null = unchanged), at }
        return out;
    }
    private static final Map<Object, Object[]> tabMemo = new java.util.IdentityHashMap<>();
    private static Object tabName0(Object entry, Object name) {
        try {
            if (literal == null) label(null, null);   // nothing to do: literal etc. are set up by the first name tag
            if (literal == null) {
                ClassLoader cl = entry.getClass().getClassLoader();
                Class<?> text = Class.forName("net.minecraft.class_2561", false, cl), mutable = Class.forName("net.minecraft.class_5250", false, cl);
                literal = text.getMethod("method_43470", String.class); append = mutable.getMethod("method_10852", text); withColor = mutable.getMethod("method_54663", int.class);
            }
            if (profileOf == null) profileOf = Refl.method(entry, "method_2966");
            Object gp = profileOf.invoke(entry);
            UUID id;
            try { id = (UUID) Refl.method(gp, "id").invoke(gp); } catch (NoSuchMethodException x) { id = (UUID) Refl.method(gp, "getId").invoke(gp); }
            String role = Staff.role(id);
            boolean orbit = known.containsKey(id);
            int title = Pets.titleOf(id);
            if (!orbit && role == null && title == 0) return name;
            Object out = literal.invoke(null, "");   // a plain parent: the logo's icon font must not reach the name
            if (orbit) { append.invoke(out, mark()); append.invoke(out, literal.invoke(null, " ")); }
            if (role != null) {   // tab list: role icon + [tag]
                Object ri = glyph(roleIcon(role)); if (ri != null) append.invoke(out, ri);
                append.invoke(out, withColor.invoke(literal.invoke(null, "[" + role + "] "), STAFF_GOLD));
            }
            append.invoke(out, name);
            if (title == 1) append.invoke(out, withColor.invoke(literal.invoke(null, " [Tryhard]"), TRYHARD));
            return out;
        } catch (Throwable t) { return name; }
    }

    // ------------------------------------------------------------------ after a match: a short banner at the top
    private static volatile Match popup;
    private static volatile long popupAt;
    static void hud(Object ctx, int w, int h) {
        Match m = popup;
        if (m == null || System.currentTimeMillis() - popupAt > 6000) return;
        try {
            int now = sr();
            String a = (m.won ? "WIN" : "LOSS") + " vs " + m.opp, b = m.counted ? (m.delta >= 0 ? "+" : "") + m.delta + " SR  \u2192  " + now + " SR \u00B7 " + tierOf(now) : "Not counted: " + m.why;
            int bw = Math.max(Hud.textWidth(a), Hud.textWidth(b)) + 20, x = (w - bw) / 2, y = 8;
            Hud.fillOn(ctx, x, y, x + bw, y + 26, 0xD0101014);
            Hud.fillOn(ctx, x, y, x + bw, y + 1, m.won ? 0xFF7FD6A0 : 0xFF9AA0AA);
            Hud.textOn(ctx, a, x + (bw - Hud.textWidth(a)) / 2, y + 4, m.won ? 0xFF7FD6A0 : 0xFFC9CED6, true);
            Hud.textOn(ctx, b, x + (bw - Hud.textWidth(b)) / 2, y + 15, m.counted ? 0xFF000000 | tierColor(now) : 0xFFC8CCD6, true);
        } catch (Throwable ignored) {}
    }

    // ------------------------------------------------------------------ tiny JSON helpers (no library in the game)
    private static final Map<String, Pattern> PAT = new ConcurrentHashMap<>();   // compiled once: load() asks for ~10 per match, 88 ms on the render thread with his history
    private static String q(String s) { return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"") + '"'; }
    private static int num(String s, String key, int def) { Matcher m = PAT.computeIfAbsent("n" + key, k -> Pattern.compile("\"" + key + "\":(-?\\d+)")).matcher(s); return m.find() ? Integer.parseInt(m.group(1)) : def; }
    private static String str(String s, String key, String def) {
        Matcher m = PAT.computeIfAbsent("s" + key, k -> Pattern.compile("\"" + key + "\":(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([^,}]+))")).matcher(s);
        if (!m.find()) return def;
        return m.group(1) != null ? m.group(1).replace("\\\"", "\"").replace("\\\\", "\\") : m.group(2);
    }

    /** Self-check: java -cp stutter-agent.jar orbit.agent.Ranked */
    public static void main(String[] a) {
        check(assess("even", 1000, true, 10, 10, 20, 20, false) < 1000 && assess("even", 1000, false, 10, 10, 20, 20, false) > 1000, "even trade: result decides the side");
        check(assess("pro", 1000, false, 3, 15, 6, 30, false) >= 1250, "they out-traded you 5:1: rated well above you");
        check(assess("bot", 1000, true, 15, 2, 30, 4, false) <= 750, "you farmed them: rated well below you");
        check(clampUnverified(1090, 1110, false) == 1099 && clampUnverified(1200, 1210, false) == 1200 && clampUnverified(1090, 1110, true) == 1110 && clampUnverified(1100, 1080, false) == 1080, "unverified wins stop at LT5");
        check(tierOf(START).equals("Unranked"), "everyone starts unranked");
        check(tierOf(1000).equals("LT5") && tierOf(1099).equals("LT5") && tierOf(1100).equals("HT5") && tierOf(1900).equals("HT1") && tierOf(2600).equals("HT1") && tierOf(990).equals("Unranked"), "tiers");
        check(delta(1000, 1000, true, 0, 0) == 10 && delta(1000, 1000, false, 0, 0) == -14, "placement even match: +10 / -14");
        check(delta(1750, 1750, true, 0, 50) == 4 && delta(1750, 1750, false, 0, 50) == -6, "HT2 even match: +4 / -6");
        check(delta(1000, 1400, true, 0, 20) > delta(1000, 1000, true, 0, 20), "beating someone stronger gains more");
        check(delta(1000, 1000, true, 1, 20) > delta(1000, 1000, true, 0, 20), "a clean win gains more");
        check(bestTier("{\"rankings\":{\"sword\":{\"tier\":3,\"pos\":0,\"peak_tier\":1,\"peak_pos\":0},\"pot\":{\"tier\":4,\"pos\":1}}}") == 5, "best tier HT3 = 5 (peak ignored)");
        if (a.length > 1) { for (int src = 2; src < SOURCE_NAMES.length; src++) try { double[] l = levels(src, a[0], a[1]); System.out.println(SOURCE_NAMES[src] + " " + a[0] + " " + a[1] + ": best " + l[0] + ", kit " + l[1]); } catch (Exception e) { System.out.println(SOURCE_NAMES[src] + ": " + e); } return; }
        if (a.length > 0) for (int src = 2; src < SOURCE_NAMES.length; src++) try { System.out.println(SOURCE_NAMES[src] + " " + a[0] + ": level " + level(src, a[0])); } catch (Exception e) { System.out.println(SOURCE_NAMES[src] + ": " + e); }
        check(bestTier("{\"rankings\":{}}") == Double.NEGATIVE_INFINITY, "unranked");
        check(bestNamed("[{\"tier\":\"MT2\"},{\"tier\":\"Unranked\"},{\"tier\":\"LT3\"}]", NAMED_TIER) == 6.5 && srOfLevel(6.5) == 1700, "PvPHQ MT2 = 1700 SR");
        check(bestNamed("title=\"Sword HT4 \u2014 counts toward overall points\" title=\"Pot ST6 \u2014 counts toward overall points\"", MCPVP_KIT) == 3, "MCPVP HT4 = 3");
        check(str("{\"t\":5,\"opp\":\"a\\\"b\",\"counted\":false}", "opp", "").equals("a\"b") && str("{\"counted\":false}", "counted", "").equals("false"), "json fields");
        System.out.println("ok");
    }
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
