import greedycraft.resourcefastpath.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Shader reload reproducer using StellarCore 1.6.11's actual lazy initializer. */
public final class Wave20Verifier implements Opcodes {
    private static final String TARGET = "slimeknights/tconstruct/library/client/model/ModifierModelLoader";
    private static final String MIXIN = "github/kasuminova/stellarcore/mixin/tconstruct/MixinModifierModelLoader";
    private static final String MODEL = "net/minecraftforge/client/model/IModel";
    private static final String LOCATION = "net/minecraft/util/ResourceLocation";
    private static final String MANAGER = "net/minecraft/client/resources/IResourceManager";
    private static final String FLAG = "stellar_core$cacheLoaded";
    private static final ResourceFastpathExtraTransformer TRANSFORMER = new ResourceFastpathExtraTransformer();
    private static int checks, methods, loads;
    private static void check(boolean ok, String label) { checks++; if (!ok) throw new AssertionError(label); }
    private static byte[] real(Path jar, String name) throws Exception {
        try (ZipFile zip = new ZipFile(jar.toFile()); InputStream in = zip.getInputStream(zip.getEntry(name + ".class")); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) != -1) out.write(buf, 0, n); return out.toByteArray();
        }
    }
    private static ClassNode node(byte[] bytes) { ClassNode n = new ClassNode(); new ClassReader(bytes).accept(n, ClassReader.EXPAND_FRAMES); return n; }
    private static byte[] bytes(ClassNode n) { ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) { @Override protected String getCommonSuperClass(String a, String b) { return "java/lang/Object"; } }; n.accept(w); return w.toByteArray(); }
    private static MethodNode method(ClassNode n, String name) { for (MethodNode m : n.methods) if (m.name.equals(name)) return m; throw new AssertionError(name); }
    private static ClassNode shell(String name) {
        ClassNode n = new ClassNode(); n.version = V1_8; n.access = ACC_PUBLIC; n.name = name; n.superName = "java/lang/Object";
        MethodNode m = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
        m.instructions.add(new VarInsnNode(ALOAD,0)); m.instructions.add(new MethodInsnNode(INVOKESPECIAL,n.superName,"<init>","()V",false)); m.instructions.add(new InsnNode(RETURN)); n.methods.add(m); return n;
    }
    private static final class Isolated extends ClassLoader {
        final Map<String, byte[]> data = new HashMap<String, byte[]>();
        Isolated() { super(Wave20Verifier.class.getClassLoader()); }
        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!data.containsKey(name)) return super.loadClass(name,resolve);
            Class<?> c = findLoadedClass(name); byte[] b = data.get(name);
            if (c == null) c = defineClass(name,b,0,b.length); if (resolve) resolveClass(c); return c;
        }
    }
    private static void verify(byte[] bytes) throws Exception {
        ClassNode n = node(bytes); check(n.version == V1_8, "Java 8 fixture");
        for (MethodNode m : n.methods) if ((m.access & (ACC_ABSTRACT|ACC_NATIVE)) == 0) { new Analyzer<BasicValue>(new BasicVerifier()).analyze(n.name,m); methods++; }
    }
    private static byte[] transform(byte[] original) { return TRANSFORMER.transform(TARGET.replace('/','.'),TARGET.replace('/','.'),original); }
    private static ClassNode fixture(Path root, String reload) throws Exception {
        ClassNode n = shell(TARGET);
        ClassNode original = node(real(root.resolve("instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar"),TARGET));
        // Keep TConstruct's actual cache=null callback, including its SRG method descriptor.
        MethodNode callback = method(original,"func_110549_a"); callback.name = reload; n.methods.add(callback);
        n.fields.add(new FieldNode(ACC_PUBLIC,"cache","Ljava/util/Map;",null,null));
        n.fields.add(new FieldNode(ACC_PUBLIC,"initializations","I",null,null));
        ClassNode mixin = new ClassNode();
        new ClassReader(real(root.resolve("instance/game/mods/StellarCore-1.6.11.jar"),MIXIN)).accept(new ClassRemapper(mixin,new SimpleRemapper(MIXIN,TARGET)),ClassReader.EXPAND_FRAMES);
        for (FieldNode f : mixin.fields) if (f.name.equals(FLAG)) n.fields.add(f);
        n.methods.add(method(mixin,"stellar_core$ensureCache"));
        MethodNode fill = new MethodNode(ACC_PRIVATE,"stellar_core$loadFilesIntoCache","(Ljava/util/Map;)V",null,null);
        fill.instructions.add(new VarInsnNode(ALOAD,0)); fill.instructions.add(new InsnNode(DUP)); fill.instructions.add(new FieldInsnNode(GETFIELD,TARGET,"initializations","I")); fill.instructions.add(new InsnNode(ICONST_1)); fill.instructions.add(new InsnNode(IADD)); fill.instructions.add(new FieldInsnNode(PUTFIELD,TARGET,"initializations","I"));
        fill.instructions.add(new VarInsnNode(ALOAD,1)); fill.instructions.add(new LdcInsnNode("model")); fill.instructions.add(new TypeInsnNode(NEW,"FixtureModel")); fill.instructions.add(new InsnNode(DUP)); fill.instructions.add(new MethodInsnNode(INVOKESPECIAL,"FixtureModel","<init>","()V",false)); fill.instructions.add(new MethodInsnNode(INVOKEINTERFACE,"java/util/Map","put","(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",true)); fill.instructions.add(new InsnNode(POP)); fill.instructions.add(new InsnNode(RETURN)); n.methods.add(fill);
        MethodNode load = new MethodNode(ACC_PUBLIC,"loadModel","(L"+LOCATION+";)L"+MODEL+";",null,null); load.instructions.add(new InsnNode(ACONST_NULL)); load.instructions.add(new InsnNode(ARETURN)); n.methods.add(load);
        MethodNode register = new MethodNode(ACC_PUBLIC,"registerModifierFile","(Ljava/lang/String;L"+LOCATION+";)V",null,null); register.instructions.add(new InsnNode(RETURN)); n.methods.add(register);
        return n;
    }
    private static void injectHead(ClassNode n) {
        // Model StellarCore's cancellable HEAD: it can execute before a previously inserted guard.
        InsnList head = new InsnList(); LabelNode fallback = new LabelNode(); head.add(new InsnNode(ICONST_1)); head.add(new JumpInsnNode(IFEQ,fallback)); head.add(new VarInsnNode(ALOAD,0)); head.add(new MethodInsnNode(INVOKESPECIAL,TARGET,"stellar_core$ensureCache","()Ljava/util/Map;",false)); head.add(new LdcInsnNode("model")); head.add(new MethodInsnNode(INVOKEINTERFACE,"java/util/Map","get","(Ljava/lang/Object;)Ljava/lang/Object;",true)); head.add(new TypeInsnNode(CHECKCAST,MODEL)); head.add(new InsnNode(ARETURN)); head.add(fallback); method(n,"loadModel").instructions.insert(head);
    }
    private static Object instance(byte[] code) throws Exception {
        Isolated l = new Isolated(); l.data.put(TARGET.replace('/','.'),code);
        for (String name : new String[] {LOCATION,MANAGER}) l.data.put(name.replace('/','.'),bytes(shell(name)));
        ClassNode model = shell(MODEL); model.methods.clear(); model.access = ACC_PUBLIC|ACC_INTERFACE|ACC_ABSTRACT; l.data.put(MODEL.replace('/','.'),bytes(model));
        ClassNode impl = shell("FixtureModel"); impl.interfaces.add(MODEL); l.data.put("FixtureModel",bytes(impl));
        return l.loadClass(TARGET.replace('/','.')).newInstance();
    }
    private static Field flag(Object loader) throws Exception { Field f = loader.getClass().getDeclaredField(FLAG); f.setAccessible(true); return f; }
    private static void concurrent(Object loader, Method load, ExecutorService pool) throws Exception {
        CountDownLatch ready = new CountDownLatch(16), start = new CountDownLatch(1); List<Future<Integer>> futures = new ArrayList<Future<Integer>>();
        for (int t=0;t<16;t++) futures.add(pool.submit(() -> { ready.countDown(); if (!start.await(10,TimeUnit.SECONDS)) throw new AssertionError("start timeout"); int count=0; for(int i=0;i<31;i++) { if(load.invoke(loader,new Object[] {null}) == null) throw new AssertionError("missing model"); count++; } return count; }));
        try { check(ready.await(10,TimeUnit.SECONDS),"16 concurrent workers ready"); } finally { start.countDown(); }
        for (Future<Integer> f : futures) { int count = f.get(20,TimeUnit.SECONDS); check(count==31,"31 model loads per worker without exceptions"); loads += count; }
    }
    private static void sequence(Path root, String reloadName, boolean patchFirst) throws Exception {
        ClassNode n = fixture(root,reloadName); if (patchFirst) n = node(transform(bytes(n))); injectHead(n);
        byte[] code = patchFirst ? bytes(n) : transform(bytes(n)); verify(code); check(TRANSFORMER.transform(TARGET.replace('/','.'),TARGET.replace('/','.'),code)==code,"idempotent both orders");
        Object loader = instance(code); Class<?> type = loader.getClass(); Field cache=type.getField("cache"), initialized=type.getField("initializations"), flag=flag(loader);
        Method load=type.getMethod("loadModel",type.getClassLoader().loadClass(LOCATION.replace('/','.'))), reload=type.getMethod(reloadName,type.getClassLoader().loadClass(MANAGER.replace('/','.')));
        for(String name:new String[] {"loadModel",reloadName,"registerModifierFile"}) check((method(node(code),name).access & ACC_SYNCHRONIZED)!=0,"shared writer lock "+name);
        ExecutorService pool=Executors.newFixedThreadPool(16);
        try {
            for(int round=0;round<8;round++) {
                load.invoke(loader,new Object[] {null}); check(flag.getBoolean(loader) && cache.get(loader)!=null,"warm initialized state");
                int before=initialized.getInt(loader); Object old=cache.get(loader); reload.invoke(loader,new Object[] {null});
                check(cache.get(loader)==null && !flag.getBoolean(loader),"reload invalidates cache AND StellarCore flag"); concurrent(loader,load,pool);
                check(initialized.getInt(loader)==before+1 && cache.get(loader)!=old && flag.getBoolean(loader),"one fresh initialization per reload");
            }
            if(!patchFirst) { cache.set(loader,null); flag.setBoolean(loader,true); int before=initialized.getInt(loader); concurrent(loader,load,pool); check(initialized.getInt(loader)==before+1,"load HEAD repairs externally stale state"); }
            List<Future<?>> overlap = new ArrayList<Future<?>>();
            overlap.add(pool.submit(() -> { try { for(int i=0;i<31;i++) reload.invoke(loader,new Object[]{null}); } catch(Exception e) { throw new RuntimeException(e); } }));
            for(int t=0;t<15;t++) overlap.add(pool.submit(() -> { try { for(int i=0;i<31;i++) if(load.invoke(loader,new Object[]{null})==null) throw new AssertionError(); } catch(Exception e) { throw new RuntimeException(e); } }));
            for(Future<?> f:overlap) { f.get(20,TimeUnit.SECONDS); check(true,"overlapping reload/load completed"); } loads+=15*31;
        } finally { pool.shutdownNow(); check(pool.awaitTermination(10,TimeUnit.SECONDS),"workers terminated"); }
    }
    public static final class Absent { public Map<?,?> cache; public boolean unrelated=true; }
    public static final class WrongType { public Map<?,?> cache; public String stellar_core$cacheLoaded="unchanged"; }
    private static void optional() {
        Absent absent=new Absent(); StartupFastHelper.resetModifierCacheLoaded(absent); StartupFastHelper.repairModifierCacheState(absent); check(absent.unrelated,"absent Mixin does not reset arbitrary booleans");
        WrongType wrong=new WrongType(); StartupFastHelper.resetModifierCacheLoaded(wrong); check(wrong.stellar_core$cacheLoaded.equals("unchanged"),"boolean type checked");
        StartupFastHelper.resetModifierCacheLoaded(null); StartupFastHelper.repairModifierCacheState(null); check(true,"optional null safe");
    }
    public static void main(String[] args) throws Exception {
        Path root=Paths.get(args[0]);
        ClassNode broken=fixture(root,"func_110549_a"); injectHead(broken); Object loader=instance(bytes(broken)); Field f=flag(loader); f.setBoolean(loader,true); loader.getClass().getMethod("func_110549_a",loader.getClass().getClassLoader().loadClass(MANAGER.replace('/','.'))).invoke(loader,new Object[]{null});
        try { loader.getClass().getMethod("loadModel",loader.getClass().getClassLoader().loadClass(LOCATION.replace('/','.'))).invoke(loader,new Object[]{null}); throw new AssertionError("unpatched failure missing"); } catch(InvocationTargetException expected) { check(expected.getCause() instanceof NullPointerException,"original StellarCore stale flag reproduces exact NPE"); }
        for(String name:new String[] {"func_110549_a","onResourceManagerReload"}) for(boolean first:new boolean[] {true,false}) sequence(root,name,first);
        optional(); System.out.println("PASS "+checks+" Wave20-X2 checks; concurrent model loads="+loads+"; threads=16; exceptions=0; naming modes=2; transformer orders=2; BasicVerifier methods="+methods+"; JVM -Xverify:all");
    }
}
