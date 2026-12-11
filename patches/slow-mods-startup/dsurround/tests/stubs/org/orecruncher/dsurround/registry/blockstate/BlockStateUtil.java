package org.orecruncher.dsurround.registry.blockstate;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.block.state.IBlockState;
public final class BlockStateUtil {
    public static final Map<IBlockState, BlockStateData> DATA = new IdentityHashMap<IBlockState, BlockStateData>();
    public static BlockStateData getStateDataRaw(IBlockState state) { return DATA.get(state); }
    public static void setStateData(IBlockState state, BlockStateData data) { DATA.put(state, data); }
}
