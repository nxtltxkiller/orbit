package orbit.vk;

import java.nio.LongBuffer;
import java.util.Map;
import java.util.TreeMap;
import net.vulkanmod.vulkan.Renderer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;
import static org.lwjgl.vulkan.VK10.*;

/** Bench, -Dorbit.vk.gpu=true: how long the graphics card works on each part of a frame, printed every 5 s. */
public final class GpuTime {
    private GpuTime() {}
    public static final boolean ON = Boolean.getBoolean("orbit.vk.gpu");
    private static final int MARKS = 40, FRAMES = 4;
    private static final long[] pools = new long[FRAMES]; private static final String[][] names = new String[FRAMES][MARKS]; private static final int[] used = new int[FRAMES];
    private static int f; private static long frames, printed; private static float tick;
    private static final Map<String, long[]> sum = new TreeMap<>();

    /** A new frame's command buffer has just begun. */
    public static void begin(VkCommandBuffer cb) {
        VkDevice d = net.vulkanmod.vulkan.Vulkan.getVkDevice();
        try (MemoryStack s = MemoryStack.stackPush()) {
            if (pools[0] == 0) {
                tick = net.vulkanmod.vulkan.device.DeviceManager.deviceProperties.limits().timestampPeriod(); LongBuffer l = s.mallocLong(1);
                for (int i = 0; i < FRAMES; i++) { vkCreateQueryPool(d, VkQueryPoolCreateInfo.calloc(s).sType$Default().queryType(VK_QUERY_TYPE_TIMESTAMP).queryCount(MARKS), null, l); pools[i] = l.get(0); }
            }
            f = (f + 1) % FRAMES;
            int n = used[f];
            if (n > 1) {
                LongBuffer r = s.mallocLong(n);
                if (vkGetQueryPoolResults(d, pools[f], 0, n, r, 8, VK_QUERY_RESULT_64_BIT) == VK_SUCCESS) {
                    for (int i = 1; i < n; i++) sum.computeIfAbsent(names[f][i], k -> new long[1])[0] += r.get(i) - r.get(i - 1);
                    sum.computeIfAbsent("= all", k -> new long[1])[0] += r.get(n - 1) - r.get(0); frames++;
                }
            }
            used[f] = 0; vkCmdResetQueryPool(cb, pools[f], 0, MARKS);
        }
        mark("begin");
        if (System.nanoTime() - printed > 5_000_000_000L && frames > 0) {
            printed = System.nanoTime(); StringBuilder b = new StringBuilder("[Orbit Vulkan] card, us a frame");
            sum.forEach((k, v) -> b.append(String.format(java.util.Locale.ROOT, " | %s %.1f", k, v[0] * tick / 1000 / frames))); sum.clear(); frames = 0;
            System.out.println(b);
        }
    }
    /** Everything since the last mark was `what`. */
    public static void mark(String what) {
        if (!ON || pools[0] == 0 || used[f] >= MARKS) return;
        names[f][used[f]] = what; vkCmdWriteTimestamp(Renderer.getCommandBuffer(), VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pools[f], used[f]++);
    }
}
