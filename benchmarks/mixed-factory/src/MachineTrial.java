package qa.flow;

import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

abstract class MachineTrial {
    final String id;
    final BlockPos base;
    boolean done;
    MachineTrial(String id, BlockPos base) { this.id = id; this.base = base; }
    abstract String step(WorldServer world, EntityPlayerMP player, int tick) throws Exception;
    String timeout() { return "FAIL no completed operation before timeout"; }

    static boolean update(List<MachineTrial> active, WorldServer world, EntityPlayerMP player, int tick,
                          int timeoutTicks, BiConsumer<String,String> record) {
        boolean complete = true;
        for (MachineTrial test : active) {
            if (test.done) continue;
            String result;
            try {
                result = test.step(world, player, tick);
                if (result == null && tick >= timeoutTicks) result = test.timeout();
            } catch (Exception | LinkageError e) {
                result = "FAIL " + e.getClass().getSimpleName() + " " + e.getMessage();
            }
            if (result == null) complete = false;
            else { test.done = true; record.accept(test.id, result); }
        }
        return complete;
    }
}
