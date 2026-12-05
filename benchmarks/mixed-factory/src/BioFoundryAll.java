package qa.flow;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

final class BioFoundryAll {
    private static final int ASSEMBLY_TICKS = 60;
    private static List<Probe> probes;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            probes = new ArrayList<>();
            BioFoundryForestry.add(probes, origin);
            BioFoundryTinkers.add(probes, origin);
            probes.removeIf(probe -> !MachineSuite.selected("forestry-foundry/" + probe.id));
        }
        boolean complete = true;
        for (Probe probe : probes) {
            if (probe.finished) continue;
            try {
                if (tick == 0) probe.build(world);
                if (tick == ASSEMBLY_TICKS) probe.start(world);
                if (tick >= ASSEMBLY_TICKS) {
                    String evidence = probe.measure(world);
                    if (evidence != null) {
                        probe.finished = true;
                        record.accept(probe.id, "PASS tick=" + (tick - ASSEMBLY_TICKS) + " " + evidence);
                    } else if (tick >= probe.deadline + ASSEMBLY_TICKS) {
                        probe.finished = true;
                        record.accept(probe.id, "FAIL no production after " + probe.deadline + " ticks " + probe.diagnostics());
                    }
                }
            } catch (Exception | LinkageError failure) {
                probe.finished = true;
                record.accept(probe.id, "FAIL " + failure);
                failure.printStackTrace();
            }
            complete &= probe.finished;
        }
        if (complete) probes = null;
        return complete;
    }

    static void require(boolean condition, String evidence) {
        if (!condition) throw new IllegalStateException(evidence);
    }

    abstract static class Probe {
        final String id;
        final BlockPos pos;
        final int deadline;
        private boolean finished;

        Probe(String id, BlockPos pos, int deadline) {
            this.id = id;
            this.pos = pos;
            this.deadline = deadline;
        }

        abstract void build(WorldServer world);

        abstract void start(WorldServer world);

        abstract String measure(WorldServer world);

        String diagnostics() {
            return "position=" + pos;
        }
    }
}
