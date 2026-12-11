import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Additive patches over the currently installed v2 JAR, never a pristine upstream JAR. */
public final class PatchJeiWave4 implements Opcodes {
    private static final String TREE = "mezz/jei/suffixtree/GeneralizedSuffixTree";
    private static final String COMPACT = "mezz/jei/ingredients/CompactSearchTree";

    public static void main(String[] args) throws Exception {
        Path out = Paths.get(args[1]);
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode filter = JeiFoamPatchIO.read(jar, "mezz/jei/ingredients/IngredientFilter");
            int hooks = 0;
            for (MethodNode method : filter.methods) {
                for (AbstractInsnNode insn : method.instructions.toArray()) {
                    if (insn instanceof MethodInsnNode) {
                        MethodInsnNode call = (MethodInsnNode) insn;
                        if (TREE.equals(call.owner) && "<init>".equals(call.name)) {
                            InsnList hook = new InsnList();
                            boolean prefix = "createPrefixedSearchTree".equals(method.name);
                            if (prefix) hook.add(new VarInsnNode(ILOAD, 1));
                            hook.add(new MethodInsnNode(INVOKESTATIC, COMPACT,
                                prefix ? "wrapPrefix" : "wrap",
                                "(L" + TREE + ";" + (prefix ? "C" : "") + ")L" + TREE + ";", false));
                            method.instructions.insert(call, hook);
                            hooks++;
                        }
                    }
                }
            }
            if (hooks != 2) throw new IllegalStateException("Expected two unwrapped JEI/JEC trees: " + hooks);
            JeiFoamPatchIO.write(filter, out);

            // Avoid a default 64-slot IdentityHashMap for every one-type recipe input/output.
            ClassNode ingredients = JeiFoamPatchIO.read(jar, "mezz/jei/ingredients/Ingredients");
            int identities = 0;
            for (MethodNode method : ingredients.methods) for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if ("java/util/IdentityHashMap".equals(call.owner) && "<init>".equals(call.name)
                            && "()V".equals(call.desc)) {
                        method.instructions.insertBefore(call, new InsnNode(ICONST_2));
                        call.desc = "(I)V";
                        identities++;
                    }
                }
            }
            if (identities != 4) throw new IllegalStateException("Unexpected ingredient maps: " + identities);
            JeiFoamPatchIO.write(ingredients, out);

            ClassNode recipes = JeiFoamPatchIO.read(jar, "mezz/jei/recipes/RecipeMap");
            MethodNode list = JeiFoamPatchIO.method(recipes, "lambda$addRecipe$0", "(Ljava/lang/String;)Ljava/util/List;");
            MethodInsnNode ctor = JeiFoamPatchIO.call(list, "java/util/ArrayList", "<init>");
            if (!"()V".equals(ctor.desc)) throw new IllegalStateException("Unexpected recipe posting list");
            list.instructions.insertBefore(ctor, new InsnNode(ICONST_1));
            ctor.desc = "(I)V";
            JeiFoamPatchIO.write(recipes, out);

            // Registration is linear already. Hoist the category lookup from each recipe to the batch.
            ClassNode registry = JeiFoamPatchIO.read(jar, "mezz/jei/startup/ModRegistry");
            MethodNode add = JeiFoamPatchIO.method(registry, "addRecipes", "(Ljava/util/Collection;Ljava/lang/String;)V");
            MethodInsnNode iterator = JeiFoamPatchIO.call(add, "java/util/Collection", "iterator");
            AbstractInsnNode start = iterator.getPrevious();
            while (start.getOpcode() < 0) start = start.getPrevious();
            if (!(start instanceof VarInsnNode) || ((VarInsnNode) start).var != 1)
                throw new IllegalStateException("Unexpected registration loop");
            for (AbstractInsnNode insn = start; insn != null;) {
                AbstractInsnNode next = insn.getNext();
                add.instructions.remove(insn);
                insn = next;
            }
            add.localVariables.clear();
            add.instructions.add(new VarInsnNode(ALOAD, 0));
            add.instructions.add(new FieldInsnNode(GETFIELD, registry.name, "recipes", "Lmezz/jei/collect/ListMultiMap;"));
            add.instructions.add(new VarInsnNode(ALOAD, 1));
            add.instructions.add(new VarInsnNode(ALOAD, 2));
            add.instructions.add(new MethodInsnNode(INVOKESTATIC, "mezz/jei/startup/RegistrationHelpers", "addRecipes",
                    "(Lmezz/jei/collect/ListMultiMap;Ljava/util/Collection;Ljava/lang/String;)V", false));
            add.instructions.add(new InsnNode(RETURN));
            JeiFoamPatchIO.write(registry, out);

            // Existing suffix-tree algorithm and monotonic data optimization stay intact.
            // Most nodes have 0-4 edges; grow their existing fastutil array map before hashing.
            ClassNode node = JeiFoamPatchIO.read(jar, "mezz/jei/suffixtree/Node");
            MethodNode nodeCtor = JeiFoamPatchIO.method(node, "<init>", "()V");
            for (AbstractInsnNode insn : nodeCtor.instructions) {
                if (insn instanceof TypeInsnNode && insn.getOpcode() == NEW
                        && "it/unimi/dsi/fastutil/chars/Char2ObjectOpenHashMap".equals(((TypeInsnNode) insn).desc))
                    ((TypeInsnNode) insn).desc = "it/unimi/dsi/fastutil/chars/Char2ObjectArrayMap";
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if ("it/unimi/dsi/fastutil/chars/Char2ObjectOpenHashMap".equals(call.owner))
                        call.owner = "it/unimi/dsi/fastutil/chars/Char2ObjectArrayMap";
                }
            }
            // Promote before a fifth distinct edge; the original fallback after trim remains.
            MethodNode edge = JeiFoamPatchIO.method(node, "addEdge", "(CLmezz/jei/suffixtree/Edge;)V");
            // A small array is also correct for large nodes, but use the existing hash map
            // via a helper so root fan-out never becomes a linear scan.
            InsnList promote = new InsnList();
            promote.add(new VarInsnNode(ALOAD, 0));
            promote.add(new VarInsnNode(ALOAD, 0));
            promote.add(new FieldInsnNode(GETFIELD, node.name, "edges", "Lit/unimi/dsi/fastutil/chars/Char2ObjectMap;"));
            promote.add(new MethodInsnNode(INVOKESTATIC, "mezz/jei/suffixtree/SmallTreeEdges", "promote",
                    "(Lit/unimi/dsi/fastutil/chars/Char2ObjectMap;)Lit/unimi/dsi/fastutil/chars/Char2ObjectMap;", false));
            promote.add(new FieldInsnNode(PUTFIELD, node.name, "edges", "Lit/unimi/dsi/fastutil/chars/Char2ObjectMap;"));
            edge.instructions.insert(promote);
            JeiFoamPatchIO.write(node, out);
        }
        System.out.println("PASS current-v2 additive search dictionary and recipe allocation patches");
    }
}
