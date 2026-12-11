package top.outlands.foundation.aotprobe;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.util.Locale;

/** Reports the Foundation bootstrap boundary, then returns normally for AOT recording. */
public final class ProbeTarget {
    private ProbeTarget() {}

    public static void main(String[] arguments) throws Exception {
        long metaspace = 0;
        long compressedClasses = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getName().equals("Metaspace")) {
                metaspace = pool.getUsage().getUsed();
            } else if (pool.getName().equals("Compressed Class Space")) {
                compressedClasses = pool.getUsage().getUsed();
            }
        }
        String loader = ProbeTarget.class.getClassLoader().getClass().getName();
        String foundationLoader = Class.forName("top.outlands.foundation.boot.Foundation", false,
                ClassLoader.getSystemClassLoader()).getClassLoader().getClass().getName();
        System.out.printf(Locale.ROOT,
                "GC112_AOT_PROBE={\"uptime_ms\":%d,\"loaded_classes\":%d,"
                        + "\"metaspace_used_bytes\":%d,\"compressed_class_space_used_bytes\":%d,"
                        + "\"heap_used_bytes\":%d,\"probe_loader\":\"%s\",\"foundation_loader\":\"%s\"}%n",
                ManagementFactory.getRuntimeMXBean().getUptime(),
                ManagementFactory.getClassLoadingMXBean().getLoadedClassCount(),
                metaspace, compressedClasses, ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(),
                loader, foundationLoader);
        long holdMillis = Long.getLong("gc112.aot.probe.holdMillis", 0L);
        if (holdMillis < 0 || holdMillis > 5000) {
            throw new IllegalArgumentException("Probe hold must be between zero and 5000 ms");
        }
        if (holdMillis != 0) {
            Thread.sleep(holdMillis);
        }
    }
}
