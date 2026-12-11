package net.minecraft.client;

import net.minecraft.client.resources.IResourceManager;

/** Test-only current resource manager; no fixture is included in the artifact. */
public final class Minecraft {
    private static final Minecraft INSTANCE = new Minecraft();
    public IResourceManager resources;

    public static Minecraft func_71410_x() { return INSTANCE; }
    public IResourceManager func_110442_L() { return resources; }
}
