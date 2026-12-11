import java.nio.file.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Changes only the two cache integration methods, retaining all other method bytes. */
public final class PatchClassCache implements Opcodes {
    static final String BOOT = "top/outlands/foundation/boot/";
    static final String LOADER = BOOT + "ActualClassLoader";
    static final String CACHE = BOOT + "TransformedClassCache";
    static final String DELEGATE = "top/outlands/foundation/TransformerDelegate";
    static final String TRANSFORM = "(Ljava/lang/String;Ljava/lang/String;[B)[B";
    static final String FIND = "(Ljava/lang/String;)Ljava/lang/Class;";
    static final String RECORD = "(Ljava/lang/String;Ljava/lang/String;Ljava/security/CodeSource;Ljava/util/jar/Manifest;[B)V";

    static AbstractInsnNode previous(AbstractInsnNode n) {
        do { n = n.getPrevious(); } while (n != null && n.getOpcode() < 0);
        return n;
    }

    static boolean local(AbstractInsnNode n, int opcode, int slot) {
        return n instanceof VarInsnNode v && v.getOpcode() == opcode && v.var == slot;
    }

    static void patch(String owner, MethodNode m) {
        if (owner.equals(DELEGATE)) {
            m.instructions.clear();
            m.tryCatchBlocks.clear();
            if (m.localVariables != null) m.localVariables.clear();
            m.visibleLocalVariableAnnotations = null;
            m.invisibleLocalVariableAnnotations = null;
            // Interface casts stay in LaunchClassLoader; only Object crosses into the cache.
            InsnList ins = m.instructions;
            String transformer = "net/minecraft/launchwrapper/IClassTransformer";
            ins.add(new FieldInsnNode(GETSTATIC, BOOT + "TransformerHolder", "transformers", "Ljava/util/List;"));
            ins.add(new VarInsnNode(ASTORE, 3));
            ins.add(new VarInsnNode(ALOAD, 3));
            ins.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/List", "size", "()I", true));
            ins.add(new VarInsnNode(ISTORE, 4));
            ins.add(new VarInsnNode(ILOAD, 4));
            ins.add(new VarInsnNode(ALOAD, 1));
            ins.add(new VarInsnNode(ALOAD, 2));
            ins.add(new MethodInsnNode(INVOKESTATIC, CACHE, "beginTransform", "(ILjava/lang/String;[B)Z", false));
            ins.add(new VarInsnNode(ISTORE, 5));
            ins.add(new VarInsnNode(ILOAD, 5));
            ins.add(new VarInsnNode(ISTORE, 9));
            ins.add(new InsnNode(ICONST_0));
            ins.add(new VarInsnNode(ISTORE, 6));
            LabelNode loop = new LabelNode(), next = new LabelNode(), done = new LabelNode(), rejected = new LabelNode(), finish = new LabelNode();
            Object[] locals = {"java/lang/String", "java/lang/String", "[B", "java/util/List", INTEGER, INTEGER, INTEGER, TOP, TOP, INTEGER};
            ins.add(loop);
            ins.add(new FrameNode(F_NEW, locals.length, locals, 0, new Object[]{}));
            ins.add(new VarInsnNode(ILOAD, 6));
            ins.add(new VarInsnNode(ILOAD, 4));
            ins.add(new JumpInsnNode(IF_ICMPGE, done));
            ins.add(new VarInsnNode(ALOAD, 3));
            ins.add(new VarInsnNode(ILOAD, 6));
            ins.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/List", "get", "(I)Ljava/lang/Object;", true));
            ins.add(new TypeInsnNode(CHECKCAST, transformer));
            ins.add(new VarInsnNode(ASTORE, 7));
            for (int slot : new int[]{7, 0, 1, 2}) ins.add(new VarInsnNode(ALOAD, slot));
            ins.add(new MethodInsnNode(INVOKEINTERFACE, transformer, "transform", TRANSFORM, true));
            ins.add(new VarInsnNode(ASTORE, 8));
            // Count later disqualifiers even after the first rejection.
            ins.add(new VarInsnNode(ILOAD, 9));
            ins.add(new JumpInsnNode(IFEQ, next));
            ins.add(new VarInsnNode(ALOAD, 8));
            ins.add(new VarInsnNode(ALOAD, 2));
            ins.add(new JumpInsnNode(IF_ACMPEQ, next));
            ins.add(new VarInsnNode(ALOAD, 7));
            ins.add(new MethodInsnNode(INVOKESTATIC, CACHE, "checkPureTransformer", "(Ljava/lang/Object;)Z", false));
            ins.add(new VarInsnNode(ILOAD, 5));
            ins.add(new InsnNode(IAND));
            ins.add(new VarInsnNode(ISTORE, 5));
            ins.add(next);
            Object[] nextLocals = locals.clone(); nextLocals[7] = transformer; nextLocals[8] = "[B";
            ins.add(new FrameNode(F_NEW, nextLocals.length, nextLocals, 0, new Object[]{}));
            ins.add(new VarInsnNode(ALOAD, 8));
            ins.add(new VarInsnNode(ASTORE, 2));
            ins.add(new IincInsnNode(6, 1));
            ins.add(new JumpInsnNode(GOTO, loop));
            ins.add(done);
            ins.add(new FrameNode(F_NEW, locals.length, locals, 0, new Object[]{}));
            ins.add(new VarInsnNode(ILOAD, 5));
            ins.add(new JumpInsnNode(IFEQ, rejected));
            ins.add(new VarInsnNode(ALOAD, 2));
            ins.add(new JumpInsnNode(IFNULL, rejected));
            ins.add(new InsnNode(ICONST_1));
            ins.add(new JumpInsnNode(GOTO, finish));
            ins.add(rejected);
            ins.add(new FrameNode(F_NEW, locals.length, locals, 0, new Object[]{}));
            ins.add(new InsnNode(ICONST_0));
            ins.add(finish);
            ins.add(new FrameNode(F_NEW, locals.length, locals, 1, new Object[]{INTEGER}));
            ins.add(new VarInsnNode(ALOAD, 1));
            ins.add(new InsnNode(SWAP));
            ins.add(new MethodInsnNode(INVOKESTATIC, CACHE, "endTransform", "(Ljava/lang/String;Z)V", false));
            ins.add(new VarInsnNode(ALOAD, 2));
            ins.add(new InsnNode(ARETURN));
            return;
        }
        int playback = 0, recording = 0;
        for (AbstractInsnNode n : m.instructions.toArray()) {
            if (!(n instanceof MethodInsnNode call)) continue;
            if (playback == 0 && call.getOpcode() == INVOKEVIRTUAL && call.owner.equals(LOADER)
                    && call.name.equals("transformName") && call.desc.equals("(Ljava/lang/String;)Ljava/lang/String;")) {
                AbstractInsnNode name = previous(n), self = previous(name), store = previous(self), zero = previous(store);
                if (!local(name, ALOAD, 1) || !local(self, ALOAD, 0) || !local(store, ISTORE, 3)
                        || zero.getOpcode() != ICONST_0) throw new IllegalStateException("Playback anchor changed");
                AbstractInsnNode frame = zero.getPrevious();
                while (frame != null && !(frame instanceof FrameNode)) frame = frame.getPrevious();
                if (!(frame instanceof FrameNode f) || f.type != F_NEW || f.local.size() != 2
                        || !f.local.get(0).equals(LOADER) || !f.local.get(1).equals("java/lang/String")
                        || !f.stack.isEmpty()) throw new IllegalStateException("Playback frame changed");
                LabelNode miss = new LabelNode();
                InsnList hook = new InsnList();
                hook.add(new VarInsnNode(ALOAD, 0));
                hook.add(new VarInsnNode(ALOAD, 1));
                hook.add(new MethodInsnNode(INVOKESTATIC, CACHE, "tryLoad", "(L" + LOADER + ";Ljava/lang/String;)Ljava/lang/Class;", false));
                hook.add(new InsnNode(DUP));
                hook.add(new JumpInsnNode(IFNULL, miss));
                hook.add(new InsnNode(ARETURN));
                hook.add(miss);
                hook.add(new FrameNode(F_NEW, 2, new Object[]{LOADER, "java/lang/String"},
                        1, new Object[]{"java/lang/Class"}));
                hook.add(new InsnNode(POP));
                m.instructions.insertBefore(zero, hook);
                playback++;
            }
            if (call.getOpcode() == INVOKEINTERFACE && call.owner.equals("java/util/Map")
                    && call.name.equals("put") && call.desc.equals("(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")
                    && local(previous(n), ALOAD, 15) && local(previous(previous(n)), ALOAD, 4)) {
                AbstractInsnNode field = previous(previous(previous(n)));
                if (!(field instanceof FieldInsnNode f) || !f.owner.equals(LOADER) || !f.name.equals("cachedClasses")
                        || n.getNext().getOpcode() != POP) throw new IllegalStateException("Recording anchor changed");
                InsnList hook = new InsnList();
                for (int slot : new int[]{1, 4, 14, 11, 2}) hook.add(new VarInsnNode(ALOAD, slot));
                hook.add(new MethodInsnNode(INVOKESTATIC, CACHE, "record", RECORD, false));
                m.instructions.insert(n.getNext(), hook);
                recording++;
            }
        }
        if (playback != 1 || recording != 1) throw new IllegalStateException("Expected one playback and recording hook");
    }

    static byte[] transform(byte[] original) {
        ClassReader reader = new ClassReader(original);
        String owner = reader.getClassName();
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        int[] changed = {0};
        reader.accept(new ClassVisitor(ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                MethodVisitor target = super.visitMethod(access, name, desc, signature, exceptions);
                boolean selected = owner.equals(LOADER) && name.equals("findClass") && desc.equals(FIND)
                        || owner.equals(DELEGATE) && name.equals("lambda$fillTransformerHolder$1") && desc.equals(TRANSFORM);
                if (!selected) return target;
                changed[0]++;
                return new MethodNode(ASM9, access, name, desc, signature, exceptions) {
                    @Override public void visitEnd() {
                        patch(owner, this);
                        accept(target);
                    }
                };
            }
        }, ClassReader.EXPAND_FRAMES);
        if (changed[0] != 1) throw new IllegalStateException("Expected exactly one changed method in " + owner);
        return writer.toByteArray();
    }

    static int verify(byte[] bytes) throws Exception {
        ClassNode c = new ClassNode();
        new ClassReader(bytes).accept(c, ClassReader.EXPAND_FRAMES);
        int count = 0;
        for (MethodNode m : c.methods) if ((m.access & (ACC_ABSTRACT | ACC_NATIVE)) == 0) {
            new Analyzer<>(new BasicVerifier()).analyze(c.name, m);
            count++;
        }
        return count;
    }

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[1]);
        try (JarFile jar = new JarFile(args[0])) {
            for (String owner : args.length > 2 && args[2].equals("delegate-only")
                    ? new String[]{DELEGATE} : new String[]{LOADER, DELEGATE}) {
                byte[] bytes = transform(jar.getInputStream(jar.getJarEntry(owner + ".class")).readAllBytes());
                int count = verify(bytes);
                Path target = out.resolve(owner + ".class");
                Files.createDirectories(target.getParent());
                Files.write(target, bytes);
                System.out.println("PASS patched " + owner + " BasicVerifier methods=" + count);
            }
        }
    }
}
