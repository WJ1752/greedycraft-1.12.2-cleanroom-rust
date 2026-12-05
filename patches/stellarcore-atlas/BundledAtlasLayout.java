package github.kasuminova.stellarcore.client.texture;

import github.kasuminova.stellarcore.mixin.minecraft.stitcher.AccessorStitcher;
import github.kasuminova.stellarcore.mixin.util.AccessorStitcherHolder;
import net.minecraft.client.renderer.texture.Stitcher;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

public final class BundledAtlasLayout {
    private BundledAtlasLayout() {}

    public static StitcherCacheFile load(String name, Stitcher stitcher, Set<Stitcher.Holder> holders,
                                         int maxWidth, int maxHeight) {
        if (!"vanilla".equals(name) || ((AccessorStitcher) stitcher).getMipmapLevelStitcher() != 0) return null;
        try (InputStream resource = BundledAtlasLayout.class.getResourceAsStream("gc112-default-atlas.dat")) {
            if (resource == null) return null;
            try (DataInputStream input = new DataInputStream(new GZIPInputStream(resource))) {
                if (input.readInt() != StitcherCacheFile.MAGIC) return null;
                StitcherCacheFile layout = StitcherCacheFile.readFrom(input);
                if (input.read() != -1 || !matches(layout, holders, maxWidth, maxHeight)) return null;
                return layout;
            }
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean matches(StitcherCacheFile layout, Set<Stitcher.Holder> holders,
                                   int maxWidth, int maxHeight) {
        int width = layout.width();
        int height = layout.height();
        if (width <= 0 || height <= 0 || width > maxWidth || height > maxHeight
                || layout.holders().size() != holders.size()) return false;

        Map<String, StitcherCacheFile.HolderEntry> expected = new HashMap<>();
        for (StitcherCacheFile.HolderEntry entry : layout.holders()) {
            if (expected.put(entry.sprite(), entry) != null) return false;
        }
        // Only the positions come from disk. Every sprite is loaded from the active packs.
        for (Stitcher.Holder holder : holders) {
            StitcherCacheFile.HolderEntry entry = expected.remove(holder.func_98150_a().func_94215_i());
            AccessorStitcherHolder actual = (AccessorStitcherHolder) holder;
            if (entry == null || entry.width() != actual.realWidth() || entry.height() != actual.realHeight()
                    || Float.compare(entry.scale(), actual.scaleFactor()) != 0
                    || entry.rotated() != holder.func_94195_e()) return false;
        }
        return expected.isEmpty();
    }
}
