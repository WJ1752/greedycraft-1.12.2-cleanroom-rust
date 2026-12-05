import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.jar.JarFile;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Reuses AE2's existing default directions when a new tile is synchronized. */
public final class PatchAe2Orientation {
    private static final String OWNER = "appeng/tile/AEBaseTile";
    private static final String FACING = "Lnet/minecraft/util/EnumFacing;";
    private static final String ORIGINAL = "aa6cc319552e6c127ae778ff6a71672a96a968d8b1c19591ee9c497ba04f43a1";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: PatchAe2Orientation <input.jar> <output-directory>");
        }
        ClassNode type;
        try (var jar = new JarFile(args[0])) {
            byte[] original;
            try (var stream = jar.getInputStream(jar.getJarEntry(OWNER + ".class"))) {
                original = stream.readAllBytes();
            }
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original));
            if (!ORIGINAL.equals(hash)) {
                throw new IllegalArgumentException("Unexpected AEBaseTile input. Review it before patching.");
            }
            type = JeiFoamPatchIO.read(jar, OWNER);
        }
        MethodNode method = JeiFoamPatchIO.method(type, "writeToStream", "(Lio/netty/buffer/ByteBuf;)V");
        int up = 0, forward = 0;
        for (var instruction : method.instructions.toArray()) {
            if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD
                    && field.owner.equals(OWNER) && field.desc.equals(FACING)) {
                String getter;
                if (field.name.equals("up")) {
                    getter = "getUp";
                    up++;
                } else if (field.name.equals("forward")) {
                    getter = "getForward";
                    forward++;
                } else {
                    continue;
                }
                method.instructions.set(field, new MethodInsnNode(Opcodes.INVOKEVIRTUAL, OWNER, getter,
                        "()" + FACING, false));
            }
        }
        if (up != 1 || forward != 1) {
            throw new IllegalArgumentException("Expected exactly one read of each direction field");
        }
        JeiFoamPatchIO.write(type, Path.of(args[1]));
        System.out.println("AEBaseTile.writeToStream patched up=1 forward=1; ASM BasicVerifier passed");
    }
}
