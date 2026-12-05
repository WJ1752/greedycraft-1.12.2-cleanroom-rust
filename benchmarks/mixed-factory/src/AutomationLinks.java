package qa.flow;

import cofh.thermalexpansion.block.storage.BlockCell;
import cofh.thermalexpansion.block.storage.BlockTank;
import cofh.thermalexpansion.block.storage.TileCell;
import cofh.thermalexpansion.block.storage.TileTank;
import de.ellpeck.actuallyadditions.api.ActuallyAdditionsAPI;
import de.ellpeck.actuallyadditions.api.laser.LaserType;
import de.ellpeck.actuallyadditions.mod.blocks.InitBlocks;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import mcjty.lib.typed.TypedMap;
import mcjty.xnet.XNet;
import mcjty.xnet.api.channels.IChannelType;
import mcjty.xnet.api.channels.IConnectorSettings;
import mcjty.xnet.api.keys.ConsumerId;
import mcjty.xnet.api.keys.NetworkId;
import mcjty.xnet.api.keys.SidedConsumer;
import mcjty.xnet.apiimpl.energy.EnergyChannelType;
import mcjty.xnet.apiimpl.energy.EnergyConnectorSettings.EnergyMode;
import mcjty.xnet.apiimpl.fluids.FluidChannelType;
import mcjty.xnet.apiimpl.fluids.FluidConnectorSettings.FluidMode;
import mcjty.xnet.apiimpl.items.ItemChannelType;
import mcjty.xnet.apiimpl.items.ItemConnectorSettings.ItemMode;
import mcjty.xnet.blocks.controller.TileEntityController;
import mcjty.xnet.blocks.generic.CableColor;
import mcjty.xnet.blocks.generic.GenericCableBlock;
import mcjty.xnet.blocks.router.TileEntityRouter;
import mcjty.xnet.logic.ChannelInfo;
import mcjty.xnet.multiblock.WorldBlob;
import mcjty.xnet.multiblock.XNetBlobData;
import moze_intel.projecte.gameObjs.ObjHandler;
import moze_intel.projecte.gameObjs.tiles.CondenserTile;
import moze_intel.projecte.gameObjs.tiles.RelayMK1Tile;
import moze_intel.projecte.utils.EMCHelper;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import sonar.fluxnetworks.api.network.FluxLogicType;
import sonar.fluxnetworks.api.network.IFluxNetwork;
import sonar.fluxnetworks.api.network.SecurityType;
import sonar.fluxnetworks.api.utils.EnergyType;
import sonar.fluxnetworks.common.connection.FluxNetworkCache;
import sonar.fluxnetworks.common.core.FluxUtils;
import sonar.fluxnetworks.common.tileentity.TileFluxCore;

final class AutomationLinks {
    static final String GROUP = "automation-links";
    private static final EnumFacing WEST = EnumFacing.WEST;
    private static final EnumFacing EAST = EnumFacing.EAST;
    private static List<MachineTrial> active;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active = new ArrayList<>();
            add(active, origin);
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        return MachineTrial.update(active, world, player, tick, 600, record);
    }

    static void add(List<MachineTrial> trials, BlockPos origin) {
        trials.add(new ItemLaserTrial(origin));
        trials.add(new FluidLaserTrial(origin.func_177982_a(0, 0, 8)));
        trials.add(new EnergyLaserTrial(origin.func_177982_a(0, 0, 16)));
        trials.add(new FluxTrial(origin.func_177982_a(0, 0, 24)));
        trials.add(new EmcTrial("projecte/relay-mk1", origin.func_177982_a(0, 0, 32), ObjHandler.relay));
        trials.add(new EmcTrial("projecte/relay-mk2", origin.func_177982_a(8, 0, 32), ObjHandler.relayMK2));
        trials.add(new EmcTrial("projecte/relay-mk3", origin.func_177982_a(16, 0, 32), ObjHandler.relayMK3));
        trials.add(new XNetMultiChannelTrial(origin.func_177982_a(0, 0, 42)));
        trials.add(new XNetRouterTrial(origin.func_177982_a(0, 0, 57)));
    }

    private static void place(WorldServer world, BlockPos at, Block block) {
        world.func_180501_a(at, block.func_176223_P(), 3);
    }

    private static Block block(String id) {
        ResourceLocation name = new ResourceLocation(id);
        Block value = ForgeRegistries.BLOCKS.getValue(name);
        if (value == null || !name.equals(value.getRegistryName())) {
            throw new IllegalStateException("Required block is not registered: " + id);
        }
        return value;
    }

    private static Block fixture(ItemStack stack) {
        return Block.func_149634_a(stack.func_77973_b());
    }

    private static TileEntity tile(WorldServer world, BlockPos at) {
        return Objects.requireNonNull(world.func_175625_s(at), "missing tile at " + at);
    }

    private static IEnergyStorage energy(WorldServer world, BlockPos at, EnumFacing side) {
        return Objects.requireNonNull(tile(world, at).getCapability(CapabilityEnergy.ENERGY, side), "FE at " + at);
    }

    private static IItemHandler inventory(WorldServer world, BlockPos at, EnumFacing side) {
        return Objects.requireNonNull(tile(world, at).getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, side),
                "item inventory at " + at);
    }

    private static int count(IItemHandler inventory, Item item) {
        int count = 0;
        for (int slot = 0; slot < inventory.getSlots(); ++slot) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.func_77973_b() == item) count += stack.func_190916_E();
        }
        return count;
    }

    private static void link(WorldServer world, BlockPos left, BlockPos right, LaserType type) {
        if (!ActuallyAdditionsAPI.connectionHandler.addConnection(left, right, type, world)) {
            throw new IllegalStateException("laser relays did not link: " + type);
        }
    }

    private static final class ItemLaserTrial extends MachineTrial {
        private final BlockPos remote, viewer, chest;

        ItemLaserTrial(BlockPos pos) {
            super("actuallyadditions/item-laser", pos);
            remote = pos.func_177982_a(6, 0, 0);
            viewer = pos.func_177972_a(WEST);
            chest = remote.func_177972_a(EAST);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                place(world, base, InitBlocks.blockLaserRelayItem);
                place(world, remote, InitBlocks.blockLaserRelayItem);
                place(world, viewer, InitBlocks.blockItemViewer);
                place(world, chest, Blocks.field_150486_ae);
                link(world, base, remote, LaserType.ITEM);
            }
            if (tick != 40) return null;
            IItemHandler network = inventory(world, viewer, WEST);
            IItemHandler target = inventory(world, chest, WEST);
            if (network.getSlots() == 0 || count(target, Items.field_151042_j) != 0) return "FAIL no empty destination exposed";
            ItemStack leftover = network.insertItem(0, new ItemStack(Items.field_151042_j, 12), false);
            if (!leftover.func_190926_b() || count(target, Items.field_151042_j) != 12) {
                return "FAIL item viewer did not insert twelve ingots into the remote chest";
            }
            ItemStack extracted = network.extractItem(0, 5, false);
            if (extracted.func_77973_b() != Items.field_151042_j || extracted.func_190916_E() != 5
                    || count(target, Items.field_151042_j) != 7) return "FAIL remote extraction did not debit the chest";
            return "PASS item viewer inserted 12 iron ingots through the laser pair and extracted 5 from its remote chest";
        }
    }

    private static final class FluidLaserTrial extends MachineTrial {
        private final BlockPos remote, tank;

        FluidLaserTrial(BlockPos pos) {
            super("actuallyadditions/fluid-laser", pos);
            remote = pos.func_177982_a(6, 0, 0);
            tank = remote.func_177972_a(EAST);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                place(world, base, InitBlocks.blockLaserRelayFluids);
                place(world, remote, InitBlocks.blockLaserRelayFluids);
                place(world, tank, fixture(BlockTank.tank[0]));
                link(world, base, remote, LaserType.FLUID);
            }
            if (tick != 40) return null;
            TileTank endpoint = (TileTank) tile(world, tank);
            IFluidHandler input = Objects.requireNonNull(tile(world, base).getCapability(
                    CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, WEST), "fluid laser input");
            FluidStack water = new FluidStack(FluidRegistry.WATER, 1_000);
            if (endpoint.getTankFluidAmount() != 0 || input.fill(water, false) != 1_000
                    || endpoint.getTankFluidAmount() != 0) return "FAIL fill simulation changed the remote tank or refused water";
            int sent = input.fill(water, true);
            FluidStack received = endpoint.getTankFluid();
            return sent == 1_000 && received != null && received.getFluid() == FluidRegistry.WATER && received.amount == 1_000
                    ? "PASS 1,000 mB water filled the remote Thermal tank through two fluid relays"
                    : "FAIL transmitted=" + sent + " remote=" + received;
        }
    }

    private static final class EnergyLaserTrial extends MachineTrial {
        private final BlockPos remote, battery;

        EnergyLaserTrial(BlockPos pos) {
            super("actuallyadditions/energy-laser", pos);
            remote = pos.func_177982_a(6, 0, 0);
            battery = remote.func_177972_a(EAST);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                place(world, base, InitBlocks.blockLaserRelay);
                place(world, remote, InitBlocks.blockLaserRelay);
                TechnicalCoverage.emptyCell(world, player, battery, WEST);
                link(world, base, remote, LaserType.ENERGY);
            }
            if (tick != 40) return null;
            IEnergyStorage input = energy(world, base, WEST);
            IEnergyStorage sink = energy(world, battery, WEST);
            int before = sink.getEnergyStored();
            if (input.receiveEnergy(256, true) <= 0 || before != sink.getEnergyStored()) {
                return "FAIL energy simulation changed the receiver or found no transfer path";
            }
            int accepted = input.receiveEnergy(256, false);
            int received = sink.getEnergyStored() - before;
            return accepted > 0 && received > 0 && received <= accepted
                    ? "PASS remote Thermal cell gained " + received + " FE after the laser pair accepted " + accepted
                    : "FAIL accepted=" + accepted + " remote=" + received;
        }
    }

    private static final class FluxTrial extends MachineTrial {
        private final BlockPos remote, supplier, sink;
        private IFluxNetwork network;
        private TileFluxCore plug, point;
        private int input;

        FluxTrial(BlockPos pos) {
            super("fluxnetworks/plug-point", pos);
            remote = pos.func_177982_a(8, 0, 0);
            supplier = pos.func_177972_a(WEST);
            sink = remote.func_177972_a(EAST);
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
                TileCell source = TechnicalCoverage.emptyCell(world, player, supplier, WEST);
                source.setSide(EAST.ordinal(), 2);
                TechnicalCoverage.emptyCell(world, player, sink, WEST);
                place(world, base, block("fluxnetworks:fluxplug"));
                place(world, remote, block("fluxnetworks:fluxpoint"));
                plug = (TileFluxCore) tile(world, base);
                point = (TileFluxCore) tile(world, remote);
            }
            if (tick == 20) {
                network = FluxNetworkCache.instance.createdNetwork(player, "QA remote FE", 0x55aa44,
                        SecurityType.PUBLIC, EnergyType.RF, "");
                if (network == null) return "FAIL Flux network creation was refused";
                plug.networkID = network.getNetworkID();
                point.networkID = network.getNetworkID();
                if (!FluxUtils.addConnection(plug) || !FluxUtils.addConnection(point)) {
                    return "FAIL native Flux network connection queue rejected an endpoint";
                }
            }
            if (tick == 40) {
                if (plug.getNetwork() != network || point.getNetwork() != network
                        || !network.getConnections(FluxLogicType.PLUG).contains(plug)
                        || !network.getConnections(FluxLogicType.POINT).contains(point)) {
                    return "FAIL Flux endpoints did not join the actual network member lists";
                }
                input = energy(world, supplier, WEST).receiveEnergy(256, false);
                if (input != 256 || energy(world, sink, WEST).getEnergyStored() != 0) return "FAIL initial FE balance";
            }
            if (tick <= 40) return null;
            int remaining = energy(world, supplier, WEST).getEnergyStored();
            int delivered = energy(world, sink, WEST).getEnergyStored();
            long buffered = plug.getTransferBuffer() + point.getTransferBuffer();
            if (remaining < 0 || delivered < 0 || buffered < 0 || remaining + buffered + delivered != input) {
                return "FAIL Flux FE balance input=" + input + " source=" + remaining
                        + " buffers=" + buffered + " delivered=" + delivered;
            }
            return remaining == 0 && buffered == 0 && delivered == input
                    ? "PASS native queued network moved " + delivered + " FE from one Thermal cell to another through separated plug and point; source=0 buffers=0"
                    : null;
        }

        private void cleanup() {
            if (network == null) return;
            FluxUtils.removeConnection(plug, false);
            FluxUtils.removeConnection(point, false);
            network.onRemoved();
            plug.disconnect(network);
            point.disconnect(network);
            FluxNetworkCache.instance.networks.remove(network.getNetworkID(), network);
            network = null;
        }

        @Override String timeout() {
            cleanup();
            return "FAIL native Flux plug-point transfer did not finish before timeout";
        }
    }

    private static void xnetBlock(WorldServer world, EntityPlayerMP player, BlockPos pos, String id, CableColor color) {
        Block block = block("xnet:" + id);
        IBlockState state = block.func_176223_P();
        if (color != null) state = state.func_177226_a(GenericCableBlock.COLOR, color);
        world.func_180501_a(pos, state, 3);
        block.func_180633_a(world, pos, state, player, new ItemStack(block, 1, block.func_176201_c(state)));
    }

    private static void xnetCable(WorldServer world, EntityPlayerMP player, BlockPos start,
                                  int length, CableColor color) {
        for (int x = 0; x < length; x++) {
            xnetBlock(world, player, start.func_177982_a(x, 0, 0), "netcable", color);
        }
    }

    private static TileEntityController xnetController(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        xnetBlock(world, player, pos, "controller", null);
        TileEntityController controller = (TileEntityController) tile(world, pos);
        if (controller.givePower(5_000, false) != 5_000) throw new IllegalStateException("XNet controller power at " + pos);
        return controller;
    }

    private static WorldBlob xnetTopology(WorldServer world) {
        return XNetBlobData.getBlobData(world).getWorldBlob(world);
    }

    private static ChannelInfo xnetChannel(TileEntityController controller, int index, IChannelType type) {
        ChannelInfo channel = new ChannelInfo(type);
        channel.setEnabled(true);
        controller.getChannels()[index] = channel;
        return channel;
    }

    private static void xnetEndpoint(WorldBlob topology, TileEntityController controller, ChannelInfo channel,
                                     BlockPos connector, EnumFacing side, String modeKey, Enum<?> mode) {
        NetworkId network = topology.getNetworkAt(controller.func_174877_v());
        ConsumerId consumer = topology.getConsumerAt(connector);
        if (network == null || consumer == null || !topology.getNetworksAt(connector).contains(network)) {
            throw new IllegalStateException("XNet connector " + connector + " is missing from controller network");
        }
        IConnectorSettings settings = channel.createConnector(new SidedConsumer(consumer, side), false)
                .getConnectorSettings();
        NBTTagCompound config = new NBTTagCompound();
        settings.writeToNBT(config);
        config.func_74774_a(modeKey, (byte) mode.ordinal());
        settings.readFromNBT(config);
        controller.markAsDirty();
    }

    private static IFluidHandler tankPort(WorldServer world, BlockPos pos, EnumFacing side) {
        return Objects.requireNonNull(tile(world, pos).getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, side),
                "fluid port at " + pos);
    }

    private static final class XNetMultiChannelTrial extends MachineTrial {
        private static final int ITEMS = 4;
        private static final int WATER = 1_000;
        private static final int POWER = 256;
        private final BlockPos itemSource, itemSink, fluidSource, fluidSink, powerSource, powerSink;
        private int itemsLeft, itemsReceived, waterLeft, waterReceived, powerLeft, powerReceived;

        XNetMultiChannelTrial(BlockPos pos) {
            super("xnet/multi-channel", pos);
            itemSource = pos.func_177982_a(0, 0, 0);
            itemSink = pos.func_177982_a(8, 0, 0);
            fluidSource = pos.func_177982_a(0, 0, 4);
            fluidSink = pos.func_177982_a(8, 0, 4);
            powerSource = pos.func_177982_a(0, 0, 8);
            powerSink = pos.func_177982_a(8, 0, 8);
        }

        private void line(WorldServer world, EntityPlayerMP player, BlockPos source, Block block) {
            if (block instanceof BlockCell) {
                TechnicalCoverage.emptyCell(world, player, source, WEST);
                TechnicalCoverage.emptyCell(world, player, source.func_177982_a(8, 0, 0), WEST);
            } else {
                place(world, source, block);
                place(world, source.func_177982_a(8, 0, 0), block);
            }
            xnetBlock(world, player, source.func_177972_a(EAST), "connector", CableColor.BLUE);
            xnetCable(world, player, source.func_177982_a(2, 0, 0), 5, CableColor.BLUE);
            xnetBlock(world, player, source.func_177982_a(7, 0, 0), "connector", CableColor.BLUE);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                line(world, player, itemSource, Blocks.field_150486_ae);
                line(world, player, fluidSource, fixture(BlockTank.tank[0]));
                line(world, player, powerSource, fixture(BlockCell.cell[0]));
                for (int z : new int[]{1, 2, 3, 5, 6, 7}) {
                    xnetBlock(world, player, base.func_177982_a(4, 0, z), "netcable", CableColor.BLUE);
                }
                BlockPos controllerPos = base.func_177982_a(4, 0, -2);
                xnetBlock(world, player, base.func_177982_a(4, 0, -1), "connector", CableColor.BLUE);
                TileEntityController controller = xnetController(world, player, controllerPos);
                WorldBlob topology = xnetTopology(world);
                ChannelInfo items = xnetChannel(controller, 0, new ItemChannelType());
                xnetEndpoint(topology, controller, items, itemSource.func_177972_a(EAST), WEST, "itemMode", ItemMode.EXT);
                xnetEndpoint(topology, controller, items, itemSink.func_177972_a(WEST), EAST, "itemMode", ItemMode.INS);
                ChannelInfo fluids = xnetChannel(controller, 1, new FluidChannelType());
                xnetEndpoint(topology, controller, fluids, fluidSource.func_177972_a(EAST), WEST, "fluidMode", FluidMode.EXT);
                xnetEndpoint(topology, controller, fluids, fluidSink.func_177972_a(WEST), EAST, "fluidMode", FluidMode.INS);
                ChannelInfo energy = xnetChannel(controller, 2, new EnergyChannelType());
                xnetEndpoint(topology, controller, energy, powerSource.func_177972_a(EAST), WEST, "itemMode", EnergyMode.EXT);
                xnetEndpoint(topology, controller, energy, powerSink.func_177972_a(WEST), EAST, "itemMode", EnergyMode.INS);
                ((TileCell) tile(world, powerSource)).setSide(WEST.ordinal(), 1);
                ((TileCell) tile(world, powerSource)).setSide(EAST.ordinal(), 2);
                ((TileCell) tile(world, powerSink)).setSide(WEST.ordinal(), 1);
                if (!inventory(world, itemSource, EAST).insertItem(0, new ItemStack(Items.field_151042_j, ITEMS), false)
                        .func_190926_b() || tankPort(world, fluidSource, WEST).fill(new FluidStack(FluidRegistry.WATER, WATER), true) != WATER
                        || energy(world, powerSource, WEST).receiveEnergy(POWER, false) != POWER) {
                    return "FAIL XNet source fixture refused input";
                }
            }
            itemsLeft = count(inventory(world, itemSource, EAST), Items.field_151042_j);
            itemsReceived = count(inventory(world, itemSink, WEST), Items.field_151042_j);
            waterLeft = ((TileTank) tile(world, fluidSource)).getTankFluidAmount();
            FluidStack fluid = ((TileTank) tile(world, fluidSink)).getTankFluid();
            waterReceived = fluid == null ? 0 : fluid.amount;
            powerLeft = energy(world, powerSource, WEST).getEnergyStored();
            powerReceived = energy(world, powerSink, WEST).getEnergyStored();
            if (fluid != null && fluid.getFluid() != FluidRegistry.WATER) return "FAIL XNet changed the transferred fluid";
            return itemsLeft == 0 && itemsReceived == ITEMS && waterLeft == 0 && waterReceived == WATER
                    && powerLeft == 0 && powerReceived == POWER
                    ? "PASS one controller moved " + ITEMS + " iron ingots, " + WATER + " mB water and " + POWER + " FE through three channels"
                    : null;
        }

        @Override String timeout() {
            return "FAIL XNet source/sink iron=" + itemsLeft + "/" + itemsReceived + " water=" + waterLeft + "/"
                    + waterReceived + " FE=" + powerLeft + "/" + powerReceived;
        }
    }

    private static final class XNetRouterTrial extends MachineTrial {
        private static final int ITEMS = 3;
        private static final String PUBLISHED = "QA remote iron";
        private final BlockPos sink, routerPos, westController, eastController;
        private int left, received;
        private boolean routedSinkObserved;

        XNetRouterTrial(BlockPos pos) {
            super("xnet/wired-router", pos);
            routerPos = pos.func_177982_a(8, 0, 0);
            sink = pos.func_177982_a(16, 0, 0);
            westController = pos.func_177982_a(4, 0, -2);
            eastController = pos.func_177982_a(12, 0, -2);
        }

        private boolean publish(TileEntityRouter router, EntityPlayerMP player, BlockPos controller) {
            return router.execute(player, TileEntityRouter.CMD_UPDATENAME, TypedMap.builder()
                    .put(TileEntityRouter.PARAM_POS, controller)
                    .put(TileEntityRouter.PARAM_CHANNEL, 0)
                    .put(TileEntityRouter.PARAM_NAME, PUBLISHED).build());
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                place(world, base, Blocks.field_150486_ae);
                place(world, sink, Blocks.field_150486_ae);
                xnetBlock(world, player, base.func_177972_a(EAST), "connector", CableColor.BLUE);
                xnetBlock(world, player, routerPos.func_177972_a(WEST), "connector", CableColor.BLUE);
                xnetCable(world, player, base.func_177982_a(2, 0, 0), 5, CableColor.BLUE);
                xnetBlock(world, player, routerPos.func_177972_a(EAST), "connector", CableColor.RED);
                xnetBlock(world, player, sink.func_177972_a(WEST), "connector", CableColor.RED);
                xnetCable(world, player, routerPos.func_177982_a(2, 0, 0), 5, CableColor.RED);
                xnetBlock(world, player, westController.func_177972_a(EnumFacing.SOUTH), "connector", CableColor.BLUE);
                xnetBlock(world, player, eastController.func_177972_a(EnumFacing.SOUTH), "connector", CableColor.RED);
                TileEntityController source = xnetController(world, player, westController);
                TileEntityController destination = xnetController(world, player, eastController);
                xnetBlock(world, player, routerPos, "router", null);
                WorldBlob topology = xnetTopology(world);
                if (Objects.equals(topology.getNetworkAt(westController), topology.getNetworkAt(eastController))) {
                    return "FAIL router fixtures are not on separate cable networks";
                }
                IChannelType itemType = Objects.requireNonNull(XNet.xNetApi.findType("xnet.item"),
                        "Native XNet item channel type is not registered");
                ChannelInfo sourceChannel = xnetChannel(source, 0, itemType);
                ChannelInfo destinationChannel = xnetChannel(destination, 0, itemType);
                sourceChannel.setChannelName(PUBLISHED);
                destinationChannel.setChannelName(PUBLISHED);
                xnetEndpoint(topology, source, sourceChannel,
                        base.func_177972_a(EAST), WEST, "itemMode", ItemMode.EXT);
                xnetEndpoint(topology, destination, destinationChannel,
                        sink.func_177972_a(WEST), EAST, "itemMode", ItemMode.INS);
                if (!inventory(world, base, EAST).insertItem(0, new ItemStack(Items.field_151042_j, ITEMS), false)
                        .func_190926_b()) return "FAIL XNet routed source refused input";
            }
            left = count(inventory(world, base, EAST), Items.field_151042_j);
            received = count(inventory(world, sink, WEST), Items.field_151042_j);
            if (left + received != ITEMS) return "FAIL XNet routed item balance source=" + left + " sink=" + received;
            if (tick == 30) {
                if (left != ITEMS || received != 0) return "FAIL items moved before router published channels";
                TileEntityRouter router = (TileEntityRouter) tile(world, routerPos);
                if (!publish(router, player, westController) || !publish(router, player, eastController)) {
                    return "FAIL XNet router refused to publish matching channels";
                }
            }
            if (tick > 30) {
                ConsumerId remoteConsumer = xnetTopology(world).getConsumerAt(sink.func_177972_a(WEST));
                TileEntityController source = (TileEntityController) tile(world, westController);
                routedSinkObserved |= source.getRoutedConnectors(0).containsKey(new SidedConsumer(remoteConsumer, EAST));
            }
            return tick > 30 && routedSinkObserved && left == 0 && received == ITEMS
                    ? "PASS XNet router moved " + ITEMS + " iron ingots between isolated blue and red wired networks after publishing"
                    : null;
        }

        @Override String timeout() {
            return "FAIL routed iron source=" + left + " sink=" + received + " native_routed_sink=" + routedSinkObserved;
        }
    }

    private static final class EmcTrial extends MachineTrial {
        private final Block relayBlock;
        private final BlockPos condenser;
        private long sourceEmc, productEmc;

        EmcTrial(String id, BlockPos pos, Block relayBlock) {
            super(id, pos);
            this.relayBlock = relayBlock;
            condenser = pos.func_177972_a(EAST);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                place(world, base, relayBlock);
                place(world, condenser, ObjHandler.condenserMk2);
                ItemStack feed = new ItemStack(Items.field_151045_i);
                ItemStack product = new ItemStack(Items.field_151042_j);
                sourceEmc = EMCHelper.getEmcSellValue(feed);
                productEmc = EMCHelper.getEmcValue(product);
                if (productEmc <= 0 || sourceEmc < productEmc) return "FAIL pack EMC values do not support diamond to iron";
                ((CondenserTile) tile(world, condenser)).getLock().setStackInSlot(0, product);
                if (!((RelayMK1Tile) tile(world, base)).getInput().insertItem(0, feed, false).func_190926_b()) {
                    return "FAIL relay refused diamond input";
                }
            }
            if (tick < 20) return null;
            RelayMK1Tile relay = (RelayMK1Tile) tile(world, base);
            CondenserTile sink = (CondenserTile) tile(world, condenser);
            int products = count(sink.getOutput(), Items.field_151042_j);
            if (products == 0 || count(relay.getInput(), Items.field_151045_i) != 0) return null;
            long remainder = relay.getStoredEmc() + sink.getStoredEmc();
            if (remainder + products * productEmc != sourceEmc) return "FAIL EMC conservation";
            return remainder < productEmc
                    ? "PASS relay burned one diamond and sent " + sourceEmc + " EMC to its MK2 condenser, producing " + products + " iron ingots with remainder " + remainder
                    : null;
        }
    }
}
