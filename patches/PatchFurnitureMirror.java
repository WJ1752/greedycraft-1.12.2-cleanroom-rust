import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class PatchFurnitureMirror implements Opcodes {
    private static final String BASE = "com/mrcrayfish/furniture/";
    private static final String MIRROR = BASE + "render/tileentity/MirrorRenderer";
    private static final String LIFECYCLE = BASE + "client/MirrorWorldLifecycle";
    private static final String RENDERER = "Lnet/minecraft/client/renderer/RenderGlobal;";
    private static final String WORLD = "Lnet/minecraft/world/World;";
    private static final String ENTITY = "L" + BASE + "entity/EntityMirror;";
    private static final String MAP = "Ljava/util/Map;";
    private static final String LIST = "Ljava/util/List;";

    private static MethodNode method(ClassNode owner, String name, String desc) {
        return owner.methods.stream().filter(m -> m.name.equals(name) && m.desc.equals(desc))
                .findFirst().orElseThrow();
    }

    private static void replaceBody(MethodNode method) {
        method.instructions.clear();
        method.tryCatchBlocks.clear();
        if (method.localVariables != null) method.localVariables.clear();
    }

    private static FieldInsnNode field(String name, String desc) {
        return new FieldInsnNode(GETSTATIC, MIRROR, name, desc);
    }

    private static MethodInsnNode hook(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, LIFECYCLE, name, desc, false);
    }

    private static void patchProxy(ClassNode proxy) {
        String event = "net/minecraftforge/event/world/WorldEvent$";
        MethodNode load = method(proxy, "onClientWorldLoad", "(L" + event + "Load;)V");
        replaceBody(load);
        load.instructions.add(new InsnNode(RETURN));

        MethodNode unload = method(proxy, "onClientWorldUnload", "(L" + event + "Unload;)V");
        int matches = 0;
        for (AbstractInsnNode insn : unload.instructions.toArray()) {
            if (insn instanceof MethodInsnNode call && call.owner.equals(MIRROR)
                    && call.name.equals("clearRegisteredMirrors") && call.desc.equals("()V")) {
                InsnList args = new InsnList();
                args.add(new VarInsnNode(ALOAD, 1));
                args.add(new MethodInsnNode(INVOKEVIRTUAL, event + "Unload", "getWorld", "()" + WORLD, false));
                unload.instructions.insertBefore(call, args);
                call.name = "gcr$unloadMirrorWorld";
                call.desc = "(" + WORLD + ")V";
                matches++;
            }
        }
        if (matches != 1) throw new IllegalStateException("Unexpected unload handler");
    }

    private static void patchMirror(ClassNode mirror) {
        MethodNode tick = method(mirror, "onTick",
                "(Lnet/minecraftforge/fml/common/gameevent/TickEvent$RenderTickEvent;)V");
        int matches = 0;
        for (AbstractInsnNode insn : tick.instructions.toArray()) {
            if (insn instanceof FieldInsnNode read && read.getOpcode() == GETSTATIC
                    && read.owner.equals(MIRROR) && read.name.equals("mirrorGlobalRenderer")
                    && read.desc.equals(RENDERER)) {
                tick.instructions.insert(read, hook("forRender", "(" + RENDERER + ")" + RENDERER));
                matches++;
            }
        }
        if (matches != 1) throw new IllegalStateException("Unexpected mirror render pass");

        MethodNode unload = new MethodNode(ACC_PUBLIC | ACC_STATIC, "gcr$unloadMirrorWorld", "(" + WORLD + ")V", null, null);
        unload.instructions.add(new VarInsnNode(ALOAD, 0));
        unload.instructions.add(field("mirrorGlobalRenderer", RENDERER));
        unload.instructions.add(field("registerMirrors", MAP));
        unload.instructions.add(hook("unload", "(" + WORLD + RENDERER + MAP + ")V"));
        unload.instructions.add(new InsnNode(RETURN));
        mirror.methods.add(unload);

        MethodNode remove = method(mirror, "removeRegisteredMirror", "(" + ENTITY + ")V");
        replaceBody(remove);
        remove.instructions.add(new VarInsnNode(ALOAD, 0));
        remove.instructions.add(field("registerMirrors", MAP));
        remove.instructions.add(field("pendingRemoval", LIST));
        remove.instructions.add(hook("remove", "(" + ENTITY + MAP + LIST + ")V"));
        remove.instructions.add(new InsnNode(RETURN));
    }

    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            for (String name : new String[] {BASE + "proxy/ClientProxy", MIRROR}) {
                ClassReader reader;
                try (var input = jar.getInputStream(jar.getJarEntry(name + ".class"))) {
                    reader = new ClassReader(input);
                }
                ClassNode node = new ClassNode();
                reader.accept(node, 0);
                if (name.equals(MIRROR)) patchMirror(node); else patchProxy(node);
                ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
                node.accept(writer);
                Path output = Path.of(args[1], name + ".class");
                Files.createDirectories(output.getParent());
                Files.write(output, writer.toByteArray());
            }
        }
    }
}
