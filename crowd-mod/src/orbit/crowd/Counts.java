package orbit.crowd;

import java.util.HashMap;

/** Bench: -Dorbit.crowd.counts=true prints what one frame draws (every 5 s): how many draws and faces of each kind. */
public final class Counts {
    private Counts() {}
    public static final boolean ON = Boolean.getBoolean("orbit.crowd.counts");
    private static final HashMap<String, int[]> now = new HashMap<>(); private static long at;
    public static void draw(String kind, int vertices) { int i = kind.indexOf('['), j = kind.indexOf(':', i + 11); int[] n = now.computeIfAbsent(j > 0 ? kind.substring(i + 1, j) : kind, k -> new int[2]); n[0]++; n[1] += vertices / 4;
        long t = System.nanoTime();
        if (t - at < 5_000_000_000L) return;
        double frames = Math.max(1, net.minecraft.class_310.method_1551().method_47599() * 5.0);
        StringBuilder b = new StringBuilder("[Orbit crowd] draws per frame:");
        now.entrySet().stream().sorted((x, y) -> y.getValue()[0] - x.getValue()[0]).limit(40).forEach(e -> b.append(String.format(java.util.Locale.ROOT, " | %s %.1f x %d faces", e.getKey(), e.getValue()[0] / frames, e.getValue()[1] / Math.max(1, e.getValue()[0]))));
        System.out.println(b); now.clear(); at = t;
    }
}
