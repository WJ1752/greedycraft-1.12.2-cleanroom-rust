import greedycraft.resourcefastpath.ResourcePathScope;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicReference;

/** Deterministic helper checks; no game, GC timing, or JUnit dependency. */
public final class ResourcePathScopeVerifier {
    private static int checks;
    private ResourcePathScopeVerifier() {}

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        check(current() == null, "starts without scope");
        EqualKey root = new EqualKey(), equal = new EqualKey();
        EqualKey meta = new EqualKey(), third = new EqualKey();
        ResourcePathScope.remember("outside", root, EqualKey.class);
        check(ResourcePathScope.lookup(root, EqualKey.class) == null, "outside remember is inert");
        Object previous = ResourcePathScope.push(root);
        check(previous == null, "first push returns null");
        try {
            check(ResourcePathScope.lookup(root, EqualKey.class) == null, "cold root");
            ResourcePathScope.remember("assets/test/root", root, EqualKey.class);
            check("assets/test/root".equals(ResourcePathScope.lookup(root, EqualKey.class)), "root remembered");
            check(ResourcePathScope.lookup(equal, EqualKey.class) == null, "identity, never equals");
            ResourcePathScope.remember("assets/test/root.mcmeta", meta, EqualKey.class);
            ResourcePathScope.remember("must-not-retain", third, EqualKey.class);
            check(ResourcePathScope.lookup(third, EqualKey.class) == null, "third identity excluded");
            check("assets/test/root.mcmeta".equals(ResourcePathScope.lookup(meta, EqualKey.class)), "metadata remains");
            check(referenceFields(current()) == 4, "bounded scope: two object and two string references");
            ResourcePathScope.remember("replacement", meta, EqualKey.class);
            check("replacement".equals(ResourcePathScope.lookup(meta, EqualKey.class)), "same metadata identity updates");
            check(ResourcePathScope.lookup(root, Object.class) == null, "exact class token required");
            Child child = new Child();
            ResourcePathScope.remember("child", child, EqualKey.class);
            check(ResourcePathScope.lookup(child, EqualKey.class) == null, "subclass is never cached");
            ResourcePathScope.remember("null", null, EqualKey.class);
            check(ResourcePathScope.lookup(null, EqualKey.class) == null, "null resource is a miss");
            Object outer = current();
            Object nestedPrevious = ResourcePathScope.push(equal);
            check(nestedPrevious == outer, "nested push returns exact previous scope");
            try {
                check(ResourcePathScope.lookup(root, EqualKey.class) == null, "nested scope hides outer root");
                ResourcePathScope.remember("inner", equal, EqualKey.class);
                check("inner".equals(ResourcePathScope.lookup(equal, EqualKey.class)), "inner root remembered");
            } finally { ResourcePathScope.pop(nestedPrevious); }
            check(current() == outer, "exact outer scope restored");
            check("assets/test/root".equals(ResourcePathScope.lookup(root, EqualKey.class)), "outer cache restored");
            AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
            Thread worker = new Thread(() -> {
                try {
                    check(current() == null, "another thread starts empty");
                    Object old = ResourcePathScope.push(root);
                    try {
                        check(ResourcePathScope.lookup(root, EqualKey.class) == null, "threads do not share strings");
                        ResourcePathScope.remember("thread", root, EqualKey.class);
                        check("thread".equals(ResourcePathScope.lookup(root, EqualKey.class)), "thread own scope");
                    } finally { ResourcePathScope.pop(old); }
                    check(current() == null, "worker pop removes thread data");
                } catch (Throwable error) { failure.set(error); }
            }, "resource-scope-verifier");
            worker.start(); worker.join(10000);
            check(!worker.isAlive(), "worker finished");
            if (failure.get() != null) throw new AssertionError("thread isolation", failure.get());
            check(current() == outer, "worker leaves caller scope intact");
        } finally { ResourcePathScope.pop(previous); }
        check(current() == null, "pop leaves no resource, metadata, or strings in ThreadLocal");
        check(ResourcePathScope.lookup(root, EqualKey.class) == null, "popped root inaccessible");
        Object old = ResourcePathScope.push(null);
        try {
            check(ResourcePathScope.lookup(null, EqualKey.class) == null, "null-root lookup is a miss");
        } finally { ResourcePathScope.pop(old); }
        check(current() == null, "null-root scope removed");
        System.out.println("PASS helper: " + checks + " checks; identity, two slots, subclasses, nesting, threads, null, cleanup");
    }

    static Object current() throws Exception {
        Field field = ResourcePathScope.class.getDeclaredField("CURRENT");
        field.setAccessible(true);
        return ((ThreadLocal<?>) field.get(null)).get();
    }

    private static int referenceFields(Object scope) throws Exception {
        int count = 0;
        for (Field field : scope.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
            check(field.getType() == Object.class || field.getType() == String.class, "scope contains no collection or linked parent");
            count++;
        }
        return count;
    }

    private static synchronized void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError(label);
    }

    private static class EqualKey {
        @Override public boolean equals(Object other) { return other instanceof EqualKey; }
        @Override public int hashCode() { return 1; }
    }
    private static final class Child extends EqualKey {}
}
