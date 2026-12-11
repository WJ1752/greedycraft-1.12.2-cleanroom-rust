import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.net.URL;
import java.net.URLClassLoader;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.tree.analysis.BasicValue;

import io.github.barteks2x.chunkgenlimiter.coremod.ChunkGenLimitTransformer;
import io.github.barteks2x.chunkgenlimiter.coremod.ChunkTurboHelper;
import io.github.barteks2x.chunkgenlimiter.coremod.ChunkTurboTransformer;

public final class ChunkTurboVerifier implements Opcodes {
    private static int methodCount;
    private static int behaviorCount;

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "--helper-config".equals(args[0])) {
            require(ChunkTurboHelper.chunkSendCap() == 77, "chunkSendCap system property was ignored");
            System.out.println("Config override check passed: chunkSendCap=77");
            return;
        }
        byte[] vanillaServer = read(args[0]);
        byte[] vanillaClient = read(args[1]);
        byte[] optiClient = read(args[2]);
        String serverName = "net.minecraft.server.management.PlayerChunkMap";
        String clientName = "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher";
        checkReentrantLoader(serverName, vanillaServer);
        checkReentrantLoader(clientName, vanillaClient);
        for (String[] target : new String[][] {
                {"brx", "net.minecraft.client.multiplayer.ChunkProviderClient"},
                {"buy", "net.minecraft.client.renderer.RenderGlobal"},
                {"bxn", "net.minecraft.client.renderer.chunk.ChunkRenderWorker"}}) {
            checkReentrantLoader(target[1], read(Paths.get(System.getProperty("chunkTurbo.build"),
                    "fixtures", "vanilla-" + target[0] + ".class").toString()));
        }

        byte[] server = ChunkTurboTransformer.transform("ou", serverName, vanillaServer);
        byte[] vanilla = ChunkTurboTransformer.transform("bxm", clientName, vanillaClient);
        byte[] optifine = ChunkTurboTransformer.transform("bxm", clientName, optiClient);
        checkServer(server);
        checkClient(vanilla, 1);
        checkClient(optifine, 1);

        byte[] legacyFixture = createLegacyFixture();
        byte[] legacyOutput = new ChunkGenLimitTransformer().transform(serverName, serverName, legacyFixture);
        checkLegacyLimiter(legacyOutput);
        verify("legacy-PlayerChunkMap-tick-fixture", legacyOutput);
        verify("vanilla-PlayerChunkMap", server);
        verify("vanilla-ChunkRenderDispatcher", vanilla);
        verify("optifine-ChunkRenderDispatcher", optifine);
        verify("ChunkGenLimitTransformer", read(args[7]));
        verify("ChunkTurboHelper", read(args[8]));
        verify("ChunkTurboTransformer", read(args[9]));
        verify("ConstructorPlan", read(args[11]));
        require(ChunkTurboHelper.computeWorkerCount() == 4, "20-processor worker count is not 4");
        require(ChunkTurboHelper.computeBuilderCount(245, ChunkTurboHelper.computeWorkerCount()) == 8,
                "20-processor builder count is not 8");
        require(ChunkTurboHelper.chunkSendCap() == 128, "default chunkSendCap is not 128");
        behaviorCount += 3;

        Files.write(Paths.get(args[3], "ou.class"), server);
        Files.write(Paths.get(args[3], "bxm-vanilla.class"), vanilla);
        Files.write(Paths.get(args[3], "bxm-optifine.class"), optifine);
        Files.write(Paths.get(args[3], "legacy-ou.class"), legacyOutput);
        System.out.println("BasicVerifier passed: 8 classes, " + methodCount + " methods");
        System.out.println("Behavior checks passed: " + behaviorCount);
        System.out.println("workerCount=" + ChunkTurboHelper.computeWorkerCount()
                + " builderCount=" + ChunkTurboHelper.computeBuilderCount(245, ChunkTurboHelper.computeWorkerCount())
                + " sendCap=" + ChunkTurboHelper.chunkSendCap());
        HoleVerifier.run();
        verifyJvm(args[4], args[5], args[6], args[7], args[8], args[9], args[10], args[11]);
    }

    private static void checkReentrantLoader(String targetName, byte[] fixture) throws Exception {
        ReentrantLoader loader = new ReentrantLoader();
        Class<?> type = loader.loadClass(ReentrantLoader.TRANSFORMER);
        loader.transformer = type.newInstance();
        loader.transform = type.getMethod("transform", String.class, String.class, byte[].class);
        byte[] unrelated = stubClass("regression/Unrelated");
        require(loader.transform.invoke(loader.transformer, "regression.Unrelated",
                "regression.Unrelated", unrelated) == unrelated, "non-target bytes changed");
        require(!loader.turboLoaded, "non-target transform loaded ChunkTurboTransformer");
        byte[] output = (byte[]) loader.transform.invoke(loader.transformer, targetName, targetName, fixture);
        require(loader.turboLoaded && loader.reentered, "target did not exercise reentrant loading");
        if (targetName.endsWith("PlayerChunkMap")) checkServer(output);
        else if (targetName.endsWith("ChunkRenderDispatcher")) checkClient(output, 1);
        else require(output != fixture, "reentrant target was not patched");
        System.out.println("Reentrant classloader passed: " + targetName);
    }

    private static final class ReentrantLoader extends ClassLoader {
        static final String PREFIX = "io.github.barteks2x.chunkgenlimiter.coremod.";
        static final String TRANSFORMER = PREFIX + "ChunkGenLimitTransformer";
        Object transformer;
        java.lang.reflect.Method transform;
        boolean turboLoaded;
        boolean reentered;

        ReentrantLoader() { super(ClassLoader.getSystemClassLoader()); }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (!name.startsWith(PREFIX)) return super.loadClass(name, resolve);
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    try (java.io.InputStream input = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                        if (input == null) throw new ClassNotFoundException(name);
                        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                        byte[] block = new byte[4096];
                        for (int count; (count = input.read(block)) != -1;) buffer.write(block, 0, count);
                        byte[] bytes = buffer.toByteArray();
                        if (transformer != null) {
                            bytes = (byte[]) transform.invoke(transformer, name, name, bytes);
                            if (name.equals(PREFIX + "ChunkTurboTransformer")) reentered = true;
                        }
                        loaded = defineClass(name, bytes, 0, bytes.length);
                        if (name.equals(PREFIX + "ChunkTurboTransformer")) turboLoaded = true;
                    } catch (Exception exception) {
                        throw new ClassNotFoundException(name, exception);
                    }
                }
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }
    }

    private static byte[] read(String path) throws IOException {
        return Files.readAllBytes(Paths.get(path));
    }

    private static void checkServer(byte[] bytes) {
        ClassNode type = node(bytes);
        int foundCap = 0;
        int retainedGenCap = 0;
        for (MethodNode method : type.methods) {
            if (!("c".equals(method.name) || "func_72693_b".equals(method.name))
                    || !"()V".equals(method.desc)) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (call.owner.endsWith("ChunkTurboHelper") && "chunkSendCap".equals(call.name)) foundCap++;
                }
                if (insn instanceof IntInsnNode && insn.getOpcode() == BIPUSH
                        && ((IntInsnNode) insn).operand == 49) retainedGenCap++;
            }
        }
        require(foundCap == 1, "server 81 send cap was not replaced exactly once");
        require(retainedGenCap == 1, "server 49 generation budget was changed");
        behaviorCount += 2;
    }

    private static void checkLegacyLimiter(byte[] bytes) {
        ClassNode type = node(bytes);
        int chunkLimit = 0;
        int timeLimit = 0;
        int prune = 0;
        for (MethodNode method : type.methods) {
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.owner.endsWith("/Hooks") && "getChunkLimit".equals(call.name)) chunkLimit++;
                if (call.owner.endsWith("/Hooks") && "getTimeLimit".equals(call.name)) timeLimit++;
                if (call.owner.endsWith("/CompletedChunkLoads") && "removeIfLoaded".equals(call.name)) prune++;
            }
        }
        require(chunkLimit == 1, "existing chunksPerTick hook was not retained");
        require(timeLimit == 1, "existing maxChunkGenMillis hook was not retained");
        require(prune == 1, "CompletedChunkLoads behavior was not retained");
        behaviorCount += 3;
    }

    private static void checkClient(byte[] bytes, int expectedCount) {
        ClassNode type = node(bytes);
        int workers = 0;
        int builders = 0;
        for (MethodNode method : type.methods) {
            if (!"<init>".equals(method.name)) continue;
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (call.owner.endsWith("ChunkTurboHelper") && "computeWorkerCount".equals(call.name)) workers++;
                    if (call.owner.endsWith("ChunkTurboHelper") && "computeBuilderCount".equals(call.name)) builders++;
                }
            }
        }
        require(workers == expectedCount, "client worker scaling was not patched as expected: " + workers);
        require(builders >= expectedCount, "client builder pool cap was not patched");
        behaviorCount += 2;
    }

    private static void verify(String label, byte[] bytes) throws Exception {
        ClassNode type = node(bytes);
        for (MethodNode method : type.methods) {
            if (method.instructions.size() == 0) continue;
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(type.name, method);
            methodCount++;
        }
    }

    private static ClassNode node(byte[] bytes) {
        ClassNode type = new ClassNode(ASM5);
        new ClassReader(bytes).accept(type, 0);
        return type;
    }

    private static void verifyJvm(String server, String vanilla, String optifine,
            String transformer, String helper, String turboTransformer, String legacy, String constructorPlan) throws Exception {
        verifyDefinition("ou", read(server));
        verifyDefinition("bxm", read(vanilla));
        verifyDefinition("bxm", read(optifine));
        verifyDefinition("io.github.barteks2x.chunkgenlimiter.coremod.ChunkGenLimitTransformer", read(transformer));
        verifyDefinition("io.github.barteks2x.chunkgenlimiter.coremod.ChunkTurboHelper", read(helper));
        verifyDefinition("io.github.barteks2x.chunkgenlimiter.coremod.ChunkTurboTransformer", read(turboTransformer));
        verifyDefinition("io.github.barteks2x.chunkgenlimiter.coremod.ChunkTurboTransformer$ConstructorPlan", read(constructorPlan));
        Map<String, byte[]> fixtureTypes = new HashMap<String, byte[]>();
        fixtureTypes.put("net.minecraft.server.management.PlayerChunkMap", read(legacy));
        fixtureTypes.put("net.minecraft.server.management.PlayerChunkMapEntry", stubEntryClass());
        fixtureTypes.put("net.minecraft.world.chunk.Chunk", stubClass("net/minecraft/world/chunk/Chunk"));
        new VerifierLoader(ClassLoader.getSystemClassLoader(), new URL[0], fixtureTypes)
                .defineTarget("net.minecraft.server.management.PlayerChunkMap");
        System.out.println("JDK -Xverify:all passed: 8 class definitions");
    }

    private static void verifyDefinition(String name, byte[] bytes) throws Exception {
        Map<String, byte[]> target = new HashMap<String, byte[]>();
        target.put(name, bytes);
        VerifierLoader loader = new VerifierLoader(ClassLoader.getSystemClassLoader(), new URL[0], target);
        loader.defineTarget(name, bytes);
    }

    private static byte[] createLegacyFixture() {
        String entry = "net/minecraft/server/management/PlayerChunkMapEntry";
        String chunk = "net/minecraft/world/chunk/Chunk";
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(V1_8, ACC_PUBLIC, "net/minecraft/server/management/PlayerChunkMap", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(ACC_PUBLIC, "func_72693_b", "()V", null, null);
        method.visitCode();
        Label end = new Label();
        method.visitIntInsn(BIPUSH, 49);
        method.visitInsn(POP);
        method.visitLdcInsn(Long.valueOf(50000000L));
        method.visitInsn(POP2);
        method.visitInsn(ACONST_NULL);
        method.visitTypeInsn(CHECKCAST, "java/util/Iterator");
        method.visitVarInsn(ASTORE, 1);
        method.visitVarInsn(ALOAD, 1);
        method.visitMethodInsn(INVOKEINTERFACE, "java/util/Iterator", "hasNext", "()Z", true);
        method.visitJumpInsn(IFEQ, end);
        method.visitVarInsn(ALOAD, 1);
        method.visitMethodInsn(INVOKEINTERFACE, "java/util/Iterator", "next", "()Ljava/lang/Object;", true);
        method.visitTypeInsn(CHECKCAST, entry);
        method.visitVarInsn(ASTORE, 2);
        method.visitVarInsn(ALOAD, 2);
        method.visitMethodInsn(INVOKEVIRTUAL, entry, "func_187266_f", "()L" + chunk + ";", false);
        method.visitJumpInsn(IFNONNULL, end);
        method.visitLabel(end);
        method.visitInsn(RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] stubEntryClass() {
        String entry = "net/minecraft/server/management/PlayerChunkMapEntry";
        String chunk = "net/minecraft/world/chunk/Chunk";
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(V1_8, ACC_PUBLIC, entry, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(ACC_PUBLIC, "func_187266_f", "()L" + chunk + ";", null, null);
        method.visitCode();
        method.visitInsn(ACONST_NULL);
        method.visitInsn(ARETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] stubClass(String name) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(V1_8, ACC_PUBLIC, name, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    private static final class VerifierLoader extends URLClassLoader {
        private final Map<String, byte[]> targets;

        VerifierLoader(ClassLoader parent, URL[] urls, Map<String, byte[]> targets) {
            super(urls, parent);
            this.targets = targets;
        }

        Class<?> defineTarget(String className, byte[] bytes) {
            targets.put(className, bytes);
            return defineTarget(className);
        }

        Class<?> defineTarget(String className) {
            byte[] bytes = targets.get(className);
            if (bytes == null) throw new IllegalArgumentException("Missing verifier class: " + className);
            Class<?> type = defineClass(className, bytes, 0, bytes.length);
            resolveClass(type);
            return type;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null && targets.containsKey(name)) {
                    byte[] bytes = targets.get(name);
                    loaded = defineClass(name, bytes, 0, bytes.length);
                }
                if (loaded == null) loaded = super.loadClass(name, false);
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }
    }
}
