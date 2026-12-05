package qa.flow;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.definitions.IBlockDefinition;
import appeng.api.definitions.IBlocks;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.*;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.util.AEPartLocation;
import appeng.me.helpers.MachineSource;
import appeng.tile.misc.TileInterface;
import appeng.tile.storage.TileDrive;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;

public final class NetworkAll {
    static final IBlocks BLOCKS = AEApi.instance().definitions().blocks();
    static final IItemStorageChannel ITEMS = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
    private static Future<ICraftingJob> planning;
    private static ICraftingLink link;
    private static boolean submitted;
    private static final String CRAFT_CASE="ae2/crafting-cpu-assembler";

    static void place(WorldServer w, BlockPos pos, IBlockDefinition definition) {
        w.func_180501_a(pos, definition.maybeBlock().get().func_176223_P(), 3);
    }

    static IGridNode node(IGridHost host) {
        return host.getGridNode(AEPartLocation.INTERNAL);
    }

    static IMEMonitor<IAEItemStack> inventory(IGrid grid) {
        IStorageGrid storage = grid.getCache(IStorageGrid.class);
        return storage.getInventory(ITEMS);
    }

    private static ItemStack goldBlockPattern() {
        NBTTagList inputs = new NBTTagList();
        for (int i=0; i<9; i++) {
            ItemStack ingredient = new ItemStack(Items.field_151043_k);
            inputs.func_74742_a(ingredient.func_77955_b(new NBTTagCompound()));
        }
        NBTTagList outputs = new NBTTagList();
        outputs.func_74742_a(new ItemStack(Blocks.field_150340_R).func_77955_b(new NBTTagCompound()));
        NBTTagCompound tag = new NBTTagCompound();
        tag.func_74782_a("in", inputs);
        tag.func_74782_a("out", outputs);
        tag.func_74757_a("crafting", true);
        ItemStack pattern = AEApi.instance().definitions().items().encodedPattern().maybeStack(1).get();
        pattern.func_77982_d(tag);
        return pattern;
    }

    public static boolean run(WorldServer w, EntityPlayerMP p, BlockPos pos, int t, BiConsumer<String,String> record) throws Exception {
        if (t == 0) {
            planning=null; link=null; submitted=false;
            place(w,pos.func_177982_a(-1,0,0),BLOCKS.energyCellCreative());
            place(w,pos,BLOCKS.controller());
            place(w,pos.func_177982_a(1,0,0),BLOCKS.controller());
            place(w,pos.func_177982_a(2,0,0),BLOCKS.drive());
            place(w,pos.func_177982_a(3,0,0),BLOCKS.iface());
            place(w,pos.func_177982_a(4,0,0),BLOCKS.molecularAssembler());
            place(w,pos.func_177982_a(1,0,1),BLOCKS.craftingStorage1k());
            place(w,pos.func_177982_a(1,0,2),BLOCKS.craftingAccelerator());
            TileDrive drive = (TileDrive) w.func_175625_s(pos.func_177982_a(2,0,0));
            drive.getInternalInventory().insertItem(0, AEApi.instance().definitions().items().cell1k().maybeStack(1).get(),false);
        }
        if (t == 60) {
            TileInterface iface = (TileInterface) w.func_175625_s(pos.func_177982_a(3,0,0));
            if (!iface.getInventoryByName("patterns").insertItem(0,goldBlockPattern(),false).func_190926_b())
                throw new IllegalStateException("interface rejected the encoded crafting pattern");
        }
        if (t < 120) return false;
        TileDrive drive = (TileDrive) w.func_175625_s(pos.func_177982_a(2,0,0));
        IGrid grid = node(drive).getGrid();
        IMEMonitor<IAEItemStack> inventory = inventory(grid);
        MachineSource source = new MachineSource(drive);
        if (t == 120) {
            if (MachineSuite.selected("networks/ae2/me-controller-storage")) {
                IAEItemStack input = ITEMS.createStack(new ItemStack(Items.field_151042_j,10));
                boolean inserted = inventory.injectItems(input,Actionable.MODULATE,source) == null;
                IAEItemStack taken = inventory.extractItems(ITEMS.createStack(new ItemStack(Items.field_151042_j)),Actionable.MODULATE,source);
                boolean ok = inserted && taken != null && taken.getStackSize() == 1;
                record.accept("ae2/me-controller-storage",ok ? "PASS inserted 10 iron ingots into ME cell; extracted 1" : "FAIL ME cell transfer");
            }
            if (!MachineSuite.selected("networks/"+CRAFT_CASE)) return true;
            if (inventory.injectItems(ITEMS.createStack(new ItemStack(Items.field_151043_k,9)),Actionable.MODULATE,source)!=null)
                throw new IllegalStateException("ME cell did not accept the crafting input");
            ICraftingGrid crafting = grid.getCache(ICraftingGrid.class);
            IAEItemStack target=ITEMS.createStack(new ItemStack(Blocks.field_150340_R));
            int patterns=crafting.getCraftingFor(target,null,0,w).size();
            FlowQa.log("AE2 crafting patterns="+patterns+" CPUs="+crafting.getCpus().size());
            planning = crafting.beginCraftingJob(w,grid,source,target,null);
        }
        if (!submitted && planning != null && planning.isDone()) {
            ICraftingGrid crafting = grid.getCache(ICraftingGrid.class);
            ICraftingJob job=planning.get();
            link = crafting.submitJob(job,null,null,false,source);
            submitted=true;
            if (job.isSimulation() || link==null) {
                record.accept(CRAFT_CASE,"FAIL job simulation="+job.isSimulation()+" bytes="+job.getByteTotal()+" cpus="+crafting.getCpus());
                return true;
            }
        }
        IAEItemStack target=ITEMS.createStack(new ItemStack(Blocks.field_150340_R));
        if (submitted && inventory.extractItems(target,Actionable.SIMULATE,source)!=null) {
            IAEItemStack out=inventory.extractItems(target,Actionable.MODULATE,source);
            IAEItemStack left=inventory.extractItems(ITEMS.createStack(new ItemStack(Items.field_151043_k,9)),Actionable.SIMULATE,source);
            record.accept(CRAFT_CASE,out!=null && out.getStackSize()==1 && left==null
                    ? "PASS nine gold ingots consumed; submitted CPU job delivered one gold block to ME storage"
                    : "FAIL incomplete product or unconsumed gold ingots");
            return true;
        }
        if (t >= 1200) {
            record.accept(CRAFT_CASE,"FAIL no stored product at tick "+t+" submitted="+submitted+" done="+(link!=null&&link.isDone())+" canceled="+(link!=null&&link.isCanceled()));
            return true;
        }
        return false;
    }
}
