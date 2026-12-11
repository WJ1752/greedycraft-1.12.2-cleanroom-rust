import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Changes only candidate selection in the original registration method. */
public final class PatchOredictMelting implements Opcodes {
    private static final String REGISTRY = "slimeknights/mantle/util/RecipeMatchRegistry";
    private static final String INDEX = "slimeknights/tconstruct/smeltery/OredictMeltingIndex";
    private static final String TINKER = "slimeknights/tconstruct/library/TinkerRegistry";
    private static final String STACK = "Lnet/minecraft/item/ItemStack;";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected TConstruct.jar outputDirectory");
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, "slimeknights/tconstruct/smeltery/TinkerSmeltery");
            MethodNode method = JeiFoamPatchIO.method(type, "registerRecipeOredictMelting", "()V");
            if (alreadyPatched(method)) {
                JeiFoamPatchIO.write(type, Paths.get(args[1]));
                return;
            }
            int allocation = 0;
            int constructor = 0;
            int getMelting = 0;
            int oreFluids = 0;
            int register = 0;
            LabelNode trackedStart = new LabelNode();
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof TypeInsnNode && insn.getOpcode() == NEW
                        && ((TypeInsnNode) insn).desc.equals(REGISTRY)) {
                    TypeInsnNode node = (TypeInsnNode) insn;
                    node.desc = INDEX;
                    allocation++;
                } else if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (call.owner.equals(REGISTRY) && call.name.equals("<init>") && call.desc.equals("()V")) {
                        call.owner = INDEX;
                        AbstractInsnNode store = call.getNext();
                        while (store != null && store.getOpcode() < 0) store = store.getNext();
                        if (!(store instanceof VarInsnNode) || store.getOpcode() != ASTORE
                                || ((VarInsnNode) store).var != 2) {
                            throw new IllegalStateException("Unexpected ignore-registry local");
                        }
                        InsnList begin = new InsnList();
                        begin.add(trackedStart);
                        begin.add(new VarInsnNode(ALOAD, 2));
                        begin.add(new MethodInsnNode(INVOKESTATIC, INDEX, "begin", "(L" + REGISTRY + ";)V", false));
                        method.instructions.insert(store, begin);
                        constructor++;
                    } else if (call.owner.equals(TINKER) && call.name.equals("getMelting")
                            && call.desc.equals("(" + STACK + ")Lslimeknights/tconstruct/library/smeltery/MeltingRecipe;")) {
                        method.instructions.insertBefore(call, new VarInsnNode(ALOAD, 2));
                        call.owner = INDEX;
                        call.desc = "(" + STACK + "L" + REGISTRY + ";)Lslimeknights/tconstruct/library/smeltery/MeltingRecipe;";
                        getMelting++;
                    } else if (call.owner.equals(TINKER) && call.name.equals("registerMelting")
                            && call.desc.equals("(Lslimeknights/tconstruct/library/smeltery/MeltingRecipe;)V")) {
                        InsnList refresh = new InsnList();
                        refresh.add(new VarInsnNode(ALOAD, 2));
                        refresh.add(new MethodInsnNode(INVOKESTATIC, INDEX, "afterRegistration", "(L" + REGISTRY + ";)V", false));
                        method.instructions.insert(call, refresh);
                        register++;
                    }
                } else if (insn instanceof FieldInsnNode && insn.getOpcode() == GETSTATIC
                        && ((FieldInsnNode) insn).owner.equals(type.name)
                        && ((FieldInsnNode) insn).name.equals("knownOreFluids")
                        && ((FieldInsnNode) insn).desc.equals("Ljava/util/Map;")) {
                    InsnList select = new InsnList();
                    select.add(new VarInsnNode(ALOAD, 2));
                    select.add(new VarInsnNode(ALOAD, 9));
                    select.add(new MethodInsnNode(INVOKESTATIC, INDEX, "oreFluids",
                            "(Ljava/util/Map;L" + REGISTRY + ";Lnet/minecraft/item/crafting/Ingredient;)Ljava/util/Map;", false));
                    method.instructions.insert(insn, select);
                    oreFluids++;
                }
            }
            if (allocation != 1 || constructor != 1 || getMelting != 1 || oreFluids != 1 || register != 1) {
                throw new IllegalStateException("Unexpected registration bytecode: " + allocation + "/" + constructor
                        + "/" + getMelting + "/" + oreFluids + "/" + register);
            }
            AbstractInsnNode normalReturn = method.instructions.getLast();
            while (normalReturn != null && normalReturn.getOpcode() < 0) normalReturn = normalReturn.getPrevious();
            if (normalReturn == null || normalReturn.getOpcode() != RETURN) {
                throw new IllegalStateException("Unexpected registration return");
            }
            LabelNode trackedEnd = new LabelNode();
            InsnList close = new InsnList();
            close.add(trackedEnd);
            close.add(new VarInsnNode(ALOAD, 2));
            close.add(new MethodInsnNode(INVOKESTATIC, INDEX, "close", "(L" + REGISTRY + ";)V", false));
            method.instructions.insertBefore(normalReturn, close);
            LabelNode handler = new LabelNode();
            method.instructions.add(handler);
            method.instructions.add(new FrameNode(F_FULL, 2, new Object[] {LONG, REGISTRY}, 1,
                    new Object[] {"java/lang/Throwable"}));
            method.instructions.add(new VarInsnNode(ASTORE, 3));
            method.instructions.add(new VarInsnNode(ALOAD, 2));
            method.instructions.add(new MethodInsnNode(INVOKESTATIC, INDEX, "close", "(L" + REGISTRY + ";)V", false));
            method.instructions.add(new VarInsnNode(ALOAD, 3));
            method.instructions.add(new InsnNode(ATHROW));
            method.tryCatchBlocks.add(new TryCatchBlockNode(trackedStart, trackedEnd, handler, null));
            // Existing ingredientMatches, lambda, pump helper, blacklist and registration bytecode remain intact.
            JeiFoamPatchIO.write(type, Paths.get(args[1]));
        }
    }

    private static boolean alreadyPatched(MethodNode method) {
        int found = 0;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals(INDEX)) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.name.equals("<init>") || call.name.equals("getMelting")
                        || call.name.equals("oreFluids") || call.name.equals("afterRegistration")) found++;
            }
        }
        int lifecycle = 0;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.owner.equals(INDEX) && (call.name.equals("begin") || call.name.equals("close"))) lifecycle++;
            }
        }
        if (found != 0 && (found != 4 || lifecycle != 3)) {
            throw new IllegalStateException("Partially patched or obsolete registration method; use the original input JAR");
        }
        return found == 4;
    }
}
