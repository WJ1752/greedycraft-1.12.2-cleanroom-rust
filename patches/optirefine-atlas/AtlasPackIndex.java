package mods.Hileb.optirefine.compat;

import github.kasuminova.stellarcore.client.resource.ZipEntryIndex;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.client.FMLFileResourcePack;
import net.minecraftforge.fml.common.Loader;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AtlasPackIndex {
    private static final ThreadLocal<AtlasPackIndex> CURRENT = new ThreadLocal<>();
    private final Map<String, List<IResourcePack>> byNamespace = new HashMap<>();
    private IResourcePack[] snapshot;
    private final AtlasPackIndex previous;

    private AtlasPackIndex(AtlasPackIndex previous) { this.previous = previous; }

    public static AtlasPackIndex begin() {
        AtlasPackIndex scope = new AtlasPackIndex(CURRENT.get());
        CURRENT.set(scope);
        return scope;
    }

    public void end() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }

    public static List<IResourcePack> candidates(List<IResourcePack> packs, ResourceLocation location) {
        AtlasPackIndex scope = CURRENT.get();
        if (scope == null || !Loader.isModLoaded("stellar_core")) return packs;
        if (!scope.matches(packs)) {
            scope.snapshot = packs.toArray(new IResourcePack[0]);
            scope.byNamespace.clear();
        }
        return scope.byNamespace.computeIfAbsent(location.func_110624_b(), scope::select);
    }

    private boolean matches(List<IResourcePack> packs) {
        if (snapshot == null || snapshot.length != packs.size()) return false;
        for (int i = 0; i < snapshot.length; i++) {
            if (snapshot[i] != packs.get(i)) return false;
        }
        return true;
    }

    private List<IResourcePack> select(String namespace) {
        List<IResourcePack> selected = new ArrayList<>();
        for (IResourcePack pack : snapshot) {
            // Only an ordinary file-backed Forge pack uses the ZIP entries directly.
            // Custom packs and directories can synthesize resources during registration.
            if (pack.getClass() == FMLFileResourcePack.class) {
                Set<String> domains = ZipEntryIndex.lookupResourceDomains(
                        ((FMLFileResourcePack) pack).getResourcePackFile());
                if (domains != null && !domains.contains(namespace)) continue;
            } else if (pack.getClass().getName().equals("vazkii.quark.vanity.client.emotes.CustomEmoteIconResourcePack")
                    && !pack.func_110587_b().contains(namespace)) {
                // Quark declares one fixed domain. Probing its icon directory for
                // every other domain only fills its linear missing-name cache.
                continue;
            }
            selected.add(pack);
        }
        return selected;
    }
}
