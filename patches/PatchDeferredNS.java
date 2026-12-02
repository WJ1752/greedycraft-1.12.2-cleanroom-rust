import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.jar.JarFile;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

/**
 * Patches OptiRefine's MixinShaders so net.optifine.shaders.Shaders.renderDeferred()
 * always restores GL_TEXTURE2 (normals) and GL_TEXTURE3 (specular) to Shaders.defaultTexture
 * whenever configNormalMap / configSpecularMap are disabled.
 *
 * Root cause fixed: OptiFine's renderDeferred() runs renderComposites(), which binds
 * colortex2/colortex3 to GL_TEXTURE2/GL_TEXTURE3, then rebinds LOCATION_BLOCKS_TEXTURE via
 * ShadersTex.bindTextures(MultiTexID), which skips GL_TEXTURE2/GL_TEXTURE3 when normal/specular
 * maps are disabled — leaving colortex2 (screen color history) sampled as the normal map for
 * translucent blocks such as minecraft:ice in gbuffers_water.
 */
public final class PatchDeferredNS extends ClassVisitor implements Opcodes {
    private static final String MIXIN =
            "mods/Hileb/optirefine/mixin/defaults/optifine/MixinShaders";
    private static final String ORIGINAL_SHA256 =
            "b5c769d778ea74f5271238f3e668a86b5e4dcdee349ad14362f954a7372775ab";
    private static final String HANDLER = "optiRefine$restoreDeferredNS";
    private static final String INJECTION = "Lorg/spongepowered/asm/mixin/injection/";
    private static final String SHADERS = "net/optifine/shaders/Shaders";
    private static final String MULTI_TEX = "net/optifine/shaders/MultiTexID";
    private static final String ITEX = "net/minecraft/client/renderer/texture/ITextureObject";
    private static final String GSM = "net/minecraft/client/renderer/GlStateManager";
    private static final String CI = "org/spongepowered/asm/mixin/injection/callback/CallbackInfo";

    private PatchDeferredNS(ClassWriter writer) {
        super(ASM9, writer);
    }

    @Override
    public MethodVisitor visitMethod(int access, String name, String descriptor,
                                     String signature, String[] exceptions) {
        if (name.equals(HANDLER)) {
            throw new IllegalArgumentException("MixinShaders is already patched with " + HANDLER);
        }
        return super.visitMethod(access, name, descriptor, signature, exceptions);
    }

    @Override
    public void visitEnd() {
        MethodVisitor mv = super.visitMethod(
                ACC_PRIVATE | ACC_STATIC,
                HANDLER,
                "(L" + CI + ";)V",
                null,
                null
        );
        AnnotationVisitor inject = mv.visitAnnotation(INJECTION + "Inject;", true);
        AnnotationVisitor methods = inject.visitArray("method");
        methods.visit(null, "renderDeferred()V");
        methods.visitEnd();
        AnnotationVisitor ats = inject.visitArray("at");
        AnnotationVisitor at = ats.visitAnnotation(null, INJECTION + "At;");
        at.visit("value", "TAIL");
        at.visitEnd();
        ats.visitEnd();
        inject.visit("remap", Boolean.FALSE);
        inject.visit("require", 1);
        inject.visit("allow", 1);
        inject.visitEnd();

        mv.visitCode();
        Label doReset = new Label();
        Label skipNorm = new Label();
        Label skipSpec = new Label();
        Label exit = new Label();

        // if (Shaders.configNormalMap && Shaders.configSpecularMap) return;
        mv.visitFieldInsn(GETSTATIC, SHADERS, "configNormalMap", "Z");
        mv.visitJumpInsn(IFEQ, doReset);
        mv.visitFieldInsn(GETSTATIC, SHADERS, "configSpecularMap", "Z");
        mv.visitJumpInsn(IFNE, exit);

        mv.visitLabel(doReset);
        mv.visitFrame(F_SAME, 0, null, 0, null);
        // ITextureObject def = Shaders.defaultTexture; if (def == null) return;
        mv.visitFieldInsn(GETSTATIC, SHADERS, "defaultTexture", "L" + ITEX + ";");
        mv.visitVarInsn(ASTORE, 1);
        mv.visitVarInsn(ALOAD, 1);
        mv.visitJumpInsn(IFNULL, exit);

        // MultiTexID mt = def.getMultiTexID(); if (mt == null) return;
        mv.visitVarInsn(ALOAD, 1);
        mv.visitMethodInsn(INVOKEINTERFACE, ITEX, "getMultiTexID", "()L" + MULTI_TEX + ";", true);
        mv.visitVarInsn(ASTORE, 2);
        mv.visitVarInsn(ALOAD, 2);
        mv.visitJumpInsn(IFNULL, exit);

        // if (!Shaders.configNormalMap) { GlStateManager.setActiveTexture(33986); GlStateManager.bindTexture(mt.norm); }
        mv.visitFieldInsn(GETSTATIC, SHADERS, "configNormalMap", "Z");
        mv.visitJumpInsn(IFNE, skipNorm);
        mv.visitLdcInsn(33986); // GL_TEXTURE2
        mv.visitMethodInsn(INVOKESTATIC, GSM, "func_179138_g", "(I)V", false);
        mv.visitVarInsn(ALOAD, 2);
        mv.visitFieldInsn(GETFIELD, MULTI_TEX, "norm", "I");
        mv.visitMethodInsn(INVOKESTATIC, GSM, "func_179144_i", "(I)V", false);

        mv.visitLabel(skipNorm);
        mv.visitFrame(F_APPEND, 2, new Object[]{ITEX, MULTI_TEX}, 0, null);
        // if (!Shaders.configSpecularMap) { GlStateManager.setActiveTexture(33987); GlStateManager.bindTexture(mt.spec); }
        mv.visitFieldInsn(GETSTATIC, SHADERS, "configSpecularMap", "Z");
        mv.visitJumpInsn(IFNE, skipSpec);
        mv.visitLdcInsn(33987); // GL_TEXTURE3
        mv.visitMethodInsn(INVOKESTATIC, GSM, "func_179138_g", "(I)V", false);
        mv.visitVarInsn(ALOAD, 2);
        mv.visitFieldInsn(GETFIELD, MULTI_TEX, "spec", "I");
        mv.visitMethodInsn(INVOKESTATIC, GSM, "func_179144_i", "(I)V", false);

        mv.visitLabel(skipSpec);
        mv.visitFrame(F_SAME, 0, null, 0, null);
        // GlStateManager.setActiveTexture(33984); // GL_TEXTURE0
        mv.visitLdcInsn(33984);
        mv.visitMethodInsn(INVOKESTATIC, GSM, "func_179138_g", "(I)V", false);

        mv.visitLabel(exit);
        mv.visitFrame(F_FULL, 1, new Object[]{CI}, 0, null);
        mv.visitInsn(RETURN);
        mv.visitMaxs(1, 3);
        mv.visitEnd();

        super.visitEnd();
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: PatchDeferredNS <input.jar> <output.class>");
        }
        byte[] original;
        try (JarFile jar = new JarFile(args[0]);
             var input = jar.getInputStream(jar.getJarEntry(MIXIN + ".class"))) {
            original = input.readAllBytes();
        }
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original));
        if (!sha.equals(ORIGINAL_SHA256)) {
            throw new IllegalArgumentException("Unexpected MixinShaders.class SHA-256: " + sha);
        }
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, 0);
        reader.accept(new PatchDeferredNS(writer), 0);
        byte[] patched = writer.toByteArray();
        ClassNode result = new ClassNode();
        new ClassReader(patched).accept(result, 0);
        for (var method : result.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(result.name, method);
        }
        Files.write(Path.of(args[1]), patched);
    }
}
