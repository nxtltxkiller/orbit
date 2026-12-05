package orbit.agent;

/**
 * The fire-hands screen flames as a pre-rendered loop: 32 frames over 1.6 s for each screen side, at GUI resolution,
 * stacked in one texture per side. Drawing them is then 2 images a frame instead of ~64 columns (each column was a GUI
 * element the game's renderer sorts every frame). Baked a few frames per call so equipping never hitches; until it is
 * done the live path draws. Rebuilt when the colour or the screen size changes. Render thread only.
 */
final class FlameAtlas {
    private FlameAtlas() {}
    static final int FRAMES = 32;
    private static int key = 0, built;   // key of the atlas being built / done; built = frames finished
    private static int[][] px2;          // the two sides' pixels while baking
    private static Object[] done;

    /** The two side textures, or null while baking. Same look as Pets.handEdges' live path (fixed colours only). */
    static Object[] get(int base, int cols, int px) throws Exception {
        int k = (base * 31 + cols) * 31 + px;
        if (k == key && done != null) return done;
        if (k != key) { key = k; built = 0; done = null; px2 = new int[][] { new int[cols * px * FRAMES * 15 * px], new int[cols * px * FRAMES * 15 * px] }; }
        int w = cols * px, fh = 15 * px;
        for (int n = 0; n < 4 && built < FRAMES; n++, built++) {   // 4 frames per call
            float tt = built / (float) FRAMES * 1.6f;
            for (int side = 0; side < 2; side++) for (int i = 0; i < cols; i++) {
                float edge = 1 - i / (float) cols;
                // the live flicker, with its two frequencies rounded so the loop closes exactly (7.85 and 3.93 rad/s)
                float flick = 0.6f + 0.4f * (float) Math.sin(tt * 7.854f + i * 1.7f + side * 3) * (float) Math.sin(tt * 3.927f + i * 0.9f);
                int rows = Math.max(1, Math.round(edge * edge * 15 * flick)), hpx = rows * px;
                int x0 = side == 0 ? i * px : w - (i + 1) * px;
                for (int yy = 0; yy < hpx; yy++) {
                    float kk = (yy + 0.5f) / hpx;   // 0 at the flame's base, 1 at its tip
                    int c = kk < 0.3f ? lighten(base, 0.8f) : kk < 0.7f ? lighten(base, 0.25f) : base;
                    int a = Math.round(225 * (1 - kk * 0.6f) * (0.6f + 0.4f * edge));
                    int row = built * fh + (fh - 1 - yy);
                    for (int xx = 0; xx < px; xx++) px2[side][row * w + x0 + xx] = (a << 24) | c;
                }
            }
        }
        if (built < FRAMES) return null;
        String tag = Integer.toHexString(k);
        done = new Object[] { Ui.image("flameL" + tag, w, FRAMES * fh, px2[0]), Ui.image("flameR" + tag, w, FRAMES * fh, px2[1]) };
        px2 = null;
        System.out.println("[Orbit] flame atlas baked (" + w + "x" + FRAMES * fh + " x2)");
        return done;
    }

    private static int lighten(int rgb, float k) {
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        return ((int) (r + (255 - r) * k) << 16) | ((int) (g + (255 - g) * k) << 8) | (int) (b + (255 - b) * k);
    }
}
