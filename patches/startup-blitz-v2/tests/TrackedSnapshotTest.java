import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.jar.JarFile;
import com.google.common.collect.ImmutableList;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.Fluid;
import slimeknights.mantle.util.RecipeMatch;
import slimeknights.tconstruct.library.smeltery.MeltingRecipe;

/** Reproduces the actual LinkedList -> AbstractList -> ImmutableList copy path. */
public final class TrackedSnapshotTest {
    static final String INDEX = "slimeknights.tconstruct.smeltery.OredictMeltingIndex";
    static final class Loader extends ClassLoader {
        final JarFile jar;
        Loader(JarFile jar) { super(TrackedSnapshotTest.class.getClassLoader()); this.jar = jar; }
        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith(INDEX)) return super.loadClass(name, resolve);
            Class<?> type = findLoadedClass(name);
            if (type == null) try (InputStream in = jar.getInputStream(jar.getJarEntry(name.replace('.', '/') + ".class"))) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[8192]; for (int n; (n = in.read(b)) != -1;) out.write(b, 0, n);
                byte[] bytes = out.toByteArray(); type = defineClass(name, bytes, 0, bytes.length);
            } catch (Exception e) { throw new ClassNotFoundException(name, e); }
            if (resolve) resolveClass(type); return type;
        }
    }
    static final class CountedList extends LinkedList<MeltingRecipe> {
        long gets;
        @Override public MeltingRecipe get(int i) { gets++; return super.get(i); }
    }
    @SuppressWarnings("unchecked")
    static List<MeltingRecipe> wrap(Loader loader, CountedList list) throws Exception {
        Class<?> index = loader.loadClass(INDEX);
        Constructor<?> constructor = loader.loadClass(INDEX + "$TrackedMeltingList").getDeclaredConstructor(List.class, index);
        constructor.setAccessible(true);
        return (List<MeltingRecipe>) constructor.newInstance(list, index.getConstructor().newInstance());
    }
    static void check(boolean b, String message) { if (!b) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        try (JarFile oldJar = new JarFile(args[0]); JarFile newJar = new JarFile(args[1])) {
            Loader oldLoader = new Loader(oldJar), newLoader = new Loader(newJar);
            MeltingRecipe value = new MeltingRecipe(RecipeMatch.of(new ItemStack(new Item("snapshot")), 144), new Fluid("snapshot"));
            for (int size : new int[] {8000, 32000, 60000}) {
                CountedList old = new CountedList(), candidate = new CountedList();
                for (int i = 0; i < size; i++) { old.add(value); candidate.add(value); }
                List<MeltingRecipe> oldWrapper = wrap(oldLoader, old), newWrapper = wrap(newLoader, candidate);
                long start = System.nanoTime();
                List<MeltingRecipe> expected = ImmutableList.copyOf(oldWrapper);
                long oldNanos = System.nanoTime() - start;
                start = System.nanoTime();
                List<MeltingRecipe> actual = ImmutableList.copyOf(newWrapper);
                long newNanos = System.nanoTime() - start;
                check(expected.equals(actual), "Identical recipe reference/order snapshot");
                check(old.gets == size && candidate.gets == 0, "Removed indexed LinkedList traversal");
                MeltingRecipe[] oversized = new MeltingRecipe[size + 1]; Arrays.fill(oversized, value);
                check(newWrapper.toArray(oversized) == oversized && oversized[size] == null, "Typed array/null terminator");
                check(newWrapper.toArray(new MeltingRecipe[0]).length == size, "Undersized typed array");
                System.out.printf(java.util.Locale.ROOT,
                        "SNAPSHOT recipes=%d original=%.3fms candidate=%.3fms indexed-gets=%d/%d identical%n",
                        size, oldNanos / 1e6, newNanos / 1e6, old.gets, candidate.gets);
            }
            System.out.println("PASS tracked snapshot: LinkedList, actual ImmutableList.copyOf, order, identity, typed arrays");
        }
    }
}
