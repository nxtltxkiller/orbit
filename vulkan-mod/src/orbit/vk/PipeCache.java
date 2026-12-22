package orbit.vk;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Arrays;
import net.vulkanmod.vulkan.Vulkan;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkPipelineCacheCreateInfo;
import static org.lwjgl.vulkan.VK10.*;

/**
 * The driver compiles a pipeline the first time something is drawn with it: the first explosion, the first arrow, one freeze
 * each (up to 134 ms seen in a real session), and again in every session, because VulkanMod starts with an empty pipeline
 * cache. Here the cache is kept in config/orbit/vk-pipelines.bin. The driver itself throws it away when it does not come
 * from the same card and driver version; the hash in front only guards against a file that was cut short.
 */
public final class PipeCache {
    private PipeCache() {}
    private static final Path FILE = Path.of("config", "orbit", "vk-pipelines.bin");
    private static final int HASH = 32;
    private static long cache; private static volatile long madeAt; private static Thread saver; private static int made; private static long madeNs;

    static byte[] unpack(byte[] file) throws Exception {
        if (file.length <= HASH || !Arrays.equals(Arrays.copyOf(file, HASH), MessageDigest.getInstance("SHA-256").digest(Arrays.copyOfRange(file, HASH, file.length)))) return null;
        return Arrays.copyOfRange(file, HASH, file.length);
    }
    static byte[] pack(byte[] data) throws Exception {
        byte[] f = Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(data), HASH + data.length);
        System.arraycopy(data, 0, f, HASH, data.length); return f;
    }

    /** Before vkCreatePipelineCache. The buffer has to live until that call is made; free it with {@link #opened}. */
    public static ByteBuffer read(VkPipelineCacheCreateInfo info) {
        try {
            byte[] d = Files.exists(FILE) ? unpack(Files.readAllBytes(FILE)) : null;
            if (d == null) return null;
            ByteBuffer b = MemoryUtil.memAlloc(d.length).put(d).flip();
            info.pInitialData(b);
            System.out.println("[Orbit Vulkan] pipelines come from the cache (" + d.length / 1024 + " KB)");
            return b;
        } catch (Exception e) { System.out.println("[Orbit Vulkan] pipeline cache not read: " + e); return null; }
    }
    public static void opened(ByteBuffer b, long handle) { if (b != null) MemoryUtil.memFree(b); cache = handle; }

    /** A pipeline was made: 20 s after the last one the cache is written, on a thread of its own. */
    public static void made(long ns) {
        made++; madeNs += ns; madeAt = System.nanoTime();
        if (saver != null || cache == 0) return;
        saver = new Thread(() -> {
            long saved = 0;
            while (true) try {
                Thread.sleep(5000);
                long at = madeAt;
                if (at == saved || System.nanoTime() - at < 20_000_000_000L) continue;
                saved = at; save();
            } catch (InterruptedException e) { return; } catch (Throwable e) { System.out.println("[Orbit Vulkan] pipeline cache not saved: " + e); return; }
        }, "Orbit pipeline cache");
        saver.setDaemon(true); saver.setPriority(Thread.MIN_PRIORITY); saver.start();
    }
    private static synchronized void save() throws Exception {
        if (cache == 0) return;
        var dev = Vulkan.getVkDevice(); byte[] data;
        try (MemoryStack s = MemoryStack.stackPush()) {
            PointerBuffer n = s.mallocPointer(1);
            if (vkGetPipelineCacheData(dev, cache, n, null) != VK_SUCCESS || n.get(0) == 0) return;
            ByteBuffer b = MemoryUtil.memAlloc((int) n.get(0));
            try { if (vkGetPipelineCacheData(dev, cache, n, b) != VK_SUCCESS) return; data = new byte[(int) n.get(0)]; b.get(0, data); } finally { MemoryUtil.memFree(b); }
        }
        Files.createDirectories(FILE.getParent()); Path t = FILE.resolveSibling("vk-pipelines.tmp");
        Files.write(t, pack(data)); Files.move(t, FILE, StandardCopyOption.REPLACE_EXISTING);
        System.out.println("[Orbit Vulkan] " + made + " pipelines made in " + madeNs / 1_000_000 + " ms, cache saved (" + data.length / 1024 + " KB)");
    }
    /** VulkanMod is about to destroy it. */
    public static synchronized void closing() { cache = 0; }

    public static void main(String[] a) throws Exception {   // check: java -cp orbit-vulkan.jar;<lwjgl> orbit.vk.PipeCache
        byte[] d = { 1, 2, 3, 4, 5 }, f = pack(d);
        if (!Arrays.equals(unpack(f), d) || unpack(Arrays.copyOf(f, f.length - 1)) != null || unpack(new byte[3]) != null) throw new AssertionError();
        System.out.println("ok");
    }
}
