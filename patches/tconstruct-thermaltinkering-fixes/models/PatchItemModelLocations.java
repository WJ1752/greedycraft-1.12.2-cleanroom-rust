import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

/** Add one input normalization to each loader; retain all original model code. */
public final class PatchItemModelLocations {
    static final String HELPER = "slimeknights/tconstruct/library/client/model/ItemModelLocation";
    static final String OPTIONAL = "c4/conarm/client/utils/OptionalArmorModifierModels";
    static final String LOCATION = "Lnet/minecraft/util/ResourceLocation;";

    static ClassNode read(JarFile jar, String name) throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(jar.getInputStream(jar.getJarEntry(name + ".class"))).accept(node, 0);
        return node;
    }

    static void patch(JarFile jar, String name, Path output) throws Exception {
        ClassNode type = read(jar, name);
        MethodNode target = null;
        for (MethodNode method : type.methods) {
            if (method.name.equals("loadModel") && method.desc.equals("(" + LOCATION
                    + ")Lnet/minecraftforge/client/model/IModel;")) {
                if (target != null) throw new IllegalArgumentException("Duplicate loadModel");
                target = method;
            }
        }
        if (target == null) throw new IllegalArgumentException("Missing loadModel: " + name);
        boolean patched = false;
        for (AbstractInsnNode insn : target.instructions) {
            if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals(HELPER)) {
                patched = true;
            }
        }
        if (!patched) {
            InsnList prefix = new InsnList();
            prefix.add(new VarInsnNode(Opcodes.ALOAD, 1));
            prefix.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HELPER, "normalize",
                    "(" + LOCATION + ")" + LOCATION, false));
            prefix.add(new VarInsnNode(Opcodes.ASTORE, 1));
            target.instructions.insert(prefix);
        }
        write(type, output);
        System.out.println((patched ? "Already normalized: " : "Normalized: ") + name);
    }

    static void write(ClassNode type, Path output) throws Exception {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        ClassNode emitted = new ClassNode();
        new ClassReader(writer.toByteArray()).accept(emitted, 0);
        for (MethodNode method : emitted.methods) {
            new Analyzer<org.objectweb.asm.tree.analysis.BasicValue>(new BasicVerifier())
                    .analyze(emitted.name, method);
        }
        Path file = output.resolve(type.name + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, writer.toByteArray());
    }

    static void optionalArmorModels(JarFile jar, Path output) throws Exception {
        ClassNode type = read(jar, "slimeknights/tconstruct/library/client/model/ModelHelper");
        int calls = 0;
        for (MethodNode method : type.methods) {
            if (!method.name.equals("loadTexturesFromJson")
                    || !method.desc.equals("(" + LOCATION + ")Ljava/util/Map;")) continue;
            for (AbstractInsnNode insn : method.instructions) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.desc.equals("(" + LOCATION + ")Ljava/io/Reader;")
                        && ((call.owner.equals(type.name) && call.name.equals("getReaderForResource"))
                            || (call.owner.equals(OPTIONAL)
                                && call.name.equals("getReaderForTextureDefinition")))) {
                    call.owner = OPTIONAL;
                    call.name = "getReaderForTextureDefinition";
                    calls++;
                }
            }
        }
        if (calls != 1) throw new IllegalStateException("Expected one texture-definition reader: " + calls);
        write(type, output);
        System.out.println("Wired optional armor modifier definitions; required readers unchanged");
    }

    static void localFingerprint(JarFile jar, Path output) throws Exception {
        ClassNode type = read(jar, "c4/conarm/ConstructsArmory");
        int annotations = 0;
        for (AnnotationNode annotation : type.visibleAnnotations) {
            if (!annotation.desc.equals("Lnet/minecraftforge/fml/common/Mod;")) continue;
            for (int i = 0; i < annotation.values.size(); i += 2) {
                if (annotation.values.get(i).equals("certificateFingerprint")) {
                    // This locally modified artifact no longer carries the vendor's signature.
                    annotation.values.set(i + 1, "");
                    annotations++;
                }
            }
        }
        if (annotations != 1) throw new IllegalStateException("Missing ConArm fingerprint declaration");
        int levels = 0;
        for (MethodNode method : type.methods) {
            if (!method.name.equals("onFingerPrintViolation") || !method.desc.equals(
                    "(Lnet/minecraftforge/fml/common/event/FMLFingerprintViolationEvent;)V")) continue;
            for (AbstractInsnNode insn : method.instructions) {
                if (!(insn instanceof FieldInsnNode)) continue;
                FieldInsnNode field = (FieldInsnNode) insn;
                if (field.getOpcode() == Opcodes.GETSTATIC
                        && field.owner.equals("org/apache/logging/log4j/Level")
                        && (field.name.equals("ERROR") || field.name.equals("INFO"))) {
                    field.name = "INFO";
                    levels++;
                }
            }
        }
        if (levels != 1) throw new IllegalStateException("Unexpected fingerprint handler: " + levels);
        write(type, output);
        System.out.println("ConArm local artifact: no vendor fingerprint expectation; event diagnostic INFO");
    }

    public static void main(String[] args) throws Exception {
        try (JarFile tconstruct = new JarFile(args[0]); JarFile conarm = new JarFile(args[1])) {
            Path output = Paths.get(args[2]);
            patch(tconstruct, "slimeknights/tconstruct/library/client/model/MaterialModelLoader", output);
            patch(tconstruct, "slimeknights/tconstruct/library/client/model/ToolModelLoader", output);
            patch(conarm, "c4/conarm/client/utils/ArmorModelLoader", output);
            optionalArmorModels(tconstruct, output);
            localFingerprint(conarm, output);
        }
    }
}
