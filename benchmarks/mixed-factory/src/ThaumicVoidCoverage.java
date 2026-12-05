package qa.flow;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.MobEffects;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import thaumcraft.api.blocks.BlocksTC;
import thaumcraft.common.entities.monster.EntityEldritchGuardian;
import thecodex6824.thaumicaugmentation.api.TABlocks;
import thecodex6824.thaumicaugmentation.api.TAItems;
import thecodex6824.thaumicaugmentation.api.augment.CapabilityAugmentableItem;
import thecodex6824.thaumicaugmentation.api.augment.IAugmentableItem;
import thecodex6824.thaumicaugmentation.api.block.property.IObeliskPart;
import thecodex6824.thaumicaugmentation.api.block.property.IObeliskPart.ObeliskPart;
import thecodex6824.thaumicaugmentation.api.impetus.CapabilityImpetusStorage;
import thecodex6824.thaumicaugmentation.api.impetus.IImpetusStorage;
import thecodex6824.thaumicaugmentation.api.impetus.node.CapabilityImpetusNode;
import thecodex6824.thaumicaugmentation.api.impetus.node.IImpetusNode;
import thecodex6824.thaumicaugmentation.api.ward.storage.IWardStorageServer;
import thecodex6824.thaumicaugmentation.common.tile.TileImpetusMatrix;
import thecodex6824.thaumicaugmentation.common.tile.TileObelisk;

final class ThaumicVoidCoverage {
    static final String GROUP = "thaumic-void";
    private static final List<MachineTrial> active = new ArrayList<>();
    private static final EnumHand HAND = EnumHand.MAIN_HAND;
    private static EnumDifficulty previousDifficulty;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        boolean keepEnvironment = false;
        try {
            if (tick == 0) {
                active.clear();
                active.add(new ObeliskHealing(origin.func_177982_a(-24, 16, -16)));
                active.add(new VoidRecharge(origin.func_177982_a(24, 16, 16)));
                active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
                previousDifficulty = world.func_175659_aa();
                if (previousDifficulty == EnumDifficulty.PEACEFUL
                        && active.stream().anyMatch(test -> test instanceof ObeliskHealing)) {
                    world.func_72912_H().func_176144_a(EnumDifficulty.NORMAL);
                }
            }
            boolean complete = MachineTrial.update(active, world, player, tick, 600, record);
            keepEnvironment = !complete;
            return complete;
        } finally {
            if (!keepEnvironment) {
                for (MachineTrial trial : active) {
                    if (trial instanceof ObeliskHealing) ((ObeliskHealing) trial).cleanup(world);
                }
                if (previousDifficulty != null) world.func_72912_H().func_176144_a(previousDifficulty);
                previousDifficulty = null;
            }
        }
    }

    private static final class HandState implements AutoCloseable {
        private final EntityPlayerMP player;
        private final ItemStack hand;
        private final GameType mode;
        private final boolean sneaking;
        private final NBTTagCompound abilities = new NBTTagCompound();

        HandState(EntityPlayerMP player) {
            this.player = player;
            hand = player.func_184586_b(HAND);
            mode = player.field_71134_c.func_73081_b();
            sneaking = player.func_70093_af();
            player.field_71075_bZ.func_75091_a(abilities);
            player.field_71134_c.func_73076_a(GameType.SURVIVAL);
            player.func_70095_a(false);
        }

        @Override public void close() {
            player.func_184611_a(HAND, hand);
            player.field_71134_c.func_73076_a(mode);
            player.field_71075_bZ.func_75095_b(abilities);
            player.func_70095_a(sneaking);
            player.func_71016_p();
        }
    }

    private static final class ObeliskHealing extends MachineTrial {
        private EntityEldritchGuardian guardian;
        private float baseline;
        private boolean placed;

        ObeliskHealing(BlockPos at) { super("thaumicaugmentation:obelisk_eldritch_healing", at); }

        void cleanup(WorldServer world) {
            if (guardian != null) guardian.func_70106_y();
            for (int y = 4; y >= 0; y--) {
                BlockPos at = base.func_177981_b(y);
                if (world.func_180495_p(at).func_177230_c() == TABlocks.OBELISK) world.func_175698_g(at);
            }
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                PackFactory.check(TABlocks.OBELISK.getRegistryName() != null && TAItems.OBELISK_PLACER.getRegistryName() != null,
                        "Native obelisk block or exploration fixture placer is not registered");
                for (int x = -1; x <= 4; x++) {
                    for (int z = -1; z <= 1; z++) {
                        world.func_180501_a(base.func_177982_a(x, -1, z), Blocks.field_150348_b.func_176223_P(), 3);
                    }
                }
                guardian = new EntityEldritchGuardian(world);
                guardian.func_94061_f(true);
                guardian.func_110163_bv();
                guardian.func_189654_d(true);
                guardian.func_70107_b(base.func_177958_n() + 3.5, base.func_177956_o(), base.func_177952_p() + 0.5);
                PackFactory.check(world.func_72838_d(guardian), "Native eldritch guardian spawn was refused");
                PackFactory.check(guardian.func_70097_a(DamageSource.field_76380_i, 8), "Native guardian damage fixture was rejected");
                baseline = guardian.func_110143_aJ();
                PackFactory.check(baseline > 0 && baseline < guardian.func_110138_aP()
                        && !guardian.func_70644_a(MobEffects.field_76428_l), "Guardian did not retain damage without regeneration");
                return null;
            }
            PackFactory.check(guardian != null && guardian.func_70089_S(), "Eldritch guardian did not remain alive for the obelisk trial");
            if (tick == 60) {
                PackFactory.check(Math.abs(guardian.func_110143_aJ() - baseline) < 0.001F,
                        "Guardian recovered before a native obelisk was present");
                try (HandState state = new HandState(player)) {
                    player.func_184611_a(HAND, new ItemStack(TAItems.OBELISK_PLACER));
                    TAItems.OBELISK_PLACER.func_180614_a(player, world, base.func_177977_b(), HAND,
                            EnumFacing.UP, 0.5F, 1, 0.5F);
                    PackFactory.check(player.func_184586_b(HAND).func_190926_b(), "Native obelisk placement did not consume its fixture item");
                }
                for (int y = 0; y < 5; y++) {
                    IBlockState state = world.func_180495_p(base.func_177981_b(y));
                    ObeliskPart expected = y == 0 || y == 4 ? ObeliskPart.CAP : y == 2 ? ObeliskPart.MIDDLE : ObeliskPart.INNER;
                    PackFactory.check(state.func_177230_c() == TABlocks.OBELISK
                            && state.func_177229_b(IObeliskPart.OBELISK_PART) == expected,
                            "Native obelisk placement produced an invalid five-part structure at height " + y);
                }
                PackFactory.check(world.func_175625_s(base.func_177981_b(2)) instanceof TileObelisk,
                        "Native obelisk middle tile is missing");
                TileObelisk tile = (TileObelisk) world.func_175625_s(base.func_177981_b(2));
                PackFactory.check(IWardStorageServer.NIL_UUID.equals(tile.getBoundWard()),
                        "Unbound exploration obelisk unexpectedly retained an unrelated ward owner");
                placed = true;
            }
            if (!placed || guardian.func_110143_aJ() - baseline < 1.99F) return null;
            PackFactory.check(world.func_175625_s(base.func_177981_b(2)) instanceof TileObelisk,
                    "Obelisk ceased to exist before native healing completed");
            return "PASS native item placed all five obelisk parts, damaged undead eldritch guardian remained unchanged without it and naturally healed "
                    + (guardian.func_110143_aJ() - baseline) + " health after placement";
        }

        @Override String timeout() {
            return "FAIL native obelisk did not restore damaged eldritch guardian health, placed=" + placed
                    + " baseline=" + baseline + " current=" + (guardian == null ? -1 : guardian.func_110143_aJ());
        }
    }

    private static IImpetusStorage energy(ItemStack item) {
        IImpetusStorage storage = item.getCapability(CapabilityImpetusStorage.IMPETUS_STORAGE, null);
        PackFactory.check(storage != null, "Native item impetus storage is missing");
        return storage;
    }

    private static IAugmentableItem augments(ItemStack item) {
        IAugmentableItem result = item.getCapability(CapabilityAugmentableItem.AUGMENTABLE_ITEM, null);
        PackFactory.check(result != null, "Native gauntlet augmentation capability is missing");
        return result;
    }

    private static final class VoidRecharge extends MachineTrial {
        private IImpetusStorage source;
        private IItemHandler pedestal;
        private boolean firstComplete;
        private int secondStarted = -1;

        VoidRecharge(BlockPos at) { super("thaumicaugmentation:void_recharge_direct_and_augmented", at); }
        private BlockPos matrix() { return base.func_177982_a(-6, 0, 0); }

        private void swap(WorldServer world, EntityPlayerMP player, ItemStack input, boolean augmented, long expectedCharge) {
            try (HandState state = new HandState(player)) {
                player.func_184611_a(HAND, input);
                IBlockState block = world.func_180495_p(base);
                block.func_177230_c().func_180639_a(world, base, block, player, HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
                ItemStack returned = player.func_184586_b(HAND);
                if (expectedCharge < 0) {
                    PackFactory.check(returned.func_190926_b() && !pedestal.getStackInSlot(0).func_190926_b(),
                            "Native recharge pedestal did not consume the inserted item from the player's hand");
                } else {
                    PackFactory.check(pedestal.getStackInSlot(0).func_190926_b() && !returned.func_190926_b(),
                            "Native recharge pedestal did not return its charged item to the player's hand");
                    ItemStack charged = augmented ? augments(returned).getAugment(0) : returned;
                    PackFactory.check(energy(charged).getEnergyStored() == expectedCharge,
                            "Native extracted item did not preserve its actual charge");
                }
            }
        }

        private long targetCharge(boolean augmented) {
            ItemStack target = pedestal.getStackInSlot(0);
            PackFactory.check(!target.func_190926_b(), "Recharge target unexpectedly left the pedestal");
            return energy(augmented ? augments(target).getAugment(0) : target).getEnergyStored();
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                PackFactory.check(TABlocks.VOID_RECHARGE_PEDESTAL.getRegistryName() != null,
                        "Native void recharge pedestal is not registered");
                world.func_180501_a(matrix().func_177977_b(), TABlocks.IMPETUS_MATRIX_BASE.func_176223_P(), 3);
                world.func_180501_a(matrix(), TABlocks.IMPETUS_MATRIX.func_176223_P(), 3);
                world.func_180501_a(matrix().func_177984_a(), TABlocks.IMPETUS_MATRIX_BASE.func_176223_P(), 3);
                for (int x = -2; x <= 2; x += 4) {
                    for (int z = -2; z <= 2; z += 4) {
                        world.func_180501_a(matrix().func_177982_a(x, -2, z), Blocks.field_150348_b.func_176223_P(), 3);
                        world.func_180501_a(matrix().func_177982_a(x, -1, z), BlocksTC.candles.get(EnumDyeColor.WHITE).func_176223_P(), 3);
                    }
                }
                try (HandState state = new HandState(player)) {
                    player.func_184611_a(HAND, new ItemStack(TAItems.MATERIAL, 1, 3));
                    IBlockState cap = world.func_180495_p(matrix().func_177984_a());
                    cap.func_177230_c().func_180639_a(world, matrix().func_177984_a(), cap, player,
                            HAND, EnumFacing.EAST, 1, 0.5F, 0.5F);
                    PackFactory.check(player.func_184586_b(HAND).func_190926_b(), "Matrix input fixture did not consume its native cell");
                }
                PackFactory.check(world.func_175625_s(matrix()) instanceof TileImpetusMatrix
                        && ((TileImpetusMatrix) world.func_175625_s(matrix())).getTotalCells() == 1,
                        "Matrix input fixture is missing its installed cell");
                source = PackFactory.cap(world, matrix(), CapabilityImpetusStorage.IMPETUS_STORAGE, null);
                world.func_180501_a(base, TABlocks.VOID_RECHARGE_PEDESTAL.func_176223_P(), 3);
                pedestal = PackFactory.cap(world, base, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
                ItemStack empty = new ItemStack(TAItems.AUGMENT_CASTER_RIFT_ENERGY_STORAGE);
                PackFactory.check(source.getEnergyStored() == 0 && energy(empty).getEnergyStored() == 0,
                        "Recharge inputs were not initially empty");
                swap(world, player, empty, false, -1);
            }
            if (tick == 20) {
                PackFactory.check(targetCharge(false) == 0, "Unlinked recharge pedestal charged its item");
                try (HandState state = new HandState(player)) {
                    player.func_184611_a(HAND, new ItemStack(TAItems.IMPETUS_LINKER));
                    player.func_70095_a(true);
                    TAItems.IMPETUS_LINKER.onItemUseFirst(player, world, matrix(), EnumFacing.UP, 0.5F, 0.5F, 0.5F, HAND);
                    player.func_70095_a(false);
                    TAItems.IMPETUS_LINKER.onItemUseFirst(player, world, base, EnumFacing.UP, 0.5F, 0.5F, 0.5F, HAND);
                }
                IImpetusNode input = PackFactory.cap(world, matrix(), CapabilityImpetusNode.IMPETUS_NODE, null);
                IImpetusNode sink = PackFactory.cap(world, base, CapabilityImpetusNode.IMPETUS_NODE, null);
                PackFactory.check(sink.hasInput(input) && input.hasOutput(sink), "Native linker did not connect the recharge pedestal");
                PackFactory.check(source.receiveEnergy(16, false) == 16, "Matrix did not accept the first 16 impetus input");
            }
            if (tick < 20) return null;
            long charge = targetCharge(firstComplete);
            PackFactory.check(charge + source.getEnergyStored() == 16,
                    "Native recharge did not conserve source and item energy, target=" + charge + " source=" + source.getEnergyStored());
            if (source.getEnergyStored() != 0 || charge != 16) return null;
            if (!firstComplete) {
                swap(world, player, ItemStack.field_190927_a, false, 16);
                ItemStack gauntlet = new ItemStack(TAItems.GAUNTLET);
                ItemStack augment = new ItemStack(TAItems.AUGMENT_CASTER_RIFT_ENERGY_STORAGE);
                IAugmentableItem slots = augments(gauntlet);
                PackFactory.check(slots.getTotalAugmentSlots() > 0 && slots.isAugmentAcceptable(augment, 0),
                        "Native gauntlet does not accept the uncharged storage augment");
                slots.setAugment(augment, 0);
                PackFactory.check(gauntlet.getCapability(CapabilityImpetusStorage.IMPETUS_STORAGE, null) == null
                        && energy(slots.getAugment(0)).getEnergyStored() == 0,
                        "Augmented input would not exercise the pedestal's installed-augment charging path");
                swap(world, player, gauntlet, true, -1);
                firstComplete = true;
                secondStarted = tick;
                PackFactory.check(source.receiveEnergy(16, false) == 16, "Matrix did not accept the second 16 impetus input");
                return null;
            }
            PackFactory.check(tick > secondStarted, "Installed augment charged without a normal tile update");
            swap(world, player, ItemStack.field_190927_a, true, 16);
            return "PASS native void recharge pedestal and linker consumed 32 source impetus in two natural charge cycles, extracted direct storage and gauntlet-installed augment each retained exactly 16 impetus";
        }

        @Override String timeout() {
            return "FAIL void recharge did not complete both native item paths, firstComplete=" + firstComplete
                    + " source=" + (source == null ? -1 : source.getEnergyStored());
        }
    }
}
