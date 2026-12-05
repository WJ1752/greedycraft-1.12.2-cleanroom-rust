package github.kasuminova.stellarcore.client.model.vanillacache;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class PortableModelFingerprint {
    private PortableModelFingerprint() {}

    public static boolean hasModels(File root) throws IOException {
        if (root == null) return true;
        if (!root.isFile()) return !EnvironmentFingerprint.collectTrackedFiles(root).isEmpty();
        try (ZipFile archive = new ZipFile(root)) {
            Enumeration<? extends ZipEntry> entries = archive.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.isDirectory() && EnvironmentFingerprint.isTrackedResource(entry.getName())) return true;
            }
            return false;
        }
    }

    public static long checksum(Path file) throws IOException {
        CRC32 checksum = new CRC32();
        byte[] buffer = new byte[16 * 1024];
        try (InputStream input = Files.newInputStream(file)) {
            int count;
            while ((count = input.read(buffer)) != -1) checksum.update(buffer, 0, count);
        }
        return checksum.getValue();
    }
}
