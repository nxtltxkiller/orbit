package orbit.agent;

import java.io.File;
import java.lang.reflect.Method;
import java.net.ServerSocket;

/**
 * Host world: opens the singleplayer world you're in to your friends through your playit.gg tunnel. The world goes
 * "Open to LAN" on the port the tunnel forwards to (host.port, default 25565), in offline mode so cracked friends
 * can join too, and the tunnel address (host.address) is copied and shown in chat. Starts playit if it isn't running.
 */
public final class Host {
    private Host() {}

    private static Method getServer, openToLan, setOnline, isRemote, setClipboard, sendMessage, literal;
    private static Object survival;

    static String address() { return Hud.s("host", "address", ""); }   // your playit tunnel address: host.address in hud.properties
    static int port() { return (int) Hud.f("host", "port", 25565); }

    /** The HUD editor's Host world button. Returns what happened, for the button's message. */
    static String host() {
        try {
            Object mc = Hud.client();
            ClassLoader cl = mc.getClass().getClassLoader();
            if (getServer == null) init(cl);
            Object server = getServer.invoke(mc);
            if (server == null) return "Open a singleplayer world first";
            String addr = address();
            if (addr.isEmpty()) addr = "localhost:" + port() + " (set host.address to your playit address)";
            if (!(Boolean) isRemote.invoke(server)) {
                try (ServerSocket probe = new ServerSocket(port())) { /* free */ }
                catch (Exception busy) { return "Port " + port() + " is in use: stop your Paper server first"; }
                setOnline.invoke(server, false);   // cracked friends can join, like your server
                if (!(Boolean) openToLan.invoke(server, survival, false, port())) return "Minecraft couldn't open the world";
            }
            boolean tunnel = startPlayit();
            setClipboard.invoke(Refl.field(mc, "field_1774").get(mc), addr);
            Object player = Refl.field(mc, "field_1724").get(mc);
            if (player != null) {
                sendMessage.invoke(player, literal.invoke(null, "\u00a7c\u00a7lORBIT \u00a7fHosting this world! Friends join: \u00a7b" + addr + " \u00a77(copied)"), false);
                if (!tunnel) sendMessage.invoke(player, literal.invoke(null, "\u00a76Start playit so friends can reach you (it wasn't running and couldn't be started)."), false);
            }
            return "Hosting: " + addr + " (copied)";
        } catch (Throwable t) {
            System.out.println("[Orbit] host world failed: " + t);
            return "Couldn't host: " + t.getClass().getSimpleName();
        }
    }

    // Is playit running? If not, start its tray app (the one that normally starts with Windows).
    private static boolean startPlayit() {
        boolean running = ProcessHandle.allProcesses().anyMatch(p -> p.info().command().map(c -> c.toLowerCase().contains("playit")).orElse(false));
        if (running) return true;
        for (String exe : new String[] { "C:\\Program Files\\playit_gg\\bin\\playitd-tray.exe", "C:\\Program Files\\playit_gg\\bin\\playit.exe" }) {
            if (new File(exe).isFile()) {
                try { new ProcessBuilder(exe).start(); return true; } catch (Exception ignored) { }
            }
        }
        return false;
    }

    private static void init(ClassLoader cl) throws Exception {
        Class<?> mc = Class.forName("net.minecraft.class_310", false, cl), server = Class.forName("net.minecraft.server.MinecraftServer", false, cl);
        Class<?> integrated = Class.forName("net.minecraft.class_1132", false, cl), gm = Class.forName("net.minecraft.class_1934", false, cl);
        Class<?> text = Class.forName("net.minecraft.class_2561", false, cl);
        getServer = mc.getMethod("method_1576");
        openToLan = integrated.getMethod("method_3763", gm, boolean.class, int.class);
        setOnline = server.getMethod("method_3864", boolean.class);
        isRemote = server.getMethod("method_3860");
        survival = gm.getField("field_9215").get(null);
        setClipboard = Class.forName("net.minecraft.class_309", false, cl).getMethod("method_1455", String.class);
        sendMessage = Class.forName("net.minecraft.class_1657", false, cl).getMethod("method_7353", text, boolean.class);
        literal = text.getMethod("method_43470", String.class);
    }
}
