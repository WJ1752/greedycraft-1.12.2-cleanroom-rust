import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.oredict.OreIngredient;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceMethodVisitor;
import slimeknights.mantle.util.RecipeMatch;
import slimeknights.mantle.util.RecipeMatchRegistry;
import slimeknights.tconstruct.common.config.Config;
import slimeknights.tconstruct.library.TinkerRegistry;
import slimeknights.tconstruct.library.smeltery.MeltingRecipe;

/** Runs the two actual registration method bodies without loading Minecraft. */
public final class MeltingDifferentialTest implements Opcodes {
    private static final String SMELTERY = "slimeknights/tconstruct/smeltery/TinkerSmeltery";
    private static final String INDEX = "slimeknights/tconstruct/smeltery/OredictMeltingIndex";
    private static final String REGISTRY = "slimeknights/mantle/util/RecipeMatchRegistry";
    private static final String TINKER = "slimeknights/tconstruct/library/TinkerRegistry";
    private static final String MAIN = "registerRecipeOredictMelting";
    private static final int WILDCARD = OreDictionary.WILDCARD_VALUE;
    private static int checks;
    private static Loader previousLoader;

    private MeltingDifferentialTest() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2 && args.length != 3)
            throw new IllegalArgumentException("Expected original.jar candidate.jar [previous-index.jar]");
        Map<String, byte[]> original = readJar(args[0]);
        Map<String, byte[]> patched = readJar(args[1]);
        Map<String, byte[]> previous = args.length == 3 ? readJar(args[2]) : original;
        verifyPreservedEntries(previous, patched);
        ClassNode oldType = readClass(required(original, SMELTERY + ".class"));
        ClassNode newType = readClass(required(patched, SMELTERY + ".class"));
        verifyPatchShape(oldType, newType);
        byte[] oldIsolated = isolate(oldType);
        byte[] newIsolated = isolate(newType);
        Map<String, byte[]> helperClasses = new LinkedHashMap<String, byte[]>();
        for (Map.Entry<String, byte[]> entry : patched.entrySet()) {
            if (entry.getKey().equals(INDEX + ".class") || entry.getKey().startsWith(INDEX + "$")) {
                check(new ClassReader(entry.getValue()).readUnsignedShort(6) == 52,
                        "runtime helper must target Java 8: " + entry.getKey());
                helperClasses.put(entry.getKey().replace('/', '.').replace(".class", ""), entry.getValue());
            }
        }
        check(!helperClasses.isEmpty(), "candidate JAR contains the real compiled index");
        Loader oldLoader = new Loader(oldIsolated, Collections.<String, byte[]>emptyMap());
        Loader newLoader = new Loader(newIsolated, helperClasses);
        if (args.length == 3 && previous.containsKey(INDEX + ".class")) {
            Map<String, byte[]> previousHelpers = new LinkedHashMap<String, byte[]>();
            for (Map.Entry<String, byte[]> entry : previous.entrySet())
                if (entry.getKey().startsWith(INDEX) && entry.getKey().endsWith(".class"))
                    previousHelpers.put(entry.getKey().replace('/', '.').replace(".class", ""), entry.getValue());
            previousLoader = new Loader(isolate(readClass(required(previous, SMELTERY + ".class"))), previousHelpers);
        }
        Helper helper = new Helper(newLoader);
        directMatcherCases(helper);
        metadataMatcherCases(helper);
        differential("edge-semantics", oldLoader, newLoader, new Setup() {
            @Override public void populate(World world) { edgeCases(world); }
        });
        differential("dynamic-registration-and-ore-edits", oldLoader, newLoader, new Setup() {
            @Override public void populate(World world) { dynamicCases(world); }
        });
        differential("lifecycle-restoration-after-registration-error", oldLoader, newLoader, new Setup() {
            @Override public void populate(World world) { lifecycleFailureCase(world); }
        });
        differential("metadata-wildcards-and-order", oldLoader, newLoader, new Setup() {
            @Override public void populate(World world) { metadataCases(world); }
        });
        Result[] large = differential("large-4800-crafting-4096-melting-2400-ore-groups",
                oldLoader, newLoader, new Setup() {
                    @Override public void populate(World world) { largeCase(world); }
                });
        double ratio = (double) large[0].nanos / Math.max(1L, large[1].nanos);
        System.out.printf(java.util.Locale.ROOT,
                "SPEED original=%.3fms indexed=%.3fms speedup=%.2fx target=10x (%s)%n",
                large[0].nanos / 1e6, large[1].nanos / 1e6, ratio, ratio >= 10 ? "met" : "diagnostic timing");
        Result[] metadata = differential("shared-item-3072-metadata-oredict-and-output",
                oldLoader, newLoader, new Setup() {
                    @Override public void populate(World world) { metadataLargeCase(world); }
                });
        check(metadata[1].predicateCalls <= 3072L * 4,
                "metadata candidates stay linear instead of scanning the shared Item bucket");
        check(metadata[0].predicateCalls > metadata[1].predicateCalls * 100,
                "metadata stress exercises the quadratic original path");
        System.out.printf(java.util.Locale.ROOT,
                "METADATA original=%.3fms indexed=%.3fms checks=%d/%d%n",
                metadata[0].nanos / 1e6, metadata[1].nanos / 1e6,
                metadata[0].predicateCalls, metadata[1].predicateCalls);
        System.out.println("PASS actual-bytecode differential: " + checks + " checks; no Minecraft launch");
    }

    private static Map<String, byte[]> readJar(String path) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        try (JarFile jar = new JarFile(path)) {
            java.util.Enumeration<JarEntry> enumeration = jar.entries();
            while (enumeration.hasMoreElements()) {
                JarEntry entry = enumeration.nextElement();
                if (!entry.isDirectory()) try (InputStream input = jar.getInputStream(entry)) {
                    entries.put(entry.getName(), read(input));
                }
            }
        }
        return entries;
    }

    private static byte[] read(InputStream input) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int count; (count = input.read(buffer)) != -1;) bytes.write(buffer, 0, count);
        return bytes.toByteArray();
    }

    private static byte[] required(Map<String, byte[]> entries, String name) {
        byte[] bytes = entries.get(name);
        check(bytes != null, "missing JAR entry " + name);
        return bytes;
    }

    private static void verifyPreservedEntries(Map<String, byte[]> original, Map<String, byte[]> patched)
            throws Exception {
        int unchanged = 0;
        for (Map.Entry<String, byte[]> entry : original.entrySet()) {
            if (entry.getKey().equals(SMELTERY + ".class") || entry.getKey().startsWith(INDEX)) continue;
            check(Arrays.equals(entry.getValue(), patched.get(entry.getKey())),
                    "existing entry must be preserved: " + entry.getKey());
            unchanged++;
        }
        for (Class<?> type : new Class<?>[] { RecipeMatch.class, RecipeMatchRegistry.class, MeltingRecipe.class }) {
            String resource = type.getName().replace('.', '/') + ".class";
            if (original.containsKey(resource)) try (InputStream input = type.getClassLoader().getResourceAsStream(resource)) {
                check(input != null && Arrays.equals(read(input), original.get(resource)),
                        "test must use real unmodified mod class " + resource);
            }
        }
        try (InputStream input = MeltingRecipe.class.getClassLoader().getResourceAsStream(
                "slimeknights/mantle/util/SingleStackCombination.class")) {
            check(input != null && Arrays.equals(read(input),
                    original.get("slimeknights/mantle/util/SingleStackCombination.class")),
                    "test uses the actual existing SingleStackCombination patch");
        }
        System.out.println("PASS preserved existing JAR entries=" + unchanged + "; actual Mantle/MeltingRecipe/SingleStackCombination");
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode type = new ClassNode();
        new ClassReader(bytes).accept(type, 0);
        return type;
    }

    private static MethodNode method(ClassNode type, String name) {
        for (MethodNode candidate : type.methods) if (candidate.name.equals(name)) return candidate;
        throw new AssertionError("Missing actual method " + name);
    }

    private static MethodNode copy(MethodNode source) {
        MethodNode target = new MethodNode(source.access, source.name, source.desc, source.signature,
                source.exceptions.toArray(new String[source.exceptions.size()]));
        source.accept(target);
        return target;
    }

    private static AbstractInsnNode previous(AbstractInsnNode node) {
        do { node = node.getPrevious(); } while (node != null && node.getOpcode() < 0);
        return node;
    }

    private static void removeLoad(MethodNode method, AbstractInsnNode before, int slot) {
        AbstractInsnNode load = previous(before);
        check(load instanceof VarInsnNode && load.getOpcode() == ALOAD && ((VarInsnNode) load).var == slot,
                "expected helper argument ALOAD " + slot);
        method.instructions.remove(load);
    }

    private static void verifyPatchShape(ClassNode original, ClassNode patched) {
        MethodNode reverse = copy(method(patched, MAIN));
        removeLifecycleHandler(reverse, method(original, MAIN));
        int allocation = 0, constructor = 0, lookup = 0, ores = 0, refresh = 0, begin = 0, close = 0;
        for (AbstractInsnNode instruction : reverse.instructions.toArray()) {
            if (instruction instanceof TypeInsnNode) {
                TypeInsnNode type = (TypeInsnNode) instruction;
                if (type.getOpcode() == NEW && type.desc.equals(INDEX)) { type.desc = REGISTRY; allocation++; }
            } else if (instruction instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (!call.owner.equals(INDEX)) continue;
                if (call.name.equals("<init>")) {
                    call.owner = REGISTRY; constructor++;
                } else if (call.name.equals("getMelting")) {
                    removeLoad(reverse, call, 2);
                    call.owner = TINKER;
                    call.desc = "(Lnet/minecraft/item/ItemStack;)Lslimeknights/tconstruct/library/smeltery/MeltingRecipe;";
                    lookup++;
                } else if (call.name.equals("oreFluids")) {
                    removeLoad(reverse, call, 9);
                    removeLoad(reverse, call, 2);
                    reverse.instructions.remove(call); ores++;
                } else if (call.name.equals("afterRegistration")) {
                    removeLoad(reverse, call, 2);
                    reverse.instructions.remove(call); refresh++;
                } else if (call.name.equals("begin")) {
                    check(call.desc.equals("(L" + REGISTRY + ";)V"), "begin descriptor");
                    removeLoad(reverse, call, 2);
                    AbstractInsnNode store = previous(call);
                    check(store instanceof VarInsnNode && store.getOpcode() == ASTORE
                            && ((VarInsnNode) store).var == 2, "begin immediately follows original ASTORE 2");
                    reverse.instructions.remove(call); begin++;
                } else if (call.name.equals("close")) {
                    check(call.desc.equals("(L" + REGISTRY + ";)V"), "close descriptor");
                    check(next(call).getOpcode() == RETURN, "normal close immediately precedes original RETURN");
                    removeLoad(reverse, call, 2);
                    reverse.instructions.remove(call); close++;
                } else throw new AssertionError("Unexpected main-method helper call: " + call.name);
            }
        }
        check(allocation == 1 && constructor == 1 && lookup == 1 && ores == 1 && refresh == 1,
                "exactly the five documented instruction edits");
        check(begin == 1 && close == 1, "one lifecycle begin and one normal close");
        check(trace(method(original, MAIN)).equals(trace(reverse)),
                "all other main-method control flow/instructions must match the original");
        for (String name : new String[] { "ingredientMatches", "lambda$registerRecipeOredictMelting$0", "gc112$pumpWindow" }) {
            check(trace(method(original, name)).equals(trace(method(patched, name))),
                    "actual helper bytecode unchanged: " + name);
        }
        System.out.println("PASS bytecode: lifecycle finally validated; original control flow/lambda/ingredientMatches/pump preserved");
    }

    private static AbstractInsnNode next(AbstractInsnNode node) {
        do { node = node.getNext(); } while (node != null && node.getOpcode() < 0);
        return node;
    }

    private static void removeLifecycleHandler(MethodNode patched, MethodNode original) {
        check(patched.tryCatchBlocks.size() == original.tryCatchBlocks.size() + 1,
                "exactly one added lifecycle catch-all");
        TryCatchBlockNode added = null;
        for (TryCatchBlockNode block : patched.tryCatchBlocks) if (block.type == null) {
            check(added == null, "only one lifecycle catch-all"); added = block;
        }
        check(added != null, "lifecycle cleanup catches Throwable");
        check(patched.instructions.indexOf(added.start) < patched.instructions.indexOf(added.end),
                "lifecycle protected range is nonempty");
        List<AbstractInsnNode> body = new ArrayList<AbstractInsnNode>();
        AbstractInsnNode end = added.handler;
        for (; end != null; end = end.getNext()) {
            if (end.getOpcode() >= 0) body.add(end);
            if (end.getOpcode() == ATHROW) break;
        }
        check(end != null, "lifecycle handler rethrows");
        check(body.size() == 3 || body.size() == 5, "cleanup only closes and rethrows original Throwable");
        int offset = body.size() == 5 ? 1 : 0;
        if (offset == 1) {
            check(body.get(0) instanceof VarInsnNode && body.get(0).getOpcode() == ASTORE,
                    "cleanup saves Throwable");
            check(body.get(3) instanceof VarInsnNode && body.get(3).getOpcode() == ALOAD
                    && ((VarInsnNode) body.get(0)).var == ((VarInsnNode) body.get(3)).var,
                    "cleanup rethrows the same Throwable local");
        }
        check(body.get(offset) instanceof VarInsnNode && body.get(offset).getOpcode() == ALOAD
                && ((VarInsnNode) body.get(offset)).var == 2, "cleanup closes registry local 2");
        check(body.get(offset + 1) instanceof MethodInsnNode, "cleanup helper call");
        MethodInsnNode close = (MethodInsnNode) body.get(offset + 1);
        check(close.getOpcode() == INVOKESTATIC && close.owner.equals(INDEX) && close.name.equals("close")
                && close.desc.equals("(L" + REGISTRY + ";)V"), "cleanup invokes exact lifecycle close");
        patched.tryCatchBlocks.remove(added);
        AbstractInsnNode after = end.getNext();
        for (AbstractInsnNode node = added.handler; node != after;) {
            AbstractInsnNode following = node.getNext(); patched.instructions.remove(node); node = following;
        }
    }

    private static String trace(MethodNode original) {
        MethodNode target = copy(original);
        Set<LabelNode> referenced = Collections.newSetFromMap(new IdentityHashMap<LabelNode, Boolean>());
        for (AbstractInsnNode node : target.instructions) {
            if (node instanceof JumpInsnNode) referenced.add(((JumpInsnNode) node).label);
            if (node instanceof TableSwitchInsnNode) {
                referenced.add(((TableSwitchInsnNode) node).dflt);
                referenced.addAll(((TableSwitchInsnNode) node).labels);
            }
            if (node instanceof LookupSwitchInsnNode) {
                referenced.add(((LookupSwitchInsnNode) node).dflt);
                referenced.addAll(((LookupSwitchInsnNode) node).labels);
            }
        }
        for (TryCatchBlockNode block : target.tryCatchBlocks) {
            referenced.add(block.start); referenced.add(block.end); referenced.add(block.handler);
        }
        for (AbstractInsnNode node : target.instructions.toArray()) {
            if (node instanceof FrameNode || node instanceof LineNumberNode
                    || (node instanceof LabelNode && !referenced.contains(node))) target.instructions.remove(node);
        }
        target.localVariables = null; target.maxStack = 0; target.maxLocals = 0;
        Textifier textifier = new Textifier();
        target.accept(new TraceMethodVisitor(textifier));
        StringWriter output = new StringWriter();
        textifier.print(new PrintWriter(output));
        return output.toString();
    }

    private static byte[] isolate(ClassNode source) throws Exception {
        ClassNode target = new ClassNode();
        target.version = source.version; target.access = ACC_PUBLIC | ACC_SUPER;
        target.name = source.name; target.superName = "java/lang/Object";
        Set<String> fields = new LinkedHashSet<String>();
        for (String name : new String[] { MAIN, "ingredientMatches", "lambda$registerRecipeOredictMelting$0" }) {
            MethodNode method = copy(method(source, name));
            target.methods.add(method);
            for (AbstractInsnNode instruction : method.instructions) if (instruction instanceof FieldInsnNode) {
                FieldInsnNode field = (FieldInsnNode) instruction;
                if (field.owner.equals(source.name)) fields.add(field.name);
            }
        }
        for (FieldNode field : source.fields) if (fields.contains(field.name)) {
            target.fields.add(new FieldNode(field.access & ~ACC_FINAL, field.name, field.desc, field.signature, null));
        }
        MethodNode loaded = new MethodNode(ACC_PUBLIC | ACC_STATIC, "isSmelteryLoaded", "()Z", null, null);
        loaded.visitInsn(ICONST_1); loaded.visitInsn(IRETURN); loaded.visitMaxs(1, 0);
        target.methods.add(loaded);
        MethodNode pump = new MethodNode(ACC_PRIVATE | ACC_STATIC, "gc112$pumpWindow", "()V", null, null);
        pump.visitInsn(RETURN); pump.visitMaxs(0, 0); target.methods.add(pump);
        for (MethodNode method : target.methods) new Analyzer<>(new BasicVerifier()).analyze(target.name, method);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        target.accept(writer);
        return writer.toByteArray();
    }

    private static final class Loader extends ClassLoader {
        private final Map<String, byte[]> definitions;
        Loader(byte[] smeltery, Map<String, byte[]> helpers) {
            super(MeltingDifferentialTest.class.getClassLoader());
            definitions = new LinkedHashMap<String, byte[]>(helpers);
            definitions.put(SMELTERY.replace('/', '.'), smeltery);
        }
        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            byte[] bytes = definitions.get(name);
            if (bytes == null) return super.loadClass(name, resolve);
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) loaded = defineClass(name, bytes, 0, bytes.length);
            if (resolve) resolveClass(loaded);
            return loaded;
        }
    }

    private static final class Helper {
        final Class<?> type;
        final Method getMelting, afterRegistration;
        Helper(Loader loader) throws Exception {
            type = loader.loadClass(INDEX.replace('/', '.'));
            getMelting = type.getMethod("getMelting", ItemStack.class, RecipeMatchRegistry.class);
            afterRegistration = type.getMethod("afterRegistration", RecipeMatchRegistry.class);
        }
        RecipeMatchRegistry registry() throws Exception { return (RecipeMatchRegistry) type.getConstructor().newInstance(); }
        MeltingRecipe melting(ItemStack stack, RecipeMatchRegistry registry) throws Exception {
            return (MeltingRecipe) getMelting.invoke(null, stack, registry);
        }
        void refresh(RecipeMatchRegistry registry) throws Exception { afterRegistration.invoke(null, registry); }
    }

    private interface Setup { void populate(World world); }

    private static final class World {
        final Map<Fluid, Set<Pair<String, Integer>>> fluids = new LinkedHashMap<Fluid, Set<Pair<String, Integer>>>();
        final List<ItemStack> blacklist = new ArrayList<ItemStack>();
        final Map<MeltingRecipe, String> names = new IdentityHashMap<MeltingRecipe, String>();
        final Map<String, String> expected = new LinkedHashMap<String, String>();
        final Set<String> forbidden = new LinkedHashSet<String>();
        final List<OpaqueMatch> opaque = new ArrayList<OpaqueMatch>();
        List<MeltingRecipe> registryAtEntry;
        boolean trackingExpected;
        Throwable expectedFailure;
        final Fluid iron = new Fluid("fixture_iron");
        final Fluid copper = new Fluid("fixture_copper");
        World() { reset(); }
        Item item(String name) {
            Item item = new Item("fixture:" + name); ForgeRegistries.add(item); return item;
        }
        void ore(Fluid fluid, String name, int amount, ItemStack... inputs) {
            for (ItemStack stack : inputs) OreDictionary.registerOre(name, stack);
            Set<Pair<String, Integer>> groups = fluids.get(fluid);
            if (groups == null) { groups = new LinkedHashSet<Pair<String, Integer>>(); fluids.put(fluid, groups); }
            groups.add(Pair.of(name, amount));
        }
        void recipe(ItemStack output, Ingredient... ingredients) {
            CraftingManager.field_193380_a.values.add(new Recipe(output, ingredients));
        }
        Item output(String name, int count, Ingredient... ingredients) {
            Item output = item(name); recipe(stack(output, 0, count), ingredients); return output;
        }
        void expect(Item output, Fluid fluid, int amount) { expected.put(output.toString(), fluid.getName() + ":" + amount); }
        void forbid(Item output) { forbidden.add(output.toString()); }
        void checkTracking() {
            check((TinkerRegistry.meltingRegistry != registryAtEntry) == trackingExpected,
                    "tracked registry installed only for patched registration invocation");
        }
        MeltingRecipe seed(String name, RecipeMatch match, Fluid fluid) {
            MeltingRecipe recipe = new MeltingRecipe(match, fluid);
            seed(name, recipe); return recipe;
        }
        void seed(String name, MeltingRecipe recipe) { names.put(recipe, name); TinkerRegistry.meltingRegistry.add(recipe); }
        String describe(MeltingRecipe recipe) {
            String label = names.get(recipe);
            if (label == null) label = recipe.input.getClass().getName() + "[" + recipe.input.amountNeeded
                    + "," + recipe.input.amountMatched + "]" + recipe.input.getInputs();
            return label + "=>" + recipe.getResult() + "@" + recipe.getTemperature();
        }
    }

    private static final class Recipe implements IRecipe {
        final ItemStack output;
        final NonNullList<Ingredient> ingredients = NonNullList.func_191196_a();
        Recipe(ItemStack output, Ingredient... ingredients) {
            this.output = output; this.ingredients.addAll(Arrays.asList(ingredients));
        }
        @Override public ItemStack func_77571_b() { return output; }
        @Override public NonNullList<Ingredient> func_192400_c() { return ingredients; }
    }

    private static final class Result {
        final List<String> attempts = new ArrayList<String>();
        final List<String> accepted = new ArrayList<String>();
        final List<String> inputs = new ArrayList<String>();
        long nanos;
        long predicateCalls;
    }

    private static void reset() {
        TinkerRegistry.reset(); OreDictionary.reset(); ForgeRegistries.reset();
        CraftingManager.field_193380_a.values.clear(); Config.oredictMeltingIgnore = new String[0];
    }

    private static Result[] differential(String name, Loader original, Loader patched, Setup setup) throws Exception {
        Result first = run(original, setup);
        Result second = run(patched, setup);
        check(first.attempts.equals(second.attempts), name + " registration calls/order/items/fluids/amounts differ\n"
                + difference(first.attempts, second.attempts));
        check(first.accepted.equals(second.accepted), name + " final registry differs\n"
                + difference(first.accepted, second.accepted));
        check(first.inputs.equals(second.inputs), name + " input/ore mutations differ");
        System.out.println("PASS " + name + " attempted=" + first.attempts.size() + " final=" + first.accepted.size());
        if (previousLoader != null) {
            Result previous = run(previousLoader, setup);
            check(first.attempts.equals(previous.attempts) && first.accepted.equals(previous.accepted)
                    && first.inputs.equals(previous.inputs), name + " previous index parity");
            System.out.printf(java.util.Locale.ROOT,
                    "PREVIOUS %s previous=%.3fms candidate=%.3fms predicate-checks=%d/%d%n",
                    name, previous.nanos / 1e6, second.nanos / 1e6, previous.predicateCalls, second.predicateCalls);
        }
        return new Result[] { first, second };
    }

    private static String difference(List<String> first, List<String> second) {
        for (int i = 0; i < Math.min(first.size(), second.size()); i++)
            if (!first.get(i).equals(second.get(i))) return "entry " + i + " original=" + first.get(i) + " indexed=" + second.get(i);
        return "sizes original=" + first.size() + " indexed=" + second.size();
    }

    private static Result run(Loader loader, Setup setup) throws Exception {
        World world = new World(); setup.populate(world);
        world.registryAtEntry = TinkerRegistry.meltingRegistry;
        world.trackingExpected = loader.definitions.containsKey(INDEX.replace('/', '.'));
        Class<?> type = loader.loadClass(SMELTERY.replace('/', '.'));
        set(type, "knownOreFluids", world.fluids); set(type, "meltingBlacklist", world.blacklist);
        set(type, "log", Proxy.newProxyInstance(Logger.class.getClassLoader(), new Class<?>[] { Logger.class },
                new InvocationHandler() {
                    @Override public Object invoke(Object proxy, Method method, Object[] arguments) {
                        if (method.getReturnType() == boolean.class) return false;
                        if (method.getName().equals("getName")) return "fixture";
                        return null;
                    }
                }));
        Result result = new Result();
        int listenersAtEntry = net.minecraftforge.common.MinecraftForge.EVENT_BUS.listenerCount();
        OreDictionary.itemMatchesCalls = 0;
        Ingredient.applyCalls = 0;
        ItemStack.equalCalls = 0;
        long start = System.nanoTime();
        Throwable failure = null;
        try { type.getMethod(MAIN).invoke(null); }
        catch (InvocationTargetException exception) {
            failure = exception.getCause();
        } finally {
            result.nanos = System.nanoTime() - start;
            result.predicateCalls = OreDictionary.itemMatchesCalls + Ingredient.applyCalls + ItemStack.equalCalls;
            check(TinkerRegistry.meltingRegistry == world.registryAtEntry,
                    "original registry list identity restored on normal or exceptional exit");
            check(net.minecraftforge.common.MinecraftForge.EVENT_BUS.listenerCount() == listenersAtEntry,
                    "temporary ore listener removed on normal or exceptional exit");
        }
        if (world.expectedFailure != null) check(failure == world.expectedFailure,
                "actual bytecode rethrows the identical registration failure");
        else if (failure != null) throw new AssertionError("Actual registration bytecode failed", failure);
        Map<String, String> attemptedOutputs = new LinkedHashMap<String, String>();
        for (MeltingRecipe recipe : TinkerRegistry.attempted) {
            result.attempts.add(world.describe(recipe));
            for (ItemStack input : recipe.input.getInputs())
                attemptedOutputs.put(input.func_77973_b().toString(), recipe.getResult().toString());
        }
        for (MeltingRecipe recipe : TinkerRegistry.meltingRegistry) result.accepted.add(world.describe(recipe));
        for (IRecipe recipe : CraftingManager.field_193380_a) result.inputs.add(recipe.func_77571_b().toString());
        for (String ore : OreDictionary.getOreNames()) result.inputs.add(ore + "=" + OreDictionary.getOres(ore));
        for (Map.Entry<String, String> expected : world.expected.entrySet())
            check(expected.getValue().equals(attemptedOutputs.get(expected.getKey())),
                    "scenario coverage: expected " + expected + " got " + attemptedOutputs.get(expected.getKey()));
        for (String forbidden : world.forbidden) check(!attemptedOutputs.containsKey(forbidden),
                "scenario coverage: output must be skipped: " + forbidden);
        for (OpaqueMatch match : world.opaque) check(match.inputCalls == 0, "opaque getInputs must never be called");
        return result;
    }

    private static void set(Class<?> type, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name); field.setAccessible(true); field.set(null, value);
    }

    private static ItemStack stack(Item item, int metadata, int count) { return new ItemStack(item, count, metadata); }
    private static ItemStack stack(Item item) { return new ItemStack(item); }
    private static Ingredient ingredient(ItemStack... inputs) { return new Ingredient(inputs); }
    private static ItemStack tagged(Item item, String value) {
        ItemStack stack = stack(item); NBTTagCompound tag = new NBTTagCompound();
        tag.func_74778_a("fixture", value); stack.func_77982_d(tag); return stack;
    }

    private static final class OpaqueMatch extends RecipeMatch {
        final Predicate<ItemStack> predicate;
        final List<ItemStack> display;
        final boolean throwing;
        int inputCalls;
        OpaqueMatch(int amount, Predicate<ItemStack> predicate, boolean throwing, ItemStack... display) {
            super(amount, 1); this.predicate = predicate; this.throwing = throwing; this.display = Arrays.asList(display);
        }
        @Override public List<ItemStack> getInputs() {
            inputCalls++; if (throwing) throw new IllegalStateException("display inputs unavailable"); return display;
        }
        @Override public Optional<Match> matches(NonNullList<ItemStack> stacks) {
            for (ItemStack stack : stacks) if (predicate.test(stack))
                return Optional.of(new Match(Collections.singletonList(stack.func_77946_l()), amountMatched));
            return Optional.empty();
        }
    }

    private static Predicate<ItemStack> accepts(final Item item) {
        return new Predicate<ItemStack>() {
            @Override public boolean test(ItemStack stack) { return !stack.func_190926_b() && stack.func_77973_b() == item; }
        };
    }

    private static final class SubtypeItem extends Item {
        private final ItemStack[] subtypes;
        SubtypeItem(String name, ItemStack... subtypes) { super("fixture:" + name); this.subtypes = subtypes; }
        @Override public void func_150895_a(CreativeTabs tab, NonNullList<ItemStack> result) {
            for (ItemStack stack : subtypes) result.add(stack.func_77946_l());
        }
    }

    private static void check(boolean condition, String message) {
        checks++; if (!condition) throw new AssertionError(message);
    }

    private static void directMatcherCases(Helper helper) throws Exception {
        World world = new World();
        final Item a = world.item("direct_a"), b = world.item("direct_b"), c = world.item("direct_c");
        final Item d = world.item("direct_d"), e = world.item("direct_e"), missing = world.item("direct_missing");
        OreDictionary.registerOre("directIgnored", stack(a, 2, 1));
        OpaqueMatch incomplete = new OpaqueMatch(11, accepts(c), false, stack(a));
        OpaqueMatch empty = new OpaqueMatch(13, accepts(d), false);
        OpaqueMatch throwing = new OpaqueMatch(17, accepts(e), true);
        List<RecipeMatch> matches = Arrays.asList(
                new RecipeMatch.Item(stack(a), 1, 3),
                new RecipeMatch.ItemCombination(7, tagged(b, "good")),
                incomplete, new RecipeMatch.Oredict("directIgnored", 1, 5), empty, throwing,
                new RecipeMatch.ItemCombination(19, ItemStack.field_190927_a, stack(a, 1, 1)));
        RecipeMatchRegistry linear = new RecipeMatchRegistry(), indexed = helper.registry();
        for (RecipeMatch match : matches) { linear.addRecipeMatch(match); indexed.addRecipeMatch(match); }
        ItemStack[] probes = { stack(a), stack(a, 1, 1), stack(a, 2, 1), stack(a, WILDCARD, 1),
                tagged(b, "good"), tagged(b, "bad"), stack(c), stack(d), stack(e), stack(missing), ItemStack.field_190927_a };
        for (ItemStack probe : probes) compareMatches(linear.matches(probe), indexed.matches(probe), "ignore " + probe);
        compareMatches(linear.matches(stack(a), tagged(b, "good")),
                indexed.matches(stack(a), tagged(b, "good")), "multi-slot registry delegates");
        linear.addRecipeMatch(new RecipeMatch.Item(stack(a), 1, 99));
        indexed.addRecipeMatch(new RecipeMatch.Item(stack(a), 1, 99));
        helper.refresh(indexed);
        for (ItemStack probe : probes) compareMatches(linear.matches(probe), indexed.matches(probe), "refreshed ignore " + probe);
        check(incomplete.inputCalls == 0 && empty.inputCalls == 0 && throwing.inputCalls == 0,
                "custom ignore matchers are never asked for display inputs");

        TinkerRegistry.reset();
        OreDictionary.registerOre("directMelting", stack(a));
        OpaqueMatch opaque = new OpaqueMatch(31, accepts(c), false, stack(a));
        OpaqueMatch opaqueThrow = new OpaqueMatch(37, accepts(e), true);
        MeltingRecipe subclass = new MeltingRecipe(RecipeMatch.of(stack(a), 41), world.copper) {
            @Override public boolean matches(ItemStack stack) { return stack.func_77973_b() == d; }
        };
        world.seed("tagged", RecipeMatch.ofNBT(tagged(b, "good"), 23), world.iron);
        world.seed("opaque-incomplete", opaque, world.copper);
        world.seed("oredict", new RecipeMatch.Oredict("directMelting", 1, 29), world.iron);
        world.seed("subclass", subclass);
        world.seed("opaque-throwing", opaqueThrow, world.iron);
        world.seed("opaque-empty", new OpaqueMatch(43, accepts(b), false), world.copper);
        world.seed("all-empty-combination", new RecipeMatch.ItemCombination(47, ItemStack.field_190927_a), world.iron);
        indexed = helper.registry();
        compareMelting(helper, indexed, probes, "initial ordered fallback");
        TinkerRegistry.event = new TinkerRegistry.RegistrationEvent() {
            @Override public boolean accept(MeltingRecipe recipe) { return false; }
        };
        TinkerRegistry.registerMelting(new MeltingRecipe(RecipeMatch.of(stack(missing), 53), world.iron));
        helper.refresh(indexed);
        compareMelting(helper, indexed, probes, "cancellation");
        final MeltingRecipe appended = new MeltingRecipe(RecipeMatch.of(stack(missing), 59), world.copper);
        TinkerRegistry.event = new TinkerRegistry.RegistrationEvent() {
            @Override public boolean accept(MeltingRecipe recipe) {
                TinkerRegistry.meltingRegistry.add(appended); return false;
            }
        };
        TinkerRegistry.registerMelting(new MeltingRecipe(RecipeMatch.of(stack(missing), 61), world.iron));
        helper.refresh(indexed);
        compareMelting(helper, indexed, probes, "event append on cancellation");
        OreDictionary.registerOre("directMelting", stack(missing));
        helper.refresh(indexed);
        compareMelting(helper, indexed, probes, "mutable Oredict input membership");
        TinkerRegistry.meltingRegistry.remove(0);
        Collections.swap(TinkerRegistry.meltingRegistry, 0, TinkerRegistry.meltingRegistry.size() - 1);
        helper.refresh(indexed);
        compareMelting(helper, indexed, probes, "removal and reordering");
        check(opaque.inputCalls == 0 && opaqueThrow.inputCalls == 0, "custom melting display inputs never accessed");
        System.out.println("PASS direct actual Mantle: metadata/NBT/priority/fallback/subclasses/cancellation/append/removal/reorder/Oredict edits");
    }

    private static void compareMatches(Optional<RecipeMatch.Match> first, Optional<RecipeMatch.Match> second, String label) {
        check(first.isPresent() == second.isPresent(), label + " presence");
        if (first.isPresent()) {
            check(first.get().amount == second.get().amount, label + " original PriorityQueue matching order");
            check(first.get().stacks.toString().equals(second.get().stacks.toString()), label + " matched stacks");
        }
    }

    private static void compareMelting(Helper helper, RecipeMatchRegistry registry, ItemStack[] probes, String label)
            throws Exception {
        for (ItemStack probe : probes) check(TinkerRegistry.getMelting(probe) == helper.melting(probe, registry),
                label + " must return identical first recipe for " + probe);
    }

    private static void metadataMatcherCases(Helper helper) throws Exception {
        World world = new World();
        Item item = world.item("metadata_match"), other = world.item("metadata_other");
        ItemStack oreEntry = stack(item, 7, 1);
        OreDictionary.getOres("metadataDirectOre").add(oreEntry);
        List<RecipeMatch> recipes = Arrays.asList(
                new RecipeMatch.Item(stack(item, 3, 1), 1, 11),
                new RecipeMatch.ItemCombination(13, stack(item, WILDCARD, 1)),
                new RecipeMatch.ItemCombination(17, tagged(item, "good")),
                new RecipeMatch.Oredict("metadataDirectOre", 1, 19),
                new RecipeMatch.ItemCombination(23, stack(other, 2, 1)));
        RecipeMatchRegistry linear = new RecipeMatchRegistry(), indexed = helper.registry();
        for (RecipeMatch match : recipes) {
            linear.addRecipeMatch(match); indexed.addRecipeMatch(match);
            world.seed("metadata-direct-" + match.amountMatched, match, world.iron);
        }
        List<ItemStack> probes = new ArrayList<ItemStack>();
        for (int metadata : new int[] { -1, 0, 1, 2, 3, 7, 8, WILDCARD })
            for (int count : new int[] { 0, 1, 17 }) probes.add(stack(item, metadata, count));
        probes.add(tagged(item, "good")); probes.add(tagged(item, "bad"));
        probes.add(stack(other, 2, 1)); probes.add(ItemStack.field_190927_a);
        ItemStack[] array = probes.toArray(new ItemStack[probes.size()]);
        for (ItemStack probe : probes)
            compareMatches(linear.matches(probe), indexed.matches(probe), "exact metadata ignore " + probe);
        compareMelting(helper, indexed, array, "exact metadata/combination literal wildcard");
        oreEntry.func_77964_b(8);
        helper.refresh(indexed);
        compareMelting(helper, indexed, array, "same-item Oredict metadata mutation");
        for (ItemStack probe : probes)
            compareMatches(linear.matches(probe), indexed.matches(probe), "changed metadata ignore " + probe);
        RecipeMatch wildcard = new RecipeMatch.Item(stack(item, WILDCARD, 1), 1, 29);
        linear.addRecipeMatch(wildcard); indexed.addRecipeMatch(wildcard);
        world.seed("metadata-target-wildcard", wildcard, world.copper);
        helper.refresh(indexed);
        compareMelting(helper, indexed, array, "ordered target wildcard merged with exact metadata");
        for (ItemStack probe : probes)
            compareMatches(linear.matches(probe), indexed.matches(probe), "target wildcard ignore " + probe);
        System.out.println("PASS metadata matchers: target/query wildcards, literal combination 32767, NBT, counts, same-item edits");
    }

    private static void edgeCases(final World world) {
        final Item iron = world.item("iron"), copper = world.item("copper");
        final Item unknown = world.item("unknown"), shared = world.item("shared");
        world.ore(world.iron, "edgeIron", 144, stack(iron));
        world.ore(world.iron, "edgeIronMeta", 288, stack(iron, 1, 1));
        world.ore(world.iron, "edgeSharedFirst", 17, stack(shared));
        world.ore(world.iron, "edgeEmpty", 999);
        world.ore(world.copper, "edgeCopper", 72, stack(copper));
        world.ore(world.copper, "edgeSharedSecond", 43, stack(shared));
        Item output = world.output("basic", 1, ingredient(stack(iron))); world.expect(output, world.iron, 144);
        output = world.output("metadata", 1, ingredient(stack(iron, 1, 1))); world.expect(output, world.iron, 288);
        output = world.output("count_division", 2, ingredient(stack(iron)), ingredient(stack(iron)), ingredient(stack(iron)));
        world.expect(output, world.iron, 216);
        output = world.output("integer_rounding", 5, ingredient(stack(iron))); world.expect(output, world.iron, 28);
        output = world.output("empty_slots", 1, Ingredient.field_193370_a, ingredient(stack(iron)), Ingredient.field_193370_a);
        world.expect(output, world.iron, 144);
        output = world.output("first_fluid_wins", 1, ingredient(stack(shared))); world.expect(output, world.iron, 17);
        world.forbid(world.output("fluid_conflict", 1, ingredient(stack(iron)), ingredient(stack(copper))));
        world.forbid(world.output("unmatched_slot", 1, ingredient(stack(iron)), ingredient(stack(unknown))));
        world.forbid(world.output("all_empty", 1, Ingredient.field_193370_a));
        world.recipe(ItemStack.field_190927_a, ingredient(stack(iron)));
        world.recipe(stack(world.item("zero_count_output"), 0, 0), ingredient(stack(iron)));

        final Item black = world.item("black"), blackMeta = world.item("black_meta");
        world.blacklist.add(stack(black, WILDCARD, 1)); world.blacklist.add(stack(blackMeta, 1, 1));
        world.recipe(stack(black), ingredient(stack(iron))); world.forbid(black);
        world.recipe(stack(blackMeta, 1, 1), ingredient(stack(iron)));
        world.recipe(stack(blackMeta, 0, 1), ingredient(stack(iron))); world.expect(blackMeta, world.iron, 144);
        Item ignore = world.item("ignored"), oreIgnore = world.item("ore_ignored");
        world.ore(world.iron, "ignoredOre", 61, stack(oreIgnore));
        Config.oredictMeltingIgnore = new String[] { "", "# comment", "fixture:ignored:2", "ignoredOre",
                "fixture:unknown_item", "fixture:ignored:-1", "fixture:ignored:bad" };
        world.forbid(world.output("ignored_metadata", 1, ingredient(stack(ignore, 2, 1))));
        world.forbid(world.output("ignored_ore_only", 1, new OreIngredient("ignoredOre")));
        output = world.output("ignored_slot_omitted", 1, ingredient(stack(ignore, 2, 1)), ingredient(stack(iron)));
        world.expect(output, world.iron, 144);

        final Item extra = world.item("custom_display");
        output = world.output("custom_ingredient_beyond_display", 1, new Ingredient(stack(extra)) {
            @Override public boolean apply(ItemStack stack) { return stack.func_77973_b() == copper; }
        }); world.expect(output, world.copper, 72);
        world.forbid(world.output("custom_empty_display_skipped", 1, new Ingredient() {
            @Override public boolean apply(ItemStack stack) { return true; }
        }));
        world.ore(world.copper, "edgeCopperNBT", 90, tagged(copper, "good"));
        output = world.output("custom_ingredient_nbt", 1, new Ingredient(tagged(copper, "good")) {
            @Override public boolean apply(ItemStack stack) { return ItemStack.func_77970_a(stack, tagged(copper, "good")); }
        }); world.expect(output, world.copper, 90);

        Item display = world.item("foreign_display");
        Item raw = new SubtypeItem("raw_exact", stack(display)); ForgeRegistries.add(raw);
        world.ore(world.iron, "rawExactKnown", 55, stack(raw));
        output = world.output("exact_ingredient_cross_item_wildcard_display", 1, ingredient(stack(raw, WILDCARD, 1)));
        world.expect(output, world.iron, 55);
        Item oreRaw = new SubtypeItem("raw_ore", stack(display)); ForgeRegistries.add(oreRaw);
        world.ore(world.iron, "rawOreKnown", 66, stack(oreRaw));
        OreDictionary.registerOre("rawOreIngredient", stack(oreRaw, WILDCARD, 1));
        output = world.output("ore_ingredient_cross_item_wildcard_display", 1, new OreIngredient("rawOreIngredient"));
        world.expect(output, world.iron, 66);
        Item emptyDisplay = new SubtypeItem("raw_empty"); ForgeRegistries.add(emptyDisplay);
        world.ore(world.iron, "rawEmptyKnown", 77, stack(emptyDisplay));
        world.forbid(world.output("exact_wildcard_empty_display_skipped", 1, ingredient(stack(emptyDisplay, WILDCARD, 1))));
        Item crossTarget = world.item("cross_target");
        Item wildOre = new SubtypeItem("wild_ore", stack(crossTarget, 3, 1)); ForgeRegistries.add(wildOre);
        world.ore(world.iron, "crossItemWildcardGroup", 33, stack(wildOre, WILDCARD, 1));
        output = world.output("wildcard_ore_group_cross_item_subtype", 1, ingredient(stack(crossTarget, 3, 1)));
        world.expect(output, world.iron, 33);

        final Item opaqueOutput = world.item("opaque_output"), incompleteOutput = world.item("incomplete_output");
        final Item throwingOutput = world.item("throwing_output"), subclassOutput = world.item("subclass_output");
        OpaqueMatch empty = new OpaqueMatch(12, accepts(opaqueOutput), false);
        OpaqueMatch incomplete = new OpaqueMatch(13, accepts(incompleteOutput), false, stack(iron));
        OpaqueMatch throwing = new OpaqueMatch(14, accepts(throwingOutput), true);
        world.opaque.addAll(Arrays.asList(empty, incomplete, throwing));
        world.seed("existing-empty-custom", empty, world.iron);
        world.seed("existing-incomplete-custom", incomplete, world.iron);
        world.seed("existing-throwing-custom", throwing, world.iron);
        world.seed("existing-subclass", new MeltingRecipe(RecipeMatch.of(stack(iron), 18), world.iron) {
            @Override public boolean matches(ItemStack stack) { return stack.func_77973_b() == subclassOutput; }
        });
        for (Item existing : new Item[] { opaqueOutput, incompleteOutput, throwingOutput, subclassOutput }) {
            world.recipe(stack(existing), ingredient(stack(iron))); world.forbid(existing);
        }
        Item taggedOutput = world.item("tagged_existing_output");
        world.seed("existing-NBT", RecipeMatch.ofNBT(tagged(taggedOutput, "good"), 23), world.iron);
        world.recipe(tagged(taggedOutput, "good"), ingredient(stack(iron)));
        world.recipe(tagged(taggedOutput, "bad"), ingredient(stack(iron))); world.expect(taggedOutput, world.iron, 144);
        final Item duplicate = world.item("duplicate_output");
        world.recipe(stack(duplicate), ingredient(stack(iron)));
        world.recipe(stack(duplicate), ingredient(stack(copper))); world.expect(duplicate, world.iron, 144);
    }

    private static void dynamicCases(final World world) {
        final Item source = world.item("event_source"), added = world.item("event_ore_added");
        final Item output = world.item("event_cancelled_then_accepted");
        final Item injectedOutput = world.item("event_injected_output"), removedOutput = world.item("event_removed_seed");
        final Item mapAdded = world.item("event_map_added_source"), oreMutable = world.item("event_mutable_match");
        world.ore(world.iron, "eventOre", 144, stack(source));
        world.ore(world.iron, "eventMutableKnown", 71, stack(oreMutable));
        OreDictionary.registerOre("eventMutableMatch", stack(source));
        final MeltingRecipe removed = world.seed("removed-during-event", RecipeMatch.of(stack(removedOutput), 7), world.copper);
        world.seed("mutable-oredict-seed", new RecipeMatch.Oredict("eventMutableMatch", 1, 19), world.iron);
        world.recipe(stack(output), ingredient(stack(source)));
        world.recipe(stack(output), ingredient(stack(source)));
        world.recipe(stack(output), ingredient(stack(source)));
        world.recipe(stack(injectedOutput), ingredient(stack(source))); world.forbid(injectedOutput);
        world.recipe(stack(removedOutput), ingredient(stack(source))); world.expect(removedOutput, world.iron, 144);
        Item addedResult = world.output("event_new_ore_result", 1, ingredient(stack(added)));
        world.expect(addedResult, world.iron, 144);
        Item mapResult = world.output("event_new_map_result", 1, ingredient(stack(mapAdded)));
        world.expect(mapResult, world.copper, 83);
        world.recipe(stack(oreMutable), ingredient(stack(source))); world.forbid(oreMutable);
        final Item ignored = world.item("event_ignore_added");
        OreDictionary.getOres("eventIgnored"); Config.oredictMeltingIgnore = new String[] { "eventIgnored" };
        world.forbid(world.output("event_refreshed_ignore", 1, ingredient(stack(ignored))));
        TinkerRegistry.event = new TinkerRegistry.RegistrationEvent() {
            int calls;
            @Override public boolean accept(MeltingRecipe recipe) {
                world.checkTracking();
                if (++calls == 1) {
                    TinkerRegistry.meltingRegistry.remove(removed);
                    world.seed("event-appended", RecipeMatch.of(stack(injectedOutput), 27), world.copper);
                    OreDictionary.registerOre("eventOre", stack(added));
                    OreDictionary.registerOre("eventMutableMatch", stack(oreMutable));
                    OreDictionary.registerOre("eventIgnored", stack(ignored));
                    world.ore(world.copper, "eventAddedMap", 83, stack(mapAdded));
                    return false;
                }
                return true;
            }
        };
        world.expect(output, world.iron, 144);
    }

    private static void lifecycleFailureCase(final World world) {
        Item source = world.item("lifecycle_source");
        world.ore(world.iron, "lifecycleOre", 144, stack(source));
        world.seed("lifecycle-seed", RecipeMatch.of(stack(world.item("lifecycle_seed")), 7), world.copper);
        Item accepted = world.output("lifecycle_accepted_before_error", 1, ingredient(stack(source)));
        Item failed = world.output("lifecycle_failed_registration", 1, ingredient(stack(source)));
        world.expect(accepted, world.iron, 144); world.expect(failed, world.iron, 144);
        world.forbid(world.output("lifecycle_unreached_after_error", 1, ingredient(stack(source))));
        world.expectedFailure = new AssertionError("fixture registration callback failed");
        TinkerRegistry.event = new TinkerRegistry.RegistrationEvent() {
            int calls;
            @Override public boolean accept(MeltingRecipe recipe) {
                world.checkTracking();
                if (++calls == 2) throw (Error) world.expectedFailure;
                return true;
            }
        };
    }

    private static void metadataCases(World world) {
        Item item = world.item("metadata_ore"), other = world.item("metadata_ore_other");
        world.ore(world.iron, "metadataFirstThree", 33, stack(item, 3, 1));
        world.ore(world.iron, "metadataFirstOne", 11, stack(item, 1, 1), stack(item, 1, 1));
        world.ore(world.iron, "metadataLaterOne", 99, stack(item, 1, 1));
        world.ore(world.iron, "metadataTwoItems", 55, stack(other, 9, 1), stack(item, 5, 1));
        world.ore(world.copper, "metadataCopperTwo", 22, stack(item, 2, 1));
        Item output = world.output("metadata_exact_one", 1, ingredient(stack(item, 1, 1)));
        world.expect(output, world.iron, 11);
        output = world.output("metadata_exact_two", 1, ingredient(stack(item, 2, 1)));
        world.expect(output, world.copper, 22);
        output = world.output("metadata_exact_three", 1, ingredient(stack(item, 3, 1)));
        world.expect(output, world.iron, 33);
        output = world.output("metadata_multiple_raw_items", 1,
                ingredient(stack(item, 5, 1), stack(other, 9, 1), stack(item, 5, 1)));
        world.expect(output, world.iron, 55);
        output = world.output("metadata_raw_wildcard", 1, ingredient(stack(item, WILDCARD, 1)));
        world.expect(output, world.iron, 33);
        OreDictionary.registerOre("metadataIngredientWildcard", stack(item, WILDCARD, 1));
        output = world.output("metadata_ore_raw_wildcard", 1, new OreIngredient("metadataIngredientWildcard"));
        world.expect(output, world.iron, 33);
        output = world.output("metadata_fluid_pair_order", 1, ingredient(stack(item, 2, 1), stack(item, 1, 1)));
        world.expect(output, world.iron, 11);
        world.forbid(world.output("metadata_absent", 1, ingredient(stack(item, 27, 1))));
    }

    private static void metadataLargeCase(World world) {
        Item ore = world.item("shared_large_ore"), output = world.item("shared_large_output");
        for (int i = 0; i < 3072; i++)
            world.ore(world.iron, "sharedLargeOre" + i, 72 + i % 11 * 8, stack(ore, i, 1));
        for (int i = 0; i < 3072; i++) {
            int metadata = (i * 137 + 31) % 3072;
            world.recipe(stack(output, i, 1), ingredient(stack(ore, metadata, 1)));
        }
    }

    private static void largeCase(World world) {
        final int groups = 2400;
        Item[] sources = new Item[groups];
        for (int i = 0; i < groups; i++) {
            sources[i] = world.item("large_ore_" + i);
            world.ore(world.iron, "largeOre" + i, 72 + i % 11 * 8, stack(sources[i], i % 4, 1));
        }
        for (int i = 0; i < 4096; i++) {
            Item item = world.item("large_initial_" + i);
            RecipeMatch match = i % 3 == 0 ? RecipeMatch.ofNBT(tagged(item, "tag" + i), 144)
                    : RecipeMatch.of(stack(item, i % 7, 1), 144);
            world.seed("large-seed-" + i, match, world.iron);
        }
        for (int i = 0; i < 4800; i++) {
            int group = (i * 137 + 31) % groups;
            Ingredient ingredient = i % 7 == 0 ? new OreIngredient("largeOre" + group)
                    : ingredient(stack(sources[group], group % 4, 1));
            int count = i % 4 + 1;
            Item output = world.output("large_output_" + i, count, ingredient, ingredient, Ingredient.field_193370_a);
            if (i == 0 || i == 4799) world.expect(output, world.iron, (72 + group % 11 * 8) * 2 / count);
        }
    }
}
