import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.*;

/** Test only: run installed action/matcher bytecode with a minimal game API fixture. */
public final class ExtractRecipeFixtures {
    public static void main(String[] args) throws Exception {
        String owner = "crafttweaker/mc1120/recipes/MCRecipeManager$ActionRemoveRecipesNoIngredients";
        Path runtime = Paths.get(args[1]);
        Path fixtures = Paths.get(args[2]);
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode original = JeiFoamPatchIO.read(jar, owner);
            ClassNode renamed = new ClassNode();
            original.accept(new ClassRemapper(renamed, new SimpleRemapper(owner, "OriginalRemovalAction")));
            JeiFoamPatchIO.write(renamed, fixtures);
            ClassNode patched = new ClassNode();
            new ClassReader(Files.readAllBytes(runtime.resolve(owner + ".class"))).accept(patched, 0);
            renamed = new ClassNode();
            patched.accept(new ClassRemapper(renamed, new SimpleRemapper(owner, "IndexedRemovalAction")));
            JeiFoamPatchIO.write(renamed, fixtures);
            String stack = "crafttweaker/mc1120/item/MCItemStack";
            ClassNode actualStack = JeiFoamPatchIO.read(jar, stack);
            ClassNode fixtureStack = new ClassNode();
            new ClassReader(Files.readAllBytes(fixtures.resolve(stack + ".class"))).accept(fixtureStack, 0);
            for (MethodNode method : actualStack.methods) {
                if (method.name.equals("getInternal")
                        || ((method.name.equals("matches") || method.name.equals("matchesExact"))
                        && method.desc.equals("(Lcrafttweaker/api/item/IItemStack;)Z"))) {
                    fixtureStack.methods.removeIf(m -> m.name.equals(method.name) && m.desc.equals(method.desc));
                    fixtureStack.methods.add(method);
                }
            }
            JeiFoamPatchIO.write(fixtureStack, fixtures);
        }
        System.out.println("Fixture matchers and both action implementations use installed original bytecode.");
    }
}
