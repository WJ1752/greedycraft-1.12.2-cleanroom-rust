import greedycraft.resourcefastpath.ResourceFastpathExtraTransformer;
import greedycraft.resourcefastpath.ResourcePathIndex;
import greedycraft.resourcefastpath.StbPngDecoder;
import greedycraft.resourcefastpath.StartupFastHelper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import javax.imageio.ImageIO;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;

public final class ResourceFastpathVerifier {
    private static int checked;
    private ResourceFastpathVerifier() { }

    public static void main(String[] args) throws Exception {
        Path root = new java.io.File(args[0]).toPath();
        verifyTransform(root.resolve("instance/game/mods/base-1.12.2-3.13.0.jar"),
                "com/teamacronymcoders/base/util/files/DirectoryResourcePack.class",
                "com.teamacronymcoders.base.util.files.DirectoryResourcePack");
        verifyTransform(root.resolve("instance/game/mods/ResourceLoader-MC1.12.1-1.5.3.jar"),
                "lumien/resourceloader/loader/NormalResourceLoader.class",
                "lumien.resourceloader.loader.NormalResourceLoader");
        Path minecraft = root.resolve("instance/versions/1.12.2/1.12.2.jar");
        verifyTransform(minecraft, "cev.class", "net.minecraft.client.resources.SimpleReloadableResourceManager");
        verifyTransform(minecraft, "cdt.class", "net.minecraft.client.renderer.texture.TextureUtil");
        verifyTransform(minecraft, "cek.class", "net.minecraft.client.resources.FolderResourcePack");
        verifyTransform(minecraft, "ceg.class", "net.minecraft.client.resources.DefaultResourcePack");
        verifyTransform(minecraft, "bib.class", "net.minecraft.client.Minecraft");
        verifyTransform(findMod(root, "quark"), "vazkii/quark/management/feature/RightClickAddToShulkerBox.class",
                "vazkii.quark.management.feature.RightClickAddToShulkerBox");
        verifyTransform(findMod(root, "llibrary"), "net/ilexiconn/llibrary/client/ClientProxy.class",
                "net.ilexiconn.llibrary.client.ClientProxy");
        verifyStartupHelpers();
        verifyTransform(findMod(root, "optirefine"), "mods/Hileb/optirefine/optifine/resources/ForgeResourcePacks.class",
                "mods.Hileb.optirefine.optifine.resources.ForgeResourcePacks");
        verifyTransform(findMod(root, "codechickenlib"), "codechicken/lib/model/loader/blockstate/CCBlockStateLoader.class",
                "codechicken.lib.model.loader.blockstate.CCBlockStateLoader");
        verifyTransform(findMod(root, "avaritia-"), "morph/avaritia/recipe/AvaritiaRecipeManager.class",
                "morph.avaritia.recipe.AvaritiaRecipeManager");
        verifyTransform(findMod(root, "foamfix-"), "pl/asie/foamfix/client/deduplicator/Deduplicator.class",
                "pl.asie.foamfix.client.deduplicator.Deduplicator");
        verifyTransform(findMod(root, "endercore-"), "com/enderio/core/common/tweaks/BottleFluidCapability$BottleTweak.class",
                "com.enderio.core.common.tweaks.BottleFluidCapability$BottleTweak");
        verifyTransform(findMod(root, "tinkerscomplement-"), "knightminer/tcomplement/library/TCompRegistry.class",
                "knightminer.tcomplement.library.TCompRegistry");
        benchmarkImages(root);
        benchmarkIndex(root);
        System.out.println("ASM BasicVerifier and idempotency passed for 15 real classes; " + checked + " methods");
    }

    private static Path findMod(Path root, String prefix) throws Exception {
        try (java.util.stream.Stream<Path> paths = Files.list(root.resolve("instance/game/mods"))) {
            return paths.filter(p -> p.getFileName().toString().toLowerCase(java.util.Locale.ROOT).startsWith(prefix)
                    && p.toString().endsWith(".jar")).findFirst().orElseThrow(() -> new AssertionError("Missing mod " + prefix));
        }
    }

    private static void verifyStartupHelpers() throws Exception {
        java.util.List<Object> list = new java.util.ArrayList<Object>();
        list.add("example:custom_box");
        Object[] locations = {null, "example:custom_box", "minecraft:purple_shulker_box", "example:stone", new String("example:custom_box")};
        for (int phase = 0; phase < 3; phase++) {
            for (Object loc : locations) for (boolean any : new boolean[] {false, true}) {
                boolean expected = loc != null && (list.contains(loc) || any && loc.toString().contains("shulker_box"));
                if (StartupFastHelper.isShulkerBox(loc, list, any) != expected) throw new AssertionError("Shulker differential phase " + phase);
            }
            if (phase == 0) list.add("example:stone");
            else list = new java.util.ArrayList<Object>();
        }
        final java.util.List<Object> stable = java.util.Collections.singletonList("example:custom_box");
        java.util.concurrent.ExecutorService threads = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.List<java.util.concurrent.Future<?>> tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int worker = 0; worker < 2; worker++) tasks.add(threads.submit(() -> {
                for (int i = 0; i < 10000; i++) {
                    if (!StartupFastHelper.isShulkerBox("minecraft:shulker_box", stable, true)
                            || StartupFastHelper.isShulkerBox("minecraft:shulker_box", stable, false)) throw new AssertionError("Concurrent shulker cache");
                }
            }));
            for (java.util.concurrent.Future<?> task : tasks) task.get();
        } finally { threads.shutdownNow(); }
        final int[] calls = {0};
        Object counted = new Object() { @Override public String toString() { calls[0]++; return "example:shulker_box"; } };
        for (int i = 0; i < 100; i++) if (!StartupFastHelper.isShulkerBox(counted, stable, true)) throw new AssertionError("Cached shulker");
        if (calls[0] != 1) throw new AssertionError("Repeated shulker string allocation");
        String online = System.getProperty("gc112.allowOnlinePatrons");
        String skip = System.getProperty("gc112.disableSearchTreeSkip");
        try {
            System.clearProperty("gc112.allowOnlinePatrons");
            java.util.concurrent.Future<?> offline = (java.util.concurrent.Future<?>) StartupFastHelper.offlinePatronsFuture("invalid://must-not-be-read/llibrary_patrons.json");
            if (!offline.isDone() || offline.get() != null) throw new AssertionError("Offline patrons future");
            System.setProperty("gc112.disableSearchTreeSkip", "true");
            if (StartupFastHelper.shouldSkipVanillaItemSearchTree()) throw new AssertionError("Search skip opt-out");
            System.clearProperty("gc112.disableSearchTreeSkip");
            if (StartupFastHelper.shouldSkipVanillaItemSearchTree()) throw new AssertionError("Search skip missing FoamFix");
        } finally {
            if (online == null) System.clearProperty("gc112.allowOnlinePatrons"); else System.setProperty("gc112.allowOnlinePatrons", online);
            if (skip == null) System.clearProperty("gc112.disableSearchTreeSkip"); else System.setProperty("gc112.disableSearchTreeSkip", skip);
        }
        System.out.println("Startup helpers passed: shulker differential, list/size invalidation, concurrent access, cached strings, offline patrons, search fallback");
    }

    private static void verifyTransform(Path jar, String entry, String name) throws Exception {
        byte[] original;
        try (JarFile file = new JarFile(jar.toFile(), false); InputStream in = file.getInputStream(file.getJarEntry(entry))) {
            if (in == null) throw new AssertionError("Missing class " + entry);
            original = readAll(in);
        }
        byte[] transformed = new ResourceFastpathExtraTransformer().transform(name, name, original);
        if (transformed == original || java.util.Arrays.equals(transformed, original))
            throw new AssertionError("Transformer did not change " + name);
        byte[] repeated = new ResourceFastpathExtraTransformer().transform(name, name, transformed);
        if (!java.util.Arrays.equals(transformed, repeated)) throw new AssertionError("Non-idempotent transform " + name);
        ClassNode type = new ClassNode(); new ClassReader(transformed).accept(type, ClassReader.EXPAND_FRAMES);
        for (MethodNode method : type.methods) {
            if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) continue;
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(type.name, method); checked++;
        }
    }

    private static void benchmarkImages(Path root) throws Exception {
        long imageIoNanos = 0, fastNanos = 0; int compared = 0, stbEligible = 0;
        Path mods = root.resolve("instance/game/mods");
        try (java.util.stream.Stream<Path> paths = Files.list(mods)) {
            for (Path path : (Iterable<Path>) paths.filter(p -> p.toString().endsWith(".jar")).sorted()::iterator) {
                try (JarFile jar = new JarFile(path.toFile(), false)) {
                    Enumeration<JarEntry> entries = jar.entries();
                    while (entries.hasMoreElements() && compared < 3000) {
                        JarEntry entry = entries.nextElement();
                        if (entry.isDirectory() || !entry.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".png")) continue;
                        byte[] bytes; try (InputStream in = jar.getInputStream(entry)) { bytes = readAll(in); }
                        long start = System.nanoTime(); BufferedImage baseline = ImageIO.read(new ByteArrayInputStream(bytes)); imageIoNanos += System.nanoTime() - start;
                        if (StbPngDecoder.supportsPng(bytes)) stbEligible++;
                        start = System.nanoTime(); BufferedImage fast = StbPngDecoder.decode(new ByteArrayInputStream(bytes)); fastNanos += System.nanoTime() - start;
                        if (!samePixels(baseline, fast)) throw new AssertionError("PNG pixels differ: " + path.getFileName() + "!/" + entry.getName());
                        compared++;
                    }
                }
                if (compared >= 3000) break;
            }
        }
        if (compared < 3000) throw new AssertionError("Only verified " + compared + " mod PNGs (need 3000)");
        System.out.println("PNG pixel equality: " + compared + " files; STB-eligible=" + stbEligible
                + "; ImageIO/STB-path speedup=" + ratio(imageIoNanos, fastNanos) + "x");
    }

    private static void benchmarkIndex(Path root) {
        Object pack = new Object(); Object key = "assets/example/textures/test.png";
        ResourcePathIndex.remember(true, pack, key);
        Path file = root.resolve("instance/versions/1.12.2/1.12.2.jar");
        int rounds = 250000; boolean sink = false;
        long start = System.nanoTime();
        for (int i = 0; i < rounds; i++) sink ^= ResourcePathIndex.lookup(pack, key).booleanValue();
        long indexed = System.nanoTime() - start;
        start = System.nanoTime();
        for (int i = 0; i < rounds; i++) sink ^= Files.exists(file);
        long filesystem = System.nanoTime() - start;
        ResourcePathIndex.clear();
        System.out.println("Resource existence lookup speedup=" + ratio(filesystem, indexed) + "x; sink=" + sink);
    }

    private static boolean samePixels(BufferedImage a, BufferedImage b) {
        if (a == null || b == null) return a == b;
        if (a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) return false;
        int width = a.getWidth(), height = a.getHeight(); int[] left = new int[width], right = new int[width];
        for (int y = 0; y < height; y++) {
            a.getRGB(0, y, width, 1, left, 0, width); b.getRGB(0, y, width, 1, right, 0, width);
            if (!java.util.Arrays.equals(left, right)) return false;
        }
        return true;
    }
    private static String ratio(long slow, long fast) { return fast == 0 ? "inf" : String.format(java.util.Locale.ROOT, "%.2f", (double) slow / fast); }
    private static byte[] readAll(InputStream input) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[16384]; int n;
        while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n); return out.toByteArray();
    }
}
