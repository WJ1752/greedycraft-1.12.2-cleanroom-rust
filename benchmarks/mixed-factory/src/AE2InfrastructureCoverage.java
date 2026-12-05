package qa.flow;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.definitions.IBlockDefinition;
import appeng.api.features.IWirelessTermHandler;
import appeng.api.implementations.items.IAEItemPowerStorage;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.parts.IPart;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IFluidStorageChannel;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.util.AEColor;
import appeng.api.util.AEPartLocation;
import appeng.container.implementations.ContainerWirelessTerm;
import appeng.helpers.InventoryAction;
import appeng.helpers.WirelessTerminalGuiObject;
import appeng.me.helpers.MachineSource;
import appeng.tile.grid.AENetworkTile;
import appeng.tile.misc.TileSecurityStation;
import appeng.tile.networking.TileCableBus;
import appeng.tile.networking.TileWireless;
import appeng.tile.storage.TileDrive;
import appeng.util.Platform;
import cofh.thermalexpansion.block.machine.BlockMachine;
import cofh.thermalexpansion.block.machine.TileCrucible;
import cofh.thermalexpansion.util.managers.machine.CrucibleManager;
import cofh.thermalexpansion.util.managers.machine.CrucibleManager.CrucibleRecipe;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import thaumcraft.api.aspects.Aspect;
import thaumcraft.api.aspects.AspectList;
import thaumcraft.common.tiles.crafting.TileInfusionMatrix;
import thaumcraft.common.tiles.essentia.TileJarFillable;
import thaumicenergistics.api.ThEApi;
import thaumicenergistics.api.storage.IAEEssentiaStack;
import thaumicenergistics.api.storage.IEssentiaStorageChannel;
import thaumicenergistics.tile.TileInfusionProvider;
import thaumicenergistics.util.AEUtil;
import xyz.phanta.ae2fc.init.FcBlocks;
import xyz.phanta.ae2fc.init.FcItems;
import xyz.phanta.ae2fc.item.ItemFluidDrop;
import xyz.phanta.ae2fc.tile.TileDualInterface;
import xyz.phanta.ae2fc.util.DensePatternDetails;

final class AE2InfrastructureCoverage {
    static final String GROUP = "ae2-infrastructure";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new WirelessExtraction(origin));
            active.add(new FluidCrafting(origin.func_177982_a(24, 0, 0)));
            active.add(new EssentiaInfusion(origin.func_177982_a(0, 8, 48)));
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        return MachineTrial.update(active, world, player, tick, 2400, record);
    }

    private static TileEntity place(WorldServer world, EntityPlayerMP player, BlockPos at, Block block) {
        PackFactory.check(block != null && block.getRegistryName() != null
                && ForgeRegistries.BLOCKS.getValue(block.getRegistryName()) == block,
                "AE infrastructure fixture block is absent from the native registry");
        IBlockState state = block.func_176223_P();
        world.func_180501_a(at, state, 3);
        block.func_180633_a(world, at, state, player, new ItemStack(block));
        TileEntity tile = world.func_175625_s(at);
        if (tile instanceof AENetworkTile) ((AENetworkTile) tile).getProxy().setOwner(player);
        return tile;
    }

    private static TileEntity place(WorldServer world, EntityPlayerMP player, BlockPos at,
                                    IBlockDefinition definition) {
        PackFactory.check(definition.maybeBlock().isPresent(), "Required AE block definition is disabled");
        return place(world, player, at, definition.maybeBlock().get());
    }

    private static TileDrive network(WorldServer world, EntityPlayerMP player, BlockPos at) {
        place(world, player, at, NetworkAll.BLOCKS.controller());
        place(world, player, at.func_177982_a(-1, 0, 0), NetworkAll.BLOCKS.energyCellCreative());
        return (TileDrive) place(world, player, at.func_177982_a(1, 0, 0), NetworkAll.BLOCKS.drive());
    }

    private static void cell(TileDrive drive, int slot, ItemStack stack) {
        PackFactory.check(!stack.func_190926_b()
                && drive.getInternalInventory().insertItem(slot, stack, false).func_190926_b(),
                "ME drive rejected the registered storage cell");
    }

    private static TileCableBus cable(WorldServer world, EntityPlayerMP player, BlockPos at, boolean dense) {
        TileEntity existing = world.func_175625_s(at);
        if (existing instanceof TileCableBus) return (TileCableBus) existing;
        TileCableBus host = (TileCableBus) place(world, player, at, NetworkAll.BLOCKS.multiPart());
        ItemStack stack = dense ? AEApi.instance().definitions().parts().cableDenseCovered()
                .stack(AEColor.TRANSPARENT, 1) : AEApi.instance().definitions().parts().cableGlass()
                .stack(AEColor.TRANSPARENT, 1);
        PackFactory.check(host.addPart(stack, AEPartLocation.INTERNAL, player, EnumHand.MAIN_HAND) != null,
                "ME cable host rejected its registered cable");
        return host;
    }

    private static IPart part(TileCableBus host, EntityPlayerMP player, AEPartLocation side, ItemStack stack) {
        PackFactory.check(!stack.func_190926_b()
                && host.addPart(stack, side, player, EnumHand.MAIN_HAND) != null,
                "ME cable host rejected a registered infrastructure part");
        IPart part = host.getPart(side);
        PackFactory.check(part != null, "Native part placement did not retain the part");
        return part;
    }

    private static IGrid grid(TileDrive drive) {
        IGridNode node = NetworkAll.node(drive);
        PackFactory.check(node != null && node.isActive(), "ME storage drive has no active native grid");
        return node.getGrid();
    }

    private static long itemCount(IMEMonitor<IAEItemStack> inventory, ItemStack item) {
        IAEItemStack stack = inventory.getStorageList().findPrecise(NetworkAll.ITEMS.createStack(item));
        return stack == null ? 0 : stack.getStackSize();
    }

    private static final class WirelessExtraction extends MachineTrial {
        private TileDrive drive;
        private TileSecurityStation security;
        private TileWireless accessPoint;
        private ItemStack terminal;

        WirelessExtraction(BlockPos at) { super("ae2/wireless-terminal-extract", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (!AEApi.instance().definitions().items().wirelessTerminal().maybeStack(1).isPresent())
                    return "UNTESTED native wirelessTerminal definition has no registered stack";
                terminal = AEApi.instance().definitions().items().wirelessTerminal().maybeStack(1).get();
                drive = network(world, player, base);
                cell(drive, 0, AEApi.instance().definitions().items().cell1k().maybeStack(1).get());
                security = (TileSecurityStation) place(world, player, base.func_177982_a(0, 0, -1),
                        NetworkAll.BLOCKS.securityStation());
                accessPoint = (TileWireless) place(world, player, base.func_177982_a(0, 0, 1),
                        NetworkAll.BLOCKS.wirelessAccessPoint());
                accessPoint.setOrientation(EnumFacing.SOUTH, EnumFacing.UP);
                return null;
            }
            if (tick < 80 || !accessPoint.isActive()) return null;
            IGrid grid = grid(drive);
            PackFactory.check(NetworkAll.node(accessPoint).getGrid() == grid
                    && NetworkAll.node(security).getGrid() == grid && security.isPowered(),
                    "Wireless access point, security station and drive did not form one powered grid");
            PackFactory.check(AEApi.instance().registries().locatable()
                    .getLocatableBy(security.getSecurityKey()) == security,
                    "Security station is absent from the native wireless locatable registry");
            IWirelessTermHandler handler = AEApi.instance().registries().wireless()
                    .getWirelessTerminalHandler(terminal);
            PackFactory.check(handler != null && terminal.func_77973_b() instanceof IAEItemPowerStorage,
                    "Registered terminal has no native wireless handler or battery API");
            IAEItemPowerStorage battery = (IAEItemPowerStorage) terminal.func_77973_b();
            battery.injectAEPower(terminal, 1024, Actionable.MODULATE);
            handler.setEncryptionKey(terminal, Long.toString(security.getSecurityKey()), "");
            PackFactory.check(Long.toString(security.getSecurityKey()).equals(handler.getEncryptionKey(terminal)),
                    "Native terminal binding did not retain the security key");
            IMEMonitor<IAEItemStack> inventory = NetworkAll.inventory(grid);
            MachineSource source = new MachineSource(drive);
            IEnergyGrid power = grid.getCache(IEnergyGrid.class);
            ItemStack iron = new ItemStack(Items.field_151042_j, 9);
            PackFactory.check(itemCount(inventory, iron) == 0
                    && Platform.poweredInsert(power, inventory, NetworkAll.ITEMS.createStack(iron), source) == null,
                    "Wireless fixture could not insert its nine real iron ingots into the ME cell");
            double x = player.field_70165_t, y = player.field_70163_u, z = player.field_70161_v;
            boolean creative = player.field_71075_bZ.field_75098_d;
            ItemStack previousSlot = player.field_71071_by.func_70301_a(0);
            ItemStack previousCursor = player.field_71071_by.func_70445_o();
            ContainerWirelessTerm container = null;
            try {
                player.field_71075_bZ.field_75098_d = false;
                player.field_71071_by.func_70299_a(0, terminal);
                player.field_71071_by.func_70437_b(ItemStack.field_190927_a);
                BlockPos ap = accessPoint.func_174877_v();
                player.func_70107_b(ap.func_177958_n() + 2.0, ap.func_177956_o(), ap.func_177952_p());
                WirelessTerminalGuiObject wireless = new WirelessTerminalGuiObject(handler, terminal, player,
                        world, 0, 0, 0);
                PackFactory.check(wireless.rangeCheck() && wireless.getActionableNode() != null
                        && wireless.getActionableNode().getGrid() == grid,
                        "Bound terminal could not reach the real active access point");
                container = new ContainerWirelessTerm(player.field_71071_by, wireless);
                container.func_75142_b();
                PackFactory.check(container.isValidContainer(), "Native wireless container rejected its charged terminal");
                double before = battery.getAECurrentPower(terminal);
                container.setTargetStack(NetworkAll.ITEMS.createStack(iron));
                container.doAction(player, InventoryAction.PICKUP_OR_SET_DOWN, -1, 0L);
                ItemStack extracted = player.field_71071_by.func_70445_o();
                PackFactory.check(MagicAll.same(extracted, iron) && extracted.func_190916_E() == 9
                        && itemCount(inventory, iron) == 0,
                        "Actual wireless container request did not move nine ME ingots to the player cursor");
                container.doAction(player, InventoryAction.PICKUP_OR_SET_DOWN, -1, 0L);
                PackFactory.check(player.field_71071_by.func_70445_o().func_190926_b()
                        && itemCount(inventory, iron) == 9,
                        "Actual wireless container return did not conserve the nine extracted ingots");
                double spent = before - battery.getAECurrentPower(terminal);
                PackFactory.check(spent > 0, "Wireless extraction and reinsertion consumed no terminal battery power");
                player.func_70107_b(ap.func_177958_n() + accessPoint.getRange() + 4,
                        ap.func_177956_o(), ap.func_177952_p());
                PackFactory.check(!wireless.rangeCheck(), "Native wireless range check accepted an out-of-range terminal");
                container.func_75142_b();
                PackFactory.check(!container.isValidContainer(),
                        "Native wireless container remained valid after leaving access point range");
                return "PASS registered=" + terminal.func_77973_b().getRegistryName()
                        + " native security binding/access point/container; requested and extracted iron=9 to cursor;"
                        + " native return restored ME=9 cursor=0; terminal_AE_spent=" + spent
                        + "; out-of-range access rejected";
            } finally {
                player.field_71071_by.func_70437_b(ItemStack.field_190927_a);
                if (container != null) container.func_75134_a(player);
                player.field_71071_by.func_70299_a(0, previousSlot);
                player.field_71071_by.func_70437_b(previousCursor);
                player.field_71075_bZ.field_75098_d = creative;
                player.func_70107_b(x, y, z);
            }
        }

        @Override String timeout() { return "FAIL native wireless access point never became active"; }
    }

    private static final class FluidCrafting extends MachineTrial {
        private final IFluidStorageChannel channel = AEApi.instance().storage()
                .getStorageChannel(IFluidStorageChannel.class);
        private TileDrive drive;
        private TileDualInterface iface;
        private TileCrucible machine;
        private IPart importer;
        private IEnergyStorage energyInput;
        private CrucibleRecipe recipe;
        private ItemStack input;
        private FluidStack output;
        private Future<ICraftingJob> planning;
        private ICraftingLink link;
        private int charged, balanceChecks, stable;
        private boolean planned;

        FluidCrafting(BlockPos at) { super("ae2fc/fluid-crafting-cpu", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) throws Exception {
            try {
                return advance(world, player, tick);
            } catch (Exception | LinkageError failure) {
                cancel();
                throw failure;
            }
        }

        private String advance(WorldServer world, EntityPlayerMP player, int tick) throws Exception {
            if (tick == 0) {
                PackFactory.check(FcBlocks.DUAL_INTERFACE != null && FcBlocks.FLUID_DISCRETIZER != null
                        && FcItems.DENSE_ENCODED_PATTERN != null,
                        "AE2FC native fluid crafting provider or dense pattern was not registered");
                recipe = Arrays.stream(CrucibleManager.getRecipeList())
                        .filter(candidate -> candidate.getOutput() != null
                                && candidate.getOutput().getFluid() == FluidRegistry.WATER
                                && candidate.getOutput().amount > 0 && candidate.getOutput().amount <= 8000
                                && !candidate.getInput().func_190926_b() && candidate.getInput().func_190916_E() <= 64
                                && candidate.getEnergy() > 0 && candidate.getEnergy() <= 24000)
                        .min(Comparator.comparingInt(CrucibleRecipe::getEnergy)
                                .thenComparing(candidate -> candidate.getInput().func_77973_b().getRegistryName().toString())
                                .thenComparingInt(candidate -> candidate.getInput().func_77960_j())).orElse(null);
                if (recipe == null) return "UNTESTED registered CrucibleManager has no bounded water-producing recipe";
                input = recipe.getInput().func_77946_l();
                output = recipe.getOutput().copy();
                drive = network(world, player, base);
                cell(drive, 0, AEApi.instance().definitions().items().cell1k().maybeStack(1).get());
                cell(drive, 1, AEApi.instance().definitions().items().fluidCell1k().maybeStack(1).get());
                place(world, player, base.func_177982_a(0, 0, 1), NetworkAll.BLOCKS.craftingStorage1k());
                place(world, player, base.func_177982_a(0, 0, 2), NetworkAll.BLOCKS.craftingAccelerator());
                place(world, player, base.func_177982_a(1, 0, 1), FcBlocks.FLUID_DISCRETIZER);
                iface = (TileDualInterface) place(world, player, base.func_177982_a(2, 0, 0), FcBlocks.DUAL_INTERFACE);
                // setSide receives the clicked face, so the interface's forward
                // target is the opposite direction. Keep WEST for the ME side
                // and point the fluid interface toward the crucible at EAST.
                iface.setSide(EnumFacing.WEST);
                ItemStack machineStack = BlockMachine.machineCrucible.func_77946_l();
                Block block = Block.func_149634_a(machineStack.func_77973_b());
                PackFactory.check(ForgeRegistries.BLOCKS.getValue(block.getRegistryName()) == block,
                        "Native Thermal crucible block is not registered");
                BlockPos machineAt = base.func_177982_a(3, 0, 0);
                IBlockState state = block.func_176203_a(machineStack.func_77960_j());
                world.func_180501_a(machineAt, state, 3);
                block.func_180633_a(world, machineAt, state, player, machineStack);
                machine = (TileCrucible) world.func_175625_s(machineAt);
                machine.setFacing(EnumFacing.NORTH.ordinal(), false);
                machine.resetSides();
                machine.setSide(EnumFacing.WEST.ordinal(), 1);
                machine.setSide(EnumFacing.UP.ordinal(), 2);
                energyInput = machine.getCapability(CapabilityEnergy.ENERGY, EnumFacing.SOUTH);
                PackFactory.check(energyInput != null && energyInput.canReceive()
                        && machine.getEnergyStored(EnumFacing.SOUTH) == 0 && machine.getTank().getFluidAmount() == 0,
                        "Native fluid crafting machine did not start empty with an FE input");
                cable(world, player, base.func_177982_a(2, 1, 0), false);
                importer = part(cable(world, player, base.func_177982_a(3, 1, 0), false), player,
                        AEPartLocation.DOWN, AEApi.instance().definitions().parts().fluidImportBus().maybeStack(1).get());
                return null;
            }
            if (charged < recipe.getEnergy() + 1000)
                charged += energyInput.receiveEnergy(recipe.getEnergy() + 1000 - charged, false);
            int stored = machine.getEnergyStored(EnumFacing.SOUTH);
            PackFactory.check(stored >= 0 && stored <= charged, "Thermal crucible energy exceeded actual accepted FE");
            balanceChecks++;
            if (tick < 100) return null;
            IGrid grid = grid(drive);
            IMEMonitor<IAEItemStack> items = NetworkAll.inventory(grid);
            IMEMonitor<IAEFluidStack> fluids = ((IStorageGrid) grid.getCache(IStorageGrid.class)).getInventory(channel);
            MachineSource source = new MachineSource(drive);
            ICraftingGrid crafting = grid.getCache(ICraftingGrid.class);
            if (!planned) {
                PackFactory.check(NetworkAll.node(iface).isActive() && NetworkAll.node(iface).getGrid() == grid
                        && importer.getGridNode() != null && importer.getGridNode().isActive()
                        && importer.getGridNode().getGrid() == grid,
                        "Fluid pattern provider/import bus are not active on the CPU storage grid");
                PackFactory.check(itemCount(items, input) == 0 && fluidCount(fluids) == 0,
                        "Fluid crafting fixture contains a pre-existing ingredient or product");
                PackFactory.check(Platform.poweredInsert((IEnergyGrid) grid.getCache(IEnergyGrid.class), items,
                        NetworkAll.ITEMS.createStack(input), source) == null,
                        "ME cell rejected the real registered crucible ingredient");
                DensePatternDetails pattern = new DensePatternDetails(new ItemStack(FcItems.DENSE_ENCODED_PATTERN));
                PackFactory.check(pattern.setInputs(new IAEItemStack[]{NetworkAll.ITEMS.createStack(input)})
                        && pattern.setOutputs(new IAEItemStack[]{ItemFluidDrop.newAeStack(output)}),
                        "AE2FC rejected native fluid processing pattern inputs or outputs");
                PackFactory.check(iface.getInventoryByName("patterns").insertItem(0,
                        pattern.writeToStack(), false).func_190926_b(), "Dual interface rejected the encoded fluid pattern");
                planned = true;
                return null;
            }
            if (planning == null && link == null && tick >= 140) {
                IAEItemStack target = ItemFluidDrop.newAeStack(output);
                PackFactory.check(crafting.getCraftingFor(target, null, 0, world).size() > 0
                        && !crafting.getCpus().isEmpty(), "Native crafting grid did not expose a fluid output pattern and CPU");
                planning = crafting.beginCraftingJob(world, grid, source, target, null);
            }
            if (planning != null && link == null && planning.isDone()) {
                ICraftingJob job = planning.get();
                PackFactory.check(!job.isSimulation(), "Native fluid crafting planner reported missing ingredients");
                link = crafting.submitJob(job, null, null, false, source);
                PackFactory.check(link != null, "Native CPU refused the planned fluid crafting job");
            }
            long fluid = fluidCount(fluids);
            PackFactory.check(fluid >= 0 && fluid <= output.amount && machine.getTank().getFluidAmount() <= output.amount,
                    "Fluid crafting produced more liquid than its one registered recipe");
            if (link == null) return null;
            PackFactory.check(!link.isCanceled(), "Native fluid crafting CPU job was canceled");
            boolean complete = link.isDone() && fluid == output.amount && itemCount(items, input) == 0
                    && machine.func_70301_a(0).func_190926_b() && machine.getTank().getFluidAmount() == 0;
            stable = complete ? stable + 1 : 0;
            if (stable < 20) return null;
            int spent = charged - stored;
            PackFactory.check(spent > 0, "Fluid CPU job completed without the real machine consuming FE");
            return "PASS native AE2FC dense pattern/discretizer/CPU -> dual interface -> Thermal crucible -> fluid import bus; "
                    + input + " consumed; " + output.getFluid().getName() + "=" + fluid
                    + "mB in native ME fluid cell; CPU done; machine_input=0 machine_tank=0 FE_accepted="
                    + charged + " FE_spent=" + spent + " native_recipe_FE=" + recipe.getEnergy()
                    + " energy_samples=" + balanceChecks + " stable_ticks=" + stable;
        }

        private long fluidCount(IMEMonitor<IAEFluidStack> fluids) {
            IAEFluidStack found = fluids.getStorageList().findPrecise(channel.createStack(output));
            return found == null ? 0 : found.getStackSize();
        }

        private void cancel() {
            if (link != null && !link.isDone()) link.cancel();
            if (planning != null && !planning.isDone()) planning.cancel(false);
        }

        @Override String timeout() {
            String result = "FAIL fluid crafting timed out planned=" + planned + " submitted=" + (link != null)
                    + " CPU_done=" + (link != null && link.isDone()) + " charged_FE=" + charged;
            cancel();
            return result;
        }
    }

    private static final class EssentiaInfusion extends MachineTrial {
        private static final int[][] JAR_OFFSETS = {{3, 0}, {-3, 0}, {0, 3}, {0, -3},
                {3, 3}, {-3, -3}, {3, -3}, {-3, 3}};
        private final IEssentiaStorageChannel channel = AEApi.instance().storage()
                .getStorageChannel(IEssentiaStorageChannel.class);
        private final List<TileJarFillable> jars = new ArrayList<>();
        private final List<IPart> importers = new ArrayList<>();
        private final Map<Aspect, Integer> initial = new LinkedHashMap<>();
        private final Map<Aspect, Long> previous = new LinkedHashMap<>();
        private MachineTrial altar;
        private TileDrive drive;
        private TileInfusionProvider provider;
        private TileInfusionMatrix matrix;
        private AspectList demand;
        private int startedAt = -1, samples;

        EssentiaInfusion(BlockPos at) { super("thaumicenergistics/essentia-infusion-provider", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) throws Exception {
            if (tick == 0) {
                List<MachineTrial> existing = new ArrayList<>();
                AdditionalAltars.add(existing, base.func_177982_a(0, -16, -27));
                altar = existing.stream().filter(trial -> "thaumcraft:infusion_altar".equals(trial.id))
                        .findFirst().orElseThrow(() -> new IllegalStateException("Existing native infusion fixture is absent"));
                String result = altar.step(world, player, 0);
                if (result != null) return result;
                matrix = (TileInfusionMatrix) world.func_175625_s(base);
                BlockPos networkAt = base.func_177982_a(8, 1, 0);
                place(world, player, networkAt, NetworkAll.BLOCKS.controller());
                place(world, player, networkAt.func_177982_a(0, 0, -1), NetworkAll.BLOCKS.energyCellCreative());
                drive = (TileDrive) place(world, player, networkAt.func_177982_a(1, 0, 0), NetworkAll.BLOCKS.drive());
                cell(drive, 0, ThEApi.instance().items().essentiaCell1k().maybeStack(1).get());
                // Dense overhead branches carry the registered imports and provider without an eight-channel trunk limit.
                for (int x = -3; x <= 7; x++) cable(world, player, base.func_177982_a(x, 1, 0), true);
                for (int[] offset : JAR_OFFSETS) {
                    TileEntity tile = world.func_175625_s(base.func_177982_a(offset[0], -1, offset[1]));
                    if (!(tile instanceof TileJarFillable) || ((TileJarFillable) tile).amount <= 0) continue;
                    TileJarFillable jar = (TileJarFillable) tile;
                    AspectList contents = jar.getAspects();
                    PackFactory.check(contents.size() == 1, "Existing infusion fixture jar has ambiguous essentia");
                    Aspect aspect = contents.getAspects()[0];
                    initial.put(aspect, initial.getOrDefault(aspect, 0) + contents.getAmount(aspect));
                    jars.add(jar);
                    for (int z = Math.min(0, offset[1]); z <= Math.max(0, offset[1]); z++)
                        cable(world, player, base.func_177982_a(offset[0], 1, z), true);
                    TileCableBus host = cable(world, player, base.func_177982_a(offset[0], 0, offset[1]), false);
                    importers.add(part(host, player, AEPartLocation.DOWN,
                            ThEApi.instance().items().essentiaImportBus().maybeStack(1).get()));
                }
                PackFactory.check(!initial.isEmpty(), "Existing infusion fixture supplied no real source essentia");
                cable(world, player, base.func_177982_a(2, 0, 0), false);
                provider = (TileInfusionProvider) place(world, player, base.func_177982_a(2, -1, 0),
                        ThEApi.instance().blocks().infusionProvider());
                return null;
            }
            if (tick < 100) return null;
            IGrid grid = grid(drive);
            IMEMonitor<IAEEssentiaStack> inventory = ((IStorageGrid) grid.getCache(IStorageGrid.class)).getInventory(channel);
            if (startedAt < 0) {
                PackFactory.check(provider.getActionableNode() != null && provider.getActionableNode().isActive()
                        && provider.getActionableNode().getGrid() == grid,
                        "Native infusion provider is not active on the essentia storage grid");
                for (IPart importer : importers)
                    PackFactory.check(importer.getGridNode() != null && importer.getGridNode().isActive()
                            && importer.getGridNode().getGrid() == grid,
                            "Essentia import bus is not active on the provider grid");
                boolean imported = true;
                for (Map.Entry<Aspect, Integer> entry : initial.entrySet()) {
                    long stored = essentia(inventory, entry.getKey());
                    int inJars = jars.stream().mapToInt(jar -> jar.containerContains(entry.getKey())).sum();
                    PackFactory.check(stored + inJars == entry.getValue(),
                            "Native jar -> ME essentia conservation failed for " + entry.getKey().getTag()
                                    + " initial=" + entry.getValue() + " jars=" + inJars + " ME=" + stored);
                    imported &= inJars == 0 && stored == entry.getValue();
                }
                samples++;
                if (!imported) return null;
                for (TileJarFillable jar : jars) {
                    PackFactory.check(jar.amount == 0 && world.func_175698_g(jar.func_174877_v()),
                            "Empty source jar could not be physically removed before provider-only infusion");
                }
                for (Map.Entry<Aspect, Integer> entry : initial.entrySet()) {
                    PackFactory.check(provider.containerContains(entry.getKey()) == entry.getValue(),
                            "Native infusion provider cannot expose imported ME essentia");
                    previous.put(entry.getKey(), (long) entry.getValue());
                }
                String start = altar.step(world, player, 20);
                PackFactory.check(start == null && matrix.active && matrix.crafting,
                        "Existing native caster fixture did not start provider-fed infusion: " + start);
                demand = matrix.getAspects().copy();
                PackFactory.check(demand.visSize() > 0, "Native infusion started with no essentia demand");
                startedAt = tick;
                return null;
            }
            for (Map.Entry<Aspect, Integer> entry : initial.entrySet()) {
                long stored = essentia(inventory, entry.getKey());
                PackFactory.check(stored >= 0 && stored <= previous.get(entry.getKey()),
                        "Provider-only infusion created essentia or increased its ME balance");
                previous.put(entry.getKey(), stored);
            }
            samples++;
            String result = altar.step(world, player, 20 + tick - startedAt);
            if (result == null || !result.startsWith("PASS ")) return result;
            StringBuilder balances = new StringBuilder();
            long totalSpent = 0;
            for (Map.Entry<Aspect, Integer> entry : initial.entrySet()) {
                long remaining = essentia(inventory, entry.getKey());
                long spent = entry.getValue() - remaining;
                PackFactory.check(spent >= demand.getAmount(entry.getKey()),
                        "Infusion product did not consume its actual native demand from ME for " + entry.getKey().getTag());
                totalSpent += spent;
                balances.append(entry.getKey().getTag()).append('=').append(entry.getValue())
                        .append('-').append(spent).append('>').append(remaining).append(' ');
            }
            PackFactory.check(totalSpent > 0 && !matrix.crafting && matrix.getAspects().visSize() == 0,
                    "Provider-fed infusion finished without real ME essentia consumption or with remaining demand");
            return "PASS native essentia import buses drained " + jars.size()
                    + " real source jars into ME with per-aspect conservation; empty jars physically removed;"
                    + " ME infusion provider supplied the actual caster-started infusion, consumed=" + totalSpent
                    + " balances=" + balances + " samples=" + samples + "; " + result.substring(5);
        }

        private long essentia(IMEMonitor<IAEEssentiaStack> inventory, Aspect aspect) {
            IAEEssentiaStack found = inventory.getStorageList().findPrecise(AEUtil.getAEStackFromAspect(aspect));
            return found == null ? 0 : found.getStackSize();
        }

        @Override String timeout() {
            return "FAIL native essentia import/provider infusion timed out started_tick=" + startedAt
                    + " balance_samples=" + samples + "; " + (altar == null ? "no altar" : altar.timeout());
        }
    }
}
