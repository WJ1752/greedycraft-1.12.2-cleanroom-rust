import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

/** Reads a baseline JAR and emits classes only; never writes a JAR. */
public final class PatchCraftTweakerLogger implements Opcodes {
    static final String HELPER = "crafttweaker/api/logger/StartupLogBuffer";
    static final String TWEAKER = "crafttweaker/runtime/CrTTweaker";
    static final String MOD = "crafttweaker/mc1120/CraftTweaker";
    static final String LOAD = "(ZLcrafttweaker/runtime/ScriptLoader;Ljava/util/List;Z)Z";
    static final String POST = "(Lnet/minecraftforge/fml/common/event/FMLPostInitializationEvent;)V";

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Expected baseline.jar outputClassDirectory");
        }
        try (JarFile baseline = new JarFile(args[0])) {
            patch(baseline, Paths.get(args[1]));
        }
    }

    public static void patch(JarFile baseline, Path output) throws Exception {
        List<ClassNode> changed = new ArrayList<ClassNode>();
        for (String name : Arrays.asList("crafttweaker/api/logger/FileLogger",
                "crafttweaker/mc1120/logger/MCLogger")) {
            ClassNode type = JeiFoamPatchIO.read(baseline, name);
            checkOriginal(type);
            patchLogger(type);
            changed.add(type);
        }
        ClassNode tweaker = JeiFoamPatchIO.read(baseline, TWEAKER);
        checkOriginal(tweaker);
        MethodNode load = JeiFoamPatchIO.method(tweaker, "loadScript", LOAD);
        // Flush around the real events, including observers that read the log.
        int events = flushAround(load, "crafttweaker/util/EventList", "publish",
                "(Ljava/lang/Object;)V");
        // This also covers compile-only and skipped scripts without Post events.
        int iterations = flushBefore(load, "java/util/Iterator", "hasNext", "()Z");
        require(events == 7 && iterations == 1, "Unexpected script boundary sites");
        scope(tweaker, load);
        changed.add(tweaker);

        ClassNode mod = JeiFoamPatchIO.read(baseline, MOD);
        checkOriginal(mod);
        MethodNode post = JeiFoamPatchIO.method(mod, "onPostInit", POST);
        int batches = flushAround(post, MOD, "applyActions",
                "(Ljava/util/List;Ljava/lang/String;Ljava/lang/String;)V");
        int forgeEvents = flushAround(post, "net/minecraftforge/fml/common/eventhandler/EventBus",
                "post", "(Lnet/minecraftforge/fml/common/eventhandler/Event;)Z");
        require(batches == 6 && forgeEvents == 2, "Unexpected action/phase boundary sites");
        scope(mod, post);
        changed.add(mod);
        // Validate every expected site before emitting any class.
        for (ClassNode type : changed) JeiFoamPatchIO.write(type, output);
        System.out.println("LOGGER PATCH: 4 classes; 64 KiB byte buffers; warning/error/command methods unchanged");
    }

    private static void checkOriginal(ClassNode type) {
        require(type.version == V1_8, "Expected class major 52: " + type.name);
        for (MethodNode method : type.methods) {
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode) {
                    require(!((MethodInsnNode) instruction).owner.equals(HELPER),
                            "Already/partially patched input: " + type.name);
                } else if (instruction instanceof TypeInsnNode) {
                    require(!((TypeInsnNode) instruction).desc.equals(HELPER),
                            "Already/partially patched input: " + type.name);
                }
            }
        }
    }

    private static void patchLogger(ClassNode type) {
        MethodNode constructor = JeiFoamPatchIO.method(type, "<init>", "(Ljava/io/File;)V");
        int allocations = 0;
        int constructors = 0;
        for (AbstractInsnNode instruction : constructor.instructions) {
            if (instruction instanceof TypeInsnNode && instruction.getOpcode() == NEW
                    && ((TypeInsnNode) instruction).desc.equals("java/io/FileOutputStream")) {
                ((TypeInsnNode) instruction).desc = HELPER;
                allocations++;
            } else if (instruction instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (call.owner.equals("java/io/FileOutputStream") && call.name.equals("<init>")
                        && call.desc.equals("(Ljava/io/File;)V")) {
                    call.owner = HELPER;
                    constructors++;
                }
            }
        }
        require(allocations == 1 && constructors == 1, "Unexpected output constructor");
        MethodNode info = JeiFoamPatchIO.method(type, "logInfo", "(Ljava/lang/String;)V");
        MethodInsnNode flush = JeiFoamPatchIO.call(info, "java/io/Writer", "flush");
        require(flush.getOpcode() == INVOKEVIRTUAL && flush.desc.equals("()V"),
                "Unexpected INFO flush");
        flush.setOpcode(INVOKESTATIC);
        flush.owner = HELPER;
        flush.name = "flushInfo";
        flush.desc = "(Ljava/io/Writer;)V";
        flush.itf = false;
        // No instructions in logWarning, either logError overload, or logCommand are touched.
    }

    private static int flushBefore(MethodNode method, String owner, String name, String desc) {
        int count = 0;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (matches(instruction, owner, name, desc)) {
                method.instructions.insertBefore(instruction, hook("flushPending"));
                count++;
            }
        }
        return count;
    }

    private static int flushAround(MethodNode method, String owner, String name, String desc) {
        int count = 0;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (matches(instruction, owner, name, desc)) {
                // A no-argument static call preserves existing arguments/return values on the stack.
                method.instructions.insertBefore(instruction, hook("flushPending"));
                method.instructions.insert(instruction, hook("flushPending"));
                count++;
            }
        }
        return count;
    }

    private static boolean matches(AbstractInsnNode instruction, String owner, String name, String desc) {
        if (!(instruction instanceof MethodInsnNode)) return false;
        MethodInsnNode call = (MethodInsnNode) instruction;
        return call.owner.equals(owner) && call.name.equals(name) && call.desc.equals(desc);
    }

    /** A single epilogue keeps flush failures outside the original body/exception handlers. */
    static void scope(ClassNode type, MethodNode method) {
        Type result = Type.getReturnType(method.desc);
        require(result.getSort() == Type.VOID || result.getSort() == Type.BOOLEAN,
                "Unsupported scope result");
        List<Object> arguments = new ArrayList<Object>();
        arguments.add(type.name);
        for (Type argument : Type.getArgumentTypes(method.desc)) {
            arguments.add(argument.getSort() == Type.OBJECT ? argument.getInternalName() : INTEGER);
        }
        int resultLocal = method.maxLocals;
        LabelNode start = new LabelNode();
        LabelNode end = new LabelNode();
        LabelNode handler = new LabelNode();
        InsnList begin = new InsnList();
        begin.add(hook("begin"));
        begin.add(start);
        method.instructions.insert(begin);
        int returns = 0;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction.getOpcode() == RETURN || instruction.getOpcode() == IRETURN) {
                InsnList exit = new InsnList();
                if (result.getSort() != Type.VOID) {
                    exit.add(new VarInsnNode(ISTORE, resultLocal));
                }
                exit.add(new JumpInsnNode(GOTO, end));
                method.instructions.insertBefore(instruction, exit);
                method.instructions.remove(instruction);
                returns++;
            }
        }
        require(returns > 0, "Missing original scope return");
        method.instructions.add(end);
        List<Object> exitLocals = new ArrayList<Object>(arguments);
        if (result.getSort() != Type.VOID) {
            while (exitLocals.size() < resultLocal) exitLocals.add(TOP);
            exitLocals.add(INTEGER);
            method.maxLocals++;
        }
        method.instructions.add(new FrameNode(F_FULL, exitLocals.size(), exitLocals.toArray(), 0, null));
        method.instructions.add(hook("end"));
        if (result.getSort() != Type.VOID) {
            method.instructions.add(new VarInsnNode(ILOAD, resultLocal));
        }
        method.instructions.add(new InsnNode(result.getSort() == Type.VOID ? RETURN : IRETURN));
        method.instructions.add(handler);
        method.instructions.add(new FrameNode(F_FULL, arguments.size(), arguments.toArray(),
                1, new Object[] {"java/lang/Throwable"}));
        method.instructions.add(new InsnNode(DUP));
        method.instructions.add(new MethodInsnNode(INVOKESTATIC, HELPER, "endOnFailure",
                "(Ljava/lang/Throwable;)V", false));
        method.instructions.add(new InsnNode(ATHROW));
        method.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, null));
    }

    private static MethodInsnNode hook(String name) {
        return new MethodInsnNode(INVOKESTATIC, HELPER, name, "()V", false);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
