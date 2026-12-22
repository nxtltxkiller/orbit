package orbit.agent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.locks.LockSupport;

/**
 * Instant start. Orbit starts Minecraft when Orbit itself opens (-Dorbit.standby=true): the window stays hidden, the game
 * loads up to its title screen, gets ready for a world as well (Warm), and then its render thread sleeps: no frames, no
 * ticks, no sound. Pressing Play writes "go" to its standard input, and it shows itself. Pressed earlier, it shows itself at
 * once, loading screen and all, with whatever was done so far. When Orbit is closed or gone (the input ends), so is this game.
 */
public final class Standby {
    private Standby() {}
    static final boolean ON = Boolean.getBoolean("orbit.standby");
    private static volatile boolean held = ON, title;
    /** The render thread sleeps on purpose: the stutter meter looks away. */
    static volatile boolean asleep;
    private static volatile String server = "";
    private static boolean done = !ON; private static long titleAt;
    private static long[] monitor;   // the fullscreen Minecraft asked for while nobody was to see it

    /** premain: waits for Play. */
    static void listen() {
        if (!ON) return;
        byte[] options = read();
        Thread t = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, java.nio.charset.StandardCharsets.UTF_8))) {
                for (String l; (l = in.readLine()) != null; ) if (l.startsWith("go")) {
                    server = l.substring(2).trim(); held = false;
                    LockSupport.unpark(Meter.renderThread());
                    return;
                }
            } catch (java.io.IOException ignored) {}
            if (held) { putBack(options); gone(); }   // nobody ever saw this game: nothing to save
        }, "Orbit standby");
        t.setDaemon(true); t.start();
    }
    /** Ends this process at once. Java's own halt still unloads the graphics driver under its running threads, which crashes. */
    private static void gone() {
        try {
            Class<?> k = Class.forName("com.sun.jna.platform.win32.Kernel32"); Object api = k.getField("INSTANCE").get(null), me = k.getMethod("GetCurrentProcess").invoke(api);
            for (var m : k.getMethods()) if (m.getName().equals("TerminateProcess")) m.invoke(api, me, 0);
        } catch (Throwable ignored) {}
        Runtime.getRuntime().halt(0);
    }
    private static final java.nio.file.Path OPTIONS = java.nio.file.Path.of("options.txt");
    private static byte[] read() { try { return java.nio.file.Files.readAllBytes(OPTIONS); } catch (java.io.IOException e) { return null; } }
    /** A start that was cut off leaves "startedCleanly:false" (the next one then turns fullscreen off), or half a file. */
    private static void putBack(byte[] was) {
        if (was == null) return;
        java.nio.file.Path tmp = java.nio.file.Path.of("options.txt.orbit");
        for (int i = 0; i < 20; i++) try {
            if (java.util.Arrays.equals(was, read())) return;
            java.nio.file.Files.write(tmp, was);
            java.nio.file.Files.move(tmp, OPTIONS, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return;
        } catch (java.io.IOException busy) { LockSupport.parkNanos(50_000_000L); }   // Minecraft is writing it
    }
    static final String MUSIC = "net/minecraft/class_1142";
    /** MusicManager.tick: no menu music from a game nobody sees. */
    static byte[] quiet(byte[] bytes) {
        var r = new org.objectweb.asm.ClassReader(bytes); var w = new org.objectweb.asm.ClassWriter(r, 0);
        r.accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9, w) {
            @Override public org.objectweb.asm.MethodVisitor visitMethod(int access, String n, String d, String sig, String[] ex) {
                var mv = super.visitMethod(access, n, d, sig, ex);
                if (n.equals("method_18669")) {
                    mv.visitCode(); mv.visitMethodInsn(org.objectweb.asm.Opcodes.INVOKESTATIC, "orbit/agent/Standby", "hidden", "()Z", false);
                    var go = new org.objectweb.asm.Label(); mv.visitJumpInsn(org.objectweb.asm.Opcodes.IFEQ, go); mv.visitInsn(org.objectweb.asm.Opcodes.RETURN); mv.visitLabel(go);
                    mv.visitFrame(org.objectweb.asm.Opcodes.F_SAME, 0, null, 0, null);
                }
                return mv;
            }
        }, 0);
        return w.toByteArray();
    }
    /** GLFW.glfwCreateWindow: hidden? (the caller sets GLFW_VISIBLE to that) */
    public static boolean hidden() { return held; }
    /** GLFW.glfwSetWindowMonitor: true = not now, a fullscreen window cannot be hidden. */
    static boolean hold(long win, long mon, int x, int y, int w, int h, int rate) {
        if (!held) return false;
        monitor = mon == 0 ? null : new long[] { mon, x, y, w, h, rate };
        return true;
    }
    static void title() { if (!title) { titleAt = System.currentTimeMillis(); title = true; } }

    /** After every frame, render thread. */
    static void frame() {
        if (done) return;
        if (held && title) {
            // some frames for textures and the classes a world needs, then sleep
            if (!Warm.finished && System.currentTimeMillis() - titleAt < 20_000 || System.currentTimeMillis() - titleAt < 1500) { LockSupport.parkNanos(40_000_000L); if (held) return; }
            else {
                System.out.println("[Orbit] standby: ready");
                asleep = true;
                while (held) LockSupport.parkNanos(500_000_000L);
                asleep = false;
            }
        }
        if (held) return;
        done = true;
        try { show(); } catch (Throwable t) { System.out.println("[Orbit] standby: could not show the window: " + t); }
        Meter.woke();
    }
    private static void show() throws Throwable {
        long t0 = System.nanoTime();
        Object mc = mc();
        Object window = Refl.method(mc, "method_22683").invoke(mc);
        long win = (Long) Refl.method(window, "method_4490").invoke(window);
        Class<?> g = Class.forName("org.lwjgl.glfw.GLFW", true, mc.getClass().getClassLoader());
        MethodHandles.Lookup l = MethodHandles.publicLookup();
        l.findStatic(g, "glfwShowWindow", MethodType.methodType(void.class, long.class)).invoke(win);
        if (monitor != null) l.findStatic(g, "glfwSetWindowMonitor", MethodType.methodType(void.class, long.class, long.class, int.class, int.class, int.class, int.class, int.class))
                .invoke(win, monitor[0], (int) monitor[1], (int) monitor[2], (int) monitor[3], (int) monitor[4], (int) monitor[5]);
        l.findStatic(g, "glfwFocusWindow", MethodType.methodType(void.class, long.class)).invoke(win);
        System.out.println("[Orbit] standby: shown, title screen " + (title ? "ready" : "still loading") + " (" + (System.nanoTime() - t0) / 1_000_000 + " ms)");
        if (!server.isEmpty()) TitleMenu.joinWhenReady(server);
    }
    private static Object mc() throws ReflectiveOperationException {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        Object c = Hud.client();
        return c != null ? c : Class.forName("net.minecraft.class_310", false, cl).getMethod("method_1551").invoke(null);
    }
}
