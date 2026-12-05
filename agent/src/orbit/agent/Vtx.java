package orbit.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;

/**
 * Fast vertex submission for Orbit's cosmetics. The cosmetics emit thousands of vertices a frame and each one went
 * through six Method.invoke calls (reflection boxes every float); that alone cost ~45% FPS with a full set of
 * cosmetics on screen. These are MethodHandles held in static finals, so the JIT compiles them to direct calls.
 * Pets fills in the Methods it resolved (setup), the handles are built on first use.
 */
final class Vtx {
    private Vtx() {}
    static Method vertex, color, texture, overlay, light, normal;

    private static final class H {   // initialised on first put(), after Pets.init has set the Methods
        static final MethodHandle V = mh(vertex, MethodType.methodType(Object.class, Object.class, Object.class, float.class, float.class, float.class));
        static final MethodHandle C = mh(color, MethodType.methodType(Object.class, Object.class, int.class));
        static final MethodHandle T = mh(texture, MethodType.methodType(Object.class, Object.class, float.class, float.class));
        static final MethodHandle O = mh(overlay, MethodType.methodType(Object.class, Object.class, int.class));
        static final MethodHandle L = mh(light, MethodType.methodType(Object.class, Object.class, int.class));
        static final MethodHandle N = mh(normal, MethodType.methodType(Object.class, Object.class, Object.class, float.class, float.class, float.class));
        private static MethodHandle mh(Method m, MethodType t) {
            try { m.setAccessible(true); return MethodHandles.lookup().unreflect(m).asType(t); }
            catch (Throwable e) { throw new IllegalStateException("Vtx: " + m, e); }
        }
    }

    /** One full vertex: position, colour, uv, overlay, light, normal. */
    static void put(Object vc, Object m, float x, float y, float z, int argb, float u, float v, Object overlayUv, int lightUv, Object entry, float nx, float ny, float nz) {
        try {
            Object c = (Object) H.V.invokeExact(vc, m, x, y, z);
            c = (Object) H.C.invokeExact(c, argb);
            c = (Object) H.T.invokeExact(c, u, v);
            c = (Object) H.O.invokeExact(c, ((Integer) overlayUv).intValue());
            c = (Object) H.L.invokeExact(c, lightUv);
            Object ignored = (Object) H.N.invokeExact(c, entry, nx, ny, nz);
        } catch (RuntimeException e) { throw e; } catch (Throwable t) { throw new RuntimeException(t); }
    }
}
