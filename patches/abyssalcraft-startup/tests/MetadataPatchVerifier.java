import greedycraft.abyssalcraft.SupporterListPlugin;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.objectweb.asm.util.CheckClassAdapter;

/** Verifies real vendor methods and executes their offline prefix with the online tail isolated. */
public final class MetadataPatchVerifier implements Opcodes {
    static final String OFFLINE = "cleanroom.cache.offline";
    static final SupporterListPlugin PATCH = new SupporterListPlugin();
    static final Map<String, byte[]> VENDOR = new HashMap<>();
    static int assertions, methods, probes, online;

    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        String[] targets = {
            "technicianlp.reauth.VersionChecker",
            "com.therandomlabs.randomtweaks.client.CapeHandler",
            "shadows.placebo.patreon.PatreonManager",
            "hellfirepvp.astralsorcery.common.base.patreon.PatreonDataManager",
            "moze_intel.projecte.network.ThreadCheckUUID",
            "org.cyclops.cyclopscore.tracking.ImportantUsers",
            "org.cyclops.cyclopscore.tracking.Versions",
            "org.cyclops.cyclopscore.tracking.Versions$1",
            "de.ellpeck.actuallyadditions.mod.misc.special.ThreadSpecialFetcher",
            "de.ellpeck.actuallyadditions.mod.misc.special.SpecialRenderInit",
            "me.ichun.mods.ichunutil.common.thread.ThreadGetResources",
            "me.ichun.mods.ichunutil.common.core.ProxyCommon",
            "xyz.tcreopargh.versioner.proxy.CommonProxy",
            "xyz.tcreopargh.versioner.proxy.CommonProxy$init$1"
        };
        index(root, targets);
        for (String target : targets) {
            ClassNode before = StartupPatchVerifier.read(VENDOR.get(target));
            byte[] afterBytes = checked(target, VENDOR.get(target));
            ClassNode after = StartupPatchVerifier.read(afterBytes);
            int tested = 0;
            for (MethodNode method : after.methods) {
                MethodNode old = StartupPatchVerifier.find(before, method.name, method.desc);
                if (old != null && StartupPatchVerifier.text(old).equals(StartupPatchVerifier.text(method))) continue;
                methods++;
                new Analyzer<BasicValue>(new BasicVerifier()).analyze(after.name, method);
                JumpInsnNode branch = offlineBranch(method);
                if (branch == null) {
                    check(containsCall(method, "gc112$startPeripheralWorker"), "spawner delegates only its optional worker");
                    continue;
                }
                // Removing the inserted prefix must recover the complete, untouched online method.
                if (old != null) {
                    MethodNode tail = copy(method);
                    JumpInsnNode copied = offlineBranch(tail);
                    while (tail.instructions.getFirst() != copied.label) tail.instructions.remove(tail.instructions.getFirst());
                    check(normalized(old).equals(normalized(tail)), "vendor online body retained: " + target + "." + method.name);
                }
                probe(after, method);
                tested++;
            }
            check(tested > 0, "offline guard executed: " + target);
        }
        System.clearProperty(OFFLINE);
        System.out.println("PASS: metadata/peripheral: " + assertions + " assertions; 14 real vendor classes, "
                + methods + " changed methods verified/idempotent; " + probes + " offline/online guard probes");
        System.out.println("PASS: ReAuth flags/timestamp, randomtweaks, placebo, AstralSorcery completion, ProjectE client/server completion retained");
        System.out.println("PASS: CyclopsCore, ActuallyAdditions, iChunUtil and Versioner optional workers guarded; caller gameplay bodies retained");
    }

    static void index(Path root, String... targets) throws Exception {
        Set<String> needed = new HashSet<>(Arrays.asList(targets));
        try (java.util.stream.Stream<Path> jars = Files.list(root.resolve("instance/game/mods"))) {
            for (Path jar : (Iterable<Path>) jars.filter(p -> p.toString().endsWith(".jar"))::iterator) {
                try (ZipFile zip = new ZipFile(jar.toFile())) {
                    for (String target : needed) {
                        ZipEntry entry = zip.getEntry(target.replace('.', '/') + ".class");
                        if (entry == null) continue;
                        try (InputStream input = zip.getInputStream(entry)) { VENDOR.put(target, StartupPatchVerifier.readAll(input)); }
                    }
                }
            }
        }
        for (String target : targets) check(VENDOR.containsKey(target), "vendor class exists: " + target);
    }

    static byte[] checked(String target, byte[] bytes) {
        check(bytes != null, "vendor input");
        byte[] after = PATCH.transform(target, target, bytes);
        check(!Arrays.equals(bytes, after), "class patched: " + target);
        check(Arrays.equals(after, PATCH.transform(target, target, after)), "idempotent: " + target);
        new ClassReader(after).accept(new CheckClassAdapter(new ClassWriter(0), false), ClassReader.EXPAND_FRAMES);
        return after;
    }

    static MethodNode copy(MethodNode source) {
        MethodNode result = new MethodNode(source.access, source.name, source.desc, source.signature, source.exceptions.toArray(new String[0]));
        source.accept(result); return result;
    }

    static String normalized(MethodNode source) {
        MethodNode method = copy(source);
        Set<LabelNode> labels = new HashSet<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof JumpInsnNode) labels.add(((JumpInsnNode) insn).label);
            if (insn instanceof TableSwitchInsnNode) {
                labels.add(((TableSwitchInsnNode) insn).dflt); labels.addAll(((TableSwitchInsnNode) insn).labels);
            }
            if (insn instanceof LookupSwitchInsnNode) {
                labels.add(((LookupSwitchInsnNode) insn).dflt); labels.addAll(((LookupSwitchInsnNode) insn).labels);
            }
        }
        for (TryCatchBlockNode block : method.tryCatchBlocks) { labels.add(block.start); labels.add(block.end); labels.add(block.handler); }
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof FrameNode || insn instanceof LineNumberNode
                    || (insn instanceof LabelNode && !labels.contains(insn))) method.instructions.remove(insn);
        }
        if (method.localVariables != null) method.localVariables.clear();
        method.maxStack = method.maxLocals = 0;
        return StartupPatchVerifier.text(method);
    }

    static JumpInsnNode offlineBranch(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof LdcInsnNode && OFFLINE.equals(((LdcInsnNode) insn).cst)) {
                AbstractInsnNode branch = insn.getNext().getNext();
                check(branch instanceof JumpInsnNode && branch.getOpcode() == IFEQ, "offline branch shape");
                return (JumpInsnNode) branch;
            }
        }
        return null;
    }

    static boolean containsCall(MethodNode method, String name) {
        for (AbstractInsnNode insn : method.instructions)
            if (insn instanceof MethodInsnNode && name.equals(((MethodInsnNode) insn).name)) return true;
        return false;
    }

    static void probe(ClassNode source, MethodNode method) throws Exception {
        ClassNode type = StartupPatchVerifier.read(StartupPatchVerifier.write(source));
        MethodNode guard = null;
        for (MethodNode m : type.methods) if (m.name.equals(method.name) && m.desc.equals(method.desc)) guard = m;
        JumpInsnNode branch = offlineBranch(guard);
        AbstractInsnNode frame = branch.label.getNext();
        while (!(frame instanceof FrameNode) && frame.getOpcode() < 0) frame = frame.getNext();
        check(frame instanceof FrameNode, "offline join has a frame");
        while (frame.getNext() != null) guard.instructions.remove(frame.getNext());
        guard.instructions.add(new MethodInsnNode(INVOKESTATIC, "MetadataPatchVerifier", "reachedOnline", "()V", false));
        guard.instructions.add(new InsnNode(RETURN));
        guard.tryCatchBlocks.clear();
        if (guard.localVariables != null) guard.localVariables.clear();
        guard.access = ACC_PUBLIC | (guard.access & ACC_STATIC);
        type.methods.clear(); type.methods.add(guard);
        type.fields.removeIf(f -> !(f.desc.equals("Z") || f.desc.equals("J")));
        for (FieldNode field : type.fields) field.access = ACC_PUBLIC | (field.access & ACC_STATIC);
        type.superName = "java/lang/Object"; type.interfaces.clear(); type.access = ACC_PUBLIC;
        type.innerClasses.clear(); type.outerClass = null; type.outerMethod = null; type.outerMethodDesc = null;
        MethodNode constructor = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.instructions.add(new VarInsnNode(ALOAD, 0));
        constructor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        constructor.instructions.add(new InsnNode(RETURN)); type.methods.add(constructor);
        final String owner = type.name, renamed = "OfflineProbe" + probes++;
        byte[] data = StartupPatchVerifier.remap(StartupPatchVerifier.write(type), new Remapper() {
            @Override public String map(String name) {
                if (owner.equals(name)) return renamed;
                if ("hellfirepvp/astralsorcery/common/base/patreon/PatreonEffectHelper".equals(name)) return "MetadataPatchVerifier$PatreonState";
                if ("net/minecraftforge/client/event/ModelRegistryEvent".equals(name)) return "java/lang/Object";
                return name;
            }
        });
        Class<?> clazz = new Loader().define(renamed, data);
        Method entry = null;
        for (Method m : clazz.getDeclaredMethods()) if (m.getName().equals(method.name)) entry = m;
        Object instance = (guard.access & ACC_STATIC) == 0 ? clazz.getConstructor().newInstance() : null;
        Object[] arguments = new Object[entry.getParameterCount()];
        online = 0; PatreonState.loadingFinished = false;
        System.setProperty(OFFLINE, "true");
        entry.invoke(instance, arguments);
        check(online == 0, "offline returns before vendor tail");
        if (owner.equals("technicianlp/reauth/VersionChecker")) {
            check(clazz.getField("isLatestVersion").getBoolean(null) && clazz.getField("isVersionAllowed").getBoolean(null), "ReAuth offline completion");
            check(!clazz.getField("forgeCheck").getBoolean(null) && clazz.getField("run").getLong(null) > 0, "ReAuth timestamp/Forge state");
        } else if (owner.contains("PatreonDataManager")) {
            check(PatreonState.loadingFinished, "AstralSorcery never waits on offline fetch");
        } else if (owner.contains("ThreadCheckUUID")) {
            check(clazz.getField("hasRunClient").getBoolean(null) && !clazz.getField("hasRunServer").getBoolean(null), "ProjectE client completion only");
            clazz.getField("isServerSide").setBoolean(instance, true); entry.invoke(instance, arguments);
            check(clazz.getField("hasRunClient").getBoolean(null) && clazz.getField("hasRunServer").getBoolean(null), "ProjectE retains other-side state");
        }
        System.setProperty(OFFLINE, "false"); entry.invoke(instance, arguments);
        check(online == 1, "online delegates to original tail");
        System.clearProperty(OFFLINE); entry.invoke(instance, arguments);
        check(online == 2, "unset property retains online default");
    }

    public static void reachedOnline() { online++; }
    public static final class PatreonState { public static boolean loadingFinished; }
    static final class Loader extends ClassLoader { Class<?> define(String name, byte[] bytes) { return defineClass(name, bytes, 0, bytes.length); } }
    static void check(boolean value, String message) { assertions++; if (!value) throw new AssertionError(message); }
}
