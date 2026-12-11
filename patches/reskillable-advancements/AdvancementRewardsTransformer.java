package greedycraft.reskillable;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Loaded alongside Reskillable's original inventory transformer by its existing Coremod. */
public final class AdvancementRewardsTransformer implements IClassTransformer {
    private static final String TARGET = "net.minecraft.advancements.Advancement$Builder";
    private static final String HELPER = "greedycraft/reskillable/RemovedRecipeRewards";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !TARGET.equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode type = new ClassNode();
        reader.accept(type, 0);
        int matches = 0;
        for (MethodNode method : type.methods) {
            if ((method.access & Opcodes.ACC_STATIC) == 0
                    || !method.desc.startsWith("(Lcom/google/gson/JsonObject;Lcom/google/gson/JsonDeserializationContext;)")
                    || method.desc.endsWith(")Ljava/lang/Object;")) continue;
            for (AbstractInsnNode node : method.instructions) {
                if (node instanceof MethodInsnNode && HELPER.equals(((MethodInsnNode) node).owner)) return bytes;
            }
            InsnList guard = new InsnList();
            guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
            guard.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HELPER, "filterAdvancement",
                    "(Lcom/google/gson/JsonObject;)Lcom/google/gson/JsonObject;", false));
            guard.add(new VarInsnNode(Opcodes.ASTORE, 0));
            method.instructions.insert(guard);
            matches++;
        }
        if (matches != 1) throw new IllegalStateException("Expected one advancement builder deserializer, found " + matches);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }
}
