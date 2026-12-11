package net.minecraftforge.fml.common;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.Logger;

/** Capture the original handler's logging call without starting Forge. */
public final class FMLLog {
    public static Level lastLevel;
    public static String lastMessage;
    public static Logger log = new Logger() {
        public void log(Level level, String message) {
            lastLevel = level;
            lastMessage = message;
        }
    };
}
