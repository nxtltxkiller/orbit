package orbit.agent;

import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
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
import java.util.function.Supplier;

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
    // Animated capes: frame count (textures <id>_0.png ...). Must match frames in scripts/make-hd-capes.js.
    // Milliseconds per frame: storms flicker fast, the serpent and the blossoms move slowly, the stamp holds.
    // The 15 redesigned capes (scripts/make-legacy-capes.js) all move gently at the pack's 110 ms; serpent and the stamp keep theirs.
    static final Map<String, Integer> FRAME_MS = new java.util.HashMap<>(Map.of("serpent", 150, "jobapp", 260));
    static final Map<String, Integer> FRAMES = new java.util.HashMap<>(Map.of("lightning", 12, "inferno", 12, "nebula", 12, "cyber", 12, "bloodmoon", 12, "serpent", 12, "trapper", 12, "sakura", 12, "dragon", 12, "jobapp", 12));
    static {   // base capes: the frame count comes from their sprite sheet when there is one (redesigns can add frames)
        for (String b : BASE) { int n = sheetFrames(b); if (n > 1) { FRAMES.put(b, n); FRAME_MS.putIfAbsent(b, 110); } }
    }
    static {   // pack capes are live too: pack.txt lines are "<id> <frames>"
        try (InputStream in = Capes.class.getResourceAsStream("/orbit/capes/pack.txt")) {
            if (in != null) for (String l : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                String[] p = l.trim().split("\\s+", 3);
                if (p.length >= 2) { FRAMES.put(p[0], Integer.parseInt(p[1])); FRAME_MS.put(p[0], 110); }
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
    private static Method texturePath, getWidth, getHeight, getColor, read, body, model, secure, profile, identifier, client, textureManager, register;
    private static MethodHandle bodyH, pathH, profileH;   // hot getters as exact (Object)Object handles
    private static MethodHandle getter(Method m) throws IllegalAccessException { return MethodHandles.publicLookup().unreflect(m).asType(MethodType.methodType(Object.class, Object.class)); }
    private static Constructor<?> skinTextures, assetInfo, backedTexture;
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
            // is kept for 40 ms per (entry, textures) pair. Animated capes step every ~90 ms, so they still animate.
            long now = System.nanoTime();
            int h = (System.identityHashCode(textures) * 31 + System.identityHashCode(entry)) & (MEMO - 1);
            if (mTex[h] == textures && mEntry[h] == entry && now - mAt[h] < 40_000_000L) return mOut[h];
            Object out = apply0(entry, textures);
            mTex[h] = textures; mEntry[h] = entry; mOut[h] = out; mAt[h] = now;
            return out;
        } finally { Cost.end("capes", c0); }
    }
    private static final int MEMO = 32;
    private static final Object[] mTex = new Object[MEMO], mEntry = new Object[MEMO], mOut = new Object[MEMO];
    private static final long[] mAt = new long[MEMO];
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
            int frames = Hud.lite() ? 0 : FRAMES.getOrDefault(capeOf(skinId), 0);   // Lite: the still cape
            Object done = frames == 0 ? swapped.get(textures) : null;
            if (done != null) return done == NONE ? textures : done;
            Marker m = skin == null ? null : markers.get(skinId);
            if (force != null && java.util.Arrays.asList(CAPES).contains(force)) { m = new Marker(java.util.Arrays.asList(CAPES).indexOf(force), null); frames = FRAMES.getOrDefault(force, 0); }
            if (m == null) return textures;   // not an Orbit skin (or not downloaded yet: ask again next frame)
            String cape = CAPES[m.index];
            if (frames > 0) {   // animated: one texture per frame, ~12 frames a second, each frame's SkinTextures kept
                if (RARE.contains(cape) && force == null && !signed(entry, cape, m.sig)) return textures;
                int f = (int) ((System.currentTimeMillis() / FRAME_MS.getOrDefault(cape, 90)) % frames);   // each cape at its own pace
                final int n = frames;
                Object[] per = animated.computeIfAbsent(textures, k -> new Object[n]);
                if (per[f] == null) {
                    Object a = asset(cape + "_" + f);
                    if (a == null) return textures;
                    per[f] = skinTextures.newInstance(skin, a, a, model.invoke(textures), secure.invoke(textures));
                }
                return per[f];
            }
            if (RARE.contains(cape) && force == null && !signed(entry, cape, m.sig)) {
                swapped.put(textures, NONE);
                return textures;
            }
            Object asset = asset(cape);
            if (asset == null) return textures;
            Object out = skinTextures.newInstance(skin, asset, asset, model.invoke(textures), secure.invoke(textures));
            swapped.put(textures, out);
            return out;
        } catch (Throwable t) {
            off(t);
            return textures;
        }
    }

    private static final Map<Object, Object[]> animated = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Map<String, Object>> picked = Collections.synchronizedMap(new WeakHashMap<>());
    private static Object withCape(Object textures, Object skin, String cape) throws Exception {
        int frames = Hud.lite() ? 0 : FRAMES.getOrDefault(cape, 0);
        String key = frames > 0 ? cape + "_" + (int) ((System.currentTimeMillis() / FRAME_MS.getOrDefault(cape, 90)) % frames) : cape;
        Map<String, Object> per = picked.computeIfAbsent(textures, k -> new ConcurrentHashMap<>());
        Object out = per.get(key);
        if (out != null) return out;
        Object a = asset(key);
        if (a == null) return textures;
        out = skinTextures.newInstance(skin, a, a, model.invoke(textures), secure.invoke(textures));
        per.put(key, out);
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
    /** The cape's texture id (registered if needed) and its pixel size, for drawing it in the Wardrobe; null if not ready. */
    static Object textureId(String cape) { if (!ready) return null; asset(cape); return ids.get(cape); }
    static int[] size(String cape) { return sizes.getOrDefault(cape, new int[] { 64, 32 }); }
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

    // The cape's texture, registered with Minecraft the first time a player wears it.
    private static Object asset(String cape) {
        if (broken.contains(cape)) return null;   // cape may be "<id>_<frame>" for animated capes
        Object a = assets.get(cape);
        if (a != null) return a;
        // Textures can only be registered on the render thread. Culling mods call getSkinTextures from their own
        // threads; registering there failed and marked the frame broken for good, so animated capes flickered.
        if (!"Render thread".equals(Thread.currentThread().getName())) return null;
        try {
            byte[] png = png(cape);
            if (png == null) return null;   // its sprite sheet is still being cut (a background thread): next frame
            sizes.put(cape, new int[] { java.nio.ByteBuffer.wrap(png, 16, 4).getInt(), java.nio.ByteBuffer.wrap(png, 20, 4).getInt() });   // PNG IHDR width, height
            Object id = identifier.invoke(null, "orbit", "capes/" + cape);
            ids.put(cape, id);
            Supplier<String> name = () -> "Orbit cape " + cape;   // HD: any multiple of 64x32 works, UVs are normalised
            Object tex = backedTexture.newInstance(name, read.invoke(null, new java.io.ByteArrayInputStream(png)));
            register.invoke(textureManager.invoke(client.invoke(null)), id, tex);
            a = assetInfo.newInstance(id, id);
            assets.put(cape, a);
            System.out.println("[Orbit] cape " + cape + " loaded");
            return a;
        } catch (Throwable t) {
            if (t instanceof IllegalStateException) broken.add(cape);   // only a missing file is final
            System.out.println("[Orbit] cape " + cape + " failed: " + t);
            return null;
        }
    }

    // ------------------------------------------------------------------ sprite sheets
    // Animated capes ship as one sheet per cape, frames stacked top to bottom (<id>.sheet.png, glow: <id>.glow-sheet.png,
    // packed by scripts/cape-sheets.js at build time). A frame is cut out on a background thread the first time the cape is
    // seen (decoding a 768x4608 sheet on the render thread would hitch), then served as PNG bytes like a loose file.
    private static final Map<String, byte[][]> cut = new ConcurrentHashMap<>();
    private static final Set<String> cutting = ConcurrentHashMap.newKeySet();
    private static final java.util.regex.Pattern FRAME = java.util.regex.Pattern.compile("(.+)_(\\d+)(_glow)?");

    /** A cape texture's PNG ("<id>", "<id>_<f>", "<id>_<f>_glow", "<id>_glow"): null while its sheet is being cut. Throws IllegalStateException if it doesn't exist. */
    static byte[] png(String name) throws java.io.IOException {
        try (InputStream in = Capes.class.getResourceAsStream("/orbit/capes/" + name + ".png")) {
            if (in != null) return in.readAllBytes();   // a loose file (stills, and frames in a dev build)
        }
        java.util.regex.Matcher m = FRAME.matcher(name);
        if (!m.matches()) throw new IllegalStateException("missing texture");
        String sheet = m.group(1) + (m.group(3) != null ? ".glow-sheet" : ".sheet");
        byte[][] frames = cut.get(sheet);
        if (frames == null) {
            if (Capes.class.getResource("/orbit/capes/" + sheet + ".png") == null) throw new IllegalStateException("missing texture");
            if (cutting.add(sheet)) {
                Thread t = new Thread(() -> {
                    try { cut.put(sheet, cutSheet(sheet)); }
                    catch (Throwable e) { cut.put(sheet, new byte[0][]); System.out.println("[Orbit] cape sheet " + sheet + " failed: " + e); }
                }, "Orbit cape sheet");
                t.setDaemon(true);
                t.start();
            }
            return null;
        }
        int f = Integer.parseInt(m.group(2));
        if (f >= frames.length) throw new IllegalStateException("missing texture");
        return frames[f];
    }
    private static byte[][] cutSheet(String sheet) throws java.io.IOException {
        java.awt.image.BufferedImage all;
        try (InputStream in = Capes.class.getResourceAsStream("/orbit/capes/" + sheet + ".png")) { all = javax.imageio.ImageIO.read(in); }
        int w = all.getWidth(), h = w / 2, n = all.getHeight() / h;
        byte[][] out = new byte[n][];
        for (int i = 0; i < n; i++) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(all.getSubimage(0, i * h, w, h), "png", bo);
            out[i] = bo.toByteArray();
        }
        return out;
    }
    /** Frames in a cape's sheet, from the PNG header alone (0 = no sheet: a still cape). */
    static int sheetFrames(String id) {
        try (InputStream in = Capes.class.getResourceAsStream("/orbit/capes/" + id + ".sheet.png")) {
            if (in == null) return 0;
            byte[] hd = in.readNBytes(24);
            int w = java.nio.ByteBuffer.wrap(hd, 16, 4).getInt(), h = java.nio.ByteBuffer.wrap(hd, 20, 4).getInt();
            return w > 0 ? h / (w / 2) : 0;
        } catch (Exception e) { return 0; }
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
        read = image.getMethod("method_4309", InputStream.class);
        body = textures.getMethod("comp_1626");
        model = textures.getMethod("comp_1629");
        secure = textures.getMethod("comp_1630");
        skinTextures = textures.getConstructor(asset, asset, asset, skinType, boolean.class);
        profile = entry.getMethod("method_2966");
        bodyH = getter(body); pathH = getter(texturePath); profileH = getter(profile);
        identifier = ident.getMethod("method_60655", String.class, String.class);
        assetInfo = info.getConstructor(ident, ident);
        backedTexture = backed.getConstructor(Supplier.class, image);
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
