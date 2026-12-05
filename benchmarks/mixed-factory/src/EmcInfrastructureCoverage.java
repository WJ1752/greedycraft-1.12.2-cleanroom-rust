package qa.flow;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.util.AEColor;
import appeng.api.util.AEPartLocation;
import appeng.me.helpers.MachineSource;
import appeng.parts.misc.PartStorageBus;
import appeng.tile.misc.TileInterface;
import appeng.tile.networking.TileCableBus;
import appeng.util.Platform;
import com.latmod.mods.projectex.integration.PersonalEMC;
import com.latmod.mods.projectex.tile.TileLink;
import com.mike_caron.equivalentintegrations.block.transmutation_chamber.TransmutationChamberTileEntity;
import com.mike_caron.equivalentintegrations.item.SoulboundTalisman;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

final class EmcInfrastructureCoverage {
    static final String GROUP = "emc-infrastructure";
    private static final List<Bridge> trials = new ArrayList<>();
    private static int stage, started;

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            trials.clear();
            trials.add(new Bridge(origin, true));
            trials.add(new Bridge(origin.func_177982_a(16, 0, 0), false));
            trials.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
            stage = started = 0;
        }
        if (stage == trials.size()) return true;
        Bridge trial = trials.get(stage);
        if (MachineTrial.update(Collections.singletonList(trial), world, player, tick - started, 600, record)) {
            trial.cleanup(world, player);
            stage++;
            started = tick + 1;
        }
        return stage == trials.size();
    }

    private static final class Bridge extends MachineTrial {
        private final boolean projectEx;
        private final ItemStack material = new ItemStack(Blocks.field_150347_e);
        private final BlockPos endpointAt;
        private IKnowledgeProvider knowledge;
        private NBTTagCompound originalKnowledge;
        private TileInterface terminal;
        private PartStorageBus bus;
        private int phase, changedAt, rounds;
        private long unitEmc;

        Bridge(BlockPos base, boolean projectEx) {
            super(projectEx ? "projectex/refined-link-me-roundtrip"
                    : "equivalentintegrations/chamber-me-roundtrip", base);
            this.projectEx = projectEx;
            endpointAt = base.func_177982_a(2, 0, 0);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                knowledge = PersonalEMC.get(world, player.func_110124_au());
                PackFactory.check(knowledge != null, "player EMC capability is missing");
                originalKnowledge = knowledge.serializeNBT().func_74737_b();
                knowledge.setEmc(0L);
                knowledge.addKnowledge(material);
                unitEmc = ProjectEAPI.getEMCProxy().getValue(material);
                PackFactory.check(unitEmc > 0 && unitEmc * 4 < 10,
                        "fixture must stay below the native chamber efficiency threshold");
                NetworkAll.place(world, base, NetworkAll.BLOCKS.controller());
                NetworkAll.place(world, base.func_177982_a(-1, 0, 0), NetworkAll.BLOCKS.energyCellCreative());
                NetworkAll.place(world, base.func_177982_a(0, 0, 1), NetworkAll.BLOCKS.iface());
                terminal = (TileInterface) world.func_175625_s(base.func_177982_a(0, 0, 1));
                placeEndpoint(world, player);
                NetworkAll.place(world, base.func_177982_a(1, 0, 0), NetworkAll.BLOCKS.multiPart());
                TileCableBus host = (TileCableBus) world.func_175625_s(base.func_177982_a(1, 0, 0));
                PackFactory.check(host.addPart(AEApi.instance().definitions().parts().cableGlass()
                        .stack(AEColor.TRANSPARENT, 1), AEPartLocation.INTERNAL, player, EnumHand.MAIN_HAND) != null,
                        "native cable placement failed");
                PackFactory.check(host.addPart(AEApi.instance().definitions().parts().storageBus().maybeStack(1).get(),
                        AEPartLocation.EAST, player, EnumHand.MAIN_HAND) != null, "native storage bus placement failed");
                bus = (PartStorageBus) host.getPart(AEPartLocation.EAST);
                return null;
            }
            IGridNode node = NetworkAll.node(terminal);
            if (tick < 40 || node == null || !node.isActive() || bus.getGridNode() == null
                    || !bus.getGridNode().isActive()) return null;
            IGrid grid = node.getGrid();
            PackFactory.check(grid == bus.getGridNode().getGrid(), "EMC storage bus is on another ME grid");
            IMEMonitor<IAEItemStack> inventory = NetworkAll.inventory(grid);
            IEnergyGrid energy = grid.getCache(IEnergyGrid.class);
            MachineSource source = new MachineSource(terminal);
            IAEItemStack request = NetworkAll.ITEMS.createStack(material);
            request.setStackSize(4);
            if (phase == 0) {
                PackFactory.check(knowledge.getEmc() == 0, "EMC fixture did not start empty");
                PackFactory.check(inventory.extractItems(request, Actionable.SIMULATE, source) == null,
                        "empty EMC account exposed extractable items");
                PackFactory.check(inventory.injectItems(request, Actionable.SIMULATE, source) == null
                        && knowledge.getEmc() == 0, "simulated insertion changed the account or was rejected");
                PackFactory.check(Platform.poweredInsert(energy, inventory, request, source) == null,
                        "ME storage bus rejected EMC input");
                phase = 1;
                changedAt = tick;
                return null;
            }
            if (tick - changedAt < 40) return null;
            if (phase == 1) {
                PackFactory.check(knowledge.getEmc() == 4 * unitEmc,
                        "native conversion did not conserve deposited EMC, actual=" + knowledge.getEmc());
                IAEItemStack simulated = inventory.extractItems(request, Actionable.SIMULATE, source);
                if (simulated == null && tick - changedAt < 200) return null;
                PackFactory.check(simulated != null && simulated.getStackSize() == 4
                        && knowledge.getEmc() == 4 * unitEmc, "ME extraction simulation changed EMC or exposed wrong quantity");
                IAEItemStack actual = Platform.poweredExtraction(energy, inventory, request, source);
                PackFactory.check(actual != null && actual.getStackSize() == 4 && knowledge.getEmc() == 0,
                        "ME extraction did not consume the exact personal EMC balance");
                rounds++;
                if (rounds == 2) return "PASS native owner placement; active ME storage bus converted and extracted"
                        + " cobblestone=4 twice; unit_EMC=" + unitEmc + "; per-round EMC=0->" + (4 * unitEmc)
                        + "->0; simulation conserved balance; physical endpoint removal blocked input and restoration resumed";
                world.func_175698_g(endpointAt);
                phase = 2;
                changedAt = tick;
                return null;
            }
            if (phase == 2) {
                IAEItemStack blocked = inventory.injectItems(request, Actionable.SIMULATE, source);
                PackFactory.check(blocked != null && blocked.getStackSize() == 4 && knowledge.getEmc() == 0,
                        "removed EMC endpoint still accepted items");
                placeEndpoint(world, player);
                phase = 3;
                changedAt = tick;
                return null;
            }
            phase = 0;
            return null;
        }

        private void placeEndpoint(WorldServer world, EntityPlayerMP player) {
            Block block = PackFactory.block(projectEx ? "projectex:refined_link"
                    : "equivalentintegrations:transmutation_chamber");
            IBlockState state = block.func_176223_P();
            world.func_175656_a(endpointAt, state);
            block.func_180633_a(world, endpointAt, state, player, new ItemStack(block));
            TileEntity tile = world.func_175625_s(endpointAt);
            if (projectEx) {
                PackFactory.check(tile instanceof TileLink && ((TileLink) tile).owner.equals(player.func_110124_au()),
                        "native refined link placement did not bind its owner");
                PackFactory.check(((TileLink) tile).setOutputStack(player, 0, material.func_77946_l(), false),
                        "native refined link output configuration failed");
            } else {
                PackFactory.check(tile instanceof TransmutationChamberTileEntity, "native chamber tile is missing");
                Item item = Item.func_111206_d("equivalentintegrations:soulbound_talisman");
                PackFactory.check(item instanceof SoulboundTalisman, "native owner talisman is not registered");
                ItemStack held = player.func_184586_b(EnumHand.MAIN_HAND);
                try {
                    player.func_184611_a(EnumHand.MAIN_HAND, new ItemStack(item));
                    item.func_77659_a(world, player, EnumHand.MAIN_HAND);
                    ItemStack talisman = player.func_184586_b(EnumHand.MAIN_HAND);
                    PackFactory.check(player.func_110124_au().equals(SoulboundTalisman.getOwnerFromStack(talisman))
                            && ((TransmutationChamberTileEntity) tile).getInventory()
                            .insertItem(0, talisman.func_77946_l(), false).func_190926_b(),
                            "native owner talisman did not bind or enter the chamber");
                } finally {
                    player.func_184611_a(EnumHand.MAIN_HAND, held);
                }
                PackFactory.check(((TransmutationChamberTileEntity) tile).hasOwner(), "chamber remained ownerless after talisman insertion");
            }
        }

        void cleanup(WorldServer world, EntityPlayerMP player) {
            world.func_175698_g(endpointAt);
            if (originalKnowledge != null) {
                knowledge.deserializeNBT(originalKnowledge);
                knowledge.sync(player);
                originalKnowledge = null;
            }
        }

        @Override String timeout() {
            return "FAIL EMC bridge timed out phase=" + phase + " completed_rounds=" + rounds
                    + " balance=" + (knowledge == null ? -1 : knowledge.getEmc());
        }
    }
}
