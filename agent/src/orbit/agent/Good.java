package orbit.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * Last known good settings. After a world has run for a minute, a copy of options.txt, Orbit's hud.properties and
 * Sodium's options goes to config/orbit/good/<date>/ (one folder per day, the newest 5 kept). ".orbit restore" lists
 * them; ".orbit restore <date>" marks one, and the next launch puts it back before Minecraft reads anything (the game
 * writes options.txt when it closes, so a restore while it runs would be overwritten).
 */
final class Good {
    private Good() {}
    static final Path DIR = Path.of("config", "orbit", "good");
    private static final String[] FILES = { "options.txt", "config/orbit/hud.properties", "config/sodium-options.json" };
    private static long seenAt;
    private static final boolean TEST = Boolean.getBoolean("orbit.test") || Boolean.getBoolean("orbit.bench") || System.getProperties().stringPropertyNames().stream().anyMatch(k -> k.startsWith("orbit.test.") || k.startsWith("orbit.bench."));
    private static boolean done;

    /** Every frame in a world (Hud): one snapshot per launch, a minute after the world loaded. */
    static void tick(long now) {
        if (done) return;
        if (TEST) { done = true; return; }   // test games run windowed and muted: never save those as good
        if (seenAt == 0) { seenAt = now; return; }
        if (now - seenAt < 60_000) return;
        done = true;
        Thread t = new Thread(Good::snapshot, "Orbit settings snapshot");
        t.setDaemon(true); t.start();
    }

    static void snapshot() {
        try {
            Path day = DIR.resolve(java.time.LocalDate.now().toString());
            Files.createDirectories(day);
            for (String f : FILES) {
                Path src = Path.of(f);
                if (Files.exists(src)) Files.copy(src, day.resolve(src.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
            List<Path> all = days();
            for (int i = 5; i < all.size(); i++) for (String f : FILES) Files.deleteIfExists(all.get(i).resolve(Path.of(f).getFileName()));
            for (int i = 5; i < all.size(); i++) Files.deleteIfExists(all.get(i));
        } catch (Exception e) { System.out.println("[Orbit] settings snapshot: " + e); }
    }

    /** Newest first. */
    static List<Path> days() throws Exception {
        if (!Files.isDirectory(DIR)) return List.of();
        try (var s = Files.list(DIR)) {
            return s.filter(p -> Files.isDirectory(p) && p.getFileName().toString().matches("\\d{4}-\\d{2}-\\d{2}"))
                    .sorted(java.util.Comparator.comparing((Path p) -> p.getFileName().toString()).reversed()).toList();
        }
    }

    /** .orbit restore [date]: the reply line. */
    static String command(String arg) throws Exception {
        List<Path> all = days();
        if (all.isEmpty()) return "No saved settings yet: Orbit saves them after a minute in a world.";
        if (arg.isBlank()) return "Saved settings: " + String.join(", ", all.stream().map(p -> p.getFileName().toString()).toList()) + "  ·  .orbit restore <date>";
        Path day = DIR.resolve(arg.trim());
        if (!all.contains(day)) return "No saved settings from " + arg.trim();
        Files.writeString(DIR.resolve("restore"), arg.trim());
        return "Settings from " + arg.trim() + " come back when you start the game again. Close it now.";
    }

    /** premain, before anything reads the files: a restore marked by ".orbit restore <date>". */
    static void boot() {
        Path mark = DIR.resolve("restore");
        try {
            if (!Files.exists(mark)) return;
            String date = Files.readString(mark).trim();
            Files.delete(mark);
            Path day = DIR.resolve(date);
            if (!date.matches("\\d{4}-\\d{2}-\\d{2}") || !Files.isDirectory(day)) return;
            for (String f : FILES) {
                Path saved = day.resolve(Path.of(f).getFileName());
                if (Files.exists(saved)) Files.copy(saved, Path.of(f), StandardCopyOption.REPLACE_EXISTING);
            }
            System.out.println("[Orbit] settings restored from " + date);
        } catch (Exception e) { System.out.println("[Orbit] settings restore: " + e); }
    }

    /** Self-check in a temp folder: java -cp agent/build -Duser.dir=<temp> orbit.agent.Good (run with the temp folder as working dir). */
    public static void main(String[] a) throws Exception {
        Files.createDirectories(Path.of("config", "orbit"));
        Files.writeString(Path.of("options.txt"), "fullscreen:true\n");
        Files.writeString(Path.of("config/orbit/hud.properties"), "a=1\n");
        snapshot();
        Files.writeString(Path.of("options.txt"), "fullscreen:false\n");
        String day = java.time.LocalDate.now().toString();
        String r = command(day);
        if (!r.startsWith("Settings from")) throw new AssertionError(r);
        boot();
        if (!Files.readString(Path.of("options.txt")).equals("fullscreen:true\n")) throw new AssertionError("not restored");
        if (Files.exists(DIR.resolve("restore"))) throw new AssertionError("mark left");
        if (!command("1999-01-01").startsWith("No saved")) throw new AssertionError("bad date accepted");
        System.out.println("ok");
    }
}
