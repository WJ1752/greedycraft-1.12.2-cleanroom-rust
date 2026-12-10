import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceMethodVisitor;

/** Preservation proof on actual JAR methods, plus executable scope/stack-map fixtures. */
public final class LoggerBytecodeProof implements Opcodes {
    private static int untouched;
    private static int restored;

    public static void main(String[] args) throws Exception {
        Path output = Paths.get(args[1]);
        try (JarFile baseline = new JarFile(args[0])) {
            for (String name : Arrays.asList("crafttweaker/api/logger/FileLogger",
                    "crafttweaker/mc1120/logger/MCLogger", PatchCraftTweakerLogger.TWEAKER,
                    PatchCraftTweakerLogger.MOD)) {
                ClassNode before = JeiFoamPatchIO.read(baseline, name);
                ClassNode after = new ClassNode();
                new ClassReader(Files.readAllBytes(output.resolve(name + ".class"))).accept(after, 0);
                require(before.version == V1_8 && after.version == V1_8, "class version changed");
                require(before.access == after.access && before.interfaces.equals(after.interfaces)
                        && before.superName.equals(after.superName), "public class contract changed");
                require(fields(before).equals(fields(after)), "fields changed");
                require(before.methods.size() == after.methods.size(), "method count changed");
                for (int i = 0; i < before.methods.size(); i++) {
                    MethodNode oldMethod = before.methods.get(i);
                    MethodNode newMethod = after.methods.get(i);
                    require(oldMethod.name.equals(newMethod.name) && oldMethod.desc.equals(newMethod.desc)
                            && oldMethod.access == newMethod.access, "method/API changed");
                    new Analyzer<>(new BasicVerifier()).analyze(after.name, newMethod);
                    boolean logger = name.endsWith("/FileLogger") || name.endsWith("/MCLogger");
                    if (logger && oldMethod.name.equals("<init>")) {
                        for (AbstractInsnNode instruction : newMethod.instructions) {
                            if (instruction instanceof TypeInsnNode
                                    && ((TypeInsnNode) instruction).desc.equals(PatchCraftTweakerLogger.HELPER)) {
                                ((TypeInsnNode) instruction).desc = "java/io/FileOutputStream";
                            } else if (instruction instanceof MethodInsnNode
                                    && ((MethodInsnNode) instruction).owner.equals(PatchCraftTweakerLogger.HELPER)) {
                                ((MethodInsnNode) instruction).owner = "java/io/FileOutputStream";
                            }
                        }
                        require(trace(oldMethod).equals(trace(newMethod)), "constructor changed beyond stream owner");
                        restored++;
                    } else if (logger && oldMethod.name.equals("logInfo")) {
                        MethodInsnNode call = JeiFoamPatchIO.call(newMethod, PatchCraftTweakerLogger.HELPER, "flushInfo");
                        call.setOpcode(INVOKEVIRTUAL);
                        call.owner = "java/io/Writer";
                        call.name = "flush";
                        call.desc = "()V";
                        require(trace(oldMethod).equals(trace(newMethod)), "INFO changed beyond one flush call");
                        restored++;
                    } else if ((name.equals(PatchCraftTweakerLogger.TWEAKER)
                            && oldMethod.name.equals("loadScript")
                            && oldMethod.desc.equals(PatchCraftTweakerLogger.LOAD))
                            || (name.equals(PatchCraftTweakerLogger.MOD)
                            && oldMethod.name.equals("onPostInit"))) {
                        stripScope(newMethod, name.equals(PatchCraftTweakerLogger.TWEAKER) ? 15 : 16);
                        require(canonical(oldMethod).equals(canonical(newMethod)),
                                "original lifecycle instructions/branches/handlers changed: " + name);
                        restored++;
                    } else {
                        require(trace(oldMethod).equals(trace(newMethod)),
                                "unrelated method changed: " + name + "." + oldMethod.name);
                        untouched++;
                    }
                }
            }
        }
        fixtures(Paths.get(args[2]));
        System.out.println("PASS preservation: " + untouched + " untouched methods, " + restored
                + " minimal edits reversed exactly; warnings/errors/commands unchanged; all classes major 52");
    }

    private static List<String> fields(ClassNode type) {
        List<String> result = new ArrayList<String>();
        for (FieldNode field : type.fields) {
            result.add(field.access + " " + field.name + " " + field.desc + " " + field.signature + " " + field.value);
        }
        return result;
    }

    private static String trace(MethodNode method) {
        Textifier text = new Textifier();
        method.accept(new TraceMethodVisitor(text));
        StringWriter result = new StringWriter();
        text.print(new PrintWriter(result));
        return result.toString();
    }

    private static void stripScope(MethodNode method, int expectedFlushes) {
        TryCatchBlockNode cleanup = method.tryCatchBlocks.remove(method.tryCatchBlocks.size() - 1);
        require(cleanup.type == null, "missing outer finally handler");
        int begins = 0, ends = 0, failures = 0, flushes = 0;
        for (AbstractInsnNode instruction : method.instructions) {
            if (!(instruction instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) instruction;
            if (!call.owner.equals(PatchCraftTweakerLogger.HELPER)) continue;
            if (call.name.equals("begin")) begins++;
            else if (call.name.equals("end")) ends++;
            else if (call.name.equals("endOnFailure")) failures++;
            else if (call.name.equals("flushPending")) flushes++;
            else throw new AssertionError("unexpected lifecycle hook " + call.name);
        }
        require(begins == 1 && ends == 1 && failures == 1 && flushes == expectedFlushes,
                "wrong lifecycle hooks");
        boolean bool = Type.getReturnType(method.desc).getSort() == Type.BOOLEAN;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction == cleanup.end) break;
            if (instruction instanceof MethodInsnNode
                    && ((MethodInsnNode) instruction).owner.equals(PatchCraftTweakerLogger.HELPER)) {
                method.instructions.remove(instruction);
            } else if (instruction instanceof JumpInsnNode && instruction.getOpcode() == GOTO
                    && ((JumpInsnNode) instruction).label == cleanup.end) {
                if (bool) {
                    require(instruction.getPrevious().getOpcode() == ISTORE, "missing return local");
                    method.instructions.remove(instruction.getPrevious());
                }
                method.instructions.set(instruction, new InsnNode(bool ? IRETURN : RETURN));
            }
        }
        AbstractInsnNode tail = cleanup.end;
        while (tail != null) {
            AbstractInsnNode next = tail.getNext();
            method.instructions.remove(tail);
            tail = next;
        }
    }

    private static String canonical(MethodNode method) {
        Map<LabelNode, Integer> positions = new IdentityHashMap<LabelNode, Integer>();
        int index = 0;
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof LabelNode) positions.put((LabelNode) instruction, index);
            else if (instruction.getOpcode() >= 0) index++;
        }
        StringBuilder text = new StringBuilder();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction.getOpcode() < 0) continue;
            text.append(instruction.getOpcode()).append(':');
            if (instruction instanceof VarInsnNode) text.append(((VarInsnNode) instruction).var);
            else if (instruction instanceof TypeInsnNode) text.append(((TypeInsnNode) instruction).desc);
            else if (instruction instanceof FieldInsnNode) {
                FieldInsnNode f = (FieldInsnNode) instruction;
                text.append(f.owner).append('.').append(f.name).append(f.desc);
            } else if (instruction instanceof MethodInsnNode) {
                MethodInsnNode m = (MethodInsnNode) instruction;
                text.append(m.owner).append('.').append(m.name).append(m.desc).append(m.itf);
            } else if (instruction instanceof IntInsnNode) text.append(((IntInsnNode) instruction).operand);
            else if (instruction instanceof LdcInsnNode) text.append(((LdcInsnNode) instruction).cst);
            else if (instruction instanceof JumpInsnNode) text.append(positions.get(((JumpInsnNode) instruction).label));
            else if (instruction instanceof IincInsnNode) {
                IincInsnNode i = (IincInsnNode) instruction;
                text.append(i.var).append('/').append(i.incr);
            } else if (instruction instanceof InvokeDynamicInsnNode) {
                InvokeDynamicInsnNode i = (InvokeDynamicInsnNode) instruction;
                text.append(i.name).append(i.desc).append(i.bsm).append(Arrays.deepToString(i.bsmArgs));
            } else if (instruction instanceof MultiANewArrayInsnNode) {
                MultiANewArrayInsnNode i = (MultiANewArrayInsnNode) instruction;
                text.append(i.desc).append(i.dims);
            } else if (!(instruction instanceof InsnNode)) {
                throw new AssertionError("unhandled instruction " + instruction.getClass());
            }
            text.append('\n');
        }
        for (TryCatchBlockNode handler : method.tryCatchBlocks) {
            text.append("catch:").append(positions.get(handler.start)).append('/')
                    .append(positions.get(handler.end)).append('/').append(positions.get(handler.handler))
                    .append('/').append(handler.type).append('\n');
        }
        return text.toString();
    }

    private static void fixtures(Path output) throws Exception {
        for (boolean patched : new boolean[] {false, true}) {
            ClassNode type = new ClassNode();
            type.version = V1_8;
            type.access = ACC_PUBLIC;
            type.name = patched ? "LoggerPatchedScopeFixture" : "LoggerOriginalScopeFixture";
            type.superName = "java/lang/Object";
            MethodNode constructor = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
            constructor.instructions.add(new VarInsnNode(ALOAD, 0));
            constructor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
            constructor.instructions.add(new InsnNode(RETURN));
            constructor.maxLocals = 1;
            type.methods.add(constructor);
            for (boolean bool : new boolean[] {false, true}) {
                MethodNode method = new MethodNode(ACC_PUBLIC, bool ? "booleanScope" : "voidScope",
                        bool ? "(ZZ)Z" : "(Z)V", null, null);
                LabelNode failure = new LabelNode();
                method.instructions.add(new MethodInsnNode(INVOKESTATIC, "LoggerDifferential",
                        "scopeMessage", "()V", false));
                method.instructions.add(new VarInsnNode(ILOAD, 1));
                method.instructions.add(new JumpInsnNode(IFNE, failure));
                if (bool) method.instructions.add(new VarInsnNode(ILOAD, 2));
                method.instructions.add(new InsnNode(bool ? IRETURN : RETURN));
                method.instructions.add(failure);
                method.instructions.add(new FrameNode(F_SAME, 0, null, 0, null));
                method.instructions.add(new MethodInsnNode(INVOKESTATIC, "LoggerDifferential",
                        "scopeFailure", "()Ljava/lang/RuntimeException;", false));
                method.instructions.add(new InsnNode(ATHROW));
                method.maxLocals = 6;
                if (patched) PatchCraftTweakerLogger.scope(type, method);
                type.methods.add(method);
            }
            JeiFoamPatchIO.write(type, output);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
