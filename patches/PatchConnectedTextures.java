import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** OptiFine G5. Compute its built-in CTM paths only for packs that consume them. */
public final class PatchConnectedTextures implements Opcodes {
    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode textures = JeiFoamPatchIO.read(jar, "net/optifine/ConnectedTextures");
            MethodNode update = JeiFoamPatchIO.method(textures, "updateIcons", "(Lcdp;Lcer;)V");
            MethodInsnNode defaults = JeiFoamPatchIO.call(update, textures.name, "getDefaultCtmPaths");

            // ResUtils checks instanceof DefaultResourcePack (ceg) before unwrapping
            // legacy packs. Its folder and ZIP collectors ignore the fixed-path array.
            MethodNode paths = new MethodNode(ACC_PRIVATE | ACC_STATIC, "gc112$defaultCtmPaths",
                    "(Lcer;)[Ljava/lang/String;", null, null);
            LabelNode builtIn = new LabelNode();
            paths.instructions.add(new VarInsnNode(ALOAD, 0));
            paths.instructions.add(new TypeInsnNode(INSTANCEOF, "ceg"));
            paths.instructions.add(new JumpInsnNode(IFNE, builtIn));
            paths.instructions.add(new InsnNode(ACONST_NULL));
            paths.instructions.add(new InsnNode(ARETURN));
            paths.instructions.add(builtIn);
            paths.instructions.add(new FrameNode(F_SAME, 0, null, 0, null));
            paths.instructions.add(new MethodInsnNode(INVOKESTATIC, textures.name, defaults.name, defaults.desc, false));
            paths.instructions.add(new InsnNode(ARETURN));
            textures.methods.add(paths);

            update.instructions.insertBefore(defaults, new VarInsnNode(ALOAD, 1));
            defaults.name = paths.name;
            defaults.desc = paths.desc;
            JeiFoamPatchIO.write(textures, Path.of(args[1]));
        }
    }
}
