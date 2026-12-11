package qa.flow;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

/** Real chunk streaming after the selected suite, without changing its results. */
final class GameplayMemory {
    private static final int[] dimensions = {0, -1, 0, 1, 0};
    private static final int[] durations = {400, 400, 200, 400, 400};
    private static final String[] phases = {"memoryOverworldExplore", "memoryNetherExplore",
            "memoryOverworldReturn", "memoryEndExplore", "memorySteady"};
    private static volatile int clientDimension = Integer.MIN_VALUE;
    private static volatile int clientChunks;
    private static int leg, age, wait;
    private static boolean entered;
    private static BlockPos home;
    private static double startX, startZ, altitude;

    static void clientTick(Minecraft client) {
        clientDimension = client.field_71439_g.field_71093_bK;
        clientChunks = MemoryTelemetry.loadedChunks(client);
        if (client.field_71474_y.field_151451_c != 6)
            throw new IllegalStateException("Memory workload requires render distance 6, got " + client.field_71474_y.field_151451_c);
    }

    static String phase() {return phases[Math.min(leg, phases.length - 1)];}

    static boolean update(MinecraftServer server, EntityPlayerMP player) {
        if (home == null) {
            home = player.func_180425_c();
            FlowQa.log("GAMEPLAY_MEMORY START route=0,-1,0,1,0 render_distance=6");
        }
        if (leg == dimensions.length) return true;
        int dimension = dimensions[leg];
        if (!entered) {
            if (server.func_71218_a(dimension) == null) DimensionManager.initDimension(dimension);
            WorldServer target = server.func_71218_a(dimension);
            if (target == null) throw new IllegalStateException("Missing memory workload dimension " + dimension);
            startX = dimension == -1 ? home.func_177958_n() / 8.0 : home.func_177958_n() + .5;
            startZ = dimension == -1 ? home.func_177952_p() / 8.0 : home.func_177952_p() + .5;
            altitude = dimension == 0 ? Math.max(180, home.func_177956_o()) : 100;
            if (player.field_71093_bK != dimension) {
                // Existing Forge transfer API loads the real destination;
                // portal activation remains the responsibility of portal suites.
                server.func_184103_al().transferPlayerToDimension(player, dimension,
                        (world, entity, yaw) -> entity.func_70107_b(startX, altitude, startZ));
            }
            player.field_71075_bZ.field_75100_b = true; player.func_71016_p();
            player.field_71135_a.func_147364_a(startX, altitude, startZ, -90, 15);
            FlowQa.log("GAMEPLAY_MEMORY ENTER phase=" + phase() + " dimension=" + dimension);
            entered = true; age = wait = 0;
        }
        if (clientDimension != dimension || clientChunks < 25) {
            if (++wait > 1200) throw new IllegalStateException("Client did not load dimension " + dimension + " chunks=" + clientChunks);
            return false;
        }
        if (++age <= 40) return false;
        if (leg == 0 || leg == 1 || leg == 3) {
            // Normal creative-flight speed, crossing >18 chunk boundaries in
            // each exploration leg at the unchanged six-chunk client view.
            double offset = Math.min(age - 40, durations[leg]) * .8;
            if (age % 2 == 0) player.field_71135_a.func_147364_a(startX + offset, altitude, startZ, -90, 15);
        }
        if (age >= durations[leg] + 40) {
            FlowQa.log("GAMEPLAY_MEMORY LEG_PASS phase=" + phase() + " dimension=" + dimension
                    + " client_dimension=" + clientDimension + " loaded_chunks=" + clientChunks + " ticks=" + age);
            leg++; entered = false;
            if (leg == dimensions.length) {FlowQa.log("GAMEPLAY_MEMORY PASS"); return true;}
        }
        return false;
    }
}
