import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchFoamFixDedup implements Opcodes {
    private static final String TYPE = "pl/asie/foamfix/client/deduplicator/Deduplicator";
    private static final String LOOKUP = "java/lang/invoke/MethodHandles$Lookup";

    private static AbstractInsnNode next(AbstractInsnNode insn) {
        do { insn = insn.getNext(); } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }

    private static void pairHandles(MethodNode method) {
        var getter = JeiFoamPatchIO.call(method, LOOKUP, "unreflectGetter");
        var setter = JeiFoamPatchIO.call(method, LOOKUP, "unreflectSetter");
        var addGetter = next(getter);
        var discard = next(addGetter);
        var builder = next(discard);
        if (!(addGetter instanceof MethodInsnNode add && add.name.equals("add"))
                || discard.getOpcode() != POP || !(builder instanceof VarInsnNode load)
                || load.getOpcode() != ALOAD || load.var != 7 || next(setter).getOpcode() != INVOKEVIRTUAL)
            throw new IllegalArgumentException("Unexpected handle builder sequence");

        // Keep builder and getter on the stack during setter resolution. An exception
        // discards both, leaving the builder untouched.
        method.instructions.remove(addGetter);
        method.instructions.remove(discard);
        method.instructions.remove(builder);
        InsnList append = new InsnList();
        int setterSlot = method.maxLocals++;
        append.add(new VarInsnNode(ASTORE, setterSlot));
        append.add(addGetter); // Builder.add returns the builder for the second add.
        append.add(new VarInsnNode(ALOAD, setterSlot));
        method.instructions.insert(setter, append);
        var print = JeiFoamPatchIO.call(method, "java/lang/IllegalAccessException", "printStackTrace");
        method.instructions.set(print, new InsnNode(POP));

        // Java 25 may deny deep reflection on a closed module. Let the existing
        // checked lookup/handler decide whether this field is still accessible.
        var access = JeiFoamPatchIO.call(method, "java/lang/reflect/Field", "setAccessible");
        var flag = access.getPrevious();
        if (flag.getOpcode() != ICONST_1) throw new IllegalArgumentException("Unexpected accessibility flag");
        method.instructions.remove(flag);
        access.name = "trySetAccessible";
        access.desc = "()Z";
        method.instructions.insert(access, new InsnNode(POP));
    }

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            ClassNode type = JeiFoamPatchIO.read(jar, TYPE);
            pairHandles(JeiFoamPatchIO.method(type, "createDeduplicatorFunction",
                    "(Ljava/lang/Class;)L" + TYPE + "Function;"));
            MethodNode ref = JeiFoamPatchIO.method(type, "lambda$createDeduplicatorFunction$13",
                    "(Ljava/lang/Object;I)Ljava/lang/Object;");
            JeiFoamPatchIO.call(ref, "java/lang/ref/Reference", "get");
            var recurse = JeiFoamPatchIO.call(ref, TYPE, "deduplicateObject");
            if (next(recurse).getOpcode() != ARETURN) throw new IllegalArgumentException("Unexpected reference handler");
            InsnList wrapper = new InsnList();
            wrapper.add(new InsnNode(POP));
            wrapper.add(new VarInsnNode(ALOAD, 1));
            ref.instructions.insert(recurse, wrapper);
            JeiFoamPatchIO.write(type, Path.of(args[1]));
        }
    }
}
