package mods.Hileb.optirefine.optifine.resources;
import java.io.File;
import testsupport.MockPack;
public final class ForgeResourcePacks {
    private static File forgePackSource(Object pack) { return ((MockPack) pack).source; }
}
