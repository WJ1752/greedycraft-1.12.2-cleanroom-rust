import java.nio.file.Paths;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchCleanMixGate implements Opcodes {
    private static final String LOADER =
            "github/kasuminova/stellarcore/mixin/StellarCoreEarlyMixinLoader";

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode loader = JeiFoamPatchIO.read(jar, LOADER);
            MethodNode supplier = JeiFoamPatchIO.method(loader, "lambda$static$46", "()Z");
            int instructions = 0;
            boolean readsParserOption = false;
            for (AbstractInsnNode instruction : supplier.instructions) {
                if (instruction.getOpcode() >= 0) instructions++;
                if (instruction instanceof FieldInsnNode) {
                    FieldInsnNode field = (FieldInsnNode) instruction;
                    if (field.getOpcode() == GETFIELD
                            && field.name.equals("asmModParser") && field.desc.equals("Z")) {
                        readsParserOption = true;
                    }
                }
            }
            if (instructions != 4 || !readsParserOption
                    || supplier.instructions.getLast().getOpcode() != IRETURN) {
                throw new IllegalArgumentException("Unexpected ASMModParser option supplier");
            }

            // Cleanroom parses mod classes before the IFMLLoadingPlugin injection phase.
            // Reuse the loader's existing detection; ordinary Forge keeps the original option.
            LabelNode readConfig = new LabelNode();
            InsnList guard = new InsnList();
            guard.add(new MethodInsnNode(INVOKESTATIC, LOADER, "isCleanroomLoader", "()Z", false));
            guard.add(new JumpInsnNode(IFEQ, readConfig));
            guard.add(new InsnNode(ICONST_0));
            guard.add(new InsnNode(IRETURN));
            guard.add(readConfig);
            guard.add(new FrameNode(F_SAME, 0, null, 0, null));
            supplier.instructions.insert(guard);

            JeiFoamPatchIO.write(loader, Paths.get(args[1]));
        }
    }
}
