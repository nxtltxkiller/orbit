package orbit.vk;

import java.nio.LongBuffer;
import java.util.function.Consumer;
import net.minecraft.class_1011;
import net.minecraft.class_276;
import net.vulkanmod.render.engine.VkGpuTexture;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.queue.CommandPool;
import net.vulkanmod.vulkan.texture.ImageUtil;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Screenshots (F2, and mods that keep the last picture while a server moves you). VulkanMod reads them pixel by pixel from
 * memory the processor cannot cache: 200 ms at 1080p, a freeze at every server change. Here the card writes into memory
 * that is made for reading.
 */
public final class Shot {
    private Shot() {}
    /** False: not done, VulkanMod's own way has to do it. */
    public static boolean take(class_276 target, Consumer<class_1011> consumer) {
        if (!(target.method_30277() instanceof VkGpuTexture t)) return false;
        VulkanImage image = t.getVulkanImage(); int w = target.field_1482, h = target.field_1481;
        if (image.width != w || image.height != h || image.format != 37 && image.format != 44 || image.getCurrentLayout() == 0) return false;
        long buffer = 0, memory = 0;
        try (MemoryStack s = MemoryStack.stackPush()) {
            LongBuffer b = s.mallocLong(1); PointerBuffer m = s.mallocPointer(1);
            try { MemoryManager.getInstance().createBuffer((long) w * h * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT | VK_MEMORY_PROPERTY_HOST_CACHED_BIT, b, m); }
            catch (RuntimeException e) { return false; }   // a card without such memory
            buffer = b.get(0); memory = m.get(0);
            Renderer.getInstance().flushCmds();
            CommandPool.CommandBuffer cb = DeviceManager.getGraphicsQueue().beginCommands(); int was = image.getCurrentLayout();
            image.transitionImageLayout(s, cb.getHandle(), VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
            ImageUtil.copyImageToBufferCmd(s, cb.getHandle(), buffer, image.getId(), 0, w, h, 0, 0, 0L, w, h);
            image.transitionImageLayout(s, cb.getHandle(), was);
            Hand.waitFence(Vulkan.getVkDevice(), DeviceManager.getGraphicsQueue().submitCommands(cb), true, -1L);
            class_1011 out = new class_1011(w, h, false); boolean bgra = image.format == 44;
            MemoryManager.MapAndCopy(memory, p -> {
                long from = p.get(0), to = out.method_67769();
                for (long i = 0, n = (long) w * h * 4; i < n; i += 4) { int c = MemoryUtil.memGetInt(from + i); MemoryUtil.memPutInt(to + i, 0xFF000000 | (bgra ? c & 0xFF00 | (c & 0xFF) << 16 | c >> 16 & 0xFF : c)); }
            });
            consumer.accept(out);
            return true;
        } finally { if (buffer != 0) MemoryManager.freeBuffer(buffer, memory); }
    }
}
