package c4.conarm.client.utils;

import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import slimeknights.tconstruct.common.ModelRegisterUtil;
import slimeknights.tconstruct.library.client.model.ModelHelper;
import slimeknights.tconstruct.library.modifiers.IModifier;

/** Keep implicit armor definitions registered so later resource packs can supply them. */
public final class OptionalArmorModifierModels {
    private static final Set<String> OPTIONAL = Collections.newSetFromMap(
            new ConcurrentHashMap<String, Boolean>());

    private OptionalArmorModifierModels() {
    }

    /** Called only by ConArm's implicit default registration in ClientProxy. */
    public static void register(IModifier modifier, ResourceLocation location) {
        if ("conarm".equals(location.func_110624_b())
                && ("models/item/modifiers/" + modifier.getIdentifier())
                    .equals(location.func_110623_a())) {
            OPTIONAL.add(location.toString());
        }
        ModelRegisterUtil.registerModifierModel(modifier, location);
    }

    public static Reader getReaderForTextureDefinition(ResourceLocation location) throws IOException {
        if (!OPTIONAL.contains(location.toString())) {
            return ModelHelper.getReaderForResource(location);
        }
        IResourceManager manager = Minecraft.func_71410_x().func_110442_L();
        ResourceLocation definition = new ResourceLocation(location.func_110624_b(),
                location.func_110623_a() + ".json");
        IResource resource;
        try {
            resource = manager.func_110536_a(definition);
        } catch (FileNotFoundException absent) {
            return new StringReader("{\"textures\":{}}");
        }
        // Stream creation/read and the caller's JSON parsing must still fail normally.
        return new BufferedReader(new InputStreamReader(resource.func_110527_b(), StandardCharsets.UTF_8));
    }
}
