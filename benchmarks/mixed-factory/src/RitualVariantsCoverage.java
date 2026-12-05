package qa.flow;

import WayofTime.bloodmagic.BloodMagic;
import WayofTime.bloodmagic.core.RegistrarBloodMagicBlocks;
import WayofTime.bloodmagic.core.RegistrarBloodMagicItems;
import WayofTime.bloodmagic.core.data.SoulNetwork;
import WayofTime.bloodmagic.ritual.Ritual;
import WayofTime.bloodmagic.ritual.RitualComponent;
import WayofTime.bloodmagic.tile.TileMasterRitualStone;
import WayofTime.bloodmagic.util.helper.BindableHelper;
import WayofTime.bloodmagic.util.helper.NetworkHelper;
import WayofTime.bloodmagic.util.helper.RitualHelper;
import arcaratus.bloodarsenal.core.RegistrarBloodArsenalItems;
import arcaratus.bloodarsenal.modifier.Modifier;
import arcaratus.bloodarsenal.modifier.ModifierHelper;
import arcaratus.bloodarsenal.modifier.ModifierTracker;
import arcaratus.bloodarsenal.modifier.StasisModifiable;
import arcaratus.bloodarsenal.ritual.RitualModifierRemove;
import com.teamdman.animus.rituals.RitualUnmaking;
import hellfirepvp.astralsorcery.common.constellation.effect.aoe.CEffectArmara;
import hellfirepvp.astralsorcery.common.item.crystal.CrystalProperties;
import hellfirepvp.astralsorcery.common.item.crystal.base.ItemTunedCrystalBase;
import hellfirepvp.astralsorcery.common.lib.BlocksAS;
import hellfirepvp.astralsorcery.common.lib.Constellations;
import hellfirepvp.astralsorcery.common.lib.ItemsAS;
import hellfirepvp.astralsorcery.common.lib.MultiBlockArrays;
import hellfirepvp.astralsorcery.common.tile.TileRitualPedestal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import org.apache.commons.lang3.tuple.Pair;

final class RitualVariantsCoverage {
    static final String GROUP = "ritual-variants";
    private static final List<MachineTrial> active = new ArrayList<>();
    private static long previousTime;
    private static String previousDaylight;
    private static SoulNetwork network;
    private static int previousLP, previousOrb;
    private static boolean saved;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        boolean keep = false;
        try {
            if (tick == 0) {
                active.clear();
                Armara armara = new Armara(origin.func_177982_a(-64, 16, 0));
                Unmaking unmaking = new Unmaking(origin.func_177982_a(0, 16, 0));
                RemoveModifier remove = new RemoveModifier(origin.func_177982_a(64, 16, 0), unmaking);
                active.add(armara);
                active.add(unmaking);
                active.add(remove);
                active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
                if (!active.contains(unmaking)) unmaking.done = true;
                previousTime = world.func_72820_D();
                previousDaylight = world.func_82736_K().func_82767_a("doDaylightCycle");
                network = NetworkHelper.getSoulNetwork(player);
                previousLP = network.getCurrentEssence();
                previousOrb = network.getOrbTier();
                saved = true;
                world.func_82736_K().func_82764_b("doDaylightCycle", "false");
                world.func_72877_b(Math.floorDiv(previousTime, 24000L) * 24000L + 18000L);
                world.func_72966_v();
            }
            boolean complete = MachineTrial.update(active, world, player, tick, 2400, record);
            keep = !complete;
            return complete;
        } finally {
            if (!keep && saved) {
                for (MachineTrial trial : active) {
                    if (trial instanceof Armara) ((Armara) trial).cleanup(player);
                    if (trial instanceof BloodTrial) ((BloodTrial) trial).cleanup(world);
                }
                network.setCurrentEssence(previousLP);
                network.setOrbTier(previousOrb);
                world.func_72877_b(previousTime);
                world.func_82736_K().func_82764_b("doDaylightCycle", previousDaylight);
                world.func_72966_v();
                saved = false;
            }
        }
    }

    private static final class Armara extends MachineTrial {
        private TileRitualPedestal pedestal;
        private final List<PotionEffect> oldEffects = new ArrayList<>();
        private final NBTTagCompound abilities = new NBTTagCompound();
        private GameType oldMode;
        private double x, y, z;
        private float yaw, pitch, health, absorption, baseline;
        private int oldImmunity;
        private boolean captured, inserted;

        Armara(BlockPos at) { super("astralsorcery:ritual_armara_resistance", at); }

        private float damage(EntityPlayerMP player) {
            player.func_70606_j(player.func_110138_aP());
            player.func_110149_m(0);
            player.field_70172_ad = 0;
            float before = player.func_110143_aJ();
            PackFactory.check(player.func_70097_a(DamageSource.field_76380_i, 8), "Armara comparison damage was rejected");
            float lost = before - player.func_110143_aJ();
            player.func_70606_j(player.func_110138_aP());
            return lost;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                PackFactory.check(CEffectArmara.enabled && Constellations.armara != null,
                        "Armara is not enabled and registered");
                x = player.field_70165_t; y = player.field_70163_u; z = player.field_70161_v;
                yaw = player.field_70177_z; pitch = player.field_70125_A;
                health = player.func_110143_aJ(); absorption = player.func_110139_bj();
                oldImmunity = player.field_70172_ad;
                oldMode = player.field_71134_c.func_73081_b();
                player.field_71075_bZ.func_75091_a(abilities);
                for (PotionEffect effect : player.func_70651_bq()) oldEffects.add(new PotionEffect(effect));
                captured = true;
                player.field_71134_c.func_73076_a(GameType.SURVIVAL);
                player.field_71075_bZ.field_75102_a = false;
                player.func_70674_bp();
                baseline = damage(player);
                PackFactory.check(baseline > 0, "Unprotected Armara comparison took no actual damage");
                MultiBlockArrays.patternRitualPedestal.placeInWorld(world, base);
                world.func_180501_a(base, BlocksAS.ritualPedestal.func_176223_P(), 3);
                pedestal = (TileRitualPedestal) world.func_175625_s(base);
                PackFactory.check(pedestal != null && pedestal.getRequiredStructure().matches(world, base),
                        "Native Armara ritual structure did not match");
                pedestal.setOwner(player.func_110124_au());
                player.field_71135_a.func_147364_a(base.func_177958_n() + 2.5, base.func_177956_o() + 1,
                        base.func_177952_p() + 0.5, yaw, pitch);
                return null;
            }
            if (!inserted) {
                if (!pedestal.hasMultiblock() || pedestal.getUpdateCache() == null) return null;
                ItemStack crystal = new ItemStack(ItemsAS.tunedRockCrystal);
                CrystalProperties.applyCrystalProperties(crystal, CrystalProperties.getMaxRockProperties());
                ItemTunedCrystalBase.applyMainConstellation(crystal, Constellations.armara);
                ItemStack held = player.func_184586_b(EnumHand.MAIN_HAND);
                boolean sneaking = player.func_70093_af();
                try {
                    player.func_70095_a(false);
                    player.func_184611_a(EnumHand.MAIN_HAND, crystal);
                    IBlockState state = world.func_180495_p(base);
                    state.func_177230_c().func_180639_a(world, base, state, player, EnumHand.MAIN_HAND,
                            EnumFacing.UP, 0.5F, 0.5F, 0.5F);
                    PackFactory.check(player.func_184586_b(EnumHand.MAIN_HAND).func_190926_b()
                            && pedestal.getCurrentPedestalCrystal().func_190916_E() == 1
                            && ItemTunedCrystalBase.getMainConstellation(pedestal.getCurrentPedestalCrystal()) == Constellations.armara,
                            "Native Armara pedestal did not accept the tuned crystal from the hand");
                    inserted = true;
                } finally {
                    player.func_184611_a(EnumHand.MAIN_HAND, held);
                    player.func_70095_a(sneaking);
                }
                return null;
            }
            if (!pedestal.isWorking() || pedestal.getRitualConstellation() != Constellations.armara
                    || !player.func_70644_a(MobEffects.field_76429_m)) return null;
            float protectedLoss = damage(player);
            PackFactory.check(protectedLoss >= 0 && protectedLoss + 0.01F < baseline,
                    "Native Armara resistance did not reduce actual damage, baseline=" + baseline + " protected=" + protectedLoss);
            return "PASS native tuned crystal and sky-powered Armara ritual granted resistance and reduced identical actual player damage from "
                    + baseline + " to " + protectedLoss + ", effectTicks=" + pedestal.getEffectWorkTick();
        }

        void cleanup(EntityPlayerMP player) {
            if (!captured) return;
            if (pedestal != null && pedestal.func_145831_w().func_175625_s(base) == pedestal) {
                pedestal.func_145831_w().func_175698_g(base);
            }
            player.func_70674_bp();
            for (PotionEffect effect : oldEffects) player.func_70690_d(new PotionEffect(effect));
            player.field_71134_c.func_73076_a(oldMode);
            player.field_71075_bZ.func_75095_b(abilities);
            player.func_70606_j(health);
            player.func_110149_m(absorption);
            player.field_70172_ad = oldImmunity;
            player.field_71135_a.func_147364_a(x, y, z, yaw, pitch);
            player.func_71016_p();
            captured = false;
        }

        @Override String timeout() {
            return "FAIL Armara resistance did not complete, inserted=" + inserted + " working="
                    + (pedestal != null && pedestal.isWorking()) + " baseline=" + baseline;
        }
    }

    private abstract static class BloodTrial extends MachineTrial {
        TileMasterRitualStone master;
        Ritual ritual;
        int afterActivation, activationSpent;
        boolean initialized;

        BloodTrial(String id, BlockPos at) { super(id, at); }

        void activate(WorldServer world, EntityPlayerMP player, Class<? extends Ritual> type) {
            ritual = BloodMagic.RITUAL_MANAGER.getRituals().stream().filter(type::isInstance)
                    .filter(r -> BloodMagic.RITUAL_MANAGER.enabled(BloodMagic.RITUAL_MANAGER.getId(r), false))
                    .findFirst().orElseThrow(() -> new IllegalStateException("Required ritual is not enabled and registered"));
            world.func_180501_a(base, RegistrarBloodMagicBlocks.RITUAL_CONTROLLER.func_176223_P(), 3);
            master = (TileMasterRitualStone) world.func_175625_s(base);
            List<RitualComponent> components = new ArrayList<>();
            ritual.gatherComponents(components::add);
            RitualHelper.setRitualStones(EnumFacing.NORTH, world, base, components);
            PackFactory.check(RitualHelper.checkValidRitual(world, base, ritual, EnumFacing.NORTH),
                    "Registered ritual rune blueprint was rejected");
            network.setOrbTier(6);
            network.setCurrentEssence(100000);
            ItemStack crystal = new ItemStack(RegistrarBloodMagicItems.ACTIVATION_CRYSTAL, 1, 1);
            BindableHelper.applyBinding(crystal, player);
            ItemStack held = player.func_184586_b(EnumHand.MAIN_HAND);
            boolean creative = player.field_71075_bZ.field_75098_d;
            boolean sneaking = player.func_70093_af();
            try {
                player.func_184611_a(EnumHand.MAIN_HAND, crystal);
                player.field_71075_bZ.field_75098_d = false;
                player.func_70095_a(false);
                RegistrarBloodMagicBlocks.RITUAL_CONTROLLER.func_180639_a(world, base, world.func_180495_p(base),
                        player, EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
            } finally {
                player.field_71075_bZ.field_75098_d = creative;
                player.func_70095_a(sneaking);
                player.func_184611_a(EnumHand.MAIN_HAND, held);
            }
            afterActivation = network.getCurrentEssence();
            activationSpent = 100000 - afterActivation;
            PackFactory.check(master != null && master.isActive() && type.isInstance(master.getCurrentRitual())
                    && activationSpent == ritual.getActivationCost(), "Native ritual activation or exact LP consumption failed");
            initialized = true;
        }

        List<EntityItem> items(WorldServer world) {
            return world.func_72872_a(EntityItem.class, new AxisAlignedBB(base).func_72314_b(6, 4, 6));
        }

        EntityItem input(WorldServer world, ItemStack stack, double offset) {
            EntityItem item = new EntityItem(world, base.func_177958_n() + 0.5 + offset,
                    base.func_177956_o() + 1.5, base.func_177952_p() + 0.5, stack);
            item.func_189654_d(true);
            item.field_70159_w = 0; item.field_70181_x = 0; item.field_70179_y = 0;
            item.func_174871_r();
            PackFactory.check(world.func_72838_d(item), "Native ritual item entity spawn was refused");
            return item;
        }

        void cleanup(WorldServer world) {
            if (master != null) master.setActive(false);
            for (EntityItem item : items(world)) item.func_70106_y();
        }

        void checkLP() {
            PackFactory.check(network.getCurrentEssence() == afterActivation && ritual.getRefreshCost() == 0,
                    "Zero-refresh-cost ritual changed LP beyond its exact activation fee");
        }

        @Override String timeout() {
            return "FAIL native item ritual timed out, initialized=" + initialized + " active="
                    + (master != null && master.isActive()) + " activationLP=" + activationSpent;
        }
    }

    private static final class Unmaking extends BloodTrial {
        private EntityItem tool, paper;
        private Enchantment enchantment;

        Unmaking(BlockPos at) { super("animus:ritual_unmaking", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (!initialized) {
                activate(world, player, RitualUnmaking.class);
                enchantment = Enchantment.func_180305_b("minecraft:unbreaking");
                PackFactory.check(enchantment != null, "Registered unbreaking input enchantment is missing");
                ItemStack enchanted = new ItemStack(Items.field_151040_l);
                EnchantmentHelper.func_82782_a(Collections.singletonMap(enchantment, 2), enchanted);
                PackFactory.check(EnchantmentHelper.func_77506_a(enchantment, enchanted) == 2,
                        "Unmaking input did not retain its legal enchantment");
                tool = input(world, enchanted, -0.25);
                paper = input(world, new ItemStack(Items.field_151122_aG), 0.25);
                return null;
            }
            if (EnchantmentHelper.func_77506_a(enchantment, tool.func_92059_d()) != 0) return null;
            int books = 0;
            for (EntityItem item : items(world)) {
                ItemStack stack = item.func_92059_d();
                if (!item.field_70128_L && stack.func_77973_b() == Items.field_151134_bR
                        && EnchantmentHelper.func_82781_a(stack).getOrDefault(enchantment, 0) == 2) books += stack.func_190916_E();
            }
            PackFactory.check(!tool.field_70128_L && tool.func_92059_d().func_190916_E() == 1
                    && (paper.field_70128_L || paper.func_92059_d().func_190926_b()) && books == 1 && !master.isActive(),
                    "Unmaking did not conserve its tool and transfer one enchantment into one consumed blank book");
            checkLP();
            return "PASS native Unmaking ritual spent " + activationSpent
                    + " activation LP, consumed one blank book and removed Unbreaking II from the intact sword into one actual enchanted book";
        }
    }

    private static final class RemoveModifier extends BloodTrial {
        private final Unmaking prior;
        private EntityItem tool;
        private static final String KEY = "fortunate";

        RemoveModifier(BlockPos at, Unmaking prior) { super("bloodarsenal:upgrade_remove", at); this.prior = prior; }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (!prior.done) return null;
            if (!initialized) {
                prior.cleanup(world);
                activate(world, player, RitualModifierRemove.class);
                ItemStack input = new ItemStack(RegistrarBloodArsenalItems.STASIS_PICKAXE);
                StasisModifiable modifiers = StasisModifiable.getModifiableFromStack(input);
                Pair<Modifier, ModifierTracker> upgrade = ModifierHelper.getModifierAndTracker(KEY, 1);
                PackFactory.check(modifiers != null && upgrade.getLeft() != Modifier.EMPTY_MODIFIER
                        && upgrade.getRight() != null && modifiers.applyModifier(upgrade),
                        "Native stasis input fixture could not install the registered Fortunate level-one modifier");
                StasisModifiable.setModifiable(input, modifiers, false);
                PackFactory.check(StasisModifiable.getModifiableFromStack(input).hasModifier(KEY),
                        "Stasis input modifier did not survive native item serialization");
                tool = input(world, input, 0);
                return null;
            }
            ItemStack remaining = tool.func_92059_d();
            if (StasisModifiable.getModifiableFromStack(remaining).hasModifier(KEY)) return null;
            int tomes = 0;
            for (EntityItem item : items(world)) {
                ItemStack stack = item.func_92059_d();
                if (!item.field_70128_L && stack.func_77973_b() == RegistrarBloodArsenalItems.MODIFIER_TOME
                        && KEY.equals(ModifierHelper.getKey(stack)) && ModifierHelper.getLevel(stack) == 1) tomes += stack.func_190916_E();
            }
            PackFactory.check(!tool.field_70128_L && remaining.func_77973_b() == RegistrarBloodArsenalItems.STASIS_PICKAXE
                    && remaining.func_190916_E() == 1 && tomes == 1 && !master.isActive(),
                    "Upgrade removal did not preserve the tool and recover its exact modifier into one real tome");
            checkLP();
            return "PASS native Blood Arsenal upgrade-removal ritual spent " + activationSpent
                    + " activation LP, preserved the stasis pickaxe, removed Fortunate I and emitted exactly one matching modifier tome";
        }
    }
}
