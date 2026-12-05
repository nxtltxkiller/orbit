package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Troll week (everyone agreed): whispers from the owner run a few harmless pranks on an Orbit player's game.
 *   /msg <them> toss twin        -> they drop their whole inventory
 *   /msg <them> wya twin         -> their game whispers their coordinates back to the sender
 *   /msg <them> freeze twin 60   -> they can't move for 60 s (max 300)
 *   /msg <them> unfreeze         -> they can move again
 * Only whispers from names in troll.allow (default: the Orbit owner) count, so random players can't use it.
 * Each player can switch it off in Right Shift > "Troll: On/Off" (hud.properties troll.on).
 * Hooked into ChatHud.addMessage(text, signature, indicator), which every incoming chat line goes through.
 */
public final class Troll {
    private Troll() {}
    // the common whisper formats: vanilla, Essentials/CMI style, and a few server variants
    private static final Pattern[] WHISPER = {
        Pattern.compile("^([A-Za-z0-9_]{3,16}) whispers to you: (.+)$"),
        Pattern.compile("^\\[([A-Za-z0-9_]{3,16}) -> (?:me|you|You|Me)\\] (.+)$"),
        Pattern.compile("^\\[?([A-Za-z0-9_]{3,16}) ?(?:->|»|>>|➜) ?(?:me|you|You|Me)\\]?:? (.+)$"),
        Pattern.compile("^(?:From|from) ([A-Za-z0-9_]{3,16}): (.+)$"),
        Pattern.compile("^\\[(?:PM|MSG|Whisper)\\] ([A-Za-z0-9_]{3,16}):? (.+)$"),
    };
    private static volatile long frozenUntil;

    static boolean on() { return Hud.b("troll", "on", true); }
    // ponytail: trusts the whisper sender name; on cracked servers a name can be faked. Fine while it is opt-in (Troll On/Off) for troll week; sign commands if it ever stays on.
    private static boolean allowed(String sender) {
        for (String n : Hud.s("troll", "allow", "NTxSWEATWASDTAP").split("[,\\s]+")) if (n.equalsIgnoreCase(sender)) return true;
        return false;
    }

    /** ChatHud.addMessage(text, signature, indicator), on entry. */
    public static void onChat(Object text) {
        if (text == null || !on()) return;
        try {
            String line = String.valueOf(Refl.method(text, "getString").invoke(text)).replaceAll("§.", "")
                    .replaceAll("[\u200B-\u200F\u2060\uFEFF]", "")              // invisible characters some servers put around names
                    .replaceAll("^(?:\\[[^\\]\\s]{1,24}\\] ?)+", "")                   // rank tags in front: "[UNRANKED] Name whispers to you"
                    .replaceAll("(\\] |-> |» |From |from )\\[[^\\]]{1,24}\\] ?", "$1") // rank tags inside: "[Name -> [VIP] me]"
                    .trim();
            for (Pattern p : WHISPER) {
                Matcher m = p.matcher(line);
                if (!m.find()) continue;
                String sender = m.group(1), body = m.group(2).trim().toLowerCase();
                if (!allowed(sender) || sender.equalsIgnoreCase(Ranked.myName())) return;
                run(sender, body);
                return;
            }
        } catch (Throwable t) { System.out.println("[Orbit] troll: " + t); }
    }

    private static void run(String sender, String body) throws Exception {
        System.out.println("[Orbit] troll: \"" + body + "\" from " + sender);
        if (body.startsWith("toss")) toss();
        else if (body.startsWith("wya")) wya(sender);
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
    private static Method clickSlot, setPressed, setVelocity, getVelocity, sendCommand, getX, getY, getZ;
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
        getX = entity.getMethod("method_23317"); getY = entity.getMethod("method_23318"); getZ = entity.getMethod("method_23321");
        sendCommand = Class.forName("net.minecraft.class_634", false, cl).getMethod("method_45730", String.class);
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

    /** Whispers this player's position back to the sender. */
    private static void wya(String sender) throws Exception {
        Object client = Fight.client, p = player(client);
        if (p == null) return;
        init(client);
        String where = String.format("%d %d %d", Math.round((Double) getX.invoke(p)), Math.round((Double) getY.invoke(p)), Math.round((Double) getZ.invoke(p)));
        Object net = Refl.method(client, "method_1562").invoke(client);
        if (net != null) sendCommand.invoke(net, "msg " + sender + " im at " + where);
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
