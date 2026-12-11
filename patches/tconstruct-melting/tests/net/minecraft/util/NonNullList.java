package net.minecraft.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

/** Test-only SRG API fixture. No fixture classes are packaged into the mod. */
public class NonNullList<E> extends ArrayList<E> {
    public static <E> NonNullList<E> func_191196_a() { return new NonNullList<E>(); }
    public static <E> NonNullList<E> func_191197_a(int size, E value) {
        NonNullList<E> result = new NonNullList<E>();
        result.addAll(Collections.nCopies(size, value));
        return result;
    }
    @SafeVarargs
    public static <E> NonNullList<E> func_193580_a(E defaultValue, E... values) {
        NonNullList<E> result = new NonNullList<E>();
        result.addAll(Arrays.asList(values));
        return result;
    }
}
