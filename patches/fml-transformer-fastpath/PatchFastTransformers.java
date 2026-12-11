import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

/** Patches only the three pinned transformer entry points; retains their original implementations. */
public final class PatchFastTransformers implements Opcodes {
    private static final String PACKAGE = "net/minecraftforge/fml/common/asm/transformers/";
    private static final String HELPER = PACKAGE + "FastTransformerGuards";
    private static final String TRANSFORM_DESC = "(Ljava/lang/String;Ljava/lang/String;[B)[B";
    private static final String ORIGINAL = "gc112$originalTransform";
    private static final Map<String, String> INPUTS = new LinkedHashMap<>();

    static {
        INPUTS.put("DeobfuscationTransformer",
                "6429827ce9ec51c477bda8eb5e73c938a90bed963c1eeeedabebb05767fb0190");
        INPUTS.put("EventSubscriptionTransformer",
                "3be2bb02c00e2769f13ac8408290afe4918370347b1450b8fd0035fe0dfd4b46");
        INPUTS.put("SideTransformer",
                "53e75fc567f9164987ced375780427b48ea0e2bba2c8d82f067e2fd7e1972a72");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException("Unexpected transformer bytecode: " + message);
    }

    private static AbstractInsnNode previous(AbstractInsnNode instruction) {
        do {
            instruction = instruction.getPrevious();
        } while (instruction != null && instruction.getOpcode() < 0);
        require(instruction != null, "missing preceding instruction");
        return instruction;
    }

    private static AbstractInsnNode next(AbstractInsnNode instruction) {
        do {
            instruction = instruction.getNext();
        } while (instruction != null && instruction.getOpcode() < 0);
        require(instruction != null, "missing following instruction");
        return instruction;
    }

    private static boolean local(AbstractInsnNode instruction, int opcode, int slot) {
        return instruction instanceof VarInsnNode variable
                && variable.getOpcode() == opcode && variable.var == slot;
    }

    private static boolean call(AbstractInsnNode instruction, int opcode, String owner,
            String name, String descriptor) {
        return instruction instanceof MethodInsnNode method && method.getOpcode() == opcode
                && method.owner.equals(owner) && method.name.equals(name) && method.desc.equals(descriptor);
    }

    private static MethodInsnNode helper(String name, String descriptor) {
        return new MethodInsnNode(INVOKESTATIC, HELPER, name, descriptor, false);
    }

    private static MethodNode copy(MethodNode original) {
        MethodNode copy = new MethodNode(ASM9, original.access, original.name, original.desc,
                original.signature, original.exceptions.toArray(String[]::new));
        original.accept(copy);
        return copy;
    }

    private static void patchDeobfuscation(String owner, MethodNode method) {
        TypeInsnNode reader = null;
        for (var instruction : method.instructions) {
            if (instruction instanceof TypeInsnNode type && type.getOpcode() == NEW
                    && type.desc.equals("org/objectweb/asm/ClassReader")) {
                require(reader == null, "multiple deobfuscation readers");
                reader = type;
            }
        }
        require(reader != null, "missing deobfuscation reader");
        var shouldTransform = JeiFoamPatchIO.call(method, owner, "shouldTransform");
        require(method.instructions.indexOf(shouldTransform) < method.instructions.indexOf(reader),
                "shouldTransform must precede the guard");
        require(next(shouldTransform) instanceof JumpInsnNode branch && branch.getOpcode() == IFNE,
                "shouldTransform early return");
        require(previous(reader).getOpcode() == ARETURN, "deobfuscation early returns");

        // Insert after the existing null and name checks. No new locals or hierarchy-dependent frames.
        LabelNode transform = new LabelNode();
        InsnList guard = new InsnList();
        guard.add(new VarInsnNode(ALOAD, 0));
        guard.add(new FieldInsnNode(GETFIELD, owner, "deobfuscatedEnvironment", "Z"));
        guard.add(new JumpInsnNode(IFNE, transform));
        guard.add(new FieldInsnNode(GETSTATIC, owner, "RECALC_FRAMES", "Z"));
        guard.add(new JumpInsnNode(IFNE, transform));
        guard.add(new VarInsnNode(ALOAD, 3));
        guard.add(helper("canSkipDeobfuscation", "([B)Z"));
        guard.add(new JumpInsnNode(IFEQ, transform));
        guard.add(new VarInsnNode(ALOAD, 3));
        guard.add(new InsnNode(ARETURN));
        guard.add(transform);
        guard.add(new FrameNode(F_SAME, 0, null, 0, null));
        method.instructions.insertBefore(reader, guard);
    }

    private static void patchEvents(MethodNode method) {
        var assignable = JeiFoamPatchIO.call(method, "java/lang/Class", "isAssignableFrom");
        AbstractInsnNode[] loading = new AbstractInsnNode[12];
        loading[11] = assignable;
        for (int i = 10; i >= 0; i--) loading[i] = previous(loading[i + 1]);
        require(local(loading[0], ALOAD, 0)
                && call(loading[1], INVOKEVIRTUAL, "java/lang/Object", "getClass", "()Ljava/lang/Class;")
                && call(loading[2], INVOKEVIRTUAL, "java/lang/Class", "getClassLoader",
                        "()Ljava/lang/ClassLoader;"), "event transformer defining loader");
        require(local(loading[3], ALOAD, 5)
                && loading[4] instanceof IntInsnNode slash && slash.getOpcode() == BIPUSH && slash.operand == '/'
                && loading[5] instanceof IntInsnNode dot && dot.getOpcode() == BIPUSH && dot.operand == '.'
                && call(loading[6], INVOKEVIRTUAL, "java/lang/String", "replace", "(CC)Ljava/lang/String;")
                && call(loading[7], INVOKEVIRTUAL, "java/lang/ClassLoader", "loadClass",
                        "(Ljava/lang/String;)Ljava/lang/Class;"), "event superclass loading");
        require(local(loading[8], ASTORE, 6) && loading[9] instanceof LdcInsnNode event
                && Type.getObjectType("net/minecraftforge/fml/common/eventhandler/Event").equals(event.cst)
                && local(loading[10], ALOAD, 6)
                && assignable.desc.equals("(Ljava/lang/Class;)Z"), "event assignability test");
        require(method.tryCatchBlocks.stream().anyMatch(block ->
                "java/lang/ClassNotFoundException".equals(block.type)
                        && method.instructions.indexOf(block.start) < method.instructions.indexOf(loading[0])
                        && method.instructions.indexOf(block.end) > method.instructions.indexOf(assignable)),
                "event ClassNotFoundException boundary");

        // Keep this.getClass().getClassLoader(), the Event root exemption, and both original catches.
        InsnList guard = new InsnList();
        guard.add(new VarInsnNode(ALOAD, 5));
        guard.add(new VarInsnNode(ALOAD, 0));
        guard.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/Object", "getClass", "()Ljava/lang/Class;", false));
        guard.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/Class", "getClassLoader",
                "()Ljava/lang/ClassLoader;", false));
        guard.add(helper("isEventSuper", "(Ljava/lang/String;Ljava/lang/ClassLoader;)Z"));
        method.instructions.insertBefore(loading[0], guard);
        for (var instruction : loading) method.instructions.remove(instruction);
        method.localVariables.removeIf(variable -> variable.index == 6 && variable.name.equals("parent"));
    }

    private static void patchSide(String owner, MethodNode method) {
        var contains = JeiFoamPatchIO.call(method, "java/lang/String", "contains");
        AbstractInsnNode[] check = new AbstractInsnNode[7];
        check[6] = contains;
        for (int i = 5; i >= 0; i--) check[i] = previous(check[i + 1]);
        require(check[0] instanceof TypeInsnNode string && string.getOpcode() == NEW
                && string.desc.equals("java/lang/String") && check[1].getOpcode() == DUP
                && local(check[2], ALOAD, 3), "SideOnly string allocation");
        require(check[3] instanceof FieldInsnNode charset && charset.getOpcode() == GETSTATIC
                && charset.owner.equals("java/nio/charset/StandardCharsets")
                && charset.name.equals("ISO_8859_1")
                && call(check[4], INVOKESPECIAL, "java/lang/String", "<init>",
                        "([BLjava/nio/charset/Charset;)V")
                && check[5] instanceof LdcInsnNode annotation
                && annotation.cst.equals("Lnet/minecraftforge/fml/relauncher/SideOnly;")
                && contains.desc.equals("(Ljava/lang/CharSequence;)Z"), "SideOnly descriptor check");
        require(next(contains) instanceof JumpInsnNode branch && branch.getOpcode() == IFNE,
                "SideOnly early return branch");
        var branch = (JumpInsnNode) next(contains);
        InsnList guard = new InsnList();
        guard.add(new VarInsnNode(ALOAD, 3));
        guard.add(new FieldInsnNode(GETSTATIC, owner, "SIDE", "Ljava/lang/String;"));
        guard.add(helper("sideUnchanged", "([BLjava/lang/String;)Z"));
        method.instructions.insertBefore(check[0], guard);
        for (var instruction : check) method.instructions.remove(instruction);
        branch.setOpcode(IFEQ);
    }

    private static byte[] emit(byte[] original, MethodNode patched) throws Exception {
        ClassReader reader = new ClassReader(original);
        // Seeding with the original pool also lets ASM copy untouched method attributes verbatim.
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(ASM9, writer) {
            private int originals;

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                    String signature, String[] exceptions) {
                if (name.equals("transform") && descriptor.equals(TRANSFORM_DESC)) {
                    originals++;
                    require((access & ACC_PUBLIC) != 0, "original transform must be public");
                    name = ORIGINAL;
                }
                return super.visitMethod(access, name, descriptor, signature, exceptions);
            }

            @Override
            public void visitEnd() {
                require(originals == 1, "exactly one original transform");
                patched.accept(cv);
                super.visitEnd();
            }
        }, 0);
        byte[] bytes = writer.toByteArray();
        ClassNode emitted = new ClassNode();
        new ClassReader(bytes).accept(emitted, 0);
        require(emitted.version == V25, "preserve classfile major 69");
        for (MethodNode method : emitted.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(emitted.name, method);
        }
        return bytes;
    }

    private static final class VerificationLoader extends URLClassLoader {
        private VerificationLoader(URL[] urls) {
            super(urls, ClassLoader.getPlatformClassLoader());
        }

        private Class<?> verify(String name) throws ClassNotFoundException {
            Class<?> type = loadClass(name);
            resolveClass(type);
            type.getDeclaredMethods();
            return type;
        }
    }

    private static void verifyLoad(Path candidate, Path runtimeClasspath) throws Exception {
        var urls = new ArrayList<URL>();
        urls.add(candidate.toUri().toURL());
        for (String line : Files.readAllLines(runtimeClasspath)) {
            if (!line.isBlank()) urls.add(Path.of(line).toUri().toURL());
        }
        try (var loader = new VerificationLoader(urls.toArray(URL[]::new))) {
            for (String name : INPUTS.keySet()) {
                Class<?> type = loader.verify((PACKAGE + name).replace('/', '.'));
                for (String method : new String[] {"transform", ORIGINAL}) {
                    var entry = type.getDeclaredMethod(method, String.class, String.class, byte[].class);
                    require(Modifier.isPublic(entry.getModifiers()) && entry.getReturnType() == byte[].class,
                            "public transform signature " + name + "." + method);
                }
            }
            Class<?> helper = loader.verify(HELPER.replace('/', '.'));
            var skip = helper.getDeclaredMethod("canSkipDeobfuscation", byte[].class);
            var side = helper.getDeclaredMethod("sideUnchanged", byte[].class, String.class);
            var event = helper.getDeclaredMethod("isEventSuper", String.class, ClassLoader.class);
            for (var method : new java.lang.reflect.Method[] {skip, side, event}) {
                require(Modifier.isPublic(method.getModifiers()) && Modifier.isStatic(method.getModifiers())
                        && method.getReturnType() == boolean.class, "helper signature " + method.getName());
            }
        }
        System.out.println("JVM -Xverify:all loaded 3 transformers and helper without class initialization");
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 3 && args[0].equals("--verify")) {
            verifyLoad(Path.of(args[1]), Path.of(args[2]));
            return;
        }
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: PatchFastTransformers <input.jar> <output-directory>"
                    + " | --verify <candidate.jar> <runtime-classpath.txt>");
        }
        Path output = Path.of(args[1]);
        Map<String, byte[]> replacements = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(args[0])) {
            require(jar.getJarEntry(HELPER + ".class") == null,
                    "input already contains FastTransformerGuards; rebuild from the pinned baseline");
            for (var input : INPUTS.entrySet()) {
                String owner = PACKAGE + input.getKey();
                byte[] original;
                var entry = jar.getJarEntry(owner + ".class");
                require(entry != null, "missing " + owner);
                try (var stream = jar.getInputStream(entry)) {
                    original = stream.readAllBytes();
                }
                String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original));
                require(input.getValue().equals(hash), "unknown or already patched " + owner
                        + " (SHA-256 " + hash + "), expected " + input.getValue());
                ClassNode type = JeiFoamPatchIO.read(jar, owner);
                require(type.version == V25 && type.name.equals(owner), "pinned Java 25 transformer");
                require(type.methods.stream().noneMatch(method -> method.name.equals(ORIGINAL)),
                        "input already has " + ORIGINAL);
                MethodNode patched = copy(JeiFoamPatchIO.method(type, "transform", TRANSFORM_DESC));
                switch (input.getKey()) {
                    case "DeobfuscationTransformer" -> patchDeobfuscation(owner, patched);
                    case "EventSubscriptionTransformer" -> patchEvents(patched);
                    case "SideTransformer" -> patchSide(owner, patched);
                    default -> throw new AssertionError(input.getKey());
                }
                replacements.put(owner + ".class", emit(original, patched));
            }
        }
        for (var replacement : replacements.entrySet()) {
            Path file = output.resolve(replacement.getKey());
            Files.createDirectories(file.getParent());
            Files.write(file, replacement.getValue());
        }
        System.out.println("Patched 3 transformers; preserved 3 original transforms; ASM BasicVerifier passed");
    }
}
