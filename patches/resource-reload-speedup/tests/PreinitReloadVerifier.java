import greedycraft.resourcefastpath.PreinitReloadTransformer;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Runs vanilla and transformed resource managers with actual pack dispatch. */
public final class PreinitReloadVerifier {
    static Path minecraft;
    static int checks;
    static void check(boolean ok, String message) {
        checks++; if (!ok) throw new AssertionError(message);
    }
    static byte[] read(String name) throws Exception {
        try (JarFile jar = new JarFile(minecraft.toFile());
             InputStream in = jar.getInputStream(jar.getJarEntry(name + ".class"));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
    static final class Loader extends ClassLoader {
        final boolean patched;
        Loader(boolean patched) { super(PreinitReloadVerifier.class.getClassLoader()); this.patched = patched; }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals("cev") && !name.equals("cev$1")) return super.loadClass(name, resolve);
            Class<?> type = findLoadedClass(name);
            if (type == null) {
                try {
                    byte[] bytes = read(name);
                    if (patched && name.equals("cev")) bytes = new PreinitReloadTransformer()
                            .transform(name, "net.minecraft.client.resources.SimpleReloadableResourceManager", bytes);
                    type = defineClass(name, bytes, 0, bytes.length);
                } catch (Exception e) { throw new ClassNotFoundException(name, e); }
            }
            if (resolve) resolveClass(type);
            return type;
        }
    }
    static Object pack(final String name, final String contents) throws Exception {
        Class<?> api = Class.forName("cer");
        return Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[] {api}, (p, m, args) -> {
            if (m.getName().equals("c")) return Collections.singleton("test");
            if (m.getReturnType() == String.class) return name;
            if (m.getReturnType() == boolean.class) return true;
            if (m.getReturnType() == InputStream.class) return new ByteArrayInputStream(contents.getBytes("UTF-8"));
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            return null;
        });
    }
    static final class Scenario {
        final Object manager; final Class<?> type; final Method reload; int notifications;
        Scenario(boolean patched) throws Exception {
            type = new Loader(patched).loadClass("cev");
            manager = type.getConstructor(Class.forName("cfg")).newInstance(new Object[] {null});
            reload = type.getMethod("a", List.class);
            Class<?> listener = Class.forName("ceq");
            Object callback = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[] {listener},
                    (p, m, args) -> { if (m.getName().equals("a")) notifications++; return null; });
            type.getMethod("a", listener).invoke(manager, callback);
            check(notifications == 1, "new listeners initialize immediately");
        }
        void reload(List<?> packs) {
            try { reload.invoke(manager, packs); } catch (Exception e) { throw new RuntimeException(e); }
        }
        String resource() throws Exception {
            Class<?> location = Class.forName("nf");
            Object id = location.getConstructor(String.class, String.class).newInstance("test", "asset.txt");
            Object resource = type.getMethod("a", location).invoke(manager, id);
            InputStream in = null;
            for (Method method : resource.getClass().getMethods()) {
                if (method.getReturnType() == InputStream.class && method.getParameterTypes().length == 0)
                    in = (InputStream) method.invoke(resource);
            }
            check(in != null, "resource stream found");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(); int b;
            while ((b = in.read()) >= 0) bytes.write(b);
            in.close(); return new String(bytes.toByteArray(), "UTF-8");
        }
    }
    public static void main(String[] args) throws Exception {
        for (String name : new String[] {"PreinitReloadGate", "PreinitReloadTransformer", "PreinitReloadPlugin"}) {
            String binary = "greedycraft.resourcefastpath." + name;
            Class<?> injected = Class.forName(binary);
            ClassNode injectedNode = new ClassNode();
            try (InputStream in = injected.getResourceAsStream(name + ".class")) {
                new ClassReader(in).accept(injectedNode, 0);
            }
            check(injectedNode.version == 52, "injected Java 8 class");
            for (MethodNode method : injectedNode.methods)
                new Analyzer<BasicValue>(new BasicVerifier()).analyze(injectedNode.name, method);
            check(true, "injected class JVM loaded and ASM verified");
        }
        minecraft = Paths.get(args[0], "instance/versions/1.12.2/1.12.2.jar");
        byte[] raw = read("cev");
        PreinitReloadTransformer transformer = new PreinitReloadTransformer();
        byte[] patched = transformer.transform("cev", "cev", raw);
        check(!Arrays.equals(raw, patched), "actual vanilla target patched");
        check(Arrays.equals(patched, transformer.transform("cev", "cev", patched)), "idempotent");
        check(transformer.transform("other", "other", raw) == raw, "unrelated bytecode unchanged");
        check(transformer.transform("cev", "cev", null) == null, "null pass through");
        ClassNode node = new ClassNode(); new ClassReader(patched).accept(node, 0);
        for (MethodNode method : node.methods) new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
        check(true, "ASM BasicVerifier actual manager, all methods");
        Object a = pack("base", "base"), b = pack("new", "override");
        List<Object> initial = Collections.singletonList(a);
        Scenario vanilla = new Scenario(false), fast = new Scenario(true);
        vanilla.reload(initial); fast.reload(initial);
        check(fast.notifications == 2, "first full reload always runs");
        new alexiil.mc.mod.load.render.MinecraftDisplayerRenderer(() -> vanilla.reload(initial));
        new alexiil.mc.mod.load.render.MinecraftDisplayerRenderer(() -> fast.reload(initial));
        check(vanilla.notifications == 3 && fast.notifications == 2, "only duplicate CLS fanout coalesced");
        check(vanilla.resource().equals(fast.resource()), "resource visibility identical after coalescing");
        List<Object> added = Arrays.asList(a, b);
        new alexiil.mc.mod.load.render.MinecraftDisplayerRenderer(() -> fast.reload(added));
        vanilla.reload(added);
        check(fast.notifications == 3, "new pack forces listeners even in CLS constructor");
        check(fast.resource().equals("override") && vanilla.resource().equals(fast.resource()), "pack priority and immediate reads");
        fast.reload(added); vanilla.reload(added);
        check(fast.notifications == 4, "mod selective/full calls preserved");
        fast.reload(Arrays.asList(b, a));
        check(fast.resource().equals("base"), "pack reorder respected");
        fast.reload(initial);
        check(fast.resource().equals("base"), "removed pack disappears");
        int before = fast.notifications; fast.reload(initial); fast.reload(initial);
        check(fast.notifications == before + 2, "final Forge and in-game F3+T listeners always run");
        System.setProperty("gc112.resourceReload.disableCoalescing", "true");
        before = fast.notifications;
        new alexiil.mc.mod.load.render.MinecraftDisplayerRenderer(() -> fast.reload(initial));
        check(fast.notifications == before + 1, "runtime opt-out");
        System.clearProperty("gc112.resourceReload.disableCoalescing");
        System.out.println("PASS " + checks + " checks: actual vanilla/transformed manager differential, ASM BasicVerifier, -Xverify:all");
    }
}
