import greedycraft.abyssalcraft.SupporterListPlugin;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import java.util.jar.Manifest;
import net.minecraft.launchwrapper.*;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import net.minecraftforge.fml.relauncher.CoreModManager.FMLPluginWrapper;
import net.minecraftforge.fml.common.launcher.FMLInjectionAndSortingTweaker;
import org.objectweb.asm.tree.*;

/** Uses the installed CoreModManager's real sorting bytecode with inert tweakers. */
final class TransformerOrdering {
    static void verify(Path root,Path build,SupporterListPlugin plugin)throws Exception {
        String manager="net.minecraftforge.fml.relauncher.CoreModManager";
        Path cleanroom=root.resolve("instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar");
        byte[] bytes=StartupPatchVerifier.entry(cleanroom,manager.replace('.','/')+".class");
        ClassNode projected=StartupPatchVerifier.read(StartupPatchVerifier.project(bytes,"sortTweakList","lambda$sortTweakList$0","lambda$sortTweakList$1"));
        projected.fields.removeIf(field -> !field.name.equals("tweakSorting"));
        for(FieldNode field:projected.fields) field.access &= ~org.objectweb.asm.Opcodes.ACC_FINAL;
        Path optifine=root.resolve("instance/game/mods/OptiFine_1.12.2_HD_U_G5.jar");
        Manifest manifest=new Manifest(new ByteArrayInputStream(StartupPatchVerifier.entry(optifine,"META-INF/MANIFEST.MF")));
        int ofOrder=Integer.parseInt(manifest.getMainAttributes().getValue("TweakOrder"));
        int order=SupporterListPlugin.class.getAnnotation(IFMLLoadingPlugin.SortingIndex.class).value();
        StartupPatchVerifier.check(ofOrder==-1000 && order==1001,"installed manifest/annotation order");
        try(StartupPatchVerifier.Isolated loader=new StartupPatchVerifier.Isolated(
                Collections.singletonMap(manager,StartupPatchVerifier.write(projected)),optifine)) {
            ITweaker opti=(ITweaker)loader.loadClass(manifest.getMainAttributes().getValue("TweakClass")).getConstructor().newInstance();
            FMLPluginWrapper ours=new FMLPluginWrapper(order,plugin.getASMTransformerClass()[0]);
            List<ITweaker> tweaks=new ArrayList<>(Arrays.asList(ours,opti,new FMLInjectionAndSortingTweaker()));
            Launch.blackboard.put("Tweaks",tweaks);
            Class<?> type=loader.loadClass(manager);Field sorting=type.getDeclaredField("tweakSorting");sorting.setAccessible(true);
            Map<String,Integer> orders=new HashMap<>(); orders.put(opti.getClass().getName(),ofOrder); sorting.set(null,orders);
            StartupPatchVerifier.invoke(type,null,"sortTweakList",new Class<?>[0]);
            StartupPatchVerifier.check(tweaks.get(1)==opti && tweaks.get(2)==ours,"real CoreModManager sorts OF first");
            LaunchClassLoader recorded=new LaunchClassLoader();
            for(ITweaker tweak:tweaks)tweak.injectIntoClassLoader(recorded);
            StartupPatchVerifier.check(recorded.registrations.equals(Arrays.asList("optifine.OptiFineClassTransformer",
                    SupporterListPlugin.class.getName())),"actual OF tweaker registers before coremod wrapper");
            // Apply the inspected full-class replacement at its actual sorted position.
            byte[] chain=StartupPatchVerifier.entry(root.resolve("instance/versions/1.12.2/1.12.2.jar"),"ced.class");
            for(String transformer:recorded.registrations) {
                if(transformer.equals("optifine.OptiFineClassTransformer"))chain=Files.readAllBytes(build.resolve("optifine.class"));
                else chain=plugin.transform("ced","net.minecraft.client.resources.AbstractResourcePack",chain);
            }
            MethodNode method=StartupPatchVerifier.find(StartupPatchVerifier.read(chain),"c","(Lnf;)Ljava/lang/String;");
            StartupPatchVerifier.check(StartupPatchVerifier.text(method).contains("java/lang/StringBuilder")
                    && !StartupPatchVerifier.text(method).contains("java/lang/String.format"),"final sorted chain fast path retained");
        }
    }
}
