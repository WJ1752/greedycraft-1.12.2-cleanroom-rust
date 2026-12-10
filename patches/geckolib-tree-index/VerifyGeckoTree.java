import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.layout.PatternLayout;
import software.bernie.geckolib3.geo.raw.pojo.*;
import software.bernie.geckolib3.geo.raw.tree.RawBoneGroup;

public final class VerifyGeckoTree {
    static final String TREE = "software.bernie.geckolib3.geo.raw.tree.RawGeometryTree";
    static final String HELPER = "software.bernie.geckolib3.geo.raw.tree.HierarchyIndex";
    static final ResourceLocation LOCATION = new ResourceLocation("wave3:differential.geo.json");
    static final List<String> LOGS = new ArrayList<>();
    static int comparisons, mismatches, exceptions, fastCases, fallbackCases;
    static long realOriginalNanos, realPatchedNanos;
    static Method original, patched, fast;
    static volatile Object sink;
    static final class IsolatedTree extends URLClassLoader {
        IsolatedTree(URL[] urls) { super(urls, VerifyGeckoTree.class.getClassLoader()); }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals(TREE) || name.equals(HELPER)) {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> type = findLoadedClass(name);
                    if (type == null) type = findClass(name);
                    if (resolve) resolveClass(type);
                    return type;
                }
            }
            return super.loadClass(name, resolve);
        }
    }
    static final class Capture extends AbstractAppender {
        Capture() { super("differential", null, PatternLayout.createDefaultLayout(), false, Property.EMPTY_ARRAY); }
        @Override public void append(LogEvent event) {
            LOGS.add(event.getLevel() + ":" + event.getMessage().getFormattedMessage());
        }
    }
    static Object invoke(Method method, RawGeoModel model) throws Exception {
        try { return method.invoke(null, model, LOCATION); }
        catch (InvocationTargetException error) { return error.getCause(); }
    }
    static String snapshot(Object tree, RawGeoModel model) throws Exception {
        if (tree instanceof Throwable error) return "EXCEPTION:" + error.getClass().getName() + ":" + error.getMessage();
        Object properties = tree.getClass().getField("properties").get(tree);
        if (properties != model.getMinecraftGeometry()[0].getProperties()) throw new AssertionError("Properties identity");
        IdentityHashMap<Bone, Integer> positions = new IdentityHashMap<>();
        Bone[] bones = model.getMinecraftGeometry()[0].getBones();
        for (int i = 0; i < bones.length; i++) positions.put(bones[i], i);
        StringBuilder output = new StringBuilder();
        @SuppressWarnings("unchecked")
        Map<String, RawBoneGroup> roots = (Map<String, RawBoneGroup>) tree.getClass().getField("topLevelBones").get(tree);
        append(output, roots, positions);
        // Public lookup and traversal also remain usable for callers; compare their winners.
        HashMap<String, RawBoneGroup> flattened = new HashMap<>();
        Method traverse = tree.getClass().getMethod("traverse", HashMap.class, RawBoneGroup.class);
        for (RawBoneGroup root : roots.values()) {
            flattened.put(root.selfBone.getName(), root);
            traverse.invoke(null, flattened, root);
        }
        output.append("LOOKUPS");
        Method lookup = tree.getClass().getMethod("getGroupFromHierarchy", tree.getClass(), String.class);
        // A sample is enough here; all public method bytecodes are independently preserved.
        int remaining = 5;
        for (Map.Entry<String, RawBoneGroup> entry : flattened.entrySet()) {
            if (remaining-- == 0) break;
            RawBoneGroup group = (RawBoneGroup) lookup.invoke(null, tree, entry.getKey());
            output.append(positions.get(group.selfBone)).append(';');
        }
        return output.toString();
    }
    static void append(StringBuilder output, Map<String, RawBoneGroup> groups, IdentityHashMap<Bone, Integer> positions) {
        output.append('{');
        for (Map.Entry<String, RawBoneGroup> entry : groups.entrySet()) {
            String key = entry.getKey();
            output.append(key == null ? "NULL" : key.length() + ":" + key).append('=').append(positions.get(entry.getValue().selfBone));
            append(output, entry.getValue().children, positions);
        }
        output.append('}');
    }
    static void compare(String label, RawGeoModel model, boolean real) throws Exception {
        LOGS.clear();
        long start = System.nanoTime();
        Object left = invoke(original, model);
        long elapsedLeft = System.nanoTime() - start;
        List<String> logsLeft = new ArrayList<>(LOGS);
        LOGS.clear();
        start = System.nanoTime();
        Object right = invoke(patched, model);
        long elapsedRight = System.nanoTime() - start;
        List<String> logsRight = new ArrayList<>(LOGS);
        comparisons++;
        if (left instanceof Throwable) exceptions++;
        if (fast.invoke(null, model) == null) fallbackCases++; else fastCases++;
        if (!snapshot(left, model).equals(snapshot(right, model)) || !logsLeft.equals(logsRight)) {
            mismatches++;
            throw new AssertionError("Mismatch: " + label + " original=" + snapshot(left, model) + " patched=" + snapshot(right, model)
                    + " originalLogs=" + logsLeft + " patchedLogs=" + logsRight);
        }
        if (real) { realOriginalNanos += elapsedLeft; realPatchedNanos += elapsedRight; }
    }
    static Bone bone(String name, String parent, int value) {
        Bone bone = new Bone();
        bone.setName(name); bone.setParent(parent);
        bone.setPivot(new double[] { value, value * 2, -value });
        bone.setMirror((value & 1) == 0);
        bone.setInflate((double) value / 10);
        return bone;
    }
    static RawGeoModel model(Bone... bones) {
        MinecraftGeometry geometry = new MinecraftGeometry();
        geometry.setBones(bones);
        ModelProperties properties = new ModelProperties();
        properties.setIdentifier("geometry.differential");
        properties.setTextureWidth(64.0);
        geometry.setProperties(properties);
        RawGeoModel model = new RawGeoModel();
        model.setMinecraftGeometry(new MinecraftGeometry[] { geometry });
        return model;
    }
    static RawGeoModel shape(String kind) {
        Bone[] bones = new Bone[500];
        for (int i = 0; i < bones.length; i++) bones[i] = bone("bone" + i, i == 0 ? null : "bone" + (kind.equals("wide") ? 0 : i - 1), i);
        if (kind.equals("out_of_order")) Collections.shuffle(Arrays.asList(bones), new Random(317));
        return model(bones);
    }
    static void synthetics() throws Exception {
        for (String shape : new String[] { "deep", "wide", "out_of_order" }) compare("500_" + shape, shape(shape), false);
        compare("duplicates_roots", model(bone("same", null, 1), bone("same", null, 2), bone("child", "same", 3)), false);
        compare("duplicates_subtrees", model(bone("a", null, 0), bone("b", null, 1), bone("same", "a", 2), bone("same", "b", 3), bone("child", "same", 4)), false);
        compare("missing_parent", model(bone("root", null, 0), bone("child", "missing", 1)), false);
        compare("cycle", model(bone("a", "b", 0), bone("b", "a", 1)), false);
        compare("self_parent", model(bone("a", "a", 0)), false);
        compare("empty", model(), false);
        compare("null_bone", model((Bone) null), false);
        compare("null_bones", model((Bone[]) null), false);
        compare("null_model", null, false);
        compare("null_geometries", new RawGeoModel(), false);
        RawGeoModel emptyGeometries = new RawGeoModel(); emptyGeometries.setMinecraftGeometry(new MinecraftGeometry[0]);
        compare("empty_geometries", emptyGeometries, false);
        RawGeoModel nullGeometry = new RawGeoModel(); nullGeometry.setMinecraftGeometry(new MinecraftGeometry[] { null });
        compare("null_geometry", nullGeometry, false);
        compare("null_name", model(bone(null, null, 0), bone("child", null, 1)), false);
        compare("empty_names", model(bone("", null, 0), bone("child", "", 1)), false);
        Bone[] watchdog = new Bone[10001];
        watchdog[0] = bone("root", null, 0);
        for (int i = 1; i < watchdog.length; i++) watchdog[i] = bone("n" + i, "root", i);
        compare("watchdog_10001", model(watchdog), false);
        Random random = new Random(839461);
        for (int test = 0; test < 250; test++) {
            int count = 5 + random.nextInt(45);
            Bone[] bones = new Bone[count];
            for (int i = 0; i < count; i++) bones[i] = bone("n" + i, i == 0 || random.nextInt(5) == 0 ? null : "n" + random.nextInt(i), i);
            Collections.shuffle(Arrays.asList(bones), random);
            compare("random_" + test, model(bones), false);
        }
        // Equal String hashes force HashMap bucket and tree ordering to matter.
        Bone[] collision = new Bone[129];
        collision[0] = bone("root", null, 0);
        for (int i = 0; i < 128; i++) {
            StringBuilder name = new StringBuilder();
            for (int bit = 0; bit < 7; bit++) name.append((i & 1 << bit) == 0 ? "Aa" : "BB");
            collision[i + 1] = bone(name.toString(), "root", i + 1);
        }
        Collections.shuffle(Arrays.asList(collision), random);
        compare("hash_collisions", model(collision), false);
    }
    public static void main(String[] args) throws Exception {
        var logger = (org.apache.logging.log4j.core.Logger) LogManager.getRootLogger();
        for (var appender : new ArrayList<>(logger.getAppenders().values())) logger.removeAppender(appender);
        logger.setLevel(Level.WARN);
        Capture capture = new Capture(); capture.start(); logger.addAppender(capture);
        URL baseline = Path.of(args[0]).toUri().toURL();
        try (var oldLoader = new IsolatedTree(new URL[] { baseline });
             var newLoader = new IsolatedTree(new URL[] { Path.of(args[1]).toUri().toURL(), baseline })) {
            original = oldLoader.loadClass(TREE).getMethod("parseHierarchy", RawGeoModel.class, ResourceLocation.class);
            patched = newLoader.loadClass(TREE).getMethod("parseHierarchy", RawGeoModel.class, ResourceLocation.class);
            fast = newLoader.loadClass(HELPER).getMethod("tryParse", RawGeoModel.class);
            int realFiles = 0, decoded = 0, rejected = 0, realBones = 0;
            List<String> rejections = new ArrayList<>();
            for (String path : Files.readAllLines(Path.of(args[2]))) {
                realFiles++;
                RawGeoModel model;
                try { model = Converter.fromJsonString(Files.readString(Path.of(path))); }
                catch (IOException | RuntimeException error) {
                    rejected++; rejections.add(path + " : " + error.getClass().getName()); continue;
                }
                decoded++;
                if (model != null && model.getMinecraftGeometry() != null && model.getMinecraftGeometry().length > 0
                        && model.getMinecraftGeometry()[0] != null && model.getMinecraftGeometry()[0].getBones() != null)
                    realBones += model.getMinecraftGeometry()[0].getBones().length;
                compare(path, model, true);
            }
            int beforeSynthetic = comparisons;
            synthetics();
            List<String> benchmarks = new ArrayList<>();
            boolean skipBenchmarks = args.length > 4 && args[4].equals("--skip-benchmarks");
            for (String kind : skipBenchmarks ? new String[0] : new String[] { "deep", "wide", "out_of_order" }) {
                RawGeoModel model = shape(kind);
                for (int i = 0; i < 2; i++) { sink = invoke(original, model); sink = invoke(patched, model); }
                long left = 0, right = 0;
                for (int i = 0; i < 5; i++) {
                    long start = System.nanoTime(); sink = invoke(original, model); left += System.nanoTime() - start;
                    start = System.nanoTime(); sink = invoke(patched, model); right += System.nanoTime() - start;
                }
                benchmarks.add(String.format(Locale.ROOT, "\"%s\":{\"bones\":500,\"iterations\":5,\"original_ms\":%.6f,\"patched_ms\":%.6f,\"speedup\":%.3f}", kind, left / 1e6, right / 1e6, (double) left / right));
            }
            String result = String.format(Locale.ROOT,
                    "{\n\"real_geo_files\":%d,\"decoded_real_models\":%d,\"converter_rejected\":%d,\"real_bones\":%d,\n\"synthetic_cases\":%d,\"differential_cases\":%d,\"mismatches\":%d,\"exception_cases\":%d,\"fast_path_cases\":%d,\"fallback_cases\":%d,\n\"real_original_ms\":%.6f,\"real_patched_ms\":%.6f,\"real_single_pass_speedup\":%.3f,\n\"benchmarks\":{%s}\n}\n",
                    realFiles, decoded, rejected, realBones, comparisons - beforeSynthetic, comparisons, mismatches, exceptions, fastCases, fallbackCases,
                    realOriginalNanos / 1e6, realPatchedNanos / 1e6, (double) realOriginalNanos / realPatchedNanos, String.join(",", benchmarks));
            Files.writeString(Path.of(args[3]), result);
            Files.write(Path.of(args[2]).resolveSibling("converter-rejections.txt"), rejections);
            System.out.println(result);
        }
    }
}
