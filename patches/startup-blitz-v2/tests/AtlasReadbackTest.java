import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import greedycraft.startupblitz.AtlasReadback;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.sdl.SDLVideo;

/** Actual hidden SDL/OpenGL context: byte-for-byte old/new GPU readback. */
public final class AtlasReadbackTest {
    static final java.util.List<IntBuffer> retained = new java.util.ArrayList<IntBuffer>();
    static void check(boolean b, String message) { if (!b) throw new AssertionError(message); }
    static long directBytes() {
        for (BufferPoolMXBean b : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class))
            if (b.getName().equals("direct")) return b.getMemoryUsed();
        throw new AssertionError("Missing direct buffer pool");
    }

    static void lifecycle(String jarPath) throws Exception {
        final String listenerName = "io.github.phantamanta44.mekores.client.ClientEventListener";
        try (java.util.jar.JarFile jar = new java.util.jar.JarFile(jarPath)) {
            ClassLoader loader = new ClassLoader(AtlasReadbackTest.class.getClassLoader()) {
                @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                    if (!name.equals(listenerName)) return super.loadClass(name, resolve);
                    Class<?> type = findLoadedClass(name);
                    if (type == null) try (java.io.InputStream in = jar.getInputStream(jar.getJarEntry(name.replace('.', '/') + ".class"))) {
                        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                        byte[] b = new byte[8192]; for (int n; (n = in.read(b)) != -1;) out.write(b, 0, n);
                        byte[] bytes = out.toByteArray(); type = defineClass(name, bytes, 0, bytes.length);
                    } catch (Exception e) { throw new ClassNotFoundException(name, e); }
                    if (resolve) resolveClass(type); return type;
                }
            };
            Class<?> type = loader.loadClass(listenerName); Object listener = type.getConstructor().newInstance();
            java.lang.reflect.Method stitch = type.getMethod("onTextureStitch", net.minecraftforge.client.event.TextureStitchEvent.Post.class);
            java.lang.reflect.Method evict = type.getMethod("getAndEvictCachedAtlas");
            java.lang.reflect.Method gui = type.getMethod("onGuiOpen", net.minecraftforge.client.event.GuiOpenEvent.class);
            int texture = GL11.glGenTextures(); GL11.glBindTexture(3553, texture);
            try {
                int[] pixels = new int[32 * 64];
                for (int i = 0; i < pixels.length; i++) pixels[i] = i * 0x25619bfb;
                GL11.glTexImage2D(3553, 0, 32856, 32, 64, 0, 32993, 33639, pixels);
                int caches = io.github.phantamanta44.mekores.MekOres.PROXY.caches;
                Object event = new net.minecraftforge.client.event.TextureStitchEvent.Post(
                        new net.minecraft.client.renderer.texture.TextureMap(texture));
                stitch.invoke(listener, event);
                check(io.github.phantamanta44.mekores.MekOres.PROXY.caches == caches + 1, "Colour callback preserved");
                io.github.phantamanta44.mekores.client.CachedAtlas atlas =
                        (io.github.phantamanta44.mekores.client.CachedAtlas) evict.invoke(null);
                check(atlas.width == 32 && atlas.data.length == pixels.length, "Cache dimensions");
                for (int i = 0; i < pixels.length; i++) {
                    int expected = java.nio.ByteOrder.nativeOrder() == java.nio.ByteOrder.LITTLE_ENDIAN
                            ? Integer.reverseBytes(pixels[i]) : pixels[i];
                    check(atlas.data[i] == expected, "Lifecycle original pixel encoding");
                }
                try { evict.invoke(null); throw new AssertionError("Cache not evicted"); }
                catch (java.lang.reflect.InvocationTargetException expected) {
                    check(expected.getCause() instanceof IllegalStateException, "Original eviction precondition");
                }
                stitch.invoke(listener, event); evict.invoke(null); // F3+T/repeated reload.
                GL11.glTexImage2D(3553, 0, 32856, 16, 16, 0, 32993, 33639, (ByteBuffer) null);
                caches = io.github.phantamanta44.mekores.MekOres.PROXY.caches;
                stitch.invoke(listener, event);
                check(io.github.phantamanta44.mekores.MekOres.PROXY.caches == caches, "Small atlas ignored");
                int errors = io.github.phantamanta44.mekores.MekOres.errors;
                stitch.invoke(listener, new net.minecraftforge.client.event.TextureStitchEvent.Post(null));
                check(io.github.phantamanta44.mekores.MekOres.errors == errors + 1, "Original exception path");
                int menus = io.github.phantamanta44.mekores.MekOres.PROXY.menus;
                gui.invoke(listener, new net.minecraftforge.client.event.GuiOpenEvent(new net.minecraft.client.gui.GuiScreen()));
                check(io.github.phantamanta44.mekores.MekOres.PROXY.menus == menus, "Non-menu GUI ignored");
                gui.invoke(listener, new net.minecraftforge.client.event.GuiOpenEvent(new net.minecraft.client.gui.GuiMainMenu()));
                check(io.github.phantamanta44.mekores.MekOres.PROXY.menus == menus + 1, "Menu callback preserved");
                System.out.println("PASS actual listener lifecycle: cache, eviction, colour callback, reload, small atlas, error, GUI " + jarPath);
            } finally { GL11.glDeleteTextures(texture); }
        }
    }

    static void sample(int width, int height) {
        int id = GL11.glGenTextures(); GL11.glBindTexture(3553, id);
        GL11.glTexImage2D(3553, 0, 32856, width, height, 0, 32993, 33639, (ByteBuffer) null);
        // Initialize every row, including partially transparent pixels. No large
        // upload array is retained while the readback allocations are measured.
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) row[x] = x * 0x1f123bb5 ^ y * 0x6547bafb;
            GL11.glTexSubImage2D(3553, 0, 0, y, width, 1, 32993, 33639, row);
        }
        GL11.glFinish();
        long directAtStart = directBytes();
        long start = System.nanoTime();
        IntBuffer oldBuffer = ByteBuffer.allocateDirect(4 * width * height).asIntBuffer();
        retained.add(oldBuffer);
        GL11.glGetTexImage(3553, 0, 32993, 33639, oldBuffer);
        int[] old = new int[oldBuffer.remaining()]; oldBuffer.get(old);
        long originalNanos = System.nanoTime() - start;
        long directAfterOld = directBytes();
        start = System.nanoTime();
        int[] candidate = AtlasReadback.read(width, height);
        long candidateNanos = System.nanoTime() - start;
        long directAfterNew = directBytes();
        check(Arrays.equals(old, candidate), "GPU pixel/endianness equivalence " + width + "x" + height);
        check(directAfterNew == directAfterOld, "Candidate allocated no direct atlas buffer");
        // Unrelated tiny buffers in JDK/LWJGL can be cleaned during the 256 MiB
        // allocation's GC. The retained atlas itself has the exact known capacity.
        check(Math.abs((directAfterOld - directAtStart) - 4L * width * height) < 65536,
                "Original direct allocation size: delta=" + (directAfterOld - directAtStart));
        check(GL11.glGetError() == 0, "OpenGL reports no error");
        // Access after the measurement keeps the original buffer alive for accounting.
        check(oldBuffer.capacity() == candidate.length, "Same pixel count");
        System.out.printf(java.util.Locale.ROOT,
                "GPU %dx%d original=%.3fms candidate=%.3fms avoided-direct=%.3fMiB pixels=%d identical%n",
                width, height, originalNanos / 1e6, candidateNanos / 1e6,
                (4L * width * height) / 1048576.0, candidate.length);
        GL11.glDeleteTextures(id);
    }

    public static void main(String[] args) throws Exception {
        check(SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO), "SDL init");
        long window = SDLVideo.SDL_CreateWindow("GC112 offscreen readback verifier", 32, 32,
                SDLVideo.SDL_WINDOW_OPENGL | SDLVideo.SDL_WINDOW_HIDDEN);
        check(window != 0, "Hidden SDL window");
        long context = SDLVideo.SDL_GL_CreateContext(window);
        check(context != 0 && SDLVideo.SDL_GL_MakeCurrent(window, context), "SDL GL context");
        try {
            GL.createCapabilities();
            System.out.println("GPU " + GL11.glGetString(7937) + " / " + GL11.glGetString(7938));
            sample(17, 31); sample(128, 256); sample(8192, 8192);
            lifecycle(args[0]); lifecycle(args[1]);
            System.out.println("PASS GPU readback: original GL format/type, all pixels, alpha, dimensions, zero direct allocation");
        } finally {
            GL.setCapabilities(null); SDLVideo.SDL_GL_DestroyContext(context);
            SDLVideo.SDL_DestroyWindow(window); SDLInit.SDL_Quit();
        }
    }
}
