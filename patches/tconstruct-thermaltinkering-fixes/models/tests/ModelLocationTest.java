import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;

import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import slimeknights.tconstruct.library.client.model.ItemModelLocation;

import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Execute the installed loaders' real entry bytecode and ModelHelper reader. */
public final class ModelLocationTest extends ClassLoader {
    private static final String RL = "Lnet/minecraft/util/ResourceLocation;";
    private static final String RM = "Lnet/minecraft/client/resources/IResourceManager;";
    private static final String BASE = "slimeknights/tconstruct/library/client/model/";
    private static int checks;
    private int generated;

    private void fingerprint(JarFile original, JarFile candidate) throws Exception {
        ClassNode type = PatchItemModelLocations.read(candidate, "c4/conarm/ConstructsArmory");
        boolean noExpectedSignature = false;
        for (AnnotationNode annotation : type.visibleAnnotations) {
            if (!annotation.desc.equals("Lnet/minecraftforge/fml/common/Mod;")) continue;
            for (int i = 0; i < annotation.values.size(); i += 2) {
                if (annotation.values.get(i).equals("certificateFingerprint")) {
                    noExpectedSignature = annotation.values.get(i + 1).equals("");
                }
            }
        }
        check(noExpectedSignature, "FMLModContainer must not expect the removed vendor signature");
        for (JarFile jar : new JarFile[] {original, candidate}) {
            ClassNode source = PatchItemModelLocations.read(jar, "c4/conarm/ConstructsArmory");
            MethodNode handler = method(source, "onFingerPrintViolation",
                    "(Lnet/minecraftforge/fml/common/event/FMLFingerprintViolationEvent;)V");
            // The handler does not use this, so its original bytecode can run as a static probe.
            handler.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC;
            handler.desc = "(Ljava/lang/Object;Lnet/minecraftforge/fml/common/event/FMLFingerprintViolationEvent;)V";
            ClassNode probe = type("FingerprintHandler" + generated++);
            probe.methods.add(handler);
            define(probe).getMethod("onFingerPrintViolation", Object.class,
                    net.minecraftforge.fml.common.event.FMLFingerprintViolationEvent.class).invoke(null,
                    null, new net.minecraftforge.fml.common.event.FMLFingerprintViolationEvent());
            check(net.minecraftforge.fml.common.FMLLog.lastLevel == (jar == original
                    ? org.apache.logging.log4j.Level.ERROR : org.apache.logging.log4j.Level.INFO),
                    "only local fingerprint diagnostic severity changes");
            check(net.minecraftforge.fml.common.FMLLog.lastMessage.contains("conarm-local-model-fix.jar"),
                    "fingerprint diagnostic remains observable");
        }
        int entries = 0;
        for (java.util.jar.JarEntry entry : Collections.list(candidate.entries())) {
            try (InputStream stream = candidate.getInputStream(entry)) {
                byte[] buffer = new byte[4096];
                while (stream.read(buffer) != -1) { }
            }
            check(entry.getCertificates() == null, "no stale vendor signer after full JAR verification");
            entries++;
        }
        java.util.jar.Manifest manifest = candidate.getManifest();
        check(manifest.getMainAttributes().getValue("Manifest-Version").equals("1.0"),
                "unsigned manifest remains valid");
        for (java.util.jar.Attributes attributes : manifest.getEntries().values()) {
            for (Object name : attributes.keySet()) {
                check(!name.toString().toLowerCase(Locale.ROOT).contains("digest"), "manifest digest removed");
            }
        }
        System.out.println("ConArm verified unsigned entries: " + entries
                + "; vendor signature expectation cleared; fingerprint ERROR -> INFO: PASS");
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private Class<?> define(ClassNode type) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        byte[] bytes = writer.toByteArray();
        return defineClass(type.name.replace('/', '.'), bytes, 0, bytes.length);
    }

    private ClassNode type(String name) {
        ClassNode type = new ClassNode();
        type.version = Opcodes.V1_8;
        type.access = Opcodes.ACC_PUBLIC;
        type.name = name;
        type.superName = "java/lang/Object";
        return type;
    }

    private static MethodNode method(ClassNode type, String name, String desc) {
        for (MethodNode method : type.methods) {
            if (method.name.equals(name) && method.desc.equals(desc)) return method;
        }
        throw new AssertionError(type.name + " missing " + name + desc);
    }

    private void reader(JarFile jar) throws Exception {
        ClassNode source = PatchItemModelLocations.read(jar, BASE + "ModelHelper");
        MethodNode read = method(source, "getReaderForResource", "(" + RL + RM + ")Ljava/io/Reader;");
        read.name = "read";
        ClassNode probe = type("OriginalModelReader");
        probe.methods.add(read);
        define(probe);
    }

    private Method entry(JarFile jar, String name) throws Exception {
        ClassNode source = PatchItemModelLocations.read(jar, name);
        MethodNode load = method(source, "loadModel", "(" + RL + ")Lnet/minecraftforge/client/model/IModel;");
        ClassNode probe = type("LoaderEntry" + generated++);
        MethodNode run = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "read",
                "(Ljava/lang/Object;" + RL + RM + ")Ljava/io/Reader;", null,
                new String[] {"java/io/IOException"});
        // Copy through the first resource-read argument, then call the original reader.
        // This includes the actual installed normalization call, if present.
        boolean found = false;
        for (AbstractInsnNode insn : load.instructions) {
            if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals(BASE + "ModelHelper")) {
                found = true;
                break;
            }
            if (insn.getOpcode() >= 0) run.instructions.add(insn.clone(new HashMap<LabelNode, LabelNode>()));
        }
        check(found, "loader must read its model first");
        run.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
        run.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "OriginalModelReader", "read",
                "(" + RL + RM + ")Ljava/io/Reader;", false));
        run.instructions.add(new InsnNode(Opcodes.ARETURN));
        probe.methods.add(run);
        return define(probe).getMethod("read", Object.class, ResourceLocation.class, IResourceManager.class);
    }

    private Method reduced(JarFile jar) throws Exception {
        ClassNode source = PatchItemModelLocations.read(jar, BASE + "MaterialModelLoader");
        ClassNode probe = type("OriginalReducedPath");
        probe.methods.add(method(source, "getReducedPath", "(" + RL + ")" + RL));
        return define(probe).getMethod("getReducedPath", ResourceLocation.class);
    }

    private static String read(Method method, ResourceLocation location, IResourceManager manager) throws Throwable {
        try (Reader reader = (Reader) method.invoke(null, null, location, manager)) {
            StringBuilder result = new StringBuilder();
            char[] chars = new char[512];
            int length;
            while ((length = reader.read(chars)) >= 0) result.append(chars, 0, length);
            return result.toString();
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    public static void main(String[] args) throws Throwable {
        ModelLocationTest harness = new ModelLocationTest();
        try (JarFile oldTcon = new JarFile(args[0]); JarFile newTcon = new JarFile(args[1]);
                JarFile oldArmor = new JarFile(args[2]); JarFile newArmor = new JarFile(args[3])) {
            harness.reader(oldTcon);
            harness.fingerprint(oldArmor, newArmor);
            Map<String, Method> oldEntries = new HashMap<String, Method>();
            Map<String, Method> newEntries = new HashMap<String, Method>();
            for (String loader : new String[] {"MaterialModelLoader", "ToolModelLoader", "ArmorModelLoader"}) {
                boolean armor = loader.equals("ArmorModelLoader");
                String name = armor ? "c4/conarm/client/utils/" + loader : BASE + loader;
                oldEntries.put(loader, harness.entry(armor ? oldArmor : oldTcon, name));
                newEntries.put(loader, harness.entry(armor ? newArmor : newTcon, name));
            }
            Method reduced = harness.reduced(newTcon);
            final Path resources = Paths.get(args[4]);
            IResourceManager manager = new IResourceManager() {
                public IResource func_110536_a(final ResourceLocation location) throws IOException {
                    final Path path = resources.resolve("assets").resolve(location.func_110624_b())
                            .resolve(location.func_110623_a());
                    if (!Files.isRegularFile(path)) throw new FileNotFoundException(location.toString());
                    return new IResource() {
                        public InputStream func_110527_b() throws IOException { return Files.newInputStream(path); }
                    };
                }
            };
            int reproduced = 0;
            for (String line : Files.readAllLines(Paths.get(args[5]), StandardCharsets.UTF_8)) {
                String[] columns = line.split("\t");
                String loader = columns[0];
                String[] id = columns[1].split(":", 2);
                ResourceLocation inventory = new ModelResourceLocation(id[0], id[1], "inventory");
                try {
                    read(oldEntries.get(loader), inventory, manager);
                    throw new AssertionError("original unexpectedly found relative model " + inventory);
                } catch (FileNotFoundException expected) { reproduced++; }
                ResourceLocation absolute = new ResourceLocation(id[0], "models/item/" + id[1]);
                String reference = read(oldEntries.get(loader), absolute, manager);
                check(reference.equals(read(newEntries.get(loader), inventory, manager)),
                        "real resource bytes must match " + inventory);
                check(reference.equals(read(newEntries.get(loader), absolute, manager)), "full path parity");
                ResourceLocation normalized = ItemModelLocation.normalize(inventory);
                check(ItemModelLocation.normalize(normalized) == normalized, "normalization idempotent");
                check(reduced.invoke(null, normalized).toString().equals(columns[1]), "registered part/tool identity");
            }
            check(reproduced == 71, "all 67 TConstruct API + 4 ConArm failures reproduced");
            for (String loader : newEntries.keySet()) {
                try {
                    read(newEntries.get(loader), new ResourceLocation("test", "absent.tcon"), manager);
                    throw new AssertionError("genuine missing model was hidden");
                } catch (FileNotFoundException expected) { check(true, "missing still propagates"); }
                final IOException failure = new IOException("resource pack stream failure");
                IResourceManager broken = new IResourceManager() {
                    public IResource func_110536_a(ResourceLocation location) throws IOException { throw failure; }
                };
                try {
                    read(newEntries.get(loader), new ResourceLocation("test", "anything.tcon"), broken);
                    throw new AssertionError("resource failure was hidden");
                } catch (IOException expected) { check(expected == failure, "same resource failure propagates"); }
            }
            ResourceLocation item = new ResourceLocation("test", "item/parts/head.tmat");
            check(ItemModelLocation.normalize(item).toString().equals("test:models/item/parts/head.tmat"), "item prefix");
            System.out.println("Original IOException reproduction: " + reproduced + " / 71 model locations");
            System.out.println("Model location checks passed: " + checks);
        }
    }
}
