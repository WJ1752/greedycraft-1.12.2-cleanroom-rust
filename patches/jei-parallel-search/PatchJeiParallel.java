import java.nio.file.Path;
import java.util.jar.JarFile;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchJeiParallel implements Opcodes {
    public static void main(String[] args) throws Exception {
        String helper = "mezz/jei/ingredients/ParallelSearchIndex";
        String tree = "mezz/jei/suffixtree/GeneralizedSuffixTree";
        String list = "(Lnet/minecraft/util/NonNullList;)V";
        String session = "L" + helper + "$Session;";
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, "mezz/jei/ingredients/IngredientFilter");
            if (type.methods.stream().anyMatch(m -> m.name.equals("gc112$addIngredients")))
                throw new IllegalStateException("Already patched");
            MethodNode original = JeiFoamPatchIO.method(type, "addIngredients", list);
            original.name = "gc112$addIngredients";
            original.access = ACC_PRIVATE;
            MethodNode add = JeiFoamPatchIO.method(type, "addIngredient", "(Lmezz/jei/gui/ingredients/IIngredientListElement;)V");
            int calls = 0;
            for (AbstractInsnNode insn : add.instructions.toArray()) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (call.owner.equals(tree) && call.name.equals("put")) {
                        call.setOpcode(INVOKESTATIC);
                        call.owner = helper;
                        call.desc = "(L" + tree + ";Ljava/lang/String;I)V";
                        calls++;
                    }
                }
            }
            if (calls != 2) throw new IllegalStateException("Expected both original put sites");
            MethodNode wrapper = new MethodNode(ACC_PUBLIC, "addIngredients", list, original.signature, null);
            InsnList c = wrapper.instructions;
            c.add(new VarInsnNode(ALOAD, 0));
            c.add(new FieldInsnNode(GETFIELD, type.name, "searchTree", "L" + tree + ";"));
            c.add(new VarInsnNode(ALOAD, 0));
            c.add(new FieldInsnNode(GETFIELD, type.name, "prefixedSearchTrees", "Lit/unimi/dsi/fastutil/chars/Char2ObjectMap;"));
            c.add(new MethodInsnNode(INVOKEINTERFACE, "it/unimi/dsi/fastutil/chars/Char2ObjectMap", "values", "()Lit/unimi/dsi/fastutil/objects/ObjectCollection;", true));
            c.add(new VarInsnNode(ALOAD, 1));
            c.add(new MethodInsnNode(INVOKEVIRTUAL, "net/minecraft/util/NonNullList", "size", "()I", false));
            c.add(new MethodInsnNode(INVOKESTATIC, helper, "begin", "(L" + tree + ";Ljava/util/Collection;I)" + session, false));
            c.add(new VarInsnNode(ASTORE, 2));
            LabelNode start = new LabelNode(), end = new LabelNode(), handler = new LabelNode();
            c.add(start);
            c.add(new VarInsnNode(ALOAD, 0)); c.add(new VarInsnNode(ALOAD, 1));
            c.add(new MethodInsnNode(INVOKESPECIAL, type.name, original.name, list, false));
            c.add(end);
            c.add(new VarInsnNode(ALOAD, 2)); c.add(new InsnNode(ACONST_NULL));
            c.add(new MethodInsnNode(INVOKESTATIC, helper, "finish", "(" + session + "Ljava/lang/Throwable;)V", false));
            c.add(new InsnNode(RETURN));
            c.add(handler);
            c.add(new FrameNode(F_FULL, 3, new Object[]{type.name, "net/minecraft/util/NonNullList", helper + "$Session"}, 1, new Object[]{"java/lang/Throwable"}));
            c.add(new VarInsnNode(ASTORE, 3));
            c.add(new VarInsnNode(ALOAD, 2)); c.add(new VarInsnNode(ALOAD, 3));
            c.add(new MethodInsnNode(INVOKESTATIC, helper, "finish", "(" + session + "Ljava/lang/Throwable;)V", false));
            c.add(new VarInsnNode(ALOAD, 3)); c.add(new InsnNode(ATHROW));
            wrapper.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, null));
            type.methods.add(wrapper);
            JeiFoamPatchIO.write(type, Path.of(args[1]));
        }
    }
}
