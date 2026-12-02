package com.mrcrayfish.furniture.client;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.mrcrayfish.furniture.entity.EntityMirror;
import com.mrcrayfish.furniture.proxy.ClientProxy;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.world.World;

/** Client-side lifecycle hooks for furniture 6.3.1, using its production SRG names. */
public final class MirrorWorldLifecycle {
    private static WorldClient boundWorld;

    private MirrorWorldLifecycle() {}

    public static RenderGlobal forRender(RenderGlobal renderer) {
        WorldClient current = Minecraft.func_71410_x().field_71441_e;
        if (boundWorld != current) {
            bind(renderer, current);
        }
        return renderer;
    }

    public static void unload(World departed, RenderGlobal renderer, Map<EntityMirror, Integer> textures) {
        Minecraft client = Minecraft.func_71410_x();
        if (!client.func_152345_ab()) {
            client.func_152344_a(() -> unload(departed, renderer, textures));
            return;
        }

        Iterator<Map.Entry<EntityMirror, Integer>> entries = textures.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<EntityMirror, Integer> entry = entries.next();
            if (entry.getKey().field_70170_p == departed) {
                GlStateManager.func_179150_h(entry.getValue());
                entries.remove();
            }
        }

        if (ClientProxy.backupEntity != null && ClientProxy.backupEntity.field_70170_p == departed) {
            ClientProxy.backupEntity = null;
        }
        if (ClientProxy.renderEntity != null && ClientProxy.renderEntity.field_70170_p == departed) {
            ClientProxy.renderEntity = null;
            ClientProxy.rendering = false;
        }
        if (boundWorld == departed) {
            // For an out-of-order unload, preserve the active world's shared RenderManager and shader context.
            WorldClient active = client.field_71441_e;
            bind(renderer, active == departed ? null : active);
        }
    }

    private static void bind(RenderGlobal renderer, WorldClient world) {
        boundWorld = world;
        renderer.func_72732_a(world);
    }

    public static void remove(EntityMirror mirror, Map<EntityMirror, Integer> textures, List<Integer> pendingRemoval) {
        Integer texture = textures.remove(mirror);
        if (texture != null) {
            pendingRemoval.add(texture);
        }
    }
}
