import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import org.orecruncher.dsurround.registry.blockstate.*;

public final class StartupTest {
    public static Stream<IBlockState> states(List<IBlockState> states) {
        // The game's flatMap source is not SIZED; count must visit every state.
        return states.stream().flatMap(state -> Stream.of(state));
    }
    static final class State implements IBlockState {
        final Block block;
        final int variant;
        State(Block block, int variant) { this.block = block; this.variant = variant; }
        public Block func_177230_c() { return block; }
        public int variant() { return variant; }
    }
    static void require(boolean value, String text) { if (!value) throw new AssertionError(text); }
    static Object invoke(Class<?> type, Map<BlockStateMatcher, BlockStateData> registry, List<IBlockState> states) throws Exception {
        Object object = type.getConstructor(Map.class, List.class).newInstance(registry, states);
        Method post = type.getDeclaredMethod("postInit");
        post.setAccessible(true);
        post.invoke(object);
        Field count = type.getDeclaredField("blockStates");
        count.setAccessible(true);
        require(count.getInt(object) == states.size(), "state count differs");
        return object;
    }
    public static void main(String[] args) throws Exception {
        Path root = Paths.get("tests");
        try (URLClassLoader before = new URLClassLoader(new URL[] {root.resolve("runtime-before").toUri().toURL()}, StartupTest.class.getClassLoader());
             URLClassLoader after = new URLClassLoader(new URL[] {root.resolve("runtime-after").toUri().toURL()}, StartupTest.class.getClassLoader())) {
            String name = "org.orecruncher.dsurround.registry.blockstate.BlockStateRegistry";
            Class<?> oldType = before.loadClass(name), newType = after.loadClass(name);
            List<IBlockState> states = new ArrayList<IBlockState>();
            Map<BlockStateMatcher, BlockStateData> registry = new HashMap<BlockStateMatcher, BlockStateData>();
            for (int block = 0; block < 3000; block++) {
                Block instance = new Block();
                for (int variant = 0; variant < 16; variant++) states.add(new State(instance, variant));
                if (block % 10 == 0) {
                    registry.put(BlockStateMatcher.create(states.get(states.size() - 1)), new BlockStateData());
                    registry.put(BlockStateMatcher.asGeneric(states.get(states.size() - 1)), new BlockStateData());
                }
            }
            int comparisons = 0;
            for (Map<BlockStateMatcher, BlockStateData> current : Arrays.asList(registry, Collections.<BlockStateMatcher, BlockStateData>emptyMap(), null)) {
                for (boolean prepopulated : new boolean[] {false, true}) {
                    BlockStateUtil.DATA.clear();
                    if (prepopulated) for (int i = 0; i < states.size(); i += 3) BlockStateUtil.DATA.put(states.get(i), new BlockStateData());
                    Map<IBlockState, BlockStateData> initial = new IdentityHashMap<IBlockState, BlockStateData>(BlockStateUtil.DATA);
                    invoke(oldType, current, states);
                    Map<IBlockState, BlockStateData> expected = new IdentityHashMap<IBlockState, BlockStateData>(BlockStateUtil.DATA);
                    BlockStateUtil.DATA.clear(); BlockStateUtil.DATA.putAll(initial);
                    invoke(newType, current, states);
                    for (IBlockState state : states) { require(expected.get(state) == BlockStateUtil.DATA.get(state), "data identity changed"); comparisons++; }
                }
            }
            invoke(newType, registry, Collections.<IBlockState>emptyList());
            // Direct helper coverage: configured states must retain resolver exceptions.
            RuntimeException failure = new IllegalStateException("fixture");
            try {
                Gc112BlockStateStartup.populate(Stream.of(states.get(0)), state -> { throw failure; }, registry);
                throw new AssertionError("resolver exception swallowed");
            } catch (RuntimeException actual) { require(actual == failure, "exception identity changed"); }
            long[] nanos = new long[2], allocations = new long[2];
            for (int sample = 0; sample < 4; sample++) for (int version = 0; version < 2; version++) {
                BlockStateUtil.DATA.clear(); BlockStateMatcher.allocations = 0;
                long start = System.nanoTime();
                invoke(version == 0 ? oldType : newType, registry, states);
                long elapsed = System.nanoTime() - start;
                if (sample > 0) { nanos[version] += elapsed; allocations[version] += BlockStateMatcher.allocations; }
            }
            require(allocations[1] < allocations[0], "negative lookup failed to avoid matcher allocations");
            System.out.println("PASS actual postInit/get parity: " + comparisons + " state identities; configured/generic/default/prepopulated/null registry/empty/exception");
            System.out.printf(Locale.ROOT, "BENCH fixture states=%d original_ms=%.6f patched_ms=%.6f speedup=%.6fx matcher_allocations=%d->%d%n",
                    states.size(), nanos[0] / 3e6, nanos[1] / 3e6, (double)nanos[0] / nanos[1], allocations[0] / 3, allocations[1] / 3);
        }
    }
}
