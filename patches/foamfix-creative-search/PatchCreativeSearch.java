import java.nio.file.Path;
import java.util.jar.JarFile;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchCreativeSearch implements Opcodes {
    private static final String TRANSFORMER = "pl/asie/foamfix/coremod/FoamFixTransformer";
    private static final String HANDLER = "pl/asie/patchy/TransformerHandler";
    private static final String REUSE = "greedycraft/foamfix/CreativeSearchReuse";

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, TRANSFORMER);
            MethodNode init = type.methods.stream().filter(m -> m.name.equals("init")).findFirst().orElseThrow();
            for (AbstractInsnNode insn : init.instructions.toArray()) {
                if (!(insn instanceof LdcInsnNode target)
                        || !"net.minecraft.client.util.SearchTreeManager".equals(target.cst)) continue;
                AbstractInsnNode end = target.getNext().getNext();
                if (!(end instanceof MethodInsnNode add) || !HANDLER.equals(add.owner) || !"add".equals(add.name))
                    throw new IllegalStateException("Unexpected JEI search transformer registration");
                InsnList extra = new InsnList();
                extra.add(new VarInsnNode(ALOAD, 1)); // Existing ClassNode handler for the JEI adapter.
                extra.add(new TypeInsnNode(NEW, REUSE));
                extra.add(new InsnNode(DUP));
                extra.add(new MethodInsnNode(INVOKESPECIAL, REUSE, "<init>", "()V", false));
                extra.add(new InsnNode(ICONST_1));
                extra.add(new TypeInsnNode(ANEWARRAY, "java/lang/String"));
                extra.add(new InsnNode(DUP));
                extra.add(new InsnNode(ICONST_0));
                extra.add(new LdcInsnNode("net.minecraft.client.Minecraft"));
                extra.add(new InsnNode(AASTORE));
                extra.add(new MethodInsnNode(INVOKEVIRTUAL, HANDLER, "add", add.desc, false));
                init.instructions.insert(end, extra);
                JeiFoamPatchIO.write(type, Path.of(args[1]));
                return;
            }
            throw new IllegalStateException("Missing JEI search transformer registration");
        }
    }
}
