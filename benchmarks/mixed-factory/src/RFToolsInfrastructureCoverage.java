package qa.flow;

import cofh.thermalexpansion.block.machine.BlockMachine;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import mcjty.lib.typed.TypedMap;
import mcjty.rftools.blocks.endergen.EndergenicSetup;
import mcjty.rftools.blocks.endergen.EndergenicTileEntity;
import mcjty.rftools.blocks.endergen.PearlInjectorTileEntity;
import mcjty.rftoolscontrol.api.code.Opcode;
import mcjty.rftoolscontrol.api.parameters.BlockSide;
import mcjty.rftoolscontrol.api.parameters.Inventory;
import mcjty.rftoolscontrol.api.parameters.Parameter;
import mcjty.rftoolscontrol.api.parameters.ParameterType;
import mcjty.rftoolscontrol.api.parameters.ParameterValue;
import mcjty.rftoolscontrol.blocks.ModBlocks;
import mcjty.rftoolscontrol.blocks.processor.ProcessorContainer;
import mcjty.rftoolscontrol.blocks.processor.ProcessorTileEntity;
import mcjty.rftoolscontrol.items.ModItems;
import mcjty.rftoolscontrol.logic.Connection;
import mcjty.rftoolscontrol.logic.grid.GridInstance;
import mcjty.rftoolscontrol.logic.grid.ProgramCardInstance;
import mcjty.rftoolscontrol.logic.registry.Functions;
import mcjty.rftoolscontrol.logic.registry.Opcodes;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

final class RFToolsInfrastructureCoverage {
    static final String GROUP = "rftools-infrastructure";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new EndergenicChain(origin));
            active.add(new ControlProgram(origin.func_177982_a(0, 0, 40)));
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        return MachineTrial.update(active, world, player, tick, 900, record);
    }

    private static void place(WorldServer world, EntityPlayerMP player, BlockPos at, Block block) {
        IBlockState state = block.func_176223_P();
        world.func_180501_a(at, state, 3);
        block.func_180633_a(world, at, state, player, new ItemStack(block));
    }

    private static TileEntity tile(WorldServer world, BlockPos at) {
        return Objects.requireNonNull(world.func_175625_s(at), "missing tile at " + at);
    }

    private static void clear(WorldServer world, BlockPos at) {
        for (int x = -2; x <= 2; x++) for (int y = -2; y <= 2; y++) {
            for (int z = -2; z <= 2; z++) world.func_175698_g(at.func_177982_a(x, y, z));
        }
    }

    private static final class EndergenicChain extends MachineTrial {
        private static final int PEARLS = 8;
        private final BlockPos[] generators = new BlockPos[4];
        private final EndergenicTileEntity[] tiles = new EndergenicTileEntity[4];
        private final IEnergyStorage[] sinks = new IEnergyStorage[4];
        private final int[] delivered = new int[4];
        private final List<Integer> arrivalOrder = new ArrayList<>();
        private PearlInjectorTileEntity injector;
        private int target = -1, sentAt, pulseUntil = -1, retryAt = 20;
        private int consecutiveHops, totalHops, injectionSignals, retries, finishAt = -1;
        private int remaining = PEARLS;

        EndergenicChain(BlockPos at) { super("rftools/endergenic-four-node-chain", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) setup(world, player);
            if (pulseUntil >= 0 && tick >= pulseUntil) clearPulses(world);
            remaining = injector.getInventoryHelper().getStackInSlot(0).func_190916_E();
            for (int n = 0; n < sinks.length; n++) {
                int stored = sinks[n].getEnergyStored();
                PackFactory.check(stored >= delivered[n], "idle FE sink lost energy at node " + n);
                delivered[n] = stored;
            }
            if (finishAt >= 0) {
                if (tick < finishAt + 10 || !allIdle()) return null;
                for (int n = 0; n < delivered.length; n++) {
                    PackFactory.check(delivered[n] > 0, "node did not export generated FE: " + n);
                }
                PackFactory.check(remaining < PEARLS, "injector did not consume a physical ender pearl");
                return "PASS nodes=4 native_distance_ticks=9 consecutive_hops=" + consecutiveHops
                    + " total_hops=" + totalHops + " arrival_order=" + arrivalOrder
                    + " pearls_consumed=" + (PEARLS - remaining) + " injection_signals=" + injectionSignals
                    + " natural_loss_retries=" + retries + " sink_fe=" + Arrays.toString(delivered)
                    + " initial_generator_fe=0 initial_sink_fe=0 external_fe_supplied=0"
                    + " inputs=physical_redstone_edges normal_server_ticks=" + tick;
            }
            if (target >= 0) {
                if (tiles[target].getChargingMode() == -1) {
                    consecutiveHops++;
                    totalHops++;
                    arrivalOrder.add(target);
                    if (consecutiveHops >= 8) {
                        finishAt = tick;
                        target = -1;
                        return null;
                    }
                    int source = target;
                    target = (source + 1) % tiles.length;
                    PackFactory.check(tiles[target].getChargingMode() == 0, "next generator is not idle");
                    pulse(world, generators[source].func_177978_c());
                    pulse(world, generators[target].func_177978_c());
                    pulseUntil = tick + 2;
                    sentAt = tick;
                } else if (tick > sentAt + 24) {
                    // Holding has a configured natural loss chance. A real discarded
                    // pearl requires another inventory pearl and a new complete lap.
                    retries++;
                    consecutiveHops = 0;
                    target = -1;
                    retryAt = tick + 20;
                    clearPulses(world);
                }
                return null;
            }
            if (tick >= retryAt && allIdle()) {
                if (remaining == 0) return "FAIL injector exhausted its real pearl supply " + status();
                injectionSignals++;
                target = 1;
                pulse(world, generators[target].func_177978_c());
                pulse(world, base.func_177982_a(-1, -1, 0));
                pulseUntil = tick + 2;
                sentAt = tick;
            }
            return null;
        }

        private void setup(WorldServer world, EntityPlayerMP player) {
            generators[0] = base;
            generators[1] = base.func_177982_a(24, 0, 0);
            generators[2] = base.func_177982_a(24, 0, 24);
            generators[3] = base.func_177982_a(0, 0, 24);
            Block furnace = PackFactory.block("thermalexpansion:machine");
            int meta = BlockMachine.Type.FURNACE.getMetadata();
            for (int n = 0; n < generators.length; n++) {
                BlockPos at = generators[n];
                clear(world, at);
                place(world, player, at, EndergenicSetup.endergenicBlock);
                tiles[n] = (EndergenicTileEntity) tile(world, at);
                BlockPos sink = at.func_177974_f();
                IBlockState state = furnace.func_176203_a(meta);
                world.func_175656_a(sink, state);
                furnace.func_180633_a(world, sink, state, player, new ItemStack(furnace, 1, meta));
                sinks[n] = PackFactory.cap(world, sink, CapabilityEnergy.ENERGY, EnumFacing.WEST);
                PackFactory.check(tiles[n].getStoredPower() == 0 && sinks[n].getEnergyStored() == 0,
                    "nonempty endergenic energy fixture at node " + n);
            }
            for (int n = 0; n < tiles.length; n++) {
                tiles[n].setDestination(generators[(n + 1) % tiles.length]);
                PackFactory.check(tiles[n].getDistanceInTicks() == 9, "unexpected native endergenic travel time");
            }
            place(world, player, base.func_177977_b(), EndergenicSetup.pearlInjectorBlock);
            injector = (PearlInjectorTileEntity) tile(world, base.func_177977_b());
            PackFactory.check(injector.findEndergenicTileEntity() == tiles[0], "injector did not find the upper generator");
            IItemHandler input = PackFactory.cap(world, base.func_177977_b(),
                CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
            PackFactory.check(ItemHandlerHelper.insertItemStacked(input, new ItemStack(Items.field_151079_bi, PEARLS),
                false).func_190926_b(), "native injector rejected ender pearl supply");
        }

        private static void pulse(WorldServer world, BlockPos at) {
            world.func_180501_a(at, PackFactory.block("minecraft:redstone_block").func_176223_P(), 3);
        }

        private void clearPulses(WorldServer world) {
            for (BlockPos at : generators) world.func_175698_g(at.func_177978_c());
            world.func_175698_g(base.func_177982_a(-1, -1, 0));
            pulseUntil = -1;
        }

        private boolean allIdle() {
            for (EndergenicTileEntity generator : tiles) if (generator.getChargingMode() != 0) return false;
            return true;
        }

        private String status() {
            int[] modes = new int[tiles.length];
            for (int n = 0; n < tiles.length; n++) modes[n] = tiles[n].getChargingMode();
            return "target=" + target + " modes=" + Arrays.toString(modes)
                + " consecutive_hops=" + consecutiveHops + " total_hops=" + totalHops
                + " pearls_consumed=" + (PEARLS - remaining) + " retries=" + retries
                + " sink_fe=" + Arrays.toString(delivered);
        }

        @Override String timeout() { return "FAIL endergenic chain timed out " + status(); }
    }

    private static final class ControlProgram extends MachineTrial {
        private ProcessorTileEntity processor;
        private IItemHandler source, destination;
        private IEnergyStorage energy;
        private long inserted, used;
        private int round, sourceCount, destinationCount, bufferCount, power, compiledOpcodes;
        private boolean initialEmptyBranch, high, lit;
        private String messages = "[]";

        ControlProgram(BlockPos at) { super("rftoolscontrol/inventory-condition-program", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) setup(world, player);
            if (tick < 20) inserted += energy.receiveEnergy(50_000, false);
            used = inserted - processor.getStoredPower();
            sourceCount = ironCount(source);
            destinationCount = ironCount(destination);
            bufferCount = 0;
            for (int slot = ProcessorContainer.SLOT_BUFFER; slot < ProcessorContainer.SLOTS; slot++) {
                ItemStack stack = processor.getInventoryHelper().getStackInSlot(slot);
                PackFactory.check(stack.func_190926_b() || stack.func_77973_b() == Items.field_151042_j,
                    "unexpected item in processor buffer");
                bufferCount += stack.func_190916_E();
            }
            power = processor.getPowerOut(EnumFacing.NORTH);
            high |= power == 15;
            lit |= world.func_180495_p(base.func_177978_c()).func_177230_c()
                == PackFactory.block("minecraft:lit_redstone_lamp");
            messages = processor.getLastMessages(12).toString();
            if (processor.getCompiledCard(0) != null) {
                compiledOpcodes = processor.getCompiledCard(0).getOpcodes().size();
            }
            if (round == 0) {
                if (tick < 20 || !messages.contains("QA_RFC_EMPTY")) return null;
                PackFactory.check(sourceCount + destinationCount + bufferCount == 0 && power == 0,
                    "empty-inventory program branch did not leave empty inventories and low output");
                initialEmptyBranch = true;
                offer(4);
                round = 1;
                high = lit = false;
                return null;
            }
            int supplied = round == 1 ? 4 : 7;
            PackFactory.check(sourceCount + destinationCount + bufferCount == supplied,
                "program violated physical item conservation");
            boolean lampOff = world.func_180495_p(base.func_177978_c()).func_177230_c()
                == PackFactory.block("minecraft:redstone_lamp");
            if (destinationCount != supplied || sourceCount != 0 || bufferCount != 0
                || !high || !lit || power != 0 || !lampOff) return null;
            PackFactory.check(messages.contains("QA_RFC_NONEMPTY") && initialEmptyBranch,
                "conditional program branches were not both observed");
            if (round == 1) {
                offer(3);
                round = 2;
                high = lit = false;
                return null;
            }
            PackFactory.check(compiledOpcodes == 13 && processor.getCpuCores().size() == 1,
                "native compiler must retain 12 grid instructions plus its terminal opcode; compiled="
                    + compiledOpcodes + " cpu_cores=" + processor.getCpuCores().size());
            PackFactory.check(used > 0, "program did not consume supplied FE");
            return "PASS native_program_card=true compiled_opcodes=" + compiledOpcodes
                + " source_grid_cells=12 compiler_terminal_opcodes=1"
                + " cpu_cores=1 inventory_reads=empty/nonempty branch_cycles=2 supplied_iron=7 source=0"
                + " processor_buffer=0 destination=7 item_conservation=true redstone=0/15/0/15/0"
                + " physical_lamp_cycles=2 input_fe=" + inserted + " consumed_fe=" + used
                + " remaining_fe=" + processor.getStoredPower() + " normal_server_ticks=" + tick
                + " program_log=" + messages;
        }

        private void setup(WorldServer world, EntityPlayerMP player) {
            clear(world, base);
            place(world, player, base, ModBlocks.processorBlock);
            place(world, player, base.func_177976_e(), PackFactory.block("minecraft:chest"));
            place(world, player, base.func_177974_f(), PackFactory.block("minecraft:chest"));
            place(world, player, base.func_177978_c(), PackFactory.block("minecraft:redstone_lamp"));
            processor = (ProcessorTileEntity) tile(world, base);
            source = PackFactory.cap(world, base.func_177976_e(), CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.EAST);
            destination = PackFactory.cap(world, base.func_177974_f(), CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.WEST);
            energy = PackFactory.cap(world, base, CapabilityEnergy.ENERGY, EnumFacing.DOWN);
            PackFactory.check(processor.getStoredPower() == 0 && PackFactory.items(source) == 0
                && PackFactory.items(destination) == 0, "nonempty processor fixture");
            ItemStack card = new ItemStack(ModItems.programCardItem);
            program().writeToNBT(card);
            PackFactory.check(ProgramCardInstance.parseInstance(card).getGridInstances().size() == 12,
                "program card did not retain its native grid format");
            processor.func_70299_a(ProcessorContainer.SLOT_EXPANSION, new ItemStack(ModItems.cpuCoreB500Item));
            processor.func_70299_a(ProcessorContainer.SLOT_CARD, card);
            PackFactory.check(processor.execute(player, ProcessorTileEntity.CMD_ALLOCATE, TypedMap.builder()
                .put(ProcessorTileEntity.PARAM_CARD, 0).put(ProcessorTileEntity.PARAM_ITEMS, 1)
                .put(ProcessorTileEntity.PARAM_VARS, 0).put(ProcessorTileEntity.PARAM_FLUID, 0).build()),
                "native GUI allocation command was rejected");
        }

        private void offer(int amount) {
            PackFactory.check(ItemHandlerHelper.insertItemStacked(source, new ItemStack(Items.field_151042_j, amount),
                false).func_190926_b(), "source chest rejected input iron");
        }

        private static int ironCount(IItemHandler inventory) {
            for (int slot = 0; slot < inventory.getSlots(); slot++) {
                ItemStack stack = inventory.getStackInSlot(slot);
                PackFactory.check(stack.func_190926_b() || stack.func_77973_b() == Items.field_151042_j,
                    "unexpected item in the program inventory");
            }
            return PackFactory.items(inventory);
        }

        @Override String timeout() {
            return "FAIL processor program timed out round=" + round + " source=" + sourceCount
                + " destination=" + destinationCount + " buffer=" + bufferCount
                + " redstone=" + power + " high_observed=" + high + " lamp_lit_observed=" + lit
                + " compiled_opcodes=" + compiledOpcodes + " input_fe=" + inserted
                + " consumed_fe=" + used + " program_log=" + messages;
        }
    }

    private static ProgramCardInstance program() {
        ProgramCardInstance card = ProgramCardInstance.newInstance();
        Inventory input = new Inventory(null, EnumFacing.WEST, EnumFacing.EAST);
        Inventory output = new Inventory(null, EnumFacing.EAST, EnumFacing.WEST);
        Parameter north = constant(ParameterType.PAR_SIDE, new BlockSide(null, EnumFacing.NORTH));
        instruction(card, 1, 0, Opcodes.EVENT_TIMER, Connection.DOWN, null,
            constant(ParameterType.PAR_INTEGER, 5), constant(ParameterType.PAR_BOOLEAN, true));
        instruction(card, 1, 1, Opcodes.EVAL_COUNTINV, Connection.DOWN, null,
            constant(ParameterType.PAR_INVENTORY, input), constant(ParameterType.PAR_INTEGER, 0),
            constant(ParameterType.PAR_ITEM, new ItemStack(Items.field_151042_j)),
            constant(ParameterType.PAR_BOOLEAN, false), constant(ParameterType.PAR_BOOLEAN, false));
        instruction(card, 1, 2, Opcodes.TEST_GT, Connection.RIGHT, Connection.LEFT_NEG,
            Parameter.builder().type(ParameterType.PAR_INTEGER).value(ParameterValue.function(Functions.LASTINT)).build(),
            constant(ParameterType.PAR_INTEGER, 0));
        instruction(card, 0, 2, Opcodes.DO_REDSTONE, Connection.DOWN, null, north, constant(ParameterType.PAR_INTEGER, 0));
        instruction(card, 0, 3, Opcodes.DO_LOG, Connection.DOWN, null, constant(ParameterType.PAR_STRING, "QA_RFC_EMPTY"));
        instruction(card, 0, 4, Opcodes.DO_STOP, null, null);
        instruction(card, 2, 2, Opcodes.DO_REDSTONE, Connection.DOWN, null, north, constant(ParameterType.PAR_INTEGER, 15));
        instruction(card, 2, 3, Opcodes.DO_LOG, Connection.DOWN, null, constant(ParameterType.PAR_STRING, "QA_RFC_NONEMPTY"));
        instruction(card, 2, 4, Opcodes.DO_FETCHITEMS, Connection.DOWN, null,
            constant(ParameterType.PAR_INVENTORY, input), constant(ParameterType.PAR_INTEGER, 0),
            constant(ParameterType.PAR_ITEM, new ItemStack(Items.field_151042_j)),
            constant(ParameterType.PAR_INTEGER, 64), constant(ParameterType.PAR_INTEGER, 0),
            constant(ParameterType.PAR_BOOLEAN, false), constant(ParameterType.PAR_BOOLEAN, false));
        instruction(card, 2, 5, Opcodes.DO_PUSHITEMS, Connection.DOWN, null,
            constant(ParameterType.PAR_INVENTORY, output), constant(ParameterType.PAR_INTEGER, 0),
            constant(ParameterType.PAR_INTEGER, 64), constant(ParameterType.PAR_INTEGER, 0));
        instruction(card, 2, 6, Opcodes.DO_DELAY, Connection.DOWN, null, constant(ParameterType.PAR_INTEGER, 8));
        instruction(card, 2, 7, Opcodes.DO_STOP, null, null);
        return card;
    }

    private static Parameter constant(ParameterType type, Object value) {
        return Parameter.builder().type(type).value(ParameterValue.constant(value)).build();
    }

    private static void instruction(ProgramCardInstance card, int x, int y, Opcode opcode,
                                    Connection yes, Connection no, Parameter... parameters) {
        GridInstance.Builder builder = GridInstance.builder(opcode.getId()).primaryConnection(yes).secondaryConnection(no);
        for (Parameter parameter : parameters) builder.parameter(parameter);
        card.putGridInstance(x, y, builder.build());
    }
}
