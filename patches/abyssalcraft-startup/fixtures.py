"""Compile-only game dependencies for executing copied production methods.

No target method is reimplemented here. Actual vendor classes supply all methods
under test; these fixtures replace the game, GUI/logging and encrypted transport.
"""
SOURCES = {
    "sonar.fluxnetworks.FluxConfig": """
public final class FluxConfig { public static boolean enableFluxRecipe, enableOldRecipe; }""",
    "net.minecraft.util.ResourceLocation": """
public class ResourceLocation {
    private final String namespace, path;
    public ResourceLocation(String namespace, String path) { this.namespace=namespace; this.path=path; }
    public String toString() { return namespace + ":" + path; }
}""",
    "net.minecraftforge.fml.relauncher.Side": """
public enum Side { CLIENT, SERVER; public boolean isServer() { return this == SERVER; } }""",
    "net.minecraftforge.fml.common.FMLCommonHandler": """
public final class FMLCommonHandler {
    public static FMLCommonHandler instance() { return new FMLCommonHandler(); }
    public net.minecraftforge.fml.relauncher.Side getSide() { return net.minecraftforge.fml.relauncher.Side.CLIENT; }
}""",
    "net.minecraftforge.fml.common.FMLLog": """
public final class FMLLog { public static void log(String mod, org.apache.logging.log4j.Level level, String message, Object... args) {} }""",
    "com.shinoow.abyssalcraft.common.util.ACLogger": """
public final class ACLogger { public static void severe(String s, Object... args) {} public static void warning(String s, Object... args) {} }""",
    "com.shinoow.abyssalcraft.lib.NecronomiconText": """
public final class NecronomiconText { public static String LABEL_PATRONS="Patrons"; }""",
    "com.shinoow.abyssalcraft.api.necronomicon.NecroData": """
public class NecroData {
    public static class Chapter {
        private final String id, label;
        private final java.util.List<Page> pages=new java.util.ArrayList<Page>();
        public Chapter(String id,String label,int index) { this.id=id; this.label=label; }
        public void addPage(Page page) { pages.add(page); }
        public String toString() { return id+":"+label+":"+pages; }
    }
    public static class Page {
        private final Object icon; private final String name;
        public Page(int type,String label,int index,Object icon,String name) { this.icon=icon; this.name=name; }
        public String toString() { return icon+":"+name; }
    }
}""",
    "com.shinoow.abyssalcraft.lib.util.NecroDataJsonUtil": """
public final class NecroDataJsonUtil {
    public static com.shinoow.abyssalcraft.api.necronomicon.NecroData.Chapter deserializeChapter(com.google.gson.JsonObject data) {
        return new com.shinoow.abyssalcraft.api.necronomicon.NecroData.Chapter("remote",data.toString(),0);
    }
}""",
    "com.shinoow.abyssalcraft.client.gui.necronomicon.GuiNecronomicon": """
public final class GuiNecronomicon {
    public static String result;
    public static void setPatreonInfo(com.shinoow.abyssalcraft.api.necronomicon.NecroData.Chapter chapter) { result=chapter.toString(); }
}""",
    "xaero.map.WorldMap": """
public final class WorldMap { public static int newestUpdateID; public static boolean isOutdated=true;
    public static String versionID="1_1",latestVersion,latestVersionMD5; }""",
    "xaero.map.settings.ModSettings": """
public final class ModSettings { public static boolean updateNotification=true; public static int ignoreUpdate; }""",
    "xaero.common.settings.ModSettings": """
public final class ModSettings { public static boolean updateNotification=true; public static int ignoreUpdate; }""",
    "xaero.common.gui.widget.WidgetLoadingHandler": """
public class WidgetLoadingHandler { public void loadWidget(String value) {} }""",
    "xaero.common.IXaeroMinimap": """
public interface IXaeroMinimap {
    String getVersionsURL(); String getVersionID();
    void setMessage(String value); void setNewestUpdateID(int value); int getNewestUpdateID();
    void setOutdated(boolean value); void setLatestVersion(String value); void setLatestVersionMD5(String value);
    xaero.common.gui.widget.WidgetLoadingHandler getWidgetLoader();
}""",
    "xaero.patreon.decrypt.DecryptInputStream": """
public class DecryptInputStream extends java.io.FilterInputStream {
    public DecryptInputStream(java.io.InputStream input,javax.crypto.Cipher cipher) { super(input); }
}""",
    "xaero.patreon.PatreonMod4": """
public class PatreonMod4 { public PatreonMod4(String id,String name,String url,String version) {} }""",
    "net.minecraft.client.Minecraft": """
public class Minecraft {
    public static Minecraft func_71410_x() { return new Minecraft(); }
    public net.minecraft.util.Session func_110432_I() { return new net.minecraft.util.Session(); }
}""",
    "net.minecraft.util.Session": """
public class Session { public com.mojang.authlib.GameProfile func_148256_e() { return new com.mojang.authlib.GameProfile(); } }""",
    "com.mojang.authlib.GameProfile": """
public class GameProfile { public String getName() { return "tester"; } }""",
    "chanceCubes.CCubesCore": """
public class CCubesCore { public static org.apache.logging.log4j.Logger logger; }""",
    "net.minecraft.launchwrapper.Launch": """
public class Launch { public static final java.util.Map<String,Object> blackboard=new java.util.HashMap<String,Object>(); }""",
    "net.minecraft.launchwrapper.LaunchClassLoader": """
public class LaunchClassLoader extends java.net.URLClassLoader {
    public final java.util.List<String> registrations=new java.util.ArrayList<String>();
    public LaunchClassLoader() { super(new java.net.URL[0]); }
    public void registerTransformer(String name) { registrations.add(name); }
}""",
    "net.minecraftforge.fml.common.launcher.FMLInjectionAndSortingTweaker": """
public class FMLInjectionAndSortingTweaker implements net.minecraft.launchwrapper.ITweaker {
    public void acceptOptions(java.util.List<String> args,java.io.File game,java.io.File assets,String profile) {}
    public void injectIntoClassLoader(net.minecraft.launchwrapper.LaunchClassLoader loader) {}
    public String getLaunchTarget() { return ""; } public String[] getLaunchArguments() { return new String[0]; }
}""",
    "net.minecraftforge.fml.relauncher.CoreModManager": """
public class CoreModManager {
    public static class FMLPluginWrapper implements net.minecraft.launchwrapper.ITweaker {
        public final int sortIndex; private final String transformer;
        public FMLPluginWrapper(int order,String transformer) { sortIndex=order; this.transformer=transformer; }
        public void acceptOptions(java.util.List<String> args,java.io.File game,java.io.File assets,String profile) {}
        public void injectIntoClassLoader(net.minecraft.launchwrapper.LaunchClassLoader loader) { loader.registerTransformer(transformer); }
        public String getLaunchTarget() { return ""; } public String[] getLaunchArguments() { return new String[0]; }
    }
}""",
    "optifine.LaunchUtils": """
public class LaunchUtils { public static boolean isForgeServer() { return false; } }""",
}


def write(directory):
    paths = []
    for name, source in sorted(SOURCES.items()):
        package, simple = name.rsplit(".", 1)
        path = directory / (name.replace(".", "/") + ".java")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("package " + package + ";\n" + source.strip() + "\n", encoding="utf-8")
        paths.append(path)
    return paths
