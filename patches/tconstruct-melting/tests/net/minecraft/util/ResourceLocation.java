package net.minecraft.util;

public final class ResourceLocation {
    private final String value;
    public ResourceLocation(String namespace, String path) { value = namespace + ":" + path; }
    public ResourceLocation(String value) { this.value = value.indexOf(':') < 0 ? "minecraft:" + value : value; }
    @Override public boolean equals(Object other) {
        return other instanceof ResourceLocation && value.equals(((ResourceLocation) other).value);
    }
    @Override public int hashCode() { return value.hashCode(); }
    @Override public String toString() { return value; }
}
