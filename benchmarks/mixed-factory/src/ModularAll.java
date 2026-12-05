package qa.flow;

import hellfirepvp.modularmachinery.common.block.prop.ItemBusSize;
import hellfirepvp.modularmachinery.common.crafting.MachineRecipe;
import hellfirepvp.modularmachinery.common.crafting.helper.ComponentRequirement;
import hellfirepvp.modularmachinery.common.crafting.requirement.*;
import hellfirepvp.modularmachinery.common.machine.*;
import hellfirepvp.modularmachinery.common.tiles.TileMachineController;
import hellfirepvp.modularmachinery.common.util.BlockArray.BlockInformation;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.*;
import net.minecraftforge.fluids.*;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.*;
import net.minecraftforge.oredict.OreDictionary;
import java.util.*;
import java.util.function.BiConsumer;

/** A controller, real hatches and one registered recipe per live machine definition. */
public final class ModularAll {
    private static final String DOMAIN = "modularmachinery:";
    private static final List<Trial> trials = new ArrayList<>();
    private static final Set<String> expected = new TreeSet<>(Arrays.asList(
            "aeonsteel_forge","alloy_decomposer","blazing_furnace","chromasteel_forge","cosmic_forge",
            "durasteel_forge","exp_power_generator","liquid_centrifuge","liquid_converter","loot_power_generator",
            "organic_infuser","organic_producer","solid_centrifuge","soymilk_producer"));

    private static final class Plan {
        final MachineRecipe recipe;
        final List<ItemStack> inputs=new ArrayList<>(), outputs=new ArrayList<>();
        final List<FluidStack> drains=new ArrayList<>(), products=new ArrayList<>();
        boolean needPower, generatePower, guaranteed;
        Plan(MachineRecipe recipe) {
            this.recipe=recipe;
            for(ComponentRequirement<?,?> requirement:recipe.getCraftingRequirements()) {
                boolean in=requirement.getActionType()==IOType.INPUT;
                if(requirement instanceof RequirementItem) {
                    RequirementItem req=(RequirementItem)requirement;
                    ItemStack s;
                    if(req.requirementType==RequirementItem.ItemRequirementType.ITEMSTACKS) {
                        s=req.required.func_77946_l();
                    } else if(req.requirementType==RequirementItem.ItemRequirementType.OREDICT && in) {
                        List<ItemStack> ores=OreDictionary.getOres(req.oreDictName,false);
                        if(ores.isEmpty())throw new IllegalArgumentException("Empty ore "+req.oreDictName);
                        s=ores.get(0).func_77946_l();
                        if(s.func_77960_j()==OreDictionary.WILDCARD_VALUE) s.func_77964_b(0);
                        s.func_190920_e(req.oreDictItemAmount);
                    } else throw new IllegalArgumentException("Unsupported item requirement "+req.requirementType);
                    if(s.func_190926_b())throw new IllegalArgumentException("Empty item");
                    (in?inputs:outputs).add(s);
                    if(!in && req.chance>=1) guaranteed=true;
                } else if(requirement instanceof RequirementFluid) {
                    RequirementFluid req=(RequirementFluid)requirement;
                    FluidStack s=req.required.asFluidStack();
                    if(s==null)throw new IllegalArgumentException("Gas hatch required");
                    (in?drains:products).add(s.copy());
                    if(!in && req.chance>=1) guaranteed=true;
                } else if(requirement instanceof RequirementEnergy) {
                    if(in) needPower=true;
                    else {generatePower=true;guaranteed=true;}
                } else throw new IllegalArgumentException("Unsupported condition "+requirement.getClass().getSimpleName());
            }
            if(outputs.isEmpty()&&products.isEmpty()&&!generatePower)throw new IllegalArgumentException("No observable product");
        }
    }

    private static final class Trial {
        final DynamicMachine machine;
        final String id;
        final BlockPos pos;
        final Plan plan;
        final Map<String,List<BlockPos>> ports=new LinkedHashMap<>();
        TileMachineController controller;
        IItemHandler input,output;
        final List<IFluidHandler> inTanks=new ArrayList<>(),outTanks=new ArrayList<>();
        IEnergyStorage supply, generator;
        String activeId="";
        int activeTicks, fedBatches;
        long powerIn, powerOut;
        boolean done;

        Trial(DynamicMachine machine, BlockPos pos) {
            this.machine=machine;this.pos=pos; id=machine.getRegistryName().toString();
            List<MachineRecipe> recipes=new ArrayList<>();
            for(MachineRecipe r:machine.getAvailableRecipes()) recipes.add(r);
            recipes.sort(Comparator.comparingInt(MachineRecipe::getRecipeTotalTickTime)
                    .thenComparing(r->r.getRegistryName().toString()));
            Plan candidate=null;
            String last="no registered recipes";
            for(MachineRecipe r:recipes) {
                try {
                    Plan p=new Plan(r);
                    if(candidate==null)candidate=p;
                    if(p.guaranteed){candidate=p;break;}
                } catch(IllegalArgumentException e){last=e.getMessage();}
            }
            if(candidate==null)throw new IllegalArgumentException(last);
            plan=candidate;
        }

        void build(WorldServer w) {
            Map<BlockPos,BlockInformation> pattern=machine.getPattern().getPattern();
            Map<BlockPos,IBlockState> states=new LinkedHashMap<>();
            IBlockState casing=PackFactory.block(DOMAIN+"blockcasing").func_176223_P();
            for(Map.Entry<BlockPos,BlockInformation> e:pattern.entrySet()){
                IBlockState s=e.getValue().matchesState(casing)?casing:e.getValue().matchingStates.get(0).applicable.get(0);
                states.put(e.getKey(),s);
            }
            Map<String,Integer> needs=new LinkedHashMap<>();
            if(!plan.inputs.isEmpty())needs.put("blockinputbus",1);
            if(!plan.outputs.isEmpty())needs.put("blockoutputbus",1);
            if(!plan.drains.isEmpty())needs.put("blockfluidinputhatch",plan.drains.size());
            if(!plan.products.isEmpty())needs.put("blockfluidoutputhatch",plan.products.size());
            if(plan.needPower)needs.put("blockenergyinputhatch",1);
            if(plan.generatePower)needs.put("blockenergyoutputhatch",1);
            Map<String,IBlockState> hatches=new LinkedHashMap<>();
            Map<String,List<BlockPos>> choices=new LinkedHashMap<>();
            int inputSlots=0;
            for(ItemStack stack:plan.inputs)
                inputSlots+=(stack.func_190916_E()+stack.func_77976_d()-1)/stack.func_77976_d();
            int inputMeta=(inputSlots<=ItemBusSize.HUGE.getSlotCount()?ItemBusSize.HUGE:ItemBusSize.LUDICROUS).ordinal();
            for(String key:needs.keySet()){
                IBlockState s=PackFactory.block(DOMAIN+key).func_176203_a("blockinputbus".equals(key)?inputMeta:5);
                hatches.put(key,s);
                List<BlockPos> options=new ArrayList<>();
                for(Map.Entry<BlockPos,BlockInformation> e:pattern.entrySet())
                    if(!e.getKey().equals(BlockPos.field_177992_a)&&e.getValue().matchesState(s))options.add(e.getKey());
                choices.put(key,options);
            }
            // Allocate tightest pattern constraints first. Prefer mixed casing slots only after dedicated slots.
            List<String> jobs=new ArrayList<>();
            for(Map.Entry<String,Integer> e:needs.entrySet())for(int n=0;n<e.getValue();n++) jobs.add(e.getKey());
            jobs.sort(Comparator.comparingInt(k->choices.get(k).size()));
            Map<BlockPos,String> occupied=new LinkedHashMap<>();
            if(!assign(jobs,0,choices,occupied))throw new IllegalStateException("Not enough compatible hatch positions "+needs);
            for(Map.Entry<BlockPos,String> e:occupied.entrySet()){
                states.put(e.getKey(),hatches.get(e.getValue()));
                ports.computeIfAbsent(e.getValue(),k->new ArrayList<>()).add(pos.func_177971_a(e.getKey()));
            }
            for(boolean liquids:new boolean[]{false,true}){
                // A controller placement notifies adjacent blocks and wakes still lava.
                if(liquids)PackFactory.set(w,pos,DOMAIN+"blockcontroller");
                for(Map.Entry<BlockPos,IBlockState> e:states.entrySet())
                    if(e.getValue().func_185904_a().func_76224_d()==liquids) w.func_180501_a(pos.func_177971_a(e.getKey()),e.getValue(),2);
            }
            BlockPos mismatch=machine.getPattern().getRelativeMismatchPosition(w,pos,Collections.emptyMap());
            if(mismatch!=null)throw new IllegalStateException("Geometry mismatch offset="+mismatch+" expected="+states.get(mismatch)+
                    " actual="+w.func_180495_p(pos.func_177971_a(mismatch)));
            controller=(TileMachineController)w.func_175625_s(pos);
            if(ports.containsKey("blockinputbus")) input=PackFactory.cap(w,port("blockinputbus"),PackFactory.ITEM,EnumFacing.UP);
            if(ports.containsKey("blockoutputbus")) output=PackFactory.cap(w,port("blockoutputbus"),PackFactory.ITEM,EnumFacing.UP);
            if(plan.needPower)supply=PackFactory.cap(w,port("blockenergyinputhatch"),CapabilityEnergy.ENERGY,EnumFacing.UP);
            if(plan.generatePower)generator=PackFactory.cap(w,port("blockenergyoutputhatch"),CapabilityEnergy.ENERGY,EnumFacing.UP);
            for(BlockPos p:ports.getOrDefault("blockfluidinputhatch",Collections.emptyList()))inTanks.add(PackFactory.cap(w,p,PackFactory.FLUID,EnumFacing.UP));
            for(BlockPos p:ports.getOrDefault("blockfluidoutputhatch",Collections.emptyList()))outTanks.add(PackFactory.cap(w,p,PackFactory.FLUID,EnumFacing.UP));
            FlowQa.log("MM_ALL ready "+id+" recipe="+plan.recipe.getRegistryName()+" ticks="+plan.recipe.getRecipeTotalTickTime()+" controller="+pos);
        }

        BlockPos port(String name){return ports.get(name).get(0);}
        boolean assign(List<String> jobs,int i,Map<String,List<BlockPos>> choices,Map<BlockPos,String> used) {
            if(i==jobs.size())return true;
            String key=jobs.get(i);
            for(BlockPos off:choices.get(key))if(!used.containsKey(off)){
                used.put(off,key);
                if(assign(jobs,i+1,choices,used))return true;
                used.remove(off);
            }
            return false;
        }

        void feed() {
            for(ItemStack s:plan.inputs){
                ItemStack remaining=s.func_77946_l();
                while(!remaining.func_190926_b()){
                    ItemStack part=remaining.func_77979_a(Math.min(remaining.func_190916_E(),remaining.func_77976_d()));
                    if(!ItemHandlerHelper.insertItemStacked(input,part,false).func_190926_b())throw new IllegalStateException("Input bus full "+s);
                }
            }
            for(int i=0;i<plan.drains.size();i++){
                FluidStack fill=plan.drains.get(i).copy();
                if(inTanks.get(i).fill(fill,true)!=fill.amount)throw new IllegalStateException("Could not fill "+fill.getFluid().getName()+" "+fill.amount);
            }
            fedBatches++;
        }
        String observe(int tick){
            if(supply!=null)powerIn+=supply.receiveEnergy(Integer.MAX_VALUE,false);
            if(generator!=null)powerOut+=generator.extractEnergy(Integer.MAX_VALUE,false);
            if(controller.getFoundMachine()!=machine){
                if(tick>300)throw new IllegalStateException("Controller unformed at "+pos);
                return null;
            }
            if(controller.hasActiveRecipe()){
                activeTicks++;
                if(activeId.isEmpty()) {
                    NBTTagCompound n=controller.func_189515_b(new NBTTagCompound());
                    activeId=n.func_74775_l("activeRecipe").func_74779_i("recipeName");
                    if(!activeId.isEmpty()&&!activeId.equals(plan.recipe.getRegistryName().toString()))
                        throw new IllegalStateException("Inputs selected "+activeId+" instead of "+plan.recipe.getRegistryName());
                }
            }
            List<String> products=new ArrayList<>();
            if(output!=null)for(int i=0;i<output.getSlots();i++){
                ItemStack s=output.getStackInSlot(i);
                if(!s.func_190926_b()){
                    boolean expected=false;
                    for(ItemStack wanted:plan.outputs) if(ItemStack.func_179545_c(wanted,s)&&ItemStack.func_77970_a(wanted,s)){expected=true;break;}
                    if(!expected)throw new IllegalStateException("Unexpected bus output "+s);
                    products.add(s.toString());
                }
            }
            for(IFluidHandler tank:outTanks){
                FluidStack s=tank.drain(Integer.MAX_VALUE,false);
                if(s!=null && s.amount>0){
                    boolean expected=false;
                    for(FluidStack wanted:plan.products)if(wanted.isFluidEqual(s)){expected=true;break;}
                    if(!expected)throw new IllegalStateException("Unexpected hatch output "+s.getFluid().getName());
                    products.add(s.getFluid().getName()+"="+s.amount+"mB");
                }
            }
            if(powerOut>0)products.add(powerOut+"FE");
            boolean finished=!products.isEmpty() && (!plan.generatePower || (!controller.hasActiveRecipe() && activeTicks>0));
            if(finished){
                return "PASS recipe="+plan.recipe.getRegistryName()+" formed=true activeTicks="+activeTicks+" input="+plan.inputs+
                        " inputSlots="+(input==null?0:input.getSlots())+" fluids="+fluidNames(plan.drains)+" fedBatches="+fedBatches+" consumedFE="+
                        (supply==null?0:powerIn-supply.getEnergyStored())+" output="+products;
            }
            if(fedBatches==0 || (!plan.guaranteed && !controller.hasActiveRecipe() &&
                    tick%100==0 && activeTicks>0 && fedBatches<20)) feed();
            if(tick>Math.max(1200,plan.recipe.getRecipeTotalTickTime()*(plan.guaranteed?2:20)+500))
                throw new IllegalStateException("No product, activeTicks="+activeTicks+" status="+controller.getCraftingStatus().getUnlocMessage()+" recipe="+plan.recipe.getRegistryName());
            return null;
        }
    }

    private static List<String> fluidNames(List<FluidStack> fluids){
        List<String> names=new ArrayList<>();
        for(FluidStack s:fluids)names.add(s.getFluid().getName()+"="+s.amount+"mB");
        return names;
    }

    public static boolean run(WorldServer w,EntityPlayerMP player,BlockPos origin,int tick,BiConsumer<String,String> record){
        if(tick==0){
            trials.clear();
            Set<String> seen=new TreeSet<>();
            List<DynamicMachine> machines=new ArrayList<>();
            for(DynamicMachine m:MachineRegistry.getRegistry())machines.add(m);
            machines.sort(Comparator.comparing(m->m.getRegistryName().toString()));
            for(int i=0;i<machines.size();i++){
                DynamicMachine m=machines.get(i);
                String id=m.getRegistryName().toString();
                seen.add(id);
                if(!MachineSuite.selected("modular/"+id))continue;
                try{
                    Trial trial=new Trial(m,origin.func_177982_a(-21+i%4*14,0,-21+i/4*14));
                    trial.build(w);trials.add(trial);
                }catch(IllegalArgumentException e){record.accept(id,"UNTESTED "+e);}
                catch(RuntimeException e){record.accept(id,"FAIL setup "+e);}
            }
            for(String id:expected)
                if(MachineSuite.selected("modular/"+DOMAIN+id)&&!seen.contains(DOMAIN+id))
                    record.accept(DOMAIN+id,"FAIL configured machine missing from runtime registry");
            FlowQa.log("MM_ALL configured="+expected.size()+" runtime="+seen);
        }
        boolean complete=true;
        for(Trial trial:trials)if(!trial.done){
            String status;
            try{status=trial.observe(tick);}catch(RuntimeException e){status="FAIL "+e;}
            if(status!=null){record.accept(trial.id,status);trial.done=true;}else complete=false;
        }
        return complete;
    }
}
