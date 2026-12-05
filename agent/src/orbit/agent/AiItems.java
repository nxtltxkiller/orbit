package orbit.agent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.function.Predicate;

/**
 * The AI's items besides its weapons, built in like its aim. Whatever the kit holds: items on the hotbar are used
 * directly, items in the main inventory are swapped onto a spare hotbar slot first (the inventory's number-key
 * swap), so a kit like Theobald's kit 3 (water, mace and potions in the inventory) works as it is.
 *  - Totem: health 12 or less, or right after one popped: a totem goes straight to the offhand in the same tick
 *    (the inventory swap onto the offhand; a killing hit pops it).
 *  - Water bucket: stuck in a web or on fire: looks down, water at its feet, picks it back up.
 *  - Golden apple: health 12 or less or hunger 8 or less, at a safe moment (they're flying back from its hit, or
 *    4+ blocks away), or at once below 7. No swings while eating.
 *  - Splash potions: healing when health is 8 or less; strength, swiftness and fire resistance (when burning) when
 *    that effect isn't on it, at a safe moment. Thrown at its own feet.
 *  - Wind charge + mace: they're within 3.5 blocks on the ground: a wind charge at its feet launches it. At the top
 *    of the launch, if they're more than 2.5 blocks away, a jab with a Lunge spear dashes it at them; on the way down
 *    Ai's attribute swap puts the mace in its hand for the hit (a smash; Wind Burst launches it again). Every 5 s.
 *  - Cobweb: they're 1.5-4 blocks away on the ground and not webbed: a web at their feet (stuck, they can't get
 *    away from its crits). At most one every 4 s; every web and water it placed is cleared again a little later.
 *    Against TheobaldTheBot, who can't water out of a web like a player would, it waters the web away itself after
 *    two hits on it there.
 * WHEN to use web, wind-mace, a golden apple or a pearl catch is the network's call (its tactic head, learned from
 * fights: Ai sets tactic every decision); the rules above are the HOW and whether it's possible right now. Emergencies
 * stay automatic: the totem, water out of a web or fire, healing and eating when low, missing buff potions.
 *  - Pearl catches (an ender pearl, and in the same tick a wind charge that catches it in the air: it teleports there;
 *    one counts as working only if a hit lands within 3 s, so the network learns when they pay, not to spam them):
 *    up (straight up, then the mace falls), diagonal (up and at them), forward (a flat dash at them), escape
 *    (diagonal away, to heal), insta (steep, 60 up at them: a quick hop) and boosted
 *    (a wind charge at its feet first, then the catch at the top: about twice as high).
 * Mace style: with a mace anywhere in its inventory it doesn't fight on the ground. On the ground it always goes up
 * (a wind charge launch, or the pearl catch its tactic picks, every 1.5 s at most) and hits from the air (smash, stun
 * slam; Wind Burst sends it back up); Ai holds its ground swings unless it's out of wind charges and pearls.
 * Its base weapon is its best sword (in mace style its spear: longer reach; every hit swaps spear to mace in the same
 * tick, a stun slam spear, axe, mace): the axe and the mace come out for one hit only.
 * Crystal PvP (end crystals in its inventory): one action a tick: break a crystal in reach near them (the blast goes
 * off beside them), else an end crystal on obsidian or bedrock beside them (within 2.5 blocks of them, 2.5+ from itself),
 * else obsidian on the floor beside their feet for the next crystal. The totem, golden apples and potions keep it up.
 *    D-tap timing: while their hurt window is open a blast only deals what it adds, so it breaks one crystal right
 *    after its own hit lands (inside that window) and otherwise holds the placed crystal and breaks it the moment the
 *    window ends: two full blasts back to back, the D-tap.
 *  - Respawn anchors (anchor + glowstone): place one beside them, charge it with glowstone, put a glowstone block
 *    between itself and the anchor when it's close (a safe anchor: the block takes the blast), and set it off with
 *    anything else in hand; then a second one straight away (a double anchor), else a 1.5 s wait.
 * Any failure switches the items off (logged); the fighting goes on without them.
 */
public final class AiItems {   // public: Minecraft's own onEntityStatus calls status() (StutterAgent hook)
    private AiItems() {}

    static final float EAT_HEALTH = 12, EAT_NOW = 7, EAT_FOOD = 8, LOW = 8;
    static final int WEB_EVERY = 80, WIND_EVERY = 100, POT_EVERY = 60, BUFF_EVERY = 200, WEB_LASTS = 100, WATER_LASTS = 60;
    private static final int IDLE = 0, EATING = 1, WATER = 2, PEARL = 4, ELY = 5, CART = 6;
    static int carts, cartsOk, cartsBoom;                                  // this fight: TNT carts set off, ones that hurt them
    private static int cartWait, cartCheck, cartAim, cartStage, cartLook;
    private static int[] cartAt, cartLock;   // the last cart (for the check); the spot it is aiming at
    private static boolean cartBow, cartFlame, cartLoadOnly;                 // a bow (else a crossbow); a Flame bow (insta cart, no fire)
    private static Method crossbowCharged, useTime, pullTime, clearActive;
    private static Object enchantments;
    static int dodges, counters, doubleAnchors, hitCrystals, elyMaces, elySpears, elyHits;// this fight: D-taps dodged / countered, elytra attacks
    private static int elyWait, elyKind, elyStage, elyUse, rocketIn;   // ELY: kind 0 ely mace, 1 ely spear
    private static double lastFlat, elyPeak;
    private static boolean elyGlided, elyHole, elyWind;
    private static double elyFromY;
    private static int smashAt = -99;                            // when its last ely hit landed (ticks)
    private static long lastPearl = -99, instantAt;               // the last pearl; the last packet-hook re-totem (nanos)
    private static Method statusOf, entityId;
    private static Field statusId;
    private static int stunWait, buffWait, fireWait;
    static int stuns, spearMaces, covers;                              // this fight: shields knocked down with the axe; ely spear-maces
    private static Method gliding, stopUsing, cooldowns, coolingDown, damage, maxDamage;
    private static boolean blocking;                            // shield up (use key held)
    static int shields;                                         // this fight: times it put the shield up
    static final int T_NONE = 0, T_WEB = 1, T_MACE = 2, T_GAP = 3, T_UP = 4, T_DIAGONAL = 5, T_FORWARD = 6, T_ESCAPE = 7,
            T_INSTA = 8, T_BOOSTED = 9, TACTICS = 10;
    static final int PEARL_EVERY = 100, MACE_WIND_EVERY = 12, LUNGE_EVERY = 8;
    static boolean maceStyle, canLaunch, crystalStyle;
    static int crystalsPlaced, crystalsBroken, obsidianPlaced, anchors, safeAnchors;  // this fight
    private static int anchorStage = -1, anchorWait, anchorTries, landedAt = -99, brokeAt = -99, ticks;
    private static int[] anchor, anchorB;                       // the anchors it's working on (A, and B for a double)
    static final float[] features = new float[12];              // for Ai.observe: what it has and what's ready (see tick)                        // for Ai: a mace in the inventory; wind charges or pearls to go up with
    static boolean hasShield, hasAxe;                                   // a shield on it (Diamond SMP mode)
    static int tactic;                                          // this decision's pick (from Ai)
    static int pearls, pearlsOk, websOk;                        // pearl catches (and ones that got there), webs that caught them
    private static int webCheck, pearlUse, headWait;
    private static int[] waterAt;                               // the water it put under itself (to scoop back)
    static boolean swimAway;                                    // Dsmp: moving out of its water before the scoop
    private static final java.util.Set<Object> seenPearls = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static double[] followTo;                           // where their pearl lands (Diamond SMP: ours goes there too)
    private static long followAt;
    static int pearlFollows;                                    // this fight: pearls thrown after theirs
    static int headWebs;                                        // this fight: webs put on top of their feet web   // ticks left for the last web to catch them / the last pearl catch to lead to a hit
    static int techScore;                                       // techniques that worked minus ones that missed, since Ai last took it                                // ticks left to see whether the last web caught them

    static boolean oppHeadWebbed;                               // webs at their feet AND head: no part of them can be hit
    static boolean oppWebbed;                                   // for Ai: a stuck opponent is as good as a combo
    static int gaps, webs, waters, pots, winds, totems, lunges; // this fight, for episodes.jsonl
    static int refills;                                         // hotbar totem slot refills (from its own inventory)
    private static int totemBar = -1;                           // the hotbar slot its totems come from
    static int webHits;                                         // hits landed on it while it's webbed (from Ai)

    private static boolean ready, failed;
    private static Method getStack, getSelected, setSelected, getCount, inventory, doItemUse, interactBlock, blockState,
            getBlock, isAir, onFire, swingHand, hunger, foodLevel, setPitch, updateCrosshair, setPressed, clickSlot,
            component, effects, offhand, doAttack, setYaw, getYaw, getPitch, entities, attackEntity;
    private static Class<?> crystalClass;
    private static Field useKey, interactionManager, gameRenderer, screenHandler, syncId;
    private static Object mainHand, up, down, north, south, west, east, swap, potionContents;
    private static Constructor<?> blockPos, vec3d, blockHit;

    private static int mode = IDLE, timer, weaponSlot = -1, eatCount, webWait, windWait, potWait;
    private static boolean waterDown, launched, drain;   // drain: water on a web it's stuck in, taken back at once
    private static int pearlWait, pearlKind, pearlStage, watch, lungeWait, lungeCheck;
    private static double lungeX, lungeZ;
    static int lungesOk;                                        // lunges that really dashed it 2.5+ blocks   // the pearl catch under way; ticks left to watch where it went
    private static float pearlYaw;
    private static double fromX, fromY, fromZ, peakY;   // WATER: at its own feet (else at their web); a wind launch in the air
    private static final ArrayDeque<long[]> cleanup = new ArrayDeque<>();   // {x, y, z, due tick, 1 = web / 2 = water}

    /** Every tick from Ai.act (after the aim). True while it's busy with an item: no swing this tick. */
    /** For Dsmp: the offhand item id, whether the shield is on cooldown (axed), the use key (shield up/down). */
    static String offhandId(Object me) throws Exception { return id(offhand.invoke(me)); }
    static boolean web(int x, int y, int z) throws Exception { return is(Fight.fWorld.get(Fight.client), x, y, z, "cobweb"); }
    /** A cobweb at their feet level 1.2-3.5 blocks from them (not the one they're in), nearest first: {x, z} of its centre. */
    static double[] webBeside(Object opp) throws Exception {
        Object world = Fight.fWorld.get(Fight.client);
        double ox = Fight.num(Fight.getX, opp), oz = Fight.num(Fight.getZ, opp);
        int bx0 = floor(ox), by = floor(Fight.num(Fight.getY, opp)), bz0 = floor(oz);
        double[] best = null;
        double bd = 99;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            if (dx == 0 && dz == 0 || !is(world, bx0 + dx, by, bz0 + dz, "cobweb")) continue;
            double cx = bx0 + dx + 0.5, cz = bz0 + dz + 0.5, d = Math.hypot(cx - ox, cz - oz);
            if (d < 1.2 || d > 3.5 || d >= bd) continue;
            bd = d;
            best = new double[] {cx, cz};
        }
        return best;
    }

    /** A hole beside them (their feet level and the block below both air, 2+ deep) 1.2-3 blocks off: {x, z}, or null. */
    static double[] holeBeside(Object opp) throws Exception {
        Object world = Fight.fWorld.get(Fight.client);
        double ox = Fight.num(Fight.getX, opp), oz = Fight.num(Fight.getZ, opp);
        int bx0 = floor(ox), by = floor(Fight.num(Fight.getY, opp)), bz0 = floor(oz);
        double[] best = null;
        double bd = 99;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            int x = bx0 + dx, z = bz0 + dz;
            if (!isAir(world, x, by, z) || !isAir(world, x, by - 1, z) || !isAir(world, x, by - 2, z)) continue;
            double cx = x + 0.5, cz = z + 0.5, d = Math.hypot(cx - ox, cz - oz);
            if (d < 1.2 || d > 3.0 || d >= bd) continue;
            bd = d;
            best = new double[] {cx, cz};
        }
        return best;
    }

    /** Solid ground within depth blocks under that spot (no ground = a drop: never steer the knockback there). */
    static boolean groundUnder(double x, double y, double z, int depth) throws Exception {
        Object world = Fight.fWorld.get(Fight.client);
        for (int i = 0; i <= depth; i++) if (!isAir(world, floor(x), floor(y) - i, floor(z))) return true;
        return false;
    }
    static boolean shieldCooling(Object me) throws Exception { return (Boolean) coolingDown.invoke(cooldowns.invoke(me), offhand.invoke(me)); }
    static void holdUse(boolean down) throws Exception {
        setPressed.invoke(useKey.get(Fight.options), down);
        if (!down) stopUsing.invoke(interactionManager.get(Fight.client), Fight.fPlayer.get(Fight.client));
    }

    static boolean tick(Object me, Object opp, float[] obs, long clock) {
        if (failed) return false;
        try {
            if (!ready) init();
            Object world = Fight.fWorld.get(Fight.client);
            clean(clock);
            if (webWait > 0) webWait--;
            if (windWait > 0) windWait--;
            if (potWait > 0) potWait--;
            if (buffWait > 0) buffWait--;
            if (pearlWait > 0) pearlWait--;
            if (elyWait > 0) elyWait--;
            if (elyUse > 0) elyUse--;
            if (cartWait > 0) cartWait--;
            if (cartCheck > 0 && --cartCheck == 0) techScore--;   // a cart that went off without hurting them
            // 5 ticks after a cart: gone means the arrow set it off (a real insta cart); still there means it missed.
            if (cartLook > 0 && --cartLook == 0) {
                boolean still = false;
                for (Object e : (Iterable<?>) entities.invoke(world))
                    if (String.valueOf(e).contains("TNT") && d3(Fight.num(Fight.getX, e), Fight.num(Fight.getY, e), Fight.num(Fight.getZ, e), cartAt[0] + .5, cartAt[1], cartAt[2] + .5) < 2) still = true;
                if (!still) cartsBoom++;
                System.out.println("[Orbit] AI cart (" + (cartFlame ? "insta, Flame bow" : cartBow ? "bow through fire" : "x-bow") + "): " + (still ? "still there, the arrow missed" : "went off"));
            }
            if (lungeWait > 0) lungeWait--;
            if (lungeCheck > 0 && --lungeCheck == 0) {   // did the lunge dash it forward?
                boolean ok = Math.hypot(Fight.num(Fight.getX, me) - lungeX, Fight.num(Fight.getZ, me) - lungeZ) >= 2.5;
                if (ok) lungesOk++;
                techScore += ok ? 1 : -1;
            }
            if (pearlUse > 0 && --pearlUse == 0) techScore--;   // a pearl catch that led to nothing
            if (watch > 0) watchPearl(me);
            Object inv = inventory.invoke(me);
            int sel = (Integer) getSelected.invoke(inv);
            int fx = floor(Fight.num(Fight.getX, me)), fy = floor(Fight.num(Fight.getY, me)), fz = floor(Fight.num(Fight.getZ, me));
            int ox = floor(Fight.num(Fight.getX, opp)), oy = floor(Fight.num(Fight.getY, opp)), oz = floor(Fight.num(Fight.getZ, opp));
            oppWebbed = is(world, ox, oy, oz, "cobweb") || is(world, ox, oy + 1, oz, "cobweb");
            oppHeadWebbed = is(world, ox, oy, oz, "cobweb") && is(world, ox, oy + 1, oz, "cobweb");
            if (!oppWebbed) webHits = 0;
            if (webCheck > 0 && oppWebbed) { websOk++; techScore++; webCheck = 0; } else if (webCheck > 0 && --webCheck == 0) techScore--;

            // Totem to the offhand first, every tick, whatever else it's doing (eating, an anchor, a pearl catch): the
            // inventory swap onto the offhand, this very tick. In crystal PvP always; otherwise when hurt, or at once after
            // one pops (the offhand is empty then).
            String off = id(offhand.invoke(me));
            boolean justPopped = System.nanoTime() - instantAt < 150_000_000L;   // the packet hook already re-totemed
            if (!justPopped && !"minecraft:totem_of_undying".equals(off) && (crystalStyle || (Float) Fight.health.invoke(me) <= 12 || "minecraft:air".equals(off))) {
                int t = totem(inv, 0);   // the hotbar one first (F on it), a single one before a stack
                if (t >= 0) {
                    if (t < 9) totemBar = t;
                    clickSlot.invoke(interactionManager.get(Fight.client), syncId.getInt(screenHandler.get(me)), t < 9 ? 36 + t : t, 40, swap, me);
                    totems++;
                }
            } else if (totemBar >= 0 && "minecraft:air".equals(id(getStack.invoke(inv, totemBar)))) {
                // Totem refill: the hotbar totem slot it just used, filled again from the inventory (its number key over one).
                int t = totem(inv, 9);
                if (t >= 0) {
                    clickSlot.invoke(interactionManager.get(Fight.client), syncId.getInt(screenHandler.get(me)), t, totemBar, swap, me);
                    refills++;
                }
            }

            if (mode == EATING) {
                timer++;
                setPressed.invoke(useKey.get(Fight.options), true);
                boolean done = (Integer) getCount.invoke(getStack.invoke(inv, sel)) < eatCount || !((Boolean) Fight.usingItem.invoke(me)) && timer > 3;
                // Diamond SMP: they walked into reach with the gap far from done: drop it and fight (no eating in melee)
                if (Dsmp.on && timer < 24 && obs[3] * 8 <= 3.2f && !oppHeadWebbed && !Uhc.boxedNow()) { setPressed.invoke(useKey.get(Fight.options), false); stopUsing.invoke(interactionManager.get(Fight.client), me); back(inv); mode = IDLE; return false; }
                if (done || timer > 45) { setPressed.invoke(useKey.get(Fight.options), false); back(inv); mode = IDLE; }
                return true;
            }
            if (mode == WATER && drain && waterAt != null) {
                // Cobweb drain: water flows into the web and washes it away, but flowing takes ~5 ticks a block: the bucket
                // comes back only once the web is gone (it used to take it back after 2 ticks, the web stayed, and it watered
                // again and again). Meanwhile the sword is out and it fights.
                timer++;
                if (timer == 2) back(inv);
                boolean webGone = !is(world, fx, fy, fz, "cobweb") && !is(world, fx, fy + 1, fz, "cobweb");
                if (timer < 200 && !webGone && timer < 20) return false;
                if (timer < 200) {
                    int[] src = null;   // the source: at its feet, or one up when the bucket hit the web's top
                    for (int dy = 0; dy <= 1 && src == null; dy++) {
                        String st = String.valueOf(blockState.invoke(world, pos(waterAt[0], waterAt[1] + dy, waterAt[2])));
                        if (st.contains("minecraft:water") && st.contains("level=0")) src = new int[] {waterAt[0], waterAt[1] + dy, waterAt[2]};
                    }
                    int b = ensure(me, inv, s2 -> "minecraft:bucket".equals(id(s2)));
                    if (src != null && b >= 0) { face(me, src[0] + 0.5, src[1] + 0.1, src[2] + 0.5); setSelected.invoke(inv, b); doItemUse.invoke(Fight.client); }
                    timer = 200;
                    return true;
                }
                back(inv); mode = IDLE; waterAt = null; drain = false; drains++;
                return true;
            }
            if (mode == WATER && Dsmp.on && waterDown && waterAt != null) {
                timer++;
                if (timer == 2) back(inv);                        // sword back out: fight from the water (no knockback, no crits on it)
                if (timer < 28) return false;                      // 1.4 s of no knockback, then the bucket back
                if (timer < 34) { swimAway = true; return false; } // swim out of it, away from them
                swimAway = false;
                // The bucket back whenever the water is in reach (knockback may have carried it off): tries every tick for
                // up to 4 s, the empty bucket moved to the hotbar a tick before it's used (an inventory move needs a tick).
                double wx = waterAt[0] + 0.5 - Fight.num(Fight.getX, me), wy = waterAt[1] + 0.5 - (Double) Fight.eyeY.invoke(me), wz = waterAt[2] + 0.5 - Fight.num(Fight.getZ, me);
                boolean inReach = Math.sqrt(wx * wx + wy * wy + wz * wz) < 4.3, still = is(world, waterAt[0], waterAt[1], waterAt[2], "water");
                int b = ensure(me, inv, s -> "minecraft:bucket".equals(id(s)));
                if (still && inReach && b >= 0 && timer < 110) {
                    weaponSlot = sel;
                    face(me, waterAt[0] + 0.5, waterAt[1] + 0.1, waterAt[2] + 0.5);
                    setSelected.invoke(inv, b);
                    doItemUse.invoke(Fight.client);
                    waterPicks++;
                    timer = 200;                                    // next tick: the sword back
                    return true;
                }
                if (still && timer < 110) { if (timer >= 36) back(inv); return false; }   // out of reach: fight on, it tries again
                back(inv); mode = IDLE; waterAt = null;
                return true;
            }
            if (mode == WATER) {
                timer++;
                if (timer == 4) { if (waterDown) lookDown(me); doItemUse.invoke(Fight.client); }   // the empty bucket picks the water back up
                if (timer >= 6) { back(inv); mode = IDLE; }
                return true;
            }
            if (mode == PEARL) return pearlStep(me, inv, obs);
            if (mode == ELY) return elyStep(me, opp, inv);
            if (mode == CART) return cartStep(me, opp, inv, world, sel);
            if (elyUse > 0 && obs[14] < 0.5f) return false;   // coming down out of an elytra attack: nothing but the hit
            maceStyle = has(inv, "minecraft:mace");
            if (mode == IDLE) sel = holdBase(inv, sel);
            // Double hand (crystal PvP, 4 hearts or less): a totem in the main hand too; it pops first and the offhand one
            // covers the next blast, and the hotbar refill puts another there.
            if (mode == IDLE && crystalStyle && (Float) Fight.health.invoke(me) <= 8) {
                int t = find(inv, s -> "minecraft:totem_of_undying".equals(id(s)));
                if (t >= 0) { setSelected.invoke(inv, t); sel = t; }
            }
            boolean havePearls = has(inv, "minecraft:ender_pearl"), haveWind = has(inv, "minecraft:wind_charge");
            canLaunch = haveWind || havePearls;
            // What its brain sees about its items: on it, and ready.
            features[0] = maceStyle ? 1 : 0; features[1] = havePearls ? 1 : 0; features[2] = haveWind ? 1 : 0;
            hasShield = "minecraft:shield".equals(off) || has(inv, "minecraft:shield");
            hasAxe = any(inv, s -> id(s).endsWith("_axe"));
            features[3] = has(inv, "minecraft:cobweb") ? 1 : 0; features[4] = has(inv, "minecraft:golden_apple") ? 1 : 0;
            features[5] = pearlWait == 0 ? 1 : 0; features[6] = windWait == 0 ? 1 : 0; features[7] = oppWebbed ? 1 : 0;
            String fx8 = String.valueOf(effects.invoke(me));
            features[8] = has(inv, "minecraft:totem_of_undying") ? 1 : 0; features[9] = has(inv, "minecraft:splash_potion") ? 1 : 0;
            features[10] = fx8.contains("strength") ? 1 : 0; features[11] = fx8.contains("speed") ? 1 : 0;

            float hp = (Float) Fight.health.invoke(me), food = (Integer) foodLevel.invoke(hunger.invoke(me));
            boolean safe = obs[20] * 10 > 3 || obs[3] * 8 > 4, burning = (Boolean) onFire.invoke(me);
            String on = String.valueOf(effects.invoke(me));


            // Water: stuck in a web (at once), or burning: only without Fire Resistance, when it's low or out of their
            // reach, and once every 5 s at most (against fire aspect it burned all fight and watered itself every hit).
            boolean stuck = is(world, fx, fy, fz, "cobweb") || is(world, fx, fy + 1, fz, "cobweb");
            if (fireWait > 0) fireWait--;
            boolean douse = burning && fireWait == 0 && !on.contains("fire_resistance") && (hp <= 10 || obs[3] * 8 > 4);
            boolean breakCombo = waterNow && Tune.on("water") && !stuck && !douse && fireWait == 0 && !is(world, fx, fy, fz, "water");
            waterNow = false;
            if (!stuck) stuckHold = 0;
            else if (Dsmp.hitNow && stuckHold++ < 8) stuck = false;   // webbed: the ready hit first, then the water (his call)
            if (mode == WATER) { stuck = false; douse = false; breakCombo = false; }   // one bucket at a time: the first one is still washing the web
            if (stuck || douse || breakCombo) {
                stuckHold = 0;
                if (douse || breakCombo) fireWait = 100;
                int w = ensure(me, inv, s -> "minecraft:water_bucket".equals(id(s)));
                if (w >= 0) {
                    weaponSlot = sel;
                    setSelected.invoke(inv, w);
                    lookDown(me);
                    doItemUse.invoke(Fight.client);
                    waterDown = true;
                    drain = stuck && Tune.on("drain");
                    waterAt = new int[] {fx, fy, fz};
                    cleanup.add(new long[] {fx, fy, fz, clock + WATER_LASTS, 2});
                    cleanup.add(new long[] {fx, fy + 1, fz, clock + WATER_LASTS, 2});
                    waters++;
                    mode = WATER; timer = 0;
                    return true;
                }
            }

            // TheobaldTheBot webbed and hit twice there: water the web away (aimed at it: its aim is on their body,
            // which is in the web block, so the water lands beside the web and flows through it).
            if (oppWebbed && webHits >= 2 && "TheobaldTheBot".equals(name(opp))) {
                int w = ensure(me, inv, s -> "minecraft:water_bucket".equals(id(s)));
                if (w >= 0) {
                    weaponSlot = sel;
                    setSelected.invoke(inv, w);
                    doItemUse.invoke(Fight.client);
                    waterDown = false;
                    cleanup.add(new long[] {ox, oy, oz, clock + 40, 3});
                    waters++; webHits = 0;
                    mode = WATER; timer = 0;
                    return true;
                }
            }

            // Healing potion: only when low (4 hearts or less), one every 3 s at most.
            if (hp <= LOW && potWait == 0 && throwPotion(me, inv, sel, "healing")) return true;

            // Golden apple: low (at once), hungry (when safe), or the network's call (when safe and not full).
            boolean eat = hp < EAT_NOW || food <= EAT_FOOD && safe || tactic == T_GAP && safe && hp < 20;
            // Diamond SMP (Freekee): at 5 hearts or less, only with room (5+ blocks, or they are stuck in a web)
            if (Dsmp.on) eat = hp <= (Dsmp.retreating() ? 14 : 10) && (obs[3] * 8 >= 5 || oppWebbed && obs[3] * 8 >= 3.5f) || food <= EAT_FOOD && obs[3] * 8 >= 8
                    || oppHeadWebbed && hp <= 14 && obs[3] * 8 >= 1.5f   // they're webbed head to toe: the free window to eat
                    || Uhc.boxedNow() && hp <= 16;   // they're boxed in: heal up first (the punish comes when they break out)
            // Crystal PvP: never mid-fight (1.6 s standing still next to crystals): only with them 12+ blocks away.
            if (crystalStyle) eat = obs[3] * 8 > 12 && hp < 20;
            if (eat && ((Float) Fight.absorption.invoke(me) <= 0 || Dsmp.on && hp <= 7)) {
                int g = ensure(me, inv, s -> String.valueOf(id(s)).endsWith("golden_apple"));
                if (g >= 0) {
                    weaponSlot = sel;
                    setSelected.invoke(inv, g);
                    eatCount = (Integer) getCount.invoke(getStack.invoke(inv, g));
                    doItemUse.invoke(Fight.client);
                    setPressed.invoke(useKey.get(Fight.options), true);
                    gaps++;
                    mode = EATING; timer = 0;
                    return true;
                }
            }

            // Buff potions it's missing, one every 10 s at most.
            if (safe && potWait == 0 && buffWait == 0) {
                if (!on.contains("strength") && throwPotion(me, inv, sel, "strength")
                        || !on.contains("speed") && throwPotion(me, inv, sel, "swiftness")
                        || burning && !on.contains("fire_resistance") && throwPotion(me, inv, sel, "fire_resistance")) {
                    buffWait = BUFF_EVERY;
                    return true;
                }
            }

            // Armor repair (K1RBE's HT1 test: XP bottles thrown at his own feet as his mending armor wears down): a piece
            // under half durability and them 8+ blocks off, a bottle a tick, looking down.
            if (obs[3] * 8 > 8 && worn(inv) && has(inv, "minecraft:experience_bottle")) {
                int b = ensure(me, inv, s -> "minecraft:experience_bottle".equals(id(s)));
                if (b >= 0) {
                    lookDown(me);
                    setSelected.invoke(inv, b);
                    doItemUse.invoke(Fight.client);
                    setSelected.invoke(inv, sel);
                    return true;
                }
            }

            float dist = obs[3] * 8;
            boolean ground = obs[14] > 0.5f, oppGround = obs[26] > 0.5f;

            // Auto stun: their shield up in front of it, in reach: the axe out for one hit (an axe knocks a shield down
            // for 5 s whatever its own cooldown), then back to its weapon, so the next hit lands on an open guard.
            if (stunWait > 0) stunWait--;
            if (mode == IDLE && stunWait == 0 && obs[27] > 0.5f && obs[13] > -0.2f && Ai.reach(me, opp) <= 3.0f) {   // real reach to their hitbox, the first tick it's up
                int axe = ensure(me, inv, s -> id(s).endsWith("_axe"));
                if (axe >= 0) {
                    face(me, Fight.num(Fight.getX, opp), Fight.num(Fight.getY, opp) + 1.3, Fight.num(Fight.getZ, opp));   // the shield's height: the ray hits them, not past them
                    updateCrosshair.invoke(gameRenderer.get(Fight.client), 1f);
                    Object hr = Fight.fCrosshair.get(Fight.client);
                    if (hr != null && Fight.entityHit.isInstance(hr) && Fight.hitEntity.invoke(hr) == opp) {
                        setSelected.invoke(inv, axe);
                        doAttack.invoke(Fight.client);
                        setSelected.invoke(inv, sel);
                        stuns++; stunWait = 2;   // a miss tries again 2 ticks later
                        Dsmp.stunned();
                        return true;
                    }
                }
            }

            // Crystal PvP (and every rule below: in any mode whose kit has the items).
            crystalStyle = has(inv, "minecraft:end_crystal");
            if (anchorWait > 0) anchorWait--;
            ticks++;
            // A D-tap coming: its own hurt window open and their crystal right beside it (the second blast waits for the
            // window to end). The ground pearl (i-frame pearling): thrown 3 ticks before the window ends, onto the ground
            // a few blocks away from the crystal, so it lands as the window closes: the pearl's own damage opens a fresh
            // window (the second blast then gives no knockback, no chain) and the blast goes off farther away. No pearl:
            // break their crystal now, inside the window, so the blast they saved costs it far less.
            int hurt = Fight.fHurt.getInt(me);
            if (hurt > 0 && mode == IDLE) {
                Object c = threat(me, opp, world);
                if (c != null) {
                    anchorStage = -1;
                    boolean pearlReady = clock - lastPearl >= 22 && has(inv, "minecraft:ender_pearl");
                    if (pearlReady && hurt <= 3 && dodge(me, inv, sel, world, c, clock)) return true;
                    if (!pearlReady && hurt >= 4 && counter(me, c)) return true;
                }
            }
            // Cover: in a hole (2+ walls) with them below it throwing crystals up at it: obsidian into the open side facing
            // them, at its feet, then its head, so the blasts hit the block instead.
            if (crystalStyle && mode == IDLE && Fight.num(Fight.getY, opp) < Fight.num(Fight.getY, me) - 0.9 && dist < 6 && walls(world, fx, fy, fz) >= 2) {
                double ddx = Fight.num(Fight.getX, opp) - Fight.num(Fight.getX, me), ddz = Fight.num(Fight.getZ, opp) - Fight.num(Fight.getZ, me);
                int sx = Math.abs(ddx) >= Math.abs(ddz) ? (int) Math.signum(ddx) : 0, sz = sx == 0 ? (int) Math.signum(ddz) : 0;
                for (int y = fy; y <= fy + 1; y++) {
                    int cx = fx + sx, cz = fz + sz;
                    if (!isAir(world, cx, y, cz) || occupied(world, cx + .5, y, cz + .5)) continue;
                    int ob = ensure(me, inv, s -> "minecraft:obsidian".equals(id(s)));
                    if (ob >= 0 && placeAt(me, inv, ob, sel, world, cx, y, cz)) { covers++; return true; }
                }
            }
            // The hit crystal: its knockback sword hit first when its swing is ready, they're in reach and their window
            // is shut: eyes on their body, the game's own crosshair check, and the hit. Then the obsidian and the crystal
            // go where they fly, and the D-tap follows.
            if (crystalStyle && mode == IDLE && anchorStage < 0 && obs[18] >= 0.9f && dist < 3.2f && obs[20] * 10 <= 1) {
                face(me, Fight.num(Fight.getX, opp), Fight.num(Fight.getY, opp) + 1.0, Fight.num(Fight.getZ, opp));
                updateCrosshair.invoke(gameRenderer.get(Fight.client), 1f);
                Object hr = Fight.fCrosshair.get(Fight.client);
                if (hr != null && Fight.entityHit.isInstance(hr) && Fight.hitEntity.invoke(hr) == opp) {
                    doAttack.invoke(Fight.client);
                    hitCrystals++;
                    return true;
                }
            }
            if (anchorStage >= 0) return anchorStep(me, opp, inv, sel, world, ox, oy, oz);
            // Shield (from K1RBE's HT1 crystal test: the hotbar shield up, facing the blast, between his own crystals and
            // anchors). Crystal PvP: up facing their crystal or anchor when one sits right beside it that it can't break
            // itself (out of its reach, or not near them), and not while its own anchor is going. Sword fights (the
            // offhand shield, or the hotbar one): up while its own swing recharges and they're close and facing it. Down
            // the tick its swing is ready with them in reach, so Ai's hit goes out that same tick. Never while the game
            // has it on cooldown (an axe hit puts it away for 5 s); in sword fights not while low (healing first).
            if (mode == IDLE && !Dsmp.on) {
                boolean offShield = "minecraft:shield".equals(off);
                boolean hasShield = offShield || !maceStyle && has(inv, "minecraft:shield");
                double[] blast = crystalStyle && hasShield ? blast(me, opp, world) : null;
                boolean swing = !crystalStyle && obs[18] >= 0.9f && dist < 3;   // in crystal PvP the blast comes first
                boolean want = hasShield && !swing && (crystalStyle ? blast != null
                        : dist < 4 && obs[13] > 0.5f && (Float) Fight.health.invoke(me) > 8);
                int sh = want && !offShield ? ensure(me, inv, s -> "minecraft:shield".equals(id(s))) : -1;   // from the inventory too
                Object shield = offShield ? offhand.invoke(me) : sh >= 0 ? getStack.invoke(inv, sh) : null;
                boolean up = want && shield != null && !(Boolean) coolingDown.invoke(cooldowns.invoke(me), shield);
                if (up) {
                    if (!blocking) shields++;
                    if (blast != null) face(me, blast[0], blast[1], blast[2]);
                    if (sh >= 0) setSelected.invoke(inv, sh);
                    setPressed.invoke(useKey.get(Fight.options), true);
                    blocking = true;
                    return true;
                }
                if (blocking) {
                    setPressed.invoke(useKey.get(Fight.options), false);
                    stopUsing.invoke(interactionManager.get(Fight.client), me);
                    blocking = false;
                    sel = holdBase(inv, sel);
                }
            }
            // Cart PvP (a TNT minecart and something to set it off with): in cart range, or a crossbow to load while
            // they're far. At most every 3 s.
            if (mode == IDLE && cartWait == 0 && ground && has(inv, "minecraft:tnt_minecart") && any(inv, s -> id(s).endsWith("rail"))) {
                int fb = -1, bw = -1, xb = -1;
                for (int i = 0; i < 36; i++) {
                    Object s = getStack.invoke(inv, i);
                    if ("minecraft:bow".equals(id(s))) { if (flame(s)) fb = i; else bw = i; }
                    if ("minecraft:crossbow".equals(id(s))) xb = i;
                }
                boolean flint = has(inv, "minecraft:flint_and_steel"), arrows = any(inv, s -> id(s).endsWith("arrow"));
                boolean charged = any(inv, s -> "minecraft:crossbow".equals(id(s)) && charged(s));
                // Mostly the Flame bow's insta cart (drawn from 6.5 blocks in, since drawing slows it down; let go the moment a spot's in range); every
                // 4th one an x-bow cart with a loaded crossbow; a plain bow through fire if that's all. Out of range with
                // nothing drawn: the crossbow loaded for later.
                boolean xbowTurn = carts % 4 == 3 && charged && flint;
                // Out of sword reach only (3.4+): in reach it fights, combos and crits; its hit knocks them back into cart range.
                boolean inRange = dist > 3.4f && dist < (fb >= 0 && !xbowTurn ? 6.5f : 5.8f), xbow = xb >= 0 && flint && (charged || arrows);
                cartFlame = inRange && !xbowTurn && fb >= 0 && arrows;
                cartBow = cartFlame || !xbow && bw >= 0 && flint && arrows;
                boolean can = cartFlame || xbow || cartBow;
                if (can && (inRange || xb >= 0 && arrows && !charged && dist > 7)) {
                    cartLoadOnly = !inRange;
                    if (cartLoadOnly) cartFlame = cartBow = false;
                    cartStage = 0; cartAim = 0; timer = 0; cartLock = null;
                    mode = CART;
                    return cartStep(me, opp, inv, world, sel);
                }
            }

            // Elytra: an ely mace or an ely spear (taking turns when it has both), ahead of the anchors and crystals
            // (or they never leave room for it). Landing on them, the crystal D-tap and the double
            // anchor carry on from there: the ely mace D-tap.
            // A good move only: they're on the ground under open sky, it has open sky above it (from a hole it goes
            // straight up first), nobody's hitting it right now, it has 6+ hearts or a totem up, and they're 3-16 off.
            if (mode == IDLE && elyWait == 0 && ground && oppGround && dist > 3 && dist < 16 && hurt == 0
                    && (hp >= 12 || "minecraft:totem_of_undying".equals(off))
                    && has(inv, "minecraft:elytra") && (has(inv, "minecraft:firework_rocket") || has(inv, "minecraft:wind_charge"))
                    && sky(world, fx, fy + 2, fz, 12) && sky(world, ox, oy + 2, oz, 8)) {
                boolean mace = has(inv, "minecraft:mace"), spear = any(inv, s -> id(s).endsWith("_spear"));
                if (mace || spear) {
                    elyKind = mace && (!spear || elyMaces <= elySpears) ? 0 : 1;
                    if (elyKind == 0) elyMaces++; else elySpears++;
                    elyStage = 0; rocketIn = 0; lastFlat = 99; timer = 0; elyPeak = 0; elyGlided = false;
                    elyWind = has(inv, "minecraft:wind_charge");   // the ely wind charge takeoff when it has them
                    mode = ELY;
                    return elyStep(me, opp, inv);
                }
            }

            if (dist < 6 && anchorWait == 0 && ensure(me, inv, s -> "minecraft:respawn_anchor".equals(id(s))) >= 0
                    && ensure(me, inv, s -> "minecraft:glowstone".equals(id(s))) >= 0) {
                anchorStage = 0; anchorTries = 0;
                return anchorStep(me, opp, inv, sel, world, ox, oy, oz);
            }
            if (crystalStyle && dist < 7 && crystalStep(me, opp, inv, sel, world, ox, oy, oz)) return true;

            // Diamond SMP: their pearl just left their hand: where it lands (simulated), then ours onto that spot after a
            // human beat (~0.2 s), so it's on them when they land. Pearls near them, not near it, are theirs.
            if (Dsmp.on && followTo == null) {
                double[] land = oppPearlLanding(world, me, opp);
                if (land != null) { followTo = land; followAt = clock + 3 + (long) (Math.random() * 3); }
            }
            if (followTo != null && clock >= followAt) {
                double[] land = followTo;
                followTo = null;
                double dd = Math.hypot(land[0] - Fight.num(Fight.getX, me), land[2] - Fight.num(Fight.getZ, me));
                int p = mode == IDLE && dd >= 5 && dd <= 45 ? ensure(me, inv, s -> "minecraft:ender_pearl".equals(id(s))) : -1;
                if (p >= 0) {
                    face(me, land[0], land[1], land[2]);
                    setPitch.invoke(me, throwPitch(me, land[0], land[1], land[2]));
                    setSelected.invoke(inv, p);
                    doItemUse.invoke(Fight.client);
                    setSelected.invoke(inv, sel);
                    pearls++; pearlFollows++; pearlWait = PEARL_EVERY; lastPearl = clock;
                    System.out.println("[Orbit] AI followed their pearl (" + Math.round(dd) + " blocks)");
                    return true;
                }
            }

            // Pearls: onto them when they're 8+ blocks off, or away from them when it's low with no totem left.
            if (pearlWait == 0 && ground && mode == IDLE) {
                // Flee also to heal, in crystal PvP (K1RBE gets out and eats his gaps away from the crystals): low, no
                // absorption left and a gap on it, out it pearls; 12+ blocks off, the eating rule above takes over.
                boolean heal = crystalStyle && hp <= 10 && (Float) Fight.absorption.invoke(me) <= 0 && dist < 12
                        && any(inv, s -> id(s).endsWith("golden_apple"));
                // Diamond SMP (Freekee): 3.5 hearts or less with them on it: pearl out, then the gaps (the eating rule)
                boolean dsmpOut = Dsmp.on && hp <= 7 && hp >= 5 && dist < 6 && any(inv, s -> id(s).endsWith("golden_apple"));
                heal = heal || dsmpOut;
                boolean chase = dist > 8 && dist < 40 && !heal, flee = heal || hp <= 6 && totem(inv, 0) < 0 && !"minecraft:totem_of_undying".equals(off);
                int p = chase || flee ? ensure(me, inv, s -> "minecraft:ender_pearl".equals(id(s))) : -1;
                if (p >= 0) {
                    double px = Fight.num(Fight.getX, opp), py = Fight.num(Fight.getY, opp), pz = Fight.num(Fight.getZ, opp);
                    face(me, px, py, pz);
                    if (chase) setPitch.invoke(me, throwPitch(me, px, py, pz));
                    else { setYaw.invoke(me, (Float) getYaw.invoke(me) + 180); setPitch.invoke(me, dsmpOut ? -15f : -30f); }
                    setSelected.invoke(inv, p);
                    doItemUse.invoke(Fight.client);
                    setSelected.invoke(inv, sel);
                    pearls++; pearlWait = PEARL_EVERY;
                    pearlUse = chase ? 60 : 0; lastPearl = clock;   // a chase worked if a hit lands within 3 s
                    return true;
                }
            }

            // Mace style: on the ground near them, up it goes: the pearl catch its tactic picked if it can, else a launch.
            int want = maceStyle && ground && dist < 3f && tactic < T_UP ? T_MACE : tactic;   // close enough to come down in reach

            // Pearl catches.
            if (want >= T_UP && pearlWait == 0 && ground && find(inv, s -> "minecraft:ender_pearl".equals(id(s))) >= 0
                    && ensure(me, inv, s -> "minecraft:wind_charge".equals(id(s))) >= 0) {
                boolean close = dist < 3f, far = dist > 7;
                boolean fits = want == T_UP || want == T_INSTA || want == T_BOOSTED ? close
                        : want == T_DIAGONAL ? dist > 3 && dist < 12 : want == T_FORWARD ? far : hp <= 12;   // escape: when hurt
                if (fits) {
                    if (want != T_ESCAPE) ensure(me, inv, s -> "minecraft:mace".equals(id(s)));   // for the fall
                    weaponSlot = sel;
                    pearlKind = want; pearlYaw = (Float) getYaw.invoke(me);
                    pearlStage = want == T_BOOSTED ? 0 : 1; timer = 0;
                    fromX = Fight.num(Fight.getX, me); fromY = Fight.num(Fight.getY, me); fromZ = Fight.num(Fight.getZ, me); peakY = fromY;
                    pearls++; pearlWait = PEARL_EVERY; lastPearl = clock;
                    mode = PEARL;
                    return pearlStep(me, inv, obs);
                }
            }

            // Lunge spam (an attribute swap: the spear out for the jab, the base weapon back, the same tick): a dash at them
            // whenever they're out of reach. Mace style: too far to launch onto them. Sword: out of reach, which includes
            // flying back from its hit (the dash keeps the combo going).
            // Mace kits: under them fast, as before. Every other kit sensibly: only to close a real gap (5-10 blocks), once
            // every 1.8 s (it spammed dashes in the cart kit instead of its combos, crits and carts, which come first).
            boolean chaseIn = maceStyle ? ground && dist > 4.5f && dist < 10 : dist > 5 && dist < 10 && mode == IDLE;
            if (chaseIn && lungeWait == 0 && obs[18] >= 0.9f) {   // a charged jab: Lunge needs the attack charged
                int sp = ensure(me, inv, s -> id(s).endsWith("_spear"));
                if (sp >= 0) {
                    if (sp != sel) setSelected.invoke(inv, sp);
                    doAttack.invoke(Fight.client);
                    if (sp != sel) setSelected.invoke(inv, sel);
                    lunges++; lungeWait = maceStyle ? LUNGE_EVERY : 36;
                    lungeX = Fight.num(Fight.getX, me); lungeZ = Fight.num(Fight.getZ, me); lungeCheck = 6;
                    return true;
                }
            }

            // Lunge spear: at the top of a wind-charge launch, too far to fall on them: jab toward them to dash in.
            if (ground) launched = false;
            float across = (float) Math.hypot(obs[0] * 8, obs[1] * 8);
            if (launched && !ground && obs[9] <= 0.2f && across > 2.5f) {
                launched = false;
                int sp = find(inv, s -> id(s).endsWith("_spear"));
                if (sp >= 0) {
                    setSelected.invoke(inv, sp);
                    doAttack.invoke(Fight.client);   // a spear attack is a jab; Lunge dashes along its aim
                    setSelected.invoke(inv, sel);
                    lunges++;
                    return true;
                }
            }

            // Mace kit: the smash mace and the Breach mace kept in the hotbar for Ai's same-tick swaps.
            if (maceStyle && mode == IDLE) {
                ensure(me, inv, AiItems::smashy);
                ensure(me, inv, AiItems::breachy);
            }
            // Wind charge + mace: launch, then the mace comes out on the way down (Ai's attribute swap). In the mace kit
            // again the moment the wind charge is ready (its own cooldown is 10 ticks), from up to 4 blocks.
            if ((want == T_MACE || maceStyle && ground && dist < 4f) && windWait == 0 && ground && dist < (maceStyle ? 4f : 3.5f) && (oppGround || maceStyle) && ensure(me, inv, s -> "minecraft:mace".equals(id(s))) >= 0) {
                int w = ensure(me, inv, s -> "minecraft:wind_charge".equals(id(s)));
                if (w >= 0) {
                    setSelected.invoke(inv, w);
                    lookDown(me);
                    doItemUse.invoke(Fight.client);
                    setSelected.invoke(inv, sel);
                    winds++;
                    windWait = maceStyle ? MACE_WIND_EVERY : WIND_EVERY;
                    launched = true;
                    return true;
                }
            }

            // Cobweb at their feet.
            int[] lw = leadBlock(me, opp, Tune.pct("lead"));   // where they'll be when the web lands (their real movement, ~3 ticks ahead)
            double webGap = Math.hypot(lw[0] + 0.5 - Fight.num(Fight.getX, me), lw[2] + 0.5 - Fight.num(Fight.getZ, me));   // never a web it would run into itself
            if (tactic == T_WEB && (webWait == 0 || Dsmp.urgentWeb()) && !oppWebbed && dist > 1.5f && dist < 4 && webGap >= 2.0 && oppGround && isAir(world, lw[0], lw[1], lw[2]) && !isAir(world, lw[0], lw[1] - 1, lw[2])) {
                ox = lw[0]; oy = lw[1]; oz = lw[2];
                int w = ensure(me, inv, s -> "minecraft:cobweb".equals(id(s)));
                if (w >= 0) {
                    setSelected.invoke(inv, w);
                    // Head web (his call): next to a wall, ONE web at their head height against that wall (never stacked on a feet
                    // web); in the open, at their feet.
                    int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                    Object[] faceTo = {west, east, north, south};
                    int hy = -1;
                    for (int k = 0; k < 4 && Tune.on("wallWeb"); k++) {
                        int wx = ox + nb[k][0], wz = oz + nb[k][1];
                        if (!isAir(world, wx, oy + 1, wz) && isAir(world, ox, oy + 1, oz)) {
                            Object hit = blockHit.newInstance(vec3d.newInstance(ox + 0.5 + nb[k][0] * 0.5, oy + 1.5, oz + 0.5 + nb[k][1] * 0.5), faceTo[k], pos(wx, oy + 1, wz), false);
                            interactBlock.invoke(interactionManager.get(Fight.client), me, mainHand, hit);
                            hy = oy + 1;
                            break;
                        }
                    }
                    if (hy < 0) {
                        Object hit = blockHit.newInstance(vec3d.newInstance(ox + 0.5, (double) oy, oz + 0.5), up, pos(ox, oy - 1, oz), false);
                        interactBlock.invoke(interactionManager.get(Fight.client), me, mainHand, hit);
                    } else headWebs++;
                    swingHand.invoke(me, mainHand);
                    setSelected.invoke(inv, sel);
                    cleanup.add(new long[] {ox, hy < 0 ? oy : hy, oz, clock + WEB_LASTS, 1});
                    webs++;
                    webWait = WEB_EVERY;
                    webCheck = 10;
                    Dsmp.webbed();
                }
            }
            // Head web: they're stuck in its web: a second one on top of it (their head block), so they can't jump out.
            if (headWait > 0) headWait--;
            if (headWait == 0 && webWait > WEB_EVERY - 30 && dist < 4.5f && (!Dsmp.on || hp <= 10 || Tune.on("headweb")) && is(world, ox, oy, oz, "cobweb") && isAir(world, ox, oy + 1, oz)) {
                int w = ensure(me, inv, s -> "minecraft:cobweb".equals(id(s)));
                if (w >= 0) {
                    setSelected.invoke(inv, w);
                    Object hit = blockHit.newInstance(vec3d.newInstance(ox + 0.5, oy + 1.0, oz + 0.5), up, pos(ox, oy, oz), false);
                    interactBlock.invoke(interactionManager.get(Fight.client), me, mainHand, hit);
                    swingHand.invoke(me, mainHand);
                    setSelected.invoke(inv, sel);
                    cleanup.add(new long[] {ox, oy + 1, oz, clock + WEB_LASTS, 1});
                    webs++; headWebs++;
                    headWait = 40;
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            failed = true;
            Throwable c = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            System.out.println("[Orbit] AI items off after an error: " + c);
            try { setPressed.invoke(useKey.get(Fight.options), false); } catch (Throwable ignored) {}
            return false;
        }
    }

    // One tick of an elytra attack. Take-off: the elytra on (a right-click from the hotbar; the chestplate lands in that
    // slot), a jump, and a second jump press in the air opens it. Ely mace: rockets up to 14 blocks over them, a dive
    // straight at them, the chestplate back on 6 blocks up (gliding stops, the fall keeps building: a smash only counts
    // out of a glide), and the falling hit's mace swap does the rest. Ely spear: a rocket straight at them, then the
    // spear's charge held all the way in (its damage grows with the speed).
    private static boolean elyStep(Object me, Object opp, Object inv) throws Exception {
        timer++;
        Object jump = Fight.keys[4].get(Fight.options);
        double px = Fight.num(Fight.getX, opp), py = Fight.num(Fight.getY, opp), pz = Fight.num(Fight.getZ, opp);
        double mx = Fight.num(Fight.getX, me), my = Fight.num(Fight.getY, me), mz = Fight.num(Fight.getZ, me);
        double flat = Math.hypot(px - mx, pz - mz), above = my - py;
        boolean glide = (Boolean) gliding.invoke(me), onGround = (Boolean) Fight.onGround.invoke(me);
        if (glide) elyGlided = true;
        elyPeak = Math.max(elyPeak, above);
        if (timer > 160) return elyEnd(me, inv);
        if (timer == 1) {
            Object w = Fight.fWorld.get(Fight.client);
            int hx = floor(mx), hy = floor(my), hz = floor(mz), walls = 0;
            for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) if (!isAir(w, hx + d[0], hy, hz + d[1]) || !isAir(w, hx + d[0], hy + 1, hz + d[1])) walls++;
            elyHole = walls >= 2; elyFromY = my;   // in a hole (or a corner): straight up out of it first
            int e = ensure(me, inv, s -> "minecraft:elytra".equals(id(s)));
            if (e < 0) return elyEnd(me, inv);
            setSelected.invoke(inv, e);
            doItemUse.invoke(Fight.client);
            return true;
        }
        if (!glide && elyStage == 0) {
            if (timer > (elyWind ? 30 : 12) || onGround && timer > 6) return elyEnd(me, inv);   // it never opened
            face(me, px, py, pz);
            if (timer == 2 && elyWind && ensure(me, inv, s -> "minecraft:wind_charge".equals(id(s))) >= 0) {
                // Ely wind charge: a wind charge at its feet throws it high in one go; the elytra opens near the top.
                lookDown(me);
                use(inv, "minecraft:wind_charge");
                winds++;
                return true;
            }
            setPitch.invoke(me, elyKind == 0 ? -45f : -15f);
            boolean top = !elyWind || Fight.vy.getDouble(Fight.getVel.invoke(me)) < 0.3;
            setPressed.invoke(jump, top && timer % 2 == 0);   // on the ground: the jump; in the air: the press that opens it
            return true;
        }
        setPressed.invoke(jump, false);
        if (elyKind == 0) {
            if (elyStage == 0) {   // climbing
                face(me, px, py, pz);
                setPitch.invoke(me, elyHole && my < elyFromY + 3 ? -88f : -50f);   // out of the hole first
                if (above < (elyWind ? 7 : 14) && --rocketIn <= 0 && rocket(me, inv)) rocketIn = 20;
                if (above >= (elyWind ? 7 : 14) || timer > 80) elyStage = 1;   // off a wind charge it's high enough to dive
                return true;
            }
            face(me, px, py + 1, pz);   // the dive
            if (above < 6 || !glide) {
                ensure(me, inv, s -> "minecraft:mace".equals(id(s)));
                ensure(me, inv, s -> id(s).endsWith("_spear"));   // the spear-mace: the jab and the smash together
                elyUse = 40;   // it worked if a hit lands in the next 2 s
                return elyEnd(me, inv);
            }
            return true;
        }
        face(me, px, py + 1.2, pz);
        if (elyStage == 0) {
            if (!rocket(me, inv)) return elyEnd(me, inv);
            elyStage = 1;
            return true;
        }
        if (elyStage == 1) {
            int sp = ensure(me, inv, s -> id(s).endsWith("_spear"));
            if (sp < 0) return elyEnd(me, inv);
            setSelected.invoke(inv, sp);
            setPressed.invoke(useKey.get(Fight.options), true);   // the charge
            elyStage = 2;
            return true;
        }
        if (timer > 80 || onGround && timer > 15 || lastFlat < 4 && flat > lastFlat + 0.3) {   // past them, or down
            elyUse = 10;
            return elyEnd(me, inv);
        }
        lastFlat = flat;
        return true;
    }

    private static boolean rocket(Object me, Object inv) throws Exception {
        int r = ensure(me, inv, s -> "minecraft:firework_rocket".equals(id(s)));
        if (r < 0) return false;
        updateCrosshair.invoke(gameRenderer.get(Fight.client), 1f);   // looking at a block, it would launch off it instead
        setSelected.invoke(inv, r);
        doItemUse.invoke(Fight.client);
        return true;
    }

    // The chestplate back on (a right-click on it) if the elytra's still worn; back to fighting, the next one in 15 s.
    private static boolean elyEnd(Object me, Object inv) throws Exception {
        setPressed.invoke(useKey.get(Fight.options), false);
        setPressed.invoke(Fight.keys[4].get(Fight.options), false);
        if ("minecraft:elytra".equals(id(getStack.invoke(inv, 38)))) {
            int c = ensure(me, inv, s -> id(s).endsWith("_chestplate"));
            if (c >= 0) { setSelected.invoke(inv, c); doItemUse.invoke(Fight.client); }
        }
        System.out.println(String.format(java.util.Locale.ROOT, "[Orbit] AI ely %s: %d ticks, stage %d, glided %b, peak +%.1f over them", elyKind == 0 ? "mace" : "spear", timer, elyStage, elyGlided, elyPeak));
        mode = IDLE; elyWait = 60;
        return true;
    }

    // Cart PvP: a TNT minecart set off by a burning arrow (the faster the arrow, the bigger the blast). Insta cart (a
    // Flame bow): drawn full, then in one tick the arrow let go at the spot beside them and the rail and the cart put
    // there before it arrives. X-bow cart (a charged crossbow, or a plain bow, with flint and steel): rail, cart, fire on
    // the block in front of the cart, and the shot through the fire; it catches alight a tick before it reaches the
    // cart, which is why the cart sits about 4 blocks off. Aimed for 3 ticks first: the game hears where it looks once
    // a tick, and a bow's release carries no aim of its own.
    private static boolean cartStep(Object me, Object opp, Object inv, Object world, int sel) throws Exception {
        timer++;
        Object use = useKey.get(Fight.options), im = interactionManager.get(Fight.client);
        Predicate<Object> weapon = cartBow ? s -> "minecraft:bow".equals(id(s)) && (!cartFlame || flame(s))
                : any(inv, s -> "minecraft:crossbow".equals(id(s)) && charged(s)) ? s -> "minecraft:crossbow".equals(id(s)) && charged(s)
                : s -> "minecraft:crossbow".equals(id(s));
        int w = ensure(me, inv, weapon);
        if (w < 0 || timer > 80) return cartEnd(inv, sel, 20);
        if (cartStage == 0) {   // the bow drawn, or the crossbow loaded
            if (!cartBow && (Boolean) crossbowCharged.invoke(null, getStack.invoke(inv, w))) cartStage = 1;
            else {
                setSelected.invoke(inv, w);
                if (!(Boolean) Fight.usingItem.invoke(me)) doItemUse.invoke(Fight.client);
                setPressed.invoke(use, true);
                int t = (Integer) useTime.invoke(me);
                if (cartBow && t >= 20) cartStage = 1;
                else if (!cartBow && t > (Integer) pullTime.invoke(null, getStack.invoke(inv, w), me)) { setPressed.invoke(use, false); stopUsing.invoke(im, me); }   // loads on letting go (Quick Charge III: 10 ticks)
                return true;
            }
        }
        if (cartLoadOnly) return cartEnd(inv, sel, 0);   // loaded for later
        // Back in sword reach while it draws: the draw dropped (no stray arrow) and the sword fight takes over.
        if (Math.hypot(Fight.num(Fight.getX, opp) - Fight.num(Fight.getX, me), Fight.num(Fight.getZ, opp) - Fight.num(Fight.getZ, me)) < 3.0) return cartEnd(inv, sel, 10);
        if (cartBow) { setSelected.invoke(inv, w); setPressed.invoke(use, true); }   // keep it drawn
        int r = ensure(me, inv, s -> id(s).endsWith("rail")), c = ensure(me, inv, s -> "minecraft:tnt_minecart".equals(id(s)));
        int f = cartFlame ? 0 : ensure(me, inv, s -> "minecraft:flint_and_steel".equals(id(s)));
        if (r < 0 || c < 0 || f < 0) return cartEnd(inv, sel, 60);
        // The spot is locked once it aims at it: a bow's release carries the aim of the tick before, so a spot picked
        // afresh each tick (they moved) sent the arrow to the old one and the cart to the new (half its insta carts
        // missed; the x-bow's shot carries its own aim and never did). A new spot starts the aim over.
        int[] spot = cartLock != null && cartStillGood(me, opp, world, cartLock) ? cartLock : cartSpot(me, opp, world);
        if (spot == null) { cartAim = 0; cartLock = null; return timer > 70 ? cartEnd(inv, sel, 10) : true; }   // wait for a spot, loaded
        if (spot != cartLock) { cartLock = spot; cartAim = 0; }
        face(me, spot[0] + .5, spot[1] + .35, spot[2] + .5);
        if (++cartAim < 3) return true;
        // Go, all in this tick. The hotbar slots again: a pull from the inventory can have moved them.
        w = find(inv, weapon); r = find(inv, s -> id(s).endsWith("rail")); c = find(inv, s -> "minecraft:tnt_minecart".equals(id(s)));
        f = cartFlame ? 0 : find(inv, s -> "minecraft:flint_and_steel".equals(id(s)));
        if (w < 0 || r < 0 || c < 0 || f < 0) return cartEnd(inv, sel, 20);
        int bx = spot[0], y = spot[1], bz = spot[2];
        if (cartBow) { setPressed.invoke(use, false); stopUsing.invoke(im, me); }   // the arrow's away first
        setSelected.invoke(inv, r);
        interactBlock.invoke(im, me, mainHand, blockHit.newInstance(vec3d.newInstance(bx + .5, (double) y, bz + .5), up, pos(bx, y - 1, bz), false));
        setSelected.invoke(inv, c);
        interactBlock.invoke(im, me, mainHand, blockHit.newInstance(vec3d.newInstance(bx + .5, y + .1, bz + .5), up, pos(bx, y, bz), false));
        if (!cartFlame) {
            setSelected.invoke(inv, f);
            interactBlock.invoke(im, me, mainHand, blockHit.newInstance(vec3d.newInstance(spot[3] + .5, (double) y, spot[4] + .5), up, pos(spot[3], y - 1, spot[4]), false));
        }
        if (!cartBow) { setSelected.invoke(inv, w); doItemUse.invoke(Fight.client); }   // the crossbow shot, through the fire
        swingHand.invoke(me, mainHand);
        carts++; cartCheck = 10;   // it worked if they take a hit in the next half second
        cartAt = new int[] {bx, y, bz}; cartLook = 5;
        if (cartFlame) return cartEnd(inv, sel, 30);   // insta carts again soon (the Infinity bow never runs dry)
        return cartEnd(inv, sel, 60);
    }

    private static boolean cartEnd(Object inv, int sel, int wait) throws Exception {
        // Giving up with the bow still drawn: back to its weapon and the draw dropped first, so letting go of the key
        // doesn't loose a stray arrow (that set them on fire and no cart ever went off).
        setSelected.invoke(inv, sel);
        clearActive.invoke(Fight.fPlayer.get(Fight.client));
        setPressed.invoke(useKey.get(Fight.options), false);
        mode = IDLE; cartWait = wait;
        return true;
    }

    // Where the cart goes: the floor beside their feet (diagonals too), 3.6 to 4.6 blocks from it (Flame bow) or 3.7 to
    // 4.6 (the arrow needs its tick in the fire first), with the fire cell a block back toward it. {x, y, z, fire x,
    // fire z}, the one nearest them; null if none.
    private static int[] cartSpot(Object me, Object opp, Object world) throws Exception {
        double mx = Fight.num(Fight.getX, me), mz = Fight.num(Fight.getZ, me), px = Fight.num(Fight.getX, opp), pz = Fight.num(Fight.getZ, opp);
        double ey = (Double) Fight.eyeY.invoke(me), py = Fight.num(Fight.getY, opp);
        int ox = floor(px), oy = floor(py), oz = floor(pz);
        int[] best = null;
        double bestD = 99;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            int bx = ox + dx, bz = oz + dz;
            if (dx == 0 && dz == 0 || !isAir(world, bx, oy, bz) || isAir(world, bx, oy - 1, bz)) continue;
            double cx = bx + .5, cz = bz + .5, h = Math.hypot(cx - mx, cz - mz);
            if (h < (cartFlame ? 3.6 : 3.7) || h > 4.6) continue;   // nearer, its own blast hurts it more than them
            if (inTheWay(mx, ey, mz, cx, oy + .35, cz, px, py, pz)) continue;   // behind them: their body took the arrow
            int fx = 0, fz = 0;
            if (!cartFlame) {
                fx = floor(cx - (cx - mx) / h); fz = floor(cz - (cz - mz) / h);
                if (fx == bx && fz == bz || !isAir(world, fx, oy, fz) || isAir(world, fx, oy - 1, fz)) continue;
            }
            double toThem = Math.hypot(cx - px, cz - pz);
            if (toThem < bestD) { bestD = toThem; best = new int[] {bx, oy, bz, fx, fz}; }
        }
        return best;
    }

    // The locked cart spot still usable: empty, on solid ground, its fire cell (x-bow) still free, 3.3-4.8 blocks off,
    // and them still not in the arrow's way (they walk into it while it aims: that's where the locked carts went).
    private static boolean cartStillGood(Object me, Object opp, Object world, int[] s) throws Exception {
        double mx = Fight.num(Fight.getX, me), mz = Fight.num(Fight.getZ, me), h = Math.hypot(s[0] + .5 - mx, s[2] + .5 - mz);
        return isAir(world, s[0], s[1], s[2]) && !isAir(world, s[0], s[1] - 1, s[2]) && h > 3.3 && h < 4.8
                && (cartFlame || isAir(world, s[3], s[1], s[4]))
                && !inTheWay(mx, (Double) Fight.eyeY.invoke(me), mz, s[0] + .5, s[1] + .35, s[2] + .5,
                        Fight.num(Fight.getX, opp), Fight.num(Fight.getY, opp), Fight.num(Fight.getZ, opp));
    }

    // Does the arrow's line from its eye to that point go through their body? The game pads a target by 0.3 for
    // arrows: a player's 0.6-wide, 1.8-tall box becomes 1.2 wide and 2.4 tall.
    private static boolean inTheWay(double ax, double ay, double az, double bx, double by, double bz, double px, double py, double pz) {
        for (int i = 1; i < 24; i++) {
            double t = i / 24.0, x = ax + (bx - ax) * t, y = ay + (by - ay) * t, z = az + (bz - az) * t;
            if (Math.abs(x - px) < 0.65 && Math.abs(z - pz) < 0.65 && y > py - 0.35 && y < py + 2.15) return true;
        }
        return false;
    }

    private static boolean charged(Object stack) {
        try { return (Boolean) crossbowCharged.invoke(null, stack); } catch (Exception e) { return false; }
    }

    private static boolean flame(Object stack) { return ench(stack).contains("flame"); }

    private static String ench(Object stack) {
        try { return String.valueOf(component.invoke(stack, enchantments)); } catch (Exception e) { return ""; }
    }

    private static boolean smashy(Object s) { return "minecraft:mace".equals(id(s)) && !ench(s).contains("breach"); }
    private static boolean breachy(Object s) { return "minecraft:mace".equals(id(s)) && ench(s).contains("breach"); }

    /** From Ai: the hotbar mace for a smash (Wind Burst bounces it back up for the next one, Density hits harder; never
     *  the Breach one), else any mace, else -1. */
    static int smashMace(Object inv) throws Exception {
        int i = find(inv, s -> smashy(s) && ench(s).contains("wind_burst"));
        if (i < 0) i = find(inv, AiItems::smashy);
        return i >= 0 ? i : find(inv, s -> "minecraft:mace".equals(id(s)));
    }

    /** From Ai: the hotbar Breach mace, for the breach swap (a ground hit with the sword's damage and Breach's armor
     *  piercing: the game takes the damage from what was held at the start of the tick, the enchantments from what's
     *  in hand at the hit), or -1. */
    static int breachMace(Object inv) throws Exception { return find(inv, AiItems::breachy); }

    /** From Ai: a wind charge launch is (nearly) ready, so ground swings wait for the smash instead. */
    static boolean launchSoon() { return windWait <= 2; }

    // What's about to blow up beside it, for the shield to face: their crystal (nearer it than them) that it can't break
    // itself, or a respawn anchor within 3 blocks (nearer it than them). Null if nothing.
    private static double[] blast(Object me, Object opp, Object world) throws Exception {
        double mx = Fight.num(Fight.getX, me), my = Fight.num(Fight.getY, me), mz = Fight.num(Fight.getZ, me), ey = (Double) Fight.eyeY.invoke(me);
        double px = Fight.num(Fight.getX, opp), py = Fight.num(Fight.getY, opp), pz = Fight.num(Fight.getZ, opp);
        for (Object e : (Iterable<?>) entities.invoke(world)) {
            if (!crystalClass.isInstance(e)) continue;
            double cx = Fight.num(Fight.getX, e), cy = Fight.num(Fight.getY, e), cz = Fight.num(Fight.getZ, e);
            double toMe = d3(cx, cy, cz, mx, my, mz), toThem = d3(cx, cy, cz, px, py, pz);
            boolean breakable = d3(mx, ey, mz, cx, cy + 1, cz) <= 3.3 && toThem <= 6;
            if (toMe < 5 && toMe < toThem && !breakable) return new double[] {cx, cy + 1, cz};
        }
        int fx = floor(mx), fy = floor(my), fz = floor(mz);
        for (int x = fx - 3; x <= fx + 3; x++) for (int z = fz - 3; z <= fz + 3; z++) for (int y = fy - 1; y <= fy + 2; y++)
            if (is(world, x, y, z, "respawn_anchor") && d3(x + .5, y + .5, z + .5, mx, my, mz) < d3(x + .5, y + .5, z + .5, px, py, pz))
                return new double[] {x + .5, y + .5, z + .5};
        return null;
    }

    // Their crystal right beside it (nearer it than them): with its hurt window open, a D-tap waiting to go off.
    private static Object threat(Object me, Object opp, Object world) throws Exception {
        double mx = Fight.num(Fight.getX, me), my = Fight.num(Fight.getY, me), mz = Fight.num(Fight.getZ, me);
        double px = Fight.num(Fight.getX, opp), py = Fight.num(Fight.getY, opp), pz = Fight.num(Fight.getZ, opp);
        for (Object e : (Iterable<?>) entities.invoke(world)) {
            if (!crystalClass.isInstance(e)) continue;
            double cx = Fight.num(Fight.getX, e), cy = Fight.num(Fight.getY, e), cz = Fight.num(Fight.getZ, e), toMe = d3(cx, cy, cz, mx, my, mz);
            if (toMe < 4 && toMe < d3(cx, cy, cz, px, py, pz)) return e;
        }
        return null;
    }

    // The ground pearl: onto the ground 3 blocks from where it stands (else 4, else 2), straight away from the crystal,
    // else 45 or 90 degrees off that (about 2 ticks in the air).
    private static boolean dodge(Object me, Object inv, int sel, Object world, Object c, long clock) throws Exception {
        int p = ensure(me, inv, s -> "minecraft:ender_pearl".equals(id(s)));
        if (p < 0) return false;
        double mx = Fight.num(Fight.getX, me), my = Fight.num(Fight.getY, me), mz = Fight.num(Fight.getZ, me);
        double away = Math.atan2(mz - Fight.num(Fight.getZ, c), mx - Fight.num(Fight.getX, c));
        int fy = floor(my);
        for (int r : new int[] {3, 4, 2}) for (double turn : new double[] {0, .785, -.785, 1.571, -1.571}) {
            int tx = floor(mx + r * Math.cos(away + turn)), tz = floor(mz + r * Math.sin(away + turn));
            for (int ty = fy + 1; ty >= fy - 1; ty--) {
                if (isAir(world, tx, ty - 1, tz) || !isAir(world, tx, ty, tz) || !isAir(world, tx, ty + 1, tz)) continue;
                face(me, tx + .5, ty, tz + .5);
                setPitch.invoke(me, throwPitch(me, tx + .5, ty, tz + .5));
                setSelected.invoke(inv, p);
                doItemUse.invoke(Fight.client);
                setSelected.invoke(inv, sel);
                lastPearl = clock; dodges++;
                return true;
            }
        }
        return false;
    }

    // No pearl or nowhere to land: break their crystal now, inside its own window, so the blast they saved for after it
    // costs it far less (and hits them if they're close).
    private static boolean counter(Object me, Object c) throws Exception {
        double cx = Fight.num(Fight.getX, c), cy = Fight.num(Fight.getY, c) + 1, cz = Fight.num(Fight.getZ, c);
        if (d3(Fight.num(Fight.getX, me), (Double) Fight.eyeY.invoke(me), Fight.num(Fight.getZ, me), cx, cy, cz) > 3.3) return false;
        face(me, cx, cy, cz);
        attackEntity.invoke(interactionManager.get(Fight.client), me, c);
        swingHand.invoke(me, mainHand);
        counters++;
        return true;
    }

    // One tick of a pearl catch. Boosted: first a wind charge at its feet, then the catch at the top of that jump.
    // Then: face the throw (up / 45 up at them / flat at them / 45 up away), pearl, and the wind charge right after it
    // (insta: the same tick) so the charge catches the pearl in the air.
    private static boolean pearlStep(Object me, Object inv, float[] obs) throws Exception {
        timer++;
        if (pearlStage == 0) {   // boosted: launch first
            if (timer == 1) { lookDown(me); use(inv, "minecraft:wind_charge"); return true; }
            if (obs[9] > 0.1f && timer < 20) return true;   // still rising
            pearlStage = 1; timer = 1;
        }
        // The wind charge goes out in the same tick as the pearl: charges fly with a little spread, and one thrown a
        // tick later misses the pearl (measured: +1.3 blocks, against +10 same-tick and +27 boosted).
        float pitch = switch (pearlKind) { case T_DIAGONAL, T_ESCAPE -> -45f; case T_FORWARD -> -8f; case T_INSTA -> -60f; default -> -90f; };
        float yaw = pearlKind == T_ESCAPE ? pearlYaw + 180 : pearlYaw;
        setYaw.invoke(me, yaw); setPitch.invoke(me, pitch);
        if (timer == 1) {
            use(inv, "minecraft:ender_pearl");
            use(inv, "minecraft:wind_charge");
            return true;
        }
        back(inv);
        mode = IDLE;
        watch = 40;
        pearlUse = pearlKind == T_ESCAPE ? 0 : 60;   // it worked only if a hit lands within 3 s (an escape is judged by the gap after)
        return true;
    }

    private static void use(Object inv, String id) throws Exception {
        int i = find(inv, s -> id.equals(id(s)));
        if (i < 0) return;
        setSelected.invoke(inv, i);
        doItemUse.invoke(Fight.client);
    }

    // Where the last pearl catch took it: logged after 2 s (tuning the throws needs to know).
    private static void watchPearl(Object me) throws Exception {
        peakY = Math.max(peakY, Fight.num(Fight.getY, me));
        if (--watch > 0) return;
        double dx = Fight.num(Fight.getX, me) - fromX, dz = Fight.num(Fight.getZ, me) - fromZ;
        String[] kinds = {"", "", "", "", "up", "diagonal", "forward", "escape", "insta", "boosted"};
        System.out.printf(java.util.Locale.ROOT, "[Orbit] AI pearl catch %s: peak +%.1f blocks, moved %.1f%n", kinds[pearlKind], peakY - fromY, Math.hypot(dx, dz));
    }

    /** From Ai: is that block there (for the start-button walk). */
    /** A right-click with whatever is in hand (Uhc: rod cast, lava, the bucket back). */
    static void ensureReady() throws Exception { if (!ready) init(); }
    /** That item in the hotbar (moved up from the inventory if needed): its slot, or -1. */
    static int ensureId(Object me, Object inv, String want) throws Exception { return ensure(me, inv, s -> want.equals(id(s))); }
    static void rightClick() throws Exception { if (!ready) init(); doItemUse.invoke(Fight.client); }
    static String idOf(Object stack) { return id(stack); }
    static boolean crossbowLoaded(Object stack) { return charged(stack); }
    // Where they're going: their real position change per tick (smoothed), for leading webs and lava.
    private static double lpx = Double.NaN, lpz, lvx, lvz;
    private static Object lopp;
    static void track(Object opp) {
        try {
            double x = Fight.num(Fight.getX, opp), z = Fight.num(Fight.getZ, opp);
            if (opp != lopp || Double.isNaN(lpx)) { lopp = opp; lvx = lvz = 0; }
            else { lvx = lvx * 0.5 + (x - lpx) * 0.5; lvz = lvz * 0.5 + (z - lpz) * 0.5; }
            lpx = x; lpz = z;
        } catch (Exception ignored) {}
    }
    /** The block they'll stand in after 'ticks' (their feet), if it's air on solid ground and in reach; else their block now. */
    static int[] leadBlock(Object me, Object opp, int ticks) throws Exception {
        Object world = Fight.fWorld.get(Fight.client);
        int oy = floor(Fight.num(Fight.getY, opp));
        int cx = floor(Fight.num(Fight.getX, opp)), cz = floor(Fight.num(Fight.getZ, opp));
        int px = floor(Fight.num(Fight.getX, opp) + lvx * ticks), pz = floor(Fight.num(Fight.getZ, opp) + lvz * ticks);
        if ((px != cx || pz != cz) && isAir(world, px, oy, pz) && isAir(world, px, oy + 1, pz) && !isAir(world, px, oy - 1, pz)
                && d3(Fight.num(Fight.getX, me), (Double) Fight.eyeY.invoke(me), Fight.num(Fight.getZ, me), px + 0.5, oy, pz + 0.5) < 4.4) return new int[] {px, oy, pz};
        return new int[] {cx, oy, cz};
    }
    /** A building block (cobblestone, planks, stone...) in the hotbar, moved up if needed: its slot, or -1. */
    static int blockSlot(Object me, Object inv) throws Exception {
        return ensure(me, inv, s -> { String i = id(s); return i.equals("minecraft:cobblestone") || i.endsWith("_planks") || i.endsWith("ice") && !i.contains("frosted") || i.equals("minecraft:stone") || i.equals("minecraft:dirt") || i.equals("minecraft:netherrack") || i.equals("minecraft:end_stone"); });
    }
    /** One block at x y z against any solid neighbour (looks at that face, like a player). */
    static boolean placeBlock(Object me, Object inv, int slot, int x, int y, int z) throws Exception {
        Object world = Fight.fWorld.get(Fight.client);
        if (!isAir(world, x, y, z)) return false;
        return placeAt(me, inv, slot, (Integer) getSelected.invoke(inv), world, x, y, z);
    }
    static boolean waterNow;
    static int drains, clutches, waterPicks;
    private static int stuckHold;   // Dsmp: comboed in UHC, water at its feet breaks the combo (no knockback in water)

    /** A lava SOURCE there (level 0): the only lava a bucket can take back (flowing lava is level 1-7). */
    static boolean lavaSource(int x, int y, int z) throws Exception {
        if (!ready) init();
        String st = String.valueOf(blockState.invoke(Fight.fWorld.get(Fight.client), pos(x, y, z)));
        return st.contains("minecraft:lava") && st.contains("level=0");
    }

    /** Something it can't walk through at that block (not air, web, water, lava, grass, flowers...). */
    static boolean solid(int x, int y, int z) throws Exception {
        if (!ready) init();
        Object world = Fight.fWorld.get(Fight.client);
        if (isAir(world, x, y, z)) return false;
        String b = String.valueOf(getBlock.invoke(blockState.invoke(world, pos(x, y, z))));
        return !(b.contains("cobweb") || b.contains("water") || b.contains("lava") || b.contains("grass") || b.contains("fern") || b.contains("flower")
                || b.contains("torch") || b.contains("snow") || b.contains("carpet") || b.contains("button") || b.contains("pressure_plate") || b.contains("rail"));
    }

    static boolean isBlock(int x, int y, int z, String name) throws Exception {
        if (!ready) init();
        return is(Fight.fWorld.get(Fight.client), x, y, z, name);
    }

    /** From Ai: a right-click on the start button, sword in hand like a player (a spear's right-click is its charge,
     *  not a press). Its base weapon comes back on the next tick. */
    static void use() throws Exception {
        if (!ready) init();
        Object inv = inventory.invoke(Fight.fPlayer.get(Fight.client));
        int sw = find(inv, s -> id(s).endsWith("_sword"));
        if (sw >= 0) setSelected.invoke(inv, sw);
        doItemUse.invoke(Fight.client);
    }

    /** From Minecraft's own onEntityStatus (StutterAgent hook), on the main thread: its own totem just popped (status
     *  35), so the next one goes to the offhand now, not at its next tick (up to 50 ms later, which anchor spam
     *  punishes). The per-tick check then leaves it alone for 150 ms while the game catches up. */
    public static void status(Object packet) {
        Fight.status(packet);   // totem pops of everyone, for the Target HUD
        try {
            if (!ready || !Ai.live()) return;
            if (statusOf == null) {
                statusOf = Refl.method(packet, "method_11470");
                statusId = packet.getClass().getDeclaredField("field_12175"); statusId.setAccessible(true);
                entityId = Fight.playerClass.getMethod("method_5628");
            }
            if ((Byte) statusOf.invoke(packet) != 35) return;
            Object me = Fight.fPlayer.get(Fight.client);
            if (me == null || statusId.getInt(packet) != (Integer) entityId.invoke(me)) return;
            Object inv = inventory.invoke(me);
            int t = totem(inv, 0);
            if (t < 0) return;
            if (t < 9) totemBar = t;
            clickSlot.invoke(interactionManager.get(Fight.client), syncId.getInt(screenHandler.get(me)), t < 9 ? 36 + t : t, 40, swap, me);
            totems++;
            instantAt = System.nanoTime();
        } catch (Throwable ignored) {}
    }

    /** From Ai: coming down out of an ely dive (the spear-mace window). */
    static boolean elyDive() { return elyUse > 0; }

    /** From Ai: its spear's hotbar slot, or -1. */
    static int spear(Object inv) throws Exception { return find(inv, s -> id(s).endsWith("_spear")); }

    /** From Ai: a hit landed. A pearl catch that led to it worked. */
    static void landed() {
        landedAt = ticks;
        if (mode == ELY || elyUse > 0) { elyUse = 0; elyHits++; techScore++; smashAt = ticks; }
        if (cartCheck > 0) { cartCheck = 0; cartsOk++; techScore++; }
        if (pearlUse > 0) { pearlUse = 0; pearlsOk++; techScore++; }
    }

    // One crystal action: break, place a crystal, or place obsidian for one. True if it did something. Every choice is
    // scored with the game's blast formula (damage to them minus damage to itself), so nothing goes off nearer it than
    // them; they're aimed at where they'll be (their velocity, a few ticks on), which after its knockback hit is the
    // air above the ground ahead of them: the hit crystal.
    private static boolean crystalStep(Object me, Object opp, Object inv, int sel, Object world, int ox, int oy, int oz) throws Exception {
        double ex = Fight.num(Fight.getX, me), ey = (Double) Fight.eyeY.invoke(me), ez = Fight.num(Fight.getZ, me), feet = ey - 1.62;
        double px = Fight.num(Fight.getX, opp), py = Fight.num(Fight.getY, opp), pz = Fight.num(Fight.getZ, opp);
        Object vel = Fight.getVel.invoke(opp);
        double qx = px + Fight.vx.getDouble(vel) * 3, qz = pz + Fight.vz.getDouble(vel) * 3;   // where they'll be
        Object im = interactionManager.get(Fight.client);
        boolean hurtMe = Fight.fHurt.getInt(me) > 0;   // its own window open: a blast costs it only what it adds
        // Break: the crystal whose blast hurts them most over itself, within vanilla reach of its hitbox. D-tap timing:
        // in their hurt window one crystal (what it adds over the sword hit or anchor that opened it; the obsidian for
        // it can take a few ticks), never when its own crystal opened the window; the rest wait for the window to end.
        boolean window = Fight.fHurt.getInt(opp) > 0, first = window && ticks - landedAt <= 8 && brokeAt < landedAt - 2 && ticks - smashAt > 10;   // after a smash the crystal waits: the smash already did more
        Object bestE = null;
        double bestS = 0;
        if (!window || first) for (Object e : (Iterable<?>) entities.invoke(world)) {
            if (!crystalClass.isInstance(e)) continue;
            double cx = Fight.num(Fight.getX, e), cy = Fight.num(Fight.getY, e), cz = Fight.num(Fight.getZ, e);
            double rx = Math.max(cx - 1, Math.min(ex, cx + 1)), ry = Math.max(cy, Math.min(ey, cy + 2)), rz = Math.max(cz - 1, Math.min(ez, cz + 1));
            if (d3(ex, ey, ez, rx, ry, rz) > 3.0 || lethal(me, blastAt(d3(cx, cy, cz, ex, feet, ez)))) continue;   // the game's own 3-block reach, to its box; never one that kills it
            double s = blastAt(d3(cx, cy, cz, px, py, pz)) - (hurtMe ? 0.3 : 1.0) * blastAt(d3(cx, cy, cz, ex, feet, ez));
            if (s > bestS) { bestS = s; bestE = e; }
        }
        if (bestE != null) {
            face(me, Fight.num(Fight.getX, bestE), Fight.num(Fight.getY, bestE) + 1, Fight.num(Fight.getZ, bestE));
            attackEntity.invoke(im, me, bestE);
            swingHand.invoke(me, mainHand);
            crystalsBroken++;
            brokeAt = ticks;
            return true;
        }
        // Place a crystal on obsidian / bedrock near where they'll be, from the ground under them up to their feet.
        int crystal = ensure(me, inv, s -> "minecraft:end_crystal".equals(id(s)));
        if (crystal < 0) return false;
        int gy = ground(world, floor(qx), oy, floor(qz)), qxi = floor(qx), qzi = floor(qz);
        int[] best = null;
        double bestScore = 10;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int by = Math.min(gy, oy - 1); by <= oy; by++) {
            int bx = qxi + dx, bz = qzi + dz;
            if (!(is(world, bx, by, bz, "obsidian") || is(world, bx, by, bz, "bedrock")) || !isAir(world, bx, by + 1, bz) || !isAir(world, bx, by + 2, bz)) continue;
            double sx = bx + .5, sy = by + 1, sz = bz + .5;
            if (d3(ex, ey, ez, sx, sy, sz) > 4.5 || occupied(world, sx, sy, sz) || lethal(me, blastAt(d3(sx, sy, sz, ex, feet, ez)))) continue;
            double score = blastAt(Math.min(d3(sx, sy, sz, px, py, pz), d3(sx, sy, sz, qx, py, qz))) - 0.8 * blastAt(d3(sx, sy, sz, ex, feet, ez));
            if (score > bestScore) { bestScore = score; best = new int[] {bx, by, bz}; }
        }
        if (best != null) {
            face(me, best[0] + .5, best[1] + 1, best[2] + .5);
            setSelected.invoke(inv, crystal);
            Object hit = blockHit.newInstance(vec3d.newInstance(best[0] + .5, best[1] + 1.0, best[2] + .5), up, pos(best[0], best[1], best[2]), false);
            interactBlock.invoke(im, me, mainHand, hit);
            swingHand.invoke(me, mainHand);
            setSelected.invoke(inv, sel);
            crystalsPlaced++;
            return true;
        }
        // No base: obsidian on the ground beside where they'll be (ahead of them when they're flying off its hit), the
        // best-scoring cell for the crystal that goes on top of it next.
        int ob = ensure(me, inv, s -> "minecraft:obsidian".equals(id(s)));
        if (ob < 0) return false;
        int y = gy + 1;
        int[] cell = null;
        double cellScore = 10;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            int bx = qxi + dx, bz = qzi + dz;
            if (!isAir(world, bx, y, bz) || isAir(world, bx, y - 1, bz) || !isAir(world, bx, y + 1, bz)) continue;
            if (d3(ex, ey, ez, bx + .5, y + .5, bz + .5) > 4.5 || occupied(world, bx + .5, y, bz + .5) || lethal(me, blastAt(d3(bx + .5, y + 1, bz + .5, ex, feet, ez)))) continue;
            double score = blastAt(Math.min(d3(bx + .5, y + 1, bz + .5, px, py, pz), d3(bx + .5, y + 1, bz + .5, qx, py, qz))) - 0.8 * blastAt(d3(bx + .5, y + 1, bz + .5, ex, feet, ez));
            if (score > cellScore) { cellScore = score; cell = new int[] {bx, bz}; }
        }
        if (cell == null) return false;
        face(me, cell[0] + .5, y, cell[1] + .5);
        setSelected.invoke(inv, ob);
        interactBlock.invoke(im, me, mainHand, blockHit.newInstance(vec3d.newInstance(cell[0] + .5, (double) y, cell[1] + .5), up, pos(cell[0], y - 1, cell[1]), false));
        swingHand.invoke(me, mainHand);
        setSelected.invoke(inv, sel);
        obsidianPlaced++;
        return true;
    }

    // A crystal blast's damage (power 6) at that distance before armor: the game's formula, cover left out.
    private static double blastAt(double d) { return blast(d, 6); }

    // Any blast of that power (a crystal 6, an anchor 5) at that distance, before armor.
    private static double blast(double d, double power) {
        if (d >= 2 * power) return 0;
        double i = 1 - d / (2 * power);
        return (i * i + i) / 2 * 7 * (2 * power) + 1;
    }

    // Would its own blast take its health (and pop its totem, or kill it)? A totem in the offhand is no excuse: its own
    // anchors and crystals popping its own totems is how it died. Netherite with Protection IV and Blast Protection
    // takes a blast to about 15%; 0.2 keeps a margin, 0.35 with the elytra on (no chestplate).
    private static boolean lethal(Object me, double raw) throws Exception {
        Object inv = inventory.invoke(me);
        double factor = "minecraft:elytra".equals(id(getStack.invoke(inv, 38))) ? 0.35 : 0.2;
        return raw * factor >= (Float) Fight.health.invoke(me) + (Float) Fight.absorption.invoke(me) - 1;
    }

    // The top of the ground under that column: the highest solid block from its feet down, 5 at most.
    private static int ground(Object world, int x, int y, int z) throws Exception {
        for (int g = y - 1; g >= y - 5; g--) if (!isAir(world, x, g, z)) return g;
        return y - 1;
    }

    // Anchors, the double anchor: 0 anchor A beside them, 1 charge it, 2 a glowstone block between itself and A when
    // it's close (safe anchor), 3 anchor B at another spot beside them (anchors take a blast: 1200 resistance), 4
    // charge B, 5 A set off (their hurt window opens), 6 B set off the tick that window shuts: two full blasts back to
    // back, the anchor D-tap. No anchor or spot left for B: A alone. Gives up after 24 ticks stuck.
    private static boolean anchorStep(Object me, Object opp, Object inv, int sel, Object world, int ox, int oy, int oz) throws Exception {
        Object im = interactionManager.get(Fight.client);
        double ex = Fight.num(Fight.getX, me), ey = (Double) Fight.eyeY.invoke(me), ez = Fight.num(Fight.getZ, me), feet = ey - 1.62;
        if (++anchorTries > 24) { anchorStage = -1; anchorWait = 4; return false; }
        if (anchorStage == 0 || anchorStage == 3) {
            int a = ensure(me, inv, s -> "minecraft:respawn_anchor".equals(id(s)));
            int[] spot = a < 0 ? null : anchorSpot(me, world, ex, ey, ez, feet, ox, oy, oz, anchorStage == 3 ? anchor : null);
            if (spot == null) {
                if (anchorStage == 0) { anchorStage = -1; anchorWait = 4; return false; }
                anchorB = null; anchorStage = 5;   // A alone
                return anchorStep(me, opp, inv, sel, world, ox, oy, oz);
            }
            face(me, spot[0] + .5, spot[1], spot[2] + .5);
            setSelected.invoke(inv, a);
            interactBlock.invoke(im, me, mainHand, blockHit.newInstance(vec3d.newInstance(spot[0] + .5, (double) spot[1], spot[2] + .5), up, pos(spot[0], spot[1] - 1, spot[2]), false));
            swingHand.invoke(me, mainHand);
            setSelected.invoke(inv, sel);
            if (anchorStage == 0) { anchor = spot; anchorStage = 1; } else { anchorB = spot; anchorStage = 4; }
            return anchorStep(me, opp, inv, sel, world, ox, oy, oz);   // charged the same tick (fast anchor): the game already shows it
        }
        int[] cur = anchorStage == 4 || anchorStage == 6 ? anchorB : anchor;
        if (!is(world, cur[0], cur[1], cur[2], "respawn_anchor")) {
            if (anchorStage == 6) { anchorStage = -1; anchorWait = 4; return false; }   // B's gone
            return true;   // not there yet (server)
        }
        double ax = cur[0] + .5, ay = cur[1] + .5, az = cur[2] + .5;
        if (anchorStage == 1 || anchorStage == 4) {   // charge
            int g = find(inv, s -> "minecraft:glowstone".equals(id(s)));
            if (g < 0) { anchorStage = -1; return false; }
            face(me, ax, ay + .5, az);
            setSelected.invoke(inv, g);
            interactBlock.invoke(im, me, mainHand, blockHit.newInstance(vec3d.newInstance(ax, cur[1] + 1.0, az), up, pos(cur[0], cur[1], cur[2]), false));
            swingHand.invoke(me, mainHand);
            setSelected.invoke(inv, sel);
            anchorStage = anchorStage == 1 ? 2 : 5;
            return true;
        }
        if ((anchorStage == 5 || anchorStage == 6) && lethal(me, blast(d3(ax, ay, az, ex, feet, ez), 5))) { anchorStage = -1; anchorWait = 4; anchorB = null; return false; }
        if (anchorStage == 6) {   // B, the moment their window shuts
            if (Fight.fHurt.getInt(opp) > 0) return true;
            face(me, ax, ay + .5, az);
            interactBlock.invoke(im, me, mainHand, blockHit.newInstance(vec3d.newInstance(ax, cur[1] + 1.0, az), up, pos(cur[0], cur[1], cur[2]), false));
            swingHand.invoke(me, mainHand);
            anchors++; doubleAnchors++;
            anchorStage = -1; anchorWait = 4; anchorB = null;
            return true;
        }
        if (anchorStage == 2) {   // safe anchor: glowstone between itself and the blast
            anchorStage = 3;
            if (d3(ax, ay, az, ex, feet, ez) < 6) {
                int sx = anchor[0], sz = anchor[2];
                if (Math.abs(ex - ax) > Math.abs(ez - az)) sx += ex > ax ? 1 : -1; else sz += ez > az ? 1 : -1;
                int g = find(inv, s -> "minecraft:glowstone".equals(id(s)));
                if (g >= 0 && isAir(world, sx, anchor[1], sz) && !isAir(world, sx, anchor[1] - 1, sz) && !occupied(world, sx + .5, anchor[1], sz + .5)) {
                    face(me, sx + .5, anchor[1], sz + .5);
                    setSelected.invoke(inv, g);
                    interactBlock.invoke(im, me, mainHand, blockHit.newInstance(vec3d.newInstance(sx + .5, (double) anchor[1], sz + .5), up, pos(sx, anchor[1] - 1, sz), false));
                    swingHand.invoke(me, mainHand);
                    setSelected.invoke(inv, sel);
                    safeAnchors++;
                    return true;
                }
            }
            return anchorStep(me, opp, inv, sel, world, ox, oy, oz);   // no block needed: straight on to B
        }
        // 5: A set off, a right-click with its weapon (anything but glowstone), once their window is shut (after an ely
        // smash it waits it out: both blasts full); B waits for the next one to shut.
        if (Fight.fHurt.getInt(opp) > 0 && anchorTries < 20) return true;
        if ("minecraft:glowstone".equals(id(getStack.invoke(inv, (Integer) getSelected.invoke(inv))))) setSelected.invoke(inv, holdBase(inv, sel));
        face(me, ax, ay + .5, az);
        interactBlock.invoke(im, me, mainHand, blockHit.newInstance(vec3d.newInstance(ax, cur[1] + 1.0, az), up, pos(cur[0], cur[1], cur[2]), false));
        swingHand.invoke(me, mainHand);
        anchors++;
        if (anchorB != null) anchorStage = 6;
        else { anchorStage = -1; anchorWait = 4; }
        return true;
    }

    // A spot for an anchor beside them (diagonals too), at their feet or down in a crater the blasts left, not the
    // other anchor's. Null if none.
    private static int[] anchorSpot(Object me, Object world, double ex, double ey, double ez, double feet, int ox, int oy, int oz, int[] not) throws Exception {
        for (int by = oy; by >= oy - 1; by--) for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}}) {
            int bx = ox + d[0], bz = oz + d[1];
            if (not != null && bx == not[0] && by == not[1] && bz == not[2]) continue;
            if (!isAir(world, bx, by, bz) || isAir(world, bx, by - 1, bz)) continue;
            if (d3(ex, ey, ez, bx + .5, by + .5, bz + .5) > 4.5 || d3(bx + .5, by, bz + .5, ex, feet, ez) < 2.5 || occupied(world, bx + .5, by, bz + .5)) continue;
            if (lethal(me, blast(d3(bx + .5, by + .5, bz + .5, ex, feet, ez), 5))) continue;   // its own blast would take its health
            return new int[] {bx, by, bz};
        }
        return null;
    }

    // Solid blocks around that spot (the 4 sides, at the feet or head): 2+ is a hole or a corner.
    private static int walls(Object world, int x, int y, int z) throws Exception {
        int n = 0;
        for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) if (!isAir(world, x + d[0], y, z + d[1]) || !isAir(world, x + d[0], y + 1, z + d[1])) n++;
        return n;
    }

    // A block into that cell, against whichever neighbour is solid (clicking its face toward the cell). False if none.
    private static boolean placeAt(Object me, Object inv, int slot, int sel, Object world, int x, int y, int z) throws Exception {
        int[][] n = {{0, -1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}};
        Object[] faces = {up, south, north, east, west, down};
        for (int i = 0; i < n.length; i++) {
            int nx = x + n[i][0], ny = y + n[i][1], nz = z + n[i][2];
            if (isAir(world, nx, ny, nz)) continue;
            double hx = x + .5 + n[i][0] * .5, hy = y + .5 + n[i][1] * .5, hz = z + .5 + n[i][2] * .5;
            face(me, hx, hy, hz);
            setSelected.invoke(inv, slot);
            interactBlock.invoke(interactionManager.get(Fight.client), me, mainHand, blockHit.newInstance(vec3d.newInstance(hx, hy, hz), faces[i], pos(nx, ny, nz), false));
            swingHand.invoke(me, mainHand);
            setSelected.invoke(inv, sel);
            return true;
        }
        return false;
    }

    // Open sky: n blocks of air straight up from there.
    private static boolean sky(Object world, int x, int y, int z, int n) throws Exception {
        for (int i = 0; i < n; i++) if (!isAir(world, x, y + i, z)) return false;
        return true;
    }

    private static double d3(double ax, double ay, double az, double bx, double by, double bz) {
        return Math.sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by) + (az - bz) * (az - bz));
    }

    // Anyone (or a crystal) standing in the 1x2 space at x, y, z: a crystal or block can't go there.
    private static boolean occupied(Object world, double x, double y, double z) throws Exception {
        for (Object e : (Iterable<?>) entities.invoke(world)) {
            double dx = Math.abs(Fight.num(Fight.getX, e) - x), dz = Math.abs(Fight.num(Fight.getZ, e) - z), ey = Fight.num(Fight.getY, e);
            if (dx < 1 && dz < 1 && ey > y - 2 && ey < y + 2) return true;
        }
        return false;
    }

    // Their pearl, fresh from their hand (nearer them than it, within 3 blocks of their eyes): its flight simulated
    // (drag 0.99, gravity 0.03) to the first block it hits. Each pearl is looked at once.
    private static double[] oppPearlLanding(Object world, Object me, Object opp) throws Exception {
        double ox = Fight.num(Fight.getX, opp), oy = Fight.num(Fight.getY, opp) + 1.5, oz = Fight.num(Fight.getZ, opp);
        double mx = Fight.num(Fight.getX, me), my = Fight.num(Fight.getY, me) + 1.5, mz = Fight.num(Fight.getZ, me);
        for (Object e : (Iterable<?>) entities.invoke(world)) {
            if (!e.getClass().getName().endsWith("class_1684") || seenPearls.contains(e)) continue;
            double x = Fight.num(Fight.getX, e), y = Fight.num(Fight.getY, e), z = Fight.num(Fight.getZ, e);
            double dOpp = d3(x, y, z, ox, oy, oz), dMe = d3(x, y, z, mx, my, mz);
            if (dOpp > 3 || dMe < dOpp) continue;
            seenPearls.add(e);
            Object v = Fight.getVel.invoke(e);
            double vx = Fight.vx.getDouble(v), vy = Fight.vy.getDouble(v), vz = Fight.vz.getDouble(v);
            for (int i = 0; i < 200; i++) {
                x += vx; y += vy; z += vz;
                vx *= 0.99; vy = vy * 0.99 - 0.03; vz *= 0.99;
                if (!isAir(world, floor(x), floor(y), floor(z))) return new double[] {x, floor(y) + 1.0, z};
                if (y < -64) return null;
            }
        }
        return null;
    }

    // The pitch that lands a pearl (1.5 blocks/tick, 0.03 gravity) at that spot: the low arc, 10% long for air drag.
    private static float throwPitch(Object me, double x, double y, double z) throws Exception {
        double h = 1.1 * Math.hypot(x - Fight.num(Fight.getX, me), z - Fight.num(Fight.getZ, me)), dy = y - (Double) Fight.eyeY.invoke(me);
        double v2 = 2.25, g = 0.03, disc = v2 * v2 - g * (g * h * h + 2 * dy * v2);
        return disc < 0 ? -45f : (float) -Math.toDegrees(Math.atan((v2 - Math.sqrt(disc)) / (g * h)));
    }

    private static void face(Object me, double x, double y, double z) throws Exception {
        double dx = x - Fight.num(Fight.getX, me), dz = z - Fight.num(Fight.getZ, me), dy = y - (Double) Fight.eyeY.invoke(me);
        setYaw.invoke(me, (float) Math.toDegrees(Math.atan2(-dx, dz)));
        setPitch.invoke(me, (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))));
    }

    /** Switched off mid-use: let go of the use key. */
    static void stop() {
        if (mode == EATING) try { setPressed.invoke(useKey.get(Fight.options), false); } catch (Throwable ignored) {}
        if (blocking) try { setPressed.invoke(useKey.get(Fight.options), false); blocking = false; } catch (Throwable ignored) {}
        if (mode == CART) try { setPressed.invoke(useKey.get(Fight.options), false); } catch (Throwable ignored) {}
        if (mode == ELY) try { setPressed.invoke(useKey.get(Fight.options), false); setPressed.invoke(Fight.keys[4].get(Fight.options), false); } catch (Throwable ignored) {}
        mode = IDLE;
    }

    // A splash potion of that kind, thrown at its own feet (straight down, then its aim comes back).
    private static boolean throwPotion(Object me, Object inv, int sel, String kind) throws Exception {
        // By the potion or by its effect (kits often carry custom ones): healing is instant_health, swiftness is speed.
        String effect = kind.equals("healing") ? "instant_health" : kind.equals("swiftness") ? "minecraft:speed" : kind;
        int p = ensure(me, inv, s -> "minecraft:splash_potion".equals(id(s)) && (potion(s).contains(kind) || potion(s).contains(effect)));
        if (p < 0) return false;
        setSelected.invoke(inv, p);
        lookDown(me);
        doItemUse.invoke(Fight.client);
        setSelected.invoke(inv, sel);
        pots++;
        potWait = POT_EVERY;
        return true;
    }

    // Webs and water it placed come away after a while, but only if they're still what it placed.
    private static void clean(long clock) throws Exception {
        while (!cleanup.isEmpty() && cleanup.peekFirst()[3] <= clock) {
            long[] c = cleanup.pollFirst();
            if (c[4] == 3) {   // water it poured on their web: all of it around there, source and flow
                Ai.command("fill " + (c[0] - 8) + " " + c[1] + " " + (c[2] - 8) + " " + (c[0] + 8) + " " + (c[1] + 1) + " " + (c[2] + 8) + " air replace minecraft:water");
                continue;
            }
            String block = c[4] == 1 ? "minecraft:cobweb" : "minecraft:water";
            Ai.command("execute if block " + c[0] + " " + c[1] + " " + c[2] + " " + block + " run setblock " + c[0] + " " + c[1] + " " + c[2] + " air");
        }
    }

    /** A hotbar slot holding the item: already there, or swapped in from the main inventory onto a spare slot. */
    private static int ensure(Object me, Object inv, Predicate<Object> want) throws Exception {
        int h = find(inv, want);
        if (h >= 0) return h;
        for (int i = 9; i < 36; i++) {
            if (!want.test(getStack.invoke(inv, i))) continue;
            int spare = spare(inv);
            Object handler = screenHandler.get(me);
            clickSlot.invoke(interactionManager.get(Fight.client), syncId.getInt(handler), i, spare, swap, me);   // like pressing that number over it
            return spare;
        }
        return -1;
    }

    // The hotbar slot it can give up: an empty one, else one holding nothing it fights with.
    private static int spare(Object inv) throws Exception {
        for (int i = 0; i < 9; i++) if ("minecraft:air".equals(id(getStack.invoke(inv, i)))) return i;
        for (int i = 8; i >= 0; i--) {
            String s = id(getStack.invoke(inv, i));
            if (!(s.endsWith("_sword") || s.endsWith("_axe") || s.endsWith("_spear") || s.endsWith("ender_pearl") || s.endsWith("mace") || s.endsWith("golden_apple") || s.endsWith("cobweb")
                    || s.endsWith("wind_charge") || s.endsWith("totem_of_undying") || s.endsWith("bucket") || s.endsWith("splash_potion")
                    || s.endsWith("respawn_anchor") || s.endsWith("glowstone") || s.endsWith("end_crystal") || s.endsWith("obsidian") || s.endsWith("shield")
                    || s.endsWith("bow") || s.endsWith("rail") || s.endsWith("tnt_minecart") || s.endsWith("flint_and_steel"))) return i;
        }
        // All in use: anything but its totem slot and its sword (evicting the totem stopped its hotbar refills).
        for (int i = 8; i >= 0; i--) {
            String s = id(getStack.invoke(inv, i));
            if (!s.endsWith("totem_of_undying") && !s.endsWith("_sword")) return i;
        }
        return 8;
    }

    /** Its base weapon in hand: its best sword (every mace hit swaps to the mace in the same tick; a stun slam goes
     *  sword, axe, mace). */
    private static int holdBase(Object inv, int sel) throws Exception {
        // (Not the spear: its reach doesn't carry over to the axe and mace hits, and holding it between hits spoiled
        // the stun slams: 0-10% against 55-88% from the sword. The spear is for Lunge dashes.)
        if (id(getStack.invoke(inv, sel)).endsWith("_sword")) return sel;
        String[] order = {"netherite", "diamond", "iron", "stone", "golden", "wooden"};
        for (String m : order) {
            int i = find(inv, s -> ("minecraft:" + m + "_sword").equals(id(s)));
            if (i >= 0) { setSelected.invoke(inv, i); return i; }
        }
        for (String m : order) {   // no sword (Axe mode): its best axe
            int i = find(inv, s -> ("minecraft:" + m + "_axe").equals(id(s)));
            if (i >= 0) { setSelected.invoke(inv, i); return i; }
        }
        return sel;
    }

    /** Anywhere in its inventory (hotbar or main). */
    private static boolean has(Object inv, String id) throws Exception { return any(inv, s -> id.equals(id(s))); }

    private static boolean any(Object inv, Predicate<Object> want) throws Exception {
        for (int i = 0; i < 36; i++) if (want.test(getStack.invoke(inv, i))) return true;
        return false;
    }

    // Any armor piece under half its durability.
    private static boolean worn(Object inv) throws Exception {
        for (int i = 36; i < 40; i++) {
            Object s = getStack.invoke(inv, i);
            int max = (Integer) maxDamage.invoke(s);
            if (max > 0 && (Integer) damage.invoke(s) * 2 > max) return true;
        }
        return false;
    }

    // A totem's slot from `from` on: a single one before a stack (a stack in the offhand would never need refilling).
    private static int totem(Object inv, int from) throws Exception {
        int any = -1;
        for (int i = from; i < 36; i++) {
            Object s = getStack.invoke(inv, i);
            if (!"minecraft:totem_of_undying".equals(id(s))) continue;
            if ((Integer) getCount.invoke(s) == 1) return i;
            if (any < 0) any = i;
        }
        return any;
    }

    private static int find(Object inv, Predicate<Object> want) throws Exception {
        for (int i = 0; i < 9; i++) if (want.test(getStack.invoke(inv, i))) return i;
        return -1;
    }

    private static Object item(Object stack) { try { return Fight.getItem.invoke(stack); } catch (Exception e) { return null; } }
    private static String id(Object stack) { return String.valueOf(item(stack)); }
    private static String name(Object player) { try { return Fight.name(player); } catch (Exception e) { return ""; } }
    private static String potion(Object stack) { try { return String.valueOf(component.invoke(stack, potionContents)); } catch (Exception e) { return ""; } }

    private static void back(Object inv) throws Exception {
        if (weaponSlot >= 0) setSelected.invoke(inv, weaponSlot);
        weaponSlot = -1;
    }

    private static void lookDown(Object me) throws Exception {
        setPitch.invoke(me, 90f);
        updateCrosshair.invoke(gameRenderer.get(Fight.client), 1f);
    }

    private static Object pos(int x, int y, int z) throws Exception { return blockPos.newInstance(x, y, z); }
    private static boolean isAir(Object world, int x, int y, int z) throws Exception { return (Boolean) isAir.invoke(blockState.invoke(world, pos(x, y, z))); }
    private static boolean is(Object world, int x, int y, int z, String name) throws Exception {
        String b = String.valueOf(getBlock.invoke(blockState.invoke(world, pos(x, y, z))));
        return name.equals("button") ? b.contains("_button") : b.contains("minecraft:" + name);
    }
    private static int floor(double v) { return (int) Math.floor(v); }

    private static void init() throws Exception {
        ClassLoader cl = Fight.client.getClass().getClassLoader();
        Class<?> mc = Fight.client.getClass();
        Class<?> pinv = Class.forName("net.minecraft.class_1661", false, cl), stack = Class.forName("net.minecraft.class_1799", false, cl);
        Class<?> bp = Class.forName("net.minecraft.class_2338", false, cl), v3 = Class.forName("net.minecraft.class_243", false, cl);
        Class<?> dir = Class.forName("net.minecraft.class_2350", false, cl), hand = Class.forName("net.minecraft.class_1268", false, cl);
        Class<?> bhr = Class.forName("net.minecraft.class_3965", false, cl), state = Class.forName("net.minecraft.class_4970$class_4971", false, cl);
        Class<?> entity = Class.forName("net.minecraft.class_1297", false, cl), im = Class.forName("net.minecraft.class_636", false, cl);
        Class<?> action = Class.forName("net.minecraft.class_1713", false, cl), ctype = Class.forName("net.minecraft.class_9331", false, cl);
        inventory = Fight.playerClass.getMethod("method_31548");
        getStack = pinv.getMethod("method_5438", int.class);
        getSelected = pinv.getMethod("method_67532"); setSelected = pinv.getMethod("method_61496", int.class);
        getCount = stack.getMethod("method_7947");
        component = stack.getMethod("method_58694", ctype);
        potionContents = Class.forName("net.minecraft.class_9334", false, cl).getField("field_49651").get(null);
        doItemUse = mc.getDeclaredMethod("method_1583"); doItemUse.setAccessible(true);
        doAttack = mc.getDeclaredMethod("method_1536"); doAttack.setAccessible(true);
        interactionManager = mc.getField("field_1761");
        interactBlock = im.getMethod("method_2896", Class.forName("net.minecraft.class_746", false, cl), hand, bhr);
        clickSlot = im.getMethod("method_2906", int.class, int.class, int.class, action, Fight.playerClass);
        swap = action.getField("field_7791").get(null);
        screenHandler = Fight.playerClass.getField("field_7498");
        syncId = Class.forName("net.minecraft.class_1703", false, cl).getField("field_7763");
        blockState = Class.forName("net.minecraft.class_1937", false, cl).getMethod("method_8320", bp);
        getBlock = state.getMethod("method_26204"); isAir = state.getMethod("method_26215");
        onFire = entity.getMethod("method_5809");
        swingHand = Fight.livingClass.getMethod("method_6104", hand);
        effects = Fight.livingClass.getMethod("method_6026");
        offhand = Fight.livingClass.getMethod("method_6079");
        gliding = Fight.livingClass.getMethod("method_6128");
        stopUsing = im.getMethod("method_2897", Fight.playerClass);
        damage = stack.getMethod("method_7919"); maxDamage = stack.getMethod("method_7936");
        crossbowCharged = Class.forName("net.minecraft.class_1764", false, cl).getMethod("method_7781", stack);
        useTime = Fight.livingClass.getMethod("method_6048"); clearActive = Fight.livingClass.getMethod("method_6021");
        pullTime = Class.forName("net.minecraft.class_1764", false, cl).getMethod("method_7775", stack, Fight.livingClass);
        enchantments = Class.forName("net.minecraft.class_9334", false, cl).getField("field_49633").get(null);
        cooldowns = Fight.playerClass.getMethod("method_7357");
        coolingDown = Class.forName("net.minecraft.class_1796", false, cl).getMethod("method_7904", stack);
        hunger = Fight.playerClass.getMethod("method_7344");
        foodLevel = Class.forName("net.minecraft.class_1702", false, cl).getMethod("method_7586");
        setPitch = entity.getMethod("method_36457", float.class); setYaw = entity.getMethod("method_36456", float.class);
        getYaw = entity.getMethod("method_36454"); getPitch = entity.getMethod("method_36455");
        gameRenderer = mc.getField("field_1773");
        updateCrosshair = Class.forName("net.minecraft.class_757", false, cl).getMethod("method_3190", float.class);
        Class<?> kb = Class.forName("net.minecraft.class_304", false, cl);
        useKey = Refl.field(Fight.options, "field_1904");
        setPressed = kb.getMethod("method_23481", boolean.class);
        mainHand = hand.getField("field_5808").get(null);
        up = dir.getField("field_11036").get(null); down = dir.getField("field_11033").get(null);
        north = dir.getField("field_11043").get(null); south = dir.getField("field_11035").get(null);
        west = dir.getField("field_11039").get(null); east = dir.getField("field_11034").get(null);
        blockPos = bp.getConstructor(int.class, int.class, int.class);
        vec3d = v3.getConstructor(double.class, double.class, double.class);
        blockHit = bhr.getConstructor(v3, dir, bp, boolean.class);
        entities = Class.forName("net.minecraft.class_638", false, cl).getMethod("method_18112");
        attackEntity = im.getMethod("method_2918", Fight.playerClass, entity);
        crystalClass = Class.forName("net.minecraft.class_1511", false, cl);
        ready = true;
        System.out.println("[Orbit] AI items ready: totem, water, golden apples, potions, wind charge + lunge spear + mace, cobwebs, pearl catches, crystals");
    }
}
