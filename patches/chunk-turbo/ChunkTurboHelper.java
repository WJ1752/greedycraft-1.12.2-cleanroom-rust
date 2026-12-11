package io.github.barteks2x.chunkgenlimiter.coremod;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.concurrent.locks.StampedLock;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ChunkTurboHelper {
    private ChunkTurboHelper() {
    }

    public static int chunkSendCap() {
        return Math.max(1, Integer.getInteger("gc112.chunkSendCap", 128).intValue());
    }

    public static int computeWorkerCount() {
        return computeWorkerCount(Runtime.getRuntime().availableProcessors());
    }

    public static int computeWorkerCount(int processors) {
        return Math.min(8, Math.max(1, Integer.getInteger("gc112.chunkWorkers",
                Math.min(Math.max(2, processors / 4), 4))));
    }

    public static int computeBuilderCount(int requested, int workers) {
        return Math.min(16, Math.max(4, Integer.getInteger("gc112.chunkBuilders",
                Math.min(Math.max(workers * 2, 6), 8))));
    }

    public static Object lockedget(Long2ObjectMap<?> map, long key, StampedLock lock) {
        long stamp = lock.tryOptimisticRead();
        Object value = null;
        // Rehash may replace the parallel arrays between their reads. An invalid
        // optimistic read must discard both a result and an array bounds failure.
        try { value = map.get(key); }
        catch (ArrayIndexOutOfBoundsException failure) {
            if (lock.validate(stamp)) throw failure;
        }
        if (lock.validate(stamp)) return value;
        stamp = lock.readLock();
        try { return map.get(key); } finally { lock.unlockRead(stamp); }
    }

    public static boolean lockedcontainsKey(Long2ObjectMap<?> map, long key, StampedLock lock) {
        long stamp = lock.tryOptimisticRead();
        boolean value = false;
        try { value = map.containsKey(key); }
        catch (ArrayIndexOutOfBoundsException failure) {
            if (lock.validate(stamp)) throw failure;
        }
        if (lock.validate(stamp)) return value;
        stamp = lock.readLock();
        try { return map.containsKey(key); } finally { lock.unlockRead(stamp); }
    }

    public static Object lockedput(Long2ObjectMap<Object> map, long key, Object value, StampedLock lock) {
        long stamp = lock.writeLock();
        try { return map.put(key, value); } finally { lock.unlockWrite(stamp); }
    }

    public static Object lockedremove(Long2ObjectMap<?> map, long key, StampedLock lock) {
        long stamp = lock.writeLock();
        try { return map.remove(key); } finally { lock.unlockWrite(stamp); }
    }

    private static final ArrayList<WeakReference<Object>> DEFERRED = new ArrayList<WeakReference<Object>>();
    private static volatile int deferredCount;
    private static WeakReference<Object> trackedWorld = new WeakReference<Object>(null);
    private static long lastSweep, lastHoleScan;
    private static int holeCursor;
    private static final WeakHashMap<Object, Long> HEALED = new WeakHashMap<Object, Long>();
    private static final AtomicBoolean warned = new AtomicBoolean();

    // ClassValue avoids a static strong reference to a game class loader.
    private static final ClassValue<Access> ACCESS = new ClassValue<Access>() {
        protected Access computeValue(Class<?> type) { return new Access(type); }
    };

    private static final class Access {
        final Class<?> type;
        volatile boolean noChunkCache;
        final java.util.concurrent.ConcurrentHashMap<String, MethodHandle> methods =
                new java.util.concurrent.ConcurrentHashMap<String, MethodHandle>();
        final java.util.concurrent.ConcurrentHashMap<String, Field> fields =
                new java.util.concurrent.ConcurrentHashMap<String, Field>();
        Access(Class<?> type) { this.type = type; }
    }

    private static Object invoke(Object target, String names, Class<?>[] params, Object... args) throws Throwable {
        Access access = ACCESS.get(target.getClass());
        MethodHandle handle = access.methods.get(names);
        if (handle == null) {
            for (String name : names.split("/")) {
                try {
                    Method method = target.getClass().getMethod(name, params);
                    method.setAccessible(true);
                    handle = MethodHandles.lookup().unreflect(method);
                    access.methods.putIfAbsent(names, handle); break;
                } catch (NoSuchMethodException ignored) { }
            }
            if (handle == null) throw new NoSuchMethodException(target.getClass() + " " + names);
        }
        ArrayList<Object> arguments = new ArrayList<Object>(args.length + 1);
        arguments.add(target);
        for (Object arg : args) arguments.add(arg);
        return handle.invokeWithArguments(arguments);
    }

    private static final Class<?>[] NONE = new Class<?>[0];
    private static final Class<?>[] BOOL = { boolean.class };
    private static final Class<?>[] INTS = { int.class, int.class };

    private static Field findField(Object target, String names) throws Exception {
        Access access = ACCESS.get(target.getClass());
        Field found = access.fields.get(names);
        if (found == null) {
            search: for (String name : names.split("/")) for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
                try { found = c.getDeclaredField(name); found.setAccessible(true); break search; }
                catch (NoSuchFieldException ignored) { }
            }
            if (found == null) throw new NoSuchFieldException(target.getClass() + " " + names);
            access.fields.putIfAbsent(names, found);
        }
        return found;
    }

    private static Object field(Object target, String names) throws Exception {
        return findField(target, names).get(target);
    }

    private static void warn(Throwable failure) {
        if (warned.compareAndSet(false, true)) System.err.println("[GC112-ChunkTurbo] Deferred refresh failed: " + failure);
    }

    public static boolean restoreSubmission(boolean accepted, Object chunk) {
        if (!accepted) try { invoke(chunk, "func_178575_a/setNeedsUpdate/a", BOOL, false); }
        catch (Throwable failure) { warn(failure); }
        return accepted;
    }

    public static void onMissingNeighborDeferred(Object generator) {
        try {
            Object chunk = invoke(generator, "func_178536_b/getRenderChunk/b", NONE);
            invoke(generator, "func_178542_e/finish/e", NONE);
            synchronized (DEFERRED) {
                for (WeakReference<Object> ref : DEFERRED) if (ref.get() == chunk) return;
                if (DEFERRED.size() >= 4096) return; // finish() leaves overflow dirty for the normal retry path.
                Object world = invoke(chunk, "func_188283_p/getWorld/p", NONE);
                Object old = trackedWorld.get();
                if (world == null) return;
                if (old != world) {
                    releaseDeferred(null);
                    trackedWorld = new WeakReference<Object>(world);
                    resetHoleScan();
                }
                // finish() dirties rebuild tasks. Suppress the automatic retry only
                // for DUMMY sections; compiled geometry keeps the vanilla dirty flag.
                if (!isDummy(chunk)) return;
                invoke(chunk, "func_188282_m/clearNeedsUpdate/m", NONE);
                DEFERRED.add(new WeakReference<Object>(chunk)); deferredCount = DEFERRED.size();
            }
        } catch (Throwable failure) { warn(failure); }
    }

    private static boolean isDummy(Object chunk) throws Throwable {
        Object compiled = invoke(chunk, "func_178571_g/getCompiledChunk/h", NONE);
        return compiled == field(compiled, "field_178502_a/DUMMY/a");
    }

    public static void retryDeferredChunks(Object global) {
        try {
            synchronized (DEFERRED) {
                Object world = field(global, "field_72769_h/world/k");
                if (world == null || world != trackedWorld.get()) {
                    releaseDeferred(world);
                    trackedWorld = new WeakReference<Object>(world);
                    resetHoleScan();
                }
                long now = System.nanoTime();
                boolean scan = now - lastHoleScan >= 250000000L;
                if (world == null || (!scan && (deferredCount == 0 || now - lastSweep < 150000000L))) return;
                Object mc = field(global, "field_72777_q/mc/h");
                Object player = field(mc, "field_71439_g/player/h");
                if (player == null) return;
                double px = ((Number) field(player, "field_70165_t/posX/p")).doubleValue();
                double py = ((Number) field(player, "field_70163_u/posY/q")).doubleValue();
                double pz = ((Number) field(player, "field_70161_v/posZ/r")).doubleValue();
                if (scan) {
                    lastHoleScan = now;
                    try { scanHoles(global, world, px, py, pz, now); }
                    catch (Throwable failure) { warn(failure); }
                }
                if (deferredCount == 0 || now - lastSweep < 150000000L) return;
                lastSweep = now;
                int retries = 0;
                Iterator<WeakReference<Object>> it = DEFERRED.iterator();
                while (it.hasNext()) {
                    Object chunk = it.next().get();
                    if (chunk == null || invoke(chunk, "func_188283_p/getWorld/p", NONE) != world
                            || (Boolean) invoke(chunk, "func_178569_m/needsUpdate/n", NONE) || !isDummy(chunk)) { it.remove(); continue; }
                    Object pos = invoke(chunk, "func_178568_j/getPosition/k", NONE);
                    int x = ((Number) invoke(pos, "func_177958_n/getX/p", NONE)).intValue();
                    int y = ((Number) invoke(pos, "func_177956_o/getY/q", NONE)).intValue();
                    int z = ((Number) invoke(pos, "func_177952_p/getZ/r", NONE)).intValue();
                    double dx = x + 8 - px, dy = y + 8 - py, dz = z + 8 - pz;
                    boolean ready = dx * dx + dy * dy + dz * dz <= 576;
                    if (!ready) ready = neighbor(world, (x + 16) >> 4, z >> 4) && neighbor(world, (x - 16) >> 4, z >> 4)
                            && neighbor(world, x >> 4, (z + 16) >> 4) && neighbor(world, x >> 4, (z - 16) >> 4);
                    if (ready) {
                        wake(global, chunk);
                        it.remove();
                        if (++retries == 64) break;
                    }
                }
                deferredCount = DEFERRED.size();
            }
        } catch (Throwable failure) { warn(failure); }
    }

    private static void resetHoleScan() {
        HEALED.clear(); holeCursor = 0; lastHoleScan = 0; lastSweep = 0;
    }

    @SuppressWarnings("unchecked")
    private static void wake(Object global, Object chunk) throws Throwable {
        invoke(chunk, "func_178575_a/setNeedsUpdate/a", BOOL, false);
        findField(global, "field_147595_R/displayListEntitiesDirty/ac").setBoolean(global, true);
        ((Set<Object>) field(global, "field_175009_l/chunksToUpdate/l")).add(chunk);
    }

    private static void scanHoles(Object global, Object world, double px, double py, double pz, long now) throws Throwable {
        Object frustum = field(global, "field_175008_n/viewFrustum/o");
        if (frustum == null) return;
        Object[] chunks = (Object[]) field(frustum, "field_178164_f/renderChunks/f");
        if (chunks.length == 0) return;
        int width = ((Number) field(frustum, "field_178165_d/countChunksX/d")).intValue();
        int height = ((Number) field(frustum, "field_178168_c/countChunksY/c")).intValue();
        int depth = ((Number) field(frustum, "field_178166_e/countChunksZ/e")).intValue();
        if (width <= 0 || height <= 0 || depth <= 0 || (long) width * height * depth != chunks.length) return;
        int cx = ((int) Math.floor(px)) >> 4, cy = ((int) Math.floor(py)) >> 4, cz = ((int) Math.floor(pz)) >> 4;
        int heals = 0;
        // Vanilla ViewFrustum's modulo grid gives 27 nearby sections directly.
        for (int x = cx - 1; x <= cx + 1 && heals < 16; x++)
            for (int y = Math.max(0, cy - 1); y <= Math.min(height - 1, cy + 1) && heals < 16; y++)
                for (int z = cz - 1; z <= cz + 1 && heals < 16; z++) {
                    int index = (Math.floorMod(z, depth) * height + y) * width + Math.floorMod(x, width);
                    if (healHole(global, world, chunks[index], px, py, pz, now)) heals++;
                }
        int start = holeCursor % chunks.length, size = Math.min(256, chunks.length);
        holeCursor = (start + size) % chunks.length;
        for (int i = 0; i < size && heals < 16; i++)
            if (healHole(global, world, chunks[(start + i) % chunks.length], px, py, pz, now)) heals++;
    }

    private static boolean healHole(Object global, Object world, Object rc, double px, double py, double pz, long now) throws Throwable {
        if (rc == null || invoke(rc, "func_188283_p/getWorld/p", NONE) != world
                || (Boolean) invoke(rc, "func_178569_m/needsUpdate/n", NONE)) return false;
        Object cc = invoke(rc, "func_178571_g/getCompiledChunk/h", NONE);
        if (cc != field(cc, "field_178502_a/DUMMY/a") && !(Boolean) invoke(cc, "func_178489_a/isEmpty/a", NONE)) return false;
        Long healed = HEALED.get(rc);
        if (healed != null && now - healed.longValue() < 4000000000L) return false;
        Object pos = invoke(rc, "func_178568_j/getPosition/k", NONE);
        int x = ((Number) invoke(pos, "func_177958_n/getX/p", NONE)).intValue();
        int y = ((Number) invoke(pos, "func_177956_o/getY/q", NONE)).intValue();
        int z = ((Number) invoke(pos, "func_177952_p/getZ/r", NONE)).intValue();
        Object chunk = invoke(world, "func_72964_e/getChunkFromChunkCoords/getChunk/a", INTS, x >> 4, z >> 4);
        if (chunk == null || (Boolean) invoke(chunk, "func_76621_g/isEmpty/f", NONE)
                || (Boolean) invoke(chunk, "func_76606_c/isEmptyBetween/c", INTS, y, y + 15)) return false;
        double dx = x + 8 - px, dy = y + 8 - py, dz = z + 8 - pz;
        if (dx * dx + dy * dy + dz * dz > 576.0D
                && !(neighbor(world, (x >> 4) + 1, z >> 4) && neighbor(world, (x >> 4) - 1, z >> 4)
                    && neighbor(world, x >> 4, (z >> 4) + 1) && neighbor(world, x >> 4, (z >> 4) - 1))) return false;
        // OptiFine/OptiRefine adds this cache; vanilla has no such field.
        Access access = ACCESS.get(rc.getClass());
        if (!access.noChunkCache) {
            try { findField(rc, "chunk").set(rc, null); }
            catch (NoSuchFieldException absent) { access.noChunkCache = true; }
        }
        HEALED.put(rc, Long.valueOf(now));
        wake(global, rc);
        return true;
    }

    private static boolean neighbor(Object world, int x, int z) throws Throwable {
        Object chunk = invoke(world, "func_72964_e/getChunkFromChunkCoords/getChunk/a", INTS, x, z);
        return chunk != null && !(Boolean) invoke(chunk, "func_76621_g/isEmpty/f", NONE);
    }

    // A late worker from the previous world must not swallow retries already
    // queued for the current one. Return those chunks to vanilla scheduling.
    private static void releaseDeferred(Object currentWorld) throws Throwable {
        try {
            for (WeakReference<Object> ref : DEFERRED) {
                Object chunk = ref.get();
                if (chunk != null && (currentWorld == null
                        || invoke(chunk, "func_188283_p/getWorld/p", NONE) == currentWorld))
                    invoke(chunk, "func_178575_a/setNeedsUpdate/a", BOOL, false);
            }
        } finally { DEFERRED.clear(); deferredCount = 0; }
    }
}
