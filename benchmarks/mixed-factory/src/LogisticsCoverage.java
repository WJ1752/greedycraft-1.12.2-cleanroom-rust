package qa.flow;

import astavie.thermallogistics.attachment.CrafterItem;
import astavie.thermallogistics.attachment.Recipe;
import astavie.thermallogistics.attachment.RequesterItem;
import cofh.api.tileentity.IRedstoneControl.ControlMode;
import cofh.thermaldynamics.duct.Attachment;
import cofh.thermaldynamics.duct.ConnectionType;
import cofh.thermaldynamics.duct.Duct;
import cofh.thermaldynamics.duct.TDDucts;
import cofh.thermaldynamics.duct.attachments.filter.FilterLogic;
import cofh.thermaldynamics.duct.attachments.servo.ServoFluid;
import cofh.thermaldynamics.duct.attachments.servo.ServoItem;
import cofh.thermaldynamics.duct.fluid.GridFluid;
import cofh.thermaldynamics.duct.item.DuctUnitItem;
import cofh.thermaldynamics.duct.item.TravelingItem;
import cofh.thermaldynamics.duct.tiles.DuctToken;
import cofh.thermaldynamics.duct.tiles.TileGrid;
import cofh.thermalexpansion.block.machine.BlockMachine;
import cofh.thermalexpansion.block.machine.TileFurnace;
import cofh.thermalexpansion.util.managers.machine.FurnaceManager;
import cofh.thermalexpansion.util.managers.machine.FurnaceManager.FurnaceRecipe;
import crazypants.enderio.base.conduit.ConnectionMode;
import crazypants.enderio.base.filter.fluid.FluidFilter;
import crazypants.enderio.base.filter.item.ItemFilter;
import crazypants.enderio.base.filter.item.items.BasicFilterTypes;
import crazypants.enderio.base.machine.modes.RedstoneControlMode;
import crazypants.enderio.conduits.conduit.AbstractConduit;
import crazypants.enderio.conduits.conduit.TileConduitBundle;
import crazypants.enderio.conduits.conduit.item.ItemConduit;
import crazypants.enderio.conduits.conduit.liquid.EnderLiquidConduit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import logisticspipes.LPItems;
import logisticspipes.pipes.PipeItemsRequestLogistics;
import logisticspipes.pipes.basic.CoreRoutedPipe;
import logisticspipes.pipes.basic.CoreUnroutedPipe;
import logisticspipes.transport.LPTravelingItem;
import logisticspipes.utils.item.ItemIdentifier;
import logisticspipes.utils.item.ItemIdentifierStack;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

// Reuses the archived logistics fixture; register GROUP with MachineSuite to run it.
final class LogisticsCoverage {
    static final String GROUP = "logistics-coverage";
    private static final List<MachineTrial> active = new ArrayList<>();
    private static final ItemStack IRON = new ItemStack(Items.field_151042_j);
    private static final ItemStack GOLD = new ItemStack(Items.field_151043_k);
    private static final int ITEM_COUNT = 12;
    private static final int SENTINEL_COUNT = 5;
    private static final int FLUID_MB = 4096;
    private static final int HOLD_TICKS = 60;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new PipeRequest(origin));
            active.add(new ThermalRecipe(origin.func_177982_a(0, 0, 12)));
            active.add(new EnderItems(origin.func_177982_a(0, 0, 24)));
            active.add(new EnderFluids(origin.func_177982_a(0, 0, 36)));
            active.add(new DuctItems(origin.func_177982_a(0, 0, 48)));
            active.add(new DuctFluids(origin.func_177982_a(0, 0, 60)));
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        boolean complete = MachineTrial.update(active, world, player, tick, 1800, record);
        for (MachineTrial trial : active) if (trial.done) ((Fixture) trial).cleanup(world);
        return complete;
    }

    private static boolean same(ItemStack a, ItemStack b) {
        return !a.func_190926_b() && !b.func_190926_b()
                && ItemHandlerHelper.canItemStacksStack(a, b);
    }

    private static int count(IItemHandler inventory, ItemStack key) {
        int result = 0;
        for (int i = 0; i < inventory.getSlots(); i++) {
            ItemStack stack = inventory.getStackInSlot(i);
            if (same(stack, key)) result += stack.func_190916_E();
        }
        return result;
    }

    private static int fluidAmount(IFluidHandler tank, Fluid fluid) {
        int total = 0;
        for (net.minecraftforge.fluids.capability.IFluidTankProperties prop : tank.getTankProperties()) {
            FluidStack contents = prop.getContents();
            if (contents != null) {
                PackFactory.check(contents.getFluid() == fluid, "unexpected fixture fluid " + contents.getFluid());
                total += contents.amount;
            }
        }
        return total;
    }

    private static void whitelist(FilterLogic filter, ItemStack key) {
        ItemStack[] stacks = filter.getFilterStacks();
        for (int i = 0; i < stacks.length; i++) stacks[i] = ItemStack.field_190927_a;
        stacks[0] = key.func_77946_l();
        // Native flags store blacklist mode and inverted ore/mod matching options.
        filter.setFlag(0, false);
        filter.setFlag(1, false);
        filter.setFlag(2, false);
        filter.setFlag(3, true);
        filter.setFlag(4, true);
        filter.onChange();
        if (filter.isItem()) {
            PackFactory.check(filter.matchesFilter(key), "native duct whitelist rejected configured item");
            ItemStack rejected = same(key, IRON) ? GOLD : IRON;
            PackFactory.check(!filter.matchesFilter(rejected), "native duct whitelist accepted unrelated item");
        }
    }

    private static void fluidWhitelist(FilterLogic filter, Fluid fluid) {
        whitelist(filter, FluidUtil.getFilledBucket(new FluidStack(fluid, 1000)));
        PackFactory.check(filter.allowFluid(new FluidStack(fluid, 1)),
                "native duct fluid whitelist rejected configured fluid");
        Fluid rejected = fluid == FluidRegistry.WATER ? FluidRegistry.LAVA : FluidRegistry.WATER;
        PackFactory.check(!filter.allowFluid(new FluidStack(rejected, 1)),
                "native duct fluid whitelist accepted unrelated fluid");
    }

    private abstract static class Fixture extends MachineTrial {
        final List<BlockPos> blocks = new ArrayList<>();
        boolean cleaned;

        Fixture(String id, BlockPos base) { super(id, base); }

        TileEntity place(WorldServer world, EntityPlayerMP player, BlockPos at, ItemStack stack) {
            PackFactory.check(!stack.func_190926_b(), "registered fixture item is empty");
            Block block = Block.func_149634_a(stack.func_77973_b());
            PackFactory.check(block != Blocks.field_150350_a
                    && ForgeRegistries.BLOCKS.getValue(block.getRegistryName()) == block,
                    "fixture block is not registered " + stack);
            IBlockState state = block.func_176203_a(stack.func_77960_j());
            world.func_180501_a(at, state, 3);
            blocks.add(at);
            block.func_180633_a(world, at, state, player, stack);
            TileEntity tile = world.func_175625_s(at);
            PackFactory.check(tile != null, "fixture tile was not created " + stack);
            return tile;
        }

        IItemHandler chest(WorldServer world, BlockPos at) {
            world.func_180501_a(at, Blocks.field_150486_ae.func_176223_P(), 3);
            blocks.add(at);
            IItemHandler inventory = PackFactory.cap(world, at, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY,
                    EnumFacing.UP);
            PackFactory.check(PackFactory.items(inventory) == 0, "fixture chest did not start empty");
            return inventory;
        }

        IFluidHandler tank(WorldServer world, BlockPos at) {
            world.func_180501_a(at, PackFactory.block("openblocks:tank").func_176223_P(), 3);
            blocks.add(at);
            IFluidHandler handler = PackFactory.cap(world, at, CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY,
                    EnumFacing.UP);
            PackFactory.check(fluidAmount(handler, FluidRegistry.WATER) == 0, "fixture tank did not start empty");
            return handler;
        }

        void supply(IItemHandler inventory, ItemStack key, int amount) {
            ItemStack stack = key.func_77946_l();
            stack.func_190920_e(amount);
            PackFactory.check(ItemHandlerHelper.insertItemStacked(inventory, stack, false).func_190926_b(),
                    "source inventory rejected actual supply " + stack);
        }

        TileGrid duct(WorldServer world, EntityPlayerMP player, BlockPos at, Duct type) {
            TileGrid tile = (TileGrid) place(world, player, at, type.itemStack.func_77946_l());
            PackFactory.check(tile.getDuctType() == type, "placed duct type does not match registered item");
            return tile;
        }

        void attach(TileGrid tile, Attachment attachment) {
            PackFactory.check(!attachment.getPickBlock().func_190926_b()
                    && tile.addAttachment(attachment) && tile.getAttachment(attachment.side) == attachment,
                    "native duct attachment could not be installed " + attachment.getClass().getSimpleName());
        }

        TileConduitBundle bundle(WorldServer world, BlockPos at, AbstractConduit conduit) {
            world.func_180501_a(at, PackFactory.block("enderio:block_conduit_bundle").func_176223_P(), 3);
            blocks.add(at);
            TileConduitBundle bundle = (TileConduitBundle) world.func_175625_s(at);
            PackFactory.check(bundle.addConduit(conduit), "native conduit bundle rejected conduit");
            return bundle;
        }

        void noDrops(WorldServer world) {
            List<EntityItem> drops = world.func_72872_a(EntityItem.class,
                    new AxisAlignedBB(base.func_177982_a(-3, -2, -3), base.func_177982_a(9, 4, 3)));
            PackFactory.check(drops.isEmpty(), "logistics chain dropped items into the world");
        }

        void cleanup(WorldServer world) {
            if (cleaned) return;
            cleaned = true;
            for (int i = blocks.size() - 1; i >= 0; i--) world.func_175698_g(blocks.get(i));
        }
    }

    private static final class PipeRequest extends Fixture {
        private final List<CoreUnroutedPipe> pipes = new ArrayList<>();
        private IItemHandler source, sink;
        private PipeItemsRequestLogistics requester;
        private TileEntity junction;
        private int initialPower, checks, stable;
        private boolean requested;

        PipeRequest(BlockPos base) { super("logisticspipes/native-request-delivery", base); }

        // LP's block and power tile declare optional MCMultiPart/IC2 interfaces.
        // Forge removes absent integrations at runtime; call the installed native API
        // without requiring those optional interfaces on the javac classpath.
        private static CoreUnroutedPipe placePipe(WorldServer world, BlockPos at, Item item)
                throws ReflectiveOperationException {
            Class<?> api = Class.forName("logisticspipes.pipes.basic.LogisticsBlockGenericPipe");
            CoreUnroutedPipe pipe = (CoreUnroutedPipe) api.getMethod("createPipe", Item.class).invoke(null, item);
            Block block = (Block) Class.forName("logisticspipes.LPBlocks").getField("pipe").get(null);
            PackFactory.check(pipe != null && Boolean.TRUE.equals(api.getMethod("placePipe",
                    CoreUnroutedPipe.class, World.class, BlockPos.class, Block.class)
                    .invoke(null, pipe, world, at, block)), "native pipe placement failed at " + at);
            return pipe;
        }

        private int power() throws ReflectiveOperationException {
            return ((Number) junction.getClass().getMethod("getPowerLevel").invoke(junction)).intValue();
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) throws Exception {
            if (tick == 0) {
                source = chest(world, base.func_177982_a(-1, 0, 0));
                sink = chest(world, base.func_177982_a(5, 0, 0));
                supply(source, IRON, ITEM_COUNT);
                supply(source, GOLD, SENTINEL_COUNT);
                for (int x = 0; x <= 4; x++) {
                    Item item = x == 0 ? LPItems.pipeProvider : x == 4 ? LPItems.pipeRequest : LPItems.pipeBasic;
                    PackFactory.check(item != null && ForgeRegistries.ITEMS.getValue(item.getRegistryName()) == item,
                            "native logistics pipe item is not registered");
                    BlockPos at = base.func_177982_a(x, 0, 0);
                    CoreUnroutedPipe pipe = placePipe(world, at, item);
                    blocks.add(at);
                    pipes.add(pipe);
                }
                requester = (PipeItemsRequestLogistics) pipes.get(4);
                BlockPos powerAt = base.func_177982_a(2, -1, 0);
                Block powerBlock = (Block) Class.forName("logisticspipes.LPBlocks")
                        .getField("powerJunction").get(null);
                world.func_180501_a(powerAt, powerBlock.func_176223_P(), 3);
                blocks.add(powerAt);
                junction = world.func_175625_s(powerAt);
                PackFactory.check(junction != null, "native logistics power junction tile was not created");
                IEnergyStorage energy = junction.getCapability(CapabilityEnergy.ENERGY, EnumFacing.DOWN);
                PackFactory.check(energy != null && energy.receiveEnergy(1_000_000, false) > 0,
                        "logistics junction did not accept actual FE supply");
                initialPower = power();
                PackFactory.check(initialPower > 0, "native logistics junction stored no supplied power");
                return null;
            }
            noDrops(world);
            PackFactory.check(count(source, GOLD) == SENTINEL_COUNT && count(sink, GOLD) == 0,
                    "logistics pipe moved unrequested sentinel items");
            PackFactory.check(count(source, IRON) + count(sink, IRON) <= ITEM_COUNT,
                    "logistics pipe duplicated requested items");
            if (!requested && tick >= 60) {
                ItemIdentifier iron = ItemIdentifier.get(IRON);
                if (!requester.getRouter().hasRoute(((CoreRoutedPipe) pipes.get(0)).getRouter().getSimpleID(),
                        false, iron) || requester.getItemAmount(iron) < ITEM_COUNT) return null;
                Object[] result = requester.makeRequest(ItemIdentifierStack.getFromStack(new ItemStack(
                        Items.field_151042_j, ITEM_COUNT)));
                PackFactory.check(result != null && result.length > 0 && "DONE".equals(result[0]),
                        "native logistics request was not accepted " + java.util.Arrays.toString(result));
                requested = true;
            }
            if (!requested) return null;
            int traveling = 0;
            Set<LPTravelingItem> seen = Collections.newSetFromMap(new IdentityHashMap<LPTravelingItem, Boolean>());
            for (CoreUnroutedPipe pipe : pipes) for (LPTravelingItem item : pipe.transport.items) {
                if (seen.add(item) && item.getItemIdentifierStack().getItem().equals(ItemIdentifier.get(IRON)))
                    traveling += item.getItemIdentifierStack().getStackSize();
            }
            checks++;
            if (count(source, IRON) == 0 && count(sink, IRON) == ITEM_COUNT && traveling == 0) {
                if (++stable >= 20) {
                    PackFactory.check(PackFactory.items(source) == SENTINEL_COUNT
                            && PackFactory.items(sink) == ITEM_COUNT && power() < initialPower,
                            "native request final inventory or logistics power balance mismatch");
                    return "PASS native_request=DONE delivered_iron=" + ITEM_COUNT + " unrequested_gold="
                            + SENTINEL_COUNT + " pipe_inflight=0 power_used_lp="
                            + (initialPower - power()) + " observed_ticks=" + checks
                            + " stable_ticks=" + stable;
                }
            } else stable = 0;
            return null;
        }

        @Override String timeout() { return "FAIL native request delivery timed out accepted=" + requested
                + " source=" + (source == null ? -1 : PackFactory.items(source))
                + " sink=" + (sink == null ? -1 : PackFactory.items(sink)); }
    }

    private static final class ThermalRecipe extends Fixture {
        private final List<TileGrid> ducts = new ArrayList<>();
        private IItemHandler source, sink, machineItems;
        private TileFurnace furnace;
        private IEnergyStorage energy;
        private CrafterItem crafter;
        private RequesterItem requester;
        private Recipe<ItemStack> recipe;
        private ItemStack raw, product;
        private FurnaceRecipe loadedRecipe;
        private int charged, stable, checks;
        private boolean sawOrder;

        ThermalRecipe(BlockPos base) { super("thermallogistics/recipe-restock", base); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                raw = new ItemStack(Blocks.field_150347_e);
                loadedRecipe = FurnaceManager.getRecipe(raw, false);
                PackFactory.check(loadedRecipe != null && loadedRecipe.getEnergy() > 0,
                        "loaded native furnace has no cobblestone processing recipe");
                raw = loadedRecipe.getInput().func_77946_l();
                product = loadedRecipe.getOutput().func_77946_l();
                PackFactory.check(!same(raw, product) && raw.func_190916_E() == 1
                        && product.func_190916_E() == 1 && loadedRecipe.getEnergy() <= 12000,
                        "native recipe does not fit bounded two-cycle logistics fixture");
                source = chest(world, base.func_177982_a(-1, 0, 0));
                sink = chest(world, base.func_177982_a(5, 0, 0));
                supply(source, raw, 2);
                supply(source, GOLD, SENTINEL_COUNT);
                for (int x = 0; x <= 4; x++) ducts.add(duct(world, player, base.func_177982_a(x, 0, 0),
                        TDDucts.itemFast));
                BlockPos machineAt = base.func_177982_a(2, 1, 0);
                furnace = (TileFurnace) place(world, player, machineAt, BlockMachine.machineFurnace.func_77946_l());
                furnace.setFacing(EnumFacing.NORTH.ordinal(), false);
                furnace.resetSides();
                furnace.setSide(EnumFacing.DOWN.ordinal(), 3);
                furnace.setTransferIn(false);
                furnace.setTransferOut(false);
                machineItems = PackFactory.cap(world, machineAt, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY,
                        EnumFacing.DOWN);
                energy = PackFactory.cap(world, machineAt, CapabilityEnergy.ENERGY, EnumFacing.SOUTH);
                PackFactory.check(PackFactory.items(machineItems) == 0 && energy.getEnergyStored() == 0,
                        "native processing furnace did not start empty");
                crafter = new CrafterItem(ducts.get(2), (byte) EnumFacing.UP.ordinal(), 4);
                attach(ducts.get(2), crafter);
                recipe = crafter.getRecipes().get(0);
                recipe.inputs.set(0, raw.func_77946_l());
                recipe.outputs.set(0, product.func_77946_l());
                recipe.setEnabled(true);
                crafter.markDirty();
                requester = new RequesterItem(ducts.get(4), (byte) EnumFacing.EAST.ordinal(), 4);
                attach(ducts.get(4), requester);
                whitelist(requester.getFilter(), product);
                requester.getFilter().setLevel(FilterLogic.levelRetainSize, 2);
                requester.setControl(ControlMode.DISABLED);
                return null;
            }
            int budget = loadedRecipe.getEnergy() * 2 + 1000;
            if (charged < budget) charged += energy.receiveEnergy(budget - charged, false);
            noDrops(world);
            PackFactory.check(count(source, GOLD) == SENTINEL_COUNT && count(sink, GOLD) == 0,
                    "recipe logistics moved sentinel items");
            sawOrder |= !recipe.requestInput.isEmpty() || !recipe.requestOutput.isEmpty()
                    || !requester.getRequestedStacks().isEmpty();
            int rawItems = count(source, raw) + count(machineItems, raw) + count(sink, raw)
                    + ductItems(ducts, raw);
            int products = count(source, product) + count(machineItems, product) + count(sink, product)
                    + ductItems(ducts, product);
            PackFactory.check(rawItems + products == 2, "recipe source/machine/inflight/sink material balance mismatch");
            checks++;
            if (count(sink, product) == 2 && rawItems == 0 && products == 2
                    && PackFactory.items(machineItems) == 0 && ductItems(ducts, null) == 0) {
                if (++stable >= 20) {
                    int used = charged - energy.getEnergyStored();
                    PackFactory.check(sawOrder && used == 2 * loadedRecipe.getEnergy()
                            && PackFactory.items(source) == SENTINEL_COUNT && PackFactory.items(sink) == 2,
                            "recipe logistics native order, actual energy use, or final material balance mismatch");
                    return "PASS native_crafter_request=true processing_cycles=2 input=" + raw
                            + " output=" + product + " delivered=2 source_remaining_gold=" + SENTINEL_COUNT
                            + " source_raw=0 machine_items=0 duct_items=0 fe_accepted=" + charged
                            + " fe_consumed=" + used + " observed_ticks=" + checks + " stable_ticks=" + stable;
                }
            } else stable = 0;
            return null;
        }

        @Override String timeout() { return "FAIL native recipe restock timed out order_observed=" + sawOrder
                + " output=" + (sink == null || product == null ? -1 : count(sink, product))
                + " machine_items=" + (machineItems == null ? -1 : PackFactory.items(machineItems)); }
    }

    private static int ductItems(List<TileGrid> ducts, ItemStack key) {
        Set<TravelingItem> items = Collections.newSetFromMap(new IdentityHashMap<TravelingItem, Boolean>());
        int count = 0;
        for (TileGrid tile : ducts) {
            DuctUnitItem duct = tile.getDuct(DuctToken.ITEMS);
            for (TravelingItem item : duct.myItems) {
                if (!duct.itemsToRemove.contains(item) && !item.shouldDie) items.add(item);
            }
            for (TravelingItem item : duct.itemsToAdd) if (!item.shouldDie) items.add(item);
            for (EnumFacing face : EnumFacing.values()) {
                Attachment attachment = tile.getAttachment(face.ordinal());
                if (attachment instanceof ServoItem) for (ItemStack stack : ((ServoItem) attachment).stuffedItems)
                    if (key == null || same(stack, key)) count += stack.func_190916_E();
            }
        }
        for (TravelingItem item : items) if (key == null || same(item.stack, key)) count += item.stack.func_190916_E();
        return count;
    }

    private static final class EnderItems extends Fixture {
        private IItemHandler source, sink;
        private ItemConduit input, output;
        private int stage, changedAt, stable, checks;

        EnderItems(BlockPos base) { super("enderio/item-filter-direction-recovery", base); }

        private static ItemFilter filter(ItemStack key) {
            ItemFilter filter = new ItemFilter();
            filter.setBlacklist(false);
            filter.setInventorySlotContents(0, key.func_77946_l());
            PackFactory.check(filter.isValid(), "native EnderIO item filter is invalid");
            return filter;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                source = chest(world, base.func_177982_a(-1, 0, 0));
                sink = chest(world, base.func_177982_a(3, 0, 0));
                supply(source, IRON, ITEM_COUNT);
                supply(source, GOLD, SENTINEL_COUNT);
                for (int x = 0; x <= 2; x++) {
                    ItemConduit conduit = new ItemConduit();
                    PackFactory.check(!conduit.createItem().func_190926_b(), "native item conduit is not registered");
                    bundle(world, base.func_177982_a(x, 0, 0), conduit);
                    if (x == 0) input = conduit;
                    if (x == 2) output = conduit;
                }
                input.setInputFilterUpgrade(EnumFacing.WEST, BasicFilterTypes.filterUpgradeBasic.getBasicFilterStack());
                input.setInputFilter(EnumFacing.WEST, filter(new ItemStack(Items.field_151045_i)));
                input.setConnectionMode(EnumFacing.WEST, ConnectionMode.INPUT);
                input.setExtractionRedstoneMode(RedstoneControlMode.IGNORE, EnumFacing.WEST);
                output.setConnectionMode(EnumFacing.EAST, ConnectionMode.OUTPUT);
                return null;
            }
            noDrops(world);
            PackFactory.check(count(source, IRON) + count(sink, IRON) == ITEM_COUNT
                    && count(source, GOLD) == SENTINEL_COUNT && count(sink, GOLD) == 0
                    && PackFactory.items(source) + PackFactory.items(sink) == ITEM_COUNT + SENTINEL_COUNT,
                    "EnderIO item source/sink balance mismatch");
            checks++;
            if (stage < 3) {
                PackFactory.check(PackFactory.items(sink) == 0, "EnderIO item moved during blocked stage " + stage);
                if (tick - changedAt < HOLD_TICKS || input.getNetwork() == null || output.getNetwork() != input.getNetwork())
                    return null;
                changedAt = tick;
                if (stage == 0) {
                    output.setConnectionMode(EnumFacing.EAST, ConnectionMode.DISABLED);
                    input.setInputFilter(EnumFacing.WEST, filter(IRON));
                } else if (stage == 1) {
                    input.setConnectionMode(EnumFacing.WEST, ConnectionMode.OUTPUT);
                    output.setConnectionMode(EnumFacing.EAST, ConnectionMode.OUTPUT);
                } else input.setConnectionMode(EnumFacing.WEST, ConnectionMode.INPUT);
                stage++;
                return null;
            }
            if (count(sink, IRON) == ITEM_COUNT && count(source, IRON) == 0) {
                if (++stable >= 20) return "PASS native_item_conduit=true whitelist_reject_ticks=" + HOLD_TICKS
                        + " disabled_output_ticks=" + HOLD_TICKS + " reversed_source_ticks=" + HOLD_TICKS
                        + " recovered_iron=" + ITEM_COUNT + " retained_gold=" + SENTINEL_COUNT
                        + " exact_balance_checks=" + checks + " stable_ticks=" + stable;
            } else stable = 0;
            return null;
        }

        @Override String timeout() { return "FAIL EnderIO item transport timed out stage=" + stage
                + " sink=" + (sink == null ? -1 : PackFactory.items(sink)); }
    }

    private static final class EnderFluids extends Fixture {
        private IFluidHandler source, sink;
        private EnderLiquidConduit input, output;
        private int stage, changedAt, stable, checks;

        EnderFluids(BlockPos base) { super("enderio/fluid-filter-direction-recovery", base); }

        private static FluidFilter filter(Fluid fluid) {
            FluidFilter filter = new FluidFilter();
            filter.setBlacklist(false);
            PackFactory.check(filter.setFluid(0, fluid), "native EnderIO fluid filter refused fluid");
            return filter;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                source = tank(world, base.func_177982_a(-1, 0, 0));
                sink = tank(world, base.func_177982_a(3, 0, 0));
                PackFactory.check(source.fill(new FluidStack(FluidRegistry.WATER, FLUID_MB), true) == FLUID_MB,
                        "source tank rejected actual water supply");
                for (int x = 0; x <= 2; x++) {
                    EnderLiquidConduit conduit = new EnderLiquidConduit();
                    PackFactory.check(!conduit.createItem().func_190926_b(), "native fluid conduit is not registered");
                    bundle(world, base.func_177982_a(x, 0, 0), conduit);
                    if (x == 0) input = conduit;
                    if (x == 2) output = conduit;
                }
                input.setFilter(EnumFacing.WEST, filter(FluidRegistry.LAVA), true);
                input.setConnectionMode(EnumFacing.WEST, ConnectionMode.INPUT);
                input.setExtractionRedstoneMode(RedstoneControlMode.IGNORE, EnumFacing.WEST);
                output.setConnectionMode(EnumFacing.EAST, ConnectionMode.OUTPUT);
                return null;
            }
            int sourceMb = fluidAmount(source, FluidRegistry.WATER), sinkMb = fluidAmount(sink, FluidRegistry.WATER);
            PackFactory.check(sourceMb + sinkMb == FLUID_MB, "EnderIO ender fluid source/sink balance mismatch");
            checks++;
            if (stage < 3) {
                PackFactory.check(sinkMb == 0, "EnderIO fluid moved during blocked stage " + stage);
                if (tick - changedAt < HOLD_TICKS || input.getNetwork() == null || output.getNetwork() != input.getNetwork())
                    return null;
                changedAt = tick;
                if (stage == 0) {
                    output.setConnectionMode(EnumFacing.EAST, ConnectionMode.DISABLED);
                    input.setFilter(EnumFacing.WEST, filter(FluidRegistry.WATER), true);
                } else if (stage == 1) {
                    input.setConnectionMode(EnumFacing.WEST, ConnectionMode.OUTPUT);
                    output.setConnectionMode(EnumFacing.EAST, ConnectionMode.OUTPUT);
                } else input.setConnectionMode(EnumFacing.WEST, ConnectionMode.INPUT);
                stage++;
                return null;
            }
            if (sourceMb == 0 && sinkMb == FLUID_MB) {
                if (++stable >= 20) return "PASS native_ender_fluid_conduit=true whitelist_reject_ticks=" + HOLD_TICKS
                        + " disabled_output_ticks=" + HOLD_TICKS + " reversed_source_ticks=" + HOLD_TICKS
                        + " recovered_water_mB=" + sinkMb + " source_mB=0 exact_balance_checks=" + checks
                        + " stable_ticks=" + stable;
            } else stable = 0;
            return null;
        }

        @Override String timeout() { return "FAIL EnderIO fluid transport timed out stage=" + stage
                + " sink_mB=" + (sink == null ? -1 : fluidAmount(sink, FluidRegistry.WATER)); }
    }

    private static final class DuctItems extends Fixture {
        private final List<TileGrid> ducts = new ArrayList<>();
        private IItemHandler source, sink;
        private ServoItem servo;
        private int stage, changedAt, stable, checks;

        DuctItems(BlockPos base) { super("thermaldynamics/item-filter-block-recovery", base); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                source = chest(world, base.func_177982_a(-1, 0, 0));
                sink = chest(world, base.func_177982_a(3, 0, 0));
                supply(source, IRON, ITEM_COUNT);
                supply(source, GOLD, SENTINEL_COUNT);
                for (int x = 0; x <= 2; x++) ducts.add(duct(world, player, base.func_177982_a(x, 0, 0), TDDucts.itemFast));
                servo = new ServoItem(ducts.get(0), (byte) EnumFacing.WEST.ordinal(), 4);
                attach(ducts.get(0), servo);
                whitelist(servo.getFilter(), new ItemStack(Items.field_151045_i));
                servo.setControl(ControlMode.DISABLED);
                return null;
            }
            noDrops(world);
            PackFactory.check(count(source, GOLD) == SENTINEL_COUNT && count(sink, GOLD) == 0,
                    "native itemduct moved rejected gold sentinel");
            int traveling = ductItems(ducts, IRON);
            PackFactory.check(count(source, IRON) + count(sink, IRON) + traveling == ITEM_COUNT,
                    "itemduct source/inflight/sink balance mismatch inflight=" + traveling);
            checks++;
            if (stage < 2) {
                PackFactory.check(PackFactory.items(sink) == 0 && traveling == 0,
                        "itemduct transferred during blocked stage " + stage);
                if (tick - changedAt < HOLD_TICKS || ducts.get(0).getDuct(DuctToken.ITEMS).getGrid() == null)
                    return null;
                changedAt = tick;
                if (stage == 0) {
                    ducts.get(2).setConnectionType(EnumFacing.EAST.ordinal(), ConnectionType.BLOCKED);
                    whitelist(servo.getFilter(), IRON);
                } else ducts.get(2).setConnectionType(EnumFacing.EAST.ordinal(), ConnectionType.NORMAL);
                stage++;
                return null;
            }
            if (count(sink, IRON) == ITEM_COUNT && count(source, IRON) == 0 && traveling == 0) {
                if (++stable >= 20) {
                    PackFactory.check(PackFactory.items(source) == SENTINEL_COUNT && PackFactory.items(sink) == ITEM_COUNT,
                            "itemduct final source/sink balance mismatch");
                    return "PASS native_servo_direction=source_to_sink whitelist_reject_ticks=" + HOLD_TICKS
                            + " blocked_output_ticks=" + HOLD_TICKS + " recovered_iron=" + ITEM_COUNT
                            + " retained_gold=" + SENTINEL_COUNT + " inflight=0 exact_balance_checks=" + checks
                            + " stable_ticks=" + stable;
                }
            } else stable = 0;
            return null;
        }

        @Override String timeout() { return "FAIL native itemduct recovery timed out stage=" + stage
                + " sink=" + (sink == null ? -1 : PackFactory.items(sink)); }
    }

    private static final class DuctFluids extends Fixture {
        private final List<TileGrid> ducts = new ArrayList<>();
        private IFluidHandler source, sink;
        private ServoFluid servo;
        private int stage, changedAt, stable, checks;

        DuctFluids(BlockPos base) { super("thermaldynamics/fluid-filter-block-recovery", base); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                source = tank(world, base.func_177982_a(-1, 0, 0));
                sink = tank(world, base.func_177982_a(3, 0, 0));
                PackFactory.check(source.fill(new FluidStack(FluidRegistry.WATER, FLUID_MB), true) == FLUID_MB,
                        "native fluidduct source rejected actual water supply");
                for (int x = 0; x <= 2; x++) ducts.add(duct(world, player, base.func_177982_a(x, 0, 0), TDDucts.fluidBasic));
                servo = new ServoFluid(ducts.get(0), (byte) EnumFacing.WEST.ordinal(), 4);
                attach(ducts.get(0), servo);
                fluidWhitelist(servo.getFilter(), FluidRegistry.LAVA);
                servo.setControl(ControlMode.DISABLED);
                return null;
            }
            Set<GridFluid> grids = Collections.newSetFromMap(new IdentityHashMap<GridFluid, Boolean>());
            int buffered = 0;
            for (TileGrid duct : ducts) {
                GridFluid grid = duct.getDuct(DuctToken.FLUID).getGrid();
                if (grid != null && grids.add(grid)) {
                    FluidStack fluid = grid.myTank.getFluid();
                    PackFactory.check(fluid == null || fluid.getFluid() == FluidRegistry.WATER,
                            "native fluidduct buffer contains unexpected fluid");
                    buffered += grid.myTank.getFluidAmount();
                }
            }
            int sourceMb = fluidAmount(source, FluidRegistry.WATER), sinkMb = fluidAmount(sink, FluidRegistry.WATER);
            PackFactory.check(sourceMb + sinkMb + buffered == FLUID_MB,
                    "fluidduct source/grid/sink balance mismatch buffered_mB=" + buffered);
            checks++;
            if (stage < 2) {
                PackFactory.check(sinkMb == 0, "fluidduct delivered during blocked stage " + stage);
                if (stage == 0) PackFactory.check(sourceMb == FLUID_MB && buffered == 0,
                        "fluidduct ignored servo fluid whitelist");
                if (tick - changedAt < HOLD_TICKS || grids.size() != 1) return null;
                changedAt = tick;
                if (stage == 0) {
                    ducts.get(2).setConnectionType(EnumFacing.EAST.ordinal(), ConnectionType.BLOCKED);
                    fluidWhitelist(servo.getFilter(), FluidRegistry.WATER);
                } else ducts.get(2).setConnectionType(EnumFacing.EAST.ordinal(), ConnectionType.NORMAL);
                stage++;
                return null;
            }
            // Buffered water remains undelivered; partial recovery cannot satisfy this case.
            if (sourceMb == 0 && sinkMb == FLUID_MB && buffered == 0) {
                if (++stable >= 40) return "PASS native_fluid_servo_direction=source_to_sink whitelist_reject_ticks="
                        + HOLD_TICKS + " blocked_output_ticks=" + HOLD_TICKS + " source_mB=0 recovered_water_mB="
                        + sinkMb + " accounted_grid_water_mB=" + buffered + " total_water_mB=" + FLUID_MB
                        + " exact_balance_checks=" + checks + " stable_ticks=" + stable;
            } else stable = 0;
            return null;
        }

        @Override String timeout() { return "FAIL native fluidduct recovery timed out stage=" + stage
                + " sink_mB=" + (sink == null ? -1 : fluidAmount(sink, FluidRegistry.WATER)); }
    }
}
