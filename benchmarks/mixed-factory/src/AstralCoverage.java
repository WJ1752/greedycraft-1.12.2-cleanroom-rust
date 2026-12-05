package qa.flow;

import hellfirepvp.astralsorcery.common.constellation.ConstellationRegistry;
import hellfirepvp.astralsorcery.common.constellation.IConstellation;
import hellfirepvp.astralsorcery.common.constellation.IWeakConstellation;
import hellfirepvp.astralsorcery.common.constellation.distribution.ConstellationSkyHandler;
import hellfirepvp.astralsorcery.common.constellation.distribution.WorldSkyHandler;
import hellfirepvp.astralsorcery.common.constellation.effect.aoe.CEffectAevitas;
import hellfirepvp.astralsorcery.common.constellation.star.StarLocation;
import hellfirepvp.astralsorcery.common.item.crystal.CrystalProperties;
import hellfirepvp.astralsorcery.common.item.crystal.base.ItemTunedCrystalBase;
import hellfirepvp.astralsorcery.common.lib.BlocksAS;
import hellfirepvp.astralsorcery.common.lib.Constellations;
import hellfirepvp.astralsorcery.common.lib.ItemsAS;
import hellfirepvp.astralsorcery.common.lib.MultiBlockArrays;
import hellfirepvp.astralsorcery.common.tile.TileAttunementAltar;
import hellfirepvp.astralsorcery.common.tile.TileRitualPedestal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.MobEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

final class AstralCoverage {
    static final String GROUP = "astral-coverage";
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
                active.add(new CrystalAttunement(origin.func_177982_a(-24, 16, 0)));
                active.add(new AevitasRitual(origin.func_177982_a(24, 16, 0)));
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
                for (MachineTrial test : active) {
                    if (test instanceof AevitasRitual) ((AevitasRitual) test).cleanup();
                }
                environmentSaved = false;
            }
        }
    }

    private static final class CrystalAttunement extends MachineTrial {
        private TileAttunementAltar altar;
        private IWeakConstellation constellation;
        private CrystalProperties properties;
        private EntityItem input;
        private int relays;
        private boolean sawAttuning;

        CrystalAttunement(BlockPos at) { super("astralsorcery:crystal_attunement", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                MultiBlockArrays.patternAttunementFrame.placeInWorld(world, base);
                world.func_180501_a(base, BlocksAS.attunementAltar.func_176223_P(), 3);
                altar = (TileAttunementAltar) world.func_175625_s(base);
                if (altar == null || !altar.getRequiredStructure().matches(world, base)) {
                    return "FAIL native attunement frame does not match after placement";
                }
            }
            if (input == null) {
                if (tick < 32) return null;
                WorldSkyHandler sky = ConstellationSkyHandler.getInstance().getWorldHandler(world);
                if (sky == null) return "UNTESTED no native constellation sky handler for the test dimension";
                for (IConstellation candidate : ConstellationRegistry.getAllConstellations()) {
                    if (candidate instanceof IWeakConstellation && sky.getActiveConstellations().contains(candidate)
                            && sky.isActive(candidate)) {
                        constellation = (IWeakConstellation) candidate;
                        break;
                    }
                }
                if (constellation == null) return "UNTESTED no weak or major constellation active in the current native sky";
                for (StarLocation star : constellation.getStars()) {
                    BlockPos at = base.func_177982_a(star.x / 2 - 7, 0, star.y / 2 - 7);
                    if (at.equals(base)) continue;
                    world.func_180501_a(at, BlocksAS.attunementRelay.func_176223_P(), 3);
                    relays++;
                }
                if (!altar.getRequiredStructure().matches(world, base)) {
                    return "FAIL constellation relays invalidated the native attunement frame";
                }
                ItemStack crystal = new ItemStack(ItemsAS.rockCrystal);
                properties = CrystalProperties.createRandomRock();
                CrystalProperties.applyCrystalProperties(crystal, properties);
                if (ItemTunedCrystalBase.getMainConstellation(crystal) != null) return "FAIL input crystal is already attuned";
                input = new EntityItem(world, base.func_177958_n() + 0.5,
                        base.func_177956_o() + 1.25, base.func_177952_p() + 0.5, crystal);
                Entity nativeInput = crystal.func_77973_b().createEntity(world, input, crystal);
                if (!(nativeInput instanceof EntityItem)) return "FAIL native crystal item hook did not provide an item entity";
                input = (EntityItem) nativeInput;
                input.func_189654_d(true);
                input.field_70159_w = input.field_70181_x = input.field_70179_y = 0;
                if (!world.func_72838_d(input)) return "FAIL unattuned crystal spawn refused";
                return null;
            }
            sawAttuning |= altar.getMode() == 2;
            for (EntityItem entity : world.func_72872_a(EntityItem.class, new AxisAlignedBB(base).func_186662_g(3))) {
                ItemStack output = entity.func_92059_d();
                if (entity == input || entity.field_70128_L || output.func_77973_b() != ItemsAS.tunedRockCrystal) continue;
                if (!input.field_70128_L || !sawAttuning || output.func_190916_E() != 1
                        || ItemTunedCrystalBase.getMainConstellation(output) != constellation
                        || !properties.equals(CrystalProperties.getCrystalProperties(output))) {
                    return "FAIL attunement output did not replace its input with the selected constellation and original properties";
                }
                return "PASS native frame and " + relays + " relays observed crystal attuning, consumed the unattuned entity"
                        + " and produced one tuned crystal for " + constellation.getSimpleName() + " with properties=" + properties;
            }
            return null;
        }

        @Override String timeout() {
            return "FAIL crystal attunement timed out, constellation="
                    + (constellation == null ? "none" : constellation.getSimpleName())
                    + " mode=" + (altar == null ? -1 : altar.getMode()) + " observedAttuning=" + sawAttuning
                    + " inputAlive=" + (input != null && !input.field_70128_L);
        }
    }

    private static final class AevitasRitual extends MachineTrial {
        private TileRitualPedestal pedestal;
        private EntityCow target;
        private boolean inserted;
        private float initialHealth;

        AevitasRitual(BlockPos at) { super("astralsorcery:ritual_aevitas", at); }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (!CEffectAevitas.enabled || Constellations.aevitas == null) {
                    return "UNTESTED Aevitas ritual effect is disabled or unregistered in the runtime";
                }
                MultiBlockArrays.patternRitualPedestal.placeInWorld(world, base);
                world.func_180501_a(base, BlocksAS.ritualPedestal.func_176223_P(), 3);
                pedestal = (TileRitualPedestal) world.func_175625_s(base);
                if (pedestal == null || !pedestal.getRequiredStructure().matches(world, base)) {
                    return "FAIL native ritual pedestal pattern does not match after placement";
                }
                pedestal.setOwner(player.func_110124_au());
                target = new EntityCow(world);
                target.func_70107_b(base.func_177958_n() + 0.5, base.func_177956_o() + 1,
                        base.func_177952_p() + 0.5);
                target.func_94061_f(true);
                target.func_189654_d(true);
                initialHealth = Math.max(1, target.func_110138_aP() / 4);
                target.func_70606_j(initialHealth);
                if (target.func_70644_a(MobEffects.field_76428_l) || !world.func_72838_d(target)) {
                    return "FAIL wounded ritual target is invalid or spawn refused";
                }
                return null;
            }
            if (!inserted) {
                if (!pedestal.hasMultiblock() || pedestal.getUpdateCache() == null) return null;
                ItemStack crystal = new ItemStack(ItemsAS.tunedRockCrystal);
                CrystalProperties.applyCrystalProperties(crystal, CrystalProperties.getMaxRockProperties());
                ItemTunedCrystalBase.applyMainConstellation(crystal, Constellations.aevitas);
                ItemStack held = player.func_184586_b(EnumHand.MAIN_HAND);
                boolean sneaking = player.func_70093_af();
                try {
                    player.func_70095_a(false);
                    player.func_184611_a(EnumHand.MAIN_HAND, crystal);
                    IBlockState state = world.func_180495_p(base);
                    state.func_177230_c().func_180639_a(world, base, state, player, EnumHand.MAIN_HAND,
                            EnumFacing.UP, 0.5F, 0.5F, 0.5F);
                    if (!player.func_184586_b(EnumHand.MAIN_HAND).func_190926_b()
                            || pedestal.getCurrentPedestalCrystal().func_190916_E() != 1
                            || ItemTunedCrystalBase.getMainConstellation(pedestal.getCurrentPedestalCrystal()) != Constellations.aevitas) {
                        return "FAIL native pedestal interaction did not transfer the tuned input crystal from the hand";
                    }
                    inserted = true;
                } finally {
                    player.func_184611_a(EnumHand.MAIN_HAND, held);
                    player.func_70095_a(sneaking);
                }
                return null;
            }
            if (!target.func_70089_S()) return "FAIL ritual target died before a regeneration effect";
            if (pedestal.hasMultiblock() && pedestal.isWorking() && pedestal.getRitualConstellation() == Constellations.aevitas
                    && target.func_70644_a(MobEffects.field_76428_l) && target.func_110143_aJ() > initialHealth) {
                return "PASS native crystal insertion and passive sky collection drove Aevitas regeneration, health="
                        + target.func_110143_aJ() + " initial=" + initialHealth + " effectTicks=" + pedestal.getEffectWorkTick()
                        + " crystal=" + pedestal.getCurrentPedestalCrystal();
            }
            return null;
        }

        void cleanup() { if (target != null) target.func_70106_y(); }

        @Override String timeout() {
            return "FAIL Aevitas ritual timed out, inserted=" + inserted + " formed="
                    + (pedestal != null && pedestal.hasMultiblock()) + " working=" + (pedestal != null && pedestal.isWorking())
                    + " regeneration=" + (target != null && target.func_70644_a(MobEffects.field_76428_l))
                    + " health=" + (target == null ? -1 : target.func_110143_aJ());
        }
    }
}
