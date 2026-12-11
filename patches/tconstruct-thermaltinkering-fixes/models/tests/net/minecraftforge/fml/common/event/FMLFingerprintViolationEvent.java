package net.minecraftforge.fml.common.event;

import java.io.File;

/** Only the source-file API used by the real ConArm event handler. */
public final class FMLFingerprintViolationEvent {
    public File getSource() {
        return new File("conarm-local-model-fix.jar");
    }
}
