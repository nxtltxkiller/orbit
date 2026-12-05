package orbit.agent;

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
import java.util.concurrent.ConcurrentHashMap;

/**
 * Orbit staff roles ("CEO", "Mod"...) the owner hands out in the launcher's Admin page. The list is a small text
 * file on the orbit-releases "staff" release, signed with the owner's cape key: lines "name<TAB>role", then
 * "sig<TAB><base64 Ed25519 over everything before that line>". Only a list the owner signed is ever shown, so
 * nobody can make themselves CEO. Refreshed every 15 minutes in the background; shown in the tab list and name tags.
 */
final class Staff {
    private Staff() {}
    private static final String URL = "https://github.com/nxtltxkiller/orbit-releases/releases/download/staff/staff.txt";
    private static volatile Map<String, String> roles = new ConcurrentHashMap<>();   // lower-case name -> role
    private static volatile long nextFetch;

    /** This player's staff role, or null. Never blocks: the first calls just start the download. */
    static String role(String name) {
        long now = System.currentTimeMillis();
        if (now >= nextFetch) { nextFetch = now + 15 * 60_000; fetch(); }
        return name == null ? null : roles.get(name.toLowerCase());
    }
    static boolean any() { role(null); return !roles.isEmpty(); }

    private static void fetch() {
        // plain HttpURLConnection on a daemon thread: Java's HttpClient timed out connecting to GitHub on some PCs
        Thread t = new Thread(() -> {
            // Through GitHub's API: Java can resolve github.com to an edge that doesn't answer (seen on the owner's PC),
            // while api.github.com and the asset host work. Step 1: the release's asset id; step 2: the file itself.
            try {   // 1st choice: staff.txt in the repo, returned inline (base64) by api.github.com: one host, no redirect
                String js = get("https://api.github.com/repos/nxtltxkiller/orbit-releases/contents/staff.txt", "application/vnd.github+json");
                int c0 = js.indexOf("\"content\""), q1 = js.indexOf('"', js.indexOf(':', c0) + 1), q2 = js.indexOf('"', q1 + 1);
                if (c0 >= 0 && load(new String(Base64.getMimeDecoder().decode(js.substring(q1 + 1, q2).replace("\\n", "")), StandardCharsets.UTF_8))) return;
            } catch (Throwable e) { System.out.println("[Orbit] staff list (repo file): " + e); }
            try {
                String rel = get("https://api.github.com/repos/nxtltxkiller/orbit-releases/releases/tags/staff", "application/vnd.github+json");
                // the asset whose name is staff.txt: its API url is the last ".../releases/assets/<id>" before that name
                int name = rel.indexOf("\"name\":\"staff.txt\"");
                if (name < 0) name = rel.indexOf("staff.txt");
                int a = name < 0 ? -1 : rel.lastIndexOf("/releases/assets/", name);
                if (a < 0) { System.out.println("[Orbit] staff list: no staff.txt on the release"); return; }
                int s = rel.lastIndexOf("https://api.github.com/", a), e = a + "/releases/assets/".length();
                while (e < rel.length() && Character.isDigit(rel.charAt(e))) e++;
                load(get(rel.substring(s, e), "application/octet-stream"));
            } catch (Throwable e) {
                System.out.println("[Orbit] staff list via API failed: " + e);
                try { load(get(URL, "*/*")); }   // the direct link, in case the API is rate-limited
                catch (Throwable e2) { System.out.println("[Orbit] staff list: " + e2); nextFetch = System.currentTimeMillis() + 60_000; }
            }
        }, "Orbit staff");
        t.setDaemon(true);
        t.start();
    }

    private static String get(String url, String accept) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) URI.create(url).toURL().openConnection();
        c.setInstanceFollowRedirects(true); c.setConnectTimeout(10000); c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "Orbit"); c.setRequestProperty("Accept", accept);
        long t0 = System.currentTimeMillis();
        int code;
        try { code = c.getResponseCode(); } catch (java.io.IOException x) { throw new java.io.IOException(x + " for " + url + " (" + c.getURL().getHost() + ", " + (System.currentTimeMillis() - t0) + " ms, proxy " + System.getProperty("https.proxyHost") + ", v6 " + System.getProperty("java.net.preferIPv6Addresses") + ")"); }
        if (code != 200) throw new java.io.IOException("HTTP " + code + " for " + url);
        try (java.io.InputStream in = c.getInputStream()) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
    }

    /** Parses and verifies a staff file; on a bad signature nothing changes. Package-visible for the self-check. */
    static boolean load(String text) {
        try {
            int at = text.lastIndexOf("\nsig\t");
            if (at < 0) return false;
            byte[] body = text.substring(0, at).getBytes(StandardCharsets.UTF_8);
            byte[] sig = Base64.getDecoder().decode(text.substring(at + 5).trim());
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(key());
            s.update(body);
            if (!s.verify(sig)) { System.out.println("[Orbit] staff list: bad signature, ignored"); return false; }
            Map<String, String> next = new java.util.HashMap<>();
            for (String line : text.substring(0, at).split("\n")) {
                String[] p = line.split("\t");
                if (p.length == 2 && p[0].matches("[A-Za-z0-9_]{1,16}") && p[1].matches("[A-Za-z0-9 +&.-]{1,16}")) next.put(p[0].toLowerCase(), p[1]);
            }
            roles = new ConcurrentHashMap<>(next);   // swap, so readers never see an empty map mid-refresh
            System.out.println("[Orbit] staff list: " + next.size() + " role(s)");
            return true;
        } catch (Throwable t) { System.out.println("[Orbit] staff list: " + t); return false; }
    }
    private static PublicKey pub;
    private static PublicKey key() throws Exception {
        if (pub == null) pub = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(Capes.PUBLIC_KEY)));
        return pub;
    }
}
