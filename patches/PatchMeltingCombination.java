import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchMeltingCombination implements Opcodes {
    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode recipe = JeiFoamPatchIO.read(jar, "slimeknights/tconstruct/library/smeltery/MeltingRecipe");
            String stack = "Lnet/minecraft/item/ItemStack;";
            String match = "Lslimeknights/mantle/util/RecipeMatch;";
            MethodNode method = JeiFoamPatchIO.method(recipe, "matches", "(" + stack + ")Z");
            JeiFoamPatchIO.call(method, "slimeknights/tconstruct/library/utils/ListUtil", "getListFrom");
            JeiFoamPatchIO.call(method, "slimeknights/mantle/util/RecipeMatch", "matches");
            method.instructions.clear();
            method.localVariables.clear();
            method.visitVarInsn(ALOAD, 0);
            method.visitFieldInsn(GETFIELD, recipe.name, "input", match);
            method.visitVarInsn(ALOAD, 1);
            method.visitMethodInsn(INVOKESTATIC, "slimeknights/mantle/util/SingleStackCombination",
                    "matches", "(" + match + stack + ")Z", false);
            method.visitInsn(IRETURN);
            JeiFoamPatchIO.write(recipe, Path.of(args[1]));
        }
    }
}
