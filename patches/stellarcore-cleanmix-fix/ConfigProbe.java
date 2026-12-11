import java.io.File;
import java.lang.reflect.Field;

import github.kasuminova.stellarcore.common.config.StellarCoreConfig;
import github.kasuminova.stellarcore.common.config.category.Performance;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.common.config.Config;
import net.minecraftforge.fml.relauncher.FMLInjectionData;

/** Runs the installed ConfigAnytime/Forge binding without starting Minecraft. */
public final class ConfigProbe {
    public static void main(String[] args) throws Exception {
        Launch.minecraftHome = new File(args[0]);
        Field home = FMLInjectionData.class.getDeclaredField("minecraftHome");
        home.setAccessible(true);
        home.set(null, Launch.minecraftHome);
        Field field = Performance.Forge.class.getField("asmModParser");
        System.out.println("ASM option name: " + field.getAnnotation(Config.Name.class).value());
        System.out.println("Constructor default: " + new Performance.Forge().asmModParser);
        System.out.println("Bound ASM option: " + StellarCoreConfig.PERFORMANCE.forge.asmModParser);
        if (StellarCoreConfig.PERFORMANCE.forge.asmModParser != Boolean.parseBoolean(args[1])) {
            throw new AssertionError("Installed ConfigAnytime did not honor the fixture");
        }
    }
}
