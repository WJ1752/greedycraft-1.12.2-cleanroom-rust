package qa.flow;

import cofh.thermalexpansion.block.machine.BlockMachine;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import mcjty.rftools.blocks.powercell.PowerCellSetup;
import mcjty.rftools.blocks.powercell.PowerCellTileEntity;
import mcjty.rftools.blocks.powercell.PowerCellTileEntity.Mode;
import morph.avaritia.recipe.AvaritiaRecipeManager;
import morph.avaritia.recipe.extreme.IExtremeRecipe;
import net.blay09.mods.cookingforblockheads.KitchenMultiBlock;
import net.blay09.mods.cookingforblockheads.block.ModBlocks;
import net.blay09.mods.cookingforblockheads.container.ContainerRecipeBook;
import net.blay09.mods.cookingforblockheads.container.inventory.InventoryCraftBook;
import net.blay09.mods.cookingforblockheads.registry.CookingRegistry;
import net.blay09.mods.cookingforblockheads.registry.RecipeType;
import net.blay09.mods.cookingforblockheads.registry.recipe.FoodIngredient;
import net.blay09.mods.cookingforblockheads.registry.recipe.FoodRecipe;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import thelm.packagedauto.api.IPackagePattern;
import thelm.packagedauto.api.IRecipeInfo;
import thelm.packagedauto.api.IRecipeList;
import thelm.packagedauto.block.BlockPackager;
import thelm.packagedauto.block.BlockUnpackager;
import thelm.packagedauto.item.ItemRecipeHolder;
import thelm.packagedauto.recipe.RecipeInfoProcessing;
import thelm.packagedauto.tile.TileBase;
import thelm.packagedauto.tile.TileCrafter;
import thelm.packagedauto.tile.TilePackager;
import thelm.packagedauto.tile.TileUnpackager;
import thelm.packagedavaritia.block.BlockExtremeCrafter;
import thelm.packagedavaritia.recipe.RecipeInfoExtreme;

final class TechnicalFunctional {
    static final String GROUP = "technical-functional";
    private static List<MachineTrial> active;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active = new ArrayList<>();
            add(active, origin);
            active.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
        }
        return MachineTrial.update(active, world, player, tick, 1_200, record);
    }

    static void add(List<MachineTrial> trials, BlockPos origin) {
        trials.add(new LinkedPowerTrial(origin, false));
        trials.add(new LinkedPowerTrial(origin.func_177982_a(0, 0, 8), true));
        trials.add(new KitchenCraftTrial(origin.func_177982_a(0, 0, 16)));
        trials.add(new PackageCraftTrial(origin.func_177982_a(0, 0, 24), false));
        trials.add(new PackageCraftTrial(origin.func_177982_a(0, 0, 32), true));
    }

    private static void place(WorldServer world, BlockPos at, Block block) {
        world.func_180501_a(at, block.func_176223_P(), 3);
    }

    private static TileEntity tile(WorldServer world, BlockPos at) {
        return Objects.requireNonNull(world.func_175625_s(at), "missing tile at " + at);
    }

    private static void mode(PowerCellTileEntity cell, EnumFacing face, Mode desired) {
        for (int n = 0; n < 3 && cell.getMode(face) != desired; n++) cell.toggleMode(face);
        PackFactory.check(cell.getMode(face) == desired, "power cell mode did not change");
    }

    private static boolean same(ItemStack left, ItemStack right) {
        return !left.func_190926_b() && !right.func_190926_b()
                && ItemStack.func_179545_c(left, right) && ItemStack.func_77970_a(left, right);
    }

    private static int count(IInventory inventory, ItemStack wanted) {
        int result = 0;
        for (int slot = 0; slot < inventory.func_70302_i_(); slot++) {
            ItemStack stack = inventory.func_70301_a(slot);
            if (same(stack, wanted)) result += stack.func_190916_E();
        }
        return result;
    }

    private static int count(IItemHandler inventory, ItemStack wanted) {
        int result = 0;
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (same(stack, wanted)) result += stack.func_190916_E();
        }
        return result;
    }

    private static final class LinkedPowerTrial extends MachineTrial {
        private final boolean advanced;
        private int inserted;
        private int delivered;
        private int networkId = -1;
        private int remaining;

        LinkedPowerTrial(BlockPos pos, boolean advanced) {
            super("rftools/linked-powercell-" + (advanced ? "advanced" : "normal"), pos);
            this.advanced = advanced;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            BlockPos remote = base.func_177982_a(12, 0, 0);
            BlockPos isolated = base.func_177982_a(6, 0, 3);
            BlockPos sinkPos = remote.func_177974_f();
            if (tick == 0) {
                Block cell = advanced ? PowerCellSetup.advancedPowerCellBlock : PowerCellSetup.powerCellBlock;
                for (BlockPos at : new BlockPos[]{base, remote, isolated}) place(world, at, cell);
                Block furnace = PackFactory.block("thermalexpansion:machine");
                int meta = BlockMachine.Type.FURNACE.getMetadata();
                IBlockState state = furnace.func_176203_a(meta);
                world.func_175656_a(sinkPos, state);
                furnace.func_180633_a(world, sinkPos, state, player, new ItemStack(furnace, 1, meta));
                PowerCellTileEntity input = (PowerCellTileEntity) tile(world, base);
                PowerCellTileEntity output = (PowerCellTileEntity) tile(world, remote);
                PowerCellTileEntity other = (PowerCellTileEntity) tile(world, isolated);
                input.func_70299_a(0, new ItemStack(PowerCellSetup.powerCellCardItem));
                input.func_70299_a(1, new ItemStack(PowerCellSetup.powerCellCardItem));
                ItemStack linkedCard = input.getInventoryHelper().getStackInSlot(1).func_77946_l();
                input.func_70299_a(1, ItemStack.field_190927_a);
                output.func_70299_a(0, linkedCard);
                other.func_70299_a(0, new ItemStack(PowerCellSetup.powerCellCardItem));
                networkId = input.getNetworkId();
                PackFactory.check(networkId >= 0 && output.getNetworkId() == networkId
                        && other.getNetworkId() != networkId, "native card creation/linking/isolation failed");
                for (EnumFacing face : EnumFacing.values()) {
                    mode(input, face, Mode.MODE_NONE);
                    mode(output, face, Mode.MODE_NONE);
                    mode(other, face, Mode.MODE_NONE);
                }
                mode(input, EnumFacing.WEST, Mode.MODE_INPUT);
                mode(output, EnumFacing.EAST, Mode.MODE_OUTPUT);
            }
            if (tick < 20) return null;
            PowerCellTileEntity input = (PowerCellTileEntity) tile(world, base);
            PowerCellTileEntity output = (PowerCellTileEntity) tile(world, remote);
            PowerCellTileEntity other = (PowerCellTileEntity) tile(world, isolated);
            IEnergyStorage sink = PackFactory.cap(world, sinkPos, CapabilityEnergy.ENERGY, EnumFacing.WEST);
            if (tick == 20) {
                PackFactory.check(input.getEnergyStored() == 0 && sink.getEnergyStored() == 0, "nonempty energy fixture");
                inserted = PackFactory.cap(world, base, CapabilityEnergy.ENERGY, EnumFacing.WEST).receiveEnergy(32_000, false);
                PackFactory.check(inserted > 0, "linked cell rejected input energy");
            }
            delivered = sink.getEnergyStored();
            remaining = input.getEnergyStored();
            PackFactory.check(output.getNetworkId() == networkId && input.getNetworkId() == networkId, "card network disconnected");
            PackFactory.check(other.getEnergyStored() == 0, "isolated card network received energy");
            if (tick < 40 || delivered == 0) return null;
            PackFactory.check(delivered + remaining <= inserted, "linked cell duplicated energy");
            return "PASS native blank card created network=" + networkId + " and encoded its copy slot; remote distance=12"
                    + " inserted=" + inserted + " delivered=" + delivered + " networkRemaining=" + remaining
                    + " isolated=0 normalTicks=" + (tick - 20);
        }

        @Override String timeout() {
            return "FAIL linked power timed out network=" + networkId + " inserted=" + inserted
                    + " delivered=" + delivered + " remaining=" + remaining;
        }
    }

    private static final class KitchenCraftTrial extends MachineTrial {
        KitchenCraftTrial(BlockPos pos) { super("cookingforblockheads/kitchen-real-recipe", pos); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            BlockPos fridge = base.func_177982_a(2, 0, 0);
            if (tick == 0) {
                place(world, base, ModBlocks.cookingTable);
                place(world, base.func_177974_f(), ModBlocks.counter);
                place(world, fridge, ModBlocks.fridge);
            }
            if (tick != 40) return null;
            ContainerRecipeBook book = new ContainerRecipeBook(player).allowCrafting()
                    .setKitchenMultiBlock(new KitchenMultiBlock(world, base));
            List<FoodRecipe> recipes = new ArrayList<>(CookingRegistry.getFoodRecipes().values());
            recipes.sort(Comparator.comparing(recipe -> String.valueOf(recipe.getRegistryName())));
            for (FoodRecipe recipe : recipes) {
                if (recipe.getType() != RecipeType.CRAFTING || recipe.getRecipeWidth() < 1
                        || recipe.getRecipeWidth() > 3 || recipe.getCraftMatrix().size() > 9) continue;
                NonNullList<ItemStack> matrix = NonNullList.func_191197_a(9, ItemStack.field_190927_a);
                boolean usable = true;
                int ingredients = 0;
                for (int slot = 0; slot < recipe.getCraftMatrix().size(); slot++) {
                    FoodIngredient ingredient = recipe.getCraftMatrix().get(slot);
                    if (ingredient == null || ingredient.getItemStacks().length == 0) continue;
                    ItemStack stack = ingredient.getItemStacks()[0].func_77946_l();
                    if (ingredient.isToolItem() || stack.func_190926_b() || stack.func_77952_i() == 32767
                            || stack.func_77973_b().hasContainerItem(stack) || same(stack, recipe.getOutputItem())
                            || count(player.field_71071_by, stack) > 0) { usable = false; break; }
                    stack.func_190920_e(1);
                    int target = slot / recipe.getRecipeWidth() * 3 + slot % recipe.getRecipeWidth();
                    if (target >= 9) { usable = false; break; }
                    matrix.set(target, stack);
                    ingredients++;
                }
                if (!usable || ingredients < 2 || recipe.getOutputItem().func_190926_b()) continue;
                InventoryCraftBook check = new InventoryCraftBook(book);
                for (int slot = 0; slot < 9; slot++) check.func_70299_a(slot, matrix.get(slot).func_77946_l());
                IRecipe actual = CookingRegistry.findFoodRecipe(check, world);
                if (actual == null || !actual.func_77569_a(check, world)) continue;
                ItemStack expected = actual.func_77572_b(check);
                if (!same(expected, recipe.getOutputItem())) continue;
                IItemHandler storage = PackFactory.cap(world, fridge, PackFactory.ITEM, EnumFacing.UP);
                PackFactory.check(PackFactory.items(storage) == 0, "nonempty kitchen fixture");
                for (ItemStack stack : matrix) if (!stack.func_190926_b()) {
                    PackFactory.check(ItemHandlerHelper.insertItemStacked(storage, stack.func_77946_l(), false).func_190926_b(),
                            "fridge rejected recipe ingredient");
                }
                int before = count(player.field_71071_by, expected);
                book.tryCraft(expected.func_77946_l(), RecipeType.CRAFTING, matrix, false);
                int gained = count(player.field_71071_by, expected) - before;
                int remaining = PackFactory.items(storage);
                PackFactory.check(remaining == 0 && gained == expected.func_190916_E(),
                        "kitchen recipe=" + actual.getRegistryName() + " ingredientsRemaining=" + remaining + " gained=" + gained);
                return "PASS cooking table crafted registered recipe=" + actual.getRegistryName() + " across counter from fridge"
                        + " ingredientsConsumed=" + ingredients + " playerOutput=" + expected + " gained=" + gained;
            }
            return "FAIL no registered multi-ingredient food recipe could be prepared without tools or existing player ingredients";
        }
    }

    private static final class PackageCraftTrial extends MachineTrial {
        private final boolean extreme;
        private TilePackager packager;
        private TileUnpackager unpackager;
        private TileBase crafter;
        private IRecipeInfo recipe;
        private ItemStack expected = ItemStack.field_190927_a;
        private final long[] charged = new long[3];
        private int nextPattern;
        private int submitted;
        private int received;
        private String recipeId = "unselected";

        PackageCraftTrial(BlockPos pos, boolean extreme) {
            super(extreme ? "packagedavaritia/extreme-package-crafting" : "packagedauto/package-roundtrip", pos);
            this.extreme = extreme;
        }

        private IRecipeInfo findRecipe(WorldServer world) {
            if (!extreme) {
                // The production config disables TileCrafter and its crafting recipe type.
                List<ItemStack> materials = new ArrayList<>();
                materials.add(new ItemStack(Blocks.field_150364_r, 7));
                materials.add(new ItemStack(Blocks.field_150347_e, 5));
                materials.add(new ItemStack(Items.field_151045_i, 3));
                RecipeInfoProcessing normal = new RecipeInfoProcessing();
                normal.generateFromStacks(materials, Collections.emptyList(), world);
                PackFactory.check(normal.isValid(), "native material package could not be encoded");
                return normal;
            }
            List<IExtremeRecipe> recipes = new ArrayList<>(AvaritiaRecipeManager.EXTREME_RECIPES.values());
            recipes.sort(Comparator.comparingInt(candidate -> candidate.getIngredients().size()));
            for (IExtremeRecipe candidate : recipes) {
                if (candidate.getIngredients().size() <= 9 || candidate.getIngredients().size() > 81) continue;
                int width = candidate.isShapedRecipe() ? candidate.getWidth() : 9;
                if (width < 1 || width > 9) continue;
                NonNullList<ItemStack> grid = NonNullList.func_191197_a(81, ItemStack.field_190927_a);
                boolean usable = true;
                int materialCount = 0;
                for (int slot = 0; slot < candidate.getIngredients().size(); slot++) {
                    Ingredient ingredient = candidate.getIngredients().get(slot);
                    if (ingredient == Ingredient.field_193370_a) continue;
                    ItemStack[] choices = ingredient.func_193365_a();
                    if (choices.length == 0) { usable = false; break; }
                    ItemStack input = choices[0].func_77946_l();
                    if (input.func_190926_b() || input.func_77952_i() == 32767 || input.func_77973_b().hasContainerItem(input)) {
                        usable = false; break;
                    }
                    input.func_190920_e(1);
                    int target = slot / width * 9 + slot % width;
                    if (target >= 81) { usable = false; break; }
                    grid.set(target, input);
                    materialCount++;
                }
                if (!usable || materialCount <= 9) continue;
                RecipeInfoExtreme info = new RecipeInfoExtreme();
                info.generateFromStacks(grid, Collections.emptyList(), world);
                if (!info.isValid()) continue;
                boolean fits = true;
                for (IPackagePattern pattern : info.getPatterns()) for (ItemStack stack : pattern.getInputs()) {
                    if (stack.func_190916_E() > stack.func_77976_d()) fits = false;
                }
                if (fits) return info;
            }
            throw new IllegalStateException("no registered extreme recipe with more than nine consumable ingredients could be encoded");
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            // DOWN is the native first eject direction, so recovered inputs reach the chest.
            BlockPos unpackPos = extreme ? base.func_177974_f() : base.func_177982_a(0, -1, 0);
            BlockPos craftPos = base.func_177982_a(2, 0, 0);
            BlockPos chestPos = extreme ? base.func_177982_a(3, 0, 0) : base.func_177982_a(0, -2, 0);
            if (tick == 0) {
                place(world, base, PackFactory.block(BlockPackager.INSTANCE.getRegistryName().toString()));
                place(world, unpackPos, PackFactory.block(BlockUnpackager.INSTANCE.getRegistryName().toString()));
                if (extreme) {
                    place(world, craftPos, PackFactory.block(BlockExtremeCrafter.INSTANCE.getRegistryName().toString()));
                    crafter = (TileBase) tile(world, craftPos);
                    crafter.setPlacer(player);
                }
                place(world, chestPos, Blocks.field_150486_ae);
                packager = (TilePackager) tile(world, base);
                unpackager = (TileUnpackager) tile(world, unpackPos);
                for (TileBase machine : new TileBase[]{packager, unpackager}) machine.setPlacer(player);
                recipe = findRecipe(world);
                PackFactory.check(recipe.isValid() && (!extreme || recipe.getOutputs().size() == 1) && !recipe.getPatterns().isEmpty(),
                        "invalid native package recipe");
                if (extreme) expected = recipe.getOutputs().get(0).func_77946_l();
                recipeId = extreme ? String.valueOf(((RecipeInfoExtreme) recipe).getRecipe().getRegistryName())
                        : "native processing material roundtrip";
                ItemStack holder = new ItemStack(ItemRecipeHolder.INSTANCE);
                IRecipeList encoded = ItemRecipeHolder.INSTANCE.getRecipeList(holder);
                encoded.setRecipeList(Collections.singletonList(recipe));
                holder.func_77982_d(encoded.writeToNBT(new NBTTagCompound()));
                IRecipeList decoded = ItemRecipeHolder.INSTANCE.getRecipeList(holder);
                PackFactory.check(decoded.getRecipeList().size() == 1 && decoded.getRecipeList().get(0).isValid()
                        && decoded.getRecipeList().get(0).equals(recipe), "native recipe holder NBT roundtrip failed");
                packager.getInventory().func_70299_a(10, holder.func_77946_l());
                unpackager.getInventory().func_70299_a(9, holder.func_77946_l());
                PackFactory.check(packager.patternList.size() == recipe.getPatterns().size()
                        && unpackager.recipeList.size() == 1, "native recipe holder was not decoded");
            }
            TileBase[] machines = extreme ? new TileBase[]{packager, unpackager, crafter}
                    : new TileBase[]{packager, unpackager};
            for (int index = 0; index < machines.length; index++) {
                charged[index] += machines[index].getEnergyStorage().receiveEnergy(100_000, false);
            }
            if (tick < 20) return null;
            boolean empty = true;
            for (int slot = 0; slot < 9; slot++) {
                if (!packager.getInventory().func_70301_a(slot).func_190926_b()) empty = false;
            }
            if (empty && nextPattern < recipe.getPatterns().size()) {
                IPackagePattern pattern = recipe.getPatterns().get(nextPattern++);
                IItemHandler input = PackFactory.cap(world, base, PackFactory.ITEM, EnumFacing.UP);
                for (ItemStack stack : pattern.getInputs()) {
                    PackFactory.check(ItemHandlerHelper.insertItemStacked(input, stack.func_77946_l(), false).func_190926_b(),
                            "packager rejected actual pattern ingredient " + stack);
                    submitted += stack.func_190916_E();
                }
            }
            IItemHandler chest = PackFactory.cap(world, chestPos, PackFactory.ITEM, EnumFacing.WEST);
            if (!extreme) {
                received = 0;
                int requested = 0;
                for (ItemStack material : recipe.getInputs()) {
                    int actual = count(chest, material);
                    PackFactory.check(actual <= material.func_190916_E(), "package roundtrip duplicated material " + material);
                    if (actual != material.func_190916_E()) return null;
                    received += actual;
                    requested += material.func_190916_E();
                }
                PackFactory.check(PackFactory.items(chest) == requested, "package roundtrip delivered unexpected materials");
            } else received = count(chest, expected);
            if (received == 0) return null;
            PackFactory.check(nextPattern == recipe.getPatterns().size() && (!extreme || received == expected.func_190916_E()),
                    "package recipe produced unexpected amount or before all packages were submitted");
            long[] spent = new long[3];
            for (int index = 0; index < machines.length; index++) {
                spent[index] = charged[index] - machines[index].getEnergyStorage().getEnergyStored();
                PackFactory.check(spent[index] > 0, "package machine did not consume energy index=" + index);
            }
            for (int slot = 0; slot < 9; slot++) {
                PackFactory.check(packager.getInventory().func_70301_a(slot).func_190926_b(), "unconsumed packager ingredients");
                PackFactory.check(unpackager.getInventory().func_70301_a(slot).func_190926_b(), "unconsumed unpackager packages");
            }
            PackFactory.check(packager.getInventory().func_70301_a(9).func_190926_b(), "packager retained an output package");
            if (!extreme) {
                PackFactory.check(submitted == received, "package roundtrip material balance mismatch");
                return "PASS native processing holder NBT decoded; actual materials packed and unpacked to chest"
                        + " submitted=" + submitted + " recovered=" + received + " distinctMaterials=" + recipe.getInputs().size()
                        + " packages=" + nextPattern + " packager/unpackagerEnergy=" + spent[0] + "/" + spent[1]
                        + " nativeCrafterEnabled=" + TileCrafter.enabled + " normalTicks=" + tick;
            }
            return "PASS native recipe=" + recipeId + " consumedIngredients=" + submitted
                    + " packages=" + nextPattern + " packager/unpackager/crafterEnergy=" + spent[0] + "/" + spent[1] + "/" + spent[2]
                    + " chestOutput=" + expected + " received=" + received + " normalTicks=" + tick;
        }

        @Override String timeout() {
            return "FAIL package chain timed out patternsSubmitted=" + nextPattern + " ingredientsSubmitted=" + submitted
                    + " received=" + received + " expected=" + expected
                    + " packagerProgress=" + (packager == null ? -1 : packager.remainingProgress)
                    + " crafterBusy=" + (crafter instanceof TileCrafter && ((TileCrafter) crafter).isBusy());
        }
    }
}
