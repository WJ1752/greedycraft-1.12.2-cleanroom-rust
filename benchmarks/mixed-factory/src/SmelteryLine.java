package qa.flow;

import cofh.thermalexpansion.block.machine.BlockMachine;
import cofh.thermalexpansion.block.machine.TilePulverizer;
import cofh.thermalexpansion.init.TEBlocks;
import cofh.thermalexpansion.util.managers.machine.PulverizerManager;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import slimeknights.tconstruct.library.TinkerRegistry;
import slimeknights.tconstruct.library.smeltery.ICastingRecipe;
import slimeknights.tconstruct.library.smeltery.MeltingRecipe;
import slimeknights.tconstruct.smeltery.TinkerSmeltery;
import slimeknights.tconstruct.smeltery.block.BlockCasting;
import slimeknights.tconstruct.smeltery.block.BlockMultiblockController;
import slimeknights.tconstruct.smeltery.block.BlockSmelteryIO;
import slimeknights.tconstruct.smeltery.tileentity.TileCasting;
import slimeknights.tconstruct.smeltery.tileentity.TileDrain;
import slimeknights.tconstruct.smeltery.tileentity.TileSmeltery;
import slimeknights.tconstruct.smeltery.tileentity.TileTank;

public final class SmelteryLine {
    static final int FLOOR = 173;
    static final SmelteryLine[] lines = new SmelteryLine[12];
    final int x, z;
    int fed, poured, fuelStart, suppliedRf, lockedStock, lockedOutput, peakStock, restoredOutput;
    TileSmeltery master;
    TileCasting table;
    TileTank fuel;
    IInventory chest, inputHopper, outputHopper;
    TilePulverizer mill;
    IFluidHandler drain;
    static ItemStack ore, ingot, block, dust;
    static FluidStack molten;
    static ICastingRecipe tableRecipe, basinRecipe;
    static PulverizerManager.PulverizerRecipe grinding;
    final boolean grind;
    ICastingRecipe casting;
    ItemStack castProduct;

    private SmelteryLine(int x,int z,boolean grind) {
        this.x=x;this.z=z;this.grind=grind;
        casting=grind?tableRecipe:basinRecipe;
        castProduct=grind?ingot:block;
    }
    private BlockPos at(int dx, int dy, int dz) { return new BlockPos(x+dx, FLOOR+dy, z+dz); }
    private void place(WorldServer w, int dx, int dy, int dz, IBlockState state) {
        w.func_180501_a(at(dx, dy, dz), state, 3);
    }
    private static void check(boolean ok, String msg) {
        if (!ok) throw new IllegalStateException("SmelteryLine: " + msg);
    }
    public static void setup(WorldServer w, EntityPlayerMP p) {
        ItemStack sand = new ItemStack(Item.func_111206_d("sakura:iron_sand"));
        for (ItemStack candidate : new ItemStack[]{sand,new ItemStack(Blocks.field_150366_p),new ItemStack(Items.field_151042_j)}) {
            if (candidate.func_190926_b()) continue;
            MeltingRecipe melt = TinkerRegistry.getMelting(candidate);
            if (melt == null) continue;
            FluidStack fluid = melt.getResult();
            tableRecipe=TinkerRegistry.getTableCasting(TinkerSmeltery.castIngot,fluid.getFluid());
            basinRecipe=TinkerRegistry.getBasinCasting(ItemStack.field_190927_a,fluid.getFluid());
            if(tableRecipe==null || basinRecipe==null || tableRecipe.consumesCast() || tableRecipe.switchOutputs() || basinRecipe.switchOutputs())continue;
            ingot=tableRecipe.getResult(TinkerSmeltery.castIngot,fluid.getFluid());
            block=basinRecipe.getResult(ItemStack.field_190927_a,fluid.getFluid());
            grinding=PulverizerManager.getRecipe(ingot);
            if(grinding==null || block.func_190926_b())continue;
            dust=grinding.getPrimaryOutput();
            if(!dust.func_190926_b()) { ore=candidate;molten=fluid;break; }
        }
        check(ore != null, "pack has no iron-to-ingot melting/casting recipe");
        for (int i=0; i<lines.length; i++) {
            SmelteryLine line = new SmelteryLine(-155+i%4*7,340+i/4*7,i%2==0);
            lines[i] = line;
            line.build(w);
        }
        FlowQa.log("SMELTERY setup lines=12 basins=6 mills=6 hoppers=18 input="+ore+" ingot="+ingot+" block="+block+" dust="+dust+" fluid="+molten.getFluid().getName()+" meltMb="+molten.amount+" ingotMb="+tableRecipe.getFluidAmount()+" blockMb="+basinRecipe.getFluidAmount()+" millRF="+grinding.getEnergy());
    }
    private void build(WorldServer w) {
        IBlockState brick = TinkerSmeltery.searedBlock.func_176223_P();
        IBlockState glass = TinkerSmeltery.searedGlass.func_176223_P();
        for (int dx=-2; dx<=2; dx++) for (int dz=-2; dz<=2; dz++) {
            if (Math.abs(dx)<2 && Math.abs(dz)<2) place(w,dx,0,dz,brick);
            if ((Math.abs(dx)==2) == (Math.abs(dz)==2)) continue;
            place(w,dx,1,dz,brick);
            place(w,dx,2,dz,glass);
        }
        place(w,-1,1,-2,TinkerSmeltery.smelteryIO.func_176223_P().func_177226_a(BlockSmelteryIO.TYPE,BlockSmelteryIO.IOType.DRAIN));
        place(w,1,1,-2,TinkerSmeltery.searedTank.func_176223_P());
        place(w,0,1,-2,TinkerSmeltery.smelteryController.func_176223_P().func_177226_a(BlockMultiblockController.FACING,EnumFacing.NORTH));
        place(w,-1,0,-3,TinkerSmeltery.castingBlock.func_176223_P().func_177226_a(BlockCasting.TYPE,grind?BlockCasting.CastingType.TABLE:BlockCasting.CastingType.BASIN));
        IBlockState hopper=Blocks.field_150438_bZ.func_176223_P().func_177226_a(BlockHopper.field_176430_a,EnumFacing.DOWN);
        int chestY=grind?-4:-2;
        place(w,-1,chestY,-3,Blocks.field_150486_ae.func_176223_P());
        if(grind) {
            place(w,-1,-3,-3,hopper);
            place(w,-1,-2,-3,TEBlocks.blockMachine.func_176203_a(BlockMachine.Type.PULVERIZER.getMetadata()));
            mill=(TilePulverizer)w.func_175625_s(at(-1,-2,-3));
            mill.setFacing(EnumFacing.NORTH.ordinal(),false);
            mill.setTransferIn(false);mill.setTransferOut(false);
            mill.setSide(EnumFacing.UP.ordinal(),1);
            mill.setSide(EnumFacing.DOWN.ordinal(),2);
            check(mill.func_180462_a(0,ingot,EnumFacing.UP) && mill.func_180461_b(1,dust,EnumFacing.DOWN),"invalid hopper sides");
            outputHopper=(IInventory)w.func_175625_s(at(-1,-3,-3));
        }
        place(w,-1,-1,-3,hopper);
        inputHopper=(IInventory)w.func_175625_s(at(-1,-1,-3));
        master = (TileSmeltery)w.func_175625_s(at(0,1,-2));
        fuel = (TileTank)w.func_175625_s(at(1,1,-2));
        fuelStart = fuel.getInternalTank().fill(new FluidStack(FluidRegistry.LAVA,4000),true);
        check(fuelStart>0,"fuel tank refused lava");
        table = (TileCasting)w.func_175625_s(at(-1,0,-3));
        if(grind)table.func_70299_a(0,TinkerSmeltery.castIngot.func_77946_l());
        chest = (IInventory)w.func_175625_s(at(-1,chestY,-3));
        master.checkMultiblockStructure();
    }
    public static void tick(WorldServer w, int t) {
        for (SmelteryLine l : lines) {
            if (l.drain==null) {
                check(l.master.isActive() && l.master.func_70302_i_()>0,"structure not formed at "+l.x+","+l.z);
                TileDrain port = (TileDrain)w.func_175625_s(l.at(-1,1,-2));
                l.drain = port.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY,EnumFacing.NORTH);
                check(l.drain!=null,"formed drain has no fluid handler");
            }
            if(l.grind) {
                l.suppliedRf+=l.mill.receiveEnergy(EnumFacing.UP,1000,false);
                if(t==1201){
                    l.lockedStock=l.stock();l.lockedOutput=count(l.chest,dust);
                    l.place(w,-2,-3,-3,Blocks.field_150451_bX.func_176223_P());
                    check(!w.func_180495_p(l.at(-1,-3,-3)).func_177229_b(BlockHopper.field_176429_b),"redstone did not lock hopper");
                }
                if(t>=1201 && t<=1441)l.peakStock=Math.max(l.peakStock,l.stock());
                if(t==1441){
                    check(count(l.chest,dust)==l.lockedOutput,"locked hopper transferred");
                    w.func_175698_g(l.at(-2,-3,-3));
                    check(w.func_180495_p(l.at(-1,-3,-3)).func_177229_b(BlockHopper.field_176429_b),"hopper did not unlock");
                    l.restoredOutput=count(l.chest,dust);
                    FlowQa.log("MILL JAM x="+l.x+" z="+l.z+" beforeStock="+l.lockedStock+" peakStock="+l.peakStock+" blockedChest="+l.lockedOutput+" unlockChest="+l.restoredOutput);
                }
            }
            if ((t-1)%10==0) {
                for (int slot=0;slot<l.master.func_70302_i_();slot++) {
                    if (!l.master.func_70301_a(slot).func_190926_b()) continue;
                    l.master.func_70299_a(slot,ore.func_77946_l());
                    l.fed++;
                }
            }
            if ((t-1)%4==0) {
                FluidStack transfer = FluidUtil.tryFluidTransfer(l.table.fluidHandler,l.drain,l.casting.getFluidAmount(),true);
                if (transfer!=null) {
                    check(transfer.isFluidEqual(molten),"unexpected fluid at drain");
                    l.poured+=transfer.amount;
                }
            }
        }
    }
    static int count(IInventory inv,ItemStack example) {
        int n=0;
        for(int s=0;s<inv.func_70302_i_();s++){
            ItemStack stack=inv.func_70301_a(s);
            if(!stack.func_190926_b() && stack.func_77969_a(example))n+=stack.func_190916_E();
        }
        return n;
    }
    int stock(){return count(mill,dust)+count(outputHopper,dust);}
    public static void finish(WorldServer w) {
        for (SmelteryLine l:lines) {
            int count=count(l.chest,l.grind?dust:block);
            int used=l.fuelStart-l.fuel.getInternalTank().getFluidAmount();
            int remaining=0;
            for (FluidStack fluid:l.master.getTank().getFluids()) if (fluid.isFluidEqual(molten)) remaining+=fluid.amount;
            int inFurnace=count(l.master,ore);
            int raw=count(l.table,l.castProduct)+count(l.inputHopper,l.castProduct);
            int completedCasts=raw+count;
            int power=0;
            if(l.grind){
                int ground=count+l.stock();
                raw+=count(l.mill,ingot);
                check(ground%dust.func_190916_E()==0,"partial pulverizer batch");
                completedCasts=raw+ground/dust.func_190916_E()*grinding.getInput().func_190916_E();
                power=l.suppliedRf-l.mill.getEnergyStored(EnumFacing.UP);
            }
            int castBalance=l.poured-l.table.tank.getFluidAmount()-completedCasts*l.casting.getFluidAmount()/l.castProduct.func_190916_E();
            int meltBalance=(l.fed-inFurnace)*molten.amount-l.poured-remaining;
            FlowQa.log("SMELTERY x="+l.x+" z="+l.z+" formed="+l.master.isActive()+" slots="+l.master.func_70302_i_()+" inputs="+l.fed+" pendingInput="+inFurnace+" lavaConsumedMb="+used+" pouredMb="+l.poured+" storedMoltenMb="+remaining+" casterMb="+l.table.tank.getFluidAmount()+" castUnits="+completedCasts+" chestProducts="+count+" kind="+(l.grind?"dust":"block")+" usedRF="+power+" meltBalance="+meltBalance+" castBalance="+castBalance+" recoveredDust="+(l.grind?count-l.restoredOutput:0));
            check(l.master.isActive() && used>0 && count>0 && meltBalance==0 && castBalance==0,"production balance at "+l.x+","+l.z);
            if(l.grind)check(power>0 && l.peakStock>l.lockedStock && count>l.restoredOutput,"mill blockage/recovery at "+l.x+","+l.z);
        }
    }
}
