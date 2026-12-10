import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Arrays;

/** Offline inspection only: use Cleanroom's decoder to materialize one class. */
public final class DecodeEvidence {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("source binpatch output");
        byte[] source = Files.readAllBytes(Paths.get(args[0]));
        byte[] patch = Files.readAllBytes(Paths.get(args[1]));
        byte[] expected = Arrays.copyOf(patch, 32);
        byte[] actual = MessageDigest.getInstance("SHA-256").digest(source);
        if (!Arrays.equals(expected, actual)) throw new IllegalStateException("Binpatch source hash mismatch");
        Class<?> type = Class.forName("com.cleanroommc.util.patch.BinDelta");
        Method decode = type.getDeclaredMethod("decode", byte[].class, byte[].class);
        decode.setAccessible(true);
        byte[] result = (byte[]) decode.invoke(null, source, Arrays.copyOfRange(patch, 32, patch.length));
        Path output = Paths.get(args[2]);
        Files.createDirectories(output.getParent());
        Files.write(output, result);
        System.out.println("Decoded FurnaceRecipes evidence using installed Cleanroom BinDelta; no JAR modified.");
    }
}
