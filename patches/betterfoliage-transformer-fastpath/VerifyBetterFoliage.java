import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Loads real Transformer, MethodRef and ClassRef in isolated loaders; never launches the game. */
public final class VerifyBetterFoliage {
    static final String PKG = "mods.octarinecore.metaprog.";
    static volatile long sink;
    static class Loader extends URLClassLoader {
        Loader(Path jar) throws Exception { super(new URL[]{jar.toUri().toURL()}, VerifyBetterFoliage.class.getClassLoader()); }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("mods.octarinecore.") && !name.startsWith("mods.betterfoliage.")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> type = findLoadedClass(name);
                if (type == null) type = findClass(name);
                if (resolve) resolveClass(type);
                return type;
            }
        }
    }
    static class Runner implements AutoCloseable {
        final Loader loader;
        final Class<?> transformer;
        final Object instance;
        final Method transform, register, getter, setter;
        int callbacks;
        Runner(Path jar) throws Exception {
            loader = new Loader(jar);
            transformer = loader.loadClass(PKG + "Transformer");
            instance = transformer.getConstructor().newInstance();
            transform = transformer.getMethod("transform", String.class, String.class, byte[].class);
            getter = transformer.getMethod("getMethodTransformers");
            setter = transformer.getMethod("setMethodTransformers", List.class);
            register = transformer.getMethod("transformMethod", loader.loadClass(PKG + "MethodRef"), Class.forName("kotlin.jvm.functions.Function1"));
        }
        void add(String target, byte[] bytes) throws Exception {
            ClassNode node = new ClassNode();
            new ClassReader(bytes).accept(node, 0);
            MethodNode selected = node.methods.stream().filter(m -> (m.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) == 0
                    && Arrays.stream(Type.getArgumentTypes(m.desc)).noneMatch(t -> t.getSort() == Type.ARRAY)
                    && Type.getReturnType(m.desc).getSort() <= Type.DOUBLE)
                    .findFirst().orElseThrow(() -> new AssertionError("No concrete primitive method: " + target));
            Class<?> ref = loader.loadClass(PKG + "ClassRef");
            Object parent = ref.getConstructor(String.class).newInstance(target);
            Object result = loader.loadClass(PKG + "ClassRefPrimitive").getConstructor(String.class, Class.class)
                    .newInstance(Type.getReturnType(selected.desc).getDescriptor(), Object.class);
            Type[] argumentTypes = Type.getArgumentTypes(selected.desc);
            Object args = Array.newInstance(ref, argumentTypes.length);
            for (int i = 0; i < argumentTypes.length; i++) {
                Type argument = argumentTypes[i];
                Object argumentRef = argument.getSort() == Type.OBJECT
                        ? ref.getConstructor(String.class).newInstance(argument.getClassName())
                        : loader.loadClass(PKG + "ClassRefPrimitive").getConstructor(String.class, Class.class)
                            .newInstance(argument.getDescriptor(), Object.class);
                Array.set(args, i, argumentRef);
            }
            Object method = loader.loadClass(PKG + "MethodRef").getConstructor(ref, String.class, String.class, ref, args.getClass())
                    .newInstance(parent, selected.name, selected.name, result, args);
            Class<?> fn = Class.forName("kotlin.jvm.functions.Function1");
            Object callback = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[]{fn}, (p, m, a) -> {
                if (m.getName().equals("invoke")) {
                    callbacks++;
                    MethodNode methodNode = (MethodNode) a[0].getClass().getMethod("getMethod").invoke(a[0]);
                    methodNode.instructions.insert(new InsnNode(Opcodes.NOP));
                    return Class.forName("kotlin.Unit").getField("INSTANCE").get(null);
                }
                return null;
            });
            register.invoke(instance, method, callback);
        }
        Object run(String name, String transformed, byte[] bytes) throws Exception {
            try { return transform.invoke(instance, name, transformed, bytes); }
            catch (InvocationTargetException e) { return e.getCause().getClass().getName(); }
        }
        @SuppressWarnings("unchecked") List<Object> list() throws Exception { return (List<Object>) getter.invoke(instance); }
        public void close() throws Exception { loader.close(); }
    }
    static void equal(Runner old, Runner patched, String name, String transformed, byte[] bytes) throws Exception {
        Object left = old.run(name, transformed, bytes), right = patched.run(name, transformed, bytes);
        if (left instanceof byte[] && right instanceof byte[]) {
            if (!Arrays.equals((byte[]) left, (byte[]) right)) throw new AssertionError("Bytes differ: " + name + " / " + transformed);
        } else if (!Objects.equals(left, right)) throw new AssertionError("Outcome differs: " + name + " / " + transformed + " : " + left + " != " + right);
    }
    static long timed(Runner r, List<String> names, List<byte[]> bytes) throws Exception {
        long start = System.nanoTime();
        for (int i = 0; i < names.size(); i++) {
            Object value = r.run(names.get(i), names.get(i), bytes.get(i));
            if (!(value instanceof byte[])) throw new AssertionError(value);
            sink += ((byte[]) value).length;
        }
        return System.nanoTime() - start;
    }
    public static void main(String[] args) throws Exception {
        Path work = Paths.get(args[2]);
        List<String> names = new ArrayList<>();
        List<byte[]> bytes = new ArrayList<>();
        try (ZipFile corpus = new ZipFile(work.resolve("corpus.zip").toFile())) {
            for (Enumeration<? extends ZipEntry> it = corpus.entries(); it.hasMoreElements();) {
                ZipEntry entry = it.nextElement();
                byte[] value = corpus.getInputStream(entry).readAllBytes();
                names.add(new ClassReader(value).getClassName().replace('/', '.'));
                bytes.add(value);
            }
        }
        if (names.size() < 5000) throw new AssertionError("Corpus too small");
        int targetChecks = 0, edgeChecks = 0, mutationChecks = 0;
        Map<String, byte[]> targets = new LinkedHashMap<>();
        for (String line : Files.readAllLines(work.resolve("targets.tsv"))) {
            String[] parts = line.split("\t");
            targets.put(parts[0], Files.readAllBytes(work.resolve(parts[1])));
        }
        try (Runner old = new Runner(Paths.get(args[0])); Runner patched = new Runner(Paths.get(args[1]))) {
            for (Map.Entry<String, byte[]> entry : targets.entrySet()) { old.add(entry.getKey(), entry.getValue()); patched.add(entry.getKey(), entry.getValue()); }
            for (int i = 0; i < names.size(); i++) equal(old, patched, names.get(i), names.get(i), bytes.get(i));
            for (Map.Entry<String, byte[]> entry : targets.entrySet()) {
                String target = entry.getKey();
                byte[] value = entry.getValue();
                String internal = new ClassReader(value).getClassName();
                equal(old, patched, internal.replace('/', '.'), target, value); targetChecks++;
                equal(old, patched, target.replace('.', '/'), target.replace('.', '/'), value); targetChecks++;
                equal(old, patched, "unrelated.Misnamed", target, value); targetChecks++;
                equal(old, patched, target, "unrelated.Misnamed", value); targetChecks++;
                equal(old, patched, internal, target, bytes.get(0)); targetChecks++;
            }
            String[] unusual = {null, "", "bad//Name", "Lbad/Name;", "bad..Name", "bad\\Name"};
            for (String name : unusual) { equal(old, patched, name, name, bytes.get(0)); edgeChecks++; }
            equal(old, patched, "x.Y", "x.Y", null); edgeChecks++;
            equal(old, patched, "x.Y", "x.Y", new byte[0]); edgeChecks++;
            equal(old, patched, "x.Y", "x.Y", new byte[24]); edgeChecks++;
            byte[] future = bytes.get(0).clone(); future[7] = 100;
            equal(old, patched, "x.Y", "x.Y", future); edgeChecks++;
            Map.Entry<String, byte[]> first = targets.entrySet().iterator().next();
            old.add("test.Added", first.getValue()); patched.add("test.Added", first.getValue());
            equal(old, patched, "test.Added", "test.Added", first.getValue()); mutationChecks++;
            old.list().set(0, old.list().get(old.list().size() - 1));
            patched.list().set(0, patched.list().get(patched.list().size() - 1));
            equal(old, patched, "test.Added", "test.Added", first.getValue()); mutationChecks++;
            old.setter.invoke(old.instance, new ArrayList<>(old.list()));
            patched.setter.invoke(patched.instance, new ArrayList<>(patched.list()));
            equal(old, patched, "test.Added", "test.Added", first.getValue()); mutationChecks++;
            if (old.callbacks == 0 || old.callbacks != patched.callbacks) throw new AssertionError("Target callbacks not exercised");
            // Small warm-up, then one timed corpus pass per implementation.
            for (int i = 0; i < 300; i++) { old.run(names.get(i), names.get(i), bytes.get(i)); patched.run(names.get(i), names.get(i), bytes.get(i)); }
            long originalNs = timed(old, names, bytes);
            long patchedNs = timed(patched, names, bytes);
            try (JarFile candidate = new JarFile(args[1])) {
                for (String entry : new String[]{"mods/octarinecore/metaprog/Transformer.class", "mods/octarinecore/metaprog/BetterFoliageFastPath.class"}) {
                    ClassNode node = new ClassNode();
                    new ClassReader(candidate.getInputStream(candidate.getJarEntry(entry))).accept(node, 0);
                    if (entry.endsWith("BetterFoliageFastPath.class") && node.version != 52)
                        throw new AssertionError("Injected runtime helper is not Java 8");
                    if (entry.endsWith("Transformer.class")) {
                        try (JarFile baseline = new JarFile(args[0])) {
                            int originalVersion = new ClassReader(baseline.getInputStream(baseline.getJarEntry(entry))).readShort(6);
                            if (node.version != originalVersion) throw new AssertionError("Original classfile version changed");
                        }
                    }
                    for (MethodNode method : node.methods) new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
                }
            }
            String json = "{\n  \"real_classes\": " + names.size() + ",\n  \"actual_vanilla_targets\": " + targets.size()
                    + ",\n  \"target_checks\": " + targetChecks + ",\n  \"edge_checks\": " + edgeChecks + ",\n  \"mutation_checks\": " + mutationChecks
                    + ",\n  \"target_callbacks_each\": " + old.callbacks + ",\n  \"mismatches\": 0,\n  \"original_ns\": " + originalNs
                    + ",\n  \"patched_ns\": " + patchedNs + ",\n  \"speedup\": " + ((double) originalNs / patchedNs)
                    + ",\n  \"basic_verifier\": true,\n  \"jvm_verify_all\": true\n}\n";
            Files.writeString(Paths.get(args[3]), json);
            System.out.print(json);
        }
    }
}
