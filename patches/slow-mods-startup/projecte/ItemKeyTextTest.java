import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Random;

public final class ItemKeyTextTest {
    private static volatile long blackhole;

    private static final class OriginalMethods implements AutoCloseable {
        final URLClassLoader loader;
        final Constructor<?> constructor;
        final MethodHandle json;
        final MethodHandle text;

        OriginalMethods(Path slice, Path helpers) throws Exception {
            loader = new URLClassLoader(new URL[] {slice.toUri().toURL(), helpers.toUri().toURL()}, null);
            Class<?> type = loader.loadClass("moze_intel.projecte.emc.json.NSSItem");
            constructor = type.getDeclaredConstructor(String.class, int.class);
            constructor.setAccessible(true);
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            MethodType adapted = MethodType.methodType(String.class, Object.class);
            json = lookup.unreflect(type.getMethod("json")).asType(adapted);
            text = lookup.unreflect(type.getMethod("toString")).asType(adapted);
        }

        Object item(String name, int damage) throws Exception {
            return constructor.newInstance(name, damage);
        }

        @Override
        public void close() throws Exception {
            loader.close();
        }
    }

    public static void main(String[] args) throws Throwable {
        Path root = Paths.get(args[0]);
        try (OriginalMethods before = new OriginalMethods(root.resolve("test-before"), root);
             OriginalMethods after = new OriginalMethods(root.resolve("test-after"), root)) {
            Locale previous = Locale.getDefault();
            int cases = 0;
            try {
                String[] names = {null, "", "minecraft:stone", "a|b:c", "%s%d%%",
                        "greedycraft:神秘材料", "x:y z", "line\nfeed", "nul\u0000character", "🧱"};
                int[] edges = {Integer.MIN_VALUE, -32768, -1, 0, 1, 15, 16, 32766, 32767,
                        32768, 65535, Integer.MAX_VALUE};
                for (Locale locale : new Locale[] {Locale.ROOT, Locale.US, Locale.CHINA,
                        new Locale("ar", "EG"), new Locale("tr", "TR"), new Locale("th", "TH")}) {
                    Locale.setDefault(locale);
                    for (String name : names) {
                        for (int damage : edges) {
                            compare(before, after, name, damage);
                            cases += 2;
                        }
                    }
                    Random random = new Random(0x475243112L);
                    for (int i = 0; i < 4000; i++) {
                        compare(before, after, names[random.nextInt(names.length)], random.nextInt());
                        cases += 2;
                    }
                }
            } finally {
                Locale.setDefault(previous);
            }
            System.out.println("PARITY cases=" + cases + " mismatches=0 locales=6 actual_method_slices=true");
            Object[] original = new Object[1024];
            Object[] patched = new Object[1024];
            for (int i = 0; i < original.length; i++) {
                String name = "greedycraft:material_" + i;
                int damage = (i & 31) == 0 ? 32767 : i - 512;
                original[i] = before.item(name, damage);
                patched[i] = after.item(name, damage);
            }
            for (int warm = 0; warm < 3; warm++) {
                measure(before, original, 20000);
                measure(after, patched, 20000);
            }
            long baseline = 0;
            long optimized = 0;
            for (int pass = 0; pass < 6; pass++) {
                if ((pass & 1) == 0) {
                    baseline += measure(before, original, 100000);
                    optimized += measure(after, patched, 100000);
                } else {
                    optimized += measure(after, patched, 100000);
                    baseline += measure(before, original, 100000);
                }
            }
            System.out.printf(Locale.ROOT,
                    "BENCHMARK calls_per_path=1200000 original_ms=%.6f patched_ms=%.6f speedup=%.6f blackhole=%d%n",
                    baseline / 1000000.0, optimized / 1000000.0, (double) baseline / optimized, blackhole);
            if (optimized >= baseline) throw new AssertionError("No measured speedup");
        }
    }

    private static void compare(OriginalMethods before, OriginalMethods after, String name, int damage)
            throws Throwable {
        Object original = before.item(name, damage);
        Object patched = after.item(name, damage);
        String a = (String) before.json.invokeExact(original);
        String b = (String) after.json.invokeExact(patched);
        String c = (String) before.text.invokeExact(original);
        String d = (String) after.text.invokeExact(patched);
        if (!a.equals(b) || !c.equals(d)) {
            throw new AssertionError("String mismatch for damage " + damage);
        }
    }

    private static long measure(OriginalMethods methods, Object[] items, int count) throws Throwable {
        long checksum = 0;
        long start = System.nanoTime();
        for (int i = 0; i < count; i++) {
            Object item = items[i & (items.length - 1)];
            checksum += ((String) methods.json.invokeExact(item)).length();
            checksum += ((String) methods.text.invokeExact(item)).length();
        }
        long elapsed = System.nanoTime() - start;
        blackhole += checksum;
        return elapsed;
    }
}
