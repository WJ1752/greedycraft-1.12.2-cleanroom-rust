package greedycraft.resourcefastpath;

/** Reuses names only while one fallback lookup is on the current thread's stack. */
public final class ResourcePathScope {
    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<Scope>();

    private ResourcePathScope() {}

    public static Object push(Object resource) {
        Scope previous = CURRENT.get();
        CURRENT.set(new Scope(resource));
        return previous;
    }

    public static void pop(Object previous) {
        if (previous == null) CURRENT.remove();
        else CURRENT.set((Scope) previous);
    }

    public static String lookup(Object resource, Class<?> resourceClass) {
        // Subclasses may override getters or mutate their values between pack probes.
        if (resource == null || resource.getClass() != resourceClass) return null;
        Scope scope = CURRENT.get();
        if (scope == null) return null;
        if (scope.resource == resource) return scope.name;
        return scope.metadata == resource ? scope.metadataName : null;
    }

    public static void remember(String name, Object resource, Class<?> resourceClass) {
        if (resource == null || resource.getClass() != resourceClass) return;
        Scope scope = CURRENT.get();
        if (scope == null) return;
        if (scope.resource == resource) {
            scope.name = name;
        } else if (scope.metadata == null || scope.metadata == resource) {
            // A lookup constructs one .mcmeta location; never collect arbitrary names.
            scope.metadata = resource;
            scope.metadataName = name;
        }
    }

    private static final class Scope {
        final Object resource;
        Object metadata;
        String name;
        String metadataName;

        Scope(Object resource) {
            this.resource = resource;
        }
    }
}
