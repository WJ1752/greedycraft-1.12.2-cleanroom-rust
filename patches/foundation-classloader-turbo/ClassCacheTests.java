import java.io.*;
import java.lang.reflect.*;
import java.lang.foreign.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.jar.*;
import org.objectweb.asm.*;
import top.outlands.foundation.boot.*;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraft.launchwrapper.IClassNameTransformer;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;

/** Exercises the actual patched findClass and TransformerDelegate, without starting Minecraft. */
public final class ClassCacheTests implements Opcodes {
    static int checks;
    static final AtomicInteger calls = new AtomicInteger();
    static final List<IClassTransformer> pure = new ArrayList<>();
    static final String[] PURE_NAMES = {
        "net.minecraftforge.fml.common.asm.transformers.DeobfuscationTransformer",
        "net.minecraftforge.fml.common.asm.transformers.AccessTransformer",
        "net.minecraftforge.fml.common.asm.transformers.ModAccessTransformer",
        "net.minecraftforge.fml.common.asm.transformers.SideTransformer",
        "net.minecraftforge.fml.common.asm.transformers.EventSubscriptionTransformer",
        "net.minecraftforge.fml.common.asm.transformers.ItemStackTransformer",
        "net.minecraftforge.fml.common.asm.transformers.ItemBlockTransformer",
        "net.minecraftforge.fml.common.asm.transformers.ItemBlockSpecialTransformer",
        "net.minecraftforge.fml.common.asm.transformers.PotionEffectTransformer",
        "com.guichaguri.betterfps.transformers.MathTransformer"
    };
    static final String[] V4_PURE_NAMES = {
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
        "com.tterrag.blur.BlurTransformer"
    };
    static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }
    static final class Fixtures extends ClassLoader {
        Fixtures() { super(ClassCacheTests.class.getClassLoader()); }
        Class<?> define(String name, byte[] bytes) { return defineClass(name, bytes, 0, bytes.length); }
    }
    public static byte[] pureTransform(byte[] bytes) {
        calls.incrementAndGet();
        if (bytes == null) return null;
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, 0);
        reader.accept(new ClassVisitor(ASM9, writer) {
            @Override public MethodVisitor visitMethod(int a, String n, String d, String s, String[] e) {
                MethodVisitor target = super.visitMethod(a, n, d, s, e);
                if (!n.equals("value")) return target;
                return new MethodVisitor(ASM9, target) {
                    @Override public void visitLdcInsn(Object value) {
                        super.visitLdcInsn(value instanceof Integer i ? i + 1 : value);
                    }
                };
            }
        }, 0);
        return writer.toByteArray();
    }
    static byte[] transformer(String name) {
        ClassWriter w = new ClassWriter(0);
        w.visit(V21, ACC_PUBLIC, name.replace('.', '/'), null, "java/lang/Object",
                new String[]{"net/minecraft/launchwrapper/IClassTransformer"});
        constructor(w, "java/lang/Object");
        MethodVisitor m = w.visitMethod(ACC_PUBLIC, "transform", PatchClassCache.TRANSFORM, null, null);
        m.visitCode(); m.visitVarInsn(ALOAD, 3);
        m.visitMethodInsn(INVOKESTATIC, "ClassCacheTests", "pureTransform", "([B)[B", false);
        m.visitInsn(ARETURN); m.visitMaxs(1, 4); m.visitEnd(); w.visitEnd();
        return w.toByteArray();
    }
    static void constructor(ClassWriter w, String parent) {
        MethodVisitor m = w.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        m.visitCode(); m.visitVarInsn(ALOAD, 0);
        m.visitMethodInsn(INVOKESPECIAL, parent, "<init>", "()V", false);
        m.visitInsn(RETURN); m.visitMaxs(1, 1); m.visitEnd();
    }
    static byte[] fixture(String name, String parent) {
        ClassWriter w = new ClassWriter(0);
        w.visit(V21, ACC_PUBLIC, name.replace('.', '/'), null, parent.replace('.', '/'), null);
        constructor(w, parent.replace('.', '/'));
        MethodVisitor m = w.visitMethod(ACC_PUBLIC | ACC_STATIC, "value", "()I", null, null);
        m.visitCode(); m.visitLdcInsn(7); m.visitInsn(IRETURN); m.visitMaxs(1, 0); m.visitEnd(); w.visitEnd();
        return w.toByteArray();
    }
    static final class Mutating implements IClassTransformer {
        int count;
        @Override public byte[] transform(String name, String transformed, byte[] bytes) {
            if (!transformed.endsWith("C0") && !transformed.endsWith("Child")) return bytes;
            count++;
            return pureTransform(bytes);
        }
    }
    static ActualClassLoader loader(Path jar) throws Exception {
        return new ActualClassLoader(new URL[]{jar.toUri().toURL()}, ClassCacheTests.class.getClassLoader());
    }
    static int value(Class<?> c) throws Exception { return (Integer)c.getMethod("value").invoke(null); }
    static void configure(Path dir, String fingerprint) {
        TransformedClassCache.resetForTest();
        calls.set(0);
        if (dir == null) {
            System.clearProperty("gc112.classCache.dir");
            System.clearProperty("gc112.classCache.fingerprint");
        } else {
            System.setProperty("gc112.classCache.dir", dir.toString());
            System.setProperty("gc112.classCache.fingerprint", fingerprint);
        }
        System.clearProperty("gc112.classCache.disable");
        System.clearProperty("gc112.classCache.disableMmap");
        TransformerHolder.transformers.clear();
        TransformerHolder.transformers.addAll(pure);
        TransformerHolder.explicitTransformers.clear();
        TransformerHolder.renameTransformer = null;
    }
    static void verify(Path candidate) throws Exception {
        int methods = 0, classes = 0;
        try (JarFile jar = new JarFile(candidate.toFile())) {
            for (JarEntry e : Collections.list(jar.entries())) {
                String n = e.getName();
                if (n.equals(PatchClassCache.LOADER + ".class") || n.equals(PatchClassCache.DELEGATE + ".class")
                        || n.startsWith(PatchClassCache.CACHE) && n.endsWith(".class")) {
                    methods += PatchClassCache.verify(jar.getInputStream(e).readAllBytes());
                    Class.forName(n.substring(0, n.length() - 6).replace('/', '.'), false, ClassCacheTests.class.getClassLoader()).getDeclaredMethods();
                    classes++;
                }
            }
        }
        check(classes >= 3, "all integrated classes verified");
        check(TransformedClassCache.class.getProtectionDomain().getCodeSource().getLocation().toString().endsWith(candidate.getFileName().toString()),
                "runtime cache comes from candidate JAR, not compilation directory");
        System.out.println("PASS ASM BasicVerifier + JVM -Xverify:all classes=" + classes + " methods=" + methods);
    }
    static void disabled(Path jar) throws Exception {
        configure(null, "");
        try (ActualClassLoader l = loader(jar)) {
            check(value(l.loadClass("cachefixture.C0")) == 17, "disabled transforms remain live");
        }
        check(calls.get() == 10, "disabled executes original 10 transformers");
        check(TransformedClassCache.getRecordCount() == 0 && TransformedClassCache.getHitCount() == 0
                && !TransformedClassCache.isPlaybackMode(), "default cache disabled");
        for (String field : new String[]{"worker", "output", "input", "binPath"}) {
            Field f = TransformedClassCache.class.getDeclaredField(field); f.setAccessible(true);
            check(f.get(null) == null, "disabled allocates no " + field);
        }
        Field stack = TransformedClassCache.class.getDeclaredField("CACHEABLE_STACK"); stack.setAccessible(true);
        check(((ThreadLocal<?>)stack.get(null)).get() == null, "disabled does no thread-local recording");
        System.out.println("PASS disabled by default: no I/O, worker, or recording state");
    }
    static void roundtrip(Path jar, Path dir) throws Exception {
        configure(dir, "roundtrip1");
        URL location;
        try (ActualClassLoader l = loader(jar)) {
            Class<?> c = l.loadClass("cachefixture.C0");
            check(value(c) == 17, "recorded transformed behavior");
            location = c.getProtectionDomain().getCodeSource().getLocation();
            check(c.getPackage().getImplementationTitle().equals("Class cache fixture"), "live manifest title");
            check(c.getPackage().getImplementationVersion().equals("10.1"), "live manifest version");
            check(TransformedClassCache.getRecordCount() == 1, "recorded one class");
            TransformedClassCache.flush();
        }
        configure(dir, "roundtrip1");
        try (ActualClassLoader l = loader(jar)) {
            Class<?> c = l.loadClass("cachefixture.C0");
            check(TransformedClassCache.isPlaybackMode(), "playback index read");
            check(TransformedClassCache.getHitCount() >= 1, "cache playback hit");
            check(value(c) == 17 && calls.get() == 0, "identical behavior without transformers");
            check(c.getProtectionDomain().getCodeSource().getLocation().equals(location), "identical CodeSource location");
            check(c.getPackage().getImplementationTitle().equals("Class cache fixture"), "cached manifest title");
            check(c.getPackage().getImplementationVersion().equals("10.1"), "cached manifest version");
            check(l.loadClass("cachefixture.C0") == c, "repeat load class identity");
        }
        System.out.println("PASS record/flush/fresh-loader playback: behavior, CodeSource, manifest title/version");
    }
    static byte[] manifestBytes(Manifest manifest) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        manifest.write(bytes);
        return bytes.toByteArray();
    }
    static void compactPlayback(Path jar, Path dir) throws Exception {
        configure(dir, "compactindex");
        Manifest trivial = new Manifest();
        trivial.getMainAttributes().putValue("Manifest-Version", "1.0");
        Manifest implementation = new Manifest();
        implementation.getMainAttributes().putValue("Manifest-Version", "1.0");
        implementation.getMainAttributes().putValue("Implementation-Version", "9.2");
        Manifest sealed = new Manifest();
        sealed.getMainAttributes().putValue("Manifest-Version", "1.0");
        sealed.getMainAttributes().put(Attributes.Name.SEALED, "true");
        String root = "jar:" + jar.toUri().toURL() + "!/";
        byte[] classBytes = runTransformers(pure, "cachefixture.C0", "cachefixture.C0",
                fixture("cachefixture.C0", "java.lang.Object"));
        String prefix = "transformed-classes-compactindex";
        Files.write(dir.resolve(prefix + ".bin"), classBytes);
        try (DataOutputStream index = new DataOutputStream(Files.newOutputStream(dir.resolve(prefix + ".idx")))) {
            index.writeInt(0x47434331); index.writeInt(4); index.writeUTF("compactindex");
            index.writeInt(3);
            for (Manifest manifest : new Manifest[]{trivial, implementation, sealed}) {
                index.writeUTF(root);
                byte[] bytes = manifestBytes(manifest);
                index.writeInt(bytes.length); index.write(bytes); index.writeInt(0);
            }
            int count = 10003;
            index.writeInt(count);
            writeIndexEntry(index, "collision.Aa", "cachefixture.C0", "cachefixture/obf.class", 1, classBytes.length);
            writeIndexEntry(index, "collision.BB", "cachefixture.C0", "cachefixture/obf.class", 2, classBytes.length);
            writeIndexEntry(index, "cachefixture.C0", "cachefixture.C0", "cachefixture/C0.class", 1, classBytes.length);
            for (int i = 0; i < 10000; i++) {
                String name = String.format(Locale.ROOT, "compact.Entry%05d", i);
                writeIndexEntry(index, name, name, name.replace('.', '/') + ".class", 0, classBytes.length);
            }
        }
        configure(dir, "compactindex");
        check(TransformedClassCache.isPlaybackMode(), "compact playback index loaded");
        check(((Map<?, ?>)cacheField("index").get(null)).isEmpty(), "playback leaves recording map empty");
        int count = cacheField("playbackEntryCount").getInt(null);
        String[] keys = (String[])cacheField("playKeys").get(null);
        check(count == 10003 && count <= keys.length * 0.65, "10,003-entry playback table load factor");
        Map<?, ?> transformed = (Map<?, ?>)cacheField("playTransformedNames").get(null);
        check(transformed.size() == 2, "only differing transformed-name aliases retained");
        Method slot = TransformedClassCache.class.getDeclaredMethod("playbackSlot", String.class, boolean.class);
        slot.setAccessible(true);
        check("collision.Aa".hashCode() == "collision.BB".hashCode(), "fixture names share a hash");
        int aa = (Integer)slot.invoke(null, "collision.Aa", false);
        int bb = (Integer)slot.invoke(null, "collision.BB", false);
        check(aa >= 0 && bb >= 0 && aa != bb, "linear probing distinguishes colliding keys");
        check((Integer)slot.invoke(null, "compact.Entry09999", false) >= 0, "large-table final entry hit");
        check((Integer)slot.invoke(null, "compact.Missing", false) == -1, "large-table miss");
        List<?> urls = (List<?>)cacheField("urls").get(null);
        Field retainedManifest = urls.get(0).getClass().getDeclaredField("manifest"); retainedManifest.setAccessible(true);
        check(retainedManifest.get(urls.get(0)) == null, "Manifest-Version-only table entry dropped");
        check(retainedManifest.get(urls.get(1)) != null && retainedManifest.get(urls.get(2)) != null,
                "Implementation-Version and Sealed manifests retained");
        Method hasPackageAttributes = TransformedClassCache.class.getDeclaredMethod("hasPackageAttributes", Manifest.class);
        hasPackageAttributes.setAccessible(true);
        check(!(Boolean)hasPackageAttributes.invoke(null, trivial)
                && (Boolean)hasPackageAttributes.invoke(null, implementation)
                && (Boolean)hasPackageAttributes.invoke(null, sealed), "manifest package-attribute policy");
        try (ActualClassLoader loader = loader(jar)) {
            Class<?> alias = TransformedClassCache.tryLoad(loader, "collision.Aa");
            check(alias != null && alias.getName().equals("cachefixture.C0") && value(alias) == 17,
                    "obfuscated playback alias defines transformed class");
            check(alias.getProtectionDomain().getCodeSource().getLocation().toString().endsWith("!/cachefixture/obf.class"),
                    "obfuscated alias preserves v4 resource CodeSource");
            check(alias.getPackage().getImplementationVersion().equals("9.2"), "retained playback manifest reaches package");
            check(TransformedClassCache.tryLoad(loader, "cachefixture.C0") == alias, "transformed-name alias resolves same class");
            check(TransformedClassCache.tryLoad(loader, "compact.Missing") == null, "tryLoad playback miss");
        }
        configure(null, "");
        System.out.println("PASS compact playback index: 10,003 entries, collisions, aliases, misses, manifest retention and v4 CodeSource");
    }
    static void writeIndexEntry(DataOutputStream index, String name, String transformedName, String sourcePath,
                                int urlIndex, int length) throws IOException {
        index.writeUTF(name); index.writeUTF(transformedName); index.writeUTF(sourcePath);
        index.writeInt(urlIndex); index.writeLong(0L); index.writeInt(length);
    }
    static void nonPure(Path jar, Path dir) throws Exception {
        configure(dir, "nonpure1");
        Mutating mutating = new Mutating(); TransformerHolder.transformers.add(mutating);
        try (ActualClassLoader l = loader(jar)) {
            check(value(l.loadClass("cachefixture.C0")) == 18, "non-pure change applied");
            check(value(l.loadClass("cachefixture.C1")) == 17, "unchanged non-pure result stays eligible");
            check(TransformedClassCache.getRecordCount() == 1, "modified non-pure class excluded");
            TransformedClassCache.flush();
        }
        configure(dir, "nonpure1"); TransformerHolder.transformers.add(mutating);
        try (ActualClassLoader l = loader(jar)) {
            check(value(l.loadClass("cachefixture.C0")) == 18, "non-pure live reload behavior");
            check(mutating.count == 2 && calls.get() == 11 && TransformedClassCache.getHitCount() == 0, "excluded class re-transforms");
            check(value(l.loadClass("cachefixture.C1")) == 17 && TransformedClassCache.getHitCount() == 1, "pure class still hits");
        }
        System.out.println("PASS non-pure modifying transformer excluded and executed on reload");
    }
    static void recursion(Path jar, Path dir) throws Exception {
        configure(dir, "recursive1");
        Mutating mutating = new Mutating(); TransformerHolder.transformers.add(mutating);
        try (ActualClassLoader l = loader(jar)) {
            Class<?> child = l.loadClass("cachefixture.Child");
            check(value(child) == 18 && value(child.getSuperclass()) == 17, "recursive superclass transformation");
            check(TransformedClassCache.getRecordCount() == 1, "recursive qualification kept per class");
            TransformedClassCache.flush();
        }
        configure(dir, "recursive1"); TransformerHolder.transformers.add(mutating);
        try (ActualClassLoader l = loader(jar)) {
            check(value(l.loadClass("cachefixture.Child")) == 18, "recursive reload behavior");
            check(TransformedClassCache.getHitCount() == 1 && mutating.count == 2, "parent hit and excluded child live");
        }
        configure(dir.resolve("failed"), "failed1");
        byte[] bytes = fixture("cachefixture.C0", "java.lang.Object");
        runTransformers(pure, "outer", "outer", bytes);
        runTransformers(pure, "failed", "failed", bytes);
        TransformedClassCache.record("outer", "outer", new CodeSource(jar.toUri().toURL(), (CodeSigner[])null), null, bytes);
        check(TransformedClassCache.getRecordCount() == 1, "failed inner definition discarded by matching name");
        boolean cacheable = TransformedClassCache.consumeCacheable();
        check(!cacheable, "no stale pending qualification");
        System.out.println("PASS recursive superclass qualification and failed inner definition recovery");
    }
    static void guards(Path jar, Path dir) throws Exception {
        configure(dir, "guards1");
        byte[] bytes = fixture("guard.C", "java.lang.Object");
        for (String name : new String[]{"crazypants.enderio.conduit.me.conduit.MEMixin",
                "crazypants.enderio.ThaumcraftArmorMixin", "foo.MobilityFlagForPaintedBlocksMixin",
                "foo.Bar$Mixin", "foo.Bar$MixinHelper", "org.spongepowered.Test", "foo.mixin.Test"}) {
            check(!TransformedClassCache.beginTransform(10, name, bytes), "mixin excluded: " + name);
        }
        check(TransformedClassCache.beginTransform(10, "foo.Normal", bytes), "ordinary class remains eligible");
        check(!TransformedClassCache.beginTransform(9, "foo.Normal", bytes), "bootstrap transformer count excluded");
        check(!TransformedClassCache.beginTransform(10, null, bytes), "null transformed name excluded");
        check(!TransformedClassCache.beginTransform(10, "foo.Normal", null), "null class bytes excluded");
        TransformerHolder.explicitTransformers.put("net.minecraft.cachefixture.Explicit", new PriorityQueue<>());
        check(!TransformedClassCache.beginTransform(10, "net.minecraft.cachefixture.Explicit", bytes), "vanilla explicit transformer excluded");
        TransformerHolder.explicitTransformers.clear();
        CodeSource cs = new CodeSource(jar.toUri().toURL(), (CodeSigner[])null);
        runTransformers(pure, "guard.C", "guard.C", bytes);
        boolean canCache = TransformedClassCache.consumeCacheable();
        TransformedClassCache.record(false, "false", "false", cs, null, bytes);
        TransformedClassCache.record(true, "nullcs", "nullcs", null, null, bytes);
        TransformedClassCache.record(true, "nulllocation", "nulllocation", new CodeSource(null, (CodeSigner[])null), null, bytes);
        TransformedClassCache.record(true, "nullbytes", "nullbytes", cs, null, null);
        TransformedClassCache.record(true, "empty", "empty", cs, null, new byte[0]);
        TransformedClassCache.record(true, "badSigner", "badSigner", new CodeSource(jar.toUri().toURL(), new CodeSigner[]{null}), null, bytes);
        check(TransformedClassCache.getRecordCount() == 0, "unsafe record overload arguments rejected");
        TransformedClassCache.record(canCache, "guard.C", "guard.C", cs, null, bytes);
        check(canCache && TransformedClassCache.getRecordCount() == 1, "boolean overload retains consumed qualification");
        runTransformers(pure, "guard.Legacy", "guard.Legacy", bytes);
        TransformedClassCache.record("guard.Legacy", "guard.Legacy", jar.toUri().toURL(), null, null, bytes);
        check(TransformedClassCache.getRecordCount() == 2, "legacy overload shares recording body");
        System.out.println("PASS record overload guards, explicit qualification, and legacy API");
    }
    static void fingerprint(Path jar, Path dir) throws Exception {
        for (String fp : new String[]{"aaaaaaaaaaaaaaaa-old", "bbbbbbbbbbbbbbbb-new", "bbbbbbbbbbbbbbbb-changed"}) {
            configure(dir, fp);
            check(!TransformedClassCache.isPlaybackMode(), "fingerprint mismatch starts recording");
            try (var paths = Files.list(dir)) {
                check(paths.noneMatch(p -> p.toString().endsWith(".idx") || p.toString().endsWith(".bin")), "stale published files deleted");
            }
            try (ActualClassLoader l = loader(jar)) {
                check(value(l.loadClass("cachefixture.C0")) == 17, "fingerprint live definition");
                check(TransformedClassCache.getRecordCount() == 1, "fingerprint clean re-record");
                TransformedClassCache.flush();
            }
        }
        System.out.println("PASS fingerprint mismatch removes stale files and re-records (including same filename prefix)");
    }
    static void signed(Path jar, Path signedJar, Path dir) throws Exception {
        CodeSigner[] original;
        try (JarFile source = new JarFile(signedJar.toFile(), true)) {
            JarEntry entry = source.stream().filter(e -> e.getName().endsWith(".class")).findFirst().orElseThrow();
            source.getInputStream(entry).readAllBytes();
            original = entry.getCodeSigners();
        }
        check(original != null && original.length > 0, "real signed JAR certificate fixture");
        java.security.Timestamp timestamp = new java.security.Timestamp(new Date(1700000000123L), original[0].getSignerCertPath());
        CodeSigner[] timed = {new CodeSigner(original[0].getSignerCertPath(), timestamp)};
        configure(dir, "signed1");
        check(!TransformedClassCache.isPlaybackMode(), "signed test recording initialized");
        URL url = new URL("jar:" + jar.toUri().toURL() + "!/");
        Manifest manifest;
        try (JarFile source = new JarFile(jar.toFile())) { manifest = source.getManifest(); }
        CodeSigner[][] variants = {original, null, timed, {original[0], timed[0]}, {}};
        for (int i = 0; i < variants.length; i++) {
            String name = "signedfixture" + i + ".C";
            byte[] bytes = fixture(name, "java.lang.Object");
            if (i == 0) {
                bytes = runTransformers(pure, name, name, bytes);
                TransformedClassCache.record(name, name, url, variants[i], manifest, bytes);
            } else {
                TransformedClassCache.record(true, name, name, new CodeSource(url, variants[i]), manifest, bytes);
            }
        }
        check(TransformedClassCache.getRecordCount() == variants.length, "all signed/unsigned variants cached");
        Field urls = TransformedClassCache.class.getDeclaredField("urls"); urls.setAccessible(true);
        check(((List<?>)urls.get(null)).size() == 4, "same URL separates exact signer sets and shares empty/null signers");
        TransformedClassCache.flush();
        configure(dir, "signed1");
        try (ActualClassLoader loader = loader(jar)) {
            for (int i = 0; i < variants.length; i++) {
                String name = "signedfixture" + i + ".C";
                Class<?> c = TransformedClassCache.tryLoad(loader, name);
                check(c != null && value(c) == (i == 0 ? 17 : 7), "signed playback definition " + i);
                CodeSigner[] actual = c.getProtectionDomain().getCodeSource().getCodeSigners();
                check(Arrays.equals(actual, i == 4 ? null : variants[i]), "exact certificates and optional timestamps " + i);
                check(c.getProtectionDomain().getCodeSource().getLocation().equals(new URL(url + name.replace('.', '/') + ".class")), "per-class signed CodeSource URL");
                if (actual != null) {
                    check(Arrays.equals(actual[0].getSignerCertPath().getCertificates().get(0).getEncoded(),
                            original[0].getSignerCertPath().getCertificates().get(0).getEncoded()), "Forge @Mod certificate fingerprint input preserved");
                }
            }
        }
        check(TransformedClassCache.getHitCount() == variants.length, "all signer variants hit cache");
        for (Object entry : (List<?>)urls.get(null)) {
            for (String field : new String[]{"encodedSigners", "manifestBytes"}) {
                Method accessor = entry.getClass().getDeclaredMethod(field); accessor.setAccessible(true);
                check(accessor.invoke(entry) == null, "playback discards encoded " + field);
            }
        }
        check(TransformedClassCache.isPureTransformer("optifine.OptiFineClassTransformer"), "OptiFine pure transformer recognized");
        System.out.println("PASS real X.509 signers, timestamps, multiple signers, mixed unsigned URL, fingerprint bytes and playback memory");
    }
    static void oldVersion(Path jar, Path dir, int version) throws Exception {
        configure(dir, "version" + version);
        try (ActualClassLoader loader = loader(jar)) { loader.loadClass("cachefixture.C0"); }
        TransformedClassCache.flush();
        TransformedClassCache.resetForTest();
        Path idx;
        try (var paths = Files.list(dir)) { idx = paths.filter(p -> p.toString().endsWith(".idx")).findFirst().orElseThrow(); }
        try (RandomAccessFile file = new RandomAccessFile(idx.toFile(), "rw")) { file.seek(4); file.writeInt(version); }
        configure(dir, "version" + version);
        check(!TransformedClassCache.isPlaybackMode(), "old format rejected: " + version);
        try (ActualClassLoader loader = loader(jar)) { check(value(loader.loadClass("cachefixture.C0")) == 17, "old format rebuild transforms live"); }
        TransformedClassCache.flush();
        try (DataInputStream data = new DataInputStream(Files.newInputStream(idx))) {
            data.readInt(); check(data.readInt() == 4, "old format rebuilt as v4");
        }
        configure(dir, "version" + version);
        try (ActualClassLoader loader = loader(jar)) {
            check(value(loader.loadClass("cachefixture.C0")) == 17 && TransformedClassCache.getHitCount() == 1, "rebuilt v4 cache plays back");
        }
        System.out.println("PASS version " + version + " rejected, rebuilt as version 4, and replayed");
    }
    static Field cacheField(String name) throws Exception {
        Field field = TransformedClassCache.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
    static void pureNames() throws Exception {
        Set<String> expected = new HashSet<>(Arrays.asList(PURE_NAMES));
        expected.addAll(Arrays.asList("optifine.OptiFineClassTransformer",
                "greedycraft.resourcefastpath.PreinitReloadTransformer",
                "greedycraft.resourcefastpath.ResourceFastpathTransformer",
                "greedycraft.resourcefastpath.ResourceFastpathExtraTransformer",
                "greedycraft.abyssalcraftstartup.SupporterListTransformer"));
        expected.addAll(Arrays.asList(V4_PURE_NAMES));
        check(expected.size() == 33 && expected.equals(cacheField("PURE_TRANSFORMERS").get(null)), "exact 15 retained + 18 approved pure names");
        for (String name : expected) {
            check(TransformedClassCache.isPureTransformer(name), "pure name: " + name);
            check(TransformedClassCache.isPureTransformer("$wrapper." + name), "pure wrapper: " + name);
        }
        for (String name : new String[]{"com.enderio.core.common.transform.EnderCoreTransformer",
                "com.enderio.core.common.transform.SimpleMixinPatcher", "org.spongepowered.asm.mixin.transformer.Proxy",
                "org.spongepowered.asm.mixin.Unknown", "unknown.thirdparty.Transformer",
                "pl.asie.foamfix.coremod.FoamFixTransformerSuffix",
                "net.minecraftforge.fml.common.asm.ASMTransformerWrapper$TransformerWrapper"}) {
            check(!TransformedClassCache.isPureTransformer(name), "unsafe name rejected: " + name);
            check(!TransformedClassCache.isPureTransformer("$wrapper." + name), "unsafe wrapper rejected: " + name);
        }
        check(!TransformedClassCache.isPureTransformer(null), "null transformer rejected");
        check(!TransformedClassCache.isPureTransformer("$wrapper.$wrapper." + V4_PURE_NAMES[8]), "unknown nested wrapper rejected");
        System.out.println("PASS exact pure allowlist, wrapper normalization and Mixin/EnderCore/unknown rejection");
    }
    static void vanilla(Path jar, Path dir, Fixtures fixtures) throws Exception {
        String normal = "net.minecraft.cachefixture.Vanilla", mapped = "net.minecraft.cachefixture.Mapped";
        configure(dir, "vanilla4");
        for (String name : V4_PURE_NAMES) {
            String wrapper = "$wrapper." + name;
            TransformerHolder.transformers.add((IClassTransformer)fixtures.define(wrapper, transformer(wrapper)).getConstructor().newInstance());
        }
        TransformerHolder.renameTransformer = new IClassNameTransformer() {
            @Override public String remapClassName(String name) { return name.equals("v4obf") ? mapped : name; }
            @Override public String unmapClassName(String name) { return name.equals(mapped) ? "v4obf" : name; }
        };
        URL normalSource, mappedSource;
        try (ActualClassLoader l = loader(jar)) {
            Class<?> n = l.findClass(normal), m = l.findClass("v4obf");
            check(value(n) == 35 && value(m) == 35, "vanilla and obfuscated classes pass 28 pure transformers including wrappers");
            normalSource = n.getProtectionDomain().getCodeSource().getLocation();
            mappedSource = m.getProtectionDomain().getCodeSource().getLocation();
            check(normalSource.toString().endsWith("!/net/minecraft/cachefixture/Vanilla.class"), "vanilla per-class jar:file CodeSource");
            check(mappedSource.toString().endsWith("!/v4obf.class"), "obfuscated resource CodeSource retained live");
            check(TransformedClassCache.getRecordCount() == 2, "both vanilla classes recorded through actual findClass");
            TransformedClassCache.flush();
        }
        Path idx;
        try (var paths = Files.list(dir)) { idx = paths.filter(p -> p.toString().endsWith(".idx")).findFirst().orElseThrow(); }
        try (DataInputStream data = new DataInputStream(Files.newInputStream(idx))) {
            check(data.readInt() == 0x47434331 && data.readInt() == 4, "v4 magic/version header");
        }
        for (String request : new String[]{"v4obf", mapped}) {
            configure(dir, "vanilla4");
            check(cacheField("disqualifyingTransformers").get(null) == null, "no diagnostics allocated before playback");
            try (ActualClassLoader l = loader(jar)) {
                Class<?> n = l.findClass(normal), m = l.findClass(request);
                check(value(n) == 35 && value(m) == 35 && calls.get() == 0, "vanilla playback skips transformer chain for " + request);
                check(m.getName().equals(mapped) && l.findClass(mapped) == m, "obfuscated/transformed alias class identity");
                check(TransformedClassCache.getHitCount() == 2, "both vanilla cache hits");
                check(n.getProtectionDomain().getCodeSource().getLocation().equals(normalSource), "vanilla playback CodeSource exact");
                check(m.getProtectionDomain().getCodeSource().getLocation().equals(mappedSource), "obfuscated playback CodeSource exact for " + request);
                TransformerHolder.transformers.add(new Mutating());
                l.findClass("cachefixture.C0");
                check(cacheField("disqualifyingTransformers").get(null) == null, "playback miss allocates no diagnostics");
            }
        }
        System.out.println("PASS net.minecraft findClass recording/playback, wrapped pure changes, obfuscated aliases and exact CodeSource");
    }
    static void disqualifiers(Path jar, Path dir, Fixtures fixtures) throws Exception {
        configure(dir, "diagnostics4");
        List<IClassTransformer> unknown = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String name = "$wrapper.unknown.Transformer" + i;
            unknown.add((IClassTransformer)fixtures.define(name, transformer(name)).getConstructor().newInstance());
        }
        for (int size = 6; size > 0; size--) {
            TransformerHolder.transformers.clear(); TransformerHolder.transformers.addAll(pure);
            TransformerHolder.transformers.addAll(unknown.subList(0, size));
            try (ActualClassLoader l = loader(jar)) { l.findClass("cachefixture.C0"); }
        }
        check(TransformedClassCache.getRecordCount() == 0, "unknown wrapped mutations never cached");
        Map<?, ?> counts = (Map<?, ?>)cacheField("disqualifyingTransformers").get(null);
        check(counts.size() == 6, "all disqualifiers tracked after first rejection");
        StringJoiner expected = new StringJoiner(", ", "[", "]");
        for (int i = 0; i < 6; i++) {
            check(((AtomicInteger)counts.get("$wrapper.unknown.Transformer" + i)).get() == 6 - i, "exact disqualifier count " + i);
            if (i < 5) expected.add("$wrapper.unknown.Transformer" + i + "=" + (6 - i));
        }
        Method summary = TransformedClassCache.class.getDeclaredMethod("disqualifierSummary"); summary.setAccessible(true);
        check(summary.invoke(null).equals(expected.toString()), "top five descending counts exclude sixth");
        TransformerHolder.transformers.clear(); TransformerHolder.transformers.addAll(pure);
        // An unknown transformer that returns the same array must not disqualify or increment counters.
        TransformerHolder.transformers.add((name, transformed, bytes) -> bytes);
        try (ActualClassLoader l = loader(jar)) { l.findClass("cachefixture.C1"); }
        check(TransformedClassCache.getRecordCount() == 1 && counts.size() == 6, "no-op unknown remains cacheable and uncounted");
        List<String> messages = new ArrayList<>();
        AbstractAppender appender = new AbstractAppender("v4-disqualifier-test", null, null, false,
                org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY) {
            @Override public void append(LogEvent event) { messages.add(event.getMessage().getFormattedMessage()); }
        };
        org.apache.logging.log4j.core.Logger logger = (org.apache.logging.log4j.core.Logger)Foundation.LOGGER;
        appender.start(); logger.addAppender(appender);
        try { TransformedClassCache.flush(); }
        finally { logger.removeAppender(appender); appender.stop(); }
        check(messages.stream().anyMatch(message -> message.contains("Flushed: 1 entries, disqualifiers(top-5)=" + expected)), "flush log includes exact top-five diagnostics");
        configure(dir, "diagnostics4");
        check(TransformedClassCache.isPlaybackMode() && cacheField("disqualifyingTransformers").get(null) == null, "playback creates no counter map");
        configure(null, "");
        check(!TransformedClassCache.isPlaybackMode() && cacheField("disqualifyingTransformers").get(null) == null, "disabled creates no counter map");
        System.out.println("PASS recording-only counters, all disqualifiers, no-op exclusion and top-five flush log");
    }
    static void gameplayFlush(Path jar, Path dir) throws Exception {
        configure(dir, "gameplay19");
        try (ActualClassLoader l = loader(jar)) { l.loadClass("cachefixture.C0"); }
        Thread daemon = (Thread)cacheField("worker").get(null);
        OutputStream original = (OutputStream)cacheField("output").get(null);
        AtomicInteger flushes = new AtomicInteger();
        List<Thread> flushThreads = new CopyOnWriteArrayList<>();
        cacheField("output").set(null, new FilterOutputStream(original) {
            @Override public void flush() throws IOException {
                flushes.incrementAndGet(); flushThreads.add(Thread.currentThread()); out.flush();
            }
        });
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // Holding the publish monitor must not hold the title/render caller hostage.
            synchronized (TransformedClassCache.class) {
                pool.submit(TransformedClassCache::releaseIdleResources).get(5, TimeUnit.SECONDS);
                check(cacheField("gameplayFlushPaused").getBoolean(null), "title callback pauses gameplay flush without publishing monitor");
                check(flushes.get() == 0, "title callback performs no cache disk flush");
            }
        } finally { pool.shutdownNow(); }
        daemon.join(5000);
        check(!daemon.isAlive() && flushes.get() == 1, "dirty startup flushed exactly once and worker exits below 15000 classes");
        check(flushThreads.equals(List.of(daemon)), "startup persistence runs only on original flush daemon");
        check(cacheField("lastFlushedCount").getInt(null) == 1, "startup snapshot persisted");
        Path bin = (Path)cacheField("binPath").get(null), idx = (Path)cacheField("idxPath").get(null);
        byte[] startupBin = Files.readAllBytes(bin), startupIdx = Files.readAllBytes(idx);
        var sentinel = java.nio.file.attribute.FileTime.fromMillis(1000000);
        Files.setLastModifiedTime(bin, sentinel); Files.setLastModifiedTime(idx, sentinel);
        try (ActualClassLoader l = loader(jar)) { l.loadClass("cachefixture.C1"); }
        check(TransformedClassCache.getRecordCount() == 2 && cacheField("recording").getBoolean(null), "gameplay classes continue recording");
        cacheField("lastRecordNanos").setLong(null, System.nanoTime() - 6_000_000_000L);
        TransformedClassCache.releaseIdleResources();
        // Exercise the actual loop with an eligible dirty count, without 15000 bulky fixtures.
        cacheField("recordCount").setInt(null, 15000);
        cacheField("worker").set(null, Thread.currentThread());
        Method quiet = TransformedClassCache.class.getDeclaredMethod("quietFlush"); quiet.setAccessible(true);
        try { quiet.invoke(null); }
        finally { cacheField("recordCount").setInt(null, 2); cacheField("worker").set(null, daemon); }
        check(flushes.get() == 1 && cacheField("lastFlushedCount").getInt(null) == 1, "eligible quiet gameplay does not publish again after repeated title callback");
        check(Arrays.equals(startupBin, Files.readAllBytes(bin)) && Arrays.equals(startupIdx, Files.readAllBytes(idx)), "gameplay leaves startup bin/index unchanged");
        check(Files.getLastModifiedTime(bin).equals(sentinel) && Files.getLastModifiedTime(idx).equals(sentinel), "no identical-content disk rewrites during gameplay");
        Method finish = TransformedClassCache.class.getDeclaredMethod("finish"); finish.setAccessible(true); finish.invoke(null);
        check(cacheField("lastFlushedCount").getInt(null) == 2 && !cacheField("recording").getBoolean(null), "shutdown persists late class and stops recording");
        check(Files.size(bin) > startupBin.length && !Arrays.equals(startupIdx, Files.readAllBytes(idx))
                && !Files.exists((Path)cacheField("tmpPath").get(null)), "shutdown publishes complete bin/index and consumes recording tmp");
        configure(dir, "gameplay19");
        check(TransformedClassCache.isPlaybackMode(), "fresh instance reads shutdown snapshot");
        try (ActualClassLoader l = loader(jar)) {
            check(value(l.loadClass("cachefixture.C0")) == 17 && value(l.loadClass("cachefixture.C1")) == 17, "startup and late gameplay playback bytes preserve transformed behavior");
        }
        check(TransformedClassCache.getHitCount() == 2 && calls.get() == 0, "both persisted classes replay without transformers");
        for (boolean alreadyFlushed : new boolean[]{false, true}) {
            configure(dir.resolve(alreadyFlushed ? "flushed" : "empty"), "clean19");
            TransformedClassCache.getRecordCount();
            if (alreadyFlushed) {
                try (ActualClassLoader l = loader(jar)) { l.loadClass("cachefixture.C0"); }
                TransformedClassCache.flush();
            }
            daemon = (Thread)cacheField("worker").get(null);
            TransformedClassCache.releaseIdleResources(); daemon.join(5000);
            check(!daemon.isAlive() && !cacheField("startupFinalFlushRequested").getBoolean(null), "clean startup exits without redundant final flush: " + alreadyFlushed);
            try (ActualClassLoader l = loader(jar)) { l.loadClass("cachefixture.C1"); }
            finish.invoke(null);
            check(Files.isRegularFile((Path)cacheField("idxPath").get(null)), "clean startup still persists late classes on shutdown");
        }
        configure(null, "");
        check(!cacheField("gameplayFlushPaused").getBoolean(null), "test reset clears gameplay pause");
        System.out.println("PASS asynchronous single startup flush, paused gameplay rewrites, shutdown/fresh playback and clean startup paths");
    }
    static void mappedPlayback(Path jar, Path dir) throws Exception {
        configure(dir, "mapped1"); load200(jar); TransformedClassCache.flush();
        configure(dir, "mapped1");
        check(TransformedClassCache.isPlaybackMode(), "mapped playback initialized");
        MemorySegment segment = (MemorySegment)cacheField("mappedBin").get(null);
        check(segment != null && segment.scope().isAlive(), "shared mmap alive");
        Thread daemon = (Thread)cacheField("unmapWorker").get(null);
        check(daemon.isDaemon() && daemon.getName().equals("transformed-class-cache-unmap"), "lightweight unmap daemon");
        load200(jar);
        check(TransformedClassCache.getHitCount() == 200 && calls.get() == 0, "mapped classes identical");
        FileChannel channel = (FileChannel)cacheField("input").get(null);
        ReentrantReadWriteLock lock = (ReentrantReadWriteLock)cacheField("mmapLock").get(null);
        byte[] mappedBytes = new byte[(int)segment.byteSize()], channelBytes = new byte[mappedBytes.length];
        MemorySegment.copy(segment, ValueLayout.JAVA_BYTE, 0L, mappedBytes, 0, mappedBytes.length);
        ByteBuffer contents = ByteBuffer.wrap(channelBytes);
        while (contents.hasRemaining()) if (channel.read(contents, contents.position()) <= 0) throw new EOFException();
        check(Arrays.equals(mappedBytes, channelBytes), "mapped bytes exactly equal positional reads across entire bin");
        // Warm each I/O path once, then measure 40,000 positional 4 KiB reads each.
        readBenchmark(segment, channel, lock, true, 4000);
        readBenchmark(segment, channel, lock, false, 4000);
        long mmap = readBenchmark(segment, channel, lock, true, 40000);
        long pread = readBenchmark(segment, channel, lock, false, 40000);
        System.out.printf(Locale.ROOT, "BENCH mmap reads=40000 bytesPerRead=4096 MemorySegment=%.3fms FileChannel.read=%.3fms speedup=%.3fx (warm synthetic fixture)%n",
                mmap / 1e6, pread / 1e6, (double)pread / mmap);
        TransformedClassCache.releaseMappedView();
        check(!segment.scope().isAlive() && cacheField("mappedBin").get(null) == null
                && cacheField("mmapArena").get(null) == null, "explicit release deterministically closes arena");
        TransformedClassCache.releaseMappedView();
        load200(jar);
        check(channel.isOpen() && calls.get() == 0 && TransformedClassCache.getHitCount() == 400, "unmapped channel fallback identical");
        configure(dir, "mapped1");
        System.setProperty("gc112.classCache.disableMmap", "true");
        load200(jar);
        check(cacheField("mappedBin").get(null) == null && cacheField("unmapWorker").get(null) == null
                && calls.get() == 0 && TransformedClassCache.getHitCount() == 200, "disableMmap retains positional playback");
        configure(dir, "mapped1");
        check(TransformedClassCache.isPlaybackMode(), "playback initialized before idle resource release");
        FileChannel releasedChannel = (FileChannel)cacheField("input").get(null);
        MemorySegment releasedMapping = (MemorySegment)cacheField("mappedBin").get(null);
        TransformedClassCache.releaseIdleResources();
        check(releasedChannel != null && !releasedChannel.isOpen() && cacheField("input").get(null) == null,
                "idle resource release closes playback channel");
        check(releasedMapping == null || !releasedMapping.scope().isAlive(), "idle resource release unmaps playback bytes");
        try (ActualClassLoader loader = loader(jar)) {
            Class<?> reopened = TransformedClassCache.tryLoad(loader, "cachefixture.C0");
            check(reopened != null && value(reopened) == 17, "tryLoad defines class after idle release");
        }
        FileChannel reopenedChannel = (FileChannel)cacheField("input").get(null);
        check(reopenedChannel != null && reopenedChannel.isOpen() && reopenedChannel != releasedChannel,
                "playback channel transparently reopens on demand");
        configure(dir, "mapped1");
        check(TransformedClassCache.isPlaybackMode(), "concurrent playback initialized");
        CountDownLatch ready = new CountDownLatch(4), go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<Integer>> readers = new ArrayList<>();
        try {
            for (int t = 0; t < 4; t++) readers.add(pool.submit(() -> {
                int total = 0;
                try (ActualClassLoader loader = loader(jar)) {
                    for (int i = 0; i < 200; i++) {
                        if (i == 25) { ready.countDown(); if (!go.await(10, TimeUnit.SECONDS)) throw new AssertionError("release barrier timeout"); }
                        Class<?> c = TransformedClassCache.tryLoad(loader, "cachefixture.C" + i);
                        if (c == null) throw new AssertionError("concurrent cache miss at " + i);
                        total += value(c);
                    }
                }
                return total;
            }));
            check(ready.await(10, TimeUnit.SECONDS), "readers active before unmap");
            go.countDown();
            TransformedClassCache.releaseMappedView();
            for (Future<Integer> reader : readers) check(reader.get(20, TimeUnit.SECONDS) == 3400, "concurrent reader survives release");
        } finally { go.countDown(); pool.shutdownNow(); }
        check(TransformedClassCache.getHitCount() == 800 && calls.get() == 0, "all 800 concurrent reads hit without masked exceptions");
        for (boolean timeout : new boolean[]{false, true}) {
            configure(dir, "mapped1");
            check(TransformedClassCache.isPlaybackMode(), "automatic unmap initialized");
            MemorySegment active = (MemorySegment)cacheField("mappedBin").get(null);
            if (timeout) cacheField("playbackStartNanos").setLong(null, System.nanoTime() - 151_000_000_000L);
            else {
                ((AtomicInteger)cacheField("hitCount").get(null)).set(15000);
                cacheField("lastHitNanos").setLong(null, System.nanoTime() - 9_000_000_000L);
            }
            Thread watcher = (Thread)cacheField("unmapWorker").get(null);
            watcher.join(5000);
            check(!watcher.isAlive() && !active.scope().isAlive(), "automatic unmap: " + (timeout ? "150s cap" : "15000 hits + 8s quiet"));
            try (ActualClassLoader loader = loader(jar)) {
                check(value(TransformedClassCache.tryLoad(loader, "cachefixture.C0")) == 17, "automatic unmap retains fallback");
            }
        }
        configure(dir, "mapped1");
        check(TransformedClassCache.isPlaybackMode(), "cleanup mmap initialized");
        MemorySegment active = (MemorySegment)cacheField("mappedBin").get(null);
        TransformedClassCache.resetForTest();
        check(!active.scope().isAlive(), "closeResources unmaps");
        System.out.println("PASS mmap/channel equivalence, explicit/idempotent release, disableMmap, 800 concurrent hits, quiet/timeout automatic unmap and cleanup");
    }
    static volatile long readSink;
    static long readBenchmark(MemorySegment segment, FileChannel channel, ReentrantReadWriteLock lock, boolean mapped, int count) throws Exception {
        byte[] bytes = new byte[4096], expected = new byte[4096];
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        long sum = 0, expectedSum = 0, start = System.nanoTime();
        int slots = (int)(segment.byteSize() / bytes.length);
        for (int i = 0; i < count; i++) {
            long offset = (long)(i % slots) * bytes.length;
            if (mapped) {
                lock.readLock().lock();
                try { MemorySegment.copy(segment, ValueLayout.JAVA_BYTE, offset, bytes, 0, bytes.length); }
                finally { lock.readLock().unlock(); }
            } else {
                buffer.clear();
                while (buffer.hasRemaining()) if (channel.read(buffer, offset + buffer.position()) <= 0) throw new EOFException();
            }
            sum += bytes[0] + bytes[bytes.length - 1];
        }
        long elapsed = System.nanoTime() - start;
        for (int i = 0; i < count; i++) {
            MemorySegment.copy(segment, ValueLayout.JAVA_BYTE, (long)(i % slots) * bytes.length, expected, 0, expected.length);
            expectedSum += expected[0] + expected[expected.length - 1];
        }
        check(sum == expectedSum, "read benchmark checksum");
        readSink = sum;
        return elapsed;
    }
    static long load200(Path jar) throws Exception {
        long start = System.nanoTime();
        try (ActualClassLoader l = loader(jar)) {
            int total = 0;
            for (int i = 0; i < 200; i++) total += value(l.loadClass("cachefixture.C" + i));
            check(total == 3400, "200-class benchmark behavior");
        }
        return System.nanoTime() - start;
    }
    static void benchmark(Path jar, Path dir) throws Exception {
        configure(dir, "benchmark1"); load200(jar); TransformedClassCache.flush();
        check(TransformedClassCache.getRecordCount() == 200, "benchmark records 200 classes");
        // One warmup pair and one measured pair, each with a fresh class loader / ZIP reader.
        configure(null, ""); load200(jar);
        configure(dir, "benchmark1"); load200(jar);
        configure(null, ""); long cold = load200(jar);
        check(calls.get() == 2000, "benchmark live runs 10 transformers per class");
        configure(dir, "benchmark1"); long hit = load200(jar);
        check(calls.get() == 0 && TransformedClassCache.getHitCount() == 200, "benchmark all 200 playback hits");
        System.out.printf(Locale.ROOT, "BENCH class-cache cold-ZIP+10-transformers=%.3fms playback=%.3fms speedup=%.3fx classes=200 (fresh loaders; OS file cache uncontrolled)%n",
                cold / 1e6, hit / 1e6, (double)cold / hit);
    }
    static byte[] runTransformers(List<IClassTransformer> transformers, String name, String transformedName, byte[] bytes) throws Exception {
        List<IClassTransformer> saved = new ArrayList<>(TransformerHolder.transformers);
        TransformerHolder.transformers.clear(); TransformerHolder.transformers.addAll(transformers);
        try {
            Method method = Class.forName("top.outlands.foundation.TransformerDelegate").getDeclaredMethod(
                    "lambda$fillTransformerHolder$1", String.class, String.class, byte[].class);
            method.setAccessible(true);
            return (byte[])method.invoke(null, name, transformedName, bytes);
        } finally {
            TransformerHolder.transformers.clear(); TransformerHolder.transformers.addAll(saved);
        }
    }
    @SuppressWarnings({"rawtypes", "unchecked"})
    static void classLoaderBoundary(Path candidate, Path dir) throws Exception {
        configure(dir, "boundary4");
        String delegate = "top.outlands.foundation.TransformerDelegate";
        String api = "net.minecraft.launchwrapper.IClassTransformer";
        String dummy = PURE_NAMES[0];
        try (URLClassLoader child = new URLClassLoader(new URL[]{candidate.toUri().toURL()}, ClassCacheTests.class.getClassLoader()) {
            @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.equals(delegate) && !name.equals(api) && !name.equals(dummy)) return super.loadClass(name, resolve);
                Class<?> c = findLoadedClass(name);
                if (c == null) {
                    try {
                        byte[] bytes;
                        if (name.equals(dummy)) bytes = transformer(dummy);
                        else try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                            bytes = in.readAllBytes();
                        }
                        c = defineClass(name, bytes, 0, bytes.length);
                    } catch (IOException e) { throw new ClassNotFoundException(name, e); }
                }
                if (resolve) resolveClass(c);
                return c;
            }
        }) {
            Object transformer = child.loadClass(dummy).getConstructor().newInstance();
            check(!IClassTransformer.class.isInstance(transformer), "child transformer has distinct interface identity");
            check(TransformedClassCache.checkPureTransformer(transformer), "Object qualification accepts child transformer");
            TransformerHolder.transformers.clear();
            for (int i = 0; i < 10; i++) ((List)TransformerHolder.transformers).add(transformer);
            Method method = child.loadClass(delegate).getDeclaredMethod("lambda$fillTransformerHolder$1", String.class, String.class, byte[].class);
            method.setAccessible(true);
            byte[] bytes = fixture("boundary.C", "java.lang.Object");
            check(method.invoke(null, "boundary.C", "boundary.C", bytes) instanceof byte[], "child delegate invokes child interface without ClassCastException");
            check(TransformedClassCache.consumeCacheable(), "child transformer chain remains cacheable");
        } finally { TransformerHolder.transformers.clear(); }
        System.out.println("PASS child URLClassLoader interface/delegate boundary without ClassCastException");
    }
    public static void main(String[] args) throws Exception {
        Path candidate = Path.of(args[0]), work = Path.of(args[1]);
        verify(candidate);
        Method fill = Class.forName("top.outlands.foundation.TransformerDelegate").getDeclaredMethod("fillTransformerHolder", TransformerHolder.class);
        fill.setAccessible(true); fill.invoke(null, ActualClassLoader.getTransformerHolder());
        Fixtures fixtures = new Fixtures();
        for (String name : PURE_NAMES) pure.add((IClassTransformer)fixtures.define(name, transformer(name)).getConstructor().newInstance());
        Path jar = work.resolve("fixture unsigned.jar");
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().putValue("Manifest-Version", "1.0");
        manifest.getMainAttributes().putValue("Implementation-Title", "Class cache fixture");
        manifest.getMainAttributes().putValue("Implementation-Version", "10.1");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
            for (int i = 0; i < 202; i++) {
                String name = "cachefixture." + (i < 200 ? "C" + i : i == 200 ? "Parent" : "Child");
                out.putNextEntry(new JarEntry(name.replace('.', '/') + ".class"));
                out.write(fixture(name, i == 201 ? "cachefixture.Parent" : "java.lang.Object")); out.closeEntry();
            }
            for (String name : new String[]{"Vanilla", "Mapped"}) {
                out.putNextEntry(new JarEntry(name.equals("Mapped") ? "v4obf.class" : "net/minecraft/cachefixture/Vanilla.class"));
                out.write(fixture("net.minecraft.cachefixture." + name, "java.lang.Object")); out.closeEntry();
            }
        }
        classLoaderBoundary(candidate, work.resolve("boundary"));
        pureNames(); vanilla(jar, work.resolve("vanilla"), fixtures);
        disqualifiers(jar, work.resolve("disqualifiers"), fixtures);
        disabled(jar); roundtrip(jar, work.resolve("roundtrip"));
        compactPlayback(jar, work.resolve("compact")); nonPure(jar, work.resolve("nonpure"));
        recursion(jar, work.resolve("recursion")); guards(jar, work.resolve("guards"));
        fingerprint(jar, work.resolve("fingerprint")); benchmark(jar, work.resolve("benchmark"));
        signed(jar, Path.of(args[2]), work.resolve("signed"));
        oldVersion(jar, work.resolve("version1"), 1);
        oldVersion(jar, work.resolve("version2"), 2);
        oldVersion(jar, work.resolve("version3"), 3);
        mappedPlayback(jar, work.resolve("mapped"));
        gameplayFlush(jar, work.resolve("gameplay"));
        configure(null, "");
        System.out.println("PASS ALL ClassCacheTests checks=" + checks + "; JVM -Xverify:all enabled");
    }
}
