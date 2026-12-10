import java.nio.file.Paths;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

/** Release cleared vanilla HashMap tables at FoamFix's existing cleanup point. */
public final class PatchModelLoaderCleanup implements Opcodes {
    static final String TYPE = "pl/asie/foamfix/client/ModelLoaderCleanup";
    static final String LOADER = "net/minecraftforge/client/model/ModelLoader";
    static final String HANDLE = "java/lang/invoke/MethodHandle";
    static final String HELPER = "pl/asie/foamfix/util/MethodHandleHelper";
    static final String METHOD = "clearAndRelease";
    static final String DESC = "(Ljava/lang/invoke/MethodHandle;L" + LOADER + ";Ljava/lang/String;)V";

    static AbstractInsnNode previous(AbstractInsnNode instruction) {
        do { instruction = instruction.getPrevious(); }
        while (instruction != null && instruction.getOpcode() < 0);
        return instruction;
    }

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, TYPE);
            if (type.version != V1_8 || type.methods.stream().anyMatch(m -> m.name.equals(METHOD)))
                throw new IllegalStateException("Unexpected/already patched cleanup class");
            MethodNode cleanup = JeiFoamPatchIO.method(type, "cleanup", "(L" + LOADER + ";)V");
            int replacements = 0;
            for (AbstractInsnNode instruction : cleanup.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode)) continue;
                MethodInsnNode clear = (MethodInsnNode) instruction;
                if (clear.getOpcode() != INVOKEINTERFACE
                        || !clear.owner.equals("java/util/Map") || !clear.name.equals("clear")
                        || !clear.desc.equals("()V")) continue;
                AbstractInsnNode invoke = previous(clear);
                AbstractInsnNode receiver = previous(invoke);
                AbstractInsnNode getter = previous(receiver);
                if (!(invoke instanceof MethodInsnNode) || !(receiver instanceof VarInsnNode)
                        || !(getter instanceof FieldInsnNode))
                    throw new IllegalStateException("Unexpected cleanup instruction kinds");
                MethodInsnNode call = (MethodInsnNode) invoke;
                VarInsnNode load = (VarInsnNode) receiver;
                FieldInsnNode field = (FieldInsnNode) getter;
                if (!call.owner.equals(HANDLE)
                        || !call.name.equals("invoke") || !call.desc.equals("(L" + LOADER + ";)Ljava/util/Map;")
                        || load.getOpcode() != ALOAD || load.var != 0
                        || field.getOpcode() != GETSTATIC
                        || !field.owner.equals(TYPE))
                    throw new IllegalStateException("Unexpected cleanup sequence");
                String name;
                switch (field.name) {
                    case "LOADING_EXCEPTIONS_GETTER": name = "loadingExceptions"; break;
                    case "STATE_MODELS_GETTER": name = "stateModels"; break;
                    default: throw new IllegalStateException("Unknown cleanup field");
                }
                cleanup.instructions.insertBefore(invoke, new LdcInsnNode(name));
                cleanup.instructions.set(invoke, new MethodInsnNode(INVOKESTATIC, TYPE, METHOD, DESC, false));
                cleanup.instructions.remove(clear);
                replacements++;
            }
            if (replacements != 2) throw new IllegalStateException("Expected exactly two cleanup sites");
            type.methods.add(releaseMethod());
            JeiFoamPatchIO.write(type, Paths.get(args[1]));
            System.out.println("Patched two existing cleanup sites; class major 52, no new fields/runtime classes");
        }
    }

    private static MethodNode releaseMethod() {
        MethodNode method = new MethodNode(ACC_PRIVATE | ACC_STATIC, METHOD, DESC, null,
                new String[] { "java/lang/Throwable" });
        method.visitCode();
        method.visitVarInsn(ALOAD, 0);
        method.visitVarInsn(ALOAD, 1);
        method.visitMethodInsn(INVOKEVIRTUAL, HANDLE, "invoke", "(L" + LOADER + ";)Ljava/util/Map;", false);
        method.visitVarInsn(ASTORE, 3);
        // Do not allocate a replacement for a map that never contained any entries.
        method.visitVarInsn(ALOAD, 3);
        method.visitMethodInsn(INVOKEINTERFACE, "java/util/Map", "isEmpty", "()Z", true);
        method.visitVarInsn(ISTORE, 4);
        method.visitVarInsn(ALOAD, 3);
        method.visitMethodInsn(INVOKEINTERFACE, "java/util/Map", "clear", "()V", true);
        org.objectweb.asm.Label done = new org.objectweb.asm.Label();
        method.visitVarInsn(ILOAD, 4);
        method.visitJumpInsn(IFNE, done);
        method.visitVarInsn(ALOAD, 3);
        method.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Object", "getClass", "()Ljava/lang/Class;", false);
        method.visitLdcInsn(Type.getType("Ljava/util/HashMap;"));
        method.visitJumpInsn(IF_ACMPNE, done);
        method.visitLdcInsn(Type.getObjectType(LOADER));
        method.visitInsn(ICONST_1);
        method.visitTypeInsn(ANEWARRAY, "java/lang/String");
        method.visitInsn(DUP);
        method.visitInsn(ICONST_0);
        method.visitVarInsn(ALOAD, 2);
        method.visitInsn(AASTORE);
        // Reuse FoamFix/Forge field lookup, including their access/error handling.
        // Resolve twice per resource reload instead of retaining more static handles.
        method.visitMethodInsn(INVOKESTATIC, HELPER, "findFieldSetter",
                "(Ljava/lang/Class;[Ljava/lang/String;)Ljava/lang/invoke/MethodHandle;", false);
        method.visitVarInsn(ASTORE, 5);
        method.visitVarInsn(ALOAD, 5);
        method.visitJumpInsn(IFNULL, done);
        method.visitVarInsn(ALOAD, 5);
        method.visitVarInsn(ALOAD, 1);
        method.visitTypeInsn(NEW, "java/util/HashMap");
        method.visitInsn(DUP);
        method.visitMethodInsn(INVOKESPECIAL, "java/util/HashMap", "<init>", "()V", false);
        method.visitMethodInsn(INVOKEVIRTUAL, HANDLE, "invoke", "(L" + LOADER + ";Ljava/util/Map;)V", false);
        method.visitLabel(done);
        method.visitFrame(F_APPEND, 2, new Object[] { "java/util/Map", INTEGER }, 0, null);
        method.visitInsn(RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        return method;
    }
}
