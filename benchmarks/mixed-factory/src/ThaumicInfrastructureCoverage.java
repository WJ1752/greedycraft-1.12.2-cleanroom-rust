package qa.flow;

import com.verdantartifice.thaumicwonders.common.blocks.BlocksTW;
import com.verdantartifice.thaumicwonders.common.blocks.devices.ItemBlockPortalGenerator;
import com.verdantartifice.thaumicwonders.common.entities.EntityVoidPortal;
import com.verdantartifice.thaumicwonders.common.tiles.devices.TilePortalAnchor;
import com.verdantartifice.thaumicwonders.common.tiles.devices.TilePortalGenerator;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import thaumcraft.api.blocks.BlocksTC;
import thecodex6824.thaumicaugmentation.api.TABlocks;
import thecodex6824.thaumicaugmentation.api.TAItems;
import thecodex6824.thaumicaugmentation.api.block.property.IDirectionalBlock;
import thecodex6824.thaumicaugmentation.api.block.property.IEnabledBlock;
import thecodex6824.thaumicaugmentation.api.impetus.CapabilityImpetusStorage;
import thecodex6824.thaumicaugmentation.api.impetus.IImpetusStorage;
import thecodex6824.thaumicaugmentation.api.impetus.node.CapabilityImpetusNode;
import thecodex6824.thaumicaugmentation.api.impetus.node.IImpetusNode;
import thecodex6824.thaumicaugmentation.common.tile.TileImpetusMatrix;

final class ThaumicInfrastructureCoverage {
    static final String GROUP = "thaumic-infrastructure";
    private static final List<MachineTrial> active = new ArrayList<>();
    private static final EnumHand HAND = EnumHand.MAIN_HAND;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            active.clear();
            active.add(new ImpetusGate(origin.func_177982_a(-32, 16, -16)));
            active.add(new PortalAnchor(origin.func_177982_a(16, 16, 16)));
            active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
        }
        boolean complete = MachineTrial.update(active, world, player, tick, 600, record);
        if (complete) {
            for (MachineTrial trial : active) {
                if (trial instanceof PortalAnchor) ((PortalAnchor) trial).cleanup(world);
            }
        }
        return complete;
    }

    private static final class PlayerState implements AutoCloseable {
        private final EntityPlayerMP player;
        private final ItemStack[] inventory = new ItemStack[36];
        private final NBTTagCompound abilities = new NBTTagCompound();
        private final GameType mode;
        private final boolean sneaking;

        PlayerState(EntityPlayerMP player) {
            this.player = player;
            mode = player.field_71134_c.func_73081_b();
            sneaking = player.func_70093_af();
            player.field_71075_bZ.func_75091_a(abilities);
            for (int slot = 0; slot < inventory.length; slot++) {
                inventory[slot] = player.field_71071_by.func_70301_a(slot).func_77946_l();
            }
            player.field_71134_c.func_73076_a(GameType.SURVIVAL);
            player.func_70095_a(false);
        }

        @Override public void close() {
            player.field_71134_c.func_73076_a(mode);
            player.field_71075_bZ.func_75095_b(abilities);
            player.func_70095_a(sneaking);
            for (int slot = 0; slot < inventory.length; slot++) {
                player.field_71071_by.func_70299_a(slot, inventory[slot]);
            }
            player.func_71016_p();
        }
    }

    private static IImpetusNode node(WorldServer world, BlockPos at) {
        return PackFactory.cap(world, at, CapabilityImpetusNode.IMPETUS_NODE, null);
    }

    private static void link(WorldServer world, EntityPlayerMP player, BlockPos source, BlockPos sink) {
        try (PlayerState state = new PlayerState(player)) {
            player.func_184611_a(HAND, new ItemStack(TAItems.IMPETUS_LINKER));
            player.func_70095_a(true);
            TAItems.IMPETUS_LINKER.onItemUseFirst(player, world, source, EnumFacing.UP, 0.5F, 0.5F, 0.5F, HAND);
            player.func_70095_a(false);
            TAItems.IMPETUS_LINKER.onItemUseFirst(player, world, sink, EnumFacing.UP, 0.5F, 0.5F, 0.5F, HAND);
            PackFactory.check(node(world, sink).hasInput(node(world, source))
                    && node(world, source).hasOutput(node(world, sink)), "Native impetus linker did not connect the selected endpoints");
        }
    }

    private static final class ImpetusGate extends MachineTrial {
        private IImpetusStorage source;
        private IEnergyStorage generator;
        private long initialEnergy, firstSpent;
        private int extracted;
        private boolean reopened;

        ImpetusGate(BlockPos at) { super("thaumicaugmentation:impetus_gate_matrix_generator", at); }

        private BlockPos gate() { return base.func_177982_a(6, 0, 0); }
        private BlockPos power() { return gate().func_177982_a(0, 0, 1); }

        private void checkConservation() {
            long spent = initialEnergy - source.getEnergyStored();
            PackFactory.check(spent >= 0 && spent * 1500L == generator.getEnergyStored() + extracted,
                    "Native impetus to FE conservation failed, spent=" + spent
                            + " storedFE=" + generator.getEnergyStored() + " extractedFE=" + extracted);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            BlockPos relay = base.func_177982_a(12, 0, 0);
            BlockPos output = base.func_177982_a(18, 0, 0);
            if (tick == 0) {
                PackFactory.check(TABlocks.IMPETUS_MATRIX.getRegistryName() != null
                        && TABlocks.IMPETUS_GATE.getRegistryName() != null
                        && TABlocks.IMPETUS_GENERATOR.getRegistryName() != null,
                        "Impetus matrix, gate or generator is not registered");
                world.func_180501_a(base.func_177977_b(), TABlocks.IMPETUS_MATRIX_BASE.func_176223_P(), 3);
                world.func_180501_a(base, TABlocks.IMPETUS_MATRIX.func_176223_P(), 3);
                world.func_180501_a(base.func_177984_a(), TABlocks.IMPETUS_MATRIX_BASE.func_176223_P(), 3);
                for (int x = -2; x <= 2; x += 4) {
                    for (int z = -2; z <= 2; z += 4) {
                        world.func_180501_a(base.func_177982_a(x, -2, z), Blocks.field_150348_b.func_176223_P(), 3);
                        world.func_180501_a(base.func_177982_a(x, -1, z), BlocksTC.candles.get(EnumDyeColor.WHITE).func_176223_P(), 3);
                    }
                }
                world.func_180501_a(gate().func_177977_b(), Blocks.field_150348_b.func_176223_P(), 3);
                world.func_180501_a(gate(), TABlocks.IMPETUS_GATE.func_176223_P()
                        .func_177226_a(IDirectionalBlock.DIRECTION, EnumFacing.DOWN), 3);
                world.func_180501_a(relay.func_177977_b(), Blocks.field_150348_b.func_176223_P(), 3);
                world.func_180501_a(relay, TABlocks.IMPETUS_RELAY.func_176223_P()
                        .func_177226_a(IDirectionalBlock.DIRECTION, EnumFacing.DOWN), 3);
                world.func_180501_a(output, TABlocks.IMPETUS_GENERATOR.func_176223_P()
                        .func_177226_a(IEnabledBlock.ENABLED, true)
                        .func_177226_a(IDirectionalBlock.DIRECTION, EnumFacing.EAST), 3);
                world.func_180501_a(power(), PackFactory.block("minecraft:redstone_block").func_176223_P(), 3);
                try (PlayerState state = new PlayerState(player)) {
                    player.func_184611_a(HAND, new ItemStack(TAItems.MATERIAL, 1, 3));
                    IBlockState cap = world.func_180495_p(base.func_177984_a());
                    cap.func_177230_c().func_180639_a(world, base.func_177984_a(), cap, player,
                            HAND, EnumFacing.EAST, 1, 0.5F, 0.5F);
                    PackFactory.check(player.func_184586_b(HAND).func_190926_b(), "Native matrix cell installation did not consume its item");
                }
                TileEntity matrix = world.func_175625_s(base);
                PackFactory.check(matrix instanceof TileImpetusMatrix
                        && ((TileImpetusMatrix) matrix).getTotalCells() == 1, "Native matrix does not expose exactly one installed cell");
                source = PackFactory.cap(world, base, CapabilityImpetusStorage.IMPETUS_STORAGE, null);
                generator = PackFactory.cap(world, output, CapabilityEnergy.ENERGY, EnumFacing.EAST);
                PackFactory.check(source.getEnergyStored() == 0 && generator.getEnergyStored() == 0,
                        "Impetus source or FE output was not initially empty");
                return null;
            }
            if (tick == 20) {
                link(world, player, base, gate());
                link(world, player, gate(), relay);
                link(world, player, relay, output);
                initialEnergy = source.receiveEnergy(64, false);
                PackFactory.check(initialEnergy == 64 && source.getEnergyStored() == initialEnergy,
                        "Native input storage did not accept exactly 64 impetus");
            }
            if (tick == 80) {
                PackFactory.check(world.func_175687_A(gate()) > 0 && generator.getEnergyStored() == 0
                        && source.getEnergyStored() == initialEnergy, "Powered native impetus gate leaked energy");
                world.func_175698_g(power());
            }
            if (tick == 120) {
                checkConservation();
                firstSpent = initialEnergy - source.getEnergyStored();
                PackFactory.check(generator.getEnergyStored() >= 1500 && firstSpent > 0,
                        "Unpowered native gate and relay did not supply the FE generator");
                world.func_180501_a(power(), PackFactory.block("minecraft:redstone_block").func_176223_P(), 3);
            }
            if (tick >= 120 && tick <= 220) extracted += generator.extractEnergy(30, false);
            if (tick == 220) {
                checkConservation();
                PackFactory.check(initialEnergy - source.getEnergyStored() == firstSpent
                        && generator.getEnergyStored() == 0 && extracted > 0,
                        "Reclosing the native gate did not stop generation while FE was extracted");
                world.func_175698_g(power());
                reopened = true;
            }
            if (!reopened || generator.getEnergyStored() < 1500) return null;
            checkConservation();
            long spent = initialEnergy - source.getEnergyStored();
            PackFactory.check(spent > firstSpent && node(world, output).getNumInputs() == 1,
                    "Reopened impetus network did not resume a linked transaction");
            world.func_180501_a(power(), PackFactory.block("minecraft:redstone_block").func_176223_P(), 3);
            return "PASS native installed matrix cell and linker routed impetus through gate and relay, powered gate stopped twice, spent="
                    + spent + " impetus storedFE=" + generator.getEnergyStored() + " extractedFE=" + extracted;
        }

        @Override String timeout() {
            return "FAIL native impetus network timed out, source=" + (source == null ? -1 : source.getEnergyStored())
                    + " FE=" + (generator == null ? -1 : generator.getEnergyStored()) + " extracted=" + extracted;
        }
    }

    private static final class PortalAnchor extends MachineTrial {
        private TilePortalGenerator generator;
        private EntityVoidPortal portal;
        private boolean rejectedMissingAnchor;

        PortalAnchor(BlockPos at) { super("thaumicwonders:portal_anchor_transport", at); }
        private BlockPos anchor() { return base.func_177982_a(24, 0, 0); }

        void cleanup(WorldServer world) {
            if (generator != null) generator.despawnPortal(false);
            world.func_175698_g(base);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                Item item = Item.func_150898_a(BlocksTW.PORTAL_GENERATOR);
                PackFactory.check(item instanceof ItemBlockPortalGenerator && BlocksTW.PORTAL_ANCHOR.getRegistryName() != null,
                        "Native portal generator item or anchor is not registered");
                world.func_180501_a(base.func_177977_b(), Blocks.field_150348_b.func_176223_P(), 3);
                world.func_180501_a(anchor().func_177977_b(), Blocks.field_150348_b.func_176223_P(), 3);
                world.func_180501_a(anchor(), BlocksTW.PORTAL_ANCHOR.func_176223_P(), 3);
                PackFactory.check(world.func_175625_s(anchor()) instanceof TilePortalAnchor, "Native portal anchor tile is missing");
                try (PlayerState state = new PlayerState(player)) {
                    int spare = player.field_71071_by.field_70461_c == 0 ? 1 : 0;
                    player.field_71071_by.func_70299_a(spare, ItemStack.field_190927_a);
                    player.func_184611_a(HAND, new ItemStack(item));
                    item.onItemUseFirst(player, world, anchor(), EnumFacing.UP, 0.5F, 0.5F, 0.5F, HAND);
                    PackFactory.check(player.func_184586_b(HAND).func_190926_b(), "Native portal linking did not consume its input item");
                    ItemStack linked = ItemStack.field_190927_a;
                    for (int slot = 0; slot < 36; slot++) {
                        ItemStack candidate = player.field_71071_by.func_70301_a(slot);
                        if (candidate.func_77973_b() != item || !candidate.func_77942_o()) continue;
                        NBTTagCompound tag = candidate.func_77978_p();
                        if (tag.func_74762_e("linkX") != anchor().func_177958_n()
                                || tag.func_74762_e("linkY") != anchor().func_177956_o()
                                || tag.func_74762_e("linkZ") != anchor().func_177952_p()
                                || tag.func_74762_e("linkDim") != world.field_73011_w.getDimension()) continue;
                        PackFactory.check(linked.func_190926_b(), "Multiple native portal placement items matched the new link");
                        linked = player.field_71071_by.func_70304_b(slot);
                    }
                    PackFactory.check(!linked.func_190926_b() && linked.func_190916_E() == 1, "Native anchor interaction did not return one linked generator item");
                    player.func_184611_a(HAND, linked);
                    item.func_180614_a(player, world, base.func_177977_b(), HAND, EnumFacing.UP, 0.5F, 1, 0.5F);
                    PackFactory.check(player.func_184586_b(HAND).func_190926_b()
                            && world.func_175625_s(base) instanceof TilePortalGenerator,
                            "Native linked portal placement did not consume its item and create the generator");
                }
                generator = (TilePortalGenerator) world.func_175625_s(base);
                return null;
            }
            if (tick == 20) {
                List<EntityVoidPortal> portals = world.func_72872_a(EntityVoidPortal.class, new AxisAlignedBB(base).func_186662_g(4));
                PackFactory.check(portals.size() == 1, "Native generator did not maintain exactly one portal");
                portal = portals.get(0);
                PackFactory.check(portal.getLinkX() == anchor().func_177958_n()
                        && portal.getLinkY() == anchor().func_177956_o()
                        && portal.getLinkZ() == anchor().func_177952_p()
                        && portal.getLinkDim() == world.field_73011_w.getDimension(), "Native portal lost its anchor link");
                world.func_175698_g(anchor());
                double x = player.field_70165_t, y = player.field_70163_u, z = player.field_70161_v;
                try (PlayerState state = new PlayerState(player)) {
                    player.func_70634_a(base.func_177958_n() + 0.5, base.func_177956_o() + 1, base.func_177952_p() + 2.5);
                    double nearX = player.field_70165_t, nearY = player.field_70163_u, nearZ = player.field_70161_v;
                    portal.func_184230_a(player, HAND);
                    PackFactory.check(player.func_70092_e(nearX, nearY, nearZ) < 0.0001,
                            "Portal transported the player without a destination anchor");
                    rejectedMissingAnchor = true;
                } finally {
                    player.func_70634_a(x, y, z);
                    world.func_180501_a(anchor(), BlocksTW.PORTAL_ANCHOR.func_176223_P(), 3);
                }
            }
            if (tick != 26) return null;
            double x = player.field_70165_t, y = player.field_70163_u, z = player.field_70161_v;
            try (PlayerState state = new PlayerState(player)) {
                PackFactory.check(rejectedMissingAnchor && !portal.field_70128_L, "Portal did not survive native missing-anchor rejection");
                player.func_70634_a(base.func_177958_n() + 0.5, base.func_177956_o() + 1, base.func_177952_p() + 2.5);
                portal.func_184230_a(player, HAND);
                PackFactory.check(player.field_71093_bK == world.field_73011_w.getDimension()
                        && player.func_70092_e(anchor().func_177958_n() + 0.5,
                                anchor().func_177956_o() + 1, anchor().func_177952_p() + 0.5) < 0.0001,
                        "Native portal interaction did not transport the player to the restored anchor");
                return "PASS native generator item linked to anchor, consumed on placement, maintained portal, rejected missing anchor and transported player to the restored destination";
            } finally {
                player.func_70634_a(x, y, z);
                cleanup(world);
            }
        }
    }
}
