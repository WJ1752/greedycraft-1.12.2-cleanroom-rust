package qa.flow;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Runs against the actual compiled probe and installed dependencies, without Minecraft. */
public final class OfflineMemoryChecks {
    private static Object field(Class<?> owner, String name) throws Exception {
        Field value = owner.getDeclaredField(name);
        value.setAccessible(true);
        return value.get(null);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        check(!new File(".gc112-benchmark-instance").exists(), "Use an offline work directory");
        check(!(Boolean) field(FlowQa.class, "ENABLED"), "Game probe must remain disabled");
        check(field(MemoryTelemetry.class, "memory") == ManagementFactory.getMemoryMXBean(), "Real JVM memory bean");
        check(!((java.util.List<?>) field(MemoryTelemetry.class, "pools")).isEmpty(), "Real memory pools");
        check(!((java.util.List<?>) field(MemoryTelemetry.class, "buffers")).isEmpty(), "Real buffer pools");

        int[] dimensions = (int[]) field(GameplayMemory.class, "dimensions");
        int[] durations = (int[]) field(GameplayMemory.class, "durations");
        check(java.util.Arrays.equals(dimensions, new int[] {0, -1, 0, 1, 0}), "Real dimension roundtrip route");
        check(dimensions.length == durations.length, "Every route leg has a duration");
        Field leg = GameplayMemory.class.getDeclaredField("leg");
        leg.setAccessible(true);
        String[] phases = (String[]) field(GameplayMemory.class, "phases");
        for (int index = 0; index < phases.length; index++) {
            leg.setInt(null, index);
            check(GameplayMemory.phase().equals(phases[index]), "Route phase " + index);
            check(durations[index] >= 200, "Route sampling duration " + index);
        }
        leg.setInt(null, phases.length);
        check(GameplayMemory.phase().equals("memorySteady"), "Completed route phase must remain valid");
        leg.setInt(null, 0);

        Map<String, ArrayList<Long>> values = new LinkedHashMap<>();
        ArrayList<Long> times = new ArrayList<>();
        times.add(100_000_000L); times.add(10_000_000L); times.add(20_000_000L);
        values.put("offline", times);
        Method report = FlowQa.class.getDeclaredMethod("report", String.class, Map.class);
        report.setAccessible(true);
        report.invoke(null, "FRAME", values);
        String line = new String(Files.readAllBytes(new File("mixed-factory-results.txt").toPath()), StandardCharsets.UTF_8);
        check(line.contains("FRAME offline n=3 mean=43.33 p95=100.00 p99=100.00 max=100.00 over50=1"), "Frame statistics");
        check(line.contains("sampledSeconds=0.13 perMin=461.54"), "Frame duration and slow-frame rate");
        System.out.println("PASS offline Java: class verification, JVM beans, dimension route, phase boundaries, frame statistics");
    }
}
