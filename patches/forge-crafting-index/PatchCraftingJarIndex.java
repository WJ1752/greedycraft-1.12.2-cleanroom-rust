import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

/** Two negative preflights, with all existing scan/reader/callback code retained. */
public final class PatchCraftingJarIndex implements Opcodes {
    private static final String OWNER = "net/minecraftforge/common/crafting/CraftingHelper";
    private static final String HELPER = "net/minecraftforge/common/crafting/CraftingJarIndex";
    private static final String MOD = "Lnet/minecraftforge/fml/common/ModContainer;";
    private static final String FIND = "(" + MOD + "Ljava/lang/String;Ljava/util/function/Function;"
            + "Ljava/util/function/BiFunction;ZZ)Z";
    private static final String FACTORIES = "(" + MOD + "Ljava/lang/String;[L" + OWNER + "$FactoryLoader;)V";
    private static final String ORIGINAL_LOAD = "gc112$loadRecipes";

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException("Unexpected CraftingHelper bytecode: " + message);
    }

    private static AbstractInsnNode next(AbstractInsnNode instruction) {
        do { instruction = instruction.getNext(); }
        while (instruction != null && instruction.getOpcode() < 0);
        require(instruction != null, "missing next opcode");
        return instruction;
    }

    private static MethodNode method(ClassNode type, String name, String descriptor) {
        MethodNode result = null;
        for (MethodNode method : type.methods) {
            if (method.name.equals(name) && method.desc.equals(descriptor)) {
                require(result == null, "duplicate method " + name);
                result = method;
            }
        }
        require(result != null, "missing method " + name);
        return result;
    }

    private static MethodInsnNode call(MethodNode method, String owner, String name) {
        MethodInsnNode result = null;
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode) {
                MethodInsnNode candidate = (MethodInsnNode) instruction;
                if (candidate.owner.equals(owner) && candidate.name.equals(name)) {
                    require(result == null, "multiple " + name + " calls");
                    result = candidate;
                }
            }
        }
        require(result != null, "missing call " + name);
        return result;
    }

    private static LabelNode missingRoot(MethodNode method, int slot) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof VarInsnNode && instruction.getOpcode() == ALOAD
                    && ((VarInsnNode) instruction).var == slot) {
                AbstractInsnNode branch = next(instruction);
                if (branch instanceof JumpInsnNode && branch.getOpcode() == IFNULL)
                    return ((JumpInsnNode) branch).label;
            }
        }
        throw new IllegalArgumentException("Missing original null-root exit");
    }

    private static void guard(MethodNode method, int sourceSlot, int rootSlot, String helper) {
        MethodInsnNode isFile = call(method, "java/io/File", "isFile");
        AbstractInsnNode branch = next(isFile);
        require(branch instanceof JumpInsnNode && branch.getOpcode() == IFEQ, "isFile branch");
        AbstractInsnNode first = next(branch);
        InsnList guard = new InsnList();
        guard.add(new VarInsnNode(ALOAD, sourceSlot));
        guard.add(new VarInsnNode(ALOAD, 1));
        guard.add(new MethodInsnNode(INVOKESTATIC, HELPER, helper,
                "(Ljava/io/File;Ljava/lang/String;)Z", false));
        // Reuse the existing exit and its frames/finally; defaultUnfound is never hardcoded.
        guard.add(new JumpInsnNode(IFEQ, missingRoot(method, rootSlot)));
        method.instructions.insertBefore(first, guard);
    }

    private static MethodNode lifecycle() {
        MethodNode method = new MethodNode(ASM9, ACC_PUBLIC | ACC_STATIC, "loadRecipes", "(Z)V", null, null);
        Label start = new Label();
        Label end = new Label();
        Label failed = new Label();
        method.visitCode();
        method.visitTryCatchBlock(start, end, failed, null);
        method.visitLabel(start);
        method.visitMethodInsn(INVOKESTATIC, HELPER, "begin", "()V", false);
        method.visitVarInsn(ILOAD, 0);
        method.visitMethodInsn(INVOKESTATIC, OWNER, ORIGINAL_LOAD, "(Z)V", false);
        method.visitLabel(end);
        method.visitMethodInsn(INVOKESTATIC, HELPER, "clear", "()V", false);
        method.visitInsn(RETURN);
        method.visitLabel(failed);
        method.visitFrame(F_SAME1, 0, null, 1, new Object[] {"java/lang/Throwable"});
        method.visitVarInsn(ASTORE, 1);
        method.visitMethodInsn(INVOKESTATIC, HELPER, "clear", "()V", false);
        method.visitVarInsn(ALOAD, 1);
        method.visitInsn(ATHROW);
        method.visitMaxs(1, 2);
        method.visitEnd();
        return method;
    }

    public static void main(String[] args) throws Exception {
        require(args.length == 2, "expected current.jar output-directory");
        final ClassReader reader;
        try (JarFile jar = new JarFile(args[0]);
                InputStream input = jar.getInputStream(jar.getJarEntry(OWNER + ".class"))) {
            reader = new ClassReader(input);
        }
        ClassNode original = new ClassNode();
        reader.accept(original, 0);
        for (MethodNode method : original.methods)
            require(!method.name.equals(ORIGINAL_LOAD), "already indexed");
        final MethodNode find = method(original, "findFiles", FIND);
        guard(find, 6, 9, "mayContain");
        final MethodNode factories = method(original, "loadFactories", FACTORIES);
        MethodInsnNode isFile = call(factories, "java/io/File", "isFile");
        InsnList saveSource = new InsnList();
        saveSource.add(new InsnNode(DUP));
        // Slot 6 is unused until the original BufferedReader scope, which overwrites it.
        saveSource.add(new VarInsnNode(ASTORE, 6));
        factories.instructions.insertBefore(isFile, saveSource);
        guard(factories, 6, 4, "mayContainFactories");
        final MethodNode lifecycle = lifecycle();
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(ASM9, writer) {
            private int loadCount;

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                    String signature, String[] exceptions) {
                if (name.equals("findFiles") && descriptor.equals(FIND)) {
                    find.accept(cv);
                    return null;
                }
                if (name.equals("loadFactories") && descriptor.equals(FACTORIES)) {
                    factories.accept(cv);
                    return null;
                }
                if (name.equals("loadRecipes") && descriptor.equals("(Z)V")) {
                    loadCount++;
                    name = ORIGINAL_LOAD;
                }
                return super.visitMethod(access, name, descriptor, signature, exceptions);
            }

            @Override
            public void visitEnd() {
                require(loadCount == 1, "one loadRecipes lifecycle entry point");
                lifecycle.accept(cv);
                super.visitEnd();
            }
        }, 0);
        byte[] bytes = writer.toByteArray();
        ClassNode emitted = new ClassNode();
        new ClassReader(bytes).accept(emitted, 0);
        require(emitted.version == original.version, "class version changed");
        for (MethodNode method : emitted.methods)
            new Analyzer<org.objectweb.asm.tree.analysis.BasicValue>(new BasicVerifier())
                    .analyze(emitted.name, method);
        Path output = Paths.get(args[1]).resolve(OWNER + ".class");
        Files.createDirectories(output.getParent());
        Files.write(output, bytes);
        System.out.println("Patched CraftingHelper: 2 guards + recipe lifecycle cleanup; ASM BasicVerifier passed");
    }
}
