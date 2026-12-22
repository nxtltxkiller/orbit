package orbit.agent;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Orbit's shoulder bunny and emotes, seen by every player who uses Orbit.
 *
 * The bunny rides in the skin like Orbit capes: a second marker block (pixels 24-47 of the never-drawn 8x8
 * corner) holds 'PET', the bunny's look, and the owner's Ed25519 signature over the player's UUID. Emotes are
 * sent live through a public message relay (ntfy.sh, one private topic): "uuid emote". Other Orbit clients
 * play them only for players whose skin carries a signed bunny, so nobody can fake them for someone else.
 *
 * Hold B, scroll to pick, release to play. Bunny emotes play on the bunny; player emotes (Kamehameha, the
 * lightning aura, backflip, spin) play on you and switch the camera to third person while they run.
 * The bunny is Minecraft's own rabbit model with Orbit's textures, drawn where shoulder parrots are drawn.
 * Effects are drawn in Minecraft's additive lightning layer. Any failure turns this off and leaves the game alone.
 */
public final class Pets {
    private Pets() {}

    // The bunny's looks, in marker order: only ever append. Must match PET_VARIANTS in src/capes.js.
    static final String[] VARIANTS = { "snow", "storm", "trapper", "midnight", "skin", "chick", "wolf_pvp", "wolf_trapper", "totem", "crystal", "pearl", "spider", "anchor", "reaper", "ghost", "wolf_spirit" };
    static final int WOLF = 6;   // 6, 7: mini wolves that walk after you (box models, drawn only: nothing can hit them)   // "chick": the new yellow baby chicken, Orbit's own box model
    static final int DUCKS = 5;   // "skin": dressed in its owner's skin
    static final int SKIN = 4;
    static final String[] EMOTES = { "hi", "dance", "bunnyflip", "bunnyspin", "kamehameha", "lightning", "backflip", "spin", "scuba", "floss", "handshake", "salute", "clap", "slap", "dab", "tpose", "griddy", "facepalm", "shrug", "wave" };
    static final String[] NAMES = { "Say hi", "Bunny dance", "Bunny backflip", "Bunny spin", "Kamehameha", "Lightning aura", "Backflip", "Spin", "Scuba", "Floss", "Handshake", "Salute", "Clap", "Slap", "Dab", "T-Pose", "Griddy", "Facepalm", "Shrug", "Wave" };
    static final float[] LENGTH = { 2.4f, 4.0f, 1.3f, 1.4f, 6.0f, 5.0f, 1.0f, 1.2f, 4.0f, 3.2f, 1.8f, 2.0f, 2.6f, 1.4f, 1.6f, 3.0f, 3.2f, 2.0f, 1.6f, 2.2f };
    static final String TOPIC = "orbit-fx-9d11c15fe764aad5fce5bff5";
    static final int KEY_B = 66;

    private record Pet(int variant, byte[] sig, int seat) {}   // seat: 0 = shoulder, 1 = on the head (marker byte 70)
    private record Fx(int emote, long start) {}
    private static final Map<Object, Pet> markers = new ConcurrentHashMap<>();    // skin texture id -> marker
    private static final Map<Object, Integer> verified = new ConcurrentHashMap<>(); // skin texture id -> variant (signed for its owner)
    private static final Map<Object, UUID> owners = new ConcurrentHashMap<>();     // skin texture id -> player UUID
    private static final Map<UUID, Fx> playing = new ConcurrentHashMap<>();
    private static final String FORCE = System.getProperty("orbit.pets.force");      // test only: everyone gets this bunny
    private static final String DEMO = System.getProperty("orbit.pets.demo");        // test only: loop this emote on yourself

    private static volatile boolean ready, failed;
    private static ClassLoader cl;
    private static Object client, options, perspective3rd, perspFront, emoteCam, rabbitRoot, overlayUv, lightningLayer;
    private static Object head, ears0, ears1, lFront, rFront, lHaunch, rHaunch, tail;
    private static Field fId, fSkin, fSneak, fPitch, fYaw, fRoll, fPlayer, fScreen, fOptions;
    private static Method body, texturePath, getId, getUuid, submitCustom, peek, copyEntry, posMatrix, normMatrix, renderPart, resetPart, getChild,
            cutout, emissive, identifier, read, register, textureManager, vertex, color, getPersp, setPersp, keyCode, matrixSet;
    private static Constructor<?> matrixStack, backedTexture, matrix4;
    private static Class<?> customIface, playerState;
    private static final Map<Integer, Object> layers = new ConcurrentHashMap<>();
    private static PublicKey key;

    // ------------------------------------------------------------------ markers (from Capes.seen / Capes.apply)
    /** The pet block of a downloaded skin (72 bytes from pixels 24-47), or null when it has none. */
    static void seen(Object textureId, byte[] p, Object image, Method getColor) {
        if (image != null && ("skin".equals(FORCE) || (p != null && p[0] == 'P' && p[3] == 1 && p[4] == 1 && (p[5] & 255) == SKIN))) {
            try {
                int[] skin = new int[64 * 64];
                for (int i = 0; i < skin.length; i++) skin[i] = (int) getColor.invoke(image, i & 63, i >> 6);
                skinBunny.put(textureId, dress(skin));
                skinLayers.remove(textureId);
            } catch (Throwable t) { System.out.println("[Orbit] skin bunny failed: " + t); }
        }
        if (p != null && p[0] == 'P' && p[1] == 'E' && p[2] == 'T' && p[3] == 1 && p[4] == 1 && (p[5] & 255) < VARIANTS.length) {
            byte[] sig = new byte[64];
            System.arraycopy(p, 6, sig, 0, 64);
            markers.put(textureId, new Pet(p[5] & 255, sig, p[70] & 1));
        } else {
            markers.remove(textureId);
        }
    }

    /** A player list entry's skin: remember whose it is, and check its bunny's signature once. */
    static void note(UUID uuid, Object textureId) {
        if (uuid == null || textureId == null) return;
        owners.put(textureId, uuid);
        if (verified.containsKey(textureId)) return;
        Pet p = markers.get(textureId);
        if (FORCE != null) { verified.put(textureId, Math.max(0, java.util.Arrays.asList(VARIANTS).indexOf(FORCE)) | ("head".equals(System.getProperty("orbit.pets.seat")) ? 256 : 0)); relay(); return; }
        if (p == null) return;
        try {
            if (key == null) key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(Capes.PUBLIC_KEY)));
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(key);
            s.update(("orbit-pet:" + uuid.toString().replace("-", "") + ":bunny").getBytes(StandardCharsets.UTF_8));
            if (s.verify(p.sig)) { verified.put(textureId, p.variant | (p.seat << 8)); relay(); }   // low byte: look, bit 8: on the head
            else verified.put(textureId, -1);
        } catch (Throwable t) {
            verified.put(textureId, -1);
        }
    }

    /** Nothing left to learn about this skin (checked, or known to carry no bunny). */
    static boolean settled(Object id) { return verified.containsKey(id) || (owners.containsKey(id) && !markers.containsKey(id) && FORCE == null); }

    // ------------------------------------------------------------------ the "My skin" bunny
    private static int[][] faces(int u, int v, int w, int h, int d) {
        return new int[][] { { u + d, v, w, d }, { u + d + w, v, w, d }, { u, v + d, d, h }, { u + d, v + d, w, h }, { u + d + w, v + d, d, h }, { u + 2 * d + w, v + d, w, h } };
    }
    /** A 64x32 rabbit texture in a 64x64 skin's colours (ARGB). Same as dressSkin() in ui/scene.js. */
    static int[] dress(int[] skin) {
        java.util.function.BiFunction<Integer, Integer, int[]> get = (x, y) -> { int c = skin[y * 64 + x]; return new int[] { (c >> 16) & 255, (c >> 8) & 255, c & 255, c >>> 24 }; };
        java.util.function.BiFunction<Integer, Integer, int[]> px = (x, y) -> { int[] o = get.apply(x + 32, y); return o[3] > 16 ? o : get.apply(x, y); };
        float[] hair = new float[3]; int n = 0;
        for (int y = 0; y < 8; y++) for (int x = 8; x < 16; x++) { int[] c = px.apply(x, y); for (int i = 0; i < 3; i++) hair[i] += c[i]; n++; }
        for (int i = 0; i < 3; i++) hair[i] /= n;
        int[] eye = { 40, 40, 50, 255 }; int best = -1;
        for (int x = 9; x < 15; x++) { int[] c = get.apply(x, 12); int sat = Math.max(c[0], Math.max(c[1], c[2])) - Math.min(c[0], Math.min(c[1], c[2])); if (sat > best && c[3] > 0) { best = sat; eye = c; } }
        float[] tone = avg(get, new int[][] { { 9, 14 }, { 14, 14 }, { 10, 15 }, { 13, 15 } }), shoe = avg(get, new int[][] { { 4, 31 }, { 5, 31 }, { 6, 31 }, { 20, 63 }, { 21, 63 } });
        float lumH = 0.3f * hair[0] + 0.59f * hair[1] + 0.11f * hair[2];
        int fur = rgb(hair), light = rgb(mixf(hair, new float[] { 255, 255, 255 }, lumH < 90 ? 0.35f : 0.18f));
        int pink = 0xFF9EB2 | 0xFF000000, eyeC = rgb(new float[] { eye[0], eye[1], eye[2] }), toneC = rgb(tone), shoeC = rgb(shoe);
        int earIn = rgb(mixf(new float[] { 255, 158, 178 }, tone, 0.35f)), crown = rgb(mixf(hair, new float[] { 255, 255, 255 }, 0.08f));
        int[] out = new int[64 * 32];
        java.util.Arrays.fill(out, fur);
        // head: fur, lighter muzzle, bunny eyes in your eye colour
        int[][] hf = faces(32, 0, 5, 4, 5);
        for (int f = 0; f < 6; f++) { int[] R = hf[f]; for (int y = 0; y < R[3]; y++) for (int x = 0; x < R[2]; x++) {
            float u = x / (float) Math.max(1, R[2] - 1), v = y / (float) Math.max(1, R[3] - 1); int c;
            if (f != 3) c = f == 0 ? crown : fur;
            else if ((Math.abs(u - 0.18f) < 0.13f || Math.abs(u - 0.82f) < 0.13f) && v > 0.2f && v < 0.62f) c = v < 0.36f && (u < 0.12f || (u > 0.68f && u < 0.76f)) ? 0xFFFFFFFF : eyeC;
            else c = v > 0.6f ? light : fur;
            out[(R[1] + y) * 64 + R[0] + x] = c; } }
        fillAll(out, faces(32, 9, 1, 1, 1), pink);
        for (int[] ear : new int[][] { { 52, 0 }, { 58, 0 } }) { int[][] ef = faces(ear[0], ear[1], 2, 5, 1); fillAll(out, ef, fur);
            int[] R = ef[3]; for (int y = 0; y < R[3]; y++) for (int x = 0; x < R[2]; x++) { float u = x / (float) Math.max(1, R[2] - 1), v = y / (float) Math.max(1, R[3] - 1); if (u > 0.2f && u < 0.8f && v > 0.15f) out[(R[1] + y) * 64 + R[0] + x] = earIn; } }
        fillAll(out, faces(52, 6, 3, 3, 2), light);
        copy(out, skin, new int[] { 0, 0, 6, 5, 10 }, new int[] { 16, 16, 8, 12, 4 }, new int[] { 16, 32 }, new int[] { 3, 5, 2, 0, 4, 1 });
        copy(out, skin, new int[] { 8, 15, 2, 7, 2 }, new int[] { 32, 48, 4, 12, 4 }, new int[] { 48, 48 }, new int[] { 0, 1, 2, 3, 4, 5 });
        copy(out, skin, new int[] { 0, 15, 2, 7, 2 }, new int[] { 40, 16, 4, 12, 4 }, new int[] { 40, 32 }, new int[] { 0, 1, 2, 3, 4, 5 });
        for (int[] r : new int[][] { { 8, 15 }, { 0, 15 } }) { int[][] rf = faces(r[0], r[1], 2, 7, 2); for (int f = 2; f < 6; f++) { int[] R = rf[f]; for (int x = 0; x < R[2]; x++) out[(R[1] + R[3] - 1) * 64 + R[0] + x] = toneC; } }
        copy(out, skin, new int[] { 30, 15, 2, 4, 5 }, new int[] { 16, 48, 4, 12, 4 }, new int[] { 0, 48 }, new int[] { 0, 1, 2, 3, 4, 5 });
        copy(out, skin, new int[] { 16, 15, 2, 4, 5 }, new int[] { 0, 16, 4, 12, 4 }, new int[] { 0, 32 }, new int[] { 0, 1, 2, 3, 4, 5 });
        fillAll(out, faces(26, 24, 2, 1, 7), shoeC); fillAll(out, faces(8, 24, 2, 1, 7), shoeC);
        if (lumH < 70) for (int[][] rf : new int[][][] { faces(32, 0, 5, 4, 5), faces(0, 0, 6, 5, 10) }) for (int[] R : rf) for (int x = 0; x < R[2]; x++) {
            int i = R[1] * 64 + R[0] + x, c = out[i];
            out[i] = rgb(mixf(new float[] { (c >> 16) & 255, (c >> 8) & 255, c & 255 }, new float[] { 255, 255, 255 }, 0.22f)); }
        return out;
    }
    private static float[] avg(java.util.function.BiFunction<Integer, Integer, int[]> get, int[][] pts) {
        float[] a = new float[3]; for (int[] p : pts) { int[] c = get.apply(p[0], p[1]); for (int i = 0; i < 3; i++) a[i] += c[i]; }
        for (int i = 0; i < 3; i++) a[i] /= pts.length; return a;
    }
    private static float[] mixf(float[] a, float[] b, float t) { return new float[] { a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t }; }
    private static int rgb(float[] c) { return 0xFF000000 | (Math.min(255, Math.round(c[0])) << 16) | (Math.min(255, Math.round(c[1])) << 8) | Math.min(255, Math.round(c[2])); }
    private static void fillAll(int[] out, int[][] rf, int c) { for (int[] R : rf) for (int y = 0; y < R[3]; y++) for (int x = 0; x < R[2]; x++) out[(R[1] + y) * 64 + R[0] + x] = c; }
    private static void copy(int[] out, int[] skin, int[] r, int[] base, int[] over, int[] map) {
        int[][] rf = faces(r[0], r[1], r[2], r[3], r[4]), B = faces(base[0], base[1], base[2], base[3], base[4]), O = faces(over[0], over[1], base[2], base[3], base[4]);
        for (int f = 0; f < 6; f++) { int[] R = rf[f], b = B[map[f]], o = O[map[f]];
            for (int y = 0; y < R[3]; y++) for (int x = 0; x < R[2]; x++) {
                int sx = (int) ((x + 0.5f) / R[2] * b[2]), sy = (int) ((y + 0.5f) / R[3] * b[3]);
                int oc = skin[(o[1] + sy) * 64 + o[0] + sx], bc = skin[(b[1] + sy) * 64 + b[0] + sx];
                out[(R[1] + y) * 64 + R[0] + x] = (oc >>> 24) > 16 ? (oc | 0xFF000000) : (bc | 0xFF000000); } }
    }
    private static final Map<Object, int[]> skinBunny = new ConcurrentHashMap<>();
    private static final Map<Object, Object> skinLayers = new ConcurrentHashMap<>();
    private static Constructor<?> newImage;
    private static Method setColor;
    private static Object skinLayer(Object tex) throws Exception {
        Object l = skinLayers.get(tex);
        if (l != null) return l;
        int[] px = skinBunny.get(tex);
        if (px == null) return layer(0);
        Object img = newImage.newInstance(64, 32, false);
        for (int i = 0; i < px.length; i++) setColor.invoke(img, i & 63, i >> 6, px[i]);
        Object id = identifier.invoke(null, "orbit", "pets/skin_" + Integer.toHexString(tex.hashCode()));
        Supplier<String> label = () -> "Orbit skin bunny";
        register.invoke(textureManager.invoke(client), id, backedTexture.newInstance(label, img));
        l = cutout.invoke(null, id);
        skinLayers.put(tex, l);
        return l;
    }

    private static int variantOf(Object textureId) { Integer v = verified.get(textureId); return v == null ? -1 : v; }

    // ------------------------------------------------------------------ live relay (ntfy.sh)
    private static volatile boolean relayOn;
    private static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private static final Pattern COS = Pattern.compile("\"message\":\"([0-9a-f]{32}) cos (-?\\d{1,3}(?:,-?\\d{1,3}){3,15})\"");
    private static final Pattern TIME = Pattern.compile("\"time\":(\\d+)");
    private static final Pattern CAPESIG = Pattern.compile("\"message\":\"([0-9a-f]{32}) capesig ([a-z0-9-]{1,40}) ([A-Za-z0-9+/]{86}==)\"");
    private static final Pattern RAW = Pattern.compile("\"message\":\"([^\"\\\\]*)\"");
    private static final Pattern MSG = Pattern.compile("\"event\":\"message\".*?\"message\":\"([0-9a-f]{32}) ([a-z]+)\"");

    private static volatile java.util.stream.Stream<String> relayBody; private static volatile long relayLine;
    /** Every tick: the relay says something every 45 s. Two silent minutes (PC slept, network changed) = a dead line: hang up, the reader reconnects. */
    static void relayCheck() {
        java.util.stream.Stream<String> b = relayBody;
        if (b == null || System.currentTimeMillis() - relayLine < 120_000) return;
        relayBody = null;
        try { b.close(); } catch (Throwable ignored) {}
    }
    /** Emotes and kill effects of players who went out of sight before they ended. */
    private static void expire() { long t = System.currentTimeMillis() - 15_000; playing.values().removeIf(f -> f.start < t); killFx.values().removeIf(k -> k[0] < t); }
    static synchronized void relay() {
        if (relayOn) return;
        relayOn = true;
        Thread t = new Thread(() -> {
            long wait = 2000;
            while (true) {
                try {
                    HttpRequest req = HttpRequest.newBuilder(URI.create("https://ntfy.sh/" + TOPIC + "/json?since=12h")).header("User-Agent", "Orbit").build();
                    HttpResponse<java.util.stream.Stream<String>> r = http.send(req, HttpResponse.BodyHandlers.ofLines());
                    if (r.statusCode() != 200) { r.body().close(); throw new java.io.IOException("HTTP " + r.statusCode()); }
                    wait = 2000;
                    relayLine = System.currentTimeMillis(); relayBody = r.body();
                    r.body().forEach(raw -> {
                        relayLine = System.currentTimeMillis();
                        // signed messages (Relay): check the signature and the player's pinned key, then read the payload
                        Matcher rm = RAW.matcher(raw);
                        if (!rm.find()) return;
                        String body = rm.group(1), word = body.length() > 33 ? body.substring(33).split(" ", 2)[0] : "";
                        String payload = Relay.open(body, !word.startsWith("kfx") && !word.equals("killfx"));
                        if (payload == null) return;
                        String line = raw.substring(0, rm.start(1)) + payload + raw.substring(rm.end(1));
                        if (Ranked.relayLine(line)) return;   // someone's SR (Orbit Ranked)
                        Matcher cs = CAPESIG.matcher(line);
                        if (cs.find()) { Capes.relaySig(uuid(cs.group(1)), cs.group(2), cs.group(3)); return; }   // the owner's signature for someone's rare cape
                        Matcher c = COS.matcher(line);
                        if (c.find()) {   // someone's clothes: pet, seat, aura, hands (the newest message wins)
                            String[] f = c.group(2).split(",");
                            int[] v = { -1, 0, 0, 0, 0, 0, 100, 0, 0, -1, 0, 0, 0, 0, 0 };   // pet, seat, aura, hands, hat, wings, wing size %, wing height, wing distance, cape, back, trail, kill fx, name glow, title (1 Tryhard)
                            for (int i = 0; i < Math.min(f.length, v.length); i++) v[i] = Integer.parseInt(f[i]);
                            v[6] = Math.max(40, Math.min(180, v[6])); v[7] = Math.max(-8, Math.min(8, v[7])); v[8] = Math.max(-2, Math.min(6, v[8]));   // same limits as the Wardrobe sliders: no giant wings from a forged message
                            cos.put(uuid(c.group(1)), v);
                            return;
                        }
                        Matcher tm = TIME.matcher(line);
                        if (tm.find() && System.currentTimeMillis() / 1000 - Long.parseLong(tm.group(1)) > 15) return;   // a replayed old emote
                        Matcher m = MSG.matcher(line);
                        if (!m.find()) return;
                        UUID u = uuid(m.group(1));
                        expire();
                        if ("killfx".equals(m.group(2))) { killFx.put(u, new long[] { System.currentTimeMillis(), 0 }); return; }   // an older Orbit's kill effect (on the killer)
                        if (m.group(2).length() == 4 && m.group(2).startsWith("kfx")) { killFx.put(u, new long[] { System.currentTimeMillis(), m.group(2).charAt(3) - 'a' }); return; }   // a kill effect on its victim
                        int e = java.util.Arrays.asList(EMOTES).indexOf(m.group(2));
                        if (e < 0 || u.equals(self())) return;   // our own emotes already play locally
                        playing.put(u, new Fx(e, System.currentTimeMillis()));
                        System.out.println("[Orbit] emote from " + u + ": " + EMOTES[e]);
                    });
                } catch (Throwable e) {
                    System.out.println("[Orbit] emote relay reconnecting: " + e);
                }
                try { Thread.sleep(wait); } catch (InterruptedException ie) { return; }
                wait = Math.min(wait * 2, 60000);
            }
        }, "Orbit emote relay");
        t.setDaemon(true);
        t.start();
        System.out.println("[Orbit] emote relay listening");
    }

    // ------------------------------------------------------------------ kill effects and trails (playtime rewards)
    static final String[] TRAILS = { "None", "Ember", "Starlight", "Dragon fire", "Silk thread" };
    static final String[] KILLFX = { "None", "Gold burst", "Soul flames", "Lightning", "Web snare" };
    // The Trapper catalog (Wardrobe > Trapper): made for inwardo. Items from these indices on are trapper-only to equip
    // (inwardo and the owner); everyone on Orbit still sees them on whoever wears them.
    static final int TRAPPER_HAT = 11, TRAPPER_FX = 4;
    static boolean trapper() { return "inwardo".equalsIgnoreCase(Ranked.myName()) || Capes.isOwner(); }
    static final String[] GLOWS = { "None", "Gold", "Rainbow" };
    // Kill effects play on the player you KILLED (where everyone, you included in first person, can see them).
    // They used to play on the killer: invisible to yourself, since first person never draws your own body.
    // value = { time ms, kind } (kind 0 = old relay message: use that player's own kill effect)
    private static final Map<UUID, long[]> killFx = new ConcurrentHashMap<>();
    /** You won a round against victim (null = unknown): your kill effect plays on them, for everyone on Orbit. */
    static void killed(Object victim) { killed(victim, null); }
    static void killed(Object victim, double[] pos) {
        UUID me = self();
        int kind = myCos()[12];
        if (me == null || kind <= 0) return;
        UUID at = victim instanceof UUID v ? v : me;
        killFx.put(at, new long[] { System.currentTimeMillis(), kind });
        if (pos != null) killAt = new double[] { pos[0], pos[1], pos[2], System.currentTimeMillis(), kind, at.hashCode() };
        // "<uuid> kfx<a..>": the letter carries the kind (old Orbits ignore the word; they only knew "killfx")
        String body = Relay.sign(at.toString().replace("-", "") + " kfx" + (char) ('a' + Math.min(25, kind)));
        http.sendAsync(HttpRequest.newBuilder(URI.create("https://ntfy.sh/" + TOPIC)).header("User-Agent", "Orbit").POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding()).exceptionally(e -> null);
    }
    // Most servers remove or respawn the victim the moment it dies, so the effect drawn on its body never shows. When the
    // body isn't drawing, the same effect plays on the HUD at the spot it died, projected from the world (still in 3D).
    private static volatile double[] killAt;   // { x, y, z, time ms, kind, victim hash }
    private static volatile long killSeenAt; private static volatile int killSeenWho;
    static void killHud(Object ctx, int W, int H, Object player) {
        double[] k = killAt;
        if (k == null) return;
        long age = System.currentTimeMillis() - (long) k[3];
        if (age > 1400) { killAt = null; return; }
        if (killSeenWho == (int) k[5] && System.currentTimeMillis() - killSeenAt < 120) return;   // the body is drawing it
        try {
            float[] p = Waypoints.project(player, k[0], k[1] + 0.9, k[2], W, H);
            if (p == null) return;
            Ui.frame(ctx);
            float t = age / 1000f, fade = Math.max(0, 1 - t / 1.4f), s = Math.max(0.4f, Math.min(40, p[2])), cx = p[0], cy = p[1];
            int kind = (int) k[4];
            if (kind == 3) {   // lightning: a jagged white-blue bolt down onto the spot, flashing
                if ((age / 70) % 3 == 2 && t < 0.6f) return;
                float x = cx, y = 0;
                java.util.Random r = new java.util.Random((long) k[3]);
                while (y < cy) { float nx = cx + (r.nextFloat() - 0.5f) * s * 0.8f, ny = Math.min(cy, y + s * (0.3f + r.nextFloat() * 0.4f)); Ui.line(x, y, nx, ny, Math.max(1, s * 0.06f), ((int) (255 * fade) << 24) | 0xE8F2FF); x = nx; y = ny; }
                Ui.rrect(cx - s * 0.6f, cy - s * 0.15f, cx + s * 0.6f, cy + s * 0.15f, s * 0.15f, ((int) (120 * fade) << 24) | 0xB8D4FF);
                return;
            }
            if (kind == 4) {   // web snare: spokes and rings flick open
                float open = 1 - (float) Math.pow(1 - Math.min(1, t / 0.35f), 3), R = s * (0.3f + 1.4f * open);
                int col = ((int) (220 * fade) << 24) | 0xF0F4FA;
                for (int i = 0; i < 8; i++) { double a = i * Math.PI / 4 + 0.2; Ui.line(cx, cy, cx + (float) Math.cos(a) * R, cy + (float) Math.sin(a) * R * 0.55f, Math.max(0.8f, s * 0.025f), col); }
                for (int ring = 1; ring <= 4; ring++) { float rr = R * ring / 4f; for (int i = 0; i < 8; i++) { double a = i * Math.PI / 4 + 0.2, b = a + Math.PI / 4; Ui.line(cx + (float) Math.cos(a) * rr, cy + (float) Math.sin(a) * rr * 0.55f, cx + (float) Math.cos(b) * rr, cy + (float) Math.sin(b) * rr * 0.55f, Math.max(0.6f, s * 0.018f), col); } }
                return;
            }
            boolean soul = kind == 2;
            for (int i = 0; i < 34; i++) {   // gold burst flies out; soul flames rise
                float a = (float) (i * 2.39996), sp = 0.6f + hashF(i, kind, 9) * 0.9f, life = Math.min(1, t / 1.2f);
                float dx = soul ? (float) Math.cos(a) * s * 0.35f * (0.4f + life) : (float) Math.cos(a) * s * sp * 1.3f * (1 - (float) Math.pow(1 - life, 2.2));
                float dy = soul ? -s * (0.2f + sp * 1.4f * life) : (float) Math.sin(a) * s * sp * 0.9f * (1 - (float) Math.pow(1 - life, 2.2)) + s * 0.6f * life * life;
                float sz = Math.max(0.8f, s * (soul ? 0.09f : 0.07f) * (1 - life * 0.6f));
                int col = soul ? (i % 3 == 0 ? 0xE8FFFF : 0x5FE0F0) : (i % 4 == 0 ? 0xFFF6C8 : i % 4 == 1 ? 0xFFD24A : 0xF5A623);
                Ui.rrect(cx + dx - sz, cy + dy - sz, cx + dx + sz, cy + dy + sz, sz, ((int) (255 * fade) << 24) | col);
            }
            if (!soul && t < 0.45f) { float rr = s * (0.2f + t * 3.2f); Ui.rrect(cx - rr, cy - rr * 0.6f, cx + rr, cy + rr * 0.6f, rr * 0.6f, ((int) (90 * (1 - t / 0.45f)) << 24) | 0xFFE7A0); }
        } catch (Throwable ignored) {}
    }
    /** Particles streaming off your feet and drifting behind you (more when you move). */
    private static void drawTrail(Object entry, Object vc, int kind, float age, float amp, float[] right) throws Exception {
        Object m = posMatrix.invoke(entry);
        float move = Math.min(1, amp * 2.5f);
        if (kind == 4) {   // silk thread: four fine strands paying out behind you like a spider's dragline, sagging a little
            for (int sIdx = 0; sIdx < 4; sIdx++) {
                float ox = (sIdx - 1.5f) * 0.12f, sway = (float) Math.sin(age * 0.07f + sIdx * 1.3f) * 0.05f;
                int pts = 14;
                for (int k = 0; k < pts; k++) {
                    float f = k / (float) (pts - 1), z = 0.08f + f * (0.5f + 1.3f * move), sag = (float) Math.sin(f * Math.PI) * 0.12f;
                    float y = 1.42f - f * 0.25f + sag, x = ox * (1 - f * 0.4f) + sway * f;
                    int a = (int) (200 * (1 - f) * (0.55f + 0.45f * move));
                    sprite(vc, entry, m, right, x, y, z, 0.022f, (a << 24) | (k % 4 == 0 ? 0xFFFFFF : 0xD8DEE8));
                }
                float g = frac(age * 0.02f + sIdx * 0.27f);   // a dew drop sliding down the strand
                sprite(vc, entry, m, right, ox, 1.42f - g * 0.25f + (float) Math.sin(g * Math.PI) * 0.12f, 0.08f + g * (0.5f + 1.3f * move), 0.04f, ((int) (230 * (1 - g)) << 24) | 0xF4FAFF);
            }
            return;
        }
        int n = 16 + (int) (move * 18);   // a dense stream (bigger particles, fewer of them)
        for (int i = 0; i < n; i++) {
            float life = frac(age * (0.035f + (i % 4) * 0.006f) + i * 0.0731f);
            float x = (hashF(i, kind, 5) - 0.5f) * 0.9f, y = 1.48f - life * (0.35f + 0.55f * hashF(i, kind, 6)), z = 0.05f + life * (0.3f + 1.4f * move);   // wider, taller, longer behind you
            float sz = (kind == 3 ? 0.11f : 0.085f) * (1 - life * 0.7f);   // big enough to see from across a fight
            int col;
            if (kind == 1) col = life < 0.3f ? 0xFFF3A0 : life < 0.65f ? 0xFF9A1A : 0xC0300A;
            else if (kind == 2) col = (i % 3 == 0) ? 0xFFFFFF : (i % 3 == 1) ? 0xA8E8FF : 0xD8C8FF;
            else col = life < 0.25f ? 0xFFE27A : life < 0.6f ? 0xFF5A10 : 0x9A1408;
            float tw = kind == 2 ? 0.5f + 0.5f * (float) Math.sin(age * 0.6f + i) : 1;
            sprite(vc, entry, m, right, x, y, z, sz * (0.6f + 0.4f * tw), ((int) (255 * Math.min(1, (1 - life) * 1.6f) * tw) << 24) | col);
        }
    }
    /** The kill effect, t seconds in (lasts 1.4 s). */
    private static void drawKill(Object entry, Object vc, int kind, float t, float[] right) throws Exception {
        Object m = posMatrix.invoke(entry);
        float fade = Math.max(0, 1 - t / 1.4f);
        if (kind == 4) {   // web snare: a flat web flicks open at your feet (8 spokes, 4 rings) and settles, then dissolves
            float open = 1 - (float) Math.pow(1 - Math.min(1, t / 0.35f), 3), R = 0.25f + 1.45f * open;
            for (int sp = 0; sp < 8; sp++) {
                double a = sp * Math.PI / 4 + 0.2;
                for (int k = 1; k <= 9; k++) { float r = R * k / 9; sprite(vc, entry, m, right, (float) Math.cos(a) * r, 1.46f, (float) Math.sin(a) * r, 0.03f, ((int) (240 * fade) << 24) | 0x8A94A6); }
            }
            for (int ring = 1; ring <= 4; ring++) {
                float r = R * ring / 4.5f;
                int n = 10 + ring * 6;
                for (int k = 0; k < n; k++) {
                    double a = k * 2 * Math.PI / n;
                    float droop = 0.88f + 0.12f * (float) Math.abs(Math.cos(a * 4));   // threads sag between spokes
                    sprite(vc, entry, m, right, (float) Math.cos(a) * r * droop, 1.46f, (float) Math.sin(a) * r * droop, 0.022f, ((int) (200 * fade) << 24) | (ring % 2 == 0 ? 0x5E6878 : 0xF4F7FB));
                }
            }
            return;
        }
        if (kind == 1) {   // gold burst: a shell of gold sparks blowing outward, then a slow glitter fall
            for (int i = 0; i < 40; i++) {
                float a = i * 2.39996f, e = (hashF(i, 1, 9) - 0.5f) * 2.2f, r = 0.2f + t * 1.8f;
                float x = (float) (Math.cos(a) * Math.cos(e)) * r, z = (float) (Math.sin(a) * Math.cos(e)) * r, y = 0.6f - (float) Math.sin(e) * r + t * t * 0.9f;
                sprite(vc, entry, m, right, x, y, z, 0.05f * fade + 0.01f, ((int) (255 * fade) << 24) | (i % 3 == 0 ? 0xFFF8D8 : i % 3 == 1 ? 0xFFD23C : 0xE89A10));
            }
        } else if (kind == 2) {   // soul flames: cyan wisps spiralling up around you
            for (int i = 0; i < 36; i++) {
                float a = i * 0.7f + t * 5, r = 0.55f + 0.15f * (float) Math.sin(i + t * 4), y = 1.5f - ((t * 1.6f + i * 0.045f) % 2.4f);
                sprite(vc, entry, m, right, (float) Math.cos(a) * r, y, (float) Math.sin(a) * r, 0.045f, ((int) (230 * fade) << 24) | (i % 2 == 0 ? 0x7AF8FF : 0x2AA8C8));
            }
        } else {   // lightning: three jagged bolts slamming down onto you, a flash ring
            for (int b = 0; b < 3; b++) {
                float bx = (float) Math.cos(b * 2.1f) * 0.6f, bz = (float) Math.sin(b * 2.1f) * 0.6f;
                for (int k = 0; k < 18; k++) {
                    float y = -3.2f + k * 0.26f, jx = (hashF(k, b, (int) (t * 12)) - 0.5f) * 0.35f, jz = (hashF(k, b + 7, (int) (t * 12)) - 0.5f) * 0.35f;
                    sprite(vc, entry, m, right, bx * (1 - k / 18f) + jx, y, bz * (1 - k / 18f) + jz, 0.05f, ((int) (255 * fade) << 24) | (k % 3 == 0 ? 0xFFFFFF : 0xA8D8FF));
                }
            }
            for (int i = 0; i < 24; i++) { float a = i * 6.2832f / 24, r = 0.3f + t * 2; sprite(vc, entry, m, right, (float) Math.cos(a) * r, 1.45f, (float) Math.sin(a) * r, 0.04f, ((int) (200 * fade) << 24) | 0xD8F0FF); }
        }
    }

    private static void publish(UUID u, int emote) {
        String body = Relay.sign(u.toString().replace("-", "") + " " + EMOTES[emote]);
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://ntfy.sh/" + TOPIC)).header("User-Agent", "Orbit")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        http.sendAsync(req, HttpResponse.BodyHandlers.discarding()).exceptionally(e -> { System.out.println("[Orbit] emote not sent: " + e); return null; });
    }

    // ------------------------------------------------------------------ clothes (Right Shift > Clothes)
    // What you wear on top of your skin's pet: which pet, where it sits, an aura, flaming hands. Yours is kept in
    // hud.properties (cos.*) and sent over the relay; others' arrive the same way. Only players whose skin
    // carries a signed pet marker are drawn with any of it.
    static final String[] AURAS = auras();
    private static String[] auras() {
        String[] base = { "None", "Ultra Instinct", "Super Saiyan", "Blue", "Rose", "Kaioken", "Broly", "Void", "Ice", "Rainbow", "Lightning", "Dragons", "Water", "Lava" };
        String[] all = java.util.Arrays.copyOf(base, base.length + Auras.NAMES.length);
        System.arraycopy(Auras.NAMES, 0, all, base.length, Auras.NAMES.length);
        return all;
    }
    // -1 rainbow, -2 lightning, -3 three dragons circling you, -4 a water pool at your feet, -5 a lava pool
    static final int[] AURA_RGB = auraRgb();   // -10 - i: Auras style i
    private static int[] auraRgb() {
        int[] base = { 0, 0xB8C8D8, 0xD8B868, 0x5A7EA0, 0xB07A88, 0xA8443C, 0x6E9A6E, 0x6A5A8A, 0xC8D8E4, -1, -2, -3, -4, -5 };
        int[] all = java.util.Arrays.copyOf(base, base.length + Auras.NAMES.length);
        for (int i = 0; i < Auras.NAMES.length; i++) all[base.length + i] = -10 - i;
        return all;
    }   // sleek, muted tones
    /** A plain colour for an aura (the special ones get their own). */
    static int auraBase(int code, float t) { return code <= -10 ? Auras.COL[-10 - code] : code == -2 ? 0x8CCBFF : code == -3 ? 0xFF6A2A : code == -4 ? 0x3CA8FF : code == -5 ? 0xFF5A10 : tint(code, t); }
    static final String[] HANDS = { "None", "Fire", "Blue", "Green", "Purple", "Gold", "White", "Pink", "Red", "Rainbow", "Cyan", "Lime", "Orange", "Ice", "Magenta", "Shadow", "Multicolor" };
    static final int[] HAND_RGB = { 0, 0xFF7A1A, 0x3CA8FF, 0x5CFF4A, 0xB45CFF, 0xFFD23C, 0xFFFFFF, 0xFF5CA8, 0xFF2020, -1, 0x22F0FF, 0xB8FF2A, 0xFF9A10, 0xA8E8FF, 0xFF2AE0, 0x6A3AA8, -6 };   // -6: every flame its own colour
    private static final Map<UUID, int[]> cos = new ConcurrentHashMap<>();
    private static boolean cosSent;

    /** Your own clothes: { pet (-1 = as in the skin, 255 = none), seat (0 as in skin, 1 shoulder, 2 head), aura, hands }. */
    static int[] myCos() {
        int[] c = myCos0();
        if (!trapper()) { if (c[4] >= TRAPPER_HAT) c[4] = 0; if (c[11] >= TRAPPER_FX) c[11] = 0; if (c[12] >= TRAPPER_FX) c[12] = 0; }   // the Trapper catalog is inwardo's
        return c;
    }
    // cached per layout version: capeOverride / glowOf ask for this per player per frame (14 lookups each)
    private static int[] cosMemo; private static int cosMemoV = -1; private static long cosMemoAt;
    private static int[] myCos0() {
        long now = System.currentTimeMillis();
        if (cosMemo != null && cosMemoV == Hud.version && now - cosMemoAt < 1000 && !Booth.ON) return cosMemo.clone();
        cosMemoV = Hud.version; cosMemoAt = now; cosMemo = myCos1();
        return cosMemo.clone();
    }
    private static int[] myCos1() {
        if (Booth.wear != null) return Booth.wear;
        return new int[] { (int) Hud.f("cos", "pet", -1), (int) Hud.f("cos", "seat", 0), TEST_AURA >= 0 ? Math.min(AURAS.length - 1, TEST_AURA + testShotsDone) : (int) Hud.f("cos", "aura", 0), (int) Hud.f("cos", "hands", 0), (int) Hud.f("cos", "hat", 0), (int) Hud.f("cos", "wings", 0),
            (int) Hud.f("cos", "wingSize", 100), (int) Hud.f("cos", "wingY", 0), (int) Hud.f("cos", "wingZ", 0), myCape(), (int) Hud.f("cos", "back", 0),
            unlockedOr0(0, (int) Hud.f("cos", "trail", 0)), unlockedOr0(1, (int) Hud.f("cos", "killfx", 0)), unlockedOr0(2, (int) Hud.f("cos", "glow", 0)), Winter.tryhard() ? 1 : 0 };
    }
    /** The label of one Clothes cell in the HUD editor. */
    static String cosLabel(int i) {
        int[] c = myCos();
        return switch (i) {
            case 0 -> "Pet: " + (c[0] < 0 ? "As in skin" : c[0] == 255 ? "None" : c[0] < VARIANTS.length ? Character.toUpperCase(VARIANTS[c[0]].charAt(0)) + VARIANTS[c[0]].substring(1) : "?");
            case 1 -> "Sits: " + (c[1] == 1 ? "Shoulder" : c[1] == 2 ? "Head" : "As in skin");
            case 2 -> "Aura: " + AURAS[Math.min(c[2], AURAS.length - 1)];
            default -> "Hands: " + HANDS[Math.min(c[3], HANDS.length - 1)];
        };
    }
    /** Your picked cape's slot, or -1 when the cape list changed under it (a pack update) - never a different cape. */
    private static int myCape() {
        int i = (int) Hud.f("cos", "cape", -1);
        if (i < 0 || i >= Capes.CAPES.length) return -1;
        String id = Hud.s("cos", "capeId", null);
        return id == null || id.equals(Capes.CAPES[i]) ? (id == null && i >= 17 ? -1 : i) : -1;   // pre-id picks of pack capes: the pack was rebuilt
    }
    static final String[] COS_KEYS = { "pet", "seat", "aura", "hands", "hat", "wings", "wingSize", "wingY", "wingZ", "cape", "back", "trail", "killfx", "glow" };
    private static int unlockedOr0(int kind, int v) { return Playtime.unlockedKind(kind, v) ? v : 0; }   // playtime rewards you haven't earned yet don't show
    /** The Orbit cape this player picked in the Wardrobe (index into Capes.CAPES), or -1 for the one in their skin. */
    static int capeOverride(UUID u) {
        if (u == null) return -1;
        int[] w = u.equals(self()) ? myCos() : cos.get(u);
        return w != null && w.length > 9 ? w[9] : -1;
    }
    /** Does your pet sit on you (the bunnies and the chick)? The others walk or float beside you. */
    static boolean sits() { int v = myCos()[0]; return v < WOLF || v >= VARIANTS.length; }
    static UUID me() { return self(); }
    /** This player's name glow (0 none, 1 gold, 2 rainbow). */
    /** 1 = the Tryhard rank (every winter day played), 0 = none. */
    static int titleOf(UUID u) { if (u == null) return 0; int[] w = u.equals(self()) ? myCos() : cos.get(u); return w != null && w.length > 14 ? w[14] : 0; }
    static int glowOf(UUID u) { if (u == null) return 0; int[] w = u.equals(self()) ? myCos() : cos.get(u); return w != null && w.length > 13 ? w[13] : 0; }
    /** Sets one clothes field (0 pet, 1 seat, 2 aura, 3 hands) from the wardrobe. Saved and sent to everyone at once. */
    static void cosSet(int i, int v) {
        Hud.put("cos", COS_KEYS[i], v);
        if (i == 9) Hud.put("cos", "capeId", v >= 0 && v < Capes.CAPES.length ? Capes.CAPES[v] : "");   // remember which cape, not just its slot
        Hud.save();
        publishCos();
    }
    /** True when your own skin carries a signed pet marker (needed for others to see any of it). */
    static boolean hasPet() { return true; }   // cosmetics no longer need the skin's pet code
    /** Plays an emote on your own preview only: nothing is sent and the camera stays put. */
    static void preview(int emote) {
        UUID me = self();
        if (me != null) playing.put(me, new Fx(emote, System.currentTimeMillis()));
    }
    /** Left click = next, right click = previous. Saved and sent to everyone at once. */
    static void cosCycle(int i, int dir) {
        int[] c = myCos();
        if (i == 0) {   // -1 (as in skin), 0..n-1, 255 (none); the "skin" look needs the skin's own marker, so it is skipped here
            int[] opts = new int[VARIANTS.length + 1];
            int n = 0;
            opts[n++] = -1;
            for (int v = 0; v < VARIANTS.length; v++) if (v != SKIN) opts[n++] = v;
            opts[n++] = 255;
            int at = 0;
            for (int k = 0; k < n; k++) if (opts[k] == c[0]) at = k;
            Hud.put("cos", "pet", opts[Math.floorMod(at + dir, n)]);
        } else if (i == 1) Hud.put("cos", "seat", Math.floorMod(c[1] + dir, 3));
        else if (i == 2) Hud.put("cos", "aura", Math.floorMod(c[2] + dir, AURAS.length));
        else Hud.put("cos", "hands", Math.floorMod(c[3] + dir, HANDS.length));
        Hud.save();
        publishCos();
    }
    private static volatile long cosRetryAt;
    private static void publishCos() {
        UUID me = self();
        if (me == null) return;
        int[] c = myCos();
        String body = me.toString().replace("-", "") + " cos " + c[0] + "," + c[1] + "," + c[2] + "," + c[3] + "," + c[4] + "," + c[5] + "," + c[6] + "," + c[7] + "," + c[8] + "," + c[9] + "," + c[10] + "," + c[11] + "," + c[12] + "," + c[13] + "," + c[14];
        body = Relay.sign(body);
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://ntfy.sh/" + TOPIC)).header("User-Agent", "Orbit")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        cosRetryAt = 0;
        http.sendAsync(req, HttpResponse.BodyHandlers.discarding()).whenComplete((r, e) -> { if (e != null || r.statusCode() != 200) cosRetryAt = System.currentTimeMillis() + 300_000; });   // not sent: again in 5 minutes
        String sig = c[9] >= 0 && c[9] < Capes.CAPES.length ? Capes.sigFor(me, Capes.CAPES[c[9]]) : null;
        if (sig != null) {   // a rare cape: others only draw it with the owner's signature for our UUID
            String m = Relay.sign(me.toString().replace("-", "") + " capesig " + Capes.CAPES[c[9]] + " " + sig);
            http.sendAsync(HttpRequest.newBuilder(URI.create("https://ntfy.sh/" + TOPIC)).header("User-Agent", "Orbit").POST(HttpRequest.BodyPublishers.ofString(m)).build(), HttpResponse.BodyHandlers.discarding()).exceptionally(e -> null);
        }
        cosSent = true;
    }
    // Your aura also shows at the edges of your screen: a soft glow in its colour, pulsing; with the Lightning aura,
    // jagged bolts crawl along the edges and flicker.
    // Your fire hands also burn at the bottom of your screen: blocky flame tongues licking up from both bottom
    // corners and embers drifting up the sides, in your hand colour (Rainbow/Multicolor cycle). Kept to the edges.
    // Dragon aura + a 3-hit combo: the screen flashes orange like a fruit awakening, then a burning orange glow stays
    // on the edges for as long as your combo lasts (it ends when you get hit) and fades out smoothly.
    // Drawn as 1-unit rings that never overlap, so the gradient is smooth (no bands). Off with "Screen edge effect".
    private static volatile long flashAt;
    private static float dragonK;          // 0..1, eased toward "combo on" / "combo off"
    private static long dragonLast;
    static void comboFlash() { flashAt = System.currentTimeMillis(); }
    private static void dragonGlow(Object ctx, int w, int h, long now) throws Exception {
        float dt = dragonLast == 0 ? 0 : Math.min(0.1f, (now - dragonLast) / 1000f);
        dragonLast = now;
        float target = Fight.combo >= 3 && now - Fight.lastHitAt < 5000 ? 1 : 0;   // until you get hit (combo resets) or stop landing hits
        dragonK += (target - dragonK) * Math.min(1, dt * (target > dragonK ? 8 : 2.5f));   // fast in, slow fade out
        float burst = Math.max(0, 1 - (now - flashAt) / 600f);                              // the flash on each 3rd hit
        if (dragonK < 0.01f && burst <= 0) return;
        float pulse = 0.82f + 0.18f * (float) Math.sin(now / 160.0);
        int tint = Math.round(255 * (0.10f * dragonK + 0.35f * burst * burst));
        if (tint > 0) Hud.fillOn(ctx, 0, 0, w, h, (tint << 24) | 0xFF6A10);
        int depth = Math.max(16, Math.min(w, h) / 4);
        for (int i = 0; i < depth; i++) {
            float f = i / (float) depth, fall = (1 - f) * (1 - f) * (1 - f);                  // smooth cubic falloff inward
            int a = Math.round(200 * fall * Math.max(dragonK * pulse, burst));
            if (a <= 0) continue;
            int r = 255, g = Math.round(210 - 150 * f), b = Math.round(60 - 50 * f);          // yellow-hot at the rim, deep orange inside
            int c = (a << 24) | (r << 16) | (Math.max(0, g) << 8) | Math.max(0, b);
            Hud.fillOn(ctx, i, i, w - i, i + 1, c); Hud.fillOn(ctx, i, h - i - 1, w - i, h - i, c);           // top, bottom
            Hud.fillOn(ctx, i, i + 1, i + 1, h - i - 1, c); Hud.fillOn(ctx, w - i - 1, i + 1, w - i, h - i - 1, c);   // left, right
        }
    }
    private static void handEdges(Object ctx, int w, int h, int hands, long nowMs) throws Exception {
        float t = (nowMs % 3600000) / 1000f;
        int base = HAND_RGB[hands];
        int px = Math.max(3, Math.min(w, h) / 90);   // one flame "pixel"
        int cols = Math.max(6, w / 5 / px);           // the outer fifth on each side
        // A fixed colour: the three bands and their fade are baked into one strip texture, so a column is one draw
        // (stretched to its height, which keeps the bands proportional) instead of three. Rainbow/Multicolor keep the
        // per-band gradients, since their colour changes per column and over time.
        if (base >= 0) {
            Object[] atlas = FlameAtlas.get(base, cols, px);   // null while it is still being baked (a few frames)
            if (atlas != null) {
                int fh = 15 * px, fr = (int) ((nowMs % 1600) * 32 / 1600);   // 1.6 s loop, 20 frames a second
                Ui.frame(ctx);
                for (int side = 0; side < 2; side++)
                    Ui.imageGui(atlas[side], side == 0 ? 0 : w - cols * px, h - fh, cols * px, fh, 0, fr * fh, cols * px, fh, cols * px, 32 * fh);
                embers(ctx, w, h, px, base, t);
                return;
            }
        }
        Object strip = null;
        if (base >= 0) {
            int[] rowsArgb = new int[128];
            for (int j = 0; j < 128; j++) {
                float k = 1 - (j + 0.5f) / 128;   // 0 at the bottom of the flame, 1 at its tip
                int c = k < 0.3f ? lighten(base, 0.8f) : k < 0.7f ? lighten(base, 0.25f) : base;
                rowsArgb[j] = (Math.round(225 * (1 - k * 0.6f)) << 24) | c;
            }
            Ui.frame(ctx);
            strip = Ui.strip("flame" + Integer.toHexString(base), rowsArgb);
        }
        for (int side = 0; side < 2; side++) for (int i = 0; i < cols; i++) {
            float edge = 1 - i / (float) cols;        // tallest at the corner
            int rgb = base < 0 ? java.awt.Color.HSBtoRGB((i * 0.05f + t * 0.2f + side * 0.5f) % 1, 0.8f, 1f) & 0xFFFFFF : base;
            float flick = 0.6f + 0.4f * (float) Math.sin(t * 9 + i * 1.7f + side * 3) * (float) Math.sin(t * 5.3f + i * 0.9f);
            int rows = Math.max(1, Math.round(edge * edge * 15 * flick));
            int x = side == 0 ? i * px : w - (i + 1) * px;
            if (strip != null) { Ui.image(strip, x, h - rows * px, px, rows * px, 0, 0, 1, 128, 1, 128, (Math.round(255 * (0.6f + 0.4f * edge)) << 24) | 0xFFFFFF); continue; }
            // Three colour bands (white-hot, light, base), each one vertical gradient fill instead of a rect per row:
            // same colours and fade, ~3 draws per column instead of up to 15 (the rect-per-row version cost ~160 us/frame).
            int r0 = 0;
            for (int band = 0; band < 3 && r0 < rows; band++) {
                float limit = band == 0 ? 0.3f : band == 1 ? 0.7f : 2f;
                int r1 = r0;
                while (r1 < rows && r1 / (float) rows < limit) r1++;
                if (r1 == r0) continue;
                int c = band == 0 ? lighten(rgb, 0.8f) : band == 1 ? lighten(rgb, 0.25f) : rgb;
                int aBottom = Math.round(225 * (1 - r0 / (float) rows * 0.6f) * (0.6f + 0.4f * edge));
                int aTop = Math.round(225 * (1 - (r1 - 1) / (float) rows * 0.6f) * (0.6f + 0.4f * edge));
                Hud.gradOn(ctx, x, h - r1 * px, x + px, h - r0 * px, (aTop << 24) | c, (aBottom << 24) | c);
                r0 = r1;
            }
        }
        embers(ctx, w, h, px, base, t);
    }
    private static void embers(Object ctx, int w, int h, int px, int base, float t) throws Exception {
        for (int i = 0; i < 14; i++) {   // embers drifting up the sides
            float life = (t * (0.25f + (i % 5) * 0.05f) + i * 0.37f) % 1f;
            int side = i % 2, ex = side == 0 ? (int) (px * (1 + (i * 7) % 9 + Math.sin(t * 2 + i) * 2)) : w - (int) (px * (2 + (i * 5) % 9 + Math.sin(t * 2 + i) * 2));
            int ey = (int) (h - life * h * 0.6f);
            int rgb = base < 0 ? java.awt.Color.HSBtoRGB((i * 0.13f + t * 0.2f) % 1, 0.7f, 1f) & 0xFFFFFF : base;
            Hud.fillOn(ctx, ex, ey, ex + px - 1, ey + px - 1, ((int) (220 * (1 - life)) << 24) | lighten(rgb, 0.6f));
        }
    }
    private static final int[] FADE_L = new int[64], FADE_R = new int[64];   // the aura side fade, made once (was two arrays every frame)
    static { for (int i = 0; i < 64; i++) { float f = 1 - (i + 0.5f) / 64; int al = Math.round(255 * f * f); FADE_L[i] = (al << 24) | 0xFFFFFF; FADE_R[63 - i] = FADE_L[i]; } }
    private static void edges(Object ctx, int w, int h, int aura, long nowMs) throws Exception {
        float t = (nowMs % 3600000) / 1000f, pulse = 0.65f + 0.35f * (float) Math.sin(t * 2.2f);
        int rgb = auraBase(AURA_RGB[aura], t);
        int depth = Math.max(10, Math.min(w, h) / 9), steps = 10;
        // The glow fading inward. Top and bottom are two half-depth gradient fills each (close to the quadratic
        // falloff, no visible bands); the sides stay stacked bands (fillGradient is vertical only).
        int a0 = Math.round(70 * pulse), aMid = Math.round(70 * pulse * 0.25f), half = depth / 2;
        Hud.gradOn(ctx, 0, 0, w, half, (a0 << 24) | rgb, (aMid << 24) | rgb);
        Hud.gradOn(ctx, 0, half, w, depth, (aMid << 24) | rgb, rgb);
        Hud.gradOn(ctx, 0, h - depth, w, h - half, rgb, (aMid << 24) | rgb);
        Hud.gradOn(ctx, 0, h - half, w, h, (aMid << 24) | rgb, (a0 << 24) | rgb);
        // sides: one baked fade (quadratic, white) per side, tinted with the colour and the pulse: 2 draws, not 20
        Ui.frame(ctx);
        int tintA = (Math.round(70 * pulse) << 24) | rgb;
        Ui.image(Ui.strip("auraFadeL", FADE_L, true), 0, depth, depth, h - 2 * depth, 0, 0, 64, 1, 64, 1, tintA);
        Ui.image(Ui.strip("auraFadeR", FADE_R, true), w - depth, depth, depth, h - 2 * depth, 0, 0, 64, 1, 64, 1, tintA);
        if (AURA_RGB[aura] != -2) return;
        java.util.Random r = new java.util.Random(nowMs / 70);   // new bolts 14 times a second
        for (int b = 0; b < 4; b++) {
            if (r.nextFloat() < 0.35f) continue;   // flicker
            int edge = r.nextInt(4), len = (edge < 2 ? w : h) / 3, start = r.nextInt(Math.max(1, (edge < 2 ? w : h) - len));
            int px = 0, py = 0;
            for (int s = 0; s <= 14; s++) {
                int along = start + len * s / 14, off = 2 + r.nextInt(Math.max(3, depth / 2));
                int x = edge == 0 ? along : edge == 1 ? along : edge == 2 ? off : w - off;
                int y = edge == 0 ? off : edge == 1 ? h - off : along;
                if (s > 0) line(ctx, px, py, x, y, 0xE0E8F6FF, 0x5078C8FF);
                px = x; py = y;
            }
        }
    }
    private static void line(Object ctx, int x0, int y0, int x1, int y1, int core, int halo) throws Exception {
        int n = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= n; i++) {
            int x = x0 + (x1 - x0) * i / Math.max(1, n), y = y0 + (y1 - y0) * i / Math.max(1, n);
            Hud.fillOn(ctx, x - 1, y - 1, x + 2, y + 2, halo);
            Hud.fillOn(ctx, x, y, x + 1, y + 1, core);
        }
    }

    private static int tint(int rgb, float time) { return rgb == -1 ? java.awt.Color.HSBtoRGB((time * 0.25f) % 1, 0.75f, 1f) & 0xFFFFFF : rgb; }
    private static int lighten(int rgb, float k) {
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        return ((int) (r + (255 - r) * k) << 16) | ((int) (g + (255 - g) * k) << 8) | (int) (b + (255 - b) * k);
    }

    // Flaming hands: an animated flame sprite (pets/flame.png, 16 frames, white) tinted to the colour and drawn
    // full-bright as two crossed cards on each hand, rising, following the arms as they swing.
    private static Object flameLayer;
    // ------------------------------------------------------------------ the aura: soft light, like the big clients
    // A soft round glow sprite (made once), drawn full-bright and blended, always turned to the camera.

    private static Object glowLayer() throws Exception { return whiteGlow(); }   // full-bright and blended; shapes carry the softness
    private static java.lang.reflect.Field fGameRenderer;
    private static Method getCamera, camYaw;
    /** The camera's right direction in this player's model space (x, z), so sprites face the camera. */
    private static float[] cameraRight(Object state) {
        try {
            if (fGameRenderer == null) {
                fGameRenderer = Refl.field(client, "field_1773");
                getCamera = fGameRenderer.getType().getMethod("method_19418");
                camYaw = getCamera.getReturnType().getMethod("method_19330");
            }
            double cy = Math.toRadians(state == Wardrobe.shownState ? Wardrobe.spinYaw : (Float) camYaw.invoke(getCamera.invoke(fGameRenderer.get(client))));   // the Wardrobe's preview has its own camera: seen edge-on, an aura was a few thin lines
            double wx = -Math.cos(cy), wz = -Math.sin(cy);   // world right
            double b = Math.toRadians(Refl.field(state, "field_53446").getFloat(state)), cb = Math.cos(b), sb = Math.sin(b);
            return new float[] { (float) (wx * cb + wz * sb), (float) (wx * sb - wz * cb) };
        } catch (Throwable t) { return new float[] { 1, 0 }; }
    }
    /** A small glowing cube (blocks), slightly turned so it reads as a particle. */
    static void sprite(Object vc, Object entry, Object m, float[] right, float x, float y, float z, float size, int argb) throws Exception {
        if (right != null) {   // a camera-facing square (both sides): 8 vertices instead of a 24-vertex cube, same look from the viewer
            float s = size * 0.9f, rx = right[0] * s, rz = right[1] * s;
            float ax = x - rx, az = z - rz, bx = x + rx, bz = z + rz, y0 = y - s, y1 = y + s;
            Vtx.put(vc, m, ax, y0, az, argb, 0.5f, 0.5f, overlayUv, 0xF000F0, entry, 0f, 0f, 1f);
            Vtx.put(vc, m, bx, y0, bz, argb, 0.5f, 0.5f, overlayUv, 0xF000F0, entry, 0f, 0f, 1f);
            Vtx.put(vc, m, bx, y1, bz, argb, 0.5f, 0.5f, overlayUv, 0xF000F0, entry, 0f, 0f, 1f);
            Vtx.put(vc, m, ax, y1, az, argb, 0.5f, 0.5f, overlayUv, 0xF000F0, entry, 0f, 0f, 1f);
            Vtx.put(vc, m, ax, y1, az, argb, 0.5f, 0.5f, overlayUv, 0xF000F0, entry, 0f, 0f, -1f);
            Vtx.put(vc, m, bx, y1, bz, argb, 0.5f, 0.5f, overlayUv, 0xF000F0, entry, 0f, 0f, -1f);
            Vtx.put(vc, m, bx, y0, bz, argb, 0.5f, 0.5f, overlayUv, 0xF000F0, entry, 0f, 0f, -1f);
            Vtx.put(vc, m, ax, y0, az, argb, 0.5f, 0.5f, overlayUv, 0xF000F0, entry, 0f, 0f, -1f);
            return;
        }
        float s2 = size * 0.8f, x0 = x - s2, x1 = x + s2, y0 = y - s2, y1 = y + s2, z0 = z - s2, z1 = z + s2;
        int top = argb, side = (argb & 0xFF000000) | shade(argb & 0xFFFFFF, 0.85f);
        cface(vc, entry, m, 0xF000F0, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, side, 0, 0, -1);
        cface(vc, entry, m, 0xF000F0, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, side, 0, 0, 1);
        cface(vc, entry, m, 0xF000F0, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, side, -1, 0, 0);
        cface(vc, entry, m, 0xF000F0, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, side, 1, 0, 0);
        cface(vc, entry, m, 0xF000F0, x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0, top, 0, -1, 0);
        cface(vc, entry, m, 0xF000F0, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, side, 0, 1, 0);
    }
    /** A flat disc that fades from its centre colour to its rim colour (both sides), at height y. */
    static void disc(Object vc, Object entry, Object m, float cx, float y, float cz, float r, int center, int rim, int segs) throws Exception {
        for (int i = 0; i < segs; i++) {
            double a0 = i * Math.PI * 2 / segs, a1 = (i + 1) * Math.PI * 2 / segs;
            float x0 = cx + (float) Math.cos(a0) * r, z0 = cz + (float) Math.sin(a0) * r, x1 = cx + (float) Math.cos(a1) * r, z1 = cz + (float) Math.sin(a1) * r;
            float[][] v = { { cx, y, cz }, { cx, y, cz }, { x1, y, z1 }, { x0, y, z0 } };
            int[] col = { center, center, rim, rim };
            for (int pass = 0; pass < 2; pass++) for (int k = 0; k < 4; k++) {
                int q = pass == 0 ? k : 3 - k;
                Vtx.put(vc, m, v[q][0], v[q][1], v[q][2], col[q], 0.5f, 0.5f, overlayUv, 0xF000F0, entry, 0f, -1f, 0f);
            }
        }
    }
    private static int auraCol(int rgb, float t, float shift, float alpha) {
        int c = rgb == -1 ? java.awt.Color.HSBtoRGB((t * 0.15f + shift) % 1, 0.75f, 1f) & 0xFFFFFF : rgb == -2 ? 0x9AD8FF : rgb;
        return (Math.max(0, Math.min(255, Math.round(alpha * 255))) << 24) | c;
    }
    /** Ring at the feet, a double helix of glowing particles with trails, and rising sparks, in the aura's colour. */
    private static void drawGlowAura(Object entry, Object vc, float t, int rgb, float[] right) throws Exception {
        Object m = posMatrix.invoke(entry);
        float feet = 1.47f, TAU = (float) (Math.PI * 2), pulse = 0.75f + 0.25f * (float) Math.sin(t * 3);
        disc(vc, entry, m, 0, feet, 0, 0.75f, auraCol(rgb, t, 0, 0.32f * pulse), auraCol(rgb, t, 0.2f, 0), 24);   // a glow on the ground
        int beads = 24;
        for (int i = 0; i < beads; i++) {   // ground ring, three bright bands moving round
            float a = i * TAU / beads + t * 0.5f, R = 0.62f, bright = 0.4f + 0.6f * (float) Math.max(0, Math.sin(a * 3 - t * 3.5f));
            sprite(vc, entry, m, right, (float) Math.cos(a) * R, feet - 0.02f, (float) Math.sin(a) * R, 0.03f + 0.02f * bright, auraCol(rgb, t, i / (float) beads, 0.9f * bright));
        }
        for (int strand = 0; strand < 2; strand++) for (int i = 0; i < 10; i++) {   // double helix with short trails
            float h = ((i / 10f) + t * 0.32f) % 1f, fade = (float) Math.sin(Math.PI * h);
            float ang = h * TAU * 2 + t * 2.0f + strand * (float) Math.PI, R = 0.5f - 0.16f * h, y = feet - h * 2.3f;
            for (int k = 0; k < 3; k++) {
                float a2 = ang - k * 0.2f;
                sprite(vc, entry, m, right, (float) Math.cos(a2) * R, y + k * 0.03f, (float) Math.sin(a2) * R, (0.045f - k * 0.011f) * (0.6f + 0.4f * fade),
                        auraCol(rgb, t, h + strand * 0.5f, fade * (k == 0 ? 0.95f : 0.5f - k * 0.15f)));
            }
        }
        for (int i = 0; i < 12; i++) {   // sparks drifting up
            float ph = (t * 0.55f + i * 0.1371f) % 1f, a = i * 2.39996f + t * 0.2f, R = 0.2f + (i % 5) * 0.09f;
            sprite(vc, entry, m, right, (float) Math.cos(a) * R, feet - ph * 2.4f, (float) Math.sin(a) * R, 0.018f + 0.012f * (1 - ph), auraCol(rgb, t, i * 0.05f, (1 - ph) * 0.9f));
        }
    }

    // Three little dragons circling you at chest height, wings beating, each its own colour.
    private static final int[][] DRAGON = { { 0xC81E1E, 0xFFB03A, 0x7A0E0E, 0xFFE24A }, { 0x5A2EA8, 0xD8B8FF, 0x2E1660, 0xFF6BD6 }, { 0x1E8A3A, 0xC8F59A, 0x0E4A1E, 0x8CFF5A } };
    private static void drawDragons(Object entry, Object vc, int light, float t) throws Exception {
        for (int i = 0; i < 3; i++) {
            float a = t * 1.1f + i * (float) (Math.PI * 2 / 3), R = 1.1f;
            float x = (float) Math.cos(a) * R, z = (float) Math.sin(a) * R, y = 0.45f + (float) Math.sin(t * 2.2f + i * 2) * 0.18f - i * 0.12f;
            float dx = -(float) Math.sin(a), dz = (float) Math.cos(a);   // flying direction (around you)
            Object m = copy(posMatrix.invoke(entry));
            call(m, "translate", x, y, z);
            call(m, "rotateY", (float) Math.atan2(-dx, -dz));
            call(m, "rotateZ", -0.35f);   // banking into the turn
            call(m, "scale", 0.62f, 0.62f, 0.62f);
            int[] c = DRAGON[i];
            int body = c[0], belly = c[1], wing = c[2], eye = c[3];
            cbox(vc, entry, m, light, -1.5f, -1.5f, -3, 3, 3, 7, body);                 // body
            cbox(vc, entry, m, light, -1.1f, 0.6f, -2.6f, 2.2f, 1.0f, 6, belly);        // belly
            cbox(vc, entry, m, light, -1, -2.5f, -6, 2, 2.2f, 3.5f, body);              // neck
            cbox(vc, entry, m, light, -1.6f, -3.4f, -9, 3.2f, 2.6f, 3.4f, body);        // head
            cbox(vc, entry, m, light, -1.1f, -2.6f, -10.8f, 2.2f, 1.4f, 2, belly);      // snout
            cbox(vc, entry, m, 0xF000F0, -1.7f, -3.0f, -8.4f, 0.4f, 0.8f, 0.8f, eye);   // eyes
            cbox(vc, entry, m, 0xF000F0, 1.3f, -3.0f, -8.4f, 0.4f, 0.8f, 0.8f, eye);
            cbox(vc, entry, m, light, -1.4f, -4.6f, -7.6f, 0.6f, 1.4f, 0.6f, belly);    // horns
            cbox(vc, entry, m, light, 0.8f, -4.6f, -7.6f, 0.6f, 1.4f, 0.6f, belly);
            float flap = (float) Math.sin(t * 9 + i) * 0.7f;
            for (int s2 = -1; s2 <= 1; s2 += 2) {   // wings
                Object w = copy(m);
                call(w, "translate", s2 * 1.5f / 16f, -1.2f / 16f, -1f / 16f);
                call(w, "rotateZ", s2 * flap);
                cbox(vc, entry, w, light, s2 > 0 ? 0 : -7, -0.25f, -1.5f, 7, 0.5f, 4.5f, wing);
                cbox(vc, entry, w, light, s2 > 0 ? 0 : -1.2f, -0.6f, -1.8f, 1.2f, 1.2f, 5, body);   // wing bone
            }
            float wag = (float) Math.sin(t * 4 + i) * 0.35f;   // tail, swishing
            Object tl = copy(m);
            call(tl, "translate", 0f, -0.5f / 16f, 4f / 16f);
            call(tl, "rotateY", wag);
            cbox(vc, entry, tl, light, -1, -1, 0, 2, 2, 4, body);
            call(tl, "translate", 0f, 0f, 4f / 16f);
            call(tl, "rotateY", wag);
            cbox(vc, entry, tl, light, -0.6f, -0.6f, 0, 1.2f, 1.2f, 4, body);
            cbox(vc, entry, tl, light, -1.2f, -0.2f, 3.4f, 2.4f, 0.4f, 1.6f, wing);
        }
    }

    // A small puddle right under your feet that bubbles: water (blue, bubbles rising and popping) or lava (glowing, plopping, a few embers).
    private static void drawPool(Object entry, Object vc, float t, boolean lava, float[] right) throws Exception {
        Object m = posMatrix.invoke(entry);
        float feet = 1.475f;
        int deep = lava ? 0xE8400A : 0x1E6AE0, mid = lava ? 0xFF8A1A : 0x3C9CFF, hi = lava ? 0xFFE24A : 0xBFEFFF;
        float wob = 1 + 0.04f * (float) Math.sin(t * 2.5f);
        float size = lava ? 1f : 1.65f;   // the water is a wider pool
        disc(vc, entry, m, 0, feet, 0, 0.46f * wob * size, (0xD8 << 24) | deep, deep & 0xFFFFFF, 24);            // the puddle, fading at its edge
        disc(vc, entry, m, 0, feet - 0.004f, 0, 0.26f * wob * size, ((lava ? 0xE0 : 0x90) << 24) | mid, mid & 0xFFFFFF, 18);   // brighter middle
        for (int i = 0; i < 7; i++) {   // bubbles: rise a little, swell, pop
            float ph = (t * (lava ? 0.7f : 1.1f) + i * 0.143f) % 1f, an = i * 2.39996f + i, R = (0.06f + (i % 4) * 0.075f) * (lava ? 1 : 1.6f);
            float bx = (float) Math.cos(an) * R, bz = (float) Math.sin(an) * R;
            if (ph < 0.8f) {
                float k = ph / 0.8f;
                sprite(vc, entry, m, right, bx, feet - 0.02f - k * (lava ? 0.07f : 0.2f), bz, 0.022f + k * (lava ? 0.03f : 0.028f), ((int) (lava ? 235 : 220 * (0.55f + 0.45f * k)) << 24) | hi);
            } else {   // pop: a tiny ring of droplets
                float k = (ph - 0.8f) / 0.2f;
                for (int d = 0; d < 4; d++) {
                    double da = d * Math.PI / 2 + i;
                    sprite(vc, entry, m, right, bx + (float) Math.cos(da) * 0.05f * k, feet - (lava ? 0.07f : 0.17f) + k * 0.04f, bz + (float) Math.sin(da) * 0.05f * k, 0.008f,
                            ((int) (200 * (1 - k)) << 24) | hi);
                }
            }
        }
        if (lava) for (int i = 0; i < 4; i++) {   // a few embers
            float ph = (t * 0.45f + i * 0.25f) % 1f, an = i * 1.7f + t * 0.2f;
            sprite(vc, entry, m, right, (float) Math.cos(an) * 0.2f, feet - ph * 0.8f, (float) Math.sin(an) * 0.2f, 0.012f, ((int) ((1 - ph) * 230) << 24) | 0xFF8A1A);
        }
    }

    private static Object flames() throws Exception {
        if (flameLayer != null) return flameLayer;
        try (InputStream in = Pets.class.getResourceAsStream("/orbit/pets/flame.png")) {
            Object id = identifier.invoke(null, "orbit", "pets/flame");
            Supplier<String> label = () -> "Orbit flame";
            register.invoke(textureManager.invoke(client), id, backedTexture.newInstance(label, read.invoke(null, in)));
            flameLayer = emissive.invoke(null, id);
        }
        return flameLayer;
    }
    // Anime aura: a ring of tall flame cards around the body (feet to above the head), each on its own frame and
    // sway, with a brighter inner ring, so it reads as one flickering flame mantle.
    private static void drawFlameAura(Object entry, Object vc, float time, float k, int rgb) throws Exception {
        if (Hud.lite()) return;   // Lite: no flame particles
        if (k <= 0.01f) return;
        // Rising fire: small flames spawn around the body (feet to shoulders), rise about a block and fade.
        Object m = posMatrix.invoke(entry);
        int n = 34;
        for (int i = 0; i < n; i++) {
            float seed = i * 12.9898f, life = 0.9f + (i % 5) * 0.12f;
            float ph = ((time / life) + (i * 0.618f)) % 1;                       // 0 = born, 1 = gone
            int cycle = (int) Math.floor((time / life) + i * 0.618f);
            float r1 = frac((float) Math.sin(seed + cycle * 7.13f) * 43758.5f), r2 = frac((float) Math.sin(seed * 1.7f + cycle * 3.1f) * 24634.6f);
            double ang = r1 * Math.PI * 2;
            float rad = 0.34f + 0.16f * r2;
            float bx = (float) Math.cos(ang) * rad, bz = (float) Math.sin(ang) * rad * 0.8f;
            float by = 1.55f - r2 * 1.2f - ph * 0.95f;                           // y is down: it rises as ph grows
            float size = (0.16f + 0.12f * r1) * (1 - ph * 0.55f);
            float a = (ph < 0.15f ? ph / 0.15f : 1 - (ph - 0.15f) / 0.85f) * 0.85f * Math.min(1, k);
            int col = (Math.round(255 * a) << 24) | (i % 3 == 0 ? lighten(rgb, 0.55f) : rgb);
            int frame = (int) ((time * 16 + i * 5) % 16);
            for (int c = 0; c < 2; c++) {   // two crossed cards
                float ax = c == 0 ? size * 0.55f : 0, az = c == 0 ? 0 : size * 0.55f;
                flameQuad(vc, entry, m, bx - ax, by, bz - az, bx + ax, by, bz + az, bx + ax, by - size * 1.6f, bz + az, bx - ax, by - size * 1.6f, bz - az,
                        frame / 16f, (frame + 1) / 16f, col);
            }
        }
    }
    private static float frac(float x) { return x - (float) Math.floor(x); }

    private static void drawHands(Object entry, Object vc, float time, int rgb, float swing, float amp, float[] arms, float[] right) throws Exception {
        if (Hud.lite()) return;
        Object m = posMatrix.invoke(entry);
        int col = 0xFF000000 | rgb;
        for (int side = -1; side <= 1; side += 2) {
            // the fist: 10 px down the arm from its shoulder pivot, turned by the arm's real angles (pitch, then yaw, then roll)
            float pitch, yaw, roll;
            if (arms != null) { int o = side < 0 ? 0 : 3; pitch = arms[o]; yaw = arms[o + 1]; roll = arms[o + 2]; }
            else { pitch = (float) Math.cos(swing * 0.6662f + (side < 0 ? Math.PI : 0)) * amp; yaw = 0; roll = 0; }
            // Blocky pixel fire wrapping the forearm: glowing cubes born on the arm's surface (elbow to fist), each rising
            // (up = -y here), shrinking and cooling from a white-hot core through the colour to a dark tip.
            float cp = (float) Math.cos(pitch), sp = (float) Math.sin(pitch), cyw = (float) Math.cos(yaw), syw = (float) Math.sin(yaw), cr = (float) Math.cos(roll), sr = (float) Math.sin(roll);
            final boolean multi = rgb == -6;
            int core = 0xFF000000 | lighten(rgb, 0.85f), mid = 0xFF000000 | lighten(rgb, 0.3f), tip = 0xFF000000 | rgb;   // bright: no dark tips
            for (int i = 0; i < 8; i++) {   // sparks: tiny white-hot bits flung up and out, further than the flames
                float life = frac(time * 1.1f + hashF(i, side, 7)), a = hashF(i, side, 8) * 6.2832f, rr = 0.06f + life * 0.22f;
                float sx = (side * 6) / 16f + (float) Math.cos(a) * rr, sz2 = (float) Math.sin(a) * rr, sy = (2 + 10) / 16f - life * 0.75f;
                sprite(vc, entry, m, right, sx, sy, sz2, 0.012f, ((int) (255 * (1 - life)) << 24) | (lighten(multi ? java.awt.Color.HSBtoRGB((i * 0.21f) % 1, 0.7f, 1f) & 0xFFFFFF : rgb, 0.9f) & 0xFFFFFF));
            }
            for (int i = 0; i < 40; i++) {   // 40 bigger flames look as dense as 56 small ones, for less work
                float h1 = hashF(i, side, 1), h2 = hashF(i, side, 2), h3 = hashF(i, side, 3);
                float life = frac(time * (1.4f + h3 * 0.8f) + h1);
                // a point on the arm box surface: ring position round the arm, 5..12.5 px down it
                float ang = h2 * 6.2832f, lx = side + (float) Math.cos(ang) * 2.3f, lz = (float) Math.sin(ang) * 2.3f, ly = 5f + h3 * 7.5f;
                float y1 = ly * cp - lz * sp, z1 = ly * sp + lz * cp, x1 = lx;
                float x2 = x1 * cyw + z1 * syw, z2 = -x1 * syw + z1 * cyw, y2 = y1;
                float x3 = x2 * cr - y2 * sr, y3 = x2 * sr + y2 * cr;
                float px = (side * 5 + x3) / 16f, py = (2 + y3) / 16f - life * 0.5f, pz = z2 / 16f;
                px += (float) Math.sin(time * 7 + i) * 0.012f * life;   // flicker sideways as it rises
                float size = 0.068f * (1 - life * 0.75f) + 0.014f;
                if (multi) { int hue = java.awt.Color.HSBtoRGB((i * 0.137f + time * 0.15f) % 1, 0.8f, 1f) & 0xFFFFFF; core = lighten(hue, 0.85f); mid = lighten(hue, 0.3f); tip = hue; }
                int c = life < 0.35f ? core : life < 0.75f ? mid : tip;
                int alpha = (int) (255 * Math.min(1, (1 - life) * 3f));
                sprite(vc, entry, m, right, px, py, pz, size, (alpha << 24) | (c & 0xFFFFFF));
            }
        }
    }
    private static float hashF(int a, int b, int c) { int h = a * 374761393 + b * 668265263 + c * 1274126177; h = (h ^ (h >>> 13)) * 1274126177; return ((h ^ (h >>> 16)) & 0xFFFFFF) / (float) 0x1000000; }
    private static void flameQuad(Object vc, Object entry, Object m, float ax, float ay, float az, float bx, float by, float bz,
                                  float cx, float cy, float cz, float dx, float dy, float dz, float v0, float v1, int col) throws Exception {
        for (int pass = 0; pass < 2; pass++) {   // both sides
            float[][] q = pass == 0 ? new float[][] { { ax, ay, az, 0, v1 }, { bx, by, bz, 1, v1 }, { cx, cy, cz, 1, v0 }, { dx, dy, dz, 0, v0 } }
                                    : new float[][] { { dx, dy, dz, 0, v0 }, { cx, cy, cz, 1, v0 }, { bx, by, bz, 1, v1 }, { ax, ay, az, 0, v1 } };
            for (float[] v : q) {
                Vtx.put(vc, m, v[0], v[1], v[2], col, v[3], v[4], overlayUv, 0xF000F0, entry, 0f, -1f, 0f);
            }
        }
    }

    // ------------------------------------------------------------------ hats: built from coloured boxes, on the head
    static final String[] HATS = { "None", "Crown", "Halo", "Devil horns", "Top hat", "Wizard hat", "Cat ears", "Viking helmet", "Headphones", "Santa hat", "Ninja band", "Trapper hat", "Spider crown", "Samurai kabuto", "Pirate tricorn", "Cowboy hat", "Knit beanie", "Antlers", "Laurel wreath" };
    static final int[][] HAT_SWATCH = { { 0x2A2C32 }, { 0xD4A63A, 0x8E1022, 0xF2EFE8 }, { 0xEFE6CF }, { 0x7A2A30 }, { 0x16161A, 0x7A2A30 }, { 0x33263F, 0xC6A86A }, { 0x1A1A1E, 0xA1707C }, { 0x9A9AA4, 0xF2E8D0 },
        { 0x18181C, 0x9C3B43 }, { 0x8E2F36, 0xFFFFFF }, { 0x7A2A30, 0x18181C }, { 0x6B4630, 0xE6D9BC }, { 0x1A1618, 0xE0303C },
        { 0x1C1C22, 0xE8B23A }, { 0x1E1C1A, 0xD8A838, 0xB82230 }, { 0xB5834E, 0x2A180E }, { 0x8A1E34, 0xF2E6CE }, { 0x9C7A56, 0xEADCC4 }, { 0xEDB83E, 0xB0202A } };
    private static Object whiteTex, whiteLayer, whiteGlow;
    private static Object whiteId() throws Exception {
        if (whiteTex == null) {
            Object img = newImage.newInstance(4, 4, false);
            for (int i = 0; i < 16; i++) setColor.invoke(img, i & 3, i >> 2, 0xFFFFFFFF);
            whiteTex = identifier.invoke(null, "orbit", "pets/white");
            Supplier<String> label = () -> "Orbit white";
            register.invoke(textureManager.invoke(client), whiteTex, backedTexture.newInstance(label, img));
        }
        return whiteTex;
    }
    private static Object whiteLayer() throws Exception { if (whiteLayer == null) whiteLayer = cutout.invoke(null, whiteId()); return whiteLayer; }
    private static Object whiteGlow() throws Exception { if (whiteGlow == null) whiteGlow = emissive.invoke(null, whiteId()); return whiteGlow; }
    // A coloured box in model pixels (x, y, z, w, h, d), y down; faces shaded a little so it reads as 3D.
    private static void cbox(Object vc, Object entry, Object m, int light, float x, float y, float z, float w, float h, float d, int rgb) throws Exception {
        float x0 = x / 16, y0 = y / 16, z0 = z / 16, x1 = (x + w) / 16, y1 = (y + h) / 16, z1 = (z + d) / 16;
        int top = 0xFF000000 | lighten(rgb, 0.15f), side = 0xFF000000 | rgb, low = 0xFF000000 | shade(rgb, 0.7f);
        cface(vc, entry, m, light, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, side, 0, 0, -1);
        cface(vc, entry, m, light, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, side, 0, 0, 1);
        cface(vc, entry, m, light, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, low, -1, 0, 0);
        cface(vc, entry, m, light, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, low, 1, 0, 0);
        cface(vc, entry, m, light, x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0, top, 0, -1, 0);
        cface(vc, entry, m, light, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, low, 0, 1, 0);
    }
    private static void cface(Object vc, Object entry, Object m, int light, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz,
                              float dx, float dy, float dz, int col, float nx, float ny, float nz) throws Exception {
        Vtx.put(vc, m, ax, ay, az, col, 0.5f, 0.5f, overlayUv, light, entry, nx, ny, nz);   // fast path (MethodHandles), no per-face arrays
        Vtx.put(vc, m, bx, by, bz, col, 0.5f, 0.5f, overlayUv, light, entry, nx, ny, nz);
        Vtx.put(vc, m, cx, cy, cz, col, 0.5f, 0.5f, overlayUv, light, entry, nx, ny, nz);
        Vtx.put(vc, m, dx, dy, dz, col, 0.5f, 0.5f, overlayUv, light, entry, nx, ny, nz);
    }
    private static int shade(int rgb, float k) { return ((int) (((rgb >> 16) & 255) * k) << 16) | ((int) (((rgb >> 8) & 255) * k) << 8) | (int) ((rgb & 255) * k); }
    // On the head: the head turns and nods around the neck (y = 0); its top is 8 px up, its sides 4 px out.
    private static void drawHat(Object entry, Object vc, int light, int hat, float headYaw, float pitch, boolean sneak, float age) throws Exception {
        Object m = copy(posMatrix.invoke(entry));
        if (sneak) call(m, "translate", 0f, 0.26f, 0f);
        call(m, "rotateY", -headYaw * 0.0175f);
        call(m, "rotateX", pitch * 0.0175f);
        switch (hat) {
            case 1 -> drawModel(vc, entry, m, light, ModelData.CROWN, 0, 0);   // royal crown, built in Blender: scripts/models/crown.py
            case 2 -> {   // halo: a glowing ring floating above the head, bobbing
                float bob = (float) Math.sin(age * 0.1f) * 0.4f;
                for (int i = 0; i < 16; i++) {
                    double a = i * Math.PI / 8;
                    cbox(vc, entry, m, 0xF000F0, (float) Math.cos(a) * 4f - 0.6f, -12.5f + bob, (float) Math.sin(a) * 4f - 0.6f, 1.2f, 0.5f, 1.2f, 0xEFE6CF);
                }
            }
            case 3 -> {   // devil horns: curving up and outward
                for (int s2 = -1; s2 <= 1; s2 += 2) {
                    cbox(vc, entry, m, light, s2 * 2.5f - 0.8f, -9.2f, -1.5f, 1.6f, 1.4f, 1.6f, 0x7A2A30);
                    cbox(vc, entry, m, light, s2 * 3.0f - 0.6f, -10.4f, -1.3f, 1.2f, 1.3f, 1.2f, 0xA01018);
                    cbox(vc, entry, m, light, s2 * 3.5f - 0.4f, -11.4f, -1.0f, 0.8f, 1.1f, 0.8f, 0x800C12);
                }
            }
            case 4 -> {   // top hat: brim, tall crown, red band
                cbox(vc, entry, m, light, -6, -8.8f, -6, 12, 0.8f, 12, 0x16161A);
                cbox(vc, entry, m, light, -3.8f, -15, -3.8f, 7.6f, 6.4f, 7.6f, 0x1C1C22);
                cbox(vc, entry, m, light, -3.9f, -10.2f, -3.9f, 7.8f, 1.2f, 7.8f, 0x7A2A30);
            }
            case 5 -> {   // wizard hat: a stepped cone, gold stars, a little droop at the tip
                int pp = 0x33263F;
                cbox(vc, entry, m, light, -6, -8.8f, -6, 12, 0.8f, 12, pp);
                float[][] st = { { 4.4f, 2.5f }, { 3.4f, 2.5f }, { 2.4f, 2.5f }, { 1.5f, 2.2f }, { 0.8f, 2 } };
                float y = -8.8f;
                for (float[] s3 : st) { y -= s3[1]; cbox(vc, entry, m, light, -s3[0], y, -s3[0], s3[0] * 2, s3[1], s3[0] * 2, pp); }
                cbox(vc, entry, m, light, 0.3f, y - 1.2f, -0.5f, 1.6f, 1.2f, 1, pp);
                cbox(vc, entry, m, 0xF000F0, -2.2f, -11.5f, -4.5f, 1, 1, 0.3f, 0xC6A86A); cbox(vc, entry, m, 0xF000F0, 1.2f, -14.2f, -3.5f, 0.8f, 0.8f, 0.3f, 0xC6A86A);
            }
            case 6 -> {   // cat ears, pink inside, twitching now and then
                float tw = ((int) (age / 41) % 5 == 0) ? (float) Math.sin(age * 1.5f) * 0.6f : 0;
                for (int s2 = -1; s2 <= 1; s2 += 2) {
                    float x = s2 * 2.6f;
                    cbox(vc, entry, m, light, x - 1.5f, -9.6f + (s2 > 0 ? tw : 0), -1, 3, 1.6f, 1.2f, 0x1A1A1E);
                    cbox(vc, entry, m, light, x - 1.0f, -11.0f + (s2 > 0 ? tw : 0), -1, 2, 1.4f, 1.2f, 0x1A1A1E);
                    cbox(vc, entry, m, light, x - 0.4f, -12.0f + (s2 > 0 ? tw : 0), -1, 0.8f, 1, 1.2f, 0x1A1A1E);
                    cbox(vc, entry, m, light, x - 0.8f, -10.6f + (s2 > 0 ? tw : 0), -1.2f, 1.6f, 1.6f, 0.3f, 0xA1707C);
                }
            }
            case 7 -> {   // viking helmet: a steel dome and two ivory horns
                cbox(vc, entry, m, light, -4.65f, -9.4f, -4.65f, 9.3f, 2.25f, 9.3f, 0x9A9AA4);
                cbox(vc, entry, m, light, -3.6f, -10.5f, -3.6f, 7.2f, 1.3f, 7.2f, 0xA8A8B2);
                cbox(vc, entry, m, light, -0.5f, -10.7f, -4.95f, 1, 2.7f, 0.6f, 0x7A7A84);
                for (int s2 = -1; s2 <= 1; s2 += 2) {
                    cbox(vc, entry, m, light, s2 * 4.4f - (s2 > 0 ? 0 : 1.8f), -9, -0.8f, 1.8f, 1.6f, 1.6f, 0xF2E8D0);
                    cbox(vc, entry, m, light, s2 * 5.9f - (s2 > 0 ? 0 : 1.4f), -10.5f, -0.65f, 1.4f, 1.8f, 1.3f, 0xE8DCC0);
                    cbox(vc, entry, m, light, s2 * 6.7f - (s2 > 0 ? 0 : 1.1f), -12.1f, -0.5f, 1.1f, 1.9f, 1, 0xD8CCB0);
                }
            }
            case 8 -> {   // headphones: a band over the top, big cups on the ears with a red ring
                cbox(vc, entry, m, light, -4.4f, -9.0f, -1, 8.8f, 0.9f, 2, 0x18181C);
                for (int s2 = -1; s2 <= 1; s2 += 2) {
                    cbox(vc, entry, m, light, s2 > 0 ? 4.0f : -4.9f, -9.0f, -0.6f, 0.9f, 3.4f, 1.2f, 0x18181C);
                    cbox(vc, entry, m, light, s2 > 0 ? 4.0f : -5.6f, -5.8f, -2, 1.6f, 4, 4, 0x222228);
                    cbox(vc, entry, m, 0xF000F0, s2 > 0 ? 5.5f : -5.8f, -5.2f, -1.4f, 0.3f, 2.8f, 2.8f, 0x9C3B43);
                }
            }
            case 9 -> {   // santa hat: white fur brim, a red cone flopping to the back, a white pompom
                cbox(vc, entry, m, light, -4.7f, -9.4f, -4.7f, 9.4f, 1.8f, 9.4f, 0xF4F4F6);
                float[][] st = { { 4.2f, 2f, 0 }, { 3.3f, 1.8f, 0.6f }, { 2.4f, 1.6f, 1.4f }, { 1.5f, 1.4f, 2.4f } };
                float y = -9.4f;
                for (float[] s3 : st) { y -= s3[1]; cbox(vc, entry, m, light, -s3[0], y, -s3[0] + s3[2], s3[0] * 2, s3[1], s3[0] * 2, 0x8E2F36); }
                cbox(vc, entry, m, light, -1, y - 0.6f, 3.6f, 2, 2, 2, 0xFFFFFF);
            }
            case 11 -> drawModel(vc, entry, m, light, ModelData.TRAPPER_HAT, 0, 0);   // built in Blender: scripts/models/trapper_hat.py
            case 13 -> drawModel(vc, entry, m, light, ModelData.KABUTO, 0, 0);    // 13-18 built in Blender: scripts/models/<name>.py
            case 14 -> drawModel(vc, entry, m, light, ModelData.TRICORN, 0, 0);
            case 15 -> drawModel(vc, entry, m, light, ModelData.COWBOY, 0, 0);
            case 16 -> drawModel(vc, entry, m, light, ModelData.BEANIE, 0, 0);
            case 17 -> drawModel(vc, entry, m, light, ModelData.ANTLERS, 0, 0);
            case 18 -> drawModel(vc, entry, m, light, ModelData.LAUREL, 0, 0);
            case 12 -> drawModel(vc, entry, m, light, ModelData.SPIDER_CROWN, 1, (float) Math.sin(age * 0.09f) * 0.12f);   // legs flex a little
            case 10 -> {   // ninja headband: a red band with two tails at the back that sway
                cbox(vc, entry, m, light, -4.3f, -6.6f, -4.3f, 8.6f, 1.5f, 8.6f, 0x7A2A30);
                cbox(vc, entry, m, light, -1.2f, -6.4f, -4.5f, 2.4f, 1.1f, 0.3f, 0xC8CCD4);
                for (int s2 = -1; s2 <= 1; s2 += 2) {
                    float sw = (float) Math.sin(age * 0.18f + s2) * 0.8f;
                    cbox(vc, entry, m, light, s2 * 0.9f - 0.5f + sw * 0.3f, -6.2f, 4.3f, 1, 1, 2.2f, 0x7A2A30);
                    cbox(vc, entry, m, light, s2 * 1.4f - 0.5f + sw, -5.6f, 6.4f, 1, 1, 2.4f, 0x5E1F25);
                }
            }
            default -> { }
        }
    }

    // ------------------------------------------------------------------ wings: feathered (or membrane) fans on the back, flapping
    private static final String[] BASE_WINGS = { "None", "Angel", "Demon", "Phoenix", "Dragon", "Void", "Ice", "Butterfly", "Rainbow", "Gold" };
    // base colour, tip colour, style (0 feathers, 1 membrane, 2 butterfly, 3 blade, 4 bone), glows (1) or not
    // sleek, muted colours (no neon), lit by the world instead of glowing full-bright
    private static final int[][] BASE_LOOK = { {}, { 0xEDEFF3, 0xB9C4D0, 0, 0 }, { 0x241014, 0x7A2A30, 1, 0 }, { 0x5E2410, 0xC78A3E, 0, 0 },
        { 0x16281C, 0x4F7A5A, 1, 0 }, { 0x15111F, 0x5A4A78, 0, 0 }, { 0x8FA8BB, 0xE8EEF3, 0, 0 }, { 0x2E4A6E, 0xB98AA0, 2, 0 }, { 0xFF3040, 0x3CA8FF, 0, 0 }, { 0x6E5A2E, 0xC6A86A, 0, 0 } };
    // Colourways added to every style: { name, base, tip, glows }
    private static final Object[][] WING_WAYS = {
        { "Crimson", 0x3A1216, 0x9C3B43, 0 }, { "Ocean", 0x14263A, 0x557591, 0 }, { "Emerald", 0x15301F, 0x567F66, 0 }, { "Royal", 0x251B33, 0x776491, 0 },
        { "Sunset", 0x3E2116, 0xA8653F, 0 }, { "Toxic", 0x2A2E17, 0x7F8A4E, 0 }, { "Rose", 0x3A1F26, 0xA1707C, 0 }, { "Shadow", 0x0E0E10, 0x4A4A50, 0 },
        { "Snow", 0xCDD6DE, 0xF2F5F7, 0 }, { "Lava", 0x2A0F08, 0x8E3A1C, 0 }, { "Galaxy", 0x15172E, 0x5B6A9E, 0 }, { "Mint", 0x17312B, 0x6E9F92, 0 } };
    private static final String[] STYLE_NAMES = { "Feather", "Bat", "Butterfly", "Blade", "Bone" };
    static final String[] WINGS;
    private static final int[][] WING_LOOK;
    static {
        java.util.List<String> names = new java.util.ArrayList<>(java.util.Arrays.asList(BASE_WINGS));
        java.util.List<int[]> looks = new java.util.ArrayList<>(java.util.Arrays.asList(BASE_LOOK));
        for (int style : new int[] { 0, 1, 3, 4, 2 }) for (Object[] w : WING_WAYS) {
            if (style == 2 && "Shadow".equals(w[0])) continue;   // dark butterflies look like moths
            names.add(w[0] + " " + STYLE_NAMES[style]);
            looks.add(new int[] { (Integer) w[1], (Integer) w[2], style, style == 4 ? 0 : (Integer) w[3] });
        }
        WINGS = names.toArray(new String[0]);
        WING_LOOK = looks.toArray(new int[0][]);
    }
    static int[] wingSwatch(int i) { return i == 0 ? new int[] { 0x2A2C32 } : i == 8 ? new int[] { 0xFF3040, 0xFFD23C, 0x5CFF4A, 0x3CA8FF, 0xB45CFF } : new int[] { WING_LOOK[i][0], WING_LOOK[i][1] }; }
    static boolean wingGlows(int i) { return i > 0 && i < WING_LOOK.length && WING_LOOK[i][3] == 1; }

    // A box from corner o along edges e1, e2, e3 (model pixels): lets feathers point any way. Kept right-handed so faces cull right.
    /** A generated box model (ModelData, from scripts/models): rows of corner, three edges, colour, group, glow.
     *  Parts in animGroup move up/down by lift pixels (a cheap flex); glow parts are full-bright. */
    static void drawModel(Object vc, Object entry, Object m, int light, float[][] parts, int animGroup, float lift) throws Exception {
        for (float[] r : parts) {
            float dy = animGroup != 0 && (int) r[13] == animGroup ? lift : 0;
            obox(vc, entry, m, r[14] != 0 ? 0xF000F0 : light, new float[] { r[0], r[1] + dy, r[2] }, new float[] { r[3], r[4], r[5] },
                 new float[] { r[6], r[7], r[8] }, new float[] { r[9], r[10], r[11] }, (int) r[12]);
        }
    }
    private static void obox(Object vc, Object entry, Object m, int light, float[] o, float[] e1, float[] e2, float[] e3, int rgb) throws Exception {
        float det = e1[0] * (e2[1] * e3[2] - e2[2] * e3[1]) - e1[1] * (e2[0] * e3[2] - e2[2] * e3[0]) + e1[2] * (e2[0] * e3[1] - e2[1] * e3[0]);
        if (det < 0) { o = new float[] { o[0] + e3[0], o[1] + e3[1], o[2] + e3[2] }; e3 = new float[] { -e3[0], -e3[1], -e3[2] }; }
        float[][] p = new float[8][];
        for (int n = 0; n < 8; n++) {
            int i = n & 1, j = (n >> 1) & 1, k = (n >> 2) & 1;
            p[n] = new float[] { (o[0] + i * e1[0] + j * e2[0] + k * e3[0]) / 16, (o[1] + i * e1[1] + j * e2[1] + k * e3[1]) / 16, (o[2] + i * e1[2] + j * e2[2] + k * e3[2]) / 16 };
        }
        float[] n1 = unit(e1), n2 = unit(e2), n3 = unit(e3);
        int top = 0xFF000000 | lighten(rgb, 0.15f), side = 0xFF000000 | rgb, low = 0xFF000000 | shade(rgb, 0.72f);
        oface(vc, entry, m, light, p[0], p[1], p[3], p[2], side, -n3[0], -n3[1], -n3[2]);
        oface(vc, entry, m, light, p[5], p[4], p[6], p[7], side, n3[0], n3[1], n3[2]);
        oface(vc, entry, m, light, p[4], p[0], p[2], p[6], low, -n1[0], -n1[1], -n1[2]);
        oface(vc, entry, m, light, p[1], p[5], p[7], p[3], low, n1[0], n1[1], n1[2]);
        oface(vc, entry, m, light, p[4], p[5], p[1], p[0], top, -n2[0], -n2[1], -n2[2]);
        oface(vc, entry, m, light, p[2], p[3], p[7], p[6], low, n2[0], n2[1], n2[2]);
    }
    private static void oface(Object vc, Object entry, Object m, int light, float[] a, float[] b, float[] c, float[] d, int col, float nx, float ny, float nz) throws Exception {
        cface(vc, entry, m, light, a[0], a[1], a[2], b[0], b[1], b[2], c[0], c[1], c[2], d[0], d[1], d[2], col, nx, ny, nz);
    }
    private static float[] unit(float[] v) { float l = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); return l == 0 ? v : new float[] { v[0] / l, v[1] / l, v[2] / l }; }
    private static float[] mix(float[] a, float ka, float[] b, float kb) { return new float[] { a[0] * ka + b[0] * kb, a[1] * ka + b[1] * kb, a[2] * ka + b[2] * kb }; }
    private static int lerpRgb(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t), g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t), bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return (r << 16) | (g << 8) | bl;
    }

    // Body space (pixels, y down, origin at the neck, back at z = +2). Each wing: an arm bone from the shoulder blade
    // swept back and up, and a fan of feathers hanging from it, short near the body and long at the tip.
    private static void drawWings(Object entry, Object vc, int light, int kind, float age, boolean sneak, float amp, int sizePct, int dy, int dz, boolean glide) throws Exception {
        int[] look = WING_LOOK[kind];
        Object m = copy(posMatrix.invoke(entry));
        if (sneak) call(m, "translate", 0f, 0.2f, 0.12f);
        // your adjustments: up/down and out from the back (pixels), then the size around the shoulder blades
        float sc = Math.max(40, Math.min(180, sizePct)) / 100f;
        call(m, "translate", 0f, (2.2f - dy) / 16f, (2.3f + dz) / 16f);
        call(m, "scale", sc, sc, sc);
        call(m, "translate", 0f, -2.2f / 16f, -2.3f / 16f);
        int li = look[3] == 1 ? 0xF000F0 : light;
        // A steady beat: the phase must only ever depend on age (a speed that changes with walking made the phase
        // jump every frame you moved). Moving makes the beat bigger, not faster.
        final float speed = 0.14f;
        float flap = (float) Math.sin(age * speed) * (0.8f + Math.min(1, amp) * 0.5f);
        float yaw = sneak ? 1.15f : 0.42f + flap * 0.18f, lift = sneak ? 0.05f : 0.28f + flap * 0.32f;
        if (glide) { float beat = (float) Math.sin(age * 0.32f); yaw = 0.42f + beat * 0.22f; lift = 0.3f + beat * 0.55f; }   // flying: big powerful wing beats, as if the wings carry you
        boolean bone = look[2] == 4, membrane = look[2] == 1 || bone, fly = look[2] == 2, blade = look[2] == 3;
        for (int s = -1; s <= 1; s += 2) {
            float[] up = { 0, -1, 0 }, down = { 0, 1, 0 };
            float[] out1 = { s * (float) Math.cos(yaw), 0, (float) Math.sin(yaw) };
            float[] back = { -s * (float) Math.sin(yaw), 0, (float) Math.cos(yaw) };
            float[] out = mix(out1, (float) Math.cos(lift), up, (float) Math.sin(lift));
            float[] dn = mix(down, (float) Math.cos(lift), out1, (float) Math.sin(lift));
            float[] root = { s * 1.2f, 2.2f, 2.3f };
            float L = fly ? 9 : 13, th = 0.55f;
            if (!fly) {   // the arm bone, a touch thicker at the shoulder
                int armCol = bone ? 0xF2EEE4 : membrane ? shade(look[0], 0.6f) : lighten(look[0], 0.1f);
                obox(vc, entry, m, li, root, mix(out, L * 0.55f, dn, 0), mix(dn, 1.6f, out, 0), mix(back, 1.1f, out, 0), armCol);
                float[] elbow = mix(root, 1, out, L * 0.55f);
                float[] out2 = unit(mix(out, 1, up, -0.25f));
                obox(vc, entry, m, li, elbow, mix(out2, L * 0.48f, dn, 0), mix(dn, 1.2f, out, 0), mix(back, 0.9f, out, 0), armCol);
            }
            int n = fly ? 4 : membrane ? 5 : blade ? 6 : 9;
            for (int k = 0; k < n; k++) {
                float f = k / (float) (n - 1);
                float a = fly ? -0.9f + f * 1.9f : 0.12f + f * 1.25f;          // hanging down near the body, pointing out at the tip
                float len = fly ? (k < 2 ? 11 - k * 2 : 7 + (k - 2) * 2) : membrane ? 9 + f * 8 : blade ? 10 + f * 12 : 8 + f * 9;
                float wid = fly ? 6.5f : membrane ? 4.6f + f * 1.5f : blade ? 1.3f : 2.4f;
                float ripple = (float) Math.sin(age * speed * 2 + k * 0.6f) * 0.05f;
                float[] dir = unit(mix(dn, (float) Math.cos(a + ripple), out, (float) Math.sin(a + ripple)));
                float[] perp = unit(mix(out, (float) Math.cos(a), dn, -(float) Math.sin(a)));
                float[] at = mix(root, 1, out, fly ? 0.5f : L * (0.08f + f * 0.9f));
                int rgb = kind == 8 ? java.awt.Color.HSBtoRGB((f * 0.8f + age * 0.01f) % 1, 0.45f, 0.85f) & 0xFFFFFF : lerpRgb(look[0], look[1], f);
                if (!membrane && !blade && k % 2 == 1) rgb = shade(rgb, 0.9f);   // alternate feathers a touch darker so they read apart
                if (fly) {
                    float[] o = mix(at, 1, perp, -wid / 2);
                    obox(vc, entry, m, li, o, mix(dir, len, perp, 0), mix(perp, wid, dir, 0), mix(back, th, dir, 0), rgb);
                    obox(vc, entry, m, li, mix(o, 1, back, -0.3f), mix(dir, len * 0.55f, perp, 0), mix(perp, wid * 0.45f, dir, 0), mix(back, 0.3f, dir, 0), look[1]);   // a bright spot on each lobe, clearly in front
                    continue;
                }
                // Each feather sits a clear step behind the last, so overlapping feathers never share a depth (that flickered).
                float step = k * (th + 0.12f);
                obox(vc, entry, m, li, mix(at, 1, back, step), mix(dir, len, perp, 0), mix(perp, wid, dir, 0), mix(back, th, dir, 0), rgb);
                if (blade) { }   // blades: sharp and bare, no coverts
                else if (bone) {   // bone wings: thick white bones over a dark membrane
                    obox(vc, entry, m, li, mix(at, 1, back, step - 0.35f), mix(dir, len + 1.6f, perp, 0), mix(perp, 1.3f, dir, 0), mix(back, th + 0.8f, dir, 0), 0xF2EEE4);
                }
                else if (membrane) {   // a dark finger bone along the leading edge of each panel
                    obox(vc, entry, m, li, mix(at, 1, back, step - 0.3f), mix(dir, len + 1.2f, perp, 0), mix(perp, 0.8f, dir, 0), mix(back, th + 0.6f, dir, 0), shade(look[0], 0.5f));
                } else {          // feathers: a dark shaft, a two-tone tip, and three rows of coverts layered in front
                    float[] mid = mix(at, 1, perp, wid * 0.5f - 0.14f);
                    obox(vc, entry, m, li, mix(mid, 1, back, step - 0.06f), mix(dir, len * 0.94f, perp, 0), mix(perp, 0.28f, dir, 0), mix(back, 0.06f, dir, 0), shade(rgb, 0.62f));   // shaft
                    obox(vc, entry, m, li, mix(mix(at, 1, dir, len * 0.7f), 1, back, step - 0.03f), mix(dir, len * 0.3f, perp, 0), mix(perp, wid, dir, 0), mix(back, 0.04f, dir, 0), lerpRgb(rgb, look[1], 0.55f));   // tip
                    obox(vc, entry, m, li, mix(at, 1, back, -0.8f - k * 0.1f), mix(dir, len * 0.55f, perp, 0), mix(perp, wid * 1.05f, dir, 0), mix(back, th, dir, 0), lighten(rgb, 0.1f));   // greater coverts
                    obox(vc, entry, m, li, mix(at, 1, back, -1.5f - k * 0.1f), mix(dir, len * 0.32f, perp, 0), mix(perp, wid * 1.0f, dir, 0), mix(back, th, dir, 0), lighten(rgb, 0.18f));   // median coverts
                    obox(vc, entry, m, li, mix(at, 1, back, -2.2f - k * 0.1f), mix(dir, len * 0.15f, perp, 0), mix(perp, wid * 0.95f, dir, 0), mix(back, th, dir, 0), lighten(rgb, 0.26f));   // marginal coverts
                }
            }
        }
    }

    private static Method stackItem;
    private static final boolean ELYTRA_TEST = Boolean.getBoolean("orbit.wings.elytraTest");   // test only: everyone "wears" an elytra, gliding every other 4 s
    static boolean wearsElytra(Object state) {
        if (ELYTRA_TEST) return true;
        try {
            Object st = Refl.field(state, "field_53418").get(state);   // equippedChestStack
            if (st == null) return false;
            if (stackItem == null) stackItem = Refl.method(st, "method_7909");
            return String.valueOf(stackItem.invoke(st)).contains("elytra");
        } catch (Throwable t) { return false; }
    }
    private static int wingsOf(Object state) {
        try {
            Object skin = body.invoke(fSkin.get(state));
            Object tex = skin == null ? null : texturePath.invoke(skin);
            UUID who = whoOf(state, tex);
            int[] wear = who == null ? null : who.equals(self()) ? myCos() : cos.get(who);
            return wear != null && wear.length > 5 ? Math.min(wear[5], WINGS.length - 1) : 0;
        } catch (Throwable t) { return 0; }
    }
    /** ElytraFeatureRenderer.render, on entry: true = skip the elytra, this player's Orbit wings are drawn instead. */
    public static boolean hideElytra(Object state) {
        if (failed || !ready || state == null || !playerState.isInstance(state) || !Hud.b("cos", "elytraWings", true)) return false;
        if (!wearsElytra(state) || wingsOf(state) <= 0) return false;
        try {   // only when this player's wings actually drew a moment ago: never leave an empty back (the old bug)
            Object skin = body.invoke(fSkin.get(state));
            UUID who = whoOf(state, skin == null ? null : texturePath.invoke(skin));
            Long at = who == null ? null : wingsSeen.get(who);
            return at != null && System.currentTimeMillis() - at < 400;
        } catch (Throwable t) { return false; }
    }
    private static final Map<UUID, Long> wingsSeen = new java.util.concurrent.ConcurrentHashMap<>();

    // ------------------------------------------------------------------ backpacks (Wardrobe > Back): on the back, body space
    static final String[] BACKS = { "None", "PvP pack", "Trapper pack", "Totem pack", "Jetpack", "Crystal pack" };
    static final int[][] BACK_SWATCH = { { 0x2A2C32 }, { 0x1C1C21, 0xD01828, 0x4DE3E3 }, { 0x3B1F5C, 0x5DAE48 }, { 0xE0B33A, 0x3FBF5A }, { 0xB8BEC8, 0xFF7A1A }, { 0x3B1F5C, 0xFF6BD6 } };
    private static void drawBack(Object entry, Object vc, int light, int kind, float age, boolean sneak) throws Exception {
        Object m = copy(posMatrix.invoke(entry));
        if (sneak) { call(m, "translate", 0f, 0.2f, 0f); call(m, "rotateX", 0.5f); }
        int body, flap, strap;
        switch (kind) {
            case 1 -> { body = 0x1C1C21; flap = 0xD01828; strap = 0xD01828; }
            case 2 -> { body = 0x3B1F5C; flap = 0x5DAE48; strap = 0x2C1647; }
            case 3 -> { body = 0xC8962A; flap = 0xE0B33A; strap = 0x7A5418; }
            case 4 -> { body = 0x9AA0AA; flap = 0x6E737C; strap = 0x3A3D44; }
            default -> { body = 0x2C1647; flap = 0x7A3CC8; strap = 0x1C1C21; }
        }
        // straps over the shoulders (they show from the front)
        for (int s = -1; s <= 1; s += 2) {
            cbox(vc, entry, m, light, s * 2.2f - 0.6f, -0.15f, -2.25f, 1.2f, 0.4f, 4.5f, strap);
            cbox(vc, entry, m, light, s * 2.2f - 0.6f, 0, -2.25f, 1.2f, 7, 0.35f, strap);
        }
        if (kind == 4) {   // jetpack: two tanks, nozzles, flickering flames
            for (int s = -1; s <= 1; s += 2) {
                cbox(vc, entry, m, light, s * 2.1f - 1.6f, 0.5f, 2.1f, 3.2f, 9, 3.2f, body);
                cbox(vc, entry, m, light, s * 2.1f - 1.7f, 2.5f, 2.0f, 3.4f, 1, 3.4f, 0xD01828);
                cbox(vc, entry, m, light, s * 2.1f - 1.0f, 9.5f, 2.7f, 2, 1.2f, 2, 0x3A3D44);
                float fl = 2.2f + (float) Math.sin(age * 2.3f + s) * 0.9f;
                cbox(vc, entry, m, 0xF000F0, s * 2.1f - 0.8f, 10.7f, 2.9f, 1.6f, fl, 1.6f, 0xFF7A1A);
                cbox(vc, entry, m, 0xF000F0, s * 2.1f - 0.45f, 10.7f, 3.25f, 0.9f, fl * 0.6f, 0.9f, 0xFFE24A);
            }
            cbox(vc, entry, m, light, -1.2f, 1.5f, 2.05f, 2.4f, 6, 1.5f, flap);
            return;
        }
        cbox(vc, entry, m, light, -3.5f, 1, 2.05f, 7, 9, 3.2f, body);                 // the bag
        cbox(vc, entry, m, light, -3.7f, 0.6f, 2.0f, 7.4f, 3, 3.5f, flap);            // the flap
        cbox(vc, entry, m, light, -2.4f, 5.5f, 5.2f, 4.8f, 3.6f, 1.1f, Ui.darker(body));   // front pocket
        cbox(vc, entry, m, light, -0.5f, 3.4f, 5.45f, 1, 0.8f, 0.3f, 0xE8E8EE);       // buckle
        switch (kind) {
            case 1 -> {   // a diamond sword strapped across the back
                obox(vc, entry, m, light, new float[] { 4.5f, -2.5f, 5.3f }, new float[] { -7.5f, 11, 0 }, new float[] { 1.1f, 0.75f, 0 }, new float[] { 0, 0, 0.6f }, 0x4DE3E3);
                obox(vc, entry, m, light, new float[] { 4.2f, 8.2f, 5.1f }, new float[] { -3.6f, -2.4f, 0 }, new float[] { 0.7f, -1.0f, 0 }, new float[] { 0, 0, 1.0f }, 0x2A6E73);
                obox(vc, entry, m, light, new float[] { -3.1f, 8.6f, 5.2f }, new float[] { -1.4f, 2.0f, 0 }, new float[] { 0.8f, 0.55f, 0 }, new float[] { 0, 0, 0.8f }, 0x6B4423);
            }
            case 2 -> {   // trapper: a cobweb patch and a lava bucket on the side
                cbox(vc, entry, m, light, -0.25f, 5.8f, 6.3f, 0.5f, 3, 0.2f, 0xF4F4F6);
                cbox(vc, entry, m, light, -1.5f, 7.05f, 6.3f, 3, 0.5f, 0.2f, 0xF4F4F6);
                cbox(vc, entry, m, light, 3.5f, 4.5f, 2.6f, 1.6f, 2.6f, 2.2f, 0xB8BEC8);
                cbox(vc, entry, m, 0xF000F0, 3.6f, 4.3f, 2.8f, 1.4f, 0.5f, 1.8f, 0xFF6A10);
            }
            case 3 -> {   // a totem hanging from the bag, swinging
                Object t = copy(m);
                call(t, "translate", 0f, 9.5f / 16f, 5.4f / 16f);
                call(t, "rotateZ", (float) Math.sin(age * 0.15f) * 0.25f);
                cbox(vc, entry, t, light, -0.2f, 0, -0.2f, 0.4f, 1.6f, 0.4f, 0x7A5418);
                cbox(vc, entry, t, light, -1.3f, 1.6f, -0.5f, 2.6f, 3.2f, 1, 0xE8C34A);
                cbox(vc, entry, t, light, -1.1f, 1.8f, -0.6f, 2.2f, 1.2f, 0.2f, 0x3FBF5A);
                cbox(vc, entry, t, 0xF000F0, -0.8f, 2.1f, -0.7f, 0.5f, 0.5f, 0.15f, 0x3CFF6A);
                cbox(vc, entry, t, 0xF000F0, 0.3f, 2.1f, -0.7f, 0.5f, 0.5f, 0.15f, 0x3CFF6A);
            }
            case 5 -> {   // an end crystal spinning above the bag
                Object c = copy(m);
                call(c, "translate", 0f, (-2.6f + (float) Math.sin(age * 0.1f) * 0.5f) / 16f, 3.6f / 16f);
                call(c, "rotateY", age * 0.08f);
                call(c, "rotateX", 0.6f);
                call(c, "rotateZ", 0.6f);
                cbox(vc, entry, c, 0xF000F0, -1.4f, -1.4f, -1.4f, 2.8f, 2.8f, 2.8f, 0xFF6BD6);
                cbox(vc, entry, c, 0xF000F0, -0.8f, -0.8f, -0.8f, 1.6f, 1.6f, 1.6f, 0xFFE0F6);
            }
            default -> { }
        }
    }

    // ------------------------------------------------------------------ mini wolves: they trot after their owner
    // Each owner's wolf has a position in the world that eases toward a spot behind and to the side of them, so it
    // lags, catches up when they sprint, and jumps to them if they teleport. Drawn in the owner's model space.
    private static final Map<UUID, double[]> follows = new ConcurrentHashMap<>();
    // per pet: 0-2 x y z, 3 nanos, 4 walk phase, 5 facing, 6 speed, 7-8 spot (model lx, lz), 9 next spot time (s),
    // 10-11 owner's last x z, 12 owner speed, 13 seconds idle at its spot (sits after a while), 14 side (+1 / -1)
    private static Class<?> followCls; private static java.lang.reflect.Field fFx, fFy, fFz, fFyaw;
    private static float[] follow(UUID who, Object state) throws Exception {
        if (state == Wardrobe.shownState) return new float[] { 1.05f, 1.501f, -0.1f, 0, 0, 0, 0, 0 };   // the preview: at your side, looking where you look
        Class<?> c = state.getClass();
        if (c != followCls) {   // was four Class.getField searches per pet per frame
            fFx = c.getField("field_53325"); fFy = c.getField("field_53326"); fFz = c.getField("field_53327"); fFyaw = c.getField("field_53446"); followCls = c;   // last: a failed lookup is retried
        }
        double px = fFx.getDouble(state), py = fFy.getDouble(state), pz = fFz.getDouble(state);
        double b = Math.toRadians(fFyaw.getFloat(state)), cb = Math.cos(b), sb = Math.sin(b);
        long now = System.nanoTime();
        double sec = now / 1e9;
        double[] f = follows.get(who);
        if (f == null || Math.hypot(px - f[0], pz - f[2]) > 14 || Math.abs(py - f[1]) > 6) {
            f = new double[] { px + 0.9 * cb, py, pz + 0.9 * sb, now, 0, Double.NaN, 0, 0.9, 0.3, 0, px, pz, 0, 0, 1 };
            follows.put(who, f);
        }
        double dt = Math.min(0.1, Math.max(0, (now - f[3]) / 1e9));
        f[3] = now;
        // how fast the owner moves (smoothed)
        double os = dt > 0 ? Math.hypot(px - f[10], pz - f[11]) / dt : 0;
        f[10] = px; f[11] = pz;
        f[12] += (Math.min(os, 12) - f[12]) * (1 - Math.exp(-dt * 6));
        boolean ownerMoving = f[12] > 1.0;
        // where it wants to be, in the owner's model space (blocks): beside them when they walk (sometimes ahead),
        // anywhere around them when they stand, picked anew every few seconds
        if (sec > f[9]) {
            double r = Math.random();
            if (ownerMoving) {
                if (r < 0.3) f[14] = -f[14];
                if (r > 0.8) { f[7] = f[14] * 0.5; f[8] = -1.1; f[9] = sec + 1.8 + Math.random(); }   // runs on ahead for a bit
                else { f[7] = f[14] * (0.85 + Math.random() * 0.3); f[8] = -0.1 + Math.random() * 0.5; f[9] = sec + 3 + Math.random() * 3; }
            } else {
                double ang = (Math.random() * 2 - 1) * 2.6, rad = 1.0 + Math.random() * 0.9;   // any side, mostly in view
                f[7] = Math.sin(ang) * rad; f[8] = -Math.cos(ang) * rad; f[9] = sec + 3.5 + Math.random() * 3;
            }
        }
        if (ownerMoving && f[8] > 0.8) f[9] = 0;   // was wandering behind: pick a spot beside them now
        double tx = px + f[7] * cb + f[8] * sb, tz = pz + f[7] * sb - f[8] * cb;
        double ox = f[0], oz = f[2], dist = Math.hypot(tx - f[0], tz - f[2]);
        double k = 1 - Math.exp(-dt * (ownerMoving ? 4.0 : 2.4)), ky = 1 - Math.exp(-dt * 9);
        if (dist > 0.12) { f[0] += (tx - f[0]) * k; f[2] += (tz - f[2]) * k; }
        f[1] += (py - f[1]) * ky;
        double vx = dt > 0 ? (f[0] - ox) / dt : 0, vz = dt > 0 ? (f[2] - oz) / dt : 0, speed = Math.hypot(vx, vz);
        f[6] += (speed - f[6]) * (1 - Math.exp(-dt * 8));
        f[4] += f[6] * dt * 6.5;
        f[13] = f[6] < 0.25 && !ownerMoving ? f[13] + dt : 0;
        double dx = f[0] - px, dz = f[2] - pz;
        float lx = (float) ((dx * cb + dz * sb) / 0.9375), lz = (float) ((dx * sb - dz * cb) / 0.9375), ly = (float) (1.501 - (f[1] - py) / 0.9375);
        double dlx, dlz;   // facing: where it trots, or up at its owner
        if (f[6] > 0.45) { dlx = vx * cb + vz * sb; dlz = vx * sb - vz * cb; } else { dlx = -lx; dlz = -lz; }
        double want = Math.atan2(-dlx, -dlz);
        if (Double.isNaN(f[5])) f[5] = want;
        double turn = Math.atan2(Math.sin(want - f[5]), Math.cos(want - f[5]));
        f[5] += turn * (1 - Math.exp(-dt * 7));
        float sit = (float) Math.max(0, Math.min(1, (f[13] - 2.5) * 2));   // sits after 2.5 s still beside you
        return new float[] { lx, ly, lz, (float) f[5], (float) f[4], (float) Math.min(1, f[6] / 3.5), sit, (float) f[13] };
    }

    // theme 0 PvP: black fur, red collar and eyes. theme 1 Trapper: purple fur with lime stripes, lime collar and eyes.
    private static final int[][] WOLF_LOOK = { { 0x24242A, 0x34343C, 0x46464F, 0xD01828, 0xFF3048, 0xE8E8EE }, { 0x45266A, 0x34195A, 0x6FC856, 0x5DAE48, 0x8CFF5A, 0xF0E070 },
            { 0xBFE6FF, 0x9FD2FF, 0xE8F7FF, 0x5AB8FF, 0x7FF0FF, 0xFFFFFF } };   // 2 spirit: icy see-through blue, drawn full-bright
    // A puppy: big round head, short body and legs, big shiny eyes, pink cheeks, tongue out when it runs, little hops,
    // sits when it has been still a moment and sends up a heart now and then.
    private static void drawWolf(Object entry, Object vc, int light, int theme, float[] w, float age) throws Exception {
        int[] L = WOLF_LOOK[theme];
        int fur = L[0], mane = L[1], accent = L[2], collar = L[3], eye = L[4], tag = L[5];
        Object m = copy(posMatrix.invoke(entry));
        call(m, "translate", w[0], w[1], w[2]);
        call(m, "rotateY", w[3]);
        call(m, "scale", 0.5f, 0.5f, 0.5f);
        float sit = w[6], walk = w[5] * (1 - sit);
        boolean moving = walk > 0.08f;
        float swing = (float) Math.sin(w[4]) * 0.75f * walk;
        float hop = moving ? (float) Math.abs(Math.sin(w[4])) * 1.0f
                : (sit < 0.5f && (int) (age / 50) % 3 == 0) ? (float) Math.max(0, Math.sin((age % 50) / 50f * Math.PI * 4)) * 2.2f : 0;   // a happy hop now and then
        float y0 = -hop;
        // legs (shorter, chunky); sitting folds the back ones under
        float[][] legs = { { -2.4f, -2.8f, 1 }, { 0.4f, -2.8f, -1 }, { -2.4f, 2.0f, -1 }, { 0.4f, 2.0f, 1 } };
        for (int i = 0; i < 4; i++) {
            float[] lg = legs[i];
            float a = swing * lg[2];
            boolean back = i >= 2;
            float len = back ? 6 - sit * 3.5f : 6;
            obox(vc, entry, m, light, new float[] { lg[0], -6 + y0 + (back ? sit * 2.5f : 0), lg[1] }, new float[] { 2, 0, 0 },
                    new float[] { 0, len * (float) Math.cos(a), -len * (float) Math.sin(a) }, new float[] { 0, 0, 2 }, fur);
            cbox(vc, entry, m, light, lg[0] - 0.05f, -0.9f + y0 * (back ? 0 : 1) + (back ? 0 : 0), lg[1] - 0.25f, 2.1f, 0.9f, 2.4f, accent);   // paws
        }
        // body: short and round, tipped up when sitting
        Object bd = copy(m);
        call(bd, "translate", 0f, (-8 + y0) / 16f, 2f / 16f);
        call(bd, "rotateX", -0.45f * sit);
        call(bd, "translate", 0f, 0f, -2f / 16f);
        cbox(vc, entry, bd, light, -2.8f, -3, -3.2f, 5.6f, 5.2f, 7, fur);               // body
        cbox(vc, entry, bd, light, -2.3f, 1.4f, -2.6f, 4.6f, 1.0f, 5.8f, accent);       // belly
        cbox(vc, entry, bd, light, -3.4f, -3.6f, -3.6f, 6.8f, 6.4f, 3.2f, mane);        // fluffy chest
        if (theme == 1) for (int i = 0; i < 2; i++) cbox(vc, entry, bd, light, -2.9f, -3.1f, -0.6f + i * 2.4f, 5.8f, 1.0f, 0.9f, accent);   // trapper stripes
        cbox(vc, entry, bd, light, -3.0f, -2.0f, -3.85f, 6.0f, 1.2f, 0.9f, collar);    // collar
        cbox(vc, entry, bd, light, -0.6f, -1.0f, -4.05f, 1.2f, 1.4f, 0.5f, tag);       // tag
        // tail: fluffy, up, wagging (fast when it runs or sits by you)
        float wag = (float) Math.sin(age * (moving || sit > 0.5f ? 1.1f : 0.5f)) * 0.6f;
        Object t = copy(bd);
        call(t, "translate", 0f, -1.5f / 16f, 3.6f / 16f);
        call(t, "rotateY", wag);
        call(t, "rotateX", 0.9f);
        cbox(vc, entry, t, light, -1.1f, -1.1f, 0, 2.2f, 2.2f, 4.5f, theme == 1 ? accent : fur);
        cbox(vc, entry, t, light, -0.8f, -0.8f, 4.3f, 1.6f, 1.6f, 1.2f, theme == 1 ? 0xB8F59A : mane);
        // head: big and round, bobbing, looking about
        float look = (float) Math.sin(age * 0.035f) * (moving ? 0.12f : 0.45f), tilt = sit > 0.5f ? (float) Math.sin(age * 0.05f) * 0.25f : 0;
        Object h = copy(m);
        call(h, "translate", 0f, (-11.5f + y0 - sit * 1.5f) / 16f, -3.6f / 16f);
        call(h, "rotateY", look);
        call(h, "rotateZ", tilt);
        call(h, "scale", 1.55f, 1.55f, 1.55f);
        cbox(vc, entry, h, light, -3, -5.2f, -3.6f, 6, 5.4f, 4.2f, fur);               // round head
        cbox(vc, entry, h, light, -2.4f, -5.6f, -3.1f, 4.8f, 0.6f, 3.2f, fur);         // top, rounder
        cbox(vc, entry, h, light, -1.4f, -2.0f, -5.3f, 2.8f, 2.2f, 1.9f, mane);        // little snout
        cbox(vc, entry, h, light, -0.7f, -1.95f, -5.45f, 1.4f, 0.8f, 0.4f, 0x0A0A0C);  // nose
        if (moving) cbox(vc, entry, h, light, -0.5f, 0.15f, -5.0f, 1.0f, 1.0f, 0.9f, 0xFF7A9A);   // tongue out
        float flop = (float) Math.sin(age * 0.12f) * 0.25f;
        for (int s2 = -1; s2 <= 1; s2 += 2) {   // ears, a bit floppy
            Object e = copy(h);
            call(e, "translate", s2 * 2.0f / 16f, -5.2f / 16f, -1.6f / 16f);
            call(e, "rotateZ", s2 * (0.25f + flop));
            cbox(vc, entry, e, light, -0.9f, -2.2f, -0.5f, 1.8f, 2.4f, 1, fur);
            cbox(vc, entry, e, light, -0.55f, -1.8f, -0.6f, 1.1f, 1.6f, 0.2f, collar);
        }
        boolean blink = (int) (age / 37) % 5 == 0 && age % 37 < 3;
        for (int s2 = -1; s2 <= 1; s2 += 2) {
            float ex = s2 < 0 ? -2.45f : 0.75f;
            if (blink) cbox(vc, entry, h, light, ex, -3.0f, -3.75f, 1.7f, 0.4f, 0.2f, 0x0A0A0C);
            else {
                cbox(vc, entry, h, light, ex, -3.9f, -3.75f, 1.7f, 1.8f, 0.2f, 0x0A0A0C);       // big dark eye
                cbox(vc, entry, h, 0xF000F0, ex + 0.2f, -3.3f, -3.85f, 1.3f, 1.1f, 0.15f, eye); // its glow
                cbox(vc, entry, h, 0xF000F0, ex + 0.25f, -3.75f, -3.95f, 0.55f, 0.55f, 0.12f, 0xFFFFFF);   // shine
            }
            cbox(vc, entry, h, light, s2 < 0 ? -2.95f : 1.55f, -1.9f, -3.7f, 1.4f, 0.7f, 0.15f, 0xFF8FB0);   // pink cheeks
        }
        // a heart floats up now and then while it sits by you
        if (sit > 0.9f) {
            float hp = (w[7] % 3.2f) / 3.2f;
            if (hp < 0.75f) {
                Object hh = copy(m);
                call(hh, "translate", 0f, (-22 - hp * 10) / 16f, -3f / 16f);
                float sc = 0.6f + hp * 0.3f;
                call(hh, "scale", sc, sc, sc);
                int hc = 0xFF3A5C;
                cbox(vc, entry, hh, 0xF000F0, -1.5f, -1, 0, 1.2f, 1.2f, 0.6f, hc); cbox(vc, entry, hh, 0xF000F0, 0.3f, -1, 0, 1.2f, 1.2f, 0.6f, hc);
                cbox(vc, entry, hh, 0xF000F0, -1.2f, 0, 0, 2.4f, 1.0f, 0.6f, hc); cbox(vc, entry, hh, 0xF000F0, -0.6f, 0.9f, 0, 1.2f, 0.8f, 0.6f, hc);
            }
        }
    }

    // ------------------------------------------------------------------ PvP and trapping buddies (follow like the wolves)
    // 8 totem, 9 end crystal (floats), 10 ender pearl (floats), 11 mini spider, 12 respawn anchor.
    private static void drawBuddy(Object entry, Object vc, int light, int kind, float[] w, float age) throws Exception {
        boolean floats = kind == 9 || kind == 10 || kind == 13 || kind == 14, moving = w[5] > 0.08f;
        Object m = copy(posMatrix.invoke(entry));
        float hover = floats ? -16 - (float) Math.sin(age * 0.09f) * 1.5f : 0;   // floaters bob at shoulder height
        call(m, "translate", w[0], w[1] + hover / 16f, w[2]);
        call(m, "rotateY", w[3]);
        call(m, "scale", 0.6f, 0.6f, 0.6f);
        float swing = (float) Math.sin(w[4]) * 0.8f * w[5], bob = moving && !floats ? (float) Math.abs(Math.sin(w[4])) * 0.8f : 0;
        boolean blink = (int) (age / 41) % 5 == 0 && age % 41 < 3;
        switch (kind) {
            case 8 -> {   // totem of undying, on two stubby feet
                for (int s = -1; s <= 1; s += 2) cbox(vc, entry, m, light, s * 1.6f - 1, -2 + (s > 0 ? Math.max(0, swing) : Math.max(0, -swing)) * -1.5f, -1, 2, 2, 2, 0x8A6A1E);
                float y = -2 - bob;
                cbox(vc, entry, m, light, -3, y - 10, -1.6f, 6, 10, 3.2f, 0xC6A86A);         // body
                cbox(vc, entry, m, light, -3.1f, y - 4.5f, -1.7f, 6.2f, 1.6f, 3.4f, 0x567F66);  // green belt
                cbox(vc, entry, m, light, -3.1f, y - 10.2f, -1.7f, 6.2f, 1.2f, 3.4f, 0xF6DC7A);  // crown edge
                float flap = (float) Math.sin(age * (moving ? 0.6f : 0.2f)) * 0.5f;
                for (int s = -1; s <= 1; s += 2) {   // little arms
                    Object a = copy(m);
                    call(a, "translate", s * 3f / 16f, (y - 8) / 16f, 0f);
                    call(a, "rotateZ", s * (0.4f + flap));
                    cbox(vc, entry, a, light, s > 0 ? 0 : -1.4f, 0, -0.8f, 1.4f, 4, 1.6f, 0xD4A93A);
                }
                if (!blink) { cbox(vc, entry, m, 0xF000F0, -2.1f, y - 8.3f, -1.75f, 1.4f, 1.4f, 0.3f, 0x3CFF6A); cbox(vc, entry, m, 0xF000F0, 0.7f, y - 8.3f, -1.75f, 1.4f, 1.4f, 0.3f, 0x3CFF6A); }
                cbox(vc, entry, m, light, -1, y - 6.4f, -1.75f, 2, 0.6f, 0.3f, 0x7A5418);   // mouth
            }
            case 9 -> {   // end crystal: a pink heart in a spinning glass cage, with a face
                Object c = copy(m);
                call(c, "rotateY", age * 0.07f);
                call(c, "rotateX", 0.62f); call(c, "rotateZ", 0.62f);
                float e = 3.6f, t = 0.45f;   // cage edges
                int g = 0xC9C2D6;
                for (int i = 0; i < 4; i++) {
                    float sx = (i & 1) == 0 ? -e : e - t, sz = (i & 2) == 0 ? -e : e - t;
                    cbox(vc, entry, c, light, sx, -e, sz, t, 2 * e, t, g);
                    cbox(vc, entry, c, light, -e, (i & 1) == 0 ? -e : e - t, (i & 2) == 0 ? -e : e - t, 2 * e, t, t, g);
                    cbox(vc, entry, c, light, (i & 1) == 0 ? -e : e - t, (i & 2) == 0 ? -e : e - t, -e, t, t, 2 * e, g);
                }
                cbox(vc, entry, m, 0xF000F0, -2, -2, -2, 4, 4, 4, 0xA1707C);
                cbox(vc, entry, m, 0xF000F0, -1.2f, -1.2f, -1.2f, 2.4f, 2.4f, 2.4f, 0xFFE0F6);
                if (!blink) { cbox(vc, entry, m, light, -1.4f, -1, -2.15f, 0.7f, 0.9f, 0.2f, 0x1A0A18); cbox(vc, entry, m, light, 0.7f, -1, -2.15f, 0.7f, 0.9f, 0.2f, 0x1A0A18); }
            }
            case 10 -> {   // ender pearl with eyes and a purple trail
                cbox(vc, entry, m, light, -2.5f, -2.5f, -2.5f, 5, 5, 5, 0x0F5A55);
                cbox(vc, entry, m, light, -3, -1.6f, -1.6f, 6, 3.2f, 3.2f, 0x137068);
                cbox(vc, entry, m, light, -1.6f, -3, -1.6f, 3.2f, 6, 3.2f, 0x137068);
                cbox(vc, entry, m, light, -1.6f, -1.6f, -3, 3.2f, 3.2f, 6, 0x137068);
                cbox(vc, entry, m, 0xF000F0, -1, -1, -3.1f, 2, 2, 0.3f, 0x3FE8C8);
                if (!blink) { cbox(vc, entry, m, light, -1.9f, -1.4f, -3.25f, 0.8f, 1, 0.2f, 0x050808); cbox(vc, entry, m, light, 1.1f, -1.4f, -3.25f, 0.8f, 1, 0.2f, 0x050808); }
                for (int i = 1; i <= 4; i++) {   // trail
                    float tt = (age * 0.25f + i * 0.6f) % 3f, sz = 1.4f - i * 0.25f;
                    cbox(vc, entry, m, 0xF000F0, (float) Math.sin(i * 2.1f + age * 0.2f) * 1.2f - sz / 2, (float) Math.cos(i * 1.7f) - sz / 2, 3 + i * 1.6f + tt * 0.3f, sz, sz, sz, 0x776491);
                }
            }
            case 11 -> {   // mini spider: eight scuttling legs, red eyes, a strand of web
                float y = -4 - bob * 0.5f;
                cbox(vc, entry, m, light, -2.5f, y - 3, -1, 5, 3.5f, 6, 0x2A2124);           // abdomen
                cbox(vc, entry, m, light, -2, y - 2.6f, -4.2f, 4, 3, 3.4f, 0x3A2E32);       // head
                if (!blink) for (int i = 0; i < 4; i++) cbox(vc, entry, m, 0xF000F0, -1.6f + i * 0.9f, y - 2 + (i % 2) * 0.6f, -4.35f, 0.55f, 0.55f, 0.2f, 0x8E2F36);
                for (int s = -1; s <= 1; s += 2) for (int i = 0; i < 4; i++) {
                    float a = (float) Math.sin(w[4] * 1.4f + i * 1.6f + (s > 0 ? Math.PI : 0)) * 0.5f * w[5];
                    float z = -3 + i * 1.6f;
                    obox(vc, entry, m, light, new float[] { s * 2, y - 1.5f, z }, new float[] { s * 4.5f, 2.6f, a * 3 }, new float[] { 0, 0.7f, 0 }, new float[] { 0, 0, 0.7f }, 0x1E1719);
                }
                cbox(vc, entry, m, light, -0.2f, y - 9, 2, 0.4f, 6, 0.4f, 0xF4F4F6);          // web strand up from its back
                cbox(vc, entry, m, light, -1.6f, y - 9.3f, 2.2f, 3.2f, 0.3f, 0.3f, 0xF4F4F6);
            }
            case 13 -> {   // grim reaper toy (built in Blender: scripts/models/reaper_pet.py): the hem sways, the scythe rocks gently
                Object rm = copy(m);
                call(rm, "scale", 0.8f, 0.8f, 0.8f);
                call(rm, "translate", 0f, 2f / 16f, 0f);
                drawModel(vc, entry, rm, light, ModelData.REAPER_PET, 1, (float) Math.sin(age * 0.15f) * 0.35f);
            }
            case 14 -> {   // ghost buddy: a round sheet ghost, glowing, wavy hem, waving nubs, wisps trailing behind
                Object g = copy(m);
                call(g, "rotateX", moving ? 0.25f * w[5] : 0f);   // leans into the float when you move
                int wh = 0xEEF4FF, sh = 0xD2DEF2, F = 0xF000F0;
                cbox(vc, entry, g, F, -3, -12, -3, 6, 1, 6, wh);           // dome, rounded in steps
                cbox(vc, entry, g, F, -4, -11, -4, 8, 1, 8, wh);
                cbox(vc, entry, g, F, -4.5f, -10, -4.5f, 9, 8, 9, wh);      // body
                cbox(vc, entry, g, F, -4.6f, -4, -4.6f, 9.2f, 1, 9.2f, sh);  // soft shade near the hem
                for (int i = 0; i < 4; i++) {   // hem: four tabs rippling one after another
                    float d = (float) Math.sin(age * 0.18f + i * 1.4f) * 0.9f + 1.4f;
                    cbox(vc, entry, g, F, -4.5f + i * 2.25f, -3, -4.5f, 2.25f, d, 9, i % 2 == 0 ? wh : sh);
                }
                float wave = (float) Math.sin(age * (moving ? 0.35f : 0.15f)) * 0.6f;
                for (int sd = -1; sd <= 1; sd += 2) {   // little arms
                    Object a = copy(g);
                    call(a, "translate", sd * 4.5f / 16f, -6.5f / 16f, 0f);
                    call(a, "rotateZ", sd * (0.5f + (sd > 0 ? wave : -wave * 0.4f)));
                    cbox(vc, entry, a, F, sd > 0 ? 0 : -2.2f, -1, -1, 2.2f, 2, 2, wh);
                }
                if (blink) { cbox(vc, entry, g, light, -3, -7.6f, -4.65f, 2, 0.4f, 0.2f, 0x10131C); cbox(vc, entry, g, light, 1, -7.6f, -4.65f, 2, 0.4f, 0.2f, 0x10131C); }
                else for (int sd = -1; sd <= 1; sd += 2) {
                    float ex = sd < 0 ? -3 : 1;
                    cbox(vc, entry, g, light, ex, -9, -4.65f, 2, 2.8f, 0.2f, 0x10131C);           // big eyes
                    cbox(vc, entry, g, F, ex + 0.3f, -8.6f, -4.75f, 0.7f, 0.7f, 0.12f, 0xFFFFFF);  // shine
                }
                cbox(vc, entry, g, light, -0.7f, -5.6f, -4.65f, 1.4f, 1.4f, 0.2f, 0x10131C);       // little "o" mouth
                for (int sd = -1; sd <= 1; sd += 2) cbox(vc, entry, g, F, sd < 0 ? -4.2f : 2.6f, -6.4f, -4.65f, 1.6f, 0.8f, 0.15f, 0xFFB0C8);   // cheeks
                for (int i = 1; i <= 4; i++) {   // wisps drifting off its back
                    float tt = (age * 0.05f + i * 0.25f) % 1f, sz = 1.8f - tt * 1.4f;
                    cbox(vc, entry, g, F, (float) Math.sin(i * 2.3f + age * 0.08f) * 2 - sz / 2, -5 - tt * 3 - sz / 2, 4.5f + tt * 5, sz, sz, sz, 0xCFE4FF);
                }
            }
            default -> {   // respawn anchor, waddling on two legs, charge glowing
                for (int s = -1; s <= 1; s += 2) cbox(vc, entry, m, light, s * 1.6f - 0.9f, -2.5f + (s > 0 ? Math.max(0, swing) : Math.max(0, -swing)) * -1.2f, -0.9f, 1.8f, 2.5f, 1.8f, 0x1A1424);
                float y = -2.5f - bob, glow = 0.6f + 0.4f * (float) Math.sin(age * 0.12f);
                cbox(vc, entry, m, light, -3.5f, y - 7, -3.5f, 7, 7, 7, 0x2A1645);           // block
                for (int i = 0; i < 6; i++) cbox(vc, entry, m, 0xF000F0, -3 + (i * 37 % 6), y - 6 + (i * 23 % 5), -3.65f, 0.9f, 0.9f, 0.2f, 0x6A3CFF);   // crying obsidian specks
                int charge = (0xFF << 16) | ((int) (0x70 + glow * 0x40) << 8) | 0x1A;
                cbox(vc, entry, m, 0xF000F0, -2.4f, y - 7.25f, -2.4f, 4.8f, 0.4f, 4.8f, charge);   // glowing top
                if (!blink) { cbox(vc, entry, m, 0xF000F0, -2.2f, y - 4.5f, -3.65f, 1.2f, 1.2f, 0.2f, 0xFFB03A); cbox(vc, entry, m, 0xF000F0, 1, y - 4.5f, -3.65f, 1.2f, 1.2f, 0.2f, 0xFFB03A); }
            }
        }
    }

    private static UUID uuid(String hex32) {
        return UUID.fromString(hex32.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5"));
    }

    // ------------------------------------------------------------------ the wheel (hold B, scroll, release)
    private static volatile boolean wheel;
    static boolean wheelOpen() { return wheel; }
    private static volatile int pick;
    private static long lastPlay, demoAt;
    private static int demoNext;
    private static Method setPitch;
    private static Object savedPersp;
    private static long restoreAt;

    /** Keyboard.onKey, before anything else: press/release of the wheel key. */
    public static void key(int action, Object keyInput) {
        if (failed || keyInput == null || !Hud.ready()) return;
        try {
            if (!ready) init(keyInput.getClass().getClassLoader());
            int k = (Integer) keyCode.invoke(keyInput);
            if (k != (int) Hud.f("pets", "key", KEY_B)) return;
            if (action == 1 && !wheel && fScreen.get(client) == null && self() != null && Hud.b("pets", "emotes", true)) { wheel = true; wheelAt = 0; wheelSel = -1; }
            else if (action == 0 && wheel) { wheel = false; play(slots()[pick]); }
        } catch (Throwable t) { off(t); }
    }

    /** Mouse.onMouseScroll: true = used by the wheel (the hotbar does not move). */
    public static boolean scroll(double v) {
        if (orbit.agent.Fx.tipScroll(v)) return true;   // Scrollable Tooltips
        if (!wheel || v == 0) return false;
        pick = Math.floorMod(pick + (v > 0 ? -1 : 1), 4);
        return true;
    }

    private static void play(int emote) throws Exception {
        UUID me = self();
        if (me == null || System.currentTimeMillis() - lastPlay < 900) return;
        lastPlay = System.currentTimeMillis();
        playing.put(me, new Fx(emote, lastPlay));
        if (FORCE == null || DEMO == null) publish(me, emote);
        int camMode = (int) Hud.f("pets", "emoteCam", 1);   // Wardrobe > Emotes: 0 front view, 1 back view (default: never force the front F5 view), 2 don't touch the camera
        if (emote >= 4 && camMode != 2) {   // effects on you: show them in third person (front or back, your pick), then put the camera back
            Object now = getPersp.invoke(options), want = camMode == 0 && emote >= 6 ? perspFront : perspective3rd;
            if (now != want) { if (savedPersp == null) savedPersp = now; setPersp.invoke(options, want); }
            emoteCam = want;
            restoreAt = lastPlay + (long) (LENGTH[emote] * 1000) + 400;
        }
    }

    /** Whose player this render state is: the real entity's UUID (looked up by entity id). Skins can't be trusted for
     *  this: a bot or friend wearing the same skin as you would get your cosmetics. Falls back to the skin only if the lookup fails. */
    private static java.lang.reflect.Field fStateId, fWorld;
    private static Method byId;
    private static final int[] knownId = new int[1024]; private static final UUID[] knownWho = new UUID[1024]; private static final long[] knownAt = new long[1024];   // a player keeps its number: asked for several times a frame, looked up once a second
    private static UUID whoOf(Object state, Object tex) {
        try {
            if (byId == null) { fStateId = c("class_10055").getField("field_53528"); fWorld = Refl.field(client, "field_1687"); byId = c("class_1937").getMethod("method_8469", int.class); }
            int id = fStateId.getInt(state), h = id & 1023; long now = System.nanoTime(); boolean mine = Thread.currentThread() == Meter.renderThread();
            if (mine && knownId[h] == id && knownWho[h] != null && now - knownAt[h] < 1_000_000_000L) return knownWho[h];
            Object w = fWorld.get(client);
            if (w != null) { Object e = byId.invoke(w, id); if (e != null) { UUID u = (UUID) getUuid.invoke(e); if (mine) { knownId[h] = id; knownWho[h] = u; knownAt[h] = now; } return u; } }
        } catch (Throwable ignored) {}
        return tex == null ? null : owners.get(tex);
    }

    private static java.lang.reflect.Field fDist;
    /** Squared distance from the camera to this player (EntityRenderState.squaredDistanceToCamera), or 0. */
    private static double distSq(Object state) {
        try { if (fDist == null) fDist = c("class_10017").getField("field_53332"); return fDist.getDouble(state); } catch (Throwable t) { return 0; }
    }
    private static UUID self() {
        try { Object p = fPlayer.get(client); return p == null ? null : (UUID) getUuid.invoke(p); } catch (Throwable t) { return null; }
    }

    /** The variant of your own bunny, or -1 when your skin has none (then there is no wheel). */
    private static int mine() {
        UUID me = self();
        if (me == null) return -1;
        for (Map.Entry<Object, UUID> e : owners.entrySet()) if (me.equals(e.getValue())) { int v = variantOf(e.getKey()); if (v >= 0) return v; }
        return -1;
    }

    /** Hud.render: the wheel, and the camera put back after a player emote. */
    private static final String TEST_SCREEN = System.getProperty("orbit.test.screen");   // test only: hud | ranked, opened 8 s in
    private static long testAt, testCmdAt;
    // Test only: -Dorbit.test.shot=<secs> saves a game screenshot (instance screenshots folder) that many seconds after
    // the HUD first draws. Taken at the frame flip, so the world and HUD are both in it; works with the display asleep.
    private static final long TEST_SHOT_MS = Long.getLong("orbit.test.shot", -1) * 1000;
    private static long testShotAt;
    // Test only: -Dorbit.test.aura=<first index> wears that aura; with -Dorbit.test.shots=N the game takes N shots
    // -Dorbit.test.every=<ms> apart, moving to the next aura after each (a contact sheet of auras in one run).
    private static final int TEST_AURA = Integer.getInteger("orbit.test.aura", -1), TEST_SHOTS = Integer.getInteger("orbit.test.shots", 1);
    private static final long TEST_EVERY = Long.getLong("orbit.test.every", 2500);
    private static int testShotsDone;
    private static boolean testKillDone;
    static void testShot() {
        if (Booth.ON) { try { Booth.step(client); } catch (Throwable t) { System.out.println("[Orbit] booth: " + t); } return; }
        try { Booth.tour(client); } catch (Throwable t) { System.out.println("[Orbit] tour: " + t); }
        if (TEST_SHOT_MS < 0 || testShotAt < 0 || !ready || fPlayer == null) return;
        long now = System.currentTimeMillis();
        if (testShotAt == 0) {
            testShotAt = now + TEST_SHOT_MS;
            // -Dorbit.test.persp=front|back: third-person camera for cosmetic checks in real game light
            String tp = System.getProperty("orbit.test.persp");
            if (tp != null) try { setPersp.invoke(options, "front".equals(tp) ? perspFront : "first".equals(tp) ? ((Enum<?>) perspFront).getDeclaringClass().getEnumConstants()[0] : perspective3rd); Object pl = fPlayer.get(client); if (pl != null) setPitch.invoke(pl, Float.parseFloat(System.getProperty("orbit.test.pitch", "8"))); } catch (Throwable t) { System.out.println("[Orbit] test persp: " + t); }
            return;
        }
        if (Boolean.getBoolean("orbit.test.killfx") && !testKillDone && now >= testShotAt - 500) { testKillDone = true; killed(null); }   // test: your kill effect, half a second before the shot
        if (now < testShotAt) return;
        testShotAt = ++testShotsDone < TEST_SHOTS ? now + TEST_EVERY : -1;
        cosMemo = null;
        try {
            Object fb = Refl.method(client, "method_1522").invoke(client);
            java.io.File dir = (java.io.File) Refl.field(client, "field_1697").get(client);
            Class<?> rec = c("class_318");
            java.util.function.Consumer<Object> done = t -> System.out.println("[Orbit] test shot saved");
            rec.getMethod("method_1659", java.io.File.class, c("class_276"), java.util.function.Consumer.class).invoke(null, dir, fb, done);
        } catch (Throwable t) { System.out.println("[Orbit] test shot failed: " + t); }
    }
    private static final String TEST_CMD = System.getProperty("orbit.test.cmd") == null ? null : System.getProperty("orbit.test.cmd").replace('+', ' ');   // test only ("+" = space)
    public static void hud(Object ctx, int w, int h) {
        if (TEST_SCREEN != null && testAt >= 0) {
            if (testAt == 0) testAt = System.currentTimeMillis();
            else if (System.currentTimeMillis() - testAt > 8000) { testAt = -1; if ("ranked".equals(TEST_SCREEN)) RankedView.open(); else if ("wardrobe".equals(TEST_SCREEN)) Wardrobe.open(); else if ("pause".equals(TEST_SCREEN)) PauseMenu.testOpen(); else if (TEST_SCREEN.startsWith("looks")) Looks.open(TEST_SCREEN.length() > 5 ? TEST_SCREEN.charAt(5) - '0' : 0); else if ("map".equals(TEST_SCREEN)) Minimap.openFull(); else if ("clips".equals(TEST_SCREEN)) ClipsScreen.open(); else if ("waypoints".equals(TEST_SCREEN)) { try { Waypoints.key(fPlayer.get(client)); } catch (Throwable ignored) {} } else HudEditor.testOpen(); }
        }
        if (TEST_CMD != null && testCmdAt >= 0) {   // test only: run one command 5 s in (e.g. put on an elytra)
            if (testCmdAt == 0) testCmdAt = System.currentTimeMillis();
            else if (System.currentTimeMillis() - testCmdAt > 5000) {
                testCmdAt = -1;
                try { Object nh = Refl.method(client, "method_1562").invoke(client); for (String c : TEST_CMD.split(";")) { if (c.trim().startsWith(".")) orbit.agent.Fx.outgoing(c.trim()); else Refl.method(nh, "method_45730", String.class).invoke(nh, c.trim()); } } catch (Throwable t) { System.out.println("[Orbit] test cmd failed: " + t); }
            }
        }
        if (failed || ctx == null) return;
        try {
            if (!ready) init(ctx.getClass().getClassLoader());
            long now = System.currentTimeMillis();
            if (savedPersp != null && now > restoreAt) {
                Object cur = getPersp.invoke(options);
                if (cur == perspective3rd || cur == emoteCam) setPersp.invoke(options, savedPersp);
                savedPersp = null;
            }
            if (DEMO != null && now - demoAt > 6500 && self() != null) {   // test only: "all" plays every emote in turn
                demoAt = now;
                int e = "all".equals(DEMO) ? demoNext++ % EMOTES.length : java.util.Arrays.asList(EMOTES).indexOf(DEMO);
                Object p = fPlayer.get(client);
                if (p != null) { setPitch.invoke(p, 12f); }   // look level so the camera sees the player
                if (e >= 0) { lastPlay = 0; play(e); if (e < 4 && savedPersp == null) { savedPersp = getPersp.invoke(options); setPersp.invoke(options, perspective3rd); restoreAt = now + 6000; } }
                System.out.println("[Orbit] demo emote " + (e >= 0 ? EMOTES[e] : "?"));
            }
            if ((!cosSent || cosRetryAt != 0 && now > cosRetryAt) && self() != null) publishCos();
            if (!Hud.fxCached()) screenFx(ctx, w, h, now);
            if (WHEEL_TEST && !wheel && now - wheelAt > 4000) { wheel = true; wheelAt = 0; pick = (pick + 1) % 4; }   // test only: open, pick moves
            if (!wheel) return;
            wheelDraw(ctx, w, h, now);
        } catch (Throwable t) { off(t); }
    }

    /** The screen-edge aura, dragon glow and hand flames (drawn in Gnetum's cached layer when there is one: 3-4% more FPS than every frame, same-game test 2026-12-20). */
    static void screenFx(Object ctx, int w, int h, long now) throws Exception {
        if (failed || !ready || ctx == null || Ui.covered()) return;   // a full-screen Orbit menu hides the screen effects: don't draw them under it
        int myAura = Math.min(myCos()[2], AURAS.length - 1);
        long e0 = Cost.start();
        if (myAura > 0 && !Hud.lite() && Hud.b("pets", "emotes", true) && Hud.b("cos", "edges", true)) edges(ctx, w, h, myAura, now);   // Lite / Competitive fight: no screen-edge aura
        Cost.end("aura screen", e0); e0 = Cost.start();
        if (myAura > 0 && !Hud.lite() && AURA_RGB[myAura] == -3 && Hud.b("cos", "edges", true)) dragonGlow(ctx, w, h, now);
        int myHands = Math.min(myCos()[3], HANDS.length - 1);
        if (myHands > 0 && !Hud.lite() && Hud.b("pets", "emotes", true) && Hud.b("cos", "handsScreen", true)) handEdges(ctx, w, h, myHands, now);
        Cost.end("hands screen", e0);
    }

    // The wheel: dark glass discs on a ring, a soft white highlight that glides to your pick, the name in the middle.
    private static long wheelAt; private static float wheelSel = -1;
    static final String[] EMOTE_ICONS = { "bell", "jukebox", "rabbit_foot", "rabbit_hide", "blaze_powder", "lightning_rod", "feather", "compass",
        "turtle_helmet", "string", "emerald", "iron_sword", "note_block", "leather", "glow_ink_sac", "armor_stand", "music_disc_cat", "skeleton_skull", "book", "white_banner" };
    private static final boolean WHEEL_TEST = Boolean.getBoolean("orbit.test.wheel");
    /** The 4 emotes on the wheel (Wardrobe > Emotes picks them): pets.slot0..3, emote indexes. */
    static final int[] SLOT_DEF = { 0, 6, 16, 14 };   // Say hi, Backflip, Griddy, Dab
    static int[] slots() {
        int[] o = new int[4];
        for (int k = 0; k < 4; k++) { int v = (int) Hud.f("pets", "slot" + k, SLOT_DEF[k]); o[k] = v >= 0 && v < EMOTES.length ? v : SLOT_DEF[k]; }
        return o;
    }
    // The wheel: four glass cards (top, right, bottom, left) around a small hub; a soft white card glides to your pick.
    private static void wheelDraw(Object ctx, int w, int h, long now) throws Exception {
        if (wheelAt == 0) wheelAt = now;
        Ui.frame(ctx);
        int[] sl = slots();
        float in = Modules.ease(Math.min(1, (now - wheelAt) / 180f));
        float cx = w / 2f, cy = h / 2f, rx = 72 * (0.9f + 0.1f * in), ry = 42 * (0.9f + 0.1f * in), cw = 78, ch = 24;
        if (wheelSel < 0) wheelSel = pick;
        float d = pick - wheelSel; if (d > 2) d -= 4; if (d < -2) d += 4;   // the short way round
        wheelSel = (wheelSel + d * 0.3f + 4) % 4;
        float prev = Ui.alpha; Ui.alpha = in;
        try {
            Ui.rrect(0, 0, w, h, 0, 0x5C000000);
            float hub = 18;
            Ui.rrect(cx - hub, cy - hub, cx + hub, cy + hub, hub, 0xE015171B);
            Ui.rrect(cx - 2.5f, cy - 2.5f, cx + 2.5f, cy + 2.5f, 2.5f, 0x80FFFFFF);
            double sa = -Math.PI / 2 + wheelSel * Math.PI / 2;
            float hx = cx + (float) Math.cos(sa) * rx, hy = cy + (float) Math.sin(sa) * ry;
            Ui.line(cx + (float) Math.cos(sa) * (hub + 3), cy + (float) Math.sin(sa) * (hub + 3), cx + (float) Math.cos(sa) * (hub + 9), cy + (float) Math.sin(sa) * (hub + 9), 1.5f, 0xCCFFFFFF);
            for (int k = 0; k < 4; k++) {
                double a = -Math.PI / 2 + k * Math.PI / 2;
                float x = cx + (float) Math.cos(a) * rx, y = cy + (float) Math.sin(a) * ry;
                Ui.rrect(x - cw / 2, y - ch / 2 + 2, x + cw / 2, y + ch / 2 + 2, 8, 0x40000000);
                Ui.rrect(x - cw / 2, y - ch / 2, x + cw / 2, y + ch / 2, 8, 0xE615171B);
            }
            Ui.rrect(hx - cw / 2 - 1, hy - ch / 2 - 1, hx + cw / 2 + 1, hy + ch / 2 + 1, 9, 0xFFE8EAED);
            for (int k = 0; k < 4; k++) {
                double a = -Math.PI / 2 + k * Math.PI / 2;
                float x = cx + (float) Math.cos(a) * rx, y = cy + (float) Math.sin(a) * ry;
                boolean on = Math.abs(hx - x) < cw / 2 && Math.abs(hy - y) < ch / 2;
                int e = sl[k];
                Object st = in > 0.6f && e < EMOTE_ICONS.length ? Modules.stackOf(EMOTE_ICONS[e]) : null;
                float tx = x - cw / 2 + 7;
                if (st != null && Hud.item(st, Math.round(tx), Math.round(y - 8))) tx += 20;
                String nm = Modules.fit(NAMES[e], x + cw / 2 - 6 - tx, 0.64f);
                Ui.text(nm, tx, y - 2.4f, on ? 0xFF121317 : 0xE6FFFFFF, 0.64f);
                String num = String.valueOf(k + 1);
                Ui.text(num, x + cw / 2 - 7 - Ui.width(num, 0.45f), y - ch / 2 + 4, on ? 0x66121317 : 0x33FFFFFF, 0.45f);
            }
            String hint = "Scroll to pick   ·   let go of " + HudEditor.keyName((int) Hud.f("pets", "key", KEY_B)) + "   ·   Wardrobe › Emotes to change";
            float hw = Ui.width(hint, 0.52f) + 18, hy2 = cy + ry + ch / 2 + 16;
            Ui.rrect(cx - hw / 2, hy2, cx + hw / 2, hy2 + 12, 6, 0x9015171B);
            Ui.text(hint, cx - Ui.width(hint, 0.52f) / 2, hy2 + 3.8f, 0x8CFFFFFF, 0.52f);
        } finally { Ui.alpha = prev; }
    }

    // ------------------------------------------------------------------ drawing
    /** ShoulderParrotFeatureRenderer.render(matrices, queue, light, state, headYaw, pitch): bunny and effects. */
    public static void shoulder(Object matrices, Object queue, int light, Object state, float headYaw, float pitch) {
        long c0 = Cost.start();
        try { shoulder0(matrices, queue, light, state, headYaw, pitch); } finally { Cost.end("cosmetics", c0); }
    }
    private static void shoulder0(Object matrices, Object queue, int light, Object state, float headYaw, float pitch) {
        if (failed || state == null) return;
        try {
            if (!ready) init(state.getClass().getClassLoader());
            // far players: past the LOD distance (default 64 blocks) a player is a few pixels tall, so none of the
            // cosmetics (pets, hats, wings, backpacks, effects) are drawn at all: big crowded lobbies stay smooth
            float lod = Hud.f("pets", "lod", 64);
            if (lod > 0 && distSq(state) > lod * lod) return;
            Object skin = body.invoke(fSkin.get(state));
            Object tex = skin == null ? null : texturePath.invoke(skin);
            int packed = tex == null ? -1 : variantOf(tex);
            UUID who = whoOf(state, tex);
            if (Director.trimOthers() && who != null && !who.equals(self())) return;   // combat (Competitive) or lobby: only your own
            final int[] wear = who == null ? TitleMenu.TEST_WEAR ? myCos() : null : who.equals(self()) ? myCos() : cos.get(who);
            // No signed pet code in the skin: still draw what this Orbit player wears (always for yourself, and for
            // anyone who sent their clothes on the relay). The code only sets a default pet now.
            if (packed < 0) { if (wear == null && (who == null || !playing.containsKey(who))) return; packed = 255; }
            final int variant = wear != null && wear[0] >= 0 && (wear[0] == 255 || wear[0] < VARIANTS.length) ? wear[0] : packed & 255;
            final boolean onHead = wear != null && wear[1] > 0 ? wear[1] == 2 : (packed & 256) != 0;
            Fx fx = who == null ? null : playing.get(who);
            float t = fx == null ? 99 : (System.currentTimeMillis() - fx.start) / 1000f;
            if (fx != null && t > LENGTH[fx.emote]) { playing.remove(who, fx); fx = null; }
            if (!Hud.b("pets", "emotes", true)) fx = null;   // emotes turned off in the HUD editor
            final int emote = fx == null ? -1 : fx.emote;
            final float time = t, age = (Float) Refl.field(state, "field_53328").get(state);
            final boolean sneak = fSneak.getBoolean(state);
            final boolean pet = Hud.b("pets", "bunny", true) && (state != Wardrobe.shownState || Wardrobe.petHere());
            if (pet && variant >= WOLF && variant < VARIANTS.length && who != null) {   // follow-pets stay with you while flying too (the old glide check dropped them into the bunny path, which drew nothing)
                final float[] w = follow(who, state);
                Object wolf = pooled(((entry, vc) -> { if (variant < WOLF + 2) drawWolf(entry, vc, light, variant - WOLF, w, age); else if (variant == 15) drawWolf(entry, vc, 0xF000F0, 2, w, age); else drawBuddy(entry, vc, light, variant, w, age); }));
                submitCustom.invoke(queue, matrices, whiteLayer(), wolf);
            } else if (pet && variant < WOLF) {   // the proxy is only made when the bunny really draws
                Object bunny = pooled(((entry, vc) -> drawBunny(entry, vc, light, variant, onHead, emote, time, age, sneak, headYaw, pitch)));
                submitCustom.invoke(queue, matrices, variant == SKIN ? skinLayer(tex) : layer(variant), bunny);
            }   // only bunny variants have a bunny texture (a follow-pet with no player id used to throw here every frame until pets switched off)
            if (emote == 4 || emote == 5) {
                Object glow = pooled(((entry, vc) -> {
                    float in = Math.min(1, time * 2.5f), out = Math.max(0, Math.min(1, (LENGTH[emote] - time) * 2));
                    if (emote == 4) drawKamehameha(entry, vc, time, headYaw, pitch); else drawAura(entry, vc, time, age);
                }));
                submitCustom.invoke(queue, matrices, lightningLayer, glow);
                final float strength = Math.min(1, time * 2.5f) * Math.max(0, Math.min(1, (LENGTH[emote] - time) * 2)) * (emote == 4 && time >= KAME_FIRE ? 1.3f : 1);
                Object mantle = pooled(((entry, vc) -> drawFlameAura(entry, vc, time, strength, 0xB8E0FF)));
                submitCustom.invoke(queue, matrices, flames(), mantle);   // Ultra Instinct: silver-blue flames
            }
            final int hat = wear != null && wear.length > 4 ? Math.min(wear[4], HATS.length - 1) : 0;
            if (hat > 0) {
                Object hatDraw = pooled(((entry, vc) -> drawHat(entry, vc, light, hat, headYaw, pitch, sneak, age)));
                submitCustom.invoke(queue, matrices, hat == 2 ? whiteGlow() : whiteLayer(), hatDraw);
            }
            // far players (32+ blocks): skip the particle-heavy effects you couldn't see anyway (big FPS win in crowded lobbies)
            final boolean near = distSq(state) < 32 * 32 && !TitleMenu.close(state) && !(state == Wardrobe.shownState && Wardrobe.upClose());
            final int trail = !near ? 0 : wear != null && wear.length > 11 ? Math.min(wear[11], TRAILS.length - 1) : 0;
            if (trail > 0 && !Hud.lite()) {
                final float ampT = Refl.field(state, "field_53451").getFloat(state);
                final float[] rT = cameraRight(state);
                Object tr = pooled(((entry, vc) -> drawTrail(entry, vc, trail, age, ampT, rT)));
                submitCustom.invoke(queue, matrices, glowLayer(), tr);
            }
            final long[] kEv = who == null ? null : killFx.get(who);
            final int kfx = kEv == null ? 0 : (int) Math.min(kEv[1] > 0 ? kEv[1] : wear != null && wear.length > 12 ? wear[12] : 0, KILLFX.length - 1);
            if (kfx > 0 && System.currentTimeMillis() - kEv[0] < 1400) {
                killSeenAt = System.currentTimeMillis(); killSeenWho = who.hashCode();
                final float kt = (System.currentTimeMillis() - kEv[0]) / 1000f;
                final float[] rK = cameraRight(state);
                Object kd = pooled(((entry, vc) -> drawKill(entry, vc, kfx, kt, rK)));
                submitCustom.invoke(queue, matrices, glowLayer(), kd);
            }
            final int back = wear != null && wear.length > 10 ? Math.min(wear[10], BACKS.length - 1) : 0;
            if (back > 0) {
                Object pack = pooled(((entry, vc) -> drawBack(entry, vc, light, back, age, sneak)));
                submitCustom.invoke(queue, matrices, whiteLayer(), pack);
            }
            final int wings = wear != null && wear.length > 5 ? Math.min(wear[5], WINGS.length - 1) : 0;
            if (wings > 0) {
                final float amp = Refl.field(state, "field_53451").getFloat(state);
                final boolean glide = wearsElytra(state) && (ELYTRA_TEST ? System.currentTimeMillis() / 4000 % 2 == 1 : Refl.field(state, "field_53411").getBoolean(state));
                final int size0 = wear.length > 6 ? wear[6] : 100, wSize = TitleMenu.close(state) ? Math.min(size0, 100) : size0 /* on the main menu they stay clear of the words */, wY = wear.length > 7 ? wear[7] : 0, wZ = wear.length > 8 ? wear[8] : 0;
                Object wingDraw = pooled(((entry, vc) -> { drawWings(entry, vc, light, wings, age, sneak, amp, wSize, wY, wZ, glide); if (who != null) wingsSeen.put(who, System.currentTimeMillis()); }));
                submitCustom.invoke(queue, matrices, whiteLayer(), wingDraw);   // solid layer: glowing ones are drawn full-bright instead (see-through flickered)
            }
            if (near && wear != null && (wear[2] > 0 || wear[3] > 0) && Hud.b("pets", "emotes", true)) {   // aura and flaming hands (not for far players)
                final float now = (System.nanoTime() / 1e9f) % 3600, swing = Refl.field(state, "field_53450").getFloat(state), amp = Refl.field(state, "field_53451").getFloat(state);
                final int aura = Math.min(wear[2], AURAS.length - 1), hands = Math.min(wear[3], HANDS.length - 1);
                Object fxs = pooled(((entry, vc) -> {
                    if (aura > 0 && emote != 4 && emote != 5) {
                        if (AURA_RGB[aura] == -2) drawAura(entry, vc, 1 + (now * 0.8f) % 2, age);
                    }
                }));
                if (aura > 0 && AURA_RGB[aura] == -2) submitCustom.invoke(queue, matrices, lightningLayer, fxs);   // the lightning aura keeps its arcs
                if (aura > 0 && emote != 4 && emote != 5 && !Hud.lite()) {   // (Lite mode: off)
                    final float[] right = cameraRight(state);
                    final int argb = AURA_RGB[aura];
                    if (argb == -3) {   // three dragons circling
                        Object d = pooled(((entry, vc) -> drawDragons(entry, vc, light, now)));
                        submitCustom.invoke(queue, matrices, whiteLayer(), d);
                    } else {
                        Object glowFx = pooled(((entry, vc) -> { if (argb <= -10) Auras.draw(-10 - argb, vc, entry, posMatrix.invoke(entry), now, right); else if (argb == -4 || argb == -5) drawPool(entry, vc, now, argb == -5, right); else drawGlowAura(entry, vc, now, argb, right); }));
                        submitCustom.invoke(queue, matrices, glowLayer(), glowFx);
                    }
                }
                if (hands > 0) {
                    armsWanted = true;
                    final float[] arms = armAngles.get(state);
                    final float[] rH = cameraRight(state);
                    Object fire = pooled(((entry, vc) -> drawHands(entry, vc, now, tint(HAND_RGB[hands], now), swing, amp, arms, rH)));
                    submitCustom.invoke(queue, matrices, glowLayer(), fire);   // full-bright glow sprites
                }
            }
        } catch (Throwable t) { off(t); }
    }

    /** LivingEntityRenderer.setupTransforms(state, matrices, bodyYaw, baseHeight), on exit: player flips and spins. */
    public static void transform(Object state, Object matrices) {
        if (failed || !ready || state == null || playing.isEmpty() || !playerState.isInstance(state) || !Hud.b("pets", "emotes", true)) return;
        try {
            Object skin = body.invoke(fSkin.get(state));
            UUID who = whoOf(state, skin == null ? null : texturePath.invoke(skin));
            Fx fx = who == null ? null : playing.get(who);
            if (fx != null && fx.emote == 4) {   // Kamehameha: turn side-on while charging, square up and lean into the beam
                float tk = (System.currentTimeMillis() - fx.start) / 1000f;
                float side = tk < KAME_CHARGE ? 0 : tk < KAME_FIRE ? ease(Math.min(1, (tk - KAME_CHARGE) * 3)) : Math.max(0, 1 - (tk - KAME_FIRE) * 6);
                float lean = tk >= KAME_FIRE && tk < LENGTH[4] - 0.4f ? 0.18f : 0;
                Object en = peek.invoke(matrices), mm = posMatrix.invoke(en), nn = normMatrix.invoke(en);
                call(mm, "rotateY", 0.75f * side); call(nn, "rotateY", 0.75f * side);
                call(mm, "rotateX", lean); call(nn, "rotateX", lean);
                return;
            }
            if (fx != null && fx.emote == 8) {   // scuba: the body dips each time the knees open
                float ts = (System.currentTimeMillis() - fx.start) / 1000f;
                float dip = 0.1f * ease8(ts, LENGTH[8]) * (0.5f + 0.5f * (float) Math.sin(ts * Math.PI * 4));
                call(posMatrix.invoke(peek.invoke(matrices)), "translate", 0f, -dip, 0f);
                return;
            }
            if (fx == null || (fx.emote != 6 && fx.emote != 7)) return;
            float t = (System.currentTimeMillis() - fx.start) / 1000f / LENGTH[fx.emote];
            if (t > 1) return;
            float e = ease(t), lift = (float) Math.sin(Math.PI * t) * 0.9f;
            Object entry = peek.invoke(matrices), m = posMatrix.invoke(entry), n = normMatrix.invoke(entry);
            call(m, "translate", 0f, 0.9f + lift, 0f);
            if (fx.emote == 6) { call(m, "rotateX", (float) (Math.PI * 2 * e)); call(n, "rotateX", (float) (Math.PI * 2 * e)); }   // backwards: head goes back first
            else { call(m, "rotateY", (float) (Math.PI * 4 * e)); call(n, "rotateY", (float) (Math.PI * 4 * e)); }
            call(m, "translate", 0f, -0.9f, 0f);
        } catch (Throwable t) { off(t); }
    }

    private static float ease(float t) { return t < 0.5f ? 4 * t * t * t : 1 - (float) Math.pow(-2 * t + 2, 3) / 2; }

    private interface Draw { void run(Object entry, Object vc) throws Exception; }
    // One proxy class serves every cosmetic draw: its constructor is looked up once instead of going through
    // Proxy.newProxyInstance's class cache and permission checks for each feature of each player every frame.
    private static java.lang.reflect.Constructor<?> proxyCtor;
    private static Object mk(InvocationHandler h) throws Exception {
        java.lang.reflect.Constructor<?> c = proxyCtor;
        if (c == null) { Object first = Proxy.newProxyInstance(cl, new Class<?>[] { customIface }, h); proxyCtor = first.getClass().getConstructor(InvocationHandler.class); return first; }
        if (c != NO_CTOR) try { return c.newInstance(h); } catch (IllegalAccessException e) { proxyCtor = NO_CTOR; }   // a module rule: fall back for good
        return Proxy.newProxyInstance(cl, new Class<?>[] { customIface }, h);
    }
    private static final java.lang.reflect.Constructor<?> NO_CTOR = Object.class.getConstructors()[0];
    // Reused cosmetic proxies: a proxy goes back to the pool once the queue has drawn it, so a player's features reuse the
    // same few proxies every frame instead of a proxy + handler each. A proxy still waiting in the queue is never handed
    // out again, so two submits before one flush can't share one. Render thread only; -Dorbit.pets.pool=off = old path.
    private static final boolean POOL = !"off".equals(System.getProperty("orbit.pets.pool"));
    private static final java.util.ArrayDeque<Pooled> pool = new java.util.ArrayDeque<>();
    private static Thread poolThread;
    private static final class Pooled implements InvocationHandler {
        Draw d; Object proxy; boolean free;
        @Override public Object invoke(Object p, java.lang.reflect.Method m, Object[] args) {
            switch (m.getName()) {
                case "render" -> {
                    long c0 = Cost.start();
                    try { d.run(args[0], args[1]); } catch (Throwable t) { off(t); }
                    finally { Cost.end("cosmetic draw", c0); if (!free && Thread.currentThread() == poolThread && pool.size() < 256) { free = true; pool.push(this); } }
                    return null;
                }
                case "hashCode" -> { return System.identityHashCode(p); }
                case "equals" -> { return p == args[0]; }
                case "toString" -> { return "OrbitPetDraw"; }
                default -> { return null; }
            }
        }
    }
    private static Object pooled(Draw d) throws Exception {
        if (!POOL) return mk(handler(d));
        Thread t = Thread.currentThread();
        if (poolThread == null) poolThread = t;
        if (t != poolThread) return mk(handler(d));
        Pooled s = pool.poll();
        if (s == null) { s = new Pooled(); s.proxy = mk(s); }
        s.free = false; s.d = d;
        return s.proxy;
    }
    private static InvocationHandler handler(Draw d) {
        return (proxy, m, args) -> {
            switch (m.getName()) {
                case "render" -> { long c0 = Cost.start(); try { d.run(args[0], args[1]); } catch (Throwable t) { off(t); } finally { Cost.end("cosmetic draw", c0); } return null; }
                case "hashCode" -> { return System.identityHashCode(proxy); }
                case "equals" -> { return proxy == args[0]; }
                case "toString" -> { return "OrbitPetDraw"; }
                default -> { return null; }
            }
        };
    }

    // The bunny: Minecraft's rabbit, posed by hand, on the left shoulder (right while you hold a parrot there is fine too).
    private static void drawBunny(Object entry, Object vc, int light, int variant, boolean onHead, int emote, float t, float age, boolean sneak, float headYaw, float pitch) throws Exception {
        Object ms = matrixStack.newInstance();
        Object top = peek.invoke(ms);
        copyEntry.invoke(top, entry);
        Object m = posMatrix.invoke(top), n = normMatrix.invoke(top);
        float hop = 0, flip = 0, spin = 0, sway = 0;
        float breathe = (float) Math.sin(age * 0.12) * 0.012f;
        if (emote == 1) { hop = (float) Math.abs(Math.sin(t * 7)) * 0.12f; sway = (float) Math.sin(t * 7) * 0.45f; }
        if (emote == 2) { float k = t / LENGTH[2]; hop = (float) Math.sin(Math.PI * Math.min(1, k)) * 0.45f; flip = (float) (Math.PI * 2 * ease(Math.min(1, k))); }   // a backflip
        if (emote == 3) { float k = t / LENGTH[3]; hop = (float) Math.sin(Math.PI * Math.min(1, k)) * 0.3f; spin = (float) (Math.PI * 4 * ease(Math.min(1, k))); }
        // The rabbit model is scaled to 0.6 around its feet, which stay 1.5 blocks (24 px) below its origin.
        // (Using 0.9 here sank the bunny 0.37 blocks into the arm, which is why it could not be seen.)
        boolean duck = variant >= DUCKS;
        float size = duck ? 1.3f : onHead ? 0.8f : 1.0f;   // the chick is a 4 px cube, drawn 1.6x
        if (onHead) {   // on top of the head (y = -0.5), turning with it
            call(m, "translate", 0f, (sneak ? 0.26f : 0f) - 0.5f - hop, 0f);
            call(m, "rotateY", -headYaw * 0.0175f); call(n, "rotateY", -headYaw * 0.0175f);
        } else call(m, "translate", duck ? 0.5f : 0.42f, (sneak ? 0.2f : 0f) - 0.02f - hop, 0f);   // the chick sits further out so it clears the head
        call(m, "scale", size + breathe, size - breathe, size + breathe);
        call(m, "translate", 0f, -1.5f, 0f);   // both models stand with their feet 1.5 blocks below the origin
        if (flip != 0 || spin != 0 || sway != 0) {
            call(m, "translate", 0f, 1.25f, 0f);
            if (flip != 0) { call(m, "rotateX", flip); call(n, "rotateX", flip); }
            if (spin != 0) { call(m, "rotateY", spin); call(n, "rotateY", spin); }
            if (sway != 0) { call(m, "rotateZ", sway * 0.4f); call(n, "rotateZ", sway * 0.4f); }
            call(m, "translate", 0f, -1.25f, 0f);
        }
        if (duck) { drawChick(top, vc, light, emote, t, age, onHead ? 0 : headYaw); return; }
        for (Object p : new Object[] { rabbitRoot, head, ears0, ears1, lFront, rFront, lHaunch, rHaunch, tail }) resetPart.invoke(p);
        float hy = clamp(headYaw, -50, 50) * 0.0175f * 0.7f, hp = clamp(pitch, -40, 40) * 0.0175f * 0.6f;
        add(head, fYaw, hy); add(head, fPitch, hp);
        float twitch = ((int) (age / 37) % 5 == 0) ? (float) Math.sin(age * 1.7) * 0.25f : 0;
        add(ears0, fRoll, twitch); add(ears1, fRoll, -twitch * 0.6f);
        if (emote == 0) {   // say hi: stand up a little and wave a front paw
            float w = (float) Math.sin(t * 11);
            add(rFront, fPitch, -2.3f); add(rFront, fRoll, w * 0.45f);
            add(head, fRoll, 0.25f); add(ears0, fRoll, -0.35f); add(ears1, fRoll, 0.35f);
        }
        if (emote == 1) {   // dance: paws and haunches in turn, ears flopping
            float s = (float) Math.sin(t * 7);
            add(lFront, fPitch, -1.2f - s * 0.8f); add(rFront, fPitch, -1.2f + s * 0.8f);
            add(lHaunch, fPitch, s * 0.4f); add(rHaunch, fPitch, -s * 0.4f);
            add(ears0, fRoll, s * 0.5f); add(ears1, fRoll, s * 0.5f); add(head, fRoll, sway * 0.3f);
        }
        if (emote == 2 || emote == 3) { add(lHaunch, fPitch, -0.8f); add(rHaunch, fPitch, -0.8f); add(lFront, fPitch, -0.9f); add(rFront, fPitch, -0.9f); }
        renderPart.invoke(rabbitRoot, ms, vc, light, overlayUv);
    }

    // The new baby chicken: a yellow cube with black eyes, a small brown beak, little wings and thin legs.
    // Boxes are {u, v, x, y, z, w, h, d} in model pixels (y down, feet at 24, facing -z), textured from
    // pets/bunny_chick.png with the usual box unwrap. Same boxes as CHICK in ui/scene.js.
    private static final float[][] CHICK = {
        { 0, 0, -2, 18, -2, 4, 4, 4 },                 // body
        { 0, 8, -1, 20, -3, 2, 1, 1 },                 // beak
        { 8, 8, -1.25f, 22, 0, 0.5f, 2, 0.5f }, { 8, 8, 0.75f, 22, 0, 0.5f, 2, 0.5f },                      // legs
        { 12, 8, -1.75f, 23.7f, -1.2f, 1.5f, 0.3f, 1.7f }, { 12, 8, 0.25f, 23.7f, -1.2f, 1.5f, 0.3f, 1.7f }, // feet
    };
    private static final float[] WING_R = { 16, 0, -2.5f, 19.5f, -1, 0.5f, 2, 2.5f }, WING_L = { 16, 0, 2, 19.5f, -1, 0.5f, 2, 2.5f };
    private static Method tVertex, tTexture, tOverlay, tLight, tNormal;
    private static void drawChick(Object entry, Object vc, int light, int emote, float t, float age, float headYaw) throws Exception {
        Object m = posMatrix.invoke(entry), n = normMatrix.invoke(entry);
        // turn a little toward where you look, and bob
        float yaw = clamp(headYaw, -50, 50) * 0.0175f * 0.6f;
        call(m, "translate", 0f, 1.25f, 0f); call(m, "rotateY", -yaw); call(n, "rotateY", -yaw);
        if (emote == 1) { float sw = (float) Math.sin(t * 7) * 0.25f; call(m, "rotateZ", sw); call(n, "rotateZ", sw); }
        call(m, "translate", 0f, -1.25f, 0f);
        for (float[] b : CHICK) box(vc, entry, m, b, light);
        float flap = ((int) (age / 47) % 4 == 0) ? Math.abs((float) Math.sin(age * 1.1)) * 0.7f : 0.08f;   // a little shuffle now and then
        if (emote == 0) flap = 0.5f + Math.abs((float) Math.sin(t * 11)) * 0.9f;
        if (emote == 1) flap = 0.7f + (float) Math.sin(t * 14) * 0.5f;
        if (emote == 2 || emote == 3) flap = 1.0f + (float) Math.sin(t * 40) * 0.4f;
        for (int side = -1; side <= 1; side += 2) {   // wings hinge at their top edge
            Object wm = copy(m);
            float px = side * 2 / 16f, py = 19.5f / 16f;
            call(wm, "translate", px, py, 0f); call(wm, "rotateZ", -side * (emote == 0 && side > 0 ? 0.08f : flap)); call(wm, "translate", -px, -py, 0f);
            box(vc, entry, wm, side < 0 ? WING_R : WING_L, light);
        }
    }
    // One textured box: 6 quads, standard unwrap (strip = side, front, side, back; top and bottom above the front).
    private static void box(Object vc, Object entry, Object m, float[] b, int light) throws Exception {
        float u = b[0], v = b[1], x0 = b[2] / 16, y0 = b[3] / 16, z0 = b[4] / 16, w = b[5], h = b[6], d = b[7];
        float x1 = x0 + w / 16, y1 = y0 + h / 16, z1 = z0 + d / 16;
        // front (-z), back (+z), the two sides, top (-y), bottom (+y)
        face(vc, entry, m, light, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, u + d, v + d, u + d + w, v + d + h, 0, 0, -1);
        face(vc, entry, m, light, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, u + 2 * d + w, v + d, u + 2 * d + 2 * w, v + d + h, 0, 0, 1);
        face(vc, entry, m, light, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, u, v + d, u + d, v + d + h, -1, 0, 0);
        face(vc, entry, m, light, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, u + d + w, v + d, u + 2 * d + w, v + d + h, 1, 0, 0);
        face(vc, entry, m, light, x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0, u + d, v, u + d + w, v + d, 0, -1, 0);
        face(vc, entry, m, light, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, u + d + w, v, u + d + 2 * w, v + d, 0, 1, 0);
    }
    private static void face(Object vc, Object entry, Object m, int light, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz,
                             float dx, float dy, float dz, float u0, float v0, float u1, float v1, float nx, float ny, float nz) throws Exception {
        tv(vc, entry, m, ax, ay, az, u0, v0, light, nx, ny, nz); tv(vc, entry, m, bx, by, bz, u1, v0, light, nx, ny, nz);
        tv(vc, entry, m, cx, cy, cz, u1, v1, light, nx, ny, nz); tv(vc, entry, m, dx, dy, dz, u0, v1, light, nx, ny, nz);
    }
    private static void tv(Object vc, Object entry, Object m, float x, float y, float z, float u, float v, int light, float nx, float ny, float nz) throws Exception {
        Vtx.put(vc, m, x, y, z, -1, u / 64f, v / 32f, overlayUv, light, entry, nx, ny, nz);
    }

    private static void add(Object part, Field f, float v) throws Exception { f.setFloat(part, f.getFloat(part) + v); }
    private static float clamp(float v, float a, float b) { return Math.max(a, Math.min(b, v)); }

    // Kamehameha: a charging orb in front of the chest, then a beam where you look. Model space: y down, the
    // player faces -z.
    // Kamehameha, anime style. 0-1.6 s "ka-me-ha-me": cupped hands at your side, a blue orb grows there with sparks
    // pulled in and little arcs crackling. 1.6 s "HA!": a flash, shockwave rings, and a beam where you look with
    // spiralling energy around it, building fast, holding, then thinning out. Model space: y down, you face -z.
    static final float KAME_FIRE = 3.0f, KAME_CHARGE = 1.0f;   // power-up, then ka-me-ha-me, then HA!
    private static void drawKamehameha(Object entry, Object vc, float t, float headYaw, float pitch) throws Exception {
        boolean fired = t >= KAME_FIRE;
        float fade = t > LENGTH[4] - 0.6f ? Math.max(0, 1 - (t - LENGTH[4] + 0.6f) / 0.6f) : 1;
        float flicker = 0.88f + 0.12f * (float) Math.sin(t * 70);
        Object m = copy(posMatrix.invoke(entry));
        if (!fired) {
            if (t < KAME_CHARGE) return;   // powering up: only the aura shows
            // Hands pulled back to the right hip: the orb sits there.
            call(m, "translate", -0.38f, 0.78f, 0.12f);
            float charge = (t - KAME_CHARGE) / (KAME_FIRE - KAME_CHARGE), orb = (0.06f + 0.2f * charge) * flicker;
            sphere(vc, m, 0, 0, 0, orb * 2.4f, 0x2050A8FF);
            sphere(vc, m, 0, 0, 0, orb * 1.5f, 0x5078D0FF);
            sphere(vc, m, 0, 0, 0, orb * 0.9f, 0xE0EAFBFF);
            for (int i = 0; i < 10; i++) {   // sparks spiralling in
                double a = i * 0.63 + t * 7, r = 0.75f * (1 - ((t * 1.6f + i * 0.1f) % 1));
                float x = (float) (Math.cos(a) * r), y = (float) (Math.sin(a * 1.3) * r * 0.8), z = (float) (Math.sin(a) * r);
                strip(vc, m, x, y, z, x * 0.55f, y * 0.55f, z * 0.55f, 0.02f, 0xD0B8EEFF);
            }
            java.util.Random rr = new java.util.Random((long) (t * 20));
            for (int i = 0; i < 3; i++) {   // little arcs crackling on the orb
                float a0 = rr.nextFloat() * 6.28f, x0 = (float) Math.cos(a0) * orb, y0 = (float) Math.sin(a0) * orb;
                strip(vc, m, x0, y0, 0, x0 * 2.2f + (rr.nextFloat() - 0.5f) * 0.1f, y0 * 2.2f + (rr.nextFloat() - 0.5f) * 0.1f, (rr.nextFloat() - 0.5f) * 0.15f, 0.012f, 0xF0E8F6FF);
            }
            return;
        }
        float k = t - KAME_FIRE;
        call(m, "translate", 0f, 0.55f, 0f);
        call(m, "rotateY", -headYaw * 0.0175f);
        call(m, "rotateX", pitch * 0.0175f);   // y is down here, so looking down (pitch > 0) tilts the beam down
        call(m, "translate", 0f, 0f, -0.8f);   // from the palms, in front of you
        float len = Math.min(16, k * 55) * (0.4f + 0.6f * fade);
        float thick = (k < 0.15f ? k / 0.15f * 1.25f : 1 + 0.25f * Math.max(0, 1 - (k - 0.15f) * 3)) * fade;
        float wob = 1 + 0.1f * (float) Math.sin(t * 50);
        if (k < 0.25f) sphere(vc, m, 0, 0, 0, (0.5f + k * 6) * (1 - k * 4), scaleAlpha(0xC0FFFFFF, 1 - k * 4));   // the flash
        for (int i = 0; i < 3; i++) {   // shockwave rings bursting out from the hands
            float rk = k - i * 0.12f;
            if (rk > 0 && rk < 0.6f) ringZ(vc, m, -rk * 1.2f, 0.3f + rk * 2.4f, scaleAlpha(0x9088D8FF, 1 - rk / 0.6f));
        }
        sphere(vc, m, 0, 0, 0, 0.75f * thick * flicker, 0x3060C8FF);   // the blaze at the hands
        sphere(vc, m, 0, 0, 0, 0.45f * thick * flicker, 0x90C0F0FF);
        sphere(vc, m, 0, 0, 0, 0.24f * thick, 0xFFFFFFFF);
        beam(vc, m, len, 1.15f * wob * thick, 0x1A3880FF);   // haze
        beam(vc, m, len, 0.78f * wob * thick, 0x2A58B8FF);
        beam(vc, m, len, 0.5f * wob * thick, 0x4C88E0FF);
        beam(vc, m, len, 0.3f * thick, 0xB8DCFAFF);
        beam(vc, m, len, 0.16f * thick, 0xFFFFFFFF);   // white-hot core
        for (int h = 0; h < 3; h++) {   // spiralling energy wound around the beam
            float px = 0, py = 0, pz = 0;
            for (int i = 0; i <= 40; i++) {
                float z = -len * i / 40f, a = z * 2.6f + t * 14 + h * 2.094f, r = 0.62f * thick * (1 + 0.15f * (float) Math.sin(z * 3 + t * 9));
                float x = (float) Math.cos(a) * r, y = (float) Math.sin(a) * r;
                if (i > 0) strip(vc, m, px, py, pz, x, y, z, 0.03f * thick, scaleAlpha(0xA0A8E0FF, fade));
                px = x; py = y; pz = z;
            }
        }
    }
    // Ultra Instinct aura: silver-blue flames licking up around the body, flickering, brightest at the feet,
    // plus sparks drifting up. Model space: feet at y = 1.5, head top at y = -0.5, y down.
    private static void drawUiAura(Object entry, Object vc, float t, float k, int rgb) throws Exception {
        if (k <= 0.01f) return;
        Object m = copy(posMatrix.invoke(entry));
        int wisps = 22;
        for (int w = 0; w < wisps; w++) {
            double a0 = w * 2 * Math.PI / wisps + Math.sin(w * 3.7) * 0.3;
            float speed = 1.6f + (w % 5) * 0.25f, phase = (t * speed + w * 0.37f) % 1;   // each flame rises and is reborn
            float rad = 0.42f + 0.08f * (float) Math.sin(w * 1.9);
            float top = -0.15f - 0.2f * (float) Math.sin(w * 2.3) - phase * 0.25f, bottom = 1.55f;
            int segs = 7;
            float px = 0, py = 0, pz = 0, pw = 0;
            for (int i = 0; i <= segs; i++) {
                float f = i / (float) segs, y = bottom + (top - bottom) * f;
                double a = a0 + Math.sin(t * 7 + w + f * 4) * 0.18 * f;
                float r = rad * (1 - 0.35f * f) + 0.05f * (float) Math.sin(t * 11 + w * 2 + f * 6);
                float x = (float) Math.cos(a) * r, z = (float) Math.sin(a) * r * 0.75f, wd = 0.16f * (1 - f) + 0.03f;
                if (i > 0) {
                    float alpha = k * (1 - f) * (0.55f + 0.45f * (float) Math.sin(t * 19 + w * 1.3f + f * 5));
                    int outer = scaleAlpha(0x40000000 | rgb, alpha), core = scaleAlpha(0x60000000 | lighten(rgb, 0.55f), alpha * 0.7f);
                    // a flat flame tongue facing outward, plus a thinner bright core
                    float ox = (float) Math.cos(a0 + Math.PI / 2), oz = (float) Math.sin(a0 + Math.PI / 2);
                    quad(vc, m, new float[] { px - ox * pw, py, pz - oz * pw }, new float[] { px + ox * pw, py, pz + oz * pw },
                            new float[] { x + ox * wd, y, z + oz * wd }, new float[] { x - ox * wd, y, z - oz * wd }, outer);
                    quad(vc, m, new float[] { px - ox * pw * 0.35f, py, pz - oz * pw * 0.35f }, new float[] { px + ox * pw * 0.35f, py, pz + oz * pw * 0.35f },
                            new float[] { x + ox * wd * 0.35f, y, z + oz * wd * 0.35f }, new float[] { x - ox * wd * 0.35f, y, z - oz * wd * 0.35f }, core);
                }
                px = x; py = y; pz = z; pw = wd;
            }
        }
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < 16; i++) {   // sparks drifting up
            float sp = (t * (0.8f + r.nextFloat()) + r.nextFloat()) % 1, a = r.nextFloat() * 6.28f, rr = 0.35f + r.nextFloat() * 0.35f;
            float x = (float) Math.cos(a) * rr, z = (float) Math.sin(a) * rr, y = 1.4f - sp * 2.3f;
            strip(vc, m, x, y, z, x, y - 0.08f, z, 0.018f, scaleAlpha(0xE0000000 | lighten(rgb, 0.8f), k * (1 - sp)));
        }
        ring(vc, m, 1.5f, 0.55f + 0.05f * (float) Math.sin(t * 9), scaleAlpha(0x60000000 | rgb, k));   // light pooling at the feet
    }

    private static void ringZ(Object vc, Object m, float z, float r, int col) throws Exception {
        for (int i = 0; i < 20; i++) {
            double a0 = i * Math.PI / 10, a1 = (i + 1) * Math.PI / 10;
            float x0 = (float) Math.cos(a0) * r, y0 = (float) Math.sin(a0) * r, x1 = (float) Math.cos(a1) * r, y1 = (float) Math.sin(a1) * r;
            quad(vc, m, new float[] { x0 * 0.92f, y0 * 0.92f, z }, new float[] { x1 * 0.92f, y1 * 0.92f, z }, new float[] { x1, y1, z }, new float[] { x0, y0, z }, col);
        }
    }

    // ------------------------------------------------------------------ body poses (PlayerEntityModel.setAngles, on exit)
    private static Field mHead, mBody, mRArm, mLArm, mRLeg, mLLeg;
    /** Poses the player model for player emotes: Kamehameha stance, backflip tuck, spin with arms out, aura power-up. */
    // Each player's arm angles as the model last posed them (right pitch/yaw/roll, left pitch/yaw/roll): the fire hands follow them.
    private static volatile boolean armsWanted;   // set once somebody with flaming hands is drawn; until then nobody's arms are noted
    private static final Map<Object, float[]> armAngles = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    // Slap impact: where and when a slap landed (slapper position + facing); the player in front gets a head snap.
    private static volatile long slapAt; private static volatile double slapX, slapY, slapZ, slapFx, slapFz; private static volatile Object slapFxDone, slapper;
    private static void slapImpact(UUID who, Fx fx, Object state) throws Exception {
        if (slapFxDone == fx) return;
        slapFxDone = fx; slapper = who;
        Class<?> c = state.getClass();
        slapX = c.getField("field_53325").getDouble(state); slapY = c.getField("field_53326").getDouble(state); slapZ = c.getField("field_53327").getDouble(state);
        double b = Math.toRadians(c.getField("field_53446").getFloat(state));
        slapFx = -Math.sin(b); slapFz = Math.cos(b);
        slapAt = System.currentTimeMillis();
        try {   // a sharp smack, louder the closer you are
            Object me = fPlayer.get(client);
            double d = me == null ? 0 : Math.hypot((Double) Refl.method(me, "method_23317").invoke(me) - slapX, (Double) Refl.method(me, "method_23321").invoke(me) - slapZ);
            if (d < 16) {
                ClassLoader cl = state.getClass().getClassLoader();
                Object snd = Class.forName("net.minecraft.class_3417", false, cl).getField("field_14999").get(null);   // ENTITY_PLAYER_ATTACK_KNOCKBACK
                Class<?> inst = Class.forName("net.minecraft.class_1113", false, cl);
                Object ui = Class.forName("net.minecraft.class_1109", false, cl).getMethod("method_4757", Class.forName("net.minecraft.class_3414", false, cl), float.class, float.class)
                        .invoke(null, snd, 1.35f, (float) Math.max(0.15, 1 - d / 16));
                Object sm = Refl.method(client, "method_1483").invoke(client);
                sm.getClass().getMethod("method_4873", inst).invoke(sm, ui);
            }
        } catch (Throwable ignored) {}
    }
    private static void slapHit(Object model, Object state) throws Exception {
        long since = System.currentTimeMillis() - slapAt;
        if (since > 450 || !playerState.isInstance(state)) return;
        Class<?> c = state.getClass();
        double dx = c.getField("field_53325").getDouble(state) - slapX, dz = c.getField("field_53327").getDouble(state) - slapZ;
        double along = dx * slapFx + dz * slapFz, side = Math.abs(dx * slapFz - dz * slapFx);
        if (along < 0.3 || along > 3.2 || side > 1.2 || Math.abs(c.getField("field_53326").getDouble(state) - slapY) > 1.5) return;
        if (mHead == null) return;
        float k = since < 80 ? since / 80f : Math.max(0, 1 - (since - 80) / 370f);   // snap fast, settle slowly
        Object hd = mHead.get(model);
        fYaw.setFloat(hd, fYaw.getFloat(hd) + 0.75f * k); fRoll.setFloat(hd, fRoll.getFloat(hd) + 0.3f * k);
    }

    public static void pose(Object model, Object state) {
        poseEmote(model, state);
        try { if (ready && !failed && slapAt != 0) slapHit(model, state); } catch (Throwable ignored) {}
        if (!armsWanted || failed || !ready || model == null || state == null) return;
        try {
            if (mRArm == null) {
                Class<?> biped = c("class_572");
                mHead = biped.getField("field_3398"); mBody = biped.getField("field_3391"); mRArm = biped.getField("field_3401");
                mLArm = biped.getField("field_27433"); mRLeg = biped.getField("field_3392"); mLLeg = biped.getField("field_3397");
            }
            Object ra = mRArm.get(model), la = mLArm.get(model);
            float[] arm = armAngles.get(state);   // reused per render state (the game reuses its states): no allocation per player per frame
            if (arm == null) armAngles.put(state, arm = new float[6]);
            arm[0] = fPitch.getFloat(ra); arm[1] = fYaw.getFloat(ra); arm[2] = fRoll.getFloat(ra);
            arm[3] = fPitch.getFloat(la); arm[4] = fYaw.getFloat(la); arm[5] = fRoll.getFloat(la);
        } catch (Throwable ignored) {}
    }
    private static void poseEmote(Object model, Object state) {
        if (failed || !ready || model == null || state == null || playing.isEmpty() || !playerState.isInstance(state) || !Hud.b("pets", "emotes", true)) return;
        try {
            Object skin = body.invoke(fSkin.get(state));
            UUID who = whoOf(state, skin == null ? null : texturePath.invoke(skin));
            Fx fx = who == null ? null : playing.get(who);
            if (fx == null || fx.emote < 4) return;
            float t = (System.currentTimeMillis() - fx.start) / 1000f;
            if (t > LENGTH[fx.emote]) return;
            if (mRArm == null) {
                Class<?> biped = c("class_572");
                mHead = biped.getField("field_3398"); mBody = biped.getField("field_3391"); mRArm = biped.getField("field_3401");
                mLArm = biped.getField("field_27433"); mRLeg = biped.getField("field_3392"); mLLeg = biped.getField("field_3397");
            }
            Object ra = mRArm.get(model), la = mLArm.get(model), rl = mRLeg.get(model), ll = mLLeg.get(model), bd = mBody.get(model);
            if (fx.emote == 13 && t >= 0.42f) slapImpact(who, fx, state);
            switch (fx.emote) {
                case 4 -> {   // Kamehameha
                    if (t < KAME_CHARGE) {   // power-up: fists down and out, legs planted wide
                        float in = Math.min(1, t * 5), s = (float) Math.sin(t * 40) * 0.03f;
                        set(ra, 0.2f + s, 0, 0.5f * in); set(la, 0.2f - s, 0, -0.5f * in);
                        set(rl, 0, 0, 0.18f * in); set(ll, 0, 0, -0.18f * in);
                    } else if (t < KAME_FIRE) {   // ka-me-ha-me: side-on (the whole body turns, see transform), both hands cupped at the right hip
                        float in = Math.min(1, (t - KAME_CHARGE) * 4);
                        set(rl, -0.35f * in, 0, 0.25f * in); set(ll, 0.35f * in, 0, -0.25f * in);   // wide stance, front knee forward
                        set(ra, 0.35f * in, 0, 0.12f * in);                                         // right hand back at the hip
                        set(la, -0.45f * in, 0.95f * in, 0.1f * in);                                // left hand reaching across to meet it
                    } else {   // HA! both arms straight out, palms pushed together, braced
                        float out = Math.min(1, (t - KAME_FIRE) * 8);
                        set(ra, -1.5f * out, -0.3f * out, 0); set(la, -1.5f * out, 0.3f * out, 0);
                        set(rl, -0.4f, 0, 0.22f); set(ll, 0.45f, 0, -0.22f);
                        fYaw.setFloat(bd, 0);
                    }
                }
                case 5 -> {   // lightning aura: fists down and out, powering up
                    float s = (float) Math.sin(t * 30) * 0.03f;
                    set(ra, 0.15f + s, 0, 0.45f); set(la, 0.15f - s, 0, -0.45f);
                }
                case 6 -> {   // backflip: arms swing up, knees tucked at the top
                    float k = t / LENGTH[6], tuck = (float) Math.sin(Math.PI * Math.min(1, k * 1.15f));
                    set(ra, -2.8f * tuck, 0, 0.2f); set(la, -2.8f * tuck, 0, -0.2f);
                    set(rl, -1.4f * tuck, 0, 0); set(ll, -1.4f * tuck, 0, 0);
                }
                case 7 -> {   // spin: arms out
                    float k = (float) Math.sin(Math.PI * Math.min(1, t / LENGTH[7]));
                    set(ra, 0, 0, 1.35f * k); set(la, 0, 0, -1.35f * k);
                }
                case 8 -> {   // scuba (h5wk's "Scuba Juke"): right hand pinching the nose, left arm stretched out in
                    // front of the face waving side to side like swimming, knees opening and closing on the beat
                    float e = ease8(t, LENGTH[8]), beat = (float) Math.sin(t * Math.PI * 4), sweep = (float) Math.sin(t * Math.PI * 4);
                    set(ra, -2.25f * e, -0.45f * e, -0.3f * e);
                    set(la, (-2.2f + 0.06f * Math.abs(sweep)) * e, (0.35f + 0.4f * sweep) * e, 0);   // hand up at face height
                    float knee = 0.5f + 0.5f * beat;
                    set(rl, -0.1f * knee * e, -0.15f * knee * e, (0.18f + 0.12f * knee) * e); set(ll, -0.1f * knee * e, 0.15f * knee * e, (-0.18f - 0.12f * knee) * e);
                    Object hd = mHead.get(model); fPitch.setFloat(hd, (0.15f + 0.05f * knee) * e);
                }
                case 9 -> {   // floss: arms swing side to side, crossing in front and behind, hips the other way
                    float e = ease8(t, LENGTH[9]), w = t * 9.5f, sw = (float) Math.sin(w), fb = (float) Math.cos(w * 2);
                    set(ra, 0.45f * fb * e, 0, (0.15f + 0.6f * sw) * e); set(la, -0.45f * fb * e, 0, (-0.15f + 0.6f * sw) * e);
                    fYaw.setFloat(bd, -0.3f * sw * e);
                    set(rl, 0, 0, -0.12f * sw * e); set(ll, 0, 0, -0.12f * sw * e);
                }
                case 10 -> {   // handshake: right arm out in front, shaking up and down
                    float e = ease8(t, LENGTH[10]), shake = t > 0.3f && t < LENGTH[10] - 0.3f ? (float) Math.sin(t * 16) * 0.16f : 0;
                    set(ra, (-1.35f + shake) * e, -0.15f * e, 0.05f * e);
                    set(la, 0.1f * e, 0, -0.08f * e);
                }
                case 11 -> {   // salute
                    float e = ease8(t, LENGTH[11]);
                    set(ra, -2.05f * e, -0.95f * e, 0.15f * e);
                }
                case 12 -> {   // clap: arms forward, hands meeting fast
                    float e = ease8(t, LENGTH[12]), c = 0.5f + 0.38f * (float) Math.sin(t * 15);
                    set(ra, -1.25f * e, -c * e, 0); set(la, -1.25f * e, c * e, 0);
                }
                case 13 -> {   // slap: right hand up at shoulder height, wound out to the side, then whipped flat across
                    // the front at face height (the impact at 0.42 s snaps the head of whoever stands there, see slapHit)
                    float up = Math.min(1, t / 0.2f), out = Math.max(0, Math.min(1, (LENGTH[13] - t) * 3)), e = up * out;
                    float wind = t < 0.3f ? (float) Math.sin(Math.min(1, t / 0.3f) * Math.PI / 2) : 1;
                    float sw = t < 0.34f ? 0 : Math.min(1, (t - 0.34f) / 0.1f);   // 0.1 s, fast
                    set(ra, -1.5f * e, (0.95f * wind - 1.75f * sw) * e, 0);
                    set(la, 0.15f * e, 0, -0.12f * e);
                    fYaw.setFloat(bd, (0.35f * wind - 0.7f * sw) * e);
                }
                case 14 -> {   // dab: snap the head into the left elbow, right arm thrown up and out
                    float e = Math.min(1, t * 6) * Math.max(0, Math.min(1, (LENGTH[14] - t) * 4));
                    set(ra, -2.2f * e, 0, 1.0f * e);
                    set(la, -1.95f * e, 0.95f * e, 0.2f * e);
                    Object hd = mHead.get(model); set(hd, 0.55f * e, 0.45f * e, 0);
                }
                case 15 -> {   // T-pose
                    float e = ease8(t, LENGTH[15]);
                    set(ra, 0, 0, 1.5708f * e); set(la, 0, 0, -1.5708f * e);
                    set(rl, 0, 0, 0); set(ll, 0, 0, 0);
                }
                case 16 -> {   // griddy: arms pump opposite, heels kick up in turn, head down
                    float e = ease8(t, LENGTH[16]), w = (float) Math.sin(t * 10);
                    set(ra, 0.7f * w * e, 0, 0.25f * e); set(la, -0.7f * w * e, 0, -0.25f * e);
                    set(rl, -0.75f * Math.max(0, w) * e, 0, 0.05f * e); set(ll, -0.75f * Math.max(0, -w) * e, 0, -0.05f * e);
                    Object hd = mHead.get(model); fPitch.setFloat(hd, 0.35f * e);
                }
                case 17 -> {   // facepalm
                    float e = ease8(t, LENGTH[17]);
                    set(ra, -2.15f * e, -0.6f * e, 0.15f * e);
                    Object hd = mHead.get(model); set(hd, 0.45f * e, 0, (float) Math.sin(t * 5) * 0.08f * e);
                }
                case 18 -> {   // shrug: palms out, a little lift, head tilt
                    float e = ease8(t, LENGTH[18]), lift = (float) Math.abs(Math.sin(t * 6)) * 0.12f;
                    set(ra, (-0.55f - lift) * e, 0.35f * e, (0.65f + lift) * e); set(la, (-0.55f - lift) * e, -0.35f * e, (-0.65f - lift) * e);
                    Object hd = mHead.get(model); fRoll.setFloat(hd, 0.25f * e);
                }
                case 19 -> {   // wave: right hand up, waving side to side
                    float e = ease8(t, LENGTH[19]);
                    set(ra, -2.75f * e, 0, (0.25f + 0.35f * (float) Math.sin(t * 11)) * e);
                }
                default -> { }
            }
        } catch (Throwable t) { off(t); }
    }
    private static float ease8(float t, float len) { return Math.max(0, Math.min(1, Math.min(t * 4, (len - t) * 4))); }   // in and out over 0.25 s
    private static void set(Object part, float pitch, float yaw, float roll) throws Exception { fPitch.setFloat(part, pitch); fYaw.setFloat(part, yaw); fRoll.setFloat(part, roll); }

    // Lightning aura: flickering arcs crawling around the body and a faint charged shell.
    private static void drawAura(Object entry, Object vc, float t, float age) throws Exception {
        Object m = copy(posMatrix.invoke(entry));
        float fade = Math.min(1, t * 3) * Math.min(1, (LENGTH[5] - t) * 2);
        long seed = (long) (t * 14);   // new arcs 14 times a second
        java.util.Random r = new java.util.Random(seed);
        for (int i = 0; i < 7; i++) {
            float y0 = -0.35f + r.nextFloat() * 1.9f, a0 = r.nextFloat() * 6.283f, rad = 0.42f + r.nextFloat() * 0.18f;
            float px = (float) Math.cos(a0) * rad, pz = (float) Math.sin(a0) * rad, py = y0;
            int col = r.nextInt(3) == 0 ? 0xE0FFF3A0 : 0xE0A8E4FF;
            for (int s = 0; s < 6; s++) {
                float a = a0 + (r.nextFloat() - 0.3f) * 0.9f, ny = py + (r.nextFloat() - 0.5f) * 0.35f;
                float nx = (float) Math.cos(a) * (rad + (r.nextFloat() - 0.5f) * 0.12f), nz = (float) Math.sin(a) * (rad + (r.nextFloat() - 0.5f) * 0.12f);
                strip(vc, m, px, py, pz, nx, ny, nz, 0.022f, scaleAlpha(col, fade));
                strip(vc, m, px, py, pz, nx, ny, nz, 0.07f, scaleAlpha(0x406CC8FF, fade));
                px = nx; py = ny; pz = nz; a0 = a;
            }
        }
        float pulse = 0.5f + 0.5f * (float) Math.sin(age * 0.8);
        for (int i = 0; i < 3; i++) {
            float y = -0.2f + i * 0.75f;
            ring(vc, m, y, 0.55f + pulse * 0.05f, scaleAlpha(0x2266B8FF, fade));
        }
    }

    private static int scaleAlpha(int argb, float k) { return (Math.round(((argb >>> 24) & 255) * Math.max(0, Math.min(1, k))) << 24) | (argb & 0xFFFFFF); }

    // ------------------------------------------------------------------ geometry for the lightning layer (quads, position + colour)
    private static void v(Object vc, Object m, float x, float y, float z, int argb) throws Exception {
        color.invoke(vertex.invoke(vc, m, x, y, z), argb);
    }
    private static void quad(Object vc, Object m, float[] a, float[] b, float[] c, float[] d, int col) throws Exception {
        v(vc, m, a[0], a[1], a[2], col); v(vc, m, b[0], b[1], b[2], col); v(vc, m, c[0], c[1], c[2], col); v(vc, m, d[0], d[1], d[2], col);
        v(vc, m, d[0], d[1], d[2], col); v(vc, m, c[0], c[1], c[2], col); v(vc, m, b[0], b[1], b[2], col); v(vc, m, a[0], a[1], a[2], col);   // both sides
    }
    // A thin glowing segment: two crossed ribbons.
    private static void strip(Object vc, Object m, float x0, float y0, float z0, float x1, float y1, float z1, float w, int col) throws Exception {
        quad(vc, m, new float[] { x0 - w, y0, z0 }, new float[] { x0 + w, y0, z0 }, new float[] { x1 + w, y1, z1 }, new float[] { x1 - w, y1, z1 }, col);
        quad(vc, m, new float[] { x0, y0 - w, z0 }, new float[] { x0, y0 + w, z0 }, new float[] { x1, y1 + w, z1 }, new float[] { x1, y1 - w, z1 }, col);
        quad(vc, m, new float[] { x0, y0, z0 - w }, new float[] { x0, y0, z0 + w }, new float[] { x1, y1, z1 + w }, new float[] { x1, y1, z1 - w }, col);
    }
    // An 8-sided tube along -z.
    private static void beam(Object vc, Object m, float len, float r, int col) throws Exception {
        for (int i = 0; i < 8; i++) {
            double a0 = i * Math.PI / 4, a1 = (i + 1) * Math.PI / 4;
            float x0 = (float) Math.cos(a0) * r, y0 = (float) Math.sin(a0) * r, x1 = (float) Math.cos(a1) * r, y1 = (float) Math.sin(a1) * r;
            quad(vc, m, new float[] { x0, y0, 0 }, new float[] { x1, y1, 0 }, new float[] { x1 * 1.15f, y1 * 1.15f, -len }, new float[] { x0 * 1.15f, y0 * 1.15f, -len }, col);
        }
        sphere(vc, m, 0, 0, -len, r * 1.3f, col);
    }
    private static void sphere(Object vc, Object m, float cx, float cy, float cz, float r, int col) throws Exception {
        int la = 6, lo = 10;
        for (int i = 0; i < la; i++) for (int j = 0; j < lo; j++) {
            float[][] p = new float[4][];
            int[][] k = { { i, j }, { i + 1, j }, { i + 1, j + 1 }, { i, j + 1 } };
            for (int q = 0; q < 4; q++) {
                double th = Math.PI * k[q][0] / la, ph = 2 * Math.PI * k[q][1] / lo;
                p[q] = new float[] { cx + (float) (Math.sin(th) * Math.cos(ph) * r), cy + (float) (Math.cos(th) * r), cz + (float) (Math.sin(th) * Math.sin(ph) * r) };
            }
            quad(vc, m, p[0], p[1], p[2], p[3], col);
        }
    }
    private static void ring(Object vc, Object m, float y, float r, int col) throws Exception {
        for (int i = 0; i < 16; i++) {
            double a0 = i * Math.PI / 8, a1 = (i + 1) * Math.PI / 8;
            float x0 = (float) Math.cos(a0) * r, z0 = (float) Math.sin(a0) * r, x1 = (float) Math.cos(a1) * r, z1 = (float) Math.sin(a1) * r;
            quad(vc, m, new float[] { x0, y - 0.04f, z0 }, new float[] { x1, y - 0.04f, z1 }, new float[] { x1, y + 0.04f, z1 }, new float[] { x0, y + 0.04f, z0 }, col);
        }
    }

    // Matrix calls by name (all-float args). The Method is looked up once per class/name/arity: getMethod on every
    // translate/rotate/scale was a public-method search plus a Method copy, dozens of times per cosmetic per frame.
    private static final Map<Class<?>, Map<String, Method[]>> CALLS = new java.util.concurrent.ConcurrentHashMap<>();
    private static Object call(Object target, String name, Object... args) throws Exception {
        Method[] byArity = CALLS.computeIfAbsent(target.getClass(), k -> new java.util.concurrent.ConcurrentHashMap<>()).computeIfAbsent(name, k -> new Method[6]);
        Method m = args.length < byArity.length ? byArity[args.length] : null;
        if (m == null) {
            Class<?>[] types = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++) types[i] = float.class;
            m = Refl.method(target, name, types);
            if (args.length < byArity.length) byArity[args.length] = m;
        }
        return m.invoke(target, args);
    }

    // The bunny texture for a variant, registered with Minecraft the first time it is drawn.
    private static Object layer(int variant) throws Exception {
        Object l = layers.get(variant);
        if (l != null) return l;
        String name = VARIANTS[variant];
        try (InputStream in = Pets.class.getResourceAsStream("/orbit/pets/bunny_" + name + ".png")) {
            if (in == null) throw new IllegalStateException("missing bunny texture " + name);
            Object id = identifier.invoke(null, "orbit", "pets/bunny_" + name);
            Supplier<String> label = () -> "Orbit bunny " + name;
            register.invoke(textureManager.invoke(client), id, backedTexture.newInstance(label, read.invoke(null, in)));
            l = cutout.invoke(null, id);
            layers.put(variant, l);
            System.out.println("[Orbit] bunny " + name + " loaded");
            return l;
        }
    }

    private static Class<?> c(String n) throws ClassNotFoundException { return Class.forName("net.minecraft." + n, false, cl); }

    private static synchronized void init(ClassLoader loader) throws Exception {
        if (ready) return;
        cl = loader;
        Class<?> mc = c("class_310"), part = c("class_630"), stack = c("class_4587"), entry = c("class_4587$class_4665"), vcClass = c("class_4588");
        Class<?> ident = c("class_2960"), image = c("class_1011"), layers = c("class_12249"), queue = c("class_11785"), layerClass = c("class_1921");
        Class<?> m4c = Class.forName("org.joml.Matrix4fc", false, cl), m4 = Class.forName("org.joml.Matrix4f", false, cl);
        customIface = c("class_11659$class_11660");
        playerState = c("class_10055");
        client = mc.getMethod("method_1551").invoke(null);
        fPlayer = mc.getField("field_1724"); fScreen = mc.getField("field_1755"); fOptions = mc.getField("field_1690");
        options = fOptions.get(client);
        Class<?> persp = c("class_5498");
        perspective3rd = persp.getField("field_26665").get(null);
        perspFront = persp.getField("field_26666").get(null);   // THIRD_PERSON_FRONT: dances face the camera
        getPersp = c("class_315").getMethod("method_31044"); setPersp = c("class_315").getMethod("method_31043", persp);
        textureManager = mc.getMethod("method_1531");
        register = c("class_1060").getMethod("method_4616", ident, c("class_1044"));
        backedTexture = c("class_1043").getConstructor(Supplier.class, image);
        read = image.getMethod("method_4309", InputStream.class);
        newImage = image.getConstructor(int.class, int.class, boolean.class);
        setColor = image.getMethod("method_61941", int.class, int.class, int.class);
        identifier = ident.getMethod("method_60655", String.class, String.class);
        cutout = layers.getMethod("method_75994", ident);
        emissive = layers.getMethod("method_76002", ident);   // entityTranslucentEmissive: full-bright, alpha-blended
        lightningLayer = layers.getMethod("method_76003").invoke(null);
        submitCustom = queue.getMethod("method_73483", stack, layerClass, customIface);
        matrixStack = stack.getConstructor();
        peek = stack.getMethod("method_23760");
        copyEntry = entry.getMethod("method_66521", entry);
        posMatrix = entry.getMethod("method_23761"); normMatrix = entry.getMethod("method_23762");
        matrix4 = m4.getConstructor(); matrixSet = m4.getMethod("set", m4c);   // new Matrix4f().set(src): a copy we can turn freely
        vertex = vcClass.getMethod("method_22918", m4c, float.class, float.class, float.class);
        color = vcClass.getMethod("method_39415", int.class);
        renderPart = part.getMethod("method_22698", stack, vcClass, int.class, int.class);
        resetPart = part.getMethod("method_41923");
        getChild = part.getMethod("method_32086", String.class);
        fPitch = part.getField("field_3654"); fYaw = part.getField("field_3675"); fRoll = part.getField("field_3674");
        overlayUv = c("class_4608").getField("field_21444").get(null);
        Object models = mc.getMethod("method_31974").invoke(client);
        rabbitRoot = c("class_5599").getMethod("method_32072", c("class_5601")).invoke(models, c("class_5602").getField("field_27590").get(null));
        head = getChild.invoke(rabbitRoot, "head");
        ears0 = getChild.invoke(head, "left_ear"); ears1 = getChild.invoke(head, "right_ear");
        lFront = getChild.invoke(rabbitRoot, "left_front_leg"); rFront = getChild.invoke(rabbitRoot, "right_front_leg");
        lHaunch = getChild.invoke(rabbitRoot, "left_haunch"); rHaunch = getChild.invoke(rabbitRoot, "right_haunch");
        tail = getChild.invoke(rabbitRoot, "tail");
tVertex = vertex;   // vertex(Matrix4fc, x, y, z)
        tTexture = vcClass.getMethod("method_22913", float.class, float.class);
        tOverlay = vcClass.getMethod("method_22922", int.class);
        tLight = vcClass.getMethod("method_60803", int.class);
        tNormal = vcClass.getMethod("method_60831", entry, float.class, float.class, float.class);
        Vtx.vertex = vertex; Vtx.color = color; Vtx.texture = tTexture; Vtx.overlay = tOverlay; Vtx.light = tLight; Vtx.normal = tNormal;   // the fast path
        fId = playerState.getField("field_53528"); fSkin = playerState.getField("field_53520"); fSneak = playerState.getField("field_53410");
        Class<?> textures = c("class_8685"), asset = c("class_12079$class_12081");
        body = textures.getMethod("comp_1626"); texturePath = asset.getMethod("comp_3627");
        getId = c("class_1297").getMethod("method_5628"); setPitch = c("class_1297").getMethod("method_36457", float.class); getUuid = c("class_1297").getMethod("method_5667");
        keyCode = c("class_11908").getMethod("comp_4795");
        ready = true;
        if (FORCE != null) relay();
        System.out.println("[Orbit] pets ready");
    }

    private static Object copy(Object src) throws Exception { Object m = matrix4.newInstance(); matrixSet.invoke(m, src); return m; }

    // One drawing error used to switch off every cosmetic and emote for the session (a friend then saw nobody's emotes).
    // Now errors are logged and skipped; only a flood of them (something truly broken) turns pets off.
    private static int errors;
    private static long errorsSince;
    private static void off(Throwable t) {
        if (failed) return;
        long now = System.currentTimeMillis();
        if (now - errorsSince > 60_000) { errorsSince = now; errors = 0; }
        if (++errors <= 3) { System.out.println("[Orbit] pets error (skipped): " + t); if (errors == 1) t.printStackTrace(System.out); }
        if (errors < 300) return;
        failed = true;
        wheel = false;
        System.out.println("[Orbit] pets off after repeated errors: " + t);
    }
}
