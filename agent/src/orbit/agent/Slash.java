package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Karambit slash: while you hold an axe, the first-person swing is a horizontal slash across the screen (edge
 * leading) instead of Minecraft's vertical chop. Replaces HeldItemRenderer.applySwingOffset and cancels the
 * vertical arm bob in swingArm for that frame. Goes with the "Orbit Karambits" resource pack. -Dorbit.slash=off disables.
 */
public final class Slash {
    private Slash() {}

    private static volatile boolean ready, failed;
    private static Object client, axes;
    private static Field fPlayer;
    private static Method mainHand, isIn, peek, posM, normM;

    private static boolean holdingAxe(ClassLoader cl) throws Exception {
        if (!ready) init(cl);
        Object p = fPlayer.get(client);
        return p != null && (Boolean) isIn.invoke(mainHand.invoke(p), axes);
    }

    /** applySwingOffset(matrices, arm, progress): true = done here. */
    public static boolean swing(Object matrices, Object arm, float progress) {
        if (failed || matrices == null || "off".equals(System.getProperty("orbit.slash"))) return false;
        try {
            if (!holdingAxe(matrices.getClass().getClassLoader())) return false;
            boolean right = "RIGHT".equals(String.valueOf(arm));
            float s = right ? 1 : -1;
            // ease in fast, settle slow: the slash snaps across then the hand drifts back
            float k = progress < 0.35f ? progress / 0.35f : 1 - (progress - 0.35f) / 0.65f;
            float e = (float) Math.sin(k * Math.PI / 2);
            Object entry = peek.invoke(matrices), m = posM.invoke(entry), n = normM.invoke(entry);
            float sweep = progress < 0.35f ? 1 - 2 * (progress / 0.35f) : -1 + 2 * ((progress - 0.35f) / 0.65f);
rot(m, n, "translate", -s * 0.18f * e + s * sweep * 0.3f * e, 0.06f * e, -0.12f * e);
            rot(m, n, "rotateY", (float) Math.toRadians(s * 70 * sweep * e));   // the blade sweeps across, edge first
            rot(m, n, "rotateX", (float) Math.toRadians(-12 * e));
            return true;
        } catch (Throwable t) {
            failed = true;
            System.out.println("[Orbit] karambit slash off: " + t);
            return false;
        }
    }

    /** swingArm(progress, matrices, light, arm), which bobs the arm and then calls applySwingOffset: while you hold
     *  an axe, do the slash and the inspect animation here instead and skip Minecraft's vertical chop. */
    public static boolean swingArm(float progress, Object matrices, Object arm) {
        if (failed || matrices == null || "off".equals(System.getProperty("orbit.slash"))) return false;
        try {
            if (!holdingAxe(matrices.getClass().getClassLoader())) { inspectAt = 0; return false; }
            if (progress > 0) inspectAt = 0;   // attacking cancels the inspect, like in Valorant
            inspect(matrices, "RIGHT".equals(String.valueOf(arm)) ? 1 : -1);
            swing(matrices, arm, progress);
            return true;
        } catch (Throwable t) { failed = true; System.out.println("[Orbit] karambit off: " + t); return false; }
    }

    // ------------------------------------------------------------------ inspect (default key Y, like Valorant)
    static final int KEY_Y = 89;
    static final float INSPECT = 3.4f;
    private static volatile long inspectAt;
    private static Method keyCode;
    private static Field fScreen;

    /** Keyboard.onKey: the inspect key starts the animation while you hold an axe. */
    public static void key(int action, Object keyInput) {
        if (failed || action != 1 || keyInput == null) return;
        try {
            if (keyCode == null) keyCode = Refl.method(keyInput, "comp_4795");
            if ((Integer) keyCode.invoke(keyInput) != (int) Hud.f("karambit", "key", KEY_Y)) return;
            if (!holdingAxe(keyInput.getClass().getClassLoader()) || fScreen.get(client) != null) return;
            inspectAt = System.currentTimeMillis();
        } catch (Throwable t) { /* a missed key press is harmless */ }
    }

    private static float ease(float t) { t = Math.max(0, Math.min(1, t)); return t * t * (3 - 2 * t); }

    // CS2-style inspect: from the horizontal idle, bring the knife up in front of you and stand it upright (ring up,
    // blade down), turning it over to show the other side; rock it to catch the light, twirl it twice around the
    // finger ring, then lower it back into the idle grip.
    private static void inspect(Object matrices, float s) throws Exception {
        if (inspectAt == 0) return;
        float t = (System.currentTimeMillis() - inspectAt) / 1000f;
        if (t > INSPECT) { inspectAt = 0; return; }
        float k = ease(t / 0.45f) * (1 - ease((t - (INSPECT - 0.45f)) / 0.45f));   // 0 = idle, 1 = presented
        float rock = (float) Math.sin((t - 0.45f) * 3.2f) * 14 * k;                  // slow rock left and right
        float twirl = ease((t - 1.5f) / 1.0f) * 720;                                 // two spins around the ring
        Object entry = peek.invoke(matrices), m = posM.invoke(entry), n = normM.invoke(entry);
        rot(m, n, "translate", -s * 0.22f * k, 0.2f * k, -0.04f * k);                // up and toward the middle
        rot(m, n, "rotateY", (float) Math.toRadians(s * (180 * k + rock)));          // turn it over: the other face
        rot(m, n, "translate", 0f, 0.2f, 0f);                                        // pivot: the ring (top when upright)
        rot(m, n, "rotateZ", (float) Math.toRadians(s * twirl));
        rot(m, n, "translate", 0f, -0.2f, 0f);
        rot(m, n, "rotateZ", (float) Math.toRadians(-s * 90 * k));                   // stand it upright
    }

    private static void rot(Object m, Object n, String name, float... a) throws Exception {
        Class<?>[] types = new Class<?>[a.length];
        Object[] args = new Object[a.length];
        for (int i = 0; i < a.length; i++) { types[i] = float.class; args[i] = a[i]; }
        Refl.method(m, name, types).invoke(m, args);
        if (!name.equals("translate")) Refl.method(n, name, types).invoke(n, args);
    }

    private static synchronized void init(ClassLoader cl) throws Exception {
        if (ready) return;
        Class<?> mc = Class.forName("net.minecraft.class_310", false, cl), stack = Class.forName("net.minecraft.class_4587", false, cl);
        client = mc.getMethod("method_1551").invoke(null);
        fPlayer = mc.getField("field_1724"); fScreen = mc.getField("field_1755");
        mainHand = Class.forName("net.minecraft.class_1309", false, cl).getMethod("method_6047");
        Class<?> tagKey = Class.forName("net.minecraft.class_6862", false, cl);
        isIn = Class.forName("net.minecraft.class_1799", false, cl).getMethod("method_31573", tagKey);
        axes = Class.forName("net.minecraft.class_3489", false, cl).getField("field_42612").get(null);
        peek = stack.getMethod("method_23760");
        Class<?> entry = Class.forName("net.minecraft.class_4587$class_4665", false, cl);
        posM = entry.getMethod("method_23761"); normM = entry.getMethod("method_23762");
        ready = true;
    }
}
