package orbit.agent;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Bluetooth headphones that drop out and come back left the game silent until a restart (player's log, 2026-12-21:
 * "Create context: Invalid device. Turning off sounds and music"). Minecraft tries the new device once, and after a
 * failure only looks again when the default device changes. While sound that used to work is off, its own "should I
 * restart the sound engine?" check now also says yes after 3 s, then less and less often, at most every 30 s.
 */
public final class SoundFix {
    private SoundFix() {}
    static final String ENGINE = "net/minecraft/class_1140";
    private static boolean worked;
    private static int tries;
    private static long next;

    /** Sound tick: restart the engine now? */
    public static boolean retry(boolean started) { return retry(started, System.nanoTime() / 1_000_000L); }
    static synchronized boolean retry(boolean started, long ms) {
        if (started) { if (tries > 0) System.out.println("[Orbit] sound is back"); worked = true; tries = 0; next = 0; return false; }
        if (!worked) return false;   // never had sound: no device, or the player's choice
        if (next == 0) { next = ms + 3000; return false; }
        if (ms < next) return false;
        next = ms + Math.min(30_000, 3000L << Math.min(++tries, 4));
        System.out.println("[Orbit] sound is off, trying the device again (" + tries + ")");
        return true;
    }

    static byte[] patch(byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        boolean[] done = { false };
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                if (!name.equals("method_38744") || !desc.equals("()Z")) return m;   // shouldChangeDevice
                return new MethodVisitor(Opcodes.ASM9, m) {
                    @Override public void visitCode() {
                        super.visitCode();
                        done[0] = true;
                        Label go = new Label();
                        visitVarInsn(Opcodes.ALOAD, 0);
                        visitFieldInsn(Opcodes.GETFIELD, ENGINE, "field_5563", "Z");   // loaded
                        visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/SoundFix", "retry", "(Z)Z", false);
                        visitJumpInsn(Opcodes.IFEQ, go);
                        visitInsn(Opcodes.ICONST_1);
                        visitInsn(Opcodes.IRETURN);
                        visitLabel(go);
                        visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                    }
                };
            }
        }, 0);
        if (!done[0]) { System.out.println("[Orbit] sound fix: class_1140 looks different, left alone"); return null; }
        return w.toByteArray();
    }

    /** java -ea -cp agent/build orbit.agent.SoundFix */
    public static void main(String[] a) {
        assert !retry(false, 0) && !retry(false, 99_999) : "never worked: leave it off";
        assert !retry(true, 100_000);
        assert !retry(false, 100_100) && !retry(false, 103_000) && retry(false, 103_100) && !retry(false, 109_000) && retry(false, 109_100);
        long t = 109_100; int n = 0;
        for (long ms = t; ms < t + 300_000; ms += 50) if (retry(false, ms)) n++;
        assert n >= 9 && n <= 12 : n;
        assert !retry(true, 500_000) && !retry(false, 500_050) && retry(false, 503_050) : "starts over after a recovery";
        System.out.println("ok");
    }
}
