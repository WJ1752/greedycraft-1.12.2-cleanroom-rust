import java.nio.file.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Adds one Java 8 event subscriber; existing methods use ASM's raw-copy path. */
public final class PatchEarlyPoolClear implements Opcodes {
    static final String ROOT = "github/kasuminova/stellarcore/";
    static final String OWNER = ROOT + "client/handler/ClientEventHandler";
    static final String CONFIG = ROOT + "common/config/StellarCoreConfig";
    static final String PERF = ROOT + "common/config/category/Performance";
    static final String POOL = ROOT + "client/pool/";
    static final String EVENT = "net/minecraftforge/client/event/ModelBakeEvent";
    static final String METHOD = "gc112OnModelBakeEarlyPoolClear";
    static final String SUBSCRIBE = "Lnet/minecraftforge/fml/common/eventhandler/SubscribeEvent;";
    static final String PRIORITY = "Lnet/minecraftforge/fml/common/eventhandler/EventPriority;";

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    static ClassNode node(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }
    static byte[] patch(byte[] original) throws Exception {
        check(node(original).version == V1_8, "baseline Java 8");
        check(node(original).methods.stream().noneMatch(m -> m.name.equals(METHOD)), "already patched");
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(writer, 0);
        MethodVisitor m = writer.visitMethod(ACC_PUBLIC, METHOD, "(L" + EVENT + ";)V", null, null);
        AnnotationVisitor annotation = m.visitAnnotation(SUBSCRIBE, true);
        annotation.visitEnum("priority", PRIORITY, "LOWEST"); annotation.visitEnd();
        m.visitCode();
        Label quads = new Label(), uvs = new Label();
        m.visitFieldInsn(GETSTATIC, CONFIG, "PERFORMANCE", "L" + PERF + ";");
        m.visitMethodInsn(INVOKEVIRTUAL, PERF, "usesQuadDataPools", "()Z", false);
        m.visitJumpInsn(IFEQ, quads);
        m.visitMethodInsn(INVOKESTATIC, POOL + "StellarUnpackedDataPool", "reset", "()V", false);
        m.visitLabel(quads); m.visitFrame(F_SAME, 0, null, 0, null);
        m.visitFieldInsn(GETSTATIC, CONFIG, "PERFORMANCE", "L" + PERF + ";");
        m.visitFieldInsn(GETFIELD, PERF, "vanilla", "L" + PERF + "$Vanilla;");
        m.visitFieldInsn(GETFIELD, PERF + "$Vanilla", "simpleBakedModelCanonicalization", "Z");
        m.visitJumpInsn(IFEQ, uvs);
        for (String pool : new String[]{"BakedQuadPool", "BlockFaceUVsPool"}) {
            if (pool.equals("BlockFaceUVsPool")) { m.visitLabel(uvs); m.visitFrame(F_SAME, 0, null, 0, null); }
            m.visitFieldInsn(GETSTATIC, POOL + pool, "INSTANCE", "L" + POOL + pool + ";");
            m.visitMethodInsn(INVOKEVIRTUAL, POOL + pool, "clear", "()V", false);
        }
        m.visitInsn(RETURN); m.visitMaxs(0, 0); m.visitEnd(); writer.visitEnd();
        return writer.toByteArray();
    }
    static byte[] stub(String name) {
        ClassWriter w = new ClassWriter(0);
        w.visit(V1_8, ACC_PUBLIC, name, null, "java/lang/Object", null);
        w.visitEnd(); return w.toByteArray();
    }
    static final class Isolated extends ClassLoader {
        final byte[] handler;
        Isolated(byte[] handler) { super(PatchEarlyPoolClear.class.getClassLoader()); this.handler = handler; }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("github.kasuminova.stellarcore.")
                    && !name.startsWith("net.minecraftforge.client.event.")
                    && !name.startsWith("net.minecraftforge.fml.common.gameevent.")
                    && !name.startsWith("net.minecraft.")) return super.loadClass(name, resolve);
            Class<?> c = findLoadedClass(name);
            if (c == null) {
                byte[] bytes = name.equals(OWNER.replace('/', '.')) ? handler : stub(name.replace('.', '/'));
                c = defineClass(name, bytes, 0, bytes.length);
            }
            if (resolve) resolveClass(c); return c;
        }
    }
    static void verify(byte[] bytes, JarFile source) throws Exception {
        ClassNode c = node(bytes);
        check(c.version == V1_8, "major 52");
        int methods = 0;
        for (MethodNode m : c.methods) if ((m.access & (ACC_ABSTRACT | ACC_NATIVE)) == 0) {
            new Analyzer<>(new BasicVerifier()).analyze(c.name, m); methods++;
        }
        MethodNode added = c.methods.stream().filter(m -> m.name.equals(METHOD)).findFirst().orElseThrow();
        // Resolve every injected field/method against the original JAR, without initializing Minecraft.
        for (AbstractInsnNode ins : added.instructions) {
            if (ins instanceof FieldInsnNode f) {
                ClassNode owner = node(source.getInputStream(source.getJarEntry(f.owner + ".class")).readAllBytes());
                check(owner.fields.stream().anyMatch(x -> x.name.equals(f.name) && x.desc.equals(f.desc)
                        && ((x.access & ACC_STATIC) != 0) == (f.getOpcode() == GETSTATIC)), "field linkage " + f.name);
            } else if (ins instanceof MethodInsnNode call) {
                String ownerName = call.owner; boolean found = false;
                while (ownerName != null && !found) {
                    JarEntry entry = source.getJarEntry(ownerName + ".class");
                    if (entry == null) break;
                    ClassNode owner = node(source.getInputStream(entry).readAllBytes());
                    found = owner.methods.stream().anyMatch(x -> x.name.equals(call.name) && x.desc.equals(call.desc));
                    ownerName = owner.superName;
                }
                check(found, "method linkage " + call.owner + "." + call.name);
            }
        }
        Isolated loader = new Isolated(bytes);
        Class<?> handler = Class.forName(OWNER.replace('/', '.'), false, loader);
        Class<?> event = loader.loadClass(EVENT.replace('/', '.'));
        Method method = handler.getMethod(METHOD, event);
        Class<? extends java.lang.annotation.Annotation> annotation = (Class<? extends java.lang.annotation.Annotation>)
                Class.forName("net.minecraftforge.fml.common.eventhandler.SubscribeEvent");
        java.lang.annotation.Annotation value = method.getAnnotation(annotation);
        check(value != null, "runtime visible subscriber");
        check(annotation.getMethod("priority").invoke(value).toString().equals("LOWEST"), "LOWEST reflection");
        System.out.println("PASS StellarCore major=52 ASM BasicVerifier methods=" + methods
                + "; JVM -Xverify:all; runtime reflection SubscribeEvent(priority=LOWEST); injected member linkage");
    }
    public static void main(String[] args) throws Exception {
        try (JarFile jar = new JarFile(args[0])) {
            byte[] bytes = patch(jar.getInputStream(jar.getJarEntry(OWNER + ".class")).readAllBytes());
            verify(bytes, jar);
            Path output = Path.of(args[1]); Files.createDirectories(output.getParent()); Files.write(output, bytes);
        }
    }
}
