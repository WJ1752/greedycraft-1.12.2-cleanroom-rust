package greedycraft.resourcefastpath;

import java.lang.ref.WeakReference;
import java.util.List;

/** Coalesces only CLS's immediately repeated broadcast; never defers mod reloads. */
public final class PreinitReloadGate {
    private static WeakReference<Object> manager = new WeakReference<Object>(null);
    private static Object[] packs;
    private static Thread thread;
    private PreinitReloadGate() { }

    public static synchronized boolean skip(Object current, List<?> resources) {
        if (Boolean.getBoolean("gc112.resourceReload.disableCoalescing")
                || manager.get() != current || thread != Thread.currentThread()
                || packs == null || packs.length != resources.size()) return false;
        for (int i = 0; i < packs.length; i++) {
            if (packs[i] != resources.get(i)) return false;
        }
        // Do not use Loader state: CLS also performs a necessary first reload, and
        // Forge's initial reload occurs inside the same enclosing loading method.
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (frame.getClassName().equals(
                    "alexiil.mc.mod.load.render.MinecraftDisplayerRenderer")
                    && frame.getMethodName().equals("<init>")) return true;
        }
        return false;
    }

    public static synchronized void completed(Object current, List<?> resources) {
        manager = new WeakReference<Object>(current);
        packs = resources.toArray();
        thread = Thread.currentThread();
    }
}
