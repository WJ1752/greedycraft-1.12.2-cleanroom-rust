package net.minecraft.client.util;

/** Test-only checked exception descriptor; never packaged. */
public class JsonException extends java.io.IOException {
    public JsonException(String message) { super(message); }
}
