import java.awt.image.BufferedImage;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public final class HotspotTest {
    static volatile Object sink;
    public static void main(String[] args) throws Exception {
        try (URLClassLoader before = new URLClassLoader(new URL[]{Paths.get(args[0]).toUri().toURL()}, null);
             URLClassLoader after = new URLClassLoader(new URL[]{Paths.get(args[1]).toUri().toURL()}, null)) {
            String base = "hellfirepvp.astralsorcery.client.util.image.";
            Class<?> a = before.loadClass(base + "MMCQ$VBox"), b = after.loadClass(base + "MMCQ$VBox");
            Constructor<?> ca = a.getConstructor(int.class,int.class,int.class,int.class,int.class,int.class,int[].class);
            Constructor<?> cb = b.getConstructor(int.class,int.class,int.class,int.class,int.class,int.class,int[].class);
            Method ma = a.getMethod("avg",boolean.class), mb = b.getMethod("avg",boolean.class);
            Random random = new Random(11225); Object[] left = new Object[256], right = new Object[256];
            for (int n=0;n<left.length;n++) {
                int[] histo = new int[32768];
                for(int j=0;j<8+(n%128);j++) histo[random.nextInt(histo.length)] = random.nextInt(5000);
                left[n]=ca.newInstance(0,31,0,31,0,31,histo);
                right[n]=cb.newInstance(0,31,0,31,0,31,histo);
                if(!Arrays.equals((int[])ma.invoke(left[n],true),(int[])mb.invoke(right[n],true))) throw new AssertionError("avg mismatch");
            }
            Method colorA=before.loadClass(base+"ColorThief").getMethod("getColor",BufferedImage.class);
            Method colorB=after.loadClass(base+"ColorThief").getMethod("getColor",BufferedImage.class);
            for(int n=0;n<128;n++) {
                BufferedImage image=new BufferedImage(16+(n%3)*16,16,BufferedImage.TYPE_4BYTE_ABGR);
                for(int y=0;y<16;y++) for(int x=0;x<image.getWidth();x++) image.setRGB(x,y,random.nextInt());
                if(!Arrays.equals((int[])colorA.invoke(null,image),(int[])colorB.invoke(null,image))) throw new AssertionError("ColorThief mismatch");
            }
            for(int pass=0;pass<2;pass++) for(int n=0;n<left.length;n++) { ma.invoke(left[n],true); mb.invoke(right[n],true); }
            long t=System.nanoTime(); for(int n=0;n<left.length;n++) sink=ma.invoke(left[n],true); long old=System.nanoTime()-t;
            t=System.nanoTime(); for(int n=0;n<right.length;n++) sink=mb.invoke(right[n],true); long now=System.nanoTime()-t;
            System.out.printf(Locale.ROOT,"PASS Astral actual VBox/ColorThief differential 384 cases; avg benchmark %.3f -> %.3f ms (%.2fx)%n",old/1e6,now/1e6,(double)old/now);
        }
        pump(args[2], args[3]);
    }
    static void pump(String before, String after) throws Exception {
        Class<?> old=isolate(before), patched=isolate(after);
        Method a=old.getDeclaredMethod("gc112$pumpWindow"), b=patched.getDeclaredMethod("gc112$pumpWindow"); a.setAccessible(true); b.setAccessible(true);
        net.minecraftforge.fml.client.FMLClientHandler.calls=0;
        long t=System.nanoTime(); for(int i=0;i<20000;i++) a.invoke(null); long oldTime=System.nanoTime()-t;
        int all=net.minecraftforge.fml.client.FMLClientHandler.calls;
        net.minecraftforge.fml.client.FMLClientHandler.calls=0;
        t=System.nanoTime(); for(int i=0;i<20000;i++) b.invoke(null); long newTime=System.nanoTime()-t;
        int throttled=net.minecraftforge.fml.client.FMLClientHandler.calls;
        if(all!=20000 || throttled<1 || throttled>100) throw new AssertionError("pump gate "+all+"/"+throttled);
        Field due=patched.getDeclaredField("gc112$nextWindowPump"); due.setAccessible(true); due.setLong(null,System.nanoTime()-1); b.invoke(null);
        if(net.minecraftforge.fml.client.FMLClientHandler.calls!=throttled+1) throw new AssertionError("pump did not resume");
        System.out.printf(Locale.ROOT,"PASS actual window pump JVM verification, first call and deadline resume; 20000 calls: %d -> %d dispatches; stub benchmark %.3f -> %.3f ms (NOT native startup timing)%n",all,throttled,oldTime/1e6,newTime/1e6);
    }
    static Class<?> isolate(String path) throws Exception {
        ClassNode original=new ClassNode();
        try(JarFile jar=new JarFile(path)) { new ClassReader(jar.getInputStream(jar.getJarEntry("slimeknights/tconstruct/smeltery/TinkerSmeltery.class"))).accept(original,0); }
        ClassNode c=new ClassNode(); c.version=52; c.access=Opcodes.ACC_PUBLIC; c.name=original.name; c.superName="java/lang/Object";
        for(MethodNode m:original.methods) if(m.name.equals("gc112$pumpWindow")) c.methods.add(m);
        for(FieldNode f:original.fields) if(f.name.equals("gc112$nextWindowPump")) c.fields.add(f);
        ClassWriter w=new ClassWriter(0); c.accept(w); final byte[] bytes=w.toByteArray();
        return new ClassLoader(HotspotTest.class.getClassLoader()) { Class<?> define(){ return defineClass(null,bytes,0,bytes.length); } }.define();
    }
}
