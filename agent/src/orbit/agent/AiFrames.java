package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Records what the AI sees together with what it did, so the trainer's video reader (ai/video.py, an
 * inverse dynamics model) can learn to tell from footage alone which keys a player is pressing. It then
 * reads the YouTube videos the same way.
 *
 * Every tick while training: the last frame shrunk to 128x72 grey (the game's own async screenshot path, as
 * F2 uses it) with the tick number, the observation and the keys actually pressed. 600
 * records (30 s) per file in <dir>/frames/<ms>.bin: 'OFR1', version, count, width, height, label floats,
 * then per record: int tick, float labels[], byte frame[width*height]. It stops at 40 minutes of footage,
 * plenty for the reader, because each shot stalls the GPU under VulkanMod (about 690 fps down to 65).
 */
final class AiFrames {
    private AiFrames() {}

    static final int W = 128, H = 72, LABELS = Ai.OBS + 7;   // observation; fb, strafe, jump, sprint, swing; camera yaw, pitch
    private static final int CHUNK = 600;
    private static final int KEEP = 80;   // files: 40 minutes
    private static volatile boolean full;

    private static Method screenshot, framebuffer, width, height, argb;
    private static boolean failed;
    private static int inFlight;
    private static ByteBuffer chunk;
    private static int count;

    private static volatile long wantTick;
    private static volatile float[] wantLabels;

    /** Asks for this tick's frame. It is taken at the end of the next frame (frame()): during the tick the
     *  frame being drawn is still blank. The labels are stored with it when the GPU copy arrives. */
    static void capture(long tick, float[] labels) {
        if (full) return;
        wantTick = tick;
        wantLabels = labels;
    }

    /** From Meter.frame() at RenderSystem.flipFrame: the frame is finished, take the shot if one is wanted. */
    static void frame() {
        float[] labels = wantLabels;
        if (labels == null || failed || inFlight > 4) return;   // nothing wanted, or the GPU is behind: skip a frame
        wantLabels = null;
        long tick = wantTick;
        try {
            if (screenshot == null) init();
            Object fb = framebuffer.invoke(Fight.client);
            // Full size (factor 1), shrunk to 128x72 in store(): VulkanMod 0.6.8 reads past its buffer when asked to shrink.
            int factor = 1;
            Consumer<Object> done = img -> {
                inFlight--;
                try { store(tick, labels, img); }
                catch (Throwable t) { fail(t); }
                finally { try { ((AutoCloseable) img).close(); } catch (Exception ignored) {} }
            };
            inFlight++;
            screenshot.invoke(null, fb, factor, done);
        } catch (Throwable t) {
            fail(t);
        }
    }

    private static void store(long tick, float[] labels, Object img) throws Exception {
        int w = (Integer) width.invoke(img), h = (Integer) height.invoke(img);
        if (chunk == null) chunk = ByteBuffer.allocate(24 + CHUNK * (4 + LABELS * 4 + W * H)).order(ByteOrder.LITTLE_ENDIAN).position(24);
        chunk.putInt((int) tick);
        for (float f : labels) chunk.putFloat(f);
        for (int y = 0; y < H; y++) {
            int sy = y * h / H;
            for (int x = 0; x < W; x++) {
                int c = (Integer) argb.invoke(img, x * w / W, sy);
                chunk.put((byte) ((((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8));   // grey, like the videos
            }
        }
        if (++count < CHUNK) return;
        ByteBuffer full = chunk;
        full.putInt(0, 0x3152464F).putInt(4, 1).putInt(8, count).putInt(12, W).putInt(16, H).putInt(20, LABELS);
        chunk = null;
        count = 0;
        Thread t = new Thread(() -> write(full.array()), "Orbit AI frame writer");
        t.setDaemon(true);
        t.start();
    }

    private static void write(byte[] data) {
        try {
            Path dir = Ai.DIR.resolve("frames");
            Files.createDirectories(dir);
            Path f = dir.resolve(System.currentTimeMillis() + ".bin"), tmp = dir.resolve(f.getFileName() + ".tmp");
            Files.write(tmp, data);
            Files.move(tmp, f);   // the trainer never sees half a file
            full = count(dir) >= KEEP;
            if (full) System.out.println("[Orbit] AI frame recorder: 40 minutes of footage, done recording");
        } catch (Exception e) {
            System.out.println("[Orbit] AI could not write frames: " + e);
        }
    }

    private static long count(Path dir) throws Exception {
        if (!Files.isDirectory(dir)) return 0;
        try (var s = Files.list(dir)) { return s.filter(p -> p.toString().endsWith(".bin")).count(); }
    }

    private static void fail(Throwable t) {
        if (failed) return;
        failed = true;
        Throwable c = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
        System.out.println("[Orbit] AI frame recorder off: " + c);
    }

    private static void init() throws Exception {
        ClassLoader cl = Fight.client.getClass().getClassLoader();
        Class<?> fb = Class.forName("net.minecraft.class_276", false, cl), img = Class.forName("net.minecraft.class_1011", false, cl);
        screenshot = Class.forName("net.minecraft.class_318", false, cl).getMethod("method_71641", fb, int.class, Consumer.class);
        framebuffer = Refl.method(Fight.client, "method_1522");
        width = img.getMethod("method_4307"); height = img.getMethod("method_4323"); argb = img.getMethod("method_61940", int.class, int.class);
        full = count(Ai.DIR.resolve("frames")) >= KEEP;
        System.out.println("[Orbit] AI frame recorder " + (full ? "has its 40 minutes of footage" : "on (" + Ai.DIR.resolve("frames") + ")"));
    }
}
