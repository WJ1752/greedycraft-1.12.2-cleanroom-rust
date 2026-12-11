import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Replace only the implicit registration call; all original registration still runs. */
public final class PatchConarmModels {
    static final String CLIENT = "c4/conarm/proxy/ClientProxy";
    static final String HELPER = "c4/conarm/client/utils/OptionalArmorModifierModels";
    static final String REGISTER = "slimeknights/tconstruct/common/ModelRegisterUtil";
    static final String DESCRIPTOR = "(Lslimeknights/tconstruct/library/modifiers/IModifier;"
            + "Lnet/minecraft/util/ResourceLocation;)V";

    static MethodInsnNode registration(ClassNode type) {
        MethodNode method = JeiFoamPatchIO.method(type, "registerModels",
                "(Lnet/minecraftforge/client/event/ModelRegistryEvent;)V");
        MethodInsnNode result = null;
        int defaults = 0;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof LdcInsnNode
                    && "models/item/modifiers/".equals(((LdcInsnNode) insn).cst)) defaults++;
            if (!(insn instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            if (call.getOpcode() == Opcodes.INVOKESTATIC && call.desc.equals(DESCRIPTOR)
                    && ((call.owner.equals(REGISTER) && call.name.equals("registerModifierModel"))
                        || (call.owner.equals(HELPER) && call.name.equals("register")))) {
                if (result != null) throw new IllegalStateException("Ambiguous implicit registration");
                result = call;
            }
        }
        if (result == null || defaults != 1) {
            throw new IllegalStateException("Unexpected ConArm implicit default registration");
        }
        AbstractInsnNode previous = result.getPrevious();
        while (previous != null && previous.getOpcode() < 0) previous = previous.getPrevious();
        if (!(previous instanceof MethodInsnNode)) {
            throw new IllegalStateException("Missing default location construction");
        }
        MethodInsnNode resource = (MethodInsnNode) previous;
        if (!resource.owner.equals("c4/conarm/lib/utils/ConstructUtils")
                || !resource.name.equals("getResource")
                || !resource.desc.equals("(Ljava/lang/String;)Lnet/minecraft/util/ResourceLocation;")) {
            throw new IllegalStateException("Implicit registration no longer uses ConstructUtils");
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        Path output = Paths.get(args[1]);
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode client = JeiFoamPatchIO.read(jar, CLIENT);
            MethodInsnNode call = registration(client);
            call.owner = HELPER;
            call.name = "register";
            JeiFoamPatchIO.write(client, output);
        }
        System.out.println("ConArm: redirected one implicit default registration; original delegate retained");
    }
}
