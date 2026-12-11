import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.jar.JarFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

/** Emits one replacement class into an isolated directory. Never opens a JAR for writing. */
public final class PatchDsurroundStartup implements Opcodes {
    static final String TYPE = "org/orecruncher/dsurround/registry/blockstate/BlockStateRegistry";
    static final String HELPER = "org/orecruncher/dsurround/registry/blockstate/Gc112BlockStateStartup";
    static final String STREAM = "java/util/stream/Stream";
    static final String MAP_DESC = "(Ljava/util/function/Function;)Ljava/util/stream/Stream;";
    static final String HELPER_DESC = "(Ljava/util/stream/Stream;Ljava/util/function/Function;Ljava/util/Map;)J";

    static AbstractInsnNode next(AbstractInsnNode value) {
        do { value = value.getNext(); } while (value != null && value.getOpcode() < 0);
        return value;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: PatchDsurroundStartup input.jar class-output-directory");
        try (JarFile jar = new JarFile(args[0])) {
            byte[] original;
            try (var input = jar.getInputStream(jar.getJarEntry(TYPE + ".class"))) {
                original = input.readAllBytes();
            }
            ClassNode type = JeiFoamPatchIO.read(jar, TYPE);
            if (type.version != V1_8) throw new IllegalStateException("Expected original class major 52");
            MethodNode method = JeiFoamPatchIO.method(type, "postInit", "()V");
            MethodInsnNode map = JeiFoamPatchIO.call(method, STREAM, "map");
            MethodInsnNode count = JeiFoamPatchIO.call(method, STREAM, "count");
            MethodInsnNode source = JeiFoamPatchIO.call(method, TYPE, "getBlockStates");
            if (map.getOpcode() != INVOKEINTERFACE || !map.desc.equals(MAP_DESC)
                    || count.getOpcode() != INVOKEINTERFACE || !count.desc.equals("()J")
                    || next(map) != count || source.getOpcode() != INVOKESPECIAL
                    || !source.desc.equals("()Ljava/util/stream/Stream;"))
                throw new IllegalStateException("Unexpected postInit pipeline; refusing to patch");
            int[] expected = {ALOAD, ALOAD, INVOKESPECIAL, ALOAD, INVOKEDYNAMIC,
                    INVOKEINTERFACE, INVOKEINTERFACE, L2I, PUTFIELD, RETURN};
            int[] actual = Arrays.stream(method.instructions.toArray())
                    .filter(instruction -> instruction.getOpcode() >= 0)
                    .mapToInt(AbstractInsnNode::getOpcode).toArray();
            if (!Arrays.equals(expected, actual))
                throw new IllegalStateException("Unexpected postInit instructions; refusing to patch");
            JeiFoamPatchIO.method(type, "get",
                    "(Lnet/minecraft/block/state/IBlockState;)Lorg/orecruncher/dsurround/registry/blockstate/BlockStateData;");
            if (type.fields.stream().noneMatch(field -> field.name.equals("registry")
                    && field.desc.equals("Ljava/util/Map;")))
                throw new IllegalStateException("Missing original registry map");

            InsnList local = new InsnList();
            local.add(new VarInsnNode(ALOAD, 0));
            local.add(new FieldInsnNode(GETFIELD, TYPE, "registry", "Ljava/util/Map;"));
            method.instructions.insertBefore(map, local);
            method.instructions.set(map, new MethodInsnNode(INVOKESTATIC, HELPER,
                    "populate", HELPER_DESC, false));
            method.instructions.remove(count);

            // Seed the writer with the original pool. Directly forward untouched methods so
            // ASM copies their raw member attributes, including Code and stack-map frames.
            ClassReader reader = new ClassReader(original);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            reader.accept(new ClassVisitor(ASM9, writer) {
                @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                        String signature, String[] exceptions) {
                    MethodVisitor output = super.visitMethod(access, name, descriptor, signature, exceptions);
                    if (name.equals("postInit") && descriptor.equals("()V")) {
                        method.accept(output);
                        return null;
                    }
                    return output;
                }
            }, 0);
            byte[] emitted = writer.toByteArray();
            ClassNode checked = new ClassNode();
            new ClassReader(emitted).accept(checked, 0);
            for (MethodNode item : checked.methods) {
                new Analyzer<>(new BasicVerifier()).analyze(checked.name, item);
            }
            Path output = Path.of(args[1]).resolve(TYPE + ".class");
            Files.createDirectories(output.getParent());
            Files.write(output, emitted);
            System.out.println("PASS: only postInit pipeline replaced; ASM BasicVerifier passed");
        }
    }
}
