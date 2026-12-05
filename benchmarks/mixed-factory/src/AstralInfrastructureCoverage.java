package qa.flow;

import hellfirepvp.astralsorcery.common.base.FluidRarityRegistry;
import hellfirepvp.astralsorcery.common.base.FluidRarityRegistry.ChunkFluidEntry;
import hellfirepvp.astralsorcery.common.block.BlockBoreHead;
import hellfirepvp.astralsorcery.common.block.BlockChalice;
import hellfirepvp.astralsorcery.common.block.network.BlockCollectorCrystalBase.CollectorCrystalType;
import hellfirepvp.astralsorcery.common.constellation.ConstellationRegistry;
import hellfirepvp.astralsorcery.common.constellation.IConstellation;
import hellfirepvp.astralsorcery.common.constellation.IWeakConstellation;
import hellfirepvp.astralsorcery.common.constellation.distribution.ConstellationSkyHandler;
import hellfirepvp.astralsorcery.common.constellation.distribution.WorldSkyHandler;
import hellfirepvp.astralsorcery.common.item.ItemCraftingComponent;
import hellfirepvp.astralsorcery.common.item.block.ItemCollectorCrystal;
import hellfirepvp.astralsorcery.common.item.crystal.CrystalProperties;
import hellfirepvp.astralsorcery.common.lib.BlocksAS;
import hellfirepvp.astralsorcery.common.lib.ItemsAS;
import hellfirepvp.astralsorcery.common.lib.MultiBlockArrays;
import hellfirepvp.astralsorcery.common.starlight.IIndependentStarlightSource;
import hellfirepvp.astralsorcery.common.starlight.WorldNetworkHandler;
import hellfirepvp.astralsorcery.common.tile.TileAltar;
import hellfirepvp.astralsorcery.common.tile.TileAltar.AltarLevel;
import hellfirepvp.astralsorcery.common.tile.TileAttunementRelay;
import hellfirepvp.astralsorcery.common.tile.TileBore;
import hellfirepvp.astralsorcery.common.tile.TileChalice;
import hellfirepvp.astralsorcery.common.tile.network.TileCollectorCrystal;
import hellfirepvp.astralsorcery.common.util.nbt.NBTHelper;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

final class AstralInfrastructureCoverage {
    static final String GROUP = "astral-infrastructure";
    private static final List<MachineTrial> active = new ArrayList<>();
    private static long previousTime;
    private static String previousDaylightCycle;
    private static boolean environmentSaved;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        boolean keepEnvironment = false;
        try {
            if (tick == 0) {
                active.clear();
                active.add(new CollectorEnhancement(origin.func_177982_a(-48, 0, 0)));
                active.add(new FountainLiquid(origin));
                active.add(new CollectorRelay(origin.func_177982_a(48, 0, 0)));
                active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
                previousTime = world.func_72820_D();
                previousDaylightCycle = world.func_82736_K().func_82767_a("doDaylightCycle");
                environmentSaved = true;
                world.func_82736_K().func_82764_b("doDaylightCycle", "false");
                world.func_72877_b(Math.floorDiv(previousTime, 24000L) * 24000L + 18000L);
                world.func_72966_v();
            }
            boolean complete = MachineTrial.update(active, world, player, tick, 2400, record);
            keepEnvironment = !complete;
            return complete;
        } finally {
            if (!keepEnvironment && environmentSaved) {
                world.func_72877_b(previousTime);
                world.func_82736_K().func_82764_b("doDaylightCycle", previousDaylightCycle);
                world.func_72966_v();
                environmentSaved = false;
            }
        }
    }

    private static TileAltar shadedAltar(WorldServer world, BlockPos at) {
        world.func_180501_a(at, BlocksAS.blockAltar.func_176203_a(AltarLevel.DISCOVERY.ordinal()), 3);
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                world.func_180501_a(at.func_177982_a(x, 2, z), Blocks.field_150348_b.func_176223_P(), 3);
            }
        }
        return (TileAltar) world.func_175625_s(at);
    }

    private static NBTTagCompound nodeState(WorldServer world, BlockPos at) {
        IIndependentStarlightSource source = WorldNetworkHandler.getNetworkHandler(world).getSourceAt(at);
        if (source == null) return null;
        NBTTagCompound tag = new NBTTagCompound();
        source.writeToNBT(tag);
        return tag;
    }

    private static void link(WorldServer world, EntityPlayerMP player, BlockPos from, BlockPos to) {
        PlayerState state = new PlayerState(player);
        try {
            ItemStack tool = new ItemStack(ItemsAS.linkingTool);
            player.func_184611_a(EnumHand.MAIN_HAND, tool);
            ItemsAS.linkingTool.onRightClick(world, from, player, EnumFacing.UP, EnumHand.MAIN_HAND, tool);
            ItemsAS.linkingTool.onRightClick(world, to, player, EnumFacing.UP, EnumHand.MAIN_HAND, tool);
        } finally {
            state.restore(player);
        }
    }

    private static final class PlayerState {
        private final ItemStack held;
        private final GameType mode;
        private final boolean sneaking, invulnerable, flying, allowFlying, creative, allowEdit;

        PlayerState(EntityPlayerMP player) {
            held = player.func_184586_b(EnumHand.MAIN_HAND);
            mode = player.field_71134_c.func_73081_b();
            sneaking = player.func_70093_af();
            invulnerable = player.field_71075_bZ.field_75102_a;
            flying = player.field_71075_bZ.field_75100_b;
            allowFlying = player.field_71075_bZ.field_75101_c;
            creative = player.field_71075_bZ.field_75098_d;
            allowEdit = player.field_71075_bZ.field_75099_e;
            player.field_71134_c.func_73076_a(GameType.SURVIVAL);
            player.func_70095_a(false);
        }

        void restore(EntityPlayerMP player) {
            player.field_71134_c.func_73076_a(mode);
            player.field_71075_bZ.field_75102_a = invulnerable;
            player.field_71075_bZ.field_75100_b = flying;
            player.field_71075_bZ.field_75101_c = allowFlying;
            player.field_71075_bZ.field_75098_d = creative;
            player.field_71075_bZ.field_75099_e = allowEdit;
            player.func_184611_a(EnumHand.MAIN_HAND, held);
            player.func_70095_a(sneaking);
            player.func_71016_p();
        }
    }

    private static final class CollectorEnhancement extends MachineTrial {
        private TileCollectorCrystal collector;
        private TileAltar altar;
        private IBlockState missingBlock;
        private BlockPos missingAt, receiverAt;
        private int stage, stageAt, samples;
        private long sampleTotal;
        private double baseline, enhanced;

        CollectorEnhancement(BlockPos at) { super("astralsorcery:collector_enhancement", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                MultiBlockArrays.patternCollectorEnhancement.placeInWorld(world, base);
                missingAt = base.func_177982_a(-2, -4, -2);
                missingBlock = world.func_180495_p(missingAt);
                if (missingBlock.func_177230_c() == Blocks.field_150350_a) return "FAIL enhancement test selected an empty support";
                world.func_175698_g(missingAt);
                world.func_175698_g(base);
                receiverAt = base.func_177982_a(0, 0, 10);
                altar = shadedAltar(world, receiverAt);
                if (altar == null || altar.getStarlightStored() != 0) return "FAIL collector receiver was not a new empty native altar";
            }
            if (collector == null) {
                if (tick < 32) return null;
                WorldSkyHandler sky = ConstellationSkyHandler.getInstance().getWorldHandler(world);
                IWeakConstellation chosen = null;
                if (sky != null) {
                    for (IConstellation candidate : ConstellationRegistry.getAllConstellations()) {
                        if (candidate instanceof IWeakConstellation && sky.getActiveConstellations().contains(candidate)
                                && sky.isActive(candidate)) {
                            chosen = (IWeakConstellation) candidate;
                            break;
                        }
                    }
                }
                if (chosen == null) return "UNTESTED no weak or major constellation is active in the native sky";
                ItemStack item = new ItemStack(BlocksAS.celestialCollectorCrystal);
                CrystalProperties properties = new CrystalProperties(5, 100, 100, 0, -1);
                CrystalProperties.applyCrystalProperties(item, properties);
                ItemCollectorCrystal.setType(item, CollectorCrystalType.CELESTIAL_CRYSTAL);
                ItemCollectorCrystal.setConstellation(item, chosen);
                BlockPos support = base.func_177977_b();
                IBlockState oldSupport = world.func_180495_p(support);
                PlayerState state = new PlayerState(player);
                try {
                    world.func_180501_a(support, Blocks.field_150348_b.func_176223_P(), 3);
                    player.func_184611_a(EnumHand.MAIN_HAND, item);
                    EnumActionResult result = item.func_77973_b().func_180614_a(player, world, support,
                            EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1, 0.5F);
                    if (result != EnumActionResult.SUCCESS || !player.func_184586_b(EnumHand.MAIN_HAND).func_190926_b()) {
                        return "FAIL native collector item placement did not consume its input";
                    }
                } finally {
                    world.func_180501_a(support, oldSupport, 3);
                    state.restore(player);
                }
                collector = (TileCollectorCrystal) world.func_175625_s(base);
                if (collector == null || collector.getType() != CollectorCrystalType.CELESTIAL_CRYSTAL
                        || collector.getConstellation() != chosen || !properties.equals(collector.getCrystalProperties())
                        || !player.func_110124_au().equals(collector.getPlayerReference())) {
                    return "FAIL placed collector lost its supplied crystal, constellation or owner";
                }
                stageAt = tick;
                return null;
            }
            if (altar.doesSeeSky()) return "FAIL shaded collector receiver unexpectedly sees the sky";
            NBTTagCompound node = nodeState(world, base);
            if (node == null) return null;
            if (stage == 0) {
                if (tick - stageAt < 32 || collector.isEnhanced() || node.func_74767_n("enhanced")) return null;
                if (collector.getRequiredStructure().matches(world, base)) return "FAIL incomplete enhancement pattern matched";
                if (altar.getStarlightStored() != 0) return "FAIL isolated receiver gained starlight before the native link";
                link(world, player, base, receiverAt);
                if (!collector.getLinkedPositions().contains(receiverAt)) return "FAIL native linking tool did not link collector to altar";
                stage = 1;
                stageAt = tick;
                return null;
            }
            if (!collector.getLinkedPositions().contains(receiverAt)) return "FAIL native collector link disappeared";
            if (stage == 1) {
                if (collector.isEnhanced() || node.func_74767_n("enhanced")) return "FAIL broken support was reported enhanced";
                if (tick - stageAt >= 160) {
                    sampleTotal += altar.getStarlightStored();
                    if (++samples == 64) {
                        baseline = sampleTotal / (double) samples;
                        if (baseline <= 0 || baseline >= altar.getMaxStarlightStorage() * 0.8) {
                            return "FAIL baseline collector input was absent or saturated, mean=" + baseline;
                        }
                        world.func_180501_a(missingAt, missingBlock, 3);
                        stage = 2;
                        stageAt = tick;
                        sampleTotal = 0;
                        samples = 0;
                    }
                }
                return null;
            }
            if (stage == 2) {
                if (!collector.isEnhanced() || !node.func_74767_n("enhanced")) return null;
                if (!collector.getRequiredStructure().matches(world, base)) return "FAIL enhanced state disagreed with the native pattern";
                if (tick - stageAt >= 160) {
                    sampleTotal += altar.getStarlightStored();
                    if (++samples == 64) {
                        enhanced = sampleTotal / (double) samples;
                        if (enhanced <= baseline * 1.15 || enhanced >= altar.getMaxStarlightStorage()) {
                            return "FAIL native enhancement did not increase unsaturated receiver input, baseline="
                                    + baseline + " enhanced=" + enhanced;
                        }
                        world.func_175698_g(missingAt);
                        stage = 3;
                        stageAt = tick;
                    }
                }
                return null;
            }
            if (tick - stageAt >= 160 && !collector.isEnhanced() && !node.func_74767_n("enhanced")
                    && !collector.getRequiredStructure().matches(world, base)
                    && altar.getStarlightStored() < enhanced * 0.9) {
                world.func_180501_a(missingAt, missingBlock, 3);
                return "PASS native item placement and linking, natural structure/node enhancement increased shaded altar input from "
                        + baseline + " to " + enhanced + ", support removal disabled enhancement and reduced it to " + altar.getStarlightStored();
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL collector enhancement timed out, stage=" + stage + " enhanced="
                    + (collector != null && collector.isEnhanced()) + " baseline=" + baseline
                    + " improved=" + enhanced + " received=" + (altar == null ? -1 : altar.getStarlightStored());
        }
    }

    private static final class CollectorRelay extends MachineTrial {
        private TileAttunementRelay relay;
        private TileAltar altar;
        private IBlockState missingBlock;
        private ItemStack lens;
        private BlockPos missingAt, receiverAt;
        private boolean repaired;

        CollectorRelay(BlockPos at) { super("astralsorcery:collector_relay", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                receiverAt = base.func_177982_a(0, 0, 8);
                altar = shadedAltar(world, receiverAt);
                MultiBlockArrays.patternCollectorRelay.placeInWorld(world, base);
                relay = (TileAttunementRelay) world.func_175625_s(base);
                if (altar == null || relay == null || !relay.getRequiredStructure().matches(world, base)) {
                    return "FAIL native relay structure or altar was not placed";
                }
                if (altar.getStarlightStored() != 0) return "FAIL new relay receiver contained starlight";
                missingAt = base.func_177982_a(1, -1, 0);
                missingBlock = world.func_180495_p(missingAt);
                world.func_175698_g(missingAt);
                lens = ItemCraftingComponent.MetaType.GLASS_LENS.asStack();
                PlayerState state = new PlayerState(player);
                try {
                    player.func_184611_a(EnumHand.MAIN_HAND, lens.func_77946_l());
                    IBlockState block = world.func_180495_p(base);
                    block.func_177230_c().func_180639_a(world, base, block, player, EnumHand.MAIN_HAND,
                            EnumFacing.UP, 0.5F, 0.5F, 0.5F);
                    if (!player.func_184586_b(EnumHand.MAIN_HAND).func_190926_b()) return "FAIL relay did not consume one glass lens from the survival hand";
                } finally {
                    state.restore(player);
                }
            }
            ItemStack installed = relay.getInventoryHandler().getStackInSlot(0);
            if (installed.func_190916_E() != 1 || !ItemStack.func_77989_b(installed, lens)) return "FAIL native relay did not retain its installed glass lens";
            if (tick < 64) return null;
            if (altar.doesSeeSky()) return "FAIL shaded relay receiver unexpectedly sees the sky";
            NBTTagCompound tag = new NBTTagCompound();
            relay.writeCustomNBT(tag);
            if (!tag.func_74764_b("linked") || !receiverAt.equals(NBTHelper.readBlockPosFromNBT(tag.func_74775_l("linked")))) return null;
            if (!repaired) {
                if (tag.func_74767_n("mbState") || relay.getRequiredStructure().matches(world, base)
                        || altar.getStarlightStored() != 0) return "FAIL incomplete relay structure transmitted starlight";
                world.func_180501_a(missingAt, missingBlock, 3);
                repaired = true;
                return null;
            }
            if (tag.func_74767_n("mbState") && relay.doesSeeSky() && relay.getRequiredStructure().matches(world, base)
                    && altar.getStarlightStored() > 0) {
                return "PASS native survival interaction consumed one lens, incomplete structure transmitted zero, repaired relay auto-linked to a shaded altar and delivered "
                        + altar.getStarlightStored() + " starlight, multiplier=" + tag.func_74760_g("colMultiplier");
            }
            return null;
        }

        @Override String timeout() {
            NBTTagCompound tag = new NBTTagCompound();
            if (relay != null) relay.writeCustomNBT(tag);
            return "FAIL collector relay timed out, repaired=" + repaired + " state=" + tag
                    + " received=" + (altar == null ? -1 : altar.getStarlightStored());
        }
    }

    private static final class FountainLiquid extends MachineTrial {
        private TileBore bore;
        private TileChalice source, output;
        private ChunkFluidEntry deposit;
        private Fluid expected;
        private int initialInput, initialDeposit;
        private boolean sawProduction;

        FountainLiquid(BlockPos at) { super("astralsorcery:fountain_liquid", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                MultiBlockArrays.patternFountain.placeInWorld(world, base);
                world.func_180501_a(base, BlocksAS.blockBore.func_176223_P(), 3);
                world.func_180501_a(base.func_177977_b(), BlocksAS.blockBoreHead.func_176223_P()
                        .func_177226_a(BlockBoreHead.BORE_TYPE, TileBore.BoreType.LIQUID), 3);
                placeChalice(world, player, base.func_177984_a());
                world.func_180501_a(base.func_177982_a(5, 0, 2), Blocks.field_150348_b.func_176223_P(), 3);
                placeChalice(world, player, base.func_177982_a(5, 1, 2));
                bore = (TileBore) world.func_175625_s(base);
                source = (TileChalice) world.func_175625_s(base.func_177984_a());
                output = (TileChalice) world.func_175625_s(base.func_177982_a(5, 1, 2));
                if (bore == null || source == null || output == null || !bore.getRequiredStructure().matches(world, base)
                        || bore.getCurrentBoreType() != TileBore.BoreType.LIQUID
                        || !intactChalice(world, base.func_177984_a(), source)
                        || !intactChalice(world, base.func_177982_a(5, 1, 2), output)) {
                    return "FAIL native fountain prerequisites invalid, frame="
                            + (bore != null && bore.getRequiredStructure().matches(world, base))
                            + " head=" + (bore == null ? "none" : bore.getCurrentBoreType())
                            + " source=" + (source != null) + " output=" + (output != null);
                }
                initialInput = Math.min(12000, source.getTank().getCapacity());
                if (initialInput < 2400 || output.getTank().getFluidAmount() != 0
                        || source.getTank().fill(new FluidStack(BlocksAS.fluidLiquidStarlight, initialInput), true) != initialInput
                        || source.getTank().getFluidAmount() != initialInput) return "FAIL fountain input fixture fill or empty output readback failed";
                deposit = FluidRarityRegistry.getChunkEntry(world.func_175726_f(base));
                if (deposit == null) return "FAIL native chunk fluid registry returned no entry";
                initialDeposit = deposit.getMbRemaining();
                FluidStack available = deposit.tryDrain(1, false);
                expected = available == null || available.amount <= 0 ? FluidRegistry.WATER : available.getFluid();
                return null;
            }
            if (world.func_175625_s(base) != bore || bore.getCurrentBoreType() != TileBore.BoreType.LIQUID
                    || !intactChalice(world, base.func_177984_a(), source)
                    || !intactChalice(world, base.func_177982_a(5, 1, 2), output)) {
                return "FAIL fountain bore head or complete two-block chalice changed during native updates, head="
                        + bore.getCurrentBoreType() + " source="
                        + intactChalice(world, base.func_177984_a(), source) + " output="
                        + intactChalice(world, base.func_177982_a(5, 1, 2), output);
            }
            sawProduction |= bore.getCurrentWorkingSegment() == TileBore.OperationSegment.PRODUCTION;
            FluidStack produced = output.getTank().getFluid();
            if (produced == null || produced.amount <= 0) return null;
            NBTTagCompound tag = new NBTTagCompound();
            bore.writeCustomNBT(tag);
            int spent = initialInput - source.getTank().getFluidAmount();
            int buffered = tag.func_74762_e("mbStarlight");
            if (produced.getFluid() != expected || !sawProduction || !tag.func_74767_n("multiblockState")
                    || !tag.func_74767_n("digState") || spent <= 0 || buffered < 0 || buffered >= spent * 2
                    || !bore.getRequiredStructure().matches(world, base)) {
                return "FAIL fountain output lacked native production, matching fluid or liquid-starlight consumption, output="
                        + produced + " expected=" + expected.getName() + " spent=" + spent + " state=" + tag;
            }
            if (initialDeposit > 0 && deposit.getMbRemaining() >= initialDeposit) return "FAIL fountain did not deplete its real chunk fluid deposit";
            return "PASS native fountain and LIQUID bore head naturally prepared and produced " + produced.amount
                    + "mB " + expected.getName() + " into an initially empty chalice, liquidStarlightSpent=" + spent
                    + " buffered=" + buffered + " deposit=" + initialDeposit + "->" + deposit.getMbRemaining();
        }

        private void placeChalice(WorldServer world, EntityPlayerMP player, BlockPos at) {
            IBlockState state = BlocksAS.blockChalice.func_176223_P();
            world.func_180501_a(at, state, 3);
            BlocksAS.blockChalice.func_180633_a(world, at, state, player, new ItemStack(BlocksAS.blockChalice));
        }

        private boolean intactChalice(WorldServer world, BlockPos at, TileChalice chalice) {
            IBlockState lower = world.func_180495_p(at);
            IBlockState upper = world.func_180495_p(at.func_177984_a());
            return chalice != null && world.func_175625_s(at) == chalice
                    && lower.func_177230_c() == BlocksAS.blockChalice
                    && lower.func_177229_b(BlockChalice.ACTIVE)
                    && upper.func_177230_c() == BlocksAS.blockChalice
                    && !upper.func_177229_b(BlockChalice.ACTIVE);
        }

        @Override String timeout() {
            NBTTagCompound tag = new NBTTagCompound();
            if (bore != null) bore.writeCustomNBT(tag);
            return "FAIL liquid fountain timed out, state=" + tag + " production=" + sawProduction
                    + " source=" + (source == null ? -1 : source.getTank().getFluidAmount())
                    + " output=" + (output == null ? "none" : output.getTank().getFluid());
        }
    }
}
