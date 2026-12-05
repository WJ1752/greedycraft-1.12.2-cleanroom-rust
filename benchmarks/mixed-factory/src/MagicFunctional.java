package qa.flow;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import WayofTime.bloodmagic.BloodMagic;
import WayofTime.bloodmagic.core.RegistrarBloodMagicBlocks;
import WayofTime.bloodmagic.core.RegistrarBloodMagicItems;
import WayofTime.bloodmagic.core.data.SoulNetwork;
import WayofTime.bloodmagic.demonAura.WorldDemonWillHandler;
import WayofTime.bloodmagic.ritual.Ritual;
import WayofTime.bloodmagic.ritual.RitualComponent;
import WayofTime.bloodmagic.ritual.types.RitualRegeneration;
import WayofTime.bloodmagic.soul.EnumDemonWillType;
import WayofTime.bloodmagic.soul.IDemonWillGem;
import WayofTime.bloodmagic.tile.TileDemonCrucible;
import WayofTime.bloodmagic.tile.TileDemonCrystal;
import WayofTime.bloodmagic.tile.TileDemonCrystallizer;
import WayofTime.bloodmagic.tile.TileMasterRitualStone;
import WayofTime.bloodmagic.util.helper.BindableHelper;
import WayofTime.bloodmagic.util.helper.NetworkHelper;
import WayofTime.bloodmagic.util.helper.RitualHelper;
import hellfirepvp.astralsorcery.common.base.WellLiquefaction;
import hellfirepvp.astralsorcery.common.base.WellLiquefaction.LiquefactionEntry;
import hellfirepvp.astralsorcery.common.lib.BlocksAS;
import hellfirepvp.astralsorcery.common.tile.TileChalice;
import hellfirepvp.astralsorcery.common.tile.TileWell;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.MobEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import vazkii.botania.api.mana.spark.SparkUpgradeType;
import vazkii.botania.common.block.ModBlocks;
import vazkii.botania.common.block.tile.mana.TilePool;
import vazkii.botania.common.block.tile.mana.TileSpreader;
import vazkii.botania.common.entity.EntityManaBurst;
import vazkii.botania.common.entity.EntitySpark;
import vazkii.botania.common.item.ModItems;

final class MagicFunctional {
    static final String GROUP = "magic-functional";
    private static final List<MachineTrial> active = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String,String> record) {
        if (tick == 0) {
            active.clear();
            world.func_82736_K().func_82764_b("doDaylightCycle", "false");
            world.func_72877_b(18000);
            active.add(new SpreaderNetwork(origin.func_177982_a(-40,16,24)));
            active.add(new SparkNetwork(origin.func_177982_a(-40,16,0), SparkUpgradeType.DOMINANT));
            active.add(new SparkNetwork(origin.func_177982_a(0,16,0), SparkUpgradeType.RECESSIVE));
            for (EnumDemonWillType type : EnumDemonWillType.values()) {
                active.add(new WillCrystal(origin.func_177982_a(-40+20*type.ordinal(),16,-48), type));
            }
            active.add(new RegenerationRitual(origin.func_177982_a(40,16,0)));
            active.add(new Lightwell(origin.func_177982_a(-32,16,48), "liquid_starlight", BlocksAS.fluidLiquidStarlight));
            active.add(new Lightwell(origin.func_177982_a(0,16,48), "water", FluidRegistry.WATER));
            active.add(new Lightwell(origin.func_177982_a(32,16,48), "lava", FluidRegistry.LAVA));
            active.removeIf(test -> !MachineSuite.selected(GROUP + "/" + test.id));
        }
        return MachineTrial.update(active, world, player, tick, 2400, record);
    }

    private static TilePool pool(WorldServer world, BlockPos pos) {
        world.func_180501_a(pos, ModBlocks.pool.func_176223_P(), 3);
        return (TilePool) world.func_175625_s(pos);
    }

    private static EntitySpark attachSpark(WorldServer world, EntityPlayerMP player, TilePool pool) {
        ItemStack saved = player.func_184586_b(EnumHand.MAIN_HAND);
        ItemStack input = new ItemStack(ModItems.spark);
        player.func_184611_a(EnumHand.MAIN_HAND, input);
        try {
            EnumActionResult result = ModItems.spark.func_180614_a(player, world, pool.func_174877_v(),
                    EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
            if (result != EnumActionResult.SUCCESS || !input.func_190926_b()
                    || !(pool.getAttachedSpark() instanceof EntitySpark)) {
                throw new IllegalStateException("spark attachment did not consume its item");
            }
            return (EntitySpark) pool.getAttachedSpark();
        } finally {
            player.func_184611_a(EnumHand.MAIN_HAND, saved);
        }
    }

    private static void upgradeSpark(EntityPlayerMP player, EntitySpark spark, SparkUpgradeType upgrade) {
        ItemStack saved = player.func_184586_b(EnumHand.MAIN_HAND);
        ItemStack input = new ItemStack(ModItems.sparkUpgrade, 1, upgrade.ordinal()-1);
        player.func_184611_a(EnumHand.MAIN_HAND, input);
        try {
            if (!spark.func_184230_a(player, EnumHand.MAIN_HAND) || !input.func_190926_b()
                    || spark.getUpgrade() != upgrade) {
                throw new IllegalStateException("spark upgrade did not consume its item");
            }
        } finally {
            player.func_184611_a(EnumHand.MAIN_HAND, saved);
        }
    }

    private static final class SpreaderNetwork extends MachineTrial {
        private static final int INPUT = 4000;
        private TilePool source, target;
        private TileSpreader spreader;
        private boolean sawBurst;
        private boolean funded;

        SpreaderNetwork(BlockPos pos) { super("botania:pool_spreader_pool", pos); }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                source = pool(world, base.func_177982_a(-1,0,0));
                target = pool(world, base.func_177982_a(6,0,0));
                world.func_180501_a(base, ModBlocks.spreader.func_176223_P(), 3);
                spreader = (TileSpreader) world.func_175625_s(base);
                if (!spreader.bindTo(player, new ItemStack(ModItems.twigWand), target.func_174877_v(), EnumFacing.UP)) {
                    throw new IllegalStateException("wand binding refused");
                }
                return null;
            }
            if (!funded) {
                if (source.manaCap < INPUT || target.manaCap < INPUT) return null;
                source.recieveMana(INPUT);
                PackFactory.check(source.getCurrentMana() == INPUT, "Initialized source pool rejected the fixture mana");
                funded = true;
                return null;
            }
            for (EntityManaBurst burst : world.func_72872_a(EntityManaBurst.class, new AxisAlignedBB(base).func_186662_g(9))) {
                if (!burst.isFake() && base.equals(burst.getBurstSourceBlockPos())) sawBurst = true;
            }
            int received = target.getCurrentMana();
            int spent = INPUT-source.getCurrentMana();
            if (sawBurst && received >= 160 && spent >= received
                    && source.getCurrentMana()+spreader.getCurrentMana()+received <= INPUT) {
                return "PASS adjacent pool fed a wand-bound spreader, observed real mana burst, source spent "
                        + spent + ", target received " + received + ", spreader holds " + spreader.getCurrentMana();
            }
            return null;
        }

        String timeout() {
            return "FAIL spreader network burst=" + sawBurst + " source=" + source.getCurrentMana()
                    + " spreader=" + spreader.getCurrentMana() + " target=" + target.getCurrentMana();
        }
    }

    private static final class SparkNetwork extends MachineTrial {
        private static final int INPUT = 20000;
        private final SparkUpgradeType upgrade;
        private TilePool source, target;
        private boolean funded;

        SparkNetwork(BlockPos pos, SparkUpgradeType upgrade) {
            super("botania:spark_" + upgrade.name().toLowerCase(Locale.ROOT), pos);
            this.upgrade = upgrade;
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                source = pool(world, base);
                target = pool(world, base.func_177982_a(6,0,0));
                EntitySpark from = attachSpark(world, player, source);
                EntitySpark to = attachSpark(world, player, target);
                upgradeSpark(player, upgrade == SparkUpgradeType.RECESSIVE ? from : to, upgrade);
                return null;
            }
            if (!funded) {
                if (source.manaCap < INPUT || target.manaCap < INPUT) return null;
                source.recieveMana(INPUT);
                PackFactory.check(source.getCurrentMana() == INPUT, "Initialized spark source pool rejected the fixture mana");
                funded = true;
                return null;
            }
            int received = target.getCurrentMana();
            int spent = INPUT-source.getCurrentMana();
            if (received >= 1000 && spent == received) {
                return "PASS two spark items and one " + upgrade + " upgrade consumed, natural spark ticks moved "
                        + received + " mana, source=" + source.getCurrentMana() + " total=" + INPUT;
            }
            return null;
        }

        String timeout() {
            return "FAIL " + upgrade + " spark source=" + source.getCurrentMana() + " target=" + target.getCurrentMana();
        }
    }

    private static final class WillCrystal extends MachineTrial {
        private static final double INPUT = 250;
        private final EnumDemonWillType type;
        private TileDemonCrucible crucible;
        private TileDemonCrystallizer crystallizer;
        private IDemonWillGem gemItem;
        private double peakAura, remaining = INPUT;

        WillCrystal(BlockPos pos, EnumDemonWillType type) {
            super("bloodmagic:will_crystal_" + type.name().toLowerCase(Locale.ROOT), pos);
            this.type = type;
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            BlockPos output = base.func_177982_a(3,1,0);
            if (tick == 0) {
                for (EnumDemonWillType other : EnumDemonWillType.values()) {
                    if (WorldDemonWillHandler.getCurrentWill(world, base, other) > 0.001) {
                        throw new IllegalStateException("will fixture chunk already contains " + other);
                    }
                }
                world.func_180501_a(base, RegistrarBloodMagicBlocks.DEMON_CRUCIBLE.func_176223_P(), 3);
                world.func_180501_a(output.func_177977_b(), RegistrarBloodMagicBlocks.DEMON_CRYSTALLIZER.func_176223_P(), 3);
                world.func_175698_g(output);
                crucible = (TileDemonCrucible) world.func_175625_s(base);
                crystallizer = (TileDemonCrystallizer) world.func_175625_s(output.func_177977_b());
                gemItem = (IDemonWillGem) RegistrarBloodMagicItems.SOUL_GEM;
                ItemStack gem = ItemStack.field_190927_a;
                for (int meta = 0; meta < 5; meta++) {
                    ItemStack candidate = new ItemStack(RegistrarBloodMagicItems.SOUL_GEM, 1, meta);
                    if (gemItem.getMaxWill(type, candidate) >= INPUT) { gem = candidate; break; }
                }
                if (gem.func_190926_b()) throw new IllegalStateException("no soul gem holds " + INPUT + " will");
                gemItem.setWill(type, gem, INPUT);
                if (Math.abs(gemItem.getWill(type, gem)-INPUT) > 0.001) throw new IllegalStateException("input will not stored");
                crucible.func_70299_a(0, gem);
            }
            double aura = WorldDemonWillHandler.getCurrentWill(world, base, type);
            peakAura = Math.max(peakAura, aura);
            remaining = gemItem.getWill(type, crucible.func_70301_a(0));
            TileEntity tile = world.func_175625_s(output);
            if (peakAura >= 99 && INPUT-remaining >= 99 && tile instanceof TileDemonCrystal) {
                TileDemonCrystal crystal = (TileDemonCrystal) tile;
                if (crystal.getType() == type && crystal.getCrystalCount() >= 1) {
                    return "PASS crucible drained " + (INPUT-remaining) + " " + type + " will from soul gem, chunk aura peaked at "
                            + peakAura + ", crystallizer formed " + crystal.getCrystalCount() + " matching crystal, aura=" + aura;
                }
            }
            return null;
        }

        String timeout() {
            return "FAIL " + type + " gemWill=" + remaining + " auraPeak=" + peakAura
                    + " formationProgress=" + crystallizer.internalCounter;
        }
    }

    private static final class RegenerationRitual extends MachineTrial {
        private SoulNetwork network;
        private TileMasterRitualStone master;
        private Ritual ritual;
        private EntityCow target;
        private int afterActivation, activationSpent, componentCount;
        private float initialHealth;

        RegenerationRitual(BlockPos pos) { super("bloodmagic:ritual_regeneration", pos); }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                ritual = BloodMagic.RITUAL_MANAGER.getRituals().stream()
                        .filter(RitualRegeneration.class::isInstance)
                        .filter(candidate -> BloodMagic.RITUAL_MANAGER.enabled(BloodMagic.RITUAL_MANAGER.getId(candidate), false))
                        .findFirst().orElse(null);
                if (ritual == null) return "UNTESTED regeneration ritual is not enabled in the runtime registry";
                for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                    world.func_180501_a(base.func_177982_a(x,-1,z), Blocks.field_150348_b.func_176223_P(), 3);
                }
                world.func_180501_a(base, RegistrarBloodMagicBlocks.RITUAL_CONTROLLER.func_176223_P(), 3);
                master = (TileMasterRitualStone) world.func_175625_s(base);
                List<RitualComponent> components = new ArrayList<>();
                ritual.gatherComponents(components::add);
                componentCount = components.size();
                RitualHelper.setRitualStones(EnumFacing.NORTH, world, base, components);
                if (!RitualHelper.checkValidRitual(world, base, ritual, EnumFacing.NORTH)) {
                    throw new IllegalStateException("registered ritual blueprint rejected");
                }
                target = new EntityCow(world);
                target.func_70107_b(base.func_177958_n()+0.5, base.func_177956_o()+1, base.func_177952_p()+0.5);
                target.func_94061_f(true);
                initialHealth = Math.max(1, target.func_110138_aP()/4);
                target.func_70606_j(initialHealth);
                if (!world.func_72838_d(target)) throw new IllegalStateException("ritual target spawn refused");
                network = NetworkHelper.getSoulNetwork(player);
                network.setOrbTier(6);
                network.setCurrentEssence(100000);
                ItemStack crystal = new ItemStack(RegistrarBloodMagicItems.ACTIVATION_CRYSTAL);
                BindableHelper.applyBinding(crystal, player);
                ItemStack saved = player.func_184586_b(EnumHand.MAIN_HAND);
                boolean creative = player.field_71075_bZ.field_75098_d;
                player.func_184611_a(EnumHand.MAIN_HAND, crystal);
                try {
                    player.field_71075_bZ.field_75098_d = false;
                    RegistrarBloodMagicBlocks.RITUAL_CONTROLLER.func_180639_a(world, base, world.func_180495_p(base),
                            player, EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
                } finally {
                    player.field_71075_bZ.field_75098_d = creative;
                    player.func_184611_a(EnumHand.MAIN_HAND, saved);
                }
                afterActivation = network.getCurrentEssence();
                activationSpent = 100000-afterActivation;
                if (!master.isActive() || activationSpent != ritual.getActivationCost()) {
                    throw new IllegalStateException("native activation active=" + master.isActive() + " LP spent=" + activationSpent);
                }
            }
            boolean effect = target.func_70644_a(MobEffects.field_76428_l) || target.func_110143_aJ() > initialHealth;
            int runningCost = afterActivation-network.getCurrentEssence();
            if (master.isActive() && master.getCurrentRitual() instanceof RitualRegeneration && effect && runningCost > 0) {
                return "PASS registered regeneration ritual validated " + componentCount + " runes, crystal activation spent "
                        + activationSpent + " LP, normal ritual ticks spent " + runningCost + " LP and regenerated wounded cow, health="
                        + target.func_110143_aJ() + " initial=" + initialHealth;
            }
            return null;
        }

        String timeout() {
            return "FAIL regeneration active=" + master.isActive() + " LP=" + network.getCurrentEssence()
                    + " health=" + target.func_110143_aJ() + " initial=" + initialHealth;
        }
    }

    private static final class Lightwell extends MachineTrial {
        private final Fluid fluid;
        private LiquefactionEntry recipe;
        private TileWell well;
        private TileChalice chalice;
        private int catalystsUsed;

        Lightwell(BlockPos pos, String suffix, Fluid fluid) {
            super("astralsorcery:lightwell_chalice_" + suffix, pos);
            this.fluid = fluid;
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                List<LiquefactionEntry> entries = new ArrayList<>(WellLiquefaction.getRegisteredLiquefactions());
                entries.addAll(WellLiquefaction.mtLiquefactions.values());
                recipe = entries.stream().filter(entry -> entry.producing == fluid && entry.productionMultiplier > 0
                        && !entry.catalyst.func_190926_b() && WellLiquefaction.getLiquefactionEntry(entry.catalyst) == entry)
                        .max(Comparator.comparingDouble(entry -> entry.productionMultiplier)).orElse(null);
                if (recipe == null) return "UNTESTED no active lightwell catalyst produces " + fluid.getName();
                world.func_180501_a(base, BlocksAS.blockWell.func_176223_P(), 3);
                world.func_175698_g(base.func_177984_a());
                world.func_180501_a(base.func_177982_a(3,0,0), BlocksAS.blockChalice.func_176223_P(), 3);
                well = (TileWell) world.func_175625_s(base);
                chalice = (TileChalice) world.func_175625_s(base.func_177982_a(3,0,0));
                if (well.getFluidAmount() != 0 || chalice.getFluidAmount() != 0) {
                    throw new IllegalStateException("lightwell fixture tanks must start empty");
                }
            }
            if (well.getInventoryHandler().getStackInSlot(0).func_190926_b() && catalystsUsed < 8) {
                ItemStack catalyst = recipe.catalyst.func_77946_l();
                catalyst.func_190920_e(1);
                well.getInventoryHandler().setStackInSlot(0, catalyst);
                catalystsUsed++;
            }
            if (chalice.getHeldFluid() == fluid && chalice.getFluidAmount() >= 100) {
                return "PASS registered catalyst " + recipe.catalyst + " collected natural sky starlight, produced "
                        + fluid.getName() + " and automatically transferred " + chalice.getFluidAmount()
                        + " mB to chalice, well=" + well.getFluidAmount() + " mB catalysts supplied=" + catalystsUsed;
            }
            return null;
        }

        String timeout() {
            return "FAIL lightwell " + fluid.getName() + " well=" + well.getFluidAmount() + " chalice="
                    + chalice.getFluidAmount() + " catalysts supplied=" + catalystsUsed;
        }
    }
}
