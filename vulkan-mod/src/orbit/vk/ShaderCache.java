package orbit.vk;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import net.vulkanmod.vulkan.shader.SPIRVUtils;
import org.lwjgl.system.MemoryUtil;

/**
 * VulkanMod turns every shader's text into SPIR-V again on each start. The same text always gives the same result, so it
 * is kept in config/orbit/vk-shaders, one file per shader, named by a hash of the text (a resource pack or a mod with
 * another shader gets another file).
 */
public final class ShaderCache {
    private ShaderCache() {}
    private static final Path DIR = Path.of("config", "orbit", "vk-shaders");
    private static final String VERSION = "0.6.8/1";   // VulkanMod's own include files and compiler settings are part of the result
    private static int hits; private static boolean off;

    private static Path file(String source, SPIRVUtils.ShaderKind kind) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        d.update((VERSION + kind + "\n").getBytes(StandardCharsets.UTF_8));
        return DIR.resolve(HexFormat.of().formatHex(d.digest(source.getBytes(StandardCharsets.UTF_8)), 0, 16) + ".spv");
    }

    public static SPIRVUtils.SPIRV get(String source, SPIRVUtils.ShaderKind kind) {
        if (off || source == null) return null;
        try {
            Path f = file(source, kind);
            if (!Files.exists(f)) return null;
            byte[] b = Files.readAllBytes(f);
            if (b.length < 20 || (b.length & 3) != 0 || b[0] != 3 || b[1] != 2 || b[2] != 0x23 || b[3] != 7) return null;   // not SPIR-V (a write cut short): compiled again
            ByteBuffer m = MemoryUtil.memAlloc(b.length).put(b).flip();   // never freed: VulkanMod keeps its own for good too
            if (hits++ == 0) System.out.println("[Orbit Vulkan] shaders come from the cache");
            return new SPIRVUtils.SPIRV(0, m);
        } catch (Exception e) { off = true; System.out.println("[Orbit Vulkan] shader cache off: " + e); return null; }
    }

    public static void put(String source, SPIRVUtils.ShaderKind kind, SPIRVUtils.SPIRV s) {
        if (off || s == null || s.bytecode() == null) return;
        try {
            Path f = file(source, kind);
            if (Files.exists(f)) return;
            byte[] b = new byte[s.bytecode().remaining()];
            s.bytecode().duplicate().get(b);
            Files.createDirectories(DIR);
            Path t = f.resolveSibling(f.getFileName() + ".tmp");
            Files.write(t, b);
            Files.move(t, f, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) { off = true; System.out.println("[Orbit Vulkan] shader cache off: " + e); }
    }
}
