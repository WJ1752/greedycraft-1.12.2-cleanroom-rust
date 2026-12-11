import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Executes the real loader and registration callback with isolated framework doubles. */
public final class TestCleanMixGate {
    private static final String LOADER = "github.kasuminova.stellarcore.mixin.StellarCoreEarlyMixinLoader";
    private static final String CONFIG = "github.kasuminova.stellarcore.common.config.StellarCoreConfig";
    private static final String MIXIN = "mixins.stellar_core_forge_asmmodparser.json";

    public static void main(String[] args) throws Exception {
        URL jar = new java.io.File(args[0]).toURI().toURL();
        URL fixtures = new java.io.File(args[1]).toURI().toURL();
        boolean patched = Boolean.parseBoolean(args[2]);
        for (boolean cleanroom : new boolean[] {false, true}) {
            try (URLClassLoader classes = new URLClassLoader(new URL[] {fixtures, jar}, null) {
                @Override
                protected Class<?> findClass(String name) throws ClassNotFoundException {
                    if (name.equals("com.cleanroommc.boot.Main") && !cleanroom) {
                        throw new ClassNotFoundException(name);
                    }
                    return super.findClass(name);
                }
            }) {
                Class<?> loader = Class.forName(LOADER, true, classes);
                Field configs = loader.getDeclaredField("MIXIN_CONFIGS");
                configs.setAccessible(true);
                BooleanSupplier supplier = (BooleanSupplier) ((Map<?, ?>) configs.get(null)).get(MIXIN);
                if (supplier == null) throw new AssertionError("Missing actual map binding");
                Method register = loader.getDeclaredMethod("lambda$injectData$61",
                        String.class, BooleanSupplier.class);
                register.setAccessible(true);
                Class<?> mixins = Class.forName("org.spongepowered.asm.mixin.Mixins", true, classes);
                List<?> registrations = (List<?>) mixins.getField("CONFIGS").get(null);
                Object performance = Class.forName(CONFIG, true, classes).getField("PERFORMANCE").get(null);
                Object forge = performance.getClass().getField("forge").get(performance);
                Field option = forge.getClass().getField("asmModParser");
                for (boolean enabled : new boolean[] {false, true}) {
                    option.setBoolean(forge, enabled);
                    registrations.clear();
                    boolean expected = enabled && !(patched && cleanroom);
                    if (supplier.getAsBoolean() != expected) throw new AssertionError("Incorrect gate");
                    register.invoke(null, MIXIN, supplier);
                    if (registrations.contains(MIXIN) != expected || registrations.size() != (expected ? 1 : 0)) {
                        throw new AssertionError("Incorrect registration");
                    }
                    System.out.println("PASS patched=" + patched + " cleanroom=" + cleanroom
                            + " enabled=" + enabled + " registered=" + registrations.size());
                }
            }
        }
    }
}
