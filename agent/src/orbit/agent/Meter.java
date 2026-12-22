package orbit.agent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * frame(): called on the render thread once per frame (RenderSystem.flipFrame).
 * enter()/exit(): around every glfwPollEvents(), on whichever thread polls input.
 *
 * "Pause - pollEvents - Nms": an input poll ON THE RENDER THREAD took >= 20 ms, so the picture
 *   froze (same threshold and wording as Lunar's detector, so both launchers compare 1:1).
 * "[Orbit] Poll-thread pause - Nms": a slow poll on a separate input thread (e.g. with Ixeris);
 *   frames keep rendering, so it is logged but not counted as a freeze.
 * "[Orbit] Hitch - Nms": a whole frame took >= 50 ms while recent frames were smooth (< 20 ms
 *   average). Time inside Minecraft's own FPS limiter (menus, AFK) is excluded.
 * "[Orbit] FPS dips - N frames ...": at high FPS, frames that took 5x the usual time (e.g. 1 ms
 *   frames suddenly taking 10 ms: 1000 FPS dropping to 100 on a wind charge). Summed per 5 s so a
 *   burst is one line, with the code that was running during the slow frames.
 * "[Orbit] Agent bench fps N": only with -Dorbit.bench=true, the frames of each full second, so a
 *   benchmark (Submergeble's auto-tuner) gets an FPS number on OpenGL too, not just Vulkan.
 *
 * Lines end with " @ <code> (n/m)": a sampler thread snapshots the stalled thread every 3 ms,
 * and the most frequent snapshot names what was running.
 */
public final class Meter {
    private static volatile Thread render;      // thread that calls flipFrame (or, before that, polls)
    private static volatile Thread poller;
    private static volatile boolean inPoll;
    private static volatile boolean frameHooked;
    private static volatile long pollStartNs;
    private static volatile long frameStartNs;
    private static double avgFrameMs;
    private static boolean samplerStarted;
    private static final Map<String, Integer> pollSamples = new ConcurrentHashMap<>();
    private static final Map<String, Integer> frameSamples = new ConcurrentHashMap<>();
    private static final Map<String, Integer> dipSamples = new ConcurrentHashMap<>();
    private static volatile double sampleAfterMs = 30;   // start sampling a frame once it runs this long
    private static int dips;
    private static double dipWorstMs;
    private static long dipWindowNs;
    private static final boolean BENCH = Boolean.getBoolean("orbit.bench");
    private static int benchFrames;
    private static long benchWindowNs;

    private Meter() {}

    private static final boolean SPIKES = Boolean.getBoolean("orbit.bench.spikes");   // test only: every frame over 5 ms, with when and where
    private static long gcs() { long n = 0; for (var g : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) n += g.getCollectionCount(); return n; }

    public static void frame() {
        if (Fences.ON) Fences.frame();
        if (Ab.RUN) Ab.frame(); else if (Ab.TIMED) Ab.timeFrame();
        if (!frameHooked) {
            frameHooked = true; render = Thread.currentThread();
            // experiment (-Dorbit.rtprio=true): the render thread at Windows THREAD_PRIORITY_HIGHEST, so chunk builders and
            // background threads never preempt the frame on a busy core
            if (Boolean.getBoolean("orbit.rtprio")) { render.setPriority(Thread.MAX_PRIORITY); System.out.println("[Orbit] render thread priority: max"); }
        }
        Stats.renderThread(render);
        endFrame(System.nanoTime());
        frames++;
        if (Ab.paceOld()) Director.pace(); else toShow = true;
        AiFrames.frame();   // the AI's frame recorder shoots finished frames only
        Exp.tick();   // FPS experiments: settings changes, A/B flips (render thread: GLFW + the core hint need it)
        Pets.testShot();
        Party.testShot();
        TitleMenu.testShot();
        Standby.frame();
        flipStart = System.nanoTime();   // last: present time must not include the cap's wait or test shots
    }

    /** The game slept until Play was pressed (Standby): no frame took that long. */
    static void woke() { frameStartNs = 0; frameSamples.clear(); dipWindowNs = 0; }

    private static long flipStart;
    private static boolean toShow;
    private static long frames, swapped;   // the pace test sees each swap once, whichever order runs
    /** Right after the buffer swap (Exp.swapOut): the cap waits here, when the finished frame is already on its way to the
     *  screen and before the game reads the mouse for the next one. Waiting before the swap held every frame back. */
    static void shown() {
        long t = System.nanoTime();
        if (Ab.PACE != null && swapped != frames) { swapped = frames; Ab.shown(t); }
        if (!toShow) return;
        toShow = false;
        Director.pace();
        flipStart += System.nanoTime() - t;   // present time never includes the cap's wait
    }
    /** End of RenderSystem.flipFrame: how long presenting the frame (swap + poll) took. */
    public static void flipped() { shown(); if (flipStart != 0) { long ns = System.nanoTime() - flipStart; Stats.present(ns); Exp.present(ns); } }
    static Thread renderThread() { return render; }

    public static void enter() {
        long now = System.nanoTime();
        Thread t = Thread.currentThread();
        if (render == null) render = t;
        if (!frameHooked && t == render) endFrame(now); // fallback: frames measured at the poll
        poller = t;
        pollSamples.clear();
        pollStartNs = now;
        inPoll = true;
    }

    public static void exit() {
        inPoll = false;
        long ns = System.nanoTime() - pollStartNs, ms = ns / 1_000_000L;
        if (Thread.currentThread() == render) Exp.poll(ns);
        if (ms < 20) return;
        if (Thread.currentThread() == render) System.out.println("Pause - pollEvents - " + ms + "ms" + where(pollSamples));
        else System.out.println("[Orbit] Poll-thread pause - " + ms + "ms" + where(pollSamples));
    }

    private static synchronized void endFrame(long now) {
        if (!samplerStarted) { samplerStarted = true; startSampler(); }
        if (BENCH) {
            // A gap of 2 s or more (loading, a frozen window) starts a fresh window instead of one tiny second.
            if (benchWindowNs == 0 || now - benchWindowNs >= 2_000_000_000L) { benchWindowNs = now; benchFrames = 0; }
            benchFrames++;
            if (now - benchWindowNs >= 1_000_000_000L) {
                System.out.println("[Orbit] Agent bench fps " + benchFrames);
                benchFrames = 0; benchWindowNs = now;
            }
        }
        if (frameStartNs != 0) {
            double frameMs = (now - frameStartNs) / 1e6;
            String at = where(frameSamples);
            if (SPIKES && frameMs > 5) System.out.println(String.format("[Orbit] spike %.1f ms at %d%s gc %d", frameMs, now / 1_000_000L % 1_000_000, at, gcs()));
            // the sampler starts too late to see a 60 FPS menu wait, so the cap itself says so too
            int idle = Perf.idleCap;
            boolean limiter = at.contains("glfwWaitEventsTimeout") || at.contains("limitDisplayFPS") || idle > 0 && frameMs < 1500.0 / idle;
            if (!limiter && frameMs > 4 && frameMs < 250) spike(frameMs, at);
            if (!limiter && frameMs < 250) drop(frameMs, at);
            if (!limiter) minuteFrame(now, frameMs); else Exp.drop();   // tabbed-out / menu-capped frames would fake a bad 1% low
            if (frameMs >= 50 && avgFrameMs > 0 && avgFrameMs < 20 && !limiter) {
                System.out.println("[Orbit] Hitch - " + Math.round(frameMs) + "ms" + at);
                if (SPIKES) { StringBuilder all = new StringBuilder(); frameSamples.forEach((k, v) -> all.append("\n   ").append(v).append("x ").append(k)); System.out.println("[Orbit] hitch parts" + all); }
            } else if (!limiter && avgFrameMs > 0 && avgFrameMs < 8 && frameMs >= Math.max(8, avgFrameMs * 5)) {
                dips++;
                dipWorstMs = Math.max(dipWorstMs, frameMs);
                frameSamples.forEach((k, v) -> dipSamples.merge(k, v, Integer::sum));
            }
            avgFrameMs = avgFrameMs == 0 ? frameMs : avgFrameMs * 0.95 + Math.min(frameMs, 100) * 0.05;
            // Sample a frame early enough to catch dips: at 1000 FPS a 10 ms frame is already slow.
            sampleAfterMs = avgFrameMs < 8 ? Math.max(3, avgFrameMs * 3) : 30;
        }
        if (dipWindowNs == 0) dipWindowNs = now;
        if (now - dipWindowNs >= 5_000_000_000L) {
            if (dips >= 3) {
                System.out.println("[Orbit] FPS dips - " + dips + " frames over " + Math.round(Math.max(8, avgFrameMs * 5))
                        + "ms in 5s, worst " + Math.round(dipWorstMs) + "ms, normal " + String.format("%.1f", avgFrameMs) + "ms" + where(dipSamples));
            }
            dips = 0; dipWorstMs = 0; dipSamples.clear(); dipWindowNs = now;
        }
        frameSamples.clear();
        frameStartNs = now;
    }

    // Once a minute of play: "[Orbit] fps 60s avg N, 1% low N, worst N ms" so a real session's numbers are in the log
    // (the dip lines alone never said what normal was). A 50 us frame-time histogram gives an exact 1% low with no
    // per-frame allocation. Frames over 250 ms (loading, alt-tab) are left out.
    // The slow frames of that minute by cause, so one real session names what to fix: "ms x count @ code".
    private static final Map<String, double[]> spikes = new java.util.HashMap<>();
    /** A collection ended during the last {@code ms}. Only asked for slow frames. */
    private static boolean gcWithin(double ms) {
        long up = java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime();
        for (var g : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans())
            if (g instanceof com.sun.management.GarbageCollectorMXBean b && b.getLastGcInfo() != null && b.getLastGcInfo().getEndTime() >= up - ms - 2) return true;
        return false;
    }
    private static void spike(double ms, String at) {
        String why = gcWithin(ms) ? " @ garbage collection" : at.isEmpty() ? " @ ?" : at.replaceAll(" \\(\\d+/\\d+\\)$", "");
        double[] v = spikes.computeIfAbsent(why, k -> new double[2]);
        v[0] += ms; v[1]++;
    }
    private static void spikeReport() {
        spikes.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0])).limit(6)
            .forEach(e -> System.out.println(String.format("[Orbit] slow frames: %.0f ms x%.0f%s", e.getValue()[0], e.getValue()[1], e.getKey())));
        spikes.clear();
    }

    // Drops: frames longer than one refresh of the monitor. At any FPS above the refresh rate these are the only frames
    // you can see: the screen shows the same picture twice. Counted per minute (logged with their main cause) and over
    // the last 60 s for the Frame Time HUD ("0 drops" is the goal).
    static volatile int drops60;
    private static final int[] dropSec = new int[60];
    private static int dropMinute, dropAt; private static long dropSecStart;
    private static final Map<String, Integer> dropWhy = new java.util.HashMap<>();
    static volatile Map<String, Integer> lastDropWhy = Map.of(); static volatile int lastDropMinute;   // the last full minute (Doctor)
    /** This minute so far plus the last full one (render thread). */
    static Map<String, Integer> recentDrops() { Map<String, Integer> m = new java.util.HashMap<>(lastDropWhy); dropWhy.forEach((k, v) -> m.merge(k, v, Integer::sum)); return m; }
    private static void drop(double ms, String at) {
        long now = System.nanoTime();
        if (dropSecStart == 0) dropSecStart = now;
        while (now - dropSecStart >= 1_000_000_000L) { dropSecStart += 1_000_000_000L; dropAt = (dropAt + 1) % 60; drops60 -= dropSec[dropAt]; dropSec[dropAt] = 0; }
        int hz = Perf.refreshCached();
        if (hz <= 0 && ms > 4) hz = Perf.refreshHz();   // first read only (the FPS guard and the director refresh it later)
        if (hz <= 0 || ms <= 1000.0 / hz) return;
        dropSec[dropAt]++; drops60++; dropMinute++;
        dropWhy.merge(gcWithin(ms) ? "garbage collection" : at.isEmpty() ? "?" : at.replaceAll(" \\(\\d+/\\d+\\)$", "").replaceFirst("^ @ ", ""), 1, Integer::sum);
    }
    private static void dropReport() {
        if (dropMinute > 0) System.out.println("[Orbit] drops 60s: " + dropMinute + " frames over one refresh (" + Perf.refreshCached() + " Hz) | "
            + dropWhy.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(3).map(e -> e.getValue() + "x " + e.getKey()).collect(java.util.stream.Collectors.joining(" | ")));
        lastDropWhy = new java.util.HashMap<>(dropWhy); lastDropMinute = dropMinute;
        dropMinute = 0; dropWhy.clear();
    }

    private static final int[] hist = new int[1000];   // 50 us buckets up to 50 ms; longer frames land in the last
    private static long minuteStart, minuteFrames;
    private static double minuteMs, minuteWorst;
    // Last full second, for the Frame Time HUD module: average FPS and the slowest frame (limiter frames excluded).
    static volatile int secFps; static volatile double secWorst;
    private static long secStart; private static int secFrames; private static double secMax;
    private static void minuteFrame(long now, double frameMs) {
        Stats.frame(now, Math.min(frameMs, 1000));   // real stutters belong in the 0.1% low; loading gaps (> 1 s) are clipped
        if (frameMs > 250) return;
        if (secStart == 0) secStart = now;
        secFrames++; secMax = Math.max(secMax, frameMs);
        if (now - secStart >= 1_000_000_000L) { secFps = (int) Math.round(secFrames * 1e9 / (now - secStart)); secWorst = secMax; secStart = now; secFrames = 0; secMax = 0; }
        if (minuteStart == 0) minuteStart = now;
        minuteFrames++; minuteMs += frameMs; minuteWorst = Math.max(minuteWorst, frameMs);
        hist[Math.min(hist.length - 1, (int) (frameMs * 20))]++;
        if (now - minuteStart < 60_000_000_000L) return;
        long want = Math.max(1, minuteFrames / 100), got = 0; double sum = 0;   // the slowest 1% of frames, averaged
        for (int i = hist.length - 1; i >= 0 && got < want; i--) { long take = Math.min(hist[i], want - got); sum += take * (i + 0.5) / 20.0; got += take; }
        if (minuteFrames >= 1800) System.out.println(String.format("[Orbit] fps 60s avg %d, 1%% low %d, worst %.1f ms (%d frames)", Math.round(minuteFrames * 1000 / minuteMs), Math.round(1000 / (sum / got)), minuteWorst, minuteFrames));
        spikeReport();
        dropReport();
        java.util.Arrays.fill(hist, 0);
        minuteStart = now; minuteFrames = 0; minuteMs = 0; minuteWorst = 0;
    }

    private static String where(Map<String, Integer> samples) {
        String best = null;
        int bestN = 0, total = 0;
        for (Map.Entry<String, Integer> e : samples.entrySet()) {
            total += e.getValue();
            if (e.getValue() > bestN) { bestN = e.getValue(); best = e.getKey(); }
        }
        return best == null ? "" : " @ " + best + " (" + bestN + "/" + total + ")";
    }

    private static void startSampler() {
        Thread t = new Thread(() -> {
            for (;;) {
                try { Thread.sleep(Standby.asleep ? 300 : 3); } catch (InterruptedException e) { return; }
                if (Standby.asleep) continue;
                long now = System.nanoTime();
                Thread p = poller, r = render;
                if (inPoll && p != null && now - pollStartNs > 12_000_000L) record(pollSamples, p.getStackTrace());
                if (r != null && now - frameStartNs > (long) (sampleAfterMs * 1_000_000L) && !(inPoll && p == r)) record(frameSamples, r.getStackTrace());
            }
        }, "Orbit stutter sampler");
        t.setDaemon(true);
        t.setPriority(Thread.MAX_PRIORITY);
        t.start();
    }

    // Signature = the top frames that say something: skips JDK internals, keeps up to 4 frames.
    private static void record(Map<String, Integer> samples, StackTraceElement[] st) {
        StringBuilder sb = new StringBuilder();
        int kept = 0;
        for (StackTraceElement f : st) {
            String c = f.getClassName();
            if (c.startsWith("java.") || c.startsWith("jdk.") || c.startsWith("sun.")) continue;
            if (kept > 0) sb.append(" < ");
            String simple = c.substring(c.lastIndexOf('.') + 1);
            String pkg = c.startsWith("net.minecraft.") ? "mc." : c.startsWith("org.lwjgl.") ? "lwjgl." : c.substring(0, Math.max(0, c.lastIndexOf('.') + 1));
            sb.append(pkg).append(simple).append('.').append(f.getMethodName());
            if (++kept == 4) break;
        }
        if (kept == 0) sb.append(st.length > 0 ? st[0].toString() : "?");
        samples.merge(sb.toString(), 1, Integer::sum);
    }
}
