package qa.flow;

import com.rwtema.extrautils2.api.resonator.IResonatorRecipe;
import com.rwtema.extrautils2.backend.XUBlockStateCreator;
import com.rwtema.extrautils2.backend.entries.XU2Entries;
import com.rwtema.extrautils2.blocks.BlockPassiveGenerator.GeneratorType;
import com.rwtema.extrautils2.crafting.ResonatorRecipe;
import com.rwtema.extrautils2.power.PowerManager;
import com.rwtema.extrautils2.power.PowerManager.PowerFreq;
import com.rwtema.extrautils2.quarry.TileQuarry;
import com.rwtema.extrautils2.quarry.TileQuarryProxy;
import com.rwtema.extrautils2.tile.TilePassiveGenerator;
import com.rwtema.extrautils2.tile.TilePower;
import com.rwtema.extrautils2.tile.TileResonator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

final class ExtraUtilitiesFunctional {
    static final String GROUP = "extra-utilities";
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
            if (trial.done && trial instanceof GridPowerTrial) ((GridPowerTrial)trial).cleanup(world);
            if (trial.done && trial instanceof QuarryTrial) ((QuarryTrial)trial).cleanup(world);
        }
        return complete;
    }

    static void add(List<MachineTrial> trials, BlockPos origin) {
        trials.add(new QuarryTrial(origin));
        trials.add(new GridPowerTrial(origin.func_177982_a(0, 0, 12)));
    }

    private static void place(WorldServer world, EntityPlayerMP player, BlockPos at, IBlockState state) {
        world.func_175656_a(at, state);
        Block block = state.func_177230_c();
        block.func_180633_a(world, at, state, player, new ItemStack(block, 1, block.func_176201_c(state)));
    }

    private static TileEntity tile(WorldServer world, BlockPos at) {
        TileEntity tile = world.func_175625_s(at);
        PackFactory.check(tile != null, "missing tile at " + at);
        return tile;
    }

    private static NBTTagCompound state(TileEntity tile) {
        return tile.func_189515_b(new NBTTagCompound());
    }

    private static int count(IInventory inventory) {
        int count = 0;
        for (int slot = 0; slot < inventory.func_70302_i_(); slot++) {
            count += inventory.func_70301_a(slot).func_190916_E();
        }
        return count;
    }

    private static final class QuarryTrial extends MachineTrial {
        private TileQuarry quarry;
        private IEnergyStorage energy;
        private IInventory output;
        private int stage, changedAt, inserted, stoppedEnergy, stoppedOutput;
        private long stoppedMined;
        private boolean cleaned;

        QuarryTrial(BlockPos pos) {
            super("extrautils2/quantum-quarry", pos);
        }

        private void proxy(WorldServer world, EntityPlayerMP player, EnumFacing side) {
            IBlockState state = XU2Entries.quarry_proxy.value.func_176223_P()
                .func_177226_a(XUBlockStateCreator.ROTATION_ALL, side.func_176734_d());
            place(world, player, base.func_177972_a(side), state);
            PackFactory.check(((TileQuarryProxy)tile(world, base.func_177972_a(side))).getParent() == quarry,
                "quarry actuator did not find its parent on " + side);
        }

        private long mined() {
            return state(quarry).func_74763_f("mined");
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                place(world, player, base, XU2Entries.quarry.value.func_176223_P());
                quarry = (TileQuarry)tile(world, base);
                for (EnumFacing side : EnumFacing.values()) if (side != EnumFacing.UP) proxy(world, player, side);
                PackFactory.check(!quarry.hasNearbyBlocks(), "incomplete quarry unexpectedly assembled");
                PackFactory.set(world, base.func_177981_b(2), "minecraft:chest");
                output = (IInventory)tile(world, base.func_177981_b(2));
                PackFactory.check(count(output) == 0 && mined() == 0, "quarry fixture is not empty");
                energy = ((TileQuarryProxy)tile(world, base.func_177974_f())).getEnergyHandler();
                PackFactory.check(energy.getEnergyStored() == 0, "quarry fixture contains energy");
                int requested = TileQuarry.ENERGY_PER_OPERATION * 10;
                int simulated = energy.receiveEnergy(requested, true);
                PackFactory.check(simulated > 0 && energy.getEnergyStored() == 0, "quarry simulation changed FE");
                inserted = energy.receiveEnergy(requested, false);
                PackFactory.check(inserted == simulated && energy.getEnergyStored() == inserted,
                    "quarry actuator FE receipt mismatch");
                return null;
            }
            if (stage == 0 && tick >= 40) {
                PackFactory.check(energy.getEnergyStored() == inserted && mined() == 0 && count(output) == 0,
                    "incomplete quarry consumed FE or generated output");
                proxy(world, player, EnumFacing.UP);
                PackFactory.check(quarry.hasNearbyBlocks(), "six native actuators did not assemble");
                stage = 1;
            } else if (stage == 1 && mined() > 0 && count(output) > 0) {
                stoppedMined = mined();
                stoppedEnergy = energy.getEnergyStored();
                stoppedOutput = count(output);
                PackFactory.check(inserted - stoppedEnergy == stoppedMined * TileQuarry.ENERGY_PER_OPERATION,
                    "quarry FE debit does not match native mined count");
                world.func_175698_g(base.func_177984_a());
                PackFactory.check(!quarry.hasNearbyBlocks(), "quarry remained assembled after removing actuator");
                changedAt = tick;
                stage = 2;
            } else if (stage == 2 && tick >= changedAt + 40) {
                PackFactory.check(energy.getEnergyStored() == stoppedEnergy && mined() == stoppedMined
                    && count(output) == stoppedOutput, "disconnected quarry continued mining");
                proxy(world, player, EnumFacing.UP);
                PackFactory.check(quarry.hasNearbyBlocks(), "quarry did not reassemble");
                stage = 3;
            } else if (stage == 3 && mined() > stoppedMined && count(output) > stoppedOutput) {
                long mined = mined();
                int consumed = inserted - energy.getEnergyStored();
                PackFactory.check(consumed == mined * TileQuarry.ENERGY_PER_OPERATION,
                    "resumed quarry FE debit does not match native mined count");
                return "PASS native_actuators=6 incomplete_idle_ticks=40 disconnected_idle_ticks=40"
                    + " mined=" + mined + " inventory_output=" + count(output) + " inserted_fe=" + inserted
                    + " consumed_fe=" + consumed + " native_cost_per_block=" + TileQuarry.ENERGY_PER_OPERATION
                    + " resumed=true";
            }
            return null;
        }

        void cleanup(WorldServer world) {
            if (cleaned || quarry == null) return;
            world.func_175698_g(base.func_177984_a());
            cleaned = true;
        }

        @Override String timeout() {
            return "FAIL stage=" + stage + " assembled=" + (quarry != null && quarry.hasNearbyBlocks())
                + " mined=" + (quarry == null ? -1 : mined()) + " output=" + (output == null ? -1 : count(output))
                + " inserted_fe=" + inserted + " remaining_fe=" + (energy == null ? -1 : energy.getEnergyStored());
        }
    }

    private static final class GridPowerTrial extends MachineTrial {
        private final List<BlockPos> mills = new ArrayList<>();
        private TileResonator resonator;
        private IItemHandler inventory;
        private IResonatorRecipe recipe;
        private ItemStack input, expected;
        private int stage, changedAt, idleProgress, pausedProgress, consumedInputs;
        private float generated, drained;
        private boolean cleaned;

        GridPowerTrial(BlockPos pos) {
            super("extrautils2/grid-power-resonator", pos);
            for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) {
                mills.add(pos.func_177982_a(8 + x * 3, 0, 8 + z * 3));
            }
        }

        private void power(WorldServer world, EntityPlayerMP player, boolean enabled) {
            for (BlockPos mill : mills) {
                if (enabled) {
                    PackFactory.set(world, mill.func_177979_c(2), "minecraft:netherrack");
                    PackFactory.set(world, mill.func_177977_b(), "minecraft:fire");
                    place(world, player, mill, GeneratorType.FIRE.getMyBlockState());
                    TilePassiveGenerator generator = (TilePassiveGenerator)tile(world, mill);
                    PackFactory.check(generator.frequency() == resonator.frequency()
                        && generator.getPower() < 0, "native GP ownership or fire mill generation failed");
                } else {
                    world.func_175698_g(mill);
                    world.func_175698_g(mill.func_177977_b());
                }
            }
        }

        private int progress() {
            return state(resonator).func_74762_e("Progress");
        }

        private int count(ItemStack wanted) {
            int result = 0;
            for (int slot = 0; slot < inventory.getSlots(); slot++) {
                ItemStack stack = inventory.getStackInSlot(slot);
                if (!stack.func_190926_b() && ItemStack.func_179545_c(stack, wanted)
                    && ItemStack.func_77970_a(stack, wanted)) result += stack.func_190916_E();
            }
            return result;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                place(world, player, base, XU2Entries.resonator.value.func_176223_P());
                resonator = (TileResonator)tile(world, base);
                PackFactory.check(resonator.frequency() != TilePower.FREQUENCY_CREATIVE,
                    "resonator unexpectedly uses creative GP frequency");
                recipe = TileResonator.resonatorRecipes.stream()
                    .filter(value -> value instanceof ResonatorRecipe && !value.shouldAddOwnerTag()
                        && value.getEnergy() >= 1_000 && value.getEnergy() <= 4_000
                        && !value.getInputs().isEmpty() && !value.getOutput().func_190926_b()
                        && value.getInputs().get(0).func_77960_j() != 32767)
                    .min(Comparator.comparingInt(IResonatorRecipe::getEnergy))
                    .orElseThrow(() -> new IllegalStateException("no bounded native resonator recipe"));
                input = recipe.getInputs().get(0).func_77946_l();
                consumedInputs = recipe.getNumberOfInputsToConsume(input);
                input.func_190920_e(consumedInputs);
                expected = recipe.getOutput(input).func_77946_l();
                PackFactory.check(!ItemStack.func_179545_c(input, expected), "resonator fixture input equals output");
                inventory = resonator.getItemHandler(EnumFacing.UP);
                PackFactory.check(ItemHandlerHelper.insertItemStacked(inventory, input.func_77946_l(), false).func_190926_b()
                    && resonator.getPotentialOutput() == recipe, "native resonator input rejected");
                return null;
            }
            PowerFreq network = PowerManager.instance.getPowerFreq(resonator.frequency());
            generated = Math.max(generated, network.getPowerCreated());
            drained = Math.max(drained, network.getPowerDrain());
            if (tick == 20) idleProgress = progress();
            if (stage == 0 && tick == 60) {
                PackFactory.check(network.getPowerCreated() == 0 && progress() == idleProgress
                    && count(input) == consumedInputs && count(expected) == 0,
                    "resonator did not remain idle without GP");
                power(world, player, true);
                stage = 1;
            } else if (stage == 1 && progress() >= idleProgress + 40) {
                PackFactory.check(generated > 0 && drained > 0 && count(expected) == 0,
                    "resonator did not consume normally generated GP");
                power(world, player, false);
                changedAt = tick;
                stage = 2;
            } else if (stage == 2 && tick == changedAt + 100) {
                PackFactory.check(network.getPowerCreated() == 0 && !resonator.active,
                    "GP network remained powered after removing every mill");
                pausedProgress = progress();
            } else if (stage == 2 && tick >= changedAt + 140) {
                PackFactory.check(progress() == pausedProgress && count(input) == consumedInputs
                    && count(expected) == 0, "unpowered resonator progressed or consumed input");
                power(world, player, true);
                stage = 3;
            } else if (stage == 3 && count(expected) == expected.func_190916_E()) {
                PackFactory.check(count(input) == 0 && generated > 0 && drained > 0,
                    "resonator output or material balance mismatch");
                return "PASS native_fire_mills=" + mills.size() + " owner_frequency=" + resonator.frequency()
                    + " generated_gp=" + generated + " drained_gp=" + drained
                    + " initial_idle_ticks=40 disconnected_idle_ticks=40 pause_progress=" + pausedProgress
                    + " resumed=true consumed_inputs=" + consumedInputs + " output=" + expected
                    + " native_recipe_energy=" + recipe.getEnergy();
            }
            return null;
        }

        void cleanup(WorldServer world) {
            if (cleaned || resonator == null) return;
            power(world, null, false);
            cleaned = true;
        }

        @Override String timeout() {
            return "FAIL stage=" + stage + " progress=" + (resonator == null ? -1 : progress())
                + " active=" + (resonator != null && resonator.active) + " generated_gp=" + generated
                + " drained_gp=" + drained + " input=" + (inventory == null ? -1 : count(input))
                + " output=" + (inventory == null ? -1 : count(expected));
        }
    }
}
