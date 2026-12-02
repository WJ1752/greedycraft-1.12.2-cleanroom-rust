import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.optifine.shaders.config.ShaderOption;
import net.optifine.shaders.config.ShaderOptionSwitch;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/** Compile with ASM 9 and OptiFine G5. Writes individual class replacements. */
public final class PatchShaderPackParser implements Opcodes {
    static final String PARSER = "net/optifine/shaders/config/ShaderPackParser";
    static final String SWITCH = "net/optifine/shaders/config/ShaderOptionSwitch";
    static final String TEXTURE = "mods/Hileb/optirefine/mixin/defaults/minecraft/client/renderer/texture/MixinTextureMap";
    static final String FML = "net/minecraftforge/fml/client/FMLClientHandler";

    // Only these two method bodies are copied to the game. Their private-member
    // references are rebound to the original owner (no reflection or new fields).
    static class Templates {
        static Pattern PATTERN_IFDEF;
        static Set<String> gc112$usedSwitches(String[] lines) {
            if (lines.length == 0) return Collections.emptySet();
            Set<String> names = new HashSet<>();
            Matcher matcher = PATTERN_IFDEF.matcher("");
            for (String line : lines) {
                if (matcher.reset(line).matches()) names.add(matcher.group(2));
            }
            return names;
        }

        static boolean gc112$isUsed(ShaderOption option, String[] lines, Set<String> used) {
            if (option.getClass() == ShaderOptionSwitch.class) return used.contains(option.getName());
            return isOptionUsed(option, lines);
        }

        private static native boolean isOptionUsed(ShaderOption option, String[] lines);
    }

    static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    static ClassNode read(Path jar, String name, String hash) throws Exception {
        try (JarFile input = new JarFile(jar.toFile())) {
            byte[] bytes = input.getInputStream(input.getJarEntry(name + ".class")).readAllBytes();
            if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(hash))
                throw new IllegalArgumentException("Unexpected input " + name);
            return read(bytes);
        }
    }

    static MethodNode template(String name, ClassNode target) throws Exception {
        try (var stream = Templates.class.getResourceAsStream("PatchShaderPackParser$Templates.class")) {
            ClassNode templates = read(stream.readAllBytes());
            MethodNode method = templates.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
            for (var insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(templates.name)) call.owner = target.name;
                if (insn instanceof FieldInsnNode field && field.owner.equals(templates.name)) field.owner = target.name;
            }
            target.methods.add(method);
            return method;
        }
    }

    static InsnList pump() {
        InsnList code = new InsnList();
        code.add(new MethodInsnNode(INVOKESTATIC, FML, "instance", "()L" + FML + ";", false));
        code.add(new MethodInsnNode(INVOKEVIRTUAL, FML, "processWindowMessages", "()V", false));
        return code;
    }

    static void patchParser(ClassNode parser, ClassNode switches) throws Exception {
        MethodNode index = template("gc112$usedSwitches", switches);
        MethodNode lookup = template("gc112$isUsed", parser);
        MethodNode collect = parser.methods.stream().filter(m -> m.name.equals("collectShaderOptions")
            && Type.getArgumentCount(m.desc) == 3).findFirst().orElseThrow();
        int slot = collect.maxLocals++;
        collect.instructions.insert(pump());
        for (var insn : collect.instructions.toArray()) {
            if (insn instanceof MethodInsnNode call && call.owner.equals(PARSER)) {
                if (call.name.equals("getLines")) {
                    InsnList code = new InsnList();
                    code.add(new InsnNode(DUP));
                    code.add(new MethodInsnNode(INVOKESTATIC, SWITCH, index.name, index.desc, false));
                    code.add(new VarInsnNode(ASTORE, slot));
                    collect.instructions.insert(call, code);
                } else if (call.name.equals("isOptionUsed")) {
                    collect.instructions.insertBefore(call, new VarInsnNode(ALOAD, slot));
                    call.name = lookup.name;
                    call.desc = lookup.desc;
                }
            }
            if (insn instanceof FrameNode frame) {
                // The original G5 collector uses only single-slot locals.
                while (frame.local.size() < slot) frame.local.add(TOP);
                frame.local.add("java/util/Set");
            }
        }
    }

    static void patchTexture(ClassNode node) {
        MethodNode atlas = node.methods.stream().filter(m -> m.name.equals("optiRefine$loadTextureAtlas")).findFirst().orElseThrow();
        for (var insn : atlas.instructions) {
            if (insn instanceof MethodInsnNode call && call.owner.equals("net/optifine/SpriteDependencies")
                && call.name.equals("resolveDependencies")) {
                // Pump once for each sprite before opening its resource or calling its loader.
                atlas.instructions.insertBefore(call, pump());
                return;
            }
        }
        throw new IllegalStateException("Missing atlas sprite loop");
    }

    static void write(Path dir, ClassNode node) throws Exception {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        byte[] bytes = writer.toByteArray();
        for (MethodNode m : read(bytes).methods) new Analyzer<>(new BasicVerifier()).analyze(node.name, m);
        Path out = dir.resolve(node.name + ".class");
        Files.createDirectories(out.getParent());
        Files.write(out, bytes);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Usage: PatchShaderPackParser <OptiFine.jar> <OptiRefine.jar> <out-dir>");
        Path optifine = Path.of(args[0]), out = Path.of(args[2]);
        ClassNode parser = read(optifine, PARSER, "e71cbcbf8f923164f26bda1e89778231b8e56798021614c4d6e9a5fc0ff8c3a8");
        ClassNode switches = read(optifine, SWITCH, "a29fae52bca9f9f4b489d7e07c541e257f71fca0a6ffb9f23563104054b03bf4");
        ClassNode texture = read(Path.of(args[1]), TEXTURE, "05be449b3cee95a3a41272828b1f2f6bc93aa5557149ab96c1eab150a07b74cb");
        patchParser(parser, switches);
        patchTexture(texture);
        write(out, parser);
        write(out, switches);
        write(out, texture);
    }
}
