import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.jar.JarFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/** One offline suite: installed selector, real constructor branches, direct allocation, Java 8. */
public final class VerifyBuilderPool implements Opcodes {
    private static final long MIB = 1048576L;
    private static long heap;
    private static int cpus;
    private static int starts;
    private static int regions;
    private static final List<Object> RETAINED = new ArrayList<>();

    public enum Layer { a, b, c, d }
    public static final class Empty { public Empty() { } }
    public static final class Worker implements Runnable {
        public Worker(Object dispatcher) { }
        public Worker(Object dispatcher, Object region) { }
        public void run() { }
    }
    public static final class RegionLite { public RegionLite() { regions++; } }
    public static final class RuntimeValues {
        public static long maxMemory() { return heap; }
        public static int availableProcessors() { return cpus; }
    }
    public static final class MathValues {
        public static int a(int value, int min, int max) {
            return value < min ? min : Math.min(value, max);
        }
    }
    public static final class Loader extends ClassLoader {
        Loader() { super(VerifyBuilderPool.class.getClassLoader()); }
        Class<?> define(byte[] bytes) { return defineClass(null, bytes, 0, bytes.length); }
    }
    private static final ThreadFactory THREADS = new ThreadFactory() {
        public Thread newThread(Runnable ignored) {
            return new Thread() { @Override public void start() { starts++; } };
        }
    };

    public static void main(String[] args) throws Exception {
        Path here = Paths.get(args[0]);
        ClassNode mixin = read(Files.readAllBytes(Paths.get(args[1])));
        require(mixin.version == V1_8, "Patched mixin must be V52");
        require(method(mixin, "optiRefine$limitAutomaticBuilderBudget", "(I)I") != null,
                "Earlier budget handler missing");
        MethodNode added = method(mixin, PatchBuilderPool.HANDLER, "(I)I");
        require(added != null, "Pool handler missing");
        AnnotationNode annotation = added.visibleAnnotations.get(0);
        require(value(annotation, "require").equals(1) && value(annotation, "allow").equals(1)
                && value(annotation, "index").equals(2)
                && value(annotation, "remap").equals(Boolean.FALSE), "Injector constraints");
        AnnotationNode at = (AnnotationNode) value(annotation, "at");
        require(value(at, "ordinal").equals(1) && value(at, "target").equals(PatchBuilderPool.CLAMP)
                && value(at, "remap").equals(Boolean.FALSE), "Wrong automatic pool anchor");
        if (args.length > 2 && args[2].equals("java8")) {
            pauseResume(mixin);
            System.out.println("PASS: real Java 8 -Xverify:all, patched V52 mixin; budget/pool handlers; pause/resume 6 builders");
            return;
        }
        selectorCheck(here, at);
        ClassNode dispatcher = read(Files.readAllBytes(here.resolve("evidence/minecraft/ChunkRenderDispatcher-cleanroom.class")));
        int cases = 0;
        for (int cap : new int[]{10, 8, 6}) {
            Class<?> type = dispatcherFixture(dispatcher, mixin, cap);
            for (long memory : new long[]{128 * MIB, 512 * MIB, 4352 * MIB, 4608 * MIB}) {
                for (int processors : new int[]{1, 2, 4, 16}) {
                    for (int explicit : new int[]{-1, 1, 6, 17}) {
                        heap = memory; cpus = processors; starts = 0; regions = 0;
                        Object instance = type.getConstructor(int.class).newInstance(explicit);
                        int budget = Math.max(1, Math.min((int)(memory * 0.3D) / (int)(10 * MIB), 10));
                        int workers = Math.max(1, MathValues.a(processors, 1, budget / 5));
                        int expected = explicit < 0 ? MathValues.a(workers * 10, 1, Math.min(budget, cap)) : explicit;
                        int count = ((Integer) field(type, "c").get(instance)).intValue();
                        BlockingQueue<?> queue = (BlockingQueue<?>) field(type, "g").get(instance);
                        require(count == expected && queue.size() == expected && regions == expected + 1,
                                "Constructor allocation/count mismatch");
                        require(starts == (workers > 1 ? workers : 0), "Background threads changed");
                        cases++;
                    }
                }
            }
        }
        System.out.println("PASS: " + cases + " real Cleanroom constructor cases; cap10/8/6, 1/2/4/16 CPUs, low/high heaps, explicit counts untouched");
        allocations(here);
        pauseResume(mixin);
        System.out.println("PASS: unchanged pause/resume lifecycle returns exactly 6 builder identities");
        System.out.println("PASS: offline only; no Minecraft, GL context, launches, forced cleaners, or System.gc");
    }

    private static void selectorCheck(Path here, AnnotationNode at) throws Exception {
        // Supply a logger-only service, with no Minecraft/LaunchWrapper bootstrap.
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        Field unsafeField = unsafeType.getDeclaredField("theUnsafe"); unsafeField.setAccessible(true);
        Object unsafe = unsafeField.get(null);
        Class<?> serviceType = Class.forName("org.spongepowered.asm.service.MixinService");
        Object service = unsafeType.getMethod("allocateInstance", Class.class).invoke(unsafe, serviceType);
        Class<?> serviceInterface = Class.forName("org.spongepowered.asm.service.IMixinService");
        Object logger = Class.forName("org.spongepowered.asm.logging.LoggerAdapterDefault")
                .getConstructor(String.class).newInstance("offline-builder-test");
        Object serviceProxy = Proxy.newProxyInstance(serviceInterface.getClassLoader(), new Class<?>[]{serviceInterface},
                (p, m, a) -> m.getName().equals("getLogger") ? logger : defaultValue(m.getReturnType()));
        field(serviceType, "service").set(service, serviceProxy);
        field(serviceType, "instance").set(null, service);
        // CleanMix 0.9.0 resolves compatibility through IMixinInfo at runtime.
        Class<?> configInterface = Class.forName("org.spongepowered.asm.mixin.extensibility.IMixinConfig");
        Object config = Proxy.newProxyInstance(configInterface.getClassLoader(), new Class<?>[]{configInterface},
                (p, m, a) -> defaultValue(m.getReturnType()));
        Class<?> infoInterface = Class.forName("org.spongepowered.asm.mixin.extensibility.IMixinInfo");
        Object info = Proxy.newProxyInstance(infoInterface.getClassLoader(), new Class<?>[]{infoInterface},
                (p, m, a) -> m.getName().equals("getConfig") ? config
                        : m.getName().equals("getClassName") ? PatchBuilderPool.MIXIN.replace('/', '.')
                        : defaultValue(m.getReturnType()));
        Class<?> mixinInterface = Class.forName("org.spongepowered.asm.mixin.refmap.IMixinContext");
        Object mixin = Proxy.newProxyInstance(mixinInterface.getClassLoader(), new Class<?>[]{mixinInterface},
                (p, m, a) -> m.getName().equals("getMixin") ? info
                        : m.getName().equals("getClassRef") || m.getName().equals("getClassName")
                        ? PatchBuilderPool.MIXIN : defaultValue(m.getReturnType()));
        Class<?> contextInterface = Class.forName("org.spongepowered.asm.mixin.injection.IInjectionPointContext");
        Object context = Proxy.newProxyInstance(contextInterface.getClassLoader(), new Class<?>[]{contextInterface},
                (p, m, a) -> m.getName().equals("getMixin") ? mixin
                        : m.getName().equals("remap") ? a[0]
                        : m.getName().equals("getElementDescription") || m.getName().equals("getSelectorCoordinate")
                        ? "offline-builder-test" : defaultValue(m.getReturnType()));
        Class<?> dataType = Class.forName("org.spongepowered.asm.mixin.injection.struct.InjectionPointData");
        Constructor<?> dataConstructor = dataType.getConstructor(contextInterface, String.class, List.class,
                String.class, String.class, int.class, int.class, String.class, int.class);
        Object data = dataConstructor.newInstance(context, "INVOKE", Collections.emptyList(),
                value(at, "target"), "", 1, -1, "", 0);
        Class<?> beforeType = Class.forName("org.spongepowered.asm.mixin.injection.points.BeforeInvoke");
        Object selector = beforeType.getConstructor(dataType).newInstance(data);
        Method find = beforeType.getMethod("find", String.class, InsnList.class, java.util.Collection.class);
        for (String variant : new String[]{"cleanroom", "optifine"}) {
            ClassNode target = read(Files.readAllBytes(here.resolve("evidence/minecraft/ChunkRenderDispatcher-" + variant + ".class")));
            ClassNode mapped = new ClassNode();
            target.accept(new ClassRemapper(mapped, new Remapper() {
                @Override public String map(String name) {
                    return name.equals("rk") ? "net/minecraft/util/math/MathHelper" : name;
                }
                @Override public String mapMethodName(String owner, String name, String desc) {
                    return owner.equals("rk") && name.equals("a") && desc.equals("(III)I")
                            ? "func_76125_a" : name;
                }
            }));
            MethodNode ctor = method(mapped, "<init>", "(I)V");
            List<AbstractInsnNode> matches = new ArrayList<>();
            require(Boolean.TRUE.equals(find.invoke(selector, ctor.desc, ctor.instructions, matches))
                    && matches.size() == 1, "Installed CleanMix selector did not find one pool clamp");
            int clamped = 0;
            for (AbstractInsnNode insn : ctor.instructions) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (call.name.equals("func_76125_a") && call.desc.equals("(III)I")) {
                        require((clamped++ == 1) == (insn == matches.get(0)), "Wrong clamp selected");
                    }
                }
            }
            require(clamped == 2, "Unexpected clamp count");
            System.out.println("PASS: installed CleanMix 0.9.0 BeforeInvoke selects only automatic pool clamp in " + variant);
        }
    }

    private static Class<?> dispatcherFixture(ClassNode original, ClassNode mixin, int cap) throws Exception {
        String name = "offline/Dispatcher" + cap;
        ClassNode type = remap(original, name, "VerifyBuilderPool$RegionLite", "VerifyBuilderPool$Empty");
        List<MethodNode> retained = new ArrayList<>();
        for (MethodNode method : type.methods) if (method.name.equals("<init>")) retained.add(method);
        type.methods = retained;
        type.fields.removeIf(f -> f.name.equals("a")); // Unused logger; no logging bootstrap.
        // Only the offline fixture substitutes its thread factory after definition.
        for (FieldNode field : type.fields) if (field.name.equals("b")) field.access &= ~ACC_FINAL;
        MethodNode ctor = method(type, "<init>", "(I)V");
        int maxOrdinal = 0, clampOrdinal = 0;
        for (AbstractInsnNode insn : ctor.instructions.toArray()) {
            if (!(insn instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            if (call.owner.equals("java/lang/Runtime") && !call.name.equals("getRuntime")) {
                ctor.instructions.insertBefore(call, new InsnNode(POP));
                call.owner = "VerifyBuilderPool$RuntimeValues";
                call.setOpcode(INVOKESTATIC);
            } else if (call.owner.equals("java/lang/Math") && call.name.equals("max") && maxOrdinal++ == 0) {
                injectTopArgument(ctor, call, name, "optiRefine$limitAutomaticBuilderBudget");
            } else if (call.owner.equals("VerifyBuilderPool$MathValues") && call.desc.equals("(III)I")) {
                if (clampOrdinal++ == 1 && cap != 10) injectTopArgument(ctor, call, name, PatchBuilderPool.HANDLER);
            } else if (call.owner.equals("VerifyBuilderPool$Worker") && call.name.equals("<init>")) {
                call.desc = call.desc.startsWith("(L" + name + ";L")
                        ? "(Ljava/lang/Object;Ljava/lang/Object;)V" : "(Ljava/lang/Object;)V";
            }
        }
        require(maxOrdinal == 2 && clampOrdinal == 2, "Unexpected real constructor anchors");
        type.methods.add(copyMethod(method(mixin, "optiRefine$limitAutomaticBuilderBudget", "(I)I")));
        if (cap != 10) {
            MethodNode handler = copyMethod(method(mixin, PatchBuilderPool.HANDLER, "(I)I"));
            for (AbstractInsnNode insn : handler.instructions) {
                if (insn instanceof IntInsnNode) ((IntInsnNode) insn).operand = cap;
            }
            type.methods.add(handler);
        }
        Class<?> loaded = new Loader().define(emit(type));
        field(loaded, "b").set(null, THREADS);
        return loaded;
    }

    private static void injectTopArgument(MethodNode method, AbstractInsnNode call, String owner, String handler) {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(ALOAD, 0)); code.add(new InsnNode(SWAP));
        code.add(new MethodInsnNode(INVOKESPECIAL, owner, handler, "(I)I", false));
        method.instructions.insertBefore(call, code);
    }

    private static void allocations(Path here) throws Exception {
        ClassNode originalBuffer = read(Files.readAllBytes(here.resolve("evidence/minecraft/BufferBuilder-cleanroom.class")));
        ClassNode originalRegion = read(Files.readAllBytes(here.resolve("evidence/minecraft/RegionRenderCacheBuilder-cleanroom.class")));
        ClassNode originalGl = read(Files.readAllBytes(here.resolve("evidence/minecraft/GLAllocation-cleanroom.class")));
        String bufferName = "offline/ActualBuffer", regionName = "offline/ActualRegion", glName = "offline/ActualGL";
        Loader loader = new Loader();
        ClassNode gl = allocationRemap(originalGl, bufferName, regionName, glName);
        gl.methods.removeIf(m -> !m.name.equals("c") || !m.desc.equals("(I)Ljava/nio/ByteBuffer;"));
        loader.define(emit(gl));
        ClassNode buffer = allocationRemap(originalBuffer, bufferName, regionName, glName);
        buffer.methods.removeIf(m -> !m.name.equals("<init>"));
        buffer.fields.removeIf(f -> f.name.equals("a"));
        Class<?> bufferType = loader.define(emit(buffer));
        ClassNode region = allocationRemap(originalRegion, bufferName, regionName, glName);
        region.methods.removeIf(m -> !m.name.equals("<init>"));
        Class<?> regionType = loader.define(emit(region));
        BufferPoolMXBean direct = null;
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if (pool.getName().equals("direct")) direct = pool;
        }
        require(direct != null, "No direct buffer MXBean");
        for (int cap : new int[]{10, 8, 6}) {
            long beforeBytes = direct.getMemoryUsed(), beforeCapacity = direct.getTotalCapacity(), beforeCount = direct.getCount();
            for (int i = 0; i < cap + 1; i++) {
                Object actual = regionType.getConstructor().newInstance(); RETAINED.add(actual);
                Object[] buffers = (Object[]) field(regionType, "a").get(actual);
                long[] sizes = {8 * MIB, MIB / 2, MIB / 2, MIB};
                for (int layer = 0; layer < buffers.length; layer++) {
                    ByteBuffer bytes = (ByteBuffer) field(bufferType, "b").get(buffers[layer]);
                    require(bytes.isDirect() && bytes.capacity() == sizes[layer], "Real layer allocation mismatch");
                }
            }
            long bytes = direct.getMemoryUsed() - beforeBytes;
            long capacity = direct.getTotalCapacity() - beforeCapacity;
            long count = direct.getCount() - beforeCount;
            require(bytes == (cap + 1) * 10 * MIB && capacity == bytes && count == (cap + 1) * 4,
                    "MXBean direct allocation mismatch");
            System.out.println("MEASURED_OFFLINE cap=" + cap + " regions=" + (cap + 1)
                    + " direct_buffers=" + count + " direct_capacity_bytes=" + capacity + " direct_memory_used_bytes=" + bytes);
        }
    }

    private static ClassNode allocationRemap(ClassNode original, final String buffer, final String region, final String gl) {
        ClassNode node = new ClassNode();
        original.accept(new ClassRemapper(node, new Remapper() {
            @Override public String map(String name) {
                if (name.equals("buk")) return buffer;
                if (name.equals("bum")) return region;
                if (name.equals("bia")) return gl;
                if (name.equals("amm")) return "VerifyBuilderPool$Layer";
                if (name.equals("cea") || name.equals("ceb")) return "VerifyBuilderPool$Empty";
                return name;
            }
        }));
        return node;
    }

    private static ClassNode remap(ClassNode original, final String dispatcher, final String region, final String buffer) {
        ClassNode node = new ClassNode();
        original.accept(new ClassRemapper(node, new Remapper() {
            @Override public String map(String name) {
                if (name.equals("bxm")) return dispatcher;
                if (name.equals("bxn")) return "VerifyBuilderPool$Worker";
                if (name.equals("bum")) return region;
                if (name.equals("buk")) return buffer;
                if (name.equals("bul") || name.equals("bvg")) return "VerifyBuilderPool$Empty";
                if (name.equals("rk")) return "VerifyBuilderPool$MathValues";
                return name;
            }
        }));
        return node;
    }

    private static void pauseResume(ClassNode mixin) throws Exception {
        Loader loader = new Loader();
        ClassWriter region = new ClassWriter(0);
        region.visit(V1_8, ACC_PUBLIC, "net/minecraft/client/renderer/RegionRenderCacheBuilder", null, "java/lang/Object", null);
        MethodNode ctor = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(ALOAD, 0));
        ctor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        ctor.instructions.add(new InsnNode(RETURN)); ctor.maxStack = 1; ctor.maxLocals = 1; ctor.accept(region);
        region.visitEnd(); Class<?> regionType = loader.define(region.toByteArray());
        ClassWriter ci = new ClassWriter(0);
        ci.visit(V1_8, ACC_PUBLIC, "org/spongepowered/asm/mixin/injection/callback/CallbackInfo", null, "java/lang/Object", null);
        ci.visitEnd(); Class<?> callbackType = loader.define(ci.toByteArray());
        Class<?> base = loader.define(emit(mixin));
        ClassNode child = new ClassNode(); child.version = V1_8; child.access = ACC_PUBLIC;
        child.name = "offline/DispatcherMixinChild"; child.superName = mixin.name;
        MethodNode init = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
        init.instructions.add(new VarInsnNode(ALOAD, 0));
        init.instructions.add(new MethodInsnNode(INVOKESPECIAL, mixin.name, "<init>", "()V", false));
        init.instructions.add(new InsnNode(RETURN)); child.methods.add(init);
        MethodNode drain = new MethodNode(ACC_PUBLIC, "func_178516_a", "(J)Z", null, null);
        drain.instructions.add(new InsnNode(ICONST_0)); drain.instructions.add(new InsnNode(IRETURN)); child.methods.add(drain);
        Class<?> concrete = loader.define(emit(child)); Object object = concrete.getConstructor().newInstance();
        Method initialize = base.getDeclaredMethod("optiRefine$initializePausedBuilderQueue", callbackType);
        initialize.setAccessible(true); initialize.invoke(object, new Object[]{null});
        Method budget = base.getDeclaredMethod("optiRefine$limitAutomaticBuilderBudget", int.class); budget.setAccessible(true);
        Method pool = base.getDeclaredMethod(PatchBuilderPool.HANDLER, int.class); pool.setAccessible(true);
        require(budget.invoke(object, 100).equals(10) && pool.invoke(object, 10).equals(6)
                && pool.invoke(object, 1).equals(1), "Loaded handlers give wrong limits");
        ArrayBlockingQueue<Object> queue = new ArrayBlockingQueue<>(6); List<Object> identities = new ArrayList<>();
        for (int i = 0; i < 6; i++) { Object builder = regionType.getConstructor().newInstance(); queue.add(builder); identities.add(builder); }
        field(base, "field_188249_c").setInt(object, 6); field(base, "field_178520_e").set(object, queue);
        base.getMethod("pauseChunkUpdates").invoke(object);
        require(queue.isEmpty() && ((List<?>) field(base, "listPausedBuilders").get(object)).equals(identities), "Pause lost builders");
        base.getMethod("resumeChunkUpdates").invoke(object);
        require(new ArrayList<>(queue).equals(identities)
                && ((List<?>) field(base, "listPausedBuilders").get(object)).isEmpty(), "Resume lost builders");
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        return null;
    }
    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name); field.setAccessible(true); return field;
    }
    private static ClassNode read(byte[] bytes) {
        ClassNode type = new ClassNode(); new ClassReader(bytes).accept(type, 0); return type;
    }
    private static MethodNode method(ClassNode type, String name, String desc) {
        for (MethodNode method : type.methods) if (method.name.equals(name) && method.desc.equals(desc)) return method;
        return null;
    }
    private static MethodNode copyMethod(MethodNode source) {
        MethodNode copy = new MethodNode(source.access, source.name, source.desc, source.signature, null); source.accept(copy); return copy;
    }
    private static byte[] emit(ClassNode type) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS); type.accept(writer); return writer.toByteArray();
    }
    private static Object value(AnnotationNode annotation, String key) {
        for (int i = 0; i < annotation.values.size(); i += 2) if (annotation.values.get(i).equals(key)) return annotation.values.get(i + 1);
        throw new IllegalArgumentException("Missing annotation value " + key);
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
