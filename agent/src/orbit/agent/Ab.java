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
    static boolean wants(String name) { return RUN && name != null && SKIP.startsWith(name + ".") || TIMED && name != null && TIME.contains(name + "."); }

    /** -Dorbit.bench.time=a/B.c,d/E.f : microseconds per frame inside these methods (nested ones count in both), every 5 s. */
    static final String TIME = "," + System.getProperty("orbit.bench.time", "") + ",";
    static final boolean TIMED = TIME.length() > 2;
    private static final java.util.LinkedHashMap<String, long[]> spent = new java.util.LinkedHashMap<>();
    private static long frames, since;
    public static void end(long t0, String key) { long d = System.nanoTime() - t0; if (Thread.currentThread() == Meter.renderThread()) { long[] a = spent.computeIfAbsent(key, k -> new long[2]); a[0] += d; a[1]++; now1.merge(key, d, Long::sum); } }
    private static final java.util.HashMap<String, Long> now1 = new java.util.HashMap<>();   // this frame
    private static final java.util.HashMap<String, long[]> slowSum = new java.util.HashMap<>();  // the frames over SLOW: {ns, how often it was over 150 us}
    private static final long SLOW = Long.getLong("orbit.bench.slow", 900) * 1000;
    private static long lastT, slowN, slowNs; private static final java.util.ArrayList<String> list = new java.util.ArrayList<>();
    static void timeFrame() {
        long now = System.nanoTime(); frames++;
        long len = now - lastT; lastT = now;
        if (len > SLOW && len < 20_000_000) {
            slowN++; slowNs += len;
            if (slowN % 6 == 0 && list.size() < 14) {   // one in six, whole: what comes together
                StringBuilder f = new StringBuilder("[Orbit] FRAME " + len / 1000 + " us:");
                now1.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue(), x.getValue())).filter(e -> e.getValue() > 90_000).forEach(e -> f.append(' ').append(e.getKey()).append(' ').append(e.getValue() / 1000));
                list.add(f.toString());
            }
            now1.forEach((k, v) -> { long[] a = slowSum.computeIfAbsent(k, x -> new long[2]); a[0] += v; if (v > 150_000) a[1]++; });
        }
        now1.clear();
        if (now - since < 5_000_000_000L) return;
        StringBuilder b = new StringBuilder(String.format(java.util.Locale.ROOT, "[Orbit] TIME frame %.1f us", (now - since) / 1e3 / frames));
        spent.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0])).forEach(e -> b.append(String.format(java.util.Locale.ROOT, " | %s %.1f x%.1f (%.0f us a call)", e.getKey(), e.getValue()[0] / 1e3 / frames, (double) e.getValue()[1] / frames, e.getValue()[0] / 1e3 / e.getValue()[1])));
        System.out.println(b.toString());
        if (slowN > 0) {
            StringBuilder s = new StringBuilder(String.format(java.util.Locale.ROOT, "[Orbit] SLOW %d of %d, avg %.0f us", slowN, frames, slowNs / 1e3 / slowN));
            slowSum.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0])).forEach(e -> s.append(String.format(java.util.Locale.ROOT, " | %s %.0f (big in %d)", e.getKey(), e.getValue()[0] / 1e3 / slowN, e.getValue()[1])));
            System.out.println(s.toString());
            list.forEach(System.out::println); list.clear();
            slowSum.clear(); slowN = 0; slowNs = 0;
        }
        spent.clear(); frames = 0; since = now;
    }
    static byte[] time(String self, byte[] bytes) {
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                if (!TIME.contains("," + self + "." + name + ",") || (access & Opcodes.ACC_ABSTRACT) != 0) return m;
                String key = self.substring(self.lastIndexOf('/') + 1).replace("class_", "") + "." + name.replace("method_", "");
                return new org.objectweb.asm.commons.LocalVariablesSorter(Opcodes.ASM9, access, desc, m) {
                    int at;
                    @Override public void visitCode() { super.visitCode(); at = newLocal(org.objectweb.asm.Type.LONG_TYPE); super.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "nanoTime", "()J", false); mv.visitVarInsn(Opcodes.LSTORE, at); }
                    @Override public void visitInsn(int op) {
                        if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN) { mv.visitVarInsn(Opcodes.LLOAD, at); mv.visitLdcInsn(key); mv.visitMethodInsn(Opcodes.INVOKESTATIC, "orbit/agent/Ab", "end", "(JLjava/lang/String;)V", false); }
                        super.visitInsn(op);
                    }
                };
            }
        }, ClassReader.EXPAND_FRAMES);
        return w.toByteArray();
    }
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

    private static final int[][] hist = new int[2][20000];   // whole microseconds
    /** Mean length of the slowest 1% of a side's frames, in us ("1% low"). */
    private static double slow(int k) {
        long want = Math.max(1, n[k] / 100), got = 0; double sum = 0;
        for (int i = 19999; i >= 0 && got < want; i--) { long c = Math.min(hist[k][i], want - got); got += c; sum += c * (double) i; }
        return sum / got;
    }
    private static int pc(int k, double p) { long want = (long) (n[k] * p), got = 0; for (int i = 0; i < 20000; i++) if ((got += hist[k][i]) > want) return i; return 0; }
    /** Every frame, render thread. */
    static void frame() {
        long now = System.nanoTime();
        if (at == 0) at = now + 22_000_000_000L;   // loading and warm-up first
        long in = now - at;
        if (in > 300_000_000L && in < 2_000_000_000L) { int k = on ? 1 : 0; n[k]++; t[k] += now - last; hist[k][(int) Math.min(19999, (now - last) / 1000)]++; }
        if (in > 2_000_000_000L) {
            at = now; on = !on; skipping = on;
            if (on) System.out.println(String.format(java.util.Locale.ROOT, "[Orbit] AB off %.1f us, on %.1f us, on is %.1f%% faster; slowest 1%%: off %.0f us, on %.0f us", t[0] / 1e3 / n[0], t[1] / 1e3 / n[1], 100 * (((double) t[0] / n[0]) / ((double) t[1] / n[1]) - 1), slow(0), slow(1)) + " | p99 off " + pc(0, .99) + " on " + pc(1, .99) + ", p99.9 off " + pc(0, .999) + " on " + pc(1, .999));
        }
        last = now;
    }

    // -Dorbit.bench.pace=0,-1000,1000,500 : one game, a different frame cap every 2 s (0 = none, minus = wait before the
    // swap, the old order). Plays a virtual monitor (-Dorbit.bench.hz, 100) over it: at every refresh, how old the newest
    // finished frame is (age = delay you feel) and how far the world moved compared with one even step (step error =
    // judder you see). Counts real frames, so it needs no screen and works in a hidden window.
    static final int[] PACE = System.getProperty("orbit.bench.pace") == null ? null : java.util.Arrays.stream(System.getProperty("orbit.bench.pace").split(",")).mapToInt(Integer::parseInt).toArray();
    private static final long REFRESH = 1_000_000_000L / Integer.getInteger("orbit.bench.hz", 100);
    private static int mode, rounds; private static long modeAt, begun, vblank, content, lastContent, lastShown;
    private static final java.util.List<java.util.List<int[]>> ages = new java.util.ArrayList<>(), times = new java.util.ArrayList<>();
    static boolean paceOld() { return PACE != null && PACE[mode] < 0; }
    static int paceCap() { return Math.abs(PACE[mode]); }
    /** The next frame starts here: what it shows is the world as of now. */
    static void begun(long now) { if (PACE != null) begun = now; }
    static void shown(long now) {
        if (PACE == null) return;
        if (modeAt == 0) { modeAt = now + 22_000_000_000L; for (int i = 0; i < PACE.length; i++) { ages.add(new java.util.ArrayList<>()); times.add(new java.util.ArrayList<>()); } }
        boolean count = now - modeAt > 300_000_000L;
        if (count && vblank != 0) {
            for (; vblank < now; vblank += REFRESH) {   // refreshes before this frame was ready showed the one before it
                if (lastContent != 0) ages.get(mode).add(new int[] { (int) ((vblank - content) / 1000), (int) (Math.abs(content - lastContent - REFRESH) / 1000) });
                lastContent = content;
            }
            times.get(mode).add(new int[] { (int) ((now - lastShown) / 1000) });
        } else { vblank = now + REFRESH; lastContent = 0; }
        content = begun; lastShown = now;
        if (now - modeAt < 2_000_000_000L) return;
        modeAt = now; mode = (mode + 1) % PACE.length; vblank = 0;
        if (mode == 0 && ++rounds % 3 == 0) for (int i = 0; i < PACE.length; i++)
            System.out.println(String.format(java.util.Locale.ROOT, "[Orbit] PACE %5d: frame p50 %d p99 %d p99.9 %d us | age avg %d p99 %d us | step error avg %d p99 %d us (%d refreshes)", PACE[i],
                pct(times.get(i), 0, .5), pct(times.get(i), 0, .99), pct(times.get(i), 0, .999), pct(ages.get(i), 0, -1), pct(ages.get(i), 0, .99), pct(ages.get(i), 1, -1), pct(ages.get(i), 1, .99), ages.get(i).size()));
    }
    private static int pct(java.util.List<int[]> l, int k, double p) {
        int[] a = l.stream().mapToInt(x -> x[k]).sorted().toArray();
        return a.length == 0 ? 0 : p < 0 ? (int) java.util.Arrays.stream(a).average().getAsDouble() : a[(int) Math.min(a.length - 1, a.length * p)];
    }
}
