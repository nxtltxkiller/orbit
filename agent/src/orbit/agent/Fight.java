package orbit.agent;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * Fight recorder for Orbit's coach (and later its PvP AI). Every client tick of a fight it logs your
 * state, inputs and aim, and your opponent's, to fights/<time>-<opponent>.jsonl in the game folder.
 * A fight starts when you hit, or are hurt near, another player within 6 blocks, and ends after 5 s
 * without either, when someone dies, or when the opponent is gone. It only reads what your own
 * client already shows. config/orbit/coach.properties "record=false" turns it off.
 *
 * Hooks (StutterAgent): tick() at the end of MinecraftClient.tick, attack() at the start of
 * ClientPlayerInteractionManager.attackEntity, clicked() from Hud.click.
 */
public final class Fight {
    private Fight() {}

    static boolean ready, failed;
    static Object client, options;
    static Field fPlayer, fWorld, fPlayers, fCrosshair, fHurt, vx, vy, vz;
    static Field[] keys;
    static Method getX, getY, getZ, getVel, getYaw, getPitch, onGround, sprinting, height, eyeY, alive,
            health, absorption, blocking, usingItem, mainHand, getItem, cooldown, profile, isPressed, hitEntity,
            singleplayer, serverEntry, maxHealth, spectator, removed, uuidOf;
    static Field serverAddress;
    static Class<?> entityHit, playerClass, livingClass;
    // Tests only: -Dorbit.fight.anyEntity=true records fights against mobs too (no second player needed).
    private static final boolean ANY = Boolean.getBoolean("orbit.fight.anyEntity");

    private static void init(Object c) throws Exception {
        ClassLoader cl = c.getClass().getClassLoader();
        Class<?> mc = cls(cl, "class_310"), entity = cls(cl, "class_1297"), living = cls(cl, "class_1309");
        playerClass = cls(cl, "class_1657");
        livingClass = living;
        client = c;
        fPlayer = mc.getField("field_1724"); fWorld = mc.getField("field_1687"); fCrosshair = mc.getField("field_1765");
        options = mc.getField("field_1690").get(c);
        singleplayer = mc.getMethod("method_1542"); serverEntry = mc.getMethod("method_1558");
        serverAddress = cls(cl, "class_642").getField("field_3761");
        fPlayers = cls(cl, "class_638").getDeclaredField("field_18226");
        fPlayers.setAccessible(true);
        getX = entity.getMethod("method_23317"); getY = entity.getMethod("method_23318"); getZ = entity.getMethod("method_23321");
        getVel = entity.getMethod("method_18798"); getYaw = entity.getMethod("method_36454"); getPitch = entity.getMethod("method_36455");
        onGround = entity.getMethod("method_24828"); sprinting = entity.getMethod("method_5624");
        height = entity.getMethod("method_17682"); eyeY = entity.getMethod("method_23320"); alive = entity.getMethod("method_5805");
        fHurt = living.getField("field_6235");
        health = living.getMethod("method_6032"); absorption = living.getMethod("method_6067"); maxHealth = living.getMethod("method_6063");
        removed = entity.getMethod("method_31481"); spectator = entity.getMethod("method_7325"); uuidOf = entity.getMethod("method_5667");
        blocking = living.getMethod("method_6039"); usingItem = living.getMethod("method_6115"); mainHand = living.getMethod("method_6047");
        getItem = cls(cl, "class_1799").getMethod("method_7909");
        cooldown = playerClass.getMethod("method_7261", float.class); profile = playerClass.getMethod("method_7334");
        Class<?> opts = cls(cl, "class_315"), kb = cls(cl, "class_304");
        String[] f = {"field_1894", "field_1913", "field_1881", "field_1849", "field_1903", "field_1832", "field_1867"};   // W A S D jump sneak sprint
        keys = new Field[f.length];
        for (int i = 0; i < f.length; i++) keys[i] = opts.getField(f[i]);
        isPressed = kb.getMethod("method_1434");
        entityHit = cls(cl, "class_3966"); hitEntity = entityHit.getMethod("method_17782");
        Class<?> vec = cls(cl, "class_243"); vx = vec.getField("field_1352"); vy = vec.getField("field_1351"); vz = vec.getField("field_1350");
        ready = true;
        System.out.println("[Orbit] fight recorder ready");
    }

    private static Class<?> cls(ClassLoader cl, String n) throws ClassNotFoundException { return Class.forName("net.minecraft." + n, false, cl); }

    // ------------------------------------------------------------------ events
    private static volatile int leftClicks, rightClicks;
    private static Object attacked;          // the entity attacked this tick (attackEntity)
    private static float attackCooldown = -1;

    /** Mouse presses, from Hud.click: 0 = left, 1 = right. */
    static void clicked(int button) { if (button == 0) leftClicks++; else if (button == 1) rightClicks++; }

    /** ClientPlayerInteractionManager.attackEntity(player, target), before the cooldown resets. */
    public static void attack(Object player, Object target) {
        Director.combat();
        Fx.attack(player, target);   // Particle Changer
        if (failed || player == null || target == null) return;
        try {
            if (!ready) return;
            attacked = target;
            attackCooldown = (Float) cooldown.invoke(player, 0f);
            // estimated armour wear for the Opponent Armor HUD: a full hit ~3 durability per piece, a weak one ~1
            synchronized (armorWear) { armorWear.merge(target, attackCooldown >= 0.9f ? 3 : 1, Integer::sum); }
            boolean ground = (Boolean) onGround.invoke(player), sprint = (Boolean) sprinting.invoke(player);
            double vyNow = vy.getDouble(getVel.invoke(player));
            String type;
            if (attackCooldown < 0.9f) type = "WEAK";
            else if (!ground && vyNow < 0 && !sprint) type = "CRIT";
            else if (sprint) type = "SPRINT";
            else if (ground && String.valueOf(getItem.invoke(mainHand.invoke(player))).contains("sword")) type = "SWEEP";
            else type = "HIT";
            lastHitType = type; lastHitAt = System.currentTimeMillis();
            // an axe hit on a raised shield disables it for 5 s (Combat Timers shows the countdown)
            try { if (String.valueOf(getItem.invoke(mainHand.invoke(player))).endsWith("_axe") && (Boolean) Refl.method(target, "method_6039").invoke(target)) { shieldBrokeAt = lastHitAt; shieldBreaks++; } } catch (Throwable ignored) {}
            // reach the way the game measures it: from your eyes to the nearest point of their hitbox (not its centre)
            double hw = (Float) Refl.method(target, "method_17681").invoke(target) / 2, ex = num(getX, player), ey = (Double) eyeY.invoke(player), ez = num(getZ, player);
            double tx = num(getX, target), ty = num(getY, target), tz = num(getZ, target), th = (Float) height.invoke(target);
            double nx = Math.max(tx - hw, Math.min(ex, tx + hw)), ny = Math.max(ty, Math.min(ey, ty + th)), nz = Math.max(tz - hw, Math.min(ez, tz + hw));
            lastReach = Math.sqrt((nx - ex) * (nx - ex) + (ny - ey) * (ny - ey) + (nz - ez) * (nz - ez));
            combo++;
            bestCombo = Math.max(bestCombo, combo);
            if (combo % 3 == 0) Pets.comboFlash();   // every 3-hit combo: the dragon aura's orange screen
        } catch (Throwable t) { off(t); }
    }

    // ------------------------------------------------------------------ HUD feedback (Hit Type, Jump Resets)
    static volatile String lastHitType = ""; static volatile long lastHitAt;
    // for the Combo, Reach, Session K/D and Win Streak modules
    static volatile int combo, kills, deaths, streak, bestStreak;
    static volatile double lastReach;
    /** Last jump-reset result: 0 = perfect, -1 = 1 tick early, 1 = 1 tick late, 9 = missed. */
    static volatile int jrResult = 9; static volatile long jrAt; static volatile int jrMade, jrChances;
    private static boolean jumpWasDown, groundBefore = true;
    private static long jumpTick = -100, hurtTick = -100;
    private static boolean pending;

    /** A real jump reset: on the ground when the hit lands, and the jump starts within one tick of it. */
    private static void jumpResetTick(Object me, boolean gotHit) throws Exception {
        boolean jumpDown = (Boolean) isPressed.invoke(keys[4].get(options));
        boolean ground = (Boolean) onGround.invoke(me);
        if (jumpDown && !jumpWasDown && groundBefore) jumpTick = tick;
        jumpWasDown = jumpDown;
        if (gotHit && groundBefore) { hurtTick = tick; pending = true; }
        if (pending && tick - hurtTick >= 1) {
            long d = jumpTick - hurtTick;
            jrChances++;
            if (d >= -1 && d <= 1) { jrMade++; jrResult = (int) d; } else jrResult = 9;
            jrAt = System.currentTimeMillis();
            pending = false;
        }
        groundBefore = ground;
    }

    /** Estimated durability your hits have taken from each player's armour pieces (Opponent Armor HUD). */
    static final java.util.WeakHashMap<Object, Integer> armorWear = new java.util.WeakHashMap<>();
    static int wearOn(Object e) { synchronized (armorWear) { return armorWear.getOrDefault(e, 0); } }
    static Object currentOpponent() { return opponent; }
    static volatile long shieldBrokeAt;   // when your axe last disabled a shield
    // Post-fight card (shown ~8 s after a won/lost round) and death recap (while you are dead): lines for the HUD.
    static volatile String[] card; static volatile long cardAt;
    static volatile String[] recap; static volatile long recapAt;   // shown 10 s from the death (instant-respawn servers too)
    private static int shieldBreaks, bestCombo;

    // Totem pops per entity id (status 35 = pop, 3 = death), so the Target HUD can show how many your opponent burned.
    private static final java.util.Map<Integer, Integer> pops = new java.util.concurrent.ConcurrentHashMap<>();
    private static Method stOf, entId; private static Field stId;
    static void status(Object packet) {
        try {
            if (entId == null) { if (playerClass == null) return; stOf = Refl.method(packet, "method_11470"); stId = packet.getClass().getDeclaredField("field_12175"); stId.setAccessible(true); entId = playerClass.getMethod("method_5628"); }
            byte st = (Byte) stOf.invoke(packet);
            if (st == 35) pops.merge(stId.getInt(packet), 1, Integer::sum);
            else if (st == 3) pops.remove(stId.getInt(packet));
        } catch (Throwable ignored) {}
    }
    static int pops(Object e) { try { return e == null ? 0 : pops.getOrDefault((Integer) entId.invoke(e), 0); } catch (Throwable t) { return 0; } }

    // ------------------------------------------------------------------ recording
    private static Object opponent;
    private static StringBuilder buf;
    private static long tick, lastCombat, startedAt, startTick;
    private static int lastHurt;
    private static String oppName;

    /** End of MinecraftClient.tick. */
    public static void tick(Object c) {
        Stats.ticked = true;
        Fx.tick();   // weather, TNT countdown, auto-gg, screenshot copy
        Director.tick(c);
        Bench.tick(c);
        if (failed || c == null) return;
        try {
            if (!ready) init(c);
            Object me = fPlayer.get(client), world = fWorld.get(client);
            if (world == null) { Minimap.left(); pops.clear(); }   // saves the explored map; entity ids start over on the next server
            else Hud.tick();
            if (me == null || world == null) { if (opponent != null) finish("left", null); resetEvents(); return; }
            tick++;
            Ranked.tick((java.util.UUID) uuidOf.invoke(me), name(me));
            boolean aliveNow = (Boolean) alive.invoke(me);
            if (wasAlive && !aliveNow) { Waypoints.death(me); deaths++; streak = 0; combo = 0; recap = Hud.recap(me, opponent); recapAt = System.currentTimeMillis(); }   // any death: a Death waypoint where it happened
            wasAlive = aliveNow;
            Ai.tick(me, world);
            Grinder.tick(me, world);
            int hurt = fHurt.getInt(me);
            boolean gotHit = hurt > lastHurt && hurt > 0;
            if (gotHit) { combo = 0; Director.combat(); }
            jumpResetTick(me, gotHit);
            lastHurt = hurt;
            Object hitThisTick = attacked;
            float cdAtHit = attackCooldown;

            // Who are we fighting? The player we just hit, or the nearest player when we get hurt.
            Object foe = null;
            if (hitThisTick != null && (ANY ? livingClass : playerClass).isInstance(hitThisTick)) foe = hitThisTick;
            else if (gotHit) foe = ANY ? nearestLiving(world, me, 6) : nearestPlayer(world, me, 6);
            if (foe != null) {
                if (opponent == null) start(me, foe);
                else if (foe != opponent) { finish("switched", me); start(me, foe); }
                lastCombat = tick;
            }
            if (opponent != null) {
                // dead, or turned spectator (how many duel servers end a round)
                boolean meAlive = (Boolean) alive.invoke(me) && !(Boolean) spectator.invoke(me);
                boolean foeAlive = (Boolean) alive.invoke(opponent) && !(Boolean) spectator.invoke(opponent);
                if (hitThisTick == opponent) hitsLanded++;
                if (gotHit) hitsTaken++;
                float myHp = (Float) health.invoke(me), myMax = Math.max(1f, (Float) maxHealth.invoke(me));
                float myBefore = myHpBefore == Float.MAX_VALUE ? myHp : myHpBefore;
                if (myHp < myBefore) taken += myBefore - myHp;   // damage traded, for Ranked's skill read
                myHpBefore = myHp;
                float hp = (Float) health.invoke(opponent), max = Math.max(1f, (Float) maxHealth.invoke(opponent));
                float oppBefore = oppHpBefore == Float.MAX_VALUE ? hp : oppHpBefore;
                if (hp < oppBefore) dealt += oppBefore - hp;
                oppHpBefore = hp;
                if (buf != null) line(me, hitThisTick == opponent ? cdAtHit : -1, gotHit);
                if ((tick - startTick) % 20 == 0) samplePing();
                // Servers end rounds in different ways. A death or spectator mode is clear. Others heal you both to full in one
                // tick, or teleport the loser away: then whoever had less health just before it lost the round (if the gap is clear).
                double mx = num(getX, me), mz = num(getZ, me);
                boolean moved = !Double.isNaN(lastX) && Math.hypot(mx - lastX, mz - lastZ) > 3;   // teleported this tick (a potion never does)
                lastX = mx; lastZ = mz;
                boolean healed = moved && ((oppBefore <= max * 0.6f && hp >= max - 0.01f) || (myBefore <= myMax * 0.6f && myHp >= myMax - 0.01f));
                boolean jumped = dist(me, opponent) > 24;
                float gap = myBefore / myMax - oppBefore / max;
                // "Not alive" is also true when the server just takes the opponent away, the way many duel servers end a round, whoever
                // won: 17 HP against 3 and gone was saved as a win (2026-12-20). Then the health decides, like any other round end.
                boolean gone = !foeAlive && hp > 0 && (Boolean) removed.invoke(opponent);
                if (!meAlive) finish("lost", me);
                else if (!foeAlive && !gone) finish("won", me);
                else if (gone && gap <= -0.2f && "mace".equals(kit) && tick - lastCombat < 10) finish("ended", me);   // one mace hit can kill from full health: can't tell
                else if ((healed || jumped || gone) && Math.abs(gap) >= 0.2f) finish(gap > 0 ? "won" : "lost", me);   // armour estimate resets in finish
                else if (healed && !gone) synchronized (armorWear) { armorWear.remove(opponent); }   // a new round, too close to call
                else if (gone || tick - lastCombat > 100 || jumped) finish("ended", me);
            }
            resetEvents();
        } catch (Throwable t) {
            off(t);
        }
    }

    private static void resetEvents() { leftClicks = 0; rightClicks = 0; attacked = null; attackCooldown = -1; }

    private static double lastX = Double.NaN, lastZ = Double.NaN;
    private static boolean wasAlive = true;
    static volatile String kit = "other";
    private static int hitsLanded, hitsTaken;
    private static float oppHpBefore = Float.MAX_VALUE, myHpBefore = Float.MAX_VALUE, dealt, taken;

    private static void start(Object me, Object foe) throws Exception {
        opponent = foe;
        oppName = name(foe);
        startedAt = System.currentTimeMillis();
        startTick = tick;
        hitsLanded = 0; hitsTaken = 0; dealt = 0; taken = 0; lastX = Double.NaN; bestCombo = combo; shieldBreaks = System.currentTimeMillis() - shieldBrokeAt < 200 ? 1 : 0;   // the opening hit came before start()
        kit = Kits.detect(me);   // which kit this fight is (Ranked keeps a tier per kit)
        pingN = 0; pingSum = 0; jitSum = 0; pingLast = -1; pingMax = 0; myId = (java.util.UUID) uuidOf.invoke(me);
        Exp.fightStart();   // frame times for this fight
        oppHpBefore = Float.MAX_VALUE; myHpBefore = Float.MAX_VALUE;
        if (!recording()) return;   // still tracked for Ranked and the armour HUD, just not written to fights/
        String where = (Boolean) singleplayer.invoke(client) ? "singleplayer" : server();
        buf = new StringBuilder(64 * 1024);
        buf.append("{\"v\":1,\"me\":").append(q(name(me))).append(",\"opp\":").append(q(oppName))
           .append(",\"where\":").append(q(where)).append(",\"start\":").append(startedAt).append("}\n");
    }

    // ping during the fight: the server's own latency figure for you, once a second (it refreshes every few seconds)
    private static int pingN, pingLast, pingMax; private static long pingSum, jitSum; private static java.util.UUID myId;
    private static void samplePing() {
        int p = myId == null ? -1 : Hud.pingOf(myId);
        if (p <= 0) return;   // singleplayer / not in the tab list
        if (pingLast > 0) jitSum += Math.abs(p - pingLast);
        pingN++; pingSum += p; pingLast = p; pingMax = Math.max(pingMax, p);
    }
    /** {ping avg, jitter, ping max, fps avg, 1% low, hitches}; -1 = not known. */
    private static int[] roundPerf() {
        int[] f = Exp.fightEnd();
        return new int[] { pingN > 0 ? (int) (pingSum / pingN) : -1, pingN > 1 ? (int) Math.round(jitSum / (double) (pingN - 1)) : -1, pingN > 0 ? pingMax : -1,
                f == null ? -1 : f[0], f == null ? -1 : f[1], f == null ? -1 : f[2] };
    }

    private static void finish(String result, Object me) {
        int oppPops = pops(opponent);
        int[] perf = roundPerf();
        pops.clear();   // a new round starts with full totems
        StringBuilder out = buf;
        Object opp = opponent;
        buf = null; opponent = null;
        Object victimId = null;
        try { if ("won".equals(result) && opp != null && playerClass.isInstance(opp)) victimId = uuidOf.invoke(opp); } catch (Throwable ignored) {}
        double[] vPos = null; try { if ("won".equals(result) && opp != null) vPos = new double[] { num(getX, opp), num(getY, opp), num(getZ, opp) }; } catch (Throwable ignored) {}
        if ("won".equals(result)) { kills++; Clip.auto("win vs " + oppName); Pets.killed(victimId, vPos); streak++; bestStreak = Math.max(bestStreak, streak); } else if ("lost".equals(result)) streak = 0;
        if (("won".equals(result) || "lost".equals(result)) && opp != null && me != null) {
            synchronized (armorWear) { armorWear.remove(opp); }   // the round is over: the next one starts on fresh armour
            int secs = (int) ((System.currentTimeMillis() - startedAt) / 1000);
            card = new String[] {
                ("won".equals(result) ? "WON" : "LOST") + " vs " + oppName + "  \u00B7  " + Kits.name(kit) + "  \u00B7  " + secs / 60 + ":" + String.format("%02d", secs % 60),
                String.format("Hits %d / %d  \u00B7  Best combo %d  \u00B7  Damage %.0f / %.0f", hitsLanded, hitsTaken, bestCombo, dealt / 2, taken / 2),
                "Shield breaks " + shieldBreaks + "  \u00B7  Their pops " + oppPops };   // Ranked adds the SR change when it has looked the opponent up
            cardAt = System.currentTimeMillis();
            try {
                Object winner = "won".equals(result) ? me : opp;
                float hpLeft = (Float) health.invoke(winner) / Math.max(1f, (Float) maxHealth.invoke(winner));
                java.util.UUID oppId = playerClass.isInstance(opp) ? (java.util.UUID) uuidOf.invoke(opp) : null;
                Ranked.result("won".equals(result), playerClass.isInstance(opp) ? oppName : null, oppId, hpLeft,
                        (System.currentTimeMillis() - startedAt) / 1000.0, hitsLanded, hitsTaken, dealt, taken, server(), (Boolean) singleplayer.invoke(client), kit, perf);
            } catch (Throwable t) { System.out.println("[Orbit] ranked result skipped: " + t); }
            combo = 0;   // the next round counts from zero
        }
        if (out == null) return;
        out.append("{\"end\":").append(System.currentTimeMillis()).append(",\"result\":").append(q(result))
           .append(",\"ping\":").append(perf[0]).append(",\"jitter\":").append(perf[1]).append(",\"pingMax\":").append(perf[2])
           .append(",\"fps\":").append(perf[3]).append(",\"low1\":").append(perf[4]).append(",\"hitches\":").append(perf[5]).append("}\n");
        String file = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + "-" + oppName.replaceAll("[^A-Za-z0-9_]", "") + ".jsonl";
        Thread w = new Thread(() -> {
            try {
                Path dir = Path.of("fights");
                Files.createDirectories(dir);
                Files.writeString(dir.resolve(file), out, StandardCharsets.UTF_8);
            } catch (Exception e) {
                System.out.println("[Orbit] fight not saved: " + e);
            }
        }, "Orbit fight writer");
        w.setDaemon(true);
        w.start();
    }

    // One JSON line per tick: me (state + inputs), the opponent, and where my aim points.
    private static void line(Object me, float cdAtHit, boolean gotHit) throws Exception {
        StringBuilder b = buf;
        b.append("{\"t\":").append(tick - startTick).append(',');
        entity(b, me);
        int k = 0;
        for (int i = 0; i < keys.length; i++) if ((Boolean) isPressed.invoke(keys[i].get(options))) k |= 1 << i;
        b.append(",\"k\":").append(k).append(",\"lc\":").append(leftClicks).append(",\"rc\":").append(rightClicks)
         .append(",\"cd\":").append(r2((Float) cooldown.invoke(me, 0f)));
        if (cdAtHit >= 0) b.append(",\"atk\":").append(r2(cdAtHit));
        if (gotHit) b.append(",\"hurt\":1");
        b.append(",\"o\":{");
        entity(b, opponent);
        b.append('}');
        // Aim: degrees between where I look and the centre of the opponent's body; on = crosshair on them.
        double dx = num(getX, opponent) - num(getX, me), dz = num(getZ, opponent) - num(getZ, me);
        double dy = (num(getY, opponent) + (Float) height.invoke(opponent) * 0.5) - (Double) eyeY.invoke(me);
        double yaw = Math.toRadians((Float) getYaw.invoke(me)), pitch = Math.toRadians((Float) getPitch.invoke(me));
        double lx = -Math.sin(yaw) * Math.cos(pitch), ly = -Math.sin(pitch), lz = Math.cos(yaw) * Math.cos(pitch);
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double dot = len == 0 ? 1 : (lx * dx + ly * dy + lz * dz) / len;
        Object hr = fCrosshair.get(client);
        boolean on = hr != null && entityHit.isInstance(hr) && hitEntity.invoke(hr) == opponent;
        b.append(",\"ae\":").append(r2(Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot))))))
         .append(",\"d\":").append(r2(len)).append(",\"on\":").append(on ? 1 : 0).append("}\n");
    }


    private static void entity(StringBuilder b, Object e) throws Exception {
        Object v = getVel.invoke(e);
        Object held = mainHand.invoke(e);
        b.append("\"x\":").append(r3(num(getX, e))).append(",\"y\":").append(r3(num(getY, e))).append(",\"z\":").append(r3(num(getZ, e)))
         .append(",\"vx\":").append(r3(vx.getDouble(v))).append(",\"vy\":").append(r3(vy.getDouble(v))).append(",\"vz\":").append(r3(vz.getDouble(v)))
         .append(",\"yaw\":").append(r2((Float) getYaw.invoke(e))).append(",\"pitch\":").append(r2((Float) getPitch.invoke(e)))
         .append(",\"g\":").append((Boolean) onGround.invoke(e) ? 1 : 0).append(",\"sp\":").append((Boolean) sprinting.invoke(e) ? 1 : 0)
         .append(",\"hp\":").append(r2((Float) health.invoke(e) + (Float) absorption.invoke(e))).append(",\"hu\":").append(fHurt.getInt(e))
         .append(",\"bl\":").append((Boolean) blocking.invoke(e) ? 1 : 0).append(",\"use\":").append((Boolean) usingItem.invoke(e) ? 1 : 0)
         .append(",\"it\":").append(q(held == null ? "" : String.valueOf(getItem.invoke(held))));
    }

    // Tests only (orbit.fight.anyEntity): the nearest living entity, mobs included.
    private static Method entities;   // ClientWorld.getEntities()
    static Object nearestLiving(Object world, Object me, double max) throws Exception {
        Object best = null;
        double bestD = max;
        if (entities == null) entities = Refl.method(world, "method_18112");
        for (Object e : (Iterable<?>) entities.invoke(world)) {
            if (e == me || !livingClass.isInstance(e) || !(Boolean) alive.invoke(e)) continue;   // dying bodies linger a second
            double d = dist(me, e);
            if (d <= bestD) { bestD = d; best = e; }
        }
        return best;
    }

    static Object nearestPlayer(Object world, Object me, double max) throws Exception {
        Object best = null;
        double bestD = max;
        for (Object p : (List<?>) fPlayers.get(world)) {
            if (p == me || !(Boolean) alive.invoke(p)) continue;
            double d = dist(me, p);
            if (d <= bestD) { bestD = d; best = p; }
        }
        return best;
    }

    static double dist(Object a, Object b) throws Exception {
        double dx = num(getX, a) - num(getX, b), dy = num(getY, a) - num(getY, b), dz = num(getZ, a) - num(getZ, b);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    static double num(Method m, Object e) throws Exception { return (Double) m.invoke(e); }
    static String name(Object player) {
        if (!playerClass.isInstance(player)) { String t = String.valueOf(player); return t.contains("[") ? t.substring(0, t.indexOf('[')) : "mob"; }
        try {
            Object gp = profile.invoke(player);
            try { return (String) Refl.method(gp, "name").invoke(gp); } catch (NoSuchMethodException e) { return (String) Refl.method(gp, "getName").invoke(gp); }
        } catch (Throwable t) { return "player"; }
    }
    static String server() {
        try { Object s = serverEntry.invoke(client); return s == null ? "" : (String) serverAddress.get(s); } catch (Throwable t) { return ""; }
    }
    private static boolean recording() {
        Path f = Path.of("config", "orbit", "coach.properties");
        if (!Files.exists(f)) return true;
        try (InputStream in = Files.newInputStream(f)) { Properties p = new Properties(); p.load(in); return !"false".equals(p.getProperty("record")); }
        catch (Exception e) { return true; }
    }

    private static String q(String s) { return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"") + '"'; }
    private static String r2(double d) { return String.format(Locale.ROOT, "%.2f", d); }
    private static String r3(double d) { return String.format(Locale.ROOT, "%.3f", d); }

    private static void off(Throwable t) {
        failed = true;
        buf = null;
        System.out.println("[Orbit] fight recorder off: " + t);
    }
}
