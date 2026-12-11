import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

public final class PatchLumbermill implements Opcodes {
    private static final String OWNER = "binnie/extratrees/machines/lumbermill/recipes/LumbermillRecipeManager";
    private static final String HELPER = "binnie/extratrees/machines/lumbermill/recipes/LumbermillRecipeIndex";
    private static final String DESC = "(Lnet/minecraft/item/ItemStack;Lnet/minecraft/world/World;)Lnet/minecraft/item/ItemStack;";

    public static void main(String[] args) throws Exception {
        if (args[0].equals("--verify")) {
            for (int i = 1; i < args.length; i++) verify(Files.readAllBytes(Paths.get(args[i])));
            System.out.println("ASM BasicVerifier: final installed class bytes passed");
            return;
        }
        Path output = Paths.get(args[1]);
        byte[] original;
        try (JarFile jar = new JarFile(args[0])) {
            original = read(jar, OWNER + ".class");
        }
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, 0);
        final int[] found = {0};
        reader.accept(new ClassVisitor(ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc,
                                                        String signature, String[] exceptions) {
                MethodVisitor target = super.visitMethod(access, name, desc, signature, exceptions);
                if (!name.equals("getRecipeWithPlanksOutput") || !desc.equals(DESC)) {
                    return target;
                }
                found[0]++;
                return new MethodVisitor(ASM9, target) {
                    @Override public void visitCode() {
                        // Returning no delegate for the old Code stream avoids any old instructions.
                        mv.visitCode();
                        mv.visitVarInsn(ALOAD, 0);
                        mv.visitVarInsn(ALOAD, 1);
                        mv.visitFieldInsn(GETSTATIC, OWNER, "FAKE_CRAFT_INV", "Lnet/minecraft/inventory/InventoryCrafting;");
                        mv.visitMethodInsn(INVOKESTATIC, HELPER, "getRecipeWithPlanksOutput",
                                "(Lnet/minecraft/item/ItemStack;Lnet/minecraft/world/World;Lnet/minecraft/inventory/InventoryCrafting;)Lnet/minecraft/item/ItemStack;", false);
                        mv.visitInsn(ARETURN);
                        mv.visitMaxs(3, 2);
                        mv.visitEnd();
                        mv = null;
                    }
                };
            }
        }, 0);
        if (found[0] != 1) throw new AssertionError("Target count " + found[0]);
        Path manager = output.resolve(OWNER + ".class");
        Files.createDirectories(manager.getParent());
        Files.write(manager, writer.toByteArray());
        verify(writer.toByteArray());
        verify(Files.readAllBytes(output.resolve(HELPER + ".class")));
        // Check new Forge/Binnie linkage against the installed archives, not just fixtures.
        try (JarFile forge = new JarFile(args[2]); JarFile binnie = new JarFile(args[0])) {
            checkMethod(forge, "net/minecraftforge/registries/IForgeRegistry", "getValuesCollection", "()Ljava/util/Collection;");
            checkMethod(forge, "net/minecraftforge/oredict/OreDictionary", "getOres", "(Ljava/lang/String;Z)Lfi;");
            checkMethod(binnie, "binnie/core/util/OreDictionaryUtil", "hasOreName", "(Lnet/minecraft/item/ItemStack;Ljava/lang/String;)Z");
            ClassNode registry = new ClassNode();
            new ClassReader(read(forge, "net/minecraftforge/fml/common/registry/ForgeRegistries.class")).accept(registry, ClassReader.SKIP_CODE);
            boolean field = false;
            for (FieldNode f : registry.fields)
                if (f.name.equals("RECIPES") && f.desc.equals("Lnet/minecraftforge/registries/IForgeRegistry;")) field = true;
            if (!field) throw new AssertionError("ForgeRegistries.RECIPES ABI");
            for (String type : new String[] {"ShapedOreRecipe", "ShapelessOreRecipe"})
                checkMethod(forge, "net/minecraftforge/oredict/" + type, "a", "(II)Z");
        }
        System.out.println("Installed Forge/Binnie API descriptors passed");

        // Execute the exact old and new Code attributes in isolated, minimal holders.
        probe(original, "BaselineProbe", output);
        probe(writer.toByteArray(), "PatchedProbe", output);
        System.out.println("ASM BasicVerifier: manager, helper and both extracted probes passed");
        ClassNode type = new ClassNode();
        reader.accept(type, ClassReader.SKIP_CODE);
        System.out.println("Manager super: " + type.superName + " interfaces: " + type.interfaces);
        for (MethodNode m : type.methods) System.out.println("Manager signature: " + m.name + m.desc);
    }

    private static byte[] read(JarFile jar, String name) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.io.InputStream in = jar.getInputStream(jar.getJarEntry(name))) {
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static void checkMethod(JarFile jar, String owner, String name, String desc) throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(read(jar, owner + ".class")).accept(node, ClassReader.SKIP_CODE);
        for (MethodNode m : node.methods) if (m.name.equals(name) && m.desc.equals(desc)) return;
        throw new AssertionError("Missing ABI: " + owner + "." + name + desc);
    }

    private static void verify(byte[] bytes) throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        if (node.version != V1_8) throw new AssertionError("Class major " + node.version);
        for (MethodNode method : node.methods) {
            if ((method.access & (ACC_ABSTRACT | ACC_NATIVE)) == 0)
                new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
        }
    }

    private static void probe(byte[] bytes, String name, Path output) throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(V1_8, ACC_PUBLIC, name, null, "java/lang/Object", null);
        writer.visitField(ACC_PUBLIC | ACC_STATIC, "FAKE_CRAFT_INV",
                "Lnet/minecraft/inventory/InventoryCrafting;", null, null).visitEnd();
        for (MethodNode method : node.methods) {
            if (method.name.equals("getRecipeWithPlanksOutput") && method.desc.equals(DESC)) {
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn instanceof FieldInsnNode && ((FieldInsnNode) insn).owner.equals(OWNER))
                        ((FieldInsnNode) insn).owner = name;
                }
                method.accept(writer);
            }
        }
        writer.visitEnd();
        verify(writer.toByteArray());
        Files.write(output.resolve(name + ".class"), writer.toByteArray());
    }
}
