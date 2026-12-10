package net.minecraftforge.fml.common;

public final class Loader {
    private static final Loader INSTANCE = new Loader();
    public static LoaderState state = LoaderState.PREINITIALIZATION;

    public static Loader instance() { return INSTANCE; }
    public LoaderState getLoaderState() { return state; }
}
