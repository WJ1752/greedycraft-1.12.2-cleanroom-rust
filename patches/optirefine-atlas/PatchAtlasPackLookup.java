import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchAtlasPackLookup implements Opcodes {
    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode packs = JeiFoamPatchIO.read(jar, "mods/Hileb/optirefine/optifine/resources/ForgeResourcePacks");
            String location = "Lnet/minecraft/util/ResourceLocation;";
            MethodNode lookup = JeiFoamPatchIO.method(packs, "findDefiningPack",
                    "(" + location + ")Lnet/minecraft/client/resources/IResourcePack;");
            MethodInsnNode active = JeiFoamPatchIO.call(lookup, packs.name, "activePacks");
            InsnList filter = new InsnList();
            filter.add(new VarInsnNode(ALOAD, 0));
            filter.add(new MethodInsnNode(INVOKESTATIC, "mods/Hileb/optirefine/compat/AtlasPackIndex", "candidates",
                    "(Ljava/util/List;" + location + ")Ljava/util/List;", false));
            lookup.instructions.insert(active, filter);
            JeiFoamPatchIO.write(packs, Path.of(args[1]));
        }
    }
}
