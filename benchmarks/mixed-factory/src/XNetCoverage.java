package qa.flow;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import mcjty.lib.typed.TypedMap;
import mcjty.xnet.XNet;
import mcjty.xnet.api.channels.Color;
import mcjty.xnet.api.channels.IChannelType;
import mcjty.xnet.api.channels.IConnectorSettings;
import mcjty.xnet.api.keys.ConsumerId;
import mcjty.xnet.api.keys.NetworkId;
import mcjty.xnet.api.keys.SidedConsumer;
import mcjty.xnet.apiimpl.items.ItemConnectorSettings.ItemMode;
import mcjty.xnet.apiimpl.logic.LogicChannelSettings;
import mcjty.xnet.apiimpl.logic.LogicConnectorSettings;
import mcjty.xnet.apiimpl.logic.LogicConnectorSettings.LogicMode;
import mcjty.xnet.apiimpl.logic.Sensor;
import mcjty.xnet.blocks.cables.ConnectorTileEntity;
import mcjty.xnet.blocks.controller.TileEntityController;
import mcjty.xnet.blocks.generic.CableColor;
import mcjty.xnet.blocks.generic.GenericCableBlock;
import mcjty.xnet.blocks.router.TileEntityRouter;
import mcjty.xnet.blocks.wireless.TileEntityWirelessRouter;
import mcjty.xnet.logic.ChannelInfo;
import mcjty.xnet.multiblock.WorldBlob;
import mcjty.xnet.multiblock.XNetBlobData;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;

final class XNetCoverage {
    static final String GROUP = "xnet-coverage";
    private static final EnumFacing WEST = EnumFacing.WEST;
    private static final EnumFacing EAST = EnumFacing.EAST;
    private static List<MachineTrial> active;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active = new ArrayList<>();
            active.add(new LogicOutput(origin));
            active.add(new WirelessRoute(origin.func_177982_a(0, 0, 24)));
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        return MachineTrial.update(active, world, player, tick, 900, record);
    }

    private static Block block(String id) {
        ResourceLocation name = new ResourceLocation(id);
        Block block = ForgeRegistries.BLOCKS.getValue(name);
        PackFactory.check(block != null && name.equals(block.getRegistryName()), "Required registered block " + id);
        return block;
    }

    private static void place(WorldServer world, EntityPlayerMP player, BlockPos at, String id, CableColor color) {
        Block block = block(id);
        IBlockState state = block.func_176223_P();
        if (color != null) state = state.func_177226_a(GenericCableBlock.COLOR, color);
        PackFactory.check(world.func_180501_a(at, state, 3), "Cannot place XNet fixture " + id + " at " + at);
        block.func_180633_a(world, at, state, player, new ItemStack(block, 1, block.func_176201_c(state)));
    }

    private static TileEntity tile(WorldServer world, BlockPos at) {
        return Objects.requireNonNull(world.func_175625_s(at), "Missing XNet tile at " + at);
    }

    private static WorldBlob topology(WorldServer world) {
        return XNetBlobData.getBlobData(world).getWorldBlob(world);
    }

    private static TileEntityController controller(WorldServer world, EntityPlayerMP player, BlockPos at) {
        place(world, player, at, "xnet:controller", null);
        TileEntityController controller = (TileEntityController) tile(world, at);
        PackFactory.check(controller.givePower(1_000_000, false) > 0, "Native XNet controller refused FE");
        return controller;
    }

    private static ChannelInfo channel(TileEntityController controller, String type, String name) {
        IChannelType registered = Objects.requireNonNull(XNet.xNetApi.findType(type), "Missing native XNet type " + type);
        ChannelInfo channel = new ChannelInfo(registered);
        channel.setChannelName(name);
        channel.setEnabled(true);
        controller.getChannels()[0] = channel;
        return channel;
    }

    private static IConnectorSettings endpoint(WorldServer world, TileEntityController controller,
                                                ChannelInfo channel, BlockPos connector, EnumFacing side) {
        WorldBlob blob = topology(world);
        NetworkId network = blob.getNetworkAt(controller.func_174877_v());
        ConsumerId consumer = blob.getConsumerAt(connector);
        PackFactory.check(network != null && consumer != null && blob.getNetworksAt(connector).contains(network),
                "Connector is missing from its actual XNet cable network at " + connector);
        IConnectorSettings settings = channel.createConnector(new SidedConsumer(consumer, side), false).getConnectorSettings();
        controller.markAsDirty();
        return settings;
    }

    private static IItemHandler inventory(WorldServer world, BlockPos at) {
        return Objects.requireNonNull(tile(world, at).getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EAST),
                "Native item inventory at " + at);
    }

    private static int iron(IItemHandler inventory) {
        int count = 0;
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.func_77973_b() == Items.field_151042_j) count += stack.func_190916_E();
        }
        return count;
    }

    private static final class LogicOutput extends MachineTrial {
        private TileEntityController controller;
        private ConnectorTileEntity output;
        private LogicChannelSettings logic;
        private IItemHandler source;
        private BlockPos lamp;
        private ItemStack held = ItemStack.field_190927_a;
        private long initialFE;
        private int stage, stable, injected, rises, samples, power;
        private boolean lit;

        LogicOutput(BlockPos at) { super("xnet/logic-item-redstone", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                lamp = base.func_177982_a(8, 0, 0);
                place(world, player, base, "minecraft:chest", null);
                place(world, player, lamp, "minecraft:redstone_lamp", null);
                place(world, player, base.func_177972_a(EAST), "xnet:connector", CableColor.BLUE);
                for (int x = 2; x <= 6; x++) {
                    place(world, player, base.func_177982_a(x, 0, 0), "xnet:netcable", CableColor.BLUE);
                }
                BlockPos outputAt = lamp.func_177972_a(WEST);
                place(world, player, outputAt, "xnet:connector", CableColor.BLUE);
                place(world, player, base.func_177982_a(4, 0, -1), "xnet:connector", CableColor.BLUE);
                controller = controller(world, player, base.func_177982_a(4, 0, -2));
                initialFE = controller.getStoredPower();
                ChannelInfo channel = channel(controller, "xnet.logic", "QA inventory condition");
                logic = (LogicChannelSettings) channel.getChannelSettings();
                LogicConnectorSettings input = (LogicConnectorSettings) endpoint(world, controller, channel,
                        base.func_177972_a(EAST), WEST);
                Sensor sensor = input.getSensors().get(0);
                sensor.setSensorMode(Sensor.SensorMode.ITEM);
                sensor.setOperator(Sensor.Operator.GREATER);
                sensor.setAmount(0);
                sensor.setFilter(new ItemStack(Items.field_151042_j));
                sensor.setOutputColor(Color.RED);
                LogicConnectorSettings out = (LogicConnectorSettings) endpoint(world, controller, channel, outputAt, EAST);
                NBTTagCompound config = new NBTTagCompound();
                out.writeToNBT(config);
                config.func_74774_a("logicMode", (byte) LogicMode.OUTPUT.ordinal());
                config.func_74768_a("speed", 1);
                config.func_74768_a("rsout", 15);
                config.func_74774_a("color0", (byte) Color.RED.ordinal());
                out.readFromNBT(config);
                controller.markAsDirty();
                output = (ConnectorTileEntity) tile(world, outputAt);
                source = inventory(world, base);
            }
            int inChest = iron(source);
            PackFactory.check(inChest + held.func_190916_E() == injected,
                    "Logic sensor inventory balance chest=" + inChest + " held=" + held.func_190916_E());
            power = output.getPowerOut(EAST);
            lit = world.func_180495_p(lamp).func_177230_c() == block("minecraft:lit_redstone_lamp");
            boolean expectedOn = stage == 1 || stage == 3;
            boolean colorOn = (logic.getColors() & (1 << Color.RED.ordinal())) != 0;
            boolean correct = power == (expectedOn ? 15 : 0) && lit == expectedOn && colorOn == expectedOn;
            stable = tick >= 20 && correct ? stable + 1 : 0;
            samples++;
            if (stable < 20) return null;
            stable = 0;
            if (stage == 0 || stage == 2) {
                ItemStack input = stage == 0 ? new ItemStack(Items.field_151042_j) : held;
                PackFactory.check(source.insertItem(0, input, false).func_190926_b(), "Logic source refused its real iron input");
                held = ItemStack.field_190927_a;
                injected = 1;
                stage++;
                return null;
            }
            if (stage == 1 || stage == 3) {
                rises++;
                held = source.extractItem(0, 1, false);
                PackFactory.check(held.func_77973_b() == Items.field_151042_j && held.func_190916_E() == 1,
                        "Logic input iron could not be recovered through its native item handler");
                stage++;
                return null;
            }
            long spent = initialFE - controller.getStoredPower();
            PackFactory.check(rises == 2 && held.func_190916_E() == 1 && inChest == 0 && spent > 0,
                    "Logic completion requires two physical rises, retained input and actual FE consumption");
            return "PASS native ITEM sensor iron>0 drove RED condition and actual redstone lamp off/on/off/on/off;"
                    + " rises=" + rises + " final_power=" + power + " final_lamp_lit=" + lit
                    + " retained_iron=" + held.func_190916_E() + " spent_fe=" + spent + " conserved_samples=" + samples;
        }

        @Override String timeout() {
            return "FAIL native logic item/redstone stage=" + stage + " power=" + power + " lamp=" + lit
                    + " rises=" + rises + " samples=" + samples;
        }
    }

    private static final class WirelessEndpoint {
        final BlockPos chest, connector, controllerAt, gap;
        final TileEntityController controller;
        final TileEntityRouter router;
        final TileEntityWirelessRouter wireless;
        final long controllerFE, wirelessFE;

        WirelessEndpoint(WorldServer world, EntityPlayerMP player, BlockPos at, String name, ItemMode mode) {
            chest = at;
            connector = at.func_177972_a(EAST);
            controllerAt = at.func_177982_a(4, 0, -2);
            BlockPos routerAt = at.func_177982_a(8, 0, 0);
            BlockPos wirelessAt = routerAt.func_177982_a(0, 0, -4);
            gap = routerAt.func_177982_a(0, 0, -2);
            place(world, player, chest, "minecraft:chest", null);
            place(world, player, connector, "xnet:connector", CableColor.BLUE);
            for (int x = 2; x <= 6; x++) {
                place(world, player, at.func_177982_a(x, 0, 0), "xnet:netcable", CableColor.BLUE);
            }
            place(world, player, routerAt.func_177972_a(WEST), "xnet:connector", CableColor.BLUE);
            place(world, player, at.func_177982_a(4, 0, -1), "xnet:connector", CableColor.BLUE);
            controller = controller(world, player, controllerAt);
            controllerFE = controller.getStoredPower();
            ChannelInfo channel = channel(controller, "xnet.item", name);
            IConnectorSettings settings = endpoint(world, controller, channel, connector, WEST);
            NBTTagCompound config = new NBTTagCompound();
            settings.writeToNBT(config);
            config.func_74774_a("itemMode", (byte) mode.ordinal());
            settings.readFromNBT(config);
            place(world, player, routerAt, "xnet:router", null);
            router = (TileEntityRouter) tile(world, routerAt);
            place(world, player, routerAt.func_177982_a(0, 0, -1), "xnet:connector", CableColor.ROUTING);
            place(world, player, gap, "xnet:netcable", CableColor.ROUTING);
            place(world, player, routerAt.func_177982_a(0, 0, -3), "xnet:connector", CableColor.ROUTING);
            place(world, player, wirelessAt, "xnet:wireless_router", null);
            wireless = (TileEntityWirelessRouter) tile(world, wirelessAt);
            wireless.setPublicAccess(true);
            PackFactory.check(wireless.givePower(1_000_000, false) > 0, "Wireless router refused native FE input");
            wirelessFE = wireless.getStoredPower();
            place(world, player, wirelessAt.func_177984_a(), "xnet:antenna_base", null);
            place(world, player, wirelessAt.func_177981_b(2), "xnet:antenna", null);
            controller.markAsDirty();
        }

        boolean publish(EntityPlayerMP player, String name) {
            return router.execute(player, TileEntityRouter.CMD_UPDATENAME, TypedMap.builder()
                    .put(TileEntityRouter.PARAM_POS, controllerAt).put(TileEntityRouter.PARAM_CHANNEL, 0)
                    .put(TileEntityRouter.PARAM_NAME, name).build());
        }
    }

    private static final class WirelessRoute extends MachineTrial {
        private static final int BATCH = 3;
        private WirelessEndpoint source, sink;
        private WorldServer world;
        private EntityPlayerMP player;
        private String name;
        private int stage, changedAt, stable, injected, left, received, samples;
        private boolean routed, routeBeforeBreak, routeAfterRestore, published, cleaned;

        WirelessRoute(BlockPos at) { super("xnet/wireless-items-stop-resume", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            this.world = world;
            this.player = player;
            String result;
            try {
                result = advance(tick);
            } catch (RuntimeException | LinkageError failure) {
                cleanup();
                throw failure;
            }
            if (result != null) cleanup();
            return result;
        }

        private String advance(int tick) {
            if (tick == 0) {
                name = "QA wireless iron " + base;
                source = new WirelessEndpoint(world, player, base, name, ItemMode.EXT);
                sink = new WirelessEndpoint(world, player, base.func_177982_a(48, 0, 0), name, ItemMode.INS);
                PackFactory.check(!Objects.equals(topology(world).getNetworkAt(source.controllerAt),
                        topology(world).getNetworkAt(sink.controllerAt)), "Wireless local cable networks are joined");
                PackFactory.check(source.wireless.findRoutingNetwork() != null && sink.wireless.findRoutingNetwork() != null
                        && !Objects.equals(source.wireless.findRoutingNetwork(), sink.wireless.findRoutingNetwork()),
                        "Wireless fixtures must have two separate native routing networks");
                feed();
            }
            left = iron(inventory(world, source.chest));
            received = iron(inventory(world, sink.chest));
            PackFactory.check(left + received == injected,
                    "Wireless item conservation injected=" + injected + " source=" + left + " sink=" + received);
            samples++;
            if (tick < 30) {
                PackFactory.check(left == BATCH && received == 0, "Items moved before wireless channels were published");
                return null;
            }
            if (!published) {
                PackFactory.check(source.publish(player, name) && sink.publish(player, name), "Native wireless publication rejected");
                published = true;
            }
            ConsumerId remote = topology(world).getConsumerAt(sink.connector);
            routed = remote != null && source.controller.getRoutedConnectors(0).containsKey(new SidedConsumer(remote, WEST));
            if (stage == 0) {
                routeBeforeBreak |= routed;
                stable = routeBeforeBreak && left == 0 && received == BATCH ? stable + 1 : 0;
                if (stable < 20) return null;
                PackFactory.check(!source.wireless.inError() && !sink.wireless.inError(), "Native wireless antenna reports an error");
                PackFactory.check(world.func_175698_g(source.gap), "Could not physically break the source routing cable");
                stage = 1;
                changedAt = tick;
                stable = 0;
                return null;
            }
            if (stage == 1) {
                PackFactory.check(left == 0 && received == BATCH, "Delivered batch changed while the physical link was absent");
                if (tick - changedAt < 40 || routed) return null;
                feed();
                stage = 2;
                changedAt = tick;
                return null;
            }
            if (stage == 2) {
                PackFactory.check(!routed && left == BATCH && received == BATCH,
                        "Disconnected wireless route moved the second batch source=" + left + " sink=" + received + " route=" + routed);
                if (tick - changedAt < 40) return null;
                place(world, player, source.gap, "xnet:netcable", CableColor.ROUTING);
                stage = 3;
                changedAt = tick;
                return null;
            }
            routeAfterRestore |= routed;
            stable = routeAfterRestore && left == 0 && received == BATCH * 2 ? stable + 1 : 0;
            if (stable < 20) return null;
            long sourceRadioFE = source.wirelessFE - source.wireless.getStoredPower();
            long sinkRadioFE = sink.wirelessFE - sink.wireless.getStoredPower();
            long sourceControlFE = source.controllerFE - source.controller.getStoredPower();
            long sinkControlFE = sink.controllerFE - sink.controller.getStoredPower();
            PackFactory.check(sourceRadioFE > 0 && sinkRadioFE > 0 && sourceControlFE > 0 && sinkControlFE > 0,
                    "Wireless delivery requires actual FE consumption by both controllers and both radio publishers");
            return "PASS two separate blue cable networks and two separate routing networks moved real iron over tier-1 antennas;"
                    + " first_batch=" + BATCH + " physical_cable_break_held_second_batch_ticks=40"
                    + " native_route_removed=true native_route_restored=" + routeAfterRestore
                    + " final_source=" + left + " final_sink=" + received + " injected=" + injected
                    + " radio_spent_fe=" + sourceRadioFE + "," + sinkRadioFE
                    + " controller_spent_fe=" + sourceControlFE + "," + sinkControlFE + " conserved_samples=" + samples;
        }

        private void feed() {
            PackFactory.check(inventory(world, source.chest).insertItem(0, new ItemStack(Items.field_151042_j, BATCH), false)
                    .func_190926_b(), "Wireless source refused a real iron batch");
            injected += BATCH;
        }

        private void cleanup() {
            if (cleaned) return;
            cleaned = true;
            if (source != null) source.publish(player, "");
            if (sink != null) sink.publish(player, "");
        }

        @Override String timeout() {
            String result = "FAIL native wireless route stage=" + stage + " injected=" + injected + " source=" + left
                    + " sink=" + received + " routed=" + routed + " initial_route=" + routeBeforeBreak
                    + " restored_route=" + routeAfterRestore + " conserved_samples=" + samples;
            cleanup();
            return result;
        }
    }
}
