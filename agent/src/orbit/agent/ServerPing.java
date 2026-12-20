package orbit.agent;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Server list ping (the status handshake every client does) for the title menu's server card: players and latency.
 *  One background thread per address, at most every 30 s; get() never blocks. */
final class ServerPing {
    private ServerPing() {}
    record Result(int online, int max, long ms, boolean ok) {}
    private static final Map<String, Result> cache = new ConcurrentHashMap<>();
    private static final Map<String, Long> askedAt = new ConcurrentHashMap<>();

    static Result get(String address) {
        long now = System.currentTimeMillis();
        Long at = askedAt.get(address);
        if (at == null || now - at > 30_000) {
            askedAt.put(address, now);
            Thread t = new Thread(() -> cache.put(address, ping(address)), "Orbit server ping");
            t.setDaemon(true); t.start();
        }
        return cache.get(address);
    }

    // ponytail: no SRV lookup, so a server reached only through an SRV record shows as offline here (joining still works)
    static Result ping(String address) {
        String host = address.trim(); int port = 25565;
        int c = host.lastIndexOf(':');
        if (c > 0 && host.indexOf(':') == c) { try { port = Integer.parseInt(host.substring(c + 1)); } catch (NumberFormatException ignored) {} host = host.substring(0, c); }
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 3000);
            s.setSoTimeout(3000);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            DataInputStream in = new DataInputStream(s.getInputStream());
            ByteArrayOutputStream hs = new ByteArrayOutputStream();
            DataOutputStream h = new DataOutputStream(hs);
            varint(h, 0); varint(h, 774); byte[] hb = host.getBytes(StandardCharsets.UTF_8); varint(h, hb.length); h.write(hb); h.writeShort(port); varint(h, 1);
            long t0 = System.nanoTime();
            varint(out, hs.size()); out.write(hs.toByteArray());
            out.write(new byte[] { 1, 0 }); out.flush();
            readVarint(in); readVarint(in);
            int n = readVarint(in);
            if (n < 0 || n > 1 << 20) throw new Exception("length " + n);
            byte[] json = new byte[n];
            in.readFully(json);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            String j = new String(json, StandardCharsets.UTF_8);
            return new Result(num(j, "online"), num(j, "max"), ms, true);
        } catch (Exception e) { return new Result(0, 0, 0, false); }
    }
    private static int num(String j, String k) { Matcher m = Pattern.compile("\"" + k + "\"\\s*:\\s*(\\d+)").matcher(j); return m.find() ? Integer.parseInt(m.group(1)) : 0; }
    private static void varint(DataOutputStream o, int v) throws Exception { while ((v & ~0x7F) != 0) { o.writeByte((v & 0x7F) | 0x80); v >>>= 7; } o.writeByte(v); }
    private static int readVarint(DataInputStream in) throws Exception {
        int v = 0, n = 0, b;
        do { b = in.readUnsignedByte(); v |= (b & 0x7F) << (7 * n++); if (n > 5) throw new Exception("varint"); } while ((b & 0x80) != 0);
        return v;
    }
}
