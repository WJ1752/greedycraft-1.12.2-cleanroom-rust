package qa.flow;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import thaumcraft.api.aspects.Aspect;
import thaumcraft.api.aspects.AspectList;
import thaumcraft.api.aspects.IEssentiaContainerItem;
import thaumcraft.api.blocks.BlocksTC;
import thaumcraft.api.items.ItemsTC;
import thaumcraft.common.blocks.IBlockFacing;
import thaumcraft.common.blocks.devices.BlockMirrorItem;
import thaumcraft.common.tiles.devices.TileMirror;
import thaumcraft.common.tiles.devices.TileMirrorEssentia;
import thaumcraft.common.tiles.essentia.TileEssentiaOutput;
import thaumcraft.common.tiles.essentia.TileJarFillable;

final class MirrorCoverage {
    static final String GROUP = "mirror-coverage";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new ItemMirrors(origin.func_177982_a(-24, 16, -18)));
            active.add(new EssentiaMirrors(origin.func_177982_a(-24, 16, 18)));
            active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
        }
        return MachineTrial.update(active, world, player, tick, 1200, record);
    }

    private static boolean linksTo(ItemStack stack, Block mirror, WorldServer world, BlockPos first) {
        if (stack.func_190926_b() || stack.func_77973_b() != Item.func_150898_a(mirror)
                || !stack.func_77942_o()) return false;
        NBTTagCompound tag = stack.func_77978_p();
        return tag.func_74762_e("linkX") == first.func_177958_n()
                && tag.func_74762_e("linkY") == first.func_177956_o()
                && tag.func_74762_e("linkZ") == first.func_177952_p()
                && tag.func_74762_e("linkDim") == world.field_73011_w.getDimension();
    }

    private static void pair(WorldServer world, EntityPlayerMP player, Block block,
                             BlockPos first, BlockPos second) {
        Item item = Item.func_150898_a(block);
        PackFactory.check(item instanceof BlockMirrorItem, "Native mirror item is not registered");
        ItemStack[] inventory = new ItemStack[36];
        for (int slot = 0; slot < inventory.length; slot++) {
            inventory[slot] = player.field_71071_by.func_70301_a(slot).func_77946_l();
        }
        boolean creative = player.field_71075_bZ.field_75098_d;
        boolean sneaking = player.func_70093_af();
        try {
            player.field_71075_bZ.field_75098_d = false;
            player.func_70095_a(false);
            int spare = player.field_71071_by.field_70461_c == 0 ? 1 : 0;
            player.field_71071_by.func_70299_a(spare, ItemStack.field_190927_a);
            world.func_180501_a(first.func_177977_b(), Blocks.field_150348_b.func_176223_P(), 3);
            world.func_180501_a(second.func_177977_b(), Blocks.field_150348_b.func_176223_P(), 3);
            player.func_184611_a(EnumHand.MAIN_HAND, new ItemStack(block));
            item.func_180614_a(player, world, first.func_177977_b(), EnumHand.MAIN_HAND,
                    EnumFacing.UP, 0.5F, 1, 0.5F);
            PackFactory.check(world.func_180495_p(first).func_177230_c() == block
                    && player.func_184586_b(EnumHand.MAIN_HAND).func_190926_b(), "First mirror placement did not consume its item");
            player.func_184611_a(EnumHand.MAIN_HAND, new ItemStack(block));
            item.onItemUseFirst(player, world, first, EnumFacing.UP, 0.5F, 0.5F, 0.5F, EnumHand.MAIN_HAND);
            PackFactory.check(player.func_184586_b(EnumHand.MAIN_HAND).func_190926_b(), "Mirror linking did not consume the unlinked item");
            ItemStack linked = ItemStack.field_190927_a;
            for (int slot = 0; slot < inventory.length; slot++) {
                ItemStack candidate = player.field_71071_by.func_70301_a(slot);
                if (!linksTo(candidate, block, world, first)) continue;
                PackFactory.check(linked.func_190926_b(), "Multiple mirror items unexpectedly link to the test endpoint");
                linked = player.field_71071_by.func_70304_b(slot);
            }
            PackFactory.check(!linked.func_190926_b() && linked.func_190916_E() == 1,
                    "Native mirror interaction did not create one linked placement item");
            player.func_184611_a(EnumHand.MAIN_HAND, linked);
            item.func_180614_a(player, world, second.func_177977_b(), EnumHand.MAIN_HAND,
                    EnumFacing.UP, 0.5F, 1, 0.5F);
            PackFactory.check(world.func_180495_p(second).func_177230_c() == block
                    && player.func_184586_b(EnumHand.MAIN_HAND).func_190926_b(), "Second mirror placement did not consume its linked item");
        } finally {
            for (int slot = 0; slot < inventory.length; slot++) {
                player.field_71071_by.func_70299_a(slot, inventory[slot]);
            }
            player.field_71075_bZ.field_75098_d = creative;
            player.func_70095_a(sneaking);
        }
    }

    private static boolean linked(TileMirror mirror, BlockPos target, int dimension) {
        return mirror != null && mirror.linked && mirror.linkX == target.func_177958_n()
                && mirror.linkY == target.func_177956_o() && mirror.linkZ == target.func_177952_p()
                && mirror.linkDim == dimension && mirror.isLinkValid();
    }

    private static boolean linked(TileMirrorEssentia mirror, BlockPos target, int dimension) {
        return mirror != null && mirror.linked && mirror.linkX == target.func_177958_n()
                && mirror.linkY == target.func_177956_o() && mirror.linkZ == target.func_177952_p()
                && mirror.linkDim == dimension && mirror.isLinkValid();
    }

    private static final class ItemMirrors extends MachineTrial {
        private static final int COUNT = 16;
        private BlockPos destination;
        private TileMirror sourceMirror, destinationMirror;
        private EntityItem input;
        private ItemStack payload;
        private int received;

        ItemMirrors(BlockPos at) { super("thaumcraft:item_mirror", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (BlocksTC.mirror == null) return "UNTESTED item mirror is absent from the runtime block registry";
                destination = base.func_177982_a(48, 0, 0);
                pair(world, player, BlocksTC.mirror, base, destination);
                sourceMirror = (TileMirror) world.func_175625_s(base);
                destinationMirror = (TileMirror) world.func_175625_s(destination);
                int dimension = world.field_73011_w.getDimension();
                if (!linked(sourceMirror, destination, dimension) || !linked(destinationMirror, base, dimension)) {
                    return "FAIL native placement did not establish reciprocal item-mirror links";
                }
                payload = new ItemStack(Items.field_151166_bC, COUNT);
                payload.func_151001_c("QA mirror payload " + base);
                input = new EntityItem(world, base.func_177958_n() + 0.5, base.func_177956_o() + 0.5,
                        base.func_177952_p() + 0.5, payload.func_77946_l());
                input.field_70159_w = input.field_70181_x = input.field_70179_y = 0;
                input.field_71088_bW = 0;
                if (!world.func_72838_d(input)) return "FAIL item-mirror payload spawn refused";
                return null;
            }
            for (EntityItem entity : world.func_72872_a(EntityItem.class, new AxisAlignedBB(destination).func_186662_g(3))) {
                ItemStack stack = entity.func_92059_d();
                if (entity.field_70128_L || stack.func_77973_b() != payload.func_77973_b()
                        || !payload.func_77978_p().equals(stack.func_77978_p())) continue;
                received += stack.func_190916_E();
                entity.func_70106_y();
            }
            if (received > COUNT) return "FAIL item mirrors duplicated the uniquely tagged payload, received=" + received;
            if (received == COUNT && input.field_70128_L) {
                return "PASS native pairing consumed two mirror items; physical item collision consumed " + COUNT
                        + " tagged source items and normal remote mirror ticks ejected exactly " + received + " matching items across 48 blocks";
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL item mirror timed out, sourceEntityAlive=" + (input != null && !input.field_70128_L)
                    + " received=" + received + " sourceLinked=" + (sourceMirror != null && sourceMirror.linked)
                    + " destinationLinked=" + (destinationMirror != null && destinationMirror.linked);
        }
    }

    private static final class EssentiaMirrors extends MachineTrial {
        private static final int COUNT = 32;
        private TileJarFillable source, destination;
        private TileMirrorEssentia nearMirror, farMirror;
        private boolean observedTransfer;

        EssentiaMirrors(BlockPos at) { super("thaumcraft:essentia_mirror", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (BlocksTC.mirrorEssentia == null || BlocksTC.essentiaTransportOutput == null) {
                    return "UNTESTED essentia mirror or emptying transfuser is absent from the runtime block registry";
                }
                BlockPos near = base.func_177982_a(0, 3, 0), far = near.func_177982_a(48, 0, 0);
                pair(world, player, BlocksTC.mirrorEssentia, far, near);
                nearMirror = (TileMirrorEssentia) world.func_175625_s(near);
                farMirror = (TileMirrorEssentia) world.func_175625_s(far);
                int dimension = world.field_73011_w.getDimension();
                if (!linked(nearMirror, far, dimension) || !linked(farMirror, near, dimension)) {
                    return "FAIL native placement did not establish reciprocal essentia-mirror links";
                }
                BlockPos sourcePos = far.func_177981_b(3), sinkPos = base.func_177977_b();
                world.func_180501_a(sourcePos, BlocksTC.jarNormal.func_176223_P(), 3);
                world.func_180501_a(sinkPos, BlocksTC.jarNormal.func_176223_P(), 3);
                source = (TileJarFillable) world.func_175625_s(sourcePos);
                destination = (TileJarFillable) world.func_175625_s(sinkPos);
                if (source.addToContainer(Aspect.AIR, COUNT) != 0 || destination.amount != 0) {
                    return "FAIL source essentia fixture was rejected or destination did not begin empty";
                }
                ItemStack label = new ItemStack(ItemsTC.label, 1, 1);
                ((IEssentiaContainerItem) ItemsTC.label).setAspects(label, new AspectList().add(Aspect.AIR, 1));
                ItemStack held = player.func_184586_b(EnumHand.MAIN_HAND);
                try {
                    player.func_184611_a(EnumHand.MAIN_HAND, label);
                    ItemsTC.label.onItemUseFirst(player, world, sinkPos, EnumFacing.NORTH,
                            0.5F, 0.5F, 0.5F, EnumHand.MAIN_HAND);
                    if (!label.func_190926_b() || destination.aspectFilter != Aspect.AIR || destination.amount != 0) {
                        return "FAIL native label interaction did not configure the empty destination jar";
                    }
                } finally {
                    player.func_184611_a(EnumHand.MAIN_HAND, held);
                }
                world.func_180501_a(base, BlocksTC.essentiaTransportOutput.func_176223_P()
                        .func_177226_a(IBlockFacing.FACING, EnumFacing.UP), 3);
                TileEntity transfuser = world.func_175625_s(base);
                if (!(transfuser instanceof TileEssentiaOutput)) return "FAIL emptying transfuser tile is missing";
                if (sourcePos.func_177951_i(base) <= 16 * 16) return "FAIL remote source is within the transfuser's direct scan range";
                return null;
            }
            if (source.amount < 0 || destination.amount > COUNT || source.amount + destination.amount != COUNT) {
                return "FAIL essentia mirror transfer lost or duplicated material, source=" + source.amount + " destination=" + destination.amount;
            }
            observedTransfer |= source.amount > 0 && source.amount < COUNT && destination.amount > 0;
            if (source.amount == 0 && destination.amount == COUNT) {
                if (!observedTransfer || destination.aspect != Aspect.AIR) return "FAIL missing gradual transfer or wrong destination essentia";
                return "PASS native mirror pairing and consumed jar label; normal emptying-transfuser ticks moved " + COUNT
                        + " Aer through paired mirrors from a source beyond its scan range into the initially empty jar, source=0 destination="
                        + destination.amount;
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL essentia mirror timed out, source=" + (source == null ? -1 : source.amount)
                    + " destination=" + (destination == null ? -1 : destination.amount)
                    + " nearLinked=" + (nearMirror != null && nearMirror.linked)
                    + " farLinked=" + (farMirror != null && farMirror.linked);
        }
    }
}
