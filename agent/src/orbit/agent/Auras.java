package orbit.agent;

/**
 * Twenty more auras, each its own shape (not a recolour): drawn with Pets' camera-facing glow sprites and discs in the
 * player's model space (y grows downward: feet at F, the top of the head near F - 1.9). Picked in Wardrobe > Aura;
 * Pets.AURAS lists them after the originals, Pets.AURA_RGB gives each the code -10 - its index here.
 * Every style stays under ~140 sprites so a lobby full of auras costs little.
 */
final class Auras {
    private Auras() {}

    static final String[] NAMES = { "Orbit Rings", "Halo", "Fireflies", "Snowfall", "Sakura", "Starlight", "Vortex", "Shockwave", "Code Rain", "Ember Storm",
            "Bubbles", "Spiral Galaxy", "Crown", "Hearts", "Atom", "Shadow", "Prism", "Runes", "Comet", "Aurora Veil", "Christmas Lights", "Candy Swirl" };
    /** The colour each shows on your screen edges and in the Wardrobe swatch. */
    static final int[] COL = { 0xE8EAED, 0xFFE6A8, 0xFFD45C, 0xDDEFFF, 0xF7A8C8, 0xC8D6FF, 0x9AD8E8, 0x8FC8FF, 0x5CE89A, 0xFF8A3A,
            0x8CDCFF, 0xA88CFF, 0xFFD23C, 0xFF7AA8, 0x7AE0FF, 0x4A4458, 0xF0C8FF, 0x9AF0E0, 0xBFE4FF, 0x6AF0B8, 0xE8C77A, 0xD97F7B };
    static final int[][] SWATCH = { { 0xE8EAED, 0x9AA4B4 }, { 0xFFF4D0, 0xFFD27A }, { 0xFFE27A, 0x6E8A3A }, { 0xFFFFFF, 0xA8D4FF }, { 0xFFD0E2, 0xF07AA8 },
            { 0xFFFFFF, 0x6A7ADB }, { 0xCFF4FF, 0x4A8AA8 }, { 0xBFE0FF, 0x3C7ADB }, { 0xA8FFC8, 0x1E8A4A }, { 0xFFC83A, 0xE8400A },
            { 0xDFF6FF, 0x3CA8FF }, { 0xD8B8FF, 0x3A2E8A, 0x5CA8FF }, { 0xFFE27A, 0xC89A2A }, { 0xFFB8D0, 0xE8406A }, { 0x7AE0FF, 0xFFFFFF, 0x3A6ADB },
            { 0x2A2632, 0x6A5A8A }, { 0xFF7A8A, 0xFFE27A, 0x7AFFB0, 0x7AB0FF, 0xD07AFF }, { 0x9AF0E0, 0x2A8A7A }, { 0xFFFFFF, 0x7AB8FF }, { 0x2BF5A4, 0x8A5CF0 }, { 0xD97F7B, 0xE8C77A, 0xBFD8EA, 0x4E8466 }, { 0xD97F7B, 0xF4F7FA } };

    private static final float F = 1.47f, TAU = (float) (Math.PI * 2);
    private static Object vc, entry, m;
    private static float[] right;

    private static void p(float x, float y, float z, float s, int rgb, float a) throws Exception {
        if (a <= 0.01f) return;
        // in game the glow layer reads fainter than on paper (tested 2026-12-06): every sprite a bit bigger and stronger
        Pets.sprite(vc, entry, m, right, x, y, z, s * 1.6f, (Math.min(255, Math.round(Math.min(1f, a * 1.5f) * 255)) << 24) | (rgb & 0xFFFFFF));
    }
    private static void disc(float y, float r, int rgb, float a) throws Exception {
        Pets.disc(vc, entry, m, 0, y, 0, r, (Math.min(255, Math.round(Math.min(1f, a * 1.5f) * 255)) << 24) | rgb, rgb & 0xFFFFFF, 24);
    }
    private static float h(int i) { int x = i * 374761393; x = (x ^ (x >>> 13)) * 1274126177; return ((x ^ (x >>> 16)) & 0xFFFF) / 65535f; }   // 0..1 per index
    private static float sin(float a) { return (float) Math.sin(a); }
    private static float cos(float a) { return (float) Math.cos(a); }
    private static int hsv(float hue, float s, float v) { return java.awt.Color.HSBtoRGB(((hue % 1) + 1) % 1, s, v) & 0xFFFFFF; }
    private static int mix(int a, int b, float t) { return Tweaks.mixc(a, b, t); }

    static void draw(int style, Object vc0, Object entry0, Object m0, float t, float[] right0) throws Exception {
        vc = vc0; entry = entry0; m = m0; right = right0;
        switch (style) {
            case 0 -> rings(t); case 1 -> halo(t); case 2 -> fireflies(t); case 3 -> snow(t); case 4 -> sakura(t);
            case 5 -> starlight(t); case 6 -> vortex(t); case 7 -> shockwave(t); case 8 -> codeRain(t); case 9 -> embers(t);
            case 10 -> bubbles(t); case 11 -> galaxy(t); case 12 -> crown(t); case 13 -> hearts(t); case 14 -> atom(t);
            case 15 -> shadow(t); case 16 -> prism(t); case 17 -> runes(t); case 18 -> comet(t); case 19 -> veil(t); case 20 -> xmasLights(t); case 21 -> candySwirl(t);
            default -> {}
        }
    }

    // three tilted orbits around your middle, a bright moon riding each with a short tail
    private static void rings(float t) throws Exception {
        float cy = F - 1.0f;
        disc(F, 0.6f, 0xE8EAED, 0.12f);
        for (int r = 0; r < 3; r++) {
            float tilt = 0.55f + r * 0.5f, spin = r * 2.1f, R = 0.62f + r * 0.08f, speed = 1.1f - r * 0.25f;
            for (int i = 0; i < 28; i++) {
                float a = i * TAU / 28;
                float[] q = orbit(a, R, tilt, spin);
                p(q[0], cy + q[1], q[2], 0.012f, 0xDDE3EC, 0.35f);
            }
            for (int k = 0; k < 6; k++) {
                float a = t * speed * 2 + r * 2 - k * 0.09f;
                float[] q = orbit(a, R, tilt, spin);
                p(q[0], cy + q[1], q[2], 0.05f - k * 0.007f, k == 0 ? 0xFFFFFF : 0xC8D2E0, k == 0 ? 1f : 0.6f - k * 0.09f);
            }
        }
    }
    private static float[] orbit(float a, float R, float tilt, float spin) {
        float x = cos(a) * R, z = sin(a) * R, y = z * sin(tilt); z = z * cos(tilt);
        return new float[] { x * cos(spin) - z * sin(spin), y, x * sin(spin) + z * cos(spin) };
    }

    // a warm ring floating over your head, breathing, with a faint column of light falling from it
    private static void halo(float t) throws Exception {
        float y = F - 2.08f + sin(t * 1.6f) * 0.03f, br = 0.8f + 0.2f * sin(t * 2.4f);
        for (int i = 0; i < 44; i++) {   // thin: a line of light, not a hat
            float a = i * TAU / 44 + t * 0.4f;
            p(cos(a) * 0.29f, y, sin(a) * 0.29f, 0.019f, 0xFFF3D2, 0.95f * br);
            p(cos(a) * 0.29f, y, sin(a) * 0.29f, 0.042f, 0xFFD88A, 0.10f * br);
        }
        for (int i = 0; i < 14; i++) {   // light motes drifting down from it
            float ph = (t * 0.35f + h(i)) % 1f, a = i * 2.4f;
            p(cos(a) * 0.22f * (1 - ph * 0.4f), y + ph * 1.9f, sin(a) * 0.22f * (1 - ph * 0.4f), 0.014f, 0xFFF4D8, (1 - ph) * 0.6f);
        }
        disc(F, 0.45f, 0xFFE6B0, 0.16f * br);
    }

    // little lights that wander round you on their own lazy paths and blink
    private static void fireflies(float t) throws Exception {
        for (int i = 0; i < 18; i++) {
            float s = h(i) * 50, a = t * (0.3f + h(i + 7) * 0.4f) + s, R = 0.45f + h(i + 3) * 0.55f;
            float x = cos(a) * R + sin(t * 0.9f + s) * 0.15f, z = sin(a * 1.3f) * R, y = F - 0.3f - h(i + 11) * 1.8f + sin(t * 1.3f + s) * 0.18f;
            float blink = Math.max(0, sin(t * (1.5f + h(i + 5) * 2) + s));
            blink = blink * blink;
            p(x, y, z, 0.02f, 0xFFF6B0, 0.25f + 0.75f * blink);
            p(x, y, z, 0.06f, 0xFFD45C, 0.25f * blink);
        }
    }

    // a private snowfall: flakes drifting down in a column round you, frost gathering at your feet
    private static void snow(float t) throws Exception {
        disc(F - 0.002f, 0.7f, 0xEAF4FF, 0.3f);
        for (int i = 0; i < 46; i++) {
            float ph = (t * (0.18f + h(i) * 0.12f) + h(i + 9)) % 1f, a = h(i + 2) * TAU, R = 0.25f + h(i + 4) * 0.65f;
            float sway = sin(t * 1.2f + i) * 0.06f;
            float y = F - 2.4f + ph * 2.4f;
            p(cos(a) * R + sway, y, sin(a) * R + sway * 0.6f, 0.012f + h(i + 6) * 0.014f, 0xFFFFFF, Math.min(1, (1 - ph) * 4) * Math.min(1, ph * 6) * 0.9f);
        }
    }

    // pink petals falling in a slow spiral, tumbling as they go
    private static void sakura(float t) throws Exception {
        for (int i = 0; i < 30; i++) {
            float ph = (t * (0.12f + h(i) * 0.07f) + h(i + 1)) % 1f, a = h(i + 2) * TAU + ph * 3.5f, R = 0.35f + h(i + 3) * 0.6f;
            float y = F - 2.3f + ph * 2.3f, flip = Math.abs(sin(t * 3 + i));
            int c = mix(0xFFE0EC, 0xF07AA8, h(i + 5));
            float fade = Math.min(1, (1 - ph) * 5) * Math.min(1, ph * 5);
            p(cos(a) * R, y, sin(a) * R, 0.018f + 0.012f * flip, c, 0.9f * fade);
            p(cos(a) * R + 0.02f, y - 0.01f, sin(a) * R, 0.012f * flip, 0xFFF4F8, 0.6f * fade);
        }
        disc(F, 0.55f, 0xF7B8D0, 0.14f);
    }

    // a shell of tiny stars around you, each twinkling on its own beat, slowly turning
    private static void starlight(float t) throws Exception {
        for (int i = 0; i < 60; i++) {
            float u = h(i) * 2 - 1, a = h(i + 13) * TAU + t * 0.12f, r = (float) Math.sqrt(1 - u * u);
            float R = 0.75f + h(i + 21) * 0.2f;
            float x = cos(a) * r * R, z = sin(a) * r * R, y = F - 0.95f + u * 1.05f;
            float tw = 0.5f + 0.5f * sin(t * (2 + h(i + 3) * 4) + i);
            p(x, y, z, 0.008f + 0.012f * tw, h(i + 8) > 0.8f ? 0xFFE0C0 : 0xE0E8FF, 0.3f + 0.7f * tw);
            if (tw > 0.93f) p(x, y, z, 0.04f, 0xC8D6FF, (tw - 0.93f) * 6);
        }
    }

    // a wind funnel: particles whipping round you, tight at your feet and flaring out over your head
    private static void vortex(float t) throws Exception {
        for (int i = 0; i < 70; i++) {
            float hgt = (h(i) + t * 0.25f) % 1f, a = h(i + 5) * TAU + t * (4.5f - hgt * 2) + hgt * 6;
            float R = 0.18f + hgt * hgt * 0.85f;
            float y = F - hgt * 2.5f;
            int c = mix(0xF0FAFF, 0x6AB8D8, hgt);
            p(cos(a) * R, y, sin(a) * R, 0.012f + hgt * 0.02f, c, 0.75f * (float) Math.sin(Math.PI * hgt));
            p(cos(a - 0.15f) * R, y, sin(a - 0.15f) * R, 0.008f + hgt * 0.012f, c, 0.35f * (float) Math.sin(Math.PI * hgt));
        }
        disc(F, 0.4f, 0xBFE4F0, 0.18f);
    }

    // rings of light bursting out across the ground from your feet, one after another
    private static void shockwave(float t) throws Exception {
        for (int w = 0; w < 3; w++) {
            float ph = (t * 0.6f + w / 3f) % 1f, R = 0.15f + ph * 1.3f, a0 = 1 - ph;
            int n = 40;
            for (int i = 0; i < n; i++) {
                float a = i * TAU / n;
                p(cos(a) * R, F - 0.03f - (1 - ph) * 0.04f, sin(a) * R, 0.035f * (1 - ph * 0.5f), 0xBFE0FF, a0 * 0.8f);
            }
        }
        disc(F, 0.3f, 0x8FC8FF, 0.35f + 0.15f * sin(t * 6));
        for (int i = 0; i < 8; i++) {   // a few sparks kicked up
            float ph = (t * 0.9f + h(i)) % 1f, a = h(i + 3) * TAU;
            p(cos(a) * (0.2f + ph * 0.6f), F - sin((float) Math.PI * ph) * 0.5f, sin(a) * (0.2f + ph * 0.6f), 0.014f, 0xFFFFFF, 1 - ph);
        }
    }

    // falling streams of green glyph-dots in a ring around you, bright heads with fading tails
    private static void codeRain(float t) throws Exception {
        for (int c = 0; c < 14; c++) {
            float a = c * TAU / 14 + 0.2f, R = 0.62f + h(c) * 0.12f, x = cos(a) * R, z = sin(a) * R;
            float ph = (t * (0.5f + h(c + 4) * 0.5f) + h(c + 9)) % 1f, head = F - 2.5f + ph * 3.0f;
            for (int k = 0; k < 7; k++) {
                float y = head - k * 0.1f;
                if (y > F || y < F - 2.5f) continue;
                p(x, y, z, k == 0 ? 0.022f : 0.016f, k == 0 ? 0xE8FFF0 : 0x3CE882, k == 0 ? 0.95f : 0.7f - k * 0.09f);
            }
        }
        disc(F, 0.65f, 0x2AB868, 0.14f);
    }

    // a storm of embers pouring up off you, flickering, swirling in the heat
    private static void embers(float t) throws Exception {
        for (int i = 0; i < 56; i++) {
            float ph = (t * (0.4f + h(i) * 0.35f) + h(i + 2)) % 1f, a = h(i + 4) * TAU + ph * 2.2f, R = 0.15f + h(i + 6) * 0.45f + ph * 0.25f;
            float fl = 0.6f + 0.4f * sin(t * 18 + i * 3);
            int c = mix(0xFFE27A, 0xE8400A, ph);
            p(cos(a) * R, F - ph * 2.6f, sin(a) * R, (0.012f + h(i + 8) * 0.012f) * (1 - ph * 0.5f), c, (1 - ph) * fl);
        }
        disc(F, 0.55f, 0xFF6A1A, 0.22f + 0.06f * sin(t * 9));
    }

    // soap-clear bubbles rising round you, wobbling, and popping at the top
    private static void bubbles(float t) throws Exception {
        for (int i = 0; i < 16; i++) {
            float ph = (t * (0.18f + h(i) * 0.1f) + h(i + 1)) % 1f, a = h(i + 2) * TAU + sin(t + i) * 0.3f, R = 0.35f + h(i + 3) * 0.5f;
            float x = cos(a) * R + sin(t * 2 + i) * 0.04f, z = sin(a) * R, y = F - 0.1f - ph * 2.3f, s = 0.04f + h(i + 4) * 0.05f;
            if (ph < 0.92f) {
                for (int k = 0; k < 10; k++) {   // a bubble = a thin ring of points and a glint
                    float b = k * TAU / 10;
                    p(x + cos(b) * s * right[0], y + sin(b) * s, z + cos(b) * s * right[1], 0.007f, 0xDFF6FF, 0.55f);
                }
                p(x - s * 0.35f * right[0], y - s * 0.4f, z - s * 0.35f * right[1], 0.01f, 0xFFFFFF, 0.9f);
                p(x, y, z, s * 0.9f, 0x8CDCFF, 0.08f);
            } else {
                float k = (ph - 0.92f) / 0.08f;
                for (int d = 0; d < 6; d++) { float b = d * TAU / 6; p(x + cos(b) * s * (1 + k) * right[0], y + sin(b) * s * (1 + k), z + cos(b) * s * (1 + k) * right[1], 0.006f, 0xFFFFFF, 1 - k); }
            }
        }
    }

    // a two-armed spiral galaxy turning flat under your feet, its core glowing
    private static void galaxy(float t) throws Exception {
        disc(F - 0.004f, 0.3f, 0xE8D8FF, 0.45f);
        for (int arm = 0; arm < 2; arm++) for (int i = 0; i < 40; i++) {
            float k = i / 40f, a = arm * (float) Math.PI + k * 5.2f + t * 0.6f, R = 0.08f + k * 0.85f;
            float jit = (h(i * 2 + arm) - 0.5f) * 0.1f * k;
            int c = mix(0xF0E6FF, k < 0.5f ? 0x8C6CFF : 0x4AA0FF, k);
            p(cos(a) * R + jit, F - 0.02f, sin(a) * R - jit, 0.024f * (1 - k * 0.5f), c, 0.85f * (1 - k * 0.6f));
        }
        for (int i = 0; i < 16; i++) {   // loose stars around the disc
            float a = h(i) * TAU + t * 0.3f, R = 0.3f + h(i + 1) * 0.7f;
            p(cos(a) * R, F - 0.03f - h(i + 2) * 0.15f, sin(a) * R, 0.009f, 0xFFFFFF, 0.5f + 0.5f * sin(t * 3 + i));
        }
    }

    // a floating gold crown of points over your head, turning, with gems at the tips
    private static void crown(float t) throws Exception {
        float base = F - 2.0f + sin(t * 1.5f) * 0.025f, rot = t * 0.6f;
        for (int i = 0; i < 40; i++) {
            float a = i * TAU / 40 + rot;
            p(cos(a) * 0.26f, base, sin(a) * 0.26f, 0.022f, 0xFFD23C, 0.85f);
        }
        for (int s = 0; s < 8; s++) {
            float a = s * TAU / 8 + rot;
            for (int k = 1; k <= 4; k++) p(cos(a) * 0.26f * (1 - k * 0.02f), base - k * 0.04f, sin(a) * 0.26f * (1 - k * 0.02f), 0.02f - k * 0.002f, 0xFFE27A, 0.8f);
            int gem = s % 2 == 0 ? 0xFF7A9A : 0x7AC8FF;
            p(cos(a) * 0.25f, base - 0.2f, sin(a) * 0.25f, 0.026f, gem, 0.95f);
            p(cos(a) * 0.25f, base - 0.2f, sin(a) * 0.25f, 0.06f, gem, 0.2f);
        }
    }

    // little hearts (each drawn in dots) floating up round you and fading
    private static final float[][] HEART = new float[18][];
    static { for (int i = 0; i < 18; i++) { double a = i * Math.PI * 2 / 18; HEART[i] = new float[] { (float) (16 * Math.pow(Math.sin(a), 3)) / 17f, -(float) (13 * Math.cos(a) - 5 * Math.cos(2 * a) - 2 * Math.cos(3 * a) - Math.cos(4 * a)) / 17f }; } }
    private static void hearts(float t) throws Exception {
        for (int i = 0; i < 6; i++) {
            float ph = (t * 0.22f + i / 6f) % 1f, a = i * 1.9f + t * 0.2f, R = 0.55f;
            float cx = cos(a) * R, cz = sin(a) * R, cy = F - 0.5f - ph * 1.8f, s = 0.07f + 0.03f * sin(t * 6 + i), fade = (float) Math.sin(Math.PI * ph);
            for (float[] q : HEART) p(cx + q[0] * s * right[0], cy + q[1] * s, cz + q[0] * s * right[1], 0.012f, 0xFF7AA8, 0.9f * fade);
            p(cx, cy, cz, s * 0.8f, 0xFF4A7A, 0.18f * fade);
        }
        disc(F, 0.5f, 0xFF8AB0, 0.15f);
    }

    // a glowing nucleus at your chest, three electrons racing round it on crossed orbits
    private static void atom(float t) throws Exception {
        float cy = F - 1.1f, pulse = 0.8f + 0.2f * sin(t * 5);
        p(0, cy, 0, 0.05f, 0xFFFFFF, 0.6f * pulse);
        p(0, cy, 0, 0.12f, 0x7AE0FF, 0.15f * pulse);
        for (int o = 0; o < 3; o++) {
            float spin = o * TAU / 3, tilt = 1.15f;
            for (int i = 0; i < 30; i++) { float[] q = orbit(i * TAU / 30, 0.62f, tilt, spin); p(q[0], cy + q[1], q[2], 0.008f, 0x9AE8FF, 0.3f); }
            for (int k = 0; k < 8; k++) { float[] q = orbit(t * 4.5f + o * 2.1f - k * 0.08f, 0.62f, tilt, spin); p(q[0], cy + q[1], q[2], 0.04f - k * 0.004f, k == 0 ? 0xFFFFFF : 0x7AE0FF, k == 0 ? 1 : 0.65f - k * 0.07f); }
        }
    }

    // dark smoke curling up off you, with a few violet sparks inside it
    private static void shadow(float t) throws Exception {
        disc(F, 0.7f, 0x0A0810, 0.55f);
        for (int i = 0; i < 40; i++) {
            float ph = (t * (0.22f + h(i) * 0.1f) + h(i + 1)) % 1f, a = h(i + 2) * TAU + ph * 2.5f + t * 0.3f, R = 0.2f + h(i + 3) * 0.35f + ph * 0.3f;
            p(cos(a) * R, F - ph * 2.3f, sin(a) * R, 0.05f + ph * 0.09f, mix(0x141018, 0x2A2238, h(i + 4)), 0.45f * (float) Math.sin(Math.PI * ph));
        }
        for (int i = 0; i < 10; i++) {
            float ph = (t * 0.5f + h(i + 30)) % 1f, a = h(i + 31) * TAU;
            p(cos(a) * 0.4f, F - ph * 2f, sin(a) * 0.4f, 0.012f, 0xB48CFF, (1 - ph) * 0.8f);
        }
    }

    // a standing ring of beads through every colour, turning round you like a prism splitting light
    private static void prism(float t) throws Exception {
        float cy = F - 1.0f;
        for (int i = 0; i < 44; i++) {
            float a = i * TAU / 44 + t * 0.9f, R = 0.68f;
            float y = cy + sin(a * 2 + t * 1.4f) * 0.35f;
            int c = hsv(i / 44f + t * 0.08f, 0.45f, 1f);
            p(cos(a) * R, y, sin(a) * R, 0.026f, c, 0.9f);
            p(cos(a) * R, y, sin(a) * R, 0.06f, c, 0.12f);
        }
        disc(F, 0.6f, hsv(t * 0.08f, 0.3f, 1f), 0.16f);
    }

    // two rings of glowing rune marks at your waist, turning against each other
    private static void runes(float t) throws Exception {
        for (int ring = 0; ring < 2; ring++) {
            float y = F - 0.75f - ring * 0.5f, R = 0.62f - ring * 0.08f, dir = ring == 0 ? 1 : -1;
            for (int r = 0; r < 10; r++) {
                float a = r * TAU / 10 + t * 0.7f * dir, x = cos(a) * R, z = sin(a) * R;
                int seed = r * 7 + ring * 31;
                for (int k = 0; k < 5; k++) {   // each rune: a little glyph of dots, tangent to the ring
                    float gx = (h(seed + k) - 0.5f) * 0.12f, gy = (h(seed + k + 50) - 0.5f) * 0.14f;
                    p(x - sin(a) * gx, y + gy, z + cos(a) * gx, 0.011f, 0xC8FFF0, 0.85f);
                }
                p(x, y, z, 0.08f, 0x2AB8A0, 0.1f);
            }
        }
        disc(F, 0.62f, 0x5AE0C8, 0.18f + 0.06f * sin(t * 2));
    }

    // a single comet looping round you with a long fading tail
    private static void comet(float t) throws Exception {
        for (int k = 0; k < 34; k++) {
            float a = t * 2.2f - k * 0.07f, R = 0.75f;
            float y = F - 1.1f + sin(a * 0.5f) * 0.55f;
            float fade = 1 - k / 34f;
            p(cos(a) * R, y, sin(a) * R, (k == 0 ? 0.06f : 0.035f) * (0.4f + 0.6f * fade), k == 0 ? 0xFFFFFF : mix(0xE8F4FF, 0x5A8ADB, 1 - fade), k == 0 ? 1 : fade * 0.75f);
        }
        float a = t * 2.2f;
        p(cos(a) * 0.75f, F - 1.1f + sin(a * 0.5f) * 0.55f, sin(a) * 0.75f, 0.14f, 0xBFE4FF, 0.2f);
    }

    // a curtain of northern lights wrapped round you, rippling, green at the hem and violet at the top
    private static void veil(float t) throws Exception {
        int cols = 30;
        for (int c = 0; c < cols; c++) {
            float a = c * TAU / cols + t * 0.15f, R = 0.7f + sin(a * 3 + t * 1.2f) * 0.08f, x = cos(a) * R, z = sin(a) * R;
            float glow = 0.5f + 0.5f * sin(a * 4 - t * 1.8f);
            for (int k = 0; k < 6; k++) {
                float hk = k / 5f, y = F - 0.4f - hk * 1.7f;
                p(x, y, z, 0.035f, mix(0x2BF5A4, 0x8A5CF0, hk), (0.18f + 0.45f * glow) * (1 - hk * 0.5f));
            }
        }
        disc(F, 0.7f, 0x2BD89A, 0.12f);
    }

    // a string of warm Christmas bulbs wound round you, each twinkling on its own beat, a gold star over your head
    private static final int[] BULBS = { 0xD97F7B, 0xE8C77A, 0xBFD8EA, 0x6FB08A };
    private static void xmasLights(float t) throws Exception {
        int n = 40;
        for (int i = 0; i < n; i++) {
            float k = i / (float) n, a = k * TAU * 3.2f + t * 0.35f, R = 0.62f - k * 0.18f, y = F - 0.15f - k * 1.75f;
            float x = cos(a) * R, z = sin(a) * R;
            p(x, y, z, 0.006f, 0x2A3A2E, 0.6f);   // the wire
            if (i % 2 == 0) {
                float on = 0.35f + 0.65f * Math.max(0, sin(t * 3.1f + i * 1.7f));
                int c = BULBS[(i / 2) % 4];
                p(x, y, z, 0.024f, c, 0.55f + 0.45f * on);
                p(x, y, z, 0.07f, c, 0.16f * on);
            }
        }
        float sy = F - 2.15f + sin(t * 1.4f) * 0.03f, sp = 0.85f + 0.15f * sin(t * 2.2f);
        for (int r = 0; r < 5; r++) {   // the star: five short rays of beads
            float a = r * TAU / 5 - (float) Math.PI / 2 + t * 0.5f;
            for (int k = 0; k < 4; k++) p(cos(a) * k * 0.03f * right[0], sy + sin(a) * k * 0.03f, cos(a) * k * 0.03f * right[1], 0.022f - k * 0.004f, 0xF6E4AE, 0.95f * sp);
        }
        p(0, sy, 0, 0.11f, 0xE8C77A, 0.22f * sp);
        for (int i = 0; i < 14; i++) {   // a little snow
            float ph = (t * 0.2f + h(i + 70)) % 1f, a = h(i + 71) * TAU, R = 0.3f + h(i + 72) * 0.6f;
            p(cos(a) * R, F - 2.3f + ph * 2.3f, sin(a) * R, 0.012f, 0xFFFFFF, Math.min(1, (1 - ph) * 4) * Math.min(1, ph * 6) * 0.8f);
        }
    }

    // soft-red and white ribbons twisting up round you like a candy cane, little sparkles at the tips
    private static void candySwirl(float t) throws Exception {
        for (int s2 = 0; s2 < 4; s2++) for (int i = 0; i < 18; i++) {
            float k = ((i / 18f) + t * 0.18f) % 1f, a = k * TAU * 1.6f + s2 * TAU / 4 + t * 0.8f, R = 0.5f - k * 0.12f;
            float fade = (float) Math.sin(Math.PI * k);
            p(cos(a) * R, F - 0.1f - k * 2.1f, sin(a) * R, 0.035f, s2 % 2 == 0 ? 0xD97F7B : 0xF4F7FA, 0.85f * fade);
        }
        for (int i = 0; i < 8; i++) {
            float ph = (t * 0.6f + h(i + 90)) % 1f, a = h(i + 91) * TAU;
            p(cos(a) * 0.35f, F - 2.2f - ph * 0.3f, sin(a) * 0.35f, 0.012f, 0xFFF4E0, (1 - ph) * 0.9f);
        }
        disc(F, 0.55f, 0xD97F7B, 0.16f);
    }
}
