package qa.flow;

import static qa.flow.BioFoundryAll.require;

import forestry.api.climate.ClimateCapabilities;
import forestry.api.climate.ClimateManager;
import forestry.api.climate.IClimateState;
import forestry.api.climate.IClimateTransformer;
import forestry.arboriculture.ModuleCharcoal;
import forestry.arboriculture.blocks.BlockAsh;
import forestry.arboriculture.blocks.BlockRegistryCharcoal;
import forestry.arboriculture.blocks.BlockWoodPile;
import forestry.climatology.ModuleClimatology;
import forestry.core.ModuleCore;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;

final class ForestryExtra {
    private static final List<MachineTrial> trials = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            trials.clear();
            if (MachineSuite.selected("forestry-extra/forestry/habitat-former")) {
                trials.add(new HabitatFormer(origin.func_177982_a(-12, 0, 0)));
            }
            if (MachineSuite.selected("forestry-extra/forestry/charcoal-pile")) {
                trials.add(new CharcoalPile(origin.func_177982_a(12, 0, 0)));
            }
        }
        return MachineTrial.update(trials, world, player, tick, 800, record);
    }

    private static final class HabitatFormer extends MachineTrial {
        private TileEntity tile;
        private IClimateTransformer transformer;
        private IEnergyStorage power;
        private IFluidHandler port;
        private BlockPos inside;
        private BlockPos outside;
        private IClimateState initial;
        private int water;
        private int energy;
        private String observation = "awaiting climate network";

        HabitatFormer(BlockPos base) {
            super("forestry/habitat-former", base);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                world.func_180501_a(base, ModuleClimatology.getBlocks().habitatformer.func_176223_P(), 3);
                tile = world.func_175625_s(base);
                require(tile != null, "habitat former tile missing");
                transformer = tile.getCapability(ClimateCapabilities.CLIMATE_TRANSFORMER, EnumFacing.NORTH);
                require(transformer != null, "habitat former transformer capability missing");
            }
            if (tick < 40) return null;
            if (tick == 40) {
                transformer.setRange(4);
                inside = base.func_177982_a(2, 0, 0);
                outside = base.func_177982_a(transformer.getRange() + 2, 0, 0);
                initial = ClimateManager.climateRoot.getState(world, inside);
                require(initial.isPresent() && !ClimateManager.climateRoot.getState(world, outside).isPresent(),
                        "habitat former did not register its test area");
                power = tile.getCapability(CapabilityEnergy.ENERGY, EnumFacing.NORTH);
                port = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.NORTH);
                require(power != null && port != null, "habitat former capabilities missing");
                water = port.fill(new FluidStack(FluidRegistry.WATER, 2000), true);
                require(water > 0, "habitat former rejected water");
                float targetTemperature = initial.getTemperature() + 0.20f;
                float targetHumidity = initial.getHumidity() + 0.08f;
                transformer.setTarget(ClimateManager.stateHelper.create(targetTemperature, targetHumidity));
            }
            energy += power.receiveEnergy(300, false);
            IClimateState actual = ClimateManager.climateRoot.getState(world, inside);
            FluidStack remaining = port.getTankProperties()[0].getContents();
            int usedWater = water - (remaining == null ? 0 : remaining.amount);
            int usedEnergy = energy - power.getEnergyStored();
            observation = "range=" + transformer.getRange() + " temperature=" + initial.getTemperature() + "->"
                    + actual.getTemperature() + " humidity=" + initial.getHumidity() + "->" + actual.getHumidity()
                    + " waterUsedMb=" + usedWater + " energyUsed=" + usedEnergy;
            if (!actual.isPresent() || actual.getTemperature() - initial.getTemperature() < 0.04f
                    || actual.getHumidity() - initial.getHumidity() < 0.02f) return null;
            require(!ClimateManager.climateRoot.getState(world, outside).isPresent() && usedWater > 0 && usedEnergy > 0,
                    "climate area or water/energy accounting incorrect " + observation);
            return "PASS tick=" + tick + " " + observation + " inside=" + inside + " outside=" + outside;
        }

        @Override String timeout() {
            return "FAIL climate did not change " + observation;
        }
    }

    private static final class CharcoalPile extends MachineTrial {
        private static final int BURN_STEP_TICKS = 12;
        private BlockWoodPile wood;
        private IBlockState loam;
        private BlockPos second;
        private AxisAlignedBB collection;
        private int updates;
        private boolean harvested;

        CharcoalPile(BlockPos base) {
            super("forestry/charcoal-pile", base);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                BlockRegistryCharcoal blocks = ModuleCharcoal.getBlocks();
                wood = blocks.woodPile;
                loam = blocks.loam.func_176223_P();
                second = base.func_177982_a(1, 0, 0);
                collection = new AxisAlignedBB(base.func_177982_a(-1, -1, -1), base.func_177982_a(3, 3, 2));
                for (int x = -1; x <= 2; x++) {
                    for (int z = -1; z <= 1; z++) {
                        world.func_180501_a(base.func_177982_a(x, -1, z), loam, 3);
                        if (x == -1 || x == 2 || z != 0) world.func_180501_a(base.func_177982_a(x, 0, z), loam, 3);
                    }
                }
                world.func_180501_a(base, wood.func_176223_P(), 3);
                world.func_180501_a(second, wood.func_176223_P(), 3);
                world.func_180501_a(second.func_177984_a(), loam, 3);
                BlockPos opening = base.func_177984_a();
                world.func_180501_a(opening, Blocks.field_150480_ab.func_176223_P(), 3);
                world.func_175685_c(opening, Blocks.field_150480_ab, false);
                require(isBurning(world, base), "fire did not ignite the first wood pile");
                world.func_180501_a(opening, loam, 3);
            }
            if (!harvested && tick % BURN_STEP_TICKS == 0) {
                // Advance the actual scheduled block logic at shorter intervals for the acceptance run.
                advanceBurn(world, base);
                advanceBurn(world, second);
                require(world.func_180495_p(second).func_177230_c() instanceof BlockAsh || isBurning(world, second),
                        "ignition did not spread to the adjacent wood pile");
                if (world.func_180495_p(base).func_177230_c() instanceof BlockAsh
                        && world.func_180495_p(second).func_177230_c() instanceof BlockAsh) {
                    require(world.func_175655_b(base, true) && world.func_175655_b(second, true), "ash blocks could not be harvested");
                    harvested = true;
                }
            }
            if (!harvested) return null;
            int charcoal = 0;
            int ash = 0;
            for (EntityItem item : world.func_72872_a(EntityItem.class, collection)) {
                ItemStack stack = item.func_92059_d();
                if (stack.func_77973_b() == Items.field_151044_h && stack.func_77960_j() == 1) charcoal += stack.func_190916_E();
                if (stack.func_77973_b() == ModuleCore.getItems().ash) ash += stack.func_190916_E();
            }
            if (charcoal == 0 || ash == 0) return null;
            return "PASS tick=" + tick + " woodPiles=2 charcoal=" + charcoal + " ash=" + ash
                    + " acceleratedBlockUpdates=" + updates + " updateIntervalTicks=" + BURN_STEP_TICKS;
        }

        private boolean isBurning(WorldServer world, BlockPos pos) {
            IBlockState state = world.func_180495_p(pos);
            return state.func_177230_c() == wood && state.func_177229_b(BlockWoodPile.IS_ACTIVE);
        }

        private void advanceBurn(WorldServer world, BlockPos pos) {
            if (!isBurning(world, pos)) return;
            wood.func_180650_b(world, pos, world.func_180495_p(pos), world.field_73012_v);
            updates++;
        }

        @Override String timeout() {
            return "FAIL no harvested charcoal and ash blockUpdates=" + updates + " brokeAshBlocks=" + harvested;
        }
    }
}
