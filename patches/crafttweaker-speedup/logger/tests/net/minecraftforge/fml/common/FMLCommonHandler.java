package net.minecraftforge.fml.common;

import net.minecraftforge.fml.relauncher.Side;

public final class FMLCommonHandler {
    private static final FMLCommonHandler INSTANCE = new FMLCommonHandler();
    public static Side side = Side.CLIENT;

    public static FMLCommonHandler instance() { return INSTANCE; }
    public Side getEffectiveSide() { return side; }
}
