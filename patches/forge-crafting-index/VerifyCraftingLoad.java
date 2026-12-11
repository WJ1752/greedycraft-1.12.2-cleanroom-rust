import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Paths;

/** Link and verify the actual patched class without Minecraft static initialization. */
public final class VerifyCraftingLoad {
    public static void main(String[] args) throws Exception {
        URL runtime = Paths.get(args[0]).toUri().toURL();
        try (URLClassLoader loader = new URLClassLoader(new URL[] {runtime},
                ClassLoader.getSystemClassLoader().getParent())) {
            Class<?> crafting = Class.forName("net.minecraftforge.common.crafting.CraftingHelper", false, loader);
            int methods = crafting.getDeclaredMethods().length;
            Class<?> helper = Class.forName("net.minecraftforge.common.crafting.CraftingJarIndex", false, loader);
            for (Method method : helper.getDeclaredMethods()) method.getParameterTypes();
            if (crafting.getDeclaredMethod("gc112$loadRecipes", boolean.class) == null)
                throw new AssertionError("Missing original lifecycle");
            System.out.println("JVM -Xverify:all linked actual patched CraftingHelper (" + methods
                    + " methods) and helper without initialization");
        }
    }
}
