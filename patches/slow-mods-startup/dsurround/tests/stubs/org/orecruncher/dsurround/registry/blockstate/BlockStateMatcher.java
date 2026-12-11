package org.orecruncher.dsurround.registry.blockstate;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
public class BlockStateMatcher {
    private final Block block;
    private final int variant;
    public static long allocations;
    private BlockStateMatcher(Block block, int variant) { this.block = block; this.variant = variant; allocations++; }
    public Block getBlock() { return block; }
    public static BlockStateMatcher create(IBlockState state) { return new BlockStateMatcher(state.func_177230_c(), state.variant()); }
    public static BlockStateMatcher asGeneric(IBlockState state) { return new BlockStateMatcher(state.func_177230_c(), -1); }
    @Override public int hashCode() { return System.identityHashCode(block) * 31 + variant; }
    @Override public boolean equals(Object other) {
        if (!(other instanceof BlockStateMatcher)) return false;
        BlockStateMatcher matcher = (BlockStateMatcher) other;
        return matcher.block == block && matcher.variant == variant;
    }
}
