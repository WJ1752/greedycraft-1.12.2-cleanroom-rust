package net.minecraft.util;

/** Test-only named API fixture; not packaged in any mod. */
public class ResourceLocation {
    private final String domain;
    private final String path;

    public ResourceLocation(String domain, String path) {
        this.domain = domain;
        this.path = path;
    }

    public String func_110624_b() { return domain; }
    public String func_110623_a() { return path; }
    public String toString() { return domain + ":" + path; }
}
