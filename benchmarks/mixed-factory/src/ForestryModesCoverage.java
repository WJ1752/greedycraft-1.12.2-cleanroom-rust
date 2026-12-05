package qa.flow;

import forestry.api.farming.FarmDirection;
import forestry.api.farming.IFarmInventory;
import forestry.api.farming.IFarmLogic;
import forestry.api.farming.IFarmProperties;
import forestry.api.recipes.IHygroregulatorRecipe;
import forestry.apiculture.ModuleApiculture;
import forestry.apiculture.blocks.BlockAlvearyType;
import forestry.apiculture.multiblock.AlvearyController;
import forestry.apiculture.multiblock.TileAlveary;
import forestry.apiculture.multiblock.TileAlvearyClimatiser;
import forestry.apiculture.multiblock.TileAlvearyHygroregulator;
import forestry.core.ModuleCore;
import forestry.core.recipes.HygroregulatorManager;
import forestry.farming.FarmRegistry;
import forestry.farming.multiblock.FarmController;
import forestry.farming.tiles.TileFarmGearbox;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;

final class ForestryModesCoverage {
    static final String GROUP = "forestry-modes";
    private static List<MachineTrial> active;
    private static long originalTime;
    private static boolean originalRain, originalThunder;
    private static int originalRainTime, originalThunderTime;
    private static String originalDaylight, originalWeather;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            catalog();
            originalTime = world.func_72820_D();
            originalRain = world.func_72912_H().func_76059_o();
            originalThunder = world.func_72912_H().func_76061_m();
            originalRainTime = world.func_72912_H().func_76083_p();
            originalThunderTime = world.func_72912_H().func_76071_n();
            originalDaylight = world.func_82736_K().func_82767_a("doDaylightCycle");
            originalWeather = world.func_82736_K().func_82767_a("doWeatherCycle");
            active = new ArrayList<>();
            int index = 0;
            for (Crop crop : Crop.values()) for (boolean manual : new boolean[]{true, false}) {
                active.add(new FarmMode(origin.func_177982_a((index % 4) * 16, 0, (index / 4) * 16), crop, manual));
                index++;
            }
            active.add(new AlvearyModule(origin.func_177982_a(0, 0, 40), BlockAlvearyType.HEATER));
            active.add(new AlvearyModule(origin.func_177982_a(16, 0, 40), BlockAlvearyType.FAN));
            active.add(new AlvearyModule(origin.func_177982_a(32, 0, 40), BlockAlvearyType.HYGRO));
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        boolean complete = MachineTrial.update(active, world, player, tick, 1_860, record);
        for (MachineTrial trial : active) {
            if (!trial.done) continue;
            if (trial instanceof FarmMode) ((FarmMode) trial).cleanup(world);
            if (trial instanceof AlvearyModule) ((AlvearyModule) trial).cleanup(world);
        }
        if (complete) {
            world.func_72877_b(originalTime);
            world.func_82736_K().func_82764_b("doDaylightCycle", originalDaylight);
            world.func_82736_K().func_82764_b("doWeatherCycle", originalWeather);
            world.func_72912_H().func_76084_b(originalRain);
            world.func_72912_H().func_76069_a(originalThunder);
            world.func_72912_H().func_76080_g(originalRainTime);
            world.func_72912_H().func_76090_f(originalThunderTime);
        }
        return complete;
    }

    private static BioFoundryAll.Probe fixture(BlockPos origin, String id) {
        List<BioFoundryAll.Probe> existing = new ArrayList<>();
        BioFoundryForestry.add(existing, origin);
        for (BioFoundryAll.Probe probe : existing) if (id.equals(probe.id)) return probe;
        throw new IllegalStateException("existing Forestry fixture is missing " + id);
    }

    @SuppressWarnings("unchecked")
    private static void catalog() {
        try {
            Field field = FarmRegistry.class.getDeclaredField("farmInstances");
            field.setAccessible(true);
            Map<String, IFarmProperties> registered = new TreeMap<>(
                    (Map<String, IFarmProperties>) field.get(FarmRegistry.getInstance()));
            Map<IFarmProperties, String> seen = new IdentityHashMap<>();
            for (Map.Entry<String, IFarmProperties> entry : registered.entrySet()) {
                String alias = seen.putIfAbsent(entry.getValue(), entry.getKey());
                if (alias != null) {
                    FlowQa.log("FORESTRY_FARM_ALIAS key=" + entry.getKey() + " canonical=" + alias);
                    continue;
                }
                for (boolean manual : new boolean[]{true, false}) {
                    IFarmLogic logic = entry.getValue().getLogic(manual);
                    boolean supported = false;
                    for (Crop crop : Crop.values()) supported |= crop.registry.equals(entry.getKey());
                    FlowQa.log("FORESTRY_FARM_CATALOG key=" + entry.getKey() + " requested_manual=" + manual
                            + " logic=" + (logic == null ? "null" : logic.getClass().getName())
                            + " actual_manual=" + (logic == null ? "null" : logic.isManual())
                            + " farmables=" + entry.getValue().getFarmables().size()
                            + " fixture_available=" + supported);
                }
            }
            for (BlockAlvearyType type : BlockAlvearyType.values()) {
                Block block = ModuleApiculture.getBlocks().getAlvearyBlock(type);
                FlowQa.log("FORESTRY_ALVEARY_CATALOG type=" + type + " block="
                        + (block == null ? "null" : block.getRegistryName()) + " fixture_available="
                        + (type == BlockAlvearyType.HEATER || type == BlockAlvearyType.FAN || type == BlockAlvearyType.HYGRO));
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot read registered Forestry farm modes", e);
        }
    }

    private enum Crop {
        INFERNAL("infernal", "farmInfernal", "minecraft:nether_wart", "minecraft:nether_wart", "minecraft:soul_sand"),
        POALES("poales", "farmPoales", "minecraft:reeds", "minecraft:reeds", "minecraft:sand"),
        SUCCULENTES("succulentes", "farmSucculentes", "minecraft:cactus", "minecraft:cactus", "minecraft:sand"),
        GOURD("gourd", "farmGourd", "minecraft:pumpkin", "minecraft:pumpkin_seeds", "minecraft:farmland");

        final String id, registry, product, seed, soil;

        Crop(String id, String registry, String product, String seed, String soil) {
            this.id = id;
            this.registry = registry;
            this.product = product;
            this.seed = seed;
            this.soil = soil;
        }
    }

    private static final class FarmMode extends MachineTrial {
        private final Crop crop;
        private final boolean manual;
        private BioFoundryAll.Probe reused;
        private FarmController farm;
        private IEnergyStorage power;
        private IInventory chest;
        private ItemStack product;
        private int energyAccepted, initialFertilizer, initialWater, initialCrops;
        private final List<BlockPos> cropPositions = new ArrayList<>();
        private boolean cleaned;

        FarmMode(BlockPos base, Crop crop, boolean manual) {
            super("forestry/" + crop.id + (manual ? "-manual" : "-managed"), base);
            this.crop = crop;
            this.manual = manual;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                reused = fixture(base.func_177982_a(25, 0, -11), "forestry/multifarm-3x3-wheat");
                reused.build(world);
                prepareCrops(world);
            }
            if (tick < 60) return null;
            if (tick == 60) {
                reused.start(world);
                TileFarmGearbox gearbox = (TileFarmGearbox) world.func_175625_s(base.func_177982_a(1, 0, 0));
                farm = (FarmController) gearbox.getMultiblockLogic().getController();
                power = gearbox.getCapability(CapabilityEnergy.ENERGY, EnumFacing.NORTH);
                chest = (IInventory) world.func_175625_s(base.func_177982_a(1, -1, 2));
                product = stack(crop.product, 1);
                PackFactory.check(farm.isAssembled() && power != null && chest != null, "reused farm fixture is incomplete");
                IFarmProperties properties = FarmRegistry.getInstance().getProperties(crop.registry);
                PackFactory.check(properties != null, "native farm mode is not registered " + crop.registry);
                IFarmLogic logic = properties.getLogic(manual);
                PackFactory.check(logic != null && logic.isManual() == manual, "native manual/managed mode mismatch");
                for (FarmDirection direction : FarmDirection.values()) farm.setFarmLogic(direction, logic);
                IFarmInventory inventory = farm.getFarmInventory();
                inventory.getGermlingsInventory().func_174888_l();
                inventory.getResourcesInventory().func_174888_l();
                ItemStack seed = stack(crop.seed, 32);
                if (inventory.acceptsAsGermling(seed)) inventory.getGermlingsInventory().func_70299_a(0, seed);
                ItemStack soil = new ItemStack(PackFactory.block(
                        crop == Crop.GOURD ? "minecraft:dirt" : crop.soil), 32);
                if (inventory.acceptsAsResource(soil)) inventory.getResourcesInventory().func_70299_a(0, soil);
                initialFertilizer = fertilizerCount();
                initialWater = farm.getTankManager().getTank(0).getFluidAmount();
                initialCrops = cropCount(world);
                PackFactory.check(initialCrops > 0 && SmelteryLine.count(chest, product) == 0,
                        "mature farm fixture or empty output inventory check failed");
                for (EntityItem item : world.func_72872_a(EntityItem.class, new AxisAlignedBB(
                        base.func_177982_a(-4, 2, -4), base.func_177982_a(7, 9, 7)))) {
                    PackFactory.check(!item.func_92059_d().func_77969_a(product), "fixture spilled product before receiving power");
                }
                PackFactory.check(power.getEnergyStored() == 0, "farm fixture received unexpected input power");
            }
            energyAccepted += power.receiveEnergy(1_000, false);
            int harvested = SmelteryLine.count(chest, product);
            int energyUsed = energyAccepted - power.getEnergyStored();
            int fertilizerUsed = initialFertilizer - fertilizerCount();
            if (harvested == 0) return null;
            PackFactory.check(farm.isAssembled() && energyUsed > 0 && fertilizerUsed > 0,
                    "farm output lacks normal power/fertilizer consumption");
            PackFactory.check(cropCount(world) < initialCrops, "native farm did not harvest any prepared mature crop");
            return "PASS registry=" + crop.registry + " manual=" + manual + " product=" + product
                    + " product_in_chest=" + harvested + " energy_used_fe=" + energyUsed
                    + " fertilizer_used_items=" + fertilizerUsed + " water_used_mb="
                    + (initialWater - farm.getTankManager().getTank(0).getFluidAmount())
                    + " initial_mature_crops=" + initialCrops + " normal_tick_harvest=true";
        }

        private int fertilizerCount() {
            return SmelteryLine.count(farm.getFarmInventory().getFertilizerInventory(),
                    new ItemStack(ModuleCore.getItems().fertilizerCompound));
        }

        private void prepareCrops(WorldServer world) {
            IBlockState air = Blocks.field_150350_a.func_176223_P();
            IBlockState soil = PackFactory.block(crop.soil).func_176223_P();
            for (int x = -3; x < 6; x++) for (int z = -3; z < 6; z++) {
                if (insideFarm(x, z)) continue;
                world.func_180501_a(base.func_177982_a(x, 3, z), soil, 2);
                for (int y = 4; y <= 7; y++) world.func_180501_a(base.func_177982_a(x, y, z), air, 2);
            }
            // Separate tall columns, and establish all adjacent water before placing reeds.
            if (crop == Crop.POALES) for (int x = -3; x < 6; x++) for (int z = -3; z < 6; z++) {
                if (!insideFarm(x, z) && (x & 1) == 0) {
                    world.func_180501_a(base.func_177982_a(x, 3, z),
                            PackFactory.block("minecraft:water").func_176223_P(), 2);
                }
            }
            for (int x = -3; x < 6; x++) for (int z = -3; z < 6; z++) {
                if (insideFarm(x, z)) continue;
                if ((crop == Crop.POALES || crop == Crop.SUCCULENTES) && ((x & 1) == 0 || (z & 1) == 0)) continue;
                if (crop == Crop.POALES && insideFarm(x + 1, z) && insideFarm(x - 1, z)) continue;
                BlockPos at = base.func_177982_a(x, 4, z);
                if (crop == Crop.GOURD) {
                    if ((x & 1) == 0) continue;
                    world.func_180501_a(at, PackFactory.block("minecraft:pumpkin").func_176223_P(), 2);
                    BlockPos stem = at.func_177982_a(-1, 0, 0);
                    if (x > -3 && !insideFarm(x - 1, z)) world.func_180501_a(stem,
                            PackFactory.block("minecraft:pumpkin_stem").func_176203_a(7), 2);
                } else if (crop == Crop.INFERNAL) {
                    world.func_180501_a(at, PackFactory.block("minecraft:nether_wart").func_176203_a(3), 2);
                } else {
                    Block block = PackFactory.block(crop.product);
                    for (int y = 0; y < 3; y++) world.func_180501_a(at.func_177981_b(y), block.func_176223_P(), 2);
                }
                cropPositions.add(at);
            }
        }

        private static boolean insideFarm(int x, int z) {
            return x >= 0 && x < 3 && z >= 0 && z < 3;
        }

        private int cropCount(WorldServer world) {
            int count = 0;
            Block block = PackFactory.block(crop.product);
            for (BlockPos at : cropPositions) {
                IBlockState state = world.func_180495_p(at);
                if (state.func_177230_c() != block) continue;
                if (crop == Crop.INFERNAL && block.func_176201_c(state) != 3) continue;
                if ((crop == Crop.POALES || crop == Crop.SUCCULENTES)
                        && world.func_180495_p(at.func_177981_b(2)).func_177230_c() != block) continue;
                count++;
            }
            return count;
        }

        void cleanup(WorldServer world) {
            if (cleaned) return;
            cleaned = true;
            if (reused != null) world.func_175698_g(base.func_177982_a(1, 0, 0));
        }

        @Override String timeout() {
            return "FAIL registry=" + crop.registry + " manual=" + manual + " energy_accepted_fe=" + energyAccepted
                    + " product_in_chest=" + (chest == null ? 0 : SmelteryLine.count(chest, product))
                    + " farm_errors=" + (farm == null ? "not_started" : farm.getErrorLogic().getErrorStates());
        }
    }

    private static ItemStack stack(String item, int count) {
        Item found = Item.func_111206_d(item);
        PackFactory.check(found != null, "missing enabled farm input " + item);
        return new ItemStack(found, count);
    }

    private static final class AlvearyModule extends MachineTrial {
        private final BlockAlvearyType type;
        private final Map<BlockPos, Byte> originalBiomes = new LinkedHashMap<>();
        private BioFoundryAll.Probe reused;
        private AlvearyController controller;
        private TileAlveary module;
        private IEnergyStorage energy;
        private IHygroregulatorRecipe recipe;
        private IFluidHandler fluids;
        private int acceptedEnergy, acceptedFluid;
        private float initialTemperature, initialHumidity;
        private boolean cleaned;

        AlvearyModule(BlockPos base, BlockAlvearyType type) {
            super("forestry/alveary-" + type.name().toLowerCase(java.util.Locale.ROOT), base);
            this.type = type;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                    BlockPos at = base.func_177982_a(x, 0, z);
                    originalBiomes.put(at, world.func_175726_f(at).func_76605_m()[biomeIndex(at)]);
                }
                reused = fixture(base.func_177982_a(27, 0, 8), "forestry/alveary-combs");
                reused.build(world);
                world.func_180501_a(base.func_177982_a(1, 1, 0),
                        ModuleApiculture.getBlocks().getAlvearyBlock(type).func_176223_P(), 3);
            }
            if (tick < 60) return null;
            if (tick == 60) {
                reused.start(world);
                module = (TileAlveary) world.func_175625_s(base.func_177982_a(1, 1, 0));
                controller = (AlvearyController) module.getMultiblockLogic().getController();
                PackFactory.check(controller.isAssembled() && controller.getComponents().size() == 27,
                        "native alveary rejected the functional module");
                initialTemperature = controller.getExactTemperature();
                initialHumidity = controller.getExactHumidity();
                if (type == BlockAlvearyType.HYGRO) {
                    fluids = module.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.EAST);
                    PackFactory.check(fluids != null, "hygroregulator exposes no native fluid input");
                    FluidStack input = hygroInput();
                    acceptedFluid = fluids.fill(input, true);
                    PackFactory.check(acceptedFluid >= recipe.getResource().amount, "hygroregulator rejected recipe fluid");
                } else {
                    energy = module.getCapability(CapabilityEnergy.ENERGY, EnumFacing.EAST);
                    PackFactory.check(energy != null && energy.getEnergyStored() == 0, "climatiser input is unavailable or not empty");
                }
            }
            PackFactory.check(controller.isAssembled(), "alveary disassembled while processing module inputs");
            float temperature = controller.getExactTemperature();
            float humidity = controller.getExactHumidity();
            if (type == BlockAlvearyType.HYGRO) {
                int used = acceptedFluid - ((TileAlvearyHygroregulator) module).getTankManager().getTank(0).getFluidAmount();
                boolean humidityMoved = (humidity - initialHumidity) * Math.signum(recipe.getHumidChange()) > .01f;
                boolean temperatureMoved = (temperature - initialTemperature) * Math.signum(recipe.getTempChange()) > .01f;
                if (used > 0 && (humidityMoved || temperatureMoved)) return "PASS normal_tick_climate=true fluid="
                        + recipe.getResource().getFluid().getName() + " fluid_used_mb=" + used
                        + " temperature=" + initialTemperature + "->" + temperature
                        + " humidity=" + initialHumidity + "->" + humidity + " parts=27";
            } else {
                acceptedEnergy += energy.receiveEnergy(200, false);
                int used = acceptedEnergy - energy.getEnergyStored();
                float direction = type == BlockAlvearyType.HEATER ? 1 : -1;
                if (used > 0 && (temperature - initialTemperature) * direction > .01f
                        && ((TileAlvearyClimatiser) module).isActive()) return "PASS normal_tick_climate=true energy_used_fe="
                        + used + " temperature=" + initialTemperature + "->" + temperature + " parts=27";
            }
            return null;
        }

        private FluidStack hygroInput() {
            List<Fluid> available = new ArrayList<>(HygroregulatorManager.getRecipeFluids());
            available.sort(java.util.Comparator.comparing(fluid -> fluid == FluidRegistry.WATER ? "" : fluid.getName()));
            for (Fluid fluid : available) {
                FluidStack input = new FluidStack(fluid, 10_000);
                IHygroregulatorRecipe candidate = HygroregulatorManager.findMatchingRecipe(input);
                if (candidate == null) continue;
                boolean humidityCanMove = candidate.getHumidChange() > 0 && initialHumidity < .98f
                        || candidate.getHumidChange() < 0 && initialHumidity > .02f;
                boolean temperatureCanMove = candidate.getTempChange() > 0 && initialTemperature < 1.98f
                        || candidate.getTempChange() < 0 && initialTemperature > .02f;
                if (!humidityCanMove && !temperatureCanMove) continue;
                recipe = candidate;
                return input;
            }
            throw new IllegalStateException("no registered hygroregulator fluid can change the current climate");
        }

        private static int biomeIndex(BlockPos at) {
            return ((at.func_177952_p() & 15) << 4) | (at.func_177958_n() & 15);
        }

        void cleanup(WorldServer world) {
            if (cleaned) return;
            cleaned = true;
            if (reused != null) world.func_175698_g(base.func_177982_a(1, 1, 0));
            for (Map.Entry<BlockPos, Byte> biome : originalBiomes.entrySet()) {
                world.func_175726_f(biome.getKey()).func_76605_m()[biomeIndex(biome.getKey())] = biome.getValue();
            }
        }

        @Override String timeout() {
            return "FAIL module=" + type + " energy_accepted_fe=" + acceptedEnergy + " fluid_accepted_mb=" + acceptedFluid
                    + " temperature=" + initialTemperature + "->" + (controller == null ? "not_started" : controller.getExactTemperature())
                    + " humidity=" + initialHumidity + "->" + (controller == null ? "not_started" : controller.getExactHumidity());
        }
    }
}
