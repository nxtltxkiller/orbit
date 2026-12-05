package orbit.agent;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Orbit shares worlds with .minecraft through a junction (instance\saves). On this PC, since
 * 2026-09-27, Windows refuses CREATE_NEW opens through any junction with "file already exists",
 * and Java's temp-file loop (used to save level.dat and player data) retries that forever: the
 * world hangs on "Preparing Resources...". Handing Minecraft the junction's real target avoids
 * the junction for every world file.
 */
public final class Dirs {
    private Dirs() {}

    public static Path real(Path dir) {
        if (dir == null) return null;
        try {
            Path real = dir.toRealPath();
            if (!real.equals(dir.toAbsolutePath())) System.out.println("[Orbit] " + dir.getFileName() + " -> " + real);
            return real;
        } catch (IOException | RuntimeException e) {
            return dir;   // missing folder: Minecraft creates it itself
        }
    }
}
