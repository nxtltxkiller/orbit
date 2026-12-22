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

    // the title menu's music card reads the same state
    /** The launcher's file, once a second and never on the game's thread: one slow disk read was a 100 ms hitch on the title screen. */
    private static void poll(long now) {
        if (now - readAt <= 1000) return;
        readAt = now;
        java.util.concurrent.CompletableFuture.runAsync(Music::read);
    }
    static boolean live() { long now = System.currentTimeMillis(); poll(now); return !title.isEmpty() && now - at < 10_000; }
    static String title() { return title; }
    static String artist() { return artist; }
    static boolean playing() { return playing; }
    static double length() { return len; }
    static double position() { return Math.min(len, pos + (playing ? (System.currentTimeMillis() - at) / 1000.0 : 0)); }
    static String lyricNow() { return live() ? lyric(position()) : ""; }
    static void command(String c) { try { Files.writeString(CMD, c); readAt = 0; } catch (Exception ignored) {} }

    static void lines(List<String> out, boolean editing) {
        long now = System.currentTimeMillis();
        poll(now);
        if (title.isEmpty() || now - at > 10_000) {   // nothing playing, or the launcher's loop stopped
            if (editing) { out.add("♪ Song title"); out.add("Artist  ·  1:23 / 3:45"); }
            return;
        }
        double p = Math.min(len, pos + (playing ? (now - at) / 1000.0 : 0));
        out.add("♪ " + cut(title, 34));
        out.add((artist.isEmpty() ? "" : cut(artist, 22) + "  ·  ") + (playing ? "" : "Paused  ") + (len > 0 ? t(p) + " / " + t(len) : ""));
        // the words live in their own module (Lyrics: big, movable); here only when that module is off
        if (Hud.b("music", "lyrics", true) && !Hud.b("lyrics", "on", true)) { String l = lyricState(p); if (!l.isEmpty()) out.add(l); }
    }

    /** The current line, or what's going on: finding, intro, none. */
    private static String lyricState(double p) {
        String l = lyric(p);
        boolean ours = lyricTitle.equals(title.replaceAll("\\s+", " "));
        if (!l.isEmpty()) return "\u201C" + cut(l, 40) + "\u201D";
        if (ours && lt.length == 0) return "No lyrics for this one";
        if (ours) return lt.length > 0 && p > lt[lt.length - 1] + 6 ? "" : "\u266A  \u266A  \u266A";
        return "Finding lyrics\u2026";
    }
    /** The Lyrics module: { the line being sung (or what's going on), the next line } ; both empty when nothing plays. */
    static String[] nowNext() {
        long now = System.currentTimeMillis();
        poll(now);
        if (title.isEmpty() || now - at > 10_000) return new String[] { "", "" };
        double p = Math.min(len, pos + (playing ? (now - at) / 1000.0 : 0));
        String cur = lyric(p);
        if (cur.isEmpty()) { String st = lyricState(p); return new String[] { st.startsWith("“") ? "" : st, "" }; }
        int i = -1;
        for (int k = 0; k < lt.length && lt[k] <= p + 0.25; k++) i = k;
        String nx = "";
        for (int k = i + 1; k < ll.length; k++) if (!ll[k].isEmpty()) { nx = ll[k]; break; }
        return new String[] { cur, nx };
    }

    /** { line being sung, its start s, next line's start s, song position s }, or null when nothing is sung */
    static Object[] lineNow() {
        if (!live()) return null;
        double p = position();
        String cur = lyric(p);
        if (cur.isEmpty()) return null;
        int i = -1;
        for (int k = 0; k < lt.length && lt[k] <= p + 0.25; k++) i = k;
        if (i < 0) return null;
        return new Object[] { cur, lt[i], i + 1 < lt.length ? lt[i + 1] : lt[i] + 4, p };
    }

    // synced lyrics: the launcher writes ~/.orbit/lyrics.txt (the song's title, then "<seconds> TAB <line>" rows) from LRCLIB
    private static final Path LYRICS = DIR.resolve("lyrics.txt");
    private static long lyricStamp; private static double[] lt = {}; private static String[] ll = {}; private static String lyricTitle = "";
    private static long lyricCheckAt; private static String normFor = null, norm = "";
    private record Song(String title, double[] at, String[] line) {}
    private static volatile Song fresh;
    private static synchronized void readLyrics() {
        try {
            long m = Files.getLastModifiedTime(LYRICS).toMillis();
            if (m == lyricStamp) return;
            List<String> rows = Files.readAllLines(LYRICS, StandardCharsets.UTF_8);
            int n = Math.max(0, rows.size() - 1); double[] t2 = new double[n]; String[] l2 = new String[n];
            for (int i = 0; i < n; i++) { String r = rows.get(i + 1); int tab = r.indexOf('\t'); t2[i] = tab > 0 ? Double.parseDouble(r.substring(0, tab)) : 0; l2[i] = tab > 0 ? r.substring(tab + 1) : ""; }
            fresh = new Song(rows.isEmpty() ? "" : rows.get(0), t2, l2); lyricStamp = m;   // only a fully parsed file replaces the old one
        } catch (Exception e) { lyricStamp = 0; }
    }
    private static String lyric(double p) {
        long now = System.currentTimeMillis();
        if (now - lyricCheckAt > 500) { lyricCheckAt = now; java.util.concurrent.CompletableFuture.runAsync(Music::readLyrics); }
        Song s = fresh;
        if (s != null) { fresh = null; lyricTitle = s.title; lt = s.at; ll = s.line; }   // swapped here, on the game's thread, all three at once
        if (normFor != title) { normFor = title; norm = title.replaceAll("\\s+", " "); }
        if (!lyricTitle.equals(norm)) return "";
        String cur = "";
        for (int i = 0; i < lt.length && lt[i] <= p + 0.25; i++) cur = ll[i];   // a quarter second early reads in time
        return cur;
    }

    private static synchronized void read() {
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
