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
 * Readers check the signature and pin the first key heard for a player's UUID (~/.orbit/relay-pins), so once a
 * player has been seen, nobody else can post emotes, clothes, SR or playtime under their UUID. Unsigned messages
 * (older Orbits) are still read for UUIDs that have never been seen signed.
 *
 * ponytail: trust on first use. A forger who posts for a UUID before its owner is ever heard holds that pin;
 * tie UUIDs to Mojang session tokens (needs a server) if that ever matters.
 */
final class Relay {
    private Relay() {}

    private static final Path DIR = Path.of(System.getProperty("user.home"), ".orbit");
    private static final Path KEY = DIR.resolve("relay-key"), PINS = DIR.resolve("relay-pins");
    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DEC = Base64.getUrlDecoder();
    private static PrivateKey priv;
    private static String pub;
    private static final Map<String, String> pins = new ConcurrentHashMap<>();
    private static boolean pinsRead;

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
     * The payload of a relay message if it may be trusted, else null. pinned = the message speaks for the UUID it
     * starts with (emote, clothes, SR, playtime); false for kill effects, which name the victim.
     */
    static String open(String message, boolean pinned) {
        int at = message.lastIndexOf(" ~");
        String payload = at < 0 ? message : message.substring(0, at);
        String uuid = payload.length() >= 32 ? payload.substring(0, 32) : "";
        readPins();
        if (at < 0) return pinned && pins.containsKey(uuid) ? null : payload;   // unsigned: only for UUIDs never seen signed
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
        String had = pins.putIfAbsent(uuid, ks[0]);
        if (had == null) savePin(uuid, ks[0]);
        else if (!had.equals(ks[0])) return null;   // someone else's key for this player
        return payload;
    }

    private static synchronized void readPins() {
        if (pinsRead) return;
        pinsRead = true;
        try { for (String l : Files.readAllLines(PINS)) { String[] p = l.trim().split(" "); if (p.length == 2) pins.putIfAbsent(p[0], p[1]); } }
        catch (Exception none) { /* no pins yet */ }
    }
    private static synchronized void savePin(String uuid, String key) {
        try {
            Files.createDirectories(DIR);
            Files.writeString(PINS, uuid + " " + key + "\n", StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception e) { System.out.println("[Orbit] relay pin not saved: " + e); }
    }

    /** Self-check: java -cp agent/build orbit.agent.Relay (writes nothing outside a temp home). */
    public static void main(String[] a) {
        String m = sign("0123456789abcdef0123456789abcdef dab");
        if (!m.contains(" ~")) throw new AssertionError("not signed");
        if (!"0123456789abcdef0123456789abcdef dab".equals(open(m, true))) throw new AssertionError("own message refused");
        if (open(m.replace(" dab", " slap"), true) != null) throw new AssertionError("tampered payload accepted");
        if (open("0123456789abcdef0123456789abcdef dab", true) != null) throw new AssertionError("unsigned accepted for a pinned uuid");
        if (open("ffffffffffffffffffffffffffffffff dab", true) == null) throw new AssertionError("unsigned legacy refused");
        System.out.println("relay self-check ok");
    }
}
