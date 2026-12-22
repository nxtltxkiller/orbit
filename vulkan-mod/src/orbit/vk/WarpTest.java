package orbit.vk;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import me.decce.ixeris.core.glfw.callback_dispatcher.CursorPosCallbackDispatcher;
import me.decce.ixeris.core.threading.MainThreadDispatcher;
import net.minecraft.class_310;
import net.vulkanmod.vulkan.memory.MemoryManager;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Test only. -Dorbit.vk.warptest=spin: a mouse at 8000 Hz that sweeps left and right, as if a hand moved it (the window may
 * be hidden). =<folder>: the picture check. The mouse moves, but only Orbit Warp is told: it shows the turned picture; then
 * the game is told too and draws the real one. Both are saved (raw, 4 bytes a pixel) and have to look the same.
 * =minimise: the crash of 2026-12-22: the window is minimised while the game shows a frame in the middle of another.
 */
final class WarpTest {
    static final String MODE = System.getProperty("orbit.vk.warptest");
    static final boolean ON = MODE != null, STILL = MODE == null || !MODE.contains("/");   // STILL: no copies while the mouse rests, as in a real game
    private static final long LOAD = Long.getLong("orbit.vk.warptest.load", 0);   // us more for every frame: a slow server, a slow PC
    static volatile Path dump;
    private static boolean started;

    static void frame(class_310 mc) {
        orbit.vk.mixin.MouseAccessor m = (orbit.vk.mixin.MouseAccessor) mc.field_1729;
        m.orbit$grab(true); ((orbit.vk.mixin.GameAccessor) mc).orbit$active(true);
        if (LOAD > 0) { long until = System.nanoTime() + LOAD * 1000; while (System.nanoTime() < until) Thread.onSpinWait(); }
        if (started || mc.field_1755 != null) return;
        started = true;
        long window = mc.method_22683().method_4490();
        Thread t = new Thread(() -> { try { if (MODE.equals("spin")) spin(window); else if (MODE.equals("minimise")) minimise(mc, window); else check(mc, window); } catch (Throwable e) { e.printStackTrace(); } }, "Orbit warp test");
        t.setDaemon(true); t.start();
    }
    private static double x = 5000, y = 5000;
    private static void send(long window) { double a = x, b = y; MainThreadDispatcher.runLater(() -> CursorPosCallbackDispatcher.get(window).onCallback(window, a, b)); }
    private static void spin(long window) throws Exception {
        send(window); Thread.sleep(3000);
        double speed = Double.parseDouble(System.getProperty("orbit.vk.warptest.speed", "2000"));   // counts a second
        for (long i = 0, t0 = System.nanoTime(); ; i++) {
            while (System.nanoTime() < t0 + i * 125_000) Thread.onSpinWait();
            double s = i / 8000.0; x = 5000 + Math.rint(Math.sin(s * 2) * speed / 2); send(window);
        }
    }
    private static void minimise(class_310 mc, long window) throws Exception {
        Thread.sleep(4000);
        long hwnd = org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window(window);
        for (int i = 0; i < 12; i++) {
            org.lwjgl.system.windows.User32.ShowWindow(hwnd, 7);   // minimised, without taking the keyboard
            int wait = i * 3;
            mc.execute(() -> {   // inside a frame, like a packet that moves the player: 0-33 ms after the window went
                try { Thread.sleep(wait); } catch (InterruptedException e) { return; }
                net.vulkanmod.vulkan.Renderer.scheduleSwapChainUpdate();
                mc.method_29970(null);   // setScreenAndShow: a whole frame in the middle of this one
            });
            Thread.sleep(500);
            org.lwjgl.system.windows.User32.ShowWindow(hwnd, 4); Thread.sleep(500);   // back, without taking the keyboard
            System.out.println("[Orbit Vulkan] minimise " + i + " survived");
        }
        org.lwjgl.system.windows.User32.ShowWindow(hwnd, 0);
        System.out.println("[Orbit Vulkan] minimise test done");
    }
    private static void check(class_310 mc, long window) throws Exception {
        Path to = Path.of(MODE); send(window); Thread.sleep(6000);
        int[][] moves = { { 0, 0 }, { 40, 0 }, { -40, 0 }, { 0, 30 }, { 0, -30 }, { 60, 25 } };
        for (int i = 0; i < moves.length; i++) {
            x += moves[i][0]; y += moves[i][1];
            Warp.mouse = new Warp.Point(x, y);
            save(to.resolve("warp" + i + ".raw"));
            send(window); Thread.sleep(400);
            save(to.resolve("real" + i + ".raw"));
        }
        System.out.println("[Orbit Vulkan] warp check saved");
    }
    private static void save(Path f) throws Exception { dump = f; while (dump != null) Thread.sleep(5); }

    // on the hand-off thread, inside the picture it is about to show
    private static long buffer, memory; private static int w, h;
    static void copy(MemoryStack s, VkCommandBuffer cb, long i, int wide, int high) {
        w = wide; h = high;
        LongBuffer b = s.mallocLong(1); PointerBuffer m = s.mallocPointer(1);
        MemoryManager.getInstance().createBuffer((long) w * h * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, b, m);
        buffer = b.get(0); memory = m.get(0);
        Screen.barrier(s, cb, i, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
        VkBufferImageCopy.Buffer c = VkBufferImageCopy.calloc(1, s); c.imageSubresource().aspectMask(1).layerCount(1); c.imageExtent().set(w, h, 1);
        vkCmdCopyImageToBuffer(cb, i, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer, c);
        Screen.barrier(s, cb, i, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_ACCESS_TRANSFER_READ_BIT, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT);
    }
    static void save(long fence) {
        vkWaitForFences(net.vulkanmod.vulkan.Vulkan.getVkDevice(), fence, true, -1L);
        MemoryManager.MapAndCopy(memory, p -> {
            ByteBuffer d = MemoryUtil.memByteBuffer(p.get(0), w * h * 4); byte[] a = new byte[w * h * 4]; d.get(a);
            try { Files.write(dump, a); Files.writeString(dump.resolveSibling("size.txt"), w + " " + h); } catch (java.io.IOException e) { e.printStackTrace(); }
        });
        MemoryManager.freeBuffer(buffer, memory);
        dump = null;
    }
}
