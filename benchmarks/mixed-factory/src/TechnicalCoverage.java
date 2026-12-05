package qa.flow;

import appeng.api.AEApi;
import appeng.api.definitions.IItemDefinition;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IFluidStorageChannel;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.util.AEColor;
import appeng.api.util.AEPartLocation;
import appeng.me.helpers.MachineSource;
import appeng.parts.p2p.PartP2PTunnel;
import appeng.tile.networking.TileCableBus;
import appeng.tile.storage.TileDrive;
import appeng.util.Platform;
import cofh.thermalexpansion.block.storage.BlockCell;
import cofh.thermalexpansion.block.storage.TileCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import tk.zeitheron.solarflux.block.tile.TileBaseSolar;

final class TechnicalCoverage {
    static final String GROUP = "technical-coverage";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            add(active, origin);
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        return MachineTrial.update(active, world, player, tick, 600, record);
    }

    static void add(List<MachineTrial> trials, BlockPos origin) {
        trials.add(new FluidStorage(origin));
        trials.add(new P2PTransfer(origin.func_177982_a(0, 0, 10), false));
        trials.add(new P2PTransfer(origin.func_177982_a(0, 0, 20), true));
        trials.add(new SolarNetwork(origin.func_177982_a(0, 8, 32)));
    }

    static TileCell emptyCell(WorldServer world, EntityPlayerMP player,
                                      BlockPos at, EnumFacing input) {
        ItemStack stack = BlockCell.cell[0].func_77946_l();
        Block block = Block.func_149634_a(stack.func_77973_b());
        IBlockState state = block.func_176203_a(stack.func_77960_j());
        world.func_180501_a(at, state, 3);
        block.func_180633_a(world, at, state, player, stack);
        TileCell cell = (TileCell) world.func_175625_s(at);
        for (EnumFacing face : EnumFacing.values()) cell.setSide(face.ordinal(), 0);
        cell.setSide(input.ordinal(), 1);
        PackFactory.check(cell.getEnergyStored(input) == 0, "energy load must start empty");
        return cell;
    }

    private static final class FluidStorage extends MachineTrial {
        private TileDrive drive;
        private IGridHost inlet, outlet;
        private int stage;
        private int changedAt;
        private final IFluidStorageChannel channel = AEApi.instance().storage()
                .getStorageChannel(IFluidStorageChannel.class);

        FluidStorage(BlockPos at) { super("ae2/fluid-cell-network", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                NetworkAll.place(world, base, NetworkAll.BLOCKS.controller());
                NetworkAll.place(world, base.func_177982_a(-1, 0, 0), NetworkAll.BLOCKS.energyCellCreative());
                NetworkAll.place(world, base.func_177982_a(1, 0, 0), NetworkAll.BLOCKS.drive());
                NetworkAll.place(world, base.func_177982_a(2, 0, 0), NetworkAll.BLOCKS.fluidIface());
                NetworkAll.place(world, base.func_177982_a(3, 0, 0), NetworkAll.BLOCKS.fluidIface());
                drive = (TileDrive) world.func_175625_s(base.func_177982_a(1, 0, 0));
                inlet = (IGridHost) world.func_175625_s(base.func_177982_a(2, 0, 0));
                outlet = (IGridHost) world.func_175625_s(base.func_177982_a(3, 0, 0));
                ItemStack cell = AEApi.instance().definitions().items().fluidCell1k().maybeStack(1).get();
                PackFactory.check(drive.getInternalInventory().insertItem(0, cell, false).func_190926_b(),
                        "drive rejected native fluid cell");
                return null;
            }
            IGridNode first = NetworkAll.node(inlet), last = NetworkAll.node(outlet);
            if (tick < 40 || first == null || last == null || !first.isActive() || !last.isActive()) return null;
            IGrid grid = first.getGrid();
            PackFactory.check(grid == last.getGrid() && grid == NetworkAll.node(drive).getGrid(),
                    "fluid endpoints and drive are not in one ME grid");
            IStorageGrid storage = grid.getCache(IStorageGrid.class);
            IMEMonitor<IAEFluidStack> inventory = storage.getInventory(channel);
            IEnergyGrid energy = grid.getCache(IEnergyGrid.class);
            MachineSource source = new MachineSource((IActionHost) inlet);
            MachineSource target = new MachineSource((IActionHost) outlet);
            IAEFluidStack water = channel.createStack(new FluidStack(FluidRegistry.WATER, 1000));
            IAEFluidStack lava = channel.createStack(new FluidStack(FluidRegistry.LAVA, 1000));
            if (stage == 0) {
                PackFactory.check(inventory.extractItems(water, appeng.api.config.Actionable.SIMULATE, source) == null
                        && inventory.extractItems(lava, appeng.api.config.Actionable.SIMULATE, source) == null,
                        "fluid network must start empty");
                PackFactory.check(Platform.poweredInsert(energy, inventory, water, source) == null
                        && Platform.poweredInsert(energy, inventory, lava, source) == null,
                        "fluid cell did not accept water and lava");
                stage = 1;
                changedAt = tick;
                return null;
            }
            if (tick - changedAt < 20) return null;
            IAEFluidStack foundWater = inventory.extractItems(water,
                    appeng.api.config.Actionable.SIMULATE, target);
            IAEFluidStack foundLava = inventory.extractItems(lava,
                    appeng.api.config.Actionable.SIMULATE, target);
            PackFactory.check(foundWater != null && foundWater.getStackSize() == 1000
                    && foundLava != null && foundLava.getStackSize() == 1000,
                    "remote endpoint fluid balance mismatch");
            IAEFluidStack drainedWater = Platform.poweredExtraction(energy, inventory, water, target);
            IAEFluidStack drainedLava = Platform.poweredExtraction(energy, inventory, lava, target);
            PackFactory.check(drainedWater != null && drainedWater.getStackSize() == 1000
                    && drainedLava != null && drainedLava.getStackSize() == 1000
                    && inventory.extractItems(water, appeng.api.config.Actionable.SIMULATE, source) == null
                    && inventory.extractItems(lava, appeng.api.config.Actionable.SIMULATE, source) == null,
                    "powered extraction duplicated or lost stored fluid");
            return "PASS native 1k fluid cell stored water=1000mB lava=1000mB; powered insertion and remote"
                    + " extraction through two active fluid-interface nodes; final balances=0 normalTicks="
                    + (tick - changedAt);
        }
    }

    private static final class P2PTransfer extends MachineTrial {
        private final boolean energy;
        private TileCableBus firstHost, lastHost;
        private TileCell load;
        private IItemHandler chest;
        private int linkedAt = -1;
        private short frequency;

        P2PTransfer(BlockPos at, boolean energy) {
            super("ae2/p2p-" + (energy ? "fe" : "items"), at);
            this.energy = energy;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                NetworkAll.place(world, base.func_177982_a(-1, 0, 0), NetworkAll.BLOCKS.controller());
                NetworkAll.place(world, base.func_177982_a(-2, 0, 0), NetworkAll.BLOCKS.energyCellCreative());
                for (int x = 0; x <= 6; x++) {
                    BlockPos at = base.func_177982_a(x, 0, 0);
                    NetworkAll.place(world, at, NetworkAll.BLOCKS.multiPart());
                    TileCableBus host = (TileCableBus) world.func_175625_s(at);
                    PackFactory.check(host.addPart(AEApi.instance().definitions().parts().cableGlass()
                            .stack(AEColor.TRANSPARENT, 1), AEPartLocation.INTERNAL, player,
                            EnumHand.MAIN_HAND) != null, "native host rejected glass cable");
                    if (x == 0) firstHost = host;
                    if (x == 6) lastHost = host;
                }
                IItemDefinition definition = energy ? AEApi.instance().definitions().parts().p2PTunnelFE()
                        : AEApi.instance().definitions().parts().p2PTunnelItems();
                ItemStack tunnel = definition.maybeStack(1).get();
                PackFactory.check(firstHost.addPart(tunnel.func_77946_l(), AEPartLocation.NORTH,
                        player, EnumHand.MAIN_HAND) != null && lastHost.addPart(tunnel,
                        AEPartLocation.NORTH, player, EnumHand.MAIN_HAND) != null,
                        "native host rejected P2P parts");
                BlockPos destination = base.func_177982_a(6, 0, -1);
                if (energy) load = emptyCell(world, player, destination, EnumFacing.SOUTH);
                else {
                    world.func_180501_a(destination, Blocks.field_150486_ae.func_176223_P(), 3);
                    chest = PackFactory.cap(world, destination,
                            CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.SOUTH);
                    PackFactory.check(PackFactory.items(chest) == 0, "destination chest must start empty");
                }
                return null;
            }
            PartP2PTunnel<?> input = (PartP2PTunnel<?>) firstHost.getPart(AEPartLocation.NORTH);
            PartP2PTunnel<?> output = (PartP2PTunnel<?>) lastHost.getPart(AEPartLocation.NORTH);
            if (tick < 40 || input.getGridNode() == null || output.getGridNode() == null
                    || !input.getGridNode().isActive() || !output.getGridNode().isActive()) return null;
            if (linkedAt < 0) {
                if (energy) {
                    IEnergyStorage handler = Objects.requireNonNull(input.getCapability(CapabilityEnergy.ENERGY));
                    PackFactory.check(handler.receiveEnergy(512, true) == 0,
                            "unpaired FE tunnel unexpectedly reached an output");
                } else {
                    IItemHandler handler = Objects.requireNonNull(input.getCapability(
                            CapabilityItemHandler.ITEM_HANDLER_CAPABILITY));
                    ItemStack remainder = ItemHandlerHelper.insertItemStacked(handler,
                            new ItemStack(Items.field_151045_i, 7), true);
                    PackFactory.check(remainder.func_190916_E() == 7,
                            "unpaired item tunnel unexpectedly reached an output");
                }
                ItemStack held = player.func_184586_b(EnumHand.MAIN_HAND);
                boolean sneaking = player.func_70093_af();
                try {
                    player.func_184611_a(EnumHand.MAIN_HAND,
                            AEApi.instance().definitions().items().memoryCard().maybeStack(1).get());
                    player.func_70095_a(true);
                    PackFactory.check(input.onPartShiftActivate(player, EnumHand.MAIN_HAND, Vec3d.field_186680_a),
                            "native memory card did not save input frequency");
                    player.func_70095_a(false);
                    PackFactory.check(output.onPartActivate(player, EnumHand.MAIN_HAND, Vec3d.field_186680_a),
                            "native memory card did not configure output");
                } finally {
                    player.func_184611_a(EnumHand.MAIN_HAND, held);
                    player.func_70095_a(sneaking);
                }
                frequency = input.getFrequency();
                linkedAt = tick;
                return null;
            }
            if (tick - linkedAt < 20) return null;
            PackFactory.check(frequency != 0 && !input.isOutput() && output.isOutput()
                    && output.getFrequency() == frequency && output.getInput() == input,
                    "native P2P frequency or direction pairing failed");
            if (energy) {
                IEnergyStorage handler = Objects.requireNonNull(input.getCapability(CapabilityEnergy.ENERGY));
                int sent = handler.receiveEnergy(512, false);
                int received = load.getEnergyStored(EnumFacing.SOUTH);
                PackFactory.check(sent > 0 && received == sent,
                        "P2P FE accepted=" + sent + " but destination=" + received);
                return "PASS native memory card paired frequency=" + frequency
                        + " unpaired_simulation=0 FE_sent=" + sent + " destination_FE=" + received
                        + " endpoint_distance=6 normalTicks=" + (tick - linkedAt);
            }
            IItemHandler handler = Objects.requireNonNull(input.getCapability(
                    CapabilityItemHandler.ITEM_HANDLER_CAPABILITY));
            ItemStack remainder = ItemHandlerHelper.insertItemStacked(handler,
                    new ItemStack(Items.field_151045_i, 7), false);
            PackFactory.check(remainder.func_190926_b() && PackFactory.items(chest) == 7,
                    "P2P item destination count mismatch");
            ItemStack removed = handler.extractItem(0, 7, false);
            PackFactory.check(removed.func_190916_E() == 7 && PackFactory.items(chest) == 0,
                    "P2P reverse extraction did not empty the remote chest");
            return "PASS native memory card paired frequency=" + frequency
                    + " unpaired_simulation_remainder=7 diamonds_sent=7 remote_extracted=7 destination_final=0"
                    + " endpoint_distance=6 normalTicks=" + (tick - linkedAt);
        }

        @Override String timeout() {
            return "FAIL P2P did not reach active linked transfer, linkedAt=" + linkedAt + " frequency=" + frequency;
        }
    }

    private static final class SolarNetwork extends MachineTrial {
        private Block panel;
        private TileBaseSolar source, remote;
        private TileCell load;
        private WorldServer environment;
        private long time;
        private String daylight;
        private boolean rain, thunder;
        private float rainStrength, thunderStrength;
        private boolean saved;
        private int linkedAt = -1;
        private long peakGeneration;

        SolarNetwork(BlockPos at) { super("solarflux/shaded-panel-network", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            try {
                return observe(world, player, tick);
            } catch (RuntimeException | LinkageError error) {
                restore();
                throw error;
            }
        }

        private String observe(WorldServer world, EntityPlayerMP player, int tick) {
            BlockPos target = base.func_177982_a(1, 0, 0);
            if (tick == 0) {
                environment = world;
                time = world.func_72820_D();
                daylight = world.func_82736_K().func_82767_a("doDaylightCycle");
                WorldInfo info = world.func_72912_H();
                rain = info.func_76059_o();
                thunder = info.func_76061_m();
                rainStrength = world.func_72867_j(1.0F);
                thunderStrength = world.func_72819_i(1.0F);
                saved = true;
                world.func_82736_K().func_82764_b("doDaylightCycle", "false");
                world.func_72877_b(6000);
                info.func_76084_b(false);
                info.func_76069_a(false);
                world.func_72894_k(0);
                world.func_147442_i(0);
                world.func_72966_v();
                panel = ForgeRegistries.BLOCKS.getValuesCollection().stream()
                        .filter(block -> block.getRegistryName() != null
                                && block.getRegistryName().toString().startsWith("solarflux:"))
                        .sorted(Comparator.comparing(block -> block.getRegistryName().toString()))
                        .filter(block -> block.createTileEntity(world, block.func_176223_P()) instanceof TileBaseSolar)
                        .findFirst().orElseThrow(() -> new IllegalStateException("no registered Solar Flux panel"));
                world.func_180501_a(target.func_177982_a(0, 1, 0), Blocks.field_150348_b.func_176223_P(), 3);
                world.func_180501_a(target, panel.func_176223_P(), 3);
                remote = (TileBaseSolar) world.func_175625_s(target);
                load = emptyCell(world, player, target.func_177982_a(0, -1, 0), EnumFacing.UP);
                PackFactory.check(remote.getEnergyStored() == 0, "shaded panel must start empty");
                return null;
            }
            PackFactory.check(remote.currentGeneration == 0,
                    "shaded endpoint generated its own FE=" + remote.currentGeneration);
            if (tick < 40) return null;
            if (linkedAt < 0) {
                PackFactory.check(!remote.doesSeeSky() && remote.getEnergyStored() == 0
                        && load.getEnergyStored(EnumFacing.UP) == 0, "isolated shaded endpoint gained energy");
                world.func_180501_a(base, panel.func_176223_P(), 3);
                source = (TileBaseSolar) world.func_175625_s(base);
                PackFactory.check(source.getEnergyStored() == 0, "exposed panel must start empty");
                linkedAt = tick;
                return null;
            }
            peakGeneration = Math.max(peakGeneration, source.currentGeneration);
            int received = load.getEnergyStored(EnumFacing.UP);
            if (tick - linkedAt < 40 || received < 32 || peakGeneration <= 0) return null;
            PackFactory.check(!remote.doesSeeSky() && source.doesSeeSky(), "solar sky isolation failed");
            String result = "PASS panel=" + panel.getRegistryName() + " isolated_shaded_generation=0"
                    + " exposed_peak_generation=" + peakGeneration + " shaded_generation=0"
                    + " downstream_load_FE=" + received + " normalTicks=" + (tick - linkedAt);
            restore();
            return result;
        }

        private void restore() {
            if (!saved) return;
            environment.func_72877_b(time);
            environment.func_82736_K().func_82764_b("doDaylightCycle", daylight);
            environment.func_72912_H().func_76084_b(rain);
            environment.func_72912_H().func_76069_a(thunder);
            environment.func_72894_k(rainStrength);
            environment.func_147442_i(thunderStrength);
            environment.func_72966_v();
            saved = false;
        }

        @Override String timeout() {
            try {
                return "FAIL solar linkedAt=" + linkedAt + " exposed_peak_generation=" + peakGeneration
                        + " shaded_generation=" + (remote == null ? -1 : remote.currentGeneration)
                        + " downstream_load_FE=" + (load == null ? -1 : load.getEnergyStored(EnumFacing.UP));
            } finally {
                restore();
            }
        }
    }
}
