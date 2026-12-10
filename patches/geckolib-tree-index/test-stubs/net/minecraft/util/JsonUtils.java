package net.minecraft.util;

/** Test-only Gson bridge for Minecraft's resource reader; never packaged. */
public final class JsonUtils {
    private JsonUtils() {}
    public static <T> T func_193839_a(com.google.gson.Gson gson, java.io.Reader reader, Class<T> type) {
        return gson.fromJson(reader, type);
    }
}
