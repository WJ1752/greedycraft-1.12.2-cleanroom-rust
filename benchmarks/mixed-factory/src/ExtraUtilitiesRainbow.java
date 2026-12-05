package qa.flow;

import cofh.thermalexpansion.block.storage.TileCell;
import com.rwtema.extrautils2.api.machine.IMachineRecipe;
import com.rwtema.extrautils2.api.machine.Machine;
import com.rwtema.extrautils2.api.machine.MachineRegistry;
import com.rwtema.extrautils2.api.machine.MachineSlotFluid;
import com.rwtema.extrautils2.api.machine.MachineSlotItem;
import com.rwtema.extrautils2.api.machine.XUMachineGenerators;
import com.rwtema.extrautils2.backend.entries.XU2Entries;
import com.rwtema.extrautils2.blocks.BlockPassiveGenerator.GeneratorType;
import com.rwtema.extrautils2.blocks.BlockRainbowGenerator;
import com.rwtema.extrautils2.machine.BlockMachine;
import com.rwtema.extrautils2.machine.ItemBlockMachine;
import com.rwtema.extrautils2.machine.TileMachine;
import com.rwtema.extrautils2.tile.TilePassiveGenerator;
import com.rwtema.extrautils2.tile.TilePower;
import com.rwtema.extrautils2.tile.TileRainbowGenerator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.items.IItemHandler;
import org.apache.commons.lang3.tuple.Pair;

final class ExtraUtilitiesRainbow {
    static final String GROUP = "extra-utilities-rainbow";
    private static List<MachineTrial> active;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active = new ArrayList<>();
            add(active, origin);
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        boolean complete = MachineTrial.update(active, world, player, tick, 1_600, record);
        for (MachineTrial trial : active) {
            if (trial.done) ((RainbowTrial) trial).cleanup(world);
        }
        return complete;
    }

    static void add(List<MachineTrial> trials, BlockPos origin) {
        trials.add(new RainbowTrial(origin));
    }

    private static void place(WorldServer world, EntityPlayerMP player, BlockPos at, IBlockState state) {
        world.func_180501_a(at, state, 3);
        Block block = state.func_177230_c();
        block.func_180633_a(world, at, state, player, new ItemStack(block, 1, block.func_176201_c(state)));
    }

    private static final class Fuel {
        final Map<MachineSlotItem, ItemStack> items;
        final Map<MachineSlotFluid, FluidStack> fluids;
        final Map<MachineSlotItem, ItemStack> containers;
        final int processingTicks;

        Fuel(Map<MachineSlotItem, ItemStack> items, Map<MachineSlotFluid, FluidStack> fluids,
             IMachineRecipe recipe, int processingTicks) {
            this.items = items;
            this.fluids = fluids;
            containers = recipe.getContainerItems(items, fluids);
            this.processingTicks = processingTicks;
        }
    }

    private static Fuel boundedFurnaceFuel(Machine machine) {
        Map<MachineSlotItem, ItemStack> items = new LinkedHashMap<>();
        Map<MachineSlotFluid, FluidStack> fluids = new LinkedHashMap<>();
        PackFactory.check(machine.itemInputs.size() == 1 && machine.fluidInputs.isEmpty(),
                "furnace generator input layout changed");
        Item stick = Item.func_111206_d("minecraft:stick");
        PackFactory.check(stick != null, "native stick item is missing");
        items.put(machine.itemInputs.get(0), new ItemStack(stick));
        for (IMachineRecipe recipe : machine.recipes_registry) {
            if (!recipe.matches(items, fluids) || recipe.getEnergyOutput(items, fluids) <= 0) continue;
            int ticks = recipe.getProcessingTime(items, fluids);
            if (ticks > 0 && ticks <= 200) return new Fuel(items, fluids, recipe, ticks);
        }
        throw new IllegalStateException("no bounded native furnace stick fuel for starvation test");
    }

    private static Fuel nativeFuel(Machine machine) {
        if (machine == XUMachineGenerators.FURNACE_GENERATOR) return boundedFurnaceFuel(machine);
        for (IMachineRecipe recipe : machine.recipes_registry) {
            for (Pair<Map<MachineSlotItem, List<ItemStack>>, Map<MachineSlotFluid, List<FluidStack>>> example
                    : recipe.getJEIInputItemExamples()) {
                int combinations = 1;
                for (List<ItemStack> choices : example.getLeft().values()) {
                    combinations = (int) Math.min(512L, (long) combinations * Math.max(1, choices.size()));
                }
                for (List<FluidStack> choices : example.getRight().values()) {
                    combinations = (int) Math.min(512L, (long) combinations * Math.max(1, choices.size()));
                }
                for (int candidate = 0; candidate < combinations; candidate++) {
                    int choice = candidate;
                    Map<MachineSlotItem, ItemStack> items = new LinkedHashMap<>();
                    Map<MachineSlotFluid, FluidStack> fluids = new LinkedHashMap<>();
                    boolean valid = true;
                    for (MachineSlotItem slot : machine.itemInputs) {
                        List<ItemStack> choices = example.getLeft().get(slot);
                        if (choices == null || choices.isEmpty()) {
                            items.put(slot, ItemStack.field_190927_a);
                            valid &= slot.optional;
                            continue;
                        }
                        ItemStack stack = choices.get(choice % choices.size()).func_77946_l();
                        choice /= choices.size();
                        if (stack.func_190926_b() || stack.func_77960_j() == 32767) {
                            valid = false;
                            break;
                        }
                        stack.func_190920_e(Math.min(slot.stackCapacity, stack.func_77976_d()));
                        items.put(slot, stack);
                    }
                    if (!valid) continue;
                    for (MachineSlotFluid slot : machine.fluidInputs) {
                        List<FluidStack> choices = example.getRight().get(slot);
                        if (choices == null || choices.isEmpty()) {
                            valid &= slot.optional;
                            continue;
                        }
                        FluidStack stack = choices.get(choice % choices.size()).copy();
                        choice /= choices.size();
                        stack.amount = slot.stackCapacity;
                        fluids.put(slot, stack);
                    }
                    if (!valid || !recipe.matches(items, fluids)
                            || recipe.getEnergyOutput(items, fluids) <= 0) continue;
                    int ticks = recipe.getProcessingTime(items, fluids);
                    if (ticks <= 0) continue;
                    return new Fuel(items, fluids, recipe, ticks);
                }
            }
        }
        throw new IllegalStateException("no real registered generator fuel for " + machine.name);
    }

    private static final class Generator {
        final Machine machine;
        final Fuel fuel;
        final TileMachine tile;
        final IItemHandler items;
        final IFluidHandler fluids;
        final IEnergyStorage energy;
        long insertedItems, insertedFluid, emitted;
        long consumedItems, consumedFluid, containersExtracted;

        Generator(WorldServer world, EntityPlayerMP player, BlockPos at, Machine machine) {
            this.machine = machine;
            fuel = nativeFuel(machine);
            BlockMachine block = XU2Entries.machineEntry.value;
            ItemStack stack = block.createStack(machine);
            PackFactory.check(ItemBlockMachine.getMachineType(stack) == machine,
                    "native generator item has wrong type=" + machine.name);
            PackFactory.check(((ItemBlockMachine) stack.func_77973_b()).placeBlockAt(stack, player, world,
                    at, EnumFacing.NORTH, .5F, .5F, .5F, block.func_176223_P()),
                    "native generator placement rejected=" + machine.name);
            TileEntity placed = world.func_175625_s(at);
            PackFactory.check(placed instanceof TileMachine, "generator did not create a machine=" + machine.name);
            tile = (TileMachine) placed;
            items = tile.getItemHandler(EnumFacing.UP);
            fluids = tile.getFluidHandler(EnumFacing.UP);
            energy = tile.getEnergyHandler(EnumFacing.UP);
            PackFactory.check(energy != null && energy.getEnergyStored() == 0 && !energy.canReceive(),
                    "generator must start empty and expose extraction only=" + machine.name);
            PackFactory.check(tile.frequency() != TilePower.FREQUENCY_CREATIVE,
                    "generator unexpectedly uses creative GP frequency=" + machine.name);
        }

        private long remainingItems() {
            long count = 0;
            for (int index = 0; index < machine.itemInputs.size(); index++) {
                ItemStack stack = items.getStackInSlot(index);
                ItemStack wanted = fuel.items.get(machine.itemInputs.get(index));
                if (stack.func_190926_b()) continue;
                if (same(stack, wanted)) count += stack.func_190916_E();
                else PackFactory.check(same(stack, fuel.containers.get(machine.itemInputs.get(index))),
                        "unexpected generator input=" + machine.name + " stack=" + stack);
            }
            return count;
        }

        private long remainingFluid() {
            long count = 0;
            for (IFluidTankProperties tank : fluids.getTankProperties()) {
                FluidStack stack = tank.getContents();
                if (stack == null) continue;
                boolean input = fuel.fluids.values().stream().anyMatch(stack::isFluidEqual);
                if (input) count += stack.amount;
            }
            return count;
        }

        void observe() {
            long leftItems = remainingItems();
            long leftFluid = remainingFluid();
            PackFactory.check(insertedItems >= leftItems && insertedFluid >= leftFluid,
                    "generator material balance increased=" + machine.name);
            consumedItems = insertedItems - leftItems;
            consumedFluid = insertedFluid - leftFluid;
            int before = energy.getEnergyStored();
            int simulated = energy.extractEnergy(machine.energyTransferLimit, true);
            PackFactory.check(energy.getEnergyStored() == before, "generator FE simulation mutated storage");
            int extracted = energy.extractEnergy(machine.energyTransferLimit, false);
            PackFactory.check(extracted == simulated && before - energy.getEnergyStored() == extracted,
                    "generator FE extraction balance mismatch=" + machine.name);
            emitted += extracted;
            for (int slot = 0; slot < machine.itemInputs.size(); slot++) {
                ItemStack stack = items.getStackInSlot(slot);
                if (stack.func_190926_b() || same(stack, fuel.items.get(machine.itemInputs.get(slot)))) continue;
                // The native public input handler permits extracting spent containers.
                int count = stack.func_190916_E();
                ItemStack removed = items.extractItem(slot, 64, false);
                PackFactory.check(removed.func_190916_E() == count && items.getStackInSlot(slot).func_190926_b(),
                        "native generator retained spent fuel container=" + machine.name);
                containersExtracted += removed.func_190916_E();
            }
            for (int slot = machine.itemInputs.size(); slot < items.getSlots(); slot++) {
                items.extractItem(slot, 64, false);
            }
        }

        void feed() {
            for (int index = 0; index < machine.itemInputs.size(); index++) {
                ItemStack wanted = fuel.items.get(machine.itemInputs.get(index));
                if (wanted == null || wanted.func_190926_b()) continue;
                int missing = wanted.func_190916_E() - items.getStackInSlot(index).func_190916_E();
                if (missing <= 0) continue;
                ItemStack offer = wanted.func_77946_l();
                offer.func_190920_e(missing);
                ItemStack remainder = items.insertItem(index, offer, false);
                insertedItems += missing - remainder.func_190916_E();
            }
            for (FluidStack wanted : fuel.fluids.values()) {
                int remaining = 0;
                for (IFluidTankProperties tank : fluids.getTankProperties()) {
                    FluidStack stack = tank.getContents();
                    if (stack != null && stack.isFluidEqual(wanted)) remaining += stack.amount;
                }
                if (remaining >= wanted.amount) continue;
                FluidStack offer = wanted.copy();
                offer.amount -= remaining;
                insertedFluid += fluids.fill(offer, true);
            }
        }

        boolean operated() {
            return consumedItems + consumedFluid > 0 && emitted > 0;
        }

        String evidence() {
            return machine.name + "{items=" + consumedItems + ",mb=" + consumedFluid + ",fe=" + emitted
                    + ",spent_containers=" + containersExtracted + ",processing=" + tile.isProcessing()
                    + ",native_fuel_ticks=" + fuel.processingTicks + "}";
        }

        private boolean same(ItemStack stack, ItemStack wanted) {
            return wanted != null && !wanted.func_190926_b() && ItemStack.func_179545_c(stack, wanted)
                    && ItemStack.func_77970_a(stack, wanted);
        }
    }

    private static final class RainbowTrial extends MachineTrial {
        private final List<Generator> generators = new ArrayList<>();
        private final List<BlockPos> generatorPositions = new ArrayList<>();
        private final List<BlockPos> mills = new ArrayList<>();
        private TileRainbowGenerator rainbow;
        private TileCell load;
        private IEnergyStorage loadOutput;
        private Generator furnace;
        private int stage, stable, changedAt, initialIdle, poweredTicks, pausedTicks, resumedTicks;
        private long delivered, pausedConsumed, pausedEmitted;
        private int lastReceipt, loadBalance;
        private boolean cleaned;

        RainbowTrial(BlockPos at) { super("extrautils2/rainbow-generator", at); }

        private void assemble(WorldServer world, EntityPlayerMP player) {
            PackFactory.check(XU2Entries.machineEntry.value != null && XU2Entries.rainbowGenerator.value != null
                    && XU2Entries.passiveGenerator.value != null, "required XU blocks are disabled or absent");
            PackFactory.check(TileRainbowGenerator.GENERATORS.length == 16, "native rainbow generator set changed");
            IBlockState state = XU2Entries.rainbowGenerator.value.func_176223_P().func_177226_a(
                    BlockRainbowGenerator.PROPERTY_STATE, BlockRainbowGenerator.State.FULL);
            place(world, player, base, state);
            rainbow = (TileRainbowGenerator) world.func_175625_s(base);
            PackFactory.check(rainbow != null && rainbow.frequency() != TilePower.FREQUENCY_CREATIVE,
                    "rainbow ownership is missing or creative");
            load = TechnicalCoverage.emptyCell(world, player, base.func_177984_a(), EnumFacing.DOWN);
            load.setSide(EnumFacing.UP.ordinal(), 2);
            loadOutput = PackFactory.cap(world, base.func_177984_a(), CapabilityEnergy.ENERGY, EnumFacing.UP);
            for (int index = 0; index < TileRainbowGenerator.GENERATORS.length; index++) {
                Machine machine = TileRainbowGenerator.GENERATORS[index];
                PackFactory.check(machine != null && MachineRegistry.getMachine(machine.name) == machine,
                        "rainbow subtype is not actually registered=" + index);
                BlockPos at = base.func_177982_a(8 + index % 4 * 8, 0, 8 + index / 4 * 8);
                generatorPositions.add(at);
                Generator generator = new Generator(world, player, at, machine);
                generators.add(generator);
                PackFactory.check(generator.tile.frequency() == rainbow.frequency(),
                        "generator and rainbow owner frequencies differ=" + machine.name);
                if (machine == XUMachineGenerators.FURNACE_GENERATOR) furnace = generator;
            }
            PackFactory.check(furnace != null, "native rainbow set lacks furnace subtype");
            // Real fire mills keep this independent of residual GP demand from earlier suites.
            for (int index = 0; index < 4; index++) {
                BlockPos at = base.func_177982_a(-8 - index * 3, 0, 8);
                mills.add(at);
                PackFactory.set(world, at.func_177979_c(2), "minecraft:netherrack");
                PackFactory.set(world, at.func_177977_b(), "minecraft:fire");
                place(world, player, at, GeneratorType.FIRE.getMyBlockState());
                TilePassiveGenerator mill = (TilePassiveGenerator) world.func_175625_s(at);
                PackFactory.check(mill.frequency() == rainbow.frequency() && mill.getPower() < 0,
                        "supporting native GP fire mill failed");
            }
        }

        private boolean allOperating(boolean includeFurnace) {
            for (Generator generator : generators) {
                if (generator == furnace && !includeFurnace) continue;
                if (!generator.operated() || !generator.tile.isProcessing()) return false;
            }
            return true;
        }

        private String evidence() {
            StringBuilder result = new StringBuilder();
            for (Generator generator : generators) {
                if (result.length() > 0) result.append(' ');
                result.append(generator.evidence());
            }
            return result.toString();
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                assemble(world, player);
                for (Generator generator : generators) if (generator != furnace) generator.feed();
                return null;
            }
            for (Generator generator : generators) generator.observe();
            int stored = load.getEnergyStored(EnumFacing.UP);
            int received = stored - loadBalance;
            PackFactory.check(received >= 0, "rainbow receiving cell lost energy outside its output handler");
            int extracted = loadOutput.extractEnergy(Integer.MAX_VALUE, false);
            loadBalance = load.getEnergyStored(EnumFacing.UP);
            PackFactory.check(stored - loadBalance == extracted,
                    "rainbow receiving cell extraction balance mismatch");
            lastReceipt = received;
            delivered += received;
            if (stage == 0) {
                PackFactory.check(!rainbow.providing && received == 0 && !furnace.operated(),
                        "rainbow generated with its furnace subtype unfuelled");
                stable = allOperating(false) ? stable + 1 : 0;
                if (stable >= 40) {
                    initialIdle = stable;
                    stage = 1;
                    stable = 0;
                }
            } else if (stage == 1) {
                stable = allOperating(true) && rainbow.providing && received > 0 ? stable + 1 : 0;
                if (stable >= 40) {
                    poweredTicks = stable;
                    stage = 2;
                    changedAt = tick;
                    stable = 0;
                }
            } else if (stage == 2) {
                if (!furnace.tile.isProcessing() && furnace.tile.totalTime == 0
                        && furnace.remainingItems() == 0 && !rainbow.providing && received == 0) {
                    pausedConsumed = furnace.consumedItems;
                    pausedEmitted = furnace.emitted;
                    stage = 3;
                    stable = 0;
                }
                PackFactory.check(tick - changedAt <= furnace.fuel.processingTicks * 2 + 160,
                        "furnace did not naturally exhaust its bounded queued fuel");
            } else if (stage == 3) {
                PackFactory.check(!rainbow.providing && received == 0 && !furnace.tile.isProcessing()
                        && furnace.consumedItems == pausedConsumed && furnace.emitted == pausedEmitted,
                        "starved furnace or rainbow continued operating during pause");
                if (++stable >= 40) {
                    pausedTicks = stable;
                    stage = 4;
                    stable = 0;
                }
            } else if (stage == 4) {
                stable = allOperating(true) && rainbow.providing && received > 0 ? stable + 1 : 0;
                if (stable >= 40) {
                    resumedTicks = stable;
                    PackFactory.check(furnace.consumedItems > pausedConsumed && furnace.emitted > pausedEmitted,
                            "restored furnace did not consume new fuel and generate new FE");
                    return "PASS native_subtypes=16 registered=true owner_frequency=" + rainbow.frequency()
                            + " unfuelled_idle_ticks=" + initialIdle + " continuous_powered_ticks=" + poweredTicks
                            + " natural_starvation_pause_ticks=" + pausedTicks + " resumed_powered_ticks=" + resumedTicks
                            + " actual_rainbow_cell_fe=" + delivered + " supporting_fire_mills=" + mills.size()
                            + " normal_ticks=" + tick + " generators=" + evidence();
                }
            }
            for (Generator generator : generators) {
                if (generator != furnace || stage == 1 || stage == 4) generator.feed();
            }
            return null;
        }

        void cleanup(WorldServer world) {
            if (cleaned) return;
            for (BlockPos at : generatorPositions) world.func_175698_g(at);
            for (BlockPos at : mills) {
                world.func_175698_g(at);
                world.func_175698_g(at.func_177977_b());
            }
            if (rainbow != null) world.func_175698_g(base);
            cleaned = true;
        }

        @Override String timeout() {
            return "FAIL stage=" + stage + " stable_ticks=" + stable + " providing="
                    + (rainbow != null && rainbow.providing) + " actual_rainbow_cell_fe=" + delivered
                    + " last_cell_receipt=" + lastReceipt + " generators=" + evidence();
        }
    }
}
