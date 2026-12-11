package greedycraft.startupblitz;

import java.nio.ByteOrder;
import org.lwjgl.opengl.GL11;

/** One atlas array instead of an equally large native buffer plus a heap copy. */
public final class AtlasReadback {
    private AtlasReadback() {}

    public static int[] read(int width, int height) {
        int[] pixels = new int[Math.multiplyExact(width, height)];
        GL11.glGetTexImage(3553, 0, 32993, 33639, pixels);
        // The original ByteBuffer.allocateDirect has BIG_ENDIAN byte order, even
        // on x86. Preserve its IntBuffer.get values, not native-order ARGB.
        if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN)
            for (int i = 0; i < pixels.length; i++) pixels[i] = Integer.reverseBytes(pixels[i]);
        return pixels;
    }
}
