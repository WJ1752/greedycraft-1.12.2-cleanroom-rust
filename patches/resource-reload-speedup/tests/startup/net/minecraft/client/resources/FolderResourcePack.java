package net.minecraft.client.resources;
import java.io.File;
import testsupport.MockPack;
public class FolderResourcePack extends MockPack {
    protected final File resourcePackFile;
    public FolderResourcePack(File root) { super("declared"); resourcePackFile = root; }
}
