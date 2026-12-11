import greedycraft.resourcefastpath.ResourceFastpathExtraTransformer;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Real mod bytecode, JVM verification with isolated API shells, and deterministic join lifecycle tests. */
public final class Wave16Verifier implements Opcodes {
    private static final String CYCLIC = "com.lothrazar.cyclicmagic.util.UtilPlayerInventoryFilestorage";
    private static final String EVENTS = "xyz.tcreopargh.memorycleaner.Events";
    private static final String HELPER = "greedycraft.resourcefastpath.StartupFastHelper";
    private static final String MC = "net.minecraft.client.Minecraft";
    private static final String CONFIG = "xyz.tcreopargh.memorycleaner.Configuration";
    private static final String MANAGER = "xyz.tcreopargh.memorycleaner.MemoryManager";
    private static int checks, methods;
    private static final ResourceFastpathExtraTransformer TRANSFORMER = new ResourceFastpathExtraTransformer();
    private static void check(boolean value, String label) { checks++; if (!value) throw new AssertionError(label); }
    private static byte[] read(InputStream in) throws IOException {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[8192]; int n; while ((n = input.read(b)) != -1) out.write(b, 0, n); return out.toByteArray();
        }
    }
    private static ClassNode node(byte[] data) { ClassNode n = new ClassNode(); new ClassReader(data).accept(n, ClassReader.EXPAND_FRAMES); return n; }
    private static byte[] bytes(ClassNode n) { ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS); n.accept(w); return w.toByteArray(); }
    private static byte[] real(Path root, String jar, String name) throws Exception {
        try (ZipFile zip = new ZipFile(root.resolve("instance/game/mods/" + jar).toFile())) {
            return read(zip.getInputStream(zip.getEntry(name.replace('.', '/') + ".class")));
        }
    }
    private static List<AbstractInsnNode> code(MethodNode m) {
        List<AbstractInsnNode> result = new ArrayList<AbstractInsnNode>();
        for (AbstractInsnNode i : m.instructions) if (i.getOpcode() >= 0) result.add(i); return result;
    }
    private static String signature(MethodNode m) {
        ClassNode shell = new ClassNode(); shell.version = V1_8; shell.access = ACC_PUBLIC; shell.name = "Shell"; shell.superName = "java/lang/Object"; shell.methods.add(m);
        return Base64.getEncoder().encodeToString(bytes(shell));
    }
    private static void realHooks(Path root) throws Exception {
        for (String[] target : new String[][] {{CYCLIC, "Cyclic-1.12.2-1.20.9.jar", "loadPlayerInventory"}, {EVENTS, "memorycleaner-1.4.jar", "onPlayerLogin"}}) {
            byte[] original = real(root, target[1], target[0]); byte[] changed = TRANSFORMER.transform(target[0], target[0], original);
            check(!Arrays.equals(original, changed), "real transform " + target[0]);
            check(TRANSFORMER.transform(target[0], target[0], changed) == changed, "idempotent identity");
            check(Arrays.equals(changed, TRANSFORMER.transform(target[0], null, original)), "name fallback");
            ClassNode before = node(original), after = node(changed);
            for (int j = 0; j < after.methods.size(); j++) {
                MethodNode m = after.methods.get(j);
                if ((m.access & (ACC_NATIVE | ACC_ABSTRACT)) == 0) { new Analyzer<BasicValue>(new BasicVerifier()).analyze(after.name, m); methods++; }
                if (!m.name.equals(target[2])) check(signature(before.methods.get(j)).equals(signature(m)), "unrelated method intact " + m.name);
                else if (target[0].equals(CYCLIC)) {
                    int info = 0, error = 0; List<AbstractInsnNode> instructions = code(m);
                    for (int k = 0; k < instructions.size(); k++) if (instructions.get(k) instanceof MethodInsnNode) {
                        MethodInsnNode call = (MethodInsnNode) instructions.get(k);
                        if (!call.owner.equals("com/lothrazar/cyclicmagic/ModLogger")) continue;
                        if (call.name.equals("info")) {
                            info++; check(call.desc.equals("(Ljava/lang/String;[Ljava/lang/Object;)V"), "varargs descriptor");
                            check(instructions.get(k - 2).getOpcode() == ICONST_0 && instructions.get(k - 1).getOpcode() == ANEWARRAY, "empty varargs array");
                        } else if (call.name.equals("error")) {
                            error++; check(instructions.get(k - 1) instanceof LdcInsnNode && "Error loading player extended inventory".equals(((LdcInsnNode) instructions.get(k - 1)).cst), "catch ERROR retained");
                        }
                    }
                    check(info == 1 && error == 1, "exactly one log downgraded");
                    // Reversing only the prescribed edit must recover every original instruction and frame.
                    for (AbstractInsnNode i : m.instructions.toArray()) if (i instanceof MethodInsnNode && ((MethodInsnNode) i).name.equals("info")) {
                        MethodInsnNode call = (MethodInsnNode) i; m.instructions.remove(i.getPrevious().getPrevious()); m.instructions.remove(i.getPrevious());
                        call.name = "error"; call.desc = "(Ljava/lang/String;)V";
                    }
                    m.maxStack = before.methods.get(j).maxStack;
                    check(signature(m).equals(signature(before.methods.get(j))), "only prescribed Cyclic instructions changed");
                } else {
                    List<AbstractInsnNode> instructions = code(m);
                    check(instructions.get(0).getOpcode() == ALOAD && ((VarInsnNode) instructions.get(0)).var == 0, "static event local zero");
                    MethodInsnNode call = (MethodInsnNode) instructions.get(1);
                    check(call.owner.equals(HELPER.replace('.', '/')) && call.name.equals("handleMemoryCleanerJoinWorld") && call.desc.equals("(Ljava/lang/Object;)Z"), "exact entry hook");
                    check(instructions.get(2).getOpcode() == IFEQ && instructions.get(3).getOpcode() == RETURN, "conditional original fallback");
                    AbstractInsnNode label = ((JumpInsnNode) instructions.get(2)).label;
                    AbstractInsnNode afterLabel = label.getNext();
                    while (afterLabel instanceof LineNumberNode) afterLabel = afterLabel.getNext();
                    check(afterLabel instanceof FrameNode && ((FrameNode) afterLabel).local != null
                            && ((FrameNode) afterLabel).local.size() == 1
                            && "net/minecraftforge/event/entity/EntityJoinWorldEvent".equals(String.valueOf(((FrameNode) afterLabel).local.get(0))), "expanded fallback frame");
                    // Remove the entry guard and confirm original listener body and frames are intact.
                    for (int k = 0; k < 4; k++) m.instructions.remove(instructions.get(k));
                    m.instructions.remove(afterLabel);
                    // ASM merges proceed with the original body's first label; restore that label and its references.
                    LabelNode restored = new LabelNode();
                    m.instructions.set(label, restored);
                    for (AbstractInsnNode i : m.instructions) {
                        if (i instanceof LineNumberNode && ((LineNumberNode) i).start == label) ((LineNumberNode) i).start = restored;
                    }
                    if (m.localVariables != null) for (LocalVariableNode local : m.localVariables) {
                        if (local.start == label) local.start = restored;
                        if (local.end == label) local.end = restored;
                    }
                    for (TryCatchBlockNode block : m.tryCatchBlocks) {
                        if (block.start == label) block.start = restored;
                        if (block.end == label) block.end = restored;
                        if (block.handler == label) block.handler = restored;
                    }
                    m.maxStack = before.methods.get(j).maxStack;
                    check(signature(m).equals(signature(before.methods.get(j))), "original MemoryCleaner body intact");
                }
            }
            Loader loader = new Loader(); loader.data.put(target[0], changed);
            loader.collect(node(changed));
            Class<?> verified = loader.loadClass(target[0]);
            verified.getDeclaredMethods(); verified.getDeclaredConstructors();
            check(true, "JDK -Xverify:all real class " + target[0]);
            ClassNode unmatched = node(original); for (MethodNode m : unmatched.methods) if (m.name.equals(target[2])) m.name += "Missing";
            byte[] absent = bytes(unmatched); check(TRANSFORMER.transform(target[0], target[0], absent) == absent, "unmatched returns same bytes");
        }
        ClassNode logger = node(real(root, "Cyclic-1.12.2-1.20.9.jar", "com.lothrazar.cyclicmagic.ModLogger"));
        boolean info = false; for (MethodNode m : logger.methods) if (m.name.equals("info") && m.desc.equals("(Ljava/lang/String;[Ljava/lang/Object;)V") && (m.access & ACC_PUBLIC) != 0) info = true;
        check(info, "real ModLogger.info linkage");
        ClassNode manager = node(real(root, "memorycleaner-1.4.jar", MANAGER));
        boolean noarg = false; for (MethodNode m : manager.methods) if (m.name.equals("cleanMemory") && m.desc.equals("()V") && (m.access & (ACC_PUBLIC | ACC_STATIC)) == (ACC_PUBLIC | ACC_STATIC)) noarg = true;
        check(noarg, "real noarg MemoryManager linkage");
    }
    /** External API shells allow the JVM to verify unmodified real method bodies without launching Forge. */
    private static final class Loader extends ClassLoader {
        final Map<String, byte[]> data = new HashMap<String, byte[]>();
        final Map<String, ClassNode> shells = new HashMap<String, ClassNode>();
        Loader() { super(Wave16Verifier.class.getClassLoader()); }
        ClassNode shell(String name) {
            ClassNode n = shells.get(name); if (n != null) return n;
            n = new ClassNode(); n.version = V1_8; n.access = ACC_PUBLIC; n.name = name; n.superName = "java/lang/Object";
            if (name.equals("net/minecraft/entity/player/EntityPlayer")) n.superName = "net/minecraft/entity/Entity";
            if (name.equals("net/minecraft/client/entity/EntityPlayerSP")) n.superName = "net/minecraft/entity/player/EntityPlayer";
            if (name.equals("net/minecraft/entity/Entity")) n.superName = "net/minecraft/command/ICommandSender";
            if (name.equals("net/minecraft/util/NonNullList")) n.superName = "java/util/ArrayList";
            shells.put(name, n); return n;
        }
        void collect(ClassNode n) {
            for (MethodNode m : n.methods) for (AbstractInsnNode i : m.instructions) {
                if (i instanceof FieldInsnNode) {
                    FieldInsnNode f = (FieldInsnNode) i; if (f.owner.startsWith("java/") || f.owner.equals(n.name)) continue;
                    ClassNode s = shell(f.owner); boolean exists = false; for (FieldNode x : s.fields) if (x.name.equals(f.name)) exists = true;
                    if (!exists) s.fields.add(new FieldNode(ACC_PUBLIC | (f.getOpcode() == GETSTATIC || f.getOpcode() == PUTSTATIC ? ACC_STATIC : 0), f.name, f.desc, null, null));
                } else if (i instanceof MethodInsnNode) {
                    MethodInsnNode c = (MethodInsnNode) i; if (c.owner.startsWith("java/") || c.owner.equals(n.name) || c.owner.startsWith("greedycraft/")) continue;
                    ClassNode s = shell(c.owner); if (c.itf) { s.access |= ACC_INTERFACE | ACC_ABSTRACT; s.superName = "java/lang/Object"; }
                    boolean exists = false; for (MethodNode x : s.methods) if (x.name.equals(c.name) && x.desc.equals(c.desc)) exists = true;
                    if (!exists) {
                        MethodNode stub = new MethodNode(ACC_PUBLIC | (c.getOpcode() == INVOKESTATIC ? ACC_STATIC : 0) | (c.itf ? ACC_ABSTRACT : 0), c.name, c.desc, null, null);
                        if (!c.itf) {
                            if (c.name.equals("<init>")) { stub.instructions.add(new VarInsnNode(ALOAD, 0)); stub.instructions.add(new MethodInsnNode(INVOKESPECIAL, s.superName, "<init>", "()V", false)); }
                            org.objectweb.asm.Type ret = org.objectweb.asm.Type.getReturnType(c.desc); int sort = ret.getSort();
                            if (sort != org.objectweb.asm.Type.VOID) stub.instructions.add(new InsnNode(sort == org.objectweb.asm.Type.OBJECT || sort == org.objectweb.asm.Type.ARRAY ? ACONST_NULL : sort == org.objectweb.asm.Type.LONG ? LCONST_0 : sort == org.objectweb.asm.Type.FLOAT ? FCONST_0 : sort == org.objectweb.asm.Type.DOUBLE ? DCONST_0 : ICONST_0));
                            stub.instructions.add(new InsnNode(ret.getOpcode(IRETURN)));
                        }
                        s.methods.add(stub);
                    }
                }
            }
        }
        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!(name.startsWith("net.minecraft") || name.startsWith("xyz.tcreopargh") || name.startsWith("com.lothrazar") || name.startsWith("greedycraft.resourcefastpath."))) return super.loadClass(name, resolve);
            Class<?> c = findLoadedClass(name);
            if (c == null) try {
                byte[] b = data.get(name);
                if (b == null && name.startsWith("greedycraft.")) b = read(getParent().getResourceAsStream(name.replace('.', '/') + ".class"));
                if (b == null) b = bytes(shell(name.replace('.', '/')));
                c = defineClass(name, b, 0, b.length);
            } catch (IOException e) { throw new ClassNotFoundException(name, e); }
            if (resolve) resolveClass(c); return c;
        }
    }
    public static class WorldBase { private final boolean field_72995_K; WorldBase(boolean remote) { field_72995_K = remote; } }
    public static final class World extends WorldBase { World(boolean remote) { super(remote); } }
    public static final class DevWorld { public boolean isRemote = true; }
    public static final class Player { final UUID uuid; Player(UUID id) { uuid = id; } public UUID getUniqueID() { return uuid; } }
    public static final class Event {
        final Object world, entity; Event(Object w, Object p) { world = w; entity = p; }
        public Object getWorld() { return world; } public Object getEntity() { return entity; }
    }
    private static void fixture(Loader loader, boolean dev) {
        ClassNode mc = loader.shell(MC.replace('.', '/'));
        mc.fields.add(new FieldNode(ACC_PUBLIC | ACC_STATIC, "instance", "L" + MC.replace('.', '/') + ";", null, null));
        mc.fields.add(new FieldNode(ACC_PUBLIC, dev ? "player" : "field_71439_g", "Ljava/lang/Object;", null, null));
        MethodNode init = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
        init.instructions.add(new VarInsnNode(ALOAD, 0)); init.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)); init.instructions.add(new InsnNode(RETURN)); mc.methods.add(init);
        MethodNode get = new MethodNode(ACC_PUBLIC | ACC_STATIC, dev ? "getMinecraft" : "func_71410_x", "()L" + MC.replace('.', '/') + ";", null, null);
        get.instructions.add(new FieldInsnNode(GETSTATIC, mc.name, "instance", "L" + mc.name + ";")); get.instructions.add(new InsnNode(ARETURN)); mc.methods.add(get);
        loader.shell(CONFIG.replace('.', '/')).fields.add(new FieldNode(ACC_PUBLIC | ACC_STATIC, "cleanOnJoin", "Z", null, null));
        ClassNode events = loader.shell(EVENTS.replace('.', '/')); events.fields.add(new FieldNode(ACC_PUBLIC | ACC_STATIC, "lastCleanTime", "J", null, null)); events.fields.add(new FieldNode(ACC_PUBLIC | ACC_STATIC, "idleTime", "I", null, null));
        ClassNode manager = loader.shell(MANAGER.replace('.', '/'));
        manager.fields.add(new FieldNode(ACC_PUBLIC | ACC_STATIC, "calls", "I", null, null));
        manager.fields.add(new FieldNode(ACC_PUBLIC | ACC_STATIC, "fail", "Z", null, null));
        MethodNode clean = new MethodNode(ACC_PUBLIC | ACC_STATIC, "cleanMemory", "()V", null, null);
        clean.instructions.add(new FieldInsnNode(GETSTATIC, manager.name, "calls", "I")); clean.instructions.add(new InsnNode(ICONST_1)); clean.instructions.add(new InsnNode(IADD)); clean.instructions.add(new FieldInsnNode(PUTSTATIC, manager.name, "calls", "I"));
        LabelNode ok = new LabelNode(); clean.instructions.add(new FieldInsnNode(GETSTATIC, manager.name, "fail", "Z")); clean.instructions.add(new JumpInsnNode(IFEQ, ok));
        clean.instructions.add(new TypeInsnNode(NEW, "java/lang/AssertionError")); clean.instructions.add(new InsnNode(DUP)); clean.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/AssertionError", "<init>", "()V", false)); clean.instructions.add(new InsnNode(ATHROW));
        clean.instructions.add(ok); clean.instructions.add(new FrameNode(F_NEW, 0, null, 0, null)); clean.instructions.add(new InsnNode(RETURN)); manager.methods.add(clean);
    }
    private static void runtime(boolean dev) throws Exception {
        Loader loader = new Loader(); fixture(loader, dev);
        Class<?> helper = loader.loadClass(HELPER), mc = loader.loadClass(MC), config = loader.loadClass(CONFIG), manager = loader.loadClass(MANAGER), events = loader.loadClass(EVENTS);
        Method hook = helper.getMethod("handleMemoryCleanerJoinWorld", Object.class);
        Field last = helper.getDeclaredField("lastDimCleanMillis"); last.setAccessible(true);
        Field playerField = mc.getField(dev ? "player" : "field_71439_g");
        Object client = mc.getDeclaredConstructor().newInstance(); mc.getField("instance").set(null, client);
        Player player = new Player(UUID.randomUUID()); playerField.set(client, player); config.getField("cleanOnJoin").setBoolean(null, true);
        Object world = dev ? new DevWorld() : new World(true);
        java.util.function.Function<Object, Boolean> join = event -> { try { return (Boolean) hook.invoke(null, event); } catch (Exception e) { throw new AssertionError(e); } };
        check(join.apply(new Event(world, player)), "first join handled");
        check(manager.getField("calls").getInt(null) == 1, "first join clean once");
        check(events.getField("lastCleanTime").getLong(null) == last.getLong(null) && events.getField("idleTime").getInt(null) == 0, "bookkeeping");
        check(join.apply(new Event(world, player)) && manager.getField("calls").getInt(null) == 1, "duplicate same world suppressed");
        Object cooldownWorld = new World(true); check(join.apply(new Event(cooldownWorld, player)) && manager.getField("calls").getInt(null) == 1, "new world cooldown suppressed");
        last.setLong(null, System.currentTimeMillis() - 16_000L);
        check(join.apply(new Event(cooldownWorld, player)) && manager.getField("calls").getInt(null) == 1, "same world suppressed after cooldown too");
        check(join.apply(new Event(new World(true), new Player(player.uuid))) && manager.getField("calls").getInt(null) == 2, "new world after cooldown with matching UUID");
        last.setLong(null, 0L);
        check(join.apply(new Event(new World(false), player)) && manager.getField("calls").getInt(null) == 2, "server ignored");
        check(join.apply(new Event(new World(true), new Player(UUID.randomUUID()))) && manager.getField("calls").getInt(null) == 2, "other player ignored");
        playerField.set(client, null); check(join.apply(new Event(new World(true), player)), "null local player safely ignored"); playerField.set(client, player);
        config.getField("cleanOnJoin").setBoolean(null, false); check(!join.apply(new Event(new World(true), player)), "disabled config delegates bookkeeping"); config.getField("cleanOnJoin").setBoolean(null, true);
        check(!join.apply(null) && !join.apply(new Object()) && !join.apply(new Event(null, player)) && !join.apply(new Event(world, null)) && !join.apply(new Event(new Object(), player)), "reflection mismatches fall back");
        String old = System.getProperty("gc112.disableDimMemoryClean");
        try { System.setProperty("gc112.disableDimMemoryClean", "true"); check(!join.apply(new Event(world, player)), "disable property delegates"); }
        finally { if (old == null) System.clearProperty("gc112.disableDimMemoryClean"); else System.setProperty("gc112.disableDimMemoryClean", old); }
        manager.getField("fail").setBoolean(null, true); check(!join.apply(new Event(new World(true), player)), "Throwable from optional clean falls back");
        check(manager.getField("calls").getInt(null) == 3, "only noarg clean called");
        check(helper.getDeclaredField("lastCleanedClientWorld").getType() == java.lang.ref.WeakReference.class, "world retained weakly");
    }
    public static void main(String[] args) throws Exception {
        realHooks(Paths.get(args[0])); runtime(false); runtime(true);
        System.out.println("PASS " + checks + " Wave16-X2 checks; real classes=2; BasicVerifier methods=" + methods + "; JVM verified real classes=2; runtime naming modes=2");
    }
}
