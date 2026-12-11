package net.minecraft.nbt;

import java.util.LinkedHashMap;
import java.util.Map;

public final class NBTTagCompound {
    private final Map<String, String> values = new LinkedHashMap<String, String>();
    public void func_74778_a(String key, String value) { values.put(key, value); }
    public String func_74779_i(String key) { return values.containsKey(key) ? values.get(key) : ""; }
    public NBTTagCompound func_74737_b() {
        NBTTagCompound copy = new NBTTagCompound();
        copy.values.putAll(values);
        return copy;
    }
    @Override public boolean equals(Object other) {
        return other instanceof NBTTagCompound && values.equals(((NBTTagCompound) other).values);
    }
    @Override public int hashCode() { return values.hashCode(); }
    @Override public String toString() { return values.toString(); }
}
