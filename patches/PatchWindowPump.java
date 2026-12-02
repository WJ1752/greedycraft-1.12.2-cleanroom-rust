import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Label;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchWindowPump implements Opcodes {
    private static final String CLIENT = "net/minecraftforge/fml/client/FMLClientHandler";
    private static final String COMMON = "net/minecraftforge/fml/common/FMLCommonHandler";
    private static final String SIDE = "net/minecraftforge/fml/relauncher/Side";
    private static final String DISPLAY = "org/lwjgl/opengl/Display";
    private static final String LAST_PUMP = "gc112$lastPumpNanos";
    private static final String CLIENT_PUMP = "gc112$pumpWindow";

    public static void main(String[] args) throws Exception {
        if (args.length != 3)
            throw new IllegalArgumentException("Expected cleanroom.jar TConstruct.jar outputDirectory");
        Path output = Path.of(args[2]);
        try (JarFile cleanroom = new JarFile(args[0]); JarFile tconstruct = new JarFile(args[1])) {
            ClassNode bridge = JeiFoamPatchIO.read(cleanroom, "com/cleanroommc/client/sdl/CleanroomWindowBridge");
            ClassNode client = JeiFoamPatchIO.read(cleanroom, CLIENT);
            ClassNode smeltery = JeiFoamPatchIO.read(tconstruct, "slimeknights/tconstruct/smeltery/TinkerSmeltery");
            patchBridge(bridge);
            patchClient(client);
            patchSmeltery(smeltery);
            JeiFoamPatchIO.write(bridge, output);
            JeiFoamPatchIO.write(client, output);
            JeiFoamPatchIO.write(smeltery, output);
        }
    }

    private static AbstractInsnNode nextOpcode(AbstractInsnNode insn) {
        do {
            insn = insn.getNext();
        } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }

    private static void patchBridge(ClassNode bridge) {
        MethodNode pump = JeiFoamPatchIO.method(bridge, "pump", "()V");
        var platform = JeiFoamPatchIO.call(pump, "org/lwjgl/system/Platform", "get");
        var mac = nextOpcode(platform);
        var bypass = nextOpcode(mac);
        var thread = JeiFoamPatchIO.call(pump, "org/lwjgl/sdl/SDLInit", "SDL_IsMainThread");
        if (!(mac instanceof FieldInsnNode f) || !f.owner.equals(platform.owner) || !f.name.equals("MACOSX")
                || bypass.getOpcode() != IF_ACMPNE || nextOpcode(bypass) != thread)
            throw new IllegalStateException("Unexpected bridge platform guard");
        pump.instructions.remove(platform);
        pump.instructions.remove(mac);
        pump.instructions.remove(bypass);
    }

    private static void patchClient(ClassNode client) {
        var field = client.fields.stream().filter(f -> f.name.equals(LAST_PUMP)).findFirst();
        if (field.isEmpty())
            client.fields.add(new FieldNode(ACC_PRIVATE | ACC_STATIC, LAST_PUMP, "J", null, null));
        else if (!field.get().desc.equals("J") || field.get().access != (ACC_PRIVATE | ACC_STATIC))
            throw new IllegalStateException("Unexpected throttle field");

        MethodNode pump = JeiFoamPatchIO.method(client, "processWindowMessages", "()V");
        pump.instructions.clear();
        pump.tryCatchBlocks.clear();
        if (pump.localVariables != null) pump.localVariables.clear();
        Label done = new Label();
        pump.visitMethodInsn(INVOKESTATIC, "org/lwjgl/sdl/SDLInit", "SDL_IsMainThread", "()Z", false);
        pump.visitJumpInsn(IFEQ, done);
        pump.visitMethodInsn(INVOKESTATIC, "java/lang/System", "nanoTime", "()J", false);
        pump.visitVarInsn(LSTORE, 1);
        pump.visitVarInsn(LLOAD, 1);
        pump.visitFieldInsn(GETSTATIC, CLIENT, LAST_PUMP, "J");
        pump.visitInsn(LSUB);
        pump.visitLdcInsn(50_000_000L);
        pump.visitInsn(LCMP);
        pump.visitJumpInsn(IFLT, done);
        pump.visitVarInsn(LLOAD, 1);
        pump.visitFieldInsn(PUTSTATIC, CLIENT, LAST_PUMP, "J");
        // LWJGLY.windowBridge() throws before the host installs the bridge.
        pump.visitMethodInsn(INVOKESTATIC, DISPLAY, "isCreated", "()Z", false);
        pump.visitJumpInsn(IFEQ, done);
        pump.visitMethodInsn(INVOKESTATIC, DISPLAY, "processMessages", "()V", false);
        pump.visitLabel(done);
        pump.visitFrame(F_SAME, 0, null, 0, null);
        pump.visitInsn(RETURN);
    }

    private static void patchSmeltery(ClassNode smeltery) {
        if (smeltery.methods.stream().anyMatch(m -> m.name.equals(CLIENT_PUMP)))
            throw new IllegalStateException("Smeltery pump already present");
        MethodNode helper = new MethodNode(ACC_PRIVATE | ACC_STATIC, CLIENT_PUMP, "()V", null, null);
        Label done = new Label();
        helper.visitMethodInsn(INVOKESTATIC, COMMON, "instance", "()L" + COMMON + ";", false);
        helper.visitMethodInsn(INVOKEVIRTUAL, COMMON, "getSide", "()L" + SIDE + ";", false);
        helper.visitMethodInsn(INVOKEVIRTUAL, SIDE, "isClient", "()Z", false);
        helper.visitJumpInsn(IFEQ, done);
        helper.visitMethodInsn(INVOKESTATIC, CLIENT, "instance", "()L" + CLIENT + ";", false);
        helper.visitMethodInsn(INVOKEVIRTUAL, CLIENT, "processWindowMessages", "()V", false);
        helper.visitLabel(done);
        helper.visitFrame(F_SAME, 0, null, 0, null);
        helper.visitInsn(RETURN);
        smeltery.methods.add(helper);

        MethodNode recipes = JeiFoamPatchIO.method(smeltery, "registerRecipeOredictMelting", "()V");
        // Once per crafting recipe and per ore-pair group within expensive ingredients.
        var recipe = JeiFoamPatchIO.call(recipes, "net/minecraft/item/crafting/IRecipe", "func_77571_b");
        var pair = JeiFoamPatchIO.call(recipes, "org/apache/commons/lang3/tuple/Pair", "getLeft");
        for (var anchor : new MethodInsnNode[] {recipe, pair})
            recipes.instructions.insertBefore(anchor, new MethodInsnNode(INVOKESTATIC, smeltery.name, CLIENT_PUMP, "()V"));
    }
}
