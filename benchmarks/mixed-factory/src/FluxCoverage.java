package qa.flow;

import cofh.thermalexpansion.block.storage.TileCell;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import sonar.fluxnetworks.api.network.FluxLogicType;
import sonar.fluxnetworks.api.network.IFluxNetwork;
import sonar.fluxnetworks.api.network.SecurityType;
import sonar.fluxnetworks.api.utils.EnergyType;
import sonar.fluxnetworks.common.connection.FluxNetworkCache;
import sonar.fluxnetworks.common.core.FluxUtils;
import sonar.fluxnetworks.common.registry.RegistryBlocks;
import sonar.fluxnetworks.common.tileentity.TileFluxCore;
import sonar.fluxnetworks.common.tileentity.TileFluxStorage;

final class FluxCoverage {
    static final String GROUP = "flux-coverage";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new StorageRoundtrip(origin, 1, RegistryBlocks.FLUX_STORAGE_1));
            active.add(new StorageRoundtrip(origin.func_177982_a(0, 0, 12), 2, RegistryBlocks.FLUX_STORAGE_2));
            active.add(new StorageRoundtrip(origin.func_177982_a(0, 0, 24), 3, RegistryBlocks.FLUX_STORAGE_3));
            active.add(new PointPriority(origin.func_177982_a(0, 0, 40)));
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        return MachineTrial.update(active, world, player, tick, 600, record);
    }

    private static TileFluxCore place(WorldServer world, EntityPlayerMP player, BlockPos at, Block block) {
        PackFactory.check(block != null && block.getRegistryName() != null
                && ForgeRegistries.BLOCKS.getValue(block.getRegistryName()) == block,
                "Flux fixture block must be present in the native registry");
        IBlockState state = block.func_176223_P();
        world.func_180501_a(at, state, 3);
        block.func_180633_a(world, at, state, player, new ItemStack(block));
        TileEntity tile = world.func_175625_s(at);
        PackFactory.check(tile instanceof TileFluxCore, "Registered Flux block did not create a native TileFluxCore");
        return (TileFluxCore) tile;
    }

    private static void join(TileFluxCore tile, IFluxNetwork network) {
        // This is the native persisted-network selection and connection queue, not just Tile.connect().
        tile.networkID = network.getNetworkID();
        PackFactory.check(FluxUtils.addConnection(tile), "Native Flux connection queue rejected the selected network");
    }

    private static boolean member(IFluxNetwork network, FluxLogicType type, TileFluxCore tile) {
        return tile.getNetwork() == network && network.getConnections(type).contains(tile);
    }

    private static void removeBlock(WorldServer world, TileFluxCore tile) {
        PackFactory.check(tile.getTransferBuffer() == 0, "Cannot remove a Flux endpoint with FE in flight");
        // The block's native invalidate queues removal and resets the transfer handler.
        // Queue removal alone deliberately leaves the removed tile's network pointer unchanged.
        PackFactory.check(world.func_175698_g(tile.func_174877_v())
                && world.func_175625_s(tile.func_174877_v()) == null,
                "Flux endpoint block was not physically removed");
    }

    private static boolean detached(WorldServer world, IFluxNetwork network,
                                    FluxLogicType type, TileFluxCore tile) {
        return world.func_175625_s(tile.func_174877_v()) != tile
                && !network.getConnections(type).contains(tile);
    }

    private static void removeNetwork(IFluxNetwork network, TileFluxCore... tiles) {
        if (network == null) return;
        for (TileFluxCore tile : tiles) FluxUtils.removeConnection(tile, false);
        network.onRemoved();
        for (TileFluxCore tile : tiles) tile.disconnect(network);
        FluxNetworkCache.instance.networks.remove(network.getNetworkID(), network);
    }

    private static final class PointPriority extends MachineTrial {
        private static final int BATCH_FE = 4096;
        private static final int STABLE_TICKS = 20;
        private TileCell source, highSink, lowSink;
        private IEnergyStorage sourceInput;
        private TileFluxCore plug, highPoint, lowPoint;
        private IFluxNetwork network;
        private int stage, injected, stable, changedAt, restartedAt, balanceChecks;
        private int firstHighTick = -1, firstLowTick = -1;
        private boolean lowerPriorityDemandObserved;

        PointPriority(BlockPos at) { super("fluxnetworks/point-priority-stop-resume", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            String result;
            try {
                result = advance(world, player, tick);
            } catch (RuntimeException | LinkageError failure) {
                cleanup();
                throw failure;
            }
            if (result != null) cleanup();
            return result;
        }

        private String advance(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                source = TechnicalCoverage.emptyCell(world, player, base.func_177972_a(EnumFacing.WEST), EnumFacing.WEST);
                source.setSide(EnumFacing.EAST.ordinal(), 2);
                sourceInput = source.getCapability(CapabilityEnergy.ENERGY, EnumFacing.WEST);
                PackFactory.check(sourceInput != null && sourceInput.canReceive(), "Priority source has no native FE input");
                BlockPos highAt = base.func_177982_a(8, 0, 0);
                BlockPos lowAt = base.func_177982_a(16, 0, 0);
                highSink = TechnicalCoverage.emptyCell(world, player, highAt.func_177972_a(EnumFacing.EAST), EnumFacing.WEST);
                lowSink = TechnicalCoverage.emptyCell(world, player, lowAt.func_177972_a(EnumFacing.EAST), EnumFacing.WEST);
                plug = place(world, player, base, RegistryBlocks.FLUX_PLUG);
                highPoint = place(world, player, highAt, RegistryBlocks.FLUX_POINT);
                lowPoint = place(world, player, lowAt, RegistryBlocks.FLUX_POINT);
                highPoint.priority = 10;
                lowPoint.priority = -10;
            }
            checkBalance(tick);
            int high = highSink.getEnergyStored(EnumFacing.WEST);
            int low = lowSink.getEnergyStored(EnumFacing.WEST);
            if (high > 0 && firstHighTick < 0) firstHighTick = tick;
            if (low > 0 && firstLowTick < 0) firstLowTick = tick;
            if (tick == 20) {
                network = FluxNetworkCache.instance.createdNetwork(player, "QA Flux point priorities",
                        0x77aa33, SecurityType.PUBLIC, EnergyType.RF, "");
                PackFactory.check(network != null && !network.isInvalid(), "Priority Flux network creation failed");
                join(plug, network);
                join(highPoint, network);
                join(lowPoint, network);
            }
            if (tick < 40) return null;
            if (stage == 0) {
                PackFactory.check(member(network, FluxLogicType.PLUG, plug)
                        && member(network, FluxLogicType.POINT, highPoint)
                        && member(network, FluxLogicType.POINT, lowPoint),
                        "Priority endpoints are missing from actual network member lists");
                PackFactory.check(highPoint.getLogicPriority() > lowPoint.getLogicPriority(),
                        "Native logic priorities do not preserve the configured ordering");
                lowerPriorityDemandObserved |= lowPoint.getTransferHandler().getRequest() > 0;
                PackFactory.check(low == 0 && lowPoint.getTransferBuffer() == 0,
                        "Lower-priority point received FE while the higher-priority sink remained eligible");
                feed(tick, BATCH_FE);
                boolean firstDrained = injected == BATCH_FE && high == BATCH_FE
                        && source.getEnergyStored(EnumFacing.WEST) == 0 && buffers() == 0;
                stable = firstDrained ? stable + 1 : 0;
                if (stable < STABLE_TICKS) return null;
                PackFactory.check(lowerPriorityDemandObserved && firstHighTick >= 0,
                        "Priority test did not observe a requesting lower-priority point and actual high-priority delivery");
                removeBlock(world, plug);
                removeBlock(world, highPoint);
                stage = 1;
                changedAt = tick;
                stable = 0;
                return null;
            }
            if (stage == 1) {
                PackFactory.check(high == BATCH_FE && low == 0 && buffers() == 0,
                        "Output balances changed while native input removal settled");
                if (tick - changedAt < STABLE_TICKS) return null;
                PackFactory.check(detached(world, network, FluxLogicType.PLUG, plug)
                        && detached(world, network, FluxLogicType.POINT, highPoint),
                        "Native removal did not detach the source plug and high-priority point");
                stage = 2;
                changedAt = tick;
            }
            if (stage == 2) {
                PackFactory.check(detached(world, network, FluxLogicType.PLUG, plug)
                        && detached(world, network, FluxLogicType.POINT, highPoint)
                        && member(network, FluxLogicType.POINT, lowPoint),
                        "Stopped topology changed before the native reconnect");
                PackFactory.check(high == BATCH_FE && low == 0 && buffers() == 0,
                        "Disconnected plug supplied FE during the stop interval");
                feed(tick, BATCH_FE * 2);
                boolean held = injected == BATCH_FE * 2 && source.getEnergyStored(EnumFacing.WEST) == BATCH_FE;
                stable = held ? stable + 1 : 0;
                if (stable < STABLE_TICKS) return null;
                plug = place(world, player, base, RegistryBlocks.FLUX_PLUG);
                PackFactory.check(plug.getTransferBuffer() == 0, "Replacement Flux plug was not empty");
                join(plug, network);
                stage = 3;
                restartedAt = tick;
                stable = 0;
                return null;
            }
            PackFactory.check(high == BATCH_FE && detached(world, network, FluxLogicType.POINT, highPoint),
                    "Disconnected high-priority output changed during low-priority recovery");
            if (tick - restartedAt < 2) return null;
            PackFactory.check(member(network, FluxLogicType.PLUG, plug)
                    && member(network, FluxLogicType.POINT, lowPoint),
                    "Native source reconnect did not restore the remaining output route");
            boolean complete = low == BATCH_FE && source.getEnergyStored(EnumFacing.WEST) == 0 && buffers() == 0;
            stable = complete ? stable + 1 : 0;
            if (stable < STABLE_TICKS) return null;
            PackFactory.check(firstLowTick > firstHighTick && firstLowTick > restartedAt,
                    "Actual delivery timestamps did not preserve high-first and post-reconnect low delivery");
            return "PASS native point priorities=10,-10; both points requested/connected; first " + BATCH_FE
                    + "FE reached only priority=10; native source/high-point removal held second batch in Thermal source for "
                    + STABLE_TICKS + " ticks; reconnect delivered remaining " + BATCH_FE + "FE to priority=-10"
                    + " first_high_tick=" + firstHighTick + " first_low_tick=" + firstLowTick
                    + " restart_tick=" + restartedAt + " final_source=0 final_buffers=0 high_sink=" + high
                    + " low_sink=" + low + " conserved_samples=" + balanceChecks;
        }

        private void feed(int tick, int target) {
            if (injected >= target) return;
            int accepted = sourceInput.receiveEnergy(target - injected, false);
            PackFactory.check(accepted >= 0 && accepted <= target - injected, "Priority source accepted an invalid FE amount");
            injected += accepted;
            checkBalance(tick);
        }

        private long buffers() {
            return plug.getTransferBuffer() + highPoint.getTransferBuffer() + lowPoint.getTransferBuffer();
        }

        private void checkBalance(int tick) {
            long sourceFE = source.getEnergyStored(EnumFacing.WEST);
            long highFE = highSink.getEnergyStored(EnumFacing.WEST);
            long lowFE = lowSink.getEnergyStored(EnumFacing.WEST);
            long plugFE = plug.getTransferBuffer(), highBuffer = highPoint.getTransferBuffer(), lowBuffer = lowPoint.getTransferBuffer();
            PackFactory.check(sourceFE >= 0 && highFE >= 0 && lowFE >= 0 && plugFE >= 0 && highBuffer >= 0 && lowBuffer >= 0,
                    "Negative native Flux priority balance at tick=" + tick);
            PackFactory.check(sourceFE + highFE + lowFE + plugFE + highBuffer + lowBuffer == injected,
                    "Flux priority conservation tick=" + tick + " injected=" + injected + " source=" + sourceFE
                    + " high_sink=" + highFE + " low_sink=" + lowFE + " plug_buffer=" + plugFE
                    + " high_buffer=" + highBuffer + " low_buffer=" + lowBuffer);
            balanceChecks++;
        }

        private void cleanup() {
            removeNetwork(network, plug, highPoint, lowPoint);
            network = null;
        }

        @Override String timeout() {
            String result = "FAIL native Flux priority stop/resume timed out at stage=" + stage
                    + " injected=" + injected + " conserved_samples=" + balanceChecks;
            cleanup();
            return result;
        }
    }

    private static final class StorageRoundtrip extends MachineTrial {
        private static final int INPUT_FE = 4096;
        private static final int STABLE_TICKS = 20;
        private final int tier;
        private final Block storageBlock;
        private final BlockPos storageAt, pointAt, sourceAt, sinkAt;
        private TileCell source, sink;
        private IEnergyStorage sourceInput;
        private TileFluxCore plug, point;
        private TileFluxStorage storage;
        private IFluxNetwork network;
        private int stage, injected, stable, changedAt, balanceChecks, chargedAt, releasedAt;
        private long capacity;

        StorageRoundtrip(BlockPos at, int tier, Block storageBlock) {
            super("fluxnetworks/storage-tier-" + tier + "-roundtrip", at);
            this.tier = tier;
            this.storageBlock = storageBlock;
            sourceAt = at.func_177972_a(EnumFacing.WEST);
            storageAt = at.func_177982_a(4, 0, 0);
            pointAt = at.func_177982_a(12, 0, 0);
            sinkAt = pointAt.func_177972_a(EnumFacing.EAST);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            String result;
            try {
                result = advance(world, player, tick);
            } catch (RuntimeException | LinkageError failure) {
                cleanup();
                throw failure;
            }
            if (result != null) cleanup();
            return result;
        }

        private String advance(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                source = TechnicalCoverage.emptyCell(world, player, sourceAt, EnumFacing.WEST);
                source.setSide(EnumFacing.EAST.ordinal(), 2);
                sink = TechnicalCoverage.emptyCell(world, player, sinkAt, EnumFacing.WEST);
                sourceInput = source.getCapability(CapabilityEnergy.ENERGY, EnumFacing.WEST);
                PackFactory.check(sourceInput != null && sourceInput.canReceive(), "Thermal source has no native FE input");
                plug = place(world, player, base, RegistryBlocks.FLUX_PLUG);
                point = place(world, player, pointAt, RegistryBlocks.FLUX_POINT);
                TileFluxCore storageTile = place(world, player, storageAt, storageBlock);
                PackFactory.check(storageTile instanceof TileFluxStorage, "Flux storage tier created an unexpected tile");
                storage = (TileFluxStorage) storageTile;
                capacity = storage.getCapacity();
                PackFactory.check(capacity >= INPUT_FE, "Flux storage capacity is smaller than the test input");
            }
            checkBalance(tick);
            if (tick == 20) {
                network = FluxNetworkCache.instance.createdNetwork(player, "QA Flux storage " + tier,
                        0x55aa44 + tier, SecurityType.PUBLIC, EnergyType.RF, "");
                PackFactory.check(network != null && !network.isInvalid(), "Native Flux network creation failed");
                join(plug, network);
                join(storage, network);
            }
            if (tick < 40) return null;
            if (stage == 0) {
                PackFactory.check(member(network, FluxLogicType.PLUG, plug)
                        && member(network, FluxLogicType.STORAGE, storage),
                        "Plug or storage is missing from the actual Flux network member list");
                PackFactory.check(point.getNetwork() != network
                        && !network.getConnections(FluxLogicType.POINT).contains(point),
                        "Output point joined before the storage charging test finished");
                PackFactory.check(sink.getEnergyStored(EnumFacing.WEST) == 0 && point.getTransferBuffer() == 0,
                        "Disconnected output received FE during storage charging");
                if (injected < INPUT_FE) {
                    int accepted = sourceInput.receiveEnergy(INPUT_FE - injected, false);
                    PackFactory.check(accepted >= 0 && accepted <= INPUT_FE - injected,
                            "Thermal FE input returned an invalid accepted amount");
                    injected += accepted;
                    checkBalance(tick);
                }
                boolean charged = injected == INPUT_FE && source.getEnergyStored(EnumFacing.WEST) == 0
                        && plug.getTransferBuffer() == 0 && storage.getStoredPower() == INPUT_FE;
                stable = charged ? stable + 1 : 0;
                if (stable < STABLE_TICKS) return null;
                chargedAt = tick;
                removeBlock(world, plug);
                stage = 1;
                stable = 0;
                changedAt = tick;
                return null;
            }
            if (stage == 1) {
                PackFactory.check(storage.getStoredPower() == INPUT_FE
                        && source.getEnergyStored(EnumFacing.WEST) == 0
                        && sink.getEnergyStored(EnumFacing.WEST) == 0,
                        "Stored FE changed while the input was removed and output remained disconnected");
                if (tick - changedAt < STABLE_TICKS) return null;
                PackFactory.check(detached(world, network, FluxLogicType.PLUG, plug),
                        "Native Flux removal did not detach the input plug");
                join(point, network);
                stage = 2;
                changedAt = tick;
                return null;
            }
            PackFactory.check(detached(world, network, FluxLogicType.PLUG, plug),
                    "Input plug rejoined during storage discharge");
            if (tick - changedAt < 2) return null;
            PackFactory.check(member(network, FluxLogicType.POINT, point),
                    "Output point is missing from the actual Flux network member list");
            boolean drained = storage.getStoredPower() == 0 && plug.getTransferBuffer() == 0
                    && point.getTransferBuffer() == 0 && source.getEnergyStored(EnumFacing.WEST) == 0
                    && sink.getEnergyStored(EnumFacing.WEST) == INPUT_FE;
            stable = drained ? stable + 1 : 0;
            if (stable < STABLE_TICKS) return null;
            releasedAt = tick;
            return "PASS native tier=" + tier + " capacity=" + capacity + "FE charged=" + INPUT_FE
                    + "FE through Thermal source and registered plug; point disconnected with sink=0;"
                    + " input plug removed for " + STABLE_TICKS + " ticks with storage balance unchanged;"
                    + " remote point delivered=" + sink.getEnergyStored(EnumFacing.WEST) + "FE"
                    + " final_source=0 final_storage=0 final_plug_buffer=0 final_point_buffer=0"
                    + " conserved_samples=" + balanceChecks + " charged_tick=" + chargedAt
                    + " completed_tick=" + releasedAt;
        }

        private void checkBalance(int tick) {
            long sourceFE = source.getEnergyStored(EnumFacing.WEST);
            long storedFE = storage.getStoredPower();
            long plugFE = plug.getTransferBuffer();
            long pointFE = point.getTransferBuffer();
            long sinkFE = sink.getEnergyStored(EnumFacing.WEST);
            PackFactory.check(sourceFE >= 0 && storedFE >= 0 && storedFE <= capacity
                    && plugFE >= 0 && pointFE >= 0 && sinkFE >= 0,
                    "Negative or overcapacity Flux balance at tick=" + tick);
            PackFactory.check(sourceFE + storedFE + plugFE + pointFE + sinkFE == injected,
                    "Flux energy conservation tick=" + tick + " injected=" + injected
                    + " source=" + sourceFE + " storage=" + storedFE + " plug_buffer=" + plugFE
                    + " point_buffer=" + pointFE + " sink=" + sinkFE);
            balanceChecks++;
        }

        @Override String timeout() {
            String result = "FAIL Flux tier=" + tier + " roundtrip timed out at stage=" + stage + " injected=" + injected
                    + " source=" + source.getEnergyStored(EnumFacing.WEST) + " storage=" + storage.getStoredPower()
                    + " plug_buffer=" + plug.getTransferBuffer() + " point_buffer=" + point.getTransferBuffer()
                    + " sink=" + sink.getEnergyStored(EnumFacing.WEST) + " conserved_samples=" + balanceChecks;
            cleanup();
            return result;
        }

        private void cleanup() {
            removeNetwork(network, plug, point, storage);
            network = null;
        }
    }
}

