package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Benchmark scenarios for scripts/bench-suite.js. Test only: does nothing unless -Dorbit.bench.scenario is set, and
 * the commands only run in singleplayer (the suite launches a COPY of the world with cheats on, never the real save).
 *   static     stand still (the baseline)
 *   spin       camera turns 9 degrees a tick: frustum culling + chunk visibility churn every frame
 *   travel     teleports 16 blocks forward every second in creative: chunk loading, meshing and upload under load
 *   particles  2000 flame particles a second around you
 *   entities   154 armor stands and 50 minecarts once (repeated entities), then stand still
 *   tnt        120 TNT that never goes off (Fuse 32767, NoGravity) plus 2000 particles a second
 *   items      300 dropped items that can't be picked up or despawn
 *   cosmetics  third-person view of yourself wearing what -Dorbit.pets.force / -Dorbit.capes.force give
 *   combat     camera snapping +-40 degrees every 3 ticks next to 6 armor stands (PvP-like aim churn)
 *   fight      a real fight: you sprint-strafe (W + A/D, jumps for crits) around an armoured husk that fights back,
 *              aim tracks it with jitter, and you hit on ~90% cooldown through attackEntity (Orbit's combat hooks fire,
 *              knockback, sweep/crit/damage particles, hurt tilt); a totem burst every 5 s. Survival with Resistance.
 */
final class Bench {
    private Bench() {}
    static final String SCENARIO = System.getProperty("orbit.bench.scenario", "");
    private static boolean failed;
    private static int ticks;
    private static Field fPlayer;
    private static Method single, net, cmd, getYaw, setYaw;

    // In-run A/B: -Dorbit.bench.toggle=perf.x,perf.y flips these settings (in memory only, never saved)
    // at every Stats window, and each perf line says which state it measured: no launch-to-launch variance in the delta.
    private static final String[] TOGGLE = System.getProperty("orbit.bench.toggle", "").isEmpty() ? new String[0] : System.getProperty("orbit.bench.toggle").split(",");
    private static boolean togOn = true;
    /** Stats.report, at the end of a window: the state that window measured, then flip for the next. */
    static String toggleWindow() {
        if (TOGGLE.length == 0 || !Hud.ready()) return "";
        String was = togOn ? "on" : "off";
        togOn = !togOn;
        for (String k : TOGGLE) {
            if (k.equals("hitboxes")) { if (Fx.hitboxes() != togOn) Fx.toggleHitboxes(); continue; }   // F3+B (starts as the player left it)
            if (k.equals("f1")) { try { Object o = Hud.client().getClass().getField("field_1690").get(Hud.client()); o.getClass().getField("field_1842").setBoolean(o, !togOn); } catch (ReflectiveOperationException e) { System.out.println("[Orbit] bench f1: " + e); } continue; }   // everything 2D and the hand: the most any HUD work could win
            int d = k.indexOf('.'); Hud.put(k.substring(0, d), k.substring(d + 1), togOn);
        }
        return " | toggle " + was;
    }

    /** Fight.tick, every client tick. */
    static void tick(Object mc) {
        if (SCENARIO.isEmpty() || SCENARIO.equals("static") || failed || mc == null) return;
        try {
            if (fPlayer == null) {
                Class<?> c = mc.getClass();
                fPlayer = c.getField("field_1724"); single = c.getMethod("method_1542"); net = c.getMethod("method_1562");
                Class<?> ent = Class.forName("net.minecraft.class_1297", false, c.getClassLoader());
                getYaw = ent.getMethod("method_36454"); setYaw = ent.getMethod("method_36456", float.class);
            }
            Object me = fPlayer.get(mc);
            if (me == null || !(Boolean) single.invoke(mc)) return;
            int t = ticks++;
            if (t < 100) return;   // 5 s for the world to settle
            switch (SCENARIO) {
                case "spin" -> setYaw.invoke(me, (Float) getYaw.invoke(me) + 9f);
                case "travel" -> { if (t == 100) run(mc, "gamemode creative"); if (t % 20 == 0) run(mc, "tp @s ^ ^ ^16"); }
                case "particles" -> { if (t % 20 == 0) run(mc, "particle minecraft:flame ~ ~1 ~ 3 2 3 0.02 2000 force"); }
                case "entities" -> {
                    if (t == 100) for (int i = 0; i < 4; i++) run(mc, "execute positioned ~ ~ ~ run summon armor_stand ~" + (i * 3 - 4) + " ~ ~6 {NoGravity:1b}");
                    if (t > 100 && t <= 150) { run(mc, "summon armor_stand ~" + ((t % 10) - 5) + " ~ ~" + (8 + t % 7) + " {NoGravity:1b}"); run(mc, "summon armor_stand ~" + ((t % 10) - 5) + " ~1 ~" + (8 + t % 7) + " {NoGravity:1b}");
                        run(mc, "summon armor_stand ~" + ((t % 10) - 5) + " ~2 ~" + (8 + t % 5) + " {NoGravity:1b}"); run(mc, "summon minecart ~" + ((t % 10) - 5) + " ~ ~" + (5 + t % 3)); }
                }
                case "tnt" -> {
                    if (t > 100 && t <= 160 ) for (int k = 0; k < 2; k++) run(mc, "summon tnt ~" + ((t + k * 5) % 11 - 5) + " ~" + (k * 2) + " ~" + (6 + (t % 6)) + " {fuse:32767,NoGravity:1b}");
                    if (t % 20 == 0) run(mc, "particle minecraft:flame ~ ~1 ~ 3 2 3 0.02 2000 force");
                }
                case "items" -> { if (t > 100 && t <= 160) for (int k = 0; k < 5; k++) run(mc, "summon item ~" + ((t + k) % 11 - 5) + " ~1 ~" + (5 + k) + " {Item:{id:\"minecraft:diamond_sword\",count:1},PickupDelay:32767,Age:-32768,NoGravity:1b}"); }
                case "cosmetics" -> { if (t == 100) perspective(mc, 1); }
                case "fight" -> fight(mc, me, t);
                case "lobby" -> lobby(mc, me, t);
                case "zoo" -> zoo(mc, t);
                case "combat" -> {
                    if (t == 100) for (int k = 0; k < 6; k++) run(mc, "summon armor_stand ~" + (k - 3) + " ~ ~3 {NoGravity:1b}");
                    if (t % 3 == 0) setYaw.invoke(me, (Float) getYaw.invoke(me) + ((t / 3) % 2 == 0 ? 40f : -40f));
                }
                default -> {}
            }
        } catch (Throwable e) { failed = true; System.out.println("[Orbit] bench scenario off: " + e); }
    }
    // ------------------------------------------------------------------ zoo: one of everything, standing still (time frozen), to compare pictures with and without a drawing change
    private static void zoo(Object mc, int t) throws Exception {
        String air = ",NoAI:1b,Silent:1b,PersistenceRequired:1b,Rotation:[20f,10f]}", full = "equipment:{head:{id:diamond_helmet,components:{enchantment_glint_override:true}},chest:{id:leather_chestplate},legs:{id:chainmail_leggings},feet:{id:golden_boots},mainhand:{id:shield},offhand:{id:trident}}";
        String[] all = { "zombie {IsBaby:1b," + full, "zombie {" + full, "skeleton {equipment:{mainhand:{id:bow}}", "creeper {powered:1b", "enderman {carriedBlockState:{Name:grass_block}", "horse {Tame:1b,equipment:{body:{id:diamond_horse_armor},saddle:{id:saddle}}", "villager {VillagerData:{profession:librarian,level:4,type:snow}",
            "iron_golem {Health:30f", "spider {a:1b", "sheep {Color:3b", "wolf {CollarColor:5b,equipment:{body:{id:wolf_armor}}", "slime {Size:2", "allay {equipment:{mainhand:{id:diamond_sword}}", "chicken {Age:-9000", "warden {a:1b", "pig {equipment:{saddle:{id:saddle}}", "phantom {size:1", "blaze {a:1b", "guardian {a:1b", "bee {a:1b", "llama {Variant:2",
            "piglin {" + full, "drowned {" + full, "stray {" + full, "vex {a:1b", "witch {a:1b", "zombie {attributes:[{id:scale,base:2.5}]," + full, "zombie {active_effects:[{id:invisibility,duration:9999}]," + full, "zombie {Glowing:1b," + full, "cat {a:1b", "fox {a:1b", "goat {a:1b", "parrot {a:1b", "squid {a:1b", "strider {a:1b", "camel {a:1b" };
        if (t == 100) for (String s : new String[] { "difficulty normal", "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set noon", "gamemode creative", "kill @e[type=!player]", "tp @s ~ ~2 ~ 180 12", "fill ~-14 ~-2 ~-22 ~14 ~8 ~-2 air", "fill ~-14 ~-3 ~-22 ~14 ~-3 ~-2 smooth_stone" }) run(mc, s);
        int k = t - 105;
        if (k >= 0 && k < all.length) { String m = all[k]; int i = m.indexOf(' '); run(mc, "summon " + m.substring(0, i) + " ~" + ((k % 9) * 3 - 12) + " ~-2 ~" + (-5 - k / 9 * 4) + " " + m.substring(i + 1) + air); }
        String[] more = { "summon armor_stand ~-13 ~-2 ~-4 {ShowArms:1b,Pose:{LeftArm:[-90f,20f,0f],Head:[20f,30f,0f]}," + full + "}", "setblock ~-10 ~-2 ~-3 chest", "setblock ~-8 ~-2 ~-3 red_banner", "setblock ~-6 ~-2 ~-3 decorated_pot", "setblock ~6 ~-2 ~-3 blue_bed", "setblock ~8 ~-2 ~-3 purple_shulker_box", "setblock ~10 ~-2 ~-3 player_head", "summon item ~3 ~-1 ~-3 {Item:{id:diamond_sword,components:{enchantment_glint_override:true}},NoGravity:1b,PickupDelay:32767}", "summon item ~4 ~-1 ~-3 {Item:{id:light_blue_stained_glass},NoGravity:1b,PickupDelay:32767}",
            "summon item_display ~5 ~-1 ~-3 {item:{id:potion}}", "summon text_display ~0 ~2 ~-6 {text:'Orbit',billboard:'center'}", "playerspawn Notch at ~-3 ~-2 ~-3 facing 0 0 in survival", "playerspawn jeb_ at ~-1 ~-2 ~-3 facing 30 0 in survival", "playerspawn Lobby4 at ~1 ~-2 ~-3 facing -30 0 in survival" };
        if (k >= 40 && k < 40 + more.length) run(mc, more[k - 40]);
        if (k == 70) for (String s : new String[] { "effect give jeb_ invisibility infinite 0 true", "effect give Lobby4 glowing infinite 0 true", "item replace entity Notch armor.chest with elytra", "item replace entity jeb_ armor.head with netherite_helmet[enchantment_glint_override=true]", "item replace entity Lobby4 weapon.mainhand with crossbow" }) run(mc, s);
        if (k == 90) run(mc, "tick freeze");
    }
    // ------------------------------------------------------------------ lobby: a crowd of HeroBot players in front of you, half of them in enchanted armour
    private static final int CROWD = Integer.getInteger("orbit.bench.players", 60);
    private static void lobby(Object mc, Object me, int t) throws Exception {
        if (t == 100) for (String s : new String[] { "difficulty peaceful", "gamerule doDaylightCycle false", "time set noon", "gamemode creative", "kill @e[type=!player]", "tp @s ~ ~ ~ 180 8" }) run(mc, s);
        int k = t - 105;
        if (k < 0) return;
        String[] real = { "Notch", "jeb_", "Dinnerbone", "Grumm" };   // real skins; the others are in usercache.json (OrbitBuild/vk/crowd.py), or each name would be looked up online first
        if (k < CROWD) run(mc, "playerspawn " + (k < real.length ? real[k] : "Lobby" + k) + " at ~" + ((k % 12) * 2 - 11) + " ~ ~" + (-4 - (k / 12) * 3) + " facing " + (k * 37 % 360 - 180) + " 0 in survival");
        int a = k - 40;
        if (a >= 0 && a < CROWD && a % 2 == 0) {
            String n = a < real.length ? real[a] : "Lobby" + a, m = a % 4 == 0 ? "diamond" : "netherite", e = "[enchantment_glint_override=true]";
            for (String s : new String[] { "armor.head with " + m + "_helmet", "armor.chest with " + m + "_chestplate", "armor.legs with " + m + "_leggings", "armor.feet with " + m + "_boots", "weapon.mainhand with " + m + "_sword" }) run(mc, "item replace entity " + n + " " + s + e);
        }
        int w = k - 70;   // everyone runs in circles, jumps, swings; one in six sneaks
        if (w >= 0 && w < CROWD) {
            String n = w < real.length ? real[w] : "Lobby" + w;
            for (String c : new String[] { "move forward", w % 6 == 5 ? "sneak" : "sprint", w % 3 == 0 ? "jump continuous" : "swing interval " + (8 + w % 7), "autojump true" }) run(mc, "player " + n + " " + c);
        }
        if (k > 75 && k % 2 == 0) run(mc, "execute as @a[gamemode=survival] at @s run rotate @s ~" + 13 + " 0");
        if (k > 40 + CROWD && k % 10 == 0) { String n = "Lobby" + (4 + (k / 10) % Math.max(1, CROWD - 4)); run(mc, "damage " + n + " 0.1"); }
    }
    // ------------------------------------------------------------------ fight
    private static Method attack, swing, cooldown, setPressed, setPitch, entities, sqDist, getX, getY, getZ, eyeY, alive;
    private static Field fIm, fWorld; private static Object[] keys; private static Object mainHand;
    private static Class<?> living, player;
    private static Object foe; private static double[] home;
    private static void fight(Object mc, Object me, int t) throws Exception {
        if (attack == null) {
            Class<?> c = mc.getClass(); ClassLoader cl = c.getClassLoader();
            Class<?> ent = cl(cl, "class_1297"); living = cl(cl, "class_1309"); player = cl(cl, "class_1657");
            fIm = c.getField("field_1761"); fWorld = c.getField("field_1687");
            attack = cl(cl, "class_636").getMethod("method_2918", player, ent);
            Class<?> hand = cl(cl, "class_1268"); mainHand = hand.getEnumConstants()[0];
            swing = living.getMethod("method_6104", hand); cooldown = player.getMethod("method_7261", float.class);
            setPitch = ent.getMethod("method_36457", float.class); sqDist = ent.getMethod("method_5858", ent);
            getX = ent.getMethod("method_23317"); getY = ent.getMethod("method_23318"); getZ = ent.getMethod("method_23321"); eyeY = ent.getMethod("method_23320"); alive = ent.getMethod("method_5805");
            entities = cl(cl, "class_638").getMethod("method_18112");
            setPressed = cl(cl, "class_304").getMethod("method_23481", boolean.class);
            Object opts = c.getField("field_1690").get(mc);
            String[] f = { "field_1894", "field_1913", "field_1849", "field_1903", "field_1867" };   // W A D jump sprint
            keys = new Object[f.length];
            for (int i = 0; i < f.length; i++) keys[i] = opts.getClass().getField(f[i]).get(opts);
        }
        if (t == 100) {
            for (String s : new String[] { "difficulty normal", "gamerule doMobSpawning false", "kill @e[type=!player]", "gamerule doDaylightCycle false", "time set noon", "gamemode survival",
                    "effect give @s resistance infinite 4 true", "effect give @s saturation infinite 0 true", "effect give @s regeneration infinite 3 true",
                    "item replace entity @s weapon.mainhand with diamond_sword", "item replace entity @s armor.chest with diamond_chestplate" }) run(mc, s);
        }
        if (t < 105) return;
        if (t == 105) home = new double[] { (Double) getX.invoke(me), (Double) getY.invoke(me), (Double) getZ.invoke(me) };
        // same spot and view every run: the fight drifting into other terrain made runs bimodal (~2000 vs ~2350 fps)
        if (t % 60 == 0 && foe != null && !player.isInstance(foe)) {
            run(mc, "tp @s " + home[0] + " " + home[1] + " " + home[2] + " 180 0");
            run(mc, "tp @e[type=husk] " + home[0] + " " + home[1] + " " + (home[2] - 3));
        }
        if (foe == null || !(Boolean) alive.invoke(foe) || (Double) sqDist.invoke(foe, me) > 400) {
            // another player (a HeroBot like the Theobald world's) is the best opponent; else an armoured husk
            foe = null;
            Object w = fWorld.get(mc);
            double best = 1e9; boolean bot = false;
            if (w != null) for (Object e : (Iterable<?>) entities.invoke(w)) {
                if (e == me || !living.isInstance(e) || !(Boolean) alive.invoke(e)) continue;
                boolean p = player.isInstance(e);
                double d = (Double) sqDist.invoke(e, me);
                if (p && !bot || p == bot && d < best) { best = d; foe = e; bot = p; }
            }
            if (foe != null && best > 64) { run(mc, "tp @s " + (Double) getX.invoke(foe) + " " + (Double) getY.invoke(foe) + " " + ((Double) getZ.invoke(foe) + 3)); }
            if (foe == null && t % 20 == 0) {   // (re)summon 3 blocks ahead
                run(mc, "kill @e[type=husk]");
                run(mc, "summon husk " + home[0] + " " + home[1] + " " + (home[2] - 3) + " {PersistenceRequired:1b,CanPickUpLoot:0b,Health:2048f,attributes:[{id:\"minecraft:max_health\",base:2048}],"
                        + "equipment:{head:{id:\"minecraft:diamond_helmet\",count:1},chest:{id:\"minecraft:diamond_chestplate\",count:1},mainhand:{id:\"minecraft:iron_sword\",count:1}}}");
            }
            if (foe != null && t < 400) System.out.println("[Orbit] bench fight vs " + foe.getClass().getSimpleName() + (bot ? " (player)" : ""));
            for (Object k : keys) setPressed.invoke(k, false);
            return;
        }
        // aim at the chest with a little jitter (PvP aim churn), sprint-strafe around it, jump now and then for crits
        double dx = (Double) getX.invoke(foe) - (Double) getX.invoke(me), dz = (Double) getZ.invoke(foe) - (Double) getZ.invoke(me);
        double dy = (Double) getY.invoke(foe) + 1.2 - (Double) eyeY.invoke(me), h = Math.sqrt(dx * dx + dz * dz);
        float jit = (float) Math.sin(t * 1.7) * 3f;
        setYaw.invoke(me, (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f + jit);
        setPitch.invoke(me, (float) -Math.toDegrees(Math.atan2(dy, h)) + jit * 0.4f);
        boolean left = (t / 30) % 2 == 0;
        setPressed.invoke(keys[0], h > 1.6);
        setPressed.invoke(keys[1], left); setPressed.invoke(keys[2], !left);
        setPressed.invoke(keys[3], t % 25 < 2);
        setPressed.invoke(keys[4], true);
        if (h < 3.2 && (Float) cooldown.invoke(me, 0f) >= 0.9f) {
            attack.invoke(fIm.get(mc), me, foe);
            swing.invoke(me, mainHand);
        }
        if (t % 100 == 0) run(mc, "particle minecraft:totem_of_undying ~ ~1 ~ 0.6 1 0.6 0.5 120 force");
    }
    private static Class<?> cl(ClassLoader cl, String n) throws ClassNotFoundException { return Class.forName("net.minecraft." + n, false, cl); }
    private static void perspective(Object mc, int ordinal) throws Exception {
        Object opts = mc.getClass().getField("field_1690").get(mc);
        java.lang.reflect.Method set = null;
        for (java.lang.reflect.Method m : opts.getClass().getMethods()) if (m.getName().equals("method_31043")) set = m;
        Object[] all = set.getParameterTypes()[0].getEnumConstants();
        set.invoke(opts, all[ordinal]);   // Perspective: FIRST_PERSON, THIRD_PERSON_BACK, THIRD_PERSON_FRONT
    }
    private static void run(Object mc, String command) throws Exception {
        Object h = net.invoke(mc);
        if (h == null) return;
        if (cmd == null) cmd = h.getClass().getMethod("method_45730", String.class);
        cmd.invoke(h, command);
    }
}
