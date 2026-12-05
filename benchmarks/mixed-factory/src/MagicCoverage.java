package qa.flow;

import com.github.tartaricacid.touhoulittlemaid.block.muiltblock.MuiltBlockAltar;
import com.github.tartaricacid.touhoulittlemaid.capability.PowerHandler;
import com.github.tartaricacid.touhoulittlemaid.capability.PowerSerializer;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipesManager;
import com.github.tartaricacid.touhoulittlemaid.crafting.ReviveMaidAltarRecipe;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.init.MaidBlocks;
import com.github.tartaricacid.touhoulittlemaid.tileentity.TileEntityAltar;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.structure.template.PlacementSettings;
import net.minecraft.world.gen.structure.template.Template;
import net.minecraftforge.oredict.OreDictionary;
import thaumcraft.api.ThaumcraftApi;
import thaumcraft.api.aspects.Aspect;
import thaumcraft.api.aspects.AspectList;
import thaumcraft.api.blocks.BlocksTC;
import thaumcraft.api.capabilities.IPlayerKnowledge;
import thaumcraft.api.capabilities.ThaumcraftCapabilities;
import thaumcraft.api.crafting.CrucibleRecipe;
import thaumcraft.api.crafting.IThaumcraftRecipe;
import thaumcraft.api.research.ResearchCategories;
import thaumcraft.api.research.ResearchEntry;
import thaumcraft.common.lib.crafting.ThaumcraftCraftingManager;
import thaumcraft.common.tiles.crafting.TileThaumatorium;
import thaumcraft.common.tiles.essentia.TileAlembic;
import thaumcraft.common.tiles.essentia.TileJarFillable;
import thaumcraft.common.tiles.essentia.TileSmelter;
import thaumcraft.common.tiles.essentia.TileTube;

final class MagicCoverage {
    static final String GROUP = "magic-coverage";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new Thaumatorium(origin.func_177982_a(-24, 12, -18)));
            active.add(new Distillation(origin.func_177982_a(0, 12, 0)));
            active.add(new MaidRevival(origin.func_177982_a(25, 12, 16)));
            active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
        }
        return MachineTrial.update(active, world, player, tick, 2400, record);
    }

    private static void place(WorldServer world, BlockPos at, Block block) {
        PackFactory.check(block != null, "Required magic block is not registered");
        world.func_180501_a(at, block.func_176223_P(), 3);
    }

    private static ItemStack ingredient(Ingredient ingredient) {
        if (ingredient == null) return ItemStack.field_190927_a;
        for (ItemStack option : ingredient.func_193365_a()) {
            if (option.func_190926_b() || option.func_77960_j() == OreDictionary.WILDCARD_VALUE) continue;
            ItemStack one = option.func_77946_l();
            one.func_190920_e(1);
            if (ingredient.apply(one)) return one;
        }
        return ItemStack.field_190927_a;
    }

    private static void learnResearch(EntityPlayerMP player, String requirements) {
        if (requirements == null || requirements.isEmpty()) return;
        IPlayerKnowledge knowledge = ThaumcraftCapabilities.getKnowledge(player);
        for (String prerequisite : requirements.split("[,&]")) {
            String key = prerequisite.split("@", 2)[0].trim();
            ResearchEntry research = ResearchCategories.getResearch(key);
            if (key.isEmpty() || research == null) continue;
            knowledge.addResearch(key);
            if (research.getStages() != null) knowledge.setResearchStage(key, research.getStages().length + 1);
        }
    }

    private static final class Thaumatorium extends MachineTrial {
        private static final EnumFacing[] PORTS = {EnumFacing.EAST, EnumFacing.WEST, EnumFacing.SOUTH};
        private final List<TileJarFillable> sources = new ArrayList<>();
        private final List<Integer> supplied = new ArrayList<>();
        private TileThaumatorium machine;
        private CrucibleRecipe recipe;
        private ItemStack input;
        private ItemStack output;

        Thaumatorium(BlockPos at) { super("thaumcraft:thaumatorium", at); }

        private boolean chooseRecipe(EntityPlayerMP player) {
            List<CrucibleRecipe> candidates = new ArrayList<>();
            for (IThaumcraftRecipe registered : ThaumcraftApi.getCraftingRecipes().values()) {
                if (registered instanceof CrucibleRecipe) candidates.add((CrucibleRecipe) registered);
            }
            candidates.sort(Comparator.comparingInt(candidate -> candidate.getAspects() == null
                    ? Integer.MAX_VALUE : candidate.getAspects().visSize()));
            for (CrucibleRecipe candidate : candidates) {
                AspectList required = candidate.getAspects();
                if (required == null || required.size() == 0 || required.size() > PORTS.length
                        || candidate.getRecipeOutput().func_190926_b()
                        || ThaumcraftApi.getCrucibleRecipeFromHash(candidate.hash) != candidate) continue;
                boolean supported = true;
                for (Aspect aspect : required.getAspects())
                    supported &= required.getAmount(aspect) > 0 && required.getAmount(aspect) <= TileJarFillable.CAPACITY;
                if (!supported) continue;
                ItemStack catalyst = ingredient(candidate.getCatalyst());
                if (catalyst.func_190926_b() || MagicAll.same(catalyst, candidate.getRecipeOutput())) continue;
                learnResearch(player, candidate.getResearch());
                machine.func_70299_a(0, catalyst);
                machine.updateRecipes(player);
                if (!machine.recipes.contains(candidate)) continue;
                recipe = candidate;
                input = catalyst.func_77946_l();
                output = candidate.getRecipeOutput().func_77946_l();
                // The native GUI packet configures these same public recipe-selection lists.
                machine.recipeHash.add(candidate.hash);
                machine.recipeEssentia.add(required.copy());
                machine.recipePlayer.add(player.func_70005_c_());
                machine.func_70296_d();
                return true;
            }
            return false;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                place(world, base.func_177979_c(2), Blocks.field_150353_l);
                place(world, base.func_177977_b(), BlocksTC.crucible);
                world.func_180501_a(base, BlocksTC.thaumatorium.func_176203_a(EnumFacing.NORTH.func_176745_a()), 3);
                world.func_180501_a(base.func_177984_a(),
                        BlocksTC.thaumatoriumTop.func_176203_a(EnumFacing.NORTH.func_176745_a()), 3);
                machine = (TileThaumatorium) world.func_175625_s(base);
                if (!chooseRecipe(player)) return "UNTESTED active crucible registry has no supported GUI-selectable recipe";
                int index = 0;
                for (Aspect aspect : recipe.getAspects().getAspects()) {
                    BlockPos pipe = base.func_177972_a(PORTS[index++]);
                    BlockPos jar = pipe.func_177977_b();
                    place(world, jar, BlocksTC.jarNormal);
                    place(world, pipe, BlocksTC.tube);
                    TileJarFillable source = (TileJarFillable) world.func_175625_s(jar);
                    int amount = recipe.getAspects().getAmount(aspect);
                    if (source.addToContainer(aspect, amount) != 0) return "FAIL source jar rejected required essentia";
                    sources.add(source);
                    supplied.add(amount);
                }
                return null;
            }
            for (EntityItem entity : world.func_72872_a(EntityItem.class, new AxisAlignedBB(base).func_186662_g(3))) {
                if (!MagicAll.same(entity.func_92059_d(), output)) continue;
                if (!machine.func_70301_a(0).func_190926_b() || machine.essentia.visSize() != 0) {
                    return "FAIL thaumatorium output appeared before catalyst and buffered essentia were consumed";
                }
                for (int i = 0; i < sources.size(); i++) {
                    if (sources.get(i).amount != 0) return "FAIL recipe left supplied essentia in source jar " + i;
                }
                int used = supplied.stream().mapToInt(Integer::intValue).sum();
                return "PASS registered recipe catalyst=" + input + " sourceEssentia=" + used
                        + " transferred through physical tubes and consumed -> " + entity.func_92059_d();
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL thaumatorium timed out, recipeHash=" + (recipe == null ? "none" : recipe.hash)
                    + " input=" + machine.func_70301_a(0) + " stored=" + machine.essentia
                    + " sources=" + sources.stream().mapToInt(jar -> jar.amount).sum();
        }
    }

    private static final class Distillation extends MachineTrial {
        private static final int INPUT_COUNT = 8;
        private static final int FUEL_COUNT = 4;
        private TileSmelter furnace;
        private TileAlembic alembic;
        private TileJarFillable jar;
        private TileTube firstPipe;
        private TileTube secondPipe;
        private Aspect aspect;
        private int available;
        private boolean sawAlembic;
        private boolean sawPipe;

        Distillation(BlockPos at) { super("thaumcraft:smelter_alembic_tube_jar", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                ItemStack input = ItemStack.field_190927_a;
                for (Block block : new Block[]{Blocks.field_150347_e, Blocks.field_150348_b,
                        Blocks.field_150354_m, Blocks.field_150359_w, Blocks.field_150346_d}) {
                    ItemStack candidate = new ItemStack(block);
                    AspectList tags = ThaumcraftCraftingManager.getObjectTags(candidate);
                    if (tags == null || tags.size() != 1 || tags.visSize() <= 0) continue;
                    input = candidate;
                    aspect = tags.getAspects()[0];
                    available = INPUT_COUNT * tags.getAmount(aspect);
                    break;
                }
                if (input.func_190926_b()) return "UNTESTED no single-aspect fixture input in active object-tag registry";
                place(world, base, BlocksTC.smelterBasic);
                place(world, base.func_177984_a(), BlocksTC.alembic);
                BlockPos first = base.func_177982_a(1, 1, 0), second = base.func_177982_a(2, 1, 0);
                place(world, first, BlocksTC.tube);
                place(world, second, BlocksTC.tube);
                place(world, second.func_177977_b(), BlocksTC.jarNormal);
                furnace = (TileSmelter) world.func_175625_s(base);
                alembic = (TileAlembic) world.func_175625_s(base.func_177984_a());
                firstPipe = (TileTube) world.func_175625_s(first);
                secondPipe = (TileTube) world.func_175625_s(second);
                jar = (TileJarFillable) world.func_175625_s(second.func_177977_b());
                if (!alembic.canOutputTo(EnumFacing.EAST)) return "FAIL alembic outlet faces away from the tube";
                input.func_190920_e(INPUT_COUNT);
                furnace.func_70299_a(0, input);
                furnace.func_70299_a(1, new ItemStack(Items.field_151044_h, FUEL_COUNT));
                return null;
            }
            sawAlembic |= alembic.amount > 0 && alembic.aspect == aspect;
            sawPipe |= firstPipe.getEssentiaAmount(EnumFacing.EAST) > 0
                    || secondPipe.getEssentiaAmount(EnumFacing.DOWN) > 0;
            if (!furnace.func_70301_a(0).func_190926_b() || jar.amount <= 0) return null;
            int fuelUsed = FUEL_COUNT - furnace.func_70301_a(1).func_190916_E();
            if (jar.aspect != aspect || jar.amount > available || fuelUsed <= 0 || !sawAlembic || !sawPipe) return null;
            return "PASS " + INPUT_COUNT + " inputs and " + fuelUsed + " coal consumed; observed alembic and tube transit;"
                    + " destination jar=" + jar.amount + " " + aspect.getTag() + " (input maximum=" + available + ")";
        }

        @Override String timeout() {
            return "FAIL distillation timed out, input=" + furnace.func_70301_a(0) + " fuel=" + furnace.func_70301_a(1)
                    + " furnaceAspects=" + furnace.aspects + " alembic=" + alembic.amount + " jar=" + jar.amount
                    + " observedAlembic=" + sawAlembic + " observedTube=" + sawPipe;
        }
    }

    private static final class MaidRevival extends MachineTrial {
        private static final EnumHand HAND = EnumHand.MAIN_HAND;
        private BlockPos center;
        private BlockPos deathPos;
        private List<BlockPos> positions;
        private AltarRecipe recipe;
        private String model;
        private boolean crafted;

        MaidRevival(BlockPos at) { super("touhou_little_maid:reborn_maid", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                recipe = AltarRecipesManager.instance().getAltarRecipesMap().get(new ResourceLocation(id));
                if (!(recipe instanceof ReviveMaidAltarRecipe)) return "UNTESTED revive recipe absent from active altar registry";
                MuiltBlockAltar structure = new MuiltBlockAltar();
                Template template = structure.getTemplate(world, EnumFacing.NORTH);
                template.func_186260_a(world, base, new PlacementSettings());
                if (!structure.isMatch(world, base, EnumFacing.NORTH, template)) return "FAIL maid altar differs from native template";
                structure.build(world, base, EnumFacing.NORTH, template);
                center = base.func_177973_b(structure.getCenterPos(EnumFacing.NORTH));
                TileEntityAltar controller = (TileEntityAltar) world.func_175625_s(center);
                positions = controller.getCanPlaceItemPosList();
                if (positions.size() != recipe.getRecipe().size()) return "FAIL revival offering count differs from altar slots";
                deathPos = center.func_177982_a(0, 0, -12);
                place(world, deathPos.func_177977_b(), Blocks.field_150348_b);
                EntityMaid source = new EntityMaid(world);
                source.func_70903_f(true);
                source.func_184754_b(player.func_110124_au());
                source.func_70107_b(deathPos.func_177958_n() + 0.5, deathPos.func_177956_o(), deathPos.func_177952_p() + 0.5);
                model = source.getModelId();
                if (!world.func_72838_d(source)) return "FAIL source maid spawn refused";
                if (!source.func_70097_a(DamageSource.field_76380_i, Float.MAX_VALUE) || source.func_110143_aJ() > 0) {
                    source.func_70106_y();
                    return "FAIL source maid did not die through normal damage handling";
                }
                return null;
            }
            if (!crafted) {
                EntityItem dropped = world.func_72872_a(EntityItem.class, new AxisAlignedBB(deathPos).func_186662_g(3)).stream()
                        .filter(entity -> !entity.field_70128_L && entity.func_92059_d().func_77973_b()
                                == Item.func_150898_a(MaidBlocks.GARAGE_KIT)).findFirst().orElse(null);
                if (dropped == null) return null;
                ItemStack garageKit = dropped.func_92059_d();
                PowerHandler power = player.getCapability(PowerSerializer.POWER_CAP, null);
                if (power == null) return "FAIL maid Power capability missing";
                float previousPower = power.get();
                boolean sneaking = player.func_70093_af();
                boolean flying = player.field_71075_bZ.field_75100_b;
                GameType previousMode = player.field_71134_c.func_73081_b();
                ItemStack held = player.func_184586_b(HAND);
                try {
                    power.set(recipe.getPowerCost());
                    if (previousMode == GameType.CREATIVE) player.field_71134_c.func_73076_a(GameType.SURVIVAL);
                    player.func_70095_a(false);
                    for (int slot = 0; slot < positions.size(); slot++) {
                        ItemStack one = recipe.getRecipe().get(slot).examples().iterator().next().func_77946_l();
                        if (one.func_77973_b() == Item.func_150898_a(MaidBlocks.GARAGE_KIT)) {
                            one = garageKit;
                            dropped.func_70106_y();
                        } else one.func_190920_e(1);
                        player.func_184611_a(HAND, one);
                        BlockPos at = positions.get(slot);
                        IBlockState state = world.func_180495_p(at);
                        state.func_177230_c().func_180639_a(world, at, state, player, HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
                        if (!one.func_190926_b()) return "FAIL native revival offering did not leave the player's hand at slot " + slot;
                    }
                    boolean empty = positions.stream().map(world::func_175625_s).map(TileEntityAltar.class::cast)
                            .allMatch(tile -> tile.handler.getStackInSlot(0).func_190926_b());
                    if (!empty || power.get() > 0.001F || !garageKit.func_190926_b()) {
                        return "FAIL revival retained offerings, garage kit or Power=" + power.get();
                    }
                    crafted = true;
                } finally {
                    player.func_184611_a(HAND, held);
                    player.func_70095_a(sneaking);
                    if (previousMode == GameType.CREATIVE) player.field_71134_c.func_73076_a(previousMode);
                    player.field_71075_bZ.field_75100_b = flying;
                    power.set(previousPower);
                }
                return null;
            }
            List<EntityMaid> revived = world.func_72872_a(EntityMaid.class, new AxisAlignedBB(center).func_186662_g(8));
            if (revived.size() != 1) return null;
            EntityMaid maid = revived.get(0);
            if (!maid.func_70089_S() || !player.func_110124_au().equals(maid.func_184753_b()) || !model.equals(maid.getModelId())) {
                return "FAIL revived maid lost living state, owner or model identity";
            }
            maid.func_70106_y();
            return "PASS native maid death produced garage kit; registered revival consumed it, five offerings and Power="
                    + recipe.getPowerCost() + "; revived living maid retained owner and model=" + model;
        }

        @Override String timeout() { return "FAIL maid revival timed out, nativeRecipe=" + id + " crafted=" + crafted; }
    }
}
