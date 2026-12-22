package orbit.agent;

import java.lang.reflect.Method;

/**
 * Test only (-Dorbit.test.worlds=<seconds on the world list>): makes a world, leaves, opens it again twice, and prints
 * how long each took from the click to the first frame you can play in. scripts/world-bench.js runs it and deletes the
 * world it made ("orbit-speed-test-<time>").
 */
final class WorldsTest {
    private static int step;
    private static long at, t0;
    private static final long THINK = (long) (Double.parseDouble(System.getProperty("orbit.test.worlds", "2")) * 1000);
    private static final String NAME = "orbit-speed-test-" + System.currentTimeMillis();
    private static String folder;
    private static long now() { return System.nanoTime() / 1_000_000; }
    private static void say(String s) { System.out.println("[Orbit] worlds test: " + s); }
    private static boolean after(long ms) { if (now() - at < ms) return false; at = now(); return true; }

    static void menu(Object screen, Object mc) {
        try {
            String n = screen.getClass().getName();
            ClassLoader cl = mc.getClass().getClassLoader();
            boolean title = n.endsWith("class_442") || screen.getClass().getSuperclass().getName().endsWith("class_442") || n.startsWith("orbit.");
            if (at == 0) at = now();
            if (n.endsWith("class_3928")) {
                Object st = field(field(screen, "field_61631"), "field_61730");
                String c = st == null ? "server" : st.getClass().getSimpleName();
                Object w = field(mc, "field_1687"), pl = field(mc, "field_1724");
                if (w != null && pl != null) {
                    Object cp = pl.getClass().getMethod("method_31476").invoke(pl);
                    int cx = (int) field(cp, "field_9181"), cz = (int) field(cp, "field_9180"), k = 0, all = 0;
                    Object cs = w.getClass().getMethod("method_2935").invoke(w); Method has = null; for (Method m : cs.getClass().getMethods()) if (m.getName().equals("method_21730") && m.getParameterCount() == 2) has = m;
                    for (int i = 0; i < 225; i++) { int dx = i % 15 - 7, dz = i / 15 - 7; if (has.invoke(cs, cx + dx, cz + dz) != null) { all++; if (Math.abs(dx) < 2 && Math.abs(dz) < 2) k++; } }
                    c += ", " + k + "/9 chunks by you" + (k < 9 ? "" : " (" + all / 20 * 20 + "+ in all)");
                }
                if (!c.equals(state)) { state = c; say("  loading: " + c + " at " + (now() - t0) + " ms"); }
            }
            switch (step) {
                case 0 -> { if (title && after(3000)) { step = 1; run(mc, () -> { t0 = now(); show(mc, cl.loadClass("net.minecraft.class_526").getConstructor(cl.loadClass("net.minecraft.class_437")).newInstance(screen)); say("world list open in " + (now() - t0) + " ms"); at = now(); }); } }
                case 1 -> { if (n.endsWith("class_526") && after(THINK)) { step = 2; run(mc, () -> { t0 = now(); cl.loadClass("net.minecraft.class_525").getMethod("method_31130", mc.getClass(), Runnable.class).invoke(null, mc, (Runnable) () -> {}); say("create screen open in " + (now() - t0) + " ms"); at = now(); }); } }
                case 2 -> { if (n.endsWith("class_525") && after(1000)) { step = 3; run(mc, () -> {
                    Object ui = field(screen, "field_42172");
                    ui.getClass().getMethod("method_48710", String.class).invoke(ui, NAME);
                    for (Object g : cl.loadClass("net.minecraft.class_8100$class_4539").getEnumConstants()) if (g.toString().equals("CREATIVE")) for (Method m : ui.getClass().getMethods()) if (m.getName().equals("method_48704")) m.invoke(ui, g);
                    folder = NAME;
                    Method go = screen.getClass().getDeclaredMethod("method_2736"); go.setAccessible(true);
                    sample(true, "new"); t0 = now(); go.invoke(screen); say("create: server up after " + (now() - t0) + " ms");
                }); } }
                case 4, 6 -> { if (title) { say("left the world in " + (now() - t0) + " ms"); at = now(); step++; } }
                case 5, 7 -> { if (title && after(2500)) { step = step == 5 ? 15 : 17; run(mc, () -> { sample(true, step == 15 ? "open" : "again"); t0 = now(); Object f = mc.getClass().getMethod("method_41735").invoke(mc); f.getClass().getMethod("method_57784", String.class, Runnable.class).invoke(f, folder, (Runnable) () -> {}); say("open: server up after " + (now() - t0) + " ms"); }); } }
                default -> {}
            }
        } catch (Throwable e) { step = 99; e.printStackTrace(); say("failed " + e); }
    }

    private static String state = "";
    static void hud(Object mc) {
        try {
            if (field(mc, "field_1755") != null) return;   // a screen is still over the world
            switch (step) {
                case 3 -> { sample(false, null); say("NEW WORLD playable after " + (now() - t0) + " ms"); at = now(); step = 13; }
                case 13 -> { if (after(3000)) { step = 4; leave(mc); } }
                case 15 -> { sample(false, null); say("OPENED playable after " + (now() - t0) + " ms"); at = now(); step = 16; }
                case 16 -> { if (after(3000)) { step = 6; leave(mc); } }
                case 17 -> { sample(false, null); say("OPENED AGAIN playable after " + (now() - t0) + " ms"); at = now(); step = 18; }
                case 18 -> { if (after(1500)) { step = 99; say("done"); } }
                default -> {}
            }
        } catch (Throwable e) { step = 99; say("failed " + e); }
    }

    private static void leave(Object mc) { run(mc, () -> { t0 = now(); for (Method m : mc.getClass().getMethods()) if (m.getName().equals("method_73360")) m.invoke(mc, (Object) null); }); }   // disconnectFromWorld: what Save and Quit does
    private static void show(Object mc, Object s) throws Exception { mc.getClass().getMethod("method_1507", mc.getClass().getClassLoader().loadClass("net.minecraft.class_437")).invoke(mc, s); }
    private static Object field(Object o, String n) throws Exception { for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) try { var f = c.getDeclaredField(n); f.setAccessible(true); return f.get(o); } catch (NoSuchFieldException e) {} throw new NoSuchFieldException(n); }
    private interface Act { void run() throws Exception; }
    private static void run(Object mc, Act a) { ((java.util.concurrent.Executor) mc).execute(() -> { try { a.run(); } catch (Throwable e) { step = 99; e.printStackTrace(); say("failed " + e); } }); }

    // ---- -Dorbit.test.worlds.stacks=true: what the render and server threads do from the click to playable, 1 sample every 2 ms
    private static final boolean STACKS = Boolean.getBoolean("orbit.test.worlds.stacks");
    private static volatile boolean sampling;
    static void sample(boolean on, String what) {
        if (!STACKS) return;
        if (!on) { sampling = false; return; }
        sampling = true;
        say("sampling " + what);
        Thread t = new Thread(() -> { try {
            java.util.Map<String, java.util.Map<String, Integer>> trees = new java.util.TreeMap<>();
            long s0 = System.nanoTime(); int n = 0;
            while (sampling && System.nanoTime() - s0 < 20_000_000_000L) {
                for (var e : Thread.getAllStackTraces().entrySet()) {
                    String tn = e.getKey().getName();
                    if (!tn.equals("Render thread") && !tn.equals("Server thread") && !tn.equals("main") && !tn.startsWith("Worker-Main")) continue;
                    var tree = trees.computeIfAbsent((tn.startsWith("Worker") ? "Workers" : tn) + " @" + (System.nanoTime() - s0) / 500_000_000L * 500, x -> new java.util.LinkedHashMap<>());
                    StackTraceElement[] st = e.getValue(); String path = "", last = ""; int d = 0;
                    for (int i = st.length - 1; i >= 0; i--) {
                        String c = st[i].getClassName(), k = (c.substring(c.lastIndexOf('.') + 1) + "." + st[i].getMethodName()).replace('/', '_');
                        if (c.startsWith("java") || c.startsWith("jdk") || k.equals(last)) { if (i > 0) continue; }
                        path = path + "/" + k; last = k; d++;
                        tree.merge(path, 1, Integer::sum);
                        if (d > 80) break;
                    }
                }
                n++;
                try { Thread.sleep(2); } catch (InterruptedException e) { return; }
            }
            StringBuilder b = new StringBuilder("samples " + n + " of " + what + "\n");
            for (var t0 : trees.entrySet()) { b.append("== ").append(t0.getKey()).append('\n'); int all = 0; for (var e : t0.getValue().entrySet()) if (e.getKey().indexOf('/', 1) < 0) all += e.getValue();
                for (var e : t0.getValue().entrySet()) if (all > 0 && e.getValue() >= all * 0.10) b.append(" ".repeat((int) e.getKey().chars().filter(c -> c == '/').count())).append(e.getValue() * 100 / all).append("% ").append(e.getKey().substring(e.getKey().lastIndexOf('/') + 1)).append('\n'); }
            try { java.nio.file.Files.writeString(java.nio.file.Path.of("C:/ProgramData/OrbitBuild/stacks-" + what + ".txt"), b); } catch (java.io.IOException e) { say("" + e); }
            say("sampled " + n);
        } catch (Throwable e) { say("sampler: " + e); } }, "Orbit test sampler");
        t.setDaemon(true); t.start();
    }
}
