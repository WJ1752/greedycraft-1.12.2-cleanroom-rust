package qa.flow;

import cn.mcmod.tofucraft.TofuMain;
import cn.mcmod.tofucraft.block.BlockLoader;
import cn.mcmod.tofucraft.item.ItemLoader;
import com.gildedgames.the_aether.AetherConfig;
import com.gildedgames.the_aether.blocks.BlocksAether;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import net.blay09.mods.waystones.PlayerWaystoneHelper;
import net.blay09.mods.waystones.WarpMode;
import net.blay09.mods.waystones.WaystoneConfig;
import net.blay09.mods.waystones.WaystoneManager;
import net.blay09.mods.waystones.Waystones;
import net.blay09.mods.waystones.block.BlockWaystone;
import net.blay09.mods.waystones.block.TileWaystone;
import net.blay09.mods.waystones.network.NetworkHandler;
import net.blay09.mods.waystones.network.message.MessageTeleportToWaystone;
import net.blay09.mods.waystones.util.WaystoneEntry;
import net.darkhax.gamestages.GameStageHelper;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.FillBucketEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import openblocks.events.ElevatorActionEvent;
import openmods.movement.PlayerMovementEvent;
import twilightforest.TFConfig;
import twilightforest.block.TFBlocks;

final class PortalStructures {
    static final String GROUP = "portal-structures";
    private static List<MachineTrial> trials;
    private static int stage, started;
    private static volatile ClientAction pendingAction;

    private static final class ClientAction {
        final int dimension;
        final BlockPos at;
        final Runnable send;
        volatile int clientDimension = Integer.MIN_VALUE;
        volatile BlockPos clientAt;
        volatile boolean sent;

        ClientAction(EntityPlayerMP player, Runnable send) {
            dimension = player.field_71093_bK;
            at = player.func_180425_c();
            this.send = send;
        }
    }

    static void clientTick(EntityPlayerSP player) {
        ClientAction action = pendingAction;
        if (action == null || action.sent) return;
        action.clientDimension = player.field_71093_bK;
        action.clientAt = player.func_180425_c();
        if (action.clientDimension == action.dimension && nearby(action.clientAt, action.at, 1)) {
            action.send.run();
            action.sent = true;
        }
    }

    private static String actionStatus() {
        ClientAction action = pendingAction;
        return action == null ? " packet_sent=false pending_action=false"
            : " packet_sent=" + action.sent + " requested_dimension=" + action.dimension
                + " requested_at=" + action.at + " client_dimension=" + action.clientDimension
                + " client_at=" + action.clientAt;
    }

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String,String> record) {
        if (tick == 0) {
            trials = new ArrayList<>(Arrays.asList(
                new Waystone(origin, false), new Waystone(origin.func_177982_a(0,0,10), true),
                new Elevator(origin.func_177982_a(0,0,20)),
                new RoundTrip(Portal.NETHER, origin.func_177982_a(16,0,0)),
                new RoundTrip(Portal.TWILIGHT, origin.func_177982_a(16,0,10)),
                new RoundTrip(Portal.AETHER, origin.func_177982_a(16,0,20)),
                new RoundTrip(Portal.TOFU, origin.func_177982_a(16,0,30))));
            trials.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
            stage = started = 0;
        }
        if (stage >= trials.size()) return true;
        if (tick < started) return false;
        MachineTrial trial = trials.get(stage);
        if (MachineTrial.update(Collections.singletonList(trial), world, player, tick - started, 1100, record)) {
            pendingAction = null;
            BlockPos safe = origin.func_177982_a(-3,0,-3);
            platform(world, safe);
            if (player.field_71093_bK != 0) {
                // Recover the fixture player after a failed round trip. This cannot produce a passing result.
                player.func_130014_f_().func_73046_m().func_184103_al().transferPlayerToDimension(player, 0,
                    (target, entity, yaw) -> entity.func_70107_b(safe.func_177958_n() + .5,
                        safe.func_177956_o(), safe.func_177952_p() + .5));
            }
            move(player, safe);
            if (trial instanceof Waystone) ((Waystone)trial).restore(player);
            if (trial instanceof RoundTrip) ((RoundTrip)trial).restore(player);
            stage++;
            started = tick + 6;
        }
        return stage == trials.size();
    }

    private static void move(EntityPlayerMP player, BlockPos feet) {
        player.field_71135_a.func_147364_a(feet.func_177958_n() + .5, feet.func_177956_o(),
            feet.func_177952_p() + .5, 0, 0);
        player.field_70159_w = player.field_70181_x = player.field_70179_y = 0;
        player.field_70143_R = 0;
    }

    private static void platform(WorldServer world, BlockPos feet) {
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            world.func_175656_a(feet.func_177982_a(x,-1,z), PackFactory.block("minecraft:stone").func_176223_P());
        }
    }

    private static boolean nearby(BlockPos actual, BlockPos expected, int radius) {
        return Math.abs(actual.func_177958_n() - expected.func_177958_n()) <= radius
            && Math.abs(actual.func_177956_o() - expected.func_177956_o()) <= radius
            && Math.abs(actual.func_177952_p() - expected.func_177952_p()) <= radius;
    }

    private static boolean addStage(EntityPlayerMP player, String gate) {
        if (gate == null || GameStageHelper.hasStage(player, gate)) return false;
        GameStageHelper.addStage(player, gate);
        GameStageHelper.syncPlayer(player);
        return true;
    }

    private static void removeStage(EntityPlayerMP player, String gate) {
        GameStageHelper.removeStage(player, gate);
        GameStageHelper.syncPlayer(player);
    }

    private static final class Waystone extends MachineTrial {
        private final boolean crossDimension;
        private int originalLevel, startingLevel, outboundCost, expectedCost, leg;
        private boolean changedProfile, addedStage, wasCreative;
        private WaystoneEntry source, destination;
        private BlockPos destinationFeet;

        Waystone(BlockPos origin, boolean crossDimension) {
            super(crossDimension ? "waystones/cross-dimension" : "waystones/same-dimension", origin);
            this.crossDimension = crossDimension;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                if (crossDimension) addedStage = addStage(player, "twilight_shield");
                WorldServer target = crossDimension ? world.func_73046_m().func_71218_a(-1) : world;
                BlockPos remote = crossDimension ? new BlockPos(48, 115, 54) : base.func_177982_a(24,0,0);
                source = stone(world, player, base, "QA source " + crossDimension);
                destination = stone(target, player, remote, "QA destination " + crossDimension);
                destinationFeet = remote.func_177972_a(EnumFacing.SOUTH);
                originalLevel = player.field_71068_ca;
                startingLevel = Math.max(10, originalLevel);
                wasCreative = player.field_71075_bZ.field_75098_d;
                changedProfile = true;
                player.field_71075_bZ.field_75098_d = false;
                player.func_82242_a(startingLevel - originalLevel);
                player.func_71016_p();
                move(player, base.func_177972_a(EnumFacing.SOUTH));
                expectedCost = WaystoneConfig.general.waystoneXpCost
                    ? PlayerWaystoneHelper.getTravelCostByDistance(player, destination) : 0;
                request(player, source, destination);
                return null;
            }
            if (pendingAction == null || !pendingAction.sent) return null;
            if (leg == 0 && player.field_71093_bK == destination.getDimensionId()
                && nearby(player.func_180425_c(), destinationFeet, 1)) {
                outboundCost = startingLevel - player.field_71068_ca;
                if (!crossDimension) return result(outboundCost == expectedCost, 0, false);
                leg = 1;
                request(player, destination, source);
            } else if (leg == 1 && player.field_71093_bK == 0
                && nearby(player.func_180425_c(), base.func_177972_a(EnumFacing.SOUTH), 1)) {
                int inboundCost = startingLevel - player.field_71068_ca - outboundCost;
                return result(outboundCost == expectedCost && inboundCost == expectedCost, inboundCost, true);
            }
            return null;
        }

        private String result(boolean success, int inboundCost, boolean returned) {
            return (success ? "PASS" : "FAIL") + " arrived_dimension=" + destination.getDimensionId()
                + " arrival=" + destinationFeet + " outbound_xp_levels=" + outboundCost
                + " expected_xp_levels=" + expectedCost + (returned ? " return_dimension=0 return_xp_levels=" + inboundCost : "");
        }

        private static void request(EntityPlayerMP player, WaystoneEntry source, WaystoneEntry destination) {
            pendingAction = new ClientAction(player, () -> NetworkHandler.channel.sendToServer(
                new MessageTeleportToWaystone(destination, WarpMode.WAYSTONE, EnumHand.MAIN_HAND, source)));
        }

        private static WaystoneEntry stone(WorldServer world, EntityPlayerMP player, BlockPos pos, String name) {
            platform(world, pos);
            for (int x = -1; x <= 1; x++) for (int y = 0; y < 3; y++) for (int z = -1; z <= 1; z++) {
                world.func_175698_g(pos.func_177982_a(x,y,z));
            }
            Block block = Waystones.blockWaystone;
            IBlockState lower = block.func_176223_P().func_177226_a(BlockWaystone.FACING, EnumFacing.SOUTH)
                .func_177226_a(BlockWaystone.BASE, true);
            world.func_175656_a(pos, lower);
            world.func_175656_a(pos.func_177984_a(), lower.func_177226_a(BlockWaystone.BASE, false));
            TileWaystone tile = (TileWaystone)world.func_175625_s(pos);
            tile.setOwner(player);
            tile.setWaystoneName(name);
            WaystoneEntry entry = new WaystoneEntry(tile);
            WaystoneManager.addPlayerWaystone(player, entry);
            return entry;
        }

        void restore(EntityPlayerMP player) {
            if (changedProfile) {
                player.field_71075_bZ.field_75098_d = wasCreative;
                player.func_82242_a(originalLevel - player.field_71068_ca);
                player.func_71016_p();
            }
            if (addedStage) removeStage(player, "twilight_shield");
        }

        @Override String timeout() {
            return "FAIL waystone leg=" + leg + actionStatus();
        }
    }

    private static final class Elevator extends MachineTrial {
        private final BlockPos lower, upper;
        private boolean reachedUpper;

        Elevator(BlockPos origin) {
            super("openblocks/elevator", origin);
            lower = origin.func_177984_a();
            upper = origin.func_177982_a(0,9,0);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                Block elevator = PackFactory.block("openblocks:elevator");
                world.func_175656_a(base, elevator.func_176223_P());
                world.func_175656_a(upper.func_177977_b(), elevator.func_176223_P());
                move(player, lower);
                request(player, PlayerMovementEvent.Type.JUMP);
            } else if (!reachedUpper && upper.equals(player.func_180425_c()) && pendingAction.sent) {
                reachedUpper = true;
                request(player, PlayerMovementEvent.Type.SNEAK);
            } else if (reachedUpper && lower.equals(player.func_180425_c()) && pendingAction.sent) {
                return "PASS jump_arrival=" + upper + " sneak_arrival=" + lower + " vertical_blocks=8";
            }
            return null;
        }

        private static void request(EntityPlayerMP player, PlayerMovementEvent.Type type) {
            pendingAction = new ClientAction(player, () -> new ElevatorActionEvent(type).sendToServer());
        }

        @Override String timeout() {
            return "FAIL reached_upper=" + reachedUpper + actionStatus();
        }
    }

    private enum Portal {
        NETHER("minecraft/nether-portal", "twilight_shield"), TWILIGHT("twilightforest/portal", null),
        AETHER("aether_legacy/portal", "nether"), TOFU("tofucraft/portal", null);

        final String id, requiredStage;

        Portal(String id, String requiredStage) {
            this.id = id;
            this.requiredStage = requiredStage;
        }

        int destination() {
            switch (this) {
            case NETHER: return -1;
            case TWILIGHT: return TFConfig.dimension.dimensionID;
            case AETHER: return AetherConfig.dimension.aether_dimension_id;
            case TOFU: return TofuMain.TOFU_DIMENSION.func_186068_a();
            default: throw new AssertionError(this);
            }
        }

        Block block() {
            switch (this) {
            case NETHER: return PackFactory.block("minecraft:portal");
            case TWILIGHT: return TFBlocks.twilight_portal;
            case AETHER: return BlocksAether.aether_portal;
            case TOFU: return BlockLoader.tofu_PORTAL;
            default: throw new AssertionError(this);
            }
        }
    }

    private static final class RoundTrip extends MachineTrial {
        private final Portal portal;
        private boolean addedStage, formed, enteredOutbound, enteredReturn;
        private BlockPos outboundArrival, returnPortal, homeExit, lastPosition;
        private int lastDimension, worldDimension, arrivedTick, initialCooldown, lastCooldown, entryTick;
        private int outboundConfirmationTicks, returnConfirmationTicks;

        RoundTrip(Portal portal, BlockPos origin) {
            super(portal.id, origin);
            this.portal = portal;
        }

        @Override String step(WorldServer home, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                addedStage = addStage(player, portal.requiredStage);
                build(home, player);
                formed = home.func_180495_p(base).func_177230_c() == portal.block();
                if (!formed) return "FAIL portal activation did not fill the frame";
                initialCooldown = player.field_71088_bW;
                BlockPos waiting = base.func_177982_a(0,2,5);
                platform(home, waiting);
                home.func_175698_g(waiting);
                home.func_175698_g(waiting.func_177984_a());
                move(player, waiting);
            }
            lastDimension = player.field_71093_bK;
            worldDimension = player.field_70170_p.field_73011_w.getDimension();
            lastPosition = player.func_180425_c();
            lastCooldown = player.field_71088_bW;
            if (!enteredOutbound) {
                // Aether and Tofu refresh a positive vanilla cooldown while the player
                // intersects the portal. Let the previous trip cool down outside first.
                if (lastCooldown > 0) return null;
                PackFactory.check(player.field_70170_p == home, "portal entry player is outside the home world");
                move(player, base);
                enteredOutbound = true;
                entryTick = tick;
                return null;
            }
            if (outboundArrival == null && lastDimension == portal.destination()
                && worldDimension == portal.destination()
                && player.field_70170_p == home.func_73046_m().func_71218_a(portal.destination())) {
                // Tofu transfers directly inside the movement-packet collision. That
                // packet then restores its pre-transfer coordinates until the native
                // CPacketConfirmTeleport applies the pending exit position. Do not
                // replace the native destination with our cooldown waiting platform.
                if (portal == Portal.TOFU && awaitingTeleportConfirmation(player)) {
                    outboundConfirmationTicks++;
                    return null;
                }
                WorldServer away = (WorldServer)player.field_70170_p;
                returnPortal = nearestPortal(away, lastPosition, portal.block());
                if (returnPortal == null) return null;
                outboundArrival = lastPosition;
                BlockPos waiting = returnPortal.func_177982_a(0,8,0);
                platform(away, waiting);
                away.func_175698_g(waiting);
                away.func_175698_g(waiting.func_177984_a());
                move(player, waiting);
                arrivedTick = tick;
            } else if (outboundArrival != null && !enteredReturn && tick >= arrivedTick + 20
                && lastCooldown == 0) {
                PackFactory.check(worldDimension == portal.destination()
                    && player.field_70170_p == home.func_73046_m().func_71218_a(portal.destination()),
                    "player left the destination before entering the return portal");
                PackFactory.check(player.field_70170_p.func_180495_p(returnPortal).func_177230_c() == portal.block(),
                    "native destination portal disappeared before the return trip");
                move(player, returnPortal);
                enteredReturn = true;
            } else if (enteredReturn && lastDimension == 0 && worldDimension == 0
                && player.field_70170_p == home) {
                if (portal == Portal.TOFU && awaitingTeleportConfirmation(player)) {
                    returnConfirmationTicks++;
                    return null;
                }
                BlockPos landing = player.func_180425_c();
                homeExit = nearestPortal(home, landing, portal.block());
                if (homeExit == null) return null;
                boolean nativeExit = nearby(landing, homeExit, 3)
                    && (portal != Portal.TWILIGHT || twilightPool(home, homeExit));
                // TFTeleporter may reroute the outbound trip to a safe biome and build
                // another valid overworld pool for the return trip at the new coordinates.
                boolean sourceRoute = portal == Portal.TWILIGHT || nearby(landing, base, 10);
                return (nativeExit && sourceRoute ? "PASS" : "FAIL") + " activated=true outbound_dimension="
                    + portal.destination() + " outbound_arrival=" + outboundArrival + " return_portal=" + returnPortal
                    + " return_dimension=0 return_arrival=" + landing + " home_exit_portal=" + homeExit
                    + " native_exit_verified=" + nativeExit + " returned_near_source=" + nearby(landing, base, 10)
                    + " initial_cooldown_ticks=" + initialCooldown + " source_entry_tick=" + entryTick
                    + (portal == Portal.TOFU ? " native_position_confirmed=true outbound_confirmation_wait_ticks="
                        + outboundConfirmationTicks + " return_confirmation_wait_ticks=" + returnConfirmationTicks : "");
            }
            return null;
        }

        private void build(WorldServer world, EntityPlayerMP player) {
            if (portal == Portal.TWILIGHT) {
                for (int x = -1; x <= 2; x++) for (int z = -1; z <= 2; z++) {
                    BlockPos p = base.func_177982_a(x,0,z);
                    boolean pool = x >= 0 && x <= 1 && z >= 0 && z <= 1;
                    world.func_175656_a(pool ? p.func_177977_b() : p,
                        PackFactory.block(pool ? "minecraft:dirt" : "minecraft:grass").func_176223_P());
                    if (pool) {
                        world.func_175698_g(p);
                        world.func_175698_g(p.func_177984_a());
                        world.func_175698_g(p.func_177981_b(2));
                    } else {
                        world.func_175656_a(p.func_177984_a(), PackFactory.block("minecraft:red_flower").func_176223_P());
                    }
                }
                // Finish the rim first. Neighbor notifications otherwise turn earlier still-water
                // cells into flowing water, which the native portal validator correctly rejects.
                for (int x = 0; x < 2; x++) for (int z = 0; z < 2; z++) {
                    world.func_180501_a(base.func_177982_a(x,0,z),
                        PackFactory.block("minecraft:water").func_176223_P(), 2);
                }
                Item gem = ForgeRegistries.ITEMS.getValue(new ResourceLocation("additions:greedycraft-twilight_gem"));
                ItemStack stack = new ItemStack(gem);
                if (!TFConfig.portalIngredient.apply(stack)) throw new IllegalStateException("portal catalyst rejected by TF config");
                EntityItem offered = new EntityItem(world, base.func_177958_n() + .5, base.func_177956_o() + .1,
                    base.func_177952_p() + .5, stack);
                boolean activated = TFBlocks.twilight_portal.tryToCreatePortal(world, base, offered, player);
                int portalBlocks = 0;
                for (int x = 0; x < 2; x++) for (int z = 0; z < 2; z++) {
                    if (world.func_180495_p(base.func_177982_a(x,0,z)).func_177230_c() == portal.block()) portalBlocks++;
                }
                if (!activated || !offered.func_92059_d().func_190926_b() || portalBlocks != 4) {
                    throw new IllegalStateException("Twilight activation=" + activated + " catalyst_remaining="
                        + offered.func_92059_d().func_190916_E() + " portal_blocks=" + portalBlocks
                        + " check_destination=" + TFConfig.checkPortalDestination);
                }
                return;
            }
            BlockPos bottom = base.func_177977_b();
            Block frame = portal == Portal.TOFU ? BlockLoader.GRILD
                : PackFactory.block(portal == Portal.NETHER ? "minecraft:obsidian" : "minecraft:glowstone");
            for (int x = -1; x <= 2; x++) for (int y = -1; y <= 3; y++) {
                BlockPos p = base.func_177982_a(x,y,0);
                if (x == -1 || x == 2 || y == -1 || y == 3) world.func_175656_a(p, frame.func_176223_P());
                else world.func_175698_g(p);
            }
            if (portal == Portal.AETHER) {
                Item water = ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft:water_bucket"));
                RayTraceResult hit = new RayTraceResult(new Vec3d(bottom.func_177958_n() + .5, bottom.func_177956_o() + 1,
                    bottom.func_177952_p() + .5), EnumFacing.UP, bottom);
                MinecraftForge.EVENT_BUS.post(new FillBucketEvent(player, new ItemStack(water), world, hit));
                return;
            }
            Item activator = portal == Portal.TOFU ? ItemLoader.tofustick
                : ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft:flint_and_steel"));
            ItemStack previous = player.func_184586_b(EnumHand.MAIN_HAND);
            try {
                player.func_184611_a(EnumHand.MAIN_HAND, new ItemStack(activator));
                activator.func_180614_a(player, world, bottom, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1, .5F);
            } finally {
                player.func_184611_a(EnumHand.MAIN_HAND, previous);
            }
        }

        void restore(EntityPlayerMP player) {
            if (addedStage) removeStage(player, portal.requiredStage);
        }

        private static boolean awaitingTeleportConfirmation(EntityPlayerMP player) {
            return ReflectionHelper.getPrivateValue(NetHandlerPlayServer.class, player.field_71135_a,
                "targetPos", "field_184362_y") != null;
        }

        private static boolean twilightPool(WorldServer world, BlockPos at) {
            for (int x = -1; x <= 0; x++) for (int z = -1; z <= 0; z++) {
                boolean pool = true;
                for (int dx = 0; dx < 2; dx++) for (int dz = 0; dz < 2; dz++) {
                    pool &= world.func_180495_p(at.func_177982_a(x + dx, 0, z + dz)).func_177230_c()
                        == TFBlocks.twilight_portal;
                }
                if (pool) return true;
            }
            return false;
        }

        @Override String timeout() {
            return "FAIL formed=" + formed + " current_dimension=" + lastDimension + " outbound_arrival="
                + outboundArrival + " world_dimension=" + worldDimension + " current_position=" + lastPosition
                + " return_portal=" + returnPortal + " home_exit_portal=" + homeExit
                + " entered_outbound=" + enteredOutbound + " entered_return=" + enteredReturn
                + " initial_cooldown_ticks=" + initialCooldown + " last_cooldown_ticks=" + lastCooldown
                + " outbound_confirmation_wait_ticks=" + outboundConfirmationTicks
                + " return_confirmation_wait_ticks=" + returnConfirmationTicks;
        }
    }

    private static BlockPos nearestPortal(WorldServer world, BlockPos center, Block portal) {
        BlockPos closest = null;
        double distance = Double.MAX_VALUE;
        for (int x = -8; x <= 8; x++) for (int y = -5; y <= 5; y++) for (int z = -8; z <= 8; z++) {
            BlockPos p = center.func_177982_a(x,y,z);
            double squared = x*x + y*y + z*z;
            if (squared < distance && world.func_175667_e(p) && world.func_180495_p(p).func_177230_c() == portal) {
                closest = p;
                distance = squared;
            }
        }
        return closest;
    }
}
