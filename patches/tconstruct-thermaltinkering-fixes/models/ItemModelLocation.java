package slimeknights.tconstruct.library.client.model;

import net.minecraft.util.ResourceLocation;

/** Resolve the inventory locations accepted by the custom item model loaders. */
public final class ItemModelLocation {
    private ItemModelLocation() {
    }

    public static ResourceLocation normalize(ResourceLocation location) {
        String path = location.func_110623_a();
        if (path.startsWith("models/")) {
            return location;
        }
        String prefix = path.startsWith("item/") ? "models/" : "models/item/";
        return new ResourceLocation(location.func_110624_b(), prefix + path);
    }
}
