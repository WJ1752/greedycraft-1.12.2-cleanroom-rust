package qa.flow;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;

final class MemoryTelemetry {
    private static final MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
    private static final List<MemoryPoolMXBean> pools = ManagementFactory.getMemoryPoolMXBeans();
    private static final List<BufferPoolMXBean> buffers = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class);
    private static final long started = System.nanoTime();
    private static long next;
    private static final Pattern chunkCount = Pattern.compile("[0-9]+");

    static int loadedChunks(Minecraft client) {
        // Reuse the provider's debug API, which reads its real chunk map size.
        Matcher count = chunkCount.matcher(client.field_71441_e.func_72863_F().func_73148_d());
        if (!count.find()) throw new IllegalStateException("Missing client chunk count");
        return Integer.parseInt(count.group());
    }

    static void sample(Minecraft client, String phase) {
        long now = System.nanoTime();
        if (now < next || client.field_71441_e == null || client.field_71439_g == null) return;
        next = now + 2_000_000_000L;
        MemoryUsage heap = memory.getHeapMemoryUsage(), nonheap = memory.getNonHeapMemoryUsage();
        long metaspace = 0, metaspaceCommitted = 0, direct = 0, directCapacity = 0;
        for (MemoryPoolMXBean pool : pools) {
            if (pool.getName().equals("Metaspace")) {
                MemoryUsage usage = pool.getUsage();
                metaspace = usage.getUsed(); metaspaceCommitted = usage.getCommitted();
            }
        }
        for (BufferPoolMXBean pool : buffers) {
            if (pool.getName().equals("direct")) {
                direct = pool.getMemoryUsed(); directCapacity = pool.getTotalCapacity();
            }
        }
        FlowQa.log("MEMORY elapsed_ms=" + (now - started) / 1_000_000 + " phase=" + phase
                + " heap_used=" + heap.getUsed() + " heap_committed=" + heap.getCommitted() + " heap_max=" + heap.getMax()
                + " nonheap_used=" + nonheap.getUsed() + " nonheap_committed=" + nonheap.getCommitted() + " nonheap_max=" + nonheap.getMax()
                + " metaspace_used=" + metaspace + " metaspace_committed=" + metaspaceCommitted
                + " direct_buffer_used=" + direct + " direct_buffer_capacity=" + directCapacity
                + " loaded_chunks=" + loadedChunks(client)
                + " dimension=" + client.field_71439_g.field_71093_bK
                + " render_distance=" + client.field_71474_y.field_151451_c);
    }
}
