package greedycraft.resourcefastpath;

import java.util.Map;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

@IFMLLoadingPlugin.Name("GC112ResourceFastpath")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.SortingIndex(1002)
@IFMLLoadingPlugin.TransformerExclusions("greedycraft.resourcefastpath.")
public final class ResourceFastpathBridgePlugin implements IFMLLoadingPlugin {
    @Override public String[] getASMTransformerClass() {
        return new String[] {PreinitReloadTransformer.class.getName(),
                ResourceFastpathTransformer.class.getName(), ResourceFastpathExtraTransformer.class.getName()};
    }
    @Override public String getModContainerClass() { return null; }
    @Override public String getSetupClass() { return null; }
    @Override public void injectData(Map<String, Object> data) { ImageCachePolicy.configure(); }
    @Override public String getAccessTransformerClass() { return null; }
}
