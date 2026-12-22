package orbit.agent;

import java.lang.reflect.Method;

/**
 * Drawing helpers for Orbit's menus: rounded, gradient, glowing shapes drawn at the screen's real pixel resolution
 * (not in chunky GUI pixels), switches and key chips, and text in Orbit's menu font (Poppins, from the menu theme)
 * when it is loaded. Coordinates are GUI units, like everything else in the HUD editor.
 */
final class Ui {
    private Ui() {}

    private static Method matrices, push, pop, scale, drawStyled, widthStyled, literal, fillStyle, gradient, windowOf, scaleOf;
    private static float gs = 2;
    static Object ctx; private static Object mat;

    private static void init(Object c) throws Exception {
        if (matrices != null) return;
        ClassLoader cl = c.getClass().getClassLoader();
        Class<?> dc = Class.forName("net.minecraft.class_332", false, cl), tr = Class.forName("net.minecraft.class_327", false, cl);
        Class<?> text = Class.forName("net.minecraft.class_2561", false, cl), mc = Class.forName("net.minecraft.class_310", false, cl);
        matrices = dc.getMethod("method_51448");
        drawStyled = dc.getMethod("method_51439", tr, text, int.class, int.class, int.class, boolean.class);
        widthStyled = tr.getMethod("method_27525", Class.forName("net.minecraft.class_5348", false, cl));
        literal = text.getMethod("method_43470", String.class);
        fillStyle = Class.forName("net.minecraft.class_5250", false, cl).getMethod("method_27696", Class.forName("net.minecraft.class_2583", false, cl));
        gradient = dc.getMethod("method_25296", int.class, int.class, int.class, int.class, int.class, int.class);
        windowOf = mc.getMethod("method_22683");
        scaleOf = Class.forName("net.minecraft.class_1041", false, cl).getMethod("method_4495");
    }

    // Hot calls as MethodHandles (direct calls once JIT-compiled) instead of Method.invoke, which boxes every argument:
    // a menu frame makes a few hundred of these.
    private static java.lang.invoke.MethodHandle hPush, hPop, hScale, hGradient, hDrawTex, hStyled, hWidthStyled, hTranslate, hRotate;

    /** A straight line of width w (GUI units), drawn as one rotated fill in physical pixels. */
    static void line(float x1, float y1, float x2, float y2, float w, int color) {
        try {
            if (hTranslate == null) {
                Class<?> m = mat.getClass();
                hTranslate = mh(m.getMethod("translate", float.class, float.class), void.class, Object.class, float.class, float.class);
                hRotate = mh(m.getMethod("rotate", float.class), void.class, Object.class, float.class);
            }
            color = fa(color);
            float dx = x2 - x1, dy = y2 - y1, len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len < 0.01f) return;
            hPush.invokeExact(mat);
            hTranslate.invokeExact(mat, x1, y1);
            hRotate.invokeExact(mat, (float) Math.atan2(dy, dx));
            hScale.invokeExact(mat, 1 / gs, 1 / gs);
            int h = Math.max(1, Math.round(w * gs));
            grad(0, -h / 2, Math.round(len * gs), h - h / 2, color, color);
            hPop.invokeExact(mat);
        } catch (Throwable t) { throw wrap(t); }
    }
    private static java.lang.invoke.MethodHandle mh(Method m, Class<?> ret, Class<?>... params) throws IllegalAccessException {
        return java.lang.invoke.MethodHandles.lookup().unreflect(m).asType(java.lang.invoke.MethodType.methodType(ret, params));
    }
    private static RuntimeException wrap(Throwable t) { return t instanceof RuntimeException r ? r : new RuntimeException(t); }
    private static void pushScale(float sx, float sy) { try { hPush.invokeExact(mat); hScale.invokeExact(mat, sx, sy); } catch (Throwable t) { throw wrap(t); } }
    private static void popM() { try { hPop.invokeExact(mat); } catch (Throwable t) { throw wrap(t); } }
    private static void grad(int x1, int y1, int x2, int y2, int top, int bottom) {
        if (top == bottom && dot != null) { if (x2 != x1 && y2 != y1) tex(dot.id, Math.min(x1, x2), Math.min(y1, y2), dot.u + 1.5f, dot.v + 1.5f, Math.abs(x2 - x1), Math.abs(y2 - y1), 1, 1, AS, AS, top); return; }
        try { hGradient.invokeExact(ctx, x1, y1, x2, y2, top, bottom); } catch (Throwable t) { throw wrap(t); } }
    private static void tex(Object id, int x, int y, float u, float v, int w, int h, int uw, int vh, int tw, int th, int color) {
        try { hDrawTex.invokeExact(ctx, pipeline, id, x, y, u, v, w, h, uw, vh, tw, th, color); } catch (Throwable t) { throw wrap(t); }
    }

    /** MinecraftClient: Hud's, or (before the HUD has ever drawn, e.g. on the loading screen) the one set here. */
    static volatile Object early;
    static Object mc() { Object c = Hud.client(); return c != null ? c : early; }

    /** Multiplies every colour drawn (rrect, text, image, line) by this alpha: fades whole menus in. Gradients draw as
     *  their mid colour while fading, so a fade never bakes a texture per alpha step. */
    static float alpha = 1f;
    static int fa(int c) { if (alpha >= 1f) return c; return (Math.round((c >>> 24) * Math.max(0f, alpha)) << 24) | (c & 0xFFFFFF); }

    /** A PNG from the agent jar (e.g. /orbit/ui/word_32.png) as a texture: {id, width, height}, or null if missing. Kept. */
    private static final java.util.HashMap<String, Object[]> pngs = new java.util.HashMap<>();
    private static Method readPng, pngW, pngH;
    static Object[] png(String path) throws Exception {
        if (pngs.containsKey(path)) return pngs.get(path);
        texInit();
        Object[] out = null;
        try (java.io.InputStream in = Ui.class.getResourceAsStream(path)) {
            if (in != null) {
                if (readPng == null) {
                    Class<?> img = Class.forName("net.minecraft.class_1011", false, ctx.getClass().getClassLoader());
                    readPng = img.getMethod("method_4309", java.io.InputStream.class); pngW = img.getMethod("method_4307"); pngH = img.getMethod("method_4323");
                }
                Object im = readPng.invoke(null, in);
                Object id = identifier.invoke(null, "orbit", "ui/png_" + pngs.size());
                java.util.function.Supplier<String> label = () -> "Orbit UI " + path;
                out = new Object[] { id, pngW.invoke(im), pngH.invoke(im) };
                Object tex = backed.newInstance(label, im);
                if (path.startsWith("/orbit/thumbs/")) smooth(tex);
                register.invoke(textureManager.invoke(mc()), id, tex);
            }
        }
        pngs.put(path, out);
        return out;
    }
    /** Pictures that are not drawn 1:1: Minecraft picks the nearest pixel unless told otherwise. */
    private static void smooth(Object tex) {
        try {
            ClassLoader cl = ctx.getClass().getClassLoader(); Class<?> filter = Class.forName("com.mojang.blaze3d.textures.FilterMode", false, cl);
            Object cache = Class.forName("com.mojang.blaze3d.systems.RenderSystem", false, cl).getMethod("getSamplerCache").invoke(null);
            java.lang.reflect.Field f = Class.forName("net.minecraft.class_1044", false, cl).getDeclaredField("field_63613"); f.setAccessible(true);
            f.set(tex, cache.getClass().getMethod("method_76521", filter, boolean.class).invoke(cache, filter.getField("LINEAR").get(null), false));
        } catch (Throwable t) { System.out.println("[Orbit] smooth pictures off: " + t); }
    }
    private static final int[] WORD_H = { 12, 14, 16, 18, 20, 24, 28, 32, 36, 40, 48, 56, 64, 72, 80, 96, 112, 128 };
    /** The Orbit lockup (planet + ORBIT) about `h` GUI units tall, drawn 1:1 in real pixels from the baked size nearest
     *  below. Returns its width in GUI units (0 if missing). Centred on cx when centre is true, else left edge at x. */
    static float word(float x, float y, float h, boolean centre, int tint) throws Exception {
        int want = Math.round(h * gs), pick = WORD_H[0];
        for (int s : WORD_H) if (s <= want) pick = s;
        Object[] p = png("/orbit/ui/word_" + pick + ".png");
        if (p == null) return 0;
        int iw = (Integer) p[1], ih = (Integer) p[2];
        float w = iw / gs, hh = ih / gs;
        float x0 = centre ? x - w / 2 : x, y0 = y + (h - hh) / 2;
        image(p[0], Math.round(x0 * gs) / gs, Math.round(y0 * gs) / gs, w, hh, 0, 0, iw, ih, iw, ih, tint);
        return w;
    }
    /** Scales everything drawn until pop() by s around (cx, cy): menu open / close. */
    private static void translate() throws Exception {
        if (hTranslate != null) return;
        Class<?> m = mat.getClass();
        hTranslate = mh(m.getMethod("translate", float.class, float.class), void.class, Object.class, float.class, float.class);
        hRotate = mh(m.getMethod("rotate", float.class), void.class, Object.class, float.class);
    }
    /** The nearest size to `want` at which a 16-pixel item picture lands on whole screen pixels. */
    static float crisp(float want) { return Math.max(1, Math.round(want * gs / 16)) * 16 / gs; }
    static void push(float cx, float cy, float sc) throws Exception {
        translate();
        try { hPush.invokeExact(mat); hTranslate.invokeExact(mat, cx, cy); hScale.invokeExact(mat, sc, sc); hTranslate.invokeExact(mat, -cx, -cy); } catch (Throwable t) { throw wrap(t); }
    }
    static void pop() { popM(); }
    /** Clips drawing to a GUI-unit box until unclip(). */
    private static java.lang.invoke.MethodHandle hScissor, hUnscissor;
    static void clip(float x1, float y1, float x2, float y2) throws Exception {
        if (hScissor == null) {
            hScissor = mh(ctx.getClass().getMethod("method_44379", int.class, int.class, int.class, int.class), void.class, Object.class, int.class, int.class, int.class, int.class);
            hUnscissor = mh(ctx.getClass().getMethod("method_44380"), void.class, Object.class);
        }
        try { hScissor.invokeExact(ctx, (int) Math.floor(x1), (int) Math.floor(y1), (int) Math.ceil(x2), (int) Math.ceil(y2)); } catch (Throwable t) { throw wrap(t); }
    }
    static void unclip() { try { hUnscissor.invokeExact(ctx); } catch (Throwable t) { throw wrap(t); } }

    /** Set by full-screen Orbit menus (Wardrobe, Ranked) each frame they draw; the screen effects skip while covered. */
    static volatile long coveredAt;
    static boolean covered() { return System.currentTimeMillis() - coveredAt < 150; }
    /** Screen pixels per GUI unit, as of the last frame(). */
    static float scale() { return gs; }

    /** Call once per frame before drawing. */
    static void frame(Object c) throws Exception {
        // Called by ~10 features a frame with the same context: the matrices and GUI scale only change with it
        // (or once a frame at most), so a repeat call with the same context within 2 ms is free.
        long t0 = System.nanoTime();
        if (c == ctx && c != null && mat != null && t0 - frameAt < 2_000_000L) return;
        frameAt = t0;
        init(c);
        ctx = c;
        if (hMatrices == null) {
            java.lang.invoke.MethodType oo = java.lang.invoke.MethodType.methodType(Object.class, Object.class);
            hMatrices = java.lang.invoke.MethodHandles.publicLookup().unreflect(matrices).asType(oo);
            hWindowOf = java.lang.invoke.MethodHandles.publicLookup().unreflect(windowOf).asType(oo);
            hScaleOf = java.lang.invoke.MethodHandles.publicLookup().unreflect(scaleOf).asType(java.lang.invoke.MethodType.methodType(double.class, Object.class));
        }
        try { mat = (Object) hMatrices.invokeExact(c); } catch (Exception | Error e) { throw e; } catch (Throwable e) { throw new RuntimeException(e); }
        if (push == null) {
            Class<?> m = mat.getClass(); push = m.getMethod("pushMatrix"); pop = m.getMethod("popMatrix"); scale = m.getMethod("scale", float.class, float.class);
            hPush = mh(push, void.class, Object.class); hPop = mh(pop, void.class, Object.class); hScale = mh(scale, void.class, Object.class, float.class, float.class);
            hGradient = mh(gradient, void.class, Object.class, int.class, int.class, int.class, int.class, int.class, int.class);
            hStyled = mh(drawStyled, void.class, Object.class, Object.class, Object.class, int.class, int.class, int.class, boolean.class);
            hWidthStyled = mh(widthStyled, int.class, Object.class, Object.class);
        }
        try { gs = Math.max(1, (float) (double) hScaleOf.invokeExact((Object) hWindowOf.invokeExact(mc()))); } catch (Exception | Error e) { throw e; } catch (Throwable e) { throw new RuntimeException(e); }
        long now = System.nanoTime();
        if (now - textsAt > 2_000_000_000L) { texts.clear(); widths.clear(); textsAt = now; }   // bounded, and font changes show within 2 s
    }

    private static long frameAt;
    private static java.lang.invoke.MethodHandle hMatrices, hWindowOf, hScaleOf;
    private static int lerp(int a, int b, float t) {
        int r = 0;
        for (int s = 0; s < 32; s += 8) {
            int ca = (a >>> s) & 255, cb = (b >>> s) & 255;
            r |= Math.round(ca + (cb - ca) * t) << s;
        }
        return r;
    }

    // Rounded corners come from a small texture per radius (a white anti-aliased circle, made once and kept), drawn
    // tinted: a box is 4 corner quads + 3 fills. Drawing corners as 1-pixel strips was ~70 draw calls a box and
    // dropped FPS with the Right Shift panel open.
    private static final java.util.Map<Integer, Spot> circles = new java.util.HashMap<>();
    private static Method drawTex, setColor, register, identifier, textureManager;
    private static java.lang.reflect.Constructor<?> newImage, backed;
    private static Object pipeline;
    private static boolean texOff;
    /** Draws the region (u, v, uw, vh) of a texture (texW x texH pixels) into the GUI box x, y, w, h. */
    static void image(Object id, float x, float y, float w, float h, float u, float v, float uw, float vh, int texW, int texH) throws Exception {
        image(id, x, y, w, h, u, v, uw, vh, texW, texH, 0xFFFFFFFF);
    }
    /** As image(), multiplied by an ARGB tint (alpha fades it). */
    static void image(Object id, float x, float y, float w, float h, float u, float v, float uw, float vh, int texW, int texH, int tint) throws Exception {
        if (id == null) return;
        texInit();
        tint = fa(tint);
        pushScale(1 / gs, 1 / gs);
        try { tex(id, Math.round(x * gs), Math.round(y * gs), u, v, Math.round(w * gs), Math.round(h * gs), Math.round(uw), Math.round(vh), texW, texH, tint); }
        finally { popM(); }
    }

    // A 1-pixel-wide vertical strip texture (top row first), made once per key and kept: lets an animated effect draw a
    // multi-band gradient column with one call. Keys are few (one per colour), so no eviction.
    private static final java.util.HashMap<String, Object> strips = new java.util.HashMap<>();
    static Object strip(String key, int[] argbTopToBottom) throws Exception { return strip(key, argbTopToBottom, false); }
    /** A w x h ARGB image (row-major) as a texture, made once per key and kept. */
    static Object image(String key, int w, int h, int[] argb) throws Exception {
        Object id = strips.get(key);
        if (id != null) return id;
        texInit();
        if (hSetArgb == null) hSetArgb = mh(setColor, void.class, Object.class, int.class, int.class, int.class);
        Object im = newImage.newInstance(w, h, false);
        try { for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) hSetArgb.invokeExact(im, x, y, argb[y * w + x]); } catch (Throwable t) { throw wrap(t); }
        id = identifier.invoke(null, "orbit", "ui/img_" + strips.size());
        java.util.function.Supplier<String> label = () -> "Orbit UI image";
        register.invoke(textureManager.invoke(mc()), id, backed.newInstance(label, im));
        strips.put(key, id);
        return id;
    }
    /** horizontal: an N x 1 strip, left to right. */
    static Object strip(String key, int[] argb, boolean horizontal) throws Exception {
        Object id = strips.get(key);
        if (id != null) return id;
        texInit();
        if (hSetArgb == null) hSetArgb = mh(setColor, void.class, Object.class, int.class, int.class, int.class);
        Object im = horizontal ? newImage.newInstance(argb.length, 1, false) : newImage.newInstance(1, argb.length, false);
        try { for (int i = 0; i < argb.length; i++) hSetArgb.invokeExact(im, horizontal ? i : 0, horizontal ? 0 : i, argb[i]); } catch (Throwable t) { throw wrap(t); }
        id = identifier.invoke(null, "orbit", "ui/strip_" + strips.size());
        java.util.function.Supplier<String> label = () -> "Orbit UI strip";
        register.invoke(textureManager.invoke(mc()), id, backed.newInstance(label, im));
        strips.put(key, id);
        return id;
    }
    static void texReady() throws Exception { texInit(); }

    // The atlas: every small shape, and a white dot for plain fills, in one texture. Minecraft makes one draw of everything
    // that follows each other with the same texture, and a draw costs the same whatever its size: three waypoint markers
    // were 17 of a fight's 26 GUI draws. Shapes over 24k pixels (windows, tiles) keep a texture of their own.
    private static final int AS = 1024;
    private record Spot(Object id, int u, int v) {}
    private static Spot dot; private static Object sheetId, sheetImage, sheetGpu; private static int shelfX, shelfY, shelfH; private static boolean noAtlas;
    private static Method getDevice, encoder, writePart;
    /** Room for w x h pixels, or null when there is none. Write them with hSetArgb on sheetImage, then sheetDone. */
    private static Spot spot(int w, int h) throws Exception {
        if (noAtlas || w > 400 || h > 200 || w * h > 24_000) return null;
        texInit();
        if (hSetArgb == null) hSetArgb = mh(setColor, void.class, Object.class, int.class, int.class, int.class);
        if (sheetId == null) try {
            ClassLoader cl = ctx.getClass().getClassLoader(); Class<?> rs = Class.forName("com.mojang.blaze3d.systems.RenderSystem", false, cl), gpu = Class.forName("com.mojang.blaze3d.textures.GpuTexture", false, cl), im = newImage.getDeclaringClass();
            getDevice = rs.getMethod("getDevice"); encoder = getDevice.getReturnType().getMethod("createCommandEncoder");
            writePart = encoder.getReturnType().getMethod("writeToTexture", gpu, im, int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class);
            sheetImage = newImage.newInstance(AS, AS, true);
            for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) setColor.invoke(sheetImage, x, y, 0xFFFFFFFF);
            java.util.function.Supplier<String> label = () -> "Orbit UI atlas";
            Object id = identifier.invoke(null, "orbit", "ui/atlas"), t = backed.newInstance(label, sheetImage);
            register.invoke(textureManager.invoke(mc()), id, t);
            sheetGpu = Class.forName("net.minecraft.class_1044", false, cl).getMethod("method_68004").invoke(t); sheetId = id; dot = new Spot(id, 0, 0); shelfX = 6; shelfH = 4;
        } catch (Throwable t) { noAtlas = true; System.out.println("[Orbit] UI atlas off: " + t); return null; }
        if (shelfX + w + 1 > AS) { shelfX = 0; shelfY += shelfH + 1; shelfH = 0; }
        if (shelfY + h + 1 > AS) return null;   // full: until the GUI scale changes the rest have textures of their own
        Spot s = new Spot(sheetId, shelfX, shelfY); shelfX += w + 1; shelfH = Math.max(shelfH, h);
        return s;
    }
    private static void sheetDone(Spot s, int w, int h) throws Exception { writePart.invoke(encoder.invoke(getDevice.invoke(null)), sheetGpu, sheetImage, 0, 0, s.u, s.v, w, h, s.u, s.v); }
    private static int aw(Spot s, int w) { return s.id == sheetId ? AS : w; }
    /** A NativeImage filled from ARGB pixels: no GPU work, so any thread may call it once texReady() ran. */
    static Object nativeImage(int w, int h, int[] argb) throws Exception {
        Object im = newImage.newInstance(w, h, false);
        java.lang.invoke.MethodHandle set = mh(setColor, void.class, Object.class, int.class, int.class, int.class);   // direct calls, no boxing per pixel
        try { for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) set.invokeExact(im, x, y, argb[y * w + x]); } catch (Throwable e) { throw wrap(e); }
        return im;
    }
    /** Uploads a NativeImage under a fixed name; the texture it replaces is closed by the texture manager (render thread). */
    static Object registerSlot(String path, Object nativeImage) throws Exception {
        texInit();
        Object id = identifier.invoke(null, "orbit", path);
        java.util.function.Supplier<String> label = () -> "Orbit lyric";
        register.invoke(textureManager.invoke(mc()), id, backed.newInstance(label, nativeImage));
        return id;
    }
    // A texture redrawn in place (Hud's swing ring): {id, NativeImageBackedTexture, NativeImage}. Re-registering under
    // the same name closes the previous one, so a size change never leaks.
    private static java.lang.invoke.MethodHandle hUpload;
    static Object[] canvas(String path, int w, int h) throws Exception {
        texInit();
        if (hSetArgb == null) hSetArgb = mh(setColor, void.class, Object.class, int.class, int.class, int.class);
        if (hUpload == null) hUpload = mh(backed.getDeclaringClass().getMethod("method_4524"), void.class, Object.class);
        Object im = newImage.newInstance(w, h, false);
        Object[] c = { identifier.invoke(null, "orbit", path), null, im };
        canvasClear(c, w, h);   // NativeImage memory starts uninitialised
        java.util.function.Supplier<String> label = () -> "Orbit canvas " + path;
        c[1] = backed.newInstance(label, im);
        register.invoke(textureManager.invoke(mc()), c[0], c[1]);
        return c;
    }
    static void canvasClear(Object[] c, int w, int h) {
        try { for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) hSetArgb.invokeExact(c[2], x, y, 0); } catch (Throwable t) { throw wrap(t); }
    }
    /** Writes argb[i] at pixel idx[i] (row-major, width w) for i < count, then uploads the image. */
    static void canvasPut(Object[] c, int w, int[] idx, int[] argb, int count) {
        try {
            for (int i = 0; i < count; i++) hSetArgb.invokeExact(c[2], idx[i] % w, idx[i] / w, argb[i]);
            hUpload.invokeExact(c[1]);
        } catch (Throwable t) { throw wrap(t); }
    }
    private static void texInit() throws Exception {
        if (drawTex == null) {
            ClassLoader cl = ctx.getClass().getClassLoader();
            Class<?> img = Class.forName("net.minecraft.class_1011", false, cl), ident = Class.forName("net.minecraft.class_2960", false, cl);
            Class<?> pipe = Class.forName("com.mojang.blaze3d.pipeline.RenderPipeline", false, cl);
            pipeline = Class.forName("net.minecraft.class_10799", false, cl).getField("field_56883").get(null);   // RenderPipelines.GUI_TEXTURED
            drawTex = Refl.method(ctx, "method_25293", pipe, ident, int.class, int.class, float.class, float.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class);
            hDrawTex = mh(drawTex, void.class, Object.class, Object.class, Object.class, int.class, int.class, float.class, float.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class);
            newImage = img.getConstructor(int.class, int.class, boolean.class);
            setColor = img.getMethod("method_61941", int.class, int.class, int.class);
            backed = Class.forName("net.minecraft.class_1043", false, cl).getConstructor(java.util.function.Supplier.class, img);
            textureManager = mc().getClass().getMethod("method_1531");
            register = Class.forName("net.minecraft.class_1060", false, cl).getMethod("method_4616", ident, Class.forName("net.minecraft.class_1044", false, cl));
            identifier = ident.getMethod("method_60655", String.class, String.class);
        }
    }
    private static Spot circle(int r) throws Exception {
        Spot id = circles.get(r);
        if (id != null) return id;
        texInit();
        int d = r * 2;
        Spot at = spot(d, d);
        Object im = at != null ? sheetImage : newImage.newInstance(d, d, false); int ox = at == null ? 0 : at.u, oy = at == null ? 0 : at.v;
        for (int y = 0; y < d; y++) for (int x = 0; x < d; x++) {
            int hits = 0;   // 4x4 samples per pixel for smooth edges
            for (int sy = 0; sy < 4; sy++) for (int sx = 0; sx < 4; sx++) {
                double px = x + (sx + 0.5) / 4 - r, py = y + (sy + 0.5) / 4 - r;
                if (px * px + py * py <= (double) r * r) hits++;
            }
            setColor.invoke(im, ox + x, oy + y, (Math.round(hits * 255 / 16f) << 24) | 0xFFFFFF);
        }
        if (at != null) sheetDone(id = at, d, d);
        else {
            Object own = identifier.invoke(null, "orbit", "ui/circle_" + r);
            java.util.function.Supplier<String> label = () -> "Orbit UI corner";
            register.invoke(textureManager.invoke(mc()), own, backed.newInstance(label, im)); id = new Spot(own, 0, 0);
        }
        circles.put(r, id);
        return id;
    }

    // Baked shapes: each distinct rounded box (pixel size, radius, colours) is drawn once into its own texture and then
    // costs one draw call instead of 4-7. Every GUI draw costs ~0.8 us on the render thread whatever its size, and a
    // menu has ~150 rounded shapes, so the HUD panel spent ~700 us a frame on corners and bands alone.
    // Ownership: textures belong to this map and are destroyed when the GUI scale changes. Budget: shapes up to 250k
    // pixels, 6M pixels in total; past that new shapes use the corner-quad path, never unbounded memory.
    private record Shape(int w, int h, int r, int top, int bottom) {}
    private static final java.util.HashMap<Shape, Integer> seen = new java.util.HashMap<>();
    private static final java.util.HashMap<Shape, Spot> bakedShapes = new java.util.HashMap<>();
    private static long bakedPixels;
    private static float bakedScale;
    private static int bakedSeq;
    private static java.lang.invoke.MethodHandle hSetArgb;
    private static Method destroy;
    private static Spot baked(int w, int h, int r, int top, int bottom) throws Exception {
        if (w <= 0 || h <= 0) return null;
        if (bakedScale != gs) clearBaked();
        boolean solid = top == bottom;
        Shape k = solid ? new Shape(w, h, r, -1, -1) : new Shape(w, h, r, top, bottom);   // solid: one white mask per size, tinted at draw
        Spot id = bakedShapes.get(k);
        if (id != null) return id;
        long px = (long) w * h;
        if (px > 250_000) return null;
        // bake only shapes that stay put: a label that resizes as you walk (waypoints) would bake a new texture every
        // frame and fill the budget, whose clear then re-bakes every menu at once. 20 draws first, the corner path until then.
        if (seen.size() > 2048) seen.clear();
        if (seen.merge(k, 1, Integer::sum) < 20) return null;
        seen.remove(k);
        texInit();
        if (hSetArgb == null) hSetArgb = mh(setColor, void.class, Object.class, int.class, int.class, int.class);
        Spot at = spot(w, h);
        if (at == null && bakedPixels + px > 6_000_000) dropOwn();   // budget full: start over rather than refuse every new shape
        Object im = at != null ? sheetImage : newImage.newInstance(w, h, false); int ox = at == null ? 0 : at.u, oy = at == null ? 0 : at.v;
        try {
            for (int y = 0; y < h; y++) {
                int col = solid ? 0xFFFFFFFF : lerp(top, bottom, (y + 0.5f) / h), a = col >>> 24, rgb = col & 0xFFFFFF;
                float py = y + 0.5f, cy = Math.max(r, Math.min(h - r, py));
                for (int x = 0; x < w; x++) {
                    float pxc = x + 0.5f, cx = Math.max(r, Math.min(w - r, pxc));
                    float dx = pxc - cx, dy = py - cy;
                    float cover = dx == 0 && dy == 0 ? 1 : Math.max(0, Math.min(1, r - (float) Math.sqrt(dx * dx + dy * dy) + 0.5f));
                    hSetArgb.invokeExact(im, ox + x, oy + y, (Math.round(a * cover) << 24) | rgb);
                }
            }
        } catch (Throwable t) { throw wrap(t); }
        if (at != null) sheetDone(id = at, w, h);
        else {
            Object own = identifier.invoke(null, "orbit", "ui/shape_" + (bakedSeq++));
            java.util.function.Supplier<String> label = () -> "Orbit UI shape";
            register.invoke(textureManager.invoke(mc()), own, backed.newInstance(label, im)); id = new Spot(own, 0, 0);
            bakedPixels += px;
        }
        bakedShapes.put(k, id);
        return id;
    }
    /** The shapes with a texture of their own go; the atlas stays, this frame's boxes still point into it. */
    private static void dropOwn() throws Exception {
        if (destroy == null) destroy = Class.forName("net.minecraft.class_1060", false, ctx.getClass().getClassLoader()).getMethod("method_4615", Class.forName("net.minecraft.class_2960", false, ctx.getClass().getClassLoader()));
        Object tm = textureManager == null ? null : textureManager.invoke(mc());
        for (var it = bakedShapes.values().iterator(); it.hasNext(); ) { Spot s = it.next(); if (s.id != sheetId) { it.remove(); if (tm != null) destroy.invoke(tm, s.id); } }
        bakedPixels = 0;
    }
    private static void clearBaked() throws Exception {   // another GUI scale: everything has another size
        dropOwn();
        if (sheetId != null) { shelfX = 6; shelfY = 0; shelfH = 4; }
        circles.clear(); bakedShapes.clear(); bakedScale = gs;
    }

    // HUD module panels, baked at GUI resolution (1 texel per GUI pixel; Hud scales modules with its own matrix):
    // fill inset by the outline, 1px corner notches, a faint glass line on top, the outline. Same pixels as Hud.panel.
    private static final java.util.HashMap<Long, Object> panels = new java.util.HashMap<>();
    private static final java.util.HashMap<Long, int[]> panelKeys = new java.util.HashMap<>();
    static final int PS = 3;   // panel texels per GUI pixel
    static final int PP = 3;   // GUI pixels of soft shadow around each panel
    /** Signed distance to a w x h rounded box at the origin (negative inside). */
    private static float rbox(float x, float y, float w, float h, float r) {
        float qx = Math.abs(x - w / 2f) - (w / 2f - r), qy = Math.abs(y - h / 2f) - (h / 2f - r);
        float ax = Math.max(qx, 0), ay = Math.max(qy, 0);
        return (float) Math.sqrt(ax * ax + ay * ay) + Math.min(Math.max(qx, qy), 0) - r;   // sqrt, not hypot: hypot is StrictMath-slow
    }
    private static long bakedAt;
    /** A flat rounded box, one image, corners smoothed at PS texels a GUI pixel (as panelImage: baked once per size and colour, one at a time). */
    static Object flatImage(int w, int h, int bg, int ol) throws Exception {
        if (w <= 2 || h <= 2 || w > 340 || h > 340) return null;
        long k = ~(((long) w << 52) ^ ((long) h << 40) ^ ((long) bg * 0x9E3779B1L) ^ ((long) ol << 7));
        Object id = panels.get(k);
        if (id != null) { int[] kk = panelKeys.get(k); if (kk[0] == w && kk[1] == h && kk[2] == bg && kk[3] == ol) return id; }
        long t0 = System.nanoTime();
        if (t0 - bakedAt < 4_000_000L && BAKE == 0) return null;
        bakedAt = t0;
        if (panels.size() > 256) clearPanels();
        texInit();
        int tw = w * PS, th = h * PS; int[] px = new int[tw * th]; float r = Math.min(3.2f, Math.min(w, h) / 2f);
        for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++) {
            float d = rbox((x + 0.5f) / PS, (y + 0.5f) / PS, w, h, r), cov = Math.max(0, Math.min(1, 0.5f - d * PS));
            if (cov <= 0) continue;
            int c = bg; if (ol != 0) { float ring = Math.max(0, Math.min(1, (d + 1f) * PS + 0.5f)); if (ring > 0) c = over(bg, Math.round((ol >>> 24) * ring) << 24 | ol & 0xFFFFFF); }
            px[y * tw + x] = Math.round((c >>> 24) * cov) << 24 | c & 0xFFFFFF;
        }
        id = image("flat/" + (flats++), tw, th, px);
        panels.put(k, id); panelKeys.put(k, new int[] { w, h, bg, ol });
        return id;
    }
    private static int flats;
    /** Test only (-Dorbit.test.bake=n): n new boxes every frame, drawn once: does the driver stand many small uploads? */
    private static final int BAKE = Integer.getInteger("orbit.test.bake", 0); private static int baked;
    static void bakeTest() throws Exception {
        for (int i = 0; i < BAKE; i++) { int w = 20 + ++baked % 97, h = 14 + baked % 31; Object id = flatImage(w, h, 0xA6000000 | baked * 2654435 & 0xFFFFFF, 0); if (id != null) imageGui(id, 300 + i * 4, 60, w, h, 0, 0, w * PS, h * PS, w * PS, h * PS); }
        if (BAKE > 0 && baked % 5000 < BAKE) System.out.println("[Orbit] baked " + baked);
    }
    static Object panelImage(int w, int h, int bg, int ol) throws Exception {
        if (w <= 2 || h <= 2 || w > 340 || h > 340) return null;
        long k = ((long) w << 52) ^ ((long) h << 40) ^ ((long) bg * 0x9E3779B1L) ^ ((long) ol << 7);
        Object id = panels.get(k);
        if (id != null) { int[] kk = panelKeys.get(k); if (kk[0] == w && kk[1] == h && kk[2] == bg && kk[3] == ol) return id; }
        // joining a world asks for ~25 of these in one frame (a 140 ms freeze): one at a time, the plain box until then
        long t0 = System.nanoTime();
        if (t0 - bakedAt < 25_000_000L) return null;
        bakedAt = t0;
        if (panels.size() > 256) { clearPanels(); }
        texInit();
        if (hSetArgb == null) hSetArgb = mh(setColor, void.class, Object.class, int.class, int.class, int.class);
        // Glass, baked at PS texels per GUI pixel so the corners are round and smooth: anti-aliased rounded body,
        // a soft top-to-bottom sheen, a light hairline along the top, and the outline as a faint edge, not a white box.
        int tw = (w + 2 * PP) * PS, th = (h + 2 * PP) * PS;
        Object im = newImage.newInstance(tw, th, false);
        boolean fillOn = (bg >>> 24) != 0, lineOn = (ol >>> 24) != 0;
        float r = Math.min(4f, Math.min(w, h) / 2f);
        int edge = lineOn ? (Math.min(0x30, ol >>> 24) << 24) | (ol & 0xFFFFFF) : 0x12FFFFFF;   // always a faint rim
        int shadowA = fillOn ? Math.min(0x60, (bg >>> 24)) : 0;
        try {
            for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++) {
                float fx = (x + 0.5f) / PS - PP, fy = (y + 0.5f) / PS - PP;
                float d = rbox(fx, fy, w, h, r);                       // <0 inside the panel
                float ds = rbox(fx, fy - 1f, w, h, r);                 // the shadow sits 1px lower
                int c = 0;
                if (shadowA > 0 && ds < PP) { float t = 1 - Math.max(0, ds) / PP; c = ((int) (shadowA * t * t) << 24); }
                float cov = Math.max(0, Math.min(1, 0.5f - d * PS));
                if (cov > 0) {
                    int body = 0;
                    if (fillOn) {
                        float t = fy / h;
                        body = over(bg, ((int) (0x16 * (1 - t) * (1 - t)) << 24) | 0xFFFFFF);                // sheen from the top
                        if (fy > 0.5f && fy < 1.5f) body = over(body, ((int) (0x26 * Math.max(0, 1 - Math.abs(fx - w / 2f) / (w / 2f))) << 24) | 0xFFFFFF);   // top light, brightest mid
                    }
                    float ring = Math.max(0, Math.min(1, 1 - Math.abs(d + 0.5f) * 1.6f));
                    if (ring > 0) body = over(body, ((int) ((edge >>> 24) * ring) << 24) | (edge & 0xFFFFFF));
                    int ba = Math.round((body >>> 24) * cov);
                    c = over(c, (ba << 24) | (body & 0xFFFFFF));
                }
                hSetArgb.invokeExact(im, x, y, c);
            }
        } catch (Throwable t) { throw wrap(t); }
        id = identifier.invoke(null, "orbit", "ui/panel_" + (bakedSeq++));
        java.util.function.Supplier<String> label = () -> "Orbit HUD panel";
        register.invoke(textureManager.invoke(mc()), id, backed.newInstance(label, im));
        panels.put(k, id); panelKeys.put(k, new int[] { w, h, bg, ol });
        return id;
    }
    private static void clearPanels() throws Exception {
        if (destroy == null) destroy = Class.forName("net.minecraft.class_1060", false, mc().getClass().getClassLoader()).getMethod("method_4615", Class.forName("net.minecraft.class_2960", false, mc().getClass().getClassLoader()));
        Object tm = textureManager.invoke(mc());
        for (Object id : panels.values()) destroy.invoke(tm, id);
        panels.clear(); panelKeys.clear();
    }
    /** src-over of two ARGB colours (for baking the glass line onto the fill). */
    private static int over(int dst, int src) {
        float sa = (src >>> 24) / 255f, da = (dst >>> 24) / 255f, oa = sa + da * (1 - sa);
        if (oa <= 0) return 0;
        int r = Math.round((((src >> 16) & 255) * sa + ((dst >> 16) & 255) * da * (1 - sa)) / oa);
        int g = Math.round((((src >> 8) & 255) * sa + ((dst >> 8) & 255) * da * (1 - sa)) / oa);
        int b = Math.round(((src & 255) * sa + (dst & 255) * da * (1 - sa)) / oa);
        return (Math.round(oa * 255) << 24) | (r << 16) | (g << 8) | b;
    }
    /** A region of a texture into a GUI-unit box, in the current GUI matrix. */
    static void imageGui(Object id, int x, int y, int w, int h, int u, int v, int uw, int vh, int tw, int th) throws Exception {
        texInit();
        tex(id, x, y, u, v, w, h, uw, vh, tw, th, 0xFFFFFFFF);
    }
    /** Draws a texture 1:1 in the current GUI matrix (no real-pixel rescale): for Hud's own scaled module space. */
    static void imageGui(Object id, int x, int y, int w, int h) throws Exception {
        texInit();
        tex(id, x, y, 0f, 0f, w, h, w, h, w, h, 0xFFFFFFFF);
    }

    /** A rounded rectangle with a vertical gradient (top -> bottom colour), anti-aliased corners, in real pixels. */
    static void rrect(float x1, float y1, float x2, float y2, float radius, int top, int bottom) throws Exception {
        if (alpha < 1f) { top = bottom = fa(lerp(top, bottom, 0.5f)); }
        pushScale(1 / gs, 1 / gs);
        int X1 = Math.round(x1 * gs), Y1 = Math.round(y1 * gs), X2 = Math.round(x2 * gs), Y2 = Math.round(y2 * gs);
        int R = Math.max(0, Math.min(Math.round(radius * gs), Math.min(X2 - X1, Y2 - Y1) / 2));
        try {
            if (R == 0) { grad(X1, Y1, X2, Y2, top, bottom); return; }
            if (texOff) { strips(X1, Y1, X2, Y2, R, top, bottom); return; }
            Spot baked = baked(X2 - X1, Y2 - Y1, R, top, bottom);
            if (baked != null) { int bw = X2 - X1, bh = Y2 - Y1; tex(baked.id, X1, Y1, baked.u, baked.v, bw, bh, bw, bh, aw(baked, bw), aw(baked, bh), top == bottom ? top : 0xFFFFFFFF); return; }
            Spot tex = circle(R);
            int H = Math.max(1, Y2 - Y1), d = R * 2;
            if (top == bottom && H == d) {   // a solid pill or circle (switches, knobs, dots): 2 half-circles + 1 fill, not 4-6 draws
                part(tex, d, X1, Y1, 0f, 0f, R, d, top);
                part(tex, d, X2 - R, Y1, (float) R, 0f, R, d, top);
                if (X2 - X1 > d) grad(X1 + R, Y1, X2 - R, Y2, top, top);
                return;
            }
            if (top == bottom && (top >>> 24) == 255 && X2 - X1 > d && H > d) {   // solid opaque box: overlapping fills are safe, 6 draws not 7
                part(tex, d, X1, Y1, 0f, 0f, R, R, top);
                part(tex, d, X2 - R, Y1, (float) R, 0f, R, R, top);
                part(tex, d, X1, Y2 - R, 0f, (float) R, R, R, top);
                part(tex, d, X2 - R, Y2 - R, (float) R, (float) R, R, R, top);
                grad(X1 + R, Y1, X2 - R, Y2, top, top);
                grad(X1, Y1 + R, X2, Y2 - R, top, top);
                return;
            }
            int midTop = lerp(top, bottom, R / (float) H), midBottom = lerp(top, bottom, (H - R) / (float) H);
            part(tex, d, X1, Y1, 0f, 0f, R, R, top);                 // corners
            part(tex, d, X2 - R, Y1, (float) R, 0f, R, R, top);
            part(tex, d, X1, Y2 - R, 0f, (float) R, R, R, bottom);
            part(tex, d, X2 - R, Y2 - R, (float) R, (float) R, R, R, bottom);
            if (X2 - X1 > d) {
                grad(X1 + R, Y1, X2 - R, Y1 + R, top, midTop);                         // top band
                grad(X1 + R, Y2 - R, X2 - R, Y2, midBottom, bottom);                    // bottom band
            }
            if (Y2 - Y1 > d) grad(X1, Y1 + R, X2, Y2 - R, midTop, midBottom);          // the middle
        } catch (Throwable t) {
            texOff = true;   // no texture path on this version: fall back to strips
            System.out.println("[Orbit] UI corners: using strips (" + t + ")");
            strips(X1, Y1, X2, Y2, R, top, bottom);
        } finally {
            popM();
        }
    }
    private static void part(Spot s, int d, int x, int y, float u, float v, int w, int h, int color) { tex(s.id, x, y, s.u + u, s.v + v, w, h, w, h, aw(s, d), aw(s, d), color); }
    private static void strips(int X1, int Y1, int X2, int Y2, int R, int top, int bottom) throws Exception {
        int H = Math.max(1, Y2 - Y1);
        for (int y = Y1; y < Y2; y++) {
            int fromTop = y - Y1, fromBottom = Y2 - 1 - y, d = Math.min(fromTop, fromBottom);
            int col = lerp(top, bottom, (y - Y1) / (float) H);
            if (d >= R) { int end = Y2 - R; gradient.invoke(ctx, X1, y, X2, end, col, lerp(top, bottom, (end - Y1) / (float) H)); y = end - 1; continue; }
            float dy = R - d - 0.5f, edge = R - (float) Math.sqrt(Math.max(0, R * R - dy * dy));
            int inset = (int) Math.ceil(edge);
            Hud.fillOn(ctx, X1 + inset, y, X2 - inset, y + 1, col);
        }
    }
    static void rrect(float x1, float y1, float x2, float y2, float radius, int color) throws Exception { rrect(x1, y1, x2, y2, radius, color, color); }

    /** A soft glow around a rounded rectangle: a few larger, fainter layers. */
    static void glow(float x1, float y1, float x2, float y2, float radius, int rgb, int alpha) throws Exception {
        for (int i = 2; i >= 1; i--) {
            float g = i * 2.6f;
            int a = alpha / (i + 1);
            rrect(x1 - g, y1 - g, x2 + g, y2 + g, radius + g, (a << 24) | rgb);
        }
    }

    /** An on/off switch: a pill track with a knob. */
    static void toggle(float x, float y, boolean on, int onRgb) throws Exception {
        float w = 16, h = 8;
        rrect(x, y, x + w, y + h, h / 2, on ? 0xFF000000 | onRgb : 0xFF2C2F38, on ? 0xFF000000 | darker(onRgb) : 0xFF22252C);
        float kx = on ? x + w - h + 1 : x + 1;
        rrect(kx, y + 1, kx + h - 2, y + h - 1, (h - 2) / 2, 0xFFFFFFFF, 0xFFD8DCE4);
    }

    /** A small key badge, like a keycap. Returns its width. */
    static float chip(float x, float y, String label) throws Exception {
        float w = width(label) + 8;
        rrect(x, y, x + w, y + 10, 3, 0xFF3A3E48, 0xFF2A2D35);
        rrect(x, y + 9, x + w, y + 10, 1, 0x60000000);
        text(label, x + 4, y + 1.5f, 0xFFE8EAF0);
        return w;
    }

    static int lighten(int rgb) { int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255; return ((r + (255 - r) / 4) << 16) | ((g + (255 - g) / 4) << 8) | (b + (255 - b) / 4); }
    static int darker(int rgb) { return ((int) (((rgb >> 16) & 255) * 0.7f) << 16) | ((int) (((rgb >> 8) & 255) * 0.7f) << 8) | (int) ((rgb & 255) * 0.7f); }

    /** Text in Orbit's menu font when it's loaded, Minecraft's otherwise. */
    private static final java.util.HashMap<String, Object> texts = new java.util.HashMap<>();
    private static final java.util.HashMap<String, Integer> widths = new java.util.HashMap<>();
    private static Object textsFont;
    private static long textsAt;
    /** The string as menu-font Text, made once per string (render thread only). */
    private static Object styled(String s, Object font) throws Exception {
        if (font != textsFont) { texts.clear(); widths.clear(); textsFont = font; }
        Object t = texts.get(s);
        if (t == null) { t = fillStyle.invoke(literal.invoke(null, s), font); texts.put(s, t); }
        return t;
    }
    static void text(String s, float x, float y, int argb) throws Exception {
        argb = fa(argb);
        if ((argb >>> 24) < 4) return;   // Minecraft draws alpha 0-3 as opaque
        Object font = Menu.font();
        if (font == null) { Hud.textOn(ctx, s, Math.round(x), Math.round(y), argb, false); return; }
        Object t = styled(s, font), r = Hud.textRenderer();
        try { hStyled.invokeExact(ctx, r, t, Math.round(x), Math.round(y), argb, false); } catch (Throwable th) { throw wrap(th); }
    }
    static int width(String s) throws Exception {
        Object font = Menu.font();
        if (font == null) return Hud.textWidth(s);
        Object t = styled(s, font);
        Integer w = widths.get(s);
        if (w == null) {
            Object r = Hud.textRenderer();
            try { w = (int) hWidthStyled.invokeExact(r, t); } catch (Throwable th) { throw wrap(th); }
            widths.put(s, w);
        }
        return w;
    }
    static void centered(String s, float cx, float y, int argb) throws Exception { text(s, cx - width(s) / 2f, y, argb); }
    /** Text drawn smaller (or larger) than the GUI scale: sc 0.75 = three quarters size. */
    static void text(String s, float x, float y, int argb, float sc) throws Exception {
        translate();
        try { hPush.invokeExact(mat); hTranslate.invokeExact(mat, Math.round(x * gs) / gs, Math.round(y * gs) / gs); hScale.invokeExact(mat, sc, sc); } catch (Throwable t) { throw wrap(t); }
        try { text(s, 0, 0, argb); } finally { popM(); }
    }
    static float width(String s, float sc) throws Exception { return width(s) * sc; }
    static float widthSafe(String s, float sc) { try { return width(s, sc); } catch (Throwable t) { return s.length() * 4 * sc; } }
}
