package qa.flow;

import static qa.flow.BioFoundryAll.require;

import forestry.api.apiculture.BeeManager;
import forestry.api.apiculture.EnumBeeChromosome;
import forestry.api.apiculture.EnumBeeType;
import forestry.api.farming.FarmDirection;
import forestry.api.farming.IFarmInventory;
import forestry.api.farming.IFarmProperties;
import forestry.api.genetics.IAllele;
import forestry.api.multiblock.IMultiblockController;
import forestry.apiculture.InventoryBeeHousing;
import forestry.apiculture.ModuleApiculture;
import forestry.apiculture.blocks.BlockAlvearyType;
import forestry.apiculture.genetics.BeeDefinition;
import forestry.apiculture.multiblock.AlvearyController;
import forestry.apiculture.multiblock.TileAlveary;
import forestry.core.ModuleCore;
import forestry.core.genetics.alleles.AlleleHelper;
import forestry.core.genetics.alleles.EnumAllele;
import forestry.farming.FarmRegistry;
import forestry.farming.ModuleFarming;
import forestry.farming.blocks.BlockFarm;
import forestry.farming.blocks.EnumFarmBlockType;
import forestry.farming.multiblock.FarmController;
import forestry.farming.tiles.TileFarmGearbox;
import forestry.farming.tiles.TileFarmValve;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.block.BlockCrops;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;

final class BioFoundryForestry {
    static void add(List<BioFoundryAll.Probe> probes, BlockPos origin) {
        probes.add(new WheatFarm(origin.func_177982_a(-25, 0, 11), 3, 3));
        probes.add(new WheatFarm(origin.func_177982_a(-9, 0, 11), 3, 4));
        probes.add(new WheatFarm(origin.func_177982_a(7, 0, 11), 3, 5));
        probes.add(new WheatFarm(origin.func_177982_a(23, 0, 11), 4, 4));
        probes.add(new WheatFarm(origin.func_177982_a(39, 0, 11), 5, 5));
        probes.add(new Alveary(origin.func_177982_a(-27, 0, -8)));
    }

    private static void requireAssembled(IMultiblockController machine, int parts) {
        require(machine != null, "no multiblock controller");
        require(machine.isAssembled() && machine.getComponents().size() == parts,
                "parts=" + machine.getComponents().size() + " validation=" + machine.getLastValidationError()
                        + " position=" + machine.getLastValidationErrorPosition());
    }

    private static final class WheatFarm extends BioFoundryAll.Probe {
        private final int width;
        private final int depth;
        private final ItemStack wheat = new ItemStack(Item.func_111206_d("minecraft:wheat"));
        private final ItemStack fertilizer = new ItemStack(ModuleCore.getItems().fertilizerCompound, 8);
        private TileFarmGearbox gearbox;
        private TileFarmValve valve;
        private FarmController farm;
        private IEnergyStorage power;

        private IInventory chest;
        private int supplied;
        private int suppliedWater;

        WheatFarm(BlockPos pos, int width, int depth) {
            super("forestry/multifarm-" + width + "x" + depth + "-wheat", pos, 1800);
            this.width = width;
            this.depth = depth;
        }

        @Override void build(WorldServer world) {
            BlockFarm block = ModuleFarming.getBlocks().farm;
            BlockPos gearPos = pos.func_177982_a(width / 2, 0, 0);
            BlockPos valvePos = pos.func_177982_a(width / 2, 1, 0);
            for (int x = 0; x < width; x++) {
                for (int z = 0; z < depth; z++) {
                    for (int y = 0; y < 4; y++) {
                        BlockPos part = pos.func_177982_a(x, y, z);
                        EnumFarmBlockType type = y == 2 ? EnumFarmBlockType.BAND : EnumFarmBlockType.PLAIN;
                        if (part.equals(gearPos)) type = EnumFarmBlockType.GEARBOX;
                        if (part.equals(valvePos)) type = EnumFarmBlockType.VALVE;
                        if (x == width / 2 && y == 0 && z == depth - 1) type = EnumFarmBlockType.HATCH;
                        if (x == width - 1 && y == 1 && z == depth / 2) type = EnumFarmBlockType.CONTROL;
                        world.func_180501_a(part, block.func_176223_P().func_177226_a(BlockFarm.META, type), 3);
                    }
                }
            }
            IBlockState pavement = Block.func_149684_b("minecraft:stonebrick").func_176223_P();
            IBlockState farmland = Block.func_149684_b("minecraft:farmland").func_176223_P();
            IBlockState matureWheat = Block.func_149684_b("minecraft:wheat").func_176223_P()
                    .func_177226_a(BlockCrops.field_176488_a, 7);
            for (int x = -3; x < width + 3; x++) {
                for (int z = -3; z < depth + 3; z++) {
                    if (x >= 0 && x < width && z >= 0 && z < depth) continue;
                    world.func_180501_a(pos.func_177982_a(x, 2, z), pavement, 3);
                    world.func_180501_a(pos.func_177982_a(x, 3, z), farmland, 3);
                    world.func_180501_a(pos.func_177982_a(x, 4, z), matureWheat, 3);
                }
            }
            BlockPos chestPos = pos.func_177982_a(width / 2, -1, depth - 1);
            world.func_180501_a(chestPos, Blocks.field_150486_ae.func_176223_P(), 3);
            gearbox = (TileFarmGearbox) world.func_175625_s(gearPos);
            valve = (TileFarmValve) world.func_175625_s(valvePos);
            chest = (IInventory) world.func_175625_s(chestPos);
        }

        @Override void start(WorldServer world) {
            farm = (FarmController) gearbox.getMultiblockLogic().getController();
            requireAssembled(farm, width * depth * 4);
            IFluidHandler water = valve.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.NORTH);
            power = gearbox.getCapability(CapabilityEnergy.ENERGY, EnumFacing.NORTH);
            require(water != null && power != null, "farm valve or gearbox capability missing");
            suppliedWater = water.fill(new FluidStack(FluidRegistry.WATER, 8000), true);
            require(suppliedWater > 0, "farm valve did not accept water");
            IFarmProperties crops = FarmRegistry.getInstance().getProperties("farmCrops");
            require(crops != null, "wheat farm logic is absent");
            for (FarmDirection direction : FarmDirection.values()) farm.setFarmLogic(direction, crops.getLogic(true));
            IFarmInventory inventory = farm.getFarmInventory();
            IInventory nutrients = inventory.getFertilizerInventory();
            require(inventory.acceptsAsFertilizer(fertilizer), "farm rejected forestry fertilizer");
            nutrients.func_70299_a(0, fertilizer.func_77946_l());
            inventory.getGermlingsInventory().func_70299_a(0,
                    new ItemStack(Item.func_111206_d("minecraft:wheat_seeds"), 32));
        }

        @Override String measure(WorldServer world) {
            supplied += power.receiveEnergy(1000, false);
            int harvested = SmelteryLine.count(chest, wheat);
            if (harvested == 0) return null;
            int usedPower = supplied - power.getEnergyStored();
            int usedFertilizer = fertilizer.func_190916_E()
                    - SmelteryLine.count(farm.getFarmInventory().getFertilizerInventory(), fertilizer);
            int usedWater = suppliedWater - farm.getTankManager().getTank(0).getFluidAmount();
            require(farm.isAssembled() && usedPower > 0 && usedFertilizer > 0, "farm inputs were not consumed");
            return "parts=" + farm.getComponents().size() + " wheatInChest=" + harvested + " energyUsed=" + usedPower + " fertilizerUsed=" + usedFertilizer
                    + " waterSuppliedMb=" + suppliedWater + " waterUsedMb=" + usedWater;
        }

        @Override String diagnostics() {
            return super.diagnostics() + " energyReceived=" + supplied + " waterSuppliedMb=" + suppliedWater
                    + " internalWheat=" + SmelteryLine.count(farm.getFarmInventory().getProductInventory(), wheat)
                    + " farmErrors=" + farm.getErrorLogic().getErrorStates();
        }
    }

    private static final class Alveary extends BioFoundryAll.Probe {
        private TileAlveary core;
        private AlvearyController controller;

        Alveary(BlockPos pos) {
            super("forestry/alveary-combs", pos, 8400);
        }

        @Override void build(WorldServer world) {
            // Use a known suitable biome and daylight on the isolated copy for repeatable Forestry climate checks.
            world.func_82736_K().func_82764_b("doDaylightCycle", "false");
            world.func_82736_K().func_82764_b("doWeatherCycle", "false");
            world.func_72877_b(6000);
            world.func_72912_H().func_76084_b(false);
            world.func_72912_H().func_76069_a(false);
            IBlockState plain = ModuleApiculture.getBlocks().getAlvearyBlock(BlockAlvearyType.PLAIN).func_176223_P();
            IBlockState slab = Block.func_149684_b("minecraft:wooden_slab").func_176223_P();
            IBlockState dirt = Block.func_149684_b("minecraft:dirt").func_176223_P();
            IBlockState flower = Block.func_149684_b("minecraft:yellow_flower").func_176223_P();
            int plains = Biome.func_185362_a(Biomes.field_76772_c);
            for (int x = -3; x <= 3; x++) {
                for (int z = -3; z <= 3; z++) {
                    BlockPos ground = pos.func_177982_a(x, 0, z);
                    byte[] biomes = world.func_175726_f(ground).func_76605_m();
                    biomes[((ground.func_177952_p() & 15) << 4) | (ground.func_177958_n() & 15)] = (byte) plains;
                    if (Math.abs(x) < 2 && Math.abs(z) < 2) {
                        for (int y = 0; y < 3; y++) world.func_180501_a(ground.func_177981_b(y), plain, 3);
                        world.func_180501_a(ground.func_177981_b(3), slab, 3);
                    } else {
                        // Keep the bottom plane around the alveary clear for ventilation.
                        world.func_180501_a(ground.func_177979_c(3), dirt, 3);
                        world.func_180501_a(ground.func_177979_c(2), flower, 3);
                    }
                }
            }
            core = (TileAlveary) world.func_175625_s(pos);
        }

        @Override void start(WorldServer world) {
            controller = (AlvearyController) core.getMultiblockLogic().getController();
            requireAssembled(controller, 27);
            // The shared fixtures are above the normal Forest bee temperature range.
            IAllele[] forest = BeeDefinition.FOREST.getTemplate().clone();
            AlleleHelper.getInstance().set(forest, EnumBeeChromosome.TEMPERATURE_TOLERANCE, EnumAllele.Tolerance.DOWN_2);
            AlleleHelper.getInstance().set(forest, EnumBeeChromosome.SPEED, EnumAllele.Speed.FASTEST);
            core.getBeeInventory().setQueen(BeeManager.beeRoot.getMemberStack(forest, EnumBeeType.PRINCESS));
            core.getBeeInventory().setDrone(BeeManager.beeRoot.getMemberStack(forest, EnumBeeType.DRONE));
        }

        @Override String measure(WorldServer world) {
            IInventory inventory = controller.getInternalInventory();
            for (int slot = InventoryBeeHousing.SLOT_PRODUCT_1; slot < inventory.func_70302_i_(); slot++) {
                ItemStack product = inventory.func_70301_a(slot);
                if (product.func_190926_b()) continue;
                if (!BeeDefinition.FOREST.getGenome().getPrimary().getProductChances().keySet().stream()
                        .anyMatch(example -> example.func_77969_a(product))) continue;
                require(controller.isAssembled() && !core.getBeekeepingLogic().getFlowerPositions().isEmpty(),
                        "alveary output lacks assembled flower and queen evidence");
                return "parts=27 flowers=" + core.getBeekeepingLogic().getFlowerPositions().size()
                        + " temperature=" + core.getTemperature() + " humidity=" + core.getHumidity()
                        + " temperatureTolerance=DOWN_2 speed=FASTEST product=" + product;
            }
            return null;
        }

        @Override String diagnostics() {
            return super.diagnostics() + " temperature=" + core.getTemperature() + " humidity=" + core.getHumidity()
                    + " flowers=" + core.getBeekeepingLogic().getFlowerPositions().size()
                    + " progress=" + core.getBeekeepingLogic().getBeeProgressPercent()
                    + " beeErrors=" + core.getErrorLogic().getErrorStates();
        }
    }
}
