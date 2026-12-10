package qa.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.mrcrayfish.furniture.client.MirrorWorldLifecycle;
import com.mrcrayfish.furniture.entity.EntityMirror;
import com.mrcrayfish.furniture.proxy.ClientProxy;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

public final class WorldLeakScenario {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static TileEntity tile(World world) {
        TileEntity tile = new TileEntity();
        tile.func_145834_a(world);
        return tile;
    }

    private static RenderGlobal bind(WorldClient world) {
        Minecraft.func_71410_x().field_71441_e = world;
        return MirrorWorldLifecycle.forRender(new RenderGlobal());
    }

    public static void run(boolean patched) {
        Minecraft client = Minecraft.func_71410_x();
        WorldClient old = new WorldClient();
        RenderGlobal renderer = bind(old);
        TileEntity retained = tile(old);
        renderer.testTiles().add(retained);
        Map<EntityMirror, Integer> textures = new HashMap<>();
        EntityMirror mirror = new EntityMirror(old);
        textures.put(mirror, 101);
        ClientProxy.backupEntity = new Entity(old);
        ClientProxy.renderEntity = new Entity(old);
        ClientProxy.rendering = true;
        MirrorWorldLifecycle.unload(old, renderer, textures);
        check(renderer.testWorld() == null && !old.listeners.contains(renderer), "world/listener detach regressed");
        check(textures.isEmpty() && GlStateManager.deleted.contains(101), "texture cleanup regressed");
        check(ClientProxy.backupEntity == null && ClientProxy.renderEntity == null && !ClientProxy.rendering,
                "previous proxy cleanup regressed");
        boolean leak = renderer.testTiles().contains(retained);
        check(leak != patched, "differential cached TileEntity retention result");
        System.out.println((patched ? "CANDIDATE" : "BASELINE") + " global_tile_to_old_world_retained=" + leak);
        if (!patched) return;

        WorldClient active = new WorldClient();
        renderer = bind(active);
        TileEntity activeTile = tile(active);
        TileEntity departedTile = tile(old);
        World server = new World();
        TileEntity serverTile = tile(server);
        renderer.testTiles().add(activeTile);
        renderer.testTiles().add(departedTile);
        renderer.testTiles().add(serverTile);
        EntityMirror activeMirror = new EntityMirror(active);
        EntityMirror serverMirror = new EntityMirror(server);
        textures.put(activeMirror, 202);
        textures.put(serverMirror, 303);
        textures.put(new EntityMirror(old), 404);
        Entity backup = new Entity(active);
        ClientProxy.backupEntity = backup;
        ClientProxy.renderEntity = backup;
        ClientProxy.rendering = true;
        MirrorWorldLifecycle.unload(old, renderer, textures);
        check(!renderer.testTiles().contains(departedTile) && renderer.testTiles().contains(activeTile)
                && renderer.testTiles().contains(serverTile), "out-of-order cleanup removed another world tile");
        check(renderer.testWorld() == active && renderer.manager.field_78722_g == active
                && active.listeners.contains(renderer), "active renderer/manager/listener changed");
        check(textures.size() == 2 && ClientProxy.backupEntity == backup && ClientProxy.rendering,
                "active mirror/proxy references changed");
        System.out.println("PASS delayed old-client unload preserves active client and server-world entries");

        int deleted = GlStateManager.deleted.size();
        int queued = client.tasks.size();
        MirrorWorldLifecycle.unload(server, renderer, textures);
        check(renderer.testTiles().contains(serverTile) && textures.containsKey(serverMirror)
                && GlStateManager.deleted.size() == deleted && client.tasks.size() == queued
                && renderer.manager.field_78722_g == active, "server World unload must be a no-op");
        MirrorWorldLifecycle.unload(null, renderer, textures);
        check(textures.size() == 2 && renderer.testTiles().contains(activeTile), "null unload changed state");
        System.out.println("PASS server World and null unload are no-ops");

        WorldClient queuedOld = new WorldClient();
        RenderGlobal queuedRenderer = bind(queuedOld);
        TileEntity queuedTile = tile(queuedOld);
        queuedRenderer.testTiles().add(queuedTile);
        Map<EntityMirror, Integer> queuedTextures = new HashMap<>();
        queuedTextures.put(new EntityMirror(queuedOld), 505);
        client.clientThread = false;
        MirrorWorldLifecycle.unload(queuedOld, queuedRenderer, queuedTextures);
        check(queuedRenderer.testTiles().contains(queuedTile) && queuedTextures.size() == 1
                && !GlStateManager.deleted.contains(505) && client.tasks.size() == 1, "cleanup ran off-client-thread");
        client.clientThread = true;
        // The queued unload executes after a new client world has become active.
        client.field_71441_e = active;
        client.tasks.remove(0).run();
        check(queuedRenderer.testTiles().isEmpty() && queuedTextures.isEmpty()
                && queuedRenderer.testWorld() == active && queuedRenderer.manager.field_78722_g == active
                && !queuedOld.listeners.contains(queuedRenderer), "queued unload lost active-world binding");
        System.out.println("PASS client-thread scheduling and replacement active-world binding");

        List<Integer> pending = new ArrayList<>();
        MirrorWorldLifecycle.remove(activeMirror, textures, pending);
        MirrorWorldLifecycle.remove(activeMirror, textures, pending);
        check(pending.size() == 1 && pending.get(0) == 202 && textures.containsKey(serverMirror),
                "previous per-mirror removal regressed");
        MirrorWorldLifecycle.unload(queuedOld, queuedRenderer, queuedTextures);
        check(queuedRenderer.testWorld() == active && queuedRenderer.manager.field_78722_g == active,
                "duplicate unload disturbed active world");
        System.out.println("PASS previous mirror removal and duplicate unload behavior");
    }
}
