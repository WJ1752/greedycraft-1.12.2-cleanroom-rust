import com.google.gson.*;
import greedycraft.abyssalcraft.ConfigErrorPatches;
import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Differential tests of vendor control flow, with only game/GUI dependencies substituted. */
public final class ConfigErrorVerifier implements Opcodes {
    static final String MATH = "guichaguri.betterfps.transformers.MathTransformer";
    static final String VILLAGE = "astrotibs.villagenames.config.village.VillageGeneratorConfigHandler";
    static final String RECIPES = "org.dave.compactmachines3.miniaturization.MultiblockRecipes";
    static final String FACTORY = "crazypants.enderio.base.config.recipes.RecipeFactory";
    static final String PAGE = "vazkii.patchouli.client.book.page.PageEntity";
    static int assertions, methods, errors, infos;

    public static void main(String[] args) throws Exception {
        if (args[0].equals("--prepare-better")) {
            Path root = Paths.get(args[1]), build = Paths.get(args[2]);
            byte[] before = StartupPatchVerifier.entry(root.resolve("instance/game/mods/BetterFps-1.4.8.jar"), MATH.replace('.', '/') + ".class");
            byte[] after = MetadataPatchVerifier.PATCH.transform(MATH, MATH, before);
            Files.write(build.resolve("MathTransformer.class"), after);
            return;
        }
        Path root = Paths.get(args[0]), build = Paths.get(args[1]);
        MetadataPatchVerifier.index(root, MATH, VILLAGE, RECIPES, FACTORY, PAGE);
        Map<String, byte[]> patched = new HashMap<>();
        for (String target : Arrays.asList(MATH, VILLAGE, RECIPES, FACTORY, PAGE)) {
            byte[] before = MetadataPatchVerifier.VENDOR.get(target);
            byte[] after = MetadataPatchVerifier.PATCH.transform(target, target, before);
            check(!Arrays.equals(before, after) || (target.equals(MATH) && Arrays.equals(before, Files.readAllBytes(build.resolve("MathTransformer.class")))), "vendor changed or already patched");
            check(Arrays.equals(after, MetadataPatchVerifier.PATCH.transform(target, target, after)), "idempotent: " + target);
            ClassNode old = StartupPatchVerifier.read(before), type = StartupPatchVerifier.read(after);
            for (MethodNode method : type.methods) {
                MethodNode previous = StartupPatchVerifier.find(old, method.name, method.desc);
                if (previous != null && StartupPatchVerifier.text(previous).equals(StartupPatchVerifier.text(method))) continue;
                new Analyzer<BasicValue>(new BasicVerifier()).analyze(type.name, method); methods++;
            }
            new ClassReader(after).accept(new org.objectweb.asm.util.CheckClassAdapter(new ClassWriter(0), false), ClassReader.EXPAND_FRAMES);
            patched.put(target, after);
        }
        math(patched.get(MATH), build);
        village(patched.get(VILLAGE), root);
        recipes(MetadataPatchVerifier.VENDOR.get(RECIPES), patched.get(RECIPES), root);
        documentation(patched.get(FACTORY));
        previews(patched.get(PAGE));
        System.out.println("PASS: config/book fixes: " + assertions + " assertions; " + methods + " changed vendor methods verified");
        System.out.println("PASS: BetterFps VANILLA INFO/identity, invalid algorithm ERROR retained, no static-final writes");
        System.out.println("PASS: Village Names 2 mistaken field reads corrected; original double defaults retained");
        System.out.println("PASS: CompactMachines 3 disabled recipes omitted before deserialization; enabled output and genuine errors retained");
        System.out.println("PASS: missing EnderIO gas documentation skipped; gas XML retained; Patchouli entity preview deferred and cached");
    }

    static void math(byte[] bytes, Path build) throws Exception {
        byte[] installed = StartupPatchVerifier.entry(build.resolve("BetterFps-1.4.8.jar"), MATH.replace('.', '/') + ".class");
        check(Arrays.equals(bytes, installed), "tested BetterFps candidate contains exact patch");
        byte[] projection = StartupPatchVerifier.project(bytes, "patchMath", "<clinit>");
        String owner = MATH.replace('.', '/');
        Class<?> clazz = load("MathProbe", projection, mappings(
            owner, "MathProbe",
            "guichaguri/betterfps/BetterFpsConfig", "ConfigErrorVerifier$MathConfig",
            "guichaguri/betterfps/BetterFpsConfig$AlgorithmType", "ConfigErrorVerifier$Algorithm",
            "guichaguri/betterfps/BetterFpsHelper", "ConfigErrorVerifier$MathHelper"));
        Method patch = clazz.getDeclaredMethod("patchMath", byte[].class); patch.setAccessible(true);
        Object transformer = clazz.getConstructor().newInstance();
        byte[] source = {1, 2, 3};
        errors = infos = 0; MathHelper.config.algorithm = Algorithm.VANILLA;
        for (int i = 0; i < 2; i++) check(patch.invoke(transformer, source) == source, "VANILLA class bytes unchanged");
        check(errors == 0 && infos == 2 && MathHelper.config.algorithm == Algorithm.VANILLA, "selected vanilla logs only INFO");
        MathHelper.config.algorithm = null;
        check(patch.invoke(transformer, source) == source, "invalid algorithm retains class bytes");
        check(errors == 1 && MathHelper.config.algorithm == Algorithm.VANILLA, "actual invalid algorithm still errors/falls back");
        MethodNode body = StartupPatchVerifier.find(StartupPatchVerifier.read(bytes), "patchMath", "([B)[B");
        for (AbstractInsnNode insn : body.instructions) {
            if (insn instanceof FieldInsnNode && insn.getOpcode() == PUTSTATIC) check(false, "unexpected static field write");
        }
    }

    static void village(byte[] bytes, Path root) throws Exception {
        ClassNode type = StartupPatchVerifier.read(bytes);
        int corrected = 0;
        for (MethodNode method : type.methods) {
            FieldInsnNode previous = null;
            for (AbstractInsnNode insn : method.instructions) {
                if (!(insn instanceof FieldInsnNode)) continue;
                FieldInsnNode field = (FieldInsnNode) insn;
                if (field.getOpcode() == PUTSTATIC && field.desc.equals("Ljava/lang/String;")) previous = field;
                if (field.getOpcode() != GETSTATIC || previous == null) continue;
                if (previous.name.equals("componentModernJungleSmallHouse3_string")
                        || previous.name.equals("componentModernSwampHorribleSecret_string")) {
                    check(previous.name.equals(field.name), "read the just-loaded config value"); corrected++; previous = null;
                }
            }
        }
        check(corrected == 2, "exactly two vendor typos fixed");
        byte[] projection = StartupPatchVerifier.project(bytes, "parseDoubleArray", "convertDoubleArrayToString");
        Class<?> clazz = load("VillageProbe", projection, mappings(type.name, "VillageProbe",
                "astrotibs/villagenames/utility/LogHelper", "ConfigErrorVerifier$VillageLog"));
        Method parse = clazz.getDeclaredMethod("parseDoubleArray", String.class, ArrayList.class);
        List<String> cfg = Files.readAllLines(root.resolve("instance/game/config/VillageNames4/newvillages/village_gen.cfg"), StandardCharsets.UTF_8);
        int tested = 0; errors = 0;
        for (String line : cfg) {
            if (!line.trim().startsWith("S:\"Component:")) continue;
            String value = line.substring(line.indexOf('=') + 1);
            ArrayList<Double> fallback = new ArrayList<>(Arrays.asList(10.1111, .2473, .0748, .3644, .5986));
            Object result = parse.invoke(null, value, fallback);
            check(((List<?>) result).size() == 5, "five parsed generation values"); tested++;
        }
        check(tested > 200 && errors == 0, "all component values accepted by the real vendor parser");
    }

    static void recipes(byte[] before, byte[] after, Path root) throws Exception {
        recipeInputs.clear();
        for (String name : Arrays.asList("example.energycell.json", "wallbreakable.json", "example.zombieegg.json")) {
            byte[] data = Files.readAllBytes(root.resolve("instance/game/config/compactmachines3/recipes").resolve(name));
            check(new JsonParser().parse(new String(data, StandardCharsets.UTF_8)).getAsJsonObject().get("disabled").getAsBoolean(), "disabled state retained");
            recipeInputs.put(name, data);
        }
        recipeInputs.put("enabled.json", "{\"name\":\"enabled\",\"disabled\":false}".getBytes(StandardCharsets.UTF_8));
        recipeInputs.put("invalid.json", "{\"name\":\"invalid\",\"reject\":true}".getBytes(StandardCharsets.UTF_8));
        List<String> old = runRecipes(before, "OriginalRecipes"); int originalErrors = errors, originalReads = recipeReads;
        List<String> fixed = runRecipes(after, "FixedRecipes");
        check(old.equals(fixed) && fixed.equals(Collections.singletonList("enabled")), "enabled recipes unchanged");
        check(originalErrors == 4 && errors == 1, "only intentional disabled-null errors removed");
        check(originalReads == 5 && recipeReads == 2, "disabled recipes never reach vendor deserializer");
        JsonElement enabled = ConfigErrorPatches.enabledRecipe(new ByteArrayInputStream(recipeInputs.get("enabled.json")));
        check(enabled.equals(new JsonParser().parse(new String(recipeInputs.get("enabled.json"), StandardCharsets.UTF_8))), "enabled JSON data unchanged");
    }

    static List<String> runRecipes(byte[] bytes, String name) throws Exception {
        byte[] projection = StartupPatchVerifier.project(bytes, "loadRecipes", "<clinit>");
        Class<?> clazz = load(name, projection, mappings(
            RECIPES.replace('.', '/'), name,
            "org/dave/compactmachines3/CompactMachines3", "ConfigErrorVerifier$RecipeHost",
            "org/dave/compactmachines3/utility/ResourceLoader", "ConfigErrorVerifier$RecipeResources",
            "org/dave/compactmachines3/misc/ConfigurationHandler", "ConfigErrorVerifier$RecipeConfig",
            "org/dave/compactmachines3/utility/SerializationHelper", "ConfigErrorVerifier$RecipeConfig",
            "org/dave/compactmachines3/miniaturization/MultiblockRecipe", "ConfigErrorVerifier$Recipe",
            "org/dave/compactmachines3/utility/Logz", "ConfigErrorVerifier$RecipeLog"));
        errors = recipeReads = 0;
        Method load = clazz.getDeclaredMethod("loadRecipes"); load.setAccessible(true); load.invoke(null);
        Field field = clazz.getDeclaredField("recipes"); field.setAccessible(true);
        List<String> names = new ArrayList<>();
        for (Object value : (List<?>) field.get(null)) names.add(((Recipe) value).name);
        return names;
    }

    static void documentation(byte[] bytes) throws Exception {
        ClassNode type = StartupPatchVerifier.read(bytes);
        MethodNode method = StartupPatchVerifier.find(type, "copyCore", "(Ljava/lang/String;Ljava/lang/String;)V");
        MethodNode projected = MetadataPatchVerifier.copy(method);
        JumpInsnNode branch = null;
        for (AbstractInsnNode insn : projected.instructions) if (insn instanceof JumpInsnNode) { branch = (JumpInsnNode) insn; break; }
        AbstractInsnNode frame = branch.label.getNext();
        while (!(frame instanceof FrameNode) && frame.getOpcode() < 0) frame = frame.getNext();
        check(frame instanceof FrameNode, "documentation join has a frame");
        while (frame.getNext() != null) projected.instructions.remove(frame.getNext());
        projected.instructions.add(new MethodInsnNode(INVOKESTATIC, "MetadataPatchVerifier", "reachedOnline", "()V", false));
        projected.instructions.add(new InsnNode(RETURN));
        projected.tryCatchBlocks.clear(); projected.localVariables.clear();
        ClassNode probe = StartupPatchVerifier.read(StartupPatchVerifier.project(bytes));
        probe.methods.add(projected);
        Class<?> clazz = load("DocumentationProbe", StartupPatchVerifier.write(probe), mappings(type.name, "DocumentationProbe"));
        Object instance = clazz.getConstructor().newInstance();
        Method copy = clazz.getDeclaredMethod("copyCore", String.class, String.class);
        MetadataPatchVerifier.online = 0; copy.invoke(instance, "recipes/conduits-gas.pdf", null);
        check(MetadataPatchVerifier.online == 0, "absent gas PDF is optional");
        copy.invoke(instance, "recipes/conduits-gas.xml", null);
        copy.invoke(instance, "recipes/conduits.pdf", null);
        check(MetadataPatchVerifier.online == 2, "gas recipes and shipped documentation still copied");
    }

    static void previews(byte[] bytes) throws Exception {
        String owner = PAGE.replace('.', '/');
        ClassNode type = StartupPatchVerifier.read(StartupPatchVerifier.project(bytes, "build", "gc112$getEntityCreator"));
        type.fields.removeIf(f -> !f.name.equals("creator") && !f.name.equals("entityId"));
        type.superName = "vazkii/patchouli/client/book/page/abstr/PageWithText";
        MethodNode init = StartupPatchVerifier.find(type, "<init>", "()V");
        for (AbstractInsnNode insn : init.instructions) if (insn instanceof MethodInsnNode) ((MethodInsnNode) insn).owner = type.superName;
        Class<?> clazz = load("PreviewProbe", StartupPatchVerifier.write(type), mappings(
            owner, "PreviewProbe", type.superName, "ConfigErrorVerifier$PageBase",
            "vazkii/patchouli/client/book/BookEntry", "java/lang/Object",
            "vazkii/patchouli/common/util/EntityUtil", "ConfigErrorVerifier$EntityFactory",
            "vazkii/patchouli/common/util/EntityUtil$EntityCreator", "ConfigErrorVerifier$PreviewCreator"));
        Object page = clazz.getConstructor().newInstance(); clazz.getField("entityId").set(page, "mowziesmobs:frostmaw");
        EntityFactory.ready = false; EntityFactory.calls = 0; PageBase.builds = 0;
        clazz.getMethod("build", Object.class, int.class).invoke(page, null, 1);
        check(EntityFactory.calls == 0 && PageBase.builds == 1, "early reload builds text without registry access");
        EntityFactory.ready = true;
        Method get = clazz.getDeclaredMethod("gc112$getEntityCreator"); get.setAccessible(true);
        Object preview = get.invoke(page);
        check(preview != null && get.invoke(page) == preview && EntityFactory.calls == 1, "preview resolves after registry setup and is cached");
        MethodNode load = StartupPatchVerifier.find(StartupPatchVerifier.read(bytes), "loadEntity", "(Lnet/minecraft/world/World;)V");
        check(MetadataPatchVerifier.containsCall(load, "gc112$getEntityCreator"), "display path uses lazy creator");
    }

    static Map<String, String> mappings(String... pairs) {
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) result.put(pairs[i], pairs[i + 1]);
        return result;
    }
    static Class<?> load(String name, byte[] bytes, final Map<String, String> mapping) {
        byte[] data = StartupPatchVerifier.remap(bytes, new Remapper() {
            @Override public String map(String value) { return mapping.containsKey(value) ? mapping.get(value) : value; }
        });
        return new MetadataPatchVerifier.Loader().define(name, data);
    }
    static void check(boolean value, String message) { assertions++; if (!value) throw new AssertionError(message); }

    public enum Algorithm { VANILLA, JAVA, LIBGDX, RANDOM, RIVENS_FULL, RIVENS_HALF, RIVENS, TAYLORS }
    public static final class MathConfig { public Algorithm algorithm; }
    public static final class MathHelper {
        public static MathConfig config = new MathConfig();
        public static final Logger LOG = (Logger) Proxy.newProxyInstance(Logger.class.getClassLoader(), new Class<?>[] {Logger.class}, (proxy, method, args) -> {
            if (method.getName().equals("error")) errors++;
            if (method.getName().equals("info")) infos++;
            return method.getReturnType() == boolean.class ? false : null;
        });
        public static MathConfig getConfig() { return config; }
    }
    public static final class VillageLog { public static void error(Object message) { errors++; } }
    public static final class Recipe { public String name; }
    static final Map<String, byte[]> recipeInputs = new LinkedHashMap<>();
    static int recipeReads;
    public static final class RecipeHost {}
    public static final class RecipeConfig {
        public static File recipeDirectory = new File("unused");
        public static final Gson GSON = new GsonBuilder().registerTypeAdapter(Recipe.class, (JsonDeserializer<Recipe>) (json, target, context) -> {
            recipeReads++; JsonObject value = json.getAsJsonObject();
            if ((value.has("disabled") && value.get("disabled").getAsBoolean()) || value.has("reject")) return null;
            Recipe result = new Recipe(); result.name = value.get("name").getAsString(); return result;
        }).create();
    }
    public static final class RecipeResources {
        public RecipeResources(Class<?> type, File directory, String prefix) {}
        public Map<String, InputStream> getResources() {
            Map<String, InputStream> result = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> entry : recipeInputs.entrySet()) result.put(entry.getKey(), new ByteArrayInputStream(entry.getValue()));
            return result;
        }
    }
    public static final class RecipeLog {
        public static void error(String message, Object... args) { errors++; }
        public static void info(String message, Object... args) {}
    }
    public static class PageBase { public static int builds; public void build(Object entry, int page) { builds++; } }
    public static final class PreviewCreator {}
    public static final class EntityFactory {
        static boolean ready; static int calls;
        public static PreviewCreator loadEntity(String id) {
            if (!ready) throw new IllegalStateException("registry not initialized");
            calls++; return new PreviewCreator();
        }
    }
}
