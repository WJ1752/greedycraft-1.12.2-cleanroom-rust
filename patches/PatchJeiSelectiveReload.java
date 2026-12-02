import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchJeiSelectiveReload implements Opcodes {
    private static final String RESOURCES = "net/minecraftforge/client/resource/";
    private static final String STATE = RESOURCES + "SelectiveReloadStateHandler";
    private static final String TYPE = RESOURCES + "VanillaResourceType";
    private static final String CLIENT = "net/minecraftforge/fml/client/FMLClientHandler";

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            Path output = Path.of(args[1]);
            ClassNode proxy = JeiFoamPatchIO.read(jar, "mezz/jei/startup/ProxyCommonClient");
            MethodNode reload = JeiFoamPatchIO.method(proxy, "lambda$loadComplete$0",
                    "(Lnet/minecraft/client/resources/IResourceManager;)V");
            if (reload.instructions.getFirst().getOpcode() == GETSTATIC)
                throw new IllegalStateException("Reload guard already present");
            LabelNode proceed = new LabelNode();
            InsnList guard = new InsnList();
            guard.add(new FieldInsnNode(GETSTATIC, STATE, "INSTANCE", "L" + STATE + ";"));
            guard.add(new MethodInsnNode(INVOKEVIRTUAL, STATE, "get", "()Ljava/util/function/Predicate;"));
            guard.add(new FieldInsnNode(GETSTATIC, TYPE, "LANGUAGES", "L" + TYPE + ";"));
            guard.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/function/Predicate", "test",
                    "(Ljava/lang/Object;)Z", true));
            guard.add(new JumpInsnNode(IFNE, proceed));
            guard.add(new InsnNode(RETURN));
            guard.add(proceed);
            guard.add(new FrameNode(F_SAME, 0, null, 0, null));
            reload.instructions.insert(guard);
            JeiFoamPatchIO.write(proxy, output);

            ClassNode filter = JeiFoamPatchIO.read(jar, "mezz/jei/ingredients/IngredientFilter");
            MethodNode add = JeiFoamPatchIO.method(filter, "addIngredients", "(Lnet/minecraft/util/NonNullList;)V");
            var next = JeiFoamPatchIO.call(add, "java/util/Iterator", "next");
            InsnList pump = new InsnList();
            pump.add(new MethodInsnNode(INVOKESTATIC, CLIENT, "instance", "()L" + CLIENT + ";"));
            pump.add(new MethodInsnNode(INVOKEVIRTUAL, CLIENT, "processWindowMessages", "()V"));
            add.instructions.insertBefore(next, pump);
            JeiFoamPatchIO.write(filter, output);
        }
    }
}
