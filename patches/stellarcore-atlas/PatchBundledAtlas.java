import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchBundledAtlas implements Opcodes {
    private static final String CACHE = "github/kasuminova/stellarcore/client/texture/StitcherCache";
    private static final String CACHE_FILE = CACHE + "File";
    private static final String STATE = CACHE + "$State";
    private static final String STITCHER = "net/minecraft/client/renderer/texture/Stitcher";
    private static final String STITCHER_AND_HOLDERS = "L" + STITCHER + ";Ljava/util/Set;";
    private static final String PARSE = "(" + STITCHER_AND_HOLDERS + ")V";
    private static final String PARSE_WITH_LIMITS = "(" + STITCHER_AND_HOLDERS + "II)V";

    public static void main(String[] args) throws Exception {
        Path output = Path.of(args[1]);
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode cache = JeiFoamPatchIO.read(jar, CACHE);
            JeiFoamPatchIO.method(cache, "parseTag", PARSE);
            cache.methods.add(parseWithBundle());
            JeiFoamPatchIO.write(cache, output);

            ClassNode mixin = JeiFoamPatchIO.read(jar,
                    "github/kasuminova/stellarcore/mixin/minecraft/stitcher/MixinStitcher");
            MethodNode stitch = JeiFoamPatchIO.method(mixin, "injectDoStitch",
                    "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V");
            MethodInsnNode parse = JeiFoamPatchIO.call(stitch, CACHE, "parseTag");
            InsnList limits = new InsnList();
            for (String field : List.of("field_94316_e", "field_94313_f")) {
                FieldNode shadow = new FieldNode(ACC_PRIVATE, field, "I", null, null);
                shadow.visibleAnnotations = new ArrayList<>(List.of(
                        new AnnotationNode("Lorg/spongepowered/asm/mixin/Final;"),
                        new AnnotationNode("Lorg/spongepowered/asm/mixin/Shadow;")));
                mixin.fields.add(shadow);
                limits.add(new VarInsnNode(ALOAD, 0));
                limits.add(new FieldInsnNode(GETFIELD, mixin.name, field, "I"));
            }
            stitch.instructions.insertBefore(parse, limits);
            parse.name = "gc112ParseWithBundle";
            parse.desc = PARSE_WITH_LIMITS;
            JeiFoamPatchIO.write(mixin, output);
        }
    }

    private static MethodNode parseWithBundle() {
        MethodNode method = new MethodNode(ACC_PUBLIC, "gc112ParseWithBundle", PARSE_WITH_LIMITS,
                null, null);
        InsnList body = method.instructions;
        LabelNode parseNormally = new LabelNode();

        // Finish the standard async read before considering the shipped layout.
        body.add(new VarInsnNode(ALOAD, 0));
        body.add(new MethodInsnNode(INVOKESPECIAL, CACHE, "checkReadTaskState", "()V", false));
        body.add(new VarInsnNode(ALOAD, 0));
        body.add(new FieldInsnNode(GETFIELD, CACHE, "cacheState", "L" + STATE + ";"));
        body.add(new FieldInsnNode(GETSTATIC, STATE, "UNAVAILABLE", "L" + STATE + ";"));
        body.add(new JumpInsnNode(IF_ACMPNE, parseNormally));
        body.add(new VarInsnNode(ALOAD, 0));
        body.add(new FieldInsnNode(GETFIELD, CACHE, "cacheFile", "Ljava/io/File;"));
        body.add(new MethodInsnNode(INVOKEVIRTUAL, "java/io/File", "exists", "()Z", false));
        body.add(new JumpInsnNode(IFNE, parseNormally));

        body.add(new VarInsnNode(ALOAD, 0));
        body.add(new FieldInsnNode(GETFIELD, CACHE, "name", "Ljava/lang/String;"));
        body.add(new VarInsnNode(ALOAD, 1));
        body.add(new VarInsnNode(ALOAD, 2));
        body.add(new VarInsnNode(ILOAD, 3));
        body.add(new VarInsnNode(ILOAD, 4));
        body.add(new MethodInsnNode(INVOKESTATIC,
                "github/kasuminova/stellarcore/client/texture/BundledAtlasLayout", "load",
                "(Ljava/lang/String;" + STITCHER_AND_HOLDERS + "II)L" + CACHE_FILE + ";", false));
        body.add(new VarInsnNode(ASTORE, 5));
        body.add(new VarInsnNode(ALOAD, 5));
        body.add(new JumpInsnNode(IFNULL, parseNormally));
        body.add(new VarInsnNode(ALOAD, 0));
        body.add(new VarInsnNode(ALOAD, 5));
        body.add(new FieldInsnNode(PUTFIELD, CACHE, "data", "L" + CACHE_FILE + ";"));
        body.add(new VarInsnNode(ALOAD, 0));
        body.add(new FieldInsnNode(GETSTATIC, STATE, "TAG_READY", "L" + STATE + ";"));
        body.add(new FieldInsnNode(PUTFIELD, CACHE, "cacheState", "L" + STATE + ";"));

        body.add(parseNormally);
        body.add(new FrameNode(F_SAME, 0, null, 0, null));
        body.add(new VarInsnNode(ALOAD, 0));
        body.add(new VarInsnNode(ALOAD, 1));
        body.add(new VarInsnNode(ALOAD, 2));
        body.add(new MethodInsnNode(INVOKEVIRTUAL, CACHE, "parseTag", PARSE, false));
        body.add(new InsnNode(RETURN));
        return method;
    }
}
