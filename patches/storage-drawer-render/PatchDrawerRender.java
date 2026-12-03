import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

// Compile with JeiFoamPatchIO and ASM 9.10.1. Compile the two runtime helpers
// with --release 8 against Storage Drawers 5.4.2, Chameleon and the SRG game.
// Run PatchDrawerRender <original-jar> <class-directory> and add the two emitted
// classes plus greedycraft/drawers/*.class to a copy of the original JAR.
public final class PatchDrawerRender implements Opcodes {
    private static final String BASE = "com/jaquadro/minecraft/storagedrawers/";
    private static final String TILE = "L" + BASE + "block/tile/TileEntityDrawers;";

    public static void main(String[] args) throws Exception {
        Path input = Path.of(args[0]);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(input)));
        if (!hash.equals("563f40aad42d43612b799b5fdf89b00e379e6c64eeb8b01cb0c68c66635c6df5"))
            throw new IllegalArgumentException("Expected the original Storage Drawers 5.4.2 JAR");
        try (JarFile jar = new JarFile(input.toFile())) {
            ClassNode renderer = JeiFoamPatchIO.read(jar, BASE + "client/renderer/TileEntityDrawersRenderer");
            MethodNode render = JeiFoamPatchIO.method(renderer, "render", "(" + TILE + "DDDFIF)V");
            MethodInsnNode push = JeiFoamPatchIO.call(render, "net/minecraft/client/renderer/GlStateManager", "func_179094_E");
            LabelNode draw = new LabelNode();
            InsnList guard = new InsnList();
            guard.add(new VarInsnNode(ALOAD, 1));
            guard.add(new MethodInsnNode(INVOKESTATIC, "greedycraft/drawers/DrawerOverlay", "hasContent", "(" + TILE + ")Z", false));
            guard.add(new JumpInsnNode(IFNE, draw));
            guard.add(new InsnNode(RETURN));
            guard.add(draw);
            guard.add(new FrameNode(F_SAME, 0, null, 0, null));
            render.instructions.insertBefore(push, guard);

            ClassNode formatter = JeiFoamPatchIO.read(jar, BASE + "util/CountFormatter");
            MethodNode approx = JeiFoamPatchIO.method(formatter, "formatApprox",
                    "(Lnet/minecraft/client/gui/FontRenderer;L" + BASE + "api/storage/IDrawer;)Ljava/lang/String;");
            int patched = 0;
            for (AbstractInsnNode insn : approx.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode call) || !call.owner.equals("java/lang/String")
                        || !call.name.equals("format")) continue;
                // Keep the original pattern, thresholds, font checks and float
                // division. Only the Object[1] and Float boxing are unnecessary.
                AbstractInsnNode cursor = call.getPrevious();
                for (int opcode : new int[] {AASTORE, INVOKESTATIC, FDIV, LDC, I2F, ILOAD, ICONST_0, DUP, ANEWARRAY, ICONST_1}) {
                    if (cursor.getOpcode() != opcode) throw new IllegalStateException("Unexpected format expression");
                    AbstractInsnNode previous = cursor.getPrevious();
                    if (opcode != FDIV && opcode != LDC && opcode != I2F && opcode != ILOAD)
                        approx.instructions.remove(cursor);
                    cursor = previous;
                }
                approx.instructions.set(call, new MethodInsnNode(INVOKESTATIC, "greedycraft/drawers/DrawerCountLabels",
                        "format", "(Ljava/lang/String;F)Ljava/lang/String;", false));
                patched++;
            }
            if (patched != 5) throw new IllegalStateException("Expected five large-quantity formats");
            JeiFoamPatchIO.write(renderer, Path.of(args[1]));
            JeiFoamPatchIO.write(formatter, Path.of(args[1]));
        }
    }
}
