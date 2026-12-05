package orbit.agent;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Simulated ping for SINGLEPLAYER practice. ClientConnection.channelRead0 (class_2535 method_10770) runs for
 * every incoming packet on both ends of the in-memory link between the game and its integrated server, so
 * holding each packet for half the round trip gives the real thing in both directions.
 * Only io.netty.channel.local channels are touched: a server connection is never delayed (that would be a
 * lag switch). Round trip in config/orbit/lag.properties as ms=50 (0 or missing = off), re-read every 2 s.
 */
public final class Lag {
    private static final Path FILE = Path.of("config", "orbit", "lag.properties");
    private static final Set<Object> released = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    private static volatile int halfMs;
    private static volatile long readAt;
    private static Method channel, eventLoop, read0, caught;

    /** Start of channelRead0. true = the packet is held and replayed later, so skip it now. */
    public static boolean hold(Object conn, Object ctx, Object packet) {
        Net.packet(); Net.tps(packet);   // the Connection module's packet clock and TPS estimate
        try {
            if (released.remove(packet)) return false;   // our own replay
            int half = half();
            if (half <= 0) return false;
            if (channel == null) {
                // Windows ticks timers every 15.6 ms, so 25 ms became 31. HotSpot asks Windows for 1 ms timers
                // during any sleep whose length isn't a multiple of 10 ms: one that never ends keeps it on.
                Thread fine = new Thread(() -> { try { Thread.sleep(Integer.MAX_VALUE); } catch (InterruptedException ignored) { } }, "Orbit 1ms timer");
                fine.setDaemon(true);
                fine.start();
                ClassLoader cl = ctx.getClass().getClassLoader();
                channel = Class.forName("io.netty.channel.ChannelHandlerContext", false, cl).getMethod("channel");
                eventLoop = Class.forName("io.netty.channel.Channel", false, cl).getMethod("eventLoop");
                for (Class<?> c = conn.getClass(); c != null && read0 == null; c = c.getSuperclass())
                    for (Method m : c.getDeclaredMethods())
                        if (m.getName().equals("method_10770") && m.getParameterCount() == 2) { m.setAccessible(true); read0 = m; }
                caught = Refl.method(conn, "exceptionCaught", Class.forName("io.netty.channel.ChannelHandlerContext", false, cl), Throwable.class);
            }
            Object ch = channel.invoke(ctx);
            if (read0 == null || !ch.getClass().getName().startsWith("io.netty.channel.local.")) return false;
            ((ScheduledExecutorService) eventLoop.invoke(ch)).schedule(() -> replay(conn, ctx, packet), half, TimeUnit.MILLISECONDS);
            return true;
        } catch (Throwable t) {
            return false;   // anything odd: deliver now rather than lose the packet
        }
    }

    private static void replay(Object conn, Object ctx, Object packet) {
        released.add(packet);
        try {
            read0.invoke(conn, ctx, packet);
        } catch (InvocationTargetException e) {
            try { caught.invoke(conn, ctx, e.getCause()); } catch (Throwable ignored) { }
        } catch (Throwable ignored) {
        } finally {
            released.remove(packet);
        }
    }

    private static int half() {
        long now = System.currentTimeMillis();
        if (now - readAt > 2000) {
            readAt = now;
            int ms = 0;
            try (var r = Files.newBufferedReader(FILE)) {
                Properties p = new Properties();
                p.load(r);
                ms = Integer.parseInt(p.getProperty("ms", "0").trim());
            } catch (Exception ignored) { }
            halfMs = Math.max(0, Math.min(ms, 1000)) / 2;
        }
        return halfMs;
    }
}
