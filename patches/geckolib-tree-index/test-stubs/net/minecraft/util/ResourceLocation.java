package net.minecraft.util;

/** Test-only descriptor/string fixture; never packaged in the production jar. */
public final class ResourceLocation {
    private final String value;
    public ResourceLocation(String value) { this.value = value; }
    @Override public String toString() { return value; }
}
