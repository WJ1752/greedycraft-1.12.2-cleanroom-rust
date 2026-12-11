package greedycraft.resourcefastpath;

import java.util.Map;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

@IFMLLoadingPlugin.Name("GC112ResourceFastpath")
@IFMLLoadingPlugin.MCVersion("1.12.2")
// Run after OptiFine replaces the vanilla classes and before normal class use.
@IFMLLoadingPlugin.SortingIndex(1002)
@IFMLLoadingPlugin.TransformerExclusions("greedycraft.resourcefastpath.")
public final class ResourceFastpathPlugin implements IFMLLoadingPlugin {
    @Override public String[] getASMTransformerClass() {
        return new String[] {ResourceFastpathTransformer.class.getName()};
    }
    @Override public String getModContainerClass() { return null; }
    @Override public String getSetupClass() { return null; }
    @Override public void injectData(Map<String, Object> data) { ImageCachePolicy.configure(); }
    @Override public String getAccessTransformerClass() { return null; }
}
