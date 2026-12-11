package net.minecraft.client.resources;
import java.io.File;
import testsupport.MockPack;
public class FileResourcePack extends MockPack {
    protected final File a;
    public FileResourcePack(File root, String id) { super(id); a = root; }
}
