package mods.Hileb.optirefine.mixin.defaults.minecraft.client.renderer.texture;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import mods.Hileb.optirefine.compat.AtlasPackIndex;
import net.minecraft.client.renderer.texture.ITextureMapPopulator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResourceManager;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(TextureMap.class)
public abstract class MixinAtlasPackScope {
    @WrapMethod(method = "func_174943_a", remap = false)
    private void gc112$loadSprites(IResourceManager resources, ITextureMapPopulator sprites, Operation<Void> original) {
        AtlasPackIndex scope = AtlasPackIndex.begin();
        try {
            original.call(resources, sprites);
        } finally {
            scope.end();
        }
    }
}
