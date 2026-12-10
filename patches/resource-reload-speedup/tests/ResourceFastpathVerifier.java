import greedycraft.resourcefastpath.ResourceFastpathTransformer;
import greedycraft.resourcefastpath.ResourcePathScope;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Actual vanilla formatter/lookup bytecode with only external game services stubbed. */
public final class ResourceFastpathVerifier implements Opcodes {
    static int checks;
    static final String BASE = "ResourceFastpathVerifier$";
    public interface Formatter { String format(Object location); }
    public interface Manager { Object first(Object location) throws Exception; List<?> all(Object location) throws Exception; }
    public interface Pack { boolean exists(Location location); InputStream stream(Location location) throws IOException; String name(); }
    public static class Location {
        final String domain, path;
        public Location(String domain, String path) { this.domain = domain; this.path = path; }
        public String domain() { return domain; }
        public String path() { return path; }
        @Override public String toString() { return domain() + ":" + path(); }
    }
    public static final class ChangingLocation extends Location {
        int reads;
        ChangingLocation() { super("test", "dynamic"); }
        @Override public String path() { return super.path() + reads++; }
    }
    public static final class Value {
        final String pack; final InputStream data, metadata;
        public Value(String pack, Location location, InputStream data, InputStream metadata, Object serializer) {
            this.pack = pack; this.data = data; this.metadata = metadata;
        }
        String snapshot() throws IOException { return pack + ":" + read(data) + ":" + read(metadata); }
    }
    static String read(InputStream in) throws IOException {
        if (in == null) return "null";
        try (InputStream source = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] bytes = new byte[1024]; int count;
            while ((count = source.read(bytes)) != -1) out.write(bytes, 0, count);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
    static final class Loader extends ClassLoader {
        Loader() { super(ResourceFastpathVerifier.class.getClassLoader()); }
        Class<?> define(byte[] bytes) { return defineClass(null, bytes, 0, bytes.length); }
    }
    static final class Fixtures {
        final Formatter formatter; final Class<?> manager;
        Fixtures(Formatter formatter, Class<?> manager) { this.formatter = formatter; this.manager = manager; }
        Manager manager(List<Pack> packs) throws Exception { return (Manager) manager.getConstructor(List.class).newInstance(packs); }
    }
    static void check(boolean ok, String message) { checks++; if (!ok) throw new AssertionError(message); }
    static ClassNode node(byte[] bytes) { ClassNode node = new ClassNode(); new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES); return node; }
    static byte[] bytes(ClassNode node) { ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS); node.accept(writer); return writer.toByteArray(); }
    static byte[] entry(Path root, String name) throws IOException {
        try (JarFile jar = new JarFile(root.resolve("instance/versions/1.12.2/1.12.2.jar").toFile())) {
            try (InputStream in = jar.getInputStream(jar.getJarEntry(name + ".class")); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                return out.toByteArray();
            }
        }
    }
    static String named(String type) {
        if (type.equals("nf")) return "net/minecraft/util/ResourceLocation";
        if (type.equals("ced")) return "net/minecraft/client/resources/AbstractResourcePack";
        if (type.equals("cei")) return "net/minecraft/client/resources/FallbackResourceManager";
        if (type.equals("cer")) return "net/minecraft/client/resources/IResourcePack";
        if (type.equals("ceo")) return "net/minecraft/client/resources/IResource";
        if (type.equals("cew")) return "net/minecraft/client/resources/SimpleResource";
        if (type.equals("cfg")) return "net/minecraft/client/resources/data/MetadataSerializer";
        return type;
    }
    static String methodName(String owner, String name, String desc, int mode) {
        String srg = null, readable = null;
        if (owner.equals("nf") && desc.equals("()Ljava/lang/String;")) {
            if (name.equals("a")) { srg = "func_110623_a"; readable = "getResourcePath"; }
            if (name.equals("b")) { srg = "func_110624_b"; readable = "getResourceDomain"; }
        } else if (owner.equals("ced") && name.equals("c") && desc.equals("(Lnf;)Ljava/lang/String;")) {
            srg = "func_110592_c"; readable = "locationToName";
        } else if (owner.equals("cei")) {
            if (name.equals("a") && desc.equals("(Lnf;)Lceo;")) { srg = "func_110536_a"; readable = "getResource"; }
            if (name.equals("b") && desc.equals("(Lnf;)Ljava/util/List;")) { srg = "func_135056_b"; readable = "getAllResources"; }
        } else if (owner.equals("cer") && name.equals("b") && desc.equals("(Lnf;)Z")) {
            srg = "func_110589_b"; readable = "resourceExists";
        }
        return mode == 0 || srg == null ? name : mode == 1 ? srg : readable;
    }
    static ClassNode map(ClassNode type, Remapper mapper) { ClassNode result = new ClassNode(); type.accept(new ClassRemapper(result, mapper)); return result; }
    static ClassNode names(ClassNode type, final int mode) {
        return map(type, new Remapper() {
            @Override public String map(String name) { return mode == 0 ? name : named(name); }
            @Override public String mapMethodName(String owner, String name, String desc) { return methodName(owner, name, desc, mode); }
        });
    }
    static String original(String type) {
        for (String s : new String[]{"nf", "ced", "cei", "cer", "ceo", "cew", "cfg"}) if (type.equals(named(s))) return s;
        return type;
    }
    static ClassNode runtime(ClassNode type, final String formatter, final String manager) {
        return map(type, new Remapper() {
            @Override public String map(String name) {
                String raw = original(name);
                if (raw.equals("nf")) return BASE + "Location";
                if (raw.equals("ced")) return formatter;
                if (raw.equals("cei")) return manager;
                if (raw.equals("cer")) return BASE + "Pack";
                if (raw.equals("ceo") || raw.equals("cew")) return BASE + "Value";
                if (raw.equals("cfg")) return "java/lang/Object";
                return name;
            }
            @Override public String mapMethodName(String owner, String name, String desc) {
                String raw = original(owner);
                if (raw.equals("nf")) {
                    if (name.equals("a") || name.equals("func_110623_a") || name.equals("getResourcePath")) return "path";
                    if (name.equals("b") || name.equals("func_110624_b") || name.equals("getResourceDomain")) return "domain";
                }
                if (raw.equals("cer")) {
                    if (desc.endsWith(")Z")) return "exists";
                    if (desc.endsWith(")Ljava/io/InputStream;")) return "stream";
                    if (desc.equals("()Ljava/lang/String;")) return "name";
                }
                return name;
            }
        });
    }
    static void constructor(ClassNode type, boolean manager) {
        MethodNode method = new MethodNode(ACC_PUBLIC, "<init>", manager ? "(Ljava/util/List;)V" : "()V", null, null);
        method.instructions.add(new VarInsnNode(ALOAD, 0));
        method.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        if (manager) {
            method.instructions.add(new VarInsnNode(ALOAD, 0)); method.instructions.add(new VarInsnNode(ALOAD, 1));
            method.instructions.add(new FieldInsnNode(PUTFIELD, type.name, "a", "Ljava/util/List;"));
        }
        method.instructions.add(new InsnNode(RETURN)); method.maxLocals = manager ? 2 : 1;
        type.methods.add(method);
    }
    static void bridge(ClassNode type, String name, String target, String desc, boolean isStatic) {
        MethodNode method = new MethodNode(ACC_PUBLIC, name, "(Ljava/lang/Object;)" + (name.equals("format") ? "Ljava/lang/String;" : name.equals("all") ? "Ljava/util/List;" : "Ljava/lang/Object;"), null, new String[]{"java/lang/Exception"});
        if (!isStatic) method.instructions.add(new VarInsnNode(ALOAD, 0));
        method.instructions.add(new VarInsnNode(ALOAD, 1)); method.instructions.add(new TypeInsnNode(CHECKCAST, "nf"));
        method.instructions.add(new MethodInsnNode(isStatic ? INVOKESTATIC : INVOKEVIRTUAL, type.name, target, desc, false));
        method.instructions.add(new InsnNode(ARETURN)); method.maxLocals = 2; type.methods.add(method);
    }
    static ClassNode formatter(Path root) throws IOException {
        ClassNode type = node(entry(root, "ced"));
        type.access = ACC_PUBLIC | ACC_SUPER; type.interfaces.clear(); type.fields.clear();
        type.methods.removeIf(m -> !m.name.equals("c") || !m.desc.equals("(Lnf;)Ljava/lang/String;"));
        type.innerClasses.clear(); constructor(type, false);
        type.interfaces.add(BASE + "Formatter"); bridge(type, "format", "c", "(Lnf;)Ljava/lang/String;", true);
        return type;
    }
    static ClassNode manager(Path root) throws IOException {
        ClassNode type = node(entry(root, "cei"));
        type.access = ACC_PUBLIC | ACC_SUPER; type.interfaces.clear(); type.innerClasses.clear();
        type.fields.removeIf(f -> !f.name.equals("a") && !f.name.equals("c"));
        type.methods.removeIf(m -> !(m.name.equals("a") && m.desc.equals("(Lnf;)Lceo;"))
                && !(m.name.equals("b") && m.desc.equals("(Lnf;)Ljava/util/List;"))
                && !(m.name.equals("c") && m.desc.equals("(Lnf;)Lnf;"))
                && !(m.name.equals("d") && m.desc.equals("(Lnf;)V")));
        constructor(type, true);
        MethodNode stream = new MethodNode(ACC_PROTECTED, "a", "(Lnf;Lcer;)Ljava/io/InputStream;", null, new String[]{"java/io/IOException"});
        stream.instructions.add(new VarInsnNode(ALOAD, 2)); stream.instructions.add(new VarInsnNode(ALOAD, 1));
        stream.instructions.add(new MethodInsnNode(INVOKEINTERFACE, "cer", "a", "(Lnf;)Ljava/io/InputStream;", true));
        stream.instructions.add(new InsnNode(ARETURN)); stream.maxLocals = 3; type.methods.add(stream);
        type.interfaces.add(BASE + "Manager");
        bridge(type, "first", "a", "(Lnf;)Lceo;", false);
        bridge(type, "all", "b", "(Lnf;)Ljava/util/List;", false);
        return type;
    }
    static Fixtures fixtures(Path root, boolean patched, int mode) throws Exception {
        ClassNode formatter = names(formatter(root), mode), manager = names(manager(root), mode);
        ResourceFastpathTransformer transformer = new ResourceFastpathTransformer();
        if (patched) {
            byte[] f = bytes(formatter), m = bytes(manager);
            byte[] pf = transformer.transform("ced", named("ced").replace('/', '.'), f);
            byte[] pm = transformer.transform("cei", named("cei").replace('/', '.'), m);
            check(!Arrays.equals(f, pf) && !Arrays.equals(m, pm), "both actual target classes patched mode=" + mode);
            check(transformer.transform("ced", named("ced").replace('/', '.'), pf) == pf, "formatter idempotence");
            check(transformer.transform("cei", named("cei").replace('/', '.'), pm) == pm, "manager idempotence");
            formatter = node(pf); manager = node(pm);
        }
        Loader loader = new Loader();
        formatter = node(bytes(runtime(formatter, "offline/Formatter", "offline/Manager")));
        manager = node(bytes(runtime(manager, "offline/Formatter", "offline/Manager")));
        for (ClassNode type : Arrays.asList(formatter, manager)) {
            for (MethodNode method : type.methods) new Analyzer<BasicValue>(new BasicVerifier()).analyze(type.name, method);
        }
        return new Fixtures((Formatter) loader.define(bytes(formatter)).getConstructor().newInstance(), loader.define(bytes(manager)));
    }
    static final class TracePack implements Pack {
        final String name; final Formatter format; final List<String> trace; final Map<String,String> entries = new HashMap<>();
        int failure; Manager nested; boolean nesting;
        TracePack(String name, Formatter format, List<String> trace) { this.name = name; this.format = format; this.trace = trace; }
        public String name() { trace.add(name + ".name"); return name; }
        public boolean exists(Location location) {
            String path = format.format(location); trace.add(name + "?" + path);
            if (failure == 1) throw new IllegalStateException("probe-failure");
            if (nested != null && !nesting) {
                nesting = true;
                try { nested.first(new Location("test", "nested")); } catch (Exception expected) { trace.add(expected.getClass().getSimpleName()); }
                finally { nesting = false; }
                check(ResourcePathScope.lookup(location, Location.class) == null || path.equals(ResourcePathScope.lookup(location, Location.class)), "nested restores name");
            }
            return entries.containsKey(path);
        }
        public InputStream stream(Location location) throws IOException {
            String path = format.format(location); trace.add(name + "!" + path);
            if (failure == 2) throw new IOException("stream-failure");
            String value = entries.get(path);
            if (value == null) throw new FileNotFoundException(path);
            return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
        }
    }
    static String scenario(Fixtures f, int scenario, boolean all) throws Exception {
        List<String> trace = new ArrayList<>();
        TracePack low = new TracePack("low", f.formatter, trace), high = new TracePack("high", f.formatter, trace);
        low.entries.put("assets/test/value", "low-data"); low.entries.put("assets/test/value.mcmeta", "low-meta");
        if (scenario != 1) high.entries.put("assets/test/value", "high-data");
        if (scenario != 2) high.entries.put("assets/test/value.mcmeta", "high-meta");
        Manager manager = f.manager(Arrays.<Pack>asList(low, high));
        if (scenario == 5) high.failure = 1;
        if (scenario == 6) high.failure = 2;
        if (scenario == 9) high.nested = f.manager(Collections.<Pack>emptyList());
        Location location = scenario == 3 ? new Location("test", "missing")
                : scenario == 4 ? new Location("test", "../invalid")
                : scenario == 7 ? null : scenario == 8 ? new ChangingLocation() : new Location("test", "value");
        String result;
        try {
            if (all) {
                List<String> values = new ArrayList<>();
                for (Object value : manager.all(location)) values.add(((Value) value).snapshot());
                result = values.toString();
            } else result = ((Value) manager.first(location)).snapshot();
        } catch (Throwable failure) { result = failure.getClass().getName() + ":" + failure.getMessage(); }
        check(ResourcePathScopeVerifier.current() == null, "success/exception leaves no cached objects");
        return result + "\n" + trace;
    }
    static void verifyTargets(Path root) throws Exception {
        ResourceFastpathTransformer transformer = new ResourceFastpathTransformer();
        check(transformer.transform("x", "x", null) == null, "null bytes");
        byte[] source = entry(root, "ced");
        check(transformer.transform("elsewhere", "elsewhere", source) == source, "unrelated class identity");
        for (String name : new String[]{"ced", "cei"}) {
            byte[] raw = entry(root, name), patched = transformer.transform(name, name, raw);
            check(!Arrays.equals(raw, patched), "full production class transform " + name);
            check(transformer.transform(name, name, patched) == patched, "full production idempotence");
            ClassNode type = node(patched);
            for (MethodNode method : type.methods) new Analyzer<BasicValue>(new BasicVerifier()).analyze(type.name, method);
        }
        ClassNode unknown = formatter(root);
        MethodNode target = unknown.methods.get(0);
        target.instructions.insert(new MethodInsnNode(INVOKESTATIC, "java/lang/System", "nanoTime", "()J", false));
        target.instructions.insert(target.instructions.getFirst(), new InsnNode(POP2));
        byte[] unexpected = bytes(unknown);
        check(transformer.transform("ced", named("ced").replace('/', '.'), unexpected) == unexpected, "unknown formatter shape fails open");
        ClassNode resource = node(entry(root, "nf"));
        for (String method : new String[]{"a", "b"}) {
            MethodNode getter = null;
            for (MethodNode m : resource.methods) if (m.name.equals(method) && m.desc.equals("()Ljava/lang/String;")) getter = m;
            check(getter != null, "actual ResourceLocation getter");
            int operations = 0; String field = null;
            for (AbstractInsnNode insn : getter.instructions) if (insn.getOpcode() >= 0) {
                operations++;
                if (insn instanceof FieldInsnNode) { check(insn.getOpcode() == GETFIELD, "getter only reads"); field = ((FieldInsnNode) insn).name; }
            }
            check(operations == 3, "getter is ALOAD GETFIELD ARETURN");
            for (FieldNode f : resource.fields) if (f.name.equals(field)) check((f.access & ACC_FINAL) != 0, "actual resource field is final");
        }
        System.out.println("PASS transformer: real vanilla classes, ASM BasicVerifier, unknown shapes, idempotence, immutable exact-class getter proof");
    }
    static List<String[]> queries(Path here) throws IOException {
        List<String[]> rows = new ArrayList<>();
        for (String line : Files.readAllLines(here.resolve("tests/corpus-queries.tsv"), StandardCharsets.UTF_8))
            if (!line.startsWith("archive\t")) rows.add(line.split("\t", -1));
        return rows;
    }
    static void corpus(Path root, Path here) throws Exception {
        Fixtures original = fixtures(root, false, 0), patched = fixtures(root, true, 0);
        int count = 0, archives = 0; String previous = null; ZipFile zip = null;
        try {
            for (String[] query : queries(here)) {
                if (!query[0].equals(previous)) { if (zip != null) zip.close(); zip = new ZipFile(root.resolve(query[0]).toFile()); previous = query[0]; archives++; }
                Location resource = new Location(query[1], query[2]);
                String expected = original.formatter.format(resource); Object outer = ResourcePathScope.push(resource);
                try {
                    for (int i = 0; i < 4; i++) check(expected.equals(patched.formatter.format(resource)), "corpus formatter parity");
                    check(expected.equals(query[3]), "real archive resource path");
                    ZipEntry a = zip.getEntry(expected), b = zip.getEntry(patched.formatter.format(resource));
                    check(a != null && b != null && a.getCrc() == b.getCrc() && a.getSize() == Long.parseLong(query[4]), "real ZIP entry size/CRC");
                    Location metadata = new Location(query[1], query[2] + ".mcmeta");
                    check(original.formatter.format(metadata).equals(patched.formatter.format(metadata)), "real metadata path parity");
                    String missing = "assets/" + query[1] + "/gc112-confirmed-absent-7c1611";
                    check(zip.getEntry(missing) == null, "actual ZIP miss");
                } finally { ResourcePathScope.pop(outer); }
                check(ResourcePathScopeVerifier.current() == null, "corpus retains zero resource references after lookup");
                count++;
            }
        } finally { if (zip != null) zip.close(); }
        System.out.println("PASS corpus: " + count + " real resource queries across " + archives + " archives; 0 mismatches; names, metadata, ZIP sizes/CRCs, misses; 0 retained resource references");
    }
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]), here = Paths.get(args[1]);
        ResourcePathScopeVerifier.run(); verifyTargets(root);
        int cases = 0;
        for (int mode = 0; mode < 3; mode++) {
            Fixtures original = fixtures(root, false, mode), patched = fixtures(root, true, mode);
            for (int scenario = 0; scenario < 10; scenario++) for (boolean all : new boolean[]{false, true}) {
                check(scenario(original, scenario, all).equals(scenario(patched, scenario, all)), "lookup differential mode=" + mode + " case=" + scenario + " all=" + all); cases++;
            }
        }
        System.out.println("PASS lookup differential: " + cases + " cases; obfuscated/SRG/named, priority, metadata, misses, exceptions, subclasses, nesting; 0 mismatches");
        corpus(root, here);
        check(ResourcePathScopeVerifier.current() == null, "final cleanup");
        System.out.println("PASS total assertions=" + checks + "; JVM -Xverify:all; no game launched");
    }
}
