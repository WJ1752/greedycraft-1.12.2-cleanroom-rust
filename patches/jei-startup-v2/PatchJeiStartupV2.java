import java.nio.file.Paths;
import java.util.jar.JarFile;

public final class PatchJeiStartupV2 {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: PatchJeiStartupV2 source.jar output-directory");
        }
        try (JarFile source = new JarFile(args[0])) {
            PatchJeiErrors.patch(source, Paths.get(args[1]));
            PatchJeiRecipeIndex.patch(source, Paths.get(args[1]));
            PatchJeiStartupText.patch(source, Paths.get(args[1]));
        }
        System.out.println("PASS patched diagnostic routes, recipe UID reuse, and stateless text fast paths");
    }
}
