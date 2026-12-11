import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;
import net.minecraftforge.fml.common.*;
import net.minecraftforge.fml.common.discovery.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.objectweb.asm.util.*;

/** Focused integration tests, reusing the installed discovery layer's fixtures. */
public final class W12Tests implements Opcodes {
    static int checks, verifiedMethods;
    static Method open;
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
    static FileSystem readOnly(Path path) throws Exception {
        try { return (FileSystem) open.invoke(null, path); }
        catch (InvocationTargetException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw (Error) cause;
        }
    }
    static ClassNode node(JarFile jar, String name) throws Exception {
        ClassNode n = new ClassNode();
        new ClassReader(jar.getInputStream(jar.getJarEntry(name + ".class"))).accept(n, 0);
        return n;
    }
    static String trace(MethodNode method) {
        Textifier text = new Textifier();
        method.accept(new TraceMethodVisitor(text));
        StringWriter out = new StringWriter();
        text.print(new PrintWriter(out));
        return out.toString();
    }
    static boolean oldCall(MethodInsnNode m) {
        return m.getOpcode() == INVOKESTATIC && m.owner.equals("java/nio/file/FileSystems")
                && m.name.equals("newFileSystem") && m.desc.equals(PatchCleanroomW12.OLD);
    }
    static void verify(Path candidate, Path original) throws Exception {
        try (JarFile jar = new JarFile(candidate.toFile()); JarFile old = new JarFile(original.toFile())) {
            for (String name : PatchCleanroomW12.TARGETS) {
                ClassNode n = node(jar, name), before = node(old, name);
                check(n.version == before.version, "class version");
                for (MethodNode method : n.methods) {
                    new Analyzer<BasicValue>(new BasicVerifier()).analyze(n.name, method);
                    verifiedMethods++;
                }
                // Reflection forces verification of every method under -Xverify:all.
                Class.forName(name.replace('/', '.'), false, W12Tests.class.getClassLoader()).getDeclaredMethods();
                if (name.equals(PatchCleanroomW12.CRAFT)) {
                    int oldCalls = 0, newCalls = 0, expected = 0;
                    for (MethodNode m : n.methods) for (AbstractInsnNode insn : m.instructions)
                        if (insn instanceof MethodInsnNode) {
                            MethodInsnNode call = (MethodInsnNode) insn;
                            if (oldCall(call)) oldCalls++;
                            if (call.owner.equals(PatchCleanroomW12.INDEX) && call.name.equals("openReadOnlyZipFs")) {
                                newCalls++;
                                check(Arrays.asList("loadFactories", "findFiles", "loadContext").contains(m.name), "redirect location");
                                check(call.desc.equals(PatchCleanroomW12.OPEN) && insn.getPrevious().getOpcode() == POP, "redirect stack shape");
                            }
                        }
                    check(oldCalls == 0 && newCalls == 3, "CraftingHelper call counts");
                    // Compare complete instruction, frame, exception and debug structure with
                    // the original after applying precisely the requested POP/call substitution.
                    for (int i = 0; i < before.methods.size(); i++) {
                        MethodNode m = before.methods.get(i);
                        for (AbstractInsnNode insn : m.instructions.toArray()) if (insn instanceof MethodInsnNode && oldCall((MethodInsnNode) insn)) {
                            m.instructions.insertBefore(insn, new InsnNode(POP));
                            m.instructions.set(insn, new MethodInsnNode(INVOKESTATIC, PatchCleanroomW12.INDEX,
                                    "openReadOnlyZipFs", PatchCleanroomW12.OPEN, false));
                            expected++;
                        }
                        check(trace(m).equals(trace(n.methods.get(i))), "crafting instructions/frames/tables: " + m.name);
                    }
                    check(expected == 3, "original call count");
                }
                if (name.equals(PatchCleanroomW12.DISC)) for (MethodNode m : n.methods)
                    if (m.name.equals("exploreModCandidates")) {
                        check(m.maxStack == 3 && m.maxLocals == 3 && m.tryCatchBlocks.isEmpty()
                                && (m.localVariables == null || m.localVariables.isEmpty()), "discovery Code shape");
                        List<Integer> ops = new ArrayList<Integer>();
                        for (AbstractInsnNode insn : m.instructions) if (insn.getOpcode() >= 0) ops.add(insn.getOpcode());
                        check(ops.equals(Arrays.asList(ALOAD, ALOAD, GETFIELD, ALOAD, INVOKESTATIC, ARETURN)), "discovery exact instructions");
                    }
            }
        }
        System.out.println("VERIFY BasicVerifier + JVM -Xverify:all: 3 classes, " + verifiedMethods + " methods; CraftingHelper old=0 new=3");
    }
    static void discovery(Path work) throws Exception {
        ModContainerFactory.instance().registerContainerType(org.objectweb.asm.Type.getType(Mod.class), W11Tests.OfflineMod.class);
        List<Path> paths = new ArrayList<Path>();
        for (int i = 0; i < 20; i++) {
            Path path = work.resolve("fixture-" + i + ".jar");
            W11Tests.zip(path, "fixture/p" + i + "/Example.class", W11Tests.fixtureClass(i, i % 5 > 1));
            paths.add(path);
        }
        Class<?> type = Class.forName(PatchCleanroomW12.DISC.replace('/', '.'));
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        Field singleton = unsafeType.getDeclaredField("theUnsafe"); singleton.setAccessible(true);
        Object unsafe = singleton.get(null);
        Object discoverer = unsafeType.getMethod("allocateInstance", Class.class).invoke(unsafe, type);
        ASMDataTable actualTable = new ASMDataTable(), expectedTable = new ASMDataTable();
        Field field = type.getDeclaredField("asmDataTable"); field.setAccessible(true); field.set(discoverer, actualTable);
        Method method = type.getDeclaredMethod("exploreModCandidates", List.class, List.class); method.setAccessible(true);
        List<File> actualLibs = new ArrayList<File>(), expectedLibs = new ArrayList<File>();
        List<ModCandidate> actualCandidates = W11Tests.candidates(paths), expectedCandidates = W11Tests.candidates(paths);
        List<ModContainer> actual = (List<ModContainer>) method.invoke(discoverer, actualCandidates, actualLibs);
        List<ModContainer> expected = ParallelModDiscoverer.identifyMods(expectedCandidates, expectedTable, expectedLibs);
        W11Tests.compare(expectedTable, actualTable, expected, actual, expectedLibs, actualLibs, actualCandidates);
        check(actual.size() == 12 && actualLibs.size() == 8, "20 candidate results");
        check(actualTable.getAll("fixture.Marker").size() == 20 && actualTable.getAll("net.minecraftforge.fml.common.Mod").size() == 12, "nonempty ASM table merge");
        System.out.println("DISCOVERY PASS 20 synthetic JARs, 12 mods, 8 non-mod libraries, annotation/package/container parity checks=" + W11Tests.checks);
    }
    static byte[] bytes(InputStream in) throws Exception {
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int n;
            while ((n = stream.read(buffer)) != -1) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }
    static void zipfs(Path jarPath, boolean complete) throws Exception {
        FileSystem first = readOnly(jarPath), second = null;
        try {
            second = readOnly(jarPath);
            check(first != second && first.isOpen() && second.isOpen(), "independent concurrent ZipFS");
            check(first.isReadOnly() && second.isReadOnly(), "readOnly ZipFS");
            try (JarFile jar = new JarFile(jarPath.toFile())) {
                Enumeration<JarEntry> entries = jar.entries();
                int read = 0;
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    if (entry.isDirectory()) continue;
                    byte[] expected = bytes(jar.getInputStream(entry));
                    check(Arrays.equals(expected, Files.readAllBytes(first.getPath("/" + entry.getName()))), "entry content first: " + entry.getName());
                    check(Arrays.equals(expected, Files.readAllBytes(second.getPath("/" + entry.getName()))), "entry content second");
                    read++;
                    if (!complete && read >= 2) break;
                }
                check(read > 0, "read coverage");
            }
            try {
                Files.write(first.getPath("/w12-must-not-write"), new byte[] {1});
                throw new AssertionError("write allowed");
            } catch (ReadOnlyFileSystemException expected) { checks++; }
            first.close();
            check(!first.isOpen() && second.isOpen() && Files.exists(second.getPath("/")), "independent close");
        } finally {
            first.close();
            if (second != null) second.close();
        }
        check(!first.isOpen() && second != null && !second.isOpen(), "clean close");
    }
    static long time(Path path, boolean ro) throws Exception {
        long start = System.nanoTime();
        try (FileSystem fs = ro ? readOnly(path) : FileSystems.newFileSystem(path, (ClassLoader) null)) {
            if (!fs.isOpen()) throw new AssertionError("closed FS");
        }
        return System.nanoTime() - start;
    }
    public static void main(String[] args) throws Exception {
        Path candidate = Paths.get(args[0]), original = Paths.get(args[1]), mods = Paths.get(args[2]), work = Paths.get(args[3]);
        verify(candidate, original);
        open = Class.forName(PatchCleanroomW12.INDEX.replace('/', '.')).getMethod("openReadOnlyZipFs", Path.class);
        discovery(work);
        List<Path> real = new ArrayList<Path>();
        try (java.util.stream.Stream<Path> paths = Files.list(mods)) {
            paths.filter(p -> p.toString().endsWith(".jar")).sorted().forEach(real::add);
        }
        check(real.size() >= 100, "100 real JARs available");
        Path chicken = null;
        for (Path path : real) if (path.getFileName().toString().startsWith("CodeChickenLib-")) { chicken = path; break; }
        check(chicken != null, "CodeChickenLib fixture");
        real.remove(chicken); real.add(0, chicken);
        real = new ArrayList<Path>(real.subList(0, 100));
        for (int i = 0; i < real.size(); i++) zipfs(real.get(i), i == 0);
        System.out.println("ZIPFS PASS 100 real JARs: readonly/write rejection, simultaneous opens, content parity and closes; all CodeChickenLib files compared");
        for (int i = 0; i < 10; i++) { time(real.get(i), false); time(real.get(i), true); }
        long normal = 0, readonly = 0;
        for (int i = 0; i < 100; i++) {
            if (i % 2 == 0) { normal += time(real.get(i), false); readonly += time(real.get(i), true); }
            else { readonly += time(real.get(i), true); normal += time(real.get(i), false); }
        }
        double speedup = (double) normal / readonly;
        System.out.printf(Locale.ROOT, "BENCHMARK 100 real JARs paired/alternating: default_ms=%.3f readonly_ms=%.3f speedup=%.3fx%n", normal / 1e6, readonly / 1e6, speedup);
        String json = String.format(Locale.ROOT,
                "{\"checks\":%d,\"discovery_parity_checks\":%d,\"synthetic_jars\":20,\"verified_classes\":3,\"verified_methods\":%d,"
                + "\"asm_basic_verifier\":\"passed\",\"jvm_verify_all\":\"passed\",\"discovery_parity\":\"passed\","
                + "\"zipfs_checks\":\"passed\",\"crafting_old_calls\":0,\"crafting_new_calls\":3,\"benchmark_jars\":100,"
                + "\"default_ms\":%.3f,\"readonly_ms\":%.3f,\"speedup\":%.4f}",
                checks, W11Tests.checks, verifiedMethods, normal / 1e6, readonly / 1e6, speedup);
        Files.write(work.resolve("tests.json"), json.getBytes("UTF-8"));
        System.out.println("PASS checks=" + checks + " + discovery parity=" + W11Tests.checks);
    }
}
