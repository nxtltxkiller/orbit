package orbit.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * ".orbit doctor": what made your frames drop in the last minute or two, in plain words, and what else on the PC is
 * competing with the game (free memory, recorders, browsers). A drop = a frame longer than one refresh of your monitor
 * (Meter), the only kind you can see at high FPS.
 */
final class Doctor {
    private Doctor() {}

    /** A drop cause (Meter's stack signature) in plain words, with what to do about it. */
    static String plain(String at) {
        String a = at.toLowerCase();
        if (a.contains("garbage collection")) return "Java memory clean-up (normal now and then; often = more RAM in Orbit's settings helps)";
        if (a.contains("clientwaitsync") || a.contains("glfinish") || a.contains("deletesync")) return "waiting for the graphics card (a recorder, browser or overlay using it at the same time)";
        if (a.contains("swapbuffers")) return "the display driver (try Borderless fullscreen in Right Shift > Performance)";
        if (a.contains("defineclass") || a.contains("loadclass")) return "first-time loading of game code (gone after the first minute)";
        if (a.contains("sodium") && (a.contains("chunk") || a.contains("occlusion") || a.contains("section"))) return "chunk building (lower render distance a step)";
        if (a.contains("texture") || a.contains("zip") || a.contains("resource")) return "loading a texture or pack";
        if (a.contains("netty") || a.contains("connection")) return "network (joining or a slow server)";
        if (a.contains("ixeris")) return "the input thread catching up (Ixeris; normal while loading)";
        if (a.contains("orbit.agent")) return "Orbit itself: " + at.replaceAll("^.*?orbit\\.agent\\.([A-Za-z]+\\.[A-Za-z]+).*", "$1") + " (send the log to the Orbit owner)";
        if (a.equals("?")) return "unknown (too short to see where)";
        return at.length() > 60 ? at.substring(0, 60) + "..." : at;
    }

    private static final String[][] HEAVY = {
        { "medal", "Medal (clips)" }, { "obs64", "OBS" }, { "obs32", "OBS" }, { "discord", "Discord" }, { "chrome", "Chrome" }, { "brave", "Brave" },
        { "msedge", "Edge" }, { "firefox", "Firefox" }, { "robloxplayerbeta", "Roblox" }, { "steamwebhelper", "Steam" }, { "nvcontainer", "NVIDIA overlay" },
        { "overwolf", "Overwolf" }, { "spotify", "Spotify" },
    };

    static List<String> report() {
        List<String> out = new ArrayList<>();
        Map<String, Integer> m = Meter.recentDrops();
        int n = m.values().stream().mapToInt(Integer::intValue).sum(), hz = Perf.refreshCached();
        if (n == 0) out.add("No frame drops in the last minute" + (hz > 0 ? " (" + hz + " Hz)" : "") + ". " + Meter.secFps + " FPS.");
        else {
            out.add(n + " frame drops in the last 1-2 minutes (frames slower than one " + (hz > 0 ? hz + " Hz " : "") + "refresh):");
            Map<String, Integer> byPlain = new java.util.LinkedHashMap<>();
            m.forEach((k, v) -> byPlain.merge(plain(k), v, Integer::sum));
            byPlain.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(4).forEach(e -> out.add("  " + e.getValue() + "x " + e.getKey()));
        }
        try {
            var os = (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            long free = os.getFreeMemorySize() >> 20, total = os.getTotalMemorySize() >> 20;
            out.add(String.format(java.util.Locale.ROOT, "Free RAM %.1f", free / 1024.0) + " of " + total / 1024 + " GB" + (free < 2048 ? "  ·  low: close something before you play" : ""));
        } catch (Throwable ignored) {}
        java.util.Set<String> seen = new java.util.TreeSet<>();
        try {
            ProcessHandle.allProcesses().forEach(p -> p.info().command().ifPresent(c -> {
                String exe = c.substring(c.lastIndexOf('\\') + 1).toLowerCase().replace(".exe", "");
                for (String[] h : HEAVY) if (exe.equals(h[0]) || exe.startsWith(h[0]) && !exe.startsWith("msedgewebview")) seen.add(h[1]);
            }));
        } catch (Throwable ignored) {}
        if (!seen.isEmpty()) out.add("Also running: " + String.join(", ", seen) + (n > 0 ? "  ·  each can take the graphics card for a moment" : ""));
        return out;
    }

    /** Self-check: java -cp agent/build orbit.agent.Doctor */
    public static void main(String[] a) {
        check(plain(" @ garbage collection").startsWith("Java memory"), "gc");
        check(plain("lwjgl.GL32C.nglClientWaitSync < lwjgl.GL32C.glClientWaitSync < mc.class_310.handler$dpj000$sodium$preRender").startsWith("waiting for the graphics"), "fence");
        check(plain("net.fabricmc.loader.impl.launch.knot.KnotClassLoader.defineClassFwd < x").startsWith("first-time"), "class");
        check(plain("orbit.agent.Ranked.str < orbit.agent.Ranked.load").contains("Ranked.str"), "orbit");
        check(plain("?").startsWith("unknown"), "unknown");
        System.out.println("ok");
    }
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
