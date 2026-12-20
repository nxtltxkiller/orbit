package orbit.agent;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Two ways the game checks the inventory for changes far too expensively. They were the worst stutter in the player's own
 * logs (2026-12-18, servers whose items have long descriptions): 8-27 ms on most ticks.
 *  - Menus: a client-side menu nobody listens to still compared every slot when asked to report changes, and Totem
 *    Optimizer asks every tick. With no listener and no connection to report to, there is nothing to do.
 *  - Lore: item descriptions were compared by their lines and again by a styled copy, built anew for every line looked at.
 *    The copy is always made from the lines, so comparing the lines says the same.
 * -Dorbit.invfix=off leaves both alone.
 */
final class InvFix {
    private InvFix() {}
    static final String LORE = "net/minecraft/class_9290", MENU = "net/minecraft/class_1703";
    static final boolean ON = !"off".equals(System.getProperty("orbit.invfix"));
    private static final String LINES = "comp_2400", LIST = "Ljava/util/List;";

    static byte[] menu(byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        boolean[] done = { false };
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                if (!name.equals("method_7623") || !desc.equals("()V")) return m;   // broadcastChanges
                return new MethodVisitor(Opcodes.ASM9, m) {
                    @Override public void visitCode() {
                        super.visitCode();
                        done[0] = true;
                        Label go = new Label();
                        visitVarInsn(Opcodes.ALOAD, 0);
                        visitFieldInsn(Opcodes.GETFIELD, MENU, "field_7765", LIST);   // listeners
                        visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "isEmpty", "()Z", true);
                        visitJumpInsn(Opcodes.IFEQ, go);
                        visitVarInsn(Opcodes.ALOAD, 0);
                        visitFieldInsn(Opcodes.GETFIELD, MENU, "field_29208", "Lnet/minecraft/class_5916;");   // the server's line to the player
                        visitJumpInsn(Opcodes.IFNONNULL, go);
                        visitInsn(Opcodes.RETURN);
                        visitLabel(go);
                        visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                    }
                };
            }
        }, 0);
        if (!done[0]) { System.out.println("[Orbit] menu fix: class_1703 looks different, left alone"); return null; }
        System.out.println("[Orbit] menu fix: menus without listeners skip their change check");
        return w.toByteArray();
    }

    static byte[] lore(byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        int[] done = { 0 };
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                if (name.equals("hashCode") && desc.equals("()I")) {
                    done[0]++;
                    m.visitCode();
                    m.visitVarInsn(Opcodes.ALOAD, 0);
                    m.visitFieldInsn(Opcodes.GETFIELD, LORE, LINES, LIST);
                    m.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "hashCode", "()I", true);
                    m.visitInsn(Opcodes.IRETURN);
                    m.visitMaxs(0, 0);
                    m.visitEnd();
                    return null;
                }
                if (name.equals("equals") && desc.equals("(Ljava/lang/Object;)Z")) {
                    done[0]++;
                    Label other = new Label(), no = new Label();
                    m.visitCode();
                    m.visitVarInsn(Opcodes.ALOAD, 0);
                    m.visitVarInsn(Opcodes.ALOAD, 1);
                    m.visitJumpInsn(Opcodes.IF_ACMPNE, other);
                    m.visitInsn(Opcodes.ICONST_1);
                    m.visitInsn(Opcodes.IRETURN);
                    m.visitLabel(other);
                    m.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                    m.visitVarInsn(Opcodes.ALOAD, 1);
                    m.visitTypeInsn(Opcodes.INSTANCEOF, LORE);
                    m.visitJumpInsn(Opcodes.IFEQ, no);
                    m.visitVarInsn(Opcodes.ALOAD, 0);
                    m.visitFieldInsn(Opcodes.GETFIELD, LORE, LINES, LIST);
                    m.visitVarInsn(Opcodes.ALOAD, 1);
                    m.visitTypeInsn(Opcodes.CHECKCAST, LORE);
                    m.visitFieldInsn(Opcodes.GETFIELD, LORE, LINES, LIST);
                    m.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "equals", "(Ljava/lang/Object;)Z", true);
                    m.visitInsn(Opcodes.IRETURN);
                    m.visitLabel(no);
                    m.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                    m.visitInsn(Opcodes.ICONST_0);
                    m.visitInsn(Opcodes.IRETURN);
                    m.visitMaxs(0, 0);
                    m.visitEnd();
                    return null;
                }
                return m;
            }
        }, 0);
        if (done[0] != 2) { System.out.println("[Orbit] lore fix: class_9290 looks different, left alone"); return null; }
        System.out.println("[Orbit] lore fix: item descriptions compare by their lines only");
        return w.toByteArray();
    }

    static final String BUFFER = "walksy/clientprojectiles/EventBuffer";
    /** Client Projectiles fills this on the network thread and empties it on the render thread without a lock: crashed
     *  mid-duel with a ConcurrentModificationException (2026-12-20). Its fields are private, so locking the methods covers it. */
    static byte[] projectiles(byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, 0);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                boolean lock = (access & Opcodes.ACC_PUBLIC) != 0 && (access & Opcodes.ACC_STATIC) == 0 && !name.equals("<init>");
                return super.visitMethod(lock ? access | Opcodes.ACC_SYNCHRONIZED : access, name, desc, sig, ex);
            }
        }, 0);
        System.out.println("[Orbit] Client Projectiles: thread crash fixed");
        return w.toByteArray();
    }
}
