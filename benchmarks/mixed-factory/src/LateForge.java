package qa.flow;

import de.ellpeck.actuallyadditions.mod.tile.TileEntityInputter;
import de.ellpeck.actuallyadditions.mod.util.WorldUtil;
import hellfirepvp.modularmachinery.common.crafting.MachineRecipe;
import hellfirepvp.modularmachinery.common.crafting.helper.ComponentRequirement;
import hellfirepvp.modularmachinery.common.crafting.requirement.RequirementEnergy;
import hellfirepvp.modularmachinery.common.crafting.requirement.RequirementItem;
import hellfirepvp.modularmachinery.common.machine.*;
import hellfirepvp.modularmachinery.common.tiles.TileMachineController;
import hellfirepvp.modularmachinery.common.util.BlockArray.BlockInformation;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.*;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.*;
import java.util.*;

public final class LateForge {
    private static final String MM = "modularmachinery:";
    private static final int UNLOCK_TICK = 320;
    private static final Line[] lines = new Line[4];

    private static IBlockState state(String id, int meta) {
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(id));
        if (block == null || block == Blocks.field_150350_a) throw new IllegalStateException("Missing forge block " + id);
        return block.func_176203_a(meta);
    }
    private static IItemHandler items(WorldServer world, BlockPos pos, EnumFacing face) {
        return PackFactory.cap(world, pos, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, face);
    }
    private static boolean same(ItemStack a, ItemStack b) {
        return !a.func_190926_b() && !b.func_190926_b() && ItemStack.func_179545_c(a,b) && ItemStack.func_77970_a(a,b);
    }
    private static int count(IItemHandler inv, ItemStack kind) {
        int count=0;
        for (int i=0;i<inv.getSlots();i++) if(same(inv.getStackInSlot(i),kind)) count+=inv.getStackInSlot(i).func_190916_E();
        return count;
    }
    private static final class Plan {
        final DynamicMachine machine;
        final MachineRecipe recipe;
        final String name;
        final int width, cycles;
        final List<ItemStack> inputs = new ArrayList<>();
        ItemStack product;
        long rate;
        Plan(String steel, int width, int cycles, int types) {
            this.name=steel; this.width=width; this.cycles=cycles;
            String id=steel+"_forge";
            machine=MachineRegistry.getRegistry().getMachine(new ResourceLocation(MM+id));
            if(machine==null) throw new IllegalStateException("Missing machine "+id);
            MachineRecipe found=null;
            for(MachineRecipe candidate:machine.getAvailableRecipes()) if(candidate.getRegistryName().equals(new ResourceLocation(MM+id+"_511"))) found=candidate;
            if(found==null) throw new IllegalStateException("Missing full-catalyst recipe "+id);
            recipe=found;
            for(ComponentRequirement<?,?> requirement:recipe.getCraftingRequirements()) {
                if(requirement instanceof RequirementItem) {
                    ItemStack stack=((RequirementItem)requirement).required.func_77946_l();
                    if(requirement.getActionType()==IOType.INPUT) inputs.add(stack); else product=stack;
                } else if(requirement instanceof RequirementEnergy) rate=((RequirementEnergy)requirement).requirementPerTick;
            }
            if(inputs.size()!=types || product==null || product.func_190926_b() || rate<=0) throw new IllegalStateException("Unexpected forge recipe "+id);
        }
    }
    private static final class Forge {
        final Plan plan;
        final BlockPos pos;
        final TileMachineController controller;
        final IEnergyStorage energy;
        final IItemHandler input, output, supply, dest;
        final TileEntityInputter exporter;
        long energyIn;
        int active, firstActive, firstOutput;
        Forge(WorldServer w, BlockPos pos, Plan plan) {
            this.plan=plan; this.pos=pos;
            BlockPos in=new BlockPos(-plan.width,1,0), out=new BlockPos(plan.width,1,0), power=new BlockPos(-plan.width,2,0);
            IBlockState casing=state(MM+"blockcasing",0);
            Map<BlockPos,IBlockState> fluids=new LinkedHashMap<>();
            for(Map.Entry<BlockPos,BlockInformation> part:plan.machine.getPattern().getPattern().entrySet()) {
                BlockPos off=part.getKey(), at=pos.func_177971_a(off);
                BlockInformation info=part.getValue();
                IBlockState block=info.matchesState(casing)?casing:info.matchingStates.get(0).applicable.get(0);
                if(off.equals(in)) block=state(MM+"blockinputbus",5);
                if(off.equals(out)) block=state(MM+"blockoutputbus",1);
                if(off.equals(power)) block=state(MM+"blockenergyinputhatch",5);
                if(!info.matchesState(block)) throw new IllegalStateException("Invalid "+plan.name+" part "+off);
                if(block.func_185904_a().func_76224_d()) fluids.put(at,block); else w.func_180501_a(at,block,2);
            }
            for(Map.Entry<BlockPos,IBlockState> part:fluids.entrySet()) w.func_180501_a(part.getKey(),part.getValue(),2);
            w.func_180501_a(pos,state(MM+"blockcontroller",0),3);
            BlockPos mismatch=plan.machine.getPattern().getRelativeMismatchPosition(w,pos,Collections.emptyMap());
            if(mismatch!=null) throw new IllegalStateException("Forge geometry mismatch "+pos+"/"+mismatch);
            controller=(TileMachineController)w.func_175625_s(pos);
            BlockPos inPos=pos.func_177971_a(in), outPos=pos.func_177971_a(out);
            input=items(w,inPos,EnumFacing.NORTH); output=items(w,outPos,EnumFacing.EAST);
            energy=PackFactory.cap(w,pos.func_177971_a(power),CapabilityEnergy.ENERGY,EnumFacing.WEST);
            BlockPos store=inPos.func_177982_a(0,0,-1), router=outPos.func_177982_a(1,0,0), destination=outPos.func_177982_a(2,0,0);
            w.func_180501_a(store,Blocks.field_150486_ae.func_176223_P(),3);
            w.func_180501_a(destination,Blocks.field_150486_ae.func_176223_P(),3);
            w.func_180501_a(router,state("actuallyadditions:block_inputter",0),3);
            supply=items(w,store,EnumFacing.NORTH); dest=items(w,destination,EnumFacing.NORTH);
            exporter=(TileEntityInputter)w.func_175625_s(router);
            for(int i=0;i<6;i++) {
                EnumFacing direction=WorldUtil.getDirectionBySidesInOrder(i);
                if(direction==EnumFacing.WEST) exporter.sideToPull=i;
                if(direction==EnumFacing.EAST) exporter.sideToPut=i;
            }
            exporter.slotToPullStart=0; exporter.slotToPullEnd=output.getSlots();
            exporter.slotToPutStart=0; exporter.slotToPutEnd=dest.getSlots();
            exporter.saveDataOnChangeOrWorldStart();
            exporter.func_70296_d();
        }
        void stock(ItemStack intermediate) {
            for(ItemStack material:plan.inputs) {
                if(intermediate!=null && same(material,intermediate)) continue;
                ItemStack feed=material.func_77946_l(); feed.func_190920_e(feed.func_190916_E()*plan.cycles);
                if(!ItemHandlerHelper.insertItemStacked(supply,feed,false).func_190926_b()) throw new IllegalStateException("Supply store full");
            }
        }
        void tick(int t) {
            if(controller.getFoundMachine()!=plan.machine) throw new IllegalStateException("Unformed "+plan.name+" "+pos+" status="+controller.getCraftingStatus().getUnlocMessage());
            if(t==1) {
                for(int i=0;i<supply.getSlots();i++) {
                    ItemStack stack=supply.extractItem(i,64,false);
                    if(!stack.func_190926_b() && !ItemHandlerHelper.insertItemStacked(input,stack,false).func_190926_b()) throw new IllegalStateException("Input bus full "+pos);
                }
            }
            energyIn+=energy.receiveEnergy(100000,false);
            if(controller.hasActiveRecipe() && controller.getCraftingStatus().isCrafting()) {
                active++; if(firstActive==0) { firstActive=t; FlowQa.log("FORGE_START "+plan.name+" pos="+pos+" tick="+t); }
            }
            if(firstOutput==0 && (count(output,plan.product)+count(exporter.inv,plan.product)+count(dest,plan.product)>0)) {
                firstOutput=t; FlowQa.log("FORGE_OUTPUT "+plan.name+" pos="+pos+" tick="+t);
            }
        }
        long used() { return energyIn-energy.getEnergyStored(); }
        String status() { return controller.getCraftingStatus().getUnlocMessage()+" active="+controller.hasActiveRecipe()+" progress="+controller.getCurrentActiveRecipeProgress(0)+" FE="+energy.getEnergyStored()+" used="+used()+" item0="+input.getStackInSlot(0); }
        void checkReagents(ItemStack intermediate) {
            for(ItemStack material:plan.inputs) if(intermediate==null || !same(material,intermediate)) {
                if(count(supply,material)!=0 || count(input,material)!=0) throw new IllegalStateException("Unconsumed "+material+" at "+pos);
            }
        }
    }
    private static final class Line {
        final Forge up,down;
        final IItemHandler hopper;
        final BlockPos lock;
        int buffered, walkStart, walkPeak, deliveredAfterUnblock;
        Line(WorldServer w,int x,int z,Plan upstream,Plan downstream) {
            up=new Forge(w,new BlockPos(x,174,z),upstream);
            down=new Forge(w,new BlockPos(x+8,173,z),downstream);
            BlockPos hopperPos=new BlockPos(x+4,174,z);
            lock=hopperPos.func_177982_a(0,0,-1);
            w.func_180501_a(hopperPos,state("minecraft:hopper",EnumFacing.EAST.func_176745_a()),3);
            w.func_180501_a(lock,state("minecraft:redstone_block",0),3);
            hopper=items(w,hopperPos,EnumFacing.UP);
            up.stock(null); down.stock(up.plan.product);
        }
        void tick(WorldServer w,int t) {
            up.tick(t); down.tick(t);
            if(t<UNLOCK_TICK) buffered=Math.max(buffered,count(up.dest,up.plan.product));
            if(t==UNLOCK_TICK) {
                w.func_175698_g(lock);
                FlowQa.log("FORGE_UNBLOCK pos="+up.pos+" buffered="+buffered+" upper="+up.status()+" lower="+down.status());
            }
            if(t==1200) {
                walkStart=count(up.dest,up.plan.product);
                w.func_180501_a(lock,state("minecraft:redstone_block",0),3);
            }
            if(t>=1200 && t<1440) walkPeak=Math.max(walkPeak,count(up.dest,up.plan.product));
            if(t==1440) {
                deliveredAfterUnblock=count(down.input,up.plan.product);
                w.func_175698_g(lock);
                FlowQa.log("FORGE_RECOVERY pos="+up.pos+" startBuffer="+walkStart+" peakBuffer="+walkPeak+" lowerInventory="+deliveredAfterUnblock);
            }
            if(t==1 || t==100 || t==260 || t==500 || t==1100) FlowQa.log("FORGE_CHECK t="+t+" pos="+up.pos+" up="+up.status()+" down="+down.status()+" buffer="+count(up.dest,up.plan.product)+" hopper="+count(hopper,up.plan.product)+" downInputDurasteel="+count(down.input,up.plan.product)+" output="+count(down.dest,down.plan.product));
        }
        void finish() {
            ItemStack mid=up.plan.product, end=down.plan.product;
            int transfer=count(up.output,mid)+count(up.exporter.inv,mid)+count(up.dest,mid)+count(hopper,mid)+count(down.input,mid);
            int finalChest=count(down.dest,end), finalInFlight=count(down.output,end)+count(down.exporter.inv,end);
            int restored=count(down.input,mid)-deliveredAfterUnblock;
            FlowQa.log("FACTORY forge pair="+up.pos+" durasteel activeTicks="+up.active+" first="+up.firstActive+" firstOut="+up.firstOutput+" FEused="+up.used()+" midRemaining="+transfer+" blockedPeak="+buffered+" walkBufferGrowth="+(walkPeak-walkStart)+" recoveredTransfer="+restored+" aeonsteel activeTicks="+down.active+" first="+down.firstActive+" firstOut="+down.firstOutput+" FEused="+down.used()+" chestProducts="+finalChest+" finalInFlight="+finalInFlight);
            up.checkReagents(null); down.checkReagents(mid);
            int midPerCycle=0; for(ItemStack material:down.plan.inputs) if(same(material,mid)) midPerCycle+=material.func_190916_E();
            if(midPerCycle<=0 || transfer+midPerCycle*down.plan.cycles!=up.plan.cycles*mid.func_190916_E() || finalChest!=down.plan.cycles*end.func_190916_E() || finalInFlight!=0 || buffered==0 || walkPeak<=walkStart || restored<=0 || down.firstActive<UNLOCK_TICK || up.active==0 || down.active==0 || up.used()<=0 || down.used()<=0) throw new IllegalStateException("Incomplete native forge line "+up.pos);
        }
    }
    public static void setup(WorldServer w, EntityPlayerMP player) {
        Plan dura=new Plan("durasteel",2,8,16), aeon=new Plan("aeonsteel",3,2,14);
        for(int i=0;i<lines.length;i++) lines[i]=new Line(w,-142+(i%2)*26,371+(i/2)*13,dura,aeon);
        FlowQa.log("FORGE_SETUP pairs=4 durasteel="+dura.recipe.getRegistryName()+" ticks="+dura.recipe.getRecipeTotalTickTime()+" FE/t="+dura.rate+" batches=8 aeonsteel="+aeon.recipe.getRegistryName()+" ticks="+aeon.recipe.getRecipeTotalTickTime()+" FE/t="+aeon.rate+" batches=2 nativeExporters=8 hoppers=4 chests=16");
    }
    public static void tick(WorldServer w,int t) { for(Line line:lines) line.tick(w,t); }
    public static void finish(WorldServer w) { for(Line line:lines) line.finish(); }
}
