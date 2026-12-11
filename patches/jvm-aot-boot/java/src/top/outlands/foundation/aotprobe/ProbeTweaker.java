package top.outlands.foundation.aotprobe;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.launchwrapper.ITweaker;
import net.minecraft.launchwrapper.LaunchClassLoader;

/** Stops Foundation at a harmless target, before FML or Minecraft initialization. */
public final class ProbeTweaker implements ITweaker {
    @Override
    public void acceptOptions(List<String> arguments, File gameDir, File assetsDir, String version) {
        Path expected = Path.of(System.getProperty("gc112.aot.probe.root")).toAbsolutePath().normalize();
        if (gameDir == null || !gameDir.toPath().toAbsolutePath().normalize().equals(expected)
                || assetsDir == null || !assetsDir.toPath().toAbsolutePath().normalize().startsWith(expected)) {
            throw new IllegalArgumentException("AOT probe requires its isolated game and assets directories");
        }
    }

    @Override
    public void injectIntoClassLoader(LaunchClassLoader loader) {
        // Deliberately do not install FML, coremods, or game transformers.
    }

    @Override
    public String getLaunchTarget() {
        return "top.outlands.foundation.aotprobe.ProbeTarget";
    }

    @Override
    public String[] getLaunchArguments() {
        return new String[0];
    }
}
