package orbit.agent;

import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Orbit capes, seen by everyone who plays with Orbit and needing no server. The launcher writes a
 * small marker into pixels of the player's skin that Minecraft never draws (see src/capes.js); here
 * the agent reads it from every skin the game downloads (PlayerSkinTextureDownloader.registerTexture)
 * and swaps the cape in when the game asks a PlayerListEntry for its SkinTextures. Rare capes must
 * carry the Orbit owner's Ed25519 signature over the player's UUID. Any failure leaves the game's
 * own capes alone.
 */
public final class Capes {
    private Capes() {}

    // Same order as CATALOG in src/capes.js: a skin stores the cape's index.
    private static final String[] BASE = { "orbit", "frost", "ember", "void", "founder", "glacier", "aurora",
            "lightning", "trapper", "inferno", "nebula", "cyber", "bloodmoon", "sakura", "dragon", "jobapp", "serpent" };
    // The cape pack (scripts/make-cape-pack.js, /orbit/capes/pack.txt) comes after the hand-made ones. Free for everyone.
    static final String[] CAPES = withPack();
    private static String[] withPack() {
        java.util.List<String> all = new java.util.ArrayList<>(java.util.Arrays.asList(BASE));
        try (InputStream in = Capes.class.getResourceAsStream("/orbit/capes/pack.txt")) {
            if (in != null) for (String l : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) if (!l.isBlank()) all.add(l.trim().split("\\s+")[0]);
        } catch (Exception ignored) {}
        return all.toArray(new String[0]);
    }
    /** "pack-web-crimson" -> "Web Crimson", "lightning" -> "Lightning". */
    static final Map<String, String> NAMES = new java.util.HashMap<>();   // pack display names (3rd column of pack.txt)
    /** True on the Orbit owner's PC: it holds the cape signing key, and that key really is PUBLIC_KEY's private half. */
    private static volatile Boolean owner;
    private static PrivateKey ownerKey;
    static boolean isOwner() {
        if (owner == null) { ownerKey = Boolean.getBoolean("orbit.test.notOwner") ? null : ownerKey(java.nio.file.Path.of(System.getProperty("user.home"), ".orbit-owner", "cape-signing-key.pem")); owner = ownerKey != null; }
        return owner;
    }
    /** The PKCS#8 PEM key in f if it signs something PUBLIC_KEY verifies, else null (missing, empty, garbage, another key). */
    static PrivateKey ownerKey(java.nio.file.Path f) {
        try {
            String pem = java.nio.file.Files.readString(f).replaceAll("-----[A-Z ]+-----", "");
            PrivateKey k = KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Base64.getMimeDecoder().decode(pem)));
            byte[] probe = "orbit-owner-check".getBytes(StandardCharsets.UTF_8);
            Signature s = Signature.getInstance("Ed25519");
            s.initSign(k); s.update(probe);
            byte[] sig = s.sign();
            s = Signature.getInstance("Ed25519");
            s.initVerify(pub()); s.update(probe);
            return s.verify(sig) ? k : null;
        } catch (Throwable t) { return null; }
    }
    private static PublicKey pub() throws Exception {
        if (key == null) key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(PUBLIC_KEY)));
        return key;
    }
    static String pretty(String id) {
        String n = NAMES.get(id);
        if (n != null) return n;
        if ("jobapp".equals(id)) return "Job Cape";
        StringBuilder b = new StringBuilder();
        for (String part : id.replaceFirst("^pack-", "").split("-")) if (!part.isEmpty()) b.append(b.length() > 0 ? " " : "").append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        return b.toString();
    }
    static final Set<String> RARE = Set.of("founder", "glacier", "aurora", "lightning", "trapper", "inferno", "nebula", "cyber", "bloodmoon", "sakura", "dragon", "serpent", "pack-centurion-gold", "pack-ceo-gold");
    static {   // pack.txt lines are "<id> <frames> <display name>"
        try (InputStream in = Capes.class.getResourceAsStream("/orbit/capes/pack.txt")) {
            if (in != null) for (String l : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                String[] p = l.trim().split("\\s+", 3);
                if (p.length == 3) NAMES.put(p[0], p[2].trim());   // display name, e.g. "Crimson Blade"
            }
        } catch (Exception ignored) {}
    }
    static final String PUBLIC_KEY = "MCowBQYDK2VwAyEAOGacD3fcCUNiqyjeKubmV6OBWH25Z4c36zVxAJGqt34=";

    private record Marker(int index, byte[] sig) {}
    private static final Object NONE = new Object();
    private static final Map<Object, Marker> markers = new ConcurrentHashMap<>();                          // skin texture id -> marker
    private static final Map<Object, Object> swapped = Collections.synchronizedMap(new WeakHashMap<>());  // SkinTextures -> with the cape
    private static final Map<String, Object> assets = new ConcurrentHashMap<>();                           // cape id -> texture asset
    private static final Set<String> broken = ConcurrentHashMap.newKeySet();
    private static volatile boolean ready, failed;
    private static Method texturePath, getWidth, getHeight, getColor, body, model, secure, profile, identifier, client, textureManager, register;
    private static MethodHandle bodyH, pathH, profileH;   // hot getters as exact (Object)Object handles
    private static MethodHandle getter(Method m) throws IllegalAccessException { return MethodHandles.publicLookup().unreflect(m).asType(MethodType.methodType(Object.class, Object.class)); }
    private static Constructor<?> skinTextures, assetInfo, backedTexture, newImage;
    private static Method pointer, intBuffer, gpu, encoder, createTexture, createView, write;
    private static Field fTex, fView, fSampler;
    private static Object device, rgba8, smooth;
    private static PublicKey key;

    /** PlayerSkinTextureDownloader.registerTexture(asset, image), on entry: note the skin's marker. */
    public static void seen(Object asset, Object image) {
        if (failed || asset == null || image == null) return;
        try {
            init(asset.getClass().getClassLoader());
            if ((int) getWidth.invoke(image) != 64 || (int) getHeight.invoke(image) != 64) return;   // capes, old skins
            byte[] m = new byte[72], pet = new byte[72];
            for (int i = 0; i < 48; i++) {
                int argb = (int) getColor.invoke(image, i & 7, i >> 3);
                byte[] out = i < 24 ? m : pet;
                int o = (i % 24) * 3;
                out[o] = (byte) (argb >> 16); out[o + 1] = (byte) (argb >> 8); out[o + 2] = (byte) argb;
            }
            Object id = texturePath.invoke(asset);
            Pets.seen(id, pet, image, getColor);
            if (m[0] == 'O' && m[1] == 'R' && m[2] == 'B' && m[3] == 1 && (m[4] & 255) < CAPES.length) {
                markers.put(id, new Marker(m[4] & 255, m[5] == 1 ? Arrays.copyOfRange(m, 6, 70) : null));
            } else {
                markers.remove(id);
            }
        } catch (Throwable t) {
            off(t);
        }
    }

    /** PlayerListEntry.getSkinTextures(), on return: the same textures with the Orbit cape, if any. */
    public static Object apply(Object entry, Object textures) {
        if (failed || textures == null) return textures;
        Thread t = Thread.currentThread();
        if (render == null && "Render thread".equals(t.getName())) render = t;
        if (t != render) return apply0(entry, textures);   // culling-mod threads: the full path, no shared memo
        long c0 = Cost.start();   // Cost's maps are render-thread only
        try {
            // The same player's textures are asked for many times a frame (model, arm, tab list, features): the answer
            // is kept for 40 ms per (entry, textures) pair. A live cape's picture moves on by itself (tick).
            long now = System.nanoTime();
            int h = (System.identityHashCode(textures) * 31 + System.identityHashCode(entry)) & (MEMO - 1);
            if (mTex[h] == textures && mEntry[h] == entry && now - mAt[h] < 40_000_000L) { if (mLive[h] != null) tick(mLive[h]); return mOut[h]; }
            worn = null;
            Object out = apply0(entry, textures);
            Live l = worn == null ? null : live.get(worn);
            mLive[h] = l; if (l != null) tick(l);
            mTex[h] = textures; mEntry[h] = entry; mOut[h] = out; mAt[h] = now;
            return out;
        } finally { Cost.end("capes", c0); }
    }
    private static final int MEMO = 1024;   // was 32: a lobby pushed each other out
    private static final Object[] mTex = new Object[MEMO], mEntry = new Object[MEMO], mOut = new Object[MEMO];
    private static final long[] mAt = new long[MEMO];
    private static final Live[] mLive = new Live[MEMO];
    private static String worn;   // the cape apply0 just answered with (render thread)
    private static Thread render;
    private static Object apply0(Object entry, Object textures) {
        try {
            if (!ready) init(textures.getClass().getClassLoader());
            Object skin = (Object) bodyH.invokeExact(textures);   // MethodHandles: no Method.invoke arg arrays / access checks per call
            Object skinId = skin == null ? null : (Object) pathH.invokeExact(skin);
            UUID who = uuidOf(entry);
            if (skinId != null && !Pets.settled(skinId)) Pets.note(who, skinId);
            int pick = Pets.capeOverride(who);   // a cape picked in the Wardrobe beats the one in the skin
            if (pick >= 0 && pick < CAPES.length && skin != null) {
                String c = CAPES[pick];
                boolean ok = !RARE.contains(c) || (who != null && (who.equals(Pets.me()) ? owns(who, c) : othersOwn(who, c)));
                if (ok) return withCape(textures, skin, c);
            }
            String force = System.getProperty("orbit.capes.force");   // test only: every player wears this cape (read once, was read twice)
            if (markers.isEmpty() && force == null) return textures;
            Object done = swapped.get(textures);
            if (done != null) { if (done == NONE) return textures; worn = capeOf(skinId); return done; }
            Marker m = skin == null ? null : markers.get(skinId);
            if (force != null && java.util.Arrays.asList(CAPES).contains(force)) { m = new Marker(java.util.Arrays.asList(CAPES).indexOf(force), null); }
            if (m == null) return textures;   // not an Orbit skin (or not downloaded yet: ask again next frame)
            String cape = CAPES[m.index];
            if (RARE.contains(cape) && force == null && !signed(entry, cape, m.sig)) {
                swapped.put(textures, NONE);
                return textures;
            }
            Object asset = asset(cape);
            if (asset == null) return textures;
            Object out = skinTextures.newInstance(skin, asset, asset, model.invoke(textures), secure.invoke(textures));
            swapped.put(textures, out);
            worn = cape;
            return out;
        } catch (Throwable t) {
            off(t);
            return textures;
        }
    }

    private static final Map<Object, Map<String, Object>> picked = Collections.synchronizedMap(new WeakHashMap<>());
    private static Object withCape(Object textures, Object skin, String cape) throws Exception {
        Map<String, Object> per = picked.computeIfAbsent(textures, k -> new ConcurrentHashMap<>());
        Object out = per.get(cape);
        if (render == Thread.currentThread()) worn = cape;
        if (out != null) return out;
        Object a = asset(cape);
        if (a == null) return textures;
        out = skinTextures.newInstance(skin, a, a, model.invoke(textures), secure.invoke(textures));
        per.put(cape, out);
        return out;
    }

    // Rare capes this account unlocked: config/orbit/capes.properties (cape=signature, written by the launcher), each signature checked.
    private static java.util.Properties owned;
    private record OwnKey(UUID me, String cape, String sig) {}
    private static final Map<OwnKey, Boolean> ownsOk = new ConcurrentHashMap<>();
    private static long ownedAt, ownedMtime;
    static boolean owns(UUID me, String cape) {
        if (Winter.gated(cape)) return Winter.owns(cape);   // the winter calendar and shop (the owner too, so he sees it work)
        if (!RARE.contains(cape)) return true;
        if (isOwner()) return true;   // the owner has every cape
        if ("pack-centurion-gold".equals(cape) && Playtime.hours() >= 100) return true;   // playtime reward
        if ("pack-ceo-gold".equals(cape) && Staff.role(me) != null) return true;   // Orbit staff
        try {
            String sig = ownedSig(cape);
            if (sig == null || me == null) return false;
            return verifies(me, cape, sig);
        } catch (Throwable t) { return false; }
    }
    /** This account's signature for a rare cape, from config/orbit/capes.properties (null if it has none). */
    private static String ownedSig(String cape) throws Exception {
            if (owned == null || System.currentTimeMillis() - ownedAt > 5000) {   // re-parsed only when the launcher rewrote it
                java.nio.file.Path f = java.nio.file.Path.of("config", "orbit", "capes.properties");
                long m = java.nio.file.Files.exists(f) ? java.nio.file.Files.getLastModifiedTime(f).toMillis() : 0;
                if (owned == null || m != ownedMtime) {
                    java.util.Properties p = new java.util.Properties();
                    if (m != 0) try (InputStream in = java.nio.file.Files.newInputStream(f)) { p.load(in); }
                    owned = p; ownedMtime = m;
                }
                ownedAt = System.currentTimeMillis();
            }
            return owned.getProperty(cape);
    }
    private static boolean verifies(UUID me, String cape, String sig) {
        try {
            // An Ed25519 verify is ~700 us; this runs for every getSkinTextures (first-person arm, tab list, every frame).
            OwnKey k = new OwnKey(me, cape, sig);   // record key, not a 3-part string concat per frame
            Boolean ok = ownsOk.get(k);
            if (ok != null) return ok;
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(pub());
            s.update(("orbit-cape:" + me.toString().replace("-", "") + ":" + cape).getBytes(StandardCharsets.UTF_8));
            ok = s.verify(java.util.Base64.getDecoder().decode(sig));
            if (ownsOk.size() > 4096) ownsOk.clear();   // relay capesig messages land here too: keep it bounded
            ownsOk.put(k, ok);
            return ok;
        } catch (Throwable t) { return false; }
    }

    // Rare capes other players picked in the Wardrobe (relay "cos"): only drawn with the owner's signature for that
    // player's UUID, sent alongside as "<uuid> capesig <cape> <base64 sig>" (older Orbits ignore that message).
    private record RelayKey(UUID who, String cape) {}
    private static final Set<RelayKey> relayOwned = ConcurrentHashMap.newKeySet();
    /** A relay capesig message: remembered only if the owner's signature checks out. */
    static void relaySig(UUID who, String cape, String sig) {
        if (who != null && RARE.contains(cape) && verifies(who, cape, sig)) relayOwned.add(new RelayKey(who, cape));
    }
    /** Another player may wear this rare cape: owner-signed for their UUID, staff (by UUID) for the CEO cape; Centurion is self-reported playtime. */
    static boolean othersOwn(UUID who, String cape) {
        if ("pack-centurion-gold".equals(cape)) return true;   // ponytail: playtime is self-reported on the relay anyway, nothing to verify
        if ("pack-ceo-gold".equals(cape) && Staff.role(who) != null) return true;
        return relayOwned.contains(new RelayKey(who, cape));
    }
    /** The signature to publish for our own rare cape (null if it needs none or we have none). */
    static String sigFor(UUID me, String cape) {
        if (me == null || !RARE.contains(cape) || "pack-centurion-gold".equals(cape) || "pack-ceo-gold".equals(cape)) return null;
        try {
            if (isOwner()) {
                Signature s = Signature.getInstance("Ed25519");
                s.initSign(ownerKey);
                s.update(("orbit-cape:" + me.toString().replace("-", "") + ":" + cape).getBytes(StandardCharsets.UTF_8));
                return Base64.getEncoder().encodeToString(s.sign());
            }
            String sig = ownedSig(cape);
            return sig != null && verifies(me, cape, sig) ? sig : null;
        } catch (Throwable t) { return null; }
    }
    private static final Map<String, Object> ids = new ConcurrentHashMap<>();
    private static final Map<String, int[]> sizes = new ConcurrentHashMap<>();
    /** A half-size still of the cape (registered if needed) and its pixel size, for the Wardrobe's tiles; null if not ready. */
    static Object textureId(String cape) { if (!ready) return null; asset(cape + SMALL); return ids.get(cape + SMALL); }
    static int[] size(String cape) { return sizes.getOrDefault(cape + SMALL, new int[] { 64, 32 }); }
    private static final String SMALL = "_small";
    private record SigKey(UUID uuid, String cape, int sig) {}   // was uuid + ":" + cape + ":" + hash, built per animated frame
    private static final Map<SigKey, Boolean> sigOk = new ConcurrentHashMap<>();
    private static String capeOf(Object skinId) { Marker m = skinId == null ? null : markers.get(skinId); return m == null ? "" : CAPES[m.index]; }

    private static volatile MethodHandle profileId;   // GameProfile.id(): one class, looked up once, as (Object)Object
    private static UUID uuidOf(Object entry) {
        try {
            Object gp = profileH.invokeExact(entry);
            MethodHandle id = profileId;
            if (id == null) { Method m; try { m = Refl.method(gp, "id"); } catch (NoSuchMethodException e) { m = Refl.method(gp, "getId"); } id = getter(m); profileId = id; }
            return (UUID) (Object) id.invokeExact(gp);
        } catch (Throwable t) { return null; }
    }

    private static boolean signed(Object entry, String cape, byte[] sig) throws Exception {
        if (sig == null) return false;
        UUID uuid = uuidOf(entry);
        if (uuid == null) return false;
        SigKey k = new SigKey(uuid, cape, Arrays.hashCode(sig));
        Boolean ok = sigOk.get(k);
        if (ok != null) return ok;
        Signature s = Signature.getInstance("Ed25519");
        s.initVerify(pub());
        s.update(("orbit-cape:" + uuid.toString().replace("-", "") + ":" + cape).getBytes(StandardCharsets.UTF_8));
        boolean v = s.verify(sig);
        sigOk.put(k, v);
        return v;
    }

    // The cape's texture, registered with Minecraft the first time a player wears it. Reading the pictures takes a few
    // tens of milliseconds, so that happens on a thread of its own; the cape shows up a moment later.
    private static Object asset(String cape) {
        Object a = assets.get(cape);
        if (a != null) return a;
        // Textures can only be registered on the render thread; culling mods call getSkinTextures from their own threads.
        if (broken.contains(cape) || !"Render thread".equals(Thread.currentThread().getName())) return null;
        Loaded p = loaded.remove(cape);
        if (p == null) {
            if (loading.add(cape)) loader.execute(() -> {
                try { loaded.put(cape, load(cape)); }
                catch (Throwable t) { broken.add(cape); System.out.println("[Orbit] cape " + cape + " failed: " + t); }
            });
            return null;
        }
        try {
            Object id = register("capes/" + cape, p.still);
            sizes.put(cape, new int[] { p.w, p.h });
            if (p.live != null) {
                p.live.tex = gpu.invoke(textures.get("capes/" + cape));
                if (p.live.glow != null) { glowIds.put(cape, register("capes/" + cape + "_glow", p.live.dark)); p.live.glowTex = gpu.invoke(textures.get("capes/" + cape + "_glow")); p.live.dark = null; }
                live.put(cape, p.live);
            }
            ids.put(cape, id);
            a = assetInfo.newInstance(id, id);
            assets.put(cape, a);
            System.out.println("[Orbit] cape " + cape + " loaded");
            return a;
        } catch (Throwable t) {
            broken.add(cape);
            System.out.println("[Orbit] cape " + cape + " failed: " + t);
            return null;
        }
    }

    // ------------------------------------------------------------------ live capes
    // A cape is <id>.jpg, the whole texture standing still, and (when it moves) <id>.live.jpg: only its front, every
    // frame one under the other, with <id>.glow.jpg: how much of it shines in the dark, half as big, in grey.
    // One texture per cape: the front of the frame that is due is copied into it, for all three sizes it is kept in
    // (mipmaps: without them the fine lines of a cape sparkle from a few blocks away).
    // ponytail: a worn moving cape keeps ~17 MB until the game closes; drop the ones unseen for minutes if lobbies ever fill with them.
    private static final int MIPS = 3, FACE_W = 10, FACE_H = 16;
    static final class Live {
        int frames, w, h, ms, last = -1;
        Object[] face, glow, dark;   // NativeImages, one per size, frames stacked; the glow is half as wide; dark: the glow texture before the first frame
        Object tex, glowTex;         // GpuTextures
    }
    private record Loaded(Object[] still, int w, int h, Live live) {}
    private static final Map<String, Live> live = new ConcurrentHashMap<>();
    private static final Map<String, Loaded> loaded = new ConcurrentHashMap<>();
    private static final Set<String> loading = ConcurrentHashMap.newKeySet();
    private static final Map<String, Object> glowIds = new ConcurrentHashMap<>(), textures = new ConcurrentHashMap<>();
    private static final java.util.concurrent.ExecutorService loader = java.util.concurrent.Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "Orbit capes"); t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); return t; });
    /** Milliseconds per frame; 50 unless said here (the job cape's stamp holds). */
    private static final Map<String, Integer> FRAME_MS = Map.of("jobapp", 260);
    /** The texture with the bright parts of this cape (its first frames may still be on the way), or null: it has none. */
    static Object glowId(String cape) { return glowIds.get(cape); }

    /** Copies the frame that is due into the cape's texture. Render thread. */
    private static void tick(Live l) {
        if (Hud.lite()) return;   // Lite: capes stand still
        int f = (int) (System.currentTimeMillis() / l.ms % l.frames);
        if (f == l.last) return;
        try {
            Object enc = encoder.invoke(device);
            for (int m = 0; m < MIPS; m++) {
                write(enc, l.tex, l.face[m], m, l.w >> m, l.h >> m, f);
                if (l.glow != null) write(enc, l.glowTex, l.glow[m], m, l.w >> m + 1, l.h >> m + 1, f);
            }
            l.last = f;
        } catch (java.lang.reflect.InvocationTargetException inPass) {   // asked for in the middle of a render pass: the next call does it
            if (!(inPass.getCause() instanceof IllegalStateException)) { live.values().remove(l); Arrays.fill(mLive, null); System.out.println("[Orbit] cape stands still: " + inPass.getCause()); }
        } catch (Throwable t) { off(t); }
    }
    private static void write(Object enc, Object tex, Object img, int mip, int w, int h, int f) throws Exception {
        write.invoke(enc, tex, img, mip, 0, w / FACE_W, w / FACE_W, w, h, 0, f * h);   // the front starts one cape pixel in and down
    }
    /** A cape's file: the user's own (config/orbit/capes, only seen on this PC) before Orbit's, which lie next to the jar (agent/x.jar, assets/capes). */
    private static InputStream open(String file) throws java.io.IOException {
        for (java.nio.file.Path dir : new java.nio.file.Path[] { java.nio.file.Path.of("config", "orbit", "capes"), DIR }) if (dir != null && java.nio.file.Files.isRegularFile(dir.resolve(file))) return java.nio.file.Files.newInputStream(dir.resolve(file));
        return Capes.class.getResourceAsStream("/orbit/capes/" + file);
    }
    private static final java.nio.file.Path DIR = dir();
    private static java.nio.file.Path dir() {
        try {
            String d = System.getProperty("orbit.capes.dir");
            return d != null ? java.nio.file.Path.of(d) : java.nio.file.Path.of(Capes.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent().resolveSibling("assets").resolve("capes");
        } catch (Throwable t) { return null; }
    }
    /** Not offered for picking: the cat only where the user's own picture of one replaces ours. */
    static boolean hidden(String cape) { return "pack-cat-white".equals(cape) && !java.nio.file.Files.isRegularFile(java.nio.file.Path.of("config", "orbit", "capes", cape + ".jpg")); }
    private static java.awt.image.BufferedImage picture(String file) throws java.io.IOException {
        try (InputStream in = open(file)) { return in == null ? null : javax.imageio.ImageIO.read(in); }
    }
    private static Loaded load(String name) throws Exception {
        boolean small = name.endsWith(SMALL);
        String cape = small ? name.substring(0, name.length() - SMALL.length()) : name;
        java.awt.image.BufferedImage b = picture(cape + ".jpg");
        if (b == null) throw new java.io.FileNotFoundException(cape + ".jpg");
        int w = b.getWidth(), h = b.getHeight();
        int[] px = b.getRGB(0, 0, w, h, null, 0, w);
        if (small) { px = half(px, w, h); return new Loaded(mips(px, w / 2, h / 2, h / 2), w / 2, h / 2, null); }
        java.awt.image.BufferedImage s = picture(cape + ".live.jpg");
        return new Loaded(mips(px, w, h, h), w, h, s == null ? null : live(cape, s, picture(cape + ".glow.jpg"), w, h));
    }
    private static Live live(String cape, java.awt.image.BufferedImage s, java.awt.image.BufferedImage shine, int tw, int th) throws Exception {
        Live l = new Live();
        l.w = s.getWidth(); l.h = l.w * FACE_H / FACE_W; l.frames = s.getHeight() / l.h; l.ms = FRAME_MS.getOrDefault(cape, 50);
        if (l.w * 64 != tw * FACE_W || l.frames < 2) throw new java.io.IOException("live picture is " + l.w + " wide, the cape " + tw);
        int n = l.h * l.frames;
        int[] face = s.getRGB(0, 0, l.w, n, null, 0, l.w);
        l.face = mips(face, l.w, n, l.h);
        if (shine != null) {   // the shining texture: the picture's own colours, as see-through as it is dull
            int[] glow = half(face, l.w, n), g = shine.getRGB(0, 0, l.w / 2, n / 2, null, 0, l.w / 2);
            for (int i = 0; i < glow.length; i++) glow[i] = glow[i] & 0xFFFFFF | Math.max(0, (g[i] & 255) - 6) << 24;   // 6: JPEG's idea of black
            l.glow = mips(glow, l.w / 2, n / 2, l.h / 2);
            l.dark = mips(new int[tw / 2 * (th / 2)], tw / 2, th / 2, th / 2);
        }
        return l;
    }
    /** Half the size, each pixel the average of four; see-through ones don't tint their neighbours. */
    static int[] half(int[] p, int w, int h) {
        int[] o = new int[w / 2 * (h / 2)];
        for (int y = 0, k = 0; y + 1 < h; y += 2) for (int x = 0; x + 1 < w; x += 2, k++) {
            int a = 0, r = 0, g = 0, b = 0;
            for (int q = 0; q < 4; q++) { int c = p[(y + (q >> 1)) * w + x + (q & 1)], v = c >>> 24; a += v; r += v * (c >> 16 & 255); g += v * (c >> 8 & 255); b += v * (c & 255); }
            if (a > 0) o[k] = (a + 2) / 4 << 24 | (r + a / 2) / a << 16 | (g + a / 2) / a << 8 | (b + a / 2) / a;
        }
        return o;
    }
    /** The picture and its smaller sizes as NativeImages. fh: height of one frame (frames never mix: they halve on their own). */
    private static Object[] mips(int[] p, int w, int h, int fh) throws Exception {
        Object[] out = new Object[MIPS];
        for (int m = 0; m < MIPS; m++, p = m < MIPS ? half(p, w, h) : p, w /= 2, h /= 2) {
            if (fh % (1 << m) != 0) throw new java.io.IOException("frame height " + fh);
            Object img = newImage.newInstance(w, h, false);
            java.nio.IntBuffer to = (java.nio.IntBuffer) intBuffer.invoke(null, pointer.invoke(img), w * h);
            int[] abgr = new int[w * h];
            for (int i = 0; i < abgr.length; i++) { int c = p[i]; abgr[i] = c & 0xFF00FF00 | (c & 255) << 16 | c >> 16 & 255; }
            to.put(abgr);
            out[m] = img;
        }
        return out;
    }
    /** Registers a texture with all its sizes, filtered smoothly; closes the pictures. */
    private static Object register(String path, Object[] mips) throws Exception {
        Object id = identifier.invoke(null, "orbit", path), tex = backedTexture.newInstance("Orbit " + path, 1, 1, true);
        int w = (int) getWidth.invoke(mips[0]), h = (int) getHeight.invoke(mips[0]);
        ((AutoCloseable) fView.get(tex)).close(); ((AutoCloseable) fTex.get(tex)).close();
        Object g = createTexture.invoke(device, "Orbit " + path, 5, rgba8, w, h, 1, MIPS), enc = encoder.invoke(device);   // 5: copy into it, draw from it
        for (int m = 0; m < MIPS; m++) { write.invoke(enc, g, mips[m], m, 0, 0, 0, w >> m, h >> m, 0, 0); ((AutoCloseable) mips[m]).close(); }
        fTex.set(tex, g); fView.set(tex, createView.invoke(device, g)); fSampler.set(tex, smooth);
        register.invoke(textureManager.invoke(client.invoke(null)), id, tex);
        textures.put(path, tex);
        return id;
    }

    private static synchronized void init(ClassLoader cl) throws Exception {
        if (ready) return;
        Class<?> asset = Class.forName("net.minecraft.class_12079$class_12081", false, cl);   // AssetInfo.TextureAsset
        Class<?> image = Class.forName("net.minecraft.class_1011", false, cl);                // NativeImage
        Class<?> textures = Class.forName("net.minecraft.class_8685", false, cl);             // SkinTextures
        Class<?> skinType = Class.forName("net.minecraft.class_7920", false, cl);             // PlayerSkinType
        Class<?> ident = Class.forName("net.minecraft.class_2960", false, cl);                // Identifier
        Class<?> entry = Class.forName("net.minecraft.class_640", false, cl);                 // PlayerListEntry
        Class<?> info = Class.forName("net.minecraft.class_12079$class_10726", false, cl);    // AssetInfo.TextureAssetInfo
        Class<?> backed = Class.forName("net.minecraft.class_1043", false, cl);               // NativeImageBackedTexture
        Class<?> texture = Class.forName("net.minecraft.class_1044", false, cl);              // AbstractTexture
        Class<?> manager = Class.forName("net.minecraft.class_1060", false, cl);              // TextureManager
        Class<?> mc = Class.forName("net.minecraft.class_310", false, cl);                    // MinecraftClient
        texturePath = asset.getMethod("comp_3627");
        getWidth = image.getMethod("method_4307");
        getHeight = image.getMethod("method_4323");
        getColor = image.getMethod("method_61940", int.class, int.class);   // getColorArgb
        body = textures.getMethod("comp_1626");
        model = textures.getMethod("comp_1629");
        secure = textures.getMethod("comp_1630");
        skinTextures = textures.getConstructor(asset, asset, asset, skinType, boolean.class);
        profile = entry.getMethod("method_2966");
        bodyH = getter(body); pathH = getter(texturePath); profileH = getter(profile);
        identifier = ident.getMethod("method_60655", String.class, String.class);
        assetInfo = info.getConstructor(ident, ident);
        backedTexture = backed.getConstructor(String.class, int.class, int.class, boolean.class);
        newImage = image.getConstructor(int.class, int.class, boolean.class);
        pointer = image.getMethod("method_67769");
        intBuffer = Class.forName("org.lwjgl.system.MemoryUtil", false, cl).getMethod("memIntBuffer", long.class, int.class);
        fTex = texture.getDeclaredField("field_56974"); fView = texture.getDeclaredField("field_60597"); fSampler = texture.getDeclaredField("field_63613");
        for (Field f : new Field[] { fTex, fView, fSampler }) f.setAccessible(true);
        gpu = texture.getMethod("method_68004");
        String bz = "com.mojang.blaze3d.";
        Class<?> rs = Class.forName(bz + "systems.RenderSystem", false, cl), dev = Class.forName(bz + "systems.GpuDevice", false, cl), gtex = Class.forName(bz + "textures.GpuTexture", false, cl), fmt = Class.forName(bz + "textures.TextureFormat", false, cl), filter = Class.forName(bz + "textures.FilterMode", false, cl);
        device = rs.getMethod("getDevice").invoke(null);
        encoder = dev.getMethod("createCommandEncoder");
        createTexture = dev.getMethod("createTexture", String.class, int.class, fmt, int.class, int.class, int.class, int.class);
        createView = dev.getMethod("createTextureView", gtex);
        write = encoder.getReturnType().getMethod("writeToTexture", gtex, image, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class);
        rgba8 = fmt.getField("RGBA8").get(null);
        Object samplers = rs.getMethod("getSamplerCache").invoke(null);
        smooth = samplers.getClass().getMethod("method_76521", filter, boolean.class).invoke(samplers, filter.getField("LINEAR").get(null), true);
        client = mc.getMethod("method_1551");
        textureManager = mc.getMethod("method_1531");
        register = manager.getMethod("method_4616", ident, texture);
        pub();
        ready = true;
        System.out.println("[Orbit] capes ready");
    }

    private static void off(Throwable t) {
        failed = true;
        System.out.println("[Orbit] capes off: " + t);
    }
}
