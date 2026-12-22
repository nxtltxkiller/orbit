package orbit.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Warm start. Mid-game hitches on the first hit / explosion / new GUI are mostly Knot loading (and Mixin-transforming)
 * a class on first use. Each session records the classes Knot defined after the title screen came up
 * (config/orbit/warm-classes.txt); next launch one low-priority daemon thread loads them (Class.forName, no static
 * init) while you sit in a menu, in small time-boxed batches, and pauses as soon as you are in a world.
 * Off: -Dorbit.warm=off or the setting perf.warm. Any failure logs "[Orbit] warm start off: ..." and stops it.
 */
final class Warm {
    private Warm() {}
    static volatile java.lang.instrument.Instrumentation inst;   // set by StutterAgent.premain
    private static final boolean OFF = "off".equals(System.getProperty("orbit.warm"));
    private static final Path FILE = Path.of("config", "orbit", "warm-classes.txt");
    private static final int CAP = 40_000;
    private static final long BATCH_NS = 2_000_000L, NAP_MS = 3;   // <= 2 ms of loading, then 3 ms asleep
    // screens shown while a world loads or saves: those are not "idle"
    private static final Set<String> LOADING = Set.of("net.minecraft.class_3928", "net.minecraft.class_412",
            "net.minecraft.class_424", "net.minecraft.class_435", "net.minecraft.class_434");

    private static volatile boolean started, dead;
    static volatile boolean finished;   // every class of the list is loaded (or warm start is off)
    private static volatile long menuAt, hudAt;
    private static ClassLoader knot;
    private static volatile Set<String> atTitle;          // Knot classes already loaded when warm start began
    private static volatile List<String> list = List.of(); // the file as last read/written
    private static final Set<String> failedNames = ConcurrentHashMap.newKeySet();
    private static Class<?> lastScreen; private static boolean lastIdle, lastList;
    static final boolean TEST = System.getProperty("orbit.test.worlds") != null;
    private static Object mc;
    static Object mc(Class<?> c) {
        if (mc == null) try { mc = Class.forName("net.minecraft.class_310", false, c.getClassLoader()).getMethod("method_1551").invoke(null); } catch (ReflectiveOperationException e) { return null; }
        return mc;
    }

    /** Hud.render: one in-world frame. Also starts warm start when the game went straight into a world (Quick Play). */
    static void hud(Object client) {
        Boot.done(false);
        Worlds.inWorld();
        if (TEST) WorldsTest.hud(client);
        if (!started) { if (dead || OFF || client == null) return; start(client); if (!started) return; }
        hudAt = System.currentTimeMillis();
    }

    /** Any Screen render (render thread). Starts warm start on the first one (the title screen). */
    static void menu(Object screen) {
        Boot.done(true);
        Standby.title();
        TitleMenu.joinNow(screen);
        if (dead || OFF || screen == null) return;
        if (!started) { start(screen); if (!started) return; }
        Class<?> c = screen.getClass();
        if (c != lastScreen) { lastScreen = c; lastIdle = !LOADING.contains(c.getName()); lastList = c.getName().equals("net.minecraft.class_526"); }
        if (lastList) Worlds.list(mc(c));
        if (TEST) WorldsTest.menu(screen, mc(c));
        if (lastIdle) menuAt = System.currentTimeMillis();
    }

    private static synchronized void start(Object mcObject) {
        if (started || dead) return;
        try {
            ClassLoader cl = mcObject.getClass().getClassLoader();
            if (inst == null || cl == null || !cl.getClass().getName().contains("Knot")) throw new IllegalStateException("no Instrumentation or Knot loader");
            if (!(Hud.ready() ? Hud.b("perf", "warm", true) : Perf.boot("perf", "warm", true))) { dead = finished = true; System.out.println("[Orbit] warm start off: setting perf.warm"); return; }
            knot = cl;
            started = true;
            System.out.println("[Orbit] warm start on (" + mcObject.getClass().getSimpleName() + ")");
            Thread t = new Thread(Warm::run, "Orbit warm start");
            t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY);
            t.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> record("exit"), "Orbit warm save"));
        } catch (Throwable e) { off(e); }
    }

    private static void off(Throwable e) { dead = finished = true; System.out.println("[Orbit] warm start off: " + e); }

    private static boolean on() { return !dead && Hud.b("perf", "warm", true); }
    private static boolean idle(long now) { return now - menuAt < 1500 && now - hudAt > 3000; }

    private static void run() {
        try {
            Capes.isOwner();   // signature maths, 20 ms in the first frame of a world otherwise
            Hotbars.preload(Class.forName("net.minecraft.class_310", false, knot).getMethod("method_1551").invoke(null));
            if (Files.exists(FILE)) { List<String> l = new ArrayList<>(); for (String s : Files.readAllLines(FILE)) if (keep(s = s.trim())) l.add(s); list = l; }
            Set<String> have = loaded();
            atTitle = have;
            List<String> todo = new ArrayList<>();
            for (String n : list) if (!have.contains(n)) todo.add(n);
            int loaded = 0, failed = 0, i = 0;
            long busy = 0, wall0 = System.currentTimeMillis();
            boolean pausedLogged = false;
            if (!todo.isEmpty()) System.out.println("[Orbit] warm start: " + todo.size() + " classes to preload");
            while (i < todo.size()) {
                long now = System.currentTimeMillis();
                maybeRecord(now);
                if (!idle(now) || !on()) {
                    if (!pausedLogged && now - hudAt < 2000) { pausedLogged = true; System.out.println("[Orbit] warm start paused (in a world) at " + i + "/" + todo.size()); }
                    if (dead) return;
                    Thread.sleep(250);
                    continue;
                }
                pausedLogged = false;
                long b0 = System.nanoTime();
                do {
                    String n = todo.get(i++);
                    try { Class.forName(n, false, knot); loaded++; }
                    catch (VirtualMachineError e) { throw e; }
                    catch (Throwable e) { failed++; failedNames.add(n); }   // mod removed / renamed: dropped from the list at the next save
                } while (i < todo.size() && System.nanoTime() - b0 < BATCH_NS);
                busy += System.nanoTime() - b0;
                Thread.sleep(NAP_MS);
            }
            if (!todo.isEmpty()) System.out.println("[Orbit] warm start: loaded " + loaded + ", failed " + failed + " of " + todo.size()
                    + " in " + busy / 1_000_000 + " ms busy, " + (System.currentTimeMillis() - wall0) / 1000 + " s wall");
            finished = true;
            boolean menu = false;
            while (!dead) {
                maybeRecord(System.currentTimeMillis()); Thread.sleep(1000);
                if (!menu && hudAt != 0 && Hud.client() != null) { menu = true; try { Modules.warm(); } catch (Throwable t) { System.out.println("[Orbit] menu warm-up: " + t); } }
            }
        } catch (Throwable e) { off(e); }
    }

    // In a world: saved 60 s after joining, then every 5 min (a killed game still leaves a list), and on leaving.
    private static boolean wasIn, savedVisit;
    private static long inSince, lastRec;
    private static void maybeRecord(long now) {
        if (now - hudAt < 2000) {
            if (!wasIn) { wasIn = true; inSince = now; savedVisit = false; }
            if (!savedVisit ? now - inSince > 60_000 : now - lastRec > 300_000) { savedVisit = true; record("in world"); }
        }
        else if (wasIn && now - hudAt > 3000) { wasIn = false; record("left world"); }
    }

    /** Merges the previous list with the classes Knot defined since the title screen, and writes it. Never throws. */
    static synchronized void record(String why) {
        lastRec = System.currentTimeMillis();
        Set<String> base = atTitle;
        if (base == null || inst == null) return;
        try {
            Set<String> out = new LinkedHashSet<>();
            for (String n : list) if (!failedNames.contains(n)) out.add(n);
            for (String n : loaded()) if (!base.contains(n)) out.add(n);
            List<String> l = new ArrayList<>(out);
            if (l.size() > CAP) l = new ArrayList<>(l.subList(0, CAP));   // ponytail: oldest kept first; LRU if the cap ever bites
            Files.createDirectories(FILE.getParent());
            Path tmp = FILE.resolveSibling("warm-classes.txt.tmp");
            Files.write(tmp, l);
            try { Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (Exception e) { Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING); }
            list = l;
            System.out.println("[Orbit] warm start list saved (" + why + "): " + l.size() + " classes");
        } catch (Throwable e) { System.out.println("[Orbit] warm start list not saved (" + why + "): " + e); }
    }

    /** Names of the real (not hidden, lambda, proxy or generated) classes Knot has defined so far. */
    private static Set<String> loaded() {
        Set<String> s = new HashSet<>();
        for (Class<?> c : inst.getAllLoadedClasses()) {
            if (c.getClassLoader() != knot || c.isHidden() || c.isArray()) continue;
            String n = c.getName();
            if (keep(n)) s.add(n);
        }
        return s;
    }
    static boolean keep(String n) {
        return !n.isEmpty() && n.indexOf("$$") < 0 && n.indexOf('/') < 0 && !n.contains("$Proxy") && !n.startsWith("jdk.proxy")
                && !n.startsWith("org.spongepowered.asm.synthetic") && !n.startsWith("orbit.");
    }
}
