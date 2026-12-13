package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Troll week: vanilla /msg whispers from the Orbit owner run a few harmless pranks on an Orbit player's game.
 *   /msg <them> toss twin        -> they drop their whole inventory
 *   /msg <them> freeze twin 60   -> they can't move for 60 s (max 300)
 *   /msg <them> unfreeze         -> they can move again
 * OFF unless the player opts in (Right Shift > "Troll week", hud.properties troll.optin). A command only counts when
 * the server is online-mode (our own UUID is a v4 Mojang one), the whisper is signed chat the game verified with the
 * sender's Mojang-certified key, and that signed sender UUID is the owner's. Names in chat text are never trusted.
 * Hooks: MessageHandler.onChatMessage (signed message -> pending) and ChatHud.addMessage (shown as secure -> run).
 */
public final class Troll {
    private Troll() {}
    static final UUID OWNER = UUID.fromString("26b326bc-581b-45d4-b90f-8f3dce9f5295");
    private static volatile long frozenUntil;
    private record Pending(Object sig, String body, long at) {}
    private static volatile Pending pending;

    static boolean on() { return Hud.b("troll", "optin", false); }

    /** MessageHandler.onChatMessage(SignedMessage, GameProfile, MessageType.Parameters), on entry: the message already passed the sender's verifier. */
    public static void signed(Object msg, Object params) {
        if (msg == null || !on()) return;
        try {
            UUID me = Pets.me();
            if (me == null || me.version() != 4 || me.equals(OWNER)) return;   // offline-mode/cracked server (v3 UUIDs): never
            if (!OWNER.equals(Refl.method(msg, "method_46292").invoke(msg))) return;   // signed sender (the message link), not a name
            Object sig = Refl.method(msg, "comp_1084").invoke(msg);
            if (sig == null || params == null || !String.valueOf(Refl.method(params, "comp_919").invoke(params)).contains("minecraft:msg_command_incoming")) return;   // signed, and a vanilla whisper to us
            pending = new Pending(sig, String.valueOf(Refl.method(msg, "method_44862").invoke(msg)).trim().toLowerCase(), System.currentTimeMillis());
        } catch (Throwable t) { System.out.println("[Orbit] troll: " + t); }
    }

    /** ChatHud.addMessage(text, signature, indicator), on entry: runs the pending command once the game shows it as secure (no indicator). */
    public static void onChat(Object text, Object sig, Object indicator) {
        Pending p = pending;
        if (p == null || sig == null || indicator != null || !sig.equals(p.sig) || !on()) return;
        pending = null;
        if (System.currentTimeMillis() - p.at > 60_000) return;
        try { run(p.body); } catch (Throwable t) { System.out.println("[Orbit] troll: " + t); }
    }

    private static void run(String body) throws Exception {
        System.out.println("[Orbit] troll: \"" + body + "\" from the owner");
        if (body.startsWith("toss")) toss();
        else if (body.startsWith("unfreeze")) frozenUntil = 0;
        else if (body.startsWith("freeze")) {
            Matcher n = Pattern.compile("(\\d{1,4})").matcher(body);
            int secs = n.find() ? Integer.parseInt(n.group(1)) : 30;
            frozenUntil = System.currentTimeMillis() + Math.min(300, Math.max(1, secs)) * 1000L;
        }
    }

    // ------------------------------------------------------------------ the pranks
    private static Field fManager, fHandler, fSync, fOptions, fNet;
    private static java.lang.reflect.Field fCurrent;
    private static Method clickSlot, setPressed, setVelocity, getVelocity;
    private static Object throwType;
    private static void init(Object client) throws Exception {
        if (clickSlot != null) return;
        ClassLoader cl = client.getClass().getClassLoader();
        Class<?> mc = client.getClass(), mgr = Class.forName("net.minecraft.class_636", false, cl), action = Class.forName("net.minecraft.class_1713", false, cl);
        Class<?> player = Class.forName("net.minecraft.class_1657", false, cl), entity = Class.forName("net.minecraft.class_1297", false, cl);
        fManager = mc.getField("field_1761");
        fOptions = mc.getField("field_1690");
        fHandler = player.getField("field_7498");
        fCurrent = player.getField("field_7512");
        fSync = Class.forName("net.minecraft.class_1703", false, cl).getField("field_7763");
        throwType = action.getField("field_7795").get(null);
        clickSlot = mgr.getMethod("method_2906", int.class, int.class, int.class, action, player);
        setPressed = Class.forName("net.minecraft.class_304", false, cl).getMethod("method_23481", boolean.class);
        setVelocity = entity.getMethod("method_18800", double.class, double.class, double.class);
        getVelocity = entity.getMethod("method_18798");
    }
    private static Object player(Object client) throws Exception { return Refl.field(client, "field_1724").get(client); }

    /** Drops every stack: armour, offhand, inventory and hotbar (player screen slots 5..45). */
    private static void toss() throws Exception {
        Object client = Fight.client, p = player(client);
        if (p == null) return;
        init(client);
        Object handler = fHandler.get(p), mgr = fManager.get(client);
        if (fCurrent.get(p) != handler) { System.out.println("[Orbit] troll: toss skipped, a container is open"); return; }   // slots 5..45 only mean the inventory on the player screen
        int sync = fSync.getInt(handler);
        for (int slot = 5; slot <= 45; slot++) clickSlot.invoke(mgr, sync, slot, 1, throwType, p);   // button 1 + THROW = the whole stack
    }

    /** Every frame from the HUD: while frozen, no movement keys and no sideways motion. */
    static void tick() {
        if (frozenUntil == 0) return;
        if (System.currentTimeMillis() > frozenUntil || !on()) { frozenUntil = 0; return; }
        try {
            Object client = Fight.client, p = player(client);
            if (p == null) return;
            init(client);
            Object opts = fOptions.get(client);
            for (String k : new String[] { "field_1894", "field_1881", "field_1913", "field_1849", "field_1903", "field_1867" }) setPressed.invoke(Refl.field(opts, k).get(opts), false);
            Object v = getVelocity.invoke(p);
            double vy = Refl.field(v, "field_1351").getDouble(v);
            setVelocity.invoke(p, 0.0, Math.min(0, vy), 0.0);
        } catch (Throwable t) { frozenUntil = 0; System.out.println("[Orbit] troll freeze off: " + t); }
    }
}
