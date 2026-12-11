package pl.asie.patchy;

import com.google.common.collect.Table;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassVisitor;
import pl.asie.foamfix.coremod.patches.BlockPosPatch;
import pl.asie.patchy.handlers.TransformerHandlerClassVisitor;

/** Exact whitelist for the sole global transformer in FoamFix 0.10.14. */
public final class FoamFixFastPath {
    public static final TransformerFunction<ClassVisitor> BLOCK_POS = BlockPosPatch::patchOtherClass;
    private static volatile byte[][] markers = { ascii("BlockPos"), ascii("Vec3i") };

    private FoamFixFastPath() {}

    public static boolean canSkip(Table<?, ?, ?> locals, Map<?, ?> globals,
            Map<?, ?> handlers, String name, byte[] data) {
        if (data == null || locals.containsRow(name)) return false;
        if (globals.isEmpty()) return true;
        // Identity, not class name, recognizes only our audited registration.
        // Byte[], ClassNode, additional visitors, and replacement handlers fail closed.
        if (globals.size() != 1) return false;
        Object value = globals.get(ClassVisitor.class);
        if (!(value instanceof List)) return false;
        List<?> visitors = (List<?>) value;
        if (visitors.size() != 1 || visitors.get(0) != BLOCK_POS) return false;
        Object handler = handlers.get(ClassVisitor.class);
        if (handler == null || handler.getClass() != TransformerHandlerClassVisitor.class) return false;
        byte[][] snapshot = markers;
        for (int i = 0; i < snapshot.length; i++) {
            if (contains(data, snapshot[i])) return false;
        }
        return true;
    }

    // Called only when the original visitor recognizes a mutable subclass.
    // Its subsequent users may have no BlockPos/Vec3i substring at all.
    public static synchronized void mutableOwnerAdded(String name) {
        if (name.contains("BlockPos") || name.contains("Vec3i")) return;
        byte[] encoded = modifiedUtf8(name);
        for (byte[] marker : markers) if (Arrays.equals(marker, encoded)) return;
        byte[][] next = Arrays.copyOf(markers, markers.length + 1);
        next[markers.length] = encoded;
        markers = next;
    }

    private static byte[] ascii(String value) {
        byte[] result = new byte[value.length()];
        for (int i = 0; i < result.length; i++) result[i] = (byte) value.charAt(i);
        return result;
    }

    private static byte[] modifiedUtf8(String value) {
        byte[] result = new byte[value.length() * 3];
        int n = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != 0 && c < 128) result[n++] = (byte) c;
            else if (c < 2048) {
                result[n++] = (byte) (192 | c >> 6);
                result[n++] = (byte) (128 | c & 63);
            } else {
                result[n++] = (byte) (224 | c >> 12);
                result[n++] = (byte) (128 | c >> 6 & 63);
                result[n++] = (byte) (128 | c & 63);
            }
        }
        return Arrays.copyOf(result, n);
    }

    private static boolean contains(byte[] data, byte[] marker) {
        outer: for (int i = 0, limit = data.length - marker.length; i <= limit; i++) {
            if (data[i] != marker[0]) continue;
            for (int j = 1; j < marker.length; j++)
                if (data[i + j] != marker[j]) continue outer;
            return true;
        }
        return false;
    }
}
