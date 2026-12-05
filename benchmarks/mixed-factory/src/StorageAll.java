package qa.flow;

import codechicken.enderstorage.api.Frequency;
import codechicken.enderstorage.tile.TileFrequencyOwner;
import codechicken.lib.colour.EnumColour;
import cofh.thermalexpansion.block.machine.BlockMachine;
import com.brandon3055.draconicevolution.DEFeatures;
import com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyCoreStabilizer;
import com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyPylon;
import com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyStorageCore;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import mcjty.rftoolspower.blocks.PowerCellTileEntity;
import mcjty.rftoolspower.blocks.PowerCellTileEntity.Mode;
import net.blay09.mods.cookingforblockheads.KitchenMultiBlock;
import net.blay09.mods.cookingforblockheads.api.capability.IKitchenItemProvider;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

final class StorageAll {
    private static final List<MachineTrial> trials = new ArrayList<>();
    private static final EnumFacing[] HORIZONTAL = {EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST};

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick, BiConsumer<String,String> record) {
        if (tick == 0) {
            trials.clear();
            for (int i=0; i<8; i++) {
                trials.add(new Core(origin.func_177982_a((i%4)*28-42, 12, (i/4)*32-34), i+1));
            }
            Block[] cells = {mcjty.rftoolspower.blocks.ModBlocks.cell1Block, mcjty.rftoolspower.blocks.ModBlocks.cell2Block,
                             mcjty.rftoolspower.blocks.ModBlocks.cell3Block};
            for (int i=0; i<cells.length; i++) trials.add(new Cells(origin.func_177982_a(i*8, 2, 20), i+1, cells[i]));
            trials.add(new EnderPair(origin.func_177982_a(-16, 2, 28), false));
            trials.add(new EnderPair(origin.func_177982_a(-16, 2, 36), true));
            trials.add(new Kitchen(origin.func_177982_a(8, 2, 32)));
            trials.removeIf(trial -> !MachineSuite.selected("storage/"+trial.id));
        }
        return MachineTrial.update(trials, world, player, tick, 520, record);
    }

    static class Core extends MachineTrial {
        final int tier;
        Core(BlockPos pos, int tier) { super("draconicevolution/energy-core-tier-"+tier, pos); this.tier=tier; }
        BlockPos pylon(boolean output) { return base.func_177982_a(output ? -6 : 6, -2, 6); }

        TileEnergyPylon connectPylon(WorldServer w, boolean output) {
            BlockPos at = pylon(output);
            TileEnergyPylon tile = (TileEnergyPylon)w.func_175625_s(at);
            if (!tile.validateStructure()) throw new IllegalStateException("pylon and glass failed to form at "+at);
            tile.isOutputMode.value = output;
            for (int n=0; n<8; n++) {
                tile.selectNextCore();
                if (at.func_177973_b(base).equals(tile.coreOffset.vec.getPos())) return tile;
            }
            throw new IllegalStateException("pylon did not link to tier "+tier);
        }

        String step(WorldServer w, EntityPlayerMP player, int tick) {
            int age = tick - (tier-1)*30;
            if (age < 0) return null;
            if (age == 0) {
                w.func_175656_a(base, DEFeatures.energyStorageCore.func_176223_P());
                TileEnergyStorageCore core = (TileEnergyStorageCore)w.func_175625_s(base);
                core.tier.value = (byte)tier;
                core.coreStructure.placeTier(tier);
                for (EnumFacing face : HORIZONTAL) {
                    BlockPos center = base.func_177967_a(face, 9);
                    IBlockState state=DEFeatures.particleGenerator.func_176203_a(2);
                    if (tier>=5) {
                        for (int y=-1; y<=1; y++) for (int side=-1; side<=1; side++) {
                            BlockPos block=center.func_177982_a(face.func_82599_e()*side,y,face.func_82601_c()*side);
                            w.func_175656_a(block,state);
                        }
                    } else w.func_175656_a(center,state);
                    ((TileEnergyCoreStabilizer)w.func_175625_s(center)).onPlaced();
                }
                for (boolean output : new boolean[]{false,true}) {
                    w.func_175656_a(pylon(output), DEFeatures.energyPylon.func_176223_P());
                    w.func_175656_a(pylon(output).func_177984_a(), Blocks.field_150359_w.func_176223_P());
                }
                return null;
            }
            if (age < 20) return null;
            TileEnergyStorageCore core=(TileEnergyStorageCore)w.func_175625_s(base);
            if (!core.validateStructure()) return "FAIL core="+core.coreValid.value+" stabilizers="+core.stabilizersOK.value+" "+core.invalidMessage.value;
            core.activateCore();
            if (!core.active.value) return "FAIL structure did not activate";
            try {
                TileEnergyPylon input=connectPylon(w,false), output=connectPylon(w,true);
                long start=core.getExtendedStorage();
                int received=input.receiveEnergy(EnumFacing.UP,512,false);
                long full=core.getExtendedStorage();
                int sent=output.extractEnergy(EnumFacing.DOWN,128,false);
                long end=core.getExtendedStorage();
                boolean ok=received==512 && full==start+received && sent==128 && end==full-sent;
                return (ok ? "PASS" : "FAIL")+" pylons input="+received+" output="+sent+" stored="+start+","+full+","+end;
            } finally { core.deactivateCore(); }
        }
    }

    static class Cells extends MachineTrial {
        final Block cell;
        int charged;
        long initial;
        Cells(BlockPos pos,int tier,Block cell) { super("rftoolspower/multiblock-cell-tier-"+tier,pos); this.cell=cell; }
        static void setMode(PowerCellTileEntity tile, EnumFacing face, Mode required) {
            for (int i=0; i<3 && tile.getMode(face)!=required; i++) tile.toggleMode(face);
        }
        String step(WorldServer w, EntityPlayerMP player, int tick) {
            BlockPos exit=base.func_177974_f(), receiver=exit.func_177974_f();
            if (tick==0) {
                w.func_175656_a(base,cell.func_176223_P()); w.func_175656_a(exit,cell.func_176223_P());
                Block block=PackFactory.block("thermalexpansion:machine");
                int meta=BlockMachine.Type.FURNACE.getMetadata();
                IBlockState state=block.func_176203_a(meta);
                w.func_175656_a(receiver,state);
                block.func_180633_a(w,receiver,state,player,new ItemStack(block,1,meta));
            }
            if (tick<60) return null;
            PowerCellTileEntity in=(PowerCellTileEntity)w.func_175625_s(base), out=(PowerCellTileEntity)w.func_175625_s(exit);
            IEnergyStorage sink=w.func_175625_s(receiver).getCapability(CapabilityEnergy.ENERGY,EnumFacing.WEST);
            if (in.getNetwork()==null || out.getNetwork()!=in.getNetwork() || !in.getNetwork().isValid()) return null;
            if (charged==0) {
                setMode(in,EnumFacing.WEST,Mode.MODE_INPUT); setMode(out,EnumFacing.EAST,Mode.MODE_OUTPUT);
                initial=sink.getEnergyStored();
                charged=in.getCapability(CapabilityEnergy.ENERGY,EnumFacing.WEST).receiveEnergy(512,false);
                if (charged==0) return null;
            }
            long gained=sink.getEnergyStored()-initial;
            if (gained<charged) return null;
            return (gained==charged ? "PASS" : "FAIL")+" grid="+in.getNetwork().getNetworkId()+" charged="+charged+" delivered="+gained;
        }
    }

    static class EnderPair extends MachineTrial {
        final boolean liquid;
        EnderPair(BlockPos pos, boolean liquid) { super("enderstorage/"+(liquid ? "tank" : "chest"),pos); this.liquid=liquid; }
        String step(WorldServer w, EntityPlayerMP player, int tick) {
            BlockPos remote=base.func_177982_a(12,0,0);
            if (tick==0) {
                String owner="gc112-"+UUID.randomUUID();
                for (BlockPos pos:new BlockPos[]{base,remote}) {
                    w.func_175656_a(pos,codechicken.enderstorage.init.ModBlocks.blockEnderStorage.func_176203_a(liquid?1:0));
                    ((TileFrequencyOwner)w.func_175625_s(pos)).setFreq(new Frequency(EnumColour.RED,EnumColour.BLUE,EnumColour.LIME,owner));
                }
            }
            if (tick<20) return null;
            if (liquid) {
                IFluidHandler input=w.func_175625_s(base).getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY,EnumFacing.UP);
                IFluidHandler output=w.func_175625_s(remote).getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY,EnumFacing.UP);
                int filled=input.fill(new FluidStack(FluidRegistry.WATER,1000),true);
                FluidStack drained=output.drain(new FluidStack(FluidRegistry.WATER,1000),true);
                int amount=drained==null?0:drained.amount;
                return (filled==1000 && amount==1000 ? "PASS" : "FAIL")+" tank water filled="+filled+" remotely drained="+amount;
            }
            IItemHandler input=w.func_175625_s(base).getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY,EnumFacing.UP);
            IItemHandler output=w.func_175625_s(remote).getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY,EnumFacing.UP);
            ItemStack remainder=input.insertItem(0,new ItemStack(Items.field_151042_j,3),false);
            ItemStack delivered=output.extractItem(0,3,false);
            boolean ok=remainder.func_190926_b() && delivered.func_77973_b()==Items.field_151042_j && delivered.func_190916_E()==3 && input.getStackInSlot(0).func_190926_b();
            return (ok ? "PASS" : "FAIL")+" remote iron ingots="+delivered.func_190916_E();
        }
    }

    static class Kitchen extends MachineTrial {
        Kitchen(BlockPos pos) { super("cookingforblockheads/connected-kitchen",pos); }
        String step(WorldServer w, EntityPlayerMP player, int tick) {
            BlockPos fridge=base.func_177982_a(2,0,0);
            if (tick==0) {
                w.func_175656_a(base,net.blay09.mods.cookingforblockheads.block.ModBlocks.cookingTable.func_176223_P());
                w.func_175656_a(base.func_177974_f(),net.blay09.mods.cookingforblockheads.block.ModBlocks.counter.func_176223_P());
                w.func_175656_a(fridge,net.blay09.mods.cookingforblockheads.block.ModBlocks.fridge.func_176223_P());
            }
            if (tick<20) return null;
            ItemStack apple=new ItemStack(Items.field_151034_e,2);
            IItemHandler contents=w.func_175625_s(fridge).getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY,EnumFacing.UP);
            if (!ItemHandlerHelper.insertItemStacked(contents,apple.func_77946_l(),false).func_190926_b()) return "FAIL fridge rejected apples";
            List<IKitchenItemProvider> providers=new KitchenMultiBlock(w,base).getItemProviders(player.field_71071_by);
            for (IKitchenItemProvider provider:providers) for (int slot=0; slot<provider.getSlots(); slot++) {
                if (!ItemStack.func_179545_c(provider.getStackInSlot(slot),apple)) continue;
                ItemStack used=provider.useItemStack(slot,1,false,providers,false);
                boolean ok=used.func_190916_E()==1 && ItemStack.func_179545_c(used,apple) && contents.getStackInSlot(0).func_190916_E()==1;
                return (ok ? "PASS" : "FAIL")+" cooking table retrieved apple across counter, fridge count="+contents.getStackInSlot(0).func_190916_E();
            }
            return "FAIL cooking table did not see fridge inventory";
        }
    }
}
