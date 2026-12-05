package qa.flow;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import hellfirepvp.astralsorcery.common.block.network.BlockAltar;
import hellfirepvp.astralsorcery.common.constellation.IConstellation;
import hellfirepvp.astralsorcery.common.constellation.IWeakConstellation;
import hellfirepvp.astralsorcery.common.crafting.IGatedRecipe;
import hellfirepvp.astralsorcery.common.crafting.ISpecialCraftingEffects;
import hellfirepvp.astralsorcery.common.crafting.ItemHandle;
import hellfirepvp.astralsorcery.common.crafting.altar.AbstractAltarRecipe;
import hellfirepvp.astralsorcery.common.crafting.altar.ActiveCraftingTask;
import hellfirepvp.astralsorcery.common.crafting.altar.AltarRecipeRegistry;
import hellfirepvp.astralsorcery.common.crafting.altar.recipes.AttunementRecipe;
import hellfirepvp.astralsorcery.common.crafting.altar.recipes.AttunementRecipe.AttunementAltarSlot;
import hellfirepvp.astralsorcery.common.crafting.altar.recipes.ConstellationRecipe;
import hellfirepvp.astralsorcery.common.crafting.altar.recipes.ConstellationRecipe.ConstellationAtlarSlot;
import hellfirepvp.astralsorcery.common.crafting.altar.recipes.TraitRecipe;
import hellfirepvp.astralsorcery.common.crafting.altar.recipes.TraitRecipe.TraitRecipeSlot;
import hellfirepvp.astralsorcery.common.crafting.helper.ShapedRecipeSlot;
import hellfirepvp.astralsorcery.common.data.research.PlayerProgress;
import hellfirepvp.astralsorcery.common.data.research.ProgressionTier;
import hellfirepvp.astralsorcery.common.data.research.ResearchManager;
import hellfirepvp.astralsorcery.common.data.research.ResearchProgression;
import hellfirepvp.astralsorcery.common.item.block.ItemBlockAltar;
import hellfirepvp.astralsorcery.common.item.crystal.base.ItemTunedCrystalBase;
import hellfirepvp.astralsorcery.common.lib.BlocksAS;
import hellfirepvp.astralsorcery.common.lib.ItemsAS;
import hellfirepvp.astralsorcery.common.tile.TileAltar;
import hellfirepvp.astralsorcery.common.tile.TileAltar.AltarLevel;
import hellfirepvp.astralsorcery.common.tile.TileAttunementRelay;
import hellfirepvp.astralsorcery.common.util.nbt.NBTHelper;
import net.minecraft.block.Block;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import thaumcraft.api.ThaumcraftApi;
import thaumcraft.api.aspects.Aspect;
import thaumcraft.api.aspects.AspectList;
import thaumcraft.api.blocks.BlocksTC;
import thaumcraft.api.crafting.IThaumcraftRecipe;
import thaumcraft.api.crafting.InfusionRecipe;
import thaumcraft.common.lib.crafting.ThaumcraftCraftingManager;
import thaumcraft.api.capabilities.IPlayerKnowledge;
import thaumcraft.api.capabilities.ThaumcraftCapabilities;
import thaumcraft.api.research.ResearchCategories;
import thaumcraft.api.research.ResearchEntry;
import thaumcraft.common.tiles.crafting.TileInfusionMatrix;
import thaumcraft.common.tiles.crafting.TilePedestal;
import thaumcraft.common.tiles.essentia.TileJarFillable;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.fml.relauncher.Side;
import vazkii.botania.api.BotaniaAPI;
import vazkii.botania.api.recipe.RecipeRuneAltar;
import vazkii.botania.common.block.ModBlocks;
import vazkii.botania.common.block.tile.TileRuneAltar;

final class AdditionalAltars {
    private static final List<MachineTrial> active = new ArrayList<>();
    private static long previousTime;
    private static String previousDaylightCycle;
    private static boolean environmentSaved;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String,String> record) {
        boolean keepEnvironment = false;
        try {
            if (tick == 0) {
                previousTime = world.func_72820_D();
                previousDaylightCycle = world.func_82736_K().func_82767_a("doDaylightCycle");
                environmentSaved = true;
                active.clear();
                world.func_82736_K().func_82764_b("doDaylightCycle", "false");
                world.func_72877_b(18000);
                world.func_72966_v();
                add(active, origin);
                active.removeIf(trial -> !MachineSuite.selected("altars/" + trial.id));
            }
            boolean complete = MachineTrial.update(active, world, player, tick, 2400, record);
            keepEnvironment = !complete;
            return complete;
        } finally {
            if (!keepEnvironment && environmentSaved) {
                world.func_72877_b(previousTime);
                world.func_82736_K().func_82764_b("doDaylightCycle", previousDaylightCycle);
                world.func_72966_v();
                environmentSaved = false;
            }
        }
    }

    static void add(List<MachineTrial> tests, BlockPos origin) {
        tests.add(new RuneAltar(origin.func_177982_a(-27,16,-22)));
        tests.add(new InfusionAltar(origin.func_177982_a(0,16,27)));
        AltarLevel[] levels = {AltarLevel.DISCOVERY, AltarLevel.ATTUNEMENT,
                AltarLevel.CONSTELLATION_CRAFT, AltarLevel.TRAIT_CRAFT};
        for (int i = 0; i < levels.length; i++) {
            int x = i % 2 == 0 ? -16 : 16;
            int z = i < 2 ? -14 : 12;
            tests.add(new AstralAltar(origin.func_177982_a(x, 16, z), levels[i]));
        }
    }

    private static final class AstralAltar extends MachineTrial {
        private final AltarLevel level;
        private TileAltar altar;
        private AbstractAltarRecipe recipe;
        private ItemStack output;
        private List<ItemStack> outerInputs;
        private final List<TileAttunementRelay> suppliedRelays = new ArrayList<>();
        private int previousStarlight;
        private String recipeDiagnostics = "not inspected";

        AstralAltar(BlockPos pos, AltarLevel level) {
            super("astralsorcery:altar_" + level.name().toLowerCase(Locale.ROOT), pos);
            this.level = level;
        }

        private static ItemStack ingredient(ItemHandle handle) {
            if (handle == null || handle.getFluidTypeAndAmount() != null) return ItemStack.field_190927_a;
            for (ItemStack option : handle.getApplicableItems()) {
                if (option.func_190926_b() || option.func_77973_b().hasContainerItem(option)) continue;
                ItemStack copy = option.func_77946_l();
                copy.func_190920_e(1);
                if (copy.func_77960_j() == OreDictionary.WILDCARD_VALUE) copy.func_77964_b(0);
                if (!handle.matchCrafting(copy)) continue;
                return copy;
            }
            return ItemStack.field_190927_a;
        }

        private static boolean putInput(ItemStack[] grid, int slot, ItemHandle handle) {
            if (handle == null || handle == ItemHandle.EMPTY) return true;
            if (handle.handleType == ItemHandle.Type.STACK
                    && handle.getApplicableItems().stream().allMatch(ItemStack::func_190926_b)) return true;
            ItemStack stack = ingredient(handle);
            if (stack.func_190926_b()) return false;
            grid[slot] = stack;
            return true;
        }

        private static boolean resolveGrid(AbstractAltarRecipe candidate, ItemStack[] grid) {
            for (ShapedRecipeSlot slot : ShapedRecipeSlot.values()) {
                if (!putInput(grid, slot.getSlotID(), candidate.getNativeRecipe().getExpectedStackHandle(slot))) return false;
            }
            if (candidate instanceof AttunementRecipe) {
                AttunementRecipe attunement = (AttunementRecipe) candidate;
                for (AttunementAltarSlot slot : AttunementAltarSlot.values())
                    if (!putInput(grid, slot.getSlotId(), attunement.getAttItemHandle(slot))) return false;
            }
            if (candidate instanceof ConstellationRecipe) {
                ConstellationRecipe constellation = (ConstellationRecipe) candidate;
                for (ConstellationAtlarSlot slot : ConstellationAtlarSlot.values())
                    if (!putInput(grid, slot.getSlotId(), constellation.getCstItemHandle(slot))) return false;
            }
            if (candidate instanceof TraitRecipe) {
                TraitRecipe trait = (TraitRecipe) candidate;
                for (TraitRecipeSlot slot : TraitRecipeSlot.values())
                    if (!putInput(grid, slot.getSlotId(), trait.getInnerTraitItemHandle(slot))) return false;
            }
            return true;
        }

        private static boolean learnProgression(EntityPlayerMP player, ResearchProgression required) {
            PlayerProgress progress = ResearchManager.getProgress(player, Side.SERVER);
            if (!progress.isValid() || required == null) return false;
            if (progress.getResearchProgression().contains(required)) return true;
            for (ResearchProgression prerequisite : required.getPreConditions())
                if (!learnProgression(player, prerequisite)) return false;
            progress = ResearchManager.getProgress(player, Side.SERVER);
            if (!progress.isValid()) return false;
            ProgressionTier target = required.getRequiredProgress();
            while (!progress.getTierReached().isThisLaterOrEqual(target)) {
                ProgressionTier current = progress.getTierReached();
                if (!current.hasNextTier()) return false;
                ProgressionTier next = current.next();
                ResearchManager.giveProgressionIgnoreFail(player, next);
                progress = ResearchManager.getProgress(player, Side.SERVER);
                if (!progress.isValid() || progress.getTierReached() != next) return false;
            }
            ResearchManager.giveResearchIgnoreFail(player, required);
            return ResearchManager.getProgress(player, Side.SERVER).getResearchProgression().contains(required);
        }

        private boolean chooseRecipe(EntityPlayerMP player) {
            List<AbstractAltarRecipe> choices = new ArrayList<>(AltarRecipeRegistry.getRecipesForLevel(level));
            choices.sort(Comparator.comparingInt(AbstractAltarRecipe::craftingTickTime)
                    .thenComparingInt(AbstractAltarRecipe::getPassiveStarlightRequired));
            IItemHandlerModifiable slots = altar.getInventoryHandler();
            int resolved = 0, matched = 0, progressionRejected = 0;
            for (AbstractAltarRecipe candidate : choices) {
                ItemStack target = candidate.getOutputForMatching();
                int starlight = candidate.getPassiveStarlightRequired();
                if (candidate.getNeededLevel() != level || starlight <= 0 || starlight > altar.getMaxStarlightStorage()
                        || target.func_190926_b() || target.func_77973_b() instanceof ItemBlockAltar
                        || candidate instanceof ISpecialCraftingEffects
                        || AltarRecipeRegistry.shouldHaveSpecialEffects(candidate) != null) continue;
                ItemStack[] grid = new ItemStack[slots.getSlots()];
                if (!resolveGrid(candidate, grid)) continue;
                resolved++;
                List<ItemStack> outer = new ArrayList<>();
                ItemStack focus = ItemStack.field_190927_a;
                if (candidate instanceof TraitRecipe) {
                    TraitRecipe trait = (TraitRecipe) candidate;
                    for (ItemHandle handle : trait.getTraitItemHandles()) outer.add(ingredient(handle));
                    if (outer.size() > 24 || outer.stream().anyMatch(ItemStack::func_190926_b)) continue;
                    IConstellation constellation = trait.getRequiredConstellation();
                    if (constellation != null) {
                        if (!(constellation instanceof IWeakConstellation)) continue;
                        focus = new ItemStack(ItemsAS.tunedRockCrystal);
                        ItemTunedCrystalBase.applyMainConstellation(focus, (IWeakConstellation) constellation);
                    }
                }
                for (int i = 0; i < grid.length; i++)
                    slots.setStackInSlot(i, grid[i] == null ? ItemStack.field_190927_a : grid[i]);
                altar.setFocusStack(focus);
                if (AltarRecipeRegistry.findMatchingRecipe(altar, false) != candidate) continue;
                matched++;
                if (candidate instanceof IGatedRecipe.Progression) {
                    IGatedRecipe.Progression gated = (IGatedRecipe.Progression) candidate;
                    if (!gated.hasProgressionServer(player) && !learnProgression(player, gated.getRequiredProgression())) {
                        progressionRejected++;
                        continue;
                    }
                }
                if (candidate instanceof IGatedRecipe && !((IGatedRecipe) candidate).hasProgressionServer(player)) {
                    progressionRejected++;
                    continue;
                }
                output = candidate.getOutput(altar.copyGetCurrentCraftingGrid(), altar);
                if (output.func_190926_b() || output.func_77973_b() instanceof ItemBlockAltar) continue;
                recipe = candidate;
                outerInputs = outer;
                return true;
            }
            recipeDiagnostics = "registered=" + choices.size() + " resolved=" + resolved
                    + " matched=" + matched + " progressionRejected=" + progressionRejected;
            return false;
        }

        private void placeRelays(WorldServer world) {
            int placed = 0;
            for (int dx = -3; dx <= 3 && placed < outerInputs.size(); dx++) {
                for (int dz = -3; dz <= 3 && placed < outerInputs.size(); dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != 3) continue;
                    BlockPos at = base.func_177982_a(dx, 0, dz);
                    if (!world.func_175623_d(at)) continue;
                    if (world.func_180501_a(at, BlocksAS.attunementRelay.func_176223_P(), 3)) placed++;
                }
            }
            if (placed != outerInputs.size()) throw new IllegalStateException("insufficient positions for trait recipe relays");
        }

        private void feedRelays(WorldServer world, ActiveCraftingTask task) {
            if (suppliedRelays.size() == outerInputs.size()) return;
            // Read the relay positions selected by the active recipe. The recipe owns the assignment order.
            NBTTagList requests = task.getCraftingData().func_150295_c("offsetFocusList", 10);
            for (int i = suppliedRelays.size(); i < requests.func_74745_c(); i++) {
                NBTTagCompound request = requests.func_150305_b(i);
                BlockPos pos = base.func_177971_a(NBTHelper.readBlockPosFromNBT(request));
                TileAttunementRelay relay = (TileAttunementRelay) world.func_175625_s(pos);
                relay.getInventoryHandler().setStackInSlot(0, outerInputs.get(request.func_74762_e("focusIndex")).func_77946_l());
                suppliedRelays.add(relay);
            }
        }

        private void supplyStarlight() {
            int missing = altar.getMaxStarlightStorage() - altar.getStarlightStored();
            if (missing > 0) altar.receiveStarlight(null, (missing + 1) / 200.0);
            previousStarlight = altar.getStarlightStored();
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (level.getPattern() != null) level.getPattern().placeInWorld(world, base);
                world.func_180501_a(base, BlocksAS.blockAltar.func_176223_P()
                        .func_177226_a(BlockAltar.ALTAR_TYPE, level.getCorrespondingAltarType()), 3);
                altar = (TileAltar) world.func_175625_s(base);
                if (altar == null || altar.getAltarLevel() != level) return "FAIL wrong altar tile level " + level;
            }
            if (recipe == null) {
                if (!altar.getMultiblockState() || !altar.doesSeeSky()) return null;
                supplyStarlight();
                if (!chooseRecipe(player)) return "UNTESTED no registered item-only recipe accepted at " + level
                        + " " + recipeDiagnostics;
                placeRelays(world);
                altar.onInteract(world, base, player, EnumFacing.UP, false);
                if (altar.getActiveCraftingTask() == null) return "FAIL altar did not start " + recipe.getNativeRecipe().getRegistryName();
                return null;
            }
            ActiveCraftingTask task = altar.getActiveCraftingTask();
            if (task != null) {
                feedRelays(world, task);
                supplyStarlight();
                return null;
            }
            for (EntityItem entity : world.func_72872_a(EntityItem.class, new AxisAlignedBB(base).func_186662_g(3))) {
                if (!MagicAll.same(entity.func_92059_d(), output)) continue;
                IItemHandlerModifiable slots = altar.getInventoryHandler();
                for (int i = 0; i < slots.getSlots(); i++)
                    if (!slots.getStackInSlot(i).func_190926_b()) return "FAIL altar left an input in slot " + i;
                if (suppliedRelays.size() != outerInputs.size() || suppliedRelays.stream()
                        .anyMatch(relay -> !relay.getInventoryHandler().getStackInSlot(0).func_190926_b())) {
                    return "FAIL altar did not consume all relay inputs";
                }
                int used = previousStarlight - altar.getStarlightStored();
                if (used <= 0) return "FAIL altar produced an item without using starlight";
                return "PASS " + level + " " + recipe.getNativeRecipe().getRegistryName() + " -> " + output
                        + " starlight=" + used + " relayInputs=" + outerInputs.size();
            }
            return null;
        }

        String timeout() {
            return "FAIL no altar product for " + level + " recipe="
                    + (recipe == null ? "none, formed=" + (altar != null && altar.getMultiblockState())
                    : recipe.getNativeRecipe().getRegistryName());
        }
    }

    private static final class RuneAltar extends MachineTrial {
        RecipeRuneAltar recipe;
        List<ItemStack> inputs;
        EntityItem catalyst;
        int suppliedMana;
        boolean started;

        RuneAltar(BlockPos pos) { super("botania:runic_altar", pos); }

        private static List<ItemStack> inputs(RecipeRuneAltar recipe) {
            List<ItemStack> resolved = new ArrayList<>();
            for (Object input : recipe.getInputs()) {
                ItemStack stack = ItemStack.field_190927_a;
                if (input instanceof ItemStack) stack = (ItemStack)input;
                if (input instanceof String) {
                    for (ItemStack option : OreDictionary.getOres((String)input)) {
                        if (!option.func_190926_b() && option.func_77960_j()!=OreDictionary.WILDCARD_VALUE) {
                            stack=option;
                            break;
                        }
                    }
                }
                if (stack.func_190926_b() || stack.func_77960_j()==OreDictionary.WILDCARD_VALUE) return null;
                ItemStack copy=stack.func_77946_l();
                copy.func_190920_e(1);
                resolved.add(copy);
            }
            return resolved;
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                world.func_175656_a(base.func_177977_b(), Blocks.field_150348_b.func_176223_P());
                world.func_175656_a(base, ModBlocks.runeAltar.func_176223_P());
                TileRuneAltar altar=(TileRuneAltar)world.func_175625_s(base);
                IItemHandlerModifiable slots=altar.getItemHandler();
                List<RecipeRuneAltar> recipes=new ArrayList<>(BotaniaAPI.runeAltarRecipes);
                recipes.sort(Comparator.comparingInt(RecipeRuneAltar::getManaUsage));
                for (RecipeRuneAltar candidate : recipes) {
                    if (candidate.getManaUsage()<=0 || candidate.getOutput().func_190926_b()) continue;
                    List<ItemStack> items=inputs(candidate);
                    if (items==null || items.isEmpty() || items.size()>slots.getSlots()) continue;
                    for (int i=0; i<slots.getSlots(); i++)
                        slots.setStackInSlot(i,i<items.size() ? items.get(i) : ItemStack.field_190927_a);
                    if (!candidate.matches(slots)) continue;
                    altar.updateRecipe();
                    if (altar.getTargetMana()!=candidate.getManaUsage()) continue;
                    recipe=candidate;
                    inputs=items;
                    break;
                }
                if (recipe==null) return "UNTESTED no item-resolvable registered rune recipe";
            }
            TileRuneAltar altar=(TileRuneAltar)world.func_175625_s(base);
            if (tick==20) {
                if (!altar.hasValidRecipe()) return "FAIL rune altar did not match "+inputs;
                altar.recieveMana(altar.getTargetMana());
                suppliedMana=altar.getCurrentMana();
                catalyst=MagicAll.drop(world,base,0.875,new ItemStack(ModBlocks.livingrock));
                altar.onWanded(player,ItemStack.field_190927_a);
                started=true;
            }
            if (started && catalyst.field_70128_L && altar.isEmpty() && altar.getCurrentMana()==0) {
                for (EntityItem item : world.func_72872_a(EntityItem.class,new AxisAlignedBB(base).func_186662_g(4))) {
                    if (MagicAll.same(item.func_92059_d(),recipe.getOutput()))
                        return "PASS mana="+suppliedMana+" inputs="+inputs+" and livingrock -> "+item.func_92059_d();
                }
            }
            return null;
        }
    }

    private static void place(WorldServer world, BlockPos pos, Block block) {
        world.func_175656_a(pos,block.func_176223_P());
    }

    private static ItemStack representative(Ingredient ingredient) {
        if (ingredient == null) return ItemStack.field_190927_a;
        for (ItemStack stack : ingredient.func_193365_a()) {
            if (stack.func_190926_b() || stack.func_77960_j()==OreDictionary.WILDCARD_VALUE) continue;
            ItemStack copy=stack.func_77946_l();
            copy.func_190920_e(1);
            return copy;
        }
        return ItemStack.field_190927_a;
    }

    private static final class InfusionAltar extends MachineTrial {
        private static final int[][] SIDES = {{3,0},{-3,0},{0,3},{0,-3},{3,3},{-3,-3},{3,-3},{-3,3}};
        private final List<BlockPos> pedestals = new ArrayList<>();
        private final List<TileJarFillable> jars = new ArrayList<>();
        private final List<Integer> initialEssentia = new ArrayList<>();
        private InfusionRecipe recipe;
        private ResourceLocation recipeId;
        private ItemStack centerInput;
        private ItemStack output;
        private final ArrayList<ItemStack> inputs = new ArrayList<>();
        private TilePedestal center;
        private boolean started;

        InfusionAltar(BlockPos pos) { super("thaumcraft:infusion_altar", pos); }

        private boolean chooseRecipe(EntityPlayerMP player) {
            List<Map.Entry<ResourceLocation,IThaumcraftRecipe>> recipes=
                    new ArrayList<>(ThaumcraftApi.getCraftingRecipes().entrySet());
            recipes.sort(Comparator.<Map.Entry<ResourceLocation,IThaumcraftRecipe>>comparingInt(entry -> {
                if (!(entry.getValue() instanceof InfusionRecipe)) return Integer.MAX_VALUE;
                AspectList aspects = ((InfusionRecipe) entry.getValue()).getAspects();
                return aspects == null ? Integer.MAX_VALUE : aspects.visSize();
            })
                    .thenComparing(entry -> entry.getKey().toString()));
            for (Map.Entry<ResourceLocation,IThaumcraftRecipe> entry : recipes) {
                if (entry.getValue().getClass()!=InfusionRecipe.class) continue;
                InfusionRecipe candidate=(InfusionRecipe)entry.getValue();
                AspectList aspects=candidate.getAspects();
                if (!(candidate.getRecipeOutput() instanceof ItemStack) || candidate.instability>3
                        || candidate.getComponents().isEmpty() || candidate.getComponents().size()>SIDES.length
                        || aspects==null || aspects.size()==0 || aspects.size()>SIDES.length) continue;
                boolean enough=true;
                for (Aspect aspect : aspects.getAspects()) enough &= aspects.getAmount(aspect)<=TileJarFillable.CAPACITY/2;
                if (!enough) continue;
                ItemStack central=representative(candidate.getRecipeInput());
                ItemStack result=(ItemStack)candidate.getRecipeOutput();
                if (central.func_190926_b() || result.func_190926_b() || MagicAll.same(central,result)) continue;
                inputs.clear();
                for (Ingredient component : candidate.getComponents()) inputs.add(representative(component));
                if (inputs.stream().anyMatch(ItemStack::func_190926_b)) continue;
                IPlayerKnowledge knowledge = ThaumcraftCapabilities.getKnowledge(player);
                String researchKey = candidate.getResearch();
                for (String prerequisite : (researchKey == null ? "" : researchKey).split("[,&]")) {
                    String key = prerequisite.split("@", 2)[0].trim();
                    if (key.isEmpty()) continue;
                    ResearchEntry research = ResearchCategories.getResearch(key);
                    if (research == null) continue;
                    // Give the QA player the recipe prerequisite without advancing the research tree.
                    knowledge.addResearch(key);
                    if (research.getStages() != null) knowledge.setResearchStage(key, research.getStages().length + 1);
                }
                if (ThaumcraftCraftingManager.findMatchingInfusionRecipe(inputs,central,player)!=candidate) continue;
                recipe=candidate;
                recipeId=entry.getKey();
                centerInput=central;
                output=result;
                return true;
            }
            return false;
        }

        private void build(WorldServer world) {
            place(world,base.func_177979_c(3),BlocksTC.stoneArcane);
            place(world,base.func_177979_c(2),BlocksTC.pedestalArcane);
            center=(TilePedestal)world.func_175625_s(base.func_177979_c(2));
            center.func_70299_a(0,centerInput.func_77946_l());
            for (int dx : new int[]{-1,1}) for (int dz : new int[]{-1,1}) {
                place(world,base.func_177982_a(dx,-3,dz),BlocksTC.stoneArcane);
                place(world,base.func_177982_a(dx,-2,dz),BlocksTC.pillarArcane);
                place(world,base.func_177982_a(dx,-1,dz),BlocksTC.stoneArcane);
            }
            for (int i=0;i<SIDES.length;i++) {
                BlockPos at=base.func_177982_a(SIDES[i][0],-2,SIDES[i][1]);
                place(world,at.func_177977_b(),BlocksTC.stoneArcane);
                place(world,at,BlocksTC.pedestalArcane);
                if (i < inputs.size()) ((TilePedestal)world.func_175625_s(at)).func_70299_a(0,inputs.get(i).func_77946_l());
                pedestals.add(at);
            }
            for (int x : new int[]{-5,-4,4,5}) for (int z : new int[]{-5,-4,4,5}) {
                BlockPos at = base.func_177982_a(x,-2,z);
                place(world,at.func_177977_b(),BlocksTC.stoneArcane);
                place(world,at,BlocksTC.candles.get(net.minecraft.item.EnumDyeColor.WHITE));
            }
            int index=0;
            for (Aspect aspect : recipe.getAspects().getAspects()) {
                int[] offset=SIDES[index++];
                BlockPos at=base.func_177982_a(offset[0],-1,offset[1]);
                int supply=Math.max(8,2*recipe.getAspects().getAmount(aspect));
                place(world,at,BlocksTC.jarNormal);
                TileJarFillable jar=(TileJarFillable)world.func_175625_s(at);
                jar.addToContainer(aspect,supply);
                jars.add(jar);
                initialEssentia.add(jar.amount);
            }
            place(world,base,BlocksTC.infusionMatrix);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick==0) {
                if (!chooseRecipe(player)) return "UNTESTED no registered standard infusion with resolvable inputs";
                build(world);
            }
            TileInfusionMatrix matrix=(TileInfusionMatrix)world.func_175625_s(base);
            if (tick==20) {
                if (!matrix.validLocation()) return "FAIL infusion pillars or central pedestal did not form";
                ItemStack caster = new ItemStack(thaumcraft.api.items.ItemsTC.casterBasic);
                matrix.onCasterRightClick(world,caster,player,base,EnumFacing.UP,EnumHand.MAIN_HAND);
                if (!matrix.active || matrix.crafting) return "FAIL native caster interaction did not activate the idle infusion matrix";
                matrix.onCasterRightClick(world,caster,player,base,EnumFacing.UP,EnumHand.MAIN_HAND);
                started=matrix.active && matrix.crafting;
                if (!started) return "FAIL infusion did not accept registered recipe "+recipeId;
            }
            if (!started || matrix.crafting || !MagicAll.same(center.func_70301_a(0),output)) return null;
            int essentia=0;
            for (int i=0;i<jars.size();i++) essentia+=initialEssentia.get(i)-jars.get(i).amount;
            for (BlockPos pos : pedestals)
                if (!((TilePedestal)world.func_175625_s(pos)).func_70301_a(0).func_190926_b())
                    return "FAIL infusion completed with an unconsumed pedestal at "+pos;
            if (essentia<=0) return "FAIL infusion completed without draining a source jar";
            return "PASS "+recipeId+" setupResearch="+recipe.getResearch()+" components="+inputs.size()+" essentia="+essentia+" -> "+center.func_70301_a(0);
        }

        String timeout() {
            return "FAIL infusion timed out recipe="+recipeId+" started="+started
                    +" center="+(center==null ? "missing" : center.func_70301_a(0))
                    +" sourceEssentia="+jars.stream().mapToInt(jar -> jar.amount).sum();
        }
    }
}
