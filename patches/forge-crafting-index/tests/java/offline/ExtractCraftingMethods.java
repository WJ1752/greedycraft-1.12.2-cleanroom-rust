package offline;

import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceMethodVisitor;

/** Copies the real method trees, without remapping owners or computing frames. */
public final class ExtractCraftingMethods implements Opcodes {
    static final String OWNER = "net/minecraftforge/common/crafting/CraftingHelper";
    static final String INDEX = "net/minecraftforge/common/crafting/CraftingJarIndex";
    static final String MOD = "Lnet/minecraftforge/fml/common/ModContainer;";
    static final String FIND = "(" + MOD + "Ljava/lang/String;Ljava/util/function/Function;"
            + "Ljava/util/function/BiFunction;ZZ)Z";
    static final String FACTORIES = "(" + MOD + "Ljava/lang/String;[L" + OWNER + "$FactoryLoader;)V";

    private ExtractCraftingMethods() {}

    static ClassNode read(Path jar) throws Exception {
        try (JarFile input = new JarFile(jar.toFile());
                InputStream stream = input.getInputStream(input.getJarEntry(OWNER + ".class"))) {
            ClassNode node = new ClassNode(ASM9);
            new ClassReader(stream).accept(node, 0);
            return node;
        }
    }

    static MethodNode method(ClassNode type, String name, String descriptor) {
        MethodNode result = null;
        for (MethodNode method : type.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                TestSupport.require(result == null, "Duplicate exact method " + name + descriptor);
                result = method;
            }
        }
        TestSupport.require(result != null, "Missing exact method " + name + descriptor);
        return result;
    }

    static String trace(MethodNode method) {
        Textifier textifier = new Textifier();
        method.accept(new TraceMethodVisitor(textifier));
        StringWriter text = new StringWriter();
        textifier.print(new PrintWriter(text));
        return text.toString();
    }

    private static void rejectOwner(Object constant) {
        if (constant instanceof Handle) {
            Handle handle = (Handle) constant;
            TestSupport.require(!handle.getOwner().startsWith(OWNER), "Extraction references original method handle");
            TestSupport.require(!handle.getDesc().contains(OWNER), "Extraction references original handle type");
        } else if (constant instanceof Type) {
            TestSupport.require(!((Type) constant).getDescriptor().contains(OWNER), "Extraction loads original type");
        }
    }

    private static void independent(MethodNode method) {
        for (AbstractInsnNode instruction : method.instructions) {
            String owner = null;
            String descriptor = "";
            if (instruction instanceof MethodInsnNode) {
                owner = ((MethodInsnNode) instruction).owner;
                descriptor = ((MethodInsnNode) instruction).desc;
            } else if (instruction instanceof FieldInsnNode) {
                owner = ((FieldInsnNode) instruction).owner;
                descriptor = ((FieldInsnNode) instruction).desc;
            } else if (instruction instanceof TypeInsnNode) {
                owner = ((TypeInsnNode) instruction).desc;
            } else if (instruction instanceof LdcInsnNode) {
                rejectOwner(((LdcInsnNode) instruction).cst);
            } else if (instruction instanceof InvokeDynamicInsnNode) {
                InvokeDynamicInsnNode dynamic = (InvokeDynamicInsnNode) instruction;
                rejectOwner(dynamic.bsm);
                for (Object argument : dynamic.bsmArgs) rejectOwner(argument);
                descriptor = dynamic.desc;
            }
            TestSupport.require(owner == null || !owner.startsWith(OWNER),
                    "findFiles requires original CraftingHelper; refusing bytecode rewrite");
            TestSupport.require(!descriptor.contains(OWNER), "findFiles descriptor references original owner");
        }
    }

    static Map<String, Object> extract(ClassNode source, MethodNode method, String name, Path output) throws Exception {
        TestSupport.require((method.access & (ACC_PUBLIC | ACC_STATIC)) == (ACC_PUBLIC | ACC_STATIC),
                "Expected public static six-argument method");
        independent(method);
        new Analyzer<BasicValue>(new BasicVerifier()).analyze(name, method);
        // No constructor, fields, <clinit>, owner remapper, COMPUTE_FRAMES or COMPUTE_MAXS.
        ClassWriter writer = new ClassWriter(0);
        writer.visit(source.version, ACC_PUBLIC | ACC_FINAL | ACC_SUPER, name, null, "java/lang/Object", null);
        method.accept(writer);
        writer.visitEnd();
        byte[] bytes = writer.toByteArray();
        ClassNode emitted = new ClassNode(ASM9);
        new ClassReader(bytes).accept(emitted, 0);
        String originalTrace = trace(method);
        TestSupport.require(originalTrace.equals(trace(method(emitted, "findFiles", FIND))),
                "Extraction changed instruction operands, frames, debug data or exception tables");
        TestSupport.require(source.version == emitted.version && emitted.methods.size() == 1
                && emitted.fields.isEmpty(), "Extraction changed class version or added initialization");
        Path target = output.resolve(name + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, bytes);
        Files.write(output.resolve(name.substring(name.lastIndexOf('/') + 1) + ".method.txt"),
                originalTrace.getBytes(StandardCharsets.UTF_8));
        return TestSupport.map("class", name, "classfile_major", source.version & 65535,
                "method_descriptor", FIND, "instruction_nodes", method.instructions.size(),
                "exception_handlers", method.tryCatchBlocks.size(), "unchanged_asm_trace", true,
                "method_trace_sha256", TestSupport.hex(MessageDigest.getInstance("SHA-256")
                        .digest(originalTrace.getBytes(StandardCharsets.UTF_8))));
    }

    static int calls(MethodNode method, String owner, String name) {
        int count = 0;
        for (AbstractInsnNode node : method.instructions) {
            if (!(node instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) node;
            if (owner.equals(call.owner) && name.equals(call.name)) count++;
        }
        return count;
    }

    /** Both ordinary and exceptional CFG edges must cross clear() on every exit. */
    static Map<String, Object> cleanup(MethodNode method) {
        AbstractInsnNode[] code = method.instructions.toArray();
        Map<AbstractInsnNode, Integer> positions = new HashMap<AbstractInsnNode, Integer>();
        for (int index = 0; index < code.length; index++) positions.put(code[index], index);
        ArrayDeque<Integer> pending = new ArrayDeque<Integer>();
        BitSet seen = new BitSet(code.length * 2);
        pending.add(0);
        int returns = 0;
        int rethrows = 0;
        while (!pending.isEmpty()) {
            int state = pending.remove();
            if (seen.get(state)) continue;
            seen.set(state);
            int index = state / 2;
            boolean cleared = (state & 1) != 0;
            AbstractInsnNode node = code[index];
            int opcode = node.getOpcode();
            boolean isClear = node instanceof MethodInsnNode && INDEX.equals(((MethodInsnNode) node).owner)
                    && "clear".equals(((MethodInsnNode) node).name)
                    && "()V".equals(((MethodInsnNode) node).desc);
            if (node instanceof MethodInsnNode || node instanceof InvokeDynamicInsnNode) cleared = isClear;
            if (opcode >= IRETURN && opcode <= RETURN) {
                TestSupport.require(cleared, "loadRecipes has a normal exit before cache cleanup");
                returns++;
                continue;
            }
            if (canThrow(opcode) && !isClear) {
                boolean caughtAll = false;
                for (TryCatchBlockNode handler : method.tryCatchBlocks) {
                    if (index < positions.get(handler.start) || index >= positions.get(handler.end)) continue;
                    pending.add(positions.get(handler.handler) * 2 + (cleared ? 1 : 0));
                    if (handler.type == null || handler.type.equals("java/lang/Throwable")) { caughtAll = true; break; }
                }
                TestSupport.require(caughtAll || cleared, "loadRecipes can throw before finally clear at opcode " + index);
                if (opcode == ATHROW) { if (!caughtAll) rethrows++; continue; }
            }
            if (node instanceof JumpInsnNode) {
                TestSupport.require(opcode != JSR, "Legacy JSR lifecycle unsupported");
                pending.add(positions.get(((JumpInsnNode) node).label) * 2 + (cleared ? 1 : 0));
                if (opcode == GOTO) continue;
            } else if (node instanceof TableSwitchInsnNode) {
                TableSwitchInsnNode table = (TableSwitchInsnNode) node;
                pending.add(positions.get(table.dflt) * 2 + (cleared ? 1 : 0));
                for (LabelNode label : table.labels) pending.add(positions.get(label) * 2 + (cleared ? 1 : 0));
                continue;
            } else if (node instanceof LookupSwitchInsnNode) {
                LookupSwitchInsnNode table = (LookupSwitchInsnNode) node;
                pending.add(positions.get(table.dflt) * 2 + (cleared ? 1 : 0));
                for (LabelNode label : table.labels) pending.add(positions.get(label) * 2 + (cleared ? 1 : 0));
                continue;
            }
            TestSupport.require(index + 1 < code.length, "Lifecycle falls off method end");
            pending.add((index + 1) * 2 + (cleared ? 1 : 0));
        }
        TestSupport.require(returns > 0 && rethrows > 0, "Expected normal and exceptional cleanup exits");
        return TestSupport.map("cfg_states", seen.cardinality(), "normal_exits", returns,
                "exceptional_exits", rethrows, "all_exits_clear", true);
    }

    static boolean canThrow(int opcode) {
        return (opcode >= IALOAD && opcode <= SALOAD) || (opcode >= IASTORE && opcode <= SASTORE)
                || opcode == IDIV || opcode == LDIV || opcode == IREM || opcode == LREM
                || (opcode >= GETSTATIC && opcode <= INVOKEDYNAMIC) || opcode == NEW
                || opcode == NEWARRAY || opcode == ANEWARRAY || opcode == ARRAYLENGTH
                || opcode == ATHROW || opcode == CHECKCAST || opcode == MONITORENTER
                || opcode == MONITOREXIT || opcode == MULTIANEWARRAY;
    }

    static void lifecycleProbe(ClassNode candidate, ClassNode baseline, Path directory) throws Exception {
        MethodNode lifecycle = method(candidate, "loadRecipes", "(Z)V");
        MethodInsnNode originalCall = null;
        for (AbstractInsnNode node : lifecycle.instructions) {
            if (!(node instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) node;
            if (call.owner.equals(OWNER) && call.desc.equals("(Z)V")) {
                TestSupport.require(originalCall == null, "Ambiguous recipe lifecycle delegate");
                originalCall = call;
            }
        }
        TestSupport.require(originalCall != null, "Expected recipe lifecycle wrapper");
        TestSupport.require(trace(method(baseline, "loadRecipes", "(Z)V")).equals(
                trace(method(candidate, originalCall.name, "(Z)V"))), "Original recipe loader was changed");
        ClassWriter writer = new ClassWriter(0);
        writer.visit(candidate.version, ACC_PUBLIC | ACC_SUPER, OWNER, null, "java/lang/Object", null);
        lifecycle.accept(writer);
        MethodVisitor probe = writer.visitMethod(ACC_PUBLIC | ACC_STATIC, originalCall.name, "(Z)V", null, null);
        probe.visitCode();
        probe.visitVarInsn(ILOAD, 0);
        probe.visitMethodInsn(INVOKESTATIC, "offline/LifecycleProbe", "run", "(Z)V", false);
        probe.visitInsn(RETURN);
        probe.visitMaxs(1, 1);
        probe.visitEnd();
        writer.visitEnd();
        byte[] bytes = writer.toByteArray();
        ClassNode emitted = new ClassNode(ASM9);
        new ClassReader(bytes).accept(emitted, 0);
        TestSupport.require(trace(lifecycle).equals(trace(method(emitted, "loadRecipes", "(Z)V"))),
                "Lifecycle extraction modified wrapper bytecode");
        Path target = directory.resolve(OWNER + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, bytes);
    }

    public static void main(String[] arguments) throws Exception {
        TestSupport.require(arguments.length == 5, "Expected baseline.jar candidate.jar|- classes lifecycle-dir report.json");
        Path baselinePath = Paths.get(arguments[0]);
        Path classes = Paths.get(arguments[2]);
        ClassNode baseline = read(baselinePath);
        Map<String, Object> report = TestSupport.map("baseline_sha256", TestSupport.sha256(baselinePath));
        report.put("before", extract(baseline, method(baseline, "findFiles", FIND),
                "offline/BeforeCraftingHelper", classes));
        if (!arguments[1].equals("-")) {
            Path candidatePath = Paths.get(arguments[1]);
            ClassNode candidate = read(candidatePath);
            TestSupport.require(candidate.version == baseline.version, "Candidate changed CraftingHelper class version");
            MethodNode find = method(candidate, "findFiles", FIND);
            TestSupport.require(calls(find, INDEX, "mayContain") == 1, "Missing/duplicate findFiles preflight");
            TestSupport.require(calls(method(candidate, "loadFactories", FACTORIES), INDEX, "mayContainFactories") == 1,
                    "Missing/duplicate loadFactories preflight");
            TestSupport.require(calls(method(baseline, "findFiles", FIND), INDEX, "mayContain") == 0, "Baseline already patched");
            report.put("candidate_sha256", TestSupport.sha256(candidatePath));
            report.put("after", extract(candidate, find, "offline/AfterCraftingHelper", classes));
            report.put("lifecycle", cleanup(method(candidate, "loadRecipes", "(Z)V")));
            lifecycleProbe(candidate, baseline, Paths.get(arguments[3]));
            report.put("factory_guard_present", true);
            report.put("original_loadRecipes_unchanged", true);
        }
        TestSupport.writeJson(Paths.get(arguments[4]), report);
        System.out.println("EXTRACTED actual six-argument methods; unchanged ASM traces/frames/handlers verified");
    }
}
