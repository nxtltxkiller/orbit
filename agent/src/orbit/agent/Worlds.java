package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Faster new worlds. "Create New World" makes Minecraft read every data pack, recipe, tag and world-gen file before the
 * screen opens, with the whole game waiting. Orbit does that same work on its own thread while the world list is on
 * screen; when the button is pressed the result is (nearly) there and the screen opens at once.
 *
 * It is Minecraft's own method that runs, other mods' changes included: patch() only routes three calls in
 * CreateWorldScreen.openCreateWorldScreen through here. Each result is used once (it holds the world's random seed). The
 * last step writes the tags into the block and item registries, so it only runs while a menu is up and no world or
 * server is: a preload that comes too late is dropped, never finished behind a joined server's back.
 * Off: perf.fastWorlds=false, or -Dorbit.worlds=off.
 */
public final class Worlds {
    private Worlds() {}

    static final String SCREEN = "net/minecraft/class_525", TRACKER = "net/minecraft/class_11653", SERVER = "net/minecraft/server/MinecraftServer";   // CreateWorldScreen, LevelLoadTracker
    private static final String OPEN = "method_64244", MC = "net/minecraft/class_310", LIST = "net.minecraft.class_526", TITLE = "net.minecraft.class_442";
    private static final boolean OFF = "off".equals(System.getProperty("orbit.worlds"));
    /** Leaves openCreateWorldScreen once its loading has been started: nothing to show for a preload. */
    private static final RuntimeException STARTED = new RuntimeException("preload started", null, false, false) {};

    private static final ThreadLocal<Boolean> preloading = ThreadLocal.withInitial(() -> false);
    private static volatile CompletableFuture<Object> ready;   // the preload, running or done
    private static CompletableFuture<Object> started;         // what the preload thread's own load() call returned
    private static volatile boolean busy, failed, waiting;
    private static volatile Object preset, readyPreset;   // which world type the loading is for (NORMAL or the debug world's)
    private static Method queue, load, block, execute;
    private static Field world, server, screen;

    static byte[] patch(byte[] bytes) {
        if (OFF) return null;
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        int[] n = new int[1];
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor mv = super.visitMethod(access, name, desc, sig, ex);
                if (!OPEN.equals(name)) return mv;
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override public void visitCode() {
                        super.visitCode();
                        super.visitVarInsn(Opcodes.ALOAD, 4);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Worlds", "preset", "(Ljava/lang/Object;)V", false);
                    }
                    @Override public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                        String to = SCREEN.equals(owner) && "method_41852".equals(m) ? "queue" : "net/minecraft/class_7237".equals(owner) && "method_42098".equals(m) ? "load"
                                : MC.equals(owner) && "method_18857".equals(m) ? "block" : null;
                        if (to == null) { super.visitMethodInsn(op, owner, m, d, itf); return; }
                        n[0]++;
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Worlds", to, switch (to) {
                            case "queue" -> "(Ljava/lang/Object;Ljava/lang/Object;)V";
                            case "load" -> "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/util/concurrent/Executor;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;";
                            default -> "(Ljava/lang/Object;Ljava/util/function/BooleanSupplier;)V";
                        }, false);
                    }
                };
            }
        }, 0);
        if (n[0] != 3) { failed = true; System.out.println("[Orbit] fast worlds off: CreateWorldScreen looks different (" + n[0] + ")"); return null; }
        System.out.println("[Orbit] fast worlds: the create screen can load ahead");
        return w.toByteArray();
    }

    /** LevelLoadTracker(closeDelayMs): a new world kept its loading screen up for another 0.5 s after it was ready. */
    static byte[] noDelay(byte[] bytes) {
        if (OFF) return null;
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor mv = super.visitMethod(access, name, desc, sig, ex);
                return !"<init>".equals(name) || !"(J)V".equals(desc) ? mv : new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override public void visitCode() { super.visitCode(); super.visitInsn(Opcodes.LCONST_0); super.visitVarInsn(Opcodes.LSTORE, 1); }
                };
            }
        }, 0);
        return w.toByteArray();
    }

    /**
     * MinecraftServer.runServer: how long one tick lasts. Joining your own world is a dozen small steps that each wait for
     * the next tick (50 ms), and the first chunks are only sent once a tick. Until the loading screen is gone a tick takes
     * 5 ms, so those steps follow each other; the world's clock runs a few seconds ahead meanwhile.
     */
    static byte[] ticks(byte[] bytes) {
        if (OFF) return null;
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor mv = super.visitMethod(access, name, desc, sig, ex);
                return !"method_29741".equals(name) ? mv : new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                        super.visitMethodInsn(op, owner, m, d, itf);
                        if (!"method_54750".equals(m) || !"()J".equals(d)) return;
                        super.visitVarInsn(Opcodes.ALOAD, 0);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Worlds", "tick", "(JLjava/lang/Object;)J", false);
                    }
                };
            }
        }, 0);
        return w.toByteArray();
    }

    private static volatile Object client;
    public static long tick(long nanos, Object server) {
        return nanos > 6_000_000L && loading(server) ? 5_000_000L : nanos;
    }
    /** Your own world, and its loading screen is still up. */
    private static boolean loading(Object server) {
        if (failed || !"net.minecraft.class_1132".equals(server.getClass().getName())) return false;   // IntegratedServer
        try {
            Object mc = client;
            if (mc == null) { Class<?> c = Class.forName("net.minecraft.class_310", false, server.getClass().getClassLoader()); mc = client = c.getMethod("method_1551").invoke(null); init(mc); }
            Object s = Worlds.server.get(mc) == server ? screen.get(mc) : null;   // (a world FastQuit is still saving is another server)
            return s != null && s.getClass().getName().equals("net.minecraft.class_3928");   // LevelLoadingScreen
        } catch (Throwable e) { failed = true; System.out.println("[Orbit] fast worlds off: " + e); return false; }
    }

    public static void preset(Object key) { preset = key; }

    /** queueLoadScreen(mc, text): "Preparing for world creation...", skipped when there is nothing to wait for. */
    public static void queue(Object mc, Object text) throws Throwable {
        if (preloading.get()) return;
        CompletableFuture<Object> f = ready;
        if (f != null && f.isDone() && preset == readyPreset) return;
        init(mc);
        call(queue, null, mc, text);
    }

    /** WorldLoader.load(...): the preloaded one when there is one for this world type. */
    @SuppressWarnings("unchecked")
    public static CompletableFuture<Object> load(Object config, Object data, Object result, Executor pool, Executor main) throws Throwable {
        init(main);
        if (preloading.get()) {
            Executor menuOnly = r -> main.execute(() -> { if (menu(main)) r.run(); else drop("a world or server came first"); });
            return started = (CompletableFuture<Object>) call(load, null, config, data, result, pool, menuOnly);
        }
        CompletableFuture<Object> f = ready;
        ready = null;
        if (f != null && preset == readyPreset && !f.isCompletedExceptionally()) {
            waiting = !f.isDone();   // the last bit still has to run on this thread, behind "Preparing for world creation..."
            f.whenComplete((v, e) -> waiting = false);
            return f;
        }
        return (CompletableFuture<Object>) call(load, null, config, data, result, pool, main);
    }

    /** mc.managedBlock(future::isDone). */
    public static void block(Object mc, BooleanSupplier done) throws Throwable {
        if (preloading.get()) throw STARTED;
        call(block, mc, done);
    }

    /** The world list is on screen (any frame of it, render thread). */
    static void list(Object mc) {
        if (OFF || failed || busy || ready != null || !Hud.b("perf", "fastWorlds", true)) return;
        busy = true;
        CompletableFuture<Object> f = new CompletableFuture<>();
        Thread t = new Thread(() -> {
            long t0 = System.nanoTime();
            preloading.set(true);
            try {
                ClassLoader cl = mc.getClass().getClassLoader();
                readyPreset = Class.forName("net.minecraft.class_5317", true, cl).getField("field_25050").get(null);   // WorldPresets.NORMAL
                ready = f;
                started = null;
                Class.forName(SCREEN.replace('/', '.'), true, cl).getMethod("method_31130", mc.getClass(), Runnable.class).invoke(null, mc, (Runnable) () -> {});   // openFresh
            } catch (Throwable e) {
                if (!(e instanceof InvocationTargetException i) || i.getCause() != STARTED) { fail(f, e.getCause() == null ? e : e.getCause()); return; }
            } finally { preloading.set(false); busy = false; }
            started.whenComplete((v, e) -> {
                if (e != null) { fail(f, e); return; }
                System.out.println("[Orbit] new world ready to make (" + (System.nanoTime() - t0) / 1_000_000 + " ms, in the background)");
                f.complete(v);
            });
        }, "Orbit world preload");
        t.setDaemon(true); t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
    }
    private static void fail(CompletableFuture<Object> f, Throwable e) {
        ready = null; failed = true;
        System.out.println("[Orbit] fast worlds off: " + e);
        f.completeExceptionally(e);   // someone may wait for it: Minecraft then shows the same error its own loading would have
    }

    /** In a world: whatever was loaded ahead is let go (it holds tens of MB). */
    static void inWorld() { if (ready != null) drop(null); }
    private static void drop(String why) { ready = null; if (why != null) System.out.println("[Orbit] new world preload dropped: " + why); }

    private static boolean menu(Object mc) {
        if (waiting) return true;
        try {
            if (world.get(mc) != null || server.get(mc) != null) return false;
            Object s = screen.get(mc);
            if (s == null) return false;
            for (Class<?> c = s.getClass(); c != null; c = c.getSuperclass()) if (c.getName().equals(LIST) || c.getName().equals(TITLE) || c.getName().equals(SCREEN.replace('/', '.'))) return true;
            return false;
        } catch (IllegalAccessException e) { return false; }
    }
    private static synchronized void init(Object mc) throws ReflectiveOperationException {
        if (load != null) return;
        ClassLoader cl = mc.getClass().getClassLoader();
        Class<?> m = Class.forName("net.minecraft.class_310", false, cl);
        world = m.getField("field_1687"); screen = m.getField("field_1755");
        server = m.getDeclaredField("field_1766"); server.setAccessible(true);
        for (Method x : Class.forName(SCREEN.replace('/', '.'), false, cl).getDeclaredMethods()) if (x.getName().equals("method_41852")) { x.setAccessible(true); queue = x; }
        block = Class.forName("net.minecraft.class_1255", false, cl).getMethod("method_18857", BooleanSupplier.class);
        for (Method x : Class.forName("net.minecraft.class_7237", false, cl).getDeclaredMethods()) if (x.getName().equals("method_42098")) load = x;
    }
    private static Object call(Method m, Object self, Object... a) throws Throwable {
        try { return m.invoke(self, a); } catch (InvocationTargetException e) { throw e.getCause(); }
    }
}
