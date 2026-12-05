package qa.flow;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.implementations.items.ISpatialStorageCell;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.spatial.ISpatialCache;
import appeng.api.storage.ISpatialDimension;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.helpers.MachineSource;
import appeng.tile.AEBaseTile;
import appeng.tile.misc.TileInterface;
import appeng.tile.qnb.TileQuantumBridge;
import appeng.tile.spatial.TileSpatialIOPort;
import appeng.tile.storage.TileDrive;
import appeng.tile.storage.TileSkyChest;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.items.IItemHandler;

import static qa.flow.NetworkAll.BLOCKS;
import static qa.flow.NetworkAll.ITEMS;
import static qa.flow.NetworkAll.inventory;
import static qa.flow.NetworkAll.node;
import static qa.flow.NetworkAll.place;

final class NetworkStructures {
    static final String GROUP = "network-structures";
    private static final String QUANTUM = "ae2/quantum-network-bridge";
    private static final String SPATIAL = "ae2/spatial-io";
    private static final String SKY_CHEST = "ae2/sky-stone-chest-sync";
    private static final List<MachineTrial> trials = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String,String> record) {
        if (tick == 0) {
            trials.clear();
            if (MachineSuite.selected(GROUP + "/" + QUANTUM)) trials.add(new QuantumBridge(origin));
            if (MachineSuite.selected(GROUP + "/" + SPATIAL)) trials.add(new SpatialIO(origin.func_177982_a(0, 0, 12)));
            if (MachineSuite.selected(GROUP + "/" + SKY_CHEST)) trials.add(new SkyChestSync(origin.func_177982_a(0, 0, 24)));
        }
        return MachineTrial.update(trials, world, player, tick, 420, record);
    }

    private static final class SkyChestSync extends MachineTrial {
        SkyChestSync(BlockPos base) {
            super(SKY_CHEST, base);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) throws Exception {
            place(world, base, BLOCKS.skyStoneChest());
            BlockPos target = base.func_177982_a(2, 0, 0);
            place(world, target, BLOCKS.skyStoneChest());
            TileSkyChest source = (TileSkyChest)world.func_175625_s(base);
            TileSkyChest destination = (TileSkyChest)world.func_175625_s(target);
            Field up = AEBaseTile.class.getDeclaredField("up");
            Field forward = AEBaseTile.class.getDeclaredField("forward");
            up.setAccessible(true);
            forward.setAccessible(true);
            if (up.get(source) != null || forward.get(source) != null
                || up.get(destination) != null || forward.get(destination) != null) {
                return "FAIL newly placed chest did not retain null raw direction fields";
            }
            NBTTagCompound tag = source.func_189517_E_();
            byte[] initial = tag.func_74770_j("X");
            if (initial.length != 2 || initial[0] != 10 || initial[1] != 0) {
                return "FAIL incomplete default chest update payload " + Arrays.toString(initial);
            }
            destination.handleUpdateTag(tag);
            if (up.get(destination) != EnumFacing.UP || forward.get(destination) != EnumFacing.NORTH) {
                return "FAIL default directions were not decoded into destination fields";
            }
            source.setOrientation(EnumFacing.WEST, EnumFacing.UP);
            SPacketUpdateTileEntity packet = source.func_189518_D_();
            byte[] explicit = packet.func_148857_g().func_74770_j("X");
            if (packet.func_148853_f() != 64 || explicit.length != 2 || explicit[0] != 12 || explicit[1] != 0) {
                return "FAIL incomplete oriented chest update packet " + Arrays.toString(explicit);
            }
            destination.onDataPacket(null, packet);
            if (up.get(destination) != EnumFacing.UP || forward.get(destination) != EnumFacing.WEST) {
                return "FAIL explicit directions were not decoded into destination fields";
            }
            return "PASS fresh_null_directions=true update_tag_bytes=2 default=NORTH/UP"
                + " update_packet_type=64 update_packet_bytes=2 explicit=WEST/UP native_roundtrip=true";
        }
    }

    private static final class QuantumBridge extends MachineTrial {
        private static final int DIAMONDS = 7;
        private TileQuantumBridge sourceChamber, targetChamber;
        private TileInterface source;
        private TileDrive target;
        private long frequency;
        private boolean insertedPair;
        private boolean sourceReady, targetReady, directLink;

        QuantumBridge(BlockPos base) {
            super(QUANTUM, base);
        }

        private TileQuantumBridge buildRing(WorldServer world, BlockPos center) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    if (x != 0 || z != 0) place(world, center.func_177982_a(x, 0, z), BLOCKS.quantumRing());
                }
            }
            place(world, center, BLOCKS.quantumLink());
            place(world, center.func_177982_a(0, 1, -1), BLOCKS.energyCellCreative());
            return (TileQuantumBridge)world.func_175625_s(center);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                BlockPos far = base.func_177982_a(14, 0, 0);
                sourceChamber = buildRing(world, base);
                targetChamber = buildRing(world, far);
                BlockPos input = base.func_177982_a(-2, 0, 0);
                BlockPos output = far.func_177982_a(2, 0, 0);
                place(world, input, BLOCKS.iface());
                place(world, output, BLOCKS.drive());
                source = (TileInterface)world.func_175625_s(input);
                target = (TileDrive)world.func_175625_s(output);
                ItemStack cell = AEApi.instance().definitions().items().cell1k().maybeStack(1).get();
                if (!target.getInternalInventory().insertItem(0, cell, false).func_190926_b()) return "FAIL destination drive rejected item cell";
                return null;
            }
            if (tick < 40) return null;
            IGridNode sourceNode = node(source), targetNode = node(target);
            IGridNode firstChamber = node(sourceChamber), secondChamber = node(targetChamber);
            sourceReady = ready(sourceChamber, firstChamber, sourceNode);
            targetReady = ready(targetChamber, secondChamber, targetNode);
            if (!sourceReady || !targetReady) return null;
            IGrid sourceGrid = sourceNode.getGrid(), targetGrid = targetNode.getGrid();
            IAEItemStack diamonds = ITEMS.createStack(new ItemStack(Items.field_151045_i, DIAMONDS));
            if (!insertedPair) {
                if (sourceGrid == targetGrid) return "FAIL endpoint grids were connected before the singularities";
                IAEItemStack remainder = inventory(sourceGrid).injectItems(diamonds.copy(), Actionable.SIMULATE, new MachineSource(source));
                if (remainder == null || remainder.getStackSize() != DIAMONDS) return "FAIL source could reach storage before the quantum link";
                frequency = (UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE) | 1L;
                ItemStack singularity = AEApi.instance().definitions().materials().qESingularity().maybeStack(1).get();
                NBTTagCompound pair = new NBTTagCompound();
                pair.func_74772_a("freq", frequency);
                singularity.func_77982_d(pair);
                if (!sourceChamber.getInternalInventory().insertItem(0, singularity.func_77946_l(), false).func_190926_b()
                    || !targetChamber.getInternalInventory().insertItem(0, singularity, false).func_190926_b()) {
                    return "FAIL quantum chambers rejected the matched singularities";
                }
                insertedPair = true;
                return null;
            }
            if (sourceGrid != targetGrid) return null;
            for (IGridConnection connection : firstChamber.getConnections()) {
                if (connection.getOtherSide(firstChamber) == secondChamber) directLink = true;
            }
            if (!directLink) return null;
            IAEItemStack remaining = inventory(sourceGrid).injectItems(diamonds.copy(), Actionable.MODULATE, new MachineSource(source));
            IAEItemStack received = inventory(targetGrid).extractItems(diamonds.copy(), Actionable.MODULATE, new MachineSource(target));
            long sent = remaining == null ? DIAMONDS : DIAMONDS - remaining.getStackSize();
            long extracted = received == null ? 0 : received.getStackSize();
            return (sent == DIAMONDS && extracted == DIAMONDS ? "PASS" : "FAIL")
                + " isolated_before_pair=true chamber_link=true frequency=" + frequency + " diamonds_sent=" + sent
                + " diamonds_extracted_at_remote_drive=" + extracted;
        }

        private static boolean ready(TileQuantumBridge chamber, IGridNode center, IGridNode endpoint) {
            return chamber.isFormed() && chamber.isPowered() && center != null && endpoint != null && endpoint.isActive()
                && endpoint.getGrid() == center.getGrid();
        }

        String timeout() {
            return "FAIL quantum transfer timed out source_ready=" + sourceReady + " remote_ready=" + targetReady
                + " pair_inserted=" + insertedPair + " chamber_link=" + directLink;
        }
    }

    private static final class SpatialIO extends MachineTrial {
        private static final BlockPos SECOND_MARKER = new BlockPos(1, 1, 1);
        private final BlockPos portAt, signalAt, minInside;
        private IBlockState gold, diamond;
        private TileSpatialIOPort port;
        private boolean regionValid, networkPowered, captureTriggered, captureVerified, restoreTriggered;
        private long requiredPower;
        private double availablePower;
        private int pulses;
        private String spatialProvider = "uninitialized";
        private int savedRegion = -1;
        private int restoredCell = -1;

        SpatialIO(BlockPos base) {
            super(SPATIAL, base);
            portAt = base.func_177982_a(0, -1, -1);
            signalAt = portAt.func_177982_a(0, 0, -1);
            minInside = base.func_177982_a(1, 1, 1);
        }

        private void build(WorldServer world) {
            for (int y = 0; y <= 3; y++) {
                place(world, base.func_177982_a(0, y, 0), BLOCKS.spatialPylon());
                place(world, base.func_177982_a(3, y, 3), BLOCKS.spatialPylon());
            }
            place(world, base.func_177982_a(0, -1, 0), BLOCKS.controller());
            place(world, base.func_177982_a(-1, -1, 0), BLOCKS.energyCellCreative());
            for (int x = 1; x <= 3; x++) place(world, base.func_177982_a(x, -1, 0), BLOCKS.energyCell());
            for (int z = 1; z <= 3; z++) place(world, base.func_177982_a(3, -1, z), BLOCKS.energyCell());
            place(world, portAt, BLOCKS.spatialIOPort());
            port = (TileSpatialIOPort)world.func_175625_s(portAt);
            gold = PackFactory.block("minecraft:gold_block").func_176223_P();
            diamond = PackFactory.block("minecraft:diamond_block").func_176223_P();
            world.func_175656_a(minInside, gold);
            world.func_175656_a(minInside.func_177971_a(SECOND_MARKER), diamond);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) build(world);
            if (tick < 40) return null;
            IItemHandler slots = port.getInternalInventory();
            if (!captureTriggered) {
                IGridNode portNode = node(port);
                if (portNode == null) return null;
                IGrid grid = portNode.getGrid();
                ISpatialCache region = grid.getCache(ISpatialCache.class);
                IEnergyGrid energy = grid.getCache(IEnergyGrid.class);
                networkPowered = energy.isNetworkPowered();
                regionValid = region.isValidRegion();
                if (!networkPowered || !regionValid || !portNode.isActive()) return null;
                requiredPower = region.requiredPower();
                availablePower = energy.extractAEPower(requiredPower, Actionable.SIMULATE, PowerMultiplier.CONFIG);
                if (availablePower < requiredPower * 0.999) return null;
                if (!base.equals(region.getMin().getPos()) || !base.func_177982_a(3, 3, 3).equals(region.getMax().getPos())) {
                    return "FAIL unexpected pylon bounds min=" + region.getMin().getPos() + " max=" + region.getMax().getPos();
                }
                ItemStack emptyCell = AEApi.instance().definitions().items().spatialCell2().maybeStack(1).get();
                ISpatialDimension dimension = ((ISpatialStorageCell)emptyCell.func_77973_b()).getSpatialDimension();
                spatialProvider = dimension.getClass().getName();
                if (!slots.insertItem(0, emptyCell, false).func_190926_b()) return "FAIL spatial input rejected the empty cell";
                FlowQa.log("AE2 spatial ready required_AE=" + requiredPower + " available_AE=" + availablePower
                    + " provider=" + spatialProvider + " cell=" + slots.getStackInSlot(0));
                pulse(world);
                captureTriggered = true;
                return null;
            }
            if (!captureVerified) {
                ItemStack cell = slots.getStackInSlot(1);
                if (cell.func_190926_b()) {
                    if (tick % 40 == 0) {
                        world.func_175698_g(signalAt);
                        port.updateRedstoneState();
                    }
                    if (tick % 40 == 2) pulse(world);
                    return null;
                }
                ISpatialStorageCell storageCell = (ISpatialStorageCell)cell.func_77973_b();
                savedRegion = storageCell.getStoredDimensionID(cell);
                if (savedRegion < 0) return "FAIL capture produced an unassigned cell";
                ISpatialDimension spatial = storageCell.getSpatialDimension();
                if (!spatial.isCellDimension(savedRegion)) return "FAIL captured cell has no allocated spatial region";
                BlockPos storedOrigin = spatial.getCellDimensionOrigin(savedRegion);
                if (!markersMatch(spatial.getWorld(), storedOrigin)) return "FAIL captured markers missing from the spatial dimension";
                if (!world.func_175623_d(minInside) || !world.func_175623_d(minInside.func_177971_a(SECOND_MARKER))) {
                    return "FAIL original marker positions were not emptied during capture";
                }
                world.func_175698_g(signalAt);
                port.updateRedstoneState();
                ItemStack captured = slots.extractItem(1, 1, false);
                if (captured.func_190926_b() || !slots.insertItem(0, captured, false).func_190926_b()) {
                    return "FAIL could not reinsert captured cell for restore";
                }
                captureVerified = true;
                return null;
            }
            if (!restoreTriggered) {
                pulse(world);
                restoreTriggered = true;
                return null;
            }
            ItemStack restored = slots.getStackInSlot(1);
            if (restored.func_190926_b()) return null;
            restoredCell = ((ISpatialStorageCell)restored.func_77973_b()).getStoredDimensionID(restored);
            boolean restoredBlocks = markersMatch(world, minInside);
            boolean emptiedRegion = !((ISpatialStorageCell)restored.func_77973_b()).getSpatialDimension().isCellDimension(savedRegion);
            return (restoredBlocks ? "PASS" : "FAIL") + " stored_and_emptied_source=true restored_gold_and_diamond=" + restoredBlocks
                + " volume=2x2x2 spatial_region=" + savedRegion + " returned_cell_region=" + restoredCell
                + " freed_region=" + emptiedRegion + " required_AE_per_transition=" + requiredPower;
        }

        private boolean markersMatch(World world, BlockPos origin) {
            return world.func_180495_p(origin).equals(gold)
                && world.func_180495_p(origin.func_177971_a(SECOND_MARKER)).equals(diamond);
        }

        private void pulse(WorldServer world) {
            world.func_175656_a(signalAt, PackFactory.block("minecraft:redstone_block").func_176223_P());
            port.updateRedstoneState();
            pulses++;
        }

        String timeout() {
            return "FAIL spatial move timed out powered=" + networkPowered + " valid_region=" + regionValid
                + " required_AE=" + requiredPower + " available_AE=" + availablePower
                + " pulses=" + pulses + " capture_triggered=" + captureTriggered
                + " capture_verified=" + captureVerified + " restore_triggered=" + restoreTriggered
                + " provider=" + spatialProvider + " input=" + port.getInternalInventory().getStackInSlot(0)
                + " output=" + port.getInternalInventory().getStackInSlot(1);
        }
    }
}
