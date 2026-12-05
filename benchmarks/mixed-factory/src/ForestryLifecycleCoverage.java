package qa.flow;

import com.pam.harvestcraft.blocks.growables.BlockPamFruit;
import forestry.api.apiculture.BeeManager;
import forestry.api.apiculture.EnumBeeChromosome;
import forestry.api.apiculture.EnumBeeType;
import forestry.api.apiculture.IBee;
import forestry.api.apiculture.IBeeGenome;
import forestry.api.apiculture.IBeeModifier;
import forestry.api.apiculture.hives.IHiveRegistry.HiveType;
import forestry.api.farming.FarmDirection;
import forestry.api.farming.IFarmInventory;
import forestry.api.farming.IFarmLogic;
import forestry.api.farming.IFarmProperties;
import forestry.api.farming.IFarmable;
import forestry.api.genetics.IAllele;
import forestry.apiculture.InventoryBeeHousing;
import forestry.apiculture.ModuleApiculture;
import forestry.apiculture.blocks.BlockAlvearyType;
import forestry.apiculture.genetics.BeeDefinition;
import forestry.apiculture.multiblock.AlvearyController;
import forestry.apiculture.multiblock.TileAlveary;
import forestry.apiculture.multiblock.TileAlvearyStabiliser;
import forestry.apiculture.tiles.TileHive;
import forestry.core.ModuleCore;
import forestry.core.genetics.alleles.AlleleHelper;
import forestry.core.genetics.alleles.EnumAllele;
import forestry.farming.FarmRegistry;
import forestry.farming.multiblock.FarmController;
import forestry.farming.tiles.TileFarmGearbox;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.BlockCrops;
import net.minecraft.block.BlockLeaves;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;

final class ForestryLifecycleCoverage {
    static final String GROUP = "forestry-lifecycle";
    static final String SWARM_GROUP = "forestry-natural-swarm";
    static final int SWARM_WINDOW_TICKS = 12_060;
    private static List<MachineTrial> active;
    private static Environment environment;

    static int windowTicks() {
        return Math.max(3_660, ModuleApiculture.ticksPerBeeWorkCycle * 20 + 2_060);
    }

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            environment = new Environment(world);
            active = new ArrayList<>();
            active.add(new FarmMode(origin, true, true));
            active.add(new FarmMode(origin.func_177982_a(24, 0, 0), true, false));
            active.add(new FarmMode(origin.func_177982_a(48, 0, 0), false, false));
            active.add(new BeeLife(origin.func_177982_a(0, 0, 32), false));
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        return update(world, player, tick, windowTicks(), record);
    }

    static boolean runSwarm(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                            BiConsumer<String, String> record) {
        if (tick == 0) {
            environment = new Environment(world);
            active = new ArrayList<>();
            active.add(new BeeLife(origin, true));
            active.removeIf(trial -> !MachineSuite.selected(SWARM_GROUP + "/" + trial.id));
        }
        return update(world, player, tick, SWARM_WINDOW_TICKS, record);
    }

    private static boolean update(WorldServer world, EntityPlayerMP player, int tick, int limit,
                                  BiConsumer<String, String> record) {
        boolean complete = MachineTrial.update(active, world, player, tick, limit, record);
        for (MachineTrial trial : active) if (trial.done) {
            if (trial instanceof FarmMode) ((FarmMode) trial).cleanup(world);
            if (trial instanceof BeeLife) ((BeeLife) trial).cleanup(world);
        }
        if (complete) environment.restore(world);
        return complete;
    }

    private static BioFoundryAll.Probe fixture(BlockPos origin, String id) {
        List<BioFoundryAll.Probe> probes = new ArrayList<>();
        BioFoundryForestry.add(probes, origin);
        for (BioFoundryAll.Probe probe : probes) if (id.equals(probe.id)) return probe;
        throw new IllegalStateException("existing Forestry fixture is missing " + id);
    }

    private static final class Environment {
        final long time;
        final boolean rain, thunder;
        final int rainTime, thunderTime;
        final String daylight, weather;

        Environment(WorldServer world) {
            time = world.func_72820_D();
            rain = world.func_72912_H().func_76059_o();
            thunder = world.func_72912_H().func_76061_m();
            rainTime = world.func_72912_H().func_76083_p();
            thunderTime = world.func_72912_H().func_76071_n();
            daylight = world.func_82736_K().func_82767_a("doDaylightCycle");
            weather = world.func_82736_K().func_82767_a("doWeatherCycle");
        }

        void restore(WorldServer world) {
            world.func_72877_b(time);
            world.func_82736_K().func_82764_b("doDaylightCycle", daylight);
            world.func_82736_K().func_82764_b("doWeatherCycle", weather);
            world.func_72912_H().func_76084_b(rain);
            world.func_72912_H().func_76069_a(thunder);
            world.func_72912_H().func_76080_g(rainTime);
            world.func_72912_H().func_76090_f(thunderTime);
        }
    }

    private static final class FarmMode extends MachineTrial {
        private final boolean orchard, manual;
        private final Map<BlockPos, IBlockState> mature = new LinkedHashMap<>();
        private BioFoundryAll.Probe reused;
        private FarmController farm;
        private IEnergyStorage energy;
        private IInventory chest;
        private ItemStack product;
        private int initialFertilizer, initialWater, energyAccepted, initialMature;
        private boolean cleaned;

        FarmMode(BlockPos base, boolean orchard, boolean manual) {
            super("forestry/" + (orchard ? "orchard" : "crops") + (manual ? "-manual" : "-managed"), base);
            this.orchard = orchard;
            this.manual = manual;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                reused = fixture(base.func_177982_a(25, 0, -11), "forestry/multifarm-3x3-wheat");
                reused.build(world);
                IBlockState crop;
                if (orchard) {
                    Block block = PackFactory.block("harvestcraft:pambanana");
                    PackFactory.check(block instanceof BlockPamFruit, "enabled orchard banana fruit block is absent");
                    BlockPamFruit fruit = (BlockPamFruit) block;
                    product = new ItemStack(fruit.getFruitItem());
                    crop = fruit.func_176223_P().func_177226_a(fruit.getAgeProperty(), fruit.getMatureAge());
                } else {
                    product = new ItemStack(Item.func_111206_d("minecraft:wheat"));
                    crop = Blocks.field_150464_aj.func_176223_P().func_177226_a(BlockCrops.field_176488_a, 7);
                }
                for (int x = -3; x <= 5; x++) for (int z = -3; z <= 5; z++) {
                    if (x >= 0 && x <= 2 && z >= 0 && z <= 2) continue;
                    BlockPos at = base.func_177982_a(x, 4, z);
                    if (orchard) world.func_180501_a(at.func_177984_a(),
                            Blocks.field_150362_t.func_176223_P().func_177226_a(BlockLeaves.field_176236_b, false), 2);
                    world.func_180501_a(at, crop, 2);
                    mature.put(at, crop);
                }
            }
            if (tick < 60) return null;
            if (tick == 60) {
                reused.start(world);
                TileFarmGearbox gearbox = (TileFarmGearbox) world.func_175625_s(base.func_177982_a(1, 0, 0));
                farm = (FarmController) gearbox.getMultiblockLogic().getController();
                energy = gearbox.getCapability(CapabilityEnergy.ENERGY, EnumFacing.NORTH);
                chest = (IInventory) world.func_175625_s(base.func_177982_a(1, -1, 2));
                PackFactory.check(farm.isAssembled() && energy != null && energy.getEnergyStored() == 0
                        && chest != null && SmelteryLine.count(chest, product) == 0, "reused farm fixture is not empty and assembled");
                IFarmProperties properties = FarmRegistry.getInstance().getProperties(orchard ? "farmOrchard" : "farmCrops");
                PackFactory.check(properties != null, "requested farm behavior is not registered");
                IFarmLogic logic = properties.getLogic(manual);
                PackFactory.check(logic != null && logic.isManual() == manual, "native farm mode differs from requested manual value");
                for (FarmDirection direction : FarmDirection.values()) farm.setFarmLogic(direction, logic);
                IFarmInventory inventory = farm.getFarmInventory();
                if (orchard) {
                    inventory.getGermlingsInventory().func_174888_l();
                    BlockPos example = mature.keySet().iterator().next();
                    boolean registered = false;
                    for (IFarmable farmable : properties.getFarmables())
                        registered |= farmable.getCropAt(world, example, world.func_180495_p(example)) != null;
                    PackFactory.check(registered, "enabled orchard integration does not recognize mature banana fruit");
                }
                initialFertilizer = fertilizer();
                initialWater = farm.getTankManager().getTank(0).getFluidAmount();
                initialMature = matureCount(world);
                PackFactory.check(initialMature > 0 && initialFertilizer > 0 && initialWater > 0, "farm fixture lacks mature input or supplies");
                for (EntityItem drop : world.func_72872_a(EntityItem.class, new AxisAlignedBB(
                        base.func_177982_a(-4, 2, -4), base.func_177982_a(7, 7, 7))))
                    PackFactory.check(!drop.func_92059_d().func_77969_a(product), "fixture spilled a product before normal powered harvest");
            }
            energyAccepted += energy.receiveEnergy(1_000, false);
            int harvested = SmelteryLine.count(chest, product);
            if (harvested == 0) return tick >= 3_660 ? timeout() : null;
            int energyUsed = energyAccepted - energy.getEnergyStored();
            int fertilizerUsed = initialFertilizer - fertilizer();
            int changed = initialMature - matureCount(world);
            PackFactory.check(farm.isAssembled() && energyUsed > 0 && fertilizerUsed > 0 && changed > 0,
                    "native farm output lacks mature input change and actual supply consumption");
            return "PASS registry=" + (orchard ? "farmOrchard" : "farmCrops") + " manual=" + manual
                    + " native_tick_harvest=true product=" + product + " adjacent_chest_count=" + harvested
                    + " mature_inputs_changed=" + changed + " energy_used_fe=" + energyUsed
                    + " fertilizer_used=" + fertilizerUsed + " water_used_mb="
                    + (initialWater - farm.getTankManager().getTank(0).getFluidAmount());
        }

        private int fertilizer() {
            return SmelteryLine.count(farm.getFarmInventory().getFertilizerInventory(),
                    new ItemStack(ModuleCore.getItems().fertilizerCompound));
        }

        private int matureCount(WorldServer world) {
            int count = 0;
            for (Map.Entry<BlockPos, IBlockState> crop : mature.entrySet())
                if (world.func_180495_p(crop.getKey()).equals(crop.getValue())) count++;
            return count;
        }

        void cleanup(WorldServer world) {
            if (cleaned) return;
            cleaned = true;
            if (reused != null) world.func_175698_g(base.func_177982_a(1, 0, 0));
        }

        @Override String timeout() {
            return "FAIL normal_tick_limit=3660 manual=" + manual + " orchard=" + orchard
                    + " energy_accepted_fe=" + energyAccepted + " adjacent_product="
                    + (chest == null ? 0 : SmelteryLine.count(chest, product))
                    + " errors=" + (farm == null ? "not_started" : farm.getErrorLogic().getErrorStates());
        }
    }

    private static final class BeeLife extends MachineTrial {
        private final boolean swarm;
        private final Map<BlockPos, Byte> biomes = new LinkedHashMap<>();
        private final List<BlockPos> modules = new ArrayList<>();
        private final List<IInventory> inducerInventories = new ArrayList<>();
        private final Set<BlockPos> previousHives = new HashSet<>();
        private BioFoundryAll.Probe reused;
        private AlvearyController controller;
        private ItemStack inducer;
        private int chance, initialInducers, matedAt = -1, maxHealth, minimumHealth = Integer.MAX_VALUE;
        private int queenGeneration, princesses, drones, elapsed;
        private boolean mated, worked, cleaned;
        private float mutationModifier = Float.NaN;

        BeeLife(BlockPos base, boolean swarm) {
            super(swarm ? "forestry/alveary-natural-swarm" : "forestry/alveary-stabiliser-offspring", base);
            this.swarm = swarm;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) throws Exception {
            elapsed = tick;
            if (tick == 0) {
                for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                    BlockPos at = base.func_177982_a(x, 0, z);
                    biomes.put(at, world.func_175726_f(at).func_76605_m()[biomeIndex(at)]);
                }
                reused = fixture(base.func_177982_a(27, 0, 8), "forestry/alveary-combs");
                reused.build(world);
                modules.add(base.func_177982_a(1, 1, 0));
                if (swarm) {
                    modules.add(base.func_177982_a(-1, 1, 0));
                    modules.add(base.func_177982_a(0, 1, 1));
                    modules.add(base.func_177982_a(0, 1, -1));
                }
                BlockAlvearyType type = swarm ? BlockAlvearyType.SWARMER : BlockAlvearyType.STABILISER;
                for (BlockPos at : modules) world.func_180501_a(at,
                        ModuleApiculture.getBlocks().getAlvearyBlock(type).func_176223_P(), 3);
                if (swarm) {
                    // Four real modules keep their native 500/1000-tick clocks and registered chances.
                    for (int x = -41; x <= 40; x++) for (int z = -41; z <= 40; z++) {
                        if (Math.abs(x) <= 3 && Math.abs(z) <= 3) continue;
                        world.func_180501_a(base.func_177982_a(x, -1, z), Blocks.field_150346_d.func_176223_P(), 2);
                    }
                    for (TileEntity tile : new ArrayList<>(world.field_147482_g))
                        if (tile instanceof TileHive && withinSwarmRange(tile.func_174877_v())) previousHives.add(tile.func_174877_v());
                }
            }
            if (tick < 60) return null;
            if (tick == 60) {
                reused.start(world);
                TileAlveary module = (TileAlveary) world.func_175625_s(modules.get(0));
                controller = (AlvearyController) module.getMultiblockLogic().getController();
                PackFactory.check(controller.isAssembled() && controller.getComponents().size() == 27,
                        "native alveary rejected its functional modules");
                IAllele[] mother = template(BeeDefinition.FOREST, swarm);
                IAllele[] father = template(swarm ? BeeDefinition.FOREST : BeeDefinition.MEADOWS, swarm);
                ItemStack princess = BeeManager.beeRoot.getMemberStack(mother, EnumBeeType.PRINCESS);
                queenGeneration = BeeManager.beeRoot.getMember(princess).getGeneration();
                controller.getBeeInventory().setQueen(princess);
                controller.getBeeInventory().setDrone(BeeManager.beeRoot.getMemberStack(father, EnumBeeType.DRONE));
                IInventory products = controller.getInternalInventory();
                for (int i = InventoryBeeHousing.SLOT_PRODUCT_1; i < products.func_70302_i_(); i++)
                    PackFactory.check(products.func_70301_a(i).func_190926_b(), "alveary lifecycle product inventory was not initially empty");
                if (swarm) supplyInducers(world);
                else {
                    IBeeModifier nativeModifier = ((TileAlvearyStabiliser) module).getBeeModifier();
                    boolean registered = false;
                    for (IBeeModifier modifier : controller.getBeeModifiers()) registered |= modifier == nativeModifier;
                    PackFactory.check(registered, "native stabiliser is missing from the housing modifier chain");
                    checkMutationModifier();
                }
            }
            PackFactory.check(controller.isAssembled(), "alveary disassembled during complete native lifecycle");
            ItemStack queen = controller.getBeeInventory().getQueen();
            if (!queen.func_190926_b() && BeeManager.beeRoot.isMated(queen)) {
                IBee bee = BeeManager.beeRoot.getMember(queen);
                if (!mated) {
                    PackFactory.check(controller.getBeeInventory().getDrone().func_190926_b(),
                            "native mating did not consume its single drone");
                    mated = true;
                    matedAt = tick;
                    maxHealth = bee.getMaxHealth();
                }
                minimumHealth = Math.min(minimumHealth, bee.getHealth());
                worked |= bee.getHealth() < maxHealth && !controller.getBeekeepingLogic().getFlowerPositions().isEmpty();
            }
            if (swarm) return findSwarm(world, tick);
            checkMutationModifier();
            countOffspring();
            if (!mated || !worked || !queen.func_190926_b() || princesses == 0 || drones == 0) return null;
            return "PASS native_mating=true drone_consumed=1 natural_queen_death=true shortest_native_lifespan=10"
                    + " queen_max_health=" + maxHealth + " lowest_observed_health=" + minimumHealth
                    + " new_princesses=" + princesses + " new_drones=" + drones
                    + " native_product_inventory=true offspring_generation_verified=true inheritance_verified=true"
                    + " effective_mutation_modifier=" + mutationModifier + " normal_ticks=" + tick
                    + " mating_tick=" + matedAt + " work_cycle_ticks=" + ModuleApiculture.ticksPerBeeWorkCycle;
        }

        private static IAllele[] template(BeeDefinition species, boolean swarm) {
            IAllele[] template = species.getTemplate().clone();
            AlleleHelper.getInstance().set(template, EnumBeeChromosome.TEMPERATURE_TOLERANCE, EnumAllele.Tolerance.DOWN_2);
            AlleleHelper.getInstance().set(template, EnumBeeChromosome.LIFESPAN,
                    swarm ? EnumAllele.Lifespan.LONGEST : EnumAllele.Lifespan.SHORTEST);
            return template;
        }

        private void checkMutationModifier() {
            mutationModifier = BeeManager.beeRoot.createBeeHousingModifier(controller).getMutationModifier(
                    BeeDefinition.FOREST.getGenome(), BeeDefinition.MEADOWS.getGenome(), 1);
            PackFactory.check(mutationModifier == 0, "working stabiliser lost the native zero mutation modifier");
        }

        private void countOffspring() {
            princesses = 0;
            drones = 0;
            IInventory inventory = controller.getInternalInventory();
            for (int slot = InventoryBeeHousing.SLOT_PRODUCT_1; slot < inventory.func_70302_i_(); slot++) {
                ItemStack stack = inventory.func_70301_a(slot);
                if (stack.func_190926_b() || !BeeManager.beeRoot.isMember(stack)) continue;
                EnumBeeType type = BeeManager.beeRoot.getType(stack);
                PackFactory.check(type == EnumBeeType.PRINCESS || type == EnumBeeType.DRONE, "unexpected bee lifecycle product type");
                IBee offspring = BeeManager.beeRoot.getMember(stack);
                IBeeGenome genome = offspring.getGenome();
                PackFactory.check(parentalSpecies(genome.getPrimary().getUID()) && parentalSpecies(genome.getSecondary().getUID()),
                        "stabilised offspring inherited a species outside its actual parents");
                if (type == EnumBeeType.PRINCESS) {
                    PackFactory.check(offspring.getGeneration() == queenGeneration + 1, "new princess lacks the native next generation number");
                    princesses += stack.func_190916_E();
                } else drones += stack.func_190916_E();
            }
        }

        private static boolean parentalSpecies(String uid) {
            return uid.equals(BeeDefinition.FOREST.getGenome().getPrimary().getUID())
                    || uid.equals(BeeDefinition.MEADOWS.getGenome().getPrimary().getUID());
        }

        private void supplyInducers(WorldServer world) {
            for (Map.Entry<ItemStack, Integer> entry : BeeManager.inducers.entrySet()) {
                if (entry.getKey().func_190926_b() || entry.getValue() == null || entry.getValue() <= chance) continue;
                chance = entry.getValue();
                inducer = entry.getKey().func_77946_l();
            }
            PackFactory.check(inducer != null && chance > 0 && chance <= 1_000, "no enabled native swarmer inducer is registered");
            for (BlockPos at : modules) {
                TileAlveary module = (TileAlveary) world.func_175625_s(at);
                PackFactory.check(module.getMultiblockLogic().getController() == controller, "swarmer module did not join the shared alveary");
                IInventory inventory = module.getInternalInventory();
                ItemStack supply = inducer.func_77946_l();
                supply.func_190920_e(Math.min(32, supply.func_77976_d()));
                PackFactory.check(inventory.func_94041_b(0, supply), "native swarmer rejected its registered inducer");
                inventory.func_70299_a(0, supply);
                inducerInventories.add(inventory);
                initialInducers += supply.func_190916_E();
            }
            FlowQa.log("FORESTRY_NATURAL_SWARM_SETUP actual_inducer=" + inducer + " chance_per_1000=" + chance
                    + " physical_swarmer_modules=" + modules.size() + " unchanged_normal_check_ticks=500 spawn_check_ticks=1000"
                    + " tick_limit=" + SWARM_WINDOW_TICKS);
        }

        private int consumedInducers() {
            int remaining = 0;
            for (IInventory inventory : inducerInventories) remaining += SmelteryLine.count(inventory, inducer);
            return initialInducers - remaining;
        }

        private String findSwarm(WorldServer world, int tick) throws ReflectiveOperationException {
            if (!mated || !worked || tick % 50 != 0) return null;
            IBlockState expected = ModuleApiculture.getBlocks().beehives.getStateForType(HiveType.SWARM);
            for (TileEntity tile : new ArrayList<>(world.field_147482_g)) {
                if (!(tile instanceof TileHive)) continue;
                BlockPos at = tile.func_174877_v();
                if (!withinSwarmRange(at) || previousHives.contains(at) || !world.func_180495_p(at).equals(expected)) continue;
                // Read the actual generated inventory. The tile's getContainedBee fallback synthesises a bee from block metadata.
                Field field = TileHive.class.getDeclaredField("contained");
                field.setAccessible(true);
                IInventory contained = (IInventory) field.get(tile);
                for (int slot = 0; slot < contained.func_70302_i_(); slot++) {
                    ItemStack princess = contained.func_70301_a(slot);
                    if (princess.func_190926_b() || !BeeManager.beeRoot.isMember(princess)) continue;
                    PackFactory.check(BeeManager.beeRoot.getType(princess) == EnumBeeType.PRINCESS, "new natural swarm hive contains the wrong bee type");
                    IBee bee = BeeManager.beeRoot.getMember(princess);
                    PackFactory.check(!bee.isNatural() && bee.getGenome().getPrimary().getUID().equals(
                                    BeeDefinition.FOREST.getGenome().getPrimary().getUID()),
                            "new swarm princess lacks native swarmer origin and mother species");
                    PackFactory.check(worked && consumedInducers() > 0, "swarm output lacks real queen work and inducer consumption");
                    return "PASS natural_swarm_hive=true generated_hive=" + at + " native_contained_princess=" + princess
                            + " swarmed_princess_natural_flag=false registered_inducer=" + inducer + " chance_per_1000=" + chance
                            + " physical_swarmer_modules=" + modules.size() + " consumed_inducers=" + consumedInducers()
                            + " normal_ticks=" + tick + " success_rate_modified=false extra_tile_updates=0";
                }
            }
            return null;
        }

        private boolean withinSwarmRange(BlockPos at) {
            return at.func_177958_n() >= base.func_177958_n() - 41 && at.func_177958_n() <= base.func_177958_n() + 40
                    && at.func_177952_p() >= base.func_177952_p() - 41 && at.func_177952_p() <= base.func_177952_p() + 40
                    && Math.abs(at.func_177956_o() - base.func_177956_o()) <= 4;
        }

        private static int biomeIndex(BlockPos at) {
            return ((at.func_177952_p() & 15) << 4) | (at.func_177958_n() & 15);
        }

        void cleanup(WorldServer world) {
            if (cleaned) return;
            cleaned = true;
            for (BlockPos at : modules) world.func_175698_g(at);
            for (Map.Entry<BlockPos, Byte> biome : biomes.entrySet())
                world.func_175726_f(biome.getKey()).func_76605_m()[biomeIndex(biome.getKey())] = biome.getValue();
        }

        @Override String timeout() {
            return "FAIL completed_lifecycle=false swarm=" + swarm + " normal_ticks=" + elapsed
                    + " normal_tick_limit=" + (swarm ? SWARM_WINDOW_TICKS : windowTicks()) + " mated=" + mated
                    + " queen_worked=" + worked + " queen_max_health=" + maxHealth
                    + " lowest_observed_health=" + minimumHealth + " offspring_princesses=" + princesses
                    + " offspring_drones=" + drones + " chance_per_1000=" + chance
                    + " consumed_inducers=" + (inducer == null ? 0 : consumedInducers())
                    + " queen=" + (controller == null ? "not_started" : controller.getBeeInventory().getQueen())
                    + " errors=" + (controller == null ? "not_started" : controller.getErrorLogic().getErrorStates());
        }
    }
}
