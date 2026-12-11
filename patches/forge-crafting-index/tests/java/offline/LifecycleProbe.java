package offline;

/** Target of the synthetic original-body delegate; the real game class is never initialized. */
public final class LifecycleProbe {
    static Runnable action;
    static boolean reload;
    static int calls;

    private LifecycleProbe() {}

    public static void run(boolean value) {
        reload = value;
        calls++;
        action.run();
    }
}
