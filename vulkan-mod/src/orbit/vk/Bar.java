package orbit.vk;

import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.memory.MemoryType;
import net.vulkanmod.vulkan.memory.MemoryTypes;

/**
 * What is written anew every frame (vertices of entities and HUD, uniforms, draw lists) lay in the computer's memory, and
 * the card fetched it over PCIe while drawing. With resizable BAR the processor can write straight into the card's own
 * memory instead. Only where the card offers all of it that way (a heap over 1 GB). Off: -Dorbit.vk.bar=off.
 */
public final class Bar {
    private Bar() {}
    private static MemoryType fast, host; private static boolean looked;
    /** The buffers made until {@link #end} go to the card's memory. */
    public static void begin() {
        if (!looked) {
            looked = true;
            var p = DeviceManager.memoryProperties;
            for (int i = 0; i < p.memoryTypeCount() && !"off".equals(System.getProperty("orbit.vk.bar")); i++) {
                var t = p.memoryTypes(i); var h = p.memoryHeaps(t.heapIndex());
                if (t.propertyFlags() == 7 && h.size() > 1L << 30) { fast = new net.vulkanmod.vulkan.memory.OrbitBar(t, h); break; }
            }
            System.out.println("[Orbit Vulkan] per-frame data in " + (fast != null ? "the card's memory" : "the computer's memory"));
        }
        if (fast != null) { host = MemoryTypes.HOST_MEM; MemoryTypes.HOST_MEM = fast; }
    }
    public static void end() { if (host != null) { MemoryTypes.HOST_MEM = host; host = null; } }
}
