package mezz.jei.ingredients;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.*;
import java.util.*;

/** Offline-only agent: measure reachable non-static object graphs without GC estimates. */
public final class GraphSize {
    private static Instrumentation instrumentation;
    public static void premain(String args, Instrumentation value) { instrumentation = value; }
    public static long retained(Object root) throws Exception {
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<Object, Boolean>();
        ArrayDeque<Object> work = new ArrayDeque<Object>();
        work.add(root);
        long bytes = 0;
        while (!work.isEmpty()) {
            Object value = work.removeLast();
            if (seen.put(value, Boolean.TRUE) != null) continue;
            bytes += instrumentation.getObjectSize(value);
            Class<?> type = value.getClass();
            if (type.isArray()) {
                if (!type.getComponentType().isPrimitive()) for (Object child : (Object[]) value)
                    if (child != null) work.add(child);
            } else {
                for (; type != null; type = type.getSuperclass()) for (Field field : type.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                    field.setAccessible(true);
                    Object child = field.get(value);
                    if (child != null && !(child instanceof Class) && !(child instanceof ClassLoader)) work.add(child);
                }
            }
        }
        return bytes;
    }
}
