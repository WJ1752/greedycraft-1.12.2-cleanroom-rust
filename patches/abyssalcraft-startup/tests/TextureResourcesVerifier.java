import java.awt.image.BufferedImage;
import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Execute real ResourceLoader and FluidDrawers methods without booting the game. */
public final class TextureResourcesVerifier implements Opcodes {
    public static final class Location {
        final String domain, path;
        public Location(String domain, String path) { this.domain = domain; this.path = path; }
        public String func_110624_b() { return domain; }
        public String func_110623_a() { return path; }
    }
    public static final class Game {
        static final Game INSTANCE = new Game();
        public File field_71412_D;
        public static Game func_71410_x() { return INSTANCE; }
    }
    public static final class Logs { public static org.apache.logging.log4j.Logger logger; }
    public static final class Sprite { public Sprite() {} }
    private static int methods;
    private static byte[] load(Path jar, String type) throws Exception {
        byte[] bytes = StartupPatchVerifier.entry(jar, type.replace('.', '/') + ".class");
        ClassNode node = StartupPatchVerifier.read(bytes);
        for (MethodNode method : node.methods) if ((method.access & (ACC_ABSTRACT | ACC_NATIVE)) == 0) {
            new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
            methods++;
        }
        return bytes;
    }
    private static byte[] remap(byte[] data, final Map<String, String> names) {
        return StartupPatchVerifier.remap(data, new Remapper() {
            @Override public String map(String name) { return names.containsKey(name) ? names.get(name) : name; }
        });
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]), mods = root.resolve("instance/game/mods");
        int injected = 0;
        Path candidate = Paths.get(args[1]).resolve("gc112-abyssalcraft-startup-1.0.jar");
        try (java.util.zip.ZipFile jar = new java.util.zip.ZipFile(candidate.toFile())) {
            Enumeration<? extends java.util.zip.ZipEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                String entry = entries.nextElement().getName();
                if (!entry.endsWith(".class")) continue;
                String name = entry.substring(0, entry.length() - 6).replace('/', '.');
                ClassNode node = StartupPatchVerifier.read(load(candidate, name));
                check(node.version == 52, "injected class targets Java 8: " + name);
                Class.forName(name, false, TextureResourcesVerifier.class.getClassLoader());
                injected++;
            }
        }
        System.out.println("PASS: all " + injected + " injected classes: major 52, ASM BasicVerifier and JVM class loading");
        Map<String, String> names = new HashMap<String, String>();
        names.put("net/minecraft/util/ResourceLocation", org.objectweb.asm.Type.getInternalName(Location.class));
        names.put("net/minecraft/client/Minecraft", org.objectweb.asm.Type.getInternalName(Game.class));
        names.put("lumien/resourceloader/ResourceLoader", org.objectweb.asm.Type.getInternalName(Logs.class));
        String loaderName = "lumien.resourceloader.loader.NormalResourceLoader";
        byte[] actual = load(mods.resolve("ResourceLoader-MC1.12.1-1.5.3.jar"), loaderName);
        byte[] projected = remap(StartupPatchVerifier.project(actual, "func_110589_b", "func_110590_a"), names);
        Game.INSTANCE.field_71412_D = root.resolve("instance/game").toFile();
        String[] resources = {
            "minecraft:textures/missingno.png", "minecraft:textures/models/pillar_base_d.png",
            "fluiddrawers:textures/generated/framing/side.png", "minecraft:textures/.png",
            "minecraft:textures/models/pillar_mid_d.png", "minecraft:textures/blocks/proximity_spawner.png",
            "minecraft:textures/textures/atlas/blocks.png.png", "minecraft:textures/blocks/untitled.png",
            "fluiddrawers:textures/generated/framing/front.png", "bountifulbaubles:textures/items/flare_gun/particle.png",
            "fluiddrawers:textures/generated/framing/trim.png"
        };
        try (StartupPatchVerifier.Isolated loader = new StartupPatchVerifier.Isolated(Collections.singletonMap(loaderName, projected))) {
            Class<?> type = loader.loadClass(loaderName);
            Object pack = type.getConstructor().newInstance();
            for (String resource : resources) {
                String[] parts = resource.split(":", 2);
                Location location = new Location(parts[0], parts[1]);
                check((Boolean) type.getMethod("func_110589_b", Location.class).invoke(pack, location), resource);
                try (InputStream input = (InputStream) type.getMethod("func_110590_a", Location.class).invoke(pack, location)) {
                    BufferedImage image = ImageIO.read(input);
                    check(image != null && image.getWidth() > 0 && image.getHeight() > 0, resource);
                }
                System.out.println("PASS: ResourceLoader opens valid PNG " + resource);
            }
        }
        String mapper = "xyz.phanta.fluiddrawers.client.model.FramedTextureModel$FramingTextureMapper";
        Path fluid = mods.resolve("fluiddrawers-1.12.2-1.0.6.jar");
        byte[] mapperBytes = load(fluid, mapper);
        load(fluid, mapper + "$SentinelTextureAtlasSprite");
        names.put("net/minecraft/client/renderer/texture/TextureAtlasSprite", org.objectweb.asm.Type.getInternalName(Sprite.class));
        names.put(mapper.replace('.', '/') + "$SentinelTextureAtlasSprite", org.objectweb.asm.Type.getInternalName(Sprite.class));
        byte[] executable = remap(StartupPatchVerifier.project(mapperBytes, "apply", "<clinit>"), names);
        try (StartupPatchVerifier.Isolated loader = new StartupPatchVerifier.Isolated(Collections.singletonMap(mapper, executable))) {
            Class<?> type = loader.loadClass(mapper);
            Object instance = type.getConstructor().newInstance();
            Field downstream = type.getDeclaredField("downstream"); downstream.setAccessible(true);
            Sprite ordinary = new Sprite();
            downstream.set(instance, (java.util.function.Function<Location, Sprite>) value -> ordinary);
            Set<Object> markers = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
            for (String part : new String[] {"front", "side", "trim"}) {
                Object marker = StartupPatchVerifier.invoke(type, instance, "apply", new Class<?>[] {Location.class},
                        new Location("fluiddrawers", "generated/framing/" + part));
                Field field = type.getDeclaredField("MARKER_SPRITE_" + part.toUpperCase(Locale.ROOT));
                field.setAccessible(true);
                check(marker == field.get(null) && marker != ordinary, "mapper retains exact marker " + part);
                markers.add(marker);
            }
            check(markers.size() == 3, "all three framing identities remain distinct");
            check(StartupPatchVerifier.invoke(type, instance, "apply", new Class<?>[] {Location.class},
                    new Location("minecraft", "blocks/stone")) == ordinary, "normal sprite delegation unchanged");
        }
        System.out.println("PASS: W6-1: 11 real ResourceLoader PNG reads; FluidDrawers marker identities/delegation preserved; "
                + methods + " vendor methods ASM BasicVerifier; Java 25 -Xverify:all");
    }
}
