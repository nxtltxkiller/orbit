package orbit.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Faster start. Most of the wait between Java starting and the title screen is one thread loading ~15 000 classes one by
 * one. Each start writes down which classes it loaded, in order (config/orbit/boot-classes.txt); the next one lets a few
 * helper threads load and verify them (no static init, so nothing runs early) ahead of the game's own thread.
 * Off: -Dorbit.boot=off. A start that never reached the title screen switches the helpers off for the next one, and
 * three of those in a row switch them off until boot-busy is deleted.
 */
public final class Boot {   // public: Main calls it
    private Boot() {}
    private static final boolean OFF = "off".equals(System.getProperty("orbit.boot"));
    private static final Path DIR = Path.of("config", "orbit"), BUSY = DIR.resolve("boot-busy");
    private static Path file(boolean vulkan) { return DIR.resolve(vulkan ? "boot-classes-vulkan.txt" : "boot-classes.txt"); }   // the two renderers have their own mods
    private static boolean vulkan;
    static final String MAIN = "net/minecraft/client/main/Main";
    private static volatile Queue<String> seen = OFF ? null : new ConcurrentLinkedQueue<>();   // null once the title screen is up
    private static volatile ClassLoader knot;
    private static volatile Object mixin;
    private static volatile boolean helping;

    /** Every class as it is defined (from the agent's transformer): name with slashes. Must stay cheap. */
    static void seen(ClassLoader loader, String name) {
        Queue<String> q = seen;
        if (q == null || name == null || loader == null) return;
        if (knot == null) {   // everything before the game's main class is loaded before the helpers could start
            if (!MAIN.equals(name) || !loader.getClass().getName().contains("Knot")) return;
            vulkan = loader.getResource("net/vulkanmod/Initializer.class") != null;
            mixin = mixinOf(loader);
            knot = loader;
            if (mixin == null) { seen = null; System.out.println("[Orbit] fast start off: Mixin's lock not found"); return; }
            WorldsTest.sample(true, "start");   // test only (-Dorbit.test.worlds.stacks=true)
            help(loader);
        }
        // A class a mod's Mixin plugin loads in the middle of a transform: a helper holding that class's lock while it
        // waits for Mixin, and the game holding Mixin while it waits for the class, would hang. Those are left out.
        if (loader == knot && !Thread.holdsLock(mixin)) q.add(name);
    }
    /**
     * Minecraft's main(): two things it does alone before anything else can go on their own thread. The tables for
     * upgrading old worlds (DataFixers, ~0.5 s; main() waits for them at its end anyway, and nothing they touch needs the
     * registries, since they normally run before those exist), and the practice crash report (~0.2 s, it reads the PC's
     * hardware so that a real crash would have it at hand).
     */
    static byte[] patch(byte[] bytes) {
        if (!helping) return null;   // off, or going without after a start that died
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, 0);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, desc, sig, ex)) {
                    @Override public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                        if ("net/minecraft/class_3551".equals(owner) && "method_60487".equals(m) && "(Ljava/util/Set;)Ljava/util/concurrent/CompletableFuture;".equals(d))
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Boot", "fixers", d, false);
                        else if ("net/minecraft/class_128".equals(owner) && "method_24305".equals(m) && "()V".equals(d))
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Boot", "crashReport", d, false);
                        else super.visitMethodInsn(op, owner, m, d, itf);
                    }
                };
            }
        }, 0);
        return w.toByteArray();
    }
    public static CompletableFuture<Object> fixers(Set<?> types) {
        return aside("Orbit fixers", () -> ((CompletableFuture<?>) Class.forName("net.minecraft.class_3551", true, knot).getMethod("method_60487", Set.class).invoke(null, types)).join());
    }
    public static void crashReport() { aside("Orbit crash report", () -> Class.forName("net.minecraft.class_128", true, knot).getMethod("method_24305").invoke(null)); }
    private static CompletableFuture<Object> aside(String name, java.util.concurrent.Callable<?> job) {
        CompletableFuture<Object> f = new CompletableFuture<>();
        Thread t = new Thread(() -> { try { f.complete(job.call()); } catch (Throwable e) { f.completeExceptionally(e.getCause() == null ? e : e.getCause()); } }, name);
        t.setDaemon(true);
        t.start();
        return f;
    }

    /** The object every Mixin transform is synchronized on (KnotClassLoader.delegate.mixinTransformer). */
    private static Object mixinOf(ClassLoader cl) {
        try {
            Object d = field(cl, "delegate");
            return field(d, "mixinTransformer");
        } catch (Throwable e) { return null; }
    }
    private static Object field(Object o, String name) throws Exception {
        java.lang.reflect.Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    /** Fabric and Mixin are ready and the game itself starts: from here every class can be loaded ahead. */
    private static void help(ClassLoader cl) {
        try {
            if ("time".equals(System.getProperty("orbit.boot"))) return;   // for comparing: only the clock and the list
            int fails = fails();
            if (fails > 0) {   // the start before this one died with the helpers on: this one goes without
                if (fails < 3) Files.writeString(BUSY, "-" + fails);
                System.out.println("[Orbit] fast start off this time: the last start did not finish (" + fails + ")");
                return;
            }
            if (!Files.exists(file(vulkan))) return;
            List<String> list = Files.readAllLines(file(vulkan));
            Files.writeString(BUSY, String.valueOf(1 - fails));
            helping = true;
            int n = Integer.getInteger("orbit.boot.threads", Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 3)));
            AtomicInteger next = new AtomicInteger(), left = new AtomicInteger(n), ok = new AtomicInteger();
            for (int k = 0; k < n; k++) {
                Thread t = new Thread(() -> {
                    for (int i; (i = next.getAndIncrement()) < list.size() && seen != null; ) {
                        try { Class.forName(list.get(i), false, cl).getConstructors(); ok.incrementAndGet(); }   // getConstructors makes the JVM verify and link it, without running it
                        catch (Throwable ignored) {}   // a mod that is gone, or an optional part of one: the game never asks for it
                    }
                    if (left.decrementAndGet() == 0) System.out.println("[Orbit] fast start: " + ok + " of " + list.size() + " classes loaded ahead, done " + ms() + " ms after Java started");
                }, "Orbit fast start " + (k + 1));
                t.setDaemon(true);
                t.start();
            }
        } catch (Throwable e) { System.out.println("[Orbit] fast start off: " + e); }
    }

    /** How many starts in a row died with the helpers on; negative = this one ran without them because of that. */
    private static int fails() {
        if (!Files.exists(BUSY)) return 0;
        try { return Integer.parseInt(Files.readString(BUSY).trim()); } catch (Exception e) { return 1; }
    }

    private static long ms() { return System.currentTimeMillis() - ProcessHandle.current().info().startInstant().map(java.time.Instant::toEpochMilli).orElse(0L); }

    /** The title screen (menu), or the first frame in a world when the game went straight into one: the start is over. Writes
     *  the lists for the next one; a start into a world does not, its list would have the world's classes too. */
    static void done(boolean menu) {
        Queue<String> q = seen;
        if (q == null) return;
        seen = null;
        WorldsTest.sample(false, null);
        long at = ms();
        Thread t = new Thread(() -> {
            try {
                System.out.println("[Orbit] title screen " + at + " ms after Java started (" + q.size() + " classes, helpers " + (helping ? "on" : "off") + ")");
                if (helping) Files.deleteIfExists(BUSY);
                if (!menu) return;
                List<String> l = new ArrayList<>(new LinkedHashSet<>(q.stream().map(n -> n.replace('/', '.')).filter(Warm::keep).toList()));
                Files.createDirectories(DIR);
                Path tmp = DIR.resolve("boot-classes.txt.tmp");
                Files.write(tmp, l);
                Files.move(tmp, file(vulkan), StandardCopyOption.REPLACE_EXISTING);
            } catch (Throwable e) { System.out.println("[Orbit] fast start list not saved: " + e); }
        }, "Orbit fast start save");
        t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }
}
