package net.minecraftforge.fml.client;
import java.io.File;
public final class FMLFileResourcePack extends net.minecraft.client.resources.FileResourcePack {
    public FMLFileResourcePack(File file, String id) { super(file, id); source = file; }
}
