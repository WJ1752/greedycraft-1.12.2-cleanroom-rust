import net.minecraftforge.event.AttachCapabilitiesEvent;

/** Loaded with each real event class, so measured calls have no reflection overhead. */
public final class EmptyBenchmark {
    static volatile Object escape;
    static volatile long consumed;
    public static long[] run(int count) {
        com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean)
            java.lang.management.ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().getId();
        long bytes = bean.getThreadAllocatedBytes(thread);
        long start = System.nanoTime();
        long sum = 0;
        for (int i = 0; i < count; i++) {
            AttachCapabilitiesEvent<Object> event = new AttachCapabilitiesEvent<>(Object.class, EmptyBenchmark.class);
            escape = event; // Force the event and its eager maps to escape scalar replacement.
            if (event.getCapabilities().isEmpty()) sum++;
            if (event.getCapabilities().containsKey(null)) sum += 100;
        }
        long elapsed = System.nanoTime() - start;
        long allocated = bean.getThreadAllocatedBytes(thread) - bytes;
        consumed = sum;
        if (sum != count) throw new AssertionError("benchmark checksum");
        return new long[] {elapsed, allocated, sum};
    }
}
