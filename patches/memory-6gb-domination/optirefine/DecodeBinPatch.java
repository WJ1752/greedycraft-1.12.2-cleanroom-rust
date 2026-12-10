import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Uses Cleanroom's installed decoder, without initializing the game or patch manager. */
public final class DecodeBinPatch {
    public static void main(String[] args) throws Exception {
        Method decode = Class.forName("com.cleanroommc.util.patch.BinDelta")
                .getDeclaredMethod("decode", byte[].class, byte[].class);
        decode.setAccessible(true);
        byte[] result = (byte[]) decode.invoke(null, Files.readAllBytes(Paths.get(args[0])),
                Files.readAllBytes(Paths.get(args[1])));
        Files.write(Paths.get(args[2]), result);
    }
}
