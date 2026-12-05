package qa.flow;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.darkhax.gamestages.GameStageHelper;
import net.minecraft.block.BlockEndPortalFrame;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiWinGame;
import net.minecraft.entity.boss.EntityDragon;
import net.minecraft.entity.item.EntityEnderCrystal;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.play.client.CPacketClientStatus;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldProviderEnd;
import net.minecraft.world.WorldServer;
import net.minecraft.world.end.DragonFightManager;
import net.minecraft.world.end.DragonSpawnManager;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

final class VanillaEndCoverage {
    static final String GROUP = "vanilla-end-coverage";
    private static final String END_STAGE = "ender_charm";
    private static List<MachineTrial> trials;
    private static int stage, started;
    private static volatile ReturnRequest returnRequest;

    private static final class ReturnRequest {
        volatile boolean armed, creditsObserved, packetSent;
    }

    static void clientTick(EntityPlayerSP player) {
        ReturnRequest request = returnRequest;
        if (request == null || !request.armed || request.packetSent) return;
        Minecraft client = Minecraft.func_71410_x();
        if (player.field_71093_bK != 1 || !(client.field_71462_r instanceof GuiWinGame)) return;
        request.creditsObserved = true;
        // This is the same client response used when the player skips the credits.
        player.field_71174_a.func_147297_a(
                new CPacketClientStatus(CPacketClientStatus.State.PERFORM_RESPAWN));
        request.packetSent = true;
        client.func_147108_a(null);
    }

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            trials = new ArrayList<>();
            trials.add(new EndTrial(origin, false));
            trials.add(new EndTrial(origin.func_177982_a(0, 0, 16), true));
            trials.removeIf(trial -> !MachineSuite.selected(GROUP + "/" + trial.id));
            stage = started = 0;
            returnRequest = null;
        }
        if (stage >= trials.size()) return true;
        if (tick < started) return false;
        EndTrial trial = (EndTrial) trials.get(stage);
        if (MachineTrial.update(Collections.singletonList(trial), world, player,
                tick - started, 2200, record)) {
            // Recovery runs after the result is recorded and is never arrival evidence.
            trial.restore(world, player);
            returnRequest = null;
            stage++;
            started = tick + 6;
        }
        return stage == trials.size();
    }

    private static Object observe(DragonFightManager fight, String name) {
        try {
            Field field = DragonFightManager.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(fight);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot observe native End fight " + name, e);
        }
    }

    private static void move(EntityPlayerMP player, BlockPos feet) {
        player.field_71135_a.func_147364_a(feet.func_177958_n() + .5,
                feet.func_177956_o(), feet.func_177952_p() + .5, 0, 0);
        player.field_70159_w = player.field_70181_x = player.field_70179_y = 0;
        player.field_70143_R = 0;
    }

    private static boolean near(BlockPos at, BlockPos expected, int radius) {
        return Math.abs(at.func_177958_n() - expected.func_177958_n()) <= radius
                && Math.abs(at.func_177956_o() - expected.func_177956_o()) <= radius
                && Math.abs(at.func_177952_p() - expected.func_177952_p()) <= radius;
    }

    private static boolean awaitingTeleportConfirmation(EntityPlayerMP player) {
        return ReflectionHelper.getPrivateValue(NetHandlerPlayServer.class, player.field_71135_a,
                "targetPos", "field_184362_y") != null;
    }

    private static final class EndTrial extends MachineTrial {
        private final boolean respawn;
        private final Map<BlockPos, IBlockState> fixture = new LinkedHashMap<>();
        private final List<EntityEnderCrystal> crystals = new ArrayList<>();
        private final Set<String> phases = new LinkedHashSet<>();
        private WorldServer end;
        private DragonFightManager fight;
        private ItemStack originalHand;
        private BlockPos originalBed, outboundAt, exitCenter, exitEntry, returnedAt, lastAt;
        private UUID oldDragon, newDragon;
        private Integer originalSpawnDimension;
        private int phase, changedAt, originalSlot, eyesSpent, crystalsSpent, aliveTicks, newDragonStartingAge;
        private int lastDimension, beamCount, crystalsRemoved, lastRespawnTick;
        private int outboundConfirmationWaitTicks, returnConfirmationWaitTicks;
        private boolean addedStage, savedPlayer, originalForced, killedForFixture, platformVerified;
        private String lastNativePhase = "NONE";

        EndTrial(BlockPos base, boolean respawn) {
            super(respawn ? "vanilla/end-dragon-respawn" : "vanilla/end-portal-round-trip", base);
            this.respawn = respawn;
        }

        @Override String step(WorldServer home, EntityPlayerMP player, int tick) {
            lastAt = player.func_180425_c();
            lastDimension = player.field_71093_bK;
            if (tick == 0) {
                PackFactory.check(player.field_70170_p == home && player.field_71093_bK == 0,
                        "End fixture requires the actual overworld player");
                originalSlot = player.field_71071_by.field_70461_c;
                originalHand = player.func_184586_b(EnumHand.MAIN_HAND).func_77946_l();
                originalBed = player.getBedLocation(0);
                originalForced = player.isSpawnForced(0);
                originalSpawnDimension = player.hasSpawnDimension() ? player.getSpawnDimension() : null;
                savedPlayer = true;
                if (!GameStageHelper.hasStage(player, END_STAGE)) {
                    GameStageHelper.addStage(player, END_STAGE);
                    GameStageHelper.syncPlayer(player);
                    addedStage = true;
                }
                build(home, player);
                player.setSpawnChunk(base.func_177982_a(8, 0, 0), true, 0);
                player.setSpawnDimension(0);
                move(player, base.func_177982_a(0, 1, 4));
                phase = 1;
                return null;
            }
            if (phase == 1 && tick >= 8) {
                // Position inside the real portal. Entity collision on the next normal tick travels.
                move(player, base);
                phase = 2;
                changedAt = tick;
                return null;
            }
            if (phase == 2 && player.field_71093_bK == 1) {
                if (awaitingTeleportConfirmation(player)) {
                    outboundConfirmationWaitTicks++;
                    return null;
                }
                PackFactory.check(player.field_70170_p instanceof WorldServer,
                        "End arrival has no server world");
                end = (WorldServer) player.field_70170_p;
                PackFactory.check(end == home.func_73046_m().func_71218_a(1)
                        && end.field_73011_w instanceof WorldProviderEnd,
                        "dimension field disagrees with the actual End world");
                outboundAt = player.func_180425_c();
                BlockPos spawn = end.field_73011_w.func_177496_h();
                PackFactory.check(spawn != null && near(outboundAt, spawn, 3),
                        "End arrival is outside the native obsidian platform " + outboundAt);
                platformVerified = obsidianPlatform(end, outboundAt);
                PackFactory.check(platformVerified, "End arrival lacks the native 5x5 obsidian platform");
                fight = ((WorldProviderEnd) end.field_73011_w).func_186063_s();
                PackFactory.check(fight != null, "End fight manager unavailable");
                move(player, new BlockPos(10, 90, 10));
                phase = 3;
                changedAt = tick;
                return null;
            }
            if (phase == 3) {
                requireEnd(player);
                if ((Boolean) observe(fight, "field_186120_n") || tick - changedAt < 40) return null;
                PackFactory.check(observe(fight, "field_186122_p") == null,
                        "an unrelated dragon resurrection was already running");
                if (!fight.func_186088_a().func_74767_n("DragonKilled")) {
                    UUID managed = (UUID) observe(fight, "field_186119_m");
                    for (EntityDragon dragon : end.func_175644_a(EntityDragon.class,
                            candidate -> candidate.func_70089_S())) {
                        if (dragon.func_110124_au().equals(managed) && !killedForFixture) {
                            oldDragon = managed;
                            // Native /kill is only the prerequisite for testing an already defeated fight.
                            dragon.func_174812_G();
                            killedForFixture = true;
                            changedAt = tick;
                            return null;
                        }
                    }
                    return null;
                }
                exitCenter = (BlockPos) observe(fight, "field_186121_o");
                if (exitCenter == null) return null;
                exitEntry = activeExit(end, exitCenter);
                if (exitEntry == null) return null;
                if (respawn) {
                    if (oldDragon == null) oldDragon = (UUID) observe(fight, "field_186119_m");
                    placeCrystals(player);
                    observeRespawn();
                    phase = 4;
                } else {
                    returnRequest = new ReturnRequest();
                    returnRequest.armed = true;
                    move(player, exitEntry);
                    phase = 6;
                }
                changedAt = tick;
                return null;
            }
            if (phase == 4) {
                requireEnd(player);
                observeRespawn();
                if (!"NONE".equals(lastNativePhase)) return null;
                UUID managed = (UUID) observe(fight, "field_186119_m");
                if (fight.func_186088_a().func_74767_n("DragonKilled")) return null;
                PackFactory.check(phases.contains("START") && phases.contains("PREPARING_TO_SUMMON_PILLARS")
                        && phases.contains("SUMMONING_PILLARS") && phases.contains("SUMMONING_DRAGON"),
                        "resurrection skipped an unobserved native phase " + phases);
                PackFactory.check(crystalsRemoved == 4 && beamCount == 4,
                        "four resurrection crystals were not consumed after beaming");
                PackFactory.check(managed != null && !managed.equals(oldDragon),
                        "resurrection did not assign a distinct new dragon UUID");
                newDragon = managed;
                EntityDragon spawned = liveDragon(newDragon);
                PackFactory.check(spawned != null, "native resurrection has no live new dragon entity");
                newDragonStartingAge = spawned.field_70173_aa;
                phase = 5;
                changedAt = tick;
            }
            if (phase == 5) {
                requireEnd(player);
                EntityDragon dragon = liveDragon(newDragon);
                PackFactory.check(dragon != null && dragon.field_70170_p == end
                        && dragon.func_110143_aJ() > 0, "new native dragon did not remain alive in the End");
                PackFactory.check(!fight.func_186088_a().func_74767_n("DragonKilled")
                        && newDragon.equals(observe(fight, "field_186119_m")),
                        "native fight is not tracking the new live dragon");
                aliveTicks = dragon.field_70173_aa - newDragonStartingAge;
                if (aliveTicks >= 20) return "PASS " + evidence() + " new_dragon=" + newDragon
                        + " new_dragon_alive_ticks=" + aliveTicks + " normal_ticks_only=true";
            }
            if (phase == 6 && player.field_71093_bK == 0 && player.field_70170_p == home) {
                if (awaitingTeleportConfirmation(player)) {
                    returnConfirmationWaitTicks++;
                    return null;
                }
                returnedAt = player.func_180425_c();
                PackFactory.check(returnRequest != null && returnRequest.creditsObserved && returnRequest.packetSent,
                        "End return did not complete the native client credits response");
                PackFactory.check(near(returnedAt, base.func_177982_a(8, 0, 0), 2)
                        && !player.field_71136_j, "End return missed the actual configured overworld spawn");
                return "PASS " + evidence() + " return_dimension=0 return_world_verified=true return_at="
                        + returnedAt + " credits_observed=true respawn_packet_sent=true";
            }
            return null;
        }

        private void requireEnd(EntityPlayerMP player) {
            PackFactory.check(player.field_71093_bK == 1 && player.field_70170_p == end,
                    "player left the actual End world during native fight observation");
        }

        private void build(WorldServer home, EntityPlayerMP player) {
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
                for (int y = -1; y <= 2; y++) {
                    put(home, base.func_177982_a(x, y, z), y == -1
                            ? Blocks.field_150348_b.func_176223_P() : Blocks.field_150350_a.func_176223_P());
                }
            }
            for (int x = 7; x <= 9; x++) for (int z = -1; z <= 1; z++) {
                for (int y = -1; y <= 2; y++) put(home, base.func_177982_a(x, y, z),
                        y == -1 ? Blocks.field_150348_b.func_176223_P() : Blocks.field_150350_a.func_176223_P());
            }
            List<BlockPos> frames = new ArrayList<>();
            for (EnumFacing outward : EnumFacing.Plane.HORIZONTAL) {
                for (int across = -1; across <= 1; across++) {
                    BlockPos frame = base.func_177967_a(outward, 2)
                            .func_177967_a(outward.func_176746_e(), across);
                    IBlockState state = PackFactory.block("minecraft:end_portal_frame").func_176223_P()
                            .func_177226_a(BlockEndPortalFrame.field_176508_a, outward.func_176734_d())
                            .func_177226_a(BlockEndPortalFrame.field_176507_b, false);
                    put(home, frame, state);
                    frames.add(frame);
                }
            }
            ItemStack eyes = item("ender_eye", 12);
            player.func_184611_a(EnumHand.MAIN_HAND, eyes);
            for (BlockPos frame : frames) {
                EnumActionResult result = eyes.func_77973_b().func_180614_a(player, home, frame,
                        EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1, .5F);
                PackFactory.check(result == EnumActionResult.SUCCESS
                        && home.func_180495_p(frame).func_177229_b(BlockEndPortalFrame.field_176507_b),
                        "native End eye insertion failed at " + frame);
            }
            eyesSpent = 12 - eyes.func_190916_E();
            PackFactory.check(eyesSpent == 12, "End frame did not consume twelve real eyes");
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                PackFactory.check(home.func_180495_p(base.func_177982_a(x, 0, z)).func_177230_c()
                        == PackFactory.block("minecraft:end_portal"), "native 3x3 End portal did not form");
            }
        }

        private void put(WorldServer home, BlockPos at, IBlockState state) {
            fixture.putIfAbsent(at, home.func_180495_p(at));
            home.func_180501_a(at, state, 3);
        }

        private static ItemStack item(String id, int count) {
            Item registered = Item.func_111206_d("minecraft:" + id);
            PackFactory.check(registered != null, "missing native item " + id);
            return new ItemStack(registered, count);
        }

        private static boolean obsidianPlatform(WorldServer world, BlockPos feet) {
            for (int y = -2; y <= 0; y++) {
                boolean complete = true;
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
                    if (world.func_180495_p(feet.func_177982_a(x, y, z)).func_177230_c()
                            != PackFactory.block("minecraft:obsidian")) complete = false;
                }
                if (complete) return true;
            }
            return false;
        }

        private static BlockPos activeExit(WorldServer world, BlockPos center) {
            int portals = 0;
            BlockPos entry = null;
            for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                BlockPos at = center.func_177982_a(x, 0, z);
                if (world.func_180495_p(at).func_177230_c() == PackFactory.block("minecraft:end_portal")) {
                    portals++;
                    entry = at;
                }
            }
            return portals >= 16 && world.func_180495_p(center).func_177230_c()
                    == PackFactory.block("minecraft:bedrock") ? entry : null;
        }

        private void placeCrystals(EntityPlayerMP player) {
            ItemStack stack = item("end_crystal", 4);
            player.func_184611_a(EnumHand.MAIN_HAND, stack);
            for (EnumFacing side : EnumFacing.Plane.HORIZONTAL) {
                // Cardinal bedrock is three blocks from the center. Its two-block-wide
                // crystal intersects the native detector two blocks from the center.
                BlockPos support = exitCenter.func_177967_a(side, 3);
                PackFactory.check(end.func_180495_p(support).func_177230_c() == PackFactory.block("minecraft:bedrock"),
                        "native exit has no cardinal bedrock crystal support " + support);
                EnumActionResult result = stack.func_77973_b().func_180614_a(player, end, support,
                        EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1, .5F);
                PackFactory.check(result == EnumActionResult.SUCCESS, "native End crystal placement failed " + support);
                List<EntityEnderCrystal> placed = end.func_72872_a(EntityEnderCrystal.class,
                        new AxisAlignedBB(support.func_177984_a()));
                PackFactory.check(placed.size() == 1 && placed.get(0).func_70089_S(),
                        "native item did not create exactly one live resurrection crystal");
                crystals.add(placed.get(0));
            }
            crystalsSpent = 4 - stack.func_190916_E();
            PackFactory.check(crystalsSpent == 4 && crystals.size() == 4,
                    "resurrection did not consume four actual crystal items");
            PackFactory.check(observe(fight, "field_186122_p") == DragonSpawnManager.START,
                    "four real crystal placements did not start native resurrection");
        }

        private void observeRespawn() {
            DragonSpawnManager nativePhase = (DragonSpawnManager) observe(fight, "field_186122_p");
            lastNativePhase = nativePhase == null ? "NONE" : nativePhase.name();
            lastRespawnTick = (Integer) observe(fight, "field_186123_q");
            if (nativePhase != null) phases.add(nativePhase.name());
            int beaming = 0;
            crystalsRemoved = 0;
            for (EntityEnderCrystal crystal : crystals) {
                if (crystal.func_184518_j() != null) beaming++;
                if (crystal.field_70128_L) crystalsRemoved++;
            }
            beamCount = Math.max(beamCount, beaming);
        }

        private EntityDragon liveDragon(UUID uuid) {
            for (EntityDragon dragon : end.func_175644_a(EntityDragon.class,
                    candidate -> candidate.func_70089_S())) {
                if (dragon.func_110124_au().equals(uuid)) return dragon;
            }
            return null;
        }

        private String evidence() {
            return "eyes_consumed=" + eyesSpent + " portal_blocks=9 outbound_dimension=1 actual_end_world=true"
                    + " outbound_at=" + outboundAt + " obsidian_platform=" + platformVerified
                    + " outbound_confirmation_wait_ticks=" + outboundConfirmationWaitTicks
                    + " return_confirmation_wait_ticks=" + returnConfirmationWaitTicks
                    + " exit_center=" + exitCenter + " exit_entry=" + exitEntry
                    + " prerequisite_native_kill=" + killedForFixture + " previous_dragon=" + oldDragon
                    + " crystal_items_consumed=" + crystalsSpent + " resurrection_crystals_removed=" + crystalsRemoved
                    + " beaming_crystals=" + beamCount + " observed_phases=" + phases;
        }

        void restore(WorldServer home, EntityPlayerMP player) {
            if (player.field_70170_p != home || player.field_71093_bK != 0) {
                home.func_73046_m().func_184103_al().transferPlayerToDimension(player, 0,
                        (target, entity, yaw) -> entity.func_70107_b(base.func_177958_n() + 8.5,
                                base.func_177956_o(), base.func_177952_p() + .5));
            }
            if (savedPlayer) {
                player.field_71071_by.field_70461_c = originalSlot;
                player.func_184611_a(EnumHand.MAIN_HAND, originalHand);
                player.setSpawnChunk(originalBed, originalForced, 0);
                player.setSpawnDimension(originalSpawnDimension);
            }
            if (addedStage) {
                GameStageHelper.removeStage(player, END_STAGE);
                GameStageHelper.syncPlayer(player);
            }
            for (Map.Entry<BlockPos, IBlockState> entry : fixture.entrySet()) {
                home.func_180501_a(entry.getKey(), entry.getValue(), 3);
            }
        }

        @Override String timeout() {
            ReturnRequest request = returnRequest;
            return "FAIL phase=" + phase + " dimension=" + lastDimension + " player_at=" + lastAt
                    + " native_phase=" + lastNativePhase + " native_phase_tick=" + lastRespawnTick
                    + " credits_observed=" + (request != null && request.creditsObserved)
                    + " respawn_packet_sent=" + (request != null && request.packetSent) + " " + evidence();
        }
    }
}
