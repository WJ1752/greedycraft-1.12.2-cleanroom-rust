package qa.flow;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.oredict.OreDictionary;
import tk.zeitheron.botanicadds.api.GaiaPlateRecipes;
import tk.zeitheron.botanicadds.api.GaiaPlateRecipes.RecipeGaiaPlate;
import tk.zeitheron.botanicadds.blocks.tiles.TileElvenAltar;
import tk.zeitheron.botanicadds.blocks.tiles.TileGaiaPlate;
import tk.zeitheron.botanicadds.init.BlocksBA;
import vazkii.botania.api.BotaniaAPI;
import vazkii.botania.api.recipe.RecipePetals;
import vazkii.botania.api.recipe.RecipeRuneAltar;
import vazkii.botania.common.block.ModBlocks;
import vazkii.botania.common.item.ModItems;

final class BotanicAltars {
    static final String GROUP = "botanic-altars";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new GaiaPlate(origin.func_177982_a(-24, 16, -24)));
            active.add(new ElvenAltar(origin.func_177982_a(24, 16, 24)));
            active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
        }
        return MachineTrial.update(active, world, player, tick, 1200, record);
    }

    private static boolean enabled(String id, Block expected) {
        return expected != null && ForgeRegistries.BLOCKS.getValue(new ResourceLocation(id)) == expected;
    }

    private static List<ItemStack> ingredients(RecipePetals recipe, boolean unique, boolean noReturnedRunes) {
        List<ItemStack> inputs = new ArrayList<>();
        for (Object ingredient : recipe.getInputs()) {
            ItemStack input = ItemStack.field_190927_a;
            if (ingredient instanceof ItemStack) input = ((ItemStack) ingredient).func_77946_l();
            else if (ingredient instanceof String) {
                for (ItemStack option : OreDictionary.getOres((String) ingredient)) {
                    if (!option.func_190926_b() && option.func_77960_j() != OreDictionary.WILDCARD_VALUE) {
                        input = option.func_77946_l();
                        break;
                    }
                }
            }
            if (input.func_190926_b() || input.func_77960_j() == OreDictionary.WILDCARD_VALUE
                    || sameKind(input, recipe.getOutput())) return null;
            if (noReturnedRunes && (input.func_77973_b() == ModItems.rune
                    || input.func_77973_b() == ModItems.twigWand || input.func_77973_b() == ModItems.lexicon
                    || input.func_77973_b() == Item.func_150898_a(ModBlocks.livingrock))) return null;
            for (ItemStack previous : inputs) if (unique && sameKind(previous, input)) return null;
            input.func_190920_e(1);
            inputs.add(input);
        }
        return inputs.isEmpty() ? null : inputs;
    }

    private static boolean sameKind(ItemStack left, ItemStack right) {
        return !left.func_190926_b() && !right.func_190926_b()
                && ItemStack.func_179545_c(left, right) && ItemStack.func_77970_a(left, right);
    }

    private static ItemStackHandler fixture(List<ItemStack> inputs, int slots) {
        ItemStackHandler inventory = new ItemStackHandler(slots);
        for (int slot = 0; slot < inputs.size(); slot++) inventory.setStackInSlot(slot, inputs.get(slot).func_77946_l());
        return inventory;
    }

    private static Set<UUID> existingItems(WorldServer world, BlockPos at) {
        Set<UUID> result = new HashSet<>();
        for (EntityItem entity : world.func_72872_a(EntityItem.class, new AxisAlignedBB(at).func_186662_g(6))) {
            result.add(entity.func_110124_au());
        }
        return result;
    }

    private static int products(WorldServer world, BlockPos at, ItemStack expected, Set<UUID> existing) {
        int count = 0;
        for (EntityItem entity : world.func_72872_a(EntityItem.class, new AxisAlignedBB(at).func_186662_g(4))) {
            if (!entity.field_70128_L && !existing.contains(entity.func_110124_au())
                    && sameKind(entity.func_92059_d(), expected)) count += entity.func_92059_d().func_190916_E();
        }
        return count;
    }

    private static final class GaiaPlate extends MachineTrial {
        private final List<EntityItem> dropped = new ArrayList<>();
        private List<ItemStack> inputs;
        private RecipeGaiaPlate recipe;
        private TileGaiaPlate plate;
        private BlockPos at;
        private Set<UUID> existing;
        private int phase, partial, phaseTick;

        GaiaPlate(BlockPos base) { super("botanicadds:gaia_plate", base); }

        private boolean intact() {
            for (int i = 0; i < dropped.size(); i++) {
                if (dropped.get(i).field_70128_L
                        || !ItemStack.func_77989_b(dropped.get(i).func_92059_d(), inputs.get(i))) return false;
            }
            return true;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (!enabled("botanicadds:gaia_plate", BlocksBA.GAIA_PLATE)) {
                    return "UNTESTED Gaia Plate is absent from the runtime block registry";
                }
                for (int preference = 0; preference < 2 && recipe == null; preference++) {
                    for (RecipeGaiaPlate candidate : GaiaPlateRecipes.gaiaRecipes) {
                        ItemStack output = candidate.getOutput();
                        if (output.func_190926_b() || candidate.getMana() < 2) continue;
                        if (preference == 0 && !output.func_77973_b().getRegistryName().toString().startsWith("botanicadds:")) continue;
                        List<ItemStack> feed = ingredients(candidate, true, false);
                        if (feed == null) continue;
                        ItemStackHandler inventory = fixture(feed, feed.size());
                        RecipeGaiaPlate accepted = null;
                        for (RecipeGaiaPlate registered : GaiaPlateRecipes.gaiaRecipes) {
                            if (registered.matches(inventory)) { accepted = registered; break; }
                        }
                        if (accepted != candidate) continue;
                        recipe = candidate;
                        inputs = feed;
                        break;
                    }
                }
                if (recipe == null) return "UNTESTED no registered concrete Gaia Plate recipe with distinct ingredients is available";
                at = MagicAll.build(world, base, TileGaiaPlate.makeMultiblockSet(), BlocksBA.GAIA_PLATE);
                PackFactory.check(world.func_175625_s(at) instanceof TileGaiaPlate, "Gaia Plate tile is missing");
                plate = (TileGaiaPlate) world.func_175625_s(at);
                existing = existingItems(world, at);
                for (ItemStack input : inputs) dropped.add(BotanicCoverage.drop(world, at, 0.25, input.func_77946_l()));
                return null;
            }
            int count = products(world, at, recipe.getOutput(), existing);
            if (count > recipe.getOutput().func_190916_E()) return "FAIL Gaia Plate duplicated its registered output, count=" + count;
            if (phase == 0) {
                if (!intact() || count != 0 || plate.getCurrentMana() != 0) return "FAIL unfunded Gaia Plate changed its inputs or mana";
                if (plate.recipe == null || tick < 20) return null;
                PackFactory.check(plate.recipe == recipe && plate.getAvailableSpaceForMana() == recipe.getMana(),
                        "Native Gaia Plate recipe or mana target differs from the registered recipe");
                partial = recipe.getMana() / 2;
                plate.recieveMana(partial);
                PackFactory.check(plate.getCurrentMana() == partial, "Gaia Plate rejected the partial mana supply");
                phaseTick = tick;
                phase = 1;
                return null;
            }
            if (phase == 1) {
                if (!intact() || count != 0 || plate.getCurrentMana() != partial) {
                    return "FAIL partially funded Gaia Plate changed inputs, produced output or lost mana";
                }
                if (tick - phaseTick < 10) return null;
                plate.recieveMana(recipe.getMana() - partial);
                PackFactory.check(plate.getCurrentMana() == recipe.getMana(), "Gaia Plate did not accept the exact remaining cost");
                phase = 2;
                return null;
            }
            if (count == recipe.getOutput().func_190916_E() && plate.getCurrentMana() == 0) {
                int transformed = 0;
                for (EntityItem entity : dropped) {
                    if (entity.field_70128_L) continue;
                    if (!MagicAll.same(entity.func_92059_d(), recipe.getOutput())) return "FAIL Gaia Plate left an original ingredient alive";
                    transformed++;
                }
                if (transformed == 1) return "PASS native multiblock blueprint and normal tile ticks consumed " + inputs.size()
                        + " distinct ingredient entities and " + recipe.getMana() + " mana; partial funding produced nothing;"
                        + " native processing transformed one input entity into exactly " + recipe.getOutput() + " and removed all others";
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL Gaia Plate timed out, phase=" + phase + " recipeRecognized=" + (plate != null && plate.recipe == recipe)
                    + " mana=" + (plate == null ? -1 : plate.getCurrentMana()) + " expected=" + (recipe == null ? "none" : recipe.getOutput());
        }
    }

    private static void offer(WorldServer world, EntityPlayerMP player, BlockPos at, ItemStack item) {
        ItemStack saved = player.func_184586_b(EnumHand.MAIN_HAND);
        boolean creative = player.field_71075_bZ.field_75098_d, sneaking = player.func_70093_af();
        try {
            player.field_71075_bZ.field_75098_d = false;
            player.func_70095_a(false);
            player.func_184611_a(EnumHand.MAIN_HAND, item);
            boolean accepted = BlocksBA.ELVEN_ALTAR.func_180639_a(world, at, world.func_180495_p(at),
                    player, EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
            PackFactory.check(accepted && item.func_190926_b(), "Native Elven Altar interaction did not consume one offering");
        } finally {
            player.func_184611_a(EnumHand.MAIN_HAND, saved);
            player.field_71075_bZ.field_75098_d = creative;
            player.func_70095_a(sneaking);
        }
    }

    private static final class ElvenAltar extends MachineTrial {
        private RecipeRuneAltar recipe;
        private List<ItemStack> inputs;
        private TileElvenAltar altar;
        private EntityItem livingrock;
        private Set<UUID> existing;
        private int phase, partial;

        ElvenAltar(BlockPos base) { super("botanicadds:elven_altar", base); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (!enabled("botanicadds:elven_altar", BlocksBA.ELVEN_ALTAR)) {
                    return "UNTESTED Elven Altar is absent from the runtime block registry";
                }
                for (RecipeRuneAltar candidate : BotaniaAPI.runeAltarRecipes) {
                    if (candidate.getOutput().func_190926_b() || candidate.getManaUsage() < 2) continue;
                    List<ItemStack> feed = ingredients(candidate, false, true);
                    if (feed == null || feed.size() > 16) continue;
                    ItemStackHandler inventory = fixture(feed, 16);
                    RecipeRuneAltar accepted = null;
                    for (RecipeRuneAltar registered : BotaniaAPI.runeAltarRecipes) {
                        if (registered.matches(inventory)) { accepted = registered; break; }
                    }
                    if (accepted != candidate) continue;
                    recipe = candidate;
                    inputs = feed;
                    break;
                }
                if (recipe == null) return "UNTESTED no registered concrete Elven Altar recipe without returned runes is available";
                world.func_180501_a(base, BlocksBA.ELVEN_ALTAR.func_176223_P(), 3);
                PackFactory.check(world.func_175625_s(base) instanceof TileElvenAltar, "Elven Altar tile is missing");
                altar = (TileElvenAltar) world.func_175625_s(base);
                existing = existingItems(world, base);
                PackFactory.check(altar.isEmpty() && altar.getCurrentMana() == 0, "Elven Altar fixture did not begin empty");
                for (ItemStack input : inputs) offer(world, player, base, input.func_77946_l());
                PackFactory.check(recipe.matches(altar.getItemHandler()), "Native right-click offerings do not match the chosen recipe");
                return null;
            }
            int count = products(world, base, recipe.getOutput(), existing);
            if (count > recipe.getOutput().func_190916_E()) return "FAIL Elven Altar produced excess registered output, count=" + count;
            if (phase == 0) {
                if (count != 0 || altar.getCurrentMana() != 0 || !recipe.matches(altar.getItemHandler())) {
                    return "FAIL unfunded Elven Altar changed its recipe inputs or mana";
                }
                if (tick < 20 || !altar.hasValidRecipe() || altar.getTargetMana() == 0) return null;
                PackFactory.check(altar.getTargetMana() == recipe.getManaUsage(), "Elven Altar recognized a different mana target");
                offer(world, player, base, new ItemStack(ModBlocks.livingrock));
                for (EntityItem entity : world.func_72872_a(EntityItem.class, new AxisAlignedBB(base).func_186662_g(2))) {
                    if (!entity.field_70128_L && !existing.contains(entity.func_110124_au())
                            && sameKind(entity.func_92059_d(), new ItemStack(ModBlocks.livingrock))) {
                        PackFactory.check(livingrock == null, "Multiple livingrock catalyst entities were created");
                        livingrock = entity;
                    }
                }
                PackFactory.check(livingrock != null && livingrock.func_92059_d().func_190916_E() == 1,
                        "Native offering did not create exactly one livingrock catalyst entity");
                partial = recipe.getManaUsage() / 2;
                altar.recieveMana(partial);
                PackFactory.check(altar.getCurrentMana() == partial, "Elven Altar rejected the partial mana supply");
                phase = 1;
                return null;
            }
            if (phase == 1) {
                BlocksBA.ELVEN_ALTAR.onUsedByWand(player, new ItemStack(ModItems.twigWand), world, base, EnumFacing.UP);
                PackFactory.check(altar.getCurrentMana() == partial && recipe.matches(altar.getItemHandler())
                        && !livingrock.field_70128_L && livingrock.func_92059_d().func_190916_E() == 1 && count == 0,
                        "Underfunded wand interaction changed ingredients, catalyst, mana or output");
                altar.recieveMana(recipe.getManaUsage() - partial);
                PackFactory.check(altar.getCurrentMana() == recipe.getManaUsage(), "Elven Altar rejected its exact registered mana cost");
                phase = 2;
                return null;
            }
            if (phase == 2) {
                BlocksBA.ELVEN_ALTAR.onUsedByWand(player, new ItemStack(ModItems.twigWand), world, base, EnumFacing.UP);
                PackFactory.check(altar.isEmpty() && altar.getCurrentMana() == 0
                        && (livingrock.field_70128_L || livingrock.func_92059_d().func_190926_b()),
                        "Funded native wand completion did not consume recipe inputs, livingrock and mana");
                phase = 3;
                return null;
            }
            if (count == recipe.getOutput().func_190916_E() && altar.isEmpty() && altar.getCurrentMana() == 0) {
                return "PASS native right-click interaction consumed " + inputs.size() + " recipe offerings and created one livingrock catalyst;"
                        + " partial mana could not craft; funded native wand interaction consumed the catalyst, all offerings and exactly "
                        + recipe.getManaUsage() + " mana, producing " + recipe.getOutput() + " with matching metadata, NBT and count";
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL Elven Altar timed out, phase=" + phase + " mana=" + (altar == null ? -1 : altar.getCurrentMana())
                    + " target=" + (altar == null ? -1 : altar.getTargetMana()) + " expected=" + (recipe == null ? "none" : recipe.getOutput());
        }
    }
}
