package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Orbit's performance director: reads what is going on (combat, travel, standing still, a lobby) once per client tick
 * and decides what Orbit's own optional work may cost right now. It never touches gameplay or server-side state.
 *
 * Profiles (perf.profile in hud.properties, Right Shift > Performance):
 *  - balanced     (default) nothing changes, only the context is tracked.
 *  - competitive  in combat, other players' Orbit cosmetics (pets, auras, hats, cloth capes) are skipped and Orbit's
 *                 costly add-on visuals go to Lite; when the last window was GPU-bound, frames are capped a little under
 *                 what the GPU manages, which keeps the GPU queue short (lower input latency, steadier frames).
 *  - stable       frame cap at 95% of the FPS your slowest 5% of frames manage (never under the refresh rate), with
 *                 hysteresis: fewer FPS on paper, flatter frame times. (Doesn't help where slow frames are driver stalls.)
 * Lobby mode (perf.lobby: auto / on / off; auto = on a server in Adventure mode): other players' cosmetics are skipped,
 * players further than perf.lobbyRadius blocks (default 6) are not drawn (render only: they stay in the world, keep
 * their hitboxes and still get every server update; the one under your crosshair is always drawn), and particles go to
 * Minimal until you leave (your own setting is put back, also after a crash: see boot()).
 *
 * Everything runs on the client thread (tick) or the render thread (frame, pace, hide); fields shared between them are
 * volatile and written by one side only.
 */
public final class Director {
    private Director() {}

    static final int NORMAL = 0, COMBAT = 1, TRAVEL = 2, IDLE = 3, LOBBY = 4;
    static final String[] CONTEXTS = { "normal", "combat", "travel", "idle", "lobby" };
    static final String[] PROFILES = { "balanced", "competitive", "stable" };
    static volatile int context = NORMAL;
    static volatile long combatAt;          // Fight: last hit given or taken (ms)
    private static volatile boolean trim, lobby, hidePlayers;
    private static volatile int selfId = Integer.MIN_VALUE;
    private static volatile Object target;  // entity under the crosshair
    private static volatile double radiusSq = 36;
    private static boolean failed;

    /** Fight.attack / Fight.tick when you hit or get hit. */
    static void combat() { combatAt = System.currentTimeMillis(); }

    private static final String FORCE_PROFILE = System.getProperty("orbit.perf.profile");   // test only: benchmark a profile without touching hud.properties
    static int profile() {
        String p = FORCE_PROFILE != null ? FORCE_PROFILE : Hud.s("perf", "profile", "balanced");
        for (int i = 0; i < PROFILES.length; i++) if (PROFILES[i].equals(p)) return i;
        return 0;
    }

    // ------------------------------------------------------------------ context (client thread, 20 Hz)
    private static Field fPlayer, fIm, fTarget;
    private static Method gameMode, singleplayer, getX, getZ, getId, gliding;
    private static double lastX = Double.NaN, lastZ, speed;   // blocks per second, smoothed
    private static long stillSince;

    static void tick(Object mc) {
        if (failed || mc == null || !Hud.ready()) return;
        boot();
        try {
            if (fPlayer == null) {
                Class<?> c = mc.getClass();
                fPlayer = c.getField("field_1724"); fIm = c.getField("field_1761"); fTarget = c.getField("field_1692");
                singleplayer = c.getMethod("method_1542");
                Class<?> ent = Class.forName("net.minecraft.class_1297", false, c.getClassLoader());
                getX = ent.getMethod("method_23317"); getZ = ent.getMethod("method_23321"); getId = ent.getMethod("method_5628");
                try { gliding = Class.forName("net.minecraft.class_1309", false, c.getClassLoader()).getMethod("method_6128"); } catch (NoSuchMethodException e) { gliding = null; }
            }
            Object me = fPlayer.get(mc);
            if (me == null) { context = NORMAL; trim = false; setLobby(false); lastX = Double.NaN; return; }
            selfId = (Integer) getId.invoke(me);
            target = fTarget.get(mc);
            long now = System.currentTimeMillis();
            double x = (Double) getX.invoke(me), z = (Double) getZ.invoke(me);
            if (!Double.isNaN(lastX)) {
                double d = Math.hypot(x - lastX, z - lastZ) * 20;
                speed += (Math.min(d, 100) - speed) * 0.3;
            }
            lastX = x; lastZ = z;
            if (speed > 0.3) stillSince = now; else if (stillSince == 0) stillSince = now;

            Hud.steps();
            if (System.getProperty("orbit.vk.on") != null) System.setProperty("orbit.warp", Hud.b("perf", "warp", true) ? "on" : "off");   // Orbit Vulkan (vulkan-mod) reads it
            String lm = Hud.s("perf", "lobby", "off");
            boolean inLobby = "on".equals(lm) || "auto".equals(lm) && now - combatAt > 10_000 && !(Boolean) singleplayer.invoke(mc) && adventure(mc);   // auto: off by default (adventure-mode duel arenas exist), and any fight ends it
            boolean glide = false;
            try { glide = gliding != null && (Boolean) gliding.invoke(me); } catch (Throwable ignored) {}
            int ctx = inLobby ? LOBBY : now - combatAt < 4000 ? COMBAT : speed > 11 || glide ? TRAVEL : now - stillSince > 5000 ? IDLE : NORMAL;
            context = ctx;
            int prof = profile();
            radiusSq = Math.pow(Math.max(0, Hud.f("perf", "lobbyRadius", 10)), 2);
            hidePlayers = inLobby && Hud.b("perf", "lobbyHidePlayers", true);
            trim = inLobby || prof == 1 && ctx == COMBAT;
            setLobby(inLobby);
        } catch (Throwable t) {
            failed = true; trim = false; hidePlayers = false; context = NORMAL;
            try { setLobby(false); } catch (Throwable ignored) {}   // never leave particles at Minimal
            System.out.println("[Orbit] performance director off: " + t); t.printStackTrace(System.out);
        }
    }
    private static boolean adventure(Object mc) throws Exception {
        Object im = fIm.get(mc);
        if (im == null) return false;
        if (gameMode == null) gameMode = im.getClass().getMethod("method_2920");
        Object gm = gameMode.invoke(im);
        return gm instanceof Enum<?> e && e.ordinal() == 2;   // GameMode: SURVIVAL, CREATIVE, ADVENTURE, SPECTATOR (names are intermediary)
    }

    // ------------------------------------------------------------------ lobby particles (your setting is restored)
    private static void setLobby(boolean on) {
        if (on == lobby) return;
        lobby = on;
        try {
            if (on && Hud.b("perf", "lobbyParticles", true)) {
                int cur = Perf.enumOrdinal("method_42475");
                if (cur >= 0 && cur < 2) { Hud.put("perf", "savedParticles", cur); Hud.save(); Perf.setEnum("method_42475", 2, false); }
            } else if (!on) restoreParticles();   // always, even if the option was switched off mid-lobby
        } catch (Throwable t) { System.out.println("[Orbit] lobby particles: " + t); }
        System.out.println("[Orbit] lobby mode " + (on ? "on" : "off"));
    }
    private static void restoreParticles() {
        int saved = (int) Hud.f("perf", "savedParticles", -1);
        if (saved < 0) return;
        Perf.setEnum("method_42475", saved, true);   // written: Minecraft may have saved Minimal to options.txt meanwhile
        Hud.put("perf", "savedParticles", -1); Hud.save();
    }
    /** Once the game options exist: a lobby that ended in a crash or quit leaves the saved particle setting behind. */
    private static boolean booted;
    static void boot() { if (!booted) { booted = true; try { restoreParticles(); } catch (Throwable t) { System.out.println("[Orbit] lobby particles restore: " + t); } } }

    // ------------------------------------------------------------------ what the render side asks
    /** Skip other players' Orbit cosmetics right now (pets, auras, hats, cloth). */
    static boolean trimOthers() { return trim; }
    static boolean isSelf(int entityId) { return entityId == selfId; }
    /** Orbit's costly add-on visuals go Lite (Hud.lite). */
    static boolean lite() { return trim && context == COMBAT; }

    private static boolean hideOff;
    private static Class<?> otherPlayer;
    private static Method entityId, sqDist;
    private static Field fCamPlayer;
    /** EntityRenderManager.shouldRender, first: true = don't draw this entity this frame (lobby only, players only). */
    public static boolean hide(Object entity) {
        if (!hidePlayers || hideOff || entity == null || entity == target) return false;
        try {
            if (otherPlayer == null) {
                ClassLoader cl = entity.getClass().getClassLoader();
                otherPlayer = Class.forName("net.minecraft.class_745", false, cl);   // OtherClientPlayerEntity: never yourself
                Class<?> ent = Class.forName("net.minecraft.class_1297", false, cl);
                sqDist = ent.getMethod("method_5858", ent);
                fCamPlayer = Hud.client().getClass().getField("field_1724");
            }
            if (!otherPlayer.isInstance(entity)) return false;
            Object me = fCamPlayer.get(Hud.client());
            return me != null && (Double) sqDist.invoke(entity, me) > radiusSq;
        } catch (Throwable t) { hidePlayers = false; hideOff = true; System.out.println("[Orbit] lobby player hiding off: " + t); return false; }
    }

    // ------------------------------------------------------------------ frame caps (render thread, RenderSystem.flipFrame)
    // The cap is decided from each frame's WORK time (flip to flip minus the cap's own wait), so a capped game still
    // knows what it could do; deciding from capped frame times walked the cap down to the floor (seen: stuck at 60).
    private static final int[] hist = new int[500];   // 100 us buckets up to 50 ms
    private static long histStart, histN, lastEnd; private static double histSum, histWorst;
    private static volatile int cap;          // 0 = none
    private static int refresh = -1;
    private static long next;
    private static boolean capOff, fineTimer;
    private static int offVotes;

    /** Stats.frame: kept for the profiles that may want the shown frame time (unused now). */
    static void frame(long now, double ms) {}

    private static void decide(long now) {
        int prof = profile();
        int newCap = cap;
        if (histN >= 200 && histWorst < 100) {   // a load or a freeze in the window says nothing about the PC: keep the cap
            double avg = histN * 1000 / histSum;
            long want = Math.max(1, histN / 20), got = 0; double s = 0;   // the slowest 5% of frames' work, averaged
            for (int i = hist.length - 1; i >= 0 && got < want; i--) { long take = Math.min(hist[i], want - got); s += take * (i + 0.5) / 10.0; got += take; }
            double low5 = 1000 / (s / got);
            refresh = Perf.refreshHz();   // cached 2 s: follows the window to another monitor or a mode change
            int floor = Math.max(30, refresh);
            if (prof == 2) {
                // Stable: a cap 95% of frames can always meet, so almost every frame takes the same time.
                // Hysteresis: move only on a >10% change, and switch off only after two windows in a row say so.
                int target = (int) Math.max(floor, Math.round(low5 * 0.95 / 10) * 10);
                if (target >= avg * 0.97) target = 0;   // no gap between the slow frames and the average: a cap buys nothing
                if (target == 0) newCap = cap > 0 && ++offVotes < 2 ? cap : 0;
                else { offVotes = 0; newCap = cap > 0 && Math.abs(target - cap) < cap * 0.1 ? cap : target; }
            } else if (prof == 1) {
                // Competitive: GPU-bound means frames queue up in the driver (input lag). Switched on by a GPU-bound
                // window, then HELD (capped frames no longer look GPU-bound); it only follows the work-time average when
                // that clearly drops below the cap (a heavier scene), never flips off on its own.
                int target = (int) Math.max(floor, Math.round(avg * 0.95 / 10) * 10);
                if (cap > 0) newCap = avg < cap * 0.9 ? target : cap;
                else newCap = "gpu".equals(Stats.top()) ? target : 0;
            } else newCap = 0;
        } else if (profile() == 0) newCap = 0;
        if (newCap != cap) System.out.println("[Orbit] director cap " + (newCap == 0 ? "off" : newCap + " fps") + " (" + PROFILES[prof] + ", " + CONTEXTS[context] + ")");
        cap = newCap;
        java.util.Arrays.fill(hist, 0); histN = 0; histSum = 0; histWorst = 0; histStart = now;
    }

    /** Meter.shown, right after the swap: measures the frame's work, then holds the next one to the director's cap. */
    static void pace() {
        if (capOff) return;
        long now = System.nanoTime(), workEnd = Exp.lastSwapStart > lastEnd ? Exp.lastSwapStart : now;   // the swap waits on the GPU or vsync: not the frame's work
        if (lastEnd != 0 && !inMenu()) {   // menus run under Minecraft's own 60 fps limiter: not the PC's work
            double ms = (workEnd - lastEnd) / 1e6;
            if (ms < 1000) { hist[Math.min(hist.length - 1, (int) (ms * 10))]++; histN++; histSum += ms; if (ms > histWorst) histWorst = ms; }
        }
        if (histStart == 0) histStart = now;
        if (now - histStart >= 10_000_000_000L) decide(now);
        int c = Ab.PACE == null ? cap : Ab.paceCap();
        if (c <= 0) { next = 0; lastEnd = System.nanoTime(); Ab.begun(lastEnd); return; }
        if (!fineTimer) {   // HotSpot asks Windows for 1 ms timers during a sleep that isn't a multiple of 10 ms: one that never ends keeps parkNanos precise
            fineTimer = true;
            Thread fine = new Thread(() -> { try { Thread.sleep(Integer.MAX_VALUE); } catch (InterruptedException ignored) { } }, "Orbit 1ms timer (director)");
            fine.setDaemon(true); fine.start();
        }
        // Same pacing as Perf.limit, but parks instead of calling GLFW (input threads such as Ixeris own the event
        // loop); the last 1.5 ms are spun for accuracy.
        long period = 1_000_000_000L / c, t = next;
        if (t == 0 || now - t > period) t = now;   // late (a hitch, a menu limiter): start over, never catch up in a burst
        long rem;
        while ((rem = t - System.nanoTime()) > 1_500_000L) java.util.concurrent.locks.LockSupport.parkNanos(rem - 1_000_000L);
        while (System.nanoTime() < t) Thread.onSpinWait();
        next = t + period;
        lastEnd = System.nanoTime();
        Ab.begun(lastEnd);
    }
    private static Field fScreenD;
    private static boolean inMenu() {
        try {
            Object mc = Hud.client();
            if (mc == null) return false;
            if (fScreenD == null) fScreenD = mc.getClass().getField("field_1755");
            return fScreenD.get(mc) != null;
        } catch (Throwable t) { return false; }
    }
    static int cap() { return cap; }
}
