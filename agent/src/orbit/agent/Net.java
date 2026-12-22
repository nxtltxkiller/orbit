package orbit.agent;

/**
 * The "Connection" HUD module: what your link to the server is doing right now. Every incoming packet is timestamped
 * (from the channelRead0 hook Lag already has, one nanoTime and two field writes), so a stall shows the moment it
 * starts ("Server silent 1.8 s") instead of after it ends. Ping and jitter come from the server's own latency figure
 * for you in the player list. Nothing is sent and nothing is delayed: it only watches.
 */
final class Net {
    private Net() {}
    private static volatile long lastPacketNs, spikeNs, spikeAtMs;
    private static final int[] pings = new int[8];
    private static int pingCount;
    private static long nextSampleMs;
    private static String server = "";

    /** Every packet received (client and, in singleplayer, the integrated server). */
    // TPS estimate: the server sends its game time about once a second (WorldTimeUpdateS2CPacket, class_2761);
    // game ticks gained / real seconds passed, over the last few packets, capped at 20.
    private static Class<?> timeCls; private static java.lang.reflect.Field timeF;
    private static long lastTick, lastTickNs; private static volatile double tps = -1;
    static String tpsText() { return tps >= 0 ? String.format("%.1f TPS", Math.min(20, tps)) : "20.0 TPS"; }
    static void tps(Object packet) {
        try {
            if (timeCls == null) { if (!packet.getClass().getName().endsWith("class_2761")) return; timeCls = packet.getClass();
                for (java.lang.reflect.Field f : timeCls.getDeclaredFields()) if (f.getType() == long.class && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) { f.setAccessible(true); timeF = f; break; } }
            if (packet.getClass() != timeCls) return;
            long t = timeF.getLong(packet), now = System.nanoTime();
            if (lastTickNs != 0 && t > lastTick && now - lastTickNs > 200_000_000L && now - lastTickNs < 10_000_000_000L) {
                double v = Math.min(20, (t - lastTick) / ((now - lastTickNs) / 1e9));
                tps = tps < 0 ? v : tps * 0.6 + v * 0.4;
            }
            lastTick = t; lastTickNs = now;
        } catch (Throwable ignored) {}
    }

    static void packet() {
        long now = System.nanoTime(), last = lastPacketNs;
        lastPacketNs = now;
        long gap = now - last;
        if (last != 0 && gap > 1_000_000_000L && gap < 30_000_000_000L) { spikeNs = gap; spikeAtMs = System.currentTimeMillis(); }   // a 1-30 s gap just ended (longer = paused or rejoined)
    }

    /** Lines for the HUD: ping with jitter, then any live stall or the last one. Render thread. */
    static void lines(int ping, String serverNow, java.util.List<String> out) {
        if (!serverNow.equals(server)) { server = serverNow; pingCount = 0; spikeAtMs = 0; lastPacketNs = 0; tps = -1; lastTickNs = 0; }   // a new server: old samples mean nothing
        long nowMs = System.currentTimeMillis();
        if (ping > 0 && nowMs >= nextSampleMs) { pings[pingCount++ % pings.length] = ping; nextSampleMs = nowMs + 2500; }   // the server refreshes it every few seconds
        int n = Math.min(pingCount, pings.length), jitter = 0;
        for (int i = 1; i < n; i++) jitter += Math.abs(pings[(pingCount - i) % pings.length] - pings[(pingCount - i - 1) % pings.length]);
        jitter = n > 1 ? Math.round(jitter / (float) (n - 1)) : 0;
        out.add(Hud.b("ping", "on", false) ? "±" + jitter + " ms jitter" : ping + " ms" + (n > 2 ? "  ±" + jitter : ""));   // the Ping box says the rest
        long since = lastPacketNs == 0 ? 0 : (System.nanoTime() - lastPacketNs) / 1_000_000;
        if (serverNow.isEmpty()) return;   // singleplayer: no network to watch
        if (tps >= 0) out.add(String.format("TPS ~%.1f", tps));   // estimate from the server's time packets
        if (since > 1200 && since < 30_000) out.add(String.format("Server silent %.1f s", since / 1000.0));
        else if (spikeAtMs != 0 && System.currentTimeMillis() - spikeAtMs < 30_000) out.add(String.format("Lag spike %.1f s, %ds ago", spikeNs / 1e9, (System.currentTimeMillis() - spikeAtMs) / 1000));
    }
}
