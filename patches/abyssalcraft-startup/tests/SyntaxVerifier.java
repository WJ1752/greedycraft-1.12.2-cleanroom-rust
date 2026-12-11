import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import net.minecraftforge.common.config.Configuration;
import stanhebben.zenscript.*;
import stanhebben.zenscript.compiler.*;
import stanhebben.zenscript.expression.partial.IPartialExpression;
import stanhebben.zenscript.symbols.SymbolType;
import stanhebben.zenscript.type.ZenType;

/** Uses the installed Forge CFG parser and CraftTweaker grammar, without booting the client. */
public final class SyntaxVerifier {
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]), build = Paths.get(args[1]);
        Field home = net.minecraftforge.fml.relauncher.FMLInjectionData.class.getDeclaredField("minecraftHome");
        home.setAccessible(true); home.set(null, build.toFile());
        int configs = 0;
        for (String relative : Files.readAllLines(build.resolve("f2-configs.txt"), StandardCharsets.UTF_8)) {
            Path source = root.resolve(relative), copy = build.resolve("cfg-parse").resolve(relative);
            Files.createDirectories(copy.getParent()); Files.copy(source, copy, StandardCopyOption.REPLACE_EXISTING);
            Configuration parsed = new Configuration(copy.toFile());
            if (parsed.getCategoryNames().isEmpty()) throw new AssertionError("No CFG categories: " + relative);
            if (!Arrays.equals(Files.readAllBytes(source), Files.readAllBytes(copy))) throw new AssertionError("CFG recovered instead of parsing: " + relative);
            configs++;
        }
        Path script = root.resolve("instance/game/scripts/misc/disabled_items.zs");
        StringBuilder code = new StringBuilder();
        for (String line : Files.readAllLines(script, StandardCharsets.UTF_8)) code.append(line.trim().startsWith("#") ? "" : line).append('\n');
        final SymbolType symbol = new SymbolType(ZenType.ANY);
        final Object[] partial = new Object[1], compiler = new Object[1];
        IZenErrorLogger logger = (IZenErrorLogger) Proxy.newProxyInstance(SyntaxVerifier.class.getClassLoader(),
                new Class<?>[] {IZenErrorLogger.class}, (proxy, method, values) -> {
                    if (method.getName().equals("error")) throw new AssertionError(Arrays.toString(values));
                    return null;
                });
        partial[0] = Proxy.newProxyInstance(SyntaxVerifier.class.getClassLoader(), new Class<?>[] {IPartialExpression.class},
                (proxy, method, values) -> {
                    if (method.getName().equals("toSymbol")) return symbol;
                    if (method.getName().equals("getType") || method.getName().equals("toType")) return ZenType.ANY;
                    if (method.getName().equals("getMember")) return partial[0];
                    return null;
                });
        compiler[0] = Proxy.newProxyInstance(SyntaxVerifier.class.getClassLoader(), new Class<?>[] {IZenCompileEnvironment.class},
                (proxy, method, values) -> {
                    if (method.getName().equals("getErrorLogger")) return logger;
                    if (method.getName().equals("getBracketed") || method.getName().equals("getGlobal")) return symbol;
                    return null;
                });
        IEnvironmentGlobal global = (IEnvironmentGlobal) Proxy.newProxyInstance(SyntaxVerifier.class.getClassLoader(),
                new Class<?>[] {IEnvironmentGlobal.class}, (proxy, method, values) -> {
                    switch (method.getName()) {
                        case "getEnvironment": return compiler[0];
                        case "getValue": return partial[0];
                        case "getType": return ZenType.ANY;
                        case "error": throw new AssertionError(Arrays.toString(values));
                        case "containsClass": return false;
                        case "getClassNames": return Collections.emptySet();
                        default: return null;
                    }
                });
        ZenTokener tokens = new ZenTokener(code.toString(), (IZenCompileEnvironment) compiler[0], script.toString(), false);
        ZenParsedFile parsed = new ZenParsedFile(script.toString(), "F2Script", tokens, global);
        if (tokens.hasNext() || parsed.getStatements().isEmpty()) throw new AssertionError("Unparsed script");
        System.out.println("PASS: " + configs + " CFG files parsed by installed Forge; disabled_items.zs parsed by installed CraftTweaker grammar");
        System.out.println("PASS: script grammar only; game registry/type binding remains part of the next client acceptance run");
    }
}
