import greedycraft.resourcefastpath.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;
import java.util.zip.*;
import javax.imageio.ImageIO;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Real bytecode plus isolated Forge lifecycle tests, executed with -Xverify:all. */
public final class Wave17Verifier implements Opcodes {
    private static int checks, methods, pngs, jvm;
    private static final String HELPER = "greedycraft.resourcefastpath.StartupFastHelper";
    private static final String MODIFIER = "slimeknights.tconstruct.library.client.model.ModifierModelLoader";
    private static final ResourceFastpathExtraTransformer TRANSFORMER = new ResourceFastpathExtraTransformer();
    private static void check(boolean ok, String label) { checks++; if (!ok) throw new AssertionError(label); }
    private static byte[] read(InputStream input) throws IOException {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) != -1) out.write(buf, 0, n); return out.toByteArray();
        }
    }
    private static byte[] real(Path jar, String name) throws Exception {
        try (ZipFile zip = new ZipFile(jar.toFile())) { return read(zip.getInputStream(zip.getEntry(name.replace('.', '/') + ".class"))); }
    }
    private static ClassNode node(byte[] bytes) { ClassNode n = new ClassNode(); new ClassReader(bytes).accept(n, ClassReader.EXPAND_FRAMES); return n; }
    private static byte[] bytes(ClassNode n) { ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS); n.accept(w); return w.toByteArray(); }
    private static MethodNode method(ClassNode n, String name) { for (MethodNode m : n.methods) if (m.name.equals(name)) return m; throw new AssertionError(name); }
    private static int calls(MethodNode m, String name) { int n = 0; for (AbstractInsnNode i : m.instructions) if (i instanceof MethodInsnNode && ((MethodInsnNode) i).name.equals(name)) n++; return n; }
    private static Object field(Class<?> c, String name) throws Exception { Field f = c.getDeclaredField(name); f.setAccessible(true); return f.get(null); }
    private static byte[] shell(String name, String iface) {
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS); w.visit(V1_8, ACC_PUBLIC, name.replace('.', '/'), null, "java/lang/Object", iface == null ? null : new String[] {iface});
        MethodVisitor m = w.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null); m.visitCode(); m.visitVarInsn(ALOAD, 0); m.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false); m.visitInsn(RETURN); m.visitMaxs(0, 0); m.visitEnd();
        w.visitEnd(); return w.toByteArray();
    }
    private static final class Isolated extends ClassLoader {
        final Map<String, byte[]> data = new HashMap<String, byte[]>();
        Isolated() { super(Wave17Verifier.class.getClassLoader()); }
        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!(data.containsKey(name) || name.startsWith("greedycraft.resourcefastpath.") || name.startsWith("net.minecraftforge.client.resource."))) return super.loadClass(name, resolve);
            Class<?> c = findLoadedClass(name);
            if (c == null) try { byte[] b = data.get(name); if (b == null) b = read(getParent().getResourceAsStream(name.replace('.', '/') + ".class")); c = defineClass(name, b, 0, b.length); }
            catch (Exception e) { throw new ClassNotFoundException(name, e); }
            if (resolve) resolveClass(c); return c;
        }
    }
    private static void selective() throws Exception {
        Isolated l = new Isolated();
        ClassNode forge = node(shell("net.minecraftforge.common.ForgeModContainer", null));
        forge.fields.add(new FieldNode(ACC_PUBLIC | ACC_STATIC, "selectiveResourceReloadEnabled", "Z", null, null)); l.data.put("net.minecraftforge.common.ForgeModContainer", bytes(forge));
        l.loadClass("net.minecraftforge.common.ForgeModContainer").getField("selectiveResourceReloadEnabled").setBoolean(null, true);
        String[] names = {"vazkii.patchouli.client.Book", "alexiy.customloadingscreen.Test", "lumien.custommainmenu.Test", "net.darkhax.tips.Test", "amerifrance.guideapi.Test", "crafttweaker.Test", "thaumcraft.client.lib.research.Test", "hellfirepvp.astralsorcery.client.gui.journal.Test", "net.minecraft.client.audio.SoundHandler", "chm", "net.minecraft.client.resources.LanguageManager", "cez", "net.minecraft.client.gui.FontRenderer", "bip", "net.minecraft.client.renderer.texture.TextureManager", "slimeknights.tconstruct.Test", "net.optifine.Test"};
        List<Object> listeners = new ArrayList<Object>(); for (String name : names) { l.data.put(name, shell(name, null)); listeners.add(l.loadClass(name).newInstance()); }
        String selective = "vazkii.patchouli.client.Selective";
        l.data.put(selective, shell(selective, "net/minecraftforge/client/resource/ISelectiveResourceReloadListener")); listeners.add(l.loadClass(selective).newInstance());
        Class<?> handler = l.loadClass("net.minecraftforge.client.resource.SelectiveReloadStateHandler"); Object instance = handler.getField("INSTANCE").get(null);
        Class<?> vanilla = l.loadClass("net.minecraftforge.client.resource.VanillaResourceType"); Object shaders = vanilla.getField("SHADERS").get(null), languages = vanilla.getField("LANGUAGES").get(null), sounds = vanilla.getField("SOUNDS").get(null);
        Method should = l.loadClass(HELPER).getMethod("shouldRunReloadListener", Object.class);
        for (int mask = 0; mask < 8; mask++) {
            final int mode = mask;
            Predicate<Object> predicate = x -> x == shaders ? (mode & 1) != 0 : x == languages ? (mode & 2) != 0 : x == sounds && (mode & 4) != 0;
            handler.getMethod("beginReload", Predicate.class).invoke(instance, predicate);
            try { for (int i = 0; i < listeners.size(); i++) check((Boolean) should.invoke(null, listeners.get(i)) == (mask != 1 || i >= 14), "selective mask=" + mask + " listener=" + i); }
            finally { handler.getMethod("endReload").invoke(instance); }
        }
        for (Object listener : listeners) check((Boolean) should.invoke(null, listener), "startup/full reload allowed");
        handler.getMethod("beginReload", Predicate.class).invoke(instance, (Predicate<Object>) x -> x == shaders);
        try { System.setProperty("gc112.disableShaderSelectiveSkip", "true"); check((Boolean) should.invoke(null, listeners.get(0)), "disable override"); }
        finally { System.clearProperty("gc112.disableShaderSelectiveSkip"); handler.getMethod("endReload").invoke(instance); }
        handler.getMethod("beginReload", Predicate.class).invoke(instance, (Predicate<Object>) x -> { throw new AssertionError(); });
        try { check((Boolean) should.invoke(null, listeners.get(0)), "predicate Throwable fails open"); }
        finally { handler.getMethod("endReload").invoke(instance); }
        check(StartupFastHelper.shouldRunReloadListener(null), "null fails open");
        Isolated missing = new Isolated(); missing.data.put("net.minecraftforge.client.resource.SelectiveReloadStateHandler", new byte[0]);
        check((Boolean) missing.loadClass(HELPER).getMethod("shouldRunReloadListener", Object.class).invoke(null, listeners.get(0)), "bad optional API fails open");
    }
    private static void png(Path root) throws Exception {
        ClassNode decoder = node(read(StbPngDecoder.class.getResourceAsStream("StbPngDecoder.class")));
        for (MethodNode m : decoder.methods) for (AbstractInsnNode i : m.instructions) if (i instanceof MethodInsnNode) {
            MethodInsnNode c = (MethodInsnNode) i; check(!c.owner.equals("java/io/ByteArrayOutputStream") && !c.name.equals("toByteArray"), "no stream copy");
        }
        ThreadLocal<?> scratch = (ThreadLocal<?>) field(StbPngDecoder.class, "STREAM_BUF");
        byte[] first = (byte[]) scratch.get(); check(first.length == 16384, "16 KiB initial scratch");
        try (ZipFile jar = new ZipFile(root.resolve("instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar").toFile())) {
            Enumeration<? extends ZipEntry> entries = jar.entries();
            while (entries.hasMoreElements() && pngs < 16) {
                ZipEntry e = entries.nextElement(); if (!e.getName().endsWith(".png")) continue;
                byte[] encoded = read(jar.getInputStream(e)); BufferedImage expected = ImageIO.read(new ByteArrayInputStream(encoded));
                BufferedImage actual = StbPngDecoder.decode(new ByteArrayInputStream(encoded));
                check(expected.getWidth() == actual.getWidth() && expected.getHeight() == actual.getHeight(), "real PNG dimensions");
                check(Arrays.equals(expected.getRGB(0,0,expected.getWidth(),expected.getHeight(),null,0,expected.getWidth()), actual.getRGB(0,0,actual.getWidth(),actual.getHeight(),null,0,actual.getWidth())), "real PNG pixels"); pngs++;
            }
        }
        check(pngs == 16, "real PNG corpus");
        for (int len : new int[] {16384, 16385, 65537, 262144, 262145, 600000}) {
            final boolean[] closed = {false};
            StbPngDecoder.decode(new ByteArrayInputStream(new byte[len]) { public void close() { closed[0] = true; } });
            check(closed[0], "input closed"); check(((byte[]) scratch.get()).length <= 262144, "heap scratch bounded");
        }
        byte[] retained = (byte[]) scratch.get(); check(retained.length == 262144, "scratch doubles to cap");
        check(StbPngDecoder.decode(new ByteArrayInputStream(new byte[0])) == null, "no stale trailing PNG");
        Object direct = ((ThreadLocal<?>) field(StbPngDecoder.class,"DIRECT_BUF")).get();
        StartupFastHelper.onStartupComplete(); check(scratch.get() != retained && ((byte[]) scratch.get()).length == 16384, "startup removes heap scratch");
        check(((ThreadLocal<?>) field(StbPngDecoder.class,"DIRECT_BUF")).get() == direct, "native scratch retained safely");
    }
    private static void cache(Path root) throws Exception {
        Map<?, ?> cache = (Map<?, ?>) field(StartupFastHelper.class,"RESUTILS_ZIP_CACHE"); Object empty = field(StartupFastHelper.class,"EMPTY_STRINGS");
        String[] prefixes = {"mcpatcher/", "optifine/"}; String[] suffixes = {".png", ".properties"};
        int jars = 0, names = 0; long keyChars = 0;
        try (java.util.stream.Stream<Path> files = Files.list(root.resolve("instance/game/mods"))) {
            for (Path jar : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".jar"))::iterator) {
                StartupFastHelper.collectFilesZip(jar.toFile(), prefixes, suffixes); Object entry = cache.get(jar.toFile().getPath()); check(entry != null, "real JAR cached");
                Field f = entry.getClass().getDeclaredField("names"); f.setAccessible(true); String[] values = (String[]) f.get(entry);
                if (values.length == 0) check(values == empty, "shared empty singleton");
                for (String name : values) check(name.startsWith("mcpatcher/") || name.startsWith("optifine/"), "CTM only retained");
                names += values.length; keyChars += jar.toString().length(); jars++;
            }
        }
        Map<Object,Object> before = new HashMap<Object,Object>(); before.putAll(cache);
        StartupFastHelper.onStartupComplete(); ResourcePathIndex.clear(); check(cache.size() == before.size(), "cache retained across startup and reload");
        long start = System.nanoTime();
        for (Map.Entry<Object,Object> e : before.entrySet()) { StartupFastHelper.collectFilesZip(new File((String)e.getKey()),prefixes,suffixes); check(cache.get(e.getKey()) == e.getValue(), "warm entry reused"); }
        System.out.println("CTM cache real JARs=" + jars + "; retained paths=" + names + "; key characters=" + keyChars + "; warm scan ms=" + (System.nanoTime()-start)/1000000);
    }
    private static void transforms(Path root) throws Exception {
        for (String[] target : new String[][] {{"instance/versions/1.12.2/1.12.2.jar", "cev"}, {"instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar", MODIFIER}, {"instance/game/mods/OptiFine_1.12.2_HD_U_G5.jar", "net.optifine.shaders.Shaders"}}) {
            byte[] original = real(root.resolve(target[0]),target[1]), changed = TRANSFORMER.transform(target[1],target[1],original);
            check(!Arrays.equals(original,changed), "real transform " + target[1]); check(TRANSFORMER.transform(target[1],target[1],changed) == changed, "idempotent transform");
            ClassNode n = node(changed);
            for (MethodNode m : n.methods) if ((m.access & (ACC_NATIVE|ACC_ABSTRACT)) == 0) { new Analyzer<BasicValue>(new BasicVerifier()).analyze(n.name,m); methods++; }
            if (target[1].equals("cev")) {
                check(calls(method(n,"gc112$reloadListener"),"shouldRunReloadListener") == 1, "guarded real listener invocation");
                check(calls(method(n,"c"),"gc112$reloadListener") == 1, "actual cev.c notification loop");
                check(calls(method(n,"a"),"shouldRunReloadListener") == 0, "registration preserved");
            } else if (target[1].equals(MODIFIER)) {
                for (String name : new String[] {"loadModel","func_110549_a","registerModifierFile"}) check((method(n,name).access & ACC_SYNCHRONIZED) != 0,"shared writer monitor " + name);
                check(calls(method(n,"loadModel"),"repairModifierCacheState") == 1, "null cache guard");
                check(calls(method(n,"func_110549_a"),"resetModifierCacheLoaded") == 1, "SRG reload resets Mixin state");
                ClassNode old = node(original); for (int i=0;i<old.methods.size();i++) { MethodNode m=n.methods.get(i); int access=m.access; m.access=old.methods.get(i).access;
                    for (AbstractInsnNode insn : m.instructions.toArray()) if (insn instanceof MethodInsnNode && ((MethodInsnNode)insn).owner.equals(HELPER.replace('.', '/'))) { m.instructions.remove(insn.getPrevious()); m.instructions.remove(insn); }
                    ClassNode a=new ClassNode(),b=new ClassNode(); a.version=b.version=V1_8; a.name=b.name="Compare"; a.superName=b.superName="java/lang/Object"; a.methods.add(m); b.methods.add(old.methods.get(i)); check(Arrays.equals(bytes(a),bytes(b)),"original TConstruct body intact " + m.name); m.access=access; }
            } else {
                MethodNode m=method(n,"loadShaderPack"); check(calls(m,"onShaderPackSwitch")==2,"entry plus real bib.A pump");
                AbstractInsnNode first=m.instructions.getFirst(); while(first.getOpcode()<0)first=first.getNext(); check(first instanceof MethodInsnNode && ((MethodInsnNode)first).name.equals("onShaderPackSwitch"),"pump at entry");
                for(AbstractInsnNode i:m.instructions)if(i instanceof MethodInsnNode && ((MethodInsnNode)i).owner.equals("bib") && ((MethodInsnNode)i).name.equals("A"))check(i.getPrevious() instanceof MethodInsnNode && ((MethodInsnNode)i.getPrevious()).name.equals("onShaderPackSwitch"),"pump immediately before schedule");
            }
        }
    }
    private static void pump() throws Exception {
        Isolated l = new Isolated(); String fml="net.minecraftforge.fml.client.FMLClientHandler"; ClassNode n=node(shell(fml,null));
        n.fields.add(new FieldNode(ACC_PUBLIC|ACC_STATIC,"calls","I",null,null));
        MethodNode instance=new MethodNode(ACC_PUBLIC|ACC_STATIC,"instance","()L"+n.name+";",null,null); instance.instructions.add(new TypeInsnNode(NEW,n.name)); instance.instructions.add(new InsnNode(DUP)); instance.instructions.add(new MethodInsnNode(INVOKESPECIAL,n.name,"<init>","()V",false)); instance.instructions.add(new InsnNode(ARETURN)); n.methods.add(instance);
        MethodNode process=new MethodNode(ACC_PUBLIC,"processWindowMessages","()V",null,null); process.instructions.add(new FieldInsnNode(GETSTATIC,n.name,"calls","I")); process.instructions.add(new InsnNode(ICONST_1)); process.instructions.add(new InsnNode(IADD)); process.instructions.add(new FieldInsnNode(PUTSTATIC,n.name,"calls","I")); process.instructions.add(new InsnNode(RETURN)); n.methods.add(process); l.data.put(fml,bytes(n));
        Method hook=l.loadClass(HELPER).getMethod("onShaderPackSwitch"); hook.invoke(null); hook.invoke(null); check(l.loadClass(fml).getField("calls").getInt(null)==2,"real helper pumps reflected FML API");
        process.instructions.clear(); process.instructions.add(new TypeInsnNode(NEW,"java/lang/AssertionError")); process.instructions.add(new InsnNode(DUP)); process.instructions.add(new MethodInsnNode(INVOKESPECIAL,"java/lang/AssertionError","<init>","()V",false)); process.instructions.add(new InsnNode(ATHROW)); Isolated fail=new Isolated(); fail.data.put(fml,bytes(n)); fail.loadClass(HELPER).getMethod("onShaderPackSwitch").invoke(null); check(true,"pump Throwable isolated");
    }
    public static void main(String[] args) throws Exception { Path root=Paths.get(args[0]); transforms(root); selective(); png(root); cache(root); pump(); System.out.println("PASS " + checks + " Wave17-X2 checks; BasicVerifier real methods="+methods+"; real PNGs="+pngs+"; JVM -Xverify:all"); }
}
