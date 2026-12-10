package net.minecraftforge.client.model;

import java.util.Map;

/** Only Minecraft-facing fixture; private final field shapes match Cleanroom. */
public final class ModelLoader {
    private final Map<Object, Object> loadingExceptions;
    private final Map<Object, Object> stateModels;
    private final Object untouched = new Object();

    public ModelLoader(Map<Object, Object> exceptions, Map<Object, Object> models) {
        loadingExceptions = exceptions;
        stateModels = models;
    }
}
