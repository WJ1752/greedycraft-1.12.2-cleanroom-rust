package pl.asie.foamfix;

import org.apache.logging.log4j.Logger;

public final class FoamFix {
    private static final Logger LOGGER = message -> {};

    public static Logger getLogger() {
        return LOGGER;
    }
}
