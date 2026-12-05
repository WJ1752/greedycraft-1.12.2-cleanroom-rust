package qa.flow;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

final class MachineSuite {
    interface Scenario {
        boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                    BiConsumer<String,String> record) throws Exception;
    }

    private static final String selection = System.getenv("GC112_MACHINE_CASES");
    private static final Set<String> requested = selection == null || selection.trim().isEmpty()
            ? Collections.emptySet() : new LinkedHashSet<>(Arrays.asList(selection.trim().split("[,\\s]+")));

    static boolean selected(String id) {
        return requested.isEmpty() || requested.contains(id);
    }

    private final Map<String,String> results = new LinkedHashMap<>();
    private final Scenario[] scenarios;
    private final String[] names;
    private int group, tick;

    MachineSuite(String selected, Map<String,Scenario> catalog) {
        Map<String,Scenario> cases = new LinkedHashMap<>();
        for (String name : catalog.keySet()) {
            boolean wanted = requested.isEmpty() || requested.stream().anyMatch(id -> id.startsWith(name+"/"));
            if (wanted && ("all".equals(selected) || name.equals(selected))) cases.put(name, catalog.get(name));
        }
        if (cases.isEmpty()) throw new IllegalArgumentException("Unknown machine suite " + selected);
        scenarios = cases.values().toArray(new Scenario[0]);
        names = cases.keySet().toArray(new String[0]);
    }

    boolean update(WorldServer world, EntityPlayerMP player) {
        BlockPos origin = new BlockPos(64 + group * 160, 190, 352 + Integer.getInteger("gc112.test.zOffset", 0));
        if (tick == 0) {
            FlowQa.log("SUITE " + names[group] + " origin=" + origin);
            player.field_71075_bZ.field_75100_b = true;
            player.func_71016_p();
            player.field_71135_a.func_147364_a(origin.func_177958_n()+0.5, 212, origin.func_177952_p()+0.5, 0, 20);
        }
        boolean done = false;
        // Allow loaded chunks to finish their first server ticks before placing fixtures.
        if (tick >= 40) {
            try {
                done = scenarios[group].run(world, player, origin, tick-40, this::record);
            } catch (Exception | LinkageError e) {
                record("group/" + names[group], "FAIL " + e);
                e.printStackTrace();
                done = true;
            }
        }
        tick++;
        if (!done) return false;
        group++;
        tick = 0;
        if (group < scenarios.length) return false;
        for (String id : requested) {
            if (!results.containsKey(id)) FlowQa.log("MACHINE " + id + " FAIL requested case produced no result");
        }
        return true;
    }

    private void record(String id, String result) {
        String key = names[group] + "/" + id;
        if (!selected(key) && !id.startsWith("group/")) return;
        if (results.putIfAbsent(key, result) != null) throw new IllegalStateException("Duplicate result " + key);
        FlowQa.log("MACHINE " + key + " " + result.replace('\n',' ').replace('\r',' '));
    }
}
