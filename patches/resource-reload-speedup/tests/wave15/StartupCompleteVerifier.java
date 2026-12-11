import greedycraft.resourcefastpath.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import net.minecraft.item.*;
import net.minecraft.item.crafting.Ingredient;
import testsupport.MockPack;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Offline lifecycle tests: real Forge bytecode, lazy rebuilds and isolated optional APIs. */
public final class StartupCompleteVerifier implements Opcodes {
    private static int checks, methods, returns;
    private static final String HELPER = "greedycraft/resourcefastpath/StartupFastHelper";
    private static final String FML = "net.minecraftforge.fml.client.FMLClientHandler";
    private static final String CRAFT = "net.minecraftforge.common.crafting.CraftingJarIndex";
    private static final String FOUNDATION = "top.outlands.foundation.boot.TransformedClassCache";
    private static final String DIRECT = "top.outlands.foundation.boot.DirectZipClassReader";
    private static final String POOL = "github.kasuminova.stellarcore.client.pool.";
    private static void check(boolean ok, String message) { checks++; if (!ok) throw new AssertionError(message); }
    private static byte[] read(InputStream in) throws IOException {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[8192]; int n; while ((n = input.read(b)) != -1) out.write(b, 0, n); return out.toByteArray();
        }
    }
    private static ClassNode node(byte[] data) { ClassNode n = new ClassNode(); new ClassReader(data).accept(n, ClassReader.EXPAND_FRAMES); return n; }
    private static Object field(Class<?> type, String name) throws Exception { Field f = type.getDeclaredField(name); f.setAccessible(true); return f.get(null); }
    private static Map<?, ?> cache(Class<?> type, String name) throws Exception { return (Map<?, ?>) field(type, name); }
    private static void realTransform(Path root) throws Exception {
        byte[] original;
        try (ZipFile jar = new ZipFile(root.resolve("instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar").toFile())) {
            original = read(jar.getInputStream(jar.getEntry(FML.replace('.', '/') + ".class")));
        }
        ResourceFastpathExtraTransformer transformer = new ResourceFastpathExtraTransformer();
        byte[] changed = transformer.transform(FML, FML, original);
        check(!Arrays.equals(original, changed), "real Forge transformed");
        check(transformer.transform(FML, FML, changed) == changed, "second transform returns original byte array");
        check(Arrays.equals(changed, transformer.transform(FML, null, original)), "name fallback");
        for (MethodNode m : node(changed).methods) {
            if ((m.access & (ACC_NATIVE | ACC_ABSTRACT)) == 0) { new Analyzer<BasicValue>(new BasicVerifier()).analyze(FML.replace('.', '/'), m); methods++; }
            for (AbstractInsnNode i : m.instructions) {
                if (i instanceof MethodInsnNode && ((MethodInsnNode) i).owner.equals(HELPER))
                    check(m.name.equals("finishMinecraftLoading") && m.desc.equals("()V"), "only finish hook");
                if (m.name.equals("finishMinecraftLoading") && m.desc.equals("()V") && i.getOpcode() == RETURN) {
                    AbstractInsnNode before = i.getPrevious();
                    check(before instanceof MethodInsnNode && before.getOpcode() == INVOKESTATIC, "hook before every normal return");
                    MethodInsnNode call = (MethodInsnNode) before;
                    check(call.owner.equals(HELPER) && call.name.equals("onStartupComplete") && call.desc.equals("()V"), "exact hook"); returns++;
                }
            }
        }
        check(returns == 3, "three real return paths");
        for (int access : new int[] {ACC_PUBLIC | ACC_STATIC, ACC_PUBLIC | ACC_ABSTRACT, ACC_PUBLIC | ACC_NATIVE}) {
            ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS); w.visit(V1_8, ACC_PUBLIC | ACC_ABSTRACT, FML.replace('.', '/'), null, "java/lang/Object", null);
            MethodVisitor m = w.visitMethod(access, "finishMinecraftLoading", "()V", null, null);
            if ((access & ACC_STATIC) != 0) { m.visitCode(); m.visitInsn(RETURN); m.visitMaxs(0, 0); } m.visitEnd(); w.visitEnd();
            byte[] ignored = w.toByteArray(); check(transformer.transform(FML, FML, ignored) == ignored, "skip static/abstract/native");
        }
    }
    private static void lifecycle(Path here) throws Exception {
        Path tmp = Files.createTempDirectory(here.resolve(".build"), "wave15-");
        try {
            Path asset = tmp.resolve("assets/demo/test.txt"); Files.createDirectories(asset.getParent()); Files.write(asset, new byte[] {1});
            File zip = tmp.resolve("pack.zip").toFile();
            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
                for (String name : new String[] {"assets/demo/test.txt", "assets/minecraft/textures/test.png"}) { out.putNextEntry(new ZipEntry(name)); out.write(1); out.closeEntry(); }
            }
            net.minecraft.client.resources.FolderResourcePack folder = new net.minecraft.client.resources.FolderResourcePack(tmp.toFile());
            net.minecraft.client.resources.FileResourcePack pack = new net.minecraft.client.resources.FileResourcePack(zip, "demo");
            pack.source = zip; pack.resources.add("demo:test.txt");
            MockPack.Location loc = new MockPack.Location("demo", "test.txt"); List<MockPack> packs = Collections.<MockPack>singletonList(pack);
            Item item = new Item(); Ingredient ingredient = new Ingredient(1); ItemStack wildcard = new ItemStack(item, 32767, false);
            Object memoPack = new Object();
            ResourcePathIndex.clear();
            for (int round = 0; round < 3; round++) {
                ResourcePathIndex.remember(true, memoPack, "memo");
                check(Boolean.TRUE.equals(ResourcePathIndex.lookup(memoPack, "memo")), "memo usable");
                check(Boolean.TRUE.equals(ResourcePathIndex.lookup(folder, "assets/demo/test.txt")), "folder rebuilt");
                check(asset.toFile().equals(ResourcePathIndex.lookupFolderFile(folder, "assets/demo/test.txt")), "file index rebuilt");
                check(StartupFastHelper.findDefiningPack(loc, packs) == pack, "domain snapshot rebuilt");
                check(Arrays.equals(new String[] {"textures/test.png"}, StartupFastHelper.collectFilesZip(zip, new String[] {"textures/"}, new String[] {".png"})), "ZIP entries rebuilt");
                check(StartupFastHelper.tinkerIngredientMatches(ingredient, wildcard), "wildcard rebuilt");
                check(item.calls == round + 1, "one subitem enumeration per lifecycle");
                check(StartupFastHelper.tinkerIngredientMatches(ingredient, wildcard) && item.calls == round + 1, "wildcard memoized");
                for (String name : new String[] {"PACKS", "SNAPSHOTS"}) check(!cache(ResourcePathIndex.class, name).isEmpty(), name + " populated");
                for (String name : new String[] {"ZIP_DOMAIN_CACHE", "ZIP_FILES", "TINKER_SUBITEMS"}) check(!cache(StartupFastHelper.class, name).isEmpty(), name + " populated");
                check(field(StartupFastHelper.class, "domainSnapshot") != null, "domain populated");
                if (round == 0) StartupFastHelper.onStartupComplete();
                else if (round == 1) ResourcePathIndex.clear();
                else { StartupFastHelper.clearStartupCaches(); ResourcePathIndex.clear(); }
                for (String name : new String[] {"PACKS", "SNAPSHOTS"}) check(cache(ResourcePathIndex.class, name).isEmpty(), name + " cleared");
                for (String name : new String[] {"ZIP_DOMAIN_CACHE", "TINKER_SUBITEMS"}) check(cache(StartupFastHelper.class, name).isEmpty(), name + " cleared");
                check(field(StartupFastHelper.class, "domainSnapshot") == null, "domain cleared");
                StartupFastHelper.onStartupComplete();
            }
            // Verify clearStartupCaches directly, independently of ResourcePathIndex.clear().
            StartupFastHelper.findDefiningPack(loc, packs); StartupFastHelper.tinkerIngredientMatches(ingredient, wildcard);
            StartupFastHelper.collectFilesZip(zip, new String[] {"textures/"}, new String[] {".png"});
            StartupFastHelper.clearStartupCaches();
            for (String name : new String[] {"ZIP_DOMAIN_CACHE", "TINKER_SUBITEMS"}) check(cache(StartupFastHelper.class, name).isEmpty(), "direct clear " + name);
            check(field(StartupFastHelper.class, "domainSnapshot") == null, "direct domain clear");
            check(StartupFastHelper.findDefiningPack(loc, packs) == pack, "direct domain rebuild");
        } finally {
            ResourcePathIndex.clear();
            try (java.util.stream.Stream<Path> paths = Files.walk(tmp)) { for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.delete(p); }
        }
    }
    // Generated optional APIs exercise availability, fallback, inheritance and Throwable isolation.
    private static byte[] stub(String dotted, String method, boolean singleton, boolean fail) {
        String name = dotted.replace('.', '/'); ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        w.visit(V1_8, ACC_PUBLIC, name, null, "java/lang/Object", null);
        w.visitField(ACC_PUBLIC | ACC_STATIC, "calls", "I", null, null).visitEnd();
        MethodVisitor m = w.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null); m.visitCode(); m.visitVarInsn(ALOAD, 0); m.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false); m.visitInsn(RETURN); m.visitMaxs(0, 0); m.visitEnd();
        if (singleton) {
            w.visitField(ACC_PUBLIC | ACC_STATIC, "INSTANCE", "L" + name + ";", null, null).visitEnd();
            m = w.visitMethod(ACC_STATIC, "<clinit>", "()V", null, null); m.visitCode(); m.visitTypeInsn(NEW, name); m.visitInsn(DUP); m.visitMethodInsn(INVOKESPECIAL, name, "<init>", "()V", false); m.visitFieldInsn(PUTSTATIC, name, "INSTANCE", "L" + name + ";"); m.visitInsn(RETURN); m.visitMaxs(0, 0); m.visitEnd();
        }
        if (method != null) {
            m = w.visitMethod(ACC_PUBLIC | (singleton ? 0 : ACC_STATIC), method, "()V", null, null); m.visitCode();
            m.visitFieldInsn(GETSTATIC, name, "calls", "I"); m.visitInsn(ICONST_1); m.visitInsn(IADD); m.visitFieldInsn(PUTSTATIC, name, "calls", "I");
            if (fail) { m.visitTypeInsn(NEW, "java/lang/AssertionError"); m.visitInsn(DUP); m.visitMethodInsn(INVOKESPECIAL, "java/lang/AssertionError", "<init>", "()V", false); m.visitInsn(ATHROW); } else m.visitInsn(RETURN);
            m.visitMaxs(0, 0); m.visitEnd();
        }
        w.visitEnd(); return w.toByteArray();
    }
    private static final class Isolated extends ClassLoader {
        final Map<String, byte[]> stubs = new HashMap<String, byte[]>();
        Isolated() { super(StartupCompleteVerifier.class.getClassLoader()); }
        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!(name.startsWith("greedycraft.resourcefastpath.") || name.equals(CRAFT) || name.equals(FOUNDATION) || name.equals(DIRECT) || name.startsWith(POOL))) return super.loadClass(name, resolve);
            Class<?> c = findLoadedClass(name);
            if (c == null) {
                byte[] data = stubs.get(name);
                if (data == null && name.startsWith("greedycraft.resourcefastpath.")) try { data = read(getParent().getResourceAsStream(name.replace('.', '/') + ".class")); } catch (IOException e) { throw new ClassNotFoundException(name, e); }
                if (data == null) throw new ClassNotFoundException(name); c = defineClass(name, data, 0, data.length);
            }
            if (resolve) resolveClass(c); return c;
        }
        int calls(String name) throws Exception { return loadClass(name).getField("calls").getInt(null); }
    }
    private static void optionalApis() throws Exception {
        for (int mode = 0; mode < 5; mode++) {
            Isolated loader = new Isolated();
            if (mode != 4) {
                loader.stubs.put(CRAFT, stub(CRAFT, "clear", false, mode == 3));
                if (mode != 1) loader.stubs.put(FOUNDATION, stub(FOUNDATION, mode == 2 ? null : "releaseIdleResources", false, mode == 3));
                loader.stubs.put(DIRECT, stub(DIRECT, "releaseIdleNow", false, false));
                loader.stubs.put(POOL + "BakedQuadPool", stub(POOL + "BakedQuadPool", "clear", true, mode == 3));
                loader.stubs.put(POOL + "BlockFaceUVsPool", stub(POOL + "BlockFaceUVsPool", "clear", true, false));
            }
            Method cleanup = loader.loadClass(HELPER.replace('/', '.')).getMethod("onStartupComplete");
            cleanup.invoke(null); cleanup.invoke(null); check(true, "optional mode " + mode + " twice");
            if (mode != 4) {
                check(loader.calls(CRAFT) == 2, "craft clear invoked");
                check(loader.calls(DIRECT) == (mode == 0 ? 0 : 2), "Foundation fallback");
                if (mode == 0 || mode == 3) check(loader.calls(FOUNDATION) == 2, "Foundation primary");
                check(loader.calls(POOL + "BakedQuadPool") == 2, "quad clear");
                check(loader.calls(POOL + "BlockFaceUVsPool") == 2, "UV clear despite earlier errors");
            }
        }
    }
    private static void realPoolLinkage(Path root) throws Exception {
        try (ZipFile jar = new ZipFile(root.resolve("instance/game/mods/StellarCore-1.6.11.jar").toFile())) {
            for (String pool : new String[] {"BakedQuadPool", "BlockFaceUVsPool"}) {
                ClassNode n = node(read(jar.getInputStream(jar.getEntry((POOL + pool).replace('.', '/') + ".class"))));
                boolean instance = false, clear = false;
                for (FieldNode f : n.fields) if (f.name.equals("INSTANCE") && f.desc.equals("L" + n.name + ";") && (f.access & (ACC_STATIC | ACC_PUBLIC)) == (ACC_STATIC | ACC_PUBLIC)) instance = true;
                check(instance, "real pool INSTANCE " + pool);
                while (n != null) {
                    for (MethodNode m : n.methods) if (m.name.equals("clear") && m.desc.equals("()V") && (m.access & (ACC_PUBLIC | ACC_STATIC)) == ACC_PUBLIC) clear = true;
                    ZipEntry parent = jar.getEntry(n.superName + ".class"); n = parent == null ? null : node(read(jar.getInputStream(parent)));
                }
                check(clear, "real inherited clear " + pool);
            }
            check(jar.getEntry((POOL + "VertexDataPool").replace('.', '/') + ".class") == null, "no standalone vertex singleton");
            check(jar.getEntry((POOL + "SimpleBakedModelPool").replace('.', '/') + ".class") == null, "no simple model singleton");
        }
    }
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]), here = Paths.get(args[1]);
        realTransform(root); realPoolLinkage(root); lifecycle(here); optionalApis();
        System.out.println("PASS " + checks + " Wave15-X2 checks; real FML BasicVerifier methods=" + methods + "; hooked returns=" + returns + "; optional API modes=5; lazy lifecycle rounds=3");
    }
}
