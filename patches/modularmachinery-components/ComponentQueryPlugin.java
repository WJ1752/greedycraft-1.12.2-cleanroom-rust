package greedycraft.modularmachinery;

import java.util.Map;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

// Replace the collection pipeline in Modular Machinery 1.11.1 without altering its signed JAR.
@IFMLLoadingPlugin.Name("GC112ModularMachineryComponents")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.TransformerExclusions("greedycraft.modularmachinery.")
public final class ComponentQueryPlugin implements IFMLLoadingPlugin, IClassTransformer {
    private static final String HELPER = "hellfirepvp/modularmachinery/common/crafting/helper/";
    private static final String CONTEXT = HELPER + "RecipeCraftingContext";
    private static final String REQUIREMENT = HELPER + "ComponentRequirement";
    private static final String NAME = CONTEXT.replace('/', '.');

    @Override public String[] getASMTransformerClass() { return new String[] {getClass().getName()}; }
    @Override public String getModContainerClass() { return null; }
    @Override public String getSetupClass() { return null; }
    @Override public void injectData(Map<String, Object> data) {}
    @Override public String getAccessTransformerClass() { return null; }

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (!NAME.equals(transformedName) || bytes == null) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode type = new ClassNode();
        reader.accept(type, 0);
        for (MethodNode method : type.methods) {
            if (!"getComponentsFor".equals(method.name) || !method.desc.equals("(L" + REQUIREMENT
                    + ";L" + HELPER + "ComponentSelectorTag;)Ljava/lang/Iterable;")) continue;
            for (AbstractInsnNode n : method.instructions) {
                if (!(n instanceof FieldInsnNode) || !((FieldInsnNode) n).owner.equals(CONTEXT)
                        || !((FieldInsnNode) n).name.equals("typeComponents")) continue;
                AbstractInsnNode stream = next(n), context = next(stream), requirement = next(context);
                AbstractInsnNode predicate = next(requirement), filter = next(predicate), toList = next(filter);
                AbstractInsnNode collect = next(toList), cast = next(collect);
                if (!call(stream, "java/util/List", "stream") || !load(context, 0) || !load(requirement, 1)
                        || !(predicate instanceof InvokeDynamicInsnNode) || !call(filter, "java/util/stream/Stream", "filter")
                        || !call(toList, "java/util/stream/Collectors", "toList") || !call(collect, "java/util/stream/Stream", "collect")
                        || !(cast instanceof TypeInsnNode) || cast.getOpcode() != Opcodes.CHECKCAST
                        || !((TypeInsnNode) cast).desc.equals("java/util/List")) continue;
                method.instructions.remove(stream);
                method.instructions.remove(predicate);
                method.instructions.remove(filter);
                method.instructions.remove(toList);
                method.instructions.remove(cast);
                method.instructions.set(collect, new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "greedycraft/modularmachinery/MatchingComponents", "collect",
                        "(Ljava/util/List;L" + CONTEXT + ";L" + REQUIREMENT + ";)Ljava/util/List;", false));
                ClassWriter writer = new ClassWriter(reader, 0);
                type.accept(writer);
                return writer.toByteArray();
            }
        }
        return bytes;
    }

    private static AbstractInsnNode next(AbstractInsnNode n) {
        if (n == null) return null;
        do { n = n.getNext(); } while (n != null && n.getOpcode() < 0);
        return n;
    }

    private static boolean load(AbstractInsnNode n, int local) {
        return n instanceof VarInsnNode && n.getOpcode() == Opcodes.ALOAD && ((VarInsnNode) n).var == local;
    }

    private static boolean call(AbstractInsnNode n, String owner, String name) {
        return n instanceof MethodInsnNode && ((MethodInsnNode) n).owner.equals(owner) && ((MethodInsnNode) n).name.equals(name);
    }
}
