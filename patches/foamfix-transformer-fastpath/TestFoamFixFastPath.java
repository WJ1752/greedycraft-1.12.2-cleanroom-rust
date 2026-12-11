import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;

public final class TestFoamFixFastPath implements Opcodes {
    static final Path ROOT = Path.of("patches/foamfix-transformer-fastpath");
    static class Runner implements AutoCloseable {
        final URLClassLoader loader;
        final Object transformer;
        final Method transform;
        Runner(Path jar) throws Exception {
            List<URL> urls = new ArrayList<>();
            urls.add(ROOT.resolve("build/test-classes").toUri().toURL());
            urls.add(jar.toUri().toURL());
            try (var files = Files.walk(Path.of("instance/libraries"))) {
                for (Path path : files.filter(p -> p.toString().endsWith(".jar")).sorted().toList())
                    if (!path.toString().contains("foundation")) urls.add(path.toUri().toURL());
            }
            loader = new URLClassLoader(urls.toArray(new URL[0]), ClassLoader.getPlatformClassLoader());
            Class<?> shared = loader.loadClass("pl.asie.foamfix.shared.FoamFixShared");
            Object config = shared.getField("config").get(null);
            Map<String, String> cfg = new HashMap<>();
            for (String line : Files.readAllLines(Path.of("instance/game/config/foamfix.cfg"))) {
                String s = line.trim(); int equal = s.indexOf('=');
                if (equal > 2 && (s.startsWith("B:") || s.startsWith("I:")))
                    cfg.put(s.substring(2, equal), s.substring(equal + 1));
            }
            String[][] mapping = {
                {"geSmallPropertyStorage","smallPropertyStorage"},
                {"gePatchChunkSerialization","patchChunkSerialization"},
                {"twImmediateLightingUpdates","immediateLightingUpdates"},
                {"clDynamicItemModels","dynamicItemModels"},
                {"geBlockPosPatch","optimizedBlockPos"},
                {"geFasterEntityLookup","fasterEntityLookup"},
                {"clSmallModelConditions","smallModelConditions"},
                {"neMicroOptimizations","microOptimizations"},
                {"geFasterAirLookup","fasterAirItemLookup"},
                {"geFasterPropertyComparisons","fasterPropertyComparisons"},
                {"geFasterEntityDataManager","fasterEntityDataManager"},
                {"geFasterHopper","fasterHopper"},
                {"geFixWorldEntityCleanup","fixWorldEntityCleanup"},
                {"txEnable","enable"},
                {"gbPatchBeds","patchBeds"},
                {"gbPatchFluids","patchFluids"},
                {"gbPatchBopGrass","patchBopGrass"},
                {"gbPatchFarmland","patchFarmland"},
                {"clJeiCreativeSearch","jeiCreativeSearch"},
                {"clWipeModelCache","wipeModelCache"},
                {"clClearCachesOnUnload","clearCachesOnWorldUnload"},
                {"clModelLoaderCleanup","modelLoaderCleanup"}
            };
            for (String[] pair : mapping) {
                if (!cfg.containsKey(pair[1])) throw new AssertionError("Missing config " + pair[1]);
                config.getClass().getField(pair[0]).setBoolean(config, Boolean.parseBoolean(cfg.get(pair[1])));
            }
            // clCheapMinimumLighter is absent from the pack configuration, default false.
            config.getClass().getField("geMobSpawnerCheckSpeed").setInt(config, Integer.parseInt(cfg.get("mobSpawnerCheckSpeed")));
            config.getClass().getField("gbCustomRules").set(config, new String[0]);
            shared.getField("neDeflaterCompression").setInt(null, Integer.parseInt(cfg.get("packetCompressionLevel")));
            shared.getField("isCoremod").setBoolean(null, !Boolean.parseBoolean(cfg.get("forceDisable")));
            Class<?> type = loader.loadClass("pl.asie.foamfix.coremod.FoamFixTransformer");
            type.getMethod("init").invoke(null);
            transformer = type.getConstructor().newInstance();
            transform = type.getMethod("transform", String.class, String.class, byte[].class);
        }
        byte[] run(String name, byte[] bytes) throws Exception {
            return (byte[]) transform.invoke(transformer, name, name, bytes);
        }
        public void close() throws IOException { loader.close(); }
    }
    static byte[] canonical(byte[] data) {
        ClassWriter out = new ClassWriter(0); new ClassReader(data).accept(out, 0);
        return out.toByteArray();
    }
    static byte[] sample(String name, String parent, String owner) {
        ClassWriter out = new ClassWriter(0);
        out.visit(V1_8, ACC_PUBLIC, name, null, parent, null);
        if (owner != null) {
            MethodVisitor m = out.visitMethod(ACC_PUBLIC | ACC_STATIC, "x", "(L" + owner + ";)I", null, null);
            m.visitCode(); m.visitVarInsn(ALOAD, 0); m.visitFieldInsn(GETFIELD, owner, "x", "I");
            m.visitInsn(IRETURN); m.visitMaxs(1, 1); m.visitEnd();
        }
        out.visitEnd(); return out.toByteArray();
    }
    static void same(Runner a, Runner b, byte[] data) throws Exception {
        String name = new ClassReader(data).getClassName().replace('/', '.');
        if (!Arrays.equals(canonical(a.run(name, data)), canonical(b.run(name, data))))
            throw new AssertionError("Mismatch " + name);
    }
    static void unknowns(Runner patched) throws Exception {
        Class<?> type = patched.loader.loadClass("pl.asie.foamfix.coremod.FoamFixTransformer");
        Field p = type.getDeclaredField("patchy"); p.setAccessible(true); Object patchy = p.get(null);
        Class<?> function = patched.loader.loadClass("pl.asie.patchy.TransformerFunction");
        int[] calls = {0};
        Object unknown = java.lang.reflect.Proxy.newProxyInstance(patched.loader, new Class<?>[]{function},
                (proxy, method, args) -> { if (method.getName().equals("apply")) { calls[0]++; return args[0]; }
                    return null; });
        byte[] plain = sample("example/Plain", "java/lang/Object", null);
        for (Class<?> kind : new Class<?>[]{byte[].class, patched.loader.loadClass("org.objectweb.asm.tree.ClassNode"),
                patched.loader.loadClass("org.objectweb.asm.ClassVisitor")}) {
            Object handler = patchy.getClass().getMethod("getHandler", Class.class).invoke(patchy, kind);
            patched.loader.loadClass("pl.asie.patchy.TransformerHandler").getMethod("add", function, String[].class)
                    .invoke(handler, unknown, new String[0]);
            int before = calls[0]; patched.run("example.Plain", plain);
            if (calls[0] <= before) throw new AssertionError("Unknown global skipped: " + kind);
        }
    }
    public static void main(String[] args) throws Exception {
        List<byte[]> corpus = new ArrayList<>();
        List<Path> jars = new ArrayList<>();
        jars.add(Path.of("instance/versions/1.12.2/1.12.2.jar"));
        try (var files = Files.list(Path.of("instance/game/mods"))) {
            jars.addAll(files.filter(p -> p.toString().endsWith(".jar")).sorted().toList());
        }
        int vanilla = 0, modJars = 0;
        for (Path path : jars) {
            int before = corpus.size();
            try (JarFile jar = new JarFile(path.toFile())) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements() && corpus.size() < 8500) {
                    JarEntry e = entries.nextElement();
                    if (!e.getName().endsWith(".class")) continue;
                    byte[] data = jar.getInputStream(e).readAllBytes();
                    if (new ClassReader(data).readUnsignedShort(6) <= 52) corpus.add(data);
                }
            }
            if (path.equals(jars.get(0))) vanilla = corpus.size();
            else if (corpus.size() > before) modJars++;
            if (corpus.size() >= 8500) break;
        }
        if (corpus.size() < 8000) throw new AssertionError("Insufficient corpus");
        try (Runner original = new Runner(Path.of(args[0])); Runner patched = new Runner(Path.of(args[1]))) {
            for (String name : new String[]{"example/Mutable", "example/可变"}) {
                same(original, patched, sample(name, "net/minecraft/util/math/BlockPos$MutableBlockPos", null));
                same(original, patched, sample(name + "User", "java/lang/Object", name));
            }
            for (int i = 0; i < 256; i++) same(original, patched, corpus.get(i));
            long oldNanos = 0, newNanos = 0; int skips = 0, semanticChecks = 0;
            for (byte[] data : corpus) {
                String name = new ClassReader(data).getClassName().replace('/', '.');
                long start = System.nanoTime(); byte[] old = original.run(name, data); oldNanos += System.nanoTime() - start;
                start = System.nanoTime(); byte[] now = patched.run(name, data); newNanos += System.nanoTime() - start;
                if (now == data) { skips++;
                    if (!Arrays.equals(canonical(old), canonical(data))) throw new AssertionError("Unsafe skip: " + name);
                    semanticChecks++;
                } else if (!Arrays.equals(canonical(old), canonical(now))) throw new AssertionError("Mismatch: " + name);
            }
            unknowns(patched);
            System.out.printf(Locale.ROOT, "classes=%d vanilla=%d modJars=%d skipped=%d skipPct=%.3f mismatches=0 semanticSkipChecks=%d originalMs=%.3f patchedMs=%.3f speedup=%.3fx unknownGlobals=3 inheritedOwnerChecks=4%n",
                corpus.size(), vanilla, modJars, skips, 100.0*skips/corpus.size(), semanticChecks,
                oldNanos/1e6, newNanos/1e6, (double)oldNanos/newNanos);
        }
        try (JarFile original = new JarFile(args[0]); JarFile patched = new JarFile(args[1])) {
            Set<String> changed = Set.of("pl/asie/patchy/Patchy.class",
                "pl/asie/foamfix/coremod/FoamFixTransformer.class",
                "pl/asie/foamfix/coremod/patches/BlockPosPatch$BlockPosClassVisitor.class");
            int preserved = 0;
            for (JarEntry e : Collections.list(original.entries())) {
                JarEntry now = patched.getJarEntry(e.getName());
                if (now == null) throw new AssertionError("Lost entry " + e.getName());
                if (!changed.contains(e.getName())) {
                    if (!Arrays.equals(original.getInputStream(e).readAllBytes(), patched.getInputStream(now).readAllBytes()))
                        throw new AssertionError("Unexpected changed entry " + e.getName());
                    preserved++;
                }
            }
            System.out.println("unchangedOriginalEntries=" + preserved + " modifiedEntries=3 injectedClassMajor="
                    + new ClassReader(patched.getInputStream(patched.getJarEntry("pl/asie/patchy/FoamFixFastPath.class"))).readUnsignedShort(6));
        }
    }
}
