package orbit.agent;

/**
 * UHC tech for the AI pilot's sword brain (Dsmp), all with vanilla items and timing:
 *  - rod: cast at 3.4-7.5 blocks as they come in (or while they chase a combo on it): the bobber's hit stops their
 *    sprint and gives a little knockback, so our sprint hit lands first. Held until it hits (or 9 ticks), then the sword.
 *  - bow: 10-30 blocks off and nothing to fight up close: a full draw (20 ticks), aimed with their speed and the arrow's
 *    drop, let go; dropped at once if they rush in.
 *  - lava: they're on the ground 2.6-4 blocks off, not in water: lava at their feet, then it backs off (Dsmp reads
 *    keepOff) and takes the lava back with the empty bucket once they're out of it.
 * Each one has a cooldown and a switch in Tune (rod, bow, lava). Returns true while it has the hands.
 */
final class Uhc {
    private Uhc() {}

    static int rods, rodHits, bows, bowHits, lavas, xbows, lavaPicks;
    private static int arrowWatch, arrowHurt, mode, timer, slotBack = -1, rodCd, bowCd, lavaCd, oppHurtAt, lavaPick = -1;
    private static int[] lavaAt;
    static int keepOff;   // ticks Dsmp stays out of its lava
    private static final int NONE = 0, ROD = 1, BOW = 2, LAVA = 3, PICK = 4, XLOAD = 5, XSHOOT = 6, CLUTCH = 7, TRAP = 8, WALL = 9;
    private static int wallCd; static int walls;
    private static int[][] trap; private static int trapI, trapCd, trapOx, trapOz;
    static int boxes, boxBlocks;
    private static int clk, boxedUntil = -1, boxX, boxZ;
    private static Object boxOpp;
    private static int[] clutchAt;
    private static int lavaTries;
    private static int clockDbg;

    static boolean busy() { return mode != NONE; }

    static void reset() { mode = NONE; slotBack = -1; lavaAt = null; keepOff = 0; }

    /** One tick. comboed: it's taking hits in a row. */
    static boolean tick(Object me, Object opp, float[] obs, float dist, int myReadyIn, boolean comboed) throws Exception {
        clk++; boxOpp = opp;
        if (rodCd > 0) rodCd--;
        if (bowCd > 0) bowCd--;
        if (lavaCd > 0) lavaCd--;
        if (keepOff > 0) keepOff--;
        Object inv = Ai.inventory.invoke(me);
        int hurt = Fight.fHurt.getInt(opp);
        // Auto bucket (water clutch): a fall that would hurt (4+ blocks) with ground 1-3 blocks below: water on it now,
        // land in it (no fall damage), take it back. Above everything else: a big fall kills.
        if (mode != CLUTCH && Tune.on("clutch") && !(Boolean) Fight.onGround.invoke(me) && Ai.fall.getDouble(me) >= 3.5 && obs[9] < 0 && !(Boolean) Ai.inWater.invoke(me)) {
            int gy = groundBelow(me, 8);
            int w = gy != Integer.MIN_VALUE && Fight.num(Fight.getY, me) - (gy + 1) <= 3.2 ? AiItems.ensureId(me, inv, "minecraft:water_bucket") : -1;
            if (w >= 0 && gy != Integer.MIN_VALUE && Fight.num(Fight.getY, me) - (gy + 1) <= 3.2) {
                if (mode != NONE) { AiItems.holdUse(false); mode = NONE; }
                take(inv, w);
                Ai.setPitch.invoke(me, 90f);
                Ai.updateCrosshair.invoke(Ai.gameRenderer.get(Fight.client), 1f);
                AiItems.rightClick();
                clutchAt = new int[] {floor(Fight.num(Fight.getX, me)), gy + 1, floor(Fight.num(Fight.getZ, me))};
                mode = CLUTCH; timer = 0; AiItems.clutches++;
                System.out.println("[Orbit] AI water clutch (fall " + Ai.fall.getDouble(me) + ")");
                return true;
            }
        }
        if (mode == CLUTCH) {   // landed in it: the bucket back up, then the sword
            timer++;
            boolean down = (Boolean) Fight.onGround.invoke(me) || (Boolean) Ai.inWater.invoke(me);
            if (down && timer < 30 && clutchAt != null && AiItems.isBlock(clutchAt[0], clutchAt[1], clutchAt[2], "water")) {
                int b = AiItems.ensureId(me, inv, "minecraft:bucket");
                if (b >= 0) {
                    Ai.setSelected.invoke(inv, b);
                    face(me, clutchAt[0] + 0.5, clutchAt[1] + 0.1, clutchAt[2] + 0.5);
                    Ai.updateCrosshair.invoke(Ai.gameRenderer.get(Fight.client), 1f);
                    AiItems.rightClick();
                }
                clutchAt = null;
                return true;
            }
            if (down || timer >= 30) { back(inv); mode = NONE; clutchAt = null; return false; }
            Ai.setPitch.invoke(me, 90f);
            return true;
        }
        // The lava back, like a pro: they've caught fire (about 1.2 s after it went down), it's still in reach: take it
        // back now (they keep burning, it gets the bucket for the next one). Before the burning check: a lava that sets
        // itself alight is exactly the one to take back.
        if (lavaAt != null && mode == NONE && --lavaPick <= 0) {
            double lx = lavaAt[0] + 0.5 - Fight.num(Fight.getX, me), lz = lavaAt[2] + 0.5 - Fight.num(Fight.getZ, me);
            double ly = lavaAt[1] + 0.5 - (Double) Fight.eyeY.invoke(me);
            if (Math.sqrt(lx * lx + ly * ly + lz * lz) < 4.4 && AiItems.lavaSource(lavaAt[0], lavaAt[1], lavaAt[2]) && lavaTries++ < 3) {
                int b = AiItems.ensureId(me, inv, "minecraft:bucket");
                if (b >= 0) { take(inv, b); mode = PICK; timer = 0; lavaPicks++; return tick(me, opp, obs, dist, myReadyIn, comboed); }
            }
            if (lavaAt != null && !AiItems.lavaSource(lavaAt[0], lavaAt[1], lavaAt[2])) lavaAt = nearestLava(lavaAt);
            if (lavaTries >= 3) lavaAt = null;   // three tries that didn't take it: leave it
            if (lavaAt == null || lavaPick < -100) lavaAt = null;   // gone, or left behind for good
        }
        // Webbed or burning: the hands go to AiItems at once (water: the drain, putting the fire out), never a bow draw
        int mx = floor(Fight.num(Fight.getX, me)), my = floor(Fight.num(Fight.getY, me)), mz = floor(Fight.num(Fight.getZ, me));
        if (AiItems.isBlock(mx, my, mz, "cobweb") || AiItems.isBlock(mx, my + 1, mz, "cobweb") || Ai.onFire(me)) {
            if (mode != NONE) { back(inv); mode = NONE; }
            return false;
        }
        if (arrowWatch > 0) { arrowWatch--; if (hurt > arrowHurt) { bowHits++; AiItems.techScore++; arrowWatch = 0; } arrowHurt = hurt; }
        boolean oppGround = obs[26] > 0.5f, wet = (Boolean) Ai.inWater.invoke(opp);
        float closing = obs[4] * -0.5f;   // their speed toward it (blocks/tick), from the relative velocity along our look
        switch (mode) {
            case ROD: {
                timer++;
                if (timer == 1) { aimAt(me, opp, dist * 0.06, -Math.min(6, dist * 0.9)); AiItems.rightClick(); rods++; oppHurtAt = hurt; return true; }
                boolean hit = hurt > oppHurtAt;   // a fresh hurt flash (the bobber's hit)
                if (hit) { rodHits++; AiItems.techScore++; }
                if (hit || timer >= 9 || dist < 2.2f) { back(inv); mode = NONE; rodCd = hit ? 30 : 45; return false; }
                return true;
            }
            case BOW: {
                timer++;
                aimBow(me, opp);
                AiItems.holdUse(true);
                if (dist < 6f) { back(inv); mode = NONE; bowCd = 40; return false; }   // they rushed in: drop it, the sword
                if (timer >= 22) { arrowWatch = 16; arrowHurt = hurt; AiItems.holdUse(false); bows++; timer = 0; mode = -BOW; return true; }
                return true;
            }
            case -BOW: {   // the arrow's away: the sword back next tick
                back(inv); mode = NONE; bowCd = 30; return false;
            }
            case LAVA: {
                timer++;
                if (timer == 1) {
                    lavaAt = AiItems.leadBlock(me, opp, Tune.pct("lead"));   // where they're walking to, not where they were
                    face(me, lavaAt[0] + 0.5, lavaAt[1] - 0.02, lavaAt[2] + 0.5);   // the top of the block they stand on
                    Ai.updateCrosshair.invoke(Ai.gameRenderer.get(Fight.client), 1f);
                    AiItems.rightClick();
                    lavas++; keepOff = 30; lavaPick = 24; lavaTries = 0;
                    return true;
                }
                if (timer < 3) return true;
                lavaAt = nearestLava(lavaAt);   // the bucket can land it a block off (it aims at a face): find where it really is
                back(inv); mode = NONE; lavaCd = 120; return false;
            }
            case PICK: {
                timer++;
                if (timer == 1) {
                    face(me, lavaAt[0] + 0.5, lavaAt[1] + 0.1, lavaAt[2] + 0.5);
                    Ai.updateCrosshair.invoke(Ai.gameRenderer.get(Fight.client), 1f);
                    AiItems.rightClick();
                    return true;
                }
                back(inv); mode = NONE; lavaAt = null; return false;
            }
            case XLOAD: {   // load the crossbow (25 ticks, no Quick Charge) while it's far
                timer++;
                AiItems.holdUse(true);
                if (dist < 7f && timer < 26) { back(inv); mode = NONE; bowCd = 30; return false; }
                if (timer >= 27) { back(inv); mode = NONE; bowCd = 10; return false; }
                return true;
            }
            case XSHOOT: {   // a loaded crossbow: aim one tick, fire the next, sword back
                timer++;
                aimBow(me, opp);
                if (timer == 2) { arrowWatch = 14; arrowHurt = hurt; AiItems.rightClick(); xbows++; bows++; }
                if (timer >= 3) { back(inv); mode = NONE; bowCd = 20; return false; }
                return true;
            }
            case TRAP: {   // the box: one block every 4 ticks (a player's right-click rate), around them while they're webbed
                timer++;
                int ox = floor(Fight.num(Fight.getX, opp)), oz = floor(Fight.num(Fight.getZ, opp));
                if (ox != trapOx || oz != trapOz || dist > 5f) { back(inv); mode = NONE; trapCd = 100; return false; }   // they got out
                if (timer % 4 != 1) return true;
                int b = AiItems.blockSlot(me, inv);
                // mx my mz: its own block (from the web check above)
                while (trapI < trap.length) {
                    int[] p = trap[trapI++];
                    if (p[0] == mx && p[2] == mz && (p[1] == my || p[1] == my + 1)) continue;   // never into its own body
                    double ex = Fight.num(Fight.getX, me) - p[0] - 0.5, ey = (Double) Fight.eyeY.invoke(me) - p[1] - 0.5, ez = Fight.num(Fight.getZ, me) - p[2] - 0.5;
                    if (Math.sqrt(ex * ex + ey * ey + ez * ez) > 4.4) continue;
                    if (b >= 0 && AiItems.placeBlock(me, inv, b, p[0], p[1], p[2])) { boxBlocks++; return true; }
                }
                boxes++;
                if (boxBlocks >= 4) { boxedUntil = clk + 160; boxX = trapOx; boxZ = trapOz; }   // they're shut in: heal, then punish the break-out
                back(inv); mode = NONE; trapCd = 200;
                System.out.println("[Orbit] AI boxed them in (" + boxBlocks + " blocks)");
                return false;
            }
            case WALL: {   // comboed: a block between, head height then feet: their next swing hits the block, the chase stops
                timer++;
                if (timer % 4 != 1) return true;
                int b = AiItems.blockSlot(me, inv);
                while (trapI < trap.length) {
                    int[] p = trap[trapI++];
                    if (b >= 0 && AiItems.placeBlock(me, inv, b, p[0], p[1], p[2])) return true;
                }
                walls++; back(inv); mode = NONE; wallCd = 120; return false;
            }
            default: break;
        }

        // Block wall: being comboed (just hit again, 2+ in a row), them 1.8-4 blocks off: a block in the line between
        // (head height first, then feet). Their next hit hits the block; it turns the fight around.
        if (wallCd > 0) wallCd--;
        if (Tune.on("wall") && wallCd == 0 && comboed && Fight.fHurt.getInt(me) >= 8 && dist >= 1.8f && dist <= 4f && AiItems.blockSlot(me, inv) >= 0) {
            double dx = Fight.num(Fight.getX, opp) - Fight.num(Fight.getX, me), dz = Fight.num(Fight.getZ, opp) - Fight.num(Fight.getZ, me);
            double len = Math.max(1e-6, Math.hypot(dx, dz));
            int wx = floor(Fight.num(Fight.getX, me) + dx / len * 1.2), wz = floor(Fight.num(Fight.getZ, me) + dz / len * 1.2);
            int wy = floor(Fight.num(Fight.getY, me));
            if ((wx != mx || wz != mz) && (wx != floor(Fight.num(Fight.getX, opp)) || wz != floor(Fight.num(Fight.getZ, opp)))) {
                trap = new int[][] {{wx, wy + 1, wz}, {wx, wy, wz}}; trapI = 0;
                mode = WALL; timer = 0;
                return tick(me, opp, obs, dist, myReadyIn, comboed);
            }
        }
        // Box them in (pro troll): they're stuck in a web: blocks on all four sides at feet and head height, the side
        // facing it last, a roof on top. The web holds them while it builds.
        if (trapCd > 0) trapCd--;
        if (Tune.on("box") && trapCd == 0 && AiItems.oppWebbed && dist <= 4.2f && AiItems.blockSlot(me, inv) >= 0) {
            int[] lb = AiItems.leadBlock(me, opp, Tune.pct("lead"));   // where they'll be (prediction), their block if they're stuck
            int ox = lb[0], oy = lb[1], oz = lb[2];
            double dx = Fight.num(Fight.getX, me) - ox - 0.5, dz = Fight.num(Fight.getZ, me) - oz - 0.5;
            int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            java.util.Arrays.sort(sides, (p, q) -> Double.compare(p[0] * dx + p[1] * dz, q[0] * dx + q[1] * dz));   // far side first
            java.util.List<int[]> l = new java.util.ArrayList<>();
            for (int[] s : sides) l.add(new int[] {ox + s[0], oy, oz + s[1]});
            if (Tune.on("boxTall")) { for (int[] s : sides) l.add(new int[] {ox + s[0], oy + 1, oz + s[1]}); l.add(new int[] {ox, oy + 2, oz}); }
            // his way (his clip): a ring at their feet only, one high: they can't walk out of the web, and the sword
            // still reaches them over it - a box with a roof blocked its own hits
            trap = l.toArray(new int[0][]); trapI = 0; trapOx = ox; trapOz = oz;
            mode = TRAP; timer = 0; boxBlocks = 0;
            return tick(me, opp, obs, dist, myReadyIn, comboed);
        }
        if (AiItems.oppWebbed || (Boolean) Fight.usingItem.invoke(me)) return false;

        // rod: as they come in (opening), or to stop them chasing a combo on it
        int rod = Tune.on("rod") ? slot(inv, "minecraft:fishing_rod") : -1;
        if (rod >= 0 && rodCd == 0 && hurt == 0 && dist >= 3.4f && dist <= 7.5f && myReadyIn >= 2
                && (closing > 0.12f || comboed) && onLine(me, opp)) {
            take(inv, rod); mode = ROD; timer = 0;
            return tick(me, opp, obs, dist, myReadyIn, comboed);
        }
        // bow: at range and not being chased hard
        int bow = Tune.on("bow") ? slot(inv, "minecraft:bow") : -1;
        if (bow >= 0 && bowCd == 0 && dist >= 10f && dist <= 30f && closing < 0.35f && slot36(inv, "minecraft:arrow") >= 0 && onLine(me, opp)) {
            take(inv, bow); mode = BOW; timer = 0;
            return true;
        }
        // crossbow: a loaded one fires at 5-25 blocks (it's instant, no draw); an empty one loads while they're 12+ off
        int xb = Tune.on("bow") ? slot(inv, "minecraft:crossbow") : -1;
        if (xb >= 0 && bowCd == 0 && onLine(me, opp)) {
            boolean loaded = AiItems.crossbowLoaded(Ai.getStack.invoke(inv, xb));
            if (loaded && dist >= 5f && dist <= 25f && myReadyIn >= 3) { take(inv, xb); mode = XSHOOT; timer = 0; return tick(me, opp, obs, dist, myReadyIn, comboed); }
            if (!loaded && dist >= 8f && slot36(inv, "minecraft:arrow") >= 0) { take(inv, xb); mode = XLOAD; timer = 0; return true; }
        }
        // lava at their feet
        int lava = Tune.on("lava") ? slot(inv, "minecraft:lava_bucket") : -1;
        if (lava >= 0 && lavaCd == 0 && oppGround && !wet && dist >= 2.6f && dist <= 4.0f && obs[16] * 20 >= 8
                && !(Boolean) Ai.inWater.invoke(me)) {
            take(inv, lava); mode = LAVA; timer = 0;
            return tick(me, opp, obs, dist, myReadyIn, comboed);
        }
        return false;
    }

    /** The lava block nearest that spot (2 blocks around), or null. */
    private static int[] nearestLava(int[] at) throws Exception {
        if (at == null) return null;
        int[] best = null; int bd = 99;
        for (int dx = -2; dx <= 2; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -2; dz <= 2; dz++)
            if (AiItems.lavaSource(at[0] + dx, at[1] + dy, at[2] + dz) && dx * dx + dy * dy + dz * dz < bd) { bd = dx * dx + dy * dy + dz * dz; best = new int[] {at[0] + dx, at[1] + dy, at[2] + dz}; }
        return best;
    }

    /** The top solid block within depth under its feet (y), or MIN_VALUE. */
    private static int groundBelow(Object me, int depth) throws Exception {
        int x = floor(Fight.num(Fight.getX, me)), y = floor(Fight.num(Fight.getY, me)), z = floor(Fight.num(Fight.getZ, me));
        for (int i = 1; i <= depth; i++) if (!AiItems.isBlock(x, y - i, z, "air") && !AiItems.isBlock(x, y - i, z, "water")) return y - i;
        return Integer.MIN_VALUE;
    }

    /** Its box is holding them (built in the last 8 s, they're still standing in it). */
    static boolean boxedNow() {
        if (clk >= boxedUntil || boxOpp == null) return false;
        try { return (int) Math.floor(Fight.num(Fight.getX, boxOpp)) == boxX && (int) Math.floor(Fight.num(Fight.getZ, boxOpp)) == boxZ; } catch (Exception e) { return false; }
    }

    /** Within 2 blocks of its own lava: Dsmp doesn't walk on. */
    static boolean nearLava(Object me) throws Exception {
        if (lavaAt == null) return false;
        return Math.hypot(Fight.num(Fight.getX, me) - lavaAt[0] - 0.5, Fight.num(Fight.getZ, me) - lavaAt[2] - 0.5) < 2.2;
    }

    // a bow aim: where they'll be when the arrow gets there, lifted for its drop (full draw: 3 blocks/tick, gravity 0.05)
    private static void aimBow(Object me, Object opp) throws Exception {
        Object ov = Fight.getVel.invoke(opp);
        double ex = Fight.num(Fight.getX, me), ey = (Double) Fight.eyeY.invoke(me), ez = Fight.num(Fight.getZ, me);
        double tx = Fight.num(Fight.getX, opp), ty = Fight.num(Fight.getY, opp) + 1.1, tz = Fight.num(Fight.getZ, opp);
        double flat = Math.hypot(tx - ex, tz - ez), tt = flat / 2.85;
        tx += Fight.vx.getDouble(ov) * tt; tz += Fight.vz.getDouble(ov) * tt;
        flat = Math.hypot(tx - ex, tz - ez); tt = flat / 2.85;
        double drop = 0.5 * 0.05 * tt * tt;
        Ai.setYaw.invoke(me, (float) (Math.toDegrees(Math.atan2(tz - ez, tx - ex)) - 90));
        Ai.setPitch.invoke(me, (float) -Math.toDegrees(Math.atan2(ty + drop - ey, flat)));
    }

    // face them (their upper body plus lead), lifted by 'up' degrees for a thrown bobber
    private static void aimAt(Object me, Object opp, double lead, double up) throws Exception {
        Object ov = Fight.getVel.invoke(opp);
        double ex = Fight.num(Fight.getX, me), ey = (Double) Fight.eyeY.invoke(me), ez = Fight.num(Fight.getZ, me);
        double tx = Fight.num(Fight.getX, opp) + Fight.vx.getDouble(ov) * lead * 10, tz = Fight.num(Fight.getZ, opp) + Fight.vz.getDouble(ov) * lead * 10;
        double ty = Fight.num(Fight.getY, opp) + 1.2;
        Ai.setYaw.invoke(me, (float) (Math.toDegrees(Math.atan2(tz - ez, tx - ex)) - 90));
        Ai.setPitch.invoke(me, (float) (-Math.toDegrees(Math.atan2(ty - ey, Math.hypot(tx - ex, tz - ez))) + up));
    }

    private static void face(Object me, double x, double y, double z) throws Exception {
        double ex = Fight.num(Fight.getX, me), ey = (Double) Fight.eyeY.invoke(me), ez = Fight.num(Fight.getZ, me);
        Ai.setYaw.invoke(me, (float) (Math.toDegrees(Math.atan2(z - ez, x - ex)) - 90));
        Ai.setPitch.invoke(me, (float) -Math.toDegrees(Math.atan2(y - ey, Math.hypot(x - ex, z - ez))));
    }

    // a clear line from its eyes to their chest (no block in the way): a rod or an arrow would only hit the wall
    private static boolean onLine(Object me, Object opp) throws Exception {
        double ex = Fight.num(Fight.getX, me), ey = (Double) Fight.eyeY.invoke(me), ez = Fight.num(Fight.getZ, me);
        double tx = Fight.num(Fight.getX, opp), ty = Fight.num(Fight.getY, opp) + 1.2, tz = Fight.num(Fight.getZ, opp);
        double d = Math.sqrt((tx - ex) * (tx - ex) + (ty - ey) * (ty - ey) + (tz - ez) * (tz - ez));
        for (double s = 0.8; s < d - 0.6; s += 0.5) {
            double f = s / d;
            if (!AiItems.isBlock(floor(ex + (tx - ex) * f), floor(ey + (ty - ey) * f), floor(ez + (tz - ez) * f), "air")) return false;
        }
        return true;
    }

    private static void take(Object inv, int slot) throws Exception {
        int sel = (Integer) Ai.getSelected.invoke(inv);
        if (slotBack < 0) slotBack = sel;
        Ai.setSelected.invoke(inv, slot);
    }

    private static void back(Object inv) throws Exception {
        AiItems.holdUse(false);
        int sword = -1;
        for (int i = 0; i < 9; i++) if (AiItems.idOf(Ai.getStack.invoke(inv, i)).endsWith("_sword")) { sword = i; break; }
        Ai.setSelected.invoke(inv, sword >= 0 ? sword : Math.max(0, slotBack));
        slotBack = -1;
    }

    private static int slot(Object inv, String id) throws Exception {
        for (int i = 0; i < 9; i++) if (id.equals(AiItems.idOf(Ai.getStack.invoke(inv, i)))) return i;
        return -1;
    }

    private static int slot36(Object inv, String id) throws Exception {
        for (int i = 0; i < 36; i++) if (id.equals(AiItems.idOf(Ai.getStack.invoke(inv, i)))) return i;
        return -1;
    }

    private static int floor(double v) { return (int) Math.floor(v); }
}
