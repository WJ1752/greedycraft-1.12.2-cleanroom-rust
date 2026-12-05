package qa.flow;

import static qa.flow.BioFoundryAll.require;

import java.util.List;
import knightminer.tcomplement.common.Config;
import knightminer.tcomplement.library.TCompRegistry;
import knightminer.tcomplement.melter.MelterModule;
import knightminer.tcomplement.melter.blocks.BlockMelter;
import knightminer.tcomplement.melter.tileentity.TileAlloyTank;
import knightminer.tcomplement.melter.tileentity.TileHeater;
import knightminer.tcomplement.melter.tileentity.TileMelter;
import knightminer.tcomplement.steelworks.SteelworksModule;
import knightminer.tcomplement.steelworks.blocks.BlockHighOvenIO;
import knightminer.tcomplement.steelworks.inventory.InventoryHighOven;
import knightminer.tcomplement.steelworks.tileentity.TileHighOven;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.FurnaceRecipes;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.oredict.OreDictionary;
import slimeknights.tconstruct.library.TinkerRegistry;
import slimeknights.tconstruct.library.smeltery.AlloyRecipe;
import slimeknights.tconstruct.library.smeltery.ICastingRecipe;
import slimeknights.tconstruct.library.smeltery.MeltingRecipe;
import slimeknights.tconstruct.smeltery.TinkerSmeltery;
import slimeknights.tconstruct.smeltery.block.BlockCasting;
import slimeknights.tconstruct.smeltery.block.BlockMultiblockController;
import slimeknights.tconstruct.smeltery.block.BlockSmelteryIO;
import slimeknights.tconstruct.smeltery.tileentity.TileCasting;
import slimeknights.tconstruct.smeltery.tileentity.TileSearedFurnace;
import slimeknights.tconstruct.smeltery.tileentity.TileSmeltery;
import slimeknights.tconstruct.smeltery.tileentity.TileTank;
import slimeknights.tconstruct.smeltery.tileentity.TileTinkerTank;

final class BioFoundryTinkers {
    private static final IBlockState BRICK = TinkerSmeltery.searedBlock.func_176223_P();
    private static final IBlockState DRAIN = TinkerSmeltery.smelteryIO.func_176223_P()
            .func_177226_a(BlockSmelteryIO.TYPE, BlockSmelteryIO.IOType.DRAIN);
    private static final IBlockState SEARED_TANK = TinkerSmeltery.searedTank.func_176223_P();

    static void add(List<BioFoundryAll.Probe> probes, BlockPos origin) {
        probes.add(new Smeltery(origin.func_177982_a(-10, 0, -16)));
        probes.add(new SearedFurnace(origin.func_177982_a(0, 0, -16)));
        probes.add(new TinkerTank(origin.func_177982_a(10, 0, -16)));
        probes.add(new HighOven(origin.func_177982_a(17, 0, -6)));
        probes.add(new Melter("tcomplement/seared-melter", origin.func_177982_a(-12, 0, -7), MelterModule.melter));
        probes.add(new Melter("tcomplement/porcelain-melter", origin.func_177982_a(-6, 0, -7), MelterModule.porcelainMelter));
        probes.add(new AlloyTank("tcomplement/seared-alloy-tank", origin.func_177982_a(4, 0, -7), MelterModule.alloyTank, MelterModule.melter));
        probes.add(new AlloyTank("tcomplement/porcelain-alloy-tank", origin.func_177982_a(10, 0, -7), MelterModule.porcelainAlloyTank, MelterModule.porcelainMelter));
    }

    private static IBlockState controller(Block block) {
        return block.func_176223_P().func_177226_a(BlockMultiblockController.FACING, EnumFacing.NORTH);
    }

    private static void buildShell(WorldServer world, BlockPos floor, Block control, IBlockState shell, int radius, boolean roof, IBlockState port) {
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                boolean walls = Math.abs(x) == radius || Math.abs(z) == radius;
                if (!walls || roof) world.func_180501_a(floor.func_177982_a(x, 0, z), shell, 3);
                if (roof) world.func_180501_a(floor.func_177982_a(x, 3, z), shell, 3);
                if (walls && (roof || Math.abs(x) != Math.abs(z))) {
                    world.func_180501_a(floor.func_177982_a(x, 1, z), shell, 3);
                    world.func_180501_a(floor.func_177982_a(x, 2, z), shell, 3);
                }
            }
        }
        world.func_180501_a(floor.func_177982_a(0, 1, -radius), controller(control), 3);
        if (port != null) world.func_180501_a(floor.func_177982_a(-1, 1, -radius), port, 3);
    }

    private static IFluidHandler handler(TileEntity tile, EnumFacing side) {
        IFluidHandler handler = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, side);
        require(handler != null, "missing fluid handler at " + tile.func_174877_v());
        return handler;
    }

    private static TileTank fuelTank(WorldServer world, BlockPos pos) {
        TileTank fuel = (TileTank) world.func_175625_s(pos);
        require(fuel.getInternalTank().fill(new FluidStack(FluidRegistry.LAVA, 4000), true) == 4000,
                "fuel tank rejected lava");
        return fuel;
    }

    private static final class Smeltery extends BioFoundryAll.Probe {
        private BlockPos drainPos;
        private TileSmeltery smeltery;
        private TileTank fuel;
        private TileCasting table;
        private IInventory chest;
        private MeltingRecipe melting;
        private ICastingRecipe casting;
        private ItemStack ore;
        private ItemStack product;
        private IFluidHandler drain;
        private int fed;
        private int poured;

        Smeltery(BlockPos pos) {
            super("tconstruct/smeltery-casting", pos, 1200);
        }

        @Override void build(WorldServer world) {
            buildShell(world, pos, TinkerSmeltery.smelteryController, BRICK, 2, false, DRAIN);
            world.func_180501_a(pos.func_177982_a(1, 1, -2), SEARED_TANK, 3);
            drainPos = pos.func_177982_a(-1, 1, -2);
            BlockPos casterPos = pos.func_177982_a(-1, 0, -3);
            world.func_180501_a(casterPos, TinkerSmeltery.castingBlock.func_176223_P()
                    .func_177226_a(BlockCasting.TYPE, BlockCasting.CastingType.TABLE), 3);
            world.func_180501_a(casterPos.func_177977_b(), Blocks.field_150438_bZ.func_176223_P()
                    .func_177226_a(BlockHopper.field_176430_a, EnumFacing.DOWN), 3);
            BlockPos chestPos = casterPos.func_177979_c(2);
            world.func_180501_a(chestPos, Blocks.field_150486_ae.func_176223_P(), 3);
            table = (TileCasting) world.func_175625_s(casterPos);
            chest = (IInventory) world.func_175625_s(chestPos);
            smeltery = (TileSmeltery) world.func_175625_s(pos.func_177982_a(0, 1, -2));
            fuel = fuelTank(world, pos.func_177982_a(1, 1, -2));
        }

        @Override void start(WorldServer world) {
            smeltery.checkMultiblockStructure();
            require(smeltery.isActive(), "smeltery failed to form");
            drain = handler(world.func_175625_s(drainPos), EnumFacing.NORTH);
            for (ItemStack input : new ItemStack[] {new ItemStack(Item.func_111206_d("sakura:iron_sand")),
                    new ItemStack(Blocks.field_150366_p), new ItemStack(Items.field_151042_j)}) {
                if (input.func_190926_b()) continue;
                MeltingRecipe recipe = TinkerRegistry.getMelting(input);
                if (recipe == null) continue;
                ICastingRecipe cast = TinkerRegistry.getTableCasting(TinkerSmeltery.castIngot, recipe.getResult().getFluid());
                if (cast == null || cast.consumesCast() || cast.switchOutputs()) continue;
                melting = recipe;
                casting = cast;
                ore = input;
                product = cast.getResult(TinkerSmeltery.castIngot, recipe.getResult().getFluid());
                break;
            }
            require(melting != null && !product.func_190926_b(), "missing iron ingot casting recipe");
            table.func_70299_a(0, TinkerSmeltery.castIngot.func_77946_l());
            for (int slot = 0; slot < smeltery.func_70302_i_() && fed * melting.getResult().amount < casting.getFluidAmount(); slot++) {
                smeltery.func_70299_a(slot, ore.func_77946_l());
                fed++;
            }
        }

        @Override String measure(WorldServer world) {
            FluidStack moved = FluidUtil.tryFluidTransfer(table.fluidHandler, drain, casting.getFluidAmount(), true);
            if (moved != null) {
                require(moved.isFluidEqual(melting.getResult()), "unexpected smeltery drain fluid=" + moved.getFluid().getName());
                poured += moved.amount;
            }
            int output = SmelteryLine.count(chest, product);
            if (output == 0) return null;
            int consumed = fed - SmelteryLine.count(smeltery, ore);
            int lava = 4000 - fuel.getInternalTank().getFluidAmount();
            int stored = smeltery.getTank().getFluidAmount();
            require(smeltery.isActive() && consumed > 0 && lava > 0 && consumed * melting.getResult().amount == stored + poured,
                    "smeltery input/fuel balance mismatch");
            return "input=" + ore + " consumed=" + consumed + " lavaMb=" + lava + " castMb=" + poured
                    + " drainedProduct=" + product + " chestCount=" + output;
        }

        @Override String diagnostics() {
            return super.diagnostics() + " slots=" + smeltery.func_70302_i_() + " fed=" + fed + " pouredMb=" + poured;
        }
    }

    private static final class SearedFurnace extends BioFoundryAll.Probe {
        private TileSearedFurnace furnace;
        private TileTank fuel;
        private final ItemStack sand = new ItemStack(Blocks.field_150354_m);
        private ItemStack glass;

        SearedFurnace(BlockPos pos) {
            super("tconstruct/seared-furnace", pos, 1200);
        }

        @Override void build(WorldServer world) {
            buildShell(world, pos, TinkerSmeltery.searedFurnaceController, BRICK, 2, true, null);
            BlockPos frameTank = pos.func_177982_a(2, 1, -2);
            world.func_180501_a(frameTank, SEARED_TANK, 3);
            furnace = (TileSearedFurnace) world.func_175625_s(pos.func_177982_a(0, 1, -2));
            fuel = fuelTank(world, frameTank);
        }

        @Override void start(WorldServer world) {
            furnace.checkMultiblockStructure();
            require(furnace.isActive() && furnace.func_70302_i_() > 0, "furnace failed to form");
            glass = FurnaceRecipes.func_77602_a().func_151395_a(sand);
            require(!glass.func_190926_b(), "sand has no furnace recipe");
            furnace.func_70299_a(0, sand.func_77946_l());
        }

        @Override String measure(WorldServer world) {
            int output = SmelteryLine.count(furnace, glass);
            if (output == 0) return null;
            int lava = 4000 - fuel.getInternalTank().getFluidAmount();
            require(SmelteryLine.count(furnace, sand) == 0 && lava > 0, "furnace input or fuel was not consumed");
            return "input=" + sand + " output=" + glass + " count=" + output + " lavaMb=" + lava;
        }
    }

    private static final class TinkerTank extends BioFoundryAll.Probe {
        private TileTinkerTank tank;
        private TileEntity drain;

        TinkerTank(BlockPos pos) {
            super("tconstruct/tinker-tank", pos, 100);
        }

        @Override void build(WorldServer world) {
            buildShell(world, pos, TinkerSmeltery.tinkerTankController, BRICK, 2, true, DRAIN);
            tank = (TileTinkerTank) world.func_175625_s(pos.func_177982_a(0, 1, -2));
            drain = world.func_175625_s(pos.func_177982_a(-1, 1, -2));
        }

        @Override void start(WorldServer world) {
            tank.checkMultiblockStructure();
            require(tank.isActive(), "tank failed to form");
        }

        @Override String measure(WorldServer world) {
            IFluidHandler port = handler(drain, EnumFacing.NORTH);
            FluidStack water = new FluidStack(FluidRegistry.WATER, 700);
            FluidStack lava = new FluidStack(FluidRegistry.LAVA, 300);
            require(port.fill(water, true) == water.amount && port.fill(lava, true) == lava.amount,
                    "formed tank did not accept two fluids");
            require(tank.getTank().getFluidAmount() == water.amount + lava.amount, "input fluid balance mismatch");
            FluidStack first = port.drain(water, true);
            FluidStack second = port.drain(lava, true);
            require(first != null && first.isFluidStackIdentical(water) && second != null && second.isFluidStackIdentical(lava)
                    && tank.getTank().getFluidAmount() == 0, "output fluid balance mismatch");
            return "capacityMb=" + tank.getTank().getCapacity() + " waterMb=" + first.amount + " lavaMb=" + second.amount;
        }
    }

    private static final class HighOven extends BioFoundryAll.Probe {
        private static final int STARTING_FUEL = 12;
        private TileHighOven oven;
        private TileEntity drain;
        private ItemStack input;
        private FluidStack output;

        HighOven(BlockPos pos) {
            super("tcomplement/steelworks-high-oven", pos, 6500);
        }

        @Override void build(WorldServer world) {
            require(SteelworksModule.highOvenController != null, "high oven module is disabled in this installation");
            IBlockState scorched = SteelworksModule.scorchedBlock.func_176223_P();
            IBlockState port = SteelworksModule.highOvenIO.func_176223_P()
                    .func_177226_a(BlockHighOvenIO.TYPE, BlockHighOvenIO.IOType.DRAIN);
            buildShell(world, pos, SteelworksModule.highOvenController, scorched, 1, true, null);
            BlockPos drainPos = pos.func_177982_a(-1, 1, 0);
            world.func_180501_a(drainPos, port, 3);
            oven = (TileHighOven) world.func_175625_s(pos.func_177982_a(0, 1, -1));
            drain = world.func_175625_s(drainPos);
        }

        @Override void start(WorldServer world) {
            oven.checkMultiblockStructure();
            require(oven.isActive() && oven.func_70302_i_() > 0, "high oven failed to form");
            for (ItemStack candidate : new ItemStack[] {new ItemStack(Blocks.field_150366_p),
                    new ItemStack(Item.func_111206_d("sakura:iron_sand"))}) {
                if (candidate.func_190926_b()) continue;
                MeltingRecipe recipe = TCompRegistry.getOvenMelting(candidate);
                if (recipe == null) continue;
                input = candidate;
                output = recipe.getResult();
                break;
            }
            require(input != null, "no iron high oven recipe");
            oven.getAdditives().setStackInSlot(InventoryHighOven.SLOT_FUEL, new ItemStack(Items.field_151044_h, STARTING_FUEL, 1));
            oven.func_70299_a(0, input.func_77946_l());
        }

        @Override String measure(WorldServer world) {
            IFluidHandler port = handler(drain, EnumFacing.WEST);
            FluidStack poured = port.drain(output, false);
            if (poured == null || poured.amount < output.amount) return null;
            int fuel = STARTING_FUEL - oven.getAdditives().getStackInSlot(InventoryHighOven.SLOT_FUEL).func_190916_E();
            FluidStack actual = port.drain(output, true);
            require(oven.isActive() && oven.func_70301_a(0).func_190926_b() && fuel > 0
                    && output.isFluidStackIdentical(actual) && oven.getTank().getFluidAmount() == 0,
                    "high oven failed to consume fuel and drain its molten output");
            return "input=" + input + " charcoalConsumed=" + fuel + " temperature=" + oven.getTemperature()
                    + " fluid=" + actual.getFluid().getName() + " drainedMb=" + actual.amount;
        }

        @Override String diagnostics() {
            return super.diagnostics() + " temperature=" + oven.getTemperature() + " storedMb=" + oven.getTank().getFluidAmount();
        }
    }

    private static final class Melter extends BioFoundryAll.Probe {
        private final BlockMelter block;
        private TileMelter melter;
        private TileHeater heater;
        private ItemStack input;
        private FluidStack output;

        Melter(String id, BlockPos pos, BlockMelter block) {
            super(id, pos, 800);
            this.block = block;
        }

        @Override void build(WorldServer world) {
            require(block != null, "melter is disabled in this installation");
            BlockPos under = pos.func_177977_b();
            world.func_180501_a(under, block.func_176223_P().func_177226_a(BlockMelter.TYPE, BlockMelter.MelterType.HEATER), 3);
            world.func_180501_a(pos, block.func_176223_P().func_177226_a(BlockMelter.TYPE, BlockMelter.MelterType.MELTER), 3);
            melter = (TileMelter) world.func_175625_s(pos);
            heater = (TileHeater) world.func_175625_s(under);
        }

        @Override void start(WorldServer world) {
            melter.checkMultiblockStructure();
            require(melter.isActive() && melter.getSolidHeater() == heater, "melter failed to connect to the heater");
            for (String oreName : new String[] {"ingotTin", "ingotLead", "ingotGold"}) {
                for (ItemStack candidate : OreDictionary.getOres(oreName)) {
                    MeltingRecipe recipe = TCompRegistry.getMelting(candidate);
                    if (recipe == null || recipe.getUsableTemperature() > Config.melter.heaterTemp - 300) continue;
                    input = candidate.func_77946_l();
                    input.func_190920_e(1);
                    output = recipe.getResult();
                    break;
                }
                if (input != null) break;
            }
            require(input != null, "missing metal recipe suitable for the heater temperature " + Config.melter.heaterTemp);
            heater.func_70299_a(0, new ItemStack(Items.field_151044_h, 4));
            melter.func_70299_a(0, input.func_77946_l());
        }

        @Override String measure(WorldServer world) {
            IFluidHandler port = handler(melter, EnumFacing.NORTH);
            FluidStack actual = port.drain(output, false);
            if (actual == null) return null;
            int used = 4 - heater.func_70301_a(0).func_190916_E();
            require(actual.isFluidStackIdentical(output) && melter.func_70301_a(0).func_190926_b() && used > 0,
                    "melter did not conserve fluid, input or solid fuel");
            require(port.drain(output, true).isFluidStackIdentical(output), "melter output could not be drained");
            return "input=" + input + " coalConsumed=" + used + " fluid=" + actual.getFluid().getName() + " fluidMb=" + actual.amount;
        }
    }

    private static final class AlloyTank extends BioFoundryAll.Probe {
        private final Block block;
        private final BlockMelter melter;
        private TileAlloyTank tank;
        private TileTank fuel;
        private final TileTank[] inputs = new TileTank[2];
        private AlloyRecipe recipe;

        AlloyTank(String id, BlockPos pos, Block block, BlockMelter melter) {
            super(id, pos, 600);
            this.block = block;
            this.melter = melter;
        }

        @Override void build(WorldServer world) {
            require(block != null && melter != null, "alloy tank is disabled in this installation");
            IBlockState shell = melter.getMelterTank().func_176223_P();
            BlockPos under = pos.func_177977_b();
            world.func_180501_a(under, shell, 3);
            world.func_180501_a(pos, block.func_176223_P(), 3);
            for (int i = 0; i < inputs.length; i++) {
                BlockPos source = pos.func_177982_a(i == 0 ? -1 : 1, 0, 0);
                world.func_180501_a(source, shell, 3);
                inputs[i] = (TileTank) world.func_175625_s(source);
            }
            tank = (TileAlloyTank) world.func_175625_s(pos);
            fuel = fuelTank(world, under);
        }

        @Override void start(WorldServer world) {
            tank.checkTanks();
            require(tank.isActive(), "alloy tank failed to connect to its fuel tank");
            for (AlloyRecipe candidate : TinkerRegistry.getAlloys()) {
                if (!candidate.isValid() || candidate.getFluids().size() != inputs.length) continue;
                if ("bronze".equals(candidate.getResult().getFluid().getName())) {
                    recipe = candidate;
                    break;
                }
            }
            require(recipe != null, "missing two-fluid bronze alloying recipe");
            for (int i = 0; i < inputs.length; i++) {
                FluidStack fluid = recipe.getFluids().get(i).copy();
                require(inputs[i].getInternalTank().fill(fluid, true) == fluid.amount, "input tank rejected " + fluid.getFluid().getName());
            }
        }

        @Override String measure(WorldServer world) {
            FluidStack expected = recipe.getResult();
            IFluidHandler port = handler(tank, EnumFacing.NORTH);
            FluidStack actual = port.drain(expected, false);
            if (actual == null || actual.amount < expected.amount) return null;
            for (TileTank source : inputs) require(source.getInternalTank().getFluidAmount() == 0, "alloy input remains after production");
            int lava = 4000 - fuel.getInternalTank().getFluidAmount();
            require(lava > 0 && port.drain(expected, true).isFluidStackIdentical(expected), "alloy output or fuel use did not balance");
            return "fluid=" + actual.getFluid().getName() + " outputMb=" + actual.amount + " lavaMb=" + lava;
        }
    }
}
