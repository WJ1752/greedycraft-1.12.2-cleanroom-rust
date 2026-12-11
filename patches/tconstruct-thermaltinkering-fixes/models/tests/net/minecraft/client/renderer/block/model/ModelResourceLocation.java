package net.minecraft.client.renderer.block.model;

import net.minecraft.util.ResourceLocation;

public final class ModelResourceLocation extends ResourceLocation {
    private final String variant;

    public ModelResourceLocation(String domain, String path, String variant) {
        super(domain, path);
        this.variant = variant;
    }

    public String toString() { return super.toString() + "#" + variant; }
}
