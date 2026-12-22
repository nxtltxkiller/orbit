package orbit.vk;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.concurrent.locks.LockSupport;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSubmitInfo;

/**
 * The hand-off thread. VulkanMod gives the graphics card its work (vkQueueSubmit) and Windows the finished picture
 * (vkQueuePresentKHR) on the render thread: 155 of the 458 us a frame took on a 7600X3D + RX 7900 XT, all spent inside the
 * driver. Here the render thread only writes those calls down; this thread makes them, in exactly the order they were
 * written, while the next frame is already being recorded.
 *
 * The rules that keep it correct:
 *  - Every use of a queue goes through the one list, so no two threads touch a queue and nothing overtakes anything.
 *  - Whoever waits for a fence first waits until the submit that signals it has been made ({@link #waitFence}).
 *  - The window belongs to this thread alone ({@link Screen}): the game never waits for it. When a newer frame is ready
 *    before an older one was shown, the older one is not shown any more: what appears is always the newest.
 *  - Before the swap chain is rebuilt, or the device waited for, the list is emptied ({@link #drain}).
 * With VSync every frame is shown, and the game waits for that, like it does in VulkanMod. Off: -Dorbit.vk=off.
 */
public final class Hand {
    private Hand() {}
    public static final boolean OFF = "off".equals(System.getProperty("orbit.vk"));
    /** Bench: -Dorbit.vk.ab=true flips the thread on and off every 2 s and prints the frame time of each side. */
    private static final boolean ABW = "warp".equals(System.getProperty("orbit.vk.ab")), ABS = "show".equals(System.getProperty("orbit.vk.ab")), ABX = java.util.Set.of("display", "graph").contains(System.getProperty("orbit.vk.ab", "")), AB = ABW || ABS || ABX || Boolean.getBoolean("orbit.vk.ab");   // =warp: Orbit Warp instead of the thread
    private static final int SLOTS = 64, MAX = 64;
    private static final int SUBMIT = 0, SHOW = 1;

    private static final class Job {
        int kind, picture; Warp.Cam cam; boolean overwrites; VkQueue queue; long fence;
        final VkSubmitInfo info = VkSubmitInfo.calloc();
        final LongBuffer waits = MemoryUtil.memAllocLong(MAX), signals = MemoryUtil.memAllocLong(4);
        final IntBuffer stages = MemoryUtil.memAllocInt(MAX);
        final PointerBuffer cmds = MemoryUtil.memAllocPointer(4);
    }
    private static final Job[] ring = new Job[SLOTS];
    private static volatile long head, tail;   // jobs written, jobs done
    private static volatile boolean parked;
    private static volatile int error;         // the first submit that failed (device lost): reported on the render thread
    private static volatile int said;          // what the window last answered, if not "fine" (VK_SUBOPTIMAL_KHR, VK_ERROR_OUT_OF_DATE_KHR)
    private static Thread thread;
    private static final Long2LongOpenHashMap fences = new Long2LongOpenHashMap();   // fence -> the job that signals it

    private static boolean on = !OFF;
    public static boolean vsync;

    /**
     * Fewer than 8 threads (an i5-7400 has 4): the game, its world and the chunk builders need them all. Nobody waits at full
     * speed there, showing pictures gets no thread of its own, and a picture turned to the mouse only comes when frames are slow.
     */
    static final boolean SMALL = Integer.getInteger("orbit.vk.threads", Runtime.getRuntime().availableProcessors()) < 8;
    static final long SPIN = SMALL ? 20_000 : 300_000;
    // ------------------------------------------------------------------ writing jobs
    private static Job slot(int kind) {
        if (thread == null) {
            for (int i = 0; i < SLOTS; i++) ring[i] = new Job();
            thread = new Thread(Hand::run, "Orbit Vulkan");
            thread.setDaemon(true); thread.setPriority(Thread.MAX_PRIORITY);
            thread.start(); System.setProperty("orbit.vk.on", "true");   // for Orbit's menu
            System.out.println("[Orbit Vulkan] " + net.vulkanmod.vulkan.device.DeviceManager.device.deviceName + " is fed from its own thread (" + net.vulkanmod.vulkan.device.DeviceManager.suitableDevices.size() + " cards)");
        }
        while (head - tail >= SLOTS) Thread.onSpinWait();
        Job j = ring[(int) (head % SLOTS)];
        j.kind = kind;
        return j;
    }
    private static void publish() {
        head = head + 1;   // only ever written under the lock
        if (parked) LockSupport.unpark(thread);
    }

    /** vkQueueSubmit(queue, info, fence) with one VkSubmitInfo. */
    public static int submit(VkQueue queue, VkSubmitInfo s, long fence) { return submit(queue, s, fence, false); }
    /** A whole frame. It is drawn into a picture of our own, so it neither waits for the window's (the last semaphore) nor tells anyone it is done. */
    public static int frame(VkQueue queue, VkSubmitInfo s, long fence) { return submit(queue, s, fence, s.signalSemaphoreCount() > 0); }
    private static synchronized int submit(VkQueue queue, VkSubmitInfo s, long fence, boolean frame) {
        int n = s.waitSemaphoreCount() - (frame ? 1 : 0), c = s.commandBufferCount(), g = frame ? 0 : s.signalSemaphoreCount();
        if (OFF) return VK10.vkQueueSubmit(queue, s, fence);
        if (n > MAX || c > 4 || g > 4) {
            if (frame) throw new IllegalStateException("Orbit Vulkan: " + n + " semaphores in one frame");
            drain(); return VK10.vkQueueSubmit(queue, s, fence);
        }
        Job j = slot(SUBMIT);
        j.queue = queue; j.fence = fence; j.overwrites = Warp.overwritten();
        j.waits.clear(); j.stages.clear(); j.cmds.clear(); j.signals.clear();
        for (int i = 0; i < n; i++) { j.waits.put(i, s.pWaitSemaphores().get(i)); j.stages.put(i, s.pWaitDstStageMask().get(i)); }
        if (c > 0) MemoryUtil.memCopy(s.pCommandBuffers(), j.cmds);
        if (g > 0) MemoryUtil.memCopy(s.pSignalSemaphores(), j.signals);
        j.info.sType$Default().waitSemaphoreCount(n).pWaitSemaphores(n == 0 ? null : j.waits.limit(n)).pWaitDstStageMask(n == 0 ? null : j.stages.limit(n))
                .pCommandBuffers(c == 0 ? null : j.cmds.limit(c)).pSignalSemaphores(g == 0 ? null : j.signals.limit(g));
        if (fence != 0) fences.put(fence, head);
        publish();
        int e = error; error = 0;
        return e;
    }

    private static int picture;
    /** vkAcquireNextImageKHR: the next of our own pictures. The card is done with it by the time it gets there: everything goes in order. */
    public static int next(IntBuffer index) {
        if (AB) flip();
        long now = System.nanoTime(), d = now - begunAt; begunAt = now;
        if (d < 100_000_000L) every += (d - every) / 16;
        index.put(0, picture = (picture + 1) % Screen.OURS);
        return 0;
    }
    private static long begunAt, every;
    static long every() { return every; }
    public static boolean slow() { return every > 1_500_000; }

    /** vkQueuePresentKHR: the frame just handed over is to be shown. Returns what the window answered before. */
    public static synchronized int show() {
        Job j = slot(SHOW);
        j.picture = picture; j.cam = Warp.take();
        publish();
        if (!on || vsync) await(head);
        int r = said; said = 0;
        return r == KHRSwapchain.VK_SUBOPTIMAL_KHR && System.nanoTime() - rebuilt < 1_000_000_000L ? 0 : r;
    }
    static void said(int result) { said = result; }

    private static long rebuilt;
    /**
     * There is a new swap chain. "Suboptimal" means the picture was shown, but the swap chain no longer fits the window
     * perfectly. VulkanMod builds a new one each time it hears that (~90 ms); a driver that keeps saying it made that every
     * frame: 11 fps and a black window. Once a second is enough.
     */
    public static void rebuilt() { rebuilt = System.nanoTime(); said = 0; if (LOG) note("RECREATED", rebuilt); }

    // ------------------------------------------------------------------ waiting
    /** Until everything written so far has been handed over; and nothing in between any more (Warp), until the next frame. */
    public static void drain() { await(head); waiting = -1; Warp.stop(); Screen.quiet(); }
    static boolean running() { return on && !vsync; }
    private static void await(long upTo) { while (tail < upTo) { if (parked) LockSupport.unpark(thread); Thread.onSpinWait(); } }
    private static void submitted(long fence) {
        long job;
        synchronized (Hand.class) { job = fences.getOrDefault(fence, -1L); }
        if (job >= 0) await(job + 1);
    }
    public static int waitFence(VkDevice d, long fence, boolean all, long timeout) {
        submitted(fence);
        long t0 = LOG ? System.nanoTime() : 0;
        int r = VK10.vkWaitForFences(d, fence, all, timeout);
        if (LOG) note("wait for the card", t0);
        return r;
    }
    public static int waitFences(VkDevice d, LongBuffer f, boolean all, long timeout) { await(head); return VK10.vkWaitForFences(d, f, all, timeout); }
    public static int status(VkDevice d, long fence) {
        long job;
        synchronized (Hand.class) { job = fences.getOrDefault(fence, -1L); }
        return job >= tail ? VK10.VK_NOT_READY : VK10.vkGetFenceStatus(d, fence);
    }

    // ------------------------------------------------------------------ -Dorbit.vk.log=true: what happened, every 2 s
    static final boolean LOG = Boolean.getBoolean("orbit.vk.log");
    private static final java.util.concurrent.ConcurrentSkipListMap<String, long[]> log = new java.util.concurrent.ConcurrentSkipListMap<>();
    private static long logAt;
    static void note(String what, long t0) { long[] a = log.computeIfAbsent(what, k -> new long[2]); synchronized (a) { a[0]++; a[1] += System.nanoTime() - t0; } }
    // time from one picture to the next, the turned ones too
    private static final float[] gaps = new float[1 << 16]; private static int gapN; private static long seenAt;
    private static void seen() { long n = System.nanoTime(); if (seenAt != 0 && gapN < gaps.length) gaps[gapN++] = (n - seenAt) / 1000f; seenAt = n; }
    private static void printLog() {
        if (System.nanoTime() - logAt < 2_000_000_000L) return;
        logAt = System.nanoTime();
        StringBuilder b = new StringBuilder("[Orbit Vulkan] log");
        if (gapN > 100) {
            java.util.Arrays.sort(gaps, 0, gapN); double all = 0, slow = 0; int m = gapN / 100; for (int i = 0; i < gapN; i++) { all += gaps[i]; if (i >= gapN - m) slow += gaps[i]; }
            b.append(String.format(java.util.Locale.ROOT, " | pictures/s %.0f, slowest 1%% %.0f us, worst %.0f us", 1e6 * gapN / all, slow / m, gaps[gapN - 1]));
        }
        gapN = 0;
        log.forEach((k, a) -> { synchronized (a) { b.append(" | ").append(k).append(" x").append(a[0]).append(" ").append(a[0] == 0 ? 0 : a[1] / a[0] / 1000).append(" us"); } });
        log.clear();
        System.out.println(b);
    }

    // ------------------------------------------------------------------ the thread
    /** At most one picture in this time: showing one costs the driver 0.1-0.2 ms, and no screen can tell 3,000 a second from 6,000. */
    private static final long APART = Long.getLong("orbit.vk.apart", 400) * 1000;
    private static long apart = APART, shownAt; private static volatile int waiting = -1;   // a frame that came too early, or before the window had room: shown as soon as it can be, unless a newer one is there by then
    private static void run() {
        for (;;) {
            long t = tail;
            if (head == t) {   // a new job comes every ~0.1 ms at high FPS: spinning that long is cheaper than being woken
                long t0 = System.nanoTime();
                while (head == t && (System.nanoTime() - t0 < SPIN || !SMALL && Warp.ready() || waiting >= 0 && System.nanoTime() - t0 < 20_000_000)) {   // while the mouse moves it stays awake: the next picture may come long before the next frame
                    long w = System.nanoTime();
                    int late = waiting;
                    if (late >= 0 && w - shownAt >= apart && Screen.show(late, false)) { waiting = -1; shownAt = w; Warp.seen(); if (LOG) seen(); continue; }
                    if (Warp.turn()) { t0 = System.nanoTime(); if (LOG) { note("warp", w); seen(); } } else Thread.onSpinWait();
                }
                while (head == t) {
                    parked = true; if (head == t) LockSupport.parkNanos(Warp.ready() ? 500_000L : 50_000_000L); parked = false;
                    if (head == t && Warp.ready()) Warp.turn();
                }
            }
            Job j = ring[(int) (t % SLOTS)];
            long t0 = System.nanoTime(); int k0 = j.kind;
            try {
                switch (j.kind) {
                    case SUBMIT -> { if (j.overwrites) Warp.stop(); int r = VK10.vkQueueSubmit(j.queue, j.info, j.fence); if (r != 0 && error == 0) error = r; }
                    default -> {
                        boolean newest = true;
                        for (long i = t + 1, h = head; i < h && newest; i++) newest = ring[(int) (i % SLOTS)].kind != SHOW;
                        boolean early = !vsync && newest && t0 - shownAt < apart, seen = (newest || vsync) && !early && Screen.show(j.picture, vsync || Screen.showing == null);
                        waiting = newest && !seen && !vsync ? j.picture : -1;
                        if (seen) shownAt = t0;
                        Warp.show(j.cam, seen);
                        if (LOG) { if (seen) seen(); else note("not shown", t0); printLog(); }
                    }
                }
            } catch (Throwable e) { e.printStackTrace(); if (error == 0) error = -4; }   // VK_ERROR_DEVICE_LOST: the render thread stops the game with it
            if (LOG && k0 == SUBMIT) note("submit", t0);
            tail = t + 1;
        }
    }

    // ------------------------------------------------------------------ bench
    public static boolean abx = true;
    private static long side, last; private static final long[] ns = new long[2], n = new long[2]; private static final float[][] times = new float[2][1 << 16];
    private static void flip() {
        long now = System.nanoTime(); int s = (ABW ? !Warp.paused : ABS ? apart > 0 : ABX ? abx : on) ? 1 : 0;
        if (last != 0 && now - last < 50_000_000 && now - side > 150_000_000) { ns[s] += now - last; times[s][(int) Math.min(n[s], 65535)] = (now - last) / 1000f; n[s]++; }
        last = now;
        if (now - side < 2_000_000_000L) return;
        side = now;
        drain();
        if (ABW) Warp.paused = !Warp.paused; else if (ABS) apart = apart > 0 ? 0 : APART; else if (ABX) { abx = !abx; if ("display".equals(System.getProperty("orbit.vk.ab"))) Screen.bench(abx); } else on = !on;
        if (s == 0 || n[0] < 6000 || n[1] < 6000) return;
        StringBuilder b = new StringBuilder("[Orbit Vulkan] AB");
        for (int k = 0; k < 2; k++) {
            int c = (int) Math.min(n[k], 65536); float[] a = java.util.Arrays.copyOf(times[k], c); java.util.Arrays.sort(a);
            double slow = 0; int m = Math.max(1, c / 100); for (int i = c - m; i < c; i++) slow += a[i];
            b.append(String.format(java.util.Locale.ROOT, " | %s %.0f us (%.0f fps), slowest 1%% %.0f us, p99 %.0f, p99.9 %.0f", k == 1 ? "on" : "off", ns[k] / 1e3 / n[k], 1e9 * n[k] / ns[k], slow / m, a[(int) (c * .99)], a[(int) (c * .999)]));
        }
        System.out.println(b.append(String.format(java.util.Locale.ROOT, " | %+.1f%% fps", 100.0 * (ns[0] / (double) n[0]) / (ns[1] / (double) n[1]) - 100)));
        ns[0] = ns[1] = n[0] = n[1] = 0;
    }
}
