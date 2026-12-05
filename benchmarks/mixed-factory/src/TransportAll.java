package qa.flow;

import cofh.thermalexpansion.block.storage.BlockCell;
import cofh.thermalexpansion.block.storage.BlockTank;
import cofh.thermalexpansion.block.storage.TileCell;
import crazypants.enderio.base.item.coordselector.TelepadTarget;
import crazypants.enderio.machines.machine.teleport.telepad.BlockTelePad;
import crazypants.enderio.machines.machine.teleport.telepad.TileTelePad;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import mcjty.rftools.blocks.teleporter.DialingDeviceTileEntity;
import mcjty.rftools.blocks.teleporter.MatterReceiverTileEntity;
import mcjty.rftools.blocks.teleporter.MatterTransmitterTileEntity;
import mcjty.rftools.blocks.teleporter.TeleportationTools;
import mcjty.rftools.blocks.teleporter.TeleporterSetup;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import org.dave.compactmachines3.init.Blockss;
import org.dave.compactmachines3.reference.EnumMachineSize;
import org.dave.compactmachines3.tile.TileEntityMachine;
import org.dave.compactmachines3.world.WorldSavedDataMachines;
import org.dave.compactmachines3.world.tools.DimensionTools;
import org.dave.compactmachines3.world.tools.StructureTools;

final class TransportAll {
    private static List<MachineTrial> trials;
    private static int stage, started;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String,String> record) {
        if (tick == 0) {
            trials = new ArrayList<>(Arrays.asList(new MatterTeleport(origin),
                new EnderTelepad(origin.func_177982_a(16, 0, 16)), new CompactItemTunnel(origin.func_177982_a(32, 0, 0)),
                new CompactUtilityTunnels(origin.func_177982_a(40, 0, 0)),
                new TransportStructures.TravelAnchor(origin.func_177982_a(0, 0, 16)),
                new TransportStructures.Shield(origin.func_177982_a(0, 0, 28)),
                new TransportStructures.Screens(origin.func_177982_a(12, 0, 28)),
                new TransportStructures.Miniaturization(origin.func_177982_a(24, 0, 28))));
            trials.removeIf(trial -> !MachineSuite.selected("transport/" + trial.id));
            stage = started = 0;
        }
        if (stage >= trials.size()) return true;
        int age = tick - started;
        MachineTrial trial = trials.get(stage);
        int timeout = trial instanceof TransportStructures.Miniaturization ? 560 : 420;
        if (MachineTrial.update(Collections.singletonList(trial), world, player, age, timeout, record)) {
            stage++;
            started = tick + 1;
        }
        return stage == trials.size();
    }

    private static void move(EntityPlayerMP player, BlockPos floor) {
        player.field_71135_a.func_147364_a(floor.func_177958_n() + 0.5,
            floor.func_177956_o() + 1.0, floor.func_177952_p() + 0.5, 0, 0);
    }

    private static class MatterTeleport extends MachineTrial {
        private final BlockPos receiverAt, dialerAt;
        private MatterTransmitterTileEntity transmitter;
        private MatterReceiverTileEntity receiver;
        private long startPower;
        private int dialStatus;

        MatterTeleport(BlockPos base) {
            super("rftools/matter-transmitter-receiver", base);
            receiverAt = base.func_177982_a(12, 0, 0);
            dialerAt = base.func_177982_a(0, 0, 2);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                world.func_175656_a(base, TeleporterSetup.matterTransmitterBlock.func_176223_P());
                world.func_175656_a(receiverAt, TeleporterSetup.matterReceiverBlock.func_176223_P());
                world.func_175656_a(dialerAt, TeleporterSetup.dialingDeviceBlock.func_176223_P());
                transmitter = (MatterTransmitterTileEntity)world.func_175625_s(base);
                receiver = (MatterReceiverTileEntity)world.func_175625_s(receiverAt);
                transmitter.modifyEnergyStored(transmitter.getMaxEnergyStored());
                receiver.modifyEnergyStored(receiver.getMaxEnergyStored());
                receiver.setName("QA matter receiver");
                return null;
            }
            if (tick == 2) {
                DialingDeviceTileEntity dialer = (DialingDeviceTileEntity)world.func_175625_s(dialerAt);
                dialer.modifyEnergyStored(dialer.getMaxEnergyStored());
                receiver.updateDestination();
                int dim = world.field_73011_w.getDimension();
                dialStatus = TeleportationTools.dial(world, dialer, player.func_70005_c_(), base, dim, receiverAt, dim, true);
                if (!transmitter.isDialed()) return "FAIL transmitter did not dial status=" + dialStatus;
                startPower = transmitter.getStoredPower();
                move(player, base);
                return null;
            }
            if (tick > 2 && player.field_70170_p == world && player.func_180425_c().equals(receiverAt.func_177984_a())) {
                long used = startPower - transmitter.getStoredPower();
                return (used > 0 ? "PASS" : "FAIL") + " dial=" + dialStatus + " dimension="
                    + world.field_73011_w.getDimension() + " arrived=" + player.func_180425_c() + " transmitterUsed=" + used;
            }
            return null;
        }

        String timeout() {
            return "FAIL receiver was not reached after dialing status=" + dialStatus
                + " transmitterPower=" + transmitter.getStoredPower();
        }
    }

    private static class EnderTelepad extends MachineTrial {
        private final BlockPos destinationFloor;
        private TileTelePad master;
        private int startEnergy, startFluid;

        EnderTelepad(BlockPos base) {
            super("enderio/telepad-3x3", base);
            destinationFloor = base.func_177982_a(12, 0, 0);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                BlockTelePad pad = (BlockTelePad)Block.func_149684_b("enderio:block_tele_pad");
                for (int z = -1; z <= 1; z++) {
                    for (int x = -1; x <= 1; x++) {
                        BlockPos at = base.func_177982_a(x, 0, z);
                        IBlockState placement = pad.func_180642_a(world, at, EnumFacing.UP, 0.5f, 0.5f, 0.5f, 0, player);
                        world.func_175656_a(at, placement);
                    }
                }
                world.func_175656_a(destinationFloor, Blocks.field_150348_b.func_176223_P());
                return null;
            }
            if (tick == 2) {
                master = (TileTelePad)world.func_175625_s(base);
                TileTelePad edge = (TileTelePad)world.func_175625_s(base.func_177982_a(1, 0, 1));
                if (!master.isMaster() || !edge.inNetwork() || edge.getMaster() != master) {
                    return "FAIL placed 3x3 did not form a common master";
                }
                master.setTarget(new TelepadTarget(destinationFloor.func_177984_a(), world.field_73011_w.getDimension()));
                master.getEnergy().setEnergyStored(master.getEnergy().getMaxEnergyStored());
                startEnergy = master.getEnergy().getEnergyStored();
                if (master.isFluidEnabled()) {
                    startFluid = master.getTank().fill(new FluidStack(master.getFluidType(), 1000), true);
                }
                move(player, base);
                edge.teleportSpecific(player);
                return null;
            }
            if (tick > 2 && player.field_70170_p == world
                && player.func_180425_c().func_177951_i(destinationFloor.func_177984_a()) <= 1) {
                int used = startEnergy - master.getEnergy().getEnergyStored();
                int drained = startFluid - master.getFluidAmount();
                boolean ok = used > 0 && (!master.isFluidEnabled() || drained > 0);
                return (ok ? "PASS" : "FAIL") + " formed=true arrived=" + player.func_180425_c()
                    + " dimension=" + world.field_73011_w.getDimension() + " energyUsed=" + used + " fluidUsed_mB=" + drained;
            }
            return null;
        }

        String timeout() {
            return "FAIL telepad destination was not reached energy=" + master.getEnergy().getEnergyStored()
                + " progress=" + master.getProgress() + " fluid_mB=" + master.getFluidAmount();
        }
    }
    private abstract static class CompactRoom extends MachineTrial {
        private final BlockPos standing;
        TileEntityMachine machine;
        WorldServer inside;
        private boolean entered;
        String transferred;

        CompactRoom(String id, BlockPos base) {
            super(id, base);
            standing = base.func_177982_a(0, 0, 2);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                world.func_175656_a(standing, Blocks.field_150348_b.func_176223_P());
                world.func_175656_a(base, Blockss.machine.func_176203_a(EnumMachineSize.SMALL.getMeta()));
                machine = (TileEntityMachine)world.func_175625_s(base);
                machine.setOwner(player);
                move(player, standing);
                if (!org.dave.compactmachines3.world.tools.TeleportationTools.tryToEnterMachine(player, machine)) {
                    return "FAIL machine entry was refused";
                }
                inside = DimensionTools.getServerMachineWorld();
                return null;
            }
            if (!entered && inside != null && player.field_70170_p == inside
                && StructureTools.getCoordsForPos(player.func_180425_c()) == machine.coords) {
                entered = true;
                try {
                    transferred = transfer(world, player);
                } finally {
                    org.dave.compactmachines3.world.tools.TeleportationTools.teleportPlayerOutOfMachine(player);
                }
                return null;
            }
            if (entered && player.field_70170_p == world && player.func_180425_c().func_177951_i(standing) <= 9) {
                return transferred + " room=" + machine.coords + " dimension=" + inside.field_73011_w.getDimension()
                    + " returned=" + player.func_180425_c();
            }
            return null;
        }

        abstract String transfer(WorldServer world, EntityPlayerMP player);

        BlockPos tunnel(int x, int y, int z, EnumFacing outsideFace) {
            BlockPos pos = new BlockPos(machine.coords * 1024 + x, 40 + y, z);
            if (inside.func_180495_p(pos).func_177230_c() != Blockss.wall) {
                throw new IllegalStateException("generated room wall missing at " + pos);
            }
            inside.func_175656_a(pos, Blockss.tunnel.func_176203_a(outsideFace.func_176745_a()));
            WorldSavedDataMachines.INSTANCE.addTunnel(pos, outsideFace);
            return pos;
        }

        String timeout() {
            return "FAIL compact machine round trip did not complete entered=" + entered + " transfer=" + transferred;
        }
    }

    private static class CompactItemTunnel extends CompactRoom {
        CompactItemTunnel(BlockPos base) {
            super("compactmachines3/room-and-item-tunnel", base);
        }

        String transfer(WorldServer world, EntityPlayerMP player) {
            int midpoint = machine.getSize().getDimension() / 2;
            tunnel(0, 2, midpoint, EnumFacing.EAST);
            BlockPos inset = machine.getMachineWorldInsetPos(EnumFacing.EAST);
            inside.func_175656_a(inset, Blocks.field_150486_ae.func_176223_P());
            IItemHandler external = capability(machine, CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.EAST);
            IItemHandler inventory = capability(inside.func_175625_s(inset), CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.WEST);
            ItemStack undelivered = external.insertItem(0, new ItemStack(Items.field_151045_i, 4), false);
            int inserted = 4 - undelivered.func_190916_E();
            ItemStack received = inventory.extractItem(0, 4, false);
            int extracted = received.func_77973_b() == Items.field_151045_i ? received.func_190916_E() : 0;
            return (inserted == 4 && extracted == 4 ? "PASS" : "FAIL") + " sent=" + inserted + " received=" + extracted;
        }
    }

    private static class CompactUtilityTunnels extends CompactRoom {
        CompactUtilityTunnels(BlockPos base) {
            super("compactmachines3/fluid-and-energy-tunnels", base);
        }

        String transfer(WorldServer world, EntityPlayerMP player) {
            int dimension = machine.getSize().getDimension();
            int midpoint = dimension / 2;
            tunnel(0, 2, midpoint, EnumFacing.EAST);
            BlockPos fluidExit = tunnel(dimension, 2, midpoint, EnumFacing.WEST);
            tunnel(0, 3, midpoint, EnumFacing.NORTH);
            BlockPos energyExit = tunnel(dimension, 3, midpoint, EnumFacing.SOUTH);

            TileEntity internalTank = place(inside, machine.getMachineWorldInsetPos(EnumFacing.EAST), player, BlockTank.tank[0]);
            TileEntity externalTank = place(world, base.func_177972_a(EnumFacing.WEST), player, BlockTank.tank[0]);
            Capability<IFluidHandler> fluid = CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY;
            IFluidHandler fluidInput = capability(machine, fluid, EnumFacing.EAST);
            IFluidHandler fluidOutput = capability(inside.func_175625_s(fluidExit), fluid, EnumFacing.WEST);
            FluidStack water = new FluidStack(FluidRegistry.WATER, 1000);
            int filled = fluidInput.fill(water, true);
            FluidStack moved = capability(internalTank, fluid, EnumFacing.WEST).drain(water, true);
            int exported = moved == null ? 0 : fluidOutput.fill(moved, true);
            FluidStack received = capability(externalTank, fluid, EnumFacing.EAST).drain(water, true);
            int deliveredWater = received == null ? 0 : received.amount;

            TileCell internalCell = (TileCell)place(inside, machine.getMachineWorldInsetPos(EnumFacing.NORTH), player, BlockCell.cell[0]);
            TileCell externalCell = (TileCell)place(world, base.func_177972_a(EnumFacing.SOUTH), player, BlockCell.cell[0]);
            internalCell.setSide(EnumFacing.WEST.ordinal(), 1);
            externalCell.setSide(EnumFacing.NORTH.ordinal(), 1);
            Capability<IEnergyStorage> energy = CapabilityEnergy.ENERGY;
            IEnergyStorage energyInput = capability(machine, energy, EnumFacing.NORTH);
            IEnergyStorage energyOutput = capability(inside.func_175625_s(energyExit), energy, EnumFacing.WEST);
            int initialEnergy = externalCell.getEnergyStored(EnumFacing.NORTH);
            int charged = energyInput.receiveEnergy(64, false);
            int extracted = internalCell.extractEnergy(null, 64, false);
            int exportedEnergy = energyOutput.receiveEnergy(extracted, false);
            int deliveredEnergy = externalCell.getEnergyStored(EnumFacing.NORTH) - initialEnergy;

            boolean ok = filled == 1000 && exported == 1000 && deliveredWater == 1000
                && charged == 64 && extracted == 64 && exportedEnergy == 64 && deliveredEnergy == 64;
            return (ok ? "PASS" : "FAIL") + " water_input_mB=" + filled + " water_exported_mB=" + exported
                + " water_received_mB=" + deliveredWater + " energy_input_FE=" + charged + " energy_extracted_FE=" + extracted
                + " energy_exported_FE=" + exportedEnergy + " energy_received_FE=" + deliveredEnergy;
        }

        private static TileEntity place(WorldServer world, BlockPos pos, EntityPlayerMP player, ItemStack stack) {
            Block block = Block.func_149634_a(stack.func_77973_b());
            IBlockState state = block.func_176203_a(stack.func_77960_j());
            world.func_175656_a(pos, state);
            block.func_180633_a(world, pos, state, player, stack.func_77946_l());
            return world.func_175625_s(pos);
        }
    }

    private static <T> T capability(TileEntity tile, Capability<T> capability, EnumFacing side) {
        T handler = tile.getCapability(capability, side);
        if (handler == null) throw new IllegalStateException("missing tunnel endpoint at " + tile.func_174877_v() + " side=" + side);
        return handler;
    }
}
