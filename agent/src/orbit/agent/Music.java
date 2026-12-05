package orbit.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Now Playing (Spotify, or whatever shows in Windows' media flyout): the launcher's media loop (src/media.js) writes
 * ~/.orbit/media.json twice a second; the HUD module reads it at most once a second. Keys (in a world, no screen
 * open): Numpad 5 play/pause, Numpad 6 next, Numpad 4 previous; rebindable as music.toggleKey/nextKey/prevKey.
 */
final class Music {
    private Music() {}
    private static final Path DIR = Path.of(System.getProperty("user.home"), ".orbit"), FILE = DIR.resolve("media.json"), CMD = DIR.resolve("media-cmd");
    private static long readAt, fileStamp;
    private static String title = "", artist = "";
    private static double pos, len; private static boolean playing; private static long at;

    /** From HudEditor.key: true if the key was a music key (only while the module is on). */
    static boolean key(int key) {
        if (!Hud.b("music", "on", false)) return false;
        String c = key == (int) Hud.f("music", "toggleKey", 325) ? "toggle" : key == (int) Hud.f("music", "nextKey", 326) ? "next" : key == (int) Hud.f("music", "prevKey", 324) ? "prev" : null;
        if (c == null) return false;
        try { Files.writeString(CMD, c); readAt = 0; } catch (Exception ignored) {}
        return true;
    }

    static void lines(List<String> out, boolean editing) {
        long now = System.currentTimeMillis();
        if (now - readAt > 1000) { readAt = now; read(); }
        if (title.isEmpty() || now - at > 10_000) {   // nothing playing, or the launcher's loop stopped
            if (editing) { out.add("♪ Song title"); out.add("Artist  ·  1:23 / 3:45"); }
            return;
        }
        double p = Math.min(len, pos + (playing ? (now - at) / 1000.0 : 0));
        out.add("♪ " + cut(title, 34));
        out.add((artist.isEmpty() ? "" : cut(artist, 22) + "  ·  ") + (playing ? "" : "Paused  ") + (len > 0 ? t(p) + " / " + t(len) : ""));
    }

    private static void read() {
        try {
            long m = Files.getLastModifiedTime(FILE).toMillis();
            if (m == fileStamp) return;
            fileStamp = m;
            String j = Files.readString(FILE, StandardCharsets.UTF_8);
            title = str(j, "title"); artist = str(j, "artist");
            pos = num(j, "pos"); len = num(j, "len"); at = (long) num(j, "at"); playing = j.contains("\"playing\":true");
        } catch (Exception e) { title = ""; }
    }
    private static String str(String j, String k) {
        Matcher m = Pattern.compile("\"" + k + "\":\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(j);
        if (!m.find()) return "";
        String s = m.group(1);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) { b.append(c); continue; }
            char n = s.charAt(++i);
            if (n == 'u' && i + 4 < s.length()) { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; }
            else b.append(n == 'n' ? ' ' : n);
        }
        return b.toString();
    }
    private static double num(String j, String k) { Matcher m = Pattern.compile("\"" + k + "\":(-?[0-9.]+)").matcher(j); return m.find() ? Double.parseDouble(m.group(1)) : 0; }
    private static String cut(String s, int n) { return s.length() <= n ? s : s.substring(0, n - 1) + "…"; }
    private static String t(double s) { int x = (int) s; return x / 60 + ":" + String.format("%02d", x % 60); }

    public static void main(String[] a) {   // self-check of the JSON reader
        String j = "{\"len\":200.5,\"artist\":\"A \\\"B\\\"\",\"title\":\"Caf\\u00e9\",\"playing\":true,\"pos\":12.3,\"at\":1}";
        if (!str(j, "title").equals("Café") || !str(j, "artist").equals("A \"B\"") || num(j, "len") != 200.5 || num(j, "pos") != 12.3) throw new AssertionError();
        System.out.println("ok");
    }
}
