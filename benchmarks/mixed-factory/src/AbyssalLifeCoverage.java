package qa.flow;

import com.shinoow.abyssalcraft.api.block.ACBlocks;
import com.shinoow.abyssalcraft.api.item.ACItems;
import com.shinoow.abyssalcraft.api.entity.EntityUtil;
import com.shinoow.abyssalcraft.api.necronomicon.condition.caps.NecroDataCapability;
import com.shinoow.abyssalcraft.api.ritual.NecronomiconRitual;
import com.shinoow.abyssalcraft.api.ritual.RitualRegistry;
import com.shinoow.abyssalcraft.common.blocks.tile.TileEntityRitualAltar;
import com.shinoow.abyssalcraft.common.items.ItemNecronomicon;
import com.shinoow.abyssalcraft.common.ritual.NecronomiconBreedingRitual;
import com.shinoow.abyssalcraft.common.ritual.NecronomiconResurrectionRitual;
import com.shinoow.abyssalcraft.common.world.data.NecromancyWorldSavedData;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.oredict.OreDictionary;

final class AbyssalLifeCoverage {
    static final String GROUP = "abyssal-life";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        boolean keep = false;
        try {
            if (tick == 0) {
                active.clear();
                Breeding breeding = new Breeding(origin.func_177982_a(-32, 20, 0));
                Resurrection resurrection = new Resurrection(origin.func_177982_a(32, 20, 0), breeding);
                active.add(breeding);
                active.add(resurrection);
                active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
                if (!active.contains(breeding)) breeding.done = true;
            }
            boolean complete = MachineTrial.update(active, world, player, tick, 1400, record);
            keep = !complete;
            return complete;
        } finally {
            if (!keep) for (MachineTrial trial : active) ((LifeTrial) trial).cleanup(world);
        }
    }

    private abstract static class LifeTrial extends MachineTrial {
        TileEntityRitualAltar altar;
        NecronomiconRitual ritual;
        ItemNecronomicon necronomicon;
        ItemStack book;
        private EntityPlayerMP ritualPlayer;
        private ItemStack previousOffhand;
        private float initialPE;
        boolean initialized, started;

        LifeTrial(String id, BlockPos at) { super(id, at); }

        EntityCow cow(WorldServer world, double offset) {
            EntityCow cow = new EntityCow(world);
            cow.func_94061_f(true);
            cow.func_110163_bv();
            cow.func_189654_d(true);
            cow.func_70107_b(base.func_177958_n() + 5.5 + offset, base.func_177956_o() + 1,
                    base.func_177952_p() + 0.5);
            PackFactory.check(world.func_72838_d(cow), "Native Abyssal ritual cow spawn was refused");
            return cow;
        }

        List<EntityCow> cows(WorldServer world) {
            return world.func_72872_a(EntityCow.class, new AxisAlignedBB(base).func_72314_b(16, 4, 16));
        }

        private ItemStack offering(Object input, int size) {
            if (input instanceof ItemStack[]) {
                ItemStack[] options = (ItemStack[]) input;
                PackFactory.check(size >= 0 && size < options.length, "Native resurrection crystal size is outside its registered alternatives");
                return options[size].func_77946_l();
            }
            if (input instanceof ItemStack) return ((ItemStack) input).func_77946_l();
            if (input instanceof Item) return new ItemStack((Item) input);
            if (input instanceof Block) return new ItemStack((Block) input);
            if (input instanceof String) {
                List<ItemStack> ore = OreDictionary.getOres((String) input);
                PackFactory.check(!ore.isEmpty(), "Registered ritual ore ingredient has no runtime input");
                return ore.get(0).func_77946_l();
            }
            throw new IllegalStateException("Unsupported registered ritual offering " + input);
        }

        void activate(WorldServer world, EntityPlayerMP player, Class<? extends NecronomiconRitual> type,
                      ItemStack central, int crystalSize) {
            ritual = RitualRegistry.instance().getRituals().stream().filter(type::isInstance).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Required Abyssal life ritual is not registered"));
            PackFactory.check(NecroDataCapability.getCap(player).isUnlocked(ritual.getUnlockCondition(), player),
                    "Registered Abyssal ritual knowledge prerequisite is locked");
            int level = ritual.getBookType();
            PackFactory.check(level == 0 || level == 2, "Unexpected registered life ritual book tier");
            IBlockState stone = level == 0 ? Blocks.field_150347_e.func_176223_P() : ACBlocks.cobblestone.func_176203_a(2);
            world.func_180501_a(base, stone, 3);
            for (int offset : new int[]{-3, 3}) {
                world.func_180501_a(base.func_177982_a(offset, 0, 0), stone, 3);
                world.func_180501_a(base.func_177982_a(0, 0, offset), stone, 3);
            }
            for (int x : new int[]{-2, 2}) for (int z : new int[]{-2, 2}) {
                world.func_180501_a(base.func_177982_a(x, 0, z), stone, 3);
            }
            necronomicon = (ItemNecronomicon) (level == 0 ? ACItems.necronomicon : ACItems.dreadlands_necronomicon);
            book = new ItemStack(necronomicon);
            ItemStack held = player.func_184586_b(EnumHand.MAIN_HAND);
            boolean sneaking = player.func_70093_af();
            try {
                player.func_184611_a(EnumHand.MAIN_HAND, book);
                player.func_70095_a(true);
                necronomicon.func_77659_a(world, player, EnumHand.MAIN_HAND);
                necronomicon.func_180614_a(player, world, base, EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
                PackFactory.check(world.func_175625_s(base) instanceof TileEntityRitualAltar,
                        "Native book interaction did not form a life-ritual altar");
                altar = (TileEntityRitualAltar) world.func_175625_s(base);
                PackFactory.check(altar.getPedestals().size() == 8, "Life altar did not collect eight native pedestals");
                altar.setItem(central);
                Object[] inputs = ritual.getOfferings();
                PackFactory.check(inputs.length <= 8, "Life ritual has more offerings than native pedestals");
                for (int i = 0; i < inputs.length; i++) altar.getPedestals().get(i).setItem(offering(inputs[i], crystalSize));
                PackFactory.check(ritual.canCompleteRitual(world, base, player),
                        "Native life ritual rejected its living/death-record or central input prerequisites");
                necronomicon.addEnergy(book, ritual.getReqEnergy());
                initialPE = necronomicon.getContainedEnergy(book);
                PackFactory.check(necronomicon.isOwner(player, book) && necronomicon.canTransferPEExternally(book)
                        && Math.abs(initialPE - ritual.getReqEnergy()) <= 0.01F,
                        "Native life ritual book ownership or exact input PE readback failed");
                previousOffhand = player.func_184586_b(EnumHand.OFF_HAND);
                ritualPlayer = player;
                necronomicon.func_180614_a(player, world, base, EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
                player.func_184611_a(EnumHand.OFF_HAND, book);
                initialized = true;
            } catch (RuntimeException | LinkageError e) {
                restoreBook();
                throw e;
            } finally {
                player.func_184611_a(EnumHand.MAIN_HAND, held);
                player.func_70095_a(sneaking);
            }
        }

        boolean completed() {
            if (altar.isPerformingRitual()) {
                started = true;
                return false;
            }
            if (!started) return false;
            float spent = initialPE - necronomicon.getContainedEnergy(book);
            PackFactory.check(Math.abs(spent - ritual.getReqEnergy()) <= 0.01F
                    && altar.getItem().func_190926_b()
                    && altar.getPedestals().stream().allMatch(p -> p.getItem().func_190926_b()),
                    "Native life ritual did not consume its exact PE, central input and registered offerings, spent=" + spent);
            restoreBook();
            return true;
        }

        void restoreBook() {
            if (ritualPlayer == null) return;
            ritualPlayer.func_184611_a(EnumHand.OFF_HAND, previousOffhand);
            ritualPlayer = null;
        }

        void cleanup(WorldServer world) {
            restoreBook();
            for (EntityCow cow : cows(world)) cow.func_70106_y();
        }

        @Override String timeout() {
            restoreBook();
            return "FAIL native Abyssal life ritual timed out, initialized=" + initialized + " started=" + started
                    + " performing=" + (altar != null && altar.isPerformingRitual()) + " bookPE="
                    + (book == null ? -1 : necronomicon.getContainedEnergy(book));
        }
    }

    private static final class Breeding extends LifeTrial {
        private EntityCow first, second;

        Breeding(BlockPos at) { super("abyssalcraft:ritual_breeding", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (!initialized) {
                first = cow(world, -0.6);
                second = cow(world, 0.6);
                PackFactory.check(cows(world).stream().allMatch(c -> c.func_70874_b() == 0),
                        "Breeding fixture already contains a juvenile cow");
                activate(world, player, NecronomiconBreedingRitual.class, ItemStack.field_190927_a, 0);
                return null;
            }
            if (!completed()) return null;
            long children = cows(world).stream().filter(c -> c != first && c != second && c.func_70089_S() && c.func_70874_b() < 0).count();
            PackFactory.check(first.func_70089_S() && second.func_70089_S() && children > 0,
                    "Completed native breeding ritual produced no actual juvenile cow from its adult pair");
            return "PASS native breeding altar consumed eight registered offerings and " + ritual.getReqEnergy()
                    + " PE and created " + children + " live juvenile cow from two initially adult cows";
        }
    }

    private static final class Resurrection extends LifeTrial {
        private final Breeding prior;
        private EntityCow deceased, sacrifice;
        private String name;

        Resurrection(BlockPos at, Breeding prior) { super("abyssalcraft:ritual_resurrection", at); this.prior = prior; }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (!prior.done) return null;
            if (!initialized) {
                prior.cleanup(world);
                name = "FlowQA-" + UUID.randomUUID();
                deceased = cow(world, 0);
                deceased.func_96094_a(name);
                PackFactory.check(NecromancyWorldSavedData.get(world).getDataForName(name) == null,
                        "Resurrection fixture unexpectedly already has a saved death record");
                PackFactory.check(deceased.func_70097_a(DamageSource.field_76380_i, 10000) && !deceased.func_70089_S(),
                        "Named resurrection input did not die through normal damage handling");
                NBTTagCompound death = NecromancyWorldSavedData.get(world).getDataForName(name);
                PackFactory.check(death != null, "Native death event did not persist the named cow for resurrection");
                int size = death.func_74762_e("ResurrectionRitualCrystalSize");
                sacrifice = cow(world, -3.0);
                PackFactory.check(EntityUtil.isShoggothFood(sacrifice) && sacrifice.func_70874_b() == 0,
                        "Native resurrection requires an eligible living adult sacrifice");
                ItemStack tag = new ItemStack(Items.field_151057_cb);
                tag.func_151001_c(name);
                activate(world, player, NecronomiconResurrectionRitual.class, tag, size);
                return null;
            }
            if (!completed()) return null;
            List<EntityCow> living = new ArrayList<>();
            for (EntityCow cow : cows(world)) if (cow != deceased && cow.func_70089_S() && name.equals(cow.func_95999_t())) living.add(cow);
            PackFactory.check(living.size() == 1 && living.get(0).func_110143_aJ() == living.get(0).func_110138_aP()
                    && living.get(0).getEntityData().func_74762_e("Reanimations") == 1
                    && !sacrifice.func_70089_S()
                    && NecromancyWorldSavedData.get(world).getDataForName(name) == null,
                    "Native resurrection did not restore exactly one named full-health cow and consume its death record");
            return "PASS native named-cow death event created the resurrection record, tier-two book and altar consumed matching crystal offerings, name tag and "
                    + ritual.getReqEnergy() + " PE and a living sacrifice, restored one live full-health cow and cleared the original death record";
        }

        @Override void cleanup(WorldServer world) {
            super.cleanup(world);
            if (name != null) NecromancyWorldSavedData.get(world).clearEntry(name);
        }
    }
}
