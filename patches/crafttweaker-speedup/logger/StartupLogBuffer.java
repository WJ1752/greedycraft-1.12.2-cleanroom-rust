package crafttweaker.api.logger;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.Writer;
import java.util.LinkedHashSet;
import java.util.Set;

/** Synchronous buffering limited to the original script/action loading scopes. */
public final class StartupLogBuffer extends BufferedOutputStream {
    private static final byte[] EMPTY = new byte[0];
    private static final Set<Writer> PENDING = new LinkedHashSet<Writer>();
    private static final ThreadLocal<Integer> DEPTH = new ThreadLocal<Integer>();
    private static volatile boolean enabled;
    private static volatile boolean stopping;
    private static boolean hookAttempted;

    public StartupLogBuffer(File file) throws FileNotFoundException {
        super(new FileOutputStream(file), 1);
        buf = EMPTY;
        ensureShutdownHook();
    }

    private static boolean bufferingThread() {
        Integer depth = DEPTH.get();
        if (depth == null) DEPTH.remove();
        return enabled && !stopping && depth != null && depth > 0;
    }

    private boolean prepareBuffer() {
        if (buf.length == 0 && bufferingThread()) buf = new byte[64 * 1024];
        return buf.length != 0;
    }

    @Override
    public synchronized void write(int value) throws IOException {
        if (prepareBuffer()) super.write(value);
        else out.write(value);
    }

    @Override
    public synchronized void write(byte[] bytes, int offset, int length) throws IOException {
        if (prepareBuffer()) super.write(bytes, offset, length);
        else out.write(bytes, offset, length);
    }

    @Override
    public synchronized void flush() throws IOException {
        super.flush();
        // No new buffer array survives a phase/script/diagnostic flush.
        buf = EMPTY;
    }

    private static synchronized void ensureShutdownHook() {
        if (hookAttempted) return;
        hookAttempted = true;
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
                @Override
                public void run() {
                    synchronized (PENDING) {
                        stopping = true;
                    }
                    try {
                        flushPending();
                    } catch (RuntimeException failure) {
                        failure.printStackTrace(System.err);
                    }
                }
            }, "CraftTweaker-log-flush"));
            enabled = true;
        } catch (SecurityException unavailable) {
            // Keep every original flush when a shutdown hook cannot be installed.
        } catch (IllegalStateException shuttingDown) {
            // A logger created by another shutdown hook must flush eagerly.
        }
    }

    public static void begin() {
        Integer depth = DEPTH.get();
        DEPTH.set(depth == null ? 1 : depth + 1);
    }

    public static void end() {
        Integer depth = DEPTH.get();
        if (depth == null || depth <= 1) {
            DEPTH.remove();
        } else {
            DEPTH.set(depth - 1);
        }
        flushPending();
    }

    public static void endOnFailure(Throwable primary) {
        try {
            end();
        } catch (Throwable failure) {
            if (failure != primary) primary.addSuppressed(failure);
        }
    }

    /** Replaces only logInfo's flush. Warning/error/command flushes stay original. */
    public static void flushInfo(Writer writer) throws IOException {
        Integer depth = DEPTH.get();
        if (depth == null) DEPTH.remove();
        if (enabled && depth != null && depth > 0) {
            synchronized (PENDING) {
                if (!stopping) {
                    // Hold a dirty writer until drained, even if its logger is collected.
                    PENDING.add(writer);
                    return;
                }
            }
        }
        writer.flush();
    }

    public static void flushPending() {
        Writer[] writers;
        synchronized (PENDING) {
            writers = PENDING.toArray(new Writer[PENDING.size()]);
            PENDING.clear();
        }
        RuntimeException first = null;
        for (Writer writer : writers) {
            try {
                // Drain the existing UTF-8 encoder as well as the byte buffer.
                writer.flush();
            } catch (IOException failure) {
                synchronized (PENDING) {
                    PENDING.add(writer);
                }
                if (first == null) first = new RuntimeException(failure);
                else first.addSuppressed(failure);
            }
        }
        if (first != null) throw first;
    }
}
