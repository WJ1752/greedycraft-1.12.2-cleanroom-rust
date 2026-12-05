package qa.flow;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.inventory.InventoryCraftResult;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.OreDictionary;
import tk.zeitheron.botanicadds.blocks.tiles.TileDreamingPool;
import tk.zeitheron.botanicadds.blocks.tiles.TileManaTesseract;
import tk.zeitheron.botanicadds.init.BlocksBA;
import tk.zeitheron.botanicadds.recipes.RecipeLinkTesseract;
import vazkii.botania.api.BotaniaAPI;
import vazkii.botania.api.recipe.RecipeManaInfusion;

final class BotanicCoverage {
    static final String GROUP = "botanic-coverage";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new ManaTesseracts(origin.func_177982_a(-24, 16, -24)));
            active.add(new DreamingPool(origin.func_177982_a(-24, 16, 24)));
            active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
        }
        return MachineTrial.update(active, world, player, tick, 1200, record);
    }

    private static boolean enabled(String id, Block expected) {
        return expected != null && ForgeRegistries.BLOCKS.getValue(new ResourceLocation(id)) == expected;
    }

    static EntityItem drop(WorldServer world, BlockPos at, double height, ItemStack stack) {
        if (!stack.func_77973_b().hasCustomEntity(stack)) return MagicAll.drop(world, at, height, stack);
        EntityItem template = new EntityItem(world, at.func_177958_n() + 0.5,
                at.func_177956_o() + height, at.func_177952_p() + 0.5, stack);
        Entity nativeInput = stack.func_77973_b().createEntity(world, template, stack);
        PackFactory.check(nativeInput instanceof EntityItem, "Native ingredient item hook did not provide an item entity");
        EntityItem input = (EntityItem) nativeInput;
        input.field_70159_w = input.field_70181_x = input.field_70179_y = 0;
        input.func_174871_r();
        PackFactory.check(world.func_72838_d(input), "Native ingredient entity spawn refused");
        return input;
    }

    private static ItemStack linkTesseract(WorldServer world, EntityPlayerMP player,
                                           IRecipe recipe, ItemStack key) {
        InventoryCrafting matrix = new InventoryCrafting(new Container() {
            @Override public boolean func_75145_c(EntityPlayer user) { return true; }
        }, 2, 2);
        matrix.func_70299_a(0, new ItemStack(BlocksBA.MANA_TESSERACT));
        matrix.func_70299_a(1, key.func_77946_l());
        PackFactory.check(recipe.func_77569_a(matrix, world), "Registered tesseract linking recipe rejected its inputs");
        InventoryCraftResult result = new InventoryCraftResult();
        result.func_70299_a(0, recipe.func_77572_b(matrix));
        SlotCrafting slot = new SlotCrafting(player, matrix, result, 0, 0, 0);
        ItemStack crafted = slot.func_75209_a(1);
        slot.func_190901_a(player, crafted);
        PackFactory.check(!crafted.func_190926_b() && crafted.func_190916_E() == 1
                && crafted.func_77973_b() == Item.func_150898_a(BlocksBA.MANA_TESSERACT)
                && crafted.func_77942_o()
                && crafted.func_77978_p().func_74762_e("Channel") == TileManaTesseract.computeHash(key),
                "Native crafting did not return one correctly linked tesseract");
        PackFactory.check(matrix.func_70301_a(0).func_190926_b()
                && ItemStack.func_77989_b(matrix.func_70301_a(1), key),
                "Native crafting did not consume the tesseract and return the channel key");
        return crafted;
    }

    private static TileManaTesseract placeTesseract(WorldServer world, EntityPlayerMP player,
                                                    BlockPos at, ItemStack item) {
        ItemStack saved = player.func_184586_b(EnumHand.MAIN_HAND);
        boolean creative = player.field_71075_bZ.field_75098_d;
        try {
            player.field_71075_bZ.field_75098_d = false;
            world.func_180501_a(at.func_177977_b(), Blocks.field_150348_b.func_176223_P(), 3);
            player.func_184611_a(EnumHand.MAIN_HAND, item);
            EnumActionResult result = item.func_77973_b().func_180614_a(player, world, at.func_177977_b(),
                    EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1, 0.5F);
            PackFactory.check(result == EnumActionResult.SUCCESS && item.func_190926_b()
                    && world.func_175625_s(at) instanceof TileManaTesseract,
                    "Native tesseract placement did not consume its item");
            return (TileManaTesseract) world.func_175625_s(at);
        } finally {
            player.func_184611_a(EnumHand.MAIN_HAND, saved);
            player.field_71075_bZ.field_75098_d = creative;
        }
    }

    private static final class ManaTesseracts extends MachineTrial {
        private TileManaTesseract source, target, isolated;
        private int phase;

        ManaTesseracts(BlockPos at) { super("botanicadds:mana_tesseract", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (!enabled("botanicadds:mana_tesseract", BlocksBA.MANA_TESSERACT)) {
                    return "UNTESTED Mana Tesseract is absent from the runtime block registry";
                }
                IRecipe recipe = null;
                for (IRecipe candidate : ForgeRegistries.RECIPES.getValuesCollection()) {
                    if (candidate instanceof RecipeLinkTesseract) { recipe = candidate; break; }
                }
                if (recipe == null) return "UNTESTED no native tesseract linking recipe is registered";
                ItemStack key = new ItemStack(Blocks.field_150348_b);
                key.func_151001_c("QA tesseract " + UUID.randomUUID());
                ItemStack otherKey = key.func_77946_l();
                otherKey.func_151001_c("QA isolated tesseract " + UUID.randomUUID());
                int channel = TileManaTesseract.computeHash(key);
                int otherChannel = TileManaTesseract.computeHash(otherKey);
                PackFactory.check(channel != otherChannel, "Fixture channel hashes unexpectedly collide");
                source = placeTesseract(world, player, base, linkTesseract(world, player, recipe, key));
                target = placeTesseract(world, player, base.func_177982_a(48, 0, 0),
                        linkTesseract(world, player, recipe, key));
                isolated = placeTesseract(world, player, base.func_177982_a(0, 0, 20),
                        linkTesseract(world, player, recipe, otherKey));
                PackFactory.check(player.func_110124_au().equals(source.owner)
                        && player.func_110124_au().equals(target.owner)
                        && player.func_110124_au().equals(isolated.owner)
                        && source.channel == channel && target.channel == channel && isolated.channel == otherChannel,
                        "Placed endpoints did not retain their native owner and channel settings");
                PackFactory.check(source.getCurrentMana() == 0 && target.getCurrentMana() == 0
                        && isolated.getCurrentMana() == 0, "Tesseract fixtures did not begin empty");
                source.recieveMana(40000);
                isolated.recieveMana(10000);
                PackFactory.check(source.getCurrentMana() == 40000 && target.getCurrentMana() == 0
                        && isolated.getCurrentMana() == 10000, "Tesseract fixtures rejected their exact initial mana supplies");
                return null;
            }
            int left = source.getCurrentMana(), right = target.getCurrentMana(), separate = isolated.getCurrentMana();
            int expected = phase == 0 ? 50000 : 52000;
            if (left < 0 || right < 0 || separate != 10000 || left + right + separate != expected) {
                return "FAIL tesseract routing lost, duplicated or leaked mana, source=" + left
                        + " target=" + right + " isolated=" + separate + " expectedTotal=" + expected;
            }
            if (phase == 0 && left == 20000 && right == 20000) {
                target.recieveMana(2000);
                PackFactory.check(target.getCurrentMana() == 22000, "Remote tesseract rejected the second exact mana supply");
                phase = 1;
            } else if (phase == 1 && left == 21000 && right == 21000) {
                return "PASS registered native crafting consumed three tesseracts and returned the channel keys; native placement"
                        + " retained owner/channel; normal ticks balanced 40000 mana across 48 blocks, then balanced another"
                        + " 2000 supplied at the remote end; isolated channel stayed at 10000 and final total is 52000";
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL tesseract transfer timed out, phase=" + phase + " source=" + (source == null ? -1 : source.getCurrentMana())
                    + " target=" + (target == null ? -1 : target.getCurrentMana())
                    + " isolated=" + (isolated == null ? -1 : isolated.getCurrentMana());
        }
    }

    private static ItemStack ingredient(Object value) {
        if (value instanceof ItemStack) return ((ItemStack) value).func_77946_l();
        if (value instanceof String) {
            for (ItemStack option : OreDictionary.getOres((String) value)) {
                if (!option.func_190926_b() && option.func_77960_j() != OreDictionary.WILDCARD_VALUE) {
                    return option.func_77946_l();
                }
            }
        }
        return ItemStack.field_190927_a;
    }

    private static final class DreamingPool extends MachineTrial {
        private final Set<UUID> existing = new HashSet<>();
        private TileDreamingPool pool;
        private EntityItem input;
        private ItemStack offered;
        private ItemStack target;
        private int manaCost;
        private boolean supplied;

        DreamingPool(BlockPos at) { super("botanicadds:dreaming_pool", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (!enabled("botanicadds:pool_dreaming", BlocksBA.DREAMING_POOL)) {
                    return "UNTESTED Dreaming Pool is absent from the runtime block registry";
                }
                ItemStack feed = ItemStack.field_190927_a;
                for (int preference = 0; preference < 2 && feed.func_190926_b(); preference++) {
                    for (RecipeManaInfusion recipe : BotaniaAPI.manaInfusionRecipes) {
                        ItemStack result = recipe.getOutput();
                        if (result.func_190926_b() || recipe.getCatalyst() != null || recipe.getManaToConsume() <= 0
                                || recipe.getManaToConsume() > TileDreamingPool.MAX_MANA) continue;
                        if (preference == 0 && !result.func_77973_b().getRegistryName().toString().startsWith("botanicadds:")) continue;
                        ItemStack candidate = ingredient(recipe.getInput());
                        if (candidate.func_190926_b() || candidate.func_77960_j() == OreDictionary.WILDCARD_VALUE
                                || recipe.matches(result) || TileDreamingPool.getMatchingRecipe(candidate,
                                Blocks.field_150348_b.func_176223_P()) != recipe) continue;
                        candidate.func_190920_e(1);
                        feed = candidate;
                        target = result.func_77946_l();
                        manaCost = recipe.getManaToConsume();
                        break;
                    }
                }
                if (feed.func_190926_b()) return "UNTESTED no registered concrete catalyst-free Dreaming Pool recipe is available";
                for (EntityItem entity : world.func_72872_a(EntityItem.class, new AxisAlignedBB(base).func_186662_g(6))) {
                    existing.add(entity.func_110124_au());
                }
                world.func_180501_a(base.func_177977_b(), Blocks.field_150348_b.func_176223_P(), 3);
                world.func_180501_a(base, BlocksBA.DREAMING_POOL.func_176223_P(), 3);
                PackFactory.check(world.func_175625_s(base) instanceof TileDreamingPool, "Dreaming Pool tile is missing");
                pool = (TileDreamingPool) world.func_175625_s(base);
                PackFactory.check(pool.getCurrentMana() == 0, "Dreaming Pool fixture did not begin empty");
                offered = feed.func_77946_l();
                input = drop(world, base, 0.8, feed);
                return null;
            }
            if (!supplied) {
                if (input.field_70128_L || !ItemStack.func_77989_b(input.func_92059_d(), offered)
                        || pool.getCurrentMana() != 0) {
                    return "FAIL unfunded Dreaming Pool consumed its input or gained mana";
                }
                if (tick < 20) return null;
                pool.recieveMana(manaCost);
                PackFactory.check(pool.getCurrentMana() == manaCost, "Dreaming Pool rejected the exact registered mana cost");
                supplied = true;
                return null;
            }
            int products = 0;
            for (EntityItem entity : world.func_72872_a(EntityItem.class, new AxisAlignedBB(base).func_186662_g(4))) {
                if (!entity.field_70128_L && !existing.contains(entity.func_110124_au())
                        && MagicAll.same(entity.func_92059_d(), target)) products += entity.func_92059_d().func_190916_E();
            }
            if (products > target.func_190916_E()) return "FAIL Dreaming Pool produced excess registered output, count=" + products;
            if (input.field_70128_L && products == target.func_190916_E() && pool.getCurrentMana() == 0) {
                return "PASS natural item collision waited without mana, then consumed one registered recipe input and exactly "
                        + manaCost + " mana, producing " + target + " with matching item, metadata, NBT and count";
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL Dreaming Pool recipe timed out, supplied=" + supplied + " cost=" + manaCost
                    + " mana=" + (pool == null ? -1 : pool.getCurrentMana())
                    + " inputAlive=" + (input != null && !input.field_70128_L) + " expected=" + target;
        }
    }
}
