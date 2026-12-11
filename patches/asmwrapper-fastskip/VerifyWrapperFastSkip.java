import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.net.*;
import java.util.*;
import java.util.zip.*;
import com.google.common.collect.Multimap;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraftforge.fml.common.asm.WrapperFastSkip;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Executes signed transformer classes directly; no Launch or Minecraft entry point. */
public final class VerifyWrapperFastSkip implements Opcodes {
    static final String INV = "invtweaks.forge.asm.ContainerTransformer";
    static final String MIX = "com.enderio.core.common.transform.SimpleMixinPatcher";
    static volatile int sink;
    static int mismatches, exceptions, fixtures;
    static final Set<String> exceptionInputs = new TreeSet<String>();
    static Field field(Class<?> owner, String name) throws Exception {
        Field f = owner.getDeclaredField(name); f.setAccessible(true); return f;
    }
    static byte[] read(InputStream input) throws IOException {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[8192]; for (int n; (n = in.read(b)) != -1;) out.write(b, 0, n); return out.toByteArray();
        }
    }
    static final class Sample {
        final String name, transformed;
        final byte[] bytes;
        Sample(byte[] bytes, Map<String,String> mappings) {
            this.bytes = bytes; String internal = new ClassReader(bytes).getClassName();
            name = internal.replace('/', '.');
            String mapped = mappings.get(internal); transformed = (mapped == null ? internal : mapped).replace('/', '.');
        }
    }
    static final class Definitions extends ClassLoader {
        Definitions() { super(VerifyWrapperFastSkip.class.getClassLoader()); }
        Class<?> define(byte[] b) { return defineClass(null, b, 0, b.length); }
    }
    static IClassTransformer wrapper(IClassTransformer parent) throws Exception {
        String owner = "net/minecraftforge/fml/common/asm/ASMTransformerWrapper$TransformerWrapper";
        ClassWriter w = new ClassWriter(0);
        w.visit(V1_8, ACC_PUBLIC, "verify/Wrapper" + parent.getClass().getSimpleName(), null, owner, null);
        for (String name : new String[]{"getParentClass", "getCoreMod"}) {
            MethodVisitor m = w.visitMethod(ACC_PROTECTED, name, "()Ljava/lang/String;", null, null);
            m.visitCode(); m.visitLdcInsn(parent.getClass().getName()); m.visitInsn(ARETURN); m.visitMaxs(1, 1); m.visitEnd();
        }
        w.visitEnd(); Class<?> type = new Definitions().define(w.toByteArray());
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe"); Object unsafe = field(unsafeType, "theUnsafe").get(null);
        Object object = unsafeType.getMethod("allocateInstance", Class.class).invoke(unsafe, type);
        field(type.getSuperclass(), "parent").set(object, parent);
        return (IClassTransformer) object;
    }
    static Object outcome(IClassTransformer transformer, Sample sample) {
        try { return transformer.transform(sample.name, sample.transformed, sample.bytes); }
        catch (Throwable failure) {
            while (failure.getCause() != null) failure = failure.getCause();
            return failure.getClass().getName() + ":" + failure.getMessage();
        }
    }
    static void compare(IClassTransformer original, IClassTransformer patched, Sample sample) {
        Object a = outcome(original, sample), b = outcome(patched, sample);
        if (a instanceof String) { exceptions++; exceptionInputs.add(original.getClass().getName()+" :: "+sample.name+" :: "+a); }
        boolean same = a instanceof byte[] && b instanceof byte[] ? Arrays.equals((byte[])a,(byte[])b) : Objects.equals(a,b);
        if (!same) { mismatches++; if (mismatches <= 5) System.out.println("MISMATCH " + sample.name + " " + a + " / " + b); }
    }
    static byte[] fixture(String name, String annotation, boolean iface, String implemented, boolean method) {
        ClassWriter w = new ClassWriter(0);
        w.visit(V1_8, ACC_PUBLIC | (iface ? ACC_INTERFACE | ACC_ABSTRACT : ACC_SUPER), name, null, "java/lang/Object",
                implemented == null ? null : new String[]{implemented});
        if (annotation != null) w.visitAnnotation(annotation, true).visitEnd();
        if (method) {
            MethodVisitor m = w.visitMethod(ACC_PUBLIC, "mixedMethod", "()I", null, null);
            m.visitCode(); m.visitIntInsn(BIPUSH,42); m.visitInsn(IRETURN); m.visitMaxs(1,1); m.visitEnd();
        }
        w.visitEnd(); return w.toByteArray();
    }
    static void mixinAnnotations(AnnotationNode annotation, Set<Object> mixins, Constructor<?> ctor, String source) throws Exception {
        if (annotation.desc.endsWith("/SimpleMixin;") && annotation.values != null) {
            for (int i=0;i<annotation.values.size();i+=2) if ("value".equals(annotation.values.get(i))) {
                Object value = annotation.values.get(i+1);
                if (value instanceof Type) mixins.add(ctor.newInstance(source, ((Type)value).getClassName()));
            }
        }
        if (annotation.values != null) for (int i=1;i<annotation.values.size();i+=2) {
            Object value = annotation.values.get(i);
            if (value instanceof List<?>) for (Object child : (List<?>)value)
                if (child instanceof AnnotationNode) mixinAnnotations((AnnotationNode)child,mixins,ctor,source);
        }
    }
    static double time(List<Sample> samples, IClassTransformer transformer) {
        long start = System.nanoTime();
        for (Sample sample : samples) { Object result = outcome(transformer,sample); sink += result instanceof byte[] ? ((byte[])result).length : result.hashCode(); }
        return (System.nanoTime()-start)/1000000.0;
    }
    static String mapped(Map<String,String> mappings, String name) {
        return name == null ? null : mappings.containsKey(name) ? mappings.get(name) : name;
    }
    /** Header resources resolve frame hierarchies without loading game classes. */
    static void resources(final List<Sample> samples, Map<String,String> mappings, Path work) throws Exception {
        final Map<String,byte[]> headers = new HashMap<String,byte[]>();
        for (Sample sample : samples) {
            ClassReader reader = new ClassReader(sample.bytes);
            String name = mapped(mappings, reader.getClassName());
            String[] interfaces = reader.getInterfaces();
            for (int i=0;i<interfaces.length;i++) interfaces[i] = mapped(mappings,interfaces[i]);
            ClassWriter writer = new ClassWriter(0);
            writer.visit(V1_8,reader.getAccess(),name,null,mapped(mappings,reader.getSuperName()),interfaces);
            writer.visitEnd(); headers.put(name+".class",writer.toByteArray());
            headers.put(reader.getClassName()+".class",writer.toByteArray());
        }
        net.minecraft.launchwrapper.LaunchClassLoader loader = new net.minecraft.launchwrapper.LaunchClassLoader(
                VerifyWrapperFastSkip.class.getClassLoader()) {
            @Override public URL getResource(final String name) {
                byte[] header = headers.get(name);
                if (header == null) {
                    URL actual=VerifyWrapperFastSkip.class.getClassLoader().getResource(name);
                    if(actual==null || !name.endsWith(".class")) return actual;
                    try {
                        ClassReader reader=new ClassReader(read(actual.openStream()));
                        ClassWriter writer=new ClassWriter(0);
                        writer.visit(V1_8,reader.getAccess(),reader.getClassName(),null,reader.getSuperName(),reader.getInterfaces());
                        writer.visitEnd();header=writer.toByteArray();headers.put(name,header);
                    } catch(IOException failure) { return actual; }
                }
                final byte[] bytes=header;
                try {
                    return new URL(null,"header:"+name,new URLStreamHandler() {
                        protected URLConnection openConnection(URL url) {
                            return new URLConnection(url) {
                                public void connect() {}
                                public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
                            };
                        }
                    });
                } catch (MalformedURLException impossible) { throw new AssertionError(impossible); }
            }
            @Override public byte[] getClassBytes(String name) throws IOException {
                URL resource=getResource(name.replace('.','/')+".class");
                return resource==null ? null : read(resource.openStream());
            }
        };
        field(Class.forName("net.minecraft.launchwrapper.Launch"),"classLoader").set(null,loader);
        Class<?> remapperType=Class.forName("net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper");
        Object remapper=remapperType.getField("INSTANCE").get(null);
        remapperType.getMethod("setup",File.class,net.minecraft.launchwrapper.LaunchClassLoader.class,String.class,boolean.class)
                .invoke(remapper,work.toFile(),loader,"/deobf_data-1.12.2.tsrg",true);
    }
    static void sameState(IClassTransformer a, IClassTransformer b) throws Exception {
        for (String name : new String[]{"capturedSources","interfaceTargets"}) {
            Object x=field(a.getClass(),name).get(a), y=field(b.getClass(),name).get(b);
            if (x instanceof Map<?,?>) {
                Map<?,?> left=(Map<?,?>)x, right=(Map<?,?>)y;
                if (!left.keySet().equals(right.keySet())) throw new AssertionError("source keys");
                for (Object key:left.keySet()) if (!Arrays.equals((byte[])left.get(key),(byte[])right.get(key))) throw new AssertionError("source bytes");
            } else if (!x.equals(y)) throw new AssertionError("interface targets");
        }
    }
    public static void main(String[] args) throws Exception {
        Map<String,Object> blackboard = new HashMap<String,Object>();
        blackboard.put("fml.deobfuscatedEnvironment", Boolean.FALSE);
        field(Class.forName("net.minecraft.launchwrapper.Launch"), "blackboard").set(null, blackboard);
        Map<String,String> mappings = new HashMap<String,String>();
        for (String line:Files.readAllLines(Paths.get(args[1]),StandardCharsets.UTF_8)) {
            if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0))) { String[] pair=line.split(" "); if(pair.length>=2) mappings.put(pair[0],pair[1]); }
        }
        List<Sample> samples=new ArrayList<Sample>();
        try(ZipFile z=new ZipFile(args[0])) { for(Enumeration<? extends ZipEntry> e=z.entries();e.hasMoreElements();) samples.add(new Sample(read(z.getInputStream(e.nextElement())),mappings)); }
        int real=samples.size();
        resources(samples,mappings,Paths.get(args[0]).getParent());
        Class<?> pluginType=Class.forName("com.enderio.core.common.transform.EnderCorePlugin");
        Object plugin=pluginType.getConstructor().newInstance();
        @SuppressWarnings("unchecked") Set<Object> mixins=(Set<Object>)field(pluginType,"mixins").get(plugin);
        Class<?> mixinType=Class.forName("com.enderio.core.common.transform.EnderCorePlugin$MixinData");
        Constructor<?> ctor=mixinType.getDeclaredConstructor(String.class,String.class);ctor.setAccessible(true);
        for(Sample sample:samples) {
            ClassNode node=new ClassNode(); new ClassReader(sample.bytes).accept(node,ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            if(node.visibleAnnotations!=null) for(AnnotationNode ann:node.visibleAnnotations) mixinAnnotations(ann,mixins,ctor,sample.transformed);
        }
        int realMixins=mixins.size();
        mixins.add(ctor.newInstance("fixture.Source","fixture.Target"));
        List<Sample> extra=new ArrayList<Sample>();
        extra.add(new Sample(fixture("fixture/Source",null,false,null,true),mappings));
        extra.add(new Sample(fixture("fixture/Target",null,true,null,false),mappings));
        extra.add(new Sample(fixture("fixture/Implementation",null,false,"fixture/Target",false),mappings));
        for(String ann:new String[]{"ChestContainer","InventoryContainer","IgnoreContainer"}) extra.add(new Sample(fixture("fixture/"+ann,"Linvtweaks/api/container/"+ann+";",false,null,false),mappings));
        IClassTransformer invA=(IClassTransformer)Class.forName(INV).getConstructor().newInstance();
        IClassTransformer invB=(IClassTransformer)Class.forName(INV).getConstructor().newInstance();
        IClassTransformer mixA=(IClassTransformer)Class.forName(MIX).getConstructor().newInstance();
        IClassTransformer mixB=(IClassTransformer)Class.forName(MIX).getConstructor().newInstance();
        IClassTransformer invWrapper=wrapper(invB), mixWrapper=wrapper(mixB);
        // Pre-capture actual source data and learn actual interface targets just as production does.
        for(Object mixin:mixins) {
            String source=(String)field(mixinType,"source").get(mixin);
            for(Sample sample:samples) if(source.equals(sample.transformed)) compare(mixA,mixWrapper,sample);
        }
        for(Sample sample:extra) {compare(invA,invWrapper,sample);compare(mixA,mixWrapper,sample);fixtures++;}
        for(Sample sample:samples) {compare(invA,invWrapper,sample);compare(mixA,mixWrapper,sample);}
        sameState(mixA,mixB);
        // Live compatibility map mutation must disable the guard, even without a size change.
        @SuppressWarnings("unchecked") Map<Object,Object> config=(Map<Object,Object>)field(invA.getClass(),"configClasses").get(null);
        @SuppressWarnings("unchecked") Map<Object,Object> standard=(Map<Object,Object>)field(invA.getClass(),"standardClasses").get(null);
        Object info=standard.values().iterator().next(); config.put("fixture.DynamicA",info);
        config.remove("fixture.DynamicA");config.put("fixture.DynamicB",info);
        Sample dynamic=new Sample(fixture("fixture/DynamicB",null,false,null,false),mappings);
        if(WrapperFastSkip.shouldSkip(invB,dynamic.transformed,dynamic.bytes))throw new AssertionError("live config");
        compare(invA,invWrapper,dynamic);config.remove("fixture.DynamicB");fixtures++;
        // Unknown transformers and null bytes always delegate.
        if(WrapperFastSkip.shouldSkip(new Object(),"fixture.Plain",dynamic.bytes)||WrapperFastSkip.shouldSkip(invB,"fixture.Plain",null))throw new AssertionError("fail open");
        int invSkip=0,mixSkip=0;
        for(Sample sample:samples){if(WrapperFastSkip.shouldSkip(invB,sample.transformed,sample.bytes))invSkip++;if(WrapperFastSkip.shouldSkip(mixB,sample.transformed,sample.bytes))mixSkip++;}
        for(int i=0;i<Math.min(512,samples.size());i++){outcome(invWrapper,samples.get(i));outcome(mixWrapper,samples.get(i));}
        double invOld=time(samples,invA),invNew=time(samples,invWrapper),mixOld=time(samples,mixA),mixNew=time(samples,mixWrapper);
        sameState(mixA,mixB);
        if(mismatches!=0)throw new AssertionError("mismatches="+mismatches);
        String json=String.format(Locale.ROOT,"{\"real_classes\":%d,\"fixtures\":%d,\"real_mixins\":%d,\"mismatches\":%d,\"matched_exceptions\":%d,\"invtweaks\":{\"skipped\":%d,\"skip_percent\":%.6f,\"original_ms\":%.6f,\"patched_ms\":%.6f,\"speedup\":%.6f},\"endercore\":{\"skipped\":%d,\"skip_percent\":%.6f,\"original_ms\":%.6f,\"patched_ms\":%.6f,\"speedup\":%.6f}}",real,fixtures,realMixins,mismatches,exceptions,invSkip,100.0*invSkip/real,invOld,invNew,invOld/invNew,mixSkip,100.0*mixSkip/real,mixOld,mixNew,mixOld/mixNew);
        Files.write(Paths.get(args[2]),json.getBytes(StandardCharsets.UTF_8));System.out.println(json);
        Files.write(Paths.get(args[2]+".exceptions.txt"),exceptionInputs,StandardCharsets.UTF_8);
    }
}
