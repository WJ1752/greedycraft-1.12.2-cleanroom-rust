package qa.flow;

import crazypants.enderio.api.teleport.TravelSource;
import crazypants.enderio.base.teleport.TravelController;
import crazypants.enderio.machines.machine.teleport.anchor.TileTravelAnchor;
import java.util.ArrayList;
import java.util.List;
import mcjty.lib.bindings.IAction;
import mcjty.lib.tileentity.GenericEnergyReceiverTileEntity;
import mcjty.lib.varia.RedstoneMode;
import mcjty.rftools.api.screens.data.IModuleData;
import mcjty.rftools.api.screens.data.IModuleDataInteger;
import mcjty.rftools.blocks.screens.ScreenSetup;
import mcjty.rftools.blocks.screens.ScreenTileEntity;
import mcjty.rftools.blocks.shield.AbstractShieldBlock;
import mcjty.rftools.blocks.shield.ShieldRenderingMode;
import mcjty.rftools.blocks.shield.ShieldSetup;
import mcjty.rftools.blocks.shield.filters.DefaultFilter;
import mcjty.rftools.blocks.shield.filters.ShieldFilter;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import org.dave.compactmachines3.init.Blockss;
import org.dave.compactmachines3.miniaturization.MultiblockRecipe;
import org.dave.compactmachines3.miniaturization.MultiblockRecipes;
import org.dave.compactmachines3.tile.TileEntityFieldProjector;

final class TransportStructures {
    private static volatile TravelAnchor activeAnchor;

    static void clientTick(EntityPlayerSP player) {
        TravelAnchor trial = activeAnchor;
        if (trial != null && !trial.requested && trial.base.equals(TravelController.getPosPlayerOn())
            && TravelController.isBlockSelected(trial.destination)) {
            trial.requested = TravelController.activateTravelAccessable(ItemStack.field_190927_a, EnumHand.MAIN_HAND,
                player.field_70170_p, player, TravelSource.BLOCK);
        }
    }

    static final class TravelAnchor extends MachineTrial {
        final BlockPos destination;
        volatile boolean requested;

        TravelAnchor(BlockPos base) {
            super("enderio/travel-anchor", base);
            destination = base.func_177982_a(12, 0, 0);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                Block block = PackFactory.block("enderio:block_travel_anchor");
                world.func_175656_a(base, block.func_176223_P());
                world.func_175656_a(destination, block.func_176223_P());
                if (!(world.func_175625_s(base) instanceof TileTravelAnchor)
                    || !(world.func_175625_s(destination) instanceof TileTravelAnchor)) return "FAIL missing travel anchor tile";
                player.field_71075_bZ.field_75100_b = false;
                player.field_71075_bZ.field_75101_c = true;
                player.func_71016_p();
                player.field_71135_a.func_147364_a(base.func_177958_n() + 0.5, base.func_177956_o() + 1.0,
                    base.func_177952_p() + 0.5, -90, 10);
                activeAnchor = this;
            }
            if (requested && player.field_70170_p == world && destination.func_177984_a().equals(player.func_180425_c())) {
                activeAnchor = null;
                return "PASS client selected and activated linked anchor; server arrived at " + player.func_180425_c();
            }
            return null;
        }

        String timeout() {
            activeAnchor = null;
            return "FAIL travel anchor timed out client_activation=" + requested + " target=" + destination;
        }
    }

    static final class Miniaturization extends MachineTrial {
        private static final String RECIPE = "compactmachines3:machine-tiny";
        private final BlockPos masterAt;
        private final List<BlockPos> ingredients = new ArrayList<>();
        private TileEntityFieldProjector master;
        private ItemStack output;
        private EntityItem catalyst;
        private boolean sawProgress;

        Miniaturization(BlockPos center) {
            super("compactmachines3/projection", center);
            masterAt = center.func_177982_a(4, 0, 0);
        }

        private void projector(WorldServer world, EntityPlayerMP player, BlockPos pos, EnumFacing facing) {
            world.func_175656_a(pos, Blockss.fieldProjector.func_176203_a(facing.func_176745_a()));
            ((TileEntityFieldProjector)world.func_175625_s(pos)).setOwner(player);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                MultiblockRecipe recipe = MultiblockRecipes.getRecipeByName(RECIPE);
                if (recipe == null || recipe.getCatalystStack().func_190926_b()) return "FAIL missing loaded miniaturization recipe " + RECIPE;
                output = recipe.getTargetStack().func_77946_l();
                projector(world, player, masterAt, EnumFacing.WEST);
                projector(world, player, base.func_177982_a(-4, 0, 0), EnumFacing.EAST);
                projector(world, player, base.func_177982_a(0, 0, 4), EnumFacing.NORTH);
                projector(world, player, base.func_177982_a(0, 0, -4), EnumFacing.SOUTH);
                master = (TileEntityFieldProjector)world.func_175625_s(masterAt);
                for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
                    if (x == 0 && y == 0 && z == 0) continue;
                    BlockPos part = base.func_177982_a(x, y, z);
                    world.func_175656_a(part, Blockss.wallBreakable.func_176223_P());
                    ingredients.add(part);
                }
                return null;
            }
            if (tick == 12) {
                if (master.getCraftingAreaMagnitude() != 2 || !master.getMissingProjectors(2).isEmpty()
                    || !master.canGenerateFieldAtMagnitude(2)) {
                    return "FAIL projection field magnitude=" + master.getCraftingAreaMagnitude()
                        + " missing=" + master.getMissingProjectors(2) + " obstructions=" + master.getInvalidBlockInField(2);
                }
                ItemStack pearl = MultiblockRecipes.getRecipeByName(RECIPE).getCatalystStack().func_77946_l();
                MultiblockRecipe matched = MultiblockRecipes.tryCrafting(world, masterAt, pearl);
                if (matched == null || !RECIPE.equals(matched.getName())) {
                    return "FAIL projection inputs did not match recipe insideBlocks=" + master.getInsideBlocks().size();
                }
                // Projectors detect freshly dropped catalysts on the field's sides and upper face.
                catalyst = new EntityItem(world, base.func_177958_n() + 0.5, base.func_177956_o() + 2.25,
                    base.func_177952_p() + 0.5, pearl);
                catalyst.field_70159_w = catalyst.field_70181_x = catalyst.field_70179_y = 0;
                catalyst.func_189654_d(true);
                catalyst.func_174871_r();
                if (!world.func_72838_d(catalyst)) return "FAIL could not drop recipe catalyst into projection";
            }
            if (catalyst == null) return null;
            sawProgress |= master.getCraftingProgress() > 0;
            AxisAlignedBB resultArea = new AxisAlignedBB(base.func_177982_a(-2, -3, -2), base.func_177982_a(3, 3, 3));
            for (EntityItem drop : world.func_72872_a(EntityItem.class, resultArea)) {
                ItemStack found = drop.func_92059_d();
                if (!found.func_77969_a(output)) continue;
                long consumed = ingredients.stream().filter(pos -> world.func_180495_p(pos).func_177230_c() != Blockss.wallBreakable).count();
                boolean ok = catalyst.field_70128_L && sawProgress && consumed == ingredients.size()
                    && found.func_190916_E() == output.func_190916_E();
                return (ok ? "PASS" : "FAIL") + " recipe=" + RECIPE + " projector_count=4 catalyst_consumed="
                    + catalyst.field_70128_L + " structure_blocks_consumed=" + consumed + " result=" + found;
            }
            return null;
        }

        String timeout() {
            return "FAIL miniaturization timed out catalyst_consumed=" + (catalyst != null && catalyst.field_70128_L)
                + " progress_observed=" + sawProgress;
        }
    }

    static final class Shield extends MachineTrial {
        private GenericEnergyReceiverTileEntity projector;
        private final List<BlockPos> wall = new ArrayList<>();
        private long initialRF;

        Shield(BlockPos base) {
            super("rftools/shield", base);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                world.func_175656_a(base, ShieldSetup.shieldBlock1.func_176223_P());
                for (int y = 0; y < 3; y++) {
                    BlockPos tile = base.func_177982_a(1, y, 0);
                    world.func_175656_a(tile, ShieldSetup.shieldTemplateBlock.func_176223_P());
                    wall.add(tile);
                }
                projector = (GenericEnergyReceiverTileEntity)world.func_175625_s(base);
                DefaultFilter solid = new DefaultFilter();
                solid.setAction(ShieldFilter.ACTION_SOLID);
                filters(projector).add(solid);
                call(projector, "setShieldRenderingMode", new Class<?>[]{ShieldRenderingMode.class}, ShieldRenderingMode.MODE_SOLID);
                projector.setRSMode(RedstoneMode.REDSTONE_IGNORED);
                projector.givePower(20_000, false);
                initialRF = projector.getStoredPower();
                call(projector, "composeShield", new Class<?>[]{boolean.class}, false);
                return null;
            }
            if (!shieldFlag("isShieldActive")) return null;
            long used = initialRF - projector.getStoredPower();
            if (used <= 0) return null;
            int colliding = 0;
            for (BlockPos tile : wall) {
                IBlockState state = world.func_180495_p(tile);
                if (!(state.func_177230_c() instanceof AbstractShieldBlock)) continue;
                List<AxisAlignedBB> boxes = new ArrayList<>();
                state.func_177230_c().func_185477_a(state, world, tile, new AxisAlignedBB(tile), boxes, player, false);
                if (!boxes.isEmpty()) colliding++;
            }
            call(projector, "decomposeShield", new Class<?>[0]);
            long restored = wall.stream().filter(pos -> world.func_180495_p(pos).func_177230_c() == ShieldSetup.shieldTemplateBlock).count();
            return (colliding == wall.size() && restored == wall.size() ? "PASS" : "FAIL") + " active=true consumed_RF="
                + used + " player_collision_blocks=" + colliding + " templates_restored=" + restored;
        }

        private boolean shieldFlag(String method) {
            return Boolean.TRUE.equals(call(projector, method, new Class<?>[0]));
        }

        @SuppressWarnings("unchecked")
        private static List<ShieldFilter> filters(TileEntity projector) {
            return (List<ShieldFilter>)call(projector, "getFilters", new Class<?>[0]);
        }

        String timeout() {
            return "FAIL shield did not operate composed=" + shieldFlag("isShieldComposed") + " active="
                + shieldFlag("isShieldActive") + " RF=" + projector.getStoredPower();
        }
    }

    static final class Screens extends MachineTrial {
        private final BlockPos first, second, monitor, signal;
        private GenericEnergyReceiverTileEntity controller;
        private ScreenTileEntity screenA, screenB;
        private long initialRF;
        private int idleA = -1, idleB = -1;

        Screens(BlockPos base) {
            super("rftools/screen-network", base);
            first = base.func_177982_a(2, 0, 0);
            second = base.func_177982_a(3, 0, 0);
            monitor = base.func_177982_a(0, 0, 4);
            signal = monitor.func_177972_a(EnumFacing.EAST);
        }

        String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                world.func_175656_a(base, ScreenSetup.screenControllerBlock.func_176223_P());
                world.func_175656_a(first, ScreenSetup.screenBlock.func_176223_P());
                world.func_175656_a(second, ScreenSetup.screenBlock.func_176223_P());
                controller = (GenericEnergyReceiverTileEntity)world.func_175625_s(base);
                screenA = (ScreenTileEntity)world.func_175625_s(first);
                screenB = (ScreenTileEntity)world.func_175625_s(second);
                ItemStack module = new ItemStack(ScreenSetup.redstoneModuleItem);
                NBTTagCompound config = new NBTTagCompound();
                config.func_74768_a("monitorx", monitor.func_177958_n());
                config.func_74768_a("monitory", monitor.func_177956_o());
                config.func_74768_a("monitorz", monitor.func_177952_p());
                config.func_74768_a("monitordim", world.field_73011_w.getDimension());
                config.func_74768_a("monitorside", EnumFacing.EAST.func_176745_a());
                module.func_77982_d(config);
                screenA.func_70299_a(0, module.func_77946_l());
                screenB.func_70299_a(0, module);
                controller.givePower(20_000, false);
                initialRF = controller.getStoredPower();
                return null;
            }
            if (tick == 2) {
                IAction[] actions = (IAction[])call(controller, "getActions", new Class<?>[0]);
                boolean scanned = false;
                for (IAction action : actions) {
                    if (!"scan".equals(action.getKey())) continue;
                    action.consumer().run();
                    scanned = true;
                    break;
                }
                if (!scanned) return "FAIL screen controller has no registered scan action";
            }
            if (!connectedScreens().contains(first) || !connectedScreens().contains(second)
                || !screenA.isPowerOn() || !screenB.isPowerOn()) return null;
            if (idleA < 0 || idleB < 0) {
                idleA = value(screenA, tick);
                idleB = value(screenB, tick);
                if (idleA != 0 || idleB != 0) return "FAIL unexpected baseline screen signals " + idleA + "," + idleB;
                world.func_175656_a(signal, PackFactory.block("minecraft:redstone_block").func_176223_P());
                return null;
            }
            int highA = value(screenA, tick), highB = value(screenB, tick);
            long used = initialRF - controller.getStoredPower();
            if (highA == 15 && highB == 15 && used > 0) {
                return "PASS linked_powered_screens=2 redstone_screen_A=0->15 redstone_screen_B=0->15 consumed_RF=" + used;
            }
            return null;
        }

        private List<?> connectedScreens() {
            return (List<?>)call(controller, "getConnectedScreens", new Class<?>[0]);
        }

        private static int value(ScreenTileEntity screen, long tick) {
            IModuleData data = screen.getScreenData(tick).get(0);
            return data instanceof IModuleDataInteger ? ((IModuleDataInteger)data).get() : -1;
        }

        String timeout() {
            return "FAIL screen network timed out linked=" + connectedScreens() + " baseline=" + idleA + "," + idleB;
        }
    }

    // The pack omits OpenComputers. Forge strips its optional interfaces from these controller classes at runtime.
    private static Object call(TileEntity controller, String method, Class<?>[] types, Object... args) {
        try {
            return controller.getClass().getMethod(method, types).invoke(controller, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot call " + method + " on " + controller.func_174877_v(), e);
        }
    }
}
