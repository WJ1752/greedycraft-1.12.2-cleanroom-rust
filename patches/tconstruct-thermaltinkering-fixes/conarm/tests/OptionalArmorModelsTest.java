import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarFile;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import slimeknights.tconstruct.library.modifiers.IModifier;

/** Exercise real parser, registration and both cache consumers without starting Minecraft. */
public final class OptionalArmorModelsTest extends ClassLoader {
    private static final String BASE = "slimeknights/tconstruct/library/client/model/";
    private static final String MODEL_HELPER = BASE + "ModelHelper";
    private static final String VANILLA = BASE + "ModifierModelLoader";
    private static final String STELLAR = "github/kasuminova/stellarcore/mixin/tconstruct/MixinModifierModelLoader";
    private static final String RL = "Lnet/minecraft/util/ResourceLocation;";
    private static final String RM = "Lnet/minecraft/client/resources/IResourceManager;";
    private final Map<String, byte[]> definitions = new HashMap<String, byte[]>();
    private final List<String> errors = Collections.synchronizedList(new ArrayList<String>());
    private final AtomicInteger parseErrors = new AtomicInteger();
    private static int checks;
    private int serial;

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }

    private static byte[] bytes(ClassNode type) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static ClassNode type(String name) {
        ClassNode type = new ClassNode();
        type.version = Opcodes.V1_8;
        type.access = Opcodes.ACC_PUBLIC;
        type.name = name;
        type.superName = "java/lang/Object";
        return type;
    }

    private void add(ClassNode type) {
        definitions.put(type.name.replace('/', '.'), bytes(type));
    }

    private void add(JarFile jar, String name) throws Exception {
        add(JeiFoamPatchIO.read(jar, name));
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (!definitions.containsKey(name)) return super.loadClass(name, resolve);
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                byte[] code = definitions.get(name);
                loaded = defineClass(name, code, 0, code.length);
            }
            if (resolve) resolveClass(loaded);
            return loaded;
        }
    }

    private Class<?> load(String name) throws Exception {
        return loadClass(name.replace('/', '.'));
    }

    private static MethodNode method(ClassNode type, String name, String desc) {
        return JeiFoamPatchIO.method(type, name, desc);
    }

    private static Object invoke(Method method, Object object, Object... args) throws Throwable {
        try {
            return method.invoke(object, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method accessible(Class<?> type, String name, Class<?>... parameters) throws Exception {
        Method method = type.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private void parser(JarFile jar) throws Exception {
        ClassNode source = JeiFoamPatchIO.read(jar, MODEL_HELPER);
        ClassNode probe = type(MODEL_HELPER);
        for (FieldNode field : source.fields) {
            if (field.name.equals("GSON")) probe.fields.add(field);
        }
        probe.methods.add(method(source, "getReaderForResource", "(" + RL + ")Ljava/io/Reader;"));
        probe.methods.add(method(source, "getReaderForResource", "(" + RL + RM + ")Ljava/io/Reader;"));
        MethodNode textures = method(source, "loadTexturesFromJson", "(" + RL + ")Ljava/util/Map;");
        MethodNode original = new MethodNode(Opcodes.ASM9, textures.access, "loadTexturesOriginal",
                textures.desc, textures.signature, new String[] {"java/io/IOException"});
        textures.accept(original);
        probe.methods.add(original);
        MethodInsnNode reader = JeiFoamPatchIO.call(textures, MODEL_HELPER, "getReaderForResource");
        check(reader.desc.equals("(" + RL + ")Ljava/io/Reader;"), "Reader descriptor must be preserved");
        reader.owner = PatchConarmModels.HELPER;
        reader.name = "getReaderForTextureDefinition";
        probe.methods.add(textures);

        // Keep the original texture-adapter initialization, omitting unrelated transform adapters.
        MethodNode initializer = new MethodNode(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        boolean copying = false;
        boolean finished = false;
        for (AbstractInsnNode insn : method(source, "<clinit>", "()V").instructions) {
            if (insn instanceof TypeInsnNode && insn.getOpcode() == Opcodes.NEW
                    && ((TypeInsnNode) insn).desc.equals("com/google/gson/GsonBuilder")) copying = true;
            if (copying && insn.getOpcode() >= 0) initializer.instructions.add(insn.clone(
                    new HashMap<LabelNode, LabelNode>()));
            if (copying && insn instanceof MethodInsnNode
                    && ((MethodInsnNode) insn).name.equals("registerTypeAdapter")) {
                finished = true;
                break;
            }
        }
        check(finished, "real texture adapter initialization must exist");
        initializer.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "com/google/gson/GsonBuilder",
                "create", "()Lcom/google/gson/Gson;", false));
        initializer.instructions.add(new FieldInsnNode(Opcodes.PUTSTATIC, MODEL_HELPER, "GSON",
                "Lcom/google/gson/Gson;"));
        initializer.instructions.add(new InsnNode(Opcodes.RETURN));
        probe.methods.add(initializer);
        add(probe);
        add(jar, BASE + "format/ModelTextureDeserializer");
        add(jar, BASE + "format/ModelTextureDeserializer$1");
    }

    private void registration(JarFile jar, JarFile conarm, byte[] patchedClient) throws Exception {
        ClassNode register = type(PatchConarmModels.REGISTER);
        register.methods.add(method(JeiFoamPatchIO.read(jar, register.name),
                "registerModifierModel", PatchConarmModels.DESCRIPTOR));
        add(register);
        ClassNode owner = type("slimeknights/tconstruct/common/ClientProxy");
        owner.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "modifierLoader",
                "L" + VANILLA + ";", null, null));
        add(owner);
        ClassNode utils = type("c4/conarm/lib/utils/ConstructUtils");
        utils.methods.add(method(JeiFoamPatchIO.read(conarm, utils.name), "getResource",
                "(Ljava/lang/String;)" + RL));
        add(utils);

        ClassNode changed = new ClassNode();
        new ClassReader(patchedClient).accept(changed, 0);
        MethodInsnNode call = PatchConarmModels.registration(changed);
        check(call.owner.equals(PatchConarmModels.HELPER), "implicit registration must use helper");
        ClassNode original = JeiFoamPatchIO.read(conarm, PatchConarmModels.CLIENT);
        MethodInsnNode old = PatchConarmModels.registration(original);
        call.owner = old.owner;
        call.name = old.name;
        check(Arrays.equals(bytes(original), bytes(changed)),
                "all ClientProxy bytecode except one call must remain unchanged");
        call.owner = PatchConarmModels.HELPER;
        call.name = "register";
        MethodNode source = method(changed, "registerModels",
                "(Lnet/minecraftforge/client/event/ModelRegistryEvent;)V");
        AbstractInsnNode start = call;
        while (!(start instanceof LdcInsnNode
                && "models/item/modifiers/".equals(((LdcInsnNode) start).cst))) start = start.getPrevious();
        while (!(start instanceof VarInsnNode && start.getOpcode() == Opcodes.ALOAD
                && ((VarInsnNode) start).var == 2)) start = start.getPrevious();
        ClassNode probe = type("ImplicitArmorRegistrationProbe");
        MethodNode entry = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "register",
                "(Ljava/lang/Object;Ljava/lang/Object;Lslimeknights/tconstruct/library/modifiers/IModifier;)V",
                null, null);
        for (AbstractInsnNode insn = start; ; insn = insn.getNext()) {
            if (insn.getOpcode() >= 0) entry.instructions.add(insn.clone(new HashMap<LabelNode, LabelNode>()));
            if (insn == call) break;
        }
        entry.instructions.add(new InsnNode(Opcodes.RETURN));
        probe.methods.add(entry);
        add(probe);
    }

    private void consumers(JarFile tcon, JarFile stellar) throws Exception {
        ClassNode source = JeiFoamPatchIO.read(tcon, VANILLA);
        ClassNode probe = type(VANILLA);
        probe.fields.addAll(source.fields);
        // Test-only log capture replaces startup initialization; consumer code stays verbatim.
        for (FieldNode field : probe.fields) if (field.name.equals("log")) field.access &= ~Opcodes.ACC_FINAL;
        for (String name : new String[] {"<init>", "registerModifierFile", "func_110549_a", "loadFilesIntoCache"}) {
            for (MethodNode method : source.methods) if (method.name.equals(name)) probe.methods.add(method);
        }
        add(probe);
        source = JeiFoamPatchIO.read(stellar, STELLAR);
        probe = type(STELLAR);
        probe.fields.addAll(source.fields);
        for (MethodNode method : source.methods) {
            if (method.name.equals("<init>") || method.name.equals("stellar_core$ensureCache")
                    || method.name.equals("stellar_core$loadFilesIntoCache")
                    || method.name.equals("stellar_core$onResourceManagerReload")
                    || method.name.equals("lambda$stellar_core$loadFilesIntoCache$1")) probe.methods.add(method);
        }
        // Select the enabled parallel-loader configuration; consumer/reload bodies are unchanged.
        MethodNode enabled = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                "stellar_core$concurrent", "()Z", null, null);
        enabled.instructions.add(new InsnNode(Opcodes.ICONST_1));
        enabled.instructions.add(new InsnNode(Opcodes.IRETURN));
        probe.methods.add(enabled);
        add(probe);
        add(type("org/spongepowered/asm/mixin/injection/callback/CallbackInfo"));
    }

    private final class Consumer {
        final boolean stellar;
        final Object object;
        final Class<?> type;
        final Method reload;
        final Method build;

        Consumer(boolean parallel) throws Exception {
            stellar = parallel;
            type = load(stellar ? STELLAR : VANILLA);
            object = type.getConstructor().newInstance();
            Logger log = (Logger) Proxy.newProxyInstance(Logger.class.getClassLoader(), new Class<?>[] {Logger.class},
                    (proxy, method, args) -> {
                        if (method.getName().equals("error")) {
                            errors.add(Arrays.toString(args));
                            for (Object arg : args) if (arg instanceof JsonParseException) parseErrors.incrementAndGet();
                        }
                        return method.getReturnType() == boolean.class ? Boolean.FALSE : null;
                    });
            field(type, "log").set(null, log);
            reload = stellar ? accessible(type, "stellar_core$onResourceManagerReload", IResourceManager.class,
                    load("org/spongepowered/asm/mixin/injection/callback/CallbackInfo"))
                    : accessible(type, "func_110549_a", IResourceManager.class);
            build = accessible(type, stellar ? "stellar_core$ensureCache" : "loadFilesIntoCache");
        }

        void reload() throws Throwable {
            if (stellar) {
                invoke(reload, object, Minecraft.func_71410_x().resources, null);
                check(!field(type, "stellar_core$cacheLoaded").getBoolean(object), "StellarCore reload resets cacheLoaded");
            } else {
                invoke(reload, object, Minecraft.func_71410_x().resources);
                check(field(type, "cache").get(object) == null, "vanilla reload clears cache only");
            }
        }

        @SuppressWarnings("unchecked")
        Map<String, Map<String, String>> cache() throws Throwable {
            if (stellar) return (Map<String, Map<String, String>>) invoke(build, object);
            if (field(type, "cache").get(object) == null) {
                // This is the original loadModel lazy-cache precondition.
                field(type, "cache").set(object, new HashMap<String, Map<String, String>>());
                invoke(build, object);
            }
            return (Map<String, Map<String, String>>) field(type, "cache").get(object);
        }
    }

    private static final class Resources implements IResourceManager {
        final Map<String, byte[]> content = new HashMap<String, byte[]>();
        final Map<String, IOException> lookupFailures = new HashMap<String, IOException>();
        final Map<String, IOException> openFailures = new HashMap<String, IOException>();
        final Map<String, IOException> readFailures = new HashMap<String, IOException>();
        final AtomicInteger lookups = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();

        public IResource func_110536_a(final ResourceLocation location) throws IOException {
            lookups.incrementAndGet();
            final String key = location.toString();
            if (lookupFailures.containsKey(key)) throw lookupFailures.get(key);
            if (!content.containsKey(key)) throw new FileNotFoundException(key);
            return new IResource() {
                public InputStream func_110527_b() throws IOException {
                    if (openFailures.containsKey(key)) throw openFailures.get(key);
                    final ByteArrayInputStream bytes = new ByteArrayInputStream(content.get(key));
                    return new InputStream() {
                        public int read() throws IOException {
                            if (readFailures.containsKey(key)) throw readFailures.get(key);
                            return bytes.read();
                        }
                        public int read(byte[] buffer, int offset, int length) throws IOException {
                            if (readFailures.containsKey(key)) throw readFailures.get(key);
                            return bytes.read(buffer, offset, length);
                        }
                        public void close() { closes.incrementAndGet(); }
                    };
                }
            };
        }
    }

    private static ResourceLocation location(String text) {
        int colon = text.indexOf(':');
        return new ResourceLocation(text.substring(0, colon), text.substring(colon + 1));
    }

    private static IModifier modifier(final String id) {
        return () -> id;
    }

    private static String id(String location) {
        return location.substring(location.lastIndexOf('/') + 1);
    }

    private static void expect(Method method, Object object, Class<? extends Throwable> expected,
            Throwable exact, Object... args) throws Throwable {
        try {
            invoke(method, object, args);
            throw new AssertionError("Expected " + expected.getName());
        } catch (Throwable failure) {
            Throwable cause = failure;
            while (!expected.isInstance(cause) && cause.getCause() != null) cause = cause.getCause();
            check(expected.isInstance(cause), "failure must propagate as " + expected + ": " + failure);
            if (exact != null) check(cause == exact, "original stream/lookup exception must propagate");
        }
    }

    private void run(Path work, JarFile conarm) throws Throwable {
        Resources resources = new Resources();
        Minecraft.func_71410_x().resources = resources;
        Consumer vanilla = new Consumer(false);
        Consumer stellar = new Consumer(true);
        field(load("slimeknights/tconstruct/common/ClientProxy"), "modifierLoader").set(null, vanilla.object);
        Method register = load("ImplicitArmorRegistrationProbe").getMethod("register", Object.class, Object.class, IModifier.class);
        Method explicit = load(PatchConarmModels.REGISTER).getMethod("registerModifierModel", IModifier.class, ResourceLocation.class);
        Method helperRegister = load(PatchConarmModels.HELPER).getMethod("register", IModifier.class, ResourceLocation.class);
        Method textures = load(MODEL_HELPER).getMethod("loadTexturesFromJson", ResourceLocation.class);
        Method original = load(MODEL_HELPER).getMethod("loadTexturesOriginal", ResourceLocation.class);
        Method required = load(MODEL_HELPER).getMethod("getReaderForResource", ResourceLocation.class);
        List<String> missing = Files.readAllLines(work.resolve("missing.txt"), StandardCharsets.UTF_8);
        check(missing.size() == 57 && new HashSet<String>(missing).size() == 57, "all 57 real missing definitions");
        for (String key : missing) {
            invoke(register, null, null, null, modifier(id(key)));
            expect(original, null, FileNotFoundException.class, null, location(key));
            Object parsed = invoke(textures, null, location(key));
            check(parsed instanceof Map && ((Map<?, ?>) parsed).isEmpty(), "optional definition parses as an empty map: " + key);
        }
        check(resources.lookups.get() == missing.size() * 2, "registration must never probe resources");
        Map<String, Map<String, String>> valid = new LinkedHashMap<String, Map<String, String>>();
        int optionalValid = 0;
        for (String line : Files.readAllLines(work.resolve("valid.tsv"), StandardCharsets.UTF_8)) {
            String[] columns = line.split("\t");
            String key = columns[0];
            byte[] data = Files.readAllBytes(work.resolve("resources").resolve(columns[1]));
            resources.content.put(key + ".json", data);
            @SuppressWarnings("unchecked")
            Map<String, Object> document = new Gson().fromJson(new String(data, StandardCharsets.UTF_8), Map.class);
            @SuppressWarnings("unchecked")
            Map<String, String> expected = (Map<String, String>) document.get("textures");
            valid.put(key, expected);
            if (key.startsWith("conarm:")) {
                optionalValid++;
                invoke(register, null, null, null, modifier(id(key)));
            } else {
                invoke(explicit, null, modifier("explicit." + serial++), location(key));
            }
            check(expected.equals(invoke(textures, null, location(key))), "real valid texture map must be preserved: " + key);
            check(expected.equals(invoke(original, null, location(key))), "original valid parser baseline: " + key);
        }
        check(optionalValid == 30, "all 30 shipped ConArm modifier models remain usable");
        Object registrations = field(vanilla.type, "locations").get(vanilla.object);
        field(stellar.type, "locations").set(stellar.object, registrations);
        for (Consumer consumer : new Consumer[] {vanilla, stellar}) {
            consumer.reload();
            Map<String, Map<String, String>> cache = consumer.cache();
            check(!cache.containsKey("null"), "empty definitions must not introduce a fake texture");
            for (String key : missing) {
                check(!cache.get("default").containsKey(id(key)), "absent optional model must contribute no texture");
            }
            for (Map.Entry<String, Map<String, String>> row : valid.entrySet()) {
                if (!row.getKey().startsWith("conarm:")) continue;
                for (Map.Entry<String, String> texture : row.getValue().entrySet()) {
                    check(texture.getValue().equals(cache.get(texture.getKey()).get(id(row.getKey()))),
                            "real consumer must retain armor modifier texture");
                }
            }
        }
        check(errors.isEmpty(), "neither real consumer should log missing optional errors: " + errors);

        String late = missing.get(0);
        Resources next = new Resources();
        next.content.putAll(resources.content);
        next.content.put(late + ".json", ("{\"textures\":{\"default\":\"overlay:armor\","
                + "\"helmet\":\"overlay:helmet\"}}").getBytes(StandardCharsets.UTF_8));
        Minecraft.func_71410_x().resources = next;
        for (Consumer consumer : new Consumer[] {vanilla, stellar}) {
            consumer.reload();
            check("overlay:helmet".equals(consumer.cache().get("helmet").get(id(late))),
                    "late resource-manager replacement/overlay must reach real consumer");
        }
        next.content.remove(late + ".json");
        for (Consumer consumer : new Consumer[] {vanilla, stellar}) {
            consumer.reload();
            check(!consumer.cache().get("default").containsKey(id(late)), "overlay removal must be honored");
        }
        stellar.reload();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Object>> futures = new ArrayList<Future<Object>>();
            for (int i = 0; i < 8; i++) futures.add(pool.submit(() -> {
                try { return stellar.cache(); } catch (Throwable e) { throw new Exception(e); }
            }));
            Object first = futures.get(0).get();
            for (Future<Object> future : futures) check(future.get() == first, "StellarCore concurrent cache identity");
        } finally {
            pool.shutdownNow();
        }

        // Explicit defaults, other domains, other paths, and unregistered lookalikes stay required.
        String explicitDefault = "conarm:models/item/modifiers/explicit_required_armor";
        invoke(explicit, null, modifier(id(explicitDefault)), location(explicitDefault));
        for (String key : new String[] {explicitDefault, "conarm:models/item/modifiers/unregistered_armor",
                "other:models/item/modifiers/wrong_domain", "conarm:models/required"}) {
            if (key.contains("wrong_domain") || key.endsWith("/required")) {
                invoke(helperRegister, null, modifier(id(key)), location(key));
            }
            expect(textures, null, FileNotFoundException.class, null, location(key));
        }
        expect(required, null, FileNotFoundException.class, null, location(late));
        String asset = late + ".json";
        IOException lookup = new IOException("lookup failure");
        next.lookupFailures.put(asset, lookup);
        expect(textures, null, IOException.class, lookup, location(late));
        next.lookupFailures.clear();
        next.content.put(asset, "{\"textures\":{}}".getBytes(StandardCharsets.UTF_8));
        for (IOException failure : new IOException[] {new FileNotFoundException("stream open"), new IOException("stream open")}) {
            next.openFailures.put(asset, failure);
            expect(textures, null, IOException.class, failure, location(late));
        }
        next.openFailures.clear();
        for (IOException failure : new IOException[] {new FileNotFoundException("stream read"), new IOException("stream read")}) {
            next.readFailures.put(asset, failure);
            int closed = next.closes.get();
            expect(textures, null, IOException.class, failure, location(late));
            check(next.closes.get() == closed + 1, "reader must close after stream failure");
        }
        next.readFailures.clear();
        for (String malformed : new String[] {"{\"textures\":{\"helmet\":", "{}", "{\"textures\":5}"}) {
            next.content.put(asset, malformed.getBytes(StandardCharsets.UTF_8));
            int closed = next.closes.get();
            expect(textures, null, JsonParseException.class, null, location(late));
            check(next.closes.get() == closed + 1, "reader must close after parse failure");
        }
        // The real cache consumers also retain their original parse-error behavior.
        for (Consumer consumer : new Consumer[] {vanilla, stellar}) {
            consumer.reload();
            if (!consumer.stellar) field(consumer.type, "cache").set(consumer.object, new HashMap<String, Map<String, String>>());
            expect(consumer.build, consumer.object, JsonParseException.class, null);
        }
        check(parseErrors.get() == 2, "both consumers must still report malformed definitions: " + errors);
        System.out.println("PASS: " + missing.size() + " real optional misses; " + valid.size()
                + " real valid models (30 ConArm); original registration delegation and exact hook scope");
        System.out.println("PASS: vanilla/StellarCore real cache consumers, reload add/remove/manager replacement, 8 concurrent loads");
        System.out.println("PASS: required files, original reader, lookup IO, stream open/read FileNotFound/IO, malformed JSON and closure");
        System.out.println("PASS: " + checks + " targeted assertions; Java verifier enabled");
    }

    public static void main(String[] args) throws Throwable {
        OptionalArmorModelsTest test = new OptionalArmorModelsTest();
        Path work = Paths.get(args[3]);
        try (JarFile tcon = new JarFile(args[0]); JarFile conarm = new JarFile(args[1]); JarFile stellar = new JarFile(args[2])) {
            test.parser(tcon);
            test.registration(tcon, conarm, Files.readAllBytes(work.resolve("runtime").resolve(PatchConarmModels.CLIENT + ".class")));
            test.consumers(tcon, stellar);
            test.definitions.put(PatchConarmModels.HELPER.replace('/', '.'),
                    Files.readAllBytes(work.resolve("runtime").resolve(PatchConarmModels.HELPER + ".class")));
            test.run(work, conarm);
        }
    }
}
