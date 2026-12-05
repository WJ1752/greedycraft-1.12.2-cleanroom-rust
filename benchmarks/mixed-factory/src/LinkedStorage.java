package qa.flow;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import cofh.thermalexpansion.block.machine.BlockMachine;
import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityController;
import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntitySlave;
import com.jaquadro.minecraft.storagedrawers.core.ModBlocks;
import crazypants.enderio.base.machine.modes.IoMode;
import crazypants.enderio.machines.machine.tank.TileTank;
import crazypants.enderio.powertools.machine.capbank.CapBankType;
import crazypants.enderio.powertools.machine.capbank.TileCapBank;
import de.ellpeck.actuallyadditions.mod.blocks.InitBlocks;
import de.ellpeck.actuallyadditions.mod.blocks.metalists.TheMiscBlocks;
import de.ellpeck.actuallyadditions.mod.tile.TileEntityLavaFactoryController;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

final class LinkedStorage {
    static final String GROUP = "linked-storage";
    private static final List<MachineTrial> trials = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick, BiConsumer<String,String> record) {
        if (tick == 0) {
            trials.clear();
            trials.add(new LavaFactory(origin.func_177982_a(-25, 10, -16)));
            CapBankType[] banks = {CapBankType.SIMPLE, CapBankType.ACTIVATED, CapBankType.VIBRANT};
            for (int i = 0; i < banks.length; i++) trials.add(new Bank(origin.func_177982_a(-12 + i * 8, 10, -16), banks[i]));
            trials.add(new Tanks(origin.func_177982_a(16, 10, -16)));
            trials.add(new Drawers("storagedrawers/standard", origin.func_177982_a(-28, 12, 14), ModBlocks.basicDrawers, false));
            trials.add(new Drawers("storagedrawers/compacting", origin.func_177982_a(-10, 12, 14), ModBlocks.compDrawers, true));
            trials.add(new Drawers("compactdrawers/compacting", origin.func_177982_a(8, 12, 14), net.samtrion.compactdrawers.core.ModBlocks.compactDrawer2By1, true));
            trials.add(new FluidDrawer(origin.func_177982_a(26, 12, 14)));
            trials.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        return MachineTrial.update(trials, world, player, tick, 400, record);
    }

    private static void place(WorldServer world, EntityPlayerMP player, BlockPos pos, Block block, int meta) {
        IBlockState state = block.func_176203_a(meta);
        world.func_175656_a(pos, state);
        block.func_180633_a(world, pos, state, player, new ItemStack(block, 1, meta));
    }

    private static final class LavaFactory extends MachineTrial {
        private int supplied;
        LavaFactory(BlockPos base) { super("actuallyadditions/lava-factory", base); }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            BlockPos output = base.func_177984_a();
            if (tick == 0) {
                PackFactory.check(world.func_175623_d(output), "output must start empty");
                place(world, player, base, InitBlocks.blockLavaFactoryController, 0);
                for (EnumFacing facing : EnumFacing.Plane.HORIZONTAL) {
                    place(world, player, output.func_177972_a(facing), InitBlocks.blockMisc, TheMiscBlocks.LAVA_FACTORY_CASE.ordinal());
                }
            }
            TileEntityLavaFactoryController tile = (TileEntityLavaFactoryController)world.func_175625_s(base);
            IEnergyStorage energy = PackFactory.cap(world, base, CapabilityEnergy.ENERGY, EnumFacing.DOWN);
            if (supplied < TileEntityLavaFactoryController.ENERGY_USE) {
                supplied += energy.receiveEnergy(TileEntityLavaFactoryController.ENERGY_USE - supplied, false);
            }
            if (tile.isMultiblock() != TileEntityLavaFactoryController.HAS_LAVA) return null;
            PackFactory.check(supplied - energy.getEnergyStored() == TileEntityLavaFactoryController.ENERGY_USE
                && world.func_180495_p(output).func_177230_c() == Blocks.field_150353_l, "unexpected lava or energy balance");
            return "PASS consumedFE=" + supplied + " output=" + output + " minecraft:lava";
        }
    }

    private static final class Bank extends MachineTrial {
        private final CapBankType tier;
        private int sent;
        Bank(BlockPos base, CapBankType tier) {
            super("enderio/cap-bank-" + tier.name().toLowerCase(java.util.Locale.ROOT), base);
            this.tier = tier;
        }
        String step(WorldServer world, EntityPlayerMP player, int tick) {
            BlockPos second = base.func_177974_f();
            BlockPos receiver = second.func_177974_f();
            if (tick == 0) {
                int meta = CapBankType.getMetaFromType(tier);
                Block bank = PackFactory.block("enderio:block_cap_bank");
                place(world, player, base, bank, meta);
                place(world, player, second, bank, meta);
                place(world, player, receiver, PackFactory.block("thermalexpansion:machine"), BlockMachine.Type.FURNACE.getMetadata());
            }
            TileCapBank left = (TileCapBank)world.func_175625_s(base), right = (TileCapBank)world.func_175625_s(second);
            if (left.getNetwork() == null || left.getNetwork() != right.getNetwork() || left.getNetwork().getMembers().size() != 2) return null;
            long capacity = left.getNetwork().getMaxEnergyStoredL();
            PackFactory.check(capacity == 2L * tier.getMaxEnergyStored(), "merged capacity=" + capacity);
            IEnergyStorage sink = PackFactory.cap(world, receiver, CapabilityEnergy.ENERGY, EnumFacing.WEST);
            if (sent == 0) {
                left.setIoMode(EnumFacing.WEST, IoMode.PULL);
                right.setIoMode(EnumFacing.EAST, IoMode.PUSH);
                PackFactory.check(sink.getEnergyStored() == 0 && left.getNetwork().getEnergyStoredL() == 0, "fixture already powered");
                sent = PackFactory.cap(world, base, CapabilityEnergy.ENERGY, EnumFacing.WEST).receiveEnergy(400, false);
            }
            if (sent == 0 || sink.getEnergyStored() != sent || left.getNetwork().getEnergyStoredL() != 0) return null;
            return "PASS banks=2 capacity=" + capacity + " FE sent=" + sent + " delivered=" + sink.getEnergyStored();
        }
    }

    private static final class Tanks extends MachineTrial {
        private int filled;
        Tanks(BlockPos base) { super("enderio/tank-transfer", base); }
        String step(WorldServer world, EntityPlayerMP player, int tick) {
            BlockPos target = base.func_177974_f();
            if (tick == 0) {
                Block block = PackFactory.block("enderio:block_tank");
                place(world, player, base, block, 0);
                place(world, player, target, block, 0);
                ((TileTank)world.func_175625_s(base)).setIoMode(EnumFacing.EAST, IoMode.PUSH);
                ((TileTank)world.func_175625_s(target)).setIoMode(EnumFacing.WEST, IoMode.PULL);
                filled = PackFactory.cap(world, base, PackFactory.FLUID, EnumFacing.WEST).fill(new FluidStack(FluidRegistry.WATER, 1000), true);
                PackFactory.check(filled == 1000, "source accepted mB=" + filled);
            }
            IFluidHandler output = PackFactory.cap(world, target, PackFactory.FLUID, EnumFacing.EAST);
            FluidStack water = new FluidStack(FluidRegistry.WATER, filled);
            FluidStack available = output.drain(water, false);
            if (available == null || available.amount != filled) return null;
            FluidStack removed = output.drain(water, true);
            PackFactory.check(removed != null && removed.amount == filled, "remote drain failed");
            return "PASS source filled=" + filled + " mB water, destination drained=" + removed.amount + " mB";
        }
    }

    private static final class Drawers extends MachineTrial {
        private final Block drawer;
        private final boolean compact;
        Drawers(String id, BlockPos base, Block drawer, boolean compact) {
            super(id, base);
            this.drawer = drawer;
            this.compact = compact;
        }
        String step(WorldServer world, EntityPlayerMP player, int tick) {
            BlockPos middle = base.func_177974_f(), slave = middle.func_177974_f();
            if (tick == 0) {
                place(world, player, middle, drawer, 0);
                place(world, player, slave, ModBlocks.controllerSlave, 0);
                place(world, player, base, ModBlocks.controller, 0);
            }
            if (tick < 40) return null;
            TileEntityController controller = (TileEntityController)world.func_175625_s(base);
            controller.updateCache();
            if (((TileEntitySlave)world.func_175625_s(slave)).getController() != controller) return null;
            IItemHandler port = PackFactory.cap(world, base, PackFactory.ITEM, EnumFacing.WEST);
            ItemStack input = compact ? new ItemStack(Items.field_151042_j, 9) : new ItemStack(Items.field_151045_i, 4);
            ItemStack expected = compact ? new ItemStack(Blocks.field_150339_S, 1) : input.func_77946_l();
            PackFactory.check(ItemHandlerHelper.insertItemStacked(port, input.func_77946_l(), false).func_190926_b(), "controller rejected " + input);
            IItemHandler exit = PackFactory.cap(world, slave, PackFactory.ITEM, EnumFacing.EAST);
            for (int i = 0; i < exit.getSlots(); i++) {
                if (!ItemStack.func_179545_c(exit.getStackInSlot(i), expected)) continue;
                ItemStack result = exit.extractItem(i, expected.func_190916_E(), false);
                PackFactory.check(result.func_190916_E() == expected.func_190916_E() && ItemStack.func_179545_c(result, expected), "incorrect slave output " + result);
                for (int slot = 0; slot < port.getSlots(); slot++) PackFactory.check(port.getStackInSlot(slot).func_190926_b(), "items remained after withdrawal");
                return "PASS controller input=" + input + " physical drawer=" + drawer.getRegistryName() + " slave output=" + result;
            }
            return "FAIL linked slave did not expose " + expected;
        }
    }

    private static final class FluidDrawer extends MachineTrial {
        FluidDrawer(BlockPos base) { super("fluiddrawers/controller-tank", base); }
        String step(WorldServer world, EntityPlayerMP player, int tick) {
            BlockPos tank = base.func_177974_f();
            if (tick == 0) {
                place(world, player, tank, xyz.phanta.fluiddrawers.init.FdBlocks.TANK, 0);
                place(world, player, base, ModBlocks.controller, 0);
            }
            if (tick < 40) return null;
            ((TileEntityController)world.func_175625_s(base)).updateCache();
            IFluidHandler controller = PackFactory.cap(world, base, PackFactory.FLUID, EnumFacing.WEST);
            IFluidHandler remote = PackFactory.cap(world, tank, PackFactory.FLUID, EnumFacing.EAST);
            FluidStack water = new FluidStack(FluidRegistry.WATER, 1000);
            int simulated = controller.fill(water, false);
            if (simulated == 0) return null;
            PackFactory.check(simulated == 1000 && controller.drain(1000, false) == null
                && remote.drain(1000, false) == null, "fill simulation changed the controller or physical drawer");
            int accepted = controller.fill(water, true);
            FluidStack visible = remote.drain(water, false);
            PackFactory.check(visible != null && visible.amount == accepted && visible.getFluid() == FluidRegistry.WATER,
                "physical drawer does not expose controller input accepted=" + accepted + " visible=" + visible);
            FluidStack actual = remote.drain(water, true);
            // The typed drain overload returns a zero-sized stack when this addon is empty.
            PackFactory.check(accepted == 1000 && actual != null && actual.amount == 1000 && actual.getFluid() == FluidRegistry.WATER
                && controller.drain(1000, false) == null && remote.drain(1000, false) == null,
                "controller and drawer fluid balance mismatch accepted=" + accepted + " actual=" + actual);
            return "PASS controller accepted=" + accepted + " mB water, physical drawer delivered=" + actual.amount + " mB";
        }
    }
}
