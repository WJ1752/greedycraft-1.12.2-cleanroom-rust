package greedycraft.client;

import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraft.item.ItemDoor;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.Side;

@Mod(modid = TwilightDoorModels.ID, name = "GreedyCraft Twilight Door Models", version = "1.0",
        clientSideOnly = true, acceptableRemoteVersions = "*", dependencies = "after:twilightforest")
public final class TwilightDoorModels {
    static final String ID = "gc112_twilight_doors";

    @Mod.EventBusSubscriber(modid = ID, value = Side.CLIENT)
    public static final class ClientEvents {
        private static final String[] WOODS = {
                "twilight_oak", "canopy", "mangrove", "dark", "time", "trans", "mine", "sort"
        };

        @SubscribeEvent
        public static void registerDoorModels(ModelRegistryEvent event) {
            for (String wood : WOODS) {
                ResourceLocation id = new ResourceLocation("twilightforest", wood + "_door");
                Item item = ForgeRegistries.ITEMS.getValue(id);
                if (item instanceof ItemDoor) {
                    ModelLoader.setCustomModelResourceLocation(item, 0, new ModelResourceLocation(id, "inventory"));
                }
            }
        }
    }
}
