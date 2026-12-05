package qa.flow;

import ca.teamdman.zensummoning.common.summoning.SummoningAttempt;
import com.github.tartaricacid.touhoulittlemaid.block.muiltblock.MuiltBlockAltar;
import com.github.tartaricacid.touhoulittlemaid.capability.PowerHandler;
import com.github.tartaricacid.touhoulittlemaid.capability.PowerSerializer;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe;
import com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipesManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.tileentity.TileEntityAltar;
import com.shinoow.abyssalcraft.api.item.ACItems;
import com.shinoow.abyssalcraft.api.necronomicon.condition.caps.NecroDataCapability;
import com.shinoow.abyssalcraft.api.ritual.NecronomiconInfusionRitual;
import com.shinoow.abyssalcraft.api.ritual.RitualRegistry;
import com.shinoow.abyssalcraft.common.blocks.tile.TileEntityRitualAltar;
import com.shinoow.abyssalcraft.common.items.ItemNecronomicon;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import lykrast.defiledlands.common.tileentity.TileConjuringAltar;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.structure.template.PlacementSettings;
import net.minecraft.world.gen.structure.template.Template;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.dimdev.jeid.INewChunk;
import vazkii.botania.api.BotaniaAPI;
import vazkii.botania.api.recipe.RecipePetals;
import vazkii.botania.common.block.ModBlocks;
import vazkii.botania.common.block.tile.TileAltar;
import vazkii.botania.common.entity.EntityDoppleganger;
import vazkii.botania.common.item.ModItems;

final class SummoningAltars {
    static final String GROUP = "summoning-altars";
    private static final List<MachineTrial> active = new ArrayList<>();
    private static final EnumHand HAND = EnumHand.MAIN_HAND;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new Gaia(origin.func_177982_a(-22, 16, -23), false));
            active.add(new Gaia(origin.func_177982_a(22, 16, -23), true));
            active.add(new Petals(origin.func_177982_a(-36, 16, 3)));
            active.add(new Maid(origin.func_177982_a(34, 16, 6)));
            active.add(new Defiled(origin.func_177982_a(-12, 16, 1), false));
            active.add(new Defiled(origin.func_177982_a(12, 16, 1), true));
            active.add(new Zen(origin.func_177982_a(-27, 16, 28), false));
            active.add(new Zen(origin.func_177982_a(27, 16, 28), true));
            active.add(new Abyssal(origin.func_177982_a(0, 20, 2)));
            active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
        }
        return MachineTrial.update(active, world, player, tick, 650, record);
    }

    private static void place(WorldServer world, BlockPos at, Block block) {
        world.func_180501_a(at, block.func_176223_P(), 3);
    }

    private static void platform(WorldServer world, BlockPos center, int radius) {
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                place(world, center.func_177982_a(x, -1, z), Blocks.field_150348_b);
            }
        }
    }

    private static EnumActionResult useItem(WorldServer world, EntityPlayerMP player, BlockPos at, Item item) {
        return item.func_180614_a(player, world, at, HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
    }

    private static ItemStack stack(String name) {
        Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(name));
        if (item == null) throw new IllegalStateException("Unregistered item " + name);
        return new ItemStack(item);
    }

    private static void changeBiome(WorldServer world, BlockPos at, Biome biome, Runnable action) {
        if (biome == null) throw new IllegalStateException("Missing required biome");
        Chunk chunk = world.func_175726_f(at);
        int index = ((at.func_177952_p() & 15) << 4) | (at.func_177958_n() & 15);
        if (chunk instanceof INewChunk) {
            int[] biomes = ((INewChunk) chunk).getIntBiomeArray();
            int previous = biomes[index];
            biomes[index] = Biome.func_185362_a(biome);
            try {
                if (world.func_180494_b(at) != biome) throw new IllegalStateException("JEID biome update did not apply");
                action.run();
            } finally {
                biomes[index] = previous;
            }
            return;
        }
        byte[] biomes = chunk.func_76605_m();
        byte previous = biomes[index];
        biomes[index] = (byte) Biome.func_185362_a(biome);
        try {
            if (world.func_180494_b(at) != biome) throw new IllegalStateException("Biome update did not apply");
            action.run();
        } finally {
            biomes[index] = previous;
        }
    }

    private static List<Entity> entities(WorldServer world, BlockPos center, int radius, String type) {
        ResourceLocation name = new ResourceLocation(type);
        return world.func_175647_a(Entity.class, new AxisAlignedBB(center).func_186662_g(radius),
                entity -> entity != null && !entity.field_70128_L && name.equals(EntityList.func_191301_a(entity)));
    }

    private static final class Gaia extends MachineTrial {
        private final boolean hard;
        private BlockPos beacon;

        Gaia(BlockPos at, boolean hard) {
            super(hard ? "botania:gaia_ii" : "botania:gaia_i", at);
            this.hard = hard;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                platform(world, base, 13);
                beacon = MagicAll.build(world, base, EntityDoppleganger.makeMultiblockSet(), Blocks.field_150461_bJ);
                return null;
            }
            ItemStack original = player.func_184586_b(HAND);
            ItemStack offering = new ItemStack(ModItems.manaResource, 1, hard ? 14 : 4);
            double x = player.field_70165_t, y = player.field_70163_u, z = player.field_70161_v;
            EnumDifficulty difficulty = world.func_175659_aa();
            EnumActionResult result;
            try {
                if (difficulty == EnumDifficulty.PEACEFUL) world.func_72912_H().func_176144_a(EnumDifficulty.NORMAL);
                player.func_70107_b(beacon.func_177958_n() + 0.5, beacon.func_177956_o(), beacon.func_177952_p() + 2.5);
                player.func_184611_a(HAND, offering);
                result = useItem(world, player, beacon, ModItems.manaResource);
            } finally {
                player.func_184611_a(HAND, original);
                player.func_70107_b(x, y, z);
                world.func_72912_H().func_176144_a(difficulty);
            }
            List<EntityDoppleganger> guardians = world.func_72872_a(EntityDoppleganger.class,
                    new AxisAlignedBB(beacon).func_186662_g(5));
            boolean correctMode = false;
            for (EntityDoppleganger guardian : guardians) {
                NBTTagCompound state = new NBTTagCompound();
                guardian.func_70014_b(state);
                correctMode = state.func_74767_n("hardMode") == hard;
                guardian.func_70106_y();
            }
            if (result != EnumActionResult.SUCCESS || !offering.func_190926_b() || guardians.size() != 1 || !correctMode) {
                return "FAIL Gaia activation=" + result + " offering=" + offering + " guardians=" + guardians.size()
                        + " correctMode=" + correctMode;
            }
            return "PASS consumed the summoning ingot and spawned one Gaia Guardian, hardMode=" + hard;
        }
    }

    private static final class Petals extends MachineTrial {
        private TileAltar altar;
        private RecipePetals recipe;
        private EntityItem seed;

        Petals(BlockPos at) { super("botania:petal_apothecary", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                place(world, base, ModBlocks.altar);
                altar = (TileAltar) world.func_175625_s(base);
                recipe = BotaniaAPI.petalRecipes.stream().filter(candidate -> !candidate.getInputs().isEmpty())
                    .findFirst().orElseThrow(() -> new IllegalStateException("No registered petal recipes"));
                EntityItem water = MagicAll.drop(world, base, 0.6, new ItemStack(Items.field_151131_as));
                altar.collideEntityItem(water);
                if (!altar.hasWater()) return "FAIL apothecary did not take the water bucket";
                for (Object input : recipe.getInputs()) {
                    ItemStack ingredient = input instanceof ItemStack ? (ItemStack) input
                        : OreDictionary.getOres((String) input).get(0);
                    ItemStack one = ingredient.func_77946_l();
                    one.func_190920_e(1);
                    EntityItem dropped = MagicAll.drop(world, base, 0.6, one);
                    altar.collideEntityItem(dropped);
                    if (!dropped.field_70128_L && !dropped.func_92059_d().func_190926_b()) return "FAIL petal not accepted " + one;
                }
                seed = MagicAll.drop(world, base, 0.6, new ItemStack(Items.field_151014_N));
                altar.collideEntityItem(seed);
                return null;
            }
            for (EntityItem output : world.func_72872_a(EntityItem.class, new AxisAlignedBB(base).func_186662_g(2))) {
                if (MagicAll.same(output.func_92059_d(), recipe.getOutput())
                        && (seed.field_70128_L || seed.func_92059_d().func_190926_b())
                        && !altar.hasWater() && altar.isEmpty()) {
                    return "PASS seed, water and petals consumed, output=" + output.func_92059_d();
                }
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL petal recipe did not produce " + recipe.getOutput() + " water=" + altar.hasWater()
                    + " seed=" + seed.func_92059_d() + " empty=" + altar.isEmpty();
        }
    }

    private static final class Maid extends MachineTrial {
        private BlockPos center;

        Maid(BlockPos at) { super("touhou_little_maid:spawn_maid", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                EnumFacing facing = EnumFacing.NORTH;
                MuiltBlockAltar altar = new MuiltBlockAltar();
                Template template = altar.getTemplate(world, facing);
                template.func_186260_a(world, base, new PlacementSettings());
                if (!altar.isMatch(world, base, facing, template)) return "FAIL unformed maid altar differs from mod template";
                altar.build(world, base, facing, template);
                center = base.func_177973_b(altar.getCenterPos(facing));
                if (!(world.func_175625_s(center) instanceof TileEntityAltar)) {
                    return "FAIL maid altar core missing at " + center;
                }
                TileEntityAltar controller = (TileEntityAltar) world.func_175625_s(center);
                List<BlockPos> positions = controller.getCanPlaceItemPosList();
                AltarRecipe recipe = AltarRecipesManager.instance().getAltarRecipesMap().get(new ResourceLocation(id));
                if (recipe == null || positions.size() != recipe.getRecipe().size()) {
                    return "FAIL maid recipe or offering positions missing, positions=" + positions.size();
                }
                PowerHandler power = player.getCapability(PowerSerializer.POWER_CAP, null);
                if (power == null) return "FAIL maid Power capability missing";
                float previous = power.get();
                boolean sneaking = player.func_70093_af();
                ItemStack held = player.func_184586_b(HAND);
                try {
                    power.set(recipe.getPowerCost());
                    player.func_70095_a(false);
                    for (int slot = 0; slot < positions.size(); slot++) {
                        ItemStack ingredient = recipe.getRecipe().get(slot).examples().iterator().next().func_77946_l();
                        ingredient.func_190920_e(1);
                        player.func_184611_a(HAND, ingredient);
                        BlockPos at = positions.get(slot);
                        IBlockState state = world.func_180495_p(at);
                        state.func_177230_c().func_180639_a(world, at, state, player, HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
                    }
                    boolean empty = positions.stream().map(world::func_175625_s).map(TileEntityAltar.class::cast)
                            .allMatch(tile -> tile.handler.getStackInSlot(0).func_190926_b());
                    if (!empty || power.get() > 0.001F) return "FAIL maid offerings or Power remain, Power=" + power.get();
                } finally {
                    player.func_184611_a(HAND, held);
                    player.func_70095_a(sneaking);
                    power.set(previous);
                }
                return null;
            }
            List<EntityMaid> maids = world.func_72872_a(EntityMaid.class, new AxisAlignedBB(center).func_186662_g(8));
            if (maids.size() != 1) return null;
            maids.get(0).func_70106_y();
            return "PASS registered altar recipe consumed six offerings and Power and spawned one maid";
        }
    }

    private static final class Defiled extends MachineTrial {
        private final boolean mourner;

        Defiled(BlockPos at, boolean mourner) {
            super(mourner ? "defiledlands:the_mourner" : "defiledlands:the_destroyer", at);
            this.mourner = mourner;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                platform(world, base, 3);
                place(world, base, lykrast.defiledlands.common.init.ModBlocks.conjuringAltar);
                return null;
            }
            TileConjuringAltar altar = (TileConjuringAltar) world.func_175625_s(base);
            Biome biome = lykrast.defiledlands.common.init.ModBiomes.plainsDefiled;
            Item item = mourner ? lykrast.defiledlands.common.init.ModItems.idolSorrow
                    : lykrast.defiledlands.common.init.ModItems.callingStone;
            ItemStack held = player.func_184586_b(HAND);
            ItemStack offering = new ItemStack(item);
            EnumDifficulty difficulty = world.func_175659_aa();
            try {
                if (difficulty == EnumDifficulty.PEACEFUL) world.func_72912_H().func_176144_a(EnumDifficulty.NORMAL);
                player.func_184611_a(HAND, offering);
                changeBiome(world, base, biome, () -> {
                    altar.recalculate();
                    if (!altar.isActive() || useItem(world, player, base, item) != EnumActionResult.SUCCESS) {
                        throw new IllegalStateException("Defiled altar rejected " + item.getRegistryName()
                                + " active=" + altar.isActive() + " biome=" + world.func_180494_b(base).getRegistryName()
                                + " aboveAir=" + world.func_175623_d(base.func_177984_a())
                                + "," + world.func_175623_d(base.func_177981_b(2)));
                    }
                });
            } finally {
                player.func_184611_a(HAND, held);
                world.func_72912_H().func_176144_a(difficulty);
            }
            List<Entity> bosses = entities(world, base, 5, id);
            bosses.forEach(Entity::func_70106_y);
            if (bosses.size() != 1 || !offering.func_190926_b()) {
                return "FAIL Defiled altar spawned " + bosses.size() + " " + id + " and offering=" + offering;
            }
            return "PASS activated Defiled altar consumed " + item.getRegistryName() + " and spawned " + id;
        }
    }

    private static final class Zen extends MachineTrial {
        private final boolean frost;
        private final String boss;
        private final String minion;
        private int previousCount;

        Zen(BlockPos at, boolean frost) {
            super(frost ? "zensummoning:frostmaw" : "zensummoning:barako", at);
            this.frost = frost;
            boss = frost ? "mowziesmobs:frostmaw" : "mowziesmobs:barako";
            minion = frost ? "twilightforest:yeti" : "mowziesmobs:barakoaya";
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                platform(world, base, 7);
                Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("zensummoning:altar"));
                place(world, base, block);
                return null;
            }
            ca.teamdman.zensummoning.common.tiles.TileAltar altar =
                    (ca.teamdman.zensummoning.common.tiles.TileAltar) world.func_175625_s(base);
            if (tick == 1) {
                previousCount = entities(world, base, 15, minion).size();
                ItemStack catalyst = stack(frost ? "additions:greedycraft-beast_hand" : "additions:greedycraft-sun_totem");
                long time = world.func_72820_D();
                WorldInfo info = world.func_72912_H();
                boolean rain = info.func_76059_o(), thunder = info.func_76061_m();
                float rainStrength = world.func_72867_j(1.0F), thunderStrength = world.func_72819_i(1.0F);
                Runnable trigger = () -> {
                    SummoningAttempt attempt = altar.attemptSummon(catalyst);
                    if (!attempt.isSuccess() || !altar.isSummoning() || !catalyst.func_190926_b()) {
                        throw new IllegalStateException("Zen Summoning rejected " + id + ": " + attempt.getMessage()
                                + " summoning=" + altar.isSummoning() + " catalyst=" + catalyst);
                    }
                };
                try {
                    world.func_72877_b(6000);
                    info.func_76084_b(frost);
                    info.func_76069_a(false);
                    world.func_72894_k(frost ? 1.0F : 0.0F);
                    world.func_147442_i(0.0F);
                    world.func_72966_v();
                    if (frost) changeBiome(world, base,
                            ForgeRegistries.BIOMES.getValue(new ResourceLocation("minecraft:ice_flats")), trigger);
                    else trigger.run();
                } finally {
                    world.func_72877_b(time);
                    info.func_76084_b(rain);
                    info.func_76069_a(thunder);
                    world.func_72894_k(rainStrength);
                    world.func_147442_i(thunderStrength);
                    world.func_72966_v();
                }
            }
            if (altar.isSummoning()) return null;
            List<Entity> bosses = entities(world, base, 15, boss);
            List<Entity> minions = entities(world, base, 15, minion);
            int spawned = minions.size() - previousCount;
            if (bosses.size() != 1 || spawned < 1) return null;
            bosses.forEach(Entity::func_70106_y);
            minions.forEach(Entity::func_70106_y);
            return "PASS script catalyst consumed and spawned " + boss + " with " + spawned + " " + minion;
        }
    }

    private static final class Abyssal extends MachineTrial {
        private TileEntityRitualAltar altar;
        private ItemStack output;
        private ItemStack book;
        private ItemStack previousOffhand;
        private EntityPlayerMP ritualPlayer;
        private ItemNecronomicon necronomicon;
        private float requiredEnergy;
        private float initialEnergy;
        private boolean started;

        Abyssal(BlockPos at) { super("abyssalcraft:abyssalite", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                Block stone = Blocks.field_150347_e;
                place(world, base, stone);
                for (int direction : new int[]{-3, 3}) {
                    place(world, base.func_177982_a(direction, 0, 0), stone);
                    place(world, base.func_177982_a(0, 0, direction), stone);
                }
                for (int x : new int[]{-2, 2}) {
                    for (int z : new int[]{-2, 2}) place(world, base.func_177982_a(x, 0, z), stone);
                }
                NecronomiconInfusionRitual recipe = RitualRegistry.instance().getRituals().stream()
                        .filter(NecronomiconInfusionRitual.class::isInstance).map(NecronomiconInfusionRitual.class::cast)
                        .filter(ritual -> MagicAll.same(ritual.getItem(), stack("abyssalcraft:abyore")))
                        .findFirst().orElseThrow(() -> new IllegalStateException("Missing Abyssalite infusion recipe"));
                output = recipe.getItem();
                requiredEnergy = recipe.getReqEnergy();
                if (!NecroDataCapability.getCap(player).isUnlocked(recipe.getUnlockCondition(), player)) {
                    return "FAIL registered Abyssalite ritual knowledge prerequisite is locked";
                }
                necronomicon = (ItemNecronomicon) ACItems.necronomicon;
                book = new ItemStack(necronomicon);
                ItemStack held = player.func_184586_b(HAND);
                boolean sneaking = player.func_70093_af();
                try {
                    player.func_184611_a(HAND, book);
                    player.func_70095_a(true);
                    necronomicon.func_77659_a(world, player, HAND);
                    useItem(world, player, base, necronomicon);
                    altar = (TileEntityRitualAltar) world.func_175625_s(base);
                    if (altar == null || altar.getPedestals().size() != 8) return "FAIL book did not form eight ritual pedestals";
                    altar.setItem(new ItemStack(Blocks.field_150366_p));
                    Object[] offerings = recipe.getOfferings();
                    for (int i = 0; i < offerings.length; i++) {
                        Object offering = offerings[i];
                        ItemStack ingredient = offering instanceof ItemStack ? (ItemStack) offering
                                : OreDictionary.getOres((String) offering).get(0);
                        altar.getPedestals().get(i).setItem(ingredient.func_77946_l());
                    }
                    necronomicon.addEnergy(book, requiredEnergy);
                    initialEnergy = necronomicon.getContainedEnergy(book);
                    if (!necronomicon.isOwner(player, book) || !necronomicon.canTransferPEExternally(book)
                            || Math.abs(initialEnergy - requiredEnergy) > 0.01F) {
                        return "FAIL ritual book owner or PE supply is invalid, PE=" + initialEnergy;
                    }
                    previousOffhand = player.func_184586_b(EnumHand.OFF_HAND);
                    ritualPlayer = player;
                    useItem(world, player, base, necronomicon);
                    player.func_184611_a(EnumHand.OFF_HAND, book);
                } catch (RuntimeException | LinkageError e) {
                    restoreBook();
                    throw e;
                } finally {
                    player.func_184611_a(HAND, held);
                    player.func_70095_a(sneaking);
                }
                return null;
            }
            try {
                if (altar.isPerformingRitual()) {
                    started = true;
                    return null;
                }
                if (!started && tick < 40) return null;
                float spent = initialEnergy - necronomicon.getContainedEnergy(book);
                restoreBook();
                if (started && MagicAll.same(altar.getItem(), output)
                        && altar.getPedestals().stream().allMatch(pedestal -> pedestal.getItem().func_190926_b())
                        && Math.abs(spent - requiredEnergy) <= 0.01F) {
                    return "PASS eight offerings, central iron ore and " + spent + " PE produced " + altar.getItem();
                }
                return "FAIL ritual started=" + started + " center=" + altar.getItem() + " PE spent=" + spent
                        + " required=" + requiredEnergy;
            } catch (RuntimeException | LinkageError e) {
                restoreBook();
                throw e;
            }
        }

        private void restoreBook() {
            if (ritualPlayer == null) return;
            ritualPlayer.func_184611_a(EnumHand.OFF_HAND, previousOffhand);
            ritualPlayer = null;
        }

        @Override String timeout() {
            try {
                float spent = initialEnergy - necronomicon.getContainedEnergy(book);
                return "FAIL ritual timed out, started=" + started + " PE spent=" + spent
                        + " performing=" + altar.isPerformingRitual();
            } finally {
                restoreBook();
            }
        }
    }
}
