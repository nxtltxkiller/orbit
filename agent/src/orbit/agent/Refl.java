package orbit.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cached getField/getMethod by runtime class. Class.getMethod searches every public method and returns a fresh copy
 * each call; several render paths called it per frame (per player, per module). Entries live as long as the class
 * (ClassValue), only successful lookups are cached, and a miss throws the same exception getMethod/getField would.
 */
final class Refl {
    private Refl() {}
    private static final ClassValue<Map<String, Object>> CACHE = new ClassValue<>() {
        @Override protected Map<String, Object> computeValue(Class<?> c) { return new ConcurrentHashMap<>(); }
    };

    static Field field(Object target, String name) throws NoSuchFieldException {
        Map<String, Object> m = CACHE.get(target.getClass());
        Object f = m.get(name);
        if (f == null) { f = target.getClass().getField(name); m.put(name, f); }
        return (Field) f;
    }

    static Method method(Object target, String name, Class<?>... types) throws NoSuchMethodException {
        Map<String, Object> m = CACHE.get(target.getClass());
        String key = types.length == 0 ? name + "()" : key(name, types);
        Object f = m.get(key);
        if (f == null) { f = target.getClass().getMethod(name, types); m.put(key, f); }
        return (Method) f;
    }

    private static String key(String name, Class<?>[] types) {
        StringBuilder b = new StringBuilder(name).append('(');
        for (Class<?> t : types) b.append(t.getName()).append(',');
        return b.append(')').toString();
    }
}
