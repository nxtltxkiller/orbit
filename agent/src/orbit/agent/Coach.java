package orbit.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The coach, in game: reads your recorded fights (fights/*.jsonl, written by Fight.java) and scores the same nine
 * skills as the launcher's Coach (src/coach.js): aim, hit timing, click accuracy, crits, sprint hits, jump resets,
 * strafing, spacing and trading. Keep the targets and maths in step with coach.js.
 */
final class Coach {
    private Coach() {}

    record Skill(String id, String name, String unit, double target, int decimals, String tip, String video) {}
    static final Skill[] SKILLS = {
        new Skill("aim", "Aim tracking", "%", 55, 0, "Keep your crosshair on their chest and track with your arm. Practise on a strafing target.", "minecraft pvp aim tracking tutorial"),
        new Skill("timing", "Hit timing", "%", 80, 0, "Only click when the cooldown is full: half-charged hits do almost nothing in 1.21.", "minecraft 1.21 pvp cooldown timing tutorial"),
        new Skill("accuracy", "Click accuracy", "%", 45, 0, "Wait for them to step into reach, then click. Fewer, cleaner clicks win trades.", "minecraft pvp spacing reach tutorial 1.21"),
        new Skill("crits", "Crits", "%", 35, 0, "Jump and hit on the way down with a full cooldown for +50% damage.", "how to crit minecraft 1.21 pvp tutorial"),
        new Skill("sprint", "Sprint hits", "%", 30, 0, "W-tap: let go of W right after each hit and press it again, so every hit is a sprint hit.", "minecraft w tap tutorial 1.21"),
        new Skill("jr", "Jump resets", "%", 50, 0, "Jump the instant you get hit on the ground: you take far less knockback.", "minecraft jump reset tutorial"),
        new Skill("strafe", "Strafing", "%", 40, 0, "Strafe left and right in close range and switch when they commit to a side.", "minecraft pvp strafing tutorial"),
        new Skill("spacing", "Spacing", " bl", 2.7, 2, "Hit from 2.7 to 3 blocks: back off a step, then step in with a sprint hit.", "minecraft pvp spacing range control"),
        new Skill("trade", "Trading", "x", 1.2, 2, "Land full-charged sprint hits first, jump reset theirs, then crit while they're stunned.", "minecraft pvp how to win trades combos"),
    };

    /** One reading: values in SKILLS order (NaN = not enough data), plus fights / hits / hits taken. */
    record Report(double[] value, double[] score, int fights, int hits, int taken, int wins, int losses) {
        /** Indexes of the weakest skills under their goal, worst first (at most 3). */
        int[] focus() {
            Integer[] idx = new Integer[SKILLS.length];
            for (int i = 0; i < idx.length; i++) idx[i] = i;
            Arrays.sort(idx, (a, b) -> Double.compare(Double.isNaN(score[a]) ? 9 : score[a], Double.isNaN(score[b]) ? 9 : score[b]));
            return Arrays.stream(idx).filter(i -> !Double.isNaN(score[i]) && score[i] < 1).limit(3).mapToInt(Integer::intValue).toArray();
        }
    }

    private static volatile Report cached;
    private static volatile boolean reading;
    private static long cachedAt;
    /** The report from the last 40 fights, re-read at most every 20 s in the background (it takes over a second, and the
     *  Ranked screen asks while drawing). null until the first one is ready. */
    static Report report() {
        long now = System.currentTimeMillis();
        if (!reading && now - cachedAt >= 20_000) {
            reading = true; cachedAt = now;
            Thread t = new Thread(() -> { try { cached = read(); } catch (Throwable e) { System.out.println("[Orbit] coach: " + e); } finally { reading = false; } }, "Orbit coach");
            t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); t.start();
        }
        return cached;
    }
    static final class Empty { static final Report REPORT = measure(new ArrayList<>(), 0, 0); }
    private static Report read() {
        List<List<String>> fights = new ArrayList<>();
        int wins = 0, losses = 0;
        try (Stream<Path> files = Files.list(Path.of("fights"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".jsonl")).sorted((a, b) -> b.getFileName().compareTo(a.getFileName())).limit(60).toList()) {
                List<String> lines = Files.readAllLines(f);
                List<String> ticks = new ArrayList<>();
                for (String l : lines) if (l.startsWith("{\"t\":")) ticks.add(l);
                if (ticks.size() < 100) continue;
                String last = lines.get(lines.size() - 1);
                if (last.contains("\"won\"")) wins++; else if (last.contains("\"lost\"")) losses++;
                fights.add(ticks);
                if (fights.size() >= 40) break;
            }
        } catch (Exception e) { /* no fights yet */ }
        return measure(fights, wins, losses);
    }

    private static final Pattern NUM = Pattern.compile("\"([a-z]+)\":(-?[0-9.]+)");
    private static double[] fields(String part, String... keys) {
        double[] out = new double[keys.length];
        Arrays.fill(out, Double.NaN);
        Matcher m = NUM.matcher(part);
        while (m.find()) for (int i = 0; i < keys.length; i++) if (keys[i].equals(m.group(1)) && Double.isNaN(out[i])) out[i] = Double.parseDouble(m.group(2));
        return out;
    }

    static Report measure(List<List<String>> fights, int wins, int losses) {
        double inReach = 0, onTarget = 0, hits = 0, charged = 0, crits = 0, sprintHits = 0, clicks = 0, taken = 0, groundHurts = 0, resets = 0, close = 0, strafing = 0, reachSum = 0;
        for (List<String> T : fights) {
            int n = T.size();
            double[][] me = new double[n][], after = new double[n][];
            for (int i = 0; i < n; i++) {
                String l = T.get(i);
                int o = l.indexOf(",\"o\":{"), e = l.lastIndexOf("},\"ae\"");
                me[i] = fields(o < 0 ? l : l.substring(0, o), "k", "lc", "atk", "hurt", "g", "vy", "sp");
                after[i] = fields(e < 0 ? "" : l.substring(e), "d", "on");
            }
            for (int i = 0; i < n; i++) {
                double k = me[i][0], d = after[i][0];
                boolean on = after[i][1] == 1;
                if (d <= 3.2) { inReach++; if (on) onTarget++; clicks += Double.isNaN(me[i][1]) ? 0 : me[i][1]; }
                if (d <= 4) { close++; if (((int) k & 2) != 0 || ((int) k & 8) != 0) strafing++; }
                if (!Double.isNaN(me[i][2])) {
                    hits++; reachSum += d;
                    if (me[i][2] >= 0.9) charged++;
                    if (me[i][2] >= 0.9 && me[i][4] != 1 && me[i][5] < 0 && me[i][6] != 1) crits++;
                    if (me[i][6] == 1) sprintHits++;
                }
                if (me[i][3] == 1) {
                    taken++;
                    if (i > 0 && me[i - 1][4] == 1) {
                        groundHurts++;
                        for (int j = i - 1; j <= i + 1; j++) if (j >= 0 && j < n && ((int) me[j][0] & 16) != 0 && !(j > 0 && ((int) me[j - 1][0] & 16) != 0)) { resets++; break; }
                    }
                }
            }
        }
        double[] v = {
            pct(onTarget, inReach), pct(charged, hits), pct(hits, clicks), pct(crits, charged), pct(sprintHits, hits), pct(resets, groundHurts), pct(strafing, close),
            hits > 0 ? reachSum / hits : Double.NaN, taken > 0 ? hits / taken : hits > 0 ? hits : Double.NaN };
        double[] s = new double[v.length];
        for (int i = 0; i < v.length; i++) s[i] = Double.isNaN(v[i]) ? Double.NaN : Math.max(0, Math.min(1.25, v[i] / SKILLS[i].target));
        return new Report(v, s, fights.size(), (int) hits, (int) taken, wins, losses);
    }
    private static double pct(double a, double b) { return b > 0 ? a * 100 / b : Double.NaN; }

    static String fmt(int i, double v) {
        if (Double.isNaN(v)) return "-";
        return (SKILLS[i].decimals == 0 ? String.valueOf(Math.round(v)) : String.format(java.util.Locale.ROOT, "%." + SKILLS[i].decimals + "f", v)) + SKILLS[i].unit;
    }

    /** Opens a YouTube search for the skill's tutorial in the player's browser. */
    static void watch(int i) {
        try {
            String url = "https://www.youtube.com/results?search_query=" + java.net.URLEncoder.encode(SKILLS[i].video, "UTF-8");
            new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
        } catch (Exception e) { System.out.println("[Orbit] coach: could not open the video: " + e); }
    }

    /** Self-check: java -cp stutter-agent.jar orbit.agent.Coach */
    public static void main(String[] a) {
        List<String> T = new ArrayList<>();
        for (int t = 0; t < 200; t++) {
            StringBuilder b = new StringBuilder("{\"t\":" + t + ",\"x\":0,\"vy\":" + (t % 50 == 5 ? "-0.3" : "0") + ",\"g\":" + (t % 50 == 5 ? 0 : 1) + ",\"sp\":" + (t % 20 == 0 ? 1 : 0)
                    + ",\"k\":" + ((t % 4 == 0 ? 2 : 1) | (t % 33 == 10 && (t / 33) % 2 == 0 ? 16 : 0)) + ",\"lc\":" + (t % 10 == 0 ? 2 : 0));
            if (t % 20 == 0 || t % 50 == 5) b.append(",\"atk\":1.00");
            if (t % 33 == 10) b.append(",\"hurt\":1");
            b.append(",\"o\":{\"x\":1,\"d\":9},\"ae\":3,\"d\":2.80,\"on\":").append(t % 2).append('}');
            T.add(b.toString());
        }
        Report r = measure(List.of(T), 1, 0);
        check(Math.round(r.value()[0]) == 50, "aim 50%");
        check(Math.round(r.value()[1]) == 100, "timing 100%");
        check(Math.abs(r.value()[3] - 28.57) < 0.1, "crits 28.6%");
        check(Math.round(r.value()[5]) == 50, "jump resets 50%");
        check(Math.abs(r.value()[8] - 2.33) < 0.01, "trade 2.33");
        check(r.focus().length > 0 && Arrays.stream(r.focus()).noneMatch(i -> i == 1), "timing is not a weakness");
        System.out.println("ok");
    }
    private static void check(boolean ok, String w) { if (!ok) throw new AssertionError(w); }
}
