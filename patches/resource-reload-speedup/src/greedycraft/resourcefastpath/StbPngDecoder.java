package greedycraft.resourcefastpath;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import javax.imageio.ImageIO;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/** STB fast path for standard PNGs, with ImageIO as the exact compatibility path. */
public final class StbPngDecoder {
    private static final int SCRATCH_CAP = 65536;
    private static final ThreadLocal<byte[]> READ_BUF = ThreadLocal.withInitial(() -> new byte[16384]);
    private static final int STREAM_CAP = 262144;
    private static final ThreadLocal<byte[]> STREAM_BUF = ThreadLocal.withInitial(() -> new byte[16384]);
    private static final ThreadLocal<ByteBuffer> DIRECT_BUF = ThreadLocal.withInitial(() -> MemoryUtil.memAlloc(SCRATCH_CAP));

    private StbPngDecoder() { }

    public static BufferedImage decode(InputStream input) throws IOException {
        byte[] buf = STREAM_BUF.get(); int len = 0;
        try {
            while (true) {
                if (len == buf.length) {
                    int next = input.read();
                    if (next == -1) break;
                    int capacity = buf.length <= Integer.MAX_VALUE / 2 ? buf.length * 2 : Integer.MAX_VALUE;
                    if (capacity <= len) throw new IOException("Encoded image too large");
                    buf = Arrays.copyOf(buf, capacity);
                    if (capacity <= STREAM_CAP) STREAM_BUF.set(buf);
                    buf[len++] = (byte) next;
                }
                int count = input.read(buf, len, buf.length - len);
                if (count == -1) break;
                if (count == 0) {
                    int next = input.read();
                    if (next == -1) break;
                    buf[len++] = (byte) next;
                } else len += count;
            }
        } finally {
            if (input != null) {
                try { input.close(); } catch (IOException ignored) { }
            }
        }
        if (!isPlain8BitPng(buf, len)) return ImageIO.read(new ByteArrayInputStream(buf, 0, len));
        ByteBuffer source = null, pixels = null;
        boolean allocatedSource = false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (len <= SCRATCH_CAP) {
                source = DIRECT_BUF.get();
                source.clear();
            } else {
                source = MemoryUtil.memAlloc(len);
                allocatedSource = true;
            }
            source.put(buf, 0, len).flip();
            IntBuffer width = stack.mallocInt(1), height = stack.mallocInt(1), channels = stack.mallocInt(1);
            pixels = STBImage.stbi_load_from_memory(source, width, height, channels, 4);
            if (pixels == null) return ImageIO.read(new ByteArrayInputStream(buf, 0, len));
            int w = width.get(0), h = height.get(0);
            if (w <= 0 || h <= 0 || (long) w * h > Integer.MAX_VALUE / 4) return ImageIO.read(new ByteArrayInputStream(buf, 0, len));
            BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            int[] dst = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
            int pixelCount = w * h;
            IntBuffer rgba = pixels.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            rgba.get(dst, 0, pixelCount);
            for (int i = 0; i < pixelCount; i++) {
                int v = dst[i];
                dst[i] = (v & 0xFF00FF00) | ((v & 0xFF) << 16) | ((v >>> 16) & 0xFF);
            }
            return image;
        } catch (RuntimeException | LinkageError failure) {
            return ImageIO.read(new ByteArrayInputStream(buf, 0, len));
        } finally {
            try { if (pixels != null) STBImage.stbi_image_free(pixels); }
            finally { if (allocatedSource && source != null) MemoryUtil.memFree(source); }
        }
    }

    public static void clearScratch() { READ_BUF.remove(); STREAM_BUF.remove(); }

    public static boolean supportsPng(byte[] data) { return isPlain8BitPng(data, data.length); }

    private static boolean isPlain8BitPng(byte[] data, int len) {
        if (len < 33 || data[0] != (byte) 137 || data[1] != 80 || data[2] != 78 || data[3] != 71
                || data[4] != 13 || data[5] != 10 || data[6] != 26 || data[7] != 10) return false;
        int offset = 8; boolean header = false;
        while (offset <= len - 12) {
            long length = ((long) (data[offset] & 255) << 24) | ((long) (data[offset + 1] & 255) << 16)
                    | ((long) (data[offset + 2] & 255) << 8) | (data[offset + 3] & 255);
            if (length > len - offset - 12L) return false;
            int type = (data[offset + 4] & 255) << 24 | (data[offset + 5] & 255) << 16
                    | (data[offset + 6] & 255) << 8 | data[offset + 7] & 255;
            if (!header) {
                int bitDepth = data[offset + 16] & 255;
                int colorType = data[offset + 17] & 255;
                if (type != 0x49484452 || length != 13) return false;
                boolean ok = (colorType == 2 || colorType == 6) ? (bitDepth == 8)
                        : (colorType == 3 && (bitDepth == 1 || bitDepth == 2 || bitDepth == 4 || bitDepth == 8));
                if (!ok) return false;
                header = true;
            }
            if (type == 0x69434350) return false;
            if (type == 0x49454e44) return header;
            offset += (int) length + 12;
        }
        return false;
    }
}
