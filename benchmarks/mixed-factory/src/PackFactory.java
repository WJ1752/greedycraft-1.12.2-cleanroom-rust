package qa.flow;

import mekanism.common.tile.transmitter.TileEntityMechanicalPipe;
import mekanism.common.tile.transmitter.TileEntitySidedPipe.ConnectionType;
import mekanism.common.tier.PipeTier;
import hellfirepvp.modularmachinery.common.block.prop.FluidHatchSize;
import hellfirepvp.modularmachinery.common.machine.DynamicMachine;
import hellfirepvp.modularmachinery.common.machine.MachineRegistry;
import hellfirepvp.modularmachinery.common.tiles.TileMachineController;
import hellfirepvp.modularmachinery.common.util.BlockArray.BlockInformation;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.*;
import net.minecraftforge.fluids.*;
import net.minecraftforge.fluids.capability.*;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.*;
import net.minecraftforge.oredict.OreDictionary;
import java.util.*;

public final class PackFactory {
    static final String MM = "modularmachinery:";
    static final Line[] lines = new Line[16];
    static final int BEANS = 384;
    static final Capability<IFluidHandler> FLUID = CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY;
    static final Capability<IItemHandler> ITEM = CapabilityItemHandler.ITEM_HANDLER_CAPABILITY;
    static Fluid milk, obsidian;

    static <T> T cap(WorldServer w, BlockPos pos, Capability<T> cap, EnumFacing face) {
        TileEntity te=w.func_175625_s(pos);
        T result=te==null?null:te.getCapability(cap,face);
        if(result==null) throw new IllegalStateException("Missing "+cap.getName()+" side="+face+" at "+pos);
        return result;
    }
    static void check(boolean ok,String message){if(!ok)throw new IllegalStateException(message);}
    static Block block(String name) {
        Block b=ForgeRegistries.BLOCKS.getValue(new ResourceLocation(name));
        check(b!=null && b!=net.minecraft.init.Blocks.field_150350_a,"Missing block "+name);return b;
    }
    static int items(IItemHandler inv){int n=0;for(int i=0;i<inv.getSlots();i++)n+=inv.getStackInSlot(i).func_190916_E();return n;}
    static int amount(IFluidHandler h){FluidStack f=h.getTankProperties()[0].getContents();return f==null?0:f.amount;}
    static int capacity(IFluidHandler h){return h.getTankProperties()[0].getCapacity();}
    static int transfer(IFluidHandler to,IFluidHandler from,int max){
        FluidStack x=FluidUtil.tryFluidTransfer(to,from,max,true);return x==null?0:x.amount;
    }
    static Fluid fluid(String name){Fluid f=FluidRegistry.getFluid(name);check(f!=null,"Missing fluid "+name);return f;}
    static void set(WorldServer w,BlockPos p,String id){w.func_180501_a(p,block(id).func_176223_P(),3);}
    static void hatch(WorldServer w,BlockPos p,boolean input){
        Block b=block(MM+(input?"blockfluidinputhatch":"blockfluidoutputhatch"));
        w.func_180501_a(p,b.func_176203_a(FluidHatchSize.HUGE.ordinal()),3);
    }

    // One actual mechanical pipe per outlet. Mekanism pulls from the hatch during
    // its own tile tick and routes fluid to the external tank via its fluid network.
    static final class Output {
        final IFluidHandler hatch,tank;
        final TileEntityMechanicalPipe pipe;
        final BlockPos pipePos;
        final EnumFacing side;
        long milkOut,waterOut,lavaOut,pumped;
        Output(WorldServer w,BlockPos port,EnumFacing direction){
            side=direction.func_176734_d();
            pipePos=port.func_177972_a(direction);
            BlockPos sink=pipePos.func_177972_a(direction);
            w.func_180501_a(pipePos,block("mekanism:transmitter").func_176203_a(1),3);
            set(w,sink,"openblocks:tank");
            pipe=(TileEntityMechanicalPipe)w.func_175625_s(pipePos);
            pipe.tier=PipeTier.ULTIMATE;
            pipe.connectionTypes[side.ordinal()]=ConnectionType.PULL;
            pipe.connectionTypes[direction.ordinal()]=ConnectionType.PUSH;
            pipe.refreshConnections();
            pipe.forceUpdate=true;
            pipe.func_70296_d();
            hatch=cap(w,port,FLUID,direction);tank=cap(w,sink,FLUID,side);
            check(capacity(hatch)>=1000,"Undersized output hatch at "+port+" capacity="+capacity(hatch));
        }
        void pump(WorldServer w) {
            FluidStack f=tank.drain(16000,true);if(f==null)return;
            pumped+=f.amount;
            if(f.getFluid()==milk) milkOut+=f.amount;
            else if(f.getFluid()==FluidRegistry.WATER) waterOut+=f.amount;
            else if(f.getFluid()==FluidRegistry.LAVA) lavaOut+=f.amount;
            else throw new IllegalStateException("Unexpected output at "+pipePos+" "+f.getFluid().getName());
        }
    }
    static final class Line {
        final boolean soy;
        final BlockPos pos,waterPos,energyPos;
        final DynamicMachine machine;
        final TileMachineController controller;
        final IEnergyStorage energy;
        final IFluidHandler inlet,source;
        final Output[] outputs;
        IItemHandler chest,hopper,input;
        long energyIn,fluidIn,active,observed;
        Line(WorldServer w,DynamicMachine machine,BlockPos p,boolean soy,ItemStack beans){
            this.soy=soy;this.pos=p;this.machine=machine;
            waterPos=soy?p.func_177982_a(-1,-1,2):p.func_177982_a(-2,0,2);
            energyPos=soy?p.func_177982_a(0,-1,0):p.func_177982_a(2,0,2);
            IBlockState casing=block(MM+"blockcasing").func_176223_P();
            for(Map.Entry<BlockPos,BlockInformation> part:machine.getPattern().getPattern().entrySet()){
                BlockPos off=part.getKey(),dest=p.func_177971_a(off);
                if(soy&&off.equals(new BlockPos(0,0,1))) continue;
                IBlockState state=part.getValue().matchesState(casing)?casing:
                    block(soy?"tofucraft:tf_machine_case":"tconstruct:seared").func_176223_P();
                check(part.getValue().matchesState(state),"Construct "+machine.getRegistryName()+" offset "+off);
                w.func_180501_a(dest,state,3);
            }
            if(soy)set(w,p.func_177982_a(0,0,1),"tofucraft:soymilk");
            set(w,energyPos,MM+"blockenergyinputhatch");hatch(w,waterPos,true);
            if(soy){
                BlockPos port=p.func_177982_a(-1,-1,0), hp=port.func_177972_a(EnumFacing.WEST), crate=hp.func_177972_a(EnumFacing.UP);
                set(w,port,MM+"blockinputbus");
                w.func_180501_a(hp,block("minecraft:hopper").func_176203_a(EnumFacing.EAST.func_176745_a()),3);
                set(w,crate,"minecraft:chest");
                chest=cap(w,crate,ITEM,EnumFacing.DOWN);hopper=cap(w,hp,ITEM,EnumFacing.UP);input=cap(w,port,ITEM,EnumFacing.WEST);
                for(int i=0;i<BEANS;i+=beans.func_77976_d()){
                    ItemStack s=beans.func_77946_l();s.func_190920_e(Math.min(BEANS-i,s.func_77976_d()));
                    check(ItemHandlerHelper.insertItemStacked(chest,s,false).func_190926_b(),"Soybean supply chest full");
                }
                BlockPos op=p.func_177982_a(1,-1,0);hatch(w,op,false);
                outputs=new Output[]{new Output(w,op,EnumFacing.EAST)};
            }else{
                BlockPos a=p.func_177982_a(-1,0,0),b=p.func_177982_a(1,0,0);hatch(w,a,false);hatch(w,b,false);
                outputs=new Output[]{new Output(w,a,EnumFacing.NORTH),new Output(w,b,EnumFacing.NORTH)};
            }
            BlockPos supply=waterPos.func_177972_a(EnumFacing.WEST);set(w,supply,"openblocks:tank");
            source=cap(w,supply,FLUID,EnumFacing.EAST);inlet=cap(w,waterPos,FLUID,EnumFacing.WEST);
            check(capacity(inlet)>=1000,"Undersized inlet "+capacity(inlet));
            energy=cap(w,energyPos,CapabilityEnergy.ENERGY,EnumFacing.UP);
            set(w,p,MM+"blockcontroller");controller=(TileMachineController)w.func_175625_s(p);
            BlockPos mismatch=machine.getPattern().getRelativeMismatchPosition(w,p,Collections.emptyMap());
            check(mismatch==null,"Incomplete "+machine.getRegistryName()+" offset="+mismatch+" controller="+p);
        }
        void run(WorldServer w,int t){
            check(controller.getFoundMachine()==machine,"Unformed "+machine.getRegistryName()+" at "+pos);
            // Lock the controller for the last eight ticks to drain the physical pipe
            // before auditing completed batches. Keep unfinished inputs/FE in the ledger.
            if(t==1792)set(w,pos.func_177982_a(0,0,-1),"minecraft:redstone_block");
            observed++;
            if(controller.getCraftingStatus().isCrafting())active++;
            energyIn+=energy.receiveEnergy(1000,false);
            source.fill(new FluidStack(soy?FluidRegistry.WATER:obsidian,2000),true);
            fluidIn+=transfer(inlet,source,2000);
            for(Output out:outputs)out.pump(w);
            if(t==1||t==20||t==40||t==60||t==80||t==100){
                FlowQa.log("MM snapshot "+machine.getRegistryName()+" "+pos+" t="+t+" status="+controller.getCraftingStatus().getUnlocMessage()+
                    " redstone="+w.func_175676_y(pos)+" FE="+energy.getEnergyStored()+"/"+energy.getMaxEnergyStored()+
                    " inlet="+amount(inlet)+"/"+capacity(inlet)+" firstOutput="+amount(outputs[0].hatch)+"/"+capacity(outputs[0].hatch)+
                    " pumped="+outputs[0].pumped+" pullRate="+outputs[0].pipe.getPullAmount()+
                    " connections="+outputs[0].pipe.currentAcceptorConnections+" sampleDrain="+
                    (outputs[0].hatch.drain(1000,false)!=null)+" active="+active+(soy?" chest="+items(chest)+" hopper="+items(hopper)+" bus="+items(input):""));
            }
        }
        void finish(){
            long inputFluid=fluidIn-amount(inlet),used=energyIn-energy.getEnergyStored();
            long liquid=0,water=0,lava=0,pumped=0;
            for(Output o:outputs){
                liquid+=o.milkOut;water+=o.waterOut;lava+=o.lavaOut;pumped+=o.pumped;
            }
            long batches=soy?liquid/1000:water/125;
            long beans=soy?BEANS-items(chest)-items(hopper)-items(input):0;
            long recipeInput=soy?1000:36, recipeFE=soy?300:80;
            FlowQa.log("factory "+machine.getRegistryName()+" "+pos+" formed="+(controller.getFoundMachine()==machine)+
                " activeTicks="+active+" measuredTicks="+observed+" activeRatio="+String.format(Locale.ROOT,"%.4f",(double)active/observed)+
                " completed="+batches+" beansConsumed="+beans+" inletConsumed_mB="+inputFluid+" energyConsumed_FE="+used+
                " externalSoymilk_mB="+liquid+" externalWater_mB="+water+" externalLava_mB="+lava+" transportedByMechanicalPipe_mB="+pumped);
            check(controller.getFoundMachine()==machine && observed>=1200 && active>=observed*0.65 && batches>=50,"Idle production line "+pos);
            check(soy?(liquid%1000==0&&water==0&&lava==0&&beans*1000==inputFluid):(water==lava&&water%125==0&&liquid==0),"Output mismatch "+pos);
            check(pumped==liquid+water+lava,"Duct transfer mismatch "+pos);
            check(inputFluid%recipeInput==0 && inputFluid>=batches*recipeInput && inputFluid<=(batches+1)*recipeInput &&
                used>=batches*recipeFE && used<=(batches+1)*recipeFE,"Input/energy imbalance "+pos);
        }
    }
    public static void setup(WorldServer w,EntityPlayerMP player){
        milk=fluid("soymilk");obsidian=fluid("obsidian");
        ItemStack bean=OreDictionary.getOres("cropSoybean").stream().filter(s->!s.func_190926_b()&&s.func_77960_j()!=OreDictionary.WILDCARD_VALUE).findFirst()
            .orElseThrow(()->new IllegalStateException("Missing cropSoybean"));
        for(int i=0;i<lines.length;i++){
            boolean soy=i<8;String id=MM+(soy?"soymilk_producer":"alloy_decomposer");
            DynamicMachine m=MachineRegistry.getRegistry().getMachine(new ResourceLocation(id));
            check(m!=null && m.getAvailableRecipes().iterator().hasNext(),"Missing "+id);
            int lane=i%8;int x=-101+7*(lane%4),z=(soy?337:356)+(soy?8:9)*(lane/4);
            lines[i]=new Line(w,m,new BlockPos(x,174,z),soy,bean);
        }
        FlowQa.log("factory MM setup: 8 soymilk producers (hoppers), 8 alloy decomposers, 24 ultimate mechanical pipe outlets in PULL/PUSH mode");
    }
    public static void tick(WorldServer w,int t){for(Line l:lines)l.run(w,t);}
    public static void finish(WorldServer w){for(Line l:lines)l.finish();}
}
