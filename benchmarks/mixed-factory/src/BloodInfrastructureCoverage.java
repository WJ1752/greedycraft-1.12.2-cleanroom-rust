package qa.flow;

import WayofTime.bloodmagic.altar.AltarTier;
import WayofTime.bloodmagic.api.impl.BloodMagicAPI;
import WayofTime.bloodmagic.api.impl.recipe.RecipeBloodAltar;
import WayofTime.bloodmagic.core.RegistrarBloodMagicBlocks;
import WayofTime.bloodmagic.core.RegistrarBloodMagicItems;
import WayofTime.bloodmagic.core.data.SoulNetwork;
import WayofTime.bloodmagic.demonAura.WorldDemonWillHandler;
import WayofTime.bloodmagic.incense.IncenseAltarHandler;
import WayofTime.bloodmagic.incense.IncenseTranquilityRegistry;
import WayofTime.bloodmagic.incense.TranquilityStack;
import WayofTime.bloodmagic.orb.IBloodOrb;
import WayofTime.bloodmagic.soul.EnumDemonWillType;
import WayofTime.bloodmagic.soul.IDemonWillGem;
import WayofTime.bloodmagic.tile.TileAltar;
import WayofTime.bloodmagic.tile.TileDemonCrucible;
import WayofTime.bloodmagic.tile.TileDemonPylon;
import WayofTime.bloodmagic.tile.TileIncenseAltar;
import WayofTime.bloodmagic.util.helper.BindableHelper;
import WayofTime.bloodmagic.util.helper.IncenseHelper;
import WayofTime.bloodmagic.util.helper.NetworkHelper;
import WayofTime.bloodmagic.util.helper.PlayerSacrificeHelper;
import arcaratus.bloodarsenal.ConfigHandler;
import arcaratus.bloodarsenal.block.BlockAltareAenigmatica;
import arcaratus.bloodarsenal.core.RegistrarBloodArsenalBlocks;
import arcaratus.bloodarsenal.tile.TileAltareAenigmatica;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

final class BloodInfrastructureCoverage {
    static final String GROUP = "blood-infrastructure";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        boolean keepFixtures = false;
        try {
            if (tick == 0) {
                active.clear();
                active.add(new IncensePath(origin));
                active.add(new PylonTransfer(origin.func_177982_a(48, 0, 32)));
                active.add(new Aenigmatica(origin.func_177982_a(-32, 0, 32)));
                active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
            }
            boolean complete = MachineTrial.update(active, world, player, tick, 1800, record);
            keepFixtures = !complete;
            return complete;
        } finally {
            if (!keepFixtures) {
                for (MachineTrial test : active) {
                    if (test instanceof IncensePath) ((IncensePath) test).cleanup(player);
                    if (test instanceof Aenigmatica) ((Aenigmatica) test).cleanup();
                }
            }
        }
    }

    private static boolean registered(Block block) {
        return block != null && block.getRegistryName() != null
                && ForgeRegistries.BLOCKS.getValue(block.getRegistryName()) == block;
    }

    private static final class IncensePath extends MachineTrial {
        private TileIncenseAltar altar;
        private int repairedAt = -1, natureBlocks;
        private double baseline, oldIncense, oldMaximum, oldX, oldY, oldZ;
        private float oldYaw, oldPitch;
        private boolean saved, hadIncense, hadMaximum;

        IncensePath(BlockPos at) { super("bloodmagic:incense_path_tranquility", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (!registered(RegistrarBloodMagicBlocks.INCENSE_ALTAR) || !registered(RegistrarBloodMagicBlocks.PATH)) {
                    return "UNTESTED native incense altar or path is not registered";
                }
                oldX = player.field_70165_t;
                oldY = player.field_70163_u;
                oldZ = player.field_70161_v;
                oldYaw = player.field_70177_z;
                oldPitch = player.field_70125_A;
                NBTTagCompound data = player.getEntityData();
                hadIncense = data.func_74764_b("BM:CurrentIncense");
                hadMaximum = data.func_74764_b("BM:MaxIncenseFromLastAltar");
                oldIncense = PlayerSacrificeHelper.getPlayerIncense(player);
                oldMaximum = IncenseHelper.getMaxIncense(player);
                saved = true;
                PlayerSacrificeHelper.setPlayerIncense(player, 0);
                IncenseHelper.setMaxIncense(player, 0);
                if (PlayerSacrificeHelper.getPlayerIncense(player) != 0) return "FAIL incense charge fixture did not start empty";
                for (int x = -5; x <= 5; x++) {
                    for (int z = -5; z <= 5; z++) {
                        world.func_180501_a(base.func_177982_a(x, -1, z), Blocks.field_150348_b.func_176223_P(), 3);
                    }
                }
                world.func_180501_a(base, RegistrarBloodMagicBlocks.INCENSE_ALTAR.func_176223_P(), 3);
                altar = (TileIncenseAltar) world.func_175625_s(base);
                if (altar == null) return "FAIL registered incense block did not create its native tile";
                IBlockState[] candidates = {Blocks.field_150364_r.func_176223_P(), Blocks.field_150349_c.func_176223_P(),
                        Blocks.field_150354_m.func_176223_P(), Blocks.field_150346_d.func_176223_P()};
                List<IBlockState> nature = new ArrayList<>();
                for (IBlockState candidate : candidates) {
                    TranquilityStack entry = IncenseTranquilityRegistry.getTranquilityOfBlock(world, base, candidate.func_177230_c(), candidate);
                    if (entry != null && entry.value > 0) nature.add(candidate);
                }
                if (nature.isEmpty()) return "UNTESTED no registered positive tranquility handler accepted the native nature fixtures";
                for (int x = -2; x <= 2; x++) {
                    for (int z = -2; z <= 2; z++) {
                        if (Math.abs(x) != 2 && Math.abs(z) != 2) continue;
                        for (int y = 1; y <= 2; y++) {
                            world.func_180501_a(base.func_177982_a(x, y, z), nature.get(natureBlocks++ % nature.size()), 3);
                        }
                    }
                }
                if (IncenseAltarHandler.getMaxIncenseBonusFromComponents(world, base) <= 0.2) {
                    return "UNTESTED runtime incense component requirements cap this native fixture at the no-road bonus";
                }
                player.field_71135_a.func_147364_a(base.func_177958_n() + 0.5, base.func_177956_o() + 1.5,
                        base.func_177952_p() + 0.5, oldYaw, oldPitch);
            }
            if (repairedAt < 0) {
                if (tick < 220) return null;
                baseline = altar.incenseAddition;
                if (altar.roadDistance != 0 || baseline < 0 || baseline > 0.200001
                        || PlayerSacrificeHelper.getPlayerIncense(player) > 0.200001) {
                    return "FAIL incomplete incense paths produced an unexpected bonus, roads=" + altar.roadDistance
                            + " bonus=" + baseline + " charge=" + PlayerSacrificeHelper.getPlayerIncense(player);
                }
                IBlockState road = RegistrarBloodMagicBlocks.PATH.func_176203_a(0);
                for (EnumFacing side : EnumFacing.field_176754_o) {
                    for (int offset = -1; offset <= 1; offset++) {
                        world.func_180501_a(base.func_177967_a(side, 2).func_177967_a(side.func_176746_e(), offset), road, 3);
                    }
                }
                repairedAt = tick;
                return null;
            }
            double charge = PlayerSacrificeHelper.getPlayerIncense(player);
            if (tick - repairedAt >= 220 && altar.roadDistance >= 1 && altar.tranquility > 0
                    && altar.incenseAddition > baseline && charge > baseline
                    && Math.abs(charge - altar.incenseAddition) < 0.000001
                    && Math.abs(IncenseHelper.getMaxIncense(player) - charge) < 0.000001
                    && PlayerSacrificeHelper.getModifier(charge) > PlayerSacrificeHelper.getModifier(baseline)) {
                return "PASS native periodic scans found " + altar.roadDistance + " connected road layers and " + natureBlocks
                        + " nature blocks, tranquility=" + altar.tranquility + ", incense bonus " + baseline + "->" + altar.incenseAddition
                        + ", naturally charged player=" + charge + ", sacrifice modifier=" + PlayerSacrificeHelper.getModifier(charge);
            }
            return null;
        }

        void cleanup(EntityPlayerMP player) {
            if (!saved) return;
            if (altar != null) altar.func_145831_w().func_175698_g(base);
            PlayerSacrificeHelper.setPlayerIncense(player, oldIncense);
            IncenseHelper.setMaxIncense(player, oldMaximum);
            if (!hadIncense) player.getEntityData().func_82580_o("BM:CurrentIncense");
            if (!hadMaximum) player.getEntityData().func_82580_o("BM:MaxIncenseFromLastAltar");
            player.field_71135_a.func_147364_a(oldX, oldY, oldZ, oldYaw, oldPitch);
            saved = false;
        }

        @Override String timeout() {
            return "FAIL incense path timed out, repairedAt=" + repairedAt + " roads=" + (altar == null ? -1 : altar.roadDistance)
                    + " tranquility=" + (altar == null ? -1 : altar.tranquility) + " bonus=" + (altar == null ? -1 : altar.incenseAddition);
        }
    }

    private static final class PylonTransfer extends MachineTrial {
        private static final double INPUT = 128;
        private static final EnumDemonWillType TYPE = EnumDemonWillType.DEFAULT;
        private TileDemonCrucible crucible;
        private TileDemonPylon pylon;
        private IDemonWillGem gemItem;
        private BlockPos sourceAt;
        private double sourceBefore, targetBefore;
        private int placedAt = -1;

        PylonTransfer(BlockPos at) { super("bloodmagic:demon_pylon_transfer", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (!registered(RegistrarBloodMagicBlocks.DEMON_PYLON) || !registered(RegistrarBloodMagicBlocks.DEMON_CRUCIBLE)) {
                    return "UNTESTED native will pylon or crucible is not registered";
                }
                sourceAt = base.func_177982_a(16, 0, 0);
                for (EnumDemonWillType type : EnumDemonWillType.values()) {
                    if (WorldDemonWillHandler.getCurrentWill(world, base, type) > 0.000001) return "FAIL target chunk already contains " + type + " will";
                    for (EnumFacing side : EnumFacing.field_176754_o) {
                        if (WorldDemonWillHandler.getCurrentWill(world, base.func_177967_a(side, 16), type) > 0.000001) {
                            return "FAIL adjacent chunk already contains " + type + " will";
                        }
                    }
                }
                world.func_175698_g(base);
                world.func_180501_a(sourceAt, RegistrarBloodMagicBlocks.DEMON_CRUCIBLE.func_176223_P(), 3);
                crucible = (TileDemonCrucible) world.func_175625_s(sourceAt);
                if (crucible == null) return "FAIL native crucible tile missing";
                gemItem = (IDemonWillGem) RegistrarBloodMagicItems.SOUL_GEM;
                ItemStack gem = ItemStack.field_190927_a;
                for (int meta = 0; meta < 5; meta++) {
                    ItemStack candidate = new ItemStack(RegistrarBloodMagicItems.SOUL_GEM, 1, meta);
                    if (gemItem.getMaxWill(TYPE, candidate) >= INPUT) { gem = candidate; break; }
                }
                if (gem.func_190926_b()) return "UNTESTED no native soul gem can hold the will input";
                gemItem.setWill(TYPE, gem, INPUT);
                if (Math.abs(gemItem.getWill(TYPE, gem) - INPUT) > 0.000001) return "FAIL soul gem charge readback mismatch";
                crucible.func_70299_a(0, gem);
            }
            double source = WorldDemonWillHandler.getCurrentWill(world, sourceAt, TYPE);
            double target = WorldDemonWillHandler.getCurrentWill(world, base, TYPE);
            double remaining = gemItem.getWill(TYPE, crucible.func_70301_a(0));
            if (placedAt < 0) {
                if (tick < 40 || source < 32) return null;
                if (target > 0.000001 || remaining >= INPUT) return "FAIL control chunk received will without a pylon or the crucible did not consume its gem";
                sourceBefore = source;
                targetBefore = target;
                world.func_180501_a(base, RegistrarBloodMagicBlocks.DEMON_PYLON.func_176223_P(), 3);
                pylon = (TileDemonPylon) world.func_175625_s(base);
                if (pylon == null) return "FAIL registered pylon did not create its native tile";
                placedAt = tick;
                return null;
            }
            if (target >= 8 && source < sourceBefore && tick - placedAt >= 8) {
                if (remaining >= INPUT || source < 0 || target < 0 || source + target + remaining > INPUT + 0.000001
                        || world.func_175625_s(base) != pylon) return "FAIL will transfer violated the supplied gem balance or lost its pylon";
                return "PASS crucible consumed " + (INPUT - remaining) + " raw will, unconnected target stayed " + targetBefore
                        + ", native pylon naturally transferred adjacent-chunk will " + sourceBefore + "->" + source
                        + " into target=" + target + ", remaining gem=" + remaining;
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL native pylon transfer timed out, placedAt=" + placedAt + " sourceBefore=" + sourceBefore;
        }
    }

    private static final class Aenigmatica extends MachineTrial {
        private TileAltar altar;
        private TileAltareAenigmatica feeder;
        private RecipeBloodAltar recipe;
        private SoulNetwork network;
        private ItemStack input;
        private int oldEssence, oldTier, supplied, startingEssence, moveCost, maxProgress;

        Aenigmatica(BlockPos at) { super("bloodarsenal:altare_aenigmatica", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (!registered(RegistrarBloodArsenalBlocks.ALTARE_AENIGMATICA)) return "UNTESTED Blood Arsenal Altare Aenigmatica is not registered";
                world.func_180501_a(base, RegistrarBloodMagicBlocks.ALTAR.func_176223_P(), 3);
                BlockPos feederAt = base.func_177982_a(0, 0, 1);
                IBlockState feederState = RegistrarBloodArsenalBlocks.ALTARE_AENIGMATICA.func_176223_P()
                        .func_177226_a(BlockAltareAenigmatica.FACING, EnumFacing.SOUTH);
                world.func_180501_a(feederAt, feederState, 3);
                altar = (TileAltar) world.func_175625_s(base);
                feeder = (TileAltareAenigmatica) world.func_175625_s(feederAt);
                if (altar == null || feeder == null) return "FAIL linked altar fixtures did not create their registered native tiles";
                return null;
            }
            if (tick < 5) return null;
            if (recipe == null) {
                altar.checkTier();
                if (altar.getTier() != AltarTier.ONE) return "FAIL linked test altar did not initialize at tier one";
                recipe = BloodMagicAPI.INSTANCE.getRecipeRegistrar().getAltarRecipes().stream()
                        .filter(r -> r.getMinimumTier() == AltarTier.ONE && r.getSyphon() > 0 && r.getSyphon() < altar.getCapacity()
                                && r.getDrainRate() > 0 && r.getSyphon() > r.getDrainRate()
                                && !r.getOutput().func_190926_b() && !(r.getOutput().func_77973_b() instanceof IBloodOrb)
                                && r.getInput().func_193365_a().length > 0 && !r.getInput().apply(r.getOutput()))
                        .filter(r -> BloodMagicAPI.INSTANCE.getRecipeRegistrar().getBloodAltar(r.getInput().func_193365_a()[0]) == r)
                        .min(Comparator.comparingInt(RecipeBloodAltar::getSyphon).thenComparing(r -> r.getOutput().toString())).orElse(null);
                if (recipe == null) return "UNTESTED no registered bounded tier-one input-to-item altar recipe";
                input = recipe.getInput().func_193365_a()[0].func_77946_l();
                input.func_190920_e(1);
                NonNullList<ItemStack> orbs = NonNullList.func_191196_a();
                RegistrarBloodMagicItems.BLOOD_ORB.func_150895_a(CreativeTabs.field_78027_g, orbs);
                ItemStack orb = orbs.stream().filter(stack -> stack.func_77973_b() instanceof IBloodOrb
                        && ((IBloodOrb) stack.func_77973_b()).getOrb(stack) != null).findFirst().orElse(ItemStack.field_190927_a).func_77946_l();
                if (orb.func_190926_b()) return "UNTESTED no registered native blood orb prototype";
                BindableHelper.applyBinding(orb, player);
                ItemStack held = player.func_184586_b(EnumHand.MAIN_HAND);
                boolean sneaking = player.func_70093_af();
                try {
                    player.func_70095_a(false);
                    player.func_184611_a(EnumHand.MAIN_HAND, orb);
                    IBlockState block = world.func_180495_p(feeder.func_174877_v());
                    boolean accepted = block.func_177230_c().func_180639_a(world, feeder.func_174877_v(), block, player,
                            EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
                    if (!accepted || !base.equals(feeder.getAltarPos())) return "FAIL native orb interaction did not bind the feeder owner and adjacent altar";
                } finally {
                    player.func_184611_a(EnumHand.MAIN_HAND, held);
                    player.func_70095_a(sneaking);
                }
                network = NetworkHelper.getSoulNetwork(player);
                oldEssence = network.getCurrentEssence();
                oldTier = network.getOrbTier();
                startingEssence = 100000;
                network.setOrbTier(6);
                network.setCurrentEssence(startingEssence);
                moveCost = ConfigHandler.values.altareAenigmaticaMoveMultiplier;
                if (moveCost <= 0) return "UNTESTED native Altare Aenigmatica movement LP cost is disabled";
                supplied = altar.fillMainTank(altar.getCapacity());
                if (supplied <= recipe.getSyphon() || altar.getCurrentBlood() != supplied) return "FAIL blood altar input LP fill readback failed";
                feeder.func_70299_a(9, orb);
                feeder.func_70299_a(0, input.func_77946_l());
                if (!altar.func_70301_a(0).func_190926_b() || !ItemStack.func_77989_b(feeder.func_70301_a(0), input)) return "FAIL feeder input fixture readback failed";
                return null;
            }
            maxProgress = Math.max(maxProgress, altar.getProgress());
            ItemStack observed = altar.func_70301_a(0);
            ItemStack output = recipe.getOutput();
            if (observed.func_190926_b() || !ItemStack.func_179545_c(observed, output)
                    || observed.func_190916_E() != output.func_190916_E()
                    || !NBTUtil.func_181123_a(output.func_77978_p(), observed.func_77978_p(), true)) return null;
            int lifeSpent = supplied - altar.getCurrentBlood();
            int networkSpent = startingEssence - network.getCurrentEssence();
            if (maxProgress <= 0 || lifeSpent <= 0 || networkSpent != moveCost
                    || !feeder.func_70301_a(0).func_190926_b()) {
                return "FAIL output lacked real feeder input, crafting progress or LP costs, altarSpent=" + lifeSpent
                        + " networkSpent=" + networkSpent + " expectedMove=" + moveCost + " maxProgress=" + maxProgress;
            }
            return "PASS native orb owner/adjacency interaction linked Altare Aenigmatica, naturally fed " + input
                    + " and the tier-one blood altar produced " + observed + ", altar LP spent=" + lifeSpent + ", movement LP spent=" + networkSpent;
        }

        void cleanup() {
            if (network == null) return;
            network.setCurrentEssence(oldEssence);
            network.setOrbTier(oldTier);
            network = null;
        }

        @Override String timeout() {
            return "FAIL Altare Aenigmatica timed out, recipe=" + (recipe == null ? "none" : recipe.getOutput())
                    + " altar=" + (altar == null ? "none" : altar.func_70301_a(0))
                    + " feeder=" + (feeder == null ? "none" : feeder.func_70301_a(0)) + " progress=" + maxProgress;
        }
    }
}
