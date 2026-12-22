package orbit.agent;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Custom skies (Nuit): it unpacked all of a pack's sky pictures (26 skies: 1.4 s) on the render thread before the title
 * screen could show, and again on every resource reload. Here three threads unpack them and the render thread only takes
 * each finished one. A sky needed before its picture is there makes Minecraft load that one on the spot, as it does for
 * any texture nobody registered. Off: perf.fastSky=false.
 */
public final class Sky {
    private Sky() {}
    static final String MANAGER = "me/flashyreese/mods/nuit/SkyboxManager";
    private static final Map<Object, Object> latest = new ConcurrentHashMap<>();   // texture id -> the newest load of it: an older one that ends later is dropped
    private static ThreadPoolExecutor pool;
    private static Method read, apply, register, plain;
    private static boolean off;

    static byte[] patch(byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, 0);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, desc, sig, ex)) {
                    @Override public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                        if ("net/minecraft/class_1060".equals(owner) && "method_65876".equals(m)) super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Sky", "load", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V", false);
                        else super.visitMethodInsn(op, owner, m, d, itf);
                    }
                };
            }
        }, 0);
        return w.toByteArray();
    }

    /** textureManager.registerAndLoad(id, texture) (render thread). */
    public static void load(Object manager, Object id, Object texture) throws Exception {
        if (plain == null) init(manager);
        if (off || !Perf.boot("perf", "fastSky", true)) { plain.invoke(manager, id, texture); return; }
        Object mine = new Object();
        latest.put(id, mine);
        Executor mc = (Executor) Class.forName("net.minecraft.class_310", false, manager.getClass().getClassLoader()).getMethod("method_1551").invoke(null);
        pool.execute(() -> {
            try {
                if (latest.get(id) != mine) return;
                Object contents = read.invoke(manager, id, texture);
                mc.execute(() -> {
                    if (!latest.remove(id, mine)) return;
                    try { apply.invoke(texture, contents); register.invoke(manager, id, texture); }
                    catch (Throwable e) { off = true; System.out.println("[Orbit] sky picture " + id + " failed, the rest load the old way: " + e.getCause()); }
                });
            } catch (Throwable e) { off = true; System.out.println("[Orbit] sky pictures load the old way: " + e); }   // Minecraft loads this one when the sky first shows
        });
    }

    private static void init(Object manager) throws Exception {
        for (Method m : manager.getClass().getDeclaredMethods()) switch (m.getName()) {
            case "method_65925" -> { m.setAccessible(true); read = m; }   // loadContentsSafe: a broken picture gives the pink one
            case "method_4616" -> register = m;
            case "method_65876" -> plain = m;
            default -> {}
        }
        for (Method m : Class.forName("net.minecraft.class_10537", false, manager.getClass().getClassLoader()).getDeclaredMethods()) if (m.getName().equals("method_65857")) { m.setAccessible(true); apply = m; }
        off = read == null || register == null || apply == null;
        pool = new ThreadPoolExecutor(3, 3, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> { Thread t = new Thread(r, "Orbit sky pictures"); t.setDaemon(true); t.setPriority(Thread.NORM_PRIORITY - 1); return t; });
        pool.allowCoreThreadTimeOut(true);
    }
}
