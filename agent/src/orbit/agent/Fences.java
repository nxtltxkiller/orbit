package orbit.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayDeque;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * One GPU fence per frame instead of one per buffer.
 *
 * The game writes each frame's uniforms and GUI into rings of buffers (class_11285, MappableRingBuffer) and asks for a
 * fence every time one moves on, to know when the graphics card is done with that slot. On this driver every fence sends
 * the work so far to the card, so a handful of them took 22-29% of the frame (same-game test, see Ab).
 * Here all slots left behind in one frame share the fence made when that frame ends. It comes later than their own would
 * have, so a slot is never reused too early; with 3+ slots per ring it is long done before the slot comes round again.
 * If a slot does come round within the frame, the fence is made on the spot and waited for, as before.
 * -Dorbit.fences=off leaves it alone. Render thread only, like everything here.
 */
public final class Fences {
    private Fences() {}
    static final boolean ON = !"off".equals(System.getProperty("orbit.fences"));
    static final String RING = "net/minecraft/class_11285";
    private static final String FENCE = "com/mojang/blaze3d/buffers/GpuFence", SELF = "net/minecraft/OrbitFence";

    /** What a slot holds; the generated class OrbitFence adds "implements GpuFence". */
    public static abstract class Shared {
        Object real;
        boolean done;
        public boolean awaitCompletion(long timeout) { return Fences.await(this, timeout); }
        /** Slots share it, so letting go of one changes nothing: the real fence is closed once it is reached. */
        public void close() {}
    }

    private static MethodHandle make, create, await, close, flush;
    private static Object encoder;
    private static Shared open;                       // this frame's, not yet made
    private static final ArrayDeque<Shared> made = new ArrayDeque<>();
    private static boolean live, broken;              // live: frames are being reported, so somebody will make the fence

    /** In place of CommandEncoder.createFence() in MappableRingBuffer.rotate(). */
    public static Object shared(Object enc) {
        try {
            if (create == null) init(enc);
            if (!live || broken) return (Object) create.invokeExact(enc);
            encoder = enc;
            if (open == null) open = (Shared) (Object) make.invokeExact();
            return open;
        } catch (RuntimeException | Error e) { throw e; }
        catch (Throwable e) { throw new IllegalStateException(e); }
    }

    /** Once a frame, when the world is drawn and the HUD begins: sends the work so far, so the card draws the world while the
     *  HUD is still being put together. The many fences used to do this by accident; one on purpose is 6-11% more FPS. */
    static void early() { if (live && flush != null && !broken) try { flush.invokeExact(); } catch (Throwable e) { broken = true; } }
    /** Every finished frame. */
    static void frame() {
        live = true;
        if (open != null) try { seal(); } catch (Throwable e) { broken = true; System.out.println("[Orbit] shared fences off: " + e); }
        for (Shared s; (s = made.peek()) != null && (s.done || await(s, 0)); ) made.poll();   // normally one
    }

    private static void seal() throws Throwable {
        Shared s = open;
        s.real = (Object) create.invokeExact(encoder);
        open = null;
        made.add(s);
    }

    private static boolean await(Shared s, long timeout) {
        if (s.done) return true;
        try {
            if (s.real == null) { seal(); flush.invokeExact(); }   // a slot came round within one frame: its work has to be sent before waiting for it
            if (!(boolean) await.invokeExact(s.real, timeout)) return false;
            s.done = true;
            close.invokeExact(s.real);
            return true;
        } catch (RuntimeException | Error e) { throw e; }
        catch (Throwable e) { throw new IllegalStateException(e); }
    }

    private static void init(Object enc) throws Throwable {
        ClassLoader cl = enc.getClass().getClassLoader();
        MethodHandles.Lookup l = MethodHandles.lookup();
        Class<?> fence = Class.forName(FENCE.replace('/', '.'), false, cl), ce = Class.forName("com.mojang.blaze3d.systems.CommandEncoder", false, cl);
        await = l.unreflect(fence.getMethod("awaitCompletion", long.class)).asType(MethodType.methodType(boolean.class, Object.class, long.class));
        close = l.unreflect(fence.getMethod("close")).asType(MethodType.methodType(void.class, Object.class));
        flush = l.unreflect(Class.forName("org.lwjgl.opengl.GL11C", false, cl).getMethod("glFlush")).asType(MethodType.methodType(void.class));
        Class<?> mine = MethodHandles.privateLookupIn(Class.forName(RING.replace('/', '.'), false, cl), l).defineClass(fenceClass());
        make = l.unreflectConstructor(mine.getConstructor()).asType(MethodType.methodType(Object.class));
        create = l.unreflect(ce.getMethod("createFence")).asType(MethodType.methodType(Object.class, Object.class));
        broken = !enc.getClass().getName().equals("net.minecraft.class_10860");   // Minecraft's OpenGL encoder only: flush() is OpenGL
        System.out.println("[Orbit] one GPU fence per frame: " + (broken ? "off, not OpenGL" : "on"));
    }

    /** class OrbitFence extends Fences.Shared implements GpuFence {} */
    private static byte[] fenceClass() {
        String base = "orbit/agent/Fences$Shared";
        ClassWriter w = new ClassWriter(0);
        w.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, SELF, null, base, new String[] { FENCE });
        MethodVisitor m = w.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        m.visitCode();
        m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, base, "<init>", "()V", false);
        m.visitInsn(Opcodes.RETURN);
        m.visitMaxs(1, 1);
        m.visitEnd();
        w.visitEnd();
        return w.toByteArray();
    }

    static byte[] patch(byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, 0);
        int[] n = { 0 };
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, desc, sig, ex)) {
                    @Override public void visitMethodInsn(int op, String owner, String to, String d, boolean itf) {
                        if (!to.equals("createFence") || !d.equals("()L" + FENCE + ";")) { super.visitMethodInsn(op, owner, to, d, itf); return; }
                        n[0]++;
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Fences", "shared", "(Ljava/lang/Object;)Ljava/lang/Object;", false);
                        super.visitTypeInsn(Opcodes.CHECKCAST, FENCE);
                    }
                };
            }
        }, 0);
        return n[0] == 0 ? null : w.toByteArray();
    }
}
