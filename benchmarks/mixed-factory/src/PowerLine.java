package qa.flow;

import cofh.thermalexpansion.block.machine.BlockMachine;
import cofh.thermalexpansion.block.machine.TileFurnace;
import erogenousbeef.bigreactors.common.multiblock.MultiblockReactor;
import erogenousbeef.bigreactors.common.multiblock.tileentity.TileEntityReactorAccessPort;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.OreDictionary;

/** Passive reactors power RF furnaces through actual adjacent taps. Chests and hoppers do the item IO. */
public final class PowerLine {
    private static final PowerLine[] plants = new PowerLine[4];
    private final int x;
    private final int z = 316;
    private TileEntityReactorAccessPort port;
    private TileFurnace furnace;
    private IInventory output;
    private MultiblockReactor reactor;
    private int operating, drawTicks;
    private double generated, consumed;
    private PowerLine(int x) { this.x = x; }
    private BlockPos pos(int dx, int dy, int dz) {return new BlockPos(x+dx,172+dy,z+dz);}
    private static Block block(String id) {
        Block b = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(id));
        if (b==null || b==Blocks.field_150350_a) throw new IllegalStateException("Missing "+id);
        return b;
    }
    static ItemStack fuelStack(int count) {
        ItemStack stack = new ItemStack(ForgeRegistries.ITEMS.getValue(new ResourceLocation("bigreactors:ingotmetals")), count, 0);
        if (stack.func_190926_b()) {
            stack = OreDictionary.getOres("ingotYellorium").stream().filter(item -> !item.func_190926_b())
                    .findFirst().orElseThrow(() -> new IllegalStateException("No registered yellorium ingot")).func_77946_l();
            stack.func_190920_e(count);
        }
        return stack;
    }
    public static void setup(WorldServer w,EntityPlayerMP player) {
        for (int i=0;i<plants.length;i++){
            plants[i]=new PowerLine(-150+i*13);
            plants[i].build(w,player);
        }
        FlowQa.log("power setup 4 Extreme Reactors 5x5x5, each has 4 columns, RF tap, hopper-fed furnace and output chest");
    }
    private void build(WorldServer w,EntityPlayerMP player) {
        Block casing=block("bigreactors:reactorcasing"), glass=block("bigreactors:reactorglass");
        for(int dx=-2;dx<=2;dx++)for(int dy=0;dy<5;dy++)for(int dz=-2;dz<=2;dz++){
            boolean sideX=Math.abs(dx)==2, sideZ=Math.abs(dz)==2, end=dy==0||dy==4;
            boolean rod=Math.abs(dx)==1&&Math.abs(dz)==1;
            Block part=null;
            if(end||sideX||sideZ){
                part=casing;
                if(!end && !sideX && sideZ) part=glass;
                if(dy==4&&rod) part=block("bigreactors:reactorcontrolrod");
                if(dx==-1&&dy==2&&dz==2) part=block("bigreactors:reactorcontroller");
                if(dx==0&&dy==2&&dz==2) part=block("bigreactors:reactorpowertaprf");
                if(dx==1&&dy==2&&dz==2) part=block("bigreactors:reactoraccessport");
            }else if(rod)part=block("bigreactors:reactorfuelrod");
            if(part!=null)w.func_180501_a(pos(dx,dy,dz),part.func_176203_a(0),3);
        }
        port=(TileEntityReactorAccessPort)w.func_175625_s(pos(1,2,2));
        Block machine=block("thermalexpansion:machine");
        int meta=BlockMachine.Type.FURNACE.getMetadata();
        IBlockState state=machine.func_176203_a(meta);
        BlockPos at=pos(0,2,3);
        w.func_180501_a(at,state,3);
        ItemStack stack=new ItemStack(machine,1,meta);
        NBTTagCompound nbt=new NBTTagCompound();nbt.func_74774_a("Level",(byte)0);stack.func_77982_d(nbt);
        machine.func_180633_a(w,at,state,player,stack);
        furnace=(TileFurnace)w.func_175625_s(at);
        furnace.setSide(EnumFacing.UP.ordinal(),1); furnace.setSide(EnumFacing.DOWN.ordinal(),2); furnace.setTransferOut(true);
        w.func_180501_a(pos(0,1,3),Blocks.field_150486_ae.func_176223_P(),3);
        output=(IInventory)w.func_175625_s(pos(0,1,3));
        w.func_180501_a(pos(0,3,3),block("minecraft:hopper").func_176203_a(0),3);
        w.func_180501_a(pos(0,4,3),Blocks.field_150486_ae.func_176223_P(),3);
    }
    public static void tick(WorldServer w,int t) {
        for(PowerLine l:plants){
            if(t==1){
                l.reactor=l.port.getReactorController();
                if(l.reactor==null||!l.reactor.isAssembled())throw new IllegalStateException("Reactor formation "+l.x+" "+(l.reactor==null?"no controller":l.reactor.getLastError()));
                ItemStack fuel = fuelStack(12);
                if(!l.port.getItemStackHandler(true).insertItem(0,fuel,false).func_190926_b())throw new IllegalStateException("Reactor fuel rejected "+fuel);
                l.reactor.setActive(true);
                IInventory supply=(IInventory)w.func_175625_s(l.pos(0,4,3));
                supply.func_70299_a(0,new ItemStack(Blocks.field_150354_m,48));
            }
            if(l.reactor.getEnergyGeneratedLastTick()>0){l.operating++;l.generated+=l.reactor.getEnergyGeneratedLastTick();}
            l.consumed+=l.reactor.getFuelConsumedLastTick();
            if(l.furnace.getInfoEnergyStored()>0)l.drawTicks++;
            if(t==80)FlowQa.log("power stage x="+l.x+" active="+l.reactor.getActive()+" fuel="+l.reactor.getFuelAmount()+" power="+l.reactor.getEnergyGeneratedLastTick()+" furnaceRF="+l.furnace.getInfoEnergyStored());
        }
    }
    public static void finish(WorldServer w) {
        for(PowerLine l:plants){
            int glass=0;
            for(int s=0;s<l.output.func_70302_i_();s++){
                ItemStack st=l.output.func_70301_a(s);
                if(!st.func_190926_b()&&st.func_77969_a(new ItemStack(Blocks.field_150359_w)))glass+=st.func_190916_E();
            }
            FlowQa.log("power result x="+l.x+" formed="+l.reactor.isAssembled()+" generatingTicks="+l.operating+" producedRF="+(long)l.generated+" fuelConsumed_mB="+l.consumed+" poweredFurnaceTicks="+l.drawTicks+" glassInChest="+glass);
            if(!l.reactor.isAssembled()||l.operating<200||l.consumed<=0||l.drawTicks<40||glass==0)throw new IllegalStateException("Power link failed at "+l.x);
        }
    }
}
