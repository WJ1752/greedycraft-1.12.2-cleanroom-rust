import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;
import java.util.function.Function;
import java.util.jar.JarFile;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.client.model.PerspectiveMapWrapper;
import net.minecraftforge.client.model.animation.ModelBlockAnimation;
import net.minecraftforge.common.model.IModelState;
import net.minecraftforge.common.model.TRSRTransformation;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.asm.transformers.deobf.RemapperFastPrefix;
import net.minecraftforge.registries.IdentityCachedBiMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;

public final class CleanroomTurboVerifier {
    private static int checks = 0;
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError("FAIL: " + msg);
        checks++;
    }

    private static String refMap(BiMap<String, String> map, String name) {
        if (map == null || map.isEmpty()) return name;
        if (map.containsKey(name)) return map.get(name);
        int idx = name.lastIndexOf('$');
        if (idx > -1) return refMap(map, name.substring(0, idx)) + '$' + name.substring(idx + 1);
        return name;
    }

    public static void main(String[] args) throws Exception {
        // 1. ASM BasicVerifier on all 5 patched classes in candidate.jar
        String[] targets = {
            PatchCleanroomTurbo.REMAPPER, PatchCleanroomTurbo.REGISTRY,
            PatchCleanroomTurbo.CALLBACK, PatchCleanroomTurbo.ANIMATION, PatchCleanroomTurbo.WRAPPER
        };
        try (JarFile jar = new JarFile(args[0])) {
            for (String name : targets) {
                ClassNode cn = new ClassNode();
                new ClassReader(jar.getInputStream(jar.getJarEntry(name + ".class"))).accept(cn, 0);
                for (MethodNode m : cn.methods) new Analyzer<BasicValue>(new BasicVerifier()).analyze(cn.name, m);
                checks++;
            }
        }
        // Force JVM bytecode verification (-Xverify:all) of all 5 patched classes
        Class.forName(PatchCleanroomTurbo.REMAPPER.replace('/', '.'));
        Class.forName(PatchCleanroomTurbo.REGISTRY.replace('/', '.'));
        Class.forName(PatchCleanroomTurbo.CALLBACK.replace('/', '.'));
        Class.forName(PatchCleanroomTurbo.ANIMATION.replace('/', '.'));
        Class.forName(PatchCleanroomTurbo.WRAPPER.replace('/', '.'));
        checks += 5;

        // 2. RemapperFastPrefix differential + FMLDeobfuscatingRemapper live reflection test + benchmark
        ImmutableBiMap.Builder<String, String> mb = ImmutableBiMap.builder();
        mb.put("aow", "net/minecraft/block/Block");
        mb.put("aow$a", "net/minecraft/block/Block$EnumOffsetType");
        mb.put("net/minecraft/client/Main", "net/minecraft/client/Main");
        for (int i = 0; i < 3000; i++) mb.put("c" + i, "net/minecraft/gen/Cls" + i);
        BiMap<String, String> cmap = mb.build();
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        Field fMap = FMLDeobfuscatingRemapper.class.getDeclaredField("classNameBiMap");
        fMap.setAccessible(true);
        fMap.set(remapper, cmap);
        String[] probes = {
            "aow", "aow$a", "aow$CustomInner", "aow$a$Deep", "net/minecraft/client/Main",
            "net/minecraft/client/Main$1", "net/minecraft/other/Foo", "java/lang/Object",
            "com/google/common/collect/ImmutableMap$Builder", "vazkii/botania/common/Botania$1",
            "org/objectweb/asm/ClassReader", "unmappedRoot", "unmappedRoot$Inner"
        };
        for (String p : probes) {
            check(Objects.equals(refMap(cmap, p), remapper.map(p)), "remap mismatch: " + p);
        }
        check(RemapperFastPrefix.mapFast(null, "java/lang/String").equals("java/lang/String"), "null map");
        check(RemapperFastPrefix.mapFast(cmap, null) == null, "null name");
        // Map reference change invalidates snapshot
        BiMap<String, String> cmap2 = ImmutableBiMap.of("foo/Bar", "baz/Qux");
        fMap.set(remapper, cmap2);
        check("baz/Qux".equals(remapper.map("foo/Bar")), "snapshot refresh on ref change");
        fMap.set(remapper, cmap);

        String[] benchNames = new String[2000];
        for (int i = 0; i < benchNames.length; i++) {
            benchNames[i] = (i % 10 == 0) ? "c" + (i % 3000) : "com/mod/pkg" + (i % 50) + "/Cls" + i + "$Sub";
        }
        long sink = 0;
        for (int r = 0; r < 50; r++) for (String s : benchNames) sink += refMap(cmap, s).length() + remapper.map(s).length();
        long t0 = System.nanoTime();
        for (int r = 0; r < 500; r++) for (String s : benchNames) sink += refMap(cmap, s).length();
        long slowRemap = System.nanoTime() - t0;
        long t1 = System.nanoTime();
        for (int r = 0; r < 500; r++) for (String s : benchNames) sink += remapper.map(s).length();
        long fastRemap = System.nanoTime() - t1;

        // 3. IdentityCachedBiMap differential + mutation + custom-equals + benchmark
        HashBiMap<Object, Object> raw = HashBiMap.create();
        BiMap<Object, Object> cached = IdentityCachedBiMap.wrap(HashBiMap.create());
        Object[] idKeys = new Object[2000];
        Object[] idVals = new Object[2000];
        for (int i = 0; i < 2000; i++) {
            idKeys[i] = new Object(); idVals[i] = new Object();
            raw.put(idKeys[i], idVals[i]); cached.put(idKeys[i], idVals[i]);
        }
        // Trigger snapshot build (>8 reads)
        for (int i = 0; i < 2000; i++) {
            check(cached.get(idKeys[i]) == raw.get(idKeys[i]), "fwd get " + i);
            check(cached.inverse().get(idVals[i]) == raw.inverse().get(idVals[i]), "inv get " + i);
        }
        check(cached.get(new Object()) == null, "absent identity key");
        // Mutations invalidate snapshots
        Object extraK = new Object(), extraV = new Object();
        raw.forcePut(idKeys[0], extraV); cached.forcePut(idKeys[0], extraV);
        check(cached.get(idKeys[0]) == extraV && cached.inverse().get(extraV) == idKeys[0] && cached.inverse().get(idVals[0]) == null, "forcePut sync");
        raw.remove(idKeys[1]); cached.remove(idKeys[1]);
        check(cached.get(idKeys[1]) == null && cached.inverse().get(idVals[1]) == null, "remove sync");
        raw.put(extraK, idVals[1]); cached.put(extraK, idVals[1]);
        check(cached.get(extraK) == idVals[1], "put after remove");
        // Custom-equals keys (Integer / String) must use value equality cleanly
        BiMap<Object, Object> eqMap = IdentityCachedBiMap.wrap(HashBiMap.create());
        eqMap.put(new Integer(12345), idVals[5]);
        eqMap.put(new String("minecraft:stone"), idVals[6]);
        for (int i = 0; i < 16; i++) {
            check(eqMap.get(new Integer(12345)) == idVals[5], "Integer value equals");
            check(eqMap.get(new String("minecraft:stone")) == idVals[6], "String value equals");
            check(eqMap.inverse().get(idVals[5]).equals(12345), "inverse identity -> Integer");
        }
        // Benchmark HashBiMap vs IdentityCachedBiMap
        for (int r = 0; r < 100; r++) for (int i = 2; i < 2000; i++) sink += raw.get(idKeys[i]).hashCode() + cached.get(idKeys[i]).hashCode();
        long t2 = System.nanoTime();
        for (int r = 0; r < 1500; r++) for (int i = 2; i < 2000; i++) sink += raw.inverse().get(idVals[i]).hashCode();
        long slowBi = System.nanoTime() - t2;
        long t3 = System.nanoTime();
        for (int r = 0; r < 1500; r++) for (int i = 2; i < 2000; i++) sink += cached.inverse().get(idVals[i]).hashCode();
        long fastBi = System.nanoTime() - t3;

        // 4. ModelLoader$VanillaModelWrapper static vs animated bake + WeakReference GC proof
        Class<?> wrapperCls = Class.forName(PatchCleanroomTurbo.WRAPPER.replace('/', '.'));
        Class<?> inner1Cls = Class.forName(PatchCleanroomTurbo.WRAPPER.replace('/', '.') + "$1");
        Constructor<?> ctor = wrapperCls.getDeclaredConstructor(ModelLoader.class, nf.class, bvu.class, boolean.class, ModelBlockAnimation.class);
        ctor.setAccessible(true);
        Method bakeNormal = wrapperCls.getDeclaredMethod("bakeNormal", bvu.class, IModelState.class, IModelState.class,
                List.class, cea.class, Function.class, boolean.class);
        bakeNormal.setAccessible(true);
        bvu emptyModel = new bvu((nf) null, Collections.<bvq>emptyList(), Collections.<String, String>emptyMap(),
                true, true, bwc.a, Collections.<bvz>emptyList());
        IModelState state = TRSRTransformation.identity();
        Class<?> unsafeCls = Class.forName("sun.misc.Unsafe");
        Field uf = unsafeCls.getDeclaredField("theUnsafe");
        uf.setAccessible(true);
        Object unsafe = uf.get(null);
        Method alloc = unsafeCls.getMethod("allocateInstance", Class.class);
        ModelLoader dummyLoader = (ModelLoader) alloc.invoke(unsafe, ModelLoader.class);
        final cdq dummySprite = (cdq) alloc.invoke(unsafe, cdq.class);
        Function<nf, cdq> getter = new Function<nf, cdq>() { public cdq apply(nf l) { return dummySprite; } };
        Field fDefAnim = ModelBlockAnimation.class.getDeclaredField("defaultModelBlockAnimation");
        check(java.lang.reflect.Modifier.isPublic(fDefAnim.getModifiers()), "defaultModelBlockAnimation must be public");
        ModelBlockAnimation defAnim = (ModelBlockAnimation) fDefAnim.get(null);
        Object staticWrapper = ctor.newInstance(dummyLoader, new nf("minecraft:block/stone"), emptyModel, false, defAnim);
        Object staticBaked = bakeNormal.invoke(staticWrapper, emptyModel, state, state, Collections.emptyList(), cdy.b, getter, false);
        check(staticBaked.getClass() == PerspectiveMapWrapper.class, "static model must return PerspectiveMapWrapper, got " + staticBaked.getClass());
        WeakReference<Object> ref = new WeakReference<Object>(staticWrapper);
        staticWrapper = null;
        for (int i = 0; i < 15 && ref.get() != null; i++) { System.gc(); Thread.sleep(20); }
        check(ref.get() == null, "static VanillaModelWrapper must be GC'd while PerspectiveMapWrapper stays alive");
        check(staticBaked != null, "keep staticBaked strongly reachable");

        // 4b. Animated model (non-default ModelBlockAnimation) -> enters VanillaModelWrapper$1
        ModelBlockAnimation customAnim = new ModelBlockAnimation(ImmutableMap.of(), ImmutableMap.of());
        Object animWrapper = ctor.newInstance(dummyLoader, new nf("botania:block/pump"), emptyModel, false, customAnim);
        check(enteredAnimatedWrapper(bakeNormal, animWrapper, emptyModel, state, getter, inner1Cls), "animated model must enter VanillaModelWrapper$1");

        // 4c. chancecubes namespace guard -> enters VanillaModelWrapper$1
        Object ccWrapper = ctor.newInstance(dummyLoader, new nf("chancecubes:block/chance_icosahedron"), emptyModel, false, defAnim);
        check(enteredAnimatedWrapper(bakeNormal, ccWrapper, emptyModel, state, getter, inner1Cls), "chancecubes model must enter VanillaModelWrapper$1");

        System.out.printf(Locale.ROOT,
                "PASS %d checks | Remapper speedup=%.2fx (slow=%dms fast=%dms) | IdentityBiMap speedup=%.2fx (slow=%dms fast=%dms) | VanillaModelWrapper GC=FREED | sink=%d%n",
                checks, (double) slowRemap / Math.max(1, fastRemap), slowRemap / 1_000_000, fastRemap / 1_000_000,
                (double) slowBi / Math.max(1, fastBi), slowBi / 1_000_000, fastBi / 1_000_000, sink);
    }

    private static boolean enteredAnimatedWrapper(Method bakeNormal, Object wrapper, bvu emptyModel,
            IModelState state, Function<nf, cdq> getter, Class<?> inner1Cls) throws Exception {
        try {
            Object baked = bakeNormal.invoke(wrapper, emptyModel, state, state, Collections.emptyList(), cdy.b, getter, false);
            return baked.getClass() == inner1Cls;
        } catch (java.lang.reflect.InvocationTargetException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof NoSuchMethodError && String.valueOf(cause.getMessage()).contains("bwa.getOverrides")) {
                for (StackTraceElement e : cause.getStackTrace()) {
                    if (e.getClassName().equals(inner1Cls.getName()) && e.getMethodName().equals("<init>")) return true;
                }
            }
            throw ex;
        }
    }
}
