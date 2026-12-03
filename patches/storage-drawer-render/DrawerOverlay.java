package greedycraft.drawers;

import com.jaquadro.minecraft.storagedrawers.api.storage.IDrawer;
import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawers;

/** Called after the renderer validates the block, before it changes any GL state. */
public final class DrawerOverlay {
    public static boolean hasContent(TileEntityDrawers tile) {
        if (tile.isSealed() || tile.upgrades().getStatusType() != null) return true;
        if (tile.getDrawerAttributes().isConcealed()) return false;
        int slots = tile.getDrawerCount();
        for (int slot = 0; slot < slots; slot++) {
            IDrawer drawer = tile.getDrawer(slot);
            // Leave disabled and addon-specific slots to the renderer's normal icon
            // and quantity passes. Locked, zero-count prototypes also keep their icon.
            if (drawer == null || !drawer.isEnabled() || !drawer.isEmpty()) return true;
        }
        return false;
    }
}
