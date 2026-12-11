package greedycraft.resourcefastpath;

import java.util.Map;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

/** Keeps the installed plugin and transformers intact while adding a narrow hook. */
@IFMLLoadingPlugin.Name("GC112ResourceReloadCoalescing")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.SortingIndex(1002)
@IFMLLoadingPlugin.TransformerExclusions("greedycraft.resourcefastpath.")
public final class PreinitReloadPlugin implements IFMLLoadingPlugin {
    private final ResourceFastpathPlugin original = new ResourceFastpathPlugin();
    @Override public String[] getASMTransformerClass() {
        return new String[] {ResourceFastpathTransformer.class.getName(),
                PreinitReloadTransformer.class.getName()};
    }
    @Override public String getModContainerClass() { return original.getModContainerClass(); }
    @Override public String getSetupClass() { return original.getSetupClass(); }
    @Override public void injectData(Map<String, Object> data) { original.injectData(data); }
    @Override public String getAccessTransformerClass() { return original.getAccessTransformerClass(); }
}
