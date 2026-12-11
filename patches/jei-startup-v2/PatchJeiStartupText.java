import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Avoid repeated Matcher allocations without altering search strings or retained caches. */
public final class PatchJeiStartupText implements Opcodes {
    private static final String ELEMENT = "mezz/jei/ingredients/IngredientListElement";
    private static final String HELPERS = "mezz/jei/ingredients/StartupTextHelpers";

    public static void patch(JarFile source, Path output) throws Exception {
        ClassNode info = JeiFoamPatchIO.read(source, "mezz/jei/ingredients/IngredientInformation");
        MethodNode formatting = JeiFoamPatchIO.method(info, "removeChatFormatting",
                "(Ljava/lang/String;)Ljava/lang/String;");
        MethodInsnNode original = JeiFoamPatchIO.call(formatting,
                "net/minecraft/util/text/TextFormatting", "func_110646_a");
        original.owner = HELPERS;
        original.name = "removeChatFormatting";

        ClassNode element = JeiFoamPatchIO.read(source, ELEMENT);
        MethodNode clinit = JeiFoamPatchIO.method(element, "<clinit>", "()V");
        MethodInsnNode compile = JeiFoamPatchIO.call(clinit, "java/util/regex/Pattern", "compile");
        if (!(previousCode(compile) instanceof LdcInsnNode)
                || !"\\s".equals(((LdcInsnNode) previousCode(compile)).cst)) {
            throw new IllegalStateException("Unexpected IngredientListElement whitespace pattern");
        }
        MethodNode names = JeiFoamPatchIO.method(element, "addModNameStrings",
                "(Ljava/util/Set;Ljava/lang/String;Ljava/lang/String;)V");
        List<MethodInsnNode> replacements = new ArrayList<MethodInsnNode>();
        for (AbstractInsnNode insn : names.instructions) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if ("java/util/regex/Matcher".equals(call.owner) && "replaceAll".equals(call.name)) {
                    replacements.add(call);
                }
            }
        }
        if (replacements.size() != 2) {
            throw new IllegalStateException("Expected exactly two mod name whitespace operations");
        }
        for (MethodInsnNode replace : replacements) {
            AbstractInsnNode empty = previousCode(replace);
            AbstractInsnNode matcher = previousCode(empty);
            AbstractInsnNode text = previousCode(matcher);
            AbstractInsnNode pattern = previousCode(text);
            if (!(empty instanceof LdcInsnNode) || !"".equals(((LdcInsnNode) empty).cst)
                    || !(matcher instanceof MethodInsnNode)
                    || !"java/util/regex/Pattern".equals(((MethodInsnNode) matcher).owner)
                    || !"matcher".equals(((MethodInsnNode) matcher).name)
                    || !(text instanceof VarInsnNode) || text.getOpcode() != ALOAD
                    || !(pattern instanceof FieldInsnNode) || pattern.getOpcode() != GETSTATIC
                    || !ELEMENT.equals(((FieldInsnNode) pattern).owner)
                    || !"SPACE_PATTERN".equals(((FieldInsnNode) pattern).name)) {
                throw new IllegalStateException("Unexpected mod name regex bytecode");
            }
            names.instructions.remove(pattern);
            names.instructions.remove(matcher);
            names.instructions.remove(empty);
            replace.setOpcode(INVOKESTATIC);
            replace.owner = HELPERS;
            replace.name = "removeSpaces";
            replace.desc = "(Ljava/lang/String;)Ljava/lang/String;";
            replace.itf = false;
        }
        // modIds contains at most displayModId plus actualModId; the default capacity is ten.
        MethodNode constructor = JeiFoamPatchIO.method(element, "<init>",
                "(Ljava/lang/Object;ILmezz/jei/api/ingredients/IIngredientHelper;"
                        + "Lmezz/jei/api/ingredients/IIngredientRenderer;Lmezz/jei/startup/IModIdHelper;)V");
        MethodInsnNode list = JeiFoamPatchIO.call(constructor, "java/util/ArrayList", "<init>");
        if (!"()V".equals(list.desc)) {
            throw new IllegalStateException("Unexpected mod ID list constructor");
        }
        constructor.instructions.insertBefore(list, new InsnNode(ICONST_2));
        list.desc = "(I)V";
        JeiFoamPatchIO.write(info, output);
        JeiFoamPatchIO.write(element, output);
    }

    private static AbstractInsnNode previousCode(AbstractInsnNode node) {
        AbstractInsnNode result = node.getPrevious();
        while (result != null && result.getOpcode() < 0) {
            result = result.getPrevious();
        }
        return result;
    }
}
