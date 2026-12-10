import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Keep the original recipe iteration, action application, removal order and matching API. */
public final class PatchRecipeRemoval implements Opcodes {
    private static final String OWNER = "crafttweaker/mc1120/recipes/MCRecipeManager$ActionRemoveRecipesNoIngredients";
    private static final String INDEX = "crafttweaker/mc1120/recipes/RemovalOutputIndex";

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = new ClassNode();
            try (java.io.InputStream input = jar.getInputStream(jar.getJarEntry(OWNER + ".class"))) {
                new ClassReader(input).accept(type, ClassReader.EXPAND_FRAMES);
            }
            MethodNode apply = JeiFoamPatchIO.method(type, "apply", "()V");
            int indexLocal = apply.maxLocals++;
            int recipeLocal = apply.maxLocals++;
            InsnList setup = new InsnList();
            setup.add(new TypeInsnNode(NEW, INDEX));
            setup.add(new InsnNode(DUP));
            setup.add(new VarInsnNode(ALOAD, 0));
            setup.add(new FieldInsnNode(GETFIELD, OWNER, "outputs", "Ljava/util/List;"));
            setup.add(new MethodInsnNode(INVOKESPECIAL, INDEX, "<init>", "(Ljava/util/List;)V", false));
            setup.add(new VarInsnNode(ASTORE, indexLocal));
            // Initialize both before existing stack-map frames; updated frames retain them.
            setup.add(new InsnNode(ACONST_NULL));
            setup.add(new VarInsnNode(ASTORE, recipeLocal));
            apply.instructions.insert(setup);
            int matched = 0, captured = 0;
            for (AbstractInsnNode op : apply.instructions.toArray()) {
                if (op instanceof FrameNode) {
                    FrameNode frame = (FrameNode) op;
                    // Existing frames use compressed locals: expand at the build driver.
                    if (frame.type != F_NEW) throw new IllegalStateException("Expected expanded frames");
                    while (frame.local.size() < indexLocal) frame.local.add(TOP);
                    frame.local.add(INDEX);
                    frame.local.add("net/minecraft/item/crafting/IRecipe");
                }
                if (!(op instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) op;
                if (call.owner.equals("net/minecraft/item/crafting/IRecipe")
                        && call.name.equals("func_77571_b")) {
                    InsnList save = new InsnList();
                    save.add(new InsnNode(DUP));
                    save.add(new VarInsnNode(ASTORE, recipeLocal));
                    save.add(new VarInsnNode(ALOAD, indexLocal));
                    save.add(new InsnNode(SWAP));
                    save.add(new MethodInsnNode(INVOKEVIRTUAL, INDEX, "observe",
                            "(Lnet/minecraft/item/crafting/IRecipe;)Lnet/minecraft/item/crafting/IRecipe;", false));
                    apply.instructions.insertBefore(call, save);
                    captured++;
                }
                if (call.owner.equals(OWNER) && call.name.equals("matches")) {
                    AbstractInsnNode loadCandidate = op.getPrevious();
                    AbstractInsnNode loadThis = loadCandidate.getPrevious();
                    if (!(loadThis instanceof VarInsnNode) || loadThis.getOpcode() != ALOAD
                            || ((VarInsnNode) loadThis).var != 0) throw new IllegalStateException("Changed match call");
                    ((VarInsnNode) loadThis).var = indexLocal;
                    apply.instructions.insertBefore(call, new VarInsnNode(ALOAD, recipeLocal));
                    call.setOpcode(INVOKEVIRTUAL);
                    call.owner = INDEX;
                    call.desc = "(Lcrafttweaker/api/item/IItemStack;Lnet/minecraft/item/crafting/IRecipe;)Z";
                    matched++;
                }
            }
            if (captured != 1 || matched != 1) throw new IllegalStateException("Unexpected recipe action shape");
            JeiFoamPatchIO.write(type, Paths.get(args[1]));
            System.out.println("Recipe action: indexed prefilter installed; original action order retained.");
        }
    }
}
