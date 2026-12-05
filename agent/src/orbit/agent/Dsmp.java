package orbit.agent;

import java.lang.reflect.Field;
import java.util.Random;

/**
 * Diamond SMP mode for the AI pilot: the Freekee_Fang trainer brain (Downloads\freekee-brain, which beat the old
 * datapack bot 9-1 and Orbit's own sword rules about 2-1) driving your player instead of the learned movement and the
 * generic sword rules. On in sword fights with a Diamond SMP kit (cobwebs or a shield). Items (gaps, water, pearls,
 * totem, pots, the axe stun, webs) stay AiItems'; this decides WHEN to web and does everything else:
 *
 *  - aim: smooth pursuit of where they are now (lead for the lag), a small drifting offset on the upper body
 *  - swings: sword charged plus a human beat; never into their hurt frames or a raised shield; crosshair on them in reach
 *  - crits: a jump 3-7 ticks before the charge so the hit lands falling, sprint off in the air; not while being comboed
 *  - shield: timed off THEIR arm swing (up just before their sword is charged), on their crit, after a hit, short taps;
 *    dropped to punish the moment their swing went into it
 *  - movement: W, fully random A/D, hold off at the edge of their reach when their sword is ready and ours isn't,
 *    S/W taps after a landed hit, sprint-jump in from range, KB displacement out of their crosshair
 */
final class Dsmp {
    private Dsmp() {}

    static boolean on;   // this tick is Diamond SMP mode (AiItems leaves the shield to it)
    private static final Random R = new Random();
    private static Field swinging, swingTicks;
    private static boolean oppSwinging, critPlan = true, blocking;
    private static int t, oppSwingTicks, oppSwingT = -100, sdir, st, tapS, tapW, kbT, kbSide, bct, webAt = -1;
    private static int fullT = -1, extra, critWait, blockT, blockStart = -100, rolledCycle = -100, reactBlockAt = -1, critBlockT = -100, hurtT = -100;
    private static int aimT;
    private static float lastReach = -1, rateNow, retreatYaw;
    private static int dodgeSide, sprintWait, landWait, flyT = -100, comboHits;
    static boolean hitNow;
    static boolean flyingOut() { return t - flyT < 20; }
    static int flyouts, deflects, lunges, delayed;   // per fight, for the coach (Ai's episode line)
    private static int pressUntil, urgentUntil, kbdPhase, kbdCd, webRollT, retreatUntil = -1, retreatCd;

    /** Backing off to heal (AiItems eats sooner while it's on). */
    static boolean retreating() { return t < retreatUntil; }
    static int webKnocks;
    private static double ax, ay, az, gx, gy, gz;
    private static Object lastOpp;
    static int swingsDone, critsDone, blocksDone;

    /** A Diamond SMP fight: sword kit (no mace, no crystals) with cobwebs or a shield. */
    static boolean active(boolean swordFight) {
        return swordFight;   // every sword fight: plain sword, UHC, Diamond SMP (it was webs/shield only; plain sword got the old rules)
    }

    /** One tick of the fight. Returns after pressing keys, turning, maybe a swing. */
    static void act(Object me, Object opp, float[] obs, int sinceLanded, int sinceGotHit, long clock) throws Exception {
        AiItems.ensureReady();   // its lookups (block reads, webs) before the first item tick
        t++;
        on = true;
        if (t % 400 == 0) System.out.println("[Orbit] AI dsmp: swings " + swingsDone + ", crits " + critsDone + ", shield ticks " + blocksDone);
        if (opp != lastOpp) { lastOpp = opp; Uhc.reset(); oppSwingT = -100; bct = 0; webAt = -1; blockT = 0; lastReach = -1; }
        if (swinging == null) { swinging = Fight.livingClass.getField("field_6252"); swingTicks = Fight.livingClass.getField("field_6279"); }
        boolean sw = swinging.getBoolean(opp);
        int tk = swingTicks.getInt(opp);
        if (sw && (!oppSwinging || tk < oppSwingTicks)) oppSwingT = t;
        oppSwinging = sw;
        oppSwingTicks = tk;

        // 0.5: the game reads the charge half a tick ahead too (12 ticks = full), else every swing waits a tick longer
        float cd = (Float) Fight.cooldown.invoke(me, 0.5f), per = (Float) Ai.cdPerTick.invoke(me);
        float dist = obs[3] * 8;
        boolean ground = obs[14] > 0.5f, oppBlocking = obs[27] > 0.5f, oppGround = obs[26] > 0.5f;
        double vy = obs[9] / 2.0, ovy = vy + obs[6] / 2.0;
        boolean falling = !ground && vy < 0, oppFalling = !oppGround && ovy < 0;
        boolean wet = (Boolean) Ai.inWater.invoke(me);
        int oppHurt = Fight.fHurt.getInt(opp);
        float ch = (float) Tune.get("charge");   // Intel: ~80% charge already gives a full sprint hit or crit
        if (cd < ch) fullT = -1;
        if (cd >= ch && fullT < 0) fullT = t;
        int myReadyIn = cd >= ch ? Math.max(0, fullT + extra - t) : Math.max(0, (int) Math.ceil((ch - cd) * per) + extra);
        int hisReadyIn = Math.max(0, 12 - (t - oppSwingT));
        boolean comboing = sinceLanded < Ai.COMBO_TICKS;
        boolean comboed = bct >= 1 && t - hurtT < 30;
        // most aggro: they're eating (using an item, not blocking) or low, or their shield is down from our stun: on them
        boolean oppEating = (Boolean) Fight.usingItem.invoke(opp) && !oppBlocking;
        boolean press = oppEating || obs[17] * 20 <= 8 || t < pressUntil;
        float reach = Ai.reach(me, opp);

        // ---- losing (3+ hearts behind, 6 or less, being comboed): back off - web them, run, heal (AiItems), come back
        float myHp = obs[16] * 20, theirHp = obs[17] * 20;
        // Only with something to heal on (golden apples): in plain sword there's nothing to eat, so it fights its way out
        // (W + strafe flying out of their combo, jump resets) instead of running.
        boolean canHeal = AiItems.features[4] > 0;
        if (!retreating() && canHeal && t >= retreatCd && myHp <= 12 && theirHp - myHp >= 6 && comboed) {
            retreatUntil = t + 200;
            retreatCd = t + 400;
            webAt = t; urgentUntil = t + 10;
            retreatYaw = awayYaw(me, opp) + (R.nextBoolean() ? 20 : -20);   // the way out, picked once (a slight curve)
        }
        if (retreating() && (myHp >= 16 || dist > 18 || !canHeal)) retreatUntil = -1;
        if (retreating()) {
            // One smooth turn away (no more flicking every tick), run while they're close, stand and eat once there's room,
            // then the normal aim turns it back to them smoothly.
            retreatYaw += (float) wrap(awayYaw(me, opp) + (retreatYaw - awayYaw(me, opp) > 0 ? 20 : -20) - retreatYaw) * 0.05f;
            float cy = (Float) Fight.getYaw.invoke(me);
            Ai.setYaw.invoke(me, cy + (float) clamp(wrap(retreatYaw - cy) * 0.35, 24));
            float cp = (Float) Fight.getPitch.invoke(me);
            Ai.setPitch.invoke(me, cp + (5f - cp) * 0.3f);
            boolean run = dist < 8;
            Ai.press(0, run); Ai.press(2, false); Ai.press(1, false); Ai.press(3, false);
            Ai.press(4, run && ground); Ai.press(6, run);
            AiItems.tick(me, opp, obs, clock);
            return;
        }

        // ---- health game sense (his call): behind (e.g. 2 hearts vs 4) = no crit trades in the open, only crits inside our
        // own combo, hold spacing while their sword is ready and take the first sprint hit into a combo; well ahead = press.
        boolean behind = myHp <= 12 && theirHp - myHp >= 3 && Tune.on("hpSense");
        boolean ahead = myHp - theirHp >= 4 && Tune.on("hpSense");
        if (ahead) press = true;
        // ---- movement
        // Where their crosshair points relative to it: the point on their look line nearest to it. Strafing away from
        // that makes them miss (an HT1 strafe), instead of a random side.
        {
            double mx = Fight.num(Fight.getX, me), mz = Fight.num(Fight.getZ, me), ox0 = Fight.num(Fight.getX, opp), oz0 = Fight.num(Fight.getZ, opp);
            double oyw = Math.toRadians((Float) Fight.getYaw.invoke(opp)), lx = -Math.sin(oyw), lz = Math.cos(oyw);
            double tt = (mx - ox0) * lx + (mz - oz0) * lz, offX = ox0 + lx * tt - mx, offZ = oz0 + lz * tt - mz;
            double myw = Math.toRadians((Float) Fight.getYaw.invoke(me));
            double left = offX * Math.cos(myw) + offZ * Math.sin(myw);   // A moves along (cos yaw, sin yaw)
            dodgeSide = left > 0.05 ? 2 : left < -0.05 ? 1 : dodgeSide;   // they aim to its left: D; to its right: A
        }
        if (--st <= 0) strafeRoll();
        int fb = 1, side = dist <= 16 ? sdir : 0;
        // Strafe only when it's needed (his call): to get out of their combo, or a quick dodge when their sword is about to be
        // ready and it's in their reach. Every other moment: straight on them, the spacing done with W/S taps.
        boolean needStrafe = comboed || (hisReadyIn <= 2 && dist <= 3.6f && !comboing);
        if (!needStrafe && !Tune.on("freeStrafe")) side = 0;
        else if (needStrafe && dodgeSide != 0) side = dodgeSide;
        boolean jump = false;
        if (dist > 5.5f) {
            if (ground && R.nextInt(100) < Tune.pct("sjump")) jump = true;   // sprint-jump in
            if (dist > 9) side = 0;
        } else {
            boolean hold = Tune.on("hold") && !press && !comboing && !(comboed && myReadyIn <= 2) && hisReadyIn <= (behind ? 4 : 1) && myReadyIn > (behind ? 2 : 5) && dist <= (behind ? 4.2f : 3.7f);
            if (hold) { fb = 0; if (side == 0) side = R.nextBoolean() ? 1 : 2; }
            if (dist < 2.4f && !comboing && !comboed && !press) fb = 0;
            // 3-block spacing: where they will be when our sword is charged (how fast the gap is closing x ticks left).
            // Coming in too close: let go of W (a W-tap), very close with their sword ready: an S-tap; too far: W.
            // So the hit goes out at ~3 blocks - walking in, and chasing a combo.
            double rate = lastReach < 0 ? 0 : reach - lastReach;
            double pred = reach + rate * Math.min(myReadyIn, 8);
            if (myReadyIn > 0 && !comboed && !press && !AiItems.oppWebbed) {
                if (pred < Tune.get("spLo")) fb = pred < Tune.get("spLo") - 0.25 && hisReadyIn <= 3 && R.nextInt(100) < Tune.pct("stapClose") ? 2 : 0;   // Tier 1 spaces with S-taps (Marlow: back 9% vs 3%)
                else if (pred > Tune.get("spHi") && !hold) fb = 1;
            }
            if (t - hurtT <= 2 && reach < 2.2f && myReadyIn <= 1 && Tune.on("deflect")) tapS = Math.max(tapS, 1);   // S-tap deflection: too close, a tick of S first
        if (tapS > 0) { tapS--; fb = 2; }
            else if (tapW > 0) { tapW--; fb = 0; }
            if (ground && !critPlan && R.nextInt(100) < Tune.pct("hop")) jump = true;   // random hops: off for Tier 1 (0)
        }
        rateNow = lastReach < 0 ? 0 : reach - lastReach;   // how fast the gap closes (blocks a tick, negative = closing)
        lastReach = reach;
        if (critPlan && wet) critPlan = false;
        // Tier 1 crit math: a crit only when it's free (they fly from our hit, or their sword is well behind ours: in an
        // even trade the ground hit lands first), and only if the jump works out: a jump falls from ~6 ticks on, so jump
        // when the sword is 5-7 ticks from ready and where they'll be by the fall is 2.2-3.0 blocks.
        boolean freeCrit = comboing || !behind && hisReadyIn > myReadyIn + Tune.pct("critGap") || AiItems.oppWebbed;   // behind on health: crits only inside our combo   // critGap: how far behind their sword must be
        double atFall = reach + rateNow * 6;
        // a sprint-jump closes ~0.3 blocks a tick on its own, so "where they'll be" may sit past 3.0 and still be in reach
        // by the swing (the narrow 2.2-3.0 window skipped most combo crits: 18% crits vs Tier 1s' 56% air swings)
        if (critPlan && freeCrit && !comboed && ground && myReadyIn >= Tune.pct("critJ0") && myReadyIn <= Tune.pct("critJ1") && atFall >= Tune.get("critLo") && atFall <= Tune.get("critHi") && blockT == 0) jump = true;
        // Webs: never walk into one. Them stuck at the feet: stay at ~2.6 and hit the upper body (crits from the edge).
        // Stuck feet AND head: no part of them can be hit, so stay out of it (and heal, AiItems' eating rule).
        if (AiItems.oppHeadWebbed && dist < 3.6f) { fb = 0; jump = false; if (side == 0) side = sdir == 0 ? 1 : sdir; }
        else if (AiItems.oppWebbed && dist < 3.2f) { fb = dist < 2.6f ? 2 : 0; side = 0; jump = false; }   // they're webbed: stop outside the web (momentum carried it in), combo from ~2.8   // stuck in a web (and its ring): stand at ~2.8 straight on and keep comboing over the blocks
        double yawR = Math.toRadians((Float) Fight.getYaw.invoke(me));
        int ax0 = (int) Math.floor(Fight.num(Fight.getX, me) - Math.sin(yawR) * 0.7), az0 = (int) Math.floor(Fight.num(Fight.getZ, me) + Math.cos(yawR) * 0.7);
        int fy0 = (int) Math.floor(Fight.num(Fight.getY, me));
        int ax1 = (int) Math.floor(Fight.num(Fight.getX, me) - Math.sin(yawR) * 1.4), az1 = (int) Math.floor(Fight.num(Fight.getZ, me) + Math.cos(yawR) * 1.4);   // sprinting covers ~0.3 a tick: look 1.4 ahead too
        // Obstacles (walls, its own box, ice blocks): a one-block step ahead: jump up it; a wall: slide round the free side.
        int ox1 = (int) Math.floor(Fight.num(Fight.getX, me) - Math.sin(yawR) * 0.8), oz1 = (int) Math.floor(Fight.num(Fight.getZ, me) + Math.cos(yawR) * 0.8);
        if (fb == 1 && Tune.on("avoid") && AiItems.solid(ox1, fy0, oz1)) {
            boolean wall = AiItems.solid(ox1, fy0 + 1, oz1) || AiItems.solid(ox1, fy0 + 2, oz1);
            if (!wall && ground) jump = true;
            else if (wall) {
                double lx = Math.cos(yawR), lz = Math.sin(yawR);   // A moves along (cos yaw, sin yaw)
                boolean leftFree = !AiItems.solid((int) Math.floor(Fight.num(Fight.getX, me) + lx), fy0, (int) Math.floor(Fight.num(Fight.getZ, me) + lz)) && !AiItems.solid((int) Math.floor(Fight.num(Fight.getX, me) + lx), fy0 + 1, (int) Math.floor(Fight.num(Fight.getZ, me) + lz));
                boolean rightFree = !AiItems.solid((int) Math.floor(Fight.num(Fight.getX, me) - lx), fy0, (int) Math.floor(Fight.num(Fight.getZ, me) - lz)) && !AiItems.solid((int) Math.floor(Fight.num(Fight.getX, me) - lx), fy0 + 1, (int) Math.floor(Fight.num(Fight.getZ, me) - lz));
                side = leftFree ? 1 : rightFree ? 2 : side;
                if (!leftFree && !rightFree) fb = 0;
            }
        }
        // Boxed them in: heal (AiItems eats), stand ~3 out straight on, crit ready for the moment they break out (the punish)
        if (Uhc.boxedNow()) { fb = dist < 2.8f ? 2 : dist > 3.4f ? 1 : 0; side = 0; critPlan = true; jump = false; }
        boolean webAhead = AiItems.web(ax0, fy0, az0) || AiItems.web(ax0, fy0 + 1, az0) || AiItems.web(ax1, fy0, az1) || AiItems.web(ax1, fy0 + 1, az1);
        if (fb == 1 && webAhead) { fb = 0; jump = false; if (side == 0) side = 1 + R.nextInt(2); }
        if (fb == 1 && (AiItems.isBlock(ax0, fy0, az0, "lava") || AiItems.isBlock(ax0, fy0 - 1, az0, "lava") || Uhc.keepOff > 0 && dist < 3.2f || Uhc.nearLava(me))) { fb = Uhc.keepOff > 0 && dist < 2.6f ? 2 : 0; jump = false; if (side == 0) side = 1 + R.nextInt(2); }   // never into lava (its own UHC lava too)
        if (AiItems.swimAway) { fb = 2; jump = false; if (side == 0) side = 1 + R.nextInt(2); }
        if (kbT > 0) { kbT--; side = kbSide; fb = webAhead ? 0 : 1; }   // W while flying, unless that flies it into a web
        if (oppBlocking && dist < 5f && AiItems.hasAxe) { fb = 1; jump = false; }   // shield up: straight in to axe range, the stun comes the first tick in reach   // W + strafe while flying: the knockback curves around them
        // the hit goes out sprinting: W held the tick before the sword is ready (a standing ground hit is a sweep: weak
        // knockback, no combo; the server only knows the sprint a tick after the key)
        if (ground && myReadyIn <= 1 && reach <= 3.4f && blockT == 0 && !AiItems.oppWebbed && !retreating() && !flyingOut()) fb = 1;   // W the tick before the swing (sprinting from 4.2 walked it into their reach early: 49.7% -> 46%)
        // Fly-out (Intel): their hit is coming and ours can't go first: hold S and jump just before it lands, fly out of
        // the trade, then land and sprint back in with full momentum (sprinting straight back in = no momentum = stunned).
        if (Tune.on("flyout") && sinceLanded > 6 && !press && ground && hisReadyIn <= 2 && reach <= 3.5f && myReadyIn >= 2 && blockT == 0 && !AiItems.oppWebbed && t - flyT > 20) { flyT = t; flyouts++; }   // coached: fly out whenever their hit beats ours
        if (t - flyT <= 2 || t - flyT < 20 && !ground) { fb = 2; side = 0; if (ground && t - flyT <= 2) jump = true; }
        // Lunge (Intel): they're backing out of our combo: sprint-jump after them, the hit lands as we come down
        if (Tune.on("lunge") && comboing && ground && dist > 3.4f && dist < 5.5f && rateNow > 0.04f && myReadyIn <= 6 && !AiItems.oppWebbed) { fb = 1; jump = true; lunges++; }
        if (Ai.jrTicks > 0) { Ai.jrTicks--; jump = true; }   // a jump reset the knockback hook asked for
        boolean sprint = fb == 1 && blockT == 0 && !(critPlan && !ground);
        Ai.press(0, fb == 1); Ai.press(2, fb == 2);
        Ai.press(1, side == 1); Ai.press(3, side == 2);
        Ai.press(4, jump);
        Ai.press(6, sprint);
        if (!sprint && (Boolean) Fight.sprinting.invoke(me) && critPlan && !ground) Ai.setSprinting.invoke(me, false);

        // ---- KB displacement into a web (Marlow): knockback flies along where the attacker LOOKED, and the server still
        // has last tick's look when the hit packet arrives. A web beside them with our hit due next tick: look from them
        // toward the web now; next tick flick back onto them and hit - they fly into the web.
        double ox = Fight.num(Fight.getX, opp), oz = Fight.num(Fight.getZ, opp);
        if (kbdPhase == 1) {
            kbdPhase = 0;
            double ex1 = Fight.num(Fight.getX, me), ey1 = (Double) Fight.eyeY.invoke(me), ez1 = Fight.num(Fight.getZ, me), ty1 = Fight.num(Fight.getY, opp) + 1.3;
            Ai.setYaw.invoke(me, (float) (Math.toDegrees(Math.atan2(oz - ez1, ox - ex1)) - 90));
            Ai.setPitch.invoke(me, (float) -Math.toDegrees(Math.atan2(ty1 - ey1, Math.hypot(ox - ex1, oz - ez1))));
            Ai.updateCrosshair.invoke(Ai.gameRenderer.get(Fight.client), 1f);
            Object hr0 = Fight.fCrosshair.get(Fight.client);
            if (myReadyIn == 0 && reach <= 3.0f && hr0 != null && Fight.entityHit.isInstance(hr0) && Fight.hitEntity.invoke(hr0) == opp) {
                Ai.noteSwing(reach, false);
                Ai.doAttack.invoke(Fight.client);
                swingsDone++; webKnocks++; fullT = -1; critPlan = true; critWait = 0;
                System.out.println("[Orbit] AI knocked them toward a web/hole");
                return;
            }
        } else if (Tune.on("kbd") && kbdCd <= t && myReadyIn == 1 && reach <= 3.0f && !comboed && !oppBlocking && !AiItems.oppWebbed && blockT == 0) {
            double[] web = AiItems.webBeside(opp);
            if (web == null) web = AiItems.holeBeside(opp);   // Lesson 49: or into a hole
            if (web != null) {
                Ai.setYaw.invoke(me, (float) (Math.toDegrees(Math.atan2(web[1] - oz, web[0] - ox)) - 90));
                kbdPhase = 1;
                kbdCd = t + 40;
                return;
            }
        }

        // ---- aim: where they are now plus the lag of a 0.8 follow, a drifting point on the upper body
        if (--aimT <= 0) { aimT = 20 + R.nextInt(20); gx = (R.nextInt(25) - 12) * 0.01; gz = (R.nextInt(25) - 12) * 0.01; gy = (R.nextInt(31) - 30) * 0.01; }
        ax += (gx - ax) * 0.08; az += (gz - az) * 0.08; ay += (gy - ay) * 0.08;   // HT1-smooth: the aim point glides, never jumps
        Object ov = Fight.getVel.invoke(opp);
        double lead = (1 - 0.8) / 0.8;
        double tx = Fight.num(Fight.getX, opp) + Fight.vx.getDouble(ov) * lead + ax, tz = Fight.num(Fight.getZ, opp) + Fight.vz.getDouble(ov) * lead + az;
        double ty = Fight.num(Fight.getY, opp) + 1.62 + ay;
        double ex = Fight.num(Fight.getX, me), ey = (Double) Fight.eyeY.invoke(me), ez = Fight.num(Fight.getZ, me);
        double wantYaw = Math.toDegrees(Math.atan2(tz - ez, tx - ex)) - 90, wantPitch = -Math.toDegrees(Math.atan2(ty - ey, Math.hypot(tx - ex, tz - ez)));
        float cy = (Float) Fight.getYaw.invoke(me), cp = (Float) Fight.getPitch.invoke(me);
        double dy = wrap(wantYaw - cy), dp = wantPitch - cp;
        boolean due = myReadyIn <= 2 && reach <= 3.4f;   // the swing is coming: lock on, no drift (every swing goes out on target)
        if (due) { ax *= 0.5; az *= 0.5; ay = ay * 0.5 + (-0.25) * 0.5; }
        double gain = due ? Math.max(Tune.get("aim"), 0.9) : Tune.get("aim"), cap = due ? Math.max(Tune.get("turn"), 40) : Tune.get("turn");   // smooth tracking (0.8 a tick snapped like a flick every time they moved)
        double sy = clamp(dy * gain + R.nextGaussian() * 0.05, cap), spch = clamp(dp * gain * 0.8 + R.nextGaussian() * 0.03, cap);
        Ai.setYaw.invoke(me, cy + (float) sy);
        Ai.setPitch.invoke(me, (float) Math.max(-90, Math.min(90, cp + spch)));

        // a web in the gap between hits: our sword recharging, them on the ground 2.2-4 blocks off, not webbed already
        if (webAt < 0 && myReadyIn >= 4 && dist >= 2.2f && dist <= 4f && oppGround && !AiItems.oppWebbed && t >= webRollT) {
            webRollT = t + 30;
            if (R.nextInt(100) < Tune.pct("web")) webAt = t;
        }

        // ---- items (eating, water, pearls, pots, the axe stun, webs on our timing)
        // UHC: rod, bow, lava (Uhc); water at its feet when it's being comboed (AiItems)
        if (Uhc.tick(me, opp, obs, dist, myReadyIn, comboed)) { if (blockT > 0) stopBlock(); return; }
        if (bct >= Tune.pct("comboWater") && t - hurtT < 6 && myHp <= 14) AiItems.waterNow = true;
        hitNow = myReadyIn == 0 && reach <= 3.0f && oppHurt < 3 && !oppBlocking;   // AiItems: a webbed AI hits before it waters
        AiItems.tactic = wantWeb() ? AiItems.T_WEB : AiItems.tactic == AiItems.T_WEB ? AiItems.T_NONE : AiItems.tactic;
        boolean busy = AiItems.tick(me, opp, obs, clock);
        if (busy) { if (blockT > 0) stopBlock(); return; }

        // ---- shield: timed off their arm swing
        boolean canShield = AiItems.hasShield && "minecraft:shield".equals(AiItems.offhandId(me)) && !AiItems.shieldCooling(me);
        if (blockT > 0) {
            blockT--;
            blocksDone++;
            boolean punish = myReadyIn == 0 && reach <= 3.0f && hisReadyIn >= 4 && t - blockStart >= 5;
            // Freekee's shield crit: they swung into the shield and their sword is 8+ ticks off: drop it, jump, crit on the
            // way down (a guaranteed crit to start the trade) instead of a plain ground hit
            boolean critPunish = t - blockStart >= 5 && hisReadyIn >= 8 && reach <= 3.4f && ground && Tune.on("shieldCrit");
            if (critPunish) { stopBlock(); critPlan = true; critWait = 0; Ai.press(4, true); return; }
            if (punish || blockT == 0 || !canShield) stopBlock();
            else { AiItems.holdUse(true); return; }
        } else if (canShield && dist <= 4.0f && !AiItems.oppWebbed && (dist <= 3.6f || rateNow < -0.02f) && t - hurtT > 8) {   // Freekee's rule (his call to keep): close or closing in, not right after being hit   // close or closing in, not just after a hit (Freekee)
            if (hisReadyIn >= 1 && hisReadyIn <= 5 && myReadyIn > hisReadyIn + 1 && rolledCycle != oppSwingT) {
                rolledCycle = oppSwingT;
                if (R.nextInt(100) < Tune.pct("shield")) raise();
            } else if (oppFalling && reach <= 3.6f && myReadyIn > 2 && critBlockT < t - 15) {
                critBlockT = t;
                if (R.nextInt(100) < Tune.pct("critBlock")) raise();
            } else if (t == reactBlockAt) {
                raise();
            } else if (myReadyIn >= 4 && R.nextInt(1000) < Tune.pct("shieldIdle")) {
                raise();
            }
            if (blockT > 0) { AiItems.holdUse(true); return; }
        }

        // ---- the swing
        if (myReadyIn > 0 || oppHurt >= 3 || oppBlocking || AiItems.oppHeadWebbed) return;
        // Crits (HT1 style: nearly every hit off a jump): the game's own crit check, sprint already off. On the ground with
        // a crit planned: jump now; rising: wait; falling but the server still thinks it sprints: one more tick. A jump
        // peaks in ~6 ticks, so it waits up to 9 (it used to give up after 4, still rising: 18% crits).
        // Crits: falling with sprint off is a crit. Only waits while already in the air (the pre-jump above times the
        // jump so the charge is ready on the way down); on the ground it hits at once (hit first).
        boolean sprintingNow = (Boolean) Fight.sprinting.invoke(me);
        boolean critNow = falling && !sprintingNow && !wet;
        // the race for the first hit: their sword is ready (or about to be) too: swing the first tick they're in reach,
        // nothing that delays it (sprint wait, crit fall, waiting for them to land) - the first hit wins the trade
        boolean race = hisReadyIn <= 2 && !comboing && Tune.on("firstHit");
        boolean deflect = (t - hurtT <= 3 && Tune.on("deflect")) || race;   // Intel: sprint hit right after they hit you: the one hit first rebuilds momentum first
        if (comboing && !oppGround && !deflect && Tune.on("waitLand") && reach <= 2.9f && landWait++ < 5) return;   // mid-combo: hit them once they've landed (an air hit sends them down: falling knockback breaks the combo)
        boolean freeNow = comboing || !behind && hisReadyIn > Tune.pct("critGap") || AiItems.oppWebbed;   // waiting for the fall only while they can't answer
        if (critPlan && freeNow && !deflect && !comboed && !ground && !critNow && !wet && reach <= 3.6f && critWait++ < 6) {
            if (sprintingNow) Ai.setSprinting.invoke(me, false);
            return;
        }
        if (reach > 3.0f) return;
        // no sweeps: on the ground and not sprinting yet, wait up to 2 ticks for the sprint (W is held above)
        if (ground && !sprintingNow && !critNow && !comboed && !AiItems.oppWebbed && sprintWait++ < 2) return;   // always a sprint hit (his call), even in the race
        Ai.updateCrosshair.invoke(Ai.gameRenderer.get(Fight.client), 1f);
        Object hr = Fight.fCrosshair.get(Fight.client);
        if (hr == null || !Fight.entityHit.isInstance(hr) || Fight.hitEntity.invoke(hr) != opp) return;
        if (critNow) critsDone++;
        if (deflect) deflects++;
        Ai.noteSwing(reach, critNow);
        Ai.doAttack.invoke(Fight.client);
        swingsDone++;
        fullT = -1;
        extra = R.nextInt(1);
        if (R.nextInt(100) < Tune.pct("late")) extra += 2 + R.nextInt(5);   // human late swings: 0 for Tier 1
        int vr = Tune.pct("variety");   // variety (0-100, his call): harder to read - the odd swing a tick or two late, taps and strafes of random length
        if (R.nextInt(100) < vr / 3) extra += 1 + R.nextInt(2);
        critPlan = R.nextInt(100) < Tune.pct("crit");   // Tier 1 style (Marlow: 76% of his swings come from the air, 18% sprinting): crit-heavy
        critWait = 0; sprintWait = 0; landWait = 0;
        if (R.nextInt(100) < 35) strafeRoll();
    }

    private static void raise() {
        int j = R.nextInt(100);
        blockT = j < 50 ? 6 + R.nextInt(5) : j < 85 ? 10 + R.nextInt(7) : 16 + R.nextInt(9);
        blockStart = t;
    }

    private static void stopBlock() throws Exception {
        blockT = 0;
        AiItems.holdUse(false);
    }

    /** Off: hand the shield back to AiItems. */
    static void off() { on = false; }

    static boolean wantWeb() {
        return webAt >= 0 && t >= webAt && t <= webAt + 20;
    }

    static void webbed() { webAt = -1; }

    static void landed() {
        bct = 0;
        comboHits++;
        if (comboHits >= 2 && comboHits <= 4 && R.nextInt(100) < Tune.pct("delayHit")) { extra += 3 + R.nextInt(3); tapW = 3 + R.nextInt(2); delayed++; return; }   // Intel: a delayed sprint hit 2-4 hits in launches their jump reset
        int j = R.nextInt(100);
        int sp = Tune.pct("stap"), wp = Tune.pct("wtap");
        int vt = Tune.pct("variety") >= 50 ? R.nextInt(2) : 0;
        if (j < sp) tapS = 1 + R.nextInt(2) + vt;
        else if (j < sp + wp) {
            tapW = 1 + R.nextInt(2);
            if (R.nextInt(100) < 30 && webAt < 0) webAt = t + 3 + R.nextInt(4);   // W-tap web: where the knockback drops them
        }
        if (R.nextInt(100) < 45) flip();
        if (R.nextInt(100) < 8 && webAt < 0) webAt = t + 3 + R.nextInt(4);
    }

    static void gotHit() {
        comboHits = 0;
        bct++;
        hurtT = t;
        if (bct >= 2) { flip(); st = 8 + R.nextInt(7); }
        if (bct == 1 && R.nextInt(100) < 12 && webAt < 0) webAt = t + 8 + R.nextInt(15);
        if (bct >= 2 && R.nextInt(100) < 25 && webAt < 0) webAt = t + 5 + R.nextInt(10);
        else if (R.nextInt(100) < Tune.pct("hitShield") && reactBlockAt < t) reactBlockAt = t + 6 + R.nextInt(11);   // shielding after a sprint hit is the worst time (Freekee): 0 by default
    }

    static void stunned() { webAt = t + 2 + R.nextInt(3); urgentUntil = t + 25; critPlan = true; pressUntil = t + 60; }

    /** A web that skips the cooldown: right after a stun. */
    static boolean urgentWeb() { return t < urgentUntil; }

    /** Their knockback just arrived (Ai.knockback): strafe out of their crosshair for a few ticks while flying. */
    static void knockback(Object me, Object opp) throws Exception {
        if (opp == null) return;
        double dx = Fight.num(Fight.getX, me) - Fight.num(Fight.getX, opp), dz = Fight.num(Fight.getZ, me) - Fight.num(Fight.getZ, opp);
        double len = Math.max(1e-6, Math.hypot(dx, dz));
        double oy = Math.toRadians((Float) Fight.getYaw.invoke(opp)), my = Math.toRadians((Float) Fight.getYaw.invoke(me));
        double ox = dx / len + Math.sin(oy), oz = dz / len - Math.cos(oy);   // (from them to us) minus (where they look)
        double left = ox * Math.cos(my) + oz * Math.sin(my);                  // A moves along (cos yaw, sin yaw)
        kbSide = Math.abs(left) < 0.05 ? 1 + R.nextInt(2) : left > 0 ? 1 : 2;
        // edge check: where each side would land it (knocked ~2.5 back, curved ~1.2 sideways); no ground under it = a drop
        double mx = Fight.num(Fight.getX, me), mz = Fight.num(Fight.getZ, me), myY = Fight.num(Fight.getY, me);
        double lx = Math.cos(my), lz = Math.sin(my);   // A (left) in the world
        int s0 = kbSide;
        kbSide = 0;   // no side lands on ground (a 1-wide bridge, the Bedwars clip): no strafe, just W - the least knockback
        for (int k = 0; k < 2; k++) {
            int s = k == 0 ? s0 : 3 - s0;
            double sg = s == 1 ? 1 : -1;
            double px = mx + dx / len * 2.0 + lx * sg * 1.2, pz = mz + dz / len * 2.0 + lz * sg * 1.2;
            if (AiItems.groundUnder(px, myY, pz, 4)) { kbSide = s; break; }
        }
        kbT = 8 + R.nextInt(5);
        // then keep circling the same way (aim stays on them): around to their side or back, out of their aim (the ranked-sword clip)
        sdir = kbSide;
        st = kbT + 8 + R.nextInt(8);
    }

    private static void strafeRoll() {
        int j = R.nextInt(100);
        if (dodgeSide != 0 && j < Tune.pct("strafeSmart")) { int L = Math.max(2, Tune.pct("strafeLen")); sdir = dodgeSide; st = L - 1 + R.nextInt(L); return; }   // Tier 1s switch ~5x a second: short strafes   // away from their aim, re-read often
        sdir = j < 10 ? 0 : j < 55 ? 1 : 2;
        j = R.nextInt(100);
        st = j < 30 ? 2 + R.nextInt(4) : j < 80 ? 6 + R.nextInt(9) : 15 + R.nextInt(16);
    }

    private static void flip() {
        sdir = sdir == 0 ? 1 + R.nextInt(2) : 3 - sdir;
        st = 6 + R.nextInt(9);
    }

    private static float awayYaw(Object me, Object opp) throws Exception {
        return (float) (Math.toDegrees(Math.atan2(Fight.num(Fight.getZ, me) - Fight.num(Fight.getZ, opp), Fight.num(Fight.getX, me) - Fight.num(Fight.getX, opp))) - 90);
    }

    private static double wrap(double d) { d %= 360; return d > 180 ? d - 360 : d < -180 ? d + 360 : d; }
    private static double clamp(double v, double m) { return Math.max(-m, Math.min(m, v)); }
}
