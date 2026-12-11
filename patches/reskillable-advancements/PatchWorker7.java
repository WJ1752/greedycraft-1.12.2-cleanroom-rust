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

/** Offline, shape-checked edits to the two existing entry points. */
public final class PatchWorker7 {
    public static void main(String[] args) throws Exception {
        String name = args[0].equals("reskillable")
                ? "codersafterdark/reskillable/base/asm/LoadingPlugin"
                : "amerifrance/guideapi/page/PageIRecipe";
        ClassNode type = new ClassNode();
        try (JarFile jar = new JarFile(args[1])) {
            new ClassReader(jar.getInputStream(jar.getJarEntry(name + ".class"))).accept(type, 0);
        }
        if (args[0].equals("reskillable")) patchPlugin(type);
        else patchGuide(type);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        byte[] bytes = writer.toByteArray();
        ClassNode check = new ClassNode();
        new ClassReader(bytes).accept(check, 0);
        for (MethodNode method : check.methods) new Analyzer<org.objectweb.asm.tree.analysis.BasicValue>(new BasicVerifier()).analyze(check.name, method);
        Path output = Paths.get(args[2]).resolve(name + ".class");
        Files.createDirectories(output.getParent());
        Files.write(output, bytes);
    }

    private static void patchPlugin(ClassNode type) {
        MethodNode target = null;
        for (MethodNode method : type.methods) {
            if (method.name.equals("getASMTransformerClass") && method.desc.equals("()[Ljava/lang/String;")) target = method;
        }
        if (target == null) throw new IllegalStateException("Missing Coremod transformer list");
        for (AbstractInsnNode node : target.instructions) {
            if (node instanceof LdcInsnNode && "greedycraft.reskillable.AdvancementRewardsTransformer".equals(((LdcInsnNode) node).cst)) return;
        }
        AbstractInsnNode first = target.instructions.getFirst();
        while (first != null && first.getOpcode() < 0) first = first.getNext();
        if (first == null || first.getOpcode() != Opcodes.ICONST_1) throw new IllegalStateException("Unexpected Coremod transformer list");
        target.instructions.set(first, new InsnNode(Opcodes.ICONST_2));
        int returns = 0;
        for (AbstractInsnNode node : target.instructions.toArray()) {
            if (node.getOpcode() != Opcodes.ARETURN) continue;
            InsnList append = new InsnList();
            append.add(new InsnNode(Opcodes.DUP));
            append.add(new InsnNode(Opcodes.ICONST_1));
            append.add(new LdcInsnNode("greedycraft.reskillable.AdvancementRewardsTransformer"));
            append.add(new InsnNode(Opcodes.AASTORE));
            target.instructions.insertBefore(node, append);
            returns++;
        }
        if (returns != 1) throw new IllegalStateException("Unexpected Coremod returns: " + returns);
    }

    private static void patchGuide(ClassNode type) {
        MethodNode target = null;
        for (MethodNode method : type.methods) if (method.name.equals("getRenderer")) target = method;
        if (target == null) throw new IllegalStateException("Missing recipe renderer dispatch");
        for (AbstractInsnNode node : target.instructions) {
            if (node instanceof MethodInsnNode && ((MethodInsnNode) node).owner.equals("greedycraft/guideapi/GuideShapedRecipeFallback")) return;
        }
        AbstractInsnNode anchor = null;
        int builtins = 0;
        for (AbstractInsnNode node : target.instructions) {
            if (node instanceof TypeInsnNode && node.getOpcode() == Opcodes.INSTANCEOF) builtins++;
            if (node instanceof TypeInsnNode && node.getOpcode() == Opcodes.NEW
                    && ((TypeInsnNode) node).desc.equals("java/lang/StringBuilder")) anchor = node;
        }
        if (anchor == null || builtins != 4) throw new IllegalStateException("Unexpected Guide-API dispatch shape");
        String shaped = "net/minecraftforge/common/crafting/IShapedRecipe";
        LabelNode unsupported = new LabelNode();
        InsnList fallback = new InsnList();
        fallback.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fallback.add(new TypeInsnNode(Opcodes.INSTANCEOF, shaped));
        fallback.add(new JumpInsnNode(Opcodes.IFEQ, unsupported));
        fallback.add(new VarInsnNode(Opcodes.ALOAD, 0));
        fallback.add(new TypeInsnNode(Opcodes.CHECKCAST, shaped));
        fallback.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "greedycraft/guideapi/GuideShapedRecipeFallback",
                "renderer", "(L" + shaped + ";)Lamerifrance/guideapi/api/IRecipeRenderer;", false));
        fallback.add(new InsnNode(Opcodes.ARETURN));
        fallback.add(unsupported);
        fallback.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        target.instructions.insertBefore(anchor, fallback);
    }
}
