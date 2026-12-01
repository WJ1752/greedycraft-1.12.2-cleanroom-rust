package com.google.gson.internal;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Type;

/** Retains the old Gson type-resolution entry points used by LibrarianLib. */
public final class $Gson$Types {
    private static final MethodHandle GENERIC_SUPERTYPE = genericSupertypeHandle();

    private $Gson$Types() {
    }

    public static Type resolve(Type context, Class<?> rawType, Type toResolve) {
        return GsonTypes.resolve(context, rawType, toResolve);
    }

    private static Type getGenericSupertype(Type context, Class<?> rawType, Class<?> target) {
        try {
            return (Type) GENERIC_SUPERTYPE.invokeExact(context, rawType, target);
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static MethodHandle genericSupertypeHandle() {
        try {
            var lookup = MethodHandles.privateLookupIn(GsonTypes.class, MethodHandles.lookup());
            var type = MethodType.methodType(Type.class, Type.class, Class.class, Class.class);
            return lookup.findStatic(GsonTypes.class, "getGenericSupertype", type);
        } catch (ReflectiveOperationException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }
}
