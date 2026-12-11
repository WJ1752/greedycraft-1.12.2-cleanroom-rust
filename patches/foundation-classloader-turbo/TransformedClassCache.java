package top.outlands.foundation.boot;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.CodeSigner;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.security.Timestamp;
import java.security.cert.CertificateFactory;
import java.security.cert.CertPath;
import java.util.Date;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;
import java.util.jar.Attributes;
import java.util.jar.Manifest;

/** Persistent cache of transformations whose changes are safe to replay. */
public final class TransformedClassCache {
    private static final int MAGIC = 0x47434331;
    private static final int VERSION = 4;
    private static final HashSet<String> PURE_TRANSFORMERS = new HashSet<>(Set.of(
            "optifine.OptiFineClassTransformer",
            "net.minecraftforge.fml.common.asm.transformers.DeobfuscationTransformer",
            "net.minecraftforge.fml.common.asm.transformers.AccessTransformer",
            "net.minecraftforge.fml.common.asm.transformers.ModAccessTransformer",
            "net.minecraftforge.fml.common.asm.transformers.SideTransformer",
            "net.minecraftforge.fml.common.asm.transformers.EventSubscriptionTransformer",
            "net.minecraftforge.fml.common.asm.transformers.ItemStackTransformer",
            "net.minecraftforge.fml.common.asm.transformers.ItemBlockTransformer",
            "net.minecraftforge.fml.common.asm.transformers.ItemBlockSpecialTransformer",
            "net.minecraftforge.fml.common.asm.transformers.PotionEffectTransformer",
            "com.guichaguri.betterfps.transformers.MathTransformer",
            "greedycraft.resourcefastpath.PreinitReloadTransformer",
            "greedycraft.resourcefastpath.ResourceFastpathTransformer",
            "greedycraft.resourcefastpath.ResourceFastpathExtraTransformer",
            "greedycraft.abyssalcraftstartup.SupporterListTransformer",
            "com.cleanroommc.cleanroom.compatibility.CompatibilityTransformer",
            "net.minecraftforge.fml.common.asm.transformers.PatchingTransformer",
            "net.minecraftforge.fml.common.asm.transformers.FieldRedirectTransformer",
            "net.minecraftforge.fml.common.asm.transformers.LWJGLTransformer",
            "net.minecraftforge.fml.common.asm.transformers.MarkerTransformer",
            "net.minecraftforge.fml.common.asm.transformers.ModAPITransformer",
            "net.minecraftforge.fml.common.asm.transformers.SoundEngineFixTransformer",
            "net.minecraftforge.fml.common.asm.transformers.TerminalTransformer",
            "pl.asie.foamfix.coremod.FoamFixTransformer",
            "pl.asie.mage.core.SmoothWaterTransformer",
            "pl.asie.mage.core.EntityRendererTransformer",
            "pl.asie.mage.core.TextureAtlasSpriteTransformer",
            "biggerpacketsplz.ClassTransformer",
            "invtweaks.forge.asm.ContainerTransformer",
            "mods.betterfoliage.loader.BetterFoliageTransformer",
            "hellfirepvp.astralsorcery.core.AstralTransformer",
            "team.chisel.ctm.client.asm.CTMTransformer",
            "com.tterrag.blur.BlurTransformer"));
    private static final ThreadLocal<ArrayDeque<Pending>> CACHEABLE_STACK = new ThreadLocal<>();
    private static final Map<String, Entry> index = new HashMap<>();
    private static String[] playKeys;
    private static int[] playUrlIndex;
    private static long[] playOffset;
    private static int[] playLength;
    private static String[] playSourcePath;
    private static Map<String, String> playTransformedNames;
    private static int playbackEntryCount;
    private static final Map<String, Integer> urlIndices = new HashMap<>();
    private static final List<UrlEntry> urls = new ArrayList<>();
    private static volatile boolean initialized;
    private static volatile boolean enabled;
    private static volatile boolean recording;
    private static volatile boolean playback;
    private static volatile boolean gameplayFlushPaused;
    private static volatile boolean startupFinalFlushRequested;
    private static Map<String, AtomicInteger> disqualifyingTransformers;
    private static final AtomicInteger hitCount = new AtomicInteger();
    private static volatile int recordCount;
    private static volatile int lastFlushedCount;
    private static volatile long lastRecordNanos;
    private static Thread worker;
    private static boolean hookRegistered;
    private static String fingerprint;
    private static Path binPath;
    private static Path idxPath;
    private static Path tmpPath;
    private static OutputStream output;
    private static FileChannel input;
    private static final Object inputLock = new Object();
    private static final ReentrantReadWriteLock mmapLock = new ReentrantReadWriteLock();
    private static Arena mmapArena;
    private static MemorySegment mappedBin;
    private static Thread unmapWorker;
    private static volatile long lastHitNanos;
    private static volatile long playbackStartNanos;
    private static long offset;
    private static MethodHandle manifestPackage;

    private TransformedClassCache() {
    }

    private record Entry(String transformedName, String sourcePath, int urlIndex, long offset, int length) {
    }

    private record Pending(String transformedName, boolean cacheable) {
    }

    private record UrlEntry(String url, byte[] manifestBytes, Manifest manifest, CodeSource codeSource,
                            CodeSigner[] signers, byte[] encodedSigners) {
    }

    private static boolean enabled() {
        if (!initialized) {
            initialize();
        }
        return enabled;
    }

    private static synchronized void initialize() {
        if (initialized) {
            return;
        }
        try {
            String dir = System.getProperty("gc112.classCache.dir", "");
            fingerprint = System.getProperty("gc112.classCache.fingerprint", "");
            if (Boolean.getBoolean("gc112.classCache.disable") || dir.isBlank() || fingerprint.isBlank()) {
                return;
            }
            String safe = fingerprint.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
            if (safe.isEmpty()) {
                return;
            }
            String prefix = "transformed-classes-" + safe.substring(0, Math.min(16, safe.length()));
            Path directory = Path.of(dir);
            Files.createDirectories(directory);
            try (var stale = Files.newDirectoryStream(directory, "transformed-classes-*")) {
                for (Path path : stale) {
                    if (!path.getFileName().toString().startsWith(prefix) && Files.isRegularFile(path)) {
                        Files.deleteIfExists(path);
                    }
                }
            }
            binPath = directory.resolve(prefix + ".bin");
            idxPath = directory.resolve(prefix + ".idx");
            tmpPath = directory.resolve(prefix + ".bin.tmp");
            if (Files.isRegularFile(binPath) && Files.isRegularFile(idxPath)) {
                try {
                    readIndex();
                    input = FileChannel.open(binPath, StandardOpenOption.READ);
                    initializeMappedView();
                    playback = true;
                    if (Foundation.LOGGER != null) {
                        Foundation.LOGGER.info("[GC112-ClassCache] Playback enabled: {} entries from {}", playbackEntryCount, idxPath.getFileName());
                    }
                } catch (IOException | RuntimeException ex) {
                    if (Foundation.LOGGER != null) {
                        Foundation.LOGGER.warn("[GC112-ClassCache] Playback index load failed ({}), rebuilding", ex.toString());
                    }
                    closeResources();
                    index.clear();
                    clearPlaybackIndex();
                    urls.clear();
                    Files.deleteIfExists(binPath);
                    Files.deleteIfExists(idxPath);
                }
            }
            if (!playback) {
                output = new BufferedOutputStream(Files.newOutputStream(tmpPath), 65536);
                disqualifyingTransformers = new ConcurrentHashMap<>();
                recording = true;
                if (!hookRegistered) {
                    Runtime.getRuntime().addShutdownHook(new Thread(TransformedClassCache::finish,
                            "transformed-class-cache-shutdown"));
                    hookRegistered = true;
                }
                worker = new Thread(TransformedClassCache::quietFlush, "transformed-class-cache-flush");
                worker.setDaemon(true);
                worker.start();
            }
            enabled = true;
        } catch (IOException | RuntimeException ignored) {
            closeResources();
            enabled = recording = playback = false;
        } finally {
            initialized = true;
        }
    }

    private static void readIndex() throws IOException {
        long binSize = Files.size(binPath);
        try (DataInputStream data = new DataInputStream(new BufferedInputStream(Files.newInputStream(idxPath)))) {
            if (data.readInt() != MAGIC || data.readInt() != VERSION || !fingerprint.equals(data.readUTF())) {
                throw new IOException("Cache fingerprint or format mismatch");
            }
            int urlCount = data.readInt();
            if (urlCount < 0 || urlCount > Files.size(idxPath) / 6) {
                throw new IOException("Invalid URL count");
            }
            for (int i = 0; i < urlCount; i++) {
                String url = data.readUTF();
                int length = data.readInt();
                if (length < 0 || length > Files.size(idxPath)) {
                    throw new IOException("Invalid manifest length");
                }
                byte[] bytes = data.readNBytes(length);
                if (bytes.length != length) {
                    throw new IOException("Truncated manifest");
                }
                Manifest manifest = length == 0 ? null : new Manifest(new ByteArrayInputStream(bytes));
                if (!hasPackageAttributes(manifest)) manifest = null;
                URL baseUrl = url.startsWith("jar:") && url.endsWith("!/")
                        ? new URL(url.substring(4, url.length() - 2))
                        : new URL(url);
                CodeSigner[] signers = readSigners(data, Files.size(idxPath));
                urls.add(new UrlEntry(url, null, manifest, new CodeSource(baseUrl, signers), signers, null));
            }
            int count = data.readInt();
            if (count < 0 || count > Files.size(idxPath) / 24) {
                throw new IOException("Invalid entry count");
            }
            int capacity = 2;
            while ((long) count * 100 > (long) capacity * 65) {
                if (capacity >= 1 << 30) throw new IOException("Playback index too large");
                capacity <<= 1;
            }
            playKeys = new String[capacity];
            playUrlIndex = new int[capacity];
            playOffset = new long[capacity];
            playLength = new int[capacity];
            playSourcePath = new String[capacity];
            playTransformedNames = new HashMap<>();
            for (int i = 0; i < count; i++) {
                String name = data.readUTF();
                String transformedName = data.readUTF();
                String sourcePath = data.readUTF();
                int urlIndex = data.readInt();
                long entryOffset = data.readLong();
                int length = data.readInt();
                if (urlIndex < 0 || urlIndex >= urls.size() || entryOffset < 0
                        || length <= 0 || entryOffset > binSize - length) {
                    throw new IOException("Invalid cache entry");
                }
                int slot = playbackSlot(name, true);
                if (playKeys[slot] == null) playbackEntryCount++;
                playKeys[slot] = name;
                playUrlIndex[slot] = urlIndex;
                playOffset[slot] = entryOffset;
                playLength[slot] = length;
                String defaultPath = name.replace('.', '/') + ".class";
                playSourcePath[slot] = sourcePath.equals(defaultPath) ? null : sourcePath;
                if (name.equals(transformedName)) playTransformedNames.remove(name);
                else playTransformedNames.put(name, transformedName);
            }
        }
    }

    static boolean hasPackageAttributes(Manifest manifest) {
        if (manifest == null) return false;
        if (!manifest.getEntries().isEmpty()) return true;
        var attributes = manifest.getMainAttributes();
        return attributes.containsKey(Attributes.Name.SEALED)
                || attributes.containsKey(Attributes.Name.SPECIFICATION_TITLE)
                || attributes.containsKey(Attributes.Name.SPECIFICATION_VERSION)
                || attributes.containsKey(Attributes.Name.SPECIFICATION_VENDOR)
                || attributes.containsKey(Attributes.Name.IMPLEMENTATION_TITLE)
                || attributes.containsKey(Attributes.Name.IMPLEMENTATION_VERSION)
                || attributes.containsKey(Attributes.Name.IMPLEMENTATION_VENDOR);
    }

    private static int playbackSlot(String name, boolean insert) {
        if (playKeys == null || name == null) return -1;
        int mask = playKeys.length - 1;
        int slot = (name.hashCode() ^ (name.hashCode() >>> 16)) & mask;
        while (true) {
            String key = playKeys[slot];
            if (key == null) return insert ? slot : -1;
            if (key.equals(name)) return slot;
            slot = (slot + 1) & mask;
        }
    }

    private static void clearPlaybackIndex() {
        playKeys = null;
        playUrlIndex = null;
        playOffset = null;
        playLength = null;
        playSourcePath = null;
        playTransformedNames = null;
        playbackEntryCount = 0;
    }

    private static byte[] encodeSigners(CodeSigner[] signers) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream data = new DataOutputStream(bytes)) {
            data.writeInt(signers == null ? 0 : signers.length);
            if (signers != null) for (CodeSigner signer : signers) {
                byte[] path = signer.getSignerCertPath().getEncoded("PkiPath");
                data.writeInt(path.length);
                data.write(path);
                Timestamp timestamp = signer.getTimestamp();
                data.writeBoolean(timestamp != null);
                if (timestamp != null) {
                    data.writeLong(timestamp.getTimestamp().getTime());
                    byte[] timestampPath = timestamp.getSignerCertPath().getEncoded("PkiPath");
                    data.writeInt(timestampPath.length);
                    data.write(timestampPath);
                }
            }
        }
        return bytes.toByteArray();
    }

    private static CertPath readCertPath(DataInputStream data, CertificateFactory factory, long size)
            throws Exception {
        int length = data.readInt();
        if (length <= 0 || length > size) throw new IOException("Invalid certificate path length");
        byte[] bytes = data.readNBytes(length);
        if (bytes.length != length) throw new IOException("Truncated certificate path");
        return factory.generateCertPath(new ByteArrayInputStream(bytes), "PkiPath");
    }

    private static CodeSigner[] readSigners(DataInputStream data, long size) throws IOException {
        int count = data.readInt();
        if (count < 0 || count > size / 9) throw new IOException("Invalid signer count");
        if (count == 0) return null;
        try {
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            CodeSigner[] signers = new CodeSigner[count];
            for (int i = 0; i < count; i++) {
                CertPath path = readCertPath(data, factory, size);
                Timestamp timestamp = null;
                if (data.readBoolean()) {
                    long millis = data.readLong();
                    timestamp = new Timestamp(new Date(millis), readCertPath(data, factory, size));
                }
                signers[i] = new CodeSigner(path, timestamp);
            }
            return signers;
        } catch (Exception failure) {
            throw new IOException("Invalid cached signers", failure);
        }
    }

    public static boolean beginTransform(int transformerCount, String transformedName, byte[] bytes) {
        return enabled() && recording && transformerCount >= 10 && bytes != null && transformedName != null
                && !TransformerHolder.explicitTransformers.containsKey(transformedName)
                && !transformedName.startsWith("org.spongepowered.") && !transformedName.contains(".mixin.")
                && !transformedName.endsWith("Mixin") && !transformedName.contains("$Mixin");
    }

    public static boolean isPureTransformer(String transformerClassName) {
        // ASMTransformerWrapper.getWrapperName uses exactly this prefix.
        if (transformerClassName != null && transformerClassName.startsWith("$wrapper.")) {
            transformerClassName = transformerClassName.substring(9);
        }
        return PURE_TRANSFORMERS.contains(transformerClassName);
    }

    public static void endTransform(String transformedName, boolean cacheable) {
        if (recording) {
            ArrayDeque<Pending> stack = CACHEABLE_STACK.get();
            if (stack == null) {
                stack = new ArrayDeque<>();
                CACHEABLE_STACK.set(stack);
            }
            stack.push(new Pending(transformedName, cacheable));
        }
    }

    public static boolean checkPureTransformer(Object transformer) {
        String name = transformer.getClass().getName();
        if (isPureTransformer(name)) return true;
        if (recording && disqualifyingTransformers != null) {
            disqualifyingTransformers.computeIfAbsent(name, key -> new AtomicInteger()).incrementAndGet();
        }
        return false;
    }

    public static boolean consumeCacheable() {
        if (!enabled()) {
            return false;
        }
        ArrayDeque<Pending> stack = CACHEABLE_STACK.get();
        boolean result = stack != null && !stack.isEmpty() && stack.pop().cacheable;
        if (stack != null && stack.isEmpty()) {
            CACHEABLE_STACK.remove();
        }
        return result;
    }

    private static boolean consumeCacheable(String transformedName) {
        if (!recording) {
            return false;
        }
        ArrayDeque<Pending> stack = CACHEABLE_STACK.get();
        if (stack == null) {
            return false;
        }
        // Discard incomplete definitions above this class without losing its outer caller.
        while (!stack.isEmpty()) {
            Pending pending = stack.pop();
            if (pending.transformedName.equals(transformedName)) {
                if (stack.isEmpty()) {
                    CACHEABLE_STACK.remove();
                }
                return pending.cacheable;
            }
        }
        CACHEABLE_STACK.remove();
        return false;
    }

    public static Class<?> tryLoad(ActualClassLoader loader, String name) {
        if (!enabled() || !playback) {
            return null;
        }
        try {
            int slot = playbackSlot(name, false);
            if (slot < 0) return null;
            String transformedName = playTransformedNames.getOrDefault(name, name);
            int urlIndex = playUrlIndex[slot];
            long entryOffset = playOffset[slot];
            int length = playLength[slot];
            Class<?> existing = loader.getCachedClasses().get(transformedName);
            if (existing != null) {
                return existing;
            }
            byte[] bytes = new byte[length];
            boolean copied = false;
            mmapLock.readLock().lock();
            try {
                if (mappedBin != null) {
                    MemorySegment.copy(mappedBin, ValueLayout.JAVA_BYTE, entryOffset, bytes, 0, length);
                    copied = true;
                }
            } finally {
                mmapLock.readLock().unlock();
            }
            if (!copied) {
                readInput(entryOffset, bytes);
            }
            UrlEntry urlEntry = urls.get(urlIndex);
            int lastDot = transformedName.lastIndexOf('.');
            if (lastDot > 0 && !transformedName.startsWith("net.minecraft.")) {
                String pkg = transformedName.substring(0, lastDot);
                if (loader.getDefinedPackage(pkg) == null) {
                    try {
                        definePackage(loader, pkg, urlEntry);
                    } catch (IllegalArgumentException race) {
                        if (loader.getDefinedPackage(pkg) == null) {
                            throw race;
                        }
                    }
                }
            }
            CodeSource cs = urlEntry.url.startsWith("jar:") && urlEntry.url.endsWith("!/")
                    ? new CodeSource(new URL(urlEntry.url + (playSourcePath[slot] == null
                            ? name.replace('.', '/') + ".class" : playSourcePath[slot])), urlEntry.signers)
                    : urlEntry.codeSource;
            Class<?> c = loader.defineClass(transformedName, bytes, cs);
            lastHitNanos = System.nanoTime();
            hitCount.incrementAndGet();
            return c;
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static void readInput(long entryOffset, byte[] bytes) throws IOException {
        synchronized (inputLock) {
            if (input == null || !input.isOpen()) input = FileChannel.open(binPath, StandardOpenOption.READ);
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) {
                int read = input.read(buffer, entryOffset + buffer.position());
                if (read <= 0) throw new IOException("Truncated class cache");
            }
        }
    }

    private static void definePackage(ActualClassLoader loader, String pkg, UrlEntry entry) throws IOException {
        if (entry.manifest == null) {
            loader.definePackage(pkg);
            return;
        }
        try {
            MethodHandle handle;
            synchronized (TransformedClassCache.class) {
                if (manifestPackage == null) {
                    manifestPackage = MethodHandles.privateLookupIn(ActualClassLoader.class, MethodHandles.lookup())
                            .findSpecial(URLClassLoader.class, "definePackage",
                                    MethodType.methodType(Package.class, String.class, Manifest.class, URL.class),
                                    ActualClassLoader.class);
                }
                handle = manifestPackage;
            }
            handle.invoke(loader, pkg, entry.manifest, entry.codeSource.getLocation());
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IOException("Cannot define cached class package", failure);
        }
    }

    public static void record(String name, String transformedName, URL codeSourceUrl, CodeSigner[] signers,
                              Manifest manifest, byte[] transformedBytes) {
        if (!consumeCacheable() || !recording || codeSourceUrl == null
                || transformedBytes == null || transformedBytes.length == 0) {
            return;
        }
        recordBytes(name, transformedName, codeSourceUrl, signers, manifest, transformedBytes);
    }

    public static void record(String name, String transformedName, CodeSource codeSource,
                              Manifest manifest, byte[] transformedBytes) {
        record(consumeCacheable(transformedName), name, transformedName, codeSource, manifest, transformedBytes);
    }

    public static void record(boolean cacheable, String name, String transformedName, CodeSource codeSource,
                              Manifest manifest, byte[] transformedBytes) {
        if (!cacheable || !recording || codeSource == null || codeSource.getLocation() == null
                || transformedBytes == null || transformedBytes.length == 0) {
            return;
        }
        recordBytes(name, transformedName, codeSource.getLocation(), codeSource.getCodeSigners(), manifest, transformedBytes);
    }

    private static void recordBytes(String name, String transformedName, URL codeSourceUrl,
                                   CodeSigner[] signers, Manifest manifest, byte[] transformedBytes) {
        synchronized (TransformedClassCache.class) {
            if (!recording || index.containsKey(name)) {
                return;
            }
            try {
                String rawUrl = codeSourceUrl.toExternalForm();
                if (!rawUrl.startsWith("jar:file:") && !rawUrl.startsWith("file:")) {
                    return;
                }
                int bang = rawUrl.startsWith("jar:") ? rawUrl.indexOf("!/") : -1;
                String url = bang > 4 ? rawUrl.substring(0, bang + 2) : rawUrl;
                String sourcePath = bang > 4 && bang + 2 < rawUrl.length()
                        ? rawUrl.substring(bang + 2) : name.replace('.', '/') + ".class";
                byte[] encodedSigners;
                String urlKey;
                try {
                    encodedSigners = encodeSigners(signers);
                    urlKey = url + '\0' + HexFormat.of().formatHex(
                            MessageDigest.getInstance("SHA-256").digest(encodedSigners));
                } catch (Exception ignored) {
                    return;
                }
                Integer urlIndex = urlIndices.get(urlKey);
                if (urlIndex == null) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    if (manifest != null) {
                        manifest.write(bytes);
                    }
                    urlIndex = urls.size();
                    urls.add(new UrlEntry(url, bytes.toByteArray(), null, null,
                            signers == null ? null : signers.clone(), encodedSigners));
                    urlIndices.put(urlKey, urlIndex);
                }
                output.write(transformedBytes);
                Entry entry = new Entry(transformedName, sourcePath, urlIndex, offset, transformedBytes.length);
                offset += transformedBytes.length;
                index.put(name, entry);
                if (!name.equals(transformedName)) {
                    index.put(transformedName, entry);
                }
                lastRecordNanos = System.nanoTime();
                recordCount++;
            } catch (IOException | RuntimeException ignored) {
                recording = false;
                closeResources();
            }
        }
    }

    public static synchronized void flush() {
        if (!enabled() || !recording || recordCount <= lastFlushedCount) {
            return;
        }
        publish(false);
    }

    private static void publish(boolean finishing) {
        Path idxTmp = idxPath.resolveSibling(idxPath.getFileName() + ".tmp");
        Path binPub = binPath.resolveSibling(binPath.getFileName() + ".pub");
        try {
            output.flush();
            if (finishing) {
                output.close();
                output = null;
                move(tmpPath, binPath);
            } else {
                Files.copy(tmpPath, binPub, StandardCopyOption.REPLACE_EXISTING);
                move(binPub, binPath);
            }
            try (DataOutputStream data = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(idxTmp)))) {
                data.writeInt(MAGIC);
                data.writeInt(VERSION);
                data.writeUTF(fingerprint);
                data.writeInt(urls.size());
                for (UrlEntry entry : urls) {
                    data.writeUTF(entry.url);
                    data.writeInt(entry.manifestBytes.length);
                    data.write(entry.manifestBytes);
                    data.write(entry.encodedSigners);
                }
                data.writeInt(index.size());
                for (Map.Entry<String, Entry> item : index.entrySet()) {
                    Entry entry = item.getValue();
                    data.writeUTF(item.getKey());
                    data.writeUTF(entry.transformedName);
                    data.writeUTF(entry.sourcePath);
                    data.writeInt(entry.urlIndex);
                    data.writeLong(entry.offset);
                    data.writeInt(entry.length);
                }
            }
            move(idxTmp, idxPath);
            lastFlushedCount = recordCount;
            if (Foundation.LOGGER != null) {
                Foundation.LOGGER.info("[GC112-ClassCache] Flushed: {} entries, disqualifiers(top-5)={}",
                        recordCount, disqualifierSummary());
            }
        } catch (IOException | RuntimeException ignored) {
            // A later quiet-period flush can retry; the previous index remains usable.
        }
    }

    private static String disqualifierSummary() {
        return disqualifyingTransformers.entrySet().stream()
                .map(entry -> Map.entry(entry.getKey(), entry.getValue().get()))
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(5).map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining(", ", "[", "]"));
    }

    private static void move(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void quietFlush() {
        Thread current = Thread.currentThread();
        try {
            while (!current.isInterrupted()) {
                Thread.sleep(2000);
                synchronized (TransformedClassCache.class) {
                    if (worker != current || !recording) {
                        return;
                    }
                    if (gameplayFlushPaused) {
                        // One startup snapshot on this daemon, then only finish() persists gameplay.
                        if (startupFinalFlushRequested) {
                            startupFinalFlushRequested = false;
                            flush();
                        }
                        return;
                    }
                    if (recordCount >= 15000 && recordCount > lastFlushedCount
                            && System.nanoTime() - lastRecordNanos >= 5_000_000_000L) {
                        flush();
                    }
                }
            }
        } catch (InterruptedException ignored) {
            current.interrupt();
        }
    }

    private static synchronized void finish() {
        if (recording && recordCount > lastFlushedCount) {
            publish(true);
        } else if (recording && output != null && recordCount > 0) {
            try {
                output.close();
                output = null;
                move(tmpPath, binPath);
            } catch (IOException | RuntimeException ignored) {
                // The last published snapshot is still valid.
            }
        }
        recording = false;
        closeResources();
    }

    private static void initializeMappedView() throws IOException {
        long binSize = input.size();
        if (binSize == 0 || Boolean.getBoolean("gc112.classCache.disableMmap")) {
            return;
        }
        mmapLock.writeLock().lock();
        try {
            Arena arena = Arena.ofShared();
            try {
                mappedBin = input.map(FileChannel.MapMode.READ_ONLY, 0L, binSize, arena);
            } catch (IOException | RuntimeException failure) {
                arena.close();
                return; // Mapping is optional; positional reads remain available.
            }
            mmapArena = arena;
            playbackStartNanos = lastHitNanos = System.nanoTime();
            unmapWorker = new Thread(TransformedClassCache::quietUnmap, "transformed-class-cache-unmap");
            unmapWorker.setDaemon(true);
            unmapWorker.start();
        } finally {
            mmapLock.writeLock().unlock();
        }
    }

    private static void quietUnmap() {
        Thread current = Thread.currentThread();
        try {
            while (!current.isInterrupted()) {
                Thread.sleep(1000);
                mmapLock.writeLock().lock();
                try {
                    if (unmapWorker != current || mappedBin == null) {
                        return;
                    }
                    long now = System.nanoTime();
                    if (hitCount.get() >= 15000 && now - lastHitNanos >= 8_000_000_000L
                            || now - playbackStartNanos >= 150_000_000_000L) {
                        releaseMappedView();
                        return;
                    }
                } finally {
                    mmapLock.writeLock().unlock();
                }
            }
        } catch (InterruptedException ignored) {
            current.interrupt();
        }
    }

    /** Unmap playback bytes while leaving the positional-read channel available. */
    public static void releaseMappedView() {
        mmapLock.writeLock().lock();
        try {
            if (unmapWorker != null) {
                unmapWorker.interrupt();
                unmapWorker = null;
            }
            if (mmapArena != null) {
                mmapArena.close();
            }
            mappedBin = null;
            mmapArena = null;
        } finally {
            mmapLock.writeLock().unlock();
        }
    }

    /** Release startup archive handles, mapped bytes, and the playback channel. */
    public static void releaseIdleResources() {
        DirectZipClassReader.releaseIdleNow();
        if (recording && !gameplayFlushPaused) {
            // Do not acquire the publishing monitor or perform cache I/O on the render thread.
            startupFinalFlushRequested = recordCount > lastFlushedCount;
            gameplayFlushPaused = true;
        }
        if (!playback) return;
        releaseMappedView();
        synchronized (inputLock) {
            if (input != null) {
                try { input.close(); } catch (IOException ignored) { }
                input = null;
            }
        }
    }

    private static void closeResources() {
        releaseMappedView();
        if (output != null) {
            try {
                output.close();
            } catch (IOException ignored) {
                // Closing is best effort after a cache failure.
            }
            output = null;
        }
        synchronized (inputLock) {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                    // Closing is best effort after a cache failure.
                }
                input = null;
            }
        }
    }

    public static synchronized void resetForTest() {
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        closeResources();
        index.clear();
        clearPlaybackIndex();
        urlIndices.clear();
        urls.clear();
        disqualifyingTransformers = null;
        CACHEABLE_STACK.remove();
        enabled = recording = playback = false;
        gameplayFlushPaused = startupFinalFlushRequested = false;
        hitCount.set(0);
        recordCount = lastFlushedCount = 0;
        lastRecordNanos = offset = 0;
        lastHitNanos = playbackStartNanos = 0;
        fingerprint = null;
        binPath = idxPath = tmpPath = null;
        manifestPackage = null;
        initialized = false;
    }

    public static int getHitCount() {
        return enabled() ? hitCount.get() : 0;
    }

    public static int getRecordCount() {
        return enabled() ? recordCount : 0;
    }

    public static boolean isPlaybackMode() {
        return enabled() && playback;
    }
}
