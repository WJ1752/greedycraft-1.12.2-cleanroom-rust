package qa.flow;

import forestry.api.apiculture.BeeManager;
import forestry.api.apiculture.EnumBeeChromosome;
import forestry.api.apiculture.EnumBeeType;
import forestry.api.apiculture.IBeeModifier;
import forestry.api.arboriculture.EnumGermlingType;
import forestry.api.arboriculture.TreeManager;
import forestry.api.farming.FarmDirection;
import forestry.api.farming.IFarmInventory;
import forestry.api.farming.IFarmLogic;
import forestry.api.farming.IFarmProperties;
import forestry.api.farming.ISoil;
import forestry.api.genetics.IAllele;
import forestry.apiculture.ModuleApiculture;
import forestry.apiculture.blocks.BlockAlvearyType;
import forestry.apiculture.genetics.BeeDefinition;
import forestry.apiculture.inventory.InventoryAlvearySieve;
import forestry.apiculture.multiblock.AlvearyController;
import forestry.apiculture.multiblock.TileAlveary;
import forestry.apiculture.multiblock.TileAlvearyStabiliser;
import forestry.arboriculture.genetics.TreeDefinition;
import forestry.core.ModuleCore;
import forestry.core.blocks.BlockBogEarth;
import forestry.core.genetics.alleles.AlleleHelper;
import forestry.core.genetics.alleles.EnumAllele;
import forestry.farming.FarmRegistry;
import forestry.farming.multiblock.FarmController;
import forestry.farming.tiles.TileFarmGearbox;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;

final class ForestryRemainingCoverage {
    static final String GROUP = "forestry-remaining";
    private static List<MachineTrial> active;
    private static long originalTime;
    private static boolean originalRain, originalThunder;
    private static int originalRainTime, originalThunderTime;
    private static String originalDaylight, originalWeather;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            originalTime = world.func_72820_D();
            originalRain = world.func_72912_H().func_76059_o();
            originalThunder = world.func_72912_H().func_76061_m();
            originalRainTime = world.func_72912_H().func_76083_p();
            originalThunderTime = world.func_72912_H().func_76071_n();
            originalDaylight = world.func_82736_K().func_82767_a("doDaylightCycle");
            originalWeather = world.func_82736_K().func_82767_a("doWeatherCycle");
            for (Map.Entry<ItemStack, Integer> inducer : BeeManager.inducers.entrySet())
                FlowQa.log("FORESTRY_SWARMER_INDUCER item=" + inducer.getKey()
                        + " chance_per_1000=" + inducer.getValue() + " normal_check_interval_ticks=500");
            active = new ArrayList<>();
            int index = 0;
            for (Mode mode : Mode.values()) for (boolean manual : new boolean[]{true, false}) {
                active.add(new FarmMode(origin.func_177982_a((index % 4) * 24, 0, (index / 4) * 24),
                        mode, manual));
                index++;
            }
            active.add(new BeeModule(origin.func_177982_a(0, 0, 80), BlockAlvearyType.SIEVE));
            active.add(new BeeModule(origin.func_177982_a(32, 0, 80), BlockAlvearyType.STABILISER));
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        boolean complete = MachineTrial.update(active, world, player, tick, 3_660, record);
        for (MachineTrial trial : active) if (trial.done) {
            if (trial instanceof FarmMode) ((FarmMode) trial).cleanup(world);
            if (trial instanceof BeeModule) ((BeeModule) trial).cleanup(world);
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

    private static ItemStack stack(String id, int count) {
        Item item = Item.func_111206_d(id);
        PackFactory.check(item != null, "missing enabled Forestry input " + id);
        return new ItemStack(item, count);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static IBlockState property(IBlockState state, String name, Comparable value) {
        for (IProperty<?> property : state.func_177228_b().keySet()) {
            if (!name.equals(property.func_177701_a())) continue;
            PackFactory.check(property.func_177700_c().contains(value), "unsupported block property " + name + "=" + value);
            return state.func_177226_a((IProperty) property, value);
        }
        throw new IllegalStateException("enabled crop has no native property " + name);
    }

    private static IBlockState mature(Block block) {
        IBlockState state = block.func_176223_P();
        for (IProperty<?> property : state.func_177228_b().keySet()) {
            if (!"age".equals(property.func_177701_a()) && !"growth".equals(property.func_177701_a())) continue;
            int highest = Integer.MIN_VALUE;
            for (Object value : property.func_177700_c()) if (value instanceof Integer) highest = Math.max(highest, (Integer) value);
            if (highest != Integer.MIN_VALUE) return property(state, property.func_177701_a(), highest);
        }
        throw new IllegalStateException("enabled crop has no native maturity property " + block.getRegistryName());
    }

    private enum Mode {
        ARBOREAL("arboreal", "farmArboreal", "minecraft:log", "minecraft:sapling"),
        MUSHROOM("mushroom", "farmShroom", "minecraft:red_mushroom", "minecraft:red_mushroom"),
        PEAT("peat", "farmPeat", "forestry:peat", null),
        COCOA("cocoa", "farmCocoa", "minecraft:dye", "minecraft:dye"),
        ENDER("ender", "farmEnder", "minecraft:chorus_fruit", "minecraft:chorus_flower"),
        ORCHID("red-orchid", "farmOrchid", "minecraft:redstone", "extrautils2:redorchid");

        final String id, registry, product, seed;

        Mode(String id, String registry, String product, String seed) {
            this.id = id;
            this.registry = registry;
            this.product = product;
            this.seed = seed;
        }
    }

    private static final class FarmMode extends MachineTrial {
        private final Mode mode;
        private final boolean manual;
        private final Map<BlockPos, IBlockState> matureCrops = new LinkedHashMap<>();
        private BioFoundryAll.Probe reused;
        private FarmController farm;
        private IEnergyStorage energy;
        private IInventory chest;
        private ItemStack product;
        private int energyAccepted, initialFertilizer, initialWater, initialMature;
        private boolean cleaned, lilyEnabled;
        private final List<BlockPos> lilies = new ArrayList<>();

        FarmMode(BlockPos base, Mode mode, boolean manual) {
            super("forestry/" + mode.id + (manual ? "-manual" : "-managed"), base);
            this.mode = mode;
            this.manual = manual;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                IFarmProperties properties = FarmRegistry.getInstance().getProperties(mode.registry);
                PackFactory.check(properties != null, "expected enabled farm logic is absent " + mode.registry);
                IFarmLogic logic = properties.getLogic(manual);
                PackFactory.check(logic != null && logic.isManual() == manual, "registered farm mode does not match requested behavior");
                FlowQa.log("FORESTRY_REMAINING_CATALOG registry=" + mode.registry + " manual=" + manual
                        + " logic=" + logic.getClass().getName() + " farmables=" + properties.getFarmables().size());
                reused = fixture(base.func_177982_a(25, 0, -11), "forestry/multifarm-3x3-wheat");
                reused.build(world);
                prepare(world);
            }
            if (tick < 60) return null;
            if (tick == 60) {
                reused.start(world);
                TileFarmGearbox gearbox = (TileFarmGearbox) world.func_175625_s(base.func_177982_a(1, 0, 0));
                farm = (FarmController) gearbox.getMultiblockLogic().getController();
                energy = gearbox.getCapability(CapabilityEnergy.ENERGY, EnumFacing.NORTH);
                chest = (IInventory) world.func_175625_s(base.func_177982_a(1, -1, 2));
                PackFactory.check(farm.isAssembled() && energy != null && chest != null && energy.getEnergyStored() == 0,
                        "reused Forestry farm fixture is incomplete or received unexpected power");
                IFarmProperties properties = FarmRegistry.getInstance().getProperties(mode.registry);
                IFarmLogic logic = properties.getLogic(manual);
                for (FarmDirection direction : FarmDirection.values()) farm.setFarmLogic(direction, logic);
                IFarmInventory inventory = farm.getFarmInventory();
                inventory.getGermlingsInventory().func_174888_l();
                inventory.getResourcesInventory().func_174888_l();
                if (mode.seed != null) {
                    ItemStack seed = stack(mode.seed, 32);
                    if (mode == Mode.COCOA) seed.func_77964_b(3);
                    PackFactory.check(inventory.acceptsAsGermling(seed), "native farm rejected its enabled germling " + seed);
                    inventory.getGermlingsInventory().func_70299_a(0, seed);
                }
                List<ISoil> soils = new ArrayList<>(properties.getSoils());
                soils.sort(Comparator.comparing(soil -> soil.getResource().toString()));
                if (!soils.isEmpty()) {
                    ItemStack resource = soils.get(0).getResource().func_77946_l();
                    resource.func_190920_e(64);
                    PackFactory.check(inventory.acceptsAsResource(resource), "native farm rejected its registered soil input");
                    inventory.getResourcesInventory().func_70299_a(0, resource);
                }
                product = stack(mode.product, 1);
                if (mode == Mode.COCOA) product.func_77964_b(3);
                initialFertilizer = fertilizer();
                initialWater = farm.getTankManager().getTank(0).getFluidAmount();
                initialMature = matureCount(world);
                PackFactory.check(initialMature > 0 && SmelteryLine.count(chest, product) == 0,
                        "mature crop fixture or empty farm output check failed");
                for (EntityItem item : world.func_72872_a(EntityItem.class, new AxisAlignedBB(
                        base.func_177982_a(-4, 2, -4), base.func_177982_a(7, 11, 7)))) {
                    PackFactory.check(!item.func_92059_d().func_77969_a(product)
                            && (!lilyEnabled || !item.func_92059_d().func_77969_a(stack("minecraft:ender_pearl", 1))),
                            "fixture spilled a farm product before receiving power");
                }
            }
            energyAccepted += energy.receiveEnergy(1_000, false);
            int harvested = SmelteryLine.count(chest, product);
            int pearls = lilyEnabled ? SmelteryLine.count(chest, stack("minecraft:ender_pearl", 1)) : 0;
            if (harvested == 0 || lilyEnabled && pearls == 0) return null;
            int energyUsed = energyAccepted - energy.getEnergyStored();
            int fertilizerUsed = initialFertilizer - fertilizer();
            PackFactory.check(farm.isAssembled() && energyUsed > 0 && fertilizerUsed > 0
                            && matureCount(world) < initialMature,
                    "farm product lacks native harvest and power/fertilizer consumption evidence");
            if (lilyEnabled) {
                boolean harvestedLily = false;
                for (BlockPos at : lilies) harvestedLily |= !world.func_180495_p(at).equals(mature(PackFactory.block("extrautils2:enderlilly")));
                PackFactory.check(harvestedLily, "ender pearls lack a harvested mature ender lily");
            }
            return "PASS registry=" + mode.registry + " manual=" + manual + " product=" + product
                    + " product_in_chest=" + harvested + " ender_lily_enabled=" + lilyEnabled + " pearls_in_chest=" + pearls
                    + " energy_used_fe=" + energyUsed + " fertilizer_used_items=" + fertilizerUsed
                    + " water_used_mb=" + (initialWater - farm.getTankManager().getTank(0).getFluidAmount())
                    + " mature_blocks=" + initialMature + "->" + matureCount(world) + " normal_tick_harvest=true";
        }

        private int fertilizer() {
            return SmelteryLine.count(farm.getFarmInventory().getFertilizerInventory(),
                    new ItemStack(ModuleCore.getItems().fertilizerCompound));
        }

        private void matureBlock(WorldServer world, BlockPos at, IBlockState state) {
            world.func_180501_a(at, state, 2);
            matureCrops.put(at, state);
        }

        private void prepare(WorldServer world) {
            lilyEnabled = mode == Mode.ENDER && forestry.core.config.Config.isExUtilEnderLilyEnabled()
                    && Item.func_111206_d("extrautils2:enderlilly") != null;
            for (int x = -3; x <= 5; x++) for (int z = -3; z <= 5; z++) {
                if (x >= 0 && x <= 2 && z >= 0 && z <= 2) continue;
                BlockPos ground = base.func_177982_a(x, 3, z);
                IBlockState soil = PackFactory.block(mode == Mode.ENDER ? "minecraft:end_stone"
                        : mode == Mode.ORCHID ? "minecraft:redstone_ore"
                        : mode == Mode.MUSHROOM ? "minecraft:mycelium" : "minecraft:dirt").func_176223_P();
                world.func_180501_a(ground, soil, 2);
                for (int y = 4; y <= 9; y++) world.func_180501_a(base.func_177982_a(x, y, z), Blocks.field_150350_a.func_176223_P(), 2);
                if (mode == Mode.PEAT) {
                    BlockBogEarth block = ModuleCore.getBlocks().bogEarth;
                    IBlockState peat = null;
                    for (IBlockState state : block.func_176194_O().func_177619_a()) {
                        if (BlockBogEarth.getTypeFromState(state) == BlockBogEarth.SoilType.PEAT) peat = state;
                    }
                    PackFactory.check(peat != null, "registered bog earth has no mature peat state");
                    matureBlock(world, ground, peat);
                } else if (mode == Mode.ORCHID) {
                    matureBlock(world, ground.func_177984_a(), mature(PackFactory.block("extrautils2:redorchid")));
                } else if (mode == Mode.COCOA) {
                    if ((x & 1) != 0) {
                        for (int y = 4; y <= 6; y++) world.func_180501_a(base.func_177982_a(x, y, z),
                                PackFactory.block("minecraft:log").func_176203_a(3), 2);
                    }
                } else if ((x & 1) != 0 && (z & 1) != 0) {
                    if (mode == Mode.ENDER) {
                        if (lilyEnabled && ((x + z) & 3) == 0) {
                            BlockPos at = ground.func_177984_a();
                            matureBlock(world, at, mature(PackFactory.block("extrautils2:enderlilly")));
                            lilies.add(at);
                        } else {
                            for (int y = 4; y <= 5; y++) world.func_180501_a(base.func_177982_a(x, y, z),
                                    PackFactory.block("minecraft:chorus_plant").func_176223_P(), 2);
                            matureBlock(world, base.func_177982_a(x, 6, z), mature(PackFactory.block("minecraft:chorus_flower")));
                        }
                    } else {
                        Block block = PackFactory.block(mode == Mode.ARBOREAL ? "minecraft:log" : "minecraft:red_mushroom_block");
                        for (int y = 4; y <= 6; y++) matureBlock(world, base.func_177982_a(x, y, z), block.func_176223_P());
                    }
                }
            }
            // Place pods after every jungle support exists so native neighbour checks cannot spill cocoa.
            if (mode == Mode.COCOA) for (int x = -2; x <= 4; x += 2) for (int z = -3; z <= 5; z++) {
                if (x >= 0 && x <= 2 && z >= 0 && z <= 2) continue;
                if (x + 1 >= 0 && x + 1 <= 2 && z >= 0 && z <= 2) continue;
                for (int y = 4; y <= 6; y++) matureBlock(world, base.func_177982_a(x, y, z),
                        property(mature(PackFactory.block("minecraft:cocoa")), "facing", EnumFacing.EAST));
            }
        }

        private int matureCount(WorldServer world) {
            int count = 0;
            for (Map.Entry<BlockPos, IBlockState> crop : matureCrops.entrySet()) if (world.func_180495_p(crop.getKey()).equals(crop.getValue())) count++;
            return count;
        }

        void cleanup(WorldServer world) {
            if (cleaned) return;
            cleaned = true;
            if (reused != null) world.func_175698_g(base.func_177982_a(1, 0, 0));
        }

        @Override String timeout() {
            return "FAIL registry=" + mode.registry + " manual=" + manual + " energy_accepted_fe=" + energyAccepted
                    + " product_in_chest=" + (chest == null ? 0 : SmelteryLine.count(chest, product))
                    + " ender_lily_enabled=" + lilyEnabled + " errors=" + (farm == null ? "not_started" : farm.getErrorLogic().getErrorStates());
        }
    }

    private static final class BeeModule extends MachineTrial {
        private final BlockAlvearyType type;
        private final Map<BlockPos, Byte> biomes = new LinkedHashMap<>();
        private BioFoundryAll.Probe reused;
        private AlvearyController controller;
        private TileAlveary module;
        private float mutationModifier = Float.NaN;
        private boolean cleaned;

        BeeModule(BlockPos base, BlockAlvearyType type) {
            super("forestry/alveary-" + type.name().toLowerCase(java.util.Locale.ROOT), base);
            this.type = type;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                    BlockPos at = base.func_177982_a(x, 0, z);
                    biomes.put(at, world.func_175726_f(at).func_76605_m()[biomeIndex(at)]);
                }
                reused = fixture(base.func_177982_a(27, 0, 8), "forestry/alveary-combs");
                reused.build(world);
                world.func_180501_a(base.func_177982_a(1, 1, 0),
                        ModuleApiculture.getBlocks().getAlvearyBlock(type).func_176223_P(), 3);
                if (type == BlockAlvearyType.SIEVE) {
                    for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) {
                        if (Math.abs(x) < 3 && Math.abs(z) < 3) continue;
                        world.func_180501_a(base.func_177982_a(x, -1, z), PackFactory.block("minecraft:log").func_176223_P(), 2);
                        for (int y = 0; y <= 2; y++) PackFactory.check(TreeDefinition.Oak.setLeaves(
                                TreeDefinition.Oak.getGenome(), world, player.func_146103_bH(), base.func_177982_a(x, y, z)),
                                "native Forestry tree fixture rejected a pollen leaf");
                    }
                }
            }
            if (tick < 60) return null;
            if (tick == 60) {
                reused.start(world);
                module = (TileAlveary) world.func_175625_s(base.func_177982_a(1, 1, 0));
                controller = (AlvearyController) module.getMultiblockLogic().getController();
                PackFactory.check(controller.isAssembled() && controller.getComponents().size() == 27, "native alveary rejected module structure");
                IAllele[] template = BeeDefinition.FOREST.getTemplate().clone();
                AlleleHelper.getInstance().set(template, EnumBeeChromosome.TEMPERATURE_TOLERANCE, EnumAllele.Tolerance.DOWN_2);
                AlleleHelper.getInstance().set(template, EnumBeeChromosome.FLOWERING, EnumAllele.Flowering.MAXIMUM);
                controller.getBeeInventory().setQueen(BeeManager.beeRoot.getMemberStack(template, EnumBeeType.PRINCESS));
                controller.getBeeInventory().setDrone(BeeManager.beeRoot.getMemberStack(template, EnumBeeType.DRONE));
                if (type == BlockAlvearyType.SIEVE) {
                    IInventory inventory = module.getInternalInventory();
                    inventory.func_70299_a(InventoryAlvearySieve.SLOT_SIEVE, ModuleCore.getItems().craftingMaterial.getWovenSilk());
                    for (int i = 0; i < 4; i++) PackFactory.check(inventory.func_70301_a(i).func_190926_b(), "sieve pollen output was not empty");
                } else {
                    IBeeModifier nativeModifier = ((TileAlvearyStabiliser) module).getBeeModifier();
                    boolean registered = false;
                    for (IBeeModifier modifier : controller.getBeeModifiers()) registered |= modifier == nativeModifier;
                    PackFactory.check(registered, "assembled stabiliser is missing from the native housing modifier chain");
                    mutationModifier = BeeManager.beeRoot.createBeeHousingModifier(controller).getMutationModifier(
                            BeeDefinition.FOREST.getGenome(), BeeDefinition.MEADOWS.getGenome(), 1);
                    PackFactory.check(mutationModifier == 0, "stabiliser did not suppress the effective native mutation modifier");
                }
            }
            PackFactory.check(controller.isAssembled(), "alveary disassembled during native bee work");
            ItemStack queen = controller.getBeeInventory().getQueen();
            boolean mated = !queen.func_190926_b() && BeeManager.beeRoot.isMated(queen);
            boolean droneUsed = controller.getBeeInventory().getDrone().func_190926_b();
            if (!mated || !droneUsed) return null;
            if (type == BlockAlvearyType.STABILISER) {
                if (controller.getBeekeepingLogic().getBeeProgressPercent() <= 0
                        || controller.getBeekeepingLogic().getBeeProgressPercent() >= 100
                        || controller.getBeekeepingLogic().getFlowerPositions().isEmpty()) return null;
                mutationModifier = BeeManager.beeRoot.createBeeHousingModifier(controller).getMutationModifier(
                        BeeDefinition.FOREST.getGenome(), BeeDefinition.MEADOWS.getGenome(), 1);
                PackFactory.check(mutationModifier == 0, "working stabiliser lost its effective mutation suppression");
                return "PASS native_modifier_registered=true effective_mutation_modifier=0 normal_tick_mating=true"
                        + " drone_consumed=1 native_queen_work_cycle=true queen_health_percent=" + controller.getBeekeepingLogic().getBeeProgressPercent()
                        + " flowers=" + controller.getBeekeepingLogic().getFlowerPositions().size()
                        + " offspring_generation_verified=false parts=27";
            }
            IInventory inventory = module.getInternalInventory();
            for (int slot = 0; slot < 4; slot++) {
                ItemStack pollen = inventory.func_70301_a(slot);
                if (pollen.func_190926_b()) continue;
                PackFactory.check(TreeManager.treeRoot.isMember(pollen)
                        && TreeManager.treeRoot.getType(pollen) == EnumGermlingType.POLLEN, "sieve output is not real Forestry tree pollen");
                String product = pollen.toString();
                Container container = module.getContainer(player, 0);
                Slot output = null;
                for (Slot candidate : container.field_75151_b) {
                    if (candidate.field_75224_c == inventory && candidate.getSlotIndex() == slot) output = candidate;
                }
                PackFactory.check(output != null, "native sieve container has no matching pollen output slot");
                ItemStack taken = output.func_190901_a(player, output.func_75209_a(1));
                PackFactory.check(!taken.func_190926_b()
                                && inventory.func_70301_a(InventoryAlvearySieve.SLOT_SIEVE).func_190926_b(),
                        "native pollen extraction did not consume the woven silk");
                return "PASS native_pollination=true pollen=" + product + " pollen_extracted=" + taken.func_190916_E()
                        + " woven_silk_consumed=1 normal_tick_mating=true drone_consumed=1 parts=27";
            }
            return null;
        }

        private static int biomeIndex(BlockPos at) {
            return ((at.func_177952_p() & 15) << 4) | (at.func_177958_n() & 15);
        }

        void cleanup(WorldServer world) {
            if (cleaned) return;
            cleaned = true;
            if (reused != null) world.func_175698_g(base.func_177982_a(1, 1, 0));
            for (Map.Entry<BlockPos, Byte> biome : biomes.entrySet())
                world.func_175726_f(biome.getKey()).func_76605_m()[biomeIndex(biome.getKey())] = biome.getValue();
        }

        @Override String timeout() {
            return "FAIL module=" + type + " effective_mutation_modifier=" + mutationModifier
                    + " queen=" + (controller == null ? "not_started" : controller.getBeeInventory().getQueen())
                    + " errors=" + (controller == null ? "not_started" : controller.getErrorLogic().getErrorStates());
        }
    }
}
