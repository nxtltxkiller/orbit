package orbit.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Signed relay messages. Every Orbit install has its own Ed25519 key (~/.orbit/relay-key). Each message it posts on
 * the public relay ends in " ~<public key> <signature>" (base64url), the signature over everything before that.
 * Readers drop unsigned messages, check the signature and pin the first key heard for a player's UUID
 * (~/.orbit/relay-pins, "uuid key last-seen-ms"), so nobody else can post emotes, clothes, SR or playtime under it.
 * A pin whose key hasn't been heard for 30 days expires, so a forger who grabbed a UUID first doesn't hold it forever.
 *
 * ponytail: trust on first use. Tie UUIDs to Mojang session tokens (needs a server) if that ever matters.
 */
final class Relay {
    private Relay() {}

    private static final Path DIR = Path.of(System.getProperty("user.home"), ".orbit");
    private static final Path KEY = DIR.resolve("relay-key"), PINS = DIR.resolve("relay-pins");
    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DEC = Base64.getUrlDecoder();
    private static PrivateKey priv;
    private static String pub;
    static final long PIN_TTL = 30L * 24 * 3_600_000;   // a pin unheard for this long gives way to a new key
    private record Pin(String key, long seen) {}
    private static final Map<String, Pin> pins = new ConcurrentHashMap<>();
    private static boolean pinsRead;
    static long now = -1;   // test clock (-1 = the real one)
    private static long now() { return now >= 0 ? now : System.currentTimeMillis(); }

    private static synchronized void keys() throws Exception {
        if (priv != null) return;
        KeyFactory kf = KeyFactory.getInstance("Ed25519");
        try {
            String[] p = Files.readString(KEY).trim().split("\\s+");
            priv = kf.generatePrivate(new PKCS8EncodedKeySpec(DEC.decode(p[0])));
            pub = p[1];
            return;
        } catch (Exception missing) { /* first run: make one */ }
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        priv = kp.getPrivate();
        pub = ENC.encodeToString(kp.getPublic().getEncoded());
        Files.createDirectories(DIR);
        Files.writeString(KEY, ENC.encodeToString(priv.getEncoded()) + " " + pub + "\n");
    }

    /** payload + " ~pub sig". On any failure the payload goes out unsigned (readers treat it like an old Orbit's). */
    static String sign(String payload) {
        try {
            keys();
            Signature s = Signature.getInstance("Ed25519");
            s.initSign(priv);
            s.update(payload.getBytes(StandardCharsets.UTF_8));
            return payload + " ~" + pub + " " + ENC.encodeToString(s.sign());
        } catch (Throwable t) { System.out.println("[Orbit] relay message not signed: " + t); return payload; }
    }

    /**
     * The payload of a relay message if it is signed and may be trusted, else null. pinned = the message speaks for
     * the UUID it starts with (emote, clothes, SR, playtime); false for kill effects, which name the victim.
     */
    static String open(String message, boolean pinned) {
        int at = message.lastIndexOf(" ~");
        if (at < 0) return null;   // unsigned: never trusted
        String payload = message.substring(0, at);
        String[] ks = message.substring(at + 2).split(" ");
        if (ks.length != 2) return null;
        try {
            PublicKey k = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(DEC.decode(ks[0])));
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(k);
            s.update(payload.getBytes(StandardCharsets.UTF_8));
            if (!s.verify(DEC.decode(ks[1]))) return null;
        } catch (Exception bad) { return null; }
        if (!pinned) return payload;
        if (payload.length() < 32) return null;
        return pin(payload.substring(0, 32), ks[0]) ? payload : null;
    }

    /** True if key may speak for uuid: no pin yet, the pinned key, or the old pin expired. Saves the change. */
    private static synchronized boolean pin(String uuid, String key) {
        readPins();
        long t = now();
        Pin had = pins.get(uuid);
        if (had != null && !had.key.equals(key) && t - had.seen < PIN_TTL) return false;   // someone else's key for this player
        boolean save = had == null || !had.key.equals(key) || t - had.seen > 24 * 3_600_000L;   // last-seen written at most daily
        pins.put(uuid, new Pin(key, t));
        if (save) savePins();
        return true;
    }

    private static synchronized void readPins() {
        if (pinsRead) return;
        pinsRead = true;
        long t = now();
        try {
            for (String l : Files.readAllLines(PINS)) {
                String[] p = l.trim().split(" ");
                if (p.length >= 2) pins.put(p[0], new Pin(p[1], p.length > 2 ? Long.parseLong(p[2]) : t));   // older pins (no time): 30 days from now
            }
        } catch (Exception none) { /* no pins yet */ }
    }
    private static synchronized void savePins() {
        try {
            Files.createDirectories(DIR);
            StringBuilder b = new StringBuilder();
            long t = now();
            for (Map.Entry<String, Pin> e : pins.entrySet()) if (t - e.getValue().seen < PIN_TTL) b.append(e.getKey()).append(' ').append(e.getValue().key).append(' ').append(e.getValue().seen).append('\n');
            Path tmp = PINS.resolveSibling("relay-pins.tmp");
            Files.writeString(tmp, b, StandardCharsets.UTF_8);
            Files.move(tmp, PINS, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) { System.out.println("[Orbit] relay pins not saved: " + e); }
    }

    /** Self-check: java -Duser.home=<temp dir> -cp agent/build orbit.agent.Relay (writes only under that home). */
    public static void main(String[] a) throws Exception {
        if (!System.getProperty("user.home").toLowerCase().contains("temp")) throw new AssertionError("run with -Duser.home=<a temp dir>");
        String u = "0123456789abcdef0123456789abcdef";
        String m = sign(u + " dab");
        if (!m.contains(" ~")) throw new AssertionError("not signed");
        if (!(u + " dab").equals(open(m, true))) throw new AssertionError("own message refused");
        if (open(m.replace(" dab", " slap"), true) != null) throw new AssertionError("tampered payload accepted");
        if (open(u + " dab", true) != null || open("ffffffffffffffffffffffffffffffff dab", true) != null || open(u + " kfxa", false) != null) throw new AssertionError("unsigned accepted");
        // another key for the same uuid: refused while the pin is fresh, accepted once it is 30 days stale
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String p2 = ENC.encodeToString(kp.getPublic().getEncoded());
        Signature s = Signature.getInstance("Ed25519"); s.initSign(kp.getPrivate()); s.update((u + " slap").getBytes(StandardCharsets.UTF_8));
        String forged = u + " slap ~" + p2 + " " + ENC.encodeToString(s.sign());
        if (open(forged, true) != null) throw new AssertionError("second key accepted for a pinned uuid");
        if (open(forged, false) == null) throw new AssertionError("signed unpinned message refused");
        now = System.currentTimeMillis() + PIN_TTL + 1000;
        if (open(forged, true) == null) throw new AssertionError("expired pin still blocks");
        if (open(m, true) != null) throw new AssertionError("old key accepted after the new pin");
        // pins survive a reload
        pins.clear(); pinsRead = false;
        if (open(m, true) != null || open(forged, true) == null) throw new AssertionError("pins not persisted");
        System.out.println("relay self-check ok");
    }
}
