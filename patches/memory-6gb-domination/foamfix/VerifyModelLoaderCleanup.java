import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.reflect.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

public final class VerifyModelLoaderCleanup implements Opcodes {
    private static final Field TABLE;
    static {
        try {
            TABLE = HashMap.class.getDeclaredField("table");
            TABLE.setAccessible(true);
        } catch (ReflectiveOperationException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static int slots(Map<?, ?> map) throws Exception {
        Object[] table = (Object[]) TABLE.get(map);
        return table == null ? 0 : table.length;
    }

    private static long tableBytes(Map<?, ?> map) throws Exception {
        Object[] table = (Object[]) TABLE.get(map);
        return table == null ? 0 : SizeAgent.instrumentation.getObjectSize(table);
    }

    private static Map<Object, Object> populated(int count) {
        Map<Object, Object> map = new HashMap<>();
        for (int i = 0; i < count; i++) map.put(i, new Object());
        return map;
    }

    private static byte[] normalized(ClassNode type) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] readEntry(JarFile jar, String name) throws Exception {
        try (InputStream input = jar.getInputStream(jar.getJarEntry(name));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toByteArray();
        }
    }

    private static int structural(Path before, Path after) throws Exception {
        try (JarFile original = new JarFile(before.toFile()); JarFile patched = new JarFile(after.toFile())) {
            ClassNode baseline = JeiFoamPatchIO.read(original, PatchModelLoaderCleanup.TYPE);
            ClassNode changed = JeiFoamPatchIO.read(patched, PatchModelLoaderCleanup.TYPE);
            require(baseline.version == V1_8 && changed.version == V1_8, "Runtime major must remain 52");
            for (MethodNode method : changed.methods)
                new Analyzer<>(new BasicVerifier()).analyze(changed.name, method);
            int methods = changed.methods.size();
            MethodNode cleanup = JeiFoamPatchIO.method(changed, "cleanup",
                    "(L" + PatchModelLoaderCleanup.LOADER + ";)V");
            int sites = 0;
            for (AbstractInsnNode instruction : cleanup.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (!call.owner.equals(changed.name)
                        || !call.name.equals(PatchModelLoaderCleanup.METHOD)) continue;
                AbstractInsnNode name = PatchModelLoaderCleanup.previous(call);
                require(name instanceof LdcInsnNode
                        && (((LdcInsnNode) name).cst.equals("loadingExceptions")
                        || ((LdcInsnNode) name).cst.equals("stateModels")),
                        "Unexpected cache field name");
                cleanup.instructions.remove(name);
                MethodInsnNode invoke = new MethodInsnNode(INVOKEVIRTUAL, PatchModelLoaderCleanup.HANDLE,
                        "invoke", "(L" + PatchModelLoaderCleanup.LOADER + ";)Ljava/util/Map;", false);
                cleanup.instructions.set(call, invoke);
                cleanup.instructions.insert(invoke, new MethodInsnNode(INVOKEINTERFACE,
                        "java/util/Map", "clear", "()V", true));
                sites++;
            }
            require(sites == 2, "Unexpected modified cleanup count");
            require(changed.methods.removeIf(m -> m.name.equals(PatchModelLoaderCleanup.METHOD)),
                    "Missing injected helper");
            require(Arrays.equals(normalized(baseline), normalized(changed)),
                    "Undo did not reproduce baseline, including config gate/exception handlers/initializers");
            List<String> names = original.stream().map(e -> e.getName()).collect(Collectors.toList());
            require(names.equals(patched.stream().map(e -> e.getName()).collect(Collectors.toList())),
                    "JAR order/inventory changed");
            int unchanged = 0;
            for (String name : names) {
                boolean equal = Arrays.equals(readEntry(original, name), readEntry(patched, name));
                require(equal != name.equals(PatchModelLoaderCleanup.TYPE + ".class"), "Unexpected change: " + name);
                if (equal) unchanged++;
            }
            require(unchanged == 185, "Unexpected existing entry count");
            return methods;
        }
    }

    private static final class Runner implements AutoCloseable {
        final URLClassLoader loader;
        final Class<?> modelType;
        final Constructor<?> constructor;
        final Method cleanup;
        final Object config;
        final Field enabled;

        Runner(Path jar, Path stubs, Path forge, Path guava) throws Exception {
            URL[] urls = { stubs.toUri().toURL(), jar.toUri().toURL(), forge.toUri().toURL(), guava.toUri().toURL() };
            loader = new URLClassLoader(urls, null);
            modelType = loader.loadClass(PatchModelLoaderCleanup.LOADER.replace('/', '.'));
            constructor = modelType.getConstructor(Map.class, Map.class);
            cleanup = loader.loadClass(PatchModelLoaderCleanup.TYPE.replace('/', '.')).getMethod("cleanup", modelType);
            config = loader.loadClass("pl.asie.foamfix.shared.FoamFixShared").getField("config").get(null);
            enabled = config.getClass().getField("clModelLoaderCleanup");
        }

        Object create(Map<Object, Object> exceptions, Map<Object, Object> models) throws Exception {
            return constructor.newInstance(exceptions, models);
        }

        Object field(Object target, String name) throws Exception {
            Field field = modelType.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        }

        @SuppressWarnings("unchecked")
        Map<Object, Object> map(Object target, String name) throws Exception {
            return (Map<Object, Object>) field(target, name);
        }

        void run(Object target) throws Exception {
            cleanup.invoke(null, target);
        }

        public void close() throws Exception { loader.close(); }
    }

    private static final class CountingMap extends HashMap<Object, Object> {
        int clears;
        @Override public void clear() { clears++; super.clear(); }
    }

    private static final class FailingMap extends HashMap<Object, Object> {
        @Override public void clear() { throw new IllegalStateException("fixture-clear-failure"); }
    }

    public static void main(String[] args) throws Exception {
        int verified = structural(Paths.get(args[0]), Paths.get(args[1]));
        require(SizeAgent.instrumentation != null, "Test-only size agent missing");
        int baselineSlots;
        long baselineBytes;
        long patchedBytes;
        int scenarios = 0;
        try (Runner baseline = new Runner(Paths.get(args[0]), Paths.get(args[3]), Paths.get(args[4]), Paths.get(args[5]));
             Runner patched = new Runner(Paths.get(args[1]), Paths.get(args[3]), Paths.get(args[4]), Paths.get(args[5]))) {
            // A bounded synthetic fixture: these counts are not pack measurements.
            Object oldLoader = baseline.create(populated(4096), populated(32768));
            baseline.run(oldLoader);
            Map<Object, Object> oldExceptions = baseline.map(oldLoader, "loadingExceptions");
            Map<Object, Object> oldModels = baseline.map(oldLoader, "stateModels");
            require(oldExceptions.isEmpty() && oldModels.isEmpty(), "Baseline clear failed");
            baselineSlots = slots(oldExceptions) + slots(oldModels);
            baselineBytes = tableBytes(oldExceptions) + tableBytes(oldModels);
            require(baselineSlots == 73728, "Unexpected fixture capacity");

            Map<Object, Object> exceptions = populated(4096), models = populated(32768);
            Object current = patched.create(exceptions, models);
            Object untouched = patched.field(current, "untouched");
            patched.run(current);
            Map<Object, Object> clearedExceptions = patched.map(current, "loadingExceptions");
            Map<Object, Object> clearedModels = patched.map(current, "stateModels");
            require(exceptions.isEmpty() && models.isEmpty(), "External aliases no longer cleared");
            require(clearedExceptions != exceptions && clearedModels != models, "Vanilla maps not replaced");
            require(clearedExceptions.getClass() == HashMap.class && clearedModels.getClass() == HashMap.class,
                    "Replacement map semantics changed");
            require(slots(clearedExceptions) == 0 && slots(clearedModels) == 0, "Replacement retained bucket table");
            require(patched.field(current, "untouched") == untouched, "Unrelated loader field changed");
            patchedBytes = tableBytes(clearedExceptions) + tableBytes(clearedModels);
            scenarios++;

            patched.run(current);
            require(patched.map(current, "stateModels") == clearedModels
                    && patched.map(current, "loadingExceptions") == clearedExceptions, "Repeated cleanup allocated maps");
            clearedModels.put(null, new Object());
            clearedModels.put("late-model", new Object());
            clearedExceptions.put("late-error", new Object());
            patched.run(current);
            require(clearedModels.isEmpty() && clearedExceptions.isEmpty(), "Refilled map aliases not cleared");
            require(patched.map(current, "stateModels") != clearedModels
                    && slots(patched.map(current, "stateModels")) == 0, "Refilled table was retained");
            scenarios += 2;

            Map<Object, Object> emptyA = new HashMap<>(), emptyB = new HashMap<>();
            Object empty = patched.create(emptyA, emptyB);
            patched.run(empty);
            require(patched.map(empty, "loadingExceptions") == emptyA && patched.map(empty, "stateModels") == emptyB,
                    "Never-populated maps unnecessarily replaced");
            scenarios++;

            Map<Object, Object> disabledA = populated(30), disabledB = populated(50);
            Object disabled = patched.create(disabledA, disabledB);
            patched.enabled.setBoolean(patched.config, false);
            patched.run(disabled);
            require(disabledA.size() == 30 && disabledB.size() == 50
                    && patched.map(disabled, "loadingExceptions") == disabledA
                    && patched.map(disabled, "stateModels") == disabledB, "Disabled config was ignored");
            patched.enabled.setBoolean(patched.config, true);
            scenarios++;

            CountingMap customA = new CountingMap();
            Map<Object, Object> customB = new LinkedHashMap<>();
            customA.put(1, 2); customB.put(3, 4);
            Object custom = patched.create(customA, customB);
            patched.run(custom);
            require(customA.clears == 1 && customB.isEmpty()
                    && patched.map(custom, "loadingExceptions") == customA
                    && patched.map(custom, "stateModels") == customB, "Custom map behavior/identity changed");
            Map<Object, Object> identity = new IdentityHashMap<>();
            identity.put(new String("equal"), 1); identity.put(new String("equal"), 2);
            Object customIdentity = patched.create(identity, new HashMap<>());
            patched.run(customIdentity);
            require(identity.isEmpty() && patched.map(customIdentity, "loadingExceptions") == identity,
                    "Identity map replaced");
            scenarios += 2;

            FailingMap broken = new FailingMap(); broken.put(1, 2);
            Object failure = patched.create(broken, populated(100));
            ByteArrayOutputStream errors = new ByteArrayOutputStream();
            PrintStream prior = System.err;
            try (PrintStream capture = new PrintStream(errors)) {
                System.setErr(capture);
                patched.run(failure);
            } finally { System.setErr(prior); }
            require(errors.toString().contains("fixture-clear-failure"), "Existing failure reporting missing");
            require(broken.size() == 1 && patched.map(failure, "loadingExceptions") == broken
                    && patched.map(failure, "stateModels").isEmpty()
                    && slots(patched.map(failure, "stateModels")) == 0, "Cache failure isolation changed");
            scenarios++;
        }
        String json = String.format(Locale.ROOT, String.join("\n",
                "{",
                "  \"passed\": true,",
                "  \"java_version\": \"%s\",",
                "  \"runtime_class_major\": 52,",
                "  \"basic_verifier_methods\": %d,",
                "  \"undo_reproduces_entire_baseline_class\": true,",
                "  \"unchanged_entries\": 185,",
                "  \"focused_lifecycle_scenarios\": %d,",
                "  \"actual_foamfix_method_handle_helper\": true,",
                "  \"actual_cleanroom_reflection_helper\": true,",
                "  \"private_final_field_replacement_verified\": true,",
                "  \"synthetic_loading_exception_entries\": 4096,",
                "  \"synthetic_state_model_entries\": 32768,",
                "  \"baseline_post_clear_bucket_slots\": %d,",
                "  \"patched_post_clear_bucket_slots\": 0,",
                "  \"baseline_post_clear_bucket_arrays_shallow_bytes\": %d,",
                "  \"patched_post_clear_bucket_arrays_shallow_bytes\": %d,",
                "  \"external_aliases_cleared\": true,",
                "  \"custom_map_identity_preserved\": true,",
                "  \"disabled_config_preserved\": true,",
                "  \"failure_isolation_preserved\": true,",
                "  \"forced_gc\": false,",
                "  \"game_launched\": false,",
                "  \"actual_pack_heap_or_working_set_measured\": false",
                "}", ""), System.getProperty("java.version"), verified, scenarios, baselineSlots, baselineBytes, patchedBytes);
        Files.write(Paths.get(args[2]), json.getBytes(StandardCharsets.UTF_8));
        System.out.print(json);
    }
}
