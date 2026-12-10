import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Set;

import crafttweaker.api.logger.FileLogger;
import crafttweaker.api.logger.StartupLogBuffer;
import crafttweaker.mc1120.logger.MCLogger;
import crafttweaker.runtime.ILogger;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.LoaderState;
import net.minecraftforge.fml.relauncher.Side;

/** Actual baseline/overlay logger classes run in separate JVMs; outputs are byte-compared. */
public final class LoggerDifferential {
    private static int checks;
    private static ILogger scopeLogger;
    private static final RuntimeException SCOPE_FAILURE = new RuntimeException("scope failure sentinel");

    public static void main(String[] args) throws Exception {
        boolean patched = args[0].equals("patched");
        Path directory = Paths.get(args[2]);
        Files.createDirectories(directory);
        if (args[1].equals("shutdown")) {
            shutdown(directory);
            return;
        }
        for (String kind : new String[] {"file", "mc"}) {
            normal(kind, directory, patched);
            diagnostics(kind, directory);
            ioFailures(kind, directory);
            scopes(kind, directory, patched);
        }
        if (patched) helperState(directory);
        Field pending = StartupLogBuffer.class.getDeclaredField("PENDING");
        pending.setAccessible(true);
        check(((Set<?>) pending.get(null)).isEmpty(), "pending writers retained after phase");
        System.out.println("PASS actual logger differential scenarios; assertions=" + checks);
    }

    private static ILogger logger(String kind, Path file) {
        return kind.equals("file") ? new FileLogger(file.toFile()) : new MCLogger(file.toFile());
    }

    private static void normal(String kind, Path directory, boolean patched) throws Exception {
        Loader.state = LoaderState.PREINITIALIZATION;
        FMLCommonHandler.side = Side.CLIENT;
        Path path = directory.resolve(kind + "-normal.log");
        ILogger log = logger(kind, path);
        log.logInfo("outside startup");
        byte[] outside = Files.readAllBytes(path);
        check(outside.length > 0, "outside startup INFO must flush");
        StartupLogBuffer.begin();
        for (String message : new String[] {"plain", "中文 🚀 café", null, "",
                "first\nsecond\r\nthird\r", "§cRED §Lbold §rreset §xkept",
                "unpaired \ud800 and \udc00"}) {
            log.logInfo(message);
        }
        if (patched) check(Arrays.equals(outside, Files.readAllBytes(path)), "small INFO was not buffered");
        StartupLogBuffer.flushPending();
        snapshot(path, directory.resolve(kind + "-script.snapshot"));
        check(Files.size(path) > outside.length, "script boundary failed to flush");
        log.setLogDisabled(true);
        check(log.isLogDisabled(), "disabled flag changed");
        log.logDefault("THIS_DEFAULT_MUST_BE_ABSENT");
        log.logInfo("explicit info while default disabled");
        log.setLogDisabled(false);
        log.logDefault("default enabled");
        StartupLogBuffer.begin();
        for (int i = 0; i < 3000; i++) log.logInfo("bounded byte buffer " + i + " 中文 🚀");
        check(Files.size(path) > outside.length + 65536, "full buffers did not drain synchronously");
        StartupLogBuffer.end();
        snapshot(path, directory.resolve(kind + "-nested.snapshot"));
        log.logInfo("pending before command");
        log.logCommand("command §aGreen\r\nnext");
        snapshot(path, directory.resolve(kind + "-command.snapshot"));
        StartupLogBuffer.end();
        Loader.state = LoaderState.AVAILABLE;
        FMLCommonHandler.side = Side.SERVER;
        long beforeWorld = Files.size(path);
        log.logInfo("in world eager info");
        check(Files.size(path) > beforeWorld, "in-world INFO was delayed");
        if (patched) check(bufferCapacity(log) == 0, "startup byte array retained in-world");
        final ILogger concurrent = logger(kind, directory.resolve(kind + "-other-thread.log"));
        StartupLogBuffer.begin();
        final Throwable[] threadFailure = new Throwable[1];
        Thread other = new Thread(new Runnable() {
            @Override public void run() {
                try { concurrent.logInfo("other thread stays eager"); }
                catch (Throwable failure) { threadFailure[0] = failure; }
            }
        });
        other.start();
        other.join();
        check(threadFailure[0] == null, "concurrent logger failed");
        check(Files.size(directory.resolve(kind + "-other-thread.log")) > 0, "thread scope leaked");
        StartupLogBuffer.end();
        String contents = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        check(!contents.contains("THIS_DEFAULT_MUST_BE_ABSENT"), "default suppression changed");
        check(!contents.contains("WARNING") && !contents.contains("ERROR"),
                "normal output produced a warning/error");
        check(contents.contains("中文 🚀 café"), "explicit UTF-8 changed with default charset");
        close(log);
        close(concurrent);
    }

    private static void diagnostics(String kind, Path directory) throws Exception {
        Loader.state = LoaderState.INITIALIZATION;
        FMLCommonHandler.side = Side.CLIENT;
        Path path = directory.resolve(kind + "-diagnostics.log");
        ILogger log = logger(kind, path);
        StartupLogBuffer.begin();
        log.logInfo("info before warning");
        log.logWarning("warning §e中文");
        snapshot(path, directory.resolve(kind + "-warning.snapshot"));
        check(text(path).contains("warning 中文"), "warning not immediately flushed");
        log.logInfo("info before error");
        log.logError("error without throwable");
        snapshot(path, directory.resolve(kind + "-error.snapshot"));
        check(text(path).contains("error without throwable"), "error not immediately flushed");
        log.logInfo("info before stacktrace");
        Throwable cause = new IOException("cause 中文");
        cause.setStackTrace(new StackTraceElement[] {new StackTraceElement("Cause", "read", "Cause.java", 23)});
        Throwable failure = new IllegalArgumentException("failure 🚀", cause);
        failure.setStackTrace(new StackTraceElement[] {new StackTraceElement("Script", "run", "Script.zs", 17)});
        Throwable suppressed = new IllegalStateException("suppressed");
        suppressed.setStackTrace(new StackTraceElement[] {new StackTraceElement("Close", "close", "Close.java", 9)});
        failure.addSuppressed(suppressed);
        log.logError("error with stacktrace", failure);
        snapshot(path, directory.resolve(kind + "-stacktrace.snapshot"));
        String stack = text(path);
        check(stack.contains("Cause.read(Cause.java:23)") && stack.contains("Close.close(Close.java:9)")
                && stack.contains("Script.run(Script.zs:17)"), "stacktrace tail was not immediately flushed");
        log.logWarning(null);
        log.logError(null, null);
        log.setLogDisabled(true);
        log.logWarning("disabled default still warns");
        log.logError("disabled default still errors");
        snapshot(path, directory.resolve(kind + "-disabled-diagnostics.snapshot"));
        StartupLogBuffer.end();
        close(log);
    }

    private static void ioFailures(String kind, Path directory) throws Exception {
        Path path = directory.resolve(kind + "-io.log");
        ILogger log = logger(kind, path);
        Field writerField = log.getClass().getDeclaredField("writer");
        writerField.setAccessible(true);
        Writer original = (Writer) writerField.get(log);
        final IOException expected = new IOException("offline flush failure");
        writerField.set(log, new Writer() {
            @Override public void write(char[] data, int offset, int length) {}
            @Override public void flush() throws IOException { throw expected; }
            @Override public void close() {}
        });
        StartupLogBuffer.begin();
        for (int i = 0; i < 3; i++) {
            try {
                if (i == 0) log.logWarning("warning IO failure");
                else if (i == 1) log.logError("error IO failure");
                else log.logError("stacktrace IO failure", new IOException("trace"));
                throw new AssertionError("diagnostic flush IOException was swallowed");
            } catch (RuntimeException failure) {
                check(failure.getCause() == expected, "diagnostic failure identity changed");
            }
        }
        StartupLogBuffer.end();
        writerField.set(log, original);
        // The baseline PrintWriter still uses this original Writer; drain it explicitly.
        original.flush();
        original.close();
    }

    private static void scopes(String kind, Path directory, boolean patched) throws Exception {
        Path path = directory.resolve(kind + "-scope.log");
        scopeLogger = logger(kind, path);
        Object fixture = Class.forName(patched ? "LoggerPatchedScopeFixture" : "LoggerOriginalScopeFixture")
                .getDeclaredConstructor().newInstance();
        Method bool = fixture.getClass().getMethod("booleanScope", boolean.class, boolean.class);
        for (boolean value : new boolean[] {false, true}) {
            check(bool.invoke(fixture, false, value).equals(value), "boolean scope changed return");
            snapshot(path, directory.resolve(kind + "-scope-" + value + ".snapshot"));
        }
        Method nothing = fixture.getClass().getMethod("voidScope", boolean.class);
        nothing.invoke(fixture, false);
        for (Method method : new Method[] {bool, nothing}) {
            try {
                if (method == bool) method.invoke(fixture, true, false);
                else method.invoke(fixture, true);
                throw new AssertionError("scope did not propagate failure");
            } catch (InvocationTargetException failure) {
                check(failure.getCause() == SCOPE_FAILURE, "scope changed exception identity");
            }
        }
        snapshot(path, directory.resolve(kind + "-scope-failure.snapshot"));
        long before = Files.size(path);
        scopeLogger.logInfo("eager after exceptional exit");
        check(Files.size(path) > before, "exceptional scope depth leaked");
        close(scopeLogger);
        scopeLogger = null;
    }

    public static void scopeMessage() { scopeLogger.logInfo("scope body output"); }
    public static RuntimeException scopeFailure() { return SCOPE_FAILURE; }

    private static void helperState(Path directory) throws Exception {
        StartupLogBuffer bytes = new StartupLogBuffer(directory.resolve("capacity.bin").toFile());
        Field buffer = BufferedOutputStream.class.getDeclaredField("buf");
        buffer.setAccessible(true);
        check(((byte[]) buffer.get(bytes)).length == 0, "eager logger allocated startup buffer");
        StartupLogBuffer.begin();
        bytes.write(65);
        check(((byte[]) buffer.get(bytes)).length == 65536, "buffer is not 64 KiB");
        bytes.flush();
        check(((byte[]) buffer.get(bytes)).length == 0, "flush retained startup buffer");
        StartupLogBuffer.end();
        bytes.write(66);
        check(((byte[]) buffer.get(bytes)).length == 0, "in-world write allocated startup buffer");
        bytes.close();
        final IOException expected = new IOException("pending drain failure");
        final boolean[] recover = new boolean[1];
        Writer failing = new Writer() {
            @Override public void write(char[] data, int offset, int length) {}
            @Override public void flush() throws IOException { if (!recover[0]) throw expected; }
            @Override public void close() {}
        };
        StartupLogBuffer.begin();
        StartupLogBuffer.flushInfo(failing);
        Throwable primary = new Error("original body failure");
        StartupLogBuffer.endOnFailure(primary);
        check(primary.getSuppressed().length == 1 && primary.getSuppressed()[0].getCause() == expected,
                "flush failure replaced/lost original body failure");
        recover[0] = true;
        StartupLogBuffer.flushPending();
    }

    private static void shutdown(Path directory) {
        final ILogger file = logger("file", directory.resolve("file-shutdown.log"));
        final ILogger mc = logger("mc", directory.resolve("mc-shutdown.log"));
        StartupLogBuffer.begin();
        file.logInfo("pending on normal JVM shutdown 中文");
        mc.logInfo("pending on normal JVM shutdown 中文");
        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            @Override public void run() {
                file.logInfo("logging from another shutdown hook");
                mc.logInfo("logging from another shutdown hook");
            }
        }));
        System.out.println("PASS queued shutdown output; no explicit phase end");
        // A deliberately unfinished scope: only the real Runtime shutdown hook drains it.
    }

    private static int bufferCapacity(ILogger log) throws Exception {
        Field writerField = log.getClass().getDeclaredField("writer");
        writerField.setAccessible(true);
        Object writer = writerField.get(log);
        Field encoderField = writer.getClass().getDeclaredField("se");
        encoderField.setAccessible(true);
        Object encoder = encoderField.get(writer);
        Field outputField = encoder.getClass().getDeclaredField("out");
        outputField.setAccessible(true);
        Object output = outputField.get(encoder);
        Field buffer = BufferedOutputStream.class.getDeclaredField("buf");
        buffer.setAccessible(true);
        return ((byte[]) buffer.get(output)).length;
    }

    private static void close(ILogger log) throws Exception {
        Field writer = log.getClass().getDeclaredField("writer");
        writer.setAccessible(true);
        ((Writer) writer.get(log)).close();
    }

    private static String text(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static void snapshot(Path source, Path destination) throws IOException {
        Files.write(destination, Files.readAllBytes(source));
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
