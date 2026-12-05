package orbit.agent;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Random;

/**
 * Orbit AI pilot: a small neural network that plays PvP with your player. You set up the practice
 * (a singleplayer world with a PvP bot or a practice map) and press F8: it takes over your player and
 * fights the nearest opponent; F8 again gives control back. It works only in singleplayer or on
 * servers listed in config/orbit/ai.properties (servers=host1,host2: your own), never anywhere else.
 *
 * Every client tick it reads the fight and runs the policy from <dir>/policy.bin (written by Orbit's
 * trainer, hot-reloaded when it changes), which decides the movement: forward/back, strafe, jump,
 * sprint. Three skills are built in rather than learned: it aims smoothly at the opponent's hitbox, it
 * only swings when the crosshair is on them and the attack cooldown is at least 90%, and it crits in
 * combos. It always hits first when a trade is on (waiting for a crit there just hands them the first
 * hit); once a hit lands and they fly back, it jumps so the cooldown is ready on the way down, drops
 * sprint in the air (a sprinting hit never crits) and waits briefly for the game's own crit check.
 * Combos: after a hit lands it chases (forward, sprinting: every hit gets the sprint knockback, the sprint
 * resets itself) so the next one lands as the cooldown fills, at the edge of reach. Hit selection: it never
 * throws a swing they can't take (still invulnerable from the last hit, or a shield up in front and no axe
 * to swap to): a wasted swing resets the cooldown and hands them the next hit.
 * While the trainer runs (its status.json is fresh) it also explores and logs every step for it
 * (<dir>/rollouts/*.bin); otherwise it just plays its best. One line per fight goes to
 * <dir>/episodes.jsonl. If it dies it respawns and carries on.
 *
 * While it's on, the game doesn't pause when its window loses focus (singleplayer would freeze the
 * world), so you can alt-tab away; your own setting comes back when you switch it off. It also attribute
 * swaps: the server only notices a hotbar change on its next tick, so it switches, swings and switches back
 * in one tick. The hit keeps its weapon's timing and damage and takes the other item's effects: an axe when
 * they hold a shield up (disables it for 5 s), a mace on a falling hit (its smash). Falling onto a shield it stun
 * slams: axe (breaks the shield) and mace (smash) in the same tick.
 *
 * Practising all night: many practice maps send you back to a lobby when you die and wait for a start
 * button. config/orbit/ai.properties restart=cmd1; cmd2 is run a second after each respawn (the map's own
 * start commands; singleplayer needs cheats on), so rounds keep coming with nobody at the keys. Switching
 * it on with F8 runs them once too. start.button=x y z: then it walks to that button (the map's own start, like the
 * Mode wall of the mace practice map), looks at it and right-clicks it, and the map starts the round itself.
 * mode.1=, mode.2=, ... with rotate.minutes=N: practice modes it rotates through, each one's setup run before the
 * restart line at every round start, the next one every N minutes (a new round then). refill=cmd1; cmd2 runs every 30 s (topping up the kit). Its items besides
 * the weapons (golden apples, cobwebs, a water bucket) are in AiItems.
 *
 * Observation (44 floats, roughly -1..1, in the player's own frame), actions (4 choices) and the
 * policy layout are mirrored in ai/trainer.py; change them together.
 */
public final class Ai {
    private Ai() {}

    static final int KEY = 297;   // F8
    static final Path DIR = Path.of(System.getProperty("orbit.ai.dir", "orbit-ai"));
    static final int OBS = 44, OUT = 20, STEP_FLOATS = OBS + 5 + 3;
    // forward/back, strafe, jump, sprint, and the tactic (AiItems.T_*): WHEN to use an item is learned, HOW is built in
    private static final int[] HEADS = {3, 3, 2, 2, AiItems.TACTICS};
    static final float AIM_SPEED = 0.55f, MAX_TURN = 30, MIN_COOLDOWN = 0.9f;   // the built-in aim and swing timing
    static final float CRIT_RANGE = 4, JUMP_LEAD = 7;   // crit jumps: start within 4 blocks, 7 ticks (the rise) before the swing is ready
    static final int MAX_HOLD = 6, COMBO_TICKS = 14;     // a ready swing waits at most 6 ticks for a crit; "comboing" = landed a hit in the last 14
    static final int DECIDE = 4;   // the network picks movement every 4 ticks (0.2 s) and holds it: steady, no jitter
    static final int RANGE = 32, QUIET_RESTART = 300;   // opponent search radius; ticks without a hit before the round restarts

    private static volatile boolean on;
    private static boolean ready, failed, training, exam;
    static Method setPressed, doAttack, setYaw, setPitch, respawn, setScreen, setSprinting, isCrit, cdPerTick, inWater, climbing;
    static Method inventory, getSelected, setSelected, getStack, updateCrosshair, bbox;
    static java.lang.reflect.Field gameRenderer;
    private static final java.lang.reflect.Field[] boxF = new java.lang.reflect.Field[6];   // minX, minY, minZ, maxX, maxY, maxZ
    static java.lang.reflect.Field fall, pauseOnLostFocus;
    private static Class<?> axeClass, maceClass;
    private static Boolean pauseWas;   // the player's own setting, put back when the AI is switched off
    private static Object bobWas, tiltWas;   // view bobbing and damage tilt: off while it plays (no shaking), put back after
    private static Method bobView, damageTilt, getOption, setOption, getPersp, setPersp;
    private static Object perspWas;
    private static int swaps, jumpResets, stunSlams, breachSwaps, restartIn = -1;
    private static int smashTries, smashes, stunSlamsOk, pending;   // pending: a mace smash (1) or stun slam (2) waiting to land   // ticks until the round restart runs (-1: none due)
    private static Method netHandler, sendCommand;
    private static String blocked;
    private static final Random rng = new Random();

    private static long lastToggle;

    /** F8, from HudEditor.key (only with no screen open). One press can arrive more than once. */
    static void toggle() {
        if (System.getProperty("orbit.ai.off") != null) return;   // launched with "No bot"
        if (!on && Grinder.isOn()) return;   // the grinder (F9) has the controls: one at a time
        long now = System.currentTimeMillis();
        if (now - lastToggle < 300) return;
        lastToggle = now;
        on = !on;
        System.out.println("[Orbit] AI " + (on ? "on" : "off"));
        if (on) restartIn = 20;   // switching on starts a round too (if the map has a restart= line)
        if (!on) {
            AiItems.stop();
            endEpisode(null);
            try {
                release();
                if (pauseWas != null) pauseOnLostFocus.setBoolean(Fight.options, pauseWas);
                if (bobWas != null) { setOption.invoke(bobView.invoke(Fight.options), bobWas); setOption.invoke(damageTilt.invoke(Fight.options), tiltWas); }
                if (perspWas != null) setPersp.invoke(Fight.options, perspWas);   // your own camera back
                pauseWas = null; bobWas = tiltWas = null; perspWas = null;
            } catch (Throwable ignored) {}
        }
    }

    /** The on-screen label while the AI is in control (drawn by Hud), or null. */
    static String label() {
        if (!on) return null;
        if (blocked != null) return "AI off here: " + blocked + "  (F8)";
        if (w1 == null) return "AI: starting  (F8)";
        return (exam ? "AI exam" : training ? "AI learning" : "AI playing") + "  brain v" + version + "  (F8 to take over)";
    }

    // ------------------------------------------------------------------ policy (policy.bin)
    private static int version = -1, hidden;
    private static long policyStamp = Long.MIN_VALUE, nextCheck;
    private static float[] w1, b1, w2, b2, w3, b3;

    // Once a second: reload the policy if the trainer wrote a new one; train only while it runs.
    private static void check() {
        long now = System.currentTimeMillis();
        if (now < nextCheck) return;
        nextCheck = now + 1000;
        try {
            Path status = DIR.resolve("status.json");
            training = Files.exists(status) && now - Files.getLastModifiedTime(status).toMillis() < 60_000;
            exam = Files.exists(DIR.resolve("exam"));   // the practical exam: best moves only, no exploring, not learning
            if (exam) training = false;   // the trainer touches it every few seconds, even mid-video
            Path f = DIR.resolve("policy.bin");
            if (!Files.exists(f)) {
                // No trained network yet: a blank one (every head picks its first choice). The sword brain (Dsmp) and all
                // the built-in skills don't use it, so the AI still plays; only the learned movement of other kits waits.
                if (w1 == null) { hidden = 8; w1 = new float[8 * OBS]; b1 = new float[8]; w2 = new float[64]; b2 = new float[8]; w3 = new float[OUT * 8]; b3 = new float[OUT]; version = 0; }
                return;
            }
            long m = Files.getLastModifiedTime(f).toMillis();
            if (m == policyStamp) return;
            policyStamp = m;
            ByteBuffer bb = ByteBuffer.wrap(Files.readAllBytes(f)).order(ByteOrder.LITTLE_ENDIAN);
            if (bb.getInt() != 0x3149414F) throw new IllegalStateException("not an Orbit policy");
            int v = bb.getInt(), in = bb.getInt(), h = bb.getInt(), out = bb.getInt();
            if (in != OBS || out != OUT) throw new IllegalStateException("policy shape " + in + "x" + out);
            float[] nw1 = floats(bb, h * in), nb1 = floats(bb, h), nw2 = floats(bb, h * h), nb2 = floats(bb, h),
                    nw3 = floats(bb, out * h), nb3 = floats(bb, out);
            w1 = nw1; b1 = nb1; w2 = nw2; b2 = nb2; w3 = nw3; b3 = nb3; hidden = h; version = v;
            System.out.println("[Orbit] AI brain v" + v + " loaded");
        } catch (Exception e) {
            System.out.println("[Orbit] AI brain not loaded: " + e);
        }
    }
    private static float[] floats(ByteBuffer bb, int n) { float[] a = new float[n]; bb.asFloatBuffer().get(a); bb.position(bb.position() + n * 4); return a; }

    private static float[] forward(float[] x) {
        float[] h1 = layer(w1, b1, x, hidden, true), h2 = layer(w2, b2, h1, hidden, true);
        return layer(w3, b3, h2, OUT, false);
    }
    private static float[] layer(float[] w, float[] b, float[] x, int n, boolean tanh) {
        float[] y = new float[n];
        for (int i = 0; i < n; i++) {
            float s = b[i];
            for (int j = 0, o = i * x.length; j < x.length; j++) s += w[o + j] * x[j];
            y[i] = tanh ? (float) Math.tanh(s) : s;
        }
        return y;
    }

    // ------------------------------------------------------------------ the loop
    private static Object opponent, lastMe;
    private static float[] prevObs;
    private static final float[] prevAct = new float[HEADS.length];
    private static float prevLogp, myHpPrev, oppHpPrev;
    private static boolean havePrev;
    private static int epTicks, swings, hits, hitsTaken, crits, onTicks, respawnWait, held, myHurtPrev, oppHurtPrev, sinceLanded = 99, sinceGotHit = 99, sinceSwing = 99;
    private static float swingReach, reachSum, accR;
    private static int reachHits;   // landed hits with a swing just before (the flash comes 2-5 ticks after the swing: the server's round trip)   // reach of the last swing; summed over landed hits this fight; reward since the last movement decision
    private static int decideIn;
    private static int quiet;   // ticks since anybody landed a hit
    private static int modes, rotateTicks, practice;   // practice modes in ai.properties, how long each, which one now
    private static long practiceSince;
    private static int[] button;                 // the map's start button it walks to and presses (ai.properties start.button)
    private static int walk = Integer.MIN_VALUE;  // ticks into that walk (negative: waiting for the restart's teleport)
    private static int combo, bestCombo;   // hits landed in a row without taking one; the longest this fight
    private static float dealt, taken;
    // Reward: each hit landed +1 / taken -1, plus a little per hit point. Hits count most because practice
    // bots are often unkillable (Theobald has Resistance 255 in sword mode), so their health never moves.
    static final float HIT = 1, HP = 0.1f;
    static final float COMBO_BONUS = 0.1f;
    static final float TECH = 0.5f;   // per technique that worked (web caught, pearl catch got there, smash / stun slam landed); minus per miss   // per hit beyond the first in a streak (up to +0.5)
    static final float REACH_BONUS = 0.5f;   // extra for a hit landed from 2..3 blocks, scaled: it learns to space at max reach

    /** Called every client tick (from Fight.tick, once its lookups are ready). */
    private static long clock;   // ticks while on: the frame recorder's timeline (a gap = not contiguous)

    private static int autoIn = 200;   // -Dorbit.ai.auto=true (the overnight tuner): switch on 10 s into the world, OrbitAI only
    static void tick(Object me, Object world) {
        if (!on && !failed && autoIn > 0 && System.getProperty("orbit.ai.auto") != null && --autoIn == 0) {
            try { if ("OrbitAI".equals(Fight.name(me)) || System.getProperty("orbit.ai.practice") != null) { lastToggle = 0; toggle(); } } catch (Exception ignored) {}
        }
        if (!on || failed) return;
        clock++;
        try {
            if (!ready) init();
            blocked = allowed() ? null : "singleplayer and your own servers only";
            if (blocked != null) { release(); return; }
            if (pauseWas == null) { pauseWas = pauseOnLostFocus.getBoolean(Fight.options); pauseOnLostFocus.setBoolean(Fight.options, false); }   // keeps practising when alt-tabbed
            if (perspWas == null && !"off".equals(props().getProperty("camera", "back"))) {   // F5 while it plays: watch it fight
                Class<?> pc = Class.forName("net.minecraft.class_5498", false, Fight.options.getClass().getClassLoader());
                getPersp = Fight.options.getClass().getMethod("method_31044"); setPersp = Fight.options.getClass().getMethod("method_31043", pc);
                perspWas = getPersp.invoke(Fight.options);
                setPersp.invoke(Fight.options, pc.getField("field_26665").get(null));
            }
            if (bobWas == null) {   // a calm camera: no bobbing, no tilt on every hit taken
                Object bob = bobView.invoke(Fight.options), tilt = damageTilt.invoke(Fight.options);
                bobWas = getOption.invoke(bob); tiltWas = getOption.invoke(tilt);
                setOption.invoke(bob, Boolean.FALSE); setOption.invoke(tilt, 0.0);
            }
            check();
            if (w1 == null) { release(); return; }

            // Dead: log the loss, then respawn and keep practising. With instant respawn on (many practice
            // maps) the dead player is never seen: a new player object means it died.
            boolean dead = !(Boolean) Fight.alive.invoke(me) || hp(me) <= 0, respawned = lastMe != null && me != lastMe;
            lastMe = me;
            if ((dead || respawned) && havePrev) {
                hitsTaken++; taken += Math.max(0, myHpPrev);   // the killing blow
                if (training) logStep(prevObs, prevAct, prevLogp, accR - HIT - HP * Math.max(0, myHpPrev) - 5, true);
                endEpisode("loss");
                restartIn = 20;
            }
            if (dead) {
                release();
                if (++respawnWait % 20 == 1) { respawn.invoke(me); setScreen.invoke(Fight.client, (Object) null); }
                return;
            }
            respawnWait = 0;
            if (restartIn >= 0 && restartIn-- == 0) restartRound();
            // Next practice mode when this one's time is up (a new round in it).
            if (modes > 1 && rotateTicks > 0 && clock - practiceSince >= rotateTicks) {
                practice++;
                practiceSince = clock;
                System.out.println("[Orbit] AI practice mode " + (practice % modes + 1) + " of " + modes);
                restartIn = 0;
            }
            if (clock % 600 == 0) run("refill");   // top the kit up every 30 s

            // Walking to the map's start button (after a restart): nothing else until it's pressed.
            if (walk != Integer.MIN_VALUE && walkToButton(me)) return;

            // 15 s without being near them or a hit landing either way (the opponent wandered off, got stuck, went back to
            // a lobby): start the round over. Up close it's a fight, blocked hits and all.
            if (++quiet >= QUIET_RESTART) { quiet = 0; restartRound(); }
            Object opp = Fight.nearestPlayer(world, me, RANGE);
            if (opp == null) opp = Fight.nearestLiving(world, me, RANGE);
            if (opp != opponent) {
                // The last opponent died (or is dying): its last hit points were the killing blow.
                // (only if it hit them in the last second: a map resetting them between rounds isn't its kill)
                if (opponent != null && havePrev && !(Boolean) Fight.alive.invoke(opponent) && sinceLanded <= 20) {
                    float d = Math.max(0, oppHpPrev);
                    dealt += d; if (d > 0) hits++;
                    boolean win = dealt > 0;
                    if (training) logStep(prevObs, prevAct, prevLogp, accR + (d > 0 ? HIT : 0) + HP * d + (win ? 5 : 0) - 0.002f, true);
                    endEpisode(win ? "win" : "gone");
                    if (win) restartIn = 60;
                } else endEpisode(null);
                opponent = opp; havePrev = false; oppHpPrev = opp == null ? 0 : hp(opp); oppHurtPrev = opp == null ? 0 : Fight.fHurt.getInt(opp); sinceLanded = 99; sinceGotHit = 99;
            }
            if (opp == null) { release(); return; }
            AiItems.track(opp);

            float myHp = hp(me), oppHp = hp(opp);
            float[] obs = observe(me, opp, myHp, oppHp);
            if (obs[3] * 8 < 6) quiet = 0;   // near them: engaged
            boolean onTarget = obs[21] > 0.5f;

            // Reward for the previous move: hits traded (a fresh hurt flash), a little per hit point, a little
            // for being in reach, a small time cost.
            int myHurt = Fight.fHurt.getInt(me), oppHurt = Fight.fHurt.getInt(opp);
            if (havePrev) {
                float d = Math.max(0, oppHpPrev - oppHp), t = Math.max(0, myHpPrev - myHp);
                // a hit = a fresh hurt flash; a health drop alone only when no flash came with it (the health update often lands a
                // tick after the flash: counting both made one hit two, accuracy 188%)
                boolean landed = oppHurt > oppHurtPrev || d > 0 && sinceLanded > 9 && oppHurt == 0, gotHit = myHurt > myHurtPrev || t > 0 && sinceGotHit > 9 && myHurt == 0;
                dealt += d; taken += t; if (landed || gotHit) quiet = 0;
                if (gotHit) combo = 0;
                if (landed && AiItems.oppWebbed) AiItems.webHits++;
                if (landed) AiItems.landed();
                if (landed) Dsmp.landed();
                if (gotHit) Dsmp.gotHit();
                if (landed && pending == 1) smashes++;
                if (landed && pending == 2) stunSlamsOk++;
                int tech = AiItems.techScore;
                AiItems.techScore = 0;
                if (pending > 0) tech += landed ? 1 : sinceSwing > 3 ? -1 : 0;
                if (landed || sinceSwing > 3) pending = 0;
                if (landed) { hits++; sinceLanded = 0; bestCombo = Math.max(bestCombo, ++combo); if (sinceSwing <= 6) { reachSum += swingReach; reachHits++; } } if (gotHit) { hitsTaken++; sinceGotHit = 0; }
                float r = HIT * ((landed ? 1 : 0) - (gotHit ? 1 : 0)) + HP * (d - t) + (obs[3] * 8 < 3.2f ? 0.01f : 0) - 0.002f;
                if (landed) r += COMBO_BONUS * Math.min(combo - 1, 5);   // keeping a combo going pays a little more per hit
                r += TECH * tech;   // techniques that worked, minus ones that missed
                if (landed && sinceSwing <= 3) r += REACH_BONUS * Math.max(0, Math.min(1, swingReach - 2));
                boolean gone = !(Boolean) Fight.alive.invoke(opp) || oppHp <= 0, win = gone && dealt > 0, cut = epTicks >= 600;
                if (win) r += 5;
                accR += r;
                if (training && (gone || cut || decideIn <= 0)) logStep(prevObs, prevAct, prevLogp, accR, gone || cut);
                if (gone || cut || decideIn <= 0) accR = 0;
                // A 30-second round against an unkillable bot is won on hits.
                if (gone || cut) { endEpisode(win || (cut && hits > hitsTaken) ? "win" : gone ? "gone" : "timeout"); if (gone) { opponent = null; release(); return; } }
            }
            myHpPrev = myHp; oppHpPrev = oppHp; myHurtPrev = myHurt; oppHurtPrev = oppHurt;
            if (onTarget) onTicks++;
            epTicks++; sinceLanded++; sinceGotHit++; sinceSwing++;

            // Choose the next move every DECIDE ticks: explore while training, best guess otherwise. Aim and
            // swings are built in and react every tick.
            if (!havePrev || decideIn <= 0) {
                decideIn = DECIDE;
                float[] o = forward(obs);
                float logp = 0;
                int off = 0;
                for (int hI = 0; hI < HEADS.length; hI++) {
                    int n = HEADS[hI];
                    float[] lp = logSoftmax(o, off, n);
                    int a = training ? sample(lp) : argmax(lp);
                    prevAct[hI] = a; logp += lp[a]; off += n;
                }
                prevObs = obs; prevLogp = logp; havePrev = true;
            }
            decideIn--;
            act(me, opp, obs, onTarget);
        } catch (Throwable t) {
            failed = true;
            on = false;
            System.out.println("[Orbit] AI pilot off after an error: " + t);
            try { release(); } catch (Throwable ignored) {}
        }
    }

    // 22 features, all in the player's own frame so the network doesn't have to learn rotations.
    private static float[] observe(Object me, Object opp, float myHp, float oppHp) throws Exception {
        double yaw = Math.toRadians((Float) Fight.getYaw.invoke(me)), pitch = (Float) Fight.getPitch.invoke(me);
        double fx = -Math.sin(yaw), fz = Math.cos(yaw), rx = -Math.cos(yaw), rz = -Math.sin(yaw);
        double dx = Fight.num(Fight.getX, opp) - Fight.num(Fight.getX, me), dz = Fight.num(Fight.getZ, opp) - Fight.num(Fight.getZ, me);
        double dy = Fight.num(Fight.getY, opp) - Fight.num(Fight.getY, me);
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        Object mv = Fight.getVel.invoke(me), ov = Fight.getVel.invoke(opp);
        double mvx = Fight.vx.getDouble(mv), mvy = Fight.vy.getDouble(mv), mvz = Fight.vz.getDouble(mv);
        double ovx = Fight.vx.getDouble(ov), ovy = Fight.vy.getDouble(ov), ovz = Fight.vz.getDouble(ov);
        // Where the opponent's body is relative to the crosshair (horizontal and vertical, degrees).
        double bodyDy = (Fight.num(Fight.getY, opp) + (Float) Fight.height.invoke(opp) * 0.5) - (Double) Fight.eyeY.invoke(me);
        double yawErr = wrap(Math.toDegrees(Math.atan2(-dx, dz)) - Math.toDegrees(yaw));
        double pitchErr = -Math.toDegrees(Math.atan2(bodyDy, Math.hypot(dx, dz))) - pitch;
        // Is the opponent facing me? (cosine between their look and the direction to me)
        double oy = Math.toRadians((Float) Fight.getYaw.invoke(opp)), flat = Math.max(1e-6, Math.hypot(dx, dz));
        double facing = (-Math.sin(oy) * -dx + Math.cos(oy) * -dz) / flat;
        Object hr = Fight.fCrosshair.get(Fight.client);
        boolean onTarget = hr != null && Fight.entityHit.isInstance(hr) && Fight.hitEntity.invoke(hr) == opp;
        boolean oppBlocking = Fight.livingClass.isInstance(opp) && (Boolean) Fight.blocking.invoke(opp);
        return new float[] {
            (float) ((dx * fx + dz * fz) / 8), (float) ((dx * rx + dz * rz) / 8), (float) (dy / 4), (float) (dist / 8),
            (float) (((ovx - mvx) * fx + (ovz - mvz) * fz) * 2), (float) (((ovx - mvx) * rx + (ovz - mvz) * rz) * 2), (float) ((ovy - mvy) * 2),
            (float) ((mvx * fx + mvz * fz) * 2), (float) ((mvx * rx + mvz * rz) * 2), (float) (mvy * 2),
            (float) (yawErr / 180), (float) (pitchErr / 90), (float) Math.sin(Math.toRadians(yawErr)), (float) facing,
            (Boolean) Fight.onGround.invoke(me) ? 1 : 0, (Boolean) Fight.sprinting.invoke(me) ? 1 : 0,
            myHp / 20f, oppHp / 20f, (Float) Fight.cooldown.invoke(me, 0f), Fight.fHurt.getInt(me) / 10f, Fight.fHurt.getInt(opp) / 10f, onTarget ? 1 : 0,
            // what it did last tick (a little memory for rhythm: strafe patterns, sprint resets)
            prevAct[0] == 1 ? 1 : prevAct[0] == 2 ? -1 : 0, prevAct[1] == 1 ? 1 : prevAct[1] == 2 ? -1 : 0, prevAct[2], prevAct[3],
            (Boolean) Fight.onGround.invoke(opp) ? 1 : 0, oppBlocking ? 1 : 0, (Boolean) Fight.sprinting.invoke(opp) ? 1 : 0,
            (float) Math.min(1, fall.getDouble(me)),
            Math.min(1, sinceLanded / 20f), Math.min(1, sinceGotHit / 20f),   // hit rhythm: when it last landed / took a hit
            // its items: mace, pearls, wind charges, webs, golden apples on it; pearl catch, wind launch ready; them webbed
            AiItems.features[0], AiItems.features[1], AiItems.features[2], AiItems.features[3],
            AiItems.features[4], AiItems.features[5], AiItems.features[6], AiItems.features[7],
            // totem on it, splash potions on it, strength on, speed on
            AiItems.features[8], AiItems.features[9], AiItems.features[10], AiItems.features[11],
        };
    }

    private static boolean pressed;
    private static void act(Object me, Object opp, float[] obs, boolean onTarget) throws Exception {
        pressed = true;
        // Diamond SMP kit: the Freekee_Fang trainer brain fights (Dsmp); items stay AiItems'
        if (Dsmp.active(!AiItems.crystalStyle && !AiItems.maceStyle)) {
            AiItems.tactic = (int) prevAct[4];
            Dsmp.act(me, opp, obs, sinceLanded, sinceGotHit, clock);
            return;
        }
        Dsmp.off();
        float cd = (Float) Fight.cooldown.invoke(me, 0f), dist = obs[3] * 8;
        boolean ground = obs[14] > 0.5f, sprintingNow = (Boolean) Fight.sprinting.invoke(me);
        boolean canCrit = !(Boolean) inWater.invoke(me) && !(Boolean) climbing.invoke(me);
        // Crit jump: in reach, leave the ground so the swing is ready as it starts falling.
        // Crits only while comboing: they're flying back from our hit and can't answer, so the wait is free.
        // In a fresh trade it stays on the ground and sprinting, to hit first with the extra knockback.
        boolean comboing = sinceLanded < COMBO_TICKS || AiItems.oppWebbed;   // stuck in a web is as good as a combo
        boolean critJump = canCrit && comboing && ground && dist < CRIT_RANGE && (MIN_COOLDOWN - cd) * (Float) cdPerTick.invoke(me) <= JUMP_LEAD;
        boolean airCrit = canCrit && comboing && !ground && dist < CRIT_RANGE + 1;   // no sprint in the air: a sprinting hit never crits
        // Combo: they're flying back from our hit: chase so the next one lands as the cooldown fills (in reach
        // the network decides, e.g. an S-tap to keep the spacing).
        boolean chase = comboing && dist > 2.9f;
        // Hunt: far from them, backing off gains nothing: close in, forward and sprinting (mace style until it can launch
        // onto them). Up close the network decides (strafes, spacing, taps).
        boolean hunt = dist > (AiItems.maceStyle ? 2.5f : 5.0f);   // mace style: right under them, launch and fall back in reach
        // Sword fights: spacing (3-blocking). While its swing recharges it backs off to 3 blocks, out of their reach; ready,
        // it steps in and hits from the edge of reach, sprinting: a sprint hit (full knockback, never a sweep).
        boolean swordFight = !AiItems.crystalStyle && !AiItems.maceStyle;
        boolean spaceBack = swordFight && !comboing && cd < MIN_COOLDOWN && dist < 2.7f;
        boolean stepIn = swordFight && cd >= MIN_COOLDOWN && dist > 2.6f && dist < 4.5f;
        int fb = chase || hunt || stepIn ? 1 : spaceBack ? 2 : (int) prevAct[0], st = (int) prevAct[1];

        press(0, fb == 1); press(2, fb == 2);   // W / S
        press(1, st == 1); press(3, st == 2);   // A / D
        // Crystal PvP: feet on the ground (no crit hops or jump resets there). Sword fights: sprinting whenever it goes
        // forward on the ground, so no hit is a sweep (a sweep is a standing, non-sprinting ground hit).
        boolean jump = !AiItems.crystalStyle && (prevAct[2] == 1 || critJump);
        boolean sprint = (prevAct[3] == 1 || chase || hunt || stepIn || swordFight && fb == 1) && !airCrit;
        press(4, jump);                         // jump
        press(6, sprint);                       // sprint
        if (airCrit && sprintingNow) setSprinting.invoke(me, false);   // the server hears it next tick, before the swing
        // Built-in aim: turn a share of the way to the hitbox centre each tick (smooth, no shaking).
        float yawErr = obs[10] * 180, pitchErr = obs[11] * 90;
        // Steady: right above or below them the left-right angle means nothing (it flips around), so no turning then;
        // and a small dead zone so tiny corrections don't jiggle the view.
        if (Math.hypot(obs[0] * 8, obs[1] * 8) < 0.6) yawErr = 0;
        if (Math.abs(yawErr) < 1.5f) yawErr = 0;
        if (Math.abs(pitchErr) < 1.5f) pitchErr = 0;
        float dyaw = Math.max(-MAX_TURN, Math.min(MAX_TURN, yawErr * AIM_SPEED)), dpitch = Math.max(-MAX_TURN, Math.min(MAX_TURN, pitchErr * AIM_SPEED));
        setYaw.invoke(me, (Float) Fight.getYaw.invoke(me) + dyaw);
        setPitch.invoke(me, Math.max(-90f, Math.min(90f, (Float) Fight.getPitch.invoke(me) + dpitch)));
        // Hit at the edge of reach: re-run the game's own crosshair raycast (vanilla 3.0 reach) after turning, so
        // the swing goes out on the very tick they come into reach instead of a tick later and closer.
        updateCrosshair.invoke(gameRenderer.get(Fight.client), 1f);
        Object hr = Fight.fCrosshair.get(Fight.client);
        onTarget = hr != null && Fight.entityHit.isInstance(hr) && Fight.hitEntity.invoke(hr) == opp;
        // Built-in timing: swing only on target with the cooldown at least 90% recharged. A ready swing
        // waits (up to one jump) while a crit is coming; sprint must already be off since last tick.
        boolean swung = false;
        Object inv = inventory.invoke(me);
        // Hit selection: a swing they can't take only resets the cooldown: none while they're still invulnerable
        // from the last hit, none into a shield held up in front unless the axe swap will break it.
        boolean wasted = obs[20] * 10 > 1 || (obs[27] > 0.5f && obs[13] > 0 && hotbar(inv, axeClass) < 0);
        AiItems.tactic = (int) prevAct[4];
        boolean busy = AiItems.tick(me, opp, obs, clock);   // eating, or a water bucket in hand: no swing
        // Mace style: no ground swing when a launch is about to happen (that hit comes from the air); while the wind
        // charge recharges it fights on the ground (breach swaps) instead of standing there being hit.
        boolean groundedMace = AiItems.maceStyle && AiItems.canLaunch && ground && AiItems.launchSoon();
        // Within real reach: the crosshair may lock on from a spear's longer reach, but the axe and the mace it swaps to
        // for the hit only reach 3 blocks (the server drops hits from farther: they were most of its misses).
        boolean inReach = reach(me, opp) <= 3.0f;
        if (onTarget && inReach && cd >= MIN_COOLDOWN && !wasted && !busy && !groundedMace) {
            boolean crit = !sprintingNow && (Boolean) isCrit.invoke(me, opp);
            boolean critComing = airCrit;   // already in the air mid-combo: the fall is a few ticks away
            if (crit || !critComing || held >= MAX_HOLD) {
                // Attribute swap: the item whose effect this hit wants, in hand for this one swing only.
                int sel = (Integer) getSelected.invoke(inv);
                boolean falling = !ground && obs[9] < 0;
                int axe = hotbar(inv, axeClass), mace = AiItems.smashMace(inv), breach = AiItems.breachMace(inv);
                if (obs[27] > 0.5f && falling && fall.getDouble(me) >= 2 && axe >= 0 && mace >= 0) {   // a real fall: wind charge, pearl catch, Wind Burst
                    // Stun slam: the axe breaks their shield (a blocked hit gives no invulnerability), and the mace
                    // smashes in the same tick while the shield is down.
                    setSelected.invoke(inv, axe); doAttack.invoke(Fight.client);
                    setSelected.invoke(inv, mace); doAttack.invoke(Fight.client);
                    setSelected.invoke(inv, sel);
                    stunSlams++; swaps += 2; pending = 2;
                } else if (falling && mace >= 0 && AiItems.elyDive() && AiItems.spear(inv) >= 0) {
                    // Ely spear-mace, coming down out of an ely dive: the spear's jab and the mace's smash in the same tick.
                    setSelected.invoke(inv, AiItems.spear(inv)); doAttack.invoke(Fight.client);
                    setSelected.invoke(inv, mace); doAttack.invoke(Fight.client);
                    setSelected.invoke(inv, sel);
                    AiItems.spearMaces++; swaps += 2; smashTries++; pending = 1;
                } else {
                    // Their shield: the axe. Falling: the smash mace. On the ground with a Breach mace: the breach swap (the
                    // sword's damage, Breach's armor piercing).
                    int swap = obs[27] > 0.5f ? axe : falling ? mace : breach;
                    if (swap >= 0 && swap != sel) { setSelected.invoke(inv, swap); swaps++; }
                    doAttack.invoke(Fight.client);   // sends the slot first, then the hit
                    if (swap >= 0 && swap != sel) setSelected.invoke(inv, sel);
                    if (swap >= 0 && swap == mace && falling) { smashTries++; pending = 1; }
                    if (swap >= 0 && swap == breach && !falling) breachSwaps++;
                }
                swings++; if (crit) crits++; held = 0; swung = true;
                swingReach = reach(me, opp); sinceSwing = 0;
            }
            else held++;
        } else held = 0;
        // What it actually did this tick, for the video reader's practice (AiFrames).
        if (training) {
            float[] lab = new float[AiFrames.LABELS];
            System.arraycopy(obs, 0, lab, 0, OBS);
            lab[OBS] = fb; lab[OBS + 1] = st; lab[OBS + 2] = jump ? 1 : 0; lab[OBS + 3] = sprint ? 1 : 0; lab[OBS + 4] = swung ? 1 : 0;
            lab[OBS + 5] = dyaw / MAX_TURN; lab[OBS + 6] = dpitch / MAX_TURN;
            AiFrames.capture(clock, lab);
        }
    }

    static void press(int key, boolean down) throws Exception { setPressed.invoke(Fight.keys[key].get(Fight.options), down); }
    private static void release() throws Exception {
        if (!pressed || !ready) return;
        for (int k : new int[] {0, 1, 2, 3, 4, 6}) press(k, false);
        pressed = false;
    }

    // ------------------------------------------------------------------ fights and logging
    private static void endEpisode(String result) {
        if (result != null && epTicks >= 10) {   // under half a second is not a fight
            String line = String.format(java.util.Locale.ROOT,
                "{\"end\":%d,\"result\":\"%s\",\"ticks\":%d,\"dealt\":%.1f,\"taken\":%.1f,\"swings\":%d,\"hits\":%d,\"hitsTaken\":%d,\"crits\":%d,\"swaps\":%d,\"jumpResets\":%d,\"combo\":%d,\"gaps\":%d,\"webs\":%d,\"water\":%d,\"pots\":%d,\"winds\":%d,\"totems\":%d,\"refills\":%d,\"dodges\":%d,\"counters\":%d,\"doubleAnchors\":%d,\"hitCrystals\":%d,\"stuns\":%d,\"spearMaces\":%d,\"covers\":%d,\"elyMaces\":%d,\"elySpears\":%d,\"elyHits\":%d,\"shields\":%d,\"carts\":%d,\"cartsOk\":%d,\"cartsBoom\":%d,\"lunges\":%d,\"lungesOk\":%d,\"pearls\":%d,\"stunSlams\":%d,\"breachSwaps\":%d,\"stunSlamsOk\":%d,\"smashTries\":%d,\"smashes\":%d,\"pearlsOk\":%d,\"websOk\":%d,\"practice\":%d,\"crystals\":%d,\"crystalBreaks\":%d,\"obsidian\":%d,\"anchors\":%d,\"safeAnchors\":%d,\"reach\":%.2f,\"onTarget\":%.3f,\"version\":%d,\"mode\":\"%s\",\"rods\":%d,\"rodHits\":%d,\"bows\":%d,\"bowHits\":%d,\"lavas\":%d,\"drains\":%d,\"clutches\":%d,\"lavaPicks\":%d,\"waterPicks\":%d,\"flyouts\":%d,\"deflects\":%d,\"lunges\":%d,\"delayed\":%d,\"walls\":%d,\"boxes\":%d,\"boxBlocks\":%d,\"tune\":\"%s\"}%n",
                System.currentTimeMillis(), result, epTicks, dealt, taken, swings, hits, hitsTaken, crits, swaps, jumpResets, bestCombo, AiItems.gaps, AiItems.webs, AiItems.waters, AiItems.pots, AiItems.winds, AiItems.totems, AiItems.refills, AiItems.dodges, AiItems.counters, AiItems.doubleAnchors, AiItems.hitCrystals, AiItems.stuns, AiItems.spearMaces, AiItems.covers, AiItems.elyMaces, AiItems.elySpears, AiItems.elyHits, AiItems.shields, AiItems.carts, AiItems.cartsOk, AiItems.cartsBoom, AiItems.lunges, AiItems.lungesOk, AiItems.pearls, stunSlams, breachSwaps, stunSlamsOk, smashTries, smashes, AiItems.pearlsOk, AiItems.websOk, modes > 0 ? practice % modes + 1 : 0, AiItems.crystalsPlaced, AiItems.crystalsBroken, AiItems.obsidianPlaced, AiItems.anchors, AiItems.safeAnchors, reachHits > 0 ? reachSum / reachHits : 0, onTicks / (double) epTicks, version, exam ? "exam" : training ? "train" : "play", Uhc.rods, Uhc.rodHits, Uhc.bows, Uhc.bowHits, Uhc.lavas, AiItems.drains, AiItems.clutches, Uhc.lavaPicks, AiItems.waterPicks, Dsmp.flyouts, Dsmp.deflects, Dsmp.lunges, Dsmp.delayed, Uhc.walls, Uhc.boxes, Uhc.boxBlocks, System.getProperty("orbit.ai.tune", ""));
            Uhc.rods = Uhc.rodHits = Uhc.bows = Uhc.bowHits = Uhc.lavas = AiItems.drains = AiItems.clutches = Uhc.boxes = Uhc.boxBlocks = Uhc.lavaPicks = Uhc.walls = AiItems.waterPicks = 0; Dsmp.flyouts = Dsmp.deflects = Dsmp.lunges = Dsmp.delayed = 0;
            write(DIR.resolve("episodes.jsonl"), line.getBytes(), true);
        }
        epTicks = 0; swings = 0; hits = 0; hitsTaken = 0; crits = 0; swaps = 0; jumpResets = 0; combo = 0; bestCombo = 0; AiItems.gaps = AiItems.webs = AiItems.waters = AiItems.pots = AiItems.winds = AiItems.totems = AiItems.refills = AiItems.dodges = AiItems.counters = AiItems.doubleAnchors = AiItems.hitCrystals = AiItems.stuns = AiItems.spearMaces = AiItems.covers = AiItems.elyMaces = AiItems.elySpears = AiItems.elyHits = AiItems.shields = AiItems.carts = AiItems.cartsOk = AiItems.cartsBoom = AiItems.lunges = AiItems.lungesOk = AiItems.pearls = AiItems.pearlsOk = AiItems.websOk = 0;
        AiItems.crystalsPlaced = AiItems.crystalsBroken = AiItems.obsidianPlaced = AiItems.anchors = AiItems.safeAnchors = 0; stunSlams = stunSlamsOk = smashTries = smashes = breachSwaps = 0; accR = 0; decideIn = 0; reachSum = 0; reachHits = 0; onTicks = 0; dealt = 0; taken = 0; havePrev = false;
    }

    static final int ROLLOUT = 256;   // decisions per rollout file (about 50 s): a restart loses at most that
    private static float[] steps = new float[ROLLOUT * STEP_FLOATS];
    private static int stepCount;

    private static void logStep(float[] obs, float[] act, float logp, float r, boolean done) {
        int o = stepCount * STEP_FLOATS;
        System.arraycopy(obs, 0, steps, o, OBS);
        int k = HEADS.length;
        System.arraycopy(act, 0, steps, o + OBS, k);
        steps[o + OBS + k] = logp; steps[o + OBS + k + 1] = r; steps[o + OBS + k + 2] = done ? 1 : 0;
        if (++stepCount < ROLLOUT) return;
        float[] full = steps;
        int v = version;
        steps = new float[ROLLOUT * STEP_FLOATS];
        stepCount = 0;
        Thread w = new Thread(() -> {
            ByteBuffer bb = ByteBuffer.allocate(16 + full.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            bb.putInt(0x3152414F).putInt(v).putInt(ROLLOUT).putInt(STEP_FLOATS);
            for (float f : full) bb.putFloat(f);
            write(DIR.resolve("rollouts").resolve(System.currentTimeMillis() + ".bin"), bb.array(), false);
        }, "Orbit AI rollout writer");
        w.setDaemon(true);
        w.start();
    }

    private static void write(Path f, byte[] data, boolean append) {
        try {
            Files.createDirectories(f.getParent());
            if (append) Files.write(f, data, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            else { Path tmp = f.resolveSibling(f.getFileName() + ".tmp"); Files.write(tmp, data); Files.move(tmp, f); }   // the trainer never sees half a file
        } catch (Exception e) {
            System.out.println("[Orbit] AI could not write " + f.getFileName() + ": " + e);
        }
    }

    // ------------------------------------------------------------------ setup and helpers
    private static void init() throws Exception {
        ClassLoader cl = Fight.client.getClass().getClassLoader();
        Class<?> mc = Class.forName("net.minecraft.class_310", false, cl), entity = Class.forName("net.minecraft.class_1297", false, cl);
        setPressed = Class.forName("net.minecraft.class_304", false, cl).getMethod("method_23481", boolean.class);
        doAttack = mc.getDeclaredMethod("method_1536");
        doAttack.setAccessible(true);
        setYaw = entity.getMethod("method_36456", float.class); setPitch = entity.getMethod("method_36457", float.class);
        respawn = Class.forName("net.minecraft.class_746", false, cl).getMethod("method_7331");
        setSprinting = entity.getMethod("method_5728", boolean.class); inWater = entity.getMethod("method_5799");
        fall = entity.getDeclaredField("field_6017"); fall.setAccessible(true);
        climbing = Fight.livingClass.getMethod("method_6101");
        cdPerTick = Fight.playerClass.getMethod("method_7279");   // despite the name: ticks for a full cooldown (12.5 with a sword)
        isCrit = Fight.playerClass.getDeclaredMethod("method_75197", entity); isCrit.setAccessible(true);
        pauseOnLostFocus = Refl.field(Fight.options, "field_1837");
        bobView = Refl.method(Fight.options, "method_42448"); damageTilt = Refl.method(Fight.options, "method_48974");
        Class<?> option = Class.forName("net.minecraft.class_7172", false, cl);
        getOption = option.getMethod("method_41753"); setOption = option.getMethod("method_41748", Object.class);
        inventory = Fight.playerClass.getMethod("method_31548");
        Class<?> pinv = Class.forName("net.minecraft.class_1661", false, cl);
        getSelected = pinv.getMethod("method_67532"); setSelected = pinv.getMethod("method_61496", int.class);
        getStack = pinv.getMethod("method_5438", int.class);
        netHandler = mc.getMethod("method_1562");
        sendCommand = Class.forName("net.minecraft.class_634", false, cl).getMethod("method_45730", String.class);
        axeClass = Class.forName("net.minecraft.class_1743", false, cl); maceClass = Class.forName("net.minecraft.class_9362", false, cl);
        gameRenderer = mc.getField("field_1773");
        updateCrosshair = Class.forName("net.minecraft.class_757", false, cl).getMethod("method_3190", float.class);
        bbox = entity.getMethod("method_5829");
        Class<?> box = Class.forName("net.minecraft.class_238", false, cl);
        String[] bf = {"field_1323", "field_1322", "field_1321", "field_1320", "field_1325", "field_1324"};
        for (int i = 0; i < 6; i++) boxF[i] = box.getField(bf[i]);
        setScreen = mc.getMethod("method_1507", Class.forName("net.minecraft.class_437", false, cl));
        ready = true;
        System.out.println("[Orbit] AI pilot ready (" + DIR + ")");
    }

    static volatile int jrTicks;
    static boolean isOn() { return on; }
    private static Method onFireM;
    static boolean onFire(Object e) { try { if (onFireM == null) onFireM = Class.forName("net.minecraft.class_1297", false, e.getClass().getClassLoader()).getMethod("method_5809"); return (Boolean) onFireM.invoke(e); } catch (Exception ex) { return false; } }

    /** A swing thrown by the sword brain (Dsmp): counted like Ai's own, so accuracy, crits and hit reach are real. */
    static void noteSwing(float reach, boolean crit) { swings++; if (crit) crits++; swingReach = reach; sinceSwing = 0; }

    /** Singleplayer, or a server on ai.properties servers= (the PvP bot's lock; the grinder's too). */
    static boolean allowed() throws Exception { return (Boolean) Fight.singleplayer.invoke(Fight.client) || listed("servers"); }

    /** Is this server (with or without its :port) on that ai.properties list? */
    static boolean listed(String key) throws Exception {
        String here = Fight.server().toLowerCase();
        for (String s : props().getProperty(key, "").split(",")) {
            String t = s.trim().toLowerCase();
            if (!t.isEmpty() && (here.equals(t) || here.startsWith(t + ":"))) return true;
        }
        return false;
    }

    static Properties props() throws Exception {
        Properties p = new Properties();
        Path f = Path.of(System.getProperty("orbit.ai.props", "config/orbit/ai.properties"));   // the tuner runs its own practice lines
        if (Files.exists(f)) try (InputStream in = Files.newInputStream(f)) { p.load(in); }
        return p;
    }

    /** The practice map's own round start (ai.properties restart=), run after each death. */
    private static void restartRound() throws Exception {
        Properties p = props();
        modes = 0;
        while (p.getProperty("mode." + (modes + 1)) != null) modes++;
        rotateTicks = (int) (Double.parseDouble(p.getProperty("rotate.minutes", "0")) * 60 * 20);
        if (modes > 0) run("mode." + (practice % modes + 1));
        run("restart");
        String[] b = props().getProperty("start.button", "").trim().split("\\s+");
        if (b.length == 3) {
            button = new int[] {Integer.parseInt(b[0]), Integer.parseInt(b[1]), Integer.parseInt(b[2])};
            walk = -10;   // half a second for the restart commands (the way back to the lobby) to land
        }
        System.out.println("[Orbit] AI started the next round");
    }

    /** The commands of an ai.properties line (restart=, refill=), separated by ;. */
    private static void run(String key) throws Exception {
        // The practice lines (restart, modes: kits, teleports) are for its own training game only (the OrbitAI
        // account): in his games it never swaps his kit or moves him.
        if (!"OrbitAI".equals(Fight.name(Fight.fPlayer.get(Fight.client))) && System.getProperty("orbit.ai.practice") == null) return;   // orbit.ai.practice: the tuner's own practice game, any name
        String cmds = props().getProperty(key, "").trim();
        if (cmds.isEmpty()) return;
        for (String c : cmds.split(";")) command(c);
    }

    // Commands only in singleplayer (the practice lines in ai.properties: restart, modes; the web and water clean-up):
    // on any server nothing is ever typed into chat for him.
    static void command(String c) throws Exception {
        if (!(Boolean) Fight.singleplayer.invoke(Fight.client)) return;
        c = c.trim();
        if (c.startsWith("/")) c = c.substring(1);
        if (!c.isEmpty()) sendCommand.invoke(netHandler.invoke(Fight.client), c);
    }

    private static Method entityId, velocityEntity;

    /**
     * Jump reset, from the knockback packet (StutterAgent hook): its own knockback just arrived and it's on the
     * ground, so jump now. This tick's move then jumps into the hit instead of flying off it (the sprint-jump
     * boost cancels part of the knockback), which a key pressed at the end of the tick would be too late for.
     */
    /** For the packet hooks: the AI is on and allowed to play here. */
    static boolean live() { return on && ready && !failed && blocked == null && w1 != null; }

    public static void knockback(Object packet) {   // public: called from Minecraft's own class (StutterAgent hook)
        if (!on || !ready || failed || blocked != null || w1 == null) return;
        try {
            Object me = Fight.fPlayer.get(Fight.client);
            if (me == null || AiItems.crystalStyle) return;   // no jump resets in crystal PvP
            if (velocityEntity == null) { velocityEntity = Refl.method(packet, "method_11818"); entityId = Fight.playerClass.getMethod("method_5628"); }
            if ((Integer) velocityEntity.invoke(packet) != (Integer) entityId.invoke(me)) return;
            if (!AiItems.maceStyle && Dsmp.active(true)) Dsmp.knockback(me, opponent);
            if (!(Boolean) Fight.onGround.invoke(me)) return;
            if (Dsmp.on && Dsmp.flyingOut()) return;   // flying out on purpose: no jump reset
            if (Dsmp.on && rng.nextInt(100) >= Tune.pct("jr")) return;   // sword brain: jump resets on jr% of hits (Tune, 85 by default)
            press(4, true);
            jrTicks = 2;   // the sword brain keeps jump held through its own key presses (it used to let go in the same tick: no reset)
            jumpResets++;
        } catch (Throwable ignored) {}
    }

    /**
     * One tick of the walk to the start button: face it, walk up to it, right-click it from 2.5 blocks (the game's own
     * block raycast picks it). Only if a button really is there (the setting belongs to one map). Gives up after 20 s.
     */
    private static boolean walkToButton(Object me) throws Exception {
        if (walk++ < 0) { release(); return true; }
        if (walk > 400 || !AiItems.isBlock(button[0], button[1], button[2], "button")) { walk = Integer.MIN_VALUE; release(); return false; }
        double dx = button[0] + 0.5 - Fight.num(Fight.getX, me), dz = button[2] + 0.5 - Fight.num(Fight.getZ, me);
        double dy = button[1] + 0.5 - (Double) Fight.eyeY.invoke(me), flat = Math.hypot(dx, dz);
        setYaw.invoke(me, (float) Math.toDegrees(Math.atan2(-dx, dz)));
        setPitch.invoke(me, (float) -Math.toDegrees(Math.atan2(dy, flat)));
        pressed = true;
        press(0, flat > 2.0); press(2, false); press(1, false); press(3, false); press(4, false); press(6, false);
        if (Math.sqrt(flat * flat + dy * dy) < 3.0) {
            updateCrosshair.invoke(gameRenderer.get(Fight.client), 1f);
            AiItems.use();   // right-click: presses the button
            System.out.println("[Orbit] AI pressed the start button at " + button[0] + " " + button[1] + " " + button[2]);
            walk = Integer.MIN_VALUE;
            release();
            quiet = 0;
        }
        return true;
    }

    /** The first hotbar slot holding that kind of item, or -1. */
    private static int hotbar(Object inv, Class<?> kind) throws Exception {
        for (int i = 0; i < 9; i++) if (kind.isInstance(Fight.getItem.invoke(getStack.invoke(inv, i)))) return i;
        return -1;
    }

    /** Eye to the nearest point of their hitbox: what the game's 3.0 reach is measured on. */
    static float reach(Object me, Object opp) throws Exception {
        Object b = bbox.invoke(opp);
        double ex = Fight.num(Fight.getX, me), ey = (Double) Fight.eyeY.invoke(me), ez = Fight.num(Fight.getZ, me);
        double dx = Math.max(boxF[0].getDouble(b) - ex, Math.max(0, ex - boxF[3].getDouble(b)));
        double dy = Math.max(boxF[1].getDouble(b) - ey, Math.max(0, ey - boxF[4].getDouble(b)));
        double dz = Math.max(boxF[2].getDouble(b) - ez, Math.max(0, ez - boxF[5].getDouble(b)));
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static float hp(Object e) throws Exception { return (Float) Fight.health.invoke(e) + (Float) Fight.absorption.invoke(e); }
    private static double wrap(double deg) { deg %= 360; return deg > 180 ? deg - 360 : deg < -180 ? deg + 360 : deg; }
    private static float[] logSoftmax(float[] o, int off, int n) {
        float max = Float.NEGATIVE_INFINITY; for (int i = 0; i < n; i++) max = Math.max(max, o[off + i]);
        double sum = 0; for (int i = 0; i < n; i++) sum += Math.exp(o[off + i] - max);
        float lse = max + (float) Math.log(sum);
        float[] lp = new float[n]; for (int i = 0; i < n; i++) lp[i] = o[off + i] - lse;
        return lp;
    }
    private static int sample(float[] lp) { double r = rng.nextDouble(), c = 0; for (int i = 0; i < lp.length; i++) { c += Math.exp(lp[i]); if (r < c) return i; } return lp.length - 1; }
    private static int argmax(float[] lp) { int b = 0; for (int i = 1; i < lp.length; i++) if (lp[i] > lp[b]) b = i; return b; }
}
