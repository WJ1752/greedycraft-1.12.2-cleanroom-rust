package qa.flow;

import static qa.flow.BioFoundryAll.require;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.boss.EntityWither;
import net.minecraft.entity.monster.EntityIronGolem;
import net.minecraft.entity.monster.EntitySnowman;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.ContainerBeacon;
import net.minecraft.inventory.ContainerEnchantment;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.client.CPacketCustomPayload;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;

final class VanillaStructures {
    private static final String GROUP = "vanilla-structures/";
    private static final GameProfile TEST_PLAYER = new GameProfile(
            UUID.fromString("1d5a0edf-2047-4bf1-b906-dd3539588450"), "StructureQA");
    private static final List<MachineTrial> trials = new ArrayList<>();

    static boolean run(WorldServer world, EntityPlayerMP player, BlockPos origin, int tick,
                       BiConsumer<String, String> record) {
        if (tick == 0) {
            trials.clear();
            add(new Beacon(origin));
            add(new Bookshelves(origin.func_177982_a(-16, 0, 0)));
            add(new Golem("vanilla/snow-golem", origin.func_177982_a(-8, 0, 12), false));
            add(new Golem("vanilla/iron-golem", origin.func_177982_a(0, 0, 12), true));
            add(new Wither(origin.func_177982_a(8, 0, 12)));
        }
        return MachineTrial.update(trials, world, player, tick, 540, record);
    }

    private static void add(MachineTrial trial) {
        if (MachineSuite.selected(GROUP + trial.id)) trials.add(trial);
    }

    private static void place(WorldServer world, BlockPos pos, String name) {
        world.func_180501_a(pos, Block.func_149684_b("minecraft:" + name).func_176223_P(), 3);
    }

    private static ItemStack item(String name, int count, int meta) {
        return new ItemStack(Item.func_111206_d("minecraft:" + name), count, meta);
    }

    private static final class Beacon extends MachineTrial {
        private final Potion[] effects = {
                Potion.func_180142_b("minecraft:speed"), Potion.func_180142_b("minecraft:resistance"),
                Potion.func_180142_b("minecraft:strength"), Potion.func_180142_b("minecraft:strength")
        };
        private final List<String> evidence = new ArrayList<>();
        private TileEntityBeacon beacon;
        private int tier = 1;
        private boolean selected;
        private boolean paid;

        Beacon(BlockPos base) {
            super("vanilla/beacon-four-tiers", base);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            if (tick == 0) {
                buildLayer(world);
                place(world, base, "beacon");
                beacon = (TileEntityBeacon) world.func_175625_s(base);
                beacon.func_174908_m();
                player.field_71135_a.func_147364_a(base.func_177958_n() + 0.5, base.func_177956_o() + 2,
                        base.func_177952_p() + 3.5, 0, 20);
            }
            if (beacon.func_174887_a_(0) != tier) return null;
            Potion effect = effects[tier - 1];
            if (!selected) {
                player.func_184589_d(effect);
                player.func_71007_a(beacon);
                try {
                    require(player.field_71070_bA instanceof ContainerBeacon, "beacon container did not open");
                    Slot payment = player.field_71070_bA.func_75139_a(0);
                    ItemStack ingot = item("iron_ingot", 1, 0);
                    require(payment.func_75214_a(ingot), "beacon rejected iron ingot");
                    payment.func_75215_d(ingot);
                    int primary = Potion.func_188409_a(effect);
                    PacketBuffer request = new PacketBuffer(Unpooled.buffer(8));
                    try {
                        request.writeInt(primary);
                        request.writeInt(tier == 4 ? primary : 0);
                        player.field_71135_a.func_147349_a(new CPacketCustomPayload("MC|Beacon", request));
                    } finally {
                        request.release();
                    }
                    paid = !payment.func_75216_d();
                    require(paid, "beacon did not consume its payment");
                    require(beacon.func_174887_a_(1) == primary
                            && beacon.func_174887_a_(2) == (tier == 4 ? primary : Potion.func_188409_a(null)),
                            "beacon did not retain the selected effects primary=" + beacon.func_174887_a_(1)
                                    + " secondary=" + beacon.func_174887_a_(2));
                    selected = true;
                } finally {
                    player.func_71053_j();
                }
            }
            // Recalculate through the beacon's normal block-event update while the observer is in range.
            player.field_71135_a.func_147364_a(base.func_177958_n() + 0.5, base.func_177956_o() + 2,
                    base.func_177952_p() + 3.5, 0, 20);
            beacon.func_174908_m();
            PotionEffect actual = player.func_70660_b(effect);
            int amplifier = tier == 4 ? 1 : 0;
            if (actual == null || actual.func_76458_c() != amplifier || actual.func_76459_b() <= 0) return null;
            evidence.add(tier + "=" + effect.getRegistryName() + "/" + (amplifier + 1) + "/" + actual.func_76459_b() + "ticks");
            player.func_184589_d(effect);
            if (tier == 4) return "PASS tick=" + tick + " paidIngots=4 levels=" + evidence;
            tier++;
            selected = false;
            paid = false;
            buildLayer(world);
            beacon.func_174908_m();
            return null;
        }

        private void buildLayer(WorldServer world) {
            for (int x = -tier; x <= tier; x++) {
                for (int z = -tier; z <= tier; z++) {
                    BlockPos at = base.func_177982_a(x, -tier, z);
                    place(world, at, "iron_block");
                    Block actual = world.func_180495_p(at).func_177230_c();
                    require(actual.isBeaconBase(world, at, base),
                            "invalid beacon base at " + at + " block=" + actual.getRegistryName());
                }
            }
        }

        @Override String timeout() {
            return "FAIL beacon tier=" + tier + " formed=" + beacon.func_174887_a_(0) + " paid=" + paid + " previous=" + evidence;
        }
    }

    private static final class Bookshelves extends MachineTrial {
        Bookshelves(BlockPos base) {
            super("vanilla/bookshelf-enchanting", base);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            place(world, base, "enchanting_table");
            FakePlayer enchanter = FakePlayerFactory.get(world, TEST_PLAYER);
            enchanter.func_70012_b(base.func_177958_n() + 0.5, base.func_177956_o(), base.func_177952_p() + 1.5, 0, 0);
            enchanter.field_71075_bZ.field_75098_d = false;
            enchanter.field_71068_ca = 30;
            ContainerEnchantment table = new ContainerEnchantment(enchanter.field_71071_by, world, base);
            table.func_75139_a(0).func_75215_d(item("iron_pickaxe", 1, 0));
            int[] bare = table.field_75167_g.clone();
            int shelves = 0;
            for (int x = -2; x <= 2; x++) {
                for (int z = -2; z <= 2; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != 2 || (x == 0 && z == 2)) continue;
                    place(world, base.func_177982_a(x, 0, z), "bookshelf");
                    shelves++;
                }
            }
            table.func_75130_a(table.field_75168_e);
            int[] full = table.field_75167_g.clone();
            require(full[2] == 30 && full[2] > bare[2],
                    "enchantment offers bare=" + Arrays.toString(bare) + " shelves=" + Arrays.toString(full));
            table.func_75139_a(1).func_75215_d(item("dye", 3, 4));
            require(table.func_75140_a(enchanter, 2), "level-30 enchantment offer could not be selected");
            ItemStack output = table.func_75139_a(0).func_75211_c();
            require(output.func_77948_v() && table.func_75139_a(1).func_75211_c().func_190926_b()
                    && enchanter.field_71068_ca == 27, "level-30 enchantment did not produce output and consume XP and lapis");
            return "PASS shelves=" + shelves + " bare=" + Arrays.toString(bare) + " full=" + Arrays.toString(full)
                    + " xpUsed=3 lapisUsed=3 output=" + output.func_77986_q();
        }
    }

    private static final class Golem extends MachineTrial {
        private final boolean iron;

        Golem(String id, BlockPos base, boolean iron) {
            super(id, base);
            this.iron = iron;
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            String material = iron ? "iron_block" : "snow";
            List<BlockPos> parts = new ArrayList<>();
            parts.add(base);
            parts.add(base.func_177984_a());
            if (iron) {
                parts.add(base.func_177982_a(-1, 1, 0));
                parts.add(base.func_177982_a(1, 1, 0));
            }
            for (BlockPos part : parts) place(world, part, material);
            BlockPos head = base.func_177981_b(2);
            parts.add(head);
            AxisAlignedBB area = new AxisAlignedBB(base).func_186662_g(3);
            Class<? extends Entity> type = iron ? EntityIronGolem.class : EntitySnowman.class;
            require(world.func_72872_a(type, area).isEmpty(), "existing golem would invalidate this test");
            place(world, head, "pumpkin");
            List<? extends Entity> spawned = world.func_72872_a(type, area);
            for (Entity golem : spawned) golem.func_70106_y();
            require(spawned.size() == 1 && parts.stream().allMatch(world::func_175623_d), "golem did not spawn or structure was not consumed");
            return "PASS blocksConsumed=" + parts.size() + " entity=" + spawned.get(0).getClass().getSimpleName();
        }
    }

    private static final class Wither extends MachineTrial {
        Wither(BlockPos base) {
            super("vanilla/wither-summoning", base);
        }

        @Override String step(WorldServer world, EntityPlayerMP player, int tick) {
            List<BlockPos> body = Arrays.asList(base, base.func_177982_a(-1, 1, 0), base.func_177981_b(1), base.func_177982_a(1, 1, 0));
            for (BlockPos part : body) place(world, part, "soul_sand");
            AxisAlignedBB area = new AxisAlignedBB(base).func_186662_g(4);
            require(world.func_72872_a(EntityWither.class, area).isEmpty(), "existing wither would invalidate this test");
            EnumDifficulty difficulty = world.func_175659_aa();
            FakePlayer builder = FakePlayerFactory.get(world, TEST_PLAYER);
            builder.func_70012_b(base.func_177958_n() + 0.5, base.func_177956_o(), base.func_177952_p() + 2.5, 0, 0);
            try {
                if (difficulty == EnumDifficulty.PEACEFUL) world.func_72912_H().func_176144_a(EnumDifficulty.NORMAL);
                for (int x = -1; x <= 1; x++) {
                    ItemStack skull = item("skull", 1, 1);
                    builder.func_184611_a(EnumHand.MAIN_HAND, skull);
                    EnumActionResult result = skull.func_77973_b().func_180614_a(builder, world,
                            base.func_177982_a(x, 1, 0), EnumHand.MAIN_HAND, EnumFacing.UP, 0.5f, 1f, 0.5f);
                    require(result == EnumActionResult.SUCCESS && skull.func_190926_b(), "wither skull placement failed at x=" + x);
                }
                List<EntityWither> spawned = world.func_72872_a(EntityWither.class, area);
                require(spawned.size() == 1 && body.stream().allMatch(world::func_175623_d)
                        && spawned.get(0).func_82212_n() > 0, "wither or initial charge was missing after skull placement");
                return "PASS skullsConsumed=3 soulSandConsumed=4 initialChargeTicks=" + spawned.get(0).func_82212_n();
            } finally {
                for (EntityWither wither : world.func_72872_a(EntityWither.class, area)) wither.func_70106_y();
                if (difficulty == EnumDifficulty.PEACEFUL) world.func_72912_H().func_176144_a(difficulty);
                builder.func_184611_a(EnumHand.MAIN_HAND, ItemStack.field_190927_a);
            }
        }
    }
}
