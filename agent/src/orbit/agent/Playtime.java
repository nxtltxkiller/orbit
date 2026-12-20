package orbit.agent;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Playtime on Orbit: minutes spent in a world (singleplayer or a server) while playing through Orbit, kept in
 * ~/.orbit/playtime.json and saved every minute. Milestones unlock rewards (REWARDS); the launcher reads the same file.
 */
final class Playtime {
    private Playtime() {}
    private static final Path FILE = Path.of(System.getProperty("user.home"), ".orbit", "playtime.json");
    private static long minutes = -1, lastTick, carryMs, lastSent = -1;

    /** { hours needed, kind (0 trail, 1 kill effect, 2 name glow, 3 cape, 4 badge), value, name } */
    static final Object[][] REWARDS = {
        { 10, 2, 1, "Gold name glow" }, { 25, 0, 1, "Ember trail" }, { 50, 1, 1, "Gold burst kill effect" }, { 100, 3, 0, "Centurion cape" },
        { 150, 0, 2, "Starlight trail" }, { 250, 1, 2, "Soul flames kill effect" }, { 400, 2, 2, "Rainbow name glow" },
        { 600, 0, 3, "Dragon fire trail" }, { 1000, 1, 3, "Lightning kill effect" } };
    /** Hours a reward needs (0 = free). */
    static int hoursFor(int kind, int value) {
        for (Object[] r : REWARDS) if ((int) r[1] == kind && (int) r[2] == value) return (int) r[0];
        return 0;
    }

    static synchronized long minutes() {
        if (minutes < 0) {
            try { if (Files.exists(FILE)) { java.util.regex.Matcher mm = java.util.regex.Pattern.compile("\"minutes\":(\\d+)").matcher(Ranked.read(FILE)); if (mm.find()) minutes = Long.parseLong(mm.group(1)); } if (minutes < 0) minutes = 0; } catch (Exception e) { return 0; }   // could not read it: ask again, never count from 0
        }
        return minutes;
    }
    static double hours() { return minutes() / 60.0; }
    static boolean unlocked(int hoursNeeded) { return true; }   // every reward for everybody now (owner asked, 2026-12-06); hours still show as stats
    static boolean unlockedKind(int kind, int value) {
        if (value <= 0) return true;
        for (Object[] r : REWARDS) if ((int) r[1] == kind && (int) r[2] == value) return unlocked((int) r[0]);
        return true;
    }

    /** "<uuid> pt <minutes> <name>" on the relay (same topic as SR), off the game thread. */
    private static void publish(long mins) {
        java.util.UUID me = Pets.me(); String name = Ranked.myName();
        if (me == null || name == null || name.isEmpty()) { lastSent = -1; return; }
        Thread t = new Thread(() -> {
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) java.net.URI.create("https://ntfy.sh/" + Pets.TOPIC).toURL().openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setConnectTimeout(8000); c.setReadTimeout(8000); c.setRequestProperty("User-Agent", "Orbit");
                c.getOutputStream().write(Relay.sign(me.toString().replace("-", "") + " pt " + mins + " " + name).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                c.getResponseCode();
            } catch (Throwable ignored) {}
        }, "Orbit playtime");
        t.setDaemon(true); t.start();
    }
    /** Called every frame from the HUD: counts real time while in a world, saves once a minute. */
    static synchronized void tick(boolean inWorld) {
        long now = System.currentTimeMillis();
        if (lastTick != 0 && inWorld) carryMs += Math.min(now - lastTick, 5000);   // never count a long freeze or sleep
        lastTick = now;
        if (carryMs >= 60_000) {
            minutes();
            if (minutes < 0) return;
            long add = carryMs / 60_000; minutes += add; carryMs %= 60_000;
            for (long k = 0; k < add; k++) try { Winter.minute(); } catch (Throwable ignored) {}
            if (minutes / 30 != lastSent / 30 || lastSent < 0) { lastSent = minutes; publish(minutes); }   // the owner's Admin page lists everyone's
            try { Files.createDirectories(FILE.getParent()); Ranked.atomicWrite(FILE, "{\"minutes\":" + minutes + "}"); } catch (Exception ignored) {}
        }
    }
}
