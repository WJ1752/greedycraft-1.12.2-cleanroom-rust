import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchDedupPreSize implements Opcodes {
    static final String TYPE = "pl/asie/foamfix/client/deduplicator/Deduplicator";
    static final int EXPECTED_SIZE = 1 << 19;

    static AbstractInsnNode previous(AbstractInsnNode instruction) {
        do { instruction = instruction.getPrevious(); }
        while (instruction != null && instruction.getOpcode() < 0);
        return instruction;
    }

    static FieldInsnNode field(MethodNode constructor) {
        FieldInsnNode found = null;
        for (AbstractInsnNode instruction : constructor.instructions) {
            if (instruction instanceof FieldInsnNode f && f.getOpcode() == PUTFIELD
                    && f.owner.equals(TYPE) && f.name.equals("deduplicatedObjects")) {
                if (found != null || !f.desc.equals("Ljava/util/Set;"))
                    throw new IllegalStateException("Ambiguous deduplicatedObjects initializer");
                found = f;
            }
        }
        if (found == null) throw new IllegalStateException("Missing deduplicatedObjects initializer");
        return found;
    }

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, TYPE);
            MethodNode constructor = JeiFoamPatchIO.method(type, "<init>", "()V");
            AbstractInsnNode initializer = previous(field(constructor));
            if (!(initializer instanceof MethodInsnNode call) || call.getOpcode() != INVOKESTATIC
                    || !call.owner.equals("com/google/common/collect/Sets")
                    || !call.name.equals("newIdentityHashSet")
                    || !call.desc.equals("()Ljava/util/Set;"))
                throw new IllegalStateException("Unexpected baseline; refusing to patch");

            // Guava uses Collections.newSetFromMap with a default IdentityHashMap.
            // Change only this field's map allocation; retain identity-set behavior.
            InsnList allocation = new InsnList();
            allocation.add(new TypeInsnNode(NEW, "java/util/IdentityHashMap"));
            allocation.add(new InsnNode(DUP));
            allocation.add(new LdcInsnNode(EXPECTED_SIZE));
            allocation.add(new MethodInsnNode(INVOKESPECIAL, "java/util/IdentityHashMap",
                    "<init>", "(I)V", false));
            allocation.add(new MethodInsnNode(INVOKESTATIC, "java/util/Collections",
                    "newSetFromMap", "(Ljava/util/Map;)Ljava/util/Set;", false));
            constructor.instructions.insertBefore(initializer, allocation);
            constructor.instructions.remove(initializer);
            JeiFoamPatchIO.write(type, Path.of(args[1]));
        }
    }
}
