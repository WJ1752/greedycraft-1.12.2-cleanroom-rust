package net.minecraftforge.fml.client;
import java.io.File;
public final class FMLFolderResourcePack extends net.minecraft.client.resources.FolderResourcePack {
    public FMLFolderResourcePack(File file) { super(file); source = file; }
}
