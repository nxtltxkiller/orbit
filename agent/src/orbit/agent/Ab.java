package orbit.agent;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Bench tool (-Dorbit.bench.ab=true): flips {@link #on} every 2 s and averages the frame time of each side, all inside one
 * game. Two launches differ by +-15%, the two sides of one game by 0.5-2%, so this sees gains that launches cannot.
 * Put {@code if (Ab.on)} around the thing to judge (public: patched classes may ask too), and take it out again after.
 */
public final class Ab {
    private Ab() {}
    static final boolean RUN = Boolean.getBoolean("orbit.bench.ab");
    public static volatile boolean on = true;
    /** -Dorbit.bench.skip=net/minecraft/class_329.method_1753 : that void method does nothing on the "on" side, so the
     *  difference is what it really costs (profilers overrate code full of safepoints and cannot see the driver). */
    static final String SKIP = System.getProperty("orbit.bench.skip", "");
    static boolean wants(String name) { return RUN && name != null && SKIP.startsWith(name + "."); }
    static byte[] skip(byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        String want = SKIP.substring(SKIP.indexOf('.') + 1);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                if (!name.equals(want) || !desc.endsWith(")V")) return m;
                System.out.println("[Orbit] AB skips " + SKIP + desc);
                return new MethodVisitor(Opcodes.ASM9, m) {
                    @Override public void visitCode() {
                        super.visitCode();
                        Label go = new Label();
                        visitFieldInsn(Opcodes.GETSTATIC, "orbit/agent/Ab", "skipping", "Z");
                        visitJumpInsn(Opcodes.IFEQ, go);
                        visitInsn(Opcodes.RETURN);
                        visitLabel(go);
                        visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                    }
                };
            }
        }, 0);
        return w.toByteArray();
    }
    public static volatile boolean skipping;   // off until the measuring starts, so loading is not disturbed
    private static long at, last;
    private static final long[] n = new long[2], t = new long[2];

    /** Every frame, render thread. */
    static void frame() {
        long now = System.nanoTime();
        if (at == 0) at = now + 22_000_000_000L;   // loading and warm-up first
        long in = now - at;
        if (in > 300_000_000L && in < 2_000_000_000L) { int k = on ? 1 : 0; n[k]++; t[k] += now - last; }
        if (in > 2_000_000_000L) {
            at = now; on = !on; skipping = on;
            if (on) System.out.println(String.format(java.util.Locale.ROOT, "[Orbit] AB off %.1f us, on %.1f us, on is %.1f%% faster", t[0] / 1e3 / n[0], t[1] / 1e3 / n[1], 100 * (((double) t[0] / n[0]) / ((double) t[1] / n[1]) - 1)));
        }
        last = now;
    }
}
