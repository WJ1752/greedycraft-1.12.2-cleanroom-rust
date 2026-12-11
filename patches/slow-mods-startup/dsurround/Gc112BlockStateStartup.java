package org.orecruncher.dsurround.registry.blockstate;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;

/** A startup-only negative lookup; all configured blocks use the original resolver. */
public final class Gc112BlockStateStartup {
    private Gc112BlockStateStartup() {}

    public static long populate(Stream<IBlockState> states,
            Function<IBlockState, BlockStateData> resolve, Map<BlockStateMatcher, ?> registry) {
        // Preserve the original warning/fallback path if invoked outside normal initialization.
        if (registry == null) return states.map(resolve).count();

        Set<Block> configured = Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
        for (BlockStateMatcher matcher : registry.keySet()) configured.add(matcher.getBlock());

        long count = 0;
        Iterator<IBlockState> iterator = states.iterator();
        while (iterator.hasNext()) {
            IBlockState state = iterator.next();
            if (configured.contains(state.func_177230_c())) {
                resolve.apply(state);
            } else if (BlockStateUtil.getStateDataRaw(state) == null) {
                BlockStateUtil.setStateData(state, BlockStateData.DEFAULT);
            }
            count++;
        }
        return count;
    }
}
