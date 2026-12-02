package github.kasuminova.stellarcore;

import com.google.common.cache.CacheBuilder;
import java.util.concurrent.ConcurrentMap;
import net.minecraftforge.fml.common.Loader;
import pl.asie.foamfix.shared.FoamFixShared;
import top.outlands.foundation.boot.ActualClassLoader;

/** Runs after mod initialization, using the pack's existing FoamFix cache policy. */
public final class FoundationFileCache {
    private FoundationFileCache() {}

    public static void finish(ClassLoader loader) {
        ConcurrentMap<String, byte[]> fileCache = null;
        if (Loader.isModLoaded("foamfix") && FoamFixShared.config.lwWeakenResourceCache) {
            fileCache = CacheBuilder.newBuilder().weakValues().<String, byte[]>build().asMap();
        }
        ActualClassLoader.gc112$finishFileClassBytes(loader, fileCache);
    }
}
