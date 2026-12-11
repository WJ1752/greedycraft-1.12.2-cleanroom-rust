package greedycraft.resourcefastpath;

import javax.imageio.ImageIO;

/** Use ImageIO's existing in-memory stream cache for small resource images. */
public final class ImageCachePolicy {
    private ImageCachePolicy() {}

    public static void configure() {
        if (!Boolean.getBoolean("gc112.resource.diskImageCache")) ImageIO.setUseCache(false);
    }
}
