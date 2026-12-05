package qa.flow;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import mekanism.api.Coord4D;
import mekanism.api.energy.IStrictEnergyStorage;
import mekanism.common.block.states.BlockStateBasic.BasicBlockType;
import mekanism.common.block.states.BlockStateMachine.MachineType;
import mekanism.common.security.ISecurityTile;
import net.darkhax.gamestages.GameStageHelper;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;

final class MekanismTransportCoverage {
    static final String GROUP = "mekanism-transport-coverage";
    private static List<MachineTrial> active;
    private static int stage, started;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active = new ArrayList<>();
            active.add(new PlayerTrip(origin, false));
            active.add(new PlayerTrip(origin.func_177982_a(0, 0, 12), true));
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
            stage = started = 0;
        }
        if (stage >= active.size()) return true;
        if (tick < started) return false;
        PlayerTrip trial = (PlayerTrip) active.get(stage);
        if (MachineTrial.update(Collections.singletonList(trial), world, player,
                tick - started, 400, record)) {
            trial.restore(world, player, origin.func_177982_a(-5, 0, -5));
            stage++;
            started = tick + 6;
        }
        return stage == active.size();
    }

    private static IBlockState state(ItemStack stack) {
        PackFactory.check(!stack.func_190926_b(), "missing registered teleporter block");
        return Block.func_149634_a(stack.func_77973_b()).func_176203_a(stack.func_77960_j());
    }

    // The native tile inherits optional energy interfaces removed by Forge in this pack.
    // Invoke its public configuration/query API without linking those optional interfaces.
    private static Object invoke(TileEntity tile, String name, Class<?>[] types, Object... args) {
        try {
            return tile.getClass().getMethod(name, types).invoke(tile, args);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("native teleporter " + name + " failed", e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("missing native teleporter API " + name, e);
        }
    }

    private static Set<?> teleportCache(TileEntity tile) {
        try {
            return (Set<?>) tile.getClass().getField("didTeleport").get(tile);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot observe native teleport cache", e);
        }
    }

    private static int cooldown(TileEntity tile) {
        try {
            return tile.getClass().getField("teleDelay").getInt(tile);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot observe native teleport cooldown", e);
        }
    }

    private static void move(EntityPlayerMP player, BlockPos feet) {
        player.field_71135_a.func_147364_a(feet.func_177958_n() + .5,
                feet.func_177956_o(), feet.func_177952_p() + .5, 0, 0);
        player.field_70159_w = player.field_70181_x = player.field_70179_y = 0;
        player.field_70143_R = 0;
    }

    private static boolean arrived(EntityPlayerMP player, WorldServer world, BlockPos at) {
        return player.field_71093_bK == world.field_73011_w.getDimension()
                && player.field_70170_p == world
                && Math.abs(player.field_70165_t - at.func_177958_n() - .5) < .8
                && Math.abs(player.field_70163_u - at.func_177956_o() - 1) < .8
                && Math.abs(player.field_70161_v - at.func_177952_p() - .5) < .8;
    }

    private static final class PlayerTrip extends MachineTrial {
        private final boolean crossDimension;
        private final List<BlockPos> sourceBlocks = new ArrayList<>(), targetBlocks = new ArrayList<>();
        private WorldServer targetWorld;
        private BlockPos target, outboundAt, returnedAt, lastPlayerAt;
        private TileEntity sourceTile, targetTile;
        private int phase, changedAt, sourceAccepted, targetAccepted, outboundDelay, returnDelay;
        private int outboundPreflight, returnPreflight, lastPlayerDimension;
        private double sourceBefore, targetBefore, outboundSpent, returnSpent;
        private boolean addedStage;

        PlayerTrip(BlockPos base, boolean crossDimension) {
            super(crossDimension ? "mekanism/player-cross-dimension" : "mekanism/player-same-dimension", base);
            this.crossDimension = crossDimension;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            lastPlayerAt = player.func_180425_c();
            lastPlayerDimension = player.field_71093_bK;
            if (tick == 0) {
                PackFactory.check(player.field_70170_p == world, "fixture player is not in the source world");
                if (crossDimension && !GameStageHelper.hasStage(player, "twilight_shield")) {
                    GameStageHelper.addStage(player, "twilight_shield");
                    GameStageHelper.syncPlayer(player);
                    addedStage = true;
                }
                targetWorld = crossDimension ? world.func_73046_m().func_71218_a(-1) : world;
                PackFactory.check(targetWorld != null, "destination world is unavailable");
                target = crossDimension ? new BlockPos(base.func_177958_n() + 128, 112,
                        base.func_177952_p()) : base.func_177982_a(24, 0, 0);
                sourceTile = build(world, player, base, sourceBlocks);
                targetTile = build(targetWorld, player, target, targetBlocks);
                String frequency = "gc112_player_" + base.func_177958_n() + "_" + base.func_177952_p();
                configure(sourceTile, player, frequency);
                configure(targetTile, player, frequency);
                sourceAccepted = charge(sourceTile);
                targetAccepted = charge(targetTile);
                move(player, base.func_177982_a(0, 1, 2));
                return null;
            }
            // Keep both fixture chunks loaded while the player is travelling between dimensions.
            // Their native tile updates remain on the normal server tick schedule.
            world.func_175726_f(base);
            targetWorld.func_175726_f(target);
            sourceTile = world.func_175625_s(base);
            targetTile = targetWorld.func_175625_s(target);
            PackFactory.check(sourceTile != null && targetTile != null, "native teleporter tile disappeared");
            if (phase == 0 && tick >= 10) {
                if (!connected(sourceTile, targetTile) || !connected(targetTile, sourceTile)) return null;
                sourceBefore = energy(sourceTile);
                targetBefore = energy(targetTile);
                move(player, base.func_177984_a());
                outboundPreflight = cost(sourceTile, player, targetTile);
                PackFactory.check(outboundPreflight > 0 && sourceBefore >= outboundPreflight,
                        "source energy is insufficient for native player teleport");
                phase = 1;
            } else if (phase == 1 && arrived(player, targetWorld, target)) {
                outboundAt = player.func_180425_c();
                outboundSpent = sourceBefore - energy(sourceTile);
                PackFactory.check(outboundSpent > 0, "outbound player travel consumed no source energy");
                PackFactory.check(teleportCache(targetTile).contains(player.func_110124_au()),
                        "destination did not record native player arrival");
                outboundDelay = cooldown(targetTile);
                changedAt = tick;
                phase = 2;
            } else if (phase == 2) {
                PackFactory.check(arrived(player, targetWorld, target), "player bounced out of destination portal");
                PackFactory.check(energy(targetTile) == targetBefore,
                        "destination consumed energy while player remained in its arrival cache");
                if (tick - changedAt >= 10) {
                    move(player, target.func_177982_a(0, 1, 2));
                    changedAt = tick;
                    phase = 3;
                }
            } else if (phase == 3 && tick - changedAt >= 10
                    && !teleportCache(targetTile).contains(player.func_110124_au())) {
                targetBefore = energy(targetTile);
                move(player, target.func_177984_a());
                returnPreflight = cost(targetTile, player, sourceTile);
                PackFactory.check(returnPreflight > 0 && targetBefore >= returnPreflight,
                        "return energy is insufficient for native player teleport");
                phase = 4;
            } else if (phase == 4 && arrived(player, world, base)) {
                returnedAt = player.func_180425_c();
                returnSpent = targetBefore - energy(targetTile);
                PackFactory.check(returnSpent > 0, "return player travel consumed no destination energy");
                PackFactory.check(teleportCache(sourceTile).contains(player.func_110124_au()),
                        "source did not record native player return");
                returnDelay = cooldown(sourceTile);
                changedAt = tick;
                phase = 5;
            } else if (phase == 5) {
                PackFactory.check(arrived(player, world, base), "player bounced out of return portal");
                PackFactory.check(sourceBefore - energy(sourceTile) == outboundSpent,
                        "source consumed additional energy while player remained in its return cache");
                if (tick - changedAt >= 10) return "PASS normal_tick_player_roundtrip=true source_dimension="
                        + world.field_73011_w.getDimension() + " destination_dimension="
                        + targetWorld.field_73011_w.getDimension() + " outbound_arrival=" + outboundAt
                        + " return_arrival=" + returnedAt + " source_accepted_fe=" + sourceAccepted
                        + " destination_accepted_fe=" + targetAccepted + " outbound_preflight_j=" + outboundPreflight
                        + " return_preflight_j=" + returnPreflight + " outbound_consumed_j=" + outboundSpent
                        + " return_consumed_j=" + returnSpent + " arrival_delay_ticks=" + outboundDelay
                        + " return_delay_ticks=" + returnDelay + " cache_blocked_bounce_ticks=10 cache_cleared_after_exit=true";
            }
            return null;
        }

        private static double energy(TileEntity tile) {
            return ((IStrictEnergyStorage) tile).getEnergy();
        }

        private static boolean connected(TileEntity from, TileEntity to) {
            return Boolean.TRUE.equals(invoke(from, "hasFrame", new Class<?>[0]))
                    && Coord4D.get(to).equals(invoke(from, "getClosest", new Class<?>[0]));
        }

        private static int cost(TileEntity from, EntityPlayerMP player, TileEntity to) {
            return ((Number) invoke(from, "calculateEnergyCost",
                    new Class<?>[]{net.minecraft.entity.Entity.class, Coord4D.class}, player, Coord4D.get(to))).intValue();
        }

        private static void configure(TileEntity tile, EntityPlayerMP player, String frequency) {
            PackFactory.check(tile instanceof ISecurityTile && tile instanceof IStrictEnergyStorage,
                    "registered teleporter does not expose native security/energy interfaces");
            ((ISecurityTile) tile).getSecurity().setOwnerUUID(player.func_110124_au());
            invoke(tile, "setFrequency", new Class<?>[]{String.class, boolean.class}, frequency, true);
            PackFactory.check(Boolean.TRUE.equals(invoke(tile, "hasFrame", new Class<?>[0])),
                    "native teleporter rejected its frame");
        }

        private static int charge(TileEntity tile) {
            PackFactory.check(energy(tile) == 0, "new teleporter did not start empty");
            for (EnumFacing side : EnumFacing.values()) {
                IEnergyStorage handler = tile.getCapability(CapabilityEnergy.ENERGY, side);
                if (handler == null || !handler.canReceive()) continue;
                int accepted = handler.receiveEnergy(Integer.MAX_VALUE, false);
                PackFactory.check(accepted > 0 && energy(tile) > 0, "native teleporter rejected input energy");
                return accepted;
            }
            throw new IllegalStateException("native teleporter exposes no receiving FE capability");
        }

        private static TileEntity build(WorldServer world, EntityPlayerMP player, BlockPos at,
                                        List<BlockPos> changed) {
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
                put(world, at.func_177982_a(x, 0, z), Blocks.field_150348_b.func_176223_P(), changed);
                for (int y = 1; y <= 4; y++) {
                    put(world, at.func_177982_a(x, y, z), Blocks.field_150350_a.func_176223_P(), changed);
                }
            }
            IBlockState frame = state(BasicBlockType.TELEPORTER_FRAME.getStack(1));
            for (int y = 0; y < 4; y++) for (int x = -1; x <= 1; x++) {
                if (y == 0 || y == 3 || x != 0) put(world, at.func_177982_a(x, y, 0), frame, changed);
            }
            ItemStack stack = MachineType.TELEPORTER.getStack();
            IBlockState teleporter = state(stack);
            put(world, at, teleporter, changed);
            teleporter.func_177230_c().func_180633_a(world, at, teleporter, player, stack);
            TileEntity tile = world.func_175625_s(at);
            PackFactory.check(tile != null, "teleporter placement produced no native tile");
            return tile;
        }

        private static void put(WorldServer world, BlockPos at, IBlockState state, List<BlockPos> changed) {
            world.func_180501_a(at, state, 3);
            if (!changed.contains(at)) changed.add(at);
        }

        void restore(WorldServer world, EntityPlayerMP player, BlockPos safe) {
            world.func_175656_a(safe, Blocks.field_150348_b.func_176223_P());
            world.func_175698_g(safe.func_177984_a());
            world.func_175698_g(safe.func_177981_b(2));
            if (player.field_70170_p != world) {
                // Recovery follows the recorded result and cannot satisfy either tested arrival.
                world.func_73046_m().func_184103_al().transferPlayerToDimension(player,
                        world.field_73011_w.getDimension(), (destination, entity, yaw) -> entity.func_70107_b(
                                safe.func_177958_n() + .5, safe.func_177956_o() + 1, safe.func_177952_p() + .5));
            }
            move(player, safe.func_177984_a());
            for (BlockPos at : sourceBlocks) world.func_175698_g(at);
            if (targetWorld != null) for (BlockPos at : targetBlocks) targetWorld.func_175698_g(at);
            if (addedStage) {
                GameStageHelper.removeStage(player, "twilight_shield");
                GameStageHelper.syncPlayer(player);
            }
        }

        @Override String timeout() {
            return "FAIL native player roundtrip phase=" + phase + " cross_dimension=" + crossDimension
                    + " player_dimension=" + lastPlayerDimension + " player_at=" + lastPlayerAt
                    + " source_accepted_fe=" + sourceAccepted + " destination_accepted_fe=" + targetAccepted
                    + " outbound_consumed_j=" + outboundSpent + " return_consumed_j=" + returnSpent;
        }
    }
}
