package greedycraft.abyssalcraft;

import java.util.ArrayList;
import java.util.Collection;

/** Only disk-backed sprites belong in the stitcher's file dependency collection. */
public final class FinalSweepResources {
    private FinalSweepResources() {}

    public static <T> Collection<T> fileTextures(Collection<T> textures) {
        boolean filtered = false;
        for (T texture : textures) {
            if (generated(texture)) { filtered = true; break; }
        }
        if (!filtered) return textures;
        Collection<T> files = new ArrayList<T>(textures.size());
        for (T texture : textures) if (!generated(texture)) files.add(texture);
        return files;
    }

    private static boolean generated(Object texture) {
        if (texture == null) return false;
        String name = texture.toString();
        // Minecraft supplies missingno in memory. FluidDrawers' mapper intercepts the
        // three framing markers at bake time; its distinct sentinel sprites stay intact.
        return "minecraft:missingno".equals(name) || "missingno".equals(name)
                || "minecraft:".equals(name) || "".equals(name)
                || "minecraft:textures/atlas/blocks.png".equals(name)
                || "fluiddrawers:generated/framing/front".equals(name)
                || "fluiddrawers:generated/framing/side".equals(name)
                || "fluiddrawers:generated/framing/trim".equals(name);
    }
}
