package greedycraft.abyssalcraft;

import java.util.Map;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

// Keeping the patch in a separate Forge coremod preserves AbyssalCraft's signed JAR.
@IFMLLoadingPlugin.Name("GC112AbyssalCraftStartup")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.TransformerExclusions("greedycraft.abyssalcraft.")
public final class SupporterListPlugin implements IFMLLoadingPlugin, IClassTransformer {
    @Override public String[] getASMTransformerClass() { return new String[] {getClass().getName()}; }
    @Override public String getModContainerClass() { return null; }
    @Override public String getSetupClass() { return null; }
    @Override public void injectData(Map<String, Object> data) {}
    @Override public String getAccessTransformerClass() { return null; }

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (!"com.shinoow.abyssalcraft.common.handlers.InternalNecroDataHandler".equals(transformedName)
                || bytes == null) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode type = new ClassNode();
        reader.accept(type, 0);
        for (MethodNode method : type.methods) {
            if (!method.name.equals("setupPatreonData") || !method.desc.equals("()V")) continue;
            for (AbstractInsnNode insn : method.instructions) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.getOpcode() != Opcodes.INVOKEVIRTUAL || !call.owner.equals("java/net/URL")
                        || !call.name.equals("openStream") || !call.desc.equals("()Ljava/io/InputStream;")) continue;
                method.instructions.set(call, new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "greedycraft/abyssalcraft/SupporterList", "open",
                        "(Ljava/net/URL;)Ljava/io/InputStream;", false));
                ClassWriter writer = new ClassWriter(reader, 0);
                type.accept(writer);
                return writer.toByteArray();
            }
        }
        return bytes;
    }
}
