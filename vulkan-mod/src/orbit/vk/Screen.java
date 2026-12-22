package orbit.vk;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.queue.Queue;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK10.*;

/**
 * The window's pictures. VulkanMod drew the game straight into them, so every frame had to wait until Windows gave one
 * back, and nothing could be shown in between (pictures have to be shown in the order they were taken: AMD's driver
 * answers anything else with "out of date", and once in a while never again). Here the game draws into pictures of our
 * own, which it always has; the hand-off thread ({@link Hand}) alone takes the window's pictures and shows them:
 * a finished frame is copied into one (3 us on the card), a turned one ({@link Warp}) is drawn into one.
 *
 * Asking Windows for a picture and giving it back takes 0.1 ms and now and then 1 ms, and meanwhile the card gets no new
 * work. So where the card has a second queue that can show pictures, a thread of its own ("Orbit Display") does those two:
 * it has the next picture ready before anybody asks. Off: -Dorbit.vk.display=off.
 *
 * VulkanMod does not know: it asks the swap chain for its pictures and gets ours ({@link #images}).
 */
public final class Screen {
    private Screen() {}
    static final int OURS = 3, RING = 8;   // one being drawn, one waiting, one being shown; pictures on their way to the window
    public static final boolean CHECK = WarpTest.ON;   // the picture check reads the window's pictures back
    static VkDevice device; static VkQueue queue, showing;   // showing: the second queue, or null
    static int width, height;
    static long[] views = {};              // of the window's pictures
    private static long[] window = {}, ready = {};
    private static final long[] ours = new long[OURS], memory = new long[OURS];
    private static long chain, pool; private static VkCommandBuffer[] copies = {};   // ours x window's, recorded once
    private static final long[] free = new long[RING], fences = new long[RING]; private static final VkCommandBuffer[] commands = new VkCommandBuffer[RING];
    private static long count; private static int k;

    private static void ok(int result, String what) { if (result != VK_SUCCESS) throw new RuntimeException("Orbit Vulkan: " + what + ": " + result); }

    // ------------------------------------------------------------------ render thread, the device is idle
    /** vkGetSwapchainImagesKHR: the real pictures are kept here, VulkanMod gets ours. */
    public static int images(VkDevice d, long swapChain, IntBuffer n, LongBuffer out, int format, int w, int h) {
        if (out == null) { n.put(0, OURS); return VK_SUCCESS; }
        device = d; queue = DeviceManager.getGraphicsQueue().vkQueue();
        try (MemoryStack s = MemoryStack.stackPush()) {
            free();
            showing = second() ? DeviceManager.getComputeQueue().vkQueue() : null;
            chain = swapChain; width = w; height = h;
            LongBuffer l = s.mallocLong(1); PointerBuffer m = s.mallocPointer(1);
            if (pool == 0) {
                ok(vkCreateCommandPool(d, VkCommandPoolCreateInfo.calloc(s).sType$Default().flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT).queueFamilyIndex(Queue.getQueueFamilies().graphicsFamily), null, l), "command pool"); pool = l.get(0);
                buffers(s, commands);
                for (int i = 0; i < RING; i++) { ok(vkCreateFence(d, VkFenceCreateInfo.calloc(s).sType$Default().flags(VK_FENCE_CREATE_SIGNALED_BIT), null, l), "fence"); fences[i] = l.get(0); }
            }
            for (int i = 0; i < RING; i++) free[i] = semaphore(s);
            IntBuffer c = s.mallocInt(1);
            ok(vkGetSwapchainImagesKHR(d, swapChain, c, null), "pictures"); LongBuffer real = s.mallocLong(c.get(0)); ok(vkGetSwapchainImagesKHR(d, swapChain, c, real), "pictures");
            int r = c.get(0); window = new long[r]; views = new long[r]; ready = new long[r];
            for (int i = 0; i < r; i++) { window[i] = real.get(i); views[i] = VulkanImage.createImageView(window[i], format, 1, 1, 1); ready[i] = semaphore(s); }
            for (int i = 0; i < OURS; i++) {
                MemoryManager.getInstance().createImage(w, h, 1, 1, format, VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT, 0, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, l, m);
                ours[i] = l.get(0); memory[i] = m.get(0); out.put(i, ours[i]);
                MemoryManager.addImage(new VulkanImage("Orbit frame", ours[i], format, 1, w, h, 4, 0, 0));   // freeImage looks its size up there
            }
            copies = new VkCommandBuffer[OURS * r]; buffers(s, copies);
            for (int i = 0; i < copies.length; i++) {
                VkCommandBuffer cb = copies[i]; long to = window[i % r];
                vkBeginCommandBuffer(cb, VkCommandBufferBeginInfo.calloc(s).sType$Default().flags(VK_COMMAND_BUFFER_USAGE_SIMULTANEOUS_USE_BIT));
                barrier(s, cb, to, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0, VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
                VkImageCopy.Buffer v = VkImageCopy.calloc(1, s); v.srcSubresource().aspectMask(1).layerCount(1); v.dstSubresource().aspectMask(1).layerCount(1); v.extent().set(w, h, 1);
                vkCmdCopyImage(cb, ours[i / r], VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, v);
                barrier(s, cb, to, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_ACCESS_TRANSFER_WRITE_BIT, 0, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
                ok(vkEndCommandBuffer(cb), "copy");
            }
        }
        return VK_SUCCESS;
    }
    /** VulkanMod is done with the pictures (it destroys its own views of them): the rest of them goes, and what Warp made for this size. */
    static void free() {
        Warp.reset();
        for (long v : views) vkDestroyImageView(device, v, null);
        for (long r : ready) vkDestroySemaphore(device, r, null);
        for (int i = 0; i < RING; i++) if (free[i] != 0) { vkDestroySemaphore(device, free[i], null); free[i] = 0; }   // one may have been signalled for a picture nobody used
        have = NONE;
        if (copies.length > 0) try (MemoryStack s = MemoryStack.stackPush()) { vkFreeCommandBuffers(device, pool, pointers(s, copies)); }
        for (int i = 0; i < OURS; i++) if (ours[i] != 0) { MemoryManager.freeImage(ours[i], memory[i]); ours[i] = 0; }
        views = ready = window = new long[0]; copies = new VkCommandBuffer[0]; chain = 0;
    }
    /** VulkanMod's swap chain is about to be destroyed for good (the game closes). */
    public static void close() { Hand.drain(); if (device != null) { vkDeviceWaitIdle(device); free(); } }

    private static Boolean second;
    /** Can the card show pictures from a queue the game does not use? */
    public static boolean second() {
        if (second == null) {
            second = false;
            int c = Queue.getQueueFamilies().computeFamily;
            if (!Hand.OFF && !Hand.SMALL && !"off".equals(System.getProperty("orbit.vk.display")) && c != Queue.getQueueFamilies().graphicsFamily) try (MemoryStack s = MemoryStack.stackPush()) {
                IntBuffer yes = s.ints(0);
                KHRSurface.vkGetPhysicalDeviceSurfaceSupportKHR(net.vulkanmod.vulkan.Vulkan.getVkDevice().getPhysicalDevice(), c, net.vulkanmod.vulkan.Vulkan.getSurface(), yes);
                second = yes.get(0) == 1;
            }
            System.out.println("[Orbit Vulkan] pictures are shown from " + (second ? "a queue of their own" : "the game's queue"));
        }
        return second;
    }

    // ------------------------------------------------------------------ the display thread: only ever does what the hand-off thread asked for
    private static final int NONE = -1, FAILED = -2;
    private static volatile int have = NONE;          // the window's next picture, taken ahead with semaphore k
    private static volatile long asked, done;         // requests: show picture `give` (if any), then take the next one
    private static long given;                        // signalled when Windows has really let go of a picture
    private static int give; private static volatile boolean parked; private static Thread display;
    private static void ask(int picture) {
        if (display == null) { display = new Thread(Screen::display, "Orbit Display"); display.setDaemon(true); display.setPriority(Thread.MAX_PRIORITY); display.start(); }
        give = picture; have = NONE; asked = asked + 1;
        if (parked) java.util.concurrent.locks.LockSupport.unpark(display);
    }
    private static void display() {
        for (;;) {
            long t = done, t0 = System.nanoTime();
            while (asked == t && System.nanoTime() - t0 < 20_000) Thread.onSpinWait();   // being woken takes longer than that, but a picture is only due every 0.4 ms, and a core is worth more
            while (asked == t) { parked = true; if (asked == t) java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L); parked = false; }
            try {
                if (give >= 0) present(showing, give);
                have = acquire(1_000_000_000L);
            } catch (Throwable e) { e.printStackTrace(); have = FAILED; }
            done = t + 1;
        }
    }
    /** Until it has nothing to do. It gets nothing new either: only the hand-off thread asks, and that one has been emptied. */
    static void quiet() { while (done < asked) { if (parked) java.util.concurrent.locks.LockSupport.unpark(display); Thread.onSpinWait(); } }

    /** The window's next picture for slot k, or FAILED. */
    private static int acquire(long timeout) {
        k = (int) (count % RING);
        if (vkWaitForFences(device, fences[k], true, timeout) != VK_SUCCESS) return FAILED;
        try (MemoryStack s = MemoryStack.stackPush()) {
            IntBuffer i = s.mallocInt(1); long t = Hand.LOG ? System.nanoTime() : 0;
            if (given == 0 && showing != null) { LongBuffer l = s.mallocLong(1); ok(vkCreateFence(device, VkFenceCreateInfo.calloc(s).sType$Default(), null, l), "fence"); given = l.get(0); }
            int e = vkAcquireNextImageKHR(device, chain, timeout, free[k], showing != null ? given : 0L, i);
            if (Hand.LOG) Hand.note("acquire " + e, t);
            if (e == VK_SUCCESS || e == VK_SUBOPTIMAL_KHR) {
                // Windows names the next picture at once but may still hold it until the screen's next refresh. Left to the
                // card, everything after it waited as well: a frame of 10 ms (100 Hz) every few seconds. So this thread waits.
                if (showing != null) { while (vkWaitForFences(device, given, true, 1_000_000_000L) == VK_TIMEOUT) Thread.onSpinWait(); vkResetFences(device, given); if (Hand.LOG) Hand.note("given", t); }
                return i.get(0);
            }
            if (e < 0) Hand.said(e);
            return FAILED;
        }
    }
    private static void present(VkQueue q, int i) {
        try (MemoryStack s = MemoryStack.stackPush()) {
            long t = Hand.LOG ? System.nanoTime() : 0;
            int e = vkQueuePresentKHR(q, VkPresentInfoKHR.calloc(s).sType$Default().pWaitSemaphores(s.longs(ready[i])).swapchainCount(1).pSwapchains(s.longs(chain)).pImageIndices(s.ints(i)));
            if (Hand.LOG) Hand.note("present " + e, t);
            if (e != VK_SUCCESS) Hand.said(e);
        }
    }

    // ------------------------------------------------------------------ the hand-off thread
    /** Takes the window's next picture. Its number, or negative: none yet, or the window has changed ({@link Hand#said} tells VulkanMod). */
    static int take(boolean wait) {
        if (chain == 0) return NONE;
        if (have >= 0 && done == asked) return have;
        if (showing == null) return acquire(wait ? 1_000_000_000L : 0L);
        if (have < 0 && done == asked) { if (have == FAILED && !wait && System.nanoTime() - failedAt < 1_000_000L) return NONE; failedAt = System.nanoTime(); ask(-1); }
        if (wait) while (done < asked) if (Hand.vsync) java.util.concurrent.locks.LockSupport.parkNanos(50_000L); else Thread.onSpinWait();
        return done == asked ? have : NONE;
    }
    private static long failedAt;
    /** Bench: without the display thread for a while (nothing is under way). */
    static void bench(boolean on) { showing = on && second() ? DeviceManager.getComputeQueue().vkQueue() : null; }
    static VkCommandBuffer commands() { return commands[k]; }
    /** Hands over what draws picture i (taken last), and shows it. */
    static void show(int i, VkCommandBuffer cb, int stage) {
        try (MemoryStack s = MemoryStack.stackPush()) {
            vkResetFences(device, fences[k]);
            VkSubmitInfo si = VkSubmitInfo.calloc(s).sType$Default().waitSemaphoreCount(1).pWaitSemaphores(s.longs(free[k])).pWaitDstStageMask(s.ints(stage)).pCommandBuffers(s.pointers(cb)).pSignalSemaphores(s.longs(ready[i]));
            long t = Hand.LOG ? System.nanoTime() : 0;
            ok(vkQueueSubmit(queue, si, fences[k]), "showing"); count++;
            if (Hand.LOG) Hand.note("submit (show)", t);
        }
        have = NONE;
        if (showing != null) ask(i); else present(queue, i);
    }
    /** A finished frame, from our picture number `frame`. */
    static boolean show(int frame, boolean wait) {
        int i = take(wait);
        if (i < 0) return false;
        show(i, copies[frame * window.length + i], VK_PIPELINE_STAGE_TRANSFER_BIT);
        return true;
    }
    static long window(int i) { return window[i]; }
    static long fence() { return fences[k]; }

    // ------------------------------------------------------------------ small things
    static void barrier(MemoryStack s, VkCommandBuffer cb, long image, int from, int to, int had, int wants, int after, int before) {
        VkImageMemoryBarrier.Buffer b = VkImageMemoryBarrier.calloc(1, s).sType$Default().image(image).oldLayout(from).newLayout(to).srcAccessMask(had).dstAccessMask(wants).srcQueueFamilyIndex(-1).dstQueueFamilyIndex(-1);
        b.subresourceRange().aspectMask(1).levelCount(1).layerCount(1);
        vkCmdPipelineBarrier(cb, after, before, 0, null, null, b);
    }
    private static long semaphore(MemoryStack s) { LongBuffer l = s.mallocLong(1); ok(vkCreateSemaphore(device, VkSemaphoreCreateInfo.calloc(s).sType$Default(), null, l), "semaphore"); return l.get(0); }
    private static void buffers(MemoryStack s, VkCommandBuffer[] into) {
        PointerBuffer p = s.mallocPointer(into.length);
        ok(vkAllocateCommandBuffers(device, VkCommandBufferAllocateInfo.calloc(s).sType$Default().commandPool(pool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(into.length), p), "command buffers");
        for (int i = 0; i < into.length; i++) into[i] = new VkCommandBuffer(p.get(i), device);
    }
    private static PointerBuffer pointers(MemoryStack s, VkCommandBuffer[] c) { PointerBuffer p = s.mallocPointer(c.length); for (int i = 0; i < c.length; i++) p.put(i, c[i]); return p; }
}
