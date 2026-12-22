package orbit.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Names above heads. Minecraft puts every player's name together anew on every frame (team colours, click and hover text),
 * and mods hang more onto that: the tiers mod goes through all players it knows for each one. A name is kept for one tick
 * (50 ms) instead. It then also stays the same object, so that what is made from it can be kept too.
 */
public final class Names {
    private Names() {}
    static final String RENDERER = "net/minecraft/class_897";
    private static final int SIZE = 1024;
    @SuppressWarnings("unchecked") private static final java.lang.ref.WeakReference<Object>[] who = new java.lang.ref.WeakReference[SIZE];   // weak: a player holds on to its whole world
    private static final Object[] name = new Object[SIZE]; private static final long[] at = new long[SIZE];
    private static MethodHandle plain;

    /** entity.getDisplayName() (render thread). */
    public static Object of(Object entity) throws Throwable {
        if (plain == null) {
            Class<?> e = Class.forName("net.minecraft.class_1297", false, entity.getClass().getClassLoader());
            plain = MethodHandles.publicLookup().unreflect(e.getMethod("method_5476")).asType(MethodType.methodType(Object.class, Object.class));
        }
        if (Thread.currentThread() != Meter.renderThread()) return (Object) plain.invokeExact(entity);
        int h = System.identityHashCode(entity) & SIZE - 1; long now = System.nanoTime();
        if (who[h] != null && who[h].refersTo(entity) && now - at[h] < 50_000_000L) return name[h];
        if (who[h] == null || !who[h].refersTo(entity)) who[h] = new java.lang.ref.WeakReference<>(entity);
        at[h] = now;
        return name[h] = (Object) plain.invokeExact(entity);
    }
    static byte[] patch(byte[] bytes) {
        ClassReader r = new ClassReader(bytes); ClassWriter w = new ClassWriter(r, 0);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String n, String desc, String sig, String[] ex) {
                MethodVisitor mv = super.visitMethod(access, n, desc, sig, ex);
                return !n.equals("method_62426") ? mv : new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override public void visitMethodInsn(int op, String owner, String m, String d, boolean itf) {
                        if (!"method_5476".equals(m)) { super.visitMethodInsn(op, owner, m, d, itf); return; }
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Names", "of", "(Ljava/lang/Object;)Ljava/lang/Object;", false);
                        super.visitTypeInsn(Opcodes.CHECKCAST, "net/minecraft/class_2561");
                    }
                };
            }
        }, 0);
        return w.toByteArray();
    }
}
