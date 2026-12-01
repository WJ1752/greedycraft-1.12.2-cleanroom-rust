import com.sun.tools.attach.VirtualMachine;
import java.io.PrintWriter;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;

public class ReadInitError {
    public static void main(String[] args) throws Exception {
        var vm = VirtualMachine.attach(args[0]);
        try {
            vm.loadAgent(Path.of("ReadInitError.jar").toAbsolutePath().toString(), args[1]);
        } finally {
            vm.detach();
        }
    }

    public static void agentmain(String output, Instrumentation instrumentation) throws Exception {
        try (var writer = new PrintWriter(Files.newBufferedWriter(Path.of(output)))) {
            for (var candidate : instrumentation.getAllLoadedClasses()) {
                if (!candidate.getName().equals("net.minecraft.client.Minecraft")) {
                    continue;
                }
                try {
                    var game = candidate.getMethod("func_71410_x").invoke(null);
                    var screen = candidate.getField("field_71462_r").get(game);
                    writer.println(screen.getClass().getName());
                    var reportField = screen.getClass().getSuperclass().getDeclaredField("report");
                    reportField.setAccessible(true);
                    var report = reportField.get(screen);
                    var failure = (Throwable) report.getClass().getMethod("func_71505_b").invoke(report);
                    failure.printStackTrace(writer);
                    return;
                } catch (ReflectiveOperationException error) {
                    error.printStackTrace(writer);
                }
            }
        }
    }
}
