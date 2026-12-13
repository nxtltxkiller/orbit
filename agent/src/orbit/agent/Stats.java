package orbit.agent;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;

/**
 * Frame-time statistics and bottleneck detection over a rolling window (default 60 s; -Dorbit.bench.window=N for
 * benchmarks). Fed from Meter.minuteFrame on the render thread: one histogram increment per frame, no allocation.
 *
 * At the end of each window it logs one line:
 *   [Orbit] perf 60s avg 1712 low1 1180 low01 640 p50 0.55 p99 0.91 p999 1.62 worst 4.1 ms | gc 12 ms/3 alloc 310 MB/s
 *   heap 1180/4608 MB cpu 31% | bound gpu 48% render 30% tick 9% orbit 4% chunk 3% sync 1% gc 0.7% (frames 102720)
 * "low1"/"low01" are the 1% and 0.1% lows (average FPS of the slowest 1% / 0.1% of frames). "bound" splits render-thread
 * time by what it was doing (sampled every 5 ms while the window runs), and names the bottleneck:
 *   gpu = waiting on present/swap or a GPU fence, render = CPU-side draw submission, tick = client/world tick on the
 *   render thread, chunk = Sodium chunk upload/sort, sync = waiting on a lock, orbit = Orbit's own code, gc = GC pauses.
 * Sampling costs a thread handshake per sample, so it runs only with -Dorbit.bench / -Dorbit.profile or perf.monitor on.
 */
final class Stats {
    private Stats() {}

    static final long WINDOW_NS = Math.max(5, Long.getLong("orbit.bench.window", 60)) * 1_000_000_000L;
    private static final int BUCKETS = 5000;               // 10 us buckets up to 50 ms
    private static final int[] hist = new int[BUCKETS];
    private static long over; private static double overMs;   // frames past 50 ms, kept exactly
    private static long start, frames;
    private static double sumMs, worst;
    // last window's numbers, for the HUD and the Director
    static volatile int avgFps, low1, low01;
    static volatile double p99Ms;
    static volatile String bound = "";

    // present time (flipFrame: swap + input poll), 10 us buckets up to 20 ms
    private static final int[] pres = new int[2000];
    private static long presN; private static double presSum;
    static void present(long ns) {
        double ms = ns / 1e6; presN++; presSum += ms; lastPres = ms;
        pres[Math.min(pres.length - 1, (int) (ms * 100))]++;
    }
    private static double presPct(double q) {
        long want = (long) Math.ceil(presN * q), seen = 0;
        for (int i = 0; i < pres.length; i++) { seen += pres[i]; if (seen >= want) return (i + 0.5) / 100.0; }
        return 20;
    }

    // frames that ran a client tick vs the rest (is the 1% low the 20 tick frames a second?)
    static volatile boolean ticked; private static long tickN; private static double tickMs, tickMax;
    // frames slower than the last window's p99: how much of them was present, and how many ran a tick
    private static double lastPres, slowMs, slowPres; private static long slowN, slowTick;
    static void frame(long now, double ms) {
        Director.frame(now, ms);
        Exp.frame(now, ms);
        boolean tk = ticked;
        if (tk) { ticked = false; tickN++; tickMs += ms; if (ms > tickMax) tickMax = ms; }
        if (p99Ms > 0 && ms > p99Ms) { slowN++; slowMs += ms; slowPres += lastPres; if (tk) slowTick++; }
        lastPres = 0;
        if (start == 0) { start = now; window(); }
        frames++; sumMs += ms; if (ms > worst) worst = ms;
        int b = (int) (ms * 100);
        if (b >= BUCKETS) { over++; overMs += ms; } else hist[b]++;
        if (now - start >= WINDOW_NS) { report(now); start = now; }
    }

    // ------------------------------------------------------------------ the window's report
    private static void report(long now) {
        if (frames < 300) { reset(); return; }
        double avg = frames * 1000 / sumMs;
        double s1 = slowest(Math.max(1, frames / 100)), s01 = slowest(Math.max(1, frames / 1000));
        avgFps = (int) Math.round(avg); low1 = (int) Math.round(1000 / s1); low01 = (int) Math.round(1000 / s01);
        double p50 = pct(0.50), p99 = pct(0.99), p999 = pct(0.999);
        p99Ms = p99;
        long[] gc = gc(); long gcMs = gc[0] - gc0[0], gcN = gc[1] - gc0[1];
        double secs = (now - start) / 1e9;
        long alloc = allocated(); double mbps = alloc0 >= 0 && alloc >= 0 ? (alloc - alloc0) / 1048576.0 / secs : -1;
        Runtime rt = Runtime.getRuntime();
        long heap = (rt.totalMemory() - rt.freeMemory()) >> 20, max = rt.maxMemory() >> 20;
        int cpu = cpu();
        StringBuilder sb = new StringBuilder(220);
        sb.append("[Orbit] perf ").append(Math.round(secs)).append("s avg ").append(avgFps).append(" low1 ").append(low1).append(" low01 ").append(low01)
          .append(" p50 ").append(f2(p50)).append(" p99 ").append(f2(p99)).append(" p999 ").append(f2(p999)).append(" worst ").append(f2(worst)).append(" ms")
          .append(" | gc ").append(gcMs).append(" ms/").append(gcN).append(" alloc ").append(mbps < 0 ? "?" : String.valueOf(Math.round(mbps))).append(" MB/s")
          .append(" heap ").append(heap).append('/').append(max).append(" MB cpu ").append(cpu < 0 ? "?" : cpu + "%");
        String b = bottleneck(gcMs / 10.0 / secs);
        bound = b;
        if (!b.isEmpty()) sb.append(" | bound ").append(b);
        if (presN > 0) sb.append(" | present avg ").append(f2(presSum / presN)).append(" p50 ").append(f2(presPct(0.5))).append(" p95 ").append(f2(presPct(0.95))).append(" p99 ").append(f2(presPct(0.99))).append(" ms share ").append(Math.round(presSum / sumMs * 100)).append('%');
        sb.append(" p95 ").append(f2(pct(0.95)));
        sb.append(" (frames ").append(frames).append(')');
        if (tickN > 0) sb.append(" | tickframes ").append(tickN).append(" avg ").append(f2(tickMs / tickN)).append(" max ").append(f2(tickMax)).append(" rest ").append(f2((sumMs - tickMs) / Math.max(1, frames - tickN)));
        if (slowN > 0) sb.append(" | slow ").append(slowN).append(" avg ").append(f2(slowMs / slowN)).append(" pres ").append(f2(slowPres / slowN)).append(" tick ").append(slowTick * 100 / slowN).append('%');
        sb.append(Exp.split());
        sb.append(Bench.toggleWindow());
        System.out.println(sb);
        if (PROFILE && !orbitHot.isEmpty()) {   // -Dorbit.profile: where the "orbit" share goes
            // one line each: test-launch keeps only the first 300 characters of a line
            orbitHot.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(14).forEach(e -> System.out.println("[Orbit] perf hot x" + e.getValue() + " " + e.getKey().replace("net.fabricmc.fabric.api.client.rendering.v1.", "fabric.").replace("jdk.proxy2.", "")));
            orbitHot.clear();
        }
        reset();
    }
    private static void reset() {
        java.util.Arrays.fill(pres, 0); presN = 0; presSum = 0;
        java.util.Arrays.fill(hist, 0); over = 0; overMs = 0; frames = 0; sumMs = 0; worst = 0; tickN = 0; tickMs = 0; tickMax = 0; slowN = 0; slowMs = 0; slowPres = 0; slowTick = 0;
        window();
    }
    /** Average frame time (ms) of the slowest n frames. */
    private static double slowest(long n) {
        double sum = 0; long got = Math.min(n, over);
        sum += over == 0 ? 0 : overMs * got / over;
        for (int i = BUCKETS - 1; i >= 0 && got < n; i--) { long take = Math.min(hist[i], n - got); sum += take * (i + 0.5) / 100.0; got += take; }
        return got == 0 ? 1 : sum / got;
    }
    /** Frame time (ms) at percentile q. */
    private static double pct(double q) {
        long want = (long) Math.ceil(frames * q), seen = 0;
        for (int i = 0; i < BUCKETS; i++) { seen += hist[i]; if (seen >= want) return (i + 0.5) / 100.0; }
        return over > 0 ? overMs / over : 50;
    }
    private static String f2(double v) { return String.valueOf(Math.round(v * 100) / 100.0); }

    // ------------------------------------------------------------------ JVM counters (read once per window)
    private static final List<GarbageCollectorMXBean> GCS = ManagementFactory.getGarbageCollectorMXBeans();
    private static long[] gc0 = new long[2];
    private static long alloc0 = -1;
    private static volatile Thread render;
    private static long[] gc() {
        long t = 0, n = 0;
        for (GarbageCollectorMXBean g : GCS) {
            // concurrent cycle counters (G1 Concurrent GC, ZGC Cycles) are not pauses
            String nm = g.getName();
            if (nm.contains("Concurrent") || nm.contains("Cycles")) continue;
            t += Math.max(0, g.getCollectionTime()); n += Math.max(0, g.getCollectionCount());
        }
        return new long[] { t, n };
    }
    private static long allocated() {
        try {
            Thread r = render;
            if (r == null) return -1;
            return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getThreadAllocatedBytes(r.getId());
        } catch (Throwable t) { return -1; }
    }
    private static int cpu() {
        try { double v = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getProcessCpuLoad(); return v < 0 ? -1 : (int) Math.round(v * 100); }
        catch (Throwable t) { return -1; }
    }
    private static void window() {
        gc0 = gc(); alloc0 = allocated();
        synchronized (cats) { java.util.Arrays.fill(cats, 0); }
    }

    // ------------------------------------------------------------------ bottleneck sampler
    static final String[] CAT = { "gpu", "render", "tick", "chunk", "sync", "orbit", "limit" };
    private static final long[] cats = new long[CAT.length];
    private static String orbitAt;   // sampler thread only
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> orbitHot = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile boolean sampling;
    static boolean monitoring() { return PROFILE || Hud.ready() && Hud.b("perf", "monitor", false); }
    private static final boolean PROFILE = Boolean.getBoolean("orbit.profile");   // not orbit.bench: A/B runs must not pay for sampling
    /** Competitive needs to know when it's GPU-bound: a light sample (every 20 ms) runs for it too. */
    private static boolean light() { return Hud.ready() && Director.profile() == 1; }

    /** Meter.frame: remembers the render thread and starts the sampler once. */
    static void renderThread(Thread t) {
        if (render == null) render = t;
        if (sampling) return;
        sampling = true;
        Thread s = new Thread(() -> {
            for (;;) {
                boolean full = monitoring(), lite = !full && light();
                try { Thread.sleep(full ? 5 : lite ? 20 : 250); } catch (InterruptedException e) { return; }   // asleep when unused
                Thread r = render;
                if (r == null || !full && !lite) continue;
                int c = classify(r.getStackTrace());
                if (c >= 0) synchronized (cats) { cats[c]++; }
            }
        }, "Orbit bottleneck sampler");
        s.setDaemon(true);
        s.start();
    }
    private static int classify(StackTraceElement[] st) {
        boolean tick = false, orbit = false;
        // a frame cap's own wait (park/spin inside Perf or Director pace) is the limiter, not a lock: look for it first
        for (int i = 0; i < st.length && i < 6; i++) {
            String c = st[i].getClassName(), m = st[i].getMethodName();
            if (c.equals("orbit.agent.Director") && m.equals("pace") || c.equals("orbit.agent.Perf") && (m.equals("pace") || m.equals("limit"))) return 6;
        }
        for (int i = 0; i < st.length && i < 40; i++) {
            String c = st[i].getClassName(), m = st[i].getMethodName();
            if (i < 6) {
                if (m.contains("SwapBuffers") || m.contains("glFinish") || m.contains("ClientWaitSync") || m.contains("vkQueuePresent") || m.contains("vkWaitForFences") || m.contains("nglfwSwap")) return 0;
                if (m.equals("glfwWaitEventsTimeout") || m.contains("limitDisplayFPS") || c.equals("orbit.agent.Perf") && (m.equals("limit") || m.equals("pace")) || c.equals("orbit.agent.Director") && m.equals("pace")) return 6;
                if (c.startsWith("java.util.concurrent.locks") || m.equals("park") || m.equals("wait") && c.equals("java.lang.Object")) return 4;
            }
            if (c.startsWith("net.caffeinemc.mods.sodium.client.render.chunk") || c.contains("ChunkUpload") || c.contains("SectionRenderData")) return 3;
            if (!orbit && c.startsWith("orbit.agent.") && !c.equals("orbit.agent.Meter") && !c.equals("orbit.agent.Stats")) {
                orbit = true;
                if (PROFILE) { orbitAt = (i > 1 ? "[" + st[0].getClassName().replace("net.minecraft.", "mc.").replace("org.lwjgl.", "lwjgl.") + "." + st[0].getMethodName() + "] " : "") + (i > 0 ? st[i - 1].getClassName().replace("net.minecraft.", "mc.").replace("org.lwjgl.", "lwjgl.") + "." + st[i - 1].getMethodName() + " > " : "") + c.substring(12) + "." + m; for (int k = 1; k <= 3 && i + k < st.length; k++) orbitAt = orbitAt + " < " + st[i + k].getClassName().replace("orbit.agent.", "").replace("net.minecraft.", "mc.") + "." + st[i + k].getMethodName(); }
                // keep the deepest Orbit frame's caller chain short: the first Orbit frame from the top is the hot one
            }
            // MinecraftClient.tick (class_310.method_1574) is the client tick, which also drives the world tick
            if (c.equals("net.minecraft.class_310") && m.equals("method_1574")) tick = true;
        }
        if (tick) return 2;
        if (orbit) { if (PROFILE && orbitAt != null) orbitHot.merge(orbitAt, 1, Integer::sum); return 5; }
        return 1;
    }
    /** "gpu 48% render 30% ..." with the biggest first, or "" when nothing was sampled. */
    private static String bottleneck(double gcPct) {
        long[] c; synchronized (cats) { c = cats.clone(); }
        long total = 0; for (int i = 0; i < c.length - 1; i++) total += c[i];   // limiter time is not a bottleneck
        if (total < 20) return "";
        Integer[] idx = new Integer[c.length - 1];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        java.util.Arrays.sort(idx, (a, b) -> Long.compare(c[b], c[a]));
        StringBuilder sb = new StringBuilder();
        for (int i : idx) if (c[i] > 0) sb.append(CAT[i]).append(' ').append(Math.round(c[i] * 100.0 / total)).append("% ");
        sb.append("gc ").append(Math.round(gcPct * 10) / 10.0).append('%');
        return sb.toString();
    }
    /** The single biggest category of the last window ("gpu", "render", ...), or "" before the first window. */
    static String top() { String b = bound; int sp = b.indexOf(' '); return sp < 0 ? b : b.substring(0, sp); }
}
