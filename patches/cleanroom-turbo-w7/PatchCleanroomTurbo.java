import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

public final class PatchCleanroomTurbo {
    static final String REMAPPER = "net/minecraftforge/fml/common/asm/transformers/deobf/FMLDeobfuscatingRemapper";
    static final String REGISTRY = "net/minecraftforge/registries/ForgeRegistry";
    static final String CALLBACK = "net/minecraftforge/registries/GameData$BlockCallbacks";
    static final String ANIMATION = "net/minecraftforge/client/model/animation/ModelBlockAnimation";
    static final String WRAPPER = "net/minecraftforge/client/model/ModelLoader$VanillaModelWrapper";
    static final String BIMAP = "com/google/common/collect/BiMap";
    static final String CACHE = "net/minecraftforge/registries/IdentityCachedBiMap";
    static byte[] write(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
    static MethodNode method(ClassNode node, String name, String desc) {
        for (MethodNode method : node.methods)
            if (method.name.equals(name) && (desc == null || method.desc.equals(desc))) return method;
        throw new IllegalStateException("missing method " + node.name + '.' + name + desc);
    }
    static void verify(ClassNode node) throws Exception {
        for (MethodNode method : node.methods)
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
    }
    static void patchRemapper(ClassNode node) {
        MethodNode map = method(node, "map", "(Ljava/lang/String;)Ljava/lang/String;");
        map.instructions.clear();
        map.tryCatchBlocks.clear();
        map.localVariables = null;
        map.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        map.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, REMAPPER, "classNameBiMap", "L" + BIMAP + ";"));
        map.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        map.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                "net/minecraftforge/fml/common/asm/transformers/deobf/RemapperFastPrefix", "mapFast",
                "(L" + BIMAP + ";Ljava/lang/String;)Ljava/lang/String;", false));
        map.instructions.add(new InsnNode(Opcodes.ARETURN));
    }
    static void wrapAfter(MethodNode method, AbstractInsnNode target) {
        method.instructions.insert(target, new MethodInsnNode(Opcodes.INVOKESTATIC, CACHE, "wrap",
                "(L" + BIMAP + ";)L" + BIMAP + ";", false));
    }
    static void patchRegistry(ClassNode node) {
        MethodNode init = method(node, "<init>", null);
        int wrapped = 0;
        for (AbstractInsnNode insn = init.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode) {
                FieldInsnNode field = (FieldInsnNode) insn;
                if (field.getOpcode() == Opcodes.PUTFIELD && field.owner.equals(REGISTRY)
                        && (field.name.equals("ids") || field.name.equals("names"))) {
                    AbstractInsnNode previous = insn.getPrevious();
                    while (previous != null && previous.getOpcode() < 0) previous = previous.getPrevious();
                    if (!(previous instanceof MethodInsnNode)
                            || !((MethodInsnNode) previous).owner.equals("com/google/common/collect/HashBiMap"))
                        throw new IllegalStateException("unexpected registry map initializer: " + field.name);
                    wrapAfter(init, previous);
                    wrapped++;
                }
            }
        }
        if (wrapped != 2) throw new IllegalStateException("expected two registry maps, found " + wrapped);
    }
    static void patchBlockCallbacks(ClassNode node) {
        MethodNode onCreate = method(node, "onCreate", null);
        AbstractInsnNode setSlave = null;
        for (AbstractInsnNode insn = onCreate.instructions.getFirst(); insn != null; insn = insn.getNext())
            if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).name.equals("setSlaveMap")) setSlave = insn;
        if (setSlave == null) throw new IllegalStateException("missing setSlaveMap");
        AbstractInsnNode create = setSlave.getPrevious();
        while (create != null && create.getOpcode() < 0) create = create.getPrevious();
        if (!(create instanceof MethodInsnNode) || !((MethodInsnNode) create).owner.equals("com/google/common/collect/HashBiMap"))
            throw new IllegalStateException("unexpected BLOCK_TO_ITEM initializer");
        wrapAfter(onCreate, create);
    }
    static void patchAnimation(ClassNode node) {
        FieldNode field = null;
        for (FieldNode candidate : node.fields)
            if (candidate.name.equals("defaultModelBlockAnimation")
                    && candidate.desc.equals("L" + ANIMATION + ";")) field = candidate;
        if (field == null || (field.access & Opcodes.ACC_PRIVATE) == 0)
            throw new IllegalStateException("unexpected default animation field");
        field.access = (field.access & ~Opcodes.ACC_PRIVATE) | Opcodes.ACC_PUBLIC;
    }
    static void patchModelWrapper(ClassNode node) {
        MethodNode bake = method(node, "bakeNormal", null);
        TypeInsnNode allocation = null;
        for (AbstractInsnNode insn = bake.instructions.getFirst(); insn != null; insn = insn.getNext())
            if (insn instanceof TypeInsnNode && insn.getOpcode() == Opcodes.NEW
                    && ((TypeInsnNode) insn).desc.equals("net/minecraftforge/client/model/ModelLoader$VanillaModelWrapper$1")) {
                allocation = (TypeInsnNode) insn;
                break;
            }
        if (allocation == null) throw new IllegalStateException("missing vanilla animated wrapper allocation");
        LabelNode original = new LabelNode();
        LabelNode checkChanceCubes = new LabelNode();
        LabelNode fastPath = new LabelNode();
        InsnList fast = new InsnList();
        fast.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fast.add(new FieldInsnNode(Opcodes.GETFIELD, WRAPPER, "animation", "L" + ANIMATION + ";"));
        fast.add(new FieldInsnNode(Opcodes.GETSTATIC, ANIMATION, "defaultModelBlockAnimation", "L" + ANIMATION + ";"));
        fast.add(new JumpInsnNode(Opcodes.IF_ACMPNE, original));
        fast.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fast.add(new FieldInsnNode(Opcodes.GETFIELD, WRAPPER, "location", "Lnf;"));
        fast.add(new JumpInsnNode(Opcodes.IFNONNULL, checkChanceCubes));
        fast.add(new JumpInsnNode(Opcodes.GOTO, fastPath));
        fast.add(checkChanceCubes);
        fast.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        fast.add(new LdcInsnNode("chancecubes"));
        fast.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fast.add(new FieldInsnNode(Opcodes.GETFIELD, WRAPPER, "location", "Lnf;"));
        fast.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "nf", "b", "()Ljava/lang/String;", false));
        fast.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z", false));
        fast.add(new JumpInsnNode(Opcodes.IFNE, original));
        fast.add(fastPath);
        fast.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        fast.add(new TypeInsnNode(Opcodes.NEW, "net/minecraftforge/client/model/PerspectiveMapWrapper"));
        fast.add(new InsnNode(Opcodes.DUP));
        fast.add(new VarInsnNode(Opcodes.ALOAD, 10));
        fast.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "cgf$a", "b", "()Lcfy;", false));
        fast.add(new VarInsnNode(Opcodes.ALOAD, 2));
        fast.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "net/minecraftforge/client/model/PerspectiveMapWrapper",
                "<init>", "(Lcfy;Lnet/minecraftforge/common/model/IModelState;)V", false));
        fast.add(new InsnNode(Opcodes.ARETURN));
        fast.add(original);
        fast.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        bake.instructions.insertBefore(allocation, fast);
    }
    static void patch(JarFile jar, Path output) throws Exception {
        String[] names = { REMAPPER, REGISTRY, CALLBACK, ANIMATION, WRAPPER };
        for (String name : names) {
            ClassNode node = read(jar, name);
            if (name.equals(REMAPPER)) patchRemapper(node);
            else if (name.equals(REGISTRY)) patchRegistry(node);
            else if (name.equals(CALLBACK)) patchBlockCallbacks(node);
            else if (name.equals(ANIMATION)) patchAnimation(node);
            else patchModelWrapper(node);
            verify(node);
            Path file = output.resolve(name + ".class");
            Files.createDirectories(file.getParent());
            Files.write(file, write(node));
        }
    }
    static ClassNode read(JarFile jar, String name) throws Exception {
        ClassNode c = new ClassNode();
        new ClassReader(jar.getInputStream(jar.getJarEntry(name + ".class"))).accept(c, 0);
        return c;
    }
    public static void main(String[] args) throws Exception {
        if (args[0].equals("--patch")) {
            try (JarFile jar = new JarFile(args[1])) { patch(jar, Paths.get(args[2])); }
            return;
        }
        if (args[0].equals("--members")) {
            try (JarFile jar = new JarFile(args[1])) {
                for (int i = 2; i < args.length; i++) {
                    ClassNode c = read(jar, args[i]);
                    System.out.println("CLASS " + c.name);
                    for (FieldNode f : c.fields) System.out.println("FIELD " + f.name + " " + f.desc);
                    for (MethodNode m : c.methods) System.out.println("METHOD " + m.name + m.desc);
                }
            }
            return;
        }
        if (args[0].equals("--inspect")) {
            try (JarFile jar = new JarFile(args[1])) {
                for (String name : Arrays.asList(REMAPPER, REGISTRY, CALLBACK, ANIMATION, WRAPPER)) {
                    ClassNode c = read(jar, name);
                    System.out.println("CLASS " + name);
                    for (FieldNode f : c.fields) if (name.equals(ANIMATION) || name.equals(WRAPPER) || f.name.equals("classNameBiMap")) System.out.println("FIELD " + f.access + " " + f.name + " " + f.desc);
                    for (MethodNode m : c.methods) if ((name.equals(REMAPPER) && m.name.equals("map")) || (name.equals(REGISTRY) && m.name.equals("<init>")) || (name.equals(CALLBACK) && m.name.equals("onCreate")) || (name.equals(WRAPPER) && m.name.equals("bakeNormal"))) {
                        System.out.println("METHOD " + m.name + m.desc + " locals=" + m.maxLocals);
                        int index = 0;
                        for (AbstractInsnNode i : m.instructions) {
                            String s = i.getClass().getSimpleName() + " " + i.getOpcode();
                            if (i instanceof FieldInsnNode) {FieldInsnNode f = (FieldInsnNode)i; s += " " + f.owner + "." + f.name + f.desc;}
                            if (i instanceof MethodInsnNode) {MethodInsnNode f = (MethodInsnNode)i; s += " " + f.owner + "." + f.name + f.desc;}
                            if (i instanceof VarInsnNode) s += " var=" + ((VarInsnNode)i).var;
                            if (i instanceof TypeInsnNode) s += " " + ((TypeInsnNode)i).desc;
                            if (i instanceof LdcInsnNode) s += " " + ((LdcInsnNode)i).cst;
                            System.out.println((index++) + " " + s);
                        }
                        if(m.localVariables != null) for(LocalVariableNode l:m.localVariables) System.out.println("LOCAL "+l.index+" "+l.name+" "+l.desc);
                    }
                }
            }
            return;
        }
        throw new UnsupportedOperationException("Patch implementation follows inspection");
    }
}
