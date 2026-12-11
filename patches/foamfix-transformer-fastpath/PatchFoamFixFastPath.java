import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public final class PatchFoamFixFastPath implements Opcodes {
    private static final String FAST = "pl/asie/patchy/FoamFixFastPath";

    public static void main(String[] args) throws Exception {
        Map<String, byte[]> changes = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode patchy = JeiFoamPatchIO.read(jar, "pl/asie/patchy/Patchy");
            MethodNode transform = JeiFoamPatchIO.method(patchy, "transform",
                    "(Ljava/lang/String;Ljava/lang/String;[B)[B");
            InsnList head = new InsnList();
            LabelNode checkSkip = new LabelNode();
            head.add(new LdcInsnNode("pl.asie.patchy.FoamFixFastPath"));
            head.add(new VarInsnNode(ALOAD, 2));
            head.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z", false));
            head.add(new JumpInsnNode(IFEQ, checkSkip));
            head.add(new VarInsnNode(ALOAD, 3));
            head.add(new InsnNode(ARETURN));
            head.add(checkSkip);
            head.add(new FrameNode(F_SAME, 0, null, 0, null));
            head.add(new VarInsnNode(ALOAD, 0));
            head.add(new FieldInsnNode(GETFIELD, patchy.name, "localTransformers", "Lcom/google/common/collect/Table;"));
            head.add(new VarInsnNode(ALOAD, 0));
            head.add(new FieldInsnNode(GETFIELD, patchy.name, "globalTransformers", "Ljava/util/Map;"));
            head.add(new VarInsnNode(ALOAD, 0));
            head.add(new FieldInsnNode(GETFIELD, patchy.name, "handlerMap", "Ljava/util/Map;"));
            head.add(new VarInsnNode(ALOAD, 2));
            head.add(new VarInsnNode(ALOAD, 3));
            head.add(new MethodInsnNode(INVOKESTATIC, FAST, "canSkip",
                    "(Lcom/google/common/collect/Table;Ljava/util/Map;Ljava/util/Map;Ljava/lang/String;[B)Z", false));
            LabelNode slow = new LabelNode();
            head.add(new JumpInsnNode(IFEQ, slow));
            head.add(new VarInsnNode(ALOAD, 3));
            head.add(new InsnNode(ARETURN));
            head.add(slow);
            head.add(new FrameNode(F_SAME, 0, null, 0, null));
            transform.instructions.insert(head);
            emit(patchy, changes);

            ClassNode transformer = JeiFoamPatchIO.read(jar, "pl/asie/foamfix/coremod/FoamFixTransformer");
            MethodNode init = JeiFoamPatchIO.method(transformer, "init", "()V");
            int recognized = 0;
            for (AbstractInsnNode node : init.instructions.toArray()) {
                if (!(node instanceof InvokeDynamicInsnNode dynamic)) continue;
                for (Object arg : dynamic.bsmArgs) {
                    if (arg instanceof Handle h && h.getOwner().equals("pl/asie/foamfix/coremod/patches/BlockPosPatch")
                            && h.getName().equals("patchOtherClass")) {
                        init.instructions.set(node, new FieldInsnNode(GETSTATIC, FAST, "BLOCK_POS",
                                "Lpl/asie/patchy/TransformerFunction;"));
                        recognized++;
                    }
                }
            }
            if (recognized != 1) throw new IllegalStateException("Unexpected global visitor registration");
            emit(transformer, changes);
            ClassNode visitor = JeiFoamPatchIO.read(jar,
                    "pl/asie/foamfix/coremod/patches/BlockPosPatch$BlockPosClassVisitor");
            MethodNode visit = JeiFoamPatchIO.method(visitor, "visit",
                    "(IILjava/lang/String;Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;)V");
            MethodInsnNode add = JeiFoamPatchIO.call(visit, "java/util/HashSet", "add");
            InsnList track = new InsnList();
            track.add(new VarInsnNode(ALOAD, 3));
            track.add(new MethodInsnNode(INVOKESTATIC, FAST, "mutableOwnerAdded", "(Ljava/lang/String;)V", false));
            visit.instructions.insert(add, track);
            emit(visitor, changes);
            changes.put(FAST + ".class", Files.readAllBytes(Path.of(args[2], FAST + ".class")));
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(Path.of(args[1])))) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    byte[] bytes = changes.remove(entry.getName());
                    if (bytes == null) bytes = jar.getInputStream(entry).readAllBytes();
                    ZipEntry copy = new ZipEntry(entry);
                    copy.setCompressedSize(-1);
                    if (copy.getMethod() == ZipEntry.STORED) {
                        CRC32 crc = new CRC32(); crc.update(bytes);
                        copy.setSize(bytes.length); copy.setCrc(crc.getValue());
                    }
                    out.putNextEntry(copy); out.write(bytes); out.closeEntry();
                }
                for (Map.Entry<String, byte[]> added : changes.entrySet()) {
                    out.putNextEntry(new ZipEntry(added.getKey()));
                    out.write(added.getValue()); out.closeEntry();
                }
            }
        }
    }

    private static void emit(ClassNode node, Map<String, byte[]> changes) throws Exception {
        Path output = Path.of("patches/foamfix-transformer-fastpath/build/verified");
        JeiFoamPatchIO.write(node, output);
        changes.put(node.name + ".class", Files.readAllBytes(output.resolve(node.name + ".class")));
    }
}
