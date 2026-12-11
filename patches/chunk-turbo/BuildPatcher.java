import java.nio.file.Files;
import java.nio.file.Paths;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;

public final class BuildPatcher implements Opcodes {
    public static void main(String[] args) throws Exception {
        byte[] input = Files.readAllBytes(Paths.get(args[0]));
        ClassReader reader = new ClassReader(input);
        ClassNode type = new ClassNode(ASM5);
        reader.accept(type, 0);
        // Cleanroom's Java 25 binpatches contain nest attributes. The installed
        // legacy limiter still constructs ASM5 visitors; retain its hooks using ASM9.
        for (MethodNode m : type.methods) for (org.objectweb.asm.tree.AbstractInsnNode n : m.instructions.toArray()) {
            if (n instanceof LdcInsnNode && Integer.valueOf(ASM5).equals(((LdcInsnNode) n).cst))
                ((LdcInsnNode) n).cst = Integer.valueOf(ASM9);
        }
        MethodNode transform = null;
        for (MethodNode method : type.methods) {
            if ("transform".equals(method.name)
                    && "(Ljava/lang/String;Ljava/lang/String;[B)[B".equals(method.desc)) transform = method;
        }
        if (transform == null) throw new IllegalStateException("ChunkGenLimitTransformer.transform not found");
        // Strip previous entry guards/delegate, retaining all legacy limiter hooks.
        org.objectweb.asm.tree.AbstractInsnNode oldDelegate = null;
        for (org.objectweb.asm.tree.AbstractInsnNode n = transform.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof MethodInsnNode && ((MethodInsnNode) n).owner.endsWith("/ChunkTurboTransformer")
                    && ((MethodInsnNode) n).name.equals("transform")) { oldDelegate = n; break; }
        }
        if (oldDelegate != null) {
            org.objectweb.asm.tree.AbstractInsnNode tail = oldDelegate.getNext().getNext();
            while (transform.instructions.getFirst() != tail) transform.instructions.remove(transform.instructions.getFirst());
        }
        InsnList delegate = new InsnList();
        delegate.add(new VarInsnNode(ALOAD, 1));
        delegate.add(new VarInsnNode(ALOAD, 2));
        delegate.add(new VarInsnNode(ALOAD, 3));
        delegate.add(new MethodInsnNode(INVOKESTATIC,
                "io/github/barteks2x/chunkgenlimiter/coremod/ChunkTurboTransformer",
                "transform", "(Ljava/lang/String;Ljava/lang/String;[B)[B", false));
        delegate.add(new VarInsnNode(ASTORE, 3));
        transform.instructions.insert(delegate);
        InsnList guard = new InsnList();
        LabelNode target = new LabelNode();
        String[] names = {
            "net.minecraft.server.management.PlayerChunkMap", "ou",
            "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher", "bxm",
            "net.minecraft.client.multiplayer.ChunkProviderClient", "brx",
            "net.minecraft.client.renderer.RenderGlobal", "buy",
            "net.minecraft.client.renderer.chunk.ChunkRenderWorker", "bxn"
        };
        for (int i = 0; i < names.length; i++) {
            guard.add(new LdcInsnNode(names[i]));
            guard.add(new VarInsnNode(ALOAD, 1));
            guard.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/String", "equals",
                    "(Ljava/lang/Object;)Z", false));
            guard.add(new JumpInsnNode(IFNE, target));
            guard.add(new LdcInsnNode(names[i]));
            guard.add(new VarInsnNode(ALOAD, 2));
            guard.add(new MethodInsnNode(INVOKEVIRTUAL, "java/lang/String", "equals",
                    "(Ljava/lang/Object;)Z", false));
            guard.add(new JumpInsnNode(IFNE, target));
        }
        guard.add(new VarInsnNode(ALOAD, 3));
        guard.add(new InsnNode(ARETURN));
        guard.add(target);
        transform.instructions.insert(guard);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        Files.write(Paths.get(args[1]), writer.toByteArray());
    }
}
