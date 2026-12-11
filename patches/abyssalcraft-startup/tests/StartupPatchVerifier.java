import greedycraft.abyssalcraft.SupporterList;
import greedycraft.abyssalcraft.SupporterListPlugin;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.Manifest;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.objectweb.asm.util.CheckClassAdapter;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceMethodVisitor;

/** Executes production method bodies in isolated classes, never a game entry point. */
public final class StartupPatchVerifier implements Opcodes {
    private static final String OFFLINE = "cleanroom.cache.offline";
    private static final String NECRO = "com.shinoow.abyssalcraft.common.handlers.InternalNecroDataHandler";
    private static final String INIT = "com.shinoow.abyssalcraft.init.InitHandler";
    private static final String INTEGRATION = "com.shinoow.acintegration.ACIntegration";
    private static final String PATREON = "xaero.patreon.Patreon6";
    private static final String WORLD = "xaero.map.misc.Internet";
    private static final String MINI = "xaero.common.misc.Internet";
    private static final String HAMMER = "com.zeitheron.hammercore.client.witty.DaylengthSplashes";
    private static final String CHANCE = "chanceCubes.util.HTTPUtil";
    private static final SupporterListPlugin PATCH = new SupporterListPlugin();
    private static final Map<String, byte[]> ORIGINAL = new LinkedHashMap<>();
    private static final Map<String, byte[]> PATCHED = new LinkedHashMap<>();
    private static Path root, build, mods;
    private static int assertions, verifiedMethods, idempotence, equalityCases;

    public static void main(String[] args) throws Exception {
        root=Paths.get(args[0]); build=Paths.get(args[1]); mods=root.resolve("instance/game/mods");
        Network.install();
        target(NECRO, "AbyssalCraft-1.12.2-1.10.3.jar");
        target(INIT, "AbyssalCraft-1.12.2-1.10.3.jar");
        target(INTEGRATION, "AbyssalCraft Integration-1.12.2-1.11.2.jar");
        target(PATREON, "Xaeros_Minimap_21.10.0.2_Forge_1.12.jar");
        target(MINI, "Xaeros_Minimap_21.10.0.2_Forge_1.12.jar");
        target(WORLD, "XaerosWorldMap_1.14.1_Forge_1.12.jar");
        target(HAMMER, "HammerLib-1.12.2-2.0.6.26.jar");
        target(CHANCE, "ChanceCubes-1.12.2-5.0.2.385.jar");
        check(PATCH.transform("unused", "unused", null)==null, "null input");
        byte[] untouched={1,2,3};
        check(PATCH.transform("unused", "unused", untouched)==untouched, "non-target identity");
        supporterHelper();
        abyssal();
        xaero();
        hammer();
        chance();
        resources();
        ordering();
        System.clearProperty(OFFLINE);
        System.out.println("PASS: "+assertions+" assertions; "+verifiedMethods+" modified methods verified by ASM BasicVerifier");
        System.out.println("PASS: "+idempotence+" actual-class/mapping transforms byte-identical on second application");
        System.out.println("PASS: "+equalityCases+" resource-path differential cases (vanilla + OptiFine; obfuscated/SRG/MCP aliases)");
        System.out.println("PASS: offline 0 HTTP(S) connections for all 8 network target classes; online success/failure retained");
        System.out.println("PASS: no real network, Minecraft entry point, or game classloader launched");
    }

    private static void target(String name,String jar) throws Exception {
        byte[] before=entry(mods.resolve(jar),name.replace('.','/')+".class");
        ORIGINAL.put(name,before);
        PATCHED.put(name,verifyTransform(name,before));
    }

    static byte[] verifyTransform(String name,byte[] before) throws Exception {
        byte[] after=PATCH.transform(name,name,before);
        check(!Arrays.equals(before,after),"target changed: "+name);
        check(Arrays.equals(after,PATCH.transform(name,name,after)),"idempotence: "+name);
        idempotence++;
        new ClassReader(after).accept(new CheckClassAdapter(new ClassWriter(0),false),ClassReader.EXPAND_FRAMES);
        ClassNode a=read(before), b=read(after);
        check(a.version==b.version && a.access==b.access,"class header preserved");
        for (MethodNode method:b.methods) {
            MethodNode old=find(a,method.name,method.desc);
            if (old!=null && text(old).equals(text(method))) continue;
            check(method.name.equals("setupPatreonData") || method.name.equals("getSupporterList")
                    || method.name.equals("checkPatreon") || method.name.equals("checkModVersion")
                    || method.name.equals("getWebFile") || method.name.equals("<clinit>")
                    || method.name.equals("gc112$loadDaylengthSplashes")
                    || method.name.equals("c") || method.name.equals("func_110592_c")
                    || method.name.equals("locationToName"),"only intended method changed: "+method.name);
            if (old!=null) check(old.access==method.access && old.desc.equals(method.desc),"method signature preserved");
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(b.name,method);
            verifiedMethods++;
        }
        Path path=build.resolve("transformed").resolve(name.replace('.','/')+".class");
        Files.createDirectories(path.getParent()); Files.write(path,after);
        return after;
    }

    private static void supporterHelper() throws Exception {
        offline(true); Network.reset(false,"remote");
        int workers=workers();
        for (int i=0;i<20;i++) {
            try { SupporterList.open(new URL("https://fixture/supporters")); throw new AssertionError(); }
            catch (SocketTimeoutException expected) { check(expected.getMessage().equals("Skipped supporter list in offline mode"),"offline reason"); }
        }
        check(Network.connections.get()==0 && workers()==workers,"no offline worker or connection");
        offline(false); Network.reset(false,"remote");
        try (InputStream input=SupporterList.open(new URL("https://fixture/supporters"))) {
            check(new String(readAll(input),StandardCharsets.UTF_8).equals("remote"),"online supporter body");
        }
        check(Network.connections.get()==1 && Network.last.getConnectTimeout()==750
                && Network.last.getReadTimeout()==750 && Network.last.disconnected,"original online deadline I/O");
        Network.reset(true,"");
        try { SupporterList.open(new URL("https://fixture/supporters")); throw new AssertionError(); }
        catch (SocketTimeoutException expected) { check(expected.getMessage().equals("fixture timeout"),"online IOException propagated"); }
        System.clearProperty(OFFLINE); Network.reset(false,"unset property");
        try (InputStream input=SupporterList.open(new URL("https://fixture/supporters"))) { check(input.read()=='u',"property absent keeps online"); }
    }

    private static void abyssal() throws Exception {
        for (String name:new String[]{INIT,INTEGRATION,NECRO}) {
            String failed=abyssalRun(name,false,false,true);
            String skipped=abyssalRun(name,true,true,false);
            check(failed.equals(skipped),"Abyssal original fallback: "+name);
            check(skipped.contains("Gentlemangamer2015"),"local supporter retained");
            String original=abyssalRun(name,false,false,false);
            check(original.equals(abyssalRun(name,true,false,false)),"Abyssal online equivalence: "+name);
            check(original.contains("remote"),"remote supporter path executed");
        }
    }

    private static String abyssalRun(String name,boolean patched,boolean skip,boolean failure) throws Exception {
        offline(skip); Network.reset(failure,name.equals(NECRO)?"{\"name\":\"remote\"}":"remote-supporter\n");
        com.shinoow.abyssalcraft.client.gui.necronomicon.GuiNecronomicon.result=null;
        byte[] body=project((patched?PATCHED:ORIGINAL).get(name),
                name.equals(NECRO)?"setupPatreonData":"getSupporterList");
        try (Isolated loader=new Isolated(Collections.singletonMap(name,body))) {
            Class<?> type=loader.loadClass(name); Object value=type.getConstructor().newInstance();
            Object result=invoke(type,value,name.equals(NECRO)?"setupPatreonData":"getSupporterList",new Class<?>[0]);
            check(Network.connections.get()==(skip?0:1),"Abyssal connection count");
            return name.equals(NECRO)?com.shinoow.abyssalcraft.client.gui.necronomicon.GuiNecronomicon.result:(String)result;
        }
    }

    private static void xaero() throws Exception {
        check(patreonRun(false,false,true).equals(patreonRun(true,true,false)),"Patreon failure state exact");
        check(patreonRun(false,false,false).equals(patreonRun(true,false,false)),"Patreon online state exact");
        for (boolean world:new boolean[]{false,true}) {
            check(versionRun(world,false,false,true).equals(versionRun(world,true,true,false)),"version offline failure state");
            check(versionRun(world,false,false,false).equals(versionRun(world,true,false,false)),"version online state");
        }
    }

    @SuppressWarnings({"rawtypes","unchecked"})
    private static String patreonRun(boolean patched,boolean skip,boolean failure) throws Exception {
        offline(skip); Network.reset(failure,"PATREON5\ntester\nLAYOUTS\nremote-layout\nMinimap\tMinimap\turl\tv\n");
        try (Isolated loader=new Isolated(Collections.singletonMap(PATREON,patreonProjection(patched)))) {
            Class<?> type=Class.forName(PATREON,true,loader);
            Map patrons=(Map)type.getField("patrons").get(null), maps=(Map)type.getField("mods").get(null);
            patrons.put(99,new ArrayList<String>()); maps.put("seed",null);
            type.getField("patronPledge").setInt(null,7);
            quiet(() -> invoke(type,null,"checkPatreon",new Class<?>[0]));
            check(Network.connections.get()==(skip?0:1),"Patreon connection count");
            check(type.getField("loaded").getBoolean(null),"loaded after offline/failure");
            check(type.getField("settingsLoads").getInt(null)==1,"cape settings loaded once");
            String snapshot=patrons+"|"+maps.keySet()+"|"+type.getField("patronPledge").get(null)
                    +"|"+type.getField("updateLocation").get(null)+"|"+type.getField("showCapes").get(null);
            if (skip) {
                maps.put("after-loaded",null); invoke(type,null,"checkPatreon",new Class<?>[0]);
                check(maps.containsKey("after-loaded") && type.getField("settingsLoads").getInt(null)==1,"loaded early return preserved");
                AtomicInteger acquired=new AtomicInteger();
                Thread monitor=new Thread(() -> { synchronized(patrons) { acquired.incrementAndGet(); } });
                monitor.setDaemon(true); monitor.start(); monitor.join(1000);
                check(acquired.get()==1,"Patreon monitor released");
            }
            return snapshot;
        }
    }

    private static byte[] patreonProjection(boolean patched) {
        ClassNode type=read(project((patched?PATCHED:ORIGINAL).get(PATREON),"checkPatreon","<clinit>"));
        type.fields.add(new FieldNode(ACC_PUBLIC|ACC_STATIC,"settingsLoads","I",null,null));
        MethodNode settings=new MethodNode(ACC_PUBLIC|ACC_STATIC,"loadSettings","()V",null,null);
        settings.instructions.add(new FieldInsnNode(GETSTATIC,type.name,"settingsLoads","I"));
        settings.instructions.add(new InsnNode(ICONST_1)); settings.instructions.add(new InsnNode(IADD));
        settings.instructions.add(new FieldInsnNode(PUTSTATIC,type.name,"settingsLoads","I"));
        settings.instructions.add(new InsnNode(ICONST_0));
        settings.instructions.add(new FieldInsnNode(PUTSTATIC,type.name,"showCapes","Z"));
        settings.instructions.add(new InsnNode(RETURN)); type.methods.add(settings);
        return write(type);
    }

    private static String versionRun(boolean world,boolean patched,boolean skip,boolean failure) throws Exception {
        String name=world?WORLD:MINI; offline(skip); Network.reset(failure,world?"42\n1_1\n":"remote-message\n42\n1_1\n");
        xaero.map.WorldMap.isOutdated=true; xaero.map.WorldMap.newestUpdateID=99;
        xaero.map.WorldMap.latestVersion=null; xaero.map.WorldMap.latestVersionMD5=null;
        Map<String,byte[]> defs=new HashMap<>(); defs.put(PATREON,patreonProjection(false));
        defs.put(name,project((patched?PATCHED:ORIGINAL).get(name),"checkModVersion","<clinit>"));
        try (Isolated loader=new Isolated(defs)) {
            Class<?> type=loader.loadClass(name); Mini mini=new Mini();
            quiet(() -> invoke(type,null,"checkModVersion",world?new Class<?>[0]:new Class<?>[]{xaero.common.IXaeroMinimap.class},
                    world?new Object[0]:new Object[]{mini}));
            check(Network.connections.get()==(skip?0:1),"version connection count");
            if (skip && !world) check(mini.urls==0,"offline avoids even URL getter");
            return world?xaero.map.WorldMap.isOutdated+"|"+xaero.map.WorldMap.newestUpdateID+"|"+xaero.map.WorldMap.latestVersion:mini.toString();
        }
    }

    private static final class Mini implements xaero.common.IXaeroMinimap {
        boolean outdated=true; int newest=99,urls; String message="seed",latest,md5;
        public String getVersionsURL(){urls++;return "https://fixture/minimap";}
        public String getVersionID(){return "1_1";}
        public void setMessage(String value){message=value;}
        public void setNewestUpdateID(int value){newest=value;} public int getNewestUpdateID(){return newest;}
        public void setOutdated(boolean value){outdated=value;} public void setLatestVersion(String value){latest=value;}
        public void setLatestVersionMD5(String value){md5=value;}
        public xaero.common.gui.widget.WidgetLoadingHandler getWidgetLoader(){return new xaero.common.gui.widget.WidgetLoadingHandler();}
        public String toString(){return outdated+"|"+newest+"|"+message+"|"+latest+"|"+md5;}
    }

    private static void hammer() throws Exception {
        Object fallback=hammerRun(false,false,true);
        Object offline=hammerRun(true,true,false);
        check(fallback.equals(offline),"Hammer actual internal fallback exact");
        check(!((Map<?,?>)offline).isEmpty(),"Hammer internal splashes initialized");
        Object remote=hammerRun(false,false,false);
        check(remote.equals(hammerRun(true,false,false)),"Hammer actual online download exact");
        check(remote.toString().contains("remote-only"),"Hammer remote data honored");
    }

    private static Object hammerRun(boolean patched,boolean skip,boolean failure) throws Exception {
        offline(skip); Network.reset(failure,"{\"01.01\":[\"remote-only\"],\"31.12\":\"remote-year-end\"}");
        try (Isolated loader=new Isolated(Collections.singletonMap(HAMMER,(patched?PATCHED:ORIGINAL).get(HAMMER)),
                mods.resolve("HammerLib-1.12.2-2.0.6.26.jar"))) {
            final Class<?>[] result=new Class<?>[1]; quiet(() -> result[0]=Class.forName(HAMMER,true,loader));
            Field field=result[0].getDeclaredField("DAYLENGTH_SPLASHES"); field.setAccessible(true);
            check(Network.connections.get()==(skip?0:1),"Hammer connection count");
            check(result[0].getField("DATE_PARSER").get(null)!=null && result[0].getField("SELECT_RNG").get(null)!=null,"Hammer required static fields");
            return new TreeMap<Object,Object>((Map<?,?>)field.get(null));
        }
    }

    private static void chance() throws Exception {
        for (String method:new String[]{"GET","POST"}) {
            check(chanceRun(false,false,false,method).equals(chanceRun(true,false,false,method)),"Chance online "+method);
            check(chanceRun(true,true,false,method).equals("[]"),"Chance quiet offline empty remote rewards");
            check(chanceRun(false,false,true,method).equals("java.net.SocketTimeoutException"),"Chance original failure exception");
        }
        byte[] loader=entry(mods.resolve("ChanceCubes-1.12.2-5.0.2.385.jar"),"chanceCubes/config/CustomRewardsLoader.class");
        byte[] patched=PATCH.transform("chanceCubes.config.CustomRewardsLoader","chanceCubes.config.CustomRewardsLoader",loader);
        check(!Arrays.equals(loader,patched) && Arrays.equals(patched,PATCH.transform(
                "chanceCubes.config.CustomRewardsLoader","chanceCubes.config.CustomRewardsLoader",patched)),
                "Chance remote-section guard is present and idempotent");
        MethodNode guarded=find(read(patched),"loadCustomRewards","()V");
        new Analyzer<BasicValue>(new BasicVerifier()).analyze("chanceCubes/config/CustomRewardsLoader",guarded);
        MethodNode method=find(read(loader),"loadCustomRewards","()V"); boolean catches=false;
        for(AbstractInsnNode insn:method.instructions) {
            if (!(insn instanceof MethodInsnNode) || !((MethodInsnNode)insn).name.equals("getWebFile")) continue;
            int index=method.instructions.indexOf(insn);
            for(TryCatchBlockNode block:method.tryCatchBlocks) {
                if ("java/lang/Exception".equals(block.type) && method.instructions.indexOf(block.start)<index
                        && index<method.instructions.indexOf(block.end)) catches=true;
            }
        }
        check(catches,"Chance actual loader catches offline exception after local rewards");
    }

    private static String chanceRun(boolean patched,boolean skip,boolean failure,String request) throws Exception {
        offline(skip); Network.reset(failure,"{\"remote\":true}");
        try (Isolated loader=new Isolated(Collections.singletonMap(CHANCE,(patched?PATCHED:ORIGINAL).get(CHANCE)),
                mods.resolve("ChanceCubes-1.12.2-5.0.2.385.jar"))) {
            Class<?> type=loader.loadClass(CHANCE),entry=loader.loadClass("chanceCubes.util.CustomEntry");
            Object params=Array.newInstance(entry,1);
            Array.set(params,0,entry.getConstructor(Object.class,Object.class).newInstance("a","b"));
            try {
                Object result=invoke(type,null,"getWebFile",new Class<?>[]{String.class,String.class,params.getClass()},request,"https://fixture/chance",params);
                if(skip) {check(patched && result.toString().equals("[]"),"Chance offline no remote rewards");return result.toString();}
                check(!failure,"Chance expected success");
                check(Network.last.getReadTimeout()==5000 && Network.last.getRequestMethod().equals(request),"Chance HTTP behavior");
                check(request.equals("GET") || Network.last.output.toString("UTF-8").equals("a=b"),"Chance POST payload");
                return result.toString();
            } catch (SocketTimeoutException expected) { return expected.getClass().getName(); }
            finally { check(Network.connections.get()==(skip?0:1),"Chance connection count"); }
        }
    }

    private static void resources() throws Exception {
        byte[] vanilla=entry(root.resolve("instance/versions/1.12.2/1.12.2.jar"),"ced.class");
        byte[] rl=entry(root.resolve("instance/versions/1.12.2/1.12.2.jar"),"nf.class");
        for (byte[] source:new byte[][]{vanilla,Files.readAllBytes(build.resolve("optifine.class"))}) {
            for(int mapping=0;mapping<4;mapping++) {
                String[] names=mapping==0?new String[]{"ced","nf","c","b","a"}:new String[]{
                    "net.minecraft.client.resources.AbstractResourcePack","net.minecraft.util.ResourceLocation",
                    mapping==1?"func_110592_c":"locationToName",
                    mapping==1?"func_110624_b":mapping==2?"getNamespace":"getResourceDomain",
                    mapping==1?"func_110623_a":mapping==2?"getPath":"getResourcePath"};
                Remapper remapper=resourceRemapper(names);
                byte[] original=remap(source,remapper),resource=remap(rl,remapper);
                byte[] patched=verifyTransform(names[0],original);
                MethodNode fast=find(read(patched),names[2],"(L"+names[1].replace('.','/')+";)Ljava/lang/String;");
                check(!text(fast).contains("java/lang/String.format") && text(fast).contains("java/lang/StringBuilder"),"Formatter removed");
                comparePaths(original,patched,resource,names);
            }
        }
    }

    private static void comparePaths(byte[] original,byte[] patched,byte[] resource,String[] names) throws Exception {
        Map<String,byte[]> defs=new HashMap<>(); defs.put(names[1],resource);
        defs.put("OriginalPack",renameProjection(original,names[2],"OriginalPack"));
        defs.put("PatchedPack",renameProjection(patched,names[2],"PatchedPack"));
        defs.put("EdgeLocation",edgeLocation(names));
        try(Isolated loader=new Isolated(defs)) {
            Class<?> location=loader.loadClass(names[1]);
            Constructor<?> constructor=location.getConstructor(String.class,String.class);
            Constructor<?> edge=loader.loadClass("EdgeLocation").getConstructor(String.class,String.class);
            Method a=loader.loadClass("OriginalPack").getDeclaredMethod(names[2],location); a.setAccessible(true);
            Method b=loader.loadClass("PatchedPack").getDeclaredMethod(names[2],location); b.setAccessible(true);
            String[] values={"minecraft","","a/b","../x","a:b","%s/%n"," space ","UPPER","中文","\u0000","\n","/","x\\y","😀",null};
            for(String ns:values) for(String path:values) {
                if(path!=null) { samePath(a,b,constructor.newInstance(ns,path)); }
                samePath(a,b,edge.newInstance(ns,path));
            }
            check(exception(a,null).equals(exception(b,null)),"null ResourceLocation NPE retained"); equalityCases++;
        }
    }

    private static void samePath(Method a,Method b,Object value) throws Exception {
        check(Objects.equals(a.invoke(null,value),b.invoke(null,value)),"exact resource string"); equalityCases++;
    }

    private static String exception(Method method,Object value) throws Exception {
        try {method.invoke(null,value);throw new AssertionError();}
        catch(InvocationTargetException e){return e.getCause().getClass().getName();}
    }

    private static byte[] edgeLocation(String[] names) {
        String parent=names[1].replace('.','/'); ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(V1_8,ACC_PUBLIC,"EdgeLocation",null,parent,null);
        writer.visitField(ACC_PRIVATE,"namespace","Ljava/lang/String;",null,null).visitEnd();
        writer.visitField(ACC_PRIVATE,"path","Ljava/lang/String;",null,null).visitEnd();
        MethodVisitor c=writer.visitMethod(ACC_PUBLIC,"<init>","(Ljava/lang/String;Ljava/lang/String;)V",null,null); c.visitCode();
        c.visitVarInsn(ALOAD,0); c.visitLdcInsn("minecraft"); c.visitLdcInsn("edge");
        c.visitMethodInsn(INVOKESPECIAL,parent,"<init>","(Ljava/lang/String;Ljava/lang/String;)V",false);
        for(int i=0;i<2;i++){c.visitVarInsn(ALOAD,0);c.visitVarInsn(ALOAD,i+1);c.visitFieldInsn(PUTFIELD,"EdgeLocation",i==0?"namespace":"path","Ljava/lang/String;");}
        c.visitInsn(RETURN);c.visitMaxs(0,0);c.visitEnd();
        for(int i=0;i<2;i++){MethodVisitor g=writer.visitMethod(ACC_PUBLIC,names[i+3],"()Ljava/lang/String;",null,null);g.visitCode();g.visitVarInsn(ALOAD,0);g.visitFieldInsn(GETFIELD,"EdgeLocation",i==0?"namespace":"path","Ljava/lang/String;");g.visitInsn(ARETURN);g.visitMaxs(0,0);g.visitEnd();}
        writer.visitEnd();return writer.toByteArray();
    }

    private static Remapper resourceRemapper(final String[] names) {
        return new Remapper() {
            @Override public String map(String name){return name.equals("ced")?names[0].replace('.','/'):name.equals("nf")?names[1].replace('.','/'):name;}
            @Override public String mapMethodName(String owner,String name,String descriptor){
                if(owner.equals("nf") && descriptor.equals("()Ljava/lang/String;")) {if(name.equals("b"))return names[3];if(name.equals("a"))return names[4];}
                return owner.equals("ced") && name.equals("c") && descriptor.equals("(Lnf;)Ljava/lang/String;")?names[2]:name;
            }
        };
    }

    private static void ordering() throws Exception {
        TransformerOrdering.verify(root,build,PATCH);
        System.out.println("PASS: actual Cleanroom sortTweakList comparator orders OptiFine (-1000) before coremod (1001); final chain retains fast path");
    }

    private static byte[] renameProjection(byte[] bytes,String method,final String renamed) {
        final String original=read(bytes).name;
        return remap(project(bytes,method),new Remapper(){@Override public String map(String name){return name.equals(original)?renamed:name;}});
    }

    static byte[] project(byte[] bytes,String... names) {
        ClassNode original=read(bytes),projection=new ClassNode();
        projection.version=original.version; projection.access=ACC_PUBLIC; projection.name=original.name; projection.superName="java/lang/Object";
        projection.fields.addAll(original.fields);
        Set<String> selected=new HashSet<>(Arrays.asList(names));
        for(MethodNode method:original.methods) if(selected.contains(method.name)) projection.methods.add(method);
        MethodNode constructor=new MethodNode(ACC_PUBLIC,"<init>","()V",null,null);
        constructor.instructions.add(new VarInsnNode(ALOAD,0));
        constructor.instructions.add(new MethodInsnNode(INVOKESPECIAL,"java/lang/Object","<init>","()V",false));
        constructor.instructions.add(new InsnNode(RETURN));projection.methods.add(constructor);
        return write(projection);
    }

    static ClassNode read(byte[] bytes){ClassNode type=new ClassNode();new ClassReader(bytes).accept(type,ClassReader.EXPAND_FRAMES);return type;}
    static byte[] write(ClassNode type){ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);type.accept(writer);return writer.toByteArray();}
    static byte[] remap(byte[] bytes,Remapper remapper){ClassWriter writer=new ClassWriter(0);new ClassReader(bytes).accept(new ClassRemapper(writer,remapper),0);return writer.toByteArray();}
    static MethodNode find(ClassNode type,String name,String desc){for(MethodNode m:type.methods)if(m.name.equals(name)&&m.desc.equals(desc))return m;return null;}
    static String text(MethodNode method){Textifier text=new Textifier();method.accept(new TraceMethodVisitor(text));StringWriter out=new StringWriter();text.print(new PrintWriter(out));return out.toString();}
    static void check(boolean condition,String message){assertions++;if(!condition)throw new AssertionError(message);}
    static byte[] entry(Path jar,String name) throws IOException {try(ZipFile zip=new ZipFile(jar.toFile());InputStream input=zip.getInputStream(zip.getEntry(name))){return readAll(input);}}
    static byte[] readAll(InputStream input)throws IOException{ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buf=new byte[4096];for(int n;(n=input.read(buf))>=0;)out.write(buf,0,n);return out.toByteArray();}
    static Object invoke(Class<?> type,Object instance,String name,Class<?>[] params,Object... args)throws Exception{Method method=type.getDeclaredMethod(name,params);method.setAccessible(true);try{return method.invoke(instance,args);}catch(InvocationTargetException e){Throwable cause=e.getCause();if(cause instanceof Exception)throw (Exception)cause;if(cause instanceof Error)throw (Error)cause;throw e;}}
    static void offline(boolean value){System.setProperty(OFFLINE,Boolean.toString(value));}
    private static int workers(){int count=0;for(Thread thread:Thread.getAllStackTraces().keySet())if(thread.isAlive()&&thread.getName().equals("AbyssalCraft supporter list"))count++;return count;}
    interface Checked {void run()throws Exception;}
    private static void quiet(Checked work)throws Exception{PrintStream previous=System.err;try(PrintStream sink=new PrintStream(new ByteArrayOutputStream())){System.setErr(sink);work.run();}finally{System.setErr(previous);}}

    static final class Isolated extends URLClassLoader {
        private final Map<String,byte[]> definitions;
        Isolated(Map<String,byte[]> definitions,Path... jars)throws MalformedURLException{super(urls(jars),StartupPatchVerifier.class.getClassLoader());this.definitions=definitions;}
        @Override protected synchronized Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
            if(!definitions.containsKey(name))return super.loadClass(name,resolve);
            Class<?> type=findLoadedClass(name);if(type==null){byte[] bytes=definitions.get(name);type=defineClass(name,bytes,0,bytes.length);}if(resolve)resolveClass(type);return type;
        }
        private static URL[] urls(Path[] paths)throws MalformedURLException{URL[] urls=new URL[paths.length];for(int i=0;i<paths.length;i++)urls[i]=paths[i].toUri().toURL();return urls;}
    }

    static final class Network {
        static final AtomicInteger connections=new AtomicInteger(); static volatile boolean failure; static volatile byte[] body; static volatile Connection last;
        static void install(){URL.setURLStreamHandlerFactory(protocol -> {
            if(!protocol.equals("http")&&!protocol.equals("https"))return null;
            return new URLStreamHandler(){@Override protected URLConnection openConnection(URL url){connections.incrementAndGet();last=new Connection(url);return last;}
                @Override protected URLConnection openConnection(URL url,java.net.Proxy proxy){return openConnection(url);}};
        });}
        static void reset(boolean fail,String payload){failure=fail;body=payload.getBytes(StandardCharsets.UTF_8);connections.set(0);last=null;}
        static final class Connection extends HttpURLConnection {
            boolean disconnected; final ByteArrayOutputStream output=new ByteArrayOutputStream();
            Connection(URL url){super(url);}
            @Override public void connect(){} @Override public boolean usingProxy(){return false;} @Override public void disconnect(){disconnected=true;}
            @Override public long getContentLengthLong(){return body.length;} @Override public int getContentLength(){return body.length;}
            @Override public int getResponseCode(){return 200;} @Override public OutputStream getOutputStream(){return output;}
            @Override public InputStream getInputStream()throws IOException{if(failure)throw new SocketTimeoutException("fixture timeout");return new ByteArrayInputStream(body);}
        }
    }
}
