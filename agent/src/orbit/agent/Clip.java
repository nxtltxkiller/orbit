package orbit.agent;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clips: the clip key and won fights ask Orbit (the launcher keeps the replay buffer) to save the last moments.
 * One UDP datagram to 127.0.0.1:47719 ("clip [seconds] [post] [tag]"); Orbit answers "ack" at once and "ok ..." or
 * "err ..." when the file is written, shown as a short note at the top of the screen. Settings (the key) come from
 * ~/.orbit/clips/settings.json, re-read every 2 s, so the Clips page applies without a restart.
 */
public final class Clip {
    private Clip() {}
    static final int PORT = 47719;
    private static volatile long lastPress, cfgAt;
    private static volatile int key = 61;          // '='
    private static volatile boolean autoWin = true;
    private static volatile int autoSecs = 20;

    private static void cfg() {
        long now = System.currentTimeMillis();
        if (now - cfgAt < 2000) return;
        cfgAt = now;
        try {
            String s = new String(Files.readAllBytes(Path.of(System.getProperty("user.home"), ".orbit", "clips", "settings.json")), StandardCharsets.UTF_8);
            key = num(s, "key", 61);
            autoSecs = num(s, "autoSeconds", 20);
            Matcher m = Pattern.compile("\"autoWin\"\\s*:\\s*(true|false)").matcher(s);
            autoWin = !m.find() || m.group(1).equals("true");
        } catch (Throwable ignored) { /* no settings yet: defaults */ }
    }
    private static int num(String s, String k, int def) {
        Matcher m = Pattern.compile("\"" + k + "\"\\s*:\\s*(\\d+)").matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : def;
    }

    /**
     * The recorder lives in an Orbit process. When none runs (Orbit set to close after launch, or closed by hand), start
     * Orbit's clip helper for this game: the same exe in helper mode, tied to this JVM so it ends with the game. Checked
     * every 20 s; if Orbit comes back, Orbit and the helper agree through Orbit's own lock on who records.
     */
    static void keepRecorder() {
        Thread t = new Thread(() -> {
            try { Thread.sleep(8000); } catch (InterruptedException e) { return; }
            while (true) {
                try { cfg(); if (!recorderAlive()) startHelper(); } catch (Throwable e) { System.out.println("[Orbit] clips helper: " + e); }
                try { Thread.sleep(20_000); } catch (InterruptedException e) { return; }
            }
        }, "Orbit clips helper");
        t.setDaemon(true);
        t.start();
    }
    private static Process helper;
    private static boolean recorderAlive() {
        if (helper != null && helper.isAlive()) return true;
        try {
            String s = new String(Files.readAllBytes(Path.of(System.getProperty("user.home"), ".orbit", "clips", "status.json")), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("\"at\"\\s*:\\s*(\\d+)").matcher(s);
            return m.find() && System.currentTimeMillis() - Long.parseLong(m.group(1)) < 6000;   // the recorder rewrites it every tick
        } catch (Throwable e) { return false; }
    }
    private static void startHelper() throws Exception {
        java.io.File jar = new java.io.File(Clip.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        java.io.File base = jar.getParentFile().getParentFile();   // resources\app (web Orbit) or the Orbit folder (zip install)
        for (String rel : new String[] { "bin/orbit-clips.exe", "Orbit.exe", "OrbitNative.exe", "../../OrbitNative.exe" }) {
            java.io.File exe = new java.io.File(base, rel);
            if (!exe.isFile()) continue;
            helper = new ProcessBuilder(exe.getCanonicalPath(), "--clips", "--parent", String.valueOf(ProcessHandle.current().pid()))
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            System.out.println("[Orbit] clips: started the recorder helper (" + exe.getName() + ")");
            return;
        }
    }

    /** From HudEditor.key with no screen open: true if it was the clip key. */
    static boolean key(int k) {
        cfg();
        if (k != key) return false;
        long now = System.currentTimeMillis();
        if (now - lastPress < 700) return true;   // key repeat / double tap: one clip
        lastPress = now;
        send("clip", true);
        return true;
    }

    /** A won fight: the last autoSeconds plus 3 s after, tagged. */
    static void auto(String tag) {
        cfg();
        if (!autoWin) return;
        send("clip " + autoSecs + " 3 " + tag.replaceAll("[\\r\\n]", " "), false);
    }

    private static void send(String msg, boolean loud) {
        Thread t = new Thread(() -> {
            try (DatagramSocket s = new DatagramSocket()) {
                byte[] b = msg.getBytes(StandardCharsets.UTF_8);
                s.send(new DatagramPacket(b, Math.min(b.length, 500), InetAddress.getLoopbackAddress(), PORT));
                s.setSoTimeout(800);
                byte[] in = new byte[600];
                DatagramPacket p = new DatagramPacket(in, in.length);
                try { s.receive(p); } catch (java.net.SocketTimeoutException e) {
                    if (loud) Perf.toast("Clips: Orbit isn't recording (start Minecraft from Orbit)");
                    return;
                }
                s.setSoTimeout(30_000);
                p = new DatagramPacket(in, in.length);
                s.receive(p);
                String r = new String(in, 0, p.getLength(), StandardCharsets.UTF_8);
                if (r.startsWith("ok ")) Perf.toast("\u25CF " + r.substring(3) + (loud ? "" : "  \u00B7  auto"));
                else if (r.startsWith("err ")) Perf.toast("Clip failed: " + r.substring(4));
            } catch (Throwable t2) { if (loud) Perf.toast("Clip failed: " + t2.getMessage()); }
        }, "orbit-clip");
        t.setDaemon(true);
        t.start();
    }
}
