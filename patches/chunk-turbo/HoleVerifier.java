import io.github.barteks2x.chunkgenlimiter.coremod.ChunkTurboHelper;
import io.github.barteks2x.chunkgenlimiter.coremod.ChunkTurboTransformer;
import io.github.barteks2x.chunkgenlimiter.coremod.ChunkGenLimitTransformer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.jar.*;
import java.lang.reflect.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.objectweb.asm.commons.MethodRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.commons.ClassRemapper;

/** Executes transformed game methods with small dependency fixtures, not rewritten algorithms. */
public final class HoleVerifier implements Opcodes {
    static int checks, classes, methods;
    static Path build = Paths.get(System.getProperty("chunkTurbo.build"));
    static final String[] SHORT = {"ou", "bxm", "brx", "buy", "bxn"};
    static final String[] LONG = {"net.minecraft.server.management.PlayerChunkMap", "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher",
        "net.minecraft.client.multiplayer.ChunkProviderClient", "net.minecraft.client.renderer.RenderGlobal", "net.minecraft.client.renderer.chunk.ChunkRenderWorker"};

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }

    static ClassNode node(byte[] bytes) {
        ClassNode n = new ClassNode(); new ClassReader(bytes).accept(n, 0); return n;
    }

    static byte[] bytes(ClassNode n) {
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS); n.accept(w); return w.toByteArray();
    }

    static void verify(byte[] bytes) throws Exception {
        ClassNode n = node(bytes); classes++;
        for (MethodNode m : n.methods) if (m.instructions.size() > 0) {
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(n.name, m); methods++;
        }
    }

    static byte[] input(String stage, String name) throws Exception {
        return Files.readAllBytes(build.resolve("fixtures/" + stage + "-" + name + ".class"));
    }

    public static void run() throws Exception {
        math();
        Map<String, byte[]> patched = new HashMap<String, byte[]>();
        for (String stage : new String[]{"vanilla", "cleanroom"}) for (int i = 0; i < SHORT.length; i++) {
            byte[] original = input(stage, SHORT[i]);
            byte[] output = new ChunkGenLimitTransformer().transform(SHORT[i], LONG[i], original);
            check(!Arrays.equals(original, output), stage + " " + SHORT[i] + " unchanged");
            verify(output);
            if (i == 3) terrain(output);
            check(ChunkTurboTransformer.transform(SHORT[i], LONG[i], output) == output, "not idempotent");
            Files.write(build.resolve("transformed/" + stage + "-" + SHORT[i] + ".class"), output);
            if (stage.equals("vanilla")) patched.put(SHORT[i], output);
        }
        srg();
        try (JarFile jar = new JarFile(System.getProperty("chunkTurbo.core"))) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement(); if (!e.getName().endsWith(".class")) continue;
                byte[] b = read(jar.getInputStream(e));
                check(new ClassReader(b).readUnsignedShort(6) == 52, "core class version " + e);
                verify(b);
            }
        }
        provider(patched.get("brx"));
        global(patched.get("buy"));
        worker(patched.get("bxn"));
        deferred();
        healer();
        namedDeferred(false); namedDeferred(true);
        System.out.println("Wave20-X1 BasicVerifier: " + classes + " classes, " + methods + " methods");
        System.out.println("Wave20-X1 behavior assertions: " + checks + "; concurrency: 6 readers x 50000 + 1 writer x 50000, zero resident misses");
        String report = "BasicVerifier classes=" + classes + " methods=" + methods + " behavior_assertions=" + checks
                + " reader_ops=300000 writer_ops=50000 resident_misses=0";
        Files.write(build.resolve("test-counts.txt"), report.getBytes("UTF-8"));
    }

    static byte[] read(java.io.InputStream in) throws Exception {
        try (java.io.InputStream stream = in; java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; for (int n; (n = stream.read(buf)) != -1;) out.write(buf, 0, n); return out.toByteArray();
        }
    }

    static void math() {
        check(ChunkTurboHelper.computeWorkerCount(20) == 4, "20 workers");
        check(ChunkTurboHelper.computeWorkerCount(1) == 2, "minimum workers");
        check(ChunkTurboHelper.computeBuilderCount(999, 4) == 8, "20 builders");
        check(ChunkTurboHelper.computeBuilderCount(0, 2) == 6, "minimum builders");
        for (int override : new int[]{-9, 3, 99}) {
            System.setProperty("gc112.chunkWorkers", "" + override);
            System.setProperty("gc112.chunkBuilders", "" + override);
            check(ChunkTurboHelper.computeWorkerCount(20) == Math.min(8, Math.max(1, override)), "worker override");
            check(ChunkTurboHelper.computeBuilderCount(0, 4) == Math.min(16, Math.max(4, override)), "builder override");
        }
        System.setProperty("gc112.chunkWorkers", "invalid");
        check(ChunkTurboHelper.computeWorkerCount(20) == 4, "invalid worker property");
        System.clearProperty("gc112.chunkWorkers"); System.clearProperty("gc112.chunkBuilders");
    }

    static void srg() throws Exception {
        final Map<String,String> types = new HashMap<String,String>(), fields = new HashMap<String,String>(), methods = new HashMap<String,String>();
        String owner = "";
        for (String line : Files.readAllLines(build.getParent().resolve("evidence/mappings.tsrg"))) {
            String[] parts = line.trim().split(" +");
            if (!Character.isWhitespace(line.charAt(0))) { owner=parts[0]; types.put(parts[0], parts[1]); }
            else if (parts.length==2) fields.put(owner + "/" + parts[0], parts[1]);
            else if (parts.length==3) methods.put(owner + "/" + parts[0] + parts[1], parts[2]);
        }
        Remapper mapper = new Remapper() {
            public String map(String name) { return types.containsKey(name) ? types.get(name) : name; }
            public String mapFieldName(String owner, String name, String desc) { String n=fields.get(owner+"/"+name); return n==null ? name:n; }
            public String mapMethodName(String owner, String name, String desc) { String n=methods.get(owner+"/"+name+desc); return n==null ? name:n; }
        };
        for (int i=0;i<SHORT.length;i++) {
            ClassWriter w=new ClassWriter(0); new ClassReader(input("cleanroom", SHORT[i])).accept(new ClassRemapper(w,mapper),0);
            byte[] original=w.toByteArray(), output=new ChunkGenLimitTransformer().transform(LONG[i], LONG[i], original);
            check(!Arrays.equals(original,output), "SRG target missed: "+LONG[i]); verify(output);
            if (i == 3) { terrain(output); liveTerrain(original); }
            Files.write(build.resolve("transformed/srg-"+SHORT[i]+".class"),output);
        }
    }

    static final class Loader extends ClassLoader {
        final Map<String, byte[]> data;
        Loader(Map<String, byte[]> data) { super(HoleVerifier.class.getClassLoader()); this.data = data; }
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> c = findLoadedClass(name); byte[] b = data.get(name);
                if (c == null) c = b == null ? super.loadClass(name, false) : defineClass(name, b, 0, b.length);
                if (resolve) resolveClass(c); return c;
            }
        }
    }

    static byte[] stub(String name, String parent, String constructor, boolean empty) {
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        w.visit(V1_8, ACC_PUBLIC, name, null, parent, null);
        MethodVisitor m = w.visitMethod(ACC_PUBLIC, "<init>", constructor, null, null); m.visitCode();
        m.visitVarInsn(ALOAD, 0);
        if (parent.equals("axw")) { m.visitVarInsn(ALOAD, 1); m.visitVarInsn(ILOAD, 2); m.visitVarInsn(ILOAD, 3); }
        m.visitMethodInsn(INVOKESPECIAL, parent, "<init>", parent.equals("axw") ? constructor : "()V", false);
        m.visitInsn(RETURN); m.visitMaxs(0, 0); m.visitEnd();
        if (name.equals("axw") || name.equals("axt")) {
            m = w.visitMethod(ACC_PUBLIC, "f", "()Z", null, null); m.visitCode();
            m.visitInsn(empty ? ICONST_1 : ICONST_0); m.visitInsn(IRETURN); m.visitMaxs(0, 0); m.visitEnd();
            for (String[] spec : new String[][]{{"d", "()V"}, {"c", "(Z)V"}, {"b", "(Z)V"}}) {
                m = w.visitMethod(ACC_PUBLIC, spec[0], spec[1], null, null); m.visitCode(); m.visitInsn(RETURN); m.visitMaxs(0, 0); m.visitEnd();
            }
        }
        w.visitEnd(); return w.toByteArray();
    }

    static void provider(byte[] bytes) throws Exception {
        Map<String, byte[]> data = new HashMap<String, byte[]>();
        data.put("brx", bytes);
        try (JarFile jar = new JarFile(System.getProperty("chunkTurbo.root") + "/instance/versions/1.12.2/1.12.2.jar")) {
            data.put("brx$1", read(jar.getInputStream(jar.getJarEntry("brx$1.class"))));
            ClassNode pos = node(read(jar.getInputStream(jar.getJarEntry("amn.class"))));
            pos.fields.clear(); pos.interfaces.clear(); pos.superName="java/lang/Object";
            pos.methods.removeIf(m -> !m.name.equals("a") || !m.desc.equals("(II)J"));
            data.put("amn", bytes(pos));
        }
        data.put("amu", stub("amu", "java/lang/Object", "()V", false));
        data.put("axw", stub("axw", "java/lang/Object", "(Lamu;II)V", false));
        data.put("axt", stub("axt", "axw", "(Lamu;II)V", true));
        ClassWriter iface = new ClassWriter(0); iface.visit(V1_8, ACC_PUBLIC | ACC_INTERFACE | ACC_ABSTRACT, "axr", null, "java/lang/Object", null); iface.visitEnd(); data.put("axr", iface.toByteArray());
        Loader loader = new Loader(data);
        Class<?> type = loader.loadClass("brx"); Object world = loader.loadClass("amu").newInstance();
        final Object provider = type.getConstructor(world.getClass()).newInstance(world);
        final Method load = type.getMethod("d", int.class, int.class), unload = type.getMethod("b", int.class, int.class), get = type.getMethod("c", int.class, int.class);
        final Object[] residents = new Object[256];
        for (int i=0;i<residents.length;i++) residents[i]=load.invoke(provider, -i-1, -31);
        ExecutorService pool = Executors.newFixedThreadPool(7); final CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<Future<?>>();
        for (int t = 0; t < 6; t++) futures.add(pool.submit(new Callable<Void>() { public Void call() throws Exception {
            start.await(); for (int i = 0; i < 50000; i++) if (get.invoke(provider, -(i & 255)-1, -31) != residents[i & 255]) throw new AssertionError("resident false miss"); return null;
        }}));
        futures.add(pool.submit(new Callable<Void>() { public Void call() throws Exception {
            start.await(); for (int i = 0; i < 50000; i++) { int x = 1 + (i % 32768); load.invoke(provider, x, 1); if (i >= 16384) unload.invoke(provider, 1 + ((i - 16384) % 32768), 1); } return null;
        }}));
        start.countDown(); try { for (Future<?> f : futures) f.get(60, TimeUnit.SECONDS); } finally { pool.shutdownNow(); }
        for (int i=0;i<256;i++) check(get.invoke(provider, -i-1, -31) == residents[i], "resident lost");
        check(Modifier.isFinal(type.getDeclaredField("gc112$chunkLock").getModifiers()), "lock not final");
        // Forced exceptions must release the write stamp.
        java.util.concurrent.locks.StampedLock lock = new java.util.concurrent.locks.StampedLock();
        it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Object> broken = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Object>() {
            public Object put(long k, Object v) { throw new IllegalStateException("test"); }
            public Object remove(long k) { throw new IllegalStateException("test"); }
        };
        try { ChunkTurboHelper.lockedput(broken, 0, residents[0], lock); } catch (IllegalStateException expected) { }
        check(!lock.isWriteLocked(), "put leaked write lock");
        try { ChunkTurboHelper.lockedremove(broken, 0, lock); } catch (IllegalStateException expected) { }
        check(!lock.isWriteLocked(), "remove leaked write lock");
    }

    public static class Compiled { public static final Compiled DUMMY = new Compiled(); public boolean empty=true; public boolean isEmpty() { return empty; } }
    public static class Pos { int x, y, z; Pos(int x, int y, int z) { this.x=x; this.y=y; this.z=z; }
        public int getX() { return x; } public int getY() { return y; } public int getZ() { return z; } }
    public static class World { boolean neighbors, sectionEmpty; public BlockChunk getChunk(int x, int z) { BlockChunk c=new BlockChunk(!neighbors); c.sectionEmpty=sectionEmpty; return c; } }
    public static class BlockChunk { boolean empty; BlockChunk(boolean empty) { this.empty=empty; } boolean sectionEmpty; public boolean isEmpty() { return empty; } public boolean isEmptyBetween(int low, int high) { if(high!=low+15) throw new AssertionError("section bounds"); return sectionEmpty; } }
    public static class Player { public double posX, posY, posZ; }
    public static class MC { public Player player = new Player(); }
    public static class RC {
        public Object chunk = new Object(); public World world; public volatile boolean dirty; public Compiled compiled = Compiled.DUMMY; public Pos pos = new Pos(160, 0, 160);
        public RC(World world) { this.world=world; }
        public World getWorld() { return world; } public boolean needsUpdate() { return dirty; }
        public Compiled getCompiledChunk() { return compiled; } public Pos getPosition() { return pos; }
        public void setNeedsUpdate(boolean immediate) { dirty=true; }
        public void clearNeedsUpdate() { dirty=false; } public void m() { clearNeedsUpdate(); } public boolean o() { return false; }
    }
    public static class Generator { RC rc; boolean done; Generator(RC rc) { this.rc=rc; }
        public RC getRenderChunk() { return rc; } public void finish() { done=true; rc.dirty=true; } }
    public static class Dispatcher {
        public boolean accept = true, remark;
        public boolean a(long deadline) { return false; }
        public boolean a(RC rc) { if (rc.dirty) throw new AssertionError("submission before clear"); if (remark) rc.dirty=true; return accept; }
        public boolean b(RC rc) { return a(rc); }
    }
    public static class Frustum {
        public int countChunksX=3, countChunksY=16, countChunksZ=3;
        public Object[] renderChunks=new Object[144];
    }
    public static class Global {
        public boolean ac; public Dispatcher N = new Dispatcher(); public Set<RC> l = new LinkedHashSet<RC>();
        public Frustum viewFrustum; public World world; public MC mc = new MC(); public void a(long time) { }
    }

    static void global(byte[] patched) throws Exception {
        ClassNode source = node(patched), fixture = node(read(HoleVerifier.class.getResourceAsStream("/HoleVerifier$Global.class")));
        fixture.methods.removeIf(m -> m.name.equals("a"));
        final Map<String,String> names = new HashMap<String,String>();
        names.put("buy", "HoleVerifier$Global"); names.put("bxr", "HoleVerifier$RC"); names.put("bxm", "HoleVerifier$Dispatcher");
        for (MethodNode m : source.methods) if (m.name.equals("a") && m.desc.equals("(J)V")) {
            MethodNode out = new MethodNode(ACC_PUBLIC, "a", "(J)V", null, null);
            m.accept(new MethodRemapper(out, new Remapper() { public String map(String n) { return names.containsKey(n) ? names.get(n) : n; } }));
            fixture.methods.add(out);
        }
        Map<String,byte[]> data = new HashMap<String,byte[]>(); data.put("HoleVerifier$Global", bytes(fixture));
        Class<?> type = new Loader(data).loadClass("HoleVerifier$Global"); Object g = type.newInstance();
        Dispatcher dispatcher = (Dispatcher) type.getField("N").get(g);
        @SuppressWarnings("unchecked") Set<RC> queue = (Set<RC>) type.getField("l").get(g);
        RC rc = new RC(new World()); rc.dirty=true; queue.add(rc);
        dispatcher.accept=false; type.getMethod("a", long.class).invoke(g, Long.MAX_VALUE);
        check(rc.dirty && queue.contains(rc), "failed submission not restored");
        dispatcher.accept=true; dispatcher.remark=true; type.getMethod("a", long.class).invoke(g, Long.MAX_VALUE);
        check(rc.dirty && queue.isEmpty(), "worker remark swallowed");
        dispatcher.remark=false; queue.add(rc); type.getMethod("a", long.class).invoke(g, Long.MAX_VALUE);
        check(!rc.dirty && queue.isEmpty(), "accepted submission remains dirty");
    }

    static AbstractInsnNode op(AbstractInsnNode n, boolean next) {
        do { n=next?n.getNext():n.getPrevious(); } while(n!=null && n.getOpcode()<0); return n;
    }

    static void terrain(byte[] output) throws Exception {
        ClassNode n=node(output); int found=0;
        for(MethodNode m:n.methods) if(m.name.equals("func_174970_a") || (m.name.equals("a") && m.desc.equals("(Lvg;DLbxy;IZ)V"))) {
            for(AbstractInsnNode i:m.instructions.toArray()) if(i instanceof MethodInsnNode && ((MethodInsnNode)i).name.equals("restoreSubmission")) {
                AbstractInsnNode submit=op(op(i,false),false), clear=op(submit,false);
                check(submit instanceof MethodInsnNode && Arrays.asList("b","func_178505_b").contains(((MethodInsnNode)submit).name), "terrain submit order");
                check(clear instanceof MethodInsnNode && Arrays.asList("m","func_188282_m").contains(((MethodInsnNode)clear).name), "terrain pre-clear");
                check(op(i,true).getOpcode()==POP, "terrain result POP");
                check(op(op(i,true),true).getOpcode()==ALOAD && op(op(op(i,true),true),true).getOpcode()==POP, "terrain post-clear removed");
                // Execute the exact transformed stack protocol, with the game's
                // dispatcher/RenderChunk types remapped to behavioral fixtures.
                ClassNode fixture=node(read(HoleVerifier.class.getResourceAsStream("/HoleVerifier$Global.class")));
                MethodNode test=new MethodNode(ACC_PUBLIC,"near","(LHoleVerifier$RC;)V",null,null);
                test.instructions.add(new VarInsnNode(ALOAD,0));
                test.instructions.add(new FieldInsnNode(GETFIELD,"HoleVerifier$Global","N","LHoleVerifier$Dispatcher;"));
                test.instructions.add(new VarInsnNode(ALOAD,1));
                AbstractInsnNode begin=clear; for(int k=0;k<3;k++) begin=op(begin,false);
                AbstractInsnNode end=op(op(op(i,true),true),true);
                Map<LabelNode,LabelNode> labels=new HashMap<LabelNode,LabelNode>();
                for(AbstractInsnNode a=begin;;a=a.getNext()) {
                    if(a.getOpcode()>=0) {
                        AbstractInsnNode copy=a.clone(labels);
                        if(copy instanceof VarInsnNode) ((VarInsnNode)copy).var=2;
                        if(copy instanceof MethodInsnNode) {
                            MethodInsnNode c=(MethodInsnNode)copy;
                            if(c.name.equals("m")||c.name.equals("func_188282_m")) { c.owner="HoleVerifier$RC"; c.name="clearNeedsUpdate"; }
                            if(c.name.equals("b")||c.name.equals("func_178505_b")) { c.owner="HoleVerifier$Dispatcher"; c.name="b"; c.desc="(LHoleVerifier$RC;)Z"; }
                        }
                        test.instructions.add(copy);
                    }
                    if(a==end) break;
                }
                test.instructions.add(new InsnNode(RETURN)); fixture.methods.add(test);
                byte[] b=bytes(fixture); verify(b);
                Map<String,byte[]> data=new HashMap<String,byte[]>(); data.put("HoleVerifier$Global",b);
                Class<?> type=new Loader(data).loadClass("HoleVerifier$Global"); Object g=type.newInstance();
                Dispatcher d=(Dispatcher)type.getField("N").get(g); RC rc=new RC(new World()); rc.dirty=true;
                d.accept=false; type.getMethod("near",RC.class).invoke(g,rc); check(rc.dirty,"near rejected restore");
                d.accept=true; d.remark=true; type.getMethod("near",RC.class).invoke(g,rc); check(rc.dirty,"near finish remark survives");
                d.remark=false; type.getMethod("near",RC.class).invoke(g,rc); check(!rc.dirty,"near accepted clear"); found++;
            }
        }
        check(found==1,"terrain hook count");
    }

    static void liveTerrain(byte[] original) throws Exception {
        Path live=Paths.get("C:/Users/HP/.gemini/antigravity/brain/486f31a0-3978-4a50-8756-2808cbc68991/scratch/wave20/diag-out/classes/net.minecraft.client.renderer.RenderGlobal.class");
        ClassNode target=node(original), runtime=node(Files.readAllBytes(live));
        target.methods.removeIf(m -> m.name.equals("func_174970_a"));
        for(MethodNode m:runtime.methods) if(m.name.equals("func_174970_a")) target.methods.add(m);
        byte[] output=ChunkTurboTransformer.transform(LONG[3],LONG[3],bytes(target)); verify(output); terrain(output);
    }

    static void resetTime(String name) throws Exception {
        Field f=ChunkTurboHelper.class.getDeclaredField(name); f.setAccessible(true); f.setLong(null,0);
    }

    static void holeSweep(Global g) throws Exception { resetTime("lastHoleScan"); ChunkTurboHelper.retryDeferredChunks(g); }

    @SuppressWarnings("unchecked")
    static void healer() throws Exception {
        Global g=new Global(); g.world=new World(); g.world.neighbors=true; g.viewFrustum=new Frustum();
        RC rc=new RC(g.world); rc.compiled=new Compiled(); g.viewFrustum.renderChunks[0]=rc;
        holeSweep(g); check(rc.dirty && rc.chunk==null && g.ac && g.l.contains(rc),"completed empty compiled chunk healed and scheduled");
        rc.dirty=false; g.ac=false; g.l.clear(); rc.chunk=new Object();
        holeSweep(g); check(!rc.dirty && !g.ac && rc.chunk!=null,"4 second cooldown");
        Field map=ChunkTurboHelper.class.getDeclaredField("HEALED"); map.setAccessible(true);
        Map<Object,Long> healed=(Map<Object,Long>)map.get(null);
        healed.put(rc,System.nanoTime()-4000000001L); holeSweep(g); check(rc.dirty,"expired cooldown retry");
        rc.dirty=false; healed.clear(); ChunkTurboHelper.retryDeferredChunks(g); check(!rc.dirty,"250ms scanner gate");
        g.world.sectionEmpty=true; holeSweep(g); check(!rc.dirty,"true air section skipped");
        g.world.sectionEmpty=false; rc.compiled.empty=false; holeSweep(g); check(!rc.dirty,"visible compiled section skipped");
        rc.compiled.empty=true; g.world.neighbors=false; holeSweep(g); check(!rc.dirty,"far section needs neighbors");
        rc.pos=new Pos(0,0,0); g.world.neighbors=true;
        // The nearby section is beyond the rotating slice in a larger grid.
        g.viewFrustum.countChunksX=33; g.viewFrustum.countChunksZ=33; g.viewFrustum.renderChunks=new Object[33*16*33];
        rc.pos=new Pos(-16,16,-16); int index=(32*16+1)*33+32; g.viewFrustum.renderChunks[index]=rc;
        holeSweep(g); check(rc.dirty,"nearby priority outside slice including negative coordinates");
        g.world=new World(); g.viewFrustum=null; holeSweep(g); check(healed.isEmpty(),"world change clears cooldown");
        g.world.neighbors=true; g.viewFrustum=new Frustum();
        for(int i=0;i<40;i++) g.viewFrustum.renderChunks[i]=new RC(g.world);
        holeSweep(g); int dirty=0; for(Object c:g.viewFrustum.renderChunks) if(c!=null&&((RC)c).dirty) dirty++;
        check(dirty==16,"heal burst cap 16");
        g.viewFrustum.countChunksX=33; g.viewFrustum.countChunksZ=33; g.viewFrustum.renderChunks=new Object[33*16*33];
        RC far=new RC(g.world); g.viewFrustum.renderChunks[600]=far;
        for(int i=0;i<3;i++) holeSweep(g);
        check(far.dirty,"rotating cursor reaches later slice");
        g.world=null; holeSweep(g); check(healed.isEmpty(),"disconnect clears cooldown");
    }

    static void worker(byte[] patched) {
        ClassNode n = node(patched); int found=0;
        for (MethodNode m : n.methods) for (AbstractInsnNode i : m.instructions.toArray()) if (i instanceof MethodInsnNode
                && ((MethodInsnNode)i).name.equals("onMissingNeighborDeferred")) {
            AbstractInsnNode before=i.getPrevious().getPrevious();
            check(before instanceof MethodInsnNode && ((MethodInsnNode)before).name.equals("unlock"), "worker hook before unlock");
            AbstractInsnNode after=i.getNext(); while(after!=null && after.getOpcode()<0) after=after.getNext();
            check(after!=null && after.getOpcode()==RETURN, "worker hook not at early return"); found++;
        }
        check(found==1, "worker missing hook");
    }

    static void sweep(Global g) throws Exception {
        Field time=ChunkTurboHelper.class.getDeclaredField("lastSweep"); time.setAccessible(true); time.setLong(null, 0);
        ChunkTurboHelper.retryDeferredChunks(g);
    }

    static int count() throws Exception { Field f=ChunkTurboHelper.class.getDeclaredField("deferredCount"); f.setAccessible(true); return f.getInt(null); }

    static void deferred() throws Exception {
        Global g=new Global(); g.world=new World(); RC rc=new RC(g.world); Generator gen=new Generator(rc);
        ChunkTurboHelper.onMissingNeighborDeferred(gen);
        check(gen.done && !rc.dirty && count()==1, "finish and deferred registration");
        sweep(g); check(!rc.dirty && count()==1, "outer border retry storm");
        g.world.neighbors=true; sweep(g); check(rc.dirty && count()==0, "neighbor self heal");
        check(g.ac && g.l.contains(rc), "deferred wake and queue");
        g.world.neighbors=false; rc.dirty=false; ChunkTurboHelper.onMissingNeighborDeferred(new Generator(rc));
        g.mc.player.posX=168; g.mc.player.posY=8; g.mc.player.posZ=144;
        sweep(g); check(rc.dirty && count()==0, "24 block self heal");
        g.mc.player.posX=0; g.mc.player.posZ=0;
        ChunkTurboHelper.onMissingNeighborDeferred(new Generator(rc)); g.world=new World(); sweep(g);
        check(count()==0, "world switch retained tracker");
        rc=new RC(g.world); ChunkTurboHelper.onMissingNeighborDeferred(new Generator(rc)); g.world=null; sweep(g);
        check(count()==0, "null world retained tracker");
        g.world=new World(); List<RC> chunks=new ArrayList<RC>();
        for(int i=0;i<70;i++) { RC c=new RC(g.world); chunks.add(c); ChunkTurboHelper.onMissingNeighborDeferred(new Generator(c)); }
        g.world.neighbors=true; sweep(g); int dirty=0; for(RC c:chunks) if(c.dirty) dirty++;
        check(dirty==64 && count()==6, "sweep burst cap");
        ChunkTurboHelper.retryDeferredChunks(g); check(count()==6, "150ms throttle ignored");
        sweep(g); check(count()==0, "remaining deferred lost");
        rc=new RC(g.world); ChunkTurboHelper.onMissingNeighborDeferred(new Generator(rc)); rc.compiled=new Compiled(); sweep(g);
        check(count()==0 && !rc.dirty, "non dummy cleanup");
        rc=new RC(g.world); ChunkTurboHelper.onMissingNeighborDeferred(new Generator(rc)); rc.dirty=true; sweep(g);
        check(count()==0, "dirty cleanup");
        // Public exception boundary must never escape to a worker.
        ChunkTurboHelper.onMissingNeighborDeferred(new Object()); checks++;
    }

    static void namedDeferred(final boolean srg) throws Exception {
        final Map<String,String> members=new HashMap<String,String>();
        String[][] spec={
            {"RC/getWorld", "p", "func_188283_p"}, {"RC/getCompiledChunk", "h", "func_178571_g"},
            {"RC/needsUpdate", "n", "func_178569_m"}, {"RC/getPosition", "k", "func_178568_j"},
            {"RC/clearNeedsUpdate", "m", "func_188282_m"}, {"RC/setNeedsUpdate", "a", "func_178575_a"},
            {"Generator/getRenderChunk", "b", "func_178536_b"}, {"Generator/finish", "e", "func_178542_e"},
            {"Pos/getX", "p", "func_177958_n"}, {"Pos/getY", "q", "func_177956_o"}, {"Pos/getZ", "r", "func_177952_p"},
            {"World/getChunk", "a", "func_72964_e"}, {"BlockChunk/isEmpty", "f", "func_76621_g"},
            {"Global/world", "k", "field_72769_h"}, {"Global/mc", "h", "field_72777_q"}, {"MC/player", "h", "field_71439_g"},
            {"Player/posX", "p", "field_70165_t"}, {"Player/posY", "q", "field_70163_u"}, {"Player/posZ", "r", "field_70161_v"},
            {"Global/ac", "ac", "field_147595_R"}, {"Global/l", "l", "field_175009_l"},
            {"Global/viewFrustum", "o", "field_175008_n"},
            {"Frustum/renderChunks", "f", "field_178164_f"}, {"Frustum/countChunksX", "d", "field_178165_d"},
            {"Frustum/countChunksY", "c", "field_178168_c"}, {"Frustum/countChunksZ", "e", "field_178166_e"},
            {"BlockChunk/isEmptyBetween", "c", "func_76606_c"}, {"Compiled/isEmpty", "a", "func_178489_a"},
            {"Compiled/DUMMY", "a", "field_178502_a"}};
        for(String[] row:spec) members.put("HoleVerifier$"+row[0],row[srg?2:1]);
        Remapper mapper=new Remapper() {
            public String mapFieldName(String owner,String name,String desc) { String value=members.get(owner+"/"+name); return value==null?name:value; }
            public String mapMethodName(String owner,String name,String desc) { String value=members.get(owner+"/"+name); return value==null?name:value; }
        };
        Map<String,byte[]> data=new HashMap<String,byte[]>();
        for(String name:new String[]{"RC","Generator","Pos","World","BlockChunk","Global","MC","Player","Compiled","Dispatcher","Frustum"}) {
            ClassNode n=node(read(HoleVerifier.class.getResourceAsStream("/HoleVerifier$"+name+".class")));
            if(name.equals("RC")) n.methods.removeIf(m -> m.name.equals("m"));
            // The mapped clear method replaces the fixture's convenience alias.
            ClassWriter w=new ClassWriter(0); n.accept(new ClassRemapper(w,mapper)); data.put("HoleVerifier$"+name,w.toByteArray());
        }
        Loader loader=new Loader(data); Class<?> worldType=loader.loadClass("HoleVerifier$World"), rcType=loader.loadClass("HoleVerifier$RC");
        Object world=worldType.newInstance(), global=loader.loadClass("HoleVerifier$Global").newInstance();
        global.getClass().getField(srg?"field_72769_h":"k").set(global,world);
        Object rc=rcType.getConstructor(worldType).newInstance(world);
        Constructor<?> constructor=loader.loadClass("HoleVerifier$Generator").getDeclaredConstructor(rcType); constructor.setAccessible(true);
        Object generator=constructor.newInstance(rc); ChunkTurboHelper.onMissingNeighborDeferred(generator);
        Field done=generator.getClass().getDeclaredField("done"); done.setAccessible(true);
        check(done.getBoolean(generator)&&count()==1, "mapped finish/registration "+srg);
        Field neighbors=worldType.getDeclaredField("neighbors"); neighbors.setAccessible(true); neighbors.setBoolean(world,true);
        Field time=ChunkTurboHelper.class.getDeclaredField("lastSweep"); time.setAccessible(true); time.setLong(null,0);
        ChunkTurboHelper.retryDeferredChunks(global);
        check(rcType.getField("dirty").getBoolean(rc)&&count()==0,"mapped neighbor self heal "+srg);
        check(global.getClass().getField(srg?"field_147595_R":"ac").getBoolean(global), "mapped wake " + srg);
        check(((Set<?>)global.getClass().getField(srg?"field_175009_l":"l").get(global)).contains(rc), "mapped queue " + srg);
        Object frustum=loader.loadClass("HoleVerifier$Frustum").newInstance();
        global.getClass().getField(srg?"field_175008_n":"o").set(global,frustum);
        Object[] array=(Object[])frustum.getClass().getField(srg?"field_178164_f":"f").get(frustum); array[0]=rc;
        rcType.getField("dirty").setBoolean(rc,false);
        rcType.getField("compiled").set(rc,loader.loadClass("HoleVerifier$Compiled").newInstance());
        resetTime("lastHoleScan"); ChunkTurboHelper.retryDeferredChunks(global);
        check(rcType.getField("dirty").getBoolean(rc)&&rcType.getField("chunk").get(rc)==null,"mapped empty heal " + srg);
    }
}
