package qa.flow;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.oredict.OreDictionary;
import quaternary.botaniatweaks.modules.botania.recipe.AgglomerationRecipe;
import quaternary.botaniatweaks.modules.botania.recipe.AgglomerationRecipes;
import quaternary.botaniatweaks.modules.botania.tile.TileCustomAgglomerationPlate;
import vazkii.botania.api.lexicon.multiblock.MultiblockSet;
import vazkii.botania.api.lexicon.multiblock.component.MultiblockComponent;
import vazkii.botania.common.block.ModBlocks;
import vazkii.botania.common.block.tile.TileAlfPortal;
import vazkii.botania.common.block.tile.mana.TilePool;
import vazkii.botania.common.item.ModItems;

public final class MagicAll {
    private static final List<MachineTrial> active = new ArrayList<>();

    public static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                              BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new TerraPlate(origin.func_177982_a(-40,16,-32)));
            active.add(new Alfheim(origin.func_177982_a(-24,16,-32)));
            MagicAllAltars.add(active, origin);
            MagicAllStructures.add(active, origin);
            active.removeIf(test -> !MachineSuite.selected("magic/"+test.id));
        }
        return MachineTrial.update(active, world, player, tick, 2400, record);
    }

    static EntityItem drop(WorldServer world, BlockPos at, double height, ItemStack stack) {
        EntityItem e = new EntityItem(world, at.func_177958_n()+0.5, at.func_177956_o()+height,
                at.func_177952_p()+0.5, stack);
        e.field_70159_w = e.field_70181_x = e.field_70179_y = 0;
        e.func_174871_r();
        if (!world.func_72838_d(e)) throw new IllegalStateException("item spawn refused");
        return e;
    }

    static boolean same(ItemStack actual, ItemStack expected) {
        return !actual.func_190926_b() && ItemStack.func_179545_c(actual, expected)
                && ItemStack.func_77970_a(actual, expected) && actual.func_190916_E() >= expected.func_190916_E();
    }

    static BlockPos build(WorldServer world, BlockPos base, MultiblockSet pattern, Block machine) {
        BlockPos controller = null;
        for (MultiblockComponent c : pattern.getForFacing(EnumFacing.NORTH).getComponents()) {
            BlockPos at = base.func_177971_a(c.getRelativePosition());
            IBlockState state = c.getBlockState();
            world.func_180501_a(at, state, 3);
            if (state.func_177230_c() == machine) controller = at;
        }
        if (controller == null) throw new IllegalStateException("controller missing in Botania blueprint");
        return controller;
    }

    private static final class TerraPlate extends MachineTrial {
        private final List<EntityItem> ingredients = new ArrayList<>();
        private AgglomerationRecipe recipe;
        private ItemStack target;
        private TileCustomAgglomerationPlate plate;
        private boolean supplied;

        TerraPlate(BlockPos pos) { super("botania:terra_plate", pos); }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                ItemStack terrasteel = new ItemStack(ModItems.manaResource, 1, 4);
                recipe = AgglomerationRecipes.recipes.stream()
                        .filter(candidate -> same(candidate.recipeOutput, terrasteel))
                        .findFirst().orElseThrow(() -> new IllegalStateException("no registered terrasteel recipe"));
                target = recipe.getRecipeOutputCopy();
                List<ItemStack> inputs = new ArrayList<>(recipe.getRecipeStacks());
                for (String oreKey : recipe.getRecipeOreKeys()) {
                    ItemStack input = OreDictionary.getOres(oreKey).stream()
                            .filter(stack -> !stack.func_190926_b() && stack.func_77960_j() != OreDictionary.WILDCARD_VALUE)
                            .findFirst().orElseThrow(() -> new IllegalStateException("missing ore ingredient " + oreKey));
                    inputs.add(input);
                }
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int offset = Math.abs(dx) + Math.abs(dz);
                        IBlockState state = offset == 0 ? recipe.multiblockCenter
                                : offset == 1 ? recipe.multiblockEdge : recipe.multiblockCorner;
                        world.func_180501_a(base.func_177982_a(dx, -1, dz), state, 3);
                    }
                }
                world.func_180501_a(base, ModBlocks.terraPlate.func_176223_P(), 3);
                TileEntity tile = world.func_175625_s(base);
                if (!(tile instanceof TileCustomAgglomerationPlate)) {
                    throw new IllegalStateException("BotaniaTweaks plate missing at " + base);
                }
                plate = (TileCustomAgglomerationPlate) tile;
                for (ItemStack input : inputs) ingredients.add(drop(world, base, 0.25, input.func_77946_l()));
            }
            int required = recipe.getManaCost();
            if (!supplied && plate.getAvailableSpaceForMana() == required) {
                plate.recieveMana(required);
                supplied = true;
                return null;
            }
            if (supplied && plate.getCurrentMana() == 0 && ingredients.stream().allMatch(e -> e.field_70128_L)) {
                for (EntityItem output : world.func_72872_a(EntityItem.class, new AxisAlignedBB(base))) {
                    if (same(output.func_92059_d(), target)) {
                        return "PASS BotaniaTweaks plate consumed " + ingredients.size() + " ingredient stacks and "
                                + required + " mana, produced " + target;
                    }
                }
            }
            return null;
        }
    }

    private static final class Alfheim extends MachineTrial {
        BlockPos portal;
        EntityItem input;
        final List<TilePool> pools = new ArrayList<>();
        Alfheim(BlockPos pos) { super("botania:alfheim_portal", pos); }
        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                portal = build(world, base, TileAlfPortal.makeMultiblockSet(), ModBlocks.alfPortal);
                for (int dx : new int[]{-3,3}) {
                    BlockPos at = portal.func_177982_a(dx,0,2);
                    world.func_180501_a(at,ModBlocks.pool.func_176223_P(),3);
                    world.func_180501_a(at.func_177984_a(),ModBlocks.pylon.func_176223_P().func_177226_a(
                            vazkii.botania.api.state.BotaniaStateProps.PYLON_VARIANT,
                            vazkii.botania.api.state.enums.PylonVariant.NATURA),3);
                    pools.add((TilePool)world.func_175625_s(at));
                }
            }
            for (TilePool pool : pools) pool.recieveMana(10000);
            TileAlfPortal tile = (TileAlfPortal) world.func_175625_s(portal);
            if (tick == 60) tile.onWanded();
            if (tile.ticksOpen > 100 && input == null) input = drop(world,portal,1.5,new ItemStack(ModBlocks.livingwood));
            if (input == null || !input.field_70128_L) return null;
            for (EntityItem e : world.func_72872_a(EntityItem.class, new AxisAlignedBB(portal).func_186662_g(5))) {
                if (same(e.func_92059_d(),new ItemStack(ModBlocks.dreamwood))) return "PASS opened portal consumed livingwood and returned dreamwood";
            }
            return null;
        }
    }
}
