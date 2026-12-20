package orbit.agent;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Small repeated work taken out of every frame. Measured by switching it on and off every 2 s inside one game.
 *
 * Sines: turning a model part (arm, leg, armour piece) costs six sines and six square roots, and the same angles come round many
 * times a frame: skin, sleeves, each armour piece and its glint all sit on the same arm, twice each (position, normal).
 * With 24 players in view that was 11% of the frame. The matrix code now remembers the last sines it worked out.
 * The numbers are exactly the ones it would have calculated.
 *
 * Scratch memory: Sodium looks up the thread's scratch memory for every box of every model; the render thread's is kept.
 *
 * FPS display: Sodium Extra keeps five seconds of frame times and sorts them (7,500 at 1,500 FPS) twice a second, also
 * with its FPS display turned off. Off now means off.
 *
 * -Dorbit.shave=off leaves everything alone.
 */
public final class Shave {
    private Shave() {}
    static final boolean ON = !"off".equals(System.getProperty("orbit.shave"));
    static final String BOXES = "net/caffeinemc/mods/sodium/client/render/immediate/model/EntityRenderer",
            QUADS = "net/caffeinemc/mods/sodium/client/render/immediate/model/BakedModelEncoder",
            COUNTER = "me/flashyreese/mods/sodiumextra/client/FrameCounter";
    static final String M4 = "org/joml/Matrix4f", M3 = "org/joml/Matrix3f";

    private static final int SIZE = 4096;
    // angle bits in the high half, result bits in the low half: one 64-bit write, so other threads never see a mix of two
    private static final long[] SIN = new long[SIZE], COS = new long[SIZE];
    static { SIN[0] = COS[0] = 1L << 32; }   // an empty slot (angle 0) must not answer for angle 0: slot 0 is the one it maps to

    private static int slot(int bits) { return (bits * 0x9E3779B9) >>> 20; }

    public static float sin(float a) {
        int bits = Float.floatToRawIntBits(a), i = slot(bits);
        long e = SIN[i];
        if ((int) (e >>> 32) == bits) return Float.intBitsToFloat((int) e);
        float s = (float) Math.sin(a);
        SIN[i] = (long) bits << 32 | Float.floatToRawIntBits(s) & 0xFFFFFFFFL;
        return s;
    }

    /** org.joml.Math.cosFromSin; s is always sin(a) where this is called. */
    public static float cosFromSin(float s, float a) {
        int bits = Float.floatToRawIntBits(a), i = slot(bits);
        long e = COS[i];
        if ((int) (e >>> 32) == bits) return Float.intBitsToFloat((int) e);
        float c = cos0(s, a);
        COS[i] = (long) bits << 32 | Float.floatToRawIntBits(c) & 0xFFFFFFFFL;
        return c;
    }
    private static final float PI = (float) Math.PI, PI2 = PI * 2, HALF = (float) (Math.PI * 0.5);
    private static float cos0(float s, float a) {
        float c = (float) Math.sqrt(1 - s * s), x = a + HALF, b = x - (int) (x / PI2) * PI2;
        if (b < 0) b = PI2 + b;
        return b >= PI ? -c : c;
    }

    static boolean wants(String name) {
        return name != null && (name.equals(M4) || name.equals(M3) || name.equals(BOXES) || name.equals(QUADS) || name.equals(COUNTER));
    }
    static byte[] patch(ClassLoader loader, String name, byte[] bytes) throws java.io.IOException {
        String mod = "me/flashyreese/mods/sodiumextra/client/", opts = mod + "config/SodiumExtraGameOptions";
        if (name.equals(COUNTER) && !(new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1).contains("lastFrameTime")
                && has(loader, mod + "SodiumExtraClientMod", "options") && has(loader, opts, "extraSettings") && has(loader, opts + "$ExtraSettings", "showFps"))) return null;   // another version of the mod
        return name.equals(COUNTER) ? counter(bytes) : name.equals(BOXES) || name.equals(QUADS) ? scratch(name, bytes) : sines(bytes);
    }

    private static boolean has(ClassLoader loader, String cls, String word) throws java.io.IOException {
        try (java.io.InputStream in = loader.getResourceAsStream(cls + ".class")) { return in != null && new String(in.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1).contains(word); }
    }

    private static final String STACK = "org/lwjgl/system/MemoryStack", LSTACK = "Lorg/lwjgl/system/MemoryStack;", LTHREAD = "Ljava/lang/Thread;";
    /** MemoryStack.stackPush() becomes: the last thread to ask again? then its stack.push(), else look it up and remember. */
    private static byte[] scratch(String self, byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        int[] n = { 0 };
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, desc, sig, ex)) {
                    @Override public void visitMethodInsn(int op, String owner, String to, String d, boolean itf) {
                        boolean mine = op == Opcodes.INVOKESTATIC && owner.equals(STACK) && to.equals("stackPush");
                        if (mine) n[0]++;
                        super.visitMethodInsn(op, mine ? self : owner, mine ? "orbit$push" : to, d, itf);
                    }
                };
            }
            @Override public void visitEnd() {
                // one array field, so a second thread never sees one thread's name with another's stack: { thread, stack }
                super.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC, "orbit$mine", "[Ljava/lang/Object;", null, null).visitEnd();
                MethodVisitor m = super.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC, "orbit$push", "()" + LSTACK, null, null);
                Label look = new Label();
                m.visitCode();
                m.visitFieldInsn(Opcodes.GETSTATIC, self, "orbit$mine", "[Ljava/lang/Object;");
                m.visitVarInsn(Opcodes.ASTORE, 0);
                m.visitVarInsn(Opcodes.ALOAD, 0);
                m.visitJumpInsn(Opcodes.IFNULL, look);
                m.visitVarInsn(Opcodes.ALOAD, 0);
                m.visitInsn(Opcodes.ICONST_0);
                m.visitInsn(Opcodes.AALOAD);
                m.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Thread", "currentThread", "()" + LTHREAD, false);
                m.visitJumpInsn(Opcodes.IF_ACMPNE, look);
                m.visitVarInsn(Opcodes.ALOAD, 0);
                m.visitInsn(Opcodes.ICONST_1);
                m.visitInsn(Opcodes.AALOAD);
                m.visitTypeInsn(Opcodes.CHECKCAST, STACK);
                m.visitMethodInsn(Opcodes.INVOKEVIRTUAL, STACK, "push", "()" + LSTACK, false);
                m.visitInsn(Opcodes.ARETURN);
                m.visitLabel(look);
                m.visitFrame(Opcodes.F_APPEND, 1, new Object[] { "[Ljava/lang/Object;" }, 0, null);
                m.visitInsn(Opcodes.ICONST_2);
                m.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Object");
                m.visitInsn(Opcodes.DUP);
                m.visitInsn(Opcodes.ICONST_0);
                m.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Thread", "currentThread", "()" + LTHREAD, false);
                m.visitInsn(Opcodes.AASTORE);
                m.visitInsn(Opcodes.DUP);
                m.visitInsn(Opcodes.ICONST_1);
                m.visitMethodInsn(Opcodes.INVOKESTATIC, STACK, "stackGet", "()" + LSTACK, false);
                m.visitInsn(Opcodes.AASTORE);
                m.visitFieldInsn(Opcodes.PUTSTATIC, self, "orbit$mine", "[Ljava/lang/Object;");
                m.visitMethodInsn(Opcodes.INVOKESTATIC, STACK, "stackPush", "()" + LSTACK, false);
                m.visitInsn(Opcodes.ARETURN);
                m.visitMaxs(0, 0);
                m.visitEnd();
                super.visitEnd();
            }
        }, 0);
        return n[0] == 0 ? null : w.toByteArray();
    }

    private static byte[] counter(byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                if (!name.equals("onFrame") || !desc.equals("()V")) return m;
                return new MethodVisitor(Opcodes.ASM9, m) {
                    @Override public void visitCode() {
                        super.visitCode();
                        Label on = new Label();
                        String opts = "me/flashyreese/mods/sodiumextra/client/config/SodiumExtraGameOptions";
                        visitMethodInsn(Opcodes.INVOKESTATIC, "me/flashyreese/mods/sodiumextra/client/SodiumExtraClientMod", "options", "()L" + opts + ";", false);
                        visitFieldInsn(Opcodes.GETFIELD, opts, "extraSettings", "L" + opts + "$ExtraSettings;");
                        visitFieldInsn(Opcodes.GETFIELD, opts + "$ExtraSettings", "showFps", "Z");
                        visitJumpInsn(Opcodes.IFNE, on);
                        visitVarInsn(Opcodes.ALOAD, 0);
                        visitLdcInsn(-1L);
                        visitFieldInsn(Opcodes.PUTFIELD, COUNTER, "lastFrameTime", "J");   // "no frame yet", or turning it on would count the whole pause as one frame
                        visitInsn(Opcodes.RETURN);
                        visitLabel(on);
                        visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                    }
                };
            }
        }, 0);
        return w.toByteArray();
    }

    private static byte[] sines(byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, 0);
        int[] n = { 0 };
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                if (!name.startsWith("rotateZYX") && !name.equals("rotateAffineZYX")) return m;
                return new MethodVisitor(Opcodes.ASM9, m) {
                    @Override public void visitMethodInsn(int op, String owner, String to, String d, boolean itf) {
                        boolean mine = owner.equals("org/joml/Math") && (to.equals("sin") && d.equals("(F)F") || to.equals("cosFromSin") && d.equals("(FF)F"));
                        if (mine) n[0]++;
                        super.visitMethodInsn(op, mine ? "orbit/agent/Shave" : owner, to, d, itf);
                    }
                };
            }
        }, 0);
        return n[0] == 0 ? null : w.toByteArray();
    }

    /** Self-check against JOML itself: java -ea -cp agent/build;joml.jar orbit.agent.Shave */
    public static void main(String[] args) throws Exception {
        Class<?> j = Class.forName("org.joml.Math");
        var js = j.getMethod("sin", float.class); var jc = j.getMethod("cosFromSin", float.class, float.class);
        java.util.Random r = new java.util.Random(3);
        float[] a = new float[6000];
        for (int i = 0; i < a.length; i++) a[i] = i < 40 ? (i - 20) * HALF : (r.nextFloat() - 0.5f) * (i % 3 == 0 ? 900 : 7);
        a[40] = -0f; a[41] = 0f; a[42] = Float.NaN; a[43] = Float.MIN_VALUE;
        for (int pass = 0; pass < 3; pass++) for (float x : a) {
            float s = (Float) js.invoke(null, x), c = (Float) jc.invoke(null, s, x);
            assert Float.floatToIntBits(s) == Float.floatToIntBits(sin(x)) : "sin " + x;
            assert Float.floatToIntBits(c) == Float.floatToIntBits(cosFromSin(s, x)) : "cos " + x + " " + c + " " + cosFromSin(s, x);
        }
        System.out.println("trig self-check ok");
    }
}
