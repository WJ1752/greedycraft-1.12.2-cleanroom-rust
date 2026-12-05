import java.nio.file.Path;
import java.util.jar.JarFile;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchPortableModels implements Opcodes {
    private static final String FINGERPRINT = "github/kasuminova/stellarcore/client/model/vanillacache/EnvironmentFingerprint";
    private static final String HELPER = "github/kasuminova/stellarcore/client/model/vanillacache/PortableModelFingerprint";
    private static final String PACK_ACCESSOR = "github/kasuminova/stellarcore/mixin/util/StellarCoreAbstractResourcePackAccessor";

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, FINGERPRINT);
            MethodNode compute = JeiFoamPatchIO.method(type, "compute", "()J");
            MethodInsnNode version = JeiFoamPatchIO.call(compute, FINGERPRINT, "mixForgeVersion");
            InsnList marker = new InsnList();
            marker.add(new LdcInsnNode("gc112-model-content-v1"));
            marker.add(new MethodInsnNode(INVOKESTATIC, FINGERPRINT, "mix", "(JLjava/lang/String;)J", false));
            compute.instructions.insertBefore(version, marker);

            MethodNode directory = JeiFoamPatchIO.method(type, "mixDirectory", "(JLjava/io/File;)J");
            FieldInsnNode timestamp = null;
            for (AbstractInsnNode insn : directory.instructions) {
                if (insn instanceof FieldInsnNode field && field.owner.equals(FINGERPRINT + "$TrackedFile")
                        && field.name.equals("lastModified")) timestamp = field;
            }
            if (timestamp == null) throw new IllegalArgumentException("Missing directory timestamp fingerprint");
            AbstractInsnNode entry = timestamp.getPrevious();
            if (!(entry instanceof VarInsnNode local) || local.var != 4 || local.getOpcode() != ALOAD) {
                throw new IllegalArgumentException("Unexpected tracked file local");
            }
            InsnList content = new InsnList();
            content.add(new VarInsnNode(ALOAD, 2));
            content.add(new MethodInsnNode(INVOKEVIRTUAL, "java/io/File", "toPath", "()Ljava/nio/file/Path;", false));
            content.add(new VarInsnNode(ALOAD, 4));
            content.add(new FieldInsnNode(GETFIELD, FINGERPRINT + "$TrackedFile", "relativePath", "Ljava/lang/String;"));
            content.add(new MethodInsnNode(INVOKEINTERFACE, "java/nio/file/Path", "resolve",
                    "(Ljava/lang/String;)Ljava/nio/file/Path;", true));
            content.add(new MethodInsnNode(INVOKESTATIC, HELPER, "checksum", "(Ljava/nio/file/Path;)J", false));
            directory.instructions.insertBefore(entry, content);
            directory.instructions.remove(entry);
            directory.instructions.remove(timestamp);

            // Ordered pack names and resource contents already encode precedence.
            // Empty model packs must not shift later packs when a QA-only JAR is present.
            MethodNode pack = JeiFoamPatchIO.method(type, "mixPack",
                    "(JILnet/minecraft/client/resources/IResourcePack;)J");
            AbstractInsnNode cursor = pack.instructions.getFirst();
            while (cursor != null) {
                AbstractInsnNode next = cursor.getNext();
                boolean last = cursor instanceof VarInsnNode variable && variable.getOpcode() == LSTORE && variable.var == 0;
                pack.instructions.remove(cursor);
                if (last) break;
                cursor = next;
            }
            LabelNode active = new LabelNode();
            InsnList skipEmpty = new InsnList();
            skipEmpty.add(new VarInsnNode(ALOAD, 3));
            skipEmpty.add(new TypeInsnNode(INSTANCEOF, PACK_ACCESSOR));
            skipEmpty.add(new JumpInsnNode(IFEQ, active));
            skipEmpty.add(new VarInsnNode(ALOAD, 3));
            skipEmpty.add(new TypeInsnNode(CHECKCAST, PACK_ACCESSOR));
            skipEmpty.add(new MethodInsnNode(INVOKEINTERFACE, PACK_ACCESSOR, "stellar_core$getResourcePackFile",
                    "()Ljava/io/File;", true));
            skipEmpty.add(new MethodInsnNode(INVOKESTATIC, HELPER, "hasModels", "(Ljava/io/File;)Z", false));
            skipEmpty.add(new JumpInsnNode(IFNE, active));
            skipEmpty.add(new VarInsnNode(LLOAD, 0));
            skipEmpty.add(new InsnNode(LRETURN));
            skipEmpty.add(active);
            skipEmpty.add(new FrameNode(F_SAME, 0, null, 0, null));
            pack.instructions.insert(skipEmpty);
            JeiFoamPatchIO.method(type, "collectTrackedFiles", "(Ljava/io/File;)Ljava/util/List;").access &= ~ACC_PRIVATE;
            JeiFoamPatchIO.method(type, "isTrackedResource", "(Ljava/lang/String;)Z").access &= ~ACC_PRIVATE;
            JeiFoamPatchIO.write(type, Path.of(args[1]));
        }
    }
}
