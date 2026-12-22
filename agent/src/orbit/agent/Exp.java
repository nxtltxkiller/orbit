package orbit.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Opt-in FPS experiments (Right Shift > Performance). Each part switches itself off on its first error and logs
 * "[Orbit] <part> off: <error>".
 *
 *  - Present split (always measured, printed in the perf line when the Performance monitor is on or in a bench):
 *    time per frame inside glfwSwapBuffers, glfwPollEvents (render thread only; Ixeris polls elsewhere) and GL fence
 *    waits (GL32C.glClientWaitSync / glWaitSync: Sodium's render-ahead fence). Hooked in StutterAgent.
 *  - Borderless fullscreen (perf.borderless): GLFW.glfwSetWindowMonitor is hooked, so when Minecraft goes fullscreen
 *    the window becomes an undecorated, monitor-sized window instead of exclusive fullscreen. Switchable live.
 *  - Sodium render-ahead (sodium-options.json cpu_render_ahead_limit): Sodium reads it every frame, so it is set live.
 *  - Render thread core hint (perf.idealCore, -1 = off): SetThreadIdealProcessor on the render thread through
 *    LWJGL's JNI (no JNA here). A hint only: Windows still runs the thread anywhere; never a hard affinity.
 *  - Memory watch (perf.memWatch or the Performance monitor): once a second off the render thread, working set,
 *    private bytes, free RAM and the heap; warns when free RAM < 1.5 GB or the heap stays over 90% / is full after GC.
 *  - A/B test (perf.abExp, key fpsab.key, unbound by default): flips the chosen experiment every 15 s and appends
 *    paired on/off numbers to config/orbit/fps-experiments.txt, so real fights give before/after numbers.
 */
public final class Exp {   // public: GLFW/GL32C (Knot's loader) call into it
    private Exp() {}

    private static final boolean BENCH = Boolean.getBoolean("orbit.bench");

    // ------------------------------------------------------------------ present split (render thread)
    private static long swapT, fenceT, swapAcc, pollAcc, fenceAcc, presAcc;
    private static long wSwap, wPoll, wFence, wFrames;
    private static boolean onRender() { return Thread.currentThread() == Meter.renderThread(); }
    public static void swapIn() { if (onRender()) swapT = lastSwapStart = System.nanoTime(); }
    static long lastSwapStart;   // Director.pace: a frame's work ends where its swap begins
    public static void swapOut() { if (swapT != 0 && onRender()) { swapAcc += System.nanoTime() - swapT; swapT = 0; Meter.shown(); } }
    public static void fenceIn() { if (onRender()) fenceT = System.nanoTime(); }
    public static void fenceOut() { if (fenceT != 0 && onRender()) { fenceAcc += System.nanoTime() - fenceT; fenceT = 0; } }
    static void poll(long ns) { pollAcc += ns; }       // Meter.exit, render thread
    static void present(long ns) { presAcc += ns; }    // Meter.flipped
    /** Stats.frame: one counted frame; its swap/poll/fence/present time goes to the window and the A/B test. */
    static void frame(long now, double ms) {
        wSwap += swapAcc; wPoll += pollAcc; wFence += fenceAcc; wFrames++;
        if (abOn != null) abFrame(now, ms, presAcc / 1e6, fenceAcc / 1e6);
        if (fOn) { fN++; fMs += ms; fHist[Math.min(B - 1, (int) (ms * 100))]++; if (ms >= 50) fHitch++; }
        drop();
    }
    /** A frame that isn't counted (Minecraft's own limiter). */
    static void drop() { swapAcc = 0; pollAcc = 0; fenceAcc = 0; presAcc = 0; }
    /** Stats.report: " | split swap .. poll .. fence .. ms" per frame, then a fresh window. */
    static String split() {
        String s = "";
        if (wFrames > 0 && (Stats.monitoring() || BENCH || abOn != null))
            s = " | split swap " + f3(wSwap / 1e6 / wFrames) + " poll " + f3(wPoll / 1e6 / wFrames) + " fence " + f3(wFence / 1e6 / wFrames) + " ms" + mem();
        wSwap = 0; wPoll = 0; wFence = 0; wFrames = 0;
        return s;
    }
    private static String f3(double v) { return String.valueOf(Math.round(v * 1000) / 1000.0); }

    // ------------------------------------------------------------------ per frame (Meter.frame, render thread)
    private static int seen = -1;
    private static boolean abDirty;
    private static volatile boolean abReq;
    static void tick() {
        if (!Hud.ready()) return;
        if (abReq) { abReq = false; if (abOn != null) abStop(); else abBegin(); }
        if (seen == Hud.version && !abDirty) return;
        seen = Hud.version; abDirty = false;
        if (!memStarted) { startMem(); String t = System.getProperty("orbit.test.ab"); if (t != null) { Hud.put("perf", "abExp", Integer.parseInt(t)); abBegin(); } }   // test: start an A/B run
        int exp = abOn != null ? abExp : -1;
        borderless(exp == 0 ? abOn : Hud.b("perf", "borderless", false));
        if (exp == 1) setAhead(abOn ? abAheadOn : 3, false);
        ideal(exp == 2 ? (abOn ? abCore : -1) : (int) Hud.f("perf", "idealCore", -1));
    }

    // ------------------------------------------------------------------ GLFW
    /** An LWJGL class as the game sees it: Knot loads LWJGL itself, and a second copy from the agent's loader can't
     *  load lwjgl.dll ("already loaded in another classloader") nor share GLFW's state. */
    static Class<?> lw(String name) throws ClassNotFoundException {
        Object mc = Hud.client();
        ClassLoader cl = mc != null ? mc.getClass().getClassLoader() : Thread.currentThread().getContextClassLoader();
        return Class.forName(name, true, cl);
    }
    private static MethodHandle hCtx, hGetMon, hSetMon, hAttrib, hVid, hPos;
    private static void glfw() throws Throwable {
        if (hCtx != null) return;
        Class<?> g = lw("org.lwjgl.glfw.GLFW");
        MethodHandles.Lookup l = MethodHandles.publicLookup();
        hGetMon = l.findStatic(g, "glfwGetWindowMonitor", MethodType.methodType(long.class, long.class));
        hSetMon = l.findStatic(g, "glfwSetWindowMonitor", MethodType.methodType(void.class, long.class, long.class, int.class, int.class, int.class, int.class, int.class));
        hAttrib = l.findStatic(g, "glfwSetWindowAttrib", MethodType.methodType(void.class, long.class, int.class, int.class));
        hVid = l.findStatic(g, "glfwGetVideoMode", MethodType.methodType(lw("org.lwjgl.glfw.GLFWVidMode"), long.class));
        hPos = l.findStatic(g, "glfwGetMonitorPos", MethodType.methodType(void.class, long.class, int[].class, int[].class));
        hCtx = l.findStatic(g, "glfwGetCurrentContext", MethodType.methodType(long.class));
    }
    /** {width, height, refresh} of a monitor's current mode. */
    private static int[] mode(long mon) throws Throwable {
        Object m = hVid.invoke(mon);
        Class<?> c = m.getClass();
        return new int[] { (Integer) c.getMethod("width").invoke(m), (Integer) c.getMethod("height").invoke(m), (Integer) c.getMethod("refreshRate").invoke(m) };
    }

    // ------------------------------------------------------------------ borderless fullscreen
    private static final int DECORATED = 0x00020005;
    private static volatile boolean reent, active, blOff, blWant;
    private static long blMon;
    private static int reqW, reqH, reqRate;   // the exclusive mode Minecraft asked for: put back when borderless is turned off
    /** First thing in GLFW.glfwSetWindowMonitor: true = Orbit made the window borderless instead (skip the original). */
    public static boolean setMonitor(long win, long mon, int x, int y, int w, int h, int rate) {
        if (Standby.hold(win, mon, x, y, w, h, rate)) return true;
        if (reent || blOff) return false;
        try {
            if (mon != 0 && blWant) { reqW = w; reqH = h; reqRate = rate; toBorderless(win, mon, false); return true; }
            if (mon == 0 && active) { active = false; hAttrib.invoke(win, DECORATED, 1); }   // leaving fullscreen (F11): frame back, then Minecraft's call
        } catch (Throwable t) { blFail(t); }
        return false;
    }
    /** wasExclusive: the window is in exclusive fullscreen now (live switch), so a failure puts that back; from the
     *  hook it isn't yet, and Minecraft's own call runs after a failure. */
    private static void toBorderless(long win, long mon, boolean wasExclusive) throws Throwable {
        glfw();
        int[] m = mode(mon), px = new int[1], py = new int[1];
        hPos.invoke(mon, px, py);
        reent = true;
        boolean undecorated = false;
        try {
            hAttrib.invoke(win, DECORATED, 0); undecorated = true;
            hSetMon.invoke(win, 0L, px[0], py[0], m[0], m[1], -1);
        } catch (Throwable t) {
            try {   // roll back: frame on, and the exclusive mode it had
                if (undecorated) hAttrib.invoke(win, DECORATED, 1);
                if (wasExclusive) hSetMon.invoke(win, mon, 0, 0, reqW, reqH, reqRate);
            } catch (Throwable ignored) {}
            throw t;
        } finally { reent = false; }
        active = true; blMon = mon;
        System.out.println("[Orbit] borderless fullscreen " + m[0] + "x" + m[1] + " @" + m[2] + " Hz");
    }
    private static void borderless(boolean want) {
        if (blOff || want == blWant) return;
        blWant = want;
        try {
            glfw();
            long win = (long) hCtx.invoke();
            if (win == 0) return;
            if (want) {
                long mon = (long) hGetMon.invoke(win);
                if (mon != 0) { int[] m = mode(mon); reqW = m[0]; reqH = m[1]; reqRate = m[2]; toBorderless(win, mon, true); }   // already exclusive: its current mode is what Minecraft set
                else System.out.println("[Orbit] borderless fullscreen: applies when the game is fullscreen (F11)");
            } else if (active) {
                reent = true;
                boolean framed = false;
                try { hAttrib.invoke(win, DECORATED, 1); framed = true; hSetMon.invoke(win, blMon, 0, 0, reqW, reqH, reqRate); active = false; }
                catch (Throwable t) { try { if (framed) hAttrib.invoke(win, DECORATED, 0); } catch (Throwable ignored) {} throw t; }   // stays borderless, as it was
                finally { reent = false; }
                System.out.println("[Orbit] exclusive fullscreen " + reqW + "x" + reqH + " @" + reqRate + " Hz");
            }
        } catch (Throwable t) { blFail(t); }
    }
    private static void blFail(Throwable t) { blOff = true; reent = false; System.out.println("[Orbit] borderless off: " + t); }

    // ------------------------------------------------------------------ Sodium render-ahead
    private static java.lang.reflect.Field fAdvanced, fAhead;
    private static MethodHandle hOptions;
    private static boolean aheadOff;
    private static Object sodium() throws Throwable {
        if (hOptions == null) {
            Class<?> c = Class.forName("net.caffeinemc.mods.sodium.client.SodiumClientMod", true, Hud.client().getClass().getClassLoader());
            hOptions = MethodHandles.publicLookup().unreflect(c.getMethod("options"));
        }
        Object o = hOptions.invoke();
        if (fAdvanced == null) { fAdvanced = o.getClass().getField("advanced"); fAhead = fAdvanced.getType().getField("cpuRenderAheadLimit"); }
        return fAdvanced.get(o);
    }
    /** Sodium's live render-ahead frames, or -1 without Sodium. */
    static int ahead() {
        if (aheadOff || !Hud.ready()) return -1;
        try { Object adv = sodium(); return fAhead.getInt(adv); }
        catch (Throwable t) { aheadOff = true; System.out.println("[Orbit] render-ahead off: " + t); return -1; }
    }
    /** Live (Sodium checks it every frame); save = also into sodium-options.json so it stays. */
    static void setAhead(int n, boolean save) {
        if (aheadOff || n < 0) return;
        try {
            Object adv = sodium();
            if (fAhead.getInt(adv) != n) { fAhead.setInt(adv, n); System.out.println("[Orbit] Sodium render-ahead " + n + " frames"); }
            if (save) Perf.setMod(Perf.SODIUM_AHEAD, String.valueOf(n));
        } catch (Throwable t) { aheadOff = true; System.out.println("[Orbit] render-ahead off: " + t); }
    }

    // ------------------------------------------------------------------ render thread ideal core (Windows)
    private static MethodHandle hInvokePI, hInvokePPI;
    private static long fnIdeal, fnMem;
    private static boolean idealOff;
    private static int idealNow = -1, idealOrig = -1;
    private static void kernel32() throws Throwable {
        if (hInvokePI != null) return;
        Class<?> lib = lw("org.lwjgl.system.windows.WindowsLibrary");
        Object k32 = lib.getConstructor(String.class).newInstance("kernel32");
        java.lang.reflect.Method addr = lw("org.lwjgl.system.FunctionProvider").getMethod("getFunctionAddress", CharSequence.class);
        fnIdeal = (Long) addr.invoke(k32, "SetThreadIdealProcessor");
        fnMem = (Long) addr.invoke(k32, "K32GetProcessMemoryInfo");
        Class<?> jni = lw("org.lwjgl.system.JNI");
        hInvokePPI = MethodHandles.publicLookup().findStatic(jni, "invokePPI", MethodType.methodType(int.class, long.class, long.class, int.class, long.class));
        hInvokePI = MethodHandles.publicLookup().findStatic(jni, "invokePI", MethodType.methodType(int.class, long.class, int.class, long.class));
    }
    /** Render thread: cpu >= 0 asks Windows to prefer that logical processor; -1 puts the original back. */
    private static void ideal(int cpu) {
        if (idealOff || cpu == idealNow || cpu < 0 && idealOrig < 0) { idealNow = cpu; return; }
        try {
            if (!System.getProperty("os.name", "").startsWith("Windows")) throw new UnsupportedOperationException("Windows only");
            kernel32();
            if (fnIdeal == 0) throw new IllegalStateException("no SetThreadIdealProcessor");
            int want = cpu >= 0 ? Math.min(cpu, Runtime.getRuntime().availableProcessors() - 1) : idealOrig;
            int prev = (int) hInvokePI.invoke(-2L, want, fnIdeal);   // -2 = GetCurrentThread(): the render thread itself
            if (prev == -1) throw new IllegalStateException("SetThreadIdealProcessor failed");
            if (idealOrig < 0) idealOrig = prev;
            idealNow = cpu;
            System.out.println("[Orbit] render thread ideal core " + (cpu >= 0 ? "CPU " + want : "back to CPU " + idealOrig + " (off)"));
        } catch (Throwable t) { idealOff = true; System.out.println("[Orbit] ideal core off: " + t); }
    }
    static final int[] CORES = { -1, 2, 4, 6, 8, 10, 1, 3 };

    // ------------------------------------------------------------------ memory watch (own thread, 1 Hz)
    private static boolean memStarted, memOff;
    private static volatile long wsMb = -1, privMb = -1, availMb = -1, liveMb = -1;
    private static long lastWarn, pmcAt; private static int heapHigh;
    private static void startMem() {
        memStarted = true;
        Thread t = new Thread(() -> {
            ByteBuffer pmc = ByteBuffer.allocateDirect(80).order(ByteOrder.LITTLE_ENDIAN);
            for (;;) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                if (memOff || !(Stats.monitoring() || BENCH || Hud.b("perf", "memWatch", false))) continue;
                try { memSample(pmc); } catch (Throwable e) { memOff = true; System.out.println("[Orbit] memory watch off: " + e); }
            }
        }, "Orbit memory watch");
        t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); t.start();
    }
    private static void memSample(ByteBuffer pmc) throws Throwable {
        if (System.getProperty("os.name", "").startsWith("Windows")) {
            kernel32();
            if (pmcAt == 0) pmcAt = (long) MethodHandles.publicLookup().findStatic(lw("org.lwjgl.system.MemoryUtil"), "memAddress", MethodType.methodType(long.class, ByteBuffer.class)).invoke(pmc);
            long at = pmcAt;
            pmc.putInt(0, 80);   // cb: PROCESS_MEMORY_COUNTERS_EX size
            if (fnMem != 0 && (int) hInvokePPI.invoke(-1L, at, 80, fnMem) != 0) { wsMb = pmc.getLong(16) >> 20; privMb = pmc.getLong(72) >> 20; }   // -1 = GetCurrentProcess()
        }
        availMb = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getFreeMemorySize() >> 20;
        Runtime rt = Runtime.getRuntime();
        long max = rt.maxMemory() >> 20, used = (rt.totalMemory() - rt.freeMemory()) >> 20, live = 0;
        for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) {
            MemoryUsage u = p.getType() == MemoryType.HEAP ? p.getCollectionUsage() : null;
            if (u != null) live += u.getUsed();
        }
        liveMb = live >> 20;
        heapHigh = used > max * 0.9 ? heapHigh + 1 : 0;
        long now = System.currentTimeMillis();
        if (now - lastWarn < 60_000) return;
        String w = availMb >= 0 && availMb < 1536 ? "only " + availMb + " MB of RAM free: close other programs (Windows will page the game out)"
                : liveMb > max * 0.85 ? "heap too small: " + liveMb + " of " + max + " MB still used after GC: raise RAM in Orbit to " + Math.max(3072, (max * 3 / 2 + 511) / 512 * 512) + " MB"
                : heapHigh >= 5 ? "heap over 90% for 5 s (" + used + "/" + max + " MB): raise RAM in Orbit if GC pauses show up" : null;
        if (w != null) { lastWarn = now; System.out.println("[Orbit] memory warning: " + w); }
    }
    private static String mem() {
        if (availMb < 0) return "";
        return " | mem ws " + wsMb + " priv " + privMb + " free " + availMb + " heap-after-gc " + liveMb + "/" + (Runtime.getRuntime().maxMemory() >> 20) + " MB";
    }

    // ------------------------------------------------------------------ per fight (Fight.start/finish; same thread as frames)
    private static boolean fOn;
    private static long fN, fHitch; private static double fMs;
    private static final int[] fHist = new int[5000];
    static void fightStart() { fOn = true; fN = 0; fHitch = 0; fMs = 0; java.util.Arrays.fill(fHist, 0); }
    /** {avg fps, 1% low, hitches (frames of 50 ms or more)}, or null when too few frames were seen. */
    static int[] fightEnd() {
        fOn = false;
        if (fN < 20 || fMs <= 0) return null;
        return new int[] { (int) Math.round(fN * 1000 / fMs), (int) Math.round(1000 / slowest(fHist, fN / 100)), (int) fHitch };
    }

    // ------------------------------------------------------------------ A/B test
    static final String[] AB_NAMES = { "Borderless", "Render-ahead", "Core hint" };
    private static final long AB_WINDOW = 15_000_000_000L, AB_WARM = 1_000_000_000L;
    private static volatile Boolean abOn;   // null = not running; else the state being measured
    private static int abExp, abAheadOn, abCore, abPairs, abAheadLive;
    private static String abAheadFile;   // sodium-options.json's value at the start: the user's saved preference
    private static long abStart;
    private static final int B = 5000;   // 10 us buckets up to 50 ms
    private static final int[] wHist = new int[B];
    private static final int[][] sHist = new int[2][B];
    private static long wN; private static double wWorst, wMs, wPres, wFen;
    private static final long[] sN = new long[2], sWin = new long[2];
    private static final double[] sMs = new double[2], sPres = new double[2], sFen = new double[2];
    private static String abHeader, abPrev;

    static boolean abRunning() { return abOn != null; }
    static int abExp() { return Math.floorMod((int) Hud.f("perf", "abExp", 0), AB_NAMES.length); }
    static String abLabel() {
        int e = abExp();
        if (e == 1) { int a = aheadOn(); return "Ahead " + a + " vs 3"; }
        if (e == 2) return "Core hint CPU " + coreOn();
        return AB_NAMES[e];
    }
    private static int aheadOn() { String f = Perf.mod(Perf.SODIUM_AHEAD); int v = f == null ? 3 : Integer.parseInt(f); return v == 3 ? 1 : v; }
    private static int coreOn() { int c = (int) Hud.f("perf", "idealCore", -1); return c < 0 ? 2 : c; }

    /** Key / Modules card: start or stop (done on the render thread at the next frame). */
    static void abToggle() { abReq = true; }
    private static void abBegin() {
        Perf.refresh();
        abExp = abExp(); abAheadOn = aheadOn(); abAheadLive = ahead(); abAheadFile = Perf.mod(Perf.SODIUM_AHEAD); abCore = coreOn(); abPairs = 0;
        java.util.Arrays.fill(sN, 0); java.util.Arrays.fill(sWin, 0); java.util.Arrays.fill(sMs, 0); java.util.Arrays.fill(sPres, 0); java.util.Arrays.fill(sFen, 0);
        for (int[] h : sHist) java.util.Arrays.fill(h, 0);
        abHeader = "== " + java.time.LocalDateTime.now().withNano(0).toString().replace('T', ' ') + "  " + abLabel() + "  (on vs off, 15 s windows) ==";
        abPrev = null;
        abStart = 0; abOn = Boolean.TRUE; abDirty = true;
        Perf.toast("FPS A/B: " + abLabel() + " every 15 s");
        System.out.println("[Orbit] fps A/B started: " + abLabel());
    }
    private static void abStop() {
        abOn = null; abDirty = true;
        if (abExp == 1) {   // both back as they were: the live value and the saved file (never the user's preference changed)
            setAhead(abAheadLive >= 0 ? abAheadLive : abAheadFile == null ? 3 : Integer.parseInt(abAheadFile), false);
            Perf.refresh();
            if (abAheadFile != null && !abAheadFile.equals(Perf.mod(Perf.SODIUM_AHEAD))) Perf.restoreMod(Perf.SODIUM_AHEAD, abAheadFile);
        }
        abWrite();
        Perf.toast("FPS A/B stopped: " + abPairs + " pairs in fps-experiments.txt");
        System.out.println("[Orbit] fps A/B stopped after " + abPairs + " pairs");
    }
    private static void abFrame(long now, double ms, double pres, double fence) {
        if (abStart == 0) { abStart = now; clearWindow(); }
        if (now - abStart < AB_WARM) return;   // the switch itself (a window mode change) is not part of either side
        wN++; wMs += ms; wPres += pres; wFen += fence; if (ms > wWorst) wWorst = ms;
        int b = (int) (ms * 100); wHist[Math.min(B - 1, b)]++;
        if (now - abStart < AB_WINDOW + AB_WARM) return;
        int s = abOn ? 0 : 1;
        if (wWorst > 250) System.out.println("[Orbit] fps A/B window skipped: a " + Math.round(wWorst) + " ms freeze (loading, alt-tab) would decide it");
        else if (wN >= 300) {
            System.out.println("[Orbit] fps A/B " + abLabel() + " " + (s == 0 ? "on" : "off") + ": avg " + Math.round(wN * 1000 / wMs) + " low1 " + Math.round(1000 / slowest(wHist, wN / 100))
                    + " low01 " + Math.round(1000 / slowest(wHist, wN / 1000)) + " present " + f3(wPres / wN) + " fence " + f3(wFen / wN) + " ms (frames " + wN + ")");
            for (int i = 0; i < B; i++) sHist[s][i] += wHist[i];
            sN[s] += wN; sMs[s] += wMs; sPres[s] += wPres; sFen[s] += wFen; sWin[s]++;
            if (s == 1) { abPairs++; abWrite(); }
        }
        clearWindow();
        abOn = !abOn; abDirty = true; abStart = now;
    }
    private static void clearWindow() { java.util.Arrays.fill(wHist, 0); wWorst = 0; wN = 0; wMs = 0; wPres = 0; wFen = 0; }
    private static double slowest(int[] h, long n) {
        n = Math.max(1, n);
        long got = 0; double sum = 0;
        for (int i = h.length - 1; i >= 0 && got < n; i--) { long take = Math.min(h[i], n - got); sum += take * (i + 0.5) / 100.0; got += take; }
        return got == 0 ? 1 : sum / got;
    }
    /** Rewrites this run's table at the end of config/orbit/fps-experiments.txt (earlier runs stay above it). */
    private static void abWrite() {
        if (sWin[0] == 0 || sWin[1] == 0) return;
        double[] avg = new double[2], l1 = new double[2], l01 = new double[2], pr = new double[2], fe = new double[2];
        StringBuilder t = new StringBuilder(abHeader).append('\n');
        t.append(String.format("%-6s %7s %9s %7s %8s %9s %11s %9s%n", "state", "windows", "frames", "avg", "1% low", "0.1% low", "present ms", "fence ms"));
        for (int s = 0; s < 2; s++) {
            avg[s] = sN[s] * 1000 / sMs[s]; l1[s] = 1000 / slowest(sHist[s], sN[s] / 100); l01[s] = 1000 / slowest(sHist[s], sN[s] / 1000);
            pr[s] = sPres[s] / sN[s]; fe[s] = sFen[s] / sN[s];
            t.append(String.format("%-6s %7d %9d %7d %8d %9d %11.3f %9.3f%n", s == 0 ? "on" : "off", sWin[s], sN[s], Math.round(avg[s]), Math.round(l1[s]), Math.round(l01[s]), pr[s], fe[s]));
        }
        t.append(String.format("%-6s %7s %9s %+6.1f%% %+7.1f%% %+8.1f%% %+11.3f %+9.3f%n%n", "on-off", "", "", pct(avg), pct(l1), pct(l01), pr[0] - pr[1], fe[0] - fe[1]));
        String table = t.toString();
        new Thread(() -> {
            try {
                Path f = Path.of("config", "orbit", "fps-experiments.txt");
                synchronized (Exp.class) {
                    if (abPrev == null) abPrev = Files.exists(f) ? Files.readString(f) : "fps A/B results (Right Shift > Performance > FPS A/B test). on/off = the experiment on or off; 1% / 0.1% low = average FPS of the slowest 1% / 0.1% of frames.\n\n";
                    Files.createDirectories(f.getParent());
                    Files.writeString(f, abPrev + table);
                }
            } catch (Exception e) { System.out.println("[Orbit] fps A/B results not written: " + e); }
        }, "Orbit A/B writer").start();
    }
    private static double pct(double[] v) { return v[1] == 0 ? 0 : (v[0] / v[1] - 1) * 100; }
}
