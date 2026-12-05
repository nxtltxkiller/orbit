package orbit.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Orbit's own cost meter: microseconds per frame spent in each Orbit feature (HUD modules, cosmetics, name tags).
 * Off by default and then costs one boolean read per call site. On while the "Orbit Cost" HUD module is enabled, or
 * with -Dorbit.bench=true / -Dorbit.profile=true (then it also logs "[Orbit] cost ..." every 5 s).
 * Render thread only (every call site runs on it), so plain maps.
 */
final class Cost {
    private Cost() {}
    static final boolean FORCED = Boolean.getBoolean("orbit.bench") || Boolean.getBoolean("orbit.profile");
    static volatile boolean on = FORCED;

    private static final Map<String, long[]> acc = new HashMap<>();   // key -> {ns, calls}
    private static long windowStart, frames;
    private static String[] shown = new String[0];

    static long start() { return on ? System.nanoTime() : 0; }
    static void end(String key, long t0) {
        if (t0 == 0) return;
        long[] a = acc.computeIfAbsent(key, k -> new long[2]);
        a[0] += System.nanoTime() - t0; a[1]++;
    }

    /** Once per frame (from Hud.render). Rolls the window every second; logs every 5 s when forced. */
    static void frame() {
        if (!on) { if (windowStart != 0) { acc.clear(); windowStart = 0; frames = 0; shown = new String[0]; } return; }
        long now = System.nanoTime();
        if (windowStart == 0) windowStart = now;
        frames++;
        if (now - windowStart < 1_000_000_000L) return;
        List<Map.Entry<String, long[]>> list = new ArrayList<>(acc.entrySet());
        list.sort((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0]));
        String[] out = new String[Math.min(6, list.size())];
        StringBuilder log = new StringBuilder("[Orbit] cost us/frame over ").append(frames).append(" frames:");
        for (int i = 0; i < list.size(); i++) {
            double us = list.get(i).getValue()[0] / 1000.0 / frames;
            String s = list.get(i).getKey() + " " + (us >= 10 ? String.valueOf(Math.round(us)) : String.format("%.1f", us)) + " us";
            if (i < out.length) out[i] = s;
            log.append(' ').append(s).append(',');
        }
        shown = out;
        if (FORCED && ++logTick % 5 == 0) System.out.println(log);
        acc.clear(); frames = 0; windowStart = now;
    }
    private static int logTick;

    /** The last second's top costs, for the HUD module. */
    static String[] top() { return shown; }
}
