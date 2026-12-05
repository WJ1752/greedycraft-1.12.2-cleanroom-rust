package qa.flow;

import java.util.Comparator;
import java.util.List;
import WayofTime.bloodmagic.altar.AltarComponent;
import WayofTime.bloodmagic.altar.AltarTier;
import WayofTime.bloodmagic.altar.ComponentType;
import WayofTime.bloodmagic.api.impl.BloodMagicAPI;
import WayofTime.bloodmagic.api.impl.recipe.RecipeBloodAltar;
import WayofTime.bloodmagic.core.RegistrarBloodMagicBlocks;
import WayofTime.bloodmagic.tile.TileAltar;
import hellfirepvp.astralsorcery.common.crafting.IGatedRecipe;
import hellfirepvp.astralsorcery.common.crafting.infusion.AbstractInfusionRecipe;
import hellfirepvp.astralsorcery.common.crafting.infusion.InfusionRecipeRegistry;
import hellfirepvp.astralsorcery.common.lib.BlocksAS;
import hellfirepvp.astralsorcery.common.lib.MultiBlockArrays;
import hellfirepvp.astralsorcery.common.tile.TileStarlightInfuser;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

final class MagicAllAltars {
    static void add(List<MachineTrial> tests, BlockPos origin) {
        for (AltarTier tier : AltarTier.values()) {
            tests.add(new Blood(tier,origin.func_177982_a(-50 + tier.ordinal()*20,22,12)));
        }
        tests.add(new Infuser(origin.func_177982_a(0,16,-32)));
    }

    private static final class Blood extends MachineTrial {
        final AltarTier tier;
        RecipeBloodAltar recipe;
        ItemStack input;
        int supplied, maxProgress;
        ItemStack observed = ItemStack.field_190927_a;
        Blood(AltarTier tier,BlockPos p) {
            super("bloodmagic:altar/tier_"+(tier.ordinal()+1),p);
            this.tier=tier;
        }
        String step(WorldServer world,EntityPlayerMP player,int tick) {
            if (tick==0) {
                for (AltarTier part : AltarTier.values()) {
                    if (part.ordinal()>tier.ordinal()) break;
                    for (AltarComponent c : part.getAltarComponents()) {
                        ComponentType kind=c.getComponent();
                        IBlockState state;
                        if (kind==ComponentType.NOTAIR) state=Blocks.field_150348_b.func_176223_P();
                        else if (kind==ComponentType.BLOODRUNE) state=RegistrarBloodMagicBlocks.BLOOD_RUNE.func_176223_P();
                        else {
                            List<IBlockState> choices=BloodMagicAPI.INSTANCE.getComponentStates(kind);
                            if (choices.isEmpty()) return "UNTESTED no registered block for altar component "+kind;
                            state=choices.get(0);
                        }
                        world.func_180501_a(base.func_177971_a(c.getOffset()),state,3);
                    }
                }
                world.func_180501_a(base,RegistrarBloodMagicBlocks.ALTAR.func_176223_P(),3);
            }
            TileAltar tile=(TileAltar)world.func_175625_s(base);
            if (tick<5) return null;
            if (recipe==null) {
                tile.checkTier();
                if (tile.getTier()!=tier) return "FAIL assembled tier "+tile.getTier()+", expected "+tier;
                recipe=BloodMagicAPI.INSTANCE.getRecipeRegistrar().getAltarRecipes().stream()
                    .filter(r -> r.getMinimumTier().ordinal()<=tier.ordinal() && r.getSyphon()>0
                            && !r.getOutput().func_190926_b() && r.getInput().func_193365_a().length>0)
                    .filter(r -> r.getDrainRate()>0 && !r.getInput().apply(r.getOutput())
                            && BloodMagicAPI.INSTANCE.getRecipeRegistrar().getBloodAltar(r.getInput().func_193365_a()[0])==r)
                    .min(Comparator.<RecipeBloodAltar>comparingInt(r -> -r.getMinimumTier().ordinal())
                        .thenComparingInt(r -> (r.getSyphon()+r.getDrainRate()-1)/r.getDrainRate())
                        .thenComparingInt(RecipeBloodAltar::getSyphon)
                        .thenComparing(r->r.getOutput().toString())).orElse(null);
                if (recipe==null) return "UNTESTED no enabled ingredient-to-item recipe";
                input=recipe.getInput().func_193365_a()[0].func_77946_l();
                input.func_190920_e(1);
                tile.func_70299_a(0,input.func_77946_l());
            }
            supplied+=tile.fillMainTank(1000);
            maxProgress = Math.max(maxProgress,tile.getProgress());
            observed = tile.func_70301_a(0);
            ItemStack output = recipe.getOutput();
            // The altar may initialize additional runtime tags on a blood orb or binding reagent.
            if (observed.func_190926_b() || !ItemStack.func_179545_c(observed, output)
                    || observed.func_190916_E() != output.func_190916_E() || maxProgress == 0
                    || !NBTUtil.func_181123_a(output.func_77978_p(), observed.func_77978_p(), true)) return null;
            int used=supplied-tile.getCurrentBlood();
            if (used<=0) return "FAIL product present without life essence consumption";
            return "PASS "+tier+" "+input+" -> "+tile.func_70301_a(0)+" net LP removed="+used;
        }
        String timeout() {
            return "FAIL tier="+tier+" input="+input+" expected="+(recipe==null?"unselected":recipe.getOutput())+" inventory="+observed+" maxProgress="+maxProgress+" supplied="+supplied;
        }
    }

    private static final class Infuser extends MachineTrial {
        ItemStack input, output;
        boolean started;
        Infuser(BlockPos p) { super("astralsorcery:starlight_infuser",p); }
        String step(WorldServer world,EntityPlayerMP player,int tick) {
            if (tick==0) {
                MultiBlockArrays.patternStarlightInfuser.placeInWorld(world,base);
                for (BlockPos offset : TileStarlightInfuser.offsetsLiquidStarlight)
                    world.func_180501_a(base.func_177971_a(offset),BlocksAS.blockLiquidStarlight.func_176223_P(),3);
                world.func_180501_a(base,BlocksAS.starlightInfuser.func_176223_P(),3);
            }
            TileStarlightInfuser tile=(TileStarlightInfuser)world.func_175625_s(base);
            if (!tile.hasMultiblock() || !tile.doesSeeSky()) return null;
            if (input==null) {
                for (AbstractInfusionRecipe r : InfusionRecipeRegistry.recipes) {
                    if (r instanceof IGatedRecipe && !((IGatedRecipe)r).hasProgressionServer(player)) continue;
                    if (r.getInput().getApplicableItems().isEmpty()) continue;
                    ItemStack item = r.getInput().getApplicableItems().get(0).func_77946_l();
                    item.func_190920_e(1);
                    tile.setStack(item);
                    if (InfusionRecipeRegistry.findMatchingRecipe(tile)!=r) continue;
                    ItemStack target=r.getOutput(tile);
                    if (target.func_190926_b() || r.getInput().matchCrafting(target)) continue;
                    input=item.func_77946_l(); output=target.func_77946_l();
                    break;
                }
                if (input==null) return "UNTESTED no unlocked registered transformation";
            }
            if (!started) {
                tile.onInteract(world,base,player,EnumFacing.UP,false);
                started=tile.getCraftingTask()!=null;
            }
            if (!started || tile.getCraftingTask()!=null) return null;
            if (MagicAll.same(tile.getInputStack(),output)) return "PASS "+input+" infused -> "+output;
            for (EntityItem e : world.func_72872_a(EntityItem.class,new AxisAlignedBB(base).func_186662_g(4))) {
                if (MagicAll.same(e.func_92059_d(),output) && !MagicAll.same(tile.getInputStack(),input))
                    return "PASS "+input+" infused -> "+e.func_92059_d();
            }
            return null;
        }
        String timeout() { return "FAIL no infusion product, recipe="+input+" taskStarted="+started; }
    }
}
