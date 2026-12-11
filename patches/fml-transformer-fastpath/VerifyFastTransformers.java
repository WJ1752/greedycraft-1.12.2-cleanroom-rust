import java.io.*;
import java.lang.invoke.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.*;

/** Standalone bytecode tests. No launch entry point or game/mod initializer is called. */
public final class VerifyFastTransformers implements Opcodes {
    private static final String PREFIX = "net.minecraftforge.fml.common.asm.transformers.";
    private static final String EVENT = "net/minecraftforge/fml/common/eventhandler/Event";
    private static final String SIDE_ONLY = "Lnet/minecraftforge/fml/relauncher/SideOnly;";
    private static final String TRANSFORM_DESC = "(Ljava/lang/String;Ljava/lang/String;[B)[B";
    private static final String SOURCE_LOADER = "gc112/verify/ByteSourceLoader";
    private static final String[] MAJOR_MODS = {
        "optifine_", "tconstruct-", "enderio-", "forestry_", "jei_", "thaumcraft-",
        "botania ", "appliedenergistics2-", "mekanism-", "stellarcore-", "foamfix-", "crafttweaker2-"
    };
    private static volatile long sink;
    private static Path work;
    private static final Map<String, Object> report = new LinkedHashMap<String, Object>();

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static Object field(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static void setStatic(Class<?> owner, String name, Object value) throws Exception {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, value);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            for (int n; (n = stream.read(buffer)) != -1;) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    /** Called only by the generated, test-only LaunchClassLoader subclass. */
    public static byte[] readClass(ClassLoader resources, String name) throws IOException {
        InputStream in = resources.getResourceAsStream(name.replace('.', '/') + ".class");
        return in == null ? null : readAll(in);
    }

    private static final class Sample {
        final JarFile jar;
        final String entry;
        final String origin;
        byte[] saved;
        String name;
        String parent;
        boolean skip;
        Sample(JarFile jar, String entry) {
            this.jar = jar;
            this.entry = entry;
            this.origin = Paths.get(jar.getName()).getFileName() + "!/" + entry;
        }
        Sample(String origin, byte[] bytes) {
            this.jar = null;
            this.entry = origin;
            this.origin = origin;
            this.saved = bytes;
        }
        byte[] bytes() throws IOException {
            return saved == null ? readAll(jar.getInputStream(jar.getJarEntry(entry))) : saved;
        }
        void header(byte[] bytes) {
            ClassReader reader = new ClassReader(bytes);
            name = reader.getClassName();
            parent = reader.getSuperName();
        }
        void retain() throws IOException {
            if (saved == null) saved = bytes();
            if (name == null) header(saved);
        }
    }

    /** Read-only corpus and resource lookup; keeps unit-test reads out of Foundation caches. */
    private static final class Corpus extends ClassLoader implements AutoCloseable {
        final Map<Path, JarFile> jars = new LinkedHashMap<Path, JarFile>();
        final Map<Path, List<Sample>> classes = new LinkedHashMap<Path, List<Sample>>();
        final Map<String, Sample> resources = new HashMap<String, Sample>();
        final Map<String, byte[]> fixtures = new HashMap<String, byte[]>();
        final Map<String, Sample> headers = new HashMap<String, Sample>();
        long reads;
        Corpus(List<Path> paths) throws IOException {
            super(null);
            int feature = Integer.parseInt(System.getProperty("java.specification.version"));
            for (Path path : paths) {
                path = path.toAbsolutePath().normalize();
                if (jars.containsKey(path)) continue;
                JarFile jar = new JarFile(path.toFile(), false);
                jars.put(path, jar);
                boolean multi = jar.getManifest() != null && "true".equalsIgnoreCase(
                    jar.getManifest().getMainAttributes().getValue("Multi-Release"));
                Map<String, Sample> effective = new HashMap<String, Sample>();
                Map<String, Integer> versions = new HashMap<String, Integer>();
                List<String> entries = new ArrayList<String>();
                for (Enumeration<JarEntry> e = jar.entries(); e.hasMoreElements();) {
                    JarEntry entry = e.nextElement();
                    if (!entry.isDirectory() && entry.getName().endsWith(".class")) entries.add(entry.getName());
                }
                Collections.sort(entries);
                List<Sample> samples = new ArrayList<Sample>();
                for (String entry : entries) {
                    Sample sample = new Sample(jar, entry);
                    samples.add(sample);
                    String logical = entry;
                    int version = 0;
                    if (entry.startsWith("META-INF/versions/")) {
                        if (!multi) continue;
                        int slash = entry.indexOf('/', 18);
                        if (slash < 0) continue;
                        try { version = Integer.parseInt(entry.substring(18, slash)); }
                        catch (NumberFormatException invalid) { continue; }
                        if (version < 9 || version > feature) continue;
                        logical = entry.substring(slash + 1);
                    }
                    Integer old = versions.get(logical);
                    if (old == null || old.intValue() < version) {
                        effective.put(logical, sample);
                        versions.put(logical, version);
                    }
                }
                classes.put(path, samples);
                for (Map.Entry<String, Sample> e : effective.entrySet()) {
                    if (!resources.containsKey(e.getKey())) resources.put(e.getKey(), e.getValue());
                }
            }
        }
        @Override public InputStream getResourceAsStream(String name) {
            reads++;
            byte[] bytes = fixtures.get(name);
            if (bytes != null) return new ByteArrayInputStream(bytes);
            Sample sample = resources.get(name);
            try {
                return sample == null ? super.getResourceAsStream(name) : new ByteArrayInputStream(sample.bytes());
            } catch (IOException error) { throw new UncheckedIOException(error); }
        }
        byte[] classBytes(String name) throws IOException { return readClass(this, name); }
        boolean eventAncestor(String name, Set<String> seen) throws IOException {
            if (EVENT.equals(name)) return true;
            if (name == null || name.startsWith("java/") || !seen.add(name)) return false;
            Sample sample = headers.get(name);
            if (sample == null) {
                byte[] bytes = classBytes(name);
                if (bytes == null) return false;
                sample = new Sample(name, bytes);
                sample.header(bytes);
            }
            return eventAncestor(sample.parent, seen);
        }
        @Override public void close() throws IOException {
            for (JarFile jar : jars.values()) jar.close();
        }
    }

    /** FML infrastructure is real; event-only resolution uses uninitialized hierarchy shells. */
    private static final class WorldLoader extends URLClassLoader {
        final Corpus corpus;
        boolean hierarchyOnly;
        long resolutionRequests;
        long hierarchyShells;
        WorldLoader(URL[] urls, Corpus corpus) {
            super(urls, VerifyFastTransformers.class.getClassLoader());
            this.corpus = corpus;
        }
        Class<?> defineTest(String name, byte[] bytes) { return defineClass(name, bytes, 0, bytes.length); }
        private boolean infrastructure(String name) {
            // Fugue and other com.cleanroommc mods belong to the corpus. Only
            // the actual Cleanroom runtime classes below bypass hierarchy shells.
            return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jdk.")
                || name.startsWith("sun.") || name.startsWith("org.objectweb.asm.")
                || name.startsWith("net.minecraft.launchwrapper.") || name.startsWith("top.outlands.foundation.")
                || name.startsWith(PREFIX) || name.startsWith("net.minecraftforge.fml.common.eventhandler.")
                || name.startsWith("net.minecraftforge.fml.relauncher.") || name.equals("com.cleanroommc.common.CleanroomEnvironment")
                || name.startsWith("com.cleanroommc.util.")
                || name.startsWith("com.google.") || name.startsWith("org.apache.")
                || name.startsWith("org.slf4j.") || name.startsWith("org.spongepowered.")
                || name.startsWith("gc112.verify.") || name.startsWith("VerifyFastTransformers");
        }
        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (hierarchyOnly) resolutionRequests++;
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null && hierarchyOnly && !infrastructure(name)) {
                try {
                    byte[] original = corpus.classBytes(name);
                    if (original == null) throw new ClassNotFoundException(name);
                    ClassReader reader = new ClassReader(original);
                    String parent = reader.getSuperName();
                    // Assignability to Event depends exclusively on superclass edges.
                    // No methods, fields, interfaces, or <clinit> from game/mod code run.
                    byte[] shell = emptyClass(reader.getClassName(), parent, null);
                    loaded = defineClass(name, shell, 0, shell.length);
                    hierarchyShells++;
                } catch (IOException error) { throw new ClassNotFoundException(name, error); }
            }
            if (loaded == null) loaded = super.loadClass(name, false);
            if (resolve) resolveClass(loaded);
            return loaded;
        }
    }

    private static final class Transformer {
        final Object instance;
        final MethodHandle transform;
        final MethodHandle original;
        Transformer(WorldLoader loader, String name, boolean patched) throws Exception {
            Class<?> type = loader.loadClass(PREFIX + name);
            instance = type.getConstructor().newInstance();
            transform = MethodHandles.publicLookup().unreflect(type.getMethod("transform", String.class, String.class, byte[].class)).bindTo(instance);
            original = patched ? MethodHandles.publicLookup().unreflect(type.getMethod("gc112$originalTransform", String.class, String.class, byte[].class)).bindTo(instance) : transform;
        }
        byte[] run(String name, byte[] bytes) throws Throwable {
            return (byte[]) transform.invokeExact(name, name, bytes);
        }
        byte[] original(String name, byte[] bytes) throws Throwable {
            return (byte[]) original.invokeExact(name, name, bytes);
        }
    }

    private static final class World implements AutoCloseable {
        final WorldLoader loader;
        final boolean patched;
        final String side;
        MethodHandle guard;
        MethodHandle sideGuard;
        MethodHandle eventGuard;
        Object remapper;
        Object patchManager;
        Object launchSource;
        MethodHandle patch;
        Transformer deobf;
        Transformer sideTransformer;
        Transformer eventTransformer;
        Constructor<?> adapterConstructor;
        int readerFlags;
        int writerFlags;
        World(Path jar, List<Path> dependencies, Corpus corpus, String side, boolean patched, boolean mappings) throws Throwable {
            this.patched = patched;
            this.side = side;
            List<URL> urls = new ArrayList<URL>();
            urls.add(jar.toUri().toURL());
            for (Path dependency : dependencies) {
                String name = dependency.getFileName().toString();
                if (name.startsWith("cleanroom-") || name.equals("1.12.2.jar")) continue;
                urls.add(dependency.toUri().toURL());
            }
            loader = new WorldLoader(urls.toArray(new URL[0]), corpus);
            Class<?> launch = loader.loadClass("net.minecraft.launchwrapper.Launch");
            Map<String, Object> blackboard = new HashMap<String, Object>();
            blackboard.put("fml.deobfuscatedEnvironment", Boolean.FALSE);
            setStatic(launch, "blackboard", blackboard);
            setStatic(launch, "minecraftHome", work.toFile());
            setStatic(launch, "assetsDir", work.resolve("assets").toFile());
            Class<?> sideType = loader.loadClass("net.minecraftforge.fml.relauncher.Side");
            Object sideValue = sideType.getField(side).get(null);
            Class<?> environment = loader.loadClass("com.cleanroommc.common.CleanroomEnvironment");
            environment.getMethod("setSide", sideType).invoke(null, sideValue);
            require(Boolean.FALSE.equals(environment.getMethod("isDev").invoke(null)), "Real production mappings require non-dev CleanroomEnvironment");
            Class<?> launchHandler = loader.loadClass("net.minecraftforge.fml.relauncher.FMLLaunchHandler");
            setStatic(launchHandler, "side", sideValue);
            if (patched) {
                Class<?> guards = loader.loadClass(PREFIX + "FastTransformerGuards");
                guard = MethodHandles.publicLookup().unreflect(guards.getMethod("canSkipDeobfuscation", byte[].class));
                sideGuard = MethodHandles.publicLookup().unreflect(guards.getMethod("sideUnchanged", byte[].class, String.class));
                eventGuard = MethodHandles.publicLookup().unreflect(guards.getMethod("isEventSuper", String.class, ClassLoader.class));
                require(!skip(emptyClass("gc112/fixture/BeforeSetup", "java/lang/Object", null)), "Guard skipped before real remapper setup");
            }
            if (mappings) initializeMappings(corpus, launch);
            sideTransformer = new Transformer(loader, "SideTransformer", patched);
        }
        void initializeMappings(Corpus corpus, Class<?> launch) throws Throwable {
            Class<?> sourceType = loader.defineTest(SOURCE_LOADER.replace('/', '.'), sourceLoaderClass());
            launchSource = sourceType.getConstructor(ClassLoader.class).newInstance(corpus);
            setStatic(launch, "classLoader", launchSource);
            Class<?> managerType = loader.loadClass("com.cleanroommc.util.patch.ClassPatchManager");
            patchManager = managerType.getField("INSTANCE").get(null);
            managerType.getMethod("setup").invoke(patchManager);
            Object patches = field(patchManager, "patches");
            require(patches != null, "Real binary patch manager failed setup");
            int patchCount = ((Number) loader.loadClass("com.google.common.collect.Multimap").getMethod("size").invoke(patches)).intValue();
            require(patchCount > 1000, "Unexpectedly small real binpatch set: " + patchCount);
            patch = MethodHandles.publicLookup().unreflect(managerType.getMethod("applyPatch", String.class, String.class, byte[].class)).bindTo(patchManager);
            Class<?> remapperType = loader.loadClass(PREFIX + "deobf.FMLDeobfuscatingRemapper");
            remapper = remapperType.getField("INSTANCE").get(null);
            String resource = null;
            for (String candidate : new String[] {"/deobf_data-1.12.2.tsrg", "/joined.srg"}) {
                if (remapperType.getResource(candidate) != null) { resource = candidate; break; }
            }
            require(resource != null, "No real production SRG/TSRG resource");
            Class<?> launchClassLoader = loader.loadClass("net.minecraft.launchwrapper.LaunchClassLoader");
            remapperType.getMethod("setup", File.class, launchClassLoader, String.class, boolean.class)
                .invoke(remapper, work.toFile(), launchSource, resource, Boolean.TRUE);
            Map<?, ?> classes = (Map<?, ?>) field(remapper, "classNameBiMap");
            Map<?, ?> methods = (Map<?, ?>) field(remapper, "rawMethodMaps");
            Map<?, ?> fields = (Map<?, ?>) field(remapper, "rawFieldMaps");
            require(classes.size() > 1000 && methods.size() > 1000 && fields.size() > 1000, "Real remapper setup did not populate all mapping tables");
            Map<String, Object> stats = new LinkedHashMap<String, Object>();
            stats.put("mapping_resource", resource);
            stats.put("class_mappings", classes.size());
            stats.put("method_owners", methods.size());
            stats.put("field_owners", fields.size());
            stats.put("binpatches", patchCount);
            report.put(patched ? "patched_setup" : "baseline_setup", stats);
            deobf = new Transformer(loader, "DeobfuscationTransformer", patched);
            Class<?> deobfType = deobf.instance.getClass();
            Field rf = deobfType.getDeclaredField("READER_FLAGS");
            Field wf = deobfType.getDeclaredField("WRITER_FLAGS");
            rf.setAccessible(true); wf.setAccessible(true);
            readerFlags = rf.getInt(null); writerFlags = wf.getInt(null);
            require(readerFlags == ClassReader.EXPAND_FRAMES && writerFlags == ClassWriter.COMPUTE_MAXS, "Unexpected original ASM flags");
            adapterConstructor = loader.loadClass(PREFIX + "deobf.FMLRemappingAdapter").getConstructor(ClassVisitor.class);
            System.out.println((patched ? "Patched" : "Baseline") + " setup: " + json(stats));
        }
        boolean skip(byte[] bytes) throws Throwable { return (boolean) guard.invokeExact(bytes); }
        boolean sideSkip(byte[] bytes) throws Throwable { return (boolean) sideGuard.invokeExact(bytes, side); }
        boolean eventSuper(String name, ClassLoader source) throws Throwable { return (boolean) eventGuard.invokeExact(name, source); }
        byte[] adapter(byte[] bytes) throws Exception {
            ClassWriter writer = new ClassWriter(writerFlags);
            ClassVisitor adapter = (ClassVisitor) adapterConstructor.newInstance(writer);
            new ClassReader(bytes).accept(adapter, readerFlags);
            return writer.toByteArray();
        }
        String map(String name) throws Exception { return (String) remapper.getClass().getMethod("map", String.class).invoke(remapper, name); }
        byte[] patchedClass(Sample sample) throws Throwable {
            String rawName = sample.name.replace('/', '.');
            String mappedName = map(sample.name).replace('/', '.');
            byte[] bytes = sample.bytes();
            return (byte[]) patch.invokeExact(rawName, mappedName, bytes);
        }
        Transformer events() throws Exception {
            if (eventTransformer == null) eventTransformer = new Transformer(loader, "EventSubscriptionTransformer", patched);
            return eventTransformer;
        }
        @Override public void close() throws Exception {
            if (launchSource instanceof Closeable) ((Closeable) launchSource).close();
            loader.close();
        }
    }

    private static byte[] sourceLoaderClass() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        String launch = "net/minecraft/launchwrapper/LaunchClassLoader";
        writer.visit(V1_8, ACC_PUBLIC | ACC_FINAL, SOURCE_LOADER, null, launch, null);
        writer.visitField(ACC_PRIVATE | ACC_FINAL, "source", "Ljava/lang/ClassLoader;", null, null).visitEnd();
        MethodVisitor ctor = writer.visitMethod(ACC_PUBLIC, "<init>", "(Ljava/lang/ClassLoader;)V", null, null);
        ctor.visitCode();
        // This pinned LaunchClassLoader(URL[]) passes List.of(urls) to a
        // manifest parser which calls addAll. Use its existing mutable-list
        // ClassLoader constructor, without changing any production class.
        ctor.visitVarInsn(ALOAD, 0); ctor.visitVarInsn(ALOAD, 1);
        ctor.visitMethodInsn(INVOKESPECIAL, launch, "<init>", "(Ljava/lang/ClassLoader;)V", false);
        ctor.visitVarInsn(ALOAD, 0); ctor.visitVarInsn(ALOAD, 1);
        ctor.visitFieldInsn(PUTFIELD, SOURCE_LOADER, "source", "Ljava/lang/ClassLoader;");
        ctor.visitInsn(RETURN); ctor.visitMaxs(0, 0); ctor.visitEnd();
        MethodVisitor method = writer.visitMethod(ACC_PUBLIC, "getClassBytes", "(Ljava/lang/String;)[B", null, new String[] {"java/io/IOException"});
        method.visitCode(); method.visitVarInsn(ALOAD, 0);
        method.visitFieldInsn(GETFIELD, SOURCE_LOADER, "source", "Ljava/lang/ClassLoader;");
        method.visitVarInsn(ALOAD, 1);
        method.visitMethodInsn(INVOKESTATIC, "VerifyFastTransformers", "readClass", "(Ljava/lang/ClassLoader;Ljava/lang/String;)[B", false);
        method.visitInsn(ARETURN); method.visitMaxs(0, 0); method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] emptyClass(String name, String parent, String signature) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(V1_8, ACC_PUBLIC, name, signature, parent, null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static String normalized(byte[] bytes) {
        ClassNode node = new ClassNode();
        // Both compressed and expanded frames enter the same tree representation.
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        StringBuilder frameTypes = new StringBuilder();
        for (MethodNode method : node.methods) {
            method.maxStack = 0; method.maxLocals = 0;
            Set<String> referencedTypes = new TreeSet<String>();
            // ASM may insert/expand frames; the oracle compares all executable
            // instructions, targets, names, signatures, descriptors and metadata.
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof FrameNode) {
                    FrameNode frame = (FrameNode) insn;
                    if (frame.local != null) for (Object type : frame.local) if (type instanceof String) referencedTypes.add((String) type);
                    if (frame.stack != null) for (Object type : frame.stack) if (type instanceof String) referencedTypes.add((String) type);
                    method.instructions.remove(insn);
                }
            }
            frameTypes.append(method.name).append(method.desc).append(referencedTypes).append('\n');
        }
        StringWriter text = new StringWriter();
        node.accept(new TraceClassVisitor(null, new Textifier(), new PrintWriter(text)));
        return text.toString() + "\nFRAME_CLASS_REFERENCES\n" + frameTypes;
    }

    private static void sameSemantics(String label, byte[] expected, byte[] actual) throws IOException {
        require(expected != null && actual != null, label + ": unexpected null bytecode");
        if (Arrays.equals(expected, actual)) return;
        String left = normalized(expected);
        String right = normalized(actual);
        if (left.equals(right)) return;
        Path failure = work.resolve("verify-mismatch");
        Files.createDirectories(failure);
        Files.write(failure.resolve("expected.txt"), left.getBytes(StandardCharsets.UTF_8));
        Files.write(failure.resolve("actual.txt"), right.getBytes(StandardCharsets.UTF_8));
        Files.write(failure.resolve("expected.class"), expected);
        Files.write(failure.resolve("actual.class"), actual);
        int first = 0;
        while (first < left.length() && first < right.length() && left.charAt(first) == right.charAt(first)) first++;
        throw new AssertionError(label + ": semantic mismatch at text offset " + first + "; details in " + failure);
    }

    private static final class DeobfStats {
        int classes, skipped, adapterChecks, binaryPatched, starRefinementSkips;
        void verify(Sample sample, World baseline, World patched) throws Throwable {
            sample.retain();
            byte[] input = sample.bytes();
            String name = sample.name.replace('/', '.');
            boolean skip = patched.skip(input);
            // The optimized world always runs first. Its misses cannot be warmed
            // by the oracle's eager mergeSuperMaps or original-method invocation.
            byte[] actual = patched.deobf.run(name, input);
            byte[] expected = baseline.deobf.run(name, input);
            if (skip) {
                require(actual == input, sample.origin + ": claimed skip did not preserve byte[] identity");
                sameSemantics("false deobf skip: " + sample.origin, expected, input);
                // Bypass original shouldTransform exemptions as well: the actual
                // FMLRemappingAdapter itself must be semantically unchanged.
                sameSemantics("adapter changed skipped class: " + sample.origin, baseline.adapter(input), input);
                skipped++; adapterChecks++;
                if (hasUtf8Star(input)) starRefinementSkips++;
            } else {
                require(Arrays.equals(expected, actual), "Non-skipped deobf bytes differ: " + sample.origin);
            }
            classes++;
        }
        Map<String, Object> result() {
            Map<String, Object> r = new LinkedHashMap<String, Object>();
            r.put("real_class_entries", classes); r.put("skipped", skipped);
            r.put("skip_percent", percent(skipped, classes)); r.put("direct_adapter_identity_checks", adapterChecks);
            r.put("binary_patched_variants", binaryPatched); r.put("false_skips", 0); r.put("mismatches", 0);
            r.put("star_refinement_additional_skips", starRefinementSkips);
            return r;
        }
    }

    private static boolean contains(byte[] bytes, String value) {
        byte[] needle = value.getBytes(StandardCharsets.UTF_8);
        outer: for (int i = 0; i <= bytes.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) if (bytes[i + j] != needle[j]) continue outer;
            return true;
        }
        return false;
    }

    /** Count exactly the inputs rejected by the former any-UTF8-asterisk guard. */
    private static boolean hasUtf8Star(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        for (int i = 1; i < reader.getItemCount(); i++) {
            int item = reader.getItem(i);
            if (item == 0 || reader.readByte(item - 1) != 1) continue;
            int end = item + 2 + reader.readUnsignedShort(item);
            for (int pos = item + 2; pos < end; pos++) if (reader.readByte(pos) == '*') return true;
        }
        return false;
    }

    private static boolean major(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String prefix : MAJOR_MODS) if (name.startsWith(prefix)) return true;
        return false;
    }

    private static double percent(long part, long total) { return total == 0 ? 0.0 : 100.0 * part / total; }

    private static final class Selection {
        final List<Sample> differential = new ArrayList<Sample>();
        final List<Sample> mods = new ArrayList<Sample>();
        final List<Sample> sides = new ArrayList<Sample>();
        final List<Sample> benchmark = new ArrayList<Sample>();
        final List<Map<String, Object>> perJar = new ArrayList<Map<String, Object>>();
        int sideClient, sideServer;
        long allClasses, allSkipped, starRefinementSkips;
    }

    private static Selection scan(Corpus corpus, List<Path> mods, Path vanilla, World patched, int benchmarkCount) throws Throwable {
        Selection result = new Selection();
        List<Sample> vanillaClasses = corpus.classes.get(vanilla);
        require(vanillaClasses != null && vanillaClasses.size() > 1000, "Missing real vanilla class corpus");
        for (Sample sample : vanillaClasses) { sample.retain(); result.differential.add(sample); }
        Set<String> foundMajor = new HashSet<String>();
        Random reservoir = new Random(0x574631L);
        int sideCapacity = 2048;
        long annotatedSeen = 0;
        for (int jarIndex = 0; jarIndex < mods.size(); jarIndex++) {
            Path path = mods.get(jarIndex);
            List<Sample> samples = corpus.classes.get(path);
            int skipped = 0;
            boolean selected = major(path);
            if (selected) for (String prefix : MAJOR_MODS)
                if (path.getFileName().toString().toLowerCase(Locale.ROOT).startsWith(prefix)) foundMajor.add(prefix);
            for (int i = 0; i < samples.size(); i++) {
                Sample sample = samples.get(i);
                byte[] bytes = sample.bytes();
                sample.header(bytes);
                sample.skip = patched.skip(bytes);
                if (sample.skip) skipped++;
                if (sample.skip && hasUtf8Star(bytes)) result.starRefinementSkips++;
                result.mods.add(sample);
                if (!corpus.headers.containsKey(sample.name)) corpus.headers.put(sample.name, sample);
                if (selected || i < 2) {
                    sample.saved = bytes;
                    result.differential.add(sample);
                }
                if (contains(bytes, SIDE_ONLY)) {
                    annotatedSeen++;
                    if (contains(bytes, "CLIENT")) result.sideClient++;
                    if (contains(bytes, "SERVER")) result.sideServer++;
                    if (result.sides.size() < sideCapacity) {
                        sample.saved = bytes; result.sides.add(sample);
                    } else {
                        long slot = (long) (reservoir.nextDouble() * annotatedSeen);
                        if (slot < sideCapacity) { sample.saved = bytes; result.sides.set((int) slot, sample); }
                    }
                }
            }
            Map<String, Object> stats = new LinkedHashMap<String, Object>();
            stats.put("jar", path.getFileName().toString());
            stats.put("classes", samples.size()); stats.put("skipped", skipped);
            stats.put("skip_percent", percent(skipped, samples.size()));
            result.perJar.add(stats); result.allClasses += samples.size(); result.allSkipped += skipped;
            if (selected || (jarIndex + 1) % 50 == 0 || jarIndex + 1 == mods.size()) {
                System.out.printf(Locale.ROOT, "Guard scan %d/%d jars: %,d classes; %.3f%% skipped (%s)%n",
                    jarIndex + 1, mods.size(), result.allClasses, percent(result.allSkipped, result.allClasses), path.getFileName());
            }
        }
        for (String prefix : MAJOR_MODS) require(foundMajor.contains(prefix), "Required real major mod missing: " + prefix);
        require(result.sideClient > 0 && result.sideServer > 0, "Real CLIENT and SERVER SideOnly coverage missing");
        // Uniform deterministic sample across ALL mod class entries, including slow
        // candidates, rather than selecting only guard successes for the benchmark.
        List<Sample> shuffled = new ArrayList<Sample>(result.mods);
        Collections.shuffle(shuffled, new Random(0x57463142L));
        for (Sample sample : shuffled.subList(0, Math.min(benchmarkCount, shuffled.size()))) {
            sample.retain(); result.benchmark.add(sample);
        }
        Map<String, Object> stats = new LinkedHashMap<String, Object>();
        stats.put("mod_jars", mods.size()); stats.put("physical_class_entries", result.allClasses);
        stats.put("skipped", result.allSkipped); stats.put("skip_percent", percent(result.allSkipped, result.allClasses));
        stats.put("conservative_star_skipped", result.allSkipped - result.starRefinementSkips);
        stats.put("conservative_star_skip_percent", percent(result.allSkipped - result.starRefinementSkips, result.allClasses));
        stats.put("star_refinement_additional_skips", result.starRefinementSkips);
        stats.put("star_refinement_percentage_points", percent(result.starRefinementSkips, result.allClasses));
        stats.put("denominator", "Every physical .class entry in every production mod JAR, including versioned entries and duplicates");
        stats.put("per_jar", result.perJar); report.put("all_mod_skip_rate", stats);
        return result;
    }

    private static void verifyOriginalBodies(Path baseline, Path patched) throws Exception {
        for (String transformer : new String[] {"DeobfuscationTransformer", "EventSubscriptionTransformer", "SideTransformer"}) {
            String name = PREFIX.replace('.', '/') + transformer + ".class";
            ClassNode before = new ClassNode(); ClassNode after = new ClassNode();
            try (JarFile original = new JarFile(baseline.toFile()); JarFile candidate = new JarFile(patched.toFile())) {
                new ClassReader(readAll(original.getInputStream(original.getJarEntry(name)))).accept(before, 0);
                new ClassReader(readAll(candidate.getInputStream(candidate.getJarEntry(name)))).accept(after, 0);
            }
            MethodNode original = null, renamed = null;
            for (MethodNode method : before.methods) if (method.name.equals("transform") && method.desc.equals(TRANSFORM_DESC)) original = method;
            for (MethodNode method : after.methods) if (method.name.equals("gc112$originalTransform") && method.desc.equals(TRANSFORM_DESC)) renamed = method;
            require(original != null && renamed != null && (renamed.access & ACC_PUBLIC) != 0, "Missing public original transformer API: " + transformer);
            renamed.name = original.name; renamed.access = original.access;
            require(methodText(original).equals(methodText(renamed)), "Original transformer body changed: " + transformer);
            require(before.version == after.version, "Original classfile version changed: " + transformer);
        }
        report.put("original_transformer_bodies_preserved", 3);
    }

    /** Supplemental phase after an artifact-identical completed deobf checkpoint. */
    private static Selection selectSupplemental(Corpus corpus, List<Path> mods, int benchmarkCount) throws IOException {
        Selection result = new Selection();
        for (Path path : mods) {
            List<Sample> samples = corpus.classes.get(path); result.mods.addAll(samples);
            if (!major(path)) continue;
            for (Sample sample : samples) {
                if (result.sides.size() >= 2048) break;
                byte[] bytes = sample.bytes();
                if (contains(bytes, SIDE_ONLY)) { sample.saved = bytes; sample.header(bytes); result.sides.add(sample); }
            }
        }
        List<Sample> shuffled = new ArrayList<Sample>(result.mods);
        Collections.shuffle(shuffled, new Random(0x57463142L));
        for (Sample sample : shuffled.subList(0, Math.min(benchmarkCount, shuffled.size()))) { sample.retain(); result.benchmark.add(sample); }
        return result;
    }

    private static String methodText(MethodNode method) {
        Textifier text = new Textifier();
        method.accept(new TraceMethodVisitor(text));
        StringWriter out = new StringWriter(); text.print(new PrintWriter(out));
        return out.toString();
    }

    private static Sample fixture(String name, byte[] bytes) {
        Sample sample = new Sample("fixture:" + name, bytes); sample.header(bytes); return sample;
    }

    private static byte[] fieldFixture(String name, String field, String desc, String signature) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(V1_8, ACC_PUBLIC, name, null, "java/lang/Object", null);
        writer.visitField(ACC_PUBLIC, field, desc, signature, null).visitEnd();
        writer.visitEnd(); return writer.toByteArray();
    }

    private static byte[] staticFixture(String owner, String name, String desc) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(V1_8, ACC_PUBLIC, "gc112/fixture/NamedStatic", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(ACC_PUBLIC | ACC_STATIC, "gc112$probe", "()V", null, null);
        method.visitCode(); method.visitFieldInsn(GETSTATIC, owner, name, desc);
        method.visitInsn(POP); method.visitInsn(RETURN); method.visitMaxs(0, 0); method.visitEnd();
        writer.visitEnd(); return writer.toByteArray();
    }

    @SuppressWarnings("unchecked")
    private static void verifyFixtures(Corpus corpus, World baseline, World patched) throws Throwable {
        Map<String, String> classes = (Map<String, String>) field(baseline.remapper, "classNameBiMap");
        Map<String, Map<String, String>> methods = (Map<String, Map<String, String>>) field(baseline.remapper, "rawMethodMaps");
        Map<String, Map<String, String>> fields = (Map<String, Map<String, String>>) field(baseline.remapper, "rawFieldMaps");
        List<String> names = new ArrayList<String>(classes.keySet()); Collections.sort(names);
        String obfuscated = names.get(0);
        String methodKey = null; String fieldName = null;
        Set<String> obfFieldNames = new HashSet<String>();
        for (Map<String, String> map : fields.values()) for (String key : map.keySet()) {
            String name = key.split(":", 2)[0]; obfFieldNames.add(name);
            if (fieldName == null) fieldName = name;
        }
        for (Map<String, String> map : methods.values()) for (String key : map.keySet()) {
            int split = key.indexOf('(');
            if (split > 0 && key.substring(split).equals("()V")) { methodKey = key; break; }
        }
        require(methodKey != null && fieldName != null, "Could not select real raw member mapping fixtures");
        List<Sample> rejected = new ArrayList<Sample>();
        rejected.add(fixture("this_class", emptyClass(obfuscated, "java/lang/Object", null)));
        rejected.add(fixture("inner_prefix", fieldFixture("gc112/fixture/Inner", "gc112$value", "L" + obfuscated + "$NotExplicitlyMapped$Nested;", null)));
        rejected.add(fixture("array_component", fieldFixture("gc112/fixture/Array", "gc112$value", "[[L" + obfuscated + ";", null)));
        rejected.add(fixture("signature_type", fieldFixture("gc112/fixture/Signature", "gc112$value", "Ljava/util/List;", "Ljava/util/List<L" + obfuscated + ";>;")));
        byte[] strippedSignature = fieldFixture("gc112/fixture/Strip", "gc112$value", "Ljava/util/List;", "Ljava/util/List<!*>;");
        rejected.add(fixture("signature_stripping", strippedSignature));
        rejected.add(fixture("wildcard_with_mapped_type", fieldFixture("gc112/fixture/WildcardMapped", "gc112$value",
            "Ljava/util/Map;", "Ljava/util/Map<*L" + obfuscated + ";>;")));
        rejected.add(fixture("signature_inner_dot", fieldFixture("gc112/fixture/Dotted", "gc112$value", "Ljava/lang/Object;",
            "Lgc112/fixture/Outer<Ljava/lang/String;>.Inner;")));
        rejected.add(fixture("unreferenced_field_declaration", fieldFixture("gc112/fixture/Declaration", fieldName, "I", null)));
        ClassWriter declaration = new ClassWriter(0);
        declaration.visit(V1_8, ACC_PUBLIC | ACC_ABSTRACT, "gc112/fixture/MethodDeclaration", null, "java/lang/Object", null);
        declaration.visitMethod(ACC_PUBLIC | ACC_ABSTRACT, methodKey.substring(0, methodKey.indexOf('(')), "()V", null, null).visitEnd();
        declaration.visitEnd(); rejected.add(fixture("unreferenced_method_declaration", declaration.toByteArray()));

        Handle metafactory = new Handle(H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory", "metafactory",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;", false);
        ClassWriter lambda = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        lambda.visit(V1_8, ACC_PUBLIC, "gc112/fixture/Lambda", null, "java/lang/Object", null);
        MethodVisitor lm = lambda.visitMethod(ACC_STATIC, "gc112$lambdaProbe", "()V", null, null);
        lm.visitCode();
        lm.visitInvokeDynamicInsn(methodKey.substring(0, methodKey.indexOf('(')), "()Ljava/lang/Runnable;", metafactory,
            Type.getMethodType("()V"), new Handle(H_INVOKESTATIC, "gc112/fixture/Lambda", "gc112$impl", "()V", false), Type.getMethodType("()V"));
        lm.visitInsn(POP); lm.visitInsn(RETURN); lm.visitMaxs(0, 0); lm.visitEnd(); lambda.visitEnd();
        rejected.add(fixture("lambda_SAM_descriptor_differs_from_callsite", lambda.toByteArray()));
        DeobfStats fixtureStats = new DeobfStats();
        for (Sample sample : rejected) {
            require(!patched.skip(sample.saved), "Guard accepted required conservative fixture " + sample.origin);
            fixtureStats.verify(sample, baseline, patched);
        }
        ClassNode strippedOut = new ClassNode();
        new ClassReader(baseline.adapter(strippedSignature)).accept(strippedOut, 0);
        require(strippedOut.fields.get(0).signature == null,
            "Exact !* fixture did not exercise FML signature stripping");
        byte[] wildcard = fieldFixture("gc112/fixture/Wildcard", "gc112$value", "Ljava/util/List;", "Ljava/util/List<*>;");
        require(patched.skip(wildcard), "Ordinary wildcard signature should take the exact !* fast path");
        fixtureStats.verify(fixture("signature_wildcard", wildcard), baseline, patched);
        byte[] nestedWildcard = fieldFixture("gc112/fixture/NestedWildcard", "gc112$value", "Ljava/util/Map;",
            "Ljava/util/Map<Ljava/lang/String;Ljava/util/List<*>;>;");
        require(patched.skip(nestedWildcard), "Nested ordinary wildcard signature should skip");
        fixtureStats.verify(fixture("signature_nested_wildcard", nestedWildcard), baseline, patched);
        byte[] plain = emptyClass("gc112/fixture/Plain", "java/lang/Object", null);
        require(patched.skip(plain), "Guard never accepts even a proven no-op class");
        fixtureStats.verify(fixture("plain", plain), baseline, patched);
        require(Arrays.equals(baseline.deobf.run("gc112.fixture.Plain", plain), patched.deobf.original("gc112.fixture.Plain", plain)), "Public deobf original API differs");
        // A skipped parent must still be discovered lazily for a later transformed child.
        String parent = "gc112/fixture/LazyParent";
        byte[] parentBytes = fieldFixture(parent, "gc112$lateField", "I", null);
        corpus.fixtures.put(parent + ".class", parentBytes);
        require(patched.skip(parentBytes), "Lazy-parent fixture must actually take the skip");
        fixtureStats.verify(fixture("lazy_parent", parentBytes), baseline, patched);
        ClassWriter child = new ClassWriter(0);
        child.visit(V1_8, ACC_PUBLIC, "gc112/fixture/LazyChild", null, parent, null);
        child.visitField(ACC_PUBLIC, "gc112$mappedType", "L" + obfuscated + ";", null, null).visitEnd(); child.visitEnd();
        fixtureStats.verify(fixture("lazy_subclass", child.toByteArray()), baseline, patched);
        require(((Map<?, ?>) field(patched.remapper, "fieldNameMaps")).containsKey(parent), "Skipped parent's super maps were not merged lazily");
        verifyNamedStatic(baseline, patched, obfFieldNames, fixtureStats);

        ClassWriter tags = new ClassWriter(0);
        tags.visit(V11, ACC_PUBLIC, "gc112/fixture/ConstantTags", null, "java/lang/Object", null);
        tags.newConst(123); tags.newConst(1.25f); tags.newConst(1234567890123L); tags.newConst(1.125d);
        tags.newConst("Chinese 路径 \u0000 \ud83d\ude00"); tags.newConst(Type.getType("[[Ljava/lang/String;"));
        tags.newField("java/lang/System", "out", "Ljava/io/PrintStream;");
        tags.newMethod("java/lang/Object", "toString", "()Ljava/lang/String;", false);
        tags.newMethod("java/util/List", "size", "()I", true);
        tags.newConst(Type.getMethodType("()V"));
        tags.newConst(new Handle(H_INVOKESTATIC, "gc112/fixture/ConstantTags", "gc112$impl", "()V", false));
        Handle constantBootstrap = new Handle(H_INVOKESTATIC, "java/lang/invoke/ConstantBootstraps", "nullConstant",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;", false);
        tags.newConst(new ConstantDynamic("gc112$constant", "Ljava/lang/Object;", constantBootstrap));
        tags.newInvokeDynamic("gc112$dynamic", "()Ljava/lang/Runnable;", metafactory, Type.getMethodType("()V"),
            new Handle(H_INVOKESTATIC, "gc112/fixture/ConstantTags", "gc112$impl", "()V", false), Type.getMethodType("()V"));
        tags.visitEnd();
        byte[] allTags = tags.toByteArray(); fixtureStats.verify(fixture("constant_pool_tags", allTags), baseline, patched);
        ClassWriter module = new ClassWriter(0);
        module.visit(V9, ACC_MODULE, "module-info", null, null, null);
        ModuleVisitor mv = module.visitModule("gc112.fixture", 0, null);
        mv.visitRequire("java.base", ACC_MANDATED, null); mv.visitExport("gc112/fixture", 0); mv.visitEnd(); module.visitEnd();
        byte[] moduleBytes = module.toByteArray(); fixtureStats.verify(fixture("module_package_tags", moduleBytes), baseline, patched);
        Set<Integer> observed = new TreeSet<Integer>(); observed.addAll(poolTags(allTags)); observed.addAll(poolTags(moduleBytes));
        for (int tag : new int[] {1, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 15, 16, 17, 18, 19, 20})
            require(observed.contains(tag), "Missing constant-pool tag fixture " + tag);
        int malformed = 0;
        for (int length = 0; length < plain.length; length++) {
            require(!patched.skip(Arrays.copyOf(plain, length)), "Truncated class accepted at length " + length); malformed++;
        }
        byte[] invalid = plain.clone(); invalid[10] = (byte) 255;
        require(!patched.skip(invalid), "Unknown constant-pool tag accepted"); malformed++;
        invalid = Arrays.copyOf(plain, plain.length + 1);
        require(!patched.skip(invalid), "Trailing classfile bytes accepted"); malformed++;
        invalid = plain.clone(); invalid[6] = 0; invalid[7] = 70;
        require(!patched.skip(invalid), "Unsupported future major version accepted"); malformed++;
        Field dev = patched.deobf.instance.getClass().getDeclaredField("deobfuscatedEnvironment"); dev.setAccessible(true);
        dev.setBoolean(patched.deobf.instance, true);
        try { require(Arrays.equals(patched.deobf.original("gc112.fixture.Plain", plain), patched.deobf.run("gc112.fixture.Plain", plain)), "Guard altered dev-environment behavior"); }
        finally { dev.setBoolean(patched.deobf.instance, false); }
        Map<String, Object> stats = new LinkedHashMap<String, Object>();
        stats.put("semantic_fixtures", fixtureStats.classes); stats.put("malformed_truncation_cases", malformed);
        stats.put("constant_pool_tags", observed); stats.put("lazy_skipped_parent_resolution", true);
        stats.put("named_static_field_correction", true); stats.put("mismatches", 0); report.put("adversarial", stats);
        stats.put("ordinary_wildcard_signatures_skipped", 2); stats.put("exact_bang_star_uses_original", true);
        System.out.println("Adversarial fixtures: " + fixtureStats.classes + " semantic, " + malformed + " malformed/truncated, all CP tags; zero mismatches");
    }

    @SuppressWarnings("unchecked")
    private static void verifyNamedStatic(World baseline, World patched, Set<String> obfFields, DeobfStats stats) throws Throwable {
        Map<String, Map<String, String>> descriptions = (Map<String, Map<String, String>>) field(baseline.remapper, "fieldDescriptions");
        String owner = null, name = null, actualType = null;
        outer: for (String rawOwner : new TreeSet<String>(descriptions.keySet())) {
            String mappedOwner = baseline.map(rawOwner);
            if (!mappedOwner.startsWith("net/minecraft/")) continue;
            for (Map.Entry<String, String> entry : descriptions.get(rawOwner).entrySet()) {
                String desc = entry.getValue();
                if (desc == null || !desc.startsWith("L") || !desc.endsWith(";")) continue;
                String mappedType = baseline.map(desc.substring(1, desc.length() - 1));
                if (!mappedType.startsWith("net/minecraft/")) continue;
                String mappedName = (String) baseline.remapper.getClass().getMethod("mapFieldName", String.class, String.class, String.class)
                    .invoke(baseline.remapper, rawOwner, entry.getKey(), desc);
                if (obfFields.contains(mappedName)) continue;
                owner = mappedOwner; name = mappedName; actualType = "L" + mappedType + ";"; break outer;
            }
        }
        require(owner != null, "No real named Minecraft static-type fixture available");
        String suppliedType = actualType.equals("Lnet/minecraft/block/Block;") ? "Lnet/minecraft/item/Item;" : "Lnet/minecraft/block/Block;";
        Map<String, Map<String, String>> patchedDescriptions = (Map<String, Map<String, String>>) field(patched.remapper, "fieldDescriptions");
        Map<String, String> oldLeft = descriptions.get(owner), oldRight = patchedDescriptions.get(owner);
        Map<String, String> left = oldLeft == null ? new HashMap<String, String>() : new HashMap<String, String>(oldLeft);
        Map<String, String> right = oldRight == null ? new HashMap<String, String>() : new HashMap<String, String>(oldRight);
        // A prior remapping can populate the named-owner cache. Seed it with a
        // real type from setup, then restore it; no mapping data is invented.
        left.put(name, actualType); right.put(name, actualType);
        descriptions.put(owner, left); patchedDescriptions.put(owner, right);
        try {
            byte[] input = staticFixture(owner, name, suppliedType);
            require(!patched.skip(input), "Named Minecraft GETSTATIC with a non-obfuscated field name was skipped");
            byte[] original = baseline.adapter(input);
            require(!normalized(original).equals(normalized(input)), "Static fixture failed to exercise a real descriptor correction");
            stats.verify(fixture("named_minecraft_GETSTATIC_correction", input), baseline, patched);
            report.put("named_static_fixture", owner + "." + name + " " + suppliedType + " -> " + actualType);
        } finally {
            if (oldLeft == null) descriptions.remove(owner); else descriptions.put(owner, oldLeft);
            if (oldRight == null) patchedDescriptions.remove(owner); else patchedDescriptions.put(owner, oldRight);
        }
    }

    private static Set<Integer> poolTags(byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        in.skipBytes(8); int count = in.readUnsignedShort(); Set<Integer> tags = new TreeSet<Integer>();
        for (int i = 1; i < count; i++) {
            int tag = in.readUnsignedByte(); tags.add(tag);
            switch (tag) {
                case 1: in.readUTF(); break;
                case 3: case 4: case 9: case 10: case 11: case 12: case 17: case 18: in.skipBytes(4); break;
                case 5: case 6: in.skipBytes(8); i++; break;
                case 7: case 8: case 16: case 19: case 20: in.skipBytes(2); break;
                case 15: in.skipBytes(3); break;
                default: throw new IOException("Unexpected fixture constant pool tag " + tag);
            }
        }
        return tags;
    }

    private static final class Outcome {
        byte[] bytes;
        String failure;
        static Outcome run(Transformer transformer, Sample sample, boolean original) throws Throwable {
            Outcome result = new Outcome();
            try {
                result.bytes = original ? transformer.original(sample.name.replace('/', '.'), sample.bytes())
                    : transformer.run(sample.name.replace('/', '.'), sample.bytes());
            } catch (VirtualMachineError fatal) { throw fatal; }
            catch (Throwable error) { result.failure = error.getClass().getName() + ": " + error.getMessage(); }
            return result;
        }
    }

    private static void sameOutcome(String label, Outcome expected, Outcome actual, boolean semantic) throws Exception {
        require(Objects.equals(expected.failure, actual.failure), label + ": exception mismatch: " + expected.failure + " / " + actual.failure);
        if (expected.failure != null) return;
        if (semantic) sameSemantics(label, expected.bytes, actual.bytes);
        else require(Arrays.equals(expected.bytes, actual.bytes), label + ": byte mismatch");
    }

    private static int[] annotations(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        int[] counts = new int[8];
        annotationCounts(node.visibleAnnotations, counts, 2);
        for (FieldNode field : node.fields) annotationCounts(field.visibleAnnotations, counts, 4);
        for (MethodNode method : node.methods) annotationCounts(method.visibleAnnotations, counts, 6);
        return counts;
    }

    private static void annotationCounts(List<AnnotationNode> annotations, int[] counts, int shape) {
        if (annotations == null) return;
        for (AnnotationNode annotation : annotations) {
            if (!SIDE_ONLY.equals(annotation.desc) || annotation.values == null) continue;
            for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
                Object value = annotation.values.get(i + 1);
                if ("value".equals(annotation.values.get(i)) && value instanceof String[]) {
                    String side = ((String[]) value)[1];
                    if ("CLIENT".equals(side)) { counts[0]++; counts[shape]++; }
                    if ("SERVER".equals(side)) { counts[1]++; counts[shape + 1]++; }
                }
            }
        }
    }

    private static void verifySides(Selection selected, World baseline, World patched, Path baselineJar,
            Path patchedJar, List<Path> dependencies, Corpus corpus) throws Throwable {
        List<Sample> samples = new ArrayList<Sample>(selected.sides);
        int clientAnnotations = 0, serverAnnotations = 0;
        int[] shapes = new int[8];
        for (Sample sample : samples) {
            sample.retain(); int[] counts = annotations(sample.bytes());
            clientAnnotations += counts[0]; serverAnnotations += counts[1];
            for (int i = 0; i < counts.length; i++) shapes[i] += counts[i];
        }
        // Keep actual annotations as witnesses even if reservoir selection did
        // not retain a rare SERVER-only class. This does not rescan guard rates.
        if (clientAnnotations == 0 || serverAnnotations == 0) {
            for (Sample sample : selected.mods) {
                byte[] bytes = sample.bytes();
                if (!contains(bytes, SIDE_ONLY)) continue;
                int[] counts = annotations(bytes);
                if ((clientAnnotations == 0 && counts[0] > 0) || (serverAnnotations == 0 && counts[1] > 0)) {
                    sample.retain(); samples.add(sample);
                    clientAnnotations += counts[0]; serverAnnotations += counts[1];
                    for (int i = 0; i < counts.length; i++) shapes[i] += counts[i];
                }
                if (clientAnnotations > 0 && serverAnnotations > 0) break;
            }
        }
        require(clientAnnotations > 0 && serverAnnotations > 0, "Real mod @SideOnly(CLIENT/SERVER) annotations required");
        for (int i = 0; i < Math.min(128, selected.benchmark.size()); i++) samples.add(selected.benchmark.get(i));
        Map<String, Object> stats = new LinkedHashMap<String, Object>();
        stats.put("real_client_annotations", clientAnnotations); stats.put("real_server_annotations", serverAnnotations);
        Map<String, Object> shapeStats = new LinkedHashMap<String, Object>();
        shapeStats.put("CLIENT_class", shapes[2]); shapeStats.put("SERVER_class", shapes[3]);
        shapeStats.put("CLIENT_field", shapes[4]); shapeStats.put("SERVER_field", shapes[5]);
        shapeStats.put("CLIENT_method", shapes[6]); shapeStats.put("SERVER_method", shapes[7]);
        stats.put("real_annotation_shapes_in_sample", shapeStats);
        stats.put("CLIENT", verifySide(samples, baseline, patched));
        try (World originalServer = new World(baselineJar, dependencies, corpus, "SERVER", false, false);
             World patchedServer = new World(patchedJar, dependencies, corpus, "SERVER", true, false)) {
            stats.put("SERVER", verifySide(samples, originalServer, patchedServer));
        }
        stats.put("mismatches", 0); report.put("side_transformer", stats);
        System.out.println("Side differential CLIENT + SERVER: " + samples.size() + " real inputs each, zero mismatches");
    }

    private static Map<String, Object> verifySide(List<Sample> samples, World baseline, World patched) throws Throwable {
        int skipped = 0, rejected = 0, edited = 0;
        int realRejected = 0, realEdited = 0;
        List<Sample> withFixtures = new ArrayList<Sample>(samples);
        for (String side : new String[] {"CLIENT", "SERVER"}) {
            ClassWriter classOnly = new ClassWriter(0);
            classOnly.visit(V1_8, ACC_PUBLIC, "gc112/fixture/SideClass" + side, null, "java/lang/Object", null);
            AnnotationVisitor annotation = classOnly.visitAnnotation(SIDE_ONLY, true);
            annotation.visitEnum("value", "Lnet/minecraftforge/fml/relauncher/Side;", side); annotation.visitEnd();
            classOnly.visitEnd(); withFixtures.add(fixture("side_class_" + side, classOnly.toByteArray()));
            ClassWriter members = new ClassWriter(0);
            members.visit(V1_8, ACC_PUBLIC | ACC_ABSTRACT, "gc112/fixture/SideMembers" + side, null, "java/lang/Object", null);
            FieldVisitor f = members.visitField(ACC_PUBLIC, "gc112$sideField", "I", null, null);
            annotation = f.visitAnnotation(SIDE_ONLY, true);
            annotation.visitEnum("value", "Lnet/minecraftforge/fml/relauncher/Side;", side); annotation.visitEnd(); f.visitEnd();
            MethodVisitor m = members.visitMethod(ACC_PUBLIC | ACC_ABSTRACT, "gc112$sideMethod", "()V", null, null);
            annotation = m.visitAnnotation(SIDE_ONLY, true);
            annotation.visitEnum("value", "Lnet/minecraftforge/fml/relauncher/Side;", side); annotation.visitEnd(); m.visitEnd();
            members.visitEnd(); withFixtures.add(fixture("side_members_" + side, members.toByteArray()));
        }
        for (Sample sample : withFixtures) {
            sample.retain();
            boolean skip = patched.sideSkip(sample.bytes());
            Outcome actual = Outcome.run(patched.sideTransformer, sample, false);
            Outcome expected = Outcome.run(baseline.sideTransformer, sample, false);
            Outcome renamed = Outcome.run(patched.sideTransformer, sample, true);
            sameOutcome("side original API " + sample.origin, expected, renamed, false);
            sameOutcome("side " + patched.side + " " + sample.origin, expected, actual, skip);
            if (skip) {
                require(actual.bytes == sample.bytes(), "Side skip must preserve byte[] identity");
                sameSemantics("false side skip " + sample.origin, expected.bytes, sample.bytes()); skipped++;
            }
            if (expected.failure != null) { rejected++; if (!sample.origin.startsWith("fixture:")) realRejected++; }
            else if (!normalized(expected.bytes).equals(normalized(sample.bytes()))) {
                edited++; if (!sample.origin.startsWith("fixture:")) realEdited++;
            }
        }
        require(edited > 0 && rejected > 0, "Both real SideOnly removals and class rejection must be covered on " + patched.side);
        Map<String, Object> stats = new LinkedHashMap<String, Object>();
        stats.put("classes", samples.size()); stats.put("skipped", skipped);
        stats.put("opposite_side_class_rejections", rejected); stats.put("member_removals", edited);
        stats.put("real_opposite_side_class_rejections", realRejected); stats.put("real_member_removals", realEdited);
        stats.put("synthetic_branch_fixtures", withFixtures.size() - samples.size());
        stats.put("mismatches", 0); return stats;
    }

    private static final class AliasLoader extends ClassLoader {
        final boolean event;
        int requests;
        AliasLoader(ClassLoader parent, boolean event) { super(parent); this.event = event; }
        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            if (!name.equals("gc112.fixture.SharedSuper")) throw new ClassNotFoundException(name);
            requests++;
            byte[] bytes = emptyClass(name.replace('.', '/'), event ? EVENT : "java/lang/Object", null);
            return defineClass(name, bytes, 0, bytes.length);
        }
    }

    private static void verifyEvents(Selection selected, World baseline, World patched, Corpus corpus) throws Throwable {
        baseline.loader.hierarchyOnly = true; patched.loader.hierarchyOnly = true;
        try {
            Transformer original = baseline.events(), candidate = patched.events();
            String modAncestor = "com/cleanroommc/fugue/transformer/universal/RemapTransformer";
            require(corpus.classBytes(modAncestor) != null, "Missing real Fugue ancestry regression fixture");
            boolean modEvent = corpus.eventAncestor(modAncestor, new HashSet<String>());
            Class<?> baselineMod = baseline.loader.loadClass(modAncestor.replace('/', '.'));
            require(baseline.loader.loadClass(EVENT.replace('/', '.')).isAssignableFrom(baselineMod) == modEvent,
                "Original world misresolved corpus-backed Fugue ancestry");
            require(patched.eventSuper(modAncestor, patched.loader) == modEvent,
                "Patched world misresolved corpus-backed Fugue ancestry");
            List<Sample> events = new ArrayList<Sample>(), ordinary = new ArrayList<Sample>();
            int indirect = 0;
            for (Sample sample : selected.mods) {
                if (sample.name == null) sample.header(sample.bytes());
                boolean event = corpus.eventAncestor(sample.parent, new HashSet<String>());
                if (event && events.size() < 512) {
                    sample.retain(); events.add(sample);
                    if (!EVENT.equals(sample.parent)) indirect++;
                } else if (!event && ordinary.size() < 512) { sample.retain(); ordinary.add(sample); }
                if (events.size() >= 512 && ordinary.size() >= 512 && indirect > 0) break;
            }
            require(!events.isEmpty() && indirect > 0 && !ordinary.isEmpty(), "Need direct/indirect real Event subclasses and non-Event mod classes");
            List<Sample> samples = new ArrayList<Sample>(events); samples.addAll(ordinary);
            int edited = 0;
            for (Sample sample : samples) {
                Outcome actual = Outcome.run(candidate, sample, false);
                Outcome expected = Outcome.run(original, sample, false);
                sameOutcome("event " + sample.origin, expected, actual, false);
                sameOutcome("event original API " + sample.origin, expected, Outcome.run(candidate, sample, true), false);
                require(expected.failure == null, "Event hierarchy fixture unexpectedly failed: " + sample.origin + " " + expected.failure);
                if (!Arrays.equals(sample.bytes(), expected.bytes)) edited++;
            }
            require(edited > 0, "Event test did not exercise the real EventClassVisitor rewrite");
            String[] seeded = {"java/lang/Object", "java/lang/Enum", "java/lang/Throwable", "java/lang/Exception",
                "java/lang/RuntimeException", "java/lang/Error", "java/lang/Thread", EVENT};
            for (String name : seeded) {
                long before = patched.loader.resolutionRequests;
                require(patched.eventSuper(name, patched.loader) == EVENT.equals(name), "Incorrect preseeded Event guard: " + name);
                require(before == patched.loader.resolutionRequests, "Preseeded guard performed class resolution: " + name);
            }
            int unresolvedOrdinary = 0;
            for (Sample sample : samples) if (sample.parent != null) {
                boolean expected = corpus.eventAncestor(sample.parent, new HashSet<String>());
                try { require(patched.eventSuper(sample.parent, patched.loader) == expected, "Incorrect Event ancestry cache: " + sample.origin); }
                catch (ClassNotFoundException unresolved) {
                    require(!expected, "Unresolved real Event superclass: " + sample.parent);
                    unresolvedOrdinary++; continue;
                }
                long afterFirst = patched.loader.resolutionRequests;
                require(patched.eventSuper(sample.parent, patched.loader) == expected, "Unstable Event ancestry cache");
                require(afterFirst == patched.loader.resolutionRequests, "Event guard re-resolved a cached superclass");
            }
            AliasLoader eventLoader = new AliasLoader(patched.loader, true);
            AliasLoader ordinaryLoader = new AliasLoader(patched.loader, false);
            require(patched.eventSuper("gc112/fixture/SharedSuper", eventLoader), "Per-loader positive Event cache fixture");
            require(!patched.eventSuper("gc112/fixture/SharedSuper", ordinaryLoader), "Event cache poisoned another loader");
            require(patched.eventSuper("gc112/fixture/SharedSuper", eventLoader), "Per-loader cache switch lost positive result");
            int missingResolutions = 0;
            for (int i = 0; i < 2; i++) {
                try { patched.eventSuper("gc112/fixture/MissingParent", patched.loader); }
                catch (ClassNotFoundException expected) { missingResolutions++; }
            }
            require(missingResolutions == 2, "Failed superclass resolution must retain original CNFE behavior");
            Map<String, Object> stats = new LinkedHashMap<String, Object>();
            stats.put("real_event_subclasses", events.size()); stats.put("indirect_event_subclasses", indirect);
            stats.put("real_non_event_classes", ordinary.size()); stats.put("rewritten_classes", edited);
            stats.put("preseeded_superclasses", seeded.length); stats.put("cross_loader_cache_isolation", true);
            stats.put("unresolved_non_event_superclasses", unresolvedOrdinary);
            stats.put("fugue_corpus_ancestor_regression", true);
            stats.put("baseline_hierarchy_shells", baseline.loader.hierarchyShells);
            stats.put("patched_hierarchy_shells", patched.loader.hierarchyShells);
            stats.put("resolution_scope", "Real FML Event/ListenerList/transformer; read-only ASM superclass shells for mod/game ancestry, no mod/game members or initializers are loaded");
            stats.put("mismatches", 0); report.put("event_transformer", stats);
            System.out.println("Event differential: " + events.size() + " real Event subclasses, " + ordinary.size() + " non-Events; zero mismatches");
        } finally { baseline.loader.hierarchyOnly = false; patched.loader.hierarchyOnly = false; }
    }

    private static long timed(List<Sample> samples, Transformer transformer) throws Throwable {
        long check = 0; long started = System.nanoTime();
        for (Sample sample : samples) {
            byte[] result = transformer.run(sample.name.replace('/', '.'), sample.saved);
            check += result.length + result[0];
        }
        long elapsed = System.nanoTime() - started; sink ^= check; return elapsed;
    }

    private static Map<String, Object> benchmark(List<Sample> samples, World baseline, World patched, int rounds) throws Throwable {
        // Equal workloads for both worlds, after all correctness checks. Timings
        // exclude disk reads, setup, text normalization and first-use map merges.
        for (int i = 0; i < 2; i++) { timed(samples, baseline.deobf); timed(samples, patched.deobf); }
        List<Double> before = new ArrayList<Double>(), after = new ArrayList<Double>();
        int skips = 0;
        for (Sample sample : samples) if (patched.skip(sample.saved)) skips++;
        for (int round = 0; round < rounds; round++) {
            long a, b;
            if ((round & 1) == 0) { a = timed(samples, baseline.deobf); b = timed(samples, patched.deobf); }
            else { b = timed(samples, patched.deobf); a = timed(samples, baseline.deobf); }
            before.add(a / 1000000.0); after.add(b / 1000000.0);
        }
        List<Double> left = new ArrayList<Double>(before), right = new ArrayList<Double>(after);
        Collections.sort(left); Collections.sort(right);
        double original = left.get(left.size() / 2), candidate = right.get(right.size() / 2);
        Map<String, Object> stats = new LinkedHashMap<String, Object>();
        stats.put("classes_per_round", samples.size()); stats.put("warmup_rounds_each", 2);
        stats.put("timed_rounds_each", rounds); stats.put("original_round_ms", before); stats.put("patched_round_ms", after);
        stats.put("original_median_ms", original); stats.put("patched_median_ms", candidate);
        stats.put("speedup", original / candidate); stats.put("sample_skip_percent", percent(skips, samples.size()));
        stats.put("sampling", "Deterministic uniform shuffle across all mod class entries; two equal warmups, alternating timing order, independent caches");
        System.out.printf(Locale.ROOT, "Warmed deobf benchmark %,d classes: %.3f ms -> %.3f ms, %.3fx; sample skip %.3f%%%n",
            samples.size(), original, candidate, original / candidate, percent(skips, samples.size()));
        return stats;
    }

    private static Map<String, String> arguments(String[] args) {
        Map<String, String> options = new HashMap<String, String>();
        for (int i = 0; i < args.length; i += 2) {
            require(i + 1 < args.length && args[i].startsWith("--"), "Arguments must be --name value pairs");
            options.put(args[i].substring(2), args[i + 1]);
        }
        return options;
    }

    private static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map) {
            StringBuilder out = new StringBuilder("{");
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                if (out.length() > 1) out.append(',');
                out.append(json(entry.getKey().toString())).append(':').append(json(entry.getValue()));
            }
            return out.append('}').toString();
        }
        if (value instanceof Iterable) {
            StringBuilder out = new StringBuilder("[");
            for (Object element : (Iterable<?>) value) { if (out.length() > 1) out.append(','); out.append(json(element)); }
            return out.append(']').toString();
        }
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toString().toCharArray()) {
            switch (c) {
                case '\\': out.append("\\\\"); break; case '"': out.append("\\\""); break;
                case '\n': out.append("\\n"); break; case '\r': out.append("\\r"); break; case '\t': out.append("\\t"); break;
                default: if (c < 32) out.append(String.format(Locale.ROOT, "\\u%04x", (int) c)); else out.append(c);
            }
        }
        return out.append('"').toString();
    }

    public static void main(String[] args) throws Throwable {
        Map<String, String> options = arguments(args);
        Path repo = Paths.get(options.get("repo")).toAbsolutePath().normalize();
        work = repo.resolve("patches/fml-transformer-fastpath/.work/verify-sandbox");
        Files.createDirectories(work);
        Path reportPath = Paths.get(options.get("report"));
        long started = System.nanoTime();
        try {
            require(System.getProperty("net.minecraftforge.gradle.GradleStart.srg.srg-mcp") == null
                && System.getProperty("crl.dev.extrapath") == null, "Development mappings properties must be absent");
            Path baselineJar = Paths.get(options.get("baseline")).toAbsolutePath().normalize();
            Path patchedJar = Paths.get(options.get("jar")).toAbsolutePath().normalize();
            verifyOriginalBodies(baselineJar, patchedJar);
            List<Path> dependencies = new ArrayList<Path>();
            for (String line : Files.readAllLines(Paths.get(options.get("classpath-file")), StandardCharsets.UTF_8))
                if (!line.trim().isEmpty()) dependencies.add(Paths.get(line.trim()).toAbsolutePath().normalize());
            List<Path> mods = new ArrayList<Path>();
            try (DirectoryStream<Path> files = Files.newDirectoryStream(repo.resolve("instance/game/mods"), "*.jar")) {
                for (Path path : files) mods.add(path.toAbsolutePath().normalize());
            }
            Collections.sort(mods); require(mods.size() == 514, "Expected all 514 production mod JARs, found " + mods.size());
            Path vanilla = repo.resolve("instance/versions/1.12.2/1.12.2.jar");
            List<Path> sources = new ArrayList<Path>();
            sources.add(baselineJar); sources.add(vanilla);
            for (Path dependency : dependencies) if (!dependency.getFileName().toString().startsWith("cleanroom-")) sources.add(dependency);
            sources.addAll(mods);
            try (Corpus corpus = new Corpus(sources);
                 World baseline = new World(baselineJar, dependencies, corpus, "CLIENT", false, true);
                 World patched = new World(patchedJar, dependencies, corpus, "CLIENT", true, true)) {
                // Adversarial fixtures precede corpus traversal: tables must not
                // accidentally incorporate the oracle's identity field mappings.
                boolean supplemental = "true".equals(options.get("supplemental"));
                if (!supplemental) verifyFixtures(corpus, baseline, patched);
                Selection selected = supplemental
                    ? selectSupplemental(corpus, mods, Integer.parseInt(options.get("benchmark-classes")))
                    : scan(corpus, mods, vanilla, patched, Integer.parseInt(options.get("benchmark-classes")));
                if (!supplemental) require(selected.differential.size() >= Integer.parseInt(options.get("min-classes")), "Insufficient real differential class entries");
                DeobfStats stats = new DeobfStats();
                for (Sample sample : selected.differential) {
                    stats.verify(sample, baseline, patched);
                    if (sample.jar != null && Paths.get(sample.jar.getName()).equals(vanilla)) {
                        byte[] left = baseline.patchedClass(sample);
                        byte[] right = patched.patchedClass(sample);
                        require(Arrays.equals(left, right), "Real binpatch input mismatch: " + sample.origin);
                        if (left != null && !Arrays.equals(left, sample.bytes())) {
                            Sample binary = new Sample("binpatched:" + sample.origin, left); binary.header(left);
                            stats.verify(binary, baseline, patched); stats.binaryPatched++;
                        }
                    }
                    if (stats.classes % 2000 == 0) System.out.println("Deobf differential: " + stats.classes + " real inputs, zero mismatches");
                }
                if (!supplemental) report.put("deobfuscation", stats.result());
                verifySides(selected, baseline, patched, baselineJar, patchedJar, dependencies, corpus);
                verifyEvents(selected, baseline, patched, corpus);
                report.put("deobfuscation_benchmark", benchmark(selected.benchmark, baseline, patched, Integer.parseInt(options.get("benchmark-rounds"))));
                report.put("sandbox", work.toString());
                report.put("minecraft_or_mod_initializers_executed", false);
                report.put("passed", true);
                if (supplemental) System.out.println("PASS: supplemental Side/Event differential and warmed benchmark; completed deobf checkpoint reused by runner");
                else System.out.printf(Locale.ROOT, "PASS: %,d deobf inputs, all 514 mods %,d class entries %.3f%% skipped, zero false skips/mismatches%n",
                    stats.classes, selected.allClasses, percent(selected.allSkipped, selected.allClasses));
            }
        } catch (Throwable error) {
            report.put("passed", false); report.put("error", error.toString());
            throw error;
        } finally {
            report.put("verification_wall_ms", (System.nanoTime() - started) / 1000000.0);
            Files.write(reportPath, (json(report) + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }
}
