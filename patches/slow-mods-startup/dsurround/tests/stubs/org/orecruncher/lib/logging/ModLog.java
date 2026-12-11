package org.orecruncher.lib.logging;
public class ModLog {
    public static int warnings;
    public void warn(String text, Object... args) { warnings++; }
}
