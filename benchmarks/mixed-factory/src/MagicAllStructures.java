package qa.flow;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.List;
import com.shinoow.abyssalcraft.api.energy.EnergyEnum.AmplifierType;
import com.shinoow.abyssalcraft.api.energy.PEUtils;
import com.shinoow.abyssalcraft.api.energy.structure.IPlaceOfPower;
import com.shinoow.abyssalcraft.api.energy.structure.IStructureComponent;
import com.shinoow.abyssalcraft.api.energy.structure.StructureHandler;
import com.shinoow.abyssalcraft.api.necronomicon.condition.caps.NecroDataCapability;
import hellfirepvp.astralsorcery.common.lib.BlocksAS;
import hellfirepvp.astralsorcery.common.lib.MultiBlockArrays;
import hellfirepvp.astralsorcery.common.network.packet.client.PktRequestTeleport;
import hellfirepvp.astralsorcery.common.tile.TileCelestialGateway;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.relauncher.Side;
import thaumcraft.api.blocks.BlocksTC;
import thaumcraft.api.capabilities.ThaumcraftCapabilities;
import thaumcraft.api.crafting.IDustTrigger;
import thaumcraft.api.crafting.Part;
import thaumcraft.common.lib.crafting.DustTriggerMultiblock;
import thaumcraft.common.tiles.devices.TileInfernalFurnace;

final class MagicAllStructures {
    static void add(List<MachineTrial> tests, BlockPos origin) {
        tests.add(new Gateway(origin.func_177982_a(10,17,45)));
        tests.add(new Infernal(origin.func_177982_a(-45,17,44)));
        int index=0;
        for (IPlaceOfPower place : StructureHandler.instance().getStructures())
            tests.add(new Place(place,origin.func_177982_a(16+index++*9,17,-35)));
    }

    private static final class Gateway extends MachineTrial {
        final BlockPos target;
        int requested=-1;
        double oldX,oldY,oldZ;
        Gateway(BlockPos pos) { super("astralsorcery:celestial_gateway",pos); target=pos.func_177982_a(24,0,0); }
        String step(WorldServer world,EntityPlayerMP player,int tick) throws Exception {
            if (tick==0) {
                for (BlockPos p : new BlockPos[]{base,target}) {
                    MultiBlockArrays.patternCelestialGateway.placeInWorld(world,p);
                    world.func_180501_a(p,BlocksAS.celestialGateway.func_176223_P(),3);
                    ((TileCelestialGateway)world.func_175625_s(p)).setPlacedBy(player.func_110124_au());
                }
                return null;
            }
            if (requested<0) {
                if (tick<100 || tick%20!=0) return null;
                for (BlockPos p : new BlockPos[]{base,target}) {
                    TileCelestialGateway tile=(TileCelestialGateway)world.func_175625_s(p);
                    if (!tile.hasMultiblock() || !tile.doesSeeSky()) return null;
                }
                Constructor<?> c=MessageContext.class.getDeclaredConstructors()[0];
                c.setAccessible(true);
                MessageContext ctx=(MessageContext)c.newInstance(player.field_71135_a,Side.SERVER);
                PktRequestTeleport request=new PktRequestTeleport(world.field_73011_w.getDimension(),target);
                oldX=player.field_70165_t; oldY=player.field_70163_u; oldZ=player.field_70161_v;
                player.func_70634_a(base.func_177958_n()+0.5,base.func_177956_o()+0.1,base.func_177952_p()+0.5);
                requested=tick;
                try { request.onMessage(request,ctx); }
                catch (RuntimeException | LinkageError e) { player.func_70634_a(oldX,oldY,oldZ); throw e; }
            } else {
                boolean arrived=player.func_174831_c(target)<5;
                if (arrived || tick-requested>=40) {
                    player.func_70634_a(oldX,oldY,oldZ);
                    return arrived ? "PASS gateway request moved player 24 blocks between assembled gateways"
                            : "FAIL player never reached registered destination";
                }
            }
            return null;
        }
    }

    private static final class Place extends MachineTrial {
        final IPlaceOfPower place;
        Place(IPlaceOfPower place,BlockPos p) { super("abyssalcraft:place_of_power/"+place.getIdentifier(),p); this.place=place; }
        String step(WorldServer world,EntityPlayerMP player,int tick) {
            IBlockState[][][] pattern=place.getRenderData();
            BlockPos activation=base.func_177971_a(place.getActivationPointForRender());
            if (tick==0) {
                for (int y=0;y<pattern.length;y++)
                    for (int x=0;x<pattern[y].length;x++)
                        for (int z=0;z<pattern[y][x].length;z++)
                            if (pattern[y][x][z]!=null) world.func_180501_a(base.func_177982_a(x,y,z),pattern[y][x][z],3);
                return null;
            }
            if (tick==1) {
                if (!place.canConstruct(world,activation,player)) return "FAIL registered render layout failed native structure matching";
                if (!NecroDataCapability.getCap(player).isUnlocked(place.getUnlockCondition(),player))
                    return "UNTESTED Necronomicon unlock missing for "+place.getIdentifier();
                if (!StructureHandler.instance().tryFormStructure(world,activation,place.getBookType(),player))
                    return "FAIL Necronomicon refused matching structure";
            }
            if (tick<40) return null;
            for (int y=0;y<pattern.length;y++)
                for (int x=0;x<pattern[y].length;x++)
                    for (int z=0;z<pattern[y][x].length;z++) {
                        TileEntity tile=world.func_175625_s(base.func_177982_a(x,y,z));
                        if (!(tile instanceof IStructureComponent)) continue;
                        IStructureComponent part=(IStructureComponent)tile;
                        if (!part.isInMultiblock() || !activation.equals(part.getBasePosition())) continue;
                        for (AmplifierType kind : AmplifierType.values()) {
                            float expected=place.getAmplifier(kind);
                            float effective=PEUtils.getStructureAmplifier(world,part,kind);
                            if (expected>0 && effective==expected)
                                return "PASS formed structure supplied statue "+kind+" amplifier "+effective;
                        }
                    }
            return "FAIL formed structure provided no measured statue amplification";
        }
    }

    private static final class Infernal extends MachineTrial {
        BlockPos furnace;
        boolean inserted;
        Infernal(BlockPos p) { super("thaumcraft:infernal_furnace",p); }
        String step(WorldServer world,EntityPlayerMP player,int tick) throws Exception {
            if (tick==0) {
                Field layout=DustTriggerMultiblock.class.getDeclaredField("blueprint");
                Field research=DustTriggerMultiblock.class.getDeclaredField("research");
                layout.setAccessible(true); research.setAccessible(true);
                for (IDustTrigger dust : IDustTrigger.triggers) {
                    if (!(dust instanceof DustTriggerMultiblock)) continue;
                    Part[][][] parts=(Part[][][])layout.get(dust);
                    for (int y=0;y<parts.length;y++) for (int x=0;x<parts[y].length;x++)
                        for (int z=0;z<parts[y][x].length;z++) {
                            Part p=parts[y][x][z];
                            if (p!=null && blockState(p.getTarget()).func_177230_c()==BlocksTC.infernalFurnace)
                                furnace=base.func_177982_a(x,parts.length-1-y,z);
                        }
                    if (furnace==null) continue;
                    for (int y=parts.length-1;y>=0;y--) for (int x=0;x<parts[y].length;x++)
                        for (int z=0;z<parts[y][x].length;z++) {
                            Part p=parts[y][x][z];
                            if (p!=null) world.func_180501_a(base.func_177982_a(x,parts.length-1-y,z),blockState(p.getSource()),3);
                        }
                    String key=(String)research.get(dust);
                    if (key!=null) ThaumcraftCapabilities.getKnowledge(player).addResearch(key);
                    IDustTrigger.Placement fit=dust.getValidFace(world,player,furnace,EnumFacing.UP);
                    if (fit==null) return "FAIL native salis mundus trigger rejected registered furnace blueprint";
                    dust.execute(world,player,furnace,fit,EnumFacing.UP);
                    break;
                }
                if (furnace==null) return "UNTESTED active dust registry has no infernal furnace conversion";
            }
            if (!(world.func_175625_s(furnace) instanceof TileInfernalFurnace)) return null;
            TileInfernalFurnace tile=(TileInfernalFurnace)world.func_175625_s(furnace);
            if (!inserted) {
                if (!tile.addItemsToInventory(new ItemStack(Blocks.field_150354_m)).func_190926_b())
                    return "FAIL furnace refused one sand";
                inserted=true;
            }
            for (EntityItem e:world.func_72872_a(EntityItem.class,new AxisAlignedBB(furnace).func_186662_g(5)))
                if (MagicAll.same(e.func_92059_d(),new ItemStack(Blocks.field_150359_w)))
                    return "PASS salis mundus formed furnace; one sand smelted into dropped glass";
            return null;
        }
        private IBlockState blockState(Object p) {
            if (p instanceof Block) return ((Block)p).func_176223_P();
            if (p instanceof IBlockState) return (IBlockState)p;
            if (p instanceof ItemStack) {
                ItemStack s=(ItemStack)p;
                return Block.func_149634_a(s.func_77973_b()).func_176203_a(s.func_77952_i());
            }
            if (p==Material.field_151587_i) return Blocks.field_150353_l.func_176223_P();
            return Blocks.field_150350_a.func_176223_P();
        }
    }
}
