package qa.flow;

import cofh.thermalexpansion.block.storage.BlockCell;
import cofh.thermalexpansion.block.storage.TileCell;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import mekanism.common.MekanismFluids;
import mekanism.api.gas.GasStack;
import mekanism.api.gas.IGasHandler;
import mekanism.api.lasers.ILaserReceptor;
import mekanism.common.block.states.BlockStateBasic.BasicBlockType;
import mekanism.common.block.states.BlockStateMachine.MachineType;
import mekanism.common.tile.*;
import mekanism.generators.common.FusionReactor;
import mekanism.generators.common.GeneratorsItems;
import mekanism.generators.common.content.turbine.SynchronizedTurbineData;
import mekanism.generators.common.block.states.BlockStateGenerator.GeneratorType;
import mekanism.generators.common.block.states.BlockStateReactor.ReactorBlockType;

import net.minecraftforge.energy.CapabilityEnergy;
import mekanism.generators.common.tile.turbine.*;
import erogenousbeef.bigreactors.common.multiblock.IInputOutputPort.Direction;
import erogenousbeef.bigreactors.common.multiblock.MultiblockReactor;
import erogenousbeef.bigreactors.common.multiblock.MultiblockTurbine;
import erogenousbeef.bigreactors.common.multiblock.tileentity.*;

import static mekanism.common.block.states.BlockStateBasic.BasicBlockType.*;

public final class TechAll {
    private static final int REACTOR_FUEL_INGOTS = 12;
    private static final double IGNITION_LASER_JOULES = 2_000_000_000D;

    private enum Machine {
        TANK("mekanism:dynamic_tank"), MATRIX("mekanism:induction_matrix"),
        EVAPORATOR("mekanism:thermal_evaporation"), BOILER("mekanism:thermoelectric_boiler"),
        MEK_TURBINE("mekanismgenerators:industrial_turbine"), FUSION("mekanismgenerators:fusion_reactor"),
        PASSIVE("bigreactors:passive_reactor"), ACTIVE("bigreactors:active_reactor"),
        ER_TURBINE("bigreactors:turbine"), TELEPORT("mekanism:teleporter"),
        MEK_TURBINE_EXPORT("mekanismgenerators:industrial_turbine-power-export");
        final String id;
        Machine(String id) { this.id=id; }
    }

    private static final List<TechAll> rigs = new ArrayList<>();
    private final Machine machine;
    private final WorldServer world;
    private final BlockPos base;
    private int accepted;
    private double fuelConsumed;
    private double generatedEnergy;
    private int steamDrained;
    private int fusionFuelBefore;
    private int capsuleFuel;
    private double fusionEnergyBefore;
    private double coldPlasmaTemp;
    private double peakPlasmaTemp;
    private boolean capsuleVaporized;
    private boolean burningObserved;
    private TileCell turbineLoad;
    private EntityItem passenger;
    private boolean done;

    private TechAll(Machine machine, WorldServer world, BlockPos base) {
        this.machine=machine; this.world=world; this.base=base;
    }

    public static boolean run(WorldServer w, EntityPlayerMP player, BlockPos origin, int tick,
                              BiConsumer<String,String> record) {
        if (tick==0) {
            rigs.clear();
            for (Machine m : Machine.values()) {
                if (!MachineSuite.selected("technology/" + m.id)) continue;
                rigs.add(new TechAll(m,w,origin.func_177982_a((m.ordinal()%4)*12,0,(m.ordinal()/4)*12)));
            }
        }
        boolean allDone=true;
        for (TechAll rig:rigs) {
            if (rig.done) continue;
            try {
                if (tick==0) rig.build();
                if (tick==60) rig.start(player);
                int firstSample = rig.machine == Machine.FUSION ? 61 : 62;
                String result = tick >= firstSample ? rig.result() : null;
                if (result!=null || tick>=360) {
                    record.accept(rig.machine.id, result != null ? "PASS " + result
                            : "FAIL no operational output within 360 ticks. " + rig.diagnostics());
                    rig.done=true;
                }
            } catch (RuntimeException | LinkageError e) {
                record.accept(rig.machine.id,"FAIL tick="+tick+" "+e);
                rig.done=true;
            }
            allDone &= rig.done;
        }
        return allDone;
    }

    private BlockPos at(int x,int y,int z) { return base.func_177982_a(x,y,z); }
    private TileEntity tile(int x,int y,int z) { return world.func_175625_s(at(x,y,z)); }
    private void put(int x,int y,int z,IBlockState state) {
        world.func_180501_a(at(x,y,z),state,3);
    }
    private static IBlockState state(ItemStack item) {
        require(!item.func_190926_b(),"empty structure component stack");
        Block b=Block.func_149634_a(item.func_77973_b());
        require(b!=Blocks.field_150350_a,"component is not a block: "+item);
        return b.func_176203_a(item.func_77960_j());
    }
    private static IBlockState state(BasicBlockType type) { return state(type.getStack(1)); }
    private static IBlockState state(GeneratorType type) { return state(type.getStack()); }
    private static IBlockState state(ReactorBlockType type) { return state(type.getStack(1)); }
    private static IBlockState registered(String name) {
        Block b=ForgeRegistries.BLOCKS.getValue(new ResourceLocation("bigreactors",name));
        require(b!=null && b!=Blocks.field_150350_a,"missing bigreactors:"+name);
        return b.func_176203_a(0);
    }
    private static void require(boolean b,String message) {
        if (!b) throw new IllegalStateException(message);
    }
    private void shell(int width,int height,int depth,IBlockState walls) {
        for(int x=0;x<width;x++) for(int y=0;y<height;y++) for(int z=0;z<depth;z++)
            put(x,y,z, x==0 || y==0 || z==0 || x==width-1 || y==height-1 || z==depth-1 ? walls : Blocks.field_150350_a.func_176223_P());
    }
    private void build() {
        switch(machine) {
        case TANK:
            shell(3,3,3,state(DYNAMIC_TANK)); put(1,1,0,state(DYNAMIC_VALVE)); break;
        case MATRIX:
            shell(4,3,3,state(INDUCTION_CASING)); put(1,1,1,state(INDUCTION_CELL));
            put(2,1,1,state(INDUCTION_PROVIDER)); put(1,1,0,state(INDUCTION_PORT));
            put(2,1,0,state(INDUCTION_PORT)); break;
        case EVAPORATOR:
            shell(4,5,4,state(THERMAL_EVAPORATION_BLOCK));
            for(int x=1;x<3;x++) for(int z=1;z<3;z++) put(x,4,z,Blocks.field_150350_a.func_176223_P());
            put(1,4,0,state(THERMAL_EVAPORATION_CONTROLLER));
            ((TileEntityThermalEvaporationController)tile(1,4,0)).setFacing(EnumFacing.NORTH);
            put(2,2,0,state(THERMAL_EVAPORATION_VALVE)); break;
        case BOILER:
            shell(4,6,4,state(BOILER_CASING)); put(1,1,1,state(SUPERHEATING_ELEMENT));
            for(int x=1;x<3;x++) for(int z=1;z<3;z++) put(x,3,z,state(PRESSURE_DISPERSER));
            put(1,1,0,state(BOILER_VALVE)); put(1,4,0,state(BOILER_VALVE)); break;
        case MEK_TURBINE: case MEK_TURBINE_EXPORT:
            shell(5,6,5,state(GeneratorType.TURBINE_CASING));
            put(2,1,2,state(GeneratorType.TURBINE_ROTOR));
            put(2,2,2,state(GeneratorType.TURBINE_ROTOR));
            for(int y=1;y<=2;y++) {
                TileEntityTurbineRotor rotor=(TileEntityTurbineRotor)tile(2,y,2);
                rotor.addBlade(); rotor.addBlade();
            }
            for(int x=1;x<=3;x++) for(int z=1;z<=3;z++) put(x,3,z,state(PRESSURE_DISPERSER));
            put(2,3,2,state(GeneratorType.ROTATIONAL_COMPLEX));
            put(2,4,2,state(GeneratorType.ELECTROMAGNETIC_COIL));
            put(2,5,2,state(GeneratorType.TURBINE_VENT));
            put(2,1,0,state(GeneratorType.TURBINE_VALVE)); break;
        case FUSION:
            for(int x=-2;x<=2;x++) for(int y=-2;y<=2;y++) for(int z=-2;z<=2;z++){
                int max=Math.max(Math.max(Math.abs(x),Math.abs(y)),Math.abs(z));
                int sum=Math.abs(x)+Math.abs(y)+Math.abs(z);
                IBlockState part=Blocks.field_150350_a.func_176223_P();
                if(max==2 && sum<=4) part=state(sum==4 ? ReactorBlockType.REACTOR_FRAME : ReactorBlockType.REACTOR_GLASS);
                put(2+x,2+y,2+z,part);
            }
            put(2,2,0,state(ReactorBlockType.LASER_FOCUS_MATRIX));
            put(2,2,4,state(ReactorBlockType.REACTOR_PORT));
            put(2,4,2,state(ReactorBlockType.REACTOR_CONTROLLER)); break;
        case PASSIVE: case ACTIVE:
            shell(5,5,5,registered("reactorcasing"));
            // Match the four fuel columns exercised by PowerLine.
            for (int x = 1; x <= 3; x += 2) {
                for (int z = 1; z <= 3; z += 2) {
                    for (int y = 1; y <= 3; y++) put(x,y,z,registered("reactorfuelrod"));
                    put(x,4,z,registered("reactorcontrolrod"));
                }
            }
            put(1,2,0,registered("reactorcontroller")); put(2,2,0,registered("reactoraccessport"));
            put(3,2,0,registered(machine==Machine.ACTIVE ? "reactorcoolantport" : "reactorpowertaprf"));
            if (machine == Machine.ACTIVE) put(3,1,0,registered("reactorcoolantport"));
            break;
        case ER_TURBINE:
            shell(5,5,5,registered("turbinehousing"));
            put(2,4,2,registered("turbinebearing"));
            for(int y=1;y<=3;y++) put(2,y,2,registered("turbinerotorshaft"));
            for(int[] off:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                put(2+off[0],1,2+off[1],ForgeRegistries.BLOCKS.getValue(new ResourceLocation("minecraft:iron_block")).func_176223_P());
                put(2+off[0],2,2+off[1],registered("turbinerotorblade"));
                put(2+off[0],3,2+off[1],registered("turbinerotorblade"));
            }
            put(1,2,0,registered("turbinecontroller")); put(2,2,0,registered("turbinefluidport"));
            put(3,2,0,registered("turbinepowertaprf")); break;
        case TELEPORT:
            for(int off:new int[]{0,6}){
                for(int y=0;y<4;y++) for(int dx=-1;dx<=1;dx++){
                    put(off+dx,y,0,y==0 || y==3 || dx!=0 ? state(TELEPORTER_FRAME) : Blocks.field_150350_a.func_176223_P());
                }
                put(off,0,0,state(MachineType.TELEPORTER.getStack()));
            }
            break;
        }
    }
    private static FluidStack water(int mb) { return new FluidStack(FluidRegistry.WATER,mb); }
    private static FluidStack steam(int mb) {
        FluidStack s=FluidRegistry.getFluidStack("steam",mb); require(s!=null,"missing registered steam"); return s;
    }
    private IFluidHandler fluids(int x,int y,int z) {
        IFluidHandler cap=tile(x,y,z).getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY,EnumFacing.NORTH);
        require(cap!=null,"fluid port has no north handler at "+at(x,y,z)); return cap;
    }
    // The public controller getter is on a class implementing optional IC2 interfaces.
    // Forge strips those interfaces in this pack, so the portable compiler cannot link the class.
    private static Object invoke(TileEntity controller,String name,Class<?>[] types,Object... args) {
        try {
            return controller.getClass().getMethod(name,types).invoke(controller,args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot invoke "+name,e);
        }
    }
    private FusionReactor fusion() {
        return (FusionReactor)invoke(tile(2,4,2),"getReactor",new Class<?>[0]);
    }
    private static int storedFusionFuel(FusionReactor reactor) {
        return reactor.getDeuteriumTank().getStored() + reactor.getTritiumTank().getStored()
                + reactor.getFuelTank().getStored();
    }
    private MultiblockReactor extremeReactor() {
        return ((TileEntityReactorAccessPort)tile(2,2,0)).getReactorController();
    }
    private void start(EntityPlayerMP p) {
        switch(machine) {
        case TANK: accepted=fluids(1,1,0).fill(water(1000),true); break;
        case MATRIX: {
            TileEntityMultiblock<?> in=(TileEntityMultiblock<?>)tile(1,1,0);
            require(in.structure!=null,"induction shell not formed");
            ((mekanism.common.base.IActiveState)tile(2,1,0)).setActive(true);
            accepted=in.getCapability(CapabilityEnergy.ENERGY,EnumFacing.NORTH).receiveEnergy(1000,false); break;
        }
        case EVAPORATOR: {
            TileEntityThermalEvaporationController c=(TileEntityThermalEvaporationController)tile(1,4,0);
            require(c.structured,"evaporation structure rejected");
            accepted=fluids(2,2,0).fill(water(8000),true); break;
        }
        case BOILER: accepted=fluids(1,1,0).fill(water(8000),true); break;
        case MEK_TURBINE: case MEK_TURBINE_EXPORT:
            if (machine == Machine.MEK_TURBINE_EXPORT) {
                ItemStack cell = BlockCell.cell[0].func_77946_l();
                Block block = Block.func_149634_a(cell.func_77973_b());
                IBlockState state = block.func_176203_a(cell.func_77960_j());
                put(2,1,-1,state);
                block.func_180633_a(world,at(2,1,-1),state,p,cell);
                turbineLoad = (TileCell)tile(2,1,-1);
                turbineLoad.setSide(EnumFacing.SOUTH.ordinal(),1);
                require(turbineLoad.getEnergyStored(EnumFacing.SOUTH)==0,"turbine load must start empty");
            }
            accepted=fluids(2,1,0).fill(steam(32000),true);
            break;
        case FUSION: {
            FusionReactor reactor = fusion();
            require(reactor.isFormed(), "fusion frame rejected");
            reactor.setInjectionRate(16);
            IGasHandler port = (IGasHandler)tile(2,2,4);
            int deuterium = port.receiveGas(EnumFacing.SOUTH, new GasStack(MekanismFluids.Deuterium, 1000), true);
            int tritium = port.receiveGas(EnumFacing.SOUTH, new GasStack(MekanismFluids.Tritium, 1000), true);
            require(deuterium > 0 && tritium > 0, "fusion gas port accepted deuterium=" + deuterium + " tritium=" + tritium);
            accepted = deuterium + tritium;
            ItemStack capsule = new ItemStack(GeneratorsItems.Hohlraum);
            capsuleFuel = GeneratorsItems.Hohlraum.getMaxGas(capsule);
            GeneratorsItems.Hohlraum.setGas(capsule, new GasStack(MekanismFluids.FusionFuel, capsuleFuel));
            ((IInventory)tile(2,4,2)).func_70299_a(0,capsule);
            require(reactor.hasHohlraum(), "fusion controller rejected the full Hohlraum");
            fusionFuelBefore = storedFusionFuel(reactor) + capsuleFuel;
            fusionEnergyBefore = reactor.getBufferedEnergy();
            coldPlasmaTemp = reactor.getPlasmaTemp();
            ((ILaserReceptor)tile(2,2,0)).receiveLaserEnergy(IGNITION_LASER_JOULES, EnumFacing.NORTH);
            break;
        }
        case PASSIVE: case ACTIVE: {
            TileEntityReactorAccessPort fuel=(TileEntityReactorAccessPort)tile(2,2,0);
            MultiblockReactor r = fuel.getReactorController();
            require(r != null && r.isAssembled(), "reactor assembly " + (r == null ? "missing controller" : r.getLastError()));
            require(r.isPassivelyCooled() == (machine == Machine.PASSIVE), "unintended reactor cooling mode");
            ItemStack ingots = PowerLine.fuelStack(REACTOR_FUEL_INGOTS);
            require(fuel.getItemStackHandler(true).insertItem(0,ingots,false).func_190926_b(),"fuel port rejected ingots");
            if (machine == Machine.ACTIVE) {
                ((TileEntityReactorCoolantPort)tile(3,2,0)).setDirection(Direction.Input, true);
                ((TileEntityReactorCoolantPort)tile(3,1,0)).setDirection(Direction.Output, true);
                accepted = fluids(3,2,0).fill(water(16000),true);
            } else accepted = REACTOR_FUEL_INGOTS;
            r.setActive(true);
            break;
        }
        case ER_TURBINE: {
            MultiblockTurbine t=((TileEntityTurbineController)tile(1,2,0)).getTurbine();
            require(t!=null && t.isAssembled(),"turbine assembly "+(t==null?"missing controller":t.getLastError()));
            accepted=fluids(2,2,0).fill(steam(16000),true); t.setActive(true); break;
        }
        case TELEPORT:
            for(int x:new int[]{0,6}){
                TileEntity tel=tile(x,0,0);
                require(Boolean.TRUE.equals(invoke(tel,"hasFrame",new Class<?>[0])),"incomplete teleporter at "+x);
                ((mekanism.common.security.ISecurityTile)tel).getSecurity().setOwnerUUID(p.func_110124_au());
                invoke(tel,"setFrequency",new Class<?>[]{String.class,boolean.class},"gc112_qa_"+base.func_177958_n()+"_"+base.func_177952_p(),true);
                mekanism.api.energy.IStrictEnergyStorage energy=(mekanism.api.energy.IStrictEnergyStorage)tel;
                energy.setEnergy(energy.getMaxEnergy());
            }
            passenger=new EntityItem(world,base.func_177958_n()+.5,base.func_177956_o()+1.15,base.func_177952_p()+.5,new ItemStack(Items.field_151045_i));
            passenger.func_174871_r(); require(world.func_72838_d(passenger),"entity input rejected"); return;
        }
        require(accepted>0,"formed fixture accepted no input");
    }
    private SynchronizedTurbineData turbineData() {
        return (SynchronizedTurbineData)((TileEntityMultiblock<?>)tile(2,1,0)).structure;
    }

    private String result() {
        switch(machine){
        case TANK: {
            FluidStack out=fluids(1,1,0).drain(accepted,true);
            if(out!=null && out.getFluid()==FluidRegistry.WATER && out.amount==accepted) return "stored and drained water mB="+out.amount;
            break;
        }
        case MATRIX: {
            int out=tile(2,1,0).getCapability(CapabilityEnergy.ENERGY,EnumFacing.NORTH).extractEnergy(accepted,false);
            if(out==accepted) return "charged and discharged via separate ports FE="+out; break;
        }
        case EVAPORATOR: {
            TileEntityThermalEvaporationValve valve=(TileEntityThermalEvaporationValve)tile(2,2,0);
            valve.transferHeatTo(1000);
            FluidStack out=valve.drain(EnumFacing.NORTH,8000,false);
            if(out!=null && out.amount>0 && "brine".equals(out.getFluid().getName())) return "water="+accepted+" brine_mB="+out.amount; break;
        }
        case BOILER: {
            ((TileEntityBoilerValve)tile(1,1,0)).transferHeatTo(1000000);
            FluidStack out=fluids(1,4,0).drain(8000,false);
            if(out!=null && out.amount>0 && "steam".equals(out.getFluid().getName())) return "water="+accepted+" steam_mB="+out.amount; break;
        }
        case MEK_TURBINE: {
            SynchronizedTurbineData data = turbineData();
            if(data!=null && data.electricityStored>0) return "steam="+accepted+" generated_J="+data.electricityStored; break;
        }
        case MEK_TURBINE_EXPORT: {
            int delivered = turbineLoad.getEnergyStored(EnumFacing.SOUTH);
            SynchronizedTurbineData turbine = turbineData();
            int steamRemaining = turbine == null || turbine.fluidStored == null ? 0 : turbine.fluidStored.amount;
            if (turbine != null && steamRemaining < accepted && delivered > 0) {
                return "steam_accepted_mB=" + accepted + " steam_consumed_mB=" + (accepted - steamRemaining)
                        + " energy_cell_received_FE=" + delivered;
            }
            break;
        }
        case FUSION: {
            FusionReactor reactor = fusion();
            // Ignition can be brief. Keep the evidence until the simulated heat reaches the energy buffer.
            capsuleVaporized |= ((IInventory)tile(2,4,2)).func_70301_a(0).func_190926_b();
            burningObserved |= reactor.isBurning();
            peakPlasmaTemp = Math.max(peakPlasmaTemp, reactor.getPlasmaTemp());
            int remaining = storedFusionFuel(reactor) + (capsuleVaporized ? 0 : capsuleFuel);
            fuelConsumed = Math.max(fuelConsumed, fusionFuelBefore - remaining);
            generatedEnergy = Math.max(generatedEnergy, reactor.getBufferedEnergy() - fusionEnergyBefore);
            if (reactor.isFormed() && capsuleVaporized && peakPlasmaTemp >= FusionReactor.burnTemperature
                    && fuelConsumed > capsuleFuel && generatedEnergy > 0) return diagnostics();
            break;
        }
        case PASSIVE: case ACTIVE: {
            MultiblockReactor r = extremeReactor();
            fuelConsumed += r.getFuelConsumedLastTick();
            if (machine == Machine.ACTIVE) {
                FluidStack out = fluids(3,1,0).drain(steam(4000), true);
                if (out != null && "steam".equals(out.getFluid().getName())) steamDrained += out.amount;
            } else generatedEnergy += r.getEnergyGeneratedLastTick();
            if (r.isAssembled() && r.getActive() && fuelConsumed > 0
                    && (machine == Machine.ACTIVE ? steamDrained > 0 : generatedEnergy > 0)) return diagnostics();
            break;
        }
        case ER_TURBINE:{
            MultiblockTurbine t=((TileEntityTurbineController)tile(1,2,0)).getTurbine();
            if(t.getRotorSpeed()>0 && t.getEnergyGeneratedLastTick()>0) return "steam="+accepted+" rpm="+t.getRotorSpeed()+" generated_RF_per_tick="+t.getEnergyGeneratedLastTick(); break;
        }
        case TELEPORT:
            if(passenger!=null && passenger.field_70165_t>base.func_177958_n()+5 && passenger.field_70165_t<base.func_177958_n()+8)
                return "transported item="+passenger.func_92059_d()+" to linked frame x="+passenger.field_70165_t;
            break;
        }
        return null;
    }

    private String diagnostics() {
        switch (machine) {
        case FUSION: {
            FusionReactor reactor = fusion();
            return "formed=" + reactor.isFormed() + " gas_accepted=" + accepted
                    + " injection_rate=" + reactor.getInjectionRate() + " laser_J=" + IGNITION_LASER_JOULES
                    + " vaporized_hohlraum=" + capsuleVaporized + " burning_observed=" + burningObserved
                    + " fuel_consumed=" + (int)fuelConsumed + " peak_generated_J=" + generatedEnergy
                    + " plasma_before=" + coldPlasmaTemp + " plasma_peak=" + peakPlasmaTemp
                    + " casing_now=" + reactor.getCaseTemp() + " ignition_temperature=" + FusionReactor.burnTemperature;
        }
        case PASSIVE: case ACTIVE: {
            MultiblockReactor reactor = extremeReactor();
            String state = "formed=" + reactor.isAssembled() + " active=" + reactor.getActive()
                    + " fuel_rods=" + reactor.getFuelRodCount() + " inserted_ingots=" + REACTOR_FUEL_INGOTS
                    + " fuel_remaining_mB=" + reactor.getFuelAmount() + " fuel_consumed_mB=" + fuelConsumed
                    + " fuel_heat=" + reactor.getFuelHeat() + " casing_heat=" + reactor.getReactorHeat();
            if (machine == Machine.PASSIVE) return state + " generated_RF=" + generatedEnergy;
            return state + " water_accepted_mB=" + accepted
                    + " coolant_remaining_mB=" + reactor.getCoolantContainer().getCoolantAmount()
                    + " vapor_remaining_mB=" + reactor.getCoolantContainer().getVaporAmount()
                    + " steam_drained_mB=" + steamDrained;
        }
        case MEK_TURBINE_EXPORT: {
            SynchronizedTurbineData turbine = turbineData();
            return "steam_accepted_mB=" + accepted + " buffered_J=" + (turbine == null ? 0 : turbine.electricityStored)
                    + " energy_cell_received_FE=" + turbineLoad.getEnergyStored(EnumFacing.SOUTH);
        }
        default: return "accepted=" + accepted;
        }
    }
}
