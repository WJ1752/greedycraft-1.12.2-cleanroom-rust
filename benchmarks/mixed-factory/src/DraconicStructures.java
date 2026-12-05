package qa.flow;

import cofh.thermalexpansion.block.machine.BlockMachine;
import com.brandon3055.brandonscore.utils.Teleporter.TeleportLocation;
import com.brandon3055.draconicevolution.DEFeatures;
import com.brandon3055.draconicevolution.api.OreDictHelper;
import com.brandon3055.draconicevolution.api.fusioncrafting.FusionRecipeAPI;
import com.brandon3055.draconicevolution.api.fusioncrafting.IFusionRecipe;
import com.brandon3055.draconicevolution.api.fusioncrafting.SimpleFusionRecipe;
import com.brandon3055.draconicevolution.blocks.reactor.tileentity.TileReactorComponent;
import com.brandon3055.draconicevolution.blocks.reactor.tileentity.TileReactorCore;
import com.brandon3055.draconicevolution.blocks.reactor.tileentity.TileReactorCore.ReactorState;
import com.brandon3055.draconicevolution.blocks.reactor.tileentity.TileReactorEnergyInjector;
import com.brandon3055.draconicevolution.blocks.tileentity.TileCraftingInjector;
import com.brandon3055.draconicevolution.blocks.tileentity.TileDislocatorReceptacle;
import com.brandon3055.draconicevolution.blocks.tileentity.TileFusionCraftingCore;
import com.brandon3055.draconicevolution.blocks.tileentity.TilePortal;
import com.brandon3055.draconicevolution.handlers.DislocatorLinkHandler;
import com.brandon3055.draconicevolution.inventory.ContainerReactor;
import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.MoverType;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.ClickType;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.oredict.OreDictionary;

final class DraconicStructures {
    private static final String GROUP = "draconic-structures";
    private static final String[] TIERS = {"basic", "wyvern", "draconic", "chaotic"};
    private static final EnumFacing[] SIDES = {EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST};
    private static final GameProfile TEST_PLAYER = new GameProfile(
            UUID.fromString("81561fac-cb2a-44b4-a57d-e277a5857171"), "[DraconicQA]");
    private static final List<MachineTrial> trials = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String,String> record) {
        if (tick == 0) {
            trials.clear();
            for (int tier = 0; tier < TIERS.length; tier++) {
                trials.add(new Fusion(origin.func_177982_a(-24 + 16 * tier, 8, -20), tier));
            }
            trials.add(new Gate(origin.func_177982_a(-21, 8, 16)));
            trials.add(new Reactor(origin.func_177982_a(20, 8, 20)));
            trials.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        return MachineTrial.update(trials, world, player, tick, 12_000, record);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static final class Fusion extends MachineTrial {
        private final int tier;
        private final List<TileCraftingInjector> injectors = new ArrayList<>();
        private TileFusionCraftingCore core;
        private IFusionRecipe recipe;
        private List<ItemStack> ingredients;
        private ItemStack catalyst;
        private ItemStack expected;
        private long charged;

        Fusion(BlockPos base, int tier) {
            super("draconicevolution/fusion-" + TIERS[tier], base);
            this.tier = tier;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                List<IFusionRecipe> registered = FusionRecipeAPI.getRecipes();
                recipe = registered.stream()
                        .filter(r -> r.getClass() == SimpleFusionRecipe.class && r.getRecipeTier() == tier)
                        .filter(this::hasConcreteItems)
                        .min(Comparator.comparingLong(IFusionRecipe::getIngredientEnergyCost))
                        .orElse(null);
                if (recipe == null) return "FAIL no runnable registered fusion recipe for " + TIERS[tier];
                catalyst = recipe.getRecipeCatalyst().func_77946_l();
                expected = recipe.getRecipeOutput(catalyst).func_77946_l();
                ingredients = resolveIngredients(recipe);
                world.func_175656_a(base, DEFeatures.fusionCraftingCore.func_176223_P());
                core = (TileFusionCraftingCore) world.func_175625_s(base);
                setUpInjectors(world, Math.max(0, tier - 1));
                if (tier > 0) {
                    require("tierLow".equals(recipe.canCraft(core, world, base)), "recipe did not report an injector tier mismatch");
                    core.attemptStartCrafting();
                    require(!core.craftingInProgress(), "recipe accepted " + TIERS[tier - 1] + " injectors");
                    setUpInjectors(world, tier);
                }
                core.attemptStartCrafting();
                require(core.craftingInProgress() && core.activeRecipe == recipe,
                        "registered recipe did not start " + expected + " injectors=" + core.getInjectors().size());
                return null;
            }
            ItemStack output = core.getStackInCore(1);
            if (!output.func_190926_b()) {
                require(ItemStack.func_77989_b(output, expected), "unexpected fusion output " + output);
                require(core.getStackInCore(0).func_190926_b(), "catalyst remained");
                require(injectors.stream().allMatch(i -> i.getStackInPedestal().func_190926_b()), "ingredients remained");
                require(charged == recipe.getIngredientEnergyCost() * ingredients.size(), "unexpected RF accepted " + charged);
                return "PASS output=" + output + " catalyst=" + catalyst + " ingredientsConsumed=" + ingredients.size()
                        + " acceptedRF=" + charged + (tier > 0 ? " lowerTierRejected=" + TIERS[tier - 1] : "");
            }
            if (tick >= 1100) return timeout();
            require(core.craftingInProgress(), "fusion interrupted before output");
            for (TileCraftingInjector injector : injectors) {
                EnumFacing back = injector.getDirection().func_176734_d();
                charged += injector.receiveEnergy(back, Integer.MAX_VALUE, false);
            }
            return null;
        }

        private boolean hasConcreteItems(IFusionRecipe candidate) {
            List<?> inputs = candidate.getRecipeIngredients();
            ItemStack input = candidate.getRecipeCatalyst();
            if (inputs.isEmpty() || inputs.size() > 36 || input.func_190926_b()
                    || candidate.getRecipeOutput(input).func_190926_b() || candidate.getIngredientEnergyCost() <= 0) return false;
            List<ItemStack> concrete = resolveIngredients(candidate);
            return concrete.stream().allMatch(stack -> !stack.func_190926_b()
                    && stack.func_77960_j() != OreDictionary.WILDCARD_VALUE
                    && !stack.func_77973_b().hasContainerItem(stack));
        }

        private List<ItemStack> resolveIngredients(IFusionRecipe candidate) {
            List<ItemStack> concrete = new ArrayList<>();
            for (Object ingredient : candidate.getRecipeIngredients()) {
                ItemStack stack = OreDictHelper.resolveObject(ingredient);
                concrete.add(stack == null ? ItemStack.field_190927_a : stack.func_77946_l());
            }
            return concrete;
        }

        private void setUpInjectors(WorldServer world, int injectorTier) {
            injectors.clear();
            for (int index = 0; index < ingredients.size(); index++) {
                EnumFacing side = SIDES[index / 9];
                int slot = index % 9;
                BlockPos at = base.func_177967_a(side, 4);
                at = side.func_176740_k() == EnumFacing.Axis.Z ? at.func_177982_a(slot % 3 - 1, slot / 3 - 1, 0)
                        : at.func_177982_a(0, slot / 3 - 1, slot % 3 - 1);
                world.func_175656_a(at, DEFeatures.craftingInjector.func_176203_a(injectorTier));
                TileCraftingInjector injector = (TileCraftingInjector) world.func_175625_s(at);
                injector.facing.value = (byte) side.func_176734_d().func_176745_a();
                require(injector.getPedestalTier() == injectorTier && injector.canConnectEnergy(side), "incorrect injector at " + at);
                injector.setStackInPedestal(ingredients.get(index).func_77946_l());
                injectors.add(injector);
            }
            core.setStackInCore(0, catalyst.func_77946_l());
            core.updateInjectors();
            require(core.getInjectors().size() == injectors.size(), "fusion core found " + core.getInjectors().size()
                    + " of " + injectors.size() + " injectors");
            require(recipe.matches(core, world, base), "registered inputs did not match " + expected);
        }

        @Override String timeout() {
            return "FAIL fusion timed out expectedOutput=" + expected + " actualOutput=" + core.getStackInCore(1)
                    + " acceptedRF=" + charged + " stage=" + core.getCraftingStage();
        }
    }

    private static final class Gate extends MachineTrial {
        private final BlockPos destination;
        private TileDislocatorReceptacle first;
        private TileDislocatorReceptacle second;
        private ItemStack forward;
        private ItemStack returnLink;
        private EntityPig going;
        private EntityPig returning;
        private TeleportLocation firstArrival;
        private TeleportLocation secondArrival;
        private boolean there;
        private boolean back;

        Gate(BlockPos base) {
            super("draconicevolution/paired-dislocator-gate", base);
            destination = base.func_177982_a(18, 0, 0);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                first = makeGate(world, base);
                second = makeGate(world, destination);
                FakePlayer operator = FakePlayerFactory.get(world, TEST_PLAYER);
                operator.field_71071_by.func_174888_l();
                operator.func_184611_a(EnumHand.MAIN_HAND, new ItemStack(DEFeatures.dislocatorBound, 1, 1));
                require(DEFeatures.dislocatorBound.func_77659_a(world, operator, EnumHand.MAIN_HAND).func_188397_a()
                        == EnumActionResult.SUCCESS, "point-to-point dislocator did not split");
                List<ItemStack> links = new ArrayList<>();
                for (ItemStack item : operator.field_71071_by.field_70462_a) {
                    if (item.func_77973_b() == DEFeatures.dislocatorBound && DEFeatures.dislocatorBound.isValid(item)) {
                        links.add(item.func_77946_l());
                    }
                }
                operator.field_71071_by.func_174888_l();
                require(links.size() == 2, "expected two bound dislocators, got " + links.size());
                forward = links.get(0);
                returnLink = links.get(1);
                require(DEFeatures.dislocatorBound.getLinkID(forward).equals(DEFeatures.dislocatorBound.getLinkToID(returnLink))
                        && DEFeatures.dislocatorBound.getLinkID(returnLink).equals(DEFeatures.dislocatorBound.getLinkToID(forward)),
                        "dislocator IDs are not reciprocal");
                first.func_70299_a(0, forward);
                second.func_70299_a(0, returnLink);
                return null;
            }
            if (going == null) {
                if (tick > 60) {
                    String failure = "FAIL linked gates did not activate source=" + first.ACTIVE.value
                            + " destination=" + second.ACTIVE.value;
                    closeGates();
                    return failure;
                }
                if (!linked(world, first, second, forward, base) || !linked(world, second, first, returnLink, destination)) return null;
                firstArrival = DEFeatures.dislocatorBound.getLocation(returnLink, world);
                secondArrival = DEFeatures.dislocatorBound.getLocation(forward, world);
                if (firstArrival == null || secondArrival == null) return null;
                going = spawn(world, base.func_177982_a(1, 1, 0));
                returning = spawn(world, destination.func_177982_a(1, 1, 0));
                return null;
            }
            there |= arrived(going, secondArrival, destination);
            back |= arrived(returning, firstArrival, base);
            if ((!there || !back) && tick < 100) return null;
            going.func_70106_y();
            returning.func_70106_y();
            closeGates();
            return (there && back ? "PASS" : "FAIL") + " paired gates at " + base + " and " + destination
                    + " entityAtDestination=" + there + " entityAtSource=" + back
                    + " forwardPosition=" + going.func_180425_c() + " returnPosition=" + returning.func_180425_c();
        }

        private void closeGates() {
            first.func_70299_a(0, ItemStack.field_190927_a);
            second.func_70299_a(0, ItemStack.field_190927_a);
        }

        private static TileDislocatorReceptacle makeGate(WorldServer world, BlockPos origin) {
            for (int x = 0; x < 4; x++) {
                for (int y = 0; y < 5; y++) {
                    BlockPos at = origin.func_177982_a(x, y, 0);
                    if (x == 0 || y == 0 || x == 3 || y == 4) {
                        Block block = x == 0 && y == 1 ? DEFeatures.dislocatorReceptacle : DEFeatures.infusedObsidian;
                        world.func_175656_a(at, block.func_176223_P());
                    }
                }
                world.func_175656_a(origin.func_177982_a(x, 0, -1), Blocks.field_150348_b.func_176223_P());
                world.func_175656_a(origin.func_177982_a(x, 0, 1), Blocks.field_150348_b.func_176223_P());
            }
            return (TileDislocatorReceptacle) world.func_175625_s(origin.func_177984_a());
        }

        private static boolean linked(WorldServer world, TileDislocatorReceptacle from, TileDislocatorReceptacle to,
                                      ItemStack link, BlockPos gate) {
            BlockPos inside = gate.func_177982_a(1, 1, 0);
            return from.ACTIVE.value && world.func_175625_s(inside) instanceof TilePortal
                    && ((TilePortal) world.func_175625_s(inside)).getMaster() == from
                    && DislocatorLinkHandler.getTargetTile(world, link) == to;
        }

        private static EntityPig spawn(WorldServer world, BlockPos at) {
            EntityPig pig = new EntityPig(world);
            pig.func_94061_f(true);
            pig.func_70012_b(at.func_177958_n() + 0.5, at.func_177956_o() + 0.05, at.func_177952_p() + 1.1, 0, 0);
            require(world.func_72838_d(pig), "portal passenger could not spawn");
            // Moving across the portal invokes its real entity-collision handler and queues the transfer.
            pig.func_70091_d(MoverType.SELF, 0, 0, -0.6);
            return pig;
        }

        private static boolean arrived(Entity entity, TeleportLocation expected, BlockPos gate) {
            return Math.abs(entity.field_70165_t - expected.getXCoord()) < 1.5
                    && Math.abs(entity.field_70161_v - expected.getZCoord()) < 1.5
                    && Math.abs(entity.field_70163_u - expected.getYCoord()) < 2.0
                    && Math.abs(entity.field_70165_t - gate.func_177958_n()) < 5;
        }
    }

    private static final class Reactor extends MachineTrial {
        private TileReactorCore core;
        private TileReactorEnergyInjector input;
        private IEnergyStorage receiver;
        private long inputRF;
        private int delivered;
        private double fuel;
        private double generation;
        private double converted;
        private double activatedAt;
        private boolean shutdownRequested;
        private int runningTicks;
        private int shutdownTick;
        private double shutdownTemperature;
        private double minimumShutdownShield = Double.MAX_VALUE;

        Reactor(BlockPos base) {
            super("draconicevolution/chaos-reactor", base);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            try {
                if (tick == 0) {
                    build(world, player);
                    return null;
                }
                if (tick >= 12_000) {
                    String failure = "FAIL reactor timed out state=" + core.reactorState.value + " fuel=" + core.reactableFuel.value
                            + " temperature=" + core.temperature.value + " inputRF=" + inputRF + " deliveredRF=" + delivered
                            + " saturation=" + core.saturation.value + "/" + core.maxSaturation.value
                            + " runningTicks=" + runningTicks + " shutdownTicks=" + (tick - shutdownTick)
                            + " shutdownTemperature=" + shutdownTemperature + " minimumShutdownShield=" + minimumShutdownShield;
                    retireTestCore(world);
                    return failure;
                }
                ReactorState state = core.reactorState.value;
                if (state == ReactorState.WARMING_UP) {
                    int amount = 100_000_000;
                    if (core.shieldCharge.value >= core.maxShieldCharge.value / 2
                            && core.saturation.value >= core.maxSaturation.value / 2) {
                        // Warm just past the minimum activation temperature so shutdown can start promptly.
                        double rfPerDegree = 1000 + core.reactableFuel.value * 10;
                        amount = (int) Math.max(1, Math.ceil((2000.001 - core.temperature.value) * rfPerDegree));
                    }
                    inputRF += input.receiveEnergy(EnumFacing.UP, amount, false);
                    if (core.canActivate()) {
                        activatedAt = core.temperature.value;
                        core.activateReactor();
                        FlowQa.log("MACHINE_PHASE draconic-structures/" + id + " activated tick=" + tick
                                + " temperature=" + activatedAt + " fuel=" + core.reactableFuel.value);
                    }
                } else if (state == ReactorState.RUNNING || state == ReactorState.STOPPING) {
                    inputRF += input.receiveEnergy(EnumFacing.UP, Math.max(1, core.fieldDrain.value * 2), false);
                    delivered = receiver.getEnergyStored();
                    generation = Math.max(generation, core.generationRate.value);
                    converted = Math.max(converted, core.convertedFuel.value);
                    if (state == ReactorState.RUNNING) {
                        require(core.generationRate.value > 0 && core.shieldCharge.value > 0,
                                "reactor did not sustain generation and containment");
                        runningTicks++;
                    }
                    if (state == ReactorState.RUNNING && runningTicks >= 40 && delivered > 0 && generation > 0
                            && converted > 0 && core.reactableFuel.value < fuel) {
                        core.shutdownReactor();
                        require(core.reactorState.value == ReactorState.STOPPING, "reactor did not accept shutdown");
                        shutdownRequested = true;
                        shutdownTick = tick;
                        shutdownTemperature = core.temperature.value;
                        FlowQa.log("MACHINE_PHASE draconic-structures/" + id + " shutdown requested tick=" + tick
                                + " runningTicks=" + runningTicks + " fuelConsumed=" + (fuel - core.reactableFuel.value)
                                + " receiverRF=" + delivered + " generatedRFPerTick=" + generation
                                + " temperature=" + shutdownTemperature);
                    }
                } else if (shutdownRequested && (state == ReactorState.COOLING || state == ReactorState.COLD)) {
                    // Observe native cooling without changing the temperature or reactor state.
                } else {
                    throw new IllegalStateException("unexpected reactor state " + state + " " + core.structureError.value);
                }
                if (shutdownRequested) {
                    if (core.reactorState.value.isShieldActive()) {
                        require(core.shieldCharge.value > 0, "reactor lost containment after accepting shutdown");
                        minimumShutdownShield = Math.min(minimumShutdownShield, core.shieldCharge.value);
                    }
                    if (core.reactorState.value == ReactorState.COLD) {
                        require(world.func_175625_s(base) == core && core.validateStructure()
                                && core.temperature.value <= 100, "cooled reactor lost its native structure");
                        ReactorState observed = core.reactorState.value;
                        String result = "PASS fueled=" + fuel + " fuelConsumed=" + (fuel - core.reactableFuel.value)
                                + " warmupC=" + activatedAt + " inputRF=" + inputRF + " receiverRF=" + delivered
                                + " generatedRFPerTick=" + generation + " convertedFuel=" + converted
                                + " runningTicks=" + runningTicks + " shutdownState=" + observed
                                + " shutdownNormalTicks=" + (tick - shutdownTick) + " minimumShutdownShield=" + minimumShutdownShield
                                + " cooldown_complete=true finalTemperature=" + core.temperature.value
                                + " native_core_retained=true";
                        retireTestCore(world);
                        return result;
                    }
                }
                return null;
            } catch (RuntimeException | LinkageError error) {
                retireTestCore(world);
                throw error;
            }
        }

        private void build(WorldServer world, EntityPlayerMP player) {
            world.func_175656_a(base, DEFeatures.reactorCore.func_176223_P());
            core = (TileReactorCore) world.func_175625_s(base);
            for (EnumFacing side : SIDES) placeComponent(world, side, 0);
            input = (TileReactorEnergyInjector) placeComponent(world, EnumFacing.UP, 1);
            core.attemptInitialization();
            require(core.validateStructure() && core.reactorState.value == ReactorState.COLD,
                    "reactor builder rejected structure " + core.structureError.value);
            require(core.getComponent(EnumFacing.UP) == input && input.canConnectEnergy(EnumFacing.UP), "reactor injector is disconnected");

            BlockPos sink = base.func_177967_a(EnumFacing.EAST, 5);
            Block block = PackFactory.block("thermalexpansion:machine");
            int meta = BlockMachine.Type.FURNACE.getMetadata();
            IBlockState sinkState = block.func_176203_a(meta);
            world.func_175656_a(sink, sinkState);
            block.func_180633_a(world, sink, sinkState, player, new ItemStack(block, 1, meta));
            receiver = world.func_175625_s(sink).getCapability(CapabilityEnergy.ENERGY, EnumFacing.WEST);
            require(receiver != null && receiver.canReceive() && receiver.getEnergyStored() == 0, "empty recipient cannot receive RF");

            FakePlayer operator = FakePlayerFactory.get(world, TEST_PLAYER);
            ContainerReactor menu = new ContainerReactor(operator, core);
            require(menu.fuelSlots, "reactor fuel slots unavailable");
            ItemStack ingot = new ItemStack(DEFeatures.draconicIngot);
            operator.field_71071_by.func_70437_b(ingot);
            menu.func_184996_a(menu.field_75151_b.size() - 6, 0, ClickType.PICKUP, operator);
            fuel = core.reactableFuel.value;
            require(ingot.func_190926_b() && fuel == 144 && core.canCharge(), "reactor did not consume awakened draconium ingot");
            core.chargeReactor();
            require(core.reactorState.value == ReactorState.WARMING_UP, "reactor failed to start charging");
        }

        private TileReactorComponent placeComponent(WorldServer world, EnumFacing side, int meta) {
            BlockPos at = base.func_177967_a(side, 4);
            world.func_175656_a(at, DEFeatures.reactorComponent.func_176203_a(meta));
            TileReactorComponent component = (TileReactorComponent) world.func_175625_s(at);
            component.facing.value = side.func_176734_d();
            return component;
        }

        private void retireTestCore(WorldServer world) {
            if (core != null && core.reactorState.value.isShieldActive()) {
                // Stop a defective fixture ticking before another scenario proceeds in this disposable world.
                world.func_175713_t(base);
                world.func_175698_g(base);
            }
        }
    }
}
