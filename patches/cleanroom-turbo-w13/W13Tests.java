import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;

public final class W13Tests {
    static int tests;
    static final String EVENT = "net.minecraftforge.event.AttachCapabilitiesEvent";
    static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        tests++;
        System.out.println("PASS " + label);
    }
    static void unsupported(Runnable action, String label) {
        try { action.run(); throw new AssertionError(label); }
        catch (UnsupportedOperationException expected) { check(true, label); }
    }
    static final class EventLoader extends URLClassLoader {
        EventLoader(String jar, String classes) throws Exception {
            super(new URL[] {Paths.get(classes).toUri().toURL(), Paths.get(jar).toUri().toURL()},
                  W13Tests.class.getClassLoader());
        }
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> found = findLoadedClass(name);
                if (found == null && (name.equals(EVENT) || name.equals("EmptyBenchmark"))) found = findClass(name);
                if (found == null) found = super.loadClass(name, false);
                if (resolve) resolveClass(found);
                return found;
            }
        }
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void main(String[] args) throws Exception {
        try (EventLoader lazyLoader = new EventLoader(args[0], args[2]);
             EventLoader eagerLoader = new EventLoader(args[1], args[2])) {
            Class<?> lazy = lazyLoader.loadClass(EVENT), eager = eagerLoader.loadClass(EVENT);
            check(lazy != eager, "isolated original and patched event classes");
            Constructor<?> constructor = lazy.getConstructor(Class.class, Object.class);
            Object object = new Object();
            Object event = constructor.newInstance(Object.class, object);
            Method get = lazy.getMethod("getCapabilities");
            Class<?> keyType = Class.forName("nf");
            Class<?> provider = Class.forName("net.minecraftforge.common.capabilities.ICapabilityProvider");
            Method add = lazy.getMethod("addCapability", keyType, provider);
            Field caps = lazy.getDeclaredField("caps"), view = lazy.getDeclaredField("view");
            caps.setAccessible(true); view.setAccessible(true);
            check(caps.get(event) == null && view.get(event) == null, "no maps allocated by constructor");
            check(!Modifier.isFinal(caps.getModifiers()) && !Modifier.isFinal(view.getModifiers()), "lazy fields are nonfinal");
            check(Modifier.isFinal(lazy.getDeclaredField("obj").getModifiers()), "obj stays final");
            check(lazy.getMethod("getObject").invoke(event) == object, "object identity");
            check(lazy.getMethod("getGenericType").invoke(event) == Object.class, "superclass generic type");
            Map empty = (Map) get.invoke(event);
            Object first = keyType.getConstructor(String.class).newInstance("w13:first");
            Object second = keyType.getConstructor(String.class).newInstance("w13:second");
            Object third = keyType.getConstructor(String.class).newInstance("w13:third");
            Object cap = java.lang.reflect.Proxy.newProxyInstance(provider.getClassLoader(), new Class<?>[] {provider},
                (p, m, a) -> m.getName().equals("toString") ? "W13Provider" : m.getReturnType() == boolean.class ? false : null);
            check(empty.isEmpty() && empty.size() == 0, "empty size and isEmpty");
            check(!empty.containsKey(first) && empty.get(first) == null && empty.entrySet().isEmpty(), "empty queries");
            unsupported(() -> empty.put(first, cap), "empty put rejected");
            check(empty == get.invoke(event) && empty == Collections.emptyMap(), "empty singleton reused");
            check(caps.get(event) == null && view.get(event) == null, "queries allocate no event maps");
            add.invoke(event, first, cap);
            Map live = (Map) get.invoke(event);
            check(live.size() == 1 && live.get(first) == cap, "first addition");
            check(caps.get(event) instanceof LinkedHashMap && view.get(event) == live, "LinkedHashMap and stored view");
            check(empty.isEmpty(), "pre-add singleton remains empty (specified snapshot behavior)");
            Object backing = caps.get(event);
            add.invoke(event, second, cap); add.invoke(event, third, cap);
            check(new ArrayList(live.keySet()).equals(Arrays.asList(first, second, third)), "insertion order");
            check(get.invoke(event) == live && live.size() == 3, "live view reflects subsequent additions");
            check(caps.get(event) == backing, "map allocated only once");
            unsupported(() -> live.put(first, cap), "populated put rejected");
            unsupported(() -> live.remove(first), "populated remove rejected");
            unsupported(() -> live.clear(), "populated clear rejected");
            unsupported(() -> ((Map.Entry) live.entrySet().iterator().next()).setValue(null), "entry mutation rejected");
            unsupported(() -> { Iterator i = live.keySet().iterator(); i.next(); i.remove(); }, "iterator mutation rejected");
            Object oldEvent = eager.getConstructor(Class.class, Object.class).newInstance(Object.class, object);
            Method oldAdd = eager.getMethod("addCapability", keyType, provider);
            oldAdd.invoke(oldEvent, first, cap);
            String originalMessage = null;
            try { oldAdd.invoke(oldEvent, first, cap); } catch (InvocationTargetException ex) {
                check(ex.getCause() instanceof IllegalStateException, "original duplicate exception type");
                originalMessage = ex.getCause().getMessage();
            }
            try { add.invoke(event, first, cap); throw new AssertionError("duplicate accepted"); }
            catch (InvocationTargetException ex) {
                check(ex.getCause() instanceof IllegalStateException, "duplicate IllegalStateException");
                check(ex.getCause().getMessage().equals(originalMessage) && originalMessage.equals("Duplicate Capability Key: " + first + " " + cap), "exact original duplicate message");
            }
            check(live.size() == 3 && live.get(first) == cap, "duplicate leaves map intact");
            Object nullEvent = constructor.newInstance(Object.class, null);
            check(lazy.getMethod("getObject").invoke(nullEvent) == null, "null object supported");
            add.invoke(nullEvent, null, null);
            Map nullMap = (Map) get.invoke(nullEvent);
            check(nullMap.size() == 1 && nullMap.containsKey(null), "original null key and value semantics");
            try { add.invoke(nullEvent, null, cap); throw new AssertionError("duplicate null accepted"); }
            catch (InvocationTargetException ex) {
                check(ex.getCause() instanceof IllegalStateException && ex.getCause().getMessage().equals("Duplicate Capability Key: null " + cap), "duplicate null key");
            }
            Method lazyRun = lazyLoader.loadClass("EmptyBenchmark").getMethod("run", int.class);
            Method eagerRun = eagerLoader.loadClass("EmptyBenchmark").getMethod("run", int.class);
            for (int i = 0; i < 5; i++) { eagerRun.invoke(null, 200000); lazyRun.invoke(null, 200000); }
            long[][] oldSamples = new long[7][], newSamples = new long[7][];
            for (int i = 0; i < 7; i++) {
                if (i % 2 == 0) { oldSamples[i] = (long[]) eagerRun.invoke(null, 1000000); newSamples[i] = (long[]) lazyRun.invoke(null, 1000000); }
                else { newSamples[i] = (long[]) lazyRun.invoke(null, 1000000); oldSamples[i] = (long[]) eagerRun.invoke(null, 1000000); }
            }
            long[] oldNs = new long[7], newNs = new long[7], oldBytes = new long[7], newBytes = new long[7];
            for (int i = 0; i < 7; i++) {
                oldNs[i] = oldSamples[i][0]; newNs[i] = newSamples[i][0];
                oldBytes[i] = oldSamples[i][1]; newBytes[i] = newSamples[i][1];
            }
            System.out.println("BENCH original_ns=" + Arrays.toString(oldNs) + " lazy_ns=" + Arrays.toString(newNs));
            Arrays.sort(oldNs); Arrays.sort(newNs); Arrays.sort(oldBytes); Arrays.sort(newBytes);
            check(newBytes[3] < oldBytes[3], "empty-event allocation reduced");
            String report = String.format(Locale.ROOT,
                "{\"tests\":%d,\"jvm_verification\":\"-Xverify:all\",\"iterations_per_sample\":1000000,\"samples\":7,\"warmup_iterations_per_variant\":1000000,\"eager_median_ns\":%d,\"lazy_median_ns\":%d,\"speedup\":%.6f,\"eager_allocated_bytes\":%d,\"lazy_allocated_bytes\":%d}\n",
                tests, oldNs[3], newNs[3], (double) oldNs[3] / newNs[3], oldBytes[3], newBytes[3]);
            Files.write(Paths.get(args[3]), report.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            System.out.println(report);
        }
    }
}
