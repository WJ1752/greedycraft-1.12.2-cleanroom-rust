package greedycraft.resourcefastpath;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Adds bounded, exception-safe name reuse without changing resource-pack dispatch. */
public final class ResourceFastpathTransformer implements IClassTransformer, Opcodes {
    private static final String SCOPE = "greedycraft/resourcefastpath/ResourcePathScope";
    private static final String RESOURCE = "net/minecraft/util/ResourceLocation";

    @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null) return null;
        String target = transformedName == null ? name : transformedName;
        boolean abstractPack = "net.minecraft.client.resources.AbstractResourcePack".equals(target)
                || "ced".equals(target);
        boolean fallback = "net.minecraft.client.resources.FallbackResourceManager".equals(target)
                || "cei".equals(target);
        if (!abstractPack && !fallback) return bytes;

        ClassReader reader = new ClassReader(bytes);
        ClassNode type = new ClassNode();
        // Keep frames: resolving game class hierarchies here can recursively load them.
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        boolean changed = false;
        for (MethodNode method : type.methods) {
            if (alreadyPatched(method)) continue;
            Type[] args = Type.getArgumentTypes(method.desc);
            if (args.length != 1 || args[0].getSort() != Type.OBJECT
                    || !isResource(args[0].getInternalName())) continue;
            if (abstractPack && (method.access & ACC_STATIC) != 0
                    && (method.name.equals("c") || method.name.equals("func_110592_c")
                        || method.name.equals("locationToName"))
                    && Type.getReturnType(method.desc).equals(Type.getType(String.class))) {
                changed |= patchName(method, args[0]);
            } else if (fallback && (method.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) == 0
                    && isFallbackLookup(method)) {
                changed |= patchLookup(method, args[0]);
            }
        }
        if (!changed) return bytes;
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static boolean isResource(String name) {
        return name.equals(RESOURCE) || name.equals("nf");
    }

    private static boolean alreadyPatched(MethodNode method) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode
                    && ((MethodInsnNode) instruction).owner.equals(SCOPE)) return true;
        }
        return false;
    }

    private static boolean isFallbackLookup(MethodNode method) {
        Type result = Type.getReturnType(method.desc);
        String name = method.name;
        return ((name.equals("a") || name.equals("func_110536_a") || name.equals("getResource"))
                    && result.getSort() == Type.OBJECT
                    && (result.getInternalName().equals("ceo")
                        || result.getInternalName().equals("net/minecraft/client/resources/IResource")))
                || ((name.equals("b") || name.equals("func_135056_b") || name.equals("getAllResources"))
                    && result.equals(Type.getType(List.class)));
    }

    private static MethodInsnNode hook(String name, String descriptor) {
        return new MethodInsnNode(INVOKESTATIC, SCOPE, name, descriptor, false);
    }

    private static boolean patchName(MethodNode method, Type resource) {
        if ((method.access & (ACC_ABSTRACT | ACC_NATIVE)) != 0) return false;
        int domains = 0;
        int paths = 0;
        for (AbstractInsnNode instruction : method.instructions) {
            if (!(instruction instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) instruction;
            if (call.owner.equals(resource.getInternalName()) && call.desc.equals("()Ljava/lang/String;")) {
                if (call.name.equals("b") || call.name.equals("func_110624_b")
                        || call.name.equals("getResourceDomain")) domains++;
                else if (call.name.equals("a") || call.name.equals("func_110623_a")
                        || call.name.equals("getResourcePath")) paths++;
                else return false;
            } else if (!call.owner.equals("java/lang/String")
                    && !call.owner.equals("java/lang/StringBuilder")) return false;
        }
        // Fail open on an unrecognized formatter rather than caching arbitrary results.
        if (domains != 1 || paths != 1 || !method.tryCatchBlocks.isEmpty()) return false;
        List<AbstractInsnNode> returns = new ArrayList<AbstractInsnNode>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction.getOpcode() == ARETURN) returns.add(instruction);
        }
        if (returns.isEmpty()) return false;
        for (AbstractInsnNode instruction : returns) {
            InsnList remember = new InsnList();
            remember.add(new InsnNode(DUP));
            remember.add(new VarInsnNode(ALOAD, 0));
            remember.add(new LdcInsnNode(resource));
            remember.add(hook("remember", "(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Class;)V"));
            method.instructions.insertBefore(instruction, remember);
        }
        LabelNode miss = new LabelNode();
        InsnList prefix = new InsnList();
        prefix.add(new VarInsnNode(ALOAD, 0));
        prefix.add(new LdcInsnNode(resource));
        prefix.add(hook("lookup", "(Ljava/lang/Object;Ljava/lang/Class;)Ljava/lang/String;"));
        prefix.add(new InsnNode(DUP));
        prefix.add(new JumpInsnNode(IFNULL, miss));
        prefix.add(new InsnNode(ARETURN));
        prefix.add(miss);
        prefix.add(new FrameNode(F_NEW, 1, new Object[] {resource.getInternalName()},
                1, new Object[] {"java/lang/String"}));
        prefix.add(new InsnNode(POP));
        method.instructions.insert(prefix);
        return true;
    }

    private static int slots(List<Object> locals) {
        int count = 0;
        for (Object local : locals) count += (local == LONG || local == DOUBLE) ? 2 : 1;
        return count;
    }

    private static boolean patchLookup(MethodNode method, Type resource) {
        if (method.instructions.size() == 0) return false;
        int probes = 0;
        for (AbstractInsnNode instruction : method.instructions) {
            if (!(instruction instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) instruction;
            if (call.getOpcode() == INVOKEINTERFACE
                    && (call.owner.equals("cer")
                        || call.owner.equals("net/minecraft/client/resources/IResourcePack"))
                    && (call.name.equals("b") || call.name.equals("func_110589_b")
                        || call.name.equals("resourceExists"))
                    && call.desc.equals("(" + resource.getDescriptor() + ")Z")) probes++;
        }
        if (probes != 2) return false;
        int previous = method.maxLocals;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction instanceof FrameNode) {
                FrameNode frame = (FrameNode) instruction;
                if (frame.local == null) frame.local = new ArrayList<Object>();
                // Append after every original slot, including long/double local pairs.
                while (slots(frame.local) < previous) frame.local.add(TOP);
                frame.local.add("java/lang/Object");
            } else if (instruction.getOpcode() == ARETURN) {
                InsnList cleanup = new InsnList();
                cleanup.add(new VarInsnNode(ALOAD, previous));
                cleanup.add(hook("pop", "(Ljava/lang/Object;)V"));
                method.instructions.insertBefore(instruction, cleanup);
            }
        }
        LabelNode start = new LabelNode();
        LabelNode end = new LabelNode();
        LabelNode handler = new LabelNode();
        InsnList prefix = new InsnList();
        prefix.add(new VarInsnNode(ALOAD, 1));
        prefix.add(hook("push", "(Ljava/lang/Object;)Ljava/lang/Object;"));
        prefix.add(new VarInsnNode(ASTORE, previous));
        prefix.add(start);
        method.instructions.insert(prefix);
        method.instructions.add(end);
        method.instructions.add(handler);
        // Original frames may mark even this/resource TOP after their final use.
        // The cleanup handler reads only the appended scope token, so merge every
        // original slot to TOP instead of strengthening dead locals at the handler.
        List<Object> handlerLocals = new ArrayList<Object>();
        while (slots(handlerLocals) < previous) handlerLocals.add(TOP);
        handlerLocals.add("java/lang/Object");
        method.instructions.add(new FrameNode(F_NEW, handlerLocals.size(), handlerLocals.toArray(),
                1, new Object[] {"java/lang/Throwable"}));
        method.instructions.add(new VarInsnNode(ALOAD, previous));
        method.instructions.add(hook("pop", "(Ljava/lang/Object;)V"));
        method.instructions.add(new InsnNode(ATHROW));
        method.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, null));
        method.maxLocals = previous + 1;
        return true;
    }
}
