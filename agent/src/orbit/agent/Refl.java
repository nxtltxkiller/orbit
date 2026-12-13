package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cached getField/getMethod by runtime class. Class.getMethod searches every public method and returns a fresh copy
 * each call; several render paths called it per frame (per player, per module). Entries live as long as the class
 * (ClassValue), only successful lookups are cached, and a miss throws the same exception getMethod/getField would.
 * Cache hits allocate nothing: lookups are keyed by the bare name (String hash is cached, literals compare by ==)
 * instead of a built "name(types)" key string, and the no-arg overload skips the empty varargs array.
 */
final class Refl {
    private Refl() {}
    private record Sig(Class<?>[] types, Method m) {}
    private static final class Per {
        final Map<String, Field> fields = new ConcurrentHashMap<>();
        final Map<String, Method> noArg = new ConcurrentHashMap<>();
        final Map<String, Sig[]> typed = new ConcurrentHashMap<>();   // name -> its overloads seen so far (usually one)
    }
    private static final ClassValue<Per> CACHE = new ClassValue<>() {
        @Override protected Per computeValue(Class<?> c) { return new Per(); }
    };

    static Field field(Object target, String name) throws NoSuchFieldException {
        Map<String, Field> m = CACHE.get(target.getClass()).fields;
        Field f = m.get(name);
        if (f == null) { f = target.getClass().getField(name); m.put(name, f); }
        return f;
    }

    /** No-arg method: a fixed-arity overload so callers don't allocate an empty Class[] per call. */
    static Method method(Object target, String name) throws NoSuchMethodException {
        Map<String, Method> m = CACHE.get(target.getClass()).noArg;
        Method f = m.get(name);
        if (f == null) { f = target.getClass().getMethod(name); m.put(name, f); }
        return f;
    }

    // 1-3 parameter overloads: Java picks these over the varargs one, so callers stop allocating a Class[] per call.
    static Method method(Object target, String name, Class<?> a) throws NoSuchMethodException { return typed(target, name, 1, a, null, null, null); }
    static Method method(Object target, String name, Class<?> a, Class<?> b) throws NoSuchMethodException { return typed(target, name, 2, a, b, null, null); }
    static Method method(Object target, String name, Class<?> a, Class<?> b, Class<?> c) throws NoSuchMethodException { return typed(target, name, 3, a, b, c, null); }
    static Method method(Object target, String name, Class<?>... types) throws NoSuchMethodException {
        if (types.length == 0) return method(target, name);
        return typed(target, name, types.length, null, null, null, types);
    }
    private static Method typed(Object target, String name, int n, Class<?> a, Class<?> b, Class<?> c, Class<?>[] all) throws NoSuchMethodException {
        Map<String, Sig[]> m = CACHE.get(target.getClass()).typed;
        Sig[] sigs = m.get(name);
        if (sigs != null) for (Sig s : sigs) if (all != null ? Arrays.equals(s.types, all)   // Class equals = identity
                : s.types.length == n && s.types[0] == a && (n < 2 || s.types[1] == b) && (n < 3 || s.types[2] == c)) return s.m;
        Class<?>[] types = all != null ? all.clone() : n == 1 ? new Class<?>[] { a } : n == 2 ? new Class<?>[] { a, b } : new Class<?>[] { a, b, c };
        Method f = target.getClass().getMethod(name, types);
        Sig add = new Sig(types, f);
        m.merge(name, new Sig[] { add }, (old, one) -> {   // copy-on-write: readers iterate a stable array
            for (Sig s : old) if (Arrays.equals(s.types, add.types)) return old;
            Sig[] nn = Arrays.copyOf(old, old.length + 1); nn[old.length] = add; return nn;
        });
        return f;
    }
}
