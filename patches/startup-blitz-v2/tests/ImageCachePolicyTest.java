import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import javax.imageio.stream.ImageInputStream;
import greedycraft.resourcefastpath.ImageCachePolicy;

/** Decode real PNG bytes with identical ImageIO providers and both stream policies. */
public final class ImageCachePolicyTest {
    static final class Sample {
        final String name; final byte[] png; long expected;
        Sample(String name, byte[] png) { this.name = name; this.png = png; }
    }
    static long fingerprint(BufferedImage image) {
        if (image == null) return -1;
        long value = image.getWidth() * 31L + image.getHeight();
        int[] rgb = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
        for (int pixel : rgb) value = value * 31 + pixel;
        return value;
    }
    public static void main(String[] args) throws Exception {
        ImageIO.setCacheDirectory(new File(args[1]));
        List<Sample> samples = new ArrayList<Sample>();
        for (String line : Files.readAllLines(Paths.get(args[0]), java.nio.charset.StandardCharsets.UTF_8)) {
            String[] parts = line.split("\t", 2);
            try (ZipFile jar = new ZipFile(parts[0]); java.io.InputStream in = jar.getInputStream(jar.getEntry(parts[1]))) {
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192]; for (int n; (n = in.read(buffer)) != -1;) bytes.write(buffer, 0, n);
                samples.add(new Sample(line, bytes.toByteArray()));
            }
        }
        System.setProperty("gc112.resource.diskImageCache", "true");
        ImageIO.setUseCache(true); ImageCachePolicy.configure();
        if (!ImageIO.getUseCache()) throw new AssertionError("Explicit opt-out respected");
        System.clearProperty("gc112.resource.diskImageCache");
        ImageCachePolicy.configure();
        if (ImageIO.getUseCache()) throw new AssertionError("Policy applied");
        for (Sample sample : samples.subList(0, Math.min(128, samples.size())))
            ImageIO.read(new ByteArrayInputStream(sample.png));
        long[] times = new long[2];
        for (int pass = 0; pass < 2; pass++) {
            ImageIO.setUseCache(pass == 0);
            try (ImageInputStream probe = ImageIO.createImageInputStream(new ByteArrayInputStream(samples.get(0).png))) {
                if (probe.isCachedFile() != (pass == 0) || probe.isCachedMemory() != (pass == 1))
                    throw new AssertionError("Actual ImageIO cache implementation");
            }
            long start = System.nanoTime();
            for (Sample sample : samples) {
                long actual = fingerprint(ImageIO.read(new ByteArrayInputStream(sample.png)));
                if (pass == 0) sample.expected = actual;
                else if (sample.expected != actual) throw new AssertionError("Image differs: " + sample.name);
            }
            times[pass] = System.nanoTime() - start;
        }
        System.out.printf(java.util.Locale.ROOT,
                "PNG corpus=%d disk-cache=%.3fms memory-cache=%.3fms speedup=%.3fx identical-pixels%n",
                samples.size(), times[0] / 1e6, times[1] / 1e6, (double) times[0] / times[1]);
        if (new File(args[1]).list().length != 0) throw new AssertionError("Image cache files leaked");
        System.out.println("PASS ImageIO policy: same readers, dimensions, alpha and pixels; opt-out; no leaked temp files");
    }
}
